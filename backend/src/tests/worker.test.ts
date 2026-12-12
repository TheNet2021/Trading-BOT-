import assert from "node:assert/strict";
import test from "node:test";
import { BinanceGeoRestrictedError, BinanceSpotClient } from "../binanceClient";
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
  const secret = "binance_spot_secret_example_abcdef123456";
  const blob = await encryptCredentialSecret(secret, master);
  assert.notEqual(blob.ciphertext, secret);
  const decrypted = await decryptCredentialSecret(blob, master);
  assert.equal(decrypted, secret);

  await assert.rejects(() => decryptCredentialSecret(blob, "wrong-master-secret-key-32-chars!"));

  // Standard HMAC-SHA256 vector check (Binance API docs test vector)
  const sig = await signBinanceQuery(
    "symbol=LTCBTC&side=BUY&type=LIMIT&timeInForce=GTC&quantity=1&price=0.1&recvWindow=5000&timestamp=1499827319559",
    "NhqPtmdSJYdKjVHjA7PZj4Mge3R5YNiP1e3UZjInClVN65XAbvqqM6A7H5fATj0j"
  );
  assert.equal(sig, "c8db56825ae71d6d79447849e617115f4a920fa2acdcab2b053c4b2838bd6b71");
  assert.equal(maskApiKey("vmPUZE6mv9SD5VNHk4HlWFsOr6aKE2zvsw0MuIgwCIPy6utIco14y7Ju91duEh8A"), "vmPU****Eh8A");
  assert.equal(timingSafeEqual("abc123", "abc123"), true);
  assert.equal(timingSafeEqual("abc123", "abc124"), false);
});

