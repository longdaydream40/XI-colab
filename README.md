<div align="center">
  <img src="assets/brand/xicolab.png" width="128" height="128" alt="XIcolab" />
  <h1>✨ XIcolab</h1>
  <p><strong>把 Google Colab 变成你的全平台云端 ComfyUI 工作站</strong><br/>Windows 桌面端 · Android 客户端 · Tailscale 网页端，三端统一毛玻璃体验</p>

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
    <img src="https://img.shields.io/badge/License-Apache%202.0-6bb4ff?style=for-the-badge" alt="License" />
  </p>
</div>

---

## 🎬 演示动画

> 🎀 **动画小展位（即将上线）**：这里预留给 XIcolab 专属演示动画，明天放好 GIF / MP4 后直接展示开卡、多卡切换与全屏创作流程～
>
> <!-- 明天替换下面这一行即可展示动画： -->
> <!-- <p align="center"><img src="docs/screenshots/demo.gif" width="880" alt="XIcolab 演示动画" /></p> -->

---

## 💫 为什么喜欢 XIcolab？

- 🃏 **多卡并行控制台**：支持同时启动最多 **5 台** Colab 实例，顶部一键切换不同显卡的控制台、画布与下载任务——比如一边用 **L4** 画图，一边开一台 **CPU 无卡实例**后台拉大模型，互不打扰！
- 🪶 **CPU 无卡下载模式**：不想烧 GPU 算力下模型？一键开启纯 CPU 无卡模式，几十秒极速就绪，几乎零成本把几十 GB 模型直写进 Google Drive。
- 🛡️ **开卡 503 自动重试**：遇到 Colab 临时繁忙（HTTP 503）不再手忙脚乱，后端自动静默重试并核对实例，省心稳妥。
- 📋 **Civitai / Hugging Face 一键粘贴下载**：不用再翻找什么 `version_id` 或 `repo_file`！直接粘贴 **Civitai 模型页链接 / 下载链接 / 数字 ID**、**Hugging Face 文件链接**或 **HTTPS 直链**，自动识别来源、选好最新版主模型，云端高速直写网盘并校验 SHA-256。
- 🖥️ **三端真全屏画布**：Windows（无边框全屏 + `F11` / `Esc`）、Android（沉浸式隐藏状态栏与导航栏）、Web 网页端（浏览器全屏 API）全部支持一键全屏 ComfyUI 创作。
- 🎨 **深浅双毛玻璃主题 & 中英文即时切换**：**深色（曜石暖金）** 与 **浅色（蜜桃柔雾）** 随心切换；设置页一键切换 **简体中文 / English**，无需重启。
- 🔒 **权限分离更安心**：Google 长期授权永远留在你的控制机，云端只拿自动续期的 1 小时短期网盘票据，关机立即销毁；ComfyUI 通道独立 HTTPS + 随机强密码直连。

---

## 📸 界面预览

<table>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/web-dark-dashboard.png" alt="深色多卡控制台" />
      <p align="center"><sub>🌙 深色主题 · 多卡并行切换（L4 运行中 + CPU 下载中）</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/web-light-downloads.png" alt="浅色一键模型下载" />
      <p align="center"><sub>🍑 浅色主题 · Civitai 一键粘贴自动识别 & 实时进度</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/web-dark-en.png" alt="英文界面模式" />
      <p align="center"><sub>🌍 完整英文界面 · 设置页即时中英文切换</sub></p>
    </td>
    <td width="50%" align="center">
      <img src="docs/screenshots/web-mobile-dark.png" width="260" alt="移动端响应式界面" />
      <p align="center"><sub>📱 移动端 / Android 同款毛玻璃底部导航体验</sub></p>
    </td>
  </tr>
</table>

---

## 📦 下载安装（GitHub Actions 自动构建）

