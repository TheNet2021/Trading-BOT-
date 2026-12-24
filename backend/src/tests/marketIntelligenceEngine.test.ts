import assert from "node:assert/strict";
import test from "node:test";
import { BinanceFuturesClient } from "../binanceClient";
import {
  analyzeSpotSymbolMultiTimeframe,
  calibrateConfidenceFromCandles,
  detectMarketSetup,
  filterClosedAndFreshCandles,
  runMarketIntelligenceScan,
  sendCandidateToRiskEngine,
} from "../marketIntelligenceEngine";
import { FreePlanStorageVault } from "../storageVault";
import { OHLCVCandle } from "../technicalAnalysis";
import { MiConfig, MiTimeframe } from "../types";

const BASE_NOW_MS = Date.UTC(2026, 11, 24, 12, 0, 0);

const DEFAULT_CONFIG: MiConfig = {
  maxPairsToScan: 10,
  minQuoteVolume24h: 5_000_000,
  maxSpreadPct: 0.25,
  maxAbsChange24hPct: 35,
  minNetRewardRisk: 1.5,
  minConfidencePct: 58,
  requireStrictBothHtf: true,
  referenceNotionalUsdt: 25,
  makerFeeRate: 0.001,
  takerFeeRate: 0.001,
  slippageRatePerSide: 0.0005,
  dedupWindowMinutes: 60,
  symbolAllowlist: [],
  updatedAtMs: 0,
};

const TF_MS: Record<MiTimeframe, number> = {
  "5m": 5 * 60_000,
  "15m": 15 * 60_000,
  "1h": 60 * 60_000,
  "4h": 4 * 60 * 60_000,
};

function makeUptrendCandles(opts: {
  timeframe: MiTimeframe;
  count: number;
  startPrice?: number;
  stepPct?: number;
  nowMs?: number;
  includeFormingLast?: boolean;
  staleOffsetMs?: number;
  breakoutLastBar?: boolean;
  falseBreakoutLastBar?: boolean;
  volumeSpikeLastBar?: number;
  abnormalVolLastBar?: boolean;
}): OHLCVCandle[] {
  const interval = TF_MS[opts.timeframe];
  const now = opts.nowMs ?? BASE_NOW_MS;
  const start = opts.startPrice ?? 100;
  const stepPct = opts.stepPct ?? 0.003;
  const latestClosedClose = now - 30_000 - (opts.staleOffsetMs ?? 0);
  const candles: OHLCVCandle[] = [];
  let px = start;
  for (let i = 0; i < opts.count; i++) {
    const idxFromEnd = opts.count - 1 - i;
    const closeTime = latestClosedClose - idxFromEnd * interval;
    const openTime = closeTime - interval + 1;
    // gentle wave so RSI stays realistic (not 100) and ATR is non-zero
    const wave = Math.sin(i * 0.7) * 0.0025;
    const open = px;
    const close = open * (1 + stepPct + wave);
    const high = Math.max(open, close) * 1.003;
    const low = Math.min(open, close) * 0.997;
    candles.push({ openTime, open, high, low, close, volume: 1000 + (i % 5) * 80, closeTime });
    px = close;
  }

  const last = candles[candles.length - 1];
  const priorMax = Math.max(...candles.slice(-25, -1).map((c) => c.high));
  if (opts.breakoutLastBar) {
    last.open = priorMax * 0.997;
    last.close = priorMax * 1.006;
    last.high = priorMax * 1.007;
    last.low = priorMax * 0.996;
    last.volume = 1800;
  }
  if (opts.falseBreakoutLastBar) {
    last.open = priorMax * 0.996;
    last.close = priorMax * 0.997;
    last.high = priorMax * 1.015; // big trap wick above prior resistance
    last.low = priorMax * 0.994;
    last.volume = 2200;
  }
  if (opts.volumeSpikeLastBar) {
    last.volume = 1000 * opts.volumeSpikeLastBar;
  }
  if (opts.abnormalVolLastBar) {
    const mid = last.open;
    last.high = mid * 1.08;
    last.low = mid * 0.92;
  }
  if (opts.includeFormingLast) {
    candles.push({
      openTime: last.closeTime + 1,
      open: last.close,
      high: last.close * 1.02,
      low: last.close * 0.99,
      close: last.close * 1.015,
      volume: 5000,
      closeTime: now + interval - 1, // incomplete candle
    });
  }
  return candles;
}

