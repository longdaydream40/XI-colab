package app.easycolab.studio.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.easycolab.studio.data.ControlApiException
import app.easycolab.studio.data.ControlRepository
import app.easycolab.studio.model.ArchiveReceipt
import app.easycolab.studio.model.Capabilities
import app.easycolab.studio.model.ControlEventItem
import app.easycolab.studio.model.ControlSnapshot
import app.easycolab.studio.model.DownloadSource
import app.easycolab.studio.model.DriveFolderItem
import app.easycolab.studio.model.FolderBinding
import app.easycolab.studio.model.GoogleLoginFlowState
import app.easycolab.studio.model.HumanLabels
import app.easycolab.studio.model.MappingsConfig
import app.easycolab.studio.model.PreflightResult
import app.easycolab.studio.model.RequestValidators
import app.easycolab.studio.model.SessionPhase
import app.easycolab.studio.model.WorkbenchSessionInfo
import app.easycolab.studio.security.AppThemeMode
import app.easycolab.studio.security.SecureTokenStore
import app.easycolab.studio.security.ServerConfigValidator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class AppDestination(val titleZh: String, val shortZh: String) {
    DASHBOARD("算力总览", "总览"),
    WORKBENCH("ComfyUI 画布", "画布"),
    MAPPINGS("网盘映射", "映射"),
    DOWNLOADS("模型下载", "下载"),
    SETTINGS("连接与日志", "设置")
}

data class DriveBreadcrumb(
    val id: String,
    val name: String
)

data class ComfyUiState(
    val themeMode: AppThemeMode = AppThemeMode.OBSIDIAN_LUXE,
    val destination: AppDestination = AppDestination.DASHBOARD,
    // Connection & credentials
    val serverUrlInput: String = ServerConfigValidator.DEFAULT_SERVER_URL,
    val hasSavedToken: Boolean = false,
    val isConnected: Boolean = false,
    val isDisconnected: Boolean = false,
    val connectionError: String? = null,
    val controlRttMs: Long? = null,
    val isPinging: Boolean = false,
    // Backend snapshot (preserved when disconnected)
    val capabilities: Capabilities = Capabilities(),
    val snapshot: ControlSnapshot = ControlSnapshot(),
    val lastSyncedEpochSec: Long? = null,
    // Launch form state
    val selectedGpu: String = "L4",
    val highMemory: Boolean = false,
    val idleMinutes: Int = 30,
    val maxRuntimeMinutes: Int = 240,
    val preflight: PreflightResult? = null,
    val nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    val isPreflighting: Boolean = false,
    val isStartingSession: Boolean = false,
    val isStoppingSession: Boolean = false,
    val isUpdatingIdle: Boolean = false,
    // Workbench
    val workbench: WorkbenchSessionInfo? = null,
    val isLoadingWorkbench: Boolean = false,
    val workbenchError: String? = null,
    val workbenchFullscreen: Boolean = false,
    // Mappings draft
    val mappingsDraft: MappingsConfig = MappingsConfig(),
    val mappingsDirty: Boolean = false,
    val isSavingMappings: Boolean = false,
    // Google Drive browser
    val driveStack: List<DriveBreadcrumb> = listOf(DriveBreadcrumb("root", "我的云端硬盘")),
    val driveItems: List<DriveFolderItem> = emptyList(),
    val driveNextPage: String? = null,
    val isLoadingDrive: Boolean = false,
    val driveError: String? = null,
    val driveTargetCategory: String? = null,
    // Google 2-step OAuth
    val loginFlow: GoogleLoginFlowState? = null,
    val isStartingLogin: Boolean = false,
    val isCompletingLogin: Boolean = false,
    val loginError: String? = null,
    // Secrets
    val isSavingSecrets: Boolean = false,
    // Downloads
    val isSubmittingDownload: Boolean = false,
    val downloadError: String? = null,
    // Events & Feedback
    val events: List<ControlEventItem> = emptyList(),
    val logsClearedBefore: String? = null,
    val eventsLimit: Int = 70,
    val isLoadingEvents: Boolean = false,
    val isSubmittingFeedback: Boolean = false,
    val archiveReceipts: List<ArchiveReceipt> = emptyList(),
    // Usage refresh
    val isRefreshingUsage: Boolean = false,
    // Transient toast banner
    val toastMessage: String? = null,
    val toastIsError: Boolean = false
) {
    val activePreflightId: String?
        get() = preflight?.takeIf { it.isValidAt(nowEpochSec.toDouble()) }?.id

    val visibleEvents: List<ControlEventItem>
        get() {
            val cutoff = logsClearedBefore ?: return events
            return events.filter { it.at > cutoff }
        }

    val preflightRemainingSec: Long
        get() = preflight?.remainingSeconds(nowEpochSec.toDouble()) ?: 0L

    /** Writable model categories that are mapped in current session or preflight. */
    val writableMappedModelCategories: List<String>
        get() {
            val modelSet = capabilities.modelCategories.toSet()
            val fromPreflight = preflight?.folders
                ?.filter { (k, v) -> k in modelSet && v.writable }
                ?.keys
                ?.sorted()
                .orEmpty()
            if (fromPreflight.isNotEmpty()) return fromPreflight
            val fromMounts = snapshot.session.mounts.filter { it in modelSet }.sorted()
            if (fromMounts.isNotEmpty()) return fromMounts
            return snapshot.mappings.folders.keys.filter { it in modelSet }.sorted()
        }
}

