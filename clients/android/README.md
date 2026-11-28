# XIcolab Android 客户端

面向 Android 8.0+（API 26+），基于 Jetpack Compose 与 Material 3 构建，提供 **本机直连（免服务器）/ 远程控制端双模式切换**、Quiet Precision（深色 · 石墨 / 浅色 · 纸白）双主题、中英文即时切换、多卡实例管理、CPU 无卡下载模式、一键模型下载、插件中心以及沉浸式全屏 ComfyUI 画布。

## 双模式说明

- **本机直连（免服务器）**：内置纯 Kotlin 原生控制引擎与 `LocalControlForegroundService` 前台保活服务（维持 Colab WebSocket 心跳与每小时 Drive 短期令牌续签），无需外部服务器或 Python。在 **设置与日志 → 运行模式** 切换为「本机直连」，选择或粘贴你的 Google Drive 桌面端 OAuth JSON（由 Android Keystore AES-256-GCM 加密保存），即可在手机上直接完成授权、开卡与 ComfyUI 创作。
- **远程控制端**：连接你部署在 Linux / WSL2 / Tailscale / 公网 HTTPS 的 `comfy_backend` 服务。

## 目录结构

```text
clients/android/
├── app/                   # Jetpack Compose 主应用（UI / ViewModel / Keystore 加密 / local 本机直连引擎 / 单元测试）
├── sdk/                   # 纯 Java 轻量化控制端客户端库（xi.xicolab.XIcolabClient + verify.sh）
├── gradle/                # Gradle Wrapper 配置
├── build.gradle.kts
├── settings.gradle.kts
└── gradlew / gradlew.bat
```

## 测试与构建

在仓库根目录执行（需 JDK 17/21 与 Android SDK）：

```bash
# 运行 Android 单元测试
cd clients/android && ./gradlew testDebugUnitTest && cd ../..

# 编译并签名 Release APK（输出至仓库根目录 XIcolab-Android.apk）
bash scripts/build-android-apk.sh

# 编译并通过 adb 安装到已连接设备
bash scripts/install-android-apk.sh

# 单独校验纯 Java SDK 的 JAR 与 DEX
bash clients/android/sdk/verify.sh /tmp/xicolab-android-sdk
```

> 首次本地构建 Release APK 时，会自动在 gitignored 的 `clients/android/.signing/` 目录下生成签名密钥。使用前请先按[控制端部署说明](../../docs/backend/README.md)启动控制端服务。
