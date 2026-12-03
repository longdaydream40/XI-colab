using System.Collections.Concurrent;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Xi.XIcolab.Desktop.Models;

namespace Xi.XIcolab.Desktop.LocalEngine;

/// <summary>
/// Full native C# Controller orchestrating multi-session Colab runtimes, 503 auto-retry,
/// hourly Drive token relay, smart model downloads, plugin protocol, and Plan B ComfyUI hot-reload.
/// </summary>
public sealed class LocalControllerService : IDisposable
{
    public const int MaxParallelSessions = 5;
    private const int MaxHistorySessions = 6;
    private const int MaxPluginJobHistory = 12;
    private const int MaxComfyProxyBytes = 8 * 1024 * 1024;
    private const int MaxRemoteRedirects = 5;

    private static readonly UTF8Encoding StrictUtf8 = new(encoderShouldEmitUTF8Identifier: false, throwOnInvalidBytes: true);
    private static readonly UTF8Encoding Utf8NoBom = new(encoderShouldEmitUTF8Identifier: false);
    private static readonly JsonSerializerOptions IndentedJson = new() { WriteIndented = true };

    private static readonly HashSet<string> ActivePhases = new(StringComparer.Ordinal)
        { "queued", "allocating", "booting", "running", "stopping", "release_pending" };
    private static readonly HashSet<string> ActivePluginJobStates = new(StringComparer.Ordinal)
        { "queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu" };
    private static readonly HashSet<string> RetryableAllocCodes = new(StringComparer.Ordinal)
        { "colab_allocation_503", "colab_allocation_timeout", "colab_allocation_connection" };

