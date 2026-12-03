package app.xicolab.studio.data

import app.xicolab.studio.model.ArchiveReceipt
import app.xicolab.studio.model.Capabilities
import app.xicolab.studio.model.ControlEventItem
import app.xicolab.studio.model.ControlSnapshot
import app.xicolab.studio.model.DownloadSource
import app.xicolab.studio.model.DriveFolderPage
import app.xicolab.studio.model.GoogleAccounts
import app.xicolab.studio.model.GoogleLoginFlowState
import app.xicolab.studio.model.InstalledPlugin
import app.xicolab.studio.model.MappingsConfig
import app.xicolab.studio.model.PluginDeployJob
import app.xicolab.studio.model.PluginInspectResult
import app.xicolab.studio.model.PreflightResult
import app.xicolab.studio.model.SecretsStatus
import app.xicolab.studio.model.SessionState
import app.xicolab.studio.model.UsageMetrics
import app.xicolab.studio.model.WorkbenchSessionInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import xi.xicolab.XIcolabClient
import java.io.IOException
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ControlApiException(
    val status: Int,
    val code: String,
    override val message: String
) : IOException(message) {
    val isUnauthorizedPairing: Boolean get() = status == 401 && code == "unauthorized"
    val isGoogleAuthRequired: Boolean get() = status == 401 && code != "unauthorized"
    val isConflict: Boolean get() = status == 409
    val isValidationError: Boolean get() = status == 422
    val isServiceUnavailable: Boolean get() = status == 502 || status == 503
}

