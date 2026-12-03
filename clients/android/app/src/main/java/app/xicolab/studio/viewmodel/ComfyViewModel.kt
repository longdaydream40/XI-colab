package app.xicolab.studio.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.xicolab.studio.data.ControlApiException
import app.xicolab.studio.data.ControlRepository
import app.xicolab.studio.local.LocalGoogleAndDrive
import app.xicolab.studio.local.LocalProblemException
import app.xicolab.studio.local.LocalRuntimeHost
import app.xicolab.studio.local.LocalStateStore
import app.xicolab.studio.model.ArchiveReceipt
import app.xicolab.studio.model.Capabilities
import app.xicolab.studio.model.ControlEventItem
import app.xicolab.studio.model.ControlSnapshot
import app.xicolab.studio.model.DownloadLinkParser
import app.xicolab.studio.model.DriveFolderItem
import app.xicolab.studio.model.FolderBinding
import app.xicolab.studio.model.GoogleLoginFlowState
import app.xicolab.studio.model.HumanLabels
import app.xicolab.studio.model.InstalledPlugin
import app.xicolab.studio.model.MappingsConfig
import app.xicolab.studio.model.PluginInspectResult
import app.xicolab.studio.model.PreflightResult
import app.xicolab.studio.model.RequestValidators
import app.xicolab.studio.model.SessionPhase
import app.xicolab.studio.model.SessionState
import app.xicolab.studio.model.WorkbenchSessionInfo
import app.xicolab.studio.security.AppThemeMode
import app.xicolab.studio.security.ConnectionMode
import app.xicolab.studio.security.SecureTokenStore
import app.xicolab.studio.security.ServerConfigValidator
import app.xicolab.studio.ui.i18n.AppLanguage
import app.xicolab.studio.ui.i18n.pick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.charset.StandardCharsets

enum class AppDestination(val titleZh: String, val titleEn: String, val shortZh: String, val shortEn: String) {
    DASHBOARD("实例与启动", "Instances", "实例", "Home"),
    WORKBENCH("ComfyUI 画布", "Canvas", "画布", "Canvas"),
    MAPPINGS("网盘目录", "Drive Folders", "目录", "Drive"),
    DOWNLOADS("模型下载", "Downloads", "下载", "Models"),
    PLUGINS("插件中心", "Plugins", "插件", "Packs"),
    SETTINGS("设置与日志", "Settings & Logs", "设置", "Settings");

    fun title(lang: AppLanguage): String = if (lang.isEn) titleEn else titleZh
    fun shortTitle(lang: AppLanguage): String = if (lang.isEn) shortEn else shortZh
}

data class DriveBreadcrumb(val id: String, val name: String)

data class ComfyUiState(
    val themeMode: AppThemeMode = AppThemeMode.AUTUMN_TECHO,
    val language: AppLanguage = AppLanguage.ZH,
    val destination: AppDestination = AppDestination.DASHBOARD,
    // Connection & Dual-Mode Engine
    val connectionMode: ConnectionMode = ConnectionMode.REMOTE,
    val localEndpoint: String? = null,
    val localToken: String? = null,
    val hasLocalDriveOAuth: Boolean = false,
    val localDevMode: Boolean = false,
    val serverUrlInput: String = ServerConfigValidator.DEFAULT_SERVER_URL,
    val hasSavedToken: Boolean = false,
    val isConnected: Boolean = false,
    val isDisconnected: Boolean = false,
    val connectionError: String? = null,
    val controlRttMs: Long? = null,
    val isPinging: Boolean = false,
    // Snapshot & multi-card selection
    val capabilities: Capabilities = Capabilities(),
    val snapshot: ControlSnapshot = ControlSnapshot(),
    val selectedSessionId: String? = null,
    val lastSyncedEpochSec: Long? = null,
    // Launch form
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
    // Mappings
    val mappingsDraft: MappingsConfig = MappingsConfig(),
    val mappingsDirty: Boolean = false,
    val isSavingMappings: Boolean = false,
    // Drive browser
    val driveStack: List<DriveBreadcrumb> = listOf(DriveBreadcrumb("root", "我的云端硬盘")),
    val driveItems: List<DriveFolderItem> = emptyList(),
    val driveNextPage: String? = null,
    val isLoadingDrive: Boolean = false,
    val driveError: String? = null,
    val driveTargetCategory: String? = null,
    // Google OAuth
    val loginFlow: GoogleLoginFlowState? = null,
    val isStartingLogin: Boolean = false,
    val isCompletingLogin: Boolean = false,
    val loginError: String? = null,
    // Secrets & Downloads
    val isSavingSecrets: Boolean = false,
    val isSubmittingDownload: Boolean = false,
    val downloadError: String? = null,
    // Plugins Center
    val pluginPreview: PluginInspectResult? = null,
    val pluginSelectedModelIds: Set<String> = emptySet(),
    val isInspectingPlugin: Boolean = false,
    val pluginInspectError: String? = null,
    val isInstallingPlugin: Boolean = false,
    // Events & Feedback
    val events: List<ControlEventItem> = emptyList(),
    val logsClearedBefore: String? = null,
    val eventsLimit: Int = 70,
    val isLoadingEvents: Boolean = false,
    val isSubmittingFeedback: Boolean = false,
    val archiveReceipts: List<ArchiveReceipt> = emptyList(),
    val isRefreshingUsage: Boolean = false,
    val toastMessage: String? = null,
    val toastIsError: Boolean = false
) {
    val activeSession: SessionState
        get() {
            if (!selectedSessionId.isNullOrBlank()) {
                snapshot.sessions.firstOrNull { it.id == selectedSessionId }?.let { return it }
            }
            return snapshot.sessions.firstOrNull() ?: snapshot.session
        }

    val canLaunchSession: Boolean
        get() = hasSavedToken && snapshot.activeCount < capabilities.maxParallelSessions

    val activePreflightId: String?
        get() = preflight?.takeIf { it.isValidAt(nowEpochSec.toDouble()) }?.id

    val visibleEvents: List<ControlEventItem>
        get() {
            val cutoff = logsClearedBefore ?: return events
            return events.filter { it.at > cutoff }
        }

    val preflightRemainingSec: Long
        get() = preflight?.remainingSeconds(nowEpochSec.toDouble()) ?: 0L

    val writableMappedModelCategories: List<String>
        get() {
            val modelSet = capabilities.modelCategories.toSet()
            val fromPreflight = preflight?.folders
                ?.filter { (k, v) -> k in modelSet && v.writable }
                ?.keys?.sorted().orEmpty()
            if (fromPreflight.isNotEmpty()) return fromPreflight
            val fromMounts = activeSession.mounts.filter { it in modelSet }.sorted()
            if (fromMounts.isNotEmpty()) return fromMounts
            return snapshot.mappings.folders.keys.filter { it in modelSet }.sorted()
        }

    override fun toString(): String =
        "ComfyUiState(destination=$destination, connectionMode=$connectionMode, isConnected=$isConnected, " +
            "isDisconnected=$isDisconnected, localEndpoint=$localEndpoint, " +
            "localToken=${if (localToken != null) "[REDACTED]" else "null"}, " +
            "hasSavedToken=$hasSavedToken, selectedSessionId=$selectedSessionId, " +
            "activeCount=${snapshot.activeCount}, workbench=${workbench?.toString() ?: "null"})"
}

