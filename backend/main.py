from collections import defaultdict, deque
import base64
import hashlib
import hmac
import json
import logging
import os
from pathlib import Path
import secrets
import time
from dotenv import load_dotenv
from fastapi import FastAPI, Header, HTTPException, Request, Response
from fastapi.responses import FileResponse, JSONResponse, RedirectResponse
import httpx
from pydantic import BaseModel, Field

load_dotenv()

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("interpreter-backend")

app = FastAPI(
    title="Interpreter Token & Simplify Service",
    version="3.0.0",
    docs_url=None,
    redoc_url=None,
    openapi_url=None,
)

# Per-IP sliding-window rate limiter (60s window)
_rate_buckets: dict[str, deque[float]] = defaultdict(deque)
# Per-IP login brute-force limiter (300s window, max 5 failed attempts)
_login_fail_buckets: dict[str, deque[float]] = defaultdict(deque)
_MAX_BUCKET_KEYS = 4096

# Ephemeral fallback secret if SESSION_SECRET env var is not set (rotates on restart)
_EPHEMERAL_SESSION_SECRET = secrets.token_hex(32)
SESSION_COOKIE_NAME = "interpreter_session"
SESSION_TTL_SECONDS = 12 * 60 * 60  # 12 hours

_STATIC_DIR = Path(__file__).parent / "static"
_LANDING_HTML = _STATIC_DIR / "landing.html"
_LOGIN_HTML = _STATIC_DIR / "login.html"
_INDEX_HTML = _STATIC_DIR / "index.html"


class SimplifyRequest(BaseModel):
    text: str = Field(..., min_length=1, max_length=500)


class SimplifyResponse(BaseModel):
    simple_text: str


class LoginRequest(BaseModel):
    password: str = Field(..., min_length=1, max_length=256)


def _get_session_secret() -> bytes:
    raw = os.getenv("SESSION_SECRET", "").strip()
    return (raw or _EPHEMERAL_SESSION_SECRET).encode("utf-8")


def _get_login_password() -> str:
    # Prefer dedicated APP_LOGIN_PASSWORD; fall back to APP_API_KEY if set.
    return (
        os.getenv("APP_LOGIN_PASSWORD", "").strip()
        or os.getenv("APP_API_KEY", "").strip()
    )


def _is_https_request(request: Request) -> bool:
    if request.url.scheme == "https":
        return True
    if os.getenv("TRUST_PROXY", "false").strip().lower() == "true":
        proto = request.headers.get("x-forwarded-proto", "").split(",")[0].strip().lower()
        return proto == "https"
    return False


def _sign_session(exp: int) -> str:
    payload = json.dumps({"exp": exp, "v": 1}, separators=(",", ":")).encode("utf-8")
    b64 = base64.urlsafe_b64encode(payload).decode("ascii").rstrip("=")
    sig = hmac.new(_get_session_secret(), b64.encode("ascii"), hashlib.sha256).hexdigest()
    return f"{b64}.{sig}"


def _verify_session(token: str | None) -> bool:
    if not token or "." not in token:
        return False
    b64, sig = token.split(".", 1)
    expected_sig = hmac.new(
        _get_session_secret(), b64.encode("ascii"), hashlib.sha256
    ).hexdigest()
    if not hmac.compare_digest(sig, expected_sig):
        return False
    try:
        padded = b64 + "=" * (-len(b64) % 4)
        data = json.loads(base64.urlsafe_b64decode(padded))
        exp = int(data.get("exp", 0))
        return time.time() < exp
    except Exception:
        return False


def _resolve_client_ip(request: Request) -> str:
    trust_proxy = os.getenv("TRUST_PROXY", "false").strip().lower() == "true"
    if trust_proxy:
        for hdr in ("true-client-ip", "cf-connecting-ip"):
            val = request.headers.get(hdr, "").strip()
            if val:
                return val
        xff = request.headers.get("x-forwarded-for", "").strip()
        if xff:
            # Rightmost hop is appended by the trusted edge proxy; leftmost is client-spoofable.
            last_hop = xff.split(",")[-1].strip()
            if last_hop:
                return last_hop
    return request.client.host if request.client else "unknown"


def _prune_buckets(buckets: dict[str, deque[float]], now: float, window_sec: float) -> None:
    if len(buckets) < _MAX_BUCKET_KEYS:
        return
    stale = [k for k, q in buckets.items() if not q or now - q[-1] > window_sec]
    for k in stale:
        buckets.pop(k, None)
    while len(buckets) >= _MAX_BUCKET_KEYS:
        buckets.pop(next(iter(buckets)), None)


