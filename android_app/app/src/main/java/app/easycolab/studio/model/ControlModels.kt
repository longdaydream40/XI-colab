package app.easycolab.studio.model

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

enum class SessionPhase(val wire: String, val labelZh: String, val isActive: Boolean) {
    IDLE("idle", "空闲待命", false),
    QUEUED("queued", "排队受理中", true),
    ALLOCATING("allocating", "申请云端显卡中", true),
    BOOTING("booting", "环境部署与挂载中", true),
    RUNNING("running", "工作台运行中", true),
    STOPPING("stopping", "正在刷写网盘并停机", true),
    RELEASE_PENDING("release_pending", "等待释放确认", true),
    STOPPED("stopped", "已安全释放", false),
    FAILED("failed", "启动或运行异常", false);

    companion object {
        fun fromWire(value: String?): SessionPhase =
            entries.firstOrNull { it.wire == value } ?: IDLE
    }
}

enum class DownloadSource(val wire: String, val labelZh: String) {
    DIRECT("direct", "HTTPS 直链"),
    HUGGINGFACE("huggingface", "Hugging Face"),
    CIVITAI("civitai", "Civitai");

    companion object {
        fun fromWire(value: String?): DownloadSource =
            entries.firstOrNull { it.wire == value } ?: CIVITAI
    }
}

data class Capabilities(
    val gpuChoices: List<String> = listOf("T4", "L4", "G4", "A100", "H100"),
    val modelCategories: List<String> = DEFAULT_MODEL_CATEGORIES,
    val downloadSources: List<String> = listOf("direct", "huggingface", "civitai"),
    val maxParallelSessions: Int = 1,
    val downloadFilenameDefaults: Boolean = false,
    val optionalPreflight: Boolean = true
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
            gpuChoices = obj.optJSONArray("gpu_choices").toStringList().ifEmpty { listOf("T4", "L4", "G4", "A100", "H100") },
            modelCategories = obj.optJSONArray("model_categories").toStringList().ifEmpty { DEFAULT_MODEL_CATEGORIES },
            downloadSources = obj.optJSONArray("download_sources").toStringList().ifEmpty { listOf("direct", "huggingface", "civitai") },
            maxParallelSessions = obj.optInt("max_parallel_sessions", 1),
            downloadFilenameDefaults = obj.optBoolean("download_filename_defaults", false),
            optionalPreflight = obj.optBoolean("optional_preflight", true)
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
        if (relative.trim().isNotEmpty()) {
            put("relative", relative.trim())
        }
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
        folders.toSortedMap().forEach { (kind, binding) ->
            foldersObj.put(kind, binding.toJson())
        }
        put("folders", foldersObj)
        bundleSha256?.trim()?.takeIf { it.isNotEmpty() }?.let { put("bundle_sha256", it.lowercase(Locale.US)) }
        requirementsSha256?.trim()?.takeIf { it.isNotEmpty() }?.let { put("requirements_sha256", it.lowercase(Locale.US)) }
        put("required_nodes", JSONArray(requiredNodes.map { it.trim() }.filter { it.isNotEmpty() }))
        val reqModelsObj = JSONObject()
        requiredModels.toSortedMap().forEach { (kind, files) ->
            val cleaned = files.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isNotEmpty()) {
                reqModelsObj.put(kind, JSONArray(cleaned))
            }
        }
        put("required_models", reqModelsObj)
    }

    companion object {
        fun fromJson(obj: JSONObject?): MappingsConfig {
            if (obj == null) return MappingsConfig()
            val foldersMap = linkedMapOf<String, FolderBinding>()
            obj.optJSONObject("folders")?.let { fObj ->
                fObj.keys().forEach { key ->
                    fObj.optJSONObject(key)?.let { bObj ->
                        foldersMap[key] = FolderBinding.fromJson(bObj)
                    }
                }
            }
            val reqModelsMap = linkedMapOf<String, List<String>>()
            obj.optJSONObject("required_models")?.let { mObj ->
                mObj.keys().forEach { key ->
                    reqModelsMap[key] = mObj.optJSONArray(key).toStringList()
                }
            }
            return MappingsConfig(
                folders = foldersMap,
                bundleSha256 = obj.optNullableString("bundle_sha256"),
                requirementsSha256 = obj.optNullableString("requirements_sha256"),
                requiredNodes = obj.optJSONArray("required_nodes").toStringList(),
                requiredModels = reqModelsMap
            )
        }

        /** Builds the Krea 2 preset from docs/backend/krea2-mappings.example.json using a real root Drive folder ID. */
        fun krea2Preset(rootFolderId: String): MappingsConfig {
            val id = rootFolderId.trim()
            return MappingsConfig(
                folders = linkedMapOf(
                    "bundle" to FolderBinding(id, ""),
                    "workflows" to FolderBinding(id, "workflows"),
                    "input" to FolderBinding(id, "input"),
                    "output" to FolderBinding(id, "output"),
                    "logs" to FolderBinding(id, "logs"),
                    "diffusion_models" to FolderBinding(id, "models/diffusion_models"),
                    "text_encoders" to FolderBinding(id, "models/text_encoders"),
                    "vae" to FolderBinding(id, "models/vae"),
                    "loras" to FolderBinding(id, "models/loras"),
                    "ultralytics" to FolderBinding(id, "models/ultralytics"),
                    "ultralytics_bbox" to FolderBinding(id, "models/ultralytics/bbox"),
                    "upscale_models" to FolderBinding(id, "models/upscale_models")
                ),
                bundleSha256 = "674fdb1ff859e22cbaa9face19fb980b9a6a871f510aa183fd33d2928a5d99e6",
                requirementsSha256 = "d5b5b78bd7d7f1a8d2d31b6621beb8689cd3f4745de8ab424bfb3518c08d8752",
                requiredNodes = listOf(
                    "LoraLoaderModelOnly",
                    "UNETLoader",
                    "VAELoader",
                    "UltralyticsDetectorProvider"
                ),
                requiredModels = linkedMapOf(
                    "diffusion_models" to listOf("krea2_turbo_int8_convrot.safetensors"),
                    "text_encoders" to listOf("qwen3vl_4b_fp8_scaled.safetensors"),
                    "vae" to listOf("qwen_image_vae.safetensors"),
                    "upscale_models" to listOf("RealESRGAN_x4plus_anime_6B.pth"),
                    "ultralytics" to listOf("bbox/face_yolov8m.pt"),
                    "ultralytics_bbox" to listOf("face_yolov8m.pt")
                )
            )
        }
    }
}

