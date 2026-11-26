# XIcolab · 控制端部署与安全说明

XIcolab 控制端入口为 `python -m comfy_backend`，负责管理 Google 授权、网盘目录映射、多实例生命周期、自动重试开卡与短期网盘访问令牌签发，同时同源托管网页端控制台。

- [前端与客户端接口文档](API.zh-CN.md)：接口列表、多卡控制、CPU 无卡下载模式、一键模型下载与安全约束。
- [Krea 2 映射模板](krea2-mappings.example.json)：替换为自己的 Google Drive 根目录 ID 即可一键导入。

## 启动控制端服务

控制端运行在 Linux，推荐使用 `uv` 与 Python 3.12–3.14。Windows、Android 与网页端无需安装 Colab CLI。

```bash
uv sync --locked
uv run python -m comfy_backend pair
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

- `pair` 仅需在首次部署时在私有终端执行，会在权限为 `0700` 的状态目录中写入权限为 `0600` 的配对令牌。默认状态目录为 `~/.local/state/xicolab-comfy/`，可通过 `--state` 自定义。
- 控制接口与网页端默认监听 Tailscale 内网地址 `100.126.201.48:8765`，由 Tailscale 提供端到端加密传输；请仅向受信任的组网设备开放访问，不要直接暴露到公网。本地开发可加 `--host 127.0.0.1`。
- 如需自动将云端网盘短期令牌通道或固定域名接入 Colab，默认通过 Google Colab 官方认证通道将短期 Drive 访问令牌同步到实例内部 `127.0.0.1` 刷新端点，Google Refresh Token 永远留在控制机本地。
- 也可通过 `--broker-public-url https://your-domain/prefix` 配置自定义公网令牌中转入口（仅转发 `POST /token` 到本机 `127.0.0.1:8766`）。

## 为什么登录分为两步

XIcolab 使用两份独立的 OAuth 2.0 授权，将「存储模型的网盘账号」与「付费 Colab 算力账号」彻底隔离，并保证云端永远拿不到长期 Refresh Token：

1. **Google Drive**：在自己的 Google Cloud 项目启用 Google Drive API，创建桌面型（或 Web 型）OAuth 2.0 客户端，将下载的 JSON 保存至 `~/.config/xicolab/drive-client.json`。
2. **Google Colab**：通过官方 `google-colab-cli` 远程授权流程获取一次性授权码并提交给控制端，不收集 Google 密码。

两份授权可以使用同一个 Google 账号，也可以分开使用不同账号。

## 核心能力说明

- **多卡并行控制**：单台控制端支持同时管理最多 5 台云端实例（例如 1 台 L4 运行 ComfyUI + 1 台 CPU 无卡实例后台下载模型），互不干扰，客户端可随时点击切换。
- **CPU 无卡下载模式**：选择 `CPU` 规格即可跳过 GPU 检查与 ComfyUI 启动，仅挂载网盘并启动高速下载服务，几乎不消耗算力余额，适合批量下载大模型。
- **开卡 503 自动重试**：遇到 Google Colab 临时 503 / 502 / 504 或网络抖动时，控制端会自动进行安全重试并在超时后主动核对账号，避免产生孤儿实例。
- **一键智能模型下载**：支持直接粘贴 Civitai 模型页/版本页/下载链接/纯数字 ID、Hugging Face `/blob/` 或 `/resolve/` 链接、或公网 HTTPS 直链；云端直接拉取并写回 Google Drive，自动核验 SHA-256，不经控制机中转。
- **全屏安全画布**：每个 GPU 实例拥有独立的随机账号密码与 HTTPS 临时隧道（HTTP Basic Auth 域：`XIcolab ComfyUI`），支持 Windows、Android 与网页端全屏创作。
- **ComfyUI 设置保存**：正常关机时，改动过的 `ComfyUI/user/default/comfy.settings.json` 会写入 `logs` 映射的网盘目录下的 `.xicolab/comfy.settings.json`，下次开机自动恢复。同一映射的实例共用设置，多个实例都改过时，以最后成功保存的为准。请使用自己信任的私有网盘目录；若 Colab 强制回收实例，可能来不及写回。

## 开发与本地验证

```bash
uv sync --locked
uv run --locked pytest -q backend_tests
uv run --locked ruff check comfy_backend backend_tests
node --check clients/web/app.js
bash clients/android/verify.sh /tmp/xicolab-android-client
dotnet build clients/windows/XIcolab.Client.csproj
```
