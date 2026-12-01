"""Declarative ComfyUI plugin protocol (xicolab-plugin.json v1) parser, validator, and planner."""

import ipaddress
import json
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Annotated, Any, Literal
from urllib.parse import quote, unquote, urljoin, urlsplit

from pydantic import ConfigDict, Field, field_validator, model_validator

from .schema import MODELS, Digest, Mappings, Problem, Strict
from .transfer import TransferError, normalize_download, source_spec, valid_url
from .transfer import request as http_request

MANIFEST_NAME = "xicolab-plugin.json"
MAX_MANIFEST_BYTES = 512 * 1024
MAX_WORKFLOW_BYTES = 4 * 1024 * 1024
MAX_CONFIG_BYTES = 256 * 1024
MAX_SAMPLE_INPUT_BYTES = 10 * 1024 * 1024
MAX_PLUGIN_SETTINGS_BYTES = 64 * 1024

PLUGIN_ID_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{1,47}$")
NODE_NAME_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$")
COMMIT_RE = re.compile(r"^[0-9a-f]{40}$")
REF_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._/-]{0,119}$")
PIP_SPEC_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._\-,\[\]<>=!~+() ]{0,159}$")
FILENAME_RE = re.compile(r"^[\w][\w .()+,@-]{0,199}$")

ALLOWED_CONFIG_EXTS = frozenset((".json", ".yaml", ".yml", ".toml", ".ini", ".cfg", ".txt"))
ALLOWED_INPUT_EXTS = frozenset(
    (".png", ".jpg", ".jpeg", ".webp", ".wav", ".mp3", ".mp4", ".txt", ".json")
)
FORBIDDEN_PIP_TOKENS = ("--", " -", ";", "&", "|", "`", "$", "\n", "\r", "\\", "://", "@")


def _safe_relpath(value: str, *, allow_exts: frozenset[str] | None = None, max_len: int = 300) -> str:
    cleaned = value.strip()
    while cleaned.startswith("./"):
        cleaned = cleaned[2:]
    if (
        not cleaned
        or len(cleaned) > max_len
        or cleaned.startswith("/")
        or any(c in cleaned for c in "\\:\r\n\x00")
        or any(part in ("", ".", "..") or part != part.strip() for part in cleaned.split("/"))
    ):
        raise ValueError("must be a safe relative path without parent traversal")
    if allow_exts is not None:
        lower = cleaned.lower()
        if not any(lower.endswith(ext) for ext in allow_exts):
            raise ValueError("file extension is not allowed")
    return cleaned


def _assert_public_host(host: str) -> None:
    lowered = host.rstrip(".").lower()
    if (
        not lowered
        or lowered in ("localhost", "localhost.localdomain")
        or lowered.endswith((".local", ".internal", ".localhost"))
    ):
        raise Problem("invalid_plugin_url", "Plugin URLs must use a public HTTPS host.", 422)
    try:
        ip = ipaddress.ip_address(lowered.strip("[]"))
    except ValueError:
        return
    if not ip.is_global or ip.is_multicast or ip.is_reserved or ip.is_loopback or ip.is_private:
        raise Problem("invalid_plugin_url", "Plugin URLs cannot point to local or private IP addresses.", 422)


def _safe_pip_spec(spec: str) -> str:
    text = spec.strip()
    if (
        not text
        or text.startswith("-")
        or not PIP_SPEC_RE.fullmatch(text)
        or any(bad in text for bad in FORBIDDEN_PIP_TOKENS)
    ):
        raise ValueError(f"unsupported or unsafe pip requirement: {spec!r}")
    return text


