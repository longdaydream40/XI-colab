using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.CompilerServices;
using System.Windows;
using System.Windows.Threading;
using Xi.EasyColab.Desktop.Models;
using Xi.EasyColab.Desktop.Security;
using Xi.EasyColab.Desktop.Themes;

namespace Xi.EasyColab.Desktop.ViewModels;

public enum NavSection
{
    Dashboard,
    Workbench,
    Mappings,
    Downloads,
    LogsAndFeedback,
    Settings
}

public sealed class MainViewModel : INotifyPropertyChanged, IDisposable
{
    private readonly DpapiTokenStore _tokenStore = new();
    private readonly DispatcherTimer _clockTimer;
    private readonly List<ControlEventModel> _allFetchedEvents = [];
    private string? _logsClearedBefore;
    private string? _pendingAutoConnectToken;
    private CancellationTokenSource? _pollCts;
    private CancellationTokenSource? _loginPollCts;
    private CancellationTokenSource? _archivePollCts;
    private EasyColabClient? _client;
    private Window? _hostWindow;

    public event PropertyChangedEventHandler? PropertyChanged;
    public event Action<WorkbenchCredentials?>? WorkbenchChanged;

    public MainViewModel()
    {
        _themeMode = _tokenStore.LoadThemeMode();
        _serverUrlInput = _tokenStore.LoadServerUrl();
        _logsClearedBefore = _tokenStore.LoadLogsClearedBefore();
        var savedToken = _tokenStore.LoadToken();
        _hasSavedToken = savedToken is not null;
        _pendingAutoConnectToken = savedToken;

        _clockTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(1) };
        _clockTimer.Tick += (_, _) =>
        {
            OnPropertyChanged(nameof(PreflightStatusBanner));
            OnPropertyChanged(nameof(CanLaunchSession));
        };
        _clockTimer.Start();