test("filterClosedAndFreshCandles excludes incomplete forming candles and flags stale history", () => {
  const withForming = makeUptrendCandles({
    timeframe: "15m",
    count: 60,
    includeFormingLast: true,
    nowMs: BASE_NOW_MS,
  });
  const resFresh = filterClosedAndFreshCandles(withForming, "15m", BASE_NOW_MS);
  assert.equal(resFresh.droppedIncompleteCount, 1);
  assert.equal(resFresh.closed.length, 60);
  assert.equal(resFresh.isStale, false);

  const staleCandles = makeUptrendCandles({
    timeframe: "15m",
    count: 60,
    staleOffsetMs: 3 * TF_MS["15m"],
    nowMs: BASE_NOW_MS,
  });
  const resStale = filterClosedAndFreshCandles(staleCandles, "15m", BASE_NOW_MS);
  assert.equal(resStale.isStale, true);
});

test("detectMarketSetup catches FALSE_BREAKOUT bull trap and BREAKOUT cleanly", () => {
  const fakeBars = makeUptrendCandles({
    timeframe: "15m",
    count: 70,
    falseBreakoutLastBar: true,
  });
  const fakeResult = analyzeSpotSymbolMultiTimeframe({
    symbol: "SOLUSDT",
    baseAsset: "SOL",
    quoteVolume24h: 80_000_000,
    change24hPct: 3.1,
    bidPrice: fakeBars[fakeBars.length - 1].close * 0.9998,
    askPrice: fakeBars[fakeBars.length - 1].close * 1.0002,
    candlesByTf: {
      "5m": makeUptrendCandles({ timeframe: "5m", count: 70, startPrice: 90 }),
      "15m": fakeBars,
      "1h": makeUptrendCandles({ timeframe: "1h", count: 70, startPrice: 80 }),
      "4h": makeUptrendCandles({ timeframe: "4h", count: 70, startPrice: 70 }),
    },
    config: DEFAULT_CONFIG,
    recentFingerprints: [],
    nowMs: BASE_NOW_MS,
  });
  assert.equal(fakeResult.setupType, "FALSE_BREAKOUT");
  assert.equal(fakeResult.eligible, false);
  assert.ok(fakeResult.anomalies.includes("FALSE_BREAKOUT_TRAP"));
  assert.ok(fakeResult.rejectionReasons.some((r) => /trap|rejection/i.test(r)));

  const breakBars = makeUptrendCandles({
    timeframe: "15m",
    count: 70,
    breakoutLastBar: true,
  });
  const setupCheck = detectMarketSetup(
    {
      timeframe: "15m",
      closedBarsCount: 70,
      droppedIncompleteCount: 0,
      latestClosedOpenTimeMs: breakBars[69].openTime,
      latestClosedCloseTimeMs: breakBars[69].closeTime,
      dataAgeMs: 1000,
      isStale: false,
      lastClose: breakBars[69].close,
      ema9: breakBars[69].close * 0.99,
      ema21: breakBars[69].close * 0.98,
      ema50: breakBars[69].close * 0.96,
      emaAlignment: "BULL_STACK",
      rsi14: 61,
      macdLine: 0.5,
      macdSignal: 0.3,
      macdHistogram: 0.2,
      atr14: 1.2,
      atrPct: 1.0,
      atrSpikeRatio: 1.1,
      adx14: 28,
      volumeSurgeRatio: 1.65,
      priorSupport: breakBars[60].low,
      priorResistance: Math.max(...breakBars.slice(-25, -1).map((c) => c.high)),
      trendBias: "BULLISH",
      breakoutSignal: "BULL_BREAKOUT",
    },
    breakBars,
    true
  );
  assert.equal(setupCheck.setupType, "BREAKOUT");
  assert.equal(setupCheck.falseBreakoutTrap, false);
});

