using System.Collections.Concurrent;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace Xi.XIcolab.Desktop.LocalEngine;

/// <summary>
/// Full native C# Controller orchestrating multi-session Colab runtimes, 503 auto-retry,
/// hourly Drive token relay, smart model downloads, plugin protocol, and Plan B ComfyUI hot-reload.
/// </summary>
public sealed class LocalControllerService : IDisposable
{
    public const int MaxParallelSessions = 5;
    private static readonly HashSet<string> ActivePhases = new(StringComparer.Ordinal)
        { "queued", "allocating", "booting", "running", "stopping", "release_pending" };
    private static readonly Regex WorkbenchRx = new(@"\Ahttps://[a-z0-9-]+\.trycloudflare\.com\z", RegexOptions.CultureInvariant);
    private static readonly string[] AllGpus = ["CPU", "T4", "L4", "G4", "A100", "H100"];
    private static readonly string[] AllModelCategories =
    [
        "audio_encoders", "checkpoints", "clip", "clip_vision", "configs", "controlnet",
        "diffusers", "diffusion_models", "embeddings", "gligen", "hypernetworks", "ipadapter",
        "loras", "model_patches", "photomaker", "style_models", "text_encoders", "ultralytics",
        "ultralytics_bbox", "ultralytics_segm", "unet", "upscale_models", "vae", "vae_approx"
    ];

    public LocalStateStore Store { get; }
    public LocalGoogleAndDrive Google { get; }
    public LocalColabClient Colab { get; }
    public bool DevMode { get; set; }

    private readonly object _lock = new();
    private readonly HttpClient _http = new(new HttpClientHandler { AllowAutoRedirect = false }) { Timeout = TimeSpan.FromSeconds(180) };
    private readonly ConcurrentDictionary<string, double> _nextDriveRefresh = new();
    private readonly ConcurrentDictionary<string, double> _workerSeen = new();
    private readonly ConcurrentDictionary<string, bool> _inProgress = new();
    private readonly ConcurrentDictionary<string, JsonObject> _pluginJobs = new();
    private readonly ConcurrentDictionary<string, CancellationTokenSource> _pluginCancels = new();
    private readonly CancellationTokenSource _shutdown = new();
    private JsonObject? _usageCache;
    private double _usageAt;
    private int _tickBusy;

    public LocalControllerService(LocalStateStore store, LocalGoogleAndDrive google, LocalColabClient colab)
    {
        Store = store;
        Google = google;
        Colab = colab;
        _ = Task.Run(MonitorLoopAsync);
    }

