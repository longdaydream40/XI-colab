using System.Net;
using System.Text.Json;
using Xi.XIcolab;
using Xi.XIcolab.Desktop.Localization;
using Xi.XIcolab.Desktop.Models;

static void AssertTrue(bool cond, string message)
{
    if (!cond) throw new Exception("Assertion failed: " + message);
}

static bool AcceptsOrigin(string url)
{
    try
    {
        using var _ = new XIcolabClient(new string('a', 40), new Uri(url));
        return true;
    }
    catch (ArgumentException)
    {
        return false;
    }
}

Loc.Current.Language = AppLanguage.Zh;

// 0. Server origin validator (HTTPS + loopback + Tailscale CGNAT + RFC1918 private LAN)
AssertTrue(XIcolabClient.IsAllowedPrivateHttpHost("127.0.0.1"), "Loopback IP allowed");
AssertTrue(XIcolabClient.IsAllowedPrivateHttpHost("localhost"), "Localhost allowed");
AssertTrue(XIcolabClient.IsAllowedPrivateHttpHost("::1"), "IPv6 loopback allowed");
AssertTrue(XIcolabClient.IsAllowedPrivateHttpHost("100.64.10.20"), "Tailscale CGNAT allowed");
AssertTrue(XIcolabClient.IsAllowedPrivateHttpHost("192.168.1.5"), "RFC1918 192.168 allowed");
AssertTrue(XIcolabClient.IsAllowedPrivateHttpHost("10.0.0.8"), "RFC1918 10/8 allowed");
AssertTrue(XIcolabClient.IsAllowedPrivateHttpHost("172.16.5.2"), "RFC1918 172.16/12 allowed");
AssertTrue(!XIcolabClient.IsAllowedPrivateHttpHost("203.0.113.10"), "Public IP rejected");
AssertTrue(!XIcolabClient.IsAllowedPrivateHttpHost("100.128.0.1"), "Out-of-range 100.128 rejected");
AssertTrue(!XIcolabClient.IsAllowedPrivateHttpHost("control.example.com"), "Public domain HTTP rejected");
AssertTrue(AcceptsOrigin("http://127.0.0.1:8765"), "Loopback origin accepted");
AssertTrue(AcceptsOrigin("http://localhost:8765"), "Localhost origin accepted");
AssertTrue(AcceptsOrigin("http://100.64.10.20:8765"), "Tailscale origin accepted");
AssertTrue(AcceptsOrigin("http://192.168.1.5:8765"), "Private LAN origin accepted");
AssertTrue(AcceptsOrigin("https://control.example.com"), "HTTPS origin accepted");
AssertTrue(!AcceptsOrigin("http://203.0.113.10:8765"), "Public IP HTTP origin rejected");
AssertTrue(!AcceptsOrigin("http://control.example.com"), "Public domain HTTP origin rejected");
AssertTrue(!AcceptsOrigin("https://user:pass@control.example.com"), "Userinfo origin rejected");

// 1. Workbench WebView2 BasicAuthenticationRequested guard
var wb = new Uri("https://demo-run.trycloudflare.com/");
AssertTrue(
    WorkbenchAuthGuard.ShouldRespond("https://demo-run.trycloudflare.com/queue", "Basic realm=\"XIcolab ComfyUI\"", wb),
    "Exact host and required realm should proceed");
AssertTrue(
    !WorkbenchAuthGuard.ShouldRespond("https://evil.trycloudflare.com/", "Basic realm=\"XIcolab ComfyUI\"", wb),
    "Wrong host must be rejected");
AssertTrue(
    !WorkbenchAuthGuard.ShouldRespond("http://demo-run.trycloudflare.com/", "Basic realm=\"XIcolab ComfyUI\"", wb),
    "Non-HTTPS scheme must be rejected");
AssertTrue(
    !WorkbenchAuthGuard.ShouldRespond("https://demo-run.trycloudflare.com/", "Basic realm=\"Other Realm\"", wb),
    "Wrong realm must be rejected");
AssertTrue(
    !WorkbenchAuthGuard.ShouldRespond("https://demo-run.trycloudflare.com:8443/queue", "Basic realm=\"XIcolab ComfyUI\"", wb),
    "Non-443 port must be rejected");
