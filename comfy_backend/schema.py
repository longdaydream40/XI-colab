from typing import Annotated, Any, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, SecretStr, StringConstraints, field_validator

GPUS = ("CPU", "T4", "L4", "G4", "A100", "H100")
MODELS = frozenset(
    """checkpoints configs loras diffusion_models unet text_encoders clip clip_vision
    vae vae_approx controlnet embeddings style_models upscale_models hypernetworks gligen
    photomaker classifiers model_patches audio_encoders latent_upscale_models ultralytics
    ultralytics_bbox ultralytics_segm sam sams ipadapter pulid animatediff_models""".split()
)
DATA = frozenset({"input", "output", "workflows"})
WRITES = frozenset({"input", "output", "logs"})
KINDS = MODELS | DATA | {"logs", "bundle"}
FolderID = Annotated[str, StringConstraints(pattern=r"^[A-Za-z0-9_-]{8,160}$")]
Slug = Annotated[str, StringConstraints(pattern=r"^[a-z][a-z0-9_-]{0,39}$")]
Digest = Annotated[str, StringConstraints(pattern=r"^[0-9a-f]{64}$")]


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)


class Binding(Strict):
    folder_id: FolderID
    relative: str = Field(default="", max_length=700)

    @field_validator("relative")
    @classmethod
    def safe_relative(cls, value):
        if value and (
            any(c in value for c in "\\:$\r\n\x00")
            or any(not p or p in (".", "..") or p != p.strip() for p in value.split("/"))
        ):
            raise ValueError("use a relative folder path, without dot segments or interpolation")
        return value


class Mappings(Strict):
    folders: dict[str, Binding] = Field(max_length=50)
    bundle_sha256: Digest | None = None
    requirements_sha256: Digest | None = None
    required_nodes: list[str] = Field(default_factory=list, max_length=120)
    required_models: dict[str, list[str]] = Field(default_factory=dict, max_length=30)

    @field_validator("folders")
    @classmethod
    def known_kinds(cls, value):
        if set(value) - KINDS:
            raise ValueError("unknown mapping category")
        return value

    @field_validator("required_models")
    @classmethod
    def known_models(cls, value):
        for kind, names in value.items():
            if kind not in MODELS or len(names) > 80:
                raise ValueError("invalid required model category or count")
            for name in names:
                if (
                    not name
                    or len(name) > 300
                    or any(c in name for c in "\\:\r\n\x00")
                    or any(p in ("", ".", "..") for p in name.split("/"))
                ):
                    raise ValueError("invalid required model name")
        return value


class Start(Strict):
    gpu: Literal["CPU", "T4", "L4", "G4", "A100", "H100"]
    high_memory: bool = False
    idle_minutes: int = Field(default=30, ge=5, le=120)
    max_runtime_minutes: int = Field(default=240, ge=20, le=720)
    preflight_id: UUID | None = None


class Idle(Strict):
    minutes: int = Field(ge=5, le=120)


class Secrets(Strict):
    civitai_key: SecretStr | None = Field(default=None, max_length=1024)
    huggingface_token: SecretStr | None = Field(default=None, max_length=1024)


class Download(Strict):
    source: Literal["auto", "direct", "huggingface", "civitai"] = "auto"
    target: str
    session_id: UUID | None = None
    filename: Annotated[str, StringConstraints(pattern=r"^[\w][\w .()+,@-]{0,199}$")] | None = None
    file_format: Literal["safetensors", "gguf", "pt", "pth", "ckpt", "bin", "onnx", "sft"] | None = None
    sha256: Digest | None = None
    url: str | None = Field(default=None, max_length=4000)
    repo_id: str | None = Field(default=None, max_length=200)
    revision: str = Field(default="main", max_length=160)
    repo_file: str | None = Field(default=None, max_length=700)
    model_id: int | None = Field(default=None, gt=0)
    version_id: int | None = Field(default=None, gt=0)
    file_id: int | None = Field(default=None, gt=0)

    @field_validator("target")
    @classmethod
    def known_target(cls, value):
        if value not in MODELS:
            raise ValueError("model category required")
        return value


class Feedback(Strict):
    text: str = Field(min_length=1, max_length=8000)
    category: Slug = "general"


class PluginInspectRequest(Strict):
    url: str = Field(min_length=12, max_length=2000)


class PluginInstallRequest(Strict):
    url: str = Field(min_length=12, max_length=2000)
    enabled: bool = True
    auto_create_folders: bool = True
    root_folder_id: FolderID | None = None
    sync_workflows: bool = True


class PluginToggleRequest(Strict):
    enabled: bool


class PluginDeployRequest(Strict):
    model_ids: list[str] | None = Field(default=None, max_length=60)
    sync_workflows: bool = True
    auto_create_folders: bool = True
    root_folder_id: FolderID | None = None
    auto_launch_cpu: bool = True
    auto_release_cpu: bool = True
    session_id: UUID | None = None


class ComfyRestartRequest(Strict):
    timeout_seconds: int = Field(default=90, ge=15, le=240)


class ComfyFileSyncEntry(Strict):
    path: str = Field(min_length=1, max_length=260)
    content: str | None = Field(default=None, max_length=524_288)
    delete: bool = False

    @field_validator("path")
    @classmethod
    def check_relpath(cls, value: str) -> str:
        cleaned = value.strip()
        while cleaned.startswith("./"):
            cleaned = cleaned[2:]
        if (
            not cleaned
            or cleaned.startswith("/")
            or any(c in cleaned for c in "\\:\r\n\x00")
            or any(part in ("", ".", "..", ".git") or part != part.strip() for part in cleaned.split("/"))
        ):
            raise ValueError("path must be a safe relative path")
        return cleaned


class ComfyNodeSyncRequest(Strict):
    files: list[ComfyFileSyncEntry] = Field(min_length=1, max_length=50)
    restart: bool = False


class ComfyCoreSyncRequest(Strict):
    files: list[ComfyFileSyncEntry] = Field(min_length=1, max_length=30)
    restart: bool = False


class ComfyPipRequest(Strict):
    packages: list[str] = Field(min_length=1, max_length=20)
    restart: bool = False


class ComfyProxyRequest(Strict):
    method: Literal["GET", "POST", "PUT", "DELETE"] = "GET"
    path: str = Field(min_length=1, max_length=1000)
    body: Any = None

    @field_validator("path")
    @classmethod
    def check_proxy_path(cls, value: str) -> str:
        cleaned = value.strip()
        if (
            not cleaned.startswith("/")
            or cleaned.startswith("//")
            or cleaned.startswith("/_xicolab")
            or ".." in cleaned
            or any(c in cleaned for c in "\r\n\x00\\")
        ):
            raise ValueError("proxy path must be a safe ComfyUI relative path starting with /")
        return cleaned


class Problem(RuntimeError):
    def __init__(self, code, message, status=409):
        super().__init__(message)
        self.code, self.status = code, status
