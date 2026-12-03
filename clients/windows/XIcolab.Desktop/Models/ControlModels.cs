using System.Net;
using System.Net.Sockets;
using System.Text.Json;
using System.Text.RegularExpressions;
using Xi.XIcolab.Desktop.Localization;

namespace Xi.XIcolab.Desktop.Models;

public enum SessionPhase
{
    Idle,
    Queued,
    Allocating,
    Booting,
    Running,
    Stopping,
    ReleasePending,
    Stopped,
    Failed
}

public enum DownloadSourceKind
{
    Auto,
    Direct,
    HuggingFace,
    Civitai
}

public sealed record ParsedDownloadLink(
    string Source,
    string BadgeText,
    bool NeedsCivitaiKey,
    bool IsValid,
    string? Hint);

public static class DownloadLinkParser
{
    private static readonly Regex CivitaiDownloadRx = new(@"/api/download/models/(\d+)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static readonly Regex CivitaiModelRx = new(@"/models/(\d+)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static readonly Regex CivitaiVerQueryRx = new(@"[?&]modelVersionId=(\d+)", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
    private static readonly Regex HfFileRx = new(@"^/([^/]+/[^/]+)/(?:blob|resolve|raw)/([^/]+)/(.+)$", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    public static ParsedDownloadLink Inspect(string? rawInput)
    {
        var en = Loc.Current.IsEn;
        var text = (rawInput ?? "").Trim();
        if (text.Length == 0)
            return new("auto", "", false, false, null);

        if (text.All(char.IsDigit) && text.Length >= 3)
        {
            return new("civitai",
                en ? $"Detected: Civitai Version #{text}" : $"已识别：Civitai 版本 #{text}",
                true, true, null);
        }

        if (!Uri.TryCreate(text, UriKind.Absolute, out var uri) || uri.Scheme != "https")
        {
            return new("auto",
                en ? "Please paste a valid https:// link (or Civitai numeric ID)" : "请粘贴有效的 https:// 链接（或 Civitai 版本数字 ID）",
                false, false, null);
        }

        var host = uri.Host.ToLowerInvariant();
        if (host is "civitai.com" or "www.civitai.com" or "civitai.red" or "www.civitai.red")
        {
            var dl = CivitaiDownloadRx.Match(uri.AbsolutePath);
            if (dl.Success)
                return new("civitai", en ? $"Detected: Civitai Download · Version #{dl.Groups[1].Value}" : $"已识别：Civitai 下载链接 · 版本 #{dl.Groups[1].Value}", true, true, null);
            var qs = CivitaiVerQueryRx.Match(uri.Query);
            if (qs.Success)
                return new("civitai", en ? $"Detected: Civitai Model · Version #{qs.Groups[1].Value}" : $"已识别：Civitai 模型 · 版本 #{qs.Groups[1].Value}", true, true, null);
            var mod = CivitaiModelRx.Match(uri.AbsolutePath);
            if (mod.Success)
                return new("civitai", en ? $"Detected: Civitai Model #{mod.Groups[1].Value} (latest version)" : $"已识别：Civitai 模型 #{mod.Groups[1].Value}（自动选最新版）", true, true, null);
            return new("civitai", en ? "Paste a Civitai model page or download link" : "请粘贴 Civitai 模型页或下载链接", true, false, null);
        }

        if (host is "huggingface.co" or "www.huggingface.co")
        {
            var hf = HfFileRx.Match(Uri.UnescapeDataString(uri.AbsolutePath));
            if (hf.Success)
                return new("huggingface", en ? $"Detected: Hugging Face · {hf.Groups[1].Value}" : $"已识别：Hugging Face · {hf.Groups[1].Value}", false, true, null);
            return new("huggingface", en ? "Paste a specific Hugging Face file URL (/blob/ or /resolve/)" : "请粘贴 Hugging Face 具体文件链接（含 /blob/ 或 /resolve/）", false, false, null);
        }

        return new("direct", en ? $"Detected: Direct HTTPS ({host})" : $"已识别：HTTPS 直链 ({host})", false, true, null);
    }
}

public static class PhaseHelpers
{
    public static SessionPhase Parse(string? wire) => wire switch
    {
        "queued" => SessionPhase.Queued,
        "allocating" => SessionPhase.Allocating,
        "booting" => SessionPhase.Booting,
        "running" => SessionPhase.Running,
        "stopping" => SessionPhase.Stopping,
        "release_pending" => SessionPhase.ReleasePending,
        "stopped" => SessionPhase.Stopped,
        "failed" => SessionPhase.Failed,
        _ => SessionPhase.Idle
    };

    public static bool IsActive(this SessionPhase phase) => phase is
        SessionPhase.Queued or SessionPhase.Allocating or SessionPhase.Booting or
        SessionPhase.Running or SessionPhase.Stopping or SessionPhase.ReleasePending;

    public static string Label(this SessionPhase phase, bool? enOverride = null)
    {
        bool en = enOverride ?? Loc.Current.IsEn;
        return phase switch
        {
            SessionPhase.Idle => en ? "Idle" : "空闲待命",
            SessionPhase.Queued => en ? "Queued" : "排队准备中",
            SessionPhase.Allocating => en ? "Allocating" : "正在申请实例",
            SessionPhase.Booting => en ? "Setting Up" : "正在部署环境",
            SessionPhase.Running => en ? "Running" : "运行中",
            SessionPhase.Stopping => en ? "Stopping" : "正在保存并关机",
            SessionPhase.ReleasePending => en ? "Releasing" : "等待释放确认",
            SessionPhase.Stopped => en ? "Stopped" : "已安全释放",
            SessionPhase.Failed => en ? "Stopped (Error)" : "启动未完成",
            _ => en ? "Idle" : "空闲待命"
        };
    }

    public static string LabelZh(this SessionPhase phase) => phase.Label(enOverride: false);

    public static string DetailText(string? detail, bool? enOverride = null)
    {
        bool en = enOverride ?? Loc.Current.IsEn;
        return detail switch
        {
            null or "" => en ? "Ready to launch" : "等待启动",
            "preflight_recheck" or "verifying_account_and_folders" => en ? "Checking account and Drive folders" : "正在核对账号与网盘目录",
            "resolving_drive_folders" => en ? "Resolving Drive folders" : "正在定位网盘目录",
            "requesting_selected_gpu" => en ? "Requesting cloud runtime from Colab" : "正在向 Colab 申请实例",
            "retrying_allocation" => en ? "Colab is busy (503). Automatically retrying allocation..." : "Colab 暂时繁忙（503），正在自动重试开卡…",
            "uploading_worker" => en ? "Preparing cloud runtime agent" : "正在准备云端启动环境",
            "checking_drive_broker" or "drive_broker_reachable" => en ? "Connecting Drive access channel" : "正在建立网盘访问通道",
            "booting" or "worker_started" => en ? "Runtime started" : "云端环境已启动",
            "checking_gpu_and_tools" => en ? "Checking hardware and installing tools" : "正在检查硬件并安装工具",
            "mounting_drive" => en ? "Connecting Google Drive folders" : "正在挂载 Google Drive 目录",
            "installing_comfy" or "restoring_comfyui" => en ? "Installing ComfyUI and dependencies" : "正在安装 ComfyUI 与依赖",
            "installing_plugin_nodes" => en ? "Installing enabled plugin custom nodes and configs" : "正在安装已启用插件的自定义节点与配置",
            "caching_required_models" => en ? "Caching core models to local SSD" : "正在预热核心模型到本地高速盘",
            "starting_comfy" or "starting_and_verifying_comfyui" => en ? "Starting ComfyUI and verifying nodes" : "正在启动 ComfyUI 并自检节点",
            "checking_authenticated_tunnel" or "waiting_public_tunnel" => en ? "Waiting for secure tunnel to go live..." : "正在等待安全访问通道就绪，马上就好～",
            "ready" => en ? "Ready to use" : "已准备就绪",
            "stop_requested" => en ? "Stopping instance" : "正在保存并关机",
            "stop_requested_during_allocation" => en ? "Canceling allocation" : "正在取消开卡并释放",
            "draining_drive_writes" => en ? "Flushing pending Drive writes" : "正在同步网盘缓存",
            "drive_flush_confirmed" => en ? "All Drive writes saved" : "网盘文件已全部写回",
            "drive_flush_unconfirmed" => en ? "Released before full sync confirmation" : "已优先释放，请检查最新输出",
            "release_confirmed" => en ? "Instance released" : "实例已安全释放",
            "release_unconfirmed" => en ? "Waiting for release confirmation" : "正在确认释放",
            "colab_assignment_ended" => en ? "Cloud session ended" : "云端会话已结束",
            "preflight_failed" => en ? "Drive folder check failed" : "网盘目录检查未通过",
            "compute_units_required" => en ? "Positive Colab compute units required for GPU mode" : "GPU 模式需要 Colab 算力余额大于 0",
            "startup_timeout" => en ? "Setup timed out; instance released" : "部署超时，已自动释放",
            "worker_failed" => en ? "Runtime setup encountered an error" : "云端部署遇到一点问题",
            "worker_health_lost" => en ? "Runtime connection lost; released automatically" : "云端实例断开，已自动释放",
            "controller_restarted" => en ? "Controller restarted; cleaning up previous instance" : "服务重启，正在回收旧实例",
            "controller_shutdown" => en ? "Controller shutting down" : "服务关闭，正在回收实例",
            _ => detail
        };
    }

    public static string DetailZh(string? detail) => DetailText(detail, enOverride: false);

    public static string EventTitle(string? ev, bool? enOverride = null)
    {
        bool en = enOverride ?? Loc.Current.IsEn;
        return ev switch
        {
            null or "" => en ? "Activity" : "系统动态",
            "session_queued" => en ? "Launch queued" : "已提交启动任务",
            "session_allocating" => en ? "Allocating runtime" : "申请云端实例",
            "session_booting" => en ? "Setting up runtime" : "部署运行环境",
            "session_running" => en ? "Instance ready" : "实例已就绪",
            "session_stopping" => en ? "Stopping instance" : "正在停止实例",
            "session_release_pending" => en ? "Releasing instance" : "等待释放确认",
            "session_stopped" => en ? "Instance released" : "实例已安全释放",
            "session_failed" => en ? "Launch failed" : "启动未完成",
            "download_queued" => en ? "Download started" : "已开始下载模型",
            "download_succeeded" => en ? "Download completed" : "模型已保存到网盘",
            "download_failed" => en ? "Download failed" : "模型下载未完成",
            "feedback" => en ? "Feedback sent" : "已发送反馈",
            "plugin_installed" => en ? "Plugin installed" : "已安装插件",
            "plugin_updated" => en ? "Plugin updated" : "已更新插件",
            "plugin_uninstalled" => en ? "Plugin uninstalled" : "已卸载插件",
            "monitor_internal_error" => en ? "Background check notice" : "后台巡检短暂波动",
            _ => ev
        };
    }

    public static string EventTitleZh(string? ev) => EventTitle(ev, enOverride: false);

    public static bool IsSoftTunnelWait(string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) return false;
        var lower = text.ToLowerInvariant();
        return lower.Contains("public comfyui tunnel")
            || lower.Contains("checking_authenticated_tunnel")
            || lower.Contains("waiting_public_tunnel")
            || lower.Contains("retrying_allocation");
    }

    public static string FriendlyError(string? code, string? rawMessage = null, bool? enOverride = null)
    {
        bool en = enOverride ?? Loc.Current.IsEn;
        var raw = rawMessage?.Trim() ?? "";
        if (IsSoftTunnelWait(raw) || code is "checking_authenticated_tunnel" or "waiting_public_tunnel")
            return en ? "Waiting for the secure public tunnel to go live..." : "正在等待安全访问通道就绪，马上就好～";
        if (code == "retrying_allocation")
            return en ? "Colab is temporarily busy (503). Automatically retrying..." : "Colab 暂时繁忙（503），正在自动重试开卡…";

        var normCode = (code ?? "").Trim().ToLowerInvariant();
        if (en)
        {
            return normCode switch
            {
                "unauthorized" => "Invalid or expired pairing token. Please check Settings.",
                "oauth_not_configured" => "Import your Google Drive Desktop OAuth JSON in Settings first.",
                "invalid_oauth_json" => string.IsNullOrWhiteSpace(raw) ? "Invalid Google Drive OAuth JSON or credentials." : raw,
                "dev_mode_disabled" => "Enable Dev Mode (--dev-mode) in Settings or server startup before syncing ComfyUI core files.",
                "oauth_invalid_callback" => "Invalid callback URL. Paste the full browser address containing state and code parameters.",
                "oauth_invalid_state" => "Invalid or expired OAuth state. Please start authorization again.",
                "oauth_session_missing" => "Sign-in session expired. Start a new authorization flow.",
                "oauth_step" => "Complete Step 1 (Google Drive consent) before Colab consent.",
                "google_auth_required" => "Please authorize Google Drive and Colab in Settings first.",
                "google_sign_in_required" => "Google authorization is missing or expired. Re-authorize in Settings.",
                "google_grant_rejected" => "Google authorization expired or was rejected (Testing-mode OAuth refresh tokens expire after 7 days). Re-authorize in Settings.",
                "google_identity_unavailable" => "Could not retrieve Google account identity. Please retry.",
                "google_scopes_missing" => "Missing required Google scopes. Re-authorize and grant all requested Drive/Colab permissions.",
                "google_unavailable" => "Could not reach Google auth servers. Check controller network or proxy.",
                "drive_scope_not_isolated" => "Drive and Colab authorization scopes conflict. Please restart two-step sign-in.",
                "drive_missing" => "Drive folder or file does not exist or is not accessible.",
                "drive_denied" => "The signed-in Google account cannot access this Drive item.",
                "drive_unavailable" => "Google Drive is temporarily unavailable. Please retry.",
                "drive_not_folder" => "The selected Drive item is not a readable folder.",
                "drive_read_only" => "The selected Drive folder is read-only.",
                "drive_ambiguous" => "Multiple Drive folders match this path. Bind the exact folder ID instead.",
                "drive_missing_child" => string.IsNullOrWhiteSpace(raw) ? "Required Drive child item was not found." : raw,
                "bundle_digest" => "ComfyUI bundle SHA-256 digest does not match your mapping.",
                "broker_not_listening" => "Local Drive token broker is not listening.",
                "broker_not_reachable" => "Cloud runtime could not reach the Drive broker tunnel.",
                "cloudflared_missing" => "cloudflared is missing on the controller host.",
                "mappings_incomplete" => "Folder mappings are incomplete. Configure a writable logs folder first.",
                "preflight_required" => "Drive check expired. Run Drive Check again or launch directly.",
                "preflight_failed" => "Drive folder verification failed. Please check folder permissions.",
                "session_active" => "Stop active instances before changing this setting.",
                "too_many_sessions" => "Maximum number of concurrent instances reached.",
                "cpu_mode_no_canvas" => "CPU Download Mode does not run a ComfyUI canvas.",
                "compute_units_required" => "GPU mode requires positive Colab compute units. You can still use CPU Download Mode.",
                "colab_capacity" => "This runtime type is currently unavailable on Colab. Try again later or pick another tier.",
                "colab_allocation_503" or "colab_allocation_http" => "Colab could not allocate the runtime after retries. Please try again shortly.",
                "colab_allocation_timeout" => "Allocation timed out. Checking account status to ensure no orphan instance remains.",
                "colab_allocation_connection" => "Network error while contacting Google Colab. Check your connection and retry.",
                "colab_usage_unavailable" => "Could not check Colab compute unit balance. Please retry.",
                "worker_not_running" => "The selected instance is not running yet.",
                "worker_busy" => "Another download is currently running on this instance.",
                "download_mapping_required" => "Configure a writable Drive folder for this model category first.",
                "invalid_source" => string.IsNullOrWhiteSpace(raw) ? "Please check the download link format." : raw,
                "plugin_conflict" => string.IsNullOrWhiteSpace(raw) ? "Enabled plugins have conflicting nodes or ComfyUI commits." : raw,
                "plugin_deploy_busy" => "Another plugin deployment job is already in progress.",
                "plugin_manifest_not_found" => string.IsNullOrWhiteSpace(raw) ? "Could not find xicolab-plugin.json in this repository." : raw,
                "plugin_invalid_manifest" => string.IsNullOrWhiteSpace(raw) ? "Invalid xicolab-plugin.json manifest." : raw,
                "plugin_root_required" => string.IsNullOrWhiteSpace(raw) ? "Specify a shared Drive root folder ID or map missing categories first." : raw,
                "plugin_missing_folders" => string.IsNullOrWhiteSpace(raw) ? "Missing Drive folder mappings required by this plugin." : raw,
                "validation_error" => "Please check the form fields and try again.",
                _ => !string.IsNullOrWhiteSpace(raw) ? raw : "Request failed. Open Logs for details."
            };
        }

        var byCode = normCode switch
        {
            "unauthorized" => "配对令牌不太对哦，请到设置页重新填写一下～",
            "oauth_not_configured" => "本机直连模式需先在设置页导入你的 Google Drive OAuth JSON（Client ID 与 Secret）哦～",
            "invalid_oauth_json" => string.IsNullOrWhiteSpace(raw) ? "Google Drive OAuth JSON 或凭据格式无效，请检查后重试～" : raw,
            "dev_mode_disabled" => "核心源码热同步默认关闭，请先开启开发者模式（--dev-mode）再重试～",
            "oauth_invalid_callback" => "回调地址无效，请从浏览器地址栏复制包含 state 和 code 参数的完整链接～",
            "oauth_invalid_state" => "授权回调状态已失效，请重新发起 Google 授权～",
            "oauth_session_missing" => "本次授权会话已过期，请点击「开始授权」重试～",
            "oauth_step" => "请先完成第 1 步 Google Drive 授权，再进行 Colab 授权～",
            "google_auth_required" => "还没有完成 Google Drive 和 Colab 授权哦，请先去设置页授权～",
            "google_sign_in_required" => "Google 账号授权已失效，请前往设置页重新授权～",
            "google_grant_rejected" => "Google 授权已过期或被拒绝（测试态 OAuth 刷新令牌 7 天会自动失效），请前往设置页重新授权～",
            "google_identity_unavailable" => "暂时无法获取 Google 账号信息，请稍后重试～",
            "google_scopes_missing" => "授权权限不完整，请重新授权并勾选所需的 Drive / Colab 权限～",
            "google_unavailable" => "连接 Google 认证服务失败，请检查控制端网络或代理～",
            "drive_scope_not_isolated" => "Drive 与 Colab 授权范围冲突，请重新发起双步授权～",
            "drive_missing" => "网盘中找不到该文件或目录，请确认 ID 是否正确～",
            "drive_denied" => "当前 Google 账号无权访问该网盘目录～",
            "drive_unavailable" => "Google Drive 接口暂时繁忙，请稍后重试～",
            "drive_not_folder" => "所选网盘项目不是有效的可读文件夹～",
            "drive_read_only" => "所选网盘目录为只读，无法写入文件或模型～",
            "drive_ambiguous" => "网盘中存在多个同名子目录，请直接绑定具体目录 ID～",
            "drive_missing_child" => "指定的网盘子目录或文件不存在～",
            "bundle_digest" => "网盘镜像包的 SHA-256 校验值与配置不一致～",
            "broker_not_listening" => "本地网盘中继服务未启动，请检查控制端运行状态～",
            "broker_not_reachable" => "云端实例暂时无法连接网盘通道，请检查网络或 cloudflared～",
            "cloudflared_missing" => "控制端未安装 cloudflared，无法建立网盘安全通道～",
            "mappings_incomplete" => "网盘目录映射还没配齐哦，请先设置可写的日志目录～",
            "preflight_required" => "刚才的网盘自检已过期，可直接开机或重新自检～",
            "preflight_failed" => "网盘目录或权限有变化，请到网盘目录页检查一下～",
            "session_active" => "请先停止所有运行中的实例再修改此项配置～",
            "too_many_sessions" => "同时运行的实例数量已达上限，请先停止一台不需要的实例～",
            "cpu_mode_no_canvas" => "无卡下载模式（CPU）仅用于高速下载模型，不运行 ComfyUI 画布哦～",
            "compute_units_required" => "GPU 模式需要 Colab 算力余额大于 0；如果只是下载模型，可以直接选「CPU 无卡下载模式」哦～",
            "colab_capacity" => "Colab 这会儿该型号显卡名额紧张，可以稍后再试或换一款显卡～",
            "colab_allocation_503" or "colab_allocation_http" => "已多次自动重试开卡，Colab 暂时仍繁忙，请稍后再试～",
            "colab_allocation_timeout" => "申请实例响应超时，系统会自动核对并防止漏释放～",
            "colab_allocation_connection" => "连接 Google Colab 网络波动，请检查网络后重试～",
            "colab_usage_unavailable" => "暂时查不到 Colab 余额，请稍后再试～",
            "colab_release_unconfirmed" => "Colab 正在确认释放实例，系统会自动持续跟进～",
            "worker_not_running" => "所选实例还没运行就绪哦，请稍候一下～",
            "worker_busy" => "当前实例正在处理上一个下载任务，完成后即可继续～",
            "download_mapping_required" => "这个模型分类还没绑定可写网盘目录，请先到网盘目录页配置～",
            "invalid_source" => "模型链接格式不太对哦，请粘贴 Civitai、Hugging Face 或 HTTPS 链接～",
            "plugin_conflict" => string.IsNullOrWhiteSpace(raw) ? "已启用插件之间存在节点或版本冲突，请先停用冲突插件～" : raw,
            "plugin_deploy_busy" => "当前已有一个插件正在部署中，请等待完成或先取消～",
            "plugin_manifest_not_found" => "未在仓库中找到 xicolab-plugin.json，请检查仓库地址或分支～",
            "plugin_invalid_manifest" => string.IsNullOrWhiteSpace(raw) ? "插件清单 xicolab-plugin.json 格式校验未通过～" : raw,
            "plugin_root_required" => "未检测到统一网盘根目录，请填入根目录 ID 或先到「网盘目录」页配置～",
            "plugin_missing_folders" => string.IsNullOrWhiteSpace(raw) ? "插件所需的网盘分类尚未映射，请开启自动补建目录或手动配置～" : raw,
            "validation_error" => "填写的内容格式有误，请检查后再试～",
            _ => null
        };
        if (byCode is not null) return byCode;
        if (string.IsNullOrWhiteSpace(raw)) return "遇到了一点小问题，点开日志可以查看详情哦～";

        var lower = raw.ToLowerInvariant();
        if (lower.Contains("already exists")) return "网盘里已经有同名文件啦，换个文件名就不会覆盖旧模型～";
        if (lower.Contains("sha-256") || lower.Contains("hash mismatch")) return "文件校验码不一致，为保证安全已取消，请查看日志详情～";
        if (lower.Contains("civitai") && lower.Contains("401")) return "Civitai 需要有效的 API Key 才能下载此模型，请保存 API Key 后重试～";
        if (lower.Contains("civitai") && lower.Contains("multiple files")) return "该版本包含多个模型文件，请在高级选项里填写目标文件 ID～";
        if (lower.Contains("timeout") || lower.Contains("timed out")) return "网络请求超时，请稍后刷新状态确认～";
        if (lower.Contains("connection") || lower.Contains("refused") || lower.Contains("unreachable"))
            return "暂时连不上控制端，请检查网络或 Tailscale 状态后重试～";

        int cjkCount = raw.Count(ch => ch >= 0x4E00 && ch <= 0x9FFF);
        if (cjkCount >= 2) return raw;
        return "操作未能完成，请点击日志记录查看完整英文详情～";
    }

    public static string FriendlyErrorZh(string? code, string? rawMessage = null) =>
        FriendlyError(code, rawMessage, enOverride: false);

    public static string CategoryLabel(string kind, bool? enOverride = null)
    {
        bool en = enOverride ?? Loc.Current.IsEn;
        if (en)
        {
            return kind switch
            {
                "logs" => "Logs Archive (logs · required)",
                "bundle" => "ComfyUI Bundle (bundle)",
                "workflows" => "Workflows (workflows)",
                "input" => "Input (input)",
                "output" => "Output (output)",
                "diffusion_models" => "Diffusion Models (diffusion_models)",
                "loras" => "LoRAs (loras)",
                "text_encoders" => "Text Encoders (text_encoders)",
                "vae" => "VAE (vae)",
                "upscale_models" => "Upscale Models (upscale_models)",
                "ultralytics" => "Ultralytics Detectors (ultralytics)",
                "ultralytics_bbox" => "BBox Detectors (ultralytics_bbox)",
                "controlnet" => "ControlNet (controlnet)",
                "checkpoints" => "Checkpoints (checkpoints)",
                _ => kind
            };
        }
        return kind switch
        {
            "logs" => "日志归档 (logs · 必填)",
            "bundle" => "ComfyUI 镜像包 (bundle)",
            "workflows" => "工作流 (workflows)",
            "input" => "输入素材 (input)",
            "output" => "成品输出 (output)",
            "diffusion_models" => "扩散大模型 (diffusion_models)",
            "loras" => "LoRA 模型 (loras)",
            "text_encoders" => "文本编码器 (text_encoders)",
            "vae" => "VAE 模型 (vae)",
            "upscale_models" => "放大模型 (upscale_models)",
            "ultralytics" => "Ultralytics 检测器 (ultralytics)",
            "ultralytics_bbox" => "面部/目标检测器 (ultralytics_bbox)",
            "controlnet" => "ControlNet (controlnet)",
            "checkpoints" => "Checkpoints (checkpoints)",
            _ => kind
        };
    }

    public static string FormatBytes(long bytes)
    {
        if (bytes < 1024L) return $"{bytes} B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return $"{kb:F1} KB";
        double mb = kb / 1024.0;
        if (mb < 1024.0) return $"{mb:F1} MB";
        return $"{mb / 1024.0:F2} GB";
    }

    public static string FormatDuration(int seconds)
    {
        int safe = Math.Max(0, seconds);
        int m = safe / 60;
        int s = safe % 60;
        if (m >= 60) return $"{m / 60}h {m % 60}m";
        if (m > 0) return $"{m}m {s}s";
        return $"{s}s";
    }
}

public sealed record CapabilitiesModel(
    IReadOnlyList<string> GpuChoices,
    IReadOnlyList<string> ModelCategories,
    IReadOnlyList<string> DownloadSources,
    int MaxParallelSessions,
    bool DownloadFilenameDefaults = true,
    bool OptionalPreflight = true,
    bool CpuDownloadMode = true,
    bool SmartDownloads = true,
    bool HotReload = false,
    bool DevMode = false,
    bool LocalDirectMode = false)
{
    public static readonly IReadOnlyList<string> DefaultModels =
    [
        "animatediff_models", "audio_encoders", "checkpoints", "classifiers", "clip", "clip_vision",
        "configs", "controlnet", "diffusion_models", "embeddings", "gligen", "hypernetworks",
        "ipadapter", "latent_upscale_models", "loras", "model_patches", "photomaker", "pulid",
        "sam", "sams", "style_models", "text_encoders", "ultralytics", "ultralytics_bbox",
        "ultralytics_segm", "unet", "upscale_models", "vae", "vae_approx"
    ];

    public static CapabilitiesModel Default => new(
        ["CPU", "T4", "L4", "G4", "A100", "H100"],
        DefaultModels,
        ["auto", "direct", "huggingface", "civitai"],
        5,
        true,
        true,
        true,
        true);

    public static CapabilitiesModel FromJson(JsonElement el) => new(
        JsonRead.StringList(el, "gpu_choices").DefaultIfEmptyList(["CPU", "T4", "L4", "G4", "A100", "H100"]),
        JsonRead.StringList(el, "model_categories").DefaultIfEmptyList(DefaultModels),
        JsonRead.StringList(el, "download_sources").DefaultIfEmptyList(["auto", "direct", "huggingface", "civitai"]),
        Math.Max(1, JsonRead.Int(el, "max_parallel_sessions", 5)),
        JsonRead.Bool(el, "download_filename_defaults", true),
        JsonRead.Bool(el, "optional_preflight", true),
        JsonRead.Bool(el, "cpu_download_mode", true),
        JsonRead.Bool(el, "smart_downloads", true),
        JsonRead.Bool(el, "hot_reload", false),
        JsonRead.Bool(el, "dev_mode", false),
        JsonRead.Bool(el, "local_direct_mode", false));
}

public sealed record GoogleAccountsModel(string? Drive, string? Colab)
{
    public bool IsFullyAuthorized => !string.IsNullOrWhiteSpace(Drive) && !string.IsNullOrWhiteSpace(Colab);

    public static GoogleAccountsModel FromJson(JsonElement? el) => el is null
        ? new(null, null)
        : new(JsonRead.NullableString(el.Value, "drive"), JsonRead.NullableString(el.Value, "colab"));
}

public sealed record UsageMetricsModel(
    double? Balance,
    double? UnitsPerHour,
    int? ActiveAssignments,
    string? Source,
    double? At,
    bool Stale,
    string? Error)
{
    public static UsageMetricsModel Empty => new(null, null, null, null, null, false, null);

    public static UsageMetricsModel FromJson(JsonElement? el)
    {
        if (el is null) return Empty;
        var v = el.Value;
        return new(
            JsonRead.NullableDouble(v, "balance"),
            JsonRead.NullableDouble(v, "units_per_hour"),
            JsonRead.NullableInt(v, "active_assignments"),
            JsonRead.NullableString(v, "source"),
            JsonRead.NullableDouble(v, "at"),
            JsonRead.Bool(v, "stale"),
            JsonRead.NullableString(v, "error"));
    }
}

public sealed record SecretsStatusModel(bool CivitaiKey, bool HuggingFaceToken)
{
    public static SecretsStatusModel FromJson(JsonElement? el) => el is null
        ? new(false, false)
        : new(JsonRead.Bool(el.Value, "civitai_key"), JsonRead.Bool(el.Value, "huggingface_token"));
}

public sealed class FolderBindingModel
{
    public string Category { get; set; } = string.Empty;
    public string FolderId { get; set; } = string.Empty;
    public string Relative { get; set; } = string.Empty;
    public string? PreflightNote { get; set; }
    public bool HasPreflightError { get; set; }
    public string CategoryDisplay => PhaseHelpers.CategoryLabel(Category);
    public string PathSummary => string.IsNullOrWhiteSpace(Relative)
        ? $"ID: {FolderId}"
        : $"ID: {FolderId} / {Relative}";
}

public sealed class MappingsModel
{
    public Dictionary<string, FolderBindingModel> Folders { get; init; } = new(StringComparer.Ordinal);
    public string? BundleSha256 { get; set; }
    public string? RequirementsSha256 { get; set; }
    public List<string> RequiredNodes { get; init; } = [];
    public Dictionary<string, List<string>> RequiredModels { get; init; } = new(StringComparer.Ordinal);

    public Dictionary<string, object?> ToRequestPayload()
    {
        var foldersOut = new Dictionary<string, object>(StringComparer.Ordinal);
        foreach (var (kind, binding) in Folders.OrderBy(kv => kv.Key, StringComparer.Ordinal))
        {
            if (string.IsNullOrWhiteSpace(binding.Relative))
                foldersOut[kind] = new { folder_id = binding.FolderId.Trim() };
            else
                foldersOut[kind] = new { folder_id = binding.FolderId.Trim(), relative = binding.Relative.Trim() };
        }
        var reqModelsOut = new Dictionary<string, List<string>>(StringComparer.Ordinal);
        foreach (var (kind, files) in RequiredModels.OrderBy(kv => kv.Key, StringComparer.Ordinal))
        {
            var cleaned = files.Select(x => x.Trim()).Where(x => x.Length > 0).ToList();
            if (cleaned.Count > 0) reqModelsOut[kind] = cleaned;
        }
        var payload = new Dictionary<string, object?>(StringComparer.Ordinal)
        {
            ["folders"] = foldersOut,
            ["required_nodes"] = RequiredNodes.Select(x => x.Trim()).Where(x => x.Length > 0).ToList(),
            ["required_models"] = reqModelsOut
        };
        if (!string.IsNullOrWhiteSpace(BundleSha256))
            payload["bundle_sha256"] = BundleSha256.Trim().ToLowerInvariant();
        if (!string.IsNullOrWhiteSpace(RequirementsSha256))
            payload["requirements_sha256"] = RequirementsSha256.Trim().ToLowerInvariant();
        return payload;
    }

    public static MappingsModel FromJson(JsonElement? el)
    {
        var result = new MappingsModel();
        if (el is null) return result;
        var v = el.Value;
        if (v.TryGetProperty("folders", out var fObj) && fObj.ValueKind == JsonValueKind.Object)
        {
            foreach (var prop in fObj.EnumerateObject())
            {
                if (prop.Value.ValueKind != JsonValueKind.Object) continue;
                result.Folders[prop.Name] = new FolderBindingModel
                {
                    Category = prop.Name,
                    FolderId = JsonRead.NullableString(prop.Value, "folder_id") ?? string.Empty,
                    Relative = JsonRead.NullableString(prop.Value, "relative") ?? string.Empty
                };
            }
        }
        result.BundleSha256 = JsonRead.NullableString(v, "bundle_sha256");
        result.RequirementsSha256 = JsonRead.NullableString(v, "requirements_sha256");
        result.RequiredNodes.AddRange(JsonRead.StringList(v, "required_nodes"));
        if (v.TryGetProperty("required_models", out var mObj) && mObj.ValueKind == JsonValueKind.Object)
        {
            foreach (var prop in mObj.EnumerateObject())
            {
                var list = JsonRead.StringArray(prop.Value);
                if (list.Count > 0) result.RequiredModels[prop.Name] = list;
            }
        }
        return result;
    }

    public static MappingsModel CreateStandardPreset(string rootFolderId)
    {
        var id = rootFolderId.Trim();
        var model = new MappingsModel();
        var pairs = new (string Kind, string Rel)[]
        {
            ("logs", "logs"),
            ("workflows", "workflows"),
            ("input", "input"),
            ("output", "output"),
            ("checkpoints", "models/checkpoints"),
            ("diffusion_models", "models/diffusion_models"),
            ("text_encoders", "models/text_encoders"),
            ("vae", "models/vae"),
            ("loras", "models/loras"),
            ("controlnet", "models/controlnet"),
            ("upscale_models", "models/upscale_models")
        };
        foreach (var (kind, rel) in pairs)
            model.Folders[kind] = new FolderBindingModel { Category = kind, FolderId = id, Relative = rel };
        return model;
    }
}

public sealed record ResolvedFolderModel(string Id, string Name, bool Writable);

public sealed record PreflightResultModel(
    string? Id,
    bool Ok,
    IReadOnlyDictionary<string, ResolvedFolderModel> Folders,
    IReadOnlyDictionary<string, string> Errors,
    double ExpiresEpochSeconds)
{
    public long RemainingSeconds(double? nowEpochSeconds = null)
    {
        double now = nowEpochSeconds ?? DateTimeOffset.UtcNow.ToUnixTimeSeconds();
        return Math.Max(0L, (long)(ExpiresEpochSeconds - now));
    }

    public bool IsValid(double? nowEpochSeconds = null) =>
        Ok && !string.IsNullOrWhiteSpace(Id) && RemainingSeconds(nowEpochSeconds) > 0;

    public static PreflightResultModel FromJson(JsonElement el)
    {
        var folders = new Dictionary<string, ResolvedFolderModel>(StringComparer.Ordinal);
        if (el.TryGetProperty("folders", out var fObj) && fObj.ValueKind == JsonValueKind.Object)
        {
            foreach (var p in fObj.EnumerateObject())
            {
                if (p.Value.ValueKind != JsonValueKind.Object) continue;
                folders[p.Name] = new ResolvedFolderModel(
                    JsonRead.NullableString(p.Value, "id") ?? "",
                    JsonRead.NullableString(p.Value, "name") ?? p.Name,
                    JsonRead.Bool(p.Value, "writable"));
            }
        }
        var errors = new Dictionary<string, string>(StringComparer.Ordinal);
        if (el.TryGetProperty("errors", out var eObj) && eObj.ValueKind == JsonValueKind.Object)
        {
            foreach (var p in eObj.EnumerateObject())
                errors[p.Name] = p.Value.GetString() ?? "";
        }
        return new(
            JsonRead.NullableString(el, "id"),
            JsonRead.Bool(el, "ok"),
            folders,
            errors,
            JsonRead.NullableDouble(el, "expires") ?? 0);
    }
}

public sealed record DownloadTaskModel(
    string Id,
    string State,
    long Bytes,
    long? TotalBytes,
    string? Sha256,
    string? Error,
    string? Filename = null)
{
    public bool IsRunning => State == "running";
    public double ProgressPercent => TotalBytes is > 0 ? Math.Clamp(Bytes * 100.0 / TotalBytes.Value, 0, 100) : 0;
    public string StateBadge => State switch
    {
        "succeeded" => Loc.Current.Pick("已完成", "Completed"),
        "failed" => Loc.Current.Pick("未完成", "Failed"),
        _ => Loc.Current.Pick("下载中", "Downloading")
    };
    public string BytesDisplay => TotalBytes is > 0
        ? $"{PhaseHelpers.FormatBytes(Bytes)} / {PhaseHelpers.FormatBytes(TotalBytes.Value)}"
        : PhaseHelpers.FormatBytes(Bytes);
    public string FriendlyError => string.IsNullOrWhiteSpace(Error)
        ? ""
        : PhaseHelpers.FriendlyError(null, Error);
}

public sealed record SessionModel(
    string? Id,
    SessionPhase Phase,
    string? Detail,
    string? Mode,
    string? Gpu,
    string? GpuName,
    int Progress,
    int RetryAttempt,
    bool Busy,
    int QueueRunning,
    int QueuePending,
    int IdleSeconds,
    int IdleMinutes,
    int MaxRuntimeMinutes,
    string? Health,
    string? Error,
    string? Reason,
    string? Flush,
    bool ReleaseConfirmed,
    IReadOnlyList<string> Mounts,
    IReadOnlyList<DownloadTaskModel> Tasks,
    bool WorkbenchAvailable,
    string? WorkbenchUrl)
{
    public static SessionModel Idle => new(
        null, SessionPhase.Idle, null, "comfyui", null, null, 0, 0, false, 0, 0, 0, 30, 240,
        null, null, null, null, false, [], [], false, null);

    public bool IsCpuDownloadOnly => string.Equals(Gpu, "CPU", StringComparison.OrdinalIgnoreCase)
        || string.Equals(Mode, "download_only", StringComparison.OrdinalIgnoreCase);

    public string DisplayGpuLabel
    {
        get
        {
            if (IsCpuDownloadOnly) return Loc.Current.Pick("CPU（无卡下载模式）", "CPU (Download Mode)");
            if (!string.IsNullOrWhiteSpace(GpuName)) return GpuName;
            if (!string.IsNullOrWhiteSpace(Gpu)) return Loc.Current.IsEn ? $"{Gpu} (pending)" : $"{Gpu}（分配中）";
            return Loc.Current.Pick("未启动", "Not started");
        }
    }

    public string ShortCardTitle
    {
        get
        {
            var tag = IsCpuDownloadOnly ? "CPU" : (Gpu ?? "GPU");
            var phase = Phase.Label();
            return Phase is SessionPhase.Booting or SessionPhase.Allocating
                ? $"{tag} · {Progress}%"
                : $"{tag} · {phase}";
        }
    }

    public string ShortId => Id is { Length: >= 6 } ? Id[..6] : (Id ?? "—");
    public bool HasRunningDownload => Tasks.Any(t => t.IsRunning);
    public bool CanDismiss => !string.IsNullOrWhiteSpace(Id) && !Phase.IsActive();

    public static SessionModel FromJson(JsonElement? el)
    {
        if (el is null) return Idle;
        var v = el.Value;
        var tasks = new List<DownloadTaskModel>();
        if (v.TryGetProperty("tasks", out var tObj) && tObj.ValueKind == JsonValueKind.Object)
        {
            foreach (var p in tObj.EnumerateObject())
            {
                if (p.Value.ValueKind != JsonValueKind.Object) continue;
                tasks.Add(new DownloadTaskModel(
                    JsonRead.NullableString(p.Value, "id") ?? p.Name,
                    JsonRead.NullableString(p.Value, "state") ?? "running",
                    JsonRead.Long(p.Value, "bytes"),
                    JsonRead.NullableLong(p.Value, "total_bytes"),
                    JsonRead.NullableString(p.Value, "sha256"),
                    JsonRead.NullableString(p.Value, "error"),
                    JsonRead.NullableString(p.Value, "filename")));
            }
        }
        var gpu = JsonRead.NullableString(v, "gpu");
        var mode = JsonRead.NullableString(v, "mode") ?? (gpu == "CPU" ? "download_only" : "comfyui");
        return new(
            JsonRead.NullableString(v, "id"),
            PhaseHelpers.Parse(JsonRead.NullableString(v, "phase")),
            JsonRead.NullableString(v, "detail"),
            mode,
            gpu,
            JsonRead.NullableString(v, "gpu_name"),
            Math.Clamp(JsonRead.Int(v, "progress"), 0, 100),
            JsonRead.Int(v, "retry_attempt"),
            JsonRead.Bool(v, "busy"),
            JsonRead.Int(v, "queue_running"),
            JsonRead.Int(v, "queue_pending"),
            JsonRead.Int(v, "idle_seconds"),
            JsonRead.Int(v, "idle_minutes", 30),
            JsonRead.Int(v, "max_runtime_minutes", 240),
            JsonRead.NullableString(v, "health"),
            JsonRead.NullableString(v, "error"),
            JsonRead.NullableString(v, "reason"),
            JsonRead.NullableString(v, "flush"),
            JsonRead.Bool(v, "release_confirmed"),
            JsonRead.StringList(v, "mounts"),
            tasks,
            JsonRead.Bool(v, "workbench_available"),
            JsonRead.NullableString(v, "workbench_url"));
    }
}

public sealed record SessionChipItem(SessionModel Session, bool IsSelected)
{
    public string Id => Session.Id ?? "";
    public string Title => Session.ShortCardTitle;
    public string Subtitle => Session.IsCpuDownloadOnly
        ? Loc.Current.Pick("模型下载", "Downloads")
        : (Session.WorkbenchAvailable ? Loc.Current.Pick("画布就绪", "Canvas Ready") : Session.ShortId);
    public bool CanDismiss => Session.CanDismiss;
}

public sealed record PluginConflictModel(string Code, string Target, string Message)
{
    public static PluginConflictModel FromJson(JsonElement el) => new(
        JsonRead.NullableString(el, "code") ?? "conflict",
        JsonRead.NullableString(el, "target") ?? "",
        JsonRead.NullableString(el, "message") ?? "");
}

public sealed class PluginModelPreviewItem : System.ComponentModel.INotifyPropertyChanged
{
    public string Id { get; init; } = "";
    public string Name { get; init; } = "";
    public string Target { get; init; } = "";
    public string? ResolvedFilename { get; init; }
    public bool Required { get; init; } = true;
    public bool Preload { get; init; }
    public bool? ExistsOnDrive { get; init; }

    private bool _isSelected = true;
    public bool IsSelected
    {
        get => _isSelected;
        set
        {
            if (_isSelected == value) return;
            _isSelected = value;
            PropertyChanged?.Invoke(this, new System.ComponentModel.PropertyChangedEventArgs(nameof(IsSelected)));
        }
    }

    public string TitleDisplay => $"{(string.IsNullOrWhiteSpace(Name) ? (ResolvedFilename ?? Id) : Name)}{(Required ? "" : Loc.Current.Pick("（可选）", " (optional)"))}";
    public string SubDisplay => $"{Target}{(string.IsNullOrWhiteSpace(ResolvedFilename) ? "" : $" / {ResolvedFilename}")}{(Preload ? Loc.Current.Pick(" · SSD预热", " · SSD Preload") : "")}";
    public string StatusBadge => ExistsOnDrive == true ? Loc.Current.Pick("网盘已有", "On Drive") : Loc.Current.Pick("待下载", "Pending");

    public event System.ComponentModel.PropertyChangedEventHandler? PropertyChanged;

    public static PluginModelPreviewItem FromJson(JsonElement el)
    {
        bool required = JsonRead.Bool(el, "required", true);
        bool? exists = el.TryGetProperty("exists_on_drive", out var ex) && ex.ValueKind is JsonValueKind.True or JsonValueKind.False
            ? ex.GetBoolean()
            : null;
        return new PluginModelPreviewItem
        {
            Id = JsonRead.NullableString(el, "id") ?? "",
            Name = JsonRead.NullableString(el, "name") ?? "",
            Target = JsonRead.NullableString(el, "target") ?? "",
            ResolvedFilename = JsonRead.NullableString(el, "resolved_filename") ?? JsonRead.NullableString(el, "filename"),
            Required = required,
            Preload = JsonRead.Bool(el, "preload"),
            ExistsOnDrive = exists,
            IsSelected = required
        };
    }
}

public sealed record PluginInspectModel(
    string Id,
    string Name,
    string Version,
    string Description,
    string Author,
    string Provider,
    string SourceUrl,
    bool AlreadyInstalled,
    string? RecommendedGpu,
    int? MinVramGb,
    string? SharedRootId,
    bool CanAutoCreateFolders,
    IReadOnlyList<string> MissingCategories,
    IReadOnlyList<string> WarningMessages,
    IReadOnlyList<string> ConflictMessages,
    IReadOnlyList<string> WorkflowSummaries,
    IReadOnlyList<string> NodeSummaries,
    IReadOnlyList<PluginModelPreviewItem> Models)
{
    public string HeaderDisplay => $"{Name} (v{Version})";
    public string MetaDisplay => string.Join(" · ", new[]
    {
        $"ID: {Id}",
        string.IsNullOrWhiteSpace(Author) ? null : $"{Loc.Current.Pick("作者", "By")}: {Author}",
        $"{Loc.Current.Pick("来源", "Source")}: {Provider}",
        string.IsNullOrWhiteSpace(RecommendedGpu) ? null : $"{Loc.Current.Pick("推荐", "Rec")}: {RecommendedGpu}{(MinVramGb is > 0 ? $" ({MinVramGb}GB+)" : "")}"
    }.Where(x => !string.IsNullOrWhiteSpace(x)));
    public string WarningsBanner => WarningMessages.Count == 0 ? "" : Loc.Current.Pick("安全提示：", "Security notice: ") + string.Join(" ", WarningMessages);
    public string ConflictsBanner => ConflictMessages.Count == 0 ? "" : Loc.Current.Pick("冲突警告：", "Conflict warning: ") + string.Join(" ", ConflictMessages);
    public string MissingFoldersBanner => MissingCategories.Count == 0 ? ""
        : CanAutoCreateFolders
            ? Loc.Current.Pick($"将自动在根目录补建缺失目录：{string.Join(", ", MissingCategories)}", $"Will auto-create missing folders: {string.Join(", ", MissingCategories)}")
            : Loc.Current.Pick($"缺少网盘目录映射：{string.Join(", ", MissingCategories)}，请填写根目录 ID 或先前往网盘目录页配置。", $"Missing folder mappings: {string.Join(", ", MissingCategories)}. Enter a root folder ID or map them in Drive Folders.");
    public bool NeedsManualRootId => MissingCategories.Count > 0 && !CanAutoCreateFolders;
    public string NodesAndWorkflowsSummary => string.Join("\n", WorkflowSummaries.Concat(NodeSummaries));

    public static PluginInspectModel FromJson(JsonElement el)
    {
        var m = JsonRead.NullableObject(el, "manifest") ?? el;
        var rt = JsonRead.NullableObject(m, "runtime");
        var warnings = new List<string>();
        if (el.TryGetProperty("warnings", out var wArr) && wArr.ValueKind == JsonValueKind.Array)
            foreach (var w in wArr.EnumerateArray())
                if (JsonRead.NullableString(w, "message") is { Length: > 0 } msg) warnings.Add(msg);
        var conflicts = new List<string>();
        if (el.TryGetProperty("conflicts", out var cArr) && cArr.ValueKind == JsonValueKind.Array)
            foreach (var c in cArr.EnumerateArray())
                if (JsonRead.NullableString(c, "message") is { Length: > 0 } msg) conflicts.Add(msg);
        var wfs = new List<string>();
        if (m.TryGetProperty("workflows", out var wfArr) && wfArr.ValueKind == JsonValueKind.Array)
            foreach (var w in wfArr.EnumerateArray())
                wfs.Add($"[Workflow] {JsonRead.NullableString(w, "name") ?? JsonRead.NullableString(w, "path") ?? ""}");
        var nodes = new List<string>();
        if (m.TryGetProperty("custom_nodes", out var nArr) && nArr.ValueKind == JsonValueKind.Array)
            foreach (var n in nArr.EnumerateArray())
            {
                var commit = JsonRead.NullableString(n, "commit");
                var pin = commit is { Length: >= 8 } ? $"SHA {commit[..8]}" : (JsonRead.NullableString(n, "ref") ?? "HEAD (unpinned)");
                nodes.Add($"[Node] {JsonRead.NullableString(n, "name") ?? ""} ({pin})");
            }
        var models = new List<PluginModelPreviewItem>();
        if (el.TryGetProperty("models", out var mArr) && mArr.ValueKind == JsonValueKind.Array)
            foreach (var pm in mArr.EnumerateArray())
                models.Add(PluginModelPreviewItem.FromJson(pm));
        return new(
            JsonRead.NullableString(m, "id") ?? "",
            JsonRead.NullableString(m, "name") ?? "",
            JsonRead.NullableString(m, "version") ?? "1.0.0",
            JsonRead.NullableString(m, "description") ?? "",
            JsonRead.NullableString(m, "author") ?? "",
            JsonRead.NullableString(el, "provider") ?? "direct",
            JsonRead.NullableString(el, "source_url") ?? "",
            JsonRead.Bool(el, "already_installed"),
            rt is not null ? JsonRead.NullableString(rt.Value, "recommended_gpu") : null,
            rt is not null ? JsonRead.NullableInt(rt.Value, "min_vram_gb") : null,
            JsonRead.NullableString(el, "shared_root_id"),
            JsonRead.Bool(el, "can_auto_create_folders"),
            JsonRead.StringList(el, "missing_categories"),
            warnings,
            conflicts,
            wfs,
            nodes,
            models);
    }
}

public sealed record InstalledPluginModel(
    string Id,
    string Name,
    string Version,
    string Description,
    bool Enabled,
    string? RecommendedGpu,
    int WorkflowsCount,
    int ModelsCount,
    int CustomNodesCount,
    int UnpinnedNodesCount,
    IReadOnlyList<string> ModelIds)
{
    public string TitleDisplay => $"{Name} (v{Version})";
    public string ToggleLabel => Enabled ? Loc.Current.Pick("已启用", "Enabled") : Loc.Current.Pick("已停用", "Disabled");
    public string MetaDisplay => string.Join(" · ", new[]
    {
        $"{CustomNodesCount} {Loc.Current.Pick("节点", "nodes")}",
        $"{ModelsCount} {Loc.Current.Pick("模型", "models")}",
        $"{WorkflowsCount} {Loc.Current.Pick("工作流", "workflows")}",
        string.IsNullOrWhiteSpace(RecommendedGpu) ? null : $"{Loc.Current.Pick("推荐", "Rec")} {RecommendedGpu}",
        UnpinnedNodesCount > 0 ? Loc.Current.Pick($"⚠ {UnpinnedNodesCount} 个节点未锁 SHA", $"⚠ {UnpinnedNodesCount} unpinned") : null
    }.Where(x => !string.IsNullOrWhiteSpace(x)));

    public static InstalledPluginModel FromJson(JsonElement el)
    {
        var modelIds = new List<string>();
        if (el.TryGetProperty("models", out var arr) && arr.ValueKind == JsonValueKind.Array)
            foreach (var item in arr.EnumerateArray())
                if (JsonRead.NullableString(item, "id") is { Length: > 0 } mid) modelIds.Add(mid);
        return new(
            JsonRead.NullableString(el, "id") ?? "",
            JsonRead.NullableString(el, "name") ?? "",
            JsonRead.NullableString(el, "version") ?? "1.0.0",
            JsonRead.NullableString(el, "description") ?? "",
            JsonRead.Bool(el, "enabled", true),
            JsonRead.NullableString(el, "recommended_gpu"),
            JsonRead.Int(el, "workflows_count"),
            JsonRead.Int(el, "models_count"),
            JsonRead.Int(el, "custom_nodes_count"),
            JsonRead.Int(el, "unpinned_nodes_count"),
            modelIds);
    }
}

public sealed record PluginDeployItemModel(
    string Id,
    string Name,
    string Target,
    string? Filename,
    string State,
    long Bytes,
    long? TotalBytes,
    string? Error)
{
    public bool ShowProgress => State == "downloading" && TotalBytes is > 0;
    public double ProgressPercent => TotalBytes is > 0 ? Math.Clamp(Bytes * 100.0 / TotalBytes.Value, 0, 100) : 0;
    public string StateBadge => State switch
    {
        "downloading" => Loc.Current.Pick("下载中", "Downloading"),
        "skipped_exists" => Loc.Current.Pick("已跳过（网盘已有）", "Skipped"),
        "succeeded" => Loc.Current.Pick("已完成", "Done"),
        "failed" => Loc.Current.Pick("失败", "Failed"),
        _ => Loc.Current.Pick("等待", "Pending")
    };
    public string SubDisplay
    {
        get
        {
            var parts = new List<string> { $"{Target}{(string.IsNullOrWhiteSpace(Filename) ? "" : $" / {Filename}")}" };
            if (Bytes > 0)
                parts.Add(TotalBytes is > 0 ? $"{PhaseHelpers.FormatBytes(Bytes)} / {PhaseHelpers.FormatBytes(TotalBytes.Value)}" : PhaseHelpers.FormatBytes(Bytes));
            if (!string.IsNullOrWhiteSpace(Error)) parts.Add(Error);
            return string.Join(" · ", parts);
        }
    }

    public static PluginDeployItemModel FromJson(JsonElement el) => new(
        JsonRead.NullableString(el, "id") ?? "",
        JsonRead.NullableString(el, "name") ?? "",
        JsonRead.NullableString(el, "target") ?? "",
        JsonRead.NullableString(el, "filename"),
        JsonRead.NullableString(el, "state") ?? "pending",
        JsonRead.Long(el, "bytes"),
        JsonRead.NullableLong(el, "total_bytes"),
        JsonRead.NullableString(el, "error"));
}

public sealed record PluginDeployJobModel(
    string Id,
    string PluginId,
    string PluginName,
    string State,
    int WorkflowsSynced,
    int TotalModels,
    int CompletedModels,
    int SkippedModels,
    int FailedModels,
    string? Error,
    IReadOnlyList<PluginDeployItemModel> Items)
{
    public bool IsActive => State is "queued" or "syncing_assets" or "launching_cpu" or "downloading" or "releasing_cpu";
    public string StateBadge => State switch
    {
        "syncing_assets" => Loc.Current.Pick("同步目录与工作流", "Syncing Assets"),
        "launching_cpu" => Loc.Current.Pick("正在启动临时 CPU 实例", "Starting CPU"),
        "downloading" => Loc.Current.Pick("批量下载模型中", "Downloading"),
        "releasing_cpu" => Loc.Current.Pick("释放临时 CPU 实例", "Releasing CPU"),
        "succeeded" => Loc.Current.Pick("部署完成", "Completed"),
        "failed" => Loc.Current.Pick("部署未完成", "Failed"),
        "cancelled" => Loc.Current.Pick("已取消", "Cancelled"),
        _ => Loc.Current.Pick("排队中", "Queued")
    };
    public string SummaryDisplay => $"{PluginName} · {Loc.Current.Pick("工作流", "Workflows")}: {WorkflowsSynced} · {Loc.Current.Pick("已完成", "Done")}: {CompletedModels + SkippedModels}/{TotalModels}";

    public static PluginDeployJobModel FromJson(JsonElement el)
    {
        var items = new List<PluginDeployItemModel>();
        if (el.TryGetProperty("items", out var arr) && arr.ValueKind == JsonValueKind.Array)
            foreach (var it in arr.EnumerateArray())
                if (it.ValueKind == JsonValueKind.Object) items.Add(PluginDeployItemModel.FromJson(it));
        return new(
            JsonRead.NullableString(el, "id") ?? "",
            JsonRead.NullableString(el, "plugin_id") ?? "",
            JsonRead.NullableString(el, "plugin_name") ?? "",
            JsonRead.NullableString(el, "state") ?? "queued",
            JsonRead.Int(el, "workflows_synced"),
            JsonRead.Int(el, "total_models"),
            JsonRead.Int(el, "completed_models"),
            JsonRead.Int(el, "skipped_models"),
            JsonRead.Int(el, "failed_models"),
            JsonRead.NullableString(el, "error"),
            items);
    }
}

public sealed record ControlSnapshotModel(
    SessionModel Session,
    IReadOnlyList<SessionModel> Sessions,
    GoogleAccountsModel Google,
    UsageMetricsModel Usage,
    SecretsStatusModel SecretsConfigured,
    MappingsModel Mappings,
    int ArchivePending,
    string? ServerTime,
    IReadOnlyList<InstalledPluginModel>? Plugins = null,
    IReadOnlyList<PluginConflictModel>? PluginConflicts = null,
    PluginDeployJobModel? PluginDeploy = null)
{
    public static ControlSnapshotModel Empty => new(
        SessionModel.Idle,
        [],
        new(null, null),
        UsageMetricsModel.Empty,
        new(false, false),
        new(),
        0,
        null,
        [],
        [],
        null);

    public int ActiveCount => Sessions.Count(s => s.Phase.IsActive());
    public bool HasAnyActiveSession => ActiveCount > 0 || Session.Phase.IsActive();

    public static ControlSnapshotModel FromJson(JsonElement el)
    {
        var primary = SessionModel.FromJson(JsonRead.NullableObject(el, "session"));
        var list = new List<SessionModel>();
        if (el.TryGetProperty("sessions", out var arr) && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in arr.EnumerateArray())
            {
                if (item.ValueKind == JsonValueKind.Object)
                    list.Add(SessionModel.FromJson(item));
            }
        }
        else if (!string.IsNullOrWhiteSpace(primary.Id))
        {
            list.Add(primary);
        }
        var plugins = new List<InstalledPluginModel>();
        if (el.TryGetProperty("plugins", out var pArr) && pArr.ValueKind == JsonValueKind.Array)
        {
            foreach (var pItem in pArr.EnumerateArray())
                if (pItem.ValueKind == JsonValueKind.Object) plugins.Add(InstalledPluginModel.FromJson(pItem));
        }
        var conflicts = new List<PluginConflictModel>();
        if (el.TryGetProperty("plugin_conflicts", out var cArr) && cArr.ValueKind == JsonValueKind.Array)
        {
            foreach (var cItem in cArr.EnumerateArray())
                if (cItem.ValueKind == JsonValueKind.Object) conflicts.Add(PluginConflictModel.FromJson(cItem));
        }
        var deployObj = JsonRead.NullableObject(el, "plugin_deploy");
        var deployJob = deployObj is not null ? PluginDeployJobModel.FromJson(deployObj.Value) : null;
        return new(
            primary,
            list,
            GoogleAccountsModel.FromJson(JsonRead.NullableObject(el, "google")),
            UsageMetricsModel.FromJson(JsonRead.NullableObject(el, "usage")),
            SecretsStatusModel.FromJson(JsonRead.NullableObject(el, "secrets_configured")),
            MappingsModel.FromJson(JsonRead.NullableObject(el, "mappings")),
            JsonRead.Int(el, "archive_pending"),
            JsonRead.NullableString(el, "server_time"),
            plugins,
            conflicts,
            deployJob);
    }
}

public sealed record ControlEventModel(
    string At,
    string Event,
    string? Detail,
    string? Gpu,
    int? Progress,
    string? Reason,
    string? Error,
    string? Flush,
    string? TaskSummary,
    string RawJson = "")
{
    public string Title => PhaseHelpers.EventTitle(Event);
    public bool IsSoftNotice => PhaseHelpers.IsSoftTunnelWait(Error) || PhaseHelpers.IsSoftTunnelWait(Detail);
    public string FriendlyError => string.IsNullOrWhiteSpace(Error) || IsSoftNotice
        ? ""
        : PhaseHelpers.FriendlyError(Detail, Error);
    public string SoftNoticeText => IsSoftNotice
        ? PhaseHelpers.DetailText(Detail ?? "waiting_public_tunnel")
        : "";
    public string MetaLine => string.Join(" · ", new[]
    {
        Detail is not null ? PhaseHelpers.DetailText(Detail) : null,
        Gpu is not null ? Gpu : null,
        Progress is not null ? $"{Progress}%" : null,
        Flush is not null ? (Flush == "confirmed" ? Loc.Current.Pick("已写回", "Synced") : Loc.Current.Pick("未确认", "Unconfirmed")) : null,
        Reason is not null ? PhaseHelpers.DetailText(Reason) : null
    }.Where(x => !string.IsNullOrWhiteSpace(x)));

    public string TimeShort => At.Replace("T", " ").Replace("+00:00", "");

    public static ControlEventModel FromJson(JsonElement el)
    {
        string? taskSummary = null;
        if (el.TryGetProperty("task", out var t) && t.ValueKind == JsonValueKind.Object)
        {
            var st = JsonRead.NullableString(t, "state") switch
            {
                "succeeded" => Loc.Current.Pick("已完成", "Completed"),
                "failed" => Loc.Current.Pick("未完成", "Failed"),
                "running" => Loc.Current.Pick("下载中", "Downloading"),
                var other => other ?? ""
            };
            var fname = JsonRead.NullableString(t, "filename");
            var err = JsonRead.NullableString(t, "error");
            taskSummary = st
                + (!string.IsNullOrWhiteSpace(fname) ? $" · {fname}" : "")
                + (!string.IsNullOrWhiteSpace(err) ? $" · {PhaseHelpers.FriendlyError(null, err)}" : "");
        }
        var pretty = JsonSerializer.Serialize(el, new JsonSerializerOptions { WriteIndented = true });
        return new(
            JsonRead.NullableString(el, "at") ?? "",
            JsonRead.NullableString(el, "event") ?? "event",
            JsonRead.NullableString(el, "detail"),
            JsonRead.NullableString(el, "gpu"),
            JsonRead.NullableInt(el, "progress"),
            JsonRead.NullableString(el, "reason"),
            JsonRead.NullableString(el, "error"),
            JsonRead.NullableString(el, "flush"),
            taskSummary,
            pretty);
    }
}

public sealed record DriveFolderItemModel(string Id, string Name, bool Writable)
{
    public string PermissionLabel => Writable ? Loc.Current.Pick("可写", "Writable") : Loc.Current.Pick("只读", "Read-only");
}

public sealed record DriveBreadcrumbModel(string Id, string Name);

public sealed record ArchiveReceiptModel(
    string Id,
    string State,
    string? SavedAt,
    string Category,
    string Preview)
{
    public bool IsSavedToDrive => State == "saved_to_drive";
    public bool IsTerminal => State is "saved_to_drive" or "saved_locally";
    public string StatusDisplay => IsSavedToDrive
        ? Loc.Current.Pick($"已同步至网盘 · {SavedAt}", $"Saved to Drive · {SavedAt}")
        : State == "saved_locally"
            ? Loc.Current.Pick("已保存在本机日志", "Saved locally")
            : Loc.Current.Pick("已提交，等待同步网盘", "Queued for Drive sync");
}

public static class WorkbenchAuthGuard
{
    public const string RequiredRealm = "XIcolab ComfyUI";
    private static readonly Regex RealmPattern = new("realm\\s*=\\s*\"([^\"]+)\"", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    public static bool ShouldRespond(string? challengeUri, string? challengeHeader, Uri? workbenchUrl)
    {
        if (string.IsNullOrWhiteSpace(challengeUri) || string.IsNullOrWhiteSpace(challengeHeader) || workbenchUrl is null)
            return false;
        if (!workbenchUrl.IsAbsoluteUri || !string.Equals(workbenchUrl.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase) || !workbenchUrl.IsDefaultPort)
            return false;
        if (!Uri.TryCreate(challengeUri, UriKind.Absolute, out var reqUri))
            return false;
        if (!string.Equals(reqUri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase))
            return false;
        if (!reqUri.IsDefaultPort)
            return false;
        if (!string.Equals(reqUri.Host, workbenchUrl.Host, StringComparison.OrdinalIgnoreCase))
            return false;

        var match = RealmPattern.Match(challengeHeader);
        return match.Success && string.Equals(match.Groups[1].Value, RequiredRealm, StringComparison.Ordinal);
    }
}

public static class ExternalUrlGuard
{
    private static readonly Regex CloudflareTunnelHostRegex =
        new(@"\A[a-z0-9-]+\.trycloudflare\.com\z", RegexOptions.CultureInvariant);

