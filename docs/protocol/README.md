# XIcolab 插件协议规范 (`xicolab-plugin.json` v1)

XIcolab 插件协议允许作者将一套完整的 **ComfyUI 工作流、模型下载清单、自定义节点、节点配置文件、示例输入与运行期建议** 打包为一个标准化的公开代码仓库。用户在 XIcolab 任意客户端（Web / Windows / Android）粘贴仓库地址即可完成：

1. **安全预览与校验**：自动解析清单、识别未锁定提交版本的自定义节点、比对 Google Drive 中已存在的模型、检查缺失的网盘子目录与多插件冲突。
2. **一键下载部署**：自动在统一 Google Drive 根目录下补齐缺失子目录、将工作流同步至 `workflows/<plugin_id>/`，并在缺失模型时复用已有实例或自动拉起低成本 **CPU 无卡下载实例** 顺序高速写入 Google Drive（完成后自动释放临时实例）。
3. **开卡自动装配**：启动 GPU 实例时，Colab Worker 自动按所有已启用插件安装自定义节点、注入节点配置文件、合并 ComfyUI 默认设置、预热核心模型到本地 SSD 并校验必检节点。

---

## 1. 支持的导入地址格式

插件仓库根目录（或任意指定子目录）下放置名为 `xicolab-plugin.json` 的 UTF-8 JSON 文件即可。支持以下公开 HTTPS 地址：

| 托管平台 | 示例地址 | 解析规则 |
| --- | --- | --- |
| **GitHub 仓库根** | `https://github.com/owner/repo` | 自动识别默认分支并读取根目录 `xicolab-plugin.json` |
| **GitHub 分支 / Tag / 子目录** | `https://github.com/owner/repo/tree/v1.0/packs/flux` | 读取指定分支/Tag 及子目录下的 `xicolab-plugin.json` |
| **GitHub 文件直链** | `https://github.com/owner/repo/blob/main/xicolab-plugin.json` | 转换为 `raw.githubusercontent.com` 读取 |
| **GitLab 仓库 / 子目录** | `https://gitlab.com/group/repo` 或 `/-/tree/main/pack` | 读取对应 `/-/raw/` 路径 |
| **Hugging Face 仓库 / 子目录** | `https://huggingface.co/owner/repo` 或 `/tree/main/pack` | 读取 `/resolve/<ref>/...` 路径 |
| **清单 HTTPS 直链** | `https://example.com/packs/demo/xicolab-plugin.json` | 直接读取该 JSON，相对路径以清单所在目录为基准 |

> 所有外部下载与读取请求均仅允许公开 **HTTPS（443 端口）**，并经过防 SSRF 公网 IP 校验。

---

## 2. 完整清单结构 (`schema_version: 1`)

JSON Schema 见 [xicolab-plugin.schema.json](xicolab-plugin.schema.json)，完整示例见 [examples/sample-plugin/](examples/sample-plugin/xicolab-plugin.json)。

```json
{
  "$schema": "https://raw.githubusercontent.com/longdaydream40/XI-colab/main/docs/protocol/xicolab-plugin.schema.json",
  "schema_version": 1,
  "id": "starter-txt2img-pack",
  "name": "Starter ComfyUI Workflow Pack",
  "version": "1.0.0",
  "description": "开箱即用的标准文生图工作流、自定义节点与模型清单示例。",
  "author": "XIcolab Community",
  "homepage": "https://github.com/example/starter-pack",
  "tags": ["txt2img", "starter"],
  "runtime": {
    "recommended_gpu": "L4",
    "high_memory": false,
    "min_vram_gb": 16,
    "comfy_commit": null,
    "extra_pip": [],
    "required_nodes": ["KSampler", "CheckpointLoaderSimple", "VAEDecode"],
    "comfy_settings": {
      "Comfy.Graph.LinkMarkers": 2
    }
  },
  "workflows": [
    {
      "path": "workflows/starter_txt2img.json",
      "name": "Starter Text-to-Image",
      "description": "基础文生图工作流"
    }
  ],
  "sample_inputs": [],
  "custom_nodes": [
    {
      "name": "ComfyUI-Example-Node",
      "repo": "https://github.com/example/ComfyUI-Example-Node.git",
      "commit": "0123456789abcdef0123456789abcdef01234567",
      "ref": null,
      "install_requirements": true,
      "requirements_file": "requirements.txt",
      "pip": [],
      "config_files": [
        {
          "source": "configs/node_preset.json",
          "target": "config.json"
        }
      ],
      "inline_config": {}
    }
  ],
  "models": [
    {
      "id": "main-vae",
      "name": "Standard VAE",
      "target": "vae",
      "source": "huggingface",
      "repo_id": "owner/model-repo",
      "revision": "main",
      "repo_file": "vae/ae.safetensors",
      "filename": "ae.safetensors",
      "file_format": "safetensors",
      "sha256": null,
      "required": true,
      "preload": true,
      "notes": "可选说明，例如需要 Hugging Face Token"
    }
  ]
}
```

