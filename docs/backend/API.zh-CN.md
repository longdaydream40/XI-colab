# XIcolab · 前端与客户端 API 文档 (v1)

默认控制端地址：`http://100.126.201.48:8765`（Tailscale 内网），也支持部署在自定义 HTTPS 域名下。部署方式见[控制端部署说明](README.md)。

## 认证与通用约定

- 所有 `/v1/*` 接口须携带 `Authorization: Bearer <配对令牌>`；有请求体时携带 `Content-Type: application/json`。
- 令牌不得拼入 URL 或日志；Windows 使用系统 DPAPI 加密，Android 使用 Android Keystore (AES-256-GCM) 加密，网页端默认保存在当前标签页 `sessionStorage`。
- 错误体格式为 `{"code":"...","message":"..."}`。`401` 按 `code` 区分本地配对失效（`unauthorized`）与 Google 授权失效；`409` 表示状态冲突；`422` 表示参数校验失败；`502/503` 表示上游服务不可用。

## 接口列表

| 接口 | 说明 |
| --- | --- |
| `GET /` & `/web/{styles.css,app.js}` & `/assets/xicolab.png` | 同源托管 XIcolab 网页端控制台与品牌图标（严格 CSP，无内联脚本，`frame-src https://*.trycloudflare.com`）。 |
| `GET /v1/ping` | 返回 `ok`、`api_version`、`server_time`，用于测算客户端到控制端的往返延迟。 |
| `GET /v1/capabilities` | 返回可选规格 `gpu_choices`（含 `CPU`、`T4`、`L4`、`G4`、`A100`、`H100`）、支持的 `model_categories`、`download_sources`、`max_parallel_sessions`（默认 `5`）、`cpu_download_mode`、`smart_downloads`。 |
| `GET /v1/state` | 一次返回 `session`（主实例）、`sessions`（所有并发实例数组）、`google`、`usage`、`mappings`、`secrets_configured`、`archive_pending`、`server_time`。 |
| `GET /v1/usage` | 返回 Google Colab 账号级 `balance`、`units_per_hour`、`active_assignments`、`stale`。 |
| `GET /v1/events?limit=70` | 返回事件时间线（上限 250），含启动、503 重试、下载与释放记录。 |
| `POST /v1/google/login` | 发起两步 OAuth 登录，返回 `{id, step: "drive", url, expires_in}`。存在运行中实例时禁止切换账号。 |
| `GET /v1/google/login/{id}` | 查询登录进度，`step` 为 `drive` / `colab` / `failed`。 |
| `POST /v1/google/login/{id}/complete` | 提交 `{"code":"..."}` 完成 Colab 授权，返回 `{drive, colab}`。 |
| `PUT /v1/secrets` | 保存或清除 `civitai_key` / `huggingface_token`（传 `null` 清除）；仅返回布尔状态。 |
| `GET /v1/drive/folders?parent=root&page=...` | 浏览 Google Drive 文件夹列表，返回 `{items: [{id, name, writable}], next_page}`。 |
| `GET /v1/mappings` / `PUT /v1/mappings` | 读取或保存网盘目录映射。所有实例停止后才可修改。 |
| `POST /v1/preflight` | 可选网盘目录自检，返回 `{id, ok, folders, errors, expires}`。 |
| `POST /v1/session/start` | 启动一台新实例（支持最多 `max_parallel_sessions` 台并发；`gpu: "CPU"` 启动无卡下载模式；遇 Colab 503 自动重试）。返回 `202` 与新实例快照。 |
| `PUT /v1/sessions/{session_id}/idle` | 调整指定运行中实例的空闲自动关机时长 `{"minutes": 30}`（5–120 分钟）。也兼容 `/v1/session/idle?session_id=...`。 |
| `POST /v1/sessions/{session_id}/stop` | 停止并释放指定实例。也兼容 `/v1/session/stop?session_id=...`。 |
| `DELETE /v1/sessions/{session_id}` | 从列表中移除已结束（`stopped` / `failed`）的实例卡片。 |
| `GET /v1/sessions/{session_id}/workbench` | 获取指定 GPU 实例的 `{url, username, password}`（CPU 无卡模式返回 `409 cpu_mode_no_canvas`）。 |
| `POST /v1/sessions/{session_id}/downloads` | 向指定运行中实例（GPU 或 CPU）提交云端直写网盘下载任务，返回 `202` 与任务 `id`。 |
| `POST /v1/feedback` / `GET /v1/archives/{id}` | 提交问题反馈并查询 Google Drive 归档状态（`queued_for_drive` / `saved_to_drive`）。 |

## 启动参数与多卡状态

```json
{
  "gpu": "L4",
  "high_memory": false,
  "idle_minutes": 30,
  "max_runtime_minutes": 240
}
```

- `gpu` 设为 `"CPU"` 时，`mode` 自动为 `"download_only"`，跳过 GPU 与 ComfyUI 启动，快速进入 `running` 状态专供模型下载，不要求 Colab 付费余额大于 0。
- `phase` 依次为 `idle` → `queued` → `allocating` → `booting` → `running` → `stopping` → `release_pending` → `stopped` / `failed`。
- 当 Colab 返回临时 HTTP 503/502/504 时，控制端自动进入 `detail: "retrying_allocation"` 与 `retry_attempt` 计数，最多自动重试 4 次。

## 下载

模型由云端实例直接拉取并写入 Google Drive，不经控制机中转。推荐使用 `source: "auto"` 一键模式，只需粘贴链接并选择目标分类即可：

```json
{
  "source": "auto",
  "target": "loras",
  "url": "https://civitai.com/models/123456"
}
```

| 支持输入 | 自动解析规则 |
| --- | --- |
| Civitai 模型页 `https://civitai.com/models/123456` | 自动拉取最新版本与默认主权重文件并核验官方 SHA-256。 |
| Civitai 版本页 / 下载链接 / 纯数字 ID | 自动定位对应 `modelVersionId`，自动选主文件。 |
| Hugging Face `/blob/` 或 `/resolve/` 链接 | 自动拆解 `repo_id`、`revision` 与文件路径，支持已保存的 HF Token。 |
| 任意公网 HTTPS 模型直链 | 校验公网 443 端口与权重后缀后流式写入网盘。 |

也兼容显式传入 `source: "civitai" | "huggingface" | "direct"` 及其细分字段。可选参数：`filename`、`file_format`、`file_id`、`sha256`。

## 客户端连接库与安全校验

- **Android**：`clients/android/src/main/java/xi/xicolab/XIcolabClient.java`（API 26+）。内嵌 WebView 在 `onReceivedHttpAuthRequest` 中仅当 `host` 与当前实例隧道主机完全匹配且 `realm == "XIcolab ComfyUI"` 时才放行凭证。
- **Windows**：`clients/windows/XIcolab.Client.csproj`（.NET 10）。内嵌 WebView2 在 `BasicAuthenticationRequested` 中执行相同的 `host` + `realm == "XIcolab ComfyUI"` 校验。
- **网页端**：通过 `frame-src https://*.trycloudflare.com` 在画布页支持内嵌全屏及新标签页直连，绝不将控制端配对令牌发送给 ComfyUI。
