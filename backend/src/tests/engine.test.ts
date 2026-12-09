import { test } from "node:test";
import assert from "node:assert/strict";
import { encryptCredentialSecret, decryptCredentialSecret, maskApiKey } from "../cryptoVault";
import {
  BinanceSpotClient,
  PUBLIC_MARKET_HOSTS,
  TESTNET_HOSTS,
  signBinanceQuery,
} from "../binanceClient";
import { DeterministicRiskEngine } from "../riskEngine";
import { GeminiAgentClient } from "../geminiAgent";
import { buildTechnicalSnapshot, OHLCVCandle } from "../technicalAnalysis";
import { runWalkForwardBacktest } from "../analyticsEngine";

test("CryptoVault encrypts and decrypts Binance API secrets with AES-256-GCM", () => {
  const master = "nemotrade_master_test_key_32_bytes_min";
  const secret = "binance_secret_example_do_not_leak";
  const blob = encryptCredentialSecret(secret, master);
  assert.notEqual(blob.ciphertext, secret);
  assert.equal(decryptCredentialSecret(blob, master), secret);
  assert.equal(maskApiKey("ABCD12345678WXYZ"), "ABCD****WXYZ");
});

test("BinanceSpotClient HMAC-SHA256 signature matches RFC vector length and determinism", () => {
  const sig1 = signBinanceQuery("symbol=BTCUSDT&side=BUY&timestamp=1700000000000", "test_secret");
  const sig2 = signBinanceQuery("symbol=BTCUSDT&side=BUY&timestamp=1700000000000", "test_secret");
  assert.equal(sig1.length, 64);
  assert.equal(sig1, sig2);
});

test("DeterministicRiskEngine enforces capital cap, R:R ratio, live lock, and emergency halt", () => {
  const engine = new DeterministicRiskEngine();
  const baseConfig = {
    allocatedCapitalUsdt: 1000,
    tradingMode: "PAPER" as const,
    liveModeUnlocked: false,
    maxRiskPerTradePct: 2.0,
    maxDailyLossPct: 5.0,
    maxOpenPositions: 3,
    maxExposurePct: 60.0,
    minRiskRewardRatio: 1.8,
  };
  const runningRuntime = {
    status: "RUNNING" as const,
    allocatedUsedUsdt: 0,
    dailyPnlUsdt: 0,
    openPositionsCount: 0,
    openSymbols: [],
    recentOrderTimestampsMs: {},
  };

  // Valid BUY proposal passes
  const good = engine.validateProposal(
    {
      action: "BUY",
      symbol: "BTCUSDT",
      confidence: 0.84,
      entryPrice: 95000,
      stopLoss: 93000,
      takeProfit: 99500,
      positionFraction: 0.25,
      technicalSummary: "EMA9 > EMA21, RSI 58",
      reasoning: "Trend continuation breakout",
      rejectedPairs: [],
    },
    baseConfig,
    runningRuntime
  );
  assert.equal(good.approved, true);
  assert.ok(good.computedOrderNotionalUsdt <= 600);
  assert.ok(good.riskRewardRatio >= 1.8);

  // Emergency stop blocks orders immediately
  const halted = engine.validateProposal(
    {
      action: "BUY",
      symbol: "BTCUSDT",
      confidence: 0.95,
      entryPrice: 95000,
      stopLoss: 93000,
      takeProfit: 99500,
      positionFraction: 0.25,
      technicalSummary: "EMA9 > EMA21",
      reasoning: "Test",
      rejectedPairs: [],
    },
    baseConfig,
    { ...runningRuntime, status: "EMERGENCY_HALT" }
  );
  assert.equal(halted.approved, false);

  // Live mode blocked when liveModeUnlocked is false
  const lockedLive = engine.validateProposal(
    {
      action: "BUY",
      symbol: "ETHUSDT",
      confidence: 0.9,
      entryPrice: 3200,
      stopLoss: 3100,
      takeProfit: 3500,
      positionFraction: 0.2,
      technicalSummary: "Strong trend",
      reasoning: "Test",
      rejectedPairs: [],
    },
    { ...baseConfig, tradingMode: "LIVE", liveModeUnlocked: false },
    runningRuntime
  );
  assert.equal(lockedLive.approved, false);
});

