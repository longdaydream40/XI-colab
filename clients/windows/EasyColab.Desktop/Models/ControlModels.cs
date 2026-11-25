using System.Globalization;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace Xi.EasyColab.Desktop.Models;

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
    Direct,
    HuggingFace,
    Civitai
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

    public static string LabelZh(this SessionPhase phase) => phase switch
    {
        SessionPhase.Idle => "空闲待命",
        SessionPhase.Queued => "排队受理中",
        SessionPhase.Allocating => "申请云端显卡中",
        SessionPhase.Booting => "环境部署与挂载中",
        SessionPhase.Running => "工作台运行中",
        SessionPhase.Stopping => "正在刷写网盘并停机",
        SessionPhase.ReleasePending => "等待释放确认",
        SessionPhase.Stopped => "已安全释放",
        SessionPhase.Failed => "启动或运行异常",
        _ => "空闲待命"
    };

    public static string DetailZh(string? detail) => detail switch
    {
        null or "" => "等待指令",
        "preflight_recheck" => "开机前快速核对网盘目录与额度",
        "resolving_drive_folders" => "正在快速定位网盘目录",
        "verifying_account_and_folders" => "正在核对账号额度与目录映射",
        "requesting_selected_gpu" => "正在向 Google Colab 申请目标显卡",
        "uploading_worker" => "正在把小助手送到云端机器上",
        "checking_drive_broker" or "drive_broker_reachable" => "正在打通云端网盘加密令牌通道",
        "booting" or "worker_started" => "云端小助手已就位",
        "checking_gpu_and_tools" => "核验显卡型号并并行准备工具链",
        "mounting_drive" => "正在高速并行挂载 Google Drive 目录",
        "installing_comfy" or "restoring_comfyui" => "正在恢复 ComfyUI 主程序与依赖",
        "caching_required_models" => "正在把核心模型预热到云端高速固态硬盘",
        "starting_comfy" or "starting_and_verifying_comfyui" => "正在启动 ComfyUI 并自检节点与模型",
        "checking_authenticated_tunnel" or "waiting_public_tunnel" => "小云朵正在为 ComfyUI 铺好安全通道，马上就好啦～",
        "ready" => "ComfyUI 工作台已就绪，开始创作吧",
        "stop_requested" => "已收到停机请求，正在温柔收尾",
        "stop_requested_during_allocation" => "申请阶段收到停机请求，正在等待释放",
        "draining_drive_writes" => "正在停止服务并等待网盘缓存安全写回",
        "drive_flush_confirmed" => "网盘缓存已全部安全写回",
        "drive_flush_unconfirmed" => "达到等待上限，已先释放避免计费",
        "release_confirmed" => "Colab 已确认释放该实例",
        "release_unconfirmed" => "Colab 正在确认释放，控制端持续跟进中",
        "colab_assignment_ended" => "云端算力会话已结束",
        "preflight_failed" => "网盘目录校验没通过呢，点开日志看看哪一项需要调整哦",
        "compute_units_required" => "算力小钱包暂时空啦，需要付费计算单元大于 0 才能开机哦",
        "startup_timeout" => "云端准备时间稍长，已贴心自动回收释放啦",
        "worker_failed" => "云端环境准备遇到了一点小波折",
        "worker_health_lost" => "云端工作台刚才走神失联啦，已自动收尾释放",
        "controller_restarted" => "控制服务重启，正在安全回收旧实例",
        "controller_shutdown" => "控制服务关闭，正在安全回收旧实例",
        _ => detail
    };

    public static string EventTitleZh(string? ev) => ev switch
    {
        null or "" => "系统动态",
        "session_queued" => "已收到开机任务",
        "session_allocating" => "申请云端显卡",
        "session_booting" => "云端环境部署",
        "session_running" => "工作台运行就绪",
        "session_stopping" => "正在安全停机",
        "session_release_pending" => "等待释放确认",
        "session_stopped" => "实例已安全释放",
        "session_failed" => "这次启动没能完成",
        "download_queued" => "已加入模型下载队列",
        "download_succeeded" => "模型已成功写入网盘",
        "download_failed" => "模型下载没能完成",
        "feedback" => "已记录一条问题反馈",
        "monitor_internal_error" => "后台巡检遇到短暂波动",
        _ => ev
    };

    public static bool IsSoftTunnelWait(string? text)
    {
        if (string.IsNullOrWhiteSpace(text)) return false;
        var lower = text.ToLowerInvariant();
        return lower.Contains("public comfyui tunnel")
            || lower.Contains("checking_authenticated_tunnel")
            || lower.Contains("waiting_public_tunnel");
    }

    public static string FriendlyErrorZh(string? code, string? rawMessage = null)
    {
        var raw = rawMessage?.Trim() ?? "";
        if (IsSoftTunnelWait(raw) || code is "checking_authenticated_tunnel" or "waiting_public_tunnel")
            return "小云朵正在为 ComfyUI 铺好安全通道，马上就好啦～";

        var byCode = (code ?? "").Trim().ToLowerInvariant() switch
        {
            "unauthorized" => "配对令牌好像过期或不太对劲呢，去「连接 · 授权 · 密钥」重新贴一下就好啦～",
            "google_auth_required" => "还没完成 Google Drive 和 Colab 双步授权哦，先去设置页点一下授权吧～",
            "mappings_incomplete" => "网盘目录映射还差一点点呢，请先配好可写的 logs 目录（配了 bundle 时也要填上两个 SHA-256 哦）～",
            "preflight_required" => "刚才的预检编号已经过期或变动啦，可以重新预检一次，或者直接跳过预检一键开机哦～",
            "preflight_failed" => "网盘目录或权限好像有点变化呢，去「网盘映射」看一眼再试就好啦～",
            "session_active" => "现在还有一台云端显卡在工作或收尾中哦，等它完全释放后再开新卡更省心～",
            "compute_units_required" => "算力小钱包暂时空啦，需要 Google Colab 付费计算单元大于 0 才能开启 ComfyUI 哦～",
            "colab_capacity" => "Google Colab 这会儿该型号显卡有点抢手呢，暂时没分到名额，可以稍等一下或换款显卡试试～",
            "colab_allocation_http" => "Google Colab 刚才回应有点小脾气，没能分到显卡，过一会儿再试试吧～",
            "colab_allocation_timeout" => "等 Google Colab 分配显卡稍微超时啦，控制端会自动核对不会漏释放哦～",
            "colab_allocation_connection" => "连接 Google Colab 的小网线刚才晃了一下，检查网络后再试试吧～",
            "colab_usage_unavailable" => "暂时没查到 Colab 余额，为安全起见还没开机哦，稍后再试一次吧～",
            "colab_release_unconfirmed" => "Colab 还在确认释放显卡，控制端会自动继续跟进，别担心～",
            "colab_upload_failed" => "向云端机器发送启动文件时卡顿了一下，已安排回收，重新点开机就好～",
            "colab_proxy" => "云端通道地址看起来不太对劲，为安全起见已停止连接哦～",
            "worker_bootstrap_failed" => "云端小助手刚准备启动时摔了一跤，已帮你回收显卡，可以重新开机试试～",
            "worker_not_running" => "ComfyUI 工作台还没准备好呢，等实例进入运行状态再来哦～",
            "worker_busy" => "云端小助手这会儿正忙着处理上一个任务呢，等它忙完再试吧～",
            "worker_unavailable" => "云端小助手暂时没回应，过几秒刷新一下状态看看哦～",
            "worker_failed" => "云端环境准备时遇到了点小状况，已帮你自动释放避免扣费，点开日志可以看英文详情～",
            "worker_health_lost" => "云端工作台刚才不小心失联啦，已贴心收尾释放，点开日志可以看英文详情哦～",
            "startup_timeout" => "这次云端部署花的时间比平时久了点，已自动回收释放不会多扣费，随时可以重试～",
            "drive_missing" => "在 Google Drive 里没找到这个目录哦，确认一下文件夹还在不在吧～",
            "drive_denied" => "Google Drive 暂时没有放行权限呢，检查一下授权账号和文件夹权限吧～",
            "drive_unavailable" => "Google Drive 刚才有点忙没回话，稍等几秒再试试就好～",
            "drive_not_folder" => "选中的这一项好像不是可读文件夹呢，换个目录试试看吧～",
            "drive_read_only" => "这个网盘目录目前是只读的，没法写入文件哦，请换成可写目录～",
            "drive_ambiguous" => "网盘里找到好几个同名目录啦，直接点选具体文件夹 ID 就不会认错啦～",
            "drive_missing_child" => "映射路径里的子目录或必需文件还没找到呢，去网盘确认一下吧～",
            "drive_not_binary" => "目标项看起来是快捷方式或在线文档，需要普通的模型/压缩包文件哦～",
            "drive_download_denied" => "这个文件在网盘里被禁止下载啦，检查一下权限设置哦～",
            "bundle_digest" => "ComfyUI 交付包的 SHA-256 校验值对不上呢，确认一下有没有更新文件吧～",
            "download_mapping_required" => "这个模型分类还没绑定可写的网盘目录哦，先去「网盘映射」设置一下吧～",
            "invalid_source" => "下载地址或来源参数有点小问题呢，核对一下再提交吧～",
            "validation_error" => "填写的内容格式好像有点小偏差，检查一下输入项再试哦～",
            "archive_folder_missing" => "还没配置 logs 日志归档目录呢，先去「网盘映射」选一个可写目录吧～",
            "body_too_large" => "发送的内容稍微有点太长啦，精简一下再试哦～",
            "invalid_secret" => "密钥里不能有空格或特殊不可见字符哦，重新粘贴一下吧～",
            "invalid_folder" => "文件夹 ID 格式不太对呢，重新从网盘浏览器里选一下就好～",
            "oauth_invalid_state" => "这次授权链接已经过期或失效啦，重新点一下发起授权吧～",
            "archive_missing" => "没找到这条归档记录呢，稍后再刷新看看吧～",
            "colab_bootstrap_or_allocate_failed" => "开机引导中途遇到一点小波动，已自动核对并释放显卡，可以放心重试哦～",
            "internal_error" => "控制端刚才打了个小盹，没能完成这次操作，再点一次试试吧～",
            _ => null
        };
        if (byCode is not null) return byCode;
        if (string.IsNullOrWhiteSpace(raw)) return "哎呀，刚才遇到了一点小状况，稍后再试试吧～";

        var lower = raw.ToLowerInvariant();
        if (lower.Contains("already exists")) return "网盘里已经有同名文件啦，换个名字就不会覆盖旧文件哦～";
        if (lower.Contains("sha-256") || lower.Contains("hash mismatch")) return "文件校验码（SHA-256）没对上呢，为保证文件完整已取消，点开日志看英文详情哦～";
        if (lower.Contains("not enough instance disk")) return "云端机器硬盘剩余空间有点紧张啦，装不下全部必选模型呢～";
        if (lower.Contains("required model is not visible")) return "挂载后没看到必选模型文件呢，去网盘确认一下文件名和路径吧～";
        if (lower.Contains("unexpected hardware")) return "Colab 分到的显卡型号和选的不太一致，为避免浪费已自动取消啦～";
        if (lower.Contains("before the workbench was ready")) return "云端机器在部署完成前提前下线啦，已确认释放不会计费，重新开机试试吧～";
        if (lower.Contains("comfyui exited during startup")) return "ComfyUI 启动时遇到了一点依赖或节点小问题，点开日志可以查看具体英文模块名哦～";
        if (lower.Contains("comfyui did not become ready") || lower.Contains("startup deadline")) return "ComfyUI 启动耗时有点长，已自动安全回收显卡，随时可以再试试哦～";
        if (lower.Contains("drive mount failed")) return "Google Drive 网盘挂载没能成功呢，点开日志看看英文原因再试吧～";
        if (lower.Contains("token broker") || lower.Contains("drive token")) return "云端获取网盘授权令牌时有点卡顿，稍后再试一次吧～";
        if (lower.Contains("cloudflare") || lower.Contains("tunnel")) return "公网安全隧道暂时没建好呢，过一小会儿重新开机试试吧～";
        if (lower.Contains("health checks stopped") || lower.Contains("runtime process exited")) return "云端运行进程刚才意外中断啦，已帮你收尾释放，点开日志可以看英文详情～";
        if (lower.Contains("compute units") || lower.Contains("balance")) return "算力额度不足或暂时查不到余额呢，确认 Colab 付费计算单元后再试吧～";
        if (lower.Contains("did not confirm release") || lower.Contains("not confirmed release")) return "Colab 还在确认释放显卡，控制端会继续自动重试，请稍候一下哦～";
        if (lower.Contains("timeout") || lower.Contains("timed out") || lower.Contains("canceled")) return "网络请求稍微超时了一点点（为安全不会自动重试），先刷新一下状态看看哦～";
        if (lower.Contains("connection") || lower.Contains("refused") || lower.Contains("failed to fetch") || lower.Contains("unreachable") || lower.Contains("name resolution"))
            return "暂时连不上控制端啦，已经帮你留好上次的状态，检查 Tailscale 或网络后点重连就好～";
        if (lower.Contains("transfer did not complete") || lower.Contains("download")) return "模型下载中途被打断了呢，点开日志可以查看英文详情，稍后再试一次吧～";

        // If already Chinese, return as-is with gentle tone; if mostly English, present a warm Chinese summary.
        int cjkCount = raw.Count(ch => ch >= 0x4E00 && ch <= 0x9FFF);
        if (cjkCount >= 2) return raw;
        return "哎呀，刚才遇到了一点小状况～ 可以去「事件日志」点开对应记录查看完整英文详情哦";
    }

    public static string CategoryZh(string kind) => kind switch
    {
        "logs" => "日志归档 (logs · 必填可写)",
        "bundle" => "ComfyUI 交付包 (bundle)",
        "workflows" => "工作流 (workflows · 可写)",
        "input" => "输入素材 (input · 可写)",
        "output" => "成品输出 (output · 可写)",
        "diffusion_models" => "扩散主模型 (diffusion_models)",
        "loras" => "LoRA 模型 (loras)",
        "text_encoders" => "文本编码器 (text_encoders)",
        "vae" => "VAE 解码器 (vae)",
        "upscale_models" => "放大模型 (upscale_models)",
        "ultralytics" => "Ultralytics 检测器 (ultralytics)",
        "ultralytics_bbox" => "BBox 检测器 (ultralytics_bbox)",
        "controlnet" => "ControlNet (controlnet)",
        "checkpoints" => "Checkpoints (checkpoints)",
        _ => kind
    };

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
    bool DownloadFilenameDefaults = false,
    bool OptionalPreflight = true)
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
        ["T4", "L4", "G4", "A100", "H100"],
        DefaultModels,
        ["direct", "huggingface", "civitai"],
        1,
        false,
        true);

    public static CapabilitiesModel FromJson(JsonElement el) => new(
        JsonRead.StringList(el, "gpu_choices").DefaultIfEmptyList(["T4", "L4", "G4", "A100", "H100"]),
        JsonRead.StringList(el, "model_categories").DefaultIfEmptyList(DefaultModels),
        JsonRead.StringList(el, "download_sources").DefaultIfEmptyList(["direct", "huggingface", "civitai"]),
        JsonRead.Int(el, "max_parallel_sessions", 1),
        JsonRead.Bool(el, "download_filename_defaults"),
        JsonRead.Bool(el, "optional_preflight", true));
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
    public string CategoryDisplay => PhaseHelpers.CategoryZh(Category);
    public string PathSummary => string.IsNullOrWhiteSpace(Relative)
        ? $"ID: {FolderId}"
        : $"ID: {FolderId}  /  {Relative}";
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

    public static MappingsModel CreateKrea2Preset(string rootFolderId)
    {
        var id = rootFolderId.Trim();
        var model = new MappingsModel
        {
            BundleSha256 = "674fdb1ff859e22cbaa9face19fb980b9a6a871f510aa183fd33d2928a5d99e6",
            RequirementsSha256 = "d5b5b78bd7d7f1a8d2d31b6621beb8689cd3f4745de8ab424bfb3518c08d8752"
        };
        var pairs = new (string Kind, string Rel)[]
        {
            ("bundle", ""),
            ("workflows", "workflows"),
            ("input", "input"),
            ("output", "output"),
            ("logs", "logs"),
            ("diffusion_models", "models/diffusion_models"),
            ("text_encoders", "models/text_encoders"),
            ("vae", "models/vae"),
            ("loras", "models/loras"),
            ("ultralytics", "models/ultralytics"),
            ("ultralytics_bbox", "models/ultralytics/bbox"),
            ("upscale_models", "models/upscale_models")
        };
        foreach (var (kind, rel) in pairs)
            model.Folders[kind] = new FolderBindingModel { Category = kind, FolderId = id, Relative = rel };

        model.RequiredNodes.AddRange(["LoraLoaderModelOnly", "UNETLoader", "VAELoader", "UltralyticsDetectorProvider"]);
        model.RequiredModels["diffusion_models"] = ["krea2_turbo_int8_convrot.safetensors"];
        model.RequiredModels["text_encoders"] = ["qwen3vl_4b_fp8_scaled.safetensors"];
        model.RequiredModels["vae"] = ["qwen_image_vae.safetensors"];
        model.RequiredModels["upscale_models"] = ["RealESRGAN_x4plus_anime_6B.pth"];
        model.RequiredModels["ultralytics"] = ["bbox/face_yolov8m.pt"];
        model.RequiredModels["ultralytics_bbox"] = ["face_yolov8m.pt"];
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
    public string StateBadgeZh => State switch
    {
        "succeeded" => "已完成并回读核验",
        "failed" => "失败",
        _ => "下载写入中"
    };
    public string BytesDisplay => TotalBytes is > 0
        ? $"{PhaseHelpers.FormatBytes(Bytes)} / {PhaseHelpers.FormatBytes(TotalBytes.Value)}"
        : PhaseHelpers.FormatBytes(Bytes);
    public string FriendlyError => string.IsNullOrWhiteSpace(Error)
        ? ""
        : PhaseHelpers.FriendlyErrorZh(null, Error);
}

