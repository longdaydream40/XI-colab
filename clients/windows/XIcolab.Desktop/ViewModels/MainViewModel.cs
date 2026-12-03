using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.CompilerServices;
using System.Windows;
using System.Windows.Threading;
using Xi.XIcolab.Desktop.LocalEngine;
using Xi.XIcolab.Desktop.Localization;
using Xi.XIcolab.Desktop.Models;
using Xi.XIcolab.Desktop.Security;
using Xi.XIcolab.Desktop.Themes;

namespace Xi.XIcolab.Desktop.ViewModels;

public enum NavSection
{
    Dashboard,
    Workbench,
    Mappings,
    Downloads,
    Plugins,
    LogsAndFeedback,
    Settings
}

public sealed class MainViewModel : INotifyPropertyChanged, IDisposable
{
    private readonly DpapiTokenStore _tokenStore = new();
    private readonly LocalStateStore _localStore = new();
    private readonly DispatcherTimer _clockTimer;
    private readonly List<ControlEventModel> _allFetchedEvents = [];
    private string? _logsClearedBefore;
    private string? _pendingAutoConnectToken;
    private CancellationTokenSource? _pollCts;
    private CancellationTokenSource? _loginPollCts;
    private CancellationTokenSource? _archivePollCts;
    private LocalHttpServer? _localServer;
    private volatile XIcolabClient? _client;
    private Window? _hostWindow;

    public event PropertyChangedEventHandler? PropertyChanged;
    public event Action<WorkbenchCredentials?>? WorkbenchChanged;

    public Loc L => Loc.Current;

    public MainViewModel()
    {
        _themeMode = _tokenStore.LoadThemeMode();
        Loc.Current.Language = _tokenStore.LoadLanguage();
        _connectionMode = _tokenStore.LoadConnectionMode();
        _localDevMode = _tokenStore.LoadLocalDevMode();
        _serverUrlInput = _tokenStore.LoadServerUrl();
        _logsClearedBefore = _tokenStore.LoadLogsClearedBefore();
        var savedToken = _tokenStore.LoadToken();
        _hasSavedToken = _connectionMode == AppConnectionMode.LocalDirect || savedToken is not null;
        _pendingAutoConnectToken = savedToken;

        Loc.Current.PropertyChanged += OnLocPropertyChanged;

        _clockTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _clockTimer.Tick += (_, _) =>
        {
            OnPropertyChanged(nameof(PreflightStatusBanner));
            OnPropertyChanged(nameof(CanLaunchSession));
        };
        _clockTimer.Start();

        DriveBreadcrumbs.Add(new DriveBreadcrumbModel("root", L.Pick("我的云端硬盘", "My Drive")));
        Events.CollectionChanged += (_, _) => OnPropertyChanged(nameof(HasRecentEvents));
        DownloadTasks.CollectionChanged += (_, _) => OnPropertyChanged(nameof(HasDownloadTasks));
        SyncCollectionsFromSnapshot();
    }

    private void OnLocPropertyChanged(object? sender, PropertyChangedEventArgs e) => OnLanguageChanged();

    private void OnLanguageChanged()
    {
        OnPropertyChanged(nameof(IsZhLanguage));
        OnPropertyChanged(nameof(IsEnLanguage));
        OnPropertyChanged(nameof(CurrentSectionTitle));
        OnPropertyChanged(nameof(ThemeSubtitle));
        OnPropertyChanged(nameof(ControlRttDisplay));
        OnPropertyChanged(nameof(ConnectionBadgeText));
        OnPropertyChanged(nameof(LocalDriveOAuthBadge));
        OnPropertyChanged(nameof(PreflightStatusBanner));
        OnPropertyChanged(nameof(WorkbenchUrlDisplay));
        OnPropertyChanged(nameof(LoginFlowStatusText));
        OnPropertyChanged(nameof(DetectedDownloadBadge));
        OnPropertyChanged(nameof(ShowQuickCivitaiKeyPrompt));
        OnPropertyChanged(nameof(DownloadFilenamePreview));
        OnPropertyChanged(nameof(SelectedGpuHint));
        RebuildSessionChips();
        RebuildMappingList();
        ApplyLocalEventFilter();
        NotifySnapshotDerived();
        if (DriveBreadcrumbs.Count > 0 && DriveBreadcrumbs[0].Id == "root")
            DriveBreadcrumbs[0] = new DriveBreadcrumbModel("root", L.Pick("我的云端硬盘", "My Drive"));
    }

    public bool IsZhLanguage
    {
        get => Loc.Current.Language == AppLanguage.Zh;
        set { if (value) SetLanguage(AppLanguage.Zh); }
    }

    public bool IsEnLanguage
    {
        get => Loc.Current.Language == AppLanguage.En;
        set { if (value) SetLanguage(AppLanguage.En); }
    }

    public void SetLanguage(AppLanguage lang)
    {
        if (Loc.Current.Language == lang) return;
        _tokenStore.SaveLanguage(lang);
        Loc.Current.Language = lang;
    }

    public void StartAutoConnect()
    {
        var token = _pendingAutoConnectToken;
        _pendingAutoConnectToken = null;
        if (_connectionMode == AppConnectionMode.LocalDirect)
        {
            _ = ActivateLocalDirectModeAsync(showToast: false);
            return;
        }
        if (token is not null && ServerOriginValidator.TryValidateOrigin(_serverUrlInput, out var origin, out _) && origin is not null)
        {
            _client?.Dispose();
            _client = new XIcolabClient(token, origin);
            _ = ConnectAndSyncAsync(showToast: false);
        }
    }

    public void AttachWindow(Window window)
    {
        _hostWindow = window;
        ThemeManager.Apply(_themeMode, window);
    }

    // -------------------------------------------------------------------------
    // Navigation, Theme & Fullscreen
    // -------------------------------------------------------------------------

    private NavSection _activeSection = NavSection.Dashboard;
    public NavSection ActiveSection
    {
        get => _activeSection;
        set
        {
            if (Set(ref _activeSection, value))
            {
                OnPropertyChanged(nameof(IsDashboard));
                OnPropertyChanged(nameof(IsWorkbench));
                OnPropertyChanged(nameof(IsMappings));
                OnPropertyChanged(nameof(IsDownloads));
                OnPropertyChanged(nameof(IsPlugins));
                OnPropertyChanged(nameof(IsLogsAndFeedback));
                OnPropertyChanged(nameof(IsSettings));
                OnPropertyChanged(nameof(CurrentSectionTitle));
                OnPropertyChanged(nameof(ShouldHideChrome));

                if (value == NavSection.Workbench && ActiveSession.WorkbenchAvailable && Workbench is null)
                    _ = LoadWorkbenchAsync();
                else if (value == NavSection.LogsAndFeedback && _client is not null)
                    _ = RefreshEventsAsync();
                else if (value == NavSection.Mappings && _client is not null && DriveItems.Count == 0 && Snapshot.Google.Drive is not null)
                    _ = BrowseDriveAsync("root", resetStack: true);
            }
        }
    }

    public bool IsDashboard { get => ActiveSection == NavSection.Dashboard; set { if (value) ActiveSection = NavSection.Dashboard; } }
    public bool IsWorkbench { get => ActiveSection == NavSection.Workbench; set { if (value) ActiveSection = NavSection.Workbench; } }
    public bool IsMappings { get => ActiveSection == NavSection.Mappings; set { if (value) ActiveSection = NavSection.Mappings; } }
    public bool IsDownloads { get => ActiveSection == NavSection.Downloads; set { if (value) ActiveSection = NavSection.Downloads; } }
    public bool IsPlugins { get => ActiveSection == NavSection.Plugins; set { if (value) ActiveSection = NavSection.Plugins; } }
    public bool IsLogsAndFeedback { get => ActiveSection == NavSection.LogsAndFeedback; set { if (value) ActiveSection = NavSection.LogsAndFeedback; } }
    public bool IsSettings { get => ActiveSection == NavSection.Settings; set { if (value) ActiveSection = NavSection.Settings; } }

    public string CurrentSectionTitle => ActiveSection switch
    {
        NavSection.Dashboard => L.NavDashboard,
        NavSection.Workbench => L.NavWorkbench,
        NavSection.Mappings => L.NavMappings,
        NavSection.Downloads => L.NavDownloads,
        NavSection.Plugins => L.NavPlugins,
        NavSection.LogsAndFeedback => L.NavLogs,
        NavSection.Settings => L.NavSettings,
        _ => "XIcolab"
    };

    private AppThemeMode _themeMode;
    public AppThemeMode ThemeMode
    {
        get => _themeMode;
        set
        {
            if (Set(ref _themeMode, value))
            {
                _tokenStore.SaveThemeMode(value);
                ThemeManager.Apply(value, _hostWindow);
                OnPropertyChanged(nameof(IsAutumnTecho));
                OnPropertyChanged(nameof(IsLuxeTheme));
                OnPropertyChanged(nameof(IsCuteTheme));
                OnPropertyChanged(nameof(ThemeSubtitle));
            }
        }
    }

    public bool IsAutumnTecho { get => ThemeMode == AppThemeMode.AutumnTecho; set { if (value) ThemeMode = AppThemeMode.AutumnTecho; } }
    public bool IsLuxeTheme { get => ThemeMode == AppThemeMode.ObsidianLuxe; set { if (value) ThemeMode = AppThemeMode.ObsidianLuxe; } }
    public bool IsCuteTheme { get => ThemeMode == AppThemeMode.PeachSouffle; set { if (value) ThemeMode = AppThemeMode.PeachSouffle; } }
    public string ThemeSubtitle => ThemeMode switch
    {
        AppThemeMode.ObsidianLuxe => L.ThemeDark,
        AppThemeMode.PeachSouffle => L.ThemeLight,
        _ => L.ThemeTecho
    };

    private bool _workbenchFullscreen;
    public bool WorkbenchFullscreen
    {
        get => _workbenchFullscreen;
        set
        {
            if (Set(ref _workbenchFullscreen, value))
                OnPropertyChanged(nameof(ShouldHideChrome));
        }
    }

    public bool ShouldHideChrome => ActiveSection == NavSection.Workbench && WorkbenchFullscreen;

    // -------------------------------------------------------------------------
    // Connection, Dual-Mode Engine & Multi-Session State
    // -------------------------------------------------------------------------

    private AppConnectionMode _connectionMode;
    public AppConnectionMode ConnectionMode => _connectionMode;

    public bool IsLocalDirectMode
    {
        get => _connectionMode == AppConnectionMode.LocalDirect;
        set { if (value) SetConnectionMode(AppConnectionMode.LocalDirect); }
    }

    public bool IsRemoteServerMode
    {
        get => _connectionMode == AppConnectionMode.RemoteServer;
        set { if (value) SetConnectionMode(AppConnectionMode.RemoteServer); }
    }

    private bool _localDevMode;
    public bool LocalDevMode
    {
        get => _localDevMode;
        set => SetLocalDevMode(value);
    }

    public bool HasLocalDriveOAuth
    {
        get
        {
            var obj = _localStore.GetObject("drive-oauth.json");
            var cid = obj["client_id"]?.GetValue<string>();
            var sec = obj["client_secret"]?.GetValue<string>();
            return !string.IsNullOrWhiteSpace(cid) && !string.IsNullOrWhiteSpace(sec);
        }
    }

    public string LocalDriveOAuthBadge => HasLocalDriveOAuth
        ? L.Pick("已配置", "Configured")
        : L.Pick("未配置", "Not configured");

    public string LocalEndpointDisplay => _localServer?.BaseUrl ?? "http://127.0.0.1:8765";

