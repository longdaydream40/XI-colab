using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using System.Web;

namespace Xi.XIcolab.Desktop.LocalEngine;

/// <summary>
/// Zero-privilege loopback HTTP/1.1 server hosting the native XIcolab /v1/* control API
/// and /google/callback on 127.0.0.1 for Windows Local Direct Mode (and local AI Agents).
/// </summary>
public sealed class LocalHttpServer : IDisposable
{
    public LocalControllerService Controller { get; }
    public string Token { get; }
    public int Port { get; private set; }
    public string BaseUrl => $"http://127.0.0.1:{Port}";

    private TcpListener? _listener;
    private CancellationTokenSource? _cts;

    public LocalHttpServer(LocalControllerService controller, string token)
    {
        Controller = controller;
        Token = token;
    }

    public void Start(int preferredPort = 8765)
    {
        if (_listener is not null) return;
        try
        {
            var l = new TcpListener(IPAddress.Loopback, preferredPort);
            l.Start();
            _listener = l;
            Port = preferredPort;
        }
        catch (SocketException)
        {
            var l = new TcpListener(IPAddress.Loopback, 0);
            l.Start();
            _listener = l;
            Port = ((IPEndPoint)l.LocalEndpoint).Port;
        }
        Controller.Google.CallbackUrl = $"{BaseUrl}/google/callback";
        _cts = new CancellationTokenSource();
        _ = Task.Run(() => AcceptLoopAsync(_cts.Token));
    }

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _listener is not null)
        {
            try
            {
                var client = await _listener.AcceptTcpClientAsync(ct).ConfigureAwait(false);
                _ = Task.Run(() => HandleClientAsync(client, ct), ct);
            }
            catch { break; }
        }
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        {
            client.ReceiveTimeout = 15000;
            client.SendTimeout = 30000;
            using var stream = client.GetStream();
            var req = await ReadHttpRequestAsync(stream, ct).ConfigureAwait(false);
            if (req is null) return;

            var (method, path, query, headers, bodyText) = req.Value;
            try
            {
                if (method == "GET" && path == "/google/callback")
                {
                    var state = query["state"] ?? "";
                    var code = query["code"] ?? "";
                    string html;
                    int status;
                    try
                    {
                        await Controller.Google.HandleDriveCallbackAsync(state, code, ct).ConfigureAwait(false);
                        status = string.IsNullOrEmpty(code) ? 400 : 200;
                        html = status == 200
                            ? "<!doctype html><meta charset='utf-8'><title>XIcolab</title><p>Drive authorization received! Return to XIcolab for Step 2 (Colab).</p>"
                            : "<!doctype html><meta charset='utf-8'><title>XIcolab</title><p>Drive authorization was not completed.</p>";
                    }
                    catch (Exception ex)
                    {
                        status = 400;
                        html = $"<!doctype html><meta charset='utf-8'><title>XIcolab</title><p>{WebUtility.HtmlEncode(ex.Message)}</p>";
                    }
                    await WriteResponseAsync(stream, status, "text/html; charset=utf-8", html, ct).ConfigureAwait(false);
                    return;
                }

                // Bearer token authentication for all /v1/* routes
                headers.TryGetValue("authorization", out var authHeader);
                var expected = "Bearer " + Token;
                if (authHeader is null || !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(authHeader), Encoding.UTF8.GetBytes(expected)))
                {
                    await WriteJsonAsync(stream, 401, new JsonObject { ["code"] = "unauthorized", ["message"] = "A valid local control token is required." }, ct).ConfigureAwait(false);
                    return;
                }

                var (statusCode, payload) = await DispatchApiAsync(method, path, query, bodyText, ct).ConfigureAwait(false);
                await WriteJsonAsync(stream, statusCode, payload, ct).ConfigureAwait(false);
            }
            catch (LocalProblemException ex)
            {
                await WriteJsonAsync(stream, ex.Status, new JsonObject { ["code"] = ex.Code, ["message"] = ex.Message }, ct).ConfigureAwait(false);
            }
            catch (Exception ex)
            {
                await WriteJsonAsync(stream, 500, new JsonObject { ["code"] = "internal_error", ["message"] = ex.Message }, ct).ConfigureAwait(false);
            }
        }
    }

    private async Task<(int Status, JsonNode Body)> DispatchApiAsync(
        string method, string path, System.Collections.Specialized.NameValueCollection query, string bodyText, CancellationToken ct)
    {
        JsonObject BodyObj() => string.IsNullOrWhiteSpace(bodyText) ? new JsonObject() : (JsonNode.Parse(bodyText) as JsonObject ?? new JsonObject());
        var segs = path.Split('/', StringSplitOptions.RemoveEmptyEntries);

        if (method == "GET" && path == "/v1/ping")
            return (200, new JsonObject { ["ok"] = true, ["api_version"] = "1", ["server_time"] = LocalStateStore.UtcStamp() });
        if (method == "GET" && path == "/v1/capabilities")
            return (200, Controller.CapabilitiesJson());
        if (method == "GET" && path == "/v1/state")
            return (200, await Controller.StateJsonAsync(ct).ConfigureAwait(false));
        if (method == "GET" && path == "/v1/usage")
            return (200, await Controller.UsageAsync(force: true, ct).ConfigureAwait(false));
        if (method == "GET" && path == "/v1/events")
            return (200, new JsonObject { ["items"] = Controller.Store.ReadEvents(int.TryParse(query["limit"], out var lim) ? lim : 70) });

        // Google OAuth
        if (method == "POST" && path == "/v1/google/login")
        {
            Controller.RequireInactive();
            var (id, url) = Controller.Google.BeginLogin();
            return (201, new JsonObject { ["id"] = id, ["step"] = "drive", ["url"] = url, ["expires_in"] = 900 });
        }
        if (method == "GET" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "google" && segs[2] == "login")
            return (200, Controller.Google.LoginProgress(Uri.UnescapeDataString(segs[3])));
        if (method == "POST" && segs.Length == 5 && segs[0] == "v1" && segs[1] == "google" && segs[2] == "login" && segs[4] == "complete")
        {
            Controller.RequireInactive();
            var code = BodyObj()["code"]?.GetValue<string>() ?? "";
            return (200, await Controller.Google.CompleteLoginAsync(Uri.UnescapeDataString(segs[3]), code, ct).ConfigureAwait(false));
        }

        // Secrets, Drive browser, Mappings, Preflight
        if (method == "PUT" && path == "/v1/secrets")
            return (200, Controller.UpdateSecrets(BodyObj()));
        if (method == "GET" && path == "/v1/drive/folders")
            return (200, await Controller.Google.ListFoldersAsync(query["parent"] ?? "root", query["page"], ct).ConfigureAwait(false));
        if (method == "GET" && path == "/v1/mappings")
            return (200, Controller.GetMappings());
        if (method == "PUT" && path == "/v1/mappings")
            return (200, Controller.SaveMappings(BodyObj()));
        if (method == "POST" && path == "/v1/preflight")
            return (200, await Controller.PreflightAsync(ct).ConfigureAwait(false));

        // Sessions
        if (method == "POST" && path == "/v1/session/start")
            return (202, Controller.StartSession(BodyObj()));
        if (method == "POST" && path == "/v1/session/stop")
            return (202, Controller.StopSession(query["session_id"]));
        if (method == "POST" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "stop")
            return (202, Controller.StopSession(Uri.UnescapeDataString(segs[2])));
        if (method == "DELETE" && segs.Length == 3 && segs[0] == "v1" && segs[1] == "sessions")
            return (200, Controller.DismissSession(Uri.UnescapeDataString(segs[2])));
        if (method == "PUT" && path == "/v1/session/idle")
            return (200, await Controller.SetIdleAsync(BodyObj()["minutes"]?.GetValue<int>() ?? 30, query["session_id"], ct).ConfigureAwait(false));
        if (method == "PUT" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "idle")
            return (200, await Controller.SetIdleAsync(BodyObj()["minutes"]?.GetValue<int>() ?? 30, Uri.UnescapeDataString(segs[2]), ct).ConfigureAwait(false));
        if (method == "GET" && path == "/v1/workbench")
            return (200, Controller.Workbench(query["session_id"]));
        if (method == "GET" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "workbench")
            return (200, Controller.Workbench(Uri.UnescapeDataString(segs[2])));
        if (method == "POST" && path == "/v1/downloads")
            return (202, await Controller.SubmitDownloadAsync(BodyObj(), query["session_id"], ct).ConfigureAwait(false));
        if (method == "POST" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "downloads")
            return (202, await Controller.SubmitDownloadAsync(BodyObj(), Uri.UnescapeDataString(segs[2]), ct).ConfigureAwait(false));

        // Feedback stub
        if (method == "POST" && path == "/v1/feedback")
        {
            var id = Guid.NewGuid().ToString("N");
            Controller.Store.AppendEvent(null, "feedback", new JsonObject { ["category"] = BodyObj()["category"]?.GetValue<string>() ?? "general" });
            return (202, new JsonObject { ["id"] = id, ["state"] = "saved_to_drive" });
        }
        if (method == "GET" && segs.Length == 3 && segs[0] == "v1" && segs[1] == "archives")
            return (200, new JsonObject { ["id"] = segs[2], ["state"] = "saved_to_drive", ["saved_at"] = LocalStateStore.UtcStamp() });

        // Plugins
        if (method == "GET" && path == "/v1/plugins")
            return (200, Controller.PluginsListJson());
        if (method == "POST" && path == "/v1/plugins/inspect")
            return (200, await Controller.PluginInspectAsync(BodyObj()["url"]?.GetValue<string>() ?? "", ct).ConfigureAwait(false));
        if (method == "POST" && path == "/v1/plugins/install")
            return (201, await Controller.PluginInstallAsync(BodyObj(), ct).ConfigureAwait(false));
        if (method == "PUT" && segs.Length == 3 && segs[0] == "v1" && segs[1] == "plugins")
            return (200, Controller.PluginToggle(Uri.UnescapeDataString(segs[2]), BodyObj()["enabled"]?.GetValue<bool>() ?? true));
        if (method == "POST" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "plugins" && segs[3] == "update")
            return (200, await Controller.PluginUpdateAsync(Uri.UnescapeDataString(segs[2]), ct).ConfigureAwait(false));
        if (method == "DELETE" && segs.Length == 3 && segs[0] == "v1" && segs[1] == "plugins")
            return (200, await Controller.PluginUninstallAsync(Uri.UnescapeDataString(segs[2]), query["delete_workflows"] == "true", ct).ConfigureAwait(false));
        if (method == "POST" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "plugins" && segs[3] == "deploy")
            return (202, Controller.PluginDeploy(Uri.UnescapeDataString(segs[2]), BodyObj()));
        if (method == "GET" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "plugins" && segs[2] == "jobs")
            return (200, Controller.GetPluginJob(Uri.UnescapeDataString(segs[3])));
        if (method == "POST" && segs.Length == 5 && segs[0] == "v1" && segs[1] == "plugins" && segs[2] == "jobs" && segs[4] == "cancel")
            return (200, Controller.CancelPluginJob(Uri.UnescapeDataString(segs[3])));

        // Plan B: ComfyUI hot-reload, logs, node sync, core sync, pip, proxy
        string? comfySid = query["session_id"];
        string[] comfySegs = segs;
        if (segs.Length >= 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "comfy")
        {
            comfySid = Uri.UnescapeDataString(segs[2]);
            comfySegs = ["v1", .. segs[3..]];
        }
        if (comfySegs.Length >= 3 && comfySegs[0] == "v1" && comfySegs[1] == "comfy")
        {
            if (method == "POST" && comfySegs[2] == "restart")
                return (200, await Controller.ComfyRestartAsync(BodyObj(), comfySid, ct).ConfigureAwait(false));
            if (method == "GET" && comfySegs[2] == "logs")
                return (200, await Controller.ComfyLogsAsync(query["source"] ?? "comfyui", int.TryParse(query["tail"], out var t) ? t : 200, comfySid, ct).ConfigureAwait(false));
            if (method == "POST" && comfySegs.Length == 5 && comfySegs[2] == "nodes" && comfySegs[4] == "sync")
                return (200, await Controller.ComfySyncNodeAsync(Uri.UnescapeDataString(comfySegs[3]), BodyObj(), comfySid, ct).ConfigureAwait(false));
            if (method == "POST" && comfySegs.Length == 4 && comfySegs[2] == "core" && comfySegs[3] == "sync")
                return (200, await Controller.ComfySyncCoreAsync(BodyObj(), comfySid, ct).ConfigureAwait(false));
            if (method == "POST" && comfySegs[2] == "pip")
                return (200, await Controller.ComfyPipAsync(BodyObj(), comfySid, ct).ConfigureAwait(false));
            if (method == "POST" && comfySegs[2] == "proxy")
                return (200, await Controller.ComfyProxyAsync(BodyObj(), comfySid, ct).ConfigureAwait(false));
        }

        return (404, new JsonObject { ["code"] = "not_found", ["message"] = "Endpoint not found." });
    }

    private static async Task<(string Method, string Path, System.Collections.Specialized.NameValueCollection Query, Dictionary<string, string> Headers, string Body)?>
        ReadHttpRequestAsync(NetworkStream stream, CancellationToken ct)
    {
        var headerBuf = new List<byte>(2048);
        var b = new byte[1];
        int crlfState = 0;
        while (headerBuf.Count < 32768)
        {
            int n = await stream.ReadAsync(b, ct).ConfigureAwait(false);
            if (n == 0) return null;
            headerBuf.Add(b[0]);
            crlfState = (crlfState, b[0]) switch
            {
                (0, (byte)'\r') => 1,
                (1, (byte)'\n') => 2,
                (2, (byte)'\r') => 3,
                (3, (byte)'\n') => 4,
                (_, (byte)'\r') => 1,
                _ => 0,
            };
            if (crlfState == 4) break;
        }
        var headerText = Encoding.ASCII.GetString(headerBuf.ToArray());
        var lines = headerText.Split("\r\n", StringSplitOptions.RemoveEmptyEntries);
        if (lines.Length == 0) return null;
        var reqParts = lines[0].Split(' ');
        if (reqParts.Length < 2) return null;
        var method = reqParts[0].ToUpperInvariant();
        var rawTarget = reqParts[1];
        var qIdx = rawTarget.IndexOf('?');
        var path = qIdx >= 0 ? rawTarget[..qIdx] : rawTarget;
        var query = HttpUtility.ParseQueryString(qIdx >= 0 ? rawTarget[(qIdx + 1)..] : "");

        var headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        for (int i = 1; i < lines.Length; i++)
        {
            var colon = lines[i].IndexOf(':');
            if (colon > 0) headers[lines[i][..colon].Trim()] = lines[i][(colon + 1)..].Trim();
        }

        string bodyText = "";
        if (headers.TryGetValue("content-length", out var clStr) && int.TryParse(clStr, out var cl) && cl > 0)
        {
            if (cl > 2_200_000) return null;
            var bodyBytes = new byte[cl];
            int read = 0;
            while (read < cl)
            {
                int n = await stream.ReadAsync(bodyBytes.AsMemory(read, cl - read), ct).ConfigureAwait(false);
                if (n == 0) break;
                read += n;
            }
            bodyText = Encoding.UTF8.GetString(bodyBytes, 0, read);
        }
        return (method, path, query, headers, bodyText);
    }

    private static Task WriteJsonAsync(NetworkStream stream, int status, JsonNode body, CancellationToken ct) =>
        WriteResponseAsync(stream, status, "application/json; charset=utf-8", body.ToJsonString(), ct);

    private static async Task WriteResponseAsync(NetworkStream stream, int status, string contentType, string body, CancellationToken ct)
    {
        var payload = Encoding.UTF8.GetBytes(body);
        var reason = status switch { 200 => "OK", 201 => "Created", 202 => "Accepted", 400 => "Bad Request", 401 => "Unauthorized", 403 => "Forbidden", 404 => "Not Found", 409 => "Conflict", 422 => "Unprocessable Entity", 502 => "Bad Gateway", 503 => "Service Unavailable", _ => "Error" };
        var head = Encoding.ASCII.GetBytes(
            $"HTTP/1.1 {status} {reason}\r\nContent-Type: {contentType}\r\nCache-Control: no-store\r\nContent-Length: {payload.Length}\r\nConnection: close\r\n\r\n");
        await stream.WriteAsync(head, ct).ConfigureAwait(false);
        await stream.WriteAsync(payload, ct).ConfigureAwait(false);
        await stream.FlushAsync(ct).ConfigureAwait(false);
    }

    public void Dispose()
    {
        _cts?.Cancel();
        try { _listener?.Stop(); } catch { }
        _listener = null;
        Controller.Dispose();
    }
}
