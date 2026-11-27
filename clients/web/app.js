"use strict";

(() => {
  const DEFAULT_SERVER_ORIGIN = "http://127.0.0.1:8765";
  const TOKEN_REGEX = /^[A-Za-z0-9_-]{32,128}$/;
  const FOLDER_ID_REGEX = /^[A-Za-z0-9_-]{8,160}$/;
  const SHA256_REGEX = /^[0-9a-fA-F]{64}$/;
  const FILENAME_REGEX = /^[\w][\w .()+,@-]{0,199}$/;
  const SLUG_REGEX = /^[a-z][a-z0-9_-]{0,39}$/;
  const WEIGHT_SUFFIXES = [".safetensors", ".gguf", ".pt", ".pth", ".ckpt", ".bin", ".onnx", ".sft"];
  const ACTIVE_PHASES = new Set(["queued", "allocating", "booting", "running", "stopping", "release_pending"]);
  const WRITABLE_KINDS = new Set(["logs", "input", "output", "workflows"]);

  const I18N = {
    zh: {
      brandSub: "云端 ComfyUI 控制台",
      navDashboard: "实例与启动",
      navWorkbench: "ComfyUI 画布",
      navMappings: "网盘目录",
      navDownloads: "模型下载",
      navPlugins: "插件中心",
      navLogs: "日志与反馈",
      navSettings: "设置与授权",
      mobDashboard: "实例",
      mobWorkbench: "画布",
      mobMappings: "目录",
      mobDownloads: "下载",
      mobPlugins: "插件",
      mobLogs: "日志",
      mobSettings: "设置",
      pluginsImportTitle: "导入插件仓库",
      pluginsImportSub: "粘贴含 xicolab-plugin.json 的 GitHub / GitLab / Hugging Face 仓库地址或清单直链，一键预览并部署。",
      pluginRepoUrlLabel: "仓库地址或清单链接",
      pluginRepoPlaceholder: "https://github.com/owner/repo",
      pluginInspectBtn: "解析预览",
      pluginRootIdLabel: "网盘根目录 ID（用于自动创建缺失子目录）",
      pluginPreviewNodes: "自定义节点与工作流",
      pluginPreviewModels: "模型清单（勾选要下载的模型，网盘已有将自动跳过）",
      pluginOptAutoFolders: "自动补建缺失网盘目录",
      pluginOptAutoCpu: "无实例时自动开 CPU 下载并自动释放",
      pluginInstallAndDeploy: "一键导入并下载部署",
      pluginInstallOnly: "仅导入配置与工作流",
      pluginDeployTitle: "一键部署进度",
      pluginsInstalledTitle: "已安装插件",
      pluginsInstalledSub: "已启用的插件会在启动 GPU 实例时自动安装节点、注入配置并预热模型。",
      balanceShort: "算力余额",
      latencyShort: "延迟",
      themeDark: "深色",
      themeLight: "浅色",
      themeDarkSub: "曜石深底 · 暖金点缀",
      themeLightSub: "蜜桃浅底 · 柔和通透",
      refresh: "刷新",
      reconnect: "重连",
      newInstance: "+ 新建实例",
      welcomeTitle: "欢迎使用 XIcolab",
      welcomeSub: "请先在设置中连接控制端并完成 Google 授权，即可一键启动云端实例。",
      goSettings: "前往设置",
      instanceStatusTitle: "当前实例状态",
      specLabel: "运行规格",
      queueLabel: "任务队列",
      idleLabel: "空闲计时",
      maxRuntimeLabel: "运行时限",
      progressTitle: "部署进度",
      mountsTitle: "已挂载目录",
      openCanvas: "打开 ComfyUI 画布",
      goDownloadModel: "去下载模型",
      stopInstance: "停止并释放",
      stopShort: "停止",
      liveIdlePrefix: "空闲自动关机：",
      minutesUnit: "分钟",
      apply: "应用",
      launchCardTitle: "启动新实例",
      launchCardSub: "支持同时运行多台实例，或启动「CPU 无卡下载模式」低成本快速下载模型到网盘。",
      highMemCheck: "大内存模式",
      highMemHint: "按需开启",
      idleSettingLabel: "空闲自动关机",
      maxRuntimeSettingLabel: "最长运行时限",
      maxRuntimeNote: "到达运行上限后会自动保存并释放实例。",
      optionalPreflight: "网盘自检（可选）",
      launchNow: "立即启动",
      usageTitle: "Colab 计算单元",
      usageSub: "账号余额与当前消耗速率",
      balanceLabel: "剩余额度",
      burnRateLabel: "消耗速率",
      usageStale: "当前为缓存余额，稍后将自动更新。",
      preflightTitle: "网盘目录状态",
      manageFolders: "管理目录",
      recentEventsTitle: "近期动态",
      allLogs: "全部日志",
      canvasNotReady: "画布尚未就绪",
      canvasNotReadySub: "启动一台 GPU 实例并进入运行状态后，即可在这里直接使用或全屏打开 ComfyUI 画布。",
      goDashboard: "前往实例页",
      showUrl: "显示",
      hideUrl: "隐藏",
      copyPassword: "复制密码",
      reloadCanvas: "刷新画布",
      fullscreen: "全屏显示",
      exitFullscreen: "退出全屏 (Esc)",
      openBrowser: "新标签页打开 ↗",
      authUserLabel: "账号：",
      authPassLabel: "密码：",
      showPass: "显示密码",
      hidePass: "隐藏密码",
      authBrowserTip: "如浏览器弹出登录框，先点「复制密码」粘贴即可。",
      mappingsLocked: "当前有运行中的实例，目录配置已暂时锁定。停止全部实例后即可修改。",
      presetTitle: "快捷目录模板",
      presetSub: "从右侧选择根目录或填入 ID，一键配置常用模型与工作流目录。",
      rootIdPlaceholder: "选择或粘贴根目录 ID",
      applyPreset: "套用模板",
      mappingsTitle: "云盘目录映射",
      mappingsSub: "配置模型、工作流与输出对应的 Google Drive 目录。",
      folderIdPlaceholder: "文件夹 ID",
      relativePlaceholder: "子目录路径（可选）",
      addOrUpdate: "添加 / 更新",
      reset: "还原",
      saveMappings: "保存目录配置",
      checkFolders: "检查目录",
      advancedBundleTitle: "镜像包与预热清单（可选）",
      bundleShaLabel: "镜像包 SHA-256（可选）",
      reqShaLabel: "依赖清单 SHA-256（可选）",
      reqNodesLabel: "必检节点（逗号分隔，可选）",
      reqModelsLabel: "启动预热模型（每行一条：分类:文件名）",
      driveBrowserTitle: "Google Drive 浏览器",
      driveBrowserSub: "浏览并点选需要绑定的目录。",
      selectCurrentFolder: "选用当前目录",
      loadMore: "加载更多",
      checkResultTitle: "检查结果",
      dlNeedRunning: "请先启动一台运行中的实例（推荐在实例页启动「CPU 无卡下载模式」，几乎不耗算力且高速直写网盘）。",
      downloadsTitle: "一键下载模型到网盘",
      downloadsSub: "直接粘贴 Civitai 页面/下载链接、Hugging Face 文件链接或 HTTPS 直链，自动识别来源并高速直写 Google Drive。",
      pasteLinkLabel: "模型链接（直接粘贴 Civitai / Hugging Face / HTTPS 直链）",
      quickCivitaiHint: "下载 Civitai 模型需要先保存 API Key（在 civitai.com/user/account → API Keys 生成）",
      saveKey: "保存密钥",
      targetCategoryLabel: "保存到分类",
      targetInstanceLabel: "执行下载的实例",
      advancedOptions: "高级选项（自定义文件名 / 格式 / 校验）",
      filenameLabel: "自定义文件名（留空自动命名）",
      formatLabel: "文件格式",
      fileIdLabel: "Civitai 文件 ID（多文件时可选）",
      sha256Label: "SHA-256 校验码（可选）",
      credStatusTitle: "下载站点密钥",
      manageKeys: "管理密钥",
      taskListTitle: "当前实例下载进度",
      logsTitle: "运行日志",
      logsSub: "点击任意记录可查看完整日志；清理仅作用于当前浏览器。",
      clearLocal: "清理",
      restoreLocal: "恢复",
      rawLogHeader: "完整原始日志",
      copyRaw: "复制日志",
      close: "关闭",
      feedbackTitle: "问题反馈",
      feedbackSub: "提交后会同步保存到您的网盘日志目录。",
      categoryLabel: "分类",
      fbIssue: "问题排查",
      fbGeneral: "常规建议",
      fbMapping: "网盘目录",
      fbDownload: "模型下载",
      fbContentLabel: "说明内容",
      submitFeedback: "发送反馈",
      receiptsTitle: "发送记录",
      languageTitle: "界面语言 / Language",
      languageSub: "即时切换中文或英文界面，无需刷新页面。",
      themeTitle: "外观主题",
      themeSub: "深色与浅色主题即时切换。",
      connectionTitle: "控制端连接",
      connectionSub: "填写控制端地址与配对令牌。",
      serverUrlLabel: "服务地址",
      tokenLabel: "配对令牌",
      show: "显示",
      hide: "隐藏",
      rememberTabTitle: "在当前标签页记住令牌",
      rememberTabSub: "关闭标签页后自动清除",
      saveAndConnect: "保存并连接",
      pingTest: "测速",
      clearToken: "清除令牌",
      googleAuthTitle: "Google 账号授权",
      googleAuthSub: "分两步分别授权 Google Drive 与 Colab 账号。",
      step1Drive: "第 1 步 · Drive",
      step2Colab: "第 2 步 · Colab",
      oauthLocked: "请先停止运行中的实例再切换 Google 账号。",
      beginAuth: "开始 / 重新授权",
      openAuthPage: "打开授权页 ↗",
      checkAuth: "检查进度",
      cancel: "取消",
      pasteCodeLabel: "粘贴授权码",
      submitCode: "提交",
      siteKeysTitle: "模型站点密钥",
      siteKeysSub: "用于下载需要登录授权的 Civitai / Hugging Face 模型。",
      save: "保存",
      clear: "清除",
      stopModalTitle: "确认停止实例？",
      confirmStop: "确认停止",
    },
    en: {
      brandSub: "Cloud ComfyUI Studio",
      navDashboard: "Instances",
      navWorkbench: "Canvas",
      navMappings: "Drive Folders",
      navDownloads: "Downloads",
      navPlugins: "Plugins",
      navLogs: "Logs & Feedback",
      navSettings: "Settings",
      mobDashboard: "Home",
      mobWorkbench: "Canvas",
      mobMappings: "Drive",
      mobDownloads: "Models",
      mobPlugins: "Plugins",
      mobLogs: "Logs",
      mobSettings: "Settings",
      pluginsImportTitle: "Import Plugin Repository",
      pluginsImportSub: "Paste a GitHub, GitLab, or Hugging Face repo URL containing xicolab-plugin.json (or a direct manifest link).",
      pluginRepoUrlLabel: "Repository or Manifest URL",
      pluginRepoPlaceholder: "https://github.com/owner/repo",
      pluginInspectBtn: "Inspect",
      pluginRootIdLabel: "Drive Root Folder ID (for auto-creating missing subfolders)",
      pluginPreviewNodes: "Custom Nodes & Workflows",
      pluginPreviewModels: "Models (checked items download; files already on Drive are skipped)",
      pluginOptAutoFolders: "Auto-create missing Drive folders",
      pluginOptAutoCpu: "Auto-launch & auto-release CPU runtime if needed",
      pluginInstallAndDeploy: "Import & One-Click Deploy",
      pluginInstallOnly: "Import Config & Workflows Only",
      pluginDeployTitle: "One-Click Deploy Progress",
      pluginsInstalledTitle: "Installed Plugins",
      pluginsInstalledSub: "Enabled plugins install their custom nodes, configs, and preloads automatically on GPU startup.",
      balanceShort: "Balance",
      latencyShort: "Latency",
      themeDark: "Dark",
      themeLight: "Light",
      themeDarkSub: "Obsidian Glass · Warm Gold",
      themeLightSub: "Peach Glass · Soft Daylight",
      refresh: "Refresh",
      reconnect: "Reconnect",
      newInstance: "+ New Instance",
      welcomeTitle: "Welcome to XIcolab",
      welcomeSub: "Connect your controller and authorize Google in Settings to launch cloud instances.",
      goSettings: "Open Settings",
      instanceStatusTitle: "Instance Status",
      specLabel: "Runtime",
      queueLabel: "Queue",
      idleLabel: "Idle Timer",
      maxRuntimeLabel: "Max Runtime",
      progressTitle: "Setup Progress",
      mountsTitle: "Mounted Folders",
      openCanvas: "Open ComfyUI Canvas",
      goDownloadModel: "Download Models",
      stopInstance: "Stop & Release",
      stopShort: "Stop",
      liveIdlePrefix: "Auto-stop on idle: ",
      minutesUnit: "min",
      apply: "Apply",
      launchCardTitle: "Launch New Instance",
      launchCardSub: "Run multiple instances concurrently, or launch CPU Download Mode for low-cost fast model downloads to Drive.",
      highMemCheck: "High RAM",
      highMemHint: "Optional",
      idleSettingLabel: "Auto-stop on Idle",
      maxRuntimeSettingLabel: "Max Runtime",
      maxRuntimeNote: "Instances automatically flush Drive writes and release at max runtime.",
      optionalPreflight: "Check Drive (Optional)",
      launchNow: "Launch Instance",
      usageTitle: "Colab Compute Units",
      usageSub: "Account balance & burn rate",
      balanceLabel: "Balance",
      burnRateLabel: "Burn Rate",
      usageStale: "Showing cached balance; will refresh shortly.",
      preflightTitle: "Drive Folders",
      manageFolders: "Manage Folders",
      recentEventsTitle: "Recent Activity",
      allLogs: "All Logs",
      canvasNotReady: "Canvas Not Ready",
      canvasNotReadySub: "Launch a GPU instance to use or fullscreen the ComfyUI canvas here.",
      goDashboard: "Go to Instances",
      showUrl: "Show",
      hideUrl: "Hide",
      copyPassword: "Copy Password",
      reloadCanvas: "Reload",
      fullscreen: "Fullscreen",
      exitFullscreen: "Exit Fullscreen (Esc)",
      openBrowser: "Open in New Tab ↗",
      authUserLabel: "User: ",
      authPassLabel: "Password: ",
      showPass: "Show",
      hidePass: "Hide",
      authBrowserTip: "If the browser prompts for login, click Copy Password and paste it.",
      mappingsLocked: "Folder mappings are locked while an instance is active. Stop active instances to edit.",
      presetTitle: "Quick Folder Preset",
      presetSub: "Pick a root folder from Drive to configure standard ComfyUI folders in one click.",
      rootIdPlaceholder: "Pick or paste Root Folder ID",
      applyPreset: "Apply Preset",
      mappingsTitle: "Drive Folder Mappings",
      mappingsSub: "Map your Google Drive folders for models, workflows, and outputs.",
      folderIdPlaceholder: "Folder ID",
      relativePlaceholder: "Subfolder path (optional)",
      addOrUpdate: "Add / Update",
      reset: "Reset",
      saveMappings: "Save Mappings",
      checkFolders: "Check Folders",
      advancedBundleTitle: "Bundle & Preload (Optional)",
      bundleShaLabel: "Bundle SHA-256 (optional)",
      reqShaLabel: "Requirements SHA-256 (optional)",
      reqNodesLabel: "Required Nodes (comma-separated, optional)",
      reqModelsLabel: "Preload Models (one per line: category:filename)",
      driveBrowserTitle: "Google Drive Browser",
      driveBrowserSub: "Browse and select folders to map.",
      selectCurrentFolder: "Select Current Folder",
      loadMore: "Load More",
      checkResultTitle: "Check Result",
      dlNeedRunning: "Start an instance first (CPU Download Mode is recommended for fast, low-cost Drive downloads).",
      downloadsTitle: "Download Models to Drive",
      downloadsSub: "Paste any Civitai, Hugging Face, or direct HTTPS model link. Your cloud runtime downloads and verifies it straight to Google Drive.",
      pasteLinkLabel: "Model Link (Civitai, Hugging Face, or Direct HTTPS)",
      quickCivitaiHint: "Civitai downloads require an API Key (create one at civitai.com/user/account → API Keys)",
      saveKey: "Save Key",
      targetCategoryLabel: "Save to Category",
      targetInstanceLabel: "Download Instance",
      advancedOptions: "Advanced Options (Filename / Format / SHA-256)",
      filenameLabel: "Custom Filename (optional)",
      formatLabel: "Format",
      fileIdLabel: "Civitai File ID (optional)",
      sha256Label: "Expected SHA-256 (optional)",
      credStatusTitle: "Site Credentials",
      manageKeys: "Manage Keys",
      taskListTitle: "Download Progress",
      logsTitle: "Event Log",
      logsSub: "Click any entry to inspect raw details. Clear only affects this browser.",
      clearLocal: "Clear",
      restoreLocal: "Restore",
      rawLogHeader: "Raw Event Log",
      copyRaw: "Copy Log",
      close: "Close",
      feedbackTitle: "Feedback",
      feedbackSub: "Notes are synced to your Google Drive logs folder.",
      categoryLabel: "Category",
      fbIssue: "Issue",
      fbGeneral: "General",
      fbMapping: "Folders",
      fbDownload: "Downloads",
      fbContentLabel: "Message",
      submitFeedback: "Send Feedback",
      receiptsTitle: "Submitted",
      languageTitle: "Language / 界面语言",
      languageSub: "Switch between Chinese and English immediately.",
      themeTitle: "Appearance",
      themeSub: "Switch between Dark and Light glass themes.",
      connectionTitle: "Controller Connection",
      connectionSub: "Enter your controller address and pairing token.",
      serverUrlLabel: "Server Address",
      tokenLabel: "Pairing Token",
      show: "Show",
      hide: "Hide",
      rememberTabTitle: "Remember token in this tab",
      rememberTabSub: "Automatically cleared when tab closes",
      saveAndConnect: "Save & Connect",
      pingTest: "Ping",
      clearToken: "Clear Token",
      googleAuthTitle: "Google Account Authorization",
      googleAuthSub: "Authorize Google Drive and Colab in two quick steps.",
      step1Drive: "Step 1 · Drive",
      step2Colab: "Step 2 · Colab",
      oauthLocked: "Stop active instances before changing Google account.",
      beginAuth: "Authorize / Re-link",
      openAuthPage: "Open Auth Page ↗",
      checkAuth: "Check Status",
      cancel: "Cancel",
      pasteCodeLabel: "Paste Authorization Code",
      submitCode: "Submit",
      siteKeysTitle: "Model Site Keys",
      siteKeysSub: "Used for authenticated Civitai and Hugging Face downloads.",
      save: "Save",
      clear: "Clear",
      stopModalTitle: "Stop Instance?",
      confirmStop: "Stop & Release",
    },
  };

  const state = {
    lang: localStorage.getItem("xicolab_lang") === "en" ? "en" : "zh",
    theme: localStorage.getItem("xicolab_theme") === "peach-souffle" ? "peach-souffle" : "obsidian-luxe",
    section: "dashboard",
    serverOrigin: localStorage.getItem("xicolab_server_origin") || defaultOrigin(),
    token: sessionStorage.getItem("xicolab_pairing_token") || "",
    rememberInSession: true,
    isConnected: false,
    isDisconnected: false,
    connectionError: "",
    rttMs: null,

    capabilities: {
      gpu_choices: ["CPU", "T4", "L4", "G4", "A100", "H100"],
      model_categories: [
        "animatediff_models", "audio_encoders", "checkpoints", "classifiers", "clip", "clip_vision",
        "configs", "controlnet", "diffusion_models", "embeddings", "gligen", "hypernetworks",
        "ipadapter", "latent_upscale_models", "loras", "model_patches", "photomaker", "pulid",
        "sam", "sams", "style_models", "text_encoders", "ultralytics", "ultralytics_bbox",
        "ultralytics_segm", "unet", "upscale_models", "vae", "vae_approx",
      ],
      download_sources: ["auto", "direct", "huggingface", "civitai"],
      max_parallel_sessions: 5,
      cpu_download_mode: true,
      smart_downloads: true,
    },

    snapshot: {
      session: {
        id: null, phase: "idle", mode: "comfyui", progress: 0, retry_attempt: 0,
        idle_minutes: 30, max_runtime_minutes: 240, mounts: [], tasks: {}, workbench_available: false,
      },
      sessions: [],
      google: { drive: null, colab: null },
      usage: { balance: null, units_per_hour: null, active_assignments: 0, stale: false },
      secrets_configured: { civitai_key: false, huggingface_token: false },
      mappings: { folders: {}, required_nodes: [], required_models: {} },
      plugins: [],
      plugin_conflicts: [],
      plugin_deploy: null,
      archive_pending: 0,
    },
    selectedSessionId: null,
    pluginPreview: null,
    pluginInspecting: false,
    pluginInspectError: "",
    pluginSelectedModels: new Set(),

    selectedGpu: "L4",
    highMemory: false,
    idleMinutes: 30,
    maxRuntimeMinutes: 240,
    preflight: null,

    workbench: null,
    wbLoadedUrl: "",
    wbMaskUrl: true,
    wbMaskPass: true,
    wbFullscreen: false,

    mappingsDraft: { folders: {}, bundle_sha256: "", requirements_sha256: "", required_nodes: [], required_models: {} },
    mappingsDirty: false,

    driveStack: [{ id: "root", name: "我的云端硬盘" }],
    driveItems: [],
    driveNextPage: null,
    driveError: "",

    loginFlow: null,
    events: [],
    logsClearedBefore: localStorage.getItem("xicolab_logs_cleared_before") || "",
    eventsLimit: 70,
    activeRawLogText: "",
    archiveReceipts: [],

    pollTimer: null,
    loginPollTimer: null,
    archivePollTimer: null,
    toastTimer: null,
  };

  const $ = (id) => document.getElementById(id);
  const isEn = () => state.lang === "en";
  const tr = (zh, en) => (isEn() ? en : zh);
  const msgKey = (k) => (I18N[state.lang] && I18N[state.lang][k]) || I18N.zh[k] || k;

  function defaultOrigin() {
    if (window.location.protocol === "http:" || window.location.protocol === "https:") {
      return window.location.origin;
    }
    return DEFAULT_SERVER_ORIGIN;
  }

  function isAllowedPrivateHttpHost(hostname) {
    const host = String(hostname || "").toLowerCase().replace(/^\[|\]$/g, "");
    if (host === "localhost" || host === "::1") return true;
    const m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(host);
    if (!m) return false;
    const octets = m.slice(1).map((p) => Number(p));
    if (octets.some((n) => n < 0 || n > 255)) return false;
    const [a, b] = octets;
    return (
      a === 127 ||
      a === 10 ||
      (a === 172 && b >= 16 && b <= 31) ||
      (a === 192 && b === 168) ||
      (a === 100 && b >= 64 && b <= 127)
    );
  }

  function validateOrigin(raw) {
    const trimmed = String(raw || "").trim().replace(/\/+$/, "");
    if (!trimmed) throw new Error(tr("请输入控制端服务地址", "Please enter the server address."));
    let url;
    try { url = new URL(trimmed); } catch { throw new Error(tr("服务地址格式无效", "Invalid server URL.")); }
    const validHttp = url.protocol === "http:" && isAllowedPrivateHttpHost(url.hostname);
    const validHttps = url.protocol === "https:" && Boolean(url.hostname);
    if (url.username || url.password || url.search || url.hash || (url.pathname && url.pathname !== "/") || !(validHttp || validHttps)) {
      throw new Error(tr("请使用 HTTPS 域名、Tailscale / 局域网私有 IP 或本机地址", "Use an HTTPS domain, a Tailscale/private LAN IP, or localhost."));
    }
    return url.origin;
  }

  function activeSession() {
    const list = state.snapshot.sessions || [];
    if (state.selectedSessionId) {
      const found = list.find((s) => s.id === state.selectedSessionId);
      if (found) return found;
    }
    return list[0] || state.snapshot.session || { phase: "idle", progress: 0, idle_minutes: 30, max_runtime_minutes: 240, mounts: [], tasks: {} };
  }

  function isCpuMode(sess) {
    return String(sess.gpu || "").toUpperCase() === "CPU" || sess.mode === "download_only";
  }

  function hasAnyActiveSession() {
    const list = state.snapshot.sessions || [];
    return list.some((s) => ACTIVE_PHASES.has(s.phase)) || ACTIVE_PHASES.has((state.snapshot.session || {}).phase);
  }

  function activeCount() {
    return (state.snapshot.sessions || []).filter((s) => ACTIVE_PHASES.has(s.phase)).length;
  }

  function canLaunchSession() {
    const cap = Number(state.capabilities.max_parallel_sessions || 5);
    return Boolean(state.token) && activeCount() < cap;
  }

  function phaseLabel(phase) {
    const map = {
      idle: ["空闲待命", "Idle"],
      queued: ["排队准备中", "Queued"],
      allocating: ["申请实例中", "Allocating"],
      booting: ["部署环境中", "Setting Up"],
      running: ["运行中", "Running"],
      stopping: ["保存并关机中", "Stopping"],
      release_pending: ["等待释放确认", "Releasing"],
      stopped: ["已安全释放", "Stopped"],
      failed: ["启动未完成", "Stopped (Error)"],
    };
    const pair = map[phase] || map.idle;
    return tr(pair[0], pair[1]);
  }

  function detailLabel(code) {
    const map = {
      preflight_recheck: ["正在核对账号与网盘目录", "Checking account and Drive folders"],
      verifying_account_and_folders: ["正在核对账号与网盘目录", "Checking account and Drive folders"],
      resolving_drive_folders: ["正在定位网盘目录", "Resolving Drive folders"],
      requesting_selected_gpu: ["正在向 Colab 申请实例", "Requesting cloud runtime from Colab"],
      retrying_allocation: ["Colab 暂时繁忙（503），正在自动重试开卡…", "Colab is busy (503). Automatically retrying allocation..."],
      uploading_worker: ["正在准备云端启动环境", "Preparing cloud runtime"],
      checking_drive_broker: ["正在建立网盘访问通道", "Connecting Drive access channel"],
      drive_broker_reachable: ["网盘访问通道已就绪", "Drive access channel ready"],
      booting: ["云端环境已启动", "Runtime started"],
      worker_started: ["云端环境已启动", "Runtime started"],
      checking_gpu_and_tools: ["正在检查硬件并准备工具", "Checking hardware and tools"],
      mounting_drive: ["正在挂载 Google Drive 目录", "Connecting Google Drive folders"],
      installing_comfy: ["正在安装 ComfyUI 与依赖", "Installing ComfyUI and dependencies"],
      restoring_comfyui: ["正在安装 ComfyUI 与依赖", "Installing ComfyUI and dependencies"],
      installing_plugin_nodes: ["正在安装已启用插件的自定义节点与配置", "Installing enabled plugin custom nodes and configs"],
      caching_required_models: ["正在预热核心模型到本地高速盘", "Caching core models to local SSD"],
      starting_comfy: ["正在启动 ComfyUI 并自检节点", "Starting ComfyUI and checking nodes"],
      starting_and_verifying_comfyui: ["正在启动 ComfyUI 并自检节点", "Starting ComfyUI and checking nodes"],
      checking_authenticated_tunnel: ["正在等待安全访问通道就绪，马上就好～", "Waiting for secure tunnel to go live..."],
      waiting_public_tunnel: ["正在等待安全访问通道就绪，马上就好～", "Waiting for secure tunnel to go live..."],
      ready: ["已准备就绪", "Ready to use"],
      stop_requested: ["正在保存并关机", "Stopping instance"],
      stop_requested_during_allocation: ["正在取消开卡并释放", "Canceling allocation"],
      draining_drive_writes: ["正在同步网盘缓存", "Syncing pending Drive writes"],
      drive_flush_confirmed: ["网盘文件已全部写回", "All Drive writes saved"],
      drive_flush_unconfirmed: ["已优先释放，请检查最新输出", "Released promptly; check Drive outputs"],
      release_confirmed: ["实例已安全释放", "Instance released"],
      release_unconfirmed: ["正在确认释放", "Waiting for release confirmation"],
      colab_assignment_ended: ["云端会话已结束", "Cloud session ended"],
      preflight_failed: ["网盘目录检查未通过", "Drive folder check failed"],
      compute_units_required: ["GPU 模式需要 Colab 算力余额大于 0", "Positive Colab compute units required for GPU mode"],
      startup_timeout: ["部署超时，已自动释放", "Setup timed out; instance released"],
      worker_failed: ["云端部署遇到一点问题", "Runtime setup encountered an error"],
      worker_health_lost: ["云端实例断开，已自动释放", "Runtime connection lost; released automatically"],
      controller_restarted: ["服务重启，正在回收旧实例", "Controller restarted; cleaning up"],
      controller_shutdown: ["服务关闭，正在回收实例", "Controller shutting down"],
    };
    if (!code) return tr("等待启动", "Ready to launch");
    const pair = map[code];
    return pair ? tr(pair[0], pair[1]) : code;
  }

  function eventTitle(ev) {
    const map = {
      session_queued: ["已提交启动任务", "Launch queued"],
      session_allocating: ["申请云端实例", "Allocating runtime"],
      session_booting: ["部署运行环境", "Setting up runtime"],
      session_running: ["实例已就绪", "Instance ready"],
      session_stopping: ["正在停止实例", "Stopping instance"],
      session_release_pending: ["等待释放确认", "Releasing instance"],
      session_stopped: ["实例已安全释放", "Instance released"],
      session_failed: ["启动未完成", "Launch failed"],
      download_queued: ["已开始下载模型", "Download started"],
      download_succeeded: ["模型已保存到网盘", "Download completed"],
      download_failed: ["模型下载未完成", "Download failed"],
      feedback: ["已发送反馈", "Feedback sent"],
      plugin_installed: ["已安装插件", "Plugin installed"],
      plugin_updated: ["已更新插件", "Plugin updated"],
      plugin_uninstalled: ["已卸载插件", "Plugin uninstalled"],
      monitor_internal_error: ["后台巡检波动", "Background check notice"],
    };
    const pair = map[ev];
    return pair ? tr(pair[0], pair[1]) : (ev || tr("系统动态", "Activity"));
  }

  function isSoftTunnelWait(text) {
    const lower = String(text || "").toLowerCase();
    return lower.includes("public comfyui tunnel")
      || lower.includes("checking_authenticated_tunnel")
      || lower.includes("waiting_public_tunnel")
      || lower.includes("retrying_allocation");
  }

  function friendlyError(code, rawMessage) {
    const raw = String(rawMessage || "").trim();
    const norm = String(code || "").trim().toLowerCase();
    if (isSoftTunnelWait(raw) || norm === "checking_authenticated_tunnel" || norm === "waiting_public_tunnel") {
      return tr("正在等待安全访问通道就绪，马上就好～", "Waiting for secure public tunnel to go live...");
    }
    if (norm === "retrying_allocation") {
      return tr("Colab 暂时繁忙（503），正在自动重试开卡…", "Colab is busy (503). Automatically retrying...");
    }
    const byCode = {
      unauthorized: ["配对令牌不太对哦，请到设置页重新填写～", "Invalid or expired pairing token. Check Settings."],
      google_auth_required: ["请先在设置页完成 Google Drive 与 Colab 授权～", "Please authorize Google Drive and Colab in Settings first."],
      mappings_incomplete: ["网盘目录尚未配齐，请先配置可写的 logs 目录～", "Folder mappings are incomplete. Configure a writable logs folder first."],
      preflight_required: ["上次自检已过期，可直接启动或重新检查～", "Drive check expired. Run Check again or launch directly."],
      preflight_failed: ["网盘目录或权限有变化，请到网盘目录页检查～", "Drive folder check failed. Verify permissions."],
      session_active: ["请先停止运行中的实例再修改此配置～", "Stop active instances before changing this setting."],
      too_many_sessions: ["同时运行的实例数量已达上限～", "Maximum concurrent instances reached."],
      cpu_mode_no_canvas: ["无卡下载模式（CPU）仅用于高速下载模型，不运行 ComfyUI 画布～", "CPU Download Mode does not run a ComfyUI canvas."],
      compute_units_required: ["GPU 模式需要 Colab 余额大于 0；下载模型可选「CPU 无卡模式」～", "GPU mode requires positive Colab compute units. You can still use CPU Download Mode."],
      colab_capacity: ["Colab 该型号显卡当前名额紧张，请稍后再试或换一款～", "This runtime is currently unavailable on Colab. Try again later or pick another tier."],
      colab_allocation_503: ["已多次自动重试开卡，Colab 暂时仍繁忙，请稍后再试～", "Colab could not allocate the runtime after retries. Please try again shortly."],
      colab_allocation_http: ["已多次自动重试开卡，Colab 暂时仍繁忙，请稍后再试～", "Colab could not allocate the runtime after retries. Please try again shortly."],
      colab_allocation_timeout: ["申请实例响应超时，系统会自动核对防止漏释放～", "Allocation timed out. Verifying account status."],
      colab_allocation_connection: ["连接 Google Colab 网络波动，请重试～", "Network error while contacting Colab. Please retry."],
      colab_usage_unavailable: ["暂时查不到 Colab 余额，请稍后再试～", "Could not check Colab balance. Please retry."],
      worker_not_running: ["所选实例尚未运行就绪～", "The selected instance is not running yet."],
      worker_busy: ["当前实例正在处理上一个下载任务～", "Another download is currently running on this instance."],
      download_mapping_required: ["请先为该模型分类绑定可写的网盘目录～", "Configure a writable Drive folder for this model category first."],
      invalid_source: ["模型链接格式有误，请粘贴 Civitai、Hugging Face 或 HTTPS 链接～", raw || "Please check the model link format."],
      plugin_conflict: [raw || "已启用的插件之间存在节点或版本冲突，请先停用冲突插件～", raw || "Enabled plugins have conflicting nodes or ComfyUI commits."],
      plugin_deploy_busy: ["当前已有一个插件正在部署中，请等待完成或先取消～", "Another plugin deployment job is already in progress."],
      plugin_manifest_not_found: ["未在仓库中找到 xicolab-plugin.json，请检查仓库地址或分支～", raw || "Could not find xicolab-plugin.json in this repository."],
      plugin_invalid_manifest: [raw || "插件清单 xicolab-plugin.json 格式校验未通过～", raw || "Invalid xicolab-plugin.json manifest."],
      plugin_root_required: ["未检测到统一网盘根目录，请填入根目录 ID 或先到「网盘目录」页配置～", raw || "Specify a shared Drive root folder ID or map missing categories first."],
      plugin_missing_folders: [raw || "插件所需的网盘分类尚未映射，请开启自动补建目录或手动配置～", raw || "Missing Drive folder mappings required by this plugin."],
      validation_error: ["输入内容格式有误，请检查后再试～", "Please check your inputs and try again."],
    };
    if (norm && byCode[norm]) return tr(byCode[norm][0], byCode[norm][1]);
    if (!raw) return tr("操作未能完成，请点击日志查看详情～", "Request failed. Open Logs for details.");
    if (isEn()) return raw;
    const lower = raw.toLowerCase();
    if (lower.includes("already exists")) return "网盘里已经有同名文件啦，换个文件名就不会覆盖旧模型～";
    if (lower.includes("sha-256") || lower.includes("hash mismatch")) return "文件校验码不一致，为保证安全已取消～";
    if (lower.includes("civitai") && lower.includes("401")) return "Civitai 需要有效的 API Key 才能下载此模型～";
    if (lower.includes("timeout") || lower.includes("timed out") || lower.includes("abort")) return "网络请求超时，请稍后刷新状态确认～";
    if (lower.includes("connection") || lower.includes("failed to fetch") || lower.includes("networkerror")) return "暂时连不上控制端，请检查网络或 Tailscale 状态～";
    if (/[\u4e00-\u9fff]{2,}/.test(raw)) return raw;
    return "操作未能完成，请点击日志记录查看完整详情～";
  }

  function categoryLabel(kind) {
    const map = {
      logs: ["日志归档 (logs · 必填)", "Logs Archive (logs · required)"],
      bundle: ["ComfyUI 镜像包 (bundle)", "ComfyUI Bundle (bundle)"],
      workflows: ["工作流 (workflows)", "Workflows (workflows)"],
      input: ["输入素材 (input)", "Input (input)"],
      output: ["成品输出 (output)", "Output (output)"],
      diffusion_models: ["扩散大模型 (diffusion_models)", "Diffusion Models (diffusion_models)"],
      loras: ["LoRA 模型 (loras)", "LoRAs (loras)"],
      text_encoders: ["文本编码器 (text_encoders)", "Text Encoders (text_encoders)"],
      vae: ["VAE 模型 (vae)", "VAE (vae)"],
      upscale_models: ["放大模型 (upscale_models)", "Upscale Models (upscale_models)"],
      ultralytics: ["Ultralytics 检测器 (ultralytics)", "Ultralytics Detectors (ultralytics)"],
      ultralytics_bbox: ["目标检测器 (ultralytics_bbox)", "BBox Detectors (ultralytics_bbox)"],
      controlnet: ["ControlNet (controlnet)", "ControlNet (controlnet)"],
      checkpoints: ["Checkpoints (checkpoints)", "Checkpoints (checkpoints)"],
    };
    const pair = map[kind];
    return pair ? tr(pair[0], pair[1]) : kind;
  }

  function gpuSubtitle(gpu) {
    const map = {
      CPU: ["无卡下载", "Downloads"],
      G4: ["RTX PRO", "RTX PRO"],
      H100: ["旗舰显存", "Flagship"],
      A100: ["高算力", "High Perf"],
      L4: ["均衡推荐", "Balanced"],
      T4: ["入门轻量", "Entry"],
    };
    const pair = map[gpu];
    return pair ? tr(pair[0], pair[1]) : gpu;
  }

  function displayGpuLabel(sess) {
    if (isCpuMode(sess)) return tr("CPU（无卡下载模式）", "CPU (Download Mode)");
    if (sess.gpu_name) return sess.gpu_name;
    if (sess.gpu) return isEn() ? `${sess.gpu} (pending)` : `${sess.gpu}（分配中）`;
    return tr("未启动", "Not started");
  }

  function inspectDownloadLink(rawInput) {
    const text = String(rawInput || "").trim();
    if (!text) return { source: "auto", badge: "", needsCivitaiKey: false, valid: false };
    if (/^\d{3,}$/.test(text)) {
      return {
        source: "civitai",
        badge: tr(`已识别：Civitai 版本 #${text}`, `Detected: Civitai Version #${text}`),
        needsCivitaiKey: true,
        valid: true,
      };
    }
    let url;
    try { url = new URL(text); } catch {
      return {
        source: "auto",
        badge: tr("请粘贴有效的 https:// 链接（或 Civitai 版本数字 ID）", "Paste a valid https:// link or Civitai version ID"),
        needsCivitaiKey: false,
        valid: false,
      };
    }
    if (url.protocol !== "https:") {
      return { source: "auto", badge: tr("仅支持 https:// 安全链接", "Only https:// links are supported"), needsCivitaiKey: false, valid: false };
    }
    const host = url.hostname.toLowerCase();
    if (["civitai.com", "www.civitai.com", "civitai.red", "www.civitai.red"].includes(host)) {
      const mDl = url.pathname.match(/\/api\/download\/models\/(\d+)/i);
      if (mDl) return { source: "civitai", badge: tr(`已识别：Civitai 下载链接 · 版本 #${mDl[1]}`, `Detected: Civitai Download · Version #${mDl[1]}`), needsCivitaiKey: true, valid: true };
      const vq = url.searchParams.get("modelVersionId");
      if (vq && /^\d+$/.test(vq)) return { source: "civitai", badge: tr(`已识别：Civitai 模型 · 版本 #${vq}`, `Detected: Civitai Model · Version #${vq}`), needsCivitaiKey: true, valid: true };
      const mMod = url.pathname.match(/\/models\/(\d+)/i);
      if (mMod) return { source: "civitai", badge: tr(`已识别：Civitai 模型 #${mMod[1]}（自动选最新版）`, `Detected: Civitai Model #${mMod[1]} (latest version)`), needsCivitaiKey: true, valid: true };
      return { source: "civitai", badge: tr("请粘贴 Civitai 模型页或下载链接", "Paste a Civitai model page or download URL"), needsCivitaiKey: true, valid: false };
    }
    if (host === "huggingface.co" || host === "www.huggingface.co") {
      const mHf = decodeURIComponent(url.pathname).match(/^\/([^/]+\/[^/]+)\/(?:blob|resolve|raw)\/([^/]+)\/(.+)$/i);
      if (mHf) return { source: "huggingface", badge: tr(`已识别：Hugging Face · ${mHf[1]}`, `Detected: Hugging Face · ${mHf[1]}`), needsCivitaiKey: false, valid: true };
      return { source: "huggingface", badge: tr("请粘贴 Hugging Face 具体文件链接（含 /blob/ 或 /resolve/）", "Paste a Hugging Face file URL (/blob/ or /resolve/)"), needsCivitaiKey: false, valid: false };
    }
    return { source: "direct", badge: tr(`已识别：HTTPS 直链 (${host})`, `Detected: Direct HTTPS (${host})`), needsCivitaiKey: false, valid: true };
  }

  function formatBytes(bytes) {
    const n = Number(bytes || 0);
    if (n < 1024) return `${n} B`;
    const kb = n / 1024;
    if (kb < 1024) return `${kb.toFixed(1)} KB`;
    const mb = kb / 1024;
    if (mb < 1024) return `${mb.toFixed(1)} MB`;
    return `${(mb / 1024).toFixed(2)} GB`;
  }

  function formatDuration(seconds) {
    const s = Math.max(0, Math.floor(Number(seconds || 0)));
    const m = Math.floor(s / 60);
    const r = s % 60;
    if (m >= 60) return `${Math.floor(m / 60)}h ${m % 60}m`;
    if (m > 0) return `${m}m ${r}s`;
    return `${r}s`;
  }

  function clampInt(value, min, max, fallback) {
    const n = Number.parseInt(value, 10);
    return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : fallback;
  }

  function isValidRelativePath(value) {
    const trimmed = String(value || "").trim();
    if (!trimmed) return true;
    if (trimmed.length > 700 || /[\\:$\r\n\0]/.test(trimmed)) return false;
    return trimmed.split("/").every((seg) => seg && seg !== "." && seg !== ".." && seg === seg.trim());
  }

  function completeModelFilename(value, format) {
    const name = String(value || "").trim();
    if (!name || !format) return name;
    const lower = name.toLowerCase();
    if (WEIGHT_SUFFIXES.some((ext) => lower.endsWith(ext))) return name;
    return `${name}.${format}`;
  }

  function standardPreset(rootId) {
    const id = rootId.trim();
    return {
      folders: {
        logs: { folder_id: id, relative: "logs" },
        workflows: { folder_id: id, relative: "workflows" },
        input: { folder_id: id, relative: "input" },
        output: { folder_id: id, relative: "output" },
        checkpoints: { folder_id: id, relative: "models/checkpoints" },
        diffusion_models: { folder_id: id, relative: "models/diffusion_models" },
        text_encoders: { folder_id: id, relative: "models/text_encoders" },
        vae: { folder_id: id, relative: "models/vae" },
        loras: { folder_id: id, relative: "models/loras" },
        controlnet: { folder_id: id, relative: "models/controlnet" },
        upscale_models: { folder_id: id, relative: "models/upscale_models" },
      },
      bundle_sha256: null,
      requirements_sha256: null,
      required_nodes: [],
      required_models: {},
    };
  }

  // ==================== API Layer ====================

  class ApiError extends Error {
    constructor(status, code, message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }

  async function apiFetch(method, path, body) {
    if (!state.token || !TOKEN_REGEX.test(state.token)) {
      throw new ApiError(0, "not_configured", tr("请先输入配对令牌", "Please enter your pairing token."));
    }
    const controller = new AbortController();
    const timeoutId = setTimeout(() => controller.abort(), 70000);
    const headers = { Accept: "application/json", Authorization: `Bearer ${state.token}` };
    const init = { method, headers, credentials: "omit", redirect: "error", cache: "no-store", signal: controller.signal };
    if (body !== undefined && body !== null) {
      headers["Content-Type"] = "application/json";
      init.body = JSON.stringify(body);
    }
    try {
      const resp = await fetch(state.serverOrigin + path, init);
      let data = {};
      try { data = await resp.json(); } catch { data = {}; }
      if (!resp.ok) throw new ApiError(resp.status, data.code || "http_error", data.message || `HTTP ${resp.status}`);
      return data;
    } catch (err) {
      if (err instanceof ApiError) throw err;
      if (err && err.name === "AbortError") throw new Error("timeout");
      throw new Error(err && err.message ? err.message : "connection failed");
    } finally {
      clearTimeout(timeoutId);
    }
  }

  async function measurePingMs() {
    const start = performance.now();
    await apiFetch("GET", "/v1/ping");
    return Math.round(performance.now() - start);
  }

  function formatApiError(err) {
    if (err instanceof ApiError) return friendlyError(err.code, err.message);
    return friendlyError(null, err && err.message ? err.message : "");
  }

  // ==================== DOM Helpers ====================

  function showToast(msg, isError = false) {
    const banner = $("toast-banner");
    $("toast-text").textContent = msg;
    banner.classList.toggle("toast-error", isError);
    banner.classList.remove("hidden");
    clearTimeout(state.toastTimer);
    state.toastTimer = setTimeout(() => banner.classList.add("hidden"), 3800);
  }

  function clearEl(el) {
    while (el.firstChild) el.removeChild(el.firstChild);
  }

  function el(tag, attrs = {}, text = null) {
    const node = document.createElement(tag);
    Object.entries(attrs).forEach(([k, v]) => {
      if (k === "class") node.className = v;
      else if (k === "dataset") Object.entries(v).forEach(([dk, dv]) => { node.dataset[dk] = dv; });
      else if (v !== undefined && v !== null) node.setAttribute(k, String(v));
    });
    if (text !== null) node.textContent = text;
    return node;
  }

  function applyTheme(theme) {
    state.theme = theme === "peach-souffle" ? "peach-souffle" : "obsidian-luxe";
    document.documentElement.dataset.theme = state.theme;
    localStorage.setItem("xicolab_theme", state.theme);
    document.querySelectorAll("[data-theme-set]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.themeSet === state.theme);
    });
    renderTopHeader();
  }

  function applyLanguage(lang) {
    state.lang = lang === "en" ? "en" : "zh";
    document.documentElement.lang = isEn() ? "en" : "zh-CN";
    localStorage.setItem("xicolab_lang", state.lang);
    document.querySelectorAll("[data-lang-set]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.langSet === state.lang);
    });
    document.querySelectorAll("[data-i18n]").forEach((node) => {
      node.textContent = msgKey(node.dataset.i18n);
    });
    document.querySelectorAll("[data-i18n-placeholder]").forEach((node) => {
      node.setAttribute("placeholder", msgKey(node.dataset.i18nPlaceholder));
    });
    if (state.driveStack.length > 0 && state.driveStack[0].id === "root") {
      state.driveStack[0].name = tr("我的云端硬盘", "My Drive");
    }
    renderAll();
  }

  function switchSection(section) {
    state.section = section;
    document.querySelectorAll(".view-section").forEach((s) => s.classList.toggle("active", s.id === `view-${section}`));
    document.querySelectorAll("[data-nav]").forEach((b) => b.classList.toggle("active", b.dataset.nav === section));
    renderTopHeader();
    const cur = activeSession();
    if (section === "workbench" && cur.workbench_available && !state.workbench) {
      loadWorkbench();
    } else if (section === "logs" && state.token) {
      refreshEvents(true);
    } else if (section === "mappings" && state.token && state.driveItems.length === 0 && state.snapshot.google.drive) {
      browseDrive("root", null, true);
    }
  }

  function selectSession(sessionId) {
    const list = state.snapshot.sessions || [];
    if (!list.some((s) => s.id === sessionId)) return;
    state.selectedSessionId = sessionId;
    const cur = activeSession();
    $("running-idle-slider").value = String(clampInt(cur.idle_minutes, 5, 120, 30));
    syncWorkbenchForActive();
    renderAll();
  }

  function syncWorkbenchForActive() {
    const cur = activeSession();
    const wbOk = Boolean(cur.workbench_available && cur.phase === "running");
    if (!wbOk || (state.workbench && cur.workbench_url && state.workbench.url !== cur.workbench_url)) {
      state.workbench = null;
      state.wbLoadedUrl = "";
      const frame = $("wb-canvas-frame");
      if (frame && frame.src) frame.removeAttribute("src");
    }
    if (state.section === "workbench" && wbOk && !state.workbench) {
      loadWorkbench();
    }
  }

  // ==================== Networking Flows ====================

  async function connectAndSync(notify = true) {
    if (!state.token) return;
    try {
      state.rttMs = await measurePingMs();
      const [caps, snap] = await Promise.all([apiFetch("GET", "/v1/capabilities"), apiFetch("GET", "/v1/state")]);
      state.capabilities = caps;
      applySnapshot(snap, false);
      state.isConnected = true;
      state.isDisconnected = false;
      state.connectionError = "";
      if (!(state.capabilities.gpu_choices || []).includes(state.selectedGpu)) {
        state.selectedGpu = state.capabilities.gpu_choices.includes("L4") ? "L4" : (state.capabilities.gpu_choices[0] || "L4");
      }
      const cur = activeSession();
      state.idleMinutes = clampInt(cur.idle_minutes, 5, 120, 30);
      state.maxRuntimeMinutes = clampInt(cur.max_runtime_minutes, 20, 720, 240);
      $("slider-idle").value = String(state.idleMinutes);
      $("slider-max-runtime").value = String(state.maxRuntimeMinutes);
      $("running-idle-slider").value = String(state.idleMinutes);
      renderAll();
      refreshEvents(true);
      if (notify) showToast(tr(`已连接 · ${state.rttMs} ms`, `Connected · ${state.rttMs} ms`));
      scheduleNextPoll();
    } catch (err) {
      handleConnectionError(err, notify);
    }
  }

  async function refreshState(silent = false) {
    if (!state.token) return;
    try {
      const prev = activeSession();
      try { state.rttMs = await measurePingMs(); } catch {}
      const snap = await apiFetch("GET", "/v1/state");
      applySnapshot(snap, true, prev);
      state.isConnected = true;
      state.isDisconnected = false;
      state.connectionError = "";
      renderAll();
      if (!silent) showToast(tr("状态已刷新", "Status updated."));
    } catch (err) {
      handleConnectionError(err, !silent);
    }
  }

  function applySnapshot(snap, notifyReady, prevActive = null) {
    const normalized = {
      ...snap,
      sessions: Array.isArray(snap.sessions) ? snap.sessions : (snap.session && snap.session.id ? [snap.session] : []),
    };
    state.snapshot = normalized;
    if (!state.selectedSessionId || !normalized.sessions.some((s) => s.id === state.selectedSessionId)) {
      state.selectedSessionId = (normalized.sessions[0] && normalized.sessions[0].id) || (normalized.session && normalized.session.id) || null;
    }
    if (!state.mappingsDirty) {
      state.mappingsDraft = cloneMappings(normalized.mappings);
      syncMappingInputsFromDraft();
    }
    syncWorkbenchForActive();
    const cur = activeSession();
    if (notifyReady && prevActive && prevActive.id === cur.id && prevActive.phase !== "running" && cur.phase === "running") {
      showToast(isCpuMode(cur)
        ? tr("无卡下载模式已就绪，可以开始下载模型啦～", "CPU Download Mode is ready!")
        : tr("ComfyUI 画布已就绪，可以开始创作啦～", "ComfyUI Canvas is ready!"));
    }
  }

  function handleConnectionError(err, notify) {
    const msg = formatApiError(err);
    state.isDisconnected = true;
    state.connectionError = msg;
    renderAll();
    if (notify) showToast(msg, true);
  }

  function scheduleNextPoll() {
    clearTimeout(state.pollTimer);
    if (!state.token) return;
    const anyRunningDl = (state.snapshot.sessions || []).some((s) => Object.values(s.tasks || {}).some((t) => t.state === "running"));
    const activeJobStates = new Set(["queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu"]);
    const anyPluginJob = state.snapshot.plugin_deploy && activeJobStates.has(state.snapshot.plugin_deploy.state);
    const delayMs = hasAnyActiveSession() || anyRunningDl || anyPluginJob ? 3500 : 15000;
    state.pollTimer = setTimeout(async () => {
      if (!state.token) return;
      try {
        const prev = activeSession();
        const snap = await apiFetch("GET", "/v1/state");
        applySnapshot(snap, true, prev);
        state.isConnected = true;
        state.isDisconnected = false;
        state.connectionError = "";
        renderAll();
      } catch (err) {
        handleConnectionError(err, false);
      } finally {
        scheduleNextPoll();
      }
    }, delayMs);
  }

  async function refreshUsage() {
    try {
      state.snapshot.usage = await apiFetch("GET", "/v1/usage");
      renderAll();
      showToast(tr("余额已刷新", "Balance refreshed."));
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function refreshEvents(silent = false) {
    if (!state.token) return;
    try {
      const data = await apiFetch("GET", `/v1/events?limit=${state.eventsLimit}`);
      state.events = Array.isArray(data.items) ? data.items : [];
      renderEvents();
      if (!silent) showToast(tr("日志已刷新", "Logs updated."));
    } catch (err) {
      if (!silent) showToast(formatApiError(err), true);
    }
  }

  async function runPreflight() {
    if (state.mappingsDirty) {
      showToast(tr("请先保存目录配置", "Save folder mappings first."), true);
      return;
    }
    try {
      state.preflight = await apiFetch("POST", "/v1/preflight");
      renderAll();
      if (state.preflight.ok) showToast(tr("网盘目录检查通过！", "Drive check passed!"));
      else showToast(tr(`发现 ${Object.keys(state.preflight.errors || {}).length} 处目录问题`, `Found ${Object.keys(state.preflight.errors || {}).length} issue(s).`), true);
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function startSession() {
    if (!canLaunchSession()) {
      showToast(tr("同时运行的实例数量已达上限", "Max concurrent instances reached."), true);
      return;
    }
    try {
      const payload = {
        gpu: state.selectedGpu,
        high_memory: state.highMemory,
        idle_minutes: state.idleMinutes,
        max_runtime_minutes: state.maxRuntimeMinutes,
      };
      if (isPreflightValid()) payload.preflight_id = state.preflight.id;
      const created = await apiFetch("POST", "/v1/session/start", payload);
      state.snapshot.sessions = [created, ...(state.snapshot.sessions || []).filter((s) => s.id !== created.id)];
      state.snapshot.session = created;
      state.selectedSessionId = created.id;
      state.preflight = null;
      renderAll();
      showToast(state.selectedGpu === "CPU"
        ? tr("正在启动无卡下载实例（CPU）…", "Launching CPU Download Mode...")
        : tr(`正在启动 ${state.selectedGpu} 实例…`, `Launching ${state.selectedGpu} instance...`));
      scheduleNextPoll();
    } catch (err) {
      showToast(formatApiError(err), true);
      await refreshState(true);
    }
  }

  async function stopSession(sessionId = null) {
    const sid = sessionId || activeSession().id;
    if (!sid) return;
    try {
      const updated = await apiFetch("POST", `/v1/sessions/${encodeURIComponent(sid)}/stop`);
      state.snapshot.sessions = (state.snapshot.sessions || []).map((s) => (s.id === updated.id ? updated : s));
      state.snapshot.session = updated;
      if (sid === activeSession().id) {
        state.workbench = null;
        state.wbLoadedUrl = "";
        exitCanvasFullscreen();
      }
      renderAll();
      showToast(tr("正在停止并释放实例…", "Stopping and releasing instance..."));
      scheduleNextPoll();
    } catch (err) {
      showToast(formatApiError(err), true);
      await refreshState(true);
    }
  }

  async function dismissSession(sessionId) {
    try {
      await apiFetch("DELETE", `/v1/sessions/${encodeURIComponent(sessionId)}`);
      state.snapshot.sessions = (state.snapshot.sessions || []).filter((s) => s.id !== sessionId);
      if (state.selectedSessionId === sessionId) {
        state.selectedSessionId = (state.snapshot.sessions[0] && state.snapshot.sessions[0].id) || null;
      }
      renderAll();
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function applyRunningIdle() {
    const cur = activeSession();
    if (!cur.id || cur.phase !== "running") return;
    const minutes = clampInt($("running-idle-slider").value, 5, 120, 30);
    try {
      const updated = await apiFetch("PUT", `/v1/sessions/${encodeURIComponent(cur.id)}/idle`, { minutes });
      state.snapshot.sessions = (state.snapshot.sessions || []).map((s) => (s.id === updated.id ? updated : s));
      renderAll();
      showToast(tr(`空闲自动关机已更新为 ${updated.idle_minutes} 分钟`, `Auto-stop updated to ${updated.idle_minutes} min.`));
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function loadWorkbench() {
    const cur = activeSession();
    if (!cur.id || !cur.workbench_available || cur.phase !== "running") return;
    try {
      const wb = await apiFetch("GET", `/v1/sessions/${encodeURIComponent(cur.id)}/workbench`);
      const parsed = new URL(wb.url);
      if (parsed.protocol !== "https:" || !/^[a-z0-9-]+\.trycloudflare\.com$/.test(parsed.hostname)) {
        throw new Error("Invalid workbench URL");
      }
      state.workbench = wb;
      renderWorkbench();
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  function enterCanvasFullscreen() {
    const wrap = $("wb-canvas-wrap");
    if (!wrap) return;
    state.wbFullscreen = true;
    wrap.classList.add("canvas-fullscreen-mode");
    $("btn-wb-exit-fullscreen").classList.remove("hidden");
    if (wrap.requestFullscreen) {
      wrap.requestFullscreen().catch(() => {});
    }
  }

  function exitCanvasFullscreen() {
    const wrap = $("wb-canvas-wrap");
    state.wbFullscreen = false;
    if (wrap) wrap.classList.remove("canvas-fullscreen-mode");
    const exitBtn = $("btn-wb-exit-fullscreen");
    if (exitBtn) exitBtn.classList.add("hidden");
    if (document.fullscreenElement && document.exitFullscreen) {
      document.exitFullscreen().catch(() => {});
    }
  }

  // ==================== Simplified 1-Paste Download ====================

  async function submitDownload() {
    const cur = activeSession();
    if (!cur.id || cur.phase !== "running") {
      showToast(tr("请先启动一台运行中的实例（推荐 CPU 无卡模式）", "Start an instance first (CPU mode recommended)."), true);
      return;
    }
    if (Object.values(cur.tasks || {}).some((t) => t.state === "running")) {
      showToast(tr("当前实例正在下载中，完成后可提交下一个", "A download is already running on this instance."), true);
      return;
    }
    const rawUrl = $("dl-url-input").value.trim();
    const parsed = inspectDownloadLink(rawUrl);
    if (!parsed.valid) {
      showToast(parsed.badge || tr("请先粘贴模型链接", "Please paste a model link."), true);
      return;
    }
    const target = $("dl-target").value.trim();
    if (!target) {
      showToast(tr("请选择保存分类", "Select a category."), true);
      return;
    }
    const fmt = $("dl-format").value.trim();
    const filename = completeModelFilename($("dl-filename").value, fmt);
    if (filename && !FILENAME_REGEX.test(filename)) {
      showToast(tr("自定义文件名格式不正确", "Invalid custom filename."), true);
      return;
    }
    const sha256 = $("dl-sha256").value.trim();
    if (sha256 && !SHA256_REGEX.test(sha256)) {
      showToast(tr("SHA-256 须为 64 位十六进制字符", "SHA-256 must be 64 hex characters."), true);
      return;
    }
    const fileIdRaw = $("dl-file-id").value.trim();
    const payload = { source: "auto", target, url: rawUrl };
    if (filename) payload.filename = filename;
    if (fmt) payload.file_format = fmt;
    if (sha256) payload.sha256 = sha256.toLowerCase();
    if (fileIdRaw) {
      const fid = Number.parseInt(fileIdRaw, 10);
      if (!Number.isInteger(fid) || fid <= 0) {
        showToast(tr("Civitai 文件 ID 须为正整数", "File ID must be a positive number."), true);
        return;
      }
      payload.file_id = fid;
    }
    try {
      await apiFetch("POST", `/v1/sessions/${encodeURIComponent(cur.id)}/downloads`, payload);
      $("dl-url-input").value = "";
      $("dl-filename").value = "";
      $("dl-file-id").value = "";
      $("dl-sha256").value = "";
      updateDownloadLinkPreview();
      showToast(tr("下载任务已开始，云端正在直写网盘…", "Download started! Streaming straight to Drive..."));
      await refreshState(true);
    } catch (err) {
      showToast(formatApiError(err), true);
      await refreshState(true);
    }
  }

  function updateDownloadLinkPreview() {
    const raw = $("dl-url-input").value;
    const parsed = inspectDownloadLink(raw);
    const badge = $("dl-detected-badge");
    if (parsed.badge) {
      badge.textContent = parsed.badge;
      badge.className = `notice-banner ${parsed.valid ? "notice-success" : "notice-warning"}`;
    } else {
      badge.className = "notice-banner hidden";
    }
    const needKey = parsed.needsCivitaiKey && !state.snapshot.secrets_configured.civitai_key;
    $("dl-quick-civitai-wrap").classList.toggle("hidden", !needKey);

    const cur = activeSession();
    const isRunning = cur.phase === "running";
    const hasRunning = Object.values(cur.tasks || {}).some((t) => t.state === "running");
    const btn = $("btn-submit-download");
    btn.disabled = !isRunning || hasRunning || !parsed.valid;
    btn.textContent = hasRunning
      ? tr("当前实例正在下载中…", "Download in progress...")
      : isRunning
        ? tr(`一键下载到网盘 (${cur.gpu || "实例"})`, `Download to Drive (${cur.gpu || "Instance"})`)
        : tr("请先启动一台实例（推荐 CPU 无卡模式）", "Start an instance first (CPU mode recommended)");
  }

  // ==================== Mappings, Drive, OAuth, Secrets, Feedback ====================

  function cloneMappings(src) {
    const folders = {};
    Object.entries((src && src.folders) || {}).forEach(([k, v]) => {
      folders[k] = { folder_id: v.folder_id || "", relative: v.relative || "" };
    });
    const required_models = {};
    Object.entries((src && src.required_models) || {}).forEach(([k, list]) => {
      required_models[k] = Array.isArray(list) ? [...list] : [];
    });
    return {
      folders,
      bundle_sha256: (src && src.bundle_sha256) || "",
      requirements_sha256: (src && src.requirements_sha256) || "",
      required_nodes: Array.isArray(src && src.required_nodes) ? [...src.required_nodes] : [],
      required_models,
    };
  }

  function preflightRemainingSeconds() {
    if (!state.preflight || !state.preflight.expires) return 0;
    return Math.max(0, Math.floor(state.preflight.expires - Date.now() / 1000));
  }

  function isPreflightValid() {
    return Boolean(state.preflight && state.preflight.ok && state.preflight.id && preflightRemainingSeconds() > 0);
  }

  function writableModelTargets() {
    const modelSet = new Set(state.capabilities.model_categories || []);
    if (state.preflight && state.preflight.folders) {
      const fromPf = Object.entries(state.preflight.folders).filter(([k, info]) => modelSet.has(k) && info.writable).map(([k]) => k).sort();
      if (fromPf.length) return fromPf;
    }
    const mounts = (activeSession().mounts || []).filter((k) => modelSet.has(k)).sort();
    if (mounts.length) return mounts;
    const mapped = Object.keys((state.snapshot.mappings && state.snapshot.mappings.folders) || {}).filter((k) => modelSet.has(k)).sort();
    if (mapped.length) return mapped;
    return [...modelSet].sort();
  }

  function buildMappingsPayload() {
    const folders = {};
    Object.keys(state.mappingsDraft.folders).sort().forEach((k) => {
      const b = state.mappingsDraft.folders[k];
      const entry = { folder_id: b.folder_id.trim() };
      if (b.relative && b.relative.trim()) entry.relative = b.relative.trim();
      folders[k] = entry;
    });
    const payload = {
      folders,
      required_nodes: state.mappingsDraft.required_nodes.map((s) => s.trim()).filter(Boolean),
      required_models: {},
    };
    Object.entries(state.mappingsDraft.required_models).forEach(([k, arr]) => {
      const cleaned = arr.map((x) => x.trim()).filter(Boolean);
      if (cleaned.length) payload.required_models[k] = cleaned;
    });
    if (state.mappingsDraft.bundle_sha256.trim()) payload.bundle_sha256 = state.mappingsDraft.bundle_sha256.trim().toLowerCase();
    if (state.mappingsDraft.requirements_sha256.trim()) payload.requirements_sha256 = state.mappingsDraft.requirements_sha256.trim().toLowerCase();
    return payload;
  }

  function validateMappingsDraft() {
    const folders = state.mappingsDraft.folders;
    if (!folders.logs) return tr("请先配置可写的 logs 日志目录", "Configure a writable logs folder first.");
    for (const [kind, b] of Object.entries(folders)) {
      if (!FOLDER_ID_REGEX.test((b.folder_id || "").trim())) return tr(`分类「${kind}」的文件夹 ID 无效`, `Invalid folder ID for '${kind}'.`);
      if (!isValidRelativePath(b.relative)) return tr(`分类「${kind}」的子目录路径无效`, `Invalid subfolder path for '${kind}'.`);
    }
    if (folders.bundle && (!SHA256_REGEX.test(state.mappingsDraft.bundle_sha256.trim()) || !SHA256_REGEX.test(state.mappingsDraft.requirements_sha256.trim()))) {
      return tr("配置镜像包时需填写 64 位 SHA-256 校验值", "Bundle mapping requires 64-char SHA-256 checksums.");
    }
    return null;
  }

  function syncDraftFromMappingInputs() {
    state.mappingsDraft.bundle_sha256 = $("input-bundle-sha").value.trim();
    state.mappingsDraft.requirements_sha256 = $("input-req-sha").value.trim();
    state.mappingsDraft.required_nodes = $("input-req-nodes").value.split(/[,，\n]/).map((s) => s.trim()).filter(Boolean);
    const reqModels = {};
    $("input-req-models").value.split(/\r?\n/).forEach((line) => {
      const idx = line.indexOf(":");
      if (idx <= 0) return;
      const cat = line.slice(0, idx).trim();
      const file = line.slice(idx + 1).trim();
      if (!cat || !file) return;
      if (!reqModels[cat]) reqModels[cat] = [];
      if (!reqModels[cat].includes(file)) reqModels[cat].push(file);
    });
    state.mappingsDraft.required_models = reqModels;
  }

  function syncMappingInputsFromDraft() {
    $("input-bundle-sha").value = state.mappingsDraft.bundle_sha256 || "";
    $("input-req-sha").value = state.mappingsDraft.requirements_sha256 || "";
    $("input-req-nodes").value = (state.mappingsDraft.required_nodes || []).join(", ");
    const lines = [];
    Object.keys(state.mappingsDraft.required_models || {}).sort().forEach((k) => {
      (state.mappingsDraft.required_models[k] || []).forEach((f) => lines.push(`${k}:${f}`));
    });
    $("input-req-models").value = lines.join("\n");
  }

  async function saveMappings() {
    if (hasAnyActiveSession()) {
      showToast(tr("请先停止运行中的实例再修改目录", "Stop active instances before editing folders."), true);
      return;
    }
    syncDraftFromMappingInputs();
    const err = validateMappingsDraft();
    if (err) { showToast(err, true); return; }
    try {
      const saved = await apiFetch("PUT", "/v1/mappings", buildMappingsPayload());
      state.snapshot.mappings = saved;
      state.mappingsDraft = cloneMappings(saved);
      state.mappingsDirty = false;
      state.preflight = null;
      syncMappingInputsFromDraft();
      renderAll();
      showToast(tr("目录配置已保存", "Folder mappings saved."));
    } catch (e) {
      showToast(formatApiError(e), true);
    }
  }

  async function browseDrive(parentId = "root", pushName = null, resetStack = false, page = null) {
    if (!state.token) return;
    try {
      state.driveError = "";
      const qs = `?parent=${encodeURIComponent(parentId)}${page ? `&page=${encodeURIComponent(page)}` : ""}`;
      const data = await apiFetch("GET", `/v1/drive/folders${qs}`);
      if (resetStack) state.driveStack = [{ id: "root", name: tr("我的云端硬盘", "My Drive") }];
      else if (pushName) state.driveStack.push({ id: parentId, name: pushName });
      const items = Array.isArray(data.items) ? data.items : [];
      state.driveItems = page ? [...state.driveItems, ...items] : items;
      state.driveNextPage = data.next_page || null;
      renderDriveBrowser();
    } catch (err) {
      state.driveError = formatApiError(err);
      renderDriveBrowser();
    }
  }

  async function beginOAuth() {
    if (hasAnyActiveSession()) {
      showToast(tr("请先停止运行中的实例再切换账号", "Stop active instances before changing Google account."), true);
      return;
    }
    try {
      const res = await apiFetch("POST", "/v1/google/login");
      state.loginFlow = { id: res.id, step: res.step || "drive", driveUrl: res.url, colabUrl: null };
      renderSettings();
      if (res.url) window.open(res.url, "_blank", "noopener,noreferrer");
      startLoginPolling();
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  function startLoginPolling() {
    clearInterval(state.loginPollTimer);
    state.loginPollTimer = setInterval(async () => {
      if (!state.loginFlow || state.loginFlow.step !== "drive") { clearInterval(state.loginPollTimer); return; }
      await pollOAuthOnce(true);
    }, 2400);
  }

  async function pollOAuthOnce(silent = false) {
    if (!state.loginFlow) return;
    try {
      const res = await apiFetch("GET", `/v1/google/login/${encodeURIComponent(state.loginFlow.id)}`);
      state.loginFlow.step = res.step || "drive";
      if (res.step === "colab") {
        state.loginFlow.colabUrl = res.url || null;
        clearInterval(state.loginPollTimer);
        showToast(tr("Drive 授权完成，请继续第 2 步 Colab 授权", "Drive authorized! Continue with Step 2 (Colab)."));
      }
      renderSettings();
    } catch (err) {
      clearInterval(state.loginPollTimer);
      if (!silent) showToast(formatApiError(err), true);
    }
  }

  async function completeOAuth() {
    if (!state.loginFlow) return;
    const code = $("input-oauth-code").value.trim();
    if (code.length < 8) { showToast(tr("请粘贴授权码", "Please paste the authorization code."), true); return; }
    try {
      const accounts = await apiFetch("POST", `/v1/google/login/${encodeURIComponent(state.loginFlow.id)}/complete`, { code });
      clearInterval(state.loginPollTimer);
      state.loginFlow = null;
      state.preflight = null;
      state.snapshot.google = accounts;
      $("input-oauth-code").value = "";
      renderAll();
      showToast(tr("Google 双步授权已完成", "Google authorization completed."));
      refreshState(true);
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function saveSecrets(patch) {
    for (const [k, v] of Object.entries(patch)) {
      if (v !== null && (typeof v !== "string" || !/^[\x21-\x7e]+$/.test(v))) {
        showToast(tr(`${k} 不能包含空格或非法字符`, `${k} cannot contain spaces.`), true);
        return;
      }
    }
    try {
      state.snapshot.secrets_configured = await apiFetch("PUT", "/v1/secrets", patch);
      renderAll();
      showToast(tr("密钥已更新", "Credentials updated."));
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function submitFeedback() {
    const text = $("fb-text").value.trim();
    const category = $("fb-category").value.trim() || "general";
    if (!text) { showToast(tr("请输入反馈内容", "Please enter your message."), true); return; }
    if (!SLUG_REGEX.test(category)) return;
    try {
      const res = await apiFetch("POST", "/v1/feedback", { text, category });
      state.archiveReceipts.unshift({ id: res.id, state: res.state || "queued_for_drive", saved_at: null, category, preview: text.slice(0, 60) });
      $("fb-text").value = "";
      renderReceipts();
      showToast(tr("反馈已发送", "Feedback sent."));
      startArchivePolling();
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  function startArchivePolling() {
    clearInterval(state.archivePollTimer);
    let rounds = 0;
    state.archivePollTimer = setInterval(async () => {
      rounds += 1;
      const pending = state.archiveReceipts.filter((r) => r.state !== "saved_to_drive");
      if (!pending.length || rounds > 25 || !state.token) { clearInterval(state.archivePollTimer); return; }
      for (const rec of pending) {
        try {
          const res = await apiFetch("GET", `/v1/archives/${encodeURIComponent(rec.id)}`);
          rec.state = res.state || rec.state;
          rec.saved_at = res.saved_at || null;
        } catch {}
      }
      renderReceipts();
    }, 4000);
  }

  async function inspectPluginRepo() {
    const url = $("plugin-url-input").value.trim();
    if (!url) {
      showToast(tr("请输入仓库地址或清单链接", "Enter a repository or manifest URL."), true);
      return;
    }
    state.pluginInspecting = true;
    state.pluginInspectError = "";
    renderPlugins();
    try {
      const preview = await apiFetch("POST", "/v1/plugins/inspect", { url });
      state.pluginPreview = preview;
      state.pluginSelectedModels = new Set(
        (preview.models || []).filter((m) => m.required !== false).map((m) => m.id)
      );
      if (preview.shared_root_id && $("plugin-root-id-input")) {
        $("plugin-root-id-input").value = preview.shared_root_id;
      }
      showToast(tr(`已解析插件：${preview.manifest.name}`, `Inspected: ${preview.manifest.name}`));
    } catch (err) {
      state.pluginPreview = null;
      state.pluginInspectError = formatApiError(err);
      showToast(state.pluginInspectError, true);
    } finally {
      state.pluginInspecting = false;
      renderPlugins();
    }
  }

  async function installPreviewedPlugin(andDeploy) {
    if (!state.pluginPreview) return;
    const autoFolders = Boolean($("chk-plugin-auto-folders").checked);
    const autoCpu = Boolean($("chk-plugin-auto-cpu").checked);
    const rootId = ($("plugin-root-id-input").value || "").trim() || null;
    try {
      const installPayload = {
        url: state.pluginPreview.source_url,
        enabled: true,
        auto_create_folders: autoFolders,
        sync_workflows: true,
      };
      if (rootId) installPayload.root_folder_id = rootId;
      const res = await apiFetch("POST", "/v1/plugins/install", installPayload);
      const pid = res.plugin.id;
      showToast(tr(`已导入插件「${res.plugin.name}」`, `Installed '${res.plugin.name}'.`));
      if (andDeploy) {
        const modelIds = Array.from(state.pluginSelectedModels);
        const deployPayload = {
          model_ids: modelIds,
          sync_workflows: true,
          auto_create_folders: autoFolders,
          auto_launch_cpu: autoCpu,
          auto_release_cpu: autoCpu,
        };
        if (rootId) deployPayload.root_folder_id = rootId;
        await apiFetch("POST", `/v1/plugins/${encodeURIComponent(pid)}/deploy`, deployPayload);
        showToast(tr("已启动一键下载部署任务", "One-click deploy started."));
      }
      state.pluginPreview = null;
      $("plugin-url-input").value = "";
      await refreshState(true);
      scheduleNextPoll();
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function togglePluginEnabled(pluginId, enabled) {
    try {
      await apiFetch("PUT", `/v1/plugins/${encodeURIComponent(pluginId)}`, { enabled });
      await refreshState(true);
      showToast(enabled ? tr("已启用插件", "Plugin enabled.") : tr("已停用插件", "Plugin disabled."));
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function updateInstalledPlugin(pluginId) {
    try {
      const res = await apiFetch("POST", `/v1/plugins/${encodeURIComponent(pluginId)}/update`);
      await refreshState(true);
      showToast(tr(`已同步最新配置 (v${res.plugin.version})`, `Updated to v${res.plugin.version}.`));
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function deployInstalledPlugin(plugin) {
    try {
      const allIds = (plugin.models || []).map((m) => m.id);
      await apiFetch("POST", `/v1/plugins/${encodeURIComponent(plugin.id)}/deploy`, {
        model_ids: allIds,
        sync_workflows: true,
        auto_create_folders: true,
        auto_launch_cpu: true,
        auto_release_cpu: true,
      });
      await refreshState(true);
      scheduleNextPoll();
      showToast(tr(`已开始补齐「${plugin.name}」的缺失模型与工作流`, `Deploying '${plugin.name}'...`));
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function uninstallInstalledPlugin(pluginId) {
    try {
      await apiFetch("DELETE", `/v1/plugins/${encodeURIComponent(pluginId)}?delete_workflows=false`);
      await refreshState(true);
      showToast(tr("已卸载插件（网盘大模型已保留）", "Plugin uninstalled (Drive models kept)."));
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function cancelActivePluginJob() {
    const job = state.snapshot.plugin_deploy;
    if (!job || !job.id) return;
    try {
      await apiFetch("POST", `/v1/plugins/jobs/${encodeURIComponent(job.id)}/cancel`);
      await refreshState(true);
      showToast(tr("已请求取消部署任务", "Cancellation requested."));
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  // ==================== Renderers ====================

  function renderAll() {
    renderTopHeader();
    renderSessionSwitcher();
    renderDashboard();
    renderWorkbench();
    renderMappings();
    renderDownloads();
    renderPlugins();
    renderEvents();
    renderReceipts();
    renderSettings();
  }

  function renderTopHeader() {
    const cur = activeSession();
    const titleKey = {
      dashboard: "navDashboard", workbench: "navWorkbench", mappings: "navMappings",
      downloads: "navDownloads", plugins: "navPlugins", logs: "navLogs", settings: "navSettings",
    }[state.section] || "navDashboard";
    $("page-title").textContent = msgKey(titleKey);
    $("page-subtitle").textContent = `${phaseLabel(cur.phase)} · ${displayGpuLabel(cur)}`;

    const badge = $("conn-badge");
    const badgeText = $("conn-badge-text");
    badge.className = "glass-badge";
    if (state.isDisconnected) {
      badge.classList.add("badge-warning");
      badgeText.textContent = tr("离线", "Offline");
    } else if (state.isConnected) {
      badge.classList.add("badge-success");
      badgeText.textContent = state.rttMs !== null ? tr(`在线 · ${state.rttMs} ms`, `Online · ${state.rttMs} ms`) : tr("在线", "Online");
    } else {
      badge.classList.add("badge-muted");
      badgeText.textContent = tr("未连接", "Disconnected");
    }

    const bal = state.snapshot.usage && state.snapshot.usage.balance;
    $("sidebar-balance").textContent = typeof bal === "number" ? `${bal.toFixed(2)} CU` : "—";
    $("sidebar-rtt").textContent = state.rttMs !== null ? `${state.rttMs} ms` : "—";
    $("nav-workbench-dot").classList.toggle("hidden", !(cur.workbench_available && cur.phase === "running"));

    $("offline-banner").classList.toggle("hidden", !state.isDisconnected);
    $("offline-banner-text").textContent = state.connectionError || tr("暂时无法连接到控制端", "Unable to reach controller.");
  }

  function renderSessionSwitcher() {
    const bar = $("session-switcher-bar");
    const listEl = $("session-chips-list");
    const sessions = state.snapshot.sessions || [];
    bar.classList.toggle("hidden", sessions.length === 0);
    clearEl(listEl);
    const activeId = activeSession().id;
    sessions.forEach((s) => {
      const selected = s.id === activeId;
      const chip = el("div", { class: `session-chip${selected ? " active" : ""}` });
      const tag = isCpuMode(s) ? "CPU" : (s.gpu || "GPU");
      const title = (s.phase === "booting" || s.phase === "allocating") ? `${tag} · ${s.progress || 0}%` : `${tag} · ${phaseLabel(s.phase)}`;
      chip.append(el("span", { class: `session-chip-dot${ACTIVE_PHASES.has(s.phase) ? " live" : ""}` }), el("span", {}, title));
      chip.addEventListener("click", () => selectSession(s.id));
      if (!ACTIVE_PHASES.has(s.phase) && s.id) {
        const closeBtn = el("button", { class: "session-chip-close", type: "button" }, "×");
        closeBtn.addEventListener("click", (e) => { e.stopPropagation(); dismissSession(s.id); });
        chip.append(closeBtn);
      }
      listEl.append(chip);
    });
    $("btn-switcher-new").disabled = !canLaunchSession();
  }

  function renderDashboard() {
    const cur = activeSession();
    const phase = cur.phase || "idle";
    const active = ACTIVE_PHASES.has(phase);
    const running = phase === "running";
    const cpuOnly = isCpuMode(cur);

    $("unpaired-callout").classList.toggle("hidden", Boolean(state.token));
    $("session-detail-text").textContent = detailLabel(cur.detail);
    $("session-phase-text").textContent = phaseLabel(phase);

    const pBadge = $("session-phase-badge");
    pBadge.className = "glass-badge";
    if (phase === "running" || phase === "stopped") pBadge.classList.add("badge-success");
    else if (phase === "queued" || phase === "allocating" || phase === "booting") pBadge.classList.add("badge-info");
    else if (phase === "stopping" || phase === "release_pending") pBadge.classList.add("badge-warning");
    else if (phase === "failed") pBadge.classList.add("badge-danger");
    else pBadge.classList.add("badge-muted");

    $("metric-gpu").textContent = displayGpuLabel(cur);
    if (running) {
      if (cpuOnly) {
        const dlCount = Object.values(cur.tasks || {}).filter((t) => t.state === "running").length;
        $("metric-queue").textContent = tr(`下载中 ${dlCount}`, `Downloading ${dlCount}`);
      } else {
        $("metric-queue").textContent = tr(`运行 ${cur.queue_running || 0} · 排队 ${cur.queue_pending || 0}`, `Run ${cur.queue_running || 0} · Queued ${cur.queue_pending || 0}`);
      }
      $("metric-idle").textContent = `${formatDuration(cur.idle_seconds || 0)} / ${cur.idle_minutes || 30}m`;
    } else {
      $("metric-queue").textContent = "—";
      $("metric-idle").textContent = `${cur.idle_minutes || 30}m`;
    }
    $("metric-max-runtime").textContent = `${cur.max_runtime_minutes || 240} ${tr("分钟", "min")}`;

    const showProg = active && !running;
    $("deploy-progress-wrap").classList.toggle("hidden", !showProg);
    if (showProg) {
      const pct = clampInt(cur.progress, 0, 100, 0);
      $("deploy-progress-pct").textContent = `${pct}%`;
      $("deploy-progress-bar").value = pct;
    }

    const noticesEl = $("session-notices");
    clearEl(noticesEl);
    if (phase === "allocating" && cur.detail === "retrying_allocation") {
      noticesEl.append(el("div", { class: "notice-banner notice-info" }, tr(`Colab 暂时繁忙（503），正在自动第 ${cur.retry_attempt || 1} 次重试开卡…`, `Colab is busy (503). Auto-retry #${cur.retry_attempt || 1} in progress...`)));
    }
    if (phase === "booting" && (cur.detail === "waiting_public_tunnel" || cur.detail === "checking_authenticated_tunnel" || isSoftTunnelWait(cur.error))) {
      noticesEl.append(el("div", { class: "notice-banner notice-info" }, tr("正在等待安全访问通道就绪，马上就好～", "Waiting for secure public tunnel to go live...")));
    }
    if (cur.flush === "confirmed") {
      noticesEl.append(el("div", { class: "notice-banner notice-success" }, tr("网盘文件已全部写回。", "All Drive writes synced.")));
    } else if (cur.flush === "unconfirmed") {
      noticesEl.append(el("div", { class: "notice-banner notice-warning" }, tr("已优先释放避免计费，请检查网盘最新文件。", "Released promptly; please check your Drive files.")));
    }
    if (phase === "release_pending") {
      noticesEl.append(el("div", { class: "notice-banner notice-warning" }, tr("正在等待 Colab 确认释放…", "Waiting for Colab release confirmation...")));
    }
    if (cur.release_confirmed && (phase === "stopped" || phase === "failed")) {
      noticesEl.append(el("div", { class: "notice-banner notice-success" }, tr("实例已确认释放。", "Instance release confirmed.")));
    }
    if (cur.error && !isSoftTunnelWait(cur.error)) {
      noticesEl.append(el("div", { class: "notice-banner notice-warning" }, friendlyError(cur.detail, cur.error)));
    }

    const mounts = cur.mounts || [];
    $("session-mounts-wrap").classList.toggle("hidden", mounts.length === 0);
    const mountsList = $("session-mounts-list");
    clearEl(mountsList);
    mounts.forEach((m) => mountsList.append(el("span", { class: "glass-badge badge-info" }, m)));

    $("btn-open-workbench-hero").classList.toggle("hidden", !(running && cur.workbench_available));
    $("btn-go-downloads-hero").classList.toggle("hidden", !(running && cpuOnly));
    $("btn-stop-session").classList.toggle("hidden", !active);
    $("btn-stop-session").disabled = phase === "stopping" || phase === "release_pending";

    $("running-idle-panel").classList.toggle("hidden", !running);
    $("running-idle-val").textContent = $("running-idle-slider").value;

    // Multi-card Launch Panel
    const gpuContainer = $("gpu-cards");
    clearEl(gpuContainer);
    const canStart = canLaunchSession();
    (state.capabilities.gpu_choices || ["CPU", "T4", "L4", "G4", "A100", "H100"]).forEach((gpu) => {
      const btn = el("button", { class: `gpu-card${state.selectedGpu === gpu ? " selected" : ""}`, type: "button" });
      btn.disabled = !canStart;
      btn.append(el("strong", {}, gpu), el("span", {}, gpuSubtitle(gpu)));
      btn.addEventListener("click", () => { state.selectedGpu = gpu; renderDashboard(); });
      gpuContainer.append(btn);
    });
    $("selected-gpu-hint").textContent = state.selectedGpu === "CPU"
      ? tr("无卡模式：仅用极低算力启动下载服务，快速把模型写入 Google Drive（不启动 ComfyUI 画布）。", "CPU Download Mode: Minimal compute cost, fast startup for downloading models to Drive (no ComfyUI canvas).")
      : tr("GPU 模式：自动部署 ComfyUI、预热核心模型，遇到 503 自动重试开卡。", "GPU Mode: Deploys ComfyUI with local model caching and automatic 503 retry.");
    $("label-idle-val").textContent = `${state.idleMinutes} ${tr("分钟", "min")}`;
    $("label-max-runtime-val").textContent = `${state.maxRuntimeMinutes} ${tr("分钟", "min")}`;
    $("btn-dashboard-preflight").disabled = !state.token;
    const startBtn = $("btn-start-session");
    startBtn.disabled = !canStart;
    startBtn.textContent = state.selectedGpu === "CPU"
      ? tr("启动无卡下载模式 (CPU)", "Launch CPU Download Mode")
      : tr(`启动 ${state.selectedGpu} 实例`, `Launch ${state.selectedGpu}`);

    // Usage
    const u = state.snapshot.usage || {};
    $("usage-balance").textContent = typeof u.balance === "number" ? `${u.balance.toFixed(2)} CU` : "—";
    $("usage-burn").textContent = typeof u.units_per_hour === "number" ? `${u.units_per_hour.toFixed(2)} CU/h` : "—";
    $("usage-active-count").textContent = tr(`活跃实例：${u.active_assignments || 0}`, `Active: ${u.active_assignments || 0}`);
    $("usage-stale-notice").classList.toggle("hidden", !u.stale);
    $("dash-drive-email").textContent = (state.snapshot.google && state.snapshot.google.drive) || tr("未授权", "Not linked");
    $("dash-colab-email").textContent = (state.snapshot.google && state.snapshot.google.colab) || tr("未授权", "Not linked");

    // Preflight Summary
    const folderCount = Object.keys((state.snapshot.mappings && state.snapshot.mappings.folders) || {}).length;
    $("dash-mappings-count").textContent = tr(`已配置 ${folderCount} 个目录`, `${folderCount} folders configured`);
    const pfBox = $("dash-preflight-status");
    const rem = preflightRemainingSeconds();
    if (!state.preflight) {
      pfBox.textContent = tr("配好目录后可直接启动，也可以按需点击「网盘自检」。", "Ready to launch once folders are configured, or run an optional Drive Check.");
    } else if (state.preflight.ok && rem > 0) {
      pfBox.textContent = tr(`目录检查通过 · 有效 ${formatDuration(rem)}`, `Drive check passed · valid ${formatDuration(rem)}`);
    } else if (state.preflight.ok) {
      pfBox.textContent = tr("上次自检已过期，可直接启动或重新检查。", "Previous check expired. Launch directly or check again.");
    } else {
      pfBox.textContent = tr(`发现 ${Object.keys(state.preflight.errors || {}).length} 处目录问题，请前往网盘目录页查看。`, `Found ${Object.keys(state.preflight.errors || {}).length} folder issue(s). Check Drive Folders.`);
    }

    const pending = state.snapshot.archive_pending || 0;
    $("dash-archive-pending").textContent = pending > 0 ? tr(`待同步：${pending}`, `Syncing: ${pending}`) : tr("已全部同步", "All synced");
  }

  function renderWorkbench() {
    const cur = activeSession();
    const ready = cur.phase === "running" && cur.workbench_available;
    $("workbench-empty").classList.toggle("hidden", ready);
    $("workbench-ready").classList.toggle("hidden", !ready);

    if (!ready) {
      $("workbench-empty-desc").textContent = isCpuMode(cur)
        ? tr("当前选中的是 CPU 无卡下载实例（无 ComfyUI 画布）。请切换到 GPU 实例或在实例页启动 GPU。", "The selected instance is in CPU Download Mode. Switch to or launch a GPU instance to use Canvas.")
        : msgKey("canvasNotReadySub");
      return;
    }

    $("wb-gpu-text").textContent = displayGpuLabel(cur);
    const wb = state.workbench;
    if (wb) {
      $("wb-url-display").textContent = state.wbMaskUrl ? "https://••••••.trycloudflare.com" : wb.url;
      $("btn-wb-toggle-url").textContent = state.wbMaskUrl ? msgKey("showUrl") : msgKey("hideUrl");
      $("wb-user-display").textContent = wb.username || "xicolab";
      $("wb-pass-display").textContent = state.wbMaskPass ? "••••••••••••" : (wb.password || "");
      $("btn-wb-toggle-pass").textContent = state.wbMaskPass ? msgKey("showPass") : msgKey("hidePass");
      const frame = $("wb-canvas-frame");
      if (frame && state.wbLoadedUrl !== wb.url) {
        state.wbLoadedUrl = wb.url;
        frame.src = wb.url;
      }
    }
  }

  function renderMappings() {
    const locked = hasAnyActiveSession();
    $("mappings-locked-banner").classList.toggle("hidden", !locked);
    ["input-preset-root", "btn-apply-preset", "select-map-category", "input-map-folder-id", "input-map-relative",
      "btn-add-mapping", "btn-save-mappings", "input-bundle-sha", "input-req-sha", "input-req-nodes", "input-req-models",
    ].forEach((id) => { const n = $(id); if (n) n.disabled = locked; });

    const catSelect = $("select-map-category");
    const prevCat = catSelect.value || "loras";
    const cats = ["logs", "bundle", "workflows", "input", "output", ...(state.capabilities.model_categories || [])];
    clearEl(catSelect);
    cats.forEach((c) => catSelect.append(el("option", { value: c }, categoryLabel(c))));
    catSelect.value = cats.includes(prevCat) ? prevCat : "loras";

    const folders = state.mappingsDraft.folders || {};
    const keys = Object.keys(folders).sort();
    $("mappings-count-badge").textContent = String(keys.length);
    $("btn-reset-mappings").classList.toggle("hidden", !state.mappingsDirty);
    $("btn-run-preflight").disabled = !state.token || state.mappingsDirty;

    const listEl = $("mappings-list");
    clearEl(listEl);
    if (!keys.length) {
      listEl.append(el("p", { class: "muted-text" }, tr("暂未配置目录，请套用模板或新增分类。", "No folders mapped yet. Apply a preset or add one.")));
    } else {
      keys.forEach((k) => {
        const b = folders[k];
        const pfOk = state.preflight && state.preflight.folders && state.preflight.folders[k];
        const pfErr = state.preflight && state.preflight.errors && state.preflight.errors[k];
        const row = el("div", { class: `list-row${pfErr ? " list-row-error" : pfOk ? " list-row-ok" : ""}` });
        const main = el("div", { class: "list-row-main" });
        main.append(el("div", { class: "list-row-title" }, categoryLabel(k)));
        main.append(el("div", { class: "list-row-sub mono-text" }, `ID: ${b.folder_id}${b.relative ? ` / ${b.relative}` : ""}`));
        if (pfErr) main.append(el("div", { class: "list-row-sub text-warning" }, friendlyError(null, pfErr)));
        else if (pfOk) main.append(el("div", { class: "list-row-sub text-success" }, `${pfOk.name} (${pfOk.writable ? tr("可写", "Writable") : tr("只读", "Read-only")})`));
        const actions = el("div", { class: "list-row-actions" });
        const rm = el("button", { class: "btn btn-danger btn-sm", type: "button" }, tr("移除", "Remove"));
        rm.disabled = locked;
        rm.addEventListener("click", () => { delete state.mappingsDraft.folders[k]; state.mappingsDirty = true; renderMappings(); });
        actions.append(rm);
        row.append(main, actions);
        listEl.append(row);
      });
    }
    renderDriveBrowser();
    renderPreflightReport();
  }

  function renderDriveBrowser() {
    const crumbs = $("drive-breadcrumbs");
    clearEl(crumbs);
    state.driveStack.forEach((c, idx) => {
      const btn = el("button", { class: `crumb-btn${idx === state.driveStack.length - 1 ? " active" : ""}`, type: "button" }, c.name);
      btn.addEventListener("click", () => { state.driveStack = state.driveStack.slice(0, idx + 1); browseDrive(c.id, null, false); });
      crumbs.append(btn);
    });
    const cur = state.driveStack[state.driveStack.length - 1];
    $("drive-use-current-wrap").classList.toggle("hidden", !cur || cur.id === "root");
    $("drive-error-box").classList.toggle("hidden", !state.driveError);
    $("drive-error-box").textContent = state.driveError;

    const list = $("drive-folder-list");
    clearEl(list);
    if (!state.driveItems.length) {
      list.append(el("p", { class: "muted-text" }, state.snapshot.google.drive ? tr("此目录下没有子文件夹。", "No subfolders here.") : tr("请先在设置页授权 Google Drive。", "Authorize Google Drive in Settings first.")));
    } else {
      state.driveItems.forEach((it) => {
        const row = el("div", { class: "list-row" });
        const main = el("div", { class: "list-row-main" });
        main.append(el("div", { class: "list-row-title" }, it.name), el("div", { class: "list-row-sub" }, it.writable ? tr("可写", "Writable") : tr("只读", "Read-only")));
        const actions = el("div", { class: "list-row-actions" });
        const openBtn = el("button", { class: "btn btn-secondary btn-sm", type: "button" }, tr("打开", "Open"));
        openBtn.addEventListener("click", () => browseDrive(it.id, it.name, false));
        const pickBtn = el("button", { class: "btn btn-primary btn-sm", type: "button" }, tr("选择", "Select"));
        pickBtn.addEventListener("click", () => {
          $("input-map-folder-id").value = it.id;
          $("input-map-relative").value = "";
          if (!$("input-preset-root").value.trim()) $("input-preset-root").value = it.id;
          showToast(tr("已选中文件夹", "Folder selected."));
        });
        actions.append(openBtn, pickBtn);
        row.append(main, actions);
        list.append(row);
      });
    }
    $("btn-drive-more").classList.toggle("hidden", !state.driveNextPage);
  }

  function renderPreflightReport() {
    const body = $("preflight-report-body");
    clearEl(body);
    if (!state.preflight) {
      body.append(el("p", { class: "muted-text" }, tr("点击「检查目录」可验证各目录权限是否正常。", "Click Check Folders to verify permissions.")));
      return;
    }
    const rem = preflightRemainingSeconds();
    if (state.preflight.ok) {
      body.append(el("div", { class: `notice-banner ${rem > 0 ? "notice-success" : "notice-warning"}` },
        rem > 0 ? tr(`目录检查通过 · 剩余 ${formatDuration(rem)}`, `All checks passed · valid ${formatDuration(rem)}`)
          : tr("上次检查已过期，可直接启动或重新检查。", "Previous check expired.")));
    } else {
      body.append(el("div", { class: "notice-banner notice-danger" }, tr(`发现 ${Object.keys(state.preflight.errors || {}).length} 处问题`, `Found ${Object.keys(state.preflight.errors || {}).length} issue(s)`)));
      Object.entries(state.preflight.errors || {}).forEach(([k, v]) => {
        body.append(el("div", { class: "preflight-err-line" }, `• [${k}] ${friendlyError(null, v)}`));
      });
    }
  }

  function renderDownloads() {
    const cur = activeSession();
    const running = cur.phase === "running";
    $("downloads-not-running-banner").classList.toggle("hidden", running);
    $("dl-active-instance").textContent = displayGpuLabel(cur);

    const targetSelect = $("dl-target");
    const targets = writableModelTargets();
    const prevTarget = targetSelect.value || "loras";
    clearEl(targetSelect);
    targets.forEach((c) => targetSelect.append(el("option", { value: c }, categoryLabel(c))));
    targetSelect.value = targets.includes(prevTarget) ? prevTarget : (targets.includes("loras") ? "loras" : (targets[0] || ""));

    const sec = state.snapshot.secrets_configured || {};
    const civ = $("dl-civitai-badge");
    civ.className = `glass-badge ${sec.civitai_key ? "badge-success" : "badge-muted"}`;
    civ.textContent = sec.civitai_key ? tr("Civitai：已保存", "Civitai: Ready") : tr("Civitai：未配置", "Civitai: Not set");
    const hf = $("dl-hf-badge");
    hf.className = `glass-badge ${sec.huggingface_token ? "badge-success" : "badge-muted"}`;
    hf.textContent = sec.huggingface_token ? tr("Hugging Face：已保存", "Hugging Face: Ready") : tr("Hugging Face：未配置", "Hugging Face: Not set");

    updateDownloadLinkPreview();

    const tasks = Object.values(cur.tasks || {}).reverse();
    $("dl-tasks-count").textContent = String(tasks.length);
    const list = $("dl-tasks-list");
    clearEl(list);
    if (!tasks.length) {
      list.append(el("p", { class: "muted-text" }, tr("当前实例暂无下载任务。", "No downloads on this instance yet.")));
      return;
    }
    tasks.forEach((t) => {
      const card = el("div", { class: "glass-subtile" });
      const top = el("div", { class: "row-between" });
      const badgeCls = t.state === "succeeded" ? "badge-success" : t.state === "failed" ? "badge-danger" : "badge-info";
      const badgeTxt = t.state === "succeeded" ? tr("已完成", "Completed") : t.state === "failed" ? tr("未完成", "Failed") : tr("下载中", "Downloading");
      top.append(el("strong", { class: "truncate-text" }, t.filename || `#${String(t.id || "").slice(0, 10)}`), el("span", { class: `glass-badge ${badgeCls}` }, badgeTxt));
      card.append(top);
      const bytesTxt = t.total_bytes > 0 ? `${formatBytes(t.bytes)} / ${formatBytes(t.total_bytes)}` : formatBytes(t.bytes);
      card.append(el("div", { class: "list-row-sub" }, bytesTxt));
      if (t.state === "running") {
        const pct = t.total_bytes > 0 ? Math.min(100, Math.round((t.bytes / t.total_bytes) * 100)) : 0;
        const bar = el("progress", { class: "glass-progress mt-8", max: "100", value: String(pct) });
        card.append(bar);
      }
      if (t.sha256) card.append(el("div", { class: "list-row-sub text-success mono-text" }, `SHA-256: ${t.sha256}`));
      if (t.error) card.append(el("div", { class: "list-row-sub text-warning" }, friendlyError(null, t.error)));
      list.append(card);
    });
  }

  function openRawLogModal(ev) {
    const pretty = JSON.stringify(ev, null, 2);
    state.activeRawLogText = pretty;
    $("raw-log-title").textContent = `${eventTitle(ev.event)} (${ev.event || "event"})`;
    $("raw-log-subtitle").textContent = String(ev.at || "").replace("T", " ").replace("+00:00", "");
    $("raw-log-pre").textContent = pretty;
    $("raw-log-modal").classList.remove("hidden");
  }

  function renderEvents() {
    const cutoff = state.logsClearedBefore || "";
    const visible = cutoff ? state.events.filter((ev) => String(ev.at || "") > cutoff) : state.events;
    $("events-total-count").textContent = String(visible.length);
    $("btn-restore-logs-local").classList.toggle("hidden", !cutoff);

    const mini = $("dash-events-list");
    clearEl(mini);
    const recent = [...visible].reverse().slice(0, 5);
    if (!recent.length) {
      mini.append(el("p", { class: "muted-text" }, tr("暂无动态记录", "No activity yet.")));
    } else {
      recent.forEach((ev) => {
        const row = el("div", { class: "list-row list-row-clickable" });
        const main = el("div", { class: "list-row-main" });
        main.append(el("div", { class: "list-row-title" }, `${eventTitle(ev.event)}${ev.detail ? ` · ${detailLabel(ev.detail)}` : ""}`));
        const timeShort = String(ev.at || "").replace("T", " ").replace("+00:00", "").slice(11, 19);
        row.append(main, el("span", { class: "muted-label mono-text" }, timeShort));
        row.addEventListener("click", () => openRawLogModal(ev));
        mini.append(row);
      });
    }

    const full = $("events-full-list");
    clearEl(full);
    const list = [...visible].reverse().slice(0, 120);
    if (!list.length) {
      full.append(el("p", { class: "muted-text" }, tr("当前没有可显示的日志。", "No logs to display.")));
      return;
    }
    list.forEach((ev) => {
      const soft = isSoftTunnelWait(ev.error) || isSoftTunnelWait(ev.detail);
      const hasErr = Boolean(ev.error && !soft);
      const row = el("div", { class: `list-row list-row-clickable${hasErr ? " list-row-soft-warn" : soft ? " list-row-soft-info" : ""}` });
      const main = el("div", { class: "list-row-main" });
      const top = el("div", { class: "row-between" });
      top.append(el("strong", {}, eventTitle(ev.event)), el("span", { class: "muted-label mono-text" }, String(ev.at || "").replace("T", " ").replace("+00:00", "")));
      main.append(top);
      const meta = [ev.detail ? detailLabel(ev.detail) : null, ev.gpu, ev.progress != null ? `${ev.progress}%` : null].filter(Boolean).join(" · ");
      if (meta) main.append(el("div", { class: "list-row-sub" }, meta));
      if (soft) main.append(el("div", { class: "list-row-sub text-info" }, detailLabel(ev.detail || "waiting_public_tunnel")));
      if (hasErr) main.append(el("div", { class: "list-row-sub text-warning" }, friendlyError(ev.detail, ev.error)));
      main.append(el("div", { class: "muted-label" }, tr("点击查看完整日志 ↗", "Click for full details ↗")));
      row.append(main);
      row.addEventListener("click", () => openRawLogModal(ev));
      full.append(row);
    });
  }

  function renderReceipts() {
    const pending = state.snapshot.archive_pending || 0;
    const badge = $("logs-archive-badge");
    badge.textContent = pending > 0 ? tr(`待同步 ${pending}`, `Syncing ${pending}`) : tr("已同步", "Synced");
    badge.className = `glass-badge ${pending > 0 ? "badge-warning" : "badge-success"}`;

    const list = $("archive-receipts-list");
    clearEl(list);
    if (!state.archiveReceipts.length) {
      list.append(el("p", { class: "muted-text" }, tr("暂无发送记录", "No feedback sent yet.")));
      return;
    }
    state.archiveReceipts.forEach((r) => {
      const row = el("div", { class: "list-row" });
      const main = el("div", { class: "list-row-main" });
      main.append(el("div", { class: "list-row-title" }, `[${r.category}] ${r.preview || r.id.slice(0, 10)}`));
      main.append(el("div", { class: `list-row-sub ${r.state === "saved_to_drive" ? "text-success" : "text-warning"}` },
        r.state === "saved_to_drive" ? tr(`已同步至网盘 · ${r.saved_at || ""}`, `Saved to Drive · ${r.saved_at || ""}`) : tr("等待同步网盘…", "Queued for Drive sync...")));
      row.append(main);
      list.append(row);
    });
  }

  function renderPlugins() {
    const plugins = state.snapshot.plugins || [];
    const conflicts = state.snapshot.plugin_conflicts || [];
    const job = state.snapshot.plugin_deploy || null;
    const activeJobStates = new Set(["queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu"]);
    const jobActive = Boolean(job && activeJobStates.has(job.state));

    const dot = $("nav-plugins-dot");
    if (dot) dot.classList.toggle("hidden", !jobActive);

    const conflictBanner = $("plugins-conflicts-banner");
    conflictBanner.classList.toggle("hidden", conflicts.length === 0);
    if (conflicts.length) {
      conflictBanner.textContent = tr("已启用插件存在冲突：", "Conflicts among enabled plugins: ") + conflicts.map((c) => c.message).join(" | ");
    }

    $("btn-plugin-inspect").disabled = !state.token || state.pluginInspecting;
    $("btn-plugin-inspect").textContent = state.pluginInspecting ? tr("解析中…", "Inspecting...") : msgKey("pluginInspectBtn");
    $("plugin-inspect-error").classList.toggle("hidden", !state.pluginInspectError);
    $("plugin-inspect-error").textContent = state.pluginInspectError;

    const preview = state.pluginPreview;
    $("plugin-preview-panel").classList.toggle("hidden", !preview);
    if (preview) {
      const m = preview.manifest || {};
      const rt = m.runtime || {};
      $("plugin-preview-name").textContent = `${m.name || m.id} (v${m.version || "1.0.0"})`;
      $("plugin-preview-meta").textContent = [
        `ID: ${m.id}`,
        m.author ? `${tr("作者", "By")}: ${m.author}` : "",
        `${tr("来源", "Source")}: ${preview.provider}`,
        preview.already_installed ? tr("已安装（将更新）", "Installed (will update)") : "",
      ].filter(Boolean).join(" · ");
      $("plugin-preview-desc").textContent = m.description || "";

      const gpuBadge = $("plugin-preview-gpu");
      if (rt.recommended_gpu) {
        gpuBadge.classList.remove("hidden");
        gpuBadge.textContent = `${tr("推荐", "Rec")}: ${rt.recommended_gpu}${rt.min_vram_gb ? ` (${rt.min_vram_gb}GB+)` : ""}`;
      } else {
        gpuBadge.classList.add("hidden");
      }

      const warns = preview.warnings || [];
      $("plugin-preview-warnings").classList.toggle("hidden", warns.length === 0);
      if (warns.length) {
        $("plugin-preview-warnings").textContent = tr("安全提示：", "Security notice: ") + warns.map((w) => w.message).join(" ");
      }
      const pConf = preview.conflicts || [];
      $("plugin-preview-conflicts").classList.toggle("hidden", pConf.length === 0);
      if (pConf.length) {
        $("plugin-preview-conflicts").textContent = tr("冲突警告：", "Conflict warning: ") + pConf.map((c) => c.message).join(" ");
      }
      const missingCats = preview.missing_categories || [];
      const fNotice = $("plugin-preview-folders-notice");
      fNotice.classList.toggle("hidden", missingCats.length === 0);
      if (missingCats.length) {
        fNotice.textContent = preview.can_auto_create_folders
          ? tr(`将自动在根目录补建缺失目录：${missingCats.join(", ")}`, `Will auto-create missing folders: ${missingCats.join(", ")}`)
          : tr(`缺少网盘目录映射：${missingCats.join(", ")}，请在下方填写根目录 ID 或先前往网盘目录页配置。`, `Missing folder mappings: ${missingCats.join(", ")}. Enter a root folder ID below or map them in Drive Folders.`);
      }
      $("plugin-preview-root-wrap").classList.toggle("hidden", !(missingCats.length > 0 && !preview.can_auto_create_folders));

      const nodesList = $("plugin-preview-nodes-list");
      clearEl(nodesList);
      const wfs = m.workflows || [];
      const cnodes = m.custom_nodes || [];
      if (!wfs.length && !cnodes.length) {
        nodesList.append(el("p", { class: "muted-text" }, tr("未声明工作流或自定义节点。", "No workflows or custom nodes declared.")));
      } else {
        wfs.forEach((w) => {
          const r = el("div", { class: "list-row" });
          r.append(el("div", { class: "list-row-main" }, [
            el("div", { class: "list-row-title" }, `${tr("工作流", "Workflow")}: ${w.name || w.path}`),
            el("div", { class: "list-row-sub mono-text" }, w.path),
          ]));
          nodesList.append(r);
        });
        cnodes.forEach((n) => {
          const r = el("div", { class: "list-row" });
          const pinText = n.commit ? `SHA ${n.commit.slice(0, 8)}` : (n.ref ? `ref: ${n.ref}` : "HEAD");
          const cfgCount = (n.config_files || []).length + Object.keys(n.inline_config || {}).length;
          const badge = el("span", { class: `glass-badge ${n.commit ? "badge-success" : "badge-warning"}` }, n.commit ? tr("已锁版本", "Pinned") : tr("未锁 SHA", "Unpinned"));
          r.append(
            el("div", { class: "list-row-main" }, [
              el("div", { class: "list-row-title" }, `${tr("节点", "Node")}: ${n.name}`),
              el("div", { class: "list-row-sub mono-text" }, `${pinText}${cfgCount ? ` · ${cfgCount} ${tr("份配置", "config(s)")}` : ""}`),
            ]),
            badge
          );
          nodesList.append(r);
        });
      }

      const modelsList = $("plugin-preview-models-list");
      clearEl(modelsList);
      const pModels = preview.models || [];
      if (!pModels.length) {
        modelsList.append(el("p", { class: "muted-text" }, tr("该插件未声明额外模型。", "No models declared.")));
      } else {
        pModels.forEach((pm) => {
          const row = el("div", { class: "list-row" });
          const chk = el("input", { type: "checkbox", class: "glass-checkbox" });
          chk.checked = state.pluginSelectedModels.has(pm.id);
          chk.addEventListener("change", () => {
            if (chk.checked) state.pluginSelectedModels.add(pm.id);
            else state.pluginSelectedModels.delete(pm.id);
          });
          const left = el("div", { class: "plugin-model-check list-row-main" }, [
            chk,
            el("div", { class: "list-row-main" }, [
              el("div", { class: "list-row-title" }, `${pm.name || pm.resolved_filename || pm.id}${pm.required === false ? tr("（可选）", " (optional)") : ""}`),
              el("div", { class: "list-row-sub mono-text" }, `${pm.target}${pm.resolved_filename ? ` / ${pm.resolved_filename}` : ""}${pm.preload ? tr(" · SSD预热", " · SSD Preload") : ""}`),
            ]),
          ]);
          const statusBadge = pm.exists_on_drive === true
            ? el("span", { class: "glass-badge badge-success" }, tr("网盘已有", "On Drive"))
            : el("span", { class: "glass-badge badge-muted" }, tr("待下载", "Pending"));
          row.append(left, statusBadge);
          modelsList.append(row);
        });
      }
    }

    // Deploy job progress card
    const jobCard = $("plugin-deploy-card");
    jobCard.classList.toggle("hidden", !job);
    if (job) {
      const stateLabels = {
        queued: [tr("排队中", "Queued"), "badge-muted"],
        syncing_assets: [tr("同步目录与工作流", "Syncing Assets"), "badge-info"],
        launching_cpu: [tr("正在启动临时 CPU 实例", "Starting CPU Runtime"), "badge-info"],
        downloading: [tr("批量下载模型中", "Downloading Models"), "badge-info"],
        releasing_cpu: [tr("释放临时 CPU 实例", "Releasing CPU"), "badge-info"],
        succeeded: [tr("部署完成", "Completed"), "badge-success"],
        failed: [tr("部署未完成", "Failed"), "badge-danger"],
        cancelled: [tr("已取消", "Cancelled"), "badge-warning"],
      };
      const [label, cls] = stateLabels[job.state] || [job.state, "badge-muted"];
      $("plugin-deploy-badge").textContent = label;
      $("plugin-deploy-badge").className = `glass-badge ${cls}`;
      $("plugin-deploy-subtitle").textContent = `${job.plugin_name || job.plugin_id} · ${tr("工作流", "Workflows")}: ${job.workflows_synced || 0} · ${tr("已完成", "Done")}: ${(job.completed_models || 0) + (job.skipped_models || 0)}/${job.total_models || 0}`;
      $("btn-plugin-cancel-job").classList.toggle("hidden", !jobActive);
      $("plugin-deploy-error").classList.toggle("hidden", !job.error);
      $("plugin-deploy-error").textContent = job.error || "";

      const itemsEl = $("plugin-deploy-items");
      clearEl(itemsEl);
      (job.items || []).forEach((it) => {
        const row = el("div", { class: "list-row" });
        const main = el("div", { class: "list-row-main" });
        main.append(el("div", { class: "list-row-title" }, it.name || it.id));
        const sub = [`${it.target}${it.filename ? ` / ${it.filename}` : ""}`];
        if (it.bytes > 0) sub.push(it.total_bytes ? `${formatBytes(it.bytes)} / ${formatBytes(it.total_bytes)}` : formatBytes(it.bytes));
        if (it.error) sub.push(it.error);
        main.append(el("div", { class: "list-row-sub" }, sub.join(" · ")));
        if (it.state === "downloading" && it.total_bytes > 0) {
          const p = el("progress", { class: "glass-progress mt-8", max: "100" });
          p.value = Math.min(100, Math.round((it.bytes / it.total_bytes) * 100));
          main.append(p);
        }
        const stMap = {
          pending: [tr("等待", "Pending"), "badge-muted"],
          downloading: [tr("下载中", "Downloading"), "badge-info"],
          skipped_exists: [tr("已跳过（网盘已有）", "Skipped (Exists)"), "badge-success"],
          succeeded: [tr("已完成", "Done"), "badge-success"],
          failed: [tr("失败", "Failed"), "badge-danger"],
        };
        const [sTxt, sCls] = stMap[it.state] || [it.state, "badge-muted"];
        row.append(main, el("span", { class: `glass-badge ${sCls}` }, sTxt));
        itemsEl.append(row);
      });
    }

    // Installed plugins list
    $("plugins-count-badge").textContent = String(plugins.length);
    const listEl = $("plugins-installed-list");
    clearEl(listEl);
    if (!plugins.length) {
      listEl.append(el("p", { class: "muted-text" }, tr("暂未安装插件。在左侧粘贴插件仓库地址即可一键导入。", "No plugins installed yet. Paste a repository URL on the left to import.")));
      return;
    }
    plugins.forEach((p) => {
      const row = el("div", { class: "list-row" });
      const main = el("div", { class: "list-row-main" });
      main.append(el("div", { class: "list-row-title" }, `${p.name} (v${p.version})`));
      const meta = [
        `${p.custom_nodes_count || 0} ${tr("节点", "nodes")}`,
        `${p.models_count || 0} ${tr("模型", "models")}`,
        `${p.workflows_count || 0} ${tr("工作流", "workflows")}`,
        p.recommended_gpu ? `${tr("推荐", "Rec")} ${p.recommended_gpu}` : "",
        p.unpinned_nodes_count ? tr(`⚠ ${p.unpinned_nodes_count} 个节点未锁 SHA`, `⚠ ${p.unpinned_nodes_count} unpinned`) : "",
      ].filter(Boolean).join(" · ");
      main.append(el("div", { class: "list-row-sub" }, meta));
      if (p.description) main.append(el("div", { class: "list-row-sub" }, p.description));

      const actions = el("div", { class: "plugin-card-actions" });
      const toggleBtn = el("button", { class: `btn btn-sm ${p.enabled ? "btn-primary" : "btn-secondary"}`, type: "button" }, p.enabled ? tr("已启用", "Enabled") : tr("已停用", "Disabled"));
      toggleBtn.addEventListener("click", () => togglePluginEnabled(p.id, !p.enabled));
      const deployBtn = el("button", { class: "btn btn-secondary btn-sm", type: "button" }, tr("一键下载缺失模型", "Deploy Missing"));
      deployBtn.disabled = jobActive;
      deployBtn.addEventListener("click", () => deployInstalledPlugin(p));
      const updBtn = el("button", { class: "btn btn-secondary btn-sm", type: "button" }, tr("检查更新", "Update"));
      updBtn.addEventListener("click", () => updateInstalledPlugin(p.id));
      const delBtn = el("button", { class: "btn btn-danger btn-sm", type: "button" }, tr("卸载", "Uninstall"));
      delBtn.addEventListener("click", () => uninstallInstalledPlugin(p.id));
      actions.append(toggleBtn, deployBtn, updBtn, delBtn);
      main.append(actions);
      row.append(main);
      listEl.append(row);
    });
  }

  function renderSettings() {
    $("input-server-url").value = state.serverOrigin;
    $("btn-clear-token").classList.toggle("hidden", !state.token);
    $("conn-error-box").classList.toggle("hidden", !state.connectionError);
    $("conn-error-box").textContent = state.connectionError;

    $("oauth-drive-email").textContent = (state.snapshot.google && state.snapshot.google.drive) || tr("未授权", "Not linked");
    $("oauth-colab-email").textContent = (state.snapshot.google && state.snapshot.google.colab) || tr("未授权", "Not linked");

    const locked = hasAnyActiveSession();
    $("oauth-active-lock").classList.toggle("hidden", !locked);
    $("btn-begin-oauth").disabled = !state.token || locked;
    $("oauth-start-wrap").classList.toggle("hidden", Boolean(state.loginFlow));
    $("oauth-flow-panel").classList.toggle("hidden", !state.loginFlow);
    if (state.loginFlow) {
      $("oauth-step-desc").textContent = state.loginFlow.step === "colab"
        ? tr("第 2 步：打开 Colab 授权页面并粘贴授权码。", "Step 2: Open Colab auth page and paste code below.")
        : tr("第 1 步：请在浏览器完成 Google Drive 授权…", "Step 1: Complete Google Drive authorization in browser...");
      $("oauth-code-wrap").classList.toggle("hidden", state.loginFlow.step !== "colab");
    }

    const sec = state.snapshot.secrets_configured || {};
    const cStatus = $("sec-civitai-status");
    cStatus.textContent = sec.civitai_key ? tr("已保存", "Saved") : tr("未配置", "Not set");
    cStatus.className = `glass-badge ${sec.civitai_key ? "badge-success" : "badge-muted"}`;
    const hStatus = $("sec-hf-status");
    hStatus.textContent = sec.huggingface_token ? tr("已保存", "Saved") : tr("未配置", "Not set");
    hStatus.className = `glass-badge ${sec.huggingface_token ? "badge-success" : "badge-muted"}`;
  }

  // ==================== Event Bindings ====================

  function bindEvents() {
    document.querySelectorAll("[data-nav]").forEach((btn) => btn.addEventListener("click", () => switchSection(btn.dataset.nav)));
    document.querySelectorAll("[data-jump]").forEach((btn) => btn.addEventListener("click", () => switchSection(btn.dataset.jump)));
    document.querySelectorAll("[data-theme-set]").forEach((btn) => btn.addEventListener("click", () => applyTheme(btn.dataset.themeSet)));
    document.querySelectorAll("[data-lang-set]").forEach((btn) => btn.addEventListener("click", () => applyLanguage(btn.dataset.langSet)));

    $("toast-banner").addEventListener("click", () => $("toast-banner").classList.add("hidden"));
    $("top-refresh-btn").addEventListener("click", () => refreshState(false));
    $("offline-retry-btn").addEventListener("click", () => refreshState(false));
    $("btn-switcher-new").addEventListener("click", () => {
      switchSection("dashboard");
      $("launch-card").scrollIntoView({ behavior: "smooth" });
    });

    // Dashboard
    $("btn-refresh-hero").addEventListener("click", () => refreshState(false));
    $("btn-open-workbench-hero").addEventListener("click", () => { loadWorkbench(); switchSection("workbench"); });
    $("btn-go-downloads-hero").addEventListener("click", () => switchSection("downloads"));
    $("btn-stop-session").addEventListener("click", openStopModal);
    $("running-idle-slider").addEventListener("input", () => { $("running-idle-val").textContent = $("running-idle-slider").value; });
    $("btn-apply-running-idle").addEventListener("click", applyRunningIdle);
    $("chk-high-memory").addEventListener("change", (e) => { state.highMemory = Boolean(e.target.checked); });
    $("slider-idle").addEventListener("input", (e) => { state.idleMinutes = clampInt(e.target.value, 5, 120, 30); $("label-idle-val").textContent = `${state.idleMinutes} ${tr("分钟", "min")}`; });
    $("slider-max-runtime").addEventListener("input", (e) => { state.maxRuntimeMinutes = clampInt(e.target.value, 20, 720, 240); $("label-max-runtime-val").textContent = `${state.maxRuntimeMinutes} ${tr("分钟", "min")}`; });
    $("btn-dashboard-preflight").addEventListener("click", runPreflight);
    $("btn-start-session").addEventListener("click", startSession);
    $("btn-refresh-usage").addEventListener("click", refreshUsage);

    // Stop modal
    $("stop-modal-cancel").addEventListener("click", () => $("stop-modal").classList.add("hidden"));
    $("stop-modal-confirm").addEventListener("click", () => { $("stop-modal").classList.add("hidden"); stopSession(); });

    // Workbench / Canvas
    $("btn-wb-refresh-state").addEventListener("click", () => refreshState(false));
    $("btn-wb-toggle-url").addEventListener("click", () => { state.wbMaskUrl = !state.wbMaskUrl; renderWorkbench(); });
    $("btn-wb-toggle-pass").addEventListener("click", () => { state.wbMaskPass = !state.wbMaskPass; renderWorkbench(); });
    $("btn-wb-copy-pass").addEventListener("click", async () => {
      if (!state.workbench) return;
      try {
        await navigator.clipboard.writeText(state.workbench.password || "");
        showToast(tr(`已复制密码（账号：${state.workbench.username || "xicolab"}）`, `Password copied (user: ${state.workbench.username || "xicolab"})`));
      } catch {
        showToast(tr("请先点击「显示密码」手动复制", "Click Show to copy password manually."), true);
      }
    });
    $("btn-wb-reload-frame").addEventListener("click", () => {
      const f = $("wb-canvas-frame");
      if (state.workbench && f) f.src = state.workbench.url;
      else loadWorkbench();
    });
    $("btn-wb-fullscreen").addEventListener("click", enterCanvasFullscreen);
    $("btn-wb-exit-fullscreen").addEventListener("click", exitCanvasFullscreen);
    document.addEventListener("fullscreenchange", () => {
      if (!document.fullscreenElement && state.wbFullscreen) exitCanvasFullscreen();
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && state.wbFullscreen) exitCanvasFullscreen();
    });
    $("btn-wb-open-tab").addEventListener("click", () => {
      if (state.workbench) window.open(state.workbench.url, "_blank", "noopener,noreferrer");
    });
    $("btn-wb-stop").addEventListener("click", openStopModal);

    // Mappings
    $("btn-apply-preset").addEventListener("click", () => {
      const rootId = $("input-preset-root").value.trim();
      if (!FOLDER_ID_REGEX.test(rootId)) { showToast(tr("请先选择或填写有效的根目录 ID", "Enter or pick a valid root folder ID."), true); return; }
      state.mappingsDraft = standardPreset(rootId);
      state.mappingsDirty = true;
      syncMappingInputsFromDraft();
      renderMappings();
      showToast(tr("已套用目录模板，请点击保存", "Preset applied. Click Save Mappings to confirm."));
    });
    $("btn-add-mapping").addEventListener("click", () => {
      const cat = $("select-map-category").value;
      const fid = $("input-map-folder-id").value.trim();
      const rel = $("input-map-relative").value.trim();
      if (!cat || !FOLDER_ID_REGEX.test(fid)) { showToast(tr("请选择分类并填写有效的文件夹 ID", "Select a category and valid folder ID."), true); return; }
      if (!isValidRelativePath(rel)) { showToast(tr("子目录路径无效", "Invalid subfolder path."), true); return; }
      state.mappingsDraft.folders[cat] = { folder_id: fid, relative: rel };
      state.mappingsDirty = true;
      renderMappings();
    });
    ["input-bundle-sha", "input-req-sha", "input-req-nodes", "input-req-models"].forEach((id) => {
      $(id).addEventListener("input", () => { state.mappingsDirty = true; syncDraftFromMappingInputs(); });
    });
    $("btn-reset-mappings").addEventListener("click", () => {
      state.mappingsDraft = cloneMappings(state.snapshot.mappings);
      state.mappingsDirty = false;
      syncMappingInputsFromDraft();
      renderMappings();
    });
    $("btn-save-mappings").addEventListener("click", saveMappings);
    $("btn-run-preflight").addEventListener("click", runPreflight);
    $("btn-drive-refresh").addEventListener("click", () => {
      const cur = state.driveStack[state.driveStack.length - 1] || { id: "root" };
      browseDrive(cur.id, null, cur.id === "root");
    });
    $("btn-drive-use-current").addEventListener("click", () => {
      const cur = state.driveStack[state.driveStack.length - 1];
      if (!cur || cur.id === "root") return;
      $("input-map-folder-id").value = cur.id;
      $("input-map-relative").value = "";
      if (!$("input-preset-root").value.trim()) $("input-preset-root").value = cur.id;
      showToast(tr("已选中当前目录", "Current folder selected."));
    });
    $("btn-drive-more").addEventListener("click", () => {
      const cur = state.driveStack[state.driveStack.length - 1] || { id: "root" };
      if (state.driveNextPage) browseDrive(cur.id, null, false, state.driveNextPage);
    });

    // Downloads
    $("dl-url-input").addEventListener("input", updateDownloadLinkPreview);
    $("btn-dl-quick-civitai-save").addEventListener("click", async () => {
      const val = $("dl-quick-civitai-input").value.trim();
      $("dl-quick-civitai-input").value = "";
      if (val) await saveSecrets({ civitai_key: val });
    });
    $("btn-submit-download").addEventListener("click", submitDownload);

    // Plugins Center
    $("btn-plugin-inspect").addEventListener("click", inspectPluginRepo);
    $("btn-plugin-install-deploy").addEventListener("click", () => installPreviewedPlugin(true));
    $("btn-plugin-install-only").addEventListener("click", () => installPreviewedPlugin(false));
    $("btn-plugin-cancel-job").addEventListener("click", cancelActivePluginJob);
    $("btn-plugins-refresh").addEventListener("click", () => refreshState(false));

    // Logs & Feedback
    $("select-events-limit").addEventListener("change", (e) => { state.eventsLimit = clampInt(e.target.value, 1, 250, 70); refreshEvents(false); });
    $("btn-refresh-events").addEventListener("click", () => refreshEvents(false));
    $("btn-clear-logs-local").addEventListener("click", () => {
      const newest = state.events.reduce((m, ev) => (String(ev.at || "") > m ? String(ev.at || "") : m), "");
      state.logsClearedBefore = newest || new Date().toISOString();
      localStorage.setItem("xicolab_logs_cleared_before", state.logsClearedBefore);
      renderEvents();
      showToast(tr("已清理本机显示的日志", "Logs cleared on this device."));
    });
    $("btn-restore-logs-local").addEventListener("click", () => {
      state.logsClearedBefore = "";
      localStorage.removeItem("xicolab_logs_cleared_before");
      renderEvents();
      showToast(tr("已恢复显示日志", "Logs restored."));
    });
    $("raw-log-close").addEventListener("click", () => $("raw-log-modal").classList.add("hidden"));
    $("raw-log-modal").addEventListener("click", (e) => { if (e.target === $("raw-log-modal")) $("raw-log-modal").classList.add("hidden"); });
    $("raw-log-copy").addEventListener("click", async () => {
      if (!state.activeRawLogText) return;
      try { await navigator.clipboard.writeText(state.activeRawLogText); showToast(tr("已复制日志", "Log copied.")); } catch {}
    });
    $("btn-submit-feedback").addEventListener("click", submitFeedback);

    // Settings
    $("btn-toggle-token-vis").addEventListener("click", () => {
      const inp = $("input-pairing-token");
      const show = inp.type === "password";
      inp.type = show ? "text" : "password";
      $("btn-toggle-token-vis").textContent = show ? msgKey("hide") : msgKey("show");
    });
    $("chk-session-storage").addEventListener("change", (e) => {
      state.rememberInSession = Boolean(e.target.checked);
      if (!state.rememberInSession) sessionStorage.removeItem("xicolab_pairing_token");
      else if (state.token) sessionStorage.setItem("xicolab_pairing_token", state.token);
    });
    $("btn-save-connect").addEventListener("click", () => {
      try {
        const origin = validateOrigin($("input-server-url").value);
        const inputToken = $("input-pairing-token").value.trim();
        const effectiveToken = inputToken || state.token;
        if (!TOKEN_REGEX.test(effectiveToken)) {
          throw new Error(tr("配对令牌须为 32–128 位字母、数字、下划线或短横线", "Token must be 32–128 URL-safe characters."));
        }
        state.serverOrigin = origin;
        state.token = effectiveToken;
        $("input-pairing-token").value = "";
        localStorage.setItem("xicolab_server_origin", origin);
        if (state.rememberInSession) sessionStorage.setItem("xicolab_pairing_token", effectiveToken);
        state.connectionError = "";
        connectAndSync(true);
      } catch (err) {
        state.connectionError = err.message;
        renderSettings();
        showToast(err.message, true);
      }
    });
    $("btn-ping-server").addEventListener("click", async () => {
      try {
        state.rttMs = await measurePingMs();
        state.isConnected = true;
        state.isDisconnected = false;
        renderTopHeader();
        showToast(tr(`连接正常 · ${state.rttMs} ms`, `Connected · ${state.rttMs} ms`));
      } catch (err) {
        handleConnectionError(err, true);
      }
    });
    $("btn-clear-token").addEventListener("click", () => {
      clearTimeout(state.pollTimer);
      state.token = "";
      state.isConnected = false;
      state.isDisconnected = false;
      state.rttMs = null;
      state.workbench = null;
      sessionStorage.removeItem("xicolab_pairing_token");
      renderAll();
      showToast(tr("已清除本地配对令牌", "Pairing token cleared."));
    });
    $("btn-begin-oauth").addEventListener("click", beginOAuth);
    $("btn-oauth-open-url").addEventListener("click", () => {
      if (!state.loginFlow) return;
      const u = state.loginFlow.step === "colab" ? state.loginFlow.colabUrl : state.loginFlow.driveUrl;
      if (u) window.open(u, "_blank", "noopener,noreferrer");
    });
    $("btn-oauth-poll").addEventListener("click", () => pollOAuthOnce(false));
    $("btn-oauth-cancel").addEventListener("click", () => { clearInterval(state.loginPollTimer); state.loginFlow = null; renderSettings(); });
    $("btn-oauth-complete").addEventListener("click", completeOAuth);

    $("btn-save-civitai").addEventListener("click", () => {
      const val = $("input-civitai-key").value.trim();
      $("input-civitai-key").value = "";
      if (val) saveSecrets({ civitai_key: val });
    });
    $("btn-clear-civitai").addEventListener("click", () => saveSecrets({ civitai_key: null }));
    $("btn-save-hf").addEventListener("click", () => {
      const val = $("input-hf-token").value.trim();
      $("input-hf-token").value = "";
      if (val) saveSecrets({ huggingface_token: val });
    });
    $("btn-clear-hf").addEventListener("click", () => saveSecrets({ huggingface_token: null }));
  }

  function openStopModal() {
    const cur = activeSession();
    $("stop-modal-body").textContent = cur.busy
      ? tr("当前实例还有任务或下载正在运行，确认停止并释放吗？", "Tasks or downloads are running on this instance. Stop and release it anyway?")
      : tr("将保存网盘缓存并释放当前云端实例。", "Pending Drive writes will be flushed before releasing this instance.");
    $("stop-modal").classList.remove("hidden");
  }

  // ==================== Bootstrap ====================

  bindEvents();
  applyTheme(state.theme);
  applyLanguage(state.lang);
  if (state.token) connectAndSync(false);
})();