test("Rejects missing HTF confirmation, abnormal volatility, climax volume, and wide spread", () => {
  const c5 = makeUptrendCandles({ timeframe: "5m", count: 70 });
  const c15 = makeUptrendCandles({
    timeframe: "15m",
    count: 70,
    abnormalVolLastBar: true,
    volumeSpikeLastBar: 5.2,
  });
  const c1h = makeUptrendCandles({ timeframe: "1h", count: 70 });
  const c4hBear = makeUptrendCandles({ timeframe: "4h", count: 70, startPrice: 200, stepPct: -0.005 });

  const lastPx = c15[c15.length - 1].close;
  const opp = analyzeSpotSymbolMultiTimeframe({
    symbol: "ETHUSDT",
    baseAsset: "ETH",
    quoteVolume24h: 120_000_000,
    change24hPct: 2.0,
    bidPrice: lastPx * 0.995, // 0.5%+ spread
    askPrice: lastPx * 1.001,
    candlesByTf: { "5m": c5, "15m": c15, "1h": c1h, "4h": c4hBear },
    config: DEFAULT_CONFIG,
    recentFingerprints: [],
    nowMs: BASE_NOW_MS,
  });

  assert.equal(opp.eligible, false);
  assert.equal(opp.htfConfirmed, false);
  assert.ok(opp.anomalies.includes("ABNORMAL_VOLATILITY"));
  assert.ok(opp.anomalies.includes("CLIMAX_VOLUME"));
  assert.ok(opp.anomalies.includes("WIDE_SPREAD"));
  assert.ok(opp.rejectionReasons.some((r) => /Higher-timeframe/i.test(r)));
  assert.ok(opp.rejectionReasons.some((r) => /Spread/i.test(r)));
  assert.ok(opp.rejectionReasons.some((r) => /Abnormal volatility/i.test(r)));
  assert.ok(opp.rejectionReasons.some((r) => /Climax/i.test(r)));
});

test("Rejects trades when expected net reward/risk after costs falls below minimum", () => {
  const c15 = makeUptrendCandles({ timeframe: "15m", count: 70, breakoutLastBar: true });
  const lastPx = c15[c15.length - 1].close;
  const opp = analyzeSpotSymbolMultiTimeframe({
    symbol: "ADAUSDT",
    baseAsset: "ADA",
    quoteVolume24h: 40_000_000,
    change24hPct: 1.8,
    bidPrice: lastPx * 0.9999,
    askPrice: lastPx * 1.0001,
    candlesByTf: {
      "5m": makeUptrendCandles({ timeframe: "5m", count: 70 }),
      "15m": c15,
      "1h": makeUptrendCandles({ timeframe: "1h", count: 70 }),
      "4h": makeUptrendCandles({ timeframe: "4h", count: 70 }),
    },
    config: {
      ...DEFAULT_CONFIG,
      makerFeeRate: 0.015, // extreme costs to guarantee net R:R rejection
      takerFeeRate: 0.015,
      slippageRatePerSide: 0.01,
    },
    recentFingerprints: [],
    nowMs: BASE_NOW_MS,
  });

  assert.equal(opp.eligible, false);
  assert.ok(opp.tradePlan.totalEstimatedCostUsdt > 0);
  assert.ok(
    opp.rejectionReasons.some((r) => /net PnL non-positive|Net R:R/i.test(r)),
    `Expected cost/RR rejection, got: ${opp.rejectionReasons.join(" | ")}`
  );
});

test("calibrateConfidenceFromCandles computes Brier score, ECE, and empirical bucket hit rates", () => {
  const history = makeUptrendCandles({ timeframe: "15m", count: 180, stepPct: 0.0028 });
  const cal = calibrateConfidenceFromCandles({
    symbol: "BTCUSDT",
    timeframe: "15m",
    candles: history,
    forwardHorizonBars: 14,
    nowMs: BASE_NOW_MS,
  });

  assert.equal(cal.symbol, "BTCUSDT");
  assert.ok(cal.barsEvaluated >= 170);
  assert.ok(cal.totalSignals >= 10, `Expected >=10 signals, got ${cal.totalSignals}`);
  assert.ok(cal.brierScore >= 0 && cal.brierScore <= 1);
  assert.ok(cal.expectedCalibrationErrorPct >= 0 && cal.expectedCalibrationErrorPct <= 100);
  assert.equal(cal.buckets.length, 4);
  assert.equal(cal.isCalibrated, cal.totalSignals >= 10 && cal.brierScore <= 0.28);
});

