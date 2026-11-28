# XIcolab Agent Skills（预留目录）

本目录预留用于存放与 AI Coding Agent（如 Antigravity / Claude Code / Codex / Cursor 等）集成的 ComfyUI 协同开发技能包（`SKILL.md` 及配套脚本）。

控制端已就绪对应的运行期热开发接口（参见 [API 文档](../docs/backend/API.zh-CN.md)）：

- `POST /v1/comfy/restart` — 不释放 GPU 实例，热重启云端 ComfyUI 进程
- `GET /v1/comfy/logs` — 拉取 `comfyui.log` / `plugin_deps` / `startup` 日志尾部
- `POST /v1/comfy/nodes/{node_name}/sync` — 安全同步/修改自定义节点代码与配置文件（可选自动热重启）
- `POST /v1/comfy/pip` — 在 `constraints.txt` 保护下热安装依赖包
- `POST /v1/comfy/proxy` — 代理调用 ComfyUI 原生 API（`/object_info`、`/models`、`/prompt`、`/history`、`/api/userdata/...`）
- `POST /v1/comfy/core/sync` — 修改 ComfyUI 核心源码（默认关闭，需 `--dev-mode` 显式开启）

> 本目录当前为空占位，后续可直接在此目录按 `<skill-name>/SKILL.md` 规范添加自定义技能。
