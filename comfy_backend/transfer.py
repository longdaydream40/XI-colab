"""Streaming model transfers executed on the disposable runtime, not the controller."""

import hashlib
import ipaddress
import json
import re
import socket
import subprocess
from email.message import Message
from urllib.parse import parse_qs, quote, unquote, urljoin, urlsplit

import urllib3

CIVITAI = "https://civitai.com"
HF = "https://huggingface.co"
WEIGHT_SUFFIXES = (".safetensors", ".gguf", ".pt", ".pth", ".ckpt", ".bin", ".onnx", ".sft")


class TransferError(RuntimeError):
    pass


def weight_suffix(name):
    return next((s for s in WEIGHT_SUFFIXES if name.lower().endswith(s)), "")


def model_filename(data, upstream_name="", inferred=""):
    """Resolve an optional user basename without disguising a known model format."""
    name = data.get("filename") or ""
    explicit = weight_suffix(name)
    selected = "." + data["file_format"] if data.get("file_format") else ""
    upstream_suffix = weight_suffix(upstream_name)
    actual = inferred or upstream_suffix
    if any(s and s not in WEIGHT_SUFFIXES for s in (selected, actual)):
        raise TransferError("Unsupported model format.")
    if len({s for s in (explicit, selected, actual) if s}) > 1:
        raise TransferError("The selected format or filename suffix does not match the source file.")
    suffix = explicit or selected or actual
    if not suffix:
        raise TransferError(
            "Could not determine the file format; select a format or use a named weight download URL."
        )
    if not name:
        fallback = (
            f"model-{data['version_id']}"
            if data.get("version_id")
            else (f"model-{data['model_id']}" if data.get("model_id") else "model")
        )
        base = upstream_name[: -len(upstream_suffix)] if upstream_suffix else upstream_name
        base = re.sub(r"[^\w .()+,@-]", "_", base).strip(" .")
        name = (base if re.match(r"\w", base) else fallback)[: 200 - len(suffix)].rstrip(" .") + suffix
    elif not explicit:
        name += suffix
    if not re.fullmatch(r"[\w][\w .()+,@-]{0,199}", name):
        raise TransferError("Invalid model filename.")
    return name


def normalize_download(data):
    """Normalize pasted Civitai, Hugging Face, or direct links into canonical download fields."""
    out = dict(data)
    source = out.get("source") or "auto"
    raw_url = (out.get("url") or "").strip()

    # Accept bare numeric IDs when source is explicitly civitai (or auto with digits in url).
    if raw_url and raw_url.isdigit() and source in ("auto", "civitai"):
        out["source"] = "civitai"
        out.setdefault("version_id", int(raw_url))
        out["url"] = None
        return out

    if raw_url:
        parsed = valid_url(raw_url)
        host = (parsed.hostname or "").lower()
        if host in ("civitai.com", "www.civitai.com", "civitai.red", "www.civitai.red"):
            if source == "direct":
                raise TransferError("Choose the dedicated Civitai or auto source for Civitai links.")
            qs = parse_qs(parsed.query)
            ver_from_qs = qs.get("modelVersionId", [None])[0]
            dl_match = re.match(r"^/api/download/models/(\d+)(?:/|$)", parsed.path)
            model_match = re.match(r"^/models/(\d+)(?:/|$)", parsed.path)
            api_ver_match = re.match(r"^/api/v1/model-versions/(\d+)(?:/|$)", parsed.path)
            out["source"] = "civitai"
            out["url"] = None
            if dl_match:
                out["version_id"] = int(dl_match.group(1))
            elif api_ver_match:
                out["version_id"] = int(api_ver_match.group(1))
            elif ver_from_qs and ver_from_qs.isdigit():
                out["version_id"] = int(ver_from_qs)
            elif model_match:
                out["model_id"] = int(model_match.group(1))
            else:
                raise TransferError(
                    "Paste a Civitai model page link, download link, or version ID."
                )
            return out
        if host in ("huggingface.co", "www.huggingface.co"):
            if source == "direct":
                raise TransferError("Choose the dedicated Hugging Face or auto source for Hugging Face links.")
            hf_match = re.match(
                r"^/([^/]+/[^/]+)/(?:blob|resolve|raw)/([^/]+)/(.+)$",
                unquote(parsed.path),
            )
            if not hf_match:
                raise TransferError(
                    "Paste a Hugging Face file URL (containing /blob/ or /resolve/), or enter repo_id and repo_file."
                )
            out["source"] = "huggingface"
            out["repo_id"] = hf_match.group(1)
            out["revision"] = hf_match.group(2)
            out["repo_file"] = hf_match.group(3)
            out["url"] = None
            return out
        if source == "auto":
            out["source"] = "direct"
            return out

    if source == "auto":
        if out.get("version_id") or out.get("model_id"):
            out["source"] = "civitai"
        elif out.get("repo_id") and out.get("repo_file"):
            out["source"] = "huggingface"
        else:
            raise TransferError("Paste a Civitai, Hugging Face, or HTTPS model download link.")
    return out


