package app.xicolab.studio

import app.xicolab.studio.data.ControlApiException
import app.xicolab.studio.data.ControlRepository
import app.xicolab.studio.model.FolderBinding
import app.xicolab.studio.model.MappingsConfig
import app.xicolab.studio.model.SessionPhase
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
                    respond(ex, 200, """{"ok":true,"api_version":"1","server_time":"2026-11-26T01:00:00+00:00"}""")
                method == "GET" && path == "/v1/capabilities" ->
                    respond(ex, 200, """{"gpu_choices":["CPU","T4","L4","G4","A100","H100"],"model_categories":["diffusion_models","loras","vae"],"download_sources":["auto","direct","huggingface","civitai"],"max_parallel_sessions":5,"cpu_download_mode":true,"smart_downloads":true}""")
                method == "GET" && path == "/v1/state" ->
                    respond(ex, 200, """{"session":{"id":"s1","phase":"running","detail":"ready","gpu":"L4","gpu_name":"NVIDIA L4","progress":100,"idle_minutes":25,"max_runtime_minutes":240,"workbench_available":true,"workbench_url":"https://stub-run.trycloudflare.com","mounts":["logs","loras"],"tasks":{}},"sessions":[{"id":"s1","phase":"running","detail":"ready","gpu":"L4","gpu_name":"NVIDIA L4","progress":100,"idle_minutes":25,"max_runtime_minutes":240,"workbench_available":true,"workbench_url":"https://stub-run.trycloudflare.com","mounts":["logs","loras"],"tasks":{}}],"google":{"drive":"d@test.dev","colab":"c@test.dev"},"usage":{"balance":42.5,"units_per_hour":1.5,"active_assignments":1,"source":"colab_account","stale":false},"secrets_configured":{"civitai_key":true,"huggingface_token":false},"mappings":{"folders":{"logs":{"folder_id":"LogsFolder001"}}},"archive_pending":0,"server_time":"2026-11-26T01:00:00+00:00"}""")
                method == "GET" && path == "/v1/usage" ->
                    respond(ex, 200, """{"balance":42.5,"units_per_hour":1.5,"active_assignments":1,"source":"colab_account","at":1795482000.0,"stale":false}""")
                method == "GET" && path == "/v1/events" ->
                    respond(ex, 200, """{"items":[{"at":"2026-11-26T01:00:00+00:00","session_id":"s1","event":"session_running","detail":"ready","progress":100}]}""")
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
                    respond(ex, 200, """{"items":[{"id":"FolderAlpha123","name":"XIcolab-ComfyUI","writable":true}],"next_page":null}""")
                method == "PUT" && path == "/v1/mappings" -> respond(ex, 200, body)
                method == "POST" && path == "/v1/preflight" ->
                    respond(ex, 200, """{"id":"11111111-1111-1111-1111-111111111111","ok":true,"folders":{"logs":{"id":"LogsFolder001","name":"logs","writable":true}},"errors":{},"expires":9999999999.0}""")
                method == "POST" && path == "/v1/session/start" ->
                    respond(ex, 202, """{"id":"s1","phase":"queued","detail":"preflight_recheck","gpu":"L4","progress":0}""")
                method == "PUT" && (path == "/v1/session/idle" || path == "/v1/sessions/s1/idle") ->
                    respond(ex, 200, """{"id":"s1","phase":"running","idle_minutes":20}""")
                method == "POST" && (path == "/v1/session/stop" || path == "/v1/sessions/s1/stop") ->
                    respond(ex, 202, """{"id":"s1","phase":"stopping","detail":"stop_requested"}""")
                method == "DELETE" && path == "/v1/sessions/s1" ->
                    respond(ex, 200, """{"dismissed":"s1"}""")
                method == "GET" && (path == "/v1/workbench" || path == "/v1/sessions/s1/workbench") ->
                    respond(ex, 200, """{"url":"https://stub-run.trycloudflare.com","username":"xicolab","password":"super-secret-workbench-password-123456"}""")
                method == "POST" && (path == "/v1/downloads" || path == "/v1/sessions/s1/downloads") -> {
                    lastDownloadBody = body
                    respond(ex, 202, """{"id":"0123456789abcdef0123456789abcdef"}""")
                }
                method == "POST" && path == "/v1/feedback" ->
                    respond(ex, 202, """{"id":"fedcba9876543210fedcba9876543210","state":"queued_for_drive"}""")
                method == "GET" && path == "/v1/archives/fedcba9876543210fedcba9876543210" ->
                    respond(ex, 200, """{"id":"fedcba9876543210fedcba9876543210","state":"saved_to_drive","saved_at":"2026-11-26T01:02:00+00:00"}""")
                method == "GET" && path == "/v1/plugins" ->
                    respond(ex, 200, """{"items":[{"id":"starter-pack","name":"Starter Pack","version":"1.0.0","enabled":true,"custom_nodes_count":1,"models_count":1,"workflows_count":1,"models":[{"id":"m1"}]}],"conflicts":[],"active_job":null}""")
                method == "POST" && path == "/v1/plugins/inspect" ->
                    respond(ex, 200, """{"manifest":{"schema_version":1,"id":"starter-pack","name":"Starter Pack","version":"1.0.0","runtime":{"recommended_gpu":"L4"}},"source_url":"https://github.com/example/starter-pack","missing_categories":[],"warnings":[],"conflicts":[],"models":[{"id":"m1","name":"VAE","target":"vae","required":true,"exists_on_drive":false}]}""")
                method == "POST" && path == "/v1/plugins/install" ->
                    respond(ex, 201, """{"plugin":{"id":"starter-pack","name":"Starter Pack","version":"1.0.0","enabled":true,"custom_nodes_count":1,"models_count":1,"workflows_count":1,"models":[{"id":"m1"}]},"created_folders":[],"synced":{"workflows_synced":1,"inputs_synced":0},"warnings":[],"conflicts":[]}""")
                method == "PUT" && path == "/v1/plugins/starter-pack" ->
                    respond(ex, 200, """{"plugin":{"id":"starter-pack","name":"Starter Pack","version":"1.0.0","enabled":false,"models":[{"id":"m1"}]},"conflicts":[]}""")
                method == "POST" && path == "/v1/plugins/starter-pack/update" ->
                    respond(ex, 200, """{"plugin":{"id":"starter-pack","name":"Starter Pack","version":"1.1.0","enabled":true,"models":[{"id":"m1"}]},"previous_version":"1.0.0","conflicts":[]}""")
                method == "POST" && path == "/v1/plugins/starter-pack/deploy" ->
                    respond(ex, 202, """{"id":"0123456789abcdef0123456789abcdef","plugin_id":"starter-pack","plugin_name":"Starter Pack","state":"queued","total_models":1,"items":[]}""")
                method == "POST" && path == "/v1/plugins/jobs/0123456789abcdef0123456789abcdef/cancel" ->
                    respond(ex, 200, """{"id":"0123456789abcdef0123456789abcdef","plugin_id":"starter-pack","plugin_name":"Starter Pack","state":"cancelled","total_models":1,"items":[]}""")
                method == "DELETE" && path == "/v1/plugins/starter-pack" ->
                    respond(ex, 200, """{"ok":true,"id":"starter-pack","workflows_deleted":false}""")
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
    fun `exercises all v1 control API methods end-to-end including multi-session and smart download`() = runBlocking {
        assertTrue(repo.pingLatencyMs() >= 0L)
        assertEquals("Bearer $validToken", lastAuthHeader)

        val caps = repo.fetchCapabilities()
        assertEquals(6, caps.gpuChoices.size)
        assertEquals(5, caps.maxParallelSessions)

        val state = repo.fetchState()
        assertEquals(SessionPhase.RUNNING, state.session.phase)
        assertEquals(1, state.sessions.size)

        assertEquals(42.5, repo.fetchUsage().balance ?: 0.0, 0.01)
        assertEquals(1, repo.fetchEvents(20).size)

        val flow = repo.beginGoogleLogin()
        assertEquals("colab", repo.pollGoogleLogin(flow.id, flow.driveUrl).step)
        assertEquals("c@test.dev", repo.completeGoogleLogin(flow.id, "one-time-auth-code-xyz").colab)

        assertTrue(repo.updateSecrets(civitaiKey = "fake-civ-key").civitaiKey)
        assertFalse(repo.updateSecrets(clearCivitai = true).civitaiKey)
        assertTrue(JSONObject(lastSecretsBody!!).isNull("civitai_key"))

        assertEquals("XIcolab-ComfyUI", repo.listDriveFolders("root", null).items.first().name)
        val cfg = MappingsConfig(folders = mapOf("logs" to FolderBinding("LogsFolder001")))
        assertEquals("LogsFolder001", repo.saveMappings(cfg).folders["logs"]?.folderId)
        val pf = repo.runPreflight()
        assertTrue(pf.ok)

        val started = repo.startSession("L4", false, 30, 240, pf.id!!)
        assertEquals(SessionPhase.QUEUED, started.phase)
        assertEquals(20, repo.updateIdleMinutes(20, "s1").idleMinutes)
        val wb = repo.fetchWorkbench("s1")
        assertEquals("stub-run.trycloudflare.com", wb.url.host)
        assertEquals("xicolab", wb.username)

        val dlId = repo.submitSmartDownload(
            urlInput = "https://civitai.com/models/12345",
            targetCategory = "loras",
            sessionId = "s1"
        )
        assertEquals(32, dlId.length)
        assertEquals("auto", JSONObject(lastDownloadBody!!).getString("source"))

        val receipt = repo.submitFeedback("All good", "general")
        assertTrue(repo.fetchArchiveStatus(receipt.id).isSavedToDrive)

        assertEquals(SessionPhase.STOPPING, repo.stopSession("s1").phase)
        repo.dismissSession("s1")

        // Plugin protocol endpoints
        val inspected = repo.inspectPlugin("https://github.com/example/starter-pack")
        assertEquals("starter-pack", inspected.id)
        val installed = repo.installPlugin("https://github.com/example/starter-pack")
        assertEquals("starter-pack", installed.id)
        assertEquals(1, repo.listPlugins().size)
        assertFalse(repo.togglePlugin("starter-pack", false).enabled)
        assertEquals("1.1.0", repo.updatePlugin("starter-pack").version)
        val job = repo.deployPlugin("starter-pack", listOf("m1"))
        assertEquals("queued", job.state)
        assertEquals("cancelled", repo.cancelPluginJob(job.id).state)
        repo.uninstallPlugin("starter-pack", deleteWorkflows = false)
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
