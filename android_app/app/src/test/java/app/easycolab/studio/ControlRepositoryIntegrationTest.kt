package app.easycolab.studio

import app.easycolab.studio.data.ControlApiException
import app.easycolab.studio.data.ControlRepository
import app.easycolab.studio.model.DownloadSource
import app.easycolab.studio.model.FolderBinding
import app.easycolab.studio.model.MappingsConfig
import app.easycolab.studio.model.SessionPhase
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets

/**
 * Full end-to-end JVM integration test of ControlRepository + xi.easycolab.EasyColabClient
 * against a local loopback HTTP stub implementing every v1 control endpoint in docs/backend/API.zh-CN.md.
 */
class ControlRepositoryIntegrationTest {
    private val validToken = "a".repeat(45)
    private lateinit var server: HttpServer
    private lateinit var repo: ControlRepository
    private var baseUri: URI = URI.create("http://127.0.0.1:8765")
    private var lastAuthHeader: String? = null
    private var lastSecretsBody: String? = null
    private var lastDownloadBody: String? = null

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            lastAuthHeader = auth
            if (auth != "Bearer $validToken") {
                respond(ex, 401, """{"code":"unauthorized","message":"A valid local control token is required."}""")
                return@createContext
            }
            val path = ex.requestURI.path
            val method = ex.requestMethod
            val body = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            when {
                method == "GET" && path == "/v1/ping" ->
                    respond(ex, 200, """{"ok":true,"api_version":"1","server_time":"2026-11-25T01:00:00+00:00"}""")
                method == "GET" && path == "/v1/capabilities" ->
                    respond(ex, 200, """{"gpu_choices":["T4","L4","G4","A100","H100"],"model_categories":["diffusion_models","loras","vae"],"download_sources":["direct","huggingface","civitai"],"max_parallel_sessions":1}""")
                method == "GET" && path == "/v1/state" ->
                    respond(ex, 200, """{"session":{"id":"s1","phase":"running","detail":"ready","gpu":"L4","gpu_name":"NVIDIA L4","progress":100,"idle_minutes":25,"max_runtime_minutes":240,"workbench_available":true,"workbench_url":"https://stub-run.trycloudflare.com","mounts":["logs","loras"],"tasks":{}},"google":{"drive":"d@test.dev","colab":"c@test.dev"},"usage":{"balance":42.5,"units_per_hour":1.5,"active_assignments":1,"source":"colab_account","stale":false},"secrets_configured":{"civitai_key":true,"huggingface_token":false},"mappings":{"folders":{"logs":{"folder_id":"LogsFolder001"}}},"archive_pending":0,"server_time":"2026-11-25T01:00:00+00:00"}""")
                method == "GET" && path == "/v1/usage" ->
                    respond(ex, 200, """{"balance":42.5,"units_per_hour":1.5,"active_assignments":1,"source":"colab_account","at":1795482000.0,"stale":false}""")
                method == "GET" && path == "/v1/events" ->
                    respond(ex, 200, """{"items":[{"at":"2026-11-25T01:00:00+00:00","session_id":"s1","event":"session_running","detail":"ready","progress":100}]}""")
                method == "POST" && path == "/v1/google/login" ->
                    respond(ex, 201, """{"id":"login_session_id_1234567890","step":"drive","url":"https://accounts.google.com/o/oauth2/v2/auth?step=drive","expires_in":900}""")
                method == "GET" && path == "/v1/google/login/login_session_id_1234567890" ->
                    respond(ex, 200, """{"step":"colab","url":"https://accounts.google.com/o/oauth2/v2/auth?step=colab"}""")
                method == "POST" && path == "/v1/google/login/login_session_id_1234567890/complete" ->
                    respond(ex, 200, """{"drive":"d@test.dev","colab":"c@test.dev"}""")
                method == "PUT" && path == "/v1/secrets" -> {
                    lastSecretsBody = body
                    val json = JSONObject(body)
                    val hasCiv = !json.isNull("civitai_key") && json.optString("civitai_key").isNotEmpty()
                    respond(ex, 200, """{"civitai_key":$hasCiv,"huggingface_token":false}""")
                }
                method == "GET" && path == "/v1/drive/folders" ->
                    respond(ex, 200, """{"items":[{"id":"FolderAlpha123","name":"XI-Krea2-ComfyUI","writable":true}],"next_page":null}""")
                method == "PUT" && path == "/v1/mappings" ->
                    respond(ex, 200, body)
                method == "POST" && path == "/v1/preflight" ->
                    respond(ex, 200, """{"id":"11111111-1111-1111-1111-111111111111","ok":true,"folders":{"logs":{"id":"LogsFolder001","name":"logs","writable":true}},"errors":{},"expires":9999999999.0}""")
                method == "POST" && path == "/v1/session/start" ->
                    respond(ex, 202, """{"id":"s1","phase":"queued","detail":"preflight_recheck","gpu":"L4","progress":0}""")
                method == "PUT" && path == "/v1/session/idle" ->
                    respond(ex, 200, """{"id":"s1","phase":"running","idle_minutes":20}""")
                method == "POST" && path == "/v1/session/stop" ->
                    respond(ex, 202, """{"id":"s1","phase":"stopping","detail":"stop_requested"}""")
                method == "GET" && path == "/v1/workbench" ->
                    respond(ex, 200, """{"url":"https://stub-run.trycloudflare.com","username":"easycolab","password":"super-secret-workbench-password-123456"}""")
                method == "POST" && path == "/v1/downloads" -> {
                    lastDownloadBody = body
                    respond(ex, 202, """{"id":"0123456789abcdef0123456789abcdef"}""")
                }
                method == "POST" && path == "/v1/feedback" ->
                    respond(ex, 202, """{"id":"fedcba9876543210fedcba9876543210","state":"queued_for_drive"}""")
                method == "GET" && path == "/v1/archives/fedcba9876543210fedcba9876543210" ->
                    respond(ex, 200, """{"id":"fedcba9876543210fedcba9876543210","state":"saved_to_drive","saved_at":"2026-11-25T01:02:00+00:00"}""")
                else -> respond(ex, 404, """{"code":"not_found","message":"Unknown endpoint"}""")
            }
        }
        server.start()
        baseUri = URI.create("http://127.0.0.1:${server.address.port}")
        repo = ControlRepository()
        repo.configure(baseUri, validToken)
    }

    @After
    fun tearDown() {
        repo.shutdown()
        server.stop(0)
    }

    @Test
    fun `exercises all v1 control API methods end-to-end`() = runBlocking {
        assertTrue(repo.pingLatencyMs() >= 0L)
        assertEquals("Bearer $validToken", lastAuthHeader)

        val caps = repo.fetchCapabilities()
        assertEquals(5, caps.gpuChoices.size)

        val state = repo.fetchState()
        assertEquals(SessionPhase.RUNNING, state.session.phase)
        assertEquals("d@test.dev", state.google.drive)

        val usage = repo.fetchUsage()
        assertEquals(42.5, usage.balance ?: 0.0, 0.01)

        val events = repo.fetchEvents(20)
        assertEquals(1, events.size)
        assertEquals("session_running", events.first().event)

        // 2-step Google login
        val flow = repo.beginGoogleLogin()
        assertEquals("drive", flow.step)
        val polled = repo.pollGoogleLogin(flow.id, flow.driveUrl)
        assertEquals("colab", polled.step)
        val completed = repo.completeGoogleLogin(flow.id, "one-time-auth-code-xyz")
        assertEquals("c@test.dev", completed.colab)

        // Secrets save & explicit null delete
        val savedSecret = repo.updateSecrets(civitaiKey = "fake-civ-key")
        assertTrue(savedSecret.civitaiKey)
        val clearedSecret = repo.updateSecrets(clearCivitai = true)
        assertFalse(clearedSecret.civitaiKey)
        assertTrue(JSONObject(lastSecretsBody!!).isNull("civitai_key"))

        // Drive browser, mappings, preflight
        val folders = repo.listDriveFolders("root", null)
        assertEquals("XI-Krea2-ComfyUI", folders.items.first().name)
        val cfg = MappingsConfig(folders = mapOf("logs" to FolderBinding("LogsFolder001")))
        assertEquals("LogsFolder001", repo.saveMappings(cfg).folders["logs"]?.folderId)
        val pf = repo.runPreflight()
        assertTrue(pf.ok)

        // Session start, idle, workbench, download, stop
        val started = repo.startSession("L4", false, 30, 240, pf.id!!)
        assertEquals(SessionPhase.QUEUED, started.phase)
        assertEquals(20, repo.updateIdleMinutes(20).idleMinutes)
        val wb = repo.fetchWorkbench()
        assertEquals("stub-run.trycloudflare.com", wb.url.host)
        assertEquals("easycolab", wb.username)

        val dlId = repo.submitDownload(
            source = DownloadSource.CIVITAI,
            targetCategory = "loras",
            filename = "style.safetensors",
            versionId = 123L,
            fileId = 456L
        )
        assertEquals(32, dlId.length)
        repo.submitDownload(source = DownloadSource.CIVITAI, targetCategory = "loras", versionId = 123L)
        val defaults = JSONObject(lastDownloadBody!!)
        assertFalse(defaults.has("filename"))
        assertFalse(defaults.has("file_id"))
        assertFalse(defaults.has("file_format"))
        repo.submitDownload(source = DownloadSource.DIRECT, targetCategory = "loras",
            filename = "choice.gguf", fileFormat = "gguf", directUrl = "https://example.com/model.gguf")
        assertEquals("gguf", JSONObject(lastDownloadBody!!).getString("file_format"))

        val receipt = repo.submitFeedback("节点加载正常", "general")
        assertFalse(receipt.isSavedToDrive)
        val archived = repo.fetchArchiveStatus(receipt.id)
        assertTrue(archived.isSavedToDrive)

        assertEquals(SessionPhase.STOPPING, repo.stopSession().phase)
    }

    @Test
    fun `maps 401 unauthorized response into typed ControlApiException`() = runBlocking {
        repo.configure(baseUri, "b".repeat(45))
        try {
            repo.pingLatencyMs()
            fail("Expected ControlApiException")
        } catch (ex: ControlApiException) {
            assertEquals(401, ex.status)
            assertTrue(ex.isUnauthorizedPairing)
        }
    }

    private fun respond(ex: com.sun.net.httpserver.HttpExchange, status: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
