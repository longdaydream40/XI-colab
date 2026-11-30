# XIcolab · 控制端部署与安全说明

XIcolab 控制端入口为 `python -m comfy_backend`，负责管理 Google 授权、网盘目录映射、多实例生命周期、503 自动重试开卡、实例保活与短期网盘访问令牌签发，同时同源托管网页端控制台。

- [前端与客户端接口文档](API.zh-CN.md)：接口列表、多卡控制、CPU 无卡下载模式、一键模型下载与安全约束。
- [声明式插件协议规范 (v1)](../protocol/README.md)：通过导入仓库地址一键下载部署 ComfyUI 工作流、模型、节点与配置。
- [标准 ComfyUI 目录映射模板](mappings.example.json)：替换为自己的 Google Drive 根目录 ID 即可导入。

## 一键自动部署（推荐）

在任意 Linux 发行版（Debian/Ubuntu/Fedora/CentOS/Arch/Alpine/WSL2，支持 `root`、有 `sudo` 与无 `sudo` 普通用户；Alpine 需预先安装 Bash 4+，如 `apk add --no-cache bash curl`）直接执行一行命令即可交互式完成依赖安装、监听模式与端口选择、OAuth 配置、可选 `--dev-mode` 与后台常驻托管（安装目录与配对令牌默认自动确定，也可在执行前通过 `XICOLAB_INSTALL_DIR` 与 `XICOLAB_PAIR_TOKEN` 环境变量指定）并打印访问地址与配对令牌：

```bash
curl -fsSL https://raw.githubusercontent.com/longdaydream40/XI-colab/main/scripts/install-server.sh | bash
```

部署后会自动生成管理命令 `xicolab-ctl {start|stop|restart|status|logs|urls|token|uninstall}`，并按权限自动选择系统级 `systemd`（以 `root` 运行时自动创建并隔离至专用非特权系统用户 `xicolab` 并启用 systemd 沙箱加固）、用户级 `systemd --user` 或 `setsid/nohup` 守护进程。

> 若你没有 Linux 服务器，也可以直接使用 Windows 桌面端（`XIcolab-Windows-x64.exe`）或 Android 客户端（`XIcolab-Android.apk`）内置的 **本机直连（免服务器）模式**，无需部署控制端即可开卡使用。

## 环境要求与手动启动

控制端运行在 **Linux / macOS / Windows WSL2**（依赖 POSIX 文件锁与权限校验），需要 Python 3.12–3.14 与 `uv`。Windows 桌面端、Android 端与网页端无需安装 Python 或 Colab CLI。

```bash
uv sync --locked
uv run python -m comfy_backend pair
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

> 如需允许 AI Agent 通过 `/v1/comfy/core/sync` 热同步 ComfyUI 核心源码，启动时追加 `--dev-mode` 或设置环境变量 `XICOLAB_DEV_MODE=1`（默认关闭，仅放行自定义节点热同步、热重启、日志读取、受控 `pip` 安装与 API 代理）。

- `pair` 仅需在首次部署时于私有终端执行，会在权限为 `0700` 的状态目录中写入权限为 `0600` 的配对令牌。默认状态目录为 `~/.local/state/xicolab-comfy/`，可通过 `--state` 自定义。
- 控制端默认监听 `127.0.0.1:8765`。通过 `--host` 绑定其他地址时：
  - **允许 HTTP 明文**：本机回环（`127.0.0.1`、`localhost`、`::1`）、Tailscale CGNAT 网段（`100.64.0.0/10`）、RFC1918 局域网私网段（`10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16`）。
  - **其他地址 / 公网访问**：必须同时配置 `--tls-cert` 与 `--tls-key`，或保持监听 `127.0.0.1:8765` 并前置 Caddy / Nginx / Tailscale Serve / Cloudflare Tunnel 提供 HTTPS。
- **Token Broker 两种模式**：
  - **默认私密模式**（不传 `--broker-public-url`）：通过 Google Colab 官方认证文件通道将 1 小时短期 Drive 访问令牌同步到实例内部 `127.0.0.1` 刷新端点，Google Refresh Token 永远留在控制机本地，且无需在控制机开放公网端口或安装 `cloudflared`。
  - **公网中转模式**（可选）：传入 `--broker-public-url https://your-domain.example.com/prefix`，反代仅转发 `POST /token` 到控制机本地 `127.0.0.1:8766`（端口可用 `--broker-port` 修改）。