data class ResolvedFolder(
    val id: String,
    val name: String,
    val writable: Boolean
)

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
                eObj.keys().forEach { key ->
                    errorsMap[key] = eObj.optString(key, "")
                }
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
    val state: String, // running / succeeded / failed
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
    val gpu: String? = null,
    val gpuName: String? = null,
    val progress: Int = 0,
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
    val displayGpuLabel: String
        get() = when {
            !gpuName.isNullOrBlank() -> gpuName
            !gpu.isNullOrBlank() -> "$gpu（待确认）"
            else -> "未分配"
        }

    val hasRunningDownload: Boolean get() = tasks.values.any { it.isRunning }

    val canStartNewSession: Boolean
        get() = !phase.isActive && phase != SessionPhase.RELEASE_PENDING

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
            return SessionState(
                id = obj.optNullableString("id"),
                phase = SessionPhase.fromWire(obj.optNullableString("phase")),
                detail = obj.optNullableString("detail"),
                gpu = obj.optNullableString("gpu"),
                gpuName = obj.optNullableString("gpu_name"),
                progress = obj.optInt("progress", 0).coerceIn(0, 100),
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

data class ControlSnapshot(
    val session: SessionState = SessionState(),
    val google: GoogleAccounts = GoogleAccounts(),
    val usage: UsageMetrics = UsageMetrics(),
    val secretsConfigured: SecretsStatus = SecretsStatus(),
    val mappings: MappingsConfig = MappingsConfig(),
    val archivePending: Int = 0,
    val serverTime: String? = null
) {
    companion object {
        fun fromJson(obj: JSONObject): ControlSnapshot = ControlSnapshot(
            session = SessionState.fromJson(obj.optJSONObject("session")),
            google = GoogleAccounts.fromJson(obj.optJSONObject("google")),
            usage = UsageMetrics.fromJson(obj.optJSONObject("usage")),
            secretsConfigured = SecretsStatus.fromJson(obj.optJSONObject("secrets_configured")),
            mappings = MappingsConfig.fromJson(obj.optJSONObject("mappings")),
            archivePending = obj.optInt("archive_pending", 0),
            serverTime = obj.optNullableString("server_time")
        )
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
    val taskSummary: String?,
    val rawJson: String = ""
) {
    val isSoftNotice: Boolean
        get() = HumanLabels.isSoftTunnelWait(error) || HumanLabels.isSoftTunnelWait(detail)

    val friendlyError: String?
        get() = if (error.isNullOrBlank() || isSoftNotice) null else HumanLabels.friendlyErrorZh(detail, error)

    companion object {
        fun fromJson(obj: JSONObject): ControlEventItem {
            val taskObj = obj.optJSONObject("task")
            val taskSummary = taskObj?.let { t ->
                val state = when (val s = t.optString("state", "")) {
                    "succeeded" -> "已完成"
                    "failed" -> "未完成"
                    "running" -> "下载中"
                    else -> s
                }
                val err = t.optNullableString("error")
                val sha = t.optNullableString("sha256")?.take(12)
                buildString {
                    append("下载状态: ").append(state)
                    if (!sha.isNullOrBlank()) append(" · SHA256: ").append(sha).append("…")
                    if (!err.isNullOrBlank()) append(" · ").append(HumanLabels.friendlyErrorZh(null, err))
                }
            }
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
                taskSummary = taskSummary,
                rawJson = runCatching { obj.toString(2) }.getOrElse { obj.toString() }
            )
        }
    }
}

data class DriveFolderItem(
    val id: String,
    val name: String,
    val writable: Boolean
)

data class DriveFolderPage(
    val items: List<DriveFolderItem>,
    val nextPage: String?
) {
    companion object {
        fun fromJson(obj: JSONObject): DriveFolderPage {
            val arr = obj.optJSONArray("items")
            val list = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        add(
                            DriveFolderItem(
                                id = item.optString("id", ""),
                                name = item.optString("name", "(未命名)"),
                                writable = item.optBoolean("writable", false)
                            )
                        )
                    }
                }
            }
            return DriveFolderPage(items = list, nextPage = obj.optNullableString("next_page"))
        }
    }
}

