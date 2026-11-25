# XIcolab

<img src="assets/brand/xicolab.png" width="96" height="96" alt="XIcolab 头像">

**简体中文** · [English](README_EN.md)

用 Android 或 Windows 管理 Google Colab 上的 **ComfyUI**。在客户端选卡、看额度、指定 Google Drive 文件夹，开机后直接打开画布。关机释放的是 Colab 实例；已经写回网盘的模型、工作流和成品还在。

**[下载安卓安装包](https://github.com/longdaydream40/XI-colab/releases/download/1.1.2-comfyui.1/XIcolab-Android.apk)** · **[下载 Windows x64 单文件版](https://github.com/longdaydream40/XI-colab/releases/download/1.1.2-comfyui.1/XIcolab-Windows-x64.exe)** · [预览发行版](https://github.com/longdaydream40/XI-colab/releases/tag/1.1.2-comfyui.1)

## 三部分各做什么

| 在哪里运行 | 负责什么 |
| --- | --- |
| Android / Windows 客户端 | 配对、选卡、配置映射、发起下载、查看进度和额度、打开 ComfyUI。 |
| 你自己的 Linux 控制机 | 保存授权和设置，申请或释放实例，向云端发放短期网盘访问令牌。Android 和 Windows 可以共用同一台。 |
| Google Colab | 运行 ComfyUI、挂载指定的网盘目录，直接从 Hugging Face、Civitai 或下载链接获取模型。模型和画布流量不经控制机中转。 |

需要一台客户端能访问的 Linux 控制机，以及有可用计算单元的付费 Colab 账号。网盘和 Colab 可以用不同的 Google 账号。

## 第一次使用

### 1. 安装客户端

- **Android 8.0 或更新版本**：下载上面的签名安装包。装客户端不会自动启动控制机上的服务。
- **Windows 10 / 11 x64**：下载单文件 `.exe` 后直接运行。不用另装 .NET；要使用内嵌画布，系统仍需 Microsoft Edge WebView2 运行库。自行编译见[Windows 运行说明](clients/windows/README.md)。

### 2. 在 Linux 上启动控制端

需要 Python 3.12–3.14 和 `uv`。在自己的 Google Cloud 项目启用 Google Drive 接口，创建一个「桌面应用」开放授权客户端，也就是 OAuth 2.0 客户端，将下载的配置保存为 `~/.config/easycolab/drive-client.json`；不要提交到仓库。用个人 Gmail 且项目处于测试状态时，受众要允许外部账号，并把对应账号加入测试用户。

```bash
git clone https://github.com/longdaydream40/XI-colab.git
cd XI-colab
uv sync --locked
uv run python -m comfy_backend pair
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/easycolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

`pair` 只在首次部署时运行；再次执行会替换现有配对令牌。客户端默认地址是 `http://100.126.201.48:8765`，对应本项目现用的 Tailscale 控制机。换一台机器时按[后端部署说明](docs/backend/README.md)配置监听地址与加密连接，再改客户端地址。不要把控制接口直接公开到公网。

Colab 需要能通过加密网页地址访问控制机的令牌中转器，Token Broker。开机前在控制机安装 `cloudflared` 供程序创建临时隧道，或按[部署说明](docs/backend/README.md)配置固定入口。**客户端能配对，不等于 Colab 已经能连到令牌中转器。**

### 3. 配对、授权、选目录、开机

1. 客户端输入控制端地址和配对令牌。第一次按提示先授权 **Google Drive**，再授权 **Colab**。桌面型 Drive 授权链接要在控制机浏览器打开，或通过本地端口转发访问控制机的回调；直接在手机浏览器里点会回到手机自己的 `127.0.0.1`。第二步 Colab 在 Google 页面显示一次性授权码，把它交回客户端即可。绑定后其他端只要配对同一台控制机，不必再登录 Google。
2. 在「目录映射」设置网盘文件夹。`logs` 必须已存在且可写；`loras`、`diffusion_models`、`workflows`、`output` 等按需添加。选的已经是目标文件夹时，相对路径留空。需要恢复自己的 Krea 2 环境，可参考 [Krea 2 映射模板](docs/backend/krea2-mappings.example.json)。
3. **保存映射 → 预检 → 选卡 → 开机**。可选 T4、L4、G4、A100、H100，是否能分配以账号额度和 Colab 当时的资源为准。启动前会核对网盘权限与所需文件，启动后再检查实际挂载；预检通过不代表云端机器已经开好。
4. 等状态变成「运行中」，再打开 ComfyUI。后台默认空闲 30 分钟后释放实例，刷新状态不会重置计时。手动停止后，以控制端确认实例已释放为准；如果显示写回未确认，不要假定成品已保存到网盘。

## 多端共用与数据存放

- **已保存的目录映射和下载密钥**由控制端共享。另一端刷新能看到新映射；下载密钥只显示配置状态，不显示明文。映射草稿不同步，保存会替换整份配置，实例活动期间不能改映射。
- **模型和输出**按映射访问 Google Drive，不是把整个网盘复制到控制机。模型下载由 Colab 直写网盘，目标目录必须可写。要保留图片或视频，工作流必须写到映射的输出目录；画布预览不会自动保存。
- **授权**：Google 刷新令牌留在控制机，云端挂载只拿短期 Drive 访问令牌。目录映射不是 Google 权限隔离；只安装可信的 ComfyUI 节点，不分享配对令牌或工作台密码。状态与反馈可归档到指定网盘目录。

## 预览版说明

- 两端统一使用「深色 / 浅色」主题。安卓内嵌画布可调用文件选择器；如画布无法内嵌打开，可切到系统浏览器。
- 下载时选文件类型只需填基本文件名，自动补后缀；文件名留空沿用来源，其他可选项按默认值。缺少下载来源或无法辨认文件时会提示。使用完整默认行为需更新控制端。
- 发行包已验签，Android 和后端测试通过，Windows 已交叉编译。现用控制机已验证 Google Drive 目录和 Colab 额度可读；预览包未做安卓真机出图验收。
- `app.py`、`EasyColab_Server.ipynb`、`windows_app/`、`macos_app/`、`ios_app/` 和原 Windows 自动构建文件是上游多模型版保留内容，**不属于 XI-colab 的启动流程**。

[后端部署与授权](docs/backend/README.md) · [应用程序编程接口（API）](docs/backend/API.zh-CN.md) · [许可证：Apache 2.0](LICENSE)

本项目基于 [EasyColab](https://github.com/wy51ai/easycolab)，与 Google 或 ComfyUI 官方无隶属关系。使用 Colab 时请遵守其[运行时规则](https://research.google.com/colaboratory/faq.html)。
