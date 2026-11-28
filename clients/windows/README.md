# XIcolab Windows 客户端

面向 Windows 10 / 11 x64，提供 **本机直连（免服务器）/ 远程控制端双模式切换**、深色与浅色毛玻璃主题、中英文即时切换、多卡实例控制台、CPU 无卡下载模式、标准 ComfyUI 快捷目录模板、一键 Civitai / Hugging Face 模型下载、插件中心一键仓库部署以及 ComfyUI 全屏画布。内嵌画布依赖 Microsoft Edge WebView2 运行库，缺少时可改用系统浏览器。

## 双模式说明

- **本机直连（免服务器）**：内置原生 C# 控制引擎与回环 API 服务（`http://127.0.0.1:8765`），无需 Linux 服务器也无需安装 Python。在 **设置与授权 → 运行模式** 切换为「本机直连」，导入你的 Google Drive 桌面端 OAuth JSON（本机 Windows DPAPI 加密保存），即可直接完成两步 Google 授权、开卡与部署；同时支持一键复制本机回环地址与令牌，供本机 AI Agent / Skills 直接调用 `/v1/comfy/*` 热重载接口。
- **远程控制端**：连接你部署在 Linux / WSL2 / Tailscale / 公网 HTTPS 的 `comfy_backend` 服务（详见[控制端部署说明](../../docs/backend/README.md)）。

## 目录结构

```text
clients/windows/
├── XIcolab.Windows.sln         # .NET 10 解决方案
├── XIcolab.Client/             # 控制端 HTTP 客户端 SDK（含 /v1/comfy/* 热重载方法）
├── XIcolab.Desktop/            # WPF 桌面端主应用（WebView2 画布 + DPAPI 加密 + LocalEngine 本机直连引擎）
├── XIcolab.Desktop.Tests/      # 模型解析、安全守卫、双模式与插件协议单元测试
└── XIcolab.Smoke/              # 控制端联调冒烟程序
```

## 运行与打包

在仓库根目录使用 .NET 10 SDK：

```powershell
dotnet run --project clients/windows/XIcolab.Desktop.Tests/XIcolab.Desktop.Tests.csproj
dotnet run --project clients/windows/XIcolab.Desktop/XIcolab.Desktop.csproj
dotnet publish clients/windows/XIcolab.Desktop/XIcolab.Desktop.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:DebugType=None
```

单文件发布会内置 .NET 运行时，无需独立安装 .NET，但不会捆绑 WebView2 运行库。发布产物位于 `publish` 目录下的 `XIcolab.Desktop.exe`（CI 自动重命名为 `XIcolab-Windows-x64.exe`）。

使用前请先按[控制端部署说明](../../docs/backend/README.md)启动服务（支持 HTTPS 域名、Tailscale IP、局域网私有 IP 或本机 `127.0.0.1`）。模型下载规则见[接口文档](../../docs/backend/API.zh-CN.md#下载)。
