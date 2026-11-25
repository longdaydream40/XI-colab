# 前端接入 · EasyColab ComfyUI 后端 v1

默认服务地址：`http://100.126.201.48:8765`，走本机 Tailscale 组网。可以在客户端覆盖成自己部署的 HTTPS 域名。服务端部署和授权配置见 [README](README.md)。

## 请求规则

所有 `/v1/*` 请求加 `Authorization: Bearer <配对令牌>`。有请求体时发 `Content-Type: application/json`。不要把令牌拼到 URL 或日志；Android 交给系统密钥库保护，Windows 交给凭据管理器或数据保护接口，Data Protection API（DPAPI）。不自动重试开机、下载或反馈请求，网络超时先拉状态确认是否已经受理。

错误体为 `{"code":"preflight_required","message":"…"}`。字段错误返回 `422`，可能另有 `fields`，不会回显提交值。`401` 可能是本地配对失效或 Google 授权失效，按 `code` 区分。`409` 表示操作和当前阶段冲突，`502/503` 表示外部服务失败或尚未配置。`GET /v1/openapi.json` 可用于生成类型。

## 接口表

| 请求 | 参数 / 结果 |
|---|---|
| `GET /v1/ping` | `ok`、`api_version`、`server_time`。客户端用单调计时器测请求至响应的毫秒数，不拿两台时钟相减。测到的是控制机往返时延，不是 Colab 卡的延迟。 |
| `GET /v1/capabilities` | 可选显卡、支持映射的模型分类、下载来源。显卡列表不表示实时库存。 |
| `GET /v1/state` | `session`、`google`、`usage`、`mappings`、`secrets_configured`、`archive_pending`、`server_time` 一次返回。运行或安装时建议 3–5 秒拉一次，空闲时放慢。断网保留旧值但标记失联。 |
| `GET /v1/usage` | `balance`、`units_per_hour`、`active_assignments`、`source: colab_account`、`at`、`stale`。这是账号总账单速率，不是单实例估算；出错时会保留旧值或返回空指标。 |
| `GET /v1/events?limit=70` | `items` 按时间先后排列，包括启动步骤、下载结果、归档相关事件。上限 250。 |
| `POST /v1/google/login` | 无请求体。`201` 和 `{id, step: "drive", url, expires_in}`。在系统浏览器打开 `url`。当前有实例时禁止切 Google 账号。 |
| `GET /v1/google/login/{id}` | `step: drive / colab / failed`；`colab` 时有下一步浏览器地址 `url`。 |
| `POST /v1/google/login/{id}/complete` | `{"code":"Google 页面给的一次性授权码"}`。返回 `{drive, colab}` 为已授权的两个邮箱；不要要求用户输入 Google 密码。 |
| `PUT /v1/secrets` | `{"civitai_key":"…","huggingface_token":"…"}`。字段可省略；传 `null` 删除该项。响应只有两个布尔状态。 |
| `GET /v1/drive/folders?parent=root&page=...` | `items: [{id,name,writable}]`、`next_page`；向下浏览时传父文件夹 ID。第一版针对「我的云端硬盘」和账号可直访的文件夹，不承诺支持共享云端硬盘、快捷方式或共享链接的资源密钥。 |
| `GET /v1/mappings` | 当前映射。 |
| `PUT /v1/mappings` | 整份替换，见下方例子；只能在无活动实例时修改。保存后旧的预检编号失效。 |
| `POST /v1/preflight` | 无请求体；返回 `{id,ok,folders,errors,expires}`。`folders` 为各分类真实文件夹 ID，`errors` 以分类为键，`expires` 是秒级 Unix 时间。失败的 `id` 是 `null`。 |
| `POST /v1/session/start` | `202` 只表示受理。参数见下；继续拉 `state` 看就绪、失败或释放状态。 |
| `PUT /v1/session/idle` | `{"minutes":20}`，5–120 分钟。须运行中。 |
| `POST /v1/session/stop` | `202` 只表示发起停止；等 `release_confirmed: true` 才表示 Colab 确认该实例不再分配。 |
| `GET /v1/workbench` | `{url, username, password}`，仅在 `running` 返回。直接在客户端加载 `url`，不经过控制机。密码每个实例独立且不拼入 URL。 |
| `POST /v1/downloads` | 返回 `202` 与任务 `id`，下载进度在 `state.session.tasks[id]`。每实例同一时刻只跑一个下载，目标必须是已有的可写模型分类。 |
| `POST /v1/feedback` | `{"text":"节点初始化失败，请检查","category":"issue"}`；返回归档 `id`。写入本机队列不是已保存到网盘。 |
| `GET /v1/archives/{id}` | `queued_for_drive` 或 `saved_to_drive`；后者另有 `saved_at`。用于反馈送达提示。 |

## 映射与实例状态