data class GoogleLoginFlowState(
    val id: String,
    val step: String, // drive / colab / failed
    val driveUrl: String?,
    val colabUrl: String? = null,
    val expiresInSeconds: Int = 900
)

data class WorkbenchSessionInfo(
    val url: URI,
    val username: String,
    val password: String
)

data class ArchiveReceipt(
    val id: String,
    val state: String, // queued_for_drive / saved_to_drive
    val savedAt: String? = null,
    val category: String = "general",
    val preview: String = ""
) {
    val isSavedToDrive: Boolean get() = state == "saved_to_drive"
}

/**
 * Security guard for ComfyUI WebView HTTP Basic Authentication.
 * Strictly follows docs/backend/API.zh-CN.md:
 * Proceed ONLY when the challenged host matches the active workbench host AND realm == "EasyColab ComfyUI".
 */
object WorkbenchAuthGuard {
    const val REQUIRED_REALM = "EasyColab ComfyUI"

    fun shouldProceed(
        challengeHost: String?,
        challengeRealm: String?,
        workbenchUrl: URI?
    ): Boolean {
        if (challengeHost.isNullOrBlank() || challengeRealm == null || workbenchUrl == null) {
            return false
        }
        val expectedHost = workbenchUrl.host ?: return false
        return challengeHost.equals(expectedHost, ignoreCase = true) &&
            challengeRealm == REQUIRED_REALM
    }
}

