package app.easycolab.studio

import app.easycolab.studio.model.Capabilities
import app.easycolab.studio.model.ControlEventItem
import app.easycolab.studio.model.ControlSnapshot
import app.easycolab.studio.model.FolderBinding
import app.easycolab.studio.model.HumanLabels
import app.easycolab.studio.model.MappingsConfig
import app.easycolab.studio.model.PreflightResult
import app.easycolab.studio.model.RequestValidators
import app.easycolab.studio.model.SessionPhase
import app.easycolab.studio.security.AppThemeMode
import app.easycolab.studio.security.ServerConfigValidator
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlModelsTest {

    @Test
    fun `server origin validator accepts tailscale default, loopback, and https only`() {
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://100.126.201.48:8765").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://127.0.0.1:9999/").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("https://control.example.com").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://192.168.1.5:8765").isFailure)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("https://user:pass@control.example.com").isFailure)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("https://control.example.com/v1").isFailure)
    }

    @Test
    fun `token validator enforces 32 to 128 url-safe chars`() {
        assertTrue(ServerConfigValidator.isValidToken("a".repeat(32)))
        assertTrue(ServerConfigValidator.isValidToken("Ab09_-".repeat(10)))
        assertFalse(ServerConfigValidator.isValidToken("short"))
        assertFalse(ServerConfigValidator.isValidToken("a".repeat(31) + " "))
        assertFalse(ServerConfigValidator.isValidToken("a".repeat(129)))
    }

    @Test
    fun `krea2 preset populates all 12 categories and passes validation`() {
        val preset = MappingsConfig.krea2Preset("RootFolderId123456")
        assertNull(RequestValidators.validateMappingsForSave(preset))
        assertEquals(12, preset.folders.size)
        assertEquals("models/loras", preset.folders["loras"]?.relative)
        assertEquals("models/diffusion_models", preset.folders["diffusion_models"]?.relative)
        assertTrue(preset.requiredNodes.contains("LoraLoaderModelOnly"))
        val serialized = preset.toJson()
        val roundTrip = MappingsConfig.fromJson(serialized)
        assertEquals(preset.folders.size, roundTrip.folders.size)
        assertEquals(preset.bundleSha256, roundTrip.bundleSha256)
        assertEquals(preset.requirementsSha256, roundTrip.requirementsSha256)
    }

    @Test
    fun `relative path and filename validators reject unsafe inputs`() {
        assertTrue(RequestValidators.isValidRelativePath(""))
        assertTrue(RequestValidators.isValidRelativePath("models/loras"))
        assertFalse(RequestValidators.isValidRelativePath("/absolute"))
        assertFalse(RequestValidators.isValidRelativePath("../escape"))
        assertFalse(RequestValidators.isValidRelativePath("models\\loras"))
        assertFalse(RequestValidators.isValidRelativePath("models/./loras"))

        assertTrue(RequestValidators.isValidModelFilename("krea2_lora.safetensors"))
        assertTrue(RequestValidators.isValidModelFilename("face_yolov8m.pt"))
        assertFalse(RequestValidators.isValidModelFilename("script.py"))
        assertFalse(RequestValidators.isValidModelFilename("../evil.safetensors"))
    }

    @Test
    fun `bundle mapping requires both sha256 digests`() {
        val bad = MappingsConfig(
            folders = mapOf(
                "logs" to FolderBinding("LogsFolder12345"),
                "bundle" to FolderBinding("BundleFolder123")
            )
        )
        assertNotNull(RequestValidators.validateMappingsForSave(bad))
    }

    @Test
    fun `state snapshot parses session, usage, google, secrets, and tasks`() {
        val raw = JSONObject(
            """
            {
              "session": {
                "id": "sess-1",
                "phase": "running",
                "detail": "ready",
                "gpu": "L4",
                "gpu_name": "NVIDIA L4",
                "progress": 100,
                "busy": true,
                "queue_running": 1,
                "queue_pending": 2,
                "idle_seconds": 45,
                "idle_minutes": 30,
                "max_runtime_minutes": 240,
                "flush": "confirmed",
                "release_confirmed": false,
                "workbench_available": true,
                "workbench_url": "https://demo-node.trycloudflare.com",
                "mounts": ["loras", "logs"],
                "tasks": {
                  "t1": {
                    "id": "t1",
                    "state": "running",
                    "bytes": 52428800,
                    "total_bytes": 104857600
                  }
                }
              },
              "google": {
                "drive": "drive@example.test",
                "colab": "colab@example.test"
              },
              "usage": {
                "balance": 88.5,
                "units_per_hour": 1.96,
                "active_assignments": 1,
                "source": "colab_account",
                "stale": false
              },
              "secrets_configured": {
                "civitai_key": true,
                "huggingface_token": false
              },
              "mappings": {
                "folders": {
                  "logs": {"folder_id": "LogsFolder001"}
                }
              },
              "archive_pending": 3,
              "server_time": "2026-11-25T01:00:00+00:00"
            }
            """.trimIndent()
        )
        val snap = ControlSnapshot.fromJson(raw)
        assertEquals(SessionPhase.RUNNING, snap.session.phase)
        assertEquals("NVIDIA L4", snap.session.displayGpuLabel)
        assertTrue(snap.session.hasRunningDownload)
        assertEquals(0.5f, snap.session.tasks["t1"]?.progressFraction ?: 0f, 0.001f)
        assertTrue(snap.google.isFullyAuthorized)
        assertEquals(88.5, snap.usage.balance ?: 0.0, 0.001)
        assertTrue(snap.secretsConfigured.civitaiKey)
        assertFalse(snap.secretsConfigured.huggingfaceToken)
        assertEquals(3, snap.archivePending)
    }

    @Test
    fun `pending gpu name falls back to user gpu label and release_pending blocks start`() {
        val raw = JSONObject(
            """
            {
              "phase": "release_pending",
              "gpu": "G4"
            }
            """.trimIndent()
        )
        val session = app.easycolab.studio.model.SessionState.fromJson(raw)
        assertEquals("G4（待确认）", session.displayGpuLabel)
        assertFalse(session.canStartNewSession)
    }

    @Test
    fun `model filename uses selected type or leaves the source name as default`() {
        assertEquals("自定义.safetensors", RequestValidators.completeModelFilename("自定义", "safetensors"))
        assertEquals("my.GGUF", RequestValidators.completeModelFilename("my.GGUF", "gguf"))
        assertEquals("my", RequestValidators.completeModelFilename("my", null))
        assertEquals("", RequestValidators.completeModelFilename(" ", "gguf"))
        assertTrue(RequestValidators.isValidDownloadName("图风 v2.safetensors"))
        assertFalse(RequestValidators.isValidDownloadName("../图风.gguf"))
    }

    @Test
    fun `preflight expiry and theme wire keys behave predictably`() {
        val pf = PreflightResult.fromJson(
            JSONObject(
                """
                {
                  "id": "11111111-1111-1111-1111-111111111111",
                  "ok": true,
                  "folders": {"logs": {"id": "Logs123456", "name": "logs", "writable": true}},
                  "errors": {},
                  "expires": 2000.0
                }
                """.trimIndent()
            )
        )
        assertTrue(pf.isValidAt(1900.0))
        assertEquals(100L, pf.remainingSeconds(1900.0))
        assertFalse(pf.isValidAt(2001.0))

        assertEquals(AppThemeMode.OBSIDIAN_LUXE, AppThemeMode.fromWireKey("obsidian_luxe"))
        assertEquals(AppThemeMode.PEACH_SOUFFLE, AppThemeMode.fromWireKey("peach_souffle"))
        assertEquals(AppThemeMode.OBSIDIAN_LUXE, AppThemeMode.fromWireKey("unknown"))

        val caps = Capabilities.fromJson(JSONObject("""{"gpu_choices":["T4","L4","G4","A100","H100"]}"""))
        assertEquals(5, caps.gpuChoices.size)
        assertTrue(caps.optionalPreflight)
    }

    @Test
    fun `friendly error translator handles 94 percent tunnel wait gently and keeps raw json`() {
        assertTrue(HumanLabels.isSoftTunnelWait("Waiting for the public ComfyUI tunnel to accept authenticated requests."))
        assertTrue(HumanLabels.detailLabel("waiting_public_tunnel").contains("安全通道"))
        assertTrue(HumanLabels.friendlyErrorZh("colab_capacity", "Colab declined").contains("抢手"))
        val ev = ControlEventItem.fromJson(
            JSONObject(
                """{"at":"2026-11-25T15:30:00+00:00","event":"session_booting","detail":"waiting_public_tunnel","progress":94,"error":"Waiting for the public ComfyUI tunnel to accept authenticated requests."}"""
            )
        )
        assertTrue(ev.isSoftNotice)
        assertNull(ev.friendlyError)
        assertTrue(ev.rawJson.contains("waiting_public_tunnel"))
    }
}
