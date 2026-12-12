import { runWalkForwardBacktest } from "./analyticsEngine";
import { BinanceSpotClient, BinanceGeoRestrictedError } from "./binanceClient";
import { timingSafeEqual, verifyFirebaseAppCheckToken, verifyFirebaseIdToken } from "./cryptoWeb";
import { GeminiAgentClient } from "./geminiAgent";
import { IsolateRateLimiter } from "./rateLimit";
import { DeterministicRiskEngine } from "./riskEngine";
import { FreePlanStorageVault } from "./storageVault";
import { buildTechnicalSnapshot } from "./technicalAnalysis";
import { BinanceEnvironment, ExecutionContextLike, ScheduledEventLike, WorkerEnv } from "./types";

const rateLimiter = new IsolateRateLimiter();
const binanceClient = new BinanceSpotClient();
const riskEngine = new DeterministicRiskEngine();

function parseAllowedOrigins(env: WorkerEnv): string[] {
  return (env.ALLOWED_ORIGINS || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
}

function buildSecurityHeaders(request: Request, env: WorkerEnv): Record<string, string> {
  const origin = request.headers.get("Origin");
  const allowed = parseAllowedOrigins(env);
  const headers: Record<string, string> = {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
  };
  if (origin && allowed.includes(origin)) {
    headers["Access-Control-Allow-Origin"] = origin;
    headers["Access-Control-Allow-Methods"] = "GET, POST, DELETE, OPTIONS";
    headers["Access-Control-Allow-Headers"] = "Authorization, Content-Type, X-Firebase-AppCheck, X-Worker-Token";
    headers["Vary"] = "Origin";
  }
  return headers;
}

function jsonResponse(
  request: Request,
  env: WorkerEnv,
  status: number,
  body: unknown,
  extraHeaders: Record<string, string> = {}
): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...buildSecurityHeaders(request, env),
      ...extraHeaders,
    },
  });
}

function isOriginAllowed(request: Request, env: WorkerEnv): boolean {
  const origin = request.headers.get("Origin");
  if (!origin) return true; // Native Android OkHttp requests send no Origin header
  const allowed = parseAllowedOrigins(env);
  return allowed.includes(origin);
}

async function readJsonBody(request: Request, maxBytes = 64 * 1024): Promise<Record<string, unknown>> {
  const raw = await request.text();
  if (raw.length > maxBytes) throw new Error("Request payload too large.");
  if (!raw.trim()) return {};
  const parsed = JSON.parse(raw);
  if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
    throw new Error("Expected JSON object body.");
  }
  return parsed as Record<string, unknown>;
}

async function authenticateRequest(request: Request, env: WorkerEnv): Promise<{ uid: string }> {
  const workerTokenHeader = (request.headers.get("X-Worker-Token") || "").trim();
  const authHeader = (request.headers.get("Authorization") || "").trim();
  const bearerToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";

  const configuredAccessToken = (env.WORKER_ACCESS_TOKEN || "").trim();
  const candidateAccessToken = workerTokenHeader || bearerToken;
  if (configuredAccessToken && candidateAccessToken && timingSafeEqual(candidateAccessToken, configuredAccessToken)) {
    return { uid: "worker_owner" };
  }

  if (workerTokenHeader || (bearerToken && bearerToken.split(".").length !== 3)) {
    if (!configuredAccessToken) {
      throw new Error(
        "Cloudflare WORKER_ACCESS_TOKEN secret is not set. Add WORKER_ACCESS_TOKEN in Cloudflare Dashboard -> Settings -> Variables and Secrets."
      );
    }
    throw new Error("Worker Access Token mismatch. Verify Settings -> Worker Access Token matches Cloudflare WORKER_ACCESS_TOKEN.");
  }

  if (!bearerToken) {
    throw new Error("Missing Authorization Bearer token or X-Worker-Token.");
  }

  const projectId = (env.FIREBASE_PROJECT_ID || "gen-lang-client-0530048392").trim();
  const verified = await verifyFirebaseIdToken(bearerToken, projectId);

  if (env.ENFORCE_APP_CHECK === "true") {
    const appCheckToken = (request.headers.get("X-Firebase-AppCheck") || "").trim();
    if (!appCheckToken) {
      throw new Error("Missing X-Firebase-AppCheck token.");
    }
    const projectNumber = (env.FIREBASE_PROJECT_NUMBER || "20471000663").trim();
    await verifyFirebaseAppCheckToken(appCheckToken, projectNumber);
  }

  return { uid: verified.uid };
}

