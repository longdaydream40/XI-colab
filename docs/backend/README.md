# EasyColab · ComfyUI 后端

这一分支新增一套独立的 ComfyUI 后端，不运行原版 `app.py` 的多模型服务，也不依赖原版桌面界面。旧版代码留着当参考；本分支的入口是 `python -m comfy_backend`。没有新增界面。

- [前端接口](API.zh-CN.md)：服务地址、授权顺序、接口字段、两端如何直接打开 ComfyUI。
- [Krea 2 映射模板](krea2-mappings.example.json)：填入自己的 Google Drive 文件夹 ID，再通过接口提交。

## 启动本机服务

控制服务运行在 Linux，优先使用 `uv` 和 Python 3.12–3.14。Windows 和 Android 运行的是连接库，不需要安装 Colab 命令行程序。

```bash
uv sync --locked
uv run python -m comfy_backend pair
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/easycolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

- `pair` 只在私有终端执行。它生成或接受一枚配对令牌，写在权限为 `0700` 的用户状态目录，文件权限为 `0600`。令牌填入客户端，不写进项目、聊天或打包产物。默认状态目录：`~/.local/state/easycolab-comfy/`，可用 `--state` 改。
- 控制应用程序编程接口，Application Programming Interface（API），默认只监听本机 Tailscale 地址 `100.126.201.48:8765`。这段普通 HTTP 数据由 Tailscale 加密传输；只允许你信任的组网设备访问该端口。不要把它映射到公网或局域网。开发测试可加 `--host 127.0.0.1`；如配置其他绑定地址，必须配 `--tls-cert`、`--tls-key` 并自行限制访问范围。客户端使用系统信任的证书，不跳过证书检查。
- 本机回调 `127.0.0.1:8767` 只处理 Drive 授权。桌面型 Google OAuth 客户端的授权页面须在控制机浏览器打开；如果是在另一台电脑的浏览器打开，可以先在该电脑通过已有安全外壳协议，Secure Shell（SSH），连接做 `-L 8767:127.0.0.1:8767`，不要把回调指向 Tailscale 数字地址。Android 远程登录可用下文的 Web 客户端回调；也可先在控制机完成一次配对授权，两端共享服务状态。
- 令牌中转器，Token Broker，单独监听 `127.0.0.1:8766`。Colab 公网实例不能直接访问这个回环地址或本机的 Tailscale 地址，所以需要一个加密超文本传输协议，Hypertext Transfer Protocol Secure（HTTPS）入口。
  - 推荐：用自己的 HTTPS 域名反代到 `127.0.0.1:8766`，设置 `--broker-public-url https://你的域名`。只公开 `POST /token`，不要把整个管理接口公开。
  - 测试：安装官方 `cloudflared`，或传它的绝对路径 `--cloudflared`；未指定固定入口时，后端只在开机前创建临时隧道，先验证 `/token` 能正确拒绝假租约，再申请 Colab。隧道断开或重启后地址会变，不用它长期托管。

## 为什么一次登录分两步

用户只走一次引导，但 Google 分别签发两份开放授权 2.0，Open Authorization 2.0（OAuth 2.0）。这样才能让云端只获取短期 Drive 令牌，不把能开机或调用 Google Cloud 的授权发送出去。云端配置里的 `refresh_token` 是本项目给该次运行签发的随机租约，不是 Google 刷新令牌。关机后停止续发，已发出的 Google 访问令牌在其本来有效期内仍有效。两个步骤可以分别选择存工作流的账号、买 Colab 额度的账号。

1. **Drive**：在你自己的 Google Cloud 项目启用 Google Drive API，创建 OAuth 客户端并配置同意页面，下载 JSON 到控制机上面的路径。选择桌面型即可在本机回环回调；供手机浏览器使用时选 Web 应用型，配置精确的 HTTPS 回调，例如 `https://auth.example.com/google/callback`，反向代理**仅**此路径到控制服务。不要拿 Colab 命令行的公共客户端来做这个项目的 Drive 客户端。
2. **Colab**：使用固定 `google-colab-cli==0.8.0` 内置客户端的官方远程授权流程；系统浏览器会在 Google 页面显示一次性代码，交给当前登录流程。应用不会收集 Google 密码。若 Google 拒绝权限，不自动改用页面 Cookie 或其他账号。

任意现有文件夹的读写需要 Drive 的受限授权 `https://www.googleapis.com/auth/drive`；`drive.file` 看不到任意现有模型。Google 对外部测试项目可能只给七天刷新期限，对公开发布的应用有额外验证要求。**文件夹 ID 和只读挂载只是使用范围，不是 Google 权限隔离。** Worker 内可执行代码仍可能读取短期 Drive 令牌，因此仅恢复自己核验过的 ComfyUI 包和节点，最好用独立网盘账号。两类 Google 刷新令牌、下载密钥和配对令牌都只在控制机的私有状态目录；下载时相应站点密钥只发给当前 worker 的受保护接口，不写入启动包、归档或 Git。

