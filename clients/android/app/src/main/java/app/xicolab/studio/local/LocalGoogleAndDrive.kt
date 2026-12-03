package app.xicolab.studio.local

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

internal fun JSONObject.optStr(key: String, default: String = ""): String =
    if (isNull(key)) default else optString(key, default)

internal fun JSONArray.optStr(index: Int, default: String = ""): String =
    if (isNull(index)) default else optString(index, default)

data class LocalOAuthCreds(val clientId: String, val clientSecret: String)

data class LocalHttpResponse(
    val status: Int,
    val body: ByteArray,
    val contentType: String = "",
    val headers: Map<String, String> = emptyMap(),
    val truncated: Boolean = false
) {
    val location: String? get() = headers["location"]
    fun text(): String = String(body, StandardCharsets.UTF_8)
}

/**
 * Two-step Google Drive + Google Colab PKCE OAuth manager and Google Drive API v3 client for Android Local Direct Mode.
 */
class LocalGoogleAndDrive(private val store: LocalStateStore) {
    @Volatile
    var callbackUrl: String = "http://127.0.0.1:8765/google/callback"

    private data class LoginFlow(
        val id: String,
        val state: String,
        val until: Long,
        var step: String = "drive",
        var driveVerifier: String = "",
        var colabVerifier: String = "",
        var colabUrl: String? = null,
        var driveGrant: JSONObject? = null
    )

    private val flowLock = Any()
    private val tokenLock = Any()
    private var flow: LoginFlow? = null

    fun loadDriveOAuthClient(): LocalOAuthCreds? {
        val obj = store.getObject("drive-oauth.json")
        val cid = obj.optStr("client_id", "").trim()
        val sec = obj.optStr("client_secret", "").trim()
        return if (cid.isNotEmpty() && sec.isNotEmpty()) LocalOAuthCreds(cid, sec) else null
    }

    val hasDriveOAuthClient: Boolean get() = loadDriveOAuthClient() != null

    fun saveDriveOAuthFromJson(rawJson: String): LocalOAuthCreds {
        val root = runCatching { JSONObject(rawJson) }.getOrElse {
            throw LocalProblemException("invalid_oauth_json", "Invalid JSON syntax for Google Drive OAuth config.", 422)
        }
        val section = root.optJSONObject("installed") ?: root.optJSONObject("web") ?: root
        val cid = section.optStr("client_id", "").trim()
        val sec = section.optStr("client_secret", "").trim()
        saveDriveOAuthManual(cid, sec)
        return LocalOAuthCreds(cid, sec)
    }

    fun saveDriveOAuthManual(clientId: String, clientSecret: String) {
        val cid = clientId.trim()
        val sec = clientSecret.trim()
        if (cid.isEmpty() || sec.isEmpty()) {
            throw LocalProblemException("invalid_oauth_json", "Both client_id and client_secret are required.", 422)
        }
        if (cid == COLAB_CLIENT.clientId) {
            throw LocalProblemException("invalid_oauth_json", "Use your own Google Cloud Desktop OAuth client for Google Drive.", 422)
        }
        store.putObject("drive-oauth.json", JSONObject().put("client_id", cid).put("client_secret", sec))
    }

    fun clearDriveOAuth() = store.remove("drive-oauth.json")

    fun statusJson(): JSONObject {
        val grants = store.getObject("grants.json")
        val d = grants.optJSONObject("drive")?.optStr("email", "")?.takeIf { it.isNotEmpty() }
        val c = grants.optJSONObject("colab")?.optStr("email", "")?.takeIf { it.isNotEmpty() }
        return JSONObject()
            .put("drive", d ?: JSONObject.NULL)
            .put("colab", c ?: JSONObject.NULL)
    }

