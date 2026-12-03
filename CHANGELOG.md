# Changelog

All notable changes to **XIcolab** are documented in this file.

## [1.4.4] - 2026-12-03

### Highlights
- **Resilient Dual-Path Cloudflare Quick Tunnel Provisioning (Backend, Worker, Windows & Android Local Engine)**: Eliminated startup failures at 88% when Colab's shared GCP egress IPs hit `api.trycloudflare.com` HTTP `429` (`[10000] Tunnelstore request failed`).
  - `comfy_backend/worker.py` now validates and injects quick-tunnel credentials via a one-shot loopback `--quick-service` server, retries with extended 429 backoff + automatic `http2` → `quic` protocol fallback, and classifies cloudflared failure causes (`rate limited (HTTP 429)`, `TLS handshake failed`, etc.).
  - Python `Controller`, Windows `LocalControllerService`, and Android `LocalControllerEngine` all support on-demand host-side quick-tunnel provisioning (`xicolab-<nonce>-tunnel.json`) when the worker enters the tunnel phase, bypassing Colab IP rate limits while keeping standard `*.trycloudflare.com` URLs intact.
  - Preserved final worker progress & events on `worker_failed` transitions across Python, Windows, and Android controllers so failures at 88% no longer display stale 70% progress.

## [1.4.3] - 2026-12-03

### Highlights
- **Manual Google Drive Callback URL Paste (Backend, Web, Windows & Android)**: Added `POST /v1/google/login/{id}/drive-callback` across both the Python controller and Windows/Android Local Direct engines, plus a dedicated Step 1 callback URL input box across Web Console, Windows Desktop, and Android App. When authorizing a remote Linux controller from another PC/phone and the browser shows connection refused on `http://127.0.0.1:8767/google/callback?state=...&code=...`, users can now paste the full address bar URL directly into XIcolab to advance straight to Step 2 (Colab) without setting up SSH port forwarding.

## [1.4.2] - 2026-12-03

