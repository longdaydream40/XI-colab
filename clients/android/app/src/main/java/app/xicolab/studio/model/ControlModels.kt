package app.xicolab.studio.model

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

enum class SessionPhase(val wire: String, val labelZh: String, val labelEn: String, val isActive: Boolean) {
    IDLE("idle", "空闲待命", "Idle", false),
    QUEUED("queued", "排队准备中", "Queued", true),
    ALLOCATING("allocating", "申请实例中", "Allocating", true),
    BOOTING("booting", "部署环境中", "Setting Up", true),
    RUNNING("running", "运行中", "Running", true),
    STOPPING("stopping", "保存并关机中", "Stopping", true),
    RELEASE_PENDING("release_pending", "等待释放确认", "Releasing", true),
    STOPPED("stopped", "已安全释放", "Stopped", false),
    FAILED("failed", "启动未完成", "Stopped (Error)", false);

    fun label(en: Boolean): String = if (en) labelEn else labelZh

    companion object {
        fun fromWire(value: String?): SessionPhase =
            entries.firstOrNull { it.wire == value } ?: IDLE
    }
}

enum class DownloadSource(val wire: String, val labelZh: String, val labelEn: String) {
    AUTO("auto", "自动识别", "Auto"),
    DIRECT("direct", "HTTPS 直链", "Direct HTTPS"),
    HUGGINGFACE("huggingface", "Hugging Face", "Hugging Face"),
    CIVITAI("civitai", "Civitai", "Civitai");

    companion object {
        fun fromWire(value: String?): DownloadSource =
            entries.firstOrNull { it.wire == value } ?: AUTO
    }
}

data class ParsedDownloadLink(
    val source: String,
    val badgeText: String,
    val needsCivitaiKey: Boolean,
    val isValid: Boolean
)

object DownloadLinkParser {
    private val CIVITAI_DOWNLOAD_RX = Regex("/api/download/models/(\\d+)", RegexOption.IGNORE_CASE)
    private val CIVITAI_MODEL_RX = Regex("/models/(\\d+)", RegexOption.IGNORE_CASE)
    private val CIVITAI_VER_QUERY_RX = Regex("[?&]modelVersionId=(\\d+)", RegexOption.IGNORE_CASE)
    private val HF_FILE_RX = Regex("^/([^/]+/[^/]+)/(?:blob|resolve|raw)/([^/]+)/(.+)$", RegexOption.IGNORE_CASE)

    fun inspect(rawInput: String, en: Boolean = false): ParsedDownloadLink {
        val text = rawInput.trim()
        if (text.isEmpty()) return ParsedDownloadLink("auto", "", false, false)

        if (text.all { it.isDigit() } && text.length >= 3) {
            return ParsedDownloadLink(
                source = "civitai",
                badgeText = if (en) "Detected: Civitai Version #$text" else "已识别：Civitai 版本 #$text",
                needsCivitaiKey = true,
                isValid = true
            )
        }

        val uri = runCatching { URI.create(text) }.getOrNull()
        if (uri == null || !uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) {
            return ParsedDownloadLink(
                source = "auto",
                badgeText = if (en) "Paste a valid https:// link or Civitai version ID" else "请粘贴有效的 https:// 链接（或 Civitai 版本数字 ID）",
                needsCivitaiKey = false,
                isValid = false
            )
        }

        val host = uri.host.lowercase(Locale.US)
        val path = uri.rawPath.orEmpty()
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()

        if (host in setOf("civitai.com", "www.civitai.com", "civitai.red", "www.civitai.red")) {
            CIVITAI_DOWNLOAD_RX.find(path)?.let { m ->
                val v = m.groupValues[1]
                return ParsedDownloadLink("civitai", if (en) "Detected: Civitai Download · Version #$v" else "已识别：Civitai 下载链接 · 版本 #$v", true, true)
            }
            CIVITAI_VER_QUERY_RX.find(query)?.let { m ->
                val v = m.groupValues[1]
                return ParsedDownloadLink("civitai", if (en) "Detected: Civitai Model · Version #$v" else "已识别：Civitai 模型 · 版本 #$v", true, true)
            }
            CIVITAI_MODEL_RX.find(path)?.let { m ->
                val mid = m.groupValues[1]
                return ParsedDownloadLink("civitai", if (en) "Detected: Civitai Model #$mid (latest version)" else "已识别：Civitai 模型 #$mid（自动选最新版）", true, true)
            }
            return ParsedDownloadLink("civitai", if (en) "Paste a Civitai model page or download URL" else "请粘贴 Civitai 模型页或下载链接", true, false)
        }

        if (host in setOf("huggingface.co", "www.huggingface.co")) {
            val decodedPath = runCatching { URLDecoder.decode(path, StandardCharsets.UTF_8.name()) }.getOrDefault(path)
            HF_FILE_RX.find(decodedPath)?.let { m ->
                val repo = m.groupValues[1]
                return ParsedDownloadLink("huggingface", if (en) "Detected: Hugging Face · $repo" else "已识别：Hugging Face · $repo", false, true)
            }
            return ParsedDownloadLink("huggingface", if (en) "Paste a Hugging Face file link (/blob/ or /resolve/)" else "请粘贴 Hugging Face 具体文件链接（含 /blob/ 或 /resolve/）", false, false)
        }

        return ParsedDownloadLink("direct", if (en) "Detected: Direct HTTPS ($host)" else "已识别：HTTPS 直链 ($host)", false, true)
    }
}

data class Capabilities(
    val gpuChoices: List<String> = listOf("CPU", "T4", "L4", "G4", "A100", "H100"),
    val modelCategories: List<String> = DEFAULT_MODEL_CATEGORIES,
    val downloadSources: List<String> = listOf("auto", "direct", "huggingface", "civitai"),
    val maxParallelSessions: Int = 5,
    val downloadFilenameDefaults: Boolean = true,
    val optionalPreflight: Boolean = true,
    val cpuDownloadMode: Boolean = true,
    val smartDownloads: Boolean = true,
    val hotReload: Boolean = false,
    val devMode: Boolean = false,
    val localDirectMode: Boolean = false
) {
    companion object {
        val DEFAULT_MODEL_CATEGORIES = listOf(
            "animatediff_models", "checkpoints", "classifiers", "clip", "clip_vision",
            "configs", "controlnet", "diffusion_models", "embeddings", "gligen",
            "hypernetworks", "ipadapter", "latent_upscale_models", "loras", "model_patches",
            "photomaker", "pulid", "sam", "sams", "style_models", "text_encoders",
            "ultralytics", "ultralytics_bbox", "ultralytics_segm", "unet",
            "upscale_models", "vae", "vae_approx", "audio_encoders"
        ).sorted()

        fun fromJson(obj: JSONObject): Capabilities = Capabilities(
            gpuChoices = obj.optJSONArray("gpu_choices").toStringList().ifEmpty { listOf("CPU", "T4", "L4", "G4", "A100", "H100") },
            modelCategories = obj.optJSONArray("model_categories").toStringList().ifEmpty { DEFAULT_MODEL_CATEGORIES },
            downloadSources = obj.optJSONArray("download_sources").toStringList().ifEmpty { listOf("auto", "direct", "huggingface", "civitai") },
            maxParallelSessions = obj.optInt("max_parallel_sessions", 5).coerceAtLeast(1),
            downloadFilenameDefaults = obj.optBoolean("download_filename_defaults", true),
            optionalPreflight = obj.optBoolean("optional_preflight", true),
            cpuDownloadMode = obj.optBoolean("cpu_download_mode", true),
            smartDownloads = obj.optBoolean("smart_downloads", true),
            hotReload = obj.optBoolean("hot_reload", false),
            devMode = obj.optBoolean("dev_mode", false),
            localDirectMode = obj.optBoolean("local_direct_mode", false)
        )
    }
}