    fun beginLogin(): Pair<String, String> {
        val driveClient = loadDriveOAuthClient()
            ?: throw LocalProblemException(
                "oauth_not_configured",
                "Import your Google Drive Desktop OAuth JSON (client_id & client_secret) in Settings first.",
                503
            )
        synchronized(flowLock) {
            val f = LoginFlow(
                id = LocalStateStore.randomUrlSafe(24),
                state = LocalStateStore.randomUrlSafe(32),
                until = nowEpoch() + 900L,
                step = "drive",
                driveVerifier = LocalStateStore.randomUrlSafe(64)
            )
            flow = f
            val url = buildAuthorizeUrl(driveClient.clientId, DRIVE_SCOPES, callbackUrl, f.state, f.driveVerifier, isColab = false)
            return f.id to url
        }
    }

    fun handleDriveCallback(state: String, code: String) {
        val active = synchronized(flowLock) {
            val f = flow
            if (f == null || f.until < nowEpoch() || f.step != "drive" || !constantTimeEquals(f.state, state)) {
                throw LocalProblemException("oauth_invalid_state", "Authorization expired or did not match this sign-in.", 400)
            }
            f.step = "failed"
            f
        }
        if (code.isBlank()) return
        val driveClient = loadDriveOAuthClient()
            ?: throw LocalProblemException("oauth_not_configured", "Drive OAuth client missing.", 503)
        val grant = exchangeCode("drive", driveClient, code, callbackUrl, active.driveVerifier)
        synchronized(flowLock) {
            active.driveGrant = grant
            active.colabVerifier = LocalStateStore.randomUrlSafe(64)
            active.colabUrl = buildAuthorizeUrl(COLAB_CLIENT.clientId, COLAB_SCOPES, COLAB_REDIRECT_URI, active.state, active.colabVerifier, isColab = true)
            active.step = "colab"
        }
    }

    fun submitDriveCallback(loginId: String, callbackUrl: String): JSONObject {
        synchronized(flowLock) {
            val f = flow
            if (f == null || f.until < nowEpoch() || !constantTimeEquals(f.id, loginId)) {
                throw LocalProblemException("oauth_session_missing", "Start a new sign-in.", 404)
            }
            if (f.step == "colab") return loginProgress(loginId)
        }
        val (state, code) = parseDriveCallbackInput(callbackUrl)
        handleDriveCallback(state, code)
        return loginProgress(loginId)
    }

    fun loginProgress(loginId: String): JSONObject = synchronized(flowLock) {
        val f = flow
        if (f == null || f.until < nowEpoch() || !constantTimeEquals(f.id, loginId)) {
            throw LocalProblemException("oauth_session_missing", "Start a new sign-in.", 404)
        }
        JSONObject()
            .put("step", f.step)
            .put("url", if (f.step == "colab") (f.colabUrl ?: JSONObject.NULL) else JSONObject.NULL)
    }

    fun completeLogin(loginId: String, code: String): JSONObject {
        val active = synchronized(flowLock) {
            val f = flow
            if (f == null || f.until < nowEpoch() || !constantTimeEquals(f.id, loginId)) {
                throw LocalProblemException("oauth_session_missing", "Start a new sign-in.", 404)
            }
            if (f.step != "colab" || f.driveGrant == null) {
                throw LocalProblemException("oauth_step", "Complete Drive consent before Colab consent.", 409)
            }
            f.step = "failed"
            f
        }
        val colabGrant = exchangeCode("colab", COLAB_CLIENT, code.trim(), COLAB_REDIRECT_URI, active.colabVerifier)
        val grants = JSONObject()
            .put("drive", active.driveGrant!!)
            .put("colab", colabGrant)
        synchronized(tokenLock) {
            store.putObject("grants.json", grants)
        }
        synchronized(flowLock) {
            if (flow === active) flow = null
        }
        return statusJson()
    }