AssertTrue(
    WorkbenchAuthGuard.ShouldRespond("https://demo-run.trycloudflare.com:443/queue", "Basic realm=\"XIcolab ComfyUI\"", wb),
    "Explicit default HTTPS port 443 should proceed");
AssertTrue(
    !WorkbenchAuthGuard.ShouldRespond("https://demo-run.trycloudflare.com/queue", "Basic realm=\"XIcolab ComfyUI\"", new Uri("https://demo-run.trycloudflare.com:8443/")),
    "Non-443 workbench URI must be rejected");

// 1b. External browser URL allowlist guard
AssertTrue(ExternalUrlGuard.IsAllowed("https://accounts.google.com/o/oauth2/v2/auth?client_id=abc"), "Google OAuth URL allowed");
AssertTrue(ExternalUrlGuard.IsAllowed("https://demo-run.trycloudflare.com/"), "Cloudflare tunnel URL allowed");
AssertTrue(!ExternalUrlGuard.IsAllowed("http://accounts.google.com/o/oauth2/v2/auth"), "HTTP OAuth URL rejected");
AssertTrue(!ExternalUrlGuard.IsAllowed("https://accounts.google.com:8443/o/oauth2/v2/auth"), "Non-443 OAuth URL rejected");
AssertTrue(!ExternalUrlGuard.IsAllowed("https://accounts.google.com@evil.example.com/"), "Userinfo OAuth spoof rejected");
AssertTrue(!ExternalUrlGuard.IsAllowed("https://evil.example.com/"), "Arbitrary HTTPS host rejected");
AssertTrue(!ExternalUrlGuard.IsAllowed("https://sub.demo.trycloudflare.com/"), "Nested trycloudflare subdomain rejected");
AssertTrue(!ExternalUrlGuard.IsAllowed("file:///C:/Windows/System32/calc.exe"), "file:// URI rejected");
AssertTrue(!ExternalUrlGuard.IsAllowed("javascript:alert(1)"), "javascript: URI rejected");
AssertTrue(!ExternalUrlGuard.IsAllowed("calc.exe"), "Bare executable command rejected");

// 2. Standard ComfyUI preset & mapping validation
var preset = MappingsModel.CreateStandardPreset("RootFolderId123456");
AssertTrue(RequestValidation.ValidateMappings(preset) is null, "Standard preset must pass validation");
AssertTrue(preset.Folders.Count == 11, "Standard preset has 11 categories");
AssertTrue(!preset.Folders.ContainsKey("bundle"), "Standard preset does not include private bundle");
AssertTrue(preset.BundleSha256 is null && preset.RequirementsSha256 is null, "Standard preset has no hardcoded digests");
AssertTrue(preset.RequiredModels.Count == 0 && preset.RequiredNodes.Count == 0, "Standard preset has no private required models/nodes");
AssertTrue(preset.Folders["loras"].Relative == "models/loras", "loras relative path");
AssertTrue(preset.Folders["diffusion_models"].Relative == "models/diffusion_models", "diffusion_models relative path");

// 3. Path, filename, and SHA-256 validators
AssertTrue(RequestValidation.IsValidRelativePath("models/loras"), "Valid relative path");
AssertTrue(!RequestValidation.IsValidRelativePath("../secret"), "Parent escape rejected");
AssertTrue(!RequestValidation.IsValidRelativePath("/abs/path"), "Absolute path rejected");
AssertTrue(RequestValidation.IsValidModelFilename("my_lora.safetensors"), "Valid safetensors filename");
AssertTrue(!RequestValidation.IsValidModelFilename("payload.exe"), "Non-weight extension rejected");
AssertTrue(RequestValidation.CompleteModelFilename("custom v2", "safetensors") == "custom v2.safetensors", "Append selected suffix");
AssertTrue(RequestValidation.CompleteModelFilename("model.GGUF", "gguf") == "model.GGUF", "Do not append twice");
AssertTrue(RequestValidation.CompleteModelFilename("with space", "auto") == "with space", "Defer inference to source");
AssertTrue(RequestValidation.CompleteModelFilename("", "gguf") == "", "Use source filename when blank");
AssertTrue(!RequestValidation.IsValidDownloadName("../some.gguf"), "Reject paths");
AssertTrue(RequestValidation.IsValidHfRepo("owner/model-name"), "Valid HF repo");
AssertTrue(!RequestValidation.IsValidHfRepo("owner/.."), "Invalid HF repo");

