# XIcolab Windows 客户端

面向 Windows 10 / 11 x64，提供深色与浅色毛玻璃主题、中英文即时切换、多卡实例控制台、CPU 无卡下载模式、一键 Civitai / Hugging Face 模型下载以及 ComfyUI 全屏画布。内嵌画布依赖 Microsoft Edge WebView2 运行库，缺少时可改用系统浏览器。

## 运行与打包

在仓库根目录使用 .NET 10 SDK：

```powershell
dotnet run --project clients/windows/XIcolab.Desktop.Tests/XIcolab.Desktop.Tests.csproj
dotnet run --project clients/windows/XIcolab.Desktop/XIcolab.Desktop.csproj
dotnet publish clients/windows/XIcolab.Desktop/XIcolab.Desktop.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:DebugType=None
```

单文件发布会内置 .NET 运行时，无需独立安装 .NET，但不会捆绑 WebView2 运行库。发布时只需分发生成的 `XIcolab.exe`。

使用前请先按[控制端部署说明](../../docs/backend/README.md)启动服务。模型下载规则见[接口文档](../../docs/backend/API.zh-CN.md#下载)。
