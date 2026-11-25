package app.easycolab.studio.data

import app.easycolab.studio.model.ArchiveReceipt
import app.easycolab.studio.model.Capabilities
import app.easycolab.studio.model.ControlEventItem
import app.easycolab.studio.model.ControlSnapshot
import app.easycolab.studio.model.DownloadSource
import app.easycolab.studio.model.DriveFolderPage
import app.easycolab.studio.model.GoogleAccounts
import app.easycolab.studio.model.GoogleLoginFlowState
import app.easycolab.studio.model.MappingsConfig
import app.easycolab.studio.model.PreflightResult
import app.easycolab.studio.model.SecretsStatus
import app.easycolab.studio.model.SessionState
import app.easycolab.studio.model.UsageMetrics
import app.easycolab.studio.model.WorkbenchSessionInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import xi.easycolab.EasyColabClient
import java.io.IOException
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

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

/**
 * Coroutine-friendly repository backed directly by xi.easycolab.EasyColabClient.
 * Never retries start, download, or feedback mutations automatically.
 */
class ControlRepository(
    private val executor: ExecutorService = Executors.newFixedThreadPool(4)
) {
    @Volatile
    private var client: EasyColabClient? = null

    fun configure(serverUri: URI, pairingToken: String) {
        client = EasyColabClient(serverUri, pairingToken, executor)
    }

    fun clearConfiguration() {
        client = null
    }

    val isConfigured: Boolean get() = client != null

    private fun requireClient(): EasyColabClient =
        client ?: throw ControlApiException(0, "not_configured", "请先填写控制端地址与配对令牌")

    private suspend fun <T> awaitFuture(block: (EasyColabClient) -> CompletableFuture<T>): T =
        withContext(Dispatchers.IO) {
            val c = requireClient()
            try {
                block(c).join()
            } catch (ex: CompletionException) {
                val cause = ex.cause ?: ex
                if (cause is EasyColabClient.ResponseError) {
                    throw ControlApiException(cause.status, cause.code, cause.message ?: "请求失败 (${cause.status})")
                }
                throw IOException(cause.message ?: "无法连接到控制端服务", cause)
            }
        }

    suspend fun pingLatencyMs(): Long = awaitFuture { it.latencyMillis() }

    suspend fun fetchCapabilities(): Capabilities =
        Capabilities.fromJson(awaitFuture { it.capabilities() })

    suspend fun fetchState(): ControlSnapshot =
        ControlSnapshot.fromJson(awaitFuture { it.state() })

    suspend fun fetchUsage(): UsageMetrics =
        UsageMetrics.fromJson(awaitFuture { it.usage() })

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

    suspend fun completeGoogleLogin(loginId: String, oneTimeCode: String): GoogleAccounts =
        GoogleAccounts.fromJson(awaitFuture { it.completeLogin(loginId, oneTimeCode.trim()) })

    /**
     * Pass only fields the user wants to update:
     * - non-null non-empty String -> set secret
     * - empty String / explicit clear flag -> send JSONObject.NULL to delete
     * - omitted -> unchanged
     */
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

    suspend fun fetchMappings(): MappingsConfig =
        MappingsConfig.fromJson(awaitFuture { it.mappings() })

    suspend fun saveMappings(config: MappingsConfig): MappingsConfig =
        MappingsConfig.fromJson(awaitFuture { it.saveMappings(config.toJson()) })

    suspend fun runPreflight(): PreflightResult =
        PreflightResult.fromJson(awaitFuture { it.preflight() })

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
            if (!preflightId.isNullOrBlank()) {
                put("preflight_id", preflightId)
            }
        }
        return SessionState.fromJson(awaitFuture { it.start(payload) })
    }

    suspend fun updateIdleMinutes(minutes: Int): SessionState =
        SessionState.fromJson(awaitFuture { it.setIdle(minutes.coerceIn(5, 120)) })

    suspend fun stopSession(): SessionState =
        SessionState.fromJson(awaitFuture { it.stop() })

    suspend fun fetchWorkbench(): WorkbenchSessionInfo {
        val wb = awaitFuture { it.workbench() }
        return WorkbenchSessionInfo(url = wb.url, username = wb.username, password = wb.password)
    }

    suspend fun submitDownload(
        source: DownloadSource,
        targetCategory: String,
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
                DownloadSource.DIRECT -> put("url", directUrl?.trim().orEmpty())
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
        val res = awaitFuture { it.download(payload) }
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

    fun shutdown() {
        executor.shutdownNow()
    }
}
