# Interpreter Token Backend

FastAPI service that exchanges `AZURE_SPEECH_KEY` for short-lived Azure Speech STS tokens (`expires_in: 540` seconds). Never ship the subscription key in the Android app.

## Setup

```bash
cd /Users/jbuddepu/live-interpreter/backend
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env
# Edit .env with your real AZURE_SPEECH_KEY and AZURE_SPEECH_REGION
```

## Run

```bash
uvicorn main:app --host 0.0.0.0 --port 8000
```

## Connect Physical Phone

Option A (USB — recommended for local dev):
```bash
adb reverse tcp:8000 tcp:8000
```
Then leave the app's **Backend base URL** at `http://127.0.0.1:8000`.

Option B (Same Wi-Fi):
Set the app's **Backend base URL** in Debug Settings to `http://<your-mac-lan-ip>:8000`.
