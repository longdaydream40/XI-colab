using System.Text.Json;
using Xi.EasyColab.Desktop.Models;

static void AssertTrue(bool cond, string message)
{
    if (!cond) throw new Exception("Assertion failed: " + message);
}

// 1. Workbench WebView2 BasicAuthenticationRequested guard
var wb = new Uri("https://demo-run.trycloudflare.com/");
AssertTrue(
    WorkbenchAuthGuard.ShouldRespond("https://demo-run.trycloudflare.com/queue", "Basic realm=\"EasyColab ComfyUI\"", wb),
    "Exact host and required realm should proceed");
AssertTrue(
    !WorkbenchAuthGuard.ShouldRespond("https://evil.trycloudflare.com/", "Basic realm=\"EasyColab ComfyUI\"", wb),
    "Wrong host must be rejected");
AssertTrue(
    !WorkbenchAuthGuard.ShouldRespond("http://demo-run.trycloudflare.com/", "Basic realm=\"EasyColab ComfyUI\"", wb),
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
AssertTrue(RequestValidation.CompleteModelFilename("自定义 v2", "safetensors") == "自定义 v2.safetensors", "Append selected suffix");
AssertTrue(RequestValidation.CompleteModelFilename("已有.GGUF", "gguf") == "已有.GGUF", "Do not append twice");
AssertTrue(RequestValidation.CompleteModelFilename("with space", "自动") == "with space", "Defer inference to source");
AssertTrue(RequestValidation.CompleteModelFilename("", "gguf") == "", "Use source filename when blank");
AssertTrue(!RequestValidation.IsValidDownloadName("../some.gguf"), "Reject paths");
AssertTrue(RequestValidation.IsValidHfRepo("owner/model-name"), "Valid HF repo");
AssertTrue(!RequestValidation.IsValidHfRepo("owner/.."), "Invalid HF repo");

// 4. Snapshot JSON parsing & release_pending/pending GPU rules
using var doc = JsonDocument.Parse("""
{
  "session": {
    "id": "s1",
    "phase": "release_pending",
    "detail": "release_unconfirmed",
    "gpu": "G4",
    "progress": 100,
    "idle_minutes": 30,
    "max_runtime_minutes": 240,
    "flush": "unconfirmed",
    "release_confirmed": false,
    "workbench_available": false,
    "tasks": {
      "dl1": { "id": "dl1", "state": "running", "bytes": 500, "total_bytes": 1000 }
    }
  },
  "google": { "drive": "d@example.test", "colab": "c@example.test" },
  "usage": { "balance": 99.5, "units_per_hour": 1.96, "active_assignments": 1, "source": "colab_account", "stale": false },
  "secrets_configured": { "civitai_key": true, "huggingface_token": false },
  "mappings": { "folders": { "logs": { "folder_id": "LogsFolder001" } } },
  "archive_pending": 2
}
""");
var snap = ControlSnapshotModel.FromJson(doc.RootElement);
AssertTrue(snap.Session.Phase == SessionPhase.ReleasePending, "Phase parsed as ReleasePending");
AssertTrue(snap.Session.DisplayGpuLabel == "G4（待确认）", "Pending GPU fallback label");
AssertTrue(!snap.Session.CanStartNewSession, "Start disabled while release_pending");
AssertTrue(snap.Session.HasRunningDownload, "Running download detected");
AssertTrue(Math.Abs(snap.Session.Tasks[0].ProgressPercent - 50.0) < 0.01, "Download progress percentage");
AssertTrue(snap.Google.IsFullyAuthorized, "Both Google accounts authorized");
AssertTrue(snap.ArchivePending == 2, "Archive pending parsed");

// 5. Gentle cute Chinese error & 94% soft tunnel wait & raw English event JSON
AssertTrue(PhaseHelpers.IsSoftTunnelWait("Waiting for the public ComfyUI tunnel to accept authenticated requests."), "Soft tunnel wait detected");
AssertTrue(PhaseHelpers.DetailZh("waiting_public_tunnel").Contains("安全通道"), "94% detail is gentle Chinese");
AssertTrue(PhaseHelpers.FriendlyErrorZh("colab_capacity", "Colab declined").Contains("抢手"), "Gentle Chinese error mapping");
using var evDoc = JsonDocument.Parse("""{"at":"2026-11-25T15:30:00+00:00","event":"session_booting","detail":"waiting_public_tunnel","progress":94,"error":"Waiting for the public ComfyUI tunnel to accept authenticated requests."}""");
var parsedEv = ControlEventModel.FromJson(evDoc.RootElement);
AssertTrue(parsedEv.IsSoftNotice && parsedEv.FriendlyError.Length == 0, "94% tunnel wait is not shown as red error");
AssertTrue(parsedEv.RawJson.Contains("waiting_public_tunnel"), "Raw English JSON preserved for click-to-inspect");

Console.WriteLine("XIcolab Windows desktop model, download names and security guard tests PASSED.");
