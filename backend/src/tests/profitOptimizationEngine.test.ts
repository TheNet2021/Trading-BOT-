import assert from "node:assert/strict";
import test from "node:test";
import { BinanceFuturesClient } from "../binanceClient";
import {
  computeBaselineComparison,
  computeCapitalSnapshot,
  computeDailyStatus,
  evaluateIntelligentTrailingStop,
  evaluateProfitOptimization,
  evaluateSymbolLive,
  recordRealizedTrade,
  refreshOpportunityFollowUps,
} from "../profitOptimizationEngine";
import { FreePlanStorageVault } from "../storageVault";
import { OHLCVCandle } from "../technicalAnalysis";
import { StoredProfitOptimizationState } from "../types";

const NOW = Date.UTC(2026, 11, 24, 15, 0, 0);

function makeState(overrides?: Partial<StoredProfitOptimizationState>): StoredProfitOptimizationState {
  return {
    config: {
      capitalReservePct: 0.15,
      baseRiskPct: 0.01,
      minNetRewardRisk: 1.5,
      dailyTargetMinUsdt: 0.1,
      dailyTargetMaxUsdt: 0.2,
      stopAfterSoftTargetReached: true,
      stopAtTargetBand: "MIN",
      maxEntriesPerDay: 2,
      maxSpreadPct: 0.2,
      maxAtrPct: 3.5,
      maxAtrSpikeRatio: 2.2,
      makerFeeRate: 0.001,
      takerFeeRate: 0.001,
      slippageRatePerSide: 0.0005,
      trailingActivateAtR: 1.0,
      trailingAtrMultiplier: 1.5,
      trailingMinLockNetUsdt: 0.01,
      cooldownAfterLossMinutes: 60,
      updatedAtMs: 0,
    },
    startingCapitalBaseUsdt: 4.5,
    closedTrades: [],
    entryTimestampsMs: [],
    rejectedOpportunities: [],
    missedOpportunities: [],
    lastEvaluation: null,
    lastTrailingEvaluation: null,
    lastUpdatedAtMs: 0,
    ...(overrides || {}),
  };
}

/**
 * Generates clean closed uptrending 15m candles ending with a textbook pullback to EMA21
 * and a bullish rejection bounce close above EMA9.
 */
function buildPullbackCandles15m(count: number = 80): OHLCVCandle[] {
  const stepMs = 15 * 60_000;
  const endClose = NOW - 60_000; // 1 min ago, definitely closed
  const startOpen = endClose - count * stepMs;
  const bars: OHLCVCandle[] = [];
  let price = 100.0;

  for (let i = 0; i < count; i++) {
    const openTime = startOpen + i * stepMs;
    const closeTime = openTime + stepMs - 1;
    let open = price;
    let close = price;
    let high = price;
    let low = price;

    if (i < count - 5) {
      // Steady uptrend with mild oscillations (creates clean higher lows & bullish EMAs)
      const wave = Math.sin(i * 0.5) * 0.25;
      close = price + 0.14 + wave * 0.1;
      high = Math.max(open, close) + 0.35;
      low = Math.min(open, close) - 0.32;
    } else if (i < count - 1) {
      // Controlled 4-bar pullback right into EMA21 zone
      close = price - 0.32;
      high = open + 0.12;
      low = close - 0.18;
    } else {
      // Final bullish rejection bounce bar back above EMA9
      open = price;
      low = price - 0.42;
      close = price + 0.65;
      high = close + 0.12;
    }

    bars.push({
      openTime,
      open: Number(open.toFixed(4)),
      high: Number(high.toFixed(4)),
      low: Number(low.toFixed(4)),
      close: Number(close.toFixed(4)),
      volume: 1000 + (i % 5) * 100,
      closeTime,
    });
    price = close;
  }
  return bars;
}