    public static bool TryValidate(string? rawUrl, out Uri? validated)
    {
        validated = null;
        if (string.IsNullOrWhiteSpace(rawUrl)) return false;
        var trimmed = rawUrl.Trim();
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri)) return false;
        if (!string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase)) return false;
        if (!uri.IsDefaultPort || uri.UserInfo.Length != 0) return false;
        var host = uri.Host.ToLowerInvariant();
        bool allowed = string.Equals(host, "accounts.google.com", StringComparison.Ordinal)
            || CloudflareTunnelHostRegex.IsMatch(host);
        if (!allowed) return false;
        validated = uri;
        return true;
    }

    public static bool IsAllowed(string? rawUrl) => TryValidate(rawUrl, out _);
}

public static class PluginValidation
{
    public const int MaxManifestBytes = 512 * 1024;
    public const int MaxConfigBytes = 256 * 1024;
    public const int MaxWorkflowBytes = 4 * 1024 * 1024;
    public const int MaxSampleInputBytes = 10 * 1024 * 1024;
    public const int MaxPluginSettingsBytes = 64 * 1024;

    private static readonly Regex PluginIdRegex = new(@"\A[a-z0-9][a-z0-9_-]{1,47}\z", RegexOptions.CultureInvariant);
    private static readonly Regex NodeNameRegex = new(@"\A[A-Za-z0-9][A-Za-z0-9._-]{0,79}\z", RegexOptions.CultureInvariant);
    private static readonly Regex ModelIdRegex = new(@"\A[a-z0-9][a-z0-9_-]{0,63}\z", RegexOptions.CultureInvariant);
    private static readonly Regex CommitRegex = new(@"\A[0-9a-f]{40}\z", RegexOptions.CultureInvariant);
    private static readonly Regex RefRegex = new(@"\A[A-Za-z0-9][A-Za-z0-9._/-]{0,119}\z", RegexOptions.CultureInvariant);
    private static readonly Regex PipSpecRegex = new(@"\A[A-Za-z0-9][A-Za-z0-9._\-,\[\]<>=!~+() ]{0,159}\z", RegexOptions.CultureInvariant);
    private static readonly Regex FilenameRegex = new(@"\A[\w][\w .()+,@-]{0,199}\z", RegexOptions.CultureInvariant);
    private static readonly Regex HostCharsRegex = new(@"\A[a-z0-9.:_-]+\z", RegexOptions.CultureInvariant);