    fun getAccessToken(service: String): Pair<String, Int> {
        val cachedGrant = store.getObject("grants.json").optJSONObject(service)
        if (cachedGrant != null) {
            val nowFast = nowEpoch()
            val expiresFast = cachedGrant.optLong("expires", 0L)
            val cachedAccess = cachedGrant.optStr("access", "")
            if (expiresFast >= nowFast + 180L && cachedAccess.isNotEmpty()) {
                return cachedAccess to (expiresFast - nowFast).toInt().coerceAtLeast(1)
            }
        }
        return synchronized(tokenLock) {
            val grants = store.getObject("grants.json")
            val grant = grants.optJSONObject(service)
                ?: throw LocalProblemException("google_sign_in_required", "Complete $service authorization.", 401)
            val client = if (service == "drive") {
                loadDriveOAuthClient() ?: throw LocalProblemException("oauth_not_configured", "Drive OAuth client missing.", 401)
            } else {
                COLAB_CLIENT
            }
            val now = nowEpoch()
            val expires = grant.optLong("expires", 0L)
            val currentAccess = grant.optStr("access", "")
            if (expires < now + 180L || currentAccess.isEmpty()) {
                val refresh = grant.optStr("refresh", "")
                val payload = exchangeToken(
                    service,
                    client,
                    mapOf("grant_type" to "refresh_token", "refresh_token" to refresh)
                )
                val access = payload.optStr("access_token", "")
                val expiresIn = payload.optInt("expires_in", 0)
                if (access.isEmpty() || expiresIn < 1) {
                    throw LocalProblemException("google_unavailable", "Google token service returned invalid data.", 502)
                }
                val latestGrants = store.getObject("grants.json")
                val latestGrant = latestGrants.optJSONObject(service) ?: grant
                val refreshedAt = nowEpoch()
                latestGrant.put("access", access)
                latestGrant.put("expires", refreshedAt + expiresIn)
                payload.optStr("refresh_token", "").takeIf { it.isNotEmpty() }?.let { latestGrant.put("refresh", it) }
                latestGrants.put(service, latestGrant)
                store.putObject("grants.json", latestGrants)
                return@synchronized access to expiresIn
            }
            return@synchronized currentAccess to (expires - now).toInt().coerceAtLeast(1)
        }
    }

