<div align="center">
  <img src="assets/brand/xicolab.png" width="128" height="128" alt="XIcolab" />
  <h1>XIcolab</h1>
  <p><strong>Turn Google Colab into Your Cross-Platform Cloud ComfyUI Studio</strong><br/>Windows Desktop · Android App · Same-Origin Web Console — Serverless Local Direct Mode, One-Line Linux Server Deployment &amp; AI Agent ComfyUI Hot-Reload</p>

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
    <a href="LICENSE">
      <img src="https://img.shields.io/badge/License-GPLv3-6bb4ff?style=for-the-badge" alt="License: GPL v3" />
    </a>
  </p>
</div>

---

## Table of Contents

- [Key Features](#key-features)
- [Screenshots](#screenshots)
- [Architecture & Security](#architecture--security)
- [Download Clients](#download-clients)
- [Prerequisites: Google Drive OAuth Credentials](#prerequisites-google-drive-oauth-credentials)
- [Controller Deployment Guide](#controller-deployment-guide)
  - [Quickest: One-Line Linux Server Installer (Recommended)](#quickest-one-line-linux-server-installer-recommended)
  - [Initial Setup](#initial-setup)
  - [Option 1: Localhost or Private LAN](#option-1-localhost-or-private-lan)
  - [Option 2: Tailscale Private Mesh (Recommended)](#option-2-tailscale-private-mesh-recommended)
  - [Option 3: Public Domain + HTTPS Reverse Proxy](#option-3-public-domain--https-reverse-proxy)
  - [Option 4: Linux systemd Background Service](#option-4-linux-systemd-background-service)
  - [Advanced: Token Broker Modes](#advanced-token-broker-modes)
- [First-Run Walkthrough](#first-run-walkthrough)
- [Declarative Plugin Protocol & One-Click Repo Deployment](#declarative-plugin-protocol--one-click-repo-deployment)
- [AI Agent & Code-Driven ComfyUI Hot-Reload (Plan B)](#ai-agent--code-driven-comfyui-hot-reload-plan-b)
- [Custom ComfyUI Bundles (Optional)](#custom-comfyui-bundles-optional)
- [Project Structure](#project-structure)
- [Build from Source & Development Tests](#build-from-source--development-tests)
- [Documentation](#documentation)
- [License & Disclaimer](#license--disclaimer)

---

## Key Features

### Multi-Instance Orchestration & Compute Management
- **Parallel Multi-Instance Console**: Launch and control up to **5 concurrent Google Colab runtimes** from a single controller with instant switching across status, canvas, and download tasks (e.g., generate on an **L4 GPU** while a **CPU instance** downloads weights in the background).
- **Full GPU Tier Matrix + CPU-Only Download Mode**: Supports `CPU`, `T4`, `L4`, `G4` (RTX PRO 6000), `A100`, `H100`, plus optional **High RAM**. Selecting **CPU Download Mode** skips GPU checks and ComfyUI startup, connecting Google Drive solely for fast model downloads at near-zero compute unit cost.
- **Automatic HTTP 503 Allocation Retry & Orphan Reconciliation**: Calmly retries transient Colab HTTP `502/503/504` responses and network timeouts while reconciling existing account assignments to avoid orphaned billable sessions.
- **Official Proxy Keep-Alive**: Maintains Colab Runtime Proxy WebSocket heartbeats and tunnel keep-alive strictly while sessions are active, stopping immediately upon shutdown.
- **Live Compute Unit Metrics & Graceful Shutdown**: Displays Colab compute balance, hourly burn rate, and active assignments; supports live **idle auto-stop adjustment (5–120 min)** and **max runtime limits (20–720 min)**. Before releasing any instance, XIcolab terminates ComfyUI gracefully and waits for rclone VFS write queues to flush cleanly to Google Drive.

### Model Downloads & Google Drive Storage
- **1-Paste Smart Model Downloads**: Paste a **Civitai** link (model page, version page, download link, or numeric ID), a **Hugging Face** `/blob/` or `/resolve/` file link, or any **direct HTTPS weight URL**. The runtime automatically detects the source, selects the primary weight file, and streams it straight from Colab into Google Drive without routing gigabytes through your controller.
- **Integrity Verification & Atomic Non-Destructive Publishing**: Supports `.safetensors`, `.gguf`, `.pt`, `.pth`, `.ckpt`, `.bin`, `.onnx`, and `.sft`. Verifies binary headers (GGUF / SafeTensors), rejects HTML pages or Git LFS pointers, validates byte size, SHA-256, and Google Drive MD5 readback, and publishes atomically without overwriting existing files.
- **Controller-Managed Site Credentials**: Securely store or clear your **Civitai API Key** and **Hugging Face Token** on the controller; clients only ever receive boolean configured flags.
- **Drive Folder Browser & Quick Preset**: Browse Google Drive directly from any client and apply the **Standard ComfyUI Folder Preset** in one click, or map 25+ ComfyUI model categories, `workflows`, `input`, `output`, `logs`, and optional `bundle` individually.
- **One-Click Plugin Protocol Deployment**: Paste any public GitHub, GitLab, or Hugging Face repository URL containing [`xicolab-plugin.json`](docs/protocol/README.md) in the **Plugins** center (Web, Windows, Android) to inspect workflows, models, custom nodes, node configs, and security warnings. One-click deploy auto-creates missing Drive folders, syncs workflows & sample inputs, skips models already on Google Drive, auto-launches & auto-releases a temporary **CPU Download Mode** runtime for missing weights, and deploys enabled nodes/configs/settings safely on GPU startup with multi-plugin conflict detection.
- **Local SSD Weight Pre-Caching**: Stages required models (and smaller LoRAs when disk headroom allows) onto the Colab runtime's fast local SSD using multi-stream rclone transfers while symlinking all remaining Drive models transparently.
- **Persistent ComfyUI User Settings**: On graceful shutdown, modified `ComfyUI/user/default/comfy.settings.json` files are saved to `.xicolab/comfy.settings.json` inside your mapped `logs` Drive folder and restored automatically on the next launch.

### Cross-Platform Experience & Operations
- **Serverless "Local Direct Mode" in Windows EXE & Android APK**: No Linux server required! Both the Windows Desktop app and the Android app ship an embedded native controller engine with an instant **Local Direct (Serverless) vs Remote Server** mode switcher in Settings. Authorize Google Drive & Colab, allocate GPUs, download models, deploy plugins, and open the ComfyUI canvas directly from your PC or phone with zero Python installed (Android automatically runs a foreground keepalive service for WebSocket heartbeats & hourly Drive token renewals; Windows exposes the loopback `/v1/*` API on `127.0.0.1` for local AI Agents & Skills).
- **Live ComfyUI Hot-Reload API for AI Agents & Code**: Use `/v1/comfy/*` endpoints to hot-restart ComfyUI without releasing the GPU, read real-time logs, sync custom node code/configs safely, install constraint-pinned runtime `pip` packages, and proxy ComfyUI HTTP APIs; optional `--dev-mode` unlocks core source syncing. A reserved [`skills/`](skills/README.md) directory is ready for user-defined Agent Skills.
- **Cohesive Cross-Platform Techo UI & True Fullscreen Canvas**: Web Console, Windows Desktop, and Android App all share the new default **Autumn Pond Techo** stationery aesthetic — warm dot-grid washi paper, floating frosted-glass sidebar/dock, translucent washi tapes, postage stamps, 11 cohesive die-cut Japanese watercolor stickers (kittens, koi pond, maple & ginkgo leaves, stone lantern, ceramic teacup, origami boat, wind chime), and subtle drifting leaves — while keeping the monochrome **Dark · Graphite** and **Light · Paper** themes one click away. All three clients provide native fullscreen ComfyUI canvases (Windows borderless `F11` / `Esc` + WebView2, Android immersive fullscreen, Web Fullscreen API).
- **3 Themes & Live Bilingual Switching**: Instant toggle across **Autumn Techo / Dark / Light** plus live **English / 简体中文** switching without restarting; Web Console includes a `⌘K / Ctrl+K` Command Palette.
- **Event Timeline & Redacted Feedback Archiving**: Inspect raw JSON event details, clear local log views, and submit feedback archived asynchronously to your Google Drive `logs` folder with all secrets and tokens automatically redacted.

---

## Screenshots

<table>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/web-techo-en.png" alt="Autumn Techo English Console" />
      <p align="center"><sub>Autumn Pond Techo (Default) · Floating Frosted-Glass Sidebar &amp; Die-Cut Stickers</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/web-techo-dashboard.png" alt="Autumn Techo Chinese Console" />
      <p align="center"><sub>Autumn Pond Techo · Bilingual Chinese Mode &amp; Multi-Instance Switcher</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/web-dark-dashboard.png" alt="Dark Mode Multi-Card Dashboard" />
      <p align="center"><sub>Dark · Graphite Theme · Multi-Instance Dashboard &amp; GPU/CPU Launcher</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/web-light-downloads.png" alt="Light Mode 1-Paste Downloads" />
      <p align="center"><sub>Light · Paper Theme · 1-Paste Smart Detection &amp; Live Progress</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/screenshots/web-techo-mobile.png" width="260" alt="Autumn Techo Mobile Layout" />
      <p align="center"><sub>Autumn Pond Techo · Responsive Mobile View with Floating Frosted Dock</sub></p>
    </td>
    <td width="50%" align="center">
      <img src="docs/screenshots/web-mobile-dark.png" width="260" alt="Mobile Responsive Layout" />
      <p align="center"><sub>Dark · Graphite Theme · Mobile Responsive &amp; Quick Sheet</sub></p>
    </td>
  </tr>
</table>

---

## Architecture & Security

```mermaid
flowchart LR
    Client["Clients<br/>Windows / Android / Web"]
    Controller["Controller (comfy_backend)<br/>Linux / macOS / WSL2"]
    Colab["Google Colab Runtime<br/>GPU (ComfyUI) or CPU (Downloads)"]
    Drive["Google Drive<br/>Models / Workflows / I/O / Logs"]
    ModelHub["Civitai / Hugging Face<br/>or Direct HTTPS"]

    Client -- "Control API (Bearer Pairing Token)" --> Controller
    Client -- "ComfyUI Canvas (HTTPS + Random Basic Auth)" --> Colab
    Controller -- "OAuth Vault & Lifecycle / 1h Short-Lived Drive Tokens" --> Colab
    Controller -- "Folder Browser / Preflight / Log Archive" --> Drive
    Colab -- "rclone Mount & Direct Writes (1h Token Only)" --> Drive
    ModelHub -- "Direct Cloud Streaming (Bypasses Controller)" --> Colab
```

### Security Boundaries
| Layer | Mechanism |
| --- | --- |
| **Zero Long-Lived Cloud Credentials** | Google Drive and Colab `refresh_token` grants stay exclusively inside the controller's `0700`/`0600` state directory. Cloud runtimes only receive auto-renewed 1-hour Drive access tokens that are wiped immediately upon shutdown. |
| **Separated Google Accounts** | Google Drive storage and Google Colab compute units are authorized in two independent OAuth steps—use the same Google account or two completely separate accounts. |
| **Network Origin Policy** | Controller defaults to `127.0.0.1:8765`. Cleartext HTTP is only permitted for loopback (`127.0.0.1` / `localhost`), Tailscale CGNAT (`100.64.0.0/10`), and RFC1918 private LAN ranges (`10/8`, `172.16/12`, `192.168/16`). All public hosts strictly require HTTPS/TLS. |
| **Per-Instance Canvas Isolation** | Every GPU instance runs a local `nginx` reverse proxy protected by a random 36-char password (HTTP Basic Auth realm `XIcolab ComfyUI`) over an ephemeral Cloudflare HTTPS tunnel. Embedded WebViews strictly verify HTTPS, exact hostname, and realm before supplying credentials and never expose your controller pairing token. |
| **Client Credential Storage** | Windows encrypts tokens via DPAPI (`CurrentUser`); Android encrypts tokens via Android Keystore (`AES-256-GCM`); Web Console enforces strict CSP (no inline scripts, `frame-ancestors 'none'`) and keeps tokens in tab-scoped `sessionStorage` by default. |

---

## Download Clients

Every tagged release automatically builds, tests, and publishes ready-to-use binaries on the [Releases page](https://github.com/longdaydream40/XI-colab/releases/latest):

| Client | Package / Access | Requirements |
| --- | --- | --- |
| **Windows 10 / 11 x64** | `XIcolab-Windows-x64.exe` | Single-file self-contained executable (.NET 10 + **serverless Local Direct engine** bundled, zero Python needed); embedded canvas uses Microsoft Edge WebView2 |
| **Android 8.0+ (API 26+)** | `XIcolab-Android.apk` | Signed Release APK with Jetpack Compose UI, immersive fullscreen canvas, and **dual-mode Local Direct (with foreground keepalive) / Remote Server** support |
| **Web Console** | `http://<controller-host>:8765/` or `https://<your-domain>/` | Zero install, served directly by the controller over desktop, tablet, or mobile browsers |

---

## Prerequisites: Google Drive OAuth Credentials

XIcolab uses an OAuth 2.0 client from **your own Google Cloud project** for Google Drive access (Google Colab authorization uses the official `google-colab-cli` remote flow and needs no extra setup):

1. Open [Google Cloud Console](https://console.cloud.google.com/) and create or select a project.
2. Go to **APIs & Services → Library**, search for **Google Drive API**, and click **Enable**.
3. Configure **OAuth consent screen** (or **Google Auth Platform → Audience**):
   - Choose **External**, fill in app name and contact email.
   - Add your Google Drive email under **Test users**.
   - > **Tip**: Google Cloud OAuth apps left in **Testing** mode automatically expire refresh tokens after **7 days** (requiring re-authorization in Settings). To avoid weekly re-auth for personal use, click **Publish App** to move the app to Production (you do not need Google verification for personal use—click *Advanced → Continue* once when signing in).
4. Go to **Credentials → Create Credentials → OAuth client ID**:
   - **Local / LAN / Tailscale (recommended)**: select **Desktop app** and download the JSON file.
   - **Public HTTPS Domain**: select **Web application**, add `https://<your-domain>/google/callback` under **Authorized redirect URIs**, and download the JSON file.
5. Store the downloaded JSON privately on your controller host:

```bash
mkdir -p "$HOME/.config/xicolab"
chmod 700 "$HOME/.config/xicolab"
mv /path/to/client_secret_xxx.json "$HOME/.config/xicolab/drive-client.json"
chmod 600 "$HOME/.config/xicolab/drive-client.json"
```

---

## Controller Deployment Guide

> **Don't have a server?** Download `XIcolab-Windows-x64.exe` or `XIcolab-Android.apk`, switch **Settings → Run Mode** to **Local Direct (Serverless)**, import your `drive-client.json`, and start launching Colab GPUs directly—skip this section entirely!
>
> **Linux Controller Requirements**: Runs on **Linux, macOS, or Windows WSL2** with Python 3.12–3.14 and [`uv`](https://docs.astral.sh/uv/). The one-line installer below handles dependencies and background persistence automatically.

### Quickest: One-Line Linux Server Installer (Recommended)

Works across Debian, Ubuntu, Fedora, CentOS/Rocky/Alma, Arch, Alpine (requires Bash 4+, e.g. `apk add --no-cache bash curl`), and WSL2, and adapts automatically to `root`, `sudo`-enabled, and non-root/no-`sudo` users:

```bash
curl -fsSL https://raw.githubusercontent.com/longdaydream40/XI-colab/main/scripts/install-server.sh | bash
```

The interactive wizard guides you through listen mode (Loopback / Tailscale / Private LAN / Reverse Proxy), port, Google Drive OAuth JSON path, and optional `--dev-mode` (install directory and pairing token are chosen automatically and can be overridden beforehand via `XICOLAB_INSTALL_DIR` and `XICOLAB_PAIR_TOKEN`), configures background persistence automatically (system `systemd` — isolating under a dedicated unprivileged `xicolab` system user when run as `root` — → user `systemd --user` → `setsid/nohup` + PID), installs `xicolab-ctl {start|stop|restart|status|logs|urls|token|uninstall}`, and prints all access URLs and your pairing token.

### Initial Setup

```bash
git clone https://github.com/longdaydream40/XI-colab.git
cd XI-colab
uv sync --locked

# First-time setup: generate (or enter) a 32–128 char pairing token in a private terminal
uv run python -m comfy_backend pair
```

State files and pairing secrets are stored under `~/.local/state/xicolab-comfy/` (`0700` permissions; override via `--state`).

---

### Option 1: Localhost or Private LAN

Ideal when running the controller on your own machine (WSL2 / macOS / Linux desktop) or a home/office LAN server.

- **Localhost only (default)**:

```bash
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

- **LAN multi-device access (Windows / Android / tablets on the same private network)**:

```bash
# Replace 192.168.1.100 with your controller's private LAN IP (10/8, 172.16/12, or 192.168/16)
uv run python -m comfy_backend serve \
  --host 192.168.1.100 \
  --port 8765 \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

> **Tip**: Desktop OAuth clients bind the callback to `http://127.0.0.1:8767/google/callback`. On a headless LAN server, forward port `8767` once via SSH (`ssh -L 8767:127.0.0.1:8767 user@192.168.1.100`) to complete the initial Google Drive authorization; once linked, all devices share the controller's authorization seamlessly.

---

### Option 2: Tailscale Private Mesh (Recommended)

Access your controller securely from anywhere (phone, laptop, desktop) over WireGuard without exposing any public ports.

#### Method A: Bind directly to your Tailscale IP

```bash
# Detect your Tailscale IPv4 address (within 100.64.0.0/10)
TS_IP=$(tailscale ip -4 | head -n 1)

uv run python -m comfy_backend serve \
  --host "$TS_IP" \
  --port 8765 \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

Open `http://<your-tailscale-ip>:8765/` in any browser on your Tailnet or configure the same address in Windows/Android clients.

#### Method B: Tailscale Serve with automatic HTTPS

If MagicDNS and HTTPS certificates are enabled on your Tailnet:

```bash
# 1. Proxy your local controller over private Tailnet HTTPS
tailscale serve --bg http://127.0.0.1:8765

# 2. Keep controller bound to loopback; if using a Web OAuth client, point callback to your *.ts.net URL
uv run python -m comfy_backend serve \
  --host 127.0.0.1 \
  --port 8765 \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback https://<machine>.<tailnet>.ts.net/google/callback
```

---

### Option 3: Public Domain + HTTPS Reverse Proxy

Ideal for VPS / cloud hosting where you want direct HTTPS access from any device without installing Tailscale.

1. Create a **Web application** OAuth client in Google Cloud with redirect URI `https://xicolab.example.com/google/callback`.
2. Start the controller bound to loopback:

```bash
uv run python -m comfy_backend serve \
  --host 127.0.0.1 \
  --port 8765 \
  --drive-oauth-config "$HOME/.config/xicolab/drive-client.json" \
  --google-callback https://xicolab.example.com/google/callback
```

3. Front it with **Caddy** (automatic Let's Encrypt TLS) or **Nginx**:

```caddyfile
# Caddyfile example
xicolab.example.com {
    reverse_proxy 127.0.0.1:8765
}
```

```nginx
# Nginx example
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

> You can also supply `--tls-cert` and `--tls-key` directly to `comfy_backend serve`, or expose `http://127.0.0.1:8765` via a named **Cloudflare Tunnel**.

---

### Option 4: Linux `systemd` Background Service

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

Enable and monitor:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now xicolab.service
sudo systemctl status xicolab.service
journalctl -u xicolab.service -f
```

---

### Advanced: Token Broker Modes

The controller renews short-lived (1-hour) Google Drive access tokens for active Colab runtimes in one of two ways:

1. **Private Colab Relay Mode (default, zero extra config)**: When `--broker-public-url` is omitted, the controller pushes renewed short-lived Drive tokens directly through Google Colab's authenticated runtime file channel, and the worker serves a loopback-only `127.0.0.1` token relay for `rclone`. No inbound public port or `cloudflared` binary is required on the controller.
2. **Custom Public Broker URL (optional)**: Pass `--broker-public-url https://your-domain.example.com/xi-broker` and configure your reverse proxy to forward **only `POST /token`** to `127.0.0.1:8766` (configurable via `--broker-port`).

### CLI Flags & Environment Variables

| CLI Flag | Environment Variable | Default | Description |
| --- | --- | --- | --- |
| `--host` | — | `127.0.0.1` | Bind address (HTTP restricted to loopback / Tailscale / RFC1918) |
| `--port` | — | `8765` | Control API & same-origin Web Console port |
| `--state` | `XDG_STATE_HOME` | `~/.local/state/xicolab-comfy` | Private state directory (`0700`) |
| `--drive-oauth-config` | `XICOLAB_DRIVE_OAUTH_CONFIG` | — | Path to Google Drive OAuth client JSON |
| `--google-callback` | `XICOLAB_GOOGLE_CALLBACK` | — | Drive OAuth callback URL ending in `/google/callback` |
| `--broker-port` | — | `8766` | Isolated loopback Token Broker port |
| `--broker-public-url` | `XICOLAB_BROKER_URL` | Empty (Private Relay) | Optional public HTTPS broker prefix |
| `--cloudflared` | `XICOLAB_CLOUDFLARED` | Lookup on `PATH` | Custom `cloudflared` executable path |
| `--dev-mode` | `XICOLAB_DEV_MODE` | Off (`0`) | Opt-in flag enabling ComfyUI core source hot-sync (`/v1/comfy/core/sync`) |
| `--tls-cert` / `--tls-key` | `XICOLAB_TLS_CERT` / `XICOLAB_TLS_KEY` | — | Direct TLS certificate and key paths |

---

## First-Run Walkthrough

1. **Connect Your Client**
   Open the Windows app, Android app, or Web Console (`http://<controller-host>:8765/`). Go to **Settings**, switch to **English** if desired, enter your controller URL and pairing token, and click **Save & Connect**.
2. **Complete Two-Step Google Authorization**
   Click **Authorize / Re-link**:
   - Step 1: Authorize **Google Drive** in the browser (storage account).
   - Step 2: Open the **Google Colab** consent link, copy the one-time authorization code, and submit it. Once linked, all connected clients share the authorization.
3. **Prepare & Map Drive Folders**
   Create a root folder in Google Drive (e.g. `XIcolab`) with the standard subdirectories:
   ```text
   XIcolab/
   ├── logs/                  # Required (writable): log archive & ComfyUI settings sync
   ├── workflows/             # Recommended (writable): persistent workflows
   ├── input/                 # Recommended (writable): input images/media
   ├── output/                # Recommended (writable): generated outputs
   └── models/
       ├── checkpoints/
       ├── diffusion_models/
       ├── text_encoders/
       ├── vae/
       ├── loras/
       ├── controlnet/
       └── upscale_models/
   ```
   Open **Drive Folders**, pick your root folder in the Drive Browser, click **Apply Preset** to fill all 11 standard mappings automatically (no private bundle required), adjust categories as needed, click **Save Mappings**, and optionally click **Check Folders**.
4. **Launch GPU Canvas or CPU Downloads**
   - **Generate with ComfyUI**: In **Instances**, pick `T4`, `L4`, `G4`, `A100`, or `H100`, set idle timeout, and click **Launch Instance**. Once ready, open **Canvas** and click **Fullscreen**.
   - **Download Models Cheaply**: Click **+ New Instance**, choose **CPU (Download Mode)**, switch to **Downloads**, and paste any Civitai, Hugging Face, or direct HTTPS weight URL to stream directly into Google Drive (save your Civitai API Key / HF Token in Settings when required).

---

## Declarative Plugin Protocol & One-Click Repo Deployment

Workflow authors can place a declarative `xicolab-plugin.json` (`schema_version: 1`) manifest in any public **GitHub, GitLab, or Hugging Face** repository to bundle ComfyUI workflows, model download specs, custom nodes (40-char `commit` SHA pinning recommended), declarative node config files (`.json`/`.yaml`/`.toml`/`.ini`), and runtime defaults:

- **Safe Preview & Controlled Execution**: Preview all assets and security warnings before installing; unpinned custom nodes are highlighted explicitly; arbitrary `install.py` or shell scripts are strictly forbidden, and Python packages install exclusively via `uv pip install --constraint constraints.txt` to protect Colab's GPU PyTorch stack.
- **Low-Cost Smart Orchestration**: Missing Drive folders are auto-created under your shared root when confirmed; workflows sync to `workflows/<plugin_id>/`; existing Drive weights are detected and skipped automatically; missing weights reuse an active runtime or auto-launch and auto-release a temporary **CPU Download Mode** instance.
- **Multi-Plugin Management**: Install multiple packs concurrently with per-plugin enable/disable toggles, upstream update sync, safe uninstall (keeps Drive weights by default), and pre-launch conflict detection for custom node versions or `comfy_commit` mismatches.

See the full specification, JSON Schema, validator CLI, and starter template:
- [Standalone Plugin Protocol Repository (`longdaydream40/XI-colab-plugin-protocol`)](https://github.com/longdaydream40/XI-colab-plugin-protocol)
- [Plugin Protocol Specification (`docs/protocol/README.md`)](docs/protocol/README.md)
- [JSON Schema (`docs/protocol/xicolab-plugin.schema.json`)](docs/protocol/xicolab-plugin.schema.json)
- [Sample Plugin Template (`docs/protocol/examples/sample-plugin/xicolab-plugin.json`)](docs/protocol/examples/sample-plugin/xicolab-plugin.json)

---

## AI Agent & Code-Driven ComfyUI Hot-Reload (Plan B)

Modify custom nodes, configs, Python dependencies, or workflows on a live GPU runtime via scripts or AI Agents without releasing the Colab GPU—talking either to your Linux controller or directly to Windows Local Direct Mode (`http://127.0.0.1:8765`):

| Endpoint | Purpose |
| --- | --- |
| `POST /v1/comfy/nodes/{node_name}/sync` | Sync or delete files inside `ComfyUI/custom_nodes/{node_name}` (strict traversal & `.git` protection), with optional `restart: true`. |
| `POST /v1/comfy/restart` | Restart only the ComfyUI process (~5–15s) while keeping GPU allocation, Drive mounts, and public tunnel intact. |
| `GET /v1/comfy/logs?source=comfyui&tail=200` | Read live `comfyui`, `plugin_deps`, `dependencies`, or `startup` logs for rapid debugging. |
| `POST /v1/comfy/pip` | Install extra runtime packages via `uv pip install --constraint constraints.txt` (core GPU packages protected, CLI flags rejected). |
| `POST /v1/comfy/proxy` | Proxy ComfyUI native HTTP endpoints (`/object_info`, `/prompt`, `/history`, `/system_stats`, etc.) with controller-managed Basic Auth. |
| `POST /v1/comfy/core/sync` | Opt-in core ComfyUI file sync; disabled (`403`) by default unless `--dev-mode` is enabled. |

A clean placeholder [`skills/`](skills/README.md) directory is reserved at the repository root for custom AI Agent Skills.

---

## Custom ComfyUI Bundles (Optional)

When no `bundle` mapping is configured, runtimes automatically fetch a pinned upstream ComfyUI commit and install dependencies with `uv` out of the box.

If you maintain custom nodes and want faster boots with strict integrity checks:

1. Archive your ComfyUI folder (top-level directory must be `ComfyUI/`) and pin its dependencies as:
   - `ComfyUI-Colab.tar.gz`
   - `colab-requirements.txt`
2. Compute their 64-char lowercase SHA-256 checksums:
   ```bash
   sha256sum ComfyUI-Colab.tar.gz colab-requirements.txt
   ```
3. Upload both files to a Google Drive folder, add a `bundle` mapping pointing to it, and fill in `bundle_sha256`, `requirements_sha256`, plus optional `required_nodes` and `required_models` (for pre-caching to local SSD) under **Drive Folders → Bundle & Required Checks**.

---

## Project Structure

```text
XI-colab/
├── comfy_backend/          # Python controller server & Colab worker runtime (FastAPI / Drive / Colab / Plugins)
├── clients/
│   ├── web/                # Zero-build same-origin Web Console (HTML / CSS / JS)
│   ├── windows/            # Windows Desktop (.NET 10 WPF + Client SDK + Unit Tests + Smoke)
│   └── android/            # Android App (Jetpack Compose App + Java Client SDK)
├── docs/
│   ├── backend/            # Deployment guide, REST API v1 reference & folder mapping template
│   ├── protocol/           # Declarative plugin protocol spec, JSON Schema & sample plugin template
│   └── screenshots/        # UI preview screenshots
├── scripts/                # One-line Linux installer (install-server.sh), build & smoke scripts
├── skills/                 # Reserved AI Agent Skills directory (for /v1/comfy/* hot-reload APIs)
├── tests/                  # Pytest suite for controller, worker, hot-reload, Web UI & plugins
└── assets/brand/           # XIcolab brand artwork and icons
```

---

## Build from Source & Development Tests

### Backend & Web Console
```bash
uv sync --locked --dev
uv run --locked pytest -q tests
uv run --locked ruff check comfy_backend tests
node --check clients/web/app.js
```

### Windows Client (.NET 10 SDK)
```powershell
# Run unit tests
dotnet run --project clients/windows/XIcolab.Desktop.Tests/XIcolab.Desktop.Tests.csproj

# Run locally
dotnet run --project clients/windows/XIcolab.Desktop/XIcolab.Desktop.csproj

# Publish single-file self-contained executable
dotnet publish clients/windows/XIcolab.Desktop/XIcolab.Desktop.csproj `
  -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:DebugType=None
```

### Android Client (JDK 17/21 + Android SDK)
```bash
# Run unit tests
cd clients/android && ./gradlew testDebugUnitTest && cd ../..

# Build & sign Release APK (auto-generates a gitignored keystore under clients/android/.signing/ on first run)
bash scripts/build-android-apk.sh

# Install onto a connected device via adb
bash scripts/install-android-apk.sh
```

> For automated Release APK signing in GitHub Actions, configure repository secrets `XICOLAB_ANDROID_KEYSTORE_BASE64`, `XICOLAB_KEYSTORE_PASS`, `XICOLAB_KEY_ALIAS`, and `XICOLAB_KEY_PASS`.

---

## Documentation

- [Controller Deployment & Security Guide (ZH)](docs/backend/README.md)
- [REST API Reference v1 (ZH)](docs/backend/API.zh-CN.md)
- [Declarative Plugin Protocol Spec v1](docs/protocol/README.md)
- [Generic Drive Mappings Example JSON](docs/backend/mappings.example.json)
- [Web Console Notes (ZH)](clients/web/README.md)
- [Windows Build Guide (ZH)](clients/windows/README.md)
- [Android Build Guide (ZH)](clients/android/README.md)

---

## License & Disclaimer

XIcolab is free software licensed under the [**GNU General Public License v3.0 (GPL-3.0)**](LICENSE). You are free to use, study, modify, and redistribute it under the terms of the GPL v3.0.

<p align="center">
  <sub>Please comply with the <a href="https://research.google.com/colaboratory/faq.html">Google Colab Terms &amp; Runtime Rules</a>. XIcolab is an independent open-source project and is not affiliated with Google, ComfyUI, Civitai, or Hugging Face.</sub>
</p>
