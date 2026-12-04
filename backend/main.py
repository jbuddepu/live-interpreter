from collections import defaultdict, deque
import logging
import os
from pathlib import Path
import time
from dotenv import load_dotenv
from fastapi import FastAPI, Header, HTTPException, Request
from fastapi.responses import FileResponse
import httpx
from pydantic import BaseModel, Field

load_dotenv()

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("interpreter-backend")

app = FastAPI(title="Interpreter Token & Simplify Service", version="2.0.0")

# Per-IP sliding-window rate limiter (60s window)
_rate_buckets: dict[str, deque[float]] = defaultdict(deque)


class SimplifyRequest(BaseModel):
    text: str = Field(..., min_length=1, max_length=500)


class SimplifyResponse(BaseModel):
    simple_text: str


def _resolve_client_ip(request: Request) -> str:
    trust_proxy = os.getenv("TRUST_PROXY", "false").strip().lower() == "true"
    if trust_proxy:
        xff = request.headers.get("x-forwarded-for", "").strip()
        if xff:
            first_hop = xff.split(",")[0].strip()
            if first_hop:
                return first_hop
    return request.client.host if request.client else "unknown"


def _enforce_rate_limit(request: Request) -> None:
    limit = int(os.getenv("RATE_LIMIT_PER_MIN", "60"))
    client_ip = _resolve_client_ip(request)
    now = time.monotonic()
    bucket = _rate_buckets[client_ip]
    while bucket and now - bucket[0] > 60.0:
        bucket.popleft()
    if len(bucket) >= limit:
        raise HTTPException(status_code=429, detail="Rate limit exceeded")
    bucket.append(now)


def _enforce_app_key(x_app_key: str | None) -> None:
    expected = os.getenv("APP_API_KEY", "").strip()
    if not expected:
        return
    if not x_app_key or x_app_key.strip() != expected:
        raise HTTPException(status_code=401, detail="Invalid or missing X-App-Key")


_INDEX_HTML = Path(__file__).parent / "static" / "index.html"


@app.get("/", include_in_schema=False)
async def web_app() -> FileResponse:
    return FileResponse(_INDEX_HTML, media_type="text/html")


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok"}


@app.get("/token")
async def issue_token(
    request: Request,
    x_app_key: str | None = Header(default=None, alias="X-App-Key"),
) -> dict[str, object]:
    _enforce_rate_limit(request)
    _enforce_app_key(x_app_key)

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
            logger.error("STS request failed: %s", exc)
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
    _enforce_app_key(x_app_key)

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