// 4. Smart 1-paste download link parser
var c1 = DownloadLinkParser.Inspect("https://civitai.com/models/12345/demo-lora");
AssertTrue(c1.Source == "civitai" && c1.IsValid && c1.NeedsCivitaiKey, "Civitai model page parsed");
var c2 = DownloadLinkParser.Inspect("https://civitai.com/models/12345?modelVersionId=67890");
AssertTrue(c2.Source == "civitai" && c2.IsValid && c2.BadgeText.Contains("67890"), "Civitai version query parsed");
var c3 = DownloadLinkParser.Inspect("https://civitai.com/api/download/models/99999");
AssertTrue(c3.Source == "civitai" && c3.IsValid && c3.BadgeText.Contains("99999"), "Civitai download URL parsed");
var c4 = DownloadLinkParser.Inspect("88888");
AssertTrue(c4.Source == "civitai" && c4.IsValid, "Bare Civitai version ID parsed");
var h1 = DownloadLinkParser.Inspect("https://huggingface.co/black-forest-labs/FLUX.1/blob/main/ae.safetensors");
AssertTrue(h1.Source == "huggingface" && h1.IsValid && !h1.NeedsCivitaiKey, "HF blob URL parsed");
var d1 = DownloadLinkParser.Inspect("https://cdn.example.com/weights/flux.safetensors");
AssertTrue(d1.Source == "direct" && d1.IsValid, "Direct HTTPS URL parsed");
var bad = DownloadLinkParser.Inspect("http://insecure.example.com/x.safetensors");
AssertTrue(!bad.IsValid, "Non-HTTPS URL rejected");

// 5. Multi-session snapshot + CPU download mode parsing
using var doc = JsonDocument.Parse("""
{
  "session": {
    "id": "s1",
    "phase": "running",
    "detail": "ready",
    "mode": "comfyui",
    "gpu": "L4",
    "gpu_name": "NVIDIA L4",
    "progress": 100,
    "idle_minutes": 30,
    "max_runtime_minutes": 240,
    "workbench_available": true,
    "workbench_url": "https://s1.trycloudflare.com",
    "tasks": {}
  },
  "sessions": [
    {
      "id": "s1",
      "phase": "running",
      "detail": "ready",
      "mode": "comfyui",
      "gpu": "L4",
      "gpu_name": "NVIDIA L4",
      "progress": 100,
      "idle_minutes": 30,
      "max_runtime_minutes": 240,
      "workbench_available": true,
      "workbench_url": "https://s1.trycloudflare.com",
      "tasks": {}
    },
    {
      "id": "s2",
      "phase": "running",
      "detail": "ready",
      "mode": "download_only",
      "gpu": "CPU",
      "gpu_name": "CPU (Download Mode)",
      "progress": 100,
      "idle_minutes": 45,
      "max_runtime_minutes": 180,
      "workbench_available": false,
      "tasks": {
        "dl1": { "id": "dl1", "state": "running", "bytes": 500, "total_bytes": 1000, "filename": "demo.safetensors" }
      }
    }
  ],
  "google": { "drive": "d@example.test", "colab": "c@example.test" },
  "usage": { "balance": 99.5, "units_per_hour": 1.96, "active_assignments": 2, "source": "colab_account", "stale": false },
  "secrets_configured": { "civitai_key": true, "huggingface_token": false },
  "mappings": { "folders": { "logs": { "folder_id": "LogsFolder001" } } },
  "archive_pending": 2
}
""");
var snap = ControlSnapshotModel.FromJson(doc.RootElement);
AssertTrue(snap.Sessions.Count == 2, "Two parallel sessions parsed");
AssertTrue(snap.ActiveCount == 2 && snap.HasAnyActiveSession, "Active count is 2");
AssertTrue(snap.Sessions[1].IsCpuDownloadOnly && !snap.Sessions[1].WorkbenchAvailable, "CPU download mode parsed");
AssertTrue(snap.Sessions[1].HasRunningDownload, "Running download detected on CPU instance");
AssertTrue(Math.Abs(snap.Sessions[1].Tasks[0].ProgressPercent - 50.0) < 0.01, "Download progress percentage");
AssertTrue(snap.Google.IsFullyAuthorized, "Both Google accounts authorized");
AssertTrue(snap.ArchivePending == 2, "Archive pending parsed");