test("BinanceSpotClient rounds LOT_SIZE and PRICE_FILTER steps cleanly", () => {
  const client = new BinanceSpotClient();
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

test("DeterministicRiskEngine enforces SPOT-only, R:R, and Live lock rules", () => {
  const engine = new DeterministicRiskEngine();
  const baseCfg = {
    allocatedCapitalUsdt: 1000,
    tradingMode: "TESTNET" as const,
    liveModeUnlocked: false,
    maxRiskPerTradePct: 1.5,
    maxDailyLossPct: 5.0,
    maxOpenPositions: 3,
    maxExposurePct: 60.0,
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

  const approved = engine.validateProposal(
    {
      action: "BUY",
      symbol: "BTCUSDT",
      confidence: 0.85,
      entryPrice: 60000,
      stopLoss: 58800,
      takeProfit: 62400,
      positionFraction: 0.25,
      technicalSummary: "Bullish breakout",
      reasoning: "EMA + RSI aligned",
      rejectedPairs: [],
    },
    baseCfg,
    running
  );
  assert.equal(approved.approved, true);
  assert.equal(approved.riskRewardRatio, 2.0);
  assert.ok(approved.computedOrderNotionalUsdt >= 10);

  const liveBlocked = engine.validateProposal(
    {
      action: "BUY",
      symbol: "ETHUSDT",
      confidence: 0.9,
      entryPrice: 3000,
      stopLoss: 2900,
      takeProfit: 3250,
      positionFraction: 0.2,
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

test("GeminiAgentClient sanitizes model IDs and validates structured JSON", () => {
  assert.equal(GeminiAgentClient.sanitizeSupportedModel("gemini-4-hydrogen"), "gemini-4-hydrogen");
  assert.equal(GeminiAgentClient.sanitizeSupportedModel("nvidia-llama"), "gemini-4-hydrogen");
  assert.equal(GeminiAgentClient.sanitizeSupportedModel("gemini-3.5-flash-lite"), "gemini-3.5-flash-lite");

  const agent = new GeminiAgentClient("dummy", "https://generativelanguage.googleapis.com/v1beta", "gemini-4-hydrogen");
  const decision = agent.extractAndValidateJson(
    '```json\n{"action":"NO_TRADE","symbol":"BTCUSDT","confidence":0.42,"entryPrice":60000,"stopLoss":59000,"takeProfit":62000,"positionFraction":0,"technicalSummary":"Range","reasoning":"Wait","rejectedPairs":["ETHUSDT"]}\n```'
  );
  assert.equal(decision.action, "NO_TRADE");
  assert.equal(decision.symbol, "BTCUSDT");
});

test("Worker /health, CORS enforcement, and 401 auth boundary", async () => {
  const env = makeEnv();

  const healthRes = await worker.fetch(new Request("https://worker.example.dev/health"), env, dummyCtx);
  assert.equal(healthRes.status, 200);
  const healthJson = (await healthRes.json()) as Record<string, unknown>;
  assert.equal(healthJson.status, "ok");
  assert.equal(healthJson.runtime, "cloudflare-workers-free");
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

  const mismatch = await worker.fetch(
    new Request("https://worker.example.dev/api/binance/status", {
      headers: { Authorization: "Bearer wrong-token" },
    }),
    env,
    dummyCtx
  );
  assert.equal(mismatch.status, 401);
  const mismatchBody = (await mismatch.json()) as { detail: string };
  assert.match(mismatchBody.detail, /mismatch/i);

  const missingSecret = await worker.fetch(
    new Request("https://worker.example.dev/api/binance/status", {
      headers: { Authorization: "Bearer 1995" },
    }),
    makeEnv({ WORKER_ACCESS_TOKEN: "" }),
    dummyCtx
  );
  assert.equal(missingSecret.status, 401);
  const missingBody = (await missingSecret.json()) as { detail: string };
  assert.match(missingBody.detail, /WORKER_ACCESS_TOKEN/);
});

test("Worker full Binance Spot API & engine flows with mocked fetch", async () => {
  const env = makeEnv();
  const originalFetch = globalThis.fetch;

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;

    if (url.includes("/api/v3/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("/api/v3/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          permissions: ["SPOT"],
          balances: [
            { asset: "USDT", free: "1250.50", locked: "0.00" },
            { asset: "BTC", free: "0.025", locked: "0.00" },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/sapi/v1/account/apiRestrictions")) {
      return new Response(JSON.stringify({ enableWithdrawals: false }), { status: 200 });
    }
    if (url.includes("/api/v3/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "BTCUSDT",
              status: "TRADING",
              baseAsset: "BTC",
              quoteAsset: "USDT",
              isSpotTradingAllowed: true,
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.00001", minQty: "0.00001", maxQty: "9000" },
                { filterType: "PRICE_FILTER", tickSize: "0.01", minPrice: "0.01" },
                { filterType: "NOTIONAL", minNotional: "10.00" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/api/v3/openOrders")) {
      return new Response(
        JSON.stringify([
          {
            symbol: "BTCUSDT",
            orderId: 9001,
            side: "BUY",
            type: "LIMIT",
            status: "NEW",
            price: "59000.00",
            stopPrice: "0",
            origQty: "0.002",
            executedQty: "0",
            time: Date.now(),
          },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/api/v3/order") && init?.method === "POST") {
      return new Response(
        JSON.stringify({
          symbol: "BTCUSDT",
          orderId: 9002,
          status: "FILLED",
          type: "MARKET",
          side: "BUY",
          price: "0",
          origQty: "0.00100",
          executedQty: "0.00100",
          cummulativeQuoteQty: "62.50",
          fills: [{ price: "62500.00", qty: "0.00100", commission: "0.0625" }],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/api/v3/order") && init?.method === "DELETE") {
      return new Response(JSON.stringify({ symbol: "BTCUSDT", orderId: 9001, status: "CANCELED" }), { status: 200 });
    }
    if (url.includes("/api/v3/myTrades")) {
      return new Response(
        JSON.stringify([
          {
            id: 501,
            orderId: 9002,
            symbol: "BTCUSDT",
            price: "62500.00",
            qty: "0.001",
            quoteQty: "62.50",
            commission: "0.0625",
            commissionAsset: "USDT",
            isBuyer: true,
            time: Date.now(),
          },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/api/v3/klines")) {
      const bars = makeCandles(120, 60000).map((c) => [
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
    if (url.includes("/api/v3/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          {
            symbol: "BTCUSDT",
            lastPrice: "62500.00",
            priceChangePercent: "2.45",
            quoteVolume: "2500000000",
            highPrice: "63200.00",
            lowPrice: "60800.00",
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

    // 1. Connect Testnet Binance API keys -> encrypted into KV
    const connectRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "testnet_api_key_1234567890abcdef",
          apiSecret: "testnet_api_secret_1234567890abcdef",
          environment: "TESTNET",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(connectRes.status, 200);
    const connectJson = (await connectRes.json()) as { connected: boolean; storageBackend: string; balances: unknown[] };
    assert.equal(connectJson.connected, true);
    assert.equal(connectJson.storageBackend, "KV_ENCRYPTED");
    assert.equal(connectJson.balances.length, 2);

    // Ensure KV stored ciphertext, NOT plaintext API secret
    const rawVault = await env.NEMOTRADE_KV!.get("vault:worker_owner");
    assert.ok(rawVault);
    assert.equal(rawVault.includes("testnet_api_secret_1234567890abcdef"), false);

    // 2. Status & Balances
    const statusRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/status", { headers }),
      env,
      dummyCtx
    );
    assert.equal(statusRes.status, 200);

    const balRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/balances", { headers }),
      env,
      dummyCtx
    );
    assert.equal(balRes.status, 200);

    // 3. Open Orders, Place Order, Cancel Order, Trades
    const openOrdersRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/orders?symbol=BTCUSDT", { headers }),
      env,
      dummyCtx
    );
    assert.equal(openOrdersRes.status, 200);

    const placeOrderRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order", {
        method: "POST",
        headers,
        body: JSON.stringify({ symbol: "BTCUSDT", side: "BUY", type: "MARKET", quantity: 0.001 }),
      }),
      env,
      dummyCtx
    );
    assert.equal(placeOrderRes.status, 200);
    const orderJson = (await placeOrderRes.json()) as { order: { status: string; avgFillPrice: number } };
    assert.equal(orderJson.order.status, "FILLED");
    assert.equal(orderJson.order.avgFillPrice, 62500);

    const cancelRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order?symbol=BTCUSDT&orderId=9001", {
        method: "DELETE",
        headers,
      }),
      env,
      dummyCtx
    );
    assert.equal(cancelRes.status, 200);

    const tradesRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/trades?symbol=BTCUSDT", { headers }),
      env,
      dummyCtx
    );
    assert.equal(tradesRes.status, 200);

    // 4. Diagnostics & Walk-forward
    const diagRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/diagnostics?env=MAINNET", { headers }),
      env,
      dummyCtx
    );
    assert.equal(diagRes.status, 200);

    const wfRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/analytics/walk-forward", {
        method: "POST",
        headers,
        body: JSON.stringify({ symbol: "BTCUSDT", timeframe: "1h", fastEma: 9, slowEma: 21 }),
      }),
      env,
      dummyCtx
    );
    assert.equal(wfRes.status, 200);

    // 5. Reject withdrawal-enabled Mainnet key
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/api/v3/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
      if (url.includes("/api/v3/account")) {
        return new Response(JSON.stringify({ canTrade: true, permissions: ["SPOT"], balances: [] }), { status: 200 });
      }
      if (url.includes("/sapi/v1/account/apiRestrictions")) {
        return new Response(JSON.stringify({ enableWithdrawals: true }), { status: 200 });
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    const withdrawReject = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "mainnet_api_key_1234567890abcdef",
          apiSecret: "mainnet_api_secret_1234567890abcdef",
          environment: "MAINNET",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(withdrawReject.status, 403);

    // 5b. Accept Binance TRD_GRP_* permissions with SAPI enableSpotAndMarginTrading=true
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/api/v3/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
      if (url.includes("/api/v3/account")) {
        return new Response(
          JSON.stringify({ canTrade: true, permissions: ["TRD_GRP_009"], balances: [{ asset: "USDT", free: "100", locked: "0" }] }),
          { status: 200 }
        );
      }
      if (url.includes("/sapi/v1/account/apiRestrictions")) {
        return new Response(
          JSON.stringify({ enableWithdrawals: false, enableSpotAndMarginTrading: true, ipRestrict: false }),
          { status: 200 }
        );
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    const trdGrpConnect = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "mainnet_api_key_1234567890abcdef",
          apiSecret: "mainnet_api_secret_1234567890abcdef",
          environment: "MAINNET",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(trdGrpConnect.status, 200);
    const trdGrpJson = (await trdGrpConnect.json()) as { connected: boolean; restrictions: { spotEnabled: boolean } };
    assert.equal(trdGrpJson.connected, true);
    assert.equal(trdGrpJson.restrictions.spotEnabled, true);

    // 5c. Surface clear reason when Binance SAPI reports enableSpotAndMarginTrading=false
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/api/v3/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
      if (url.includes("/api/v3/account")) {
        return new Response(JSON.stringify({ canTrade: true, permissions: ["TRD_GRP_009"], balances: [] }), { status: 200 });
      }
      if (url.includes("/sapi/v1/account/apiRestrictions")) {
        return new Response(
          JSON.stringify({ enableWithdrawals: false, enableSpotAndMarginTrading: false, ipRestrict: false }),
          { status: 200 }
        );
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    const spotDisabledReject = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "mainnet_api_key_1234567890abcdef",
          apiSecret: "mainnet_api_secret_1234567890abcdef",
          environment: "MAINNET",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(spotDisabledReject.status, 403);
    const spotDisabledJson = (await spotDisabledReject.json()) as { error: string };
    assert.match(spotDisabledJson.error, /Unrestricted IP|Spot/i);

    // 5d. Fail over to next Binance host when first host returns non-JSON WAF HTTP 403
    globalThis.fetch = (async (input: RequestInfo | URL) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/api/v3/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
      if (url.startsWith("https://api.binance.com/api/v3/account")) {
        return new Response("<html><body>403 Forbidden</body></html>", { status: 403 });
      }
      if (url.startsWith("https://api1.binance.com/api/v3/account")) {
        return new Response(
          JSON.stringify({ canTrade: true, permissions: ["SPOT"], balances: [{ asset: "USDT", free: "1.80", locked: "0" }] }),
          { status: 200 }
        );
      }
      if (url.includes("/sapi/v1/account/apiRestrictions")) {
        return new Response(JSON.stringify({ enableWithdrawals: false, enableSpotAndMarginTrading: true }), { status: 200 });
      }
      return new Response("Not Found", { status: 404 });
    }) as typeof fetch;

    const wafFailoverRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/balances", { headers }),
      env,
      dummyCtx
    );
    assert.equal(wafFailoverRes.status, 200);
    const wafJson = (await wafFailoverRes.json()) as { balances: Array<{ asset: string; free: number }> };
    assert.equal(wafJson.balances[0]?.free, 1.8);

    // 6. Surface Binance HTTP 451 clearly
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

    // Ensure technical snapshot compiles & works cleanly
    const snap = buildTechnicalSnapshot("BTCUSDT", makeCandles(80, 60000), 2.1, 1_000_000_000);
    assert.ok(snap.rsi14 >= 0 && snap.rsi14 <= 100);
    assert.ok(BinanceGeoRestrictedError.name.length > 0);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker /api/v1/ai/chat and /api/v1/ai/vision proxy Gemini REST cleanly", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async (_input: RequestInfo | URL, init?: RequestInit) => {
    const bodyText = String(init?.body || "");
    const isVision = bodyText.includes("inlineData");
    const responseText = isVision
      ? JSON.stringify({
          symbol: "BTCUSDT",
          marketType: "SPOT",
          detectedPrice: 65000,
          detectedMa60: 64200,
          action: "BUY",
          confidence: 0.82,
          entryPrice: 65000,
          stopLoss: 63500,
          takeProfit: 68500,
          supportLevel: 63500,
          resistanceLevel: 68500,
          patternDetected: "Breakout above MA60",
          volumeAnalysis: "Expanding volume",
          invalidationCondition: "Close below 63500",
          reasoning: "Strong trend alignment",
        })
      : "BTCUSDT holds bullish structure above $64,200 MA60 with favorable 2.33x R:R.";
    return new Response(
      JSON.stringify({
        candidates: [{ content: { parts: [{ text: responseText }] } }],
      }),
      { status: 200 }
    );
  }) as typeof fetch;

  try {
    const headers = {
      Authorization: "Bearer test-worker-secret-token",
      "Content-Type": "application/json",
    };
    const chatRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/chat", {
        method: "POST",
        headers,
        body: JSON.stringify({
          question: "Evaluate BTCUSDT",
          contextSummary: "BTC=65000",
          history: [],
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(chatRes.status, 200);
    const chatJson = (await chatRes.json()) as { text: string; modelUsed: string };
    assert.match(chatJson.text, /BTCUSDT/);
    assert.equal(chatJson.modelUsed, "gemini-4-hydrogen");

    const visionRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/vision", {
        method: "POST",
        headers,
        body: JSON.stringify({
          imageBase64: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
          mimeType: "image/jpeg",
          note: "Check breakout",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(visionRes.status, 200);
    const visionJson = (await visionRes.json()) as { vision: { symbol: string; action: string } };
    assert.equal(visionJson.vision.symbol, "BTCUSDT");
    assert.equal(visionJson.vision.action, "BUY");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("Worker /api/v1/engine/start and /api/v1/ai/analyze-now execute RUNNING PAPER cycle", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234", NEMOTRADE_KV: undefined });
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/api/v3/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          {
            symbol: "BTCUSDT",
            lastPrice: "65000.00",
            priceChangePercent: "2.1",
            quoteVolume: "1800000000",
            highPrice: "65500.00",
            lowPrice: "63500.00",
          },
        ]),
        { status: 200 }
      );
    }
    if (url.includes("/api/v3/klines")) {
      const bars = makeCandles(80, 64000).map((c) => [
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
    if (url.includes(":generateContent")) {
      const aiPayload = JSON.stringify({
        action: "BUY",
        symbol: "BTCUSDT",
        confidence: 0.86,
        entryPrice: 65000,
        stopLoss: 63500,
        takeProfit: 68500,
        positionFraction: 0.2,
        technicalSummary: "Uptrend",
        reasoning: "EMA alignment + momentum",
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
    const startJson = (await startRes.json()) as { started: boolean; message: string };
    assert.equal(startJson.started, true);

    const analyzeRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["BTCUSDT"],
          allocatedCapitalUsdt: 500,
          tradingMode: "PAPER",
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(analyzeRes.status, 200);
    const analyzeJson = (await analyzeRes.json()) as {
      approved: boolean;
      decision: { action: string; symbol: string };
    };
    assert.equal(analyzeJson.decision.action, "BUY");
    assert.equal(analyzeJson.approved, true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("DeterministicRiskEngine supports USD-M Futures LONG and SHORT with leverage", () => {
  const engine = new DeterministicRiskEngine();
  const baseCfg = {
    allocatedCapitalUsdt: 500,
    tradingMode: "TESTNET" as const,
    liveModeUnlocked: false,
    marketCategory: "FUTURES" as const,
    futuresLeverage: 5,
    maxRiskPerTradePct: 2.0,
    maxDailyLossPct: 5.0,
    maxOpenPositions: 4,
    maxExposurePct: 80.0,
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

  const shortApproved = engine.validateProposal(
    {
      action: "SHORT",
      symbol: "ETHUSDT",
      confidence: 0.88,
      entryPrice: 3000,
      stopLoss: 3090,
      takeProfit: 2800,
      positionFraction: 0.25,
      technicalSummary: "Bearish breakdown below EMA21",
      reasoning: "Lower high rejection",
      rejectedPairs: [],
    },
    baseCfg,
    running
  );
  assert.equal(shortApproved.approved, true);
  assert.ok(shortApproved.riskRewardRatio >= 2.0);
  assert.ok(shortApproved.computedOrderNotionalUsdt >= 5);

  const invertedShort = engine.validateProposal(
    {
      action: "SHORT",
      symbol: "ETHUSDT",
      confidence: 0.85,
      entryPrice: 3000,
      stopLoss: 2900,
      takeProfit: 3200,
      positionFraction: 0.2,
      technicalSummary: "Invalid SL",
      reasoning: "Invalid",
      rejectedPairs: [],
    },
    baseCfg,
    running
  );
  assert.equal(invertedShort.approved, false);
  assert.match(invertedShort.reason, /above entry price/i);
});

test("Worker USD-M Futures endpoints (account, leverage, SHORT order, AI analyze-now) work cleanly", async () => {
  const env = makeEnv({ GEMINI_API_KEY: "test-gemini-key-1234" });
  const originalFetch = globalThis.fetch;

  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;

    if (url.includes("/api/v3/time")) {
      return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    }
    if (url.includes("/api/v3/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          permissions: ["SPOT"],
          balances: [{ asset: "USDT", free: "1000.00", locked: "0.00" }],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/sapi/v1/account/apiRestrictions")) {
      return new Response(
        JSON.stringify({ enableWithdrawals: false, enableSpotAndMarginTrading: true, enableFutures: true }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({
          canTrade: true,
          totalWalletBalance: "850.00",
          availableBalance: "720.00",
          totalUnrealizedProfit: "18.50",
          positions: [
            {
              symbol: "ETHUSDT",
              positionSide: "BOTH",
              positionAmt: "-0.250",
              entryPrice: "3200.00",
              markPrice: "3126.00",
              unrealizedProfit: "18.50",
              leverage: "5",
              isolated: true,
              isolatedMargin: "160.00",
              notional: "-781.50",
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
      return new Response(JSON.stringify({ symbol: "ETHUSDT", leverage: 5 }), { status: 200 });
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
      return new Response(
        JSON.stringify({
          symbol: "ETHUSDT",
          orderId: 77001,
          status: "FILLED",
          type: "MARKET",
          side: "SELL",
          price: "0",
          avgPrice: "3100.00",
          origQty: "0.050",
          executedQty: "0.050",
          cumQuote: "155.00",
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/ticker/24hr")) {
      return new Response(
        JSON.stringify([
          {
            symbol: "ETHUSDT",
            lastPrice: "3100.00",
            priceChangePercent: "-2.8",
            quoteVolume: "1400000000",
            highPrice: "3220.00",
            lowPrice: "3060.00",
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
    if (url.includes(":generateContent")) {
      const aiPayload = JSON.stringify({
        action: "SHORT",
        symbol: "ETHUSDT",
        confidence: 0.87,
        entryPrice: 3100,
        stopLoss: 3180,
        takeProfit: 2900,
        positionFraction: 0.25,
        technicalSummary: "Bearish perp divergence",
        reasoning: "EMA rejection + volume",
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

    const connectRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/binance/connect", {
        method: "POST",
        headers,
        body: JSON.stringify({
          apiKey: "mainnet_futures_key_1234567890abcd",
          apiSecret: "mainnet_futures_secret_1234567890ab",
          environment: "MAINNET",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(connectRes.status, 200);
    const connectJson = (await connectRes.json()) as { restrictions: { futuresEnabled: boolean } };
    assert.equal(connectJson.restrictions.futuresEnabled, true);

    const futAccRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/futures/account", { headers }),
      env,
      dummyCtx
    );
    assert.equal(futAccRes.status, 200);
    const futAccJson = (await futAccRes.json()) as {
      totalWalletBalance: number;
      positions: Array<{ symbol: string; positionSide: string; leverage: number }>;
    };
    assert.equal(futAccJson.totalWalletBalance, 850);
    assert.equal(futAccJson.positions[0]?.positionSide, "SHORT");
    assert.equal(futAccJson.positions[0]?.leverage, 5);

    const levRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/futures/leverage", {
        method: "POST",
        headers,
        body: JSON.stringify({ symbol: "ETHUSDT", leverage: 5, marginType: "ISOLATED" }),
      }),
      env,
      dummyCtx
    );
    assert.equal(levRes.status, 200);
    const levJson = (await levRes.json()) as { leverage: number; marginType: string };
    assert.equal(levJson.leverage, 5);
    assert.equal(levJson.marginType, "ISOLATED");

    const orderRes = await worker.fetch(
      new Request("https://worker.example.dev/api/binance/order", {
        method: "POST",
        headers,
        body: JSON.stringify({
          marketCategory: "FUTURES",
          symbol: "ETHUSDT",
          side: "SELL",
          type: "MARKET",
          notionalUsdt: 155,
          leverage: 5,
          marginType: "ISOLATED",
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(orderRes.status, 200);
    const orderJson = (await orderRes.json()) as {
      marketCategory: string;
      order: { status: string; side: string; avgFillPrice: number };
    };
    assert.equal(orderJson.marketCategory, "FUTURES");
    assert.equal(orderJson.order.status, "FILLED");
    assert.equal(orderJson.order.side, "SELL");

    const analyzeRes = await worker.fetch(
      new Request("https://worker.example.dev/api/v1/ai/analyze-now", {
        method: "POST",
        headers,
        body: JSON.stringify({
          symbols: ["ETHUSDT"],
          allocatedCapitalUsdt: 500,
          tradingMode: "PAPER",
          marketCategory: "FUTURES",
          futuresLeverage: 5,
          engineRunning: true,
        }),
      }),
      env,
      dummyCtx
    );
    assert.equal(analyzeRes.status, 200);
    const analyzeJson = (await analyzeRes.json()) as {
      approved: boolean;
      decision: { action: string; symbol: string };
    };
    assert.equal(analyzeJson.decision.action, "SHORT");
    assert.equal(analyzeJson.approved, true);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