class ComfyViewModel(application: Application) : AndroidViewModel(application) {
    private val tokenStore = SecureTokenStore(application)
    private val repository = ControlRepository()

    private val _ui = MutableStateFlow(ComfyUiState())
    val ui: StateFlow<ComfyUiState> = _ui.asStateFlow()

    private var pollingJob: Job? = null
    private var clockJob: Job? = null
    private var loginPollJob: Job? = null
    private var archivePollJob: Job? = null
    private var toastJob: Job? = null

    init {
        val savedTheme = tokenStore.loadThemeMode()
        val savedServer = tokenStore.loadServerUrl()
        val savedToken = tokenStore.loadToken()
        val savedLogsCutoff = tokenStore.loadLogsClearedBefore()

        _ui.update {
            it.copy(
                themeMode = savedTheme,
                serverUrlInput = savedServer,
                hasSavedToken = savedToken != null,
                logsClearedBefore = savedLogsCutoff
            )
        }

        startClockTicker()

        if (savedToken != null) {
            ServerConfigValidator.normalizeAndValidateOrigin(savedServer).onSuccess { uri ->
                repository.configure(uri, savedToken)
                connectAndSync(showToast = false)
            }
        }
    }

    override fun onCleared() {
        pollingJob?.cancel()
        clockJob?.cancel()
        loginPollJob?.cancel()
        archivePollJob?.cancel()
        repository.shutdown()
        super.onCleared()
    }

    fun selectDestination(dest: AppDestination) {
        _ui.update { it.copy(destination = dest) }
        if (dest == AppDestination.WORKBENCH && _ui.value.snapshot.session.workbenchAvailable && _ui.value.workbench == null) {
            loadWorkbench()
        } else if (dest == AppDestination.SETTINGS && repository.isConfigured) {
            refreshEvents()
        } else if (dest == AppDestination.MAPPINGS && repository.isConfigured && _ui.value.driveItems.isEmpty() && _ui.value.snapshot.google.drive != null) {
            browseDriveFolder("root", resetStack = true)
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        tokenStore.saveThemeMode(mode)
        _ui.update { it.copy(themeMode = mode) }
    }

    fun setWorkbenchFullscreen(fullscreen: Boolean) {
        _ui.update { it.copy(workbenchFullscreen = fullscreen) }
    }

    fun onAppResumed() {
        if (repository.isConfigured) {
            refreshStateOnce(silent = true)
        }
    }

    fun showToast(message: String, isError: Boolean = false) {
        toastJob?.cancel()
        _ui.update { it.copy(toastMessage = message, toastIsError = isError) }
        toastJob = viewModelScope.launch {
            delay(3600L)
            _ui.update { it.copy(toastMessage = null) }
        }
    }

    fun dismissToast() {
        toastJob?.cancel()
        _ui.update { it.copy(toastMessage = null) }
    }

    // -------------------------------------------------------------------------
    // Pairing & Control Server Connection
    // -------------------------------------------------------------------------

    fun saveConnectionAndConnect(serverUrl: String, newToken: String?) {
        val originResult = ServerConfigValidator.normalizeAndValidateOrigin(serverUrl)
        if (originResult.isFailure) {
            val msg = originResult.exceptionOrNull()?.message ?: "服务地址无效"
            _ui.update { it.copy(connectionError = msg) }
            showToast(msg, isError = true)
            return
        }
        val uri = originResult.getOrThrow()
        val effectiveToken = if (!newToken.isNullOrBlank()) {
            val cleaned = newToken.trim()
            if (!ServerConfigValidator.isValidToken(cleaned)) {
                val msg = "配对令牌须为 32–128 位字母、数字、下划线或短横线"
                _ui.update { it.copy(connectionError = msg) }
                showToast(msg, isError = true)
                return
            }
            tokenStore.saveToken(cleaned)
            cleaned
        } else {
            tokenStore.loadToken()
        }

        if (effectiveToken == null) {
            val msg = "请粘贴服务端 `comfy_backend pair` 生成的配对令牌"
            _ui.update { it.copy(connectionError = msg) }
            showToast(msg, isError = true)
            return
        }

        tokenStore.saveServerUrl(uri.toString())
        repository.configure(uri, effectiveToken)
        _ui.update {
            it.copy(
                serverUrlInput = uri.toString(),
                hasSavedToken = true,
                connectionError = null
            )
        }
        connectAndSync(showToast = true)
    }

    fun clearSavedToken() {
        pollingJob?.cancel()
        tokenStore.clearToken()
        repository.clearConfiguration()
        _ui.update {
            it.copy(
                hasSavedToken = false,
                isConnected = false,
                isDisconnected = false,
                controlRttMs = null,
                workbench = null,
                connectionError = null
            )
        }
        showToast("已从系统密钥库清除配对令牌")
    }

    fun pingControlServer() {
        if (!repository.isConfigured) {
            showToast("请先配置服务地址与配对令牌", isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isPinging = true) }
            runCatching { repository.pingLatencyMs() }
                .onSuccess { ms ->
                    _ui.update {
                        it.copy(
                            isPinging = false,
                            controlRttMs = ms,
                            isConnected = true,
                            isDisconnected = false,
                            connectionError = null
                        )
                    }
                    showToast("控制机往返时延 ${ms} ms")
                }
                .onFailure { err ->
                    handleConnectionFailure(err, notifyToast = true)
                    _ui.update { it.copy(isPinging = false) }
                }
        }
    }