function buildBullish1hCandles(count: number = 60): OHLCVCandle[] {
  const stepMs = 60 * 60_000;
  const endClose = NOW - 60_000;
  const startOpen = endClose - count * stepMs;
  const bars: OHLCVCandle[] = [];
  let price = 95.0;
  for (let i = 0; i < count; i++) {
    const open = price;
    const close = price + 0.22;
    bars.push({
      openTime: startOpen + i * stepMs,
      open: Number(open.toFixed(4)),
      high: Number((close + 0.35).toFixed(4)),
      low: Number((open - 0.25).toFixed(4)),
      close: Number(close.toFixed(4)),
      volume: 5000,
      closeTime: startOpen + (i + 1) * stepMs - 1,
    });
    price = close;
  }
  return bars;
}

test("Confirmed pullback with higher-low structure passes dynamic ATR/S&R stops and NET R:R >= 1.5", () => {
  const candles15m = buildPullbackCandles15m();
  const candles1h = buildBullish1hCandles();
  const lastClose = candles15m[candles15m.length - 1].close;

  const res = evaluateProfitOptimization({
    symbol: "SOLUSDT",
    candles15m,
    candles1h,
    bidPrice: lastClose,
    askPrice: lastClose * 1.0004, // 0.04% tight spread
    state: makeState(),
    liveAvailableUsdt: 4.5,
    nowMs: NOW,
  });

  assert.equal(res.approved, true, `Expected approved, got ${res.rejectionCodes.join(",")}: ${res.reasons.join(" | ")}`);
  assert.equal(res.status, "OPTIMIZED_READY");
  assert.ok(res.structure?.swingHigherLowConfirmed);
  assert.ok(res.structure?.pullbackToValueZone);
  assert.ok(res.structure?.rejectionBounceConfirmed);
  assert.ok(res.stops && res.stops.stopLoss < res.stops.entryPrice && res.stops.takeProfit > res.stops.entryPrice);
  assert.ok(res.economics && res.economics.totalExpectedCostsUsdt > 0);
  assert.ok(res.economics && res.economics.expectedNetProfitUsdt < res.economics.expectedGrossProfitUsdt);
  assert.ok(res.economics && res.economics.netRewardRiskRatio >= 1.5);
  assert.match(res.dailySoftTargetLabel, /0\.10.*0\.20/);
});

test("Rejects unfavorable spread and excessive ATR volatility spikes", () => {
  const candles15m = buildPullbackCandles15m();
  const candles1h = buildBullish1hCandles();
  const lastClose = candles15m[candles15m.length - 1].close;

  // Spike the last 2 bars massively to trigger ATR spike & high ATR%
  candles15m[candles15m.length - 2].high += 12;
  candles15m[candles15m.length - 2].low -= 12;
  candles15m[candles15m.length - 1].high += 15;
  candles15m[candles15m.length - 1].low -= 12;

  const res = evaluateProfitOptimization({
    symbol: "SOLUSDT",
    candles15m,
    candles1h,
    bidPrice: lastClose,
    askPrice: lastClose * 1.006, // 0.60% spread > 0.20% max
    state: makeState(),
    nowMs: NOW,
  });

  assert.equal(res.approved, false);
  assert.equal(res.status, "REJECTED");
  assert.ok(res.rejectionCodes.includes("SPREAD_UNFAVORABLE"));
  assert.ok(res.rejectionCodes.includes("VOLATILITY_EXCESSIVE"));
});