def source_spec(data):
    norm = normalize_download(data)
    source = norm["source"]
    if norm.get("filename") and not re.fullmatch(r"[\w][\w .()+,@-]{0,199}", norm["filename"]):
        raise TransferError("Invalid model filename.")
    if norm.get("file_format") and weight_suffix(norm.get("filename") or ""):
        model_filename(norm)
    if source == "direct":
        url = norm.get("url") or ""
        parsed = valid_url(url)
        if parsed.hostname in ("civitai.com", "civitai.red", "huggingface.co"):
            raise TransferError("Choose the dedicated Civitai or Hugging Face source.")
        return url
    if source == "huggingface":
        repo = norm.get("repo_id") or ""
        filename, revision = norm.get("repo_file") or "", norm.get("revision", "main")
        if not re.fullmatch(r"[\w.-]+/[\w.-]+", repo) or any(p in (".", "..") for p in repo.split("/")):
            raise TransferError("Hugging Face repo_id must be owner/model.")
        for path in (filename, revision):
            if any(part in ("", ".", "..") for part in path.split("/")) or re.search(
                r"[\\\x00-\x1f]", path
            ):
                raise TransferError("Invalid Hugging Face file or revision.")
        return f"{HF}/{quote(repo, safe='/')}/resolve/{quote(revision, safe='')}/{quote(filename, safe='/')}"
    if source == "civitai":
        if norm.get("version_id"):
            return f"{CIVITAI}/api/v1/model-versions/{int(norm['version_id'])}"
        if norm.get("model_id"):
            return f"{CIVITAI}/api/v1/models/{int(norm['model_id'])}"
        raise TransferError("Civitai requires a model link, model ID, or version ID.")
    raise TransferError("Unsupported download source.")


def valid_url(url):
    try:
        parsed = urlsplit(url)
        if (
            parsed.scheme != "https"
            or not parsed.hostname
            or parsed.username
            or parsed.password
            or parsed.port not in (None, 443)
            or parsed.fragment
            or "\\" in url
            or any(ord(c) <= 32 or ord(c) == 127 for c in url)
            or not re.fullmatch(r"[a-zA-Z0-9.:_-]+", parsed.hostname)
        ):
            raise ValueError
        return parsed
    except ValueError:
        raise TransferError("Only HTTPS download URLs on port 443 are allowed.") from None


def public_ips(host):
    try:
        addresses = list(
            dict.fromkeys(a[4][0] for a in socket.getaddrinfo(host, 443, type=socket.SOCK_STREAM))
        )
        for addr in addresses:
            ip = ipaddress.ip_address(addr)
            if not ip.is_global or ip.is_multicast or ip.is_reserved or ip.is_loopback:
                raise ValueError
        if addresses:
            return addresses
    except (OSError, ValueError):
        pass
    raise TransferError("Download host did not resolve exclusively to public addresses.")


def request(url, token=None, credential_host=None):
    for _ in range(7):
        parsed = valid_url(url)
        host = parsed.hostname
        headers = {"Host": host, "User-Agent": "XIcolab/1.2", "Accept-Encoding": "identity"}
        if token and host == credential_host:
            headers["Authorization"] = f"Bearer {token}"
        for address in public_ips(host):
            pool = urllib3.HTTPSConnectionPool(
                address,
                port=443,
                assert_hostname=host,
                server_hostname=host,
                timeout=urllib3.Timeout(connect=8, read=65),
                retries=False,
            )
            try:
                target = (parsed.path or "/") + ("?" + parsed.query if parsed.query else "")
                if parsed.path.startswith("//"):
                    raise TransferError("Download path must be origin-relative.")
                res = pool.urlopen("GET", target, headers=headers, redirect=False, preload_content=False)
                break
            except (urllib3.exceptions.HTTPError, OSError):
                pool.close()
        else:
            raise TransferError("Could not connect to the download host.")
        if res.status in (301, 302, 303, 307, 308):
            new_url = res.headers.get("Location")
            res.close()
            pool.close()
            if not new_url:
                raise TransferError("Download redirect has no destination.")
            url = urljoin(url, new_url)
            continue
        if res.status != 200:
            code = res.status
            res.close()
            pool.close()
            raise TransferError(f"Download source returned HTTP {code}.")
        if "html" in res.headers.get("Content-Type", "").lower():
            res.close()
            pool.close()
            raise TransferError("Download source returned a web page instead of a model.")
        res.url = url
        return pool, res
    raise TransferError("Too many download redirects.")