test("TechnicalAnalysis & Walk-Forward Backtest compute valid metrics on synthetic series", () => {
  const candles: OHLCVCandle[] = [];
  let price = 100;
  for (let i = 0; i < 160; i++) {
    const delta = Math.sin(i / 6) * 2.2 + 0.18;
    const open = price;
    const close = Math.max(10, price + delta);
    candles.push({
      openTime: 1700000000000 + i * 3600_000,
      open,
      high: Math.max(open, close) + 1.1,
      low: Math.min(open, close) - 1.1,
      close,
      volume: 1000 + (i % 10) * 150,
      closeTime: 1700003600000 + i * 3600_000,
    });
    price = close;
  }

  const snap = buildTechnicalSnapshot("SOLUSDT", candles, 2.5, 50_000_000);
  assert.ok(snap.rsi14 >= 0 && snap.rsi14 <= 100);
  assert.ok(snap.atr14 > 0);

  const bt = runWalkForwardBacktest(candles, {
    strategyName: "EMA Cross Test",
    symbol: "SOLUSDT",
    timeframe: "1h",
    fastEma: 9,
    slowEma: 21,
    rsiBuyMax: 68,
    stopLossPct: 2.0,
    takeProfitPct: 4.5,
  });
  assert.equal(bt.symbol, "SOLUSDT");
  assert.ok(bt.tradesCount >= 0);
});

test("BinanceSpotClient prioritizes data-api.binance.vision & testnet.binance.vision and fails over on HTTP 451", async () => {
  const client = new BinanceSpotClient();
  assert.equal(client.getMarketHosts("MAINNET")[0], "https://data-api.binance.vision");
  assert.equal(PUBLIC_MARKET_HOSTS[0], "https://data-api.binance.vision");
  assert.equal(client.getTradingHosts("TESTNET")[0], TESTNET_HOSTS[0]);

  const origFetch = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = (async () => {
    calls += 1;
    if (calls === 1) {
      return new Response(JSON.stringify({ code: 0, msg: "Service unavailable from a restricted location" }), {
        status: 451,
        headers: { "content-type": "application/json" },
      });
    }
    return new Response(
      JSON.stringify([
        {
          symbol: "BTCUSDT",
          lastPrice: "98500.0",
          priceChangePercent: "1.5",
          quoteVolume: "1000000",
          highPrice: "99000.0",
          lowPrice: "97000.0",
        },
      ]),
      { status: 200, headers: { "content-type": "application/json" } }
    );
  }) as typeof fetch;

  try {
    const tickers = await client.get24hTickers(["BTCUSDT"], "MAINNET");
    assert.equal(calls, 2);
    assert.equal(tickers[0].symbol, "BTCUSDT");
    assert.equal(tickers[0].lastPrice, 98500);
  } finally {
    globalThis.fetch = origFetch;
  }
});

test("GeminiAgentClient sanitizes legacy models, validates structured decisions, and fails over on HTTP 429", async () => {
  assert.equal(
    GeminiAgentClient.sanitizeSupportedModel("nvidia/llama-3.1-nemotron-ultra-253b-v1"),
    "gemini-4-hydrogen"
  );
  assert.equal(
    GeminiAgentClient.sanitizeSupportedModel("gemini-3.5-flash-lite"),
    "gemini-3.5-flash-lite"
  );

  const agent = new GeminiAgentClient(
    "test-server-key",
    "https://generativelanguage.googleapis.com/v1beta",
    "gemini-4-hydrogen"
  );

  const parsed = agent.extractAndValidateJson(
    '{"action":"NO_TRADE","symbol":"BTCUSDT","confidence":0.42,"entryPrice":96000,"stopLoss":94000,"takeProfit":99000,"positionFraction":0,"technicalSummary":"Neutral RSI 50","reasoning":"Insufficient risk/reward","rejectedPairs":["ETHUSDT"]}'
  );
  assert.equal(parsed.action, "NO_TRADE");
  assert.equal(parsed.rejectedPairs[0], "ETHUSDT");

  const origFetch = globalThis.fetch;
  const calledUrls: string[] = [];
  globalThis.fetch = (async (input: RequestInfo | URL) => {
    const url = String(input);
    calledUrls.push(url);
    if (calledUrls.length === 1) {
      return new Response("Quota exceeded", { status: 429 });
    }
    return new Response(
      JSON.stringify({
        candidates: [
          {
            content: {
              parts: [{ text: '{"status":"ready"}' }],
            },
          },
        ],
      }),
      { status: 200, headers: { "content-type": "application/json" } }
    );
  }) as typeof fetch;

  try {
    const check = await agent.testConnectivity();
    assert.equal(check.ok, true);
    assert.equal(calledUrls.length, 2);
    assert.ok(calledUrls[0].includes("gemini-4-hydrogen"));
    assert.ok(calledUrls[1].includes("gemini-3.5-flash-lite"));
  } finally {
    globalThis.fetch = origFetch;
  }
});
