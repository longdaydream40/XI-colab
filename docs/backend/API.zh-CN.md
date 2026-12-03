# XIcolab · 前端与客户端 API 文档 (v1)

默认控制端地址：`http://127.0.0.1:8765`。客户端与控制端同时支持 **HTTPS 公网域名**，以及 **本机回环（`127.0.0.1` / `localhost`）、Tailscale 网段（`100.64.0.0/10`）、RFC1918 局域网私网（`10/8`、`172.16/12`、`192.168/16`）** 的 HTTP 连接。完整部署方式见[控制端部署说明](README.md)。

## 认证与通用约定

- 所有 `/v1/*` 接口须携带 `Authorization: Bearer <配对令牌>`；有请求体时携带 `Content-Type: application/json`。
- 令牌不得拼入 URL 或日志；Windows 使用系统 DPAPI 加密，Android 使用 Android Keystore (AES-256-GCM) 加密，网页端默认保存在当前标签页 `sessionStorage`。
- 错误体格式为 `{"code":"...","message":"..."}`。`401` 按 `code` 区分本地配对失效（`unauthorized`）与 Google 授权失效；`409` 表示状态冲突；`422` 表示参数校验失败；`502/503` 表示上游服务不可用。

## 接口列表

| 接口 | 说明 |
| --- | --- |
| `GET /` & `/web/{styles.css,app.js}` & `/assets/xicolab.png` | 同源托管 XIcolab 网页端控制台与品牌图标（严格 CSP，无内联脚本，`frame-src https://*.trycloudflare.com`）。 |
| `GET /assets/techo/{asset}` | 同源托管秋池手帐（Autumn Pond Techo）主题的 12 枚水彩贴纸与手帐品牌 PNG 资源（仅允许固定文件名白名单）。 |
| `GET /v1/ping` | 返回 `ok`、`api_version`、`server_time`，用于测算客户端到控制端的往返延迟。 |
| `GET /v1/openapi.json` | 返回当前控制端 REST API 的 OpenAPI 3 Schema JSON（须携带 Bearer 配对令牌）。 |
| `GET /v1/capabilities` | 返回可选规格 `gpu_choices`（含 `CPU`、`T4`、`L4`、`G4`、`A100`、`H100`）、支持的 29 类 `model_categories`、`download_sources`、`download_filename_defaults`（支持自动推断默认下载文件名）、`optional_preflight`（支持可选目录预检）、`cpu_download_mode`、`smart_downloads`、`plugin_protocol`（当前为 `1`）、`hot_reload`、`dev_mode` 与 `max_parallel_sessions`（默认 `5`）。注：`local_direct_mode` 为 Windows / Android 原生本机直连引擎扩展能力字段（返回 `true`），Python 远程控制端不返回该字段（客户端默认按 `false` 处理）。 |
| `GET /v1/state` | 一次返回 `session`（主实例）、`sessions`（所有并发实例数组）、`google`、`usage`、`mappings`、`secrets_configured`、`archive_pending`、`plugins`、`plugin_conflicts`、`plugin_deploy`、`server_time`。 |
| `GET /v1/usage` | 返回 Google Colab 账号级 `balance`、`units_per_hour`、`active_assignments`、`stale`。 |
| `GET /v1/events?limit=70` | 返回事件时间线（上限 250），含启动、503 重试、下载与释放记录。 |
| `POST /v1/google/login` | 发起两步 OAuth 登录，返回 `{id, step: "drive", url, expires_in}`。存在运行中实例时禁止切换账号。 |
| `GET /v1/google/login/{id}` | 查询登录进度，`step` 为 `drive` / `colab` / `failed`。 |
| `POST /v1/google/login/{id}/drive-callback` | 提交 `{"callback_url":"http://127.0.0.1:8767/google/callback?state=...&code=..."}` 手动完成第 1 步 Drive 回调（远程控制端无 SSH 端口转发时直接粘贴浏览器地址栏链接即可），返回 `{step: "colab", url}`。 |
| `POST /v1/google/login/{id}/complete` | 提交 `{"code":"..."}` 完成 Colab 授权，返回 `{drive, colab}`。 |
| `GET /google/callback` | Google Drive OAuth 2.0 重定向回调入口（由浏览器直接跳转，不要求 Bearer 令牌；校验 `state` 与 `code` 查询参数并完成 Drive 授权后返回 `Cache-Control: no-store` 最小 HTML 提示页）。 |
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
| `GET /v1/plugins` | 返回已安装插件列表 `items`、启用插件间的冲突 `conflicts` 与最近/进行中的部署任务 `active_job`。 |
| `POST /v1/plugins/inspect` | 提交 `{"url": "..."}` 解析公开 GitHub / GitLab / Hugging Face 仓库或直链中的 `xicolab-plugin.json`，返回清单、未锁 SHA 安全告警、冲突预览、缺失网盘目录及各模型是否已存在于 Google Drive。 |
| `POST /v1/plugins/install` | 安装插件（缓存节点配置、可选自动补建缺失网盘目录、同步工作流与示例输入至 Drive，并写入 `plugins.json`），返回 `201`。 |
| `PUT /v1/plugins/{plugin_id}` | 切换插件启用状态 `{"enabled": true|false}`，返回更新后的插件摘要与冲突列表。 |
| `POST /v1/plugins/{plugin_id}/update` | 重新从原仓库拉取最新清单、节点配置与工作流并更新本地记录。 |
| `DELETE /v1/plugins/{plugin_id}?delete_workflows=false` | 卸载插件并清理本地缓存；默认保留 Google Drive 上的模型与工作流（传 `delete_workflows=true` 可将 `workflows/<plugin_id>` 移入回收站）。 |
| `POST /v1/plugins/{plugin_id}/deploy` | 发起一键部署任务（返回 `202` 与 `job`）：自动补建目录、同步工作流、跳过网盘已有模型；若有缺失模型且无合适运行实例，按配置自动启动临时 CPU 无卡下载实例串行下载并在完成后自动释放。 |
| `GET /v1/plugins/jobs/{job_id}` / `POST /v1/plugins/jobs/{job_id}/cancel` | 查询或取消正在进行的插件一键部署任务。 |
| `POST /v1/comfy/restart` | 不释放 GPU、不卸载网盘，仅优雅热重启运行中的 ComfyUI 进程并等待 `/queue` 就绪（可选 `{"timeout_seconds": 90}`）。也支持 `/v1/sessions/{session_id}/comfy/restart`。 |
| `GET /v1/comfy/logs?source=comfyui&tail=200` | 拉取实时日志（`source` 支持 `comfyui` / `plugin_deps` / `dependencies` / `startup`，`tail` 1–1000 行）。也支持 `/v1/sessions/{session_id}/comfy/logs`。 |
| `POST /v1/comfy/nodes/{node_name}/sync` | 热同步/删除 `ComfyUI/custom_nodes/{node_name}` 内的代码或配置（最多 50 文件 / 2 MB，严禁路径穿越与 `.git` 写入，支持 `restart: true`）。也支持 `/v1/sessions/{session_id}/comfy/nodes/{node_name}/sync`。 |
| `POST /v1/comfy/core/sync` | 热同步 ComfyUI 核心目录文件（最多 30 文件 / 2 MB）。仅当控制端启动时传入 `--dev-mode`（或本地直连启用开发者模式）才放行，否则返回 `403 dev_mode_disabled`。也支持 `/v1/sessions/{session_id}/comfy/core/sync`。 |
| `POST /v1/comfy/pip` | 在 `constraints.txt` 保护下运行时补装最多 20 个 Python 依赖（禁止覆盖 PyTorch/Triton 等核心 GPU 包，禁止危险 CLI 参数，支持 `restart: true`）。也支持 `/v1/sessions/{session_id}/comfy/pip`。 |
| `POST /v1/comfy/proxy` | 经控制端代持 Basic Auth 转发 ComfyUI 原生 HTTP API（`GET/POST/PUT/DELETE`，路径须以 `/` 开头，如 `/system_stats`、`/object_info`、`/prompt`）。也支持 `/v1/sessions/{session_id}/comfy/proxy`。 |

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
- 当 Colab 返回临时 HTTP 503/502/504 时，控制端自动进入 `detail: "retrying_allocation"` 与 `retry_attempt` 计数，最多自动重试 3 次（共 4 次尝试）。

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