class PluginRuntimeConfig(Strict):
    recommended_gpu: Literal["T4", "L4", "G4", "A100", "H100"] | None = None
    high_memory: bool = False
    min_vram_gb: int | None = Field(default=None, ge=4, le=192)
    comfy_commit: str | None = Field(default=None, pattern=r"^[0-9a-f]{40}$")
    extra_pip: list[str] = Field(default_factory=list, max_length=30)
    required_nodes: list[str] = Field(default_factory=list, max_length=120)
    comfy_settings: dict[str, Any] = Field(default_factory=dict)

    @field_validator("extra_pip")
    @classmethod
    def check_extra_pip(cls, values: list[str]) -> list[str]:
        return [_safe_pip_spec(v) for v in values]

    @field_validator("required_nodes")
    @classmethod
    def check_required_nodes(cls, values: list[str]) -> list[str]:
        out = []
        for item in values:
            cleaned = item.strip()
            if not cleaned or len(cleaned) > 120:
                raise ValueError("invalid required_nodes entry")
            out.append(cleaned)
        return out

    @field_validator("comfy_settings")
    @classmethod
    def check_comfy_settings(cls, value: dict[str, Any]) -> dict[str, Any]:
        encoded = json.dumps(value, ensure_ascii=False).encode("utf-8")
        if len(encoded) > MAX_PLUGIN_SETTINGS_BYTES:
            raise ValueError("comfy_settings exceeds size limit")
        return value


class PluginWorkflow(Strict):
    path: str = Field(min_length=6, max_length=300)
    name: str = Field(default="", max_length=120)
    description: str = Field(default="", max_length=300)
    filename: str | None = Field(default=None, max_length=160)

    @field_validator("path")
    @classmethod
    def check_path(cls, value: str) -> str:
        return _safe_relpath(value, allow_exts=frozenset((".json",)))

    @field_validator("filename")
    @classmethod
    def check_filename(cls, value: str | None) -> str | None:
        if value is None:
            return None
        cleaned = value.strip()
        if not cleaned.lower().endswith(".json") or not FILENAME_RE.fullmatch(cleaned):
            raise ValueError("workflow filename must be a safe .json name")
        return cleaned

    def resolved_filename(self) -> str:
        if self.filename:
            return self.filename
        base = self.path.rsplit("/", 1)[-1]
        if not FILENAME_RE.fullmatch(base):
            raise ValueError("workflow path basename is not a safe filename")
        return base


class PluginSampleInput(Strict):
    path: str = Field(min_length=3, max_length=300)
    filename: str | None = Field(default=None, max_length=160)

    @field_validator("path")
    @classmethod
    def check_path(cls, value: str) -> str:
        return _safe_relpath(value, allow_exts=ALLOWED_INPUT_EXTS)

    @field_validator("filename")
    @classmethod
    def check_filename(cls, value: str | None) -> str | None:
        if value is None:
            return None
        cleaned = value.strip()
        if not FILENAME_RE.fullmatch(cleaned) or not any(
            cleaned.lower().endswith(ext) for ext in ALLOWED_INPUT_EXTS
        ):
            raise ValueError("sample input filename is not allowed")
        return cleaned

    def resolved_filename(self) -> str:
        return self.filename or self.path.rsplit("/", 1)[-1]


class PluginNodeConfigFile(Strict):
    source: str = Field(min_length=3, max_length=300)
    target: str = Field(min_length=3, max_length=200)

    @field_validator("source")
    @classmethod
    def check_source(cls, value: str) -> str:
        return _safe_relpath(value, allow_exts=ALLOWED_CONFIG_EXTS)

    @field_validator("target")
    @classmethod
    def check_target(cls, value: str) -> str:
        return _safe_relpath(value, allow_exts=ALLOWED_CONFIG_EXTS, max_len=200)