### Highlights
- **Full-Stack Security, Stability & Concurrency Hardening (#3)**:
  - **Backend & Worker**: Hardened ASGI security/GZip middleware ordering and request body limits, raised `/v1/comfy/proxy` cap to 8 MiB with truncation signaling, stabilized OAuth progress state during token exchange, strengthened worker hot-reload recovery and PEP 440/508 pip safety, and optimized `Store.events` tail reading.
  - **Windows & Android Local Direct Engines**: Added DNS + IP-pinning SSRF guards (including IPv6 special ranges, octal/hex IPv4, and Windows reserved filenames), eliminated shutdown/retry billing leaks, tightened OAuth refresh & token locking, hardened Android Foreground Service (`startForeground` before `stopSelf`, WakeLock/timeout handling) and WebView auth guards, and brought Local Direct parity across platforms.
  - **Web Console**: Fixed 1120px Autumn Pond Techo sidebar layout, polling/dropdown reset across connection epochs, lazy asset loading, and unified session-state cleanup.
- **Friendly Google OAuth & Drive Error Parity (Windows / Android / Web)**: Added full Chinese & English friendly error mappings for `google_grant_rejected`, `google_sign_in_required`, `google_unavailable`, `google_scopes_missing`, `drive_denied`, `drive_missing`, and related OAuth/Drive codes—eliminating generic "operation could not be completed" prompts when a Testing-mode Google OAuth refresh token expires after 7 days.
- **Linux One-Line Installer (`scripts/install-server.sh`) Fixes**:
  - Added `--noproxy '*'` to the local `/v1/ping` readiness probe so proxied shells (`http_proxy` / `HTTP_PROXY`) no longer falsely report startup failure.
  - Fixed `xicolab-ctl url` / `xicolab-ctl urls` returning exit code `1` when `XICOLAB_PUBLIC_ORIGIN` is unset.
  - Added fallback warning when `XICOLAB_DRIVE_OAUTH_CONFIG` points to a non-existent path so `server.env` stays aligned with the post-install guidance.
  - Clarified Desktop OAuth vs Web OAuth HTTPS callback validation error message in `comfy_backend/google.py` and linked the standalone [XI-colab-plugin-protocol](https://github.com/longdaydream40/XI-colab-plugin-protocol) repository.

## [1.4.1] - 2026-11-29

### Highlights
- **Windows Quiet Precision Parity (Dark · Graphite & Light · Paper)**: Upgraded Windows Desktop's `ThemeObsidianLuxe.xaml` and `ThemePeachSouffle.xaml` to match Web Console and Android App 1:1 — retiring the legacy navy-gold and pink-peach palettes in favor of crisp monochrome Graphite (`#0A0A0B` / `#121214` / `#EDEDEF`) and Paper (`#F1F0EC` / `#FAF9F6` / `#1C1917`) surfaces, subtle hairline borders, 2px brand-red active sidebar indicators (`#E5484D` / `#DC2626`), and updated Settings swatches & subtitles while keeping **Autumn Pond Techo（秋池手帐）** intact.

## [1.4.0] - 2026-11-29

### Highlights
- **Autumn Pond Techo Default UI (Web, Windows & Android)**: Introduced the new Hobonichi-inspired **Autumn Pond Techo（秋池手帐）** theme as the default visual design across all three clients — warm dot-grid washi paper canvas, detached floating frosted-glass sidebars & mobile pill dock, translucent washi tape strips, hanko ink seals, subtle drifting autumn leaves (respecting reduced-motion preferences), and an 11-piece cohesive die-cut Japanese watercolor sticker pack (`assets/techo/`).
- **Theme-Matched Brand Emblem**: Added an exact geometry-preserving warm cream / pale pond-blue / walnut-ink variant of the XIcolab brand mark for Autumn Techo mode while keeping the original dark emblem for monochrome themes.
- **3-Way Live Theme Switcher**: Instant toggle between **Autumn Techo (秋池)**, **Dark · Graphite (深色)**, and **Light · Paper (浅色)** across Web Console (including `⌘K / Ctrl+K` cycling & Settings preview cards), Windows WPF Desktop, and Android Jetpack Compose App, preserving all existing workflows and controls.
- **Same-Origin Techo Asset Serving & Build Polish**: Added strict allowlisted `/assets/techo/{asset}` route in `comfy_backend/api.py` without weakening Web CSP, expanded web & Android unit tests, and resolved remaining CS8602 nullable warnings in Windows tests.

## [1.3.0] - 2026-11-29

Initial public open-source release under **GNU GPL v3.0**.

### Highlights
- **Multi-Instance Google Colab Orchestration**: Launch and switch between up to 5 concurrent `CPU`, `T4`, `L4`, `G4`, `A100`, or `H100` runtimes (with optional High RAM, HTTP 503 auto-retry, orphan reconciliation, proxy WebSocket keep-alive, and graceful rclone VFS flush on stop).
- **Serverless Dual-Mode Clients (Windows EXE & Android APK)**: Built-in native zero-Python controller engines with one-click switching between **Local Direct Mode** and **Remote Server Mode**, backed by Windows DPAPI and Android Keystore (AES-256-GCM) plus Android foreground keep-alive service.
- **Declarative ComfyUI Plugin Protocol (`xicolab-plugin.json` v1)**: One-click repository preview and deployment from GitHub, GitLab, or Hugging Face with automatic Drive folder creation, workflow/input syncing, duplicate weight detection, temporary CPU download orchestration, constraint-pinned node setup, and multi-plugin conflict checks.
- **Live ComfyUI Hot-Reload API (Plan B)**: Control endpoints under `/v1/comfy/*` for GPU-preserving restarts, live log tailing, safe custom-node file sync, constraint-protected runtime `pip` installs, ComfyUI HTTP API proxying, opt-in `--dev-mode` core sync, plus a reserved `skills/` directory for AI Agent Skills.
- **One-Line Cross-Distro Linux Server Installer**: `scripts/install-server.sh` supporting `root`, `sudo`, and non-root users with 3-tier daemon persistence (`systemd` → `systemd --user` → `setsid/nohup`) and `xicolab-ctl` CLI.
- **Quiet Precision UI (Web & Android)**: Monochrome Graphite (Dark) and Paper (Light) design system, `⌘K / Ctrl+K` Command Palette on Web, full bilingual (`zh` / `en`) live switching, and native fullscreen ComfyUI canvases across all platforms.
