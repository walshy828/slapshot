"""Access control: an X-API-Key header for apps and scripts, or a signed session cookie for the web app.

The web app's password is SLAPSHOT_PASSWORD, falling back to SLAPSHOT_API_KEY. With neither set, everything is
open, which is only meant for local development.
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import os
import secrets
import threading
import time

from fastapi import HTTPException, Request

COOKIE = "slapshot_session"
SESSION_DAYS = 60
#: Wrong passwords allowed per address before logins are paused for a while.
MAX_FAILURES = 8
FAILURE_WINDOW_S = 15 * 60

_failures: dict[str, list[float]] = {}
_lock = threading.Lock()


def api_key() -> str:
    return os.environ.get("SLAPSHOT_API_KEY", "").strip()


def password() -> str:
    return os.environ.get("SLAPSHOT_PASSWORD", "").strip() or api_key()


def protected() -> bool:
    return bool(api_key() or password())


def _secret() -> bytes:
    """Signs session cookies. Kept on the data volume so every container and restart agrees on it."""
    env = os.environ.get("SLAPSHOT_SECRET", "").strip()
    if env:
        return env.encode()
    path = os.path.join(os.environ.get("SLAPSHOT_DATA_DIR", "/data"), "secret.key")
    try:
        with open(path, "rb") as f:
            return f.read()
    except FileNotFoundError:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        key = secrets.token_hex(32).encode()
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "wb") as f:
            f.write(key)
        return key


def _sign(payload: bytes) -> str:
    # The password is part of the key, so changing it logs every browser out.
    key = _secret() + b"|" + password().encode()
    return base64.urlsafe_b64encode(hmac.new(key, payload, hashlib.sha256).digest()).decode().rstrip("=")


def make_session() -> str:
    payload = base64.urlsafe_b64encode(json.dumps({"exp": time.time() + SESSION_DAYS * 86400}).encode()).decode().rstrip("=")
    return f"{payload}.{_sign(payload.encode())}"


def valid_session(token: str | None) -> bool:
    if not token or "." not in token:
        return False
    payload, sig = token.rsplit(".", 1)
    if not hmac.compare_digest(sig, _sign(payload.encode())):
        return False
    try:
        data = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
    except ValueError:
        return False
    return float(data.get("exp", 0)) > time.time()


def allowed(request: Request) -> bool:
    if not protected():
        return True
    key = request.headers.get("x-api-key", "")
    if api_key() and key and hmac.compare_digest(key, api_key()):
        return True
    return valid_session(request.cookies.get(COOKIE))


def require(request: Request) -> None:
    """FastAPI dependency for every endpoint except health, login and the web app's files."""
    if not allowed(request):
        raise HTTPException(401, "Sign in, or send the X-API-Key header.")


def _client(request: Request) -> str:
    return request.client.host if request.client else "?"


def check_password(request: Request, given: str) -> bool:
    """True if the password is right. Repeated wrong guesses from one address are refused for a while."""
    now = time.time()
    who = _client(request)
    with _lock:
        recent = [t for t in _failures.get(who, []) if now - t < FAILURE_WINDOW_S]
        _failures[who] = recent
        if len(recent) >= MAX_FAILURES:
            raise HTTPException(429, "Too many wrong passwords. Try again in 15 minutes.")
    ok = not protected() or hmac.compare_digest(given.encode(), password().encode())
    if not ok:
        with _lock:
            _failures.setdefault(who, []).append(now)
    return ok