class ControlRepository(
    private val executor: ExecutorService = Executors.newFixedThreadPool(4)
) {
    @Volatile
    private var client: XIcolabClient? = null

    fun configure(serverUri: URI, pairingToken: String) {
        client = XIcolabClient(serverUri, pairingToken, executor)
    }

    fun clearConfiguration() {
        client = null
    }

    val isConfigured: Boolean get() = client != null

    private fun requireClient(): XIcolabClient =
        client ?: throw ControlApiException(0, "not_configured", "Controller not configured.")

    private suspend fun <T> awaitFuture(block: (XIcolabClient) -> CompletableFuture<T>): T {
        val c = requireClient()
        val future = block(c)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                future.cancel(true)
            }
            future.whenComplete { value, err ->
                if (!cont.isActive) return@whenComplete
                if (err == null) {
                    cont.resume(value)
                } else {
                    val cause = if (err is CompletionException && err.cause != null) err.cause!! else err
                    val mapped: Throwable = when (cause) {
                        is XIcolabClient.ResponseError -> ControlApiException(
                            cause.status,
                            cause.code,
                            cause.message ?: "Request failed (${cause.status})"
                        )
                        is IOException -> cause
                        else -> IOException(cause.message ?: "Unable to connect to controller", cause)
                    }
                    cont.resumeWithException(mapped)
                }
            }
        }
    }

    suspend fun pingLatencyMs(): Long = awaitFuture { it.latencyMillis() }
    suspend fun fetchCapabilities(): Capabilities = Capabilities.fromJson(awaitFuture { it.capabilities() })
    suspend fun fetchState(): ControlSnapshot = ControlSnapshot.fromJson(awaitFuture { it.state() })
    suspend fun fetchUsage(): UsageMetrics = UsageMetrics.fromJson(awaitFuture { it.usage() })

    suspend fun fetchEvents(limit: Int = 70): List<ControlEventItem> {
        val safeLimit = limit.coerceIn(1, 250)
        val obj = awaitFuture { it.events(safeLimit) }
        val arr = obj.optJSONArray("items") ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(ControlEventItem.fromJson(it)) }
            }
        }
    }

    suspend fun beginGoogleLogin(): GoogleLoginFlowState {
        val obj = awaitFuture { it.beginLogin() }
        return GoogleLoginFlowState(
            id = obj.optString("id"),
            step = obj.optString("step", "drive"),
            driveUrl = obj.optString("url").takeIf { it.isNotEmpty() },
            colabUrl = null,
            expiresInSeconds = obj.optInt("expires_in", 900)
        )
    }

    suspend fun pollGoogleLogin(loginId: String, previousDriveUrl: String?): GoogleLoginFlowState {
        val obj = awaitFuture { it.loginProgress(loginId) }
        val step = obj.optString("step", "drive")
        return GoogleLoginFlowState(
            id = loginId,
            step = step,
            driveUrl = previousDriveUrl,
            colabUrl = if (step == "colab") obj.optString("url").takeIf { it.isNotEmpty() } else null
        )
    }

    suspend fun submitDriveCallback(loginId: String, callbackUrl: String, previousDriveUrl: String?): GoogleLoginFlowState {
        val obj = awaitFuture { it.submitDriveCallback(loginId, callbackUrl.trim()) }
        val step = obj.optString("step", "colab")
        return GoogleLoginFlowState(
            id = loginId,
            step = step,
            driveUrl = previousDriveUrl,
            colabUrl = if (step == "colab") obj.optString("url").takeIf { it.isNotEmpty() } else null
        )
    }

    suspend fun completeGoogleLogin(loginId: String, oneTimeCode: String): GoogleAccounts =
        GoogleAccounts.fromJson(awaitFuture { it.completeLogin(loginId, oneTimeCode.trim()) })

    suspend fun updateSecrets(
        civitaiKey: String? = null,
        clearCivitai: Boolean = false,
        huggingfaceToken: String? = null,
        clearHuggingface: Boolean = false
    ): SecretsStatus {
        val payload = JSONObject()
        when {
            clearCivitai -> payload.put("civitai_key", JSONObject.NULL)
            !civitaiKey.isNullOrEmpty() -> payload.put("civitai_key", civitaiKey)
        }
        when {
            clearHuggingface -> payload.put("huggingface_token", JSONObject.NULL)
            !huggingfaceToken.isNullOrEmpty() -> payload.put("huggingface_token", huggingfaceToken)
        }
        return SecretsStatus.fromJson(awaitFuture { it.saveSecrets(payload) })
    }

    suspend fun listDriveFolders(parent: String = "root", page: String? = null): DriveFolderPage =
        DriveFolderPage.fromJson(awaitFuture { it.driveFolders(parent, page) })

    suspend fun fetchMappings(): MappingsConfig = MappingsConfig.fromJson(awaitFuture { it.mappings() })
    suspend fun saveMappings(config: MappingsConfig): MappingsConfig =
        MappingsConfig.fromJson(awaitFuture { it.saveMappings(config.toJson()) })
    suspend fun runPreflight(): PreflightResult = PreflightResult.fromJson(awaitFuture { it.preflight() })

    suspend fun startSession(
        gpu: String,
        highMemory: Boolean,
        idleMinutes: Int,
        maxRuntimeMinutes: Int,
        preflightId: String? = null
    ): SessionState {
        val payload = JSONObject().apply {
            put("gpu", gpu)
            put("high_memory", highMemory)
            put("idle_minutes", idleMinutes.coerceIn(5, 120))
            put("max_runtime_minutes", maxRuntimeMinutes.coerceIn(20, 720))
            if (!preflightId.isNullOrBlank()) put("preflight_id", preflightId)
        }
        return SessionState.fromJson(awaitFuture { it.start(payload) })
    }

    suspend fun updateIdleMinutes(minutes: Int, sessionId: String? = null): SessionState =
        SessionState.fromJson(awaitFuture { it.setIdle(minutes.coerceIn(5, 120), sessionId) })

    suspend fun stopSession(sessionId: String? = null): SessionState =
        SessionState.fromJson(awaitFuture { it.stop(sessionId) })

    suspend fun dismissSession(sessionId: String) {
        awaitFuture { it.dismissSession(sessionId) }
    }

    suspend fun fetchWorkbench(sessionId: String? = null): WorkbenchSessionInfo {
        val wb = awaitFuture { it.workbench(sessionId) }
        return WorkbenchSessionInfo(url = wb.url, username = wb.username, password = wb.password)
    }

    suspend fun submitSmartDownload(
        urlInput: String,
        targetCategory: String,
        sessionId: String? = null,
        filename: String? = null,
        fileFormat: String? = null,
        sha256: String? = null,
        fileId: Long? = null
    ): String {
        val payload = JSONObject().apply {
            put("source", "auto")
            put("target", targetCategory.trim())
            put("url", urlInput.trim())
            filename?.trim()?.takeIf { it.isNotEmpty() }?.let { put("filename", it) }
            fileFormat?.let { put("file_format", it) }
            sha256?.trim()?.takeIf { it.isNotEmpty() }?.let { put("sha256", it.lowercase()) }
            fileId?.let { put("file_id", it) }
        }
        val res = awaitFuture { it.download(payload, sessionId) }
        return res.optString("id")
    }

    suspend fun submitDownload(
        source: DownloadSource,
        targetCategory: String,
        sessionId: String? = null,
        filename: String? = null,
        fileFormat: String? = null,
        sha256: String? = null,
        directUrl: String? = null,
        repoId: String? = null,
        repoFile: String? = null,
        revision: String? = null,
        versionId: Long? = null,
        fileId: Long? = null
    ): String {
        val payload = JSONObject().apply {
            put("source", source.wire)
            put("target", targetCategory.trim())
            filename?.trim()?.takeIf { it.isNotEmpty() }?.let { put("filename", it) }
            fileFormat?.let { put("file_format", it) }
            sha256?.trim()?.takeIf { it.isNotEmpty() }?.let { put("sha256", it.lowercase()) }
            when (source) {
                DownloadSource.AUTO, DownloadSource.DIRECT -> put("url", directUrl?.trim().orEmpty())
                DownloadSource.HUGGINGFACE -> {
                    put("repo_id", repoId?.trim().orEmpty())
                    put("repo_file", repoFile?.trim().orEmpty())
                    revision?.trim()?.takeIf { it.isNotEmpty() }?.let { put("revision", it) }
                }
                DownloadSource.CIVITAI -> {
                    versionId?.let { put("version_id", it) }
                    fileId?.let { put("file_id", it) }
                }
            }
        }
        val res = awaitFuture { it.download(payload, sessionId) }
        return res.optString("id")
    }

    suspend fun submitFeedback(text: String, category: String): ArchiveReceipt {
        val payload = JSONObject().apply {
            put("text", text.trim())
            put("category", category.trim().ifEmpty { "general" })
        }
        val res = awaitFuture { it.feedback(payload) }
        return ArchiveReceipt(
            id = res.optString("id"),
            state = res.optString("state", "queued_for_drive"),
            savedAt = null,
            category = category.trim().ifEmpty { "general" },
            preview = text.trim().take(60)
        )
    }

    suspend fun fetchArchiveStatus(archiveId: String, category: String = "general", preview: String = ""): ArchiveReceipt {
        val res = awaitFuture { it.archive(archiveId) }
        return ArchiveReceipt(
            id = res.optString("id", archiveId),
            state = res.optString("state", "queued_for_drive"),
            savedAt = if (res.isNull("saved_at")) null else res.optString("saved_at").takeIf { it.isNotEmpty() },
            category = category,
            preview = preview
        )
    }

    suspend fun listPlugins(): List<InstalledPlugin> {
        val res = awaitFuture { it.plugins() }
        val arr = res.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(InstalledPlugin.fromJson(it)) }
            }
        }
    }

    suspend fun inspectPlugin(url: String): PluginInspectResult =
        PluginInspectResult.fromJson(awaitFuture { it.inspectPlugin(url.trim()) })

    suspend fun installPlugin(
        url: String,
        enabled: Boolean = true,
        autoCreateFolders: Boolean = true,
        rootFolderId: String? = null,
        syncWorkflows: Boolean = true
    ): InstalledPlugin {
        val payload = JSONObject().apply {
            put("url", url.trim())
            put("enabled", enabled)
            put("auto_create_folders", autoCreateFolders)
            if (!rootFolderId.isNullOrBlank()) put("root_folder_id", rootFolderId.trim())
            put("sync_workflows", syncWorkflows)
        }
        val res = awaitFuture { it.installPlugin(payload) }
        return InstalledPlugin.fromJson(res.optJSONObject("plugin") ?: res)
    }

    suspend fun togglePlugin(pluginId: String, enabled: Boolean): InstalledPlugin {
        val res = awaitFuture { it.togglePlugin(pluginId, enabled) }
        return InstalledPlugin.fromJson(res.optJSONObject("plugin") ?: res)
    }

    suspend fun updatePlugin(pluginId: String): InstalledPlugin {
        val res = awaitFuture { it.updatePlugin(pluginId) }
        return InstalledPlugin.fromJson(res.optJSONObject("plugin") ?: res)
    }

    suspend fun uninstallPlugin(pluginId: String, deleteWorkflows: Boolean = false) {
        awaitFuture { it.uninstallPlugin(pluginId, deleteWorkflows) }
    }

    suspend fun deployPlugin(
        pluginId: String,
        modelIds: List<String>? = null,
        autoCreateFolders: Boolean = true,
        rootFolderId: String? = null,
        autoLaunchCpu: Boolean = true,
        autoReleaseCpu: Boolean = true
    ): PluginDeployJob {
        val payload = JSONObject().apply {
            if (modelIds != null) put("model_ids", JSONArray(modelIds))
            put("sync_workflows", true)
            put("auto_create_folders", autoCreateFolders)
            if (!rootFolderId.isNullOrBlank()) put("root_folder_id", rootFolderId.trim())
            put("auto_launch_cpu", autoLaunchCpu)
            put("auto_release_cpu", autoReleaseCpu)
        }
        return PluginDeployJob.fromJson(awaitFuture { it.deployPlugin(pluginId, payload) })
    }

    suspend fun cancelPluginJob(jobId: String): PluginDeployJob =
        PluginDeployJob.fromJson(awaitFuture { it.cancelPluginJob(jobId) })

    fun shutdown() {
        executor.shutdownNow()
    }
}
