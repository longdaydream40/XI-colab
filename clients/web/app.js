"use strict";

(() => {
  const DEFAULT_TAILSCALE_ORIGIN = "http://100.126.201.48:8765";
  const TOKEN_REGEX = /^[A-Za-z0-9_-]{32,128}$/;
  const FOLDER_ID_REGEX = /^[A-Za-z0-9_-]{8,160}$/;
  const SHA256_REGEX = /^[0-9a-fA-F]{64}$/;
  const FILENAME_REGEX = /^[\w][\w .()+,@-]{0,199}$/;
  const SLUG_REGEX = /^[a-z][a-z0-9_-]{0,39}$/;
  const HF_REPO_REGEX = /^[\w.-]+\/[\w.-]+$/;
  const WEIGHT_SUFFIXES = [".safetensors", ".gguf", ".pt", ".pth", ".ckpt", ".bin", ".onnx", ".sft"];
  const ACTIVE_PHASES = new Set(["queued", "allocating", "booting", "running", "stopping", "release_pending"]);
  const WRITABLE_KINDS = new Set(["logs", "input", "output", "workflows"]);

  const PHASE_LABELS = {
    idle: "空闲待命",
    queued: "排队受理中",
    allocating: "申请云端显卡中",
    booting: "环境部署与挂载中",
    running: "工作台运行中",
    stopping: "正在刷写网盘并停机",
    release_pending: "等待释放确认",
    stopped: "已安全释放",
    failed: "启动或运行异常",
  };

  const DETAIL_LABELS = {
    preflight_recheck: "开机前复核网盘权限与账户额度",
    requesting_selected_gpu: "正在向 Google Colab 申请目标显卡",
    uploading_worker: "正在引导云端 Worker 环境",
    booting: "云端 Worker 已启动",
    worker_started: "云端 Worker 已启动",
    checking_gpu_and_tools: "核验显卡型号并准备工具链",
    mounting_drive: "正在通过 FUSE 挂载 Google Drive 目录",
    installing_comfy: "恢复 ComfyUI 主程序与依赖",
    starting_comfy: "启动 ComfyUI 与加密入口隧道",
    ready: "ComfyUI 工作台已就绪",
    stop_requested: "已收到停机请求",
    stop_requested_during_allocation: "申请阶段收到停机请求，等待释放",
    draining_drive_writes: "正在停止服务并等待网盘缓存写回",
    drive_flush_confirmed: "已确认网盘缓存全部写回",
    drive_flush_unconfirmed: "达到等待上限，写回未完全确认",
    release_confirmed: "Colab 已确认释放该实例",
    release_unconfirmed: "Colab 尚未确认释放，控制端持续重试中",
    colab_assignment_ended: "Colab 云端分配已结束",
    preflight_failed: "开机前网盘复核未通过",
    compute_units_required: "计算单元余额不足（需要付费余额 > 0）",
    startup_timeout: "启动超时，已转入自动回收",
    worker_failed: "云端 Worker 执行失败",
    worker_health_lost: "ComfyUI 或网盘挂载健康检查失联",
    controller_restarted: "控制服务重启，正在回收旧实例",
    controller_shutdown: "控制服务关闭，正在回收旧实例",
  };

  const CATEGORY_LABELS = {
    logs: "日志归档 (logs · 必填可写)",
    bundle: "ComfyUI 交付包 (bundle)",
    workflows: "工作流 (workflows · 可写)",
    input: "输入素材 (input · 可写)",
    output: "成品输出 (output · 可写)",
    diffusion_models: "扩散主模型 (diffusion_models)",
    loras: "LoRA 模型 (loras)",
    text_encoders: "文本编码器 (text_encoders)",
    vae: "VAE 解码器 (vae)",
    upscale_models: "放大模型 (upscale_models)",
    ultralytics: "Ultralytics 检测器 (ultralytics)",
    ultralytics_bbox: "BBox 检测器 (ultralytics_bbox)",
    controlnet: "ControlNet (controlnet)",
    checkpoints: "Checkpoints (checkpoints)",
  };

  const GPU_SUBTITLES = {
    G4: "RTX PRO 6000",
    H100: "旗舰大显存",
    A100: "高吞吐算力",
    L4: "均衡推荐",
    T4: "轻量验证",
  };

  const SECTION_TITLES = {
    dashboard: "算力总览与启动",
    workbench: "ComfyUI 直连工作台",
    mappings: "Google Drive 目录映射与预检",
    downloads: "云端直写网盘模型下载",
    logs: "控制事件日志与反馈归档",
    settings: "控制端配对 · 双步授权 · 密钥",
  };

  function defaultOrigin() {
    if (window.location.protocol === "http:" || window.location.protocol === "https:") {
      return window.location.origin;
    }
    return DEFAULT_TAILSCALE_ORIGIN;
  }

  function validateOrigin(raw) {
    const trimmed = String(raw || "").trim().replace(/\/+$/, "");
    if (!trimmed) throw new Error("请输入控制端服务地址");
    let url;
    try {
      url = new URL(trimmed);
    } catch {
      throw new Error("控制端地址格式无效");
    }
    const validHttp = url.protocol === "http:" && (url.hostname === "127.0.0.1" || url.hostname === "100.126.201.48");
    const validHttps = url.protocol === "https:" && Boolean(url.hostname);
    if (
      url.username ||
      url.password ||
      url.search ||
      url.hash ||
      (url.pathname && url.pathname !== "/") ||
      !(validHttp || validHttps)
    ) {
      throw new Error("仅允许 HTTPS 域名、默认 Tailscale 地址 (100.126.201.48) 或本机回环 (127.0.0.1)");
    }
    return url.origin;
  }

  function isValidRelativePath(value) {
    const trimmed = String(value || "").trim();
    if (!trimmed) return true;
    if (trimmed.length > 700 || /[\\:$\r\n\0]/.test(trimmed)) return false;
    return trimmed.split("/").every((seg) => seg && seg !== "." && seg !== ".." && seg === seg.trim());
  }

  function isValidModelFilename(value) {
    const trimmed = String(value || "").trim();
    if (!FILENAME_REGEX.test(trimmed)) return false;
    const lower = trimmed.toLowerCase();
    return WEIGHT_SUFFIXES.some((ext) => lower.endsWith(ext));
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

  function detailZh(code) {
    return DETAIL_LABELS[code] || code || "等待指令";
  }

  function categoryZh(kind) {
    return CATEGORY_LABELS[kind] || kind;
  }

  function krea2Preset(rootId) {
    const id = rootId.trim();
    return {
      folders: {
        bundle: { folder_id: id, relative: "" },
        workflows: { folder_id: id, relative: "workflows" },
        input: { folder_id: id, relative: "input" },
        output: { folder_id: id, relative: "output" },
        logs: { folder_id: id, relative: "logs" },
        diffusion_models: { folder_id: id, relative: "models/diffusion_models" },
        text_encoders: { folder_id: id, relative: "models/text_encoders" },
        vae: { folder_id: id, relative: "models/vae" },
        loras: { folder_id: id, relative: "models/loras" },
        ultralytics: { folder_id: id, relative: "models/ultralytics" },
        ultralytics_bbox: { folder_id: id, relative: "models/ultralytics/bbox" },
        upscale_models: { folder_id: id, relative: "models/upscale_models" },
      },
      bundle_sha256: "674fdb1ff859e22cbaa9face19fb980b9a6a871f510aa183fd33d2928a5d99e6",
      requirements_sha256: "d5b5b78bd7d7f1a8d2d31b6621beb8689cd3f4745de8ab424bfb3518c08d8752",
      required_nodes: ["LoraLoaderModelOnly", "UNETLoader", "VAELoader", "UltralyticsDetectorProvider"],
      required_models: {
        diffusion_models: ["krea2_turbo_int8_convrot.safetensors"],
        text_encoders: ["qwen3vl_4b_fp8_scaled.safetensors"],
        vae: ["qwen_image_vae.safetensors"],
        upscale_models: ["RealESRGAN_x4plus_anime_6B.pth"],
        ultralytics: ["bbox/face_yolov8m.pt"],
        ultralytics_bbox: ["face_yolov8m.pt"],
      },
    };
  }

  // ==================== Application State ====================

  const state = {
    theme: localStorage.getItem("easycolab_theme") === "peach-souffle" ? "peach-souffle" : "obsidian-luxe",
    section: "dashboard",
    serverOrigin: localStorage.getItem("easycolab_server_origin") || defaultOrigin(),
    token: sessionStorage.getItem("easycolab_pairing_token") || "",
    rememberInSession: true,
    isConnected: false,
    isDisconnected: false,
    connectionError: "",
    rttMs: null,

    capabilities: {
      gpu_choices: ["T4", "L4", "G4", "A100", "H100"],
      model_categories: [
        "animatediff_models", "audio_encoders", "checkpoints", "classifiers", "clip", "clip_vision",
        "configs", "controlnet", "diffusion_models", "embeddings", "gligen", "hypernetworks",
        "ipadapter", "latent_upscale_models", "loras", "model_patches", "photomaker", "pulid",
        "sam", "sams", "style_models", "text_encoders", "ultralytics", "ultralytics_bbox",
        "ultralytics_segm", "unet", "upscale_models", "vae", "vae_approx",
      ],
      download_sources: ["direct", "huggingface", "civitai"],
    },

    snapshot: {
      session: {
        phase: "idle",
        progress: 0,
        idle_minutes: 30,
        max_runtime_minutes: 240,
        mounts: [],
        tasks: {},
        workbench_available: false,
      },
      google: { drive: null, colab: null },
      usage: { balance: null, units_per_hour: null, active_assignments: 0, stale: false },
      secrets_configured: { civitai_key: false, huggingface_token: false },
      mappings: { folders: {}, required_nodes: [], required_models: {} },
      archive_pending: 0,
    },

    selectedGpu: "L4",
    highMemory: false,
    idleMinutes: 30,
    maxRuntimeMinutes: 240,
    preflight: null,

    workbench: null,
    wbMaskUrl: true,
    wbMaskPass: true,

    mappingsDraft: { folders: {}, bundle_sha256: "", requirements_sha256: "", required_nodes: [], required_models: {} },
    mappingsDirty: false,

    driveStack: [{ id: "root", name: "我的云端硬盘" }],
    driveItems: [],
    driveNextPage: null,
    driveError: "",

    downloadSource: "civitai",

    loginFlow: null, // { id, step, driveUrl, colabUrl }
    events: [],
    eventsLimit: 70,
    archiveReceipts: [],

    pollTimer: null,
    loginPollTimer: null,
    archivePollTimer: null,
    toastTimer: null,
  };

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
      throw new ApiError(0, "not_configured", "请先填写有效的控制端配对令牌");
    }
    const controller = new AbortController();
    const timeoutId = setTimeout(() => controller.abort(), 70000);
    const headers = {
      Accept: "application/json",
      Authorization: `Bearer ${state.token}`,
    };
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
      let data = {};
      try {
        data = await resp.json();
      } catch {
        data = {};
      }
      if (!resp.ok) {
        throw new ApiError(
          resp.status,
          data.code || "http_error",
          data.message || `控制端返回 HTTP ${resp.status}`,
        );
      }
      return data;
    } catch (err) {
      if (err instanceof ApiError) throw err;
      if (err && err.name === "AbortError") {
        throw new Error("请求超时（不自动重试，请先刷新状态确认是否已受理）");
      }
      throw new Error(err && err.message ? err.message : "无法连接到控制端服务");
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
    if (err instanceof ApiError) {
      if (err.status === 401 && err.code === "unauthorized") {
        return "配对令牌失效 (401)，请在「连接 · 授权 · 密钥」重新填写令牌";
      }
      if (err.status === 401) {
        return `Google 授权失效或未完成 (${err.code})：${err.message}`;
      }
      return `${err.message} (${err.code})`;
    }
    return `控制端失联：${err.message}（已保留上次状态）`;
  }

  // ==================== Helpers ====================

  const $ = (id) => document.getElementById(id);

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
    localStorage.setItem("easycolab_theme", state.theme);
    document.querySelectorAll("[data-theme-set]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.themeSet === state.theme);
    });
    renderTopHeader();
  }

  function switchSection(section) {
    state.section = section;
    document.querySelectorAll(".view-section").forEach((s) => {
      s.classList.toggle("active", s.id === `view-${section}`);
    });
    document.querySelectorAll("[data-nav]").forEach((b) => {
      b.classList.toggle("active", b.dataset.nav === section);
    });
    renderTopHeader();

    if (section === "workbench" && state.snapshot.session.workbench_available && !state.workbench) {
      loadWorkbench();
    } else if (section === "logs" && state.token) {
      refreshEvents();
    } else if (section === "mappings" && state.token && state.driveItems.length === 0 && state.snapshot.google.drive) {
      browseDrive("root", null, true);
    }
  }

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
      const fromPf = Object.entries(state.preflight.folders)
        .filter(([k, info]) => modelSet.has(k) && info.writable)
        .map(([k]) => k)
        .sort();
      if (fromPf.length) return fromPf;
    }
    const mounts = (state.snapshot.session.mounts || []).filter((k) => modelSet.has(k)).sort();
    if (mounts.length) return mounts;
    const mapped = Object.keys((state.snapshot.mappings && state.snapshot.mappings.folders) || {})
      .filter((k) => modelSet.has(k))
      .sort();
    if (mapped.length) return mapped;
    return [...modelSet].sort();
  }

  function buildMappingsPayload() {
    const folders = {};
    Object.keys(state.mappingsDraft.folders)
      .sort()
      .forEach((k) => {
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
    if (state.mappingsDraft.bundle_sha256.trim()) {
      payload.bundle_sha256 = state.mappingsDraft.bundle_sha256.trim().toLowerCase();
    }
    if (state.mappingsDraft.requirements_sha256.trim()) {
      payload.requirements_sha256 = state.mappingsDraft.requirements_sha256.trim().toLowerCase();
    }
    return payload;
  }

  function validateMappingsDraft() {
    const folders = state.mappingsDraft.folders;
    if (!folders.logs) return "请至少配置可写的 logs 日志归档目录";
    for (const [kind, b] of Object.entries(folders)) {
      if (!FOLDER_ID_REGEX.test((b.folder_id || "").trim())) {
        return `分类「${kind}」的文件夹 ID 无效（需 8–160 位字母/数字/_/-）`;
      }
      if (!isValidRelativePath(b.relative)) {
        return `分类「${kind}」的相对路径不合法（禁止绝对路径和 ..）`;
      }
    }
    if (folders.bundle) {
      if (!SHA256_REGEX.test(state.mappingsDraft.bundle_sha256.trim()) ||
          !SHA256_REGEX.test(state.mappingsDraft.requirements_sha256.trim())) {
        return "配置 bundle 时必须提供 64 位 bundle_sha256 与 requirements_sha256";
      }
    }
    return null;
  }

  // ==================== Networking Flows ====================

  async function connectAndSync(notify = true) {
    if (!state.token) return;
    try {
      state.rttMs = await measurePingMs();
      const [caps, snap] = await Promise.all([
        apiFetch("GET", "/v1/capabilities"),
        apiFetch("GET", "/v1/state"),
      ]);
      state.capabilities = caps;
      applySnapshot(snap, false);
      state.isConnected = true;
      state.isDisconnected = false;
      state.connectionError = "";
      if (!state.capabilities.gpu_choices.includes(state.selectedGpu)) {
        state.selectedGpu = state.capabilities.gpu_choices.includes("L4")
          ? "L4"
          : state.capabilities.gpu_choices[0] || "L4";
      }
      state.idleMinutes = clampInt(snap.session.idle_minutes, 5, 120, 30);
      state.maxRuntimeMinutes = clampInt(snap.session.max_runtime_minutes, 20, 720, 240);
      $("slider-idle").value = String(state.idleMinutes);
      $("slider-max-runtime").value = String(state.maxRuntimeMinutes);
      $("running-idle-slider").value = String(state.idleMinutes);
      renderAll();
      refreshEvents(true);
      if (notify) showToast(`已连接控制端 · 控制机往返 ${state.rttMs} ms`);
      scheduleNextPoll();
    } catch (err) {
      handleConnectionError(err, notify);
    }
  }

  async function refreshState(silent = false) {
    if (!state.token) return;
    try {
      const prevPhase = state.snapshot.session.phase;
      try {
        state.rttMs = await measurePingMs();
      } catch {
        // ping is best-effort during refresh
      }
      const snap = await apiFetch("GET", "/v1/state");
      applySnapshot(snap, prevPhase !== "running" && snap.session.phase === "running");
      state.isConnected = true;
      state.isDisconnected = false;
      state.connectionError = "";
      renderAll();
      if (!silent) showToast("已同步控制端最新状态");
    } catch (err) {
      handleConnectionError(err, !silent);
    }
  }

  function applySnapshot(snap, becameRunning) {
    state.snapshot = snap;
    if (!state.mappingsDirty) {
      state.mappingsDraft = cloneMappings(snap.mappings);
      syncMappingInputsFromDraft();
    }
    const wbOk = Boolean(snap.session && snap.session.workbench_available && snap.session.phase === "running");
    if (!wbOk || (state.workbench && snap.session.workbench_url && state.workbench.url !== snap.session.workbench_url)) {
      state.workbench = null;
    }
    if (becameRunning) {
      showToast("ComfyUI 工作台已就绪，可切换至「ComfyUI 工作台」获取入口");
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
    const sess = state.snapshot.session || {};
    const hasRunningDl = Object.values(sess.tasks || {}).some((t) => t.state === "running");
    const delayMs = ACTIVE_PHASES.has(sess.phase) || hasRunningDl ? 3500 : 15000;
    state.pollTimer = setTimeout(async () => {
      if (!state.token) return;
      try {
        const prevPhase = state.snapshot.session.phase;
        const snap = await apiFetch("GET", "/v1/state");
        applySnapshot(snap, prevPhase !== "running" && snap.session.phase === "running");
        state.isConnected = true;
        state.isDisconnected = false;
        state.connectionError = "";
        renderAll();
      } catch (err) {
        // Preserve previous values and mark disconnected
        handleConnectionError(err, false);
      } finally {
        scheduleNextPoll();
      }
    }, delayMs);
  }

  async function refreshUsage() {
    try {
      const usage = await apiFetch("GET", "/v1/usage");
      state.snapshot.usage = usage;
      renderAll();
      showToast(usage.stale ? "余额为缓存旧值（查询暂不可用）" : "已刷新账号计算单元余额");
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
      if (!silent) showToast("事件日志已刷新");
    } catch (err) {
      if (!silent) showToast(formatApiError(err), true);
    }
  }

  async function runPreflight() {
    if (state.mappingsDirty) {
      showToast("你有未保存的映射更改，请先点击「保存映射」再预检", true);
      return;
    }
    try {
      state.preflight = await apiFetch("POST", "/v1/preflight");
      renderAll();
      if (state.preflight.ok) {
        showToast("预检通过！有效期 10 分钟，现在可以开机");
      } else {
        const errCount = Object.keys(state.preflight.errors || {}).length;
        showToast(`预检发现 ${errCount} 项问题，请检查目录权限或文件`, true);
      }
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function startSession() {
    const sess = state.snapshot.session;
    if (ACTIVE_PHASES.has(sess.phase)) {
      showToast("请等待当前实例完全释放后再开机", true);
      return;
    }
    if (!isPreflightValid()) {
      showToast("请先完成有效的网盘预检（10 分钟内有效）", true);
      return;
    }
    // Never auto-retry start; on failure pull /v1/state to confirm whether accepted
    try {
      const started = await apiFetch("POST", "/v1/session/start", {
        gpu: state.selectedGpu,
        high_memory: state.highMemory,
        idle_minutes: state.idleMinutes,
        max_runtime_minutes: state.maxRuntimeMinutes,
        preflight_id: state.preflight.id,
      });
      state.snapshot.session = started;
      state.preflight = null;
      renderAll();
      showToast("开机请求已受理（202），正在跟踪云端部署步骤…");
      scheduleNextPoll();
    } catch (err) {
      showToast(`${formatApiError(err)}（正在同步最新状态确认）`, true);
      await refreshState(true);
    }
  }

  async function stopSession() {
    try {
      const stopped = await apiFetch("POST", "/v1/session/stop");
      state.snapshot.session = stopped;
      state.workbench = null;
      renderAll();
      showToast("已发起停机，请等待 release_confirmed 确认释放");
      scheduleNextPoll();
    } catch (err) {
      showToast(formatApiError(err), true);
      await refreshState(true);
    }
  }

  async function applyRunningIdle() {
    const minutes = clampInt($("running-idle-slider").value, 5, 120, 30);
    try {
      const updated = await apiFetch("PUT", "/v1/session/idle", { minutes });
      state.snapshot.session = updated;
      renderAll();
      showToast(`运行中闲置关机已更新为 ${updated.idle_minutes} 分钟`);
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function loadWorkbench() {
    if (state.snapshot.session.phase !== "running") return;
    try {
      const wb = await apiFetch("GET", "/v1/workbench");
      const parsed = new URL(wb.url);
      if (parsed.protocol !== "https:" || !/^[a-z0-9-]+\.trycloudflare\.com$/.test(parsed.hostname)) {
        throw new Error("工作台地址格式异常");
      }
      state.workbench = { url: wb.url, username: wb.username, password: wb.password };
      state.wbMaskUrl = true;
      state.wbMaskPass = true;
      renderWorkbench();
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  // ==================== Drive Browser & Mappings ====================

  async function browseDrive(parentId, pushName = null, reset = false, page = null) {
    if (!state.token) return;
    try {
      state.driveError = "";
      const query = `/v1/drive/folders?parent=${encodeURIComponent(parentId)}${page ? `&page=${encodeURIComponent(page)}` : ""}`;
      const res = await apiFetch("GET", query);
      if (reset) {
        state.driveStack = [{ id: "root", name: "我的云端硬盘" }];
      } else if (pushName) {
        state.driveStack.push({ id: parentId, name: pushName });
      }
      state.driveItems = page ? state.driveItems.concat(res.items || []) : (res.items || []);
      state.driveNextPage = res.next_page || null;
      renderDriveBrowser();
    } catch (err) {
      state.driveError = formatApiError(err);
      renderDriveBrowser();
    }
  }

  async function saveMappings() {
    if (ACTIVE_PHASES.has(state.snapshot.session.phase)) {
      showToast("当前有活动实例，不可修改映射", true);
      return;
    }
    syncDraftFromMappingInputs();
    const errMsg = validateMappingsDraft();
    if (errMsg) {
      showToast(errMsg, true);
      return;
    }
    try {
      const saved = await apiFetch("PUT", "/v1/mappings", buildMappingsPayload());
      state.snapshot.mappings = saved;
      state.mappingsDraft = cloneMappings(saved);
      state.mappingsDirty = false;
      state.preflight = null; // Saving invalidates previous preflight ID
      syncMappingInputsFromDraft();
      renderAll();
      showToast("映射已保存，旧预检编号已失效，请重新执行预检");
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  // ==================== Downloads ====================

  async function submitDownload() {
    if (state.snapshot.session.phase !== "running") {
      showToast("请先启动 ComfyUI 实例再发起模型下载", true);
      return;
    }
    const runningTask = Object.values(state.snapshot.session.tasks || {}).some((t) => t.state === "running");
    if (runningTask) {
      showToast("单实例同时仅运行一个下载任务，请等待当前任务完成", true);
      return;
    }
    const target = $("dl-target").value.trim();
    const filename = $("dl-filename").value.trim();
    const sha256 = $("dl-sha256").value.trim();
    if (!target) { showToast("请选择目标模型分类", true); return; }
    if (!isValidModelFilename(filename)) {
      showToast("文件名不合法或后缀不受支持（须为 .safetensors/.gguf/.pt/.pth/.ckpt/.bin/.onnx/.sft）", true);
      return;
    }
    if (sha256 && !SHA256_REGEX.test(sha256)) {
      showToast("可选 SHA-256 须为 64 位十六进制", true);
      return;
    }

    const payload = { source: state.downloadSource, target, filename };
    if (sha256) payload.sha256 = sha256.toLowerCase();

    if (state.downloadSource === "direct") {
      const url = $("dl-direct-url").value.trim();
      if (!url.startsWith("https://")) { showToast("直链仅允许公网 HTTPS 地址", true); return; }
      payload.url = url;
    } else if (state.downloadSource === "huggingface") {
      const repoId = $("dl-repo-id").value.trim();
      const repoFile = $("dl-repo-file").value.trim();
      const revision = $("dl-revision").value.trim() || "main";
      if (!HF_REPO_REGEX.test(repoId) || !repoFile) {
        showToast("请填写 owner/model 仓库名和仓库内文件路径", true);
        return;
      }
      payload.repo_id = repoId;
      payload.repo_file = repoFile;
      payload.revision = revision;
    } else {
      const vid = Number($("dl-version-id").value);
      const fidRaw = $("dl-file-id").value.trim();
      if (!Number.isInteger(vid) || vid <= 0) {
        showToast("请填写有效的 Civitai 模型版本编号 (version_id)", true);
        return;
      }
      payload.version_id = vid;
      if (fidRaw) {
        const fid = Number(fidRaw);
        if (!Number.isInteger(fid) || fid <= 0) { showToast("file_id 必须为正整数", true); return; }
        payload.file_id = fid;
      }
    }

    // Never auto-retry download
    try {
      const res = await apiFetch("POST", "/v1/downloads", payload);
      showToast(`下载任务已受理 (${String(res.id || "").slice(0, 8)}…)，Colab 正直写网盘`);
      await refreshState(true);
    } catch (err) {
      showToast(formatApiError(err), true);
      await refreshState(true);
    }
  }

  // ==================== Google 2-Step OAuth & Secrets ====================

  async function beginGoogleOAuth() {
    if (ACTIVE_PHASES.has(state.snapshot.session.phase)) {
      showToast("当前有活动实例，禁止切换 Google 账号", true);
      return;
    }
    try {
      const res = await apiFetch("POST", "/v1/google/login");
      state.loginFlow = { id: res.id, step: res.step || "drive", driveUrl: res.url, colabUrl: null };
      renderOAuth();
      if (res.url) window.open(res.url, "_blank", "noopener,noreferrer");
      startLoginPolling();
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  function startLoginPolling() {
    clearInterval(state.loginPollTimer);
    state.loginPollTimer = setInterval(async () => {
      if (!state.loginFlow || state.loginFlow.step !== "drive") {
        clearInterval(state.loginPollTimer);
        return;
      }
      try {
        const prog = await apiFetch("GET", `/v1/google/login/${encodeURIComponent(state.loginFlow.id)}`);
        state.loginFlow.step = prog.step;
        state.loginFlow.colabUrl = prog.step === "colab" ? prog.url : null;
        renderOAuth();
        if (prog.step === "colab") {
          clearInterval(state.loginPollTimer);
          showToast("Drive 授权完成！请打开第 2 步 Colab 授权页并粘贴一次性授权码");
        } else if (prog.step === "failed") {
          clearInterval(state.loginPollTimer);
          showToast("Drive 授权未完成，请重新发起", true);
        }
      } catch {
        clearInterval(state.loginPollTimer);
      }
    }, 2200);
  }

  async function pollGoogleOAuthOnce() {
    if (!state.loginFlow) return;
    try {
      const prog = await apiFetch("GET", `/v1/google/login/${encodeURIComponent(state.loginFlow.id)}`);
      state.loginFlow.step = prog.step;
      state.loginFlow.colabUrl = prog.step === "colab" ? prog.url : null;
      renderOAuth();
      if (prog.step === "colab") {
        clearInterval(state.loginPollTimer);
        showToast("已进入第 2 步：请打开 Colab 授权页面并粘贴一次性代码");
      }
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function completeGoogleOAuth() {
    if (!state.loginFlow) return;
    const code = $("input-oauth-code").value.trim();
    if (code.length < 8) {
      showToast("请粘贴 Google 页面返回的完整一次性授权码", true);
      return;
    }
    try {
      const accounts = await apiFetch("POST", `/v1/google/login/${encodeURIComponent(state.loginFlow.id)}/complete`, { code });
      clearInterval(state.loginPollTimer);
      state.loginFlow = null;
      state.preflight = null;
      state.snapshot.google = accounts;
      $("input-oauth-code").value = "";
      renderAll();
      showToast("Google Drive 与 Colab 双步授权已完成");
      await refreshState(true);
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  async function updateSecret(field, valueOrNull) {
    if (typeof valueOrNull === "string" && !/^[\x21-\x7e]+$/.test(valueOrNull)) {
      showToast("密钥只能包含不含空格的可见 ASCII 字符", true);
      return;
    }
    try {
      const status = await apiFetch("PUT", "/v1/secrets", { [field]: valueOrNull });
      state.snapshot.secrets_configured = status;
      renderAll();
      showToast(valueOrNull === null ? "密钥已清除" : "下载密钥已保存");
    } catch (err) {
      showToast(formatApiError(err), true);
    }
  }

  // ==================== Feedback & Archive Delivery ====================

  async function submitFeedback() {
    const text = $("fb-text").value.trim();
    const category = $("fb-category").value.trim() || "general";
    if (!text) { showToast("请输入反馈内容", true); return; }
    if (!SLUG_REGEX.test(category)) { showToast("反馈分类无效", true); return; }

    try {
      const res = await apiFetch("POST", "/v1/feedback", { text, category });
      state.archiveReceipts.unshift({
        id: res.id,
        state: res.state || "queued_for_drive",
        saved_at: null,
        category,
        preview: text.slice(0, 64),
      });
      state.archiveReceipts = state.archiveReceipts.slice(0, 20);
      $("fb-text").value = "";
      renderArchiveReceipts();
      showToast("已写入本机归档队列（尚未确认写入网盘），正在追踪送达…");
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
      if (!pending.length || !state.token || rounds > 25) {
        clearInterval(state.archivePollTimer);
        return;
      }
      for (const item of pending) {
        try {
          const res = await apiFetch("GET", `/v1/archives/${encodeURIComponent(item.id)}`);
          item.state = res.state || item.state;
          item.saved_at = res.saved_at || null;
        } catch {
          // keep polling
        }
      }
      renderArchiveReceipts();
    }, 4000);
  }

  // ==================== Rendering ====================

  function renderAll() {
    renderTopHeader();
    renderDashboard();
    renderWorkbench();
    renderMappings();
    renderDriveBrowser();
    renderDownloads();
    renderEvents();
    renderArchiveReceipts();
    renderSettings();
    renderOAuth();
  }

  function renderTopHeader() {
    const sess = state.snapshot.session || {};
    const phaseText = PHASE_LABELS[sess.phase] || "空闲待命";
    const gpuText = sess.gpu_name || (sess.gpu ? `${sess.gpu}（待确认）` : "未分配");
    const themeLabel = state.theme === "obsidian-luxe" ? "星曜曜石 · 高级感磨砂" : "蜜桃舒芙蕾 · 柔雾可爱感";

    $("page-title").textContent = SECTION_TITLES[state.section] || "EasyColab";
    $("page-subtitle").textContent = `${phaseText} · ${gpuText} · ${themeLabel}`;

    const badge = $("conn-badge");
    const badgeText = $("conn-badge-text");
    badge.className = "glass-badge";
    if (state.isDisconnected) {
      badge.classList.add("badge-warning");
      badgeText.textContent = "控制端失联";
    } else if (state.isConnected) {
      badge.classList.add("badge-success");
      badgeText.textContent = state.rttMs !== null ? `在线 · ${state.rttMs} ms` : "在线";
    } else {
      badge.classList.add("badge-muted");
      badgeText.textContent = "未配对";
    }

    $("offline-banner").classList.toggle("hidden", !state.isDisconnected);
    $("offline-banner-text").textContent = state.connectionError || "控制端失联，界面已保留上次状态快照。";

    const bal = state.snapshot.usage && state.snapshot.usage.balance;
    $("sidebar-balance").textContent = typeof bal === "number" ? `${bal.toFixed(2)} CU` : "—";
    $("sidebar-rtt").textContent = state.rttMs !== null ? `${state.rttMs} ms` : "未测速";
    $("nav-workbench-dot").classList.toggle("hidden", !(sess.phase === "running" && sess.workbench_available));
  }

  function renderDashboard() {
    const sess = state.snapshot.session || {};
    const phase = sess.phase || "idle";
    const isActive = ACTIVE_PHASES.has(phase);
    const isRunning = phase === "running";
    const isReleasePending = phase === "release_pending";

    $("unpaired-callout").classList.toggle("hidden", Boolean(state.token));
    $("session-detail-text").textContent = detailZh(sess.detail);

    const pBadge = $("session-phase-badge");
    pBadge.className = "glass-badge";
    if (phase === "running" || phase === "stopped") pBadge.classList.add("badge-success");
    else if (phase === "failed") pBadge.classList.add("badge-danger");
    else if (phase === "stopping" || phase === "release_pending") pBadge.classList.add("badge-warning");
    else if (isActive) pBadge.classList.add("badge-info");
    else pBadge.classList.add("badge-muted");
    $("session-phase-text").textContent = PHASE_LABELS[phase] || phase;

    $("metric-gpu").textContent = sess.gpu_name || (sess.gpu ? `${sess.gpu}（待确认）` : "未分配");
    $("metric-queue").textContent = isRunning ? `运行 ${sess.queue_running || 0} · 排队 ${sess.queue_pending || 0}` : "—";
    $("metric-idle").textContent = isRunning
      ? `${formatDuration(sess.idle_seconds || 0)} / ${sess.idle_minutes || 30}m`
      : `阈值 ${sess.idle_minutes || 30}m`;
    $("metric-max-runtime").textContent = `${sess.max_runtime_minutes || 240} 分钟`;

    const pct = clampInt(sess.progress, 0, 100, 0);
    const showProg = isActive || (pct > 0 && pct < 100);
    $("deploy-progress-wrap").classList.toggle("hidden", !showProg);
    $("deploy-progress-pct").textContent = `${pct}%`;
    $("deploy-progress-bar").value = pct;

    // Notices (flush / release / error)
    const notices = $("session-notices");
    clearEl(notices);
    if (sess.flush === "confirmed") {
      notices.appendChild(el("div", { class: "notice-banner notice-success" }, "网盘写回已确认（flush: confirmed），输出缓存已落盘。"));
    } else if (sess.flush === "unconfirmed") {
      notices.appendChild(el("div", { class: "notice-banner notice-warning" }, "网盘写回未确认（flush: unconfirmed）：已优先释放避免计费，请核对作品是否已上云。"));
    }
    if (isReleasePending) {
      notices.appendChild(el("div", { class: "notice-banner notice-warning" }, "Colab 尚未确认释放该实例，控制端正在自动重试回收；确认前禁用重复开机。"));
    }
    if (sess.release_confirmed && (phase === "stopped" || phase === "failed")) {
      notices.appendChild(el("div", { class: "notice-banner notice-success" }, "Colab 已确认释放该实例（release_confirmed: true）。"));
    }
    if (sess.error) {
      notices.appendChild(el("div", { class: "notice-banner notice-danger" }, `错误摘要：${sess.error}`));
    }

    // Mounts
    const mounts = Array.isArray(sess.mounts) ? sess.mounts : [];
    $("session-mounts-wrap").classList.toggle("hidden", mounts.length === 0);
    const mountsList = $("session-mounts-list");
    clearEl(mountsList);
    mounts.forEach((m) => mountsList.appendChild(el("span", { class: "glass-badge badge-info" }, m)));

    $("btn-open-workbench-hero").classList.toggle("hidden", !(isRunning && sess.workbench_available));
    $("btn-stop-session").classList.toggle("hidden", !isActive || isReleasePending);
    $("btn-stop-session").disabled = phase === "stopping";
    $("running-idle-panel").classList.toggle("hidden", !isRunning);

    // GPU selector cards
    const gpuContainer = $("gpu-cards");
    clearEl(gpuContainer);
    (state.capabilities.gpu_choices || []).forEach((gpu) => {
      const btn = el("button", {
        type: "button",
        class: `gpu-card${state.selectedGpu === gpu ? " selected" : ""}`,
      });
      btn.disabled = isActive || !state.token;
      btn.appendChild(el("strong", {}, gpu));
      btn.appendChild(el("span", {}, GPU_SUBTITLES[gpu] || "目标规格"));
      btn.addEventListener("click", () => {
        state.selectedGpu = gpu;
        renderDashboard();
      });
      gpuContainer.appendChild(btn);
    });

    $("chk-high-memory").checked = state.highMemory;
    $("chk-high-memory").disabled = isActive;
    $("slider-idle").disabled = isActive;
    $("slider-max-runtime").disabled = isActive;
    $("label-idle-val").textContent = `${state.idleMinutes} 分钟`;
    $("label-max-runtime-val").textContent = `${state.maxRuntimeMinutes} 分钟`;

    $("release-pending-launch-guard").classList.toggle("hidden", !isReleasePending);
    $("launch-actions-row").classList.toggle("hidden", isReleasePending);

    const startBtn = $("btn-start-session");
    const pfOk = isPreflightValid();
    startBtn.disabled = !state.token || isActive || !pfOk;
    startBtn.textContent = pfOk ? `启动 ${state.selectedGpu} 实例` : "需先通过预检";
    $("btn-dashboard-preflight").disabled = !state.token;

    // Billing Usage
    const u = state.snapshot.usage || {};
    $("usage-balance").textContent = typeof u.balance === "number" ? `${u.balance.toFixed(2)} CU` : "—";
    $("usage-burn").textContent = typeof u.units_per_hour === "number" ? `${u.units_per_hour.toFixed(2)} CU/h` : "—";
    $("usage-active-count").textContent = `活跃分配：${u.active_assignments ?? 0} 个`;
    $("usage-stale-notice").classList.toggle("hidden", !u.stale);

    const g = state.snapshot.google || {};
    $("dash-drive-email").textContent = g.drive || "未授权";
    $("dash-colab-email").textContent = g.colab || "未授权";

    // Preflight summary
    const mapCount = Object.keys((state.snapshot.mappings && state.snapshot.mappings.folders) || {}).length;
    $("dash-mappings-count").textContent = `已配置 ${mapCount} 个目录分类`;
    const pfBox = $("dash-preflight-status");
    if (!state.preflight) {
      pfBox.className = "preflight-box muted-text";
      pfBox.textContent = "尚未执行预检，或修改映射后旧预检编号已失效。";
    } else if (state.preflight.ok && preflightRemainingSeconds() > 0) {
      pfBox.className = "notice-banner notice-success";
      pfBox.textContent = `预检通过 · 已解析 ${Object.keys(state.preflight.folders || {}).length} 个目录 · 剩余 ${formatDuration(preflightRemainingSeconds())}`;
    } else if (state.preflight.ok) {
      pfBox.className = "notice-banner notice-warning";
      pfBox.textContent = "上次预检已超过 10 分钟有效期，请重新预检。";
    } else {
      const errs = Object.entries(state.preflight.errors || {});
      pfBox.className = "notice-banner notice-danger";
      pfBox.textContent = `预检未通过（${errs.length} 项错误）：${errs.map(([k, v]) => `${k}: ${v}`).join("；")}`;
    }

    const pend = state.snapshot.archive_pending || 0;
    $("dash-archive-pending").textContent = pend > 0 ? `待同步网盘归档：${pend} 条` : "归档队列已清空";
  }

  function renderWorkbench() {
    const sess = state.snapshot.session || {};
    const ready = sess.phase === "running" && Boolean(sess.workbench_available);
    $("workbench-empty").classList.toggle("hidden", ready);
    $("workbench-ready").classList.toggle("hidden", !ready);

    if (!ready) {
      $("workbench-empty-desc").textContent =
        `当前阶段：${PHASE_LABELS[sess.phase] || "空闲待命"} · ${detailZh(sess.detail)}。工作台仅在实例进入 running 状态后通过独立 HTTPS 隧道直连加载，不经过控制机转发。`;
      return;
    }

    $("wb-gpu-text").textContent = sess.gpu_name || sess.gpu || "运行中";
    $("wb-queue-run").textContent = String(sess.queue_running || 0);
    $("wb-queue-pend").textContent = String(sess.queue_pending || 0);
    $("wb-idle-sec").textContent = formatDuration(sess.idle_seconds || 0);
    $("wb-health").textContent = sess.health || "ok";

    const wb = state.workbench;
    $("wb-url-display").textContent = !wb
      ? "正在获取入口…"
      : state.wbMaskUrl ? "https://••••••.trycloudflare.com" : wb.url;
    $("btn-wb-toggle-url").textContent = state.wbMaskUrl ? "显示地址" : "隐藏地址";
    $("wb-user-display").textContent = wb ? wb.username : "easycolab";
    $("wb-pass-display").textContent = !wb
      ? "—"
      : state.wbMaskPass ? "••••••••••••••••••••••••" : wb.password;
    $("btn-wb-toggle-pass").textContent = state.wbMaskPass ? "显示" : "隐藏";
    $("btn-wb-open-tab").disabled = !wb;
  }

  function renderMappings() {
    const locked = ACTIVE_PHASES.has(state.snapshot.session.phase);
    $("mappings-locked-banner").classList.toggle("hidden", !locked);
    ["input-krea-root", "btn-apply-krea", "select-map-category", "input-map-folder-id",
      "input-map-relative", "btn-add-mapping", "btn-save-mappings", "input-bundle-sha",
      "input-req-sha", "input-req-nodes", "input-req-models"].forEach((id) => {
      $(id).disabled = locked;
    });

    // Populate category dropdown
    const catSelect = $("select-map-category");
    const prevVal = catSelect.value || "loras";
    const allCats = ["logs", "bundle", "workflows", "input", "output", ...(state.capabilities.model_categories || [])];
    if (catSelect.options.length !== allCats.length) {
      clearEl(catSelect);
      allCats.forEach((c) => catSelect.appendChild(el("option", { value: c }, categoryZh(c))));
      catSelect.value = allCats.includes(prevVal) ? prevVal : "loras";
    }

    const entries = Object.entries(state.mappingsDraft.folders).sort(([a], [b]) => a.localeCompare(b));
    $("mappings-count-badge").textContent = String(entries.length);
    $("btn-reset-mappings").classList.toggle("hidden", !state.mappingsDirty);
    $("btn-save-mappings").textContent = state.mappingsDirty ? "保存映射 *" : "保存映射";
    $("btn-run-preflight").disabled = !state.token || state.mappingsDirty;

    const listEl = $("mappings-list");
    clearEl(listEl);
    if (!entries.length) {
      listEl.appendChild(el("p", { class: "muted-text" }, "暂未配置目录映射。请添加分类或套用上方 Krea 2 一键模板。"));
    } else {
      entries.forEach(([kind, b]) => {
        const pfErr = state.preflight && state.preflight.errors && state.preflight.errors[kind];
        const pfOk = state.preflight && state.preflight.folders && state.preflight.folders[kind];
        const row = el("div", {
          class: `list-row${pfErr ? " list-row-error" : pfOk ? " list-row-ok" : ""}`,
        });
        const main = el("div", { class: "list-row-main" });
        const titleRow = el("div", { class: "inline-controls" });
        titleRow.appendChild(el("div", { class: "list-row-title" }, categoryZh(kind)));
        if (WRITABLE_KINDS.has(kind)) {
          titleRow.appendChild(el("span", { class: "glass-badge badge-info" }, "需可写"));
        }
        const subText = b.relative ? `ID: ${b.folder_id}  /  ${b.relative}` : `ID: ${b.folder_id}`;
        main.appendChild(titleRow);
        main.appendChild(el("div", { class: "list-row-sub mono-text" }, subText));
        if (pfErr) {
          main.appendChild(el("div", { class: "list-row-sub text-danger" }, pfErr));
        } else if (pfOk) {
          main.appendChild(
            el("div", { class: "list-row-sub text-success" },
              `已核验：${pfOk.name} (${pfOk.writable ? "可写" : "只读"})`),
          );
        }
        row.appendChild(main);

        if (!locked) {
          const actions = el("div", { class: "list-row-actions" });
          const editBtn = el("button", { type: "button", class: "btn btn-secondary btn-sm" }, "编辑");
          editBtn.addEventListener("click", () => {
            $("select-map-category").value = kind;
            $("input-map-folder-id").value = b.folder_id;
            $("input-map-relative").value = b.relative || "";
          });
          const rmBtn = el("button", { type: "button", class: "btn btn-danger btn-sm" }, "移除");
          rmBtn.addEventListener("click", () => {
            delete state.mappingsDraft.folders[kind];
            state.mappingsDirty = true;
            renderMappings();
          });
          actions.appendChild(editBtn);
          actions.appendChild(rmBtn);
          row.appendChild(actions);
        }
        listEl.appendChild(row);
      });
    }

    // Preflight detailed report
    const report = $("preflight-report-body");
    clearEl(report);
    if (!state.preflight) {
      report.appendChild(el("p", { class: "muted-text" }, "保存映射后点击「执行开机前预检」，核验通过将获得 10 分钟有效的开机预检编号。"));
    } else {
      const rem = preflightRemainingSeconds();
      if (state.preflight.ok) {
        report.appendChild(
          el("div", { class: `notice-banner ${rem > 0 ? "notice-success" : "notice-warning"}` },
            rem > 0
              ? `全部核验通过 · 预检号 ${state.preflight.id.slice(0, 8)}… · 剩余 ${formatDuration(rem)}`
              : "预检已超过 10 分钟有效期，请重新预检"),
        );
      } else {
        const errs = Object.entries(state.preflight.errors || {});
        report.appendChild(el("div", { class: "notice-banner notice-danger" }, `发现 ${errs.length} 项未通过，当前无法开机（id 为 null）。`));
        errs.forEach(([k, msg]) => {
          report.appendChild(el("div", { class: "preflight-err-line" }, `• [${k}] ${msg}`));
        });
      }
      Object.entries(state.preflight.folders || {}).forEach(([k, f]) => {
        const line = el("div", { class: "row-between" });
        line.appendChild(el("span", {}, `${k} → ${f.name}`));
        line.appendChild(el("span", {
          class: `glass-badge ${f.writable ? "badge-success" : "badge-muted"}`,
        }, f.writable ? "可写" : "只读"));
        report.appendChild(line);
      });
    }
  }

  function renderDriveBrowser() {
    const crumbs = $("drive-breadcrumbs");
    clearEl(crumbs);
    state.driveStack.forEach((c, idx) => {
      const b = el("button", {
        type: "button",
        class: `crumb-btn${idx === state.driveStack.length - 1 ? " active" : ""}`,
      }, c.name);
      b.addEventListener("click", () => {
        state.driveStack = state.driveStack.slice(0, idx + 1);
        browseDrive(c.id, null, false);
      });
      crumbs.appendChild(b);
    });

    const cur = state.driveStack[state.driveStack.length - 1];
    const showUseCur = Boolean(cur && cur.id !== "root");
    $("drive-use-current-wrap").classList.toggle("hidden", !showUseCur);
    if (showUseCur) {
      $("btn-drive-use-current").textContent = `选用当前目录「${cur.name}」`;
    }

    $("drive-error-box").classList.toggle("hidden", !state.driveError);
    $("drive-error-box").textContent = state.driveError;

    const list = $("drive-folder-list");
    clearEl(list);
    if (!state.driveItems.length) {
      const msg = !state.snapshot.google.drive
        ? "请先在「连接 · 授权 · 密钥」完成 Google Drive 授权后再浏览目录。"
        : "此目录下无子文件夹，或点击右上角「刷新」加载。";
      list.appendChild(el("p", { class: "muted-text" }, msg));
    } else {
      state.driveItems.forEach((item) => {
        const row = el("div", { class: "list-row" });
        const main = el("div", { class: "list-row-main" });
        main.appendChild(el("div", { class: "list-row-title" }, item.name));
        main.appendChild(el("div", { class: "list-row-sub mono-text" }, `${item.writable ? "可写" : "只读"} · ${item.id}`));
        const actions = el("div", { class: "list-row-actions" });
        const openBtn = el("button", { type: "button", class: "btn btn-secondary btn-sm" }, "进入");
        openBtn.addEventListener("click", () => browseDrive(item.id, item.name, false));
        const pickBtn = el("button", { type: "button", class: "btn btn-primary btn-sm" }, "选用 ID");
        pickBtn.addEventListener("click", () => pickDriveFolderId(item.id, item.name));
        actions.appendChild(openBtn);
        actions.appendChild(pickBtn);
        row.appendChild(main);
        row.appendChild(actions);
        list.appendChild(row);
      });
    }
    $("btn-drive-more").classList.toggle("hidden", !state.driveNextPage);
  }

  function pickDriveFolderId(folderId, name) {
    $("input-map-folder-id").value = folderId;
    if (!$("input-krea-root").value.trim()) {
      $("input-krea-root").value = folderId;
    }
    showToast(`已选用目录「${name}」ID，可直接点击「添加 / 更新」或「套用模板」`);
  }

  function renderDownloads() {
    const sess = state.snapshot.session || {};
    const isRunning = sess.phase === "running";
    const tasks = Object.values(sess.tasks || {}).reverse();
    const hasRunning = tasks.some((t) => t.state === "running");

    $("downloads-not-running-banner").classList.toggle("hidden", isRunning);
    const submitBtn = $("btn-submit-download");
    submitBtn.disabled = !isRunning || hasRunning;
    submitBtn.textContent = !isRunning
      ? "需先启动实例"
      : hasRunning
        ? "已有下载运行中（单实例限 1 个）"
        : "提交至云端直写下载";

    // Target select
    const targetSel = $("dl-target");
    const targets = writableModelTargets();
    const prev = targetSel.value || "loras";
    clearEl(targetSel);
    targets.forEach((t) => targetSel.appendChild(el("option", { value: t }, categoryZh(t))));
    if (targets.includes(prev)) targetSel.value = prev;
    else if (targets.includes("loras")) targetSel.value = "loras";

    // Secrets readiness
    const sec = state.snapshot.secrets_configured || {};
    $("dl-civitai-badge").className = `glass-badge ${sec.civitai_key ? "badge-success" : "badge-muted"}`;
    $("dl-civitai-badge").textContent = `Civitai 密钥：${sec.civitai_key ? "已配置" : "未配置"}`;
    $("dl-hf-badge").className = `glass-badge ${sec.huggingface_token ? "badge-success" : "badge-muted"}`;
    $("dl-hf-badge").textContent = `HF Token：${sec.huggingface_token ? "已配置" : "未配置"}`;

    $("dl-tasks-count").textContent = String(tasks.length);
    const list = $("dl-tasks-list");
    clearEl(list);
    if (!tasks.length) {
      list.appendChild(el("p", { class: "muted-text" }, "当前实例尚无模型下载记录。"));
    } else {
      tasks.forEach((t) => {
        const card = el("div", { class: "glass-subtile" });
        const head = el("div", { class: "row-between" });
        head.appendChild(el("strong", { class: "mono-text" }, `任务 #${String(t.id || "").slice(0, 10)}`));
        const stClass = t.state === "succeeded" ? "badge-success" : t.state === "failed" ? "badge-danger" : "badge-info";
        const stText = t.state === "succeeded" ? "已完成并回读核验" : t.state === "failed" ? "失败" : "下载写入中";
        head.appendChild(el("span", { class: `glass-badge ${stClass}` }, stText));
        card.appendChild(head);

        const bytesText = t.total_bytes > 0
          ? `已传输：${formatBytes(t.bytes)} / ${formatBytes(t.total_bytes)}`
          : `已传输：${formatBytes(t.bytes)}`;
        card.appendChild(el("div", { class: "list-row-sub" }, bytesText));

        if (t.state === "running" && t.total_bytes > 0) {
          const pct = Math.min(100, Math.max(0, (t.bytes / t.total_bytes) * 100));
          card.appendChild(el("progress", { class: "glass-progress mt-8", value: pct.toFixed(1), max: "100" }));
        }
        if (t.sha256) {
          card.appendChild(el("div", { class: "list-row-sub mono-text text-success" }, `SHA-256: ${t.sha256}`));
        }
        if (t.error) {
          card.appendChild(el("div", { class: "list-row-sub text-danger" }, `错误：${t.error}`));
        }
        list.appendChild(card);
      });
    }
  }

  function renderEvents() {
    const rev = [...state.events].reverse();
    $("events-total-count").textContent = String(rev.length);
    $("logs-archive-badge").textContent = `待同步 ${state.snapshot.archive_pending || 0}`;

    // Dashboard mini events (latest 5)
    const mini = $("dash-events-list");
    clearEl(mini);
    const top5 = rev.slice(0, 5);
    if (!top5.length) {
      mini.appendChild(el("p", { class: "muted-text" }, "暂无事件记录"));
    } else {
      top5.forEach((ev) => mini.appendChild(buildEventRow(ev, true)));
    }

    // Full events timeline
    const full = $("events-full-list");
    clearEl(full);
    if (!rev.length) {
      full.appendChild(el("p", { class: "muted-text" }, "暂无事件日志。"));
    } else {
      rev.forEach((ev) => full.appendChild(buildEventRow(ev, false)));
    }
  }

  function buildEventRow(ev, compact) {
    const row = el("div", { class: `list-row${ev.error ? " list-row-error" : ""}` });
    const main = el("div", { class: "list-row-main" });
    const head = el("div", { class: "row-between" });
    head.appendChild(el("strong", { class: ev.error ? "text-danger" : "" }, ev.event || "event"));
    const ts = String(ev.at || "").replace("T", " ").replace("+00:00", "");
    head.appendChild(el("span", { class: "muted-label mono-text" }, compact ? ts.slice(-8) : ts));
    main.appendChild(head);

    const meta = [
      ev.detail ? detailZh(ev.detail) : null,
      ev.gpu ? `GPU: ${ev.gpu}` : null,
      typeof ev.progress === "number" ? `步骤 ${ev.progress}%` : null,
      ev.flush ? `写回: ${ev.flush}` : null,
      ev.reason ? `原因: ${ev.reason}` : null,
    ].filter(Boolean).join(" · ");
    if (meta) main.appendChild(el("div", { class: "list-row-sub" }, meta));
    if (ev.task) {
      const t = ev.task;
      const tLine = `下载: ${t.state || ""}${t.sha256 ? ` · SHA256: ${t.sha256.slice(0, 12)}…` : ""}${t.error ? ` · ${t.error}` : ""}`;
      main.appendChild(el("div", { class: "list-row-sub text-accent2" }, tLine));
    }
    if (ev.error) {
      main.appendChild(el("div", { class: "list-row-sub text-danger" }, `错误：${ev.error}`));
    }
    row.appendChild(main);
    return row;
  }

  function renderArchiveReceipts() {
    const list = $("archive-receipts-list");
    clearEl(list);
    if (!state.archiveReceipts.length) {
      list.appendChild(el("p", { class: "muted-text" }, "尚未提交反馈。"));
      return;
    }
    state.archiveReceipts.forEach((rec) => {
      const saved = rec.state === "saved_to_drive";
      const row = el("div", { class: `list-row${saved ? " list-row-ok" : ""}` });
      const main = el("div", { class: "list-row-main" });
      main.appendChild(el("div", { class: "list-row-title" }, `[${rec.category}] ${rec.preview}`));
      main.appendChild(
        el("div", {
          class: `list-row-sub ${saved ? "text-success" : "text-warning"}`,
        }, saved
          ? `已归档至 Google Drive · ${rec.saved_at || ""}`
          : "已写入本机队列 (queued_for_drive)，尚未确认写入网盘"),
      );
      row.appendChild(main);
      if (!saved) {
        const btn = el("button", { type: "button", class: "btn btn-secondary btn-sm" }, "查状态");
        btn.addEventListener("click", async () => {
          try {
            const res = await apiFetch("GET", `/v1/archives/${encodeURIComponent(rec.id)}`);
            rec.state = res.state || rec.state;
            rec.saved_at = res.saved_at || null;
            renderArchiveReceipts();
          } catch (err) {
            showToast(formatApiError(err), true);
          }
        });
        row.appendChild(btn);
      }
      list.appendChild(row);
    });
  }

  function renderSettings() {
    if (!$("input-server-url").matches(":focus")) {
      $("input-server-url").value = state.serverOrigin;
    }
    $("chk-session-storage").checked = state.rememberInSession;
    $("btn-clear-token").classList.toggle("hidden", !state.token);
    $("conn-error-box").classList.toggle("hidden", !state.connectionError);
    $("conn-error-box").textContent = state.connectionError;
    $("settings-rtt-hint").textContent = state.rttMs !== null
      ? `最近测得控制机往返时延：${state.rttMs} ms（单调计时器测得，非 Colab 显卡延迟）。`
      : "时延由浏览器单调计时器（performance.now）测得，表示到控制机的往返时延（非 Colab 显卡延迟）。";

    const sec = state.snapshot.secrets_configured || {};
    $("sec-civitai-status").className = `glass-badge ${sec.civitai_key ? "badge-success" : "badge-muted"}`;
    $("sec-civitai-status").textContent = sec.civitai_key ? "已配置" : "未配置";
    $("btn-clear-civitai").disabled = !state.token || !sec.civitai_key;

    $("sec-hf-status").className = `glass-badge ${sec.huggingface_token ? "badge-success" : "badge-muted"}`;
    $("sec-hf-status").textContent = sec.huggingface_token ? "已配置" : "未配置";
    $("btn-clear-hf").disabled = !state.token || !sec.huggingface_token;
  }

  function renderOAuth() {
    const g = state.snapshot.google || {};
    const active = ACTIVE_PHASES.has(state.snapshot.session.phase);
    $("oauth-drive-email").textContent = g.drive || "未授权";
    $("oauth-colab-email").textContent = g.colab || "未授权";
    $("oauth-active-lock").classList.toggle("hidden", !active);
    $("btn-begin-oauth").disabled = !state.token || active;

    const flow = state.loginFlow;
    $("oauth-start-wrap").classList.toggle("hidden", Boolean(flow));
    $("oauth-flow-panel").classList.toggle("hidden", !flow);
    if (flow) {
      $("oauth-step-desc").textContent =
        flow.step === "drive"
          ? "第 1 步：请在新标签页完成 Google Drive 授权（自动轮询进度中）…"
          : flow.step === "colab"
            ? "第 2 步：请打开 Colab 授权页面，复制 Google 显示的一次性授权码并粘贴提交。"
            : "授权未完成或已过期，请取消后重新发起。";
      $("oauth-code-wrap").classList.toggle("hidden", flow.step !== "colab");
    }
  }

  function syncMappingInputsFromDraft() {
    $("input-bundle-sha").value = state.mappingsDraft.bundle_sha256 || "";
    $("input-req-sha").value = state.mappingsDraft.requirements_sha256 || "";
    $("input-req-nodes").value = (state.mappingsDraft.required_nodes || []).join(", ");
    const lines = [];
    Object.entries(state.mappingsDraft.required_models || {})
      .sort(([a], [b]) => a.localeCompare(b))
      .forEach(([k, files]) => files.forEach((f) => lines.push(`${k}:${f}`)));
    $("input-req-models").value = lines.join("\n");
  }

  function syncDraftFromMappingInputs() {
    state.mappingsDraft.bundle_sha256 = $("input-bundle-sha").value.trim();
    state.mappingsDraft.requirements_sha256 = $("input-req-sha").value.trim();
    state.mappingsDraft.required_nodes = $("input-req-nodes").value
      .split(/[,，\n]/)
      .map((s) => s.trim())
      .filter(Boolean);
    const reqModels = {};
    $("input-req-models").value
      .split(/\r?\n/)
      .map((l) => l.trim())
      .filter(Boolean)
      .forEach((line) => {
        const idx = line.indexOf(":");
        if (idx <= 0 || idx >= line.length - 1) return;
        const cat = line.slice(0, idx).trim();
        const file = line.slice(idx + 1).trim();
        if (!reqModels[cat]) reqModels[cat] = [];
        if (!reqModels[cat].includes(file)) reqModels[cat].push(file);
      });
    state.mappingsDraft.required_models = reqModels;
  }

  function clampInt(val, min, max, fallback) {
    const n = parseInt(val, 10);
    if (Number.isNaN(n)) return fallback;
    return Math.min(max, Math.max(min, n));
  }

  async function copyToClipboard(text, label) {
    try {
      await navigator.clipboard.writeText(text);
      showToast(`已复制${label}`);
    } catch {
      showToast(`复制失败，请手动选中复制${label}`, true);
    }
  }

  // ==================== Event Bindings ====================

  function bindEvents() {
    // Navigation & jump shortcuts
    document.querySelectorAll("[data-nav]").forEach((btn) => {
      btn.addEventListener("click", () => switchSection(btn.dataset.nav));
    });
    document.querySelectorAll("[data-jump]").forEach((btn) => {
      btn.addEventListener("click", () => switchSection(btn.dataset.jump));
    });

    // Dual-theme switches
    document.querySelectorAll("[data-theme-set]").forEach((btn) => {
      btn.addEventListener("click", () => applyTheme(btn.dataset.themeSet));
    });

    $("toast-banner").addEventListener("click", () => $("toast-banner").classList.add("hidden"));
    $("top-refresh-btn").addEventListener("click", () => refreshState(false));
    $("offline-retry-btn").addEventListener("click", () => refreshState(false));
    $("btn-refresh-hero").addEventListener("click", () => refreshState(false));
    $("btn-wb-refresh-state").addEventListener("click", () => refreshState(false));
    $("btn-refresh-usage").addEventListener("click", () => refreshUsage());

    // Launch controls
    $("chk-high-memory").addEventListener("change", (e) => { state.highMemory = e.target.checked; });
    $("slider-idle").addEventListener("input", (e) => {
      state.idleMinutes = clampInt(e.target.value, 5, 120, 30);
      $("label-idle-val").textContent = `${state.idleMinutes} 分钟`;
    });
    $("slider-max-runtime").addEventListener("input", (e) => {
      state.maxRuntimeMinutes = clampInt(e.target.value, 20, 720, 240);
      $("label-max-runtime-val").textContent = `${state.maxRuntimeMinutes} 分钟`;
    });
    $("running-idle-slider").addEventListener("input", (e) => {
      $("running-idle-val").textContent = String(clampInt(e.target.value, 5, 120, 30));
    });
    $("btn-apply-running-idle").addEventListener("click", applyRunningIdle);
    $("btn-dashboard-preflight").addEventListener("click", runPreflight);
    $("btn-start-session").addEventListener("click", startSession);

    // Stop confirmation modal
    const openStopModal = () => {
      const busy = Boolean(state.snapshot.session && state.snapshot.session.busy);
      $("stop-modal-body").textContent = busy
        ? "检测到工作台队列或模型下载正在运行。停机将尽量等待 Google Drive 缓存写回并释放显卡，请等待 release_confirmed 确认。"
        : "停机将关闭 ComfyUI、尽量等待 Google Drive 缓存写回并通知 Colab 释放显卡以停止计费。";
      $("stop-modal").classList.remove("hidden");
    };
    $("btn-stop-session").addEventListener("click", openStopModal);
    $("btn-wb-stop").addEventListener("click", openStopModal);
    $("stop-modal-cancel").addEventListener("click", () => $("stop-modal").classList.add("hidden"));
    $("stop-modal-confirm").addEventListener("click", () => {
      $("stop-modal").classList.add("hidden");
      stopSession();
    });

    // Workbench
    $("btn-open-workbench-hero").addEventListener("click", () => {
      switchSection("workbench");
    });
    $("btn-wb-toggle-url").addEventListener("click", () => {
      state.wbMaskUrl = !state.wbMaskUrl;
      renderWorkbench();
    });
    $("btn-wb-toggle-pass").addEventListener("click", () => {
      state.wbMaskPass = !state.wbMaskPass;
      renderWorkbench();
    });
    $("btn-wb-copy-user").addEventListener("click", () => {
      if (state.workbench) copyToClipboard(state.workbench.username, "工作台用户名");
    });
    $("btn-wb-copy-pass").addEventListener("click", () => {
      if (state.workbench) copyToClipboard(state.workbench.password, "工作台密码");
    });
    $("btn-wb-open-tab").addEventListener("click", () => {
      if (!state.workbench) return;
      // Password is NEVER placed in URL; browser shows native HTTP Basic Auth prompt
      window.open(state.workbench.url, "_blank", "noopener,noreferrer");
    });
    $("btn-wb-reload-creds").addEventListener("click", loadWorkbench);

    // Mappings & Drive browser
    $("btn-apply-krea").addEventListener("click", () => {
      const rootId = $("input-krea-root").value.trim();
      if (!FOLDER_ID_REGEX.test(rootId)) {
        showToast("请输入或从右侧网盘点选有效的 8–160 位 Folder ID", true);
        return;
      }
      state.mappingsDraft = krea2Preset(rootId);
      state.mappingsDirty = true;
      syncMappingInputsFromDraft();
      renderMappings();
      showToast("已套用 Krea 2 推荐映射模板，点击「保存映射」后执行预检");
    });
    $("btn-add-mapping").addEventListener("click", () => {
      const cat = $("select-map-category").value;
      const fid = $("input-map-folder-id").value.trim();
      const rel = $("input-map-relative").value.trim();
      if (!FOLDER_ID_REGEX.test(fid)) { showToast("folder_id 须为 8–160 位字母/数字/_/-", true); return; }
      if (!isValidRelativePath(rel)) { showToast("相对路径禁止绝对路径前缀、.. 或非法符号", true); return; }
      state.mappingsDraft.folders[cat] = { folder_id: fid, relative: rel };
      state.mappingsDirty = true;
      renderMappings();
    });
    ["input-bundle-sha", "input-req-sha", "input-req-nodes", "input-req-models"].forEach((id) => {
      $(id).addEventListener("input", () => {
        syncDraftFromMappingInputs();
        state.mappingsDirty = true;
        renderMappings();
      });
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
      const cur = state.driveStack[state.driveStack.length - 1];
      browseDrive(cur ? cur.id : "root", null, !cur || cur.id === "root");
    });
    $("btn-drive-use-current").addEventListener("click", () => {
      const cur = state.driveStack[state.driveStack.length - 1];
      if (cur && cur.id !== "root") pickDriveFolderId(cur.id, cur.name);
    });
    $("btn-drive-more").addEventListener("click", () => {
      const cur = state.driveStack[state.driveStack.length - 1];
      if (state.driveNextPage) browseDrive(cur ? cur.id : "root", null, false, state.driveNextPage);
    });

    // Downloads
    document.querySelectorAll("[data-dl-source]").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.downloadSource = btn.dataset.dlSource;
        document.querySelectorAll("[data-dl-source]").forEach((b) => {
          b.classList.toggle("active", b.dataset.dlSource === state.downloadSource);
        });
        $("dl-fields-civitai").classList.toggle("hidden", state.downloadSource !== "civitai");
        $("dl-fields-huggingface").classList.toggle("hidden", state.downloadSource !== "huggingface");
        $("dl-fields-direct").classList.toggle("hidden", state.downloadSource !== "direct");
      });
    });
    $("btn-submit-download").addEventListener("click", submitDownload);

    // Events & Feedback
    $("select-events-limit").addEventListener("change", (e) => {
      state.eventsLimit = clampInt(e.target.value, 1, 250, 70);
      refreshEvents(false);
    });
    $("btn-refresh-events").addEventListener("click", () => refreshEvents(false));
    $("btn-submit-feedback").addEventListener("click", submitFeedback);

    // Settings: Pairing, Ping, OAuth, Secrets
    $("btn-toggle-token-vis").addEventListener("click", () => {
      const inp = $("input-pairing-token");
      const show = inp.type === "password";
      inp.type = show ? "text" : "password";
      $("btn-toggle-token-vis").textContent = show ? "隐藏" : "显示";
    });
    $("chk-session-storage").addEventListener("change", (e) => {
      state.rememberInSession = e.target.checked;
      if (state.rememberInSession && state.token) {
        sessionStorage.setItem("easycolab_pairing_token", state.token);
      } else {
        sessionStorage.removeItem("easycolab_pairing_token");
      }
    });
    $("btn-save-connect").addEventListener("click", () => {
      try {
        const origin = validateOrigin($("input-server-url").value);
        const rawTok = $("input-pairing-token").value.trim();
        const effectiveTok = rawTok || state.token;
        if (!TOKEN_REGEX.test(effectiveTok)) {
          throw new Error("配对令牌须为 32–128 位字母、数字、下划线或短横线");
        }
        state.serverOrigin = origin;
        state.token = effectiveTok;
        localStorage.setItem("easycolab_server_origin", origin);
        if (state.rememberInSession) {
          sessionStorage.setItem("easycolab_pairing_token", effectiveTok);
        } else {
          sessionStorage.removeItem("easycolab_pairing_token");
        }
        $("input-pairing-token").value = "";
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
        state.connectionError = "";
        renderAll();
        showToast(`控制机往返时延 ${state.rttMs} ms`);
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
      sessionStorage.removeItem("easycolab_pairing_token");
      renderAll();
      showToast("已清除当前会话的配对令牌");
    });

    $("btn-begin-oauth").addEventListener("click", beginGoogleOAuth);
    $("btn-oauth-open-url").addEventListener("click", () => {
      if (!state.loginFlow) return;
      const url = state.loginFlow.step === "colab" ? state.loginFlow.colabUrl : state.loginFlow.driveUrl;
      if (url) window.open(url, "_blank", "noopener,noreferrer");
    });
    $("btn-oauth-poll").addEventListener("click", pollGoogleOAuthOnce);
    $("btn-oauth-complete").addEventListener("click", completeGoogleOAuth);
    $("btn-oauth-cancel").addEventListener("click", () => {
      clearInterval(state.loginPollTimer);
      state.loginFlow = null;
      renderOAuth();
    });

    $("btn-save-civitai").addEventListener("click", () => {
      const val = $("input-civitai-key").value.trim();
      if (!val) return;
      $("input-civitai-key").value = "";
      updateSecret("civitai_key", val);
    });
    $("btn-clear-civitai").addEventListener("click", () => updateSecret("civitai_key", null));
    $("btn-save-hf").addEventListener("click", () => {
      const val = $("input-hf-token").value.trim();
      if (!val) return;
      $("input-hf-token").value = "";
      updateSecret("huggingface_token", val);
    });
    $("btn-clear-hf").addEventListener("click", () => updateSecret("huggingface_token", null));

    // 1s ticker to keep preflight 10-minute countdown accurate
    setInterval(() => {
      if (state.preflight && state.preflight.ok) {
        renderDashboard();
        renderMappings();
      }
    }, 1000);
  }

  // ==================== Bootstrap ====================

  applyTheme(state.theme);
  bindEvents();
  syncMappingInputsFromDraft();
  renderAll();
  if (state.token) {
    connectAndSync(false);
  }
})();
