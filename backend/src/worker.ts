import { runWalkForwardBacktest } from "./analyticsEngine";
import { BinanceFuturesClient, BinanceGeoRestrictedError } from "./binanceClient";
import { timingSafeEqual, verifyFirebaseAppCheckToken, verifyFirebaseIdToken } from "./cryptoWeb";
import { GeminiAgentClient } from "./geminiAgent";
import { IsolateRateLimiter } from "./rateLimit";
import { DeterministicRiskEngine } from "./riskEngine";
import { FreePlanStorageVault } from "./storageVault";
import { buildTechnicalSnapshot } from "./technicalAnalysis";
import { BinanceEnvironment, ExecutionContextLike, ScheduledEventLike, WorkerEnv } from "./types";

const rateLimiter = new IsolateRateLimiter();
const binanceClient = new BinanceFuturesClient();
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
  if (!origin) return true;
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
  if (!/^[A-Z0-9]{4,16}$/.test(s)) throw new Error("Invalid USD-M Futures symbol.");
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

    // Public Health Check
    if (method === "GET" && path === "/health") {
      return jsonResponse(request, env, 200, {
        status: "ok",
        service: "nemotrade-ai-usd-m-futures-worker",
        market: "FUTURES",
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
      isSensitiveMutation ? 24 : 100,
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
      // --- Public Binance USD-M Futures Market Data Proxy ---
      if (method === "GET" && (path === "/api/v1/markets/tickers" || path === "/api/v1/markets/explorer")) {
        const rawSymbols = url.searchParams.get("symbols") || "";
        const symbols = rawSymbols
          ? rawSymbols
              .split(",")
              .map((s) => s.trim().toUpperCase())
              .filter((s) => /^[A-Z0-9]{4,16}$/.test(s))
              .slice(0, 25)
          : path === "/api/v1/markets/explorer"
          ? []
          : ["BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT"];
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const tickers = await binanceClient.getFutures24hTickers(symbols, binEnv);
        return jsonResponse(request, env, 200, { market: "FUTURES", tickers });
      }

      if (method === "GET" && path === "/api/v1/markets/klines") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const interval = url.searchParams.get("interval") || "1h";
        const limit = Math.min(250, Math.max(20, Number(url.searchParams.get("limit") || 80)));
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const candles = await binanceClient.getFuturesKlines(symbol, interval, limit, binEnv);
        return jsonResponse(request, env, 200, { market: "FUTURES", symbol, interval, candles });
      }

      if (method === "GET" && path === "/api/v1/markets/depth") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const limit = Math.min(50, Math.max(5, Number(url.searchParams.get("limit") || 20)));
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const depth = await binanceClient.getFuturesOrderBook(symbol, limit, binEnv);
        return jsonResponse(request, env, 200, depth);
      }

      if (method === "GET" && path === "/api/v1/markets/trades") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const limit = Math.min(50, Math.max(5, Number(url.searchParams.get("limit") || 25)));
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const trades = await binanceClient.getFuturesRecentTrades(symbol, limit, binEnv);
        return jsonResponse(request, env, 200, { symbol, trades });
      }

      if (method === "GET" && path === "/api/v1/markets/funding") {
        const rawSymbols = url.searchParams.get("symbols") || "";
        const symbols = rawSymbols
          ? rawSymbols
              .split(",")
              .map((s) => s.trim().toUpperCase())
              .filter((s) => /^[A-Z0-9]{4,16}$/.test(s))
              .slice(0, 40)
          : [];
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const rates = await binanceClient.getFuturesFundingRates(symbols, binEnv);
        return jsonResponse(request, env, 200, { market: "FUTURES", rates });
      }

      // --- Binance Futures Connectivity Diagnostics & Exchange Info ---
      if (method === "GET" && path === "/api/binance/diagnostics") {
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const hosts = await binanceClient.diagnoseConnectivity(binEnv);
        const anyGeo451 = hosts.some((h) => h.geoRestricted451);
        const tradingReachable = hosts.some((h) => h.ok);
        return jsonResponse(request, env, 200, {
          environment: binEnv,
          market: "FUTURES",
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
        const filters = await binanceClient.getFuturesSymbolFilters(symbol, binEnv);
        return jsonResponse(request, env, 200, filters);
      }

      // --- Binance USD-M Futures Account, Status, Connect, Balances, Orders, Trades ---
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

        const verification = await binanceClient.verifyFuturesAccountAndPermissions(apiKey, apiSecret, environment);
        if (!verification.restrictions.withdrawalsDisabled) {
          return jsonResponse(request, env, 403, {
            error: "SECURITY REJECTION: Disable withdrawal permissions on your Binance API key before connecting.",
          });
        }
        if (!verification.restrictions.futuresEnabled) {
          return jsonResponse(request, env, 403, {
            error:
              verification.restrictions.futuresRestrictionReason ||
              "Binance key does not have USD-M Futures trading enabled.",
          });
        }

        const status = await vault.saveEncryptedCredentials(
          uid,
          apiKey,
          apiSecret,
          environment,
          verification.balances.length,
          true,
          verification.futuresAccount.totalWalletBalance,
          verification.futuresAccount.availableBalance
        );
        return jsonResponse(request, env, 200, {
          connected: true,
          environment,
          maskedApiKey: status.maskedApiKey,
          balances: verification.balances,
          futuresAccount: verification.futuresAccount,
          restrictions: verification.restrictions,
          storageBackend: status.storageBackend,
        });
      }

      if (method === "DELETE" && path === "/api/v1/binance/disconnect") {
        await vault.disconnect(uid);
        return jsonResponse(request, env, 200, { disconnected: true });
      }

      if (
        method === "GET" &&
        (path === "/api/v1/binance/balances" || path === "/api/binance/balances" || path === "/api/binance/account")
      ) {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, {
            error:
              "No Binance USD-M Futures API credentials configured. Connect keys or set BINANCE_API_KEY/BINANCE_API_SECRET Worker Secrets.",
          });
        }
        const verification = await binanceClient.verifyFuturesAccountAndPermissions(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        return jsonResponse(request, env, 200, {
          environment: creds.environment,
          canTrade: verification.canTrade,
          balances: verification.balances,
          futuresAccount: verification.futuresAccount,
          restrictions: verification.restrictions,
        });
      }

      if (method === "GET" && path === "/api/binance/futures/account") {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, { error: "No Binance USD-M Futures API credentials configured." });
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
        const leverage = Math.min(20, Math.max(1, Math.round(Number(body.leverage || 5))));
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
        const orders = await binanceClient.getFuturesOpenOrders(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol
        );
        return jsonResponse(request, env, 200, { environment: creds.environment, market: "FUTURES", orders });
      }

      if (method === "POST" && path === "/api/binance/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const body = await readJsonBody(request);
        const symbol = validateSymbol(body.symbol);
        const side =
          body.side === "SELL" || body.side === "SHORT"
            ? "SELL"
            : body.side === "BUY" || body.side === "LONG"
            ? "BUY"
            : null;
        if (!side) return jsonResponse(request, env, 400, { error: "side must be BUY/LONG or SELL/SHORT." });

        const rawType = String(body.type || "MARKET").toUpperCase();
        const type =
          rawType === "LIMIT" ||
          rawType === "STOP_LOSS_LIMIT" ||
          rawType === "STOP" ||
          rawType === "STOP_MARKET" ||
          rawType === "TAKE_PROFIT_MARKET"
            ? rawType
            : "MARKET";

        let quantity = Number(body.quantity || 0);
        const notionalUsdt = Number(body.notionalUsdt || 0);
        const minNotional = 5;
        const price = body.price !== undefined && Number(body.price) > 0 ? Number(body.price) : undefined;
        const stopPrice = body.stopPrice !== undefined && Number(body.stopPrice) > 0 ? Number(body.stopPrice) : undefined;
        const stopLoss = body.stopLoss !== undefined && Number(body.stopLoss) > 0 ? Number(body.stopLoss) : undefined;
        const takeProfit = body.takeProfit !== undefined && Number(body.takeProfit) > 0 ? Number(body.takeProfit) : undefined;
        const leverage = Math.min(20, Math.max(1, Math.round(Number(body.leverage || 5))));
        const marginType = body.marginType === "CROSSED" ? "CROSSED" : "ISOLATED";
        const reduceOnly = body.reduceOnly === true;

        if ((!Number.isFinite(quantity) || quantity <= 0) && Number.isFinite(notionalUsdt) && notionalUsdt >= minNotional) {
          const refPrice =
            price || (await binanceClient.getFutures24hTickers([symbol], creds.environment))[0]?.lastPrice || 0;
          if (refPrice > 0) quantity = notionalUsdt / refPrice;
        }
        if (!Number.isFinite(quantity) || quantity <= 0) {
          return jsonResponse(request, env, 400, {
            error: `Provide positive quantity or Futures notionalUsdt >= ${minNotional}.`,
          });
        }

        const check = await binanceClient.verifyFuturesAccountAndPermissions(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        if (!check.restrictions.withdrawalsDisabled) {
          return jsonResponse(request, env, 403, { error: "Binance key failed no-withdrawal safety check." });
        }
        if (!check.restrictions.futuresEnabled) {
          return jsonResponse(request, env, 403, { error: "Binance key does not have USD-M Futures enabled." });
        }

        const result = await binanceClient.placeFuturesOrder(creds.apiKey, creds.apiSecret, creds.environment, {
          symbol,
          side,
          type: type as "MARKET" | "LIMIT" | "STOP_LOSS_LIMIT" | "STOP" | "STOP_MARKET" | "TAKE_PROFIT_MARKET",
          quantity,
          price,
          stopPrice,
          stopLoss,
          takeProfit,
          leverage,
          marginType,
          reduceOnly,
        });
        return jsonResponse(request, env, 200, {
          environment: creds.environment,
          marketCategory: "FUTURES",
          order: result,
        });
      }

      if (method === "DELETE" && path === "/api/binance/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symbol = validateSymbol(url.searchParams.get("symbol"));
        const orderId = String(url.searchParams.get("orderId") || "").trim();
        if (!/^[0-9]{1,30}$/.test(orderId)) {
          return jsonResponse(request, env, 400, { error: "Valid numeric orderId query param required." });
        }
        const canceled = await binanceClient.cancelFuturesOrder(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol,
          orderId
        );
        return jsonResponse(request, env, 200, canceled);
      }

      if (method === "GET" && path === "/api/binance/trades") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const limit = Math.min(100, Math.max(1, Number(url.searchParams.get("limit") || 40)));
        const trades = await binanceClient.getFuturesTrades(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol,
          limit
        );
        return jsonResponse(request, env, 200, { environment: creds.environment, market: "FUTURES", symbol, trades });
      }

      // --- Autonomous AI & Engine Endpoints (USD-M Futures Only) ---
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
        const futuresLeverage = Math.min(20, Math.max(1, Math.round(Number(body.futuresLeverage || 5))));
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

        const [tickers, fundingList] = await Promise.all([
          binanceClient.getFutures24hTickers(symbols, envMode),
          binanceClient.getFuturesFundingRates(symbols, envMode).catch(() => []),
        ]);
        const fundingMap = new Map(fundingList.map((f) => [f.symbol, f.fundingRatePct]));

        const snapshots = await Promise.all(
          tickers.map(async (t) => {
            const [klines1h, klines4h] = await Promise.all([
              binanceClient.getFuturesKlines(t.symbol, "1h", 80, envMode),
              binanceClient.getFuturesKlines(t.symbol, "4h", 60, envMode).catch(() => []),
            ]);
            const htfBias =
              klines4h.length >= 25
                ? buildTechnicalSnapshot(t.symbol, klines4h, t.priceChangePercent, t.quoteVolume).trendBias
                : "NEUTRAL";
            return buildTechnicalSnapshot(
              t.symbol,
              klines1h,
              t.priceChangePercent,
              t.quoteVolume,
              htfBias,
              fundingMap.get(t.symbol) ?? 0
            );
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
          recentPerformanceSummary: `USD-M Futures Daily PnL: ${runtime.dailyPnlUsdt.toFixed(2)} USDT`,
          minConfidence: Number(body.minConfidence || 0.7),
          allowNoTrade: body.allowNoTrade !== false,
          futuresLeverage,
        });

        const validation = riskEngine.validateProposal(
          decision,
          {
            allocatedCapitalUsdt,
            tradingMode: requestedMode,
            liveModeUnlocked: body.liveModeUnlocked === true,
            marketCategory: "FUTURES",
            futuresLeverage,
            maxRiskPerTradePct: Number(body.maxRiskPerTradePct || 1.5),
            maxDailyLossPct: Number(body.maxDailyLossPct || 5.0),
            maxOpenPositions: Number(body.maxOpenPositions || 4),
            maxExposurePct: Number(body.maxExposurePct || 80.0),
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
        runtime.lastActionSummary = `${decision.action} ${decision.symbol} (${validation.effectiveLeverage}x) via ${modelUsed} (${validation.approved ? "APPROVED" : "BLOCKED"})`;
        await vault.saveEngineRuntime(runtime);

        return jsonResponse(request, env, 200, {
          decision,
          approved: validation.approved,
          reason: validation.reason,
          modelUsed,
          computedNotionalUsdt: validation.computedOrderNotionalUsdt,
          effectiveLeverage: validation.effectiveLeverage,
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
              message: "Connect Binance USD-M Futures credentials before starting Testnet/Live engine.",
            });
          }
          const check = await binanceClient.verifyFuturesAccountAndPermissions(
            creds.apiKey,
            creds.apiSecret,
            creds.environment
          );
          if (!check.restrictions.futuresEnabled) {
            return jsonResponse(request, env, 403, {
              started: false,
              message: check.restrictions.futuresRestrictionReason || "Binance USD-M Futures trading is disabled.",
            });
          }
        } else {
          await binanceClient.getFutures24hTickers(["BTCUSDT"], "MAINNET");
        }
        const runtime = await vault.getEngineRuntime(uid);
        runtime.status = "RUNNING";
        runtime.activeMode = mode;
        runtime.lastCycleTimestampMs = Date.now();
        runtime.lastActionSummary = `Worker USD-M Futures engine verified and set to RUNNING (${mode}).`;
        await vault.saveEngineRuntime(runtime);
        return jsonResponse(request, env, 200, {
          started: true,
          message: `Cloudflare Worker USD-M Futures engine active in ${mode} mode.`,
        });
      }

      if (method === "POST" && (path === "/api/v1/engine/stop" || path === "/api/v1/engine/emergency-stop")) {
        const emergency = path.endsWith("emergency-stop");
        const runtime = await vault.getEngineRuntime(uid);
        runtime.status = emergency ? "EMERGENCY_HALT" : "STOPPED";
        runtime.lastActionSummary = emergency
          ? "EMERGENCY STOP activated: automated Futures execution halted."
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

        const candles = await binanceClient.getFuturesKlines(symbol, timeframe, 300, "MAINNET");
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
      binanceClient.getFutures24hTickers(["BTCUSDT"], "MAINNET").catch(() => {
        // Non-fatal free-tier cron heartbeat
      })
    );
    void env;
  },
};
