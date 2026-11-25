using System.Text.Json;
using Xi.XIcolab.Desktop.Localization;
using Xi.XIcolab.Desktop.Models;

static void AssertTrue(bool cond, string message)
{
    if (!cond) throw new Exception("Assertion failed: " + message);
}

Loc.Current.Language = AppLanguage.Zh;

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

// 2. Krea 2 preset & mapping validation
var krea = MappingsModel.CreateKrea2Preset("RootFolderId123456");
AssertTrue(RequestValidation.ValidateMappings(krea) is null, "Krea 2 preset must pass validation");
AssertTrue(krea.Folders.Count == 12, "Krea 2 preset has 12 categories");
AssertTrue(krea.Folders["loras"].Relative == "models/loras", "loras relative path");
AssertTrue(krea.Folders["diffusion_models"].Relative == "models/diffusion_models", "diffusion_models relative path");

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

Console.WriteLine("XIcolab Windows desktop model, multi-session, smart download, i18n and security guard tests PASSED.");
