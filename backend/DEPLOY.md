# Deploying the Backend to Azure (HTTPS)

## 1. Azure Container Apps (Recommended for Azure for Students)

```bash
cd /Users/jbuddepu/live-interpreter/backend

# Create a Container Apps environment & deploy directly from source
az containerapp up \
  --name interpreter-backend \
  --resource-group interpreter \
  --location eastasia \
  --source . \
  --ingress external \
  --target-port 8000 \
  --env-vars \
    AZURE_SPEECH_KEY="<YOUR_SPEECH_KEY>" \
    AZURE_SPEECH_REGION="eastasia" \
    APP_API_KEY="<YOUR_RANDOM_APP_KEY>" \
    SIMPLIFY_PROVIDER="none"
```

Azure Container Apps automatically provisions an `https://<app>.azurecontainerapps.io` TLS endpoint.

## 2. Configure the Android Release Build

Add these two lines to `/Users/jbuddepu/live-interpreter/android/local.properties` (never committed):

```properties
APP_API_KEY=<YOUR_RANDOM_APP_KEY>
RELEASE_BACKEND_URL=https://<your-app>.azurecontainerapps.io
```

Then build the release APK:
```bash
cd /Users/jbuddepu/live-interpreter/android
./gradlew assembleRelease
```

Release builds enforce HTTPS (no cleartext networkSecurityConfig) and attach `X-App-Key: BuildConfig.APP_API_KEY` automatically.