## 典型部署方式速查

| 场景 | 推荐启动方式 |
| --- | --- |
| 本机 / WSL2 单机使用 | 默认 `--host 127.0.0.1 --port 8765`，桌面型 OAuth + `--google-callback http://127.0.0.1:8767/google/callback` |
| 同局域网多设备 | `--host 192.168.x.x --port 8765`（无桌面服务器首次授权时可 `ssh -L 8767:127.0.0.1:8767` 转发一次） |
| Tailscale 跨网直连 | `--host "$(tailscale ip -4 \| head -n 1)" --port 8765` |
| Tailscale Serve HTTPS | `tailscale serve --bg http://127.0.0.1:8765`，控制端监听 `127.0.0.1:8765` |
| 公网域名 HTTPS 反代 | 控制端监听 `127.0.0.1:8765`，前置 Caddy/Nginx，Web 型 OAuth 回调设为 `https://<你的域名>/google/callback` |

完整的 `systemd` 服务配置与 Google Cloud OAuth 申请步骤见根目录 [README.md](../../README.md)。

## 为什么登录分为两步

XIcolab 使用两份独立的 OAuth 2.0 授权，将「存储模型的网盘账号」与「付费 Colab 算力账号」彻底隔离，并保证云端永远拿不到长期 Refresh Token：

1. **Google Drive**：在自己的 Google Cloud 项目启用 Google Drive API，创建桌面型（或 Web 型）OAuth 2.0 客户端，将下载的 JSON 保存至 `~/.config/xicolab/drive-client.json`（权限 `0600`）。
2. **Google Colab**：通过官方 `google-colab-cli` 远程授权流程获取一次性授权码并提交给控制端，不收集 Google 密码。

两份授权可以使用同一个 Google 账号，也可以分开使用不同账号。

## 核心能力说明

- **多卡并行控制**：单台控制端支持同时管理最多 5 台云端实例（例如 1 台 L4 运行 ComfyUI + 1 台 CPU 无卡实例后台下载模型），互不干扰，客户端可随时切换。
- **CPU 无卡下载模式**：选择 `CPU` 规格即可跳过 GPU 检查与 ComfyUI 启动，仅连接网盘并启动高速下载服务，几乎不消耗算力余额，适合批量下载大模型。
- **开卡 503 自动重试与保活**：遇到 Google Colab 临时 503 / 502 / 504 或网络抖动时，控制端自动重试并在超时后主动核对账号，避免产生孤儿实例；运行期间保持官方 Proxy WebSocket 心跳。
- **一键智能模型下载**：支持直接粘贴 Civitai 模型页/版本页/下载链接/纯数字 ID、Hugging Face `/blob/` 或 `/resolve/` 链接、或公网 HTTPS 直链；云端直接拉取并写回 Google Drive，自动核验文件头、SHA-256 与网盘 MD5 读回，不经控制机中转。
- **插件协议一键部署**：支持解析公开仓库内的 `xicolab-plugin.json`，自动补建网盘目录、同步工作流与节点配置、跳过网盘已有模型并按需自动启停临时 CPU 实例补齐缺失权重；GPU 启动时在 `constraints.txt` 保护下安全部署自定义节点（严禁执行 `install.py` / 任意脚本），并自动检测多插件冲突。
- **全屏安全画布**：每个 GPU 实例拥有独立的随机账号密码与 HTTPS 临时隧道（HTTP Basic Auth 域：`XIcolab ComfyUI`），支持 Windows、Android 与网页端全屏创作。
- **ComfyUI 设置保存**：正常关机时，改动过的 `ComfyUI/user/default/comfy.settings.json` 会写入 `logs` 映射的网盘目录下的 `.xicolab/comfy.settings.json`，下次开机自动恢复。同一映射的实例共用设置，多个实例都改过时以最后成功保存的为准；若 Colab 强制回收实例，可能来不及写回。

## 开发与本地验证

```bash
uv sync --locked --dev
uv run --locked pytest -q tests
uv run --locked ruff check comfy_backend tests
node --check clients/web/app.js
bash clients/android/sdk/verify.sh /tmp/xicolab-android-sdk
dotnet build clients/windows/XIcolab.Client/XIcolab.Client.csproj
```