// 6. Bilingual switching + 503 retry + 94% soft tunnel wait
AssertTrue(PhaseHelpers.IsSoftTunnelWait("Waiting for the public ComfyUI tunnel to accept authenticated requests."), "Soft tunnel wait detected");
AssertTrue(PhaseHelpers.DetailZh("retrying_allocation").Contains("503"), "503 retry detail in Chinese");
Loc.Current.Language = AppLanguage.En;
AssertTrue(Loc.Current.NavWorkbench == "Canvas", "English localization works");
AssertTrue(PhaseHelpers.DetailText("retrying_allocation").Contains("503"), "503 retry detail in English");
AssertTrue(PhaseHelpers.FriendlyError("colab_capacity").Contains("unavailable"), "English error copy works");
using var evDoc = JsonDocument.Parse("""{"at":"2026-11-26T15:30:00+00:00","event":"session_booting","detail":"waiting_public_tunnel","progress":94,"error":"Waiting for the public ComfyUI tunnel to accept authenticated requests."}""");
var parsedEv = ControlEventModel.FromJson(evDoc.RootElement);
AssertTrue(parsedEv.IsSoftNotice && parsedEv.FriendlyError.Length == 0, "94% tunnel wait is not shown as red error");
AssertTrue(parsedEv.RawJson.Contains("waiting_public_tunnel"), "Raw JSON preserved for click-to-inspect");
Loc.Current.Language = AppLanguage.Zh;

// 7. Plugin protocol models & snapshot parsing
using var inspectDoc = JsonDocument.Parse("""
{
  "manifest": {
    "schema_version": 1,
    "id": "starter-pack",
    "name": "Starter Pack",
    "version": "1.2.0",
    "description": "Demo plugin",
    "runtime": { "recommended_gpu": "L4" },
    "workflows": [{ "path": "workflows/demo.json", "name": "Demo Flow" }],
    "custom_nodes": [{ "name": "ComfyUI-Demo", "repo": "https://github.com/example/demo" }]
  },
  "source_url": "https://github.com/example/starter-pack",
  "missing_categories": ["vae"],
  "shared_root_id": "RootFolder123",
  "can_auto_create_folders": true,
  "warnings": [{ "code": "unpinned_node", "message": "Node unpinned" }],
  "conflicts": [],
  "models": [
    { "id": "m1", "name": "Demo VAE", "target": "vae", "resolved_filename": "ae.safetensors", "required": true, "exists_on_drive": false }
  ]
}
""");
var inspect = PluginInspectModel.FromJson(inspectDoc.RootElement);
AssertTrue(inspect.Id == "starter-pack" && inspect.Models.Count == 1, "Plugin inspect parsed");
AssertTrue(inspect.CanAutoCreateFolders && !inspect.NeedsManualRootId, "Shared root auto-folder flag");
AssertTrue(inspect.WarningsBanner.Contains("Node unpinned"), "Unpinned node security warning rendered");

using var pluginStateDoc = JsonDocument.Parse("""
{
  "session": { "phase": "idle" },
  "sessions": [],
  "google": {},
  "usage": {},
  "secrets_configured": {},
  "mappings": { "folders": {} },
  "plugins": [
    {
      "id": "starter-pack",
      "name": "Starter Pack",
      "version": "1.2.0",
      "enabled": true,
      "recommended_gpu": "L4",
      "custom_nodes_count": 1,
      "models_count": 2,
      "workflows_count": 1,
      "unpinned_nodes_count": 1,
      "models": [{ "id": "m1" }, { "id": "m2" }]
    }
  ],
  "plugin_conflicts": [{ "code": "node_version_conflict", "target": "Demo", "message": "Conflict detected" }],
  "plugin_deploy": {
    "id": "0123456789abcdef0123456789abcdef",
    "plugin_id": "starter-pack",
    "plugin_name": "Starter Pack",
    "state": "downloading",
    "detail": "downloading_models",
    "workflows_synced": 1,
    "total_models": 2,
    "completed_models": 1,
    "skipped_models": 0,
    "failed_models": 0,
    "items": [
      { "id": "m1", "name": "Demo VAE", "target": "vae", "filename": "ae.safetensors", "state": "downloading", "bytes": 250, "total_bytes": 1000 }
    ]
  }
}
""");
var pSnap = ControlSnapshotModel.FromJson(pluginStateDoc.RootElement) ?? throw new Exception("Snapshot parsed null");
AssertTrue(pSnap.Plugins is not null && pSnap.Plugins.Count == 1 && pSnap.Plugins[0].Id == "starter-pack" && pSnap.Plugins[0].ModelIds.Count == 2, "Snapshot plugins parsed");
AssertTrue(pSnap.PluginConflicts is not null && pSnap.PluginConflicts.Count == 1, "Snapshot plugin conflicts parsed");
AssertTrue(pSnap.PluginDeploy is not null && pSnap.PluginDeploy.IsActive, "Active plugin deploy job parsed");
AssertTrue(Math.Abs(pSnap.PluginDeploy!.Items[0].ProgressPercent - 25.0) < 0.01, "Plugin item progress parsed");
AssertTrue(PhaseHelpers.FriendlyError("plugin_conflict").Contains("冲突"), "Plugin conflict friendly error");