class PluginCustomNode(Strict):
    name: str = Field(pattern=NODE_NAME_RE.pattern)
    repo: str = Field(min_length=12, max_length=400)
    commit: str | None = Field(default=None, pattern=COMMIT_RE.pattern)
    ref: str | None = Field(default=None, max_length=120)
    install_requirements: bool = True
    requirements_file: str = Field(default="requirements.txt", max_length=160)
    pip: list[str] = Field(default_factory=list, max_length=30)
    config_files: list[PluginNodeConfigFile] = Field(default_factory=list, max_length=20)
    inline_config: dict[str, Any] = Field(default_factory=dict)

    @field_validator("repo")
    @classmethod
    def check_repo(cls, value: str) -> str:
        try:
            parsed = valid_url(value)
            _assert_public_host(parsed.hostname or "")
        except (TransferError, Problem) as err:
            raise ValueError(str(err)) from None
        if parsed.query or not parsed.path or parsed.path == "/":
            raise ValueError("custom node repo must be a clean public HTTPS repository URL")
        return value.strip()

    @field_validator("ref")
    @classmethod
    def check_ref(cls, value: str | None) -> str | None:
        if value is None or not value.strip():
            return None
        cleaned = value.strip()
        if ".." in cleaned or not REF_RE.fullmatch(cleaned):
            raise ValueError("invalid Git ref")
        return cleaned

    @field_validator("requirements_file")
    @classmethod
    def check_req_file(cls, value: str) -> str:
        return _safe_relpath(value, allow_exts=frozenset((".txt",)), max_len=160)

    @field_validator("pip")
    @classmethod
    def check_pip(cls, values: list[str]) -> list[str]:
        return [_safe_pip_spec(v) for v in values]

    @field_validator("inline_config")
    @classmethod
    def check_inline_config(cls, value: dict[str, Any]) -> dict[str, Any]:
        if len(value) > 10:
            raise ValueError("too many inline_config entries")
        checked = {}
        for target, body in value.items():
            rel = _safe_relpath(target, allow_exts=ALLOWED_CONFIG_EXTS, max_len=200)
            encoded = (
                body.encode("utf-8")
                if isinstance(body, str)
                else json.dumps(body, ensure_ascii=False).encode("utf-8")
            )
            if len(encoded) > MAX_CONFIG_BYTES:
                raise ValueError(f"inline_config target {rel!r} exceeds size limit")
            checked[rel] = body
        return checked

    @property
    def is_pinned(self) -> bool:
        return bool(self.commit and COMMIT_RE.fullmatch(self.commit))


class PluginModel(Strict):
    id: str = Field(pattern=r"^[a-z0-9][a-z0-9_-]{0,63}$")
    name: str = Field(default="", max_length=120)
    target: str
    source: Literal["auto", "direct", "huggingface", "civitai"] = "auto"
    url: str | None = Field(default=None, max_length=4000)
    repo_id: str | None = Field(default=None, max_length=200)
    revision: str = Field(default="main", max_length=160)
    repo_file: str | None = Field(default=None, max_length=700)
    model_id: int | None = Field(default=None, gt=0)
    version_id: int | None = Field(default=None, gt=0)
    file_id: int | None = Field(default=None, gt=0)
    filename: str | None = Field(default=None, max_length=200)
    file_format: Literal["safetensors", "gguf", "pt", "pth", "ckpt", "bin", "onnx", "sft"] | None = None
    sha256: Digest | None = None
    required: bool = True
    preload: bool = False
    notes: str = Field(default="", max_length=300)

    @field_validator("target")
    @classmethod
    def check_target(cls, value: str) -> str:
        if value not in MODELS:
            raise ValueError(f"unknown ComfyUI model category: {value!r}")
        return value

    @field_validator("filename")
    @classmethod
    def check_filename(cls, value: str | None) -> str | None:
        if value is None:
            return None
        cleaned = value.strip()
        if not FILENAME_RE.fullmatch(cleaned):
            raise ValueError("invalid model filename")
        return cleaned

    @model_validator(mode="after")
    def validate_transfer_source(self):
        try:
            source_spec(self.download_payload())
        except TransferError as err:
            raise ValueError(f"model {self.id!r}: {err}") from None
        return self

    def download_payload(self) -> dict[str, Any]:
        payload: dict[str, Any] = {"source": self.source, "target": self.target}
        for field in (
            "url",
            "repo_id",
            "revision",
            "repo_file",
            "model_id",
            "version_id",
            "file_id",
            "filename",
            "file_format",
            "sha256",
        ):
            val = getattr(self, field)
            if val is not None:
                payload[field] = val
        return payload

    def inferred_filename(self) -> str | None:
        if self.filename:
            if self.file_format and "." not in self.filename:
                return f"{self.filename}.{self.file_format}"
            return self.filename
        try:
            norm = normalize_download(self.download_payload())
        except TransferError:
            return None
        if norm.get("repo_file"):
            base = norm["repo_file"].rsplit("/", 1)[-1]
            return base if FILENAME_RE.fullmatch(base) else None
        if norm.get("url"):
            tail = unquote(urlsplit(norm["url"]).path.rsplit("/", 1)[-1])
            return tail if FILENAME_RE.fullmatch(tail) else None
        return None