test("Reinvests ONLY realized profits (never unrealized PnL) and enforces capital reserve + anti-martingale", () => {
  const winningState = makeState({
    startingCapitalBaseUsdt: 10.0,
    closedTrades: [
      {
        id: "t1",
        symbol: "BTCUSDT",
        entryPrice: 100,
        exitPrice: 105,
        quantity: 0.1,
        entryFeeUsdt: 0.01,
        exitFeeUsdt: 0.01,
        slippageUsdt: 0.01,
        totalCostsUsdt: 0.03,
        expectedNetProfitUsdt: 0.45,
        realizedGrossPnlUsdt: 0.5,
        realizedNetPnlUsdt: 0.47,
        slippageVarianceUsdt: 0.02,
        exitReason: "TP",
        trailingUsed: false,
        openedAtMs: NOW - 86_400_000,
        closedAtMs: NOW - 80_000_000,
      },
    ],
  });

  // Live available USDT appears inflated by +$50 unrealized gain — MUST be ignored by realizedOnlyEquity cap
  const cap = computeCapitalSnapshot(winningState, 60.47, 50.0);
  assert.equal(cap.realizedOnlyEquityUsdt, 10.47);
  assert.equal(cap.reinvestableRealizedProfitUsdt, 0.47);
  assert.equal(cap.unrealizedReinvestmentBlocked, true);
  assert.equal(cap.reservedCapitalUsdt, Number((10.47 * 0.15).toFixed(4)));
  assert.equal(cap.deployableCapitalUsdt, Number((10.47 * 0.85).toFixed(4)));

  // After a loss: risk budget shrinks with equity (never scales up!) and cooldown blocks immediate re-entry
  const losingState = makeState({
    startingCapitalBaseUsdt: 10.0,
    closedTrades: [
      {
        id: "l1",
        symbol: "SOLUSDT",
        entryPrice: 100,
        exitPrice: 95,
        quantity: 0.2,
        entryFeeUsdt: 0.02,
        exitFeeUsdt: 0.02,
        slippageUsdt: 0.02,
        totalCostsUsdt: 0.06,
        expectedNetProfitUsdt: 0.3,
        realizedGrossPnlUsdt: -1.0,
        realizedNetPnlUsdt: -1.06,
        slippageVarianceUsdt: -1.36,
        exitReason: "SL",
        trailingUsed: false,
        openedAtMs: NOW - 10 * 60_000,
        closedAtMs: NOW - 5 * 60_000,
      },
    ],
  });
  const lossCap = computeCapitalSnapshot(losingState, 8.94, 0);
  assert.equal(lossCap.consecutiveLosses, 1);
  assert.equal(lossCap.lossRecoverySizingBlocked, true);
  assert.ok(lossCap.currentRiskBudgetUsdt < 0.1); // Strictly less than 1% of $10.00!

  const dailyAfterLoss = computeDailyStatus(losingState, NOW);
  assert.equal(dailyAfterLoss.newEntriesAllowed, false);
  assert.ok(dailyAfterLoss.remainingCooldownSeconds > 0);
});

test("Optional soft daily target (0.10 USDT) halts new entries and logs valid setups as MISSED_SKIPPED", () => {
  const candles15m = buildPullbackCandles15m();
  const candles1h = buildBullish1hCandles();
  const lastClose = candles15m[candles15m.length - 1].close;

  const targetHitState = makeState({
    closedTrades: [
      {
        id: "w1",
        symbol: "SOLUSDT",
        entryPrice: 100,
        exitPrice: 103,
        quantity: 0.04,
        entryFeeUsdt: 0.004,
        exitFeeUsdt: 0.004,
        slippageUsdt: 0.002,
        totalCostsUsdt: 0.01,
        expectedNetProfitUsdt: 0.11,
        realizedGrossPnlUsdt: 0.12,
        realizedNetPnlUsdt: 0.11,
        slippageVarianceUsdt: 0,
        exitReason: "TP",
        trailingUsed: false,
        openedAtMs: NOW - 3 * 3600_000,
        closedAtMs: NOW - 2 * 3600_000,
      },
    ],
  });

  const daily = computeDailyStatus(targetHitState, NOW);
  assert.equal(daily.softTargetReached, true);
  assert.equal(daily.mustTradeToHitTarget, false);
  assert.equal(daily.newEntriesAllowed, false);

  const evalRes = evaluateProfitOptimization({
    symbol: "SOLUSDT",
    candles15m,
    candles1h,
    bidPrice: lastClose,
    askPrice: lastClose * 1.0004,
    state: targetHitState,
    nowMs: NOW,
  });

  assert.equal(evalRes.approved, false);
  assert.equal(evalRes.status, "MISSED_SKIPPED");
  assert.ok(evalRes.rejectionCodes.includes("DAILY_SOFT_TARGET_REACHED"));
});

