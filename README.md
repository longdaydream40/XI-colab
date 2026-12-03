<div align="center">
  <img src="assets/brand/xicolab.png" width="128" height="128" alt="XIcolab" />
  <h1>XIcolab</h1>
  <p><strong>把 Google Colab 变成你的全平台云端 ComfyUI 工作站</strong><br/>Windows 桌面端 · Android 客户端 · 同源 Web 控制台 · 支持免服务器本机直连、一行命令 Linux 部署与 AI Agent 热重载调优</p>

  <p>
    <strong>简体中文</strong> · <a href="README_EN.md">English</a>
  </p>

  <p>
    <a href="https://github.com/longdaydream40/XI-colab/releases/latest">
      <img src="https://img.shields.io/github/v/release/longdaydream40/XI-colab?color=e3bc75&label=Release&style=for-the-badge" alt="Latest Release" />
    </a>
    <a href="https://github.com/longdaydream40/XI-colab/actions/workflows/release.yml">
      <img src="https://img.shields.io/github/actions/workflow/status/longdaydream40/XI-colab/release.yml?label=CI%20%26%20Build&style=for-the-badge" alt="Build Status" />
    </a>
    <img src="https://img.shields.io/badge/Platform-Windows%20%7C%20Android%20%7C%20Web-ea5b91?style=for-the-badge" alt="Platforms" />
    <a href="LICENSE">
      <img src="https://img.shields.io/badge/License-GPLv3-6bb4ff?style=for-the-badge" alt="License: GPL v3" />
    </a>
  </p>
</div>

---

## 目录

