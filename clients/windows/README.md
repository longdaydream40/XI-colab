# EasyColab Windows 客户端（.NET 10 WPF + WebView2）

基于 `clients/windows/EasyColab.Client.csproj` 构建的原生 Windows 10/11 模糊玻璃前端，完整覆盖 [前端接入文档](../../docs/backend/API.zh-CN.md) 中的全部 `/v1/*` 控制接口。

## 核心特性

- **双套模糊玻璃配色（即时切换，高对比可读性优先）**：
  - **星曜曜石 · 高级感** (`ThemeObsidianLuxe.xaml`)：深邃午夜磨砂 + 香槟金高光 + 沉浸深色标题栏。
  - **蜜桃舒芙蕾 · 可爱感** (`ThemePeachSouffle.xaml`)：柔雾奶油白 + 樱桃粉点缀 + 梅果深墨高可读文字。
  - Windows 11 自动启用原生 DWM Acrylic 模糊背景与圆角窗口，同时叠加窗内柔雾光斑层，Windows 10/11 视觉一致。
- **桌面多尺寸自适应**：支持 `960×640` 至 `4K` 桌面分辨率，窗口较窄时侧边栏自动收窄；ComfyUI 画布支持一键全屏模式。
- **安全与接口契约**：
  - 配对令牌经 Windows **DPAPI (`DataProtectionScope.CurrentUser`)** 加密保存于 `%LOCALAPPDATA%\EasyColabComfy\settings.json`，绝不落明文、不拼 URL、不进日志。
  - ComfyUI 工作台通过 **WebView2** 直连加载，监听 `BasicAuthenticationRequested` 并严格校验目标主机与认证域 `"EasyColab ComfyUI"` 后才填充凭据，绝不忽略证书错误、绝不将控制令牌发送给 ComfyUI。
  - 不自动重试开机、下载与反馈请求；断网保留上次快照并标记控制端失联。

## 在 Windows（.NET 10 SDK）运行与测试

```powershell
# 运行模型与安全校验测试
dotnet run --project clients/windows/EasyColab.Desktop.Tests/EasyColab.Desktop.Tests.csproj

# 直接启动 WPF 桌面前端（需本机安装 WebView2 Runtime，Windows 11 默认自带）
dotnet run --project clients/windows/EasyColab.Desktop/EasyColab.Desktop.csproj

# 如需后续打包独立 exe（当前按需求暂不编译）
dotnet publish clients/windows/EasyColab.Desktop/EasyColab.Desktop.csproj -c Release -r win-x64 --self-contained false
```
