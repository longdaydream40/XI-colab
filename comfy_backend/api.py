import hmac
import logging
import re
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Annotated

from fastapi import Depends, FastAPI, Query
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import Field, SecretStr
from starlette.middleware.gzip import GZipMiddleware

from .controller import MAX_PARALLEL_SESSIONS
from .schema import (
    GPUS,
    MODELS,
    ComfyCoreSyncRequest,
    ComfyNodeSyncRequest,
    ComfyPipRequest,
    ComfyProxyRequest,
    ComfyRestartRequest,
    Download,
    Feedback,
    Idle,
    Mappings,
    PluginDeployRequest,
    PluginInspectRequest,
    PluginInstallRequest,
    PluginToggleRequest,
    Problem,
    Secrets,
    Start,
    Strict,
)
from .store import stamp

ROOT_DIR = Path(__file__).resolve().parent.parent
WEB_DIR = ROOT_DIR / "clients" / "web"
BRAND_DIR = ROOT_DIR / "assets" / "brand"
TECHO_DIR = ROOT_DIR / "assets" / "techo"
WEB_ASSETS = {
    "styles.css": "text/css; charset=utf-8",
    "app.js": "application/javascript; charset=utf-8",
}
TECHO_ASSETS = frozenset(
    {
        "kitten_peek.png",
        "kitten_nap.png",
        "kitten_play.png",
        "pond_stamp.png",
        "stone_lantern.png",
        "maple_branch.png",
        "ginkgo_leaf.png",
        "maple_leaf.png",
        "teacup.png",
        "paper_boat.png",
        "wind_chime.png",
        "xicolab_techo.png",
    }
)
WEB_HEADERS = {
    "Content-Security-Policy": (
        "default-src 'self'; style-src 'self'; script-src 'self'; img-src 'self' data:; "
        "connect-src 'self' https: http://127.0.0.1:* http://localhost:*; "
        "frame-src https://*.trycloudflare.com; "
        "frame-ancestors 'none'; base-uri 'none'; form-action 'none'"
    ),
    "X-Frame-Options": "DENY",
}
STATIC_WEB_HEADERS = {**WEB_HEADERS, "Cache-Control": "public, no-cache"}
STATIC_ASSET_HEADERS = {**WEB_HEADERS, "Cache-Control": "public, max-age=3600"}
SECURITY_HEADERS = {
    "Cache-Control": "no-store",
    "Referrer-Policy": "no-referrer",
    "X-Content-Type-Options": "nosniff",
}
logger = logging.getLogger("xicolab.api")

SessionIdPath = Annotated[str, Field(pattern=r"^[0-9a-fA-F-]{36}$")]
PluginIdPath = Annotated[str, Field(pattern=r"^[a-z0-9][a-z0-9_-]{1,47}$")]
JobIdPath = Annotated[str, Field(pattern=r"^[0-9a-f]{32}$")]
NodeNamePath = Annotated[str, Field(pattern=r"^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$")]


class LoginComplete(Strict):
    code: SecretStr = Field(min_length=8, max_length=4096)


class LoginDriveCallback(Strict):
    callback_url: SecretStr = Field(min_length=8, max_length=8192)


class BodyLimit:
    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http" or scope["method"] not in ("POST", "PUT", "PATCH"):
            await self.app(scope, receive, send)
            return
        path = scope.get("path", "")
        limit = (
            2_000_000
            if ("/comfy/nodes/" in path or path.endswith("/comfy/core/sync"))
            else 128_000
        )
        for header_name, header_value in scope.get("headers") or ():
            if header_name.lower() == b"content-length":
                size = header_value.decode("latin-1").strip()
                if not size.isdecimal() or int(size) > limit:
                    response = JSONResponse(
                        {"code": "body_too_large", "message": "Request is too large."},
                        status_code=413,
                        headers=SECURITY_HEADERS,
                    )
                    await response(scope, receive, send)
                    return
        body = bytearray()
        while True:
            msg = await receive()
            if msg["type"] != "http.request":
                return
            part = msg.get("body", b"")
            if len(body) + len(part) > limit:
                response = JSONResponse(
                    {"code": "body_too_large", "message": "Request is too large."},
                    status_code=413,
                    headers=SECURITY_HEADERS,
                )
                await response(scope, receive, send)
                return
            body.extend(part)
            if not msg.get("more_body"):
                break
        delivered = False

        async def read():
            nonlocal delivered
            if delivered:
                return await receive()
            delivered = True
            return {"type": "http.request", "body": bytes(body), "more_body": False}

        await self.app(scope, read, send)


