import assert from "node:assert/strict";
import test from "node:test";
import { BinanceFuturesClient, BinanceGeoRestrictedError } from "../binanceClient";
import {
  computeMultiLayerQualityBreakdown,
  evaluateRankedCandidatesPipeline,
  filterTickersByScannerCategory,
  normalizeScannerCategory,
} from "../candidatePipeline";
import { decryptCredentialSecret, encryptCredentialSecret, maskApiKey, signBinanceQuery, timingSafeEqual } from "../cryptoWeb";
import { evaluateMarketEligibilityBatch, evaluateSymbolEligibility } from "../eligibilityChecker";
import { GeminiAgentClient } from "../geminiAgent";
import { IsolateRateLimiter } from "../rateLimit";
import { DeterministicRiskEngine } from "../riskEngine";
import { buildTechnicalSnapshot, OHLCVCandle } from "../technicalAnalysis";
import {
  MultiProviderAiGateway,
  normalizeAiGatewayMode,
  normalizeAiProviderId,
  parseDurationHintMs,
  stripReasoningAndMarkdown,
  summarizeGatewayReadiness,
} from "../aiGateway";
import { KVNamespaceLike, WorkerEnv } from "../types";
import worker from "../worker";

function createMemoryKv(): KVNamespaceLike {
  const store = new Map<string, string>();
  return {
    async get(key: string) {
      return store.get(key) ?? null;
    },
    async put(key: string, value: string) {
      store.set(key, value);
    },
    async delete(key: string) {
      store.delete(key);
    },
  };
}

function makeEnv(overrides: Partial<WorkerEnv> = {}): WorkerEnv {
  return {
    FIREBASE_PROJECT_ID: "test-project",
    FIREBASE_PROJECT_NUMBER: "123456",
    GEMINI_BASE_URL: "https://generativelanguage.googleapis.com/v1beta",
    GEMINI_MODEL: "gemini-4-hydrogen",
    ENFORCE_APP_CHECK: "false",
    ALLOWED_ORIGINS: "https://nemotrade.example.com",
    CREDENTIAL_ENCRYPTION_KEY: "0123456789abcdef0123456789abcdef",
    WORKER_ACCESS_TOKEN: "test-worker-secret-token",
    NEMOTRADE_KV: createMemoryKv(),
    ...overrides,
  };
}

const dummyCtx = {
  waitUntil: (_p: Promise<unknown>) => {},
  passThroughOnException: () => {},
};

function makeCandles(count: number, start = 100): OHLCVCandle[] {
  const out: OHLCVCandle[] = [];
  let price = start;
  for (let i = 0; i < count; i++) {
    const wave = Math.sin(i / 5) * 2.5 + 0.4;
    const open = price;
    const close = Math.max(10, price + wave);
    out.push({
      openTime: 1700000000000 + i * 3600000,
      open,
      high: Math.max(open, close) + 1.2,
      low: Math.min(open, close) - 1.1,
      close,
      volume: 1500 + (i % 7) * 250,
      closeTime: 1700003599000 + i * 3600000,
    });
    price = close;
  }
  return out;
}

test("Web Crypto AES-256-GCM credential encryption & HMAC-SHA256 Binance signing", async () => {
  const master = "super-secret-master-key-32-chars!";
  const secret = "binance_futures_secret_example_abcdef123456";
  const blob = await encryptCredentialSecret(secret, master);
  assert.notEqual(blob.ciphertext, secret);
  const decrypted = await decryptCredentialSecret(blob, master);
  assert.equal(decrypted, secret);

  await assert.rejects(() => decryptCredentialSecret(blob, "wrong-master-secret-key-32-chars!"));

  const sig = await signBinanceQuery(
    "symbol=LTCBTC&side=BUY&type=LIMIT&timeInForce=GTC&quantity=1&price=0.1&recvWindow=5000&timestamp=1499827319559",
    "NhqPtmdSJYdKjVHjA7PZj4Mge3R5YNiP1e3UZjInClVN65XAbvqqM6A7H5fATj0j"
  );
  assert.equal(sig, "c8db56825ae71d6d79447849e617115f4a920fa2acdcab2b053c4b2838bd6b71");
  assert.equal(maskApiKey("vmPUZE6mv9SD5VNHk4HlWFsOr6aKE2zvsw0MuIgwCIPy6utIco14y7Ju91duEh8A"), "vmPU****Eh8A");
  assert.equal(timingSafeEqual("abc123", "abc123"), true);
  assert.equal(timingSafeEqual("abc123", "abc124"), false);
});

test("BinanceFuturesClient rounds LOT_SIZE and PRICE_FILTER steps cleanly", () => {
  const client = new BinanceFuturesClient();
  assert.equal(client.roundStep(0.1234567, 0.001), 0.123);
  assert.equal(client.roundStep(64123.789, 0.01), 64123.78);
  assert.equal(client.roundStep(15.99, 1), 15);
});

test("IsolateRateLimiter enforces sliding limit and recovers", () => {
  const limiter = new IsolateRateLimiter();
  assert.equal(limiter.check("ip1:read", 2, 1000).allowed, true);
  assert.equal(limiter.check("ip1:read", 2, 1000).allowed, true);
  const blocked = limiter.check("ip1:read", 2, 1000);
  assert.equal(blocked.allowed, false);
  assert.ok(blocked.retryAfterSec >= 1);
});

test("DeterministicRiskEngine enforces USD-M Futures LONG/SHORT, liquidation buffer, and Live lock rules", () => {
  const engine = new DeterministicRiskEngine();
  const baseCfg = {
    allocatedCapitalUsdt: 1.80,
    tradingMode: "TESTNET" as const,
    liveModeUnlocked: false,
    marketCategory: "FUTURES" as const,
    futuresLeverage: 10,
    maxRiskPerTradePct: 5.0,
    maxDailyLossPct: 10.0,
    maxOpenPositions: 3,
    maxExposurePct: 90.0,
    minRiskRewardRatio: 1.5,
  };
  const running = {
    status: "RUNNING" as const,
    allocatedUsedUsdt: 0,
    dailyPnlUsdt: 0,
    openPositionsCount: 0,
    openSymbols: [],
    recentOrderTimestampsMs: {},
  };

  // $1.80 margin * 10x leverage with 1% stop (5% risk = $0.09 -> $9.00 notional >= $5 Futures min)
  const longApproved = engine.validateProposal(
    {
      action: "LONG",
      symbol: "ETHUSDT",
      confidence: 0.88,
      entryPrice: 3000,
      stopLoss: 2970,
      takeProfit: 3090,
      positionFraction: 0.5,
      recommendedLeverage: 10,
      technicalSummary: "4h + 1h bull stack",
      reasoning: "VWAP reclaim + ADX > 25",
      rejectedPairs: [],
    },
    baseCfg,
    running
  );
  assert.equal(longApproved.approved, true);
  assert.equal(longApproved.riskRewardRatio, 3.0);
  assert.ok(longApproved.computedOrderNotionalUsdt >= 5);

  const shortApproved = engine.validateProposal(
    {
      action: "SHORT",
      symbol: "ETHUSDT",
      confidence: 0.87,
      entryPrice: 3000,
      stopLoss: 3030,
      takeProfit: 2910,
      positionFraction: 0.5,
      recommendedLeverage: 10,
      technicalSummary: "Bearish breakdown",
      reasoning: "Lower high rejection",
      rejectedPairs: [],
    },
    baseCfg,
    running
  );
  assert.equal(shortApproved.approved, true);

  const liqUnsafe = engine.validateProposal(
    {
      action: "LONG",
      symbol: "ETHUSDT",
      confidence: 0.9,
      entryPrice: 3000,
      stopLoss: 2500, // 16.6% stop at 10x would liquidate first!
      takeProfit: 4500,
      positionFraction: 0.5,
      recommendedLeverage: 10,
      technicalSummary: "Too wide SL",
      reasoning: "Test",
      rejectedPairs: [],
    },
    baseCfg,
    running
  );
  assert.equal(liqUnsafe.approved, false);
  assert.match(liqUnsafe.reason, /liquidation/i);

  const liveBlocked = engine.validateProposal(
    {
      action: "LONG",
      symbol: "ETHUSDT",
      confidence: 0.9,
      entryPrice: 3000,
      stopLoss: 2940,
      takeProfit: 3150,
      positionFraction: 0.5,
      recommendedLeverage: 10,
      technicalSummary: "Bullish",
      reasoning: "Test",
      rejectedPairs: [],
    },
    { ...baseCfg, tradingMode: "LIVE", liveModeUnlocked: false },
    running
  );
  assert.equal(liveBlocked.approved, false);
  assert.match(liveBlocked.reason, /locked/i);
});

test("GeminiAgentClient sanitizes model IDs and validates Futures JSON", () => {
  assert.equal(GeminiAgentClient.sanitizeSupportedModel("gemini-4-hydrogen"), "gemini-4-hydrogen");
  assert.equal(GeminiAgentClient.sanitizeSupportedModel("nvidia-llama"), "gemini-4-hydrogen");
  assert.equal(GeminiAgentClient.sanitizeSupportedModel("gemini-3.5-flash-lite"), "gemini-3.5-flash-lite");

  const agent = new GeminiAgentClient("dummy", "https://generativelanguage.googleapis.com/v1beta", "gemini-4-hydrogen");
  const decision = agent.extractAndValidateJson(
    '```json\n{"action":"SHORT","symbol":"BTCUSDT","confidence":0.84,"entryPrice":60000,"stopLoss":61000,"takeProfit":57500,"positionFraction":0.35,"setupType":"BREAKOUT","recommendedLeverage":5,"technicalSummary":"Bear stack","reasoning":"Break below VWAP","rejectedPairs":["ETHUSDT"]}\n```',
    10
  );
  assert.equal(decision.action, "SHORT");
  assert.equal(decision.symbol, "BTCUSDT");
  assert.equal(decision.setupType, "BREAKOUT");
  assert.equal(decision.recommendedLeverage, 5);
});

test("Worker /health, CORS enforcement, and 401 auth boundary", async () => {
  const env = makeEnv();

  const healthRes = await worker.fetch(new Request("https://worker.example.dev/health"), env, dummyCtx);
  assert.equal(healthRes.status, 200);
  const healthJson = (await healthRes.json()) as Record<string, unknown>;
  assert.equal(healthJson.status, "ok");
  assert.equal(healthJson.market, "FUTURES");
  assert.equal(healthJson.kvBound, true);

  const badCors = await worker.fetch(
    new Request("https://worker.example.dev/health", { headers: { Origin: "https://evil.attacker.test" } }),
    env,
    dummyCtx
  );
  assert.equal(badCors.status, 403);

  const okCors = await worker.fetch(
    new Request("https://worker.example.dev/health", { headers: { Origin: "https://nemotrade.example.com" } }),
    env,
    dummyCtx
  );
  assert.equal(okCors.status, 200);
  assert.equal(okCors.headers.get("Access-Control-Allow-Origin"), "https://nemotrade.example.com");

  const unauth = await worker.fetch(
    new Request("https://worker.example.dev/api/binance/status"),
    env,
    dummyCtx
  );
  assert.equal(unauth.status, 401);
});