test("Intelligent trailing protection holds before +1.0R net and activates only when locking net profit", () => {
  const cfg = makeState().config;

  // Before +1.0R: must NOT trail prematurely
  const early = evaluateIntelligentTrailingStop({
    symbol: "SOLUSDT",
    entryPrice: 100,
    currentPrice: 101.2, // +1.2% gross on 3% SL -> well below 1.0R net
    peakPrice: 101.2,
    currentStopLoss: 97,
    initialStopLoss: 97,
    quantity: 0.2,
    atr14: 0.8,
    config: cfg,
    nowMs: NOW,
  });
  assert.equal(early.justified, false);
  assert.equal(early.action, "HOLD_INITIAL_SL");
  assert.equal(early.recommendedStopLoss, 97);

  // Well above +1.0R net: activates trailing SL locking positive NET profit after fees + slippage
  const ready = evaluateIntelligentTrailingStop({
    symbol: "SOLUSDT",
    entryPrice: 100,
    currentPrice: 105.0,
    peakPrice: 105.5,
    currentStopLoss: 97,
    initialStopLoss: 97,
    quantity: 0.2,
    atr14: 0.8,
    config: cfg,
    nowMs: NOW,
  });
  assert.equal(ready.justified, true);
  assert.equal(ready.action, "ACTIVATE_TRAILING");
  assert.ok(ready.recommendedStopLoss > 100);
  assert.ok(ready.lockedNetProfitAtNewSlUsdt >= cfg.trailingMinLockNetUsdt);
});

test("Baseline comparison vs no-trade & live follow-up reporting for rejected/missed opportunities", async () => {
  const vault = new FreePlanStorageVault({});
  const client = new BinanceFuturesClient();
  const uid = "po_test_user";

  await recordRealizedTrade(uid, vault, {
    symbol: "SOLUSDT",
    entryPrice: 100,
    exitPrice: 104,
    quantity: 0.05,
    expectedNetProfitUsdt: 0.18,
    closedAtMs: NOW - 3600_000,
    openedAtMs: NOW - 7200_000,
  });
  await recordRealizedTrade(uid, vault, {
    symbol: "ETHUSDT",
    entryPrice: 2000,
    exitPrice: 1980,
    quantity: 0.002,
    expectedNetProfitUsdt: 0.1,
    closedAtMs: NOW - 1800_000,
    openedAtMs: NOW - 3000_000,
  });

  const st = await vault.getProfitOptimizationState(uid);
  const cmp = computeBaselineComparison(st);
  assert.equal(cmp.noTradeBaselinePnlUsdt, 0);
  assert.equal(cmp.totalTrades, 2);
  assert.equal(cmp.winningTrades, 1);
  assert.equal(cmp.losingTrades, 1);
  assert.ok(cmp.totalFeesPaidUsdt > 0);
  assert.ok(cmp.totalSlippagePaidUsdt > 0);
  assert.ok(cmp.maxDrawdownUsdt > 0);
  assert.equal(cmp.verdict, "OUTPERFORMING_NO_TRADE");

  // Stub live client for evaluate + follow-up check
  client.getSpotKlines = async (_sym, tf) => (tf === "1h" ? buildBullish1hCandles() : buildPullbackCandles15m());
  client.getSpotBookTicker = async () => ({
    symbol: "BTCUSDT",
    bidPrice: 105,
    askPrice: 105.9, // wide spread -> REJECTED
    bidQty: 1,
    askQty: 1,
  });
  client.getSpot24hTickers = async () => [
    { symbol: "BTCUSDT", lastPrice: 108.5, quoteVolume: 1_000_000, priceChangePercent: 3.1 },
  ];

  const evalLive = await evaluateSymbolLive(uid, vault, client, "BTCUSDT", 0, NOW);
  assert.equal(evalLive.evaluation.status, "REJECTED");
  assert.equal(evalLive.rejectedOpportunities.length, 1);

  const afterFollowUp = await refreshOpportunityFollowUps(uid, vault, client, NOW + 600_000);
  assert.equal(afterFollowUp.rejectedOpportunities[0].followUpPrice, 108.5);
  assert.ok(afterFollowUp.rejectedOpportunities[0].hypotheticalNetOutcomeUsdt !== null);
});