// 8. Plan B hot-reload & Local Direct Mode capabilities
using var capDoc = JsonDocument.Parse("""{"gpu_choices":["CPU","L4"],"max_parallel_sessions":5,"hot_reload":true,"dev_mode":true,"local_direct_mode":true}""");
var caps = CapabilitiesModel.FromJson(capDoc.RootElement);
AssertTrue(caps.HotReload && caps.DevMode && caps.LocalDirectMode, "HotReload/DevMode/LocalDirectMode capabilities parsed");
AssertTrue(PhaseHelpers.FriendlyError("oauth_not_configured").Contains("OAuth"), "OAuth missing friendly error");
AssertTrue(PhaseHelpers.FriendlyError("dev_mode_disabled").Contains("dev-mode"), "Dev mode disabled friendly error");

// 9. Plugin protocol security & parity validators
AssertTrue(CapabilitiesModel.DefaultModels.Count == 29 && !CapabilitiesModel.DefaultModels.Contains("diffusers"), "DefaultModels matches 29 schema.py categories");
AssertTrue(PluginValidation.IsValidPluginId("starter-pack") && PluginValidation.IsValidPluginId("a_1"), "Valid plugin IDs accepted");
AssertTrue(!PluginValidation.IsValidPluginId("../evil") && !PluginValidation.IsValidPluginId("BadUpper") && !PluginValidation.IsValidPluginId("a"), "Invalid plugin IDs rejected");
AssertTrue(PluginValidation.IsValidNodeName("ComfyUI-Demo") && PluginValidation.IsValidNodeName("my.node_1"), "Valid node names accepted");
AssertTrue(!PluginValidation.IsValidNodeName("../escape") && !PluginValidation.IsValidNodeName(".hidden") && !PluginValidation.IsValidNodeName("a/b"), "Invalid node names rejected");

AssertTrue(PluginValidation.IsSafeRelativePath("./configs/settings.json", out var cleanCfg, PluginValidation.AllowedConfigExts) && cleanCfg == "configs/settings.json", "Safe config relpath normalized");
AssertTrue(PluginValidation.IsSafeRelativePath("node.yaml", out _, PluginValidation.AllowedConfigExts), "YAML config allowed");
AssertTrue(!PluginValidation.IsSafeRelativePath("../secret.json", out _, PluginValidation.AllowedConfigExts), "Config traversal rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath("/abs/config.json", out _, PluginValidation.AllowedConfigExts), "Absolute config path rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath("payload.py", out _, PluginValidation.AllowedConfigExts), "Disallowed config extension rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath(".git/config.json", out _, PluginValidation.AllowedConfigExts), ".git segment rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath(@"sub\file.json", out _, PluginValidation.AllowedConfigExts), "Backslash path rejected");