data class GoogleAccounts(
    val drive: String? = null,
    val colab: String? = null
) {
    val isFullyAuthorized: Boolean get() = !drive.isNullOrBlank() && !colab.isNullOrBlank()

    companion object {
        fun fromJson(obj: JSONObject?): GoogleAccounts = GoogleAccounts(
            drive = obj?.optNullableString("drive"),
            colab = obj?.optNullableString("colab")
        )
    }
}

data class UsageMetrics(
    val balance: Double? = null,
    val unitsPerHour: Double? = null,
    val activeAssignments: Int? = null,
    val source: String? = null,
    val at: Double? = null,
    val stale: Boolean = false,
    val error: String? = null
) {
    companion object {
        fun fromJson(obj: JSONObject?): UsageMetrics {
            if (obj == null) return UsageMetrics()
            return UsageMetrics(
                balance = obj.optNullableDouble("balance"),
                unitsPerHour = obj.optNullableDouble("units_per_hour"),
                activeAssignments = obj.optNullableInt("active_assignments"),
                source = obj.optNullableString("source"),
                at = obj.optNullableDouble("at"),
                stale = obj.optBoolean("stale", false),
                error = obj.optNullableString("error")
            )
        }
    }
}

data class SecretsStatus(
    val civitaiKey: Boolean = false,
    val huggingfaceToken: Boolean = false
) {
    companion object {
        fun fromJson(obj: JSONObject?): SecretsStatus = SecretsStatus(
            civitaiKey = obj?.optBoolean("civitai_key", false) == true,
            huggingfaceToken = obj?.optBoolean("huggingface_token", false) == true
        )
    }
}

data class FolderBinding(
    val folderId: String,
    val relative: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("folder_id", folderId.trim())
        if (relative.trim().isNotEmpty()) put("relative", relative.trim())
    }

    companion object {
        fun fromJson(obj: JSONObject): FolderBinding = FolderBinding(
            folderId = obj.optString("folder_id", ""),
            relative = obj.optString("relative", "")
        )
    }
}

data class MappingsConfig(
    val folders: Map<String, FolderBinding> = emptyMap(),
    val bundleSha256: String? = null,
    val requirementsSha256: String? = null,
    val requiredNodes: List<String> = emptyList(),
    val requiredModels: Map<String, List<String>> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        val foldersObj = JSONObject()
        folders.toSortedMap().forEach { (kind, binding) -> foldersObj.put(kind, binding.toJson()) }
        put("folders", foldersObj)
        bundleSha256?.trim()?.takeIf { it.isNotEmpty() }?.let { put("bundle_sha256", it.lowercase(Locale.US)) }
        requirementsSha256?.trim()?.takeIf { it.isNotEmpty() }?.let { put("requirements_sha256", it.lowercase(Locale.US)) }
        put("required_nodes", JSONArray(requiredNodes.map { it.trim() }.filter { it.isNotEmpty() }))
        val reqModelsObj = JSONObject()
        requiredModels.toSortedMap().forEach { (kind, files) ->
            val cleaned = files.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isNotEmpty()) reqModelsObj.put(kind, JSONArray(cleaned))
        }
        put("required_models", reqModelsObj)
    }

    companion object {
        fun fromJson(obj: JSONObject?): MappingsConfig {
            if (obj == null) return MappingsConfig()
            val foldersMap = linkedMapOf<String, FolderBinding>()
            obj.optJSONObject("folders")?.let { fObj ->
                fObj.keys().forEach { key ->
                    fObj.optJSONObject(key)?.let { bObj -> foldersMap[key] = FolderBinding.fromJson(bObj) }
                }
            }
            val reqModelsMap = linkedMapOf<String, List<String>>()
            obj.optJSONObject("required_models")?.let { mObj ->
                mObj.keys().forEach { key -> reqModelsMap[key] = mObj.optJSONArray(key).toStringList() }
            }
            return MappingsConfig(
                folders = foldersMap,
                bundleSha256 = obj.optNullableString("bundle_sha256"),
                requirementsSha256 = obj.optNullableString("requirements_sha256"),
                requiredNodes = obj.optJSONArray("required_nodes").toStringList(),
                requiredModels = reqModelsMap
            )
        }

        fun standardPreset(rootFolderId: String): MappingsConfig {
            val id = rootFolderId.trim()
            return MappingsConfig(
                folders = linkedMapOf(
                    "logs" to FolderBinding(id, "logs"),
                    "workflows" to FolderBinding(id, "workflows"),
                    "input" to FolderBinding(id, "input"),
                    "output" to FolderBinding(id, "output"),
                    "checkpoints" to FolderBinding(id, "models/checkpoints"),
                    "diffusion_models" to FolderBinding(id, "models/diffusion_models"),
                    "text_encoders" to FolderBinding(id, "models/text_encoders"),
                    "vae" to FolderBinding(id, "models/vae"),
                    "loras" to FolderBinding(id, "models/loras"),
                    "controlnet" to FolderBinding(id, "models/controlnet"),
                    "upscale_models" to FolderBinding(id, "models/upscale_models")
                )
            )
        }
    }
}

data class ResolvedFolder(val id: String, val name: String, val writable: Boolean)

data class PreflightResult(
    val id: String?,
    val ok: Boolean,
    val folders: Map<String, ResolvedFolder>,
    val errors: Map<String, String>,
    val expiresEpochSeconds: Double
) {
    fun remainingSeconds(nowEpochSeconds: Double = System.currentTimeMillis() / 1000.0): Long =
        (expiresEpochSeconds - nowEpochSeconds).toLong().coerceAtLeast(0L)

    fun isValidAt(nowEpochSeconds: Double = System.currentTimeMillis() / 1000.0): Boolean =
        ok && !id.isNullOrBlank() && expiresEpochSeconds > nowEpochSeconds

    companion object {
        fun fromJson(obj: JSONObject): PreflightResult {
            val foldersMap = linkedMapOf<String, ResolvedFolder>()
            obj.optJSONObject("folders")?.let { fObj ->
                fObj.keys().forEach { key ->
                    fObj.optJSONObject(key)?.let { item ->
                        foldersMap[key] = ResolvedFolder(
                            id = item.optString("id", ""),
                            name = item.optString("name", key),
                            writable = item.optBoolean("writable", false)
                        )
                    }
                }
            }
            val errorsMap = linkedMapOf<String, String>()
            obj.optJSONObject("errors")?.let { eObj ->
                eObj.keys().forEach { key -> errorsMap[key] = eObj.optString(key, "") }
            }
            return PreflightResult(
                id = obj.optNullableString("id"),
                ok = obj.optBoolean("ok", false),
                folders = foldersMap,
                errors = errorsMap,
                expiresEpochSeconds = obj.optDouble("expires", 0.0)
            )
        }
    }
}

