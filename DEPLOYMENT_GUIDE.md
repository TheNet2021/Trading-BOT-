# NEMOTRADE AI — Zero-Cost Cloudflare Workers & Android Deployment Guide

> **100% Free Plan Architecture (No Bank Card Required)**
> The backend runs exclusively on **Cloudflare Workers Free Plan** (`https://<worker>.<subdomain>.workers.dev`) using Web Crypto (`AES-256-GCM`, `HMAC-SHA256`, `RS256` JWT verification) and native `fetch` — zero Google Cloud Run, zero Cloud Functions, zero Firebase Blaze billing, and zero credit cards required.

---

## 1. Free-Plan Limits & Honest Constraints
- **Cloudflare Workers Free Plan Allowances:**
  - `100,000` requests/day, `10 ms` CPU time per request, free `*.workers.dev` HTTPS subdomain.
  - **KV Storage (Optional Free Tier):** `100,000` reads/day, `1,000` writes/day, `1 GB` total storage (`NEMOTRADE_KV`) — no card required.
  - **Cron Triggers:** Up to `5` free cron schedules per account.
- **Binance HTTP 451 Geo-Restriction Reality:**
  - Cloudflare Workers run on the Cloudflare edge node (PoP) nearest to your device.
  - Public Binance market data (`https://data-api.binance.vision`) and **Binance Spot Testnet** (`https://testnet.binance.vision`) work globally without US IP blocks.
  - Live Mainnet trading endpoints (`api.binance.com` / `api-gcp.binance.com`) may return **HTTP 451** if your nearest Cloudflare edge PoP is in a Binance-restricted region (such as the US). Workers Free Plan does **not** pin execution to a specific country. Always run **Control → Binance Spot Connection → Run Cloudflare → Binance Diagnostics** inside the app to verify your PoP (`colo`/`country`) before attempting Live Mainnet orders.
- **Security Guarantee:**
  - Binance API secrets, `CREDENTIAL_ENCRYPTION_KEY`, `WORKER_ACCESS_TOKEN`, and server `GEMINI_API_KEY` are stored **only** in Cloudflare Worker Secrets (never inside the Android APK or GitHub).
  - Withdrawal permissions on linked Binance keys are explicitly checked and rejected (`403`) on Mainnet.

---

## 2. Create a Free Cloudflare Account (No Bank Card Needed)
1. On your Android phone browser, open `https://dash.cloudflare.com/sign-up`.
2. Enter your email and a strong password, then verify your email link.
3. Choose a free `*.workers.dev` subdomain when prompted under **Workers & Pages**.
4. **Skip** any billing/card prompts — Workers Free Plan activates without payment details.

---

## 3. Deploy the Worker Directly from Your Android Phone

### Option A: Automatic Deploy via Cloudflare Git Integration (Recommended)
> **IMPORTANT:** Choose **Workers** (*Import a repository* -> *Workers*), **NOT** *Pages*. Cloudflare **Pages** is for static HTML websites and fails when no HTML output directory exists, whereas **Workers** runs `npx wrangler deploy`.

1. In Cloudflare Dashboard, tap **Compute (Workers) → Workers & Pages → Create → Import a repository** (choose **Worker**, not **Pages**).
2. Connect your GitHub account and select your `NEMOTRADE AI` repository.
3. Configure the build settings:
   - **Project / Worker name:** `nemotrade-ai-worker`
   - **Root directory / Path:** `backend` *(or leave at `/` — both root `/` and `backend` now include valid `package.json`, `package-lock.json`, and `wrangler.toml`)*
   - **Build command:** `npm run build` *(optional; Cloudflare also runs `npm clean-install` automatically)*
   - **Deploy command:** `npx wrangler deploy`
4. Tap **Save and Deploy**. Cloudflare builds `/backend/src/worker.ts` and publishes your live HTTPS URL:
   `https://nemotrade-ai-worker.<your-subdomain>.workers.dev`

### Option B: CLI Deploy (Termux on Android or Desktop Terminal)
```bash
cd backend
npm install
npm test
npx wrangler login
npx wrangler deploy
```

---

## 4. Bind Free KV Storage & Set Worker Secrets (Dashboard on Phone)

### Step 4.1 — Create Free KV Namespace (Optional for Persistent Key Linking)
If you want to connect/rotate Binance keys from inside the Android app UI (encrypted with `AES-256-GCM`):
1. In Cloudflare Dashboard, open **Storage & Databases → KV → Create a namespace**.
2. Name it `NEMOTRADE_KV`.
3. Open your Worker (**nemotrade-ai-worker** → **Settings → Bindings → Add → KV Namespace**):
   - **Variable name:** `NEMOTRADE_KV`
   - **KV namespace:** `NEMOTRADE_KV`

*(If you skip KV completely, you can set `BINANCE_API_KEY` + `BINANCE_API_SECRET` directly as Worker Secrets below — zero database needed!)*

### Step 4.2 — Add Encrypted Worker Secrets
Open **nemotrade-ai-worker → Settings → Variables and Secrets → Add** (select type **Secret**, NOT Plaintext):