        DriveBreadcrumbs.Add(new DriveBreadcrumbModel("root", "我的云端硬盘"));
        Events.CollectionChanged += (_, _) => OnPropertyChanged(nameof(HasRecentEvents));
        SyncCollectionsFromSnapshot();
    }

    public void StartAutoConnect()
    {
        var token = _pendingAutoConnectToken;
        _pendingAutoConnectToken = null;
        if (token is not null && ServerOriginValidator.TryValidateOrigin(_serverUrlInput, out var origin, out _) && origin is not null)
        {
            _client?.Dispose();
            _client = new EasyColabClient(token, origin);
            _ = ConnectAndSyncAsync(showToast: false);
        }
    }

    public void AttachWindow(Window window)
    {
        _hostWindow = window;
        ThemeManager.Apply(_themeMode, window);
    }

    // -------------------------------------------------------------------------
    // Navigation & Theme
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
                OnPropertyChanged(nameof(IsLogsAndFeedback));
                OnPropertyChanged(nameof(IsSettings));
                OnPropertyChanged(nameof(CurrentSectionTitle));
                OnPropertyChanged(nameof(ShouldHideChrome));

                if (value == NavSection.Workbench && Snapshot.Session.WorkbenchAvailable && Workbench is null)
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
    public bool IsLogsAndFeedback { get => ActiveSection == NavSection.LogsAndFeedback; set { if (value) ActiveSection = NavSection.LogsAndFeedback; } }
    public bool IsSettings { get => ActiveSection == NavSection.Settings; set { if (value) ActiveSection = NavSection.Settings; } }

    public string CurrentSectionTitle => ActiveSection switch
    {
        NavSection.Dashboard => "算力总览与实例启动",
        NavSection.Workbench => "ComfyUI 直连画布 (WebView2)",
        NavSection.Mappings => "Google Drive 目录映射与预检",
        NavSection.Downloads => "云端直写网盘模型下载",
        NavSection.LogsAndFeedback => "控制事件日志与反馈归档",
        NavSection.Settings => "控制端配对 · 双步授权 · 密钥",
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
                OnPropertyChanged(nameof(IsLuxeTheme));
                OnPropertyChanged(nameof(IsCuteTheme));
                OnPropertyChanged(nameof(ThemeSubtitle));
            }
        }
    }

    public bool IsLuxeTheme { get => ThemeMode == AppThemeMode.ObsidianLuxe; set { if (value) ThemeMode = AppThemeMode.ObsidianLuxe; } }
    public bool IsCuteTheme { get => ThemeMode == AppThemeMode.PeachSouffle; set { if (value) ThemeMode = AppThemeMode.PeachSouffle; } }
    public string ThemeSubtitle => ThemeMode == AppThemeMode.ObsidianLuxe ? "深色" : "浅色";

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
    // Connection & State Snapshot
    // -------------------------------------------------------------------------

    private string _serverUrlInput;
    public string ServerUrlInput { get => _serverUrlInput; set => Set(ref _serverUrlInput, value); }

    private bool _hasSavedToken;
    public bool HasSavedToken { get => _hasSavedToken; private set => Set(ref _hasSavedToken, value); }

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

    public string ControlRttDisplay => ControlRttMs is { } ms ? $"控制机往返 {ms:F1} ms" : "尚未测速";
    public string ConnectionBadgeText => IsDisconnected
        ? "控制端失联（保留旧值）"
        : IsConnected
            ? (ControlRttMs is { } ms ? $"在线 · {ms:F0} ms" : "在线")
            : "未配对";

    private CapabilitiesModel _capabilities = CapabilitiesModel.Default;
    public CapabilitiesModel Capabilities { get => _capabilities; private set => Set(ref _capabilities, value); }

    private ControlSnapshotModel _snapshot = ControlSnapshotModel.Empty;
    public ControlSnapshotModel Snapshot
    {
        get => _snapshot;
        private set
        {
            if (Set(ref _snapshot, value))
                NotifySnapshotDerived();
        }
    }

    public string SessionPhaseLabel => Snapshot.Session.Phase.LabelZh();
    public string SessionDetailLabel => PhaseHelpers.DetailZh(Snapshot.Session.Detail);
    public string SessionGpuLabel => Snapshot.Session.DisplayGpuLabel;
    public int SessionProgress => Snapshot.Session.Progress;
    public bool ShowProgressBar => Snapshot.Session.Phase.IsActive() || Snapshot.Session.Progress is > 0 and < 100;
    public bool IsSessionActive => Snapshot.Session.Phase.IsActive();
    public bool IsSessionRunning => Snapshot.Session.Phase == SessionPhase.Running;
    public bool IsReleasePending => Snapshot.Session.Phase == SessionPhase.ReleasePending;
    public bool IsWorkbenchReady => Snapshot.Session.WorkbenchAvailable && Snapshot.Session.Phase == SessionPhase.Running;
    public string QueueSummary => IsSessionRunning
        ? $"运行 {Snapshot.Session.QueueRunning} · 排队 {Snapshot.Session.QueuePending}"
        : "—";
    public string IdleSummary => IsSessionRunning
        ? $"{PhaseHelpers.FormatDuration(Snapshot.Session.IdleSeconds)} / {Snapshot.Session.IdleMinutes} 分钟"
        : $"阈值 {Snapshot.Session.IdleMinutes} 分钟";
    public string MaxRuntimeSummary => $"{Snapshot.Session.MaxRuntimeMinutes} 分钟";
    public string FlushNotice => Snapshot.Session.Flush switch
    {
        "confirmed" => "网盘写回已确认（flush: confirmed），输出缓存已落盘。",
        "unconfirmed" => "网盘写回未确认（flush: unconfirmed）：已优先释放避免计费，请检查作品是否已上云。",
        _ => ""
    };
    public string ReleaseNotice => Snapshot.Session.Phase == SessionPhase.ReleasePending
        ? "等待 Colab 释放确认（release_pending），确认前禁止重复开机。"
        : Snapshot.Session.ReleaseConfirmed && Snapshot.Session.Phase is SessionPhase.Stopped or SessionPhase.Failed
            ? "Colab 已确认释放该实例（release_confirmed: true）。"
            : "";
    public string SessionSoftNotice =>
        Snapshot.Session.Phase == SessionPhase.Booting &&
        (Snapshot.Session.Detail is "waiting_public_tunnel" or "checking_authenticated_tunnel" ||
         PhaseHelpers.IsSoftTunnelWait(Snapshot.Session.Error))
            ? "小云朵正在为 ComfyUI 铺好安全通道，马上就好啦～"
            : "";
    public string SessionErrorNotice =>
        string.IsNullOrWhiteSpace(Snapshot.Session.Error) || PhaseHelpers.IsSoftTunnelWait(Snapshot.Session.Error)
            ? ""
            : PhaseHelpers.FriendlyErrorZh(Snapshot.Session.Detail, Snapshot.Session.Error);
    public string MountsSummary => Snapshot.Session.Mounts.Count > 0 ? string.Join(" · ", Snapshot.Session.Mounts) : "暂无挂载信息";
    public string BalanceDisplay => Snapshot.Usage.Balance is { } b ? $"{b:F2} CU" : "—";
    public string BurnRateDisplay => Snapshot.Usage.UnitsPerHour is { } u ? $"{u:F2} CU/h" : "—";
    public string ActiveAssignmentsDisplay => $"活跃分配：{Snapshot.Usage.ActiveAssignments ?? 0} 个";
    public string UsageStaleNotice => Snapshot.Usage.Stale ? "当前显示缓存旧值（stale: true），开机前后端会自动复核实时余额。" : "";
    public string DriveAccountDisplay => Snapshot.Google.Drive ?? "未授权";
    public string ColabAccountDisplay => Snapshot.Google.Colab ?? "未授权";
    public string CivitaiSecretBadge => Snapshot.SecretsConfigured.CivitaiKey ? "Civitai 密钥：已配置" : "Civitai 密钥：未配置";
    public string HfSecretBadge => Snapshot.SecretsConfigured.HuggingFaceToken ? "HF Token：已配置" : "HF Token：未配置";
    public string ArchivePendingBadge => Snapshot.ArchivePending > 0 ? $"待同步网盘归档：{Snapshot.ArchivePending} 条" : "归档队列已清空";

    // -------------------------------------------------------------------------
    // Launch Configuration & Preflight
    // -------------------------------------------------------------------------

    public ObservableCollection<string> GpuChoices { get; } = new(["T4", "L4", "G4", "A100", "H100"]);
    public ObservableCollection<string> WritableModelTargets { get; } = new();
    public ObservableCollection<string> AllMappingCategories { get; } = new();

    private string _selectedGpu = "L4";
    public string SelectedGpu { get => _selectedGpu; set => Set(ref _selectedGpu, value); }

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
        null => "网盘预检现已改为自愿可选～配好目录映射后可以直接一键开机，也可以随时点一下帮网盘做个体检哦。",
        { Ok: true } pf when pf.IsValid() =>
            $"预检通过啦 · 已解析 {pf.Folders.Count} 个真实目录 · 剩余有效期 {PhaseHelpers.FormatDuration((int)pf.RemainingSeconds())}",
        { Ok: true } => "上次预检已经超过 10 分钟啦，可以直接开机，或按需重新做一次预检哦～",
        var pf => $"预检发现了 {pf.Errors.Count} 处需要小调整的地方：{string.Join("；", pf.Errors.Select(e => $"{e.Key}: {PhaseHelpers.FriendlyErrorZh(null, e.Value)}"))}"
    };

    public bool CanLaunchSession =>
        HasSavedToken &&
        Snapshot.Session.CanStartNewSession;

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
        set
        {
            if (Set(ref _maskWorkbenchUrl, value))
                OnPropertyChanged(nameof(WorkbenchUrlDisplay));
        }
    }

    public string WorkbenchUrlDisplay => Workbench is null
        ? "等待获取工作台入口"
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

    private string _kreaRootId = "";
    public string KreaRootId { get => _kreaRootId; set => Set(ref _kreaRootId, value); }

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
    // Downloads, Google OAuth, Events, Feedback & Toast
    // -------------------------------------------------------------------------

    public ObservableCollection<DownloadTaskModel> DownloadTasks { get; } = new();
    public ObservableCollection<ControlEventModel> Events { get; } = new();
    public bool HasRecentEvents => Events.Count > 0;
    public ObservableCollection<ArchiveReceiptModel> ArchiveReceipts { get; } = new();

    private DownloadSourceKind _downloadSource = DownloadSourceKind.Civitai;
    public DownloadSourceKind DownloadSource
    {
        get => _downloadSource;
        set
        {
            if (Set(ref _downloadSource, value))
            {
                OnPropertyChanged(nameof(IsDirectSource));
                OnPropertyChanged(nameof(IsHfSource));
                OnPropertyChanged(nameof(IsCivitaiSource));
            }
        }
    }

    public bool IsDirectSource { get => DownloadSource == DownloadSourceKind.Direct; set { if (value) DownloadSource = DownloadSourceKind.Direct; } }
    public bool IsHfSource { get => DownloadSource == DownloadSourceKind.HuggingFace; set { if (value) DownloadSource = DownloadSourceKind.HuggingFace; } }
    public bool IsCivitaiSource { get => DownloadSource == DownloadSourceKind.Civitai; set { if (value) DownloadSource = DownloadSourceKind.Civitai; } }

    private string _downloadTarget = "loras";
    public string DownloadTarget { get => _downloadTarget; set => Set(ref _downloadTarget, value ?? ""); }

    public IReadOnlyList<string> DownloadFormats => RequestValidation.WeightFormats;
    private string _downloadFormat = "自动";
    public string DownloadFormat
    {
        get => _downloadFormat;
        set
        {
            if (Set(ref _downloadFormat, value ?? "自动")) OnPropertyChanged(nameof(DownloadFilenamePreview));
        }
    }

    private string _downloadFilename = "";
    public string DownloadFilename
    {
        get => _downloadFilename;
        set
        {
            if (Set(ref _downloadFilename, value)) OnPropertyChanged(nameof(DownloadFilenamePreview));
        }
    }

    public string DownloadFilenamePreview => string.IsNullOrWhiteSpace(DownloadFilename)
        ? "留空：沿用来源文件名"
        : DownloadFormat == "自动" && RequestValidation.ModelFormat(DownloadFilename).Length == 0
            ? "将保存为：" + DownloadFilename.Trim() + " + 来源后缀"
            : "将保存为：" + RequestValidation.CompleteModelFilename(DownloadFilename, DownloadFormat);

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
    public bool CanSubmitDownload => IsSessionRunning && !Snapshot.Session.HasRunningDownload && !IsSubmittingDownload;
    public string DownloadButtonText => IsSubmittingDownload ? "正在提交…"
        : Snapshot.Session.HasRunningDownload ? "正在下载，完成后可提交下一项"
        : IsSessionRunning ? "提交云端下载任务" : "需先启动实例";

    private string _downloadSha256 = "";
    public string DownloadSha256 { get => _downloadSha256; set => Set(ref _downloadSha256, value); }

    private string _downloadDirectUrl = "";
    public string DownloadDirectUrl { get => _downloadDirectUrl; set => Set(ref _downloadDirectUrl, value); }

    private string _downloadRepoId = "";
    public string DownloadRepoId { get => _downloadRepoId; set => Set(ref _downloadRepoId, value); }

    private string _downloadRepoFile = "";
    public string DownloadRepoFile { get => _downloadRepoFile; set => Set(ref _downloadRepoFile, value); }

    private string _downloadRevision = "";
    public string DownloadRevision { get => _downloadRevision; set => Set(ref _downloadRevision, value); }

    private string _downloadVersionId = "";
    public string DownloadVersionId { get => _downloadVersionId; set => Set(ref _downloadVersionId, value); }

    private string _downloadFileId = "";
    public string DownloadFileId { get => _downloadFileId; set => Set(ref _downloadFileId, value); }

    private string? _loginId;
    private string? _loginStep;
    private string? _loginDriveUrl;
    private string? _loginColabUrl;
    public bool HasActiveLoginFlow => !string.IsNullOrWhiteSpace(_loginId);
    public bool IsLoginColabStep => _loginStep == "colab";
    public string LoginFlowStatusText => _loginStep switch
    {
        "drive" => "第 1 步：请在系统浏览器完成 Google Drive 授权（自动轮询进度中）…",
        "colab" => "第 2 步：请打开 Colab 授权页面，复制 Google 显示的一次性授权码并粘贴到下方。",
        "failed" => "授权未完成或已过期，请重新开始。",
        _ => ""
    };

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
    // Core Operations (All /v1/* Endpoints)
    // -------------------------------------------------------------------------

    public async Task SaveConnectionAndConnectAsync(string? newToken)
    {
        if (!ServerOriginValidator.TryValidateOrigin(ServerUrlInput, out var origin, out var err) || origin is null)
        {
            ConnectionError = err;
            ShowToast(err ?? "服务地址无效", isError: true);
            return;
        }
        string? token;
        if (!string.IsNullOrWhiteSpace(newToken))
        {
            if (!ServerOriginValidator.IsValidToken(newToken))
            {
                ConnectionError = "配对令牌须为 32–128 位字母、数字、下划线或短横线";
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
            ConnectionError = "请输入 `comfy_backend pair` 生成的配对令牌";
            ShowToast(ConnectionError, isError: true);
            return;
        }

        _tokenStore.SaveServerUrl(origin.ToString());
        ServerUrlInput = origin.ToString().TrimEnd('/');
        HasSavedToken = true;
        ConnectionError = null;
        _client?.Dispose();
        _client = new EasyColabClient(token, origin);
        await ConnectAndSyncAsync(showToast: true);
    }

    public void ClearSavedToken()
    {
        _pollCts?.Cancel();
        _tokenStore.ClearToken();
        _client?.Dispose();
        _client = null;
        HasSavedToken = false;
        IsConnected = false;
        IsDisconnected = false;
        ControlRttMs = null;
        Workbench = null;
        ShowToast("已从 Windows DPAPI 安全存储中清除配对令牌");
    }

    public async Task PingAsync()
    {
        if (_client is null) { ShowToast("请先配置控制端并保存配对令牌", true); return; }
        try
        {
            var rtt = await _client.LatencyMillisecondsAsync();
            ControlRttMs = rtt;
            IsConnected = true;
            IsDisconnected = false;
            ConnectionError = null;
            ShowToast($"控制机往返时延 {rtt:F1} ms");
        }
        catch (Exception ex)
        {
            HandleNetworkFailure(ex, notifyToast: true);
        }
    }

    private async Task ConnectAndSyncAsync(bool showToast)
    {
        if (_client is null) return;
        try
        {
            var rtt = await _client.LatencyMillisecondsAsync();
            var capsJson = await _client.CapabilitiesAsync();
            var stateJson = await _client.StateAsync();
            ControlRttMs = rtt;
            Capabilities = CapabilitiesModel.FromJson(capsJson);
            Snapshot = ControlSnapshotModel.FromJson(stateJson);
            IsConnected = true;
            IsDisconnected = false;
            ConnectionError = null;

            SyncCollectionsFromSnapshot();
            if (!MappingsDirty) LoadMappingsIntoDraft(Snapshot.Mappings);
            IdleMinutes = Snapshot.Session.IdleMinutes;
            RunningIdleDraft = Snapshot.Session.IdleMinutes;
            MaxRuntimeMinutes = Snapshot.Session.MaxRuntimeMinutes;

            await RefreshEventsAsync();
            if (showToast) ShowToast($"已连接控制端 · 往返 {rtt:F1} ms");
            StartAdaptivePolling();
        }
        catch (Exception ex)
        {
            HandleNetworkFailure(ex, notifyToast: showToast);
        }
    }

    public async Task RefreshStateAsync(bool silent = false)
    {
        if (_client is null) return;
        try
        {
            var prevPhase = Snapshot.Session.Phase;
            try { ControlRttMs = await _client.LatencyMillisecondsAsync(); } catch { /* ignore */ }
            var stateJson = await _client.StateAsync();
            var updated = ControlSnapshotModel.FromJson(stateJson);
            Snapshot = updated;
            IsConnected = true;
            IsDisconnected = false;
            ConnectionError = null;
            if (!MappingsDirty) LoadMappingsIntoDraft(updated.Mappings);

            if (!updated.Session.WorkbenchAvailable ||
                (Workbench is not null && updated.Session.WorkbenchUrl is not null &&
                 !string.Equals(Workbench.Url.ToString().TrimEnd('/'), updated.Session.WorkbenchUrl.TrimEnd('/'), StringComparison.OrdinalIgnoreCase)))
            {
                Workbench = null;
                WorkbenchFullscreen = false;
            }
            if (prevPhase != SessionPhase.Running && updated.Session.Phase == SessionPhase.Running)
                ShowToast("ComfyUI 工作台已就绪，可切到「ComfyUI 画布」直接创作");
            else if (!silent)
                ShowToast("已同步控制端最新状态");
        }
        catch (Exception ex)
        {
            HandleNetworkFailure(ex, notifyToast: !silent);
        }
    }

    private void StartAdaptivePolling()
    {
        _pollCts?.Cancel();
        var cts = new CancellationTokenSource();
        _pollCts = cts;
        _ = Task.Run(async () =>
        {
            while (!cts.IsCancellationRequested && _client is not null)
            {
                bool fast = Snapshot.Session.Phase.IsActive() || Snapshot.Session.HasRunningDownload;
                try { await Task.Delay(fast ? 3500 : 15000, cts.Token); }
                catch (OperationCanceledException) { break; }
                if (cts.IsCancellationRequested || _client is null) break;

                try
                {
                    var stateJson = await _client.StateAsync(cts.Token);
                    var updated = ControlSnapshotModel.FromJson(stateJson);
                    Application.Current?.Dispatcher.Invoke(() =>
                    {
                        var prevPhase = Snapshot.Session.Phase;
                        Snapshot = updated;
                        IsConnected = true;
                        IsDisconnected = false;
                        ConnectionError = null;
                        if (!MappingsDirty) LoadMappingsIntoDraft(updated.Mappings);
                        if (!updated.Session.WorkbenchAvailable) { Workbench = null; WorkbenchFullscreen = false; }
                        if (prevPhase != SessionPhase.Running && updated.Session.Phase == SessionPhase.Running)
                            ShowToast("ComfyUI 工作台已就绪");
                    });
                }
                catch (OperationCanceledException) { break; }
                catch (Exception ex)
                {
                    Application.Current?.Dispatcher.Invoke(() => HandleNetworkFailure(ex, notifyToast: false));
                }
            }
        }, cts.Token);
    }

    public async Task RefreshUsageAsync()
    {
        if (_client is null) return;
        try
        {
            var json = await _client.UsageAsync();
            var usage = UsageMetricsModel.FromJson(json);
            Snapshot = Snapshot with { Usage = usage };
            ShowToast(usage.Stale ? "余额为缓存旧值（查询暂不可用）" : "已刷新账号计算单元余额");
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    public bool HasLocalClearedLogs => !string.IsNullOrWhiteSpace(_logsClearedBefore);

    public async Task RefreshEventsAsync()
    {
        if (_client is null) return;
        try
        {
            var json = await _client.EventsAsync(EventsLimit);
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
            ShowToast(FormatError(ex), true);
        }
    }

    public void ClearLogsLocal()
    {
        var newest = _allFetchedEvents.FirstOrDefault()?.At;
        _logsClearedBefore = !string.IsNullOrWhiteSpace(newest)
            ? newest
            : DateTimeOffset.UtcNow.ToString("O");
        _tokenStore.SaveLogsClearedBefore(_logsClearedBefore);
        ApplyLocalEventFilter();
        OnPropertyChanged(nameof(HasLocalClearedLogs));
        ShowToast("已清理本机显示的日志啦（仅影响本设备，不影响云端归档哦～）");
    }

    public void RestoreClearedLogsLocal()
    {
        _logsClearedBefore = null;
        _tokenStore.SaveLogsClearedBefore(null);
        ApplyLocalEventFilter();
        OnPropertyChanged(nameof(HasLocalClearedLogs));
        ShowToast("已恢复显示本机日志列表～");
    }

    private void ApplyLocalEventFilter()
    {
        Events.Clear();
        foreach (var ev in _allFetchedEvents)
        {
            if (!string.IsNullOrWhiteSpace(_logsClearedBefore) &&
                string.CompareOrdinal(ev.At, _logsClearedBefore) <= 0)
            {
                continue;
            }
            Events.Add(ev);
        }
    }

    // -------------------------------------------------------------------------
    // Google 2-Step OAuth
    // -------------------------------------------------------------------------

    public async Task BeginGoogleLoginAsync()
    {
        if (_client is null) { ShowToast("请先配对控制端", true); return; }
        if (Snapshot.Session.Phase.IsActive()) { ShowToast("当前有活动实例，禁止切换 Google 账号", true); return; }
        try
        {
            var res = await _client.BeginLoginAsync();
            _loginId = JsonRead.NullableString(res, "id");
            _loginStep = JsonRead.NullableString(res, "step") ?? "drive";
            _loginDriveUrl = JsonRead.NullableString(res, "url");
            _loginColabUrl = null;
            NotifyLoginProps();
            if (!string.IsNullOrWhiteSpace(_loginDriveUrl)) OpenExternalUrl(_loginDriveUrl);
            StartLoginProgressPolling();
        }
        catch (Exception ex)
        {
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
        if (_client is null || string.IsNullOrWhiteSpace(_loginId)) return;
        try
        {
            var res = await _client.LoginProgressAsync(_loginId);
            _loginStep = JsonRead.NullableString(res, "step") ?? "drive";
            _loginColabUrl = _loginStep == "colab" ? JsonRead.NullableString(res, "url") : null;
            NotifyLoginProps();
            if (_loginStep == "colab")
            {
                _loginPollCts?.Cancel();
                ShowToast("Drive 授权完成！请点击打开第 2 步 Colab 授权页面并粘贴一次性代码");
            }
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task CompleteGoogleLoginAsync()
    {
        if (_client is null || string.IsNullOrWhiteSpace(_loginId)) return;
        var code = LoginOneTimeCode.Trim();
        if (code.Length < 8) { ShowToast("请粘贴 Google 页面显示的一次性授权码", true); return; }
        try
        {
            var res = await _client.CompleteLoginAsync(_loginId, code);
            var accounts = GoogleAccountsModel.FromJson(res);
            _loginPollCts?.Cancel();
            _loginId = null;
            _loginStep = null;
            _loginDriveUrl = null;
            _loginColabUrl = null;
            LoginOneTimeCode = "";
            Preflight = null;
            Snapshot = Snapshot with { Google = accounts };
            NotifyLoginProps();
            ShowToast("Google Drive 与 Colab 双步授权已完成");
            await RefreshStateAsync(silent: true);
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    public void CancelGoogleLogin()
    {
        _loginPollCts?.Cancel();
        _loginId = null;
        _loginStep = null;
        _loginDriveUrl = null;
        _loginColabUrl = null;
        NotifyLoginProps();
    }

    private void StartLoginProgressPolling()
    {
        _loginPollCts?.Cancel();
        var cts = new CancellationTokenSource();
        _loginPollCts = cts;
        var activeId = _loginId;
        _ = Task.Run(async () =>
        {
            while (!cts.IsCancellationRequested && _client is not null && !string.IsNullOrWhiteSpace(activeId))
            {
                try { await Task.Delay(2200, cts.Token); } catch (OperationCanceledException) { break; }
                try
                {
                    var res = await _client.LoginProgressAsync(activeId, cts.Token);
                    var step = JsonRead.NullableString(res, "step") ?? "drive";
                    var colabUrl = step == "colab" ? JsonRead.NullableString(res, "url") : null;
                    Application.Current?.Dispatcher.Invoke(() =>
                    {
                        _loginStep = step;
                        _loginColabUrl = colabUrl;
                        NotifyLoginProps();
                    });
                    if (step != "drive")
                    {
                        if (step == "colab")
                            Application.Current?.Dispatcher.Invoke(() => ShowToast("第 1 步 Drive 授权已完成，请继续第 2 步 Colab 授权"));
                        break;
                    }
                }
                catch { break; }
            }
        }, cts.Token);
    }

    // -------------------------------------------------------------------------
    // Secrets (PUT /v1/secrets)
    // -------------------------------------------------------------------------

    public async Task SaveSecretsAsync(string? civitaiKey, bool clearCivitai, string? hfToken, bool clearHf)
    {
        if (_client is null) return;
        if (!string.IsNullOrEmpty(civitaiKey) && !RequestValidation.IsPrintableAsciiSecret(civitaiKey))
        {
            ShowToast("Civitai 密钥不能包含空格或不可见字符", true);
            return;
        }
        if (!string.IsNullOrEmpty(hfToken) && !RequestValidation.IsPrintableAsciiSecret(hfToken))
        {
            ShowToast("Hugging Face 令牌不能包含空格或不可见字符", true);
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
            var res = await _client.SaveSecretsAsync(payload);
            Snapshot = Snapshot with { SecretsConfigured = SecretsStatusModel.FromJson(res) };
            ShowToast("下载凭据状态已更新");
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    // -------------------------------------------------------------------------
    // Drive Browser, Mappings & Preflight
    // -------------------------------------------------------------------------

    public async Task BrowseDriveAsync(string parentId, string? pushName = null, bool resetStack = false, string? page = null)
    {
        if (_client is null) return;
        try
        {
            DriveError = null;
            var res = await _client.DriveFoldersAsync(parentId, page);
            if (resetStack)
            {
                DriveBreadcrumbs.Clear();
                DriveBreadcrumbs.Add(new DriveBreadcrumbModel("root", "我的云端硬盘"));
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
                        JsonRead.NullableString(it, "name") ?? "(未命名)",
                        JsonRead.Bool(it, "writable")));
                }
            }
            _driveNextPage = JsonRead.NullableString(res, "next_page");
            OnPropertyChanged(nameof(HasMoreDrivePages));
        }
        catch (Exception ex)
        {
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

    public void ApplyKrea2Preset()
    {
        if (!RequestValidation.IsValidFolderId(KreaRootId))
        {
            ShowToast("请先输入或从右侧网盘选取有效的根目录 Folder ID", true);
            return;
        }
        LoadMappingsIntoDraft(MappingsModel.CreateKrea2Preset(KreaRootId));
        MappingsDirty = true;
        ShowToast("已套用 Krea 2 推荐映射模板，点击「保存映射」后执行预检");
    }

    public void AddOrUpdateMapping()
    {
        if (string.IsNullOrWhiteSpace(EditCategory) || !RequestValidation.IsValidFolderId(EditFolderId))
        {
            ShowToast("请选择分类并填写有效的 8–160 位 Folder ID", true);
            return;
        }
        if (!RequestValidation.IsValidRelativePath(EditRelative))
        {
            ShowToast("相对路径不能包含绝对路径前缀、.. 或非法符号", true);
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
        if (string.IsNullOrWhiteSpace(KreaRootId)) KreaRootId = folderId;
        ShowToast($"已填入文件夹 ID ({folderId[..Math.Min(10, folderId.Length)]}…)");
    }

    public async Task SaveMappingsAsync()
    {
        if (_client is null) return;
        if (Snapshot.Session.Phase.IsActive()) { ShowToast("有活动实例时不可修改映射", true); return; }
        SyncRequiredModelsFromText();
        var err = RequestValidation.ValidateMappings(_mappingsDraft);
        if (err is not null) { ShowToast(err, true); return; }
        try
        {
            var saved = await _client.SaveMappingsAsync(_mappingsDraft.ToRequestPayload());
            var model = MappingsModel.FromJson(saved);
            Snapshot = Snapshot with { Mappings = model };
            LoadMappingsIntoDraft(model);
            MappingsDirty = false;
            Preflight = null; // Invalidates prior preflight UUID
            ShowToast("映射已保存，旧预检编号已失效，请执行预检");
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task RunPreflightAsync()
    {
        if (_client is null) return;
        if (MappingsDirty) { ShowToast("请先点击「保存映射」再执行预检", true); return; }
        try
        {
            var res = await _client.PreflightAsync();
            Preflight = PreflightResultModel.FromJson(res);
            if (Preflight.Ok)
                ShowToast("预检通过！有效期 10 分钟，现在可以开机");
            else
                ShowToast($"预检发现 {Preflight.Errors.Count} 项错误，请检查目录权限或文件", true);
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    // -------------------------------------------------------------------------
    // Session Lifecycle & Workbench
    // -------------------------------------------------------------------------

    public async Task StartSessionAsync()
    {
        if (_client is null) return;
        if (!Snapshot.Session.CanStartNewSession) { ShowToast("当前还有实例正在释放中呢，稍等确认释放后再开机哦～", true); return; }
        // Never auto-retry start; on failure/timeout pull /v1/state to confirm whether accepted.
        try
        {
            var payload = new Dictionary<string, object?>
            {
                ["gpu"] = SelectedGpu,
                ["high_memory"] = HighMemory,
                ["idle_minutes"] = IdleMinutes,
                ["max_runtime_minutes"] = MaxRuntimeMinutes
            };
            if (Preflight is not null && Preflight.IsValid() && !string.IsNullOrWhiteSpace(Preflight.Id))
            {
                payload["preflight_id"] = Preflight.Id;
            }
            var res = await _client.StartAsync(payload);
            Snapshot = Snapshot with { Session = SessionModel.FromJson(res) };
            Preflight = null;
            ShowToast("开机请求已受理啦，正在云端火速为你准备 ComfyUI～");
            StartAdaptivePolling();
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex) + "（已帮你同步最新状态）", true);
            await RefreshStateAsync(silent: true);
        }
    }

    public async Task UpdateRunningIdleAsync()
    {
        if (_client is null || !IsSessionRunning) return;
        try
        {
            var res = await _client.SetIdleAsync(RunningIdleDraft);
            Snapshot = Snapshot with { Session = SessionModel.FromJson(res) };
            ShowToast($"运行中闲置关机时长已更新为 {Snapshot.Session.IdleMinutes} 分钟");
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    public async Task StopSessionAsync()
    {
        if (_client is null) return;
        try
        {
            var res = await _client.StopAsync();
            Workbench = null;
            WorkbenchFullscreen = false;
            Snapshot = Snapshot with { Session = SessionModel.FromJson(res) };
            ShowToast("已发起停机，等待 Colab 返回 release_confirmed");
            StartAdaptivePolling();
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
            await RefreshStateAsync(silent: true);
        }
    }

    public async Task LoadWorkbenchAsync()
    {
        if (_client is null || !IsSessionRunning) return;
        try
        {
            Workbench = await _client.WorkbenchAsync();
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    public void OpenWorkbenchInExternalBrowser()
    {
        if (Workbench is null) return;
        // Password is NEVER put in URL; system browser shows standard Basic Auth dialog.
        OpenExternalUrl(Workbench.Url.ToString());
    }

    public void CopyWorkbenchPassword()
    {
        if (Workbench is null) return;
        Clipboard.SetText(Workbench.Password);
        ShowToast($"已复制工作台密码（用户名：{Workbench.Username}）");
    }

    // -------------------------------------------------------------------------
    // Downloads & Feedback
    // -------------------------------------------------------------------------

    public async Task SubmitDownloadAsync()
    {
        if (_client is null) return;
        if (!IsSessionRunning) { ShowToast("请先启动 ComfyUI 实例再发起模型下载", true); return; }
        if (Snapshot.Session.HasRunningDownload) { ShowToast("单实例同时仅运行一个下载任务", true); return; }
        if (IsSubmittingDownload) return;
        var filename = RequestValidation.CompleteModelFilename(DownloadFilename, DownloadFormat);
        if (!RequestValidation.IsValidDownloadName(filename))
        {
            ShowToast("请输入合法的文件名，不要包含目录路径；也可以留空", true);
            return;
        }
        var namedFormat = RequestValidation.ModelFormat(filename);
        if (DownloadFormat != "自动" && namedFormat.Length > 0 && namedFormat != DownloadFormat)
        {
            ShowToast("文件名后缀与选中的文件类型不符", true);
            return;
        }
        if (!Capabilities.DownloadFilenameDefaults && !RequestValidation.IsValidModelFilename(filename))
        {
            ShowToast("控制端仍是旧版。请先更新后端，或填写文件名并选择格式", true);
            return;
        }
        if (string.IsNullOrWhiteSpace(DownloadTarget))
        {
            ShowToast("请选择目标模型分类", true);
            return;
        }
        if (!string.IsNullOrWhiteSpace(DownloadSha256) && !RequestValidation.IsValidSha256(DownloadSha256))
        {
            ShowToast("可选 SHA-256 须为 64 位十六进制", true);
            return;
        }
        var payload = new Dictionary<string, object?>
        {
            ["source"] = DownloadSource switch
            {
                DownloadSourceKind.Direct => "direct",
                DownloadSourceKind.HuggingFace => "huggingface",
                _ => "civitai"
            },
            ["target"] = DownloadTarget.Trim(),
        };
        if (filename.Length > 0)
            payload["filename"] = filename;
        if (Capabilities.DownloadFilenameDefaults && DownloadFormat != "自动")
            payload["file_format"] = DownloadFormat;
        if (!string.IsNullOrWhiteSpace(DownloadSha256))
            payload["sha256"] = DownloadSha256.Trim().ToLowerInvariant();

        switch (DownloadSource)
        {
            case DownloadSourceKind.Direct:
                if (!DownloadDirectUrl.Trim().StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                {
                    ShowToast("直链下载仅支持对外可访问的 HTTPS 地址", true);
                    return;
                }
                payload["url"] = DownloadDirectUrl.Trim();
                break;
            case DownloadSourceKind.HuggingFace:
                if (!RequestValidation.IsValidHfRepo(DownloadRepoId) || string.IsNullOrWhiteSpace(DownloadRepoFile))
                {
                    ShowToast("请填写 owner/model 仓库名及仓库内文件路径", true);
                    return;
                }
                payload["repo_id"] = DownloadRepoId.Trim();
                payload["repo_file"] = DownloadRepoFile.Trim();
                if (!string.IsNullOrWhiteSpace(DownloadRevision)) payload["revision"] = DownloadRevision.Trim();
                break;
            case DownloadSourceKind.Civitai:
                if (!long.TryParse(DownloadVersionId.Trim(), out var vid) || vid <= 0)
                {
                    ShowToast("请填写有效的 Civitai 模型版本编号 (version_id)", true);
                    return;
                }
                payload["version_id"] = vid;
                if (!string.IsNullOrWhiteSpace(DownloadFileId))
                {
                    if (!long.TryParse(DownloadFileId.Trim(), out var fid) || fid <= 0)
                    {
                        ShowToast("文件编号应为正整数，也可以留空用默认文件", true);
                        return;
                    }
                    payload["file_id"] = fid;
                }
                break;
        }

        // Never auto-retry download; on timeout pull state to check acceptance.
        IsSubmittingDownload = true;
        try
        {
            var res = await _client.DownloadAsync(payload);
            var id = JsonRead.NullableString(res, "id") ?? "";
            ShowToast($"下载任务已受理 ({id[..Math.Min(8, id.Length)]}…)，Colab 正直写网盘");
            await RefreshStateAsync(silent: true);
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
            await RefreshStateAsync(silent: true);
        }
        finally { IsSubmittingDownload = false; }
    }

    public async Task SubmitFeedbackAsync()
    {
        if (_client is null) return;
        if (string.IsNullOrWhiteSpace(FeedbackText)) { ShowToast("请输入反馈内容", true); return; }
        var cat = string.IsNullOrWhiteSpace(FeedbackCategory) ? "general" : FeedbackCategory.Trim();
        if (!RequestValidation.IsValidSlug(cat)) { ShowToast("反馈分类标识不合法", true); return; }

        try
        {
            var res = await _client.FeedbackAsync(FeedbackText.Trim(), cat);
            var receipt = new ArchiveReceiptModel(
                JsonRead.NullableString(res, "id") ?? "",
                JsonRead.NullableString(res, "state") ?? "queued_for_drive",
                null,
                cat,
                FeedbackText.Trim()[..Math.Min(60, FeedbackText.Trim().Length)]);
            ArchiveReceipts.Insert(0, receipt);
            FeedbackText = "";
            ShowToast("已写入本机归档队列（尚未确认写入网盘），正在追踪送达状态…");
            StartArchivePolling();
        }
        catch (Exception ex)
        {
            ShowToast(FormatError(ex), true);
        }
    }

    private void StartArchivePolling()
    {
        _archivePollCts?.Cancel();
        var cts = new CancellationTokenSource();
        _archivePollCts = cts;
        _ = Task.Run(async () =>
        {
            for (int round = 0; round < 25 && !cts.IsCancellationRequested && _client is not null; round++)
            {
                List<ArchiveReceiptModel> pending = [];
                Application.Current?.Dispatcher.Invoke(() =>
                    pending = ArchiveReceipts.Where(r => !r.IsSavedToDrive).ToList());
                if (pending.Count == 0) break;
                try { await Task.Delay(4000, cts.Token); } catch (OperationCanceledException) { break; }
                foreach (var rec in pending)
                {
                    try
                    {
                        var res = await _client.ArchiveAsync(rec.Id, cts.Token);
                        var updated = rec with
                        {
                            State = JsonRead.NullableString(res, "state") ?? rec.State,
                            SavedAt = JsonRead.NullableString(res, "saved_at")
                        };
                        Application.Current?.Dispatcher.Invoke(() =>
                        {
                            var idx = ArchiveReceipts.IndexOf(rec);
                            if (idx >= 0) ArchiveReceipts[idx] = updated;
                        });
                    }
                    catch { /* keep polling */ }
                }
            }
        }, cts.Token);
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
                    item.PreflightNote = PhaseHelpers.FriendlyErrorZh(null, err);
                }
                else if (Preflight.Folders.TryGetValue(kv.Key, out var rf))
                {
                    item.HasPreflightError = false;
                    item.PreflightNote = $"已核验：{rf.Name} ({(rf.Writable ? "可写" : "只读")})";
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
        if (candidates.Count == 0 && Snapshot.Session.Mounts.Count > 0)
            candidates = Snapshot.Session.Mounts.Where(modelSet.Contains).OrderBy(x => x).ToList();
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
        foreach (var t in Snapshot.Session.Tasks.Reverse()) DownloadTasks.Add(t);
        RefreshWritableTargets();

        foreach (var name in new[]
        {
            nameof(SessionPhaseLabel), nameof(SessionDetailLabel), nameof(SessionGpuLabel),
            nameof(SessionProgress), nameof(ShowProgressBar), nameof(IsSessionActive),
            nameof(IsSessionRunning), nameof(IsReleasePending), nameof(IsWorkbenchReady),
            nameof(QueueSummary), nameof(IdleSummary), nameof(MaxRuntimeSummary),
            nameof(FlushNotice), nameof(ReleaseNotice), nameof(SessionSoftNotice), nameof(SessionErrorNotice),
            nameof(MountsSummary), nameof(BalanceDisplay), nameof(BurnRateDisplay),
            nameof(ActiveAssignmentsDisplay), nameof(UsageStaleNotice),
            nameof(DriveAccountDisplay), nameof(ColabAccountDisplay),
            nameof(CivitaiSecretBadge), nameof(HfSecretBadge), nameof(ArchivePendingBadge),
            nameof(CanLaunchSession), nameof(CanSubmitDownload), nameof(DownloadButtonText)
        })
        {
            OnPropertyChanged(name);
        }
    }

    private void NotifyLoginProps()
    {
        OnPropertyChanged(nameof(HasActiveLoginFlow));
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
        ControlException ce => PhaseHelpers.FriendlyErrorZh(ce.Code, ce.Message),
        _ => PhaseHelpers.FriendlyErrorZh(null, ex.Message)
    };

    private static void OpenExternalUrl(string url)
    {
        try
        {
            Process.Start(new ProcessStartInfo { FileName = url, UseShellExecute = true });
        }
        catch { /* ignore */ }
    }

    public void ShowToast(string message, bool isError = false)
    {
        ToastMessage = message;
        ToastIsError = isError;
        _ = Task.Run(async () =>
        {
            await Task.Delay(3800);
            Application.Current?.Dispatcher.Invoke(() =>
            {
                if (ToastMessage == message) ToastMessage = null;
            });
        });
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
        _pollCts?.Cancel();
        _loginPollCts?.Cancel();
        _archivePollCts?.Cancel();
        _client?.Dispose();
    }
}