## 插件协议与一键部署

完整清单格式与安全约束见 [插件协议规范 (`docs/protocol/README.md`)](../protocol/README.md)。典型调用顺序为：`POST /v1/plugins/inspect` → `POST /v1/plugins/install` → `POST /v1/plugins/{plugin_id}/deploy`，随后轮询 `/v1/state`（读取 `plugin_deploy`）或 `/v1/plugins/jobs/{job_id}` 获取每个模型的跳过/下载进度。启动 GPU 实例时若多个已启用插件存在同名自定义节点版本冲突或 `comfy_commit` 冲突，`/v1/session/start` 将返回 `409 plugin_conflict`。

## AI Agent 热重载接口（方案 B）

上述 `/v1/comfy/*` 接口同时由 Linux 后端与 Windows/Android 客户端内置的本机直连回环引擎实现，便于本地或远程 AI Agent（及用户放在 [`skills/`](../../skills/README.md) 的自定义 Skills）在保活 GPU 的前提下完成「拉日志 → 同步节点代码/依赖 → 热重启 → 代理调用 `/object_info` 或 `/prompt` 验证」的闭环。所有同步路径均经过严格防目录穿越与 `.git` 禁止校验，运行时 `pip` 安装强制绑定 `constraints.txt` 且核心源码同步默认关闭（`--dev-mode` 显式开启）。

## 客户端连接库与安全校验

- **Android**：`clients/android/sdk/src/main/java/xi/xicolab/XIcolabClient.java`（API 26+）。内嵌 WebView 在 `onReceivedHttpAuthRequest` 中仅当 `host` 与当前实例隧道主机完全匹配且 `realm == "XIcolab ComfyUI"` 时才放行凭证。
- **Windows**：`clients/windows/XIcolab.Client/XIcolab.Client.csproj`（.NET 10）。内嵌 WebView2 在 `BasicAuthenticationRequested` 中执行相同的 `host` + `realm == "XIcolab ComfyUI"` 校验。
- **网页端**：通过 `frame-src https://*.trycloudflare.com` 在画布页支持内嵌全屏及新标签页直连，绝不将控制端配对令牌发送给 ComfyUI。