class ComfyViewModel(application: Application) : AndroidViewModel(application) {
    private val tokenStore = SecureTokenStore(application)
    private val repository = ControlRepository()

    private val _ui = MutableStateFlow(ComfyUiState())
    val ui: StateFlow<ComfyUiState> = _ui.asStateFlow()

    private val modeSwitchMutex = Mutex()
    private var connectJob: Job? = null
    private var pollingJob: Job? = null
    private var clockJob: Job? = null
    private var loginPollJob: Job? = null
    private var archivePollJob: Job? = null
    private var toastJob: Job? = null

    private val lang: AppLanguage get() = _ui.value.language
    private fun msg(zh: String, en: String): String = pick(zh, en, lang)

    init {
        val savedTheme = tokenStore.loadThemeMode()
        val savedLang = tokenStore.loadLanguage()
        val savedMode = tokenStore.loadConnectionMode()
        val savedDevMode = tokenStore.loadLocalDevMode()
        val savedServer = tokenStore.loadServerUrl()
        val savedLogsCutoff = tokenStore.loadLogsClearedBefore()

        _ui.update {
            it.copy(
                themeMode = savedTheme,
                language = savedLang,
                connectionMode = savedMode,
                localDevMode = savedDevMode,
                serverUrlInput = savedServer,
                hasSavedToken = savedMode == ConnectionMode.LOCAL_DIRECT,
                logsClearedBefore = savedLogsCutoff,
                driveStack = listOf(DriveBreadcrumb("root", pick("我的云端硬盘", "My Drive", savedLang)))
            )
        }

        viewModelScope.launch {
            modeSwitchMutex.withLock {
                val (savedToken, hasLocalOAuth) = withContext(Dispatchers.IO) {
                    val tok = tokenStore.loadToken()
                    val localOAuth = runCatching { LocalGoogleAndDrive(LocalStateStore(getApplication())).hasDriveOAuthClient }.getOrDefault(false)
                    tok to localOAuth
                }
                _ui.update { cur ->
                    cur.copy(
                        hasLocalDriveOAuth = hasLocalOAuth,
                        hasSavedToken = cur.connectionMode == ConnectionMode.LOCAL_DIRECT || savedToken != null
                    )
                }
                val activeMode = _ui.value.connectionMode
                if (activeMode == ConnectionMode.LOCAL_DIRECT) {
                    activateLocalDirectModeLocked(showToast = false)
                } else if (savedToken != null) {
                    ServerConfigValidator.normalizeAndValidateOrigin(savedServer, savedLang.isEn).onSuccess { uri ->
                        repository.configure(uri, savedToken)
                        connectAndSync(showToast = false)
                    }
                }
            }
        }
    }

    override fun onCleared() {
        connectJob?.cancel()
        pollingJob?.cancel()
        clockJob?.cancel()
        loginPollJob?.cancel()
        archivePollJob?.cancel()
        repository.shutdown()
        super.onCleared()
    }