    private async Task MonitorLoopAsync()
    {
        while (!_shutdown.IsCancellationRequested)
        {
            try
            {
                await TickAsync(_shutdown.Token).ConfigureAwait(false);
            }
            catch { /* keep monitoring */ }
            try { await Task.Delay(4000, _shutdown.Token).ConfigureAwait(false); }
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

    public async Task<JsonObject> UsageAsync(bool force, CancellationToken ct = default)
    {
        if (Google.StatusJson()["colab"] is null)
            return new JsonObject { ["balance"] = null, ["units_per_hour"] = null, ["active_assignments"] = 0, ["stale"] = true };
        var now = NowEpoch();
        if (!force && _usageCache is not null && now - _usageAt < 45)
            return (JsonObject)_usageCache.DeepClone();
        try
        {
            var fresh = await Colab.UsageAsync(ct).ConfigureAwait(false);
            fresh["at"] = now;
            fresh["stale"] = false;
            _usageCache = fresh;
            _usageAt = now;
            return (JsonObject)fresh.DeepClone();
        }
        catch
        {
            if (_usageCache is not null)
            {
                var copy = (JsonObject)_usageCache.DeepClone();
                copy["stale"] = true;
                return copy;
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
        RequireInactive();
        Store.PutNode("mappings.json", body);
        return GetMappings();
    }

    public JsonObject UpdateSecrets(JsonObject body)
    {
        var current = Store.GetObject("download-secrets.json");
        foreach (var key in new[] { "civitai_key", "huggingface_token" })
        {
            if (!body.ContainsKey(key)) continue;
            var val = body[key]?.GetValue<string>()?.Trim();
            if (string.IsNullOrEmpty(val)) current.Remove(key);
            else current[key] = val;
        }
        Store.PutNode("download-secrets.json", current);
        return new JsonObject
        {
            ["civitai_key"] = !string.IsNullOrWhiteSpace(current["civitai_key"]?.GetValue<string>()),
            ["huggingface_token"] = !string.IsNullOrWhiteSpace(current["huggingface_token"]?.GetValue<string>()),
        };
    }

    public async Task<JsonObject> PreflightAsync(CancellationToken ct = default)
    {
        var res = await Google.CheckMappingsAsync(GetMappings(), ct).ConfigureAwait(false);
        res["id"] = Guid.NewGuid().ToString();
        res["expires"] = NowEpoch() + 600;
        return res;
    }

    // -------------------------------------------------------------------------
    // Multi-session lifecycle
    // -------------------------------------------------------------------------

    private JsonObject LoadSessions() => Store.GetObject("sessions.json");
    private void SaveSessions(JsonObject sessions) => Store.PutNode("sessions.json", sessions);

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

        var gpu = req["gpu"]?.GetValue<string>()?.Trim().ToUpperInvariant() ?? "L4";
        if (!AllGpus.Contains(gpu))
            throw new LocalProblemException("validation_error", $"Unsupported GPU tier: {gpu}", 422);
        var highMem = req["high_memory"]?.GetValue<bool>() ?? false;
        var idleMin = Math.Clamp(req["idle_minutes"]?.GetValue<int>() ?? 30, 5, 120);
        var maxMin = Math.Clamp(req["max_runtime_minutes"]?.GetValue<int>() ?? 240, 20, 720);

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
                ["phase"] = "queued",
                ["detail"] = "preflight_recheck",
                ["mode"] = gpu == "CPU" ? "download_only" : "comfyui",
                ["gpu"] = gpu,
                ["high_memory"] = highMem,
                ["progress"] = 0,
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
            _inProgress[sid] = true;
        }
        Store.AppendEvent(sid, "session_queued", new JsonObject { ["gpu"] = gpu });
        _ = Task.Run(() => LaunchSessionAsync(sid, mappings));
        return PublicSessionJson(session);
    }

    private async Task LaunchSessionAsync(string sid, JsonObject mappings)
    {
        try
        {
            var cur = GetSession(sid);
            if (cur is null) return;
            var gpu = cur["gpu"]!.GetValue<string>();
            var isCpu = gpu == "CPU";
            var highMem = cur["high_memory"]?.GetValue<bool>() ?? false;

            var check = await Google.CheckMappingsAsync(mappings, _shutdown.Token).ConfigureAwait(false);
            if (check["ok"]?.GetValue<bool>() != true)
                throw new LocalProblemException("preflight_failed", "Drive folder check failed. Verify folder permissions in Drive Folders.", 409);
            var folders = (JsonObject)check["folders"]!.DeepClone();
            UpdateSession(sid, null, s => s["folders"] = folders.DeepClone());

            if (!isCpu)
            {
                var usage = await UsageAsync(force: true, _shutdown.Token).ConfigureAwait(false);
                var bal = usage["balance"]?.GetValue<double>() ?? 0;
                if (bal <= 0)
                    throw new LocalProblemException("compute_units_required", "GPU ComfyUI requires positive Colab compute units. Use CPU mode for free downloads.", 409);
            }

            UpdateSession(sid, "allocating", s =>
            {
                s["detail"] = "requesting_selected_gpu";
                s["progress"] = 4;
                s["allocation_attempted"] = true;
                s["allocation_at"] = NowEpoch();
            });

            ColabAssignment? assignment = null;
            int[] retryDelays = [5, 10, 16];
            for (int attempt = 0; attempt <= retryDelays.Length; attempt++)
            {
                try
                {
                    assignment = await Colab.AllocateAsync(sid, gpu, highMem, _shutdown.Token).ConfigureAwait(false);
                    break;
                }
                catch (LocalProblemException ex) when (ex.Code == "colab_allocation_503" && attempt < retryDelays.Length)
                {
                    UpdateSession(sid, "allocating", s =>
                    {
                        s["detail"] = "retrying_allocation";
                        s["retry_attempt"] = attempt + 1;
                    });
                    await Task.Delay(retryDelays[attempt] * 1000, _shutdown.Token).ConfigureAwait(false);
                }
            }
            if (assignment is null)
                throw new LocalProblemException("colab_allocation_503", "Colab could not allocate runtime after retries.", 503);

            UpdateSession(sid, "booting", s =>
            {
                s["detail"] = "uploading_worker";
                s["endpoint"] = assignment.Endpoint;
                s["progress"] = 8;
                s["booted_at"] = NowEpoch();
            });

            var (driveAccess, driveLifetime) = await Google.GetAccessTokenAsync("drive", _shutdown.Token).ConfigureAwait(false);
            _nextDriveRefresh[sid] = NowEpoch() + Math.Max(30, driveLifetime - 180);

            var latest = GetSession(sid)!;
            var pluginPlan = CompilePluginPlan(mappings);
            var startup = new JsonObject
            {
                ["session_id"] = sid,
                ["gpu"] = gpu,
                ["idle_minutes"] = latest["idle_minutes"]!.GetValue<int>(),
                ["max_runtime_minutes"] = latest["max_runtime_minutes"]!.GetValue<int>(),
                ["folders"] = folders.DeepClone(),
                ["worker_key"] = latest["worker_key"]!.GetValue<string>(),
                ["password"] = latest["password"]!.GetValue<string>(),
                ["broker_url"] = "",
                ["broker_token"] = RandomUrlSafe(45),
                ["drive_access"] = new JsonObject
                {
                    ["access_token"] = driveAccess,
                    ["expires_at"] = (long)NowEpoch() + driveLifetime,
                },
                ["model_kinds"] = ToJsonArray(AllModelCategories),
                ["required_nodes"] = pluginPlan["required_nodes"]!.DeepClone(),
                ["required_models"] = mappings["required_models"]?.DeepClone() ?? new JsonObject(),
                ["plugin_nodes"] = pluginPlan["custom_nodes"]!.DeepClone(),
                ["plugin_extra_pip"] = pluginPlan["extra_pip"]!.DeepClone(),
                ["plugin_comfy_commit"] = pluginPlan["comfy_commit"]?.DeepClone(),
                ["plugin_comfy_settings"] = pluginPlan["comfy_settings"]!.DeepClone(),
                ["plugin_preload_models"] = pluginPlan["preload_models"]!.DeepClone(),
                ["dev_mode"] = DevMode,
                ["bundle_sha256"] = mappings["bundle_sha256"]?.DeepClone(),
                ["requirements_sha256"] = mappings["requirements_sha256"]?.DeepClone(),
                ["download_limit"] = 100L * 1024L * 1024L * 1024L,
            };

            await Colab.BootstrapWorkerAsync(assignment, startup, _shutdown.Token).ConfigureAwait(false);
            _workerSeen[sid] = NowEpoch();
        }
        catch (Exception ex)
        {
            Colab.StopKeepalive(sid);
            var code = ex is LocalProblemException lp ? lp.Code : "colab_bootstrap_or_allocate_failed";
            var latest = GetSession(sid);
            var attempted = latest?["allocation_attempted"]?.GetValue<bool>() == true;
            UpdateSession(sid, attempted ? "release_pending" : "failed", s =>
            {
                s["detail"] = code;
                s["reason"] = "startup_failed";
                s["error"] = ex.Message;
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
            foreach (var sid in activeIds)
                await TickOneSessionAsync(sid, ct).ConfigureAwait(false);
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

        var ep = cur["endpoint"]?.GetValue<string>();
        if (string.IsNullOrWhiteSpace(ep)) return;
        try
        {
            var assignment = await Colab.LookupAsync(ep, ct).ConfigureAwait(false);
            if (assignment is null)
            {
                Colab.StopKeepalive(sid);
                UpdateSession(sid, phase == "booting" ? "failed" : "stopped", s =>
                {
                    s["detail"] = "colab_assignment_ended";
                    s["release_confirmed"] = true;
                    s["url"] = null;
                });
                return;
            }
            Colab.TouchKeepalive(sid, assignment);

            // Refresh short-lived Drive access token hourly via private Colab channel
            if (!_nextDriveRefresh.TryGetValue(sid, out var nextAt) || NowEpoch() >= nextAt)
            {
                var (access, life) = await Google.GetAccessTokenAsync("drive", ct).ConfigureAwait(false);
                var payload = new JsonObject { ["access_token"] = access, ["expires_at"] = (long)NowEpoch() + life };
                await Colab.UploadFileAsync(assignment, $"xicolab-{sid.Replace("-", "")}-drive.json", Encoding.UTF8.GetBytes(payload.ToJsonString()), ct).ConfigureAwait(false);
                _nextDriveRefresh[sid] = NowEpoch() + Math.Max(30, life - 180);
            }

            var status = await Colab.RemoteJsonAsync(assignment, $"xicolab-{sid.Replace("-", "")}-status.json", ct).ConfigureAwait(false);
            if (status is null) return;
            var updatedAt = status["updated_at"]?.GetValue<double>() ?? 0;
            if (Math.Abs(NowEpoch() - updatedAt) > 100) return;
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
                UpdateSession(sid, "release_pending", s =>
                {
                    s["detail"] = "worker_failed";
                    s["reason"] = "startup_failed";
                    s["error"] = status["error"]?.GetValue<string>() ?? "Worker failed.";
                });
                return;
            }

            var nextPhase = verified ? "running" : (wState is "draining" or "drained" ? "stopping" : "booting");
            UpdateSession(sid, nextPhase, s =>
            {
                s["detail"] = verified ? (status["detail"]?.GetValue<string>() ?? "ready")
                    : (publish ? "waiting_public_tunnel" : (status["detail"]?.GetValue<string>() ?? "booting"));
                s["progress"] = verified ? 100 : (publish ? 94 : (status["progress"]?.GetValue<int>() ?? 10));
                foreach (var k in new[] { "busy", "queue_running", "queue_pending", "idle_seconds", "health", "flush", "gpu_name", "mode", "mounts", "tasks", "events" })
                    if (status[k] is not null) s[k] = status[k]!.DeepClone();
                if (verified) { s["url"] = incomingUrl; s["error"] = null; }
                if (nextPhase == "stopping") { s["stop_deadline"] = NowEpoch() + 75; s["drain_sent"] = true; }
            });
        }
        catch { /* retry next tick */ }
    }

    private async Task ReleaseOneAsync(string sid, JsonObject cur, CancellationToken ct)
    {
        Colab.StopKeepalive(sid);
        try
        {
            var ep = cur["endpoint"]?.GetValue<string>();
            if (string.IsNullOrWhiteSpace(ep) && cur["allocation_attempted"]?.GetValue<bool>() == true)
            {
                ep = await Colab.ReconcileAsync(sid, cur["gpu"]?.GetValue<string>() ?? "L4", cur["high_memory"]?.GetValue<bool>() ?? false, ct).ConfigureAwait(false);
            }
            var deadline = cur["stop_deadline"]?.GetValue<double>() ?? 0;
            if (!string.IsNullOrWhiteSpace(ep) && cur["phase"]?.GetValue<string>() == "stopping" && NowEpoch() < deadline)
            {
                if (cur["drain_sent"]?.GetValue<bool>() != true && !string.IsNullOrWhiteSpace(cur["url"]?.GetValue<string>()))
                {
                    try { await WorkerCallAsync(cur, "drain", new JsonObject(), 10, ct).ConfigureAwait(false); } catch { }
                    UpdateSession(sid, null, s => s["drain_sent"] = true);
                }
                var assignment = await Colab.LookupAsync(ep, ct).ConfigureAwait(false);
                if (assignment is not null)
                {
                    var w = await Colab.RemoteJsonAsync(assignment, $"xicolab-{sid.Replace("-", "")}-status.json", ct).ConfigureAwait(false);
                    if (w?["state"]?.GetValue<string>() != "drained") return;
                    UpdateSession(sid, null, s => s["flush"] = w["flush"]?.DeepClone());
                }
            }
            if (!string.IsNullOrWhiteSpace(ep))
                await Colab.ReleaseAsync(ep, ct).ConfigureAwait(false);
            var reason = cur["reason"]?.GetValue<string>();
            var finalPhase = reason is "startup_failed" or "worker_health_lost" ? "failed" : "stopped";
            UpdateSession(sid, finalPhase, s =>
            {
                s["detail"] = "release_confirmed";
                s["release_confirmed"] = true;
                s["url"] = null;
                s["password"] = null;
                s["worker_key"] = null;
            });
            _nextDriveRefresh.TryRemove(sid, out _);
            _workerSeen.TryRemove(sid, out _);
        }
        catch
        {
            UpdateSession(sid, "release_pending", s => s["detail"] = "release_unconfirmed");
        }
    }

    public JsonObject StopSession(string? sessionId, string reason = "requested")
    {
        var target = GetSession(sessionId);
        if (target is null) return PublicSessionJson(null);
        var sid = target["id"]!.GetValue<string>();
        Colab.StopKeepalive(sid);
        var phase = target["phase"]?.GetValue<string>() ?? "idle";
        if (ActivePhases.Contains(phase) && phase is not ("stopping" or "release_pending"))
        {
            UpdateSession(sid, "stopping", s =>
            {
                s["detail"] = "stop_requested";
                s["reason"] = reason;
                s["stop_deadline"] = NowEpoch() + (!string.IsNullOrWhiteSpace(s["url"]?.GetValue<string>()) ? 80 : 0);
            });
        }
        return PublicSessionJson(GetSession(sid));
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
        var cur = RequireRunning(sessionId);
        await WorkerCallAsync(cur, "idle", new JsonObject { ["minutes"] = minutes }, 12, ct).ConfigureAwait(false);
        var sid = cur["id"]!.GetValue<string>();
        UpdateSession(sid, null, s => s["idle_minutes"] = minutes);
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
        var sid = sessionId ?? req["session_id"]?.GetValue<string>();
        var cur = RequireRunning(sid, preferCpu: string.IsNullOrWhiteSpace(sid));
        var target = req["target"]?.GetValue<string>() ?? "";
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
        var timeout = Math.Clamp(req["timeout_seconds"]?.GetValue<int>() ?? 90, 15, 240);
        var res = await WorkerCallAsync(cur, "restart_comfy", new JsonObject { ["timeout_seconds"] = timeout }, timeout + 20, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        Store.AppendEvent(cur["id"]?.GetValue<string>(), "comfy_restarted");
        return res;
    }

    public async Task<JsonObject> ComfyLogsAsync(string source, int tail, string? sessionId, CancellationToken ct = default)
    {
        var cur = RequireRunning(sessionId);
        var res = await WorkerCallAsync(cur, "comfy_logs", new JsonObject { ["source"] = source, ["tail"] = tail }, 20, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        return res;
    }

    public async Task<JsonObject> ComfySyncNodeAsync(string nodeName, JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        var cur = RequireRunningGpu(sessionId);
        var payload = new JsonObject
        {
            ["node_name"] = nodeName,
            ["files"] = req["files"]?.DeepClone() ?? new JsonArray(),
            ["restart"] = req["restart"]?.GetValue<bool>() ?? false,
        };
        var res = await WorkerCallAsync(cur, "sync_node", payload, 120, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        return res;
    }

    public async Task<JsonObject> ComfySyncCoreAsync(JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        if (!DevMode)
            throw new LocalProblemException("dev_mode_disabled", "Core ComfyUI source syncing is disabled. Enable dev_mode in Settings.", 403);
        var cur = RequireRunningGpu(sessionId);
        var res = await WorkerCallAsync(cur, "sync_core", req, 120, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        return res;
    }

    public async Task<JsonObject> ComfyPipAsync(JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        var cur = RequireRunningGpu(sessionId);
        var res = await WorkerCallAsync(cur, "pip_install", req, 320, ct).ConfigureAwait(false);
        res["session_id"] = cur["id"]!.GetValue<string>();
        return res;
    }

    public async Task<JsonObject> ComfyProxyAsync(JsonObject req, string? sessionId, CancellationToken ct = default)
    {
        var cur = RequireRunningGpu(sessionId);
        var url = cur["url"]!.GetValue<string>();
        var path = req["path"]?.GetValue<string>()?.Trim() ?? "/";
        if (!path.StartsWith('/') || path.StartsWith("//") || path.StartsWith("/_xicolab", StringComparison.Ordinal) || path.Contains(".."))
            throw new LocalProblemException("validation_error", "Invalid ComfyUI proxy path.", 422);
        var methodStr = (req["method"]?.GetValue<string>() ?? "GET").ToUpperInvariant();
        var method = methodStr switch { "POST" => HttpMethod.Post, "PUT" => HttpMethod.Put, "DELETE" => HttpMethod.Delete, _ => HttpMethod.Get };
        using var msg = new HttpRequestMessage(method, url + path);
        var basic = Convert.ToBase64String(Encoding.UTF8.GetBytes($"xicolab:{cur["password"]!.GetValue<string>()}"));
        msg.Headers.Authorization = new AuthenticationHeaderValue("Basic", basic);
        if (req["body"] is JsonNode body)
            msg.Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json");
        using var resp = await _http.SendAsync(msg, ct).ConfigureAwait(false);
        var text = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        var ctype = resp.Content.Headers.ContentType?.ToString() ?? "";
        JsonNode? parsed = ctype.Contains("json", StringComparison.OrdinalIgnoreCase)
            ? TryParseJson(text) ?? JsonValue.Create(text)
            : JsonValue.Create(text.Length > 65536 ? text[..65536] : text);
        return new JsonObject
        {
            ["status"] = (int)resp.StatusCode,
            ["content_type"] = ctype,
            ["data"] = parsed,
            ["session_id"] = cur["id"]!.GetValue<string>(),
        };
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
        var url = req["url"]?.GetValue<string>()?.Trim() ?? "";
        var enabled = req["enabled"]?.GetValue<bool>() ?? true;
        var autoFolders = req["auto_create_folders"]?.GetValue<bool>() ?? true;
        var rootId = req["root_folder_id"]?.GetValue<string>();
        var syncWf = req["sync_workflows"]?.GetValue<bool>() ?? true;

        var (manifest, provider, manifestUrl, rawBase) = await FetchPluginManifestAsync(url, ct).ConfigureAwait(false);
        var pid = manifest["id"]!.GetValue<string>();
        await CachePluginConfigsAsync(pid, manifest, rawBase, ct).ConfigureAwait(false);

        var created = new List<string>();
        var mappings = GetMappings();
        if (autoFolders && Google.StatusJson()["drive"] is not null)
        {
            (mappings, created) = await EnsurePluginFoldersAsync(manifest, true, rootId, ct).ConfigureAwait(false);
        }
        var synced = syncWf && Google.StatusJson()["drive"] is not null
            ? await SyncPluginAssetsAsync(manifest, rawBase, mappings, ct).ConfigureAwait(false)
            : new JsonObject { ["workflows_synced"] = 0, ["inputs_synced"] = 0 };

        var plugins = Store.GetObject("plugins.json");
        var now = LocalStateStore.UtcStamp();
        var record = new JsonObject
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
        Store.AppendEvent(null, "plugin_installed", new JsonObject { ["plugin_id"] = pid });
        return new JsonObject
        {
            ["plugin"] = PluginPublicJson(record),
            ["created_folders"] = ToJsonArray(created),
            ["synced"] = synced,
            ["warnings"] = record["warnings"]!.DeepClone(),
            ["conflicts"] = DetectPluginConflicts(plugins.Select(kv => kv.Value as JsonObject).Where(o => o is not null).Cast<JsonObject>().ToList()),
        };
    }

    public JsonObject PluginToggle(string pluginId, bool enabled)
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

    public async Task<JsonObject> PluginUpdateAsync(string pluginId, CancellationToken ct = default)
    {
        var plugins = Store.GetObject("plugins.json");
        var existing = plugins[pluginId] as JsonObject
            ?? throw new LocalProblemException("plugin_missing", "Plugin was not found.", 404);
        var sourceUrl = existing["source_url"]!.GetValue<string>();
        var prevVer = (existing["manifest"] as JsonObject)?["version"]?.GetValue<string>();
        var wasEnabled = existing["enabled"]?.GetValue<bool>() ?? true;
        var res = await PluginInstallAsync(new JsonObject
        {
            ["url"] = sourceUrl,
            ["enabled"] = wasEnabled,
            ["auto_create_folders"] = false,
            ["sync_workflows"] = true,
        }, ct).ConfigureAwait(false);
        res["previous_version"] = prevVer;
        return res;
    }

    public async Task<JsonObject> PluginUninstallAsync(string pluginId, bool deleteWorkflows, CancellationToken ct = default)
    {
        var plugins = Store.GetObject("plugins.json");
        if (!plugins.ContainsKey(pluginId))
            throw new LocalProblemException("plugin_missing", "Plugin was not found.", 404);
        plugins.Remove(pluginId);
        Store.PutNode("plugins.json", plugins);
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
        return new JsonObject { ["ok"] = true, ["id"] = pluginId, ["workflows_deleted"] = wfDeleted };
    }

    public JsonObject PluginDeploy(string pluginId, JsonObject req)
    {
        var plugins = Store.GetObject("plugins.json");
        var rec = plugins[pluginId] as JsonObject
            ?? throw new LocalProblemException("plugin_missing", "Install the plugin before deploying.", 404);
        if (_pluginJobs.Values.Any(j => j["state"]?.GetValue<string>() is "queued" or "syncing_assets" or "launching_cpu" or "downloading" or "releasing_cpu"))
            throw new LocalProblemException("plugin_deploy_busy", "Another plugin deployment job is already in progress.", 409);

        var manifest = (JsonObject)rec["manifest"]!.DeepClone();
        var allModels = (manifest["models"] as JsonArray)?.OfType<JsonObject>().ToList() ?? [];
        var wanted = (req["model_ids"] as JsonArray)?.Select(n => n?.GetValue<string>()).Where(s => !string.IsNullOrEmpty(s)).ToHashSet();
        var selected = wanted is null ? allModels.Where(m => m["required"]?.GetValue<bool>() != false).ToList() : allModels.Where(m => wanted.Contains(m["id"]?.GetValue<string>())).ToList();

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
        _pluginJobs[jobId] = job;
        _pluginCancels[jobId] = cts;
        _ = Task.Run(() => RunPluginDeployAsync(jobId, rec, manifest, selected, req, cts.Token));
        return (JsonObject)job.DeepClone();
    }

    public JsonObject GetPluginJob(string jobId) =>
        _pluginJobs.TryGetValue(jobId, out var job) ? (JsonObject)job.DeepClone() : throw new LocalProblemException("plugin_job_missing", "Plugin deploy job not found.", 404);

    public JsonObject CancelPluginJob(string jobId)
    {
        if (!_pluginJobs.TryGetValue(jobId, out var job) || !_pluginCancels.TryGetValue(jobId, out var cts))
            throw new LocalProblemException("plugin_job_missing", "Plugin deploy job not found.", 404);
        cts.Cancel();
        job["detail"] = "cancelling";
        return (JsonObject)job.DeepClone();
    }

    private async Task RunPluginDeployAsync(string jobId, JsonObject rec, JsonObject manifest, List<JsonObject> models, JsonObject req, CancellationToken ct)
    {
        var job = _pluginJobs[jobId];
        string? autoCpuSid = null;
        try
        {
            job["state"] = "syncing_assets";
            var autoFolders = req["auto_create_folders"]?.GetValue<bool>() ?? true;
            var rootId = req["root_folder_id"]?.GetValue<string>();
            var (mappings, created) = await EnsurePluginFoldersAsync(manifest, autoFolders, rootId, ct).ConfigureAwait(false);
            job["created_folders"] = ToJsonArray(created);
            if (req["sync_workflows"]?.GetValue<bool>() != false)
            {
                var synced = await SyncPluginAssetsAsync(manifest, rec["raw_base"]!.GetValue<string>(), mappings, ct).ConfigureAwait(false);
                job["workflows_synced"] = synced["workflows_synced"]?.GetValue<int>() ?? 0;
                job["inputs_synced"] = synced["inputs_synced"]?.GetValue<int>() ?? 0;
            }
            if (ct.IsCancellationRequested) { job["state"] = "cancelled"; return; }

            var existing = await CheckExistingModelsOnDriveAsync(manifest, mappings["folders"] as JsonObject ?? new JsonObject(), ct).ConfigureAwait(false);
            var pending = new List<(int Idx, JsonObject Model)>();
            var items = (JsonArray)job["items"]!;
            for (int i = 0; i < models.Count; i++)
            {
                var mid = models[i]["id"]?.GetValue<string>() ?? "";
                if (existing.TryGetValue(mid, out var ex) && ex)
                {
                    ((JsonObject)items[i]!)["state"] = "skipped_exists";
                    job["skipped_models"] = (job["skipped_models"]?.GetValue<int>() ?? 0) + 1;
                }
                else pending.Add((i, models[i]));
            }
            if (pending.Count == 0) { job["state"] = "succeeded"; return; }

            var targetSid = FindRunningSessionForTargets(pending.Select(p => p.Model["target"]?.GetValue<string>() ?? "").ToHashSet());
            if (targetSid is null)
            {
                if (req["auto_launch_cpu"]?.GetValue<bool>() == false)
                    throw new LocalProblemException("worker_not_running", "No running instance with required writable folders is available.", 409);
                job["state"] = "launching_cpu";
                var launched = StartSession(new JsonObject { ["gpu"] = "CPU", ["idle_minutes"] = 15, ["max_runtime_minutes"] = 240 });
                autoCpuSid = launched["id"]!.GetValue<string>();
                targetSid = autoCpuSid;
                var deadline = NowEpoch() + 360;
                while (NowEpoch() < deadline)
                {
                    ct.ThrowIfCancellationRequested();
                    var s = GetSession(autoCpuSid);
                    var p = s?["phase"]?.GetValue<string>();
                    if (p == "running" && !string.IsNullOrWhiteSpace(s?["url"]?.GetValue<string>())) break;
                    if (p is "failed" or "stopped" or "stopping" or "release_pending")
                        throw new LocalProblemException("cpu_launch_failed", s?["error"]?.GetValue<string>() ?? "Temporary CPU instance failed.", 502);
                    await Task.Delay(1500, ct).ConfigureAwait(false);
                }
            }

            job["state"] = "downloading";
            foreach (var (idx, model) in pending)
            {
                ct.ThrowIfCancellationRequested();
                var item = (JsonObject)items[idx]!;
                item["state"] = "downloading";
                try
                {
                    var dl = await SubmitDownloadAsync(model, targetSid, ct).ConfigureAwait(false);
                    var tid = dl["id"]!.GetValue<string>();
                    while (true)
                    {
                        ct.ThrowIfCancellationRequested();
                        var sess = GetSession(targetSid);
                        var tState = (sess?["tasks"] as JsonObject)?[tid] as JsonObject;
                        if (tState is not null)
                        {
                            item["bytes"] = tState["bytes"]?.GetValue<long>() ?? 0L;
                            item["total_bytes"] = tState["total_bytes"]?.DeepClone();
                            var st = tState["state"]?.GetValue<string>();
                            if (st == "succeeded") { item["state"] = "succeeded"; job["completed_models"] = (job["completed_models"]?.GetValue<int>() ?? 0) + 1; break; }
                            if (st == "failed") { item["state"] = "failed"; item["error"] = tState["error"]?.GetValue<string>(); job["failed_models"] = (job["failed_models"]?.GetValue<int>() ?? 0) + 1; break; }
                        }
                        if (sess?["phase"]?.GetValue<string>() != "running") { item["state"] = "failed"; job["failed_models"] = (job["failed_models"]?.GetValue<int>() ?? 0) + 1; break; }
                        await Task.Delay(1000, ct).ConfigureAwait(false);
                    }
                }
                catch (Exception ex) when (ex is not OperationCanceledException)
                {
                    item["state"] = "failed";
                    item["error"] = ex.Message;
                    job["failed_models"] = (job["failed_models"]?.GetValue<int>() ?? 0) + 1;
                }
            }
            job["state"] = (job["failed_models"]?.GetValue<int>() ?? 0) > 0 ? "failed" : "succeeded";
        }
        catch (OperationCanceledException)
        {
            job["state"] = "cancelled";
        }
        catch (Exception ex)
        {
            job["state"] = "failed";
            job["error"] = ex.Message;
        }
        finally
        {
            if (!string.IsNullOrWhiteSpace(autoCpuSid) && req["auto_release_cpu"]?.GetValue<bool>() != false)
            {
                try { StopSession(autoCpuSid, "plugin_deploy_complete"); } catch { }
            }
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

    private async Task<bool> IsWorkbenchReachableAsync(string url, string password, CancellationToken ct)
    {
        try
        {
            using var anon = await _http.GetAsync(url + "/queue", ct).ConfigureAwait(false);
            if ((int)anon.StatusCode != 401) return false;
            using var req = new HttpRequestMessage(HttpMethod.Get, url + "/queue");
            req.Headers.Authorization = new AuthenticationHeaderValue("Basic", Convert.ToBase64String(Encoding.UTF8.GetBytes($"xicolab:{password}")));
            using var auth = await _http.SendAsync(req, ct).ConfigureAwait(false);
            return auth.IsSuccessStatusCode;
        }
        catch { return false; }
    }

    private JsonObject PublicSessionJson(JsonObject? data)
    {
        data ??= GetSession(null) ?? new JsonObject();
        var gpu = data["gpu"]?.GetValue<string>();
        var isCpu = string.Equals(gpu, "CPU", StringComparison.OrdinalIgnoreCase);
        var isRunning = data["phase"]?.GetValue<string>() == "running";
        var url = data["url"]?.GetValue<string>();
        var res = new JsonObject
        {
            ["phase"] = data["phase"]?.GetValue<string>() ?? "idle",
            ["mode"] = data["mode"]?.GetValue<string>() ?? (isCpu ? "download_only" : "comfyui"),
            ["workbench_available"] = isRunning && !isCpu && !string.IsNullOrWhiteSpace(url),
            ["workbench_url"] = isRunning && !isCpu ? url : null,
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
        var src = req["source"]?.GetValue<string>() ?? "auto";
        if (src != "auto") return req;
        var raw = req["url"]?.GetValue<string>()?.Trim() ?? "";
        if (Regex.IsMatch(raw, @"\A\d+\z")) { req["source"] = "civitai"; req["version_id"] = long.Parse(raw); req.Remove("url"); return req; }
        var civVer = Regex.Match(raw, @"(?:modelVersionId=|/api/download/models/)(\d+)", RegexOptions.IgnoreCase);
        if (raw.Contains("civitai.com", StringComparison.OrdinalIgnoreCase))
        {
            req["source"] = "civitai";
            if (civVer.Success) req["version_id"] = long.Parse(civVer.Groups[1].Value);
            else { var m = Regex.Match(raw, @"/models/(\d+)"); if (m.Success) req["model_id"] = long.Parse(m.Groups[1].Value); }
            req.Remove("url");
            return req;
        }
        var hf = Regex.Match(raw, @"^https://(?:www\.)?huggingface\.co/([^/]+/[^/]+)/(?:blob|resolve|raw)/([^/]+)/(.+)$", RegexOptions.IgnoreCase);
        if (hf.Success)
        {
            req["source"] = "huggingface";
            req["repo_id"] = hf.Groups[1].Value;
            req["revision"] = hf.Groups[2].Value;
            req["repo_file"] = hf.Groups[3].Value.Split('?')[0];
            req.Remove("url");
            return req;
        }
        req["source"] = "direct";
        return req;
    }

    private async Task<(JsonObject Manifest, string Provider, string ManifestUrl, string RawBase)> FetchPluginManifestAsync(string rawUrl, CancellationToken ct)
    {
        var (provider, candidates) = ResolvePluginManifestCandidates(rawUrl);
        foreach (var (mUrl, rawBase) in candidates)
        {
            try
            {
                using var resp = await _http.GetAsync(mUrl, ct).ConfigureAwait(false);
                if (!resp.IsSuccessStatusCode) continue;
                var txt = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
                if (JsonNode.Parse(txt) is JsonObject m && m["schema_version"]?.GetValue<int>() == 1 && !string.IsNullOrWhiteSpace(m["id"]?.GetValue<string>()))
                    return (m, provider, mUrl, rawBase);
            }
            catch { /* try next candidate */ }
        }
        throw new LocalProblemException("plugin_manifest_not_found", "Could not fetch valid xicolab-plugin.json from the repository.", 502);
    }

    private static (string Provider, List<(string ManifestUrl, string RawBase)> Candidates) ResolvePluginManifestCandidates(string rawUrl)
    {
        var cleaned = rawUrl.Trim().TrimEnd('/');
        if (!Uri.TryCreate(cleaned, UriKind.Absolute, out var uri) || uri.Scheme != "https")
            throw new LocalProblemException("invalid_plugin_url", "Provide a public HTTPS GitHub, GitLab, Hugging Face, or direct manifest URL.", 422);
        var host = uri.Host.ToLowerInvariant();
        var segs = uri.AbsolutePath.Split('/', StringSplitOptions.RemoveEmptyEntries).Select(Uri.UnescapeDataString).ToArray();
        if (cleaned.EndsWith(".json", StringComparison.OrdinalIgnoreCase) && host is not ("github.com" or "www.github.com" or "gitlab.com" or "www.gitlab.com"))
        {
            var eff = host is "huggingface.co" or "www.huggingface.co" ? cleaned.Replace("/blob/", "/resolve/") : cleaned;
            return (host.Contains("huggingface") ? "huggingface" : "direct", [(eff, eff[..eff.LastIndexOf('/')])]);
        }
        if (host is "github.com" or "www.github.com" && segs.Length >= 2)
        {
            var repo = segs[1].EndsWith(".git") ? segs[1][..^4] : segs[1];
            if (segs.Length >= 4 && segs[2] == "blob")
            {
                var rel = string.Join("/", segs[4..]);
                var raw = $"https://raw.githubusercontent.com/{segs[0]}/{repo}/{segs[3]}/{rel}";
                return ("github", [(raw, raw[..raw.LastIndexOf('/')])]);
            }
            if (segs.Length >= 4 && segs[2] == "tree")
            {
                var sub = segs.Length > 4 ? "/" + string.Join("/", segs[4..]) : "";
                var b = $"https://raw.githubusercontent.com/{segs[0]}/{repo}/{segs[3]}{sub}";
                return ("github", [($"{b}/xicolab-plugin.json", b)]);
            }
            return ("github", [
                ($"https://raw.githubusercontent.com/{segs[0]}/{repo}/main/xicolab-plugin.json", $"https://raw.githubusercontent.com/{segs[0]}/{repo}/main"),
                ($"https://raw.githubusercontent.com/{segs[0]}/{repo}/master/xicolab-plugin.json", $"https://raw.githubusercontent.com/{segs[0]}/{repo}/master"),
            ]);
        }
        if (host is "huggingface.co" or "www.huggingface.co" && segs.Length >= 2)
        {
            var prefix = segs[0] is "datasets" or "spaces" && segs.Length >= 3 ? $"{segs[0]}/{segs[1]}/{segs[2]}" : $"{segs[0]}/{segs[1]}";
            var b = $"https://huggingface.co/{prefix}/resolve/main";
            return ("huggingface", [($"{b}/xicolab-plugin.json", b)]);
        }
        if (host is "gitlab.com" or "www.gitlab.com" && segs.Length >= 2)
        {
            var repoPath = $"{segs[0]}/{segs[1]}";
            return ("gitlab", [
                ($"https://gitlab.com/{repoPath}/-/raw/main/xicolab-plugin.json", $"https://gitlab.com/{repoPath}/-/raw/main"),
                ($"https://gitlab.com/{repoPath}/-/raw/master/xicolab-plugin.json", $"https://gitlab.com/{repoPath}/-/raw/master"),
            ]);
        }
        throw new LocalProblemException("invalid_plugin_url", "Unsupported plugin repository URL.", 422);
    }

    private async Task CachePluginConfigsAsync(string pluginId, JsonObject manifest, string rawBase, CancellationToken ct)
    {
        var cfgDir = System.IO.Path.Combine(Store.RootDir, "plugin-configs", pluginId);
        if (System.IO.Directory.Exists(cfgDir)) System.IO.Directory.Delete(cfgDir, true);
        if (manifest["custom_nodes"] is not JsonArray nodes) return;
        foreach (var n in nodes.OfType<JsonObject>())
        {
            var nodeName = n["name"]?.GetValue<string>() ?? "";
            if (n["config_files"] is not JsonArray cfs) continue;
            foreach (var cf in cfs.OfType<JsonObject>())
            {
                var src = StripDotSlash(cf["source"]?.GetValue<string>());
                var tgt = StripDotSlash(cf["target"]?.GetValue<string>());
                if (!IsSafeRelPath(src) || !IsSafeRelPath(tgt)) continue;
                var txt = await _http.GetStringAsync($"{rawBase.TrimEnd('/')}/{src}", ct).ConfigureAwait(false);
                var dest = System.IO.Path.Combine(cfgDir, nodeName, tgt.Replace('/', System.IO.Path.DirectorySeparatorChar));
                System.IO.Directory.CreateDirectory(System.IO.Path.GetDirectoryName(dest)!);
                System.IO.File.WriteAllText(dest, txt, Encoding.UTF8);
            }
        }
    }

    private static string StripDotSlash(string? raw)
    {
        var s = (raw ?? "").Trim();
        while (s.StartsWith("./", StringComparison.Ordinal)) s = s[2..];
        return s;
    }

    private static bool IsSafeRelPath(string rel) =>
        !string.IsNullOrEmpty(rel)
        && !rel.StartsWith('/')
        && !rel.Contains('\\')
        && !rel.Split('/').Any(p => p is "" or "." or ".." or ".git");

    private async Task<(JsonObject Mappings, List<string> Created)> EnsurePluginFoldersAsync(JsonObject manifest, bool autoCreate, string? rootFolderId, CancellationToken ct)
    {
        var mappings = GetMappings();
        var folders = mappings["folders"] as JsonObject ?? new JsonObject();
        var missing = RequiredCategoriesForManifest(manifest).Where(c => !folders.ContainsKey(c)).ToList();
        if (missing.Count == 0) return (mappings, []);
        if (!autoCreate) throw new LocalProblemException("plugin_missing_folders", "Missing Drive folders: " + string.Join(", ", missing), 422);
        var rootId = !string.IsNullOrWhiteSpace(rootFolderId) ? rootFolderId.Trim() : DetectSharedRoot(folders);
        if (string.IsNullOrWhiteSpace(rootId)) throw new LocalProblemException("plugin_root_required", "Provide a shared Drive root folder ID.", 422);
        RequireInactive();
        foreach (var cat in missing)
        {
            var rel = cat is "logs" or "workflows" or "input" or "output" ? cat : $"models/{cat}";
            await Google.EnsureFolderPathAsync(rootId, rel, ct).ConfigureAwait(false);
            folders[cat] = new JsonObject { ["folder_id"] = rootId, ["relative"] = rel };
        }
        mappings["folders"] = folders;
        Store.PutNode("mappings.json", mappings);
        return (mappings, missing);
    }

    private async Task<JsonObject> SyncPluginAssetsAsync(JsonObject manifest, string rawBase, JsonObject mappings, CancellationToken ct)
    {
        int wfCount = 0;
        var folders = mappings["folders"] as JsonObject;
        var pid = manifest["id"]!.GetValue<string>();
        if (manifest["workflows"] is JsonArray wfs && folders?["workflows"] is JsonObject wfBind)
        {
            var wfRoot = await Google.ResolveFolderAsync(wfBind["folder_id"]!.GetValue<string>(), wfBind["relative"]?.GetValue<string>(), true, ct).ConfigureAwait(false);
            var subDir = await Google.EnsureFolderPathAsync(wfRoot["id"]!.GetValue<string>(), pid, ct).ConfigureAwait(false);
            foreach (var wf in wfs.OfType<JsonObject>())
            {
                var rel = StripDotSlash(wf["path"]?.GetValue<string>());
                if (!IsSafeRelPath(rel)) continue;
                var bytes = await _http.GetByteArrayAsync($"{rawBase.TrimEnd('/')}/{rel}", ct).ConfigureAwait(false);
                var fname = wf["filename"]?.GetValue<string>() ?? rel.Split('/').Last();
                await Google.UploadFileAsync(subDir["id"]!.GetValue<string>(), fname, bytes, "application/json", ct).ConfigureAwait(false);
                wfCount++;
            }
        }
        return new JsonObject { ["workflows_synced"] = wfCount, ["inputs_synced"] = 0 };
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
        var plugins = Store.GetObject("plugins.json").Select(kv => kv.Value as JsonObject)
            .Where(o => o is not null && o["enabled"]?.GetValue<bool>() == true).Cast<JsonObject>().ToList();
        var conflicts = DetectPluginConflicts(plugins);
        if (conflicts.Count > 0)
            throw new LocalProblemException("plugin_conflict", "Resolve enabled plugin conflicts before launching.", 409);

        var nodes = new JsonArray();
        var extraPip = new JsonArray();
        var reqNodes = (mappings["required_nodes"] as JsonArray)?.DeepClone() as JsonArray ?? new JsonArray();
        var settings = new JsonObject();
        var preload = new JsonObject();
        string? comfyCommit = null;

        foreach (var p in plugins)
        {
            var pid = p["id"]!.GetValue<string>();
            var m = p["manifest"] as JsonObject ?? new JsonObject();
            var rt = m["runtime"] as JsonObject;
            if (rt?["comfy_commit"]?.GetValue<string>() is { Length: 40 } cc) comfyCommit = cc;
            if (rt?["extra_pip"] is JsonArray ep) foreach (var x in ep) if (x is not null) extraPip.Add(x.DeepClone());
            if (rt?["required_nodes"] is JsonArray rn) foreach (var x in rn) if (x is not null) reqNodes.Add(x.DeepClone());
            if (rt?["comfy_settings"] is JsonObject cs) foreach (var kv in cs) if (!settings.ContainsKey(kv.Key)) settings[kv.Key] = kv.Value?.DeepClone();
            if (m["custom_nodes"] is JsonArray cn)
            {
                foreach (var n in cn.OfType<JsonObject>())
                {
                    var entry = (JsonObject)n.DeepClone();
                    var cfgList = new JsonArray();
                    var nName = n["name"]?.GetValue<string>() ?? "";
                    if (n["config_files"] is JsonArray cfs)
                    {
                        foreach (var cf in cfs.OfType<JsonObject>())
                        {
                            var tgt = cf["target"]?.GetValue<string>() ?? "";
                            var cached = System.IO.Path.Combine(Store.RootDir, "plugin-configs", pid, nName, tgt.Replace('/', System.IO.Path.DirectorySeparatorChar));
                            if (System.IO.File.Exists(cached))
                                cfgList.Add(new JsonObject { ["target"] = tgt, ["content"] = System.IO.File.ReadAllText(cached, Encoding.UTF8) });
                        }
                    }
                    entry["config_files"] = cfgList;
                    nodes.Add(entry);
                }
            }
        }
        return new JsonObject
        {
            ["custom_nodes"] = nodes,
            ["extra_pip"] = extraPip,
            ["required_nodes"] = reqNodes,
            ["comfy_commit"] = comfyCommit,
            ["comfy_settings"] = settings,
            ["preload_models"] = preload,
        };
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
            if (!string.IsNullOrWhiteSpace(fid) && !string.IsNullOrWhiteSpace(rel))
                counts[fid] = counts.GetValueOrDefault(fid) + 1;
        }
        if (counts.Count == 1) return counts.Keys.First();
        var top = counts.OrderByDescending(kv => kv.Value).FirstOrDefault();
        return top.Value >= 2 ? top.Key : null;
    }

    private static string? InferModelFilename(JsonObject m) =>
        m["filename"]?.GetValue<string>()
        ?? m["repo_file"]?.GetValue<string>()?.Split('/').LastOrDefault()
        ?? m["url"]?.GetValue<string>()?.Split('?')[0].Split('/').LastOrDefault();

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
                    arr.Add(new JsonObject { ["code"] = "unpinned_node", ["target"] = name, ["message"] = $"Custom node '{name}' does not pin a 40-char commit SHA." });
                }
            }
        }
        return arr;
    }

    private static JsonArray DetectPluginConflicts(List<JsonObject> plugins)
    {
        var arr = new JsonArray();
        var seen = new Dictionary<string, (string Pid, string Sig)>(StringComparer.OrdinalIgnoreCase);
        foreach (var p in plugins.Where(x => x["enabled"]?.GetValue<bool>() == true))
        {
            var pid = p["id"]?.GetValue<string>() ?? "";
            var m = p["manifest"] as JsonObject;
            if (m?["custom_nodes"] is not JsonArray nodes) continue;
            foreach (var n in nodes.OfType<JsonObject>())
            {
                var name = n["name"]?.GetValue<string>() ?? "";
                var sig = $"{n["repo"]?.GetValue<string>()}@{n["commit"]?.GetValue<string>()}@{n["ref"]?.GetValue<string>()}";
                if (seen.TryGetValue(name, out var prev) && prev.Sig != sig)
                    arr.Add(new JsonObject { ["code"] = "node_version_conflict", ["target"] = name, ["message"] = $"Custom node '{name}' conflicts between '{prev.Pid}' and '{pid}'." });
                else seen[name] = (pid, sig);
            }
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

    private JsonObject? LatestPluginJobJson() =>
        _pluginJobs.Values.OrderByDescending(j => j["at"]?.GetValue<double>() ?? 0).FirstOrDefault()?.DeepClone() as JsonObject;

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

    public void Dispose()
    {
        _shutdown.Cancel();
        foreach (var cts in _pluginCancels.Values) cts.Cancel();
        Colab.Dispose();
        Google.Dispose();
        _http.Dispose();
    }
}
