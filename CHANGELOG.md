# Changelog

All notable changes to **XIcolab** are documented in this file.

## [1.3.0] - 2026-11-29

Initial public open-source release under **GNU GPL v3.0**.

### Highlights
- **Multi-Instance Google Colab Orchestration**: Launch and switch between up to 5 concurrent `CPU`, `T4`, `L4`, `G4`, `A100`, or `H100` runtimes (with optional High RAM, HTTP 503 auto-retry, orphan reconciliation, proxy WebSocket keep-alive, and graceful rclone VFS flush on stop).
- **Serverless Dual-Mode Clients (Windows EXE & Android APK)**: Built-in native zero-Python controller engines with one-click switching between **Local Direct Mode** and **Remote Server Mode**, backed by Windows DPAPI and Android Keystore (AES-256-GCM) plus Android foreground keep-alive service.
- **Declarative ComfyUI Plugin Protocol (`xicolab-plugin.json` v1)**: One-click repository preview and deployment from GitHub, GitLab, or Hugging Face with automatic Drive folder creation, workflow/input syncing, duplicate weight detection, temporary CPU download orchestration, constraint-pinned node setup, and multi-plugin conflict checks.
- **Live ComfyUI Hot-Reload API (Plan B)**: Control endpoints under `/v1/comfy/*` for GPU-preserving restarts, live log tailing, safe custom-node file sync, constraint-protected runtime `pip` installs, ComfyUI HTTP API proxying, opt-in `--dev-mode` core sync, plus a reserved `skills/` directory for AI Agent Skills.
- **One-Line Cross-Distro Linux Server Installer**: `scripts/install-server.sh` supporting `root`, `sudo`, and non-root users with 3-tier daemon persistence (`systemd` → `systemd --user` → `setsid/nohup`) and `xicolab-ctl` CLI.
- **Quiet Precision UI (Web & Android)**: Monochrome Graphite (Dark) and Paper (Light) design system, `⌘K / Ctrl+K` Command Palette on Web, full bilingual (`zh` / `en`) live switching, and native fullscreen ComfyUI canvases across all platforms.
