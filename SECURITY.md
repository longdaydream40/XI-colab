# Security Policy / 安全政策

## Supported Versions / 支持的版本

| Version | Supported |
| --- | --- |
| `1.4.x` | :white_check_mark: Yes |
| `1.3.x` | :warning: Critical security fixes only (upgrade to `1.4.x` recommended) |
| `< 1.3.0` | :x: No |

## Security Architecture Summary / 核心安全边界

XIcolab is designed around strict credential and network isolation:

- **Zero Long-Lived Cloud Credentials**: Google Drive and Colab OAuth `refresh_token` grants never leave your controller host (or local device keystore/DPAPI in Local Direct Mode). Colab cloud runtimes only receive auto-renewed 1-hour Drive `access_token` leases that are destroyed upon release.
- **Network Origin Policy**: Cleartext HTTP is strictly limited to loopback (`127.0.0.1` / `localhost`), Tailscale CGNAT (`100.64.0.0/10`), and private RFC1918 LAN ranges. All public hosts require HTTPS/TLS.
- **Per-Instance Canvas Isolation**: Each GPU runtime runs an isolated `nginx` reverse proxy with a random 36-character password over an ephemeral HTTPS tunnel. Controller pairing tokens are never exposed to ComfyUI.
- **Client Token Storage & Web `sessionStorage` Trade-off**: Native clients store pairing tokens using OS-backed encryption (Windows DPAPI `CurrentUser`; Android Keystore `AES-256-GCM`). The same-origin Web Console enforces a strict CSP (`script-src 'self'`, `frame-ancestors 'none'`) and keeps the pairing token in tab-scoped `sessionStorage` so it clears automatically when the tab closes. Because `sessionStorage` remains readable to same-origin scripts and privileged browser extensions, avoid untrusted extensions on the console origin and prefer the native Windows/Android clients when OS-backed key storage is required.
- **Plugin & Hot-Reload Safety**: Declarative plugins (`xicolab-plugin.json`) cannot execute `install.py` or arbitrary shell scripts; all `pip` installs enforce `--constraint constraints.txt` and protect core GPU packages; file sync enforces relative-path traversal guards and blocks `.git` tampering; core ComfyUI source sync is disabled (`403`) unless `--dev-mode` is explicitly enabled.

## Reporting a Vulnerability / 报告安全漏洞

**Please do NOT report security vulnerabilities via public GitHub Issues.**

If you discover a security vulnerability (such as OAuth/token leakage, SSRF, path traversal, auth bypass, or command injection), please report it privately using:

- **GitHub Private Vulnerability Reporting**: open a draft advisory at `https://github.com/longdaydream40/XI-colab/security/advisories/new`.

Please include:
1. A clear description of the vulnerability and affected component (`comfy_backend`, `clients/web`, `clients/windows`, `clients/android`, or `scripts/install-server.sh`).
2. Steps to reproduce or a minimal proof of concept.
3. Suggested impact and potential remediation (if any).

We will acknowledge receipt within 72 hours and coordinate a fix before public disclosure.