object RequestValidators {
    private val FOLDER_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,160}$")
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val MODEL_FILENAME_REGEX = Regex("^[\\p{L}\\p{N}_][\\p{L}\\p{N}_ .()+,@-]{0,199}$")
    private val SLUG_REGEX = Regex("^[a-z][a-z0-9_-]{0,39}$")
    private val HF_REPO_REGEX = Regex("^[\\w.-]+/[\\w.-]+$")
    val WEIGHT_EXTENSIONS = listOf(
        ".safetensors", ".gguf", ".pt", ".pth", ".ckpt", ".bin", ".onnx", ".sft"
    )
    val WRITABLE_CATEGORIES = setOf("logs", "input", "output", "workflows")

    fun isValidFolderId(value: String): Boolean = FOLDER_ID_REGEX.matches(value.trim())

    fun isValidRelativePath(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.length > 700) return false
        if (trimmed.any { it in "\\:\$\r\n\u0000" }) return false
        return trimmed.split("/").none { seg ->
            seg.isEmpty() || seg == "." || seg == ".." || seg != seg.trim()
        }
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
        if (!HF_REPO_REGEX.matches(trimmed)) return false
        return trimmed.split("/").none { it == "." || it == ".." }
    }

    fun isValidFeedbackCategory(value: String): Boolean = SLUG_REGEX.matches(value.trim())

    fun isPrintableAsciiSecret(value: String): Boolean =
        value.all { ch -> ch.code in 33..126 }

    fun validateMappingsForSave(config: MappingsConfig): String? {
        if ("logs" !in config.folders) {
            return "请至少配置可写的 logs 日志归档目录"
        }
        config.folders.forEach { (kind, binding) ->
            if (!isValidFolderId(binding.folderId)) {
                return "分类「$kind」的文件夹 ID 格式无效（需 8–160 位字母/数字/_/-）"
            }
            if (!isValidRelativePath(binding.relative)) {
                return "分类「$kind」的相对路径不合法（禁止绝对路径、.. 或特殊符号）"
            }
        }
        if ("bundle" in config.folders) {
            val bSha = config.bundleSha256?.trim().orEmpty()
            val rSha = config.requirementsSha256?.trim().orEmpty()
            if (!isValidSha256(bSha) || !isValidSha256(rSha)) {
                return "配置 bundle 目录时必须填写有效的 64 位 bundle_sha256 和 requirements_sha256"
            }
        }
        return null
    }
}

object HumanLabels {
    fun detailLabel(detail: String?): String = when (detail) {
        null, "" -> "等待指令"
        "preflight_recheck" -> "开机前快速核对网盘目录与额度"
        "resolving_drive_folders" -> "正在快速定位网盘目录"
        "verifying_account_and_folders" -> "正在核对账号额度与目录映射"
        "requesting_selected_gpu" -> "正在向 Google Colab 申请目标显卡"
        "uploading_worker" -> "正在把小助手送到云端机器上"
        "checking_drive_broker", "drive_broker_reachable" -> "正在打通云端网盘加密令牌通道"
        "booting", "worker_started" -> "云端小助手已就位"
        "checking_gpu_and_tools" -> "核验显卡型号并并行准备工具链"
        "mounting_drive" -> "正在高速并行挂载 Google Drive 目录"
        "installing_comfy", "restoring_comfyui" -> "正在恢复 ComfyUI 主程序与依赖"
        "caching_required_models" -> "正在把核心模型预热到云端高速固态硬盘"
        "starting_comfy", "starting_and_verifying_comfyui" -> "正在启动 ComfyUI 并自检节点与模型"
        "checking_authenticated_tunnel", "waiting_public_tunnel" -> "小云朵正在为 ComfyUI 铺好安全通道，马上就好啦～"
        "ready" -> "ComfyUI 工作台已就绪，开始创作吧"
        "stop_requested" -> "已收到停机请求，正在温柔收尾"
        "stop_requested_during_allocation" -> "申请阶段收到停机请求，正在等待释放"
        "draining_drive_writes" -> "正在停止服务并等待网盘缓存安全写回"
        "drive_flush_confirmed" -> "网盘缓存已全部安全写回"
        "drive_flush_unconfirmed" -> "达到等待上限，已先释放避免计费"
        "release_confirmed" -> "Colab 已确认释放该实例"
        "release_unconfirmed" -> "Colab 正在确认释放，控制端持续跟进中"
        "colab_assignment_ended" -> "云端算力会话已结束"
        "preflight_failed" -> "网盘目录校验没通过呢，点开日志看看哪一项需要调整哦"
        "compute_units_required" -> "算力小钱包暂时空啦，需要付费计算单元大于 0 才能开机哦"
        "startup_timeout" -> "云端准备时间稍长，已贴心自动回收释放啦"
        "worker_failed" -> "云端环境准备遇到了一点小波折"
        "worker_health_lost" -> "云端工作台刚才走神失联啦，已自动收尾释放"
        "controller_restarted" -> "控制服务重启，正在安全回收旧实例"
        "controller_shutdown" -> "控制服务关闭，正在安全回收旧实例"
        else -> detail
    }