data class DownloadTaskState(
    val id: String,
    val state: String,
    val bytes: Long = 0L,
    val totalBytes: Long? = null,
    val sha256: String? = null,
    val error: String? = null,
    val filename: String? = null
) {
    val isRunning: Boolean get() = state == "running"
    val progressFraction: Float?
        get() = totalBytes?.takeIf { it > 0L }?.let { (bytes.toFloat() / it.toFloat()).coerceIn(0f, 1f) }

    companion object {
        fun fromJson(key: String, obj: JSONObject): DownloadTaskState = DownloadTaskState(
            id = obj.optString("id", key),
            state = obj.optString("state", "running"),
            bytes = obj.optLong("bytes", 0L),
            totalBytes = obj.optNullableLong("total_bytes"),
            sha256 = obj.optNullableString("sha256"),
            error = obj.optNullableString("error"),
            filename = obj.optNullableString("filename")
        )
    }
}

data class SessionState(
    val id: String? = null,
    val phase: SessionPhase = SessionPhase.IDLE,
    val detail: String? = null,
    val mode: String? = "comfyui",
    val gpu: String? = null,
    val gpuName: String? = null,
    val progress: Int = 0,
    val retryAttempt: Int = 0,
    val busy: Boolean = false,
    val queueRunning: Int = 0,
    val queuePending: Int = 0,
    val idleSeconds: Int = 0,
    val idleMinutes: Int = 30,
    val maxRuntimeMinutes: Int = 240,
    val health: String? = null,
    val error: String? = null,
    val reason: String? = null,
    val flush: String? = null,
    val releaseConfirmed: Boolean = false,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val mounts: List<String> = emptyList(),
    val tasks: Map<String, DownloadTaskState> = emptyMap(),
    val workbenchAvailable: Boolean = false,
    val workbenchUrl: String? = null
) {
    val isCpuDownloadOnly: Boolean
        get() = gpu.equals("CPU", ignoreCase = true) || mode.equals("download_only", ignoreCase = true)

    fun displayGpuLabel(en: Boolean = false): String = when {
        isCpuDownloadOnly -> if (en) "CPU (Download Mode)" else "CPU（无卡下载模式）"
        !gpuName.isNullOrBlank() -> gpuName
        !gpu.isNullOrBlank() -> if (en) "$gpu (pending)" else "$gpu（分配中）"
        else -> if (en) "Not started" else "未启动"
    }

    fun shortCardTitle(en: Boolean = false): String {
        val tag = if (isCpuDownloadOnly) "CPU" else (gpu ?: "GPU")
        return if (phase == SessionPhase.BOOTING || phase == SessionPhase.ALLOCATING) {
            "$tag · $progress%"
        } else {
            "$tag · ${phase.label(en)}"
        }
    }

    val hasRunningDownload: Boolean get() = tasks.values.any { it.isRunning }
    val canDismiss: Boolean get() = !id.isNullOrBlank() && !phase.isActive
    val canStartNewSession: Boolean get() = !phase.isActive && phase != SessionPhase.RELEASE_PENDING

    companion object {
        fun fromJson(obj: JSONObject?): SessionState {
            if (obj == null) return SessionState()
            val tasksMap = linkedMapOf<String, DownloadTaskState>()
            obj.optJSONObject("tasks")?.let { tObj ->
                tObj.keys().forEach { key ->
                    tObj.optJSONObject(key)?.let { item ->
                        tasksMap[key] = DownloadTaskState.fromJson(key, item)
                    }
                }
            }
            val gpu = obj.optNullableString("gpu")
            val mode = obj.optNullableString("mode") ?: if (gpu.equals("CPU", ignoreCase = true)) "download_only" else "comfyui"
            return SessionState(
                id = obj.optNullableString("id"),
                phase = SessionPhase.fromWire(obj.optNullableString("phase")),
                detail = obj.optNullableString("detail"),
                mode = mode,
                gpu = gpu,
                gpuName = obj.optNullableString("gpu_name"),
                progress = obj.optInt("progress", 0).coerceIn(0, 100),
                retryAttempt = obj.optInt("retry_attempt", 0),
                busy = obj.optBoolean("busy", false),
                queueRunning = obj.optInt("queue_running", 0),
                queuePending = obj.optInt("queue_pending", 0),
                idleSeconds = obj.optInt("idle_seconds", 0),
                idleMinutes = obj.optInt("idle_minutes", 30),
                maxRuntimeMinutes = obj.optInt("max_runtime_minutes", 240),
                health = obj.optNullableString("health"),
                error = obj.optNullableString("error"),
                reason = obj.optNullableString("reason"),
                flush = obj.optNullableString("flush"),
                releaseConfirmed = obj.optBoolean("release_confirmed", false),
                createdAt = obj.optNullableString("created_at"),
                updatedAt = obj.optNullableString("updated_at"),
                mounts = obj.optJSONArray("mounts").toStringList(),
                tasks = tasksMap,
                workbenchAvailable = obj.optBoolean("workbench_available", false),
                workbenchUrl = obj.optNullableString("workbench_url")
            )
        }
    }
}

data class PluginConflict(val code: String, val target: String, val message: String) {
    companion object {
        fun fromJson(obj: JSONObject): PluginConflict = PluginConflict(
            code = obj.optString("code", "conflict"),
            target = obj.optString("target", ""),
            message = obj.optString("message", "")
        )
    }
}

data class PluginModelPreview(
    val id: String,
    val name: String,
    val target: String,
    val resolvedFilename: String?,
    val required: Boolean,
    val preload: Boolean,
    val existsOnDrive: Boolean?
) {
    companion object {
        fun fromJson(obj: JSONObject): PluginModelPreview = PluginModelPreview(
            id = obj.optString("id", ""),
            name = obj.optString("name", ""),
            target = obj.optString("target", ""),
            resolvedFilename = obj.optNullableString("resolved_filename") ?: obj.optNullableString("filename"),
            required = obj.optBoolean("required", true),
            preload = obj.optBoolean("preload", false),
            existsOnDrive = if (obj.has("exists_on_drive") && !obj.isNull("exists_on_drive")) obj.optBoolean("exists_on_drive") else null
        )
    }
}

