# NEMOTRADE AI — Backend Deployment & Real Binance Spot Guide

## 1. Important Note on HTTP 451 Geo-Restrictions
- **Market Data (Android & Server):** Public Binance Spot price feeds and candlesticks use `https://data-api.binance.vision` first (official Binance public market host without US IP blocks) with automatic failover across `api-gcp.binance.com`, `api1.binance.com`, `api2.binance.com`, and `api.binance.com`.
- **Authenticated Real-Money / Testnet Trading (Cloud Run):** Binance blocks authenticated `/api/v3/account` and `/api/v3/order` requests originating from US IP addresses with **HTTP 451**.
- You **MUST** deploy `/backend` to a Binance-supported Google Cloud region such as **`europe-west2`** (London), **`europe-west1`** (Belgium), or **`asia-southeast1`** (Singapore) — **never** `us-central1` or `us-east1`.

## 2. Security Architecture Summary
- **Zero Secrets in APK:** Neither server `GEMINI_API_KEY` nor Binance Spot API keys/secrets are ever compiled into Android source code or `BuildConfig`. Android AI runs securely via Firebase AI Logic + Firebase App Check.
- **Encrypted Credential Vault:** Binance Spot API keys are submitted over HTTPS with a Firebase Auth ID token + App Check token, validated as Spot-only with withdrawals disabled, and encrypted server-side using AES-256-GCM before storage in `/users/{uid}/vault/binance` (locked via `firestore.rules`).
- **Live Mode Lock:** Live Autonomous Spot trading stays locked until the user explicitly unlocks it in **Capital Management**.

## 3. Deploy the Secure Cloud Trading Backend (Google Cloud Run)
From the project root:
```bash
gcloud builds submit --tag gcr.io/<YOUR_GCP_PROJECT_ID>/nemotrade-backend ./backend
gcloud run deploy nemotrade-backend \
  --image gcr.io/<YOUR_GCP_PROJECT_ID>/nemotrade-backend \
  --region europe-west2 \
  --allow-unauthenticated \
  --set-env-vars FIREBASE_PROJECT_ID=gen-lang-client-0530048392,FIREBASE_DATABASE_ID=ai-studio-android-nemotrad-64c0f589-4ae3-43b3-8bc6-46fe0fde8c85,ENFORCE_APP_CHECK=true \
  --set-secrets GEMINI_API_KEY=gemini-api-key:latest,CREDENTIAL_ENCRYPTION_KEY=nemotrade-vault-key:latest
```
Copy the resulting `https://...run.app` URL into **Control -> Settings & Analytics Lab -> Cloud Backend URL** inside the Android app, then link your Binance Spot API key in **Binance Spot Connection**.

## 4. Build in GitHub (GitHub Actions CI/CD)
This repository includes `.github/workflows/ci-build.yml` to automatically build and test both the Node.js backend and the native Android app on every push to `main`/`master` or via manual **Run workflow** dispatch:
- **Debug APK & Tests (Zero Setup):** Runs automatically using `debug.keystore.base64` (preserving the registered Firebase Auth & App Check SHA-1/SHA-256 certificates) and uploads `nemotrade-ai-debug-apk` (`app-debug.apk`) as a downloadable workflow artifact.
- **Signed Release APK / AAB (Optional):** Add these **GitHub Repository Secrets** under **Settings → Secrets and variables → Actions** (`keyAlias` must be `upload`):
  - `RELEASE_KEYSTORE_BASE64`: Base64-encoded `.jks` upload keystore (`base64 -w 0 my-upload-key.jks`)
  - `STORE_PASSWORD`: Keystore password
  - `KEY_PASSWORD`: Key password
  When configured, the workflow automatically produces and uploads `nemotrade-ai-release-artifacts` (`app-release.apk` and `app-release.aab`).

## 5. Generate Android APK Locally
Debug APK:
```bash
./gradlew :app:assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

Release APK / AAB (with signing environment variables configured):
```bash
./gradlew :app:assembleRelease
./gradlew :app:bundleRelease
```
