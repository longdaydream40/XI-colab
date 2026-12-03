"use strict";

(() => {
// ==================== Module 1: Core, I18N, State, Helpers & API ====================

  const DEFAULT_SERVER_ORIGIN = "http://127.0.0.1:8765";
  const TOKEN_REGEX = /^[A-Za-z0-9_-]{32,128}$/;
  const FOLDER_ID_REGEX = /^[A-Za-z0-9_-]{8,160}$/;
  const SHA256_REGEX = /^[0-9a-fA-F]{64}$/;
  const FILENAME_REGEX = /^[\w][\w .()+,@-]{0,199}$/;
  const SLUG_REGEX = /^[a-z][a-z0-9_-]{0,39}$/;
  const NODE_NAME_REGEX = /^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$/;
  const WEIGHT_SUFFIXES = [".safetensors", ".gguf", ".pt", ".pth", ".ckpt", ".bin", ".onnx", ".sft"];
  const ACTIVE_PHASES = new Set(["queued", "allocating", "booting", "running", "stopping", "release_pending"]);
  const WRITABLE_KINDS = new Set(["logs", "input", "output", "workflows"]);
  const ACTIVE_JOB_STATES = new Set(["queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu"]);
  const QUICK_MODEL_CATEGORIES = [
    "checkpoints",
    "diffusion_models",
    "loras",
    "vae",
    "text_encoders",
    "controlnet",
    "upscale_models",
  ];
  const VALID_SECTIONS = new Set([
    "dashboard",
    "workbench",
    "mappings",
    "downloads",
    "plugins",
    "studio",
    "logs",
    "settings",
  ]);
  const MOBILE_SECONDARY_SECTIONS = new Set(["mappings", "studio", "logs", "settings"]);

  const GPU_SPECS = {
    CPU: {
      vram: "CPU · 0 GB VRAM",
      vramShort: "CPU",
      zh: "仅下载模型",
      en: "Downloads only",
      tierZh: "省算力",
      tierEn: "Low Cost",
      tier: "utility",
    },
    T4: {
      vram: "16 GB VRAM",
      vramShort: "16 GB",
      zh: "入门",
      en: "Entry",
      tierZh: "轻量",
      tierEn: "Entry",
      tier: "entry",
    },
    L4: {
      vram: "24 GB VRAM",
      vramShort: "24 GB",
      zh: "均衡",
      en: "Balanced",
      tierZh: "推荐",
      tierEn: "Recommended",
      tier: "balanced",
    },
    G4: {
      vram: "24 GB RTX PRO",
      vramShort: "24 GB",
      zh: "RTX PRO",
      en: "RTX PRO",
      tierZh: "进阶",
      tierEn: "Pro",
      tier: "pro",
    },
    A100: {
      vram: "40/80 GB VRAM",
      vramShort: "40/80 GB",
      zh: "大模型",
      en: "Large Models",
      tierZh: "高性能",
      tierEn: "High Perf",
      tier: "high",
    },
    H100: {
      vram: "80 GB HBM3",
      vramShort: "80 GB",
      zh: "旗舰",
      en: "Flagship",
      tierZh: "旗舰",
      tierEn: "Flagship",
      tier: "flagship",
    },
  };

  const I18N = {
    zh: {
      brandSub: "云端 ComfyUI 控制台",
      navGroupWorkspace: "工作区",
      navGroupSystem: "系统",
      navDashboard: "实例与启动",
      navWorkbench: "ComfyUI 画布",
      navMappings: "网盘目录",
      navDownloads: "模型下载",
      navPlugins: "插件中心",
      navStudio: "热重载开发台",
      navLogs: "日志与反馈",
      navSettings: "设置与授权",
      mobDashboard: "实例",
      mobWorkbench: "画布",
      mobMappings: "目录",
      mobDownloads: "下载",
      mobPlugins: "插件",
      mobStudio: "开发台",
      mobLogs: "日志",
      mobSettings: "设置",
      mobMore: "更多",
      mobMoreTitle: "更多功能",
      mobileMoreTitle: "更多功能",

      // Command palette
      cmdTrigger: "快捷命令",
      cmdPlaceholder: "搜索页面、操作或命令...",
      cmdFooterNav: "导航",
      cmdFooterSelect: "执行",
      cmdFooterClose: "关闭",
      cmdHintNav: "选择",
      cmdHintRun: "执行",
      cmdHintClose: "关闭",
      cmdEmpty: "未找到匹配的命令或页面",

      // Onboarding & lifecycle stepper & hero quick actions
      onboardStepConn: "连接本地控制端",
      onboardStepConnSub: "填入服务地址与配对令牌",
      onboardStepAuth: "授权 Google Drive 与 Colab",
      onboardStepAuthSub: "用于挂载网盘与调度实例",
      stepQueued: "排队",
      stepAllocating: "分配",
      stepBooting: "启动",
      stepRunning: "运行中",
      stepStopping: "回收",
      hotRestartBtn: "热重启 ComfyUI",
      hotRestartComfy: "热重启 ComfyUI",
      hotRestartShort: "热重启",
      hotRestarting: "正在热重启…",
      estHoursLeft: "预计可用时长",
      hoursLeftLabel: "按当前速率预计可用",
      readinessTitle: "环境就绪度",
      envReadinessTitle: "环境就绪度",
      envReadinessSub: "网盘目录与插件状态",
      pluginsReadiness: "已启用插件",
      managePlugins: "管理插件",

      // Workbench drawer & fullscreen
      credsToggle: "凭据",
      credsDrawerBtn: "凭据",
      copy: "复制",
      copyUser: "复制账号",
      copyUrl: "复制链接",
      fsCopyPass: "复制密码",
      fsRestart: "热重启",

      // Mappings search & dirty state
      driveSearchPlaceholder: "筛选当前目录...",
      unsavedChanges: "未保存更改",
      presetPreviewHint: "自动配置 logs、workflows、input、output 与 7 个模型目录",

      // Downloads enhancements
      launchCpuCta: "启动 CPU 下载实例",
      launchCpuQuick: "启动 CPU 下载实例",
      quickCategoriesLabel: "常用模型分类",
      quickCategoryLabel: "常用模型分类",
      clearUrl: "清空",

      // Plugins Center
      pluginsImportTitle: "导入插件仓库",
      pluginsImportSub: "粘贴含 xicolab-plugin.json 的仓库或清单链接",
      pluginRepoUrlLabel: "仓库地址或清单链接",
      pluginRepoPlaceholder: "https://github.com/owner/repo",
      pluginInspectBtn: "解析预览",
      pluginSampleFill: "填入示例",
      pluginSecurityPinned: "所有节点已锁定 Commit SHA",
      pluginSecurityUnpinned: "部分节点未锁定 Commit SHA",
      pluginRootIdLabel: "网盘根目录 ID（用于补建缺失目录）",
      pluginPreviewNodes: "自定义节点与工作流",
      pluginPreviewModels: "模型清单（网盘已有的会跳过）",
      pluginOptAutoFolders: "自动补建缺失网盘目录",
      pluginOptAutoCpu: "需要时自动启动并释放 CPU 实例",
      pluginInstallAndDeploy: "导入并部署",
      pluginInstallOnly: "仅导入配置",
      pluginDeployTitle: "部署进度",
      dstepFolders: "网盘目录",
      dstepWorkflows: "工作流",
      dstepCpu: "CPU 实例",
      dstepModels: "模型下载",
      pluginsInstalledTitle: "已安装插件",
      pluginsInstalledSub: "启用的插件会在 GPU 启动时自动部署",
      uninstallModalTitle: "确认卸载插件？",
      pluginUninstallTitle: "确认卸载插件？",
      uninstallDeleteWf: "同时删除已导入的网盘工作流文件",
      pluginUninstallDeleteWf: "同时删除已导入的网盘工作流文件",
      pluginUninstallDeleteWfSub: "网盘中的模型文件会保留",
      confirmUninstall: "确认卸载",
      pluginConfirmUninstall: "确认卸载",

      // Hot-Reload Studio
      studioTitle: "热重载开发台",
      studioNoGpu: "开发台需要一台运行中的 GPU 实例。",
      studioNoGpuBanner: "开发台需要一台运行中的 GPU 实例。",
      studioRefreshCaps: "刷新能力",
      studioDevModeOn: "开发模式 · 核心同步已解锁",
      studioDevModeOff: "安全模式 · 核心同步已锁定",
      studioRestartTitle: "ComfyUI 热重启",
      studioRestartSub: "不释放 GPU 与隧道，直接重启 ComfyUI",
      studioLogsTitle: "实时日志",
      studioLogTitle: "实时日志",
      studioLogSub: "ComfyUI、依赖与启动脚本输出",
      studioLogAutoPoll: "自动轮询",
      studioAutoPoll: "自动轮询",
      logSrcComfyui: "ComfyUI 主日志",
      logSrcPluginDeps: "插件依赖",
      logSrcDeps: "核心依赖",
      logSrcStartup: "启动引导",
      studioLogFilterPlaceholder: "过滤关键词，如 Traceback / ERROR",
      studioLogFilterPh: "过滤关键词，如 Traceback / ERROR",
      studioLogScrollBottom: "回到底部",
      scrollToBottom: "回到底部",
      studioSyncTitle: "代码热同步",
      studioSyncSub: "推送节点源码并热重启生效",
      studioSyncTabNode: "自定义节点",
      syncModeNode: "自定义节点",
      studioSyncTabCore: "ComfyUI 核心",
      syncModeCore: "ComfyUI 核心",
      studioSyncNodeLabel: "节点目录名（custom_nodes/<name>）",
      syncNodeNameLabel: "节点目录名（custom_nodes/<name>）",
      syncNodeNamePh: "my-custom-node",
      studioSyncCoreLocked: "修改 ComfyUI 核心需在控制端启用开发者模式（XICOLAB_DEV_MODE=1）。",
      syncCoreDevNotice: "修改 ComfyUI 核心需在控制端启用开发者模式（XICOLAB_DEV_MODE=1）。",
      studioSyncPathLabel: "相对文件路径",
      syncRelPathLabel: "相对文件路径",
      syncRelPathPh: "nodes/example.py",
      studioSyncDeleteLabel: "删除此文件",
      syncDeleteLabel: "删除此文件",
      syncDeleteSub: "推送时移除远端文件，无需内容",
      studioSyncContentLabel: "文件内容（UTF-8）",
      syncContentLabel: "文件内容（UTF-8）",
      syncContentPh: "# 粘贴文件内容",
      studioSyncStageBtn: "+ 加入队列",
      syncStageBtn: "+ 加入队列",
      studioSyncQueueTitle: "待推送文件",
      syncQueueTitle: "待推送文件",
      studioSyncAutoRestart: "推送后自动热重启 ComfyUI",
      syncAutoRestartLabel: "推送后自动热重启 ComfyUI",
      syncAutoRestartSub: "大批量文件自动分片推送",
      studioSyncPushBtn: "推送热同步",
      syncPushBtn: "推送热同步",
      studioSyncClearBtn: "清空队列",
      syncClearBtn: "清空队列",
      studioPipTitle: "安装 Python 依赖",
      studioPipSub: "追加 pip 包，PyTorch 与 CUDA 版本保持锁定",
      studioPipShield: "constraints.txt 保护",
      studioPipLabel: "Python 包（每行一个）",
      studioPipPkgLabel: "Python 包（每行一个）",
      studioPipPkgPh: "onnxruntime-gpu\ninsightface==0.7.3",
      studioPipHint: "示例：einops>=0.7.0  safetensors  omegaconf",
      studioPipAutoRestart: "安装后自动热重启 ComfyUI",
      studioPipRestartLabel: "安装后自动热重启 ComfyUI",
      studioPipRestartSub: "让新依赖立即生效",
      studioPipInstallBtn: "安装依赖",
      studioProxyTitle: "ComfyUI API 调试",
      studioProxySub: "经控制端隧道调用 ComfyUI REST 接口",
      studioProxyMethod: "方法",
      studioProxyPath: "接口路径",
      studioProxySend: "发送请求",
      studioProxyBody: "JSON 请求体",
      studioProxyBodyLabel: "JSON 请求体",
      studioProxyFormat: "格式化 JSON",
      studioProxyCopy: "复制 JSON",
      studioProxyResponse: "响应结果",

      // Logs filters
      logsSearchPlaceholder: "搜索事件、错误或会话 ID",
      eventsSearchPh: "搜索事件、错误或会话 ID",
      filterAll: "全部",
      filterErrors: "错误",
      filterDownloads: "下载",
      filterSessions: "实例",
      filterPlugins: "插件",

      // Settings shortcuts
      shortcutsTitle: "键盘快捷键",
      shortcutsSub: "在任意页面可用",
      shortcutCmd: "打开命令面板",
      shortcutViews: "切换到第 1–8 个页面",
      shortcutNav: "切换到第 1–8 个页面",
      shortcutFullscreen: "切换画布全屏",
      shortcutRefresh: "刷新状态",
      shortcutEsc: "关闭弹窗或退出全屏",

      // Core shell & views (original keys preserved 1:1)
      balanceShort: "算力余额",
      latencyShort: "延迟",
      themeTecho: "秋池",
      themeDark: "深色",
      themeLight: "浅色",
      themeTechoSub: "秋池 · 手帐",
      themeDarkSub: "深色 · 石墨",
      themeLightSub: "浅色 · 纸白",
      techoWelcomeTitle: "欢迎回到工作台 · XIcolab",
      techoWelcomeSub: "云端 ComfyUI 创作手帐 — 随时随地，从容开卡。",
      refresh: "刷新",
      reconnect: "重连",
      newInstance: "+ 新建实例",
      welcomeTitle: "欢迎使用 XIcolab",
      welcomeSub: "在设置中连接控制端并完成 Google 授权",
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
      launchCardSub: "可同时运行多台实例，CPU 模式用于下载模型",
      highMemCheck: "大内存模式",
      highMemHint: "按需开启",
      idleSettingLabel: "空闲自动关机",
      maxRuntimeSettingLabel: "最长运行时限",
      maxRuntimeNote: "到达时限后自动保存并释放实例。",
      optionalPreflight: "网盘自检",
      launchNow: "立即启动",
      usageTitle: "Colab 计算单元",
      usageSub: "账号余额与消耗速率",
      balanceLabel: "剩余额度",
      burnRateLabel: "消耗速率",
      usageStale: "当前为缓存余额，稍后自动更新。",
      preflightTitle: "网盘目录状态",
      manageFolders: "管理目录",
      recentEventsTitle: "近期动态",
      allLogs: "全部日志",
      canvasNotReady: "画布尚未就绪",
      canvasNotReadySub: "启动 GPU 实例后即可在此使用 ComfyUI 画布。",
      goDashboard: "前往实例页",
      showUrl: "显示",
      hideUrl: "隐藏",
      copyPassword: "复制密码",
      reloadCanvas: "刷新画布",
      fullscreen: "全屏显示",
      exitFullscreen: "退出全屏 (Esc)",
      openBrowser: "新标签页打开",
      authUserLabel: "账号：",
      authPassLabel: "密码：",
      showPass: "显示密码",
      hidePass: "隐藏密码",
      authBrowserTip: "若浏览器要求登录，粘贴已复制的密码即可。",
      mappingsLocked: "实例运行中，目录配置已锁定。",
      presetTitle: "快捷目录模板",
      presetSub: "选择根目录，一键生成常用目录",
      rootIdPlaceholder: "选择或粘贴根目录 ID",
      applyPreset: "套用模板",
      mappingsTitle: "云盘目录映射",
      mappingsSub: "模型、工作流与输出对应的网盘目录",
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
      driveBrowserSub: "浏览并选择要绑定的目录",
      selectCurrentFolder: "选用当前目录",
      loadMore: "加载更多",
      checkResultTitle: "检查结果",
      dlNeedRunning: "请先启动一台实例，推荐 CPU 下载模式。",
      downloadsTitle: "下载模型到网盘",
      downloadsSub: "粘贴 Civitai、Hugging Face 或 HTTPS 链接",
      pasteLinkLabel: "模型链接",
      quickCivitaiHint: "下载 Civitai 模型需要 API Key，可在 civitai.com/user/account 生成。",
      saveKey: "保存密钥",
      targetCategoryLabel: "保存到分类",
      targetInstanceLabel: "执行下载的实例",
      advancedOptions: "高级选项",
      filenameLabel: "自定义文件名（可选）",
      formatLabel: "文件格式",
      fileIdLabel: "Civitai 文件 ID（可选）",
      sha256Label: "SHA-256 校验码（可选）",
      credStatusTitle: "下载站点密钥",
      manageKeys: "管理密钥",
      taskListTitle: "下载进度",
      logsTitle: "运行日志",
      logsSub: "点击记录查看详情，清理仅影响本浏览器",
      clearLocal: "清理",
      restoreLocal: "恢复",
      rawLogHeader: "完整原始日志",
      copyRaw: "复制日志",
      close: "关闭",
      feedbackTitle: "问题反馈",
      feedbackSub: "提交后保存到网盘日志目录",
      categoryLabel: "分类",
      fbIssue: "问题排查",
      fbGeneral: "常规建议",
      fbMapping: "网盘目录",
      fbDownload: "模型下载",
      fbContentLabel: "说明内容",
      submitFeedback: "发送反馈",
      receiptsTitle: "发送记录",
      languageTitle: "界面语言 / Language",
      languageSub: "切换中文或英文界面",
      themeTitle: "外观主题",
      themeSub: "秋池手帐、深色或浅色",
      connectionTitle: "控制端连接",
      connectionSub: "控制端地址与配对令牌",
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
      googleAuthSub: "分两步授权 Drive 与 Colab",
      step1Drive: "第 1 步 · Drive",
      step2Colab: "第 2 步 · Colab",
      oauthLocked: "请先停止运行中的实例再切换 Google 账号。",
      beginAuth: "开始 / 重新授权",
      openAuthPage: "打开授权页",
      checkAuth: "检查进度",
      cancel: "取消",
      pasteCallbackLabel: "粘贴浏览器回调地址（若跳转 127.0.0.1 无法访问，直接复制地址栏完整链接）",
      submitCallback: "提交回调",
      pasteCodeLabel: "粘贴授权码",
      submitCode: "提交",
      siteKeysTitle: "模型站点密钥",
      siteKeysSub: "用于 Civitai 与 Hugging Face 授权下载",
      save: "保存",
      clear: "清除",
      stopModalTitle: "确认停止实例？",
      confirmStop: "确认停止",
    },
    en: {
      brandSub: "Cloud ComfyUI Studio",
      navGroupWorkspace: "Workspace",
      navGroupSystem: "System",
      navDashboard: "Instances",
      navWorkbench: "Canvas",
      navMappings: "Drive Folders",
      navDownloads: "Downloads",
      navPlugins: "Plugins",
      navStudio: "Hot-Reload Studio",
      navLogs: "Logs & Feedback",
      navSettings: "Settings",
      mobDashboard: "Home",
      mobWorkbench: "Canvas",
      mobMappings: "Drive",
      mobDownloads: "Models",
      mobPlugins: "Plugins",
      mobStudio: "Studio",
      mobLogs: "Logs",
      mobSettings: "Settings",
      mobMore: "More",
      mobMoreTitle: "More Views",
      mobileMoreTitle: "More Views",

      // Command palette
      cmdTrigger: "Command Palette",
      cmdPlaceholder: "Search views and actions...",
      cmdFooterNav: "Navigate",
      cmdFooterSelect: "Run",
      cmdFooterClose: "Close",
      cmdHintNav: "Navigate",
      cmdHintRun: "Run",
      cmdHintClose: "Close",
      cmdEmpty: "No matching commands or views",

      // Onboarding & lifecycle stepper & hero quick actions
      onboardStepConn: "Connect Local Controller",
      onboardStepConnSub: "Enter server address and pairing token",
      onboardStepAuth: "Authorize Google Drive & Colab",
      onboardStepAuthSub: "Needed for Drive mounts and runtimes",
      stepQueued: "Queued",
      stepAllocating: "Allocating",
      stepBooting: "Booting",
      stepRunning: "Running",
      stepStopping: "Releasing",
      hotRestartBtn: "Hot-Restart ComfyUI",
      hotRestartComfy: "Hot-Restart ComfyUI",
      hotRestartShort: "Restart",
      hotRestarting: "Hot-Restarting...",
      estHoursLeft: "Est. Hours Left",
      hoursLeftLabel: "Est. time at current rate",
      readinessTitle: "Environment Readiness",
      envReadinessTitle: "Environment Readiness",
      envReadinessSub: "Drive folders and plugin status",
      pluginsReadiness: "Enabled Plugins",
      managePlugins: "Manage Plugins",

      // Workbench drawer & fullscreen
      credsToggle: "Credentials",
      credsDrawerBtn: "Creds",
      copy: "Copy",
      copyUser: "Copy User",
      copyUrl: "Copy URL",
      fsCopyPass: "Copy Pass",
      fsRestart: "Hot-Restart",

      // Mappings search & dirty state
      driveSearchPlaceholder: "Filter current folder...",
      unsavedChanges: "Unsaved changes",
      presetPreviewHint: "Sets up logs, workflows, input, output and 7 model folders",

      // Downloads enhancements
      launchCpuCta: "Launch CPU Downloader",
      launchCpuQuick: "Launch CPU Downloader",
      quickCategoriesLabel: "Quick Categories",
      quickCategoryLabel: "Quick Categories",
      clearUrl: "Clear",

      // Plugins Center
      pluginsImportTitle: "Import Plugin Repository",
      pluginsImportSub: "Paste a repo or manifest URL with xicolab-plugin.json",
      pluginRepoUrlLabel: "Repository or Manifest URL",
      pluginRepoPlaceholder: "https://github.com/owner/repo",
      pluginInspectBtn: "Inspect",
      pluginSampleFill: "Use Sample",
      pluginSecurityPinned: "All nodes pinned to a commit SHA",
      pluginSecurityUnpinned: "Some nodes are not pinned to a commit SHA",
      pluginRootIdLabel: "Drive root folder ID (for missing folders)",
      pluginPreviewNodes: "Custom Nodes & Workflows",
      pluginPreviewModels: "Models (files already on Drive are skipped)",
      pluginOptAutoFolders: "Auto-create missing Drive folders",
      pluginOptAutoCpu: "Auto-launch and release a CPU runtime if needed",
      pluginInstallAndDeploy: "Import & Deploy",
      pluginInstallOnly: "Import Only",
      pluginDeployTitle: "Deploy Progress",
      dstepFolders: "Folders",
      dstepWorkflows: "Workflows",
      dstepCpu: "CPU Runtime",
      dstepModels: "Models",
      pluginsInstalledTitle: "Installed Plugins",
      pluginsInstalledSub: "Enabled plugins deploy automatically on GPU launch",
      uninstallModalTitle: "Uninstall Plugin?",
      pluginUninstallTitle: "Uninstall Plugin?",
      uninstallDeleteWf: "Also delete synced workflow files from Drive",
      pluginUninstallDeleteWf: "Also delete synced workflow files from Drive",
      pluginUninstallDeleteWfSub: "Model files on Drive are kept",
      confirmUninstall: "Uninstall",
      pluginConfirmUninstall: "Uninstall",

      // Hot-Reload Studio
      studioTitle: "Hot-Reload Studio",
      studioNoGpu: "The Studio needs a running GPU instance.",
      studioNoGpuBanner: "The Studio needs a running GPU instance.",
      studioRefreshCaps: "Refresh",
      studioDevModeOn: "Dev mode · Core sync unlocked",
      studioDevModeOff: "Safe mode · Core sync locked",
      studioRestartTitle: "ComfyUI Hot-Restart",
      studioRestartSub: "Restart ComfyUI without releasing the GPU",
      studioLogsTitle: "Live Logs",
      studioLogTitle: "Live Logs",
      studioLogSub: "Output from ComfyUI, dependencies and startup",
      studioLogAutoPoll: "Auto-poll",
      studioAutoPoll: "Auto-poll",
      logSrcComfyui: "ComfyUI Log",
      logSrcPluginDeps: "Plugin Deps",
      logSrcDeps: "Core Deps",
      logSrcStartup: "Startup",
      studioLogFilterPlaceholder: "Filter, e.g. Traceback / ERROR",
      studioLogFilterPh: "Filter, e.g. Traceback / ERROR",
      studioLogScrollBottom: "Jump to Bottom",
      scrollToBottom: "Jump to Bottom",
      studioSyncTitle: "Code Hot-Sync",
      studioSyncSub: "Push node source and hot-reload",
      studioSyncTabNode: "Custom Node",
      syncModeNode: "Custom Node",
      studioSyncTabCore: "ComfyUI Core",
      syncModeCore: "ComfyUI Core",
      studioSyncNodeLabel: "Node folder (custom_nodes/<name>)",
      syncNodeNameLabel: "Node folder (custom_nodes/<name>)",
      syncNodeNamePh: "my-custom-node",
      studioSyncCoreLocked: "Editing ComfyUI core requires controller dev mode (XICOLAB_DEV_MODE=1).",
      syncCoreDevNotice: "Editing ComfyUI core requires controller dev mode (XICOLAB_DEV_MODE=1).",
      studioSyncPathLabel: "Relative File Path",
      syncRelPathLabel: "Relative File Path",
      syncRelPathPh: "nodes/example.py",
      studioSyncDeleteLabel: "Delete this file",
      syncDeleteLabel: "Delete this file",
      syncDeleteSub: "Removes the remote file on push",
      studioSyncContentLabel: "File content (UTF-8)",
      syncContentLabel: "File content (UTF-8)",
      syncContentPh: "# Paste file content",
      studioSyncStageBtn: "+ Stage Change",
      syncStageBtn: "+ Stage Change",
      studioSyncQueueTitle: "Staged Files",
      syncQueueTitle: "Staged Files",
      studioSyncAutoRestart: "Hot-restart ComfyUI after push",
      syncAutoRestartLabel: "Hot-restart ComfyUI after push",
      syncAutoRestartSub: "Large batches are chunked automatically",
      studioSyncPushBtn: "Push Hot-Sync",
      syncPushBtn: "Push Hot-Sync",
      studioSyncClearBtn: "Clear Queue",
      syncClearBtn: "Clear Queue",
      studioPipTitle: "Install Python Packages",
      studioPipSub: "Add pip packages; PyTorch and CUDA stay pinned",
      studioPipShield: "constraints.txt protected",
      studioPipLabel: "Packages (one per line)",
      studioPipPkgLabel: "Packages (one per line)",
      studioPipPkgPh: "onnxruntime-gpu\ninsightface==0.7.3",
      studioPipHint: "Example: einops>=0.7.0  safetensors  omegaconf",
      studioPipAutoRestart: "Hot-restart ComfyUI after install",
      studioPipRestartLabel: "Hot-restart ComfyUI after install",
      studioPipRestartSub: "Make new packages available immediately",
      studioPipInstallBtn: "Install Packages",
      studioProxyTitle: "ComfyUI API Proxy",
      studioProxySub: "Call ComfyUI REST endpoints via the controller",
      studioProxyMethod: "Method",
      studioProxyPath: "Endpoint Path",
      studioProxySend: "Send Request",
      studioProxyBody: "JSON Request Body",
      studioProxyBodyLabel: "JSON Request Body",
      studioProxyFormat: "Format JSON",
      studioProxyCopy: "Copy JSON",
      studioProxyResponse: "Response",

      // Logs filters
      logsSearchPlaceholder: "Search events, errors or session IDs",
      eventsSearchPh: "Search events, errors or session IDs",
      filterAll: "All",
      filterErrors: "Errors",
      filterDownloads: "Downloads",
      filterSessions: "Instances",
      filterPlugins: "Plugins",

      // Settings shortcuts
      shortcutsTitle: "Keyboard Shortcuts",
      shortcutsSub: "Available on every page",
      shortcutCmd: "Open command palette",
      shortcutViews: "Go to views 1–8",
      shortcutNav: "Go to views 1–8",
      shortcutFullscreen: "Toggle canvas fullscreen",
      shortcutRefresh: "Refresh status",
      shortcutEsc: "Close dialogs or exit fullscreen",

      // Core shell & views (original keys preserved 1:1)
      balanceShort: "Balance",
      latencyShort: "Latency",
      themeTecho: "Techo",
      themeDark: "Dark",
      themeLight: "Light",
      themeTechoSub: "Autumn · Techo",
      themeDarkSub: "Dark · Graphite",
      themeLightSub: "Light · Paper",
      techoWelcomeTitle: "Welcome to XIcolab",
      techoWelcomeSub: "Cloud ComfyUI Studio — calm, crafted, ready anywhere.",
      refresh: "Refresh",
      reconnect: "Reconnect",
      newInstance: "+ New Instance",
      welcomeTitle: "Welcome to XIcolab",
      welcomeSub: "Connect your controller and authorize Google in Settings",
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
      launchCardSub: "Run several instances; use CPU mode for downloads",
      highMemCheck: "High RAM",
      highMemHint: "Optional",
      idleSettingLabel: "Auto-stop on Idle",
      maxRuntimeSettingLabel: "Max Runtime",
      maxRuntimeNote: "Instances save and release at max runtime.",
      optionalPreflight: "Check Drive",
      launchNow: "Launch Instance",
      usageTitle: "Colab Compute Units",
      usageSub: "Balance and burn rate",
      balanceLabel: "Balance",
      burnRateLabel: "Burn Rate",
      usageStale: "Cached balance; refreshing shortly.",
      preflightTitle: "Drive Folders",
      manageFolders: "Manage Folders",
      recentEventsTitle: "Recent Activity",
      allLogs: "All Logs",
      canvasNotReady: "Canvas Not Ready",
      canvasNotReadySub: "Launch a GPU instance to use the ComfyUI canvas here.",
      goDashboard: "Go to Instances",
      showUrl: "Show",
      hideUrl: "Hide",
      copyPassword: "Copy Password",
      reloadCanvas: "Reload",
      fullscreen: "Fullscreen",
      exitFullscreen: "Exit Fullscreen (Esc)",
      openBrowser: "Open in New Tab",
      authUserLabel: "User: ",
      authPassLabel: "Password: ",
      showPass: "Show",
      hidePass: "Hide",
      authBrowserTip: "If the browser asks to sign in, paste the copied password.",
      mappingsLocked: "Folder mappings are locked while an instance is running.",
      presetTitle: "Quick Folder Preset",
      presetSub: "Pick a root folder to create standard folders",
      rootIdPlaceholder: "Pick or paste Root Folder ID",
      applyPreset: "Apply Preset",
      mappingsTitle: "Drive Folder Mappings",
      mappingsSub: "Drive folders for models, workflows and outputs",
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
      driveBrowserSub: "Browse and select folders to map",
      selectCurrentFolder: "Select Current Folder",
      loadMore: "Load More",
      checkResultTitle: "Check Result",
      dlNeedRunning: "Start an instance first. CPU Download Mode is recommended.",
      downloadsTitle: "Download Models to Drive",
      downloadsSub: "Paste a Civitai, Hugging Face or HTTPS link",
      pasteLinkLabel: "Model Link",
      quickCivitaiHint: "Civitai downloads need an API key. Create one at civitai.com/user/account.",
      saveKey: "Save Key",
      targetCategoryLabel: "Save to Category",
      targetInstanceLabel: "Download Instance",
      advancedOptions: "Advanced Options",
      filenameLabel: "Custom Filename (optional)",
      formatLabel: "Format",
      fileIdLabel: "Civitai File ID (optional)",
      sha256Label: "Expected SHA-256 (optional)",
      credStatusTitle: "Site Credentials",
      manageKeys: "Manage Keys",
      taskListTitle: "Download Progress",
      logsTitle: "Event Log",
      logsSub: "Click an entry for details; Clear affects this browser only",
      clearLocal: "Clear",
      restoreLocal: "Restore",
      rawLogHeader: "Raw Event Log",
      copyRaw: "Copy Log",
      close: "Close",
      feedbackTitle: "Feedback",
      feedbackSub: "Saved to your Drive logs folder",
      categoryLabel: "Category",
      fbIssue: "Issue",
      fbGeneral: "General",
      fbMapping: "Folders",
      fbDownload: "Downloads",
      fbContentLabel: "Message",
      submitFeedback: "Send Feedback",
      receiptsTitle: "Submitted",
      languageTitle: "Language / 界面语言",
      languageSub: "Switch between Chinese and English",
      themeTitle: "Appearance",
      themeSub: "Autumn Techo, Dark or Light",
      connectionTitle: "Controller Connection",
      connectionSub: "Controller address and pairing token",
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
      googleAuthSub: "Authorize Drive and Colab in two steps",
      step1Drive: "Step 1 · Drive",
      step2Colab: "Step 2 · Colab",
      oauthLocked: "Stop active instances before changing Google account.",
      beginAuth: "Authorize / Re-link",
      openAuthPage: "Open Auth Page",
      checkAuth: "Check Status",
      cancel: "Cancel",
      pasteCallbackLabel: "Paste callback URL from browser address bar (if 127.0.0.1 fails to load)",
      submitCallback: "Submit URL",
      pasteCodeLabel: "Paste Authorization Code",
      submitCode: "Submit",
      siteKeysTitle: "Model Site Keys",
      siteKeysSub: "Used for authenticated Civitai and Hugging Face downloads",
      save: "Save",
      clear: "Clear",
      stopModalTitle: "Stop Instance?",
      confirmStop: "Stop & Release",
    },
  };

  function resolveStorage(kind) {
    try {
      return kind === "session" ? window.sessionStorage : window.localStorage;
    } catch {
      return null;
    }
  }

  function storageGet(kind, key, fallback = null) {
    try {
      const store = resolveStorage(kind);
      if (!store) return fallback;
      const val = store.getItem(key);
      return val === null ? fallback : val;
    } catch {
      return fallback;
    }
  }

  function storageSet(kind, key, value) {
    try {
      const store = resolveStorage(kind);
      if (store) store.setItem(key, String(value));
    } catch {
      // Ignore storage quota or SecurityError in restricted browsing modes
    }
  }

  function storageRemove(kind, key) {
    try {
      const store = resolveStorage(kind);
      if (store) store.removeItem(key);
    } catch {
      // Ignore storage SecurityError in restricted browsing modes
    }
  }

  function isHostedHttpOrigin() {
    return (
      (window.location.protocol === "http:" || window.location.protocol === "https:") &&
      Boolean(window.location.origin && window.location.origin !== "null")
    );
  }

  function defaultOrigin() {
    if (isHostedHttpOrigin()) {
      return window.location.origin;
    }
    return DEFAULT_SERVER_ORIGIN;
  }

  function makeEmptySnapshot() {
    return {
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
    };
  }

  const VALID_THEMES = new Set(["autumn-techo", "obsidian-luxe", "peach-souffle"]);
  function resolveTheme(raw) {
    return VALID_THEMES.has(raw) ? raw : "autumn-techo";
  }

  const state = {
    lang: storageGet("local", "xicolab_lang") === "en" ? "en" : "zh",
    theme: resolveTheme(storageGet("local", "xicolab_theme")),
    section: "dashboard",
    serverOrigin: storageGet("local", "xicolab_server_origin") || defaultOrigin(),
    token: storageGet("session", "xicolab_pairing_token") || "",
    rememberInSession: true,
    isConnected: false,
    isDisconnected: false,
    connectionError: "",
    rttMs: null,
    pollErrorCount: 0,
    pollHaltedAuth: false,

    capabilities: makeDefaultCapabilities(),

    snapshot: makeEmptySnapshot(),
    selectedSessionId: null,
    pluginPreview: null,
    pluginInspecting: false,
    pluginInspectError: "",
    pluginSelectedModels: new Set(),
    uninstallTargetPlugin: null,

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
    wbCredsOpen: false,

    mappingsDraft: { folders: {}, bundle_sha256: "", requirements_sha256: "", required_nodes: [], required_models: {} },
    mappingsDirty: false,

    driveStack: [{ id: "root", name: "我的云端硬盘" }],
    driveItems: [],
    driveNextPage: null,
    driveLoading: false,
    driveError: "",
    driveSearch: "",

    loginFlow: null,
    events: [],
    logsClearedBefore: storageGet("local", "xicolab_logs_cleared_before") || "",
    eventsLimit: 70,
    eventsSearch: "",
    eventsFilter: "all",
    activeRawLogText: "",
    archiveReceipts: [],

    cmdOpen: false,
    cmdQuery: "",
    cmdActiveIdx: 0,
    cmdItems: [],
    mobileSheetOpen: false,

    studio: {
      logSource: "comfyui",
      logTail: 200,
      logText: "",
      logLines: 0,
      logTruncated: false,
      logFilter: "",
      logAutoPoll: false,
      logPollActive: false,
      logPollTimer: null,
      logLoading: false,
      logError: "",
      logSessionId: null,
      syncMode: "node",
      syncNodeName: "",
      syncQueue: [],
      syncing: false,
      syncResult: "",
      syncResultTone: "info",
      pipRunning: false,
      pipResult: "",
      pipResultTone: "info",
      proxyRunning: false,
      proxyStatus: null,
      proxyLatencyMs: null,
      proxyOutput: "",
      proxyError: "",
      restarting: false,
      lastRestartMs: null,
      restartResult: "",
      restartResultTone: "info",
    },

    pollTimer: null,
    loginPollTimer: null,
    archivePollTimer: null,
    toastTimer: null,
  };

  let connectionEpoch = 0;
  let connectionAbortController = new AbortController();
  let stateSyncSeq = 0;
  let workbenchLoadSeq = 0;
  let driveBrowseSeq = 0;
  let studioLogSeq = 0;
  let eventsRefreshSeq = 0;
  const dirtySections = new Set(VALID_SECTIONS);

  function resetConnectionEpoch() {
    connectionEpoch += 1;
    stateSyncSeq += 1;
    workbenchLoadSeq += 1;
    driveBrowseSeq += 1;
    studioLogSeq += 1;
    eventsRefreshSeq += 1;
    state.driveLoading = false;
    if (state.studio) state.studio.logLoading = false;
    try {
      connectionAbortController.abort();
    } catch {
      // Ignore abort errors
    }
    connectionAbortController = new AbortController();
    return connectionEpoch;
  }

  function isAbortedError(err, myEpoch) {
    return myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted");
  }

  function makeDefaultCapabilities() {
    return {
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
      hot_reload: true,
      dev_mode: false,
      plugin_protocol: 1,
    };
  }

  // ==================== Safe DOM & SVG Helpers ====================

  const $ = (id) => document.getElementById(id);
  const isEn = () => state.lang === "en";
  const tr = (zh, en) => (isEn() ? en : zh);
  const msgKey = (k) => (I18N[state.lang] && I18N[state.lang][k]) || I18N.zh[k] || k;

  function clearEl(node) {
    if (!node) return;
    while (node.firstChild) node.removeChild(node.firstChild);
  }

  function el(tag, attrs = {}, children = null) {
    const node = document.createElement(tag);
    Object.entries(attrs || {}).forEach(([k, v]) => {
      if (k === "style" || k.startsWith("on")) return;
      if (k === "class") {
        node.className = v || "";
      } else if (k === "dataset" && v && typeof v === "object") {
        Object.entries(v).forEach(([dk, dv]) => {
          if (dv !== undefined && dv !== null) node.dataset[dk] = String(dv);
        });
      } else if (typeof v === "boolean") {
        if (v) node.setAttribute(k, "");
      } else if (v !== undefined && v !== null) {
        node.setAttribute(k, String(v));
      }
    });
    if (children !== null && children !== undefined) {
      if (Array.isArray(children)) {
        children.forEach((c) => {
          if (c !== null && c !== undefined) {
            node.append(typeof c === "string" || typeof c === "number" ? document.createTextNode(String(c)) : c);
          }
        });
      } else if (children instanceof Node) {
        node.append(children);
      } else {
        node.textContent = String(children);
      }
    }
    return node;
  }

  const SVG_NS = "http://www.w3.org/2000/svg";
  const SVG_ICON_SHAPES = {
    folder: [
      { tag: "path", d: "M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13c0 1.1.9 2 2 2Z" },
    ],
    check: [
      { tag: "path", d: "M20 6 9 17l-5-5" },
    ],
    shield: [
      { tag: "path", d: "M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10Z" },
      { tag: "path", d: "m9 12 2 2 4-4" },
    ],
    alert: [
      { tag: "path", d: "m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3Z" },
      { tag: "path", d: "M12 9v4" },
      { tag: "path", d: "M12 17h.01" },
    ],
    zap: [
      { tag: "polygon", points: "13 2 3 14 12 14 11 22 21 10 12 10 13 2" },
    ],
    terminal: [
      { tag: "polyline", points: "4 17 10 11 4 5" },
      { tag: "line", x1: "12", y1: "19", x2: "20", y2: "19" },
    ],
    search: [
      { tag: "circle", cx: "11", cy: "11", r: "8" },
      { tag: "path", d: "m21 21-4.3-4.3" },
    ],
    copy: [
      { tag: "rect", width: "14", height: "14", x: "8", y: "8", rx: "2", ry: "2" },
      { tag: "path", d: "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2" },
    ],
    refresh: [
      { tag: "path", d: "M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" },
      { tag: "path", d: "M3 3v5h5" },
      { tag: "path", d: "M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16" },
      { tag: "path", d: "M16 16h5v5" },
    ],
    trash: [
      { tag: "path", d: "M3 6h18" },
      { tag: "path", d: "M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6" },
      { tag: "path", d: "M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2" },
      { tag: "line", x1: "10", y1: "11", x2: "10", y2: "17" },
      { tag: "line", x1: "14", y1: "11", x2: "14", y2: "17" },
    ],
    external: [
      { tag: "path", d: "M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6" },
      { tag: "polyline", points: "15 3 21 3 21 9" },
      { tag: "line", x1: "10", y1: "14", x2: "21", y2: "3" },
    ],
    lock: [
      { tag: "rect", width: "18", height: "11", x: "3", y: "11", rx: "2", ry: "2" },
      { tag: "path", d: "M7 11V7a5 5 0 0 1 10 0v4" },
    ],
    unlock: [
      { tag: "rect", width: "18", height: "11", x: "3", y: "11", rx: "2", ry: "2" },
      { tag: "path", d: "M7 11V7a5 5 0 0 1 9.9-1" },
    ],
    cpu: [
      { tag: "rect", width: "16", height: "16", x: "4", y: "4", rx: "2" },
      { tag: "rect", width: "6", height: "6", x: "9", y: "9", rx: "1" },
      { tag: "path", d: "M15 2v2" },
      { tag: "path", d: "M15 20v2" },
      { tag: "path", d: "M2 15h2" },
      { tag: "path", d: "M2 9h2" },
      { tag: "path", d: "M20 15h2" },
      { tag: "path", d: "M20 9h2" },
      { tag: "path", d: "M9 2v2" },
      { tag: "path", d: "M9 20v2" },
    ],
    gpu: [
      { tag: "rect", width: "18", height: "12", x: "3", y: "6", rx: "2" },
      { tag: "circle", cx: "9", cy: "12", r: "2.5" },
      { tag: "circle", cx: "15.5", cy: "12", r: "2.5" },
      { tag: "path", d: "M7 18v2" },
      { tag: "path", d: "M11 18v2" },
      { tag: "path", d: "M15 18v2" },
    ],
    download: [
      { tag: "path", d: "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" },
      { tag: "polyline", points: "7 10 12 15 17 10" },
      { tag: "line", x1: "12", y1: "15", x2: "12", y2: "3" },
    ],
    upload: [
      { tag: "path", d: "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" },
      { tag: "polyline", points: "17 8 12 3 7 8" },
      { tag: "line", x1: "12", y1: "3", x2: "12", y2: "15" },
    ],
    plug: [
      { tag: "path", d: "M12 22v-5" },
      { tag: "path", d: "M9 8V2" },
      { tag: "path", d: "M15 8V2" },
      { tag: "path", d: "M18 8v5a4 4 0 0 1-4 4h-4a4 4 0 0 1-4-4V8Z" },
    ],
    file: [
      { tag: "path", d: "M14.5 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7.5L14.5 2Z" },
      { tag: "polyline", points: "14 2 14 8 20 8" },
    ],
    code: [
      { tag: "polyline", points: "16 18 22 12 16 6" },
      { tag: "polyline", points: "8 6 2 12 8 18" },
    ],
    play: [
      { tag: "polygon", points: "6 3 20 12 6 21 6 3" },
    ],
    stop: [
      { tag: "rect", width: "14", height: "14", x: "5", y: "5", rx: "2" },
    ],
    plus: [
      { tag: "path", d: "M5 12h14" },
      { tag: "path", d: "M12 5v14" },
    ],
    x: [
      { tag: "path", d: "M18 6 6 18" },
      { tag: "path", d: "m6 6 12 12" },
    ],
    chevronRight: [
      { tag: "path", d: "m9 18 6-6-6-6" },
    ],
    info: [
      { tag: "circle", cx: "12", cy: "12", r: "10" },
      { tag: "path", d: "M12 16v-4" },
      { tag: "path", d: "M12 8h.01" },
    ],
    clock: [
      { tag: "circle", cx: "12", cy: "12", r: "10" },
      { tag: "polyline", points: "12 6 12 12 16 14" },
    ],
    key: [
      { tag: "circle", cx: "7.5", cy: "15.5", r: "5.5" },
      { tag: "path", d: "m21 2-9.6 9.6" },
      { tag: "path", d: "m15.5 7.5 3 3L22 7l-3-3" },
    ],
    sliders: [
      { tag: "line", x1: "4", y1: "21", x2: "4", y2: "14" },
      { tag: "line", x1: "4", y1: "10", x2: "4", y2: "3" },
      { tag: "line", x1: "12", y1: "21", x2: "12", y2: "12" },
      { tag: "line", x1: "12", y1: "8", x2: "12", y2: "3" },
      { tag: "line", x1: "20", y1: "21", x2: "20", y2: "16" },
      { tag: "line", x1: "20", y1: "12", x2: "20", y2: "3" },
      { tag: "line", x1: "2", y1: "14", x2: "6", y2: "14" },
      { tag: "line", x1: "10", y1: "8", x2: "14", y2: "8" },
      { tag: "line", x1: "18", y1: "16", x2: "22", y2: "16" },
    ],
    layers: [
      { tag: "polygon", points: "12 2 2 7 12 12 22 7 12 2" },
      { tag: "polyline", points: "2 17 12 22 22 17" },
      { tag: "polyline", points: "2 12 12 17 22 12" },
    ],
    sparkles: [
      { tag: "path", d: "m12 3-1.9 5.8a2 2 0 0 1-1.3 1.3L3 12l5.8 1.9a2 2 0 0 1 1.3 1.3L12 21l1.9-5.8a2 2 0 0 1 1.3-1.3L21 12l-5.8-1.9a2 2 0 0 1-1.3-1.3Z" },
    ],
  };

  function svgIcon(name, cls = "") {
    const svg = document.createElementNS(SVG_NS, "svg");
    svg.setAttribute("class", cls ? `icon ${cls}` : "icon");
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("fill", "none");
    svg.setAttribute("stroke", "currentColor");
    svg.setAttribute("stroke-width", "1.75");
    svg.setAttribute("stroke-linecap", "round");
    svg.setAttribute("stroke-linejoin", "round");
    svg.setAttribute("aria-hidden", "true");
    const shapes = SVG_ICON_SHAPES[name] || SVG_ICON_SHAPES.info;
    shapes.forEach((shape) => {
      const child = document.createElementNS(SVG_NS, shape.tag);
      Object.entries(shape).forEach(([k, v]) => {
        if (k !== "tag") child.setAttribute(k, String(v));
      });
      svg.appendChild(child);
    });
    return svg;
  }

  function showToast(msg, toneOrIsError = "info") {
    const banner = $("toast-banner");
    const textEl = $("toast-text");
    if (!banner || !textEl) return;
    let tone = "info";
    if (typeof toneOrIsError === "boolean") {
      tone = toneOrIsError ? "error" : "info";
    } else if (
      toneOrIsError === "success" ||
      toneOrIsError === "warning" ||
      toneOrIsError === "error" ||
      toneOrIsError === "info"
    ) {
      tone = toneOrIsError;
    }
    textEl.textContent = String(msg || "");
    banner.dataset.tone = tone;
    banner.classList.toggle("toast-error", tone === "error");
    banner.classList.remove("hidden");
    clearTimeout(state.toastTimer);
    state.toastTimer = setTimeout(() => banner.classList.add("hidden"), tone === "error" ? 4800 : 3800);
  }

  // ==================== Validators, Formatters & Translators ====================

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
    try {
      url = new URL(trimmed);
    } catch {
      throw new Error(tr("服务地址格式无效", "Invalid server URL."));
    }
    const validHttp = url.protocol === "http:" && isAllowedPrivateHttpHost(url.hostname);
    const validHttps = url.protocol === "https:" && Boolean(url.hostname);
    if (
      url.username ||
      url.password ||
      url.search ||
      url.hash ||
      (url.pathname && url.pathname !== "/") ||
      !(validHttp || validHttps)
    ) {
      throw new Error(
        tr(
          "请使用 HTTPS 域名、Tailscale / 局域网私有 IP 或本机地址",
          "Use an HTTPS domain, a Tailscale/private LAN IP, or localhost."
        )
      );
    }
    return url.origin;
  }

  function activeSession() {
    const list = state.snapshot.sessions || [];
    if (state.selectedSessionId) {
      const found = list.find((s) => s.id === state.selectedSessionId);
      if (found) return found;
    }
    return (
      list[0] ||
      state.snapshot.session || {
        phase: "idle",
        progress: 0,
        idle_minutes: 30,
        max_runtime_minutes: 240,
        mounts: [],
        tasks: {},
      }
    );
  }

  function isCpuMode(sess) {
    if (!sess) return false;
    return String(sess.gpu || "").toUpperCase() === "CPU" || sess.mode === "download_only";
  }

  function activeGpuSession() {
    const cur = activeSession();
    if (cur && cur.id && cur.phase === "running" && !isCpuMode(cur)) {
      return cur;
    }
    const list = state.snapshot.sessions || [];
    return list.find((s) => s && s.id && s.phase === "running" && !isCpuMode(s)) || null;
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
      queued: ["已加入启动队列", "Queued for launch"],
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
      checking_authenticated_tunnel: ["正在等待安全通道就绪…", "Waiting for secure tunnel to go live..."],
      waiting_public_tunnel: ["正在等待安全通道就绪…", "Waiting for secure tunnel to go live..."],
      ready: ["已准备就绪", "Ready to use"],
      restarting_comfyui: ["正在热重启 ComfyUI 进程…", "Hot-restarting ComfyUI..."],
      comfyui_restarted: ["ComfyUI 热重启已完成", "ComfyUI hot-restart completed"],
      download_started: ["正在高速下载模型并直写网盘", "Downloading model straight to Drive"],
      download_completed: ["模型下载与校验已完成", "Model download verified and saved"],
      download_failed: ["模型下载未能完成", "Model download failed"],
      stop_requested: ["正在保存并关机", "Stopping instance"],
      stop_requested_during_allocation: ["正在取消开卡并释放", "Canceling allocation"],
      draining_drive_writes: ["正在同步网盘缓存", "Syncing pending Drive writes"],
      comfy_settings_save_failed: ["ComfyUI 设置同步未完成（不影响输出文件）", "ComfyUI settings sync failed (outputs unaffected)"],
      drive_flush_confirmed: ["网盘文件已全部写回", "All Drive writes saved"],
      drive_flush_unconfirmed: ["已优先释放，请检查最新输出", "Released promptly; check Drive outputs"],
      release_confirmed: ["实例已安全释放", "Instance released"],
      release_unconfirmed: ["正在确认释放", "Waiting for release confirmation"],
      worker_release_unconfirmed: ["正在二次确认云端释放", "Confirming runtime release"],
      colab_assignment_ended: ["云端会话已结束", "Cloud session ended"],
      allocation_ended_during_boot: ["云端实例在部署期间中断，已回收", "Cloud runtime ended during setup"],
      preflight_failed: ["网盘目录检查未通过", "Drive folder check failed"],
      compute_units_required: ["GPU 模式需要 Colab 算力余额大于 0", "Positive Colab compute units required for GPU mode"],
      startup_timeout: ["部署超时，已自动释放", "Setup timed out; instance released"],
      worker_failed: ["云端部署遇到一点问题", "Runtime setup encountered an error"],
      worker_health_lost: ["云端实例断开，已自动释放", "Runtime connection lost; released automatically"],
      controller_restarted: ["服务重启，正在回收旧实例", "Controller restarted; cleaning up"],
      controller_shutdown: ["服务关闭，正在回收实例", "Controller shutting down"],
      ensuring_folders_and_workflows: ["正在补建网盘目录并同步工作流", "Ensuring Drive folders and syncing workflows"],
      starting_cpu_download_runtime: ["正在启动临时 CPU 下载实例", "Starting temporary CPU download runtime"],
      downloading_models: ["正在批量下载缺失模型到网盘", "Downloading missing models to Drive"],
      all_models_ready: ["所有模型均已在网盘就绪", "All models already ready on Drive"],
      deploy_failed: ["插件部署未能完成", "Plugin deployment failed"],
      cancelled: ["任务已取消", "Cancelled"],
    };
    if (!code) return tr("等待启动", "Ready to launch");
    const pair = map[code];
    return pair ? tr(pair[0], pair[1]) : String(code);
  }

  function eventTitle(ev) {
    const map = {
      session_idle: ["实例空闲待命", "Instance idle"],
      session_queued: ["已提交启动任务", "Launch queued"],
      session_allocating: ["申请云端实例", "Allocating runtime"],
      session_booting: ["部署运行环境", "Setting up runtime"],
      session_running: ["实例已就绪", "Instance ready"],
      session_stopping: ["正在停止实例", "Stopping instance"],
      session_release_pending: ["等待释放确认", "Releasing instance"],
      session_stopped: ["实例已安全释放", "Instance released"],
      session_failed: ["启动未完成", "Launch failed"],
      download_queued: ["已开始下载模型", "Download started"],
      download_running: ["模型下载进行中", "Download running"],
      download_succeeded: ["模型已保存到网盘", "Download completed"],
      download_failed: ["模型下载未完成", "Download failed"],
      comfy_restarted: ["ComfyUI 已热重启", "ComfyUI hot-restarted"],
      comfy_node_synced: ["自定义节点已热同步", "Custom node hot-synced"],
      comfy_core_synced: ["ComfyUI 核心已热同步", "ComfyUI core hot-synced"],
      comfy_pip_installed: ["已安装运行时依赖", "Runtime pip packages installed"],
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
    return (
      lower.includes("public comfyui tunnel") ||
      lower.includes("checking_authenticated_tunnel") ||
      lower.includes("waiting_public_tunnel") ||
      lower.includes("retrying_allocation")
    );
  }

  function friendlyError(code, rawMessage) {
    const raw = String(rawMessage || "").trim();
    const norm = String(code || "").trim().toLowerCase();
    if (isSoftTunnelWait(raw) || norm === "checking_authenticated_tunnel" || norm === "waiting_public_tunnel") {
      return tr("正在等待安全通道就绪…", "Waiting for secure public tunnel to go live...");
    }
    if (norm === "retrying_allocation") {
      return tr("Colab 暂时繁忙（503），正在自动重试开卡…", "Colab is busy (503). Automatically retrying...");
    }

    const byCode = {
      // Auth & API basics
      unauthorized: ["配对令牌无效，请到设置页重新填写", "Invalid or expired pairing token. Check Settings."],
      not_configured: ["请先在设置页填写配对令牌", "Please enter your pairing token in Settings."],
      not_found: ["请求的资源不存在", "Requested resource was not found."],
      web_ui_missing: ["Web 控制台资源未完整安装，请检查服务端目录", "Web UI bundle is not installed on the controller."],
      internal_error: ["控制端处理请求时出现异常，请稍后重试或查看日志", "The controller encountered an internal error. Please retry."],
      body_too_large: ["提交的数据体积超出上限，请拆分后重试", "Request payload is too large. Split into smaller batches and retry."],
      validation_error: ["输入内容格式有误，请检查后再试", "Please check your inputs and try again."],
      invalid_folder: ["请提供有效的 Google Drive 文件夹 ID 或 root", "Provide a valid Google Drive folder ID or root."],
      invalid_secret: ["密钥格式无效，请勿包含空格或不可见字符", "Invalid secret format; remove spaces and control characters."],
      archive_missing: ["未找到该条反馈的归档回执", "Archive receipt was not found."],
      archive_folder_missing: ["请先在网盘目录页配置可写的 logs 目录以保存反馈", "Configure a writable Drive logs folder to archive feedback."],

      // OAuth & Google accounts
      oauth_invalid_callback: ["回调地址无效，请从浏览器地址栏复制包含 state 和 code 参数的完整链接", "Invalid callback URL. Paste the full browser address containing state and code parameters."],
      oauth_invalid_state: ["授权回调状态已失效，请重新发起 Google 授权", "Invalid or expired OAuth state. Please start authorization again."],
      oauth_not_configured: ["控制端尚未配置 Google OAuth 凭据，请检查服务端环境变量", "Google OAuth client is not configured on the controller."],
      oauth_session_missing: ["本次授权会话已过期，请点击「开始授权」重试", "Sign-in session expired. Start a new authorization flow."],
      oauth_step: ["请先完成第 1 步 Google Drive 授权，再进行 Colab 授权", "Complete Step 1 (Drive consent) before Colab consent."],
      google_auth_required: ["请先在设置页完成 Google Drive 与 Colab 授权", "Please authorize Google Drive and Colab in Settings first."],
      google_sign_in_required: ["Google 账号授权已失效，请前往设置页重新授权", "Google authorization is required. Re-link in Settings."],
      google_grant_rejected: ["Google 授权已过期或被拒绝（测试态 OAuth 刷新令牌 7 天会自动失效），请前往设置页重新授权", "Google authorization expired or was rejected (Testing-mode OAuth refresh tokens expire after 7 days). Re-authorize in Settings."],
      google_identity_unavailable: ["暂时无法获取 Google 账号信息，请稍后重试", "Could not retrieve Google account identity. Please retry."],
      google_scopes_missing: ["授权权限不完整，请重新授权并勾选所需的 Drive / Colab 权限", "Missing required Google scopes. Please re-authorize and grant all requested permissions."],
      google_unavailable: ["连接 Google 认证服务失败，请检查控制端网络或代理", "Could not reach Google auth servers. Check controller network."],
      drive_scope_not_isolated: ["Drive 与 Colab 授权范围冲突，请重新发起双步授权", "Drive and Colab authorization scopes must be authorized separately. Please restart sign-in."],

      // Google Drive & Broker
      drive_missing: ["网盘中找不到该文件或目录，请确认 ID 是否正确", "Drive item does not exist or is not accessible."],
      drive_denied: ["当前 Google 账号无权访问该网盘目录", "Access denied for this Google Drive item."],
      drive_unavailable: ["Google Drive 接口暂时繁忙，请稍后重试", "Google Drive is temporarily unavailable. Please retry."],
      drive_not_folder: ["所选网盘项目不是有效的可读文件夹", "The selected Drive item is not a readable folder."],
      drive_read_only: ["所选网盘目录为只读，无法写入文件或模型", "The selected Drive folder is read-only."],
      drive_ambiguous: ["网盘中存在多个同名子目录，请直接绑定具体目录 ID", "Multiple Drive folders match this path. Bind the exact folder ID instead."],
      drive_missing_child: ["指定的网盘子目录或文件不存在", raw || "Required Drive child item was not found."],
      drive_not_binary: ["目标网盘项目不是可下载的二进制文件", "Selected Drive item is not a downloadable binary file."],
      drive_download_denied: ["该网盘文件禁止下载，请检查分享与权限设置", raw || "Download is disabled for this Drive item."],
      bundle_digest: ["网盘镜像包的 SHA-256 校验值与配置不一致", "ComfyUI bundle SHA-256 digest does not match your mapping."],
      broker_not_listening: ["本地网盘中继服务未启动，请检查控制端运行状态", "Local Drive broker is not listening."],
      broker_not_reachable: ["云端实例暂时无法连接网盘通道，请检查网络或 cloudflared", "Cloud runtime could not reach the Drive broker tunnel."],
      cloudflared_missing: ["控制端未安装 cloudflared，无法建立网盘安全通道", "cloudflared is missing on the controller host."],

      // Mappings & Preflight
      mappings_incomplete: ["网盘目录尚未配齐，请先配置可写的 logs 目录", "Folder mappings are incomplete. Configure a writable logs folder first."],
      mappings_changed: ["网盘目录配置已变更，请重新检查目录或直接启动", "Folder mappings changed since preflight. Run Check again or launch directly."],
      preflight_required: ["上次自检已过期，可直接启动或重新检查", "Drive check expired. Run Check again or launch directly."],
      preflight_failed: ["网盘目录或权限有变化，请到网盘目录页检查", "Drive folder check failed. Verify permissions."],

      // Sessions & Colab
      session_active: ["请先停止运行中的实例再修改此配置", "Stop active instances before changing this setting."],
      session_missing: ["找不到对应的实例记录，可能已被移除", "Session was not found."],
      too_many_sessions: ["同时运行的实例数量已达上限", "Maximum concurrent instances reached."],
      cpu_mode_no_canvas: ["CPU 下载模式仅用于下载模型，不运行 ComfyUI", "CPU Download Mode does not run ComfyUI."],
      cpu_launch_failed: ["自动启动临时 CPU 下载实例失败，请稍后重试或手动启动实例", raw || "Failed to launch temporary CPU download runtime."],
      cpu_launch_timeout: ["临时 CPU 下载实例启动超时，请稍后重试", "Temporary CPU download runtime timed out during startup."],
      compute_units_required: ["GPU 模式需要 Colab 余额大于 0，下载模型可用 CPU 模式", "GPU mode requires positive Colab compute units. You can still use CPU Download Mode."],
      colab_capacity: ["Colab 该型号显卡当前名额紧张，请稍后再试或换一款", "This runtime is currently unavailable on Colab. Try again later or pick another tier."],
      colab_allocation_503: ["已多次自动重试开卡，Colab 暂时仍繁忙，请稍后再试", "Colab could not allocate the runtime after retries. Please try again shortly."],
      colab_allocation_http: ["已多次自动重试开卡，Colab 暂时仍繁忙，请稍后再试", "Colab could not allocate the runtime after retries. Please try again shortly."],
      colab_allocation_timeout: ["申请实例响应超时，系统会自动核对防止漏释放", "Allocation timed out. Verifying account status."],
      colab_allocation_connection: ["连接 Google Colab 网络波动，请重试", "Network error while contacting Colab. Please retry."],
      colab_release_unconfirmed: ["Colab 尚未确认实例释放，后台将继续自动重试释放", "Colab has not confirmed release yet; retrying automatically."],
      colab_proxy: ["Colab 运行时代理地址异常，请稍后重试", "Unexpected Colab runtime proxy endpoint."],
      colab_upload_failed: ["向 Colab 上传启动脚本失败，请重试启动", "Colab runtime did not accept bootstrap files. Please retry."],
      colab_usage_unavailable: ["暂时查不到 Colab 余额，请稍后再试", "Could not check Colab balance. Please retry."],

      // Worker, Hot-Reload & Downloads
      worker_bootstrap_failed: ["Colab 内核未能拉起云端工作进程，请重新启动实例", "Colab kernel could not start the worker process."],
      worker_not_running: ["所选实例尚未运行就绪", "The selected instance is not running yet."],
      worker_busy: [raw || "当前实例正在执行任务或正在关机，请稍后再试", raw || "The worker is busy or stopping."],
      worker_unavailable: [raw || "云端工作进程未响应，请稍候刷新状态或查看日志", raw || "The worker did not acknowledge the operation."],
      worker_unreachable: ["暂时无法读取云端实例状态，请稍后重试", "Could not reach worker status on Colab."],
      invalid_workbench: ["云端访问地址未通过安全校验", "Worker tunnel URL failed verification."],
      invalid_worker_request: [raw || "云端拒绝了该请求，请检查路径、包名或参数格式", raw || "Operation rejected by worker. Check your inputs."],
      dev_mode_disabled: ["控制端未开启 --dev-mode，无法同步 ComfyUI 核心；自定义节点不受影响", "Core ComfyUI syncing is disabled. Start controller with --dev-mode to unlock."],
      comfy_unreachable: ["无法连接到运行中的 ComfyUI 服务，可能正在重启中，请稍候重试", "Could not reach ComfyUI on the running instance."],
      download_mapping_required: ["请先为该模型分类绑定可写的网盘目录", "Configure a writable Drive folder for this model category first."],
      invalid_source: ["模型链接格式有误，请粘贴 Civitai、Hugging Face 或 HTTPS 链接", raw || "Please check the model link format."],

      // Plugins Center
      invalid_plugin_url: [raw || "插件仓库链接格式不支持，请粘贴完整的 GitHub / GitLab / Hugging Face 地址", raw || "Unsupported plugin repository URL."],
      plugin_manifest_not_found: ["未在仓库中找到 xicolab-plugin.json，请检查仓库地址或分支", raw || "Could not find xicolab-plugin.json in this repository."],
      plugin_invalid_manifest: [raw || "插件清单 xicolab-plugin.json 格式校验未通过", raw || "Invalid xicolab-plugin.json manifest."],
      plugin_fetch_failed: ["拉取插件仓库内容失败，请检查网络或仓库可见性", raw || "Failed to fetch plugin repository files."],
      plugin_file_too_large: ["插件引用的配置文件或工作流超过安全体积限制", "Referenced plugin file exceeds the allowed size limit."],
      plugin_invalid_config: ["插件节点配置文件路径不安全，已拦截", "Unsafe plugin node config target path."],
      plugin_invalid_workflow: [raw || "插件工作流文件格式无效", raw || "Invalid plugin workflow file."],
      plugin_id_mismatch: ["更新后的插件清单 ID 与原插件不一致，已取消更新", "Updated manifest plugin ID does not match the installed plugin."],
      plugin_missing: ["找不到该已安装插件，请刷新列表", "Plugin was not found."],
      plugin_missing_folders: [raw || "插件所需的网盘分类尚未映射，请开启自动补建目录或手动配置", raw || "Missing Drive folder mappings required by this plugin."],
      plugin_root_required: ["未检测到统一网盘根目录，请填入根目录 ID 或先到「网盘目录」页配置", raw || "Specify a shared Drive root folder ID or map missing categories first."],
      plugin_model_missing: [raw || "包含清单中不存在的模型 ID", raw || "Unknown model ID(s) in deploy request."],
      plugin_job_missing: ["未找到对应的插件部署任务", "Plugin deploy job was not found."],
      plugin_deploy_busy: ["当前已有一个插件正在部署中，请等待完成或先取消", "Another plugin deployment job is already in progress."],
      plugin_conflict: [raw || "已启用的插件之间存在节点或版本冲突，请先停用冲突插件", raw || "Enabled plugins have conflicting nodes or ComfyUI commits."],
      comfy_commit_conflict: [raw || "不同已启用插件要求了冲突的 ComfyUI 版本", raw || "Enabled plugins require conflicting ComfyUI commits."],
      node_version_conflict: [raw || "不同已启用插件声明了冲突的自定义节点版本", raw || "Enabled plugins declare conflicting custom node versions."],
      unpinned_node: [raw || "插件包含未锁定 Commit SHA 的自定义节点", raw || "Plugin contains unpinned custom node(s)."],
    };

    if (norm && byCode[norm]) return tr(byCode[norm][0], byCode[norm][1]);
    if (!raw) return tr("操作未能完成，请点击日志查看详情", "Request failed. Open Logs for details.");
    if (isEn()) return raw;
    const lower = raw.toLowerCase();
    if (lower.includes("already exists")) return "网盘中已有同名文件，请更换文件名";
    if (lower.includes("sha-256") || lower.includes("hash mismatch")) return "文件校验码不一致，为保证安全已取消";
    if (lower.includes("civitai") && lower.includes("401")) return "Civitai 需要有效的 API Key 才能下载此模型";
    if (lower.includes("cannot be overridden")) return "已拦截：禁止覆盖 torch / xformers / triton 等核心 GPU 包";
    if (lower.includes("unsupported pip requirement")) return "不支持的 pip 包语法：仅支持常规包名与版本约束，禁止 URL 或路径安装";
    if (lower.includes("timeout") || lower.includes("timed out") || lower.includes("abort")) return "网络请求超时，请稍后刷新状态确认";
    if (lower.includes("connection") || lower.includes("failed to fetch") || lower.includes("networkerror")) {
      return "暂时连不上控制端，请检查网络或 Tailscale 状态";
    }
    if (/[\u4e00-\u9fff]{2,}/.test(raw)) return raw;
    return "操作未能完成，请点击日志记录查看完整详情";
  }

  function categoryLabel(kind) {
    const map = {
      logs: ["日志归档 (logs · 必填)", "Logs Archive (logs · required)"],
      bundle: ["ComfyUI 镜像包 (bundle)", "ComfyUI Bundle (bundle)"],
      workflows: ["工作流 (workflows)", "Workflows (workflows)"],
      input: ["输入素材 (input)", "Input (input)"],
      output: ["成品输出 (output)", "Output (output)"],
      checkpoints: ["大模型 Checkpoints (checkpoints)", "Checkpoints (checkpoints)"],
      diffusion_models: ["扩散大模型 (diffusion_models)", "Diffusion Models (diffusion_models)"],
      loras: ["LoRA 模型 (loras)", "LoRAs (loras)"],
      text_encoders: ["文本编码器 (text_encoders)", "Text Encoders (text_encoders)"],
      vae: ["VAE 模型 (vae)", "VAE (vae)"],
      controlnet: ["ControlNet (controlnet)", "ControlNet (controlnet)"],
      upscale_models: ["放大模型 (upscale_models)", "Upscale Models (upscale_models)"],
      clip: ["CLIP 编码器 (clip)", "CLIP (clip)"],
      clip_vision: ["CLIP Vision (clip_vision)", "CLIP Vision (clip_vision)"],
      unet: ["UNet 模型 (unet)", "UNet (unet)"],
      embeddings: ["Embeddings 词嵌入 (embeddings)", "Embeddings (embeddings)"],
      ipadapter: ["IP-Adapter (ipadapter)", "IP-Adapter (ipadapter)"],
      ultralytics: ["Ultralytics 检测器 (ultralytics)", "Ultralytics Detectors (ultralytics)"],
      ultralytics_bbox: ["目标检测器 (ultralytics_bbox)", "BBox Detectors (ultralytics_bbox)"],
      ultralytics_segm: ["分割检测器 (ultralytics_segm)", "Segm Detectors (ultralytics_segm)"],
      animatediff_models: ["AnimateDiff 动作模型 (animatediff_models)", "AnimateDiff Models (animatediff_models)"],
      audio_encoders: ["音频编码器 (audio_encoders)", "Audio Encoders (audio_encoders)"],
      latent_upscale_models: ["潜空间放大 (latent_upscale_models)", "Latent Upscale Models (latent_upscale_models)"],
      model_patches: ["模型补丁 (model_patches)", "Model Patches (model_patches)"],
      photomaker: ["PhotoMaker (photomaker)", "PhotoMaker (photomaker)"],
      pulid: ["PuLID (pulid)", "PuLID (pulid)"],
      sam: ["SAM 分割 (sam)", "SAM (sam)"],
      sams: ["SAMs 分割 (sams)", "SAMs (sams)"],
      style_models: ["风格模型 (style_models)", "Style Models (style_models)"],
      vae_approx: ["VAE 预览近似 (vae_approx)", "VAE Approx (vae_approx)"],
      gligen: ["GLIGEN (gligen)", "GLIGEN (gligen)"],
      hypernetworks: ["Hypernetworks (hypernetworks)", "Hypernetworks (hypernetworks)"],
      classifiers: ["分类器 (classifiers)", "Classifiers (classifiers)"],
      configs: ["模型配置 (configs)", "Configs (configs)"],
    };
    const pair = map[kind];
    return pair ? tr(pair[0], pair[1]) : String(kind || "");
  }

  function gpuMeta(gpu) {
    const key = String(gpu || "").toUpperCase();
    const spec = GPU_SPECS[key] || {
      vram: key || "GPU",
      vramShort: key || "GPU",
      zh: key || "云端实例",
      en: key || "Cloud Runtime",
      tierZh: "标准",
      tierEn: "Standard",
      tier: "standard",
    };
    return {
      gpu: key,
      vram: spec.vram,
      vramShort: spec.vramShort,
      subtitle: tr(spec.zh, spec.en),
      tierLabel: tr(spec.tierZh, spec.tierEn),
      tier: spec.tier,
      zh: spec.zh,
      en: spec.en,
    };
  }

  function gpuSubtitle(gpu) {
    return gpuMeta(gpu).subtitle;
  }

  function displayGpuLabel(sess) {
    if (!sess) return tr("未启动", "Not started");
    if (isCpuMode(sess)) return tr("CPU 下载模式", "CPU Download Mode");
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
        badge: tr(`Civitai · 版本 #${text}`, `Civitai · Version #${text}`),
        needsCivitaiKey: true,
        valid: true,
      };
    }
    let url;
    try {
      url = new URL(text);
    } catch {
      return {
        source: "auto",
        badge: tr("请粘贴有效的 https:// 链接（或 Civitai 版本数字 ID）", "Paste a valid https:// link or Civitai version ID"),
        needsCivitaiKey: false,
        valid: false,
      };
    }
    if (url.protocol !== "https:") {
      return {
        source: "auto",
        badge: tr("仅支持 https:// 安全链接", "Only https:// links are supported"),
        needsCivitaiKey: false,
        valid: false,
      };
    }
    const host = url.hostname.toLowerCase();
    if (["civitai.com", "www.civitai.com", "civitai.red", "www.civitai.red"].includes(host)) {
      const mDl = url.pathname.match(/\/api\/download\/models\/(\d+)/i);
      if (mDl) {
        return {
          source: "civitai",
          badge: tr(`Civitai · 下载链接 · 版本 #${mDl[1]}`, `Civitai · Download · Version #${mDl[1]}`),
          needsCivitaiKey: true,
          valid: true,
        };
      }
      const vq = url.searchParams.get("modelVersionId");
      if (vq && /^\d+$/.test(vq)) {
        return {
          source: "civitai",
          badge: tr(`Civitai · 模型版本 #${vq}`, `Civitai · Model version #${vq}`),
          needsCivitaiKey: true,
          valid: true,
        };
      }
      const mMod = url.pathname.match(/\/models\/(\d+)/i);
      if (mMod) {
        return {
          source: "civitai",
          badge: tr(`Civitai · 模型 #${mMod[1]}（最新版本）`, `Civitai · Model #${mMod[1]} (latest version)`),
          needsCivitaiKey: true,
          valid: true,
        };
      }
      return {
        source: "civitai",
        badge: tr("请粘贴 Civitai 模型页或下载链接", "Paste a Civitai model page or download URL"),
        needsCivitaiKey: true,
        valid: false,
      };
    }
    if (host === "huggingface.co" || host === "www.huggingface.co") {
      let decodedPath = url.pathname;
      try {
        decodedPath = decodeURIComponent(url.pathname);
      } catch {
        decodedPath = url.pathname;
      }
      const mHf = decodedPath.match(/^\/([^/]+\/[^/]+)\/(?:blob|resolve|raw)\/([^/]+)\/(.+)$/i);
      if (mHf) {
        return {
          source: "huggingface",
          badge: tr(`Hugging Face · ${mHf[1]}`, `Hugging Face · ${mHf[1]}`),
          needsCivitaiKey: false,
          valid: true,
        };
      }
      return {
        source: "huggingface",
        badge: tr("请粘贴 Hugging Face 具体文件链接（含 /blob/ 或 /resolve/）", "Paste a Hugging Face file URL (/blob/ or /resolve/)"),
        needsCivitaiKey: false,
        valid: false,
      };
    }
    return {
      source: "direct",
      badge: tr(`HTTPS · ${host}`, `HTTPS · ${host}`),
      needsCivitaiKey: false,
      valid: true,
    };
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
    const id = String(rootId || "").trim();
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
      bundle_sha256: "",
      requirements_sha256: "",
      required_nodes: [],
      required_models: {},
    };
  }

  function cloneMappings(src) {
    const folders = {};
    Object.entries((src && src.folders) || {}).forEach(([k, v]) => {
      folders[k] = { folder_id: (v && v.folder_id) || "", relative: (v && v.relative) || "" };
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
      const fromPf = Object.entries(state.preflight.folders)
        .filter(([k, info]) => modelSet.has(k) && info && info.writable)
        .map(([k]) => k)
        .sort();
      if (fromPf.length) return fromPf;
    }
    const mounts = (activeSession().mounts || []).filter((k) => modelSet.has(k)).sort();
    if (mounts.length) return mounts;
    const mapped = Object.keys((state.snapshot.mappings && state.snapshot.mappings.folders) || {})
      .filter((k) => modelSet.has(k))
      .sort();
    if (mapped.length) return mapped;
    return [...modelSet].sort();
  }

  // ==================== API Layer ====================

  class ApiError extends Error {
    constructor(status, code, message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }

  function crossOriginWarningText(targetOrigin) {
    if (!isHostedHttpOrigin() || !targetOrigin || targetOrigin === window.location.origin) {
      return "";
    }
    return tr(
      `当前页面由 ${window.location.origin} 提供服务，同源 CSP / CORS 策略会拦截浏览器向跨源地址（${targetOrigin}）发起请求；请直接从 ${targetOrigin} 打开控制台。`,
      `This page is served from ${window.location.origin}. Same-origin CSP/CORS policy blocks cross-origin browser requests to ${targetOrigin} unless served from that origin.`
    );
  }

  async function apiFetch(method, path, body, timeoutMs = 70000) {
    if (!state.token || !TOKEN_REGEX.test(state.token)) {
      throw new ApiError(0, "not_configured", tr("请先输入配对令牌", "Please enter your pairing token."));
    }
    const reqEpoch = connectionEpoch;
    const epochSignal = connectionAbortController.signal;
    if (epochSignal.aborted) {
      throw new ApiError(0, "aborted", tr("请求已取消", "Request cancelled."));
    }
    const effectiveTimeout = Math.max(5000, Number(timeoutMs) || 70000);
    const controller = new AbortController();
    let timedOut = false;
    const timeoutId = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, effectiveTimeout);
    const onEpochAbort = () => controller.abort();
    epochSignal.addEventListener("abort", onEpochAbort, { once: true });
    const headers = { Accept: "application/json", Authorization: `Bearer ${state.token}` };
    const init = {
      method,
      headers,
      credentials: "omit",
      redirect: "error",
      cache: "no-store",
      signal: controller.signal,
    };
    if (body !== undefined && body !== null) {
      headers["Content-Type"] = "application/json";
      init.body = JSON.stringify(body);
    }
    try {
      const resp = await fetch(state.serverOrigin + path, init);
      if (reqEpoch !== connectionEpoch || epochSignal.aborted) {
        throw new ApiError(0, "aborted", tr("请求已取消", "Request cancelled."));
      }
      let data = {};
      try {
        data = await resp.json();
      } catch {
        data = {};
      }
      if (reqEpoch !== connectionEpoch || epochSignal.aborted) {
        throw new ApiError(0, "aborted", tr("请求已取消", "Request cancelled."));
      }
      if (!resp.ok) {
        throw new ApiError(resp.status, data.code || "http_error", data.message || `HTTP ${resp.status}`);
      }
      return data;
    } catch (err) {
      if (reqEpoch !== connectionEpoch || epochSignal.aborted) {
        throw new ApiError(0, "aborted", tr("请求已取消", "Request cancelled."));
      }
      if (err instanceof ApiError) throw err;
      if (err && err.name === "AbortError") {
        throw new Error(timedOut ? "timeout" : "aborted");
      }
      throw new Error(err && err.message ? err.message : "connection failed");
    } finally {
      clearTimeout(timeoutId);
      epochSignal.removeEventListener("abort", onEpochAbort);
    }
  }

  async function measurePingMs() {
    const start = performance.now();
    await apiFetch("GET", "/v1/ping", null, 15000);
    return Math.round(performance.now() - start);
  }

  function formatApiError(err) {
    if (err instanceof ApiError) return friendlyError(err.code, err.message);
    return friendlyError(null, err && err.message ? err.message : "");
  }

  // ==================== Theme, Language, Navigation & Session Selection ====================

  function applyTheme(theme) {
    state.theme = resolveTheme(theme);
    document.documentElement.dataset.theme = state.theme;
    storageSet("local", "xicolab_theme", state.theme);
    const brandSrc = state.theme === "autumn-techo"
      ? "/assets/techo/xicolab_techo.png"
      : "/assets/xicolab.png";
    document.querySelectorAll(".brand-avatar, .brand-avatar-sm").forEach((img) => {
      if (img.getAttribute("src") !== brandSrc) img.setAttribute("src", brandSrc);
    });
    if (state.theme === "autumn-techo") {
      document.querySelectorAll("img[data-techo-src]").forEach((img) => {
        const target = img.dataset.techoSrc;
        if (target && !img.getAttribute("src")) {
          img.src = target;
        }
      });
    }
    document.querySelectorAll("[data-theme-set]").forEach((btn) => {
      const isActive = btn.dataset.themeSet === state.theme;
      btn.classList.toggle("active", isActive);
      btn.setAttribute("aria-pressed", String(isActive));
    });
    renderTopHeader();
  }

  function applyLanguage(lang) {
    state.lang = lang === "en" ? "en" : "zh";
    document.documentElement.lang = isEn() ? "en" : "zh-CN";
    storageSet("local", "xicolab_lang", state.lang);
    document.querySelectorAll("[data-lang-set]").forEach((btn) => {
      const isActive = btn.dataset.langSet === state.lang;
      btn.classList.toggle("active", isActive);
      btn.setAttribute("aria-pressed", String(isActive));
    });
    document.querySelectorAll("[data-i18n]").forEach((node) => {
      node.textContent = msgKey(node.dataset.i18n);
    });
    document.querySelectorAll(".glass-sidebar .nav-item").forEach((btn) => {
      const labelNode = btn.querySelector(".nav-label");
      const label = labelNode ? labelNode.textContent.trim() : "";
      if (label) {
        btn.dataset.tooltip = label;
        btn.setAttribute("aria-label", label);
      }
    });
    const cmdTriggerBtn = $("btn-open-cmd");
    if (cmdTriggerBtn) {
      const cmdLabel = msgKey("cmdTrigger");
      cmdTriggerBtn.dataset.tooltip = cmdLabel;
      cmdTriggerBtn.setAttribute("aria-label", cmdLabel);
    }
    document.querySelectorAll("[data-i18n-placeholder]").forEach((node) => {
      node.setAttribute("placeholder", msgKey(node.dataset.i18nPlaceholder));
    });
    document.querySelectorAll("[data-i18n-title]").forEach((node) => {
      node.setAttribute("title", msgKey(node.dataset.i18nTitle));
    });
    document.querySelectorAll("[data-i18n-aria-label]").forEach((node) => {
      node.setAttribute("aria-label", msgKey(node.dataset.i18nAriaLabel));
    });
    if (state.driveStack.length > 0 && state.driveStack[0].id === "root") {
      state.driveStack[0].name = tr("我的云端硬盘", "My Drive");
    }
    renderAll();
  }

  function switchSection(section) {
    const nextSection = VALID_SECTIONS.has(section) ? section : "dashboard";
    const prevSection = state.section;
    state.section = nextSection;

    document.body.classList.toggle("view-workbench-active", nextSection === "workbench");
    document.querySelectorAll(".view-section").forEach((s) => {
      s.classList.toggle("active", s.id === `view-${nextSection}`);
    });
    document.querySelectorAll("[data-nav]").forEach((b) => {
      const isActive = b.dataset.nav === nextSection;
      b.classList.toggle("active", isActive);
      if (isActive) b.setAttribute("aria-current", "page");
      else b.removeAttribute("aria-current");
    });

    const moreBtn = $("btn-mobile-more");
    if (moreBtn) {
      moreBtn.classList.toggle("active", MOBILE_SECONDARY_SECTIONS.has(nextSection));
    }
    if (state.mobileSheetOpen && typeof closeMobileSheet === "function") {
      closeMobileSheet();
    }

    if (prevSection === "studio" && nextSection !== "studio") {
      if (typeof stopStudioLogAutoPoll === "function") {
        stopStudioLogAutoPoll();
      } else if (state.studio.logPollTimer) {
        clearTimeout(state.studio.logPollTimer);
        state.studio.logPollTimer = null;
        state.studio.logPollActive = false;
      }
    }

    renderTopHeader();
    if (dirtySections.has(nextSection)) {
      renderSection(nextSection);
    }

    const cur = activeSession();
    if (nextSection === "workbench" && cur.workbench_available && !state.workbench && typeof loadWorkbench === "function") {
      loadWorkbench();
    } else if (nextSection === "logs" && state.token && typeof refreshEvents === "function") {
      refreshEvents(true);
    } else if (
      nextSection === "mappings" &&
      state.token &&
      state.driveItems.length === 0 &&
      state.snapshot.google &&
      state.snapshot.google.drive &&
      typeof browseDrive === "function"
    ) {
      browseDrive("root", null, true);
    } else if (nextSection === "studio") {
      if (activeGpuSession()) {
        if (!state.studio.logText && typeof fetchStudioLogs === "function") {
          fetchStudioLogs(true);
        }
        if (state.studio.logAutoPoll && typeof startStudioLogAutoPoll === "function") {
          startStudioLogAutoPoll();
        }
      }
    }
  }

  function selectSession(sessionId) {
    const list = state.snapshot.sessions || [];
    if (!list.some((s) => s.id === sessionId)) return;
    state.selectedSessionId = sessionId;
    const cur = activeSession();
    const idleSlider = $("running-idle-slider");
    if (idleSlider) idleSlider.value = String(clampInt(cur.idle_minutes, 5, 120, 30));
    syncWorkbenchForActive();
    renderAll();
  }

  function syncWorkbenchForActive() {
    const cur = activeSession();
    const wbOk = Boolean(cur.workbench_available && cur.phase === "running");
    if (!wbOk || (state.workbench && cur.workbench_url && state.workbench.url !== cur.workbench_url)) {
      workbenchLoadSeq += 1;
      state.workbench = null;
      state.wbLoadedUrl = "";
      const frame = $("wb-canvas-frame");
      if (frame && frame.hasAttribute("src")) frame.removeAttribute("src");
    }
    if (state.section === "workbench" && wbOk && !state.workbench && typeof loadWorkbench === "function") {
      loadWorkbench();
    }
  }

  // ==================== Connection, Snapshot Sync & Polling ====================

  async function connectAndSync(notify = true) {
    if (!state.token) return;
    const myEpoch = connectionEpoch;
    const mySeq = ++stateSyncSeq;
    state.pollHaltedAuth = false;
    try {
      const rtt = await measurePingMs();
      if (myEpoch !== connectionEpoch || mySeq !== stateSyncSeq) return;
      const [caps, snap] = await Promise.all([
        apiFetch("GET", "/v1/capabilities"),
        apiFetch("GET", "/v1/state"),
      ]);
      if (myEpoch !== connectionEpoch || mySeq !== stateSyncSeq) return;
      state.rttMs = rtt;
      state.capabilities = { ...state.capabilities, ...(caps || {}) };
      applySnapshot(snap, false);
      state.isConnected = true;
      state.isDisconnected = false;
      state.connectionError = "";
      state.pollErrorCount = 0;
      state.pollHaltedAuth = false;
      const choices = state.capabilities.gpu_choices || ["CPU", "T4", "L4", "G4", "A100", "H100"];
      if (!choices.includes(state.selectedGpu)) {
        state.selectedGpu = choices.includes("L4") ? "L4" : (choices[0] || "L4");
      }
      const cur = activeSession();
      state.idleMinutes = clampInt(cur.idle_minutes, 5, 120, 30);
      state.maxRuntimeMinutes = clampInt(cur.max_runtime_minutes, 20, 720, 240);
      const sIdle = $("slider-idle");
      const sMax = $("slider-max-runtime");
      const sRunIdle = $("running-idle-slider");
      if (sIdle) sIdle.value = String(state.idleMinutes);
      if (sMax) sMax.value = String(state.maxRuntimeMinutes);
      if (sRunIdle) sRunIdle.value = String(state.idleMinutes);
      renderAll();
      if (typeof refreshEvents === "function") refreshEvents(true);
      if (notify) showToast(tr(`已连接 · ${state.rttMs} ms`, `Connected · ${state.rttMs} ms`), "success");
      scheduleNextPoll();
    } catch (err) {
      if (myEpoch !== connectionEpoch || mySeq !== stateSyncSeq || (err instanceof ApiError && err.code === "aborted")) return;
      handleConnectionError(err, notify);
      if (!state.pollHaltedAuth && state.token) {
        state.pollErrorCount = Math.min((state.pollErrorCount || 0) + 1, 10);
        scheduleNextPoll();
      }
    }
  }

  async function refreshState(silent = false) {
    if (!state.token) return;
    const myEpoch = connectionEpoch;
    const mySeq = ++stateSyncSeq;
    try {
      const prev = activeSession();
      let rtt = state.rttMs;
      try {
        rtt = await measurePingMs();
      } catch {
        // Keep last RTT if ping fails while state succeeds
      }
      if (myEpoch !== connectionEpoch || mySeq !== stateSyncSeq) return;
      const snap = await apiFetch("GET", "/v1/state");
      if (myEpoch !== connectionEpoch || mySeq !== stateSyncSeq) return;
      state.rttMs = rtt;
      applySnapshot(snap, true, prev);
      state.isConnected = true;
      state.isDisconnected = false;
      state.connectionError = "";
      state.pollErrorCount = 0;
      state.pollHaltedAuth = false;
      renderAll();
      if (!state.pollTimer) scheduleNextPoll();
      if (!silent) showToast(tr("状态已刷新", "Status updated."), "success");
    } catch (err) {
      if (myEpoch !== connectionEpoch || mySeq !== stateSyncSeq || (err instanceof ApiError && err.code === "aborted")) return;
      handleConnectionError(err, !silent);
    }
  }

  function applySnapshot(snap, notifyReady, prevActive = null) {
    const safeSnap = snap || {};
    const normalized = {
      ...state.snapshot,
      ...safeSnap,
      sessions: Array.isArray(safeSnap.sessions)
        ? safeSnap.sessions
        : (safeSnap.session && safeSnap.session.id ? [safeSnap.session] : []),
    };
    state.snapshot = normalized;
    if (!state.selectedSessionId || !normalized.sessions.some((s) => s.id === state.selectedSessionId)) {
      state.selectedSessionId =
        (normalized.sessions[0] && normalized.sessions[0].id) ||
        (normalized.session && normalized.session.id) ||
        null;
    }
    if (!state.mappingsDirty) {
      state.mappingsDraft = cloneMappings(normalized.mappings);
      if (typeof syncMappingInputsFromDraft === "function") {
        syncMappingInputsFromDraft();
      }
    }
    syncWorkbenchForActive();
    const cur = activeSession();
    if (notifyReady && prevActive && prevActive.id === cur.id && prevActive.phase !== "running" && cur.phase === "running") {
      showToast(
        isCpuMode(cur)
          ? tr("CPU 下载模式已就绪", "CPU Download Mode is ready.")
          : tr("ComfyUI 画布已就绪", "ComfyUI Canvas is ready."),
        "success"
      );
    }
  }

  function handleConnectionError(err, notify) {
    if (err instanceof ApiError && err.code === "aborted") return;
    if (err instanceof ApiError && (err.status === 401 || err.code === "unauthorized")) {
      state.pollHaltedAuth = true;
      clearTimeout(state.pollTimer);
      state.pollTimer = null;
      if (typeof stopStudioLogAutoPoll === "function") stopStudioLogAutoPoll();
    }
    const crossHint = !(err instanceof ApiError)
      ? crossOriginWarningText(state.serverOrigin)
      : "";
    const msg = crossHint || formatApiError(err);
    state.isDisconnected = true;
    state.connectionError = msg;
    renderAll();
    if (notify) showToast(msg, "error");
  }

  function scheduleNextPoll() {
    clearTimeout(state.pollTimer);
    state.pollTimer = null;
    if (!state.token || document.hidden || state.pollHaltedAuth) return;
    const myEpoch = connectionEpoch;
    let delayMs;
    if (state.pollErrorCount > 0) {
      delayMs = Math.min(30000, 5000 * (2 ** (state.pollErrorCount - 1)));
    } else {
      const anyRunningDl = (state.snapshot.sessions || []).some((s) =>
        Object.values(s.tasks || {}).some((t) => t && t.state === "running")
      );
      const anyPluginJob = Boolean(
        state.snapshot.plugin_deploy && ACTIVE_JOB_STATES.has(state.snapshot.plugin_deploy.state)
      );
      delayMs = hasAnyActiveSession() || anyRunningDl || anyPluginJob ? 3500 : 15000;
    }
    state.pollTimer = setTimeout(async () => {
      state.pollTimer = null;
      if (!state.token || document.hidden || state.pollHaltedAuth || myEpoch !== connectionEpoch) return;
      const mySeq = ++stateSyncSeq;
      try {
        const prev = activeSession();
        const snap = await apiFetch("GET", "/v1/state");
        if (myEpoch !== connectionEpoch || mySeq !== stateSyncSeq) return;
        applySnapshot(snap, true, prev);
        state.isConnected = true;
        state.isDisconnected = false;
        state.connectionError = "";
        state.pollErrorCount = 0;
        state.pollHaltedAuth = false;
        renderAll();
      } catch (err) {
        if (myEpoch !== connectionEpoch || mySeq !== stateSyncSeq || (err instanceof ApiError && err.code === "aborted")) return;
        if (err instanceof ApiError && (err.status === 401 || err.code === "unauthorized")) {
          state.pollHaltedAuth = true;
        } else {
          state.pollErrorCount = Math.min(state.pollErrorCount + 1, 10);
        }
        handleConnectionError(err, false);
      } finally {
        if (myEpoch === connectionEpoch && state.token && !state.pollHaltedAuth && !document.hidden) {
          scheduleNextPoll();
        }
      }
    }, delayMs);
  }

  // ==================== Global Shell Renderers ====================

  function renderTopHeader() {
    const cur = activeSession();
    const gpuSess = activeGpuSession();
    const sessions = state.snapshot.sessions || [];
    const titleKey = {
      dashboard: "navDashboard",
      workbench: "navWorkbench",
      mappings: "navMappings",
      downloads: "navDownloads",
      plugins: "navPlugins",
      studio: "navStudio",
      logs: "navLogs",
      settings: "navSettings",
    }[state.section] || "navDashboard";

    const pageTitle = $("page-title");
    const pageSub = $("page-subtitle");
    if (pageTitle) pageTitle.textContent = msgKey(titleKey);
    if (pageSub) {
      if (state.section === "studio" && gpuSess) {
        pageSub.textContent = `${displayGpuLabel(gpuSess)} · ${state.capabilities.dev_mode ? tr("开发模式", "Dev Mode") : tr("安全模式", "Safe Mode")}`;
      } else {
        pageSub.textContent = `${phaseLabel(cur.phase)} · ${displayGpuLabel(cur)}`;
      }
    }

    const badge = $("conn-badge");
    const badgeText = $("conn-badge-text");
    if (badge && badgeText) {
      badge.className = "glass-badge";
      if (state.isDisconnected) {
        badge.classList.add("badge-warning");
        badgeText.textContent = tr("离线", "Offline");
      } else if (state.isConnected) {
        badge.classList.add("badge-success");
        badgeText.textContent =
          state.rttMs !== null
            ? tr(`在线 · ${state.rttMs} ms`, `Online · ${state.rttMs} ms`)
            : tr("在线", "Online");
      } else {
        badge.classList.add("badge-muted");
        badgeText.textContent = tr("未连接", "Disconnected");
      }
    }

    const clusterPill = $("sidebar-cluster-pill");
    const clusterText = $("sidebar-cluster-text");
    const actCnt = activeCount();
    const maxCap = Number(state.capabilities.max_parallel_sessions || 5);
    if (clusterPill && clusterText) {
      clusterPill.className = "glass-badge sidebar-cluster-pill";
      if (state.isDisconnected) {
        clusterPill.dataset.state = "offline";
        clusterPill.classList.add("badge-warning");
        clusterText.textContent = tr("离线", "OFF");
      } else if (!state.isConnected) {
        clusterPill.dataset.state = "idle";
        clusterPill.classList.add("badge-muted");
        clusterText.textContent = "0";
      } else if (actCnt > 0) {
        clusterPill.dataset.state = "active";
        clusterPill.classList.add("badge-success");
        clusterText.textContent = `${actCnt}/${maxCap}`;
      } else {
        clusterPill.dataset.state = "ready";
        clusterPill.classList.add("badge-info");
        clusterText.textContent = `0/${maxCap}`;
      }
    }

    const bal = state.snapshot.usage && state.snapshot.usage.balance;
    const sbBalance = $("sidebar-balance");
    if (sbBalance) sbBalance.textContent = typeof bal === "number" ? `${bal.toFixed(2)} CU` : "—";

    const sbRtt = $("sidebar-rtt");
    if (sbRtt) sbRtt.textContent = state.rttMs !== null && state.isConnected && !state.isDisconnected ? `${state.rttMs} ms` : "—";

    const rttBars = $("sidebar-rtt-bars");
    if (rttBars) {
      let tier = "none";
      if (state.rttMs !== null && state.isConnected && !state.isDisconnected) {
        if (state.rttMs <= 80) tier = "excellent";
        else if (state.rttMs <= 180) tier = "good";
        else if (state.rttMs <= 400) tier = "fair";
        else tier = "poor";
      }
      rttBars.dataset.rttTier = tier;
    }

    const wbDot = $("nav-workbench-dot");
    if (wbDot) {
      const wbLive =
        (cur.workbench_available && cur.phase === "running") ||
        sessions.some((s) => s.phase === "running" && s.workbench_available);
      wbDot.classList.toggle("hidden", !wbLive);
    }

    const dlBadge = $("nav-downloads-badge");
    if (dlBadge) {
      const runningDlCount = sessions.reduce(
        (sum, s) => sum + Object.values(s.tasks || {}).filter((t) => t && t.state === "running").length,
        0
      );
      dlBadge.textContent = String(runningDlCount);
      dlBadge.classList.toggle("hidden", runningDlCount === 0);
    }

    const pluginsDot = $("nav-plugins-dot");
    if (pluginsDot) {
      const job = state.snapshot.plugin_deploy;
      const jobActive = Boolean(job && ACTIVE_JOB_STATES.has(job.state));
      const hasConflicts = (state.snapshot.plugin_conflicts || []).length > 0;
      pluginsDot.classList.toggle("hidden", !(jobActive || hasConflicts));
    }

    const studioDot = $("nav-studio-dot");
    if (studioDot) {
      studioDot.classList.toggle("hidden", !gpuSess);
    }

    const moreDot = $("mobile-more-dot");
    if (moreDot) {
      const secondaryLive = Boolean(gpuSess) || (state.snapshot.archive_pending || 0) > 0;
      moreDot.classList.toggle("hidden", !secondaryLive);
    }

    const offlineBanner = $("offline-banner");
    const offlineText = $("offline-banner-text");
    if (offlineBanner) offlineBanner.classList.toggle("hidden", !state.isDisconnected);
    if (offlineText) {
      offlineText.textContent = state.connectionError || tr("暂时无法连接到控制端", "Unable to reach controller.");
    }
  }

  function renderSessionSwitcher() {
    const bar = $("session-switcher-bar");
    const listEl = $("session-chips-list");
    if (!bar || !listEl) return;

    const sessions = state.snapshot.sessions || [];
    bar.classList.toggle("hidden", sessions.length === 0);
    clearEl(listEl);

    const activeId = activeSession().id;
    sessions.forEach((s) => {
      const selected = s.id === activeId;
      const phase = s.phase || "idle";
      const isLive = ACTIVE_PHASES.has(phase);
      const cpu = isCpuMode(s);
      const tag = cpu ? "CPU" : (s.gpu || "GPU");
      const shortPhase = {
        idle: ["空闲", "Idle"],
        queued: ["排队", "Queued"],
        running: ["运行中", "Running"],
        stopping: ["停止中", "Stopping"],
        release_pending: ["释放中", "Releasing"],
        stopped: ["已释放", "Stopped"],
        failed: ["失败", "Failed"],
      }[phase];
      const statusText =
        phase === "booting" || phase === "allocating"
          ? `${clampInt(s.progress, 0, 100, 0)}%`
          : (shortPhase ? tr(shortPhase[0], shortPhase[1]) : phaseLabel(phase));

      const chip = el("div", {
        class: `session-chip${selected ? " active" : ""}`,
        dataset: { phase, sessionId: s.id || "" },
        role: "button",
        tabindex: "0",
      });

      const dot = el("span", {
        class: `session-chip-dot${isLive ? " live" : ""}`,
        dataset: { phase },
      });
      const tierEl = el("span", { class: "session-chip-tier" }, tag);
      const labelEl = el("span", { class: "session-chip-label" }, statusText);
      chip.append(dot, tierEl, labelEl);

      if (phase === "running") {
        const dlCount = Object.values(s.tasks || {}).filter((t) => t && t.state === "running").length;
        const qPending = Number(s.queue_pending || 0);
        if (dlCount > 0) {
          chip.append(el("span", { class: "text-3 num" }, tr(`· ${dlCount} 下载中`, `· ${dlCount} downloading`)));
        } else if (!cpu && qPending > 0) {
          chip.append(el("span", { class: "text-3 num" }, tr(`· ${qPending} 排队`, `· ${qPending} queued`)));
        }
      }

      chip.addEventListener("click", () => selectSession(s.id));
      chip.addEventListener("keydown", (e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          selectSession(s.id);
        }
      });

      if (!isLive && s.id) {
        const closeBtn = el(
          "button",
          {
            class: "session-chip-close",
            type: "button",
            "aria-label": tr("移除记录", "Dismiss session"),
          },
          "×"
        );
        closeBtn.addEventListener("click", (e) => {
          e.stopPropagation();
          if (typeof dismissSession === "function") dismissSession(s.id);
        });
        chip.append(closeBtn);
      }

      listEl.append(chip);
    });

    const newBtn = $("btn-switcher-new");
    if (newBtn) newBtn.disabled = !canLaunchSession();
  }

  function renderSection(section) {
    if (section === "dashboard") {
      if (typeof renderDashboard === "function") renderDashboard();
      if (typeof renderDashRecentEvents === "function") renderDashRecentEvents();
    } else if (section === "workbench") {
      if (typeof renderWorkbench === "function") renderWorkbench();
    } else if (section === "mappings") {
      if (typeof renderMappings === "function") renderMappings();
    } else if (section === "downloads") {
      if (typeof renderDownloads === "function") renderDownloads();
    } else if (section === "plugins") {
      if (typeof renderPlugins === "function") renderPlugins();
    } else if (section === "studio") {
      if (typeof renderStudio === "function") renderStudio();
    } else if (section === "logs") {
      if (typeof renderEvents === "function") renderEvents();
      if (typeof renderReceipts === "function") renderReceipts();
    } else if (section === "settings") {
      if (typeof renderSettings === "function") renderSettings();
    }
    dirtySections.delete(section);
  }

  function invalidateSections(sections) {
    (sections || []).forEach((sec) => {
      if (!VALID_SECTIONS.has(sec)) return;
      if (sec === state.section) renderSection(sec);
      else dirtySections.add(sec);
    });
  }

  function renderAll(forceAll = false) {
    renderTopHeader();
    renderSessionSwitcher();
    if (forceAll) {
      VALID_SECTIONS.forEach((sec) => renderSection(sec));
      return;
    }
    VALID_SECTIONS.forEach((sec) => {
      if (sec !== state.section) dirtySections.add(sec);
    });
    renderSection(state.section);
  }

  function bindCoreEvents() {
    document.querySelectorAll("[data-nav]").forEach((btn) => {
      btn.addEventListener("click", () => {
        switchSection(btn.dataset.nav);
        if (typeof closeMobileSheet === "function") closeMobileSheet();
      });
    });

    document.querySelectorAll("[data-jump]").forEach((btn) => {
      btn.addEventListener("click", () => {
        switchSection(btn.dataset.jump);
      });
    });

    document.querySelectorAll("[data-theme-set]").forEach((btn) => {
      btn.addEventListener("click", () => {
        applyTheme(btn.dataset.themeSet);
      });
    });

    document.querySelectorAll("[data-lang-set]").forEach((btn) => {
      btn.addEventListener("click", () => {
        applyLanguage(btn.dataset.langSet);
      });
    });

    const topRefreshBtn = $("top-refresh-btn");
    if (topRefreshBtn) {
      topRefreshBtn.addEventListener("click", () => refreshState(false));
    }

    const offlineRetryBtn = $("offline-retry-btn");
    if (offlineRetryBtn) {
      offlineRetryBtn.addEventListener("click", () => connectAndSync(true));
    }

    const switcherNewBtn = $("btn-switcher-new");
    if (switcherNewBtn) {
      switcherNewBtn.addEventListener("click", () => {
        switchSection("dashboard");
        const launchCard = $("launch-card");
        if (launchCard) launchCard.scrollIntoView({ behavior: "smooth", block: "start" });
      });
    }

    const toastBanner = $("toast-banner");
    if (toastBanner) {
      toastBanner.addEventListener("click", () => {
        clearTimeout(state.toastTimer);
        state.toastTimer = null;
        toastBanner.classList.add("hidden");
      });
    }

    document.addEventListener("visibilitychange", () => {
      if (document.hidden) {
        clearTimeout(state.pollTimer);
        state.pollTimer = null;
        if (typeof stopStudioLogAutoPoll === "function") stopStudioLogAutoPoll();
      } else if (state.token && !state.pollHaltedAuth) {
        const myEpoch = connectionEpoch;
        refreshState(true).finally(() => {
          if (myEpoch === connectionEpoch && state.token && !state.pollHaltedAuth && !document.hidden) {
            scheduleNextPoll();
          }
        });
        if (state.section === "studio" && state.studio && state.studio.logAutoPoll) {
          const cur = activeSession();
          if (cur && cur.id && cur.phase === "running" && typeof fetchStudioLogs === "function") {
            fetchStudioLogs(true);
          }
          if (typeof startStudioLogAutoPoll === "function") startStudioLogAutoPoll();
        }
      }
    });
  }