data class PluginInspectResult(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val author: String,
    val provider: String,
    val sourceUrl: String,
    val alreadyInstalled: Boolean,
    val recommendedGpu: String?,
    val minVramGb: Int?,
    val sharedRootId: String?,
    val canAutoCreateFolders: Boolean,
    val missingCategories: List<String>,
    val warningMessages: List<String>,
    val conflictMessages: List<String>,
    val workflowSummaries: List<String>,
    val nodeSummaries: List<String>,
    val models: List<PluginModelPreview>
) {
    val needsManualRootId: Boolean get() = missingCategories.isNotEmpty() && !canAutoCreateFolders

    companion object {
        fun fromJson(obj: JSONObject): PluginInspectResult {
            val m = obj.optJSONObject("manifest") ?: obj
            val rt = m.optJSONObject("runtime")
            val warnings = buildList {
                val arr = obj.optJSONArray("warnings")
                if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.optNullableString("message")?.let { add(it) }
            }
            val conflicts = buildList {
                val arr = obj.optJSONArray("conflicts")
                if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.optNullableString("message")?.let { add(it) }
            }
            val wfs = buildList {
                val arr = m.optJSONArray("workflows")
                if (arr != null) for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { w -> add("[Workflow] " + (w.optNullableString("name") ?: w.optString("path", ""))) }
                }
            }
            val nodes = buildList {
                val arr = m.optJSONArray("custom_nodes")
                if (arr != null) for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { n ->
                        val commit = n.optNullableString("commit")
                        val pin = if (commit != null && commit.length >= 8) "SHA ${commit.take(8)}" else (n.optNullableString("ref") ?: "HEAD (unpinned)")
                        add("[Node] ${n.optString("name", "")} ($pin)")
                    }
                }
            }
            val models = buildList {
                val arr = obj.optJSONArray("models")
                if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(PluginModelPreview.fromJson(it)) }
            }
            return PluginInspectResult(
                id = m.optString("id", ""),
                name = m.optString("name", ""),
                version = m.optString("version", "1.0.0"),
                description = m.optString("description", ""),
                author = m.optString("author", ""),
                provider = obj.optString("provider", "direct"),
                sourceUrl = obj.optString("source_url", ""),
                alreadyInstalled = obj.optBoolean("already_installed", false),
                recommendedGpu = rt?.optNullableString("recommended_gpu"),
                minVramGb = rt?.optNullableInt("min_vram_gb"),
                sharedRootId = obj.optNullableString("shared_root_id"),
                canAutoCreateFolders = obj.optBoolean("can_auto_create_folders", false),
                missingCategories = obj.optJSONArray("missing_categories").toStringList(),
                warningMessages = warnings,
                conflictMessages = conflicts,
                workflowSummaries = wfs,
                nodeSummaries = nodes,
                models = models
            )
        }
    }
}

data class InstalledPlugin(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val enabled: Boolean,
    val recommendedGpu: String?,
    val workflowsCount: Int,
    val modelsCount: Int,
    val customNodesCount: Int,
    val unpinnedNodesCount: Int,
    val modelIds: List<String>
) {
    companion object {
        fun fromJson(obj: JSONObject): InstalledPlugin {
            val mids = buildList {
                val arr = obj.optJSONArray("models")
                if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.optNullableString("id")?.let { add(it) }
            }
            return InstalledPlugin(
                id = obj.optString("id", ""),
                name = obj.optString("name", ""),
                version = obj.optString("version", "1.0.0"),
                description = obj.optString("description", ""),
                enabled = obj.optBoolean("enabled", true),
                recommendedGpu = obj.optNullableString("recommended_gpu"),
                workflowsCount = obj.optInt("workflows_count", 0),
                modelsCount = obj.optInt("models_count", 0),
                customNodesCount = obj.optInt("custom_nodes_count", 0),
                unpinnedNodesCount = obj.optInt("unpinned_nodes_count", 0),
                modelIds = mids
            )
        }
    }
}

data class PluginDeployItem(
    val id: String,
    val name: String,
    val target: String,
    val filename: String?,
    val state: String,
    val bytes: Long,
    val totalBytes: Long?,
    val error: String?
) {
    val progressFraction: Float?
        get() = totalBytes?.takeIf { it > 0L }?.let { (bytes.toFloat() / it.toFloat()).coerceIn(0f, 1f) }

    companion object {
        fun fromJson(obj: JSONObject): PluginDeployItem = PluginDeployItem(
            id = obj.optString("id", ""),
            name = obj.optString("name", ""),
            target = obj.optString("target", ""),
            filename = obj.optNullableString("filename"),
            state = obj.optString("state", "pending"),
            bytes = obj.optLong("bytes", 0L),
            totalBytes = obj.optNullableLong("total_bytes"),
            error = obj.optNullableString("error")
        )
    }
}

data class PluginDeployJob(
    val id: String,
    val pluginId: String,
    val pluginName: String,
    val state: String,
    val workflowsSynced: Int,
    val totalModels: Int,
    val completedModels: Int,
    val skippedModels: Int,
    val failedModels: Int,
    val error: String?,
    val items: List<PluginDeployItem>
) {
    val isActive: Boolean
        get() = state in setOf("queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu")

    companion object {
        fun fromJson(obj: JSONObject): PluginDeployJob {
            val items = buildList {
                val arr = obj.optJSONArray("items")
                if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(PluginDeployItem.fromJson(it)) }
            }
            return PluginDeployJob(
                id = obj.optString("id", ""),
                pluginId = obj.optString("plugin_id", ""),
                pluginName = obj.optString("plugin_name", ""),
                state = obj.optString("state", "queued"),
                workflowsSynced = obj.optInt("workflows_synced", 0),
                totalModels = obj.optInt("total_models", 0),
                completedModels = obj.optInt("completed_models", 0),
                skippedModels = obj.optInt("skipped_models", 0),
                failedModels = obj.optInt("failed_models", 0),
                error = obj.optNullableString("error"),
                items = items
            )
        }
    }
}

data class ControlSnapshot(
    val session: SessionState = SessionState(),
    val sessions: List<SessionState> = emptyList(),
    val google: GoogleAccounts = GoogleAccounts(),
    val usage: UsageMetrics = UsageMetrics(),
    val secretsConfigured: SecretsStatus = SecretsStatus(),
    val mappings: MappingsConfig = MappingsConfig(),
    val archivePending: Int = 0,
    val serverTime: String? = null,
    val plugins: List<InstalledPlugin> = emptyList(),
    val pluginConflicts: List<PluginConflict> = emptyList(),
    val pluginDeploy: PluginDeployJob? = null
) {
    val activeCount: Int get() = sessions.count { it.phase.isActive }
    val hasAnyActiveSession: Boolean get() = activeCount > 0 || session.phase.isActive

    companion object {
        fun fromJson(obj: JSONObject): ControlSnapshot {
            val primary = SessionState.fromJson(obj.optJSONObject("session"))
            val arr = obj.optJSONArray("sessions")
            val list = if (arr != null) {
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(SessionState.fromJson(it)) }
                    }
                }
            } else if (!primary.id.isNullOrBlank()) {
                listOf(primary)
            } else {
                emptyList()
            }
            val plugins = buildList {
                val pArr = obj.optJSONArray("plugins")
                if (pArr != null) for (i in 0 until pArr.length()) pArr.optJSONObject(i)?.let { add(InstalledPlugin.fromJson(it)) }
            }
            val conflicts = buildList {
                val cArr = obj.optJSONArray("plugin_conflicts")
                if (cArr != null) for (i in 0 until cArr.length()) cArr.optJSONObject(i)?.let { add(PluginConflict.fromJson(it)) }
            }
            val deploy = obj.optJSONObject("plugin_deploy")?.let { PluginDeployJob.fromJson(it) }
            return ControlSnapshot(
                session = primary,
                sessions = list,
                google = GoogleAccounts.fromJson(obj.optJSONObject("google")),
                usage = UsageMetrics.fromJson(obj.optJSONObject("usage")),
                secretsConfigured = SecretsStatus.fromJson(obj.optJSONObject("secrets_configured")),
                mappings = MappingsConfig.fromJson(obj.optJSONObject("mappings")),
                archivePending = obj.optInt("archive_pending", 0),
                serverTime = obj.optNullableString("server_time"),
                plugins = plugins,
                pluginConflicts = conflicts,
                pluginDeploy = deploy
            )
        }
    }
}