每次发布新版本，GitHub Actions 会自动编译测试并把安装包直接上传到 [Releases 页面](https://github.com/longdaydream40/XI-colab/releases/latest)：

| 端 | 获取方式 | 说明 |
| --- | --- | --- |
| **Windows 10 / 11 x64** | 下载 `XIcolab-Windows-x64.exe` | 单文件免安装（内置 .NET 10 运行时），内嵌画布依赖系统 Edge WebView2 |
| **Android 8.0+** | 下载 `XIcolab-Android.apk` | 已签名 Release 安装包，原生 Compose 界面 + 沉浸全屏画布 |
| **网页端（Tailscale）** | 直接在浏览器打开 `http://<你的Tailscale-IP>:8765/` | 无需安装，随控制端同源启动，支持电脑 / 平板 / 手机全屏访问 |

---

## 🏗️ 三部分如何协同工作

| 模块 | 运行位置 | 职责 |
| --- | --- | --- |
| **XIcolab 客户端** | Windows / Android / 浏览器 | 选卡开机、切换多台实例、粘贴链接下模型、全屏操作 ComfyUI 画布 |
| **控制端大管家** | 你的 Linux 主机（支持 Tailscale） | 托管网页端、保管 Google 授权与目录配置、503 自动重试开卡、后台给云端续发短期网盘票据 |
| **云端算力机** | Google Colab（GPU 或 CPU） | 挂载你的 Google Drive 目录、高速拉取模型、运行 ComfyUI 并通过独立加密 HTTPS 隧道直连画布 |

> 💡 Google Drive 与 Google Colab 支持分别授权不同账号；模型与画布流量全部直连 Colab，不绕行控制机。

---

## 🚀 快速开始

### 1. 在 Linux 控制机启动服务

环境要求：Python 3.12–3.14、`uv`，建议安装 `cloudflared` 与 Tailscale。

```bash
git clone https://github.com/longdaydream40/XI-colab.git
cd XI-colab
uv sync --locked

# 首次运行生成配对令牌（妥善保存，用于客户端登录）
uv run python -m comfy_backend pair

# 启动控制端与同源网页控制台（默认监听 Tailscale 地址 100.126.201.48:8765）
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

> 🔧 Google Drive OAuth 配置文件获取方式与 systemd 后台常驻说明见 [控制端部署文档](docs/backend/README.md)。

### 2. 打开客户端配对 & 授权

1. 打开 **Windows 端**、**Android 端**，或在 Tailscale 组网设备的浏览器中打开 `http://100.126.201.48:8765/`。
2. 进入 **设置与授权**：填入控制端地址和配对令牌，点击 **保存并连接**。
3. 点击 **开始授权**，按提示两步完成 **Google Drive** 与 **Google Colab** 授权（只需授权一次，所有设备共用）。
4. 进入 **网盘目录**，套用一键目录模板或按分类点选 Google Drive 文件夹并保存。

### 3. 开卡画图 & 无卡下模型

- **画图创作**：选择 `T4` / `L4` / `G4` / `A100` / `H100`，点击 **立即启动**，就绪后点击 **打开 ComfyUI 画布** 并体验全屏创作！
- **省钱下模型**：再点一次 **+ 新建实例**，选择 **CPU（无卡下载模式）** 启动，然后切换到 **模型下载** 页面，直接粘贴 Civitai 或 Hugging Face 链接即可高速直写网盘！

---

## 📚 更多文档

- [控制端部署与安全架构](docs/backend/README.md)
- [前端与客户端 API 文档](docs/backend/API.zh-CN.md)
- [Windows 端本地编译说明](clients/windows/README.md)
- [网页端使用说明](clients/web/README.md)
- [Apache 2.0 开源许可证](LICENSE)

---

<p align="center">
  <sub>使用 Google Colab 时请遵守 <a href="https://research.google.com/colaboratory/faq.html">Colab 官方运行时规则</a>。XIcolab 与 Google 及 ComfyUI 官方无隶属关系。</sub>
</p>
