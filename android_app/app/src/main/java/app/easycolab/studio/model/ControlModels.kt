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
    val downloadFilenameDefaults: Boolean = false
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
            downloadFilenameDefaults = obj.optBoolean("download_filename_defaults", false)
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
    val taskSummary: String?
) {
    companion object {
        fun fromJson(obj: JSONObject): ControlEventItem {
            val taskObj = obj.optJSONObject("task")
            val taskSummary = taskObj?.let { t ->
                val state = t.optString("state", "")
                val err = t.optNullableString("error")
                val sha = t.optNullableString("sha256")?.take(12)
                buildString {
                    append("下载状态: ").append(state)
                    if (!sha.isNullOrBlank()) append(" · SHA256: ").append(sha).append("…")
                    if (!err.isNullOrBlank()) append(" · ").append(err)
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
                taskSummary = taskSummary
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
        "preflight_recheck" -> "开机前复核网盘权限与账户额度"
        "requesting_selected_gpu" -> "正在向 Google Colab 申请目标显卡"
        "uploading_worker" -> "正在引导云端 Worker 环境"
        "booting", "worker_started" -> "云端 Worker 已启动"
        "checking_gpu_and_tools" -> "核验显卡型号并准备工具链"
        "mounting_drive" -> "正在通过 FUSE 挂载 Google Drive 目录"
        "installing_comfy" -> "恢复 ComfyUI 主程序与依赖"
        "starting_comfy" -> "启动 ComfyUI 与加密入口隧道"
        "ready" -> "ComfyUI 工作台已就绪"
        "stop_requested" -> "已收到停机请求"
        "stop_requested_during_allocation" -> "申请阶段收到停机请求，等待释放"
        "draining_drive_writes" -> "正在停止服务并等待网盘缓存写回"
        "drive_flush_confirmed" -> "已确认网盘缓存全部写回"
        "drive_flush_unconfirmed" -> "达到等待上限，写回未完全确认"
        "release_confirmed" -> "Colab 已确认释放该实例"
        "release_unconfirmed" -> "Colab 尚未确认释放，控制端持续重试中"
        "colab_assignment_ended" -> "Colab 云端分配已结束"
        "preflight_failed" -> "开机前网盘复核未通过"
        "compute_units_required" -> "计算单元余额不足（需要付费余额 > 0）"
        "startup_timeout" -> "启动超时，已转入自动回收"
        "worker_failed" -> "云端 Worker 执行失败"
        "worker_health_lost" -> "ComfyUI 或网盘挂载健康检查失联"
        "controller_restarted" -> "控制服务重启，正在回收旧实例"
        "controller_shutdown" -> "控制服务关闭，正在回收旧实例"
        else -> detail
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