    fun eventTitleZh(event: String?): String = when (event) {
        null, "" -> "系统动态"
        "session_queued" -> "已收到开机任务"
        "session_allocating" -> "申请云端显卡"
        "session_booting" -> "云端环境部署"
        "session_running" -> "工作台运行就绪"
        "session_stopping" -> "正在安全停机"
        "session_release_pending" -> "等待释放确认"
        "session_stopped" -> "实例已安全释放"
        "session_failed" -> "这次启动没能完成"
        "download_queued" -> "已加入模型下载队列"
        "download_succeeded" -> "模型已成功写入网盘"
        "download_failed" -> "模型下载没能完成"
        "feedback" -> "已记录一条问题反馈"
        "monitor_internal_error" -> "后台巡检遇到短暂波动"
        else -> event
    }

    fun isSoftTunnelWait(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val lower = text.lowercase(Locale.US)
        return "public comfyui tunnel" in lower ||
            "checking_authenticated_tunnel" in lower ||
            "waiting_public_tunnel" in lower
    }

    fun friendlyErrorZh(code: String?, rawMessage: String? = null): String {
        val raw = rawMessage?.trim().orEmpty()
        if (isSoftTunnelWait(raw) || code == "checking_authenticated_tunnel" || code == "waiting_public_tunnel") {
            return "小云朵正在为 ComfyUI 铺好安全通道，马上就好啦～"
        }
        val byCode = when (code?.trim()?.lowercase(Locale.US)) {
            "unauthorized" -> "配对令牌好像过期或不太对劲呢，去「连接与日志」重新贴一下就好啦～"
            "google_auth_required" -> "还没完成 Google Drive 和 Colab 双步授权哦，先去设置页点一下授权吧～"
            "mappings_incomplete" -> "网盘目录映射还差一点点呢，请先配好可写的 logs 目录（配了 bundle 时也要填上两个 SHA-256 哦）～"
            "preflight_required" -> "刚才的预检编号已经过期或变动啦，可以重新预检一次，或者直接跳过预检一键开机哦～"
            "preflight_failed" -> "网盘目录或权限好像有点变化呢，去「网盘映射」看一眼再试就好啦～"
            "session_active" -> "现在还有一台云端显卡在工作或收尾中哦，等它完全释放后再开新卡更省心～"
            "compute_units_required" -> "算力小钱包暂时空啦，需要 Google Colab 付费计算单元大于 0 才能开启 ComfyUI 哦～"
            "colab_capacity" -> "Google Colab 这会儿该型号显卡有点抢手呢，暂时没分到名额，可以稍等一下或换款显卡试试～"
            "colab_allocation_http" -> "Google Colab 刚才回应有点小脾气，没能分到显卡，过一会儿再试试吧～"
            "colab_allocation_timeout" -> "等 Google Colab 分配显卡稍微超时啦，控制端会自动核对不会漏释放哦～"
            "colab_allocation_connection" -> "连接 Google Colab 的小网线刚才晃了一下，检查网络后再试试吧～"
            "colab_usage_unavailable" -> "暂时没查到 Colab 余额，为安全起见还没开机哦，稍后再试一次吧～"
            "colab_release_unconfirmed" -> "Colab 还在确认释放显卡，控制端会自动继续跟进，别担心～"
            "colab_upload_failed" -> "向云端机器发送启动文件时卡顿了一下，已安排回收，重新点开机就好～"
            "colab_proxy" -> "云端通道地址看起来不太对劲，为安全起见已停止连接哦～"
            "worker_bootstrap_failed" -> "云端小助手刚准备启动时摔了一跤，已帮你回收显卡，可以重新开机试试～"
            "worker_not_running" -> "ComfyUI 工作台还没准备好呢，等实例进入运行状态再来哦～"
            "worker_busy" -> "云端小助手这会儿正忙着处理上一个任务呢，等它忙完再试吧～"
            "worker_unavailable" -> "云端小助手暂时没回应，过几秒刷新一下状态看看哦～"
            "worker_failed" -> "云端环境准备时遇到了点小状况，已帮你自动释放避免扣费，点开日志可以看英文详情～"
            "worker_health_lost" -> "云端工作台刚才不小心失联啦，已贴心收尾释放，点开日志可以看英文详情哦～"
            "startup_timeout" -> "这次云端部署花的时间比平时久了点，已自动回收释放不会多扣费，随时可以重试～"
            "drive_missing" -> "在 Google Drive 里没找到这个目录哦，确认一下文件夹还在不在吧～"
            "drive_denied" -> "Google Drive 暂时没有放行权限呢，检查一下授权账号和文件夹权限吧～"
            "drive_unavailable" -> "Google Drive 刚才有点忙没回话，稍等几秒再试试就好～"
            "drive_not_folder" -> "选中的这一项好像不是可读文件夹呢，换个目录试试看吧～"
            "drive_read_only" -> "这个网盘目录目前是只读的，没法写入文件哦，请换成可写目录～"
            "drive_ambiguous" -> "网盘里找到好几个同名目录啦，直接点选具体文件夹 ID 就不会认错啦～"
            "drive_missing_child" -> "映射路径里的子目录或必需文件还没找到呢，去网盘确认一下吧～"
            "drive_not_binary" -> "目标项看起来是快捷方式或在线文档，需要普通的模型或压缩包文件哦～"
            "drive_download_denied" -> "这个文件在网盘里被禁止下载啦，检查一下权限设置哦～"
            "bundle_digest" -> "ComfyUI 交付包的 SHA-256 校验值对不上呢，确认一下有没有更新文件吧～"
            "download_mapping_required" -> "这个模型分类还没绑定可写的网盘目录哦，先去「网盘映射」设置一下吧～"
            "invalid_source" -> "下载地址或来源参数有点小问题呢，核对一下再提交吧～"
            "validation_error" -> "填写的内容格式好像有点小偏差，检查一下输入项再试哦～"
            "archive_folder_missing" -> "还没配置 logs 日志归档目录呢，先去「网盘映射」选一个可写目录吧～"
            "body_too_large" -> "发送的内容稍微有点太长啦，精简一下再试哦～"
            "invalid_secret" -> "密钥里不能有空格或特殊不可见字符哦，重新粘贴一下吧～"
            "invalid_folder" -> "文件夹 ID 格式不太对呢，重新从网盘浏览器里选一下就好～"
            "oauth_invalid_state" -> "这次授权链接已经过期或失效啦，重新点一下发起授权吧～"
            "archive_missing" -> "没找到这条归档记录呢，稍后再刷新看看吧～"
            "colab_bootstrap_or_allocate_failed" -> "开机引导中途遇到一点小波动，已自动核对并释放显卡，可以放心重试哦～"
            "internal_error" -> "控制端刚才打了个小盹，没能完成这次操作，再点一次试试吧～"
            else -> null
        }
        if (byCode != null) return byCode
        if (raw.isEmpty()) return "哎呀，刚才遇到了一点小状况，稍后再试试吧～"

        val lower = raw.lowercase(Locale.US)
        if ("already exists" in lower) return "网盘里已经有同名文件啦，换个名字就不会覆盖旧文件哦～"
        if ("sha-256" in lower || "hash mismatch" in lower) return "文件校验码（SHA-256）没对上呢，为保证文件完整已取消，点开日志看英文详情哦～"
        if ("not enough instance disk" in lower) return "云端机器硬盘剩余空间有点紧张啦，装不下全部必选模型呢～"
        if ("required model is not visible" in lower) return "挂载后没看到必选模型文件呢，去网盘确认一下文件名和路径吧～"
        if ("unexpected hardware" in lower) return "Colab 分到的显卡型号和选的不太一致，为避免浪费已自动取消啦～"
        if ("before the workbench was ready" in lower) return "云端机器在部署完成前提前下线啦，已确认释放不会计费，重新开机试试吧～"
        if ("comfyui exited during startup" in lower) return "ComfyUI 启动时遇到了一点依赖或节点小问题，点开日志可以查看具体英文模块名哦～"
        if ("comfyui did not become ready" in lower || "startup deadline" in lower) return "ComfyUI 启动耗时有点长，已自动安全回收显卡，随时可以再试试哦～"
        if ("drive mount failed" in lower) return "Google Drive 网盘挂载没能成功呢，点开日志看看英文原因再试吧～"
        if ("token broker" in lower || "drive token" in lower) return "云端获取网盘授权令牌时有点卡顿，稍后再试一次吧～"
        if ("cloudflare" in lower || "tunnel" in lower) return "公网安全隧道暂时没建好呢，过一小会儿重新开机试试吧～"
        if ("health checks stopped" in lower || "runtime process exited" in lower) return "云端运行进程刚才意外中断啦，已帮你收尾释放，点开日志可以看英文详情～"
        if ("compute units" in lower || "balance" in lower) return "算力额度不足或暂时查不到余额呢，确认 Colab 付费计算单元后再试吧～"
        if ("did not confirm release" in lower || "not confirmed release" in lower) return "Colab 还在确认释放显卡，控制端会继续自动重试，请稍候一下哦～"
        if ("timeout" in lower || "timed out" in lower || "canceled" in lower) return "网络请求稍微超时了一点点（为安全不会自动重试），先刷新一下状态看看哦～"
        if ("connection" in lower || "refused" in lower || "unreachable" in lower || "unknownhost" in lower || "failed to connect" in lower) {
            return "暂时连不上控制端啦，已经帮你留好上次的状态，检查 Tailscale 或网络后点重连就好～"
        }
        if ("transfer did not complete" in lower || "download" in lower) return "模型下载中途被打断了呢，点开日志可以查看英文详情，稍后再试一次吧～"

        val cjkCount = raw.count { it in '\u4E00'..'\u9FFF' }
        if (cjkCount >= 2) return raw
        return "哎呀，刚才遇到了一点小状况～ 可以去「连接与日志」点开对应记录查看完整英文详情哦"
    }