class SecurityHeadersMiddleware:
    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return

        async def send_with_headers(message):
            if message["type"] == "http.response.start":
                headers = list(message.get("headers") or ())
                names = {k.lower() for k, _ in headers}
                if b"cache-control" not in names:
                    headers.append((b"cache-control", b"no-store"))
                if b"referrer-policy" not in names:
                    headers.append((b"referrer-policy", b"no-referrer"))
                if b"x-content-type-options" not in names:
                    headers.append((b"x-content-type-options", b"nosniff"))
                message = {**message, "headers": headers}
            await send(message)

        await self.app(scope, receive, send_with_headers)


class SelectiveGZipMiddleware:
    def __init__(self, app, minimum_size: int = 1024):
        self.app = app
        self.gzip = GZipMiddleware(app, minimum_size=minimum_size)

    async def __call__(self, scope, receive, send):
        if scope["type"] == "http" and scope.get("path", "").startswith("/assets/"):
            await self.app(scope, receive, send)
            return
        await self.gzip(scope, receive, send)


def create_api(controller, api_key):
    @asynccontextmanager
    async def lifespan(_):
        controller.start_background()
        try:
            yield
        finally:
            controller.close()

    api = FastAPI(
        title="XIcolab Control API",
        version="1.4.4",
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
    )

    def guard(
        auth: Annotated[HTTPAuthorizationCredentials | None, Depends(HTTPBearer(auto_error=False))],
    ):
        if not auth or not hmac.compare_digest(auth.credentials.encode(), api_key.encode()):
            raise Problem("unauthorized", "A valid local control token is required.", 401)

    auth = [Depends(guard)]

    api.add_middleware(SelectiveGZipMiddleware, minimum_size=1024)
    api.add_middleware(SecurityHeadersMiddleware)
    api.add_middleware(BodyLimit)

    @api.exception_handler(Problem)
    async def expected(_, ex):
        return JSONResponse({"code": ex.code, "message": str(ex)}, status_code=ex.status)

    @api.exception_handler(RequestValidationError)
    async def invalid(_, ex):
        return JSONResponse(
            {
                "code": "validation_error",
                "message": "Check the request fields.",
                "fields": [list(e["loc"]) for e in ex.errors()],
            },
            status_code=422,
        )

    @api.exception_handler(Exception)
    async def unexpected(request, ex):
        logger.exception("Unhandled error on %s %s", request.method, request.url.path, exc_info=ex)
        return JSONResponse(
            {"code": "internal_error", "message": "The controller did not complete the request."},
            status_code=500,
            headers=SECURITY_HEADERS,
        )

    @api.get("/", include_in_schema=False)
    def web_index():
        target = WEB_DIR / "index.html"
        if not target.is_file():
            raise Problem("web_ui_missing", "Web UI bundle is not installed.", 404)
        return FileResponse(target, media_type="text/html; charset=utf-8", headers=WEB_HEADERS)

    @api.get("/web/{asset}", include_in_schema=False)
    def web_asset(asset: str):
        media_type = WEB_ASSETS.get(asset)
        target = WEB_DIR / asset if media_type else None
        if not media_type or not target or not target.is_file():
            raise Problem("not_found", "Web asset was not found.", 404)
        return FileResponse(target, media_type=media_type, headers=STATIC_WEB_HEADERS)

    @api.get("/assets/xicolab.png", include_in_schema=False)
    def brand_icon():
        for name in ("xicolab_icon.png", "xicolab.png"):
            target = BRAND_DIR / name
            if target.is_file():
                return FileResponse(target, media_type="image/png", headers=STATIC_ASSET_HEADERS)
        raise Problem("not_found", "Brand icon not found.", 404)

    @api.get("/assets/techo/{asset}", include_in_schema=False)
    def techo_asset(asset: str):
        if asset not in TECHO_ASSETS:
            raise Problem("not_found", "Techo asset was not found.", 404)
        target = TECHO_DIR / asset
        if not target.is_file():
            raise Problem("not_found", "Techo asset was not found.", 404)
        return FileResponse(target, media_type="image/png", headers=STATIC_ASSET_HEADERS)

    @api.get("/v1/ping", dependencies=auth)
    def ping():
        return {"ok": True, "api_version": "1", "server_time": stamp()}

    @api.get("/v1/openapi.json", dependencies=auth)
    def document():
        return api.openapi()

    @api.get("/v1/capabilities", dependencies=auth)
    def capabilities():
        return {
            "gpu_choices": list(GPUS),
            "model_categories": sorted(MODELS),
            "download_sources": ["auto", "direct", "huggingface", "civitai"],
            "download_filename_defaults": True,
            "optional_preflight": True,
            "cpu_download_mode": True,
            "smart_downloads": True,
            "plugin_protocol": 1,
            "hot_reload": True,
            "dev_mode": bool(getattr(controller, "dev_mode", False)),
            "max_parallel_sessions": MAX_PARALLEL_SESSIONS,
        }

    @api.get("/v1/state", dependencies=auth)
    def state():
        store = controller.store
        plugin_state = controller.plugins_list()
        return {
            "session": controller.public(),
            "sessions": controller.all_public(),
            "google": controller.google.status(),
            "usage": controller.usage(),
            "secrets_configured": {
                k: bool(store.get("download-secrets.json", {}).get(k))
                for k in ("civitai_key", "huggingface_token")
            },
            "mappings": controller.mappings(),
            "plugins": plugin_state["items"],
            "plugin_conflicts": plugin_state["conflicts"],
            "plugin_deploy": plugin_state["active_job"],
            "archive_pending": len(store.get("outbox.json", {})),
            "server_time": stamp(),
        }

    @api.get("/v1/usage", dependencies=auth)
    def usage():
        return controller.usage()

    @api.get("/v1/events", dependencies=auth)
    def events(limit: Annotated[int, Query(ge=1, le=250)] = 70):
        return {"items": controller.store.events(limit)}

    @api.post("/v1/google/login", dependencies=auth, status_code=201)
    def login():
        with controller.lock:
            controller.require_inactive()
            login_id, url = controller.google.begin()
            return {"id": login_id, "step": "drive", "url": url, "expires_in": 900}

    @api.get("/v1/google/login/{login_id}", dependencies=auth)
    def login_progress(login_id: Annotated[str, Field(pattern=r"^[A-Za-z0-9_-]{20,80}$")]):
        return controller.google.progress(login_id)

    @api.post("/v1/google/login/{login_id}/drive-callback", dependencies=auth)
    def login_drive_callback(
        login_id: Annotated[str, Field(pattern=r"^[A-Za-z0-9_-]{20,80}$")], req: LoginDriveCallback
    ):
        with controller.lock:
            controller.require_inactive()
        return controller.google.submit_drive_callback(
            login_id, req.callback_url.get_secret_value()
        )

    @api.post("/v1/google/login/{login_id}/complete", dependencies=auth)
    def login_complete(
        login_id: Annotated[str, Field(pattern=r"^[A-Za-z0-9_-]{20,80}$")], req: LoginComplete
    ):
        with controller.lock:
            controller.require_inactive()
            result = controller.google.complete(login_id, req.code.get_secret_value())
            controller.preflight_cache, controller.usage_cache = None, None
            return result

    @api.get("/google/callback", include_in_schema=False)
    def oauth_callback(state: str = "", code: str = ""):
        try:
            if not re.fullmatch(r"[A-Za-z0-9_-]{20,100}", state) or len(code) > 4096:
                raise Problem("oauth_invalid_state", "Invalid authorization callback.", 400)
            controller.google.drive_callback(state, code)
            msg, status = (
                ("Drive authorization received. Return to XIcolab for the Colab step.", 200)
                if code
                else ("Drive authorization was not completed. Start sign-in again.", 400)
            )
        except Problem:
            msg, status = "Drive authorization was rejected or expired. Return to XIcolab.", 400
        return HTMLResponse(
            f'<!doctype html><meta charset="utf-8"><title>XIcolab</title><p>{msg}</p>',
            status_code=status,
            headers={
                "Content-Security-Policy": "default-src 'none'; frame-ancestors 'none'",
                "Cache-Control": "no-store",
                "Referrer-Policy": "no-referrer",
            },
        )

    @api.put("/v1/secrets", dependencies=auth)
    def update_secrets(req: Secrets):
        with controller.store.lock:
            current = controller.store.get("download-secrets.json", {})
            for key in req.model_fields_set:
                supplied = getattr(req, key)
                value = supplied.get_secret_value() if supplied else ""
                if any(ord(char) < 33 or ord(char) > 126 for char in value):
                    raise Problem(
                        "invalid_secret", "Keys must contain printable ASCII with no spaces.", 422
                    )
                if value:
                    current[key] = value
                else:
                    current.pop(key, None)
            controller.store.put("download-secrets.json", current)
            return {key: key in current for key in ("civitai_key", "huggingface_token")}

    @api.get("/v1/drive/folders", dependencies=auth)
    def folders(parent: str = "root", page: Annotated[str | None, Query(max_length=2000)] = None):
        if parent != "root" and not re.fullmatch(r"[A-Za-z0-9_-]{8,160}", parent):
            raise Problem("invalid_folder", "Provide a Google Drive folder ID or root.", 422)
        return controller.drive.folders(parent, page)

    @api.get("/v1/mappings", dependencies=auth)
    def mappings():
        return controller.mappings()

    @api.put("/v1/mappings", dependencies=auth)
    def set_mappings(req: Mappings):
        return controller.mappings(req)

    @api.post("/v1/preflight", dependencies=auth)
    def preflight():
        return controller.preflight()

    @api.post("/v1/session/start", dependencies=auth, status_code=202)
    def start(req: Start):
        return controller.start(req)

    @api.post("/v1/session/stop", dependencies=auth, status_code=202)
    def stop(session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None):
        return controller.stop(session_id=session_id)

    @api.post("/v1/sessions/{session_id}/stop", dependencies=auth, status_code=202)
    def stop_session(session_id: SessionIdPath):
        return controller.stop(session_id=session_id)

    @api.delete("/v1/sessions/{session_id}", dependencies=auth)
    def dismiss_session(session_id: SessionIdPath):
        return controller.dismiss(session_id)

    @api.put("/v1/session/idle", dependencies=auth)
    def idle(
        req: Idle,
        session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None,
    ):
        return controller.idle(req.minutes, session_id=session_id)

    @api.put("/v1/sessions/{session_id}/idle", dependencies=auth)
    def idle_session(session_id: SessionIdPath, req: Idle):
        return controller.idle(req.minutes, session_id=session_id)

    @api.get("/v1/workbench", dependencies=auth)
    def workbench(session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None):
        return controller.workbench(session_id=session_id)

    @api.get("/v1/sessions/{session_id}/workbench", dependencies=auth)
    def workbench_session(session_id: SessionIdPath):
        return controller.workbench(session_id=session_id)

    @api.post("/v1/downloads", dependencies=auth, status_code=202)
    def download(
        req: Download,
        session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None,
    ):
        return controller.download(req, session_id=session_id)

    @api.post("/v1/sessions/{session_id}/downloads", dependencies=auth, status_code=202)
    def download_session(session_id: SessionIdPath, req: Download):
        return controller.download(req, session_id=session_id)

    @api.post("/v1/feedback", dependencies=auth, status_code=202)
    def feedback(req: Feedback):
        return controller.feedback(req)

    @api.get("/v1/archives/{archive_id}", dependencies=auth)
    def archive(archive_id: Annotated[str, Field(pattern=r"^[0-9a-f]{32}$")]):
        item = controller.store.get("outbox.json", {}).get(archive_id)
        if item:
            return {"id": archive_id, "state": "queued_for_drive"}
        saved = controller.store.get("archived.json", {}).get(archive_id)
        if not saved:
            raise Problem("archive_missing", "Archive receipt was not found.", 404)
        return {"id": archive_id, "state": "saved_to_drive", "saved_at": saved}

    @api.get("/v1/plugins", dependencies=auth)
    def list_plugins():
        return controller.plugins_list()

    @api.post("/v1/plugins/inspect", dependencies=auth)
    def inspect_plugin(req: PluginInspectRequest):
        return controller.plugin_inspect(req)

    @api.post("/v1/plugins/install", dependencies=auth, status_code=201)
    def install_plugin(req: PluginInstallRequest):
        return controller.plugin_install(req)

    @api.put("/v1/plugins/{plugin_id}", dependencies=auth)
    def toggle_plugin(plugin_id: PluginIdPath, req: PluginToggleRequest):
        return controller.plugin_toggle(plugin_id, req.enabled)

    @api.post("/v1/plugins/{plugin_id}/update", dependencies=auth)
    def update_plugin(plugin_id: PluginIdPath):
        return controller.plugin_update(plugin_id)

    @api.delete("/v1/plugins/{plugin_id}", dependencies=auth)
    def uninstall_plugin(plugin_id: PluginIdPath, delete_workflows: bool = False):
        return controller.plugin_uninstall(plugin_id, delete_workflows=delete_workflows)

    @api.post("/v1/plugins/{plugin_id}/deploy", dependencies=auth, status_code=202)
    def deploy_plugin(plugin_id: PluginIdPath, req: PluginDeployRequest):
        return controller.plugin_deploy(plugin_id, req)

    @api.get("/v1/plugins/jobs/{job_id}", dependencies=auth)
    def plugin_deploy_job(job_id: JobIdPath):
        return controller.plugin_job(job_id)

    @api.post("/v1/plugins/jobs/{job_id}/cancel", dependencies=auth)
    def cancel_plugin_deploy_job(job_id: JobIdPath):
        return controller.plugin_job_cancel(job_id)

    # --- Plan B: Live ComfyUI hot-reload, logs, node sync, pip & proxy ---

    @api.post("/v1/comfy/restart", dependencies=auth)
    def comfy_restart_default(
        req: ComfyRestartRequest | None = None,
        session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None,
    ):
        return controller.comfy_restart(req or ComfyRestartRequest(), session_id=session_id)

    @api.post("/v1/sessions/{session_id}/comfy/restart", dependencies=auth)
    def comfy_restart_session(
        session_id: SessionIdPath,
        req: ComfyRestartRequest | None = None,
    ):
        return controller.comfy_restart(req or ComfyRestartRequest(), session_id=session_id)

    @api.get("/v1/comfy/logs", dependencies=auth)
    def comfy_logs_default(
        source: Annotated[str, Query(pattern=r"^(comfyui|plugin_deps|dependencies|startup)$")] = "comfyui",
        tail: Annotated[int, Query(ge=1, le=1000)] = 200,
        session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None,
    ):
        return controller.comfy_logs(source=source, tail=tail, session_id=session_id)

    @api.get("/v1/sessions/{session_id}/comfy/logs", dependencies=auth)
    def comfy_logs_session(
        session_id: SessionIdPath,
        source: Annotated[str, Query(pattern=r"^(comfyui|plugin_deps|dependencies|startup)$")] = "comfyui",
        tail: Annotated[int, Query(ge=1, le=1000)] = 200,
    ):
        return controller.comfy_logs(source=source, tail=tail, session_id=session_id)

    @api.post("/v1/comfy/nodes/{node_name}/sync", dependencies=auth)
    def comfy_sync_node_default(
        node_name: NodeNamePath,
        req: ComfyNodeSyncRequest,
        session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None,
    ):
        return controller.comfy_sync_node(node_name, req, session_id=session_id)

    @api.post("/v1/sessions/{session_id}/comfy/nodes/{node_name}/sync", dependencies=auth)
    def comfy_sync_node_session(
        session_id: SessionIdPath,
        node_name: NodeNamePath,
        req: ComfyNodeSyncRequest,
    ):
        return controller.comfy_sync_node(node_name, req, session_id=session_id)

    @api.post("/v1/comfy/core/sync", dependencies=auth)
    def comfy_sync_core_default(
        req: ComfyCoreSyncRequest,
        session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None,
    ):
        return controller.comfy_sync_core(req, session_id=session_id)

    @api.post("/v1/sessions/{session_id}/comfy/core/sync", dependencies=auth)
    def comfy_sync_core_session(session_id: SessionIdPath, req: ComfyCoreSyncRequest):
        return controller.comfy_sync_core(req, session_id=session_id)

    @api.post("/v1/comfy/pip", dependencies=auth)
    def comfy_pip_default(
        req: ComfyPipRequest,
        session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None,
    ):
        return controller.comfy_pip(req, session_id=session_id)

    @api.post("/v1/sessions/{session_id}/comfy/pip", dependencies=auth)
    def comfy_pip_session(session_id: SessionIdPath, req: ComfyPipRequest):
        return controller.comfy_pip(req, session_id=session_id)

    @api.post("/v1/comfy/proxy", dependencies=auth)
    def comfy_proxy_default(
        req: ComfyProxyRequest,
        session_id: Annotated[str | None, Query(pattern=r"^[0-9a-fA-F-]{36}$")] = None,
    ):
        return controller.comfy_proxy(req, session_id=session_id)

    @api.post("/v1/sessions/{session_id}/comfy/proxy", dependencies=auth)
    def comfy_proxy_session(session_id: SessionIdPath, req: ComfyProxyRequest):
        return controller.comfy_proxy(req, session_id=session_id)

    return api