// ==================== Module 2: Primary Views (Dashboard, Workbench, Mappings, Downloads) ====================

  const PRIMARY_LIFECYCLE_STEPS = ["queued", "allocating", "booting", "running", "stopping"];
  const PRIMARY_CATEGORY_ORDER = ["logs", "workflows", "input", "output", "bundle"];

  let primaryStopSessionId = null;
  let primaryStartingSession = false;
  let primarySubmittingDownload = false;
  let primaryPreflightBusy = false;
  let primaryUsageBusy = false;
  let primaryLastIdleSessionId = null;
  let primaryLastIdleServerVal = null;

  function primaryOn(id, evt, handler) {
    const node = $(id);
    if (node) node.addEventListener(evt, handler);
  }

  function primarySetHidden(idOrNode, hidden) {
    const node = typeof idOrNode === "string" ? $(idOrNode) : idOrNode;
    if (node) node.classList.toggle("hidden", Boolean(hidden));
  }

  function primarySetText(idOrNode, text) {
    const node = typeof idOrNode === "string" ? $(idOrNode) : idOrNode;
    if (node) node.textContent = text === null || text === undefined ? "" : String(text);
  }

  function primaryIcon(name) {
    return typeof svgIcon === "function" ? svgIcon(name) : null;
  }

  function primaryIsSoftWait(text) {
    const lower = String(text || "").toLowerCase();
    return lower.includes("public comfyui tunnel")
      || lower.includes("checking_authenticated_tunnel")
      || lower.includes("waiting_public_tunnel")
      || lower.includes("retrying_allocation");
  }

  async function primaryCopyText(text, successMsg, failMsg) {
    if (!text) return;
    try {
      await navigator.clipboard.writeText(String(text));
      showToast(successMsg, "success");
    } catch {
      showToast(failMsg || tr("复制失败，请手动复制", "Copy failed; please copy manually."), "warning");
    }
  }

  function primaryGpuInfo(gpu) {
    const raw = typeof gpuMeta === "function" ? gpuMeta(gpu) : null;
    const defaults = {
      CPU: {
        vram: tr("无 GPU", "No GPU"),
        tier: tr("仅下载模型", "Downloads only"),
        hint: tr("CPU 模式只把模型下载到网盘，不运行 ComfyUI。", "CPU mode downloads models to Drive; ComfyUI does not run."),
      },
      T4: {
        vram: "16 GB",
        tier: tr("入门", "Entry"),
        hint: "",
      },
      L4: {
        vram: "24 GB",
        tier: tr("均衡", "Balanced"),
        hint: "",
      },
      G4: {
        vram: "24 GB",
        tier: "RTX PRO",
        hint: "",
      },
      A100: {
        vram: "40/80 GB",
        tier: tr("大模型", "Large Models"),
        hint: "",
      },
      H100: {
        vram: "80 GB",
        tier: tr("旗舰", "Flagship"),
        hint: "",
      },
    };
    const key = String(gpu || "").toUpperCase();
    const fb = defaults[key] || { vram: key || "GPU", tier: key || "GPU", hint: "" };
    const cpuSpec = tr("无 GPU", "No GPU");
    if (!raw || typeof raw !== "object") {
      return {
        name: gpu,
        vram: fb.vram,
        spec: key === "CPU" ? cpuSpec : fb.vram,
        tier: typeof raw === "string" && raw ? raw : fb.tier,
        recommended: key === "L4",
        hint: fb.hint,
      };
    }
    return {
      name: raw.name || raw.label || gpu,
      vram: raw.vram || raw.spec || raw.memory || fb.vram,
      spec: key === "CPU" ? cpuSpec : (raw.vramShort || fb.vram),
      tier: raw.subtitle || raw.tierLabel || raw.sub || fb.tier,
      tierKey: raw.tier || "standard",
      recommended: typeof raw.recommended === "boolean" ? raw.recommended : key === "L4",
      hint: raw.hint || raw.desc || raw.description || fb.hint,
    };
  }

  function primaryEnabledPluginRecGpus() {
    const rec = new Set();
    const plugins = (state.snapshot && state.snapshot.plugins) || [];
    plugins.forEach((p) => {
      if (!p || !p.enabled) return;
      const g = p.recommended_gpu || (p.manifest && p.manifest.runtime && p.manifest.runtime.recommended_gpu);
      if (g) rec.add(String(g).trim().toUpperCase());
    });
    return rec;
  }

  function primaryComputeLifecycleStates(phase, detail, progress) {
    const res = {
      queued: "pending",
      allocating: "pending",
      booting: "pending",
      running: "pending",
      stopping: "pending",
    };
    if (phase === "queued") {
      res.queued = "active";
    } else if (phase === "allocating") {
      res.queued = "done";
      res.allocating = "active";
    } else if (phase === "booting") {
      res.queued = "done";
      res.allocating = "done";
      res.booting = "active";
    } else if (phase === "running") {
      res.queued = "done";
      res.allocating = "done";
      res.booting = "done";
      res.running = "active";
    } else if (phase === "stopping" || phase === "release_pending") {
      res.queued = "done";
      res.allocating = "done";
      res.booting = "done";
      res.running = "done";
      res.stopping = "active";
    } else if (phase === "stopped") {
      PRIMARY_LIFECYCLE_STEPS.forEach((step) => { res[step] = "done"; });
    } else if (phase === "failed") {
      const d = String(detail || "").toLowerCase();
      const pct = Number(progress || 0);
      if (d === "preflight_failed" || d === "compute_units_required" || d === "mappings_incomplete" || pct < 10) {
        res.queued = "error";
      } else if (d.includes("allocat") || d.includes("colab_") || pct < 35) {
        res.queued = "done";
        res.allocating = "error";
      } else if (pct < 95) {
        res.queued = "done";
        res.allocating = "done";
        res.booting = "error";
      } else {
        res.queued = "done";
        res.allocating = "done";
        res.booting = "done";
        res.running = "error";
      }
    }
    return res;
  }

  // ==================== View 1: Dashboard Actions & Renderer ====================

  async function refreshUsage() {
    if (!state.token || primaryUsageBusy) return;
    const myEpoch = connectionEpoch;
    primaryUsageBusy = true;
    const btn = $("btn-refresh-usage");
    if (btn) btn.disabled = true;
    try {
      const usage = await apiFetch("GET", "/v1/usage");
      if (myEpoch !== connectionEpoch) return;
      stateSyncSeq += 1;
      state.snapshot.usage = usage;
      renderAll();
      showToast(tr("余额已刷新", "Balance refreshed."), "success");
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
    } finally {
      primaryUsageBusy = false;
      if (btn) btn.disabled = false;
    }
  }

  async function runPreflight() {
    if (!state.token || primaryPreflightBusy) return;
    if (state.mappingsDirty) {
      showToast(tr("请先保存目录配置", "Save folder mappings first."), "warning");
      return;
    }
    primaryPreflightBusy = true;
    const myEpoch = connectionEpoch;
    const dashBtn = $("btn-dashboard-preflight");
    const mapBtn = $("btn-run-preflight");
    if (dashBtn) dashBtn.disabled = true;
    if (mapBtn) mapBtn.disabled = true;
    try {
      const pf = await apiFetch("POST", "/v1/preflight");
      if (myEpoch !== connectionEpoch) return;
      state.preflight = pf;
      renderAll();
      if (state.preflight && state.preflight.ok) {
        showToast(tr("网盘目录检查通过", "Drive check passed."), "success");
      } else {
        const errCnt = Object.keys((state.preflight && state.preflight.errors) || {}).length;
        showToast(tr(`发现 ${errCnt} 处目录问题`, `Found ${errCnt} folder issue(s).`), "error");
      }
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
    } finally {
      primaryPreflightBusy = false;
      renderAll();
    }
  }

  async function startSession() {
    if (primaryStartingSession) return;
    if (!state.token) {
      showToast(tr("请先在设置页连接控制端", "Connect to your controller in Settings first."), "warning");
      return;
    }
    if (!canLaunchSession()) {
      showToast(tr("同时运行的实例数量已达上限", "Max concurrent instances reached."), "warning");
      return;
    }
    primaryStartingSession = true;
    const myEpoch = connectionEpoch;
    const startBtn = $("btn-start-session");
    if (startBtn) startBtn.disabled = true;
    try {
      const isCpu = String(state.selectedGpu || "").toUpperCase() === "CPU";
      const payload = {
        gpu: state.selectedGpu,
        high_memory: isCpu ? false : Boolean(state.highMemory),
        idle_minutes: clampInt(state.idleMinutes, 5, 120, 30),
        max_runtime_minutes: clampInt(state.maxRuntimeMinutes, 20, 720, 240),
      };
      if (isPreflightValid()) payload.preflight_id = state.preflight.id;
      const created = await apiFetch("POST", "/v1/session/start", payload);
      if (myEpoch !== connectionEpoch) return;
      stateSyncSeq += 1;
      state.snapshot.sessions = [created, ...(state.snapshot.sessions || []).filter((s) => s.id !== created.id)];
      state.snapshot.session = created;
      state.selectedSessionId = created.id;
      state.preflight = null;
      primaryLastIdleSessionId = null;
      renderAll();
      showToast(
        isCpu
          ? tr("正在启动无卡下载实例（CPU）…", "Launching CPU Download Mode...")
          : tr(`正在启动 ${state.selectedGpu} 实例…`, `Launching ${state.selectedGpu} instance...`),
        "info"
      );
      scheduleNextPoll();
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
      await refreshState(true);
    } finally {
      primaryStartingSession = false;
      invalidateSections(["dashboard"]);
    }
  }

  async function stopSession(sessionId = null) {
    const sid = sessionId || primaryStopSessionId || activeSession().id;
    primaryStopSessionId = null;
    if (!sid) return;
    const myEpoch = connectionEpoch;
    try {
      const updated = await apiFetch("POST", `/v1/sessions/${encodeURIComponent(sid)}/stop`);
      if (myEpoch !== connectionEpoch) return;
      stateSyncSeq += 1;
      state.snapshot.sessions = (state.snapshot.sessions || []).map((s) => (s.id === updated.id ? updated : s));
      if (!state.snapshot.session || state.snapshot.session.id === updated.id) {
        state.snapshot.session = updated;
      }
      if (sid === activeSession().id) {
        workbenchLoadSeq += 1;
        state.workbench = null;
        state.wbLoadedUrl = "";
        const frame = $("wb-canvas-frame");
        if (frame && frame.hasAttribute("src")) frame.removeAttribute("src");
        exitCanvasFullscreen();
      }
      renderAll();
      showToast(tr("正在停止并释放实例…", "Stopping and releasing instance..."), "info");
      scheduleNextPoll();
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
      await refreshState(true);
    }
  }

  async function dismissSession(sessionId) {
    if (!sessionId) return;
    const myEpoch = connectionEpoch;
    try {
      await apiFetch("DELETE", `/v1/sessions/${encodeURIComponent(sessionId)}`);
      if (myEpoch !== connectionEpoch) return;
      stateSyncSeq += 1;
      state.snapshot.sessions = (state.snapshot.sessions || []).filter((s) => s.id !== sessionId);
      if (state.snapshot.session && state.snapshot.session.id === sessionId) {
        state.snapshot.session = state.snapshot.sessions[0] || {
          id: null,
          phase: "idle",
          mode: "comfyui",
          progress: 0,
          retry_attempt: 0,
          idle_minutes: 30,
          max_runtime_minutes: 240,
          mounts: [],
          tasks: {},
          workbench_available: false,
        };
      }
      if (state.selectedSessionId === sessionId) {
        state.selectedSessionId = (state.snapshot.sessions[0] && state.snapshot.sessions[0].id) || null;
      }
      if (typeof syncWorkbenchForActive === "function") syncWorkbenchForActive();
      renderAll();
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
    }
  }

  async function applyRunningIdle() {
    const cur = activeSession();
    if (!cur.id || cur.phase !== "running") return;
    const myEpoch = connectionEpoch;
    const slider = $("running-idle-slider");
    const minutes = clampInt(slider ? slider.value : cur.idle_minutes, 5, 120, 30);
    const applyBtn = $("btn-apply-running-idle");
    if (applyBtn) applyBtn.disabled = true;
    try {
      const updated = await apiFetch("PUT", `/v1/sessions/${encodeURIComponent(cur.id)}/idle`, { minutes });
      if (myEpoch !== connectionEpoch) return;
      stateSyncSeq += 1;
      state.snapshot.sessions = (state.snapshot.sessions || []).map((s) => (s.id === updated.id ? updated : s));
      if (state.snapshot.session && state.snapshot.session.id === updated.id) {
        state.snapshot.session = updated;
      }
      primaryLastIdleServerVal = null;
      renderAll();
      showToast(
        tr(`空闲自动关机已更新为 ${updated.idle_minutes} 分钟`, `Auto-stop updated to ${updated.idle_minutes} min.`),
        "success"
      );
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
    } finally {
      if (applyBtn) applyBtn.disabled = false;
    }
  }

  function openStopModal(sessionId = null) {
    const list = (state.snapshot && state.snapshot.sessions) || [];
    const target = (sessionId && list.find((s) => s.id === sessionId)) || activeSession();
    if (!target || !target.id) return;
    primaryStopSessionId = target.id;
    const runningDl = Object.values(target.tasks || {}).some((t) => t && t.state === "running");
    const isBusy = Boolean(target.busy || runningDl);
    primarySetText("stop-modal-title", tr(`确认停止 ${displayGpuLabel(target)}？`, `Stop ${displayGpuLabel(target)}?`));
    primarySetText(
      "stop-modal-body",
      isBusy
        ? tr("当前实例还有任务或模型下载正在运行，确认立即停止并释放吗？", "Tasks or downloads are currently running on this instance. Stop and release it anyway?")
        : tr("将同步保存 Google Drive 网盘缓存并安全释放当前云端实例。", "Pending Drive writes will be flushed safely before releasing this cloud instance.")
    );
    primarySetHidden("stop-modal", false);
  }

  function closeStopModal() {
    primaryStopSessionId = null;
    const m = $("stop-modal");
    if (m) m.classList.add("hidden");
  }

  function renderDashboard() {
    const cur = activeSession();
    const phase = cur.phase || "idle";
    const active = ACTIVE_PHASES.has(phase);
    const running = phase === "running";
    const cpuOnly = isCpuMode(cur);

    // 1. Unpaired / Onboarding Callout with 2-Step Checklist
    const google = (state.snapshot && state.snapshot.google) || {};
    const hasToken = Boolean(state.token);
    const connDone = Boolean(hasToken && state.isConnected && !state.isDisconnected);
    const driveLinked = Boolean(google.drive);
    const colabLinked = Boolean(google.colab);
    const authDone = Boolean(driveLinked && colabLinked);
    primarySetHidden("unpaired-callout", hasToken && authDone);

    const stepConn = $("unpaired-step-conn");
    if (stepConn) stepConn.dataset.stepState = connDone ? "done" : "pending";
    const stepAuth = $("unpaired-step-auth");
    if (stepAuth) stepAuth.dataset.stepState = authDone ? "done" : "pending";

    // 2. Hero Header & Phase Badge
    const heroCard = $("hero-session-card") || document.querySelector(".hero-session-card");
    if (heroCard) heroCard.dataset.phase = phase;

    primarySetText(
      "session-hero-title",
      cur.id && phase !== "idle"
        ? `${displayGpuLabel(cur)} · #${String(cur.id).slice(0, 6)}`
        : msgKey("instanceStatusTitle")
    );
    primarySetText("session-detail-text", detailLabel(cur.detail));
    primarySetText("session-phase-text", phaseLabel(phase));

    const pBadge = $("session-phase-badge");
    if (pBadge) {
      pBadge.dataset.phase = phase;
      pBadge.className = "glass-badge";
      if (phase === "running" || phase === "stopped") pBadge.classList.add("badge-success");
      else if (phase === "queued" || phase === "allocating" || phase === "booting") pBadge.classList.add("badge-info");
      else if (phase === "stopping" || phase === "release_pending") pBadge.classList.add("badge-warning");
      else if (phase === "failed") pBadge.classList.add("badge-danger");
      else pBadge.classList.add("badge-muted");
    }

    // 3. 5-Step Lifecycle Stepper
    const stepper = $("lifecycle-stepper");
    if (stepper) {
      stepper.dataset.phase = phase;
      const stepStates = primaryComputeLifecycleStates(phase, cur.detail, cur.progress);
      PRIMARY_LIFECYCLE_STEPS.forEach((stepKey) => {
        const node = stepper.querySelector(`[data-step="${stepKey}"]`);
        if (node) node.dataset.stepState = stepStates[stepKey] || "pending";
      });
    }

    // 4. Hero Telemetry KPIs
    primarySetText("metric-gpu", displayGpuLabel(cur));
    if (running) {
      if (cpuOnly) {
        const dlCount = Object.values(cur.tasks || {}).filter((t) => t && t.state === "running").length;
        primarySetText("metric-queue", tr(`下载中 ${dlCount}`, `Downloading ${dlCount}`));
      } else {
        primarySetText(
          "metric-queue",
          tr(`运行 ${cur.queue_running || 0} · 排队 ${cur.queue_pending || 0}`, `Run ${cur.queue_running || 0} · Queued ${cur.queue_pending || 0}`)
        );
      }
      primarySetText("metric-idle", `${formatDuration(cur.idle_seconds || 0)} / ${cur.idle_minutes || 30}m`);
    } else {
      primarySetText("metric-queue", "—");
      primarySetText("metric-idle", `${cur.idle_minutes || 30}m`);
    }
    primarySetText("metric-max-runtime", `${cur.max_runtime_minutes || 240} ${tr("分钟", "min")}`);

    // 5. Native Deploy Progress Bar
    const showProg = active && !running;
    primarySetHidden("deploy-progress-wrap", !showProg);
    if (showProg) {
      const pct = clampInt(cur.progress, 0, 100, 0);
      primarySetText("deploy-progress-pct", `${pct}%`);
      const progBar = $("deploy-progress-bar");
      if (progBar) progBar.value = pct;
    }

    // 6. Contextual Session Notices
    const noticesEl = $("session-notices");
    if (noticesEl) {
      clearEl(noticesEl);
      if (phase === "allocating" && cur.detail === "retrying_allocation") {
        noticesEl.append(
          el(
            "div",
            { class: "notice-banner notice-info" },
            tr(
              `Colab 繁忙，正在第 ${cur.retry_attempt || 1} 次自动重试…`,
              `Colab is busy. Auto-retry #${cur.retry_attempt || 1}...`
            )
          )
        );
      }
      if (
        phase === "booting"
        && (cur.detail === "waiting_public_tunnel" || cur.detail === "checking_authenticated_tunnel" || primaryIsSoftWait(cur.error))
      ) {
        noticesEl.append(
          el(
            "div",
            { class: "notice-banner notice-info" },
            tr("正在等待安全通道就绪…", "Waiting for the secure tunnel...")
          )
        );
      }
      if (cur.flush === "confirmed") {
        noticesEl.append(
          el("div", { class: "notice-banner notice-success" }, tr("网盘文件已全部写回。", "All Drive writes synced."))
        );
      } else if (cur.flush === "unconfirmed") {
        noticesEl.append(
          el(
            "div",
            { class: "notice-banner notice-warning" },
            tr("已优先释放以避免计费，请检查网盘最新文件。", "Released early to avoid billing. Check your latest Drive files.")
          )
        );
      }
      if (phase === "release_pending") {
        noticesEl.append(
          el("div", { class: "notice-banner notice-warning" }, tr("正在等待 Colab 确认释放…", "Waiting for Colab release confirmation..."))
        );
      }
      if (cur.release_confirmed && (phase === "stopped" || phase === "failed")) {
        noticesEl.append(
          el("div", { class: "notice-banner notice-success" }, tr("实例已确认释放。", "Instance release confirmed."))
        );
      }
      if (cur.error && !primaryIsSoftWait(cur.error)) {
        noticesEl.append(
          el("div", { class: `notice-banner ${phase === "failed" ? "notice-danger" : "notice-warning"}` }, friendlyError(cur.detail, cur.error))
        );
      }
    }

    // 7. Mounted Folder Chips (subtle rw/ro suffix, no badges)
    const mounts = cur.mounts || [];
    primarySetHidden("session-mounts-wrap", mounts.length === 0);
    const mountsList = $("session-mounts-list");
    if (mountsList) {
      clearEl(mountsList);
      mounts.forEach((m) => {
        const isRw = WRITABLE_KINDS.has(m);
        const chip = el(
          "span",
          {
            class: "mount-chip mount-pill mono",
            dataset: { perm: isRw ? "rw" : "ro" },
            title: isRw ? tr("可读写", "Read-write") : tr("只读", "Read-only"),
          },
          [
            el("span", {}, m),
            el("span", { class: `perm-tag ${isRw ? "perm-rw" : "perm-ro"}` }, isRw ? "rw" : "ro"),
          ]
        );
        mountsList.append(chip);
      });
    }

    // 8. Hero Action Buttons
    primarySetHidden("btn-open-workbench-hero", !(running && cur.workbench_available));
    primarySetHidden("btn-go-downloads-hero", !(running && cpuOnly));
    const canHotRestart = Boolean(running && !cpuOnly && (cur.workbench_available || cur.mode === "comfyui"));
    const isRestarting = Boolean(state.studio && state.studio.restarting);
    primarySetHidden("btn-hot-restart-hero", !canHotRestart);
    const restartHeroBtn = $("btn-hot-restart-hero");
    if (restartHeroBtn) {
      restartHeroBtn.disabled = !canHotRestart || isRestarting;
      const restartLabel = isRestarting ? msgKey("hotRestarting") : msgKey("hotRestartBtn");
      const lbl = restartHeroBtn.querySelector("span");
      if (lbl) lbl.textContent = restartLabel;
      else restartHeroBtn.textContent = restartLabel;
    }

    primarySetHidden("btn-stop-session", !active);
    const stopBtn = $("btn-stop-session");
    if (stopBtn) stopBtn.disabled = phase === "stopping" || phase === "release_pending";

    // 9. Live Running Idle Panel
    primarySetHidden("running-idle-panel", !running);
    const liveSlider = $("running-idle-slider");
    if (liveSlider) {
      const serverIdle = clampInt(cur.idle_minutes, 5, 120, 30);
      if (
        (cur.id !== primaryLastIdleSessionId || serverIdle !== primaryLastIdleServerVal)
        && document.activeElement !== liveSlider
      ) {
        liveSlider.value = String(serverIdle);
        primaryLastIdleSessionId = cur.id;
        primaryLastIdleServerVal = serverIdle;
      }
      primarySetText("running-idle-val", liveSlider.value);
    }

    // 10. Rich GPU Tier Cards & Launch Studio
    const gpuContainer = $("gpu-cards");
    const canStart = canLaunchSession();
    const pluginRecGpus = primaryEnabledPluginRecGpus();
    if (gpuContainer) {
      clearEl(gpuContainer);
      const choices = (state.capabilities && state.capabilities.gpu_choices) || ["CPU", "T4", "L4", "G4", "A100", "H100"];
      choices.forEach((gpu) => {
        const info = primaryGpuInfo(gpu);
        const upper = String(gpu).toUpperCase();
        const isPluginRec = pluginRecGpus.has(upper);
        const isDefaultRec = upper === "L4" && !isPluginRec;
        const isRecommended = isPluginRec || isDefaultRec;
        const selected = state.selectedGpu === gpu;

        const topRow = el("div", { class: "gpu-card-top" }, [
          el("strong", { class: "gpu-card-name" }, info.name),
          isRecommended
            ? el(
                "span",
                {
                  class: "gpu-rec-badge",
                  dataset: { recSource: isPluginRec ? "plugin" : "default" },
                },
                isPluginRec ? tr("插件推荐", "Recommended") : tr("推荐", "Recommended")
              )
            : null,
        ]);

        const btn = el(
          "button",
          {
            class: `gpu-card${selected ? " selected" : ""}${isRecommended ? " gpu-card-recommended" : ""}`,
            type: "button",
            "aria-pressed": String(selected),
            dataset: { gpu: upper, tier: info.tierKey || "standard", recommended: isRecommended ? "true" : "false" },
          },
          [
            topRow,
            el("span", { class: "gpu-card-vram mono" }, info.spec || info.vram),
            el("span", { class: "gpu-card-tier" }, info.tier),
          ]
        );
        btn.disabled = !canStart;
        btn.addEventListener("click", () => {
          state.selectedGpu = gpu;
          renderDashboard();
        });
        gpuContainer.append(btn);
      });
    }

    const selUpper = String(state.selectedGpu || "").toUpperCase();
    const selInfo = primaryGpuInfo(state.selectedGpu);
    if (selUpper === "CPU") {
      primarySetText(
        "selected-gpu-hint",
        selInfo.hint || tr(
          "CPU 模式只把模型下载到网盘，不运行 ComfyUI。",
          "CPU mode downloads models to Drive; ComfyUI does not run."
        )
      );
    } else if (pluginRecGpus.has(selUpper)) {
      primarySetText(
        "selected-gpu-hint",
        tr(
          `${state.selectedGpu} 符合已启用插件的推荐规格。`,
          `${state.selectedGpu} matches your enabled plugins' recommendation.`
        )
      );
    } else if (pluginRecGpus.size > 0) {
      const recList = Array.from(pluginRecGpus).join(" / ");
      primarySetText(
        "selected-gpu-hint",
        tr(
          `GPU 模式会自动部署 ComfyUI。插件推荐：${recList}`,
          `GPU mode deploys ComfyUI. Plugins recommend: ${recList}`
        )
      );
    } else {
      primarySetText(
        "selected-gpu-hint",
        selInfo.hint || tr(
          "GPU 模式会自动部署 ComfyUI，Colab 繁忙时自动重试。",
          "GPU mode deploys ComfyUI and retries when Colab is busy."
        )
      );
    }

    const highMemChk = $("chk-high-memory");
    if (highMemChk) {
      highMemChk.checked = Boolean(state.highMemory);
      highMemChk.disabled = !canStart || selUpper === "CPU";
    }
    const sIdle = $("slider-idle");
    if (sIdle && document.activeElement !== sIdle) sIdle.value = String(state.idleMinutes);
    const sMax = $("slider-max-runtime");
    if (sMax && document.activeElement !== sMax) sMax.value = String(state.maxRuntimeMinutes);
    primarySetText("label-idle-val", `${state.idleMinutes} ${tr("分钟", "min")}`);
    primarySetText("label-max-runtime-val", `${state.maxRuntimeMinutes} ${tr("分钟", "min")}`);

    const dashPfBtn = $("btn-dashboard-preflight");
    if (dashPfBtn) dashPfBtn.disabled = !state.token || primaryPreflightBusy;

    const startBtn = $("btn-start-session");
    if (startBtn) {
      startBtn.disabled = !canStart || primaryStartingSession;
      startBtn.textContent = primaryStartingSession
        ? tr("正在提交启动…", "Launching...")
        : selUpper === "CPU"
          ? tr("启动 CPU 下载模式", "Launch CPU Download Mode")
          : tr(`启动 ${state.selectedGpu} 实例`, `Launch ${state.selectedGpu}`);
    }

    // 11. Right Rail: Compute Units & Hours-Left Estimator + Linked Dots
    const u = (state.snapshot && state.snapshot.usage) || {};
    primarySetText("usage-balance", typeof u.balance === "number" ? `${u.balance.toFixed(2)} CU` : "—");
    primarySetText("usage-burn", typeof u.units_per_hour === "number" ? `${u.units_per_hour.toFixed(2)} CU/h` : "—");
    if (typeof u.balance === "number" && u.balance > 0 && typeof u.units_per_hour === "number" && u.units_per_hour > 0) {
      const hoursLeft = u.balance / u.units_per_hour;
      primarySetText("usage-hours-left", `≈ ${hoursLeft.toFixed(1)}h`);
    } else {
      primarySetText("usage-hours-left", "—");
    }
    primarySetText("usage-active-count", tr(`活跃实例：${u.active_assignments || 0}`, `Active: ${u.active_assignments || 0}`));
    primarySetHidden("usage-stale-notice", !u.stale);

    primarySetText("dash-drive-email", google.drive || tr("未授权", "Not linked"));
    const driveDot = $("dash-drive-dot");
    if (driveDot) {
      driveDot.dataset.linked = driveLinked ? "true" : "false";
      driveDot.classList.toggle("linked", driveLinked);
      driveDot.classList.toggle("dot-success", driveLinked);
    }

    primarySetText("dash-colab-email", google.colab || tr("未授权", "Not linked"));
    const colabDot = $("dash-colab-dot");
    if (colabDot) {
      colabDot.dataset.linked = colabLinked ? "true" : "false";
      colabDot.classList.toggle("linked", colabLinked);
      colabDot.classList.toggle("dot-success", colabLinked);
    }

    // 12. Right Rail: Environment Readiness Card (Mappings + Preflight + Plugins)
    const folderCount = Object.keys((state.snapshot && state.snapshot.mappings && state.snapshot.mappings.folders) || {}).length;
    primarySetText("dash-mappings-count", tr(`已配置 ${folderCount} 个目录`, `${folderCount} folders configured`));

    const pfBadge = $("dash-preflight-badge");
    const rem = preflightRemainingSeconds();
    if (!state.preflight) {
      if (pfBadge) {
        pfBadge.className = `glass-badge ${folderCount > 0 ? "badge-muted" : "badge-warning"}`;
        pfBadge.textContent = folderCount > 0 ? tr("待自检", "Optional") : tr("未配置", "Unset");
      }
      primarySetText(
        "dash-preflight-status",
        folderCount > 0
          ? tr("目录已配置，可直接启动。", "Folders configured. Ready to launch.")
          : tr("请先配置可写的 logs 目录。", "Configure a writable logs folder first.")
      );
    } else if (state.preflight.ok && rem > 0) {
      if (pfBadge) {
        pfBadge.className = "glass-badge badge-success";
        pfBadge.textContent = tr("已通过", "Passed");
      }
      primarySetText(
        "dash-preflight-status",
        tr(`目录检查通过 · 有效 ${formatDuration(rem)}`, `Drive check passed · valid ${formatDuration(rem)}`)
      );
    } else if (state.preflight.ok) {
      if (pfBadge) {
        pfBadge.className = "glass-badge badge-warning";
        pfBadge.textContent = tr("已过期", "Expired");
      }
      primarySetText(
        "dash-preflight-status",
        tr("上次自检已过期，可直接启动或重新检查。", "Previous check expired. Launch directly or check again.")
      );
    } else {
      const errCnt = Object.keys(state.preflight.errors || {}).length;
      if (pfBadge) {
        pfBadge.className = "glass-badge badge-danger";
        pfBadge.textContent = tr(`${errCnt} 处异常`, `${errCnt} Issue(s)`);
      }
      primarySetText(
        "dash-preflight-status",
        tr(`发现 ${errCnt} 处目录问题`, `Found ${errCnt} folder issue(s)`)
      );
    }

    const plugins = (state.snapshot && state.snapshot.plugins) || [];
    const enabledCount = plugins.filter((p) => p && p.enabled).length;
    const conflicts = (state.snapshot && state.snapshot.plugin_conflicts) || [];
    primarySetText(
      "dash-plugins-count",
      tr(`已启用 ${enabledCount} / 共 ${plugins.length} 个插件`, `${enabledCount} enabled / ${plugins.length} installed`)
    );
    const pluginsBadge = $("dash-plugins-badge");
    if (pluginsBadge) {
      if (conflicts.length > 0) {
        pluginsBadge.className = "glass-badge badge-danger";
        pluginsBadge.textContent = tr(`${conflicts.length} 处冲突`, `${conflicts.length} Conflict(s)`);
      } else if (enabledCount > 0) {
        pluginsBadge.className = "glass-badge badge-success";
        pluginsBadge.textContent = tr(`${enabledCount} 已启用`, `${enabledCount} Active`);
      } else {
        pluginsBadge.className = "glass-badge badge-muted";
        pluginsBadge.textContent = tr("未启用", "None");
      }
    }

    // 13. Right Rail: Archive Pending Status
    const pending = (state.snapshot && state.snapshot.archive_pending) || 0;
    primarySetText("dash-archive-pending", pending > 0 ? tr(`待同步：${pending}`, `Syncing: ${pending}`) : tr("已全部同步", "All synced"));
  }

  // ==================== View 2: ComfyUI Canvas (Workbench) ====================

  async function loadWorkbench() {
    const cur = activeSession();
    if (!cur.id || !cur.workbench_available || cur.phase !== "running") return;
    const targetSessionId = cur.id;
    const myEpoch = connectionEpoch;
    const mySeq = ++workbenchLoadSeq;
    try {
      const wb = await apiFetch("GET", `/v1/sessions/${encodeURIComponent(targetSessionId)}/workbench`);
      if (myEpoch !== connectionEpoch || mySeq !== workbenchLoadSeq) return;
      const nowCur = activeSession();
      if (!nowCur || nowCur.id !== targetSessionId || nowCur.phase !== "running" || !nowCur.workbench_available) return;
      const parsed = new URL(wb.url);
      if (parsed.protocol !== "https:" || !/^[a-z0-9-]+\.trycloudflare\.com$/.test(parsed.hostname)) {
        throw new Error("Invalid workbench URL");
      }
      state.workbench = wb;
      invalidateSections(["workbench"]);
    } catch (err) {
      if (myEpoch !== connectionEpoch || mySeq !== workbenchLoadSeq || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
    }
  }

  function enterCanvasFullscreen() {
    const wrap = $("wb-canvas-wrap");
    if (!wrap) return;
    state.wbFullscreen = true;
    wrap.classList.add("canvas-fullscreen-mode");
    wrap.dataset.fullscreen = "true";
    primarySetHidden("wb-fullscreen-bar", false);
    primarySetHidden("btn-wb-exit-fullscreen", false);
    if (wrap.requestFullscreen) {
      wrap.requestFullscreen().catch(() => {});
    }
  }

  function exitCanvasFullscreen() {
    const wrap = $("wb-canvas-wrap");
    state.wbFullscreen = false;
    if (wrap) {
      wrap.classList.remove("canvas-fullscreen-mode");
      wrap.dataset.fullscreen = "false";
    }
    primarySetHidden("wb-fullscreen-bar", true);
    if (document.fullscreenElement && document.exitFullscreen) {
      document.exitFullscreen().catch(() => {});
    }
  }

  function renderWorkbench() {
    const cur = activeSession();
    const ready = cur.phase === "running" && Boolean(cur.workbench_available);
    primarySetHidden("workbench-empty", ready);
    primarySetHidden("workbench-ready", !ready);

    if (!ready) {
      if (state.wbFullscreen) exitCanvasFullscreen();
      primarySetText(
        "workbench-empty-desc",
        isCpuMode(cur)
          ? tr(
              "所选实例为 CPU 下载模式，没有画布。请切换或启动 GPU 实例。",
              "The selected instance is in CPU Download Mode. Switch to or launch a GPU instance."
            )
          : msgKey("canvasNotReadySub")
      );
      return;
    }

    primarySetText("wb-gpu-text", displayGpuLabel(cur));
    const gpuBadge = $("wb-gpu-badge");
    if (gpuBadge) gpuBadge.dataset.gpu = String(cur.gpu || "").toUpperCase();

    const credsOpen = Boolean(state.wbCredsOpen);
    const drawer = $("wb-cred-drawer");
    if (drawer) {
      drawer.dataset.open = credsOpen ? "true" : "false";
      drawer.setAttribute("aria-hidden", credsOpen ? "false" : "true");
    }
    const credsBtn = $("btn-wb-toggle-creds");
    if (credsBtn) {
      credsBtn.setAttribute("aria-expanded", credsOpen ? "true" : "false");
      credsBtn.classList.toggle("active", credsOpen);
    }

    const wb = state.workbench;
    const hasWb = Boolean(wb && wb.url);
    ["btn-wb-copy-pass", "btn-wb-open-tab", "btn-wb-copy-user", "btn-wb-copy-url", "btn-wb-fs-copy-pass"].forEach((id) => {
      const btn = $(id);
      if (btn) btn.disabled = !hasWb;
    });

    const restarting = Boolean(state.studio && state.studio.restarting);
    const wbRestart = $("btn-wb-hot-restart");
    if (wbRestart) wbRestart.disabled = restarting || isCpuMode(cur);
    const fsRestart = $("btn-wb-fs-restart");
    if (fsRestart) fsRestart.disabled = restarting || isCpuMode(cur);

    const stopBtn = $("btn-wb-stop");
    if (stopBtn) stopBtn.disabled = cur.phase === "stopping" || cur.phase === "release_pending";

    if (hasWb) {
      primarySetText("wb-url-display", state.wbMaskUrl ? "https://••••••.trycloudflare.com" : wb.url);
      primarySetText("btn-wb-toggle-url", state.wbMaskUrl ? msgKey("showUrl") : msgKey("hideUrl"));
      primarySetText("wb-user-display", wb.username || "xicolab");
      primarySetText("wb-pass-display", state.wbMaskPass ? "••••••••••••" : (wb.password || ""));
      primarySetText("btn-wb-toggle-pass", state.wbMaskPass ? msgKey("showPass") : msgKey("hidePass"));

      const frame = $("wb-canvas-frame");
      if (frame && state.wbLoadedUrl !== wb.url) {
        state.wbLoadedUrl = wb.url;
        frame.src = wb.url;
      }
    } else {
      primarySetText("wb-url-display", tr("正在获取安全隧道地址…", "Loading secure tunnel URL..."));
      primarySetText("wb-user-display", "—");
      primarySetText("wb-pass-display", "—");
    }
  }

  // ==================== View 3: Drive Folders & Mappings ====================

  function buildMappingsPayload() {
    const folders = {};
    Object.keys(state.mappingsDraft.folders || {}).sort().forEach((k) => {
      const b = state.mappingsDraft.folders[k];
      const entry = { folder_id: String(b.folder_id || "").trim() };
      if (b.relative && String(b.relative).trim()) entry.relative = String(b.relative).trim();
      folders[k] = entry;
    });
    const payload = {
      folders,
      required_nodes: (state.mappingsDraft.required_nodes || []).map((s) => String(s).trim()).filter(Boolean),
      required_models: {},
    };
    Object.entries(state.mappingsDraft.required_models || {}).forEach(([k, arr]) => {
      const cleaned = (arr || []).map((x) => String(x).trim()).filter(Boolean);
      if (cleaned.length) payload.required_models[k] = cleaned;
    });
    if (String(state.mappingsDraft.bundle_sha256 || "").trim()) {
      payload.bundle_sha256 = String(state.mappingsDraft.bundle_sha256).trim().toLowerCase();
    }
    if (String(state.mappingsDraft.requirements_sha256 || "").trim()) {
      payload.requirements_sha256 = String(state.mappingsDraft.requirements_sha256).trim().toLowerCase();
    }
    return payload;
  }

  function validateMappingsDraft() {
    const folders = state.mappingsDraft.folders || {};
    if (!folders.logs) return tr("请先配置可写的 logs 日志目录", "Configure a writable logs folder first.");
    for (const [kind, b] of Object.entries(folders)) {
      if (!FOLDER_ID_REGEX.test(String((b && b.folder_id) || "").trim())) {
        return tr(`分类「${kind}」的文件夹 ID 无效`, `Invalid folder ID for '${kind}'.`);
      }
      if (!isValidRelativePath(b && b.relative)) {
        return tr(`分类「${kind}」的子目录路径无效`, `Invalid subfolder path for '${kind}'.`);
      }
    }
    if (
      folders.bundle
      && (
        !SHA256_REGEX.test(String(state.mappingsDraft.bundle_sha256 || "").trim())
        || !SHA256_REGEX.test(String(state.mappingsDraft.requirements_sha256 || "").trim())
      )
    ) {
      return tr("配置镜像包时需填写 64 位 SHA-256 校验值", "Bundle mapping requires 64-char SHA-256 checksums.");
    }
    return null;
  }

  function syncDraftFromMappingInputs() {
    const bundleSha = $("input-bundle-sha");
    const reqSha = $("input-req-sha");
    const reqNodes = $("input-req-nodes");
    const reqModelsEl = $("input-req-models");

    if (bundleSha) state.mappingsDraft.bundle_sha256 = bundleSha.value.trim();
    if (reqSha) state.mappingsDraft.requirements_sha256 = reqSha.value.trim();
    if (reqNodes) {
      state.mappingsDraft.required_nodes = reqNodes.value
        .split(/[,，\n]/)
        .map((s) => s.trim())
        .filter(Boolean);
    }
    if (reqModelsEl) {
      const reqModels = {};
      reqModelsEl.value.split(/\r?\n/).forEach((line) => {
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
  }

  function syncMappingInputsFromDraft() {
    const bundleSha = $("input-bundle-sha");
    const reqSha = $("input-req-sha");
    const reqNodes = $("input-req-nodes");
    const reqModelsEl = $("input-req-models");

    if (bundleSha) bundleSha.value = state.mappingsDraft.bundle_sha256 || "";
    if (reqSha) reqSha.value = state.mappingsDraft.requirements_sha256 || "";
    if (reqNodes) reqNodes.value = (state.mappingsDraft.required_nodes || []).join(", ");
    if (reqModelsEl) {
      const lines = [];
      Object.keys(state.mappingsDraft.required_models || {}).sort().forEach((k) => {
        (state.mappingsDraft.required_models[k] || []).forEach((f) => lines.push(`${k}:${f}`));
      });
      reqModelsEl.value = lines.join("\n");
    }
  }

  async function saveMappings() {
    if (hasAnyActiveSession()) {
      showToast(tr("请先停止运行中的实例再修改目录", "Stop active instances before editing folders."), "warning");
      return;
    }
    syncDraftFromMappingInputs();
    const err = validateMappingsDraft();
    if (err) {
      showToast(err, "error");
      return;
    }
    const myEpoch = connectionEpoch;
    const saveBtn = $("btn-save-mappings");
    if (saveBtn) saveBtn.disabled = true;
    try {
      const saved = await apiFetch("PUT", "/v1/mappings", buildMappingsPayload());
      if (myEpoch !== connectionEpoch) return;
      stateSyncSeq += 1;
      state.snapshot.mappings = saved;
      state.mappingsDraft = cloneMappings(saved);
      state.mappingsDirty = false;
      state.preflight = null;
      syncMappingInputsFromDraft();
      renderAll();
      showToast(tr("目录配置已保存", "Folder mappings saved."), "success");
    } catch (e) {
      if (myEpoch !== connectionEpoch || (e instanceof ApiError && e.code === "aborted")) return;
      showToast(formatApiError(e), "error");
    } finally {
      if (saveBtn) saveBtn.disabled = hasAnyActiveSession();
    }
  }

  async function browseDrive(parentId = "root", pushName = null, resetStack = false, page = null) {
    if (!state.token) return;
    const myEpoch = connectionEpoch;
    const mySeq = ++driveBrowseSeq;
    const baseStack = resetStack
      ? [{ id: "root", name: tr("我的云端硬盘", "My Drive") }]
      : (state.driveStack || [{ id: "root", name: tr("我的云端硬盘", "My Drive") }]).map((c) => ({ ...c }));
    state.driveLoading = true;
    if (state.section === "mappings") renderDriveBrowser();
    try {
      state.driveError = "";
      const qs = `?parent=${encodeURIComponent(parentId)}${page ? `&page=${encodeURIComponent(page)}` : ""}`;
      const data = await apiFetch("GET", `/v1/drive/folders${qs}`);
      if (myEpoch !== connectionEpoch || mySeq !== driveBrowseSeq) return;
      if (resetStack) {
        state.driveStack = [{ id: "root", name: tr("我的云端硬盘", "My Drive") }];
      } else if (pushName) {
        const top = baseStack[baseStack.length - 1];
        state.driveStack = top && top.id === parentId
          ? baseStack
          : [...baseStack, { id: parentId, name: pushName }];
      }
      if (!page && (pushName || resetStack)) {
        state.driveSearch = "";
        const searchInp = $("input-drive-search");
        if (searchInp) searchInp.value = "";
      }
      const items = Array.isArray(data.items) ? data.items : [];
      if (page) {
        const seenIds = new Set((state.driveItems || []).map((it) => it && it.id));
        state.driveItems = [...(state.driveItems || []), ...items.filter((it) => !it || !seenIds.has(it.id))];
      } else {
        state.driveItems = items;
      }
      state.driveNextPage = data.next_page || null;
      if (state.section === "mappings") renderDriveBrowser();
      else dirtySections.add("mappings");
    } catch (err) {
      if (myEpoch !== connectionEpoch || mySeq !== driveBrowseSeq || (err instanceof ApiError && err.code === "aborted")) return;
      state.driveError = formatApiError(err);
      if (state.section === "mappings") renderDriveBrowser();
      else dirtySections.add("mappings");
    } finally {
      if (mySeq === driveBrowseSeq) {
        state.driveLoading = false;
        if (state.section === "mappings") renderDriveBrowser();
        else dirtySections.add("mappings");
      }
    }
  }

  function renderMappings() {
    const locked = hasAnyActiveSession();
    primarySetHidden("mappings-locked-banner", !locked);
    [
      "input-preset-root",
      "btn-apply-preset",
      "select-map-category",
      "input-map-folder-id",
      "input-map-relative",
      "btn-add-mapping",
      "btn-save-mappings",
      "btn-reset-mappings",
      "input-bundle-sha",
      "input-req-sha",
      "input-req-nodes",
      "input-req-models",
    ].forEach((id) => {
      const n = $(id);
      if (n) n.disabled = locked;
    });

    const folders = (state.mappingsDraft && state.mappingsDraft.folders) || {};
    const catSelect = $("select-map-category");
    if (catSelect) {
      const prevCat = catSelect.value || "loras";
      const modelCats = (state.capabilities && state.capabilities.model_categories) || [];
      const cats = Array.from(new Set([...PRIMARY_CATEGORY_ORDER, ...modelCats, ...Object.keys(folders)]));
      const sig = `${state.lang}|${cats.join(",")}`;
      if (catSelect.dataset.optionsSig !== sig) {
        clearEl(catSelect);
        cats.forEach((c) => catSelect.append(el("option", { value: c }, categoryLabel(c))));
        catSelect.dataset.optionsSig = sig;
        catSelect.value = cats.includes(prevCat) ? prevCat : (cats.includes("loras") ? "loras" : (cats[0] || ""));
      } else if (!cats.includes(catSelect.value)) {
        catSelect.value = cats.includes("loras") ? "loras" : (cats[0] || "");
      }
    }

    const keys = Object.keys(folders).sort((a, b) => {
      const ia = PRIMARY_CATEGORY_ORDER.indexOf(a);
      const ib = PRIMARY_CATEGORY_ORDER.indexOf(b);
      if (ia !== -1 && ib !== -1) return ia - ib;
      if (ia !== -1) return -1;
      if (ib !== -1) return 1;
      return a.localeCompare(b);
    });

    primarySetText("mappings-count-badge", String(keys.length));
    primarySetHidden("mappings-dirty-pill", !state.mappingsDirty);
    primarySetHidden("btn-reset-mappings", !state.mappingsDirty);

    const runPfBtn = $("btn-run-preflight");
    if (runPfBtn) runPfBtn.disabled = !state.token || state.mappingsDirty || primaryPreflightBusy;

    const listEl = $("mappings-list");
    if (listEl) {
      clearEl(listEl);
      if (!keys.length) {
        listEl.append(
          el("p", { class: "muted-text" }, tr("暂无目录映射，可套用模板或从网盘选择。", "No folders mapped. Apply a preset or pick from Drive."))
        );
      } else {
        keys.forEach((k) => {
          const b = folders[k];
          const pfOk = state.preflight && state.preflight.folders && state.preflight.folders[k];
          const pfErr = state.preflight && state.preflight.errors && state.preflight.errors[k];
          const isRw = pfOk ? Boolean(pfOk.writable) : WRITABLE_KINDS.has(k);

          const row = el("div", {
            class: `list-row${pfErr ? " list-row-error" : pfOk ? " list-row-ok" : ""}`,
            dataset: { category: k, perm: isRw ? "rw" : "ro" },
          });

          const titleLine = el("div", { class: "list-row-title mapping-title-row" }, [
            el("span", {}, categoryLabel(k)),
            el(
              "span",
              {
                class: `perm-tag ${isRw ? "perm-rw" : "perm-ro"}`,
                dataset: { perm: isRw ? "rw" : "ro" },
                title: isRw ? tr("可读写", "Read-write") : tr("只读", "Read-only"),
              },
              isRw ? "rw" : "ro"
            ),
          ]);

          const main = el("div", { class: "list-row-main" }, [
            titleLine,
            el("div", { class: "list-row-sub mono-text" }, `ID: ${b.folder_id}${b.relative ? ` / ${b.relative}` : ""}`),
          ]);

          if (pfErr) {
            main.append(
              el("div", { class: "list-row-sub text-warning status-inline" }, [
                primaryIcon("alert"),
                el("span", {}, friendlyError(null, pfErr)),
              ])
            );
          } else if (pfOk) {
            main.append(
              el("div", { class: "list-row-sub text-success status-inline" }, [
                primaryIcon("check"),
                el("span", {}, pfOk.name || k),
              ])
            );
          }

          const editBtn = el("button", { class: "btn btn-secondary btn-sm", type: "button" }, tr("编辑", "Edit"));
          editBtn.disabled = locked;
          editBtn.addEventListener("click", () => {
            const sel = $("select-map-category");
            const fidInp = $("input-map-folder-id");
            const relInp = $("input-map-relative");
            if (sel) sel.value = k;
            if (fidInp) {
              fidInp.value = b.folder_id || "";
              fidInp.focus();
            }
            if (relInp) relInp.value = b.relative || "";
            showToast(tr(`已载入「${k}」到编辑栏`, `Loaded '${k}' into editor.`), "info");
          });

          const rmBtn = el("button", { class: "btn btn-danger btn-sm", type: "button" }, tr("移除", "Remove"));
          rmBtn.disabled = locked;
          rmBtn.addEventListener("click", () => {
            delete state.mappingsDraft.folders[k];
            state.mappingsDirty = true;
            renderMappings();
          });

          const actions = el("div", { class: "list-row-actions" }, [editBtn, rmBtn]);
          row.append(main, actions);
          listEl.append(row);
        });
      }
    }

    renderDriveBrowser();
    renderPreflightReport();
  }

  function renderDriveBrowser() {
    const crumbs = $("drive-breadcrumbs");
    if (crumbs) {
      clearEl(crumbs);
      const stack = state.driveStack || [{ id: "root", name: tr("我的云端硬盘", "My Drive") }];
      stack.forEach((c, idx) => {
        if (idx > 0) crumbs.append(el("span", { class: "crumb-sep", "aria-hidden": "true" }, "/"));
        const isLast = idx === stack.length - 1;
        const btn = el(
          "button",
          { class: `crumb-btn${isLast ? " active" : ""}`, type: "button" },
          c.name
        );
        btn.addEventListener("click", () => {
          state.driveStack = stack.slice(0, idx + 1);
          state.driveSearch = "";
          const searchInp = $("input-drive-search");
          if (searchInp) searchInp.value = "";
          browseDrive(c.id, null, false);
        });
        crumbs.append(btn);
      });
    }

    const cur = state.driveStack && state.driveStack[state.driveStack.length - 1];
    primarySetHidden("drive-use-current-wrap", !cur || cur.id === "root");
    primarySetHidden("drive-error-box", !state.driveError);
    primarySetText("drive-error-box", state.driveError);

    const list = $("drive-folder-list");
    if (list) {
      clearEl(list);
      const allItems = state.driveItems || [];
      const searchInp = $("input-drive-search");
      const query = (searchInp ? searchInp.value : (state.driveSearch || "")).trim().toLowerCase();
      const filtered = query
        ? allItems.filter(
            (it) => String(it.name || "").toLowerCase().includes(query) || String(it.id || "").toLowerCase().includes(query)
          )
        : allItems;

      if (!allItems.length) {
        const hasDrive = Boolean(state.snapshot && state.snapshot.google && state.snapshot.google.drive);
        list.append(
          el(
            "p",
            { class: "muted-text" },
            hasDrive
              ? tr("此目录下没有子文件夹。", "No subfolders here.")
              : tr("请先在设置页授权 Google Drive。", "Authorize Google Drive in Settings first.")
          )
        );
      } else if (!filtered.length) {
        list.append(
          el("p", { class: "muted-text" }, tr("当前目录下没有匹配搜索词的文件夹。", "No folders match your filter in this directory."))
        );
      } else {
        filtered.forEach((it) => {
          const row = el("div", { class: "list-row drive-folder-row" });
          const iconWrap = el("span", { class: "drive-folder-icon", "aria-hidden": "true" }, [primaryIcon("folder")]);
          const main = el("div", { class: "list-row-main" }, [
            el("div", { class: "list-row-title drive-folder-name" }, [
              iconWrap,
              el("span", { class: "truncate-text" }, it.name || it.id),
            ]),
            el(
              "div",
              { class: "list-row-sub text-3", dataset: { perm: it.writable ? "rw" : "ro" } },
              it.writable ? tr("可写", "Writable") : tr("只读", "Read-only")
            ),
          ]);

          const openBtn = el("button", { class: "btn btn-ghost btn-sm", type: "button" }, tr("打开", "Open"));
          openBtn.addEventListener("click", () => browseDrive(it.id, it.name, false));

          const pickBtn = el("button", { class: "btn btn-secondary btn-sm", type: "button" }, tr("选择", "Select"));
          pickBtn.addEventListener("click", () => {
            const fidInp = $("input-map-folder-id");
            const relInp = $("input-map-relative");
            const presetInp = $("input-preset-root");
            if (fidInp) fidInp.value = it.id;
            if (relInp) relInp.value = "";
            if (presetInp && !presetInp.value.trim()) presetInp.value = it.id;
            showToast(tr(`已选中文件夹「${it.name}」`, `Selected folder '${it.name}'.`), "success");
          });

          const actions = el("div", { class: "list-row-actions" }, [openBtn, pickBtn]);
          row.append(main, actions);
          list.append(row);
        });
      }
    }

    primarySetHidden("btn-drive-more", !state.driveNextPage);
    const driveRefreshBtn = $("btn-drive-refresh");
    const driveMoreBtn = $("btn-drive-more");
    if (driveRefreshBtn) driveRefreshBtn.disabled = Boolean(state.driveLoading);
    if (driveMoreBtn) driveMoreBtn.disabled = Boolean(state.driveLoading);
  }

  function renderPreflightReport() {
    const summaryBadge = $("preflight-summary-badge");
    const body = $("preflight-report-body");
    if (!body) return;
    clearEl(body);

    if (!state.preflight) {
      if (summaryBadge) {
        summaryBadge.className = "glass-badge badge-muted";
        summaryBadge.textContent = tr("未检查", "Not Run");
      }
      body.append(
        el("p", { class: "muted-text" }, tr("点击「检查目录」验证目录与读写权限。", "Run Check Folders to verify access."))
      );
      return;
    }

    const rem = preflightRemainingSeconds();
    const folders = state.preflight.folders || {};
    const errors = state.preflight.errors || {};
    const errCount = Object.keys(errors).length;

    if (state.preflight.ok) {
      if (summaryBadge) {
        summaryBadge.className = `glass-badge ${rem > 0 ? "badge-success" : "badge-warning"}`;
        summaryBadge.textContent = rem > 0 ? tr(`通过 · ${formatDuration(rem)}`, `Passed · ${formatDuration(rem)}`) : tr("已过期", "Expired");
      }
      body.append(
        el(
          "div",
          { class: `notice-banner ${rem > 0 ? "notice-success" : "notice-warning"}` },
          rem > 0
            ? tr(`全部通过 · 剩余 ${formatDuration(rem)}`, `All passed · valid for ${formatDuration(rem)}`)
            : tr("上次检查已过期，可直接启动或重新检查。", "Previous check expired. Launch directly or check again.")
        )
      );
    } else {
      if (summaryBadge) {
        summaryBadge.className = "glass-badge badge-danger";
        summaryBadge.textContent = tr(`${errCount} 处异常`, `${errCount} Issue(s)`);
      }
      body.append(
        el("div", { class: "notice-banner notice-danger" }, tr(`发现 ${errCount} 处目录问题`, `Found ${errCount} issue(s)`))
      );
    }

    // Structured 2-column Verification Matrix
    const allKeys = Array.from(new Set([...Object.keys(folders), ...Object.keys(errors)])).sort((a, b) => {
      const errA = Boolean(errors[a]);
      const errB = Boolean(errors[b]);
      if (errA !== errB) return errA ? -1 : 1;
      return a.localeCompare(b);
    });

    if (allKeys.length > 0) {
      const matrix = el("div", { class: "preflight-matrix" });
      allKeys.forEach((k) => {
        const errMsg = errors[k];
        const info = folders[k];
        const isErr = Boolean(errMsg);
        const tile = el(
          "div",
          {
            class: `glass-subtile preflight-tile ${isErr ? "preflight-tile-error" : "preflight-tile-ok"}`,
            dataset: { status: isErr ? "error" : "ok" },
          },
          [
            el("div", { class: "row-between preflight-tile-head" }, [
              el("strong", { class: "truncate-text mono" }, k),
              el(
                "span",
                { class: `glass-badge badge-xs ${isErr ? "badge-danger" : "badge-success"}` },
                isErr ? tr("异常", "Error") : tr("通过", "Pass")
              ),
            ]),
            el(
              "div",
              { class: `list-row-sub ${isErr ? "text-warning" : "text-3"}` },
              isErr
                ? friendlyError(null, errMsg)
                : `${(info && info.name) || k} · ${info && info.writable ? tr("可写", "Writable") : tr("只读", "Read-only")}`
            ),
          ]
        );
        matrix.append(tile);
      });
      body.append(matrix);
    }
  }

  // ==================== View 4: Smart Model Downloads ====================

  function primarySyncQuickCatSelection(selectedValue) {
    const wrap = $("dl-quick-categories");
    if (!wrap) return;
    wrap.querySelectorAll("[data-category]").forEach((chip) => {
      const active = chip.dataset.category === selectedValue;
      chip.classList.toggle("active", active);
      chip.setAttribute("aria-pressed", String(active));
    });
  }

  async function submitDownload() {
    if (primarySubmittingDownload) return;
    const cur = activeSession();
    if (!cur.id || cur.phase !== "running") {
      showToast(tr("请先启动一台实例（推荐 CPU 模式）", "Start an instance first (CPU mode recommended)."), "warning");
      return;
    }
    if (Object.values(cur.tasks || {}).some((t) => t && t.state === "running")) {
      showToast(tr("当前实例正在下载中，完成后可提交下一个", "A download is already running on this instance."), "warning");
      return;
    }

    const urlInput = $("dl-url-input");
    const rawUrl = urlInput ? urlInput.value.trim() : "";
    const parsed = inspectDownloadLink(rawUrl);
    if (!parsed.valid) {
      showToast(parsed.badge || tr("请先粘贴有效的模型链接", "Please paste a valid model link."), "error");
      return;
    }

    const targetSelect = $("dl-target");
    const target = targetSelect ? targetSelect.value.trim() : "";
    if (!target) {
      showToast(tr("请选择保存分类", "Select a target category."), "error");
      return;
    }

    const fmtSelect = $("dl-format");
    const fmt = fmtSelect ? fmtSelect.value.trim() : "";
    const fnInput = $("dl-filename");
    const filename = completeModelFilename(fnInput ? fnInput.value : "", fmt);
    if (filename && !FILENAME_REGEX.test(filename)) {
      showToast(tr("自定义文件名格式不正确", "Invalid custom filename."), "error");
      return;
    }

    const shaInput = $("dl-sha256");
    const sha256 = shaInput ? shaInput.value.trim() : "";
    if (sha256 && !SHA256_REGEX.test(sha256)) {
      showToast(tr("SHA-256 须为 64 位十六进制字符", "SHA-256 must be 64 hex characters."), "error");
      return;
    }

    const fileIdInput = $("dl-file-id");
    const fileIdRaw = fileIdInput ? fileIdInput.value.trim() : "";
    const payload = { source: "auto", target, url: rawUrl };
    if (filename) payload.filename = filename;
    if (fmt) payload.file_format = fmt;
    if (sha256) payload.sha256 = sha256.toLowerCase();
    if (fileIdRaw) {
      const fid = Number.parseInt(fileIdRaw, 10);
      if (!Number.isInteger(fid) || fid <= 0) {
        showToast(tr("Civitai 文件 ID 须为正整数", "Civitai File ID must be a positive integer."), "error");
        return;
      }
      payload.file_id = fid;
    }

    primarySubmittingDownload = true;
    const myEpoch = connectionEpoch;
    updateDownloadLinkPreview();
    try {
      await apiFetch("POST", `/v1/sessions/${encodeURIComponent(cur.id)}/downloads`, payload);
      if (myEpoch !== connectionEpoch) return;
      if (urlInput) urlInput.value = "";
      if (fnInput) fnInput.value = "";
      if (fileIdInput) fileIdInput.value = "";
      if (shaInput) shaInput.value = "";
      showToast(tr("下载已开始，正在写入网盘…", "Download started. Writing to Drive..."), "success");
      await refreshState(true);
      if (myEpoch !== connectionEpoch) return;
      scheduleNextPoll();
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
      await refreshState(true);
    } finally {
      primarySubmittingDownload = false;
      updateDownloadLinkPreview();
    }
  }

  function updateDownloadLinkPreview() {
    const urlInput = $("dl-url-input");
    const raw = urlInput ? urlInput.value : "";
    primarySetHidden("btn-dl-clear-url", !raw.trim());

    const parsed = inspectDownloadLink(raw);
    const badge = $("dl-detected-badge");
    if (badge) {
      if (parsed.badge) {
        badge.textContent = parsed.badge;
        badge.className = `notice-banner ${parsed.valid ? "notice-success" : "notice-warning"}`;
        badge.dataset.source = (parsed.source === "civitai" || parsed.source === "huggingface" || parsed.source === "direct")
          ? parsed.source
          : "";
      } else {
        badge.textContent = "";
        badge.className = "notice-banner hidden";
        badge.dataset.source = "";
      }
    }

    const secrets = (state.snapshot && state.snapshot.secrets_configured) || {};
    const needKey = Boolean(parsed.needsCivitaiKey && !secrets.civitai_key);
    primarySetHidden("dl-quick-civitai-wrap", !needKey);

    const cur = activeSession();
    const isRunning = cur.phase === "running";
    const hasRunning = Object.values(cur.tasks || {}).some((t) => t && t.state === "running");
    const btn = $("btn-submit-download");
    if (btn) {
      btn.disabled = primarySubmittingDownload || !isRunning || hasRunning || !parsed.valid;
      btn.textContent = primarySubmittingDownload
        ? tr("正在提交下载…", "Submitting...")
        : hasRunning
          ? tr("当前实例正在下载中…", "Download in progress...")
          : isRunning
            ? tr(`下载到网盘 · ${cur.gpu || "实例"}`, `Download to Drive · ${cur.gpu || "Instance"}`)
            : tr("请先启动一台实例", "Start an instance first");
    }
  }

  function renderDownloads() {
    const cur = activeSession();
    const running = cur.phase === "running";
    primarySetHidden("downloads-not-running-banner", running);
    primarySetText("dl-active-instance", displayGpuLabel(cur));

    const targetSelect = $("dl-target");
    const targets = writableModelTargets();
    let selectedTarget = "";
    if (targetSelect) {
      const prevTarget = targetSelect.value || "loras";
      const sig = `${state.lang}|${targets.join(",")}`;
      if (targetSelect.dataset.optionsSig !== sig) {
        clearEl(targetSelect);
        targets.forEach((c) => targetSelect.append(el("option", { value: c }, categoryLabel(c))));
        targetSelect.dataset.optionsSig = sig;
        selectedTarget = targets.includes(prevTarget)
          ? prevTarget
          : (targets.includes("loras") ? "loras" : (targets[0] || ""));
        targetSelect.value = selectedTarget;
      } else {
        selectedTarget = targets.includes(targetSelect.value)
          ? targetSelect.value
          : (targets.includes("loras") ? "loras" : (targets[0] || ""));
        if (targetSelect.value !== selectedTarget) {
          targetSelect.value = selectedTarget;
        }
      }
    }

    // Quick-Select Writable Category Chips synced 2-way with #dl-target
    const quickWrap = $("dl-quick-categories");
    if (quickWrap) {
      const preferred = Array.isArray(QUICK_MODEL_CATEGORIES) && QUICK_MODEL_CATEGORIES.length
        ? QUICK_MODEL_CATEGORIES
        : ["checkpoints", "diffusion_models", "loras", "vae", "text_encoders", "controlnet", "upscale_models"];
      const quickList = preferred.filter((c) => targets.includes(c));
      const finalQuick = quickList.length ? quickList : targets.slice(0, 6);
      const chipsSig = `${state.lang}|${finalQuick.join(",")}`;
      if (quickWrap.dataset.chipsSig !== chipsSig) {
        clearEl(quickWrap);
        finalQuick.forEach((cat) => {
          const isActive = cat === selectedTarget;
          const shortName = cat.replace(/_/g, " ");
          const chip = el(
            "button",
            {
              class: `chip-btn quick-cat-chip${isActive ? " active" : ""}`,
              type: "button",
              "aria-pressed": String(isActive),
              dataset: { category: cat },
            },
            shortName
          );
          chip.title = categoryLabel(cat);
          chip.addEventListener("click", () => {
            if (targetSelect) targetSelect.value = cat;
            primarySyncQuickCatSelection(cat);
          });
          quickWrap.append(chip);
        });
        quickWrap.dataset.chipsSig = chipsSig;
      } else {
        primarySyncQuickCatSelection(selectedTarget);
      }
    }

    const sec = (state.snapshot && state.snapshot.secrets_configured) || {};
    const civ = $("dl-civitai-badge");
    if (civ) {
      civ.className = `glass-badge ${sec.civitai_key ? "badge-success" : "badge-muted"}`;
      civ.textContent = sec.civitai_key ? tr("Civitai：已保存", "Civitai: Ready") : tr("Civitai：未配置", "Civitai: Not set");
    }
    const hf = $("dl-hf-badge");
    if (hf) {
      hf.className = `glass-badge ${sec.huggingface_token ? "badge-success" : "badge-muted"}`;
      hf.textContent = sec.huggingface_token ? tr("Hugging Face：已保存", "Hugging Face: Ready") : tr("Hugging Face：未配置", "Hugging Face: Not set");
    }

    updateDownloadLinkPreview();

    const tasks = Object.values(cur.tasks || {}).reverse();
    primarySetText("dl-tasks-count", String(tasks.length));
    const list = $("dl-tasks-list");
    if (!list) return;
    clearEl(list);

    if (!tasks.length) {
      list.append(el("p", { class: "muted-text" }, tr("当前实例暂无下载任务。", "No downloads on this instance yet.")));
      return;
    }

    tasks.forEach((t) => {
      const taskState = t.state || "running";
      const badgeCls = taskState === "succeeded" ? "badge-success" : taskState === "failed" ? "badge-danger" : "badge-info";
      const badgeTxt = taskState === "succeeded"
        ? tr("已完成", "Completed")
        : taskState === "failed"
          ? tr("未完成", "Failed")
          : tr("下载中", "Downloading");

      const card = el("div", { class: "glass-subtile dl-task-card", dataset: { state: taskState } });
      const top = el("div", { class: "row-between" }, [
        el("strong", { class: "truncate-text" }, t.filename || `#${String(t.id || "").slice(0, 10)}`),
        el("span", { class: `glass-badge ${badgeCls}` }, badgeTxt),
      ]);
      card.append(top);

      const total = Number(t.total_bytes || 0);
      const done = Number(t.bytes || 0);
      const pct = total > 0 ? Math.min(100, Math.round((done / total) * 100)) : 0;
      const bytesTxt = total > 0 ? `${formatBytes(done)} / ${formatBytes(total)}` : formatBytes(done);

      const metaRow = el("div", { class: "row-between list-row-sub" }, [
        el("span", {}, t.target ? `${t.target} · ${bytesTxt}` : bytesTxt),
        total > 0 ? el("span", { class: "mono-text num" }, `${pct}%`) : null,
      ]);
      card.append(metaRow);

      if (taskState === "running") {
        const barAttrs = total > 0
          ? { class: "glass-progress mt-8", max: "100", value: String(pct) }
          : { class: "glass-progress mt-8", max: "100" };
        card.append(el("progress", barAttrs));
      }

      if (t.sha256) {
        const shaStr = String(t.sha256);
        const shaBadge = el(
          "button",
          {
            class: "dl-sha-badge mono-text text-3",
            type: "button",
            title: shaStr,
            dataset: { verified: "true" },
          },
          `SHA-256 ${shaStr.slice(0, 16)}…`
        );
        shaBadge.addEventListener("click", () => {
          primaryCopyText(shaStr, tr("已复制 SHA-256 校验码", "SHA-256 checksum copied."));
        });
        card.append(shaBadge);
      }

      if (t.error) {
        card.append(
          el("div", { class: "list-row-sub text-warning status-inline" }, [
            primaryIcon("alert"),
            el("span", {}, friendlyError(null, t.error)),
          ])
        );
      }
      list.append(card);
    });
  }

  // ==================== Primary Event Bindings (Views 1–4) ====================

  function bindPrimaryEvents() {
    // View 1: Dashboard
    primaryOn("btn-refresh-hero", "click", () => refreshState(false));
    primaryOn("btn-open-workbench-hero", "click", () => switchSection("workbench"));
    primaryOn("btn-go-downloads-hero", "click", () => switchSection("downloads"));
    primaryOn("btn-hot-restart-hero", "click", () => {
      if (typeof hotRestartComfy === "function") hotRestartComfy();
    });
    primaryOn("btn-stop-session", "click", () => openStopModal());
    primaryOn("running-idle-slider", "input", (e) => {
      primarySetText("running-idle-val", e.target.value);
    });
    primaryOn("btn-apply-running-idle", "click", applyRunningIdle);

    primaryOn("chk-high-memory", "change", (e) => {
      state.highMemory = Boolean(e.target.checked);
    });
    primaryOn("slider-idle", "input", (e) => {
      state.idleMinutes = clampInt(e.target.value, 5, 120, 30);
      primarySetText("label-idle-val", `${state.idleMinutes} ${tr("分钟", "min")}`);
    });
    primaryOn("slider-max-runtime", "input", (e) => {
      state.maxRuntimeMinutes = clampInt(e.target.value, 20, 720, 240);
      primarySetText("label-max-runtime-val", `${state.maxRuntimeMinutes} ${tr("分钟", "min")}`);
    });
    primaryOn("btn-dashboard-preflight", "click", runPreflight);
    primaryOn("btn-start-session", "click", startSession);
    primaryOn("btn-refresh-usage", "click", refreshUsage);

    // Stop Confirmation Modal
    primaryOn("stop-modal-cancel", "click", closeStopModal);
    primaryOn("stop-modal-confirm", "click", () => {
      primarySetHidden("stop-modal", true);
      stopSession();
    });
    primaryOn("stop-modal", "click", (e) => {
      if (e.target === $("stop-modal")) closeStopModal();
    });

    // View 2: ComfyUI Canvas (Workbench)
    primaryOn("btn-wb-refresh-state", "click", () => refreshState(false));
    primaryOn("btn-wb-toggle-url", "click", () => {
      state.wbMaskUrl = !state.wbMaskUrl;
      renderWorkbench();
    });
    primaryOn("btn-wb-toggle-pass", "click", () => {
      state.wbMaskPass = !state.wbMaskPass;
      renderWorkbench();
    });
    primaryOn("btn-wb-toggle-creds", "click", () => {
      state.wbCredsOpen = !state.wbCredsOpen;
      renderWorkbench();
    });

    const copyWorkbenchPass = () => {
      if (!state.workbench) return;
      const user = state.workbench.username || "xicolab";
      primaryCopyText(
        state.workbench.password || "",
        tr(`已复制密码（账号：${user}）`, `Password copied (user: ${user})`),
        tr("请展开凭据并点击「显示密码」手动复制", "Open Credentials and click Show to copy password manually.")
      );
    };
    primaryOn("btn-wb-copy-pass", "click", copyWorkbenchPass);
    primaryOn("btn-wb-fs-copy-pass", "click", copyWorkbenchPass);

    primaryOn("btn-wb-copy-user", "click", () => {
      if (!state.workbench) return;
      primaryCopyText(
        state.workbench.username || "xicolab",
        tr("已复制账号", "Username copied.")
      );
    });
    primaryOn("btn-wb-copy-url", "click", () => {
      if (!state.workbench || !state.workbench.url) return;
      primaryCopyText(
        state.workbench.url,
        tr("已复制隧道地址", "Tunnel URL copied.")
      );
    });

    const triggerWbHotRestart = () => {
      if (typeof hotRestartComfy === "function") hotRestartComfy();
    };
    primaryOn("btn-wb-hot-restart", "click", triggerWbHotRestart);
    primaryOn("btn-wb-fs-restart", "click", triggerWbHotRestart);

    primaryOn("btn-wb-reload-frame", "click", () => {
      const f = $("wb-canvas-frame");
      if (state.workbench && state.workbench.url && f) {
        const targetUrl = state.workbench.url;
        f.removeAttribute("src");
        requestAnimationFrame(() => {
          if (state.workbench && state.workbench.url === targetUrl && f) {
            f.src = targetUrl;
          }
        });
      } else {
        loadWorkbench();
      }
    });
    primaryOn("btn-wb-fullscreen", "click", enterCanvasFullscreen);
    primaryOn("btn-wb-exit-fullscreen", "click", exitCanvasFullscreen);
    primaryOn("btn-wb-open-tab", "click", () => {
      if (state.workbench && state.workbench.url) {
        window.open(state.workbench.url, "_blank", "noopener,noreferrer");
      }
    });
    primaryOn("btn-wb-stop", "click", () => openStopModal());

    document.addEventListener("fullscreenchange", () => {
      if (!document.fullscreenElement && state.wbFullscreen) {
        exitCanvasFullscreen();
      }
    });

    // View 3: Drive Folders & Mappings
    primaryOn("btn-apply-preset", "click", () => {
      const rootInp = $("input-preset-root");
      const rootId = rootInp ? rootInp.value.trim() : "";
      if (!FOLDER_ID_REGEX.test(rootId)) {
        showToast(tr("请先选择或填写有效的根目录 ID", "Enter or pick a valid root folder ID."), "error");
        return;
      }
      state.mappingsDraft = standardPreset(rootId);
      state.mappingsDirty = true;
      syncMappingInputsFromDraft();
      renderMappings();
      showToast(tr("已套用目录模板，请点击「保存目录配置」", "Preset applied. Click Save Mappings to confirm."), "info");
    });

    primaryOn("btn-add-mapping", "click", () => {
      const catSel = $("select-map-category");
      const fidInp = $("input-map-folder-id");
      const relInp = $("input-map-relative");
      const cat = catSel ? catSel.value : "";
      const fid = fidInp ? fidInp.value.trim() : "";
      const rel = relInp ? relInp.value.trim() : "";
      if (!cat || !FOLDER_ID_REGEX.test(fid)) {
        showToast(tr("请选择分类并填写有效的文件夹 ID", "Select a category and valid folder ID."), "error");
        return;
      }
      if (!isValidRelativePath(rel)) {
        showToast(tr("子目录路径无效", "Invalid subfolder path."), "error");
        return;
      }
      state.mappingsDraft.folders[cat] = { folder_id: fid, relative: rel };
      state.mappingsDirty = true;
      renderMappings();
      showToast(tr(`已更新「${cat}」目录映射，记得保存`, `Updated '${cat}' mapping. Remember to save.`), "info");
    });

    ["input-bundle-sha", "input-req-sha", "input-req-nodes", "input-req-models"].forEach((id) => {
      primaryOn(id, "input", () => {
        state.mappingsDirty = true;
        syncDraftFromMappingInputs();
        primarySetHidden("mappings-dirty-pill", false);
        primarySetHidden("btn-reset-mappings", false);
        const pfBtn = $("btn-run-preflight");
        if (pfBtn) pfBtn.disabled = true;
      });
    });

    primaryOn("btn-reset-mappings", "click", () => {
      state.mappingsDraft = cloneMappings(state.snapshot && state.snapshot.mappings);
      state.mappingsDirty = false;
      syncMappingInputsFromDraft();
      renderMappings();
      showToast(tr("已还原为已保存的目录配置", "Reverted to saved mappings."), "info");
    });

    primaryOn("btn-save-mappings", "click", saveMappings);
    primaryOn("btn-run-preflight", "click", runPreflight);

    primaryOn("btn-drive-refresh", "click", () => {
      const stack = state.driveStack || [];
      const cur = stack[stack.length - 1] || { id: "root" };
      browseDrive(cur.id, null, cur.id === "root");
    });

    primaryOn("input-drive-search", "input", (e) => {
      state.driveSearch = e.target.value || "";
      renderDriveBrowser();
    });

    primaryOn("btn-drive-use-current", "click", () => {
      const stack = state.driveStack || [];
      const cur = stack[stack.length - 1];
      if (!cur || cur.id === "root") return;
      const fidInp = $("input-map-folder-id");
      const relInp = $("input-map-relative");
      const presetInp = $("input-preset-root");
      if (fidInp) fidInp.value = cur.id;
      if (relInp) relInp.value = "";
      if (presetInp && !presetInp.value.trim()) presetInp.value = cur.id;
      showToast(tr(`已选中当前目录「${cur.name}」`, `Selected current folder '${cur.name}'.`), "success");
    });

    primaryOn("btn-drive-more", "click", () => {
      const stack = state.driveStack || [];
      const cur = stack[stack.length - 1] || { id: "root" };
      if (state.driveNextPage) browseDrive(cur.id, null, false, state.driveNextPage);
    });

    // View 4: Smart Model Downloads
    primaryOn("btn-dl-launch-cpu", "click", () => {
      state.selectedGpu = "CPU";
      switchSection("dashboard");
      renderDashboard();
      const launchCard = $("launch-card");
      if (launchCard) launchCard.scrollIntoView({ behavior: "smooth", block: "start" });
      showToast(tr("已选择 CPU 下载模式，点击启动即可", "CPU Download Mode selected. Click Launch to start."), "info");
    });

    primaryOn("dl-url-input", "input", updateDownloadLinkPreview);
    primaryOn("dl-url-input", "keydown", (e) => {
      if (e.key === "Enter") {
        const btn = $("btn-submit-download");
        if (btn && !btn.disabled) {
          e.preventDefault();
          submitDownload();
        }
      }
    });

    primaryOn("btn-dl-clear-url", "click", () => {
      const inp = $("dl-url-input");
      if (inp) {
        inp.value = "";
        inp.focus();
      }
      updateDownloadLinkPreview();
    });

    primaryOn("dl-target", "change", (e) => {
      primarySyncQuickCatSelection(e.target.value);
    });

    const saveQuickCivitai = async () => {
      const inp = $("dl-quick-civitai-input");
      if (!inp) return;
      const val = inp.value.trim();
      inp.value = "";
      if (val && typeof saveSecrets === "function") {
        await saveSecrets({ civitai_key: val });
      }
    };
    primaryOn("btn-dl-quick-civitai-save", "click", saveQuickCivitai);
    primaryOn("dl-quick-civitai-input", "keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        saveQuickCivitai();
      }
    });

    primaryOn("btn-submit-download", "click", submitDownload);
  }

// ==================== Module 3: Advanced Views (5–8), Command Palette & Bootstrap ====================

  const SAMPLE_PLUGIN_URL = "https://github.com/longdaydream40/XI-colab/tree/main/docs/protocol/examples/sample-plugin";
  const STUDIO_NODE_NAME_RE = typeof NODE_NAME_REGEX !== "undefined"
    ? NODE_NAME_REGEX
    : /^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$/;
  const STUDIO_SYNC_CHUNK_MAX_BYTES = 1500000;
  const STUDIO_SYNC_SINGLE_MAX_BYTES = 512 * 1024;
  const STUDIO_PIP_TIMEOUT_MS = 330000;
  const STUDIO_RESTART_TIMEOUT_MS = 130000;
  const STUDIO_CORE_PIP_BLOCKED = new Set(["torch", "torchvision", "torchaudio", "triton", "xformers"]);
  const STUDIO_PIP_BAD_TOKENS = ["--", " -", ";", "&", "|", "`", "$", "\n", "\r", "\\", "://", "@"];
  const PLUGIN_ACTIVE_JOB_STATES = new Set(["queued", "syncing_assets", "launching_cpu", "downloading", "releasing_cpu"]);
  const STUDIO_PROMPT_TEMPLATE = JSON.stringify({
    prompt: {
      "1": {
        class_type: "CheckpointLoaderSimple",
        inputs: { ckpt_name: "model.safetensors" },
      },
    },
  }, null, 2);
  const VIEW_ORDER = ["dashboard", "workbench", "mappings", "downloads", "plugins", "studio", "logs", "settings"];

  const _utf8Encoder = typeof TextEncoder !== "undefined" ? new TextEncoder() : null;

  function utf8ByteLength(value) {
    const str = String(value || "");
    if (_utf8Encoder) return _utf8Encoder.encode(str).length;
    return unescape(encodeURIComponent(str)).length;
  }

  function onId(id, event, handler) {
    const node = $(id);
    if (node) node.addEventListener(event, handler);
  }

  function iconEl(name, cls = "") {
    if (typeof svgIcon === "function") return svgIcon(name, cls);
    return el("span", { class: "icon-fallback", "aria-hidden": "true" }, "•");
  }

  function isSoftEventNotice(text) {
    if (typeof isSoftTunnelWait === "function") return isSoftTunnelWait(text);
    const lower = String(text || "").toLowerCase();
    return lower.includes("public comfyui tunnel")
      || lower.includes("checking_authenticated_tunnel")
      || lower.includes("waiting_public_tunnel")
      || lower.includes("retrying_allocation");
  }

  function getRunningGpuSession() {
    if (typeof activeGpuSession === "function") return activeGpuSession();
    const cur = activeSession();
    if (cur && cur.id && cur.phase === "running" && !isCpuMode(cur)) return cur;
    const list = (state.snapshot && state.snapshot.sessions) || [];
    return list.find((s) => s && s.id && s.phase === "running" && !isCpuMode(s)) || null;
  }

  function setButtonLabel(btn, text) {
    if (!btn) return;
    const span = btn.querySelector("span");
    if (span) span.textContent = text;
    else btn.textContent = text;
  }

  function ensureAdvancedState() {
    if (!(state.pluginSelectedModels instanceof Set)) {
      state.pluginSelectedModels = new Set(Array.isArray(state.pluginSelectedModels) ? state.pluginSelectedModels : []);
    }
    if (!Array.isArray(state.archiveReceipts)) state.archiveReceipts = [];

    if (!state.studio || typeof state.studio !== "object") state.studio = {};
    const studioDefaults = {
      logSource: "comfyui",
      logTail: 200,
      logFilter: "",
      logAutoPoll: false,
      logPollActive: false,
      logPollTimer: null,
      logText: "",
      logLines: 0,
      logTruncated: false,
      logLoading: false,
      logError: "",
      logSessionId: null,
      syncMode: "node",
      syncNodeName: "",
      syncQueue: [],
      syncing: false,
      syncResult: "",
      syncResultTone: "info",
      restarting: false,
      lastRestartMs: null,
      restartResult: "",
      restartResultTone: "info",
      pipRunning: false,
      pipResult: "",
      pipResultTone: "info",
      proxyRunning: false,
      proxyStatus: null,
      proxyLatencyMs: null,
      proxyOutput: "",
      proxyError: "",
    };
    Object.keys(studioDefaults).forEach((key) => {
      if (state.studio[key] === undefined) state.studio[key] = studioDefaults[key];
    });
    if (!Array.isArray(state.studio.syncQueue)) state.studio.syncQueue = [];

    if (state.cmdActiveIdx === undefined) state.cmdActiveIdx = 0;
    if (!Array.isArray(state.cmdItems)) state.cmdItems = [];
  }

  async function copyTextSafe(text, okMsg, failMsg) {
    if (!text) return false;
    try {
      await navigator.clipboard.writeText(text);
      if (okMsg) showToast(okMsg, "success");
      return true;
    } catch {
      if (failMsg) showToast(failMsg, "warning");
      return false;
    }
  }

  function reloadWorkbenchCanvasIfLoaded() {
    const frame = $("wb-canvas-frame");
    if (frame && state.workbench && state.workbench.url && state.wbLoadedUrl) {
      const targetUrl = state.workbench.url;
      frame.removeAttribute("src");
      requestAnimationFrame(() => {
        if (state.workbench && state.workbench.url === targetUrl && frame) {
          frame.src = targetUrl;
        }
      });
    }
  }

  function setStatusBanner(id, message, tone = "info") {
    const box = $(id);
    if (!box) return;
    const text = String(message || "").trim();
    box.classList.toggle("hidden", !text);
    if (!text) {
      box.textContent = "";
      return;
    }
    const safeTone = tone === "error" ? "danger" : tone;
    box.className = `notice-banner notice-${safeTone}`;
    box.textContent = text;
  }

  function syncLogScrollBottomPill() {
    const pre = $("studio-log-pre");
    const btn = $("btn-studio-log-bottom");
    if (!pre || !btn) return;
    const hasOverflow = pre.scrollHeight - pre.clientHeight > 40;
    const awayFromBottom = pre.scrollHeight - pre.scrollTop - pre.clientHeight > 40;
    btn.classList.toggle("hidden", !(hasOverflow && awayFromBottom));
  }

  ensureAdvancedState();

  // ==================== View 5: Plugin Center ====================

  async function inspectPluginRepo() {
    ensureAdvancedState();
    const urlInput = $("plugin-url-input");
    const url = urlInput ? urlInput.value.trim() : "";
    if (!url) {
      showToast(tr("请输入仓库地址或清单链接", "Enter a repository or manifest URL."), "warning");
      if (urlInput) urlInput.focus();
      return;
    }
    const myEpoch = connectionEpoch;
    state.pluginInspecting = true;
    state.pluginInspectError = "";
    invalidateSections(["plugins"]);
    try {
      const preview = await apiFetch("POST", "/v1/plugins/inspect", { url });
      if (myEpoch !== connectionEpoch) return;
      state.pluginPreview = preview;
      state.pluginSelectedModels = new Set(
        (preview.models || []).filter((m) => m.required !== false).map((m) => m.id)
      );
      if (preview.shared_root_id && $("plugin-root-id-input")) {
        $("plugin-root-id-input").value = preview.shared_root_id;
      }
      const pName = (preview.manifest && preview.manifest.name) || (preview.manifest && preview.manifest.id) || "";
      showToast(tr(`已解析插件：${pName}`, `Inspected: ${pName}`), "success");
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      state.pluginPreview = null;
      state.pluginInspectError = formatApiError(err);
      showToast(state.pluginInspectError, "error");
    } finally {
      state.pluginInspecting = false;
      invalidateSections(["plugins"]);
    }
  }

  async function installPreviewedPlugin(andDeploy) {
    ensureAdvancedState();
    if (!state.pluginPreview) return;
    const autoFolders = Boolean($("chk-plugin-auto-folders") && $("chk-plugin-auto-folders").checked);
    const autoCpu = Boolean($("chk-plugin-auto-cpu") && $("chk-plugin-auto-cpu").checked);
    const rootInput = $("plugin-root-id-input");
    const rootId = rootInput ? rootInput.value.trim() : "";
    if (rootId && !FOLDER_ID_REGEX.test(rootId)) {
      showToast(tr("网盘根目录 ID 格式不正确", "Invalid Drive root folder ID."), "error");
      if (rootInput) rootInput.focus();
      return;
    }

    const myEpoch = connectionEpoch;
    const btnDeploy = $("btn-plugin-install-deploy");
    const btnOnly = $("btn-plugin-install-only");
    if (btnDeploy) btnDeploy.disabled = true;
    if (btnOnly) btnOnly.disabled = true;

    try {
      const installPayload = {
        url: state.pluginPreview.source_url,
        enabled: true,
        auto_create_folders: autoFolders,
        sync_workflows: true,
      };
      if (rootId) installPayload.root_folder_id = rootId;
      const res = await apiFetch("POST", "/v1/plugins/install", installPayload);
      if (myEpoch !== connectionEpoch) return;
      const pid = res.plugin.id;
      showToast(tr(`已导入插件「${res.plugin.name}」`, `Installed '${res.plugin.name}'.`), "success");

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
        if (myEpoch !== connectionEpoch) return;
        showToast(tr("已启动一键下载部署任务", "One-click deploy started."), "info");
      }

      state.pluginPreview = null;
      state.pluginSelectedModels.clear();
      const urlInput = $("plugin-url-input");
      if (urlInput) urlInput.value = "";
      await refreshState(true);
      if (myEpoch !== connectionEpoch) return;
      scheduleNextPoll();
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
    } finally {
      if (btnDeploy) btnDeploy.disabled = false;
      if (btnOnly) btnOnly.disabled = false;
      invalidateSections(["plugins"]);
    }
  }

  async function togglePluginEnabled(pluginId, enabled) {
    const myEpoch = connectionEpoch;
    try {
      await apiFetch("PUT", `/v1/plugins/${encodeURIComponent(pluginId)}`, { enabled: Boolean(enabled) });
      if (myEpoch !== connectionEpoch) return;
      await refreshState(true);
      if (myEpoch !== connectionEpoch) return;
      showToast(enabled ? tr("已启用插件", "Plugin enabled.") : tr("已停用插件", "Plugin disabled."), "success");
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
      invalidateSections(["plugins"]);
    }
  }

  async function updateInstalledPlugin(pluginId) {
    const myEpoch = connectionEpoch;
    try {
      const res = await apiFetch("POST", `/v1/plugins/${encodeURIComponent(pluginId)}/update`);
      if (myEpoch !== connectionEpoch) return;
      await refreshState(true);
      if (myEpoch !== connectionEpoch) return;
      const ver = (res.plugin && res.plugin.version) || "";
      showToast(tr(`已同步最新配置 (v${ver})`, `Updated to v${ver}.`), "success");
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
    }
  }

  async function deployInstalledPlugin(plugin) {
    if (!plugin || !plugin.id) return;
    const myEpoch = connectionEpoch;
    try {
      const allIds = (plugin.models || []).map((m) => m.id);
      await apiFetch("POST", `/v1/plugins/${encodeURIComponent(plugin.id)}/deploy`, {
        model_ids: allIds,
        sync_workflows: true,
        auto_create_folders: true,
        auto_launch_cpu: true,
        auto_release_cpu: true,
      });
      if (myEpoch !== connectionEpoch) return;
      await refreshState(true);
      if (myEpoch !== connectionEpoch) return;
      scheduleNextPoll();
      showToast(tr(`已开始补齐「${plugin.name}」的缺失模型与工作流`, `Deploying '${plugin.name}'...`), "info");
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
    }
  }

  function openUninstallModal(plugin) {
    ensureAdvancedState();
    if (!plugin || !plugin.id) return;
    state.uninstallTargetPlugin = plugin;
    const titleEl = $("plugin-uninstall-title");
    const bodyEl = $("plugin-uninstall-body");
    const chkEl = $("chk-uninstall-delete-wf");
    const modal = $("plugin-uninstall-modal");
    if (titleEl) {
      titleEl.textContent = tr(`卸载插件「${plugin.name || plugin.id}」？`, `Uninstall '${plugin.name || plugin.id}'?`);
    }
    if (bodyEl) {
      bodyEl.textContent = tr(
        `将移除插件「${plugin.name || plugin.id}」(v${plugin.version || "1.0.0"}) 及其节点配置缓存，网盘中的模型文件会保留。`,
        `Removes '${plugin.name || plugin.id}' (v${plugin.version || "1.0.0"}) and its cached node configs. Model files on Drive are kept.`
      );
    }
    if (chkEl) chkEl.checked = false;
    if (modal) modal.classList.remove("hidden");
  }

  function closeUninstallModal() {
    ensureAdvancedState();
    state.uninstallTargetPlugin = null;
    const modal = $("plugin-uninstall-modal");
    if (modal) modal.classList.add("hidden");
  }

  async function confirmUninstallPlugin() {
    ensureAdvancedState();
    const target = state.uninstallTargetPlugin;
    if (!target || !target.id) {
      closeUninstallModal();
      return;
    }
    const myEpoch = connectionEpoch;
    const deleteWf = Boolean($("chk-uninstall-delete-wf") && $("chk-uninstall-delete-wf").checked);
    const confirmBtn = $("plugin-uninstall-confirm");
    if (confirmBtn) confirmBtn.disabled = true;
    try {
      await apiFetch(
        "DELETE",
        `/v1/plugins/${encodeURIComponent(target.id)}?delete_workflows=${deleteWf ? "true" : "false"}`
      );
      if (myEpoch !== connectionEpoch) return;
      closeUninstallModal();
      await refreshState(true);
      if (myEpoch !== connectionEpoch) return;
      showToast(
        deleteWf
          ? tr("已卸载插件并清理同步的工作流（网盘模型已保留）", "Plugin uninstalled and synced workflows removed (Drive models kept).")
          : tr("已卸载插件（网盘模型与工作流已保留）", "Plugin uninstalled (Drive models and workflows kept)."),
        "success"
      );
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
    } finally {
      if (confirmBtn) confirmBtn.disabled = false;
    }
  }

  async function cancelActivePluginJob() {
    const job = state.snapshot && state.snapshot.plugin_deploy;
    if (!job || !job.id) return;
    const myEpoch = connectionEpoch;
    try {
      await apiFetch("POST", `/v1/plugins/jobs/${encodeURIComponent(job.id)}/cancel`);
      if (myEpoch !== connectionEpoch) return;
      await refreshState(true);
      if (myEpoch !== connectionEpoch) return;
      showToast(tr("已请求取消部署任务", "Cancellation requested."), "warning");
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
    }
  }

  function computePluginDeployProgress(job) {
    const items = Array.isArray(job.items) ? job.items : [];
    const total = Math.max(items.length, Number(job.total_models || 0));
    const st = String(job.state || "queued");

    let stepStates = { folders: "pending", workflows: "pending", cpu: "pending", models: "pending" };
    let pct = 0;

    if (st === "queued") {
      stepStates = { folders: "active", workflows: "pending", cpu: "pending", models: "pending" };
      pct = 5;
    } else if (st === "syncing_assets") {
      stepStates = { folders: "done", workflows: "active", cpu: "pending", models: "pending" };
      pct = 20;
    } else if (st === "launching_cpu") {
      stepStates = { folders: "done", workflows: "done", cpu: "active", models: "pending" };
      pct = 38;
    } else if (st === "downloading") {
      stepStates = { folders: "done", workflows: "done", cpu: "done", models: "active" };
      if (total > 0) {
        let units = 0;
        items.forEach((it) => {
          if (it.state === "succeeded" || it.state === "skipped_exists" || it.state === "failed") {
            units += 1;
          } else if (it.state === "downloading" && it.total_bytes > 0) {
            units += Math.min(0.98, Math.max(0, Number(it.bytes || 0) / Number(it.total_bytes)));
          }
        });
        if (!items.length) {
          units = Number(job.completed_models || 0) + Number(job.skipped_models || 0);
        }
        pct = Math.round(42 + (units / total) * 52);
      } else {
        pct = 75;
      }
    } else if (st === "releasing_cpu") {
      stepStates = { folders: "done", workflows: "done", cpu: "done", models: "done" };
      pct = 96;
    } else if (st === "succeeded") {
      stepStates = { folders: "done", workflows: "done", cpu: "done", models: "done" };
      pct = 100;
    } else if (st === "failed" || st === "cancelled") {
      const anyItemTouched = items.some((it) => it.state && it.state !== "pending");
      const hasWorkflows = Number(job.workflows_synced || 0) > 0;
      const errLower = String(job.error || "").toLowerCase();
      if (anyItemTouched || errLower.includes("download") || errLower.includes("model")) {
        stepStates = { folders: "done", workflows: "done", cpu: "done", models: "error" };
        pct = 70;
      } else if (errLower.includes("cpu") || errLower.includes("session") || errLower.includes("runtime") || hasWorkflows) {
        stepStates = { folders: "done", workflows: "done", cpu: "error", models: "pending" };
        pct = 40;
      } else if (errLower.includes("workflow")) {
        stepStates = { folders: "done", workflows: "error", cpu: "pending", models: "pending" };
        pct = 22;
      } else {
        stepStates = { folders: "error", workflows: "pending", cpu: "pending", models: "pending" };
        pct = 10;
      }
    }

    return { stepStates, pct: clampInt(pct, 0, 100, 0) };
  }

  function renderPlugins() {
    ensureAdvancedState();
    const plugins = (state.snapshot && state.snapshot.plugins) || [];
    const conflicts = (state.snapshot && state.snapshot.plugin_conflicts) || [];
    const job = (state.snapshot && state.snapshot.plugin_deploy) || null;
    const jobActive = Boolean(job && PLUGIN_ACTIVE_JOB_STATES.has(job.state));

    const dot = $("nav-plugins-dot");
    if (dot) dot.classList.toggle("hidden", !(jobActive || conflicts.length > 0));

    const conflictBanner = $("plugins-conflicts-banner");
    if (conflictBanner) {
      conflictBanner.classList.toggle("hidden", conflicts.length === 0);
      if (conflicts.length) {
        conflictBanner.textContent = tr("已启用插件存在冲突：", "Conflicts among enabled plugins: ")
          + conflicts.map((c) => c.message).join(" | ");
      }
    }

    const inspectBtn = $("btn-plugin-inspect");
    if (inspectBtn) {
      inspectBtn.disabled = !state.token || state.pluginInspecting;
      inspectBtn.textContent = state.pluginInspecting ? tr("解析中…", "Inspecting...") : msgKey("pluginInspectBtn");
    }
    const inspectErr = $("plugin-inspect-error");
    if (inspectErr) {
      inspectErr.classList.toggle("hidden", !state.pluginInspectError);
      inspectErr.textContent = state.pluginInspectError || "";
    }

    // 1. Rich Manifest Preview Panel
    const preview = state.pluginPreview;
    const previewPanel = $("plugin-preview-panel");
    if (previewPanel) previewPanel.classList.toggle("hidden", !preview);

    if (preview && previewPanel) {
      const m = preview.manifest || {};
      const rt = m.runtime || {};
      const cnodes = Array.isArray(m.custom_nodes) ? m.custom_nodes : [];
      const wfs = Array.isArray(m.workflows) ? m.workflows : [];
      const tags = Array.isArray(m.tags) ? m.tags : [];
      const unpinnedNodes = cnodes.filter((n) => !n.commit);

      const nameEl = $("plugin-preview-name");
      if (nameEl) nameEl.textContent = `${m.name || m.id} (v${m.version || "1.0.0"})`;

      const metaEl = $("plugin-preview-meta");
      if (metaEl) {
        metaEl.textContent = [
          `ID: ${m.id}`,
          m.author ? `${tr("作者", "By")}: ${m.author}` : "",
          `${tr("来源", "Source")}: ${preview.provider || "direct"}`,
          preview.already_installed ? tr("已安装（将覆盖更新）", "Already installed (will update)") : "",
        ].filter(Boolean).join(" · ");
      }

      const gpuBadge = $("plugin-preview-gpu");
      if (gpuBadge) {
        if (rt.recommended_gpu) {
          gpuBadge.classList.remove("hidden");
          gpuBadge.textContent = `${tr("推荐", "Rec")}: ${rt.recommended_gpu}${rt.min_vram_gb ? ` (${rt.min_vram_gb}GB+)` : ""}`;
        } else {
          gpuBadge.classList.add("hidden");
        }
      }

      const descEl = $("plugin-preview-desc");
      if (descEl) {
        descEl.textContent = m.description || "";
        descEl.classList.toggle("hidden", !m.description);
      }

      const tagsEl = $("plugin-preview-tags");
      if (tagsEl) {
        clearEl(tagsEl);
        tagsEl.classList.toggle("hidden", tags.length === 0);
        tags.forEach((tag) => {
          tagsEl.append(el("span", { class: "text-3" }, `#${tag}`));
        });
      }

      // Security Shield Banner ([data-security="pinned|unpinned"])
      const secBanner = $("plugin-preview-security");
      if (secBanner) {
        clearEl(secBanner);
        const allPinned = unpinnedNodes.length === 0;
        secBanner.dataset.security = allPinned ? "pinned" : "unpinned";
        secBanner.className = "shield-badge";
        const secMsg = allPinned
          ? (cnodes.length > 0
            ? tr(
              `全部 ${cnodes.length} 个节点已锁定 Commit SHA`,
              `All ${cnodes.length} node(s) pinned to a commit SHA`
            )
            : tr(
              "未包含外部节点代码",
              "No external custom nodes"
            ))
          : tr(
            `${unpinnedNodes.length} 个节点未锁定 Commit SHA（${unpinnedNodes.map((n) => n.name).join(", ")}），将使用分支最新提交`,
            `${unpinnedNodes.length} node(s) not pinned (${unpinnedNodes.map((n) => n.name).join(", ")}); the latest branch commit will be used`
          );
        secBanner.append(iconEl(allPinned ? "shield" : "alert"), el("span", {}, secMsg));
      }

      const warns = preview.warnings || [];
      const warnsEl = $("plugin-preview-warnings");
      if (warnsEl) {
        warnsEl.classList.toggle("hidden", warns.length === 0);
        if (warns.length) {
          warnsEl.textContent = tr("清单提示：", "Manifest notice: ") + warns.map((w) => w.message).join(" ");
        }
      }

      const pConf = preview.conflicts || [];
      const confEl = $("plugin-preview-conflicts");
      if (confEl) {
        confEl.classList.toggle("hidden", pConf.length === 0);
        if (pConf.length) {
          confEl.textContent = tr("冲突警告：", "Conflict warning: ") + pConf.map((c) => c.message).join(" ");
        }
      }

      const missingCats = preview.missing_categories || [];
      const fNotice = $("plugin-preview-folders-notice");
      if (fNotice) {
        fNotice.classList.toggle("hidden", missingCats.length === 0);
        if (missingCats.length) {
          fNotice.textContent = preview.can_auto_create_folders
            ? tr(`将自动在根目录补建缺失目录：${missingCats.join(", ")}`, `Will auto-create missing folders: ${missingCats.join(", ")}`)
            : tr(
              `缺少网盘目录映射：${missingCats.join(", ")}，请在下方填写根目录 ID 或先前往「网盘目录」页配置。`,
              `Missing folder mappings: ${missingCats.join(", ")}. Enter a root folder ID below or configure them in Drive Folders.`
            );
        }
      }

      const rootWrap = $("plugin-preview-root-wrap");
      if (rootWrap) {
        rootWrap.classList.toggle("hidden", !(missingCats.length > 0 && !preview.can_auto_create_folders));
      }

      // Workflows & Custom Nodes list (built with fixed el() array children)
      const nodesList = $("plugin-preview-nodes-list");
      if (nodesList) {
        clearEl(nodesList);
        if (!wfs.length && !cnodes.length) {
          nodesList.append(el("p", { class: "muted-text" }, tr("未声明工作流或自定义节点。", "No workflows or custom nodes declared.")));
        } else {
          wfs.forEach((w) => {
            nodesList.append(el("div", { class: "list-row" }, [
              el("div", { class: "list-row-main" }, [
                el("div", { class: "list-row-title" }, `${tr("工作流", "Workflow")}: ${w.name || w.path}`),
                el("div", { class: "list-row-sub mono-text" }, w.path || ""),
              ]),
            ]));
          });

          cnodes.forEach((n) => {
            const pinText = n.commit ? `SHA ${String(n.commit).slice(0, 8)}` : (n.ref ? `ref: ${n.ref}` : "HEAD");
            const cfgCount = (n.config_files || []).length + Object.keys(n.inline_config || {}).length;
            const subParts = [pinText];
            if (cfgCount > 0) subParts.push(`${cfgCount} ${tr("份配置", "config(s)")}`);
            const badge = n.commit
              ? null
              : el("span", { class: "glass-badge badge-warning" }, tr("未锁 SHA", "Unpinned"));
            nodesList.append(el("div", { class: "list-row" }, [
              el("div", { class: "list-row-main" }, [
                el("div", { class: "list-row-title" }, `${tr("节点", "Node")}: ${n.name}`),
                el("div", { class: "list-row-sub mono-text" }, subParts.join(" · ")),
              ]),
              badge,
            ]));
          });
        }
      }

      // Interactive Model Checklist with custom .glass-check checkboxes
      const modelsList = $("plugin-preview-models-list");
      if (modelsList) {
        clearEl(modelsList);
        const pModels = preview.models || [];
        if (!pModels.length) {
          modelsList.append(el("p", { class: "muted-text" }, tr("该插件未声明额外模型。", "No models declared.")));
        } else {
          pModels.forEach((pm) => {
            const chk = el("input", {
              type: "checkbox",
              class: "glass-check",
              "aria-label": pm.name || pm.resolved_filename || pm.id,
            });
            chk.checked = state.pluginSelectedModels.has(pm.id);
            chk.addEventListener("change", () => {
              if (chk.checked) state.pluginSelectedModels.add(pm.id);
              else state.pluginSelectedModels.delete(pm.id);
            });

            const titleText = `${pm.name || pm.resolved_filename || pm.id}${pm.required === false ? tr("（可选）", " (optional)") : ""}`;
            const pathText = `${pm.target}${pm.resolved_filename ? ` / ${pm.resolved_filename}` : ""}${pm.preload ? tr(" · SSD 预热", " · SSD preload") : ""}`;

            const left = el("label", { class: "plugin-model-check list-row-main" }, [
              chk,
              el("div", { class: "list-row-main" }, [
                el("div", { class: "list-row-title" }, titleText),
                el("div", { class: "list-row-sub mono-text" }, pathText),
              ]),
            ]);

            const badges = [
              pm.exists_on_drive === true
                ? el("span", { class: "glass-badge badge-success" }, tr("网盘已有", "On Drive"))
                : el("span", { class: "text-3" }, tr("待下载", "Pending")),
            ];

            modelsList.append(el("div", { class: "list-row" }, [
              left,
              el("div", { class: "list-row-actions" }, badges),
            ]));
          });
        }
      }
    }

    // 2. Live Multi-Stage Deploy Job Card
    const jobCard = $("plugin-deploy-card");
    if (jobCard) {
      jobCard.classList.toggle("hidden", !job);
      if (job) {
        const stateLabels = {
          queued: [tr("排队中", "Queued"), "badge-muted"],
          syncing_assets: [tr("同步目录与工作流", "Syncing Assets"), "badge-info"],
          launching_cpu: [tr("启动临时 CPU 实例", "Starting CPU Runtime"), "badge-info"],
          downloading: [tr("批量下载模型中", "Downloading Models"), "badge-info"],
          releasing_cpu: [tr("释放临时 CPU 实例", "Releasing CPU"), "badge-info"],
          succeeded: [tr("部署完成", "Completed"), "badge-success"],
          failed: [tr("部署未完成", "Failed"), "badge-danger"],
          cancelled: [tr("已取消", "Cancelled"), "badge-warning"],
        };
        const [label, cls] = stateLabels[job.state] || [String(job.state || ""), "badge-muted"];
        const badgeEl = $("plugin-deploy-badge");
        if (badgeEl) {
          badgeEl.textContent = label;
          badgeEl.className = `glass-badge ${cls}`;
        }
        const subEl = $("plugin-deploy-subtitle");
        if (subEl) {
          const doneCount = Number(job.completed_models || 0) + Number(job.skipped_models || 0);
          subEl.textContent = `${job.plugin_name || job.plugin_id} · ${tr("工作流", "Workflows")}: ${job.workflows_synced || 0} · ${tr("模型进度", "Models")}: ${doneCount}/${job.total_models || 0}`;
        }
        const cancelBtn = $("btn-plugin-cancel-job");
        if (cancelBtn) cancelBtn.classList.toggle("hidden", !jobActive);

        const errEl = $("plugin-deploy-error");
        if (errEl) {
          errEl.classList.toggle("hidden", !job.error);
          errEl.textContent = job.error ? friendlyError(null, job.error) : "";
        }

        // Update 4-step stepper & native <progress>
        const { stepStates, pct } = computePluginDeployProgress(job);
        const stepper = $("plugin-deploy-stepper");
        if (stepper) {
          ["folders", "workflows", "cpu", "models"].forEach((stepName) => {
            const stepNode = stepper.querySelector(`[data-dstep="${stepName}"]`);
            if (stepNode) stepNode.dataset.stepState = stepStates[stepName] || "pending";
          });
        }
        const progEl = $("plugin-deploy-progress");
        if (progEl) progEl.value = pct;

        // Per-model item rows
        const itemsEl = $("plugin-deploy-items");
        if (itemsEl) {
          clearEl(itemsEl);
          (job.items || []).forEach((it) => {
            const subParts = [`${it.target}${it.filename ? ` / ${it.filename}` : ""}`];
            if (it.bytes > 0) {
              subParts.push(it.total_bytes ? `${formatBytes(it.bytes)} / ${formatBytes(it.total_bytes)}` : formatBytes(it.bytes));
            }
            if (it.error) subParts.push(friendlyError(null, it.error));

            const mainChildren = [
              el("div", { class: "list-row-title" }, it.name || it.id),
              el("div", { class: "list-row-sub mono-text" }, subParts.join(" · ")),
            ];
            if (it.state === "downloading") {
              const itemPct = it.total_bytes > 0
                ? Math.min(100, Math.round((Number(it.bytes || 0) / Number(it.total_bytes)) * 100))
                : 0;
              mainChildren.push(el("progress", { class: "glass-progress mt-8", max: "100", value: String(itemPct) }));
            }

            const stMap = {
              pending: [tr("等待", "Pending"), "badge-muted"],
              downloading: [tr("下载中", "Downloading"), "badge-info"],
              skipped_exists: [tr("已跳过（网盘已有）", "Skipped (Exists)"), "badge-success"],
              succeeded: [tr("已完成", "Done"), "badge-success"],
              failed: [tr("失败", "Failed"), "badge-danger"],
            };
            const [sTxt, sCls] = stMap[it.state] || [String(it.state || ""), "badge-muted"];
            itemsEl.append(el("div", { class: "list-row" }, [
              el("div", { class: "list-row-main" }, mainChildren),
              el("span", { class: `glass-badge ${sCls}` }, sTxt),
            ]));
          });
        }
      }
    }

    // 3. Installed Plugins Grid
    const countBadge = $("plugins-count-badge");
    if (countBadge) countBadge.textContent = String(plugins.length);

    const listEl = $("plugins-installed-list");
    if (!listEl) return;
    clearEl(listEl);
    if (!plugins.length) {
      listEl.append(el("p", { class: "muted-text" }, tr(
        "暂无插件，粘贴仓库地址即可导入。",
        "No plugins yet. Paste a repository URL to import one."
      )));
      return;
    }

    plugins.forEach((p) => {
      const swInput = el("input", {
        type: "checkbox",
        class: "glass-switch-input",
        "aria-label": tr(`切换插件「${p.name}」启用状态`, `Toggle plugin ${p.name}`),
      });
      swInput.checked = Boolean(p.enabled);
      swInput.addEventListener("change", () => togglePluginEnabled(p.id, swInput.checked));

      const swControl = el("label", {
        class: "glass-switch",
        title: p.enabled ? tr("已启用（点击停用）", "Enabled (click to disable)") : tr("已停用（点击启用）", "Disabled (click to enable)"),
      }, [
        swInput,
        el("span", { class: "glass-switch-track", "aria-hidden": "true" }),
      ]);

      const headerRow = el("div", { class: "row-between" }, [
        el("div", { class: "inline-controls" }, [
          el("strong", { class: "list-row-title" }, p.name || p.id),
          el("span", { class: "text-3 mono" }, `v${p.version || "1.0.0"}`),
        ]),
        el("div", { class: "inline-controls" }, [
          el("span", { class: `muted-label ${p.enabled ? "text-success" : ""}` }, p.enabled ? tr("已启用", "Enabled") : tr("已停用", "Disabled")),
          swControl,
        ]),
      ]);

      const metaParts = [
        `${p.custom_nodes_count || 0} ${tr("节点", "nodes")}`,
        `${p.models_count || 0} ${tr("模型", "models")}`,
        `${p.workflows_count || 0} ${tr("工作流", "workflows")}`,
      ];
      if (p.recommended_gpu) {
        metaParts.push(`${tr("推荐", "Rec.")} ${p.recommended_gpu}`);
      }
      const metaChildren = [el("span", { class: "text-3 num" }, metaParts.join(" · "))];
      if (p.unpinned_nodes_count > 0) {
        metaChildren.push(el("span", { class: "glass-badge badge-warning" }, tr(`${p.unpinned_nodes_count} 未锁 SHA`, `${p.unpinned_nodes_count} unpinned`)));
      }
      const metaRow = el("div", { class: "row mt-8" }, metaChildren);

      const deployBtn = el("button", { class: "btn btn-secondary btn-sm", type: "button" }, tr("补齐缺失模型", "Deploy Missing"));
      deployBtn.disabled = jobActive;
      deployBtn.addEventListener("click", () => deployInstalledPlugin(p));

      const updBtn = el("button", { class: "btn btn-secondary btn-sm", type: "button" }, tr("检查更新", "Update"));
      updBtn.addEventListener("click", () => updateInstalledPlugin(p.id));

      const delBtn = el("button", { class: "btn btn-danger btn-sm", type: "button" }, tr("卸载", "Uninstall"));
      delBtn.addEventListener("click", () => openUninstallModal(p));

      const actionsRow = el("div", { class: "plugin-card-actions" }, [deployBtn, updBtn, delBtn]);

      const bodyChildren = [headerRow, metaRow];
      if (p.description) {
        bodyChildren.push(el("div", { class: "list-row-sub mt-8" }, p.description));
      }
      bodyChildren.push(actionsRow);

      listEl.append(el("article", {
        class: `glass-subtile plugin-installed-card${p.enabled ? " plugin-enabled" : " plugin-disabled"}`,
      }, bodyChildren));
    });
  }

  // ==================== View 6: Hot-Reload Studio v1.3.0 ====================

  async function hotRestartComfy(sessionId = null) {
    ensureAdvancedState();
    const explicitSid = typeof sessionId === "string" && sessionId ? sessionId : null;
    const cur = activeSession();
    let targetSess = null;

    if (explicitSid) {
      targetSess = ((state.snapshot && state.snapshot.sessions) || []).find((s) => s.id === explicitSid)
        || { id: explicitSid, phase: "running" };
    } else if (cur && cur.id && cur.phase === "running" && !isCpuMode(cur)) {
      targetSess = cur;
    }

    if (!targetSess || !targetSess.id || targetSess.phase !== "running" || isCpuMode(targetSess)) {
      showToast(
        isCpuMode(cur)
          ? tr("当前选中的是 CPU 下载实例，请先切换到运行中的 GPU 实例", "Selected instance is CPU mode. Switch to a running GPU instance first.")
          : tr("请先启动并选中一台运行中的 GPU 实例", "Start and select a running GPU instance first."),
        "warning"
      );
      return;
    }

    if (state.studio.restarting) return;
    const myEpoch = connectionEpoch;
    state.studio.restarting = true;
    state.studio.restartResult = tr("正在热重启 ComfyUI…", "Hot-restarting ComfyUI...");
    state.studio.restartResultTone = "info";
    invalidateSections(["dashboard", "workbench", "studio"]);

    const t0 = performance.now();
    try {
      await apiFetch(
        "POST",
        `/v1/sessions/${encodeURIComponent(targetSess.id)}/comfy/restart`,
        { timeout_seconds: 90 },
        STUDIO_RESTART_TIMEOUT_MS
      );
      if (myEpoch !== connectionEpoch) return;
      const elapsedMs = Math.round(performance.now() - t0);
      state.studio.lastRestartMs = elapsedMs;
      const elapsedLabel = elapsedMs >= 1000 ? `${(elapsedMs / 1000).toFixed(1)}s (${elapsedMs} ms)` : `${elapsedMs} ms`;
      state.studio.restartResult = tr(`热重启成功 · ${elapsedLabel}`, `Restarted · ${elapsedLabel}`);
      state.studio.restartResultTone = "success";
      showToast(tr(`ComfyUI 热重启成功 · ${elapsedLabel}`, `ComfyUI hot-restarted in ${elapsedLabel}`), "success");
      await refreshState(true);
      reloadWorkbenchCanvasIfLoaded();
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      const msg = formatApiError(err);
      state.studio.restartResult = tr(`热重启失败：${msg}`, `Restart failed: ${msg}`);
      state.studio.restartResultTone = "danger";
      showToast(msg, "error");
    } finally {
      state.studio.restarting = false;
      invalidateSections(["dashboard", "workbench", "studio"]);
    }
  }

  function renderStudioLogs() {
    ensureAdvancedState();
    const pre = $("studio-log-pre");
    const badge = $("studio-log-match-badge");
    const clearBtn = $("btn-studio-log-filter-clear");
    const raw = state.studio.logText || "";
    const filter = (state.studio.logFilter || "").trim();
    const filterLower = filter.toLowerCase();

    if (clearBtn) clearBtn.classList.toggle("hidden", !filter);

    const allLines = raw ? raw.split(/\r?\n/) : [];
    const matched = filterLower
      ? allLines.filter((line) => line.toLowerCase().includes(filterLower))
      : allLines;

    if (badge) {
      if (filterLower) {
        badge.textContent = tr(`匹配 ${matched.length} / ${allLines.length}`, `${matched.length} / ${allLines.length}`);
        badge.className = `glass-badge tabular-nums ${matched.length > 0 ? "badge-info" : "badge-warning"}`;
      } else if (allLines.length > 0) {
        badge.textContent = tr(
          `${allLines.length} 行${state.studio.logTruncated ? " · 尾部" : ""}`,
          `${allLines.length} lines${state.studio.logTruncated ? " · tail" : ""}`
        );
        badge.className = "glass-badge badge-muted tabular-nums";
      } else {
        badge.textContent = "";
        badge.className = "glass-badge badge-muted tabular-nums hidden";
      }
    }

    if (pre) {
      const wasNearBottom = (pre.scrollHeight - pre.scrollTop - pre.clientHeight) < 48;
      if (state.studio.logError) {
        pre.textContent = `[Error] ${state.studio.logError}`;
      } else if (!raw) {
        pre.textContent = tr(
          "暂无日志。点击刷新或开启自动轮询。",
          "No logs yet. Refresh or enable auto-poll."
        );
      } else if (filterLower && !matched.length) {
        pre.textContent = tr(`未找到包含「${filter}」的日志行。`, `No log lines match "${filter}".`);
      } else {
        pre.textContent = matched.join("\n");
      }
      if (wasNearBottom) pre.scrollTop = pre.scrollHeight;
      syncLogScrollBottomPill();
    }
  }

  async function fetchStudioLogs(silent = false) {
    ensureAdvancedState();
    const cur = activeSession();
    if (!cur || !cur.id || cur.phase !== "running") {
      if (!silent) showToast(tr("请先选中一台运行中的实例", "Select a running instance first."), "warning");
      return;
    }

    const targetSessionId = cur.id;
    const source = state.studio.logSource || "comfyui";
    const tail = clampInt(state.studio.logTail, 1, 1000, 200);
    const myEpoch = connectionEpoch;
    const mySeq = ++studioLogSeq;
    state.studio.logLoading = true;
    state.studio.logError = "";
    const refreshBtn = $("btn-studio-log-refresh");
    if (refreshBtn) refreshBtn.disabled = true;

    try {
      const qs = `?source=${encodeURIComponent(source)}&tail=${tail}`;
      const res = await apiFetch("GET", `/v1/sessions/${encodeURIComponent(targetSessionId)}/comfy/logs${qs}`, null, 30000);
      if (myEpoch !== connectionEpoch || mySeq !== studioLogSeq) return;
      const nowCur = activeSession();
      if (!nowCur || nowCur.id !== targetSessionId || state.studio.logSource !== source) return;
      state.studio.logText = String(res.text || "");
      state.studio.logLines = Number(res.lines || 0);
      state.studio.logTruncated = Boolean(res.truncated);
      state.studio.logSessionId = targetSessionId;
      if (state.section === "studio") renderStudioLogs();
      else dirtySections.add("studio");
      const copyBtn = $("btn-studio-log-copy");
      if (copyBtn) copyBtn.disabled = !state.studio.logText;
      if (!silent) showToast(tr(`已拉取 ${source} 日志 (${state.studio.logLines} 行)`, `Fetched ${source} logs (${state.studio.logLines} lines).`), "success");
    } catch (err) {
      if (myEpoch !== connectionEpoch || mySeq !== studioLogSeq || (err instanceof ApiError && err.code === "aborted")) return;
      state.studio.logError = formatApiError(err);
      if (state.section === "studio") renderStudioLogs();
      else dirtySections.add("studio");
      if (!silent) showToast(state.studio.logError, "error");
    } finally {
      if (mySeq === studioLogSeq) {
        state.studio.logLoading = false;
        const nowCur = activeSession();
        if (refreshBtn) refreshBtn.disabled = !(nowCur && nowCur.id && nowCur.phase === "running");
      }
    }
  }

  function stopStudioLogAutoPoll() {
    ensureAdvancedState();
    if (state.studio.logPollTimer) {
      clearTimeout(state.studio.logPollTimer);
      state.studio.logPollTimer = null;
    }
    state.studio.logPollActive = false;
    const dot = $("studio-log-live-dot");
    if (dot) dot.classList.add("hidden");
  }

  function startStudioLogAutoPoll() {
    ensureAdvancedState();
    stopStudioLogAutoPoll();
    if (!state.studio.logAutoPoll || state.section !== "studio" || !state.token || state.pollHaltedAuth || document.hidden) return;
    const myEpoch = connectionEpoch;
    state.studio.logPollActive = true;
    const dot = $("studio-log-live-dot");
    if (dot) dot.classList.remove("hidden");
    const schedule = () => {
      if (
        myEpoch !== connectionEpoch ||
        state.section !== "studio" ||
        !state.studio.logAutoPoll ||
        !state.studio.logPollActive ||
        !state.token ||
        state.pollHaltedAuth ||
        document.hidden
      ) {
        stopStudioLogAutoPoll();
        return;
      }
      state.studio.logPollTimer = setTimeout(async () => {
        state.studio.logPollTimer = null;
        if (
          myEpoch !== connectionEpoch ||
          state.section !== "studio" ||
          !state.studio.logAutoPoll ||
          !state.studio.logPollActive ||
          !state.token ||
          state.pollHaltedAuth ||
          document.hidden
        ) {
          stopStudioLogAutoPoll();
          return;
        }
        const cur = activeSession();
        if (cur && cur.id && cur.phase === "running") {
          await fetchStudioLogs(true);
        }
        schedule();
      }, 4000);
    };
    schedule();
  }

  function validateStudioRelPath(raw) {
    const cleaned = String(raw || "").trim().replace(/^(\.\/)+/, "");
    if (!cleaned) {
      return { ok: false, error: tr("请输入相对文件路径，例如 __init__.py", "Enter a relative file path, e.g. __init__.py") };
    }
    if (cleaned.length > 260) {
      return { ok: false, error: tr("文件路径过长（最多 260 字符）", "File path exceeds 260 characters.") };
    }
    if (cleaned.startsWith("/") || /[\\:\r\n\0]/.test(cleaned)) {
      return { ok: false, error: tr("路径不能以 / 开头，且不能包含反斜杠或非法字符", "Path must be relative (no leading / or backslashes).") };
    }
    const segs = cleaned.split("/");
    if (segs.some((seg) => !seg || seg === "." || seg === ".." || seg === ".git" || seg !== seg.trim())) {
      return { ok: false, error: tr("路径不能包含 ..、.git 或空段", "Path cannot contain '..', '.git', or empty segments.") };
    }
    return { ok: true, path: cleaned };
  }

  function computeSyncPayloadBytes(files, restart = false) {
    return utf8ByteLength(JSON.stringify({ files, restart }));
  }

  function buildSyncChunks(queue, mode) {
    const maxFiles = mode === "core" ? 30 : 50;
    const chunks = [];
    let current = [];

    for (const item of queue) {
      const contentStr = item.delete ? "" : String(item.content || "");
      const contentBytes = utf8ByteLength(contentStr);
      const singleWrapBytes = Math.max(
        computeSyncPayloadBytes([item], false),
        computeSyncPayloadBytes([item], true)
      );
      if (
        contentStr.length > STUDIO_SYNC_SINGLE_MAX_BYTES ||
        contentBytes > STUDIO_SYNC_SINGLE_MAX_BYTES ||
        singleWrapBytes > STUDIO_SYNC_CHUNK_MAX_BYTES
      ) {
        return {
          ok: false,
          oversizedItem: item,
          bytes: contentBytes,
        };
      }

      const candidate = [...current, item];
      const candidateBytes = Math.max(
        computeSyncPayloadBytes(candidate, false),
        computeSyncPayloadBytes(candidate, true)
      );
      if (current.length > 0 && (candidate.length > maxFiles || candidateBytes > STUDIO_SYNC_CHUNK_MAX_BYTES)) {
        chunks.push(current);
        current = [item];
      } else {
        current = candidate;
      }
    }
    if (current.length > 0) chunks.push(current);
    return { ok: true, chunks };
  }

  function stageSyncFile() {
    ensureAdvancedState();
    const mode = state.studio.syncMode || "node";
    if (mode === "node") {
      const nodeInp = $("studio-sync-node-name");
      const nodeName = nodeInp ? nodeInp.value.trim() : "";
      if (!STUDIO_NODE_NAME_RE.test(nodeName)) {
        showToast(tr("请输入合法的自定义节点目录名（如 ComfyUI-MyNode）", "Enter a valid custom node folder name (e.g. ComfyUI-MyNode)."), "warning");
        if (nodeInp) nodeInp.focus();
        return;
      }
      state.studio.syncNodeName = nodeName;
    }

    const pathInp = $("studio-sync-file-path");
    const chkDel = $("chk-studio-sync-delete");
    const contentInp = $("studio-sync-file-content");

    const checked = validateStudioRelPath(pathInp ? pathInp.value : "");
    if (!checked.ok) {
      showToast(checked.error, "warning");
      if (pathInp) pathInp.focus();
      return;
    }

    const isDelete = Boolean(chkDel && chkDel.checked);
    const entry = isDelete
      ? { path: checked.path, delete: true }
      : { path: checked.path, content: String(contentInp ? contentInp.value : ""), delete: false };

    const contentStr = isDelete ? "" : String(entry.content || "");
    const contentBytes = utf8ByteLength(contentStr);
    const singleWrapBytes = Math.max(
      computeSyncPayloadBytes([entry], false),
      computeSyncPayloadBytes([entry], true)
    );
    if (
      contentStr.length > STUDIO_SYNC_SINGLE_MAX_BYTES ||
      contentBytes > STUDIO_SYNC_SINGLE_MAX_BYTES ||
      singleWrapBytes > STUDIO_SYNC_CHUNK_MAX_BYTES
    ) {
      showToast(
        tr(
          `单个文件「${entry.path}」体积过大（${formatBytes(contentBytes)}），超出单文件 512 KB 上限（单次请求上限 1.5 MB）`,
          `File '${entry.path}' (${formatBytes(contentBytes)}) exceeds the 512 KB per-file limit (1.5 MB per batch).`
        ),
        "error"
      );
      return;
    }

    const existingIdx = state.studio.syncQueue.findIndex((f) => f.path === entry.path);
    if (existingIdx >= 0) {
      state.studio.syncQueue[existingIdx] = entry;
    } else {
      state.studio.syncQueue.push(entry);
    }

    if (pathInp) pathInp.value = "";
    if (contentInp) {
      contentInp.value = "";
      contentInp.disabled = false;
    }
    if (chkDel) chkDel.checked = false;

    renderStudio();
    showToast(
      isDelete
        ? tr(`已加入删除队列：${entry.path}`, `Staged deletion: ${entry.path}`)
        : tr(`已加入推送队列：${entry.path}`, `Staged file: ${entry.path}`),
      "info"
    );
  }

  async function pushHotSync() {
    ensureAdvancedState();
    const cur = activeSession();
    if (!cur || !cur.id || cur.phase !== "running" || isCpuMode(cur)) {
      showToast(tr("热同步需要运行中的 GPU 实例", "Hot-sync requires a running GPU instance."), "warning");
      return;
    }

    const mode = state.studio.syncMode || "node";
    if (mode === "core" && !(state.capabilities && state.capabilities.dev_mode)) {
      showToast(tr("核心源码热同步已锁定，请使用 --dev-mode 启动控制器", "Core sync is locked. Start controller with --dev-mode."), "error");
      return;
    }

    let endpoint = "";
    if (mode === "node") {
      const nodeInp = $("studio-sync-node-name");
      const nodeName = nodeInp ? nodeInp.value.trim() : "";
      if (!STUDIO_NODE_NAME_RE.test(nodeName)) {
        showToast(tr("请先输入有效的自定义节点目录名", "Enter a valid custom node name first."), "warning");
        if (nodeInp) nodeInp.focus();
        return;
      }
      state.studio.syncNodeName = nodeName;
      endpoint = `/v1/sessions/${encodeURIComponent(cur.id)}/comfy/nodes/${encodeURIComponent(nodeName)}/sync`;
    } else {
      endpoint = `/v1/sessions/${encodeURIComponent(cur.id)}/comfy/core/sync`;
    }

    if (!state.studio.syncQueue.length) {
      showToast(tr("推送队列为空，请先暂存至少一个文件", "Sync queue is empty. Stage at least one file first."), "warning");
      return;
    }

    const plan = buildSyncChunks(state.studio.syncQueue, mode);
    if (!plan.ok) {
      showToast(
        tr(
          `文件「${plan.oversizedItem.path}」大小 ${formatBytes(plan.bytes)} 超出单文件 512 KB 或单批 1.5 MB 传输限制，请拆分后重试`,
          `File '${plan.oversizedItem.path}' (${formatBytes(plan.bytes)}) exceeds the 512 KB per-file / 1.5 MB per-batch limit. Split it before pushing.`
        ),
        "error"
      );
      return;
    }

    const myEpoch = connectionEpoch;
    const wantRestart = Boolean($("chk-studio-sync-restart") && $("chk-studio-sync-restart").checked);
    const chunks = plan.chunks;
    state.studio.syncing = true;
    state.studio.syncResult = chunks.length > 1
      ? tr(`正在分 ${chunks.length} 批推送（自动适配 1.5 MB 分片上限）…`, `Pushing ${chunks.length} auto-chunked batches (1.5 MB safe)...`)
      : tr("正在推送文件到云端实例…", "Pushing files to cloud runtime...");
    state.studio.syncResultTone = "info";
    invalidateSections(["studio"]);

    const t0 = performance.now();
    const allWritten = [];
    const allDeleted = [];
    let restarted = false;

    try {
      for (let i = 0; i < chunks.length; i += 1) {
        if (myEpoch !== connectionEpoch) return;
        const isLast = i === chunks.length - 1;
        const chunkRestart = isLast ? wantRestart : false;
        if (chunks.length > 1) {
          state.studio.syncResult = tr(
            `正在推送第 ${i + 1} / ${chunks.length} 批${chunkRestart ? "并重启 ComfyUI" : ""}…`,
            `Pushing batch ${i + 1} / ${chunks.length}${chunkRestart ? " and restarting ComfyUI" : ""}...`
          );
          setStatusBanner("studio-sync-result", state.studio.syncResult, "info");
        }
        const res = await apiFetch(
          "POST",
          endpoint,
          { files: chunks[i], restart: chunkRestart },
          chunkRestart ? 140000 : 45000
        );
        if (myEpoch !== connectionEpoch) return;
        if (Array.isArray(res.written)) allWritten.push(...res.written);
        if (Array.isArray(res.deleted)) allDeleted.push(...res.deleted);
        if (res.restarted) restarted = true;

        // Keep only unsent batches if a later chunk fails
        state.studio.syncQueue = chunks.slice(i + 1).flat();
      }

      const elapsedMs = Math.round(performance.now() - t0);
      const summary = [
        tr(`写入 ${allWritten.length} 个`, `Written ${allWritten.length}`),
        allDeleted.length ? tr(`删除 ${allDeleted.length} 个`, `Deleted ${allDeleted.length}`) : "",
        chunks.length > 1 ? tr(`分 ${chunks.length} 批`, `${chunks.length} batches`) : "",
        restarted ? tr("已热重启 ComfyUI", "ComfyUI restarted") : "",
        `${elapsedMs} ms`,
      ].filter(Boolean).join(" · ");

      state.studio.syncResult = tr(`推送完成：${summary}`, `Sync complete: ${summary}`);
      state.studio.syncResultTone = "success";
      showToast(state.studio.syncResult, "success");
      if (restarted) {
        await refreshState(true);
        if (myEpoch !== connectionEpoch) return;
        reloadWorkbenchCanvasIfLoaded();
      }
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      const msg = formatApiError(err);
      state.studio.syncResult = tr(`推送未完成：${msg}`, `Sync failed: ${msg}`);
      state.studio.syncResultTone = "danger";
      showToast(msg, "error");
    } finally {
      state.studio.syncing = false;
      invalidateSections(["studio"]);
    }
  }

  async function runStudioPip() {
    ensureAdvancedState();
    const cur = activeSession();
    if (!cur || !cur.id || cur.phase !== "running" || isCpuMode(cur)) {
      showToast(tr("运行时安装依赖需要运行中的 GPU 实例", "Runtime pip install requires a running GPU instance."), "warning");
      return;
    }

    const pkgInput = $("studio-pip-packages");
    const raw = pkgInput ? pkgInput.value : "";
    const packages = raw
      .split(/\r?\n/)
      .map((s) => s.split("#", 1)[0].trim())
      .filter(Boolean);
    if (!packages.length) {
      showToast(tr("请输入至少一个 Python 包名（如 einops>=0.7.0）", "Enter at least one Python package spec (e.g. einops>=0.7.0)."), "warning");
      if (pkgInput) pkgInput.focus();
      return;
    }
    if (packages.length > 20) {
      showToast(tr("单次最多安装 20 个包，请分批操作", "Maximum 20 packages per request."), "warning");
      return;
    }

    for (const spec of packages) {
      if (spec.startsWith("-") || spec.length > 160 || STUDIO_PIP_BAD_TOKENS.some((tok) => spec.includes(tok))) {
        showToast(tr(`不允许的 pip 参数或字符：${spec}`, `Unsupported pip flag or characters: ${spec}`), "error");
        return;
      }
      const pkgBase = spec.split(/[<>=!~;\[\s(]/)[0].toLowerCase().replace(/_/g, "-");
      if (STUDIO_CORE_PIP_BLOCKED.has(pkgBase)) {
        showToast(
          tr(
            `已拦截核心包「${pkgBase}」：torch / torchvision / torchaudio / triton / xformers 受保护`,
            `Blocked '${pkgBase}': torch, torchvision, torchaudio, triton and xformers are protected.`
          ),
          "error"
        );
        return;
      }
    }

    const myEpoch = connectionEpoch;
    const restart = Boolean($("chk-studio-pip-restart") && $("chk-studio-pip-restart").checked);
    state.studio.pipRunning = true;
    state.studio.pipResult = tr(
      `正在通过 uv pip + constraints.txt 安装 ${packages.length} 个依赖（最长等待 5 分钟）…\n${packages.join("\n")}`,
      `Installing ${packages.length} package(s) with uv pip + constraints.txt (up to 5 min)...\n${packages.join("\n")}`
    );
    state.studio.pipResultTone = "info";
    invalidateSections(["studio"]);

    const t0 = performance.now();
    try {
      const res = await apiFetch(
        "POST",
        `/v1/sessions/${encodeURIComponent(cur.id)}/comfy/pip`,
        { packages, restart },
        STUDIO_PIP_TIMEOUT_MS
      );
      if (myEpoch !== connectionEpoch) return;
      const elapsedSec = ((performance.now() - t0) / 1000).toFixed(1);
      const installed = Array.isArray(res.installed) ? res.installed : packages;
      state.studio.pipResult = tr(
        `安装成功（耗时 ${elapsedSec}s）${res.restarted ? " · 已热重启 ComfyUI" : ""}\n${installed.map((p) => `  + ${p}`).join("\n")}`,
        `Installed in ${elapsedSec}s${res.restarted ? " · ComfyUI restarted" : ""}\n${installed.map((p) => `  + ${p}`).join("\n")}`
      );
      state.studio.pipResultTone = "success";
      showToast(tr(`依赖安装完成 (${installed.length} 个包)`, `Installed ${installed.length} package(s).`), "success");
      if (res.restarted) {
        await refreshState(true);
        if (myEpoch !== connectionEpoch) return;
        reloadWorkbenchCanvasIfLoaded();
      }
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      const msg = formatApiError(err);
      state.studio.pipResult = tr(`依赖安装失败\n${msg}`, `Pip install failed\n${msg}`);
      state.studio.pipResultTone = "danger";
      showToast(msg, "error");
    } finally {
      state.studio.pipRunning = false;
      invalidateSections(["studio"]);
    }
  }

  async function runStudioProxy() {
    ensureAdvancedState();
    const cur = activeSession();
    if (!cur || !cur.id || cur.phase !== "running" || isCpuMode(cur)) {
      showToast(tr("API 代理探测需要运行中的 GPU 实例", "ComfyUI API proxy requires a running GPU instance."), "warning");
      return;
    }

    const methodEl = $("studio-proxy-method");
    const pathEl = $("studio-proxy-path");
    const bodyEl = $("studio-proxy-body");

    const method = (methodEl ? methodEl.value : "GET").toUpperCase();
    const path = (pathEl ? pathEl.value : "").trim();
    if (
      !path.startsWith("/")
      || path.startsWith("//")
      || path.startsWith("/_xicolab")
      || path.includes("..")
      || /[\\\r\n\0]/.test(path)
    ) {
      showToast(
        tr("代理路径必须以 / 开头，且不能以 // 或 /_xicolab 开头或含 ..", "Proxy path must start with '/' and cannot use '//', '/_xicolab', or '..'."),
        "error"
      );
      if (pathEl) pathEl.focus();
      return;
    }

    const payload = { method, path };
    if (method !== "GET" && bodyEl && bodyEl.value.trim()) {
      try {
        payload.body = JSON.parse(bodyEl.value);
      } catch (parseErr) {
        showToast(tr(`请求体 JSON 格式错误：${parseErr.message}`, `Invalid JSON body: ${parseErr.message}`), "error");
        bodyEl.focus();
        return;
      }
    }

    const myEpoch = connectionEpoch;
    state.studio.proxyRunning = true;
    state.studio.proxyError = "";
    invalidateSections(["studio"]);

    const t0 = performance.now();
    try {
      const res = await apiFetch(
        "POST",
        `/v1/sessions/${encodeURIComponent(cur.id)}/comfy/proxy`,
        payload,
        55000
      );
      if (myEpoch !== connectionEpoch) return;
      const latencyMs = Math.round(performance.now() - t0);
      state.studio.proxyStatus = Number(res.status || 200);
      state.studio.proxyLatencyMs = latencyMs;
      state.studio.proxyOutput = typeof res.data === "string"
        ? res.data
        : JSON.stringify(res.data, null, 2);
      state.studio.proxyError = "";
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      const latencyMs = Math.round(performance.now() - t0);
      state.studio.proxyStatus = err instanceof ApiError && err.status ? err.status : 0;
      state.studio.proxyLatencyMs = latencyMs;
      state.studio.proxyError = formatApiError(err);
      state.studio.proxyOutput = state.studio.proxyError;
      showToast(state.studio.proxyError, "error");
    } finally {
      state.studio.proxyRunning = false;
      invalidateSections(["studio"]);
    }
  }

  function renderStudio() {
    ensureAdvancedState();

    // Auto-pause Studio log polling whenever user navigates away from Studio
    if (state.section !== "studio" && state.studio.logPollTimer) {
      stopStudioLogAutoPoll();
    }

    const cur = activeSession();
    const runningAny = Boolean(cur && cur.id && cur.phase === "running");
    const runningGpu = Boolean(runningAny && !isCpuMode(cur));
    const otherGpu = !runningGpu ? getRunningGpuSession() : null;

    const studioDot = $("nav-studio-dot");
    if (studioDot) studioDot.classList.toggle("hidden", !Boolean(getRunningGpuSession()));

    // Clear stale logs if user switched sessions
    if (cur && cur.id && state.studio.logSessionId && cur.id !== state.studio.logSessionId) {
      state.studio.logText = "";
      state.studio.logLines = 0;
      state.studio.logTruncated = false;
      state.studio.logError = "";
      state.studio.logSessionId = cur.id;
    }

    // No-GPU / CPU banner with one-click switch to any running GPU session
    const banner = $("studio-no-gpu-banner");
    if (banner) {
      banner.classList.toggle("hidden", runningGpu);
      if (!runningGpu) {
        const msgSpan = banner.querySelector("span");
        if (msgSpan) {
          if (runningAny && isCpuMode(cur)) {
            msgSpan.textContent = otherGpu
              ? tr(
                `当前为 CPU 实例，仅可查看日志。切换到 ${displayGpuLabel(otherGpu)} 可使用全部功能。`,
                `This is a CPU instance; only logs are available. Switch to ${displayGpuLabel(otherGpu)} for all tools.`
              )
              : tr(
                "当前为 CPU 实例，仅可查看日志。其他功能需要运行中的 GPU 实例。",
                "This is a CPU instance; only logs are available. Other tools need a running GPU instance."
              );
          } else if (otherGpu) {
            msgSpan.textContent = tr(
              `所选实例未运行，可切换到运行中的 ${displayGpuLabel(otherGpu)}。`,
              `Selected instance is not running. Switch to ${displayGpuLabel(otherGpu)}.`
            );
          } else {
            msgSpan.textContent = msgKey("studioNoGpuBanner");
          }
        }

        let switchBtn = banner.querySelector(".studio-switch-gpu-btn");
        if (otherGpu) {
          if (!switchBtn) {
            switchBtn = el("button", { class: "btn btn-primary btn-sm studio-switch-gpu-btn", type: "button" });
            switchBtn.addEventListener("click", () => {
              const sid = switchBtn.dataset.targetSid;
              if (sid) selectSession(sid);
            });
            banner.append(switchBtn);
          }
          switchBtn.dataset.targetSid = otherGpu.id;
          switchBtn.textContent = tr(`切换到 ${displayGpuLabel(otherGpu)}`, `Switch to ${displayGpuLabel(otherGpu)}`);
        } else if (switchBtn) {
          switchBtn.remove();
        }
      }
    }

    // Hero Action Strip
    const sessPill = $("studio-session-pill");
    const sessText = $("studio-session-text");
    if (sessPill) {
      sessPill.className = `glass-badge ${runningGpu ? "badge-success" : runningAny ? "badge-info" : "badge-muted"}`;
    }
    if (sessText) {
      sessText.textContent = runningAny
        ? `${displayGpuLabel(cur)} · ${phaseLabel(cur.phase)}`
        : tr("无运行中实例", "No running instance");
    }

    const devMode = Boolean(state.capabilities && state.capabilities.dev_mode);
    const devBadge = $("studio-devmode-badge");
    if (devBadge) {
      devBadge.className = devMode ? "muted-label text-warning" : "muted-label";
      devBadge.textContent = devMode ? msgKey("studioDevModeOn") : msgKey("studioDevModeOff");
    }

    const restartBtn = $("btn-studio-restart");
    if (restartBtn) {
      restartBtn.disabled = !runningGpu || state.studio.restarting;
      setButtonLabel(
        restartBtn,
        state.studio.restarting ? tr("热重启中…", "Restarting...") : msgKey("hotRestartComfy")
      );
    }

    // Inline restart result chip inside .studio-strip-meta
    const restartResEl = $("studio-restart-result");
    if (restartResEl) {
      const msg = String(state.studio.restartResult || "").trim();
      restartResEl.textContent = msg;
      if (!msg) {
        restartResEl.className = "muted-label hidden";
      } else {
        const textTone = state.studio.restartResultTone === "success"
          ? " text-success"
          : state.studio.restartResultTone === "danger"
            ? " text-warning"
            : "";
        restartResEl.className = `muted-label num${textTone}`;
      }
    }

    const capsBtn = $("btn-studio-refresh-caps");
    if (capsBtn) capsBtn.disabled = !state.token;

    // Live Runtime Log Console controls
    document.querySelectorAll("[data-log-source]").forEach((btn) => {
      const active = btn.dataset.logSource === state.studio.logSource;
      btn.classList.toggle("active", active);
      btn.setAttribute("aria-selected", active ? "true" : "false");
    });
    const tailSel = $("studio-log-tail");
    if (tailSel && document.activeElement !== tailSel) {
      tailSel.value = String(state.studio.logTail);
    }
    const autoChk = $("chk-studio-log-autopoll");
    if (autoChk) {
      autoChk.checked = Boolean(state.studio.logAutoPoll);
      autoChk.disabled = !runningAny;
    }
    const liveDot = $("studio-log-live-dot");
    if (liveDot) {
      liveDot.classList.toggle("hidden", !(state.studio.logAutoPoll && Boolean(state.studio.logPollActive)));
    }
    const logRefreshBtn = $("btn-studio-log-refresh");
    if (logRefreshBtn) logRefreshBtn.disabled = !runningAny || state.studio.logLoading;
    const logCopyBtn = $("btn-studio-log-copy");
    if (logCopyBtn) logCopyBtn.disabled = !state.studio.logText;
    renderStudioLogs();

    // Node / Core Hot-Sync Panel
    const syncMode = state.studio.syncMode || "node";
    document.querySelectorAll("[data-sync-mode]").forEach((btn) => {
      const active = btn.dataset.syncMode === syncMode;
      btn.classList.toggle("active", active);
      btn.setAttribute("aria-selected", active ? "true" : "false");
    });
    const coreLock = $("tab-sync-core-lock");
    if (coreLock) coreLock.classList.toggle("hidden", devMode);

    const nodeWrap = $("studio-sync-node-wrap");
    if (nodeWrap) nodeWrap.classList.toggle("hidden", syncMode !== "node");

    const coreNotice = $("studio-sync-core-notice");
    if (coreNotice) {
      coreNotice.className = `notice-banner ${devMode ? "notice-warning" : "notice-danger"}${syncMode !== "core" ? " hidden" : ""}`;
      coreNotice.textContent = devMode
        ? tr(
          "开发模式：文件将直接写入 ComfyUI 核心目录（每批最多 30 个，自动分片）。",
          "Dev mode: files patch the ComfyUI core directory (max 30 per batch, auto-chunked)."
        )
        : tr(
          "核心热同步已锁定，请以 --dev-mode 启动控制端，或切回「自定义节点」。",
          "Core sync is locked. Start the controller with --dev-mode or use Custom Node mode."
        );
    }

    const delChk = $("chk-studio-sync-delete");
    const contentArea = $("studio-sync-file-content");
    if (contentArea && delChk) {
      contentArea.disabled = Boolean(delChk.checked);
    }

    const queue = state.studio.syncQueue || [];
    const queueCount = $("studio-sync-queue-count");
    if (queueCount) queueCount.textContent = String(queue.length);

    const totalBytes = queue.length ? computeSyncPayloadBytes(queue, true) : 0;
    const chunkPreview = queue.length ? buildSyncChunks(queue, syncMode) : { ok: true, chunks: [] };
    const queueSize = $("studio-sync-queue-size");
    if (queueSize) {
      if (!queue.length) {
        queueSize.textContent = "0 B";
      } else if (chunkPreview.ok && chunkPreview.chunks.length > 1) {
        queueSize.textContent = tr(
          `${formatBytes(totalBytes)} · 自动分 ${chunkPreview.chunks.length} 批`,
          `${formatBytes(totalBytes)} · ${chunkPreview.chunks.length} batches`
        );
      } else {
        queueSize.textContent = formatBytes(totalBytes);
      }
    }

    const queueList = $("studio-sync-queue-list");
    if (queueList) {
      clearEl(queueList);
      if (!queue.length) {
        queueList.append(el("p", { class: "muted-text" }, tr(
          "队列为空。",
          "No staged files."
        )));
      } else {
        queue.forEach((item, idx) => {
          const itemSize = item.delete ? tr("删除远端文件", "Delete remote file") : formatBytes(utf8ByteLength(item.content || ""));
          const opPill = el(
            "span",
            {
              class: `sync-op-pill ${item.delete ? "sync-op-delete" : "sync-op-write"}`,
              dataset: { op: item.delete ? "delete" : "write" },
            },
            item.delete ? "DELETE" : "WRITE"
          );
          const rmBtn = el("button", { class: "btn btn-secondary btn-sm", type: "button", "aria-label": tr("移除", "Remove") }, "×");
          rmBtn.disabled = state.studio.syncing;
          rmBtn.addEventListener("click", () => {
            state.studio.syncQueue.splice(idx, 1);
            renderStudio();
          });
          queueList.append(el("div", { class: "list-row" }, [
            el("div", { class: "list-row-main" }, [
              el("div", { class: "list-row-title mono-text" }, item.path),
              el("div", { class: "list-row-sub" }, itemSize),
            ]),
            el("div", { class: "list-row-actions" }, [opPill, rmBtn]),
          ]));
        });
      }
    }

    const pushBtn = $("btn-studio-sync-push");
    if (pushBtn) {
      const coreBlocked = syncMode === "core" && !devMode;
      pushBtn.disabled = !runningGpu || state.studio.syncing || queue.length === 0 || coreBlocked;
      pushBtn.textContent = state.studio.syncing
        ? tr("推送中…", "Pushing...")
        : tr(`推送热同步 (${queue.length})`, `Push Hot-Sync (${queue.length})`);
    }
    const clearQueueBtn = $("btn-studio-sync-clear");
    if (clearQueueBtn) clearQueueBtn.disabled = queue.length === 0 || state.studio.syncing;
    setStatusBanner("studio-sync-result", state.studio.syncResult, state.studio.syncResultTone);

    // Runtime Pip Installer Panel (<pre id="studio-pip-result" class="glass-terminal mono-text">)
    const pipBtn = $("btn-studio-pip-install");
    if (pipBtn) {
      pipBtn.disabled = !runningGpu || state.studio.pipRunning;
      pipBtn.textContent = state.studio.pipRunning ? tr("安装中…", "Installing...") : msgKey("studioPipInstallBtn");
    }
    const pipResPre = $("studio-pip-result");
    if (pipResPre) {
      const pipMsg = String(state.studio.pipResult || "").trim();
      pipResPre.classList.toggle("hidden", !pipMsg);
      pipResPre.textContent = pipMsg;
      pipResPre.dataset.tone = state.studio.pipResultTone || "info";
    }

    // ComfyUI API Proxy Explorer
    const methodSel = $("studio-proxy-method");
    const curMethod = (methodSel ? methodSel.value : "GET").toUpperCase();
    const bodyWrap = $("studio-proxy-body-wrap");
    if (bodyWrap) bodyWrap.classList.toggle("hidden", curMethod === "GET");

    const proxySendBtn = $("btn-studio-proxy-send");
    if (proxySendBtn) {
      proxySendBtn.disabled = !runningGpu || state.studio.proxyRunning;
      setButtonLabel(
        proxySendBtn,
        state.studio.proxyRunning ? tr("请求中…", "Sending...") : msgKey("studioProxySend")
      );
    }

    const statusBadge = $("studio-proxy-status-badge");
    if (statusBadge) {
      const st = state.studio.proxyStatus;
      if (st === null || st === undefined) {
        statusBadge.textContent = "—";
        statusBadge.className = "glass-badge badge-muted tabular-nums";
      } else if (st >= 200 && st < 300) {
        statusBadge.textContent = `HTTP ${st}`;
        statusBadge.className = "glass-badge badge-success tabular-nums";
      } else if (st >= 300 && st < 400) {
        statusBadge.textContent = `HTTP ${st}`;
        statusBadge.className = "glass-badge badge-warning tabular-nums";
      } else {
        statusBadge.textContent = st > 0 ? `HTTP ${st}` : tr("失败", "Error");
        statusBadge.className = "glass-badge badge-danger tabular-nums";
      }
    }

    const latencyEl = $("studio-proxy-latency");
    if (latencyEl) {
      latencyEl.textContent = state.studio.proxyLatencyMs !== null ? `${state.studio.proxyLatencyMs} ms` : "";
    }

    const copyProxyBtn = $("btn-studio-proxy-copy");
    if (copyProxyBtn) copyProxyBtn.disabled = !state.studio.proxyOutput;

    const proxyOut = $("studio-proxy-output");
    if (proxyOut) {
      proxyOut.textContent = state.studio.proxyOutput || tr(
        "选择预设端点或输入 API 路径后发送。",
        "Pick a preset or enter an API path, then send."
      );
    }
  }

  // ==================== View 7: Events & Feedback ====================

  async function refreshEvents(silent = false) {
    if (!state.token) return;
    const myEpoch = connectionEpoch;
    const mySeq = ++eventsRefreshSeq;
    try {
      const data = await apiFetch("GET", `/v1/events?limit=${state.eventsLimit}`);
      if (myEpoch !== connectionEpoch || mySeq !== eventsRefreshSeq) return;
      state.events = Array.isArray(data.items) ? data.items : [];
      invalidateSections(["dashboard", "logs"]);
      if (!silent) showToast(tr("日志已刷新", "Logs updated."), "success");
    } catch (err) {
      if (myEpoch !== connectionEpoch || mySeq !== eventsRefreshSeq || (err instanceof ApiError && err.code === "aborted")) return;
      if (!silent) showToast(formatApiError(err), "error");
    }
  }

  function openRawLogModal(ev) {
    const pretty = JSON.stringify(ev, null, 2);
    state.activeRawLogText = pretty;
    const titleEl = $("raw-log-title");
    const subEl = $("raw-log-subtitle");
    const preEl = $("raw-log-pre");
    const modal = $("raw-log-modal");
    if (titleEl) titleEl.textContent = `${eventTitle(ev.event)} (${ev.event || "event"})`;
    if (subEl) subEl.textContent = String(ev.at || "").replace("T", " ").replace("+00:00", "");
    if (preEl) preEl.textContent = pretty;
    if (modal) modal.classList.remove("hidden");
  }

  function closeRawLogModal() {
    const modal = $("raw-log-modal");
    if (modal) modal.classList.add("hidden");
  }

  function classifyEventSeverity(ev) {
    const soft = isSoftEventNotice(ev.error) || isSoftEventNotice(ev.detail);
    const name = String(ev.event || "").toLowerCase();
    if ((ev.error && !soft) || name.endsWith("_failed") || name.includes("error")) return "error";
    if (name.includes("stopping") || name.includes("release_pending") || name.includes("warn") || name.includes("uninstalled")) return "warn";
    if (
      name.endsWith("_running")
      || name.endsWith("_succeeded")
      || name.endsWith("_installed")
      || name.endsWith("_updated")
      || name.endsWith("_restarted")
      || name.endsWith("_synced")
      || name.endsWith("_stopped")
      || name === "feedback"
    ) return "success";
    return "info";
  }

  function eventMatchesCategory(ev, filter) {
    if (!filter || filter === "all") return true;
    const name = String(ev.event || "").toLowerCase();
    if (filter === "errors") {
      const sev = classifyEventSeverity(ev);
      return sev === "error" || sev === "warn";
    }
    if (filter === "downloads") return name.startsWith("download_");
    if (filter === "sessions") return name.startsWith("session_") || name.startsWith("comfy_");
    if (filter === "plugins") return name.startsWith("plugin_");
    return true;
  }

  function eventMatchesQuery(ev, queryLower) {
    if (!queryLower) return true;
    const hay = [
      ev.event,
      eventTitle(ev.event),
      ev.detail,
      ev.detail ? detailLabel(ev.detail) : "",
      ev.gpu,
      ev.error,
      ev.plugin_id,
      ev.node,
      ev.target,
      ev.source,
      ev.session_id,
      ev.at,
    ].filter(Boolean).join(" ").toLowerCase();
    if (hay.includes(queryLower)) return true;
    try {
      return JSON.stringify(ev).toLowerCase().includes(queryLower);
    } catch {
      return false;
    }
  }

  function renderDashRecentEvents() {
    ensureAdvancedState();
    const cutoff = state.logsClearedBefore || "";
    const allEvents = Array.isArray(state.events) ? state.events : [];
    const visible = cutoff ? allEvents.filter((ev) => String(ev.at || "") > cutoff) : allEvents;
    const mini = $("dash-events-list");
    if (!mini) return;
    clearEl(mini);
    const recent = [...visible].reverse().slice(0, 5);
    if (!recent.length) {
      mini.append(el("p", { class: "muted-text" }, tr("暂无动态记录", "No activity yet.")));
      return;
    }
    recent.forEach((ev) => {
      const sev = classifyEventSeverity(ev);
      const timeShort = String(ev.at || "").replace("T", " ").replace("+00:00", "").slice(11, 19);
      const row = el("div", {
        class: "list-row list-row-clickable event-row",
        dataset: { severity: sev },
        role: "button",
        tabindex: "0",
      }, [
        el("div", { class: "list-row-main" }, [
          el("div", { class: "list-row-title" }, `${eventTitle(ev.event)}${ev.detail ? ` · ${detailLabel(ev.detail)}` : ""}`),
        ]),
        el("span", { class: "muted-label mono-text tabular-nums" }, timeShort),
      ]);
      row.addEventListener("click", () => openRawLogModal(ev));
      row.addEventListener("keydown", (e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          openRawLogModal(ev);
        }
      });
      mini.append(row);
    });
  }

  function renderEvents() {
    ensureAdvancedState();
    const cutoff = state.logsClearedBefore || "";
    const allEvents = Array.isArray(state.events) ? state.events : [];
    const visible = cutoff ? allEvents.filter((ev) => String(ev.at || "") > cutoff) : allEvents;

    const restoreBtn = $("btn-restore-logs-local");
    if (restoreBtn) restoreBtn.classList.toggle("hidden", !cutoff);

    document.querySelectorAll("[data-event-filter]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.eventFilter === state.eventsFilter);
    });

    if (state.section === "dashboard") {
      renderDashRecentEvents();
    } else {
      dirtySections.add("dashboard");
    }

    // Apply live search + category filter
    const queryLower = (state.eventsSearch || "").trim().toLowerCase();
    const filtered = visible.filter((ev) => eventMatchesCategory(ev, state.eventsFilter) && eventMatchesQuery(ev, queryLower));

    const totalCountEl = $("events-total-count");
    if (totalCountEl) {
      const isFiltered = state.eventsFilter !== "all" || Boolean(queryLower);
      totalCountEl.textContent = isFiltered ? `${filtered.length} / ${visible.length}` : String(visible.length);
    }

    const full = $("events-full-list");
    if (!full) return;
    clearEl(full);

    const list = [...filtered].reverse().slice(0, Math.max(150, state.eventsLimit || 250));
    if (!list.length) {
      full.append(el("p", { class: "muted-text" }, visible.length
        ? tr("没有匹配当前筛选条件的日志记录。", "No events match the current filter.")
        : tr("当前没有可显示的日志。", "No logs to display.")));
      return;
    }

    list.forEach((ev) => {
      const soft = isSoftEventNotice(ev.error) || isSoftEventNotice(ev.detail);
      const hasErr = Boolean(ev.error && !soft);
      const sev = classifyEventSeverity(ev);

      const mainChildren = [
        el("div", { class: "row-between" }, [
          el("strong", {}, eventTitle(ev.event)),
          el("span", { class: "muted-label mono-text tabular-nums" }, String(ev.at || "").replace("T", " ").replace("+00:00", "")),
        ]),
      ];

      const meta = [
        ev.detail ? detailLabel(ev.detail) : null,
        ev.gpu || null,
        ev.plugin_id ? `plugin:${ev.plugin_id}` : null,
        ev.node ? `node:${ev.node}` : null,
        ev.target ? `target:${ev.target}` : null,
        ev.progress != null ? `${ev.progress}%` : null,
      ].filter(Boolean).join(" · ");

      if (meta) mainChildren.push(el("div", { class: "list-row-sub" }, meta));
      if (soft) mainChildren.push(el("div", { class: "list-row-sub text-info" }, detailLabel(ev.detail || "waiting_public_tunnel")));
      if (hasErr) mainChildren.push(el("div", { class: "list-row-sub text-warning" }, friendlyError(ev.detail, ev.error)));
      const row = el("div", {
        class: `list-row list-row-clickable event-row${hasErr ? " list-row-soft-warn" : soft ? " list-row-soft-info" : ""}`,
        dataset: { severity: sev },
        role: "button",
        tabindex: "0",
        title: tr("查看原始 JSON", "View raw JSON"),
      }, [el("div", { class: "list-row-main" }, mainChildren)]);
      row.addEventListener("click", () => openRawLogModal(ev));
      row.addEventListener("keydown", (e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          openRawLogModal(ev);
        }
      });
      full.append(row);
    });
  }

  async function submitFeedback() {
    ensureAdvancedState();
    const textInp = $("fb-text");
    const catInp = $("fb-category");
    const text = textInp ? textInp.value.trim() : "";
    const category = (catInp ? catInp.value.trim() : "") || "general";
    if (!text) {
      showToast(tr("请输入反馈内容", "Please enter your message."), "warning");
      if (textInp) textInp.focus();
      return;
    }
    if (!SLUG_REGEX.test(category)) return;
    const myEpoch = connectionEpoch;
    try {
      const res = await apiFetch("POST", "/v1/feedback", { text, category });
      if (myEpoch !== connectionEpoch) return;
      state.archiveReceipts.unshift({
        id: res.id,
        state: res.state || "queued_for_drive",
        saved_at: null,
        category,
        preview: text.slice(0, 60),
      });
      if (textInp) textInp.value = "";
      invalidateSections(["logs"]);
      showToast(tr("反馈已发送，正在归档到网盘日志目录", "Feedback sent; archiving to Drive logs folder."), "success");
      startArchivePolling();
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
    }
  }

  function stopArchivePolling() {
    clearTimeout(state.archivePollTimer);
    state.archivePollTimer = null;
  }

  function startArchivePolling() {
    stopArchivePolling();
    const myEpoch = connectionEpoch;
    let rounds = 0;
    const schedule = () => {
      const pending = (state.archiveReceipts || []).filter((r) => r.state !== "saved_to_drive");
      if (!pending.length || rounds >= 25 || !state.token || state.pollHaltedAuth || myEpoch !== connectionEpoch) {
        stopArchivePolling();
        return;
      }
      state.archivePollTimer = setTimeout(async () => {
        state.archivePollTimer = null;
        if (document.hidden) {
          schedule();
          return;
        }
        rounds += 1;
        const currentPending = (state.archiveReceipts || []).filter((r) => r.state !== "saved_to_drive");
        if (!currentPending.length || rounds > 25 || !state.token || state.pollHaltedAuth || myEpoch !== connectionEpoch) {
          return;
        }
        for (const rec of currentPending) {
          if (myEpoch !== connectionEpoch || !state.token || state.pollHaltedAuth) return;
          try {
            const res = await apiFetch("GET", `/v1/archives/${encodeURIComponent(rec.id)}`);
            if (myEpoch !== connectionEpoch) return;
            rec.state = res.state || rec.state;
            rec.saved_at = res.saved_at || null;
          } catch (err) {
            if (err instanceof ApiError && err.code === "aborted") return;
            if (err instanceof ApiError && (err.status === 401 || err.code === "unauthorized")) {
              stopArchivePolling();
              return;
            }
          }
        }
        if (myEpoch !== connectionEpoch) return;
        if (state.section === "logs") renderReceipts();
        else dirtySections.add("logs");
        schedule();
      }, 4000);
    };
    schedule();
  }

  function renderReceipts() {
    ensureAdvancedState();
    const pending = (state.snapshot && state.snapshot.archive_pending) || 0;
    const badge = $("logs-archive-badge");
    if (badge) {
      badge.textContent = pending > 0 ? tr(`待同步 ${pending}`, `Syncing ${pending}`) : tr("已同步", "Synced");
      badge.className = `glass-badge ${pending > 0 ? "badge-warning" : "badge-success"}`;
    }

    const list = $("archive-receipts-list");
    if (!list) return;
    clearEl(list);
    if (!state.archiveReceipts.length) {
      list.append(el("p", { class: "muted-text" }, tr("暂无发送记录", "No feedback sent yet.")));
      return;
    }

    state.archiveReceipts.forEach((r) => {
      const saved = r.state === "saved_to_drive";
      list.append(el("div", { class: "list-row", dataset: { severity: saved ? "success" : "warn" } }, [
        el("div", { class: "list-row-main" }, [
          el("div", { class: "list-row-title" }, `[${r.category}] ${r.preview || String(r.id || "").slice(0, 10)}`),
          el(
            "div",
            { class: `list-row-sub ${saved ? "text-success" : "text-warning"}` },
            saved
              ? tr(`已同步至网盘 · ${r.saved_at || ""}`, `Saved to Drive · ${r.saved_at || ""}`)
              : tr("等待同步网盘…", "Queued for Drive sync...")
          ),
        ]),
      ]));
    });
  }

  // ==================== View 8: Settings & Auth ====================

  function openSafeHttpsUrl(rawUrl) {
    if (!rawUrl) return false;
    try {
      const parsed = new URL(String(rawUrl));
      if (parsed.protocol !== "https:") return false;
      window.open(parsed.href, "_blank", "noopener,noreferrer");
      return true;
    } catch {
      return false;
    }
  }

  async function beginOAuth() {
    if (hasAnyActiveSession()) {
      showToast(tr("请先停止运行中的实例再切换账号", "Stop active instances before changing Google account."), "warning");
      return;
    }
    const myEpoch = connectionEpoch;
    try {
      const res = await apiFetch("POST", "/v1/google/login");
      if (myEpoch !== connectionEpoch) return;
      state.loginFlow = { id: res.id, step: res.step || "drive", driveUrl: res.url, colabUrl: null };
      invalidateSections(["settings"]);
      if (res.url && !openSafeHttpsUrl(res.url)) {
        showToast(tr("授权链接不是安全的 HTTPS 地址，已拦截打开", "Blocked non-HTTPS authorization URL."), "error");
      }
      startLoginPolling();
    } catch (err) {
      if (isAbortedError(err, myEpoch)) return;
      showToast(formatApiError(err), "error");
    }
  }

  function stopLoginPolling() {
    clearTimeout(state.loginPollTimer);
    state.loginPollTimer = null;
  }

  function startLoginPolling() {
    stopLoginPolling();
    const myEpoch = connectionEpoch;
    const schedule = () => {
      if (myEpoch !== connectionEpoch || !state.token || !state.loginFlow || state.loginFlow.step !== "drive") {
        stopLoginPolling();
        return;
      }
      state.loginPollTimer = setTimeout(async () => {
        state.loginPollTimer = null;
        if (myEpoch !== connectionEpoch || !state.token || !state.loginFlow || state.loginFlow.step !== "drive") {
          return;
        }
        const keepGoing = await pollOAuthOnce(true);
        if (keepGoing && myEpoch === connectionEpoch && state.token && state.loginFlow && state.loginFlow.step === "drive") {
          schedule();
        }
      }, 2400);
    };
    schedule();
  }

  async function pollOAuthOnce(silent = false) {
    if (!state.loginFlow) return false;
    const flowId = state.loginFlow.id;
    const myEpoch = connectionEpoch;
    try {
      const res = await apiFetch("GET", `/v1/google/login/${encodeURIComponent(flowId)}`);
      if (myEpoch !== connectionEpoch || !state.loginFlow || state.loginFlow.id !== flowId) return false;
      state.loginFlow.step = res.step || "drive";
      if (res.step === "colab") {
        state.loginFlow.colabUrl = res.url || null;
        stopLoginPolling();
        showToast(tr("Drive 授权完成，请继续第 2 步 Colab 授权", "Drive authorized. Continue with step 2 (Colab)."), "success");
        invalidateSections(["settings"]);
        return false;
      }
      invalidateSections(["settings"]);
      return state.loginFlow.step === "drive";
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return false;
      stopLoginPolling();
      if (!silent) showToast(formatApiError(err), "error");
      return false;
    }
  }

  async function submitDriveCallback() {
    if (!state.loginFlow) return;
    const cbInp = $("input-oauth-callback-url");
    const callbackUrl = cbInp ? cbInp.value.trim() : "";
    if (callbackUrl.length < 8) {
      showToast(tr("请从浏览器地址栏复制并粘贴完整回调链接", "Paste the full callback URL from your browser address bar."), "warning");
      if (cbInp) cbInp.focus();
      return;
    }
    const flowId = state.loginFlow.id;
    const myEpoch = connectionEpoch;
    try {
      const res = await apiFetch(
        "POST",
        `/v1/google/login/${encodeURIComponent(flowId)}/drive-callback`,
        { callback_url: callbackUrl }
      );
      if (myEpoch !== connectionEpoch || !state.loginFlow || state.loginFlow.id !== flowId) return;
      state.loginFlow.step = res.step || "colab";
      if (res.step === "colab") {
        state.loginFlow.colabUrl = res.url || null;
        stopLoginPolling();
        if (cbInp) cbInp.value = "";
        showToast(tr("Drive 授权完成，请继续第 2 步 Colab 授权", "Drive authorized. Continue with step 2 (Colab)."), "success");
        if (res.url) openSafeHttpsUrl(res.url);
      }
      invalidateSections(["settings"]);
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
    }
  }

  async function completeOAuth() {
    if (!state.loginFlow) return;
    const codeInp = $("input-oauth-code");
    const code = codeInp ? codeInp.value.trim() : "";
    if (code.length < 8) {
      showToast(tr("请粘贴授权码", "Please paste the authorization code."), "warning");
      if (codeInp) codeInp.focus();
      return;
    }
    const flowId = state.loginFlow.id;
    const myEpoch = connectionEpoch;
    try {
      const accounts = await apiFetch(
        "POST",
        `/v1/google/login/${encodeURIComponent(flowId)}/complete`,
        { code }
      );
      if (myEpoch !== connectionEpoch) return;
      stopLoginPolling();
      stateSyncSeq += 1;
      state.loginFlow = null;
      state.preflight = null;
      state.snapshot.google = accounts;
      if (codeInp) codeInp.value = "";
      renderAll();
      showToast(tr("Google 双步授权已完成", "Google authorization completed."), "success");
      refreshState(true);
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
    }
  }

  async function saveSecrets(patch) {
    for (const [k, v] of Object.entries(patch || {})) {
      if (v !== null && (typeof v !== "string" || !/^[\x21-\x7e]+$/.test(v))) {
        showToast(tr(`${k} 不能包含空格或非法字符`, `${k} cannot contain spaces or non-ASCII characters.`), "error");
        return;
      }
    }
    const myEpoch = connectionEpoch;
    try {
      const secrets = await apiFetch("PUT", "/v1/secrets", patch);
      if (myEpoch !== connectionEpoch) return;
      stateSyncSeq += 1;
      state.snapshot.secrets_configured = secrets;
      renderAll();
      showToast(tr("密钥已更新", "Credentials updated."), "success");
    } catch (err) {
      if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
      showToast(formatApiError(err), "error");
    }
  }

  function updateOriginWarning(rawOrigin) {
    const warnBox = $("conn-origin-warning");
    if (!warnBox) return;
    let parsedOrigin = "";
    try {
      parsedOrigin = validateOrigin(rawOrigin);
    } catch {
      parsedOrigin = "";
    }
    const msg = crossOriginWarningText(parsedOrigin);
    warnBox.classList.toggle("hidden", !msg);
    warnBox.textContent = msg;
  }

  function renderSettings() {
    ensureAdvancedState();
    const urlInp = $("input-server-url");
    if (urlInp && document.activeElement !== urlInp) {
      urlInp.value = state.serverOrigin || "";
    }
    updateOriginWarning(urlInp ? urlInp.value : state.serverOrigin);
    const tokenInp = $("input-pairing-token");
    const toggleVisBtn = $("btn-toggle-token-vis");
    if (tokenInp && toggleVisBtn) {
      toggleVisBtn.textContent = tokenInp.type === "text" ? msgKey("hide") : msgKey("show");
    }
    const sessChk = $("chk-session-storage");
    if (sessChk) sessChk.checked = Boolean(state.rememberInSession);

    const clearTokBtn = $("btn-clear-token");
    if (clearTokBtn) clearTokBtn.classList.toggle("hidden", !state.token);

    const connErr = $("conn-error-box");
    if (connErr) {
      connErr.classList.toggle("hidden", !state.connectionError);
      connErr.textContent = state.connectionError || "";
    }

    const google = (state.snapshot && state.snapshot.google) || {};
    const driveLinked = Boolean(google.drive);
    const colabLinked = Boolean(google.colab);

    const driveEmail = $("oauth-drive-email");
    if (driveEmail) driveEmail.textContent = google.drive || tr("未授权", "Not linked");
    const colabEmail = $("oauth-colab-email");
    if (colabEmail) colabEmail.textContent = google.colab || tr("未授权", "Not linked");

    // 2-step OAuth stepper state
    const step1 = $("oauth-step-1");
    const step2 = $("oauth-step-2");
    if (state.loginFlow) {
      const onColab = state.loginFlow.step === "colab";
      if (step1) step1.dataset.stepState = onColab ? "done" : "active";
      if (step2) step2.dataset.stepState = onColab ? "active" : "pending";
    } else {
      if (step1) step1.dataset.stepState = driveLinked ? "done" : "pending";
      if (step2) step2.dataset.stepState = colabLinked ? "done" : (driveLinked ? "active" : "pending");
    }

    const locked = hasAnyActiveSession();
    const lockBanner = $("oauth-active-lock");
    if (lockBanner) lockBanner.classList.toggle("hidden", !locked);
    const beginBtn = $("btn-begin-oauth");
    if (beginBtn) beginBtn.disabled = !state.token || locked;
    const startWrap = $("oauth-start-wrap");
    if (startWrap) startWrap.classList.toggle("hidden", Boolean(state.loginFlow));
    const flowPanel = $("oauth-flow-panel");
    if (flowPanel) flowPanel.classList.toggle("hidden", !state.loginFlow);

    if (state.loginFlow) {
      const desc = $("oauth-step-desc");
      if (desc) {
        desc.textContent = state.loginFlow.step === "colab"
          ? tr("第 2 步：打开 Colab 授权页面，复制授权码并粘贴到下方提交。", "Step 2: Open the Colab auth page, copy the code, and paste it below.")
          : tr("第 1 步：在浏览器中完成 Google Drive 授权。若远程连接导致跳转 127.0.0.1 打不开，直接复制地址栏链接粘贴到下方提交即可。", "Step 1: Complete Google Drive authorization in the browser. If 127.0.0.1 cannot be reached on this device, paste the callback URL below.");
      }
      const cbWrap = $("oauth-drive-callback-wrap");
      if (cbWrap) cbWrap.classList.toggle("hidden", state.loginFlow.step !== "drive");
      const codeWrap = $("oauth-code-wrap");
      if (codeWrap) codeWrap.classList.toggle("hidden", state.loginFlow.step !== "colab");
    }

    const sec = (state.snapshot && state.snapshot.secrets_configured) || {};
    const cStatus = $("sec-civitai-status");
    if (cStatus) {
      cStatus.textContent = sec.civitai_key ? tr("已保存", "Saved") : tr("未配置", "Not set");
      cStatus.className = `glass-badge ${sec.civitai_key ? "badge-success" : "badge-muted"}`;
    }
    const hStatus = $("sec-hf-status");
    if (hStatus) {
      hStatus.textContent = sec.huggingface_token ? tr("已保存", "Saved") : tr("未配置", "Not set");
      hStatus.className = `glass-badge ${sec.huggingface_token ? "badge-success" : "badge-muted"}`;
    }
  }

  // ==================== Global Command Palette (⌘K / Ctrl+K) & Mobile More Sheet ====================

  function buildCommandItems() {
    const items = [];
    const navSpecs = [
      { id: "dashboard", zh: "实例与启动", en: "Instances & Launch", kw: "dashboard home start gpu cpu", key: "1", icon: "gpu" },
      { id: "workbench", zh: "ComfyUI 画布", en: "ComfyUI Canvas", kw: "workbench canvas comfyui iframe", key: "2", icon: "layers" },
      { id: "mappings", zh: "网盘目录", en: "Drive Folders", kw: "mappings drive folders preflight", key: "3", icon: "folder" },
      { id: "downloads", zh: "模型下载", en: "Model Downloads", kw: "downloads civitai huggingface lora model", key: "4", icon: "download" },
      { id: "plugins", zh: "插件中心", en: "Plugin Center", kw: "plugins manifest install deploy workflow", key: "5", icon: "plug" },
      { id: "studio", zh: "热重载开发台", en: "Hot-Reload Studio", kw: "studio restart logs sync pip proxy dev", key: "6", icon: "terminal" },
      { id: "logs", zh: "日志与反馈", en: "Logs & Feedback", kw: "logs events feedback archive", key: "7", icon: "file" },
      { id: "settings", zh: "设置与授权", en: "Settings & Auth", kw: "settings token oauth secrets theme lang", key: "8", icon: "sliders" },
    ];

    navSpecs.forEach((v) => {
      items.push({
        id: `nav-${v.id}`,
        group: tr("页面导航", "Navigation"),
        title: tr(v.zh, v.en),
        subtitle: "",
        shortcut: v.key,
        keywords: `${v.zh} ${v.en} ${v.kw}`,
        icon: v.icon,
        run: () => switchSection(v.id),
      });
    });

    // Active & recent sessions
    const sessions = (state.snapshot && state.snapshot.sessions) || [];
    const curId = activeSession().id;
    sessions.forEach((s) => {
      const label = displayGpuLabel(s);
      const isCur = s.id === curId;
      items.push({
        id: `sess-${s.id}`,
        group: tr("切换实例", "Instances"),
        title: `${label} · ${phaseLabel(s.phase)}`,
        subtitle: isCur ? tr("当前已选中", "Currently selected") : tr("点击切换到此实例", "Click to switch to this instance"),
        shortcut: isCur ? "●" : "",
        keywords: `session instance switch ${s.gpu || ""} ${s.gpu_name || ""} ${s.phase || ""}`,
        icon: isCpuMode(s) ? "cpu" : "gpu",
        run: () => {
          selectSession(s.id);
          showToast(tr(`已切换至 ${label}`, `Switched to ${label}`), "info");
        },
      });
    });

    // Quick Actions
    const gpuSess = getRunningGpuSession();
    if (gpuSess) {
      items.push({
        id: "act-hot-restart",
        group: tr("快捷操作", "Quick Actions"),
        title: tr("热重启 ComfyUI", "Hot-Restart ComfyUI"),
        subtitle: tr(`立即重启 ${displayGpuLabel(gpuSess)} 上的 ComfyUI 进程`, `Restart ComfyUI on ${displayGpuLabel(gpuSess)}`),
        shortcut: "",
        keywords: "hot restart comfyui reload studio gpu",
        icon: "zap",
        run: () => hotRestartComfy(gpuSess.id),
      });
    }

    if (canLaunchSession()) {
      items.push({
        id: "act-launch-cpu",
        group: tr("快捷操作", "Quick Actions"),
        title: tr("启动 CPU 无卡下载模式", "Launch CPU Download Mode"),
        subtitle: tr("低成本高速直写模型到 Google Drive", "Low-cost fast runtime for downloading models to Drive"),
        shortcut: "",
        keywords: "cpu download mode launch start instance",
        icon: "cpu",
        run: () => {
          state.selectedGpu = "CPU";
          switchSection("dashboard");
          if (typeof startSession === "function") startSession();
        },
      });
    }

    if (state.token) {
      items.push({
        id: "act-refresh",
        group: tr("快捷操作", "Quick Actions"),
        title: tr("刷新全局状态", "Refresh Status"),
        subtitle: tr("立即与控制端同步实例、余额与任务进度", "Sync sessions, balance, and tasks with controller"),
        shortcut: "R",
        keywords: "refresh sync reload state status",
        icon: "refresh",
        run: () => refreshState(false),
      });

      items.push({
        id: "act-preflight",
        group: tr("快捷操作", "Quick Actions"),
        title: tr("执行网盘目录自检", "Run Drive Preflight"),
        subtitle: tr("检查所有已映射 Google Drive 目录的可读写权限", "Verify read/write permissions across mapped Drive folders"),
        shortcut: "",
        keywords: "preflight drive check folders verify",
        icon: "check",
        run: () => {
          if (typeof runPreflight === "function") runPreflight();
        },
      });
    }

    const themeOrder = ["autumn-techo", "obsidian-luxe", "peach-souffle"];
    const nextTheme = themeOrder[(themeOrder.indexOf(state.theme) + 1) % themeOrder.length];
    const nextThemeTitle = nextTheme === "autumn-techo"
      ? tr("切换到秋池手帐主题", "Switch to Autumn Techo Theme")
      : nextTheme === "peach-souffle"
        ? tr("切换到浅色主题", "Switch to Light Theme")
        : tr("切换到深色主题", "Switch to Dark Theme");
    const nextThemeToast = nextTheme === "autumn-techo"
      ? tr("已切换为秋池手帐主题", "Switched to Autumn Techo theme.")
      : nextTheme === "peach-souffle"
        ? tr("已切换为浅色主题", "Switched to Light theme.")
        : tr("已切换为深色主题", "Switched to Dark theme.");
    items.push({
      id: "act-toggle-theme",
      group: tr("偏好设置", "Preferences"),
      title: nextThemeTitle,
      subtitle: tr("秋池 · 手帐 / 深色 · 石墨 / 浅色 · 纸白", "Autumn · Techo / Dark · Graphite / Light · Paper"),
      shortcut: "",
      keywords: "theme autumn techo pond dark light graphite paper appearance 主题 秋池 手帐 深色 浅色",
      icon: "sparkles",
      run: () => {
        applyTheme(nextTheme);
        showToast(nextThemeToast, "info");
      },
    });

    const nextLang = state.lang === "zh" ? "en" : "zh";
    items.push({
      id: "act-toggle-lang",
      group: tr("偏好设置", "Preferences"),
      title: nextLang === "en" ? "Switch Language to English" : "切换界面语言为简体中文",
      subtitle: tr("即时切换中英文界面", "Switch UI language between Chinese and English"),
      shortcut: "",
      keywords: "language lang zh en chinese english 中文 英文",
      icon: "code",
      run: () => {
        applyLanguage(nextLang);
        showToast(nextLang === "en" ? "Language switched to English." : "界面语言已切换为简体中文", "info");
      },
    });

    return items;
  }

  function renderCmdResults() {
    ensureAdvancedState();
    const listEl = $("cmd-results");
    if (!listEl) return;

    const query = (state.cmdQuery || "").trim().toLowerCase();
    const tokens = query ? query.split(/\s+/).filter(Boolean) : [];
    const all = buildCommandItems();
    const matched = tokens.length
      ? all.filter((item) => {
        const hay = `${item.group} ${item.title} ${item.subtitle} ${item.keywords}`.toLowerCase();
        return tokens.every((tok) => hay.includes(tok));
      })
      : all;

    state.cmdItems = matched;
    if (state.cmdActiveIdx >= matched.length) state.cmdActiveIdx = Math.max(0, matched.length - 1);
    if (state.cmdActiveIdx < 0) state.cmdActiveIdx = 0;

    clearEl(listEl);
    if (!matched.length) {
      listEl.append(el("div", { class: "cmd-empty" }, tr("未找到匹配的命令或页面。", "No matching commands found.")));
      return;
    }

    let lastGroup = "";
    matched.forEach((item, idx) => {
      if (item.group !== lastGroup) {
        lastGroup = item.group;
        listEl.append(el("div", { class: "cmd-group-label" }, item.group));
      }

      const isActive = idx === state.cmdActiveIdx;
      const mainBlock = el("div", { class: "cmd-item-main" }, [
        iconEl(item.icon || "search"),
        el("div", { class: "cmd-item-copy" }, [
          el("div", { class: "cmd-item-title" }, item.title),
          item.subtitle ? el("div", { class: "cmd-item-sub" }, item.subtitle) : null,
        ]),
      ]);

      const children = [mainBlock];
      if (item.shortcut) {
        children.push(el("kbd", { class: "kbd-chip" }, item.shortcut));
      }

      const btn = el("button", {
        type: "button",
        role: "option",
        class: `cmd-item${isActive ? " active" : ""}`,
        "aria-selected": isActive ? "true" : "false",
        dataset: { cmdIndex: String(idx) },
      }, children);

      btn.addEventListener("mouseenter", () => {
        if (state.cmdActiveIdx === idx) return;
        state.cmdActiveIdx = idx;
        updateCmdActiveSelection();
      });
      btn.addEventListener("click", () => executeCmdItem(idx));
      listEl.append(btn);
    });
  }

  function updateCmdActiveSelection() {
    const listEl = $("cmd-results");
    if (!listEl) return;
    listEl.querySelectorAll(".cmd-item").forEach((node) => {
      const idx = Number(node.dataset.cmdIndex);
      const active = idx === state.cmdActiveIdx;
      node.classList.toggle("active", active);
      node.setAttribute("aria-selected", active ? "true" : "false");
      if (active) node.scrollIntoView({ block: "nearest" });
    });
  }

  function executeCmdItem(idx) {
    ensureAdvancedState();
    const item = state.cmdItems[idx];
    if (!item) return;
    closeCmdPalette();
    try {
      item.run();
    } catch (err) {
      showToast(formatApiError(err), "error");
    }
  }

  function openCmdPalette() {
    ensureAdvancedState();
    closeMobileSheet();
    const modal = $("cmd-palette-modal");
    const inp = $("cmd-input");
    if (!modal) return;
    state.cmdOpen = true;
    state.cmdQuery = "";
    state.cmdActiveIdx = 0;
    if (inp) inp.value = "";
    modal.classList.remove("hidden");
    renderCmdResults();
    requestAnimationFrame(() => {
      if (inp) inp.focus();
    });
  }

  function closeCmdPalette() {
    ensureAdvancedState();
    state.cmdOpen = false;
    const modal = $("cmd-palette-modal");
    if (modal) modal.classList.add("hidden");
  }

  function openMobileSheet() {
    ensureAdvancedState();
    const sheet = $("mobile-more-sheet");
    if (!sheet) return;
    state.mobileSheetOpen = true;
    sheet.classList.remove("hidden");
  }

  function closeMobileSheet() {
    ensureAdvancedState();
    state.mobileSheetOpen = false;
    const sheet = $("mobile-more-sheet");
    if (sheet) sheet.classList.add("hidden");
  }

  function isEditableElement(target) {
    if (!target || !(target instanceof Element)) return false;
    const tag = target.tagName;
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return true;
    return Boolean(target.isContentEditable);
  }

  function hasAnyBlockingOverlayOpen() {
    const ids = ["cmd-palette-modal", "raw-log-modal", "plugin-uninstall-modal", "stop-modal", "mobile-more-sheet"];
    return ids.some((id) => {
      const node = $(id);
      return Boolean(node && !node.classList.contains("hidden"));
    });
  }

  function handleGlobalKeydown(e) {
    ensureAdvancedState();
    const keyLower = String(e.key || "").toLowerCase();

    // Cmd+K / Ctrl+K toggles Command Palette from anywhere
    if ((e.metaKey || e.ctrlKey) && !e.altKey && keyLower === "k") {
      e.preventDefault();
      e.stopImmediatePropagation();
      if (state.cmdOpen) closeCmdPalette();
      else openCmdPalette();
      return;
    }

    // Command Palette navigation
    if (state.cmdOpen) {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopImmediatePropagation();
        closeCmdPalette();
      } else if (e.key === "ArrowDown") {
        e.preventDefault();
        if (state.cmdItems.length) {
          state.cmdActiveIdx = (state.cmdActiveIdx + 1) % state.cmdItems.length;
          updateCmdActiveSelection();
        }
      } else if (e.key === "ArrowUp") {
        e.preventDefault();
        if (state.cmdItems.length) {
          state.cmdActiveIdx = (state.cmdActiveIdx - 1 + state.cmdItems.length) % state.cmdItems.length;
          updateCmdActiveSelection();
        }
      } else if (e.key === "Enter") {
        e.preventDefault();
        executeCmdItem(state.cmdActiveIdx);
      }
      return;
    }

    // Escape closes top-most open modal / sheet / fullscreen cleanly (one layer per press)
    if (e.key === "Escape") {
      const rawModal = $("raw-log-modal");
      if (rawModal && !rawModal.classList.contains("hidden")) {
        e.preventDefault();
        e.stopImmediatePropagation();
        closeRawLogModal();
        return;
      }
      const uninstModal = $("plugin-uninstall-modal");
      if (uninstModal && !uninstModal.classList.contains("hidden")) {
        e.preventDefault();
        e.stopImmediatePropagation();
        closeUninstallModal();
        return;
      }
      const stopModal = $("stop-modal");
      if (stopModal && !stopModal.classList.contains("hidden")) {
        e.preventDefault();
        e.stopImmediatePropagation();
        if (typeof closeStopModal === "function") closeStopModal();
        else stopModal.classList.add("hidden");
        return;
      }
      if (state.mobileSheetOpen) {
        e.preventDefault();
        e.stopImmediatePropagation();
        closeMobileSheet();
        return;
      }
      if (state.wbFullscreen && typeof exitCanvasFullscreen === "function") {
        e.preventDefault();
        e.stopImmediatePropagation();
        exitCanvasFullscreen();
      }
      return;
    }

    // Ignore non-modifier shortcuts while focused in form fields or with open overlays
    if (e.ctrlKey || e.metaKey || e.altKey || isEditableElement(e.target) || hasAnyBlockingOverlayOpen()) {
      return;
    }

    // 1–8 switch views
    if (/^[1-8]$/.test(e.key)) {
      const targetView = VIEW_ORDER[Number(e.key) - 1];
      if (targetView) {
        e.preventDefault();
        switchSection(targetView);
      }
      return;
    }

    // r refreshes state
    if (keyLower === "r") {
      e.preventDefault();
      refreshState(false);
      return;
    }

    // F11 toggles Canvas fullscreen on workbench (stopImmediatePropagation prevents double-toggle)
    if (e.key === "F11" && state.section === "workbench") {
      const cur = activeSession();
      if (cur && cur.phase === "running" && cur.workbench_available) {
        e.preventDefault();
        e.stopImmediatePropagation();
        if (state.wbFullscreen) {
          if (typeof exitCanvasFullscreen === "function") exitCanvasFullscreen();
        } else if (typeof enterCanvasFullscreen === "function") {
          enterCanvasFullscreen();
        }
      }
    }
  }

  // ==================== Bind Advanced Events ====================

  function bindAdvancedEvents() {
    ensureAdvancedState();

    // Platform-aware Command Palette hint (⌘K vs Ctrl K)
    const platform = (navigator.userAgentData && navigator.userAgentData.platform)
      || navigator.platform
      || navigator.userAgent
      || "";
    const kbdLabel = /Mac|iPhone|iPad|iPod/i.test(platform) ? "⌘K" : "Ctrl K";
    ["cmd-kbd-hint", "top-cmd-kbd-hint"].forEach((id) => {
      const hint = $(id);
      if (hint) hint.textContent = kbdLabel;
    });

    // ---- View 5: Plugins Center ----
    onId("btn-plugin-inspect", "click", inspectPluginRepo);
    onId("plugin-url-input", "keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        inspectPluginRepo();
      }
    });
    onId("btn-plugin-sample-fill", "click", () => {
      const inp = $("plugin-url-input");
      if (inp) {
        inp.value = SAMPLE_PLUGIN_URL;
        inp.focus();
      }
      showToast(tr("已填入官方示例插件地址，点击「解析预览」即可体验", "Sample plugin URL filled. Click Inspect to preview."), "info");
    });
    onId("btn-plugin-install-deploy", "click", () => installPreviewedPlugin(true));
    onId("btn-plugin-install-only", "click", () => installPreviewedPlugin(false));
    onId("btn-plugin-cancel-job", "click", cancelActivePluginJob);
    onId("btn-plugins-refresh", "click", () => refreshState(false));

    // Plugin Uninstall Modal
    onId("plugin-uninstall-cancel", "click", closeUninstallModal);
    onId("plugin-uninstall-confirm", "click", confirmUninstallPlugin);
    onId("plugin-uninstall-modal", "click", (e) => {
      if (e.target === $("plugin-uninstall-modal")) closeUninstallModal();
    });

    // ---- View 6: Hot-Reload Studio ----
    onId("btn-studio-restart", "click", () => hotRestartComfy());
    onId("btn-studio-refresh-caps", "click", async () => {
      if (!state.token) return;
      const myEpoch = connectionEpoch;
      try {
        const caps = await apiFetch("GET", "/v1/capabilities");
        if (myEpoch !== connectionEpoch) return;
        state.capabilities = { ...state.capabilities, ...(caps || {}) };
        invalidateSections(["studio"]);
        renderTopHeader();
        showToast(
          state.capabilities.dev_mode
            ? tr("能力已刷新：开发模式 (--dev-mode) 已启用", "Capabilities refreshed: --dev-mode is ON.")
            : tr("能力已刷新：当前为安全模式", "Capabilities refreshed: Safe Mode active."),
          "success"
        );
      } catch (err) {
        if (isAbortedError(err, myEpoch)) return;
        showToast(formatApiError(err), "error");
      }
    });

    // Studio Logs
    document.querySelectorAll("[data-log-source]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.studio.logSource = btn.dataset.logSource || "comfyui";
        renderStudio();
        const cur = activeSession();
        if (cur && cur.id && cur.phase === "running") fetchStudioLogs(true);
      });
    });
    onId("studio-log-tail", "change", (e) => {
      state.studio.logTail = clampInt(e.target.value, 1, 1000, 200);
      const cur = activeSession();
      if (cur && cur.id && cur.phase === "running") fetchStudioLogs(true);
    });
    onId("chk-studio-log-autopoll", "change", (e) => {
      state.studio.logAutoPoll = Boolean(e.target.checked);
      if (state.studio.logAutoPoll) {
        startStudioLogAutoPoll();
        fetchStudioLogs(true);
      } else {
        stopStudioLogAutoPoll();
      }
      renderStudio();
    });
    onId("btn-studio-log-refresh", "click", () => fetchStudioLogs(false));
    onId("btn-studio-log-copy", "click", () => {
      const pre = $("studio-log-pre");
      copyTextSafe(
        state.studio.logText || (pre ? pre.textContent : ""),
        tr("已复制运行时日志", "Runtime logs copied."),
        tr("复制失败，请手动选中复制", "Copy failed. Please copy manually.")
      );
    });
    onId("studio-log-filter", "input", (e) => {
      state.studio.logFilter = e.target.value || "";
      renderStudioLogs();
    });
    onId("btn-studio-log-filter-clear", "click", () => {
      state.studio.logFilter = "";
      const inp = $("studio-log-filter");
      if (inp) {
        inp.value = "";
        inp.focus();
      }
      renderStudioLogs();
    });
    onId("studio-log-pre", "scroll", syncLogScrollBottomPill);
    onId("btn-studio-log-bottom", "click", () => {
      const pre = $("studio-log-pre");
      if (pre) {
        pre.scrollTop = pre.scrollHeight;
        syncLogScrollBottomPill();
      }
    });

    // Studio Hot-Sync
    document.querySelectorAll("[data-sync-mode]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.studio.syncMode = btn.dataset.syncMode === "core" ? "core" : "node";
        renderStudio();
      });
    });
    onId("chk-studio-sync-delete", "change", (e) => {
      const contentInp = $("studio-sync-file-content");
      if (contentInp) contentInp.disabled = Boolean(e.target.checked);
    });
    onId("btn-studio-sync-stage", "click", stageSyncFile);
    onId("btn-studio-sync-push", "click", pushHotSync);
    onId("btn-studio-sync-clear", "click", () => {
      state.studio.syncQueue = [];
      state.studio.syncResult = "";
      renderStudio();
      showToast(tr("已清空待推送队列", "Staged sync queue cleared."), "info");
    });

    // Studio Pip Installer
    onId("btn-studio-pip-install", "click", runStudioPip);

    // Studio ComfyUI API Proxy
    document.querySelectorAll("[data-proxy-preset]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const presetPath = btn.dataset.proxyPreset || "/system_stats";
        const methodSel = $("studio-proxy-method");
        const pathInp = $("studio-proxy-path");
        const bodyInp = $("studio-proxy-body");
        if (pathInp) pathInp.value = presetPath;
        if (presetPath === "/prompt") {
          if (methodSel) methodSel.value = "POST";
          if (bodyInp && !bodyInp.value.trim()) bodyInp.value = STUDIO_PROMPT_TEMPLATE;
          renderStudio();
          if (bodyInp) bodyInp.focus();
        } else {
          if (methodSel) methodSel.value = "GET";
          renderStudio();
          const cur = activeSession();
          if (cur && cur.id && cur.phase === "running" && !isCpuMode(cur)) {
            runStudioProxy();
          }
        }
      });
    });
    onId("studio-proxy-method", "change", renderStudio);
    onId("studio-proxy-path", "keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        runStudioProxy();
      }
    });
    onId("btn-studio-proxy-send", "click", runStudioProxy);
    onId("btn-studio-proxy-format", "click", () => {
      const bodyInp = $("studio-proxy-body");
      if (!bodyInp || !bodyInp.value.trim()) return;
      try {
        bodyInp.value = JSON.stringify(JSON.parse(bodyInp.value), null, 2);
        showToast(tr("JSON 已格式化", "JSON formatted."), "success");
      } catch (err) {
        showToast(tr(`JSON 格式错误：${err.message}`, `Invalid JSON: ${err.message}`), "error");
      }
    });
    onId("btn-studio-proxy-copy", "click", () => {
      copyTextSafe(
        state.studio.proxyOutput,
        tr("已复制代理响应 JSON", "Proxy response copied."),
        tr("复制失败，请手动复制", "Copy failed.")
      );
    });

    // ---- View 7: Events & Feedback ----
    onId("select-events-limit", "change", (e) => {
      state.eventsLimit = clampInt(e.target.value, 1, 250, 70);
      refreshEvents(false);
    });
    onId("btn-refresh-events", "click", () => refreshEvents(false));
    onId("input-events-search", "input", (e) => {
      state.eventsSearch = e.target.value || "";
      renderEvents();
    });
    document.querySelectorAll("[data-event-filter]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.eventsFilter = btn.dataset.eventFilter || "all";
        renderEvents();
      });
    });
    onId("btn-clear-logs-local", "click", () => {
      const newest = (state.events || []).reduce((m, ev) => (String(ev.at || "") > m ? String(ev.at || "") : m), "");
      state.logsClearedBefore = newest || new Date().toISOString();
      storageSet("local", "xicolab_logs_cleared_before", state.logsClearedBefore);
      renderEvents();
      showToast(tr("已清理本机显示的日志", "Logs cleared on this device."), "info");
    });
    onId("btn-restore-logs-local", "click", () => {
      state.logsClearedBefore = "";
      storageRemove("local", "xicolab_logs_cleared_before");
      renderEvents();
      showToast(tr("已恢复显示日志", "Logs restored."), "success");
    });
    onId("raw-log-close", "click", closeRawLogModal);
    onId("raw-log-modal", "click", (e) => {
      if (e.target === $("raw-log-modal")) closeRawLogModal();
    });
    onId("raw-log-copy", "click", () => {
      copyTextSafe(state.activeRawLogText, tr("已复制完整日志 JSON", "Raw log copied."));
    });
    onId("btn-submit-feedback", "click", submitFeedback);

    // ---- View 8: Settings & Auth ----
    onId("input-server-url", "input", (e) => {
      updateOriginWarning(e.target.value);
    });
    onId("btn-toggle-token-vis", "click", () => {
      const inp = $("input-pairing-token");
      const btn = $("btn-toggle-token-vis");
      if (!inp) return;
      const show = inp.type === "password";
      inp.type = show ? "text" : "password";
      if (btn) btn.textContent = show ? msgKey("hide") : msgKey("show");
    });
    onId("chk-session-storage", "change", (e) => {
      state.rememberInSession = Boolean(e.target.checked);
      if (!state.rememberInSession) storageRemove("session", "xicolab_pairing_token");
      else if (state.token) storageSet("session", "xicolab_pairing_token", state.token);
    });

    const clearSessionState = ({ clearToken = false } = {}) => {
      const frame = $("wb-canvas-frame");
      if (frame) frame.removeAttribute("src");
      if (state.wbFullscreen && typeof exitCanvasFullscreen === "function") {
        exitCanvasFullscreen();
      }
      if (typeof closeRawLogModal === "function") closeRawLogModal();
      if (typeof closeStopModal === "function") closeStopModal();
      if (typeof closeUninstallModal === "function") closeUninstallModal();
      const rawPre = $("raw-log-pre");
      if (rawPre) rawPre.textContent = "";
      primarySetText("raw-log-title", "");
      primarySetText("raw-log-subtitle", "");

      if (clearToken) state.token = "";
      state.isConnected = false;
      state.isDisconnected = false;
      state.connectionError = "";
      state.pollErrorCount = 0;
      state.pollHaltedAuth = false;
      state.rttMs = null;
      state.capabilities = makeDefaultCapabilities();
      state.snapshot = makeEmptySnapshot();
      state.selectedSessionId = null;
      state.preflight = null;
      state.mappingsDraft = cloneMappings(state.snapshot.mappings);
      state.mappingsDirty = false;
      if (typeof syncMappingInputsFromDraft === "function") syncMappingInputsFromDraft();
      state.driveStack = [{ id: "root", name: tr("我的云端硬盘", "My Drive") }];
      state.driveItems = [];
      state.driveNextPage = null;
      state.driveLoading = false;
      state.driveError = "";
      state.driveSearch = "";
      state.pluginPreview = null;
      state.pluginInspectError = "";
      state.pluginSelectedModels.clear();
      state.uninstallTargetPlugin = null;
      state.workbench = null;
      state.wbLoadedUrl = "";
      state.loginFlow = null;
      state.events = [];
      state.activeRawLogText = "";
      state.archiveReceipts = [];
      state.studio.logText = "";
      state.studio.logLines = 0;
      state.studio.logTruncated = false;
      state.studio.logLoading = false;
      state.studio.logError = "";
      state.studio.logSessionId = null;
      state.studio.proxyOutput = "";
      state.studio.proxyError = "";
      state.studio.proxyStatus = null;
      state.studio.proxyLatencyMs = null;
      state.studio.restartResult = "";
      state.studio.syncResult = "";
      state.studio.pipResult = "";
      [
        "input-pairing-token",
        "input-oauth-code",
        "input-drive-search",
        "input-civitai-key",
        "input-hf-token",
        "dl-quick-civitai-input",
      ].forEach((id) => {
        const inp = $(id);
        if (inp) inp.value = "";
      });
      const tokEl = $("input-pairing-token");
      if (tokEl) tokEl.type = "password";
      const visBtn = $("btn-toggle-token-vis");
      if (visBtn) visBtn.textContent = msgKey("show");
    };

    const saveAndConnectHandler = () => {
      try {
        const origin = validateOrigin($("input-server-url").value);
        const tokenInp = $("input-pairing-token");
        const inputToken = tokenInp ? tokenInp.value.trim() : "";

        const effectiveToken = inputToken || state.token;
        if (!TOKEN_REGEX.test(effectiveToken)) {
          throw new Error(tr("配对令牌须为 32–128 位字母、数字、下划线或短横线", "Token must be 32–128 URL-safe characters."));
        }
        const prevOrigin = state.serverOrigin;
        resetConnectionEpoch();
        clearTimeout(state.pollTimer);
        state.pollTimer = null;
        stopLoginPolling();
        stopArchivePolling();
        stopStudioLogAutoPoll();
        if (origin !== prevOrigin) {
          clearSessionState({ clearToken: false });
        }
        state.serverOrigin = origin;
        state.token = effectiveToken;
        state.pollErrorCount = 0;
        state.pollHaltedAuth = false;
        if (tokenInp) {
          tokenInp.value = "";
          tokenInp.type = "password";
        }
        storageSet("local", "xicolab_server_origin", origin);
        if (state.rememberInSession) storageSet("session", "xicolab_pairing_token", effectiveToken);
        else storageRemove("session", "xicolab_pairing_token");
        state.connectionError = "";
        updateOriginWarning(origin);
        if (origin !== prevOrigin) renderAll(true);
        const crossWarn = crossOriginWarningText(origin);
        if (crossWarn) {
          showToast(crossWarn, "warning");
          connectAndSync(false);
        } else {
          connectAndSync(true);
        }
      } catch (err) {
        state.connectionError = err.message;
        renderSettings();
        showToast(err.message, "error");
      }
    };

    onId("btn-save-connect", "click", saveAndConnectHandler);
    onId("input-pairing-token", "keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        saveAndConnectHandler();
      }
    });
    onId("btn-ping-server", "click", async () => {
      const myEpoch = connectionEpoch;
      try {
        const rtt = await measurePingMs();
        if (myEpoch !== connectionEpoch) return;
        state.rttMs = rtt;
        state.isConnected = true;
        state.isDisconnected = false;
        state.connectionError = "";
        state.pollErrorCount = 0;
        state.pollHaltedAuth = false;
        renderTopHeader();
        renderSettings();
        if (!state.pollTimer) scheduleNextPoll();
        showToast(tr(`连接正常 · ${state.rttMs} ms`, `Connected · ${state.rttMs} ms`), "success");
      } catch (err) {
        if (myEpoch !== connectionEpoch || (err instanceof ApiError && err.code === "aborted")) return;
        handleConnectionError(err, true);
      }
    });
    onId("btn-clear-token", "click", () => {
      resetConnectionEpoch();
      clearTimeout(state.pollTimer);
      state.pollTimer = null;
      stopLoginPolling();
      stopArchivePolling();
      stopStudioLogAutoPoll();
      clearSessionState({ clearToken: true });
      storageRemove("session", "xicolab_pairing_token");
      renderAll(true);
      showToast(tr("已清除本地配对令牌", "Pairing token cleared."), "info");
    });

    // OAuth
    onId("btn-begin-oauth", "click", beginOAuth);
    onId("btn-oauth-open-url", "click", () => {
      if (!state.loginFlow) return;
      const url = state.loginFlow.step === "colab" ? state.loginFlow.colabUrl : state.loginFlow.driveUrl;
      if (url && !openSafeHttpsUrl(url)) {
        showToast(tr("授权链接不是安全的 HTTPS 地址，已拦截打开", "Blocked non-HTTPS authorization URL."), "error");
      }
    });
    onId("btn-oauth-poll", "click", () => pollOAuthOnce(false));
    onId("btn-oauth-cancel", "click", () => {
      stopLoginPolling();
      state.loginFlow = null;
      const cbInp = $("input-oauth-callback-url");
      if (cbInp) cbInp.value = "";
      const codeInp = $("input-oauth-code");
      if (codeInp) codeInp.value = "";
      renderSettings();
    });
    onId("btn-oauth-drive-callback", "click", submitDriveCallback);
    onId("input-oauth-callback-url", "keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        submitDriveCallback();
      }
    });
    onId("btn-oauth-complete", "click", completeOAuth);
    onId("input-oauth-code", "keydown", (e) => {
      if (e.key === "Enter") {
        e.preventDefault();
        completeOAuth();
      }
    });

    // Site Keys
    onId("btn-save-civitai", "click", () => {
      const inp = $("input-civitai-key");
      const val = inp ? inp.value.trim() : "";
      if (inp) inp.value = "";
      if (val) saveSecrets({ civitai_key: val });
      else showToast(tr("请输入 Civitai API Key", "Enter a Civitai API key."), "warning");
    });
    onId("btn-clear-civitai", "click", () => saveSecrets({ civitai_key: null }));
    onId("btn-save-hf", "click", () => {
      const inp = $("input-hf-token");
      const val = inp ? inp.value.trim() : "";
      if (inp) inp.value = "";
      if (val) saveSecrets({ huggingface_token: val });
      else showToast(tr("请输入 Hugging Face Token", "Enter a Hugging Face token."), "warning");
    });
    onId("btn-clear-hf", "click", () => saveSecrets({ huggingface_token: null }));

    // ---- Global Command Palette ----
    onId("btn-open-cmd", "click", openCmdPalette);
    onId("btn-top-cmd", "click", openCmdPalette);
    onId("cmd-close", "click", closeCmdPalette);
    onId("cmd-palette-modal", "click", (e) => {
      if (e.target === $("cmd-palette-modal")) closeCmdPalette();
    });
    onId("cmd-input", "input", (e) => {
      state.cmdQuery = e.target.value || "";
      state.cmdActiveIdx = 0;
      renderCmdResults();
    });

    // ---- Mobile More Sheet ----
    onId("btn-mobile-more", "click", openMobileSheet);
    onId("mobile-more-close", "click", closeMobileSheet);
    onId("mobile-more-sheet", "click", (e) => {
      if (e.target === $("mobile-more-sheet")) closeMobileSheet();
    });
    onId("btn-sheet-cmd", "click", openCmdPalette);

    // ---- Global Keyboard Shortcuts (capture phase prevents double-handling with primary listeners) ----
    document.addEventListener("keydown", handleGlobalKeydown, true);
  }

  // ==================== Bootstrap ====================

  bindCoreEvents();
  bindPrimaryEvents();
  bindAdvancedEvents();
  applyTheme(state.theme);
  applyLanguage(state.lang);
  if (state.token) connectAndSync(false);
})();
