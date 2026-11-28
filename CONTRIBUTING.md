# Contributing to XIcolab / 参与贡献

Thank you for your interest in contributing to **XIcolab**! / 感谢你对 **XIcolab** 的关注与贡献！

## Development Setup / 开发环境

| Component | Toolchain | Quick Check |
| --- | --- | --- |
| **Backend & Web Console** (`comfy_backend/`, `clients/web/`) | Python 3.12–3.14, [`uv`](https://docs.astral.sh/uv/), Node.js | `uv sync --locked --dev && uv run --locked pytest -q tests && uv run --locked ruff check comfy_backend tests && node --check clients/web/app.js` |
| **Windows Desktop** (`clients/windows/`) | .NET 10 SDK (Windows) | `dotnet run --project clients/windows/XIcolab.Desktop.Tests/XIcolab.Desktop.Tests.csproj` |
| **Android App & SDK** (`clients/android/`) | JDK 21 + Android SDK (API 37) | `cd clients/android && ./gradlew testDebugUnitTest` |
| **Linux Installer** (`scripts/install-server.sh`) | Bash | `bash -n scripts/install-server.sh` |

## Guidelines / 提交规范

1. **Privacy & Security First / 隐私与安全优先**
   - Never commit personal OAuth client JSONs, tokens, API keys, private IPs, or personal endpoints.
   - Preserve strict CSP on `clients/web/` (no inline scripts/styles, no `innerHTML`, no external CDN dependencies).
   - Keep `comfy_backend` and native local engines (`clients/windows/.../LocalEngine`, `clients/android/.../local`) aligned on security checks (path traversal, SSRF, `constraints.txt`, opt-in `--dev-mode`).
2. **Bilingual Parity / 双语同步**
   - Keep user-facing UI strings synchronized 1:1 between Simplified Chinese (`zh`) and English (`en`).
3. **Testing & Linting / 测试与代码检查**
   - Ensure `pytest`, `ruff`, `node --check`, `bash -n`, and relevant client unit tests pass before opening a PR.
   - If you update `pyproject.toml`, run `uv lock` so `uv.lock` stays in sync for `uv sync --locked`.
4. **Pull Request Workflow / PR 流程**
   - Fork the repository and create a focused feature/fix branch from `main`.
   - Use clear commit messages (e.g., `feat(web): ...`, `fix(android): ...`, `docs: ...`).
   - Fill out the PR template and ensure all GitHub Actions checks pass.

## License / 开源协议

By contributing to XIcolab, you agree that your contributions will be licensed under the [GNU General Public License v3.0 (GPL-3.0)](LICENSE).