---

## 3. 字段详解

### 顶层元数据
| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `schema_version` | `integer` | 是 | 固定为 `1` |
| `id` | `string` | 是 | 插件唯一标识，正则 `^[a-z0-9][a-z0-9_-]{1,47}$`，也作为网盘工作流子目录名 `workflows/<id>/` |
| `name` | `string` | 是 | 插件显示名称（1–100 字符） |
| `version` | `string` | 是 | 版本号，推荐语义化版本如 `1.0.0` |
| `description` | `string` | 否 | 插件简介（最多 600 字符） |
| `author` | `string` | 否 | 作者名称 |
| `homepage` | `string` | 否 | 项目主页 HTTPS 链接 |
| `tags` | `string[]` | 否 | 标签列表（最多 12 个） |

### `runtime`（运行期配置，可选）
| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `recommended_gpu` | `string` | 推荐显卡规格：`T4` / `L4` / `G4` / `A100` / `H100` |
| `high_memory` | `boolean` | 是否建议开启大内存模式 |
| `min_vram_gb` | `integer` | 建议最低显存（GB） |
| `comfy_commit` | `string \| null` | 可选 40 位 ComfyUI Git Commit SHA（未启用 `bundle` 时生效；多插件声明不同 `comfy_commit` 将在开卡前报冲突） |
| `extra_pip` | `string[]` | 额外 Python 依赖包列表（受 `constraints.txt` 保护，不破坏 Colab 的 PyTorch/CUDA） |
| `required_nodes` | `string[]` | 启动后通过 ComfyUI `/object_info` 校验必须加载成功的节点类名 |
| `comfy_settings` | `object` | 合并写入 `ComfyUI/user/default/comfy.settings.json` 的默认项（**仅补齐用户未设置的键，绝不覆盖用户已有偏好**） |

### `workflows`（工作流清单，可选）
每项声明仓库内一个 ComfyUI 工作流 JSON 文件：
- `path`（必填）：相对清单目录的路径，必须以 `.json` 结尾，单文件上限 4 MB。
- `name`（可选）：展示名称。
- `description`（可选）：说明。
- `filename`（可选）：写入网盘 `workflows/<plugin_id>/` 时使用的文件名（默认取 `path` 的文件名）。

### `sample_inputs`（示例输入素材，可选）
每项声明仓库内一个小体积示例文件（如参考图/遮罩），部署时同步到 `input/<plugin_id>/`：
- `path`（必填）：相对路径，支持 `.png` / `.jpg` / `.jpeg` / `.webp` / `.wav` / `.mp3` / `.mp4` / `.txt` / `.json`，单文件上限 10 MB。
- `filename`（可选）：保存文件名。