def _enforce_rate_limit(request: Request) -> None:
    limit = int(os.getenv("RATE_LIMIT_PER_MIN", "60"))
    client_ip = _resolve_client_ip(request)
    now = time.monotonic()
    _prune_buckets(_rate_buckets, now, 60.0)
    bucket = _rate_buckets[client_ip]
    while bucket and now - bucket[0] > 60.0:
        bucket.popleft()
    if len(bucket) >= limit:
        raise HTTPException(status_code=429, detail="Rate limit exceeded")
    bucket.append(now)


def _check_login_brute_force(request: Request) -> None:
    max_attempts = int(os.getenv("LOGIN_MAX_ATTEMPTS", "5"))
    window_sec = float(os.getenv("LOGIN_LOCKOUT_SECONDS", "300"))
    client_ip = _resolve_client_ip(request)
    now = time.monotonic()
    bucket = _login_fail_buckets[client_ip]
    while bucket and now - bucket[0] > window_sec:
        bucket.popleft()
    if len(bucket) >= max_attempts:
        raise HTTPException(
            status_code=429,
            detail="Too many failed login attempts. Please wait a few minutes.",
            headers={"Retry-After": str(int(window_sec))},
        )


def _record_login_failure(request: Request) -> None:
    now = time.monotonic()
    window_sec = float(os.getenv("LOGIN_LOCKOUT_SECONDS", "300"))
    _prune_buckets(_login_fail_buckets, now, window_sec)
    client_ip = _resolve_client_ip(request)
    _login_fail_buckets[client_ip].append(now)


def _clear_login_failures(request: Request) -> None:
    client_ip = _resolve_client_ip(request)
    _login_fail_buckets.pop(client_ip, None)


def _has_valid_api_key(x_app_key: str | None) -> bool:
    expected = os.getenv("APP_API_KEY", "").strip()
    if not expected or not x_app_key:
        return False
    return hmac.compare_digest(x_app_key.strip(), expected)


def _enforce_auth(request: Request, x_app_key: str | None) -> None:
    session_token = request.cookies.get(SESSION_COOKIE_NAME)
    if _verify_session(session_token):
        return
    if _has_valid_api_key(x_app_key):
        return
    # Fail closed unless explicitly opted into unauthenticated local dev.
    if os.getenv("ALLOW_UNAUTHENTICATED_LOCAL_DEV", "false").strip().lower() == "true":
        return
    raise HTTPException(status_code=401, detail="Authentication required")


@app.middleware("http")
async def add_security_headers(request: Request, call_next):
    response: Response = await call_next(request)
    response.headers["X-Content-Type-Options"] = "nosniff"
    response.headers["X-Frame-Options"] = "DENY"
    response.headers["Referrer-Policy"] = "strict-origin-when-cross-origin"
    response.headers["Permissions-Policy"] = "microphone=(self), camera=(), geolocation=()"
    response.headers["Content-Security-Policy"] = (
        "default-src 'self'; "
        "script-src 'self' 'unsafe-inline' https://cdn.jsdelivr.net; "
        "style-src 'self' 'unsafe-inline'; "
        "connect-src 'self' https://*.speech.microsoft.com wss://*.speech.microsoft.com; "
        "img-src 'self' data:; "
        "media-src 'self' blob:; "
        "frame-ancestors 'none'; "
        "base-uri 'self';"
    )
    if _is_https_request(request):
        response.headers["Strict-Transport-Security"] = "max-age=31536000; includeSubDomains"
    if request.url.path.startswith(("/token", "/simplify", "/auth", "/app")):
        response.headers["Cache-Control"] = "no-store"
    return response


@app.get("/", include_in_schema=False)
async def landing_page() -> FileResponse:
    return FileResponse(_LANDING_HTML, media_type="text/html")


@app.get("/login", include_in_schema=False)
async def login_page(request: Request) -> Response:
    if _verify_session(request.cookies.get(SESSION_COOKIE_NAME)):
        return RedirectResponse(url="/app", status_code=302)
    return FileResponse(_LOGIN_HTML, media_type="text/html")


@app.get("/app", include_in_schema=False)
async def interpreter_app(request: Request) -> Response:
    if _get_login_password() and not _verify_session(request.cookies.get(SESSION_COOKIE_NAME)):
        return RedirectResponse(url="/login", status_code=302)
    return FileResponse(_INDEX_HTML, media_type="text/html")