    public static readonly IReadOnlySet<string> AllowedConfigExts =
        new HashSet<string>(StringComparer.OrdinalIgnoreCase) { ".json", ".yaml", ".yml", ".toml", ".ini", ".cfg", ".txt" };

    public static readonly IReadOnlySet<string> AllowedInputExts =
        new HashSet<string>(StringComparer.OrdinalIgnoreCase) { ".png", ".jpg", ".jpeg", ".webp", ".wav", ".mp3", ".mp4", ".txt", ".json" };

    public static readonly IReadOnlySet<string> AllowedWorkflowExts =
        new HashSet<string>(StringComparer.OrdinalIgnoreCase) { ".json" };

    public static readonly IReadOnlySet<string> AllowedRequirementsExts =
        new HashSet<string>(StringComparer.OrdinalIgnoreCase) { ".txt" };

    public static readonly IReadOnlyList<string> ForbiddenPipTokens =
        ["--", " -", ";", "&", "|", "`", "$", "\n", "\r", "\\", "://", "@"];

    private static readonly HashSet<string> WindowsReservedNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    };

    private static bool IsWindowsReservedName(string segment)
    {
        var dot = segment.IndexOf('.');
        var baseName = (dot >= 0 ? segment[..dot] : segment).TrimEnd();
        return WindowsReservedNames.Contains(baseName);
    }

    private static bool IsNumericOrHexLabel(string part)
    {
        if (part.Length == 0) return false;
        if (part.StartsWith("0x", StringComparison.Ordinal))
            return part.Length > 2 && part[2..].All(char.IsAsciiHexDigit);
        return part.All(char.IsAsciiDigit);
    }

    public static bool IsValidPluginId(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return false;
        var trimmed = value.Trim();
        return PluginIdRegex.IsMatch(trimmed) && !IsWindowsReservedName(trimmed);
    }

    public static bool IsValidNodeName(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return false;
        if (value != value.Trim() || value.EndsWith('.')) return false;
        return NodeNameRegex.IsMatch(value) && !IsWindowsReservedName(value);
    }

    public static bool IsValidModelId(string? value) =>
        !string.IsNullOrWhiteSpace(value) && ModelIdRegex.IsMatch(value.Trim());

    public static bool IsValidCommit(string? value) =>
        !string.IsNullOrWhiteSpace(value) && CommitRegex.IsMatch(value.Trim());

    public static bool IsValidGitRef(string? value)
    {
        var cleaned = value?.Trim() ?? "";
        return cleaned.Length > 0 && !cleaned.Contains("..", StringComparison.Ordinal) && RefRegex.IsMatch(cleaned);
    }

    public static bool IsValidFilename(string? value)
    {
        if (string.IsNullOrWhiteSpace(value)) return false;
        if (value != value.Trim() || value.EndsWith('.')) return false;
        return FilenameRegex.IsMatch(value) && !IsWindowsReservedName(value);
    }

    public static bool IsSafePipSpec(string? spec)
    {
        var text = (spec ?? "").Trim();
        if (text.Length == 0 || text.StartsWith('-')) return false;
        if (!PipSpecRegex.IsMatch(text)) return false;
        foreach (var bad in ForbiddenPipTokens)
        {
            if (text.Contains(bad, StringComparison.Ordinal)) return false;
        }
        return true;
    }

    public static bool IsSafeRelativePath(string? raw, out string cleaned, IReadOnlySet<string>? allowedExts = null, int maxLen = 300)
    {
        cleaned = (raw ?? "").Trim();
        while (cleaned.StartsWith("./", StringComparison.Ordinal))
            cleaned = cleaned[2..];
        if (cleaned.Length == 0 || cleaned.Length > maxLen || cleaned.StartsWith('/'))
            return false;
        if (cleaned.IndexOfAny(['\\', ':', '\r', '\n', '\0']) >= 0)
            return false;
        var parts = cleaned.Split('/');
        foreach (var part in parts)
        {
            if (part.Length == 0 || part is "." or ".." or ".git"
                || part != part.Trim()
                || part.EndsWith('.')
                || char.IsWhiteSpace(part[^1])
                || IsWindowsReservedName(part))
                return false;
        }
        if (allowedExts is not null)
        {
            bool extOk = false;
            foreach (var ext in allowedExts)
            {
                if (cleaned.EndsWith(ext, StringComparison.OrdinalIgnoreCase))
                {
                    extOk = true;
                    break;
                }
            }
            if (!extOk) return false;
        }
        return true;
    }

    public static bool IsPublicIpAddress(IPAddress ip)
    {
        if (ip.IsIPv4MappedToIPv6)
            ip = ip.MapToIPv4();
        if (IPAddress.IsLoopback(ip)) return false;
        if (ip.AddressFamily == AddressFamily.InterNetwork)
        {
            var b = ip.GetAddressBytes();
            if (b[0] == 0) return false;                                 // 0.0.0.0/8
            if (b[0] == 10) return false;                                // 10.0.0.0/8
            if (b[0] == 100 && b[1] >= 64 && b[1] <= 127) return false;  // 100.64.0.0/10 CGNAT
            if (b[0] == 127) return false;                               // 127.0.0.0/8 loopback
            if (b[0] == 169 && b[1] == 254) return false;                // 169.254.0.0/16 link-local
            if (b[0] == 172 && b[1] >= 16 && b[1] <= 31) return false;   // 172.16.0.0/12
            if (b[0] == 192 && b[1] == 0 && b[2] == 0) return false;     // 192.0.0.0/24
            if (b[0] == 192 && b[1] == 0 && b[2] == 2) return false;     // 192.0.2.0/24 TEST-NET-1
            if (b[0] == 192 && b[1] == 168) return false;                // 192.168.0.0/16
            if (b[0] == 198 && (b[1] == 18 || b[1] == 19)) return false; // 198.18.0.0/15
            if (b[0] == 198 && b[1] == 51 && b[2] == 100) return false;  // 198.51.100.0/24 TEST-NET-2
            if (b[0] == 203 && b[1] == 0 && b[2] == 113) return false;   // 203.0.113.0/24 TEST-NET-3
            if (b[0] >= 224) return false;                               // 224.0.0.0/4 multicast + 240.0.0.0/4 reserved
            return true;
        }
        if (ip.AddressFamily == AddressFamily.InterNetworkV6)
        {
            if (ip.Equals(IPAddress.IPv6Any) || ip.Equals(IPAddress.IPv6None) || ip.Equals(IPAddress.IPv6Loopback))
                return false;
            if (ip.IsIPv6LinkLocal || ip.IsIPv6SiteLocal || ip.IsIPv6Multicast)
                return false;
            var b = ip.GetAddressBytes();
            if ((b[0] & 0xfe) == 0xfc) return false;                     // fc00::/7 ULA
            if (b[0] == 0xfe && (b[1] & 0xc0) == 0x80) return false;     // fe80::/10 link-local
            if (b[0] == 0xff) return false;                              // ff00::/8 multicast
            if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0d && b[3] == 0xb8) return false; // 2001:db8::/32 documentation
            if (b[0] == 0x20 && b[1] == 0x02) return false;              // 2002::/16 6to4
            if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && b[3] == 0x00) return false; // 2001:0000::/32 Teredo
            if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && b[3] == 0x02 && b[4] == 0x00 && b[5] == 0x00) return false; // 2001:2::/48 benchmarking
            if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && ((b[3] & 0xF0) == 0x10 || (b[3] & 0xF0) == 0x20)) return false; // 2001:10::/28, 2001:20::/28 ORCHID / ORCHIDv2
            if (b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xff && b[3] == 0x9b) return false; // 64:ff9b::/96 NAT64
            if ((b[0] & 0xe0) != 0x20) return false;                     // restrict to global unicast 2000::/3
            return true;
        }
        return false;
    }

    public static bool IsPublicHost(string? rawHost)
    {
        if (string.IsNullOrWhiteSpace(rawHost)) return false;
        var host = rawHost.Trim().Trim('[', ']').TrimEnd('.').ToLowerInvariant();
        if (host.Length == 0) return false;
        if (host is "localhost" or "localhost.localdomain"
            || host.EndsWith(".local", StringComparison.Ordinal)
            || host.EndsWith(".internal", StringComparison.Ordinal)
            || host.EndsWith(".localhost", StringComparison.Ordinal))
            return false;
        if (!HostCharsRegex.IsMatch(host)) return false;

        if (host.Contains(':'))
            return IPAddress.TryParse(host, out var v6) && IsPublicIpAddress(v6);

        var labels = host.Split('.');
        if (labels.Any(l => l.Length == 0)) return false;

        if (labels.All(IsNumericOrHexLabel))
        {
            if (labels.Length != 4) return false;
            foreach (var l in labels)
            {
                if (!l.All(char.IsAsciiDigit) || (l.Length > 1 && l[0] == '0') || !byte.TryParse(l, out _))
                    return false;
            }
            return IPAddress.TryParse(host, out var v4) && IsPublicIpAddress(v4);
        }

        if (IPAddress.TryParse(host, out var ip))
            return IsPublicIpAddress(ip);
        return labels.Length >= 2 && !IsNumericOrHexLabel(labels[^1]);
    }

    public static bool IsPublicHttpsUrl(string? rawUrl, out Uri? uri, bool rejectQuery = false)
    {
        uri = null;
        if (string.IsNullOrWhiteSpace(rawUrl)) return false;
        var trimmed = rawUrl.Trim();
        if (trimmed.Contains('\\')) return false;
        foreach (var ch in trimmed)
        {
            if (ch <= 32 || ch == 127) return false;
        }
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var parsed)) return false;
        if (!string.Equals(parsed.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase)) return false;
        if (!parsed.IsDefaultPort || parsed.UserInfo.Length != 0 || parsed.Fragment.Length != 0) return false;
        if (rejectQuery && parsed.Query.Length != 0) return false;
        var schemeSep = trimmed.IndexOf("://", StringComparison.Ordinal);
        if (schemeSep >= 0)
        {
            var afterScheme = trimmed[(schemeSep + 3)..];
            var authEnd = afterScheme.IndexOfAny(['/', '?', '#']);
            var authority = authEnd >= 0 ? afterScheme[..authEnd] : afterScheme;
            if (!authority.StartsWith('['))
            {
                var colon = authority.LastIndexOf(':');
                var rawHost = colon >= 0 ? authority[..colon] : authority;
                if (!IsPublicHost(rawHost)) return false;
            }
        }
        if (!IsPublicHost(parsed.Host)) return false;
        uri = parsed;
        return true;
    }

    public static string DefaultRelativeForCategory(string kind) => kind switch
    {
        "logs" or "workflows" or "input" or "output" => kind,
        "ultralytics_bbox" => "models/ultralytics/bbox",
        "ultralytics_segm" => "models/ultralytics/segm",
        _ => $"models/{kind}",
    };
}

