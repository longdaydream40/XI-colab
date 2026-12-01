using System.Collections.Concurrent;
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.WebSockets;
using System.Reflection;
using System.Text;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace Xi.XIcolab.Desktop.LocalEngine;

public sealed record ColabAssignment(string Endpoint, string ProxyUrl, string ProxyToken);

/// <summary>
/// Native .NET 10 Google Colab wire client matching google-colab-cli 0.8.0:
/// CCU usage, assign/reconcile/list/unassign, runtime proxy contents upload/read, kernel WebSocket execute & keepalive.
/// </summary>
public sealed class LocalColabClient : IDisposable
{
    private const string ColabDomain = "https://colab.research.google.com";
    private const string XssiPrefix = ")]}'\n";

    private readonly LocalGoogleAndDrive _google;
    private readonly HttpClient _http = new(new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false })
    {
        Timeout = TimeSpan.FromSeconds(210),
    };
    private readonly ConcurrentDictionary<string, KeepaliveLoop> _keepalives = new();

    public LocalColabClient(LocalGoogleAndDrive google)
    {
        _google = google;
    }

    private static string UuidToNbh(string uuid)
    {
        var transformed = uuid.Replace("-", "_");
        return transformed + new string('.', Math.Max(0, 44 - transformed.Length));
    }

    private static string StripXssi(string text) =>
        text.StartsWith(XssiPrefix, StringComparison.Ordinal) ? text[XssiPrefix.Length..] : text;

    private async Task<JsonObject> ColabRequestAsync(
        HttpMethod method,
        string pathAndQuery,
        Dictionary<string, string>? extraHeaders = null,
        CancellationToken ct = default)
    {
        var (token, _) = await _google.GetAccessTokenAsync("colab", ct).ConfigureAwait(false);
        var sep = pathAndQuery.Contains('?') ? "&" : "?";
        var url = $"{ColabDomain}{pathAndQuery}{sep}authuser=0";
        using var req = new HttpRequestMessage(method, url);
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        req.Headers.TryAddWithoutValidation("X-Colab-Client-Agent", "colab-cli");
        if (extraHeaders is not null)
        {
            foreach (var kv in extraHeaders)
                req.Headers.TryAddWithoutValidation(kv.Key, kv.Value);
        }
        using var resp = await _http.SendAsync(req, ct).ConfigureAwait(false);
        var raw = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        var status = (int)resp.StatusCode;
        if (status == 412)
            throw new LocalProblemException("colab_capacity", "Colab declined the selected runtime; check account quota and active instances.", 409);
        if (status is 502 or 503 or 504)
            throw new LocalProblemException("colab_allocation_503", $"Google returned HTTP {status}.", status);
        if (!resp.IsSuccessStatusCode)
            throw new LocalProblemException("colab_allocation_http", $"Google Colab returned HTTP {status}.", status >= 500 ? status : 502);
        var body = StripXssi(raw).Trim();
        return string.IsNullOrEmpty(body) ? new JsonObject() : (JsonNode.Parse(body) as JsonObject ?? new JsonObject());
    }

    public async Task<JsonObject> UsageAsync(CancellationToken ct = default)
    {
        var res = await ColabRequestAsync(HttpMethod.Get, "/tun/m/ccu-info", ct: ct).ConfigureAwait(false);
        return new JsonObject
        {
            ["balance"] = res["currentBalance"]?.GetValue<double>() ?? 0.0,
            ["units_per_hour"] = res["consumptionRateHourly"]?.GetValue<double>() ?? 0.0,
            ["active_assignments"] = res["assignmentsCount"]?.GetValue<int>() ?? 0,
            ["source"] = "colab_account",
        };
    }

    public async Task<List<ColabAssignment>> ListAssignmentsAsync(CancellationToken ct = default)
    {
        var res = await ColabRequestAsync(HttpMethod.Get, "/tun/m/assignments", ct: ct).ConfigureAwait(false);
        var list = new List<ColabAssignment>();
        if (res["assignments"] is JsonArray arr)
        {
            foreach (var item in arr.OfType<JsonObject>())
            {
                var ep = item["endpoint"]?.GetValue<string>();
                var proxy = item["runtimeProxyInfo"] as JsonObject;
                var url = proxy?["url"]?.GetValue<string>();
                var tok = proxy?["token"]?.GetValue<string>();
                if (!string.IsNullOrWhiteSpace(ep) && !string.IsNullOrWhiteSpace(url) && !string.IsNullOrWhiteSpace(tok))
                    list.Add(new ColabAssignment(ep, ValidateProxyUrl(url), tok));
            }
        }
        return list;
    }

    public async Task<ColabAssignment?> LookupAsync(string endpoint, CancellationToken ct = default)
    {
        var all = await ListAssignmentsAsync(ct).ConfigureAwait(false);
        return all.FirstOrDefault(a => string.Equals(a.Endpoint, endpoint, StringComparison.Ordinal));
    }

    private static string BuildAssignPath(string sessionId, string gpu, bool highMemory)
    {
        var isCpu = string.Equals(gpu, "CPU", StringComparison.OrdinalIgnoreCase);
        var variant = isCpu ? "DEFAULT" : "GPU";
        var acc = isCpu ? "NONE" : gpu.ToUpperInvariant();
        var qs = $"/tun/m/assign?nbh={Uri.EscapeDataString(UuidToNbh(sessionId))}&variant={variant}&accelerator={acc}";
        if (highMemory && !string.Equals(acc, "L4", StringComparison.OrdinalIgnoreCase))
            qs += "&shape=hm";
        return qs;
    }

    public async Task<ColabAssignment> AllocateAsync(string sessionId, string gpu, bool highMemory, CancellationToken ct = default)
    {
        try
        {
            var path = BuildAssignPath(sessionId, gpu, highMemory);
            var getRes = await ColabRequestAsync(HttpMethod.Get, path, ct: ct).ConfigureAwait(false);
            var existing = TryParseAssignment(getRes);
            if (existing is not null) return existing;
            var xsrf = getRes["token"]?.GetValue<string>()
                ?? throw new LocalProblemException("colab_allocation_http", "Missing XSRF token from Colab assign endpoint.", 502);
            var postRes = await ColabRequestAsync(HttpMethod.Post, path, new Dictionary<string, string> { ["X-Goog-Colab-Token"] = xsrf }, ct).ConfigureAwait(false);
            return TryParseAssignment(postRes)
                ?? throw new LocalProblemException("colab_allocation_http", "Unexpected response from Colab assign endpoint.", 502);
        }
        catch (LocalProblemException)
        {
            throw;
        }
        catch (Exception ex) when (ex is HttpRequestException or IOException or OperationCanceledException)
        {
            if (ct.IsCancellationRequested) throw;
            if (ex is OperationCanceledException)
                throw new LocalProblemException("colab_allocation_timeout", $"Google did not confirm the {gpu} allocation in time.", 502);
            throw new LocalProblemException("colab_allocation_connection", "Connection to Google failed during allocation.", 502);
        }
    }

    public async Task<string?> ReconcileAsync(string sessionId, string gpu, bool highMemory, CancellationToken ct = default)
    {
        var res = await ColabRequestAsync(HttpMethod.Get, BuildAssignPath(sessionId, gpu, highMemory), ct: ct).ConfigureAwait(false);
        return TryParseAssignment(res)?.Endpoint;
    }

    public async Task ReleaseAsync(string endpoint, CancellationToken ct = default)
    {
        if (await LookupAsync(endpoint, ct).ConfigureAwait(false) is null) return;
        var path = $"/tun/m/unassign/{Uri.EscapeDataString(endpoint)}";
        var getRes = await ColabRequestAsync(HttpMethod.Get, path, ct: ct).ConfigureAwait(false);
        var xsrf = getRes["token"]?.GetValue<string>() ?? "";
        await ColabRequestAsync(HttpMethod.Post, path, new Dictionary<string, string> { ["X-Goog-Colab-Token"] = xsrf }, ct).ConfigureAwait(false);
        for (int i = 0; i < 8; i++)
        {
            if (await LookupAsync(endpoint, ct).ConfigureAwait(false) is null) return;
            await Task.Delay(2000, ct).ConfigureAwait(false);
        }
        throw new LocalProblemException("colab_release_unconfirmed", "Colab has not confirmed release; will retry.", 502);
    }

    public async Task UploadFileAsync(ColabAssignment assignment, string filename, byte[] contents, CancellationToken ct = default)
    {
        var url = $"{assignment.ProxyUrl}/api/contents/content/{Uri.EscapeDataString(filename)}?authuser=0&colab-runtime-proxy-token={Uri.EscapeDataString(assignment.ProxyToken)}";
        var body = new JsonObject
        {
            ["name"] = filename,
            ["path"] = $"content/{filename}",
            ["type"] = "file",
            ["format"] = "base64",
            ["content"] = Convert.ToBase64String(contents),
            ["chunk"] = 1,
        };
        using var req = new HttpRequestMessage(HttpMethod.Put, url)
        {
            Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json"),
        };
        using var resp = await _http.SendAsync(req, ct).ConfigureAwait(false);
        if ((int)resp.StatusCode is not (200 or 201))
            throw new LocalProblemException("colab_upload_failed", $"Runtime rejected bootstrap file {filename} (HTTP {(int)resp.StatusCode}).", 502);
    }

    public async Task<JsonObject?> RemoteJsonAsync(ColabAssignment assignment, string filename, CancellationToken ct = default)
    {
        var url = $"{assignment.ProxyUrl}/api/contents/content/{Uri.EscapeDataString(filename)}?authuser=0&colab-runtime-proxy-token={Uri.EscapeDataString(assignment.ProxyToken)}&content=1";
        using var resp = await _http.GetAsync(url, ct).ConfigureAwait(false);
        if ((int)resp.StatusCode == 404) return null;
        if (!resp.IsSuccessStatusCode)
            throw new LocalProblemException("worker_unreachable", "Worker status could not be read from Colab.", 502);
        var data = JsonNode.Parse(await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false)) as JsonObject;
        if (data is null) return null;
        var content = data["content"];
        if (content is JsonObject obj) return obj;
        var str = content?.GetValue<string>() ?? "";
        if (string.Equals(data["format"]?.GetValue<string>(), "base64", StringComparison.OrdinalIgnoreCase))
            str = Encoding.UTF8.GetString(Convert.FromBase64String(str));
        return JsonNode.Parse(str) as JsonObject;
    }

    public async Task BootstrapWorkerAsync(ColabAssignment assignment, JsonObject startup, CancellationToken ct = default)
    {
        var sessionId = startup["session_id"]!.GetValue<string>();
        var nonce = sessionId.Replace("-", "");
        var workerBytes = ReadEmbeddedWorkerResource("XIcolab.Worker.worker.py");
        var transferBytes = ReadEmbeddedWorkerResource("XIcolab.Worker.transfer.py");
        var startupBytes = Encoding.UTF8.GetBytes(startup.ToJsonString());

        for (int attempt = 0; attempt < 6; attempt++)
        {
            try
            {
                await UploadFileAsync(assignment, $"xicolab-{nonce}-worker.py", workerBytes, ct).ConfigureAwait(false);
                break;
            }
            catch when (attempt < 5)
            {
                await Task.Delay(1500 * (attempt + 1), ct).ConfigureAwait(false);
            }
        }
        await Task.WhenAll(
            UploadFileAsync(assignment, $"xicolab-{nonce}-transfer.py", transferBytes, ct),
            UploadFileAsync(assignment, $"xicolab-{nonce}-startup.json", startupBytes, ct)).ConfigureAwait(false);

        var launchCode =
            $"import os, shutil, subprocess, sys\n" +
            $"from pathlib import Path\n" +
            $"root = Path('/content/xicolab-{nonce}')\n" +
            $"root.mkdir(mode=0o700, exist_ok=False)\n" +
            $"for name in ('worker.py', 'transfer.py', 'startup.json'):\n" +
            $"    target = root / name\n" +
            $"    shutil.move('/content/xicolab-{nonce}-' + name, target)\n" +
            $"    target.chmod(0o600)\n" +
            $"with (root / 'startup.log').open('wb') as log:\n" +
            $"    subprocess.Popen([sys.executable, str(root / 'worker.py')], cwd=root, start_new_session=True,\n" +
            $"                     stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL)\n";

        var ok = await ExecuteKernelSnippetAsync(assignment, launchCode, ct).ConfigureAwait(false);
        if (!ok)
            throw new LocalProblemException("worker_bootstrap_failed", "Colab kernel could not start the worker.", 502);
        TouchKeepalive(sessionId, assignment);
    }

    public void TouchKeepalive(string sessionId, ColabAssignment assignment)
    {
        var loop = _keepalives.GetOrAdd(sessionId, _ => new KeepaliveLoop(this));
        loop.Touch(assignment);
    }

    public void StopKeepalive(string? sessionId = null)
    {
        if (sessionId is null)
        {
            foreach (var kv in _keepalives.ToArray())
                if (_keepalives.TryRemove(kv.Key, out var loop)) loop.Dispose();
            return;
        }
        if (_keepalives.TryRemove(sessionId, out var one)) one.Dispose();
    }

    private async Task<string?> ResolveKernelIdAsync(ColabAssignment assignment, CancellationToken ct)
    {
        var qs = $"?authuser=0&colab-runtime-proxy-token={Uri.EscapeDataString(assignment.ProxyToken)}";
        using var getReq = new HttpRequestMessage(HttpMethod.Get, $"{assignment.ProxyUrl}/api/kernels{qs}");
        ApplyProxyHeaders(getReq, assignment.ProxyToken);
        using var getResp = await _http.SendAsync(getReq, ct).ConfigureAwait(false);
        if (getResp.IsSuccessStatusCode)
        {
            var arr = JsonNode.Parse(await getResp.Content.ReadAsStringAsync(ct).ConfigureAwait(false)) as JsonArray;
            var firstId = arr?.OfType<JsonObject>().Select(k => k["id"]?.GetValue<string>()).FirstOrDefault(s => !string.IsNullOrWhiteSpace(s));
            if (!string.IsNullOrWhiteSpace(firstId)) return firstId;
        }
        using var postReq = new HttpRequestMessage(HttpMethod.Post, $"{assignment.ProxyUrl}/api/kernels{qs}")
        {
            Content = new StringContent("{\"name\":\"python3\"}", Encoding.UTF8, "application/json"),
        };
        ApplyProxyHeaders(postReq, assignment.ProxyToken);
        using var postResp = await _http.SendAsync(postReq, ct).ConfigureAwait(false);
        if (!postResp.IsSuccessStatusCode) return null;
        var obj = JsonNode.Parse(await postResp.Content.ReadAsStringAsync(ct).ConfigureAwait(false)) as JsonObject;
        return obj?["id"]?.GetValue<string>();
    }

    private async Task<bool> ExecuteKernelSnippetAsync(ColabAssignment assignment, string code, CancellationToken ct)
    {
        var kernelId = await ResolveKernelIdAsync(assignment, ct).ConfigureAwait(false);
        if (string.IsNullOrWhiteSpace(kernelId)) return false;
        var session = Guid.NewGuid().ToString("N");
        var wsBase = "wss://" + assignment.ProxyUrl["https://".Length..];
        var wsUrl = $"{wsBase}/api/kernels/{Uri.EscapeDataString(kernelId)}/channels?session_id={session}&token={Uri.EscapeDataString(assignment.ProxyToken)}&colab-runtime-proxy-token={Uri.EscapeDataString(assignment.ProxyToken)}&authuser=0";

        using var ws = new ClientWebSocket();
        ws.Options.SetRequestHeader("Origin", assignment.ProxyUrl);
        ws.Options.SetRequestHeader("X-Colab-Runtime-Proxy-Token", assignment.ProxyToken);
        ws.Options.SetRequestHeader("Authorization", $"Bearer {assignment.ProxyToken}");
        ws.Options.SetRequestHeader("X-Colab-Client-Agent", "vscode");
        using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeoutCts.CancelAfter(TimeSpan.FromSeconds(35));
        await ws.ConnectAsync(new Uri(wsUrl), timeoutCts.Token).ConfigureAwait(false);

        var msgId = Guid.NewGuid().ToString("N");
        var msg = new JsonObject
        {
            ["channel"] = "shell",
            ["header"] = new JsonObject
            {
                ["msg_id"] = msgId,
                ["username"] = "xicolab",
                ["session"] = session,
                ["date"] = DateTimeOffset.UtcNow.ToString("yyyy-MM-ddTHH:mm:ss.fffZ"),
                ["msg_type"] = "execute_request",
                ["version"] = "5.3",
            },
            ["parent_header"] = new JsonObject(),
            ["metadata"] = new JsonObject(),
            ["content"] = new JsonObject
            {
                ["code"] = code,
                ["silent"] = false,
                ["store_history"] = false,
                ["user_expressions"] = new JsonObject(),
                ["allow_stdin"] = false,
                ["stop_on_error"] = false,
            },
        };
        var bytes = Encoding.UTF8.GetBytes(msg.ToJsonString());
        await ws.SendAsync(bytes, WebSocketMessageType.Text, true, timeoutCts.Token).ConfigureAwait(false);

        var buf = new byte[16384];
        while (ws.State == WebSocketState.Open && !timeoutCts.IsCancellationRequested)
        {
            using var ms = new MemoryStream();
            WebSocketReceiveResult result;
            do
            {
                result = await ws.ReceiveAsync(buf, timeoutCts.Token).ConfigureAwait(false);
                if (result.MessageType == WebSocketMessageType.Close) return false;
                ms.Write(buf, 0, result.Count);
            } while (!result.EndOfMessage);

            var text = Encoding.UTF8.GetString(ms.ToArray());
            if (!text.Contains(msgId, StringComparison.Ordinal)) continue;
            if (text.Contains("\"execute_reply\"", StringComparison.Ordinal))
            {
                var reply = JsonNode.Parse(text) as JsonObject;
                var status = (reply?["content"] as JsonObject)?["status"]?.GetValue<string>();
                try { await ws.CloseAsync(WebSocketCloseStatus.NormalClosure, "done", CancellationToken.None).ConfigureAwait(false); } catch { }
                return !string.Equals(status, "error", StringComparison.OrdinalIgnoreCase);
            }
        }
        return false;
    }

    private async Task TouchTunnelKeepaliveAsync(string endpoint, CancellationToken ct)
    {
        try
        {
            await ColabRequestAsync(
                HttpMethod.Get,
                $"/tun/m/{Uri.EscapeDataString(endpoint)}/keep-alive/",
                new Dictionary<string, string> { ["X-Colab-Tunnel"] = "Google" },
                ct).ConfigureAwait(false);
        }
        catch { /* best-effort keepalive */ }
    }

    private sealed class KeepaliveLoop : IDisposable
    {
        private readonly LocalColabClient _parent;
        private readonly CancellationTokenSource _cts = new();
        private volatile ColabAssignment? _current;
        private int _started;

        public KeepaliveLoop(LocalColabClient parent) => _parent = parent;

        public void Touch(ColabAssignment assignment)
        {
            _current = assignment;
            if (Interlocked.Exchange(ref _started, 1) == 0)
                _ = Task.Run(RunAsync);
        }

        private async Task RunAsync()
        {
            var lastTunnel = DateTimeOffset.MinValue;
            while (!_cts.IsCancellationRequested)
            {
                var cur = _current;
                if (cur is null) break;
                try
                {
                    if ((DateTimeOffset.UtcNow - lastTunnel).TotalSeconds >= 45)
                    {
                        await _parent.TouchTunnelKeepaliveAsync(cur.Endpoint, _cts.Token).ConfigureAwait(false);
                        lastTunnel = DateTimeOffset.UtcNow;
                    }
                    await _parent.ExecuteKernelSnippetAsync(cur, "_xicolab_hb = 1", _cts.Token).ConfigureAwait(false);
                }
                catch { /* retry next cycle */ }
                try { await Task.Delay(TimeSpan.FromSeconds(25), _cts.Token).ConfigureAwait(false); }
                catch (OperationCanceledException) { break; }
            }
        }

        public void Dispose() => _cts.Cancel();
    }

    private static void ApplyProxyHeaders(HttpRequestMessage req, string proxyToken)
    {
        req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        req.Headers.TryAddWithoutValidation("X-Colab-Client-Agent", "vscode");
        req.Headers.TryAddWithoutValidation("X-Colab-Runtime-Proxy-Token", proxyToken);
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", proxyToken);
    }

    private static ColabAssignment? TryParseAssignment(JsonObject obj)
    {
        var ep = obj["endpoint"]?.GetValue<string>();
        var proxy = obj["runtimeProxyInfo"] as JsonObject;
        var url = proxy?["url"]?.GetValue<string>();
        var tok = proxy?["token"]?.GetValue<string>();
        if (string.IsNullOrWhiteSpace(ep) || string.IsNullOrWhiteSpace(url) || string.IsNullOrWhiteSpace(tok))
            return null;
        return new ColabAssignment(ep, ValidateProxyUrl(url), tok);
    }

    private static string ValidateProxyUrl(string raw)
    {
        if (!Uri.TryCreate(raw.TrimEnd('/'), UriKind.Absolute, out var uri))
            throw new LocalProblemException("colab_proxy", "Unexpected Colab runtime proxy endpoint.", 502);
        var h = uri.Host.ToLowerInvariant();
        bool ok = uri.Scheme == "https" && uri.IsDefaultPort &&
            uri.UserInfo.Length == 0 && uri.Query.Length == 0 && uri.Fragment.Length == 0 &&
            (h.EndsWith(".google.com", StringComparison.Ordinal) ||
             h.EndsWith(".googleusercontent.com", StringComparison.Ordinal) ||
             h.EndsWith(".googleapis.com", StringComparison.Ordinal) ||
             Regex.IsMatch(h, @"\A8080-[a-z0-9-]+\.[a-z0-9-]+\.prod\.r\.colab\.dev\z", RegexOptions.CultureInvariant));
        if (!ok) throw new LocalProblemException("colab_proxy", "Unexpected Colab runtime proxy endpoint.", 502);
        return uri.ToString().TrimEnd('/');
    }

    private static byte[] ReadEmbeddedWorkerResource(string resourceName)
    {
        using var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream(resourceName)
            ?? throw new LocalProblemException("worker_bundle_missing", $"Embedded resource {resourceName} not found.", 500);
        using var ms = new MemoryStream();
        stream.CopyTo(ms);
        return ms.ToArray();
    }

    public void Dispose()
    {
        StopKeepalive(null);
        _http.Dispose();
    }
}
