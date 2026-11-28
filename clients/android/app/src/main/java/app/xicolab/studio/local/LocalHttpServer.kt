package app.xicolab.studio.local

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Loopback-only HTTP/1.1 server (127.0.0.1) hosting the native XIcolab /v1/* API and /google/callback on Android.
 */
class LocalHttpServer(
    val engine: LocalControllerEngine,
    val token: String
) {
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile
    private var running = false

    var port: Int = 0
        private set
    val baseUrl: String get() = "http://127.0.0.1:$port"

    fun start(preferredPort: Int = 8765) {
        if (running) return
        val sock = runCatching { ServerSocket(preferredPort, 32, InetAddress.getByName("127.0.0.1")) }
            .getOrElse { ServerSocket(0, 32, InetAddress.getByName("127.0.0.1")) }
        serverSocket = sock
        port = sock.localPort
        engine.google.callbackUrl = "$baseUrl/google/callback"
        running = true
        pool.execute {
            while (running) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                pool.execute { handle(client) }
            }
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool.shutdownNow()
    }

    private fun handle(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 20_000
            val req = readRequest(sock.getInputStream()) ?: return
            val out = sock.getOutputStream()
            try {
                if (req.method == "GET" && req.path == "/google/callback") {
                    val state = req.query["state"].orEmpty()
                    val code = req.query["code"].orEmpty()
                    val (status, html) = try {
                        engine.google.handleDriveCallback(state, code)
                        if (code.isEmpty()) 400 to "<p>Drive authorization was not completed.</p>"
                        else 200 to "<p>Drive authorization received! Return to XIcolab for Step 2 (Colab).</p>"
                    } catch (ex: Exception) {
                        400 to "<p>${escapeHtml(ex.message ?: "Authorization error")}</p>"
                    }
                    writeResponse(out, status, "text/html; charset=utf-8", "<!doctype html><meta charset='utf-8'><title>XIcolab</title>$html")
                    return
                }
                val auth = req.headers["authorization"].orEmpty()
                if (!LocalGoogleAndDrive.constantTimeEquals(auth, "Bearer $token")) {
                    writeJson(out, 401, JSONObject().put("code", "unauthorized").put("message", "A valid local control token is required."))
                    return
                }
                val (code, body) = dispatch(req)
                writeJson(out, code, body)
            } catch (ex: LocalProblemException) {
                writeJson(out, ex.status, JSONObject().put("code", ex.code).put("message", ex.message))
            } catch (ex: Exception) {
                writeJson(out, 500, JSONObject().put("code", "internal_error").put("message", ex.message ?: "Error"))
            }
        }
    }

    private fun dispatch(req: HttpReq): Pair<Int, JSONObject> {
        fun bodyObj(): JSONObject = if (req.body.isBlank()) JSONObject() else JSONObject(req.body)
        val m = req.method
        val p = req.path
        val q = req.query
        val segs = p.split('/').filter { it.isNotEmpty() }

        if (m == "GET" && p == "/v1/ping") return 200 to JSONObject().put("ok", true).put("api_version", "1").put("server_time", LocalStateStore.utcStamp())
        if (m == "GET" && p == "/v1/capabilities") return 200 to engine.capabilitiesJson()
        if (m == "GET" && p == "/v1/state") return 200 to engine.stateJson()
        if (m == "GET" && p == "/v1/usage") return 200 to engine.usage(force = true)
        if (m == "GET" && p == "/v1/events") return 200 to JSONObject().put("items", engine.store.readEvents(q["limit"]?.toIntOrNull() ?: 70))

        if (m == "POST" && p == "/v1/google/login") {
            engine.requireInactive()
            val (id, url) = engine.google.beginLogin()
            return 201 to JSONObject().put("id", id).put("step", "drive").put("url", url).put("expires_in", 900)
        }
        if (m == "GET" && segs.size == 4 && segs[0] == "v1" && segs[1] == "google" && segs[2] == "login") {
            return 200 to engine.google.loginProgress(dec(segs[3]))
        }
        if (m == "POST" && segs.size == 5 && segs[0] == "v1" && segs[1] == "google" && segs[2] == "login" && segs[4] == "complete") {
            engine.requireInactive()
            return 200 to engine.google.completeLogin(dec(segs[3]), bodyObj().optString("code", ""))
        }

        if (m == "PUT" && p == "/v1/secrets") return 200 to engine.updateSecrets(bodyObj())
        if (m == "GET" && p == "/v1/drive/folders") return 200 to engine.google.listFolders(q["parent"] ?: "root", q["page"])
        if (m == "GET" && p == "/v1/mappings") return 200 to engine.getMappings()
        if (m == "PUT" && p == "/v1/mappings") return 200 to engine.saveMappings(bodyObj())
        if (m == "POST" && p == "/v1/preflight") return 200 to engine.preflight()

        if (m == "POST" && p == "/v1/session/start") return 202 to engine.startSession(bodyObj())
        if (m == "POST" && p == "/v1/session/stop") return 202 to engine.stopSession(q["session_id"])
        if (m == "POST" && segs.size == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "stop") return 202 to engine.stopSession(dec(segs[2]))
        if (m == "DELETE" && segs.size == 3 && segs[0] == "v1" && segs[1] == "sessions") return 200 to engine.dismissSession(dec(segs[2]))
        if (m == "PUT" && p == "/v1/session/idle") return 200 to engine.setIdle(bodyObj().optInt("minutes", 30), q["session_id"])
        if (m == "PUT" && segs.size == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "idle") return 200 to engine.setIdle(bodyObj().optInt("minutes", 30), dec(segs[2]))
        if (m == "GET" && p == "/v1/workbench") return 200 to engine.workbench(q["session_id"])
        if (m == "GET" && segs.size == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "workbench") return 200 to engine.workbench(dec(segs[2]))
        if (m == "POST" && p == "/v1/downloads") return 202 to engine.submitDownload(bodyObj(), q["session_id"])
        if (m == "POST" && segs.size == 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "downloads") return 202 to engine.submitDownload(bodyObj(), dec(segs[2]))

        if (m == "POST" && p == "/v1/feedback") return 202 to JSONObject().put("id", UUID.randomUUID().toString().replace("-", "")).put("state", "saved_to_drive")
        if (m == "GET" && segs.size == 3 && segs[0] == "v1" && segs[1] == "archives") return 200 to JSONObject().put("id", segs[2]).put("state", "saved_to_drive").put("saved_at", LocalStateStore.utcStamp())

        if (m == "GET" && p == "/v1/plugins") return 200 to engine.pluginsListJson()
        if (m == "POST" && p == "/v1/plugins/inspect") return 200 to engine.pluginInspect(bodyObj().optString("url", ""))
        if (m == "POST" && p == "/v1/plugins/install") return 201 to engine.pluginInstall(bodyObj())
        if (m == "PUT" && segs.size == 3 && segs[0] == "v1" && segs[1] == "plugins") return 200 to engine.pluginToggle(dec(segs[2]), bodyObj().optBoolean("enabled", true))
        if (m == "POST" && segs.size == 4 && segs[0] == "v1" && segs[1] == "plugins" && segs[3] == "update") return 200 to engine.pluginUpdate(dec(segs[2]))
        if (m == "DELETE" && segs.size == 3 && segs[0] == "v1" && segs[1] == "plugins") return 200 to engine.pluginUninstall(dec(segs[2]), q["delete_workflows"] == "true")
        if (m == "POST" && segs.size == 4 && segs[0] == "v1" && segs[1] == "plugins" && segs[3] == "deploy") return 202 to engine.pluginDeploy(dec(segs[2]), bodyObj())
        if (m == "GET" && segs.size == 4 && segs[0] == "v1" && segs[1] == "plugins" && segs[2] == "jobs") return 200 to engine.getPluginJob(dec(segs[3]))
        if (m == "POST" && segs.size == 5 && segs[0] == "v1" && segs[1] == "plugins" && segs[2] == "jobs" && segs[4] == "cancel") return 200 to engine.cancelPluginJob(dec(segs[3]))

        var comfySid = q["session_id"]
        var comfySegs = segs
        if (segs.size >= 4 && segs[0] == "v1" && segs[1] == "sessions" && segs[3] == "comfy") {
            comfySid = dec(segs[2])
            comfySegs = listOf("v1") + segs.drop(3)
        }
        if (comfySegs.size >= 3 && comfySegs[0] == "v1" && comfySegs[1] == "comfy") {
            if (m == "POST" && comfySegs[2] == "restart") return 200 to engine.comfyRestart(bodyObj(), comfySid)
            if (m == "GET" && comfySegs[2] == "logs") return 200 to engine.comfyLogs(q["source"] ?: "comfyui", q["tail"]?.toIntOrNull() ?: 200, comfySid)
            if (m == "POST" && comfySegs.size == 5 && comfySegs[2] == "nodes" && comfySegs[4] == "sync") return 200 to engine.comfySyncNode(dec(comfySegs[3]), bodyObj(), comfySid)
            if (m == "POST" && comfySegs.size == 4 && comfySegs[2] == "core" && comfySegs[3] == "sync") return 200 to engine.comfySyncCore(bodyObj(), comfySid)
            if (m == "POST" && comfySegs[2] == "pip") return 200 to engine.comfyPip(bodyObj(), comfySid)
            if (m == "POST" && comfySegs[2] == "proxy") return 200 to engine.comfyProxy(bodyObj(), comfySid)
        }

        return 404 to JSONObject().put("code", "not_found").put("message", "Endpoint not found.")
    }

    private data class HttpReq(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: String)

    private fun readRequest(input: InputStream): HttpReq? {
        val buf = ByteArrayOutputStream()
        var state = 0
        while (buf.size() < 32_768) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) break
        }
        val lines = String(buf.toByteArray(), StandardCharsets.US_ASCII).split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val parts = lines[0].split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase()
        val raw = parts[1]
        val qIdx = raw.indexOf('?')
        val path = if (qIdx >= 0) raw.substring(0, qIdx) else raw
        val query = mutableMapOf<String, String>()
        if (qIdx >= 0 && qIdx + 1 < raw.length) {
            for (pair in raw.substring(qIdx + 1).split('&')) {
                val eq = pair.indexOf('=')
                if (eq > 0) query[dec(pair.substring(0, eq))] = dec(pair.substring(eq + 1))
            }
        }
        val headers = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val c = lines[i].indexOf(':')
            if (c > 0) headers[lines[i].substring(0, c).trim().lowercase()] = lines[i].substring(c + 1).trim()
        }
        val cl = headers["content-length"]?.toIntOrNull() ?: 0
        if (cl < 0 || cl > 2_200_000) return null
        val body = if (cl > 0) {
            val arr = ByteArray(cl)
            var off = 0
            while (off < cl) {
                val n = input.read(arr, off, cl - off)
                if (n < 0) break
                off += n
            }
            String(arr, 0, off, StandardCharsets.UTF_8)
        } else ""
        return HttpReq(method, path, query, headers, body)
    }

    private fun writeJson(out: OutputStream, status: Int, body: JSONObject) =
        writeResponse(out, status, "application/json; charset=utf-8", body.toString())

    private fun writeResponse(out: OutputStream, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val reason = when (status) { 200 -> "OK"; 201 -> "Created"; 202 -> "Accepted"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"; 422 -> "Unprocessable Entity"; 502 -> "Bad Gateway"; 503 -> "Service Unavailable"; else -> "Error" }
        val head = "HTTP/1.1 $status $reason\r\nContent-Type: $contentType\r\nCache-Control: no-store\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(StandardCharsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    companion object {
        private fun dec(v: String): String = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
        private fun escapeHtml(v: String): String = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}