public sealed record SessionModel(
    string? Id,
    SessionPhase Phase,
    string? Detail,
    string? Gpu,
    string? GpuName,
    int Progress,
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
        null, SessionPhase.Idle, null, null, null, 0, false, 0, 0, 0, 30, 240,
        null, null, null, null, false, [], [], false, null);

    public string DisplayGpuLabel => !string.IsNullOrWhiteSpace(GpuName)
        ? GpuName
        : !string.IsNullOrWhiteSpace(Gpu) ? $"{Gpu}（待确认）" : "未分配";

    public bool HasRunningDownload => Tasks.Any(t => t.IsRunning);
    public bool CanStartNewSession => !Phase.IsActive() && Phase != SessionPhase.ReleasePending;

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
        return new(
            JsonRead.NullableString(v, "id"),
            PhaseHelpers.Parse(JsonRead.NullableString(v, "phase")),
            JsonRead.NullableString(v, "detail"),
            JsonRead.NullableString(v, "gpu"),
            JsonRead.NullableString(v, "gpu_name"),
            Math.Clamp(JsonRead.Int(v, "progress"), 0, 100),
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

public sealed record ControlSnapshotModel(
    SessionModel Session,
    GoogleAccountsModel Google,
    UsageMetricsModel Usage,
    SecretsStatusModel SecretsConfigured,
    MappingsModel Mappings,
    int ArchivePending,
    string? ServerTime)
{
    public static ControlSnapshotModel Empty => new(
        SessionModel.Idle,
        new(null, null),
        UsageMetricsModel.Empty,
        new(false, false),
        new(),
        0,
        null);

    public static ControlSnapshotModel FromJson(JsonElement el) => new(
        SessionModel.FromJson(JsonRead.NullableObject(el, "session")),
        GoogleAccountsModel.FromJson(JsonRead.NullableObject(el, "google")),
        UsageMetricsModel.FromJson(JsonRead.NullableObject(el, "usage")),
        SecretsStatusModel.FromJson(JsonRead.NullableObject(el, "secrets_configured")),
        MappingsModel.FromJson(JsonRead.NullableObject(el, "mappings")),
        JsonRead.Int(el, "archive_pending"),
        JsonRead.NullableString(el, "server_time"));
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
    public string TitleZh => PhaseHelpers.EventTitleZh(Event);
    public bool IsSoftNotice => PhaseHelpers.IsSoftTunnelWait(Error) || PhaseHelpers.IsSoftTunnelWait(Detail);
    public string FriendlyError => string.IsNullOrWhiteSpace(Error) || IsSoftNotice
        ? ""
        : PhaseHelpers.FriendlyErrorZh(Detail, Error);
    public string SoftNoticeText => IsSoftNotice
        ? "小云朵正在为 ComfyUI 铺好安全通道，马上就好啦～"
        : "";
    public string MetaLine => string.Join(" · ", new[]
    {
        Detail is not null ? PhaseHelpers.DetailZh(Detail) : null,
        Gpu is not null ? $"GPU: {Gpu}" : null,
        Progress is not null ? $"步骤 {Progress}%" : null,
        Flush is not null ? $"写回: {(Flush == "confirmed" ? "已确认" : "未确认")}" : null,
        Reason is not null ? $"原因: {PhaseHelpers.DetailZh(Reason)}" : null
    }.Where(x => !string.IsNullOrWhiteSpace(x)));

    public string TimeShort => At.Replace("T", " ").Replace("+00:00", "");

    public static ControlEventModel FromJson(JsonElement el)
    {
        string? taskSummary = null;
        if (el.TryGetProperty("task", out var t) && t.ValueKind == JsonValueKind.Object)
        {
            var st = JsonRead.NullableString(t, "state") switch
            {
                "succeeded" => "已完成",
                "failed" => "未完成",
                "running" => "下载中",
                var other => other ?? ""
            };
            var sha = JsonRead.NullableString(t, "sha256");
            var err = JsonRead.NullableString(t, "error");
            taskSummary = $"下载: {st}"
                + (sha is { Length: > 12 } ? $" · SHA256: {sha[..12]}…" : "")
                + (!string.IsNullOrWhiteSpace(err) ? $" · {PhaseHelpers.FriendlyErrorZh(null, err)}" : "");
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
    public string PermissionLabel => Writable ? "可写" : "只读";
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
    public string StatusDisplay => IsSavedToDrive
        ? $"已归档至 Google Drive · {SavedAt}"
        : "已写入本机队列 (queued_for_drive)，等待同步网盘";
}

/// <summary>
/// Strictly enforces docs/backend/API.zh-CN.md for WebView2 BasicAuthenticationRequested:
/// Proceed ONLY when the request URI host matches the active workbench host AND the WWW-Authenticate
/// challenge specifies realm "EasyColab ComfyUI".
/// </summary>
public static class WorkbenchAuthGuard
{
    public const string RequiredRealm = "EasyColab ComfyUI";
    private static readonly Regex RealmPattern = new("realm\\s*=\\s*\"([^\"]+)\"", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    public static bool ShouldRespond(string? challengeUri, string? challengeHeader, Uri? workbenchUrl)
    {
        if (string.IsNullOrWhiteSpace(challengeUri) || string.IsNullOrWhiteSpace(challengeHeader) || workbenchUrl is null)
            return false;
        if (!Uri.TryCreate(challengeUri, UriKind.Absolute, out var reqUri))
            return false;
        if (!string.Equals(reqUri.Scheme, "https", StringComparison.OrdinalIgnoreCase))
            return false;
        if (!string.Equals(reqUri.Host, workbenchUrl.Host, StringComparison.OrdinalIgnoreCase))
            return false;

        var match = RealmPattern.Match(challengeHeader);
        return match.Success && string.Equals(match.Groups[1].Value, RequiredRealm, StringComparison.Ordinal);
    }
}

public static class RequestValidation
{
    private static readonly Regex FolderIdRegex = new(@"\A[A-Za-z0-9_-]{8,160}\z", RegexOptions.CultureInvariant);
    private static readonly Regex Sha256Regex = new(@"\A[0-9a-fA-F]{64}\z", RegexOptions.CultureInvariant);
    private static readonly Regex FilenameRegex = new(@"\A[\w][\w .()+,@-]{0,199}\z", RegexOptions.CultureInvariant);
    private static readonly Regex SlugRegex = new(@"\A[a-z][a-z0-9_-]{0,39}\z", RegexOptions.CultureInvariant);
    private static readonly Regex HfRepoRegex = new(@"\A[\w.-]+/[\w.-]+\z", RegexOptions.CultureInvariant);
    public static IReadOnlyList<string> WeightFormats { get; } =
        ["自动", "safetensors", "gguf", "pt", "pth", "ckpt", "bin", "onnx", "sft"];

    public static string ModelFormat(string filename) => WeightFormats.Skip(1).FirstOrDefault(
        format => filename.EndsWith("." + format, StringComparison.OrdinalIgnoreCase)) ?? "";

    public static string CompleteModelFilename(string? value, string format)
    {
        var name = value?.Trim() ?? "";
        return name.Length == 0 || format == "自动" || ModelFormat(name).Length != 0 ? name : name + "." + format;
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
            return "请至少配置可写的 logs 日志归档目录";
        foreach (var (kind, binding) in cfg.Folders)
        {
            if (!IsValidFolderId(binding.FolderId))
                return $"分类「{kind}」的文件夹 ID 无效（需 8–160 位字母/数字/_/-）";
            if (!IsValidRelativePath(binding.Relative))
                return $"分类「{kind}」的相对路径不合法（禁止绝对路径和 ..）";
        }
        if (cfg.Folders.ContainsKey("bundle") && (!IsValidSha256(cfg.BundleSha256) || !IsValidSha256(cfg.RequirementsSha256)))
            return "配置 bundle 时必须填写 64 位 bundle_sha256 与 requirements_sha256";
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