public static class RequestValidation
{
    private static readonly Regex FolderIdRegex = new(@"\A[A-Za-z0-9_-]{8,160}\z", RegexOptions.CultureInvariant);
    private static readonly Regex Sha256Regex = new(@"\A[0-9a-fA-F]{64}\z", RegexOptions.CultureInvariant);
    private static readonly Regex FilenameRegex = new(@"\A[\w][\w .()+,@-]{0,199}\z", RegexOptions.CultureInvariant);
    private static readonly Regex SlugRegex = new(@"\A[a-z][a-z0-9_-]{0,39}\z", RegexOptions.CultureInvariant);
    private static readonly Regex HfRepoRegex = new(@"\A[\w.-]+/[\w.-]+\z", RegexOptions.CultureInvariant);
    public static IReadOnlyList<string> WeightFormats { get; } =
        ["auto", "safetensors", "gguf", "pt", "pth", "ckpt", "bin", "onnx", "sft"];

    public static string ModelFormat(string filename) => WeightFormats.Skip(1).FirstOrDefault(
        format => filename.EndsWith("." + format, StringComparison.OrdinalIgnoreCase)) ?? "";

    public static string CompleteModelFilename(string? value, string format)
    {
        var name = value?.Trim() ?? "";
        return name.Length == 0 || format is "auto" or "自动" || ModelFormat(name).Length != 0 ? name : name + "." + format;
    }

