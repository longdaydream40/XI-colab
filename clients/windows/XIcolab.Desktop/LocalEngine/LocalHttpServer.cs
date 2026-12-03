using System.Globalization;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using System.Web;

namespace Xi.XIcolab.Desktop.LocalEngine;

/// <summary>
/// Zero-privilege loopback HTTP/1.1 server hosting the native XIcolab /v1/* control API
/// and /google/callback on 127.0.0.1 for Windows Local Direct Mode (and local AI Agents).
/// </summary>
public sealed class LocalHttpServer : IDisposable
{
    private const int MaxHeaderBytes = 32_768;
    private const int DefaultBodyLimit = 128_000;
    private const int SyncBodyLimit = 2_000_000;
    private const int MaxConcurrentClients = 32;
    private static readonly Regex OAuthStateRx = new(@"\A[A-Za-z0-9_-]{20,100}\z", RegexOptions.CultureInvariant);

    public LocalControllerService Controller { get; }
    public string Token { get; }
    public int Port { get; private set; }
    public string BaseUrl => $"http://127.0.0.1:{Port}";

    private readonly SemaphoreSlim _concurrency = new(MaxConcurrentClients, MaxConcurrentClients);
    private TcpListener? _listener;
    private CancellationTokenSource? _cts;
    private int _disposed;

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
        var cts = new CancellationTokenSource();
        _cts = cts;
        var token = cts.Token;
        _ = Task.Run(() => AcceptLoopAsync(token));
    }

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _listener is not null)
        {
            bool acquired = false;
            try
            {
                await _concurrency.WaitAsync(ct).ConfigureAwait(false);
                acquired = true;
                var client = await _listener.AcceptTcpClientAsync(ct).ConfigureAwait(false);
                acquired = false; // ownership transferred to worker task
                _ = Task.Run(async () =>
                {
                    try
                    {
                        await HandleClientAsync(client, ct).ConfigureAwait(false);
                    }
                    finally
                    {
                        try { _concurrency.Release(); } catch (ObjectDisposedException) { }
                    }
                });
            }
            catch (SocketException) when (!ct.IsCancellationRequested)
            {
                if (acquired)
                {
                    try { _concurrency.Release(); } catch (ObjectDisposedException) { }
                }
                try { await Task.Delay(50, ct).ConfigureAwait(false); }
                catch (OperationCanceledException) { break; }
            }
            catch
            {
                if (acquired)
                {
                    try { _concurrency.Release(); } catch (ObjectDisposedException) { }
                }
                break;
            }
        }
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken ct)
    {
        using (client)
        {
            client.ReceiveTimeout = 15000;
            client.SendTimeout = 30000;
            using var stream = client.GetStream();
            try
            {
                (string Method, string Path, System.Collections.Specialized.NameValueCollection Query, Dictionary<string, string> Headers, string Body)? req;
                using (var readCts = CancellationTokenSource.CreateLinkedTokenSource(ct))
                {
                    readCts.CancelAfter(TimeSpan.FromSeconds(15));
                    req = await ReadHttpRequestAsync(stream, readCts.Token).ConfigureAwait(false);
                }
                if (req is null) return;

                var (method, path, query, headers, bodyText) = req.Value;
                if (method == "GET" && path == "/google/callback")
                {
                    var state = query["state"] ?? "";
                    var code = query["code"] ?? "";
                    string html;
                    int status;
                    try
                    {
                        if (!OAuthStateRx.IsMatch(state) || code.Length > 4096)
                            throw new LocalProblemException("oauth_invalid_state", "Invalid authorization callback.", 400);
                        await Controller.Google.HandleDriveCallbackAsync(state, code, ct).ConfigureAwait(false);
                        status = string.IsNullOrEmpty(code) ? 400 : 200;
                        html = status == 200
                            ? "<!doctype html><meta charset='utf-8'><title>XIcolab</title><p>Drive authorization received! Return to XIcolab for Step 2 (Colab).</p>"
                            : "<!doctype html><meta charset='utf-8'><title>XIcolab</title><p>Drive authorization was not completed.</p>";
                    }
                    catch (LocalProblemException)
                    {
                        status = 400;
                        html = "<!doctype html><meta charset='utf-8'><title>XIcolab</title><p>Drive authorization was rejected or expired. Return to XIcolab.</p>";
                    }
                    catch
                    {
                        status = 400;
                        html = "<!doctype html><meta charset='utf-8'><title>XIcolab</title><p>Drive authorization could not be completed. Return to XIcolab.</p>";
                    }
                    await WriteResponseAsync(
                        stream,
                        status,
                        "text/html; charset=utf-8",
                        html,
                        ct,
                        extraHeaders: "Content-Security-Policy: default-src 'none'; frame-ancestors 'none'\r\n").ConfigureAwait(false);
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
                try
                {
                    await WriteJsonAsync(stream, ex.Status, new JsonObject { ["code"] = ex.Code, ["message"] = ex.Message }, ct).ConfigureAwait(false);
                }
                catch { /* client disconnected */ }
            }
            catch (OperationCanceledException)
            {
                // Request timed out or server shutting down
            }
            catch
            {
                try
                {
                    await WriteJsonAsync(stream, 500, new JsonObject { ["code"] = "internal_error", ["message"] = "The controller did not complete the request." }, ct).ConfigureAwait(false);
                }
                catch { /* client disconnected */ }
            }
        }
    }

    private async Task<(int Status, JsonNode Body)> DispatchApiAsync(
        string method, string path, System.Collections.Specialized.NameValueCollection query, string bodyText, CancellationToken ct)
    {
        JsonObject BodyObj()
        {
            if (string.IsNullOrWhiteSpace(bodyText)) return new JsonObject();
            try
            {
                return JsonNode.Parse(bodyText) as JsonObject
                    ?? throw new LocalProblemException("bad_request", "Expected a JSON object body.", 400);
            }
            catch (JsonException)
            {
                throw new LocalProblemException("bad_request", "Malformed JSON request body.", 400);
            }
        }

        static string? ReadOptionalString(JsonObject obj, string key)
        {
            if (!obj.TryGetPropertyValue(key, out var node) || node is null) return null;
            if (node is JsonValue jv && jv.TryGetValue<string>(out var v)) return v;
            throw new LocalProblemException("validation_error", $"Field '{key}' must be a string.", 422);
        }

        static int? ReadOptionalInt(JsonObject obj, string key)
        {
            if (!obj.TryGetPropertyValue(key, out var node) || node is null) return null;
            if (node is JsonValue jv && jv.TryGetValue<int>(out var v)) return v;
            throw new LocalProblemException("validation_error", $"Field '{key}' must be an integer.", 422);
        }

        static bool? ReadOptionalBool(JsonObject obj, string key)
        {
            if (!obj.TryGetPropertyValue(key, out var node) || node is null) return null;
            if (node is JsonValue jv && jv.TryGetValue<bool>(out var v)) return v;
            throw new LocalProblemException("validation_error", $"Field '{key}' must be a boolean.", 422);
        }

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
        if (method == "POST" && segs.Length == 5 && segs[0] == "v1" && segs[1] == "google" && segs[2] == "login" && segs[4] == "drive-callback")
        {
            Controller.RequireInactive();
            var cbUrl = ReadOptionalString(BodyObj(), "callback_url") ?? "";
            return (200, await Controller.Google.SubmitDriveCallbackAsync(Uri.UnescapeDataString(segs[3]), cbUrl, ct).ConfigureAwait(false));
        }
        if (method == "POST" && segs.Length == 5 && segs[0] == "v1" && segs[1] == "google" && segs[2] == "login" && segs[4] == "complete")
        {
            Controller.RequireInactive();
            var code = ReadOptionalString(BodyObj(), "code") ?? "";
            var loginRes = await Controller.Google.CompleteLoginAsync(Uri.UnescapeDataString(segs[3]), code, ct).ConfigureAwait(false);
            Controller.InvalidateUsageCache();
            return (200, loginRes);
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
            return (200, await Controller.SetIdleAsync(ReadOptionalInt(BodyObj(), "minutes") ?? 30, query["session_id"], ct).ConfigureAwait(false));
        if (method == "PUT" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "idle")
            return (200, await Controller.SetIdleAsync(ReadOptionalInt(BodyObj(), "minutes") ?? 30, Uri.UnescapeDataString(segs[2]), ct).ConfigureAwait(false));
        if (method == "GET" && path == "/v1/workbench")
            return (200, Controller.Workbench(query["session_id"]));
        if (method == "GET" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "workbench")
            return (200, Controller.Workbench(Uri.UnescapeDataString(segs[2])));
        if (method == "POST" && path == "/v1/downloads")
            return (202, await Controller.SubmitDownloadAsync(BodyObj(), query["session_id"], ct).ConfigureAwait(false));
        if (method == "POST" && segs.Length == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "downloads")
            return (202, await Controller.SubmitDownloadAsync(BodyObj(), Uri.UnescapeDataString(segs[2]), ct).ConfigureAwait(false));

        // Feedback & Archive receipts
        if (method == "POST" && path == "/v1/feedback")
            return (202, await Controller.SubmitFeedbackAsync(BodyObj(), ct).ConfigureAwait(false));
        if (method == "GET" && segs.Length == 3 && segs[0] == "v1" && segs[1] == "archives")
            return (200, Controller.GetArchiveReceipt(Uri.UnescapeDataString(segs[2])));

        // Plugins
        if (method == "GET" && path == "/v1/plugins")
            return (200, Controller.PluginsListJson());
        if (method == "POST" && path == "/v1/plugins/inspect")
            return (200, await Controller.PluginInspectAsync(ReadOptionalString(BodyObj(), "url") ?? "", ct).ConfigureAwait(false));
        if (method == "POST" && path == "/v1/plugins/install")
            return (201, await Controller.PluginInstallAsync(BodyObj(), ct).ConfigureAwait(false));
        if (method == "PUT" && segs.Length == 3 && segs[0] == "v1" && segs[1] == "plugins")
            return (200, Controller.PluginToggle(Uri.UnescapeDataString(segs[2]), ReadOptionalBool(BodyObj(), "enabled") ?? true));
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

    private static int BodyLimitForPath(string path) =>
        (path.Contains("/comfy/nodes/", StringComparison.Ordinal) && path.EndsWith("/sync", StringComparison.Ordinal))
        || path.EndsWith("/comfy/core/sync", StringComparison.Ordinal)
            ? SyncBodyLimit
            : DefaultBodyLimit;

    private sealed class BufferedByteReader(Stream stream)
    {
        private readonly byte[] _buf = new byte[4096];
        private int _pos;
        private int _len;

        public async ValueTask<int> ReadByteAsync(CancellationToken ct)
        {
            if (_pos < _len) return _buf[_pos++];
            _pos = 0;
            _len = await stream.ReadAsync(_buf, ct).ConfigureAwait(false);
            return _len == 0 ? -1 : _buf[_pos++];
        }

        public async ValueTask<bool> ReadExactAsync(byte[] dst, int offset, int count, CancellationToken ct)
        {
            int filled = 0;
            while (filled < count)
            {
                if (_pos < _len)
                {
                    int avail = Math.Min(_len - _pos, count - filled);
                    Buffer.BlockCopy(_buf, _pos, dst, offset + filled, avail);
                    _pos += avail;
                    filled += avail;
                }
                else
                {
                    int n = await stream.ReadAsync(dst.AsMemory(offset + filled, count - filled), ct).ConfigureAwait(false);
                    if (n == 0) return false;
                    filled += n;
                }
            }
            return true;
        }

        public async Task<string?> ReadCrLfLineAsync(int maxLen, CancellationToken ct)
        {
            var line = new List<byte>(64);
            while (true)
            {
                int b = await ReadByteAsync(ct).ConfigureAwait(false);
                if (b < 0) return null;
                if (b == '\n')
                    throw new LocalProblemException("bad_request", "Malformed CRLF line ending.", 400);
                if (b == '\r')
                {
                    int next = await ReadByteAsync(ct).ConfigureAwait(false);
                    if (next != '\n')
                        throw new LocalProblemException("bad_request", "Malformed CRLF line ending.", 400);
                    return Encoding.ASCII.GetString(line.ToArray());
                }
                if (line.Count >= maxLen)
                    throw new LocalProblemException("bad_request", "Chunk framing line exceeded maximum length.", 400);
                line.Add((byte)b);
            }
        }
    }

    private static async Task<(string Method, string Path, System.Collections.Specialized.NameValueCollection Query, Dictionary<string, string> Headers, string Body)?>
        ReadHttpRequestAsync(NetworkStream stream, CancellationToken ct)
    {
        var reader = new BufferedByteReader(stream);
        var headerBuf = new List<byte>(2048);
        int crlfState = 0;
        while (headerBuf.Count < MaxHeaderBytes)
        {
            int val = await reader.ReadByteAsync(ct).ConfigureAwait(false);
            if (val < 0) return null;
            byte b = (byte)val;
            headerBuf.Add(b);
            crlfState = (crlfState, b) switch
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
        if (crlfState != 4)
            throw new LocalProblemException("headers_too_large", "Request headers are too large.", 431);

        var headerText = Encoding.ASCII.GetString(headerBuf.ToArray());
        var lines = headerText.Split("\r\n", StringSplitOptions.RemoveEmptyEntries);
        if (lines.Length == 0) return null;
        var reqParts = lines[0].Split(' ');
        if (reqParts.Length < 2)
            throw new LocalProblemException("bad_request", "Malformed HTTP request line.", 400);
        var method = reqParts[0].ToUpperInvariant();
        var rawTarget = reqParts[1];
        var qIdx = rawTarget.IndexOf('?');
        var path = qIdx >= 0 ? rawTarget[..qIdx] : rawTarget;
        var query = HttpUtility.ParseQueryString(qIdx >= 0 ? rawTarget[(qIdx + 1)..] : "");

        var headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        for (int i = 1; i < lines.Length; i++)
        {
            var colon = lines[i].IndexOf(':');
            if (colon > 0)
            {
                var k = lines[i][..colon].Trim();
                var v = lines[i][(colon + 1)..].Trim();
                headers[k] = headers.TryGetValue(k, out var existing) ? $"{existing}, {v}" : v;
            }
        }

        int bodyLimit = BodyLimitForPath(path);
        string bodyText = "";

        bool hasTe = headers.TryGetValue("transfer-encoding", out var te);
        bool hasCl = headers.TryGetValue("content-length", out var clStr);
        if (hasTe && hasCl)
            throw new LocalProblemException("bad_request", "Request must not contain both Transfer-Encoding and Content-Length.", 400);

        if (hasTe)
        {
            var normalizedTe = (te ?? "").Trim().ToLowerInvariant();
            if (normalizedTe != "chunked")
                throw new LocalProblemException("not_implemented", "Unsupported Transfer-Encoding.", 501);
            bodyText = await ReadChunkedBodyAsync(reader, bodyLimit, ct).ConfigureAwait(false);
        }
        else if (hasCl)
        {
            if (!long.TryParse((clStr ?? "").Trim(), NumberStyles.None, CultureInfo.InvariantCulture, out var cl))
                throw new LocalProblemException("bad_request", "Invalid Content-Length header.", 400);
            if (cl > bodyLimit)
                throw new LocalProblemException("body_too_large", "Request is too large.", 413);
            if (cl > 0)
            {
                var bodyBytes = new byte[(int)cl];
                if (!await reader.ReadExactAsync(bodyBytes, 0, (int)cl, ct).ConfigureAwait(false))
                    throw new LocalProblemException("bad_request", "Incomplete HTTP request body.", 400);
                bodyText = Encoding.UTF8.GetString(bodyBytes);
            }
        }

        return (method, path, query, headers, bodyText);
    }

    private static async Task<string> ReadChunkedBodyAsync(BufferedByteReader reader, int bodyLimit, CancellationToken ct)
    {
        using var ms = new MemoryStream();
        while (true)
        {
            var sizeLine = await reader.ReadCrLfLineAsync(128, ct).ConfigureAwait(false)
                ?? throw new LocalProblemException("bad_request", "Unexpected EOF in chunked request.", 400);
            var semi = sizeLine.IndexOf(';');
            var hexPart = (semi >= 0 ? sizeLine[..semi] : sizeLine).Trim();
            if (hexPart.Length == 0 || !int.TryParse(hexPart, NumberStyles.HexNumber, CultureInfo.InvariantCulture, out var chunkSize) || chunkSize < 0)
                throw new LocalProblemException("bad_request", "Malformed chunked request body.", 400);

            if (chunkSize == 0)
            {
                // Consume up to 64 optional trailer headers followed by the mandatory terminating empty CRLF line.
                bool terminated = false;
                for (int trailer = 0; trailer <= 64; trailer++)
                {
                    var tLine = await reader.ReadCrLfLineAsync(1024, ct).ConfigureAwait(false)
                        ?? throw new LocalProblemException("bad_request", "Unexpected EOF in chunked request trailer.", 400);
                    if (tLine.Length == 0)
                    {
                        terminated = true;
                        break;
                    }
                    if (trailer == 64)
                        throw new LocalProblemException("bad_request", "Too many chunked trailer headers.", 400);
                }
                if (!terminated)
                    throw new LocalProblemException("bad_request", "Incomplete chunked request trailer.", 400);
                break;
            }

            if (ms.Length + chunkSize > bodyLimit)
                throw new LocalProblemException("body_too_large", "Request is too large.", 413);

            var chunk = new byte[chunkSize];
            if (!await reader.ReadExactAsync(chunk, 0, chunkSize, ct).ConfigureAwait(false))
                throw new LocalProblemException("bad_request", "Incomplete chunked request body.", 400);
            ms.Write(chunk, 0, chunkSize);

            var cr = await reader.ReadByteAsync(ct).ConfigureAwait(false);
            var lf = await reader.ReadByteAsync(ct).ConfigureAwait(false);
            if (cr != '\r' || lf != '\n')
                throw new LocalProblemException("bad_request", "Missing CRLF after chunk payload.", 400);
        }
        return Encoding.UTF8.GetString(ms.ToArray());
    }

    private static Task WriteJsonAsync(NetworkStream stream, int status, JsonNode body, CancellationToken ct) =>
        WriteResponseAsync(stream, status, "application/json; charset=utf-8", body.ToJsonString(), ct);

    private static async Task WriteResponseAsync(
        NetworkStream stream,
        int status,
        string contentType,
        string body,
        CancellationToken ct,
        string extraHeaders = "")
    {
        var payload = Encoding.UTF8.GetBytes(body);
        var reason = status switch
        {
            200 => "OK",
            201 => "Created",
            202 => "Accepted",
            400 => "Bad Request",
            401 => "Unauthorized",
            403 => "Forbidden",
            404 => "Not Found",
            409 => "Conflict",
            413 => "Payload Too Large",
            422 => "Unprocessable Entity",
            431 => "Request Header Fields Too Large",
            500 => "Internal Server Error",
            501 => "Not Implemented",
            502 => "Bad Gateway",
            503 => "Service Unavailable",
            504 => "Gateway Timeout",
            _ => "Error"
        };
        var head = Encoding.ASCII.GetBytes(
            $"HTTP/1.1 {status} {reason}\r\n" +
            $"Content-Type: {contentType}\r\n" +
            $"Cache-Control: no-store\r\n" +
            $"X-Content-Type-Options: nosniff\r\n" +
            $"Referrer-Policy: no-referrer\r\n" +
            extraHeaders +
            $"Content-Length: {payload.Length}\r\n" +
            $"Connection: close\r\n\r\n");
        using var writeCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        writeCts.CancelAfter(TimeSpan.FromSeconds(30));
        await stream.WriteAsync(head, writeCts.Token).ConfigureAwait(false);
        await stream.WriteAsync(payload, writeCts.Token).ConfigureAwait(false);
        await stream.FlushAsync(writeCts.Token).ConfigureAwait(false);
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
        var cts = Interlocked.Exchange(ref _cts, null);
        if (cts is not null)
        {
            try { cts.Cancel(); } catch { }
            try { cts.Dispose(); } catch { }
        }
        try { _listener?.Stop(); } catch { }
        _listener = null;
        Controller.Dispose();
    }
}