AssertTrue(PluginValidation.IsSafePipSpec("torchvision>=0.17.0") && PluginValidation.IsSafePipSpec("numpy==1.26.4") && PluginValidation.IsSafePipSpec("pkg[extra]"), "Safe pip specs accepted");
AssertTrue(!PluginValidation.IsSafePipSpec("--index-url https://evil.example"), "Leading -- pip flag rejected");
AssertTrue(!PluginValidation.IsSafePipSpec("pkg --extra-index-url https://evil.example"), "Inline -- pip flag rejected");
AssertTrue(!PluginValidation.IsSafePipSpec("pkg -e ."), "Inline - flag rejected");
AssertTrue(!PluginValidation.IsSafePipSpec("pkg; rm -rf /"), "Shell semicolon rejected in pip spec");
AssertTrue(!PluginValidation.IsSafePipSpec("pkg @ https://evil.example/a.whl"), "Direct URL @ pip spec rejected");
AssertTrue(!PluginValidation.IsSafePipSpec("pkg|id") && !PluginValidation.IsSafePipSpec("pkg`id`") && !PluginValidation.IsSafePipSpec("pkg$HOME"), "Shell metachars rejected in pip spec");

AssertTrue(PluginValidation.IsPublicHttpsUrl("https://github.com/org/repo", out _, rejectQuery: true), "Public GitHub HTTPS repo allowed");
AssertTrue(PluginValidation.IsPublicHttpsUrl("https://raw.githubusercontent.com/org/repo/main/xicolab-plugin.json", out _), "Public raw GitHub manifest allowed");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("http://github.com/org/repo", out _), "HTTP plugin URL rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://localhost/xicolab-plugin.json", out _), "localhost rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://nas.local/xicolab-plugin.json", out _), "*.local rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://svc.internal/xicolab-plugin.json", out _), "*.internal rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://127.0.0.1/xicolab-plugin.json", out _), "Loopback IPv4 rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://10.0.0.1/xicolab-plugin.json", out _), "RFC1918 10/8 rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://169.254.169.254/latest/meta-data", out _), "Link-local metadata IP rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://172.16.0.5/xicolab-plugin.json", out _), "RFC1918 172.16/12 rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://192.168.1.1/xicolab-plugin.json", out _), "RFC1918 192.168/16 rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://100.64.0.1/xicolab-plugin.json", out _), "CGNAT 100.64/10 rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://[::1]/xicolab-plugin.json", out _), "IPv6 loopback rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://[fe80::1]/xicolab-plugin.json", out _), "IPv6 link-local rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://[fc00::1]/xicolab-plugin.json", out _), "IPv6 ULA rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://[::ffff:127.0.0.1]/xicolab-plugin.json", out _), "IPv4-mapped IPv6 loopback rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://github.com:8443/org/repo", out _), "Non-443 plugin URL rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://user:pass@github.com/org/repo", out _), "Userinfo plugin URL rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://github.com/org/repo?ref=main", out _, rejectQuery: true), "Query rejected on custom node repo");

AssertTrue(PluginValidation.DefaultRelativeForCategory("ultralytics_bbox") == "models/ultralytics/bbox", "ultralytics_bbox relative path");
AssertTrue(PluginValidation.DefaultRelativeForCategory("ultralytics_segm") == "models/ultralytics/segm", "ultralytics_segm relative path");
AssertTrue(PluginValidation.DefaultRelativeForCategory("loras") == "models/loras", "Standard model relative path");
AssertTrue(PluginValidation.DefaultRelativeForCategory("input") == "input", "Data category relative path");

// 10. SSRF IPv6 special ranges, octal/integer/hex IPv4 bypasses, Windows reserved names & trailing dots
AssertTrue(!PluginValidation.IsPublicIpAddress(IPAddress.Parse("2002:7f00:0001::")), "IPv6 6to4 (2002::/16) rejected");
AssertTrue(!PluginValidation.IsPublicIpAddress(IPAddress.Parse("2001:0000::1")), "IPv6 Teredo (2001:0000::/32) rejected");
AssertTrue(!PluginValidation.IsPublicIpAddress(IPAddress.Parse("2001:2::1")), "IPv6 benchmarking (2001:2::/48) rejected");
AssertTrue(!PluginValidation.IsPublicIpAddress(IPAddress.Parse("2001:10::1")), "IPv6 ORCHID (2001:10::/28) rejected");
AssertTrue(!PluginValidation.IsPublicIpAddress(IPAddress.Parse("2001:20::1")), "IPv6 ORCHIDv2 (2001:20::/28) rejected");
AssertTrue(PluginValidation.IsPublicIpAddress(IPAddress.Parse("2606:4700:4700::1111")), "Public global unicast IPv6 accepted");