    public static bool IsValidDownloadName(string? value) => string.IsNullOrWhiteSpace(value) || FilenameRegex.IsMatch(value.Trim());
    public static bool IsValidFolderId(string? value) => !string.IsNullOrWhiteSpace(value) && FolderIdRegex.IsMatch(value.Trim());

    public static bool IsValidRelativePath(string? value)
    {
        var trimmed = value?.Trim() ?? "";
        if (trimmed.Length == 0) return true;
        if (trimmed.Length > 700) return false;
        if (trimmed.IndexOfAny(['\\', ':', '$', '\r', '\n', '\0']) >= 0) return false;
        return trimmed.Split('/').All(seg => seg.Length > 0 && seg != "." && seg != ".." && seg == seg.Trim());
    }

    public static bool IsValidSha256(string? value) => !string.IsNullOrWhiteSpace(value) && Sha256Regex.IsMatch(value.Trim());

    public static bool IsValidModelFilename(string? value)
    {
        var trimmed = value?.Trim() ?? "";
        if (!FilenameRegex.IsMatch(trimmed)) return false;
        return ModelFormat(trimmed).Length > 0;
    }

    public static bool IsValidHfRepo(string? value)
    {
        var trimmed = value?.Trim() ?? "";
        return HfRepoRegex.IsMatch(trimmed) && trimmed.Split('/').All(p => p != "." && p != "..");
    }