data class ControlEventItem(
    val at: String,
    val sessionId: String?,
    val event: String,
    val detail: String?,
    val gpu: String?,
    val progress: Int?,
    val reason: String?,
    val error: String?,
    val flush: String?,
    val taskState: String? = null,
    val taskFilename: String? = null,
    val taskError: String? = null,
    val rawJson: String = ""
) {
    val isSoftNotice: Boolean
        get() = HumanLabels.isSoftTunnelWait(error) || HumanLabels.isSoftTunnelWait(detail)

    fun friendlyError(en: Boolean = false): String? =
        if (error.isNullOrBlank() || isSoftNotice) null else HumanLabels.friendlyError(detail, error, en)

    fun taskSummary(en: Boolean = false): String? {
        val st = taskState ?: return null
        val label = when (st) {
            "succeeded" -> if (en) "Completed" else "已完成"
            "failed" -> if (en) "Failed" else "未完成"
            "running" -> if (en) "Downloading" else "下载中"
            else -> st
        }
        return buildString {
            append(label)
            if (!taskFilename.isNullOrBlank()) append(" · ").append(taskFilename)
            if (!taskError.isNullOrBlank()) append(" · ").append(HumanLabels.friendlyError(null, taskError, en))
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): ControlEventItem {
            val t = obj.optJSONObject("task")
            return ControlEventItem(
                at = obj.optString("at", ""),
                sessionId = obj.optNullableString("session_id"),
                event = obj.optString("event", "event"),
                detail = obj.optNullableString("detail"),
                gpu = obj.optNullableString("gpu"),
                progress = obj.optNullableInt("progress"),
                reason = obj.optNullableString("reason"),
                error = obj.optNullableString("error"),
                flush = obj.optNullableString("flush"),
                taskState = t?.optNullableString("state"),
                taskFilename = t?.optNullableString("filename"),
                taskError = t?.optNullableString("error"),
                rawJson = runCatching { obj.toString(2) }.getOrElse { obj.toString() }
            )
        }
    }
}

data class DriveFolderItem(val id: String, val name: String, val writable: Boolean)

data class DriveFolderPage(val items: List<DriveFolderItem>, val nextPage: String?) {
    companion object {
        fun fromJson(obj: JSONObject): DriveFolderPage {
            val arr = obj.optJSONArray("items")
            val list = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        add(DriveFolderItem(item.optString("id", ""), item.optString("name", "(Unnamed)"), item.optBoolean("writable", false)))
                    }
                }
            }
            return DriveFolderPage(items = list, nextPage = obj.optNullableString("next_page"))
        }
    }
}

data class GoogleLoginFlowState(
    val id: String,
    val step: String,
    val driveUrl: String?,
    val colabUrl: String? = null,
    val expiresInSeconds: Int = 900
)

data class WorkbenchSessionInfo(val url: URI, val username: String, val password: String) {
    override fun toString(): String = "WorkbenchSessionInfo(url=$url, username=$username, password=[REDACTED])"
}

data class ArchiveReceipt(
    val id: String,
    val state: String,
    val savedAt: String? = null,
    val category: String = "general",
    val preview: String = ""
) {
    val isSavedToDrive: Boolean get() = state == "saved_to_drive"
}

object WorkbenchAuthGuard {
    const val REQUIRED_REALM = "XIcolab ComfyUI"

    fun shouldProceed(challengeHost: String?, challengeRealm: String?, workbenchUrl: URI?): Boolean =
        shouldProceed(challengeHost, challengeRealm, workbenchUrl, null)

    fun shouldProceed(
        challengeHost: String?,
        challengeRealm: String?,
        workbenchUrl: URI?,
        currentPageUrl: String?
    ): Boolean {
        if (challengeHost.isNullOrBlank() || challengeRealm == null || workbenchUrl == null) return false
        val expectedHost = workbenchUrl.host ?: return false
        if (!workbenchUrl.scheme.equals("https", ignoreCase = true) ||
            workbenchUrl.rawUserInfo != null ||
            (workbenchUrl.port != -1 && workbenchUrl.port != 443)
        ) {
            return false
        }
        if (!challengeHost.equals(expectedHost, ignoreCase = true) || challengeRealm != REQUIRED_REALM) {
            return false
        }
        if (!isPreCommitPageUrl(currentPageUrl)) {
            if (!shouldAllowNavigation(currentPageUrl, workbenchUrl)) return false
        }
        return true
    }

    fun shouldAllowNavigation(targetUrl: String?, workbenchUrl: URI?): Boolean {
        val raw = targetUrl?.trim() ?: return false
        if (raw.isEmpty() || workbenchUrl == null) return false
        val expectedHost = workbenchUrl.host ?: return false
        if (!workbenchUrl.scheme.equals("https", ignoreCase = true) ||
            workbenchUrl.rawUserInfo != null ||
            (workbenchUrl.port != -1 && workbenchUrl.port != 443)
        ) {
            return false
        }
        if (raw.any { it.code < 0x20 || it.code == 0x7F }) return false
        if (!raw.startsWith("https://", ignoreCase = true)) return false
        val afterScheme = raw.substring("https://".length)
        val authEnd = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (authEnd >= 0) afterScheme.substring(0, authEnd) else afterScheme
        if (authority.isEmpty() ||
            '@' in authority ||
            '\\' in authority ||
            authority.endsWith(":") ||
            authority.any { it.isWhitespace() }
        ) {
            return false
        }
        val originUri = runCatching { URI.create("https://$authority") }.getOrNull() ?: return false
        return originUri.scheme.equals("https", ignoreCase = true) &&
            originUri.rawUserInfo == null &&
            originUri.rawPath.isNullOrEmpty() &&
            originUri.rawQuery == null &&
            originUri.rawFragment == null &&
            originUri.host != null &&
            originUri.host.equals(expectedHost, ignoreCase = true) &&
            (originUri.port == -1 || originUri.port == 443)
    }

    private fun isPreCommitPageUrl(url: String?): Boolean {
        if (url == null) return true
        val trimmed = url.trim().lowercase(Locale.US)
        return trimmed.isEmpty() ||
            trimmed == "about:blank" ||
            trimmed == "chrome-error://chromewebdata/" ||
            trimmed == "chrome-error://chromewebdata"
    }
}

object OAuthUrlValidator {
    private val ALLOWED_OAUTH_HOSTS = setOf("accounts.google.com")

    fun isAllowedOAuthUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI.create(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            host in ALLOWED_OAUTH_HOSTS &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }
}

