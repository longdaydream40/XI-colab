package app.xicolab.studio.local

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64 as JavaBase64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class LocalColabAssignment(val endpoint: String, val proxyUrl: String, val proxyToken: String)

/**
 * Native Kotlin Google Colab wire client matching google-colab-cli 0.8.0 (zero external dependencies).
 * Includes an RFC 6455 TLS WebSocket client for Jupyter kernel bootstrap & keepalive heartbeats.
 */
class LocalColabClient(
    private val context: Context,
    private val google: LocalGoogleAndDrive
) {
    private val scheduler = Executors.newScheduledThreadPool(2)
    private val keepalives = ConcurrentHashMap<String, ScheduledFuture<*>>()
    private val activeAssignments = ConcurrentHashMap<String, LocalColabAssignment>()

    private fun colabRequest(
        method: String,
        pathAndQuery: String,
        extraHeaders: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 210_000
    ): JSONObject {
        val (token, _) = google.getAccessToken("colab")
        val sep = if ('?' in pathAndQuery) "&" else "?"
        val url = "$COLAB_DOMAIN$pathAndQuery${sep}authuser=0"
        val headers = mutableMapOf(
            "Authorization" to "Bearer $token",
            "Accept" to "application/json",
            "X-Colab-Client-Agent" to "colab-cli"
        )
        headers.putAll(extraHeaders)
        val (status, raw) = LocalGoogleAndDrive.httpCall(method, url, headers, readTimeoutMs = readTimeoutMs)
        if (status == 412) {
            throw LocalProblemException("colab_capacity", "Colab declined the selected runtime; check quota and active instances.", 409)
        }
        if (status == 502 || status == 503 || status == 504) {
            throw LocalProblemException("colab_allocation_503", "Google returned HTTP $status.", status)
        }
        if (status !in 200..299) {
            throw LocalProblemException("colab_allocation_http", "Google Colab returned HTTP $status.", if (status >= 500) status else 502)
        }
        val body = (if (raw.startsWith(XSSI_PREFIX)) raw.substring(XSSI_PREFIX.length) else raw).trim()
        return if (body.isEmpty()) JSONObject() else JSONObject(body)
    }

    fun usage(): JSONObject {
        val res = colabRequest("GET", "/tun/m/ccu-info", readTimeoutMs = 25_000)
        return JSONObject()
            .put("balance", res.optDouble("currentBalance", 0.0))
            .put("units_per_hour", res.optDouble("consumptionRateHourly", 0.0))
            .put("active_assignments", res.optInt("assignmentsCount", 0))
            .put("source", "colab_account")
    }

    fun listAssignments(): List<LocalColabAssignment> {
        val res = colabRequest("GET", "/tun/m/assignments", readTimeoutMs = 25_000)
        val arr = res.optJSONArray("assignments") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { parseAssignment(it) }?.let { add(it) }
            }
        }
    }

    fun lookup(endpoint: String): LocalColabAssignment? =
        listAssignments().firstOrNull { it.endpoint == endpoint }

    fun allocate(sessionId: String, gpu: String, highMemory: Boolean): LocalColabAssignment {
        val path = buildAssignPath(sessionId, gpu, highMemory)
        try {
            val getRes = colabRequest("GET", path, readTimeoutMs = 30_000)
            parseAssignment(getRes)?.let { return it }
            val xsrf = getRes.optStr("token", "")
            if (xsrf.isEmpty()) throw LocalProblemException("colab_allocation_http", "Missing XSRF token from Colab assign endpoint.", 502)
            val postRes = colabRequest("POST", path, mapOf("X-Goog-Colab-Token" to xsrf), readTimeoutMs = 210_000)
            return parseAssignment(postRes)
                ?: throw LocalProblemException("colab_allocation_http", "Unexpected response from Colab assign endpoint.", 502)
        } catch (ex: LocalProblemException) {
            throw ex
        } catch (_: SocketTimeoutException) {
            throw LocalProblemException("colab_allocation_timeout", "Google did not confirm the $gpu allocation in time.", 502)
        } catch (_: IOException) {
            throw LocalProblemException("colab_allocation_connection", "Connection to Google failed during allocation.", 502)
        }
    }

    fun reconcile(sessionId: String, gpu: String, highMemory: Boolean): String? =
        parseAssignment(colabRequest("GET", buildAssignPath(sessionId, gpu, highMemory), readTimeoutMs = 25_000))?.endpoint

    fun release(endpoint: String) {
        if (lookup(endpoint) == null) return
        val path = "/tun/m/unassign/${encPathSegment(endpoint)}"
        val getRes = colabRequest("GET", path, readTimeoutMs = 20_000)
        val xsrf = getRes.optStr("token", "")
        colabRequest("POST", path, mapOf("X-Goog-Colab-Token" to xsrf), readTimeoutMs = 25_000)
        repeat(8) {
            if (lookup(endpoint) == null) return
            Thread.sleep(2000)
        }
        throw LocalProblemException("colab_release_unconfirmed", "Colab has not confirmed release; will retry.", 502)
    }

    fun uploadFile(assignment: LocalColabAssignment, filename: String, contents: ByteArray) {
        val url = "${assignment.proxyUrl}/api/contents/content/${encPathSegment(filename)}?authuser=0&colab-runtime-proxy-token=${LocalGoogleAndDrive.enc(assignment.proxyToken)}"
        val body = JSONObject()
            .put("name", filename)
            .put("path", "content/$filename")
            .put("type", "file")
            .put("format", "base64")
            .put("content", Base64.encodeToString(contents, Base64.NO_WRAP))
            .put("chunk", 1)
        val (status, _) = LocalGoogleAndDrive.httpCall(
            "PUT",
            url,
            mapOf("Content-Type" to "application/json"),
            body.toString().toByteArray(StandardCharsets.UTF_8),
            readTimeoutMs = 45_000
        )
        if (status != 200 && status != 201) {
            throw LocalProblemException("colab_upload_failed", "Runtime rejected bootstrap file $filename (HTTP $status).", 502)
        }
    }

    fun remoteJson(assignment: LocalColabAssignment, filename: String): JSONObject? {
        val url = "${assignment.proxyUrl}/api/contents/content/${encPathSegment(filename)}?authuser=0&colab-runtime-proxy-token=${LocalGoogleAndDrive.enc(assignment.proxyToken)}&content=1"
        val (status, body) = LocalGoogleAndDrive.httpCall("GET", url, readTimeoutMs = 15_000)
        if (status == 404) return null
        if (status != 200) throw LocalProblemException("worker_unreachable", "Worker status could not be read from Colab.", 502)
        val data = JSONObject(body)
        val contentObj = data.optJSONObject("content")
        if (contentObj != null) return contentObj
        var raw = data.optStr("content", "")
        if (data.optStr("format", "").equals("base64", ignoreCase = true)) {
            raw = String(Base64.decode(raw, Base64.DEFAULT), StandardCharsets.UTF_8)
        }
        return JSONObject(raw)
    }

    fun bootstrapWorker(assignment: LocalColabAssignment, startup: JSONObject) {
        val sessionId = startup.getString("session_id")
        val nonce = sessionId.replace("-", "")
        val workerBytes = readBundledWorkerAsset("worker/worker.py")
        val transferBytes = readBundledWorkerAsset("worker/transfer.py")
        val startupBytes = startup.toString().toByteArray(StandardCharsets.UTF_8)

        var lastErr: Exception? = null
        for (attempt in 0 until 6) {
            try {
                uploadFile(assignment, "xicolab-$nonce-worker.py", workerBytes)
                lastErr = null
                break
            } catch (ex: Exception) {
                lastErr = ex
                Thread.sleep(1500L * (attempt + 1))
            }
        }
        if (lastErr != null) throw lastErr
        uploadFile(assignment, "xicolab-$nonce-transfer.py", transferBytes)
        uploadFile(assignment, "xicolab-$nonce-startup.json", startupBytes)

        val launch = buildString {
            append("import os, shutil, subprocess, sys\n")
            append("from pathlib import Path\n")
            append("root = Path('/content/xicolab-$nonce')\n")
            append("root.mkdir(mode=0o700, exist_ok=False)\n")
            append("for name in ('worker.py', 'transfer.py', 'startup.json'):\n")
            append("    target = root / name\n")
            append("    shutil.move('/content/xicolab-$nonce-' + name, target)\n")
            append("    target.chmod(0o600)\n")
            append("with (root / 'startup.log').open('wb') as log:\n")
            append("    subprocess.Popen([sys.executable, str(root / 'worker.py')], cwd=root, start_new_session=True,\n")
            append("                     stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL)\n")
        }
        if (!executeKernelSnippet(assignment, launch)) {
            throw LocalProblemException("worker_bootstrap_failed", "Colab kernel could not start the worker.", 502)
        }
        touchKeepalive(sessionId, assignment)
    }

    fun touchKeepalive(sessionId: String, assignment: LocalColabAssignment) {
        activeAssignments[sessionId] = assignment
        keepalives.computeIfAbsent(sessionId) {
            scheduler.scheduleWithFixedDelay({
                val cur = activeAssignments[sessionId] ?: return@scheduleWithFixedDelay
                runCatching {
                    colabRequest("GET", "/tun/m/${encPathSegment(cur.endpoint)}/keep-alive/", mapOf("X-Colab-Tunnel" to "Google"), readTimeoutMs = 15_000)
                }
                runCatching { executeKernelSnippet(cur, "_xicolab_hb = 1") }
            }, 25, 30, TimeUnit.SECONDS)
        }
    }

    fun stopKeepalive(sessionId: String? = null) {
        if (sessionId == null) {
            activeAssignments.clear()
            keepalives.values.forEach { it.cancel(true) }
            keepalives.clear()
        } else {
            activeAssignments.remove(sessionId)
            keepalives.remove(sessionId)?.cancel(true)
        }
    }

    fun shutdown() {
        stopKeepalive(null)
        scheduler.shutdownNow()
    }

    private fun resolveKernelId(assignment: LocalColabAssignment): String? {
        val qs = "?authuser=0&colab-runtime-proxy-token=${LocalGoogleAndDrive.enc(assignment.proxyToken)}"
        val headers = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json",
            "X-Colab-Client-Agent" to "vscode",
            "X-Colab-Runtime-Proxy-Token" to assignment.proxyToken,
            "Authorization" to "Bearer ${assignment.proxyToken}"
        )
        val (gStatus, gBody) = LocalGoogleAndDrive.httpCall("GET", "${assignment.proxyUrl}/api/kernels$qs", headers, readTimeoutMs = 12_000)
        if (gStatus == 200 && gBody.trim().startsWith("[")) {
            val arr = JSONArray(gBody)
            if (arr.length() > 0) {
                arr.optJSONObject(0)?.optStr("id", "")?.takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        val (pStatus, pBody) = LocalGoogleAndDrive.httpCall(
            "POST",
            "${assignment.proxyUrl}/api/kernels$qs",
            headers,
            """{"name":"python3"}""".toByteArray(StandardCharsets.UTF_8),
            readTimeoutMs = 15_000
        )
        if (pStatus == 200 || pStatus == 201) {
            return JSONObject(pBody).optStr("id", "").takeIf { it.isNotEmpty() }
        }
        return null
    }

    /**
     * Minimal RFC 6455 TLS WebSocket client for Jupyter execute_request on Colab Runtime Proxy.
     */
    private fun executeKernelSnippet(assignment: LocalColabAssignment, code: String): Boolean {
        val kernelId = resolveKernelId(assignment) ?: return false
        val session = UUID.randomUUID().toString().replace("-", "")
        val uri = URI.create(assignment.proxyUrl)
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return false
        val port = if (uri.port > 0) uri.port else 443
        val path = "/api/kernels/${encPathSegment(kernelId)}/channels?session_id=$session&token=${LocalGoogleAndDrive.enc(assignment.proxyToken)}&colab-runtime-proxy-token=${LocalGoogleAndDrive.enc(assignment.proxyToken)}&authuser=0"

        val raw = Socket()
        val socket: SSLSocket = try {
            raw.connect(InetSocketAddress(host, port), 8_000)
            (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, port, true) as SSLSocket
        } catch (ex: Exception) {
            runCatching { raw.close() }
            throw ex
        }
        socket.use { sock ->
            sock.soTimeout = 30_000
            sock.sslParameters = sock.sslParameters.apply {
                endpointIdentificationAlgorithm = "HTTPS"
            }
            sock.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, sock.session)) {
                throw LocalProblemException("colab_tls_error", "Colab runtime proxy TLS hostname verification failed.", 502)
            }
            val out = sock.outputStream
            val input = BufferedInputStream(sock.inputStream)
            val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val wsKey = JavaBase64.getEncoder().encodeToString(keyBytes)
            val hostHeader = if (port == 443) host else "$host:$port"
            val handshake = buildString {
                append("GET $path HTTP/1.1\r\n")
                append("Host: $hostHeader\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: $wsKey\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("Origin: ${assignment.proxyUrl}\r\n")
                append("X-Colab-Runtime-Proxy-Token: ${assignment.proxyToken}\r\n")
                append("Authorization: Bearer ${assignment.proxyToken}\r\n")
                append("X-Colab-Client-Agent: vscode\r\n\r\n")
            }
            out.write(handshake.toByteArray(StandardCharsets.US_ASCII))
            out.flush()

            val respHeader = readHttpHeader(input)
            if (!verifyWebSocketHandshake(respHeader, wsKey)) return false

            val msgId = UUID.randomUUID().toString().replace("-", "")
            val msg = JSONObject()
                .put("channel", "shell")
                .put(
                    "header",
                    JSONObject()
                        .put("msg_id", msgId)
                        .put("username", "xicolab")
                        .put("session", session)
                        .put("date", LocalStateStore.utcStamp().replace("+00:00", "Z"))
                        .put("msg_type", "execute_request")
                        .put("version", "5.3")
                )
                .put("parent_header", JSONObject())
                .put("metadata", JSONObject())
                .put(
                    "content",
                    JSONObject()
                        .put("code", code)
                        .put("silent", false)
                        .put("store_history", false)
                        .put("user_expressions", JSONObject())
                        .put("allow_stdin", false)
                        .put("stop_on_error", false)
                )
            writeWsFrame(out, 0x1, msg.toString().toByteArray(StandardCharsets.UTF_8))

            val deadline = System.currentTimeMillis() + 30_000L
            while (System.currentTimeMillis() < deadline) {
                val (opcode, payload) = readWsFrame(input, out) ?: return false
                if (opcode == 0x8) return false
                if (opcode == 0x9) {
                    writeWsFrame(out, 0xA, payload)
                    continue
                }
                if (opcode == 0x1) {
                    val txt = String(payload, StandardCharsets.UTF_8)
                    if (msgId in txt && "\"execute_reply\"" in txt) {
                        val status = runCatching { JSONObject(txt).optJSONObject("content")?.optStr("status") }.getOrNull()
                        runCatching { writeWsFrame(out, 0x8, ByteArray(0)) }
                        return !status.equals("error", ignoreCase = true)
                    }
                }
            }
            return false
        }
    }

    private fun readBundledWorkerAsset(assetPath: String): ByteArray =
        context.applicationContext.assets.open(assetPath).use { it.readBytes() }

    private fun buildAssignPath(sessionId: String, gpu: String, highMemory: Boolean): String {
        val isCpu = gpu.equals("CPU", ignoreCase = true)
        val variant = if (isCpu) "DEFAULT" else "GPU"
        val acc = if (isCpu) "NONE" else gpu.uppercase(Locale.US)
        val transformed = sessionId.replace("-", "_")
        val nbh = transformed + ".".repeat((44 - transformed.length).coerceAtLeast(0))
        val base = "/tun/m/assign?nbh=${LocalGoogleAndDrive.enc(nbh)}&variant=$variant&accelerator=$acc"
        return if (highMemory && !acc.equals("L4", ignoreCase = true)) "$base&shape=hm" else base
    }

    private fun parseAssignment(obj: JSONObject): LocalColabAssignment? = parseAssignmentObject(obj)

    companion object {
        private const val COLAB_DOMAIN = "https://colab.research.google.com"
        private const val XSSI_PREFIX = ")]}'\n"
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_WS_PAYLOAD_BYTES = 4 * 1024 * 1024
        private val COLAB_PROXY_HOST_RX = Regex("^8080-[a-z0-9-]+\\.[a-z0-9-]+\\.prod\\.r\\.colab\\.dev$")

        internal fun encPathSegment(v: String): String =
            URLEncoder.encode(v, "UTF-8").replace("+", "%20")

        internal fun parseAssignmentObject(obj: JSONObject): LocalColabAssignment? {
            val ep = obj.optStr("endpoint", "")
            val proxy = obj.optJSONObject("runtimeProxyInfo") ?: return null
            val url = proxy.optStr("url", "").trimEnd('/')
            val tok = proxy.optStr("token", "")
            if (ep.isEmpty() || url.isEmpty() || tok.isEmpty()) return null
            val uri = runCatching { URI.create(url) }.getOrElse {
                throw LocalProblemException("colab_proxy", "Unexpected Colab runtime proxy endpoint.", 502)
            }
            val h = uri.host?.lowercase(Locale.US)
                ?: throw LocalProblemException("colab_proxy", "Unexpected Colab runtime proxy endpoint.", 502)
            val ok = uri.scheme == "https" &&
                uri.rawUserInfo == null &&
                uri.rawQuery == null &&
                uri.rawFragment == null &&
                (uri.port == -1 || uri.port == 443) && (
                h.endsWith(".google.com") || h.endsWith(".googleusercontent.com") || h.endsWith(".googleapis.com") ||
                    COLAB_PROXY_HOST_RX.matches(h)
                )
            if (!ok) throw LocalProblemException("colab_proxy", "Unexpected Colab runtime proxy endpoint.", 502)
            return LocalColabAssignment(ep, url, tok)
        }

        internal fun computeWsAccept(wsKey: String): String {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest((wsKey + WS_GUID).toByteArray(StandardCharsets.US_ASCII))
            return JavaBase64.getEncoder().encodeToString(digest)
        }

        internal fun verifyWebSocketHandshake(respHeader: String, wsKey: String): Boolean {
            val lines = respHeader.split("\r\n").filter { it.isNotEmpty() }
            if (lines.isEmpty()) return false
            val statusLine = lines[0]
            if (!(statusLine.startsWith("HTTP/1.1 101 ") || statusLine == "HTTP/1.1 101")) return false
            var actualAccept: String? = null
            var upgradeOk = false
            var connectionOk = false
            for (i in 1 until lines.size) {
                val sep = lines[i].indexOf(':')
                if (sep > 0) {
                    val key = lines[i].substring(0, sep).trim().lowercase(Locale.US)
                    val value = lines[i].substring(sep + 1).trim()
                    when (key) {
                        "sec-websocket-accept" -> actualAccept = value
                        "upgrade" -> if (value.split(',').any { it.trim().equals("websocket", ignoreCase = true) }) {
                            upgradeOk = true
                        }
                        "connection" -> if (value.split(',').any { it.trim().equals("upgrade", ignoreCase = true) }) {
                            connectionOk = true
                        }
                    }
                }
            }
            if (!upgradeOk || !connectionOk || actualAccept.isNullOrEmpty()) return false
            return LocalGoogleAndDrive.constantTimeEquals(actualAccept, computeWsAccept(wsKey))
        }

        private fun readHttpHeader(input: InputStream): String {
            val out = ByteArrayOutputStream()
            var state = 0
            while (out.size() < 16_384) {
                val b = input.read()
                if (b < 0) break
                out.write(b)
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
            if (state != 4) {
                throw IOException("Incomplete or oversized HTTP response header during WebSocket handshake.")
            }
            return String(out.toByteArray(), StandardCharsets.US_ASCII)
        }

        private fun writeWsFrame(out: OutputStream, opcode: Int, payload: ByteArray) {
            val mask = ByteArray(4).also { SecureRandom().nextBytes(it) }
            out.write(0x80 or (opcode and 0x0F))
            val len = payload.size
            when {
                len < 126 -> out.write(0x80 or len)
                len <= 65535 -> {
                    out.write(0x80 or 126)
                    out.write((len shr 8) and 0xFF)
                    out.write(len and 0xFF)
                }
                else -> {
                    out.write(0x80 or 127)
                    for (shift in 56 downTo 0 step 8) out.write(((len.toLong() ushr shift) and 0xFFL).toInt())
                }
            }
            out.write(mask)
            val masked = ByteArray(len) { i -> (payload[i].toInt() xor mask[i and 3].toInt()).toByte() }
            out.write(masked)
            out.flush()
        }

        private fun readExact(input: InputStream, n: Int): ByteArray? {
            val buf = ByteArray(n)
            var off = 0
            while (off < n) {
                val r = input.read(buf, off, n - off)
                if (r < 0) return null
                off += r
            }
            return buf
        }

        private data class WsFrame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

        private fun readSingleWsFrame(input: InputStream): WsFrame? {
            val hdr = readExact(input, 2) ?: return null
            val fin = (hdr[0].toInt() and 0x80) != 0
            val opcode = hdr[0].toInt() and 0x0F
            val masked = (hdr[1].toInt() and 0x80) != 0
            var len = (hdr[1].toInt() and 0x7F).toLong()
            if (opcode >= 0x8 && len > 125L) return null
            if (len == 126L) {
                val ext = readExact(input, 2) ?: return null
                len = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
            } else if (len == 127L) {
                val ext = readExact(input, 8) ?: return null
                len = 0L
                for (i in 0 until 8) len = (len shl 8) or (ext[i].toInt().toLong() and 0xFFL)
            }
            if (len < 0L || len > MAX_WS_PAYLOAD_BYTES) return null
            val mask = if (masked) readExact(input, 4) ?: return null else null
            val data = readExact(input, len.toInt()) ?: return null
            if (mask != null) {
                for (i in data.indices) data[i] = (data[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
            return WsFrame(fin, opcode, data)
        }

        internal fun readWsFrame(input: InputStream, out: OutputStream? = null): Pair<Int, ByteArray>? {
            val first = readSingleWsFrame(input) ?: return null
            if (first.opcode >= 0x8) {
                if (!first.fin) return null
                return first.opcode to first.payload
            }
            if (first.opcode == 0x0) return null
            if (first.fin) return first.opcode to first.payload
            val assembled = ByteArrayOutputStream()
            assembled.write(first.payload)
            while (true) {
                val next = readSingleWsFrame(input) ?: return null
                if (next.opcode >= 0x8) {
                    if (!next.fin) return null
                    when (next.opcode) {
                        0x8 -> return 0x8 to next.payload
                        0x9 -> if (out != null) writeWsFrame(out, 0xA, next.payload)
                        else -> Unit
                    }
                    continue
                }
                if (next.opcode != 0x0) return null
                if (assembled.size() + next.payload.size > MAX_WS_PAYLOAD_BYTES) return null
                assembled.write(next.payload)
                if (next.fin) return first.opcode to assembled.toByteArray()
            }
        }
    }
}