AssertTrue(!PluginValidation.IsPublicHost("012.0.0.1"), "Octal IPv4 012.0.0.1 rejected");
AssertTrue(!PluginValidation.IsPublicHost("010.0.0.1"), "Octal IPv4 010.0.0.1 rejected");
AssertTrue(!PluginValidation.IsPublicHost("08.0.0.1"), "Leading-zero IPv4 08.0.0.1 rejected");
AssertTrue(!PluginValidation.IsPublicHost("0x7f000001"), "Hex integer IPv4 rejected");
AssertTrue(!PluginValidation.IsPublicHost("2130706433"), "Decimal integer IPv4 rejected");
AssertTrue(!PluginValidation.IsPublicHost("127.1"), "Short dotted-numeric IPv4 rejected");
AssertTrue(!PluginValidation.IsPublicHttpsUrl("https://010.0.0.1/xicolab-plugin.json", out _), "Octal IPv4 HTTPS URL rejected");
AssertTrue(PluginValidation.IsPublicHost("8.8.8.8") && PluginValidation.IsPublicHost("github.com"), "Canonical public IPv4 and domain accepted");

AssertTrue(!PluginValidation.IsValidPluginId("nul") && !PluginValidation.IsValidPluginId("con") && !PluginValidation.IsValidPluginId("com1"), "Windows reserved plugin IDs rejected");
AssertTrue(!PluginValidation.IsValidNodeName("NUL") && !PluginValidation.IsValidNodeName("CON.json") && !PluginValidation.IsValidNodeName("com1") && !PluginValidation.IsValidNodeName("LPT9.txt"), "Windows reserved node names rejected");
AssertTrue(!PluginValidation.IsValidNodeName("foo.") && !PluginValidation.IsValidNodeName("foo "), "Trailing-dot and trailing-space node names rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath("NUL", out _), "Reserved NUL relative path rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath("CON.json", out _, PluginValidation.AllowedConfigExts), "Reserved CON.json relative path rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath("com1", out _), "Reserved com1 relative path rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath("sub/aux.txt", out _, PluginValidation.AllowedConfigExts), "Reserved sub/aux.txt relative path rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath("foo.", out _), "Trailing-dot relative path rejected");
AssertTrue(!PluginValidation.IsSafeRelativePath("a./b.json", out _, PluginValidation.AllowedConfigExts), "Trailing-dot parent segment rejected");

// 11. FriendlyError Google OAuth & Drive error code coverage (ZH + EN)
AssertTrue(
    PhaseHelpers.FriendlyError("google_grant_rejected", "Google rejected the drive grant; authorize again.", enOverride: false).Contains("重新授权"),
    "google_grant_rejected ZH message should direct user to re-authorize");
AssertTrue(
    PhaseHelpers.FriendlyError("google_grant_rejected", "Google rejected the drive grant; authorize again.", enOverride: true).Contains("Re-authorize"),
    "google_grant_rejected EN message should direct user to re-authorize");
AssertTrue(
    PhaseHelpers.FriendlyError("google_sign_in_required", "Complete drive authorization.", enOverride: false).Contains("重新授权"),
    "google_sign_in_required ZH message should direct user to re-authorize");
AssertTrue(
    PhaseHelpers.FriendlyError("google_unavailable", "unavailable", enOverride: false).Contains("Google"),
    "google_unavailable ZH message should mention Google");
AssertTrue(
    PhaseHelpers.FriendlyError("drive_denied", "denied", enOverride: false).Contains("无权访问"),
    "drive_denied ZH message should explain permission issue");
AssertTrue(
    PhaseHelpers.FriendlyError("oauth_invalid_callback", "invalid", enOverride: false).Contains("回调地址"),
    "oauth_invalid_callback ZH message should guide user to paste callback URL");
AssertTrue(
    !string.IsNullOrWhiteSpace(Loc.Current.PasteCallbackLabel) && !string.IsNullOrWhiteSpace(Loc.Current.SubmitCallback),
    "Manual Drive callback localization strings should be populated");

Console.WriteLine("XIcolab Windows desktop model, multi-session, smart download, plugin protocol, dual-mode, i18n and security guard tests PASSED.");