### `custom_nodes`（自定义节点清单，可选）
| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `name` | `string` | 必填，克隆到 `ComfyUI/custom_nodes/<name>` 的目录名（仅字母数字与 `._-`） |
| `repo` | `string` | 必填，公开 HTTPS Git 仓库地址 |
| `commit` | `string \| null` | **强烈推荐**：40 位小写十六进制 Commit SHA。未提供 40 位 SHA 时，客户端导入预览会高亮显示安全提醒 |
| `ref` | `string \| null` | 可选分支或 Tag 名（当未锁定 `commit` 时使用） |
| `install_requirements` | `boolean` | 默认 `true`；若节点仓库存在 `requirements_file`，通过受控 `uv pip install --constraint constraints.txt` 安装 |
| `requirements_file` | `string` | 默认 `"requirements.txt"`，安全相对路径 |
| `pip` | `string[]` | 该节点额外需要的 Python 包名（禁止传 `-e` / `--index-url` 等 pip CLI 选项） |
| `config_files` | `array` | 从插件仓库复制配置文件到节点目录（最多 20 项，单文件上限 256 KB），每项含 `source`（仓库相对路径）与 `target`（节点内相对路径，仅允许 `.json`/`.yaml`/`.yml`/`.toml`/`.ini`/`.cfg`/`.txt`） |
| `inline_config` | `object` | 内联配置文件映射（最多 10 项，单条序列化后上限 256 KB），键为节点内允许扩展名的安全相对路径，值同时支持 **纯文本 `string`**（按 UTF-8 原文写入，如 `.yaml`/`.toml`/`.ini`/`.txt`）与 **JSON `object` / 值**（自动按 JSON 序列化写入，如 `.json`） |

### `models`（模型清单，可选）
每项声明一个待下载到 Google Drive 的模型文件（最多 60 项）：
| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | `string` | 必填，插件内唯一模型标识 |
| `name` | `string` | 可选，人类可读名称 |
| `target` | `string` | 必填，ComfyUI 模型分类（严格匹配内置 29 种分类枚举，如 `checkpoints`、`diffusion_models`、`text_encoders`、`vae`、`loras`、`controlnet`、`upscale_models`、`ultralytics_bbox` 等，完整枚举见 `xicolab-plugin.schema.json`） |
| `source` | `string` | `auto`（默认）/ `civitai` / `huggingface` / `direct` |
| `url` | `string \| null` | `auto` / `direct` / `civitai` / `huggingface` 均可直接填公开 HTTPS 链接 |
| `repo_id` / `revision` / `repo_file` | `string` | `source: "huggingface"` 时使用 |
| `model_id` / `version_id` / `file_id` | `integer` | `source: "civitai"` 时使用 |
| `filename` | `string \| null` | 推荐明确填写保存文件名（含后缀），便于部署前在 Google Drive 精确去重并跳过已存在模型 |
| `file_format` | `string \| null` | `safetensors` / `gguf` / `pt` / `pth` / `ckpt` / `bin` / `onnx` / `sft` |
| `sha256` | `string \| null` | 可选 64 位小写 SHA-256 校验值 |
| `required` | `boolean` | 默认 `true`；设为 `false` 时用户可在导入部署界面的模型列表中取消勾选 |
| `preload` | `boolean` | 默认 `false`；设为 `true` 时 GPU 开机自动预热该模型至 Colab 本地 SSD |
| `notes` | `string` | 可选说明（例如提示需要 Civitai API Key 或 HF Token） |

---

## 4. 安全边界与约束

1. **禁止任意脚本执行**：Colab Worker 仅拉取节点源码并通过受控 `uv pip install --constraint constraints.txt` 安装依赖，**绝不执行** 节点仓库或插件仓库中的 `install.py`、`install.sh` 或任意 shell 命令。
2. **保护核心 CUDA 栈**：所有插件依赖安装均强制应用 `constraints.txt`（锁死 `torch`、`torchvision`、`torchaudio`、`triton`），防止单个节点破坏 Colab GPU 环境。
3. **未锁定 Commit 风险提示**：如果自定义节点未提供 40 位 Commit SHA，导入预览与插件列表中将显式展示警告标签，由用户确认后方才安装。
4. **配置文件白名单与路径防护**：节点配置文件仅允许纯文本配置后缀（禁止 `.py`/`.sh`/二进制），且严格校验相对路径禁止 `..` 穿越。
5. **模型去重与防覆盖**：部署前自动检查 Google Drive 目标目录已有文件名，已存在文件默认跳过；下载过程经过文件头魔数、SHA-256 与 Drive MD5 校验，永不静默覆盖同名文件。
6. **多插件冲突拦截**：开卡前自动检测多个已启用插件之间是否存在「同名节点指向不同仓库/版本」或「不同的 `comfy_commit`」，存在冲突时立即拒绝开卡并明确指出冲突插件，避免浪费 Colab 计算单元。
