using System.Diagnostics;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Net.Sockets;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace Xi.XIcolab;

public sealed class ControlException(HttpStatusCode status, string code, string message) : HttpRequestException(message, null, status)
{
    public string Code { get; } = code;
}

public sealed class WorkbenchCredentials(Uri url, string username, string password)
{
    public Uri Url { get; } = url;
    public string Username { get; } = username;
    public string Password { get; } = password;
}

public sealed class XIcolabClient : IDisposable
{
    public static Uri DefaultServer { get; } = new("http://127.0.0.1:8765");
    private readonly HttpClient http;
    private readonly string token;

    public static bool IsAllowedPrivateHttpHost(string? host)
    {
        if (string.IsNullOrWhiteSpace(host)) return false;
        var normalized = host.Trim().Trim('[', ']');
        if (string.Equals(normalized, "localhost", StringComparison.OrdinalIgnoreCase)) return true;
        if (!IPAddress.TryParse(normalized, out var ip)) return false;
        if (IPAddress.IsLoopback(ip)) return true;
        if (ip.AddressFamily != AddressFamily.InterNetwork) return false;
        var b = ip.GetAddressBytes();
        return b[0] == 10
            || (b[0] == 172 && b[1] >= 16 && b[1] <= 31)
            || (b[0] == 192 && b[1] == 168)
            || (b[0] == 100 && b[1] >= 64 && b[1] <= 127);
    }