    private string _localOAuthJsonInput = "";
    public string LocalOAuthJsonInput { get => _localOAuthJsonInput; set => Set(ref _localOAuthJsonInput, value); }

    private string _localOAuthClientIdInput = "";
    public string LocalOAuthClientIdInput { get => _localOAuthClientIdInput; set => Set(ref _localOAuthClientIdInput, value); }

    private string _serverUrlInput;
    public string ServerUrlInput { get => _serverUrlInput; set => Set(ref _serverUrlInput, value); }

    private bool _hasSavedToken;
    public bool HasSavedToken { get => _hasSavedToken; private set { if (Set(ref _hasSavedToken, value)) OnPropertyChanged(nameof(CanLaunchSession)); } }

    private bool _isConnected;
    public bool IsConnected { get => _isConnected; private set { if (Set(ref _isConnected, value)) OnPropertyChanged(nameof(ConnectionBadgeText)); } }

    private bool _isDisconnected;
    public bool IsDisconnected { get => _isDisconnected; private set { if (Set(ref _isDisconnected, value)) OnPropertyChanged(nameof(ConnectionBadgeText)); } }

    private string? _connectionError;
    public string? ConnectionError { get => _connectionError; private set => Set(ref _connectionError, value); }

    private double? _controlRttMs;
    public double? ControlRttMs
    {
        get => _controlRttMs;
        private set
        {
            if (Set(ref _controlRttMs, value))
            {
                OnPropertyChanged(nameof(ControlRttDisplay));
                OnPropertyChanged(nameof(ConnectionBadgeText));
            }
        }
    }

    public string ControlRttDisplay => ControlRttMs is { } ms
        ? L.Pick($"延迟 {ms:F0} ms", $"Latency {ms:F0} ms")
        : L.Pick("未测速", "Not tested");
    public string ConnectionBadgeText => IsDisconnected
        ? L.Pick("连接断开", "Offline")
        : IsConnected
            ? (IsLocalDirectMode
                ? (ControlRttMs is { } lms ? L.Pick($"本机直连 · {lms:F0} ms", $"Local · {lms:F0} ms") : L.Pick("本机直连", "Local Direct"))
                : (ControlRttMs is { } ms ? L.Pick($"在线 · {ms:F0} ms", $"Online · {ms:F0} ms") : L.Pick("在线", "Online")))
            : L.Pick("未连接", "Disconnected");

    private CapabilitiesModel _capabilities = CapabilitiesModel.Default;
    public CapabilitiesModel Capabilities { get => _capabilities; private set => Set(ref _capabilities, value); }

    private ControlSnapshotModel _snapshot = ControlSnapshotModel.Empty;
    public ControlSnapshotModel Snapshot
    {
        get => _snapshot;
        private set
        {
            if (Set(ref _snapshot, value))
            {
                EnsureValidSelectedSession();
                RebuildSessionChips();
                NotifySnapshotDerived();
            }
        }
    }

    private string? _selectedSessionId;
    public string? SelectedSessionId
    {
        get => _selectedSessionId;
        private set
        {
            if (Set(ref _selectedSessionId, value))
            {
                RebuildSessionChips();
                NotifySnapshotDerived();
                SyncWorkbenchForSelectedSession();
            }
        }
    }

    public ObservableCollection<SessionChipItem> SessionChips { get; } = new();
    public bool HasAnySessions => SessionChips.Count > 0;

    public SessionModel ActiveSession
    {
        get
        {
            if (!string.IsNullOrWhiteSpace(_selectedSessionId))
            {
                var found = Snapshot.Sessions.FirstOrDefault(s => s.Id == _selectedSessionId);
                if (found is not null) return found;
            }
            return Snapshot.Sessions.FirstOrDefault() ?? Snapshot.Session;
        }
    }

    private void EnsureValidSelectedSession()
    {
        if (!string.IsNullOrWhiteSpace(_selectedSessionId) &&
            Snapshot.Sessions.Any(s => s.Id == _selectedSessionId))
            return;
        _selectedSessionId = Snapshot.Sessions.FirstOrDefault()?.Id ?? Snapshot.Session.Id;
    }

    private void RebuildSessionChips()
    {
        SessionChips.Clear();
        var selId = ActiveSession.Id;
        foreach (var s in Snapshot.Sessions)
            SessionChips.Add(new SessionChipItem(s, s.Id == selId));
        OnPropertyChanged(nameof(HasAnySessions));
    }

    public void SelectSession(string? sessionId)
    {
        if (string.IsNullOrWhiteSpace(sessionId)) return;
        if (Snapshot.Sessions.All(s => s.Id != sessionId)) return;
        SelectedSessionId = sessionId;
        RunningIdleDraft = ActiveSession.IdleMinutes;
    }

    private void SyncWorkbenchForSelectedSession()
    {
        var cur = ActiveSession;
        if (!cur.WorkbenchAvailable || string.IsNullOrWhiteSpace(cur.WorkbenchUrl))
        {
            Workbench = null;
            WorkbenchFullscreen = false;
            return;
        }
        if (Workbench is null || !string.Equals(
            Workbench.Url.ToString().TrimEnd('/'),
            cur.WorkbenchUrl.TrimEnd('/'),
            StringComparison.OrdinalIgnoreCase))
        {
            Workbench = null;
            if (ActiveSection == NavSection.Workbench)
                _ = LoadWorkbenchAsync();
        }
    }

    public string SessionPhaseLabel => ActiveSession.Phase.Label();
    public string SessionDetailLabel => PhaseHelpers.DetailText(ActiveSession.Detail);
    public string SessionGpuLabel => ActiveSession.DisplayGpuLabel;
    public int SessionProgress => ActiveSession.Progress;
    public bool ShowProgressBar => ActiveSession.Phase.IsActive() && ActiveSession.Phase != SessionPhase.Running;
    public bool IsSessionActive => ActiveSession.Phase.IsActive();
    public bool HasAnyActiveSession => Snapshot.HasAnyActiveSession;
    public bool IsSessionRunning => ActiveSession.Phase == SessionPhase.Running;
    public bool IsReleasePending => ActiveSession.Phase == SessionPhase.ReleasePending;
    public bool IsWorkbenchReady => ActiveSession.WorkbenchAvailable && ActiveSession.Phase == SessionPhase.Running;
    public bool IsCpuDownloadReady => ActiveSession.IsCpuDownloadOnly && ActiveSession.Phase == SessionPhase.Running;

    public string QueueSummary => IsSessionRunning
        ? (ActiveSession.IsCpuDownloadOnly
            ? L.Pick($"下载中 {ActiveSession.Tasks.Count(t => t.IsRunning)}", $"Downloading {ActiveSession.Tasks.Count(t => t.IsRunning)}")
            : L.Pick($"运行 {ActiveSession.QueueRunning} · 排队 {ActiveSession.QueuePending}", $"Running {ActiveSession.QueueRunning} · Queued {ActiveSession.QueuePending}"))
        : "—";

    public string IdleSummary => IsSessionRunning
        ? L.Pick($"{PhaseHelpers.FormatDuration(ActiveSession.IdleSeconds)} / {ActiveSession.IdleMinutes} 分钟",
                 $"{PhaseHelpers.FormatDuration(ActiveSession.IdleSeconds)} / {ActiveSession.IdleMinutes} min")
        : L.Pick($"{ActiveSession.IdleMinutes} 分钟", $"{ActiveSession.IdleMinutes} min");

    public string MaxRuntimeSummary => L.Pick($"{ActiveSession.MaxRuntimeMinutes} 分钟", $"{ActiveSession.MaxRuntimeMinutes} min");

    public string FlushNotice => ActiveSession.Flush switch
    {
        "confirmed" => L.Pick("网盘文件已全部写回。", "All Drive writes synced."),
        "unconfirmed" => L.Pick("已优先释放避免计费，请检查网盘中的最新文件。", "Instance released promptly; please check your latest Drive files."),
        _ => ""
    };

    public string ReleaseNotice => ActiveSession.Phase == SessionPhase.ReleasePending
        ? L.Pick("正在等待 Colab 确认释放…", "Waiting for Colab release confirmation...")
        : ActiveSession.ReleaseConfirmed && ActiveSession.Phase is SessionPhase.Stopped or SessionPhase.Failed
            ? L.Pick("实例已确认释放。", "Instance release confirmed.")
            : "";

    public string SessionSoftNotice
    {
        get
        {
            if (ActiveSession.Phase == SessionPhase.Allocating && ActiveSession.Detail == "retrying_allocation")
                return L.Pick($"Colab 暂时繁忙（503），正在自动第 {ActiveSession.RetryAttempt} 次重试开卡…",
                              $"Colab is busy (503). Auto-retry #{ActiveSession.RetryAttempt} in progress...");
            if (ActiveSession.Phase == SessionPhase.Booting &&
                (ActiveSession.Detail is "waiting_public_tunnel" or "checking_authenticated_tunnel" ||
                 PhaseHelpers.IsSoftTunnelWait(ActiveSession.Error)))
                return L.Pick("正在等待安全访问通道就绪，马上就好～", "Waiting for the secure public tunnel to go live...");
            return "";
        }
    }

    public string SessionErrorNotice =>
        string.IsNullOrWhiteSpace(ActiveSession.Error) || PhaseHelpers.IsSoftTunnelWait(ActiveSession.Error)
            ? ""
            : PhaseHelpers.FriendlyError(ActiveSession.Detail, ActiveSession.Error);

    public string MountsSummary => ActiveSession.Mounts.Count > 0
        ? string.Join(" · ", ActiveSession.Mounts)
        : L.Pick("暂无", "None");
    public string BalanceDisplay => Snapshot.Usage.Balance is { } b ? $"{b:F2} CU" : "—";
    public string BurnRateDisplay => Snapshot.Usage.UnitsPerHour is { } u ? $"{u:F2} CU/h" : "—";
    public string ActiveAssignmentsDisplay => L.Pick($"运行中实例：{Snapshot.Usage.ActiveAssignments ?? 0}", $"Active: {Snapshot.Usage.ActiveAssignments ?? 0}");
    public string UsageStaleNotice => Snapshot.Usage.Stale ? L.Pick("当前为缓存余额，稍后将自动更新。", "Showing cached balance; will refresh shortly.") : "";
    public string DriveAccountDisplay => Snapshot.Google.Drive ?? L.Pick("未授权", "Not connected");
    public string ColabAccountDisplay => Snapshot.Google.Colab ?? L.Pick("未授权", "Not connected");
    public string CivitaiSecretBadge => Snapshot.SecretsConfigured.CivitaiKey ? L.Pick("Civitai：已保存", "Civitai: Configured") : L.Pick("Civitai：未配置", "Civitai: Not set");
    public string HfSecretBadge => Snapshot.SecretsConfigured.HuggingFaceToken ? L.Pick("Hugging Face：已保存", "Hugging Face: Configured") : L.Pick("Hugging Face：未配置", "Hugging Face: Not set");
    public string ArchivePendingBadge => Snapshot.ArchivePending > 0
        ? L.Pick($"待同步：{Snapshot.ArchivePending} 条", $"Pending sync: {Snapshot.ArchivePending}")
        : L.Pick("已全部同步", "All synced");

    // -------------------------------------------------------------------------
    // Launch Configuration & Preflight
    // -------------------------------------------------------------------------

    public ObservableCollection<string> GpuChoices { get; } = new(["CPU", "T4", "L4", "G4", "A100", "H100"]);
    public ObservableCollection<string> WritableModelTargets { get; } = new();
    public ObservableCollection<string> AllMappingCategories { get; } = new();

