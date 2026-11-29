package app.xicolab.studio

import app.xicolab.studio.model.Capabilities
import app.xicolab.studio.model.ControlEventItem
import app.xicolab.studio.model.ControlSnapshot
import app.xicolab.studio.model.DownloadLinkParser
import app.xicolab.studio.model.FolderBinding
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.MappingsConfig
import app.xicolab.studio.model.PluginInspectResult
import app.xicolab.studio.model.PreflightResult
import app.xicolab.studio.model.RequestValidators
import app.xicolab.studio.model.SessionPhase
import app.xicolab.studio.model.SessionState
import app.xicolab.studio.security.AppThemeMode
import app.xicolab.studio.security.ConnectionMode
import app.xicolab.studio.security.ServerConfigValidator
import app.xicolab.studio.ui.i18n.AppLanguage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlModelsTest {

    @Test
    fun `server origin validator accepts loopback, tailscale, private lan, and https only`() {
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://100.64.10.20:8765").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://127.0.0.1:9999/").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://localhost:8765").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://192.168.1.5:8765").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://10.0.0.8:8765").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://172.16.5.2:8765").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("https://control.example.com").isSuccess)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://203.0.113.10:8765").isFailure)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://100.128.0.1:8765").isFailure)
        assertTrue(ServerConfigValidator.normalizeAndValidateOrigin("http://control.example.com").isFailure)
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
    fun `standard preset populates 11 generic categories and passes validation`() {
        val preset = MappingsConfig.standardPreset("RootFolderId123456")
        assertNull(RequestValidators.validateMappingsForSave(preset))
        assertEquals(11, preset.folders.size)
        assertFalse("bundle" in preset.folders)
        assertNull(preset.bundleSha256)
        assertNull(preset.requirementsSha256)
        assertTrue(preset.requiredNodes.isEmpty())
        assertTrue(preset.requiredModels.isEmpty())
        assertEquals("models/loras", preset.folders["loras"]?.relative)
        assertEquals("models/diffusion_models", preset.folders["diffusion_models"]?.relative)
        val roundTrip = MappingsConfig.fromJson(preset.toJson())
        assertEquals(preset.folders.size, roundTrip.folders.size)
    }

    @Test
    fun `smart download link parser recognizes civitai, huggingface, and direct links`() {
        val c1 = DownloadLinkParser.inspect("https://civitai.com/models/12345/demo", en = false)
        assertTrue(c1.isValid && c1.source == "civitai" && c1.needsCivitaiKey)
        val c2 = DownloadLinkParser.inspect("https://civitai.com/models/12345?modelVersionId=67890", en = true)
        assertTrue(c2.isValid && c2.badgeText.contains("67890"))
        val c3 = DownloadLinkParser.inspect("https://civitai.com/api/download/models/99999", en = true)
        assertTrue(c3.isValid && c3.badgeText.contains("99999"))
        val c4 = DownloadLinkParser.inspect("77777", en = true)
        assertTrue(c4.isValid && c4.source == "civitai")
        val h1 = DownloadLinkParser.inspect("https://huggingface.co/black-forest-labs/FLUX.1/blob/main/ae.safetensors", en = true)
        assertTrue(h1.isValid && h1.source == "huggingface" && !h1.needsCivitaiKey)
        val d1 = DownloadLinkParser.inspect("https://cdn.example.com/weights/flux.safetensors", en = true)
        assertTrue(d1.isValid && d1.source == "direct")
        assertFalse(DownloadLinkParser.inspect("http://insecure.example.com/model.safetensors").isValid)
    }

    @Test
    fun `multi-session snapshot parses parallel gpu and cpu download instances`() {
        val raw = JSONObject(
            """
            {
              "session": {
                "id": "sess-1",
                "phase": "running",
                "detail": "ready",
                "mode": "comfyui",
                "gpu": "L4",
                "gpu_name": "NVIDIA L4",
                "progress": 100,
                "workbench_available": true,
                "workbench_url": "https://demo-node.trycloudflare.com",
                "tasks": {}
              },
              "sessions": [
                {
                  "id": "sess-1",
                  "phase": "running",
                  "detail": "ready",
                  "mode": "comfyui",
                  "gpu": "L4",
                  "gpu_name": "NVIDIA L4",
                  "progress": 100,
                  "workbench_available": true,
                  "workbench_url": "https://demo-node.trycloudflare.com",
                  "tasks": {}
                },
                {
                  "id": "sess-2",
                  "phase": "running",
                  "detail": "ready",
                  "mode": "download_only",
                  "gpu": "CPU",
                  "progress": 100,
                  "workbench_available": false,
                  "tasks": {
                    "t1": { "id": "t1", "state": "running", "bytes": 500, "total_bytes": 1000, "filename": "x.safetensors" }
                  }
                }
              ],
              "google": { "drive": "drive@example.test", "colab": "colab@example.test" },
              "usage": { "balance": 88.5, "units_per_hour": 1.96, "active_assignments": 2, "stale": false },
              "secrets_configured": { "civitai_key": true, "huggingface_token": false },
              "mappings": { "folders": { "logs": {"folder_id": "LogsFolder001"} } },
              "archive_pending": 3
            }
            """.trimIndent()
        )
        val snap = ControlSnapshot.fromJson(raw)
        assertEquals(2, snap.sessions.size)
        assertEquals(2, snap.activeCount)
        assertTrue(snap.hasAnyActiveSession)
        assertTrue(snap.sessions[1].isCpuDownloadOnly)
        assertFalse(snap.sessions[1].workbenchAvailable)
        assertEquals(0.5f, snap.sessions[1].tasks["t1"]?.progressFraction ?: 0f, 0.001f)
        assertTrue(snap.google.isFullyAuthorized)
    }

    @Test
    fun `bilingual labels, 503 auto-retry, and 94 percent tunnel wait behave cleanly`() {
        assertEquals(AppLanguage.EN, AppLanguage.fromWireKey("en"))
        assertEquals(AppLanguage.ZH, AppLanguage.fromWireKey("zh"))
        assertTrue(HumanLabels.detailLabel("retrying_allocation", en = false).contains("503"))
        assertTrue(HumanLabels.detailLabel("retrying_allocation", en = true).contains("503"))
        assertTrue(HumanLabels.friendlyError("colab_capacity", null, en = true).contains("unavailable"))
        assertTrue(HumanLabels.isSoftTunnelWait("Waiting for the public ComfyUI tunnel to accept authenticated requests."))
        val ev = ControlEventItem.fromJson(
            JSONObject("""{"at":"2026-11-26T15:30:00+00:00","event":"session_booting","detail":"waiting_public_tunnel","progress":94,"error":"Waiting for the public ComfyUI tunnel to accept authenticated requests."}""")
        )
        assertTrue(ev.isSoftNotice)
        assertNull(ev.friendlyError(false))
        assertTrue(ev.rawJson.contains("waiting_public_tunnel"))

        val pf = PreflightResult.fromJson(JSONObject("""{"id":"pf1","ok":true,"folders":{},"errors":{},"expires":2000.0}"""))
        assertTrue(pf.isValidAt(1900.0))
        assertFalse(pf.isValidAt(2001.0))
        assertEquals(AppThemeMode.AUTUMN_TECHO, AppThemeMode.fromWireKey("autumn_techo"))
        assertEquals(AppThemeMode.AUTUMN_TECHO, AppThemeMode.fromWireKey(null))
        assertEquals(AppThemeMode.OBSIDIAN_LUXE, AppThemeMode.fromWireKey("obsidian_luxe"))
        assertEquals(AppThemeMode.PEACH_SOUFFLE, AppThemeMode.fromWireKey("peach_souffle"))
        assertNotNull(RequestValidators.validateMappingsForSave(MappingsConfig(folders = mapOf("logs" to FolderBinding("Logs12345678"), "bundle" to FolderBinding("Bundle123456")))))
        val caps = Capabilities.fromJson(JSONObject("""{"gpu_choices":["CPU","T4","L4","G4","A100","H100"],"max_parallel_sessions":5,"hot_reload":true,"dev_mode":true,"local_direct_mode":true}"""))
        assertEquals(6, caps.gpuChoices.size)
        assertEquals(5, caps.maxParallelSessions)
        assertTrue(caps.hotReload && caps.devMode && caps.localDirectMode)
        assertEquals(ConnectionMode.LOCAL_DIRECT, ConnectionMode.fromWireKey("local_direct"))
        assertEquals(ConnectionMode.REMOTE, ConnectionMode.fromWireKey("unknown"))
        assertTrue(HumanLabels.friendlyError("oauth_not_configured", null, en = false).contains("OAuth"))
        assertTrue(HumanLabels.friendlyError("dev_mode_disabled", null, en = true).contains("Dev Mode"))
        val pending = SessionState.fromJson(JSONObject("""{"phase":"release_pending","gpu":"G4"}"""))
        assertFalse(pending.canStartNewSession)
    }

    @Test
    fun `parses plugin inspect preview, installed plugins, conflicts, and deploy job`() {
        val inspect = PluginInspectResult.fromJson(
            JSONObject(
                """
                {
                  "manifest": {
                    "schema_version": 1,
                    "id": "starter-pack",
                    "name": "Starter Pack",
                    "version": "1.0.0",
                    "description": "Demo",
                    "runtime": { "recommended_gpu": "L4" },
                    "workflows": [{ "path": "workflows/demo.json", "name": "Demo" }],
                    "custom_nodes": [{ "name": "ComfyUI-Demo", "repo": "https://github.com/example/demo" }]
                  },
                  "source_url": "https://github.com/example/starter-pack",
                  "missing_categories": ["vae"],
                  "shared_root_id": "RootFolder123",
                  "can_auto_create_folders": true,
                  "warnings": [{ "code": "unpinned_node", "message": "Unpinned node" }],
                  "conflicts": [],
                  "models": [
                    { "id": "m1", "name": "VAE", "target": "vae", "resolved_filename": "ae.safetensors", "required": true, "exists_on_drive": false }
                  ]
                }
                """.trimIndent()
            )
        )
        assertEquals("starter-pack", inspect.id)
        assertTrue(inspect.canAutoCreateFolders)
        assertFalse(inspect.needsManualRootId)
        assertEquals(1, inspect.warningMessages.size)
        assertEquals(1, inspect.models.size)

        val snap = ControlSnapshot.fromJson(
            JSONObject(
                """
                {
                  "session": { "phase": "idle" },
                  "sessions": [],
                  "google": {},
                  "usage": {},
                  "secrets_configured": {},
                  "mappings": { "folders": {} },
                  "plugins": [
                    { "id": "starter-pack", "name": "Starter Pack", "version": "1.0.0", "enabled": true, "custom_nodes_count": 1, "models_count": 1, "workflows_count": 1, "models": [{ "id": "m1" }] }
                  ],
                  "plugin_conflicts": [{ "code": "node_version_conflict", "target": "Demo", "message": "Mismatch" }],
                  "plugin_deploy": {
                    "id": "0123456789abcdef0123456789abcdef",
                    "plugin_id": "starter-pack",
                    "plugin_name": "Starter Pack",
                    "state": "downloading",
                    "workflows_synced": 1,
                    "total_models": 1,
                    "completed_models": 0,
                    "skipped_models": 0,
                    "failed_models": 0,
                    "items": [{ "id": "m1", "name": "VAE", "target": "vae", "state": "downloading", "bytes": 250, "total_bytes": 1000 }]
                  }
                }
                """.trimIndent()
            )
        )
        assertEquals(1, snap.plugins.size)
        assertEquals(listOf("m1"), snap.plugins.first().modelIds)
        assertEquals(1, snap.pluginConflicts.size)
        assertTrue(snap.pluginDeploy?.isActive == true)
        assertEquals(0.25f, snap.pluginDeploy?.items?.first()?.progressFraction ?: 0f, 0.001f)
    }
}