test("Worker USD-M Futures connect, Futures-only balance sync ($1.80 USDT + BFUSD even if SAPI 403), orders & brackets", async () => {
  const env = makeEnv();
  const originalFetch = globalThis.fetch;

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;

    if (url.includes("/fapi/v1/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("/sapi/v1/account/apiRestrictions")) {
      // Simulate Futures-only key where SAPI Spot endpoint returns 403 — MUST NOT block Futures connect!
      return new Response(JSON.stringify({ code: -2015, msg: "Invalid API-key, IP, or permissions" }), { status: 403 });
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          totalWalletBalance: "1.80119052",
          totalMarginBalance: "1.80119052",
          availableBalance: "1.80119052",
          totalUnrealizedProfit: "0.00000000",
          assets: [
            {
              asset: "USDT",
              walletBalance: "1.80119052",
              unrealizedProfit: "0.00000000",
              marginBalance: "1.80119052",
              availableBalance: "1.80119052",
            },
            {
              asset: "BFUSD",
              walletBalance: "0.00000000",
              unrealizedProfit: "0.00000000",
              marginBalance: "0.00000000",
              availableBalance: "0.00000000",
            },
          ],
          positions: [
            {
              symbol: "ETHUSDT",
              positionSide: "BOTH",
              positionAmt: "-0.010",
              entryPrice: "3100.00",
              markPrice: "3050.00",
              liquidationPrice: "3380.00",
              unrealizedProfit: "0.50",
              leverage: "10",
              isolated: true,
              isolatedMargin: "3.10",
              notional: "-30.50",
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/marginType")) {
      return new Response(JSON.stringify({ code: -4046, msg: "No need to change margin type." }), { status: 400 });
    }
    if (url.includes("/fapi/v1/leverage")) {
      return new Response(JSON.stringify({ symbol: "ETHUSDT", leverage: 10 }), { status: 200 });
    }
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "ETHUSDT",
              status: "TRADING",
              baseAsset: "ETH",
              quoteAsset: "USDT",
              contractType: "PERPETUAL",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.001", minQty: "0.001", maxQty: "10000" },
                { filterType: "PRICE_FILTER", tickSize: "0.01", minPrice: "0.01" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      const bodyStr = String(init.body || "");
      if (bodyStr.includes("STOP_MARKET")) {
        return new Response(JSON.stringify({ symbol: "ETHUSDT", orderId: 88002, status: "NEW" }), { status: 200 });
      }
      if (bodyStr.includes("TAKE_PROFIT_MARKET")) {
        return new Response(JSON.stringify({ symbol: "ETHUSDT", orderId: 88003, status: "NEW" }), { status: 200 });
      }
      return new Response(
        JSON.stringify({
          symbol: "ETHUSDT",
          orderId: 88001,
          status: "FILLED",
          type: "MARKET",
          side: "SELL",
          price: "0",
          avgPrice: "3100.00",
          origQty: "0.005",
          executedQty: "0.005",
          cumQuote: "15.50",
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/order") && init?.method === "DELETE") {
      return new Response(JSON.stringify({ symbol: "ETHUSDT", orderId: 88001, status: "CANCELED" }), { status: 200 });
    }
    if (url.includes("/fapi/v1/openOrders")) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    if (url.includes("/fapi/v1/userTrades")) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          {
            symbol: "ETHUSDT",
            lastPrice: "3100.00",
            priceChangePercent: "-1.5",
            quoteVolume: "1800000000",
            highPrice: "3180.00",
            lowPrice: "3050.00",
          },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/klines")) {
      const bars = makeCandles(80, 3150).map((c) => [
        c.openTime,
        String(c.open),
        String(c.high),
        String(c.low),
        String(c.close),
        String(c.volume),
        c.closeTime,
      ]);
      return new Response(JSON.stringify(bars), { status: 200 });
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(
        JSON.stringify([
          { symbol: "ETHUSDT", markPrice: "3100.00", indexPrice: "3099.50", lastFundingRate: "0.0001", nextFundingTime: Date.now() + 3600000 },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/depth")) {
      return new Response(
        JSON.stringify({ lastUpdateId: 123, bids: [["3099.5", "2.0"]], asks: [["3100.5", "1.5"]] }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/trades")) {
      return new Response(
        JSON.stringify([{ id: 1, price: "3100.0", qty: "0.5", time: Date.now(), isBuyerMaker: false }]),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };

    // 1. Connect Futures key even when SAPI returns 403
    const connectRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "mainnet_futures_only_key_1234567890",
          apiSecret: "mainnet_futures_only_secret_123456",
          environment: "MAINNET",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(connectRes.status, 200);
    const connectJson = (await connectRes.json()) as {
      connected: boolean;
      balances: Array<{ asset: string; free: number }>;
      futuresAccount: { availableBalance: number; totalMarginBalance: number };
      restrictions: { futuresEnabled: boolean };
    };
    assert.equal(connectJson.connected, true);
    assert.equal(connectJson.restrictions.futuresEnabled, true);
    assert.equal(connectJson.futuresAccount.availableBalance, 1.80119052);
    assert.equal(connectJson.balances[0]?.asset, "USDT");
    assert.equal(connectJson.balances[0]?.free, 1.80119052);

    // 2. Sync Balances returns Futures USDT & BFUSD balances + futuresAccount summary
    const balRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/balances", { headers }),
      env,
      dummyCtx
    );
    assert.equal(balRes.status, 200);
    const balJson = (await balRes.json()) as {
      balances: Array<{ asset: string; free: number }>;
      futuresAccount: { totalMarginBalance: number; positions: Array<{ liquidationPrice: number; roePct: number }> };
    };
    assert.equal(balJson.balances[0]?.free, 1.80119052);
    assert.equal(balJson.futuresAccount.totalMarginBalance, 1.80119052);
    assert.equal(balJson.futuresAccount.positions[0]?.liquidationPrice, 3380);

    // 3. Place Futures SHORT order with attached SL + TP bracket orders
    const orderRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbol: "ETHUSDT",
          side: "SELL",
          type: "MARKET",
          notionalUsdt: 15.5,
          leverage: 10,
          marginType: "ISOLATED",
          stopLoss: 3180,
          takeProfit: 2950,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(orderRes.status, 200);
    const orderJson = (await orderRes.json()) as {
      marketCategory: string;
      order: { status: string; stopLossOrderId?: string; takeProfitOrderId?: string };
    };
    assert.equal(orderJson.marketCategory, "FUTURES");
    assert.equal(orderJson.order.status, "FILLED");
    assert.equal(orderJson.order.stopLossOrderId, "88002");
    assert.equal(orderJson.order.takeProfitOrderId, "88003");

    // 4. Reject withdrawal-enabled key
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/fapi/v1/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
      if (url.includes("/fapi/v2/account")) {
        return new Response(JSON.stringify({ canTrade: true, totalWalletBalance: "10", availableBalance: "10", assets: [], positions: [] }), { status: 200 });
      }
      if (url.includes("/sapi/v1/account/apiRestrictions")) {
        return new Response(JSON.stringify({ enableWithdrawals: true, enableFutures: true }), { status: 200 });
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    const withdrawReject = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "mainnet_withdraw_key_1234567890",
          apiSecret: "mainnet_withdraw_secret_123456",
          environment: "MAINNET",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(withdrawReject.status, 403);

    // 5. Public Futures proxy endpoints (depth, funding) + HTTP 451 handling
    globalThis.fetch = (async () =>
      new Response(JSON.stringify({ code: 0, msg: "Service unavailable from a restricted location." }), {
        status: 451,
      })) as typeof fetch;

    const geoRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/balances", { headers }),
      env,
      dummyCtx
    );
    assert.equal(geoRes.status, 451);
    const geoBody = (await geoRes.json()) as { geoRestricted: boolean };
    assert.equal(geoBody.geoRestricted, true);

    const snap = buildTechnicalSnapshot("BTCUSDT", makeCandles(80, 60000), 2.1, 1_000_000_000, "BULLISH", 0.01);
    assert.ok(snap.rsi14 >= 0 && snap.rsi14 <= 100);
    assert.ok(snap.adx14 >= 0 && snap.adx14 <= 100);
    assert.ok(BinanceGeoRestrictedError.name.length > 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker /api/v1/engine/start and /api/v1/ai/analyze-now execute Futures AI cycle", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234", NEMOTRADE_KV: undefined });
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          {
            symbol: "ETHUSDT",
            lastPrice: "3100.00",
            priceChangePercent: "-2.2",
            quoteVolume: "1800000000",
            highPrice: "3200.00",
            lowPrice: "3050.00",
          },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/klines")) {
      const bars = makeCandles(80, 3150).map((c) => [
        c.openTime,
        String(c.open),
        String(c.high),
        String(c.low),
        String(c.close),
        String(c.volume),
        c.closeTime,
      ]);
      return new Response(JSON.stringify(bars), { status: 200 });
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(
        JSON.stringify([{ symbol: "ETHUSDT", markPrice: "3100.00", lastFundingRate: "0.00012", nextFundingTime: Date.now() + 3600000 }]),
        { status: 200 }
      );
    }
    if (url.includes(":generateContent")) {
      const aiPayload = JSON.stringify({
        action: "SHORT",
        symbol: "ETHUSDT",
        confidence: 0.87,
        entryPrice: 3100,
        stopLoss: 3131,
        takeProfit: 3000,
        positionFraction: 0.45,
        setupType: "TREND_CONTINUATION",
        recommendedLeverage: 10,
        technicalSummary: "Bearish 1h + 4h alignment",
        reasoning: "EMA stack bearish + VWAP rejection",
        rejectedPairs: [],
      });
      return new Response(
        JSON.stringify({ candidates: [{ content: { parts: [{ text: aiPayload }] } }] }),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };
    const startRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/engine/start", {
        method: "POST",
        headers,
        body: JSON.stringify({ mode: "PAPER" }),
      }),
      env,
      dummyCtx
    );
    assert.equal(startRes.status, 200);
    const startJson = (await startRes.json()) as { started: boolean };
    assert.equal(startJson.started, true);

    const analyzeRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["ETHUSDT"],
          allocatedCapitalUsdt: 1.80,
          maxRiskPerTradePct: 6.0,
          tradingMode: "PAPER",
          futuresLeverage: 10,
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(analyzeRes.status, 200);
    const analyzeJson = (await analyzeRes.json()) as {
      approved: boolean;
      effectiveLeverage: number;
      decision: { action: string; symbol: string; setupType: string };
    };
    assert.equal(analyzeJson.decision.action, "SHORT");
    assert.equal(analyzeJson.decision.setupType, "TREND_CONTINUATION");
    assert.equal(analyzeJson.effectiveLeverage, 10);
    assert.equal(analyzeJson.approved, true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker /api/binance/futures/update-protection replaces SL/TP and analyze-now enforces strategyRules across markets", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;
  let canceledIds: string[] = [];
  let placedStopPrice = "";

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("/sapi/v1/account/apiRestrictions")) {
      return new Response(JSON.stringify({ enableWithdrawals: false, enableFutures: true }), { status: 200 });
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          totalWalletBalance: "100.0",
          availableBalance: "90.0",
          assets: [{ asset: "USDT", walletBalance: "100.0", availableBalance: "90.0" }],
          positions: [],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "BTCUSDT",
              status: "TRADING",
              contractType: "PERPETUAL",
              baseAsset: "BTC",
              quoteAsset: "USDT",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.001", minQty: "0.001", maxQty: "1000" },
                { filterType: "PRICE_FILTER", tickSize: "0.10", minPrice: "0.10" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
            {
              symbol: "SOLUSDT",
              status: "TRADING",
              contractType: "PERPETUAL",
              baseAsset: "SOL",
              quoteAsset: "USDT",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.01", minQty: "0.01", maxQty: "10000" },
                { filterType: "PRICE_FILTER", tickSize: "0.01", minPrice: "0.01" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/openOrders")) {
      return new Response(
        JSON.stringify([
          { symbol: "SOLUSDT", orderId: 9911, side: "SELL", type: "STOP_MARKET", status: "NEW", stopPrice: "140.00" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/order") && init?.method === "DELETE") {
      const m = url.match(/orderId=([0-9]+)/);
      if (m) canceledIds.push(m[1]);
      return new Response(JSON.stringify({ symbol: "SOLUSDT", orderId: 9911, status: "CANCELED" }), { status: 200 });
    }
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      const bodyStr = String(init.body || "");
      const m = bodyStr.match(/stopPrice=([^&]+)/);
      if (m) placedStopPrice = decodeURIComponent(m[1]);
      return new Response(JSON.stringify({ symbol: "SOLUSDT", orderId: 9922, status: "NEW" }), { status: 200 });
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          { symbol: "BTCUSDT", lastPrice: "95000.0", priceChangePercent: "0.8", quoteVolume: "5000000000", highPrice: "96000", lowPrice: "94000" },
          { symbol: "SOLUSDT", lastPrice: "155.0", priceChangePercent: "4.5", quoteVolume: "1900000000", highPrice: "157", lowPrice: "147" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/klines")) {
      const bars = makeCandles(80, 145).map((c) => [
        c.openTime,
        String(c.open),
        String(c.high),
        String(c.low),
        String(c.close),
        String(c.volume),
        c.closeTime,
      ]);
      return new Response(JSON.stringify(bars), { status: 200 });
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(
        JSON.stringify([{ symbol: "SOLUSDT", markPrice: "155.0", lastFundingRate: "0.0001", nextFundingTime: Date.now() + 3600000 }]),
        { status: 200 }
      );
    }
    if (url.includes(":generateContent")) {
      const aiPayload = JSON.stringify({
        action: "LONG",
        symbol: "SOLUSDT",
        confidence: 0.89,
        entryPrice: 155,
        stopLoss: 151,
        takeProfit: 165,
        positionFraction: 0.4,
        setupType: "TREND_CONTINUATION",
        recommendedLeverage: 5,
        technicalSummary: "Multi-market top pick",
        reasoning: "Scanned multiple pairs and selected highest momentum SOLUSDT",
        rejectedPairs: ["BTCUSDT"],
      });
      return new Response(
        JSON.stringify({ candidates: [{ content: { parts: [{ text: aiPayload }] } }] }),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };

    // Connect Binance keys first
    await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "testnet_futures_key_1234567890123",
          apiSecret: "testnet_futures_secret_1234567890",
          environment: "TESTNET",
        }),
      }),
      env,
      dummyCtx
    );

    const protRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/futures/update-protection", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbol: "SOLUSDT",
          positionSide: "LONG",
          stopLoss: 152.345,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(protRes.status, 200);
    const protJson = (await protRes.json()) as {
      protection: { canceledOrderIds: string[]; stopLossOrderId: string; stopLoss: number };
    };
    assert.deepEqual(canceledIds, ["9911"]);
    assert.equal(protJson.protection.stopLossOrderId, "9922");
    assert.equal(placedStopPrice, "152.34");

    const scanRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["BTCUSDT"],
          scanAllMarkets: true,
          allocatedCapitalUsdt: 100,
          maxRiskPerTradePct: 2.0,
          tradingMode: "PAPER",
          futuresLeverage: 5,
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(scanRes.status, 200);
    const scanJson = (await scanRes.json()) as {
      scannedMarketsCount: number;
      decision: { symbol: string; action: string };
      approved: boolean;
    };
    assert.equal(scanJson.scannedMarketsCount, 2);
    assert.equal(scanJson.decision.symbol, "SOLUSDT");
    assert.equal(scanJson.approved, true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker Hedge Mode, -4168 Multi-Assets CROSSED fallback, SL/TP verification & INSUFFICIENT BALANCE guard", async () => {
  const env = makeEnv();
  const originalFetch = globalThis.fetch;
  const orderBodies: string[] = [];
  let marginModeSent: string[] = [];

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("/sapi/v1/account/apiRestrictions")) {
      return new Response(JSON.stringify({ enableWithdrawals: false, enableFutures: true }), { status: 200 });
    }
    if (url.includes("/fapi/v1/positionSide/dual")) {
      return new Response(JSON.stringify({ dualSidePosition: true }), { status: 200 });
    }
    if (url.includes("/fapi/v1/leverageBracket")) {
      return new Response(
        JSON.stringify([{ symbol: "BTCUSDT", brackets: [{ bracket: 1, initialLeverage: 50 }] }]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(
        JSON.stringify([{ symbol: "BTCUSDT", markPrice: "90000.0", lastFundingRate: "0.0001", nextFundingTime: Date.now() + 3600000 }]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/marginType")) {
      const bodyStr = String(init?.body || "");
      marginModeSent.push(bodyStr);
      // Multi-Assets Mode rejects ISOLATED with -4168
      return new Response(
        JSON.stringify({ code: -4168, msg: "This action is disabled in Multi-Assets mode." }),
        { status: 400 }
      );
    }
    if (url.includes("/fapi/v1/leverage")) {
      return new Response(JSON.stringify({ symbol: "BTCUSDT", leverage: 5 }), { status: 200 });
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          multiAssetsMargin: true,
          totalWalletBalance: "50.0",
          totalMarginBalance: "50.0",
          availableBalance: "50.0",
          assets: [{ asset: "USDT", walletBalance: "50.0", marginBalance: "50.0", availableBalance: "50.0" }],
          positions: [],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "BTCUSDT",
              status: "TRADING",
              baseAsset: "BTC",
              quoteAsset: "USDT",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.001", minQty: "0.001", maxQty: "1000" },
                { filterType: "PRICE_FILTER", tickSize: "0.1", minPrice: "0.1" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          { symbol: "BTCUSDT", lastPrice: "90000.0", priceChangePercent: "1.2", quoteVolume: "5000000000", highPrice: "91000", lowPrice: "89000" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      const bodyStr = String(init.body || "");
      orderBodies.push(bodyStr);
      if (bodyStr.includes("STOP_MARKET")) {
        return new Response(JSON.stringify({ symbol: "BTCUSDT", orderId: 77002, status: "NEW" }), { status: 200 });
      }
      if (bodyStr.includes("TAKE_PROFIT_MARKET")) {
        return new Response(JSON.stringify({ symbol: "BTCUSDT", orderId: 77003, status: "NEW" }), { status: 200 });
      }
      return new Response(
        JSON.stringify({
          symbol: "BTCUSDT",
          orderId: 77001,
          status: "NEW",
          type: "MARKET",
          side: "BUY",
          origQty: "0.001",
          executedQty: "0",
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/order") && (!init?.method || init.method === "GET")) {
      return new Response(
        JSON.stringify({
          symbol: "BTCUSDT",
          orderId: 77001,
          status: "FILLED",
          type: "MARKET",
          side: "BUY",
          avgPrice: "90000.0",
          origQty: "0.001",
          executedQty: "0.001",
          cumQuote: "90.0",
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v2/positionRisk")) {
      return new Response(
        JSON.stringify([
          {
            symbol: "BTCUSDT",
            positionSide: "LONG",
            positionAmt: "0.001",
            entryPrice: "90000.0",
            markPrice: "90010.0",
            unRealizedProfit: "0.01",
            leverage: "5",
            notional: "90.01",
          },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/openOrders")) {
      return new Response(
        JSON.stringify([
          { symbol: "BTCUSDT", orderId: 77002, side: "SELL", positionSide: "LONG", type: "STOP_MARKET", status: "NEW", stopPrice: "88500.0" },
          { symbol: "BTCUSDT", orderId: 77003, side: "SELL", positionSide: "LONG", type: "TAKE_PROFIT_MARKET", status: "NEW", stopPrice: "93500.0" },
        ]),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };

    await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "hedge_mode_test_key_1234567890",
          apiSecret: "hedge_mode_test_secret_1234567890",
          environment: "TESTNET",
        }),
      }),
      env,
      dummyCtx
    );

    const ordRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbol: "BTCUSDT",
          side: "BUY",
          type: "MARKET",
          quantity: 0.001,
          leverage: 5,
          marginType: "ISOLATED",
          stopLoss: 88500,
          takeProfit: 93500,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(ordRes.status, 200);
    const ordJson = (await ordRes.json()) as {
      order: {
        executedQty: number;
        effectiveMarginType: string;
        dualSidePosition: boolean;
        positionConfirmed: boolean;
        stopLossVerified: boolean;
        takeProfitVerified: boolean;
      };
    };
    assert.equal(ordJson.order.executedQty, 0.001);
    assert.equal(ordJson.order.effectiveMarginType, "CROSSED");
    assert.equal(ordJson.order.dualSidePosition, true);
    assert.equal(ordJson.order.positionConfirmed, true);
    assert.equal(ordJson.order.stopLossVerified, true);
    assert.equal(ordJson.order.takeProfitVerified, true);
    assert.ok(orderBodies.some((b) => b.includes("positionSide=LONG")));
    // Hedge mode MUST NOT send reduceOnly on brackets
    assert.ok(orderBodies.every((b) => !b.includes("reduceOnly=true")));
    assert.ok(marginModeSent.length >= 1);

    // Strictly reject < MIN_NOTIONAL with exact INSUFFICIENT BALANCE — TRADE SKIPPED message
    const tooSmallOrderRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbol: "BTCUSDT",
          side: "BUY",
          type: "MARKET",
          notionalUsdt: 1.5,
          leverage: 5,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(tooSmallOrderRes.status, 400);
    const smallJson = (await tooSmallOrderRes.json()) as { error: string };
    assert.match(smallJson.error, /INSUFFICIENT BALANCE — TRADE SKIPPED/);

    // DeterministicRiskEngine preserves leverage & rejects tiny capital
    const riskEngine = new DeterministicRiskEngine();
    const skipped = riskEngine.validateProposal(
      {
        action: "LONG",
        symbol: "BTCUSDT",
        confidence: 0.9,
        entryPrice: 90000,
        stopLoss: 88500,
        takeProfit: 93500,
        positionFraction: 0.5,
        recommendedLeverage: 5,
        technicalSummary: "Strong",
        reasoning: "Valid setup",
        rejectedPairs: [],
      },
      {
        allocatedCapitalUsdt: 0.5,
        tradingMode: "TESTNET",
        liveModeUnlocked: false,
        marketCategory: "FUTURES",
        futuresLeverage: 5,
        maxRiskPerTradePct: 2.0,
        maxDailyLossPct: 10.0,
        maxOpenPositions: 3,
        maxExposurePct: 80.0,
        minRiskRewardRatio: 1.5,
        minNotionalUsdt: 5.0,
        minQty: 0.001,
      },
      {
        status: "RUNNING",
        allocatedUsedUsdt: 0,
        dailyPnlUsdt: 0,
        openPositionsCount: 0,
        openSymbols: [],
        recentOrderTimestampsMs: {},
      }
    );
    assert.equal(skipped.approved, false);
    assert.equal(skipped.computedOrderNotionalUsdt, 0);
    assert.equal(skipped.computedQuantity, 0);
    assert.match(skipped.reason, /5x/);
    assert.match(skipped.reason, /INSUFFICIENT BALANCE — TRADE SKIPPED/);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker /api/v1/ai/analyze-now supports device marketSnapshots fallback when Worker hits 403/451, and GET /api/binance/diagnostics returns 10 checks", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;

  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes(":generateContent")) {
      const aiPayload = JSON.stringify({
        action: "LONG",
        symbol: "ETHUSDT",
        confidence: 0.86,
        entryPrice: 3100,
        stopLoss: 3040,
        takeProfit: 3250,
        positionFraction: 0.5,
        setupType: "BREAKOUT",
        recommendedLeverage: 5,
        technicalSummary: "Device snapshot breakout",
        reasoning: "Clean structure from device telemetry",
        rejectedPairs: [],
      });
      return new Response(
        JSON.stringify({ candidates: [{ content: { parts: [{ text: aiPayload }] } }] }),
        { status: 200 }
      );
    }
    if (url.includes("generativelanguage.googleapis.com")) {
      return new Response(JSON.stringify({ name: "models/gemini-4-hydrogen" }), { status: 200 });
    }
    // Simulate Edge WAF 403 on all Binance requests from Cloudflare PoP
    if (url.includes("binance")) {
      return new Response("Cloudflare WAF 403", { status: 403 });
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };

    const analyzeRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["ETHUSDT"],
          allocatedCapitalUsdt: 100,
          maxRiskPerTradePct: 2.0,
          tradingMode: "PAPER",
          futuresLeverage: 5,
          engineRunning: true,
          scannedMarketsCount: 15,
          marketSnapshots: [
            {
              symbol: "ETHUSDT",
              lastPrice: 3100,
              change24hPct: 3.1,
              quoteVolume24h: 1_500_000_000,
              rsi14: 58,
              adx14: 29,
              ema9: 3092,
              ema21: 3070,
              ema50: 3020,
              vwap: 3085,
              atr14: 35,
              atrPct: 1.13,
              macdHistogram: 4.2,
              fundingRatePct: 0.01,
              trendBias: "BULLISH",
              higherTimeframeBias: "BULLISH",
              quantScore: 78,
            },
          ],
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(analyzeRes.status, 200);
    const analyzeJson = (await analyzeRes.json()) as {
      approved: boolean;
      scannedMarketsCount: number;
      decision: { symbol: string; action: string };
    };
    assert.equal(analyzeJson.decision.symbol, "ETHUSDT");
    assert.equal(analyzeJson.decision.action, "LONG");
    assert.equal(analyzeJson.scannedMarketsCount, 15);
    assert.equal(analyzeJson.approved, true);

    const diagRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/diagnostics?env=TESTNET", { headers }),
      env,
      dummyCtx
    );
    assert.equal(diagRes.status, 200);
    const diagJson = (await diagRes.json()) as {
      checks: Array<{ key: string; status: string; component: string }>;
      overallReady: boolean;
    };
    assert.equal(diagJson.checks.length, 10);
    const keys = new Set(diagJson.checks.map((c) => c.key));
    for (const expectedKey of [
      "GEMINI_CONNECTED",
      "CLOUDFLARE_CONNECTED",
      "BINANCE_AUTHENTICATED",
      "FUTURES_PERMISSION_ENABLED",
      "ACCOUNT_BALANCE_SYNCED",
      "MARKET_DATA_CONNECTED",
      "ORDER_EXECUTION_READY",
      "STOP_LOSS_VERIFIED",
      "TAKE_PROFIT_VERIFIED",
      "KEEP_TRACKING_ACTIVE",
    ]) {
      assert.ok(keys.has(expectedKey), `Missing diagnostic key ${expectedKey}`);
    }
    const geminiItem = diagJson.checks.find((c) => c.key === "GEMINI_CONNECTED");
    assert.equal(geminiItem?.status, "PASS");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker Keep Tracking cron repairs SL/TP, detects closed positions, and delivers/ACKs close notifications", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;
  let simulateClosed = false;
  let repairedSl = false;

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("/sapi/v1/account/apiRestrictions")) {
      return new Response(JSON.stringify({ enableWithdrawals: false, enableFutures: true }), { status: 200 });
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          totalWalletBalance: "50.0",
          totalMarginBalance: "50.0",
          availableBalance: "45.0",
          assets: [{ asset: "USDT", walletBalance: "50.0", marginBalance: "50.0", availableBalance: "45.0" }],
          positions: simulateClosed
            ? []
            : [
                {
                  symbol: "ETHUSDT",
                  positionSide: "LONG",
                  positionAmt: "0.020",
                  entryPrice: "3000.0",
                  markPrice: "3050.0",
                  liquidationPrice: "2500.0",
                  unrealizedProfit: "1.0",
                  leverage: "5",
                  isolated: true,
                  isolatedMargin: "12.0",
                  notional: "61.0",
                },
              ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "ETHUSDT",
              status: "TRADING",
              baseAsset: "ETH",
              quoteAsset: "USDT",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.001", minQty: "0.001", maxQty: "10000" },
                { filterType: "PRICE_FILTER", tickSize: "0.01", minPrice: "0.01" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(
        JSON.stringify([{ symbol: "ETHUSDT", markPrice: "3050.0", lastFundingRate: "0.0001", nextFundingTime: Date.now() + 3600000 }]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/openOrders")) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      if (String(init.body || "").includes("STOP_MARKET")) repairedSl = true;
      return new Response(JSON.stringify({ symbol: "ETHUSDT", orderId: 91002, status: "NEW" }), { status: 200 });
    }
    if (url.includes("/fapi/v1/klines")) {
      const bars = makeCandles(80, 3000).map((c) => [
        c.openTime,
        String(c.open),
        String(c.high),
        String(c.low),
        String(c.close),
        String(c.volume),
        c.closeTime,
      ]);
      return new Response(JSON.stringify(bars), { status: 200 });
    }
    if (url.includes("/fapi/v1/userTrades")) {
      return new Response(
        JSON.stringify([
          {
            symbol: "ETHUSDT",
            id: 551,
            orderId: 91003,
            side: "SELL",
            price: "3120.0",
            qty: "0.020",
            realizedPnl: "2.40",
            commission: "0.05",
            time: Date.now(),
          },
        ]),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };

    await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "cron_keep_tracking_key_123456",
          apiSecret: "cron_keep_tracking_secret_1234",
          environment: "TESTNET",
        }),
      }),
      env,
      dummyCtx
    );

    const cfgRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/engine/config", {
        method: "POST",
        headers,
        body: JSON.stringify({
          tradingMode: "TESTNET",
          allocatedCapitalUsdt: 50,
          futuresLeverage: 5,
          keepTrackingEnabled: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(cfgRes.status, 200);

    // Seed an open tracked position with SL/TP targets; simulate missing exchange SL first
    const { FreePlanStorageVault } = await import("../storageVault");
    const vault = new FreePlanStorageVault(env);
    const authUsers = await vault.listRegisteredUsers();
    assert.ok(authUsers.length >= 1);
    const uid = authUsers[0];
    await vault.saveTrackedPositions(uid, [
      {
        key: "ETHUSDT_LONG",
        symbol: "ETHUSDT",
        positionSide: "LONG",
        leverage: 5,
        mode: "TESTNET",
        openedAtMs: Date.now() - 600_000,
        entryPrice: 3000,
        lastMarkPrice: 3050,
        quantity: 0.02,
        notionalUsdt: 60,
        initialMarginUsdt: 12,
        lastUnrealizedPnlUsdt: 1.0,
        liquidationPrice: 2500,
        stopLoss: 2920,
        takeProfit: 3150,
        stopLossVerified: false,
        takeProfitVerified: false,
        lastAdjustmentAtMs: Date.now(),
      },
    ]);

    const { runScheduledUserCycle } = await import("../worker");
    // Pass 1: repairs missing SL/TP on live open position
    await runScheduledUserCycle(uid, env, vault);
    assert.equal(repairedSl, true);

    // Pass 2: position closes on exchange -> emits TRADE_CLOSE notification
    simulateClosed = true;
    await runScheduledUserCycle(uid, env, vault);

    const statusRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/engine/status", { headers }),
      env,
      dummyCtx
    );
    assert.equal(statusRes.status, 200);
    const statusJson = (await statusRes.json()) as {
      trackedPositions: unknown[];
      pendingNotifications: Array<{ id: string; category: string; tradeClose?: { symbol: string; exitPrice: number; totalFeesUsdt: number } }>;
    };
    assert.equal(statusJson.trackedPositions.length, 0);
    assert.equal(statusJson.pendingNotifications.length, 1);
    assert.equal(statusJson.pendingNotifications[0].category, "TRADE_CLOSE");
    assert.equal(statusJson.pendingNotifications[0].tradeClose?.symbol, "ETHUSDT");
    assert.equal(statusJson.pendingNotifications[0].tradeClose?.exitPrice, 3120);

    const ackRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/notifications/ack", {
        method: "POST",
        headers,
        body: JSON.stringify({ ids: [statusJson.pendingNotifications[0].id] }),
      }),
      env,
      dummyCtx
    );
    assert.equal(ackRes.status, 200);
    const ackJson = (await ackRes.json()) as { remainingCount: number };
    assert.equal(ackJson.remainingCount, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Minimum Order Eligibility Checker skips high-minimum BTCUSDT, passes only eligible SOLUSDT to Gemini, and short-circuits when 0 eligible", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;
  let geminiCallCount = 0;
  let lastGeminiPrompt = "";

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "BTCUSDT",
              status: "TRADING",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.001", minQty: "0.001", maxQty: "1000" },
                { filterType: "MIN_NOTIONAL", notional: "100" },
              ],
            },
            {
              symbol: "SOLUSDT",
              status: "TRADING",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.1", minQty: "0.1", maxQty: "10000" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          { symbol: "BTCUSDT", lastPrice: "95000.0", priceChangePercent: "1.5", quoteVolume: "3000000000", highPrice: "96000", lowPrice: "94000" },
          { symbol: "SOLUSDT", lastPrice: "150.0", priceChangePercent: "3.2", quoteVolume: "1500000000", highPrice: "154", lowPrice: "145" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/klines")) {
      const base = url.includes("SOLUSDT") ? 145 : 94000;
      const bars = makeCandles(80, base).map((c) => [
        c.openTime,
        String(c.open),
        String(c.high),
        String(c.low),
        String(c.close),
        String(c.volume),
        c.closeTime,
      ]);
      return new Response(JSON.stringify(bars), { status: 200 });
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(
        JSON.stringify([
          { symbol: "BTCUSDT", markPrice: "95000.0", lastFundingRate: "0.0001", nextFundingTime: Date.now() + 3600000 },
          { symbol: "SOLUSDT", markPrice: "150.0", lastFundingRate: "0.0001", nextFundingTime: Date.now() + 3600000 },
        ]),
        { status: 200 }
      );
    }
    if (url.includes(":generateContent")) {
      geminiCallCount += 1;
      lastGeminiPrompt = String(init?.body || "");
      const aiPayload = JSON.stringify({
        action: "SHORT",
        symbol: "SOLUSDT",
        confidence: 0.88,
        entryPrice: 150,
        stopLoss: 151.8,
        takeProfit: 145.5,
        positionFraction: 0.9,
        setupType: "TREND_CONTINUATION",
        recommendedLeverage: 5,
        technicalSummary: "Eligible SOLUSDT bearish momentum",
        reasoning: "Only SOLUSDT meets min order and risk constraints",
        rejectedPairs: ["BTCUSDT"],
      });
      return new Response(
        JSON.stringify({ candidates: [{ content: { parts: [{ text: aiPayload }] } }] }),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };

    // Case A: $15.00 USDT at 5x & 5% risk -> BTCUSDT (0.002 BTC = $190 min notional -> $38+ margin) rejected, SOLUSDT (0.1 SOL = $15 min) eligible!
    const resA = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["BTCUSDT", "SOLUSDT"],
          scanAllMarkets: false,
          allocatedCapitalUsdt: 15.0,
          maxRiskPerTradePct: 5.0,
          maxExposurePct: 80.0,
          tradingMode: "PAPER",
          futuresLeverage: 5,
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(resA.status, 200);
    const jsonA = (await resA.json()) as {
      approved: boolean;
      effectiveLeverage: number;
      decision: { symbol: string; action: string };
      eligibilityReport: {
        eligibleCount: number;
        rejectedCount: number;
        cheapestEligibleSymbol: string;
        results: Array<{ symbol: string; eligible: boolean; rejectionCode: string; minRequiredCapitalUsdt: number; rejectionReason: string }>;
      };
    };
    assert.equal(geminiCallCount, 1);
    assert.equal(jsonA.eligibilityReport.eligibleCount, 1);
    assert.equal(jsonA.eligibilityReport.rejectedCount, 1);
    assert.equal(jsonA.eligibilityReport.cheapestEligibleSymbol, "SOLUSDT");
    const btcRow = jsonA.eligibilityReport.results.find((r) => r.symbol === "BTCUSDT");
    assert.ok(btcRow && !btcRow.eligible);
    assert.equal(btcRow!.rejectionCode, "MARGIN_AND_FEES");
    assert.ok(btcRow!.minRequiredCapitalUsdt >= 20);
    assert.equal(jsonA.decision.symbol, "SOLUSDT");
    assert.equal(jsonA.effectiveLeverage, 5); // Never increased leverage!
    assert.ok(!lastGeminiPrompt.includes('"symbol":"BTCUSDT"'));

    // Case B: $0.50 USDT -> BOTH BTCUSDT & SOLUSDT fail -> MUST short-circuit without calling Gemini!
    const callsBeforeB = geminiCallCount;
    const resB = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["BTCUSDT", "SOLUSDT"],
          scanAllMarkets: false,
          allocatedCapitalUsdt: 0.5,
          maxRiskPerTradePct: 2.0,
          maxExposurePct: 80.0,
          tradingMode: "PAPER",
          futuresLeverage: 5,
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(resB.status, 200);
    assert.equal(geminiCallCount, callsBeforeB);
    const jsonB = (await resB.json()) as {
      approved: boolean;
      modelUsed: string;
      reason: string;
      decision: { action: string };
      eligibilityReport: { eligibleCount: number; lowestMinRequiredCapitalUsdt: number };
    };
    assert.equal(jsonB.approved, false);
    assert.equal(jsonB.modelUsed, "eligibility-guard");
    assert.equal(jsonB.decision.action, "NO_TRADE");
    assert.ok(jsonB.reason.startsWith("INSUFFICIENT BALANCE — TRADE SKIPPED"));
    assert.equal(jsonB.eligibilityReport.eligibleCount, 0);
    assert.ok(jsonB.eligibilityReport.lowestMinRequiredCapitalUsdt > 0.5);

    // Case C: Standalone POST /api/v1/markets/eligibility endpoint ($4.00 covers $3.02 margin+fees for 0.1 SOL @ $150, fails 1.5% risk limit)
    const eligRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/markets/eligibility", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["BTCUSDT", "SOLUSDT"],
          allocatedCapitalUsdt: 4.0,
          maxRiskPerTradePct: 1.5,
          maxExposurePct: 80.0,
          futuresLeverage: 5,
          tradingMode: "PAPER",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(eligRes.status, 200);
    const eligJson = (await eligRes.json()) as {
      eligibleCount: number;
      results: Array<{ symbol: string; rejectionCode: string; minMarginPlusFeesUsdt: number; minCapitalForRiskUsdt: number }>;
    };
    assert.equal(eligJson.eligibleCount, 0);
    const solElig = eligJson.results.find((r) => r.symbol === "SOLUSDT");
    assert.ok(solElig);
    assert.equal(solElig!.rejectionCode, "RISK_LIMIT");
    assert.ok(solElig!.minMarginPlusFeesUsdt > 3.0 && solElig!.minMarginPlusFeesUsdt < 4.0);
    assert.ok(solElig!.minCapitalForRiskUsdt > 4.0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Controlled parallel scan isolates timed-out symbol, preserves eligible markets, and emits stageTimingsMs", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;
  let maxConcurrentKlines = 0;
  let currentKlinesInFlight = 0;

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            { symbol: "BTCUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "0.001", minQty: "0.001" }, { filterType: "MIN_NOTIONAL", notional: "100" }] },
            { symbol: "ETHUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "0.001", minQty: "0.001" }, { filterType: "MIN_NOTIONAL", notional: "80" }] },
            { symbol: "BNBUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "0.01", minQty: "0.01" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
            { symbol: "SOLUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "0.1", minQty: "0.1" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
            { symbol: "XRPUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "1", minQty: "1" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
            { symbol: "DOGEUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "1", minQty: "1" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          { symbol: "BTCUSDT", lastPrice: "95000", priceChangePercent: "2.1", quoteVolume: "3000000000", highPrice: "96000", lowPrice: "94000" },
          { symbol: "ETHUSDT", lastPrice: "3200", priceChangePercent: "1.9", quoteVolume: "2000000000", highPrice: "3250", lowPrice: "3150" },
          { symbol: "BNBUSDT", lastPrice: "445", priceChangePercent: "2.8", quoteVolume: "800000000", highPrice: "455", lowPrice: "435" },
          { symbol: "SOLUSDT", lastPrice: "150", priceChangePercent: "4.1", quoteVolume: "1500000000", highPrice: "156", lowPrice: "144" },
          { symbol: "XRPUSDT", lastPrice: "2.1", priceChangePercent: "3.4", quoteVolume: "900000000", highPrice: "2.2", lowPrice: "2.0" },
          { symbol: "DOGEUSDT", lastPrice: "0.25", priceChangePercent: "5.2", quoteVolume: "950000000", highPrice: "0.27", lowPrice: "0.23" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(
        JSON.stringify([{ symbol: "BNBUSDT", markPrice: "445", lastFundingRate: "0.0001", nextFundingTime: Date.now() + 3600000 }]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/klines")) {
      currentKlinesInFlight += 1;
      if (currentKlinesInFlight > maxConcurrentKlines) maxConcurrentKlines = currentKlinesInFlight;
      try {
        // Simulate 1 slow/failing market without blocking others
        if (url.includes("DOGEUSDT")) {
          const err = new Error("Simulated symbol timeout");
          err.name = "TimeoutError";
          throw err;
        }
        await new Promise((r) => setTimeout(r, 12));
        const base = url.includes("BNB") ? 440 : url.includes("SOL") ? 145 : 2.0;
        const bars = makeCandles(80, base).map((c) => [
          c.openTime, String(c.open), String(c.high), String(c.low), String(c.close), String(c.volume), c.closeTime,
        ]);
        return new Response(JSON.stringify(bars), { status: 200 });
      } finally {
        currentKlinesInFlight -= 1;
      }
    }
    if (url.includes(":generateContent")) {
      const aiPayload = JSON.stringify({
        action: "LONG",
        symbol: "BNBUSDT",
        confidence: 0.85,
        entryPrice: 445,
        stopLoss: 438,
        takeProfit: 462,
        positionFraction: 0.8,
        setupType: "BREAKOUT",
        recommendedLeverage: 5,
        technicalSummary: "BNBUSDT breakout confirmed",
        reasoning: "Eligible capital and clean trend",
        rejectedPairs: ["BTCUSDT", "ETHUSDT"],
      });
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: aiPayload }] } }] }), { status: 200 });
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };
    const res = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["BTCUSDT", "ETHUSDT", "BNBUSDT", "SOLUSDT", "XRPUSDT", "DOGEUSDT"],
          scanAllMarkets: true,
          allocatedCapitalUsdt: 18.0,
          maxRiskPerTradePct: 5.0,
          maxExposurePct: 80.0,
          tradingMode: "PAPER",
          futuresLeverage: 5,
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(res.status, 200);
    const json = (await res.json()) as {
      approved: boolean;
      decision: { symbol: string; action: string };
      cycleDurationMs: number;
      stageTimingsMs: Record<string, number>;
    };
    assert.equal(json.decision.symbol, "BNBUSDT");
    assert.equal(json.approved, true);
    assert.ok(maxConcurrentKlines <= 4, `Expected concurrency <= 4, got ${maxConcurrentKlines}`);
    assert.ok(json.cycleDurationMs >= 0);
    assert.ok(typeof json.stageTimingsMs.geminiMs === "number");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Gemini AI timeout emits HTTP 504 GEMINI_AI_TIMEOUT (never WAF 502) and does not increment cycleCount", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes(":generateContent")) {
      return await new Promise<Response>((_, reject) => {
        const sig = init?.signal;
        if (sig?.aborted) {
          const e = new Error("Aborted");
          e.name = "AbortError";
          reject(e);
          return;
        }
        sig?.addEventListener("abort", () => {
          const e = new Error("Aborted by Gemini deadline");
          e.name = "AbortError";
          reject(e);
        });
      });
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    // 1. Direct GeminiAgentClient deadline cancellation
    const agent = new GeminiAgentClient("test-gemini-key-1234", "https://generativelanguage.googleapis.com/v1beta", "gemini-4-hydrogen");
    const snap = buildTechnicalSnapshot("BNBUSDT", makeCandles(80, 440), 2.1, 800_000_000);
    const started = Date.now();
    await assert.rejects(
      () =>
        agent.analyzeMarkets({
          snapshots: [snap],
          allocatedCapitalUsdt: 10,
          usedCapitalUsdt: 0,
          openPositionSymbols: [],
          recentPerformanceSummary: "",
          minConfidence: 0.7,
          minRiskRewardRatio: 1.5,
          allowNoTrade: true,
          futuresLeverage: 5,
          deadlineMs: 60,
        }),
      (err: Error) => err.name === "GeminiTimeoutError"
    );
    const elapsed = Date.now() - started;
    assert.ok(elapsed < 1000, `Expected quick deadline abort (<1000ms), got ${elapsed}ms`);

    // 2. Worker /api/v1/ai/analyze-now maps Gemini timeout to HTTP 504 and keeps cycleCount unchanged
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes(":generateContent")) {
        const e = new Error("Gemini deadline aborted");
        e.name = "AbortError";
        throw e;
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };
    const res = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          marketSnapshots: [snap],
          scannedMarketsCount: 1,
          allocatedCapitalUsdt: 20,
          maxRiskPerTradePct: 5,
          futuresLeverage: 5,
          tradingMode: "PAPER",
          symbolFilters: [{ symbol: "BNBUSDT", minNotional: 5, minQty: 0.01, stepSize: 0.01 }],
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(res.status, 504);
    const errJson = (await res.json()) as { component: string; wafBlocked: boolean; httpStatus: number };
    assert.equal(errJson.component, "GEMINI_AI_TIMEOUT");
    assert.equal(errJson.wafBlocked, false);
    assert.equal(errJson.httpStatus, 504);

    const statusRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/engine/status", { headers }),
      env,
      dummyCtx
    );
    const statusJson = (await statusRes.json()) as { runtime: { cycleCount: number } };
    assert.equal(statusJson.runtime.cycleCount, 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("IsolateRateLimiter & mapWithConcurrency bound fanout cleanly", async () => {
  const { mapWithConcurrency, linkAbortSignals } = await import("../rateLimit");
  let active = 0;
  let peak = 0;
  const linked = linkAbortSignals(2000);
  try {
    const res = await mapWithConcurrency(
      [1, 2, 3, 4, 5, 6, 7, 8],
      3,
      async (n) => {
        active += 1;
        if (active > peak) peak = active;
        await new Promise((r) => setTimeout(r, 10));
        active -= 1;
        if (n === 4) throw new Error("isolated error");
        return n * 10;
      },
      linked.signal
    );
    assert.ok(peak <= 3, `Expected peak <= 3, got ${peak}`);
    assert.equal(res[3].status, "rejected");
    assert.equal(res[0].status, "fulfilled");
    if (res[0].status === "fulfilled") assert.equal(res[0].value, 10);
  } finally {
    linked.cleanup();
  }
});

test("GeminiAgentClient fails over across multiple models on HTTP 503 high demand", async () => {
  const originalFetch = globalThis.fetch;
  const attempted: string[] = [];

  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const match = url.match(/\/models\/([^:]+):generateContent/);
    const modelName = match?.[1] || "unknown";
    attempted.push(modelName);
    if (modelName === "gemini-4-hydrogen" || modelName === "gemini-3.8-flash") {
      return new Response(
        JSON.stringify({
          error: {
            code: 503,
            message: "This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.",
            status: "UNAVAILABLE",
          },
        }),
        { status: 503, headers: { "Content-Type": "application/json" } }
      );
    }
    return new Response(
      JSON.stringify({
        candidates: [
          {
            content: {
              parts: [
                {
                  text: JSON.stringify({
                    action: "NO_TRADE",
                    symbol: "BNBUSDT",
                    confidence: 0.45,
                    entryPrice: 445.0,
                    stopLoss: 438.0,
                    takeProfit: 460.0,
                    positionFraction: 0.0,
                    setupType: "NONE",
                    recommendedLeverage: 5,
                    technicalSummary: "Low ADX range",
                    reasoning: "Wait for trend confirmation.",
                    rejectedPairs: ["BNBUSDT"],
                  }),
                },
              ],
            },
          },
        ],
      }),
      { status: 200, headers: { "Content-Type": "application/json" } }
    );
  }) as typeof fetch;

  try {
    const agent = new GeminiAgentClient(
      "test-gemini-key-1234",
      "https://generativelanguage.googleapis.com/v1beta",
      "gemini-4-hydrogen"
    );
    const snap = buildTechnicalSnapshot("BNBUSDT", makeCandles(80, 445), 1.4, 700_000_000);
    const res = await agent.analyzeMarkets({
      snapshots: [snap],
      allocatedCapitalUsdt: 10,
      usedCapitalUsdt: 0,
      openPositionSymbols: [],
      recentPerformanceSummary: "",
      minConfidence: 0.7,
      minRiskRewardRatio: 1.5,
      allowNoTrade: true,
      futuresLeverage: 5,
      deadlineMs: 12_000,
    });
    assert.equal(res.modelUsed, "gemini-3.5-flash-lite");
    assert.deepEqual(attempted, ["gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.5-flash-lite"]);
    assert.equal(res.decision.action, "NO_TRADE");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker /api/v1/ai/analyze-now returns HTTP 503 GEMINI_AI_UNAVAILABLE (never HTTP 502) when all models 503", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;

  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes(":generateContent")) {
      return new Response(
        JSON.stringify({
          error: {
            code: 503,
            message: "This model is currently experiencing high demand. Spikes in demand are usually temporary.",
            status: "UNAVAILABLE",
          },
        }),
        { status: 503, headers: { "Content-Type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const snap = buildTechnicalSnapshot("BNBUSDT", makeCandles(80, 445), 1.4, 700_000_000);
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };
    const res = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          marketSnapshots: [snap],
          scannedMarketsCount: 1,
          allocatedCapitalUsdt: 20,
          maxRiskPerTradePct: 5,
          futuresLeverage: 5,
          tradingMode: "PAPER",
          symbolFilters: [{ symbol: "BNBUSDT", minNotional: 5, minQty: 0.01, stepSize: 0.01 }],
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(res.status, 503);
    const json = (await res.json()) as {
      error: string;
      component: string;
      httpStatus: number;
      wafBlocked: boolean;
    };
    assert.equal(json.component, "GEMINI_AI_UNAVAILABLE");
    assert.equal(json.httpStatus, 503);
    assert.equal(json.wafBlocked, false);
    assert.match(json.error, /503|overloaded|high demand/i);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("GeminiAgentClient uses LOW thinkingLevel for gemini-3.8-flash and recovers cleanly from thinking-level 400", async () => {
  const originalFetch = globalThis.fetch;
  const seenThinkingConfigs: Array<{ model: string; thinkingConfig: unknown }> = [];

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const match = url.match(/\/models\/([^:]+):generateContent/);
    const modelName = match?.[1] || "unknown";
    const parsedBody = init?.body ? (JSON.parse(String(init.body)) as { generationConfig?: { thinkingConfig?: unknown } }) : {};
    const thinkingConfig = parsedBody.generationConfig?.thinkingConfig;
    seenThinkingConfigs.push({ model: modelName, thinkingConfig });

    if (modelName === "gemini-4-hydrogen") {
      return new Response(
        JSON.stringify({
          error: {
            code: 503,
            message: "This model is currently experiencing high demand.",
            status: "UNAVAILABLE",
          },
        }),
        { status: 503, headers: { "Content-Type": "application/json" } }
      );
    }

    if (modelName === "gemini-3.8-flash" && thinkingConfig !== undefined) {
      assert.deepEqual(thinkingConfig, { thinkingLevel: "LOW" });
      return new Response(
        JSON.stringify({
          error: {
            code: 400,
            message: "Thinking level LOW is not supported for this model.",
            status: "INVALID_ARGUMENT",
          },
        }),
        { status: 400, headers: { "Content-Type": "application/json" } }
      );
    }

    return new Response(
      JSON.stringify({
        candidates: [
          {
            content: {
              parts: [
                {
                  text: JSON.stringify({
                    action: "NO_TRADE",
                    symbol: "BNBUSDT",
                    confidence: 0.4,
                    entryPrice: 445.0,
                    stopLoss: 438.0,
                    takeProfit: 460.0,
                    positionFraction: 0.0,
                    setupType: "NONE",
                    recommendedLeverage: 5,
                    technicalSummary: "Range",
                    reasoning: "Wait.",
                    rejectedPairs: ["BNBUSDT"],
                  }),
                },
              ],
            },
          },
        ],
      }),
      { status: 200, headers: { "Content-Type": "application/json" } }
    );
  }) as typeof fetch;

  try {
    const agent = new GeminiAgentClient(
      "test-gemini-key-1234",
      "https://generativelanguage.googleapis.com/v1beta",
      "gemini-4-hydrogen"
    );
    const snap = buildTechnicalSnapshot("BNBUSDT", makeCandles(80, 445), 1.4, 700_000_000);
    const res = await agent.analyzeMarkets({
      snapshots: [snap],
      allocatedCapitalUsdt: 10,
      usedCapitalUsdt: 0,
      openPositionSymbols: [],
      recentPerformanceSummary: "",
      minConfidence: 0.7,
      minRiskRewardRatio: 1.5,
      allowNoTrade: true,
      futuresLeverage: 5,
      deadlineMs: 12_000,
    });
    assert.equal(res.modelUsed, "gemini-3.8-flash");
    assert.deepEqual(seenThinkingConfigs, [
      { model: "gemini-4-hydrogen", thinkingConfig: { thinkingLevel: "LOW" } },
      { model: "gemini-3.8-flash", thinkingConfig: { thinkingLevel: "LOW" } },
      { model: "gemini-3.8-flash", thinkingConfig: undefined },
    ]);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Ranked multi-candidate pipeline advances past NO_TRADE, strategy failure, and eligibility failure to execute #4 DOGEUSDT", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;

  const makeTrendCandles = (start: number, drift: number, wickPct = 0.006) => {
    const out: OHLCVCandle[] = [];
    let p = start;
    for (let i = 0; i < 80; i++) {
      const close = Math.max(0.05, p + drift + Math.sin(i / 4) * Math.abs(drift) * 0.4);
      out.push({
        openTime: 1700000000000 + i * 3600000,
        open: p,
        high: Math.max(p, close) * (1 + wickPct),
        low: Math.min(p, close) * (1 - wickPct),
        close,
        volume: 2000 + i * 35,
        closeTime: 1700003599000 + i * 3600000,
      });
      p = close;
    }
    return out;
  };

  const bnbSnap = buildTechnicalSnapshot("BNBUSDT", makeTrendCandles(440, 0.05, 0.002), 0.3, 600_000_000, "NEUTRAL", 0.005);
  const btcSnap = buildTechnicalSnapshot("BTCUSDT", makeTrendCandles(80000, 180, 0.004), 2.8, 3_500_000_000, "BULLISH", 0.01);
  const xrpSnap = buildTechnicalSnapshot("XRPUSDT", makeTrendCandles(2.0, 0.004, 0.002), 3.1, 900_000_000, "BULLISH", 0.01);
  const dogeSnap = buildTechnicalSnapshot("DOGEUSDT", makeTrendCandles(0.25, 0.0005, 0.0018), 5.4, 1_100_000_000, "BULLISH", 0.01);

  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes(":generateContent")) {
      const rankedPayload = JSON.stringify({
        candidates: [
          {
            action: "NO_TRADE",
            symbol: "BNBUSDT",
            confidence: 0.35,
            entryPrice: bnbSnap.lastPrice,
            stopLoss: 0,
            takeProfit: 0,
            positionFraction: 0,
            setupType: "NONE",
            recommendedLeverage: 5,
            technicalSummary: "BNBUSDT choppy sideways range",
            reasoning: "Confidence 35% NONE — wait.",
            rejectedPairs: ["BNBUSDT"],
          },
          {
            action: "SHORT",
            symbol: "XRPUSDT",
            confidence: 0.84,
            entryPrice: xrpSnap.lastPrice,
            stopLoss: xrpSnap.lastPrice * 1.008,
            takeProfit: xrpSnap.lastPrice * 0.975,
            positionFraction: 0.6,
            setupType: "PULLBACK_RECLAIM",
            recommendedLeverage: 5,
            technicalSummary: "Counter-trend short attempt",
            reasoning: "Will be rejected by active LONG-only EMA strategy rule.",
            rejectedPairs: [],
          },
          {
            action: "LONG",
            symbol: "DOGEUSDT",
            confidence: 0.87,
            entryPrice: dogeSnap.lastPrice,
            stopLoss: dogeSnap.lastPrice * 0.992,
            takeProfit: dogeSnap.lastPrice * 1.022,
            positionFraction: 0.75,
            setupType: "TREND_CONTINUATION",
            recommendedLeverage: 5,
            technicalSummary: "1h + 4h BULL_STACK alignment with surge",
            reasoning: "Strong DOGEUSDT breakout passing all technical, strategy, and $4.55 eligibility limits.",
            rejectedPairs: [],
          },
        ],
        rejectedPairs: ["BNBUSDT", "BTCUSDT"],
      });
      return new Response(
        JSON.stringify({ candidates: [{ content: { parts: [{ text: rankedPayload }] } }] }),
        { status: 200, headers: { "Content-Type": "application/json" } }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };
    const res = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          marketSnapshots: [bnbSnap, btcSnap, xrpSnap, dogeSnap],
          scannedMarketsCount: 60,
          allocatedCapitalUsdt: 4.55,
          maxRiskPerTradePct: 1.5,
          maxExposurePct: 80.0,
          futuresLeverage: 5,
          minConfidence: 0.7,
          minRiskRewardRatio: 1.5,
          tradingMode: "PAPER",
          engineRunning: true,
          symbolFilters: [
            { symbol: "BNBUSDT", minNotional: 5.35, minQty: 0.01, stepSize: 0.01 },
            { symbol: "BTCUSDT", minNotional: 100.0, minQty: 0.001, stepSize: 0.001 },
            { symbol: "XRPUSDT", minNotional: 5.0, minQty: 1, stepSize: 1 },
            { symbol: "DOGEUSDT", minNotional: 5.0, minQty: 1, stepSize: 1 },
          ],
          strategyRules: [
            {
              name: "Bull EMA9/21 Guard",
              symbol: "XRPUSDT",
              timeframe: "1h",
              fastEma: 9,
              slowEma: 21,
              rsiBuyMax: 75,
              requireMacd: false,
              requireVwap: false,
            },
          ],
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(res.status, 200);
    const json = (await res.json()) as {
      approved: boolean;
      decision: { action: string; symbol: string };
      rankedSelection: {
        totalMarketsAnalyzed: number;
        validLongCount: number;
        validShortCount: number;
        rejectedCount: number;
        executionStatus: string;
        selectedSymbol: string;
        selectedDirection: string;
        candidates: Array<{
          rank: number;
          symbol: string;
          direction: string;
          technicalValid: boolean;
          strategyPassed: boolean;
          executionEligible: boolean;
          status: string;
          rejectionReason: string;
        }>;
      };
    };

    assert.equal(json.approved, true);
    assert.equal(json.decision.symbol, "DOGEUSDT");
    assert.equal(json.decision.action, "LONG");
    assert.equal(json.rankedSelection.totalMarketsAnalyzed, 60);
    assert.equal(json.rankedSelection.selectedSymbol, "DOGEUSDT");
    assert.equal(json.rankedSelection.selectedDirection, "LONG");
    assert.equal(json.rankedSelection.executionStatus, "SELECTED_FOR_EXECUTION");
    assert.ok(json.rankedSelection.validLongCount >= 2); // BTCUSDT & DOGEUSDT both technically valid LONG!
    assert.ok(json.rankedSelection.rejectedCount >= 3);

    const bnbRow = json.rankedSelection.candidates.find((c) => c.symbol === "BNBUSDT");
    const btcRow = json.rankedSelection.candidates.find((c) => c.symbol === "BTCUSDT");
    const xrpRow = json.rankedSelection.candidates.find((c) => c.symbol === "XRPUSDT");
    const dogeRow = json.rankedSelection.candidates.find((c) => c.symbol === "DOGEUSDT");

    assert.equal(bnbRow?.status, "REJECTED_TECHNICAL");
    assert.equal(btcRow?.technicalValid, true);
    assert.equal(btcRow?.strategyPassed, true);
    assert.equal(btcRow?.executionEligible, false);
    assert.equal(btcRow?.status, "REJECTED_ELIGIBILITY");
    assert.equal(xrpRow?.status, "REJECTED_STRATEGY");
    assert.equal(dogeRow?.status, "SELECTED");
    assert.equal(dogeRow?.rank, 1);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Binance Futures Testnet scheduled cycle skips NO_TRADE #1, executes #2 SOLUSDT order + SL/TP, and marks #3 STANDBY_VALID", async () => {
  const { runScheduledUserCycle } = await import("../worker");
  const { FreePlanStorageVault } = await import("../storageVault");
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const vault = new FreePlanStorageVault(env);
  const uid = "worker_owner";

  await vault.saveEncryptedCredentials(
    uid,
    "testnet_api_key_example_123456",
    "testnet_api_secret_example_123456",
    "TESTNET",
    1,
    true,
    50,
    50
  );
  await vault.saveEngineConfig({
    userId: uid,
    tradingMode: "TESTNET",
    liveModeUnlocked: false,
    allocatedCapitalUsdt: 20,
    futuresLeverage: 5,
    futuresMarginType: "ISOLATED",
    maxRiskPerTradePct: 5,
    maxDailyLossPct: 5,
    maxOpenPositions: 4,
    maxExposurePct: 80,
    minRiskRewardRatio: 1.5,
    minConfidence: 0.7,
    allowNoTrade: true,
    keepTrackingEnabled: false,
    scanAllMarkets: false,
    watchlistPairs: ["BNBUSDT", "SOLUSDT", "DOGEUSDT"],
    strategyRules: [],
    updatedAtIso: new Date().toISOString(),
  });
  await vault.saveEngineRuntime({
    userId: uid,
    status: "RUNNING",
    activeMode: "TESTNET",
    allocatedCapitalUsdt: 20,
    allocatedUsedUsdt: 0,
    dailyPnlUsdt: 0,
    totalRealizedPnlUsdt: 0,
    openPositionsCount: 0,
    cycleCount: 0,
    lastCycleTimestampMs: 0,
    lastActionSummary: "",
    recentOrderTimestampsMs: {},
  });

  const originalFetch = globalThis.fetch;
  const placedOrders: Array<{ url: string; body: string }> = [];

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          totalWalletBalance: "50.0",
          availableBalance: "50.0",
          assets: [{ asset: "USDT", walletBalance: "50.0", availableBalance: "50.0" }],
          positions: [],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v2/positionRisk")) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    if (url.includes("/fapi/v1/positionSide/dual")) {
      return new Response(JSON.stringify({ dualSidePosition: false }), { status: 200 });
    }
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            { symbol: "BNBUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "0.01", minQty: "0.01" }, { filterType: "PRICE_FILTER", tickSize: "0.01" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
            { symbol: "SOLUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "0.1", minQty: "0.1" }, { filterType: "PRICE_FILTER", tickSize: "0.01" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
            { symbol: "DOGEUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "1", minQty: "1" }, { filterType: "PRICE_FILTER", tickSize: "0.0001" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          { symbol: "BNBUSDT", lastPrice: "445", priceChangePercent: "0.5", quoteVolume: "600000000", highPrice: "450", lowPrice: "440" },
          { symbol: "SOLUSDT", lastPrice: "150", priceChangePercent: "4.2", quoteVolume: "1200000000", highPrice: "155", lowPrice: "145" },
          { symbol: "DOGEUSDT", lastPrice: "0.25", priceChangePercent: "3.1", quoteVolume: "800000000", highPrice: "0.26", lowPrice: "0.24" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    if (url.includes("/fapi/v1/klines")) {
      const base = url.includes("BNB") ? 445 : url.includes("SOL") ? 145 : 0.24;
      const bars = makeCandles(80, base).map((c) => [
        c.openTime, String(c.open), String(c.high), String(c.low), String(c.close), String(c.volume), c.closeTime,
      ]);
      return new Response(JSON.stringify(bars), { status: 200 });
    }
    if (url.includes(":generateContent")) {
      const aiPayload = JSON.stringify({
        candidates: [
          {
            action: "NO_TRADE",
            symbol: "BNBUSDT",
            confidence: 0.35,
            entryPrice: 445,
            stopLoss: 0,
            takeProfit: 0,
            positionFraction: 0,
            setupType: "NONE",
            recommendedLeverage: 5,
            technicalSummary: "No setup",
            reasoning: "Choppy range",
            rejectedPairs: [],
          },
          {
            action: "LONG",
            symbol: "SOLUSDT",
            confidence: 0.88,
            entryPrice: 150,
            stopLoss: 147,
            takeProfit: 158,
            positionFraction: 0.5,
            setupType: "TREND_CONTINUATION",
            recommendedLeverage: 5,
            technicalSummary: "SOL bullish",
            reasoning: "Strong trend",
            rejectedPairs: [],
          },
          {
            action: "LONG",
            symbol: "DOGEUSDT",
            confidence: 0.82,
            entryPrice: 0.25,
            stopLoss: 0.244,
            takeProfit: 0.268,
            positionFraction: 0.4,
            setupType: "BREAKOUT",
            recommendedLeverage: 5,
            technicalSummary: "DOGE backup",
            reasoning: "Standby candidate",
            rejectedPairs: [],
          },
        ],
      });
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: aiPayload }] } }] }), { status: 200 });
    }
    if (url.includes("/fapi/v1/leverage") || url.includes("/fapi/v1/marginType")) {
      return new Response(JSON.stringify({ code: 200, msg: "success" }), { status: 200 });
    }
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      const bodyStr = String(init.body || url);
      placedOrders.push({ url, body: bodyStr });
      if (url.includes("STOP_MARKET") || bodyStr.includes("STOP_MARKET")) {
        return new Response(JSON.stringify({ orderId: 99002, symbol: "SOLUSDT", status: "NEW", type: "STOP_MARKET" }), { status: 200 });
      }
      if (url.includes("TAKE_PROFIT_MARKET") || bodyStr.includes("TAKE_PROFIT_MARKET")) {
        return new Response(JSON.stringify({ orderId: 99003, symbol: "SOLUSDT", status: "NEW", type: "TAKE_PROFIT_MARKET" }), { status: 200 });
      }
      return new Response(
        JSON.stringify({
          orderId: 99001,
          symbol: "SOLUSDT",
          status: "FILLED",
          executedQty: "0.2",
          avgPrice: "150.0",
          cumQuote: "30.0",
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/order") && (!init?.method || init.method === "GET")) {
      return new Response(JSON.stringify({ orderId: 99001, symbol: "SOLUSDT", status: "FILLED", executedQty: "0.2", avgPrice: "150.0", cumQuote: "30.0" }), { status: 200 });
    }
    if (url.includes("/fapi/v1/openOrders")) {
      return new Response(
        JSON.stringify([
          { orderId: 99002, symbol: "SOLUSDT", type: "STOP_MARKET", status: "NEW" },
          { orderId: 99003, symbol: "SOLUSDT", type: "TAKE_PROFIT_MARKET", status: "NEW" },
        ]),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    await runScheduledUserCycle(uid, env, vault);
    const runtime = await vault.getEngineRuntime(uid);
    const tracked = await vault.getTrackedPositions(uid);
    const report = runtime.lastRankedSelection as {
      executionStatus: string;
      selectedSymbol: string;
      selectedDirection: string;
      candidates: Array<{ symbol: string; status: string }>;
    };

    assert.ok(placedOrders.some((o) => o.url.includes("testnet.binancefuture.com") && o.body.includes("SOLUSDT")));
    assert.equal(report.executionStatus, "EXECUTED");
    assert.equal(report.selectedSymbol, "SOLUSDT");
    assert.equal(report.selectedDirection, "LONG");
    assert.equal(report.candidates.find((c) => c.symbol === "SOLUSDT")?.status, "EXECUTED");
    assert.equal(report.candidates.find((c) => c.symbol === "DOGEUSDT")?.status, "STANDBY_VALID");
    assert.equal(report.candidates.find((c) => c.symbol === "BNBUSDT")?.status, "REJECTED_TECHNICAL");
    assert.equal(tracked.length, 1);
    assert.equal(tracked[0]?.symbol, "SOLUSDT");
    assert.equal(tracked[0]?.stopLossVerified, true);
    assert.equal(tracked[0]?.takeProfitVerified, true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker CORS preflight, X-Worker-Token auth, /api/v1/ai/test, and fast /api/binance/diagnostics", async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("generativelanguage.googleapis.com")) {
      return new Response(
        JSON.stringify({ candidates: [{ content: { parts: [{ text: '{"status":"ready"}' }] } }] }),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key" });

    // 1. OPTIONS CORS preflight must include X-Worker-Token
    const preflight = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/diagnostics", {
        method: "OPTIONS",
        headers: { Origin: "https://nemotrade.example.com" },
      }),
      env,
      dummyCtx
    );
    assert.equal(preflight.status, 204);
    assert.ok((preflight.headers.get("Access-Control-Allow-Headers") || "").includes("X-Worker-Token"));

    // 2. /health exposes readiness flags cleanly
    const healthRes = await worker.fetch(new Request("https://worker.example.dev/health"), env, dummyCtx);
    assert.equal(healthRes.status, 200);
    const healthJson = (await healthRes.json()) as Record<string, unknown>;
    assert.equal(healthJson.geminiConfigured, true);
    assert.equal(healthJson.workerTokenConfigured, true);

    // 3. Wrong X-Worker-Token returns structured 401
    const badAuth = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/diagnostics?env=MAINNET", {
        headers: { "X-Worker-Token": "wrong-token" },
      }),
      env,
      dummyCtx
    );
    assert.equal(badAuth.status, 401);
    const badAuthJson = (await badAuth.json()) as { component?: string; recommendedAction?: string };
    assert.equal(badAuthJson.component, "WORKER_AUTH");
    assert.ok(badAuthJson.recommendedAction);

    // 4. Valid X-Worker-Token reaches /api/binance/diagnostics with PASS for CLOUDFLARE_CONNECTED & GEMINI_CONNECTED
    const diagRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/diagnostics?env=MAINNET", {
        headers: { "X-Worker-Token": "test-worker-secret-token" },
      }),
      env,
      dummyCtx
    );
    assert.equal(diagRes.status, 200);
    const diagJson = (await diagRes.json()) as {
      environment: string;
      checks: Array<{ key: string; status: string; ok: boolean; httpStatus: number }>;
    };
    assert.equal(diagJson.environment, "MAINNET");
    assert.equal(diagJson.checks.find((c) => c.key === "CLOUDFLARE_CONNECTED")?.status, "PASS");
    assert.equal(diagJson.checks.find((c) => c.key === "GEMINI_CONNECTED")?.status, "PASS");
    assert.equal(diagJson.checks.find((c) => c.key === "MARKET_DATA_CONNECTED")?.status, "PASS");

    // 5. /api/v1/ai/test alias works alongside /api/v1/ai/test-connection
    const aiTestRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/test", {
        method: "POST",
        headers: { Authorization: "Bearer test-worker-secret-token" },
      }),
      env,
      dummyCtx
    );
    assert.equal(aiTestRes.status, 200);
    const aiTestJson = (await aiTestRes.json()) as { ok: boolean; modelUsed: string };
    assert.equal(aiTestJson.ok, true);
    assert.ok(aiTestJson.modelUsed.length > 0);

    // 6. Missing GEMINI_API_KEY surfaces real FAIL on GEMINI_CONNECTED while Worker itself still PASSES
    const noGeminiEnv = makeEnv({ GEMINI_API_KEY: "" });
    const noGeminiDiag = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/diagnostics?env=MAINNET", {
        headers: { "X-Worker-Token": "test-worker-secret-token" },
      }),
      noGeminiEnv,
      dummyCtx
    );
    assert.equal(noGeminiDiag.status, 200);
    const noGeminiJson = (await noGeminiDiag.json()) as {
      checks: Array<{ key: string; status: string; component: string }>;
    };
    assert.equal(noGeminiJson.checks.find((c) => c.key === "CLOUDFLARE_CONNECTED")?.status, "PASS");
    assert.equal(noGeminiJson.checks.find((c) => c.key === "GEMINI_CONNECTED")?.status, "FAIL");
    assert.equal(noGeminiJson.checks.find((c) => c.key === "GEMINI_CONNECTED")?.component, "GEMINI_API_KEY_MISSING");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Dynamic USD-M perpetual markets list includes >60 pairs (TRXUSDT, HOMEUSDT), excludes delivery/settling, and supports search + pagination", async () => {
  const originalFetch = globalThis.fetch;

  const symbolsPayload = [
    ...Array.from({ length: 70 }, (_, idx) => ({
      symbol: `PAIR${String(idx + 1).padStart(2, "0")}USDT`,
      status: "TRADING",
      contractType: "PERPETUAL",
      baseAsset: `PAIR${idx + 1}`,
      quoteAsset: "USDT",
      filters: [
        { filterType: "LOT_SIZE", stepSize: "0.1", minQty: "0.1", maxQty: "100000" },
        { filterType: "PRICE_FILTER", tickSize: "0.001", minPrice: "0.001" },
        { filterType: "MIN_NOTIONAL", notional: "5" },
      ],
    })),
    {
      symbol: "TRXUSDT",
      status: "TRADING",
      contractType: "PERPETUAL",
      baseAsset: "TRX",
      quoteAsset: "USDT",
      filters: [
        { filterType: "LOT_SIZE", stepSize: "1", minQty: "1", maxQty: "1000000" },
        { filterType: "PRICE_FILTER", tickSize: "0.00001", minPrice: "0.00001" },
        { filterType: "MIN_NOTIONAL", notional: "5" },
      ],
    },
    {
      symbol: "HOMEUSDT",
      status: "TRADING",
      contractType: "PERPETUAL",
      baseAsset: "HOME",
      quoteAsset: "USDT",
      filters: [
        { filterType: "LOT_SIZE", stepSize: "1", minQty: "1", maxQty: "1000000" },
        { filterType: "PRICE_FILTER", tickSize: "0.0001", minPrice: "0.0001" },
        { filterType: "MIN_NOTIONAL", notional: "5" },
      ],
    },
    {
      symbol: "BTCUSDT_260626",
      status: "TRADING",
      contractType: "CURRENT_QUARTER",
      baseAsset: "BTC",
      quoteAsset: "USDT",
      filters: [],
    },
    {
      symbol: "OLDUSDT",
      status: "SETTLING",
      contractType: "PERPETUAL",
      baseAsset: "OLD",
      quoteAsset: "USDT",
      filters: [],
    },
  ];

  const tickersPayload = [
    ...Array.from({ length: 70 }, (_, idx) => ({
      symbol: `PAIR${String(idx + 1).padStart(2, "0")}USDT`,
      lastPrice: String(10 + idx),
      priceChangePercent: "1.5",
      quoteVolume: String(50_000_000 - idx * 500_000),
      highPrice: String(11 + idx),
      lowPrice: String(9 + idx),
    })),
    { symbol: "TRXUSDT", lastPrice: "0.2485", priceChangePercent: "2.1", quoteVolume: "1800000", highPrice: "0.252", lowPrice: "0.241" },
    { symbol: "HOMEUSDT", lastPrice: "0.0325", priceChangePercent: "8.4", quoteVolume: "450000", highPrice: "0.035", lowPrice: "0.029" },
    { symbol: "BTCUSDT_260626", lastPrice: "96000", priceChangePercent: "0.5", quoteVolume: "90000000", highPrice: "97000", lowPrice: "95000" },
    { symbol: "OLDUSDT", lastPrice: "1.2", priceChangePercent: "-2.0", quoteVolume: "900000", highPrice: "1.3", lowPrice: "1.1" },
  ];

  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(JSON.stringify({ symbols: symbolsPayload }), { status: 200 });
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(JSON.stringify(tickersPayload), { status: 200 });
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const env = makeEnv();
    const allRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/markets/explorer?env=MAINNET", {
        headers: { "X-Worker-Token": "test-worker-secret-token" },
      }),
      env,
      dummyCtx
    );
    assert.equal(allRes.status, 200);
    const allJson = (await allRes.json()) as {
      totalCount: number;
      filteredCount: number;
      serverTimestampMs: number;
      tickers: Array<{ symbol: string }>;
    };
    assert.equal(allJson.totalCount, 72);
    assert.ok(allJson.tickers.length > 60);
    assert.ok(allJson.serverTimestampMs > 0);
    assert.ok(allJson.tickers.some((t) => t.symbol === "TRXUSDT"));
    assert.ok(allJson.tickers.some((t) => t.symbol === "HOMEUSDT"));
    assert.ok(!allJson.tickers.some((t) => t.symbol === "BTCUSDT_260626"));
    assert.ok(!allJson.tickers.some((t) => t.symbol === "OLDUSDT"));

    // Search specifically for HOMEUSDT
    const searchRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/markets/explorer?env=MAINNET&search=HOME", {
        headers: { "X-Worker-Token": "test-worker-secret-token" },
      }),
      env,
      dummyCtx
    );
    assert.equal(searchRes.status, 200);
    const searchJson = (await searchRes.json()) as {
      totalCount: number;
      filteredCount: number;
      tickers: Array<{ symbol: string }>;
    };
    assert.equal(searchJson.totalCount, 72);
    assert.equal(searchJson.filteredCount, 1);
    assert.equal(searchJson.tickers[0]?.symbol, "HOMEUSDT");

    // Pagination page 2 (offset=50, limit=50)
    const pageRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/markets/explorer?env=MAINNET&offset=50&limit=50", {
        headers: { "X-Worker-Token": "test-worker-secret-token" },
      }),
      env,
      dummyCtx
    );
    assert.equal(pageRes.status, 200);
    const pageJson = (await pageRes.json()) as { tickers: Array<{ symbol: string }>; totalCount: number };
    assert.equal(pageJson.totalCount, 72);
    assert.equal(pageJson.tickers.length, 22);
    assert.ok(pageJson.tickers.some((t) => t.symbol === "TRXUSDT"));
    assert.ok(pageJson.tickers.some((t) => t.symbol === "HOMEUSDT"));
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("RiskEngine + Worker execution resolves positionFraction below MIN_NOTIONAL and enforces strict No Leverage Mode (1x)", async () => {
  const originalFetch = globalThis.fetch;
  const leverageCalls: string[] = [];
  const orderCalls: string[] = [];
  const { runScheduledUserCycle } = await import("../worker");
  const { FreePlanStorageVault } = await import("../storageVault");

  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key" });
  const vault = new FreePlanStorageVault(env);
  const uid = "u_no_lev_exec";

  await vault.saveEncryptedCredentials(
    uid,
    "test_api_key_123456",
    "test_api_secret_123456",
    "TESTNET",
    1,
    true,
    15.0,
    15.0
  );
  await vault.saveEngineConfig({
    userId: uid,
    tradingMode: "TESTNET",
    liveModeUnlocked: false,
    allocatedCapitalUsdt: 15.0,
    futuresLeverage: 10,
    noLeverageMode: true,
    futuresMarginType: "ISOLATED",
    maxRiskPerTradePct: 2.0,
    maxDailyLossPct: 6.0,
    maxOpenPositions: 3,
    maxExposurePct: 80,
    minRiskRewardRatio: 1.5,
    minConfidence: 0.72,
    allowNoTrade: true,
    keepTrackingEnabled: true,
    scanAllMarkets: false,
    watchlistPairs: ["SOLUSDT"],
    strategyRules: [],
    updatedAtIso: new Date().toISOString(),
  });
  await vault.saveEngineRuntime({
    userId: uid,
    status: "RUNNING",
    activeMode: "TESTNET",
    allocatedCapitalUsdt: 15.0,
    allocatedUsedUsdt: 0,
    dailyPnlUsdt: 0,
    totalRealizedPnlUsdt: 0,
    openPositionsCount: 0,
    cycleCount: 0,
    lastCycleTimestampMs: 0,
    lastActionSummary: "",
    recentOrderTimestampsMs: {},
  });

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          totalWalletBalance: "15.0",
          availableBalance: "15.0",
          assets: [{ asset: "USDT", walletBalance: "15.0", availableBalance: "15.0" }],
          positions: [],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v2/positionRisk")) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    if (url.includes("/fapi/v1/positionSide/dual")) {
      return new Response(JSON.stringify({ dualSidePosition: false }), { status: 200 });
    }
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "SOLUSDT",
              status: "TRADING",
              contractType: "PERPETUAL",
              baseAsset: "SOL",
              quoteAsset: "USDT",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.01", minQty: "0.01", maxQty: "10000" },
                { filterType: "PRICE_FILTER", tickSize: "0.01", minPrice: "0.01" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          { symbol: "SOLUSDT", lastPrice: "150.0", priceChangePercent: "4.2", quoteVolume: "900000000", highPrice: "155", lowPrice: "145" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/klines")) {
      const bars = makeCandles(80, 145).map((c) => [
        c.openTime, String(c.open), String(c.high), String(c.low), String(c.close), String(c.volume), c.closeTime,
      ]);
      return new Response(JSON.stringify(bars), { status: 200 });
    }
    if (url.includes(":generateContent")) {
      // AI suggests small positionFraction (0.15 => $2.25 < $5 MIN_NOTIONAL!) and higher leverage (5x)
      const aiPayload = JSON.stringify({
        candidates: [
          {
            action: "LONG",
            symbol: "SOLUSDT",
            confidence: 0.87,
            entryPrice: 150.0,
            stopLoss: 146.5,
            takeProfit: 158.5,
            positionFraction: 0.15,
            setupType: "TREND_CONTINUATION",
            recommendedLeverage: 5,
            technicalSummary: "Strong upward structure",
            reasoning: "Clean breakout",
            rejectedPairs: [],
          },
        ],
      });
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: aiPayload }] } }] }), { status: 200 });
    }
    if (url.includes("/fapi/v1/leverage")) {
      leverageCalls.push(`${url}::${String(init?.body || "")}`);
      return new Response(JSON.stringify({ leverage: 1 }), { status: 200 });
    }
    if (url.includes("/fapi/v1/marginType")) {
      return new Response(JSON.stringify({ code: 200, msg: "success" }), { status: 200 });
    }
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      const bodyStr = String(init.body || url);
      orderCalls.push(bodyStr);
      if (url.includes("STOP_MARKET") || bodyStr.includes("STOP_MARKET")) {
        return new Response(JSON.stringify({ orderId: 77002, symbol: "SOLUSDT", status: "NEW", type: "STOP_MARKET" }), { status: 200 });
      }
      if (url.includes("TAKE_PROFIT_MARKET") || bodyStr.includes("TAKE_PROFIT_MARKET")) {
        return new Response(JSON.stringify({ orderId: 77003, symbol: "SOLUSDT", status: "NEW", type: "TAKE_PROFIT_MARKET" }), { status: 200 });
      }
      return new Response(
        JSON.stringify({ orderId: 77001, symbol: "SOLUSDT", status: "FILLED", executedQty: "0.04", avgPrice: "150.0", cumQuote: "6.00" }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/order") && (!init?.method || init.method === "GET")) {
      return new Response(
        JSON.stringify({ orderId: 77001, symbol: "SOLUSDT", status: "FILLED", executedQty: "0.04", avgPrice: "150.0", cumQuote: "6.00" }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/openOrders")) {
      return new Response(
        JSON.stringify([
          { orderId: 77002, symbol: "SOLUSDT", type: "STOP_MARKET", status: "NEW" },
          { orderId: 77003, symbol: "SOLUSDT", type: "TAKE_PROFIT_MARKET", status: "NEW" },
        ]),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    await runScheduledUserCycle(uid, env, vault);
    const runtime = await vault.getEngineRuntime(uid);
    const tracked = await vault.getTrackedPositions(uid);
    const report = runtime.lastRankedSelection as {
      executionStatus: string;
      selectedSymbol: string;
      candidates: Array<{ symbol: string; status: string; effectiveLeverage?: number }>;
    };

    assert.equal(report.executionStatus, "EXECUTED");
    assert.equal(report.selectedSymbol, "SOLUSDT");
    assert.ok(leverageCalls.some((c) => c.includes("leverage=1")));
    assert.ok(!leverageCalls.some((c) => c.includes("leverage=5") || c.includes("leverage=10")));
    assert.ok(orderCalls.length >= 3);
    assert.equal(tracked.length, 1);
    assert.equal(tracked[0]?.leverage, 1);
    assert.equal(tracked[0]?.stopLossVerified, true);
    assert.equal(tracked[0]?.takeProfitVerified, true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Eligibility checker explains TRXUSDT $6.26 vs $5.02 breakdown at 1x and finds affordableMinLeverage for $4.55 balance", () => {
  // TRXUSDT with ~$5.00 minNotional, 80% maxExposure, 1.5% risk, $4.55 available at 1x
  const trx1x = evaluateSymbolEligibility(
    {
      symbol: "TRXUSDT",
      lastPrice: 0.251,
      minNotional: 5.0,
      minQty: 1,
      stepSize: 1,
      atrPct: 1.1,
    },
    {
      availableUsdt: 4.55,
      usedMarginUsdt: 0,
      configuredLeverage: 1,
      noLeverageMode: true,
      maxRiskPerTradePct: 1.5,
      maxExposurePct: 80.0,
      openSymbols: [],
    }
  );
  assert.equal(trx1x.eligible, false);
  assert.equal(trx1x.effectiveLeverage, 1);
  assert.ok(trx1x.minMarginPlusFeesUsdt >= 5.0 && trx1x.minMarginPlusFeesUsdt <= 5.05);
  assert.ok(trx1x.minCapitalForExposureUsdt >= 6.25 && trx1x.minCapitalForExposureUsdt <= 6.32);
  assert.match(trx1x.rejectionReason, /Margin\+Fee=/);
  assert.match(trx1x.rejectionReason, /Exp\(80%\)=/);
  assert.ok(trx1x.affordableMinLeverage && trx1x.affordableMinLeverage >= 2);
});

test("BinanceFuturesClient enforces strict 1x leverage rejection and recovers SL/TP -2021 mark slip", async () => {
  const originalFetch = globalThis.fetch;
  const client = new BinanceFuturesClient();

  // 1. Refuse silent 20x fallback when 1x is requested
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    if (url.includes("/fapi/v1/marginType")) return new Response(JSON.stringify({ code: 200 }), { status: 200 });
    if (url.includes("/fapi/v1/leverage")) return new Response(JSON.stringify({ symbol: "XRPUSDT", leverage: 20 }), { status: 200 });
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    await assert.rejects(
      () => client.setFuturesLeverageAndMargin("k", "s", "TESTNET", "XRPUSDT", 1, "ISOLATED"),
      /Requested 1x .* returned 20x/i
    );

    // 2. SL -2021 recovery places sanitized bracket & verifies in openOrders
    let bracketAttempts = 0;
    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/fapi/v1/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
      if (url.includes("/fapi/v1/positionSide/dual")) return new Response(JSON.stringify({ dualSidePosition: false }), { status: 200 });
      if (url.includes("/fapi/v1/marginType")) return new Response(JSON.stringify({ code: 200 }), { status: 200 });
      if (url.includes("/fapi/v1/leverage")) return new Response(JSON.stringify({ symbol: "XRPUSDT", leverage: 1 }), { status: 200 });
      if (url.includes("/fapi/v1/exchangeInfo")) {
        return new Response(
          JSON.stringify({
            symbols: [
              {
                symbol: "XRPUSDT",
                status: "TRADING",
                contractType: "PERPETUAL",
                filters: [
                  { filterType: "LOT_SIZE", stepSize: "0.1", minQty: "0.1", maxQty: "100000" },
                  { filterType: "PRICE_FILTER", tickSize: "0.0001", minPrice: "0.0001" },
                  { filterType: "MIN_NOTIONAL", notional: "5" },
                ],
              },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes("/fapi/v1/premiumIndex")) {
        return new Response(JSON.stringify({ symbol: "XRPUSDT", markPrice: "2.0000" }), { status: 200 });
      }
      if (url.includes("/fapi/v2/account")) {
        return new Response(JSON.stringify({ canTrade: true, totalWalletBalance: "25", availableBalance: "25", assets: [], positions: [] }), { status: 200 });
      }
      if (url.includes("/fapi/v2/positionRisk")) {
        return new Response(JSON.stringify([{ symbol: "XRPUSDT", positionAmt: "3.0", entryPrice: "2.0000", markPrice: "2.0000", leverage: "1", notional: "6.0" }]), { status: 200 });
      }
      if (url.includes("/fapi/v1/order") && init?.method === "POST") {
        const body = String(init.body || "");
        if (body.includes("STOP_MARKET")) {
          bracketAttempts++;
          if (bracketAttempts === 1) {
            return new Response(JSON.stringify({ code: -2021, msg: "Order would immediately trigger." }), { status: 400 });
          }
          return new Response(JSON.stringify({ orderId: 9102, status: "NEW" }), { status: 200 });
        }
        if (body.includes("TAKE_PROFIT_MARKET")) {
          return new Response(JSON.stringify({ orderId: 9103, status: "NEW" }), { status: 200 });
        }
        return new Response(JSON.stringify({ orderId: 9101, status: "FILLED", executedQty: "3.0", avgPrice: "2.0", cumQuote: "6.0" }), { status: 200 });
      }
      if (url.includes("/fapi/v1/order") && (!init?.method || init.method === "GET")) {
        return new Response(JSON.stringify({ orderId: 9101, status: "FILLED", executedQty: "3.0", avgPrice: "2.0", cumQuote: "6.0" }), { status: 200 });
      }
      if (url.includes("/fapi/v1/openOrders")) {
        return new Response(
          JSON.stringify([
            { orderId: 9102, symbol: "XRPUSDT", type: "STOP_MARKET", status: "NEW" },
            { orderId: 9103, symbol: "XRPUSDT", type: "TAKE_PROFIT_MARKET", status: "NEW" },
          ]),
          { status: 200 }
        );
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    const placed = await client.placeFuturesOrder("k", "s", "TESTNET", {
      symbol: "XRPUSDT",
      side: "BUY",
      type: "MARKET",
      quantity: 3.0,
      stopLoss: 1.96, // valid relative to pre-fill mark 2.0, triggers mock -2021 on attempt 1 then recovers cleanly on attempt 2
      takeProfit: 2.08,
      leverage: 1,
      noLeverageMode: true,
    });
    assert.equal(placed.stopLossOrderId, "9102");
    assert.equal(placed.stopLossVerified, true);
    assert.equal(placed.takeProfitVerified, true);
    assert.equal(bracketAttempts, 2);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker /api/v1/ai/analyze-now scans multiple LONG/SHORT markets without pinning TRXUSDT and emits 6 stageLogs", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;
  let geminiUserPrompt = "";

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: ["TRXUSDT", "ADAUSDT", "DOGEUSDT", "SUIUSDT"].map((s) => ({
            symbol: s,
            status: "TRADING",
            contractType: "PERPETUAL",
            filters: [
              { filterType: "LOT_SIZE", stepSize: "1", minQty: "1", maxQty: "100000" },
              { filterType: "PRICE_FILTER", tickSize: "0.0001", minPrice: "0.0001" },
              { filterType: "MIN_NOTIONAL", notional: "5" },
            ],
          })),
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          { symbol: "TRXUSDT", lastPrice: "0.25", priceChangePercent: "0.1", quoteVolume: "120000000", highPrice: "0.251", lowPrice: "0.249" },
          { symbol: "ADAUSDT", lastPrice: "0.75", priceChangePercent: "6.4", quoteVolume: "450000000", highPrice: "0.78", lowPrice: "0.69" },
          { symbol: "DOGEUSDT", lastPrice: "0.20", priceChangePercent: "-5.8", quoteVolume: "620000000", highPrice: "0.215", lowPrice: "0.195" },
          { symbol: "SUIUSDT", lastPrice: "3.10", priceChangePercent: "5.2", quoteVolume: "380000000", highPrice: "3.18", lowPrice: "2.90" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/klines")) {
      const m = url.match(/symbol=([A-Z0-9]+)/);
      const sym = m ? m[1] : "ADAUSDT";
      const startPx = sym === "DOGEUSDT" ? 0.24 : sym === "ADAUSDT" ? 0.65 : sym === "SUIUSDT" ? 2.7 : 0.25;
      const dir = sym === "DOGEUSDT" ? -0.0008 : sym === "TRXUSDT" ? 0.00001 : 0.002;
      const bars = Array.from({ length: 80 }, (_, idx) => {
        const c = Math.max(0.01, startPx + idx * dir);
        return [1700000000000 + idx * 3600000, String(c - dir * 0.5), String(c + 0.005), String(Math.max(0.005, c - 0.005)), String(c), String(2000 + idx * 50), 1700003599000 + idx * 3600000];
      });
      return new Response(JSON.stringify(bars), { status: 200 });
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    if (url.includes(":generateContent")) {
      geminiUserPrompt = String(init?.body || "");
      return new Response(
        JSON.stringify({
          candidates: [
            {
              content: {
                parts: [
                  {
                    text: JSON.stringify({
                      candidates: [
                        {
                          action: "LONG",
                          symbol: "ADAUSDT",
                          confidence: 0.85,
                          entryPrice: 0.75,
                          stopLoss: 0.73,
                          takeProfit: 0.79,
                          positionFraction: 0.5,
                          setupType: "TREND_CONTINUATION",
                          recommendedLeverage: 1,
                          technicalSummary: "Strong ADA trend",
                          reasoning: "1h + 4h bullish stack",
                          rejectedPairs: [],
                        },
                        {
                          action: "SHORT",
                          symbol: "DOGEUSDT",
                          confidence: 0.83,
                          entryPrice: 0.20,
                          stopLoss: 0.206,
                          takeProfit: 0.188,
                          positionFraction: 0.5,
                          setupType: "BREAKOUT",
                          recommendedLeverage: 1,
                          technicalSummary: "DOGE bearish momentum",
                          reasoning: "Lower highs + VWAP breakdown",
                          rejectedPairs: [],
                        },
                      ],
                    }),
                  },
                ],
              },
            },
          ],
        }),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const res = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers: { Authorization: "Bearer test-worker-secret-token", "Content-Type": "application/json" },
        body: JSON.stringify({
          symbols: ["TRXUSDT"],
          scanAllMarkets: true,
          allocatedCapitalUsdt: 20.0,
          noLeverageMode: true,
          futuresLeverage: 10,
          maxRiskPerTradePct: 3.0,
          tradingMode: "TESTNET",
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(res.status, 200);
    const json = (await res.json()) as {
      approved: boolean;
      effectiveLeverage: number;
      scannedMarketsCount: number;
      decision: { symbol: string; action: string };
      stageLogs: Array<{ stage: string; status: string }>;
      rankedSelection: { validLongCount: number; validShortCount: number };
    };
    assert.equal(json.approved, true);
    assert.equal(json.effectiveLeverage, 1);
    assert.equal(json.scannedMarketsCount, 4);
    assert.notEqual(json.decision.symbol, "TRXUSDT");
    assert.equal(json.decision.symbol, "ADAUSDT");
    assert.equal(json.stageLogs.length, 6);
    assert.ok(geminiUserPrompt.includes("DOGEUSDT"));
    assert.ok(geminiUserPrompt.includes("ADAUSDT"));
    assert.ok(json.rankedSelection.validLongCount >= 1);
    assert.ok(json.rankedSelection.validShortCount >= 1);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Watchlist-only TRXUSDT enforces single source of truth, blocks empty watchlist, skips $4.55@1x cleanly, and tracks open->close in Cron", async () => {
  const { runScheduledUserCycle } = await import("../worker");
  const { FreePlanStorageVault } = await import("../storageVault");
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234", NEMOTRADE_KV: undefined });
  const originalFetch = globalThis.fetch;
  const vault = new FreePlanStorageVault(env);
  const uid = "worker_owner";
  const headers = { Authorization: "Bearer test-worker-secret-token", "Content-Type": "application/json" };

  let seenGeminiPrompt = "";
  let leverageSetTo: number[] = [];
  let binancePositionOpen = false;
  let userTradesReturnClosing = false;

  // Set default empty watchlist first and assert analyze-now returns clear WATCHLIST_EMPTY error without BTCUSDT fallback
  try {
    const emptyEligRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/markets/eligibility", {
        method: "POST",
        headers,
        body: JSON.stringify({ availableUsdt: 4.55, noLeverageMode: true, tradingMode: "TESTNET" }),
      }),
      env,
      dummyCtx
    );
    assert.equal(emptyEligRes.status, 200);
    const emptyEligJson = (await emptyEligRes.json()) as { totalChecked: number; summaryReason: string };
    assert.equal(emptyEligJson.totalChecked, 0);
    assert.ok(emptyEligJson.summaryReason.includes("NO_WATCHLIST_MARKETS"));

    const emptyAnalyzeRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({ tradingMode: "TESTNET", availableUsdt: 4.55, noLeverageMode: true }),
      }),
      env,
      dummyCtx
    );
    assert.equal(emptyAnalyzeRes.status, 400);
    const emptyAnalyzeJson = (await emptyAnalyzeRes.json()) as { error: string; component: string };
    assert.equal(emptyAnalyzeJson.component, "WATCHLIST_EMPTY");
    assert.ok(!emptyAnalyzeJson.error.includes("BTCUSDT"));

    // Save ONLY TRXUSDT in Watchlist (single source of truth) with scanAllMarkets = false
    const cfgRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/engine/config", {
        method: "POST",
        headers,
        body: JSON.stringify({
          tradingMode: "TESTNET",
          allocatedCapitalUsdt: 0,
          futuresLeverage: 1,
          noLeverageMode: true,
          maxRiskPerTradePct: 5.0,
          maxExposurePct: 90.0,
          scanAllMarkets: false,
          watchlistPairs: ["TRXUSDT"],
          keepTrackingEnabled: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(cfgRes.status, 200);

    // Put stale Paper allocatedUsedUsdt in runtime to prove TESTNET/LIVE does not double-count Paper margin!
    const rt = await vault.getEngineRuntime(uid);
    rt.allocatedUsedUsdt = 50;
    rt.status = "RUNNING";
    rt.activeMode = "TESTNET";
    await vault.saveEngineRuntime(rt);
    await vault.saveEncryptedCredentials(
      uid,
      "test-api-key",
      "test-api-secret",
      "TESTNET",
      1,
      true,
      6.5,
      6.5
    );

    let availBalanceMock = "4.55";
    let priceCursor = 0.235;
    const trxCandles = Array.from({ length: 80 }, (_, i) => {
      const open = priceCursor;
      const step = i % 4 === 2 ? -0.00012 : 0.00024;
      const close = open + step;
      priceCursor = close;
      const high = Math.max(open, close) + 0.00025;
      const low = Math.min(open, close) - 0.0002;
      const openT = 1700000000000 + i * 3600000;
      return [openT, open.toFixed(5), high.toFixed(5), low.toFixed(5), close.toFixed(5), String(25000 + (i % 5) * 300), openT + 3599000];
    });
    const nowTs = Date.now();

    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      const bodyStr = init?.body ? String(init.body) : "";
      if (url.includes("/fapi/v1/time")) {
        return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
      }
      if (url.includes("/fapi/v2/account")) {
        return new Response(
          JSON.stringify({
            canTrade: true,
            totalWalletBalance: availBalanceMock,
            availableBalance: availBalanceMock,
            assets: [{ asset: "USDT", walletBalance: availBalanceMock, availableBalance: availBalanceMock }],
            positions: binancePositionOpen
              ? [{
                  symbol: "TRXUSDT",
                  positionSide: "LONG",
                  positionAmt: "25",
                  entryPrice: "0.25",
                  markPrice: "0.26",
                  unRealizedProfit: "0.25",
                  leverage: "1",
                  isolatedMargin: "6.25",
                  liquidationPrice: "0.01",
                }]
              : [],
          }),
          { status: 200 }
        );
      }
      if (url.includes("/fapi/v1/positionSide/dual")) {
        return new Response(JSON.stringify({ dualSidePosition: false }), { status: 200 });
      }
      if (url.includes("/fapi/v1/exchangeInfo")) {
        return new Response(
          JSON.stringify({
            symbols: [
              { symbol: "BTCUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "0.001", minQty: "0.001" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
              { symbol: "TRXUSDT", status: "TRADING", filters: [{ filterType: "LOT_SIZE", stepSize: "1", minQty: "1" }, { filterType: "PRICE_FILTER", tickSize: "0.0001" }, { filterType: "MIN_NOTIONAL", notional: "5" }] },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes("/fapi/v1/ticker/24hr")) {
        // Deliberately return BTCUSDT alongside TRXUSDT to verify strict Watchlist filtering!
        return new Response(
          JSON.stringify([
            { symbol: "BTCUSDT", lastPrice: "95000", priceChangePercent: "5.5", quoteVolume: "9000000000", highPrice: "96000", lowPrice: "91000" },
            { symbol: "TRXUSDT", lastPrice: "0.25", priceChangePercent: "2.8", quoteVolume: "650000000", highPrice: "0.258", lowPrice: "0.242" },
          ]),
          { status: 200 }
        );
      }
      if (url.includes("/fapi/v1/premiumIndex")) {
        return new Response(JSON.stringify([{ symbol: "TRXUSDT", markPrice: "0.25", lastFundingRate: "0.0001" }]), { status: 200 });
      }
      if (url.includes("/fapi/v1/klines")) {
        assert.ok(url.includes("TRXUSDT"), `Unexpected klines fetch outside TRXUSDT Watchlist: ${url}`);
        return new Response(JSON.stringify(trxCandles), { status: 200 });
      }
      if (url.includes(":generateContent")) {
        seenGeminiPrompt = bodyStr;
        // Deliberately include BTCUSDT in Gemini response to verify worker strips non-watchlist pairs!
        const aiPayload = JSON.stringify({
          candidates: [
            {
              action: "LONG",
              symbol: "BTCUSDT",
              confidence: 0.95,
              entryPrice: 95000,
              stopLoss: 94000,
              takeProfit: 98000,
              positionFraction: 0.5,
              setupType: "BREAKOUT",
              recommendedLeverage: 1,
              technicalSummary: "Contaminated BTCUSDT decision",
              reasoning: "Should be stripped",
            },
            {
              action: "LONG",
              symbol: "TRXUSDT",
              confidence: 0.88,
              entryPrice: 0.25,
              stopLoss: 0.245,
              takeProfit: 0.265,
              positionFraction: 0.8,
              setupType: "EMA_PULLBACK",
              recommendedLeverage: 5,
              technicalSummary: "Bullish TRXUSDT 1h + 4h",
              reasoning: "Aligned momentum",
            },
          ],
        });
        return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: aiPayload }] } }] }), { status: 200 });
      }
      if (url.includes("/fapi/v1/leverage")) {
        const m = bodyStr.match(/leverage=(\d+)/);
        if (m) leverageSetTo.push(Number(m[1]));
        return new Response(JSON.stringify({ leverage: Number(m?.[1] || 1), symbol: "TRXUSDT" }), { status: 200 });
      }
      if (url.includes("/fapi/v1/marginType")) {
        return new Response(JSON.stringify({ code: 200, msg: "success" }), { status: 200 });
      }
      if (url.includes("/fapi/v1/order") && init?.method === "POST") {
        assert.ok(bodyStr.includes("symbol=TRXUSDT"));
        if (bodyStr.includes("type=MARKET")) {
          binancePositionOpen = true;
          return new Response(JSON.stringify({ orderId: 9101, executedQty: "25", avgPrice: "0.25", cummulativeQuoteQty: "6.25" }), { status: 200 });
        }
        return new Response(JSON.stringify({ orderId: bodyStr.includes("STOP") ? 9102 : 9103, status: "NEW" }), { status: 200 });
      }
      if (url.includes("/fapi/v1/openOrders")) {
        return new Response(JSON.stringify([{ orderId: 9102, type: "STOP_MARKET" }, { orderId: 9103, type: "TAKE_PROFIT_MARKET" }]), { status: 200 });
      }
      if (url.includes("/fapi/v1/userTrades")) {
        return new Response(
          JSON.stringify(
            userTradesReturnClosing
              ? [{ id: 1, orderId: 9101, symbol: "TRXUSDT", side: "BUY", price: "0.25", qty: "25", commission: "0.0025", realizedPnl: "0", time: nowTs },
                 { id: 2, orderId: 9103, symbol: "TRXUSDT", side: "SELL", price: "0.265", qty: "25", commission: "0.0026", realizedPnl: "0.375", time: nowTs + 60000 }]
              : []
          ),
          { status: 200 }
        );
      }
      return new Response("[]", { status: 200 });
    }) as typeof fetch;

    // Step 1: With $4.55 @ 1x, TRXUSDT ($5.00 minNotional) cleanly skips & explains without BTCUSDT
    const res455 = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({ tradingMode: "TESTNET", noLeverageMode: true, maxRiskPerTradePct: 5.0 }),
      }),
      env,
      dummyCtx
    );
    assert.equal(res455.status, 200);
    const json455 = (await res455.json()) as {
      approved: boolean;
      reason: string;
      decision: { symbol: string; action: string };
      rankedSelection: { candidates: Array<{ symbol: string }> };
    };
    assert.equal(json455.approved, false);
    assert.equal(json455.decision.action, "NO_TRADE");
    assert.equal(json455.decision.symbol, "TRXUSDT");
    assert.ok(json455.reason.includes("INSUFFICIENT BALANCE"));
    assert.ok(json455.rankedSelection.candidates.every((c) => c.symbol === "TRXUSDT"));

    // Step 2: With $7.00 @ 1x on TESTNET (above $6.56 min capital req at 80% max exposure), analyze-now approves ONLY TRXUSDT 1x LONG
    availBalanceMock = "7.00";
    const res650 = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({ tradingMode: "TESTNET", noLeverageMode: true, maxRiskPerTradePct: 5.0 }),
      }),
      env,
      dummyCtx
    );
    assert.equal(res650.status, 200);
    const json650 = (await res650.json()) as {
      approved: boolean;
      effectiveLeverage: number;
      decision: { symbol: string; action: string };
      rankedSelection: { candidates: Array<{ symbol: string }> };
    };
    assert.equal(
      json650.approved,
      true,
      `Expected approved=true for $6.50@1x TRXUSDT: reason=${(json650 as { reason?: string }).reason} decision=${JSON.stringify(json650.decision)}`
    );
    assert.equal(json650.effectiveLeverage, 1);
    assert.equal(json650.decision.symbol, "TRXUSDT");
    assert.equal(json650.decision.action, "LONG");
    assert.ok(!seenGeminiPrompt.includes("BTCUSDT"), "BTCUSDT must never enter Gemini prompt in Watchlist mode");
    assert.ok(json650.rankedSelection.candidates.every((c) => c.symbol === "TRXUSDT"));

    // Step 3: Cron Cycle 1 -> opens TRXUSDT 1x LONG + verifies SL/TP + Keep Tracking stores TRXUSDT_LONG
    await runScheduledUserCycle(uid, env, vault);
    assert.ok(leverageSetTo.every((l) => l === 1), `1x No Leverage violated: ${leverageSetTo.join(",")}`);
    const trackedAfterOpen = await vault.getTrackedPositions(uid);
    assert.equal(trackedAfterOpen.length, 1);
    assert.equal(trackedAfterOpen[0].symbol, "TRXUSDT");
    assert.equal(trackedAfterOpen[0].leverage, 1);
    const openNotifs = await vault.getNotifications(uid);
    assert.ok(openNotifs.some((n) => n.category === "ORDER" && n.symbol === "TRXUSDT"));

    // Step 4: Cron Cycle 2 -> position closed on exchange -> Keep Tracking emits TRADE_CLOSE with PnL, fees, duration, exit reason
    binancePositionOpen = false;
    userTradesReturnClosing = true;
    await runScheduledUserCycle(uid, env, vault);
    const closeNotifs = await vault.getNotifications(uid);
    const closeEvt = closeNotifs.find((n) => n.category === "TRADE_CLOSE" && n.symbol === "TRXUSDT");
    assert.ok(closeEvt, "Expected TRADE_CLOSE notification for TRXUSDT");
    assert.ok(closeEvt!.body.includes("Fees"), "Expected Fees in TRADE_CLOSE notification");
    assert.ok(closeEvt!.body.includes("Duration"), "Expected Duration in TRADE_CLOSE notification");
    assert.ok(closeEvt!.tradeClose!.netPnlUsdt > 0, "Expected positive net PnL on winning TP exit");
    assert.ok(closeEvt!.tradeClose!.closingReason.includes("Take-Profit"));

    // Verify GET /api/v1/performance returns persisted real closed trade metrics
    const perfRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/performance", { headers }),
      env,
      dummyCtx
    );
    assert.equal(perfRes.status, 200);
    const perfJson = (await perfRes.json()) as {
      trades: Array<{ symbol: string; netPnlUsdt: number }>;
      summary: { totalTrades: number; wins: number; winRatePct: number; netPnlUsdt: number; totalFeesUsdt: number };
    };
    assert.equal(perfJson.summary.totalTrades, 1);
    assert.equal(perfJson.summary.wins, 1);
    assert.equal(perfJson.summary.winRatePct, 100);
    assert.ok(perfJson.summary.netPnlUsdt > 0);
    assert.equal(perfJson.trades[0].symbol, "TRXUSDT");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("ScannerCategory filtering, non-lookahead S/R breakout detection, 4-layer quality ranking, and SelfDiagnosisReport", async () => {
  const tickers = [
    { symbol: "ALPHAUSDT", lastPrice: 1.5, priceChangePercent: 12.4, quoteVolume: 180_000_000 },
    { symbol: "BETAUSDT", lastPrice: 2.0, priceChangePercent: -9.8, quoteVolume: 220_000_000 },
    { symbol: "GAMMAUSDT", lastPrice: 10.0, priceChangePercent: 3.1, quoteVolume: 900_000_000 },
    { symbol: "TRXUSDT", lastPrice: 0.25, priceChangePercent: -1.4, quoteVolume: 400_000_000 },
  ];

  assert.equal(normalizeScannerCategory("TRENDING", false), "HOT");
  assert.equal(normalizeScannerCategory(undefined, true), "ALL");
  assert.equal(normalizeScannerCategory(undefined, false), "FAV");

  const gainers = filterTickersByScannerCategory(tickers, "GAINERS", ["TRXUSDT"]);
  assert.deepEqual(gainers.map((t) => t.symbol), ["ALPHAUSDT", "GAMMAUSDT"]);

  const losers = filterTickersByScannerCategory(tickers, "LOSERS", ["TRXUSDT"]);
  assert.deepEqual(losers.map((t) => t.symbol), ["BETAUSDT", "TRXUSDT"]);

  const favOnly = filterTickersByScannerCategory(tickers, "FAV", ["TRXUSDT"]);
  assert.deepEqual(favOnly.map((t) => t.symbol), ["TRXUSDT"]);

  const hotRanked = filterTickersByScannerCategory(tickers, "HOT", ["TRXUSDT"]);
  assert.equal(hotRanked[0].symbol, "ALPHAUSDT");

  // Build 40 trending candles capped under 102.0 resistance on bars 0..38, then bar 39 breaks out cleanly to 104.8
  const breakoutCandles: OHLCVCandle[] = [];
  for (let i = 0; i < 40; i++) {
    const t = 1700000000000 + i * 3600000;
    if (i < 39) {
      const base = 92.0 + i * 0.24;
      const close = Math.min(101.6, base + (i % 3 === 0 ? -0.15 : 0.22));
      breakoutCandles.push({
        openTime: t,
        open: base - 0.12,
        high: i === 38 ? 102.0 : Math.min(102.0, close + 0.35),
        low: Math.max(91.5, close - 0.5),
        close,
        volume: 10_000 + i * 100,
        closeTime: t + 3599000,
      });
    } else {
      breakoutCandles.push({
        openTime: t,
        open: 101.5,
        high: 105.0,
        low: 101.3,
        close: 104.8,
        volume: 32_000,
        closeTime: t + 3599000,
      });
    }
  }
  const snap = buildTechnicalSnapshot("ALPHAUSDT", breakoutCandles, 5.2, 500_000_000, "BULLISH", 0.01);
  assert.equal(snap.priorResistance, 102.0);
  assert.ok(snap.priorSupport < 102.0);
  assert.equal(snap.breakoutSignal, "BULL_BREAKOUT");
  assert.ok(snap.breakoutStrength >= 60);

  const filtersMap = new Map([["ALPHAUSDT", { minNotional: 5, minQty: 1, stepSize: 1 }]]);
  const eligCfgSmall = {
    availableUsdt: 25,
    usedMarginUsdt: 0,
    configuredLeverage: 5,
    noLeverageMode: false,
    maxRiskPerTradePct: 5,
    maxExposurePct: 80,
    openSymbols: [],
  };
  const eligSmall = evaluateMarketEligibilityBatch(
    [{ symbol: "ALPHAUSDT", lastPrice: snap.lastPrice, minNotional: 5, minQty: 1, stepSize: 1, atrPct: snap.atrPct, quantScore: snap.quantScore }],
    eligCfgSmall
  );
  const kMap = new Map([["ALPHAUSDT", breakoutCandles]]);
  const rankedSmall = evaluateRankedCandidatesPipeline({
    totalMarketsAnalyzed: 1,
    allSnapshots: [snap],
    aiDecisions: [],
    filtersMap,
    eligibilityReport: eligSmall,
    eligibilityCfg: eligCfgSmall,
    strategyRules: [],
    klines1hMap: kMap,
    riskEngine: new DeterministicRiskEngine(),
    riskConfigBase: {
      allocatedCapitalUsdt: 25,
      tradingMode: "PAPER",
      liveModeUnlocked: false,
      marketCategory: "FUTURES",
      futuresLeverage: 5,
      noLeverageMode: false,
      maxRiskPerTradePct: 5,
      maxDailyLossPct: 5,
      maxOpenPositions: 4,
      maxExposurePct: 80,
      minRiskRewardRatio: 1.5,
    },
    runtimeSnapshot: {
      status: "RUNNING",
      allocatedUsedUsdt: 0,
      dailyPnlUsdt: 0,
      openPositionsCount: 0,
      openSymbols: [],
      recentOrderTimestampsMs: {},
    },
    minConfidence: 0.65,
    minRiskRewardRatio: 1.5,
    futuresLeverage: 5,
    scannerCategory: "GAINERS",
  });
  assert.equal(rankedSmall.report.diagnosis?.code, "MIN_NOTIONAL_AND_BALANCE");

  const eligCfg = {
    ...eligCfgSmall,
    availableUsdt: 150,
  };
  const elig = evaluateMarketEligibilityBatch(
    [{ symbol: "ALPHAUSDT", lastPrice: snap.lastPrice, minNotional: 5, minQty: 1, stepSize: 1, atrPct: snap.atrPct, quantScore: snap.quantScore }],
    eligCfg
  );
  const ranked = evaluateRankedCandidatesPipeline({
    totalMarketsAnalyzed: 1,
    allSnapshots: [snap],
    aiDecisions: [],
    filtersMap,
    eligibilityReport: elig,
    eligibilityCfg: eligCfg,
    strategyRules: [],
    klines1hMap: kMap,
    riskEngine: new DeterministicRiskEngine(),
    riskConfigBase: {
      allocatedCapitalUsdt: 150,
      tradingMode: "PAPER",
      liveModeUnlocked: false,
      marketCategory: "FUTURES",
      futuresLeverage: 5,
      noLeverageMode: false,
      maxRiskPerTradePct: 5,
      maxDailyLossPct: 5,
      maxOpenPositions: 4,
      maxExposurePct: 80,
      minRiskRewardRatio: 1.5,
    },
    runtimeSnapshot: {
      status: "RUNNING",
      allocatedUsedUsdt: 0,
      dailyPnlUsdt: 0,
      openPositionsCount: 0,
      openSymbols: [],
      recentOrderTimestampsMs: {},
    },
    minConfidence: 0.65,
    minRiskRewardRatio: 1.5,
    futuresLeverage: 5,
    scannerCategory: "GAINERS",
  });
  const top = ranked.report.candidates[0];
  assert.ok(top.qualityScore >= 70 && top.qualityScore <= 100);
  assert.equal(top.breakoutSignal, "BULL_BREAKOUT");
  assert.ok(top.trendScore >= 18);
  assert.ok(top.breakoutSrScore >= 18);
  assert.equal(ranked.report.diagnosis?.code, "OPPORTUNITY_VALID");

  // Empty performance endpoint should return 0 trades & 0 win rate with zero mock values
  const env = makeEnv();
  const emptyPerf = await worker.fetch(
    new Request("https://worker.example.dev/api/v1/performance", {
      headers: { Authorization: "Bearer test-worker-secret-token" },
    }),
    env,
    dummyCtx
  );
  assert.equal(emptyPerf.status, 200);
  const emptyJson = (await emptyPerf.json()) as { trades: unknown[]; summary: { totalTrades: number; winRatePct: number; profitFactor: number } };
  assert.equal(emptyJson.trades.length, 0);
  assert.equal(emptyJson.summary.totalTrades, 0);
  assert.equal(emptyJson.summary.winRatePct, 0);
  assert.equal(emptyJson.summary.profitFactor, 0);
});

test("MultiProviderAiGateway normalizes modes, strips reasoning/markdown, parses quotas, and calls Groq/OpenRouter/SambaNova/Gemini", async () => {
  assert.equal(normalizeAiGatewayMode("groq"), "GROQ");
  assert.equal(normalizeAiGatewayMode("openrouter"), "OPENROUTER");
  assert.equal(normalizeAiGatewayMode("samba-nova"), "SAMBANOVA");
  assert.equal(normalizeAiGatewayMode("google"), "GEMINI");
  assert.equal(normalizeAiGatewayMode("anything_else"), "AUTO");
  assert.equal(normalizeAiProviderId("AUTO"), null);
  assert.equal(normalizeAiProviderId("SAMBA_NOVA"), "SAMBANOVA");

  assert.equal(parseDurationHintMs("15"), 15_000);
  assert.equal(parseDurationHintMs("1m30s"), 90_000);
  assert.equal(parseDurationHintMs("500ms"), 500);
  assert.equal(
    stripReasoningAndMarkdown('<think>chain of thought</think>\n```json\n{"status":"READY"}\n```'),
    '{"status":"READY"}'
  );

  const env = makeEnv({
    GROQ_API_KEY: "gsk_test_groq_key",
    GROQ_BASE_URL: "https://api.groq.com/openai/v1",
    GROQ_MODEL: "openai/gpt-oss-120b",
    OPENROUTER_API_KEY: "sk-or-test-key",
    OPENROUTER_BASE_URL: "https://openrouter.ai/api/v1",
    OPENROUTER_MODEL: "openrouter/free",
    OPENROUTER_APP_NAME: "NEMOTRADE AI",
    SAMBANOVA_API_KEY: "sn-test-key",
    SAMBANOVA_BASE_URL: "https://api.sambanova.ai/v1",
    SAMBANOVA_MODEL: "gpt-oss-120b",
    GEMINI_API_KEY: "gem-test-key",
  });
  const gateway = new MultiProviderAiGateway(env);
  const originalFetch = globalThis.fetch;
  const capturedCalls: Array<{ url: string; headers: Record<string, string>; body: Record<string, unknown> }> = [];

  try {
    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      const headersObj = new Headers(init?.headers || {});
      const headersRec: Record<string, string> = {};
      headersObj.forEach((v, k) => {
        headersRec[k.toLowerCase()] = v;
      });
      const bodyObj = init?.body ? (JSON.parse(String(init.body)) as Record<string, unknown>) : {};
      capturedCalls.push({ url, headers: headersRec, body: bodyObj });

      if (url.startsWith("https://api.groq.com/openai/v1/chat/completions")) {
        return new Response(
          JSON.stringify({
            model: "openai/gpt-oss-120b",
            choices: [{ message: { content: '<think>checking</think>{"status":"READY"}' } }],
            usage: { prompt_tokens: 18, completion_tokens: 9, total_tokens: 27 },
          }),
          {
            status: 200,
            headers: { "x-ratelimit-remaining-requests": "29", "x-ratelimit-remaining-tokens": "5800" },
          }
        );
      }
      if (url.startsWith("https://openrouter.ai/api/v1/chat/completions")) {
        return new Response(
          JSON.stringify({
            model: "meta-llama/llama-3.3-70b-instruct:free",
            choices: [{ message: { content: '{"status":"READY"}' } }],
            usage: { prompt_tokens: 20, completion_tokens: 8, total_tokens: 28 },
          }),
          { status: 200 }
        );
      }
      if (url.startsWith("https://api.sambanova.ai/v1/chat/completions")) {
        return new Response(
          JSON.stringify({
            model: "gpt-oss-120b",
            choices: [{ message: { content: '```json\n{"status":"READY"}\n```' } }],
            usage: { prompt_tokens: 22, completion_tokens: 10, total_tokens: 32 },
          }),
          { status: 200 }
        );
      }
      if (url.includes(":generateContent")) {
        return new Response(
          JSON.stringify({
            candidates: [{ content: { parts: [{ text: '{"status":"READY"}' }] } }],
          }),
          { status: 200 }
        );
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    const batch = await gateway.testAllProvidersIndependently();
    assert.equal(batch.configuredCount, 4);
    assert.equal(batch.passedCount, 4);
    assert.equal(batch.anyOk, true);

    const groqRes = batch.results.find((r) => r.provider === "GROQ")!;
    const openRouterRes = batch.results.find((r) => r.provider === "OPENROUTER")!;
    const sambaRes = batch.results.find((r) => r.provider === "SAMBANOVA")!;
    const geminiRes = batch.results.find((r) => r.provider === "GEMINI")!;

    assert.equal(groqRes.ok, true);
    assert.equal(groqRes.modelRequested, "openai/gpt-oss-120b");
    assert.equal(groqRes.tokenUsage.totalTokens, 27);
    assert.equal(groqRes.remainingRequests, 29);

    assert.equal(openRouterRes.ok, true);
    assert.equal(openRouterRes.modelRequested, "openrouter/free");
    assert.equal(openRouterRes.resolvedModel, "meta-llama/llama-3.3-70b-instruct:free");

    assert.equal(sambaRes.ok, true);
    assert.equal(sambaRes.modelRequested, "gpt-oss-120b");
    assert.equal(sambaRes.tokenUsage.totalTokens, 32);

    assert.equal(geminiRes.ok, true);

    const groqCall = capturedCalls.find((c) => c.url.includes("api.groq.com"))!;
    assert.equal(groqCall.headers["authorization"], "Bearer gsk_test_groq_key");
    assert.deepEqual(groqCall.body.response_format, { type: "json_object" });

    const orCall = capturedCalls.find((c) => c.url.includes("openrouter.ai"))!;
    assert.equal(orCall.headers["authorization"], "Bearer sk-or-test-key");
    assert.equal(orCall.headers["x-title"], "NEMOTRADE AI");
    assert.ok(Boolean(orCall.headers["http-referer"]));

    const snCall = capturedCalls.find((c) => c.url.includes("api.sambanova.ai"))!;
    assert.equal(snCall.headers["authorization"], "Bearer sn-test-key");
    assert.equal(snCall.body.model, "gpt-oss-120b");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Multi-Provider AI Gateway failover, rate-limit cooldown, manual pinning (no silent switch), and telemetry endpoints", async () => {
  const env = makeEnv({
    GROQ_API_KEY: "gsk_test",
    OPENROUTER_API_KEY: "sk-or_test",
    SAMBANOVA_API_KEY: "sn_test",
    GEMINI_API_KEY: "gem_test",
  });
  const headers = {
    Authorization: "Bearer test-worker-secret-token",
    "Content-Type": "application/json",
    "CF-Connecting-IP": "203.0.113.31",
  };
  const originalFetch = globalThis.fetch;
  let groqCalls = 0;
  let openRouterCalls = 0;
  let sambaCalls = 0;
  let geminiCalls = 0;

  try {
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("api.groq.com")) {
        groqCalls++;
        return new Response(
          JSON.stringify({ error: { message: "Rate limit reached for model", code: "rate_limit_exceeded" } }),
          {
            status: 429,
            headers: { "retry-after": "20", "x-ratelimit-remaining-requests": "0" },
          }
        );
      }
      if (url.includes("openrouter.ai")) {
        openRouterCalls++;
        return new Response(JSON.stringify({ error: { message: "Upstream overloaded" } }), { status: 503 });
      }
      if (url.includes("api.sambanova.ai")) {
        sambaCalls++;
        return new Response(
          JSON.stringify({
            model: "gpt-oss-120b",
            choices: [{ message: { content: "SambaNova institutional quant reply: LONG bias above VWAP." } }],
            usage: { prompt_tokens: 40, completion_tokens: 15, total_tokens: 55 },
          }),
          { status: 200 }
        );
      }
      if (url.includes(":generateContent")) {
        geminiCalls++;
        return new Response(
          JSON.stringify({ candidates: [{ content: { parts: [{ text: '{"status":"ready"}' }] } }] }),
          { status: 200 }
        );
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    // 1. AUTO failover: Groq 429 -> OpenRouter 503 -> SambaNova 200
    const chatRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/chat", {
        method: "POST",
        headers,
        body: JSON.stringify({
          question: "Summarize BTCUSDT perp bias",
          contextSummary: "BTCUSDT 95000",
          preferredProvider: "AUTO",
          allowProviderFailover: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(chatRes.status, 200);
    const chatJson = (await chatRes.json()) as {
      providerUsed: string;
      resolvedModel: string;
      failoverOccurred: boolean;
      tokenUsage: { totalTokens: number };
      attempts: Array<{ provider: string; ok: boolean; httpStatus: number; rateLimited: boolean }>;
    };
    assert.equal(chatJson.providerUsed, "SAMBANOVA");
    assert.equal(chatJson.resolvedModel, "gpt-oss-120b");
    assert.equal(chatJson.failoverOccurred, true);
    assert.equal(chatJson.tokenUsage.totalTokens, 55);
    assert.equal(chatJson.attempts.length, 3);
    assert.equal(chatJson.attempts[0].provider, "GROQ");
    assert.equal(chatJson.attempts[0].rateLimited, true);
    assert.equal(chatJson.attempts[1].provider, "OPENROUTER");
    assert.equal(chatJson.attempts[2].provider, "SAMBANOVA");
    assert.equal(chatJson.attempts[2].ok, true);
    assert.equal(groqCalls, 1);

    // 2. Immediate subsequent AUTO call respects Groq's KV cooldownUntilMs without hitting Groq again
    const chatRes2 = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/chat", {
        method: "POST",
        headers,
        body: JSON.stringify({
          question: "Check cooling state",
          preferredProvider: "AUTO",
          allowProviderFailover: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(chatRes2.status, 200);
    const chatJson2 = (await chatRes2.json()) as {
      providerUsed: string;
      attempts: Array<{ provider: string; httpStatus: number; error: string }>;
    };
    assert.equal(chatJson2.providerUsed, "SAMBANOVA");
    assert.equal(groqCalls, 1, "Cooling Groq must be skipped via stored cooldownUntilMs");
    assert.ok(chatJson2.attempts[0].error.includes("cooldown"));

    // 3. Manual pin with allowProviderFailover=false MUST NOT silently switch away from Groq
    const pinnedRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/chat", {
        method: "POST",
        headers,
        body: JSON.stringify({
          question: "Test strict pinning",
          preferredProvider: "GROQ",
          modelId: "openai/gpt-oss-120b",
          allowProviderFailover: false,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(pinnedRes.status, 429);
    const pinnedJson = (await pinnedRes.json()) as {
      error: string;
      attempts: Array<{ provider: string }>;
    };
    assert.equal(pinnedJson.attempts.length, 1);
    assert.equal(pinnedJson.attempts[0].provider, "GROQ");
    assert.equal(groqCalls, 2);
    assert.equal(sambaCalls, 2, "SambaNova must NOT run when failover is disabled");

    // 4. Chart vision with pinned text-only provider & allowProviderFailover=false must fail cleanly without silent Gemini switch
    const visionPinnedRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/vision", {
        method: "POST",
        headers,
        body: JSON.stringify({
          imageBase64: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
          mimeType: "image/png",
          preferredProvider: "SAMBANOVA",
          allowProviderFailover: false,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(visionPinnedRes.status, 400);
    const visionErr = (await visionPinnedRes.json()) as { component: string; error: string };
    assert.equal(visionErr.component, "VISION_UNSUPPORTED_BY_PROVIDER");
    assert.equal(geminiCalls, 0);

    // 5. Telemetry endpoint aggregates calls, tokens, rate limits, and recentAttempts
    const telRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/telemetry", { headers }),
      env,
      dummyCtx
    );
    assert.equal(telRes.status, 200);
    const telJson = (await telRes.json()) as {
      providers: Record<string, { requestsTotal: number; successTotal: number; failureTotal: number; totalTokens: number; cooldownUntilMs: number }>;
      recentAttempts: Array<{ provider: string }>;
    };
    assert.ok(telJson.providers.GROQ.failureTotal >= 2);
    assert.ok(telJson.providers.GROQ.cooldownUntilMs > Date.now());
    assert.equal(telJson.providers.SAMBANOVA.successTotal, 2);
    assert.equal(telJson.providers.SAMBANOVA.totalTokens, 110);
    assert.ok(telJson.recentAttempts.length >= 4);

    // 6. POST /api/v1/ai/providers/test tests all 4 providers independently
    const testAllRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/providers/test", {
        method: "POST",
        headers,
        body: JSON.stringify({}),
      }),
      env,
      dummyCtx
    );
    assert.equal(testAllRes.status, 200);
    const testAllJson = (await testAllRes.json()) as {
      passedCount: number;
      configuredCount: number;
      results: Array<{ provider: string; status: string; ok: boolean }>;
    };
    assert.equal(testAllJson.configuredCount, 4);
    assert.equal(testAllJson.passedCount, 2); // SambaNova & Gemini pass; Groq 429 & OpenRouter 503 fail
    assert.equal(testAllJson.results.find((r) => r.provider === "GROQ")?.status, "FAIL");
    assert.equal(testAllJson.results.find((r) => r.provider === "OPENROUTER")?.status, "FAIL");
    assert.equal(testAllJson.results.find((r) => r.provider === "SAMBANOVA")?.status, "PASS");
    assert.equal(testAllJson.results.find((r) => r.provider === "GEMINI")?.status, "PASS");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Unverified or malformed AI fallback response is blocked from executing a trade in /api/v1/ai/analyze-now", async () => {
  const env = makeEnv({
    GROQ_API_KEY: "gsk_test",
    SAMBANOVA_API_KEY: "sn_test",
  });
  const headers = {
    Authorization: "Bearer test-worker-secret-token",
    "Content-Type": "application/json",
    "CF-Connecting-IP": "203.0.113.32",
  };
  const originalFetch = globalThis.fetch;

  await worker.fetch(
    new Request("https://worker.example.dev/api/v1/engine/config", {
      method: "POST",
      headers,
      body: JSON.stringify({
        tradingMode: "PAPER",
        allocatedCapitalUsdt: 100,
        futuresLeverage: 1,
        noLeverageMode: true,
        scanAllMarkets: false,
        watchlistPairs: ["TRXUSDT"],
        preferredProvider: "GROQ",
        preferredModel: "openai/gpt-oss-120b",
        allowProviderFailover: true,
      }),
    }),
    env,
    dummyCtx
  );

  try {
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/fapi/v1/exchangeInfo")) {
        return new Response(
          JSON.stringify({
            symbols: [
              {
                symbol: "TRXUSDT",
                status: "TRADING",
                filters: [
                  { filterType: "LOT_SIZE", stepSize: "1", minQty: "1" },
                  { filterType: "MIN_NOTIONAL", notional: "5" },
                ],
              },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes("/fapi/v1/ticker/24hr")) {
        return new Response(
          JSON.stringify([{ symbol: "TRXUSDT", lastPrice: "0.25", priceChangePercent: "0.1", quoteVolume: "300000000", highPrice: "0.252", lowPrice: "0.248" }]),
          { status: 200 }
        );
      }
      if (url.includes("/fapi/v1/premiumIndex")) {
        return new Response(JSON.stringify([{ symbol: "TRXUSDT", markPrice: "0.25", lastFundingRate: "0.0001" }]), { status: 200 });
      }
      if (url.includes("/fapi/v1/klines")) {
        // Flat chop candles
        const flat = Array.from({ length: 60 }, (_, i) => {
          const p = (0.25 + (i % 2 === 0 ? 0.0001 : -0.0001)).toFixed(5);
          const t = 1700000000000 + i * 3600000;
          return [t, p, "0.2505", "0.2495", p, "10000", t + 3599000];
        });
        return new Response(JSON.stringify(flat), { status: 200 });
      }
      if (url.includes("api.groq.com")) {
        return new Response(JSON.stringify({ error: { message: "Temporary 503" } }), { status: 503 });
      }
      if (url.includes("api.sambanova.ai")) {
        // Fallback tries to push an invalid/unverified LONG with inverted SL > Entry!
        return new Response(
          JSON.stringify({
            model: "gpt-oss-120b",
            choices: [
              {
                message: {
                  content: JSON.stringify({
                    candidates: [
                      {
                        action: "LONG",
                        symbol: "TRXUSDT",
                        confidence: 0.92,
                        entryPrice: 0.25,
                        stopLoss: 0.28, // INVALID: SL above entry for LONG
                        takeProfit: 0.27,
                        positionFraction: 0.5,
                        recommendedLeverage: 1,
                        technicalSummary: "Unverified fallback",
                        reasoning: "Bad geometry",
                      },
                    ],
                  }),
                },
              },
            ],
            usage: { prompt_tokens: 100, completion_tokens: 30, total_tokens: 130 },
          }),
          { status: 200 }
        );
      }
      return new Response("{}", { status: 200 });
    }) as typeof fetch;

    const res = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          tradingMode: "PAPER",
          allocatedCapitalUsdt: 100,
          noLeverageMode: true,
          preferredProvider: "GROQ",
          allowProviderFailover: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(res.status, 200);
    const json = (await res.json()) as {
      approved: boolean;
      providerUsed: string;
      failoverOccurred: boolean;
      decision: { action: string };
    };
    assert.equal(json.providerUsed, "SAMBANOVA");
    assert.equal(json.failoverOccurred, true);
    assert.equal(json.approved, false, "Unverified invalid fallback decision must NEVER be approved");
    assert.equal(json.decision.action, "NO_TRADE");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Decimal qualityScore values (21.6, 23.4, 65.75, 99.99) and candidate scaling 1/10/50/100 isolate bad rows without crashing", () => {
  const sampleSnap: ReturnType<typeof buildTechnicalSnapshot> = {
    symbol: "SOLUSDT",
    lastPrice: 120,
    change24hPct: 2.1,
    quoteVolume24h: 18_000_000,
    trendBias: "NEUTRAL",
    htfTrendBias: "NEUTRAL",
    ema9: 120.2,
    ema21: 119.8,
    ema50: 119.0,
    emaAlignment: "MIXED",
    adx14: 18.4,
    rsi14: 48.2,
    macdLine: 0.05,
    macdSignal: 0.04,
    vwap: 119.75,
    vwapDistancePct: 0.2,
    bbPercentB: 0.55,
    atr14: 1.8,
    atrPct: 1.5,
    recentSupport: 118,
    recentResistance: 123,
    priorSupport: 118,
    priorResistance: 123,
    breakoutSignal: "NONE",
    breakoutStrength: 0,
    volumeSurgeRatio: 0.9,
    fundingRatePct: 0.01,
    quantScore: 21.6,
  };
  const b1 = computeMultiLayerQualityBreakdown(
    {
      action: "LONG",
      symbol: "SOLUSDT",
      confidence: 0.6575,
      entryPrice: 120,
      stopLoss: 117.5,
      takeProfit: 125.5,
      positionFraction: 0.25,
      setupType: "TREND_CONTINUATION",
      recommendedLeverage: 1,
      technicalSummary: "Test decimal scoring",
      reasoning: "Decimal precision check",
      rejectedPairs: [],
    },
    sampleSnap,
    1.8,
    true
  );
  assert.ok(Number.isFinite(b1.qualityScore));
  assert.equal(typeof b1.qualityScore, "number");
  assert.ok(b1.qualityScore > 0 && b1.qualityScore <= 100);

  const makeSnap = (idx: number): ReturnType<typeof buildTechnicalSnapshot> => ({
    symbol: idx === 0 ? "TRXUSDT" : idx === 9 ? "ADAUSDT" : `ASSET${idx}USDT`,
    lastPrice: 1.25 + idx * 0.01,
    change24hPct: idx % 2 === 0 ? 3.5 : -2.2,
    quoteVolume24h: 25_000_000,
    trendBias: idx % 3 === 0 ? "NEUTRAL" : idx % 2 === 0 ? "BULLISH" : "BEARISH",
    htfTrendBias: idx % 2 === 0 ? "BULLISH" : "BEARISH",
    ema9: 1.26,
    ema21: 1.24,
    ema50: 1.2,
    emaAlignment: idx % 2 === 0 ? "BULL_STACK" : "BEAR_STACK",
    rsi14: 54 + (idx % 12),
    adx14: 24 + (idx % 10) * 0.6,
    macdLine: 0.03,
    macdSignal: 0.01,
    vwap: 1.22,
    vwapDistancePct: 0.8,
    bbPercentB: 0.65,
    atr14: 0.02,
    atrPct: 1.6,
    recentSupport: 1.19,
    recentResistance: 1.31,
    priorSupport: 1.19,
    priorResistance: 1.31,
    breakoutSignal: idx % 5 === 0 ? "BULL_BREAKOUT" : "NONE",
    breakoutStrength: idx % 5 === 0 ? 74.5 : 18.25,
    volumeSurgeRatio: 1.45,
    fundingRatePct: 0.01,
    quantScore: idx % 3 === 0 ? 21.6 : idx === 9 ? -23.4 : 42.75,
  });

  for (const count of [1, 10, 50, 100]) {
    const snaps = Array.from({ length: count }, (_, i) => makeSnap(i));
    // Inject one corrupt NaN snapshot when count >= 10 to verify row isolation
    if (count >= 10) {
      snaps[5] = {
        ...snaps[5],
        lastPrice: Number.NaN,
        adx14: Number.POSITIVE_INFINITY,
        rsi14: Number.NaN,
        quantScore: Number.NaN,
        breakoutStrength: Number.NaN,
      };
    }
    const filtersMap = new Map(
      snaps.map((s) => [s.symbol.toUpperCase(), { minNotional: 5, minQty: 1, stepSize: 1 }])
    );
    const eligibilityCfg = {
      availableUsdt: 100,
      usedMarginUsdt: 0,
      configuredLeverage: 1,
      noLeverageMode: true,
      maxRiskPerTradePct: 5,
      maxExposurePct: 90,
      openSymbols: [] as string[],
    };
    const eligReport = evaluateMarketEligibilityBatch(
      snaps.map((s) => ({
        symbol: s.symbol,
        lastPrice: Number.isFinite(s.lastPrice) ? s.lastPrice : 1.0,
        minNotional: 5,
        minQty: 1,
        stepSize: 1,
        atrPct: 1.6,
        quantScore: Number.isFinite(s.quantScore) ? s.quantScore : 0,
      })),
      eligibilityCfg
    );
    const riskEngine = new DeterministicRiskEngine();
    const res = evaluateRankedCandidatesPipeline({
      totalMarketsAnalyzed: count,
      allSnapshots: snaps,
      aiDecisions: [],
      filtersMap,
      eligibilityReport: eligReport,
      eligibilityCfg,
      strategyRules: [],
      klines1hMap: new Map(),
      riskEngine,
      riskConfigBase: {
        allocatedCapitalUsdt: 100,
        tradingMode: "PAPER",
        liveModeUnlocked: false,
        marketCategory: "FUTURES",
        futuresLeverage: 1,
        noLeverageMode: true,
        maxRiskPerTradePct: 5,
        maxDailyLossPct: 10,
        maxOpenPositions: 4,
        maxExposurePct: 90,
        minRiskRewardRatio: 1.5,
      },
      runtimeSnapshot: {
        status: "RUNNING",
        allocatedUsedUsdt: 0,
        dailyPnlUsdt: 0,
        openPositionsCount: 0,
        openSymbols: [],
        recentOrderTimestampsMs: {},
      },
      minConfidence: 0.65,
      minRiskRewardRatio: 1.5,
      futuresLeverage: 1,
      noLeverageMode: true,
      scannerCategory: "ALL",
      watchlistPairs: ["TRXUSDT"],
    });
    assert.equal(res.report.candidates.length, count);
    for (const c of res.report.candidates) {
      assert.ok(Number.isFinite(c.qualityScore), `qualityScore must be finite for ${c.symbol}`);
      assert.ok(c.qualityScore >= 0 && c.qualityScore <= 100);
      assert.ok(Number.isFinite(c.trendScore) && Number.isFinite(c.technicalScore));
      assert.ok(Number.isFinite(c.breakoutSrScore) && Number.isFinite(c.riskScore));
    }
  }
});

test("AI Gateway separates configured vs reachable vs healthy states, auto-selects Groq (200) on Gemini 504, and completes end-to-end scan", async () => {
  const env = makeEnv({
    GROQ_API_KEY: "gsk-live-test",
    OPENROUTER_API_KEY: "or-live-test",
    SAMBANOVA_API_KEY: "sn-live-test",
    GEMINI_API_KEY: "gem-live-test",
    BINANCE_API_KEY: "b-key",
    BINANCE_API_SECRET: "b-sec",
    AI_DEFAULT_PROVIDER: "AUTO",
  });
  const headers = {
    "X-Worker-Token": "test-worker-secret-token",
    "Content-Type": "application/json",
    "CF-Connecting-IP": "203.0.113.34",
  };
  const originalFetch = globalThis.fetch;

  const trendingCandles = Array.from({ length: 60 }, (_, i) => {
    const o = 0.20 + i * 0.0012;
    const c = o + 0.0009;
    const t = 1700000000000 + i * 3600000;
    return [t, o.toFixed(5), (c + 0.0006).toFixed(5), (o - 0.0004).toFixed(5), c.toFixed(5), "800000", t + 3599000];
  });

  try {
    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/fapi/v1/time")) {
        return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
      }
      if (url.includes("/sapi/v1/account/apiRestrictions")) {
        return new Response(JSON.stringify({ enableWithdrawals: false, enableFutures: true }), { status: 200 });
      }
      if (url.includes("/fapi/v2/account")) {
        return new Response(JSON.stringify({ availableBalance: "25.00", assets: [], positions: [] }), { status: 200 });
      }
      if (url.includes("/fapi/v1/openOrders")) {
        return new Response(JSON.stringify([]), { status: 200 });
      }
      if (url.includes("/fapi/v1/exchangeInfo")) {
        return new Response(
          JSON.stringify({
            symbols: [
              {
                symbol: "TRXUSDT",
                status: "TRADING",
                contractType: "PERPETUAL",
                filters: [
                  { filterType: "MIN_NOTIONAL", notional: "5" },
                  { filterType: "LOT_SIZE", minQty: "1", stepSize: "1" },
                ],
              },
            ],
          }),
          { status: 200 }
        );
      }
      if (url.includes("/fapi/v1/ticker/24hr")) {
        return new Response(
          JSON.stringify([
            { symbol: "TRXUSDT", lastPrice: "0.272", priceChangePercent: "6.4", quoteVolume: "90000000" },
          ]),
          { status: 200 }
        );
      }
      if (url.includes("/fapi/v1/premiumIndex")) {
        return new Response(JSON.stringify([{ symbol: "TRXUSDT", lastFundingRate: "0.0001" }]), { status: 200 });
      }
      if (url.includes("/fapi/v1/klines")) {
        return new Response(JSON.stringify(trendingCandles), { status: 200 });
      }
      if (url.includes("api.groq.com")) {
        const bodyTxt = String(init?.body || "");
        const isAnalyze = bodyTxt.includes("TRXUSDT");
        return new Response(
          JSON.stringify({
            model: "openai/gpt-oss-120b",
            choices: [
              {
                message: {
                  content: isAnalyze
                    ? JSON.stringify({
                        candidates: [
                          {
                            action: "LONG",
                            symbol: "TRXUSDT",
                            confidence: 0.84,
                            entryPrice: 0.272,
                            stopLoss: 0.264,
                            takeProfit: 0.292,
                            positionFraction: 0.5,
                            recommendedLeverage: 1,
                            setupType: "TREND_BREAKOUT",
                            technicalSummary: "Aligned 1h+4h bullish stack",
                            reasoning: "Clean momentum continuation",
                          },
                        ],
                      })
                    : JSON.stringify({ status: "READY" }),
                },
              },
            ],
            usage: { prompt_tokens: 120, completion_tokens: 40, total_tokens: 160 },
          }),
          { status: 200 }
        );
      }
      if (url.includes("openrouter.ai")) {
        return new Response(JSON.stringify({ error: { message: "Bad gateway" } }), { status: 502 });
      }
      if (url.includes("api.sambanova.ai")) {
        return new Response(JSON.stringify({ error: { message: "Gateway timeout" } }), { status: 504 });
      }
      if (url.includes("generativelanguage.googleapis.com")) {
        return new Response(JSON.stringify({ error: { message: "Deadline expired", status: "DEADLINE_EXCEEDED" } }), { status: 504 });
      }
      return new Response("{}", { status: 200 });
    }) as typeof fetch;

    // 1. Configure pinned GEMINI with failover ON -> diagnostics must recover to GROQ automatically
    await worker.fetch(
      new Request("https://worker.example.dev/api/v1/engine/config", {
        method: "POST",
        headers,
        body: JSON.stringify({
          tradingMode: "PAPER",
          allocatedCapitalUsdt: 25,
          noLeverageMode: true,
          futuresLeverage: 1,
          scannerCategory: "FAV",
          watchlistPairs: ["TRXUSDT"],
          preferredProvider: "GEMINI",
          preferredModel: "gemini-4-hydrogen",
          allowProviderFailover: true,
        }),
      }),
      env,
      dummyCtx
    );

    // 2. Test all 4 providers independently: Groq 200, Gemini 504, SambaNova 504, OpenRouter 502
    const matrixRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/providers/test", {
        method: "POST",
        headers,
        body: JSON.stringify({}),
      }),
      env,
      dummyCtx
    );
    assert.equal(matrixRes.status, 200);
    const matrixJson = (await matrixRes.json()) as {
      anyOk: boolean;
      passedCount: number;
      configuredCount: number;
      aiGatewayOk: boolean;
      aiGatewayStatus: string;
      aiActiveProvider: string;
      aiActiveModel: string;
      aiSwitchReason: string;
      aiProvidersConfiguredCount: number;
      aiProvidersReachableCount: number;
      aiProvidersHealthyCount: number;
      telemetry: Parameters<typeof summarizeGatewayReadiness>[1];
    };
    assert.equal(matrixJson.configuredCount, 4);
    assert.equal(matrixJson.passedCount, 1);
    assert.equal(matrixJson.aiProvidersConfiguredCount, 4);
    assert.equal(matrixJson.aiProvidersReachableCount, 1);
    assert.equal(matrixJson.aiProvidersHealthyCount, 1);
    assert.equal(matrixJson.aiGatewayOk, true);
    assert.equal(matrixJson.aiGatewayStatus, "FAILOVER_ACTIVE");
    assert.equal(matrixJson.aiActiveProvider, "GROQ");
    assert.equal(matrixJson.aiActiveModel, "openai/gpt-oss-120b");
    assert.ok(matrixJson.aiSwitchReason.includes("GROQ"));

    // Strictly pinned GEMINI with failover OFF must NOT silently switch to GROQ
    const pinnedGateway = new MultiProviderAiGateway(env);
    const pinnedReadiness = summarizeGatewayReadiness(
      pinnedGateway,
      matrixJson.telemetry,
      "GEMINI",
      "gemini-4-hydrogen",
      false
    );
    assert.equal(pinnedReadiness.activeProvider, "GEMINI");
    assert.equal(pinnedReadiness.gatewayOk, false);
    assert.equal(pinnedReadiness.gatewayStatus, "ERROR");

    // 3. Diagnostics endpoint must still show GEMINI_CONNECTED FAIL while overallReady & aiGatewayOk = true via GROQ
    const diagRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/diagnostics?env=TESTNET", { headers }),
      env,
      dummyCtx
    );
    assert.equal(diagRes.status, 200);
    const diagJson = (await diagRes.json()) as {
      overallReady: boolean;
      aiGatewayOk: boolean;
      aiGatewayStatus: string;
      aiActiveProvider: string;
      aiActiveModel: string;
      aiProvidersConfiguredCount: number;
      aiProvidersReachableCount: number;
      aiProvidersHealthyCount: number;
      checks: Array<{ key: string; status: string }>;
    };
    assert.equal(diagJson.checks.find((c) => c.key === "GEMINI_CONNECTED")?.status, "FAIL");
    assert.equal(diagJson.aiGatewayOk, true);
    assert.equal(diagJson.aiActiveProvider, "GROQ");
    assert.equal(diagJson.aiActiveModel, "openai/gpt-oss-120b");
    assert.equal(diagJson.aiProvidersConfiguredCount, 4);
    assert.equal(diagJson.aiProvidersHealthyCount, 1);
    assert.equal(diagJson.overallReady, true);

    // 4. End-to-end scan -> Groq selection -> decimal qualityScore -> Strategy & Capital gates -> approved
    const analyzeRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          tradingMode: "PAPER",
          allocatedCapitalUsdt: 25,
          noLeverageMode: true,
          futuresLeverage: 1,
          scannerCategory: "FAV",
          symbols: ["TRXUSDT"],
          preferredProvider: "GEMINI",
          allowProviderFailover: true,
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(analyzeRes.status, 200);
    const analyzeJson = (await analyzeRes.json()) as {
      approved: boolean;
      providerUsed: string;
      resolvedModel: string;
      failoverOccurred: boolean;
      aiGatewayOk: boolean;
      aiActiveProvider: string;
      rankedSelection: { candidates: Array<{ qualityScore: number }> };
      decision: { action: string; symbol: string };
    };
    assert.equal(analyzeJson.providerUsed, "GROQ");
    assert.equal(analyzeJson.resolvedModel, "openai/gpt-oss-120b");
    assert.equal(analyzeJson.failoverOccurred, true);
    assert.equal(analyzeJson.aiGatewayOk, true);
    assert.equal(analyzeJson.aiActiveProvider, "GROQ");
    assert.equal(analyzeJson.decision.action, "LONG");
    assert.equal(analyzeJson.decision.symbol, "TRXUSDT");
    assert.equal(analyzeJson.approved, true);
    assert.ok(analyzeJson.rankedSelection.candidates[0].qualityScore > 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Acceptance 1-2: AI LONG and AI SHORT open via /api/binance/order with verified SL/TP, unified endpoint state, and 9-field notifications", async () => {
  const env = makeEnv();
  const originalFetch = globalThis.fetch;
  let nextOrderId = 50000;
  const openPositions: Array<{
    symbol: string;
    positionSide: string;
    positionAmt: string;
    entryPrice: string;
    markPrice: string;
    liquidationPrice: string;
    unRealizedProfit: string;
    leverage: string;
    isolatedMargin: string;
    notional: string;
    marginType: string;
  }> = [];
  const openOrders: Array<{
    symbol: string;
    orderId: number;
    side: string;
    positionSide: string;
    type: string;
    status: string;
    stopPrice: string;
  }> = [];

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    if (url.includes("/sapi/v1/account/apiRestrictions")) {
      return new Response(JSON.stringify({ enableWithdrawals: false, enableFutures: true }), { status: 200 });
    }
    if (url.includes("/fapi/v1/positionSide/dual")) return new Response(JSON.stringify({ dualSidePosition: false }), { status: 200 });
    if (url.includes("/fapi/v1/leverageBracket")) {
      return new Response(JSON.stringify([{ symbol: "SOLUSDT", brackets: [{ bracket: 1, initialLeverage: 20 }] }]), { status: 200 });
    }
    if (url.includes("/fapi/v1/marginType") || url.includes("/fapi/v1/leverage")) {
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    }
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "SOLUSDT",
              status: "TRADING",
              contractType: "PERPETUAL",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.1", minQty: "0.1", maxQty: "10000" },
                { filterType: "PRICE_FILTER", tickSize: "0.01", minPrice: "0.01" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
            {
              symbol: "XRPUSDT",
              status: "TRADING",
              contractType: "PERPETUAL",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "1", minQty: "1", maxQty: "100000" },
                { filterType: "PRICE_FILTER", tickSize: "0.0001", minPrice: "0.0001" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(
        JSON.stringify([
          { symbol: "SOLUSDT", markPrice: "150.00", lastFundingRate: "0.0001" },
          { symbol: "XRPUSDT", markPrice: "2.2000", lastFundingRate: "0.0001" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          { symbol: "SOLUSDT", lastPrice: "150.00", priceChangePercent: "3.0", quoteVolume: "500000000" },
          { symbol: "XRPUSDT", lastPrice: "2.2000", priceChangePercent: "-2.1", quoteVolume: "400000000" },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          totalWalletBalance: "100.0",
          totalMarginBalance: "100.0",
          availableBalance: "80.0",
          assets: [{ asset: "USDT", walletBalance: "100.0", availableBalance: "80.0" }],
          positions: openPositions,
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v2/positionRisk")) {
      return new Response(JSON.stringify(openPositions), { status: 200 });
    }
    if (url.includes("/fapi/v1/openOrders")) {
      const symMatch = url.match(/symbol=([A-Z0-9]+)/);
      const filtered = symMatch ? openOrders.filter((o) => o.symbol === symMatch[1]) : openOrders;
      return new Response(JSON.stringify(filtered), { status: 200 });
    }
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      const bodyStr = String(init.body || "");
      const params = new URLSearchParams(bodyStr);
      const symbol = params.get("symbol") || "SOLUSDT";
      const side = params.get("side") || "BUY";
      const type = params.get("type") || "MARKET";
      const qty = params.get("quantity") || "0.1";
      const oid = ++nextOrderId;
      if (type === "MARKET") {
        const px = symbol === "XRPUSDT" ? "2.2000" : "150.00";
        const isShort = side === "SELL";
        openPositions.push({
          symbol,
          positionSide: "BOTH",
          positionAmt: isShort ? `-${qty}` : qty,
          entryPrice: px,
          markPrice: px,
          liquidationPrice: isShort ? "2.6000" : "120.00",
          unRealizedProfit: "0.25",
          leverage: "5",
          isolatedMargin: "3.00",
          notional: String(Number(qty) * Number(px)),
          marginType: "isolated",
        });
        return new Response(
          JSON.stringify({
            symbol,
            orderId: oid,
            status: "FILLED",
            type: "MARKET",
            side,
            origQty: qty,
            executedQty: qty,
            avgPrice: px,
            cumQuote: String(Number(qty) * Number(px)),
          }),
          { status: 200 }
        );
      }
      openOrders.push({
        symbol,
        orderId: oid,
        side,
        positionSide: "BOTH",
        type,
        status: "NEW",
        stopPrice: params.get("stopPrice") || "0",
      });
      return new Response(JSON.stringify({ symbol, orderId: oid, status: "NEW", type }), { status: 200 });
    }
    if (url.includes("/fapi/v1/order") && (!init?.method || init.method === "GET")) {
      return new Response(JSON.stringify({ status: "FILLED", executedQty: "0.1", avgPrice: "150.00" }), { status: 200 });
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = { Authorization: "Bearer test-worker-secret-token", "Content-Type": "application/json" };
    await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "accept_long_short_key_12345678",
          apiSecret: "accept_long_short_secret_123456",
          environment: "TESTNET",
        }),
      }),
      env,
      dummyCtx
    );

    // AI LONG on SOLUSDT
    const longRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbol: "SOLUSDT",
          side: "BUY",
          type: "MARKET",
          quantity: 0.1,
          leverage: 5,
          stopLoss: 145.0,
          takeProfit: 162.0,
          origin: "AI",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(longRes.status, 200);
    const longJson = (await longRes.json()) as { order: { stopLossVerified: boolean; takeProfitVerified: boolean } };
    assert.equal(longJson.order.stopLossVerified, true);
    assert.equal(longJson.order.takeProfitVerified, true);

    // AI SHORT on XRPUSDT
    const shortRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbol: "XRPUSDT",
          side: "SELL",
          type: "MARKET",
          quantity: 10,
          leverage: 5,
          stopLoss: 2.30,
          takeProfit: 2.00,
          origin: "AI",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(shortRes.status, 200);
    const shortJson = (await shortRes.json()) as { order: { stopLossVerified: boolean; takeProfitVerified: boolean } };
    assert.equal(shortJson.order.stopLossVerified, true);
    assert.equal(shortJson.order.takeProfitVerified, true);

    const unifiedRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/positions/unified?env=TESTNET", { headers }),
      env,
      dummyCtx
    );
    assert.equal(unifiedRes.status, 200);
    const unified = (await unifiedRes.json()) as {
      trackedPositions: Array<{ symbol: string; positionSide: string; origin: string; stopLossVerified: boolean; takeProfitVerified: boolean }>;
      pendingNotifications: Array<{ eventType: string; origin: string; symbol: string; positionSide: string; leverage: number; stopLoss: number; takeProfit: number; body: string }>;
    };
    assert.equal(unified.trackedPositions.length, 2);
    assert.ok(unified.trackedPositions.some((p) => p.symbol === "SOLUSDT" && p.positionSide === "LONG" && p.origin === "AI" && p.stopLossVerified && p.takeProfitVerified));
    assert.ok(unified.trackedPositions.some((p) => p.symbol === "XRPUSDT" && p.positionSide === "SHORT" && p.origin === "AI" && p.stopLossVerified && p.takeProfitVerified));
    assert.ok(unified.pendingNotifications.some((n) => n.eventType === "AI_TRADE_OPENED" && n.symbol === "SOLUSDT"));
    assert.ok(unified.pendingNotifications.some((n) => n.eventType === "SL_PLACED" && n.symbol === "XRPUSDT"));
    assert.ok(unified.pendingNotifications.some((n) => n.eventType === "TP_PLACED" && n.symbol === "XRPUSDT"));
    for (const n of unified.pendingNotifications) {
      assert.ok(n.body.includes(n.symbol));
      assert.ok(n.body.includes("Entry"));
      assert.ok(n.body.includes("SL "));
      assert.ok(n.body.includes("TP "));
    }
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Acceptance 3-7: Manual detection, SL/TP trigger classification, listenKey recovery, and SL failure emergency close", async () => {
  const env = makeEnv();
  const originalFetch = globalThis.fetch;
  let extPositionPresent = true;
  let closeReasonScenario: "SL" | "TP" = "SL";
  let rejectSlOrder = false;
  const emergencyCloseBodies: string[] = [];

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    if (url.includes("/sapi/v1/account/apiRestrictions")) {
      return new Response(JSON.stringify({ enableWithdrawals: false, enableFutures: true }), { status: 200 });
    }
    if (url.includes("/fapi/v1/positionSide/dual")) return new Response(JSON.stringify({ dualSidePosition: false }), { status: 200 });
    if (url.includes("/fapi/v1/leverageBracket")) {
      return new Response(JSON.stringify([{ symbol: "BNBUSDT", brackets: [{ bracket: 1, initialLeverage: 20 }] }]), { status: 200 });
    }
    if (url.includes("/fapi/v1/marginType") || url.includes("/fapi/v1/leverage")) {
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    }
    if (url.includes("/fapi/v1/listenKey")) {
      if (init?.method === "POST") return new Response(JSON.stringify({ listenKey: "lk_accept_test_123" }), { status: 200 });
      return new Response(JSON.stringify({}), { status: 200 });
    }
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "BNBUSDT",
              status: "TRADING",
              contractType: "PERPETUAL",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.01", minQty: "0.01", maxQty: "10000" },
                { filterType: "PRICE_FILTER", tickSize: "0.01", minPrice: "0.01" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/premiumIndex")) {
      return new Response(JSON.stringify([{ symbol: "BNBUSDT", markPrice: "600.0", lastFundingRate: "0.0001" }]), { status: 200 });
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(JSON.stringify([{ symbol: "BNBUSDT", lastPrice: "600.0", priceChangePercent: "1.0", quoteVolume: "500000000" }]), { status: 200 });
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          totalWalletBalance: "100.0",
          availableBalance: "90.0",
          assets: [{ asset: "USDT", walletBalance: "100.0", availableBalance: "90.0" }],
          positions: extPositionPresent
            ? [
                {
                  symbol: "BNBUSDT",
                  positionSide: "BOTH",
                  positionAmt: "0.05",
                  entryPrice: "600.0",
                  markPrice: "610.0",
                  liquidationPrice: "500.0",
                  unRealizedProfit: "0.50",
                  leverage: "5",
                  isolated: true,
                  isolatedMargin: "6.0",
                  notional: "30.5",
                },
              ]
            : [],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/openOrders")) {
      return new Response(
        JSON.stringify(
          extPositionPresent
            ? [
                { symbol: "BNBUSDT", orderId: 8801, side: "SELL", positionSide: "BOTH", type: "STOP_MARKET", status: "NEW", stopPrice: "580.0" },
                { symbol: "BNBUSDT", orderId: 8802, side: "SELL", positionSide: "BOTH", type: "TAKE_PROFIT_MARKET", status: "NEW", stopPrice: "640.0" },
              ]
            : []
        ),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/allOrders")) {
      return new Response(
        JSON.stringify(
          closeReasonScenario === "SL"
            ? [{ symbol: "BNBUSDT", orderId: 8801, side: "SELL", type: "STOP_MARKET", status: "FILLED", executedQty: "0.05", avgPrice: "580.0" }]
            : [{ symbol: "BNBUSDT", orderId: 8802, side: "SELL", type: "TAKE_PROFIT_MARKET", status: "FILLED", executedQty: "0.05", avgPrice: "640.0" }]
        ),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/userTrades")) {
      const px = closeReasonScenario === "SL" ? "580.0" : "640.0";
      const rp = closeReasonScenario === "SL" ? "-1.00" : "2.00";
      return new Response(
        JSON.stringify([{ symbol: "BNBUSDT", id: 1, orderId: closeReasonScenario === "SL" ? 8801 : 8802, side: "SELL", price: px, qty: "0.05", realizedPnl: rp, commission: "0.02", time: Date.now() }]),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/income")) {
      return new Response(JSON.stringify([]), { status: 200 });
    }
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      const bodyStr = String(init.body || "");
      const params = new URLSearchParams(bodyStr);
      const type = params.get("type") || "MARKET";
      const reduceOnly = params.get("reduceOnly") === "true";
      if (rejectSlOrder && type.includes("STOP") && !type.includes("TAKE_PROFIT")) {
        return new Response(JSON.stringify({ code: -2021, msg: "Order would immediately trigger." }), { status: 400 });
      }
      if (reduceOnly && type === "MARKET") {
        emergencyCloseBodies.push(bodyStr);
        return new Response(JSON.stringify({ symbol: "BNBUSDT", orderId: 99999, status: "FILLED", avgPrice: "599.5", executedQty: "0.05" }), { status: 200 });
      }
      return new Response(JSON.stringify({ symbol: "BNBUSDT", orderId: 77777, status: "FILLED", type, avgPrice: "600.0", origQty: "0.05", executedQty: "0.05", cumQuote: "30.0" }), { status: 200 });
    }
    if (url.includes("/fapi/v1/order") && (!init?.method || init.method === "GET")) {
      return new Response(JSON.stringify({ symbol: "BNBUSDT", orderId: 77777, status: "FILLED", avgPrice: "600.0", executedQty: "0.05" }), { status: 200 });
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;

  try {
    const headers = { Authorization: "Bearer test-worker-secret-token", "Content-Type": "application/json" };
    await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "accept_manual_sync_key_1234567",
          apiSecret: "accept_manual_sync_secret_1234",
          environment: "TESTNET",
        }),
      }),
      env,
      dummyCtx
    );

    // Acceptance 3: External manual trade on Binance is detected & unified with VERIFIED SL/TP
    const syncRes1 = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/positions/unified?env=TESTNET&sync=1", { headers }),
      env,
      dummyCtx
    );
    assert.equal(syncRes1.status, 200);
    const syncJson1 = (await syncRes1.json()) as {
      trackedPositions: Array<{ symbol: string; origin: string; stopLossVerified: boolean; takeProfitVerified: boolean }>;
      pendingNotifications: Array<{ eventType: string; symbol: string }>;
    };
    assert.equal(syncJson1.trackedPositions.length, 1);
    assert.equal(syncJson1.trackedPositions[0].origin, "MANUAL");
    assert.equal(syncJson1.trackedPositions[0].stopLossVerified, true);
    assert.equal(syncJson1.trackedPositions[0].takeProfitVerified, true);
    assert.ok(syncJson1.pendingNotifications.some((n) => n.eventType === "MANUAL_TRADE_DETECTED"));

    // Acceptance 6: Listen-key lifecycle (POST/PUT/DELETE) & REST gap recovery
    const lkCreate = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/futures/listen-key", { method: "POST", headers }),
      env,
      dummyCtx
    );
    assert.equal(lkCreate.status, 200);
    const lkJson = (await lkCreate.json()) as { listenKey: string; wsUrl: string };
    assert.equal(lkJson.listenKey, "lk_accept_test_123");
    assert.ok(lkJson.wsUrl.startsWith("wss://stream.binancefuture.com/ws/"));

    const lkKeep = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/futures/listen-key", {
        method: "PUT",
        headers,
        body: JSON.stringify({ listenKey: lkJson.listenKey }),
      }),
      env,
      dummyCtx
    );
    assert.equal(lkKeep.status, 200);

    const lkDel = await worker.fetch(
      new Request(`https://worker.example.dev/api/binance/futures/listen-key?listenKey=${lkJson.listenKey}`, { method: "DELETE", headers }),
      env,
      dummyCtx
    );
    assert.equal(lkDel.status, 200);

    // Acceptance 4: SL triggered closure on exchange produces STOP_LOSS Closed Trade Report & SL_TRIGGERED alert
    extPositionPresent = false;
    closeReasonScenario = "SL";
    const syncSl = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/positions/unified?env=TESTNET&sync=1", { headers }),
      env,
      dummyCtx
    );
    const slJson = (await syncSl.json()) as {
      closedTrades: Array<{ closingReasonCode: string; symbol: string }>;
      pendingNotifications: Array<{ eventType: string }>;
    };
    assert.ok(slJson.closedTrades.some((c) => c.symbol === "BNBUSDT" && c.closingReasonCode === "STOP_LOSS"));
    assert.ok(slJson.pendingNotifications.some((n) => n.eventType === "SL_TRIGGERED"));

    // Acceptance 5: Direct finalizeClosedPosition on TP hit produces TAKE_PROFIT report & TP_TRIGGERED alert
    const { FreePlanStorageVault } = await import("../storageVault");
    const vault = new FreePlanStorageVault(env);
    const uid = (await vault.listRegisteredUsers())[0];
    closeReasonScenario = "TP";
    const client = new BinanceFuturesClient();
    const { report: tpReport, notification: tpNotif } = await (await import("../unifiedTradeSync")).finalizeClosedPosition({
      uid,
      prev: {
        key: "BNBUSDT_LONG",
        symbol: "BNBUSDT",
        positionSide: "LONG",
        leverage: 5,
        mode: "TESTNET",
        environment: "TESTNET",
        origin: "AI",
        openedAtMs: Date.now() - 120_000,
        entryPrice: 600.0,
        lastMarkPrice: 640.0,
        quantity: 0.05,
        notionalUsdt: 30.0,
        initialMarginUsdt: 6.0,
        lastUnrealizedPnlUsdt: 2.0,
        liquidationPrice: 500.0,
        stopLoss: 580.0,
        takeProfit: 640.0,
        stopLossVerified: true,
        takeProfitVerified: true,
        takeProfitOrderId: "8802",
        lastAdjustmentAtMs: Date.now(),
      },
      binanceClient: client,
      creds: { apiKey: "accept_manual_sync_key_1234567", apiSecret: "accept_manual_sync_secret_1234", environment: "TESTNET" },
      vault,
    });
    assert.equal(tpReport.closingReasonCode, "TAKE_PROFIT");
    assert.equal(tpNotif.eventType, "TP_TRIGGERED");

    // Acceptance 7: SL order rejection triggers reduce-only MARKET emergency close + urgent alert
    rejectSlOrder = true;
    const emRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbol: "BNBUSDT",
          side: "BUY",
          type: "MARKET",
          quantity: 0.05,
          leverage: 5,
          stopLoss: 590.0,
          takeProfit: 630.0,
          origin: "AI",
          emergencyCloseOnSlFailure: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(emRes.status, 200);
    const emJson = (await emRes.json()) as { order: { emergencyClosed: boolean; emergencyCloseOrderId: string } };
    assert.equal(emJson.order.emergencyClosed, true);
    assert.equal(emJson.order.emergencyCloseOrderId, "99999");
    assert.ok(emergencyCloseBodies.some((b) => b.includes("reduceOnly=true")));

    const afterEm = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/positions/unified?env=TESTNET", { headers }),
      env,
      dummyCtx
    );
    const afterEmJson = (await afterEm.json()) as {
      closedTrades: Array<{ closingReasonCode: string }>;
      pendingNotifications: Array<{ eventType: string; urgent: boolean }>;
    };
    assert.ok(afterEmJson.closedTrades.some((c) => c.closingReasonCode === "EMERGENCY"));
    assert.ok(afterEmJson.pendingNotifications.some((n) => n.eventType === "EMERGENCY_CLOSURE" && n.urgent === true));
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Acceptance 8: Environment partitioning (TESTNET vs MAINNET), restart recovery, and eventId deduplication", async () => {
  const env = makeEnv();
  const { FreePlanStorageVault } = await import("../storageVault");
  const { buildTradeNotification } = await import("../unifiedTradeSync");
  const uid = "partition-user-1";

  const vault1 = new FreePlanStorageVault(env);
  await vault1.saveTrackedPositions(
    uid,
    [
      {
        key: "TRXUSDT_LONG",
        symbol: "TRXUSDT",
        positionSide: "LONG",
        leverage: 5,
        mode: "TESTNET",
        environment: "TESTNET",
        origin: "AI",
        openedAtMs: 1000,
        entryPrice: 0.25,
        lastMarkPrice: 0.26,
        quantity: 40,
        notionalUsdt: 10,
        initialMarginUsdt: 2,
        lastUnrealizedPnlUsdt: 0.4,
        liquidationPrice: 0.2,
        stopLoss: 0.24,
        takeProfit: 0.28,
        stopLossVerified: true,
        takeProfitVerified: true,
        lastAdjustmentAtMs: 1000,
      },
    ],
    "TESTNET"
  );
  await vault1.saveTrackedPositions(
    uid,
    [
      {
        key: "BTCUSDT_SHORT",
        symbol: "BTCUSDT",
        positionSide: "SHORT",
        leverage: 3,
        mode: "LIVE",
        environment: "MAINNET",
        origin: "MANUAL",
        openedAtMs: 2000,
        entryPrice: 95000,
        lastMarkPrice: 94500,
        quantity: 0.002,
        notionalUsdt: 190,
        initialMarginUsdt: 63.3,
        lastUnrealizedPnlUsdt: 1.0,
        liquidationPrice: 120000,
        stopLoss: 97000,
        takeProfit: 91000,
        stopLossVerified: true,
        takeProfitVerified: true,
        lastAdjustmentAtMs: 2000,
      },
    ],
    "MAINNET"
  );

  // Deduplicate notifications sharing same eventId
  const n1 = buildTradeNotification({
    eventId: "dup_evt_1",
    eventType: "AI_TRADE_OPENED",
    category: "AI",
    title: "AI Trade Opened",
    symbol: "TRXUSDT",
    environment: "TESTNET",
    positionKey: "TESTNET_TRXUSDT_LONG",
    origin: "AI",
    positionSide: "LONG",
    entryPrice: 0.25,
    quantity: 40,
    leverage: 5,
    stopLoss: 0.24,
    takeProfit: 0.28,
    currentPnlUsdt: 0.4,
    tradeStatus: "OPEN",
    createdAtMs: 1000,
  });
  await vault1.pushNotification(uid, n1);
  await vault1.pushNotification(uid, n1);

  // Simulate Worker cold restart with new FreePlanStorageVault backed by persisted KV
  const vaultAfterRestart = new FreePlanStorageVault(env);
  const testnetPositions = await vaultAfterRestart.getTrackedPositions(uid, "TESTNET");
  const mainnetPositions = await vaultAfterRestart.getTrackedPositions(uid, "MAINNET");
  assert.equal(testnetPositions.length, 1);
  assert.equal(testnetPositions[0].symbol, "TRXUSDT");
  assert.equal(mainnetPositions.length, 1);
  assert.equal(mainnetPositions[0].symbol, "BTCUSDT");

  const testnetNotifs = await vaultAfterRestart.getNotifications(uid, "TESTNET");
  assert.equal(testnetNotifs.length, 1);
  assert.equal(testnetNotifs[0].eventId, "dup_evt_1");
  assert.equal((await vaultAfterRestart.getNotifications(uid, "MAINNET")).length, 0);
});