object RequestValidators {
    private val FOLDER_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,160}$")
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val MODEL_FILENAME_REGEX = Regex("^[\\p{L}\\p{N}_][\\p{L}\\p{N}_ .()+,@-]{0,199}$")
    private val SLUG_REGEX = Regex("^[a-z][a-z0-9_-]{0,39}$")
    private val HF_REPO_REGEX = Regex("^[\\w.-]+/[\\w.-]+$")
    val WEIGHT_EXTENSIONS = listOf(".safetensors", ".gguf", ".pt", ".pth", ".ckpt", ".bin", ".onnx", ".sft")
    val WRITABLE_CATEGORIES = setOf("logs", "input", "output", "workflows")

    fun isValidFolderId(value: String): Boolean = FOLDER_ID_REGEX.matches(value.trim())

    fun isValidRelativePath(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.length > 700) return false
        if (trimmed.any { it in "\\:\$\r\n\u0000" }) return false
        return trimmed.split("/").none { seg -> seg.isEmpty() || seg == "." || seg == ".." || seg != seg.trim() }
    }

    fun isValidSha256(value: String): Boolean = SHA256_REGEX.matches(value.trim())

    fun modelFormat(value: String): String? = WEIGHT_EXTENSIONS.firstOrNull {
        value.trim().endsWith(it, ignoreCase = true)
    }?.drop(1)

    fun completeModelFilename(value: String, format: String?): String {
        val name = value.trim()
        return if (name.isEmpty() || format == null || modelFormat(name) != null) name else "$name.$format"
    }

    fun isValidDownloadName(value: String): Boolean = value.isBlank() || MODEL_FILENAME_REGEX.matches(value.trim())
    fun isValidModelFilename(value: String): Boolean = isValidDownloadName(value) && modelFormat(value) != null
    fun isValidHfRepo(value: String): Boolean {
        val trimmed = value.trim()
        return HF_REPO_REGEX.matches(trimmed) && trimmed.split("/").none { it == "." || it == ".." }
    }
    fun isValidFeedbackCategory(value: String): Boolean = SLUG_REGEX.matches(value.trim())
    fun isPrintableAsciiSecret(value: String): Boolean = value.all { ch -> ch.code in 33..126 }

    fun validateMappingsForSave(config: MappingsConfig, en: Boolean = false): String? {
        if ("logs" !in config.folders) {
            return if (en) "Please configure a writable logs folder." else "请先配置可写的 logs 日志目录"
        }
        config.folders.forEach { (kind, binding) ->
            if (!isValidFolderId(binding.folderId)) {
                return if (en) "Invalid folder ID for '$kind'." else "分类「$kind」的文件夹 ID 格式无效"
            }
            if (!isValidRelativePath(binding.relative)) {
                return if (en) "Invalid subfolder path for '$kind'." else "分类「$kind」的子目录路径格式无效"
            }
        }
        if ("bundle" in config.folders) {
            val bSha = config.bundleSha256?.trim().orEmpty()
            val rSha = config.requirementsSha256?.trim().orEmpty()
            if (!isValidSha256(bSha) || !isValidSha256(rSha)) {
                return if (en) "Bundle mapping requires 64-char SHA-256 checksums." else "配置镜像包时需要填写 64 位 SHA-256 校验值"
            }
        }
        return null
    }
}

object HumanLabels {
    fun detailLabel(detail: String?, en: Boolean = false): String = when (detail) {
        null, "" -> if (en) "Ready to launch" else "等待启动"
        "preflight_recheck", "verifying_account_and_folders" -> if (en) "Checking account and Drive folders" else "正在核对账号与网盘目录"
        "resolving_drive_folders" -> if (en) "Resolving Drive folders" else "正在定位网盘目录"
        "requesting_selected_gpu" -> if (en) "Requesting cloud runtime from Colab" else "正在向 Colab 申请实例"
        "retrying_allocation" -> if (en) "Colab is busy (503). Automatically retrying allocation..." else "Colab 暂时繁忙（503），正在自动重试开卡…"
        "uploading_worker" -> if (en) "Preparing cloud runtime" else "正在准备云端启动环境"
        "checking_drive_broker", "drive_broker_reachable" -> if (en) "Connecting Drive access channel" else "正在建立网盘访问通道"
        "booting", "worker_started" -> if (en) "Runtime started" else "云端环境已启动"
        "checking_gpu_and_tools" -> if (en) "Checking hardware and tools" else "正在检查硬件并准备工具"
        "mounting_drive" -> if (en) "Connecting Google Drive folders" else "正在挂载 Google Drive 目录"
        "installing_comfy", "restoring_comfyui" -> if (en) "Installing ComfyUI and dependencies" else "正在安装 ComfyUI 与依赖"
        "installing_plugin_nodes" -> if (en) "Installing enabled plugin custom nodes and configs" else "正在安装已启用插件的自定义节点与配置"
        "caching_required_models" -> if (en) "Caching core models to local SSD" else "正在预热核心模型到本地高速盘"
        "starting_comfy", "starting_and_verifying_comfyui" -> if (en) "Starting ComfyUI and checking nodes" else "正在启动 ComfyUI 并自检节点"
        "checking_authenticated_tunnel", "waiting_public_tunnel" -> if (en) "Waiting for secure tunnel to go live..." else "正在等待安全访问通道就绪，马上就好～"
        "ready" -> if (en) "Ready to use" else "已准备就绪"
        "stop_requested" -> if (en) "Stopping instance" else "正在保存并关机"
        "stop_requested_during_allocation" -> if (en) "Canceling allocation" else "正在取消开卡并释放"
        "draining_drive_writes" -> if (en) "Syncing pending Drive writes" else "正在同步网盘缓存"
        "drive_flush_confirmed" -> if (en) "All Drive writes saved" else "网盘文件已全部写回"
        "drive_flush_unconfirmed" -> if (en) "Released promptly; check Drive outputs" else "已优先释放，请检查最新输出"
        "release_confirmed" -> if (en) "Instance released" else "实例已安全释放"
        "release_unconfirmed" -> if (en) "Waiting for release confirmation" else "正在确认释放"
        "colab_assignment_ended" -> if (en) "Cloud session ended" else "云端会话已结束"
        "preflight_failed" -> if (en) "Drive folder check failed" else "网盘目录检查未通过"
        "compute_units_required" -> if (en) "Positive Colab compute units required for GPU mode" else "GPU 模式需要 Colab 算力余额大于 0"
        "startup_timeout" -> if (en) "Setup timed out; instance released" else "部署超时，已自动释放"
        "worker_failed" -> if (en) "Runtime setup encountered an error" else "云端部署遇到一点问题"
        "worker_health_lost" -> if (en) "Runtime connection lost; released automatically" else "云端实例断开，已自动释放"
        "controller_restarted" -> if (en) "Controller restarted; cleaning up" else "服务重启，正在回收旧实例"
        "controller_shutdown" -> if (en) "Controller shutting down" else "服务关闭，正在回收实例"
        else -> detail
    }

    fun eventTitle(event: String?, en: Boolean = false): String = when (event) {
        null, "" -> if (en) "Activity" else "系统动态"
        "session_queued" -> if (en) "Launch queued" else "已提交启动任务"
        "session_allocating" -> if (en) "Allocating runtime" else "申请云端实例"
        "session_booting" -> if (en) "Setting up runtime" else "部署运行环境"
        "session_running" -> if (en) "Instance ready" else "实例已就绪"
        "session_stopping" -> if (en) "Stopping instance" else "正在停止实例"
        "session_release_pending" -> if (en) "Releasing instance" else "等待释放确认"
        "session_stopped" -> if (en) "Instance released" else "实例已安全释放"
        "session_failed" -> if (en) "Launch failed" else "启动未完成"
        "download_queued" -> if (en) "Download started" else "已开始下载模型"
        "download_succeeded" -> if (en) "Download completed" else "模型已保存到网盘"
        "download_failed" -> if (en) "Download failed" else "模型下载未完成"
        "feedback" -> if (en) "Feedback sent" else "已发送反馈"
        "plugin_installed" -> if (en) "Plugin installed" else "已安装插件"
        "plugin_updated" -> if (en) "Plugin updated" else "已更新插件"
        "plugin_uninstalled" -> if (en) "Plugin uninstalled" else "已卸载插件"
        "monitor_internal_error" -> if (en) "Background check notice" else "后台巡检短暂波动"
        else -> event
    }

