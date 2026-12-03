package app.xicolab.studio

import app.xicolab.studio.local.LocalColabClient
import app.xicolab.studio.local.LocalControllerEngine
import app.xicolab.studio.local.LocalGoogleAndDrive
import app.xicolab.studio.local.LocalHttpServer
import app.xicolab.studio.local.LocalProblemException
import app.xicolab.studio.local.optStr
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
import app.xicolab.studio.model.WorkbenchSessionInfo
import app.xicolab.studio.security.AppThemeMode
import app.xicolab.studio.security.ConnectionMode
import app.xicolab.studio.security.ServerConfigValidator
import app.xicolab.studio.ui.i18n.AppLanguage
import app.xicolab.studio.viewmodel.ComfyUiState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.URI
import java.nio.charset.StandardCharsets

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

    @Test
    fun `ComfyUiState and WorkbenchSessionInfo redact secrets in toString`() {
        val secretTok = "super_secret_local_token_0123456789abcdef"
        val secretPass = "super_secret_workbench_pw_987654321"
        val wb = WorkbenchSessionInfo(URI.create("https://demo.trycloudflare.com"), "xicolab", secretPass)
        val ui = ComfyUiState(localToken = secretTok, workbench = wb)
        assertFalse(wb.toString().contains(secretPass))
        assertTrue(wb.toString().contains("[REDACTED]"))
        assertFalse(ui.toString().contains(secretTok))
        assertFalse(ui.toString().contains(secretPass))
        assertTrue(ui.toString().contains("[REDACTED]"))
    }

    @Test
    fun `LocalColabClient verifies Sec-WebSocket-Accept, fragmented frames, proxy URL, and path encoding`() {
        // RFC 6455 section 1.3 test vector
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", LocalColabClient.computeWsAccept("dGhlIHNhbXBsZSBub25jZQ=="))
        val validResp = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n\r\n"
        assertTrue(LocalColabClient.verifyWebSocketHandshake(validResp, "dGhlIHNhbXBsZSBub25jZQ=="))
        val multiConnResp = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: WebSocket\r\nConnection: keep-alive, upgrade\r\nSec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n\r\n"
        assertTrue(LocalColabClient.verifyWebSocketHandshake(multiConnResp, "dGhlIHNhbXBsZSBub25jZQ=="))
        val missingUpgrade = "HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n\r\n"
        assertFalse(LocalColabClient.verifyWebSocketHandshake(missingUpgrade, "dGhlIHNhbXBsZSBub25jZQ=="))
        val wrongUpgrade = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: h2c\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n\r\n"
        assertFalse(LocalColabClient.verifyWebSocketHandshake(wrongUpgrade, "dGhlIHNhbXBsZSBub25jZQ=="))
        val missingConnection = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nSec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n\r\n"
        assertFalse(LocalColabClient.verifyWebSocketHandshake(missingConnection, "dGhlIHNhbXBsZSBub25jZQ=="))
        val badAccept = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: wrong==\r\n\r\n"
        assertFalse(LocalColabClient.verifyWebSocketHandshake(badAccept, "dGhlIHNhbXBsZSBub25jZQ=="))
        assertFalse(LocalColabClient.verifyWebSocketHandshake("HTTP/1.1 200 OK\r\n\r\n", "dGhlIHNhbXBsZSBub25jZQ=="))

        // Fragmented WS text message: "Hel" (FIN=0, op=1) + Ping (FIN=1, op=9) + "lo!" (FIN=1, op=0)
        val wire = ByteArrayOutputStream().apply {
            write(0x01); write(3); write("Hel".toByteArray(StandardCharsets.UTF_8))
            write(0x89); write(2); write("pi".toByteArray(StandardCharsets.UTF_8))
            write(0x80); write(3); write("lo!".toByteArray(StandardCharsets.UTF_8))
        }.toByteArray()
        val pongOut = ByteArrayOutputStream()
        val frame = LocalColabClient.readWsFrame(ByteArrayInputStream(wire), pongOut)
        assertNotNull(frame)
        assertEquals(0x1, frame!!.first)
        assertEquals("Hello!", String(frame.second, StandardCharsets.UTF_8))
        assertTrue(pongOut.size() > 0) // Pong was written in response to interleaved Ping

        // RFC 6455 §5.5: control frames MUST have payload length <= 125
        val oversizedPing = ByteArrayOutputStream().apply {
            write(0x89)
            write(126)
            write(0); write(126)
            write(ByteArray(126))
        }.toByteArray()
        assertNull(LocalColabClient.readWsFrame(ByteArrayInputStream(oversizedPing)))

        // parseAssignmentObject rejects userInfo, query, fragment, and untrusted hosts
        val validObj = JSONObject("""{"endpoint":"m-s-1","runtimeProxyInfo":{"url":"https://8080-abc-123.us-east1.prod.r.colab.dev","token":"tok"}}""")
        assertEquals("m-s-1", LocalColabClient.parseAssignmentObject(validObj)?.endpoint)
        for (badUrl in listOf(
            "https://user:pass@8080-abc-123.us-east1.prod.r.colab.dev",
            "https://8080-abc-123.us-east1.prod.r.colab.dev?x=1",
            "https://8080-abc-123.us-east1.prod.r.colab.dev#frag",
            "http://8080-abc-123.us-east1.prod.r.colab.dev",
            "https://evil.example.com"
        )) {
            val bad = JSONObject().put("endpoint", "ep").put("runtimeProxyInfo", JSONObject().put("url", badUrl).put("token", "t"))
            try {
                LocalColabClient.parseAssignmentObject(bad)
                fail("Expected rejection for $badUrl")
            } catch (ex: LocalProblemException) {
                assertEquals("colab_proxy", ex.code)
            }
        }
        assertEquals("my%20file%2B1.py", LocalColabClient.encPathSegment("my file+1.py"))
    }

    @Test
    fun `LocalControllerEngine enforces 29 model categories, plugin validators, SSRF guards, and download normalization`() {
        assertEquals(29, LocalControllerEngine.ALL_MODEL_CATEGORIES.size)
        assertFalse("diffusers" in LocalControllerEngine.ALL_MODEL_CATEGORIES)
        assertTrue(listOf("classifiers", "sam", "sams", "pulid", "animatediff_models", "latent_upscale_models").all { it in LocalControllerEngine.ALL_MODEL_CATEGORIES })
        assertEquals("models/ultralytics/bbox", LocalControllerEngine.defaultRelativeForCategory("ultralytics_bbox"))
        assertEquals("models/ultralytics/segm", LocalControllerEngine.defaultRelativeForCategory("ultralytics_segm"))

        // Safe pip spec validation
        assertTrue(LocalControllerEngine.isSafePipSpec("insightface>=0.7.3"))
        assertFalse(LocalControllerEngine.isSafePipSpec("--extra-index-url https://evil.test"))
        assertFalse(LocalControllerEngine.isSafePipSpec("pkg; rm -rf /"))
        assertFalse(LocalControllerEngine.isSafePipSpec("pkg @ https://evil.test/x.whl"))

        // Valid manifest passes
        val good = JSONObject(
            """
            {
              "schema_version": 1,
              "id": "demo-pack_1",
              "name": "Demo Pack",
              "version": "1.0.0",
              "custom_nodes": [
                {
                  "name": "ComfyUI-Demo",
                  "repo": "https://github.com/example/ComfyUI-Demo",
                  "pip": ["numpy>=1.24"],
                  "config_files": [{"source": "cfg/settings.json", "target": "settings.json"}]
                }
              ],
              "models": [{"id": "m1", "target": "pulid", "url": "https://huggingface.co/org/repo/resolve/main/model.safetensors"}]
            }
            """.trimIndent()
        )
        LocalControllerEngine.validatePluginManifest(good)

        // Path traversal pluginId rejected
        val badId = JSONObject(good.toString()).put("id", "../escape")
        try {
            LocalControllerEngine.validatePluginManifest(badId)
            fail("Expected invalid pluginId to fail")
        } catch (ex: LocalProblemException) {
            assertEquals(422, ex.status)
        }

        // Disallowed config extension rejected
        val badExt = JSONObject(good.toString())
        badExt.getJSONArray("custom_nodes").getJSONObject(0).put("config_files", JSONArray().put(JSONObject().put("source", "hack.py").put("target", "hack.py")))
        try {
            LocalControllerEngine.validatePluginManifest(badExt)
            fail("Expected .py config extension to fail")
        } catch (ex: LocalProblemException) {
            assertEquals(422, ex.status)
        }

        // SSRF private/local, octal IPv4, and non-global IPv6 hosts rejected
        for (ssrfUrl in listOf(
            "https://127.0.0.1/org/repo",
            "https://169.254.169.254/latest/meta-data",
            "https://localhost/org/repo",
            "https://service.internal/org/repo",
            "https://10.0.0.5/org/repo",
            "https://192.168.1.1/org/repo",
            "https://012.0.0.1/org/repo",
            "https://0177.0.0.1/org/repo",
            "https://10.00.0.1/org/repo",
            "https://[::1]/org/repo",
            "https://[2002:a00:1::1]/org/repo",
            "https://[2001:0::1]/org/repo",
            "https://[2001:2::1]/org/repo",
            "https://[2001:10::1]/org/repo",
            "https://[2001:20::1]/org/repo"
        )) {
            try {
                LocalControllerEngine.validatePublicHttpsUrl(ssrfUrl)
                fail("Expected SSRF rejection for $ssrfUrl")
            } catch (ex: LocalProblemException) {
                assertEquals("invalid_plugin_url", ex.code)
            }
        }
        assertFalse(LocalControllerEngine.isPublicInetAddress(InetAddress.getByName("2002:a00:1::1")))
        assertFalse(LocalControllerEngine.isPublicInetAddress(InetAddress.getByName("2001:0::1")))
        assertFalse(LocalControllerEngine.isPublicInetAddress(InetAddress.getByName("2001:2::1")))
        assertFalse(LocalControllerEngine.isPublicInetAddress(InetAddress.getByName("2001:10::1")))
        assertFalse(LocalControllerEngine.isPublicInetAddress(InetAddress.getByName("2001:2f::1")))
        assertTrue(LocalControllerEngine.isPublicInetAddress(InetAddress.getByName("2001:4860:4860::8888")))

        // civitai.red and HF percent-decoding (preserving literal '+')
        val civRed = LocalControllerEngine.normalizeDownloadPayload(JSONObject().put("source", "auto").put("url", "https://civitai.red/models/42?modelVersionId=99"))
        assertEquals("civitai", civRed.getString("source"))
        assertEquals(99L, civRed.getLong("version_id"))

        val hfNorm = LocalControllerEngine.normalizeDownloadPayload(JSONObject().put("source", "auto").put("url", "https://huggingface.co/org/repo/blob/main/sub%20dir/a+b%20c.safetensors"))
        assertEquals("huggingface", hfNorm.getString("source"))
        assertEquals("sub dir/a+b c.safetensors", hfNorm.getString("repo_file"))
    }

    @Test
    fun `LocalGoogleAndDrive scope isolation and bounded reads`() {
        val driveScopes = LocalGoogleAndDrive.parseScopes("https://www.googleapis.com/auth/drive email openid")
        assertTrue(LocalGoogleAndDrive.isDriveScopeIsolated(driveScopes))
        val pollutedScopes = LocalGoogleAndDrive.parseScopes("https://www.googleapis.com/auth/drive https://www.googleapis.com/auth/cloud-platform")
        assertFalse(LocalGoogleAndDrive.isDriveScopeIsolated(pollutedScopes))

        val okBytes = LocalGoogleAndDrive.readBounded(ByteArrayInputStream("hello".toByteArray()), 10)
        assertEquals("hello", String(okBytes, StandardCharsets.UTF_8))
        try {
            LocalGoogleAndDrive.readBounded(ByteArrayInputStream(ByteArray(20)), 10)
            fail("Expected response_too_large")
        } catch (ex: LocalProblemException) {
            assertEquals("response_too_large", ex.code)
        }
        val (truncBytes, wasTruncated) = LocalGoogleAndDrive.readBoundedWithTruncation(
            ByteArrayInputStream("0123456789abcdef".toByteArray(StandardCharsets.UTF_8)),
            10,
            truncateOnLimit = true
        )
        assertTrue(wasTruncated)
        assertEquals("0123456789", String(truncBytes, StandardCharsets.UTF_8))
        val (exactBytes, exactTruncated) = LocalGoogleAndDrive.readBoundedWithTruncation(
            ByteArrayInputStream("0123456789".toByteArray(StandardCharsets.UTF_8)),
            10,
            truncateOnLimit = true
        )
        assertFalse(exactTruncated)
        assertEquals("0123456789", String(exactBytes, StandardCharsets.UTF_8))

        // optStr never returns "null" for JSONObject.NULL on AOSP
        val obj = JSONObject()
            .put("nullField", JSONObject.NULL)
            .put("strField", "value")
            .put("emptyField", "")
        assertEquals("", obj.optStr("nullField"))
        assertEquals("fallback", obj.optStr("nullField", "fallback"))
        assertEquals("fallback", obj.optStr("missingField", "fallback"))
        assertEquals("value", obj.optStr("strField", "fallback"))
        assertEquals("", obj.optStr("emptyField", "fallback"))

        val arr = JSONArray().put(JSONObject.NULL).put("item")
        assertEquals("", arr.optStr(0))
        assertEquals("fallback", arr.optStr(0, "fallback"))
        assertEquals("item", arr.optStr(1, "fallback"))
        assertEquals("fallback", arr.optStr(5, "fallback"))
    }

    @Test
    fun `LocalHttpServer supports chunked transfer encoding, 431 header limit, 413 body limits, path decoding, and HTML escaping`() {
        val chunkedRaw = "POST /v1/feedback HTTP/1.1\r\nHost: 127.0.0.1\r\nTransfer-Encoding: chunked\r\n\r\n" +
            "8;ext=1\r\n{\"text\":\r\n" +
            "6\r\n\"hi!\"}\r\n" +
            "0\r\nX-Trailer: ok\r\n\r\n"
        val req = LocalHttpServer.readRequest(ByteArrayInputStream(chunkedRaw.toByteArray(StandardCharsets.UTF_8)))
        assertNotNull(req)
        assertEquals("""{"text":"hi!"}""", req!!.body)

        // Reject non-pure chunked Transfer-Encoding (e.g. gzip, chunked) with 400
        val gzipChunked = "POST /v1/feedback HTTP/1.1\r\nHost: 127.0.0.1\r\nTransfer-Encoding: gzip, chunked\r\n\r\n0\r\n\r\n"
        try {
            LocalHttpServer.readRequest(ByteArrayInputStream(gzipChunked.toByteArray(StandardCharsets.US_ASCII)))
            fail("Expected 400 for gzip, chunked")
        } catch (ex: LocalProblemException) {
            assertEquals(400, ex.status)
        }

        // Reject Long-overflowing chunk size with 413
        val overflowChunk = "POST /v1/feedback HTTP/1.1\r\nHost: 127.0.0.1\r\nTransfer-Encoding: chunked\r\n\r\n7fffffffffffffff\r\n"
        try {
            LocalHttpServer.readRequest(ByteArrayInputStream(overflowChunk.toByteArray(StandardCharsets.US_ASCII)))
            fail("Expected 413 for overflowing chunk size")
        } catch (ex: LocalProblemException) {
            assertEquals(413, ex.status)
        }

        // Header overflow >= 32 KB -> 431
        val hugeHeader = "GET /v1/ping HTTP/1.1\r\nX-Pad: " + "a".repeat(33_000) + "\r\n\r\n"
        try {
            LocalHttpServer.readRequest(ByteArrayInputStream(hugeHeader.toByteArray(StandardCharsets.US_ASCII)))
            fail("Expected 431 for oversized headers")
        } catch (ex: LocalProblemException) {
            assertEquals(431, ex.status)
        }

        // Per-route body caps: 128_000 default vs 2_000_000 for comfy sync
        val tooBigDefault = "POST /v1/mappings HTTP/1.1\r\nContent-Length: 200000\r\n\r\n"
        try {
            LocalHttpServer.readRequest(ByteArrayInputStream(tooBigDefault.toByteArray(StandardCharsets.US_ASCII)))
            fail("Expected 413 for default route >128KB")
        } catch (ex: LocalProblemException) {
            assertEquals(413, ex.status)
        }
        assertEquals(2_000_000, LocalHttpServer.bodyLimitForPath("/v1/comfy/nodes/demo/sync"))
        assertEquals(2_000_000, LocalHttpServer.bodyLimitForPath("/v1/sessions/s1/comfy/core/sync"))
        assertEquals(128_000, LocalHttpServer.bodyLimitForPath("/v1/mappings"))

        // Path decoding preserves '+' while decoding '%20'
        assertEquals("a+b c", LocalHttpServer.decPath("a+b%20c"))

        // HTML escaping escapes quotes too
        assertEquals("&lt;a href=&quot;x&quot; title=&#39;y&#39;&gt;&amp;&lt;/a&gt;", LocalHttpServer.escapeHtml("<a href=\"x\" title='y'>&</a>"))
    }

    @Test
    fun `friendlyError covers Google OAuth expiry and Drive errors in both languages`() {
        assertTrue(
            HumanLabels.friendlyError("google_grant_rejected", "Google rejected the drive grant; authorize again.", en = false)
                .contains("重新授权")
        )
        assertTrue(
            HumanLabels.friendlyError("google_grant_rejected", "Google rejected the drive grant; authorize again.", en = true)
                .contains("Re-authorize")
        )
        assertTrue(
            HumanLabels.friendlyError("google_sign_in_required", "Complete drive authorization.", en = false)
                .contains("重新授权")
        )
        assertTrue(
            HumanLabels.friendlyError("drive_denied", "Access denied", en = false)
                .contains("无权访问")
        )
        assertTrue(
            HumanLabels.friendlyError("oauth_invalid_callback", "invalid", en = false)
                .contains("回调地址")
        )
    }

    @Test
    fun `parseDriveCallbackInput parses full browser URL and query string and rejects invalid input`() {
        val sampleState = "AbCdEf0123456789_-abcdefghij"
        val (st1, c1) = LocalGoogleAndDrive.parseDriveCallbackInput(
            "http://127.0.0.1:8767/google/callback?state=$sampleState&code=4%2F0A-test-code&scope=email"
        )
        assertEquals(sampleState, st1)
        assertEquals("4/0A-test-code", c1)

        val (st2, c2) = LocalGoogleAndDrive.parseDriveCallbackInput("state=$sampleState&code=abc12345")
        assertEquals(sampleState, st2)
        assertEquals("abc12345", c2)

        try {
            LocalGoogleAndDrive.parseDriveCallbackInput("http://127.0.0.1:8767/google/callback?error=access_denied")
            fail("Expected google_grant_rejected")
        } catch (ex: LocalProblemException) {
            assertEquals("google_grant_rejected", ex.code)
        }

        try {
            LocalGoogleAndDrive.parseDriveCallbackInput("not-a-callback")
            fail("Expected oauth_invalid_callback")
        } catch (ex: LocalProblemException) {
            assertEquals("oauth_invalid_callback", ex.code)
        }
    }
}