- [核心功能一览](#核心功能一览)
- [界面预览](#界面预览)
- [系统架构与安全设计](#系统架构与安全设计)
- [下载客户端](#下载客户端)
- [前置准备：配置 Google Drive OAuth 凭证](#前置准备配置-google-drive-oauth-凭证)
- [控制端部署方案（全场景）](#控制端部署方案全场景)
  - [方式零：一行命令自动部署 Linux 服务器（推荐）](#方式零一行命令自动部署-linux-服务器推荐)
  - [基础初始化](#基础初始化)
  - [方案一：本机或局域网直连](#方案一本机或局域网直连)
  - [方案二：Tailscale 私有组网（推荐）](#方案二tailscale-私有组网推荐)
  - [方案三：公网域名 + 反向代理 HTTPS](#方案三公网域名--反向代理-https)
  - [方案四：Linux systemd 后台常驻](#方案四linux-systemd-后台常驻)
  - [进阶：Token Broker 两种工作模式](#进阶token-broker-两种工作模式)
- [首次使用指南](#首次使用指南)
- [插件协议与一键仓库部署（`xicolab-plugin.json`）](#插件协议与一键仓库部署xicolab-pluginjson)
- [AI Agent / 代码热重载调优 ComfyUI（方案 B）](#ai-agent--代码热重载调优-comfyui方案-b)
- [自定义 ComfyUI 镜像包（可选）](#自定义-comfyui-镜像包可选)
- [项目结构](#项目结构)
- [从源码构建与开发测试](#从源码构建与开发测试)
- [更多文档](#更多文档)
- [开源协议与声明](#开源协议与声明)

---

## 核心功能一览

### 实例调度与算力管理
- **多卡并行控制台**：单台控制端支持同时运行最多 **5 台** Google Colab 实例，顶部一键切换不同实例的状态、画布与下载任务（例如一边用 **L4** 画图，一边开 **CPU** 实例后台拉模型）。
- **全规格 GPU & CPU 无卡下载模式**：支持 `CPU`、`T4`、`L4`、`G4`（RTX PRO 6000）、`A100`、`H100` 以及按需开启 **大内存模式（High RAM）**。选择 **CPU 无卡下载模式** 会跳过 GPU 检测与 ComfyUI 启动，仅连接 Google Drive 并运行高速下载服务，几乎不消耗付费计算单元。
- **开卡 503 自动重试 & 孤儿实例核对**：遇到 Google Colab 临时 HTTP `502/503/504` 或网络超时，控制端会自动退避重试，并主动核对账号已分配的实例列表，防止漏释放导致扣费。
- **官方代理心跳保活**：实例运行期间自动维护 Colab Runtime Proxy WebSocket 心跳与 tunnel keep-alive，降低长时间挂机断连风险；停止实例时立即断开保活并确认释放。
- **实时余额与空闲自动关机**：展示 Colab 计算单元余额、每小时消耗速率与活跃实例数；支持在实例运行中动态调整 **空闲自动关机时长（5–120 分钟）** 与 **最长运行时限（20–720 分钟）**。关机前会自动停止 ComfyUI 并等待 rclone VFS 写入队列全部冲刷回 Google Drive 后再释放算力机。

### 模型下载与网盘存储
- **一键粘贴智能下载**：直接粘贴 **Civitai**（模型页链接、版本页链接、下载链接或纯数字 ID）、**Hugging Face**（`/blob/` 或 `/resolve/` 文件链接）或任意 **公网 HTTPS 模型直链**，自动识别来源并筛选主权重文件，由 Colab 云端高速流式直写进 Google Drive，不经控制机中转。
- **端到端完整性校验与防覆盖**：支持 `.safetensors`、`.gguf`、`.pt`、`.pth`、`.ckpt`、`.bin`、`.onnx`、`.sft`，下载前校验魔数文件头（如 GGUF / SafeTensors）并阻断 HTML 或 Git LFS 指针文件；传输完成核验长度、SHA-256 及 Google Drive MD5 读回，通过原子重命名发布，绝不静默覆盖同名文件。
- **站点密钥集中托管**：支持在控制端安全保存与清除 **Civitai API Key** 与 **Hugging Face Token**，客户端仅见布尔配置状态，密钥绝不回传前端。
- **网盘目录浏览与快捷模板**：内置 Google Drive 文件夹浏览器，支持一键套用 **标准 ComfyUI 目录模板**，或按分类单独映射 25+ 种 ComfyUI 模型目录、`workflows`、`input`、`output`、`logs` 与可选 `bundle`。
- **插件协议一键仓库部署**：在三端 **插件中心** 粘贴含 [`xicolab-plugin.json`](docs/protocol/README.md) 的 GitHub / GitLab / Hugging Face 仓库地址或直链，即可预览工作流、模型、自定义节点、节点配置与安全提示；一键导入时自动补建缺失网盘目录、同步工作流与示例输入，对比网盘已有模型跳过重复下载，无实例时自动拉起临时 **CPU 无卡下载实例** 串行下载缺失模型并在完成后自动释放；GPU 开机自动安全部署已启用插件的节点、配置与默认设置，并支持多插件共存、独立启停与冲突检测。
- **本地 SSD 模型预热**：启动 GPU 实例时，将必选模型与小体积 LoRA（空闲空间充足时自动分配缓存预算）多线程预拉至 Colab 本地高速磁盘，其余模型通过符号链接无缝回退到 Drive 挂载目录。
- **ComfyUI 设置跨实例自动同步**：正常关机时自动将修改过的 `ComfyUI/user/default/comfy.settings.json` 保存到 `logs` 映射目录下的 `.xicolab/comfy.settings.json`，下次开机自动恢复。

### 三端体验与运维能力
- **无服务器「本机直连」双模式（Windows EXE & Android APK）**：没有 Linux 服务器也能开箱即用！Windows 桌面端与 Android 客户端均内置原生控制引擎，可在设置页一键切换 **本机直连（免服务器）** 或 **远程控制端** 模式：本机直接完成 Google Drive / Colab 两步授权、开卡、模型下载、插件部署与 ComfyUI 全屏画布，无需在电脑或手机上安装 Python（Android 端自动启用前台保活服务维持心跳与每小时网盘令牌续签；Windows 端回环服务同时可直接供本机 AI Agent / Skills 调用）。
- **代码化 / AI Agent 热重载调优 ComfyUI**：支持通过 `/v1/comfy/*` 接口对运行中的云端 ComfyUI 进行不释放 GPU 的秒级热重启、拉取实时日志、热同步自定义节点代码与配置、`constraints.txt` 保护下的运行时 `pip` 安装，以及 ComfyUI HTTP API 代理；开启 `--dev-mode` 后还可按需热同步核心源码，并在源码根预留 [`skills/`](skills/README.md) 目录供用户自由扩展 Agent Skills。
- **三端统一手帐视觉 & 真全屏画布**：Web 网页端、Windows 桌面端与 Android 客户端全面同步新增默认 **秋池手帐（Autumn Pond Techo）** 设计——以温暖和纸点阵底面、悬浮毛玻璃侧栏/底栏、和纸胶带、邮票与 11 枚日系水彩模切小贴纸（小猫、锦鲤池塘、红叶银杏、石灯笼、抹茶茶碗、折纸船、风铃等）及轻柔飘叶动效构建治愈感，同时完整保留 **深色 · 石墨** 与 **浅色 · 纸白** 两套极简主题一键切回；三端均支持原生真全屏 ComfyUI 画布（Windows 无边框全屏 `F11` / `Esc` + WebView2、Android 沉浸式隐藏系统栏全屏、Web Fullscreen API）。
- **三主题 & 中英文即时切换**：内置 **秋池手帐 / 深色 / 浅色** 三套外观主题与 **简体中文 / English** 双语界面，设置页与侧栏即时切换无需重启；Web 端支持 `⌘K / Ctrl+K` 命令面板。
- **事件日志与反馈归档**：实时展示实例状态流转、503 重试、下载进度与释放确认记录；支持点击查看原始 JSON 日志、本机一键清理视图，以及提交问题反馈（控制端自动脱敏所有令牌与密钥后异步归档至 Google Drive `logs` 目录）。

---

## 界面预览

<table>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/web-techo-dashboard.png" alt="秋池手帐多卡控制台" />
      <p align="center"><sub>秋池手帐（默认主题）· 悬浮毛玻璃侧栏 + 模切水彩贴纸拼贴</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/web-techo-en.png" alt="秋池手帐英文界面" />
      <p align="center"><sub>秋池手帐 · 完整英文界面与即时中英文切换</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/web-dark-dashboard.png" alt="深色多卡控制台" />
      <p align="center"><sub>深色 · 石墨主题 · 多卡并行切换（L4 运行中 + CPU 下载中）</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/web-light-downloads.png" alt="浅色一键模型下载" />
      <p align="center"><sub>浅色 · 纸白主题 · 一键粘贴智能识别 &amp; 实时下载进度</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/screenshots/web-techo-mobile.png" width="260" alt="秋池手帐移动端视图" />
      <p align="center"><sub>秋池手帐 · 移动端悬浮毛玻璃底栏自适应视图</sub></p>
    </td>
    <td width="50%" align="center">
      <img src="docs/screenshots/web-mobile-dark.png" width="260" alt="移动端响应式界面" />
      <p align="center"><sub>深色 · 石墨主题 · 移动端响应式与全功能面板</sub></p>
    </td>
  </tr>
</table>

---

## 系统架构与安全设计

```mermaid
flowchart LR
    Client["客户端<br/>Windows / Android / Web"]
    Controller["控制端 (comfy_backend)<br/>Linux / macOS / WSL2"]
    Colab["Google Colab 云端实例<br/>GPU (ComfyUI) 或 CPU (下载)"]
    Drive["Google Drive<br/>模型 / 工作流 / 输入输出 / 日志"]
    ModelHub["Civitai / Hugging Face<br/>或 HTTPS 模型源"]

    Client -- "控制 API (Bearer 配对令牌)" --> Controller
    Client -- "ComfyUI 画布 (HTTPS + 随机 Basic Auth)" --> Colab
    Controller -- "OAuth 保管 & 分配/释放/保活/下发 1h 短期票据" --> Colab
    Controller -- "目录浏览 / 预检 / 日志归档" --> Drive
    Colab -- "rclone 挂载 & 写入 (仅持有 1h 短期票据)" --> Drive
    ModelHub -- "云端高速直连流式下载 (不经控制机)" --> Colab
```

### 核心安全边界
| 保护面 | 实现机制 |
| --- | --- |
| **零长期云端凭证** | Google Drive 与 Google Colab 的长期 `refresh_token` 永远保存在控制机 `0700`/`0600` 权限状态目录中；Colab 云端实例仅获发 1 小时有效期的短期 Drive `access_token`，关机立即失效并销毁。 |
| **账号权限隔离** | Google Drive 存储账号与 Google Colab 算力账号分两步独立授权，可使用同一账号，也可分别绑定不同 Google 账号。 |
| **网络访问边界** | 控制端默认仅监听 `127.0.0.1:8765`。HTTP 明文仅允许绑定/连接本机回环（`127.0.0.1` / `localhost`）、Tailscale 网段（`100.64.0.0/10`）与 RFC1918 局域网私网（`10/8`、`172.16/12`、`192.168/16`）；公网访问强制要求 HTTPS/TLS。 |
| **画布独立隔离认证** | 每台 GPU 实例在本地启动 `nginx` 反向代理与随机 36 字符强密码（HTTP Basic Auth 域：`XIcolab ComfyUI`），经 Cloudflare 临时 HTTPS 隧道暴露；桌面与移动端 WebView 严格校验证书、主机名与认证域后才填入凭据，且绝不向 ComfyUI 泄露控制端配对令牌。 |
| **客户端凭据加密** | Windows 使用系统 DPAPI（`CurrentUser`）加密配对令牌；Android 使用 Android Keystore（AES-256-GCM）硬件级加密；Web 控制台采用严格 CSP（禁止内联脚本、`frame-ancestors 'none'`）且令牌默认仅存于当前标签页 `sessionStorage`。 |

---

## 下载客户端

每次发布新版本，GitHub Actions 会自动运行测试并构建安装包，发布在 [Releases 页面](https://github.com/longdaydream40/XI-colab/releases/latest)：

| 客户端 | 安装包 / 访问方式 | 环境说明 |
| --- | --- | --- |
| **Windows 10 / 11 x64** | `XIcolab-Windows-x64.exe` | 单文件自包含免安装（内置 .NET 10 运行时与**无服务器本机直连引擎**，无需 Python）；内嵌画布依赖系统自带 Microsoft Edge WebView2 |
| **Android 8.0+ (API 26+)** | `XIcolab-Android.apk` | 已签名 Release APK，Jetpack Compose 原生界面 + 沉浸式全屏画布；内置**本机直连模式（带前台保活服务）**与远程控制端双模式切换 |
| **Web 网页控制台** | 访问 `http://<控制端地址>:8765/` 或 `https://<你的域名>/` | 随控制端同源托管，零安装，支持桌面端、平板与手机浏览器 |

---

## 前置准备：配置 Google Drive OAuth 凭证

XIcolab 需要你使用**自己 Google Cloud 项目**的 OAuth 2.0 客户端来访问 Google Drive（Colab 算力授权复用官方 `google-colab-cli` 远程流程，无需额外建应用）：

1. 登录 [Google Cloud Console](https://console.cloud.google.com/)，新建或选择一个项目。
2. 进入 **API 和服务 → 库**，搜索并启用 **Google Drive API**。
3. 进入 **API 和服务 → OAuth 同意屏幕**（或 **Google Auth Platform → 受众群**）：
   - 用户类型选择 **外部（External）**，填写应用名称与联系邮箱。
   - 在 **测试用户（Test users）** 中添加你准备用来存模型的 Google 账号邮箱。
   - > **提示**：Google Cloud 处于「测试中（Testing）」状态的 OAuth 应用，其刷新令牌（Refresh Token）会在 **7 天后自动过期**，过期后需在设置页重新授权；若希望长期免反复授权，可在受众群页面点击 **发布应用（Publish App）** 切换至生产状态（个人自用无需提交审核，登录时点一次「高级 → 继续前往」即可）。
4. 进入 **凭据 → 创建凭据 → OAuth 客户端 ID**：
   - **本机 / 局域网 / Tailscale 场景（推荐）**：应用类型选择 **桌面应用（Desktop app）**，创建后下载 JSON 文件。
   - **公网 HTTPS 域名场景**：应用类型选择 **Web 应用（Web application）**，在「已获授权的重定向 URI」中添加 `https://<你的域名>/google/callback`，创建后下载 JSON 文件。
5. 将下载的 JSON 文件保存到控制机私有目录并限制权限：

```bash
mkdir -p "$HOME/.config/xicolab"
chmod 700 "$HOME/.config/xicolab"
mv /path/to/client_secret_xxx.json "$HOME/.config/xicolab/drive-client.json"
chmod 600 "$HOME/.config/xicolab/drive-client.json"
```

---

## 控制端部署方案（全场景）

> **不想搭服务器？** 直接下载 `XIcolab-Windows-x64.exe` 或 `XIcolab-Android.apk`，在 **设置 → 运行模式** 中切换为 **本机直连（免服务器）** 并导入你的 `drive-client.json` 即可直接开卡使用，完全跳过本节！
>
> **Linux 控制端环境要求**：控制端运行于 **Linux / macOS / Windows WSL2**（需要 Python 3.12–3.14 与 [`uv`](https://docs.astral.sh/uv/)）。使用下方一行命令脚本会自动安装所需运行时并配置后台常驻。

### 方式零：一行命令自动部署 Linux 服务器（推荐）

适配 Debian / Ubuntu / Fedora / CentOS / Rocky / Arch / Alpine（Alpine 需预先安装 Bash 4+，如 `apk add --no-cache bash curl`）/ WSL2 等常见发行版，并自动兼容 `root`、有 `sudo` 权限用户与无 `sudo` 普通用户：

```bash
curl -fsSL https://raw.githubusercontent.com/longdaydream40/XI-colab/main/scripts/install-server.sh | bash
```

脚本会交互式引导你选择监听模式（本机回环 / Tailscale / 局域网 / 反代回环）、端口、Google Drive OAuth JSON 路径与是否开启 `--dev-mode`（安装目录与配对令牌默认自动确定，也可在执行前通过 `XICOLAB_INSTALL_DIR` 与 `XICOLAB_PAIR_TOKEN` 环境变量自定义），并按权限自动选择最稳妥的后台常驻方案（系统级 `systemd`——以 `root` 运行时自动创建并隔离至专用非特权系统用户 `xicolab`——→ 用户级 `systemd --user` → `setsid/nohup` 守护进程 + PID），安装完成后生成运维命令 `xicolab-ctl {start|stop|restart|status|logs|urls|token|uninstall}` 并直接打印所有可访问地址与配对令牌。

### 基础初始化

```bash
git clone https://github.com/longdaydream40/XI-colab.git
cd XI-colab
uv sync --locked

# 首次部署：在私有终端生成（或自定义输入）32–128 位配对令牌
# 请妥善保存输出的令牌，客户端首次连接时需要填入
uv run python -m comfy_backend pair
```

配对令牌与后续运行状态默认保存在 `~/.local/state/xicolab-comfy/`（权限自动设为 `0700`，可通过 `--state` 指定其他目录）。

---

### 方案一：本机或局域网直连

适合控制端与画图设备在同一台机器（如本机 WSL2 / macOS / Linux 桌面）或同一家庭/办公室局域网内。

- **仅本机访问（默认）**：

```bash
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

- **同局域网多设备访问（Windows / Android / 平板连接同一控制机）**：

```bash
# 将 192.168.1.100 替换为你控制机的实际局域网 IP（支持 10/8、172.16/12、192.168/16）
uv run python -m comfy_backend serve \
  --host 192.168.1.100 \
  --port 8765 \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

> **提示**：使用桌面型 OAuth 凭证时，回调地址固定监听本机 `http://127.0.0.1:8767/google/callback`。如果控制机是无桌面的局域网服务器，首次做 Google Drive 授权时可在本地电脑通过 SSH 端口转发 `ssh -L 8767:127.0.0.1:8767 user@192.168.1.100` 完成一次授权，之后所有设备共享授权状态，无需再次转发。

---

### 方案二：Tailscale 私有组网（推荐）

适合跨网络（出门用手机、公司电脑连家里主机或轻量 VPS）安全使用，无需暴露公网端口，全程由 WireGuard 端到端加密。

#### 方式 A：直接监听本机 Tailscale IP

```bash
# 查看本机 Tailscale IP（位于 100.64.0.0/10 网段）
TS_IP=$(tailscale ip -4 | head -n 1)

uv run python -m comfy_backend serve \
  --host "$TS_IP" \
  --port 8765 \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

启动后，同一 Tailscale 网络下的任意设备均可在浏览器打开 `http://<你的Tailscale-IP>:8765/`，或在 Windows / Android 客户端填入该地址。

#### 方式 B：配合 Tailscale Serve 自动启用 HTTPS（支持远程直接 OAuth 回调）

若你的 Tailnet 已启用 MagicDNS 与 HTTPS Certificates：

```bash
# 1. 将本地 8765 端口通过 Tailscale HTTPS 暴露给你的私有 Tailnet
tailscale serve --bg http://127.0.0.1:8765

# 2. 控制端仅监听本机回环；若在 Google Cloud 配置了 Web 型 OAuth，可将回调指向你的 *.ts.net 域名
uv run python -m comfy_backend serve \
  --host 127.0.0.1 \
  --port 8765 \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback https://<你的设备名>.<你的tailnet>.ts.net/google/callback
```

---

### 方案三：公网域名 + 反向代理 HTTPS

适合部署在云服务器 / VPS 上，希望通过自有域名从任意网络直接访问（无需安装 Tailscale），并在任意设备上直接完成 Google OAuth 授权。

1. 在 Google Cloud 创建 **Web 应用** 类型 OAuth 凭证，设置重定向 URI 为 `https://xicolab.example.com/google/callback`。
2. 控制端监听本地回环 `127.0.0.1:8765`：

```bash
uv run python -m comfy_backend serve \
  --host 127.0.0.1 \
  --port 8765 \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback https://xicolab.example.com/google/callback
```

3. 使用 **Caddy**（自动签发 Let's Encrypt 证书）或 **Nginx** 反向代理：

```caddyfile
# Caddyfile 示例
xicolab.example.com {
    reverse_proxy 127.0.0.1:8765
}
```

```nginx
# Nginx 示例（需自行配置 SSL 证书）
server {
    listen 443 ssl http2;
    server_name xicolab.example.com;

    ssl_certificate     /etc/letsencrypt/live/xicolab.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/xicolab.example.com/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8765;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto https;
        proxy_read_timeout 120s;
    }
}
```

> 也支持直接通过 `--tls-cert` 与 `--tls-key` 让控制端自带 TLS 证书监听指定地址，或使用 **Cloudflare Tunnel** 将公网域名安全转发至 `http://127.0.0.1:8765`（注意仅向自己可信渠道分发配对令牌）。

---

### 方案四：Linux `systemd` 后台常驻

以普通用户运行（推荐配合方案一/二/三，将路径与 `--host` 替换为你的实际值）：

```ini
# /etc/systemd/system/xicolab.service
[Unit]
Description=XIcolab ComfyUI Control Server
After=network-online.target tailscaled.service
Wants=network-online.target

[Service]
Type=simple
User=youruser
WorkingDirectory=/home/youruser/XI-colab
Environment=XICOLAB_DRIVE_OAUTH_CONFIG=/home/youruser/.config/xicolab/drive-client.json
Environment=XICOLAB_GOOGLE_CALLBACK=http://127.0.0.1:8767/google/callback
ExecStart=/home/youruser/.local/bin/uv run python -m comfy_backend serve --host 127.0.0.1 --port 8765
Restart=on-failure
RestartSec=5
UMask=0077

[Install]
WantedBy=multi-user.target
```

启用并管理服务：

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now xicolab.service
sudo systemctl status xicolab.service
journalctl -u xicolab.service -f
```

---

### 进阶：Token Broker 两种工作模式

控制端负责给运行中的 Colab 实例续签 1 小时短期 Google Drive 令牌，支持两种模式：

1. **默认私密模式（推荐，零额外配置）**：不传 `--broker-public-url` 时，控制端通过 Google Colab 官方已认证的运行期文件通道定期向实例刷新短期令牌，实例内部仅在 `127.0.0.1` 启动本地中继给 `rclone` 使用。控制机无需暴露任何公网端口，也无需安装 `cloudflared`。
2. **自定义公网中转模式（可选）**：通过 `--broker-public-url https://your-domain.example.com/xi-broker` 指定一个公网 HTTPS 入口，让反向代理**仅转发 `POST /token`** 到控制机本地 `127.0.0.1:8766`（可通过 `--broker-port` 修改端口）。

### 环境变量一览

| 命令行参数 | 对应环境变量 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `--host` | — | `127.0.0.1` | 监听地址（HTTP 仅允许回环 / Tailscale / RFC1918 私网） |
| `--port` | — | `8765` | 控制 API 与同源网页端端口 |
| `--state` | `XDG_STATE_HOME` | `~/.local/state/xicolab-comfy` | 状态目录（自动 `0700`） |
| `--drive-oauth-config` | `XICOLAB_DRIVE_OAUTH_CONFIG` | — | Google Drive OAuth 客户端 JSON 路径 |
| `--google-callback` | `XICOLAB_GOOGLE_CALLBACK` | — | Google Drive OAuth 回调地址（以 `/google/callback` 结尾） |
| `--broker-port` | — | `8766` | 本地独立 Token Broker 端口 |
| `--broker-public-url` | `XICOLAB_BROKER_URL` | 空（启用默认私密模式） | 可选的公网 HTTPS Broker 前缀 |
| `--cloudflared` | `XICOLAB_CLOUDFLARED` | `PATH` 中查找 | 自定义 `cloudflared` 可执行文件路径 |
| `--dev-mode` | `XICOLAB_DEV_MODE` | 关闭 (`0`) | 可选开启 ComfyUI 核心源码热同步（`/v1/comfy/core/sync`） |
| `--tls-cert` / `--tls-key` | `XICOLAB_TLS_CERT` / `XICOLAB_TLS_KEY` | — | 直接启用 HTTPS 时的证书与私钥路径 |

---

## 首次使用指南

1. **连接控制端**
   打开 Windows 客户端、Android 客户端或控制端网页（如 `http://<控制端地址>:8765/`），进入 **设置与授权**，填入服务地址与 `pair` 生成的配对令牌，点击 **保存并连接**。
2. **两步完成 Google 授权**
   点击 **开始 / 重新授权**：
   - 第 1 步：在浏览器中授权 **Google Drive**（用于存放模型、工作流与输出）。
   - 第 2 步：打开 **Google Colab** 授权页，复制页面显示的一次性授权码并粘贴提交。授权一次后，所有已配对客户端共用该状态。
3. **准备并映射网盘目录**
   在你的 Google Drive 中建一个根目录（例如 `XIcolab`），按需在其中创建如下子目录：
   ```text
   XIcolab/
   ├── logs/                  # 必填（可写）：日志归档与 ComfyUI 设置同步
   ├── workflows/             # 建议（可写）：ComfyUI 工作流持久化
   ├── input/                 # 建议（可写）：输入图片与素材
   ├── output/                # 建议（可写）：生成成品自动落盘
   └── models/
       ├── checkpoints/
       ├── diffusion_models/
       ├── text_encoders/
       ├── vae/
       ├── loras/
       ├── controlnet/
       └── upscale_models/
   ```
   进入客户端 **网盘目录** 页面，在右侧 Google Drive 浏览器中选中该根目录，点击 **套用模板** 即可自动填入全部标准映射（不依赖任何私有镜像包），也可以逐项手动增删分类；点击 **保存目录配置**，按需点 **检查目录** 验证读写权限。
4. **启动实例并创作**
   - **GPU 创作**：进入 **实例与启动**，选择 `T4` / `L4` / `G4` / `A100` / `H100`，设置空闲关机时长，点击 **立即启动**。就绪后点击 **打开 ComfyUI 画布**，体验全屏创作。
   - **CPU 低成本下模型**：点击 **+ 新建实例**，选择 **CPU（无卡下载模式）** 启动；切换到 **模型下载** 页面，粘贴 Civitai / Hugging Face / HTTPS 链接并选择目标分类即可直接高速写入 Google Drive（如需下载需登录的 Civitai / HF 模型，可先在设置页保存 API Key / Token）。

---

## 插件协议与一键仓库部署（`xicolab-plugin.json`）

任何工作流作者都可以在公开的 **GitHub / GitLab / Hugging Face** 仓库根目录（或子目录）放置声明式清单 `xicolab-plugin.json`（`schema_version: 1`），把 ComfyUI 工作流、模型来源、自定义节点（推荐锁定 40 位 `commit` SHA）、节点文本配置（`.json`/`.yaml`/`.toml`/`.ini`）以及推荐 GPU/默认设置打包成一个可复用的“插件包”：

- **导入预览与安全防护**：粘贴仓库地址即可预览全部资源；未锁定 `commit` SHA 的节点会高亮安全警告；禁止执行任意 `install.py` 或 shell 脚本，所有 Python 依赖均通过 `uv pip install --constraint constraints.txt` 受控安装，不覆盖 Colab 核心 PyTorch/Triton 环境。
- **低成本一键部署**：导入时若存在共同网盘根目录可自动补建缺失分类目录；工作流自动同步至 `workflows/<plugin_id>/`；模型下载自动对比 Google Drive 已有文件跳过重复下载，若当前无合适运行实例则自动拉起临时 **CPU 无卡下载实例** 串行拉取缺失模型并在完成后自动释放。
- **多插件共存与冲突检测**：支持同时安装多个插件、独立启用/停用、拉取上游更新与安全卸载（默认保留网盘大模型）；GPU 启动前自动检测不同插件间的同名节点版本冲突或 `comfy_commit` 冲突。

完整协议规范、JSON Schema、独立校验工具与可直接复用的仓库模板见：
- [独立插件协议公开仓库 (`longdaydream40/XI-colab-plugin-protocol`)](https://github.com/longdaydream40/XI-colab-plugin-protocol)
- [插件协议规范 (`docs/protocol/README.md`)](docs/protocol/README.md)
- [JSON Schema (`docs/protocol/xicolab-plugin.schema.json`)](docs/protocol/xicolab-plugin.schema.json)
- [示例插件仓库模板 (`docs/protocol/examples/sample-plugin/xicolab-plugin.json`)](docs/protocol/examples/sample-plugin/xicolab-plugin.json)

---

## AI Agent / 代码热重载调优 ComfyUI（方案 B）

当你需要通过脚本或 AI Agent 对运行中的云端 ComfyUI 修改自定义节点代码、调整配置、补装依赖或排查报错，无需重新开卡或释放 GPU，可直接调用控制端（或 Windows 本机直连回环服务 `http://127.0.0.1:8765`）提供的受控热重载接口：

| 接口 | 用途 |
| --- | --- |
| `POST /v1/comfy/nodes/{node_name}/sync` | 同步/删除 `ComfyUI/custom_nodes/{node_name}` 内的代码或配置文件（自动防路径穿越与 `.git` 篡改），支持 `restart: true` 同步后自动热重启。 |
| `POST /v1/comfy/restart` | 不释放 Colab GPU、不卸载网盘，仅优雅重启 ComfyUI 进程并等待 `/queue` 就绪（约 5–15 秒）。 |
| `GET /v1/comfy/logs?source=comfyui&tail=200` | 拉取实时 `comfyui` / `plugin_deps` / `dependencies` / `startup` 日志，便于 Agent 定位报错堆栈。 |
| `POST /v1/comfy/pip` | 在 `constraints.txt` 保护下运行时补装 Python 依赖（禁止覆盖 PyTorch/Triton 等核心包，禁止危险 CLI 参数）。 |
| `POST /v1/comfy/proxy` | 经控制端代持 Basic Auth 转发 ComfyUI 原生 HTTP API（如 `/object_info`、`/prompt`、`/history`、`/system_stats`）。 |
| `POST /v1/comfy/core/sync` | 仅在开启 `--dev-mode`（或客户端本地直连开启开发者模式）时允许热同步 ComfyUI 核心目录文件，默认 `403` 关闭。 |

源码根目录预留了 [`skills/`](skills/README.md) 目录，方便后续放入或自行编写调用上述接口的 AI Agent Skills。

---

## 自定义 ComfyUI 镜像包（可选）

默认不配置 `bundle` 映射时，云端实例会自动从官方仓库拉取固定版本的 ComfyUI 并通过 `uv` 安装依赖，开箱即用。

如果你安装了大量自定义节点（Custom Nodes），希望加快每次开机速度并锁定版本，可以使用可选的 `bundle` 机制：

1. 在本地或 Colab 中打包干净的 ComfyUI 目录（根目录必须为 `ComfyUI/`）与依赖文件：
   - `ComfyUI-Colab.tar.gz`
   - `colab-requirements.txt`
2. 分别计算两个文件的 64 位小写 SHA-256 校验值：
   ```bash
   sha256sum ComfyUI-Colab.tar.gz colab-requirements.txt
   ```
3. 将两个文件上传到 Google Drive 某目录，在 **网盘目录** 中添加 `bundle` 分类映射到该目录，并在下方「镜像包与必选校验」填入 `bundle_sha256`、`requirements_sha256`，以及可选的 **必检节点（`required_nodes`）** 和 **启动预热模型（`required_models`）**。

---

## 项目结构

```text
XI-colab/
├── comfy_backend/          # Python 控制端服务与 Colab Worker 运行时（FastAPI / Drive / Colab / 插件引擎）
├── clients/
│   ├── web/                # 同源托管的零构建 Web 控制台（HTML / CSS / JS）
│   ├── windows/            # Windows 桌面端（.NET 10 WPF + Client SDK + 单元测试 + Smoke）
│   └── android/            # Android 客户端（Jetpack Compose App + Java Client SDK）
├── docs/
│   ├── backend/            # 控制端部署说明、REST API v1 文档与标准目录映射示例
│   ├── protocol/           # 声明式插件协议规范、JSON Schema 与示例插件模板
│   └── screenshots/        # 界面预览截图
├── scripts/                # 一键 Linux 服务器部署脚本 (install-server.sh)、构建与联调脚本
├── skills/                 # 预留的 AI Agent Skills 目录（对接 /v1/comfy/* 热重载接口）
├── tests/                  # 控制端、Worker、热重载、Web UI 与插件协议 pytest 套件
└── assets/brand/           # XIcolab 品牌图标与资源
```

---

## 从源码构建与开发测试

### 后端与网页端验证
```bash
uv sync --locked --dev
uv run --locked pytest -q tests
uv run --locked ruff check comfy_backend tests
node --check clients/web/app.js
```

### Windows 客户端构建（.NET 10 SDK）
```powershell
# 运行单元测试
dotnet run --project clients/windows/XIcolab.Desktop.Tests/XIcolab.Desktop.Tests.csproj

# 本地运行
dotnet run --project clients/windows/XIcolab.Desktop/XIcolab.Desktop.csproj

# 发布单文件免安装版
dotnet publish clients/windows/XIcolab.Desktop/XIcolab.Desktop.csproj `
  -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:DebugType=None
```

### Android 客户端构建（JDK 17/21 + Android SDK）
```bash
# 运行单元测试
cd clients/android && ./gradlew testDebugUnitTest && cd ../..

# 编译并签名 Release APK（首次会自动在 gitignored 的 clients/android/.signing/ 生成本地签名密钥）
bash scripts/build-android-apk.sh

# 通过 adb 安装到已连接设备
bash scripts/install-android-apk.sh
```

> 若通过 GitHub Actions 自动签名发布 Android APK，请在仓库 **Settings → Secrets and variables → Actions** 配置 `XICOLAB_ANDROID_KEYSTORE_BASE64`、`XICOLAB_KEYSTORE_PASS`、`XICOLAB_KEY_ALIAS`、`XICOLAB_KEY_PASS`。

---

## 更多文档

- [控制端部署与安全说明](docs/backend/README.md)
- [前端与客户端 REST API 文档 (v1)](docs/backend/API.zh-CN.md)
- [声明式插件协议规范 (v1)](docs/protocol/README.md)
- [通用网盘目录映射示例 JSON](docs/backend/mappings.example.json)
- [Web 网页端说明](clients/web/README.md)
- [Windows 桌面端编译说明](clients/windows/README.md)
- [Android 客户端编译说明](clients/android/README.md)

---

## 开源协议与声明

本项目基于 [**GNU General Public License v3.0 (GPL-3.0)**](LICENSE) 开源发布。你可以自由使用、学习、修改与再分发本项目代码，但在分发修改版本或衍生作品时，需遵循 GPL v3.0 条款保持同等开源并提供对应源代码。

<p align="center">
  <sub>使用 Google Colab 时请遵守 <a href="https://research.google.com/colaboratory/faq.html">Google Colab 官方服务条款与运行时规则</a>。XIcolab 为独立开源项目，与 Google、ComfyUI、Civitai 及 Hugging Face 官方无隶属关系。</sub>
</p>