    fun isSoftTunnelWait(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val lower = text.lowercase(Locale.US)
        return "public comfyui tunnel" in lower ||
            "checking_authenticated_tunnel" in lower ||
            "waiting_public_tunnel" in lower ||
            "retrying_allocation" in lower
    }

    fun friendlyError(code: String?, rawMessage: String? = null, en: Boolean = false): String {
        val raw = rawMessage?.trim().orEmpty()
        if (isSoftTunnelWait(raw) || code == "checking_authenticated_tunnel" || code == "waiting_public_tunnel") {
            return if (en) "Waiting for secure public tunnel to go live..." else "正在等待安全访问通道就绪，马上就好～"
        }
        if (code == "retrying_allocation") {
            return if (en) "Colab is busy (503). Automatically retrying..." else "Colab 暂时繁忙（503），正在自动重试开卡…"
        }
        val norm = code?.trim()?.lowercase(Locale.US)
        if (en) {
            return when (norm) {
                "unauthorized" -> "Invalid or expired pairing token. Check Settings."
                "oauth_not_configured" -> "Import your Google Drive Desktop OAuth JSON in Settings first."
                "invalid_oauth_json" -> raw.ifBlank { "Invalid Google Drive OAuth JSON or credentials." }
                "dev_mode_disabled" -> "Enable Dev Mode (--dev-mode) before syncing ComfyUI core source."
                "oauth_invalid_callback" -> "Invalid callback URL. Paste the full browser address containing state and code parameters."
                "oauth_invalid_state" -> "Invalid or expired OAuth state. Please start authorization again."
                "oauth_session_missing" -> "Sign-in session expired. Start a new authorization flow."
                "oauth_step" -> "Complete Step 1 (Google Drive consent) before Colab consent."
                "google_auth_required" -> "Please authorize Google Drive and Colab in Settings first."
                "google_sign_in_required" -> "Google authorization is missing or expired. Re-authorize in Settings."
                "google_grant_rejected" -> "Google authorization expired or was rejected (Testing-mode OAuth refresh tokens expire after 7 days). Re-authorize in Settings."
                "google_identity_unavailable" -> "Could not retrieve Google account identity. Please retry."
                "google_scopes_missing" -> "Missing required Google scopes. Re-authorize and grant all requested Drive/Colab permissions."
                "google_unavailable" -> "Could not reach Google auth servers. Check controller network or proxy."
                "drive_scope_not_isolated" -> "Drive and Colab authorization scopes conflict. Please restart two-step sign-in."
                "drive_missing" -> "Drive folder or file does not exist or is not accessible."
                "drive_denied" -> "The signed-in Google account cannot access this Drive item."
                "drive_unavailable" -> "Google Drive is temporarily unavailable. Please retry."
                "drive_not_folder" -> "The selected Drive item is not a readable folder."
                "drive_read_only" -> "The selected Drive folder is read-only."
                "drive_ambiguous" -> "Multiple Drive folders match this path. Bind the exact folder ID instead."
                "drive_missing_child" -> raw.ifBlank { "Required Drive child item was not found." }
                "bundle_digest" -> "ComfyUI bundle SHA-256 digest does not match your mapping."
                "broker_not_listening" -> "Local Drive token broker is not listening."
                "broker_not_reachable" -> "Cloud runtime could not reach the Drive broker tunnel."
                "cloudflared_missing" -> "cloudflared is missing on the controller host."
                "mappings_incomplete" -> "Folder mappings are incomplete. Configure a writable logs folder first."
                "preflight_required" -> "Drive check expired. Run Drive Check again or launch directly."
                "preflight_failed" -> "Drive folder check failed. Verify folder permissions."
                "session_active" -> "Stop active instances before changing this setting."
                "too_many_sessions" -> "Maximum number of concurrent instances reached."
                "cpu_mode_no_canvas" -> "CPU Download Mode does not run a ComfyUI canvas."
                "compute_units_required" -> "GPU mode requires positive Colab compute units. You can still use CPU Download Mode."
                "colab_capacity" -> "This runtime is currently unavailable on Colab. Try again later or pick another tier."
                "colab_allocation_503", "colab_allocation_http" -> "Colab could not allocate the runtime after retries. Please try again shortly."
                "colab_allocation_timeout" -> "Allocation timed out. Checking account status to ensure no orphan instance remains."
                "colab_allocation_connection" -> "Network error while contacting Google Colab. Check your connection and retry."
                "colab_usage_unavailable" -> "Could not check Colab balance. Please retry."
                "worker_not_running" -> "The selected instance is not running yet."
                "worker_busy" -> "Another download is currently running on this instance."
                "download_mapping_required" -> "Configure a writable Drive folder for this model category first."
                "invalid_source" -> raw.ifBlank { "Please check the model link format." }
                "plugin_conflict" -> raw.ifBlank { "Enabled plugins have conflicting nodes or ComfyUI commits." }
                "plugin_deploy_busy" -> "Another plugin deployment job is already in progress."
                "plugin_manifest_not_found" -> raw.ifBlank { "Could not find xicolab-plugin.json in this repository." }
                "plugin_invalid_manifest" -> raw.ifBlank { "Invalid xicolab-plugin.json manifest." }
                "plugin_root_required" -> raw.ifBlank { "Specify a shared Drive root folder ID or map missing categories first." }
                "plugin_missing_folders" -> raw.ifBlank { "Missing Drive folder mappings required by this plugin." }
                "validation_error" -> "Please check your inputs and try again."
                else -> raw.ifBlank { "Request failed. Open Logs for details." }
            }
        }
        val byCode = when (norm) {
            "unauthorized" -> "配对令牌不太对哦，请到设置页重新填写～"
            "oauth_not_configured" -> "本机直连模式需先在设置页导入你的 Google Drive OAuth JSON（Client ID 与 Secret）～"
            "invalid_oauth_json" -> raw.ifBlank { "Google Drive OAuth JSON 或凭据格式无效，请检查后重试～" }
            "dev_mode_disabled" -> "核心源码热同步默认关闭，请先开启开发者模式（--dev-mode）再重试～"
            "oauth_invalid_callback" -> "回调地址无效，请从浏览器地址栏复制包含 state 和 code 参数的完整链接～"
            "oauth_invalid_state" -> "授权回调状态已失效，请重新发起 Google 授权～"
            "oauth_session_missing" -> "本次授权会话已过期，请点击「开始授权」重试～"
            "oauth_step" -> "请先完成第 1 步 Google Drive 授权，再进行 Colab 授权～"
            "google_auth_required" -> "还没有完成 Google Drive 和 Colab 授权，请先去设置页授权～"
            "google_sign_in_required" -> "Google 账号授权已失效，请前往设置页重新授权～"
            "google_grant_rejected" -> "Google 授权已过期或被拒绝（测试态 OAuth 刷新令牌 7 天会自动失效），请前往设置页重新授权～"
            "google_identity_unavailable" -> "暂时无法获取 Google 账号信息，请稍后重试～"
            "google_scopes_missing" -> "授权权限不完整，请重新授权并勾选所需的 Drive / Colab 权限～"
            "google_unavailable" -> "连接 Google 认证服务失败，请检查控制端网络或代理～"
            "drive_scope_not_isolated" -> "Drive 与 Colab 授权范围冲突，请重新发起双步授权～"
            "drive_missing" -> "网盘中找不到该文件或目录，请确认 ID 是否正确～"
            "drive_denied" -> "当前 Google 账号无权访问该网盘目录～"
            "drive_unavailable" -> "Google Drive 接口暂时繁忙，请稍后重试～"
            "drive_not_folder" -> "所选网盘项目不是有效的可读文件夹～"
            "drive_read_only" -> "所选网盘目录为只读，无法写入文件或模型～"
            "drive_ambiguous" -> "网盘中存在多个同名子目录，请直接绑定具体目录 ID～"
            "drive_missing_child" -> "指定的网盘子目录或文件不存在～"
            "bundle_digest" -> "网盘镜像包的 SHA-256 校验值与配置不一致～"
            "broker_not_listening" -> "本地网盘中继服务未启动，请检查控制端运行状态～"
            "broker_not_reachable" -> "云端实例暂时无法连接网盘通道，请检查网络或 cloudflared～"
            "cloudflared_missing" -> "控制端未安装 cloudflared，无法建立网盘安全通道～"
            "mappings_incomplete" -> "网盘目录映射还没配齐，请先配置可写的 logs 目录～"
            "preflight_required" -> "上次网盘自检已过期，可直接启动或重新检查～"
            "preflight_failed" -> "网盘目录或权限有变化，请到网盘目录页检查一下～"
            "session_active" -> "请先停止所有运行中的实例再修改此配置～"
            "too_many_sessions" -> "同时运行的实例数量已达上限，请先停止一台不需要的实例～"
            "cpu_mode_no_canvas" -> "无卡下载模式（CPU）仅用于高速下载模型，不运行 ComfyUI 画布～"
            "compute_units_required" -> "GPU 模式需要 Colab 算力余额大于 0；若只需下载模型，可选择「CPU 无卡下载模式」～"
            "colab_capacity" -> "Colab 这会儿该型号显卡名额紧张，可以稍后再试或换一款显卡～"
            "colab_allocation_503", "colab_allocation_http" -> "已多次自动重试开卡，Colab 暂时仍繁忙，请稍后再试～"
            "colab_allocation_timeout" -> "申请实例响应超时，系统会自动核对防止漏释放～"
            "colab_allocation_connection" -> "连接 Google Colab 网络波动，请检查网络后重试～"
            "colab_usage_unavailable" -> "暂时查不到 Colab 余额，请稍后再试～"
            "colab_release_unconfirmed" -> "Colab 正在确认释放实例，系统会自动持续跟进～"
            "worker_not_running" -> "所选实例还没运行就绪，请稍候一下～"
            "worker_busy" -> "当前实例正在处理上一个下载任务，完成后即可继续～"
            "download_mapping_required" -> "这个模型分类还没绑定可写网盘目录，请先去网盘目录页配置～"
            "invalid_source" -> "模型链接格式不太对哦，请粘贴 Civitai、Hugging Face 或 HTTPS 链接～"
            "plugin_conflict" -> raw.ifBlank { "已启用插件之间存在节点或版本冲突，请先停用冲突插件～" }
            "plugin_deploy_busy" -> "当前已有一个插件正在部署中，请等待完成或先取消～"
            "plugin_manifest_not_found" -> "未在仓库中找到 xicolab-plugin.json，请检查仓库地址或分支～"
            "plugin_invalid_manifest" -> raw.ifBlank { "插件清单 xicolab-plugin.json 格式校验未通过～" }
            "plugin_root_required" -> "未检测到统一网盘根目录，请填入根目录 ID 或先到「网盘目录」页配置～"
            "plugin_missing_folders" -> raw.ifBlank { "插件所需的网盘分类尚未映射，请开启自动补建目录或手动配置～" }
            "validation_error" -> "填写的内容格式有误，请检查后再试～"
            else -> null
        }
        if (byCode != null) return byCode
        if (raw.isEmpty()) return "遇到了一点小问题，点开日志可以查看详情～"
        val lower = raw.lowercase(Locale.US)
        if ("already exists" in lower) return "网盘里已经有同名文件啦，换个文件名就不会覆盖旧模型～"
        if ("sha-256" in lower || "hash mismatch" in lower) return "文件校验码不一致，为保证安全已取消，请查看日志详情～"
        if ("civitai" in lower && "401" in lower) return "Civitai 需要有效的 API Key 才能下载此模型，请保存后重试～"
        if ("timeout" in lower || "timed out" in lower) return "网络请求超时，请稍后刷新状态确认～"
        if ("connection" in lower || "refused" in lower || "unreachable" in lower) return "暂时连不上控制端，请检查网络或 Tailscale 状态后重试～"
        val cjkCount = raw.count { it in '\u4E00'..'\u9FFF' }
        if (cjkCount >= 2) return raw
        return "操作未能完成，请点击日志查看完整详情～"
    }

