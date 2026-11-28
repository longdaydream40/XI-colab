package app.xicolab.studio.local

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native Kotlin Controller for Android Local Direct Mode:
 * multi-session Colab lifecycle, 503 auto-retry, hourly Drive token relay, smart downloads,
 * plugin protocol (inspect/install/toggle/update/uninstall/deploy), and Plan B ComfyUI hot-reload.
 */
class LocalControllerEngine(
    val store: LocalStateStore,
    val google: LocalGoogleAndDrive,
    val colab: LocalColabClient
) {
    @Volatile
    var devMode: Boolean = false
    @Volatile
    var onActiveSessionsChanged: ((Int) -> Unit)? = null

    private val lock = Any()
    private val bgPool = Executors.newCachedThreadPool()
    private val monitor = Executors.newSingleThreadScheduledExecutor()
    private val tickBusy = AtomicBoolean(false)
    private val inProgress = ConcurrentHashMap<String, Boolean>()
    private val nextDriveRefresh = ConcurrentHashMap<String, Long>()
    private val pluginJobs = ConcurrentHashMap<String, JSONObject>()
    private val pluginCancelled = ConcurrentHashMap<String, AtomicBoolean>()
    private var usageCache: JSONObject? = null
    private var usageAt: Long = 0L

    init {
        monitor.scheduleWithFixedDelay({
            runCatching { tick() }
        }, 4, 4, TimeUnit.SECONDS)
    }

    fun capabilitiesJson(): JSONObject = JSONObject()
        .put("gpu_choices", JSONArray(ALL_GPUS))
        .put("model_categories", JSONArray(ALL_MODEL_CATEGORIES))
        .put("download_sources", JSONArray(listOf("auto", "direct", "huggingface", "civitai")))
        .put("download_filename_defaults", true)
        .put("optional_preflight", true)
        .put("cpu_download_mode", true)
        .put("smart_downloads", true)
        .put("plugin_protocol", 1)
        .put("hot_reload", true)
        .put("dev_mode", devMode)
        .put("local_direct_mode", true)
        .put("max_parallel_sessions", MAX_PARALLEL_SESSIONS)

    fun stateJson(): JSONObject {
        val secrets = store.getObject("download-secrets.json")
        val pState = pluginsListJson()
        return JSONObject()
            .put("session", publicSessionJson(null))
            .put("sessions", allPublicSessionsJson())
            .put("google", google.statusJson())
            .put("usage", usage(force = false))
            .put(
                "secrets_configured",
                JSONObject()
                    .put("civitai_key", secrets.optString("civitai_key", "").isNotEmpty())
                    .put("huggingface_token", secrets.optString("huggingface_token", "").isNotEmpty())
            )
            .put("mappings", getMappings())
            .put("plugins", pState.getJSONArray("items"))
            .put("plugin_conflicts", pState.getJSONArray("conflicts"))
            .put("plugin_deploy", pState.opt("active_job") ?: JSONObject.NULL)
            .put("archive_pending", 0)
            .put("drive_oauth_configured", google.hasDriveOAuthClient)
            .put("server_time", LocalStateStore.utcStamp())
    }

    fun usage(force: Boolean): JSONObject {
        if (google.statusJson().isNull("colab")) {
            return JSONObject().put("balance", JSONObject.NULL).put("units_per_hour", JSONObject.NULL).put("active_assignments", 0).put("stale", true)
        }
        val now = LocalGoogleAndDrive.nowEpoch()
        if (!force && usageCache != null && now - usageAt < 45L) {
            return JSONObject(usageCache!!.toString())
        }
        return runCatching {
            val fresh = colab.usage().put("at", now).put("stale", false)
            usageCache = fresh
            usageAt = now
            JSONObject(fresh.toString())
        }.getOrElse {
            usageCache?.let { JSONObject(it.toString()).put("stale", true) }
                ?: JSONObject().put("balance", JSONObject.NULL).put("units_per_hour", JSONObject.NULL).put("active_assignments", 0).put("stale", true)
        }
    }

    fun getMappings(): JSONObject {
        val m = store.getObject("mappings.json")
        if (!m.has("folders")) m.put("folders", JSONObject())
        if (!m.has("required_nodes")) m.put("required_nodes", JSONArray())
        if (!m.has("required_models")) m.put("required_models", JSONObject())
        return m
    }

    fun saveMappings(body: JSONObject): JSONObject {
        requireInactive()
        store.putObject("mappings.json", body)
        return getMappings()
    }

    fun updateSecrets(body: JSONObject): JSONObject {
        val cur = store.getObject("download-secrets.json")
        for (k in listOf("civitai_key", "huggingface_token")) {
            if (!body.has(k)) continue
            val v = if (body.isNull(k)) "" else body.optString(k, "").trim()
            if (v.isEmpty()) cur.remove(k) else cur.put(k, v)
        }
        store.putObject("download-secrets.json", cur)
        return JSONObject()
            .put("civitai_key", cur.optString("civitai_key", "").isNotEmpty())
            .put("huggingface_token", cur.optString("huggingface_token", "").isNotEmpty())
    }

    fun preflight(): JSONObject {
        val res = google.checkMappings(getMappings())
        res.put("id", UUID.randomUUID().toString())
        res.put("expires", LocalGoogleAndDrive.nowEpoch() + 600L)
        return res
    }

    fun requireInactive() {
        val sessions = loadSessions()
        val it = sessions.keys()
        while (it.hasNext()) {
            val sid = it.next()
            val phase = sessions.optJSONObject(sid)?.optString("phase", "idle") ?: "idle"
            if (phase in ACTIVE_PHASES || inProgress.containsKey(sid)) {
                throw LocalProblemException("session_active", "Stop active instances before changing this setting.", 409)
            }
        }
    }

    fun activeSessionCount(): Int {
        val sessions = loadSessions()
        var count = 0
        val it = sessions.keys()
        while (it.hasNext()) {
            val phase = sessions.optJSONObject(it.next())?.optString("phase", "idle") ?: "idle"
            if (phase in ACTIVE_PHASES) count++
        }
        return count
    }

    fun startSession(req: JSONObject): JSONObject {
        val gs = google.statusJson()
        if (gs.isNull("drive") || gs.isNull("colab")) {
            throw LocalProblemException("google_auth_required", "Authorize Google Drive and Colab in Settings first.", 401)
        }
        val mappings = getMappings()
        if (mappings.optJSONObject("folders")?.has("logs") != true) {
            throw LocalProblemException("mappings_incomplete", "Configure a writable logs Drive folder first.", 422)
        }
        val gpu = req.optString("gpu", "L4").trim().uppercase()
        if (gpu !in ALL_GPUS) throw LocalProblemException("validation_error", "Unsupported GPU: $gpu", 422)
        val highMem = req.optBoolean("high_memory", false)
        val idleMin = req.optInt("idle_minutes", 30).coerceIn(5, 120)
        val maxMin = req.optInt("max_runtime_minutes", 240).coerceIn(20, 720)
        val sid = UUID.randomUUID().toString()

        val session = synchronized(lock) {
            val sessions = loadSessions()
            if (activeSessionCount() >= MAX_PARALLEL_SESSIONS) {
                throw LocalProblemException("too_many_sessions", "Maximum concurrent instances reached.", 409)
            }
            JSONObject()
                .put("id", sid)
                .put("phase", "queued")
                .put("detail", "preflight_recheck")
                .put("mode", if (gpu == "CPU") "download_only" else "comfyui")
                .put("gpu", gpu)
                .put("high_memory", highMem)
                .put("progress", 0)
                .put("idle_minutes", idleMin)
                .put("max_runtime_minutes", maxMin)
                .put("password", LocalStateStore.randomUrlSafe(27))
                .put("worker_key", LocalStateStore.randomUrlSafe(36))
                .put("created_at", LocalStateStore.utcStamp())
                .put("updated_at", LocalStateStore.utcStamp())
                .put("at", LocalGoogleAndDrive.nowEpoch())
                .put("tasks", JSONObject())
                .put("mounts", JSONArray())
                .put("events", JSONArray())
                .also {
                    sessions.put(sid, it)
                    saveSessions(sessions)
                    inProgress[sid] = true
                }
        }
        notifyActiveChanged()
        store.appendEvent(sid, "session_queued", JSONObject().put("gpu", gpu))
        bgPool.execute { launchSession(sid, mappings) }
        return publicSessionJson(session)
    }

    private fun launchSession(sid: String, mappings: JSONObject) {
        try {
            val cur = getSession(sid) ?: return
            val gpu = cur.getString("gpu")
            val isCpu = gpu == "CPU"
            val highMem = cur.optBoolean("high_memory", false)

            val check = google.checkMappings(mappings)
            if (!check.optBoolean("ok", false)) {
                throw LocalProblemException("preflight_failed", "Drive folder check failed.", 409)
            }
            val folders = check.getJSONObject("folders")
            updateSession(sid, null) { it.put("folders", JSONObject(folders.toString())) }

            if (!isCpu) {
                val u = usage(force = true)
                if (u.optDouble("balance", 0.0) <= 0.0) {
                    throw LocalProblemException("compute_units_required", "GPU ComfyUI requires positive Colab compute units.", 409)
                }
            }

            updateSession(sid, "allocating") {
                it.put("detail", "requesting_selected_gpu")
                it.put("progress", 4)
                it.put("allocation_attempted", true)
                it.put("allocation_at", LocalGoogleAndDrive.nowEpoch())
            }

            val delays = intArrayOf(5, 10, 16)
            var assignment: LocalColabAssignment? = null
            for (attempt in 0..delays.size) {
                try {
                    assignment = colab.allocate(sid, gpu, highMem)
                    break
                } catch (ex: LocalProblemException) {
                    if (ex.code == "colab_allocation_503" && attempt < delays.size) {
                        updateSession(sid, "allocating") {
                            it.put("detail", "retrying_allocation")
                            it.put("retry_attempt", attempt + 1)
                        }
                        Thread.sleep(delays[attempt] * 1000L)
                    } else throw ex
                }
            }
            val assigned = assignment ?: throw LocalProblemException("colab_allocation_503", "Colab could not allocate runtime.", 503)

            updateSession(sid, "booting") {
                it.put("detail", "uploading_worker")
                it.put("endpoint", assigned.endpoint)
                it.put("progress", 8)
                it.put("booted_at", LocalGoogleAndDrive.nowEpoch())
            }

            val (driveAccess, driveLife) = google.getAccessToken("drive")
            nextDriveRefresh[sid] = LocalGoogleAndDrive.nowEpoch() + (driveLife - 180).coerceAtLeast(30)

            val latest = getSession(sid)!!
            val pluginPlan = compilePluginPlan(mappings)
            val startup = JSONObject()
                .put("session_id", sid)
                .put("gpu", gpu)
                .put("idle_minutes", latest.getInt("idle_minutes"))
                .put("max_runtime_minutes", latest.getInt("max_runtime_minutes"))
                .put("folders", JSONObject(folders.toString()))
                .put("worker_key", latest.getString("worker_key"))
                .put("password", latest.getString("password"))
                .put("broker_url", "")
                .put("broker_token", LocalStateStore.randomUrlSafe(45))
                .put("drive_access", JSONObject().put("access_token", driveAccess).put("expires_at", LocalGoogleAndDrive.nowEpoch() + driveLife))
                .put("model_kinds", JSONArray(ALL_MODEL_CATEGORIES))
                .put("required_nodes", pluginPlan.getJSONArray("required_nodes"))
                .put("required_models", mappings.optJSONObject("required_models") ?: JSONObject())
                .put("plugin_nodes", pluginPlan.getJSONArray("custom_nodes"))
                .put("plugin_extra_pip", pluginPlan.getJSONArray("extra_pip"))
                .put("plugin_comfy_commit", pluginPlan.opt("comfy_commit") ?: JSONObject.NULL)
                .put("plugin_comfy_settings", pluginPlan.getJSONObject("comfy_settings"))
                .put("plugin_preload_models", pluginPlan.getJSONObject("preload_models"))
                .put("dev_mode", devMode)
                .put("bundle_sha256", mappings.opt("bundle_sha256") ?: JSONObject.NULL)
                .put("requirements_sha256", mappings.opt("requirements_sha256") ?: JSONObject.NULL)
                .put("download_limit", 100L * 1024L * 1024L * 1024L)

            colab.bootstrapWorker(assigned, startup)
        } catch (ex: Exception) {
            colab.stopKeepalive(sid)
            val code = if (ex is LocalProblemException) ex.code else "colab_bootstrap_or_allocate_failed"
            val attempted = getSession(sid)?.optBoolean("allocation_attempted", false) ?: false
            updateSession(sid, if (attempted) "release_pending" else "failed") {
                it.put("detail", code)
                it.put("reason", "startup_failed")
                it.put("error", ex.message ?: "Startup failed")
            }
            store.appendEvent(sid, "session_failed", JSONObject().put("detail", code).put("error", ex.message))
        } finally {
            inProgress.remove(sid)
            notifyActiveChanged()
        }
    }

    private fun tick() {
        if (!tickBusy.compareAndSet(false, true)) return
        try {
            val sessions = loadSessions()
            val activeIds = mutableListOf<String>()
            val it = sessions.keys()
            while (it.hasNext()) {
                val sid = it.next()
                val phase = sessions.optJSONObject(sid)?.optString("phase", "idle") ?: "idle"
                if (phase in ACTIVE_PHASES) activeIds.add(sid)
            }
            for (sid in activeIds) tickOne(sid)
        } finally {
            tickBusy.set(false)
        }
    }

    private fun tickOne(sid: String) {
        if (inProgress.containsKey(sid)) return
        val cur = getSession(sid) ?: return
        val phase = cur.optString("phase", "idle")
        if (phase == "stopping" || phase == "release_pending") {
            releaseOne(sid, cur)
            return
        }
        if (phase != "booting" && phase != "running") return
        val ep = cur.optString("endpoint", "")
        if (ep.isEmpty()) return
        runCatching {
            val assignment = colab.lookup(ep)
            if (assignment == null) {
                colab.stopKeepalive(sid)
                updateSession(sid, if (phase == "booting") "failed" else "stopped") {
                    it.put("detail", "colab_assignment_ended")
                    it.put("release_confirmed", true)
                    it.put("url", JSONObject.NULL)
                }
                notifyActiveChanged()
                return
            }
            colab.touchKeepalive(sid, assignment)
            val now = LocalGoogleAndDrive.nowEpoch()
            if ((nextDriveRefresh[sid] ?: 0L) <= now) {
                val (acc, life) = google.getAccessToken("drive")
                val payload = JSONObject().put("access_token", acc).put("expires_at", now + life)
                colab.uploadFile(assignment, "xicolab-${sid.replace("-", "")}-drive.json", payload.toString().toByteArray(StandardCharsets.UTF_8))
                nextDriveRefresh[sid] = now + (life - 180).coerceAtLeast(30)
            }
            val status = colab.remoteJson(assignment, "xicolab-${sid.replace("-", "")}-status.json") ?: return
            if (kotlin.math.abs(now - status.optLong("updated_at", 0L)) > 100L) return
            val wState = status.optString("state", "booting")
            val incomingUrl = status.optString("url", "")
            val publish = wState == "running" && WORKBENCH_RX.matches(incomingUrl)
            val verified = publish && (
                (phase == "running" && cur.optString("url", "") == incomingUrl) ||
                    isWorkbenchReachable(incomingUrl, cur.optString("password", ""))
                )
            if (wState == "failed") {
                colab.stopKeepalive(sid)
                updateSession(sid, "release_pending") {
                    it.put("detail", "worker_failed")
                    it.put("reason", "startup_failed")
                    it.put("error", status.optString("error", "Worker failed."))
                }
                return
            }
            val nextPhase = when {
                verified -> "running"
                wState == "draining" || wState == "drained" -> "stopping"
                else -> "booting"
            }
            updateSession(sid, nextPhase) { s ->
                s.put("detail", if (verified) status.optString("detail", "ready") else if (publish) "waiting_public_tunnel" else status.optString("detail", "booting"))
                s.put("progress", if (verified) 100 else if (publish) 94 else status.optInt("progress", 10))
                for (k in listOf("busy", "queue_running", "queue_pending", "idle_seconds", "health", "flush", "gpu_name", "mode", "mounts", "tasks", "events")) {
                    if (status.has(k) && !status.isNull(k)) s.put(k, status.get(k))
                }
                if (verified) { s.put("url", incomingUrl); s.put("error", JSONObject.NULL) }
                if (nextPhase == "stopping") { s.put("stop_deadline", now + 75L); s.put("drain_sent", true) }
            }
        }
    }

    private fun releaseOne(sid: String, cur: JSONObject) {
        colab.stopKeepalive(sid)
        try {
            var ep = cur.optString("endpoint", "")
            if (ep.isEmpty() && cur.optBoolean("allocation_attempted", false)) {
                ep = colab.reconcile(sid, cur.optString("gpu", "L4"), cur.optBoolean("high_memory", false)).orEmpty()
            }
            val now = LocalGoogleAndDrive.nowEpoch()
            if (ep.isNotEmpty() && cur.optString("phase") == "stopping" && now < cur.optLong("stop_deadline", 0L)) {
                if (!cur.optBoolean("drain_sent", false) && cur.optString("url", "").isNotEmpty()) {
                    runCatching { workerCall(cur, "drain", JSONObject(), 10_000) }
                    updateSession(sid, null) { it.put("drain_sent", true) }
                }
                val a = colab.lookup(ep)
                if (a != null) {
                    val w = colab.remoteJson(a, "xicolab-${sid.replace("-", "")}-status.json")
                    if (w?.optString("state") != "drained") return
                    updateSession(sid, null) { it.put("flush", w.opt("flush") ?: JSONObject.NULL) }
                }
            }
            if (ep.isNotEmpty()) colab.release(ep)
            val reason = cur.optString("reason", "")
            val finalPhase = if (reason == "startup_failed" || reason == "worker_health_lost") "failed" else "stopped"
            updateSession(sid, finalPhase) {
                it.put("detail", "release_confirmed")
                it.put("release_confirmed", true)
                it.put("url", JSONObject.NULL)
                it.put("password", JSONObject.NULL)
                it.put("worker_key", JSONObject.NULL)
            }
            nextDriveRefresh.remove(sid)
            notifyActiveChanged()
        } catch (_: Exception) {
            updateSession(sid, "release_pending") { it.put("detail", "release_unconfirmed") }
        }
    }

    fun stopSession(sessionId: String?, reason: String = "requested"): JSONObject {
        val target = getSession(sessionId) ?: return publicSessionJson(null)
        val sid = target.getString("id")
        colab.stopKeepalive(sid)
        val phase = target.optString("phase", "idle")
        if (phase in ACTIVE_PHASES && phase != "stopping" && phase != "release_pending") {
            updateSession(sid, "stopping") {
                it.put("detail", "stop_requested")
                it.put("reason", reason)
                it.put("stop_deadline", LocalGoogleAndDrive.nowEpoch() + if (it.optString("url", "").isNotEmpty()) 80L else 0L)
            }
        }
        return publicSessionJson(getSession(sid))
    }

    fun dismissSession(sessionId: String): JSONObject {
        synchronized(lock) {
            val sessions = loadSessions()
            val t = sessions.optJSONObject(sessionId) ?: throw LocalProblemException("session_missing", "Session not found.", 404)
            if (t.optString("phase") in ACTIVE_PHASES || inProgress.containsKey(sessionId)) {
                throw LocalProblemException("session_active", "Stop an active instance before dismissing it.", 409)
            }
            sessions.remove(sessionId)
            saveSessions(sessions)
        }
        return JSONObject().put("ok", true).put("id", sessionId)
    }

    fun setIdle(minutes: Int, sessionId: String?): JSONObject {
        val cur = requireRunning(sessionId)
        workerCall(cur, "idle", JSONObject().put("minutes", minutes), 12_000)
        val sid = cur.getString("id")
        updateSession(sid, null) { it.put("idle_minutes", minutes) }
        return publicSessionJson(getSession(sid))
    }

    fun workbench(sessionId: String?): JSONObject {
        val cur = requireRunningGpu(sessionId)
        return JSONObject()
            .put("url", cur.getString("url"))
            .put("username", "xicolab")
            .put("password", cur.getString("password"))
    }

    fun submitDownload(req: JSONObject, sessionId: String?): JSONObject {
        val sid = sessionId ?: req.optString("session_id", "").ifEmpty { null }
        val cur = requireRunning(sid, preferCpu = sid == null)
        val target = req.optString("target", "")
        val folders = cur.optJSONObject("folders")
        if (folders?.optJSONObject(target)?.optBoolean("writable", false) != true) {
            throw LocalProblemException("download_mapping_required", "Select a writable Drive folder for this model category.", 422)
        }
        val data = normalizeDownloadPayload(JSONObject(req.toString()))
        val secrets = store.getObject("download-secrets.json")
        when (data.optString("source")) {
            "civitai" -> data.put("credential", secrets.optString("civitai_key", "").ifEmpty { JSONObject.NULL })
            "huggingface" -> data.put("credential", secrets.optString("huggingface_token", "").ifEmpty { JSONObject.NULL })
        }
        data.put("id", UUID.randomUUID().toString().replace("-", ""))
        val res = workerCall(cur, "download", data, 15_000)
        res.put("session_id", cur.getString("id"))
        store.appendEvent(cur.getString("id"), "download_queued", JSONObject().put("target", target))
        return res
    }

    // --- Plan B endpoints ---

    fun comfyRestart(req: JSONObject, sessionId: String?): JSONObject {
        val cur = requireRunningGpu(sessionId)
        val timeout = req.optInt("timeout_seconds", 90).coerceIn(15, 240)
        return workerCall(cur, "restart_comfy", JSONObject().put("timeout_seconds", timeout), (timeout + 20) * 1000)
            .put("session_id", cur.getString("id"))
    }

    fun comfyLogs(source: String, tail: Int, sessionId: String?): JSONObject {
        val cur = requireRunning(sessionId)
        return workerCall(cur, "comfy_logs", JSONObject().put("source", source).put("tail", tail), 20_000)
            .put("session_id", cur.getString("id"))
    }

    fun comfySyncNode(nodeName: String, req: JSONObject, sessionId: String?): JSONObject {
        val cur = requireRunningGpu(sessionId)
        val payload = JSONObject()
            .put("node_name", nodeName)
            .put("files", req.optJSONArray("files") ?: JSONArray())
            .put("restart", req.optBoolean("restart", false))
        return workerCall(cur, "sync_node", payload, 120_000).put("session_id", cur.getString("id"))
    }

    fun comfySyncCore(req: JSONObject, sessionId: String?): JSONObject {
        if (!devMode) throw LocalProblemException("dev_mode_disabled", "Core source syncing requires dev_mode.", 403)
        val cur = requireRunningGpu(sessionId)
        return workerCall(cur, "sync_core", req, 120_000).put("session_id", cur.getString("id"))
    }

    fun comfyPip(req: JSONObject, sessionId: String?): JSONObject {
        val cur = requireRunningGpu(sessionId)
        return workerCall(cur, "pip_install", req, 320_000).put("session_id", cur.getString("id"))
    }

    fun comfyProxy(req: JSONObject, sessionId: String?): JSONObject {
        val cur = requireRunningGpu(sessionId)
        val path = req.optString("path", "/").trim()
        if (!path.startsWith("/") || path.startsWith("//") || path.startsWith("/_xicolab") || ".." in path) {
            throw LocalProblemException("validation_error", "Invalid ComfyUI proxy path.", 422)
        }
        val method = req.optString("method", "GET").uppercase()
        val basic = Base64.encodeToString("xicolab:${cur.getString("password")}".toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val headers = mutableMapOf("Authorization" to "Basic $basic")
        val bodyBytes = if (req.has("body") && !req.isNull("body")) {
            headers["Content-Type"] = "application/json"
            req.get("body").toString().toByteArray(StandardCharsets.UTF_8)
        } else null
        val (status, text) = LocalGoogleAndDrive.httpCall(method, cur.getString("url") + path, headers, bodyBytes, 45_000)
        val parsed: Any = runCatching { JSONObject(text) }.getOrElse { runCatching { JSONArray(text) }.getOrElse { text.take(65536) } }
        return JSONObject().put("status", status).put("data", parsed).put("session_id", cur.getString("id"))
    }

    // --- Plugin protocol ---

    fun pluginsListJson(): JSONObject {
        val plugins = store.getObject("plugins.json")
        val records = mutableListOf<JSONObject>()
        val it = plugins.keys()
        while (it.hasNext()) plugins.optJSONObject(it.next())?.let { records.add(it) }
        val items = JSONArray()
        records.sortedWith(compareBy<JSONObject> { if (it.optBoolean("enabled", true)) 0 else 1 }.thenBy { it.optString("id") })
            .forEach { items.put(pluginPublicJson(it)) }
        val activeJob = pluginJobs.values.maxByOrNull { it.optLong("at", 0L) }?.let { JSONObject(it.toString()) }
        return JSONObject()
            .put("items", items)
            .put("conflicts", detectPluginConflicts(records))
            .put("active_job", activeJob ?: JSONObject.NULL)
    }

    fun pluginInspect(rawUrl: String): JSONObject {
        val (manifest, provider, manifestUrl, rawBase) = fetchPluginManifest(rawUrl)
        val folders = getMappings().optJSONObject("folders") ?: JSONObject()
        val reqCats = requiredCategoriesForManifest(manifest)
        val missingCats = reqCats.filter { !folders.has(it) }
        val sharedRoot = detectSharedRoot(folders)
        val existingModels = checkExistingModelsOnDrive(manifest, folders)
        val pid = manifest.getString("id")
        val plugins = store.getObject("plugins.json")
        val sim = mutableListOf<JSONObject>()
        val it = plugins.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k != pid) plugins.optJSONObject(k)?.let { sim.add(it) }
        }
        sim.add(JSONObject().put("id", pid).put("enabled", true).put("manifest", manifest))

        val modelsPreview = JSONArray()
        val mArr = manifest.optJSONArray("models")
        if (mArr != null) {
            for (i in 0 until mArr.length()) {
                val m = mArr.optJSONObject(i) ?: continue
                val copy = JSONObject(m.toString())
                val mid = m.optString("id", "")
                copy.put("resolved_filename", inferModelFilename(m) ?: JSONObject.NULL)
                existingModels[mid]?.let { copy.put("exists_on_drive", it) }
                modelsPreview.put(copy)
            }
        }
        return JSONObject()
            .put("manifest", manifest)
            .put("source_url", rawUrl.trim())
            .put("manifest_url", manifestUrl)
            .put("raw_base", rawBase)
            .put("provider", provider)
            .put("already_installed", plugins.has(pid))
            .put("required_categories", JSONArray(reqCats))
            .put("missing_categories", JSONArray(missingCats))
            .put("shared_root_id", sharedRoot ?: JSONObject.NULL)
            .put("can_auto_create_folders", missingCats.isNotEmpty() && sharedRoot != null)
            .put("warnings", collectManifestWarnings(manifest))
            .put("conflicts", detectPluginConflicts(sim))
            .put("models", modelsPreview)
    }

    fun pluginInstall(req: JSONObject): JSONObject {
        val url = req.optString("url", "").trim()
        val enabled = req.optBoolean("enabled", true)
        val autoFolders = req.optBoolean("auto_create_folders", true)
        val rootId = if (req.isNull("root_folder_id")) null else req.optString("root_folder_id", "").ifEmpty { null }
        val syncWf = req.optBoolean("sync_workflows", true)

        val (manifest, provider, manifestUrl, rawBase) = fetchPluginManifest(url)
        val pid = manifest.getString("id")
        cachePluginConfigs(pid, manifest, rawBase)

        var mappings = getMappings()
        var created = emptyList<String>()
        if (autoFolders && !google.statusJson().isNull("drive")) {
            val res = ensurePluginFolders(manifest, true, rootId)
            mappings = res.first
            created = res.second
        }
        val synced = if (syncWf && !google.statusJson().isNull("drive")) {
            syncPluginAssets(manifest, rawBase, mappings)
        } else JSONObject().put("workflows_synced", 0).put("inputs_synced", 0)

        val plugins = store.getObject("plugins.json")
        val now = LocalStateStore.utcStamp()
        val record = JSONObject()
            .put("id", pid)
            .put("enabled", enabled)
            .put("source_url", url)
            .put("manifest_url", manifestUrl)
            .put("raw_base", rawBase)
            .put("provider", provider)
            .put("installed_at", plugins.optJSONObject(pid)?.optString("installed_at", now) ?: now)
            .put("updated_at", now)
            .put("warnings", collectManifestWarnings(manifest))
            .put("manifest", manifest)
        plugins.put(pid, record)
        store.putObject("plugins.json", plugins)
        store.appendEvent(null, "plugin_installed", JSONObject().put("plugin_id", pid))
        return JSONObject()
            .put("plugin", pluginPublicJson(record))
            .put("created_folders", JSONArray(created))
            .put("synced", synced)
            .put("warnings", record.getJSONArray("warnings"))
            .put("conflicts", pluginsListJson().getJSONArray("conflicts"))
    }

    fun pluginToggle(pluginId: String, enabled: Boolean): JSONObject {
        val plugins = store.getObject("plugins.json")
        val rec = plugins.optJSONObject(pluginId) ?: throw LocalProblemException("plugin_missing", "Plugin not found.", 404)
        rec.put("enabled", enabled).put("updated_at", LocalStateStore.utcStamp())
        store.putObject("plugins.json", plugins)
        return JSONObject().put("plugin", pluginPublicJson(rec)).put("conflicts", pluginsListJson().getJSONArray("conflicts"))
    }

    fun pluginUpdate(pluginId: String): JSONObject {
        val plugins = store.getObject("plugins.json")
        val existing = plugins.optJSONObject(pluginId) ?: throw LocalProblemException("plugin_missing", "Plugin not found.", 404)
        val res = pluginInstall(
            JSONObject()
                .put("url", existing.getString("source_url"))
                .put("enabled", existing.optBoolean("enabled", true))
                .put("auto_create_folders", false)
                .put("sync_workflows", true)
        )
        res.put("previous_version", existing.optJSONObject("manifest")?.optString("version") ?: JSONObject.NULL)
        return res
    }

    fun pluginUninstall(pluginId: String, deleteWorkflows: Boolean): JSONObject {
        val plugins = store.getObject("plugins.json")
        if (!plugins.has(pluginId)) throw LocalProblemException("plugin_missing", "Plugin not found.", 404)
        plugins.remove(pluginId)
        store.putObject("plugins.json", plugins)
        var wfDel = false
        if (deleteWorkflows && !google.statusJson().isNull("drive")) {
            val wfBind = getMappings().optJSONObject("folders")?.optJSONObject("workflows")
            if (wfBind != null) {
                runCatching {
                    val wfDir = google.resolveFolder(wfBind.getString("folder_id"), wfBind.optString("relative", ""), true)
                    wfDel = google.trashChildFolder(wfDir.getString("id"), pluginId)
                }
            }
        }
        return JSONObject().put("ok", true).put("id", pluginId).put("workflows_deleted", wfDel)
    }

    fun pluginDeploy(pluginId: String, req: JSONObject): JSONObject {
        val rec = store.getObject("plugins.json").optJSONObject(pluginId)
            ?: throw LocalProblemException("plugin_missing", "Install the plugin before deploying.", 404)
        if (pluginJobs.values.any { it.optString("state") in setOf("queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu") }) {
            throw LocalProblemException("plugin_deploy_busy", "Another plugin deploy job is already running.", 409)
        }
        val manifest = rec.getJSONObject("manifest")
        val allModels = buildList {
            val arr = manifest.optJSONArray("models")
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(it) }
        }
        val wanted = req.optJSONArray("model_ids")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it, "").ifEmpty { null } }.toSet()
        }
        val selected = if (wanted == null) allModels.filter { it.optBoolean("required", true) } else allModels.filter { it.optString("id") in wanted }
        val jobId = UUID.randomUUID().toString().replace("-", "")
        val items = JSONArray()
        selected.forEach { m ->
            items.put(
                JSONObject()
                    .put("id", m.optString("id", ""))
                    .put("name", m.optString("name", "").ifEmpty { inferModelFilename(m) ?: "" })
                    .put("target", m.optString("target", ""))
                    .put("filename", inferModelFilename(m) ?: JSONObject.NULL)
                    .put("state", "pending")
                    .put("bytes", 0L)
                    .put("total_bytes", JSONObject.NULL)
                    .put("error", JSONObject.NULL)
            )
        }
        val job = JSONObject()
            .put("id", jobId)
            .put("plugin_id", pluginId)
            .put("plugin_name", manifest.optString("name", pluginId))
            .put("state", "queued")
            .put("workflows_synced", 0)
            .put("inputs_synced", 0)
            .put("total_models", selected.size)
            .put("completed_models", 0)
            .put("skipped_models", 0)
            .put("failed_models", 0)
            .put("items", items)
            .put("error", JSONObject.NULL)
            .put("at", LocalGoogleAndDrive.nowEpoch())
        val cancelFlag = AtomicBoolean(false)
        pluginJobs[jobId] = job
        pluginCancelled[jobId] = cancelFlag
        bgPool.execute { runPluginDeploy(jobId, rec, manifest, selected, req, cancelFlag) }
        return JSONObject(job.toString())
    }

    fun getPluginJob(jobId: String): JSONObject =
        pluginJobs[jobId]?.let { JSONObject(it.toString()) } ?: throw LocalProblemException("plugin_job_missing", "Plugin deploy job not found.", 404)

    fun cancelPluginJob(jobId: String): JSONObject {
        val job = pluginJobs[jobId] ?: throw LocalProblemException("plugin_job_missing", "Plugin deploy job not found.", 404)
        pluginCancelled[jobId]?.set(true)
        job.put("detail", "cancelling")
        return JSONObject(job.toString())
    }

    private fun runPluginDeploy(
        jobId: String,
        rec: JSONObject,
        manifest: JSONObject,
        models: List<JSONObject>,
        req: JSONObject,
        cancelled: AtomicBoolean
    ) {
        val job = pluginJobs[jobId] ?: return
        var autoCpuSid: String? = null
        try {
            job.put("state", "syncing_assets")
            val autoFolders = req.optBoolean("auto_create_folders", true)
            val rootId = if (req.isNull("root_folder_id")) null else req.optString("root_folder_id", "").ifEmpty { null }
            val (mappings, created) = ensurePluginFolders(manifest, autoFolders, rootId)
            job.put("created_folders", JSONArray(created))
            if (req.optBoolean("sync_workflows", true)) {
                val synced = syncPluginAssets(manifest, rec.getString("raw_base"), mappings)
                job.put("workflows_synced", synced.optInt("workflows_synced", 0))
            }
            if (cancelled.get()) { job.put("state", "cancelled"); return }

            val existing = checkExistingModelsOnDrive(manifest, mappings.optJSONObject("folders") ?: JSONObject())
            val pending = mutableListOf<Pair<Int, JSONObject>>()
            val items = job.getJSONArray("items")
            models.forEachIndexed { idx, m ->
                if (existing[m.optString("id")] == true) {
                    items.getJSONObject(idx).put("state", "skipped_exists")
                    job.put("skipped_models", job.optInt("skipped_models") + 1)
                } else pending.add(idx to m)
            }
            if (pending.isEmpty()) { job.put("state", "succeeded"); return }

            var targetSid = findRunningSessionForTargets(pending.map { it.second.optString("target") }.toSet())
            if (targetSid == null) {
                if (!req.optBoolean("auto_launch_cpu", true)) {
                    throw LocalProblemException("worker_not_running", "No running instance with required writable folders is available.", 409)
                }
                job.put("state", "launching_cpu")
                val launched = startSession(JSONObject().put("gpu", "CPU").put("idle_minutes", 15).put("max_runtime_minutes", 240))
                autoCpuSid = launched.getString("id")
                targetSid = autoCpuSid
                val deadline = LocalGoogleAndDrive.nowEpoch() + 360L
                while (LocalGoogleAndDrive.nowEpoch() < deadline) {
                    if (cancelled.get()) { job.put("state", "cancelled"); return }
                    val s = getSession(autoCpuSid)
                    val p = s?.optString("phase")
                    if (p == "running" && s.optString("url", "").isNotEmpty()) break
                    if (p in setOf("failed", "stopped", "stopping", "release_pending")) {
                        throw LocalProblemException("cpu_launch_failed", s?.optString("error", "CPU instance failed.") ?: "CPU instance failed.", 502)
                    }
                    Thread.sleep(1500)
                }
            }

            job.put("state", "downloading")
            for ((idx, m) in pending) {
                if (cancelled.get()) { job.put("state", "cancelled"); return }
                val item = items.getJSONObject(idx)
                item.put("state", "downloading")
                try {
                    val dl = submitDownload(m, targetSid)
                    val tid = dl.getString("id")
                    while (true) {
                        if (cancelled.get()) { job.put("state", "cancelled"); return }
                        val sess = getSession(targetSid)
                        val tState = sess?.optJSONObject("tasks")?.optJSONObject(tid)
                        if (tState != null) {
                            item.put("bytes", tState.optLong("bytes", 0L))
                            if (!tState.isNull("total_bytes")) item.put("total_bytes", tState.optLong("total_bytes"))
                            val st = tState.optString("state")
                            if (st == "succeeded") { item.put("state", "succeeded"); job.put("completed_models", job.optInt("completed_models") + 1); break }
                            if (st == "failed") { item.put("state", "failed").put("error", tState.optString("error")); job.put("failed_models", job.optInt("failed_models") + 1); break }
                        }
                        if (sess?.optString("phase") != "running") { item.put("state", "failed"); job.put("failed_models", job.optInt("failed_models") + 1); break }
                        Thread.sleep(1000)
                    }
                } catch (ex: Exception) {
                    item.put("state", "failed").put("error", ex.message)
                    job.put("failed_models", job.optInt("failed_models") + 1)
                }
            }
            job.put("state", if (job.optInt("failed_models") > 0) "failed" else "succeeded")
        } catch (ex: Exception) {
            job.put("state", "failed").put("error", ex.message ?: "Deploy failed")
        } finally {
            if (autoCpuSid != null && req.optBoolean("auto_release_cpu", true)) {
                runCatching { stopSession(autoCpuSid, "plugin_deploy_complete") }
            }
        }
    }

    fun shutdown() {
        monitor.shutdownNow()
        bgPool.shutdownNow()
        colab.shutdown()
    }

    // --- Helpers ---

    private fun loadSessions(): JSONObject = store.getObject("sessions.json")
    private fun saveSessions(sessions: JSONObject) = store.putObject("sessions.json", sessions)

    private fun getSession(sessionId: String?): JSONObject? {
        val sessions = loadSessions()
        if (!sessionId.isNullOrBlank()) return sessions.optJSONObject(sessionId)
        val list = mutableListOf<JSONObject>()
        val it = sessions.keys()
        while (it.hasNext()) sessions.optJSONObject(it.next())?.let { list.add(it) }
        return list.sortedWith(
            compareByDescending<JSONObject> { if (it.optString("phase") in ACTIVE_PHASES) 1 else 0 }
                .thenByDescending { it.optLong("at", 0L) }
        ).firstOrNull()
    }

    private fun updateSession(sid: String, phase: String?, mutate: (JSONObject) -> Unit) {
        synchronized(lock) {
            val sessions = loadSessions()
            val s = sessions.optJSONObject(sid) ?: return
            if (phase != null) s.put("phase", phase)
            mutate(s)
            s.put("updated_at", LocalStateStore.utcStamp())
            saveSessions(sessions)
        }
    }

    private fun requireRunning(sessionId: String?, preferCpu: Boolean = false): JSONObject {
        val cur = if (!sessionId.isNullOrBlank()) {
            getSession(sessionId)
        } else {
            val all = mutableListOf<JSONObject>()
            val sessions = loadSessions()
            val it = sessions.keys()
            while (it.hasNext()) {
                val s = sessions.optJSONObject(it.next()) ?: continue
                if (s.optString("phase") == "running" && WORKBENCH_RX.matches(s.optString("url", ""))) all.add(s)
            }
            all.sortedWith(
                compareByDescending<JSONObject> {
                    if (preferCpu) (if (it.optString("gpu") == "CPU") 1 else 0) else (if (it.optString("gpu") != "CPU") 1 else 0)
                }.thenByDescending { it.optLong("at", 0L) }
            ).firstOrNull()
        }
        if (cur == null || cur.optString("phase") != "running" || !WORKBENCH_RX.matches(cur.optString("url", ""))) {
            throw LocalProblemException("worker_not_running", "No running runtime is available.", 409)
        }
        return cur
    }

    private fun requireRunningGpu(sessionId: String?): JSONObject {
        val cur = requireRunning(sessionId, preferCpu = false)
        if (cur.optString("gpu") == "CPU") throw LocalProblemException("cpu_mode_no_canvas", "CPU download mode does not run ComfyUI.", 409)
        return cur
    }

    private fun findRunningSessionForTargets(needed: Set<String>): String? {
        val sessions = loadSessions()
        val list = mutableListOf<JSONObject>()
        val it = sessions.keys()
        while (it.hasNext()) {
            val s = sessions.optJSONObject(it.next()) ?: continue
            if (s.optString("phase") == "running" && WORKBENCH_RX.matches(s.optString("url", ""))) list.add(s)
        }
        val ordered = list.sortedWith(
            compareByDescending<JSONObject> { if (it.optString("gpu") == "CPU") 1 else 0 }
                .thenByDescending { it.optLong("at", 0L) }
        )
        for (s in ordered) {
            val f = s.optJSONObject("folders") ?: continue
            if (needed.all { f.optJSONObject(it)?.optBoolean("writable", false) == true }) return s.getString("id")
        }
        return null
    }

    private fun workerCall(cur: JSONObject, cmd: String, data: JSONObject, readTimeoutMs: Int): JSONObject {
        val url = cur.optString("url", "")
        if (!WORKBENCH_RX.matches(url)) throw LocalProblemException("invalid_workbench", "Worker URL not verified.", 502)
        val (status, text) = LocalGoogleAndDrive.httpCall(
            "POST",
            "$url/_xicolab/$cmd",
            mapOf("Authorization" to "Bearer ${cur.getString("worker_key")}", "Content-Type" to "application/json"),
            data.toString().toByteArray(StandardCharsets.UTF_8),
            readTimeoutMs
        )
        val obj = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
        if (status == 409) throw LocalProblemException("worker_busy", obj.optString("error", "Worker is busy."), 409)
        if (status == 403 || status == 422) {
            throw LocalProblemException(if (status == 403) "dev_mode_disabled" else "invalid_worker_request", obj.optString("error", "Rejected."), status)
        }
        if (status != 200 && status != 202) throw LocalProblemException("worker_unavailable", obj.optString("error", "Worker unavailable."), 502)
        return obj
    }

    private fun isWorkbenchReachable(url: String, password: String): Boolean = runCatching {
        val (anonCode, _) = LocalGoogleAndDrive.httpCall("GET", "$url/queue", readTimeoutMs = 6_000)
        if (anonCode != 401) return false
        val basic = Base64.encodeToString("xicolab:$password".toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val (authCode, _) = LocalGoogleAndDrive.httpCall("GET", "$url/queue", mapOf("Authorization" to "Basic $basic"), readTimeoutMs = 6_000)
        authCode == 200
    }.getOrDefault(false)

    private fun publicSessionJson(raw: JSONObject?): JSONObject {
        val data = raw ?: getSession(null) ?: JSONObject()
        val gpu = data.optString("gpu", "")
        val isCpu = gpu.equals("CPU", ignoreCase = true)
        val isRunning = data.optString("phase") == "running"
        val url = data.optString("url", "").ifEmpty { null }
        val res = JSONObject()
            .put("phase", data.optString("phase", "idle"))
            .put("mode", data.optString("mode", if (isCpu) "download_only" else "comfyui"))
            .put("workbench_available", isRunning && !isCpu && url != null)
            .put("workbench_url", if (isRunning && !isCpu && url != null) url else JSONObject.NULL)
        for (k in listOf("id", "detail", "gpu", "gpu_name", "progress", "retry_attempt", "busy", "queue_running", "queue_pending", "idle_seconds", "idle_minutes", "max_runtime_minutes", "health", "error", "reason", "flush", "release_confirmed", "created_at", "updated_at", "mounts", "tasks", "events")) {
            if (data.has(k) && !data.isNull(k)) res.put(k, data.get(k))
        }
        return res
    }

    private fun allPublicSessionsJson(): JSONArray {
        val list = mutableListOf<JSONObject>()
        val sessions = loadSessions()
        val it = sessions.keys()
        while (it.hasNext()) sessions.optJSONObject(it.next())?.let { list.add(it) }
        val arr = JSONArray()
        list.sortedWith(
            compareByDescending<JSONObject> { if (it.optString("phase") in ACTIVE_PHASES) 1 else 0 }
                .thenByDescending { it.optLong("at", 0L) }
        ).forEach { arr.put(publicSessionJson(it)) }
        return arr
    }

    private fun normalizeDownloadPayload(req: JSONObject): JSONObject {
        if (req.optString("source", "auto") != "auto") return req
        val raw = req.optString("url", "").trim()
        if (Regex("^\\d+$").matches(raw)) {
            req.put("source", "civitai").put("version_id", raw.toLong()).remove("url")
            return req
        }
        if ("civitai.com" in raw.lowercase()) {
            req.put("source", "civitai")
            val ver = Regex("(?:modelVersionId=|/api/download/models/)(\\d+)", RegexOption.IGNORE_CASE).find(raw)
            if (ver != null) req.put("version_id", ver.groupValues[1].toLong())
            else Regex("/models/(\\d+)").find(raw)?.let { req.put("model_id", it.groupValues[1].toLong()) }
            req.remove("url")
            return req
        }
        val hf = Regex("^https://(?:www\\.)?huggingface\\.co/([^/]+/[^/]+)/(?:blob|resolve|raw)/([^/]+)/(.+)$", RegexOption.IGNORE_CASE).find(raw)
        if (hf != null) {
            req.put("source", "huggingface")
                .put("repo_id", hf.groupValues[1])
                .put("revision", hf.groupValues[2])
                .put("repo_file", hf.groupValues[3].substringBefore("?"))
                .remove("url")
            return req
        }
        req.put("source", "direct")
        return req
    }

    private data class FetchedManifest(val manifest: JSONObject, val provider: String, val manifestUrl: String, val rawBase: String)

    private fun fetchPluginManifest(rawUrl: String): FetchedManifest {
        val cleaned = rawUrl.trim().trimEnd('/')
        if (!cleaned.startsWith("https://")) throw LocalProblemException("invalid_plugin_url", "Provide a public HTTPS repo or manifest URL.", 422)
        val uri = java.net.URI.create(cleaned)
        val host = uri.host?.lowercase() ?: ""
        val segs = uri.path.split('/').filter { it.isNotEmpty() }
        val (provider, candidates) = when {
            cleaned.lowercase().endsWith(".json") && host !in setOf("github.com", "www.github.com", "gitlab.com", "www.gitlab.com") -> {
                val eff = if (host in setOf("huggingface.co", "www.huggingface.co")) cleaned.replace("/blob/", "/resolve/") else cleaned
                (if ("huggingface" in host) "huggingface" else "direct") to listOf(eff to eff.substringBeforeLast("/"))
            }
            host in setOf("github.com", "www.github.com") && segs.size >= 2 -> {
                val repo = segs[1].removeSuffix(".git")
                when {
                    segs.size >= 4 && segs[2] == "blob" -> {
                        val raw = "https://raw.githubusercontent.com/${segs[0]}/$repo/${segs[3]}/${segs.drop(4).joinToString("/")}"
                        "github" to listOf(raw to raw.substringBeforeLast("/"))
                    }
                    segs.size >= 4 && segs[2] == "tree" -> {
                        val sub = if (segs.size > 4) "/" + segs.drop(4).joinToString("/") else ""
                        val b = "https://raw.githubusercontent.com/${segs[0]}/$repo/${segs[3]}$sub"
                        "github" to listOf("$b/xicolab-plugin.json" to b)
                    }
                    else -> "github" to listOf(
                        "https://raw.githubusercontent.com/${segs[0]}/$repo/main/xicolab-plugin.json" to "https://raw.githubusercontent.com/${segs[0]}/$repo/main",
                        "https://raw.githubusercontent.com/${segs[0]}/$repo/master/xicolab-plugin.json" to "https://raw.githubusercontent.com/${segs[0]}/$repo/master"
                    )
                }
            }
            host in setOf("huggingface.co", "www.huggingface.co") && segs.size >= 2 -> {
                val prefix = if (segs[0] in setOf("datasets", "spaces") && segs.size >= 3) "${segs[0]}/${segs[1]}/${segs[2]}" else "${segs[0]}/${segs[1]}"
                val b = "https://huggingface.co/$prefix/resolve/main"
                "huggingface" to listOf("$b/xicolab-plugin.json" to b)
            }
            host in setOf("gitlab.com", "www.gitlab.com") && segs.size >= 2 -> {
                val rp = "${segs[0]}/${segs[1]}"
                "gitlab" to listOf(
                    "https://gitlab.com/$rp/-/raw/main/xicolab-plugin.json" to "https://gitlab.com/$rp/-/raw/main",
                    "https://gitlab.com/$rp/-/raw/master/xicolab-plugin.json" to "https://gitlab.com/$rp/-/raw/master"
                )
            }
            else -> throw LocalProblemException("invalid_plugin_url", "Unsupported plugin repository URL.", 422)
        }
        for ((mUrl, rawBase) in candidates) {
            val (code, txt) = runCatching { LocalGoogleAndDrive.httpCall("GET", mUrl, readTimeoutMs = 20_000) }.getOrNull() ?: continue
            if (code == 200) {
                val m = runCatching { JSONObject(txt) }.getOrNull() ?: continue
                if (m.optInt("schema_version", 0) == 1 && m.optString("id", "").isNotEmpty()) {
                    return FetchedManifest(m, provider, mUrl, rawBase)
                }
            }
        }
        throw LocalProblemException("plugin_manifest_not_found", "Could not fetch valid xicolab-plugin.json.", 502)
    }

    private fun cachePluginConfigs(pluginId: String, manifest: JSONObject, rawBase: String) {
        val dir = File(store.rootDir, "plugin-configs/$pluginId")
        if (dir.exists()) dir.deleteRecursively()
        val nodes = manifest.optJSONArray("custom_nodes") ?: return
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            val nName = n.optString("name", "")
            val cfs = n.optJSONArray("config_files") ?: continue
            for (j in 0 until cfs.length()) {
                val cf = cfs.optJSONObject(j) ?: continue
                val src = stripDotSlash(cf.optString("source", ""))
                val tgt = stripDotSlash(cf.optString("target", ""))
                if (!isSafeRelPath(src) || !isSafeRelPath(tgt)) continue
                val (code, txt) = LocalGoogleAndDrive.httpCall("GET", "${rawBase.trimEnd('/')}/$src", readTimeoutMs = 20_000)
                if (code == 200) {
                    val dest = File(dir, "$nName/$tgt")
                    dest.parentFile?.mkdirs()
                    dest.writeText(txt, StandardCharsets.UTF_8)
                }
            }
        }
    }

    private fun stripDotSlash(raw: String): String {
        var s = raw.trim()
        while (s.startsWith("./")) s = s.substring(2)
        return s
    }

    private fun isSafeRelPath(rel: String): Boolean {
        if (rel.isEmpty() || rel.startsWith("/") || "\\" in rel) return false
        return rel.split('/').none { it.isEmpty() || it == "." || it == ".." || it == ".git" }
    }

    private fun ensurePluginFolders(manifest: JSONObject, autoCreate: Boolean, rootId: String?): Pair<JSONObject, List<String>> {
        val mappings = getMappings()
        val folders = mappings.optJSONObject("folders") ?: JSONObject()
        val missing = requiredCategoriesForManifest(manifest).filter { !folders.has(it) }
        if (missing.isEmpty()) return mappings to emptyList()
        if (!autoCreate) throw LocalProblemException("plugin_missing_folders", "Missing Drive folders: ${missing.joinToString(", ")}", 422)
        val root = rootId?.trim()?.ifEmpty { null } ?: detectSharedRoot(folders)
            ?: throw LocalProblemException("plugin_root_required", "Specify a shared Drive root folder ID.", 422)
        requireInactive()
        for (cat in missing) {
            val rel = if (cat in setOf("logs", "workflows", "input", "output")) cat else "models/$cat"
            google.ensureFolderPath(root, rel)
            folders.put(cat, JSONObject().put("folder_id", root).put("relative", rel))
        }
        mappings.put("folders", folders)
        store.putObject("mappings.json", mappings)
        return mappings to missing
    }

    private fun syncPluginAssets(manifest: JSONObject, rawBase: String, mappings: JSONObject): JSONObject {
        var wfCount = 0
        val folders = mappings.optJSONObject("folders")
        val pid = manifest.getString("id")
        val wfs = manifest.optJSONArray("workflows")
        val wfBind = folders?.optJSONObject("workflows")
        if (wfs != null && wfBind != null) {
            val wfRoot = google.resolveFolder(wfBind.getString("folder_id"), wfBind.optString("relative", ""), true)
            val subDir = google.ensureFolderPath(wfRoot.getString("id"), pid)
            for (i in 0 until wfs.length()) {
                val wf = wfs.optJSONObject(i) ?: continue
                val rel = stripDotSlash(wf.optString("path", ""))
                if (!isSafeRelPath(rel)) continue
                val (code, txt) = LocalGoogleAndDrive.httpCall("GET", "${rawBase.trimEnd('/')}/$rel", readTimeoutMs = 20_000)
                if (code == 200) {
                    val fname = wf.optString("filename", "").ifEmpty { rel.substringAfterLast('/') }
                    google.uploadFile(subDir.getString("id"), fname, txt.toByteArray(StandardCharsets.UTF_8), "application/json")
                    wfCount++
                }
            }
        }
        return JSONObject().put("workflows_synced", wfCount).put("inputs_synced", 0)
    }

    private fun checkExistingModelsOnDrive(manifest: JSONObject, folders: JSONObject): Map<String, Boolean> {
        val result = mutableMapOf<String, Boolean>()
        if (google.statusJson().isNull("drive")) return result
        val arr = manifest.optJSONArray("models") ?: return result
        val cache = mutableMapOf<String, Set<String>>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val mid = m.optString("id", "")
            val tgt = m.optString("target", "")
            val fname = inferModelFilename(m) ?: continue
            val bind = folders.optJSONObject(tgt) ?: continue
            val set = cache.getOrPut(tgt) {
                runCatching {
                    val dir = google.resolveFolder(bind.getString("folder_id"), bind.optString("relative", ""), false)
                    google.listFileNames(dir.getString("id"))
                }.getOrDefault(emptySet())
            }
            result[mid] = fname in set
        }
        return result
    }

    private fun compilePluginPlan(mappings: JSONObject): JSONObject {
        val plugins = store.getObject("plugins.json")
        val enabled = mutableListOf<JSONObject>()
        val it = plugins.keys()
        while (it.hasNext()) {
            val rec = plugins.optJSONObject(it.next()) ?: continue
            if (rec.optBoolean("enabled", true)) enabled.add(rec)
        }
        if (detectPluginConflicts(enabled).length() > 0) {
            throw LocalProblemException("plugin_conflict", "Resolve enabled plugin conflicts before launching.", 409)
        }
        val nodes = JSONArray()
        val extraPip = JSONArray()
        val reqNodes = JSONArray(mappings.optJSONArray("required_nodes")?.toString() ?: "[]")
        val settings = JSONObject()
        var comfyCommit: Any = JSONObject.NULL
        for (p in enabled) {
            val pid = p.getString("id")
            val m = p.optJSONObject("manifest") ?: continue
            val rt = m.optJSONObject("runtime")
            rt?.optString("comfy_commit", "")?.takeIf { it.length == 40 }?.let { comfyCommit = it }
            rt?.optJSONArray("extra_pip")?.let { a -> for (i in 0 until a.length()) extraPip.put(a.get(i)) }
            rt?.optJSONArray("required_nodes")?.let { a -> for (i in 0 until a.length()) reqNodes.put(a.get(i)) }
            rt?.optJSONObject("comfy_settings")?.let { cs ->
                val ks = cs.keys()
                while (ks.hasNext()) { val k = ks.next(); if (!settings.has(k)) settings.put(k, cs.get(k)) }
            }
            m.optJSONArray("custom_nodes")?.let { cn ->
                for (i in 0 until cn.length()) {
                    val n = JSONObject(cn.getJSONObject(i).toString())
                    val nName = n.optString("name", "")
                    val cfgList = JSONArray()
                    n.optJSONArray("config_files")?.let { cfs ->
                        for (j in 0 until cfs.length()) {
                            val tgt = cfs.getJSONObject(j).optString("target", "")
                            val f = File(store.rootDir, "plugin-configs/$pid/$nName/$tgt")
                            if (f.isFile) cfgList.put(JSONObject().put("target", tgt).put("content", f.readText(StandardCharsets.UTF_8)))
                        }
                    }
                    n.put("config_files", cfgList)
                    nodes.put(n)
                }
            }
        }
        return JSONObject()
            .put("custom_nodes", nodes)
            .put("extra_pip", extraPip)
            .put("required_nodes", reqNodes)
            .put("comfy_commit", comfyCommit)
            .put("comfy_settings", settings)
            .put("preload_models", JSONObject())
    }

    private fun requiredCategoriesForManifest(manifest: JSONObject): List<String> {
        val cats = sortedSetOf<String>()
        if ((manifest.optJSONArray("workflows")?.length() ?: 0) > 0) cats.add("workflows")
        if ((manifest.optJSONArray("sample_inputs")?.length() ?: 0) > 0) cats.add("input")
        manifest.optJSONArray("models")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("target", "")?.takeIf { it.isNotEmpty() }?.let { cats.add(it) }
            }
        }
        return cats.toList()
    }

    private fun detectSharedRoot(folders: JSONObject): String? {
        val counts = mutableMapOf<String, Int>()
        val it = folders.keys()
        while (it.hasNext()) {
            val b = folders.optJSONObject(it.next()) ?: continue
            val fid = b.optString("folder_id", "")
            val rel = b.optString("relative", "")
            if (fid.isNotEmpty() && rel.isNotEmpty()) counts[fid] = (counts[fid] ?: 0) + 1
        }
        if (counts.size == 1) return counts.keys.first()
        val top = counts.maxByOrNull { it.value } ?: return null
        return if (top.value >= 2) top.key else null
    }

    private fun inferModelFilename(m: JSONObject): String? =
        m.optString("filename", "").ifEmpty { null }
            ?: m.optString("repo_file", "").ifEmpty { null }?.substringAfterLast('/')
            ?: m.optString("url", "").ifEmpty { null }?.substringBefore('?')?.substringAfterLast('/')

    private fun collectManifestWarnings(manifest: JSONObject): JSONArray {
        val arr = JSONArray()
        manifest.optJSONArray("custom_nodes")?.let { nodes ->
            for (i in 0 until nodes.length()) {
                val n = nodes.optJSONObject(i) ?: continue
                if (n.optString("commit", "").isEmpty()) {
                    val name = n.optString("name", "node")
                    arr.put(JSONObject().put("code", "unpinned_node").put("target", name).put("message", "Custom node '$name' does not pin a 40-char commit SHA."))
                }
            }
        }
        return arr
    }

    private fun detectPluginConflicts(plugins: List<JSONObject>): JSONArray {
        val arr = JSONArray()
        val seen = mutableMapOf<String, Pair<String, String>>()
        for (p in plugins.filter { it.optBoolean("enabled", true) }) {
            val pid = p.optString("id", "")
            val nodes = p.optJSONObject("manifest")?.optJSONArray("custom_nodes") ?: continue
            for (i in 0 until nodes.length()) {
                val n = nodes.optJSONObject(i) ?: continue
                val name = n.optString("name", "")
                val sig = "${n.optString("repo")}@${n.optString("commit")}@${n.optString("ref")}"
                val prev = seen[name.lowercase()]
                if (prev != null && prev.second != sig) {
                    arr.put(JSONObject().put("code", "node_version_conflict").put("target", name).put("message", "Custom node '$name' conflicts between '${prev.first}' and '$pid'."))
                } else seen[name.lowercase()] = pid to sig
            }
        }
        return arr
    }

    private fun pluginPublicJson(rec: JSONObject): JSONObject {
        val m = rec.optJSONObject("manifest") ?: JSONObject()
        val rt = m.optJSONObject("runtime")
        val nodes = m.optJSONArray("custom_nodes") ?: JSONArray()
        val models = m.optJSONArray("models") ?: JSONArray()
        val wfs = m.optJSONArray("workflows") ?: JSONArray()
        var unpinned = 0
        for (i in 0 until nodes.length()) if (nodes.optJSONObject(i)?.optString("commit", "").isNullOrEmpty()) unpinned++
        return JSONObject()
            .put("id", rec.optString("id", ""))
            .put("name", m.optString("name", ""))
            .put("version", m.optString("version", "1.0.0"))
            .put("description", m.optString("description", ""))
            .put("enabled", rec.optBoolean("enabled", true))
            .put("recommended_gpu", rt?.optString("recommended_gpu", "")?.ifEmpty { JSONObject.NULL } ?: JSONObject.NULL)
            .put("workflows_count", wfs.length())
            .put("models_count", models.length())
            .put("custom_nodes_count", nodes.length())
            .put("unpinned_nodes_count", unpinned)
            .put("models", models)
    }

    private fun notifyActiveChanged() {
        onActiveSessionsChanged?.invoke(activeSessionCount())
    }

    companion object {
        const val MAX_PARALLEL_SESSIONS = 5
        private val ACTIVE_PHASES = setOf("queued", "allocating", "booting", "running", "stopping", "release_pending")
        private val WORKBENCH_RX = Regex("^https://[a-z0-9-]+\\.trycloudflare\\.com$")
        private val ALL_GPUS = listOf("CPU", "T4", "L4", "G4", "A100", "H100")
        private val ALL_MODEL_CATEGORIES = listOf(
            "audio_encoders", "checkpoints", "clip", "clip_vision", "configs", "controlnet",
            "diffusers", "diffusion_models", "embeddings", "gligen", "hypernetworks", "ipadapter",
            "loras", "model_patches", "photomaker", "style_models", "text_encoders", "ultralytics",
            "ultralytics_bbox", "ultralytics_segm", "unet", "upscale_models", "vae", "vae_approx"
        )
    }
}