    private string _selectedGpu = "L4";
    public string SelectedGpu
    {
        get => _selectedGpu;
        set { if (Set(ref _selectedGpu, value)) OnPropertyChanged(nameof(SelectedGpuHint)); }
    }

    public string SelectedGpuHint => SelectedGpu == "CPU"
        ? L.Pick("无卡模式：仅用极低算力启动下载服务，快速把模型写入 Google Drive（不启动 ComfyUI 画布）。",
                 "CPU Download Mode: Fast startup with minimal compute cost for saving models directly to Drive (no ComfyUI canvas).")
        : L.Pick("GPU 模式：自动部署 ComfyUI、预热核心模型到本地盘，并在遇 503 时自动重试开卡。",
                 "GPU Mode: Deploys ComfyUI with local SSD model caching and automatic retry on 503.");

    private bool _highMemory;
    public bool HighMemory { get => _highMemory; set => Set(ref _highMemory, value); }

    private int _idleMinutes = 30;
    public int IdleMinutes { get => _idleMinutes; set => Set(ref _idleMinutes, Math.Clamp(value, 5, 120)); }

    private int _maxRuntimeMinutes = 240;
    public int MaxRuntimeMinutes { get => _maxRuntimeMinutes; set => Set(ref _maxRuntimeMinutes, Math.Clamp(value, 20, 720)); }

    private int _runningIdleDraft = 30;
    public int RunningIdleDraft { get => _runningIdleDraft; set => Set(ref _runningIdleDraft, Math.Clamp(value, 5, 120)); }

    private PreflightResultModel? _preflight;
    public PreflightResultModel? Preflight
    {
        get => _preflight;
        private set
        {
            if (Set(ref _preflight, value))
            {
                OnPropertyChanged(nameof(PreflightStatusBanner));
                OnPropertyChanged(nameof(CanLaunchSession));
                RebuildMappingList();
                RefreshWritableTargets();
            }
        }
    }

    public string PreflightStatusBanner => Preflight switch
    {
        null => L.Pick("网盘自检为可选项，配好目录后可直接点击启动。", "Drive check is optional. You can launch directly once folders are set."),
        { Ok: true } pf when pf.IsValid() => L.Pick(
            $"目录检查通过 · 已确认 {pf.Folders.Count} 个目录 · 有效 {PhaseHelpers.FormatDuration((int)pf.RemainingSeconds())}",
            $"Drive check passed · {pf.Folders.Count} folders verified · valid for {PhaseHelpers.FormatDuration((int)pf.RemainingSeconds())}"),
        { Ok: true } => L.Pick("上次自检已过期，可直接启动或重新检查。", "Previous check expired. You can launch directly or check again."),
        var pf => L.Pick(
            $"发现 {pf.Errors.Count} 处目录问题：{string.Join("；", pf.Errors.Select(e => $"{e.Key}: {PhaseHelpers.FriendlyError(null, e.Value)}"))}",
            $"Found {pf.Errors.Count} folder issue(s): {string.Join("; ", pf.Errors.Select(e => $"{e.Key}: {e.Value}"))}")
    };

    public bool CanLaunchSession =>
        HasSavedToken &&
        Snapshot.ActiveCount < Capabilities.MaxParallelSessions;

    // -------------------------------------------------------------------------
    // Workbench
    // -------------------------------------------------------------------------

    private WorkbenchCredentials? _workbench;
    public WorkbenchCredentials? Workbench
    {
        get => _workbench;
        private set
        {
            if (Set(ref _workbench, value))
            {
                OnPropertyChanged(nameof(WorkbenchUrlDisplay));
                WorkbenchChanged?.Invoke(value);
            }
        }
    }

    private bool _maskWorkbenchUrl = true;
    public bool MaskWorkbenchUrl
    {
        get => _maskWorkbenchUrl;
        set { if (Set(ref _maskWorkbenchUrl, value)) OnPropertyChanged(nameof(WorkbenchUrlDisplay)); }
    }

    public string WorkbenchUrlDisplay => Workbench is null
        ? L.Pick("等待连接画布", "Connecting...")
        : MaskWorkbenchUrl ? "https://••••••.trycloudflare.com" : Workbench.Url.ToString();

    // -------------------------------------------------------------------------
    // Mappings Editor & Drive Browser
    // -------------------------------------------------------------------------

    private MappingsModel _mappingsDraft = new();
    private bool _mappingsDirty;
    public bool MappingsDirty { get => _mappingsDirty; private set => Set(ref _mappingsDirty, value); }

    public ObservableCollection<FolderBindingModel> MappingItems { get; } = new();
    public ObservableCollection<DriveBreadcrumbModel> DriveBreadcrumbs { get; } = new();
    public ObservableCollection<DriveFolderItemModel> DriveItems { get; } = new();

    private string _presetRootId = "";
    public string PresetRootId { get => _presetRootId; set => Set(ref _presetRootId, value); }

    private string _editCategory = "loras";
    public string EditCategory { get => _editCategory; set => Set(ref _editCategory, value); }

    private string _editFolderId = "";
    public string EditFolderId { get => _editFolderId; set => Set(ref _editFolderId, value); }

    private string _editRelative = "";
    public string EditRelative { get => _editRelative; set => Set(ref _editRelative, value); }

    private string _bundleSha256Input = "";
    public string BundleSha256Input
    {
        get => _bundleSha256Input;
        set { if (Set(ref _bundleSha256Input, value)) { _mappingsDraft.BundleSha256 = value.Trim(); MappingsDirty = true; } }
    }

    private string _requirementsSha256Input = "";
    public string RequirementsSha256Input
    {
        get => _requirementsSha256Input;
        set { if (Set(ref _requirementsSha256Input, value)) { _mappingsDraft.RequirementsSha256 = value.Trim(); MappingsDirty = true; } }
    }