@app.post("/auth/login")
async def auth_login(payload: LoginRequest, request: Request) -> JSONResponse:
    _enforce_rate_limit(request)
    _check_login_brute_force(request)

    expected_password = _get_login_password()
    if not expected_password:
        raise HTTPException(
            status_code=503,
            detail="Login password is not configured on the server.",
        )

    if not hmac.compare_digest(payload.password, expected_password):
        _record_login_failure(request)
        raise HTTPException(status_code=401, detail="Invalid access passcode")

    _clear_login_failures(request)
    exp = int(time.time()) + SESSION_TTL_SECONDS
    token = _sign_session(exp)
    resp = JSONResponse({"status": "ok", "expires_in": SESSION_TTL_SECONDS})
    resp.set_cookie(
        key=SESSION_COOKIE_NAME,
        value=token,
        max_age=SESSION_TTL_SECONDS,
        httponly=True,
        samesite="lax",
        secure=_is_https_request(request),
        path="/",
    )
    return resp


@app.post("/auth/logout")
async def auth_logout() -> JSONResponse:
    resp = JSONResponse({"status": "logged_out"})
    resp.delete_cookie(key=SESSION_COOKIE_NAME, path="/")
    return resp


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok"}


@app.get("/token")
async def issue_token(
    request: Request,
    x_app_key: str | None = Header(default=None, alias="X-App-Key"),
) -> dict[str, object]:
    _enforce_rate_limit(request)
    _enforce_auth(request, x_app_key)

    speech_key = os.getenv("AZURE_SPEECH_KEY", "").strip()
    speech_region = os.getenv("AZURE_SPEECH_REGION", "").strip()

    if not speech_key or not speech_region:
        raise HTTPException(
            status_code=500,
            detail="AZURE_SPEECH_KEY and AZURE_SPEECH_REGION must be set in environment.",
        )

    sts_url = f"https://{speech_region}.api.cognitive.microsoft.com/sts/v1.0/issueToken"
    headers = {
        "Ocp-Apim-Subscription-Key": speech_key,
        "Content-Length": "0",
    }

    async with httpx.AsyncClient(timeout=10.0) as client:
        try:
            resp = await client.post(sts_url, headers=headers)
        except httpx.HTTPError as exc:
            logger.error("STS request failed: %s", type(exc).__name__)
            raise HTTPException(status_code=502, detail="Failed to reach Azure STS") from exc

    if resp.status_code != 200:
        logger.error("Azure STS returned status=%s", resp.status_code)
        raise HTTPException(
            status_code=502,
            detail=f"Azure STS error (HTTP {resp.status_code})",
        )

    token = resp.text.strip()
    logger.info("Issued STS token region=%s len=%d", speech_region, len(token))

    return {
        "token": token,
        "region": speech_region,
        "expires_in": 540,
    }


@app.post("/simplify", response_model=SimplifyResponse)
async def simplify_text(
    payload: SimplifyRequest,
    request: Request,
    x_app_key: str | None = Header(default=None, alias="X-App-Key"),
) -> SimplifyResponse:
    _enforce_rate_limit(request)
    _enforce_auth(request, x_app_key)

    clean_text = payload.text.strip()[:500]
    provider = os.getenv("SIMPLIFY_PROVIDER", "none").strip().lower()
    endpoint = os.getenv("SIMPLIFY_ENDPOINT", "").strip()
    api_key = os.getenv("SIMPLIFY_API_KEY", "").strip()
    model = os.getenv("SIMPLIFY_MODEL", "gpt-4o-mini").strip()

    if provider == "none" or not endpoint or not api_key:
        return SimplifyResponse(simple_text=clean_text)

    system_prompt = (
        "Rewrite the following English sentence into very simple, clear, everyday English "
        "using short words. Keep the exact meaning. Output only the simplified sentence."
    )
    body = {
        "model": model,
        "messages": [
            {"role": "system", "content": system_prompt},
            {"role": "user", "content": clean_text},
        ],
        "max_tokens": 120,
        "temperature": 0.2,
    }

    headers = {"Content-Type": "application/json"}
    if provider == "azure_openai":
        headers["api-key"] = api_key
    else:
        headers["Authorization"] = f"Bearer {api_key}"

    async with httpx.AsyncClient(timeout=3.0) as client:
        try:
            resp = await client.post(endpoint, headers=headers, json=body)
            resp.raise_for_status()
            data = resp.json()
            simple = (
                data.get("choices", [{}])[0]
                .get("message", {})
                .get("content", "")
                .strip()
            )
            return SimplifyResponse(simple_text=simple or clean_text)
        except Exception as exc:
            logger.warning("Simplify provider failed (%s); returning original", type(exc).__name__)
            return SimplifyResponse(simple_text=clean_text)