def civitai_file(url, token, file_id, file_format=None):
    pool, response = request(url, token, "civitai.com")
    try:
        payload = json.loads(response.read(4 * 1024 * 1024 + 1))
    except (ValueError, TypeError):
        raise TransferError("Civitai did not return valid version metadata.") from None
    finally:
        response.close()
        pool.close()
    # Support pasting a top-level Civitai model page URL (auto-select latest version with files).
    if isinstance(payload, dict) and isinstance(payload.get("modelVersions"), list):
        versions = [v for v in payload["modelVersions"] if isinstance(v, dict) and v.get("files")]
        if not versions:
            raise TransferError("Civitai model has no downloadable versions.")
        version = versions[0]
    else:
        version = payload if isinstance(payload, dict) else {}
    files = version.get("files", [])
    if file_id:
        choices = [f for f in files if f.get("id") == file_id]
        if not choices:
            raise TransferError("Civitai file ID was not found in this version.")
    else:
        choices = [f for f in files if weight_suffix(f.get("name", ""))]
        if file_format:
            choices = [f for f in choices if weight_suffix(f["name"]) == "." + file_format]
        primary = [f for f in choices if f.get("primary") is True]
        if len(primary) == 1:
            choices = primary
        elif len(choices) > 1:
            model_only = [f for f in choices if f.get("type") == "Model"]
            if len(model_only) == 1:
                choices = model_only
            elif len(model_only) > 1:
                st = [f for f in model_only if f.get("name", "").lower().endswith(".safetensors")]
                if len(st) == 1:
                    choices = st
        if not choices:
            raise TransferError("Civitai has no matching weight file in this version.")
    if len(choices) != 1:
        raise TransferError(
            "This version has multiple files without a unique default; select a Civitai file ID."
        )
    file = choices[0]
    link = file.get("downloadUrl", "")
    addr = valid_url(link)
    if (
        addr.hostname != "civitai.com"
        or not addr.path.startswith("/api/download/models/")
        or "token" in parse_qs(addr.query)
    ):
        raise TransferError("Unexpected Civitai download address.")
    checksum = file.get("hashes", {}).get("SHA256", "").lower()
    if not re.fullmatch(r"[0-9a-f]{64}", checksum):
        raise TransferError("Civitai did not publish a SHA-256 for that file.")
    return link, checksum, file.get("name", "")


def response_filename(response, url):
    disposition = response.headers.get("Content-Disposition")
    if disposition:
        message = Message()
        message["content-disposition"] = disposition
        name = message.get_filename()
        if name and weight_suffix(name):
            return name.replace("\\", "/").rsplit("/", 1)[-1]
    final_url = response.geturl()
    if final_url:
        name = unquote(urlsplit(final_url).path.rsplit("/", 1)[-1])
        if weight_suffix(name):
            return name
    return unquote(urlsplit(url).path.rsplit("/", 1)[-1])


def check_header(filename, head):
    if filename.lower().endswith(".gguf") and not head.startswith(b"GGUF"):
        raise TransferError("Invalid GGUF model header.")
    if filename.lower().endswith(".safetensors"):
        if len(head) < 10:
            raise TransferError("Incomplete SafeTensors header.")
        announced = int.from_bytes(head[:8], "little")
        if not 2 <= announced <= 100_000_000 or head[8:9] != b"{":
            raise TransferError("Invalid SafeTensors model header.")
    if (
        head.lstrip()
        .lower()
        .startswith((b"<!doctype", b"<html", b"<?xml", b'{"error"', b"version https://git-lfs"))
    ):
        raise TransferError("Source returned an error document or Git LFS pointer.")