```json
{
  "folders": {
    "logs": {"folder_id": "MyArchiveFolderId"},
    "loras": {"folder_id": "SelectedFolderId", "relative": "AI/我的LoRA"},
    "diffusion_models": {"folder_id": "SelectedDiffusionFolderId"},
    "workflows": {"folder_id": "SelectedWorkflowFolderId"},
    "output": {"folder_id": "SelectedOutputFolderId"}
  },
  "required_nodes": ["LoraLoaderModelOnly"],
  "required_models": {"loras": ["my-character.safetensors"]}
}
```

选中最终文件夹时省略 `relative`。同一根下路径可用 `/` 分隔，不允许绝对路径、`..` 或无法唯一匹配的同名文件夹。支持的模型分类以 `/v1/capabilities` 为准：LoRA 用 `loras`，扩散模型用 `diffusion_models`，不是 `checkpoints`。`bundle` 映射目录时要提供 `bundle_sha256` 和 `requirements_sha256`。`input/output/workflows/logs` 必须可写；其余可只读。选好映射的结果在分配前先核对，再由新实例检查真正挂载和文件可见性。

```json
{"gpu":"L4","high_memory":false,"idle_minutes":30,"max_runtime_minutes":240,"preflight_id":"填预检返回的UUID"}
```

`phase` 依次可能是 `idle`、`queued`、`allocating`、`booting`、`running`、`stopping`、`release_pending`、`stopped` 或 `failed`。百分比 `progress` 是部署步骤，不是时间估算；`detail` 给出细分阶段；`error` 是安全摘要。显示 `gpu_name` 前用用户选择的 `gpu` 写「待确认」。`release_pending` 时不要提供重复开机入口。`flush` 为 `confirmed`、`unconfirmed` 或空；未确认写回时别说作品一定已上云。`max_runtime_minutes` 可设 20–720，控制整次使用时限；到时限即使队列忙也会开始收尾。

## 下载

模型由 Colab 读取并直接写到 Drive，控制机只发任务参数。`source` 和 `target` 必填。`filename`、`file_format`、`sha256` 可省略。`filename` 留空就采用来源名称，只填基本名则按格式补后缀；`file_format` 默认为自动识别，也可指定 `safetensors`、`gguf`、`pt`、`pth`、`ckpt`、`bin`、`onnx` 或 `sft`。已知源格式与指定后缀不一致时拒绝写入。控制端的 `/v1/capabilities` 通过 `download_filename_defaults: true` 表示支持这套行为。

| 来源 | 专用字段 |
|---|---|
| `direct` | `url` 为对外可访问的 HTTPS 直链；拒绝本机、内网、非标准端口以及重定向到内网。 |
| `huggingface` | `repo_id` 形如 `owner/model`、`repo_file` 为仓库内文件、`revision` 默认 `main`，需要可复现时传提交号。私有或受限仓库需保存有权访问的读取令牌。 |
| `civitai` | `version_id` 是模型版本编号，不是模型页面编号。`file_id` 省略时优先选同格式的唯一主文件，或唯一候选文件；有歧义才需指定。使用已保存的 Civitai 密钥，按发布的 SHA-256 校验。失败时不会把网页当模型保存。 |

示例：`{"source":"civitai","target":"loras","filename":"my-model.safetensors","version_id":123,"file_id":456}`。示例编号仅作格式说明。任务数据有 `state: running / succeeded / failed`、`bytes`、可用时的 `total_bytes`、成功后的 `filename` 和 `sha256`，或失败的 `error`。文件先写临时名称，核对网盘回读，再发布最终名称；发现同名时拒绝覆盖。部分下载不做断点续传。

## Android / Windows 接入

- Android：源码在 `clients/android/src/main/java/xi/easycolab/EasyColabClient.java`，最低版本 Android API 26。把类并入项目或通过 `verify.sh` 生成的 JAR 引用，传给它一个后台 `Executor`。项目清单需要互联网权限。若使用默认 Tailscale HTTP 地址，把 `clients/android/network_security_config.xml` 复制到应用 `res/xml/`，声明 `android:networkSecurityConfig="@xml/network_security_config"`，只放开这个地址。不要全局允许明文。工作台用 WebView：加载返回的 `url`，在 `onReceivedHttpAuthRequest` 仅当主机和本次工作台主机一致、认证域为 `EasyColab ComfyUI` 时才 `handler.proceed(username,password)`，其它请求取消。不要覆盖网页证书错误。
- Windows：源码项目 `clients/windows/EasyColab.Client.csproj` 可直接作为 .NET 10 库引用，用 `EasyColabClient` 调用上表。接 WebView2 时监听 `BasicAuthenticationRequested` 并按同样的主机和认证域校验后填 `Response.UserName`、`Response.Password`，使用 `Navigate(url)` 打开。若改用系统浏览器，让浏览器弹认证框即可。两个端都不要把控制端令牌发给 ComfyUI。
- 上文是连接库的用法；仓库也有现成的 Android 和 Windows 客户端，入口见[项目首页](../../README.md)。