    private fun connectAndSync(showToast: Boolean) {
        viewModelScope.launch {
            _ui.update { it.copy(isPinging = true, connectionError = null) }
            try {
                val rtt = repository.pingLatencyMs()
                val caps = repository.fetchCapabilities()
                val snap = repository.fetchState()
                val events = runCatching { repository.fetchEvents(_ui.value.eventsLimit) }.getOrDefault(emptyList())
                _ui.update { current ->
                    val draft = if (current.mappingsDirty) current.mappingsDraft else snap.mappings
                    val preferredGpu = if (current.selectedGpu in caps.gpuChoices) current.selectedGpu
                    else caps.gpuChoices.firstOrNull { it == "L4" } ?: caps.gpuChoices.firstOrNull() ?: "L4"
                    current.copy(
                        isPinging = false,
                        controlRttMs = rtt,
                        isConnected = true,
                        isDisconnected = false,
                        connectionError = null,
                        capabilities = caps,
                        snapshot = snap,
                        mappingsDraft = draft,
                        selectedGpu = preferredGpu,
                        idleMinutes = snap.session.idleMinutes.coerceIn(5, 120),
                        maxRuntimeMinutes = snap.session.maxRuntimeMinutes.coerceIn(20, 720),
                        events = events,
                        lastSyncedEpochSec = System.currentTimeMillis() / 1000L
                    )
                }
                if (showToast) {
                    showToast("已连接控制端 · 控制机往返 ${rtt} ms")
                }
                startAdaptivePolling()
            } catch (err: Throwable) {
                _ui.update { it.copy(isPinging = false) }
                handleConnectionFailure(err, notifyToast = showToast)
            }
        }
    }

    fun refreshStateOnce(silent: Boolean = false) {
        if (!repository.isConfigured) return
        viewModelScope.launch {
            try {
                val rtt = runCatching { repository.pingLatencyMs() }.getOrNull()
                val snap = repository.fetchState()
                val previousPhase = _ui.value.snapshot.session.phase
                _ui.update { current ->
                    val shouldClearWb = !snap.session.workbenchAvailable ||
                        (current.workbench != null && snap.session.workbenchUrl != null &&
                            current.workbench.url.toString() != snap.session.workbenchUrl)
                    val syncedDraft = if (current.mappingsDirty) current.mappingsDraft else snap.mappings
                    current.copy(
                        isConnected = true,
                        isDisconnected = false,
                        connectionError = null,
                        controlRttMs = rtt ?: current.controlRttMs,
                        snapshot = snap,
                        mappingsDraft = syncedDraft,
                        workbench = if (shouldClearWb) null else current.workbench,
                        workbenchFullscreen = if (shouldClearWb) false else current.workbenchFullscreen,
                        lastSyncedEpochSec = System.currentTimeMillis() / 1000L
                    )
                }
                if (previousPhase != SessionPhase.RUNNING && snap.session.phase == SessionPhase.RUNNING) {
                    showToast("ComfyUI 工作台已就绪，可切换到「画布」直接创作")
                }
                if (!silent) {
                    showToast("状态已刷新")
                }
            } catch (err: Throwable) {
                handleConnectionFailure(err, notifyToast = !silent)
            }
        }
    }