    fun selectDestination(dest: AppDestination) {
        _ui.update { it.copy(destination = dest) }
        val active = _ui.value.activeSession
        if (dest == AppDestination.WORKBENCH && active.workbenchAvailable && _ui.value.workbench == null) {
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

    fun setLanguage(language: AppLanguage) {
        tokenStore.saveLanguage(language)
        _ui.update { cur ->
            val updatedStack = cur.driveStack.mapIndexed { i, crumb ->
                if (i == 0 && crumb.id == "root") DriveBreadcrumb("root", pick("我的云端硬盘", "My Drive", language))
                else crumb
            }
            cur.copy(language = language, driveStack = updatedStack)
        }
    }

    fun selectSession(sessionId: String) {
        val cur = _ui.value
        val target = cur.snapshot.sessions.firstOrNull { it.id == sessionId } ?: return
        val wbChanged = !target.workbenchAvailable ||
            (cur.workbench != null && target.workbenchUrl != null &&
                cur.workbench.url.toString().trimEnd('/') != target.workbenchUrl.trimEnd('/'))
        _ui.update {
            it.copy(
                selectedSessionId = sessionId,
                workbench = if (wbChanged) null else it.workbench,
                workbenchFullscreen = if (wbChanged) false else it.workbenchFullscreen
            )
        }
        if (_ui.value.destination == AppDestination.WORKBENCH && target.workbenchAvailable && _ui.value.workbench == null) {
            loadWorkbench()
        }
    }

    fun dismissSession(sessionId: String) {
        if (!repository.isConfigured) return
        viewModelScope.launch {
            runCatching { repository.dismissSession(sessionId) }
                .onSuccess {
                    _ui.update { cur ->
                        val rem = cur.snapshot.sessions.filterNot { it.id == sessionId }
                        val nextSel = if (cur.selectedSessionId == sessionId) rem.firstOrNull()?.id else cur.selectedSessionId
                        cur.copy(
                            snapshot = cur.snapshot.copy(sessions = rem, session = rem.firstOrNull() ?: SessionState()),
                            selectedSessionId = nextSel
                        )
                    }
                }
                .onFailure { showToast(friendlyThrowable(it), isError = true) }
        }
    }

    fun setWorkbenchFullscreen(fullscreen: Boolean) {
        _ui.update { it.copy(workbenchFullscreen = fullscreen) }
    }

    fun onAppResumed() {
        if (_ui.value.connectionMode == ConnectionMode.LOCAL_DIRECT) {
            LocalRuntimeHost.ensureForegroundService(getApplication())
        }
        if (repository.isConfigured) refreshStateOnce(silent = true)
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

    fun setConnectionMode(mode: ConnectionMode) {
        viewModelScope.launch {
            modeSwitchMutex.withLock {
                if (_ui.value.connectionMode == mode) return@withLock
                if (_ui.value.snapshot.hasAnyActiveSession) {
                    showToast(msg("请先停止所有运行中的实例再切换运行模式", "Stop all active instances before switching run mode."), isError = true)
                    return@withLock
                }
                connectJob?.cancel()
                pollingJob?.cancel()
                loginPollJob?.cancel()
                withContext(Dispatchers.IO) {
                    tokenStore.saveConnectionMode(mode)
                }
                _ui.update {
                    it.copy(
                        connectionMode = mode,
                        workbench = null,
                        preflight = null,
                        mappingsDirty = false,
                        loginFlow = null,
                        loginError = null,
                        connectionError = null
                    )
                }
                syncPreflightClockTicker()
                if (mode == ConnectionMode.LOCAL_DIRECT) {
                    activateLocalDirectModeLocked(showToast = true)
                    return@withLock
                }
                val (savedServer, savedToken) = withContext(Dispatchers.IO) {
                    LocalRuntimeHost.stopAll(getApplication())
                    tokenStore.loadServerUrl() to tokenStore.loadToken()
                }
                repository.clearConfiguration()
                _ui.update {
                    it.copy(
                        localEndpoint = null,
                        localToken = null,
                        serverUrlInput = savedServer,
                        hasSavedToken = savedToken != null,
                        isConnected = false,
                        isDisconnected = false,
                        controlRttMs = null,
                        snapshot = if (savedToken == null) ControlSnapshot() else it.snapshot
                    )
                }
                if (savedToken != null) {
                    ServerConfigValidator.normalizeAndValidateOrigin(savedServer, lang.isEn).onSuccess { uri ->
                        repository.configure(uri, savedToken)
                        connectAndSync(showToast = true)
                    }
                } else {
                    showToast(msg("已切换为远程控制端模式，请填写服务器地址与令牌", "Switched to Remote Server mode. Enter server URL and token."))
                }
            }
        }
    }

    private suspend fun activateLocalDirectModeLocked(showToast: Boolean) {
        runCatching {
            withContext(Dispatchers.IO) {
                val srv = LocalRuntimeHost.ensureStarted(getApplication())
                srv.engine.devMode = _ui.value.localDevMode
                srv to srv.engine.google.hasDriveOAuthClient
            }
        }.onSuccess { (srv, hasOAuth) ->
            repository.configure(URI.create(srv.baseUrl), srv.token)
            _ui.update {
                it.copy(
                    connectionMode = ConnectionMode.LOCAL_DIRECT,
                    localEndpoint = srv.baseUrl,
                    localToken = srv.token,
                    hasLocalDriveOAuth = hasOAuth,
                    hasSavedToken = true,
                    connectionError = null
                )
            }
            connectAndSync(showToast = showToast)
        }.onFailure { err ->
            handleConnectionFailure(err, notifyToast = true)
        }
    }

    fun setLocalDevMode(enabled: Boolean) {
        tokenStore.saveLocalDevMode(enabled)
        LocalRuntimeHost.currentServer()?.engine?.devMode = enabled
        _ui.update { it.copy(localDevMode = enabled) }
        showToast(
            if (enabled) msg("已开启本机开发者模式（允许核心源码热同步）", "Local Dev Mode enabled (core source sync allowed).")
            else msg("已关闭本机开发者模式", "Local Dev Mode disabled.")
        )
    }

    fun importLocalDriveOAuthUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw LocalProblemException("invalid_oauth_json", "Could not open the selected file.", 422)
                    val rawJson = stream.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_OAUTH_JSON_BYTES) {
                                throw LocalProblemException("invalid_oauth_json", "OAuth JSON file exceeds 256 KB limit.", 422)
                            }
                            out.write(buf, 0, n)
                        }
                        String(out.toByteArray(), StandardCharsets.UTF_8)
                    }
                    if (rawJson.isBlank()) {
                        throw LocalProblemException("invalid_oauth_json", "Selected OAuth JSON file is empty.", 422)
                    }
                    val google = LocalRuntimeHost.currentServer()?.engine?.google
                        ?: LocalGoogleAndDrive(LocalStateStore(getApplication()))
                    google.saveDriveOAuthFromJson(rawJson)
                    google.hasDriveOAuthClient
                }
            }.onSuccess { configured ->
                _ui.update { it.copy(hasLocalDriveOAuth = configured) }
                showToast(msg("Google Drive OAuth JSON 已加密保存，现在可以开始 Google 授权", "Google Drive OAuth JSON encrypted & saved. Ready to authorize Google!"))
            }.onFailure { err ->
                showToast(friendlyThrowable(err), isError = true)
            }
        }
    }

    fun importLocalDriveOAuthJson(rawJson: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (rawJson.toByteArray(StandardCharsets.UTF_8).size > MAX_OAUTH_JSON_BYTES) {
                        throw LocalProblemException("invalid_oauth_json", "OAuth JSON exceeds 256 KB limit.", 422)
                    }
                    val google = LocalRuntimeHost.currentServer()?.engine?.google
                        ?: LocalGoogleAndDrive(LocalStateStore(getApplication()))
                    google.saveDriveOAuthFromJson(rawJson)
                    google.hasDriveOAuthClient
                }
            }.onSuccess { configured ->
                _ui.update { it.copy(hasLocalDriveOAuth = configured) }
                showToast(msg("Google Drive OAuth JSON 已加密保存，现在可以开始 Google 授权", "Google Drive OAuth JSON encrypted & saved. Ready to authorize Google!"))
            }.onFailure { err ->
                showToast(friendlyThrowable(err), isError = true)
            }
        }
    }

    fun saveLocalDriveOAuthManual(clientId: String, clientSecret: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val google = LocalRuntimeHost.currentServer()?.engine?.google
                        ?: LocalGoogleAndDrive(LocalStateStore(getApplication()))
                    google.saveDriveOAuthManual(clientId, clientSecret)
                    google.hasDriveOAuthClient
                }
            }.onSuccess { configured ->
                _ui.update { it.copy(hasLocalDriveOAuth = configured) }
                showToast(msg("Google Drive OAuth 凭据已加密保存", "Google Drive OAuth credentials encrypted & saved."))
            }.onFailure { err ->
                showToast(friendlyThrowable(err), isError = true)
            }
        }
    }

    fun clearLocalDriveOAuth() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val google = LocalRuntimeHost.currentServer()?.engine?.google
                    ?: LocalGoogleAndDrive(LocalStateStore(getApplication()))
                google.clearDriveOAuth()
            }
            _ui.update { it.copy(hasLocalDriveOAuth = false) }
            showToast(msg("已清除本机 Google Drive OAuth 配置", "Local Google Drive OAuth config cleared."))
        }
    }

    fun saveConnectionAndConnect(serverUrl: String, newToken: String?) {
        val originResult = ServerConfigValidator.normalizeAndValidateOrigin(serverUrl, lang.isEn)
        if (originResult.isFailure) {
            val m = originResult.exceptionOrNull()?.message ?: msg("服务地址无效", "Invalid server address.")
            _ui.update { it.copy(connectionError = m) }
            showToast(m, isError = true)
            return
        }
        val uri = originResult.getOrThrow()
        val cleanedNew = newToken?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanedNew != null && !ServerConfigValidator.isValidToken(cleanedNew)) {
            val m = msg("配对令牌须为 32–128 位字母、数字、下划线或短横线", "Token must be 32–128 URL-safe characters.")
            _ui.update { it.copy(connectionError = m) }
            showToast(m, isError = true)
            return
        }
        viewModelScope.launch {
            modeSwitchMutex.withLock {
                connectJob?.cancel()
                pollingJob?.cancel()
                val effectiveToken = withContext(Dispatchers.IO) {
                    if (cleanedNew != null) {
                        tokenStore.saveToken(cleanedNew)
                        cleanedNew
                    } else {
                        tokenStore.loadToken()
                    }
                }
                if (effectiveToken == null) {
                    val m = msg("请输入配对令牌", "Please enter your pairing token.")
                    _ui.update { it.copy(connectionError = m) }
                    showToast(m, isError = true)
                    return@withLock
                }
                withContext(Dispatchers.IO) {
                    tokenStore.saveServerUrl(uri.toString())
                }
                repository.configure(uri, effectiveToken)
                _ui.update { it.copy(serverUrlInput = uri.toString(), hasSavedToken = true, connectionError = null) }
                connectAndSync(showToast = true)
            }
        }
    }

    fun clearSavedToken() {
        viewModelScope.launch {
            modeSwitchMutex.withLock {
                connectJob?.cancel()
                pollingJob?.cancel()
                withContext(Dispatchers.IO) {
                    tokenStore.clearToken()
                }
                repository.clearConfiguration()
                _ui.update {
                    it.copy(
                        hasSavedToken = false, isConnected = false, isDisconnected = false,
                        controlRttMs = null, workbench = null, connectionError = null
                    )
                }
                showToast(msg("已清除本地配对令牌", "Pairing token cleared."))
            }
        }
    }

    fun pingControlServer() {
        if (!repository.isConfigured) {
            showToast(msg("请先连接控制端", "Connect to your controller first."), isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isPinging = true) }
            runCatching { repository.pingLatencyMs() }
                .onSuccess { ms ->
                    _ui.update { it.copy(isPinging = false, controlRttMs = ms, isConnected = true, isDisconnected = false, connectionError = null) }
                    showToast(msg("连接正常 · ${ms} ms", "Connected · ${ms} ms"))
                }
                .onFailure { err ->
                    handleConnectionFailure(err, notifyToast = true)
                    _ui.update { it.copy(isPinging = false) }
                }
        }
    }

    private fun resolveSelectedSessionId(currentId: String?, snap: ControlSnapshot): String? {
        if (!currentId.isNullOrBlank() && snap.sessions.any { it.id == currentId }) return currentId
        return snap.sessions.firstOrNull()?.id ?: snap.session.id
    }

    private fun connectAndSync(showToast: Boolean) {
        connectJob?.cancel()
        connectJob = viewModelScope.launch {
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
                    val selId = resolveSelectedSessionId(current.selectedSessionId, snap)
                    val active = snap.sessions.firstOrNull { it.id == selId } ?: snap.session
                    current.copy(
                        isPinging = false, controlRttMs = rtt, isConnected = true, isDisconnected = false,
                        connectionError = null, capabilities = caps, snapshot = snap, selectedSessionId = selId,
                        mappingsDraft = draft, selectedGpu = preferredGpu,
                        idleMinutes = active.idleMinutes.coerceIn(5, 120),
                        maxRuntimeMinutes = active.maxRuntimeMinutes.coerceIn(20, 720),
                        events = events, lastSyncedEpochSec = System.currentTimeMillis() / 1000L
                    )
                }
                if (showToast) showToast(msg("已连接 · ${rtt} ms", "Connected · ${rtt} ms"))
                startAdaptivePolling()
            } catch (err: CancellationException) {
                _ui.update { it.copy(isPinging = false) }
                throw err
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
                applyUpdatedSnapshot(snap, rtt, showReadyToast = true)
                if (!silent) showToast(msg("状态已刷新", "Status updated."))
            } catch (err: Throwable) {
                handleConnectionFailure(err, notifyToast = !silent)
            }
        }
    }

    private fun applyUpdatedSnapshot(snap: ControlSnapshot, rtt: Long?, showReadyToast: Boolean) {
        val prevActive = _ui.value.activeSession
        _ui.update { current ->
            val selId = resolveSelectedSessionId(current.selectedSessionId, snap)
            val nextActive = snap.sessions.firstOrNull { it.id == selId } ?: snap.session
            val shouldClearWb = !nextActive.workbenchAvailable ||
                (current.workbench != null && nextActive.workbenchUrl != null &&
                    current.workbench.url.toString().trimEnd('/') != nextActive.workbenchUrl.trimEnd('/'))
            val syncedDraft = if (current.mappingsDirty) current.mappingsDraft else snap.mappings
            current.copy(
                isConnected = true, isDisconnected = false, connectionError = null,
                controlRttMs = rtt ?: current.controlRttMs, snapshot = snap, selectedSessionId = selId,
                mappingsDraft = syncedDraft,
                workbench = if (shouldClearWb) null else current.workbench,
                workbenchFullscreen = if (shouldClearWb) false else current.workbenchFullscreen,
                lastSyncedEpochSec = System.currentTimeMillis() / 1000L
            )
        }
        val curActive = _ui.value.activeSession
        if (showReadyToast && prevActive.id == curActive.id && prevActive.phase != SessionPhase.RUNNING && curActive.phase == SessionPhase.RUNNING) {
            showToast(
                if (curActive.isCpuDownloadOnly) msg("无卡下载模式已就绪，可以开始下载模型了～", "CPU Download Mode is ready!")
                else msg("ComfyUI 画布已就绪，可以开始创作啦～", "ComfyUI Canvas is ready!")
            )
        }
    }

    private fun startAdaptivePolling() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive && repository.isConfigured) {
                val snap = _ui.value.snapshot
                val fastPoll = snap.hasAnyActiveSession
                    || snap.sessions.any { it.hasRunningDownload }
                    || snap.pluginDeploy?.isActive == true
                delay(if (fastPoll) 3_500L else 15_000L)
                if (!repository.isConfigured) break
                try {
                    val updated = repository.fetchState()
                    applyUpdatedSnapshot(updated, null, showReadyToast = true)
                } catch (err: Throwable) {
                    handleConnectionFailure(err, notifyToast = false)
                }
            }
        }
    }

    private fun syncPreflightClockTicker() {
        val pf = _ui.value.preflight
        if (pf == null || !pf.isValidAt()) {
            clockJob?.cancel()
            clockJob = null
            return
        }
        if (clockJob?.isActive == true) return
        clockJob = viewModelScope.launch {
            while (isActive) {
                val curPf = _ui.value.preflight ?: break
                val now = System.currentTimeMillis() / 1000L
                _ui.update { it.copy(nowEpochSec = now) }
                if (!curPf.isValidAt(now.toDouble())) break
                delay(1_000L)
            }
            clockJob = null
        }
    }

    private fun friendlyThrowable(err: Throwable): String = when (err) {
        is ControlApiException -> HumanLabels.friendlyError(err.code, err.message, lang.isEn)
        is LocalProblemException -> HumanLabels.friendlyError(err.code, err.message, lang.isEn)
        else -> HumanLabels.friendlyError(null, err.message, lang.isEn)
    }

    private fun handleConnectionFailure(err: Throwable, notifyToast: Boolean) {
        val m = friendlyThrowable(err)
        _ui.update { it.copy(isDisconnected = true, connectionError = m) }
        if (notifyToast) showToast(m, isError = true)
    }

    fun clearLogsLocal() {
        val newest = _ui.value.events.maxOfOrNull { it.at }
        val cutoff = if (!newest.isNullOrBlank()) newest else java.time.Instant.now().toString()
        tokenStore.saveLogsClearedBefore(cutoff)
        _ui.update { it.copy(logsClearedBefore = cutoff) }
        showToast(msg("已清理本机显示的日志", "Logs cleared on this device."))
    }

    fun restoreClearedLogsLocal() {
        tokenStore.saveLogsClearedBefore(null)
        _ui.update { it.copy(logsClearedBefore = null) }
        showToast(msg("已恢复显示日志", "Logs restored."))
    }

    fun refreshUsage() {
        if (!repository.isConfigured) return
        viewModelScope.launch {
            _ui.update { it.copy(isRefreshingUsage = true) }
            runCatching { repository.fetchUsage() }
                .onSuccess { usage ->
                    _ui.update { cur -> cur.copy(isRefreshingUsage = false, snapshot = cur.snapshot.copy(usage = usage)) }
                    showToast(if (usage.stale) msg("当前为缓存余额", "Showing cached balance.") else msg("余额已刷新", "Balance refreshed."))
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
                .onSuccess { list -> _ui.update { it.copy(isLoadingEvents = false, events = list) } }
                .onFailure { err ->
                    _ui.update { it.copy(isLoadingEvents = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    fun startGoogleLogin(onOpenBrowserUrl: (String) -> Unit) {
        if (_ui.value.snapshot.hasAnyActiveSession) {
            showToast(msg("请先停止运行中的实例再切换账号", "Stop active instances before changing Google account."), isError = true)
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
                    val m = friendlyThrowable(err)
                    _ui.update { it.copy(isStartingLogin = false, loginError = m) }
                    showToast(m, isError = true)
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
                            showToast(msg("Drive 授权完成，请继续第 2 步 Colab 授权", "Drive authorized! Continue with Step 2 (Colab)."))
                            break
                        } else if (updated.step == "failed") {
                            _ui.update { it.copy(loginError = msg("授权未完成，请重试", "Authorization expired. Please try again.")) }
                            break
                        }
                    }
                    .onFailure { err ->
                        if (err is ControlApiException && err.status == 404) {
                            _ui.update { it.copy(loginFlow = null, loginError = msg("授权会话已过期，请重新发起", "Session expired. Please start again.")) }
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
                        showToast(msg("请打开 Colab 授权页面并粘贴授权码", "Open the Colab auth page and paste the code."))
                    }
                }
                .onFailure { err ->
                    val m = friendlyThrowable(err)
                    _ui.update { it.copy(loginError = m) }
                    showToast(m, isError = true)
                }
        }
    }

    fun submitDriveCallback(callbackUrl: String, onOpenColabUrl: ((String) -> Unit)? = null) {
        val flow = _ui.value.loginFlow ?: return
        val cleaned = callbackUrl.trim()
        if (cleaned.length < 8) {
            showToast(msg("请从浏览器地址栏复制并粘贴完整回调链接", "Paste the full callback URL from your browser."), isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isCompletingLogin = true, loginError = null) }
            runCatching { repository.submitDriveCallback(flow.id, cleaned, flow.driveUrl) }
                .onSuccess { updated ->
                    if (updated.step == "colab") {
                        loginPollJob?.cancel()
                    }
                    _ui.update { it.copy(isCompletingLogin = false, loginFlow = updated, loginError = null) }
                    if (updated.step == "colab") {
                        showToast(msg("Drive 授权完成，请继续第 2 步 Colab 授权", "Drive authorized. Continue with Step 2 (Colab)."))
                        updated.colabUrl?.let { onOpenColabUrl?.invoke(it) }
                    }
                }
                .onFailure { err ->
                    val m = friendlyThrowable(err)
                    _ui.update { it.copy(isCompletingLogin = false, loginError = m) }
                    showToast(m, isError = true)
                }
        }
    }

    fun completeGoogleLogin(oneTimeCode: String) {
        val flow = _ui.value.loginFlow ?: return
        val cleaned = oneTimeCode.trim()
        if (cleaned.length < 8) {
            showToast(msg("请粘贴完整授权码", "Please paste the authorization code."), isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isCompletingLogin = true, loginError = null) }
            runCatching { repository.completeGoogleLogin(flow.id, cleaned) }
                .onSuccess { accounts ->
                    loginPollJob?.cancel()
                    _ui.update { cur ->
                        cur.copy(isCompletingLogin = false, loginFlow = null, preflight = null, snapshot = cur.snapshot.copy(google = accounts))
                    }
                    syncPreflightClockTicker()
                    showToast(msg("Google 双步授权已完成", "Google authorization completed."))
                    refreshStateOnce(silent = true)
                }
                .onFailure { err ->
                    val m = friendlyThrowable(err)
                    _ui.update { it.copy(isCompletingLogin = false, loginError = m) }
                    showToast(m, isError = true)
                }
        }
    }

    fun cancelGoogleLoginFlow() {
        loginPollJob?.cancel()
        _ui.update { it.copy(loginFlow = null, loginError = null) }
    }

    fun saveSecret(civitaiKey: String? = null, clearCivitai: Boolean = false, hfToken: String? = null, clearHf: Boolean = false) {
        if (!civitaiKey.isNullOrEmpty() && !RequestValidators.isPrintableAsciiSecret(civitaiKey)) {
            showToast(msg("Civitai 密钥不能包含空格", "Civitai API key cannot contain spaces."), isError = true)
            return
        }
        if (!hfToken.isNullOrEmpty() && !RequestValidators.isPrintableAsciiSecret(hfToken)) {
            showToast(msg("Hugging Face Token 不能包含空格", "Hugging Face token cannot contain spaces."), isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isSavingSecrets = true) }
            runCatching { repository.updateSecrets(civitaiKey, clearCivitai, hfToken, clearHf) }
                .onSuccess { status ->
                    _ui.update { cur -> cur.copy(isSavingSecrets = false, snapshot = cur.snapshot.copy(secretsConfigured = status)) }
                    showToast(msg("密钥已更新", "Credentials updated."))
                }
                .onFailure { err ->
                    _ui.update { it.copy(isSavingSecrets = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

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
                            resetStack -> listOf(DriveBreadcrumb("root", msg("我的云端硬盘", "My Drive")))
                            folderName != null -> cur.driveStack + DriveBreadcrumb(parentId, folderName)
                            else -> cur.driveStack
                        }
                        cur.copy(isLoadingDrive = false, driveStack = nextStack, driveItems = page.items, driveNextPage = page.nextPage, driveError = null)
                    }
                }
                .onFailure { err -> _ui.update { it.copy(isLoadingDrive = false, driveError = friendlyThrowable(err)) } }
        }
    }

    fun navigateDriveBreadcrumb(index: Int) {
        val stack = _ui.value.driveStack
        if (index !in stack.indices) return
        val target = stack[index]
        _ui.update { it.copy(driveStack = stack.subList(0, index + 1)) }
        browseDriveFolder(target.id, folderName = null, resetStack = false)
    }

    fun loadMoreDriveFolders() {
        val next = _ui.value.driveNextPage ?: return
        val parent = _ui.value.driveStack.lastOrNull()?.id ?: "root"
        viewModelScope.launch {
            _ui.update { it.copy(isLoadingDrive = true) }
            runCatching { repository.listDriveFolders(parent, page = next) }
                .onSuccess { page ->
                    _ui.update { cur -> cur.copy(isLoadingDrive = false, driveItems = cur.driveItems + page.items, driveNextPage = page.nextPage) }
                }
                .onFailure { err -> _ui.update { it.copy(isLoadingDrive = false, driveError = friendlyThrowable(err)) } }
        }
    }

    fun assignFolderMapping(category: String, folderId: String, relative: String = "") {
        _ui.update { cur ->
            val updated = cur.mappingsDraft.folders.toMutableMap()
            updated[category] = FolderBinding(folderId.trim(), relative.trim())
            cur.copy(mappingsDraft = cur.mappingsDraft.copy(folders = updated), mappingsDirty = true, driveTargetCategory = null)
        }
    }

    fun removeFolderMapping(category: String) {
        _ui.update { cur ->
            val updated = cur.mappingsDraft.folders.toMutableMap()
            updated.remove(category)
            cur.copy(mappingsDraft = cur.mappingsDraft.copy(folders = updated), mappingsDirty = true)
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
        _ui.update { cur -> cur.copy(mappingsDraft = cur.mappingsDraft.copy(requiredNodes = nodes), mappingsDirty = true) }
    }

    fun updateRequiredModels(category: String, filenames: List<String>) {
        _ui.update { cur ->
            val updated = cur.mappingsDraft.requiredModels.toMutableMap()
            val cleaned = filenames.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) updated.remove(category) else updated[category] = cleaned
            cur.copy(mappingsDraft = cur.mappingsDraft.copy(requiredModels = updated), mappingsDirty = true)
        }
    }

    fun applyStandardPreset(rootFolderId: String) {
        if (!RequestValidators.isValidFolderId(rootFolderId)) {
            showToast(msg("请先选择或填写有效的根目录 ID", "Please select or enter a valid root folder ID."), isError = true)
            return
        }
        _ui.update { cur -> cur.copy(mappingsDraft = MappingsConfig.standardPreset(rootFolderId), mappingsDirty = true) }
        showToast(msg("已套用目录模板，请点击保存", "Preset applied. Tap Save Mappings to confirm."))
    }

    fun resetMappingsDraft() {
        _ui.update { cur -> cur.copy(mappingsDraft = cur.snapshot.mappings, mappingsDirty = false) }
    }

    fun saveMappings() {
        if (_ui.value.snapshot.hasAnyActiveSession) {
            showToast(msg("请先停止运行中的实例再修改目录", "Stop active instances before editing folders."), isError = true)
            return
        }
        val draft = _ui.value.mappingsDraft
        val validationError = RequestValidators.validateMappingsForSave(draft, lang.isEn)
        if (validationError != null) {
            showToast(validationError, isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isSavingMappings = true) }
            runCatching { repository.saveMappings(draft) }
                .onSuccess { saved ->
                    _ui.update { cur ->
                        cur.copy(isSavingMappings = false, mappingsDraft = saved, mappingsDirty = false, preflight = null, snapshot = cur.snapshot.copy(mappings = saved))
                    }
                    syncPreflightClockTicker()
                    showToast(msg("目录配置已保存", "Folder mappings saved."))
                }
                .onFailure { err ->
                    _ui.update { it.copy(isSavingMappings = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    fun runPreflight() {
        if (_ui.value.mappingsDirty) {
            showToast(msg("请先保存目录配置", "Save mappings first."), isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isPreflighting = true) }
            runCatching { repository.runPreflight() }
                .onSuccess { result ->
                    _ui.update {
                        it.copy(
                            isPreflighting = false,
                            preflight = result,
                            nowEpochSec = System.currentTimeMillis() / 1000L
                        )
                    }
                    syncPreflightClockTicker()
                    showToast(
                        if (result.ok) msg("网盘目录检查通过！", "Drive check passed!")
                        else msg("发现 ${result.errors.size} 处目录问题", "Found ${result.errors.size} folder issue(s)."),
                        isError = !result.ok
                    )
                }
                .onFailure { err ->
                    _ui.update { it.copy(isPreflighting = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    fun selectGpu(gpu: String) { _ui.update { it.copy(selectedGpu = gpu) } }
    fun setHighMemory(enabled: Boolean) { _ui.update { it.copy(highMemory = enabled) } }
    fun setIdleMinutesDraft(minutes: Int) { _ui.update { it.copy(idleMinutes = minutes.coerceIn(5, 120)) } }
    fun setMaxRuntimeMinutesDraft(minutes: Int) { _ui.update { it.copy(maxRuntimeMinutes = minutes.coerceIn(20, 720)) } }

    fun startSession() {
        val cur = _ui.value
        if (!cur.canLaunchSession) {
            showToast(msg("同时最多运行 ${cur.capabilities.maxParallelSessions} 台实例", "Maximum of ${cur.capabilities.maxParallelSessions} concurrent instances reached."), isError = true)
            return
        }
        val preflightId = cur.activePreflightId
        val targetGpu = cur.selectedGpu
        viewModelScope.launch {
            _ui.update { it.copy(isStartingSession = true) }
            runCatching {
                repository.startSession(
                    gpu = targetGpu, highMemory = cur.highMemory,
                    idleMinutes = cur.idleMinutes, maxRuntimeMinutes = cur.maxRuntimeMinutes,
                    preflightId = preflightId
                )
            }
                .onSuccess { created ->
                    _ui.update { state ->
                        val nextList = listOf(created) + state.snapshot.sessions.filterNot { it.id == created.id }
                        state.copy(
                            isStartingSession = false, preflight = null,
                            selectedSessionId = created.id,
                            snapshot = state.snapshot.copy(session = created, sessions = nextList)
                        )
                    }
                    syncPreflightClockTicker()
                    showToast(
                        if (targetGpu == "CPU") msg("正在启动无卡下载实例（CPU）…", "Launching CPU Download Mode...")
                        else msg("正在启动 $targetGpu 实例…", "Launching $targetGpu instance...")
                    )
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
        val active = _ui.value.activeSession
        if (active.phase != SessionPhase.RUNNING || active.id.isNullOrBlank()) {
            showToast(msg("仅在运行中可调整空闲时长", "Instance must be running to update idle timer."), isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isUpdatingIdle = true) }
            runCatching { repository.updateIdleMinutes(minutes, active.id) }
                .onSuccess { updated ->
                    _ui.update { cur ->
                        val list = cur.snapshot.sessions.map { if (it.id == updated.id) updated else it }
                        cur.copy(isUpdatingIdle = false, idleMinutes = updated.idleMinutes, snapshot = cur.snapshot.copy(session = updated, sessions = list))
                    }
                    showToast(msg("空闲自动关机已更新为 ${updated.idleMinutes} 分钟", "Auto-stop updated to ${updated.idleMinutes} min."))
                }
                .onFailure { err ->
                    _ui.update { it.copy(isUpdatingIdle = false) }
                    showToast(friendlyThrowable(err), isError = true)
                }
        }
    }

    fun stopSession(sessionId: String? = null) {
        val sid = sessionId ?: _ui.value.activeSession.id ?: return
        viewModelScope.launch {
            _ui.update { it.copy(isStoppingSession = true) }
            runCatching { repository.stopSession(sid) }
                .onSuccess { updated ->
                    _ui.update { cur ->
                        val list = cur.snapshot.sessions.map { if (it.id == updated.id) updated else it }
                        val clearWb = sid == cur.activeSession.id
                        cur.copy(
                            isStoppingSession = false,
                            workbench = if (clearWb) null else cur.workbench,
                            workbenchFullscreen = if (clearWb) false else cur.workbenchFullscreen,
                            snapshot = cur.snapshot.copy(session = updated, sessions = list)
                        )
                    }
                    showToast(msg("正在停止并释放实例…", "Stopping and releasing instance..."))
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
        val active = _ui.value.activeSession
        if (active.phase != SessionPhase.RUNNING || !active.workbenchAvailable || active.id.isNullOrBlank()) {
            _ui.update { it.copy(workbenchError = msg("请先启动一台 GPU 实例", "Launch a GPU instance first.")) }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isLoadingWorkbench = true, workbenchError = null) }
            runCatching { repository.fetchWorkbench(active.id) }
                .onSuccess { info -> _ui.update { it.copy(isLoadingWorkbench = false, workbench = info, workbenchError = null) } }
                .onFailure { err ->
                    val m = friendlyThrowable(err)
                    _ui.update { it.copy(isLoadingWorkbench = false, workbenchError = m) }
                    showToast(m, isError = true)
                }
        }
    }

    fun submitSmartDownload(
        rawUrl: String,
        targetCategory: String,
        filename: String,
        fileFormat: String?,
        sha256: String,
        fileIdRaw: String
    ) {
        val cur = _ui.value
        val active = cur.activeSession
        if (active.phase != SessionPhase.RUNNING || active.id.isNullOrBlank()) {
            showToast(msg("请先启动一台运行中的实例（推荐 CPU 无卡模式）", "Start an instance first (CPU mode works great for downloads)."), isError = true)
            return
        }
        if (active.hasRunningDownload) {
            showToast(msg("当前实例正在下载中，完成后可提交下一个", "A download is already running on this instance."), isError = true)
            return
        }
        if (cur.isSubmittingDownload) return
        val parsed = DownloadLinkParser.inspect(rawUrl, lang.isEn)
        if (!parsed.isValid) {
            showToast(parsed.badgeText.ifBlank { msg("请先粘贴模型链接", "Please paste a model link.") }, isError = true)
            return
        }
        if (targetCategory.isBlank()) {
            showToast(msg("请选择保存分类", "Please select a category."), isError = true)
            return
        }
        val completedName = RequestValidators.completeModelFilename(filename, fileFormat)
        if (!RequestValidators.isValidDownloadName(completedName)) {
            showToast(msg("自定义文件名格式不正确", "Invalid custom filename."), isError = true)
            return
        }
        if (sha256.isNotBlank() && !RequestValidators.isValidSha256(sha256)) {
            showToast(msg("SHA-256 须为 64 位十六进制字符", "SHA-256 must be 64 hex characters."), isError = true)
            return
        }
        val fileId = if (fileIdRaw.isNotBlank()) fileIdRaw.trim().toLongOrNull() else null
        if (fileIdRaw.isNotBlank() && (fileId == null || fileId <= 0L)) {
            showToast(msg("Civitai 文件 ID 须为正整数", "File ID must be a positive integer."), isError = true)
            return
        }

        viewModelScope.launch {
            _ui.update { it.copy(isSubmittingDownload = true, downloadError = null) }
            runCatching {
                repository.submitSmartDownload(
                    urlInput = rawUrl,
                    targetCategory = targetCategory,
                    sessionId = active.id,
                    filename = completedName.ifBlank { null },
                    fileFormat = fileFormat,
                    sha256 = sha256.ifBlank { null },
                    fileId = fileId
                )
            }
                .onSuccess {
                    _ui.update { it.copy(isSubmittingDownload = false, downloadError = null) }
                    showToast(msg("下载任务已开始，云端正在直写网盘…", "Download started! Streaming straight to Drive..."))
                    refreshStateOnce(silent = true)
                }
                .onFailure { err ->
                    val m = friendlyThrowable(err)
                    _ui.update { it.copy(isSubmittingDownload = false, downloadError = m) }
                    showToast(m, isError = true)
                    refreshStateOnce(silent = true)
                }
        }
    }

    fun submitFeedback(text: String, category: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) {
            showToast(msg("请输入反馈内容", "Please enter your message."), isError = true)
            return
        }
        val cat = category.trim().ifEmpty { "general" }
        if (!RequestValidators.isValidFeedbackCategory(cat)) return
        viewModelScope.launch {
            _ui.update { it.copy(isSubmittingFeedback = true) }
            runCatching { repository.submitFeedback(cleaned, cat) }
                .onSuccess { receipt ->
                    _ui.update { cur -> cur.copy(isSubmittingFeedback = false, archiveReceipts = (listOf(receipt) + cur.archiveReceipts).take(20)) }
                    showToast(msg("反馈已发送", "Feedback sent."))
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
            runCatching { repository.fetchArchiveStatus(archiveId, existing?.category ?: "general", existing?.preview ?: "") }
                .onSuccess { updated ->
                    _ui.update { cur -> cur.copy(archiveReceipts = cur.archiveReceipts.map { if (it.id == archiveId) updated else it }) }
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
                    runCatching { repository.fetchArchiveStatus(item.id, item.category, item.preview) }
                        .onSuccess { updated ->
                            _ui.update { cur -> cur.copy(archiveReceipts = cur.archiveReceipts.map { if (it.id == item.id) updated else it }) }
                        }
                }
            }
        }
    }

    // --- Plugins Center ---

    fun inspectPluginRepo(url: String) {
        val cleaned = url.trim()
        if (cleaned.isEmpty()) {
            showToast(msg("请输入仓库地址或清单链接", "Enter a repository or manifest URL."), isError = true)
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isInspectingPlugin = true, pluginInspectError = null) }
            runCatching { repository.inspectPlugin(cleaned) }
                .onSuccess { preview ->
                    val defaultSelected = preview.models.filter { it.required }.map { it.id }.toSet()
                    _ui.update {
                        it.copy(
                            isInspectingPlugin = false,
                            pluginPreview = preview,
                            pluginSelectedModelIds = defaultSelected,
                            pluginInspectError = null
                        )
                    }
                    showToast(msg("已解析插件：${preview.name}", "Inspected: ${preview.name}"))
                }
                .onFailure { err ->
                    val m = friendlyThrowable(err)
                    _ui.update { it.copy(isInspectingPlugin = false, pluginPreview = null, pluginInspectError = m) }
                    showToast(m, isError = true)
                }
        }
    }

    fun togglePreviewModelSelection(modelId: String) {
        _ui.update { cur ->
            val next = cur.pluginSelectedModelIds.toMutableSet()
            if (!next.add(modelId)) next.remove(modelId)
            cur.copy(pluginSelectedModelIds = next)
        }
    }

    fun installPreviewPlugin(
        andDeploy: Boolean,
        autoCreateFolders: Boolean,
        autoCpu: Boolean,
        rootFolderId: String?
    ) {
        val preview = _ui.value.pluginPreview ?: return
        val selectedIds = _ui.value.pluginSelectedModelIds.toList()
        viewModelScope.launch {
            _ui.update { it.copy(isInstallingPlugin = true) }
            runCatching {
                val installed = repository.installPlugin(
                    url = preview.sourceUrl,
                    enabled = true,
                    autoCreateFolders = autoCreateFolders,
                    rootFolderId = rootFolderId?.trim()?.takeIf { it.isNotEmpty() },
                    syncWorkflows = true
                )
                if (andDeploy) {
                    repository.deployPlugin(
                        pluginId = installed.id,
                        modelIds = selectedIds,
                        autoCreateFolders = autoCreateFolders,
                        rootFolderId = rootFolderId?.trim()?.takeIf { it.isNotEmpty() },
                        autoLaunchCpu = autoCpu,
                        autoReleaseCpu = autoCpu
                    )
                }
                installed
            }.onSuccess { installed ->
                _ui.update { it.copy(isInstallingPlugin = false, pluginPreview = null, pluginSelectedModelIds = emptySet()) }
                showToast(
                    if (andDeploy) msg("已导入「${installed.name}」并启动一键部署", "Installed '${installed.name}' & started deploy.")
                    else msg("已导入插件「${installed.name}」", "Installed '${installed.name}'.")
                )
                refreshStateOnce(silent = true)
            }.onFailure { err ->
                _ui.update { it.copy(isInstallingPlugin = false) }
                showToast(friendlyThrowable(err), isError = true)
            }
        }
    }

    fun toggleInstalledPlugin(pluginId: String, enabled: Boolean) {
        viewModelScope.launch {
            runCatching { repository.togglePlugin(pluginId, enabled) }
                .onSuccess {
                    showToast(if (enabled) msg("已启用插件", "Plugin enabled.") else msg("已停用插件", "Plugin disabled."))
                    refreshStateOnce(silent = true)
                }
                .onFailure { showToast(friendlyThrowable(it), isError = true) }
        }
    }

    fun updateInstalledPlugin(pluginId: String) {
        viewModelScope.launch {
            runCatching { repository.updatePlugin(pluginId) }
                .onSuccess { updated ->
                    showToast(msg("已同步最新配置 (v${updated.version})", "Updated to v${updated.version}."))
                    refreshStateOnce(silent = true)
                }
                .onFailure { showToast(friendlyThrowable(it), isError = true) }
        }
    }

    fun deployInstalledPlugin(plugin: InstalledPlugin) {
        viewModelScope.launch {
            runCatching {
                repository.deployPlugin(
                    pluginId = plugin.id,
                    modelIds = plugin.modelIds,
                    autoCreateFolders = true,
                    autoLaunchCpu = true,
                    autoReleaseCpu = true
                )
            }.onSuccess {
                showToast(msg("已开始补齐「${plugin.name}」的缺失模型与工作流", "Deploying '${plugin.name}'..."))
                refreshStateOnce(silent = true)
            }.onFailure { showToast(friendlyThrowable(it), isError = true) }
        }
    }

    fun uninstallInstalledPlugin(pluginId: String) {
        viewModelScope.launch {
            runCatching { repository.uninstallPlugin(pluginId, deleteWorkflows = false) }
                .onSuccess {
                    showToast(msg("已卸载插件（网盘大模型已保留）", "Plugin uninstalled (Drive models kept)."))
                    refreshStateOnce(silent = true)
                }
                .onFailure { showToast(friendlyThrowable(it), isError = true) }
        }
    }

    fun cancelActivePluginJob() {
        val jobId = _ui.value.snapshot.pluginDeploy?.id ?: return
        viewModelScope.launch {
            runCatching { repository.cancelPluginJob(jobId) }
                .onSuccess {
                    showToast(msg("已请求取消部署任务", "Cancellation requested."))
                    refreshStateOnce(silent = true)
                }
                .onFailure { showToast(friendlyThrowable(it), isError = true) }
        }
    }

    private companion object {
        const val MAX_OAUTH_JSON_BYTES = 256 * 1024
    }
}
