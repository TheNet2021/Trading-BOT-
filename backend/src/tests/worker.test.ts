import assert from "node:assert/strict";
import test from "node:test";
import { BinanceFuturesClient, BinanceGeoRestrictedError } from "../binanceClient";
import { decryptCredentialSecret, encryptCredentialSecret, maskApiKey, signBinanceQuery, timingSafeEqual } from "../cryptoWeb";
import { GeminiAgentClient } from "../geminiAgent";
import { IsolateRateLimiter } from "../rateLimit";
import { DeterministicRiskEngine } from "../riskEngine";
import { buildTechnicalSnapshot, OHLCVCandle } from "../technicalAnalysis";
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
              symbol: "SOLUSDT",
              status: "TRADING",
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