function validateSymbol(raw: unknown): string {
  const s = String(raw || "").trim().toUpperCase();
  if (!/^[A-Z0-9]{4,16}$/.test(s)) throw new Error("Invalid trading symbol.");
  return s;
}

function mapBinanceErrorStatus(err: unknown): number {
  if (err instanceof BinanceGeoRestrictedError) return 451;
  const msg = err instanceof Error ? err.message : "";
  if (msg.includes("(451)")) return 451;
  return 502;
}

export default {
  async fetch(request: Request, env: WorkerEnv, _ctx: ExecutionContextLike): Promise<Response> {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    const method = request.method.toUpperCase();

    if (!isOriginAllowed(request, env)) {
      return jsonResponse(request, env, 403, { error: "Origin not allowed by CORS policy." });
    }

    if (method === "OPTIONS") {
      return new Response(null, { status: 204, headers: buildSecurityHeaders(request, env) });
    }

    // Public Health Check (no secrets exposed)
    if (method === "GET" && path === "/health") {
      return jsonResponse(request, env, 200, {
        status: "ok",
        service: "nemotrade-ai-cloudflare-worker",
        runtime: "cloudflare-workers-free",
        model: GeminiAgentClient.sanitizeSupportedModel(env.GEMINI_MODEL || "gemini-4-hydrogen"),
        kvBound: Boolean(env.NEMOTRADE_KV),
        binanceSecretsConfigured: Boolean(env.BINANCE_API_KEY && env.BINANCE_API_SECRET),
        timestamp: new Date().toISOString(),
      });
    }

    // Rate limiting by IP + bucket
    const clientIp = request.headers.get("CF-Connecting-IP") || "local";
    const isSensitiveMutation = method === "POST" || method === "DELETE";
    const limitResult = rateLimiter.check(
      `${clientIp}:${isSensitiveMutation ? "write" : "read"}`,
      isSensitiveMutation ? 20 : 90,
      60_000
    );
    if (!limitResult.allowed) {
      return jsonResponse(
        request,
        env,
        429,
        { error: "Rate limit exceeded. Slow down requests." },
        { "Retry-After": String(limitResult.retryAfterSec) }
      );
    }

    // Authenticate all /api/* routes
    let uid: string;
    try {
      const auth = await authenticateRequest(request, env);
      uid = auth.uid;
    } catch (err) {
      return jsonResponse(request, env, 401, {
        error: "Unauthorized",
        detail: err instanceof Error ? err.message : "Authentication failed",
      });
    }

    const vault = new FreePlanStorageVault(env);

    try {
      // --- Public Binance Market Data Proxy (Spot & USD-M Futures) ---
      if (method === "GET" && path === "/api/v1/markets/tickers") {
        const rawSymbols = url.searchParams.get("symbols") || "BTCUSDT,ETHUSDT,SOLUSDT,BNBUSDT";
        const symbols = rawSymbols
          .split(",")
          .map((s) => s.trim().toUpperCase())
          .filter((s) => /^[A-Z0-9]{4,16}$/.test(s))
          .slice(0, 15);
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const market = url.searchParams.get("market") === "FUTURES" ? "FUTURES" : "SPOT";
        const cleanSyms = symbols.length ? symbols : ["BTCUSDT"];
        const tickers =
          market === "FUTURES"
            ? await binanceClient.getFutures24hTickers(cleanSyms, binEnv)
            : await binanceClient.get24hTickers(cleanSyms, binEnv);
        return jsonResponse(request, env, 200, { market, tickers });
      }

      if (method === "GET" && path === "/api/v1/markets/klines") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const interval = url.searchParams.get("interval") || "1h";
        const limit = Math.min(200, Math.max(20, Number(url.searchParams.get("limit") || 80)));
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const market = url.searchParams.get("market") === "FUTURES" ? "FUTURES" : "SPOT";
        const candles =
          market === "FUTURES"
            ? await binanceClient.getFuturesKlines(symbol, interval, limit, binEnv)
            : await binanceClient.getKlines(symbol, interval, limit, binEnv);
        return jsonResponse(request, env, 200, { market, symbol, interval, candles });
      }

      // --- Binance Connectivity Diagnostics & Exchange Info ---
      if (method === "GET" && path === "/api/binance/diagnostics") {
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const hosts = await binanceClient.diagnoseConnectivity(binEnv);
        const anyGeo451 = hosts.some((h) => h.geoRestricted451);
        const tradingReachable = hosts.some((h) => h.ok && !h.host.includes("data-api"));
        return jsonResponse(request, env, 200, {
          environment: binEnv,
          cloudflareColo: (request as Request & { cf?: { colo?: string; country?: string } }).cf?.colo || "UNKNOWN",
          cloudflareCountry: (request as Request & { cf?: { country?: string } }).cf?.country || "UNKNOWN",
          tradingReachable,
          geoRestrictedDetected: anyGeo451,
          hosts,
        });
      }

      if (method === "GET" && path === "/api/binance/exchange-info") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const market = url.searchParams.get("market") === "FUTURES" ? "FUTURES" : "SPOT";
        const filters =
          market === "FUTURES"
            ? await binanceClient.getFuturesSymbolFilters(symbol, binEnv)
            : await binanceClient.getSymbolFilters(symbol, binEnv);
        return jsonResponse(request, env, 200, filters);
      }

      // --- Binance Account, Status, Connect, Balances, Orders, Trades ---
      if (method === "GET" && path === "/api/binance/status") {
        const st = await vault.getStatus(uid);
        return jsonResponse(request, env, 200, st);
      }

      if (method === "POST" && path === "/api/v1/binance/connect") {
        const body = await readJsonBody(request);
        const apiKey = String(body.apiKey || "").trim();
        const apiSecret = String(body.apiSecret || "").trim();
        const environment: BinanceEnvironment = body.environment === "MAINNET" ? "MAINNET" : "TESTNET";

        if (apiKey.length < 16 || apiKey.length > 128 || apiSecret.length < 16 || apiSecret.length > 128) {
          return jsonResponse(request, env, 400, { error: "API Key and Secret must be 16-128 characters." });
        }

        const verification = await binanceClient.verifySpotAccountAndPermissions(apiKey, apiSecret, environment);
        if (!verification.restrictions.spotEnabled) {
          return jsonResponse(request, env, 403, {
            error: verification.restrictions.spotRestrictionReason || "Binance key does not have SPOT trading enabled.",
          });
        }
        if (!verification.restrictions.withdrawalsDisabled) {
          return jsonResponse(request, env, 403, {
            error: "SECURITY REJECTION: Disable withdrawal permissions on your Binance API key before connecting.",
          });
        }

        const status = await vault.saveEncryptedCredentials(
          uid,
          apiKey,
          apiSecret,
          environment,
          verification.balances.length,
          Boolean(verification.restrictions.futuresEnabled)
        );
        return jsonResponse(request, env, 200, {
          connected: true,
          environment,
          maskedApiKey: status.maskedApiKey,
          balances: verification.balances,
          restrictions: verification.restrictions,
          storageBackend: status.storageBackend,
        });
      }

      if (method === "DELETE" && path === "/api/v1/binance/disconnect") {
        await vault.disconnect(uid);
        return jsonResponse(request, env, 200, { disconnected: true });
      }

      if (method === "GET" && (path === "/api/v1/binance/balances" || path === "/api/binance/balances" || path === "/api/binance/account")) {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, {
            error: "No Binance Spot API credentials configured. Connect keys or set BINANCE_API_KEY/BINANCE_API_SECRET Worker Secrets.",
          });
        }
        const account = await binanceClient.verifySpotAccountAndPermissions(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        return jsonResponse(request, env, 200, {
          environment: creds.environment,
          canTrade: account.canTrade,
          balances: account.balances,
          restrictions: account.restrictions,
        });
      }

      if (method === "GET" && path === "/api/binance/futures/account") {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, { error: "No Binance API credentials configured." });
        }
        const futuresAccount = await binanceClient.getFuturesAccount(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        return jsonResponse(request, env, 200, futuresAccount);
      }

      if (method === "POST" && path === "/api/binance/futures/leverage") {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, { error: "No Binance API credentials configured." });
        }
        const body = await readJsonBody(request);
        const symbol = validateSymbol(body.symbol);
        const leverage = Math.min(20, Math.max(1, Math.round(Number(body.leverage || 3))));
        const marginType = body.marginType === "CROSSED" ? "CROSSED" : "ISOLATED";
        const updated = await binanceClient.setFuturesLeverageAndMargin(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol,
          leverage,
          marginType
        );
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "GET" && path === "/api/binance/orders") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symParam = url.searchParams.get("symbol");
        const symbol = symParam ? validateSymbol(symParam) : undefined;
        const market = url.searchParams.get("market") === "FUTURES" ? "FUTURES" : "SPOT";
        const orders =
          market === "FUTURES"
            ? await binanceClient.getFuturesOpenOrders(creds.apiKey, creds.apiSecret, creds.environment, symbol)
            : await binanceClient.getOpenOrders(creds.apiKey, creds.apiSecret, creds.environment, symbol);
        return jsonResponse(request, env, 200, { environment: creds.environment, market, orders });
      }

      if (method === "POST" && path === "/api/binance/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const body = await readJsonBody(request);
        const marketCategory = body.marketCategory === "FUTURES" ? "FUTURES" : "SPOT";
        const symbol = validateSymbol(body.symbol);
        const side = body.side === "SELL" || body.side === "SHORT" ? "SELL" : body.side === "BUY" || body.side === "LONG" ? "BUY" : null;
        if (!side) return jsonResponse(request, env, 400, { error: "side must be BUY/LONG or SELL/SHORT." });

        const rawType = String(body.type || "MARKET").toUpperCase();
        const type =
          rawType === "LIMIT" || rawType === "STOP_LOSS_LIMIT" || rawType === "STOP" ? rawType : "MARKET";
        let quantity = Number(body.quantity || 0);
        const notionalUsdt = Number(body.notionalUsdt || 0);
        const minNotional = marketCategory === "FUTURES" ? 5 : 10;
        const price = body.price !== undefined && Number(body.price) > 0 ? Number(body.price) : undefined;
        const stopPrice = body.stopPrice !== undefined && Number(body.stopPrice) > 0 ? Number(body.stopPrice) : undefined;
        const leverage = Math.min(20, Math.max(1, Math.round(Number(body.leverage || 3))));
        const marginType = body.marginType === "CROSSED" ? "CROSSED" : "ISOLATED";
        const reduceOnly = body.reduceOnly === true;

        if ((!Number.isFinite(quantity) || quantity <= 0) && Number.isFinite(notionalUsdt) && notionalUsdt >= minNotional) {
          const refPrice =
            price ||
            (marketCategory === "FUTURES"
              ? (await binanceClient.getFutures24hTickers([symbol], creds.environment))[0]?.lastPrice
              : (await binanceClient.get24hTickers([symbol], creds.environment))[0]?.lastPrice) ||
            0;
          if (refPrice > 0) quantity = notionalUsdt / refPrice;
        }
        if (!Number.isFinite(quantity) || quantity <= 0) {
          return jsonResponse(request, env, 400, {
            error: `Provide positive quantity or notionalUsdt >= ${minNotional}.`,
          });
        }

        const check = await binanceClient.verifySpotAccountAndPermissions(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        if (!check.restrictions.withdrawalsDisabled) {
          return jsonResponse(request, env, 403, { error: "Binance key failed no-withdrawal safety check." });
        }
        if (marketCategory === "SPOT" && !check.restrictions.spotEnabled) {
          return jsonResponse(request, env, 403, { error: "Binance key does not have Spot trading enabled." });
        }

        const result =
          marketCategory === "FUTURES"
            ? await binanceClient.placeFuturesOrder(creds.apiKey, creds.apiSecret, creds.environment, {
                symbol,
                side,
                type: type === "STOP_LOSS_LIMIT" ? "STOP" : (type as "MARKET" | "LIMIT" | "STOP"),
                quantity,
                price,
                stopPrice,
                leverage,
                marginType,
                reduceOnly,
              })
            : await binanceClient.placeSpotOrder(creds.apiKey, creds.apiSecret, creds.environment, {
                symbol,
                side,
                type: type === "STOP" ? "STOP_LOSS_LIMIT" : (type as "MARKET" | "LIMIT" | "STOP_LOSS_LIMIT"),
                quantity,
                price,
                stopPrice,
              });
        return jsonResponse(request, env, 200, { environment: creds.environment, marketCategory, order: result });
      }

      if (method === "DELETE" && path === "/api/binance/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symbol = validateSymbol(url.searchParams.get("symbol"));
        const orderId = String(url.searchParams.get("orderId") || "").trim();
        const market = url.searchParams.get("market") === "FUTURES" ? "FUTURES" : "SPOT";
        if (!/^[0-9]{1,30}$/.test(orderId)) {
          return jsonResponse(request, env, 400, { error: "Valid numeric orderId query param required." });
        }
        const canceled =
          market === "FUTURES"
            ? await binanceClient.cancelFuturesOrder(creds.apiKey, creds.apiSecret, creds.environment, symbol, orderId)
            : await binanceClient.cancelOrder(creds.apiKey, creds.apiSecret, creds.environment, symbol, orderId);
        return jsonResponse(request, env, 200, canceled);
      }

      if (method === "GET" && path === "/api/binance/trades") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const limit = Math.min(100, Math.max(1, Number(url.searchParams.get("limit") || 40)));
        const market = url.searchParams.get("market") === "FUTURES" ? "FUTURES" : "SPOT";
        const trades =
          market === "FUTURES"
            ? await binanceClient.getFuturesTrades(creds.apiKey, creds.apiSecret, creds.environment, symbol, limit)
            : await binanceClient.getMyTrades(creds.apiKey, creds.apiSecret, creds.environment, symbol, limit);
        return jsonResponse(request, env, 200, { environment: creds.environment, market, symbol, trades });
      }

      // --- Autonomous AI & Engine Endpoints ---
      if (method === "POST" && path === "/api/v1/ai/test-connection") {
        const model = GeminiAgentClient.sanitizeSupportedModel(env.GEMINI_MODEL || "gemini-4-hydrogen");
        const agent = new GeminiAgentClient(
          (env.GEMINI_API_KEY || "").trim(),
          (env.GEMINI_BASE_URL || "https://generativelanguage.googleapis.com/v1beta").trim(),
          model
        );
        const status = await agent.testConnectivity();
        return jsonResponse(request, env, status.ok ? 200 : 502, status);
      }

      if (method === "POST" && path === "/api/v1/ai/chat") {
        const body = await readJsonBody(request, 128 * 1024);
        const question = String(body.question || "").trim();
        if (!question) {
          return jsonResponse(request, env, 400, { error: "Question is required." });
        }
        const contextSummary = String(body.contextSummary || "");
        const rawHistory = Array.isArray(body.history) ? body.history : [];
        const history = rawHistory
          .filter((h): h is Record<string, unknown> => typeof h === "object" && h !== null)
          .map((h) => ({ isUser: Boolean(h.isUser), text: String(h.text || "") }));

        const model = GeminiAgentClient.sanitizeSupportedModel(
          String(body.modelId || env.GEMINI_MODEL || "gemini-4-hydrogen")
        );
        const agent = new GeminiAgentClient(
          (env.GEMINI_API_KEY || "").trim(),
          (env.GEMINI_BASE_URL || "https://generativelanguage.googleapis.com/v1beta").trim(),
          model
        );
        const result = await agent.chatWithContext(question, contextSummary, history);
        return jsonResponse(request, env, 200, result);
      }

      if (method === "POST" && path === "/api/v1/ai/vision") {
        const body = await readJsonBody(request, 2 * 1024 * 1024);
        const imageBase64 = String(body.imageBase64 || "").trim();
        if (imageBase64.length < 32) {
          return jsonResponse(request, env, 400, { error: "Base64 chart image is required." });
        }
        const model = GeminiAgentClient.sanitizeSupportedModel(
          String(body.modelId || env.GEMINI_MODEL || "gemini-4-hydrogen")
        );
        const agent = new GeminiAgentClient(
          (env.GEMINI_API_KEY || "").trim(),
          (env.GEMINI_BASE_URL || "https://generativelanguage.googleapis.com/v1beta").trim(),
          model
        );
        const result = await agent.analyzeChartVision({
          imageBase64,
          mimeType: String(body.mimeType || "image/jpeg"),
          note: String(body.note || ""),
          liveTickerContext: String(body.liveTickerContext || ""),
          minConfidence: Number(body.minConfidence || 0.7),
          minRiskRewardRatio: Number(body.minRiskRewardRatio || 1.6),
        });
        return jsonResponse(request, env, 200, result);
      }

      if (method === "POST" && path === "/api/v1/ai/analyze-now") {
        const body = await readJsonBody(request);
        const symbols = Array.isArray(body.symbols)
          ? body.symbols.map((s) => validateSymbol(s)).slice(0, 6)
          : ["BTCUSDT", "ETHUSDT", "SOLUSDT"];
        const allocatedCapitalUsdt = Math.max(0, Number(body.allocatedCapitalUsdt || 0));
        const marketCategory = body.marketCategory === "FUTURES" ? "FUTURES" : "SPOT";
        const futuresLeverage = marketCategory === "FUTURES" ? Math.min(20, Math.max(1, Math.round(Number(body.futuresLeverage || 3)))) : 1;
        const runtime = await vault.getEngineRuntime(uid);
        const requestedMode =
          body.tradingMode === "TESTNET" || body.tradingMode === "LIVE" || body.tradingMode === "PAPER"
            ? body.tradingMode
            : runtime.activeMode;
        const effectiveStatus =
          runtime.status === "EMERGENCY_HALT"
            ? "EMERGENCY_HALT"
            : body.engineRunning === true || runtime.status === "RUNNING"
              ? "RUNNING"
              : "STOPPED";
        const envMode: BinanceEnvironment = requestedMode === "TESTNET" ? "TESTNET" : "MAINNET";

        const tickers =
          marketCategory === "FUTURES"
            ? await binanceClient.getFutures24hTickers(symbols, envMode)
            : await binanceClient.get24hTickers(symbols, envMode);
        const snapshots = await Promise.all(
          tickers.map(async (t) => {
            const klines =
              marketCategory === "FUTURES"
                ? await binanceClient.getFuturesKlines(t.symbol, "1h", 80, envMode)
                : await binanceClient.getKlines(t.symbol, "1h", 80, envMode);
            return buildTechnicalSnapshot(t.symbol, klines, t.priceChangePercent, t.quoteVolume);
          })
        );

        const model = GeminiAgentClient.sanitizeSupportedModel(env.GEMINI_MODEL || "gemini-4-hydrogen");
        const agent = new GeminiAgentClient(
          (env.GEMINI_API_KEY || "").trim(),
          (env.GEMINI_BASE_URL || "https://generativelanguage.googleapis.com/v1beta").trim(),
          model
        );
        const { decision, modelUsed } = await agent.analyzeMarkets({
          snapshots,
          allocatedCapitalUsdt,
          usedCapitalUsdt: runtime.allocatedUsedUsdt,
          openPositionSymbols: [],
          recentPerformanceSummary: `Daily PnL: ${runtime.dailyPnlUsdt.toFixed(2)} USDT`,
          minConfidence: Number(body.minConfidence || 0.7),
          allowNoTrade: body.allowNoTrade !== false,
          marketCategory,
          futuresLeverage,
        });

        const validation = riskEngine.validateProposal(
          decision,
          {
            allocatedCapitalUsdt,
            tradingMode: requestedMode,
            liveModeUnlocked: body.liveModeUnlocked === true,
            marketCategory,
            futuresLeverage,
            maxRiskPerTradePct: Number(body.maxRiskPerTradePct || 1.5),
            maxDailyLossPct: Number(body.maxDailyLossPct || 5.0),
            maxOpenPositions: Number(body.maxOpenPositions || 4),
            maxExposurePct: Number(body.maxExposurePct || 60.0),
            minRiskRewardRatio: Number(body.minRiskRewardRatio || 1.5),
          },
          {
            status: effectiveStatus,
            allocatedUsedUsdt: runtime.allocatedUsedUsdt,
            dailyPnlUsdt: runtime.dailyPnlUsdt,
            openPositionsCount: runtime.openPositionsCount,
            openSymbols: [],
            recentOrderTimestampsMs: {},
          }
        );

        runtime.status = effectiveStatus;
        runtime.activeMode = requestedMode;
        runtime.cycleCount += 1;
        runtime.lastCycleTimestampMs = Date.now();
        runtime.lastActionSummary = `${decision.action} ${decision.symbol} via ${modelUsed} (${validation.approved ? "APPROVED" : "BLOCKED"})`;
        await vault.saveEngineRuntime(runtime);

        return jsonResponse(request, env, 200, {
          decision,
          approved: validation.approved,
          reason: validation.reason,
          modelUsed,
        });
      }

      if (method === "POST" && path === "/api/v1/engine/start") {
        const body = await readJsonBody(request);
        const mode = body.mode === "TESTNET" || body.mode === "LIVE" ? body.mode : "PAPER";
        if (mode !== "PAPER") {
          const creds = await vault.getCredentials(uid);
          if (!creds) {
            return jsonResponse(request, env, 400, {
              started: false,
              message: "Connect Binance Spot credentials before starting Testnet/Live engine.",
            });
          }
          await binanceClient.verifySpotAccountAndPermissions(creds.apiKey, creds.apiSecret, creds.environment);
        } else {
          await binanceClient.get24hTickers(["BTCUSDT"], "MAINNET");
        }
        const runtime = await vault.getEngineRuntime(uid);
        runtime.status = "RUNNING";
        runtime.activeMode = mode;
        runtime.lastCycleTimestampMs = Date.now();
        runtime.lastActionSummary = `Worker engine verified and set to RUNNING (${mode}).`;
        await vault.saveEngineRuntime(runtime);
        return jsonResponse(request, env, 200, {
          started: true,
          message: `Cloudflare Worker engine active in ${mode} mode.`,
        });
      }

      if (method === "POST" && (path === "/api/v1/engine/stop" || path === "/api/v1/engine/emergency-stop")) {
        const emergency = path.endsWith("emergency-stop");
        const runtime = await vault.getEngineRuntime(uid);
        runtime.status = emergency ? "EMERGENCY_HALT" : "STOPPED";
        runtime.lastActionSummary = emergency
          ? "EMERGENCY STOP activated: automated execution halted."
          : "STOP AI activated.";
        await vault.saveEngineRuntime(runtime);
        return jsonResponse(request, env, 200, {
          status: runtime.status,
          message: emergency ? "Emergency stop activated on Cloudflare Worker." : "Engine stopped cleanly.",
        });
      }

      if (method === "POST" && path === "/api/v1/analytics/walk-forward") {
        const body = await readJsonBody(request);
        const symbol = validateSymbol(body.symbol || "BTCUSDT");
        const timeframe = ["15m", "1h", "4h", "1d"].includes(String(body.timeframe))
          ? String(body.timeframe)
          : "1h";
        const fastEma = Math.min(30, Math.max(3, Math.round(Number(body.fastEma || 9))));
        const slowEma = Math.min(100, Math.max(10, Math.round(Number(body.slowEma || 21))));
        const rsiBuyMax = Math.min(80, Math.max(40, Number(body.rsiBuyMax || 65)));
        const stopLossPct = Math.min(15, Math.max(0.5, Number(body.stopLossPct || 2.0)));
        const takeProfitPct = Math.min(40, Math.max(1.0, Number(body.takeProfitPct || 4.5)));
        const strategyName = String(body.strategyName || "EMA 9/21").slice(0, 80);

        const candles = await binanceClient.getKlines(symbol, timeframe, 300, "MAINNET");
        const report = runWalkForwardBacktest(candles, {
          strategyName,
          symbol,
          timeframe,
          fastEma,
          slowEma,
          rsiBuyMax,
          stopLossPct,
          takeProfitPct,
        });
        return jsonResponse(request, env, 200, report);
      }

      return jsonResponse(request, env, 404, { error: `Route not found: ${method} ${path}` });
    } catch (err) {
      const status = mapBinanceErrorStatus(err);
      return jsonResponse(request, env, status, {
        error: err instanceof Error ? err.message : "Worker request failed",
        geoRestricted: status === 451,
      });
    }
  },

  async scheduled(_event: ScheduledEventLike, env: WorkerEnv, ctx: ExecutionContextLike): Promise<void> {
    ctx.waitUntil(
      binanceClient.get24hTickers(["BTCUSDT"], "MAINNET").catch(() => {
        // Non-fatal free-tier cron heartbeat
      })
    );
    void env;
  },
};