    public static bool IsValidSlug(string? value) => !string.IsNullOrWhiteSpace(value) && SlugRegex.IsMatch(value.Trim());
    public static bool IsPrintableAsciiSecret(string value) => value.All(ch => ch >= 33 && ch <= 126);

    public static string? ValidateMappings(MappingsModel cfg)
    {
        if (!cfg.Folders.ContainsKey("logs"))
            return Loc.Current.Pick("请先配置可写的 logs 日志目录", "Please configure a writable logs folder.");
        foreach (var (kind, binding) in cfg.Folders)
        {
            if (!IsValidFolderId(binding.FolderId))
                return Loc.Current.Pick($"分类「{kind}」的文件夹 ID 无效", $"Invalid folder ID for '{kind}'.");
            if (!IsValidRelativePath(binding.Relative))
                return Loc.Current.Pick($"分类「{kind}」的子目录路径无效", $"Invalid subfolder path for '{kind}'.");
        }
        if (cfg.Folders.ContainsKey("bundle") && (!IsValidSha256(cfg.BundleSha256) || !IsValidSha256(cfg.RequirementsSha256)))
            return Loc.Current.Pick("配置镜像包时需要填写 64 位 SHA-256 校验值", "Bundle mapping requires 64-char SHA-256 checksums.");
        return null;
    }
}

