## Summary / 变更摘要

<!-- Describe what this PR changes and why. -->

## Scope / 涉及模块

- [ ] Backend / Worker (`comfy_backend/`)
- [ ] Web Console (`clients/web/`)
- [ ] Windows Client (`clients/windows/`)
- [ ] Android Client (`clients/android/`)
- [ ] Plugin Protocol / Docs / Scripts

## Verification / 验证清单

- [ ] `uv run --locked pytest -q tests` & `uv run --locked ruff check comfy_backend tests`
- [ ] `node --check clients/web/app.js` & `bash -n scripts/install-server.sh`
- [ ] Windows tests (`dotnet run --project clients/windows/XIcolab.Desktop.Tests/XIcolab.Desktop.Tests.csproj`) (if applicable)
- [ ] Android tests (`cd clients/android && ./gradlew testDebugUnitTest`) (if applicable)
- [ ] No personal secrets, tokens, or private IPs included
- [ ] Bilingual UI (`zh` / `en`) and docs updated (if applicable)
