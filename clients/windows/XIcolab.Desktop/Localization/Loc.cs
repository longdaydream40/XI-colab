using System.ComponentModel;

namespace Xi.XIcolab.Desktop.Localization;

public enum AppLanguage
{
    Zh,
    En
}

public sealed class Loc : INotifyPropertyChanged
{
    public static Loc Current { get; } = new();

    private AppLanguage _language = AppLanguage.Zh;
    public AppLanguage Language
    {
        get => _language;
        set
        {
            if (_language == value) return;
            _language = value;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(null));
        }
    }

    public bool IsEn => _language == AppLanguage.En;
    public event PropertyChangedEventHandler? PropertyChanged;

    public string Pick(string zh, string en) => IsEn ? en : zh;

    // Brand & Navigation
    public string AppTitle => Pick("XIcolab · 云端工作台", "XIcolab · Cloud Studio");
    public string BrandSub => Pick("云端 ComfyUI 控制台", "Cloud ComfyUI Console");
    public string ThemeTecho => Pick("秋池", "Techo");
    public string ThemeDark => Pick("深色", "Dark");
    public string ThemeLight => Pick("浅色", "Light");
    public string TechoWelcomeTitle => Pick("欢迎回到工作台 · XIcolab", "Welcome to XIcolab");
    public string TechoWelcomeSub => Pick("云端 ComfyUI 创作手帐 — 随时随地，从容开卡。", "Cloud ComfyUI Studio — calm, crafted, ready anywhere.");
    public string NavDashboard => Pick("实例与启动", "Instances");
    public string NavWorkbench => Pick("ComfyUI 画布", "Canvas");
    public string NavMappings => Pick("网盘目录", "Drive Folders");
    public string NavDownloads => Pick("模型下载", "Downloads");
    public string NavPlugins => Pick("插件中心", "Plugins");
    public string NavLogs => Pick("日志与反馈", "Logs & Feedback");
    public string NavSettings => Pick("设置与授权", "Settings");
    public string Refresh => Pick("刷新", "Refresh");
    public string ReconnectNow => Pick("立即重连", "Reconnect");
    public string NewInstance => Pick("+ 新建实例", "+ New Instance");

    // Dashboard
    public string WelcomeTitle => Pick("欢迎使用 XIcolab", "Welcome to XIcolab");
    public string WelcomeSub => Pick("请先在设置中连接控制端并完成 Google 授权，然后即可一键启动云端实例。", "Connect your controller and authorize Google in Settings to launch cloud instances.");
    public string GoSettings => Pick("前往设置", "Open Settings");
    public string ActiveCardsTitle => Pick("实例控制台切换", "Active Instances");
    public string InstanceStatusTitle => Pick("当前实例状态", "Instance Status");
    public string SpecLabel => Pick("运行规格", "Runtime");
    public string QueueLabel => Pick("任务队列", "Queue");
    public string IdleLabel => Pick("空闲计时", "Idle Timer");
    public string MaxRuntimeLabel => Pick("运行时限", "Max Runtime");
    public string ProgressTitle => Pick("部署进度", "Setup Progress");
    public string OpenCanvas => Pick("打开 ComfyUI 画布", "Open Canvas");
    public string GoDownloadModel => Pick("去下载模型", "Download Models");
    public string StopInstance => Pick("停止并释放", "Stop & Release");
    public string ApplyIdle => Pick("应用", "Apply");
    public string LaunchCardTitle => Pick("启动新实例", "Launch New Instance");
    public string LaunchCardSub => Pick("支持同时运行多台实例，或启动「无卡下载模式 (CPU)」低成本下载模型到网盘。", "Run multiple instances at once, or launch CPU Download Mode to save models to Drive with minimal compute cost.");
    public string TargetRuntimeLabel => Pick("选择规格", "Runtime Type");
    public string HighMemCheck => Pick("大内存模式", "High RAM");
    public string HighMemHint => Pick("按需开启", "Optional");
    public string IdleSettingLabel => Pick("空闲自动关机", "Auto-stop on Idle");
    public string MaxRuntimeSettingLabel => Pick("最长运行时限", "Max Runtime");
    public string OptionalPreflight => Pick("网盘自检（可选）", "Check Drive (Optional)");
    public string LaunchNow => Pick("立即启动", "Launch Instance");
    public string UsageTitle => Pick("Colab 计算单元", "Colab Compute Units");
    public string RefreshBalance => Pick("刷新", "Refresh");
    public string BalanceLabel => Pick("剩余额度", "Balance");
    public string BurnRateLabel => Pick("消耗速率", "Burn Rate");
    public string PreflightTitle => Pick("网盘自检", "Drive Check");
    public string ConfigureMappings => Pick("管理目录", "Manage Folders");
    public string RecentEventsTitle => Pick("近期动态", "Recent Activity");
    public string AllLogs => Pick("全部日志", "All Logs");
    public string NoEventsYet => Pick("暂无动态记录", "No activity yet.");

    // Canvas
    public string CanvasNotReady => Pick("画布尚未就绪", "Canvas Not Ready");
    public string CanvasNotReadySub => Pick("启动一台 GPU 实例并进入运行状态后，即可在这里直接创作。无卡 CPU 实例仅用于模型下载。", "Launch a GPU instance to use the ComfyUI canvas here. CPU instances are dedicated to model downloads.");
    public string GoDashboard => Pick("前往实例页", "Go to Instances");
    public string ToggleMask => Pick("隐藏 / 显示网址", "Mask / Show URL");
    public string ReloadCanvas => Pick("刷新画布", "Reload");
    public string CopyPassword => Pick("复制密码", "Copy Password");
    public string OpenBrowser => Pick("浏览器打开", "Open in Browser");
    public string Fullscreen => Pick("全屏", "Fullscreen");
    public string ExitFullscreen => Pick("退出全屏 (Esc)", "Exit Fullscreen (Esc)");
    public string ConnectingCanvas => Pick("正在连接 ComfyUI 画布…", "Connecting to ComfyUI canvas...");

    // Downloads
    public string DownloadsTitle => Pick("一键下载模型到网盘", "Download Models to Drive");
    public string DownloadsSub => Pick("直接粘贴 Civitai、Hugging Face 或 HTTPS 模型链接即可自动识别，由云端高速直写 Google Drive。", "Paste any Civitai, Hugging Face, or direct HTTPS model link. Your cloud runtime downloads and verifies it straight to Google Drive.");
    public string PasteLinkLabel => Pick("模型链接（直接粘贴 Civitai / Hugging Face / 直链）", "Model Link (Civitai, Hugging Face, or Direct HTTPS)");
    public string TargetCategoryLabel => Pick("保存到分类", "Save to Category");
    public string TargetInstanceLabel => Pick("执行下载的实例", "Download Instance");
    public string QuickCivitaiHint => Pick("下载 Civitai 模型需要先保存 API Key（在 civitai.com/user/account → API Keys 生成）", "Civitai downloads require an API Key (create one at civitai.com/user/account → API Keys)");
    public string SaveKey => Pick("保存密钥", "Save Key");
    public string AdvancedOptions => Pick("高级选项（自定义文件名 / 格式 / 校验）", "Advanced Options (Filename / Format / SHA-256)");
    public string FilenameLabel => Pick("自定义文件名（留空自动命名）", "Custom Filename (optional)");
    public string FormatLabel => Pick("文件格式", "Format");
    public string FileIdLabel => Pick("Civitai 文件 ID（多文件时可选）", "Civitai File ID (optional)");
    public string Sha256Label => Pick("SHA-256 校验码（可选）", "Expected SHA-256 (optional)");
    public string CredStatusTitle => Pick("下载站点密钥", "Site Credentials");
    public string ManageKeys => Pick("密钥设置", "Manage Keys");
    public string TaskListTitle => Pick("当前实例下载进度", "Download Progress");
    public string NoTasksYet => Pick("当前实例暂无下载任务", "No downloads on this instance yet.");

    // Mappings
    public string MappingsLocked => Pick("当前有运行中的实例，目录配置已暂时锁定。停止全部实例后即可修改。", "Folder mappings are locked while an instance is active. Stop active instances to edit.");
    public string StandardPresetTitle => Pick("快捷目录模板", "Quick Folder Preset");
    public string StandardPresetSub => Pick("从右侧选中根目录或填入 ID，一键配置常用模型与工作流目录。", "Pick a root folder from Google Drive to configure standard ComfyUI folders in one click.");
    public string ApplyPreset => Pick("套用模板", "Apply Preset");
    public string MappingsCardTitle => Pick("云盘目录映射", "Drive Folder Mappings");
    public string CategoryLabel => Pick("分类", "Category");
    public string FolderIdLabel => Pick("文件夹 ID", "Folder ID");
    public string RelativePathLabel => Pick("子目录路径（可选）", "Subfolder Path (optional)");
    public string AddOrUpdate => Pick("添加 / 更新", "Add / Update");
    public string Remove => Pick("移除", "Remove");
    public string SaveMappings => Pick("保存目录配置", "Save Mappings");
    public string RunCheck => Pick("检查目录", "Check Folders");
    public string AdvancedBundleTitle => Pick("镜像包与必选校验（可选）", "Bundle & Required Checks (optional)");
    public string DriveBrowserTitle => Pick("Google Drive 浏览器", "Google Drive Browser");
    public string EnterFolder => Pick("打开", "Open");
    public string PickFolder => Pick("选择", "Select");
    public string LoadMore => Pick("加载更多", "Load More");
    public string PreflightReportTitle => Pick("自检结果", "Check Result");

    // Logs & Feedback
    public string LogsTitle => Pick("运行日志", "Event Log");
    public string LogsSub => Pick("点击任意记录可查看完整原始日志；一键清理仅作用于当前设备。", "Click any entry to inspect raw details. Clear only affects this device.");
    public string ClearLocal => Pick("一键清理", "Clear");
    public string RestoreLocal => Pick("恢复显示", "Restore");
    public string ClickForRaw => Pick("点击查看完整日志 ↗", "Click for full details ↗");
    public string CopyRaw => Pick("复制日志", "Copy");
    public string Close => Pick("关闭", "Close");
    public string RawLogHeader => Pick("完整原始日志", "Raw Event Log");
    public string FeedbackTitle => Pick("问题反馈", "Feedback");
    public string FeedbackCategoryLabel => Pick("分类", "Category");
    public string FeedbackContentLabel => Pick("说明内容", "Message");
    public string SubmitFeedback => Pick("发送反馈", "Send Feedback");
    public string ReceiptsTitle => Pick("发送记录", "Submitted");

    // Settings
    public string LanguageTitle => Pick("界面语言 / Language", "Language / 界面语言");
    public string LanguageSub => Pick("即时切换中文或英文界面，无需重启。", "Switch between Chinese and English immediately.");
    public string ThemeTitle => Pick("外观主题", "Appearance");
    public string ThemeSub => Pick("秋池手帐、深色与浅色主题即时切换。", "Switch between Autumn Techo, Dark and Light themes.");
    public string ThemeTechoSub => Pick("秋池手帐 · 棕白蓝拼贴", "Autumn Pond · Techo Collage");
    public string ThemeDarkSub => Pick("深色 · 石墨", "Dark · Graphite");
    public string ThemeLightSub => Pick("浅色 · 纸白", "Light · Paper");
    public string ConnectionTitle => Pick("控制端连接", "Controller Connection");
    public string RunModeLabel => Pick("运行模式", "Run Mode");
    public string ModeLocalDirect => Pick("本机直连（免服务器）", "Local Direct (Serverless)");
    public string ModeLocalDirectSub => Pick("本机直接完成授权、开卡与 ComfyUI 部署，无需外部服务器", "Authorize, allocate GPUs, and deploy ComfyUI directly from this PC");
    public string ModeRemoteServer => Pick("远程控制端", "Remote Server");
    public string ModeRemoteServerSub => Pick("连接你部署在 Linux 服务器上的 XIcolab 控制端", "Connect to your self-hosted Linux XIcolab server");
    public string LocalEngineActiveHint => Pick("内置无服务器引擎正在本机回环地址运行（可供本机 AI Agent / Skill 直接调用）。", "Built-in serverless engine is running on localhost (ready for local AI Agents & Skills).");
    public string LocalEndpointLabel => Pick("本机控制端地址", "Local Engine Endpoint");
    public string CopyAgentEnvBtn => Pick("复制本机 Agent 配置", "Copy Agent Env");
    public string LocalDevModeCheck => Pick("启用开发者热同步模式（--dev-mode，允许同步 ComfyUI 核心源码）", "Enable Dev Mode (--dev-mode, allow syncing ComfyUI core source)");
    public string LocalDriveOAuthTitle => Pick("Google Drive OAuth 客户端配置", "Google Drive OAuth Client");
    public string LocalDriveOAuthSub => Pick("Colab 授权已内置公共客户端；仅 Google Drive 需导入你在 Google Cloud 创建的桌面端 OAuth JSON（本机 DPAPI 加密保存）。", "Colab uses the built-in public client; import your Google Cloud Desktop OAuth JSON for Drive (encrypted via Windows DPAPI).");
    public string ImportOAuthJsonBtn => Pick("导入 drive-client.json", "Import JSON File");
    public string PasteOAuthJsonLabel => Pick("或直接粘贴 JSON 内容", "Or paste JSON content");
    public string SaveOAuthJsonBtn => Pick("解析并保存 JSON", "Save JSON");
    public string OAuthClientIdLabel => Pick("或手动填写 Client ID", "Or enter Client ID");
    public string OAuthClientSecretLabel => Pick("Client Secret", "Client Secret");
    public string SaveOAuthManualBtn => Pick("保存手动配置", "Save Credentials");
    public string ClearOAuthBtn => Pick("清除 OAuth 配置", "Clear OAuth");
    public string ServerUrlLabel => Pick("服务地址", "Server Address");
    public string TokenLabel => Pick("配对令牌（已保存可留空）", "Pairing Token (leave blank to keep saved)");
    public string SaveAndConnect => Pick("保存并连接", "Save & Connect");
    public string PingTest => Pick("测速", "Ping");
    public string ClearToken => Pick("清除令牌", "Clear Token");
    public string GoogleAuthTitle => Pick("Google 账号授权", "Google Account Authorization");
    public string GoogleAuthSub => Pick("依次授权 Google Drive 与 Colab 账号。", "Authorize your Google Drive and Colab accounts in two steps.");
    public string BeginAuth => Pick("开始 / 重新授权", "Authorize / Re-link");
    public string OpenAuthPage => Pick("打开授权页面", "Open Auth Page");
    public string CheckAuth => Pick("检查进度", "Check Status");
    public string Cancel => Pick("取消", "Cancel");
    public string PasteCallbackLabel => Pick("粘贴浏览器回调地址（若跳转 127.0.0.1 无法访问，直接复制地址栏完整链接）", "Paste browser callback URL (if 127.0.0.1 fails to load)");
    public string SubmitCallback => Pick("提交回调", "Submit URL");
    public string PasteCodeLabel => Pick("粘贴页面显示的授权码", "Paste the authorization code");
    public string SubmitCode => Pick("提交", "Submit");
    public string SiteKeysTitle => Pick("模型站点密钥", "Model Site Keys");
    public string Save => Pick("保存", "Save");
    public string Clear => Pick("清除", "Clear");
    public string MinutesShort => Pick("分钟", "min");
    public string LiveIdlePrefix => Pick("调整空闲自动关机：", "Adjust auto-stop timer: ");
    public string MountsPrefix => Pick("已挂载目录：", "Mounted folders: ");
    public string DriveAccountPrefix => Pick("Drive 账号：", "Drive: ");
    public string ColabAccountPrefix => Pick("Colab 账号：", "Colab: ");
    public string Step1Drive => Pick("第 1 步 · Google Drive", "Step 1 · Google Drive");
    public string Step2Colab => Pick("第 2 步 · Google Colab", "Step 2 · Google Colab");
    public string LatencyPrefix => Pick("当前延迟：", "Latency: ");
    public string SiteKeysSub => Pick("密钥仅保存在控制端，用于下载需要登录授权的模型。", "Keys are stored securely on your controller for authenticated downloads.");
    public string ConnectionSub => Pick("填写控制端地址与配对令牌，令牌会安全保存在本机。", "Enter your controller address and pairing token. Your token is encrypted locally.");
    public string MappingsSub => Pick("配置模型、工作流与输出对应的 Google Drive 目录。", "Map your Google Drive folders for models, workflows, and outputs.");
    public string DriveBrowserSub => Pick("浏览「我的云端硬盘」并点选需要绑定的目录。", "Browse My Drive and select folders to map.");
    public string RootFolderIdLabel => Pick("根目录 ID", "Root Folder ID");
    public string BundleShaLabel => Pick("镜像包 SHA-256（可选）", "Bundle SHA-256 (optional)");
    public string ReqShaLabel => Pick("依赖清单 SHA-256（可选）", "Requirements SHA-256 (optional)");
    public string RequiredNodesLabel => Pick("必检节点（逗号分隔，可选）", "Required Nodes (comma-separated, optional)");
    public string RequiredModelsLabel => Pick("启动预热模型（每行一条：分类:文件名，可选）", "Preload Models (one per line: category:filename)");
    public string FeedbackSub => Pick("遇到问题可以提交说明，控制端会自动同步到网盘日志目录。", "Send a note or issue report. Your controller syncs it to your Drive logs folder.");
    public string FeedbackIssue => Pick("问题排查", "Issue");
    public string FeedbackGeneral => Pick("使用建议", "General");
    public string FeedbackMapping => Pick("网盘目录", "Drive Folders");
    public string FeedbackDownload => Pick("模型下载", "Model Download");
    public string NoLogsVisible => Pick("当前没有可显示的日志记录。", "No logs to display.");
    public string UsageSub => Pick("Google Colab 账号计算单元余额与当前消耗速率。", "Your Google Colab compute unit balance and burn rate.");
    public string MaxRuntimeNote => Pick("到达运行上限后会自动保存并释放实例。", "Instances automatically save and release when max runtime is reached.");
    public string TaskPrefix => Pick("任务", "Task");

    // Plugins
    public string PluginsImportTitle => Pick("导入插件仓库", "Import Plugin Repository");
    public string PluginsImportSub => Pick("粘贴含 xicolab-plugin.json 的 GitHub / GitLab / Hugging Face 仓库地址或清单直链，一键预览并部署。", "Paste a GitHub, GitLab, or Hugging Face repo URL containing xicolab-plugin.json (or a direct manifest link).");
    public string PluginRepoUrlLabel => Pick("仓库地址或清单链接", "Repository or Manifest URL");
    public string PluginInspectBtn => Pick("解析预览", "Inspect");
    public string PluginOptAutoFolders => Pick("自动补建缺失网盘目录", "Auto-create missing Drive folders");
    public string PluginOptAutoCpu => Pick("无实例时自动开 CPU 下载并自动释放", "Auto-launch & auto-release CPU runtime if needed");
    public string PluginInstallAndDeploy => Pick("一键导入并下载部署", "Import & One-Click Deploy");
    public string PluginInstallOnly => Pick("仅导入配置与工作流", "Import Config & Workflows Only");
    public string PluginDeployTitle => Pick("一键部署进度", "One-Click Deploy Progress");
    public string PluginsInstalledTitle => Pick("已安装插件", "Installed Plugins");
    public string PluginsInstalledSub => Pick("已启用的插件会在启动 GPU 实例时自动安装节点、注入配置并预热模型。", "Enabled plugins install their custom nodes, configs, and preloads automatically on GPU startup.");
    public string PluginNodesAndWorkflows => Pick("自定义节点与工作流", "Custom Nodes & Workflows");
    public string PluginModelsListLabel => Pick("模型清单（勾选要下载的模型，网盘已有将自动跳过）", "Models (checked items download; files already on Drive are skipped)");
    public string PluginDeployMissing => Pick("下载缺失模型", "Deploy Missing");
    public string PluginUpdate => Pick("检查更新", "Update");
    public string PluginUninstall => Pick("卸载", "Uninstall");
    public string NoPluginsYet => Pick("暂未安装插件。在左侧粘贴插件仓库地址即可一键导入。", "No plugins installed yet. Paste a repository URL on the left to import.");
}
