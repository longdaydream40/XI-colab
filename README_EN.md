<div align="center">
  <img src="assets/brand/xicolab.png" width="128" height="128" alt="XIcolab" />
  <h1>✨ XIcolab</h1>
  <p><strong>Turn Google Colab into Your Cross-Platform Cloud ComfyUI Studio</strong><br/>Windows Desktop · Android App · Tailscale Web Console — One Unified Frosted-Glass Experience</p>

  <p>
    <a href="README.md">简体中文</a> · <strong>English</strong>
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

## 🎬 Demo Animation

> 🎀 **Animation Showcase (Coming Tomorrow!)**: Reserved for the custom XIcolab showcase animation demonstrating multi-card switching, CPU downloads, and fullscreen ComfyUI canvas.
>
> <!-- Replace this line tomorrow to embed your animation: -->
> <!-- <p align="center"><img src="docs/screenshots/demo.gif" width="880" alt="XIcolab Demo Animation" /></p> -->

---

## 💫 Why XIcolab?

- 🃏 **Multi-Card Parallel Console**: Launch and control up to **5 Colab runtimes simultaneously** with one-click switching at the top—render on an **L4 GPU** while a separate **CPU instance** downloads huge checkpoints in the background!
- 🪶 **GPU-less CPU Download Mode**: Don't burn paid GPU compute units just to download weights. Spin up a fast CPU-only runtime at near-zero compute cost to stream models straight into your Google Drive.
- 🛡️ **Automatic HTTP 503 Allocation Retry**: When Colab is temporarily busy (HTTP 503/502/504), XIcolab calmly retries allocation automatically and reconciles active assignments to prevent orphaned sessions.
- 📋 **1-Paste Smart Model Downloads**: No more hunting for `version_id` or `repo_file`! Just paste any **Civitai model page, download link, or version ID**, **Hugging Face file URL**, or **direct HTTPS link**—XIcolab detects the source automatically, picks the latest primary weight, verifies SHA-256, and writes directly to Google Drive.
- 🖥️ **True Fullscreen Canvas Everywhere**: Borderless fullscreen on Windows (`F11` / `Esc`), immersive system-bar-free fullscreen on Android, and native Browser Fullscreen API on the Web Console.
- 🎨 **Dual Frosted-Glass Themes & Live Bilingual UI**: Switch instantly between **Dark (Obsidian Gold)** and **Light (Peach Soufflé)**, and toggle **English / 简体中文** right inside Settings without restarting.
- 🔒 **Zero Long-Lived Cloud Credentials**: Your Google refresh tokens never leave your controller host. Cloud runtimes only receive auto-renewing 1-hour Drive access tokens that are wiped immediately upon shutdown.

---

## 📸 Screenshots

<table>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/web-dark-en.png" alt="Dark Mode English Console" />
      <p align="center"><sub>🌍 Dark Theme · English Mode & Multi-Card Switcher (L4 + CPU)</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/web-light-downloads.png" alt="Light Mode 1-Paste Downloads" />
      <p align="center"><sub>🍑 Light Theme · 1-Paste Smart Civitai Detection & Live Progress</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/web-dark-dashboard.png" alt="Dark Mode Multi-Card Dashboard" />
      <p align="center"><sub>🌙 Dark Theme · Multi-Instance Dashboard & GPU/CPU Launcher</sub></p>
    </td>
    <td width="50%" align="center">
      <img src="docs/screenshots/web-mobile-dark.png" width="260" alt="Mobile Responsive Layout" />
      <p align="center"><sub>📱 Mobile & Android-Aligned Floating Glass Navigation</sub></p>
    </td>
  </tr>
</table>

---

## 📦 Downloads (Automated via GitHub Actions)

Every tagged release automatically builds, tests, signs, and publishes ready-to-use binaries on the [Releases page](https://github.com/longdaydream40/XI-colab/releases/latest):

| Client | Package | Notes |
| --- | --- | --- |
| **Windows 10 / 11 x64** | `XIcolab-Windows-x64.exe` | Single-file self-contained executable (.NET 10 bundled); embedded canvas uses Microsoft Edge WebView2 |
| **Android 8.0+** | `XIcolab-Android.apk` | Signed Release APK with Jetpack Compose UI and immersive fullscreen ComfyUI canvas |
| **Web Console (Tailscale)** | `http://<your-tailscale-ip>:8765/` | Zero install, served directly by the controller over your private Tailscale network |

---

## 🏗️ Architecture

| Component | Where It Runs | Responsibility |
| --- | --- | --- |
| **XIcolab Clients** | Windows / Android / Browser | Launch & switch runtimes, manage Drive folders, paste model links, fullscreen ComfyUI canvas |
| **Controller Host** | Your Linux machine (with Tailscale) | Serves the Web Console, stores Google OAuth & mappings, auto-retries 503s, renews short-lived Drive tokens |
| **Cloud Runtime** | Google Colab (GPU or CPU) | Mounts selected Google Drive folders, downloads models directly, serves ComfyUI over a private random-password HTTPS tunnel |

> 💡 You can link different Google accounts for Google Drive storage and Colab compute units. Model transfers and ComfyUI canvas traffic flow directly between your device, Google Drive, and Colab—never through your controller.

---

## 🚀 Quick Start

### 1. Start the Controller on Linux

Requirements: Python 3.12–3.14, `uv`, plus `cloudflared` and Tailscale.

```bash
git clone https://github.com/longdaydream40/XI-colab.git
cd XI-colab
uv sync --locked

# First-time setup: generate your pairing token
uv run python -m comfy_backend pair

# Start the controller & same-origin Web Console (default Tailscale bind: 100.126.201.48:8765)
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

### 2. Connect & Authorize

1. Open the **Windows app**, **Android app**, or visit `http://100.126.201.48:8765/` from any device on your Tailscale network.
2. Go to **Settings**, switch language to **English** if desired, enter your server URL and pairing token, and click **Save & Connect**.
3. Click **Authorize / Re-link** to complete the two-step **Google Drive** + **Google Colab** OAuth setup (shared across all your devices once completed).
4. Open **Drive Folders**, apply the quick folder preset or pick folders from Google Drive, and save.

### 3. Launch GPU Canvas & CPU Download Instances

- **Generate with ComfyUI**: Select `T4`, `L4`, `G4`, `A100`, or `H100` and click **Launch Instance**. Once running, open **Canvas** and hit **Fullscreen**!
- **Download Models Cheaply**: Click **+ New Instance**, pick **CPU (Download Mode)**, open **Downloads**, and paste any Civitai or Hugging Face link to stream weights directly into Google Drive.

---

## 📚 Documentation

- [Controller Deployment & Security Guide (ZH)](docs/backend/README.md)
- [REST API Reference (ZH)](docs/backend/API.zh-CN.md)
- [Windows Build Guide](clients/windows/README.md)
- [Web Console Notes](clients/web/README.md)
- [Apache 2.0 License](LICENSE)

---

<p align="center">
  <sub>Please follow the <a href="https://research.google.com/colaboratory/faq.html">Google Colab Runtime Terms</a>. XIcolab is an independent project and is not affiliated with Google or ComfyUI.</sub>
</p>