    private fun startAdaptivePolling() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive && repository.isConfigured) {
                val snap = _ui.value.snapshot
                val fastPoll = snap.session.phase.isActive || snap.session.hasRunningDownload
                delay(if (fastPoll) 3_500L else 15_000L)
                if (!repository.isConfigured) break
                try {
                    val updated = repository.fetchState()
                    val previousPhase = _ui.value.snapshot.session.phase
                    _ui.update { current ->
                        val shouldClearWb = !updated.session.workbenchAvailable ||
                            (current.workbench != null && updated.session.workbenchUrl != null &&
                                current.workbench.url.toString() != updated.session.workbenchUrl)
                        val syncedDraft = if (current.mappingsDirty) current.mappingsDraft else updated.mappings
                        current.copy(
                            isConnected = true,
                            isDisconnected = false,
                            connectionError = null,
                            snapshot = updated,
                            mappingsDraft = syncedDraft,
                            workbench = if (shouldClearWb) null else current.workbench,
                            workbenchFullscreen = if (shouldClearWb) false else current.workbenchFullscreen,
                            lastSyncedEpochSec = System.currentTimeMillis() / 1000L
                        )
                    }
                    if (previousPhase != SessionPhase.RUNNING && updated.session.phase == SessionPhase.RUNNING) {
                        showToast("ComfyUI 工作台已就绪")
                    }
                } catch (err: Throwable) {
                    // Preserve old values while marking offline / disconnected
                    handleConnectionFailure(err, notifyToast = false)
                }
            }
        }
    }

    private fun startClockTicker() {
        clockJob?.cancel()
        clockJob = viewModelScope.launch {
            while (isActive) {
                delay(1_000L)
                _ui.update { it.copy(nowEpochSec = System.currentTimeMillis() / 1000L) }
            }
        }
    }

    private fun friendlyThrowable(err: Throwable): String = when (err) {
        is ControlApiException -> HumanLabels.friendlyErrorZh(err.code, err.message)
        else -> HumanLabels.friendlyErrorZh(null, err.message)
    }

    private fun handleConnectionFailure(err: Throwable, notifyToast: Boolean) {
        val message = friendlyThrowable(err)
        _ui.update {
            it.copy(
                isDisconnected = true,
                connectionError = message
            )
        }
        if (notifyToast) showToast(message, isError = true)
    }

    fun clearLogsLocal() {
        val newest = _ui.value.events.maxOfOrNull { it.at }
        val cutoff = if (!newest.isNullOrBlank()) newest else java.time.Instant.now().toString()
        tokenStore.saveLogsClearedBefore(cutoff)
        _ui.update { it.copy(logsClearedBefore = cutoff) }
        showToast("已清理本机显示的日志啦（仅影响本设备，不影响云端归档哦～）")
    }

    fun restoreClearedLogsLocal() {
        tokenStore.saveLogsClearedBefore(null)
        _ui.update { it.copy(logsClearedBefore = null) }
        showToast("已恢复显示本机日志列表～")
    }

    // -------------------------------------------------------------------------
    // Usage & Events
    // -------------------------------------------------------------------------

    fun refreshUsage() {
        if (!repository.isConfigured) return
        viewModelScope.launch {
            _ui.update { it.copy(isRefreshingUsage = true) }
            runCatching { repository.fetchUsage() }
                .onSuccess { usage ->
                    _ui.update { cur ->
                        cur.copy(
                            isRefreshingUsage = false,
                            snapshot = cur.snapshot.copy(usage = usage)
                        )
                    }
                    showToast(if (usage.stale) "余额为缓存旧值（查询暂不可用）" else "已刷新账号计算单元余额")
                }
                .onFailure { err ->
                    _ui.update { it.copy(isRefreshingUsage = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    fun refreshEvents(limit: Int = _ui.value.eventsLimit) {
        if (!repository.isConfigured) return
        val safeLimit = limit.coerceIn(1, 250)
        viewModelScope.launch {
            _ui.update { it.copy(isLoadingEvents = true, eventsLimit = safeLimit) }
            runCatching { repository.fetchEvents(safeLimit) }
                .onSuccess { list ->
                    _ui.update { it.copy(isLoadingEvents = false, events = list) }
                }
                .onFailure { err ->
                    _ui.update { it.copy(isLoadingEvents = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    // -------------------------------------------------------------------------
    // 2-Step Google OAuth (Drive -> Colab)
    // -------------------------------------------------------------------------

    fun startGoogleLogin(onOpenBrowserUrl: (String) -> Unit) {
        if (_ui.value.snapshot.session.phase.isActive) {
            showToast("当前有活动实例，禁止切换 Google 账号", isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isStartingLogin = true, loginError = null) }
            runCatching { repository.beginGoogleLogin() }
                .onSuccess { flow ->
                    _ui.update { it.copy(isStartingLogin = false, loginFlow = flow) }
                    flow.driveUrl?.let(onOpenBrowserUrl)
                    startPollingGoogleLogin(flow.id, flow.driveUrl)
                }
                .onFailure { err ->
                    val msg = friendlyThrowable(err)
                    _ui.update { it.copy(isStartingLogin = false, loginError = msg) }
                    showToast(msg, isError = true)
                }
        }
    }

    private fun startPollingGoogleLogin(loginId: String, driveUrl: String?) {
        loginPollJob?.cancel()
        loginPollJob = viewModelScope.launch {
            while (isActive) {
                delay(2_200L)
                val current = _ui.value.loginFlow
                if (current == null || current.id != loginId || current.step != "drive") break
                runCatching { repository.pollGoogleLogin(loginId, driveUrl) }
                    .onSuccess { updated ->
                        _ui.update { it.copy(loginFlow = updated, loginError = null) }
                        if (updated.step == "colab") {
                            showToast("第 1 步 Drive 授权完成，请继续打开第 2 步 Colab 授权链接")
                            break
                        } else if (updated.step == "failed") {
                            _ui.update { it.copy(loginError = "Drive 授权未完成或已过期，请重新开始") }
                            break
                        }
                    }
                    .onFailure { err ->
                        if (err is ControlApiException && err.status == 404) {
                            _ui.update { it.copy(loginFlow = null, loginError = "登录会话已过期，请重新发起") }
                            break
                        }
                    }
            }
        }
    }

    fun checkGoogleLoginProgressNow() {
        val flow = _ui.value.loginFlow ?: return
        viewModelScope.launch {
            runCatching { repository.pollGoogleLogin(flow.id, flow.driveUrl) }
                .onSuccess { updated ->
                    _ui.update { it.copy(loginFlow = updated, loginError = null) }
                    if (updated.step == "colab") {
                        showToast("已进入第 2 步：请打开 Colab 授权页面并粘贴一次性授权码")
                    }
                }
                .onFailure { err ->
                    val msg = friendlyThrowable(err)
                    _ui.update { it.copy(loginError = msg) }
                    showToast(msg, isError = true)
                }
        }
    }

    fun completeGoogleLogin(oneTimeCode: String) {
        val flow = _ui.value.loginFlow ?: return
        val cleaned = oneTimeCode.trim()
        if (cleaned.length < 8) {
            showToast("请粘贴 Google 页面返回的完整一次性授权码", isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isCompletingLogin = true, loginError = null) }
            runCatching { repository.completeGoogleLogin(flow.id, cleaned) }
                .onSuccess { accounts ->
                    loginPollJob?.cancel()
                    _ui.update { cur ->
                        cur.copy(
                            isCompletingLogin = false,
                            loginFlow = null,
                            preflight = null,
                            snapshot = cur.snapshot.copy(google = accounts)
                        )
                    }
                    showToast("Google 双步授权完成（Drive 与 Colab 已就绪）")
                    refreshStateOnce(silent = true)
                }
                .onFailure { err ->
                    val msg = friendlyThrowable(err)
                    _ui.update { it.copy(isCompletingLogin = false, loginError = msg) }
                    showToast(msg, isError = true)
                }
        }
    }

    fun cancelGoogleLoginFlow() {
        loginPollJob?.cancel()
        _ui.update { it.copy(loginFlow = null, loginError = null) }
    }

    // -------------------------------------------------------------------------
    // Download Secrets (PUT /v1/secrets)
    // -------------------------------------------------------------------------

    fun saveSecret(civitaiKey: String? = null, clearCivitai: Boolean = false, hfToken: String? = null, clearHf: Boolean = false) {
        if (!civitaiKey.isNullOrEmpty() && !RequestValidators.isPrintableAsciiSecret(civitaiKey)) {
            showToast("Civitai 密钥不能包含空格或不可见字符", isError = true)
            return
        }
        if (!hfToken.isNullOrEmpty() && !RequestValidators.isPrintableAsciiSecret(hfToken)) {
            showToast("Hugging Face 令牌不能包含空格或不可见字符", isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isSavingSecrets = true) }
            runCatching { repository.updateSecrets(civitaiKey, clearCivitai, hfToken, clearHf) }
                .onSuccess { status ->
                    _ui.update { cur ->
                        cur.copy(
                            isSavingSecrets = false,
                            snapshot = cur.snapshot.copy(secretsConfigured = status)
                        )
                    }
                    showToast("下载密钥配置已更新")
                }
                .onFailure { err ->
                    _ui.update { it.copy(isSavingSecrets = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    // -------------------------------------------------------------------------
    // Drive Folder Browser & Mappings Editor + Preflight
    // -------------------------------------------------------------------------

    fun setDrivePickerTarget(category: String?) {
        _ui.update { it.copy(driveTargetCategory = category) }
        if (category != null && _ui.value.driveItems.isEmpty() && repository.isConfigured) {
            browseDriveFolder("root", resetStack = true)
        }
    }

    fun browseDriveFolder(parentId: String, folderName: String? = null, resetStack: Boolean = false) {
        if (!repository.isConfigured) return
        viewModelScope.launch {
            _ui.update { it.copy(isLoadingDrive = true, driveError = null) }
            runCatching { repository.listDriveFolders(parentId, page = null) }
                .onSuccess { page ->
                    _ui.update { cur ->
                        val nextStack = when {
                            resetStack -> listOf(DriveBreadcrumb("root", "我的云端硬盘"))
                            folderName != null -> cur.driveStack + DriveBreadcrumb(parentId, folderName)
                            else -> cur.driveStack
                        }
                        cur.copy(
                            isLoadingDrive = false,
                            driveStack = nextStack,
                            driveItems = page.items,
                            driveNextPage = page.nextPage,
                            driveError = null
                        )
                    }
                }
                .onFailure { err ->
                    _ui.update { it.copy(isLoadingDrive = false, driveError = friendlyThrowable(err)) }
                }
        }
    }

    fun navigateDriveBreadcrumb(index: Int) {
        val stack = _ui.value.driveStack
        if (index !in stack.indices) return
        val target = stack[index]
        val trimmed = stack.subList(0, index + 1)
        _ui.update { it.copy(driveStack = trimmed) }
        browseDriveFolder(target.id, folderName = null, resetStack = false)
    }

    fun loadMoreDriveFolders() {
        val next = _ui.value.driveNextPage ?: return
        val parent = _ui.value.driveStack.lastOrNull()?.id ?: "root"
        viewModelScope.launch {
            _ui.update { it.copy(isLoadingDrive = true) }
            runCatching { repository.listDriveFolders(parent, page = next) }
                .onSuccess { page ->
                    _ui.update { cur ->
                        cur.copy(
                            isLoadingDrive = false,
                            driveItems = cur.driveItems + page.items,
                            driveNextPage = page.nextPage
                        )
                    }
                }
                .onFailure { err ->
                    _ui.update { it.copy(isLoadingDrive = false, driveError = friendlyThrowable(err)) }
                }
        }
    }

    fun assignFolderMapping(category: String, folderId: String, relative: String = "") {
        _ui.update { cur ->
            val updated = cur.mappingsDraft.folders.toMutableMap()
            updated[category] = FolderBinding(folderId.trim(), relative.trim())
            cur.copy(
                mappingsDraft = cur.mappingsDraft.copy(folders = updated),
                mappingsDirty = true,
                driveTargetCategory = null
            )
        }
    }

    fun removeFolderMapping(category: String) {
        _ui.update { cur ->
            val updated = cur.mappingsDraft.folders.toMutableMap()
            updated.remove(category)
            cur.copy(
                mappingsDraft = cur.mappingsDraft.copy(folders = updated),
                mappingsDirty = true
            )
        }
    }

    fun updateBundleDigests(bundleSha256: String, requirementsSha256: String) {
        _ui.update { cur ->
            cur.copy(
                mappingsDraft = cur.mappingsDraft.copy(
                    bundleSha256 = bundleSha256.trim().ifEmpty { null },
                    requirementsSha256 = requirementsSha256.trim().ifEmpty { null }
                ),
                mappingsDirty = true
            )
        }
    }

    fun updateRequiredNodes(nodes: List<String>) {
        _ui.update { cur ->
            cur.copy(
                mappingsDraft = cur.mappingsDraft.copy(requiredNodes = nodes),
                mappingsDirty = true
            )
        }
    }

    fun updateRequiredModels(category: String, filenames: List<String>) {
        _ui.update { cur ->
            val updated = cur.mappingsDraft.requiredModels.toMutableMap()
            val cleaned = filenames.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) updated.remove(category) else updated[category] = cleaned
            cur.copy(
                mappingsDraft = cur.mappingsDraft.copy(requiredModels = updated),
                mappingsDirty = true
            )
        }
    }

    fun applyKrea2Preset(rootFolderId: String) {
        if (!RequestValidators.isValidFolderId(rootFolderId)) {
            showToast("请先选择或填写有效的 Google Drive 根目录 ID", isError = true)
            return
        }
        _ui.update { cur ->
            cur.copy(
                mappingsDraft = MappingsConfig.krea2Preset(rootFolderId),
                mappingsDirty = true
            )
        }
        showToast("已填入 Krea 2 推荐映射模板，点击「保存映射」后执行预检")
    }

    fun resetMappingsDraft() {
        _ui.update { cur ->
            cur.copy(mappingsDraft = cur.snapshot.mappings, mappingsDirty = false)
        }
    }

    fun saveMappings() {
        if (_ui.value.snapshot.session.phase.isActive) {
            showToast("存在活动实例时不可修改映射，请先关机并确认释放", isError = true)
            return
        }
        val draft = _ui.value.mappingsDraft
        val validationError = RequestValidators.validateMappingsForSave(draft)
        if (validationError != null) {
            showToast(validationError, isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isSavingMappings = true) }
            runCatching { repository.saveMappings(draft) }
                .onSuccess { saved ->
                    _ui.update { cur ->
                        cur.copy(
                            isSavingMappings = false,
                            mappingsDraft = saved,
                            mappingsDirty = false,
                            preflight = null, // Saving invalidates previous preflight ID
                            snapshot = cur.snapshot.copy(mappings = saved)
                        )
                    }
                    showToast("映射已保存，可以直接开机，也可以按需做一次网盘预检哦～")
                }
                .onFailure { err ->
                    _ui.update { it.copy(isSavingMappings = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    fun runPreflight() {
        if (_ui.value.mappingsDirty) {
            showToast("你有未保存的映射更改，先点一下「保存映射」再预检哦～", isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isPreflighting = true) }
            runCatching { repository.runPreflight() }
                .onSuccess { result ->
                    _ui.update { it.copy(isPreflighting = false, preflight = result) }
                    if (result.ok) {
                        showToast("预检全部通过啦！现在可以放心开机咯～")
                    } else {
                        showToast("预检发现了 ${result.errors.size} 处小问题，看下方详情调整就好哦～", isError = true)
                    }
                }
                .onFailure { err ->
                    _ui.update { it.copy(isPreflighting = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    // -------------------------------------------------------------------------
    // Session Lifecycle (Start / Idle / Stop / Workbench)
    // -------------------------------------------------------------------------

    fun selectGpu(gpu: String) {
        _ui.update { it.copy(selectedGpu = gpu) }
    }

    fun setHighMemory(enabled: Boolean) {
        _ui.update { it.copy(highMemory = enabled) }
    }

    fun setIdleMinutesDraft(minutes: Int) {
        _ui.update { it.copy(idleMinutes = minutes.coerceIn(5, 120)) }
    }

    fun setMaxRuntimeMinutesDraft(minutes: Int) {
        _ui.update { it.copy(maxRuntimeMinutes = minutes.coerceIn(20, 720)) }
    }

    /** Never auto-retried. On timeout/network ambiguity, pulls /v1/state to confirm whether accepted. */
    fun startSession() {
        val cur = _ui.value
        if (!cur.snapshot.session.canStartNewSession) {
            showToast("当前还有实例正在释放中呢，稍等确认释放后再开机哦～", isError = true)
            return
        }
        val preflightId = cur.activePreflightId
        viewModelScope.launch {
            _ui.update { it.copy(isStartingSession = true) }
            runCatching {
                repository.startSession(
                    gpu = cur.selectedGpu,
                    highMemory = cur.highMemory,
                    idleMinutes = cur.idleMinutes,
                    maxRuntimeMinutes = cur.maxRuntimeMinutes,
                    preflightId = preflightId
                )
            }
                .onSuccess { session ->
                    _ui.update { state ->
                        state.copy(
                            isStartingSession = false,
                            preflight = null,
                            snapshot = state.snapshot.copy(session = session)
                        )
                    }
                    showToast("开机请求已受理啦，正在云端火速为你准备 ComfyUI～")
                    startAdaptivePolling()
                }
                .onFailure { err ->
                    _ui.update { it.copy(isStartingSession = false) }
                    showToast(friendlyThrowable(err), isError = true)
                    refreshStateOnce(silent = true)
                }
        }
    }

    fun applyRunningIdleTimeout(minutes: Int) {
        if (_ui.value.snapshot.session.phase != SessionPhase.RUNNING) {
            showToast("仅在工作台运行中可实时调整闲置关机时长", isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isUpdatingIdle = true) }
            runCatching { repository.updateIdleMinutes(minutes) }
                .onSuccess { session ->
                    _ui.update { cur ->
                        cur.copy(
                            isUpdatingIdle = false,
                            idleMinutes = session.idleMinutes,
                            snapshot = cur.snapshot.copy(session = session)
                        )
                    }
                    showToast("已将闲置自动关机更新为 ${session.idleMinutes} 分钟")
                }
                .onFailure { err ->
                    _ui.update { it.copy(isUpdatingIdle = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    fun stopSession() {
        viewModelScope.launch {
            _ui.update { it.copy(isStoppingSession = true) }
            runCatching { repository.stopSession() }
                .onSuccess { session ->
                    _ui.update { cur ->
                        cur.copy(
                            isStoppingSession = false,
                            workbench = null,
                            workbenchFullscreen = false,
                            snapshot = cur.snapshot.copy(session = session)
                        )
                    }
                    showToast("已发起停机，正在等待 Colab 确认释放哦～")
                    startAdaptivePolling()
                }
                .onFailure { err ->
                    _ui.update { it.copy(isStoppingSession = false) }
                    showToast(friendlyThrowable(err), isError = true)
                    refreshStateOnce(silent = true)
                }
        }
    }

    fun loadWorkbench() {
        if (_ui.value.snapshot.session.phase != SessionPhase.RUNNING) {
            _ui.update { it.copy(workbenchError = "工作台进入运行中状态后就能获取直连入口啦～") }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isLoadingWorkbench = true, workbenchError = null) }
            runCatching { repository.fetchWorkbench() }
                .onSuccess { info ->
                    _ui.update { it.copy(isLoadingWorkbench = false, workbench = info, workbenchError = null) }
                }
                .onFailure { err ->
                    val msg = friendlyThrowable(err)
                    _ui.update { it.copy(isLoadingWorkbench = false, workbenchError = msg) }
                    showToast(msg, isError = true)
                }
        }
    }

    // -------------------------------------------------------------------------
    // Model Downloads (POST /v1/downloads — never auto-retried)
    // -------------------------------------------------------------------------

    fun submitModelDownload(
        source: DownloadSource,
        targetCategory: String,
        filename: String,
        fileFormat: String?,
        sha256: String,
        directUrl: String,
        repoId: String,
        repoFile: String,
        revision: String,
        versionIdRaw: String,
        fileIdRaw: String
    ) {
        val cur = _ui.value
        if (cur.snapshot.session.phase != SessionPhase.RUNNING) {
            showToast("请先启动 ComfyUI 实例后再发起模型下载", isError = true)
            return
        }
        if (cur.snapshot.session.hasRunningDownload) {
            showToast("每实例同一时刻仅运行一个下载任务，请等待当前任务结束", isError = true)
            return
        }
        if (targetCategory.isBlank()) {
            showToast("请选择目标模型分类", isError = true)
            return
        }
        if (cur.isSubmittingDownload) return
        val completedName = RequestValidators.completeModelFilename(filename, fileFormat)
        if (!RequestValidators.isValidDownloadName(completedName)) {
            showToast("请输入合法的文件名，不要包含目录路径；也可以留空", isError = true)
            return
        }
        val namedFormat = RequestValidators.modelFormat(completedName)
        if (fileFormat != null && namedFormat != null && fileFormat != namedFormat) {
            showToast("文件名后缀与所选文件类型不符", isError = true)
            return
        }
        if (!cur.capabilities.downloadFilenameDefaults && !RequestValidators.isValidModelFilename(completedName)) {
            showToast("控制端仍是旧版。请先更新后端，或填写文件名并选择格式", isError = true)
            return
        }
        if (sha256.isNotBlank() && !RequestValidators.isValidSha256(sha256)) {
            showToast("可选 SHA-256 必须是 64 位十六进制字符串", isError = true)
            return
        }
        val versionId = if (source == DownloadSource.CIVITAI) versionIdRaw.trim().toLongOrNull() else null
        val fileId = if (source == DownloadSource.CIVITAI && fileIdRaw.isNotBlank()) fileIdRaw.trim().toLongOrNull() else null
        if (source == DownloadSource.DIRECT && !directUrl.trim().startsWith("https://")) {
            showToast("直链下载仅支持对外可访问的 HTTPS 地址", isError = true)
            return
        }
        if (source == DownloadSource.HUGGINGFACE && (!RequestValidators.isValidHfRepo(repoId) || repoFile.trim().isEmpty())) {
            showToast("请填写 owner/model 格式的仓库名和仓库内文件路径", isError = true)
            return
        }
        if (source == DownloadSource.CIVITAI && (versionId == null || versionId <= 0L)) {
            showToast("请填写有效的 Civitai 模型版本编号 (version_id)", isError = true)
            return
        }
        if (source == DownloadSource.CIVITAI && fileIdRaw.isNotBlank() && (fileId == null || fileId <= 0L)) {
            showToast("文件编号应为正整数，也可以留空用默认文件", isError = true)
            return
        }

        viewModelScope.launch {
            _ui.update { it.copy(isSubmittingDownload = true, downloadError = null) }
            runCatching {
                repository.submitDownload(
                    source = source,
                    targetCategory = targetCategory,
                    filename = completedName.ifBlank { null },
                    fileFormat = fileFormat.takeIf { cur.capabilities.downloadFilenameDefaults },
                    sha256 = sha256.ifBlank { null },
                    directUrl = directUrl,
                    repoId = repoId,
                    repoFile = repoFile,
                    revision = revision,
                    versionId = versionId,
                    fileId = fileId
                )
            }
                .onSuccess { taskId ->
                    _ui.update { it.copy(isSubmittingDownload = false, downloadError = null) }
                    showToast("下载任务已受理 (${taskId.take(8)}…)，Colab 正直写 Google Drive")
                    refreshStateOnce(silent = true)
                }
                .onFailure { err ->
                    val msg = friendlyThrowable(err)
                    _ui.update { it.copy(isSubmittingDownload = false, downloadError = msg) }
                    showToast(msg, isError = true)
                    refreshStateOnce(silent = true)
                }
        }
    }

    // -------------------------------------------------------------------------
    // Feedback & Archive Delivery Tracker (POST /v1/feedback + GET /v1/archives/{id})
    // -------------------------------------------------------------------------

    fun submitFeedback(text: String, category: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            showToast("请输入反馈内容", isError = true)
            return
        }
        val cat = category.trim().ifEmpty { "general" }
        if (!RequestValidators.isValidFeedbackCategory(cat)) {
            showToast("分类标识格式无效", isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isSubmittingFeedback = true) }
            runCatching { repository.submitFeedback(cleaned, cat) }
                .onSuccess { receipt ->
                    _ui.update { cur ->
                        cur.copy(
                            isSubmittingFeedback = false,
                            archiveReceipts = (listOf(receipt) + cur.archiveReceipts).take(20)
                        )
                    }
                    showToast("已写入本机归档队列（尚未确认上云），正在追踪网盘送达状态…")
                    startArchivePolling()
                }
                .onFailure { err ->
                    _ui.update { it.copy(isSubmittingFeedback = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    fun refreshArchiveReceipt(archiveId: String) {
        val existing = _ui.value.archiveReceipts.firstOrNull { it.id == archiveId }
        viewModelScope.launch {
            runCatching {
                repository.fetchArchiveStatus(
                    archiveId = archiveId,
                    category = existing?.category ?: "general",
                    preview = existing?.preview ?: ""
                )
            }.onSuccess { updated ->
                _ui.update { cur ->
                    cur.copy(
                        archiveReceipts = cur.archiveReceipts.map {
                            if (it.id == archiveId) updated else it
                        }
                    )
                }
            }
        }
    }

    private fun startArchivePolling() {
        archivePollJob?.cancel()
        archivePollJob = viewModelScope.launch {
            repeat(25) {
                val pending = _ui.value.archiveReceipts.filter { !it.isSavedToDrive }
                if (pending.isEmpty() || !repository.isConfigured) return@launch
                delay(4_000L)
                pending.forEach { item ->
                    runCatching {
                        repository.fetchArchiveStatus(item.id, item.category, item.preview)
                    }.onSuccess { updated ->
                        _ui.update { cur ->
                            cur.copy(
                                archiveReceipts = cur.archiveReceipts.map {
                                    if (it.id == item.id) updated else it
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
