# XIcolab 网页端控制台

基于原生 HTML / CSS / JavaScript 构建的零打包依赖前端，内置 **秋池手帐（Autumn Pond Techo，默认）**、**深色（石墨）** 与 **浅色（纸白）** 三套外观主题，由控制端 `python -m comfy_backend serve` 同源托管，与 Android / Windows 客户端功能保持一致。

## 直接使用

启动控制端服务后，在浏览器中直接打开控制端地址即可使用，无需额外构建或安装：

- **本机访问**：`http://127.0.0.1:8765/`
- **Tailscale / 局域网访问**：`http://<你的Tailscale或局域网IP>:8765/`
- **公网反向代理**：`https://<你的域名>/`

首次进入后，在 **设置与授权** 页面填入 `uv run python -m comfy_backend pair` 生成的配对令牌即可连接。

## 核心特性

- **与安卓 / Windows 端 1:1 对齐**：秋池手帐（默认）/ 深色（石墨）/ 浅色（纸白）三套主题、中英文即时切换、`⌘K / Ctrl+K` 命令面板、多卡实例切换栏、CPU 无卡下载模式、标准 ComfyUI 快捷目录模板、一键粘贴 Civitai / Hugging Face 模型下载、插件中心一键仓库部署、热重载开发台与全屏 ComfyUI 画布。
- **同源直连安全策略**：控制端通过 `/`、`/web/{styles.css,app.js}`、`/assets/xicolab.png` 与 `/assets/techo/{asset}`（秋池手帐水彩贴纸资源）同源托管，采用严格 CSP（无内联脚本、`frame-ancestors 'none'`、`frame-src https://*.trycloudflare.com`），不引入 Cookie 或 CORS。