    fun categoryLabel(kind: String, en: Boolean = false): String = if (en) {
        when (kind) {
            "logs" -> "Logs Archive (logs · required)"
            "bundle" -> "ComfyUI Bundle (bundle)"
            "workflows" -> "Workflows (workflows)"
            "input" -> "Input (input)"
            "output" -> "Output (output)"
            "diffusion_models" -> "Diffusion Models (diffusion_models)"
            "loras" -> "LoRAs (loras)"
            "text_encoders" -> "Text Encoders (text_encoders)"
            "vae" -> "VAE (vae)"
            "upscale_models" -> "Upscale Models (upscale_models)"
            "ultralytics" -> "Ultralytics Detectors (ultralytics)"
            "ultralytics_bbox" -> "BBox Detectors (ultralytics_bbox)"
            "controlnet" -> "ControlNet (controlnet)"
            "checkpoints" -> "Checkpoints (checkpoints)"
            else -> kind
        }
    } else {
        when (kind) {
            "logs" -> "日志归档 (logs · 必填)"
            "bundle" -> "ComfyUI 镜像包 (bundle)"
            "workflows" -> "工作流 (workflows)"
            "input" -> "输入素材 (input)"
            "output" -> "成品输出 (output)"
            "diffusion_models" -> "扩散大模型 (diffusion_models)"
            "loras" -> "LoRA 模型 (loras)"
            "text_encoders" -> "文本编码器 (text_encoders)"
            "vae" -> "VAE 模型 (vae)"
            "upscale_models" -> "放大模型 (upscale_models)"
            "ultralytics" -> "Ultralytics 检测器 (ultralytics)"
            "ultralytics_bbox" -> "目标检测器 (ultralytics_bbox)"
            "controlnet" -> "ControlNet (controlnet)"
            "checkpoints" -> "Checkpoints (checkpoints)"
            else -> kind
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun formatDurationSeconds(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val m = safe / 60
        val s = safe % 60
        return when {
            m >= 60 -> "${m / 60}h ${m % 60}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            val v = optString(i, "")
            if (v.isNotEmpty()) add(v)
        }
    }
}

private fun JSONObject.optNullableString(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

private fun JSONObject.optNullableDouble(key: String): Double? =
    if (!has(key) || isNull(key)) null else runCatching { getDouble(key) }.getOrNull()

private fun JSONObject.optNullableInt(key: String): Int? =
    if (!has(key) || isNull(key)) null else runCatching { getInt(key) }.getOrNull()

private fun JSONObject.optNullableLong(key: String): Long? =
    if (!has(key) || isNull(key)) null else runCatching { getLong(key) }.getOrNull()