test("Scanner filters unsuitable pairs, deduplicates signals, NEVER executes orders, and hands off to Risk Engine", async () => {
  let placeOrderCalled = false;
  const vault = new FreePlanStorageVault({});
  vault.getCredentials = async () => ({
    environment: "MAINNET",
    apiKey: "test_key",
    apiSecret: "test_secret",
    source: "MEMORY_EPHEMERAL",
  });

  const c5 = makeUptrendCandles({ timeframe: "5m", count: 70 });
  const c15 = makeUptrendCandles({ timeframe: "15m", count: 70, breakoutLastBar: true });
  const c1h = makeUptrendCandles({ timeframe: "1h", count: 70 });
  const c4h = makeUptrendCandles({ timeframe: "4h", count: 70 });
  const px = c15[c15.length - 1].close;

  const fakeClient = {
    roundStep: (v: number, step: number) => Math.floor(v / step) * step,
    getSpot24hTickers: async () => [
      { symbol: "BTCUSDT", lastPrice: px, quoteVolume: 500_000_000, priceChangePercent: 3.5 },
      { symbol: "USDCUSDT", lastPrice: 1.0, quoteVolume: 900_000_000, priceChangePercent: 0.01 }, // excluded stable
      { symbol: "BTCUPUSDT", lastPrice: 20, quoteVolume: 50_000_000, priceChangePercent: 6.0 }, // excluded leveraged
      { symbol: "ILLIQUSDT", lastPrice: 1.2, quoteVolume: 200_000, priceChangePercent: 1.0 }, // excluded illiquid
      { symbol: "PUMPUSDT", lastPrice: 1.5, quoteVolume: 40_000_000, priceChangePercent: 65.0 }, // excluded extreme move
    ],
    getSpotExchangeInfo: async () => [
      {
        symbol: "BTCUSDT",
        baseAsset: "BTC",
        quoteAsset: "USDT",
        status: "TRADING",
        stepSize: 0.00001,
        minQty: 0.00001,
        maxQty: 100,
        minPrice: 0.01,
        maxPrice: 1_000_000,
        tickSize: 0.01,
        minNotional: 5,
      },
    ],
    getSpotBookTicker: async (symbol: string) => ({
      symbol,
      bidPrice: px * 0.9999,
      askPrice: px * 1.0001,
      bidQty: 50,
      askQty: 50,
    }),
    getSpotKlines: async (_symbol: string, interval: string) => {
      if (interval === "5m") return c5;
      if (interval === "15m") return c15;
      if (interval === "1h") return c1h;
      return c4h;
    },
    getSpotAccount: async () => ({
      canTrade: true,
      makerCommission: 10,
      takerCommission: 10,
      balances: [{ asset: "USDT", free: 200, locked: 0 }],
    }),
    getSpotApiRestrictions: async () => ({
      spotTradingEnabled: true,
      withdrawalsDisabled: true,
    }),
    placeSpotOrder: async () => {
      placeOrderCalled = true;
      throw new Error("FORBIDDEN: scanner must never place orders");
    },
    placeSpotOcoSellOrder: async () => {
      placeOrderCalled = true;
      throw new Error("FORBIDDEN: scanner must never place OCO orders");
    },
  } as unknown as BinanceFuturesClient;

  // Scan 1: Only BTCUSDT passes universe filtering; no orders placed
  const scan1 = await runMarketIntelligenceScan("u_mi", vault, fakeClient, { minConfidencePct: 50 }, BASE_NOW_MS);
  assert.equal(scan1.lastScan?.scannerExecutesOrders, false);
  assert.equal(scan1.lastScan?.universeTotal, 5);
  assert.equal(scan1.lastScan?.deepAnalyzedCount, 1);
  assert.equal(scan1.lastScan?.eligibleCount, 1);
  assert.equal(scan1.lastScan?.bestCandidateSymbol, "BTCUSDT");
  assert.equal(placeOrderCalled, false);

  const bestId = scan1.lastScan!.bestCandidateId!;
  // Hand off to independent Risk Engine — approved or rejected, still ZERO orders placed
  const { handoff } = await sendCandidateToRiskEngine("u_mi", vault, fakeClient, bestId);
  assert.equal(handoff.forwardedTo, "RISK_ENGINE_ONLY_NO_ORDER_EXECUTED");
  assert.equal(handoff.symbol, "BTCUSDT");
  assert.equal(placeOrderCalled, false);

  // Scan 2 on same 15m closed candle: deduplicated!
  const scan2 = await runMarketIntelligenceScan("u_mi", vault, fakeClient, { minConfidencePct: 50 }, BASE_NOW_MS + 60_000);
  assert.equal(scan2.lastScan?.duplicateCount, 1);
  assert.equal(scan2.lastScan?.eligibleCount, 0);
  assert.equal(placeOrderCalled, false);
});
