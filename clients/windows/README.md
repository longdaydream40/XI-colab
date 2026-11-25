# XIcolab Windows 客户端

面向 Windows 10 / 11 x64。提供深色与浅色主题，宽窗口双列、窄窗口单列。配对令牌保存在当前 Windows 账户的加密设置中。内嵌画布依赖 Microsoft Edge WebView2 运行库，缺少时可改用系统浏览器。

## 运行与打包

在仓库根目录使用 .NET 10 开发工具包：

```powershell
dotnet run --project clients/windows/EasyColab.Desktop.Tests/EasyColab.Desktop.Tests.csproj
dotnet run --project clients/windows/EasyColab.Desktop/EasyColab.Desktop.csproj
dotnet publish clients/windows/EasyColab.Desktop/EasyColab.Desktop.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:DebugType=None
```

单文件发布会压缩内置的 .NET 运行时，不需要独立安装 .NET，但不会捆绑 WebView2 浏览器运行库。`publish` 目录中的 XML 文件是开发文档，发布只需 `.exe`。

使用客户端前，先按[控制端部署说明](../../docs/backend/README.md)启动服务。模型下载的文件类型、文件名和默认行为见[接口文档](../../docs/backend/API.zh-CN.md#下载)。