    private fun exchangeCode(
        name: String,
        client: LocalOAuthCreds,
        code: String,
        redirectUri: String,
        verifier: String
    ): JSONObject {
        val payload = exchangeToken(
            name,
            client,
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to redirectUri,
                "code_verifier" to verifier
            )
        )
        val access = payload.optStr("access_token", "")
        val refresh = payload.optStr("refresh_token", "")
        val expiresIn = payload.optInt("expires_in", 0)
        val granted = parseScopes(payload.optStr("scope", ""))
        val minimum = if (name == "drive") {
            DRIVE_SCOPES_SET - "openid"
        } else {
            COLAB_SCOPES_SET - setOf("openid", PROFILE_SCOPE)
        }
        if (access.isEmpty() || expiresIn < 1 || refresh.isEmpty() || !granted.containsAll(minimum)) {
            throw LocalProblemException("google_scopes_missing", "Consent did not grant offline access and the required $name scopes.", 403)
        }
        val (status, body) = httpCall("GET", USERINFO_URL, mapOf("Authorization" to "Bearer $access"))
        if (status != 200) throw LocalProblemException("google_identity_unavailable", "Could not verify Google account identity.", 502)
        val userObj = runCatching { JSONObject(body) }.getOrElse {
            throw LocalProblemException("google_identity_unavailable", "Could not verify Google account identity.", 502)
        }
        val emailVerified = userObj.optBoolean("email_verified", false)
        val email = userObj.optStr("email", "").trim()
        if (!emailVerified || email.isEmpty()) {
            throw LocalProblemException("google_identity_unavailable", "Google account email is missing or unverified.", 502)
        }
        return JSONObject()
            .put("email", email)
            .put("scopes", JSONArray(granted.sorted()))
            .put("access", access)
            .put("refresh", refresh)
            .put("expires", nowEpoch() + expiresIn)
    }

    private fun exchangeToken(name: String, client: LocalOAuthCreds, params: Map<String, String>): JSONObject {
        val form = buildString {
            val merged = params + mapOf("client_id" to client.clientId, "client_secret" to client.clientSecret)
            merged.entries.forEachIndexed { idx, (k, v) ->
                if (idx > 0) append('&')
                append(enc(k)).append('=').append(enc(v))
            }
        }
        val (status, body) = httpCall(
            "POST",
            TOKEN_URL,
            mapOf("Content-Type" to "application/x-www-form-urlencoded"),
            form.toByteArray(StandardCharsets.UTF_8)
        )
        if (status != 200) {
            throw LocalProblemException("google_grant_rejected", "Google rejected the $name grant; authorize again.", 401)
        }
        val payload = runCatching { JSONObject(body) }.getOrElse {
            throw LocalProblemException("google_unavailable", "Google token service returned invalid data.", 502)
        }
        val access = payload.optStr("access_token", "")
        val expiresIn = payload.optInt("expires_in", 0)
        if (access.isEmpty() || expiresIn < 1) {
            throw LocalProblemException("google_unavailable", "Google token service returned invalid data.", 502)
        }
        val granted = parseScopes(payload.optStr("scope", ""))
        if (name == "drive" && !isDriveScopeIsolated(granted)) {
            throw LocalProblemException("drive_scope_not_isolated", "The Drive grant contains unrelated scopes.", 403)
        }
        return payload
    }

    // --- Google Drive API v3 ---

    private fun driveCall(
        method: String,
        url: String,
        query: Map<String, String?> = emptyMap(),
        contentType: String? = null,
        body: ByteArray? = null
    ): JSONObject {
        val (token, _) = getAccessToken("drive")
        val fullUrl = appendQuery(url, query)
        val headers = mutableMapOf("Authorization" to "Bearer $token")
        if (contentType != null) headers["Content-Type"] = contentType
        val (status, respBody) = httpCall(method, fullUrl, headers, body)
        if (status == 404) throw LocalProblemException("drive_missing", "Drive item does not exist.", 404)
        if (status == 401 || status == 403) throw LocalProblemException("drive_denied", "Drive denied access.", 403)
        if (status !in 200..299) throw LocalProblemException("drive_unavailable", "Google Drive returned HTTP $status.", 502)
        return if (respBody.isBlank()) JSONObject() else JSONObject(respBody)
    }

    fun listFolders(parent: String = "root", page: String? = null): JSONObject {
        val q = "'${escapeLit(parent)}' in parents and trashed = false and mimeType = '$FOLDER_MIME'"
        val res = driveCall(
            "GET",
            DRIVE_FILES_URL,
            mapOf(
                "q" to q,
                "fields" to "nextPageToken,files(id,name,capabilities(canAddChildren))",
                "pageSize" to "100",
                "orderBy" to "name_natural",
                "supportsAllDrives" to "true",
                "includeItemsFromAllDrives" to "true",
                "pageToken" to page
            )
        )
        val items = JSONArray()
        val files = res.optJSONArray("files")
        if (files != null) {
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                items.put(
                    JSONObject()
                        .put("id", f.optStr("id", ""))
                        .put("name", f.optStr("name", ""))
                        .put("writable", f.optJSONObject("capabilities")?.optBoolean("canAddChildren", false) ?: false)
                )
            }
        }
        return JSONObject()
            .put("items", items)
            .put("next_page", res.optStr("nextPageToken", "").ifEmpty { JSONObject.NULL })
    }

    fun resolveFolder(folderId: String, relative: String?, requireWrite: Boolean): JSONObject {
        var item = getDriveMeta(folderId)
        validateFolder(item, false)
        if (!relative.isNullOrBlank()) {
            for (part in relative.split('/').filter { it.isNotEmpty() }) {
                item = matchChild(item.getString("id"), part, isFolder = true)
                    ?: throw LocalProblemException("drive_missing_child", "Drive folder '$part' was not found.", 422)
                validateFolder(item, false)
            }
        }
        validateFolder(item, requireWrite)
        return JSONObject()
            .put("id", item.getString("id"))
            .put("name", item.optStr("name", ""))
            .put("writable", item.optJSONObject("capabilities")?.optBoolean("canAddChildren", false) ?: false)
    }

    fun ensureFolderPath(rootFolderId: String, relative: String?): JSONObject {
        var item = getDriveMeta(rootFolderId)
        validateFolder(item, false)
        if (!relative.isNullOrBlank()) {
            for (part in relative.split('/').filter { it.isNotEmpty() }) {
                val parentId = item.getString("id")
                val existing = matchChild(parentId, part, isFolder = true)
                item = if (existing != null) {
                    existing
                } else {
                    validateFolder(item, true)
                    val payload = JSONObject()
                        .put("name", part)
                        .put("mimeType", FOLDER_MIME)
                        .put("parents", JSONArray().put(parentId))
                    driveCall(
                        "POST",
                        DRIVE_FILES_URL,
                        mapOf("fields" to DRIVE_META_FIELDS, "supportsAllDrives" to "true"),
                        "application/json",
                        payload.toString().toByteArray(StandardCharsets.UTF_8)
                    )
                }
                validateFolder(item, false)
            }
        }
        return JSONObject()
            .put("id", item.getString("id"))
            .put("name", item.optStr("name", ""))
            .put("writable", item.optJSONObject("capabilities")?.optBoolean("canAddChildren", false) ?: false)
    }

    fun listFileNames(folderId: String): Set<String> {
        val names = mutableSetOf<String>()
        var page: String? = null
        repeat(20) {
            val q = "'${escapeLit(folderId)}' in parents and trashed = false and mimeType != '$FOLDER_MIME'"
            val res = driveCall(
                "GET",
                DRIVE_FILES_URL,
                mapOf(
                    "q" to q,
                    "fields" to "nextPageToken,files(name)",
                    "pageSize" to "200",
                    "supportsAllDrives" to "true",
                    "includeItemsFromAllDrives" to "true",
                    "pageToken" to page
                )
            )
            val arr = res.optJSONArray("files")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.optStr("name", "")?.takeIf { it.isNotEmpty() }?.let { names.add(it) }
                }
            }
            page = res.optStr("nextPageToken", "").ifEmpty { null }
            if (page == null) return names
        }
        return names
    }

    fun uploadFile(folderId: String, filename: String, content: ByteArray, contentType: String = "application/json") {
        val existing = matchChild(folderId, filename, isFolder = false)
        if (existing != null) {
            val id = existing.getString("id")
            driveCall(
                "PATCH",
                "$DRIVE_UPLOAD_URL/${encPathSegment(id)}",
                mapOf("uploadType" to "media", "fields" to "id,name", "supportsAllDrives" to "true"),
                contentType,
                content
            )
            return
        }
        val boundary = "xicolab_" + LocalStateStore.randomUrlSafe(12)
        val meta = JSONObject().put("name", filename).put("parents", JSONArray().put(folderId)).toString()
        val out = ByteArrayOutputStream()
        out.write("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n".toByteArray(StandardCharsets.UTF_8))
        out.write("--$boundary\r\nContent-Type: $contentType\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
        out.write(content)
        out.write("\r\n--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8))
        driveCall(
            "POST",
            DRIVE_UPLOAD_URL,
            mapOf("uploadType" to "multipart", "fields" to "id,name", "supportsAllDrives" to "true"),
            "multipart/related; boundary=$boundary",
            out.toByteArray()
        )
    }

    fun archiveEvent(folderId: String, row: JSONObject) {
        val stamp = row.optStr("at", LocalStateStore.utcStamp())
        val date = stamp.take(10).ifEmpty { "unknown-date" }
        val hour = if (stamp.length >= 13) stamp.substring(11, 13) else "00"
        val sessionSeg = row.optStr("session_id", "").ifBlank { "general" }
        val targetDir = ensureFolderPath(folderId, "$date/$hour/$sessionSeg")
        val targetId = targetDir.getString("id")
        val eventName = row.optStr("event", "feedback")
        val archiveId = row.optStr("archive_id", LocalStateStore.randomUrlSafe(12))
        val filename = "$eventName-$archiveId.json"
        if (matchChild(targetId, filename, isFolder = false) != null) return
        uploadFile(targetId, filename, row.toString().toByteArray(StandardCharsets.UTF_8), "application/json")
    }

    fun trashChildFolder(parentId: String, name: String): Boolean {
        val existing = matchChild(parentId, name, isFolder = true) ?: return false
        driveCall(
            "PATCH",
            "$DRIVE_FILES_URL/${encPathSegment(existing.getString("id"))}",
            mapOf("fields" to "id", "supportsAllDrives" to "true"),
            "application/json",
            """{"trashed":true}""".toByteArray(StandardCharsets.UTF_8)
        )
        return true
    }

    fun checkMappings(mappings: JSONObject): JSONObject {
        val folders = mappings.optJSONObject("folders") ?: JSONObject()
        val errors = JSONObject()
        val resolved = JSONObject()
        if (!folders.has("logs")) errors.put("logs", "A writable archive folder is required.")
        val it = folders.keys()
        while (it.hasNext()) {
            val key = it.next()
            val bind = folders.optJSONObject(key) ?: continue
            val fid = bind.optStr("folder_id", "")
            val rel = bind.optStr("relative", "")
            try {
                resolved.put(key, resolveFolder(fid, rel, key in WRITE_CATEGORIES))
            } catch (ex: LocalProblemException) {
                if (ex.status == 401 || ex.status == 502) throw ex
                errors.put(key, ex.message)
            }
        }
        return JSONObject()
            .put("ok", errors.length() == 0)
            .put("folders", resolved)
            .put("errors", errors)
    }

    private fun getDriveMeta(folderId: String): JSONObject =
        driveCall(
            "GET",
            "$DRIVE_FILES_URL/${encPathSegment(folderId)}",
            mapOf("fields" to DRIVE_META_FIELDS, "supportsAllDrives" to "true")
        )

    private fun matchChild(parentId: String, name: String, isFolder: Boolean): JSONObject? {
        val op = if (isFolder) "=" else "!="
        val q = "'${escapeLit(parentId)}' in parents and trashed = false and name = '${escapeLit(name)}' and mimeType $op '$FOLDER_MIME'"
        val res = driveCall(
            "GET",
            DRIVE_FILES_URL,
            mapOf(
                "q" to q,
                "fields" to "files($DRIVE_META_FIELDS)",
                "pageSize" to "2",
                "supportsAllDrives" to "true",
                "includeItemsFromAllDrives" to "true"
            )
        )
        val arr = res.optJSONArray("files")
        return if (arr != null && arr.length() > 0) arr.optJSONObject(0) else null
    }

    private fun validateFolder(item: JSONObject, requireWrite: Boolean) {
        if (item.optBoolean("trashed", false) || item.optStr("mimeType", "") != FOLDER_MIME) {
            throw LocalProblemException("drive_not_folder", "Selected Google Drive item is not an active folder.", 422)
        }
        val canAdd = item.optJSONObject("capabilities")?.optBoolean("canAddChildren", false) ?: false
        if (requireWrite && !canAdd) {
            throw LocalProblemException("drive_read_only", "Selected Drive folder does not allow writes.", 422)
        }
    }

    private fun buildAuthorizeUrl(
        clientId: String,
        scopes: List<String>,
        redirectUri: String,
        state: String,
        verifier: String,
        isColab: Boolean
    ): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        val challenge = Base64.encodeToString(hash, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val q = linkedMapOf<String, String?>(
            "client_id" to clientId,
            "response_type" to "code",
            "access_type" to "offline",
            "prompt" to "select_account consent",
            "state" to state,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "scope" to scopes.joinToString(" "),
            "redirect_uri" to redirectUri
        )
        if (isColab) q["token_usage"] = "remote"
        return appendQuery(AUTH_URL, q)
    }

    companion object {
        private const val AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        private const val USERINFO_URL = "https://openidconnect.googleapis.com/v1/userinfo"
        private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
        private const val DRIVE_META_FIELDS = "id,name,mimeType,trashed,size,sha256Checksum,capabilities(canListChildren,canAddChildren,canDownload)"
        private const val COLAB_REDIRECT_URI = "https://sdk.cloud.google.com/applicationdefaultauthcode.html"
        private const val EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
        private const val PROFILE_SCOPE = "https://www.googleapis.com/auth/userinfo.profile"
        private const val DEFAULT_MAX_HTTP_BYTES = 4 * 1024 * 1024
        private val WRITE_CATEGORIES = setOf("logs", "input", "output", "workflows")

        // Public Apache-2.0 OAuth client shipped in google-colab-cli 0.8.0
        private val COLAB_CLIENT = LocalOAuthCreds(
            "764086051850-6qr4p6gpi6hn506pt8ejuq83di341hur.apps.googleusercontent.com",
            "d-FL95Q19q7MQmFpd7hHD0Ty"
        )
        private val DRIVE_SCOPES = listOf(
            "https://www.googleapis.com/auth/drive",
            EMAIL_SCOPE,
            "openid"
        )
        private val DRIVE_SCOPES_SET = DRIVE_SCOPES.toSet()
        private val COLAB_SCOPES = listOf(
            "https://www.googleapis.com/auth/cloud-platform",
            "https://www.googleapis.com/auth/colaboratory",
            "https://www.googleapis.com/auth/drive.file",
            EMAIL_SCOPE,
            PROFILE_SCOPE,
            "openid"
        )
        private val COLAB_SCOPES_SET = COLAB_SCOPES.toSet()

        internal fun parseScopes(rawScope: String): Set<String> {
            if (rawScope.isBlank()) return emptySet()
            return rawScope.trim().split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
                .map {
                    when (it) {
                        "email" -> EMAIL_SCOPE
                        "profile" -> PROFILE_SCOPE
                        else -> it
                    }
                }
                .toSet()
        }

        internal fun isDriveScopeIsolated(granted: Set<String>): Boolean =
            (granted - DRIVE_SCOPES_SET).isEmpty()

        fun nowEpoch(): Long = System.currentTimeMillis() / 1000L
        fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")
        fun encPathSegment(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        fun escapeLit(v: String): String = v.replace("\\", "\\\\").replace("'", "\\'")
        fun constantTimeEquals(a: String, b: String): Boolean =
            MessageDigest.isEqual(a.toByteArray(StandardCharsets.UTF_8), b.toByteArray(StandardCharsets.UTF_8))

        fun appendQuery(url: String, query: Map<String, String?>): String {
            val qs = query.entries.filter { it.value != null }.joinToString("&") { "${enc(it.key)}=${enc(it.value!!)}" }
            if (qs.isEmpty()) return url
            return if ('?' in url) "$url&$qs" else "$url?$qs"
        }

        internal fun readBoundedWithTruncation(
            stream: InputStream,
            maxBytes: Int,
            truncateOnLimit: Boolean = false
        ): Pair<ByteArray, Boolean> {
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > maxBytes - total) {
                        if (truncateOnLimit) {
                            val keep = (maxBytes - total).coerceAtLeast(0)
                            if (keep > 0) out.write(buf, 0, keep)
                            return out.toByteArray() to true
                        }
                        throw LocalProblemException("response_too_large", "Remote response exceeded size limit.", 422)
                    }
                    out.write(buf, 0, n)
                    total += n
                }
                return out.toByteArray() to false
            }
        }

        internal fun readBounded(stream: InputStream, maxBytes: Int): ByteArray =
            readBoundedWithTruncation(stream, maxBytes, truncateOnLimit = false).first

        fun httpCallRaw(
            method: String,
            urlStr: String,
            headers: Map<String, String> = emptyMap(),
            body: ByteArray? = null,
            readTimeoutMs: Int = 35_000,
            maxBytes: Int = DEFAULT_MAX_HTTP_BYTES,
            truncateOnLimit: Boolean = false
        ): LocalHttpResponse {
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 8_000
                conn.readTimeout = readTimeoutMs
                if (method == "PATCH") {
                    conn.requestMethod = "POST"
                    conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
                } else {
                    conn.requestMethod = method
                }
                for ((k, v) in headers) conn.setRequestProperty(k, v)
                if (body != null) {
                    conn.doOutput = true
                    conn.setFixedLengthStreamingMode(body.size)
                    conn.outputStream.use { it.write(body) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val (bytes, truncated) = if (stream != null) {
                    readBoundedWithTruncation(stream, maxBytes, truncateOnLimit)
                } else {
                    ByteArray(0) to false
                }
                val respHeaders = mutableMapOf<String, String>()
                conn.headerFields?.forEach { (k, vals) ->
                    if (k != null && !vals.isNullOrEmpty()) {
                        respHeaders[k.lowercase(Locale.US)] = vals.first()
                    }
                }
                return LocalHttpResponse(code, bytes, respHeaders["content-type"].orEmpty(), respHeaders, truncated)
            } finally {
                conn.disconnect()
            }
        }

        fun httpCall(
            method: String,
            urlStr: String,
            headers: Map<String, String> = emptyMap(),
            body: ByteArray? = null,
            readTimeoutMs: Int = 35_000,
            maxBytes: Int = DEFAULT_MAX_HTTP_BYTES
        ): Pair<Int, String> {
            val resp = httpCallRaw(method, urlStr, headers, body, readTimeoutMs, maxBytes)
            return resp.status to resp.text()
        }

        private val OAUTH_STATE_REGEX = Regex("^[A-Za-z0-9_-]{20,100}$")

        fun parseDriveCallbackInput(raw: String): Pair<String, String> {
            val text = raw.trim()
            if (text.isEmpty() || text.length > 8192) {
                throw LocalProblemException(
                    "oauth_invalid_callback",
                    "Paste the full browser callback URL containing state and code parameters.",
                    422
                )
            }
            val query = if (text.contains("://")) {
                val uri = try {
                    URI(text)
                } catch (_: Exception) {
                    throw LocalProblemException(
                        "oauth_invalid_callback",
                        "Paste the full browser callback URL containing state and code parameters.",
                        422
                    )
                }
                val scheme = uri.scheme?.lowercase(Locale.US)
                if ((scheme != "http" && scheme != "https") || uri.rawQuery.isNullOrBlank()) {
                    throw LocalProblemException(
                        "oauth_invalid_callback",
                        "Paste the full browser callback URL containing state and code parameters.",
                        422
                    )
                }
                uri.rawQuery
            } else {
                val idx = text.indexOf('?')
                (if (idx >= 0) text.substring(idx + 1) else text).trimStart('?')
            }
            var state: String? = null
            var code: String? = null
            var err: String? = null
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                val k = URLDecoder.decode(if (eq >= 0) pair.substring(0, eq) else pair, "UTF-8")
                val v = if (eq >= 0) URLDecoder.decode(pair.substring(eq + 1), "UTF-8").trim() else ""
                when (k) {
                    "error" -> if (v.isNotEmpty()) err = v
                    "state" -> if (state == null) state = v
                    "code" -> if (code == null) code = v
                }
            }
            if (!err.isNullOrEmpty()) {
                throw LocalProblemException(
                    "google_grant_rejected",
                    "Google Drive authorization was canceled or denied. Start sign-in again.",
                    400
                )
            }
            if (state.isNullOrEmpty() || !OAUTH_STATE_REGEX.matches(state) || code.isNullOrEmpty() || code.length > 4096) {
                throw LocalProblemException(
                    "oauth_invalid_callback",
                    "Paste the full browser callback URL containing state and code parameters.",
                    422
                )
            }
            return state to code
        }
    }
}