| Secret Name | Required? | Purpose |
|---|---|---|
| `WORKER_ACCESS_TOKEN` | **Required for PIN `1995`** (and scripts/curl) | Shared secret token entered in Settings → *Worker Access Token*; prevents HTTP 401 when connecting Binance or scanning |
| `CREDENTIAL_ENCRYPTION_KEY` | **Required for KV key connect** (32+ chars) | AES-256-GCM master key for encrypting Binance keys inside `NEMOTRADE_KV` |
| `GEMINI_API_KEY` | **Required for Worker AI routes** (`/api/v1/ai/*`) | Powers AI Chat, Chart Vision, and Quant Signal scans when using Cloudflare Worker AI or GitHub APKs built without `google-services.json` |
| `BINANCE_API_KEY` | Optional (if not using KV connect) | Your Binance Spot Testnet or Mainnet API Key |
| `BINANCE_API_SECRET` | Optional (if not using KV connect) | Your Binance Spot Testnet or Mainnet API Secret |
| `BINANCE_ENV` | Optional (`TESTNET` or `MAINNET`) | Defaults to `TESTNET` when using secret-stored Binance keys |
| `OWNER_UID` | **Required with global Binance secrets + Firebase sign-in** | Your Firebase user uid. Global `BINANCE_API_KEY`/`BINANCE_API_SECRET` Worker Secrets are **owner-only**: without `OWNER_UID` (or `ALLOWED_UIDS`) no Firebase account can use them (fail-closed); worker-token access is unaffected |
| `ALLOWED_UIDS` | Optional (comma-separated) | Extra Firebase uids allowed to use the worker. When set, non-listed Firebase accounts are rejected entirely |
| `GLOBAL_MAX_SINGLE_ORDER_NOTIONAL_USDT` / `GLOBAL_MAX_TOTAL_NOTIONAL_USDT` / `GLOBAL_MAX_OPEN_POSITIONS` | Optional | Global exposure caps across all engines. Defaults: 10000 / 25000 / 10. Raise only deliberately |

> **Safety migration (critical fixes):** after deploying this version, set `OWNER_UID` to your Firebase uid if you use global Binance Worker Secrets with Google Sign-In, otherwise Firebase-authenticated requests will report no Binance credentials (by design). Autonomous LIVE mode now also requires the `NEMOTRADE_KV` binding for durable state.

*(Note: Keep `ALLOWED_ORIGINS` non-wildcard and `ENFORCE_APP_CHECK = "false"` in `wrangler.toml` unless your Android build includes `google-services.json` with App Check enforced.)*

---

## 5. Verify Endpoints After Deployment

### 5.1 Browser Health Check (Public)
Open `https://nemotrade-ai-worker.<your-subdomain>.workers.dev/health` in your phone browser.
Expected HTTP `200` JSON:
```json
{
  "status": "ok",
  "service": "nemotrade-ai-cloudflare-worker",
  "runtime": "cloudflare-workers-free",
  "model": "gemini-4-hydrogen",
  "kvBound": true,
  "binanceSecretsConfigured": true
}
```

### 5.2 Protected Binance Endpoints Check
Unauthenticated requests MUST return `401 Unauthorized`:
```bash
curl -i https://nemotrade-ai-worker.<your-subdomain>.workers.dev/api/binance/status
```
Authenticated check (using `WORKER_ACCESS_TOKEN` or a Firebase ID Token):
```bash
curl -H "Authorization: Bearer <TOKEN>" \
  https://nemotrade-ai-worker.<your-subdomain>.workers.dev/api/binance/diagnostics?env=TESTNET
```

---

## 6. Connect the Worker Inside the NEMOTRADE AI Android App
1. Sign in to the Android app with **Google Sign-In** or **4-Digit Access Code (`1995`)**.
2. Tap **Settings** (top-right gear icon).
3. Under **Cloudflare Worker URL (Free HTTPS)**:
   - Paste `https://nemotrade-ai-worker.<your-subdomain>.workers.dev`
   - If you unlocked via **PIN `1995`**, enter the exact **Worker Access Token** matching your Cloudflare `WORKER_ACCESS_TOKEN` secret.
   - Tap **Save Settings**, then tap **Test Cloudflare Worker Health & Auth** and confirm it reports `Auth=OK`.
4. Tap **Binance Spot Connection**:
   - Tap **Run Cloudflare → Binance Diagnostics** to verify Cloudflare edge PoP (`colo`), latency, and HTTP 451 status.
   - Start with **Spot Testnet** first, verify balances & test order execution, and only unlock **Live Autonomous** mode after verifying your PoP is not geo-restricted.

---

## 7. Build Android APK in GitHub Actions (`.github/workflows/ci-build.yml`)
Every push to `main`/`master` or manual **Run workflow** dispatch automatically executes:
- **`backend-ci`:** `npm ci`, `npm run build`, and `npm test` inside `backend/`.
- **`android-ci`:** `./gradlew :app:testDebugUnitTest` and `./gradlew :app:assembleDebug` using `debug.keystore.base64` (plus optional `GOOGLE_SERVICES_JSON` and release signing secrets), uploading `nemotrade-ai-debug-apk`.