    private static readonly Regex WorkbenchRx = new(@"\Ahttps://[a-z0-9-]+\.trycloudflare\.com\z", RegexOptions.CultureInvariant);
    private static readonly Regex QuickHostRx = new(@"\A[a-z0-9-]+\.trycloudflare\.com\z", RegexOptions.CultureInvariant);
    private const string QuickTunnelUrl = "https://api.trycloudflare.com/tunnel";
    private const string QuickTunnelUserAgent = "cloudflared/2026.11.2";
    private static readonly Regex ArchiveIdRx = new(@"\A[0-9a-f]{32}\z", RegexOptions.CultureInvariant);
    private static readonly Regex CivitaiDownloadRx = new(@"^/api/download/models/(\d+)(?:/|$)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static readonly Regex CivitaiApiVerRx = new(@"^/api/v1/model-versions/(\d+)(?:/|$)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static readonly Regex CivitaiModelRx = new(@"^/models/(\d+)(?:/|$)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static readonly Regex CivitaiVerQueryRx = new(@"[?&]modelVersionId=(\d+)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static readonly Regex HfFilePathRx = new(@"^/([^/]+/[^/]+)/(?:blob|resolve|raw)/([^/]+)/(.+)$", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    private static readonly string[] AllGpus = ["CPU", "T4", "L4", "G4", "A100", "H100"];
    private static readonly HashSet<string> RecommendedGpuSet = new(StringComparer.Ordinal) { "T4", "L4", "G4", "A100", "H100" };
    private static readonly string[] AllModelCategories =
    [
        "animatediff_models", "audio_encoders", "checkpoints", "classifiers", "clip", "clip_vision",
        "configs", "controlnet", "diffusion_models", "embeddings", "gligen", "hypernetworks",
        "ipadapter", "latent_upscale_models", "loras", "model_patches", "photomaker", "pulid",
        "sam", "sams", "style_models", "text_encoders", "ultralytics", "ultralytics_bbox",
        "ultralytics_segm", "unet", "upscale_models", "vae", "vae_approx"
    ];
    private static readonly HashSet<string> AllModelCategorySet = new(AllModelCategories, StringComparer.Ordinal);
    private static readonly HashSet<string> AllowedProxyMethods = new(StringComparer.Ordinal) { "GET", "POST", "PUT", "DELETE" };

    public LocalStateStore Store { get; }
    public LocalGoogleAndDrive Google { get; }
    public LocalColabClient Colab { get; }
    public bool DevMode { get; set; }

    private readonly object _lock = new();
    private readonly object _pluginLock = new();
    private readonly object _usageLock = new();
    private readonly HttpClient _http = new(new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false })
    {
        Timeout = Timeout.InfiniteTimeSpan,
    };
    private readonly HttpClient _pluginHttp;
    private readonly ConcurrentDictionary<string, double> _nextDriveRefresh = new();
    private readonly ConcurrentDictionary<string, double> _workerSeen = new();
    private readonly ConcurrentDictionary<string, int> _tunnelProvisions = new();
    private readonly ConcurrentDictionary<string, bool> _inProgress = new();
    private readonly Dictionary<string, JsonObject> _pluginJobs = new(StringComparer.Ordinal);
    private readonly Dictionary<string, CancellationTokenSource> _pluginCancels = new(StringComparer.Ordinal);
    private readonly CancellationTokenSource _shutdown = new();
    private readonly CancellationToken _shutdownToken;
    private readonly Task _monitorTask;
    private JsonObject? _usageCache;
    private double _usageAt;
    private long _usageGeneration;
    private int _tickBusy;
    private int _disposed;

    public LocalControllerService(LocalStateStore store, LocalGoogleAndDrive google, LocalColabClient colab)
    {
        Store = store;
        Google = google;
        Colab = colab;
        _pluginHttp = CreatePluginHttpClient();
        _shutdownToken = _shutdown.Token;
        RecoverOrphanedSessions();
        _monitorTask = Task.Run(() => MonitorLoopAsync(_shutdownToken));
    }

    private static HttpClient CreatePluginHttpClient()
    {
        var handler = new SocketsHttpHandler
        {
            AllowAutoRedirect = false,
            UseCookies = false,
            AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate,
            ConnectCallback = ConnectPluginSocketAsync,
        };
        return new HttpClient(handler)
        {
            Timeout = Timeout.InfiniteTimeSpan,
        };
    }

    private static async ValueTask<Stream> ConnectPluginSocketAsync(SocketsHttpConnectionContext context, CancellationToken ct)
    {
        IPAddress[] addrs;
        try
        {
            addrs = await Dns.GetHostAddressesAsync(context.DnsEndPoint.Host, ct).ConfigureAwait(false);
        }
        catch (SocketException ex)
        {
            throw new HttpRequestException($"DNS resolution failed for {context.DnsEndPoint.Host}.", ex);
        }

        if (addrs.Length == 0 || !addrs.All(PluginValidation.IsPublicIpAddress))
            throw new LocalProblemException("invalid_plugin_url", "Plugin URL host did not resolve exclusively to public addresses.", 422);

        Exception? lastError = null;
        foreach (var ip in addrs)
        {
            var socket = new Socket(ip.AddressFamily, SocketType.Stream, ProtocolType.Tcp) { NoDelay = true };
            try
            {
                await socket.ConnectAsync(ip, context.DnsEndPoint.Port, ct).ConfigureAwait(false);
                return new NetworkStream(socket, ownsSocket: true);
            }
            catch (Exception ex)
            {
                socket.Dispose();
                if (ct.IsCancellationRequested) throw;
                lastError = ex;
            }
        }
        throw new HttpRequestException("Could not connect to any resolved public address.", lastError);
    }

    private void RecoverOrphanedSessions()
    {
        List<string> recovered = [];
        lock (_lock)
        {
            var sessions = LoadSessions();
            bool changed = false;
            foreach (var kv in sessions)
            {
                if (kv.Value is not JsonObject s) continue;
                var phase = s["phase"]?.GetValue<string>() ?? "idle";
                if (phase is "queued" or "allocating" or "booting" or "running" or "stopping")
                {
                    s["phase"] = "release_pending";
                    s["detail"] = "controller_restarted";
                    s["reason"] = "controller_restarted";
                    s["updated_at"] = LocalStateStore.UtcStamp();
                    recovered.Add(kv.Key);
                    changed = true;
                }
            }
            if (changed) SaveSessions(sessions);
        }
        foreach (var sid in recovered)
        {
            Store.AppendEvent(sid, "session_release_pending", new JsonObject
            {
                ["detail"] = "controller_restarted",
                ["reason"] = "controller_restarted",
            });
        }
    }

    private async Task MonitorLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                await TickAsync(ct).ConfigureAwait(false);
            }
            catch { /* keep monitoring */ }
            try { await Task.Delay(4000, ct).ConfigureAwait(false); }
            catch (OperationCanceledException) { break; }
        }
    }

    public JsonObject CapabilitiesJson() => new()
    {
        ["gpu_choices"] = ToJsonArray(AllGpus),
        ["model_categories"] = ToJsonArray(AllModelCategories),
        ["download_sources"] = ToJsonArray(["auto", "direct", "huggingface", "civitai"]),
        ["download_filename_defaults"] = true,
        ["optional_preflight"] = true,
        ["cpu_download_mode"] = true,
        ["smart_downloads"] = true,
        ["plugin_protocol"] = 1,
        ["hot_reload"] = true,
        ["dev_mode"] = DevMode,
        ["local_direct_mode"] = true,
        ["max_parallel_sessions"] = MaxParallelSessions,
    };

    public async Task<JsonObject> StateJsonAsync(CancellationToken ct = default)
    {
        var secrets = Store.GetObject("download-secrets.json");
        var pluginsState = PluginsListJson();
        return new JsonObject
        {
            ["session"] = PublicSessionJson(null),
            ["sessions"] = AllPublicSessionsJson(),
            ["google"] = Google.StatusJson(),
            ["usage"] = await UsageAsync(force: false, ct).ConfigureAwait(false),
            ["secrets_configured"] = new JsonObject
            {
                ["civitai_key"] = !string.IsNullOrWhiteSpace(secrets["civitai_key"]?.GetValue<string>()),
                ["huggingface_token"] = !string.IsNullOrWhiteSpace(secrets["huggingface_token"]?.GetValue<string>()),
            },
            ["mappings"] = GetMappings(),
            ["plugins"] = pluginsState["items"]?.DeepClone() ?? new JsonArray(),
            ["plugin_conflicts"] = pluginsState["conflicts"]?.DeepClone() ?? new JsonArray(),
            ["plugin_deploy"] = pluginsState["active_job"]?.DeepClone(),
            ["archive_pending"] = 0,
            ["drive_oauth_configured"] = Google.HasDriveOAuthClient,
            ["server_time"] = LocalStateStore.UtcStamp(),
        };
    }

    public void InvalidateUsageCache()
    {
        lock (_usageLock)
        {
            _usageGeneration++;
            _usageCache = null;
            _usageAt = 0;
        }
    }

    public async Task<JsonObject> UsageAsync(bool force, CancellationToken ct = default)
    {
        if (Google.StatusJson()["colab"] is null)
            return new JsonObject { ["balance"] = null, ["units_per_hour"] = null, ["active_assignments"] = 0, ["stale"] = true };
        var now = NowEpoch();
        long gen;
        lock (_usageLock)
        {
            if (!force && _usageCache is not null && now - _usageAt < 45)
                return (JsonObject)_usageCache.DeepClone();
            gen = _usageGeneration;
        }
        try
        {
            var fresh = await Colab.UsageAsync(ct).ConfigureAwait(false);
            fresh["at"] = now;
            fresh["stale"] = false;
            lock (_usageLock)
            {
                if (_usageGeneration == gen)
                {
                    _usageCache = fresh;
                    _usageAt = now;
                }
                return (JsonObject)fresh.DeepClone();
            }
        }
        catch
        {
            lock (_usageLock)
            {
                if (_usageCache is not null)
                {
                    var copy = (JsonObject)_usageCache.DeepClone();
                    copy["stale"] = true;
                    return copy;
                }
            }
            return new JsonObject { ["balance"] = null, ["units_per_hour"] = null, ["active_assignments"] = 0, ["stale"] = true };
        }
    }

    public JsonObject GetMappings()
    {
        var m = Store.GetObject("mappings.json");
        if (m["folders"] is not JsonObject) m["folders"] = new JsonObject();
        if (m["required_nodes"] is not JsonArray) m["required_nodes"] = new JsonArray();
        if (m["required_models"] is not JsonObject) m["required_models"] = new JsonObject();
        return m;
    }

    public JsonObject SaveMappings(JsonObject body)
    {
        lock (_lock)
        {
            RequireInactive();
            Store.PutNode("mappings.json", body);
            return GetMappings();
        }
    }

    public JsonObject UpdateSecrets(JsonObject body)
    {
        lock (_lock)
        {
            var current = Store.GetObject("download-secrets.json");
            foreach (var key in new[] { "civitai_key", "huggingface_token" })
            {
                if (!body.ContainsKey(key)) continue;
                var val = ReadOptionalString(body, key)?.Trim();
                if (string.IsNullOrEmpty(val))
                {
                    current.Remove(key);
                }
                else
                {
                    if (!RequestValidation.IsPrintableAsciiSecret(val))
                        throw new LocalProblemException("invalid_secret", "Keys must contain printable ASCII with no spaces.", 422);
                    current[key] = val;
                }
            }
            Store.PutNode("download-secrets.json", current);
            return new JsonObject
            {
                ["civitai_key"] = !string.IsNullOrWhiteSpace(TryGetString(current["civitai_key"])),
                ["huggingface_token"] = !string.IsNullOrWhiteSpace(TryGetString(current["huggingface_token"])),
            };
        }
    }

    public async Task<JsonObject> PreflightAsync(CancellationToken ct = default)
    {
        var res = await Google.CheckMappingsAsync(GetMappings(), ct).ConfigureAwait(false);
        res["id"] = Guid.NewGuid().ToString();
        res["expires"] = NowEpoch() + 600;
        return res;
    }

    // -------------------------------------------------------------------------
    // Secret-redacted Feedback Archiving
    // -------------------------------------------------------------------------

    public async Task<JsonObject> SubmitFeedbackAsync(JsonObject req, CancellationToken ct = default)
    {
        var text = ReadOptionalString(req, "text")?.Trim() ?? "";
        if (text.Length == 0 || text.Length > 8000)
            throw new LocalProblemException("validation_error", "Feedback text must be between 1 and 8000 characters.", 422);
        var category = ReadOptionalString(req, "category")?.Trim();
        if (string.IsNullOrWhiteSpace(category)) category = "general";
        if (!RequestValidation.IsValidSlug(category))
            throw new LocalProblemException("validation_error", "Invalid feedback category.", 422);

        var redacted = RedactKnownSecrets(text);
        var archiveId = Guid.NewGuid().ToString("N");
        var primary = PublicSessionJson(null);
        primary.Remove("workbench_url");
        var nowStamp = LocalStateStore.UtcStamp();

        var row = new JsonObject
        {
            ["at"] = nowStamp,
            ["archive_id"] = archiveId,
            ["session_id"] = primary["id"]?.DeepClone(),
            ["event"] = "feedback",
            ["category"] = category,
            ["text"] = redacted,
            ["session"] = primary,
        };

        Store.AppendEvent(primary["id"]?.GetValue<string>(), "feedback", new JsonObject
        {
            ["archive_id"] = archiveId,
            ["category"] = category,
            ["text"] = redacted,
        });

        string state = "saved_locally";
        string? savedAt = null;
        var mappings = GetMappings();
        var logsBind = (mappings["folders"] as JsonObject)?["logs"] as JsonObject;
        if (Google.StatusJson()["drive"] is not null && logsBind is not null)
        {
            var fid = logsBind["folder_id"]?.GetValue<string>() ?? "";
            var rel = logsBind["relative"]?.GetValue<string>();
            if (!string.IsNullOrWhiteSpace(fid))
            {
                try
                {
                    var logsDir = await Google.ResolveFolderAsync(fid, rel, requireWrite: true, ct).ConfigureAwait(false);
                    await Google.ArchiveRowAsync(logsDir["id"]!.GetValue<string>(), row, ct).ConfigureAwait(false);
                    state = "saved_to_drive";
                    savedAt = LocalStateStore.UtcStamp();
                }
                catch
                {
                    state = "saved_locally";
                    savedAt = null;
                }
            }
        }

        RecordArchiveReceipt(archiveId, state, savedAt);
        var result = new JsonObject
        {
            ["id"] = archiveId,
            ["state"] = state,
        };
        if (savedAt is not null) result["saved_at"] = savedAt;
        return result;
    }

    public JsonObject GetArchiveReceipt(string archiveId)
    {
        if (string.IsNullOrWhiteSpace(archiveId) || !ArchiveIdRx.IsMatch(archiveId))
            throw new LocalProblemException("validation_error", "Invalid archive receipt ID.", 422);
        var archived = Store.GetObject("archived.json");
        if (archived[archiveId] is not JsonObject entry)
            throw new LocalProblemException("archive_missing", "Archive receipt was not found.", 404);
        var res = new JsonObject
        {
            ["id"] = archiveId,
            ["state"] = entry["state"]?.GetValue<string>() ?? "saved_locally",
        };
        if (entry["saved_at"]?.GetValue<string>() is { Length: > 0 } savedAt)
            res["saved_at"] = savedAt;
        return res;
    }

    private void RecordArchiveReceipt(string archiveId, string state, string? savedAt)
    {
        lock (_lock)
        {
            var archived = Store.GetObject("archived.json");
            archived[archiveId] = new JsonObject
            {
                ["state"] = state,
                ["saved_at"] = savedAt,
                ["at"] = NowEpoch(),
            };
            if (archived.Count > 500)
            {
                var toRemove = archived
                    .OrderBy(kv => (kv.Value as JsonObject)?["at"]?.GetValue<double>() ?? 0)
                    .Take(archived.Count - 500)
                    .Select(kv => kv.Key)
                    .ToList();
                foreach (var k in toRemove) archived.Remove(k);
            }
            Store.PutNode("archived.json", archived);
        }
    }

    private string RedactKnownSecrets(string input)
    {
        var secrets = new List<string>();
        void AddIfSecret(string? v)
        {
            if (!string.IsNullOrWhiteSpace(v) && v.Length >= 6)
                secrets.Add(v);
        }

        var dlSecrets = Store.GetObject("download-secrets.json");
        AddIfSecret(dlSecrets["civitai_key"]?.GetValue<string>());
        AddIfSecret(dlSecrets["huggingface_token"]?.GetValue<string>());

        var grants = Store.GetObject("grants.json");
        foreach (var kv in grants)
        {
            if (kv.Value is not JsonObject g) continue;
            AddIfSecret(g["access"]?.GetValue<string>());
            AddIfSecret(g["refresh"]?.GetValue<string>());
        }

        var oauth = Store.GetObject("drive-oauth.json");
        AddIfSecret(oauth["client_secret"]?.GetValue<string>());

        var localTok = Store.GetObject("local-token.json");
        AddIfSecret(localTok["token"]?.GetValue<string>());

        var sessions = LoadSessions();
        foreach (var kv in sessions)
        {
            if (kv.Value is not JsonObject s) continue;
            AddIfSecret(s["password"]?.GetValue<string>());
            AddIfSecret(s["worker_key"]?.GetValue<string>());
        }

        var output = input;
        foreach (var secret in secrets.OrderByDescending(s => s.Length))
        {
            output = output.Replace(secret, "[redacted]", StringComparison.Ordinal);
        }
        return output;
    }

    // -------------------------------------------------------------------------
    // Multi-session lifecycle
    // -------------------------------------------------------------------------

    private JsonObject LoadSessions() => Store.GetObject("sessions.json");

    private void SaveSessions(JsonObject sessions)
    {
        var ended = sessions
            .Where(kv => kv.Value is JsonObject s && !ActivePhases.Contains(s["phase"]?.GetValue<string>() ?? "idle"))
            .OrderByDescending(kv => (kv.Value as JsonObject)?["at"]?.GetValue<double>() ?? 0)
            .Select(kv => kv.Key)
            .Skip(MaxHistorySessions)
            .ToList();
        foreach (var staleId in ended)
            sessions.Remove(staleId);
        Store.PutNode("sessions.json", sessions);
    }

    public void RequireInactive()
    {
        var sessions = LoadSessions();
        foreach (var kv in sessions)
        {
            var phase = (kv.Value as JsonObject)?["phase"]?.GetValue<string>() ?? "idle";
            if (ActivePhases.Contains(phase) || _inProgress.ContainsKey(kv.Key))
                throw new LocalProblemException("session_active", "Stop active instances before changing this setting.", 409);
        }
    }

    public JsonObject StartSession(JsonObject req)
    {
        var gStatus = Google.StatusJson();
        if (gStatus["drive"] is null || gStatus["colab"] is null)
            throw new LocalProblemException("google_auth_required", "Authorize Google Drive and Colab in Settings first.", 401);
        var mappings = GetMappings();
        if ((mappings["folders"] as JsonObject)?.ContainsKey("logs") != true)
            throw new LocalProblemException("mappings_incomplete", "Configure a writable logs Drive folder first.", 422);

        var gpu = ReadOptionalString(req, "gpu")?.Trim().ToUpperInvariant() ?? "L4";
        if (!AllGpus.Contains(gpu))
            throw new LocalProblemException("validation_error", $"Unsupported GPU tier: {gpu}", 422);
        var highMem = ReadOptionalBool(req, "high_memory") ?? false;
        var idleMin = Math.Clamp(ReadOptionalInt(req, "idle_minutes") ?? 30, 5, 120);
        var maxMin = Math.Clamp(ReadOptionalInt(req, "max_runtime_minutes") ?? 240, 20, 720);

        JsonObject? runtimePlan = gpu == "CPU" ? null : CompilePluginPlan(mappings);

        var sid = Guid.NewGuid().ToString();
        JsonObject session;
        lock (_lock)
        {
            var sessions = LoadSessions();
            int activeCount = sessions.Count(kv => ActivePhases.Contains((kv.Value as JsonObject)?["phase"]?.GetValue<string>() ?? ""));
            if (activeCount >= MaxParallelSessions)
                throw new LocalProblemException("too_many_sessions", $"Maximum of {MaxParallelSessions} concurrent instances allowed.", 409);

            session = new JsonObject
            {
                ["id"] = sid,
                ["alloc_id"] = sid,
                ["alloc_ids"] = new JsonArray(sid),
                ["phase"] = "queued",
                ["detail"] = "preflight_recheck",
                ["mode"] = gpu == "CPU" ? "download_only" : "comfyui",
                ["gpu"] = gpu,
                ["high_memory"] = highMem,
                ["progress"] = 0,
                ["retry_attempt"] = 0,
                ["idle_minutes"] = idleMin,
                ["max_runtime_minutes"] = maxMin,
                ["password"] = RandomUrlSafe(27),
                ["worker_key"] = RandomUrlSafe(36),
                ["created_at"] = LocalStateStore.UtcStamp(),
                ["updated_at"] = LocalStateStore.UtcStamp(),
                ["at"] = NowEpoch(),
                ["tasks"] = new JsonObject(),
                ["mounts"] = new JsonArray(),
                ["events"] = new JsonArray(),
            };
            sessions[sid] = session;
            SaveSessions(sessions);
            _workerSeen.TryRemove(sid, out _);
            _inProgress[sid] = true;
        }
        Store.AppendEvent(sid, "session_queued", new JsonObject { ["gpu"] = gpu });
        _ = Task.Run(() => LaunchSessionAsync(sid, mappings, runtimePlan));
        return PublicSessionJson(session);
    }

    private static void RecordAllocId(JsonObject session, string allocId)
    {
        if (string.IsNullOrWhiteSpace(allocId)) return;
        if (session["alloc_ids"] is not JsonArray arr)
        {
            arr = new JsonArray();
            session["alloc_ids"] = arr;
        }
        bool exists = arr.Any(n => string.Equals(TryGetString(n), allocId, StringComparison.Ordinal));
        if (!exists) arr.Add(allocId);
    }

    private async Task<ColabAssignment> AllocateWithRetryAsync(string sid, string gpu, bool highMem, string initialAllocId, CancellationToken ct)
    {
        string allocId = initialAllocId;
        UpdateSession(sid, null, s => RecordAllocId(s, allocId));
        int[] retryDelays = [5, 10, 16];
        int maxAttempts = 1 + retryDelays.Length;

        for (int attempt = 0; attempt < maxAttempts; attempt++)
        {
            try
            {
                return await Colab.AllocateAsync(allocId, gpu, highMem, ct).ConfigureAwait(false);
            }
            catch (LocalProblemException ex) when (RetryableAllocCodes.Contains(ex.Code) && attempt + 1 < maxAttempts)
            {
                // Check if Colab actually created the assignment despite a transient 503/timeout/connection error.
                bool confirmedNoAssignment = false;
                try
                {
                    var existingEp = await Colab.ReconcileAsync(allocId, gpu, highMem, ct).ConfigureAwait(false);
                    if (!string.IsNullOrWhiteSpace(existingEp))
                    {
                        var found = await Colab.LookupAsync(existingEp, ct).ConfigureAwait(false);
                        if (found is not null) return found;
                    }
                    else
                    {
                        confirmedNoAssignment = true;
                    }
                }
                catch
                {
                    // Reconcile failed; reuse the same allocId on retry so Colab idempotently
                    // returns any existing assignment instead of allocating a second GPU.
                    confirmedNoAssignment = false;
                }

                bool stillAllocating;
                lock (_lock)
                {
                    var latest = LoadSessions()[sid] as JsonObject;
                    stillAllocating = latest is not null && latest["phase"]?.GetValue<string>() == "allocating" && !ct.IsCancellationRequested;
                }
                if (!stillAllocating) throw;

                UpdateSession(sid, "allocating", s =>
                {
                    s["detail"] = "retrying_allocation";
                    s["progress"] = 4;
                    s["error"] = null;
                    s["retry_attempt"] = attempt + 1;
                });

                await Task.Delay(retryDelays[attempt] * 1000, ct).ConfigureAwait(false);

                lock (_lock)
                {
                    var latest = LoadSessions()[sid] as JsonObject;
                    stillAllocating = latest is not null && latest["phase"]?.GetValue<string>() == "allocating" && !ct.IsCancellationRequested;
                }
                if (!stillAllocating) throw;

                if (confirmedNoAssignment)
                {
                    allocId = Guid.NewGuid().ToString();
                    UpdateSession(sid, null, s =>
                    {
                        s["alloc_id"] = allocId;
                        RecordAllocId(s, allocId);
                    });
                }
            }
        }
        throw new LocalProblemException("colab_allocation_503", "Colab could not allocate runtime after retries.", 503);
    }

    private async Task LaunchSessionAsync(string sid, JsonObject mappings, JsonObject? runtimePlan)
    {
        try
        {
            var cur = GetSession(sid);
            if (cur is null) return;
            var gpu = cur["gpu"]!.GetValue<string>();
            var isCpu = gpu == "CPU";
            var highMem = cur["high_memory"]?.GetValue<bool>() ?? false;

            if (!isCpu && runtimePlan is null)
                runtimePlan = CompilePluginPlan(mappings);

            var check = await Google.CheckMappingsAsync(mappings, _shutdownToken).ConfigureAwait(false);
            if (check["ok"]?.GetValue<bool>() != true)
                throw new LocalProblemException("preflight_failed", "Drive folder check failed. Verify folder permissions in Drive Folders.", 409);
            var folders = (JsonObject)check["folders"]!.DeepClone();
            UpdateSession(sid, null, s => s["folders"] = folders.DeepClone());

            if (!isCpu)
            {
                var usage = await UsageAsync(force: true, _shutdownToken).ConfigureAwait(false);
                var bal = usage["balance"]?.GetValue<double>() ?? 0;
                if (bal <= 0)
                    throw new LocalProblemException("compute_units_required", "GPU ComfyUI requires positive Colab compute units. Use CPU mode for free downloads.", 409);
            }

            string allocId;
            lock (_lock)
            {
                var sessions = LoadSessions();
                if (sessions[sid] is not JsonObject latest || latest["phase"]?.GetValue<string>() != "queued" || _shutdownToken.IsCancellationRequested)
                    return;
                allocId = latest["alloc_id"]?.GetValue<string>() ?? sid;
                latest["phase"] = "allocating";
                latest["detail"] = "requesting_selected_gpu";
                latest["progress"] = 4;
                latest["allocation_attempted"] = true;
                latest["allocation_at"] = NowEpoch();
                latest["updated_at"] = LocalStateStore.UtcStamp();
                SaveSessions(sessions);
            }

            var assignment = await AllocateWithRetryAsync(sid, gpu, highMem, allocId, _shutdownToken).ConfigureAwait(false);

            bool proceedToBoot;
            lock (_lock)
            {
                var sessions = LoadSessions();
                if (sessions[sid] is not JsonObject latest || latest["phase"]?.GetValue<string>() != "allocating" || _shutdownToken.IsCancellationRequested)
                {
                    if (sessions[sid] is JsonObject stoppedSession)
                    {
                        stoppedSession["phase"] = "release_pending";
                        stoppedSession["endpoint"] = assignment.Endpoint;
                        stoppedSession["detail"] = "stop_requested_during_allocation";
                        stoppedSession["updated_at"] = LocalStateStore.UtcStamp();
                        SaveSessions(sessions);
                    }
                    proceedToBoot = false;
                }
                else
                {
                    latest["phase"] = "booting";
                    latest["detail"] = "uploading_worker";
                    latest["endpoint"] = assignment.Endpoint;
                    latest["progress"] = 8;
                    latest["booted_at"] = NowEpoch();
                    latest["updated_at"] = LocalStateStore.UtcStamp();
                    SaveSessions(sessions);
                    proceedToBoot = true;
                }
            }
            if (!proceedToBoot) return;

            var (driveAccess, driveLifetime) = await Google.GetAccessTokenAsync("drive", _shutdownToken).ConfigureAwait(false);
            _nextDriveRefresh[sid] = NowEpoch() + Math.Max(30, driveLifetime - 180);

            var latestForStartup = GetSession(sid)!;
            var startup = new JsonObject
            {
                ["session_id"] = sid,
                ["gpu"] = gpu,
                ["idle_minutes"] = latestForStartup["idle_minutes"]!.GetValue<int>(),
                ["max_runtime_minutes"] = latestForStartup["max_runtime_minutes"]!.GetValue<int>(),
                ["folders"] = folders.DeepClone(),
                ["worker_key"] = latestForStartup["worker_key"]!.GetValue<string>(),
                ["password"] = latestForStartup["password"]!.GetValue<string>(),
                ["broker_url"] = "",
                ["broker_token"] = RandomUrlSafe(45),
                ["drive_access"] = new JsonObject
                {
                    ["access_token"] = driveAccess,
                    ["expires_at"] = (long)NowEpoch() + driveLifetime,
                },
                ["model_kinds"] = ToJsonArray(AllModelCategories),
                ["required_nodes"] = runtimePlan?["required_nodes"]?.DeepClone()
                    ?? (mappings["required_nodes"] as JsonArray)?.DeepClone()
                    ?? new JsonArray(),
                ["required_models"] = mappings["required_models"]?.DeepClone() ?? new JsonObject(),
                ["plugin_nodes"] = runtimePlan?["custom_nodes"]?.DeepClone() ?? new JsonArray(),
                ["plugin_extra_pip"] = runtimePlan?["extra_pip"]?.DeepClone() ?? new JsonArray(),
                ["plugin_comfy_commit"] = runtimePlan?["comfy_commit"]?.DeepClone(),
                ["plugin_comfy_settings"] = runtimePlan?["comfy_settings"]?.DeepClone() ?? new JsonObject(),
                ["plugin_preload_models"] = runtimePlan?["preload_models"]?.DeepClone() ?? new JsonObject(),
                ["dev_mode"] = DevMode,
                ["bundle_sha256"] = mappings["bundle_sha256"]?.DeepClone(),
                ["requirements_sha256"] = mappings["requirements_sha256"]?.DeepClone(),
                ["download_limit"] = 100L * 1024L * 1024L * 1024L,
            };

            await Colab.BootstrapWorkerAsync(assignment, startup, _shutdownToken).ConfigureAwait(false);
            _workerSeen[sid] = NowEpoch();
        }
        catch (Exception ex)
        {
            Colab.StopKeepalive(sid);
            if (_shutdownToken.IsCancellationRequested) return;
            var code = ex is LocalProblemException lp ? lp.Code : "colab_bootstrap_or_allocate_failed";
            var latest = GetSession(sid);
            var attempted = latest?["allocation_attempted"]?.GetValue<bool>() == true;
            UpdateSession(sid, attempted ? "release_pending" : "failed", s =>
            {
                s["detail"] = code;
                s["reason"] = "startup_failed";
                s["error"] = ex.Message;
                if (!attempted)
                {
                    s["password"] = null;
                    s["worker_key"] = null;
                }
            });
            Store.AppendEvent(sid, "session_failed", new JsonObject { ["detail"] = code, ["error"] = ex.Message });
        }
        finally
        {
            _inProgress.TryRemove(sid, out _);
        }
    }

    private async Task TickAsync(CancellationToken ct)
    {
        if (Interlocked.Exchange(ref _tickBusy, 1) != 0) return;
        try
        {
            var sessions = LoadSessions();
            var activeIds = sessions
                .Where(kv => ActivePhases.Contains((kv.Value as JsonObject)?["phase"]?.GetValue<string>() ?? ""))
                .Select(kv => kv.Key)
                .ToList();
            if (activeIds.Count == 1)
            {
                await TickOneSessionAsync(activeIds[0], ct).ConfigureAwait(false);
            }
            else if (activeIds.Count > 1)
            {
                await Task.WhenAll(activeIds.Select(sid => TickOneSessionAsync(sid, ct))).ConfigureAwait(false);
            }
        }
        finally
        {
            Interlocked.Exchange(ref _tickBusy, 0);
        }
    }

    private async Task TickOneSessionAsync(string sid, CancellationToken ct)
    {
        if (_inProgress.ContainsKey(sid)) return;
        var cur = GetSession(sid);
        if (cur is null) return;
        var phase = cur["phase"]?.GetValue<string>() ?? "idle";

        if (phase is "stopping" or "release_pending")
        {
            await ReleaseOneAsync(sid, cur, ct).ConfigureAwait(false);
            return;
        }
        if (phase is not ("booting" or "running")) return;

        var now = NowEpoch();
        if (phase == "booting")
        {
            var bootedAt = cur["booted_at"]?.GetValue<double>() ?? cur["at"]?.GetValue<double>() ?? now;
            if (now - bootedAt > 900)
            {
                Colab.StopKeepalive(sid);
                UpdateSession(sid, null, s =>
                {
                    if (s["phase"]?.GetValue<string>() != "booting") return;
                    s["phase"] = "release_pending";
                    s["detail"] = "startup_timeout";
                    s["reason"] = "startup_failed";
                    if (string.IsNullOrWhiteSpace(s["error"]?.GetValue<string>()))
                        s["error"] = "The runtime did not become ready before the startup deadline.";
                });
                Store.AppendEvent(sid, "session_release_pending", new JsonObject
                {
                    ["detail"] = "startup_timeout",
                    ["reason"] = "startup_failed",
                });
                return;
            }
        }

        var allocAt = cur["allocation_at"]?.GetValue<double>() ?? cur["at"]?.GetValue<double>() ?? now;
        var maxRuntimeMin = cur["max_runtime_minutes"]?.GetValue<int>() ?? 240;
        if (now - allocAt > (maxRuntimeMin + 4) * 60.0)
        {
            StopSession(sid, "runtime_limit");
            return;
        }

        var ep = cur["endpoint"]?.GetValue<string>();
        if (string.IsNullOrWhiteSpace(ep))
        {
            if (phase == "running") StopSession(sid, "worker_unreachable");
            return;
        }

        try
        {
            var assignment = await Colab.LookupAsync(ep, ct).ConfigureAwait(false);
            if (assignment is null)
            {
                Colab.StopKeepalive(sid);
                UpdateSession(sid, phase == "booting" ? "failed" : "stopped", s =>
                {
                    s["detail"] = "colab_assignment_ended";
                    if (phase == "booting")
                    {
                        s["reason"] = "startup_failed";
                        s["error"] = "Colab released the runtime before it became ready.";
                    }
                    s["release_confirmed"] = true;
                    s["url"] = null;
                    s["password"] = null;
                    s["worker_key"] = null;
                });
                _nextDriveRefresh.TryRemove(sid, out _);
                _workerSeen.TryRemove(sid, out _);
                _tunnelProvisions.TryRemove(sid, out _);
                return;
            }
            Colab.TouchKeepalive(sid, assignment);

            // Refresh short-lived Drive access token hourly via private Colab channel
            if (!_nextDriveRefresh.TryGetValue(sid, out var nextAt) || NowEpoch() >= nextAt)
            {
                var (access, life) = await Google.GetAccessTokenAsync("drive", ct).ConfigureAwait(false);
                var payload = new JsonObject { ["access_token"] = access, ["expires_at"] = (long)NowEpoch() + life };
                await Colab.UploadFileAsync(assignment, $"xicolab-{sid.Replace("-", "")}-drive.json", Utf8NoBom.GetBytes(payload.ToJsonString()), ct).ConfigureAwait(false);
                _nextDriveRefresh[sid] = NowEpoch() + Math.Max(30, life - 180);
            }

            var status = await Colab.RemoteJsonAsync(assignment, $"xicolab-{sid.Replace("-", "")}-status.json", ct).ConfigureAwait(false);
            if (status is null)
                throw new InvalidOperationException("Worker has not reported status.");
            var updatedAt = status["updated_at"]?.GetValue<double>() ?? 0;
            if (Math.Abs(NowEpoch() - updatedAt) > 100)
                throw new InvalidOperationException("Stale worker status.");
            _workerSeen[sid] = NowEpoch();

            var wState = status["state"]?.GetValue<string>() ?? "booting";
            var incomingUrl = status["url"]?.GetValue<string>();
            bool publish = wState == "running" && !string.IsNullOrWhiteSpace(incomingUrl) && WorkbenchRx.IsMatch(incomingUrl);
            bool verified = publish && (
                (phase == "running" && string.Equals(cur["url"]?.GetValue<string>(), incomingUrl, StringComparison.Ordinal))
                || await IsWorkbenchReachableAsync(incomingUrl!, cur["password"]?.GetValue<string>() ?? "", ct).ConfigureAwait(false));

            if (wState == "failed")
            {
                Colab.StopKeepalive(sid);
                UpdateSession(sid, null, s =>
                {
                    if (s["phase"]?.GetValue<string>() is not ("booting" or "running")) return;
                    if (status["progress"] is not null) s["progress"] = status["progress"]!.DeepClone();
                    foreach (var k in new[] { "gpu_name", "mode", "mounts", "events" })
                        if (status[k] is not null) s[k] = status[k]!.DeepClone();
                    s["phase"] = "release_pending";
                    s["detail"] = "worker_failed";
                    s["reason"] = "startup_failed";
                    var err = status["error"]?.GetValue<string>() ?? "Worker failed.";
                    s["error"] = err.Length > 340 ? err[..340] : err;
                });
                return;
            }

            bool isDraining = wState is "draining" or "drained";
            if (isDraining) Colab.StopKeepalive(sid);
            bool keepRunningOnTunnelRotate = phase == "running" && !isDraining;
            var nextPhase = verified ? "running" : (isDraining ? "stopping" : (keepRunningOnTunnelRotate ? "running" : "booting"));
            UpdateSession(sid, null, s =>
            {
                if (s["phase"]?.GetValue<string>() is not ("booting" or "running")) return;
                s["phase"] = nextPhase;
                s["detail"] = verified ? (status["detail"]?.GetValue<string>() ?? "ready")
                    : (publish ? "waiting_public_tunnel" : (status["detail"]?.GetValue<string>() ?? "booting"));
                s["progress"] = verified ? 100 : (publish ? 94 : (status["progress"]?.GetValue<int>() ?? 10));
                foreach (var k in new[] { "busy", "queue_running", "queue_pending", "idle_seconds", "health", "flush", "gpu_name", "mode", "mounts", "tasks", "events" })
                    if (status[k] is not null) s[k] = status[k]!.DeepClone();
                if (verified)
                {
                    s["url"] = incomingUrl;
                    s["workbench_verified"] = true;
                    s["error"] = null;
                }
                else if (keepRunningOnTunnelRotate)
                {
                    s["url"] = null;
                    s["workbench_verified"] = false;
                    if (publish) s["error"] = null;
                }
                else if (publish)
                {
                    s["error"] = null;
                }
                if (nextPhase == "stopping")
                {
                    s["reason"] = status["stop_reason"]?.GetValue<string>() ?? "worker_draining";
                    if (status["health"]?.GetValue<string>() == "failed")
                    {
                        var err = status["error"]?.GetValue<string>() ?? "Worker health failed.";
                        s["error"] = err.Length > 340 ? err[..340] : err;
                    }
                    s["stop_deadline"] = NowEpoch() + 75;
                    s["drain_sent"] = true;
                }
            });
            var needQuickTunnel = status["need_quick_tunnel"] is JsonValue nqt && nqt.TryGetValue<int>(out var nqtVal) ? nqtVal : 0;
            if (needQuickTunnel > 0 && wState == "booting")
                MaybeProvisionQuickTunnel(sid, assignment, needQuickTunnel);
        }
        catch (Exception ex) when (ex is not OperationCanceledException || !ct.IsCancellationRequested)
        {
            var lastSeen = _workerSeen.GetOrAdd(sid, _ => now);
            if (phase == "running" && now - lastSeen > 120)
            {
                StopSession(sid, "worker_unreachable");
            }
        }
    }

    private void MaybeProvisionQuickTunnel(string sid, ColabAssignment assignment, int reqSeq)
    {
        if (_shutdownToken.IsCancellationRequested) return;
        if (_tunnelProvisions.TryGetValue(sid, out var existing) && existing == reqSeq) return;
        _tunnelProvisions[sid] = reqSeq;
        _ = Task.Run(() => ProvisionQuickTunnelForWorkerAsync(sid, assignment, reqSeq, _shutdownToken));
    }

    private static byte[]? ValidateQuickTunnelPayload(string raw)
    {
        if (string.IsNullOrWhiteSpace(raw) || raw.Length > 32_768) return null;
        try
        {
            var node = JsonNode.Parse(raw) as JsonObject;
            if (node is null || node["success"] is not JsonValue sv || !sv.TryGetValue<bool>(out var ok) || !ok) return null;
            var res = node["result"] as JsonObject;
            if (res is null) return null;
            var hostname = (TryGetString(res["hostname"]) ?? "").Trim().ToLowerInvariant();
            var id = (TryGetString(res["id"]) ?? "").Trim();
            var accountTag = (TryGetString(res["account_tag"]) ?? "").Trim();
            var secret = (TryGetString(res["secret"]) ?? "").Trim();
            if (!QuickHostRx.IsMatch(hostname) || id.Length == 0 || accountTag.Length == 0 || secret.Length == 0 || secret.Length > 512)
                return null;
            var name = (TryGetString(res["name"]) ?? "qt").Trim();
            if (name.Length > 120) name = name[..120];
            var clean = new JsonObject
            {
                ["success"] = true,
                ["result"] = new JsonObject
                {
                    ["id"] = id,
                    ["name"] = name,
                    ["hostname"] = hostname,
                    ["account_tag"] = accountTag,
                    ["secret"] = secret,
                },
                ["errors"] = new JsonArray(),
            };
            return Utf8NoBom.GetBytes(clean.ToJsonString());
        }
        catch
        {
            return null;
        }
    }

    private async Task ProvisionQuickTunnelForWorkerAsync(string sid, ColabAssignment assignment, int reqSeq, CancellationToken ct)
    {
        int[] delays = [2, 3, 4, 5, 6, 7, 8, 10, 10, 12, 15];
        var uploaded = false;
        try
        {
            for (var attempt = 0; attempt <= delays.Length; attempt++)
            {
                if (ct.IsCancellationRequested) return;
                var cur = GetSession(sid);
                if (cur is null || TryGetString(cur["phase"]) != "booting") return;
                if (!_tunnelProvisions.TryGetValue(sid, out var activeSeq) || activeSeq != reqSeq) return;
                try
                {
                    using var callCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                    callCts.CancelAfter(TimeSpan.FromSeconds(20));
                    using var req = new HttpRequestMessage(HttpMethod.Post, QuickTunnelUrl)
                    {
                        Content = new ByteArrayContent(Array.Empty<byte>()),
                    };
                    req.Content.Headers.ContentType = new MediaTypeHeaderValue("application/json");
                    req.Headers.TryAddWithoutValidation("User-Agent", QuickTunnelUserAgent);
                    using var resp = await _http.SendAsync(req, callCts.Token).ConfigureAwait(false);
                    if ((int)resp.StatusCode == 200)
                    {
                        var body = await resp.Content.ReadAsStringAsync(callCts.Token).ConfigureAwait(false);
                        var clean = ValidateQuickTunnelPayload(body);
                        if (clean is not null)
                        {
                            var nonce = sid.Replace("-", "");
                            await Colab.UploadFileAsync(assignment, $"xicolab-{nonce}-tunnel.json", clean, ct).ConfigureAwait(false);
                            uploaded = true;
                            return;
                        }
                    }
                }
                catch (OperationCanceledException) when (ct.IsCancellationRequested)
                {
                    return;
                }
                catch
                {
                    // retry on transient network or 429 errors
                }
                if (attempt < delays.Length)
                    await Task.Delay(TimeSpan.FromSeconds(delays[attempt]), ct).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException)
        {
            // shutting down
        }
        finally
        {
            if (!uploaded && _tunnelProvisions.TryGetValue(sid, out var curSeq) && curSeq == reqSeq)
                _tunnelProvisions.TryRemove(sid, out _);
        }
    }

    private async Task ReleaseOneAsync(string sid, JsonObject cur, CancellationToken ct)
    {
        Colab.StopKeepalive(sid);
        var deadline = TryGetDouble(cur["stop_deadline"]) ?? 0;
        var curPhase = TryGetString(cur["phase"]);
        try
        {
            var endpointsToRelease = new List<string>();
            var ep = TryGetString(cur["endpoint"]);
            if (!string.IsNullOrWhiteSpace(ep))
            {
                endpointsToRelease.Add(ep);
            }
            else if (TryGetBool(cur["allocation_attempted"]) == true)
            {
                var candidateAllocIds = new List<string>();
                var seenAllocIds = new HashSet<string>(StringComparer.Ordinal);
                if (cur["alloc_ids"] is JsonArray arr)
                {
                    foreach (var item in arr)
                    {
                        var aid = TryGetString(item);
                        if (!string.IsNullOrWhiteSpace(aid) && seenAllocIds.Add(aid))
                            candidateAllocIds.Add(aid);
                    }
                }
                var latestAllocId = TryGetString(cur["alloc_id"]);
                if (!string.IsNullOrWhiteSpace(latestAllocId) && seenAllocIds.Add(latestAllocId))
                    candidateAllocIds.Add(latestAllocId);
                if (candidateAllocIds.Count == 0)
                    candidateAllocIds.Add(sid);

                var gpu = TryGetString(cur["gpu"]) ?? "L4";
                var highMem = TryGetBool(cur["high_memory"]) ?? false;
                foreach (var candidateId in candidateAllocIds)
                {
                    var foundEp = await Colab.ReconcileAsync(candidateId, gpu, highMem, ct).ConfigureAwait(false);
                    if (!string.IsNullOrWhiteSpace(foundEp) && !endpointsToRelease.Contains(foundEp, StringComparer.Ordinal))
                        endpointsToRelease.Add(foundEp);
                }
                ep = endpointsToRelease.FirstOrDefault();
                var allocAt = TryGetDouble(cur["allocation_at"]) ?? TryGetDouble(cur["at"]) ?? NowEpoch();
                if (string.IsNullOrWhiteSpace(ep) && NowEpoch() - allocAt < 180)
                    return;
            }
            if (!string.IsNullOrWhiteSpace(ep) && curPhase == "stopping" && NowEpoch() < deadline)
            {
                if (TryGetBool(cur["drain_sent"]) != true && !string.IsNullOrWhiteSpace(TryGetString(cur["url"])))
                {
                    try { await WorkerCallAsync(cur, "drain", new JsonObject(), 10, ct).ConfigureAwait(false); } catch { }
                    UpdateSession(sid, null, s => s["drain_sent"] = true);
                }
                var assignment = await Colab.LookupAsync(ep, ct).ConfigureAwait(false);
                if (assignment is not null)
                {
                    var w = await Colab.RemoteJsonAsync(assignment, $"xicolab-{sid.Replace("-", "")}-status.json", ct).ConfigureAwait(false);
                    if (TryGetString(w?["state"]) != "drained") return;
                    UpdateSession(sid, null, s => s["flush"] = w?["flush"]?.DeepClone());
                }
            }
            foreach (var targetEp in endpointsToRelease)
                await Colab.ReleaseAsync(targetEp, ct).ConfigureAwait(false);
            var reason = TryGetString(cur["reason"]);
            var finalPhase = reason is "startup_failed" or "worker_health_lost" ? "failed" : "stopped";
            UpdateSession(sid, finalPhase, s =>
            {
                s["detail"] = "release_confirmed";
                s["release_confirmed"] = true;
                if (!string.IsNullOrWhiteSpace(TryGetString(s["url"])) && s["flush"] is null)
                    s["flush"] = "unconfirmed";
                s["url"] = null;
                s["password"] = null;
                s["worker_key"] = null;
            });
            _nextDriveRefresh.TryRemove(sid, out _);
            _workerSeen.TryRemove(sid, out _);
            _tunnelProvisions.TryRemove(sid, out _);
        }
        catch
        {
            if (curPhase != "stopping" || NowEpoch() >= deadline)
                UpdateSession(sid, "release_pending", s => s["detail"] = "release_unconfirmed");
        }
    }

    public JsonObject StopSession(string? sessionId, string reason = "requested")
    {
        string? sidToStop = null;
        JsonObject result;
        lock (_lock)
        {
            var sessions = LoadSessions();
            JsonObject? target;
            if (!string.IsNullOrWhiteSpace(sessionId))
            {
                target = sessions[sessionId] as JsonObject;
            }
            else
            {
                target = sessions.Select(kv => kv.Value as JsonObject)
                    .Where(s => s is not null)
                    .Cast<JsonObject>()
                    .OrderByDescending(s => ActivePhases.Contains(TryGetString(s["phase"]) ?? "") ? 1 : 0)
                    .ThenByDescending(s => TryGetDouble(s["at"]) ?? 0)
                    .FirstOrDefault();
            }
            if (target is null) return PublicSessionJson(null);
            var sid = TryGetString(target["id"]) ?? sessionId ?? "";
            sidToStop = sid;
            var phase = TryGetString(target["phase"]) ?? "idle";
            if (ActivePhases.Contains(phase) && phase is not ("stopping" or "release_pending"))
            {
                target["phase"] = "stopping";
                target["detail"] = "stop_requested";
                target["reason"] = reason;
                target["stop_deadline"] = NowEpoch() + (!string.IsNullOrWhiteSpace(TryGetString(target["url"])) ? 80 : 0);
                target["updated_at"] = LocalStateStore.UtcStamp();
                SaveSessions(sessions);
            }
            result = PublicSessionJson(target);
        }
        if (!string.IsNullOrWhiteSpace(sidToStop))
            Colab.StopKeepalive(sidToStop);
        return result;
    }

    public JsonObject DismissSession(string sessionId)
    {
        lock (_lock)
        {
            var sessions = LoadSessions();
            var target = sessions[sessionId] as JsonObject
                ?? throw new LocalProblemException("session_missing", "Session was not found.", 404);
            var phase = target["phase"]?.GetValue<string>() ?? "idle";
            if (ActivePhases.Contains(phase) || _inProgress.ContainsKey(sessionId))
                throw new LocalProblemException("session_active", "Stop an active instance before dismissing it.", 409);
            sessions.Remove(sessionId);
            SaveSessions(sessions);
        }
        return new JsonObject { ["ok"] = true, ["id"] = sessionId };
    }

    public async Task<JsonObject> SetIdleAsync(int minutes, string? sessionId, CancellationToken ct = default)
    {
        var clamped = Math.Clamp(minutes, 5, 120);
        var cur = RequireRunning(sessionId);
        await WorkerCallAsync(cur, "idle", new JsonObject { ["minutes"] = clamped }, 12, ct).ConfigureAwait(false);
        var sid = cur["id"]!.GetValue<string>();
        UpdateSession(sid, null, s => s["idle_minutes"] = clamped);
        return PublicSessionJson(GetSession(sid));
    }

    public JsonObject Workbench(string? sessionId)
    {
        var cur = RequireRunningGpu(sessionId);
        return new JsonObject
        {
            ["url"] = cur["url"]!.GetValue<string>(),
            ["username"] = "xicolab",
            ["password"] = cur["password"]!.GetValue<string>(),
        };
    }

    public async Task<JsonObject> SubmitDownloadAsync(JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        var sid = sessionId ?? ReadOptionalString(req, "session_id");
        var cur = RequireRunning(sid, preferCpu: string.IsNullOrWhiteSpace(sid));
        var target = ReadOptionalString(req, "target") ?? "";
        if (!AllModelCategorySet.Contains(target))
            throw new LocalProblemException("validation_error", $"Unsupported model category: {target}", 422);
        var folders = cur["folders"] as JsonObject;
        if (folders?[target] is not JsonObject tf || tf["writable"]?.GetValue<bool>() != true)
            throw new LocalProblemException("download_mapping_required", "Select a writable Drive folder for this model category.", 422);

        var data = NormalizeDownloadPayload((JsonObject)req.DeepClone());
        var secrets = Store.GetObject("download-secrets.json");
        var src = data["source"]?.GetValue<string>() ?? "";
        if (src == "civitai") data["credential"] = secrets["civitai_key"]?.GetValue<string>();
        else if (src == "huggingface") data["credential"] = secrets["huggingface_token"]?.GetValue<string>();
        data["id"] = Guid.NewGuid().ToString("N");
        var res = await WorkerCallAsync(cur, "download", data, 15, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        Store.AppendEvent(cur["id"]?.GetValue<string>(), "download_queued", new JsonObject { ["target"] = target, ["source"] = src });
        return res;
    }

    // -------------------------------------------------------------------------
    // Plan B: Live ComfyUI hot-reload, logs, node sync, pip & proxy
    // -------------------------------------------------------------------------

    public async Task<JsonObject> ComfyRestartAsync(JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        var cur = RequireRunningGpu(sessionId);
        var timeout = Math.Clamp(ReadOptionalInt(req, "timeout_seconds") ?? 90, 15, 240);
        var res = await WorkerCallAsync(cur, "restart_comfy", new JsonObject { ["timeout_seconds"] = timeout }, timeout + 20, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        Store.AppendEvent(cur["id"]?.GetValue<string>(), "comfy_restarted");
        return res;
    }

    public async Task<JsonObject> ComfyLogsAsync(string source, int tail, string? sessionId, CancellationToken ct = default)
    {
        var cur = RequireRunning(sessionId);
        var safeTail = Math.Clamp(tail, 1, 1000);
        var res = await WorkerCallAsync(cur, "comfy_logs", new JsonObject { ["source"] = source, ["tail"] = safeTail }, 20, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        return res;
    }

    public async Task<JsonObject> ComfySyncNodeAsync(string nodeName, JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        if (!PluginValidation.IsValidNodeName(nodeName))
            throw new LocalProblemException("validation_error", "Invalid custom node name.", 422);
        var cur = RequireRunningGpu(sessionId);
        var restart = ReadOptionalBool(req, "restart") ?? false;
        var payload = new JsonObject
        {
            ["node_name"] = nodeName,
            ["files"] = req["files"]?.DeepClone() ?? new JsonArray(),
            ["restart"] = restart,
        };
        var res = await WorkerCallAsync(cur, "sync_node", payload, restart ? 120 : 30, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        return res;
    }

    public async Task<JsonObject> ComfySyncCoreAsync(JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        if (!DevMode)
            throw new LocalProblemException("dev_mode_disabled", "Core ComfyUI source syncing is disabled. Enable dev_mode in Settings.", 403);
        var cur = RequireRunningGpu(sessionId);
        var restart = ReadOptionalBool(req, "restart") ?? false;
        var res = await WorkerCallAsync(cur, "sync_core", req, restart ? 120 : 30, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        return res;
    }

    public async Task<JsonObject> ComfyPipAsync(JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        if (req["packages"] is not JsonArray pkgs || pkgs.Count == 0 || pkgs.Count > 20)
            throw new LocalProblemException("validation_error", "Provide 1 to 20 valid pip package specifications.", 422);
        foreach (var item in pkgs)
        {
            var spec = ReadElementString(item, "packages entry");
            if (!PluginValidation.IsSafePipSpec(spec))
                throw new LocalProblemException("validation_error", $"Unsupported or unsafe pip requirement: {spec}", 422);
        }
        var cur = RequireRunningGpu(sessionId);
        var res = await WorkerCallAsync(cur, "pip_install", req, 320, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        return res;
    }

    public async Task<JsonObject> ComfyProxyAsync(JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        var cur = RequireRunningGpu(sessionId);
        var url = cur["url"]!.GetValue<string>();
        var path = ReadOptionalString(req, "path")?.Trim() ?? "/";
        if (!path.StartsWith('/') || path.StartsWith("//", StringComparison.Ordinal) ||
            path.StartsWith("/_xicolab", StringComparison.Ordinal) || path.Contains("..", StringComparison.Ordinal) ||
            path.IndexOfAny(['\r', '\n', '\0', '\\']) >= 0 || path.Length > 1000)
            throw new LocalProblemException("validation_error", "Invalid ComfyUI proxy path.", 422);

        var methodStr = (ReadOptionalString(req, "method") ?? "GET").Trim().ToUpperInvariant();
        if (!AllowedProxyMethods.Contains(methodStr))
            throw new LocalProblemException("validation_error", $"Unsupported HTTP method: {methodStr}", 422);
        var method = methodStr switch
        {
            "POST" => HttpMethod.Post,
            "PUT" => HttpMethod.Put,
            "DELETE" => HttpMethod.Delete,
            _ => HttpMethod.Get,
        };

        using var msg = new HttpRequestMessage(method, url + path);
        var basic = Convert.ToBase64String(Encoding.UTF8.GetBytes($"xicolab:{cur["password"]!.GetValue<string>()}"));
        msg.Headers.Authorization = new AuthenticationHeaderValue("Basic", basic);
        if (req["body"] is JsonNode body)
            msg.Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json");

        using var callCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        callCts.CancelAfter(TimeSpan.FromSeconds(45));
        try
        {
            using var resp = await _http.SendAsync(msg, HttpCompletionOption.ResponseHeadersRead, callCts.Token).ConfigureAwait(false);
            var (rawBytes, truncated) = await ReadBoundedStreamAsync(resp.Content, MaxComfyProxyBytes, throwOnOverflow: false, callCts.Token).ConfigureAwait(false);
            var text = Encoding.UTF8.GetString(rawBytes);
            var ctype = resp.Content.Headers.ContentType?.ToString() ?? "";
            bool isJson = ctype.Contains("application/json", StringComparison.OrdinalIgnoreCase);
            JsonNode? parsed = isJson && !truncated
                ? TryParseJson(text) ?? JsonValue.Create(text.Length > 65536 ? text[..65536] : text)
                : JsonValue.Create(text.Length > 65536 ? text[..65536] : text);
            return new JsonObject
            {
                ["status"] = (int)resp.StatusCode,
                ["content_type"] = ctype,
                ["data"] = parsed,
                ["truncated"] = truncated,
                ["session_id"] = cur["id"]!.GetValue<string>(),
            };
        }
        catch (Exception ex) when (ex is HttpRequestException or IOException or OperationCanceledException)
        {
            if (ct.IsCancellationRequested) throw;
            throw new LocalProblemException("comfy_unreachable", "Could not reach ComfyUI on the running instance.", 502);
        }
    }

    // -------------------------------------------------------------------------
    // Plugin protocol (inspect / install / toggle / update / uninstall / deploy)
    // -------------------------------------------------------------------------

    public JsonObject PluginsListJson()
    {
        var plugins = Store.GetObject("plugins.json");
        var items = new JsonArray();
        var records = new List<JsonObject>();
        foreach (var kv in plugins)
            if (kv.Value is JsonObject rec) records.Add(rec);
        foreach (var rec in records.OrderBy(r => r["enabled"]?.GetValue<bool>() == true ? 0 : 1).ThenBy(r => r["id"]?.GetValue<string>()))
            items.Add(PluginPublicJson(rec));
        return new JsonObject
        {
            ["items"] = items,
            ["conflicts"] = DetectPluginConflicts(records),
            ["active_job"] = LatestPluginJobJson(),
        };
    }

    public async Task<JsonObject> PluginInspectAsync(string rawUrl, CancellationToken ct = default)
    {
        var (manifest, provider, manifestUrl, rawBase) = await FetchPluginManifestAsync(rawUrl, ct).ConfigureAwait(false);
        var mappings = GetMappings();
        var folders = mappings["folders"] as JsonObject ?? new JsonObject();
        var reqCats = RequiredCategoriesForManifest(manifest);
        var missingCats = reqCats.Where(c => !folders.ContainsKey(c)).ToList();
        var sharedRoot = DetectSharedRoot(folders);
        var existingModels = await CheckExistingModelsOnDriveAsync(manifest, folders, ct).ConfigureAwait(false);
        var warnings = CollectManifestWarnings(manifest);

        var plugins = Store.GetObject("plugins.json");
        var pid = manifest["id"]!.GetValue<string>();
        var sim = plugins.Where(kv => kv.Key != pid).Select(kv => kv.Value as JsonObject).Where(o => o is not null).Cast<JsonObject>().ToList();
        sim.Add(new JsonObject { ["id"] = pid, ["enabled"] = true, ["manifest"] = manifest.DeepClone() });

        var modelsPreview = new JsonArray();
        if (manifest["models"] is JsonArray mArr)
        {
            foreach (var m in mArr.OfType<JsonObject>())
            {
                var copy = (JsonObject)m.DeepClone();
                var mid = m["id"]?.GetValue<string>() ?? "";
                copy["resolved_filename"] = InferModelFilename(m);
                if (existingModels.TryGetValue(mid, out var ex)) copy["exists_on_drive"] = ex;
                modelsPreview.Add(copy);
            }
        }
        return new JsonObject
        {
            ["manifest"] = manifest.DeepClone(),
            ["source_url"] = rawUrl.Trim(),
            ["manifest_url"] = manifestUrl,
            ["raw_base"] = rawBase,
            ["provider"] = provider,
            ["already_installed"] = plugins.ContainsKey(pid),
            ["required_categories"] = ToJsonArray(reqCats),
            ["missing_categories"] = ToJsonArray(missingCats),
            ["shared_root_id"] = sharedRoot,
            ["can_auto_create_folders"] = missingCats.Count > 0 && !string.IsNullOrWhiteSpace(sharedRoot),
            ["warnings"] = warnings,
            ["conflicts"] = DetectPluginConflicts(sim),
            ["models"] = modelsPreview,
        };
    }

    public async Task<JsonObject> PluginInstallAsync(JsonObject req, CancellationToken ct = default)
    {
        var url = ReadOptionalString(req, "url")?.Trim() ?? "";
        var enabled = ReadOptionalBool(req, "enabled") ?? true;
        var autoFolders = ReadOptionalBool(req, "auto_create_folders") ?? true;
        var rootId = ReadOptionalString(req, "root_folder_id");
        var syncWf = ReadOptionalBool(req, "sync_workflows") ?? true;

        var (manifest, provider, manifestUrl, rawBase) = await FetchPluginManifestAsync(url, ct).ConfigureAwait(false);
        var pid = manifest["id"]!.GetValue<string>();
        await CachePluginConfigsAsync(pid, manifest, rawBase, ct).ConfigureAwait(false);

        var created = new List<string>();
        var mappings = GetMappings();
        if (autoFolders && Google.StatusJson()["drive"] is not null)
        {
            var missing = RequiredCategoriesForManifest(manifest)
                .Where(c => (mappings["folders"] as JsonObject)?.ContainsKey(c) != true)
                .ToList();
            if (missing.Count > 0 && (!string.IsNullOrWhiteSpace(rootId) || !string.IsNullOrWhiteSpace(DetectSharedRoot(mappings["folders"] as JsonObject ?? new JsonObject()))))
            {
                (mappings, created) = await EnsurePluginFoldersAsync(manifest, true, rootId, ct).ConfigureAwait(false);
            }
        }
        var synced = syncWf && Google.StatusJson()["drive"] is not null
            ? await SyncPluginAssetsAsync(manifest, rawBase, mappings, ct).ConfigureAwait(false)
            : new JsonObject { ["workflows_synced"] = 0, ["inputs_synced"] = 0 };

        JsonObject record;
        JsonArray conflicts;
        lock (_lock)
        {
            var plugins = Store.GetObject("plugins.json");
            var now = LocalStateStore.UtcStamp();
            record = new JsonObject
            {
                ["id"] = pid,
                ["enabled"] = enabled,
                ["source_url"] = url,
                ["manifest_url"] = manifestUrl,
                ["raw_base"] = rawBase,
                ["provider"] = provider,
                ["installed_at"] = (plugins[pid] as JsonObject)?["installed_at"]?.GetValue<string>() ?? now,
                ["updated_at"] = now,
                ["warnings"] = CollectManifestWarnings(manifest),
                ["manifest"] = manifest.DeepClone(),
            };
            plugins[pid] = record;
            Store.PutNode("plugins.json", plugins);
            conflicts = DetectPluginConflicts(plugins.Select(kv => kv.Value as JsonObject).Where(o => o is not null).Cast<JsonObject>().ToList());
        }
        Store.AppendEvent(null, "plugin_installed", new JsonObject { ["plugin_id"] = pid, ["version"] = manifest["version"]?.DeepClone() });
        return new JsonObject
        {
            ["plugin"] = PluginPublicJson(record),
            ["created_folders"] = ToJsonArray(created),
            ["synced"] = synced,
            ["warnings"] = record["warnings"]!.DeepClone(),
            ["conflicts"] = conflicts,
        };
    }

    public JsonObject PluginToggle(string pluginId, bool enabled)
    {
        if (!PluginValidation.IsValidPluginId(pluginId))
            throw new LocalProblemException("validation_error", "Invalid plugin ID.", 422);
        lock (_lock)
        {
            var plugins = Store.GetObject("plugins.json");
            var rec = plugins[pluginId] as JsonObject
                ?? throw new LocalProblemException("plugin_missing", "Plugin was not found.", 404);
            rec["enabled"] = enabled;
            rec["updated_at"] = LocalStateStore.UtcStamp();
            Store.PutNode("plugins.json", plugins);
            return new JsonObject
            {
                ["plugin"] = PluginPublicJson(rec),
                ["conflicts"] = DetectPluginConflicts(plugins.Select(kv => kv.Value as JsonObject).Where(o => o is not null).Cast<JsonObject>().ToList()),
            };
        }
    }

    public async Task<JsonObject> PluginUpdateAsync(string pluginId, CancellationToken ct = default)
    {
        if (!PluginValidation.IsValidPluginId(pluginId))
            throw new LocalProblemException("validation_error", "Invalid plugin ID.", 422);
        string sourceUrl;
        string? prevVer;
        string? installedAt;
        bool wasEnabled;
        lock (_lock)
        {
            var plugins = Store.GetObject("plugins.json");
            var existing = plugins[pluginId] as JsonObject
                ?? throw new LocalProblemException("plugin_missing", "Plugin was not found.", 404);
            sourceUrl = existing["source_url"]!.GetValue<string>();
            prevVer = (existing["manifest"] as JsonObject)?["version"]?.GetValue<string>();
            installedAt = existing["installed_at"]?.GetValue<string>();
            wasEnabled = existing["enabled"]?.GetValue<bool>() ?? true;
        }

        var (manifest, provider, manifestUrl, rawBase) = await FetchPluginManifestAsync(sourceUrl, ct).ConfigureAwait(false);
        var fetchedId = manifest["id"]!.GetValue<string>();
        if (!string.Equals(fetchedId, pluginId, StringComparison.Ordinal))
        {
            throw new LocalProblemException(
                "plugin_id_mismatch",
                $"Upstream manifest id '{fetchedId}' does not match installed plugin '{pluginId}'.",
                422);
        }

        await CachePluginConfigsAsync(pluginId, manifest, rawBase, ct).ConfigureAwait(false);
        var mappings = GetMappings();
        var synced = Google.StatusJson()["drive"] is not null
            ? await SyncPluginAssetsAsync(manifest, rawBase, mappings, ct).ConfigureAwait(false)
            : new JsonObject { ["workflows_synced"] = 0, ["inputs_synced"] = 0 };

        JsonObject record;
        JsonArray conflicts;
        lock (_lock)
        {
            var plugins = Store.GetObject("plugins.json");
            var now = LocalStateStore.UtcStamp();
            record = new JsonObject
            {
                ["id"] = pluginId,
                ["enabled"] = wasEnabled,
                ["source_url"] = sourceUrl,
                ["manifest_url"] = manifestUrl,
                ["raw_base"] = rawBase,
                ["provider"] = provider,
                ["installed_at"] = installedAt ?? now,
                ["updated_at"] = now,
                ["warnings"] = CollectManifestWarnings(manifest),
                ["manifest"] = manifest.DeepClone(),
            };
            plugins[pluginId] = record;
            Store.PutNode("plugins.json", plugins);
            conflicts = DetectPluginConflicts(plugins.Select(kv => kv.Value as JsonObject).Where(o => o is not null).Cast<JsonObject>().ToList());
        }
        Store.AppendEvent(null, "plugin_updated", new JsonObject { ["plugin_id"] = pluginId, ["version"] = manifest["version"]?.DeepClone() });
        return new JsonObject
        {
            ["plugin"] = PluginPublicJson(record),
            ["previous_version"] = prevVer,
            ["synced"] = synced,
            ["warnings"] = record["warnings"]!.DeepClone(),
            ["conflicts"] = conflicts,
        };
    }

    public async Task<JsonObject> PluginUninstallAsync(string pluginId, bool deleteWorkflows, CancellationToken ct = default)
    {
        if (!PluginValidation.IsValidPluginId(pluginId))
            throw new LocalProblemException("validation_error", "Invalid plugin ID.", 422);
        lock (_lock)
        {
            var plugins = Store.GetObject("plugins.json");
            if (!plugins.ContainsKey(pluginId))
                throw new LocalProblemException("plugin_missing", "Plugin was not found.", 404);
            plugins.Remove(pluginId);
            Store.PutNode("plugins.json", plugins);

            var cfgParent = Path.GetFullPath(Path.Combine(Store.RootDir, "plugin-configs"));
            var cfgDir = Path.GetFullPath(Path.Combine(cfgParent, pluginId));
            if (cfgDir.StartsWith(cfgParent + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase) && Directory.Exists(cfgDir))
            {
                try { Directory.Delete(cfgDir, recursive: true); } catch { /* best-effort cleanup */ }
            }
        }

        bool wfDeleted = false;
        if (deleteWorkflows && Google.StatusJson()["drive"] is not null)
        {
            var folders = GetMappings()["folders"] as JsonObject;
            if (folders?["workflows"] is JsonObject wfBind)
            {
                try
                {
                    var wfDir = await Google.ResolveFolderAsync(wfBind["folder_id"]!.GetValue<string>(), wfBind["relative"]?.GetValue<string>(), true, ct).ConfigureAwait(false);
                    wfDeleted = await Google.TrashChildFolderAsync(wfDir["id"]!.GetValue<string>(), pluginId, ct).ConfigureAwait(false);
                }
                catch { }
            }
        }
        Store.AppendEvent(null, "plugin_uninstalled", new JsonObject { ["plugin_id"] = pluginId });
        return new JsonObject { ["ok"] = true, ["id"] = pluginId, ["workflows_deleted"] = wfDeleted };
    }

    public JsonObject PluginDeploy(string pluginId, JsonObject req)
    {
        if (!PluginValidation.IsValidPluginId(pluginId))
            throw new LocalProblemException("validation_error", "Invalid plugin ID.", 422);

        var plugins = Store.GetObject("plugins.json");
        var rec = plugins[pluginId] as JsonObject
            ?? throw new LocalProblemException("plugin_missing", "Install the plugin before deploying.", 404);

        var manifest = (JsonObject)rec["manifest"]!.DeepClone();
        var allModels = (manifest["models"] as JsonArray)?.OfType<JsonObject>().ToList() ?? [];
        HashSet<string>? wanted = null;
        if (req.TryGetPropertyValue("model_ids", out var modelIdsNode) && modelIdsNode is not null)
        {
            if (modelIdsNode is not JsonArray modelIdsArr)
                throw new LocalProblemException("validation_error", "Field 'model_ids' must be an array of strings.", 422);
            wanted = new HashSet<string>(StringComparer.Ordinal);
            foreach (var n in modelIdsArr)
            {
                var idStr = ReadElementString(n, "model_ids entry");
                if (!string.IsNullOrEmpty(idStr)) wanted.Add(idStr);
            }
        }
        _ = ReadOptionalBool(req, "auto_create_folders");
        _ = ReadOptionalString(req, "root_folder_id");
        _ = ReadOptionalBool(req, "sync_workflows");
        _ = ReadOptionalBool(req, "auto_launch_cpu");
        _ = ReadOptionalBool(req, "auto_release_cpu");
        var selected = wanted is null
            ? allModels.Where(m => TryGetBool(m["required"]) != false).ToList()
            : allModels.Where(m => TryGetString(m["id"]) is { } mid && wanted.Contains(mid)).ToList();

        var jobId = Guid.NewGuid().ToString("N");
        var items = new JsonArray();
        foreach (var m in selected)
        {
            items.Add(new JsonObject
            {
                ["id"] = m["id"]?.GetValue<string>() ?? "",
                ["name"] = m["name"]?.GetValue<string>() ?? InferModelFilename(m) ?? "",
                ["target"] = m["target"]?.GetValue<string>() ?? "",
                ["filename"] = InferModelFilename(m),
                ["state"] = "pending",
                ["bytes"] = 0L,
                ["total_bytes"] = null,
                ["error"] = null,
            });
        }
        var job = new JsonObject
        {
            ["id"] = jobId,
            ["plugin_id"] = pluginId,
            ["plugin_name"] = manifest["name"]?.GetValue<string>() ?? pluginId,
            ["state"] = "queued",
            ["detail"] = "queued",
            ["workflows_synced"] = 0,
            ["inputs_synced"] = 0,
            ["total_models"] = selected.Count,
            ["completed_models"] = 0,
            ["skipped_models"] = 0,
            ["failed_models"] = 0,
            ["items"] = items,
            ["error"] = null,
            ["at"] = NowEpoch(),
        };

        var cts = new CancellationTokenSource();
        CancellationToken jobToken;
        JsonObject snapshot;
        lock (_pluginLock)
        {
            if (_pluginJobs.Values.Any(j => ActivePluginJobStates.Contains(j["state"]?.GetValue<string>() ?? "")))
            {
                cts.Dispose();
                throw new LocalProblemException("plugin_deploy_busy", "Another plugin deployment job is already in progress.", 409);
            }
            PrunePluginJobsLocked(reserveSlot: true);
            _pluginJobs[jobId] = job;
            _pluginCancels[jobId] = cts;
            jobToken = cts.Token;
            snapshot = (JsonObject)job.DeepClone();
        }

        _ = Task.Run(() => RunPluginDeployAsync(jobId, (JsonObject)rec.DeepClone(), manifest, selected, (JsonObject)req.DeepClone(), cts, jobToken));
        return snapshot;
    }

    public JsonObject GetPluginJob(string jobId)
    {
        lock (_pluginLock)
        {
            return _pluginJobs.TryGetValue(jobId, out var job)
                ? (JsonObject)job.DeepClone()
                : throw new LocalProblemException("plugin_job_missing", "Plugin deploy job not found.", 404);
        }
    }

    public JsonObject CancelPluginJob(string jobId)
    {
        lock (_pluginLock)
        {
            if (!_pluginJobs.TryGetValue(jobId, out var job))
                throw new LocalProblemException("plugin_job_missing", "Plugin deploy job not found.", 404);
            if (_pluginCancels.TryGetValue(jobId, out var cts))
            {
                try { cts.Cancel(); } catch { /* ignore */ }
            }
            if (ActivePluginJobStates.Contains(job["state"]?.GetValue<string>() ?? ""))
                job["detail"] = "cancelling";
            return (JsonObject)job.DeepClone();
        }
    }

    private void MutatePluginJob(string jobId, Action<JsonObject> mutate)
    {
        lock (_pluginLock)
        {
            if (_pluginJobs.TryGetValue(jobId, out var job))
                mutate(job);
        }
    }

    private void PrunePluginJobsLocked(bool reserveSlot = false)
    {
        int limit = reserveSlot ? MaxPluginJobHistory - 1 : MaxPluginJobHistory;
        while (_pluginJobs.Count > limit)
        {
            var oldestCompleted = _pluginJobs
                .Where(kv => !ActivePluginJobStates.Contains(kv.Value["state"]?.GetValue<string>() ?? ""))
                .OrderBy(kv => kv.Value["at"]?.GetValue<double>() ?? 0)
                .Select(kv => kv.Key)
                .FirstOrDefault();
            if (oldestCompleted is null) break;
            _pluginJobs.Remove(oldestCompleted);
            _pluginCancels.Remove(oldestCompleted);
        }
    }

    private async Task RunPluginDeployAsync(
        string jobId,
        JsonObject rec,
        JsonObject manifest,
        List<JsonObject> models,
        JsonObject req,
        CancellationTokenSource cts,
        CancellationToken ct)
    {
        string? autoCpuSid = null;
        try
        {
            MutatePluginJob(jobId, j => { j["state"] = "syncing_assets"; j["detail"] = "ensuring_folders_and_workflows"; });
            var autoFolders = req["auto_create_folders"]?.GetValue<bool>() ?? true;
            var rootId = req["root_folder_id"]?.GetValue<string>();
            var (mappings, created) = await EnsurePluginFoldersAsync(manifest, autoFolders, rootId, ct).ConfigureAwait(false);
            MutatePluginJob(jobId, j => j["created_folders"] = ToJsonArray(created));
            if (req["sync_workflows"]?.GetValue<bool>() != false)
            {
                var synced = await SyncPluginAssetsAsync(manifest, rec["raw_base"]!.GetValue<string>(), mappings, ct).ConfigureAwait(false);
                var wfSynced = synced["workflows_synced"]?.GetValue<int>() ?? 0;
                var inSynced = synced["inputs_synced"]?.GetValue<int>() ?? 0;
                MutatePluginJob(jobId, j => { j["workflows_synced"] = wfSynced; j["inputs_synced"] = inSynced; });
            }
            if (ct.IsCancellationRequested)
            {
                MutatePluginJob(jobId, j => { j["state"] = "cancelled"; j["detail"] = "cancelled"; });
                return;
            }

            var existing = await CheckExistingModelsOnDriveAsync(manifest, mappings["folders"] as JsonObject ?? new JsonObject(), ct).ConfigureAwait(false);
            var pending = new List<(int Idx, JsonObject Model)>();
            MutatePluginJob(jobId, j =>
            {
                var items = (JsonArray)j["items"]!;
                for (int i = 0; i < models.Count; i++)
                {
                    var mid = models[i]["id"]?.GetValue<string>() ?? "";
                    if (existing.TryGetValue(mid, out var ex) && ex)
                    {
                        ((JsonObject)items[i]!)["state"] = "skipped_exists";
                        j["skipped_models"] = (j["skipped_models"]?.GetValue<int>() ?? 0) + 1;
                    }
                    else
                    {
                        pending.Add((i, models[i]));
                    }
                }
            });
            if (pending.Count == 0)
            {
                MutatePluginJob(jobId, j => { j["state"] = "succeeded"; j["detail"] = "all_models_ready"; });
                return;
            }

            var targetSid = FindRunningSessionForTargets(pending.Select(p => p.Model["target"]?.GetValue<string>() ?? "").ToHashSet());
            if (targetSid is null)
            {
                if (req["auto_launch_cpu"]?.GetValue<bool>() == false)
                    throw new LocalProblemException("worker_not_running", "No running instance with required writable folders is available.", 409);
                MutatePluginJob(jobId, j => { j["state"] = "launching_cpu"; j["detail"] = "starting_cpu_download_runtime"; });
                var launched = StartSession(new JsonObject { ["gpu"] = "CPU", ["idle_minutes"] = 15, ["max_runtime_minutes"] = 240 });
                autoCpuSid = launched["id"]!.GetValue<string>();
                targetSid = autoCpuSid;
                var deadline = NowEpoch() + 360;
                bool cpuReady = false;
                while (NowEpoch() < deadline)
                {
                    ct.ThrowIfCancellationRequested();
                    var s = GetSession(autoCpuSid);
                    var p = s?["phase"]?.GetValue<string>();
                    if (p == "running" && !string.IsNullOrWhiteSpace(s?["url"]?.GetValue<string>()))
                    {
                        cpuReady = true;
                        break;
                    }
                    if (p is "failed" or "stopped" or "stopping" or "release_pending")
                        throw new LocalProblemException("cpu_launch_failed", s?["error"]?.GetValue<string>() ?? "Temporary CPU instance failed.", 502);
                    await Task.Delay(1500, ct).ConfigureAwait(false);
                }
                if (!cpuReady)
                    throw new LocalProblemException("cpu_launch_timeout", "Timed out waiting for temporary CPU download instance.", 504);
            }

            MutatePluginJob(jobId, j => { j["state"] = "downloading"; j["detail"] = "downloading_models"; });
            foreach (var (idx, model) in pending)
            {
                ct.ThrowIfCancellationRequested();
                MutatePluginJob(jobId, j => ((JsonObject)((JsonArray)j["items"]!)[idx]!)["state"] = "downloading");
                try
                {
                    var dl = await SubmitDownloadAsync(model, targetSid, ct).ConfigureAwait(false);
                    var tid = dl["id"]!.GetValue<string>();
                    var initialFilename = TryGetString(dl["filename"]);
                    if (!string.IsNullOrWhiteSpace(initialFilename))
                    {
                        MutatePluginJob(jobId, j => ((JsonObject)((JsonArray)j["items"]!)[idx]!)["filename"] = initialFilename);
                    }
                    while (true)
                    {
                        ct.ThrowIfCancellationRequested();
                        var sess = GetSession(targetSid);
                        var tState = (sess?["tasks"] as JsonObject)?[tid] as JsonObject;
                        if (tState is not null)
                        {
                            var bytes = TryGetLong(tState["bytes"]) ?? 0L;
                            var totalBytes = tState["total_bytes"]?.DeepClone();
                            var st = TryGetString(tState["state"]);
                            var errMsg = TryGetString(tState["error"]);
                            var resolvedFilename = TryGetString(tState["filename"]);
                            bool done = false;
                            MutatePluginJob(jobId, j =>
                            {
                                var item = (JsonObject)((JsonArray)j["items"]!)[idx]!;
                                item["bytes"] = bytes;
                                item["total_bytes"] = totalBytes;
                                if (!string.IsNullOrWhiteSpace(resolvedFilename))
                                    item["filename"] = resolvedFilename;
                                if (st == "succeeded")
                                {
                                    item["state"] = "succeeded";
                                    j["completed_models"] = (TryGetInt(j["completed_models"]) ?? 0) + 1;
                                    done = true;
                                }
                                else if (st == "failed")
                                {
                                    item["state"] = "failed";
                                    item["error"] = string.IsNullOrWhiteSpace(errMsg) ? "Model download failed." : errMsg;
                                    j["failed_models"] = (TryGetInt(j["failed_models"]) ?? 0) + 1;
                                    done = true;
                                }
                            });
                            if (done) break;
                        }
                        if (TryGetString(sess?["phase"]) != "running")
                        {
                            var sessErr = TryGetString(sess?["error"]);
                            var stopMsg = !string.IsNullOrWhiteSpace(sessErr)
                                ? $"Download session stopped unexpectedly: {sessErr}"
                                : "Download session stopped unexpectedly before completing this model.";
                            MutatePluginJob(jobId, j =>
                            {
                                var item = (JsonObject)((JsonArray)j["items"]!)[idx]!;
                                item["state"] = "failed";
                                item["error"] = stopMsg;
                                j["failed_models"] = (TryGetInt(j["failed_models"]) ?? 0) + 1;
                            });
                            break;
                        }
                        await Task.Delay(1000, ct).ConfigureAwait(false);
                    }
                }
                catch (Exception ex) when (ex is not OperationCanceledException)
                {
                    MutatePluginJob(jobId, j =>
                    {
                        var item = (JsonObject)((JsonArray)j["items"]!)[idx]!;
                        item["state"] = "failed";
                        item["error"] = ex.Message;
                        j["failed_models"] = (TryGetInt(j["failed_models"]) ?? 0) + 1;
                    });
                }
            }
            MutatePluginJob(jobId, j =>
            {
                var failed = TryGetInt(j["failed_models"]) ?? 0;
                j["state"] = failed > 0 ? "failed" : "succeeded";
                j["detail"] = failed > 0 ? "some_models_failed" : "completed";
                if (failed > 0 && string.IsNullOrWhiteSpace(TryGetString(j["error"])))
                {
                    var firstErr = (j["items"] as JsonArray)?
                        .OfType<JsonObject>()
                        .Select(it => TryGetString(it["error"]))
                        .FirstOrDefault(e => !string.IsNullOrWhiteSpace(e));
                    j["error"] = firstErr ?? $"{failed} model download(s) failed.";
                }
            });
        }
        catch (OperationCanceledException)
        {
            MutatePluginJob(jobId, j => { j["state"] = "cancelled"; j["detail"] = "cancelled"; });
        }
        catch (Exception ex)
        {
            MutatePluginJob(jobId, j => { j["state"] = "failed"; j["error"] = ex.Message; });
        }
        finally
        {
            if (!string.IsNullOrWhiteSpace(autoCpuSid) && req["auto_release_cpu"]?.GetValue<bool>() != false)
            {
                try { StopSession(autoCpuSid, "plugin_deploy_complete"); } catch { }
            }
            lock (_pluginLock)
            {
                _pluginCancels.Remove(jobId);
                PrunePluginJobsLocked();
            }
            cts.Dispose();
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private JsonObject? GetSession(string? sessionId)
    {
        var sessions = LoadSessions();
        if (!string.IsNullOrWhiteSpace(sessionId))
            return sessions[sessionId] as JsonObject;
        return sessions.Select(kv => kv.Value as JsonObject)
            .Where(s => s is not null)
            .Cast<JsonObject>()
            .OrderByDescending(s => ActivePhases.Contains(s["phase"]?.GetValue<string>() ?? "") ? 1 : 0)
            .ThenByDescending(s => s["at"]?.GetValue<double>() ?? 0)
            .FirstOrDefault();
    }

    private void UpdateSession(string sid, string? phase, Action<JsonObject> mutate)
    {
        lock (_lock)
        {
            var sessions = LoadSessions();
            if (sessions[sid] is not JsonObject s) return;
            if (phase is not null) s["phase"] = phase;
            mutate(s);
            s["updated_at"] = LocalStateStore.UtcStamp();
            SaveSessions(sessions);
        }
    }

    private JsonObject RequireRunning(string? sessionId, bool preferCpu = false)
    {
        JsonObject? cur;
        if (!string.IsNullOrWhiteSpace(sessionId))
        {
            cur = GetSession(sessionId);
        }
        else
        {
            var all = LoadSessions().Select(kv => kv.Value as JsonObject).Where(s => s is not null).Cast<JsonObject>()
                .Where(s => s["phase"]?.GetValue<string>() == "running" && WorkbenchRx.IsMatch(s["url"]?.GetValue<string>() ?? "")).ToList();
            cur = (preferCpu ? all.OrderByDescending(s => s["gpu"]?.GetValue<string>() == "CPU" ? 1 : 0) : all.OrderByDescending(s => s["gpu"]?.GetValue<string>() != "CPU" ? 1 : 0))
                .ThenByDescending(s => s["at"]?.GetValue<double>() ?? 0)
                .FirstOrDefault();
        }
        if (cur is null || cur["phase"]?.GetValue<string>() != "running" || !WorkbenchRx.IsMatch(cur["url"]?.GetValue<string>() ?? ""))
            throw new LocalProblemException("worker_not_running", "No running runtime is available.", 409);
        return cur;
    }

    private JsonObject RequireRunningGpu(string? sessionId)
    {
        var cur = RequireRunning(sessionId, preferCpu: false);
        if (cur["gpu"]?.GetValue<string>() == "CPU")
            throw new LocalProblemException("cpu_mode_no_canvas", "CPU download mode does not run ComfyUI.", 409);
        return cur;
    }

    private string? FindRunningSessionForTargets(HashSet<string> needed)
    {
        var running = LoadSessions().Select(kv => kv.Value as JsonObject).Where(s => s is not null).Cast<JsonObject>()
            .Where(s => s["phase"]?.GetValue<string>() == "running" && WorkbenchRx.IsMatch(s["url"]?.GetValue<string>() ?? ""))
            .OrderByDescending(s => s["gpu"]?.GetValue<string>() == "CPU" ? 1 : 0)
            .ThenByDescending(s => s["at"]?.GetValue<double>() ?? 0);
        foreach (var s in running)
        {
            var folders = s["folders"] as JsonObject;
            if (folders is not null && needed.All(t => (folders[t] as JsonObject)?["writable"]?.GetValue<bool>() == true))
                return s["id"]?.GetValue<string>();
        }
        return null;
    }

    private async Task<JsonObject> WorkerCallAsync(JsonObject cur, string cmd, JsonObject data, int readTimeoutSec, CancellationToken ct)
    {
        var url = cur["url"]?.GetValue<string>() ?? "";
        if (!WorkbenchRx.IsMatch(url))
            throw new LocalProblemException("invalid_workbench", "Worker address was not verified.", 502);
        using var req = new HttpRequestMessage(HttpMethod.Post, $"{url}/_xicolab/{cmd}")
        {
            Content = new StringContent(data.ToJsonString(), Encoding.UTF8, "application/json"),
        };
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", cur["worker_key"]?.GetValue<string>() ?? "");
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        cts.CancelAfter(TimeSpan.FromSeconds(readTimeoutSec));
        try
        {
            using var resp = await _http.SendAsync(req, cts.Token).ConfigureAwait(false);
            var text = await resp.Content.ReadAsStringAsync(cts.Token).ConfigureAwait(false);
            var obj = TryParseJson(text) as JsonObject ?? new JsonObject();
            if ((int)resp.StatusCode == 409)
                throw new LocalProblemException("worker_busy", obj["error"]?.GetValue<string>() ?? "Worker is busy.", 409);
            if ((int)resp.StatusCode is 403 or 422)
                throw new LocalProblemException((int)resp.StatusCode == 403 ? "dev_mode_disabled" : "invalid_worker_request", obj["error"]?.GetValue<string>() ?? "Request rejected.", (int)resp.StatusCode);
            if ((int)resp.StatusCode is not (200 or 202))
                throw new LocalProblemException("worker_unavailable", obj["error"]?.GetValue<string>() ?? "Worker did not acknowledge operation.", 502);
            return obj;
        }
        catch (LocalProblemException)
        {
            throw;
        }
        catch (Exception ex) when (ex is HttpRequestException or IOException or OperationCanceledException)
        {
            if (ct.IsCancellationRequested) throw;
            throw new LocalProblemException("worker_unavailable", "Worker did not acknowledge operation.", 502);
        }
    }

    private async Task<bool> IsWorkbenchReachableAsync(string url, string password, CancellationToken ct)
    {
        try
        {
            using var callCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            callCts.CancelAfter(TimeSpan.FromSeconds(10));
            using var anon = await _http.GetAsync(url + "/queue", callCts.Token).ConfigureAwait(false);
            if ((int)anon.StatusCode != 401) return false;
            using var req = new HttpRequestMessage(HttpMethod.Get, url + "/queue");
            req.Headers.Authorization = new AuthenticationHeaderValue("Basic", Convert.ToBase64String(Encoding.UTF8.GetBytes($"xicolab:{password}")));
            using var auth = await _http.SendAsync(req, callCts.Token).ConfigureAwait(false);
            return auth.IsSuccessStatusCode;
        }
        catch { return false; }
    }

    private JsonObject PublicSessionJson(JsonObject? data)
    {
        data ??= GetSession(null) ?? new JsonObject();
        var gpu = TryGetString(data["gpu"]);
        var isCpu = string.Equals(gpu, "CPU", StringComparison.OrdinalIgnoreCase);
        var isRunning = TryGetString(data["phase"]) == "running";
        var url = TryGetString(data["url"]);
        var wbVerified = TryGetBool(data["workbench_verified"]) ?? true;
        var wbAvailable = isRunning && !isCpu && !string.IsNullOrWhiteSpace(url) && wbVerified;
        var res = new JsonObject
        {
            ["phase"] = TryGetString(data["phase"]) ?? "idle",
            ["mode"] = TryGetString(data["mode"]) ?? (isCpu ? "download_only" : "comfyui"),
            ["workbench_available"] = wbAvailable,
            ["workbench_url"] = wbAvailable ? url : null,
        };
        foreach (var k in new[] { "id", "detail", "gpu", "gpu_name", "progress", "retry_attempt", "busy", "queue_running", "queue_pending", "idle_seconds", "idle_minutes", "max_runtime_minutes", "health", "error", "reason", "flush", "release_confirmed", "created_at", "updated_at", "mounts", "tasks", "events" })
            if (data[k] is not null) res[k] = data[k]!.DeepClone();
        return res;
    }

    private JsonArray AllPublicSessionsJson()
    {
        var arr = new JsonArray();
        var ordered = LoadSessions().Select(kv => kv.Value as JsonObject).Where(s => s is not null).Cast<JsonObject>()
            .OrderByDescending(s => ActivePhases.Contains(s["phase"]?.GetValue<string>() ?? "") ? 1 : 0)
            .ThenByDescending(s => s["at"]?.GetValue<double>() ?? 0);
        foreach (var s in ordered) arr.Add(PublicSessionJson(s));
        return arr;
    }

    private static JsonObject NormalizeDownloadPayload(JsonObject req)
    {
        var src = ReadOptionalString(req, "source", "invalid_source")?.Trim() ?? "auto";
        var raw = ReadOptionalString(req, "url", "invalid_source")?.Trim() ?? "";

        if (raw.Length > 0 && raw.All(char.IsDigit) && src is "auto" or "civitai")
        {
            if (!long.TryParse(raw, out var bareVerId) || bareVerId <= 0)
                throw new LocalProblemException("invalid_source", "Invalid Civitai version ID.", 422);
            req["source"] = "civitai";
            if (req["version_id"] is null) req["version_id"] = bareVerId;
            req.Remove("url");
            return req;
        }

        if (raw.Length > 0)
        {
            if (!Uri.TryCreate(raw, UriKind.Absolute, out var uri) || !string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase))
                throw new LocalProblemException("invalid_source", "Only HTTPS model download URLs are allowed.", 422);
            var host = uri.Host.ToLowerInvariant();
            if (host is "civitai.com" or "www.civitai.com" or "civitai.red" or "www.civitai.red")
            {
                if (src == "direct")
                    throw new LocalProblemException("invalid_source", "Choose the dedicated Civitai or auto source for Civitai links.", 422);
                req["source"] = "civitai";
                req.Remove("url");
                var dlMatch = CivitaiDownloadRx.Match(uri.AbsolutePath);
                var apiMatch = CivitaiApiVerRx.Match(uri.AbsolutePath);
                var qsMatch = CivitaiVerQueryRx.Match(uri.Query);
                var modMatch = CivitaiModelRx.Match(uri.AbsolutePath);
                if (dlMatch.Success && long.TryParse(dlMatch.Groups[1].Value, out var dlVerId)) req["version_id"] = dlVerId;
                else if (apiMatch.Success && long.TryParse(apiMatch.Groups[1].Value, out var apiVerId)) req["version_id"] = apiVerId;
                else if (qsMatch.Success && long.TryParse(qsMatch.Groups[1].Value, out var qsVerId)) req["version_id"] = qsVerId;
                else if (modMatch.Success && long.TryParse(modMatch.Groups[1].Value, out var modId)) req["model_id"] = modId;
                else throw new LocalProblemException("invalid_source", "Paste a Civitai model page link, download link, or version ID.", 422);
                return req;
            }
            if (host is "huggingface.co" or "www.huggingface.co")
            {
                if (src == "direct")
                    throw new LocalProblemException("invalid_source", "Choose the dedicated Hugging Face or auto source for Hugging Face links.", 422);
                var unescapedPath = Uri.UnescapeDataString(uri.AbsolutePath);
                var hfMatch = HfFilePathRx.Match(unescapedPath);
                if (!hfMatch.Success)
                    throw new LocalProblemException("invalid_source", "Paste a Hugging Face file URL (containing /blob/ or /resolve/).", 422);
                req["source"] = "huggingface";
                req["repo_id"] = hfMatch.Groups[1].Value;
                req["revision"] = hfMatch.Groups[2].Value;
                req["repo_file"] = hfMatch.Groups[3].Value;
                req.Remove("url");
                return req;
            }
            if (src == "auto")
            {
                req["source"] = "direct";
                return req;
            }
        }

        if (src == "auto")
        {
            if (req["version_id"] is not null || req["model_id"] is not null)
                req["source"] = "civitai";
            else if (!string.IsNullOrWhiteSpace(ReadOptionalString(req, "repo_id", "invalid_source")) && !string.IsNullOrWhiteSpace(ReadOptionalString(req, "repo_file", "invalid_source")))
                req["source"] = "huggingface";
            else
                throw new LocalProblemException("invalid_source", "Paste a Civitai, Hugging Face, or HTTPS model download link.", 422);
        }
        return req;
    }

    private async Task<byte[]> FetchRemoteBytesAsync(string rawUrl, int maxBytes, CancellationToken ct)
    {
        var currentUrl = rawUrl.Trim();
        for (int hop = 0; hop <= MaxRemoteRedirects; hop++)
        {
            if (!PluginValidation.IsPublicHttpsUrl(currentUrl, out var uri) || uri is null)
                throw new LocalProblemException("invalid_plugin_url", "Plugin URLs must use a public HTTPS host on port 443.", 422);

            using var req = new HttpRequestMessage(HttpMethod.Get, uri);
            req.Headers.TryAddWithoutValidation("User-Agent", "XIcolab/1.4");
            using var callCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            callCts.CancelAfter(TimeSpan.FromSeconds(60));

            try
            {
                using var resp = await _pluginHttp.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, callCts.Token).ConfigureAwait(false);
                int status = (int)resp.StatusCode;
                if (status is 301 or 302 or 303 or 307 or 308)
                {
                    var location = resp.Headers.Location?.ToString();
                    if (string.IsNullOrWhiteSpace(location))
                        throw new LocalProblemException("plugin_fetch_failed", "Remote redirect had no destination.", 502);
                    if (!Uri.TryCreate(uri, location, out var nextUri))
                        throw new LocalProblemException("invalid_plugin_url", "Invalid redirect target URL.", 422);
                    currentUrl = nextUri.AbsoluteUri;
                    continue;
                }
                if (!resp.IsSuccessStatusCode)
                    throw new LocalProblemException("plugin_fetch_failed", $"Remote source returned HTTP {status}.", 502);
                if (resp.Content.Headers.ContentLength is long contentLen && contentLen > maxBytes)
                    throw new LocalProblemException("plugin_file_too_large", "Referenced plugin file exceeds the size limit.", 422);

                var (bytes, _) = await ReadBoundedStreamAsync(resp.Content, maxBytes, throwOnOverflow: true, callCts.Token).ConfigureAwait(false);
                return bytes;
            }
            catch (LocalProblemException)
            {
                throw;
            }
            catch (Exception ex) when (ex is HttpRequestException or IOException or OperationCanceledException)
            {
                if (FindNestedProblem(ex) is { } nestedProblem) throw nestedProblem;
                if (ct.IsCancellationRequested) throw;
                throw new LocalProblemException("plugin_fetch_failed", "Could not connect to the remote plugin host.", 502);
            }
        }
        throw new LocalProblemException("plugin_fetch_failed", "Too many redirects while fetching plugin resource.", 502);
    }

    private static async Task<(byte[] Bytes, bool Truncated)> ReadBoundedStreamAsync(HttpContent content, int maxBytes, bool throwOnOverflow, CancellationToken ct)
    {
        using var stream = await content.ReadAsStreamAsync(ct).ConfigureAwait(false);
        using var ms = new MemoryStream();
        var buf = new byte[16384];
        int total = 0;
        bool truncated = false;
        while (true)
        {
            int toRead = throwOnOverflow ? buf.Length : Math.Min(buf.Length, maxBytes - total + 1);
            int n = await stream.ReadAsync(buf.AsMemory(0, toRead), ct).ConfigureAwait(false);
            if (n == 0) break;
            if (total + n > maxBytes)
            {
                if (throwOnOverflow)
                    throw new LocalProblemException("plugin_file_too_large", "Referenced plugin file exceeds the size limit.", 422);
                int keep = maxBytes - total;
                if (keep > 0) ms.Write(buf, 0, keep);
                truncated = true;
                break;
            }
            ms.Write(buf, 0, n);
            total += n;
        }
        return (ms.ToArray(), truncated);
    }

    private async Task<(JsonObject Manifest, string Provider, string ManifestUrl, string RawBase)> FetchPluginManifestAsync(string rawUrl, CancellationToken ct)
    {
        var (provider, candidates) = ResolvePluginManifestCandidates(rawUrl);
        LocalProblemException? lastErr = null;
        foreach (var (mUrl, rawBase) in candidates)
        {
            byte[] rawBytes;
            try
            {
                rawBytes = await FetchRemoteBytesAsync(mUrl, PluginValidation.MaxManifestBytes, ct).ConfigureAwait(false);
            }
            catch (LocalProblemException ex) when (ex.Status == 422)
            {
                throw;
            }
            catch (LocalProblemException ex)
            {
                lastErr = ex;
                continue;
            }

            string txt;
            try
            {
                txt = StrictUtf8.GetString(rawBytes);
            }
            catch (DecoderFallbackException)
            {
                throw new LocalProblemException("plugin_invalid_manifest", "xicolab-plugin.json is not valid UTF-8 JSON.", 422);
            }

            JsonObject manifest;
            try
            {
                manifest = JsonNode.Parse(txt) as JsonObject
                    ?? throw new LocalProblemException("plugin_invalid_manifest", "xicolab-plugin.json must be a JSON object.", 422);
            }
            catch (JsonException)
            {
                throw new LocalProblemException("plugin_invalid_manifest", "xicolab-plugin.json is not valid JSON.", 422);
            }

            ValidatePluginManifest(manifest);
            return (manifest, provider, mUrl, rawBase);
        }
        var suffix = lastErr is not null ? $" ({lastErr.Message})" : ".";
        throw new LocalProblemException("plugin_manifest_not_found", $"Could not fetch xicolab-plugin.json from the repository{suffix}", 502);
    }

    private static void ValidatePluginManifest(JsonObject m)
    {
        const string ErrCode = "plugin_invalid_manifest";
        if (m["schema_version"] is not JsonValue sv || !sv.TryGetValue<int>(out var schemaVer) || schemaVer != 1)
            throw new LocalProblemException(ErrCode, "Manifest schema_version must be 1.", 422);

        var pid = ReadOptionalString(m, "id", ErrCode)?.Trim();
        if (!PluginValidation.IsValidPluginId(pid))
            throw new LocalProblemException(ErrCode, "Invalid plugin id (must match ^[a-z0-9][a-z0-9_-]{1,47}$).", 422);
        m["id"] = pid;

        var name = ReadOptionalString(m, "name", ErrCode)?.Trim();
        if (string.IsNullOrEmpty(name) || name.Length > 100)
            throw new LocalProblemException(ErrCode, "Manifest name must be 1..100 characters.", 422);

        var version = ReadOptionalString(m, "version", ErrCode)?.Trim();
        if (string.IsNullOrEmpty(version) || version.Length > 40)
            throw new LocalProblemException(ErrCode, "Manifest version must be 1..40 characters.", 422);

        _ = ReadOptionalString(m, "description", ErrCode);
        _ = ReadOptionalString(m, "author", ErrCode);

        if (m["homepage"] is not null)
        {
            var hp = ReadOptionalString(m, "homepage", ErrCode)?.Trim();
            if (!string.IsNullOrEmpty(hp) && !PluginValidation.IsPublicHttpsUrl(hp, out _))
                throw new LocalProblemException(ErrCode, "Manifest homepage must be a public HTTPS URL.", 422);
        }

        if (m["runtime"] is not null)
        {
            if (m["runtime"] is not JsonObject rt)
                throw new LocalProblemException(ErrCode, "Manifest runtime must be an object.", 422);
            if (rt["recommended_gpu"] is not null)
            {
                var recGpu = ReadOptionalString(rt, "recommended_gpu", ErrCode)?.Trim();
                if (!string.IsNullOrEmpty(recGpu) && !RecommendedGpuSet.Contains(recGpu))
                    throw new LocalProblemException(ErrCode, $"Invalid recommended_gpu: {recGpu}", 422);
            }
            _ = ReadOptionalBool(rt, "high_memory", ErrCode);
            _ = ReadOptionalInt(rt, "min_vram_gb", ErrCode);
            if (rt["comfy_commit"] is not null)
            {
                var cc = ReadOptionalString(rt, "comfy_commit", ErrCode)?.Trim();
                if (!string.IsNullOrEmpty(cc) && !PluginValidation.IsValidCommit(cc))
                    throw new LocalProblemException(ErrCode, "runtime.comfy_commit must be a 40-char lowercase hex SHA.", 422);
            }
            if (rt["extra_pip"] is not null)
            {
                if (rt["extra_pip"] is not JsonArray ep || ep.Count > 30)
                    throw new LocalProblemException(ErrCode, "runtime.extra_pip must be an array of at most 30 specs.", 422);
                foreach (var item in ep)
                {
                    var spec = ReadElementString(item, "runtime.extra_pip entry", ErrCode);
                    if (!PluginValidation.IsSafePipSpec(spec))
                        throw new LocalProblemException(ErrCode, $"Unsupported or unsafe pip requirement: {spec}", 422);
                }
            }
            if (rt["required_nodes"] is not null)
            {
                if (rt["required_nodes"] is not JsonArray rn || rn.Count > 120)
                    throw new LocalProblemException(ErrCode, "runtime.required_nodes exceeds limit.", 422);
                foreach (var item in rn)
                {
                    var s = ReadElementString(item, "runtime.required_nodes entry", ErrCode)?.Trim();
                    if (string.IsNullOrEmpty(s) || s.Length > 120)
                        throw new LocalProblemException(ErrCode, "Invalid runtime.required_nodes entry.", 422);
                }
            }
            if (rt["comfy_settings"] is not null)
            {
                if (rt["comfy_settings"] is not JsonObject cs)
                    throw new LocalProblemException(ErrCode, "runtime.comfy_settings must be an object.", 422);
                if (Encoding.UTF8.GetByteCount(cs.ToJsonString()) > PluginValidation.MaxPluginSettingsBytes)
                    throw new LocalProblemException(ErrCode, "runtime.comfy_settings exceeds 64 KB size limit.", 422);
            }
        }

        if (m["workflows"] is not null)
        {
            if (m["workflows"] is not JsonArray wfs || wfs.Count > 40)
                throw new LocalProblemException(ErrCode, "Manifest workflows must be an array of at most 40 entries.", 422);
            var seenWfNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var wfNode in wfs)
            {
                if (wfNode is not JsonObject wf)
                    throw new LocalProblemException(ErrCode, "Workflow entry must be an object.", 422);
                if (!PluginValidation.IsSafeRelativePath(ReadOptionalString(wf, "path", ErrCode), out var safePath, PluginValidation.AllowedWorkflowExts, 300))
                    throw new LocalProblemException(ErrCode, "Workflow path must be a safe relative .json path.", 422);
                var fname = ReadOptionalString(wf, "filename", ErrCode)?.Trim();
                if (!string.IsNullOrEmpty(fname))
                {
                    if (!fname.EndsWith(".json", StringComparison.OrdinalIgnoreCase) || !PluginValidation.IsValidFilename(fname))
                        throw new LocalProblemException(ErrCode, "Workflow filename must be a safe .json name.", 422);
                }
                else
                {
                    fname = safePath.Split('/').Last();
                    if (!PluginValidation.IsValidFilename(fname))
                        throw new LocalProblemException(ErrCode, "Workflow basename is not a safe filename.", 422);
                }
                if (!seenWfNames.Add(fname))
                    throw new LocalProblemException(ErrCode, "Duplicate workflow filename in plugin manifest.", 422);
            }
        }

        if (m["sample_inputs"] is not null)
        {
            if (m["sample_inputs"] is not JsonArray samples || samples.Count > 20)
                throw new LocalProblemException(ErrCode, "Manifest sample_inputs must be an array of at most 20 entries.", 422);
            foreach (var sampleNode in samples)
            {
                if (sampleNode is not JsonObject sample)
                    throw new LocalProblemException(ErrCode, "Sample input entry must be an object.", 422);
                if (!PluginValidation.IsSafeRelativePath(ReadOptionalString(sample, "path", ErrCode), out _, PluginValidation.AllowedInputExts, 300))
                    throw new LocalProblemException(ErrCode, "Sample input path is invalid or uses a disallowed extension.", 422);
                var fname = ReadOptionalString(sample, "filename", ErrCode)?.Trim();
                if (!string.IsNullOrEmpty(fname))
                {
                    bool extOk = PluginValidation.AllowedInputExts.Any(ext => fname.EndsWith(ext, StringComparison.OrdinalIgnoreCase));
                    if (!extOk || !PluginValidation.IsValidFilename(fname))
                        throw new LocalProblemException(ErrCode, "Sample input filename is not allowed.", 422);
                }
            }
        }

        if (m["custom_nodes"] is not null)
        {
            if (m["custom_nodes"] is not JsonArray nodes || nodes.Count > 40)
                throw new LocalProblemException(ErrCode, "Manifest custom_nodes must be an array of at most 40 entries.", 422);
            var seenNodeNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (var nodeItem in nodes)
            {
                if (nodeItem is not JsonObject n)
                    throw new LocalProblemException(ErrCode, "Custom node entry must be an object.", 422);
                var nodeName = ReadOptionalString(n, "name", ErrCode)?.Trim();
                if (!PluginValidation.IsValidNodeName(nodeName))
                    throw new LocalProblemException(ErrCode, $"Invalid custom node name: {nodeName}", 422);
                if (!seenNodeNames.Add(nodeName!))
                    throw new LocalProblemException(ErrCode, $"Duplicate custom node name: {nodeName}", 422);
                var repo = ReadOptionalString(n, "repo", ErrCode)?.Trim();
                if (!PluginValidation.IsPublicHttpsUrl(repo, out var repoUri, rejectQuery: true) || repoUri is null || repoUri.AbsolutePath.Length <= 1)
                    throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' repo must be a clean public HTTPS repository URL.", 422);
                if (n["commit"] is not null)
                {
                    var commit = ReadOptionalString(n, "commit", ErrCode)?.Trim();
                    if (!string.IsNullOrEmpty(commit) && !PluginValidation.IsValidCommit(commit))
                        throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' commit must be a 40-char lowercase hex SHA.", 422);
                }
                if (n["ref"] is not null)
                {
                    var gitRef = ReadOptionalString(n, "ref", ErrCode)?.Trim();
                    if (!string.IsNullOrEmpty(gitRef) && !PluginValidation.IsValidGitRef(gitRef))
                        throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' has an invalid Git ref.", 422);
                }
                _ = ReadOptionalBool(n, "install_requirements", ErrCode);
                if (n["requirements_file"] is not null)
                {
                    var reqFile = ReadOptionalString(n, "requirements_file", ErrCode);
                    if (!PluginValidation.IsSafeRelativePath(reqFile, out _, PluginValidation.AllowedRequirementsExts, 160))
                        throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' requirements_file must be a safe relative .txt path.", 422);
                }
                if (n["pip"] is not null)
                {
                    if (n["pip"] is not JsonArray nodePip || nodePip.Count > 30)
                        throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' pip list exceeds limit.", 422);
                    foreach (var p in nodePip)
                    {
                        var spec = ReadElementString(p, $"custom_nodes '{nodeName}' pip entry", ErrCode);
                        if (!PluginValidation.IsSafePipSpec(spec))
                            throw new LocalProblemException(ErrCode, $"Unsupported or unsafe pip requirement in '{nodeName}': {spec}", 422);
                    }
                }
                if (n["config_files"] is not null)
                {
                    if (n["config_files"] is not JsonArray cfs || cfs.Count > 20)
                        throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' config_files exceeds limit.", 422);
                    foreach (var cfItem in cfs)
                    {
                        if (cfItem is not JsonObject cf)
                            throw new LocalProblemException(ErrCode, "config_files entry must be an object.", 422);
                        if (!PluginValidation.IsSafeRelativePath(ReadOptionalString(cf, "source", ErrCode), out _, PluginValidation.AllowedConfigExts, 300) ||
                            !PluginValidation.IsSafeRelativePath(ReadOptionalString(cf, "target", ErrCode), out _, PluginValidation.AllowedConfigExts, 200))
                            throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' has an invalid or disallowed config_files path/extension.", 422);
                    }
                }
                if (n["inline_config"] is not null)
                {
                    if (n["inline_config"] is not JsonObject ic || ic.Count > 10)
                        throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' inline_config exceeds limit.", 422);
                    foreach (var kv in ic)
                    {
                        if (!PluginValidation.IsSafeRelativePath(kv.Key, out _, PluginValidation.AllowedConfigExts, 200))
                            throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' inline_config target '{kv.Key}' is invalid.", 422);
                        var encoded = kv.Value is JsonValue jv && jv.TryGetValue<string>(out var str)
                            ? str
                            : (kv.Value?.ToJsonString() ?? "");
                        if (Encoding.UTF8.GetByteCount(encoded) > PluginValidation.MaxConfigBytes)
                            throw new LocalProblemException(ErrCode, $"Custom node '{nodeName}' inline_config '{kv.Key}' exceeds 256 KB limit.", 422);
                    }
                }
            }
        }

        if (m["models"] is not null)
        {
            if (m["models"] is not JsonArray models || models.Count > 60)
                throw new LocalProblemException(ErrCode, "Manifest models must be an array of at most 60 entries.", 422);
            var seenModelIds = new HashSet<string>(StringComparer.Ordinal);
            foreach (var modelItem in models)
            {
                if (modelItem is not JsonObject mod)
                    throw new LocalProblemException(ErrCode, "Model entry must be an object.", 422);
                var mid = ReadOptionalString(mod, "id", ErrCode)?.Trim();
                if (!PluginValidation.IsValidModelId(mid))
                    throw new LocalProblemException(ErrCode, $"Invalid model id: {mid}", 422);
                if (!seenModelIds.Add(mid!))
                    throw new LocalProblemException(ErrCode, $"Duplicate model id: {mid}", 422);
                var target = ReadOptionalString(mod, "target", ErrCode)?.Trim();
                if (string.IsNullOrEmpty(target) || !AllModelCategorySet.Contains(target))
                    throw new LocalProblemException(ErrCode, $"Unknown ComfyUI model category: {target}", 422);
                _ = ReadOptionalString(mod, "name", ErrCode);
                _ = ReadOptionalString(mod, "source", ErrCode);
                _ = ReadOptionalString(mod, "file_format", ErrCode);
                _ = ReadOptionalString(mod, "repo_id", ErrCode);
                _ = ReadOptionalString(mod, "repo_file", ErrCode);
                _ = ReadOptionalBool(mod, "required", ErrCode);
                _ = ReadOptionalBool(mod, "preload", ErrCode);
                if (mod["filename"] is not null)
                {
                    var fname = ReadOptionalString(mod, "filename", ErrCode)?.Trim();
                    if (!string.IsNullOrEmpty(fname) && !PluginValidation.IsValidFilename(fname))
                        throw new LocalProblemException(ErrCode, $"Invalid model filename in '{mid}'.", 422);
                }
                var url = ReadOptionalString(mod, "url", ErrCode)?.Trim();
                if (!string.IsNullOrEmpty(url) && !url.All(char.IsDigit) && !PluginValidation.IsPublicHttpsUrl(url, out _))
                    throw new LocalProblemException(ErrCode, $"Model '{mid}' URL must be a public HTTPS URL.", 422);
            }
        }
    }

    private static string ResolveRelativeUrl(string rawBase, string safeRelPath)
    {
        var encoded = string.Join("/", safeRelPath.Split('/').Select(Uri.EscapeDataString));
        return $"{rawBase.TrimEnd('/')}/{encoded}";
    }

    private static (string Provider, List<(string ManifestUrl, string RawBase)> Candidates) ResolvePluginManifestCandidates(string rawUrl)
    {
        var cleaned = rawUrl.Trim().TrimEnd('/');
        if (!PluginValidation.IsPublicHttpsUrl(cleaned, out var uri) || uri is null)
            throw new LocalProblemException("invalid_plugin_url", "Provide a public HTTPS GitHub, GitLab, Hugging Face, or direct manifest URL.", 422);
        var host = uri.Host.ToLowerInvariant();
        var segs = uri.AbsolutePath.Split('/', StringSplitOptions.RemoveEmptyEntries).Select(Uri.UnescapeDataString).ToArray();
        if (uri.AbsolutePath.TrimEnd('/').EndsWith(".json", StringComparison.OrdinalIgnoreCase) && host is not ("github.com" or "www.github.com" or "gitlab.com" or "www.gitlab.com"))
        {
            var eff = host is "huggingface.co" or "www.huggingface.co" ? cleaned.Replace("/blob/", "/resolve/") : cleaned;
            var provider = host == "raw.githubusercontent.com"
                ? "github"
                : (host is "huggingface.co" or "www.huggingface.co" ? "huggingface" : "direct");
            return (provider, [(eff, eff[..eff.LastIndexOf('/')])]);
        }
        if (host is "github.com" or "www.github.com" && segs.Length >= 2)
        {
            var owner = Uri.EscapeDataString(segs[0]);
            var repo = Uri.EscapeDataString(segs[1].EndsWith(".git", StringComparison.Ordinal) ? segs[1][..^4] : segs[1]);
            if (segs.Length >= 4 && segs[2] == "blob")
            {
                var rel = string.Join("/", segs[4..].Select(Uri.EscapeDataString));
                var raw = $"https://raw.githubusercontent.com/{owner}/{repo}/{Uri.EscapeDataString(segs[3])}/{rel}";
                return ("github", [(raw, raw[..raw.LastIndexOf('/')])]);
            }
            if (segs.Length >= 4 && segs[2] == "tree")
            {
                var sub = segs.Length > 4 ? "/" + string.Join("/", segs[4..].Select(Uri.EscapeDataString)) : "";
                var b = $"https://raw.githubusercontent.com/{owner}/{repo}/{Uri.EscapeDataString(segs[3])}{sub}";
                return ("github", [($"{b}/xicolab-plugin.json", b)]);
            }
            return ("github", [
                ($"https://raw.githubusercontent.com/{owner}/{repo}/main/xicolab-plugin.json", $"https://raw.githubusercontent.com/{owner}/{repo}/main"),
                ($"https://raw.githubusercontent.com/{owner}/{repo}/master/xicolab-plugin.json", $"https://raw.githubusercontent.com/{owner}/{repo}/master"),
            ]);
        }
        if (host is "huggingface.co" or "www.huggingface.co" && segs.Length >= 2)
        {
            string prefix;
            string[] rest;
            if (segs[0] is "datasets" or "spaces" && segs.Length >= 3)
            {
                prefix = $"{Uri.EscapeDataString(segs[0])}/{Uri.EscapeDataString(segs[1])}/{Uri.EscapeDataString(segs[2])}";
                rest = segs[3..];
            }
            else
            {
                prefix = $"{Uri.EscapeDataString(segs[0])}/{Uri.EscapeDataString(segs[1])}";
                rest = segs[2..];
            }
            if (rest.Length >= 2 && rest[0] is "blob" or "resolve" or "raw")
            {
                var rel = string.Join("/", rest[2..].Select(Uri.EscapeDataString));
                var raw = $"https://huggingface.co/{prefix}/resolve/{Uri.EscapeDataString(rest[1])}/{rel}";
                return ("huggingface", [(raw, raw[..raw.LastIndexOf('/')])]);
            }
            if (rest.Length >= 2 && rest[0] == "tree")
            {
                var sub = rest.Length > 2 ? "/" + string.Join("/", rest[2..].Select(Uri.EscapeDataString)) : "";
                var b = $"https://huggingface.co/{prefix}/resolve/{Uri.EscapeDataString(rest[1])}{sub}";
                return ("huggingface", [($"{b}/xicolab-plugin.json", b)]);
            }
            var mainBase = $"https://huggingface.co/{prefix}/resolve/main";
            return ("huggingface", [($"{mainBase}/xicolab-plugin.json", mainBase)]);
        }
        if (host is "gitlab.com" or "www.gitlab.com" && segs.Length >= 2)
        {
            int dashIdx = Array.IndexOf(segs, "-");
            var repoSegs = dashIdx >= 0 ? segs[..dashIdx] : segs;
            var rest = dashIdx >= 0 ? segs[(dashIdx + 1)..] : [];
            if (repoSegs.Length < 2)
                throw new LocalProblemException("invalid_plugin_url", "Provide a full GitLab group/project URL.", 422);
            var lastSeg = repoSegs[^1].EndsWith(".git", StringComparison.Ordinal) ? repoSegs[^1][..^4] : repoSegs[^1];
            var encodedRepo = string.Join("/", repoSegs[..^1].Append(lastSeg).Select(Uri.EscapeDataString));
            if (rest.Length >= 2 && rest[0] is "blob" or "raw")
            {
                var rel = string.Join("/", rest[2..].Select(Uri.EscapeDataString));
                var raw = $"https://gitlab.com/{encodedRepo}/-/raw/{Uri.EscapeDataString(rest[1])}/{rel}";
                return ("gitlab", [(raw, raw[..raw.LastIndexOf('/')])]);
            }
            if (rest.Length >= 2 && rest[0] == "tree")
            {
                var sub = rest.Length > 2 ? "/" + string.Join("/", rest[2..].Select(Uri.EscapeDataString)) : "";
                var b = $"https://gitlab.com/{encodedRepo}/-/raw/{Uri.EscapeDataString(rest[1])}{sub}";
                return ("gitlab", [($"{b}/xicolab-plugin.json", b)]);
            }
            return ("gitlab", [
                ($"https://gitlab.com/{encodedRepo}/-/raw/main/xicolab-plugin.json", $"https://gitlab.com/{encodedRepo}/-/raw/main"),
                ($"https://gitlab.com/{encodedRepo}/-/raw/master/xicolab-plugin.json", $"https://gitlab.com/{encodedRepo}/-/raw/master"),
            ]);
        }
        throw new LocalProblemException("invalid_plugin_url", "Unsupported plugin repository URL.", 422);
    }

    private async Task CachePluginConfigsAsync(string pluginId, JsonObject manifest, string rawBase, CancellationToken ct)
    {
        if (!PluginValidation.IsValidPluginId(pluginId))
            throw new LocalProblemException("plugin_invalid_manifest", "Invalid plugin ID.", 422);

        var pluginsCfgRoot = Path.Combine(Store.RootDir, "plugin-configs");
        Directory.CreateDirectory(pluginsCfgRoot);
        var cfgDir = Path.Combine(pluginsCfgRoot, pluginId);
        var stageDir = Path.Combine(pluginsCfgRoot, $".{pluginId}.stage-{Guid.NewGuid():N}");
        var stageFullPrefix = Path.GetFullPath(stageDir) + Path.DirectorySeparatorChar;
        Directory.CreateDirectory(stageDir);

        bool hasFiles = false;
        try
        {
            if (manifest["custom_nodes"] is JsonArray nodes)
            {
                foreach (var n in nodes.OfType<JsonObject>())
                {
                    var nodeName = n["name"]?.GetValue<string>()?.Trim() ?? "";
                    if (!PluginValidation.IsValidNodeName(nodeName))
                        throw new LocalProblemException("plugin_invalid_config", $"Invalid custom node name: {nodeName}", 422);
                    if (n["config_files"] is not JsonArray cfs) continue;
                    foreach (var cf in cfs.OfType<JsonObject>())
                    {
                        if (!PluginValidation.IsSafeRelativePath(cf["source"]?.GetValue<string>(), out var safeSrc, PluginValidation.AllowedConfigExts, 300) ||
                            !PluginValidation.IsSafeRelativePath(cf["target"]?.GetValue<string>(), out var safeTgt, PluginValidation.AllowedConfigExts, 200))
                        {
                            throw new LocalProblemException("plugin_invalid_config", "Unsafe or disallowed node config path/extension.", 422);
                        }
                        var url = ResolveRelativeUrl(rawBase, safeSrc);
                        var rawBytes = await FetchRemoteBytesAsync(url, PluginValidation.MaxConfigBytes, ct).ConfigureAwait(false);
                        string txt;
                        try
                        {
                            txt = StrictUtf8.GetString(rawBytes);
                        }
                        catch (DecoderFallbackException)
                        {
                            throw new LocalProblemException("plugin_invalid_config", $"Node config '{safeSrc}' must be UTF-8 text.", 422);
                        }

                        var dest = Path.Combine(stageDir, nodeName, safeTgt.Replace('/', Path.DirectorySeparatorChar));
                        var fullDest = Path.GetFullPath(dest);
                        if (!fullDest.StartsWith(stageFullPrefix, StringComparison.OrdinalIgnoreCase))
                            throw new LocalProblemException("plugin_invalid_config", "Unsafe node config target path.", 422);
                        Directory.CreateDirectory(Path.GetDirectoryName(fullDest)!);
                        File.WriteAllText(fullDest, txt, Utf8NoBom);
                        hasFiles = true;
                    }
                }
            }

            // Swap staged configs into cfgDir atomically under _lock only after all downloads succeed.
            lock (_lock)
            {
                if (!hasFiles)
                {
                    Directory.Delete(stageDir, recursive: true);
                    if (Directory.Exists(cfgDir)) Directory.Delete(cfgDir, recursive: true);
                    return;
                }

                var backupDir = Path.Combine(pluginsCfgRoot, $".{pluginId}.bak-{Guid.NewGuid():N}");
                bool movedOld = false;
                try
                {
                    if (Directory.Exists(cfgDir))
                    {
                        Directory.Move(cfgDir, backupDir);
                        movedOld = true;
                    }
                    Directory.Move(stageDir, cfgDir);
                    if (movedOld && Directory.Exists(backupDir))
                    {
                        try { Directory.Delete(backupDir, recursive: true); } catch { /* ignore */ }
                    }
                }
                catch
                {
                    if (movedOld && !Directory.Exists(cfgDir) && Directory.Exists(backupDir))
                    {
                        try { Directory.Move(backupDir, cfgDir); } catch { /* ignore */ }
                    }
                    throw;
                }
            }
        }
        catch
        {
            if (Directory.Exists(stageDir))
            {
                try { Directory.Delete(stageDir, recursive: true); } catch { /* ignore */ }
            }
            throw;
        }
    }

    private async Task<(JsonObject Mappings, List<string> Created)> EnsurePluginFoldersAsync(JsonObject manifest, bool autoCreate, string? rootFolderId, CancellationToken ct)
    {
        var mappings = GetMappings();
        var folders = mappings["folders"] as JsonObject ?? new JsonObject();
        var missing = RequiredCategoriesForManifest(manifest).Where(c => !folders.ContainsKey(c)).ToList();
        if (missing.Count == 0) return (mappings, []);
        if (!autoCreate) throw new LocalProblemException("plugin_missing_folders", "Missing Drive folders: " + string.Join(", ", missing), 422);
        var rootId = !string.IsNullOrWhiteSpace(rootFolderId) ? rootFolderId.Trim() : DetectSharedRoot(folders);
        if (string.IsNullOrWhiteSpace(rootId)) throw new LocalProblemException("plugin_root_required", "Provide a shared Drive root folder ID.", 422);
        if (Google.StatusJson()["drive"] is null)
            throw new LocalProblemException("google_auth_required", "Authorize Google Drive before auto-creating plugin folders.", 401);

        RequireInactive();
        var toAdd = new Dictionary<string, string>(StringComparer.Ordinal);
        foreach (var cat in missing)
        {
            var rel = PluginValidation.DefaultRelativeForCategory(cat);
            var info = await Google.EnsureFolderPathAsync(rootId, rel, ct).ConfigureAwait(false);
            if (info["writable"]?.GetValue<bool>() != true)
                throw new LocalProblemException("drive_read_only", $"Drive folder for '{cat}' ({rel}) is not writable.", 422);
            toAdd[cat] = rel;
        }

        lock (_lock)
        {
            RequireInactive();
            var latestMappings = GetMappings();
            var latestFolders = latestMappings["folders"] as JsonObject ?? new JsonObject();
            var created = new List<string>();
            foreach (var (cat, rel) in toAdd)
            {
                if (latestFolders.ContainsKey(cat)) continue;
                latestFolders[cat] = new JsonObject { ["folder_id"] = rootId, ["relative"] = rel };
                created.Add(cat);
            }
            latestMappings["folders"] = latestFolders;
            Store.PutNode("mappings.json", latestMappings);
            return (latestMappings, created);
        }
    }

    private async Task<JsonObject> SyncPluginAssetsAsync(JsonObject manifest, string rawBase, JsonObject mappings, CancellationToken ct)
    {
        int wfCount = 0;
        int inCount = 0;
        var folders = mappings["folders"] as JsonObject;
        var pid = manifest["id"]!.GetValue<string>();

        if (manifest["workflows"] is JsonArray wfs && wfs.Count > 0 && folders?["workflows"] is JsonObject wfBind)
        {
            var wfRoot = await Google.ResolveFolderAsync(wfBind["folder_id"]!.GetValue<string>(), wfBind["relative"]?.GetValue<string>(), true, ct).ConfigureAwait(false);
            var subDir = await Google.EnsureFolderPathAsync(wfRoot["id"]!.GetValue<string>(), pid, ct).ConfigureAwait(false);
            foreach (var wf in wfs.OfType<JsonObject>())
            {
                if (!PluginValidation.IsSafeRelativePath(wf["path"]?.GetValue<string>(), out var rel, PluginValidation.AllowedWorkflowExts, 300))
                    continue;
                var url = ResolveRelativeUrl(rawBase, rel);
                var bytes = await FetchRemoteBytesAsync(url, PluginValidation.MaxWorkflowBytes, ct).ConfigureAwait(false);
                try
                {
                    var text = StrictUtf8.GetString(bytes);
                    if (JsonNode.Parse(text) is not JsonObject)
                        throw new LocalProblemException("plugin_invalid_workflow", $"Workflow '{rel}' must be a JSON object.", 422);
                }
                catch (LocalProblemException)
                {
                    throw;
                }
                catch
                {
                    throw new LocalProblemException("plugin_invalid_workflow", $"Workflow '{rel}' is not a valid ComfyUI JSON object.", 422);
                }
                var fname = wf["filename"]?.GetValue<string>()?.Trim();
                if (string.IsNullOrEmpty(fname)) fname = rel.Split('/').Last();
                await Google.UploadFileAsync(subDir["id"]!.GetValue<string>(), fname, bytes, "application/json", ct).ConfigureAwait(false);
                wfCount++;
            }
        }

        if (manifest["sample_inputs"] is JsonArray samples && samples.Count > 0 && folders?["input"] is JsonObject inBind)
        {
            var inRoot = await Google.ResolveFolderAsync(inBind["folder_id"]!.GetValue<string>(), inBind["relative"]?.GetValue<string>(), true, ct).ConfigureAwait(false);
            var subDir = await Google.EnsureFolderPathAsync(inRoot["id"]!.GetValue<string>(), pid, ct).ConfigureAwait(false);
            foreach (var sample in samples.OfType<JsonObject>())
            {
                if (!PluginValidation.IsSafeRelativePath(sample["path"]?.GetValue<string>(), out var rel, PluginValidation.AllowedInputExts, 300))
                    continue;
                var url = ResolveRelativeUrl(rawBase, rel);
                var bytes = await FetchRemoteBytesAsync(url, PluginValidation.MaxSampleInputBytes, ct).ConfigureAwait(false);
                var fname = sample["filename"]?.GetValue<string>()?.Trim();
                if (string.IsNullOrEmpty(fname)) fname = rel.Split('/').Last();
                var ctype = GuessSampleInputContentType(fname);
                await Google.UploadFileAsync(subDir["id"]!.GetValue<string>(), fname, bytes, ctype, ct).ConfigureAwait(false);
                inCount++;
            }
        }

        return new JsonObject { ["workflows_synced"] = wfCount, ["inputs_synced"] = inCount };
    }

    private static string GuessSampleInputContentType(string filename)
    {
        var ext = Path.GetExtension(filename).ToLowerInvariant();
        return ext switch
        {
            ".png" => "image/png",
            ".jpg" or ".jpeg" => "image/jpeg",
            ".webp" => "image/webp",
            ".wav" => "audio/wav",
            ".mp3" => "audio/mpeg",
            ".mp4" => "video/mp4",
            ".txt" => "text/plain",
            ".json" => "application/json",
            _ => "application/octet-stream",
        };
    }

    private async Task<Dictionary<string, bool>> CheckExistingModelsOnDriveAsync(JsonObject manifest, JsonObject folders, CancellationToken ct)
    {
        var result = new Dictionary<string, bool>();
        if (Google.StatusJson()["drive"] is null || manifest["models"] is not JsonArray arr) return result;
        var cache = new Dictionary<string, HashSet<string>>();
        foreach (var m in arr.OfType<JsonObject>())
        {
            var mid = m["id"]?.GetValue<string>() ?? "";
            var tgt = m["target"]?.GetValue<string>() ?? "";
            var fname = InferModelFilename(m);
            if (string.IsNullOrEmpty(fname) || folders[tgt] is not JsonObject bind) continue;
            if (!cache.TryGetValue(tgt, out var set))
            {
                try
                {
                    var dir = await Google.ResolveFolderAsync(bind["folder_id"]!.GetValue<string>(), bind["relative"]?.GetValue<string>(), false, ct).ConfigureAwait(false);
                    set = await Google.ListFileNamesAsync(dir["id"]!.GetValue<string>(), ct).ConfigureAwait(false);
                }
                catch { set = []; }
                cache[tgt] = set;
            }
            result[mid] = set.Contains(fname);
        }
        return result;
    }

    private JsonObject CompilePluginPlan(JsonObject mappings)
    {
        lock (_lock)
        {
            var plugins = Store.GetObject("plugins.json").Select(kv => kv.Value as JsonObject)
                .Where(o => o is not null && o["enabled"]?.GetValue<bool>() == true).Cast<JsonObject>().ToList();
            var conflicts = DetectPluginConflicts(plugins);
            if (conflicts.Count > 0)
                throw new LocalProblemException("plugin_conflict", "Resolve enabled plugin conflicts before launching.", 409);

            var customNodesMap = new Dictionary<string, JsonObject>(StringComparer.OrdinalIgnoreCase);
            var customNodesOrder = new List<string>();
            var extraPip = new JsonArray();
            var seenExtraPip = new HashSet<string>(StringComparer.Ordinal);
            var reqNodes = new JsonArray();
            var seenReqNodes = new HashSet<string>(StringComparer.Ordinal);
            if (mappings["required_nodes"] is JsonArray baseReqNodes)
            {
                foreach (var item in baseReqNodes)
                {
                    var s = TryGetString(item)?.Trim();
                    if (!string.IsNullOrEmpty(s) && seenReqNodes.Add(s)) reqNodes.Add(s);
                }
            }

            var settings = new JsonObject();
            var preload = new JsonObject();
            var preloadBuckets = new Dictionary<string, HashSet<string>>(StringComparer.Ordinal);
            var mappedFolders = mappings["folders"] as JsonObject;
            string? comfyCommit = null;

            foreach (var p in plugins)
            {
                var pid = TryGetString(p["id"]) ?? "";
                if (!PluginValidation.IsValidPluginId(pid)) continue;
                var m = p["manifest"] as JsonObject ?? new JsonObject();
                var rt = m["runtime"] as JsonObject;
                if (TryGetString(rt?["comfy_commit"]) is { Length: 40 } cc) comfyCommit = cc;
                if (rt?["extra_pip"] is JsonArray ep)
                {
                    foreach (var x in ep)
                    {
                        var pkg = TryGetString(x)?.Trim();
                        if (!string.IsNullOrEmpty(pkg) && PluginValidation.IsSafePipSpec(pkg) && seenExtraPip.Add(pkg))
                            extraPip.Add(pkg);
                    }
                }
                if (rt?["required_nodes"] is JsonArray rn)
                {
                    foreach (var x in rn)
                    {
                        var nodeClass = TryGetString(x)?.Trim();
                        if (!string.IsNullOrEmpty(nodeClass) && seenReqNodes.Add(nodeClass))
                            reqNodes.Add(nodeClass);
                    }
                }
                if (rt?["comfy_settings"] is JsonObject cs)
                {
                    foreach (var kv in cs)
                    {
                        if (!settings.ContainsKey(kv.Key)) settings[kv.Key] = kv.Value?.DeepClone();
                    }
                }

                var cfgRoot = Path.GetFullPath(Path.Combine(Store.RootDir, "plugin-configs", pid));
                var cfgRootPrefix = cfgRoot + Path.DirectorySeparatorChar;

                if (m["custom_nodes"] is JsonArray cn)
                {
                    foreach (var n in cn.OfType<JsonObject>())
                    {
                        var nName = TryGetString(n["name"])?.Trim() ?? "";
                        if (!PluginValidation.IsValidNodeName(nName)) continue;

                        if (!customNodesMap.TryGetValue(nName, out var entry))
                        {
                            var pipArr = new JsonArray();
                            var seenNodePip = new HashSet<string>(StringComparer.Ordinal);
                            if (n["pip"] is JsonArray np)
                            {
                                foreach (var pkgNode in np)
                                {
                                    var pkg = TryGetString(pkgNode)?.Trim();
                                    if (!string.IsNullOrEmpty(pkg) && PluginValidation.IsSafePipSpec(pkg) && seenNodePip.Add(pkg))
                                        pipArr.Add(pkg);
                                }
                            }
                            entry = new JsonObject
                            {
                                ["name"] = nName,
                                ["repo"] = n["repo"]?.DeepClone(),
                                ["commit"] = n["commit"]?.DeepClone(),
                                ["ref"] = n["ref"]?.DeepClone(),
                                ["install_requirements"] = TryGetBool(n["install_requirements"]) ?? true,
                                ["requirements_file"] = TryGetString(n["requirements_file"]) ?? "requirements.txt",
                                ["pip"] = pipArr,
                                ["config_files"] = new JsonArray(),
                            };
                            customNodesMap[nName] = entry;
                            customNodesOrder.Add(nName);
                        }
                        else if (n["pip"] is JsonArray np && entry["pip"] is JsonArray existingPip)
                        {
                            var seenNodePip = existingPip.Select(x => TryGetString(x) ?? "").ToHashSet(StringComparer.Ordinal);
                            foreach (var pkgNode in np)
                            {
                                var pkg = TryGetString(pkgNode)?.Trim();
                                if (!string.IsNullOrEmpty(pkg) && PluginValidation.IsSafePipSpec(pkg) && seenNodePip.Add(pkg))
                                    existingPip.Add(pkg);
                            }
                        }

                        var cfgList = (JsonArray)entry["config_files"]!;
                        if (n["config_files"] is JsonArray cfs)
                        {
                            foreach (var cf in cfs.OfType<JsonObject>())
                            {
                                if (!PluginValidation.IsSafeRelativePath(TryGetString(cf["target"]), out var safeTgt, PluginValidation.AllowedConfigExts, 200))
                                    continue;
                                var cached = Path.GetFullPath(Path.Combine(cfgRoot, nName, safeTgt.Replace('/', Path.DirectorySeparatorChar)));
                                if (cached.StartsWith(cfgRootPrefix, StringComparison.OrdinalIgnoreCase) && File.Exists(cached))
                                {
                                    cfgList.Add(new JsonObject
                                    {
                                        ["target"] = safeTgt,
                                        ["content"] = File.ReadAllText(cached, Encoding.UTF8),
                                    });
                                }
                            }
                        }

                        if (n["inline_config"] is JsonObject inlineCfg)
                        {
                            foreach (var kv in inlineCfg)
                            {
                                if (!PluginValidation.IsSafeRelativePath(kv.Key, out var safeTgt, PluginValidation.AllowedConfigExts, 200))
                                    continue;
                                string text = kv.Value is JsonValue jv && jv.TryGetValue<string>(out var rawStr)
                                    ? rawStr
                                    : (kv.Value?.ToJsonString(IndentedJson) ?? "{}") + "\n";
                                cfgList.Add(new JsonObject
                                {
                                    ["target"] = safeTgt,
                                    ["content"] = text,
                                });
                            }
                        }
                    }
                }

                if (m["models"] is JsonArray models)
                {
                    foreach (var mod in models.OfType<JsonObject>())
                    {
                        if (TryGetBool(mod["preload"]) != true) continue;
                        var target = TryGetString(mod["target"])?.Trim() ?? "";
                        var fname = InferModelFilename(mod);
                        if (string.IsNullOrEmpty(fname) || string.IsNullOrEmpty(target) || mappedFolders?.ContainsKey(target) != true)
                            continue;
                        if (!preloadBuckets.TryGetValue(target, out var bucket))
                        {
                            bucket = new HashSet<string>(StringComparer.Ordinal);
                            preloadBuckets[target] = bucket;
                            preload[target] = new JsonArray();
                        }
                        if (bucket.Add(fname))
                            ((JsonArray)preload[target]!).Add(fname);
                    }
                }
            }

            var nodesArr = new JsonArray();
            foreach (var key in customNodesOrder)
                nodesArr.Add(customNodesMap[key]);

            return new JsonObject
            {
                ["custom_nodes"] = nodesArr,
                ["extra_pip"] = extraPip,
                ["required_nodes"] = reqNodes,
                ["comfy_commit"] = comfyCommit,
                ["comfy_settings"] = settings,
                ["preload_models"] = preload,
            };
        }
    }

    private static List<string> RequiredCategoriesForManifest(JsonObject manifest)
    {
        var cats = new SortedSet<string>(StringComparer.Ordinal);
        if ((manifest["workflows"] as JsonArray)?.Count > 0) cats.Add("workflows");
        if ((manifest["sample_inputs"] as JsonArray)?.Count > 0) cats.Add("input");
        if (manifest["models"] is JsonArray ms)
            foreach (var m in ms.OfType<JsonObject>())
                if (m["target"]?.GetValue<string>() is { Length: > 0 } t) cats.Add(t);
        return [.. cats];
    }

    private static string? DetectSharedRoot(JsonObject folders)
    {
        var counts = new Dictionary<string, int>();
        foreach (var kv in folders)
        {
            if (kv.Value is not JsonObject b) continue;
            var fid = b["folder_id"]?.GetValue<string>();
            var rel = b["relative"]?.GetValue<string>();
            if (!string.IsNullOrWhiteSpace(fid) && (!string.IsNullOrWhiteSpace(rel) || kv.Key == "bundle"))
                counts[fid] = counts.GetValueOrDefault(fid) + 1;
        }
        if (counts.Count == 1) return counts.Keys.First();
        var top = counts.OrderByDescending(kv => kv.Value).FirstOrDefault();
        return top.Value >= 2 ? top.Key : null;
    }

    private static string? InferModelFilename(JsonObject m)
    {
        var explicitName = TryGetString(m["filename"])?.Trim();
        if (!string.IsNullOrEmpty(explicitName))
        {
            var fmt = TryGetString(m["file_format"])?.Trim();
            if (!string.IsNullOrEmpty(fmt) && !explicitName.Contains('.', StringComparison.Ordinal))
                return $"{explicitName}.{fmt}";
            return explicitName;
        }
        JsonObject norm;
        try
        {
            norm = NormalizeDownloadPayload((JsonObject)m.DeepClone());
        }
        catch (LocalProblemException)
        {
            return null;
        }
        var repoFile = TryGetString(norm["repo_file"])?.Trim();
        if (!string.IsNullOrEmpty(repoFile))
        {
            var tail = repoFile.Split('/').LastOrDefault();
            return PluginValidation.IsValidFilename(tail) ? tail : null;
        }
        var rawUrl = TryGetString(norm["url"])?.Trim();
        if (!string.IsNullOrEmpty(rawUrl) && Uri.TryCreate(rawUrl, UriKind.Absolute, out var uri))
        {
            var unescaped = Uri.UnescapeDataString(uri.AbsolutePath);
            var tail = unescaped.Split('/').LastOrDefault();
            return PluginValidation.IsValidFilename(tail) ? tail : null;
        }
        return null;
    }

    private static JsonArray CollectManifestWarnings(JsonObject manifest)
    {
        var arr = new JsonArray();
        if (manifest["custom_nodes"] is JsonArray nodes)
        {
            foreach (var n in nodes.OfType<JsonObject>())
            {
                if (string.IsNullOrWhiteSpace(n["commit"]?.GetValue<string>()))
                {
                    var name = n["name"]?.GetValue<string>() ?? "node";
                    arr.Add(new JsonObject
                    {
                        ["code"] = "unpinned_node",
                        ["severity"] = "warning",
                        ["target"] = name,
                        ["message"] = $"Custom node '{name}' does not pin a 40-char commit SHA.",
                    });
                }
            }
        }
        return arr;
    }

    private static JsonArray DetectPluginConflicts(List<JsonObject> plugins)
    {
        var arr = new JsonArray();
        var seen = new Dictionary<string, (string Pid, string Sig)>(StringComparer.OrdinalIgnoreCase);
        var comfyCommits = new Dictionary<string, List<string>>(StringComparer.Ordinal);
        foreach (var p in plugins.Where(x => x["enabled"]?.GetValue<bool>() == true))
        {
            var pid = p["id"]?.GetValue<string>() ?? "";
            var m = p["manifest"] as JsonObject;
            var commit = (m?["runtime"] as JsonObject)?["comfy_commit"]?.GetValue<string>();
            if (!string.IsNullOrWhiteSpace(commit))
            {
                if (!comfyCommits.TryGetValue(commit, out var list))
                {
                    list = [];
                    comfyCommits[commit] = list;
                }
                list.Add(pid);
            }
            if (m?["custom_nodes"] is not JsonArray nodes) continue;
            foreach (var n in nodes.OfType<JsonObject>())
            {
                var name = n["name"]?.GetValue<string>() ?? "";
                var repo = (n["repo"]?.GetValue<string>() ?? "").TrimEnd('/');
                var sig = $"{repo}@{n["commit"]?.GetValue<string>()}@{n["ref"]?.GetValue<string>()}";
                if (seen.TryGetValue(name, out var prev) && prev.Sig != sig)
                {
                    arr.Add(new JsonObject
                    {
                        ["code"] = "node_version_conflict",
                        ["target"] = name,
                        ["message"] = $"Custom node '{name}' conflicts between '{prev.Pid}' and '{pid}'.",
                    });
                }
                else
                {
                    seen[name] = (pid, sig);
                }
            }
        }
        if (comfyCommits.Count > 1)
        {
            var desc = string.Join(", ", comfyCommits.Select(kv => $"{kv.Key[..Math.Min(8, kv.Key.Length)]} ({string.Join("/", kv.Value)})"));
            arr.Add(new JsonObject
            {
                ["code"] = "comfy_commit_conflict",
                ["target"] = "comfy_commit",
                ["message"] = $"Enabled plugins specify different ComfyUI commits: {desc}",
            });
        }
        return arr;
    }

    private static JsonObject PluginPublicJson(JsonObject rec)
    {
        var m = rec["manifest"] as JsonObject ?? new JsonObject();
        var rt = m["runtime"] as JsonObject;
        var nodes = m["custom_nodes"] as JsonArray ?? new JsonArray();
        var models = m["models"] as JsonArray ?? new JsonArray();
        var wfs = m["workflows"] as JsonArray ?? new JsonArray();
        int unpinned = nodes.OfType<JsonObject>().Count(n => string.IsNullOrWhiteSpace(n["commit"]?.GetValue<string>()));
        return new JsonObject
        {
            ["id"] = rec["id"]?.GetValue<string>() ?? "",
            ["name"] = m["name"]?.GetValue<string>() ?? "",
            ["version"] = m["version"]?.GetValue<string>() ?? "1.0.0",
            ["description"] = m["description"]?.GetValue<string>() ?? "",
            ["enabled"] = rec["enabled"]?.GetValue<bool>() ?? true,
            ["recommended_gpu"] = rt?["recommended_gpu"]?.GetValue<string>(),
            ["workflows_count"] = wfs.Count,
            ["models_count"] = models.Count,
            ["custom_nodes_count"] = nodes.Count,
            ["unpinned_nodes_count"] = unpinned,
            ["models"] = models.DeepClone(),
        };
    }

    private JsonObject? LatestPluginJobJson()
    {
        lock (_pluginLock)
        {
            if (_pluginJobs.Count == 0) return null;
            var active = _pluginJobs.Values
                .Where(j => ActivePluginJobStates.Contains(j["state"]?.GetValue<string>() ?? ""))
                .ToList();
            var pool = active.Count > 0 ? active : _pluginJobs.Values.ToList();
            return pool.OrderByDescending(j => j["at"]?.GetValue<double>() ?? 0).FirstOrDefault()?.DeepClone() as JsonObject;
        }
    }

    private static string? TryGetString(JsonNode? node) =>
        node is JsonValue jv && jv.TryGetValue<string>(out var v) ? v : null;

    private static bool? TryGetBool(JsonNode? node) =>
        node is JsonValue jv && jv.TryGetValue<bool>(out var v) ? v : null;

    private static int? TryGetInt(JsonNode? node) =>
        node is JsonValue jv && jv.TryGetValue<int>(out var v) ? v : null;

    private static long? TryGetLong(JsonNode? node) =>
        node is JsonValue jv && jv.TryGetValue<long>(out var v) ? v : null;

    private static double? TryGetDouble(JsonNode? node) =>
        node is JsonValue jv && jv.TryGetValue<double>(out var v) ? v : null;

    private static string? ReadOptionalString(JsonObject obj, string key, string code = "validation_error")
    {
        if (!obj.TryGetPropertyValue(key, out var node) || node is null) return null;
        if (node is JsonValue jv && jv.TryGetValue<string>(out var v)) return v;
        throw new LocalProblemException(code, $"Field '{key}' must be a string.", 422);
    }

    private static bool? ReadOptionalBool(JsonObject obj, string key, string code = "validation_error")
    {
        if (!obj.TryGetPropertyValue(key, out var node) || node is null) return null;
        if (node is JsonValue jv && jv.TryGetValue<bool>(out var v)) return v;
        throw new LocalProblemException(code, $"Field '{key}' must be a boolean.", 422);
    }

    private static int? ReadOptionalInt(JsonObject obj, string key, string code = "validation_error")
    {
        if (!obj.TryGetPropertyValue(key, out var node) || node is null) return null;
        if (node is JsonValue jv && jv.TryGetValue<int>(out var v)) return v;
        throw new LocalProblemException(code, $"Field '{key}' must be an integer.", 422);
    }

    private static string? ReadElementString(JsonNode? node, string fieldDesc, string code = "validation_error")
    {
        if (node is null) return null;
        if (node is JsonValue jv && jv.TryGetValue<string>(out var v)) return v;
        throw new LocalProblemException(code, $"{fieldDesc} must be a string.", 422);
    }

    private static LocalProblemException? FindNestedProblem(Exception ex)
    {
        for (Exception? cur = ex; cur is not null; cur = cur.InnerException)
        {
            if (cur is LocalProblemException lpe) return lpe;
        }
        return null;
    }

    private static JsonArray ToJsonArray(IEnumerable<string> items)
    {
        var a = new JsonArray();
        foreach (var s in items) a.Add(s);
        return a;
    }

    private static JsonNode? TryParseJson(string txt)
    {
        try { return JsonNode.Parse(txt); } catch { return null; }
    }

    private static double NowEpoch() => DateTimeOffset.UtcNow.ToUnixTimeSeconds();
    private static string RandomUrlSafe(int bytes) =>
        Convert.ToBase64String(RandomNumberGenerator.GetBytes(bytes)).Replace('+', '-').Replace('/', '_').TrimEnd('=');

    private async Task ReleasePendingOnShutdownAsync(CancellationToken ct)
    {
        List<(string Sid, JsonObject Cur)> targets = [];
        lock (_lock)
        {
            var sessions = LoadSessions();
            foreach (var kv in sessions)
            {
                if (_inProgress.ContainsKey(kv.Key)) continue;
                if (kv.Value is not JsonObject s) continue;
                var phase = TryGetString(s["phase"]) ?? "idle";
                if (phase is "stopping" or "release_pending")
                    targets.Add((kv.Key, (JsonObject)s.DeepClone()));
            }
        }
        if (targets.Count == 0) return;
        await Task.WhenAll(targets.Select(t => ReleaseOneAsync(t.Sid, t.Cur, ct))).ConfigureAwait(false);
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref _disposed, 1) != 0) return;

        Colab.StopKeepalive(null);
        lock (_pluginLock)
        {
            foreach (var cts in _pluginCancels.Values)
            {
                try { cts.Cancel(); } catch { /* ignore */ }
            }
        }

        bool hasActive = false;
        lock (_lock)
        {
            var sessions = LoadSessions();
            bool changed = false;
            foreach (var kv in sessions)
            {
                if (kv.Value is not JsonObject s) continue;
                var phase = TryGetString(s["phase"]) ?? "idle";
                if (ActivePhases.Contains(phase))
                {
                    hasActive = true;
                    s["phase"] = "release_pending";
                    s["detail"] = "controller_shutdown";
                    s["reason"] = "controller_shutdown";
                    s["updated_at"] = LocalStateStore.UtcStamp();
                    changed = true;
                }
            }
            if (changed) SaveSessions(sessions);
        }

        try { _shutdown.Cancel(); } catch { /* ignore */ }
        try { _monitorTask.Wait(TimeSpan.FromSeconds(2)); } catch { /* ignore */ }

        if (hasActive)
        {
            try
            {
                using var releaseCts = new CancellationTokenSource(TimeSpan.FromSeconds(6));
                Task.Run(() => ReleasePendingOnShutdownAsync(releaseCts.Token), releaseCts.Token)
                    .Wait(TimeSpan.FromSeconds(6));
            }
            catch { /* best-effort bounded release on shutdown */ }
        }

        Colab.Dispose();
        Google.Dispose();
        _pluginHttp.Dispose();
        _http.Dispose();
        _shutdown.Dispose();
    }
}
