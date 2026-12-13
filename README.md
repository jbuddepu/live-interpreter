# Live Interpreter

Real-time **German ↔ English** speech-to-speech interpreter for **Android** and **Web**, backed by a FastAPI token & simplification service.

---

## Features

- **Real-Time German ↔ English Speech Translation** — Streams microphone audio to Azure AI Speech for low-latency recognition, translation, and neural voice synthesis (`AzureTranslationEngine`, `SpeakTranslationEngine`).
- **Listen & Speak (Push-to-Talk) Modes** — Switch between continuous Listen mode and Push-to-Talk Speak mode (`MainScreen`, `SpeakTranslationEngine`).
- **Bluetooth A2DP + Speaker Audio Routing** — Routes English playback to Bluetooth A2DP/BLE headsets (`DeviceSelector`) while playing German TTS over the phone's built-in speaker via `USAGE_ALARM` (`SpeakerPlaybackHelper`).
- **Web App (`/app`) with Login Gate (`/login`)** — Serves a landing page at `/`, a passcode login page at `/login` (HMAC-SHA256 `HttpOnly` cookie + brute-force lockout), and the browser interpreter at `/app`.
- **Secure Token Broker (`/token`)** — FastAPI exchanges `AZURE_SPEECH_KEY` for short-lived Azure STS tokens (`expires_in: 540s`) so subscription keys never ship in client apps.
- **Customizable Voices & Playback** — English (`en-US`, `en-GB`) and German (`de-DE`) neural voices, playback speed (`0.8x–1.5x`), and adjustable subtitle font size (`TranslationSettings`).
- **Optional Simple-English Mode (`/simplify`)** — Rewrites translated English into simpler phrasing via Azure OpenAI or an OpenAI-compatible endpoint (passes text through unchanged when `SIMPLIFY_PROVIDER=none`).
- **Experimental / In-Progress:**
  - **Hands-Free Conversation Mode (Android)** — Turn-taking arbiter and energy VAD (`HandsFreeEngine`, `HandsFreeArbiter`) are on `main` with unit tests; on-device phone testing is pending.
  - **iOS (`ios/`)** — Includes the `InterpreterCore` Swift Package (tested against `shared/arbiter_test_vectors.json`) and an experimental `LiveInterpreterApp` SwiftUI + `AudioRouteEngine` prototype (not yet a turnkey runnable app; requires manual Xcode + Azure Speech SDK setup).

---

## Architecture

```text
┌───────────────────────────┐       GET /token (X-App-Key / Cookie)      ┌───────────────────────────┐
│   Android App / Web App   │ ─────────────────────────────────────────▶ │     FastAPI Backend       │
│  (Mic, VAD, Arbiter, TTS) │ ◀───────────────────────────────────────── │ (/, /login, /app, /token) │
└─────────────┬─────────────┘       Short-lived Azure STS Token (9m)     └─────────────┬─────────────┘
              │                                                                        │
              │ WSS Speech + Translation                                               │ Optional /simplify
              ▼                                                                        ▼
┌───────────────────────────┐                                            ┌───────────────────────────┐
│   Azure AI Speech SDK     │                                            │ Azure OpenAI / OpenAI API │
└───────────────────────────┘                                            └───────────────────────────┘
```

---

## API Keys & Costs

| Key / Service | Required? | Cost |
| --- | --- | --- |
| **Azure AI Speech** (`AZURE_SPEECH_KEY`, `AZURE_SPEECH_REGION`) | **Yes** | **Free tier (F0)** includes 5 audio hours/month + 0.5M neural TTS chars/month; Pay-As-You-Go beyond that. |
| **OpenAI / Azure OpenAI** (`SIMPLIFY_API_KEY`, `SIMPLIFY_ENDPOINT`) | **No** (optional `/simplify`) | Paid per token by your provider; set `SIMPLIFY_PROVIDER=none` to disable. |

---

## Quickstart

### 1. Run the FastAPI Backend & Web App

```bash
git clone --branch main https://github.com/jbuddepu/live-interpreter.git
cd live-interpreter/backend
python3 -m venv .venv && source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env
```

Edit `backend/.env` and set the required variables:
- `AZURE_SPEECH_KEY` and `AZURE_SPEECH_REGION` (e.g. `eastasia`)
- `APP_LOGIN_PASSWORD` (passcode for `/login` to access `/app`)
- `APP_API_KEY` (shared secret for Android/API `X-App-Key` requests)
- `SESSION_SECRET` (random 64-hex secret for persistent session cookies)

Start the server:

```bash
uvicorn main:app --host 0.0.0.0 --port 8000
```

- Landing page: `http://127.0.0.1:8000/`
- Web app login: `http://127.0.0.1:8000/login` → redirects to `http://127.0.0.1:8000/app`

### 2. Build & Run the Android App

1. Open `android/` in **Android Studio**, or build from the terminal:
   ```bash
   cd android
   ./gradlew assembleDebug
   ```
2. Connect your Android phone via USB and forward port `8000` (recommended for local dev):
   ```bash
   adb reverse tcp:8000 tcp:8000
   ```
   Leave the app's **Backend base URL** at `http://127.0.0.1:8000` (or set it to `http://<your-mac-lan-ip>:8000` on the same Wi-Fi).
3. For release builds (`./gradlew assembleRelease`), add `APP_API_KEY` and `RELEASE_BACKEND_URL` to `android/local.properties` as described in [`backend/DEPLOY.md`](backend/DEPLOY.md). For cloud hosting of the backend, see [`render.yaml`](render.yaml) (Render Blueprint) or [`backend/DEPLOY.md`](backend/DEPLOY.md) (Azure Container Apps).

### 3. Run Tests

```bash
# Backend security & rate-limit tests
cd backend && python -m unittest test_security.py test_rate_limit.py -v

# Android unit tests
cd android && ./gradlew testDebugUnitTest

# Shared Swift core vector tests (experimental iOS core package)
cd ios/InterpreterCore && swift test
```

---

## License

This project is licensed under the [MIT License](LICENSE).
