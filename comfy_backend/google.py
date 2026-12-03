import base64
import hashlib
import re
import secrets
import threading
import time
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urlsplit

import requests
from colab_cli.auth import PUBLIC_SCOPES, REMOTE_REDIRECT_URI

from .schema import Problem, Strict

AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
TOKEN_URL = "https://oauth2.googleapis.com/token"
DRIVE_SCOPE = "https://www.googleapis.com/auth/drive"
EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
PROFILE_SCOPE = "https://www.googleapis.com/auth/userinfo.profile"
DRIVE_SCOPES = frozenset((DRIVE_SCOPE, "openid", EMAIL_SCOPE))
COLAB_SCOPES = frozenset(PUBLIC_SCOPES)
OAUTH_STATE_RE = re.compile(r"^[A-Za-z0-9_-]{20,100}$")


def parse_drive_callback_input(raw: str) -> tuple[str, str]:
    text = (raw or "").strip()
    if not text or len(text) > 8192:
        raise Problem(
            "oauth_invalid_callback",
            "Paste the full browser callback URL containing state and code parameters.",
            422,
        )
    if "://" in text:
        parsed = urlsplit(text)
        if parsed.scheme not in ("http", "https") or not parsed.query:
            raise Problem(
                "oauth_invalid_callback",
                "Paste the full browser callback URL containing state and code parameters.",
                422,
            )
        query = parsed.query
    else:
        query = text.split("?", 1)[1] if "?" in text else text.lstrip("?")
    params = parse_qs(query, keep_blank_values=True)
    if (params.get("error") or [""])[0].strip():
        raise Problem(
            "google_grant_rejected",
            "Google Drive authorization was canceled or denied. Start sign-in again.",
            400,
        )
    state = (params.get("state") or [""])[0].strip()
    code = (params.get("code") or [""])[0].strip()
    if not OAUTH_STATE_RE.fullmatch(state) or not code or len(code) > 4096:
        raise Problem(
            "oauth_invalid_callback",
            "Paste the full browser callback URL containing state and code parameters.",
            422,
        )
    return state, code


def scopes(payload):
    aliases = {"email": EMAIL_SCOPE, "profile": PROFILE_SCOPE}
    return {aliases.get(scope, scope) for scope in payload.get("scope", "").split()}


class OAuthClient(Strict):
    client_id: str
    client_secret: str