## 操作和验收

1. 登录后用 `GET /v1/drive/folders` 取真实文件夹 ID，把需要的模型分类、工作流、输入输出和日志目录写入映射。`logs` 是必填的已存在目录；如果模型目录只可读，仍可运行，但不能把下载写进去。
2. 点「预检」得到十分钟有效的检查编号。开机后台会再查权限和文件，读取 Google 给出的**账号级**计算单元余额与每小时用量。只有余额为正、网盘检查和令牌入口都通过才申请选中的卡。选卡不是库存承诺，不悄悄换卡，也不会释放其他应用的实例。
3. 云端验证实际硬件、用户空间文件系统，Filesystem in Userspace（FUSE），和真实挂载，再恢复 ComfyUI。主程序、依赖、数据库、临时预览在实例本地；模型从指定挂载路径读取。设置 `workflows`、`input`、`output` 后它们在网盘保留。工作流若只有 PreviewImage，并不会把图片保存到 `output`。
4. `bundle` 可选。无 bundle 时用固定的 ComfyUI v0.42.0，没把 Krea 2 自定义节点偷偷装上。有 bundle 时把交接里的 `ComfyUI-Colab.tar.gz` 和 `colab-requirements.txt` 放同一目录，提供两份校验值；虚拟环境继承 Colab 的 PyTorch，再用约束安装依赖。运行中还会检查你指定的节点与需要的模型文件。可用 [Krea 2 模板](krea2-mappings.example.json)，其中 `XIKrea2FolderIdReplaceMe` 是占位符，`logs`、`output`、`input` 必须按需要先建好文件夹；不持久化输入时可删 `input` 一项。模板不放私有 LoRA 文件名，按你的交接清单填写 `required_models.loras` 即可让预检逐个核对。初次运行不复制整个模型库到本机。
5. 返回的工作台是 Colab 上独立的临时 HTTPS 链接。通过 HTTP 基本认证，HTTP Basic Authentication，要求运行时随机生成的账号密码；前端网站、图片、WebSocket 和下载流量都不从本机的控制接口转发。公网链接仍需要强密码，不要分享；临时隧道没有可用性承诺。免费 Colab 不能拿独立网页替代笔记本作为主界面，本项目在申请前检查付费余额，不实现规避其限制的保活。
6. 工作台队列、最近成图、模型下载任务影响空闲计时。只刷新手机状态不延长计费。手动关机、空闲关机尽量等 Drive 缓存写回；达到写回等待上限仍未确认时会显示 `flush: unconfirmed`，优先避免继续计费。控制服务只回收它自己创建的实例；不确定是否申请成功时，用保存的该次申请标识查询。崩溃后重启优先回收旧实例，不复用失效的临时隧道。
7. 状态事件和反馈以 `logs/YYYY-MM-DD/HH/<session-id>/` 按协调世界时，Coordinated Universal Time（UTC），分目录归档。非会话反馈放 `general`。归档临时失败时会存在本机队列里重试。归档不包含管理凭据或工作台密码，也不是备份整个 ComfyUI 的系统日志。

## 开发验证

```bash
uv sync --locked
uv run --locked pytest -q
uv run --locked ruff check comfy_backend backend_tests
bash clients/android/verify.sh /tmp/easycolab-android-client
dotnet build clients/windows/EasyColab.Client.csproj
```

本地测试的 Google、真实余额和 Colab 申请都是测试替身，不动账号、不分配显卡。安装 rclone、nginx 与 OpenSSL 后，测试额外用这些真实程序验证自定义刷新地址、流式下载、代理认证与 WebSocket 升级。可用 `JSON_JAR=/path/to/org.json.jar bash backend_tests/smoke_clients.sh` 让 Android 的 Java 网络代码和 Windows 的 .NET 库连同一台隔离测试服务；`CONTROL_TEST_HOST` 可改成本机 Tailscale 地址，`DOTNET` 可指定程序路径。要验生产，需要你在实际控制机完成 Google 授权，并明确允许开一台短时计费实例。只用小文件核对映射与网盘回读，再关机确认释放；不要拿模拟成功当线上通过。

依据：[Google Colab CLI v0.8.0](https://github.com/googlecolab/google-colab-cli/tree/v0.8.0)、[Colab 规则](https://research.google.com/colaboratory/faq.html)、[Drive 授权范围](https://developers.google.com/workspace/drive/api/guides/api-specific-auth)、[rclone Drive](https://rclone.org/drive/)、[ComfyUI v0.42.0 启动参数源码](https://raw.githubusercontent.com/Comfy-Org/ComfyUI/v0.42.0/comfy/cli_args.py)、[Cloudflare 临时隧道](https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/)。