    private string _requiredNodesInput = "";
    public string RequiredNodesInput
    {
        get => _requiredNodesInput;
        set
        {
            if (Set(ref _requiredNodesInput, value))
            {
                _mappingsDraft.RequiredNodes.Clear();
                _mappingsDraft.RequiredNodes.AddRange(value.Split([',', '，', '\n', '\r'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries));
                MappingsDirty = true;
            }
        }
    }

    private string _requiredModelsText = "";
    public string RequiredModelsText
    {
        get => _requiredModelsText;
        set { if (Set(ref _requiredModelsText, value)) MappingsDirty = true; }
    }

    private string? _driveNextPage;
    public bool HasMoreDrivePages => !string.IsNullOrWhiteSpace(_driveNextPage);

    private string? _driveError;
    public string? DriveError { get => _driveError; private set => Set(ref _driveError, value); }

    // -------------------------------------------------------------------------
    // Simplified 1-Paste Downloads, Events, Feedback & Toast
    // -------------------------------------------------------------------------

    public ObservableCollection<DownloadTaskModel> DownloadTasks { get; } = new();
    public bool HasDownloadTasks => DownloadTasks.Count > 0;
    public ObservableCollection<ControlEventModel> Events { get; } = new();
    public bool HasRecentEvents => Events.Count > 0;
    public ObservableCollection<ArchiveReceiptModel> ArchiveReceipts { get; } = new();

    private string _downloadUrlInput = "";
    public string DownloadUrlInput
    {
        get => _downloadUrlInput;
        set
        {
            if (Set(ref _downloadUrlInput, value))
            {
                OnPropertyChanged(nameof(DetectedDownloadBadge));
                OnPropertyChanged(nameof(ShowQuickCivitaiKeyPrompt));
                OnPropertyChanged(nameof(CanSubmitDownload));
            }
        }
    }

    public ParsedDownloadLink ParsedLink => DownloadLinkParser.Inspect(DownloadUrlInput);
    public string DetectedDownloadBadge => ParsedLink.BadgeText;
    public bool ShowQuickCivitaiKeyPrompt => ParsedLink.NeedsCivitaiKey && !Snapshot.SecretsConfigured.CivitaiKey;

    private string _downloadTarget = "loras";
    public string DownloadTarget { get => _downloadTarget; set => Set(ref _downloadTarget, value ?? ""); }

    public IReadOnlyList<string> DownloadFormats => RequestValidation.WeightFormats;
    private string _downloadFormat = "auto";
    public string DownloadFormat
    {
        get => _downloadFormat;
        set { if (Set(ref _downloadFormat, value ?? "auto")) OnPropertyChanged(nameof(DownloadFilenamePreview)); }
    }

    private string _downloadFilename = "";
    public string DownloadFilename
    {
        get => _downloadFilename;
        set { if (Set(ref _downloadFilename, value)) OnPropertyChanged(nameof(DownloadFilenamePreview)); }
    }

    public string DownloadFilenamePreview => string.IsNullOrWhiteSpace(DownloadFilename)
        ? L.Pick("留空将自动使用原文件名", "Leave blank to keep the original filename")
        : L.Pick("保存为：", "Will save as: ") + RequestValidation.CompleteModelFilename(DownloadFilename, DownloadFormat);

    private string _downloadFileId = "";
    public string DownloadFileId { get => _downloadFileId; set => Set(ref _downloadFileId, value); }

    private string _downloadSha256 = "";
    public string DownloadSha256 { get => _downloadSha256; set => Set(ref _downloadSha256, value); }

    private bool _isSubmittingDownload;
    public bool IsSubmittingDownload
    {
        get => _isSubmittingDownload;
        private set
        {
            if (Set(ref _isSubmittingDownload, value))
            {
                OnPropertyChanged(nameof(CanSubmitDownload));
                OnPropertyChanged(nameof(DownloadButtonText));
            }
        }
    }

    public bool CanSubmitDownload => IsSessionRunning && !ActiveSession.HasRunningDownload && !IsSubmittingDownload;
    public string DownloadButtonText => IsSubmittingDownload
        ? L.Pick("正在提交…", "Submitting...")
        : ActiveSession.HasRunningDownload
            ? L.Pick("当前实例正在下载中…", "Download in progress...")
            : IsSessionRunning
                ? L.Pick($"一键下载到网盘 ({ActiveSession.Gpu ?? "实例"})", $"Download to Drive ({ActiveSession.Gpu ?? "Instance"})")
                : L.Pick("请先启动一台运行中的实例（推荐 CPU 无卡模式）", "Start an instance first (CPU mode recommended)");

    private string? _loginId;
    private string? _loginStep;
    private string? _loginDriveUrl;
    private string? _loginColabUrl;
    public bool HasActiveLoginFlow => !string.IsNullOrWhiteSpace(_loginId);
    public bool IsLoginDriveStep => _loginStep == "drive";
    public bool IsLoginColabStep => _loginStep == "colab";
    public string LoginFlowStatusText => _loginStep switch
    {
        "drive" => L.Pick("第 1 步：请在浏览器中完成 Google Drive 授权。若远程连接导致 127.0.0.1 打不开，直接复制地址栏完整链接粘贴到下方提交。", "Step 1: Complete Google Drive authorization in your browser. If 127.0.0.1 cannot be reached, paste the callback URL below."),
        "colab" => L.Pick("第 2 步：打开 Colab 授权页面，复制授权码并粘贴到下方。", "Step 2: Open the Colab auth page and paste the code below."),
        "failed" => L.Pick("授权未完成，请重新开始。", "Authorization expired or failed. Please try again."),
        _ => ""
    };

    private string _loginDriveCallbackUrl = "";
    public string LoginDriveCallbackUrl { get => _loginDriveCallbackUrl; set => Set(ref _loginDriveCallbackUrl, value); }

    private string _loginOneTimeCode = "";
    public string LoginOneTimeCode { get => _loginOneTimeCode; set => Set(ref _loginOneTimeCode, value); }

    private string _feedbackCategory = "issue";
    public string FeedbackCategory { get => _feedbackCategory; set => Set(ref _feedbackCategory, value); }

    private string _feedbackText = "";
    public string FeedbackText { get => _feedbackText; set => Set(ref _feedbackText, value); }

    private int _eventsLimit = 70;
    public int EventsLimit { get => _eventsLimit; set => Set(ref _eventsLimit, Math.Clamp(value, 1, 250)); }

    private string? _toastMessage;
    public string? ToastMessage { get => _toastMessage; private set => Set(ref _toastMessage, value); }

    private bool _toastIsError;
    public bool ToastIsError { get => _toastIsError; private set => Set(ref _toastIsError, value); }

    // -------------------------------------------------------------------------
    // Core Operations
    // -------------------------------------------------------------------------

    public void SetConnectionMode(AppConnectionMode mode)
    {
        if (_connectionMode == mode) return;
        if (HasAnyActiveSession)
        {
            ShowToast(L.Pick("请先停止所有运行中的实例再切换运行模式", "Stop all active instances before switching run mode."), isError: true);
            OnPropertyChanged(nameof(IsLocalDirectMode));
            OnPropertyChanged(nameof(IsRemoteServerMode));
            return;
        }
        _connectionMode = mode;
        _tokenStore.SaveConnectionMode(mode);
        OnPropertyChanged(nameof(ConnectionMode));
        OnPropertyChanged(nameof(IsLocalDirectMode));
        OnPropertyChanged(nameof(IsRemoteServerMode));
        OnPropertyChanged(nameof(ConnectionBadgeText));

        CancelAndDispose(ref _pollCts);
        Workbench = null;
        Preflight = null;
        MappingsDirty = false;
        CancelGoogleLogin();

        if (mode == AppConnectionMode.LocalDirect)
        {
            _ = ActivateLocalDirectModeAsync(showToast: true);
            return;
        }

        _localServer?.Dispose();
        _localServer = null;
        _client?.Dispose();
        _client = null;
        IsConnected = false;
        IsDisconnected = false;
        ControlRttMs = null;
        ConnectionError = null;
        var savedToken = _tokenStore.LoadToken();
        HasSavedToken = savedToken is not null;
        if (savedToken is not null && ServerOriginValidator.TryValidateOrigin(_serverUrlInput, out var origin, out _) && origin is not null)
        {
            _client = new XIcolabClient(savedToken, origin);
            _ = ConnectAndSyncAsync(showToast: true);
        }
        else
        {
            Snapshot = ControlSnapshotModel.Empty;
            ShowToast(L.Pick("已切换为远程控制端模式，请填写服务器地址与令牌", "Switched to Remote Server mode. Enter server URL and token."));
        }
    }

    public async Task ActivateLocalDirectModeAsync(bool showToast)
    {
        try
        {
            if (_localServer is null)
            {
                var google = new LocalGoogleAndDrive(_localStore);
                var colab = new LocalColabClient(google);
                var controller = new LocalControllerService(_localStore, google, colab) { DevMode = _localDevMode };
                var token = _localStore.GetOrCreateLocalToken();
                var srv = new LocalHttpServer(controller, token);
                srv.Start(8765);
                _localServer = srv;
            }
            HasSavedToken = true;
            ConnectionError = null;
            OnPropertyChanged(nameof(LocalEndpointDisplay));
            OnPropertyChanged(nameof(HasLocalDriveOAuth));
            OnPropertyChanged(nameof(LocalDriveOAuthBadge));

            _client?.Dispose();
            _client = new XIcolabClient(_localServer.Token, new Uri(_localServer.BaseUrl));
            await ConnectAndSyncAsync(showToast: showToast);
        }
        catch (Exception ex)
        {
            HandleNetworkFailure(ex, notifyToast: true);
        }
    }

    public void SetLocalDevMode(bool enabled)
    {
        if (_localDevMode == enabled) return;
        _localDevMode = enabled;
        _tokenStore.SaveLocalDevMode(enabled);
        if (_localServer is not null) _localServer.Controller.DevMode = enabled;
        OnPropertyChanged(nameof(LocalDevMode));
        ShowToast(enabled
            ? L.Pick("已开启本机开发者模式（允许核心源码热同步）", "Local Dev Mode enabled (core source sync allowed).")
            : L.Pick("已关闭本机开发者模式", "Local Dev Mode disabled."));
    }

    public void ImportDriveOAuthJson(string rawJson)
    {
        try
        {
            if (_localServer is not null)
            {
                _localServer.Controller.Google.SaveDriveOAuthFromJson(rawJson);
            }
            else
            {
                using var google = new LocalGoogleAndDrive(_localStore);
                google.SaveDriveOAuthFromJson(rawJson);
            }
            LocalOAuthJsonInput = "";
            OnPropertyChanged(nameof(HasLocalDriveOAuth));
            OnPropertyChanged(nameof(LocalDriveOAuthBadge));
            ShowToast(L.Pick("Google Drive OAuth 客户端配置已加密保存，现在可以开始 Google 授权啦", "Google Drive OAuth config encrypted & saved. Ready to authorize Google!"));
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), isError: true);
        }
    }

    public void SaveDriveOAuthManual(string clientId, string clientSecret)
    {
        try
        {
            if (_localServer is not null)
            {
                _localServer.Controller.Google.SaveDriveOAuthManual(clientId, clientSecret);
            }
            else
            {
                using var google = new LocalGoogleAndDrive(_localStore);
                google.SaveDriveOAuthManual(clientId, clientSecret);
            }
            LocalOAuthClientIdInput = "";
            OnPropertyChanged(nameof(HasLocalDriveOAuth));
            OnPropertyChanged(nameof(LocalDriveOAuthBadge));
            ShowToast(L.Pick("Google Drive OAuth 凭据已加密保存", "Google Drive OAuth credentials encrypted & saved."));
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), isError: true);
        }
    }

    public void ClearDriveOAuth()
    {
        if (_localServer is not null) _localServer.Controller.Google.ClearDriveOAuth();
        else _localStore.Remove("drive-oauth.json");
        OnPropertyChanged(nameof(HasLocalDriveOAuth));
        OnPropertyChanged(nameof(LocalDriveOAuthBadge));
        ShowToast(L.Pick("已清除本机 Google Drive OAuth 配置", "Local Google Drive OAuth config cleared."));
    }

    public string? GetLocalAgentEnvBlock()
    {
        if (_localServer is null) return null;
        return $"XICOLAB_SERVER={_localServer.BaseUrl}\nXICOLAB_TOKEN={_localServer.Token}";
    }

    public async Task SaveConnectionAndConnectAsync(string? newToken)
    {
        if (!ServerOriginValidator.TryValidateOrigin(ServerUrlInput, out var origin, out var err) || origin is null)
        {
            ConnectionError = err;
            ShowToast(err ?? L.Pick("服务地址无效", "Invalid server URL"), isError: true);
            return;
        }
        string? token;
        if (!string.IsNullOrWhiteSpace(newToken))
        {
            if (!ServerOriginValidator.IsValidToken(newToken))
            {
                ConnectionError = L.Pick("配对令牌需为 32–128 位字母、数字、下划线或短横线", "Token must be 32–128 URL-safe characters.");
                ShowToast(ConnectionError, isError: true);
                return;
            }
            _tokenStore.SaveToken(newToken);
            token = newToken.Trim();
        }
        else
        {
            token = _tokenStore.LoadToken();
        }
        if (token is null)
        {
            ConnectionError = L.Pick("请输入配对令牌", "Please enter your pairing token.");
            ShowToast(ConnectionError, isError: true);
            return;
        }

        _tokenStore.SaveServerUrl(origin.ToString());
        ServerUrlInput = origin.ToString().TrimEnd('/');
        HasSavedToken = true;
        ConnectionError = null;
        _client?.Dispose();
        _client = new XIcolabClient(token, origin);
        await ConnectAndSyncAsync(showToast: true);
    }

    public void ClearSavedToken()
    {
        CancelAndDispose(ref _pollCts);
        _tokenStore.ClearToken();
        _client?.Dispose();
        _client = null;
        HasSavedToken = false;
        IsConnected = false;
        IsDisconnected = false;
        ControlRttMs = null;
        Workbench = null;
        ShowToast(L.Pick("已清除本地配对令牌", "Pairing token cleared."));
    }

    public async Task PingAsync()
    {
        var client = _client;
        if (client is null) { ShowToast(L.Pick("请先连接控制端", "Connect to your controller first."), true); return; }
        try
        {
            var rtt = await client.LatencyMillisecondsAsync();
            if (!ReferenceEquals(_client, client)) return;
            ControlRttMs = rtt;
            IsConnected = true;
            IsDisconnected = false;
            ConnectionError = null;
            ShowToast(L.Pick($"连接正常 · {rtt:F1} ms", $"Connected · {rtt:F1} ms"));
        }
        catch (Exception ex)
        {
            if (ReferenceEquals(_client, client))
                HandleNetworkFailure(ex, notifyToast: true);
        }
    }

    private async Task ConnectAndSyncAsync(bool showToast)
    {
        var client = _client;
        if (client is null) return;
        try
        {
            var rtt = await client.LatencyMillisecondsAsync();
            var capsJson = await client.CapabilitiesAsync();
            var stateJson = await client.StateAsync();
            if (!ReferenceEquals(_client, client)) return;
            ControlRttMs = rtt;
            Capabilities = CapabilitiesModel.FromJson(capsJson);
            Snapshot = ControlSnapshotModel.FromJson(stateJson);
            IsConnected = true;
            IsDisconnected = false;
            ConnectionError = null;

            SyncCollectionsFromSnapshot();
            if (!MappingsDirty) LoadMappingsIntoDraft(Snapshot.Mappings);
            IdleMinutes = ActiveSession.IdleMinutes;
            RunningIdleDraft = ActiveSession.IdleMinutes;
            MaxRuntimeMinutes = ActiveSession.MaxRuntimeMinutes;

            await RefreshEventsAsync();
            if (showToast) ShowToast(L.Pick($"已连接 · {rtt:F1} ms", $"Connected · {rtt:F1} ms"));
            StartAdaptivePolling();
        }
        catch (Exception ex)
        {
            if (ReferenceEquals(_client, client))
                HandleNetworkFailure(ex, notifyToast: showToast);
        }
    }

    public async Task RefreshStateAsync(bool silent = false)
    {
        var client = _client;
        if (client is null) return;
        try
        {
            var prevPhase = ActiveSession.Phase;
            try
            {
                var rtt = await client.LatencyMillisecondsAsync();
                if (ReferenceEquals(_client, client)) ControlRttMs = rtt;
            }
            catch { /* ignore */ }
            var stateJson = await client.StateAsync();
            if (!ReferenceEquals(_client, client)) return;
            var updated = ControlSnapshotModel.FromJson(stateJson);
            Snapshot = updated;
            IsConnected = true;
            IsDisconnected = false;
            ConnectionError = null;
            if (!MappingsDirty) LoadMappingsIntoDraft(updated.Mappings);

            SyncWorkbenchForSelectedSession();
            if (prevPhase != SessionPhase.Running && ActiveSession.Phase == SessionPhase.Running)
                ShowToast(ActiveSession.IsCpuDownloadOnly
                    ? L.Pick("无卡下载模式已就绪，可以开始下载模型了～", "CPU Download Mode is ready!")
                    : L.Pick("ComfyUI 已就绪，可以切到画布开始创作啦～", "ComfyUI is ready! Open the Canvas tab."));
            else if (!silent)
                ShowToast(L.Pick("状态已刷新", "Status updated."));
        }
        catch (Exception ex)
        {
            if (ReferenceEquals(_client, client))
                HandleNetworkFailure(ex, notifyToast: !silent);
        }
    }

    private void StartAdaptivePolling()
    {
        CancelAndDispose(ref _pollCts);
        var cts = new CancellationTokenSource();
        var token = cts.Token;
        _pollCts = cts;
        _ = Task.Run(async () =>
        {
            while (!token.IsCancellationRequested)
            {
                var client = _client;
                if (client is null) break;
                bool fast = Snapshot.HasAnyActiveSession
                    || Snapshot.Sessions.Any(s => s.HasRunningDownload)
                    || Snapshot.PluginDeploy?.IsActive == true;
                try { await Task.Delay(fast ? 3000 : 15000, token); }
                catch (OperationCanceledException) { break; }
                client = _client;
                if (token.IsCancellationRequested || client is null) break;

                try
                {
                    var stateJson = await client.StateAsync(token);
                    var updated = ControlSnapshotModel.FromJson(stateJson);
                    var dispatcher = Application.Current?.Dispatcher;
                    if (dispatcher is not null && !token.IsCancellationRequested)
                    {
                        await dispatcher.InvokeAsync(() =>
                        {
                            if (token.IsCancellationRequested || !ReferenceEquals(_client, client)) return;
                            var prevPhase = ActiveSession.Phase;
                            Snapshot = updated;
                            IsConnected = true;
                            IsDisconnected = false;
                            ConnectionError = null;
                            if (!MappingsDirty) LoadMappingsIntoDraft(updated.Mappings);
                            SyncWorkbenchForSelectedSession();
                            if (prevPhase != SessionPhase.Running && ActiveSession.Phase == SessionPhase.Running)
                                ShowToast(ActiveSession.IsCpuDownloadOnly
                                    ? L.Pick("无卡下载模式已就绪", "CPU Download Mode ready")
                                    : L.Pick("ComfyUI 画布已就绪", "ComfyUI Canvas ready"));
                        });
                    }
                }
                catch (OperationCanceledException) { break; }
                catch (Exception ex)
                {
                    var dispatcher = Application.Current?.Dispatcher;
                    if (dispatcher is not null && !token.IsCancellationRequested)
                    {
                        try
                        {
                            await dispatcher.InvokeAsync(() =>
                            {
                                if (!token.IsCancellationRequested && ReferenceEquals(_client, client))
                                    HandleNetworkFailure(ex, notifyToast: false);
                            });
                        }
                        catch (OperationCanceledException) { break; }
                    }
                }
            }
        }, token);
    }

    public async Task RefreshUsageAsync()
    {
        var client = _client;
        if (client is null) return;
        try
        {
            var json = await client.UsageAsync();
            if (!ReferenceEquals(_client, client)) return;
            var usage = UsageMetricsModel.FromJson(json);
            Snapshot = Snapshot with { Usage = usage };
            ShowToast(L.Pick("余额已刷新", "Balance refreshed."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public bool HasLocalClearedLogs => !string.IsNullOrWhiteSpace(_logsClearedBefore);

    public async Task RefreshEventsAsync()
    {
        var client = _client;
        if (client is null) return;
        try
        {
            var json = await client.EventsAsync(EventsLimit);
            if (!ReferenceEquals(_client, client)) return;
            _allFetchedEvents.Clear();
            if (json.TryGetProperty("items", out var items) && items.ValueKind == System.Text.Json.JsonValueKind.Array)
            {
                foreach (var ev in items.EnumerateArray().Select(ControlEventModel.FromJson).Reverse())
                    _allFetchedEvents.Add(ev);
            }
            ApplyLocalEventFilter();
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public void ClearLogsLocal()
    {
        var newest = _allFetchedEvents.FirstOrDefault()?.At;
        _logsClearedBefore = !string.IsNullOrWhiteSpace(newest) ? newest : DateTimeOffset.UtcNow.ToString("O");
        _tokenStore.SaveLogsClearedBefore(_logsClearedBefore);
        ApplyLocalEventFilter();
        OnPropertyChanged(nameof(HasLocalClearedLogs));
        ShowToast(L.Pick("已清理本机显示的日志", "Logs cleared on this device."));
    }

    public void RestoreClearedLogsLocal()
    {
        _logsClearedBefore = null;
        _tokenStore.SaveLogsClearedBefore(null);
        ApplyLocalEventFilter();
        OnPropertyChanged(nameof(HasLocalClearedLogs));
        ShowToast(L.Pick("已恢复显示日志", "Logs restored."));
    }

    private void ApplyLocalEventFilter()
    {
        Events.Clear();
        foreach (var ev in _allFetchedEvents)
        {
            if (!string.IsNullOrWhiteSpace(_logsClearedBefore) &&
                string.CompareOrdinal(ev.At, _logsClearedBefore) <= 0)
                continue;
            Events.Add(ev);
        }
    }

    // -------------------------------------------------------------------------
    // Google OAuth & Secrets
    // -------------------------------------------------------------------------

    public async Task BeginGoogleLoginAsync()
    {
        var client = _client;
        if (client is null) { ShowToast(L.Pick("请先连接控制端", "Connect to controller first."), true); return; }
        if (Snapshot.HasAnyActiveSession) { ShowToast(L.Pick("请先停止全部运行中的实例再更换账号", "Stop active instances before changing Google account."), true); return; }
        try
        {
            var res = await client.BeginLoginAsync();
            if (!ReferenceEquals(_client, client)) return;
            _loginId = JsonRead.NullableString(res, "id");
            _loginStep = JsonRead.NullableString(res, "step") ?? "drive";
            _loginDriveUrl = JsonRead.NullableString(res, "url");
            _loginColabUrl = null;
            LoginDriveCallbackUrl = "";
            LoginOneTimeCode = "";
            NotifyLoginProps();
            if (!string.IsNullOrWhiteSpace(_loginDriveUrl)) OpenExternalUrl(_loginDriveUrl);
            StartLoginProgressPolling();
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public void OpenCurrentLoginBrowserUrl()
    {
        var url = _loginStep == "colab" ? _loginColabUrl : _loginDriveUrl;
        if (!string.IsNullOrWhiteSpace(url)) OpenExternalUrl(url);
    }

    public async Task PollLoginProgressOnceAsync()
    {
        var client = _client;
        var loginId = _loginId;
        if (client is null || string.IsNullOrWhiteSpace(loginId)) return;
        try
        {
            var res = await client.LoginProgressAsync(loginId);
            if (!ReferenceEquals(_client, client)) return;
            _loginStep = JsonRead.NullableString(res, "step") ?? "drive";
            _loginColabUrl = _loginStep == "colab" ? JsonRead.NullableString(res, "url") : null;
            NotifyLoginProps();
            if (_loginStep == "colab")
            {
                CancelAndDispose(ref _loginPollCts);
                ShowToast(L.Pick("Drive 授权完成，请继续第 2 步 Colab 授权", "Drive authorized! Continue with Step 2 (Colab)."));
            }
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task SubmitDriveCallbackAsync()
    {
        var client = _client;
        var loginId = _loginId;
        if (client is null || string.IsNullOrWhiteSpace(loginId)) return;
        var callbackUrl = LoginDriveCallbackUrl.Trim();
        if (callbackUrl.Length < 8)
        {
            ShowToast(L.Pick("请从浏览器地址栏复制并粘贴完整回调链接", "Paste the full callback URL from your browser address bar."), true);
            return;
        }
        try
        {
            var res = await client.SubmitDriveCallbackAsync(loginId, callbackUrl);
            if (!ReferenceEquals(_client, client)) return;
            _loginStep = JsonRead.NullableString(res, "step") ?? "colab";
            _loginColabUrl = _loginStep == "colab" ? JsonRead.NullableString(res, "url") : null;
            if (_loginStep == "colab")
            {
                CancelAndDispose(ref _loginPollCts);
                LoginDriveCallbackUrl = "";
                NotifyLoginProps();
                ShowToast(L.Pick("Drive 授权完成，请继续第 2 步 Colab 授权", "Drive authorized! Continue with Step 2 (Colab)."));
                if (!string.IsNullOrWhiteSpace(_loginColabUrl)) OpenExternalUrl(_loginColabUrl);
            }
            else
            {
                NotifyLoginProps();
            }
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task CompleteGoogleLoginAsync()
    {
        var client = _client;
        var loginId = _loginId;
        if (client is null || string.IsNullOrWhiteSpace(loginId)) return;
        var code = LoginOneTimeCode.Trim();
        if (code.Length < 8) { ShowToast(L.Pick("请粘贴授权码", "Please paste the authorization code."), true); return; }
        try
        {
            var res = await client.CompleteLoginAsync(loginId, code);
            if (!ReferenceEquals(_client, client)) return;
            var accounts = GoogleAccountsModel.FromJson(res);
            CancelAndDispose(ref _loginPollCts);
            _loginId = null; _loginStep = null; _loginDriveUrl = null; _loginColabUrl = null;
            LoginOneTimeCode = "";
            Preflight = null;
            Snapshot = Snapshot with { Google = accounts };
            NotifyLoginProps();
            ShowToast(L.Pick("Google 双步授权已完成", "Google authorization completed."));
            await RefreshStateAsync(silent: true);
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public void CancelGoogleLogin()
    {
        CancelAndDispose(ref _loginPollCts);
        _loginId = null; _loginStep = null; _loginDriveUrl = null; _loginColabUrl = null;
        LoginDriveCallbackUrl = "";
        LoginOneTimeCode = "";
        NotifyLoginProps();
    }

    private void StartLoginProgressPolling()
    {
        CancelAndDispose(ref _loginPollCts);
        var cts = new CancellationTokenSource();
        var token = cts.Token;
        _loginPollCts = cts;
        var activeId = _loginId;
        _ = Task.Run(async () =>
        {
            while (!token.IsCancellationRequested && !string.IsNullOrWhiteSpace(activeId))
            {
                try { await Task.Delay(2200, token); } catch (OperationCanceledException) { break; }
                var client = _client;
                if (token.IsCancellationRequested || client is null) break;
                try
                {
                    var res = await client.LoginProgressAsync(activeId, token);
                    var step = JsonRead.NullableString(res, "step") ?? "drive";
                    var colabUrl = step == "colab" ? JsonRead.NullableString(res, "url") : null;
                    var dispatcher = Application.Current?.Dispatcher;
                    if (dispatcher is not null && !token.IsCancellationRequested)
                    {
                        await dispatcher.InvokeAsync(() =>
                        {
                            if (token.IsCancellationRequested || !ReferenceEquals(_client, client)) return;
                            _loginStep = step;
                            _loginColabUrl = colabUrl;
                            NotifyLoginProps();
                        });
                    }
                    if (step != "drive") break;
                }
                catch { break; }
            }
        }, token);
    }

    public async Task SaveSecretsAsync(string? civitaiKey, bool clearCivitai, string? hfToken, bool clearHf)
    {
        var client = _client;
        if (client is null) return;
        if (!string.IsNullOrEmpty(civitaiKey) && !RequestValidation.IsPrintableAsciiSecret(civitaiKey))
        {
            ShowToast(L.Pick("Civitai 密钥不能包含空格或非法字符", "Civitai API key cannot contain spaces."), true);
            return;
        }
        if (!string.IsNullOrEmpty(hfToken) && !RequestValidation.IsPrintableAsciiSecret(hfToken))
        {
            ShowToast(L.Pick("Hugging Face Token 不能包含空格或非法字符", "Hugging Face token cannot contain spaces."), true);
            return;
        }
        var payload = new Dictionary<string, object?>();
        if (clearCivitai) payload["civitai_key"] = null;
        else if (!string.IsNullOrEmpty(civitaiKey)) payload["civitai_key"] = civitaiKey;
        if (clearHf) payload["huggingface_token"] = null;
        else if (!string.IsNullOrEmpty(hfToken)) payload["huggingface_token"] = hfToken;
        if (payload.Count == 0) return;

        try
        {
            var res = await client.SaveSecretsAsync(payload);
            if (!ReferenceEquals(_client, client)) return;
            Snapshot = Snapshot with { SecretsConfigured = SecretsStatusModel.FromJson(res) };
            OnPropertyChanged(nameof(ShowQuickCivitaiKeyPrompt));
            ShowToast(L.Pick("密钥已更新", "Credentials updated."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    // -------------------------------------------------------------------------
    // Drive Browser, Mappings & Preflight
    // -------------------------------------------------------------------------

    public async Task BrowseDriveAsync(string parentId, string? pushName = null, bool resetStack = false, string? page = null)
    {
        var client = _client;
        if (client is null) return;
        try
        {
            DriveError = null;
            var res = await client.DriveFoldersAsync(parentId, page);
            if (!ReferenceEquals(_client, client)) return;
            if (resetStack)
            {
                DriveBreadcrumbs.Clear();
                DriveBreadcrumbs.Add(new DriveBreadcrumbModel("root", L.Pick("我的云端硬盘", "My Drive")));
            }
            else if (!string.IsNullOrWhiteSpace(pushName))
            {
                DriveBreadcrumbs.Add(new DriveBreadcrumbModel(parentId, pushName));
            }
            if (page is null) DriveItems.Clear();
            if (res.TryGetProperty("items", out var arr) && arr.ValueKind == System.Text.Json.JsonValueKind.Array)
            {
                foreach (var it in arr.EnumerateArray())
                {
                    DriveItems.Add(new DriveFolderItemModel(
                        JsonRead.NullableString(it, "id") ?? "",
                        JsonRead.NullableString(it, "name") ?? "(Unnamed)",
                        JsonRead.Bool(it, "writable")));
                }
            }
            _driveNextPage = JsonRead.NullableString(res, "next_page");
            OnPropertyChanged(nameof(HasMoreDrivePages));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            DriveError = FormatError(ex);
        }
    }

    public async Task NavigateDriveBreadcrumbAsync(DriveBreadcrumbModel crumb)
    {
        var idx = DriveBreadcrumbs.IndexOf(crumb);
        if (idx < 0) return;
        while (DriveBreadcrumbs.Count > idx + 1) DriveBreadcrumbs.RemoveAt(DriveBreadcrumbs.Count - 1);
        await BrowseDriveAsync(crumb.Id, resetStack: false);
    }

    public async Task LoadMoreDriveAsync()
    {
        if (string.IsNullOrWhiteSpace(_driveNextPage)) return;
        var parent = DriveBreadcrumbs.LastOrDefault()?.Id ?? "root";
        await BrowseDriveAsync(parent, page: _driveNextPage);
    }

    public void ApplyStandardPreset()
    {
        if (!RequestValidation.IsValidFolderId(PresetRootId))
        {
            ShowToast(L.Pick("请先选择或输入有效的根目录 ID", "Please enter or pick a valid root folder ID."), true);
            return;
        }
        LoadMappingsIntoDraft(MappingsModel.CreateStandardPreset(PresetRootId));
        MappingsDirty = true;
        ShowToast(L.Pick("已套用目录模板，请点击保存", "Preset applied. Click Save Mappings to confirm."));
    }

    public void AddOrUpdateMapping()
    {
        if (string.IsNullOrWhiteSpace(EditCategory) || !RequestValidation.IsValidFolderId(EditFolderId))
        {
            ShowToast(L.Pick("请选择分类并填写有效的文件夹 ID", "Select a category and valid folder ID."), true);
            return;
        }
        if (!RequestValidation.IsValidRelativePath(EditRelative))
        {
            ShowToast(L.Pick("子目录路径格式无效", "Invalid subfolder path."), true);
            return;
        }
        _mappingsDraft.Folders[EditCategory] = new FolderBindingModel
        {
            Category = EditCategory,
            FolderId = EditFolderId.Trim(),
            Relative = EditRelative.Trim()
        };
        MappingsDirty = true;
        RebuildMappingList();
    }

    public void RemoveMapping(string category)
    {
        if (_mappingsDraft.Folders.Remove(category))
        {
            MappingsDirty = true;
            RebuildMappingList();
        }
    }

    public void SelectFolderForMapping(string folderId)
    {
        EditFolderId = folderId;
        EditRelative = "";
        if (string.IsNullOrWhiteSpace(PresetRootId)) PresetRootId = folderId;
        ShowToast(L.Pick("已选中文件夹", "Folder selected."));
    }

    public async Task SaveMappingsAsync()
    {
        var client = _client;
        if (client is null) return;
        if (Snapshot.HasAnyActiveSession) { ShowToast(L.Pick("请先停止运行中的实例再修改目录", "Stop active instances before saving mappings."), true); return; }
        SyncRequiredModelsFromText();
        var err = RequestValidation.ValidateMappings(_mappingsDraft);
        if (err is not null) { ShowToast(err, true); return; }
        try
        {
            var saved = await client.SaveMappingsAsync(_mappingsDraft.ToRequestPayload());
            if (!ReferenceEquals(_client, client)) return;
            var model = MappingsModel.FromJson(saved);
            Snapshot = Snapshot with { Mappings = model };
            LoadMappingsIntoDraft(model);
            MappingsDirty = false;
            Preflight = null;
            ShowToast(L.Pick("目录配置已保存", "Folder mappings saved."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task RunPreflightAsync()
    {
        var client = _client;
        if (client is null) return;
        if (MappingsDirty) { ShowToast(L.Pick("请先保存目录配置", "Save mappings first."), true); return; }
        try
        {
            var res = await client.PreflightAsync();
            if (!ReferenceEquals(_client, client)) return;
            Preflight = PreflightResultModel.FromJson(res);
            ShowToast(Preflight.Ok
                ? L.Pick("网盘目录检查通过！", "Drive check passed!")
                : L.Pick($"发现 {Preflight.Errors.Count} 处目录问题", $"Found {Preflight.Errors.Count} folder issue(s)."), !Preflight.Ok);
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    // -------------------------------------------------------------------------
    // Multi-Card Session Lifecycle & Workbench
    // -------------------------------------------------------------------------

    public async Task StartSessionAsync(string? gpuOverride = null)
    {
        var client = _client;
        if (client is null) return;
        if (!CanLaunchSession)
        {
            ShowToast(L.Pick($"同时最多运行 {Capabilities.MaxParallelSessions} 台实例", $"Up to {Capabilities.MaxParallelSessions} concurrent instances allowed."), true);
            return;
        }
        var targetGpu = gpuOverride ?? SelectedGpu;
        try
        {
            var payload = new Dictionary<string, object?>
            {
                ["gpu"] = targetGpu,
                ["high_memory"] = HighMemory,
                ["idle_minutes"] = IdleMinutes,
                ["max_runtime_minutes"] = MaxRuntimeMinutes
            };
            if (Preflight is not null && Preflight.IsValid() && !string.IsNullOrWhiteSpace(Preflight.Id))
                payload["preflight_id"] = Preflight.Id;

            var res = await client.StartAsync(payload);
            if (!ReferenceEquals(_client, client)) return;
            var created = SessionModel.FromJson(res);
            var list = new List<SessionModel> { created };
            list.AddRange(Snapshot.Sessions.Where(s => s.Id != created.Id));
            Snapshot = Snapshot with { Session = created, Sessions = list };
            SelectedSessionId = created.Id;
            Preflight = null;
            ShowToast(targetGpu == "CPU"
                ? L.Pick("正在启动无卡下载实例（CPU）…", "Launching CPU Download Mode...")
                : L.Pick($"正在启动 {targetGpu} 实例…", $"Launching {targetGpu} instance..."));
            StartAdaptivePolling();
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
            await RefreshStateAsync(silent: true);
        }
    }

    public async Task UpdateRunningIdleAsync()
    {
        var client = _client;
        var sid = ActiveSession.Id;
        if (client is null || !IsSessionRunning || string.IsNullOrWhiteSpace(sid)) return;
        try
        {
            var res = await client.SetIdleAsync(RunningIdleDraft, sid);
            if (!ReferenceEquals(_client, client)) return;
            var updated = SessionModel.FromJson(res);
            ReplaceSessionInSnapshot(updated);
            ShowToast(L.Pick($"空闲自动关机已更新为 {updated.IdleMinutes} 分钟", $"Idle timeout updated to {updated.IdleMinutes} min."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task StopSessionAsync(string? sessionId = null)
    {
        var client = _client;
        if (client is null) return;
        var sid = sessionId ?? ActiveSession.Id;
        if (string.IsNullOrWhiteSpace(sid)) return;
        try
        {
            var res = await client.StopAsync(sid);
            if (!ReferenceEquals(_client, client)) return;
            if (sid == ActiveSession.Id)
            {
                Workbench = null;
                WorkbenchFullscreen = false;
            }
            ReplaceSessionInSnapshot(SessionModel.FromJson(res));
            ShowToast(L.Pick("正在停止并释放实例…", "Stopping and releasing instance..."));
            StartAdaptivePolling();
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
            await RefreshStateAsync(silent: true);
        }
    }

    public async Task DismissSessionAsync(string sessionId)
    {
        var client = _client;
        if (client is null || string.IsNullOrWhiteSpace(sessionId)) return;
        try
        {
            await client.DismissSessionAsync(sessionId);
            if (!ReferenceEquals(_client, client)) return;
            var remaining = Snapshot.Sessions.Where(s => s.Id != sessionId).ToList();
            Snapshot = Snapshot with { Sessions = remaining, Session = remaining.FirstOrDefault() ?? SessionModel.Idle };
            if (_selectedSessionId == sessionId)
                SelectedSessionId = remaining.FirstOrDefault()?.Id;
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    private void ReplaceSessionInSnapshot(SessionModel updated)
    {
        var list = Snapshot.Sessions.Select(s => s.Id == updated.Id ? updated : s).ToList();
        if (list.All(s => s.Id != updated.Id)) list.Insert(0, updated);
        Snapshot = Snapshot with { Session = updated, Sessions = list };
    }

    public async Task LoadWorkbenchAsync()
    {
        var client = _client;
        var sid = ActiveSession.Id;
        if (client is null || !IsWorkbenchReady || string.IsNullOrWhiteSpace(sid)) return;
        try
        {
            var creds = await client.WorkbenchAsync(sid);
            if (ReferenceEquals(_client, client)) Workbench = creds;
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public void OpenWorkbenchInExternalBrowser()
    {
        if (Workbench is null) return;
        OpenExternalUrl(Workbench.Url.ToString());
    }

    public void CopyWorkbenchPassword()
    {
        if (Workbench is null) return;
        try
        {
            Clipboard.SetText(Workbench.Password);
            ShowToast(L.Pick($"已复制密码（账号：{Workbench.Username}）", $"Password copied (user: {Workbench.Username})"));
        }
        catch
        {
            ShowToast(L.Pick("剪贴板暂时被占用，请重试", "Clipboard is temporarily busy. Please try again."), isError: true);
        }
    }

    // -------------------------------------------------------------------------
    // Simplified 1-Paste Model Download & Feedback
    // -------------------------------------------------------------------------

    public async Task SubmitDownloadAsync()
    {
        var client = _client;
        if (client is null) return;
        var targetSid = ActiveSession.Id;
        if (!IsSessionRunning || string.IsNullOrWhiteSpace(targetSid))
        {
            ShowToast(L.Pick("请先启动一台实例（可选择无卡 CPU 模式）", "Start an instance first (CPU mode works great for downloads)."), true);
            return;
        }
        if (ActiveSession.HasRunningDownload)
        {
            ShowToast(L.Pick("当前实例正在下载中，完成后可提交下一个", "A download is already running on this instance."), true);
            return;
        }
        if (IsSubmittingDownload) return;

        var rawLink = DownloadUrlInput.Trim();
        var parsed = DownloadLinkParser.Inspect(rawLink);
        if (!parsed.IsValid)
        {
            ShowToast(string.IsNullOrWhiteSpace(parsed.BadgeText)
                ? L.Pick("请先粘贴模型链接", "Please paste a model link first.")
                : parsed.BadgeText, true);
            return;
        }
        if (string.IsNullOrWhiteSpace(DownloadTarget))
        {
            ShowToast(L.Pick("请选择保存分类", "Please select a target category."), true);
            return;
        }

        var filename = RequestValidation.CompleteModelFilename(DownloadFilename, DownloadFormat);
        if (!RequestValidation.IsValidDownloadName(filename))
        {
            ShowToast(L.Pick("自定义文件名格式不正确", "Invalid custom filename."), true);
            return;
        }
        if (!string.IsNullOrWhiteSpace(DownloadSha256) && !RequestValidation.IsValidSha256(DownloadSha256))
        {
            ShowToast(L.Pick("SHA-256 须为 64 位十六进制字符", "SHA-256 must be 64 hex characters."), true);
            return;
        }

        var payload = new Dictionary<string, object?>
        {
            ["source"] = "auto",
            ["target"] = DownloadTarget.Trim(),
            ["url"] = rawLink,
        };
        if (filename.Length > 0) payload["filename"] = filename;
        if (DownloadFormat is not ("auto" or "自动")) payload["file_format"] = DownloadFormat;
        if (!string.IsNullOrWhiteSpace(DownloadSha256)) payload["sha256"] = DownloadSha256.Trim().ToLowerInvariant();
        if (!string.IsNullOrWhiteSpace(DownloadFileId))
        {
            if (!long.TryParse(DownloadFileId.Trim(), out var fid) || fid <= 0)
            {
                ShowToast(L.Pick("Civitai 文件 ID 须为正整数", "File ID must be a positive number."), true);
                return;
            }
            payload["file_id"] = fid;
        }

        IsSubmittingDownload = true;
        try
        {
            await client.DownloadAsync(payload, targetSid);
            if (!ReferenceEquals(_client, client)) return;
            DownloadUrlInput = "";
            DownloadFilename = "";
            DownloadFileId = "";
            DownloadSha256 = "";
            ShowToast(L.Pick("下载任务已开始，云端正在直写网盘…", "Download started! Streaming straight to Drive..."));
            await RefreshStateAsync(silent: true);
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
            await RefreshStateAsync(silent: true);
        }
        finally { IsSubmittingDownload = false; }
    }

    public async Task SubmitFeedbackAsync()
    {
        var client = _client;
        if (client is null) return;
        if (string.IsNullOrWhiteSpace(FeedbackText)) { ShowToast(L.Pick("请输入反馈内容", "Please enter your message."), true); return; }
        var cat = string.IsNullOrWhiteSpace(FeedbackCategory) ? "general" : FeedbackCategory.Trim();
        if (!RequestValidation.IsValidSlug(cat)) return;
        var text = FeedbackText.Trim();
        try
        {
            var res = await client.FeedbackAsync(text, cat);
            if (!ReferenceEquals(_client, client)) return;
            var receipt = new ArchiveReceiptModel(
                JsonRead.NullableString(res, "id") ?? "",
                JsonRead.NullableString(res, "state") ?? "queued_for_drive",
                JsonRead.NullableString(res, "saved_at"),
                cat,
                text[..Math.Min(60, text.Length)]);
            ArchiveReceipts.Insert(0, receipt);
            FeedbackText = "";
            ShowToast(L.Pick("反馈已提交", "Feedback sent."));
            if (!receipt.IsTerminal) StartArchivePolling();
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    private void StartArchivePolling()
    {
        CancelAndDispose(ref _archivePollCts);
        var cts = new CancellationTokenSource();
        var token = cts.Token;
        _archivePollCts = cts;
        _ = Task.Run(async () =>
        {
            for (int round = 0; round < 25 && !token.IsCancellationRequested; round++)
            {
                var client = _client;
                if (client is null) break;
                var dispatcher = Application.Current?.Dispatcher;
                if (dispatcher is null) break;
                List<ArchiveReceiptModel> pending;
                try
                {
                    pending = await dispatcher.InvokeAsync(() =>
                        ArchiveReceipts.Where(r => !r.IsTerminal).ToList());
                }
                catch (OperationCanceledException) { break; }
                if (pending.Count == 0) break;
                try { await Task.Delay(4000, token); } catch (OperationCanceledException) { break; }
                client = _client;
                if (token.IsCancellationRequested || client is null) break;
                foreach (var rec in pending)
                {
                    if (token.IsCancellationRequested || !ReferenceEquals(_client, client)) break;
                    try
                    {
                        var res = await client.ArchiveAsync(rec.Id, token);
                        if (token.IsCancellationRequested || !ReferenceEquals(_client, client)) break;
                        var updated = rec with
                        {
                            State = JsonRead.NullableString(res, "state") ?? rec.State,
                            SavedAt = JsonRead.NullableString(res, "saved_at")
                        };
                        if (!token.IsCancellationRequested)
                        {
                            await dispatcher.InvokeAsync(() =>
                            {
                                if (token.IsCancellationRequested || !ReferenceEquals(_client, client)) return;
                                var idx = ArchiveReceipts.IndexOf(rec);
                                if (idx >= 0) ArchiveReceipts[idx] = updated;
                            });
                        }
                    }
                    catch (OperationCanceledException) { break; }
                    catch { /* keep polling */ }
                }
            }
        }, token);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void LoadMappingsIntoDraft(MappingsModel source)
    {
        _mappingsDraft = new MappingsModel
        {
            BundleSha256 = source.BundleSha256,
            RequirementsSha256 = source.RequirementsSha256
        };
        foreach (var kv in source.Folders)
        {
            _mappingsDraft.Folders[kv.Key] = new FolderBindingModel
            {
                Category = kv.Key,
                FolderId = kv.Value.FolderId,
                Relative = kv.Value.Relative
            };
        }
        _mappingsDraft.RequiredNodes.AddRange(source.RequiredNodes);
        foreach (var kv in source.RequiredModels)
            _mappingsDraft.RequiredModels[kv.Key] = [.. kv.Value];

        _bundleSha256Input = source.BundleSha256 ?? "";
        _requirementsSha256Input = source.RequirementsSha256 ?? "";
        _requiredNodesInput = string.Join(", ", source.RequiredNodes);
        _requiredModelsText = string.Join(Environment.NewLine,
            source.RequiredModels.OrderBy(k => k.Key).SelectMany(kv => kv.Value.Select(f => $"{kv.Key}:{f}")));

        OnPropertyChanged(nameof(BundleSha256Input));
        OnPropertyChanged(nameof(RequirementsSha256Input));
        OnPropertyChanged(nameof(RequiredNodesInput));
        OnPropertyChanged(nameof(RequiredModelsText));
        RebuildMappingList();
    }

    private void SyncRequiredModelsFromText()
    {
        _mappingsDraft.RequiredModels.Clear();
        foreach (var raw in RequiredModelsText.Split(['\r', '\n'], StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            var sep = raw.IndexOf(':');
            if (sep <= 0 || sep >= raw.Length - 1) continue;
            var cat = raw[..sep].Trim();
            var file = raw[(sep + 1)..].Trim();
            if (!_mappingsDraft.RequiredModels.TryGetValue(cat, out var list))
            {
                list = [];
                _mappingsDraft.RequiredModels[cat] = list;
            }
            if (!list.Contains(file, StringComparer.Ordinal)) list.Add(file);
        }
    }

    private void RebuildMappingList()
    {
        MappingItems.Clear();
        foreach (var kv in _mappingsDraft.Folders.OrderBy(k => k.Key, StringComparer.Ordinal))
        {
            var item = kv.Value;
            if (Preflight is not null)
            {
                if (Preflight.Errors.TryGetValue(kv.Key, out var err))
                {
                    item.HasPreflightError = true;
                    item.PreflightNote = PhaseHelpers.FriendlyError(null, err);
                }
                else if (Preflight.Folders.TryGetValue(kv.Key, out var rf))
                {
                    item.HasPreflightError = false;
                    item.PreflightNote = L.Pick(
                        $"已确认：{rf.Name} ({(rf.Writable ? "可写" : "只读")})",
                        $"OK: {rf.Name} ({(rf.Writable ? "writable" : "read-only")})");
                }
            }
            MappingItems.Add(item);
        }
    }

    private void SyncCollectionsFromSnapshot()
    {
        GpuChoices.Clear();
        foreach (var g in Capabilities.GpuChoices) GpuChoices.Add(g);
        if (!GpuChoices.Contains(SelectedGpu) && GpuChoices.Count > 0)
            SelectedGpu = GpuChoices.Contains("L4") ? "L4" : GpuChoices[0];

        AllMappingCategories.Clear();
        foreach (var fixedCat in new[] { "logs", "bundle", "workflows", "input", "output" })
            AllMappingCategories.Add(fixedCat);
        foreach (var m in Capabilities.ModelCategories)
            AllMappingCategories.Add(m);

        RefreshWritableTargets();
    }

    private void RefreshWritableTargets()
    {
        var modelSet = Capabilities.ModelCategories.ToHashSet(StringComparer.Ordinal);
        List<string> candidates = [];
        if (Preflight is not null)
            candidates = Preflight.Folders.Where(kv => modelSet.Contains(kv.Key) && kv.Value.Writable).Select(kv => kv.Key).OrderBy(x => x).ToList();
        if (candidates.Count == 0 && ActiveSession.Mounts.Count > 0)
            candidates = ActiveSession.Mounts.Where(modelSet.Contains).OrderBy(x => x).ToList();
        if (candidates.Count == 0)
            candidates = Snapshot.Mappings.Folders.Keys.Where(modelSet.Contains).OrderBy(x => x).ToList();
        if (candidates.Count == 0)
            candidates = [.. Capabilities.ModelCategories];

        if (WritableModelTargets.SequenceEqual(candidates)) return;
        var selected = DownloadTarget;
        WritableModelTargets.Clear();
        foreach (var c in candidates) WritableModelTargets.Add(c);
        DownloadTarget = candidates.Contains(selected) ? selected
            : candidates.Contains("loras") ? "loras" : candidates.FirstOrDefault() ?? "";
    }

    private void NotifySnapshotDerived()
    {
        DownloadTasks.Clear();
        foreach (var t in ActiveSession.Tasks.Reverse()) DownloadTasks.Add(t);
        InstalledPlugins.Clear();
        foreach (var p in Snapshot.Plugins ?? []) InstalledPlugins.Add(p);
        PluginDeployItems.Clear();
        foreach (var item in Snapshot.PluginDeploy?.Items ?? []) PluginDeployItems.Add(item);
        RefreshWritableTargets();

        foreach (var name in new[]
        {
            nameof(ActiveSession), nameof(SessionPhaseLabel), nameof(SessionDetailLabel), nameof(SessionGpuLabel),
            nameof(SessionProgress), nameof(ShowProgressBar), nameof(IsSessionActive), nameof(HasAnyActiveSession),
            nameof(IsSessionRunning), nameof(IsReleasePending), nameof(IsWorkbenchReady), nameof(IsCpuDownloadReady),
            nameof(QueueSummary), nameof(IdleSummary), nameof(MaxRuntimeSummary),
            nameof(FlushNotice), nameof(ReleaseNotice), nameof(SessionSoftNotice), nameof(SessionErrorNotice),
            nameof(MountsSummary), nameof(BalanceDisplay), nameof(BurnRateDisplay),
            nameof(ActiveAssignmentsDisplay), nameof(UsageStaleNotice),
            nameof(DriveAccountDisplay), nameof(ColabAccountDisplay),
            nameof(CivitaiSecretBadge), nameof(HfSecretBadge), nameof(ArchivePendingBadge),
            nameof(CanLaunchSession), nameof(CanSubmitDownload), nameof(DownloadButtonText),
            nameof(ShowQuickCivitaiKeyPrompt),
            nameof(HasInstalledPlugins), nameof(PluginConflictsBanner),
            nameof(HasPluginDeployJob), nameof(IsPluginDeployActive), nameof(PluginDeploySummary),
            nameof(PluginDeployBadge), nameof(PluginDeployError)
        })
        {
            OnPropertyChanged(name);
        }
    }

    // -------------------------------------------------------------------------
    // Plugins Center
    // -------------------------------------------------------------------------

    public ObservableCollection<InstalledPluginModel> InstalledPlugins { get; } = new();
    public ObservableCollection<PluginModelPreviewItem> PluginPreviewModels { get; } = new();
    public ObservableCollection<PluginDeployItemModel> PluginDeployItems { get; } = new();

    private string _pluginRepoUrlInput = "";
    public string PluginRepoUrlInput { get => _pluginRepoUrlInput; set => Set(ref _pluginRepoUrlInput, value); }

    private string _pluginRootIdInput = "";
    public string PluginRootIdInput { get => _pluginRootIdInput; set => Set(ref _pluginRootIdInput, value); }

    private bool _pluginAutoFolders = true;
    public bool PluginAutoFolders { get => _pluginAutoFolders; set => Set(ref _pluginAutoFolders, value); }

    private bool _pluginAutoCpu = true;
    public bool PluginAutoCpu { get => _pluginAutoCpu; set => Set(ref _pluginAutoCpu, value); }

    private bool _isInspectingPlugin;
    public bool IsInspectingPlugin { get => _isInspectingPlugin; private set => Set(ref _isInspectingPlugin, value); }

    private string? _pluginInspectError;
    public string? PluginInspectError { get => _pluginInspectError; private set => Set(ref _pluginInspectError, value); }

    private PluginInspectModel? _pluginPreview;
    public PluginInspectModel? PluginPreview
    {
        get => _pluginPreview;
        private set
        {
            if (Set(ref _pluginPreview, value))
            {
                OnPropertyChanged(nameof(HasPluginPreview));
                PluginPreviewModels.Clear();
                if (value is not null)
                    foreach (var m in value.Models) PluginPreviewModels.Add(m);
            }
        }
    }

    public bool HasPluginPreview => PluginPreview is not null;
    public bool HasInstalledPlugins => InstalledPlugins.Count > 0;
    public string PluginConflictsBanner => (Snapshot.PluginConflicts ?? []).Count == 0
        ? ""
        : L.Pick("已启用插件存在冲突：", "Conflicts among enabled plugins: ")
          + string.Join(" | ", (Snapshot.PluginConflicts ?? []).Select(c => c.Message));
    public bool HasPluginDeployJob => Snapshot.PluginDeploy is not null;
    public bool IsPluginDeployActive => Snapshot.PluginDeploy?.IsActive == true;
    public string PluginDeploySummary => Snapshot.PluginDeploy?.SummaryDisplay ?? "";
    public string PluginDeployBadge => Snapshot.PluginDeploy?.StateBadge ?? "";
    public string PluginDeployError => Snapshot.PluginDeploy?.Error ?? "";

    public async Task InspectPluginAsync()
    {
        var client = _client;
        if (client is null) { ShowToast(L.Pick("请先连接控制端", "Connect to your controller first."), true); return; }
        var url = PluginRepoUrlInput.Trim();
        if (string.IsNullOrWhiteSpace(url)) { ShowToast(L.Pick("请输入仓库地址或清单链接", "Enter a repository or manifest URL."), true); return; }
        IsInspectingPlugin = true;
        PluginInspectError = null;
        try
        {
            var json = await client.InspectPluginAsync(url);
            if (!ReferenceEquals(_client, client)) return;
            var preview = PluginInspectModel.FromJson(json);
            PluginPreview = preview;
            if (!string.IsNullOrWhiteSpace(preview.SharedRootId))
                PluginRootIdInput = preview.SharedRootId;
            ShowToast(L.Pick($"已解析插件：{preview.Name}", $"Inspected: {preview.Name}"));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            PluginPreview = null;
            PluginInspectError = FormatError(ex);
            ShowToast(PluginInspectError, true);
        }
        finally
        {
            IsInspectingPlugin = false;
        }
    }

    public async Task InstallPreviewPluginAsync(bool andDeploy)
    {
        var client = _client;
        var preview = PluginPreview;
        if (client is null || preview is null) return;
        var rootId = string.IsNullOrWhiteSpace(PluginRootIdInput) ? null : PluginRootIdInput.Trim();
        try
        {
            var installRes = await client.InstallPluginAsync(new
            {
                url = preview.SourceUrl,
                enabled = true,
                auto_create_folders = PluginAutoFolders,
                root_folder_id = rootId,
                sync_workflows = true
            });
            if (!ReferenceEquals(_client, client)) return;
            var pid = preview.Id;
            if (installRes.TryGetProperty("plugin", out var pObj) && pObj.TryGetProperty("id", out var idEl) && idEl.GetString() is { Length: > 0 } resolvedId)
                pid = resolvedId;
            ShowToast(L.Pick($"已导入插件「{preview.Name}」", $"Installed '{preview.Name}'."));
            if (andDeploy)
            {
                var selectedIds = PluginPreviewModels.Where(m => m.IsSelected).Select(m => m.Id).ToList();
                await client.DeployPluginAsync(pid, new
                {
                    model_ids = selectedIds,
                    sync_workflows = true,
                    auto_create_folders = PluginAutoFolders,
                    root_folder_id = rootId,
                    auto_launch_cpu = PluginAutoCpu,
                    auto_release_cpu = PluginAutoCpu
                });
                if (!ReferenceEquals(_client, client)) return;
                ShowToast(L.Pick("已启动一键下载部署任务", "One-click deploy started."));
            }
            PluginPreview = null;
            PluginRepoUrlInput = "";
            await RefreshStateAsync(silent: true);
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task TogglePluginAsync(string pluginId, bool enabled)
    {
        var client = _client;
        if (client is null) return;
        try
        {
            await client.TogglePluginAsync(pluginId, enabled);
            if (!ReferenceEquals(_client, client)) return;
            await RefreshStateAsync(silent: true);
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(enabled ? L.Pick("已启用插件", "Plugin enabled.") : L.Pick("已停用插件", "Plugin disabled."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task UpdatePluginAsync(string pluginId)
    {
        var client = _client;
        if (client is null) return;
        try
        {
            await client.UpdatePluginAsync(pluginId);
            if (!ReferenceEquals(_client, client)) return;
            await RefreshStateAsync(silent: true);
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(L.Pick("已检查并同步插件最新配置", "Plugin updated."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task DeployPluginAsync(InstalledPluginModel plugin)
    {
        var client = _client;
        if (client is null) return;
        try
        {
            await client.DeployPluginAsync(plugin.Id, new
            {
                model_ids = plugin.ModelIds,
                sync_workflows = true,
                auto_create_folders = true,
                auto_launch_cpu = true,
                auto_release_cpu = true
            });
            if (!ReferenceEquals(_client, client)) return;
            await RefreshStateAsync(silent: true);
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(L.Pick($"已开始补齐「{plugin.Name}」的缺失模型与工作流", $"Deploying '{plugin.Name}'..."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task UninstallPluginAsync(string pluginId)
    {
        var client = _client;
        if (client is null) return;
        try
        {
            await client.UninstallPluginAsync(pluginId, deleteWorkflows: false);
            if (!ReferenceEquals(_client, client)) return;
            await RefreshStateAsync(silent: true);
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(L.Pick("已卸载插件（网盘大模型已保留）", "Plugin uninstalled (Drive models kept)."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task CancelPluginJobAsync()
    {
        var client = _client;
        var jobId = Snapshot.PluginDeploy?.Id;
        if (client is null || string.IsNullOrWhiteSpace(jobId)) return;
        try
        {
            await client.CancelPluginJobAsync(jobId);
            if (!ReferenceEquals(_client, client)) return;
            await RefreshStateAsync(silent: true);
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(L.Pick("已请求取消部署任务", "Cancellation requested."));
        }
        catch (Exception ex)
        {
            if (!ReferenceEquals(_client, client)) return;
            ShowToast(FormatError(ex), true);
        }
    }

    private void NotifyLoginProps()
    {
        OnPropertyChanged(nameof(HasActiveLoginFlow));
        OnPropertyChanged(nameof(IsLoginDriveStep));
        OnPropertyChanged(nameof(IsLoginColabStep));
        OnPropertyChanged(nameof(LoginFlowStatusText));
    }

    private void HandleNetworkFailure(Exception ex, bool notifyToast)
    {
        var msg = FormatError(ex);
        IsDisconnected = true;
        ConnectionError = msg;
        if (notifyToast) ShowToast(msg, true);
    }

    private static string FormatError(Exception ex) => ex switch
    {
        ControlException ce => PhaseHelpers.FriendlyError(ce.Code, ce.Message),
        LocalProblemException lpe => PhaseHelpers.FriendlyError(lpe.Code, lpe.Message),
        _ => PhaseHelpers.FriendlyError(null, ex.Message)
    };

    private static void OpenExternalUrl(string url)
    {
        if (!ExternalUrlGuard.TryValidate(url, out var uri) || uri is null) return;
        try { Process.Start(new ProcessStartInfo { FileName = uri.AbsoluteUri, UseShellExecute = true }); }
        catch { /* ignore */ }
    }

    public void ShowToast(string message, bool isError = false)
    {
        ToastMessage = message;
        ToastIsError = isError;
        _ = Task.Run(async () =>
        {
            await Task.Delay(3800);
            var dispatcher = Application.Current?.Dispatcher;
            if (dispatcher is not null)
            {
                try
                {
                    await dispatcher.InvokeAsync(() =>
                    {
                        if (ToastMessage == message) ToastMessage = null;
                    });
                }
                catch (OperationCanceledException) { /* shutting down */ }
            }
        });
    }

    private static void CancelAndDispose(ref CancellationTokenSource? slot)
    {
        var prev = Interlocked.Exchange(ref slot, null);
        if (prev is null) return;
        try { prev.Cancel(); } catch { /* ignore */ }
        try { prev.Dispose(); } catch { /* ignore */ }
    }

    private bool Set<T>(ref T field, T value, [CallerMemberName] string? name = null)
    {
        if (EqualityComparer<T>.Default.Equals(field, value)) return false;
        field = value;
        OnPropertyChanged(name);
        return true;
    }

    private void OnPropertyChanged([CallerMemberName] string? name = null) =>
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));

    public void Dispose()
    {
        _clockTimer.Stop();
        Loc.Current.PropertyChanged -= OnLocPropertyChanged;
        CancelAndDispose(ref _pollCts);
        CancelAndDispose(ref _loginPollCts);
        CancelAndDispose(ref _archivePollCts);
        _client?.Dispose();
        _client = null;
        _localServer?.Dispose();
        _localServer = null;
    }
}