class Google:
    def __init__(self, store, drive_config: Path | None = None, callback_url: str = ""):
        self.store, self.callback_url = store, callback_url
        self._oauth_lock = threading.RLock()
        self._active_verifier = None
        self.flow = None
        self.clients = {}
        if drive_config:
            import json
            from importlib.resources import files

            data = json.loads(drive_config.read_text(encoding="utf-8"))
            form = "web" if "web" in data else "installed"
            self.clients["drive"] = OAuthClient.model_validate(
                {k: data[form][k] for k in ("client_id", "client_secret")}
            )
            url = urlsplit(callback_url)
            if form == "installed" and not (
                url.scheme == "http" and url.hostname == "127.0.0.1" and url.path == "/google/callback"
            ):
                raise ValueError(
                    "Desktop OAuth client only supports http://127.0.0.1:<port>/google/callback; "
                    "use a Web application OAuth client for HTTPS domains"
                )
            if (
                url.scheme not in ("https", "http")
                or url.path != "/google/callback"
                or not url.hostname
                or url.username
                or url.password
                or url.query
                or url.fragment
                or (url.scheme == "http" and url.hostname not in ("localhost", "127.0.0.1"))
            ):
                raise ValueError("set a valid Google callback ending in /google/callback")
            if form == "web" and callback_url not in data[form].get("redirect_uris", []):
                raise ValueError("callback URL must match the Web OAuth client configuration")
            config = json.loads(
                files("colab_cli").joinpath("oauth_config.json").read_text(encoding="utf-8")
            )
            self.clients["colab"] = OAuthClient.model_validate(
                {k: config["installed"][k] for k in ("client_id", "client_secret")}
            )
            if self.clients["colab"].client_id == self.clients["drive"].client_id:
                raise ValueError("Drive requires its own Cloud project and OAuth client")

    def status(self):
        grants = self.store.get("grants.json", {})
        return {name: grants.get(name, {}).get("email") for name in ("drive", "colab")}

    def _url(self, name):
        verifier = self.flow[f"{name}_verifier"] = secrets.token_urlsafe(64)
        challenge = (
            base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
        )
        params = dict(
            client_id=self.clients[name].client_id,
            response_type="code",
            access_type="offline",
            prompt="select_account consent",
            state=self.flow["state"],
            code_challenge=challenge,
            code_challenge_method="S256",
            scope=" ".join(sorted(DRIVE_SCOPES if name == "drive" else COLAB_SCOPES)),
            redirect_uri=self.callback_url if name == "drive" else REMOTE_REDIRECT_URI,
        )
        if name == "colab":
            params["token_usage"] = "remote"
        return f"{AUTH_URL}?{urlencode(params)}"

    def begin(self):
        if not self.clients:
            raise Problem(
                "oauth_not_configured", "Configure the Drive OAuth client on the server first.", 503
            )
        with self.store.lock:
            self.flow = dict(
                id=secrets.token_urlsafe(24),
                state=secrets.token_urlsafe(32),
                until=time.time() + 900,
                step="drive",
            )
            return self.flow["id"], self._url("drive")

    def _exchange(self, name, data):
        client = self.clients[name]
        try:
            resp = requests.post(
                TOKEN_URL, data={**data, **client.model_dump()}, timeout=(5, 15), allow_redirects=False
            )
            if resp.status_code != 200:
                raise Problem(
                    "google_grant_rejected", f"Google rejected the {name} grant; authorize again.", 401
                )
            payload = resp.json()
            access = payload["access_token"]
            if not isinstance(access, str) or not access or int(payload["expires_in"]) < 1:
                raise ValueError("bad token response")
            if name == "drive" and scopes(payload) - DRIVE_SCOPES:
                raise Problem(
                    "drive_scope_not_isolated", "The Drive grant contains unrelated scopes.", 403
                )
            return payload
        except (requests.RequestException, KeyError, ValueError, TypeError):
            raise Problem(
                "google_unavailable",
                "Google token service is unavailable or returned invalid data.",
                502,
            ) from None

    def _code(self, name, code):
        verifier = self._active_verifier
        if verifier is None:
            with self.store.lock:
                f = self.flow
                verifier = f.get(f"{name}_verifier") if f else None
        if not verifier:
            raise Problem(
                "oauth_invalid_state", "Authorization expired or did not match this sign-in.", 400
            )
        payload = self._exchange(
            name,
            dict(
                grant_type="authorization_code",
                code=code,
                redirect_uri=self.callback_url if name == "drive" else REMOTE_REDIRECT_URI,
                code_verifier=verifier,
            ),
        )
        granted = scopes(payload)
        minimum = (
            DRIVE_SCOPES - {"openid"} if name == "drive" else COLAB_SCOPES - {"openid", PROFILE_SCOPE}
        )
        if not minimum <= granted or not payload.get("refresh_token"):
            raise Problem(
                "google_scopes_missing",
                f"Consent did not grant offline access and the required {name} scopes.",
                403,
            )
        try:
            response = requests.get(
                "https://openidconnect.googleapis.com/v1/userinfo",
                headers={"Authorization": f"Bearer {payload['access_token']}"},
                timeout=(5, 12),
                allow_redirects=False,
            )
            if response.status_code != 200:
                raise ValueError("userinfo rejected")
            user = response.json()
            if not user.get("email_verified"):
                raise ValueError("unverified email")
            return dict(
                email=user["email"],
                scopes=sorted(granted),
                access=payload["access_token"],
                refresh=payload["refresh_token"],
                expires=time.time() + int(payload["expires_in"]),
            )
        except (requests.RequestException, KeyError, ValueError, TypeError):
            raise Problem(
                "google_identity_unavailable", "Could not verify the signed-in Google account.", 502
            ) from None

    def drive_callback(self, state, code):
        with self._oauth_lock:
            with self.store.lock:
                f = self.flow
                if (
                    not f
                    or f["until"] < time.time()
                    or f["step"] != "drive"
                    or not secrets.compare_digest(f["state"], state)
                ):
                    raise Problem(
                        "oauth_invalid_state", "Authorization expired or did not match this sign-in.", 400
                    )
                if not code:
                    f["step"] = "failed"
                    return
                f["step"] = "drive_exchanging"
                expected_id = f["id"]
                verifier = f.get("drive_verifier")
            self._active_verifier = verifier
            try:
                drive_grant = self._code("drive", code)
            except Exception:
                with self.store.lock:
                    if self.flow is f and f.get("id") == expected_id:
                        f["step"] = "failed"
                raise
            finally:
                self._active_verifier = None
            with self.store.lock:
                if self.flow is not f or self.flow.get("id") != expected_id:
                    raise Problem(
                        "oauth_invalid_state", "Authorization expired or did not match this sign-in.", 400
                    )
                f["drive"] = drive_grant
                f["colab_url"] = self._url("colab")
                f["step"] = "colab"

    def submit_drive_callback(self, login_id: str, callback_url: str) -> dict:
        with self.store.lock:
            f = self.flow
            if not f or f["until"] < time.time() or not secrets.compare_digest(f["id"], login_id):
                raise Problem("oauth_session_missing", "Start a new sign-in.", 404)
            if f["step"] == "colab":
                return self.progress(login_id)
        state, code = parse_drive_callback_input(callback_url)
        self.drive_callback(state, code)
        return self.progress(login_id)

    def progress(self, login_id):
        with self.store.lock:
            f = self.flow
            if not f or f["until"] < time.time() or not secrets.compare_digest(f["id"], login_id):
                raise Problem("oauth_session_missing", "Start a new sign-in.", 404)
            step = f["step"]
            if step == "drive_exchanging":
                step = "drive"
            elif step == "colab_exchanging":
                step = "colab"
            return {"step": step, "url": f.get("colab_url") if step == "colab" else None}

    def complete(self, login_id, code):
        with self._oauth_lock:
            with self.store.lock:
                f = self.flow
                if not f or f["until"] < time.time() or not secrets.compare_digest(f["id"], login_id):
                    raise Problem("oauth_session_missing", "Start a new sign-in.", 404)
                if f["step"] != "colab":
                    raise Problem("oauth_step", "Complete Drive consent before Colab consent.")
                f["step"] = "colab_exchanging"
                expected_id = f["id"]
                drive_grant = f["drive"]
                verifier = f.get("colab_verifier")
            self._active_verifier = verifier
            try:
                colab_grant = self._code("colab", code)
            except Exception:
                with self.store.lock:
                    if self.flow is f and f.get("id") == expected_id:
                        f["step"] = "failed"
                raise
            finally:
                self._active_verifier = None
            with self.store.lock:
                if self.flow is not f or self.flow.get("id") != expected_id:
                    raise Problem("oauth_session_missing", "Start a new sign-in.", 404)
                grants = {"drive": drive_grant, "colab": colab_grant}
                self.store.put("grants.json", grants)
                self.flow = None
                return self.status()

    def access(self, name):
        with self.store.lock:
            grants = self.store.get("grants.json", {})
            if name not in self.clients or name not in grants:
                raise Problem("google_sign_in_required", f"Complete {name} authorization.", 401)
            grant = grants[name]
            if grant["expires"] >= time.time() + 180:
                return grant["access"], int(grant["expires"] - time.time())
        with self._oauth_lock:
            with self.store.lock:
                grants = self.store.get("grants.json", {})
                if name not in self.clients or name not in grants:
                    raise Problem("google_sign_in_required", f"Complete {name} authorization.", 401)
                grant = grants[name]
                if grant["expires"] >= time.time() + 180:
                    return grant["access"], int(grant["expires"] - time.time())
                refresh_token = grant["refresh"]
            data = self._exchange(
                name, dict(grant_type="refresh_token", refresh_token=refresh_token)
            )
            with self.store.lock:
                grants = self.store.get("grants.json", {})
                if name not in grants:
                    raise Problem("google_sign_in_required", f"Complete {name} authorization.", 401)
                grant = grants[name]
                grant.update(
                    access=data["access_token"],
                    expires=time.time() + int(data["expires_in"]),
                    refresh=data.get("refresh_token") or grant["refresh"],
                )
                self.store.put("grants.json", grants)
                return grant["access"], int(grant["expires"] - time.time())