def transfer(data, key, rclone, remote, limit, progress, task_id):
    norm = normalize_download(data)
    url = source_spec(norm)
    checksum = norm.get("sha256")
    host, upstream_name = None, ""
    if norm["source"] == "civitai":
        preference = norm.get("file_format") or weight_suffix(norm.get("filename") or "").lstrip(".")
        url, expected, upstream_name = civitai_file(url, key, norm.get("file_id"), preference)
        if checksum and checksum != expected:
            raise TransferError("Requested checksum does not match Civitai metadata.")
        checksum, host = expected, "civitai.com"
    elif norm["source"] == "huggingface":
        host = "huggingface.co"
        upstream_name = norm["repo_file"].rsplit("/", 1)[-1]
    pool, response = request(url, key, host)
    stage = remote + f".xicolab-{task_id}.part"
    wrote = False
    try:
        head = response.read(512)
        if not head:
            raise TransferError("Source returned no file data.")
        detected = (
            ".gguf"
            if head.startswith(b"GGUF")
            else (
                ".safetensors"
                if 2 <= int.from_bytes(head[:8], "little") <= 100_000_000 and head[8:9] == b"{"
                else ""
            )
        )
        upstream_name = upstream_name or response_filename(response, url)
        if detected and weight_suffix(upstream_name) not in ("", detected):
            raise TransferError("Model header does not match the upstream file extension.")
        filename = model_filename(norm, upstream_name, detected)
        check_header(filename, head)
        final = remote + filename
        contents = subprocess.run(
            [*rclone, "lsjson", remote, "--files-only"], capture_output=True, timeout=60
        )
        if contents.returncode:
            raise TransferError("Drive destination could not be listed; refusing to write.")
        entries = json.loads(contents.stdout)
        if any(f["Name"] == filename for f in entries):
            raise TransferError("A model with that name already exists; nothing was overwritten.")
        length = response.headers.get("Content-Length")
        length = int(length) if length and length.isdigit() else None
        if length is not None and not 0 < length <= limit:
            raise TransferError("Model is empty or exceeds the configured transfer limit.")
        digest = hashlib.sha256()
        md5 = hashlib.md5(usedforsecurity=False)
        size = 0
        with subprocess.Popen(
            [*rclone, "rcat", stage],
            stdin=subprocess.PIPE,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        ) as upload:
            wrote = True
            try:
                for chunk in model_chunks(head, response):
                    size += len(chunk)
                    if size > limit:
                        raise TransferError("Model exceeds the configured transfer limit.")
                    digest.update(chunk)
                    md5.update(chunk)
                    upload.stdin.write(chunk)
                    progress(size, length)
                upload.stdin.close()
                if upload.wait(timeout=120):
                    raise TransferError("Drive did not accept the complete download.")
            finally:
                if upload.poll() is None:
                    upload.kill()
        sha = digest.hexdigest()
        if (length is not None and size != length) or (checksum and sha != checksum):
            raise TransferError("The downloaded size or SHA-256 did not match.")
        info = subprocess.run(
            [*rclone, "lsjson", stage, "--stat", "--hash-type", "MD5"], capture_output=True, timeout=60
        )
        recorded = json.loads(info.stdout) if not info.returncode else {}
        hashes = {k.lower(): v.lower() for k, v in recorded.get("Hashes", {}).items()}
        if recorded.get("Size") != size or hashes.get("md5") != md5.hexdigest():
            raise TransferError("Drive readback size/MD5 mismatch; the file was not published.")
        moved = subprocess.run(
            [*rclone, "moveto", stage, final, "--immutable"], capture_output=True, timeout=120
        )
        if moved.returncode:
            raise TransferError("Unable to publish without replacing an existing file.")
        info = subprocess.run(
            [*rclone, "lsjson", final, "--stat", "--hash-type", "MD5"], capture_output=True, timeout=60
        )
        final_meta = json.loads(info.stdout) if not info.returncode else {}
        final_hashes = {k.lower(): v.lower() for k, v in final_meta.get("Hashes", {}).items()}
        if final_meta.get("Size") != size or final_hashes.get("md5") != md5.hexdigest():
            raise TransferError("Published file could not be confirmed on Drive.")
        return {"filename": filename, "bytes": size, "sha256": sha}
    finally:
        response.close()
        pool.close()
        if wrote:
            try:
                subprocess.run(
                    [*rclone, "deletefile", stage], capture_output=True, timeout=20, check=False
                )
            except (OSError, subprocess.TimeoutExpired):
                pass


def model_chunks(head, response):
    yield head
    yield from response.stream(1024 * 1024)
