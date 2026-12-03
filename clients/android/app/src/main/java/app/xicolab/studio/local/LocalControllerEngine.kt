package app.xicolab.studio.local

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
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
    private val pluginJobLock = Any()
    private val archiveLock = Any()
    private val bgPool = Executors.newCachedThreadPool()
    private val monitor = Executors.newSingleThreadScheduledExecutor()
    private val tickBusy = AtomicBoolean(false)
    private val archiveBusy = AtomicBoolean(false)
    private val shuttingDown = AtomicBoolean(false)
    private val inProgress = ConcurrentHashMap<String, Boolean>()
    private val workerSeen = ConcurrentHashMap<String, Long>()
    private val nextDriveRefresh = ConcurrentHashMap<String, Long>()
    private val tunnelProvisions = ConcurrentHashMap<String, Int>()
    private val pluginJobs = LinkedHashMap<String, JSONObject>()
    private val pluginCancelled = HashMap<String, AtomicBoolean>()
    private var usageCache: JSONObject? = null
    private var usageAt: Long = 0L

    init {
        recoverOrphanSessionsOnStartup()
        monitor.scheduleWithFixedDelay({
            if (!shuttingDown.get()) {
                runCatching { tick() }
                if (store.getObject("outbox.json").length() > 0 && !archiveBusy.get()) {
                    runCatching { bgPool.execute { flushArchives() } }
                }
            }
        }, 4, 4, TimeUnit.SECONDS)
    }

    private fun recoverOrphanSessionsOnStartup() {
        var recovered = false
        synchronized(lock) {
            val sessions = loadSessions()
            val it = sessions.keys()
            val activeIds = mutableListOf<String>()
            while (it.hasNext()) {
                val sid = it.next()
                val phase = sessions.optJSONObject(sid)?.optStr("phase", "idle") ?: "idle"
                if (phase in ACTIVE_PHASES) activeIds.add(sid)
            }
            for (sid in activeIds) {
                val s = sessions.optJSONObject(sid) ?: continue
                s.put("phase", "release_pending")
                s.put("detail", "controller_restarted")
                s.put("reason", "controller_restarted")
                s.put("updated_at", LocalStateStore.utcStamp())
                recovered = true
            }
            if (recovered) {
                saveSessions(sessions)
            }
        }
        if (recovered) {
            store.appendEvent(null, "controller_restarted")
        }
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
                    .put("civitai_key", secrets.optStr("civitai_key", "").isNotEmpty())
                    .put("huggingface_token", secrets.optStr("huggingface_token", "").isNotEmpty())
            )
            .put("mappings", getMappings())
            .put("plugins", pState.getJSONArray("items"))
            .put("plugin_conflicts", pState.getJSONArray("conflicts"))
            .put("plugin_deploy", pState.opt("active_job") ?: JSONObject.NULL)
            .put("archive_pending", store.getObject("outbox.json").length())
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
            val v = if (body.isNull(k)) "" else body.optStr(k, "").trim()
            if (v.isEmpty()) cur.remove(k) else cur.put(k, v)
        }
        store.putObject("download-secrets.json", cur)
        return JSONObject()
            .put("civitai_key", cur.optStr("civitai_key", "").isNotEmpty())
            .put("huggingface_token", cur.optStr("huggingface_token", "").isNotEmpty())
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
            val phase = sessions.optJSONObject(sid)?.optStr("phase", "idle") ?: "idle"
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
            val phase = sessions.optJSONObject(it.next())?.optStr("phase", "idle") ?: "idle"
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
        val gpu = req.optStr("gpu", "L4").trim().uppercase()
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
            if (gpu != "CPU") {
                compilePluginPlan(mappings)
            }
            JSONObject()
                .put("id", sid)
                .put("alloc_id", sid)
                .put("alloc_ids", JSONArray().put(sid))
                .put("phase", "queued")
                .put("detail", "preflight_recheck")
                .put("mode", if (gpu == "CPU") "download_only" else "comfyui")
                .put("gpu", gpu)
                .put("high_memory", highMem)
                .put("progress", 0)
                .put("retry_attempt", 0)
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
                    workerSeen.remove(sid)
                    inProgress[sid] = true
                }
        }
        notifyActiveChanged()
        store.appendEvent(sid, "session_queued", JSONObject().put("gpu", gpu))
        bgPool.execute { launchSession(sid, mappings) }
        return publicSessionJson(session)
    }

    private fun sleepInterruptible(ms: Long): Boolean {
        val deadline = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < deadline) {
            if (shuttingDown.get()) return false
            try {
                Thread.sleep(minOf(500L, (deadline - System.currentTimeMillis()).coerceAtLeast(1L)))
            } catch (_: InterruptedException) {
                return false
            }
        }
        return !shuttingDown.get()
    }

    private fun recordAllocIdLocked(session: JSONObject, allocId: String) {
        if (allocId.isEmpty()) return
        val arr = session.optJSONArray("alloc_ids") ?: JSONArray().also { session.put("alloc_ids", it) }
        for (i in 0 until arr.length()) {
            if (arr.optStr(i) == allocId) return
        }
        arr.put(allocId)
    }

    private fun allocateWithRetry(sid: String, gpu: String, highMem: Boolean, initialAllocId: String): LocalColabAssignment {
        val delays = intArrayOf(5, 10, 16)
        var allocId = initialAllocId
        for (attempt in 0..delays.size) {
            try {
                return colab.allocate(allocId, gpu, highMem)
            } catch (ex: LocalProblemException) {
                if (ex.code !in RETRYABLE_ALLOC_CODES || attempt >= delays.size) {
                    throw ex
                }
                // Check if Colab actually created the assignment despite a transient 503/timeout/connection error.
                var reconcileConfirmedAbsent = false
                val existing = try {
                    val ep = colab.reconcile(allocId, gpu, highMem)
                    if (ep == null) {
                        reconcileConfirmedAbsent = true
                        null
                    } else {
                        colab.lookup(ep)
                    }
                } catch (_: Exception) {
                    null
                }
                if (existing != null) return existing

                val shouldContinue = synchronized(lock) {
                    val latest = getSession(sid)
                    if (latest == null || latest.optStr("phase") != "allocating" || shuttingDown.get()) {
                        false
                    } else {
                        updateSession(sid, "allocating") {
                            it.put("detail", "retrying_allocation")
                            it.put("progress", 4)
                            it.put("error", JSONObject.NULL)
                            it.put("retry_attempt", attempt + 1)
                        }
                        true
                    }
                }
                if (!shouldContinue) throw ex
                if (!sleepInterruptible(delays[attempt] * 1000L)) throw ex

                val nextAllocId = synchronized(lock) {
                    val latest = getSession(sid)
                    if (latest == null || latest.optStr("phase") != "allocating" || shuttingDown.get()) {
                        null
                    } else if (reconcileConfirmedAbsent) {
                        val rotated = UUID.randomUUID().toString()
                        updateSession(sid, null) {
                            it.put("alloc_id", rotated)
                            recordAllocIdLocked(it, rotated)
                        }
                        rotated
                    } else {
                        // Reconcile threw or could not verify absence: reuse the same allocId idempotently.
                        allocId
                    }
                } ?: throw ex
                allocId = nextAllocId
            }
        }
        throw LocalProblemException("colab_allocation_503", "Colab could not allocate runtime.", 503)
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

            val allocId = synchronized(lock) {
                val latest = getSession(sid)
                if (latest == null || latest.optStr("phase") != "queued" || shuttingDown.get()) {
                    null
                } else {
                    val aid = latest.optStr("alloc_id", "").ifEmpty { sid }
                    updateSession(sid, "allocating") {
                        it.put("detail", "requesting_selected_gpu")
                        it.put("progress", 4)
                        it.put("allocation_attempted", true)
                        it.put("allocation_at", LocalGoogleAndDrive.nowEpoch())
                        it.put("alloc_id", aid)
                        recordAllocIdLocked(it, aid)
                    }
                    aid
                }
            } ?: return

            val assigned = allocateWithRetry(sid, gpu, highMem, allocId)

            val proceededToBoot = synchronized(lock) {
                val latest = getSession(sid)
                if (latest == null || latest.optStr("phase") != "allocating" || shuttingDown.get()) {
                    if (latest != null) {
                        updateSession(sid, "release_pending") {
                            it.put("endpoint", assigned.endpoint)
                            it.put("detail", "stop_requested_during_allocation")
                        }
                    }
                    false
                } else {
                    updateSession(sid, "booting") {
                        it.put("detail", "uploading_worker")
                        it.put("endpoint", assigned.endpoint)
                        it.put("progress", 8)
                        it.put("booted_at", LocalGoogleAndDrive.nowEpoch())
                    }
                    true
                }
            }
            if (!proceededToBoot) return

            val (driveAccess, driveLife) = google.getAccessToken("drive")
            nextDriveRefresh[sid] = LocalGoogleAndDrive.nowEpoch() + (driveLife - 180).coerceAtLeast(30)

            val latest = getSession(sid) ?: return
            val pluginPlan = if (isCpu) null else compilePluginPlan(mappings)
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
                .put("required_nodes", pluginPlan?.getJSONArray("required_nodes") ?: JSONArray(mappings.optJSONArray("required_nodes")?.toString() ?: "[]"))
                .put("required_models", mappings.optJSONObject("required_models") ?: JSONObject())
                .put("plugin_nodes", pluginPlan?.getJSONArray("custom_nodes") ?: JSONArray())
                .put("plugin_extra_pip", pluginPlan?.getJSONArray("extra_pip") ?: JSONArray())
                .put("plugin_comfy_commit", pluginPlan?.opt("comfy_commit") ?: JSONObject.NULL)
                .put("plugin_comfy_settings", pluginPlan?.getJSONObject("comfy_settings") ?: JSONObject())
                .put("plugin_preload_models", pluginPlan?.getJSONObject("preload_models") ?: JSONObject())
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
                if (!attempted) {
                    it.put("password", JSONObject.NULL)
                    it.put("worker_key", JSONObject.NULL)
                }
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
                val phase = sessions.optJSONObject(sid)?.optStr("phase", "idle") ?: "idle"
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
        val phase = cur.optStr("phase", "idle")
        if (phase == "stopping" || phase == "release_pending") {
            releaseOne(sid, cur)
            return
        }
        if (phase != "booting" && phase != "running") return
        val now = LocalGoogleAndDrive.nowEpoch()
        if (phase == "booting") {
            val bootedAt = cur.optLong("booted_at", cur.optLong("at", now))
            if (now - bootedAt > 900L) {
                var timedOut = false
                synchronized(lock) {
                    val latest = getSession(sid)
                    if (latest != null && latest.optStr("phase") == "booting") {
                        updateSession(sid, "release_pending") {
                            it.put("detail", "startup_timeout")
                            it.put("reason", "startup_failed")
                            if (it.optStr("error", "").isEmpty()) {
                                it.put("error", "The runtime did not become ready before the startup deadline.")
                            }
                        }
                        timedOut = true
                    }
                }
                if (timedOut) colab.stopKeepalive(sid)
                return
            }
        }
        val allocAt = cur.optLong("allocation_at", cur.optLong("at", now))
        val maxMin = cur.optInt("max_runtime_minutes", 240)
        if (now - allocAt > (maxMin + 4L) * 60L) {
            stopSession(sid, "runtime_limit")
            return
        }
        val ep = cur.optStr("endpoint", "")
        if (ep.isEmpty()) return
        try {
            val assignment = colab.lookup(ep)
            if (assignment == null) {
                colab.stopKeepalive(sid)
                workerSeen.remove(sid)
                nextDriveRefresh.remove(sid)
                tunnelProvisions.remove(sid)
                var ended = false
                synchronized(lock) {
                    val latest = getSession(sid)
                    val latestPhase = latest?.optStr("phase", "idle")
                    if (latest != null && latestPhase in ACTIVE_PHASES) {
                        updateSession(sid, if (latestPhase == "booting") "failed" else "stopped") {
                            it.put("detail", "colab_assignment_ended")
                            it.put("release_confirmed", true)
                            it.put("workbench_available", false)
                            it.put("url", JSONObject.NULL)
                            it.put("password", JSONObject.NULL)
                            it.put("worker_key", JSONObject.NULL)
                        }
                        ended = true
                    }
                }
                if (ended) notifyActiveChanged()
                return
            }
            colab.touchKeepalive(sid, assignment)
            if ((nextDriveRefresh[sid] ?: 0L) <= now) {
                val (acc, life) = google.getAccessToken("drive")
                val payload = JSONObject().put("access_token", acc).put("expires_at", now + life)
                colab.uploadFile(assignment, "xicolab-${sid.replace("-", "")}-drive.json", payload.toString().toByteArray(StandardCharsets.UTF_8))
                nextDriveRefresh[sid] = now + (life - 180).coerceAtLeast(30)
                notifyActiveChanged()
            }
            val status = colab.remoteJson(assignment, "xicolab-${sid.replace("-", "")}-status.json")
                ?: throw IllegalStateException("worker has not reported status")
            if (kotlin.math.abs(now - status.optLong("updated_at", 0L)) > 100L) {
                throw IllegalStateException("stale worker status")
            }
            workerSeen[sid] = now
            val wState = status.optStr("state", "booting")
            val incomingUrl = status.optStr("url", "")
            val publish = wState == "running" && WORKBENCH_RX.matches(incomingUrl)
            val verified = publish && (
                (phase == "running" && cur.optStr("url", "") == incomingUrl) ||
                    isWorkbenchReachable(incomingUrl, cur.optStr("password", ""))
                )
            if (wState == "failed") {
                var failed = false
                synchronized(lock) {
                    val latest = getSession(sid)
                    if (latest != null && latest.optStr("phase") in setOf("booting", "running")) {
                        updateSession(sid, "release_pending") {
                            if (status.has("progress") && !status.isNull("progress")) {
                                it.put("progress", status.optInt("progress", it.optInt("progress", 0)))
                            }
                            for (k in listOf("gpu_name", "mode", "mounts", "events")) {
                                if (status.has(k) && !status.isNull(k)) it.put(k, status.get(k))
                            }
                            it.put("detail", "worker_failed")
                            it.put("reason", "startup_failed")
                            it.put("workbench_available", false)
                            it.put("error", status.optStr("error", "Worker failed.").take(340))
                        }
                        failed = true
                    }
                }
                if (failed) colab.stopKeepalive(sid)
                return
            }
            val nextPhase = when {
                verified -> "running"
                wState == "draining" || wState == "drained" -> "stopping"
                phase == "running" -> "running"
                else -> "booting"
            }
            var stoppedByWorker = false
            synchronized(lock) {
                val latest = getSession(sid)
                if (latest == null || latest.optStr("phase") !in setOf("booting", "running")) return
                updateSession(sid, nextPhase) { s ->
                    s.put("detail", if (verified) status.optStr("detail", "ready") else if (publish) "waiting_public_tunnel" else status.optStr("detail", "booting"))
                    s.put("progress", if (verified) 100 else if (publish) 94 else status.optInt("progress", 10))
                    for (k in listOf("busy", "queue_running", "queue_pending", "idle_seconds", "health", "flush", "gpu_name", "mode", "mounts", "tasks", "events")) {
                        if (status.has(k) && !status.isNull(k)) s.put(k, status.get(k))
                    }
                    if (verified) {
                        s.put("url", incomingUrl)
                        s.put("workbench_available", true)
                        s.put("error", JSONObject.NULL)
                    } else {
                        s.put("workbench_available", false)
                    }
                    if (nextPhase == "stopping") {
                        s.put("stop_deadline", now + 75L)
                        s.put("drain_sent", true)
                        if (status.optStr("health") == "failed") {
                            s.put("error", status.optStr("error", "Worker health failed.").take(340))
                        }
                        s.put("reason", status.optStr("stop_reason", "worker_draining"))
                    }
                }
                stoppedByWorker = nextPhase == "stopping"
            }
            if (stoppedByWorker) {
                colab.stopKeepalive(sid)
            }
            val needQuickTunnel = status.optInt("need_quick_tunnel", 0)
            if (needQuickTunnel > 0 && wState == "booting") {
                maybeProvisionQuickTunnel(sid, assignment, needQuickTunnel)
            }
        } catch (_: Exception) {
            if (phase == "running") {
                val lastSeen = workerSeen.putIfAbsent(sid, now) ?: now
                if (now - lastSeen > 120L) {
                    stopSession(sid, "worker_unreachable")
                }
            }
        }
    }

    private fun maybeProvisionQuickTunnel(sid: String, assignment: LocalColabAssignment, reqSeq: Int) {
        if (shuttingDown.get()) return
        if (tunnelProvisions[sid] == reqSeq) return
        tunnelProvisions[sid] = reqSeq
        bgPool.execute {
            provisionQuickTunnelForWorker(sid, assignment, reqSeq)
        }
    }

    private fun validateQuickTunnelPayload(raw: String): ByteArray? {
        if (raw.isBlank() || raw.length > 32_768) return null
        return try {
            val root = JSONObject(raw)
            if (!root.optBoolean("success", false)) return null
            val res = root.optJSONObject("result") ?: return null
            val hostname = res.optStr("hostname", "").trim().lowercase(Locale.ROOT)
            val id = res.optStr("id", "").trim()
            val accountTag = res.optStr("account_tag", "").trim()
            val secret = res.optStr("secret", "").trim()
            if (!QUICK_HOST_RX.matches(hostname) || id.isEmpty() || accountTag.isEmpty() || secret.isEmpty() || secret.length > 512) {
                return null
            }
            val name = res.optStr("name", "qt").trim().take(120)
            JSONObject()
                .put("success", true)
                .put(
                    "result",
                    JSONObject()
                        .put("id", id)
                        .put("name", name)
                        .put("hostname", hostname)
                        .put("account_tag", accountTag)
                        .put("secret", secret)
                )
                .put("errors", JSONArray())
                .toString()
                .toByteArray(StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun provisionQuickTunnelForWorker(sid: String, assignment: LocalColabAssignment, reqSeq: Int) {
        val delays = longArrayOf(2L, 3L, 4L, 5L, 6L, 7L, 8L, 10L, 10L, 12L, 15L)
        var uploaded = false
        try {
            for (attempt in 0..delays.size) {
                if (shuttingDown.get()) return
                val cur = synchronized(lock) { getSession(sid) }
                if (cur == null || cur.optStr("phase") != "booting") return
                if (tunnelProvisions[sid] != reqSeq) return
                try {
                    val (code, body) = LocalGoogleAndDrive.httpCall(
                        method = "POST",
                        urlStr = QUICK_TUNNEL_URL,
                        headers = mapOf(
                            "Content-Type" to "application/json",
                            "User-Agent" to QUICK_TUNNEL_UA
                        ),
                        body = ByteArray(0),
                        readTimeoutMs = 20_000,
                        maxBytes = 32_768
                    )
                    if (code == 200) {
                        val clean = validateQuickTunnelPayload(body)
                        if (clean != null) {
                            colab.uploadFile(assignment, "xicolab-${sid.replace("-", "")}-tunnel.json", clean)
                            uploaded = true
                            return
                        }
                    }
                } catch (_: Exception) {
                    // retry on transient network or 429 errors
                }
                if (attempt < delays.size) {
                    try {
                        Thread.sleep(delays[attempt] * 1_000L)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
        } finally {
            if (!uploaded && tunnelProvisions[sid] == reqSeq) {
                tunnelProvisions.remove(sid)
            }
        }
    }

    private fun releaseOne(sid: String, cur: JSONObject) {
        colab.stopKeepalive(sid)
        val now = LocalGoogleAndDrive.nowEpoch()
        val curPhase = cur.optStr("phase", "release_pending")
        val stopDeadline = cur.optLong("stop_deadline", 0L)
        try {
            var ep = cur.optStr("endpoint", "")
            val reconciledEndpoints = LinkedHashSet<String>()
            if (ep.isNotEmpty()) reconciledEndpoints.add(ep)

            val candidateIds = LinkedHashSet<String>()
            cur.optJSONArray("alloc_ids")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val id = arr.optStr(i).trim()
                    if (id.isNotEmpty()) candidateIds.add(id)
                }
            }
            cur.optStr("alloc_id", "").trim().takeIf { it.isNotEmpty() }?.let { candidateIds.add(it) }
            candidateIds.add(sid)

            val gpu = cur.optStr("gpu", "L4")
            val highMem = cur.optBoolean("high_memory", false)

            if (ep.isEmpty() && cur.optBoolean("allocation_attempted", false)) {
                for (aid in candidateIds) {
                    val found = colab.reconcile(aid, gpu, highMem)
                    if (!found.isNullOrEmpty()) {
                        reconciledEndpoints.add(found)
                        if (ep.isEmpty()) ep = found
                    }
                }
                if (reconciledEndpoints.isEmpty() && now - cur.optLong("allocation_at", now) < 180L) {
                    return
                }
            }
            if (ep.isNotEmpty() && curPhase == "stopping" && now < stopDeadline) {
                val a = colab.lookup(ep)
                if (a != null) {
                    if (!cur.optBoolean("drain_sent", false) && cur.optStr("url", "").isNotEmpty()) {
                        val drainOk = runCatching {
                            workerCall(cur, "drain", JSONObject(), 10_000)
                            true
                        }.getOrDefault(false)
                        if (drainOk) {
                            updateSession(sid, null) { it.put("drain_sent", true) }
                        }
                    }
                    val w = colab.remoteJson(a, "xicolab-${sid.replace("-", "")}-status.json")
                    if (w?.optStr("state") != "drained") return
                    updateSession(sid, null) { it.put("flush", w.opt("flush") ?: JSONObject.NULL) }
                }
            }
            if (cur.optBoolean("allocation_attempted", false) && candidateIds.size > 1 && cur.optStr("endpoint", "").isNotEmpty()) {
                val primaryAllocId = cur.optStr("alloc_id", "")
                for (aid in candidateIds) {
                    if (aid == primaryAllocId) continue
                    val found = colab.reconcile(aid, gpu, highMem)
                    if (!found.isNullOrEmpty()) reconciledEndpoints.add(found)
                }
            }
            for (targetEp in reconciledEndpoints) {
                colab.release(targetEp)
            }
            val reason = cur.optStr("reason", "")
            val finalPhase = if (reason == "startup_failed" || reason == "worker_health_lost") "failed" else "stopped"
            updateSession(sid, finalPhase) {
                it.put("detail", "release_confirmed")
                it.put("release_confirmed", true)
                it.put("workbench_available", false)
                it.put("url", JSONObject.NULL)
                it.put("password", JSONObject.NULL)
                it.put("worker_key", JSONObject.NULL)
            }
            workerSeen.remove(sid)
            nextDriveRefresh.remove(sid)
            tunnelProvisions.remove(sid)
            notifyActiveChanged()
        } catch (_: Exception) {
            if (curPhase == "stopping" && LocalGoogleAndDrive.nowEpoch() < stopDeadline) {
                return
            }
            updateSession(sid, "release_pending") { it.put("detail", "release_unconfirmed") }
        }
    }

    fun stopSession(sessionId: String?, reason: String = "requested"): JSONObject {
        val target = getSession(sessionId) ?: return publicSessionJson(null)
        val sid = target.getString("id")
        colab.stopKeepalive(sid)
        val phase = target.optStr("phase", "idle")
        if (phase in ACTIVE_PHASES && phase != "stopping" && phase != "release_pending") {
            updateSession(sid, "stopping") {
                it.put("detail", "stop_requested")
                it.put("reason", reason)
                it.put("stop_deadline", LocalGoogleAndDrive.nowEpoch() + if (it.optStr("url", "").isNotEmpty()) 80L else 0L)
            }
        }
        return publicSessionJson(getSession(sid))
    }

    fun dismissSession(sessionId: String): JSONObject {
        synchronized(lock) {
            val sessions = loadSessions()
            val t = sessions.optJSONObject(sessionId) ?: throw LocalProblemException("session_missing", "Session not found.", 404)
            if (t.optStr("phase") in ACTIVE_PHASES || inProgress.containsKey(sessionId)) {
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
        if (!cur.optBoolean("workbench_available", true)) {
            throw LocalProblemException("worker_not_running", "Workbench tunnel is still verifying.", 409)
        }
        return JSONObject()
            .put("url", cur.getString("url"))
            .put("username", "xicolab")
            .put("password", cur.getString("password"))
    }

    fun submitDownload(req: JSONObject, sessionId: String?): JSONObject {
        val sid = sessionId ?: req.optStr("session_id", "").ifEmpty { null }
        val cur = requireRunning(sid, preferCpu = sid == null)
        val target = req.optStr("target", "")
        val folders = cur.optJSONObject("folders")
        if (folders?.optJSONObject(target)?.optBoolean("writable", false) != true) {
            throw LocalProblemException("download_mapping_required", "Select a writable Drive folder for this model category.", 422)
        }
        val data = normalizeDownloadPayload(JSONObject(req.toString()))
        val secrets = store.getObject("download-secrets.json")
        when (data.optStr("source")) {
            "civitai" -> data.put("credential", secrets.optStr("civitai_key", "").ifEmpty { JSONObject.NULL })
            "huggingface" -> data.put("credential", secrets.optStr("huggingface_token", "").ifEmpty { JSONObject.NULL })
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
        if (!NODE_NAME_RE.matches(nodeName)) {
            throw LocalProblemException("validation_error", "Invalid custom node name.", 422)
        }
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
        val path = req.optStr("path", "/").trim()
        if (!path.startsWith("/") || path.startsWith("//") || path.startsWith("/_xicolab") || ".." in path ||
            path.any { it == '\r' || it == '\n' || it == '\u0000' || it == '\\' }
        ) {
            throw LocalProblemException("validation_error", "Invalid ComfyUI proxy path.", 422)
        }
        val method = req.optStr("method", "GET").trim().uppercase(Locale.US)
        if (method !in ALLOWED_PROXY_METHODS) {
            throw LocalProblemException("validation_error", "Unsupported ComfyUI proxy method: $method", 422)
        }
        val basic = Base64.encodeToString("xicolab:${cur.getString("password")}".toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val headers = mutableMapOf("Authorization" to "Basic $basic")
        val bodyBytes = if (req.has("body") && !req.isNull("body")) {
            headers["Content-Type"] = "application/json"
            req.get("body").toString().toByteArray(StandardCharsets.UTF_8)
        } else null
        val resp = try {
            LocalGoogleAndDrive.httpCallRaw(
                method,
                cur.getString("url") + path,
                headers,
                bodyBytes,
                readTimeoutMs = 45_000,
                maxBytes = COMFY_PROXY_MAX_BYTES,
                truncateOnLimit = true
            )
        } catch (ex: IOException) {
            throw LocalProblemException("comfy_unreachable", "ComfyUI endpoint is unreachable: ${ex.message ?: "I/O error"}", 502)
        }
        val text = resp.text()
        val parsed: Any = if (!resp.truncated && "application/json" in resp.contentType.lowercase(Locale.US)) {
            runCatching { JSONTokener(text).nextValue() ?: JSONObject.NULL }.getOrElse { text.take(65536) }
        } else {
            text.take(65536)
        }
        return JSONObject()
            .put("status", resp.status)
            .put("content_type", resp.contentType)
            .put("truncated", resp.truncated)
            .put("data", parsed)
            .put("session_id", cur.getString("id"))
    }

    // --- Feedback & Drive Archiving ---

    fun submitFeedback(req: JSONObject, localToken: String): JSONObject {
        var text = req.optStr("text", "").trim()
        if (text.isEmpty() || text.length > 8000) {
            throw LocalProblemException("validation_error", "Feedback text must be between 1 and 8000 characters.", 422)
        }
        val category = req.optStr("category", "general").trim().ifEmpty { "general" }
        if (!FEEDBACK_SLUG_RE.matches(category)) {
            throw LocalProblemException("validation_error", "Invalid feedback category.", 422)
        }
        val mappings = getMappings()
        val logsBind = mappings.optJSONObject("folders")?.optJSONObject("logs")
            ?: throw LocalProblemException("archive_folder_missing", "Set a Drive logs mapping to archive feedback.", 422)
        val logsFolder = google.resolveFolder(logsBind.getString("folder_id"), logsBind.optStr("relative", ""), true)
        val folderId = logsFolder.getString("id")

        // Redact every local secret before persisting or archiving to Drive.
        val secretsToRedact = mutableListOf<String>()
        if (localToken.isNotEmpty()) secretsToRedact.add(localToken)
        val dlSecrets = store.getObject("download-secrets.json")
        for (k in listOf("civitai_key", "huggingface_token")) {
            dlSecrets.optStr(k, "").takeIf { it.isNotEmpty() }?.let { secretsToRedact.add(it) }
        }
        val grants = store.getObject("grants.json")
        val git = grants.keys()
        while (git.hasNext()) {
            val g = grants.optJSONObject(git.next()) ?: continue
            for (k in listOf("access", "refresh")) {
                g.optStr(k, "").takeIf { it.isNotEmpty() }?.let { secretsToRedact.add(it) }
            }
        }
        val driveOAuth = store.getObject("drive-oauth.json")
        driveOAuth.optStr("client_secret", "").takeIf { it.isNotEmpty() }?.let { secretsToRedact.add(it) }
        val sessions = loadSessions()
        val sit = sessions.keys()
        while (sit.hasNext()) {
            val s = sessions.optJSONObject(sit.next()) ?: continue
            for (k in listOf("password", "worker_key")) {
                s.optStr(k, "").takeIf { it.isNotEmpty() }?.let { secretsToRedact.add(it) }
            }
        }
        for (secret in secretsToRedact) {
            text = text.replace(secret, "[redacted]")
        }

        val current = getSession(null)
        val publicSess = publicSessionJson(current)
        publicSess.remove("workbench_url")
        val archiveId = UUID.randomUUID().toString().replace("-", "")
        val row = JSONObject()
            .put("at", LocalStateStore.utcStamp())
            .put("archive_id", archiveId)
            .put("session_id", current?.optStr("id", "")?.ifEmpty { null } ?: JSONObject.NULL)
            .put("event", "feedback")
            .put("category", category)
            .put("text", text)
            .put("session", publicSess)

        store.appendEvent(current?.optStr("id", "")?.ifEmpty { null }, "feedback", JSONObject().put("category", category).put("archive_id", archiveId))
        val driveEmail = google.statusJson().optStr("drive", "")
        synchronized(archiveLock) {
            val outbox = store.getObject("outbox.json")
            outbox.put(
                archiveId,
                JSONObject()
                    .put("folder", folderId)
                    .put("row", row)
                    .put("drive_email", driveEmail)
            )
            store.putObject("outbox.json", outbox)
        }
        bgPool.execute { flushArchives() }
        return JSONObject().put("id", archiveId).put("state", "queued_for_drive")
    }

    fun getArchiveStatus(archiveId: String): JSONObject {
        synchronized(archiveLock) {
            val archived = store.getObject("archived.json")
            if (archived.has(archiveId)) {
                return JSONObject()
                    .put("id", archiveId)
                    .put("state", "saved_to_drive")
                    .put("saved_at", archived.optStr(archiveId, LocalStateStore.utcStamp()))
            }
            val outbox = store.getObject("outbox.json")
            if (outbox.has(archiveId)) {
                return JSONObject()
                    .put("id", archiveId)
                    .put("state", "queued_for_drive")
                    .put("saved_at", JSONObject.NULL)
            }
        }
        throw LocalProblemException("archive_missing", "Archive record not found.", 404)
    }

    private fun flushArchives() {
        if (!archiveBusy.compareAndSet(false, true)) return
        try {
            val account = google.statusJson().optStr("drive", "")
            if (account.isEmpty()) return
            val eligible = mutableListOf<Pair<String, JSONObject>>()
            synchronized(archiveLock) {
                val outbox = store.getObject("outbox.json")
                val it = outbox.keys()
                while (it.hasNext() && eligible.size < 4) {
                    val key = it.next()
                    val item = outbox.optJSONObject(key) ?: continue
                    if (item.optStr("drive_email", "") == account) {
                        eligible.add(key to JSONObject(item.toString()))
                    }
                }
            }
            for ((key, item) in eligible) {
                val folder = item.optStr("folder", "")
                val row = item.optJSONObject("row")
                val uploaded = if (folder.isNotEmpty() && row != null) {
                    runCatching {
                        google.archiveEvent(folder, row)
                        true
                    }.getOrDefault(false)
                } else {
                    false
                }
                if (uploaded) {
                    synchronized(archiveLock) {
                        val archived = store.getObject("archived.json")
                        archived.put(key, LocalStateStore.utcStamp())
                        // Cap archive receipts history
                        if (archived.length() > 500) {
                            val keys = mutableListOf<String>()
                            val kit = archived.keys()
                            while (kit.hasNext()) keys.add(kit.next())
                            val trimmed = JSONObject()
                            for (k in keys.takeLast(500)) trimmed.put(k, archived.get(k))
                            store.putObject("archived.json", trimmed)
                        } else {
                            store.putObject("archived.json", archived)
                        }
                        val outbox = store.getObject("outbox.json")
                        outbox.remove(key)
                        store.putObject("outbox.json", outbox)
                    }
                } else {
                    // Rotate failed entry to the back of outbox.json so broken entries cannot head-of-line block newer ones.
                    synchronized(archiveLock) {
                        val outbox = store.getObject("outbox.json")
                        val existing = outbox.opt(key)
                        if (existing != null) {
                            val rotated = JSONObject()
                            val kit = outbox.keys()
                            while (kit.hasNext()) {
                                val k = kit.next()
                                if (k != key) rotated.put(k, outbox.get(k))
                            }
                            rotated.put(key, existing)
                            store.putObject("outbox.json", rotated)
                        }
                    }
                }
            }
        } finally {
            archiveBusy.set(false)
        }
    }

    // --- Plugin protocol ---

    private fun latestPluginJobSnapshot(): JSONObject? = synchronized(pluginJobLock) {
        if (pluginJobs.isEmpty()) return@synchronized null
        val active = pluginJobs.values.filter { it.optStr("state") in ACTIVE_PLUGIN_JOB_STATES }
        val pool = active.ifEmpty { pluginJobs.values.toList() }
        val latest = pool.maxByOrNull { it.optLong("at", 0L) } ?: return@synchronized null
        JSONObject(latest.toString())
    }

    fun pluginsListJson(): JSONObject {
        val plugins = store.getObject("plugins.json")
        val records = mutableListOf<JSONObject>()
        val it = plugins.keys()
        while (it.hasNext()) plugins.optJSONObject(it.next())?.let { records.add(it) }
        val items = JSONArray()
        records.sortedWith(compareBy<JSONObject> { if (it.optBoolean("enabled", true)) 0 else 1 }.thenBy { it.optStr("id") })
            .forEach { items.put(pluginPublicJson(it)) }
        val activeJob = latestPluginJobSnapshot()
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
                val mid = m.optStr("id", "")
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
        val url = req.optStr("url", "").trim()
        val enabled = req.optBoolean("enabled", true)
        val autoFolders = req.optBoolean("auto_create_folders", true)
        val rootId = if (req.isNull("root_folder_id")) null else req.optStr("root_folder_id", "").ifEmpty { null }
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

        val now = LocalStateStore.utcStamp()
        val record = synchronized(lock) {
            val plugins = store.getObject("plugins.json")
            val rec = JSONObject()
                .put("id", pid)
                .put("enabled", enabled)
                .put("source_url", url)
                .put("manifest_url", manifestUrl)
                .put("raw_base", rawBase)
                .put("provider", provider)
                .put("installed_at", plugins.optJSONObject(pid)?.optStr("installed_at", now) ?: now)
                .put("updated_at", now)
                .put("warnings", collectManifestWarnings(manifest))
                .put("manifest", manifest)
            plugins.put(pid, rec)
            store.putObject("plugins.json", plugins)
            rec
        }
        store.appendEvent(null, "plugin_installed", JSONObject().put("plugin_id", pid))
        return JSONObject()
            .put("plugin", pluginPublicJson(record))
            .put("created_folders", JSONArray(created))
            .put("synced", synced)
            .put("warnings", record.getJSONArray("warnings"))
            .put("conflicts", pluginsListJson().getJSONArray("conflicts"))
    }

    fun pluginToggle(pluginId: String, enabled: Boolean): JSONObject {
        val rec = synchronized(lock) {
            val plugins = store.getObject("plugins.json")
            val r = plugins.optJSONObject(pluginId) ?: throw LocalProblemException("plugin_missing", "Plugin not found.", 404)
            r.put("enabled", enabled).put("updated_at", LocalStateStore.utcStamp())
            store.putObject("plugins.json", plugins)
            JSONObject(r.toString())
        }
        return JSONObject().put("plugin", pluginPublicJson(rec)).put("conflicts", pluginsListJson().getJSONArray("conflicts"))
    }

    fun pluginUpdate(pluginId: String): JSONObject {
        val (existing, sourceUrl, wasEnabled, prevVersion) = synchronized(lock) {
            val plugins = store.getObject("plugins.json")
            val ex = plugins.optJSONObject(pluginId) ?: throw LocalProblemException("plugin_missing", "Plugin not found.", 404)
            Quad(
                ex,
                ex.getString("source_url"),
                ex.optBoolean("enabled", true),
                ex.optJSONObject("manifest")?.optStr("version", "")?.ifEmpty { null }
            )
        }
        val (manifest, provider, manifestUrl, rawBase) = fetchPluginManifest(sourceUrl)
        val upstreamId = manifest.getString("id")
        if (upstreamId != pluginId) {
            throw LocalProblemException(
                "plugin_id_mismatch",
                "Upstream manifest id '$upstreamId' does not match installed plugin '$pluginId'.",
                422
            )
        }
        cachePluginConfigs(pluginId, manifest, rawBase)
        val mappings = getMappings()
        val synced = if (!google.statusJson().isNull("drive")) {
            syncPluginAssets(manifest, rawBase, mappings)
        } else JSONObject().put("workflows_synced", 0).put("inputs_synced", 0)

        val warnings = collectManifestWarnings(manifest)
        val now = LocalStateStore.utcStamp()
        val record = JSONObject()
            .put("id", pluginId)
            .put("enabled", wasEnabled)
            .put("source_url", sourceUrl)
            .put("manifest_url", manifestUrl)
            .put("raw_base", rawBase)
            .put("provider", provider)
            .put("installed_at", existing.optStr("installed_at", now))
            .put("updated_at", now)
            .put("warnings", warnings)
            .put("manifest", manifest)
        synchronized(lock) {
            val plugins = store.getObject("plugins.json")
            plugins.put(pluginId, record)
            store.putObject("plugins.json", plugins)
        }
        store.appendEvent(null, "plugin_updated", JSONObject().put("plugin_id", pluginId).put("version", manifest.optStr("version", "")))
        return JSONObject()
            .put("plugin", pluginPublicJson(record))
            .put("previous_version", prevVersion ?: JSONObject.NULL)
            .put("synced", synced)
            .put("warnings", warnings)
            .put("conflicts", pluginsListJson().getJSONArray("conflicts"))
    }

    fun pluginUninstall(pluginId: String, deleteWorkflows: Boolean): JSONObject {
        if (!PLUGIN_ID_RE.matches(pluginId)) {
            throw LocalProblemException("plugin_missing", "Plugin not found.", 404)
        }
        synchronized(lock) {
            val plugins = store.getObject("plugins.json")
            if (!plugins.has(pluginId)) throw LocalProblemException("plugin_missing", "Plugin not found.", 404)
            plugins.remove(pluginId)
            store.putObject("plugins.json", plugins)
            val configsBase = File(store.rootDir, "plugin-configs")
            val cfgDir = File(configsBase, pluginId)
            runCatching {
                if (configsBase.exists() && cfgDir.exists() &&
                    cfgDir.canonicalPath.startsWith(configsBase.canonicalPath + File.separator)
                ) {
                    cfgDir.deleteRecursively()
                }
            }
        }
        var wfDel = false
        if (deleteWorkflows && !google.statusJson().isNull("drive")) {
            val wfBind = getMappings().optJSONObject("folders")?.optJSONObject("workflows")
            if (wfBind != null) {
                runCatching {
                    val wfDir = google.resolveFolder(wfBind.getString("folder_id"), wfBind.optStr("relative", ""), true)
                    wfDel = google.trashChildFolder(wfDir.getString("id"), pluginId)
                }
            }
        }
        store.appendEvent(null, "plugin_uninstalled", JSONObject().put("plugin_id", pluginId))
        return JSONObject().put("ok", true).put("id", pluginId).put("workflows_deleted", wfDel)
    }

    fun pluginDeploy(pluginId: String, req: JSONObject): JSONObject {
        val rec = store.getObject("plugins.json").optJSONObject(pluginId)
            ?: throw LocalProblemException("plugin_missing", "Install the plugin before deploying.", 404)
        val gs = google.statusJson()
        if (gs.isNull("drive") || gs.isNull("colab")) {
            throw LocalProblemException("google_auth_required", "Authorize Google Drive and Colab before deploying a plugin.", 401)
        }
        val manifest = rec.getJSONObject("manifest")
        validatePluginManifest(manifest)
        val allModels = buildList {
            val arr = manifest.optJSONArray("models")
            if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(it) }
        }
        val wanted = req.optJSONArray("model_ids")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optStr(it, "").ifEmpty { null } }.toSet()
        }
        val selected = if (wanted == null) {
            allModels.filter { it.optBoolean("required", true) }
        } else {
            val matched = allModels.filter { it.optStr("id") in wanted }
            val unknown = wanted - matched.map { it.optStr("id") }.toSet()
            if (unknown.isNotEmpty()) {
                throw LocalProblemException("plugin_model_missing", "Unknown model ID(s): ${unknown.sorted().joinToString(", ")}", 422)
            }
            matched
        }
        val jobId = UUID.randomUUID().toString().replace("-", "")
        val items = JSONArray()
        selected.forEach { m ->
            items.put(
                JSONObject()
                    .put("id", m.optStr("id", ""))
                    .put("name", m.optStr("name", "").ifEmpty { inferModelFilename(m) ?: m.optStr("id", "") })
                    .put("target", m.optStr("target", ""))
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
            .put("plugin_name", manifest.optStr("name", pluginId))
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
        val snapshot = synchronized(pluginJobLock) {
            if (pluginJobs.values.any { it.optStr("state") in ACTIVE_PLUGIN_JOB_STATES }) {
                throw LocalProblemException("plugin_deploy_busy", "Another plugin deploy job is already running.", 409)
            }
            while (pluginJobs.size >= MAX_PLUGIN_JOB_HISTORY) {
                val oldestKey = pluginJobs.entries.minByOrNull { it.value.optLong("at", 0L) }?.key ?: break
                pluginJobs.remove(oldestKey)
                pluginCancelled.remove(oldestKey)
            }
            pluginJobs[jobId] = job
            pluginCancelled[jobId] = cancelFlag
            JSONObject(job.toString())
        }
        bgPool.execute { runPluginDeploy(jobId, rec, manifest, selected, req, cancelFlag) }
        return snapshot
    }

    fun getPluginJob(jobId: String): JSONObject = synchronized(pluginJobLock) {
        pluginJobs[jobId]?.let { JSONObject(it.toString()) }
            ?: throw LocalProblemException("plugin_job_missing", "Plugin deploy job not found.", 404)
    }

    fun cancelPluginJob(jobId: String): JSONObject = synchronized(pluginJobLock) {
        val job = pluginJobs[jobId] ?: throw LocalProblemException("plugin_job_missing", "Plugin deploy job not found.", 404)
        pluginCancelled[jobId]?.set(true)
        if (job.optStr("state") in ACTIVE_PLUGIN_JOB_STATES) {
            job.put("detail", "cancelling")
        }
        JSONObject(job.toString())
    }

    private fun updatePluginJob(jobId: String, mutate: (JSONObject) -> Unit) {
        synchronized(pluginJobLock) {
            val job = pluginJobs[jobId] ?: return
            mutate(job)
        }
    }

    private fun runPluginDeploy(
        jobId: String,
        rec: JSONObject,
        manifest: JSONObject,
        models: List<JSONObject>,
        req: JSONObject,
        cancelled: AtomicBoolean
    ) {
        if (synchronized(pluginJobLock) { !pluginJobs.containsKey(jobId) }) return
        var autoCpuSid: String? = null
        try {
            updatePluginJob(jobId) { it.put("state", "syncing_assets") }
            val autoFolders = req.optBoolean("auto_create_folders", true)
            val rootId = if (req.isNull("root_folder_id")) null else req.optStr("root_folder_id", "").ifEmpty { null }
            val (mappings, created) = ensurePluginFolders(manifest, autoFolders, rootId)
            updatePluginJob(jobId) { it.put("created_folders", JSONArray(created)) }
            if (req.optBoolean("sync_workflows", true)) {
                val synced = syncPluginAssets(manifest, rec.getString("raw_base"), mappings)
                updatePluginJob(jobId) {
                    it.put("workflows_synced", synced.optInt("workflows_synced", 0))
                    it.put("inputs_synced", synced.optInt("inputs_synced", 0))
                }
            }
            if (cancelled.get() || shuttingDown.get()) {
                updatePluginJob(jobId) { it.put("state", "cancelled") }
                return
            }

            val existing = checkExistingModelsOnDrive(manifest, mappings.optJSONObject("folders") ?: JSONObject())
            val pending = mutableListOf<Pair<Int, JSONObject>>()
            updatePluginJob(jobId) { job ->
                val items = job.getJSONArray("items")
                models.forEachIndexed { idx, m ->
                    if (existing[m.optStr("id")] == true) {
                        items.getJSONObject(idx).put("state", "skipped_exists")
                        job.put("skipped_models", job.optInt("skipped_models") + 1)
                    } else {
                        pending.add(idx to m)
                    }
                }
            }
            if (pending.isEmpty()) {
                updatePluginJob(jobId) { it.put("state", "succeeded") }
                return
            }

            var targetSid = findRunningSessionForTargets(pending.map { it.second.optStr("target") }.toSet())
            if (targetSid == null) {
                if (!req.optBoolean("auto_launch_cpu", true)) {
                    throw LocalProblemException("worker_not_running", "No running instance with required writable folders is available.", 409)
                }
                updatePluginJob(jobId) { it.put("state", "launching_cpu") }
                val launched = startSession(JSONObject().put("gpu", "CPU").put("idle_minutes", 15).put("max_runtime_minutes", 240))
                autoCpuSid = launched.getString("id")
                targetSid = autoCpuSid
                val deadline = LocalGoogleAndDrive.nowEpoch() + 360L
                var ready = false
                while (LocalGoogleAndDrive.nowEpoch() < deadline) {
                    if (cancelled.get() || shuttingDown.get()) {
                        updatePluginJob(jobId) { it.put("state", "cancelled") }
                        return
                    }
                    val s = getSession(autoCpuSid)
                    val p = s?.optStr("phase")
                    if (p == "running" && WORKBENCH_RX.matches(s.optStr("url", ""))) {
                        ready = true
                        break
                    }
                    if (p in setOf("failed", "stopped", "stopping", "release_pending")) {
                        throw LocalProblemException("cpu_launch_failed", s?.optStr("error", "CPU instance failed.") ?: "CPU instance failed.", 502)
                    }
                    if (!sleepInterruptible(1500L)) {
                        updatePluginJob(jobId) { it.put("state", "cancelled") }
                        return
                    }
                }
                if (!ready) {
                    throw LocalProblemException("cpu_launch_timeout", "Timed out waiting for temporary CPU download instance.", 504)
                }
            }

            updatePluginJob(jobId) { it.put("state", "downloading") }
            for ((idx, m) in pending) {
                if (cancelled.get() || shuttingDown.get()) {
                    updatePluginJob(jobId) { it.put("state", "cancelled") }
                    return
                }
                updatePluginJob(jobId) { it.getJSONArray("items").getJSONObject(idx).put("state", "downloading") }
                try {
                    val dl = submitDownload(m, targetSid)
                    val tid = dl.getString("id")
                    while (true) {
                        if (cancelled.get() || shuttingDown.get()) {
                            updatePluginJob(jobId) { it.put("state", "cancelled") }
                            return
                        }
                        val sess = getSession(targetSid)
                        val tState = sess?.optJSONObject("tasks")?.optJSONObject(tid)
                        var done = false
                        if (tState != null) {
                            val st = tState.optStr("state")
                            updatePluginJob(jobId) { job ->
                                val item = job.getJSONArray("items").getJSONObject(idx)
                                item.put("bytes", tState.optLong("bytes", 0L))
                                if (!tState.isNull("total_bytes")) item.put("total_bytes", tState.optLong("total_bytes"))
                                if (st == "succeeded") {
                                    item.put("state", "succeeded")
                                    job.put("completed_models", job.optInt("completed_models") + 1)
                                    done = true
                                } else if (st == "failed") {
                                    item.put("state", "failed").put("error", tState.optStr("error"))
                                    job.put("failed_models", job.optInt("failed_models") + 1)
                                    done = true
                                }
                            }
                            if (done) break
                        }
                        if (sess?.optStr("phase") != "running") {
                            updatePluginJob(jobId) { job ->
                                job.getJSONArray("items").getJSONObject(idx)
                                    .put("state", "failed")
                                    .put("error", "Download runtime stopped unexpectedly.")
                                job.put("failed_models", job.optInt("failed_models") + 1)
                            }
                            break
                        }
                        if (!sleepInterruptible(1000L)) {
                            updatePluginJob(jobId) { it.put("state", "cancelled") }
                            return
                        }
                    }
                } catch (ex: Exception) {
                    updatePluginJob(jobId) { job ->
                        job.getJSONArray("items").getJSONObject(idx).put("state", "failed").put("error", ex.message)
                        job.put("failed_models", job.optInt("failed_models") + 1)
                    }
                }
            }
            updatePluginJob(jobId) { job ->
                val failed = job.optInt("failed_models")
                job.put("state", if (failed > 0) "failed" else "succeeded")
                if (failed > 0) job.put("error", "$failed model(s) failed to download.")
            }
        } catch (ex: Exception) {
            updatePluginJob(jobId) { it.put("state", "failed").put("error", ex.message ?: "Deploy failed") }
        } finally {
            if (autoCpuSid != null && req.optBoolean("auto_release_cpu", true)) {
                runCatching { stopSession(autoCpuSid, "plugin_deploy_complete") }
            }
        }
    }

    fun shutdown() {
        shuttingDown.set(true)
        colab.stopKeepalive(null)
        val hasActive = synchronized(lock) {
            val sessions = loadSessions()
            val it = sessions.keys()
            val activeIds = mutableListOf<String>()
            while (it.hasNext()) {
                val sid = it.next()
                val phase = sessions.optJSONObject(sid)?.optStr("phase", "idle") ?: "idle"
                if (phase in ACTIVE_PHASES) activeIds.add(sid)
            }
            for (sid in activeIds) {
                val s = sessions.optJSONObject(sid) ?: continue
                s.put("phase", "release_pending")
                s.put("detail", "controller_shutdown")
                s.put("reason", "controller_shutdown")
                s.put("updated_at", LocalStateStore.utcStamp())
            }
            if (activeIds.isNotEmpty()) saveSessions(sessions)
            activeIds.isNotEmpty()
        }
        monitor.shutdownNow()
        runCatching { monitor.awaitTermination(3, TimeUnit.SECONDS) }
        if (hasActive && inProgress.isEmpty()) {
            val cleanup = Thread({ runCatching { tick() } }, "xicolab-shutdown-release").apply { isDaemon = true }
            cleanup.start()
            runCatching { cleanup.join(8_000L) }
        }
        bgPool.shutdownNow()
        colab.shutdown()
    }

    // --- Helpers ---

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun loadSessions(): JSONObject = store.getObject("sessions.json")
    private fun saveSessions(sessions: JSONObject) {
        val active = mutableListOf<Pair<String, JSONObject>>()
        val ended = mutableListOf<Pair<String, JSONObject>>()
        val it = sessions.keys()
        while (it.hasNext()) {
            val sid = it.next()
            val s = sessions.optJSONObject(sid) ?: continue
            if (s.optStr("phase", "idle") in ACTIVE_PHASES) active.add(sid to s)
            else ended.add(sid to s)
        }
        val keptEnded = ended.sortedByDescending { it.second.optLong("at", 0L) }.take(MAX_HISTORY_SESSIONS)
        val pruned = JSONObject()
        for ((sid, s) in keptEnded) pruned.put(sid, s)
        for ((sid, s) in active) pruned.put(sid, s)
        store.putObject("sessions.json", pruned)
    }

    private fun getSession(sessionId: String?): JSONObject? {
        val sessions = loadSessions()
        if (!sessionId.isNullOrBlank()) return sessions.optJSONObject(sessionId)
        val list = mutableListOf<JSONObject>()
        val it = sessions.keys()
        while (it.hasNext()) sessions.optJSONObject(it.next())?.let { list.add(it) }
        return list.sortedWith(
            compareByDescending<JSONObject> { if (it.optStr("phase") in ACTIVE_PHASES) 1 else 0 }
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
                if (s.optStr("phase") == "running" && WORKBENCH_RX.matches(s.optStr("url", ""))) all.add(s)
            }
            all.sortedWith(
                compareByDescending<JSONObject> {
                    if (preferCpu) (if (it.optStr("gpu") == "CPU") 1 else 0) else (if (it.optStr("gpu") != "CPU") 1 else 0)
                }.thenByDescending { it.optLong("at", 0L) }
            ).firstOrNull()
        }
        if (cur == null || cur.optStr("phase") != "running" || !WORKBENCH_RX.matches(cur.optStr("url", ""))) {
            throw LocalProblemException("worker_not_running", "No running runtime is available.", 409)
        }
        return cur
    }

    private fun requireRunningGpu(sessionId: String?): JSONObject {
        val cur = requireRunning(sessionId, preferCpu = false)
        if (cur.optStr("gpu") == "CPU") throw LocalProblemException("cpu_mode_no_canvas", "CPU download mode does not run ComfyUI.", 409)
        return cur
    }

    private fun findRunningSessionForTargets(needed: Set<String>): String? {
        val sessions = loadSessions()
        val list = mutableListOf<JSONObject>()
        val it = sessions.keys()
        while (it.hasNext()) {
            val s = sessions.optJSONObject(it.next()) ?: continue
            if (s.optStr("phase") == "running" && WORKBENCH_RX.matches(s.optStr("url", ""))) list.add(s)
        }
        val ordered = list.sortedWith(
            compareByDescending<JSONObject> { if (it.optStr("gpu") == "CPU") 1 else 0 }
                .thenByDescending { it.optLong("at", 0L) }
        )
        for (s in ordered) {
            val f = s.optJSONObject("folders") ?: continue
            if (needed.all { f.optJSONObject(it)?.optBoolean("writable", false) == true }) return s.getString("id")
        }
        return null
    }

    private fun workerCall(cur: JSONObject, cmd: String, data: JSONObject, readTimeoutMs: Int): JSONObject {
        val url = cur.optStr("url", "")
        if (!WORKBENCH_RX.matches(url)) throw LocalProblemException("invalid_workbench", "Worker URL not verified.", 502)
        val (status, text) = LocalGoogleAndDrive.httpCall(
            "POST",
            "$url/_xicolab/$cmd",
            mapOf("Authorization" to "Bearer ${cur.getString("worker_key")}", "Content-Type" to "application/json"),
            data.toString().toByteArray(StandardCharsets.UTF_8),
            readTimeoutMs
        )
        val obj = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
        if (status == 409) throw LocalProblemException("worker_busy", obj.optStr("error", "Worker is busy."), 409)
        if (status == 403 || status == 422) {
            throw LocalProblemException(if (status == 403) "dev_mode_disabled" else "invalid_worker_request", obj.optStr("error", "Rejected."), status)
        }
        if (status != 200 && status != 202) throw LocalProblemException("worker_unavailable", obj.optStr("error", "Worker unavailable."), 502)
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
        val gpu = data.optStr("gpu", "")
        val isCpu = gpu.equals("CPU", ignoreCase = true)
        val isRunning = data.optStr("phase") == "running"
        val url = data.optStr("url", "").ifEmpty { null }
        val wbReady = isRunning && !isCpu && url != null && data.optBoolean("workbench_available", true)
        val res = JSONObject()
            .put("phase", data.optStr("phase", "idle"))
            .put("mode", data.optStr("mode", if (isCpu) "download_only" else "comfyui"))
            .put("workbench_available", wbReady)
            .put("workbench_url", if (wbReady) url else JSONObject.NULL)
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
            compareByDescending<JSONObject> { if (it.optStr("phase") in ACTIVE_PHASES) 1 else 0 }
                .thenByDescending { it.optLong("at", 0L) }
        ).forEach { arr.put(publicSessionJson(it)) }
        return arr
    }

    private fun fetchPluginBytes(url: String, maxBytes: Int): ByteArray {
        var currentUrl = url
        for (hop in 0..MAX_PLUGIN_REDIRECTS) {
            val uri = validatePublicHttpsUrl(currentUrl)
            val host = uri.host ?: throw LocalProblemException("invalid_plugin_url", "Plugin URLs must use a public HTTPS host.", 422)
            val lookupHost = host.removePrefix("[").removeSuffix("]")
            val resolved = runCatching { InetAddress.getAllByName(lookupHost) }.getOrNull()
            if (resolved.isNullOrEmpty() || resolved.any { !isPublicInetAddress(it) }) {
                throw LocalProblemException("invalid_plugin_url", "Plugin URL host did not resolve exclusively to public addresses.", 422)
            }
            val resp = try {
                LocalGoogleAndDrive.httpCallRaw("GET", currentUrl, readTimeoutMs = 20_000, maxBytes = maxBytes)
            } catch (ex: LocalProblemException) {
                if (ex.code == "response_too_large") {
                    throw LocalProblemException("plugin_file_too_large", "Referenced plugin file exceeds the size limit.", 422)
                }
                throw ex
            }
            if (resp.status in REDIRECT_STATUSES) {
                if (hop >= MAX_PLUGIN_REDIRECTS) {
                    throw LocalProblemException("plugin_fetch_failed", "Too many redirects while fetching plugin file.", 502)
                }
                val location = resp.location?.trim().orEmpty()
                if (location.isEmpty()) {
                    throw LocalProblemException("plugin_fetch_failed", "Remote plugin host returned HTTP ${resp.status} without a Location header.", 502)
                }
                currentUrl = runCatching { uri.resolve(location).toString() }.getOrElse {
                    throw LocalProblemException("invalid_plugin_url", "Remote plugin host returned an invalid redirect Location.", 422)
                }
                continue
            }
            if (resp.status != 200) {
                throw LocalProblemException("plugin_fetch_failed", "Remote plugin host returned HTTP ${resp.status}.", 502)
            }
            return resp.body
        }
        throw LocalProblemException("plugin_fetch_failed", "Too many redirects while fetching plugin file.", 502)
    }

    private data class FetchedManifest(val manifest: JSONObject, val provider: String, val manifestUrl: String, val rawBase: String)

    private fun fetchPluginManifest(rawUrl: String): FetchedManifest {
        val cleaned = rawUrl.trim().trimEnd('/')
        val uri = validatePublicHttpsUrl(cleaned)
        val host = uri.host?.lowercase(Locale.US) ?: ""
        val segs = (uri.rawPath ?: "").split('/').filter { it.isNotEmpty() }.map { percentDecode(it) }
        val (provider, candidates) = when {
            (uri.rawPath ?: "").lowercase(Locale.US).endsWith(".json") && host !in setOf("github.com", "www.github.com", "gitlab.com", "www.gitlab.com") -> {
                val eff = if (host in setOf("huggingface.co", "www.huggingface.co")) cleaned.replace("/blob/", "/resolve/") else cleaned
                (if ("huggingface" in host) "huggingface" else if (host == "raw.githubusercontent.com") "github" else "direct") to listOf(eff to eff.substringBeforeLast("/"))
            }
            host in setOf("github.com", "www.github.com") && segs.size >= 2 -> {
                val owner = LocalGoogleAndDrive.encPathSegment(segs[0])
                val repo = LocalGoogleAndDrive.encPathSegment(segs[1].removeSuffix(".git"))
                when {
                    segs.size >= 4 && segs[2] == "blob" -> {
                        val ref = LocalGoogleAndDrive.encPathSegment(segs[3])
                        val fileRel = segs.drop(4).joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) }
                        if (!fileRel.lowercase(Locale.US).endsWith(".json")) {
                            throw LocalProblemException("invalid_plugin_url", "GitHub file link must point to a .json manifest.", 422)
                        }
                        val raw = "https://raw.githubusercontent.com/$owner/$repo/$ref/$fileRel"
                        "github" to listOf(raw to raw.substringBeforeLast("/"))
                    }
                    segs.size >= 4 && segs[2] == "tree" -> {
                        val ref = LocalGoogleAndDrive.encPathSegment(segs[3])
                        val sub = if (segs.size > 4) "/" + segs.drop(4).joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) } else ""
                        val b = "https://raw.githubusercontent.com/$owner/$repo/$ref$sub"
                        "github" to listOf("$b/xicolab-plugin.json" to b)
                    }
                    segs.size == 2 -> "github" to listOf(
                        "https://raw.githubusercontent.com/$owner/$repo/main/xicolab-plugin.json" to "https://raw.githubusercontent.com/$owner/$repo/main",
                        "https://raw.githubusercontent.com/$owner/$repo/master/xicolab-plugin.json" to "https://raw.githubusercontent.com/$owner/$repo/master"
                    )
                    else -> throw LocalProblemException("invalid_plugin_url", "Unsupported GitHub URL path.", 422)
                }
            }
            host in setOf("huggingface.co", "www.huggingface.co") && segs.size >= 2 -> {
                val (prefixSegs, rest) = if (segs[0] in setOf("datasets", "spaces") && segs.size >= 3) {
                    segs.take(3) to segs.drop(3)
                } else {
                    segs.take(2) to segs.drop(2)
                }
                val prefix = prefixSegs.joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) }
                when {
                    rest.size >= 2 && rest[0] in setOf("blob", "resolve", "raw") -> {
                        val ref = LocalGoogleAndDrive.encPathSegment(rest[1])
                        val fileRel = rest.drop(2).joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) }
                        if (!fileRel.lowercase(Locale.US).endsWith(".json")) {
                            throw LocalProblemException("invalid_plugin_url", "Hugging Face file link must point to a .json manifest.", 422)
                        }
                        val raw = "https://huggingface.co/$prefix/resolve/$ref/$fileRel"
                        "huggingface" to listOf(raw to raw.substringBeforeLast("/"))
                    }
                    rest.size >= 2 && rest[0] == "tree" -> {
                        val ref = LocalGoogleAndDrive.encPathSegment(rest[1])
                        val sub = if (rest.size > 2) "/" + rest.drop(2).joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) } else ""
                        val b = "https://huggingface.co/$prefix/resolve/$ref$sub"
                        "huggingface" to listOf("$b/xicolab-plugin.json" to b)
                    }
                    else -> {
                        val b = "https://huggingface.co/$prefix/resolve/main"
                        "huggingface" to listOf("$b/xicolab-plugin.json" to b)
                    }
                }
            }
            host in setOf("gitlab.com", "www.gitlab.com") && segs.size >= 2 -> {
                val dashIdx = segs.indexOf("-")
                val (repoSegs, rest) = if (dashIdx >= 0) segs.take(dashIdx) to segs.drop(dashIdx + 1) else segs to emptyList()
                if (repoSegs.size < 2) throw LocalProblemException("invalid_plugin_url", "Provide a full GitLab group/project URL.", 422)
                val cleanRepoSegs = repoSegs.dropLast(1) + repoSegs.last().removeSuffix(".git")
                val rp = cleanRepoSegs.joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) }
                when {
                    rest.size >= 2 && rest[0] in setOf("blob", "raw") -> {
                        val ref = LocalGoogleAndDrive.encPathSegment(rest[1])
                        val fileRel = rest.drop(2).joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) }
                        if (!fileRel.lowercase(Locale.US).endsWith(".json")) {
                            throw LocalProblemException("invalid_plugin_url", "GitLab file link must point to a .json manifest.", 422)
                        }
                        val raw = "https://gitlab.com/$rp/-/raw/$ref/$fileRel"
                        "gitlab" to listOf(raw to raw.substringBeforeLast("/"))
                    }
                    rest.size >= 2 && rest[0] == "tree" -> {
                        val ref = LocalGoogleAndDrive.encPathSegment(rest[1])
                        val sub = if (rest.size > 2) "/" + rest.drop(2).joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) } else ""
                        val b = "https://gitlab.com/$rp/-/raw/$ref$sub"
                        "gitlab" to listOf("$b/xicolab-plugin.json" to b)
                    }
                    else -> "gitlab" to listOf(
                        "https://gitlab.com/$rp/-/raw/main/xicolab-plugin.json" to "https://gitlab.com/$rp/-/raw/main",
                        "https://gitlab.com/$rp/-/raw/master/xicolab-plugin.json" to "https://gitlab.com/$rp/-/raw/master"
                    )
                }
            }
            else -> throw LocalProblemException("invalid_plugin_url", "Unsupported plugin repository URL.", 422)
        }
        for ((mUrl, rawBase) in candidates) {
            val bytes = try {
                fetchPluginBytes(mUrl, MAX_MANIFEST_BYTES)
            } catch (ex: LocalProblemException) {
                if (ex.code == "plugin_file_too_large" || ex.code == "invalid_plugin_url") throw ex
                continue
            } catch (_: Exception) {
                continue
            }
            val txt = decodeStrictUtf8(bytes, "xicolab-plugin.json is not valid UTF-8 JSON.", "plugin_invalid_manifest")
            val m = runCatching { JSONObject(txt) }.getOrElse {
                throw LocalProblemException("plugin_invalid_manifest", "xicolab-plugin.json is not valid JSON.", 422)
            }
            validatePluginManifest(m)
            return FetchedManifest(m, provider, mUrl, rawBase)
        }
        throw LocalProblemException("plugin_manifest_not_found", "Could not fetch valid xicolab-plugin.json.", 502)
    }

    private fun cachePluginConfigs(pluginId: String, manifest: JSONObject, rawBase: String) {
        if (!PLUGIN_ID_RE.matches(pluginId)) {
            throw LocalProblemException("plugin_invalid_manifest", "Invalid plugin ID.", 422)
        }
        val configsBase = File(store.rootDir, "plugin-configs").apply { mkdirs() }
        val baseCanonical = configsBase.canonicalPath
        val finalDir = File(configsBase, pluginId)
        if (!finalDir.canonicalPath.startsWith(baseCanonical + File.separator)) {
            throw LocalProblemException("plugin_invalid_config", "Unsafe plugin config path.", 422)
        }
        val stageDir = File(configsBase, ".stage-$pluginId-${UUID.randomUUID().toString().replace("-", "")}")
        if (!stageDir.canonicalPath.startsWith(baseCanonical + File.separator)) {
            throw LocalProblemException("plugin_invalid_config", "Unsafe plugin config staging path.", 422)
        }
        stageDir.mkdirs()
        val stageCanonical = stageDir.canonicalPath
        var hasAny = false
        try {
            val nodes = manifest.optJSONArray("custom_nodes")
            if (nodes != null) {
                for (i in 0 until nodes.length()) {
                    val n = nodes.optJSONObject(i) ?: continue
                    val nName = n.optStr("name", "").trim()
                    if (!NODE_NAME_RE.matches(nName)) {
                        throw LocalProblemException("plugin_invalid_config", "Invalid custom node name '$nName'.", 422)
                    }
                    val cfs = n.optJSONArray("config_files") ?: continue
                    for (j in 0 until cfs.length()) {
                        val cf = cfs.optJSONObject(j) ?: continue
                        val src = validateRelPath(cf.optStr("source", ""), ALLOWED_CONFIG_EXTS)
                        val tgt = validateRelPath(cf.optStr("target", ""), ALLOWED_CONFIG_EXTS, 200)
                        val assetUrl = resolvePluginAssetUrl(rawBase, src)
                        val bytes = fetchPluginBytes(assetUrl, MAX_CONFIG_BYTES)
                        val txt = decodeStrictUtf8(bytes, "Node config '$src' must be UTF-8 text.", "plugin_invalid_config")
                        val dest = File(stageDir, "$nName/$tgt")
                        if (!dest.canonicalPath.startsWith(stageCanonical + File.separator)) {
                            throw LocalProblemException("plugin_invalid_config", "Unsafe node config target path.", 422)
                        }
                        dest.parentFile?.mkdirs()
                        dest.writeText(txt, StandardCharsets.UTF_8)
                        hasAny = true
                    }
                }
            }
            if (!hasAny) {
                stageDir.deleteRecursively()
                synchronized(lock) {
                    if (finalDir.exists()) finalDir.deleteRecursively()
                }
                return
            }
            val backupDir = File(configsBase, ".bak-$pluginId-${UUID.randomUUID().toString().replace("-", "")}")
            synchronized(lock) {
                val hadExisting = finalDir.exists()
                val backedUp = hadExisting && finalDir.renameTo(backupDir)
                if (hadExisting && !backedUp) {
                    finalDir.deleteRecursively()
                }
                if (!stageDir.renameTo(finalDir)) {
                    if (backedUp && backupDir.exists() && !backupDir.renameTo(finalDir)) {
                        backupDir.deleteRecursively()
                    }
                    throw LocalProblemException("plugin_invalid_config", "Failed to atomically commit plugin node configs.", 500)
                }
            }
            if (backupDir.exists()) backupDir.deleteRecursively()
        } catch (ex: Throwable) {
            stageDir.deleteRecursively()
            throw ex
        }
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
        val prepared = mutableListOf<Pair<String, String>>()
        for (cat in missing) {
            val rel = defaultRelativeForCategory(cat)
            val info = google.ensureFolderPath(root, rel)
            if (!info.optBoolean("writable", false)) {
                throw LocalProblemException("drive_read_only", "Drive folder for '$cat' ($rel) is not writable.", 422)
            }
            prepared.add(cat to rel)
        }
        synchronized(lock) {
            requireInactive()
            val latest = getMappings()
            val latestFolders = latest.optJSONObject("folders") ?: JSONObject()
            val added = mutableListOf<String>()
            for ((cat, rel) in prepared) {
                if (!latestFolders.has(cat)) {
                    latestFolders.put(cat, JSONObject().put("folder_id", root).put("relative", rel))
                    added.add(cat)
                }
            }
            latest.put("folders", latestFolders)
            store.putObject("mappings.json", latest)
            return latest to added
        }
    }

    private fun syncPluginAssets(manifest: JSONObject, rawBase: String, mappings: JSONObject): JSONObject {
        var wfCount = 0
        var inCount = 0
        val folders = mappings.optJSONObject("folders")
        val pid = manifest.getString("id")
        val wfs = manifest.optJSONArray("workflows")
        val wfBind = folders?.optJSONObject("workflows")
        if (wfs != null && wfs.length() > 0 && wfBind != null) {
            val wfRoot = google.resolveFolder(wfBind.getString("folder_id"), wfBind.optStr("relative", ""), true)
            val subDir = google.ensureFolderPath(wfRoot.getString("id"), pid)
            for (i in 0 until wfs.length()) {
                val wf = wfs.optJSONObject(i) ?: continue
                val rel = validateRelPath(wf.optStr("path", ""), setOf(".json"))
                val raw = fetchPluginBytes(resolvePluginAssetUrl(rawBase, rel), MAX_WORKFLOW_BYTES)
                val txt = decodeStrictUtf8(raw, "Workflow '$rel' is not valid UTF-8 JSON.", "plugin_invalid_workflow")
                if (runCatching { JSONObject(txt) }.isFailure) {
                    throw LocalProblemException("plugin_invalid_workflow", "Workflow '$rel' is not a valid ComfyUI JSON object.", 422)
                }
                val fname = wf.optStr("filename", "").trim().ifEmpty { rel.substringAfterLast('/') }
                if (!FILENAME_RE.matches(fname) || !fname.lowercase(Locale.US).endsWith(".json")) {
                    throw LocalProblemException("plugin_invalid_workflow", "Invalid workflow filename '$fname'.", 422)
                }
                google.uploadFile(subDir.getString("id"), fname, raw, "application/json")
                wfCount++
            }
        }
        val samples = manifest.optJSONArray("sample_inputs")
        val inBind = folders?.optJSONObject("input")
        if (samples != null && samples.length() > 0 && inBind != null) {
            val inRoot = google.resolveFolder(inBind.getString("folder_id"), inBind.optStr("relative", ""), true)
            val subDir = google.ensureFolderPath(inRoot.getString("id"), pid)
            for (i in 0 until samples.length()) {
                val sample = samples.optJSONObject(i) ?: continue
                val rel = validateRelPath(sample.optStr("path", ""), ALLOWED_INPUT_EXTS)
                val raw = fetchPluginBytes(resolvePluginAssetUrl(rawBase, rel), MAX_SAMPLE_INPUT_BYTES)
                val fname = sample.optStr("filename", "").trim().ifEmpty { rel.substringAfterLast('/') }
                if (!FILENAME_RE.matches(fname) || ALLOWED_INPUT_EXTS.none { fname.lowercase(Locale.US).endsWith(it) }) {
                    throw LocalProblemException("plugin_invalid_manifest", "Invalid sample input filename '$fname'.", 422)
                }
                val ctype = mimeTypeForFilename(fname)
                google.uploadFile(subDir.getString("id"), fname, raw, ctype)
                inCount++
            }
        }
        return JSONObject().put("workflows_synced", wfCount).put("inputs_synced", inCount)
    }

    private fun checkExistingModelsOnDrive(manifest: JSONObject, folders: JSONObject): Map<String, Boolean> {
        val result = mutableMapOf<String, Boolean>()
        if (google.statusJson().isNull("drive")) return result
        val arr = manifest.optJSONArray("models") ?: return result
        val cache = mutableMapOf<String, Set<String>>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val mid = m.optStr("id", "")
            val tgt = m.optStr("target", "")
            val fname = inferModelFilename(m) ?: continue
            val bind = folders.optJSONObject(tgt) ?: continue
            val set = cache.getOrPut(tgt) {
                runCatching {
                    val dir = google.resolveFolder(bind.getString("folder_id"), bind.optStr("relative", ""), false)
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
        val conflicts = detectPluginConflicts(enabled)
        if (conflicts.length() > 0) {
            throw LocalProblemException("plugin_conflict", "Resolve enabled plugin conflicts before launching.", 409)
        }
        val customNodesMap = LinkedHashMap<String, JSONObject>()
        val extraPipList = LinkedHashSet<String>()
        val reqNodesList = LinkedHashSet<String>()
        mappings.optJSONArray("required_nodes")?.let { a ->
            for (i in 0 until a.length()) a.optStr(i, "").trim().takeIf { it.isNotEmpty() }?.let { reqNodesList.add(it) }
        }
        val settings = JSONObject()
        val preloadModels = LinkedHashMap<String, LinkedHashSet<String>>()
        val mappedFolders = mappings.optJSONObject("folders") ?: JSONObject()
        var comfyCommit: Any = JSONObject.NULL
        val configsBase = File(store.rootDir, "plugin-configs")
        val baseCanonical = runCatching { configsBase.canonicalPath }.getOrNull()

        for (p in enabled) {
            val pid = p.getString("id")
            if (!PLUGIN_ID_RE.matches(pid)) continue
            val m = p.optJSONObject("manifest") ?: continue
            val rt = m.optJSONObject("runtime")
            rt?.optStr("comfy_commit", "")?.takeIf { COMMIT_RE.matches(it) }?.let { comfyCommit = it }
            rt?.optJSONArray("extra_pip")?.let { a ->
                for (i in 0 until a.length()) {
                    val spec = a.optStr(i, "").trim()
                    if (isSafePipSpec(spec)) extraPipList.add(spec)
                }
            }
            rt?.optJSONArray("required_nodes")?.let { a ->
                for (i in 0 until a.length()) {
                    val rn = a.optStr(i, "").trim()
                    if (rn.isNotEmpty()) reqNodesList.add(rn)
                }
            }
            rt?.optJSONObject("comfy_settings")?.let { cs ->
                val ks = cs.keys()
                while (ks.hasNext()) { val k = ks.next(); if (!settings.has(k)) settings.put(k, cs.get(k)) }
            }
            m.optJSONArray("custom_nodes")?.let { cn ->
                for (i in 0 until cn.length()) {
                    val rawNode = cn.optJSONObject(i) ?: continue
                    val nName = rawNode.optStr("name", "").trim()
                    if (!NODE_NAME_RE.matches(nName)) continue
                    val key = nName.lowercase(Locale.US)
                    val entry = customNodesMap[key] ?: JSONObject()
                        .put("name", nName)
                        .put("repo", rawNode.optStr("repo", "").trim())
                        .put("commit", if (rawNode.isNull("commit")) JSONObject.NULL else rawNode.optStr("commit", "").ifEmpty { JSONObject.NULL })
                        .put("ref", if (rawNode.isNull("ref")) JSONObject.NULL else rawNode.optStr("ref", "").ifEmpty { JSONObject.NULL })
                        .put("install_requirements", rawNode.optBoolean("install_requirements", true))
                        .put("requirements_file", rawNode.optStr("requirements_file", "requirements.txt").ifEmpty { "requirements.txt" })
                        .put("pip", JSONArray())
                        .put("config_files", JSONArray())
                        .also { customNodesMap[key] = it }

                    // Deduplicate per-node pip specs
                    val existingPip = entry.getJSONArray("pip")
                    val existingPipSet = HashSet<String>()
                    for (k in 0 until existingPip.length()) existingPipSet.add(existingPip.optStr(k))
                    rawNode.optJSONArray("pip")?.let { pArr ->
                        for (k in 0 until pArr.length()) {
                            val spec = pArr.optStr(k, "").trim()
                            if (isSafePipSpec(spec) && existingPipSet.add(spec)) existingPip.put(spec)
                        }
                    }

                    val cfgList = entry.getJSONArray("config_files")
                    rawNode.optJSONArray("config_files")?.let { cfs ->
                        for (j in 0 until cfs.length()) {
                            val tgt = runCatching {
                                validateRelPath(cfs.getJSONObject(j).optStr("target", ""), ALLOWED_CONFIG_EXTS, 200)
                            }.getOrNull() ?: continue
                            val f = File(configsBase, "$pid/$nName/$tgt")
                            if (baseCanonical != null && f.isFile &&
                                runCatching { f.canonicalPath.startsWith(baseCanonical + File.separator) }.getOrDefault(false)
                            ) {
                                cfgList.put(JSONObject().put("target", tgt).put("content", f.readText(StandardCharsets.UTF_8)))
                            }
                        }
                    }
                    rawNode.optJSONObject("inline_config")?.let { ic ->
                        val iks = ic.keys()
                        while (iks.hasNext()) {
                            val rawTarget = iks.next()
                            val tgt = runCatching { validateRelPath(rawTarget, ALLOWED_CONFIG_EXTS, 200) }.getOrNull() ?: continue
                            val body = ic.get(rawTarget)
                            val text = when (body) {
                                is String -> body
                                is JSONObject -> body.toString(2) + "\n"
                                is JSONArray -> body.toString(2) + "\n"
                                else -> body.toString() + "\n"
                            }
                            if (text.toByteArray(StandardCharsets.UTF_8).size <= MAX_CONFIG_BYTES) {
                                cfgList.put(JSONObject().put("target", tgt).put("content", text))
                            }
                        }
                    }
                }
            }
            m.optJSONArray("models")?.let { mArr ->
                for (i in 0 until mArr.length()) {
                    val md = mArr.optJSONObject(i) ?: continue
                    if (!md.optBoolean("preload", false)) continue
                    val target = md.optStr("target", "")
                    val fname = inferModelFilename(md)
                    if (!fname.isNullOrEmpty() && mappedFolders.has(target)) {
                        preloadModels.getOrPut(target) { LinkedHashSet() }.add(fname)
                    }
                }
            }
        }
        val nodesArr = JSONArray()
        customNodesMap.values.forEach { nodesArr.put(it) }
        val preloadObj = JSONObject()
        for ((k, v) in preloadModels) preloadObj.put(k, JSONArray(v.toList()))
        return JSONObject()
            .put("custom_nodes", nodesArr)
            .put("extra_pip", JSONArray(extraPipList.toList()))
            .put("required_nodes", JSONArray(reqNodesList.toList()))
            .put("comfy_commit", comfyCommit)
            .put("comfy_settings", settings)
            .put("preload_models", preloadObj)
    }

    private fun requiredCategoriesForManifest(manifest: JSONObject): List<String> {
        val cats = sortedSetOf<String>()
        if ((manifest.optJSONArray("workflows")?.length() ?: 0) > 0) cats.add("workflows")
        if ((manifest.optJSONArray("sample_inputs")?.length() ?: 0) > 0) cats.add("input")
        manifest.optJSONArray("models")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optStr("target", "")?.takeIf { it.isNotEmpty() }?.let { cats.add(it) }
            }
        }
        return cats.toList()
    }

    private fun detectSharedRoot(folders: JSONObject): String? {
        val counts = mutableMapOf<String, Int>()
        val it = folders.keys()
        while (it.hasNext()) {
            val k = it.next()
            val b = folders.optJSONObject(k) ?: continue
            val fid = b.optStr("folder_id", "")
            val rel = b.optStr("relative", "")
            if (fid.isNotEmpty() && (rel.isNotEmpty() || k == "bundle")) {
                counts[fid] = (counts[fid] ?: 0) + 1
            }
        }
        if (counts.size == 1) return counts.keys.first()
        val top = counts.maxByOrNull { it.value } ?: return null
        return if (top.value >= 2) top.key else null
    }

    private fun inferModelFilename(m: JSONObject): String? {
        val explicit = m.optStr("filename", "").trim().ifEmpty { null }
        if (explicit != null) {
            val fmt = m.optStr("file_format", "").trim().ifEmpty { null }
            return if (fmt != null && '.' !in explicit) "$explicit.$fmt" else explicit
        }
        val norm = runCatching { normalizeDownloadPayload(JSONObject(m.toString())) }.getOrDefault(m)
        val repoFile = norm.optStr("repo_file", "").trim().ifEmpty { null }
        if (repoFile != null) {
            val base = repoFile.substringAfterLast('/')
            return if (FILENAME_RE.matches(base)) base else null
        }
        val url = norm.optStr("url", "").trim().ifEmpty { null }
        if (url != null) {
            val tail = percentDecode(url.substringBefore('?').substringAfterLast('/'))
            return if (FILENAME_RE.matches(tail)) tail else null
        }
        return null
    }

    private fun collectManifestWarnings(manifest: JSONObject): JSONArray {
        val arr = JSONArray()
        manifest.optJSONArray("custom_nodes")?.let { nodes ->
            for (i in 0 until nodes.length()) {
                val n = nodes.optJSONObject(i) ?: continue
                if (n.optStr("commit", "").isEmpty()) {
                    val name = n.optStr("name", "node")
                    arr.put(JSONObject().put("code", "unpinned_node").put("target", name).put("message", "Custom node '$name' does not pin a 40-char commit SHA."))
                }
            }
        }
        return arr
    }

    private fun detectPluginConflicts(plugins: List<JSONObject>): JSONArray {
        val arr = JSONArray()
        val seen = mutableMapOf<String, Pair<String, String>>()
        val comfyCommits = linkedMapOf<String, MutableList<String>>()
        for (p in plugins.filter { it.optBoolean("enabled", true) }) {
            val pid = p.optStr("id", "")
            val manifest = p.optJSONObject("manifest") ?: continue
            val commit = manifest.optJSONObject("runtime")?.optStr("comfy_commit", "")?.trim().orEmpty()
            if (commit.isNotEmpty()) {
                comfyCommits.getOrPut(commit) { mutableListOf() }.add(pid)
            }
            val nodes = manifest.optJSONArray("custom_nodes") ?: continue
            for (i in 0 until nodes.length()) {
                val n = nodes.optJSONObject(i) ?: continue
                val name = n.optStr("name", "")
                val sig = "${n.optStr("repo").trimEnd('/')}@${n.optStr("commit")}@${n.optStr("ref")}"
                val prev = seen[name.lowercase(Locale.US)]
                if (prev != null && prev.second != sig) {
                    arr.put(JSONObject().put("code", "node_version_conflict").put("target", name).put("message", "Custom node '$name' conflicts between '${prev.first}' and '$pid'."))
                } else seen[name.lowercase(Locale.US)] = pid to sig
            }
        }
        if (comfyCommits.size > 1) {
            val desc = comfyCommits.entries.joinToString(", ") { (c, ids) -> "${c.take(8)} (${ids.joinToString("/")})" }
            arr.put(
                JSONObject()
                    .put("code", "comfy_commit_conflict")
                    .put("target", "comfy_commit")
                    .put("message", "Enabled plugins specify different ComfyUI commits: $desc")
            )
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
        for (i in 0 until nodes.length()) if (nodes.optJSONObject(i)?.optStr("commit", "").isNullOrEmpty()) unpinned++
        return JSONObject()
            .put("id", rec.optStr("id", ""))
            .put("name", m.optStr("name", ""))
            .put("version", m.optStr("version", "1.0.0"))
            .put("description", m.optStr("description", ""))
            .put("enabled", rec.optBoolean("enabled", true))
            .put("recommended_gpu", rt?.optStr("recommended_gpu", "")?.ifEmpty { JSONObject.NULL } ?: JSONObject.NULL)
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
        private const val MAX_HISTORY_SESSIONS = 6
        private const val MAX_PLUGIN_JOB_HISTORY = 12
        private const val MAX_MANIFEST_BYTES = 512 * 1024
        private const val MAX_CONFIG_BYTES = 256 * 1024
        private const val MAX_WORKFLOW_BYTES = 4 * 1024 * 1024
        private const val MAX_SAMPLE_INPUT_BYTES = 10 * 1024 * 1024
        private const val MAX_PLUGIN_SETTINGS_BYTES = 64 * 1024
        private const val COMFY_PROXY_MAX_BYTES = 8 * 1024 * 1024
        private const val MAX_PLUGIN_REDIRECTS = 7

        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private val ACTIVE_PHASES = setOf("queued", "allocating", "booting", "running", "stopping", "release_pending")
        private val ACTIVE_PLUGIN_JOB_STATES = setOf("queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu")
        private val RETRYABLE_ALLOC_CODES = setOf("colab_allocation_503", "colab_allocation_timeout", "colab_allocation_connection")
        private val ALLOWED_PROXY_METHODS = setOf("GET", "POST", "PUT", "DELETE")
        private val WORKBENCH_RX = Regex("^https://[a-z0-9-]+\\.trycloudflare\\.com$")
        private val QUICK_HOST_RX = Regex("^[a-z0-9-]+\\.trycloudflare\\.com$")
        private const val QUICK_TUNNEL_URL = "https://api.trycloudflare.com/tunnel"
        private const val QUICK_TUNNEL_UA = "cloudflared/2026.11.2"
        private val ALL_GPUS = listOf("CPU", "T4", "L4", "G4", "A100", "H100")
        private val RECOMMENDED_GPUS = setOf("T4", "L4", "G4", "A100", "H100")
        internal val ALL_MODEL_CATEGORIES = listOf(
            "animatediff_models", "audio_encoders", "checkpoints", "classifiers", "clip", "clip_vision",
            "configs", "controlnet", "diffusion_models", "embeddings", "gligen", "hypernetworks",
            "ipadapter", "latent_upscale_models", "loras", "model_patches", "photomaker", "pulid",
            "sam", "sams", "style_models", "text_encoders", "ultralytics", "ultralytics_bbox",
            "ultralytics_segm", "unet", "upscale_models", "vae", "vae_approx"
        )
        private val ALL_MODEL_CATEGORY_SET = ALL_MODEL_CATEGORIES.toSet()

        internal val PLUGIN_ID_RE = Regex("^[a-z0-9][a-z0-9_-]{1,47}$")
        internal val NODE_NAME_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$")
        private val MODEL_ID_RE = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
        private val COMMIT_RE = Regex("^[0-9a-f]{40}$")
        private val REF_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._/-]{0,119}$")
        internal val PIP_SPEC_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._\\-,\\[\\]<>=!~+() ]{0,159}$")
        private val FILENAME_RE = Regex("^[\\p{L}\\p{N}_][\\p{L}\\p{N}_ .()+,@-]{0,199}$")
        private val FEEDBACK_SLUG_RE = Regex("^[a-z][a-z0-9_-]{0,39}$")
        private val IPV4_RE = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
        private val HOST_CHARS_RE = Regex("^[a-zA-Z0-9.:_\\-\\[\\]]+$")
        private val NUMERIC_LABEL_RE = Regex("^(?:\\d+|0[xX][0-9a-fA-F]+)$")

        internal val ALLOWED_CONFIG_EXTS = setOf(".json", ".yaml", ".yml", ".toml", ".ini", ".cfg", ".txt")
        internal val ALLOWED_INPUT_EXTS = setOf(".png", ".jpg", ".jpeg", ".webp", ".wav", ".mp3", ".mp4", ".txt", ".json")
        internal val FORBIDDEN_PIP_TOKENS = listOf("--", " -", ";", "&", "|", "`", "$", "\n", "\r", "\\", "://", "@")

        internal fun defaultRelativeForCategory(cat: String): String = when (cat) {
            "logs", "workflows", "input", "output" -> cat
            "ultralytics_bbox" -> "models/ultralytics/bbox"
            "ultralytics_segm" -> "models/ultralytics/segm"
            else -> "models/$cat"
        }

        internal fun isSafePipSpec(spec: String): Boolean {
            val text = spec.trim()
            return text.isNotEmpty() &&
                !text.startsWith("-") &&
                PIP_SPEC_RE.matches(text) &&
                FORBIDDEN_PIP_TOKENS.none { it in text }
        }

        internal fun validateRelPath(raw: String, allowExts: Set<String>? = null, maxLen: Int = 300): String {
            var cleaned = raw.trim()
            while (cleaned.startsWith("./")) cleaned = cleaned.substring(2)
            val bad = cleaned.isEmpty() ||
                cleaned.length > maxLen ||
                cleaned.startsWith("/") ||
                cleaned.any { it == '\\' || it == ':' || it == '\r' || it == '\n' || it == '\u0000' } ||
                cleaned.split('/').any { part -> part.isEmpty() || part == "." || part == ".." || part == ".git" || part != part.trim() }
            if (bad) {
                throw LocalProblemException("plugin_invalid_manifest", "Path must be a safe relative path without parent traversal.", 422)
            }
            if (allowExts != null) {
                val lower = cleaned.lowercase(Locale.US)
                if (allowExts.none { lower.endsWith(it) }) {
                    throw LocalProblemException("plugin_invalid_manifest", "File extension is not allowed for '$cleaned'.", 422)
                }
            }
            return cleaned
        }

        internal fun validatePublicHost(host: String) {
            val lowered = host.trim().trimEnd('.').lowercase(Locale.US)
            if (lowered.isEmpty() ||
                lowered == "localhost" ||
                lowered == "localhost.localdomain" ||
                lowered.endsWith(".local") ||
                lowered.endsWith(".internal") ||
                lowered.endsWith(".localhost")
            ) {
                throw LocalProblemException("invalid_plugin_url", "Plugin URLs must use a public HTTPS host.", 422)
            }
            val stripped = if (lowered.startsWith("[") && lowered.endsWith("]")) {
                lowered.substring(1, lowered.length - 1)
            } else lowered
            val ipv4 = IPV4_RE.matchEntire(stripped)
            if (ipv4 != null) {
                val octets = listOf(ipv4.groupValues[1], ipv4.groupValues[2], ipv4.groupValues[3], ipv4.groupValues[4])
                if (octets.any { it.length > 1 && it.startsWith('0') }) {
                    throw LocalProblemException("invalid_plugin_url", "Plugin URLs cannot use octal or leading-zero IPv4 addresses.", 422)
                }
                val a = octets[0].toInt()
                val b = octets[1].toInt()
                val c = octets[2].toInt()
                val d = octets[3].toInt()
                if (a > 255 || b > 255 || c > 255 || d > 255 || !isPublicIpv4(a, b, c, d)) {
                    throw LocalProblemException("invalid_plugin_url", "Plugin URLs cannot point to local or private IP addresses.", 422)
                }
                return
            }
            if (':' in stripped) {
                val addr = runCatching { InetAddress.getByName(stripped) }.getOrNull()
                if (addr == null || !isPublicInetAddress(addr)) {
                    throw LocalProblemException("invalid_plugin_url", "Plugin URLs cannot point to local or private IP addresses.", 422)
                }
                return
            }
            val labels = stripped.split('.')
            if (labels.all { NUMERIC_LABEL_RE.matches(it) }) {
                throw LocalProblemException("invalid_plugin_url", "Plugin URLs cannot use numeric IP obfuscation.", 422)
            }
        }

        internal fun validatePublicHttpsUrl(
            rawUrl: String,
            requireNonRootPath: Boolean = false,
            forbidQuery: Boolean = false
        ): URI {
            val cleaned = rawUrl.trim()
            if (cleaned.isEmpty() || '\\' in cleaned || cleaned.any { it.code <= 32 || it.code == 127 }) {
                throw LocalProblemException("invalid_plugin_url", "Provide a clean public HTTPS URL.", 422)
            }
            val uri = runCatching { URI.create(cleaned) }.getOrElse {
                throw LocalProblemException("invalid_plugin_url", "Provide a valid public HTTPS URL.", 422)
            }
            val host = uri.host
            if (!"https".equals(uri.scheme, ignoreCase = true) ||
                host.isNullOrBlank() ||
                uri.rawUserInfo != null ||
                (uri.port != -1 && uri.port != 443) ||
                uri.rawFragment != null ||
                !HOST_CHARS_RE.matches(host)
            ) {
                throw LocalProblemException("invalid_plugin_url", "Only public HTTPS URLs on port 443 are allowed.", 422)
            }
            validatePublicHost(host)
            if (forbidQuery && uri.rawQuery != null) {
                throw LocalProblemException("invalid_plugin_url", "Repository URL cannot contain a query string.", 422)
            }
            if (requireNonRootPath && (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/")) {
                throw LocalProblemException("invalid_plugin_url", "Repository URL must include a repository path.", 422)
            }
            return uri
        }

        internal fun isPublicIpv4(a: Int, b: Int, c: Int, d: Int): Boolean {
            if (a == 0 || a == 10 || a == 127 || a >= 224) return false
            if (a == 100 && b in 64..127) return false
            if (a == 169 && b == 254) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 192 && b == 0 && (c == 0 || c == 2)) return false
            if (a == 198 && (b == 18 || b == 19)) return false
            if (a == 198 && b == 51 && c == 100) return false
            if (a == 203 && b == 0 && c == 113) return false
            return true
        }

        internal fun isPublicInetAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) return false
            if (addr is Inet4Address) {
                val b = addr.address
                return isPublicIpv4(b[0].toInt() and 0xFF, b[1].toInt() and 0xFF, b[2].toInt() and 0xFF, b[3].toInt() and 0xFF)
            }
            if (addr is Inet6Address) {
                val b = addr.address
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                val b2 = b[2].toInt() and 0xFF
                val b3 = b[3].toInt() and 0xFF
                val b4 = b[4].toInt() and 0xFF
                val b5 = b[5].toInt() and 0xFF
                if ((b0 and 0xFE) == 0xFC) return false // ULA fc00::/7
                if (b0 == 0x20 && b1 == 0x02) return false // 6to4 2002::/16
                if (b0 == 0x20 && b1 == 0x01) {
                    if (b2 == 0x0D && b3 == 0xB8) return false // Documentation 2001:db8::/32
                    if (b2 == 0x00 && b3 == 0x00) return false // Teredo 2001:0000::/32
                    if (b2 == 0x00 && b3 == 0x02 && b4 == 0x00 && b5 == 0x00) return false // Benchmarking 2001:2::/48
                    if (b2 == 0x00 && ((b3 and 0xF0) == 0x10 || (b3 and 0xF0) == 0x20)) return false // ORCHID 2001:10::/28 & 2001:20::/28
                }
                val firstTenZero = (0..9).all { b[it].toInt() == 0 }
                if (firstTenZero && (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF) {
                    return isPublicIpv4(b[12].toInt() and 0xFF, b[13].toInt() and 0xFF, b[14].toInt() and 0xFF, b[15].toInt() and 0xFF)
                }
                if (firstTenZero && b[10].toInt() == 0 && b[11].toInt() == 0) return false
            }
            return true
        }

        internal fun validatePluginManifest(m: JSONObject) {
            if (m.optInt("schema_version", 0) != 1) {
                throw LocalProblemException("plugin_invalid_manifest", "Unsupported plugin schema_version.", 422)
            }
            val pid = m.optStr("id", "").trim()
            if (!PLUGIN_ID_RE.matches(pid)) {
                throw LocalProblemException("plugin_invalid_manifest", "Invalid plugin id '$pid'.", 422)
            }
            val name = m.optStr("name", "").trim()
            val version = m.optStr("version", "").trim()
            if (name.isEmpty() || name.length > 100 || version.isEmpty() || version.length > 40) {
                throw LocalProblemException("plugin_invalid_manifest", "Plugin name and version are required.", 422)
            }
            val homepage = if (m.isNull("homepage")) "" else m.optStr("homepage", "").trim()
            if (homepage.isNotEmpty()) validatePublicHttpsUrl(homepage)

            m.optJSONObject("runtime")?.let { rt ->
                val recGpu = if (rt.isNull("recommended_gpu")) "" else rt.optStr("recommended_gpu", "").trim()
                if (recGpu.isNotEmpty() && recGpu !in RECOMMENDED_GPUS) {
                    throw LocalProblemException("plugin_invalid_manifest", "Unsupported recommended_gpu '$recGpu'.", 422)
                }
                val commit = if (rt.isNull("comfy_commit")) "" else rt.optStr("comfy_commit", "").trim()
                if (commit.isNotEmpty() && !COMMIT_RE.matches(commit)) {
                    throw LocalProblemException("plugin_invalid_manifest", "Invalid runtime.comfy_commit.", 422)
                }
                rt.optJSONArray("extra_pip")?.let { arr ->
                    if (arr.length() > 30) throw LocalProblemException("plugin_invalid_manifest", "Too many runtime.extra_pip entries.", 422)
                    for (i in 0 until arr.length()) {
                        val spec = arr.optStr(i, "")
                        if (!isSafePipSpec(spec)) {
                            throw LocalProblemException("plugin_invalid_manifest", "Unsafe pip requirement: '$spec'.", 422)
                        }
                    }
                }
                rt.optJSONArray("required_nodes")?.let { arr ->
                    if (arr.length() > 120) throw LocalProblemException("plugin_invalid_manifest", "Too many required_nodes entries.", 422)
                    for (i in 0 until arr.length()) {
                        val rn = arr.optStr(i, "").trim()
                        if (rn.isEmpty() || rn.length > 120) {
                            throw LocalProblemException("plugin_invalid_manifest", "Invalid required_nodes entry.", 422)
                        }
                    }
                }
                rt.optJSONObject("comfy_settings")?.let { cs ->
                    if (cs.toString().toByteArray(StandardCharsets.UTF_8).size > MAX_PLUGIN_SETTINGS_BYTES) {
                        throw LocalProblemException("plugin_invalid_manifest", "comfy_settings exceeds size limit.", 422)
                    }
                }
            }

            val seenWorkflows = HashSet<String>()
            m.optJSONArray("workflows")?.let { wfs ->
                if (wfs.length() > 40) throw LocalProblemException("plugin_invalid_manifest", "Too many workflows.", 422)
                for (i in 0 until wfs.length()) {
                    val wf = wfs.optJSONObject(i) ?: throw LocalProblemException("plugin_invalid_manifest", "Invalid workflow entry.", 422)
                    val rel = validateRelPath(wf.optStr("path", ""), setOf(".json"))
                    val fname = if (wf.isNull("filename")) "" else wf.optStr("filename", "").trim()
                    val resolved = if (fname.isNotEmpty()) fname else rel.substringAfterLast('/')
                    if (!resolved.lowercase(Locale.US).endsWith(".json") || !FILENAME_RE.matches(resolved)) {
                        throw LocalProblemException("plugin_invalid_manifest", "Invalid workflow filename '$resolved'.", 422)
                    }
                    if (!seenWorkflows.add(resolved.lowercase(Locale.US))) {
                        throw LocalProblemException("plugin_invalid_manifest", "Duplicate workflow filename '$resolved'.", 422)
                    }
                }
            }

            m.optJSONArray("sample_inputs")?.let { samples ->
                if (samples.length() > 20) throw LocalProblemException("plugin_invalid_manifest", "Too many sample_inputs.", 422)
                for (i in 0 until samples.length()) {
                    val s = samples.optJSONObject(i) ?: throw LocalProblemException("plugin_invalid_manifest", "Invalid sample_input entry.", 422)
                    val rel = validateRelPath(s.optStr("path", ""), ALLOWED_INPUT_EXTS)
                    val fname = if (s.isNull("filename")) "" else s.optStr("filename", "").trim()
                    if (fname.isNotEmpty() && (!FILENAME_RE.matches(fname) || ALLOWED_INPUT_EXTS.none { fname.lowercase(Locale.US).endsWith(it) })) {
                        throw LocalProblemException("plugin_invalid_manifest", "Invalid sample input filename '$fname'.", 422)
                    }
                    val resolved = fname.ifEmpty { rel.substringAfterLast('/') }
                    if (!FILENAME_RE.matches(resolved)) {
                        throw LocalProblemException("plugin_invalid_manifest", "Invalid sample input basename '$resolved'.", 422)
                    }
                }
            }

            val seenNodes = HashSet<String>()
            m.optJSONArray("custom_nodes")?.let { nodes ->
                if (nodes.length() > 40) throw LocalProblemException("plugin_invalid_manifest", "Too many custom_nodes.", 422)
                for (i in 0 until nodes.length()) {
                    val n = nodes.optJSONObject(i) ?: throw LocalProblemException("plugin_invalid_manifest", "Invalid custom_node entry.", 422)
                    val nName = n.optStr("name", "").trim()
                    if (!NODE_NAME_RE.matches(nName)) {
                        throw LocalProblemException("plugin_invalid_manifest", "Invalid custom node name '$nName'.", 422)
                    }
                    if (!seenNodes.add(nName.lowercase(Locale.US))) {
                        throw LocalProblemException("plugin_invalid_manifest", "Duplicate custom node name '$nName'.", 422)
                    }
                    validatePublicHttpsUrl(n.optStr("repo", ""), requireNonRootPath = true, forbidQuery = true)
                    val commit = if (n.isNull("commit")) "" else n.optStr("commit", "").trim()
                    if (commit.isNotEmpty() && !COMMIT_RE.matches(commit)) {
                        throw LocalProblemException("plugin_invalid_manifest", "Invalid commit SHA for '$nName'.", 422)
                    }
                    val ref = if (n.isNull("ref")) "" else n.optStr("ref", "").trim()
                    if (ref.isNotEmpty() && (".." in ref || !REF_RE.matches(ref))) {
                        throw LocalProblemException("plugin_invalid_manifest", "Invalid Git ref for '$nName'.", 422)
                    }
                    val reqFile = if (n.isNull("requirements_file")) "requirements.txt" else n.optStr("requirements_file", "requirements.txt")
                    validateRelPath(reqFile, setOf(".txt"), 160)
                    n.optJSONArray("pip")?.let { pArr ->
                        if (pArr.length() > 30) throw LocalProblemException("plugin_invalid_manifest", "Too many pip entries on '$nName'.", 422)
                        for (j in 0 until pArr.length()) {
                            val spec = pArr.optStr(j, "")
                            if (!isSafePipSpec(spec)) {
                                throw LocalProblemException("plugin_invalid_manifest", "Unsafe pip requirement on '$nName': '$spec'.", 422)
                            }
                        }
                    }
                    n.optJSONArray("config_files")?.let { cfs ->
                        if (cfs.length() > 20) throw LocalProblemException("plugin_invalid_manifest", "Too many config_files on '$nName'.", 422)
                        for (j in 0 until cfs.length()) {
                            val cf = cfs.optJSONObject(j) ?: throw LocalProblemException("plugin_invalid_manifest", "Invalid config_file entry.", 422)
                            validateRelPath(cf.optStr("source", ""), ALLOWED_CONFIG_EXTS)
                            validateRelPath(cf.optStr("target", ""), ALLOWED_CONFIG_EXTS, 200)
                        }
                    }
                    n.optJSONObject("inline_config")?.let { ic ->
                        if (ic.length() > 10) throw LocalProblemException("plugin_invalid_manifest", "Too many inline_config entries on '$nName'.", 422)
                        val iks = ic.keys()
                        while (iks.hasNext()) {
                            val rawTgt = iks.next()
                            validateRelPath(rawTgt, ALLOWED_CONFIG_EXTS, 200)
                            val body = ic.get(rawTgt)
                            val encodedSize = (if (body is String) body else body.toString()).toByteArray(StandardCharsets.UTF_8).size
                            if (encodedSize > MAX_CONFIG_BYTES) {
                                throw LocalProblemException("plugin_invalid_manifest", "inline_config entry '$rawTgt' exceeds size limit.", 422)
                            }
                        }
                    }
                }
            }

            val seenModels = HashSet<String>()
            m.optJSONArray("models")?.let { models ->
                if (models.length() > 60) throw LocalProblemException("plugin_invalid_manifest", "Too many models.", 422)
                for (i in 0 until models.length()) {
                    val md = models.optJSONObject(i) ?: throw LocalProblemException("plugin_invalid_manifest", "Invalid model entry.", 422)
                    val mid = md.optStr("id", "").trim()
                    if (!MODEL_ID_RE.matches(mid) || !seenModels.add(mid)) {
                        throw LocalProblemException("plugin_invalid_manifest", "Invalid or duplicate model id '$mid'.", 422)
                    }
                    val target = md.optStr("target", "").trim()
                    if (target !in ALL_MODEL_CATEGORY_SET) {
                        throw LocalProblemException("plugin_invalid_manifest", "Unknown ComfyUI model category '$target'.", 422)
                    }
                    val fname = if (md.isNull("filename")) "" else md.optStr("filename", "").trim()
                    if (fname.isNotEmpty() && !FILENAME_RE.matches(fname)) {
                        throw LocalProblemException("plugin_invalid_manifest", "Invalid model filename '$fname'.", 422)
                    }
                    val rawModelUrl = if (md.isNull("url")) "" else md.optStr("url", "").trim()
                    if (rawModelUrl.isNotEmpty() && !rawModelUrl.all { it.isDigit() }) {
                        validatePublicHttpsUrl(rawModelUrl)
                    }
                }
            }
        }

        private fun resolvePluginAssetUrl(rawBase: String, safeRelPath: String): String {
            val clean = validateRelPath(safeRelPath)
            val encodedPath = clean.split('/').joinToString("/") { LocalGoogleAndDrive.encPathSegment(it) }
            return "${rawBase.trimEnd('/')}/$encodedPath"
        }

        private fun decodeStrictUtf8(bytes: ByteArray, message: String, code: String): String {
            return try {
                StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
            } catch (_: Exception) {
                throw LocalProblemException(code, message, 422)
            }
        }

        private fun mimeTypeForFilename(fname: String): String = when (fname.substringAfterLast('.', "").lowercase(Locale.US)) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "mp4" -> "video/mp4"
            "txt" -> "text/plain; charset=utf-8"
            "json" -> "application/json"
            else -> "application/octet-stream"
        }

        internal fun percentDecode(input: String): String {
            if ('%' !in input) return input
            val out = java.io.ByteArrayOutputStream(input.length)
            var i = 0
            while (i < input.length) {
                val c = input[i]
                if (c == '%' && i + 2 < input.length) {
                    val hi = Character.digit(input[i + 1], 16)
                    val lo = Character.digit(input[i + 2], 16)
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi shl 4) or lo)
                        i += 3
                        continue
                    }
                }
                out.write(c.toString().toByteArray(StandardCharsets.UTF_8))
                i++
            }
            return String(out.toByteArray(), StandardCharsets.UTF_8)
        }

        internal fun normalizeDownloadPayload(req: JSONObject): JSONObject {
            val source = req.optStr("source", "auto").ifEmpty { "auto" }
            val raw = if (req.isNull("url")) "" else req.optStr("url", "").trim()
            if (raw.isNotEmpty() && Regex("^\\d+$").matches(raw) && source in setOf("auto", "civitai")) {
                req.put("source", "civitai").put("version_id", raw.toLong()).remove("url")
                return req
            }
            if (raw.isNotEmpty()) {
                val uri = runCatching { URI.create(raw) }.getOrNull()
                val host = uri?.host?.lowercase(Locale.US).orEmpty()
                if (host in setOf("civitai.com", "www.civitai.com", "civitai.red", "www.civitai.red")) {
                    if (source == "direct") {
                        throw LocalProblemException("invalid_source", "Choose Civitai or auto source for Civitai links.", 422)
                    }
                    req.put("source", "civitai")
                    val ver = Regex("(?:modelVersionId=|/api/download/models/|/api/v1/model-versions/)(\\d+)", RegexOption.IGNORE_CASE).find(raw)
                    if (ver != null) req.put("version_id", ver.groupValues[1].toLong())
                    else Regex("/models/(\\d+)").find(uri?.rawPath.orEmpty())?.let { req.put("model_id", it.groupValues[1].toLong()) }
                    req.remove("url")
                    return req
                }
                if (host in setOf("huggingface.co", "www.huggingface.co")) {
                    if (source == "direct") {
                        throw LocalProblemException("invalid_source", "Choose Hugging Face or auto source for Hugging Face links.", 422)
                    }
                    val decodedPath = percentDecode(uri?.rawPath.orEmpty())
                    val hf = Regex("^/([^/]+/[^/]+)/(?:blob|resolve|raw)/([^/]+)/(.+)$", RegexOption.IGNORE_CASE).find(decodedPath)
                    if (hf != null) {
                        req.put("source", "huggingface")
                            .put("repo_id", hf.groupValues[1])
                            .put("revision", hf.groupValues[2])
                            .put("repo_file", hf.groupValues[3])
                            .remove("url")
                        return req
                    }
                }
                if (source == "auto") {
                    req.put("source", "direct")
                    return req
                }
            }
            if (source == "auto") {
                when {
                    req.optLong("version_id", 0L) > 0L || req.optLong("model_id", 0L) > 0L -> req.put("source", "civitai")
                    req.optStr("repo_id", "").isNotEmpty() && req.optStr("repo_file", "").isNotEmpty() -> req.put("source", "huggingface")
                }
            }
            return req
        }
    }
}