    fun categoryLabel(kind: String): String = when (kind) {
        "logs" -> "日志归档 (logs · 必填可写)"
        "bundle" -> "ComfyUI 交付包 (bundle)"
        "workflows" -> "工作流 (workflows · 可写)"
        "input" -> "输入素材 (input · 可写)"
        "output" -> "成品输出 (output · 可写)"
        "diffusion_models" -> "扩散主模型 (diffusion_models)"
        "loras" -> "LoRA 模型 (loras)"
        "text_encoders" -> "文本编码器 (text_encoders)"
        "vae" -> "VAE 解码器 (vae)"
        "upscale_models" -> "放大模型 (upscale_models)"
        "ultralytics" -> "Ultralytics 检测器 (ultralytics)"
        "ultralytics_bbox" -> "BBox 检测器 (ultralytics_bbox)"
        "controlnet" -> "ControlNet (controlnet)"
        "checkpoints" -> "Checkpoints (checkpoints)"
        else -> kind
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
        return if (m >= 60) {
            val h = m / 60
            val rm = m % 60
            "${h}h ${rm}m"
        } else if (m > 0) {
            "${m}m ${s}s"
        } else {
            "${s}s"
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
    if (!has(key) || isNull(key)) null else optDouble(key).takeIf { !it.isNaN() }

private fun JSONObject.optNullableInt(key: String): Int? =
    if (!has(key) || isNull(key)) null else optInt(key)

private fun JSONObject.optNullableLong(key: String): Long? =
    if (!has(key) || isNull(key)) null else optLong(key)
