# DE ↔ EN Live Interpreter

Real-time bidirectional **German ↔ English** voice interpreter across **Android**, **iOS**, and **Web (PWA)**, backed by a hardened **FastAPI** token & simplification service.

## Architecture

- **`android/`** — Native Kotlin + Jetpack Compose Android app:
  - Built-in microphone capture paired with Bluetooth A2DP playback (`AudioManager.MODE_NORMAL` + `USAGE_ALARM` speaker routing).
  - Live Azure Speech Translation + Neural TTS + optional Simple-English rewriting.
  - Listen, Speak (Push-to-Talk), and Hands-Free turn-taking modes.
- **`backend/`** — FastAPI server + Monochrome Split-Card Web App (PWA):
  - `/` — Landing page with animated loading splash.
  - `/login` — Passcode-protected login with `HMAC-SHA256` signed `HttpOnly` session cookies and per-IP brute-force protection.
  - `/app` — Full browser-based DE ↔ EN interpreter (never exposes `AZURE_SPEECH_KEY` to clients).
  - `/token` & `/simplify` — Auth-gated Azure STS token exchange and text simplification proxies.
- **`ios/`** — SwiftUI `LiveInterpreterApp` + `InterpreterCore` Swift Package (verified against `shared/arbiter_test_vectors.json`).
- **`render.yaml`** — One-click Render Blueprint deployment configuration.

## Quick Start (Backend & Web App)

```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env   # Fill in AZURE_SPEECH_KEY, APP_LOGIN_PASSWORD, SESSION_SECRET
uvicorn main:app --host 0.0.0.0 --port 8000
```

Run security & rate-limit tests:

```bash
cd backend
.venv/bin/python -m unittest test_security.py test_rate_limit.py -v
```