class PluginManifest(Strict):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True, populate_by_name=True)

    schema_uri: str | None = Field(default=None, alias="$schema", max_length=500)
    schema_version: Literal[1]
    id: str = Field(pattern=PLUGIN_ID_RE.pattern)
    name: str = Field(min_length=1, max_length=100)
    version: str = Field(min_length=1, max_length=40)
    description: str = Field(default="", max_length=600)
    author: str = Field(default="", max_length=80)
    homepage: str | None = Field(default=None, max_length=500)
    tags: list[Annotated[str, Field(min_length=1, max_length=32)]] = Field(
        default_factory=list, max_length=12
    )
    runtime: PluginRuntimeConfig = Field(default_factory=PluginRuntimeConfig)
    workflows: list[PluginWorkflow] = Field(default_factory=list, max_length=40)
    sample_inputs: list[PluginSampleInput] = Field(default_factory=list, max_length=20)
    custom_nodes: list[PluginCustomNode] = Field(default_factory=list, max_length=40)
    models: list[PluginModel] = Field(default_factory=list, max_length=60)

    @field_validator("homepage")
    @classmethod
    def check_homepage(cls, value: str | None) -> str | None:
        if not value:
            return None
        try:
            valid_url(value)
        except TransferError as err:
            raise ValueError(str(err)) from None
        return value.strip()

    @model_validator(mode="after")
    def check_unique_entries(self):
        node_names = [n.name.lower() for n in self.custom_nodes]
        if len(node_names) != len(set(node_names)):
            raise ValueError("duplicate custom_nodes name in plugin manifest")
        model_ids = [m.id for m in self.models]
        if len(model_ids) != len(set(model_ids)):
            raise ValueError("duplicate model id in plugin manifest")
        wf_names = [w.resolved_filename().lower() for w in self.workflows]
        if len(wf_names) != len(set(wf_names)):
            raise ValueError("duplicate workflow filename in plugin manifest")
        return self


@dataclass(frozen=True)
class RepoSource:
    provider: str
    input_url: str
    manifest_urls: tuple[str, ...]
    raw_bases: tuple[str, ...]
    resolved_ref: str | None = None

    def resolve_relative(self, base_url: str, rel_path: str) -> str:
        clean = _safe_relpath(rel_path)
        quoted = "/".join(quote(part, safe="") for part in clean.split("/"))
        return urljoin(base_url.rstrip("/") + "/", quoted)