    public XIcolabClient(string token, Uri? server = null)
    {
        var origin = server ?? DefaultServer;
        if (!origin.IsAbsoluteUri || origin.UserInfo.Length != 0 || origin.AbsolutePath != "/" ||
            origin.Query.Length != 0 || origin.Fragment.Length != 0 ||
            !(origin.Scheme == "https" || (origin.Scheme == "http" && IsAllowedPrivateHttpHost(origin.Host))))
            throw new ArgumentException("Use HTTPS, a Tailscale/private LAN IP, or local loopback", nameof(server));
        if (!Regex.IsMatch(token, @"\A[A-Za-z0-9_-]{32,128}\z", RegexOptions.CultureInvariant))
            throw new ArgumentException("Invalid control token", nameof(token));
        this.token = token;
        http = new HttpClient(new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false })
            { BaseAddress = origin, Timeout = TimeSpan.FromSeconds(70), MaxResponseContentBufferSize = 2 * 1024 * 1024 };
    }

    private async Task<JsonElement> Request(HttpMethod method, string path, object? body, CancellationToken ct)
    {
        using var request = new HttpRequestMessage(method, path);
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        request.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        if (body is not null) request.Content = JsonContent.Create(body);
        using var response = await http.SendAsync(request, ct).ConfigureAwait(false);
        JsonElement data;
        try
        {
            using var stream = await response.Content.ReadAsStreamAsync(ct).ConfigureAwait(false);
            using var parsed = await JsonDocument.ParseAsync(stream, cancellationToken: ct).ConfigureAwait(false);
            data = parsed.RootElement.Clone();
            if (data.ValueKind != JsonValueKind.Object) throw new JsonException("Expected object");
        }
        catch (JsonException) when (!response.IsSuccessStatusCode)
        {
            throw new ControlException(response.StatusCode, "http_error", $"Control server returned HTTP {(int)response.StatusCode}");
        }
        if (!response.IsSuccessStatusCode)
            throw new ControlException(response.StatusCode, ReadString(data, "code") ?? "http_error",
                ReadString(data, "message") ?? $"Control server returned HTTP {(int)response.StatusCode}");
        return data;
    }

    private static string? ReadString(JsonElement data, string key) =>
        data.TryGetProperty(key, out var value) && value.ValueKind == JsonValueKind.String ? value.GetString() : null;

    public async Task<double> LatencyMillisecondsAsync(CancellationToken ct = default)
    {
        long started = Stopwatch.GetTimestamp();
        await Request(HttpMethod.Get, "/v1/ping", null, ct).ConfigureAwait(false);
        return Stopwatch.GetElapsedTime(started).TotalMilliseconds;
    }

    public Task<JsonElement> StateAsync(CancellationToken ct = default) => Get("/v1/state", ct);
    public Task<JsonElement> CapabilitiesAsync(CancellationToken ct = default) => Get("/v1/capabilities", ct);
    public Task<JsonElement> UsageAsync(CancellationToken ct = default) => Get("/v1/usage", ct);
    public Task<JsonElement> EventsAsync(int limit = 70, CancellationToken ct = default) => Get($"/v1/events?limit={limit}", ct);
    public Task<JsonElement> BeginLoginAsync(CancellationToken ct = default) => Post("/v1/google/login", null, ct);
    public Task<JsonElement> LoginProgressAsync(string id, CancellationToken ct = default) => Get($"/v1/google/login/{Uri.EscapeDataString(id)}", ct);
    public Task<JsonElement> SubmitDriveCallbackAsync(string id, string callbackUrl, CancellationToken ct = default) =>
        Post($"/v1/google/login/{Uri.EscapeDataString(id)}/drive-callback", new { callback_url = callbackUrl }, ct);
    public Task<JsonElement> CompleteLoginAsync(string id, string code, CancellationToken ct = default) =>
        Post($"/v1/google/login/{Uri.EscapeDataString(id)}/complete", new { code }, ct);
    public Task<JsonElement> SaveSecretsAsync(object keys, CancellationToken ct = default) => Put("/v1/secrets", keys, ct);
    public Task<JsonElement> DriveFoldersAsync(string parent = "root", string? page = null, CancellationToken ct = default) =>
        Get($"/v1/drive/folders?parent={Uri.EscapeDataString(parent)}" + (page is null ? "" : $"&page={Uri.EscapeDataString(page)}"), ct);
    public Task<JsonElement> MappingsAsync(CancellationToken ct = default) => Get("/v1/mappings", ct);
    public Task<JsonElement> SaveMappingsAsync(object config, CancellationToken ct = default) => Put("/v1/mappings", config, ct);
    public Task<JsonElement> PreflightAsync(CancellationToken ct = default) => Post("/v1/preflight", null, ct);
    public Task<JsonElement> StartAsync(object selection, CancellationToken ct = default) => Post("/v1/session/start", selection, ct);

    public Task<JsonElement> StopAsync(string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Post("/v1/session/stop", null, ct)
            : Post($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/stop", null, ct);

    public Task<JsonElement> DismissSessionAsync(string sessionId, CancellationToken ct = default) =>
        Request(HttpMethod.Delete, $"/v1/sessions/{Uri.EscapeDataString(sessionId)}", null, ct);

    public Task<JsonElement> SetIdleAsync(int minutes, string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Put("/v1/session/idle", new { minutes }, ct)
            : Put($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/idle", new { minutes }, ct);

    public Task<JsonElement> DownloadAsync(object source, string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Post("/v1/downloads", source, ct)
            : Post($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/downloads", source, ct);

    public Task<JsonElement> FeedbackAsync(string text, string category = "general", CancellationToken ct = default) =>
        Post("/v1/feedback", new { text, category }, ct);
    public Task<JsonElement> ArchiveAsync(string id, CancellationToken ct = default) => Get($"/v1/archives/{Uri.EscapeDataString(id)}", ct);

    public Task<JsonElement> PluginsAsync(CancellationToken ct = default) => Get("/v1/plugins", ct);
    public Task<JsonElement> InspectPluginAsync(string url, CancellationToken ct = default) =>
        Post("/v1/plugins/inspect", new { url }, ct);
    public Task<JsonElement> InstallPluginAsync(object payload, CancellationToken ct = default) =>
        Post("/v1/plugins/install", payload, ct);
    public Task<JsonElement> TogglePluginAsync(string pluginId, bool enabled, CancellationToken ct = default) =>
        Put($"/v1/plugins/{Uri.EscapeDataString(pluginId)}", new { enabled }, ct);
    public Task<JsonElement> UpdatePluginAsync(string pluginId, CancellationToken ct = default) =>
        Post($"/v1/plugins/{Uri.EscapeDataString(pluginId)}/update", null, ct);
    public Task<JsonElement> UninstallPluginAsync(string pluginId, bool deleteWorkflows = false, CancellationToken ct = default) =>
        Request(HttpMethod.Delete, $"/v1/plugins/{Uri.EscapeDataString(pluginId)}?delete_workflows={(deleteWorkflows ? "true" : "false")}", null, ct);
    public Task<JsonElement> DeployPluginAsync(string pluginId, object payload, CancellationToken ct = default) =>
        Post($"/v1/plugins/{Uri.EscapeDataString(pluginId)}/deploy", payload, ct);
    public Task<JsonElement> PluginJobAsync(string jobId, CancellationToken ct = default) =>
        Get($"/v1/plugins/jobs/{Uri.EscapeDataString(jobId)}", ct);
    public Task<JsonElement> CancelPluginJobAsync(string jobId, CancellationToken ct = default) =>
        Post($"/v1/plugins/jobs/{Uri.EscapeDataString(jobId)}/cancel", null, ct);

    public Task<JsonElement> ComfyRestartAsync(object? payload = null, string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Post("/v1/comfy/restart", payload ?? new { }, ct)
            : Post($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/comfy/restart", payload ?? new { }, ct);

    public Task<JsonElement> ComfyLogsAsync(string source = "comfyui", int tail = 200, string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Get($"/v1/comfy/logs?source={Uri.EscapeDataString(source)}&tail={tail}", ct)
            : Get($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/comfy/logs?source={Uri.EscapeDataString(source)}&tail={tail}", ct);

    public Task<JsonElement> ComfySyncNodeAsync(string nodeName, object payload, string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Post($"/v1/comfy/nodes/{Uri.EscapeDataString(nodeName)}/sync", payload, ct)
            : Post($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/comfy/nodes/{Uri.EscapeDataString(nodeName)}/sync", payload, ct);

    public Task<JsonElement> ComfySyncCoreAsync(object payload, string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Post("/v1/comfy/core/sync", payload, ct)
            : Post($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/comfy/core/sync", payload, ct);

    public Task<JsonElement> ComfyPipAsync(object payload, string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Post("/v1/comfy/pip", payload, ct)
            : Post($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/comfy/pip", payload, ct);

    public Task<JsonElement> ComfyProxyAsync(object payload, string? sessionId = null, CancellationToken ct = default) =>
        string.IsNullOrWhiteSpace(sessionId)
            ? Post("/v1/comfy/proxy", payload, ct)
            : Post($"/v1/sessions/{Uri.EscapeDataString(sessionId)}/comfy/proxy", payload, ct);

    public async Task<WorkbenchCredentials> WorkbenchAsync(string? sessionId = null, CancellationToken ct = default)
    {
        var path = string.IsNullOrWhiteSpace(sessionId)
            ? "/v1/workbench"
            : $"/v1/sessions/{Uri.EscapeDataString(sessionId)}/workbench";
        var info = await Get(path, ct).ConfigureAwait(false);
        var url = new Uri(ReadString(info, "url") ?? "", UriKind.Absolute);
        if (url.Scheme != "https" || url.Port != 443 || !Regex.IsMatch(url.Host, @"\A[a-z0-9-]+\.trycloudflare\.com\z") ||
            url.UserInfo.Length != 0 || url.AbsolutePath != "/" || url.Query.Length != 0 || url.Fragment.Length != 0)
            throw new HttpRequestException("Unexpected workbench URL");
        return new WorkbenchCredentials(url, ReadString(info, "username") ?? "", ReadString(info, "password") ?? "");
    }

    private Task<JsonElement> Get(string path, CancellationToken ct) => Request(HttpMethod.Get, path, null, ct);
    private Task<JsonElement> Post(string path, object? body, CancellationToken ct) => Request(HttpMethod.Post, path, body, ct);
    private Task<JsonElement> Put(string path, object body, CancellationToken ct) => Request(HttpMethod.Put, path, body, ct);
    public void Dispose() => http.Dispose();
}