internal static class JsonRead
{
    public static JsonElement? NullableObject(JsonElement el, string key) =>
        el.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.Object ? v : null;

    public static string? NullableString(JsonElement el, string key) =>
        el.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.String
            ? (string.IsNullOrEmpty(v.GetString()) ? null : v.GetString())
            : null;

    public static bool Bool(JsonElement el, string key, bool fallback = false) =>
        el.TryGetProperty(key, out var v) && v.ValueKind is JsonValueKind.True or JsonValueKind.False
            ? v.GetBoolean()
            : fallback;

    public static int Int(JsonElement el, string key, int fallback = 0) =>
        el.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out var n) ? n : fallback;

    public static int? NullableInt(JsonElement el, string key) =>
        el.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out var n) ? n : null;

    public static long Long(JsonElement el, string key, long fallback = 0) =>
        el.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out var n) ? n : fallback;

    public static long? NullableLong(JsonElement el, string key) =>
        el.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out var n) ? n : null;

    public static double? NullableDouble(JsonElement el, string key) =>
        el.TryGetProperty(key, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetDouble(out var d) ? d : null;

    public static List<string> StringList(JsonElement el, string key) =>
        el.TryGetProperty(key, out var v) ? StringArray(v) : [];

    public static List<string> StringArray(JsonElement arr)
    {
        var list = new List<string>();
        if (arr.ValueKind != JsonValueKind.Array) return list;
        foreach (var item in arr.EnumerateArray())
        {
            if (item.ValueKind == JsonValueKind.String && item.GetString() is { Length: > 0 } s)
                list.Add(s);
        }
        return list;
    }

    public static IReadOnlyList<string> DefaultIfEmptyList(this List<string> source, IReadOnlyList<string> fallback) =>
        source.Count > 0 ? source : fallback;
}