def resolve_repo_source(raw_url: str) -> RepoSource:
    """Resolve a public GitHub, GitLab, Hugging Face, or direct manifest HTTPS URL."""
    cleaned = raw_url.strip()
    try:
        parsed = valid_url(cleaned)
    except TransferError as err:
        raise Problem("invalid_plugin_url", str(err), 422) from None

    host = (parsed.hostname or "").lower()
    _assert_public_host(host)
    path = parsed.path.rstrip("/")
    segments = [unquote(s) for s in path.split("/") if s]

    # Direct HTTPS link to a JSON manifest
    if path.lower().endswith(".json") and host not in ("github.com", "www.github.com", "gitlab.com", "www.gitlab.com"):
        if host in ("huggingface.co", "www.huggingface.co") and "/blob/" in path:
            raw = cleaned.replace("/blob/", "/resolve/", 1)
            base = raw.rsplit("/", 1)[0]
            return RepoSource("huggingface", cleaned, (raw,), (base,))
        base = cleaned.rsplit("/", 1)[0]
        provider = (
            "github"
            if host == "raw.githubusercontent.com"
            else ("huggingface" if host in ("huggingface.co", "www.huggingface.co") else "direct")
        )
        return RepoSource(provider, cleaned, (cleaned,), (base,))

    if host in ("github.com", "www.github.com"):
        if len(segments) < 2:
            raise Problem("invalid_plugin_url", "Provide a full GitHub repository URL (owner/repo).", 422)
        owner, repo = segments[0], segments[1].removesuffix(".git")
        rest = segments[2:]
        if len(rest) >= 2 and rest[0] == "blob":
            ref = rest[1]
            file_rel = "/".join(rest[2:])
            if not file_rel.lower().endswith(".json"):
                raise Problem("invalid_plugin_url", "GitHub file link must point to a .json manifest.", 422)
            raw = f"https://raw.githubusercontent.com/{quote(owner)}/{quote(repo)}/{quote(ref)}/{quote(file_rel, safe='/')}"
            return RepoSource("github", cleaned, (raw,), (raw.rsplit("/", 1)[0],), resolved_ref=ref)
        if len(rest) >= 2 and rest[0] == "tree":
            ref = rest[1]
            sub = "/".join(rest[2:])
            base = f"https://raw.githubusercontent.com/{quote(owner)}/{quote(repo)}/{quote(ref)}" + (
                f"/{quote(sub, safe='/')}" if sub else ""
            )
            return RepoSource("github", cleaned, (f"{base}/{MANIFEST_NAME}",), (base,), resolved_ref=ref)
        if not rest:
            bases = tuple(
                f"https://raw.githubusercontent.com/{quote(owner)}/{quote(repo)}/{branch}"
                for branch in ("main", "master")
            )
            return RepoSource("github", cleaned, tuple(f"{b}/{MANIFEST_NAME}" for b in bases), bases)
        raise Problem("invalid_plugin_url", "Unsupported GitHub URL path.", 422)

    if host in ("gitlab.com", "www.gitlab.com"):
        if len(segments) < 2:
            raise Problem("invalid_plugin_url", "Provide a full GitLab repository URL.", 422)
        if "-" in segments:
            dash = segments.index("-")
            repo_path = "/".join(segments[:dash]).removesuffix(".git")
            rest = segments[dash + 1 :]
        else:
            repo_path = "/".join(segments).removesuffix(".git")
            rest = []
        if not repo_path or "/" not in repo_path:
            raise Problem("invalid_plugin_url", "Provide a full GitLab group/project URL.", 422)
        encoded_repo = quote(repo_path, safe="/")
        if len(rest) >= 2 and rest[0] in ("blob", "raw"):
            ref = rest[1]
            file_rel = "/".join(rest[2:])
            if not file_rel.lower().endswith(".json"):
                raise Problem("invalid_plugin_url", "GitLab file link must point to a .json manifest.", 422)
            raw = f"https://gitlab.com/{encoded_repo}/-/raw/{quote(ref)}/{quote(file_rel, safe='/')}"
            return RepoSource("gitlab", cleaned, (raw,), (raw.rsplit("/", 1)[0],), resolved_ref=ref)
        if len(rest) >= 2 and rest[0] == "tree":
            ref = rest[1]
            sub = "/".join(rest[2:])
            base = f"https://gitlab.com/{encoded_repo}/-/raw/{quote(ref)}" + (
                f"/{quote(sub, safe='/')}" if sub else ""
            )
            return RepoSource("gitlab", cleaned, (f"{base}/{MANIFEST_NAME}",), (base,), resolved_ref=ref)
        bases = tuple(f"https://gitlab.com/{encoded_repo}/-/raw/{branch}" for branch in ("main", "master"))
        return RepoSource("gitlab", cleaned, tuple(f"{b}/{MANIFEST_NAME}" for b in bases), bases)

    if host in ("huggingface.co", "www.huggingface.co"):
        if len(segments) < 2:
            raise Problem("invalid_plugin_url", "Provide a full Hugging Face repository URL.", 422)
        if segments[0] in ("datasets", "spaces") and len(segments) >= 3:
            prefix = f"{segments[0]}/{segments[1]}/{segments[2]}"
            rest = segments[3:]
        else:
            prefix = f"{segments[0]}/{segments[1]}"
            rest = segments[2:]
        encoded_prefix = quote(prefix, safe="/")
        if len(rest) >= 2 and rest[0] in ("blob", "resolve", "raw"):
            ref = rest[1]
            file_rel = "/".join(rest[2:])
            if not file_rel.lower().endswith(".json"):
                raise Problem("invalid_plugin_url", "Hugging Face file link must point to a .json manifest.", 422)
            raw = f"https://huggingface.co/{encoded_prefix}/resolve/{quote(ref)}/{quote(file_rel, safe='/')}"
            return RepoSource("huggingface", cleaned, (raw,), (raw.rsplit("/", 1)[0],), resolved_ref=ref)
        if len(rest) >= 2 and rest[0] == "tree":
            ref = rest[1]
            sub = "/".join(rest[2:])
            base = f"https://huggingface.co/{encoded_prefix}/resolve/{quote(ref)}" + (
                f"/{quote(sub, safe='/')}" if sub else ""
            )
            return RepoSource("huggingface", cleaned, (f"{base}/{MANIFEST_NAME}",), (base,), resolved_ref=ref)
        base = f"https://huggingface.co/{encoded_prefix}/resolve/main"
        return RepoSource("huggingface", cleaned, (f"{base}/{MANIFEST_NAME}",), (base,), resolved_ref="main")

    raise Problem(
        "invalid_plugin_url",
        "Paste a public GitHub, GitLab, or Hugging Face repository URL, or a direct HTTPS xicolab-plugin.json link.",
        422,
    )


