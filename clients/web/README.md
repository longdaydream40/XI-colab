# EasyColab 网页端控制台

基于原生 HTML / CSS / JavaScript 构建的零打包依赖模糊玻璃前端，由控制端 `python -m comfy_backend serve` 同源托管。

## 直接使用（Tailscale 内网默认）

启动控制端服务后，在任意同一 Tailscale 组网设备（电脑、平板或手机）的浏览器中直接访问：

```text
http://100.126.201.48:8765/
```

首次进入后，在 **连接 · 授权 · 密钥** 页面填入 `uv run python -m comfy_backend pair` 生成的配对令牌即可连接。

## 安全与风格特性

- **双套高可读模糊玻璃配色**：实时切换「星曜曜石 · 高级感」与「蜜桃舒芙蕾 · 可爱感」，与 Android / Windows 端视觉一致，适配电脑宽屏、平板横屏与手机竖屏。
- **同源直连零 CORS 放宽**：控制端通过 `/` 和 `/web/{styles.css,app.js}` 同源提供界面与严格 CSP（无内联脚本、`frame-ancestors 'none'`），不引入 Cookie 或 CORS；未输入有效 Bearer 配对令牌无法读取任何状态或执行操作。
- **ComfyUI 工作台安全直连**：点击「在新标签页直连打开 ComfyUI」直接访问独立 `https://*.trycloudflare.com` 隧道，不经过控制机中转，密码不拼入 URL，不发送控制端令牌。