def fetch_remote_bytes(url: str, max_bytes: int, fetcher=None) -> bytes:
    """Fetch bounded bytes from a verified public HTTPS URL."""
    if fetcher is not None:
        data = fetcher(url, max_bytes)
        if len(data) > max_bytes:
            raise Problem("plugin_file_too_large", "Referenced plugin file exceeds the size limit.", 422)
        return data
    try:
        pool, response = http_request(url)
    except TransferError as err:
        raise Problem("plugin_fetch_failed", str(err), 502) from None
    try:
        chunks = bytearray()
        for chunk in response.stream(65536):
            chunks.extend(chunk)
            if len(chunks) > max_bytes:
                raise Problem("plugin_file_too_large", "Referenced plugin file exceeds the size limit.", 422)
        return bytes(chunks)
    finally:
        response.close()
        pool.close()


def fetch_manifest(raw_url: str, fetcher=None) -> tuple[PluginManifest, RepoSource, str, str]:
    """Fetch and validate xicolab-plugin.json from a repository or direct manifest URL."""
    source = resolve_repo_source(raw_url)
    last_err: Problem | None = None
    for manifest_url, raw_base in zip(source.manifest_urls, source.raw_bases, strict=True):
        try:
            raw_bytes = fetch_remote_bytes(manifest_url, MAX_MANIFEST_BYTES, fetcher=fetcher)
        except Problem as err:
            last_err = err
            continue
        try:
            parsed = json.loads(raw_bytes.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise Problem(
                "plugin_invalid_manifest",
                f"{MANIFEST_NAME} is not valid UTF-8 JSON.",
                422,
            ) from None
        try:
            manifest = PluginManifest.model_validate(parsed)
        except Exception as err:
            raise Problem(
                "plugin_invalid_manifest",
                f"Invalid {MANIFEST_NAME}: {str(err)[:300]}",
                422,
            ) from None
        return manifest, source, manifest_url, raw_base
    raise Problem(
        "plugin_manifest_not_found",
        (
            f"Could not fetch {MANIFEST_NAME} from the repository"
            + (f" ({last_err})" if last_err else ".")
        ),
        502,
    )


def default_relative_for_category(kind: str) -> str:
    if kind in ("logs", "workflows", "input", "output"):
        return kind
    if kind == "ultralytics_bbox":
        return "models/ultralytics/bbox"
    if kind == "ultralytics_segm":
        return "models/ultralytics/segm"
    return f"models/{kind}"


def detect_shared_root(mappings: Mappings) -> str | None:
    """Detect whether the user's mappings share a single Google Drive root folder ID."""
    counts: dict[str, int] = {}
    for kind, binding in mappings.folders.items():
        if kind == "bundle" and not binding.relative:
            counts[binding.folder_id] = counts.get(binding.folder_id, 0) + 1
        elif binding.relative:
            counts[binding.folder_id] = counts.get(binding.folder_id, 0) + 1
    if not counts:
        return None
    if len(counts) == 1:
        return next(iter(counts))
    # Pick the dominant shared root only if it covers at least 2 mapped categories.
    top_id, top_count = max(counts.items(), key=lambda item: item[1])
    return top_id if top_count >= 2 else None


def required_categories_for_manifest(manifest: PluginManifest) -> list[str]:
    cats = set()
    if manifest.workflows:
        cats.add("workflows")
    if manifest.sample_inputs:
        cats.add("input")
    for model in manifest.models:
        cats.add(model.target)
    return sorted(cats)


def collect_manifest_warnings(manifest: PluginManifest) -> list[dict[str, str]]:
    warnings = []
    for node in manifest.custom_nodes:
        if not node.is_pinned:
            warnings.append(
                {
                    "code": "unpinned_node",
                    "severity": "warning",
                    "target": node.name,
                    "message": (
                        f"Custom node '{node.name}' does not pin a 40-char commit SHA"
                        + (f" (uses ref '{node.ref}')" if node.ref else " (uses default branch HEAD)")
                        + "."
                    ),
                }
            )
    return warnings


def detect_plugin_conflicts(plugins: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Detect hard conflicts across enabled plugins (node version mismatch or ComfyUI commit mismatch)."""
    enabled = [p for p in plugins if p.get("enabled")]
    conflicts: list[dict[str, Any]] = []
    nodes_seen: dict[str, tuple[str, str, str | None, str | None]] = {}
    comfy_commits: dict[str, list[str]] = {}

    for plugin in enabled:
        pid = plugin["id"]
        manifest = plugin.get("manifest", {})
        commit = (manifest.get("runtime") or {}).get("comfy_commit")
        if commit:
            comfy_commits.setdefault(commit, []).append(pid)
        for node in manifest.get("custom_nodes", []):
            key = node["name"].lower()
            sig = (pid, node["repo"].rstrip("/"), node.get("commit"), node.get("ref"))
            prev = nodes_seen.get(key)
            if prev is None:
                nodes_seen[key] = sig
            elif prev[1:] != sig[1:]:
                conflicts.append(
                    {
                        "code": "node_version_conflict",
                        "target": node["name"],
                        "plugins": [prev[0], pid],
                        "message": (
                            f"Custom node '{node['name']}' conflicts between '{prev[0]}' and '{pid}'."
                        ),
                    }
                )

    if len(comfy_commits) > 1:
        conflicts.append(
            {
                "code": "comfy_commit_conflict",
                "target": "comfy_commit",
                "plugins": [p for ids in comfy_commits.values() for p in ids],
                "message": "Enabled plugins specify different ComfyUI commits: "
                + ", ".join(f"{c[:8]} ({'/'.join(ids)})" for c, ids in comfy_commits.items()),
            }
        )
    return conflicts


def compile_runtime_plan(
    plugins: list[dict[str, Any]],
    state_dir: Path,
    base_mappings: Mappings,
) -> dict[str, Any]:
    """Merge all enabled plugins into a worker startup plan, rejecting hard conflicts."""
    enabled = [p for p in plugins if p.get("enabled")]
    if not enabled:
        return {
            "plugin_ids": [],
            "custom_nodes": [],
            "extra_pip": [],
            "comfy_commit": None,
            "comfy_settings": {},
            "required_nodes": list(base_mappings.required_nodes),
            "preload_models": {},
        }

    conflicts = detect_plugin_conflicts(enabled)
    if conflicts:
        raise Problem(
            "plugin_conflict",
            "Resolve enabled plugin conflicts before launching: " + "; ".join(c["message"] for c in conflicts),
            409,
        )

    custom_nodes_map: dict[str, dict[str, Any]] = {}
    extra_pip: list[str] = []
    required_nodes: list[str] = list(base_mappings.required_nodes)
    comfy_settings: dict[str, Any] = {}
    preload_models: dict[str, list[str]] = {}
    comfy_commit: str | None = None

    for plugin in enabled:
        pid = plugin["id"]
        manifest = plugin.get("manifest", {})
        runtime = manifest.get("runtime") or {}
        if runtime.get("comfy_commit"):
            comfy_commit = runtime["comfy_commit"]
        for pkg in runtime.get("extra_pip", []):
            if pkg not in extra_pip:
                extra_pip.append(pkg)
        for rnode in runtime.get("required_nodes", []):
            if rnode not in required_nodes:
                required_nodes.append(rnode)
        for k, v in (runtime.get("comfy_settings") or {}).items():
            comfy_settings.setdefault(k, v)

        cfg_root = state_dir / "plugin-configs" / pid
        for node in manifest.get("custom_nodes", []):
            key = node["name"].lower()
            entry = custom_nodes_map.get(key)
            if entry is None:
                entry = {
                    "name": node["name"],
                    "repo": node["repo"],
                    "commit": node.get("commit"),
                    "ref": node.get("ref"),
                    "install_requirements": bool(node.get("install_requirements", True)),
                    "requirements_file": node.get("requirements_file") or "requirements.txt",
                    "pip": list(node.get("pip", [])),
                    "config_files": [],
                }
                custom_nodes_map[key] = entry
            else:
                for pkg in node.get("pip", []):
                    if pkg not in entry["pip"]:
                        entry["pip"].append(pkg)

            for cf in node.get("config_files", []):
                cached = cfg_root / node["name"] / cf["target"]
                if cached.is_file():
                    entry["config_files"].append(
                        {"target": cf["target"], "content": cached.read_text(encoding="utf-8")}
                    )
            for target, body in (node.get("inline_config") or {}).items():
                text = body if isinstance(body, str) else json.dumps(body, indent=2, ensure_ascii=False) + "\n"
                entry["config_files"].append({"target": target, "content": text})

        for model_data in manifest.get("models", []):
            if not model_data.get("preload"):
                continue
            model = PluginModel.model_validate(model_data)
            fname = model.inferred_filename()
            if fname and model.target in base_mappings.folders:
                bucket = preload_models.setdefault(model.target, [])
                if fname not in bucket:
                    bucket.append(fname)

    return {
        "plugin_ids": [p["id"] for p in enabled],
        "custom_nodes": list(custom_nodes_map.values()),
        "extra_pip": extra_pip,
        "comfy_commit": comfy_commit,
        "comfy_settings": comfy_settings,
        "required_nodes": required_nodes,
        "preload_models": preload_models,
    }
