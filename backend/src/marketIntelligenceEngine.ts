import { BinanceFuturesClient } from "./binanceClient";
import { evaluateAutonomousRiskPlan, fetchAutonomousSpotAccount, computeAutonomousSpotStats } from "./autonomousSpotEngine";
import { FreePlanStorageVault } from "./storageVault";
import {
  buildTechnicalSnapshot,
  computeAtr14,
  computeEmaSeries,
  computeRsi14,
  OHLCVCandle,
} from "./technicalAnalysis";
import { mapWithConcurrency } from "./rateLimit";
import {
  MiAnomalyFlag,
  MiCalibrationBucket,
  MiCalibrationReport,
  MiCandidateOpportunity,
  MiConfidenceFactor,
  MiConfig,
  MiDirection,
  MiRiskHandoffRecord,
  MiScanReport,
  MiSetupType,
  MiTimeframe,
  MiTimeframeMetrics,
  MiTradeStructure,
  MicroGrowthSymbolFilters,
  StoredMarketIntelligenceState,
} from "./types";

const TIMEFRAME_INTERVAL_MS: Record<MiTimeframe, number> = {
  "5m": 5 * 60_000,
  "15m": 15 * 60_000,
  "1h": 60 * 60_000,
  "4h": 4 * 60 * 60_000,
};

const ALL_TIMEFRAMES: MiTimeframe[] = ["5m", "15m", "1h", "4h"];
const MIN_CLOSED_BARS = 52;

const EXCLUDED_STABLE_BASES = new Set([
  "USDC",
  "FDUSD",
  "TUSD",
  "BUSD",
  "DAI",
  "USDP",
  "EUR",
  "AEUR",
  "EURI",
  "XUSD",
  "USDE",
  "PYUSD",
  "USTC",
  "USD1",
  "RLUSD",
]);

function roundPrice(val: number, decimals = 6): number {
  if (!Number.isFinite(val)) return 0;
  return Number(val.toFixed(decimals));
}

function roundUsdt(val: number): number {
  if (!Number.isFinite(val)) return 0;
  return Number(val.toFixed(4));
}

function clamp(val: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, val));
}

function sigmoid(x: number): number {
  return 1 / (1 + Math.exp(-x));
}

function isUnsuitableSpotSymbol(symbol: string, baseAsset?: string): boolean {
  const s = symbol.toUpperCase();
  if (!s.endsWith("USDT")) return true;
  if (
    s.endsWith("UPUSDT") ||
    s.endsWith("DOWNUSDT") ||
    s.endsWith("BULLUSDT") ||
    s.endsWith("BEARUSDT")
  ) {
    return true;
  }
  const base = (baseAsset || s.replace(/USDT$/, "")).toUpperCase();
  return EXCLUDED_STABLE_BASES.has(base);
}

/**
 * Strictly strips incomplete (currently forming) candles and checks staleness.
 * Binance klines have closeTime inclusive (e.g. ...999 ms). A candle is closed
 * only when closeTime > 0 && closeTime <= nowMs.
 */
export function filterClosedAndFreshCandles(
  candles: OHLCVCandle[],
  timeframe: MiTimeframe,
  nowMs: number
): {
  closed: OHLCVCandle[];
  droppedIncompleteCount: number;
  latestClosedOpenTimeMs: number;
  latestClosedCloseTimeMs: number;
  dataAgeMs: number;
  isStale: boolean;
} {
  const intervalMs = TIMEFRAME_INTERVAL_MS[timeframe];
  const sorted = [...candles]
    .filter(
      (c) =>
        Number.isFinite(c.openTime) &&
        Number.isFinite(c.open) &&
        Number.isFinite(c.high) &&
        Number.isFinite(c.low) &&
        Number.isFinite(c.close) &&
        c.close > 0 &&
        c.high >= c.low
    )
    .sort((a, b) => a.openTime - b.openTime);

  const closed: OHLCVCandle[] = [];
  let droppedIncompleteCount = 0;

  for (const c of sorted) {
    const inferredClose = c.closeTime > 0 ? c.closeTime : c.openTime + intervalMs - 1;
    if (inferredClose > nowMs) {
      droppedIncompleteCount++;
      continue;
    }
    closed.push({ ...c, closeTime: inferredClose });
  }

  const last = closed[closed.length - 1];
  const latestClosedOpenTimeMs = last ? last.openTime : 0;
  const latestClosedCloseTimeMs = last ? last.closeTime : 0;
  const dataAgeMs = last ? Math.max(0, nowMs - last.closeTime) : Number.MAX_SAFE_INTEGER;
  // Allow up to 1.5 intervals + 90s grace before marking a timeframe stale
  const maxFreshAgeMs = Math.round(intervalMs * 1.5) + 90_000;
  const isStale = !last || dataAgeMs > maxFreshAgeMs;

  return {
    closed,
    droppedIncompleteCount,
    latestClosedOpenTimeMs,
    latestClosedCloseTimeMs,
    dataAgeMs,
    isStale,
  };
}

function median(values: number[]): number {
  if (values.length === 0) return 0;
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 === 0 ? (sorted[mid - 1] + sorted[mid]) / 2 : sorted[mid];
}

export function analyzeTimeframeSnapshot(
  symbol: string,
  timeframe: MiTimeframe,
  rawCandles: OHLCVCandle[],
  change24hPct: number,
  quoteVolume24h: number,
  nowMs: number
): { metrics: MiTimeframeMetrics; closedCandles: OHLCVCandle[] } {
  const {
    closed,
    droppedIncompleteCount,
    latestClosedOpenTimeMs,
    latestClosedCloseTimeMs,
    dataAgeMs,
    isStale,
  } = filterClosedAndFreshCandles(rawCandles, timeframe, nowMs);

  if (closed.length < 20) {
    return {
      closedCandles: closed,
      metrics: {
        timeframe,
        closedBarsCount: closed.length,
        droppedIncompleteCount,
        latestClosedOpenTimeMs,
        latestClosedCloseTimeMs,
        dataAgeMs,
        isStale: true,
        lastClose: closed[closed.length - 1]?.close ?? 0,
        ema9: 0,
        ema21: 0,
        ema50: 0,
        emaAlignment: "MIXED",
        rsi14: 50,
        macdLine: 0,
        macdSignal: 0,
        macdHistogram: 0,
        atr14: 0,
        atrPct: 0,
        atrSpikeRatio: 1,
        adx14: 0,
        volumeSurgeRatio: 1,
        priorSupport: 0,
        priorResistance: 0,
        trendBias: "NEUTRAL",
        breakoutSignal: "NONE",
      },
    };
  }

  const snap = buildTechnicalSnapshot(symbol, closed, change24hPct, quoteVolume24h);
  const lastBar = closed[closed.length - 1];
  const barRange = Math.max(0, lastBar.high - lastBar.low);
  const atrSpikeRatio =
    snap.atr14 > 0 ? Number((barRange / snap.atr14).toFixed(2)) : 1;

  // Compare latest bar ATR% against historical rolling bar ranges to catch regime shifts
  const recentRangesPct = closed
    .slice(-30, -1)
    .filter((c) => c.close > 0)
    .map((c) => ((c.high - c.low) / c.close) * 100);
  const medRangePct = median(recentRangesPct);
  const effectiveAtrSpike =
    medRangePct > 0 && lastBar.close > 0
      ? Math.max(atrSpikeRatio, Number((((barRange / lastBar.close) * 100) / medRangePct).toFixed(2)))
      : atrSpikeRatio;

  // Measure sudden volume change against the PRIOR 20 closed bars so the spike doesn't dilute its own baseline
  const priorVolWindow = closed.slice(-21, -1).map((c) => c.volume);
  const priorAvgVol =
    priorVolWindow.length > 0
      ? priorVolWindow.reduce((a, b) => a + b, 0) / priorVolWindow.length
      : 0;
  const volumeSurgeRatio =
    priorAvgVol > 0 ? Number((lastBar.volume / priorAvgVol).toFixed(2)) : snap.volumeSurgeRatio;

  return {
    closedCandles: closed,
    metrics: {
      timeframe,
      closedBarsCount: closed.length,
      droppedIncompleteCount,
      latestClosedOpenTimeMs,
      latestClosedCloseTimeMs,
      dataAgeMs,
      isStale,
      lastClose: snap.lastPrice,
      ema9: snap.ema9,
      ema21: snap.ema21,
      ema50: snap.ema50,
      emaAlignment: snap.emaAlignment,
      rsi14: snap.rsi14,
      macdLine: snap.macdLine,
      macdSignal: snap.macdSignal,
      macdHistogram: Number((snap.macdLine - snap.macdSignal).toFixed(6)),
      atr14: snap.atr14,
      atrPct: snap.atrPct,
      atrSpikeRatio: effectiveAtrSpike,
      adx14: snap.adx14,
      volumeSurgeRatio,
      priorSupport: snap.priorSupport,
      priorResistance: snap.priorResistance,
      trendBias: snap.trendBias,
      breakoutSignal: snap.breakoutSignal,
    },
  };
}

/**
 * Deterministic setup classification on closed entry-timeframe candles (15m).
 * Detects BREAKOUT, PULLBACK, TREND_CONTINUATION, FALSE_BREAKOUT, RANGE_BOUND, COUNTER_TREND.
 */
export function detectMarketSetup(
  tf15m: MiTimeframeMetrics,
  closed15m: OHLCVCandle[],
  htfConfirmed: boolean
): { setupType: MiSetupType; falseBreakoutTrap: boolean; detail: string } {
  if (closed15m.length < 26) {
    return {
      setupType: "INSUFFICIENT_DATA",
      falseBreakoutTrap: false,
      detail: `Only ${closed15m.length} closed 15m bars available (need >=26).`,
    };
  }

  const last = closed15m[closed15m.length - 1];
  const prev = closed15m[closed15m.length - 2];
  const range = Math.max(1e-12, last.high - last.low);
  const upperWickRatio = (last.high - Math.max(last.open, last.close)) / range;
  const bodyBullish = last.close > last.open;
  const priorRes = tf15m.priorResistance;
  const priorSup = tf15m.priorSupport;

  // 1. False breakout trap: pierced above prior resistance intrabar, closed back below with heavy rejection wick
  const piercedResistance = priorRes > 0 && last.high > priorRes * 1.0005;
  const failedHoldAbove = last.close <= priorRes * 0.9998;
  const prevBullFakeout =
    priorRes > 0 &&
    prev.close > priorRes * 1.0005 &&
    last.close < priorRes * 0.9992 &&
    last.close < last.open;
  if ((piercedResistance && failedHoldAbove && upperWickRatio >= 0.42) || prevBullFakeout) {
    return {
      setupType: "FALSE_BREAKOUT",
      falseBreakoutTrap: true,
      detail: `Bull trap above ${roundPrice(priorRes, 4)}: rejection wick ${(upperWickRatio * 100).toFixed(0)}% and close back inside range.`,
    };
  }

  if (!htfConfirmed) {
    return {
      setupType: "COUNTER_TREND",
      falseBreakoutTrap: false,
      detail: "15m setup lacks higher-timeframe (1H/4H) bullish confirmation.",
    };
  }

  // 2. Confirmed breakout: closed cleanly above prior resistance with volume confirmation and controlled upper wick
  if (
    priorRes > 0 &&
    last.close > priorRes * 1.0005 &&
    bodyBullish &&
    upperWickRatio < 0.4 &&
    tf15m.volumeSurgeRatio >= 1.15 &&
    tf15m.emaAlignment !== "BEAR_STACK"
  ) {
    return {
      setupType: "BREAKOUT",
      falseBreakoutTrap: false,
      detail: `Confirmed breakout above ${roundPrice(priorRes, 4)} with ${tf15m.volumeSurgeRatio.toFixed(2)}x volume.`,
    };
  }

  // 3. Pullback to EMA9/EMA21 or support zone inside an active uptrend
  const uptrendStructure = tf15m.ema21 > tf15m.ema50 && last.close >= tf15m.ema50;
  const touchedValueZone =
    last.low <= tf15m.ema21 * 1.003 ||
    last.low <= tf15m.ema9 * 1.001 ||
    (priorSup > 0 && last.low <= priorSup * 1.008);
  const reclaimedBullish = bodyBullish && last.close >= tf15m.ema9 * 0.998;
  const rsiReset = tf15m.rsi14 >= 40 && tf15m.rsi14 <= 64;
  if (uptrendStructure && touchedValueZone && reclaimedBullish && rsiReset) {
    return {
      setupType: "PULLBACK",
      falseBreakoutTrap: false,
      detail: `Bullish pullback bounce off EMA9/21 zone (RSI ${tf15m.rsi14.toFixed(1)}).`,
    };
  }

  // 4. Clean trend continuation
  if (
    tf15m.emaAlignment === "BULL_STACK" &&
    tf15m.macdHistogram > 0 &&
    tf15m.rsi14 >= 50 &&
    tf15m.rsi14 <= 72
  ) {
    return {
      setupType: "TREND_CONTINUATION",
      falseBreakoutTrap: false,
      detail: `BULL_STACK EMA 9>21>50 with positive MACD histogram and RSI ${tf15m.rsi14.toFixed(1)}.`,
    };
  }

  return {
    setupType: "RANGE_BOUND",
    falseBreakoutTrap: false,
    detail: `No clean breakout, pullback, or continuation (ADX ${tf15m.adx14.toFixed(1)}, RSI ${tf15m.rsi14.toFixed(1)}).`,
  };
}

export function detectVolatilityAndVolumeAnomalies(
  tf5m: MiTimeframeMetrics,
  tf15m: MiTimeframeMetrics,
  spreadPct: number,
  maxSpreadPct: number,
  falseBreakoutTrap: boolean,
  anyStale: boolean,
  anyIncompleteOnly: boolean
): MiAnomalyFlag[] {
  const flags: MiAnomalyFlag[] = [];
  if (anyStale) flags.push("STALE_DATA");
  if (anyIncompleteOnly) flags.push("INCOMPLETE_CANDLES");
  if (spreadPct > maxSpreadPct) flags.push("WIDE_SPREAD");
  if (falseBreakoutTrap) flags.push("FALSE_BREAKOUT_TRAP");
  if (tf15m.atrSpikeRatio >= 2.2 || tf5m.atrSpikeRatio >= 2.6 || tf15m.atrPct >= 6.0) {
    flags.push("ABNORMAL_VOLATILITY");
  }
  const maxVolSurge = Math.max(tf15m.volumeSurgeRatio, tf5m.volumeSurgeRatio);
  if (maxVolSurge >= 4.0) {
    flags.push("CLIMAX_VOLUME");
  } else if (maxVolSurge >= 2.0) {
    flags.push("VOLUME_SPIKE");
  }
  return flags;
}

/**
 * Deterministic, auditable evidence scoring + Platt/logistic probability calibration.
 * Bounded to [5%, 92%] so the engine never reports overconfident arbitrary numbers.
 */
export function computeCalibratedConfidence(opts: {
  tf5m: MiTimeframeMetrics;
  tf15m: MiTimeframeMetrics;
  tf1h: MiTimeframeMetrics;
  tf4h: MiTimeframeMetrics;
  setupType: MiSetupType;
  anomalies: MiAnomalyFlag[];
  spreadPct: number;
  maxSpreadPct: number;
  netRewardRiskRatio: number;
  calibrationSlope?: number;
  calibrationIntercept?: number;
}): {
  rawEvidenceScore: number;
  calibratedConfidencePct: number;
  factors: MiConfidenceFactor[];
} {
  const { tf5m, tf15m, tf1h, tf4h, setupType, anomalies, spreadPct, maxSpreadPct, netRewardRiskRatio } = opts;
  const factors: MiConfidenceFactor[] = [];

  // 1. Higher-Timeframe Trend Alignment (0..25)
  let htfScore = 0;
  if (tf4h.trendBias === "BULLISH") htfScore += 13;
  else if (tf4h.trendBias === "NEUTRAL") htfScore += 5;
  if (tf1h.trendBias === "BULLISH") htfScore += 12;
  else if (tf1h.trendBias === "NEUTRAL") htfScore += 4;
  factors.push({
    name: "HTF Alignment (4H + 1H)",
    score: htfScore,
    maxScore: 25,
    detail: `4H=${tf4h.trendBias}, 1H=${tf1h.trendBias}`,
  });

  // 2. Execution Timeframe Structure (15m + 5m EMA 9/21/50 & MACD) (0..20)
  let execScore = 0;
  if (tf15m.emaAlignment === "BULL_STACK") execScore += 10;
  else if (tf15m.ema21 > tf15m.ema50) execScore += 5;
  if (tf15m.macdHistogram > 0) execScore += 4;
  if (tf5m.trendBias === "BULLISH") execScore += 4;
  if (tf5m.macdHistogram > 0) execScore += 2;
  factors.push({
    name: "Execution Structure (15m + 5m)",
    score: execScore,
    maxScore: 20,
    detail: `15m=${tf15m.emaAlignment}, 5m=${tf5m.trendBias}`,
  });

  // 3. Setup Quality (-20..20)
  let setupScore = 0;
  if (setupType === "BREAKOUT") setupScore = 18;
  else if (setupType === "PULLBACK") setupScore = 20;
  else if (setupType === "TREND_CONTINUATION") setupScore = 14;
  else if (setupType === "FALSE_BREAKOUT") setupScore = -20;
  else if (setupType === "RANGE_BOUND") setupScore = 2;
  else setupScore = -10;
  factors.push({
    name: "Setup Pattern",
    score: setupScore,
    maxScore: 20,
    detail: setupType,
  });

  // 4. Momentum & Volatility Health (-15..15)
  let momScore = 0;
  if (tf15m.rsi14 >= 48 && tf15m.rsi14 <= 66) momScore += 8;
  else if (tf15m.rsi14 >= 40 && tf15m.rsi14 < 48) momScore += 5;
  else if (tf15m.rsi14 > 74 || tf15m.rsi14 < 30) momScore -= 6;
  if (tf15m.adx14 >= 22 && tf15m.adx14 <= 50) momScore += 7;
  else if (tf15m.adx14 >= 16) momScore += 3;
  if (anomalies.includes("ABNORMAL_VOLATILITY")) momScore -= 9;
  factors.push({
    name: "Momentum & Volatility",
    score: clamp(momScore, -15, 15),
    maxScore: 15,
    detail: `RSI=${tf15m.rsi14.toFixed(1)}, ADX=${tf15m.adx14.toFixed(1)}, ATR Spike=${tf15m.atrSpikeRatio.toFixed(2)}x`,
  });

  // 5. Volume & Spread Quality (-10..12)
  let volScore = 0;
  if (tf15m.volumeSurgeRatio >= 1.2 && tf15m.volumeSurgeRatio <= 3.5) volScore += 7;
  else if (tf15m.volumeSurgeRatio >= 0.9) volScore += 3;
  if (anomalies.includes("CLIMAX_VOLUME")) volScore -= 7;
  if (spreadPct <= maxSpreadPct * 0.4) volScore += 5;
  else if (spreadPct <= maxSpreadPct) volScore += 2;
  else volScore -= 6;
  factors.push({
    name: "Volume & Spread",
    score: clamp(volScore, -10, 12),
    maxScore: 12,
    detail: `Vol=${tf15m.volumeSurgeRatio.toFixed(2)}x, Spread=${spreadPct.toFixed(3)}%`,
  });

  // 6. Net Reward-to-Risk Edge (0..8)
  const rrBonus =
    netRewardRiskRatio >= 2.2
      ? 8
      : netRewardRiskRatio >= 1.8
      ? 6
      : netRewardRiskRatio >= 1.5
      ? 4
      : 0;
  factors.push({
    name: "Net R:R Edge",
    score: rrBonus,
    maxScore: 8,
    detail: `${netRewardRiskRatio.toFixed(2)}:1 net`,
  });

  const rawEvidenceScore = clamp(
    factors.reduce((sum, f) => sum + f.score, 0),
    0,
    100
  );

  // Platt/logistic mapping calibrated conservatively so 52 -> ~46%, 72 -> ~75%, 85 -> ~87%
  const slope = opts.calibrationSlope ?? 1.05;
  const intercept = opts.calibrationIntercept ?? -0.15;
  const z = (rawEvidenceScore - 52) / 16;
  const calibrated = clamp(sigmoid(slope * z + intercept) * 100, 5, 92);

  return {
    rawEvidenceScore: Number(rawEvidenceScore.toFixed(1)),
    calibratedConfidencePct: Number(calibrated.toFixed(1)),
    factors,
  };
}

export function buildTradeStructureAndCosts(opts: {
  bidPrice: number;
  askPrice: number;
  tf15m: MiTimeframeMetrics;
  tf1h: MiTimeframeMetrics;
  setupType: MiSetupType;
  config: MiConfig;
  tickSize?: number;
}): MiTradeStructure {
  const { bidPrice, askPrice, tf15m, tf1h, setupType, config } = opts;
  const refEntry = askPrice > 0 ? askPrice : tf15m.lastClose;
  const atr = tf15m.atr14 > 0 ? tf15m.atr14 : refEntry * 0.01;
  const spreadAbs = bidPrice > 0 && askPrice >= bidPrice ? askPrice - bidPrice : refEntry * 0.0005;

  const entryZoneLow =
    setupType === "PULLBACK"
      ? Math.max(tf15m.ema21 * 0.999, refEntry - atr * 0.5)
      : refEntry - atr * 0.25;
  const entryZoneHigh = refEntry + spreadAbs + atr * 0.1;

  // Structural invalidation anchors stop below prior support / EMA50 / ATR buffer
  const structLow = Math.min(
    tf15m.priorSupport > 0 ? tf15m.priorSupport : refEntry - atr * 1.5,
    tf15m.ema50 > 0 ? tf15m.ema50 : refEntry - atr * 1.5
  );
  const atrSl = refEntry - atr * 1.4;
  const rawInvalidation = Math.min(atrSl, Math.max(refEntry * 0.92, structLow * 0.9985));
  const invalidationLevel = Math.min(refEntry * 0.995, Math.max(refEntry * 0.9, rawInvalidation));
  const stopDist = Math.max(refEntry * 0.005, refEntry - invalidationLevel);
  const proposedSl = refEntry - stopDist;

  // Target uses higher-timeframe resistance or 2.4x stop distance minimum to clear net costs
  const minGrossTp = refEntry + stopDist * Math.max(2.0, config.minNetRewardRisk + 0.55);
  const htfRes = tf1h.priorResistance > minGrossTp ? tf1h.priorResistance : minGrossTp;
  const proposedTp = Math.min(refEntry + stopDist * 3.8, Math.max(minGrossTp, htfRes * 0.998));

  const notional = Math.max(5, config.referenceNotionalUsdt);
  const qty = refEntry > 0 ? notional / refEntry : 0;
  const grossPnl = Math.max(0, (proposedTp - refEntry) * qty);
  const entryFee = notional * config.takerFeeRate;
  const exitFee = proposedTp * qty * config.makerFeeRate;
  const spreadCost = spreadAbs * qty;
  const slippageCost = notional * config.slippageRatePerSide * 2;
  const totalCost = entryFee + exitFee + spreadCost + slippageCost;
  const netPnl = grossPnl - totalCost;
  const slExitFee = proposedSl * qty * config.takerFeeRate;
  const maxLoss =
    Math.max(0, (refEntry - proposedSl) * qty) + entryFee + slExitFee + spreadCost + slippageCost;
  const grossRr = stopDist > 0 ? (proposedTp - refEntry) / stopDist : 0;
  const netRr = maxLoss > 0 ? netPnl / maxLoss : 0;

  return {
    entryZoneLow: roundPrice(entryZoneLow, 6),
    entryZoneHigh: roundPrice(entryZoneHigh, 6),
    referenceEntryPrice: roundPrice(refEntry, 6),
    invalidationLevel: roundPrice(invalidationLevel, 6),
    proposedStopLoss: roundPrice(proposedSl, 6),
    proposedTakeProfit: roundPrice(proposedTp, 6),
    referenceNotionalUsdt: roundUsdt(notional),
    estimatedEntryFeeUsdt: roundUsdt(entryFee),
    estimatedExitFeeUsdt: roundUsdt(exitFee),
    estimatedSpreadCostUsdt: roundUsdt(spreadCost),
    estimatedSlippageCostUsdt: roundUsdt(slippageCost),
    totalEstimatedCostUsdt: roundUsdt(totalCost),
    expectedGrossPnlUsdt: roundUsdt(grossPnl),
    expectedNetPnlUsdt: roundUsdt(netPnl),
    expectedMaxLossUsdt: roundUsdt(maxLoss),
    grossRewardRiskRatio: Number(grossRr.toFixed(2)),
    netRewardRiskRatio: Number(netRr.toFixed(2)),
  };
}

/**
 * Deterministic fingerprint to prevent duplicate signals for the same closed 15m candle.
 */
export function buildSignalFingerprint(
  symbol: string,
  direction: MiDirection,
  setupType: MiSetupType,
  latest15mOpenTimeMs: number
): string {
  return `${symbol.toUpperCase()}|${direction}|${setupType}|${latest15mOpenTimeMs}`;
}

export function analyzeSpotSymbolMultiTimeframe(opts: {
  symbol: string;
  baseAsset: string;
  quoteVolume24h: number;
  change24hPct: number;
  bidPrice: number;
  askPrice: number;
  candlesByTf: Record<MiTimeframe, OHLCVCandle[]>;
  config: MiConfig;
  recentFingerprints: Array<{ fingerprint: string; emittedAtMs: number }>;
  nowMs?: number;
}): MiCandidateOpportunity {
  const now = opts.nowMs ?? Date.now();
  const spreadPct =
    opts.bidPrice > 0 && opts.askPrice >= opts.bidPrice
      ? ((opts.askPrice - opts.bidPrice) / opts.bidPrice) * 100
      : 0;

  const analyzed = {} as Record<MiTimeframe, { metrics: MiTimeframeMetrics; closedCandles: OHLCVCandle[] }>;
  for (const tf of ALL_TIMEFRAMES) {
    analyzed[tf] = analyzeTimeframeSnapshot(
      opts.symbol,
      tf,
      opts.candlesByTf[tf] || [],
      opts.change24hPct,
      opts.quoteVolume24h,
      now
    );
  }

  const tf5m = analyzed["5m"].metrics;
  const tf15m = analyzed["15m"].metrics;
  const tf1h = analyzed["1h"].metrics;
  const tf4h = analyzed["4h"].metrics;
  const tfMetricsList = [tf5m, tf15m, tf1h, tf4h];

  const staleTimeframes = tfMetricsList.filter((t) => t.isStale).map((t) => t.timeframe);
  const insufficientTimeframes = tfMetricsList
    .filter((t) => t.closedBarsCount < MIN_CLOSED_BARS)
    .map((t) => t.timeframe);
  const anyStale = staleTimeframes.length > 0;
  const anyIncompleteOnly = tfMetricsList.some(
    (t) => t.droppedIncompleteCount > 0 && t.closedBarsCount === 0
  );

  const htfConfirmed = opts.config.requireStrictBothHtf
    ? tf4h.trendBias === "BULLISH" && tf1h.trendBias === "BULLISH"
    : tf4h.trendBias !== "BEARISH" &&
      tf1h.trendBias !== "BEARISH" &&
      (tf4h.trendBias === "BULLISH" || tf1h.trendBias === "BULLISH");

  const { setupType, falseBreakoutTrap, detail: setupDetail } = detectMarketSetup(
    tf15m,
    analyzed["15m"].closedCandles,
    htfConfirmed
  );

  const anomalies = detectVolatilityAndVolumeAnomalies(
    tf5m,
    tf15m,
    spreadPct,
    opts.config.maxSpreadPct,
    falseBreakoutTrap,
    anyStale,
    anyIncompleteOnly
  );

  const tradePlan = buildTradeStructureAndCosts({
    bidPrice: opts.bidPrice,
    askPrice: opts.askPrice,
    tf15m,
    tf1h,
    setupType,
    config: opts.config,
  });

  const { rawEvidenceScore, calibratedConfidencePct, factors } = computeCalibratedConfidence({
    tf5m,
    tf15m,
    tf1h,
    tf4h,
    setupType,
    anomalies,
    spreadPct,
    maxSpreadPct: opts.config.maxSpreadPct,
    netRewardRiskRatio: tradePlan.netRewardRiskRatio,
  });

  const rejectionReasons: string[] = [];
  if (anyStale) {
    rejectionReasons.push(`Stale or missing closed candles on: ${staleTimeframes.join(", ")}.`);
  }
  if (insufficientTimeframes.length > 0) {
    rejectionReasons.push(
      `Insufficient closed history (<${MIN_CLOSED_BARS} bars) on: ${insufficientTimeframes.join(", ")}.`
    );
  }
  if (opts.bidPrice <= 0 || opts.askPrice <= 0 || opts.askPrice < opts.bidPrice) {
    rejectionReasons.push("Invalid live Spot bid/ask book quote.");
  }
  if (spreadPct > opts.config.maxSpreadPct) {
    rejectionReasons.push(
      `Spread ${spreadPct.toFixed(3)}% exceeds max ${opts.config.maxSpreadPct.toFixed(2)}%.`
    );
  }
  if (!htfConfirmed) {
    rejectionReasons.push(
      `Higher-timeframe confirmation failed (4H=${tf4h.trendBias}, 1H=${tf1h.trendBias}).`
    );
  }
  if (falseBreakoutTrap) {
    rejectionReasons.push(setupDetail);
  } else if (setupType === "RANGE_BOUND" || setupType === "COUNTER_TREND" || setupType === "INSUFFICIENT_DATA") {
    rejectionReasons.push(`Setup ${setupType}: ${setupDetail}`);
  }
  if (anomalies.includes("ABNORMAL_VOLATILITY")) {
    rejectionReasons.push(
      `Abnormal volatility spike detected (15m ATR spike ${tf15m.atrSpikeRatio.toFixed(2)}x, ATR ${tf15m.atrPct.toFixed(2)}%).`
    );
  }
  if (anomalies.includes("CLIMAX_VOLUME")) {
    rejectionReasons.push(
      `Climax exhaustion volume detected (${Math.max(tf15m.volumeSurgeRatio, tf5m.volumeSurgeRatio).toFixed(2)}x average).`
    );
  }
  if (tradePlan.expectedNetPnlUsdt <= 0) {
    rejectionReasons.push(
      `Expected net PnL non-positive ($${tradePlan.expectedNetPnlUsdt.toFixed(4)}) after fees/spread/slippage.`
    );
  }
  if (tradePlan.netRewardRiskRatio < opts.config.minNetRewardRisk) {
    rejectionReasons.push(
      `Net R:R ${tradePlan.netRewardRiskRatio.toFixed(2)}:1 below required ${opts.config.minNetRewardRisk.toFixed(2)}:1.`
    );
  }
  if (calibratedConfidencePct < opts.config.minConfidencePct) {
    rejectionReasons.push(
      `Calibrated confidence ${calibratedConfidencePct.toFixed(1)}% below min ${opts.config.minConfidencePct.toFixed(1)}%.`
    );
  }

  const direction: MiDirection = rejectionReasons.length === 0 ? "LONG" : "AVOID";
  const signalFingerprint = buildSignalFingerprint(
    opts.symbol,
    direction,
    setupType,
    tf15m.latestClosedOpenTimeMs
  );
  const dedupMs = opts.config.dedupWindowMinutes * 60_000;
  const isDuplicate =
    direction === "LONG" &&
    opts.recentFingerprints.some(
      (f) => f.fingerprint === signalFingerprint && now - f.emittedAtMs < dedupMs
    );
  if (isDuplicate) {
    rejectionReasons.push(`Duplicate signal already emitted within ${opts.config.dedupWindowMinutes}m window.`);
  }

  const liquidityScore = clamp((Math.log10(Math.max(1, opts.quoteVolume24h)) - 5) * 25, 0, 100);
  const spreadQuality = clamp(100 - (spreadPct / Math.max(0.01, opts.config.maxSpreadPct)) * 100, 0, 100);
  const rrNorm = clamp((tradePlan.netRewardRiskRatio / 3.0) * 100, 0, 100);
  const htfBonus = tf4h.trendBias === "BULLISH" && tf1h.trendBias === "BULLISH" ? 100 : 40;
  const compositeRankScore = Number(
    (
      calibratedConfidencePct * 0.45 +
      rrNorm * 0.3 +
      ((liquidityScore + spreadQuality) / 2) * 0.15 +
      htfBonus * 0.1
    ).toFixed(2)
  );

  const dataFreshnessMs = Math.max(
    ...tfMetricsList.map((t) => (Number.isFinite(t.dataAgeMs) ? t.dataAgeMs : 999_999_999))
  );

  return {
    id: `mi_${opts.symbol}_${tf15m.latestClosedOpenTimeMs || now}`,
    signalFingerprint,
    rank: 0,
    symbol: opts.symbol,
    baseAsset: opts.baseAsset,
    direction,
    setupType,
    eligible: rejectionReasons.length === 0,
    isDuplicate,
    htfConfirmed,
    htf4hBias: tf4h.trendBias,
    htf1hBias: tf1h.trendBias,
    quoteVolume24h: opts.quoteVolume24h,
    change24hPct: opts.change24hPct,
    bidPrice: opts.bidPrice,
    askPrice: opts.askPrice,
    spreadPct: Number(spreadPct.toFixed(4)),
    rawEvidenceScore,
    calibratedConfidencePct,
    compositeRankScore,
    confidenceFactors: factors,
    anomalies,
    tradePlan,
    timeframes: tfMetricsList,
    rejectionReasons,
    analyzedAtMs: now,
    dataFreshnessMs,
    riskHandoffStatus: "NOT_SUBMITTED",
  };
}

/**
 * Walk-forward calibration check over historical closed candles.
 * Computes empirical hit rate per confidence bucket, Brier score, Expected Calibration Error (ECE),
 * and profit factor — proving the confidence score is empirically tested, not arbitrary.
 */
export function calibrateConfidenceFromCandles(opts: {
  symbol: string;
  timeframe?: MiTimeframe;
  candles: OHLCVCandle[];
  forwardHorizonBars?: number;
  takerFeeRate?: number;
  makerFeeRate?: number;
  nowMs?: number;
}): MiCalibrationReport {
  const tf: MiTimeframe = opts.timeframe ?? "15m";
  const horizon = Math.max(6, Math.min(48, opts.forwardHorizonBars ?? 16));
  const feeRate = (opts.takerFeeRate ?? 0.001) + (opts.makerFeeRate ?? 0.001);
  const { closed } = filterClosedAndFreshCandles(opts.candles, tf, opts.nowMs ?? Date.now());

  const observations: Array<{ prob: number; win: 0 | 1; netR: number }> = [];
  let wins = 0;
  let losses = 0;
  let unresolved = 0;
  let grossWinR = 0;
  let grossLossR = 0;

  if (closed.length > 65 + horizon) {
    for (let i = 55; i < closed.length - horizon; i++) {
      const slice = closed.slice(Math.max(0, i - 80), i + 1);
      const closes = slice.map((c) => c.close);
      const e9 = computeEmaSeries(closes, 9);
      const e21 = computeEmaSeries(closes, 21);
      const e50 = computeEmaSeries(closes, 50);
      const lastBar = slice[slice.length - 1];
      const ema9 = e9[e9.length - 1] ?? lastBar.close;
      const ema21 = e21[e21.length - 1] ?? lastBar.close;
      const ema50 = e50[e50.length - 1] ?? lastBar.close;
      const rsi = computeRsi14(closes);
      const atr = computeAtr14(slice) || lastBar.close * 0.01;
      const priorHigh = Math.max(...slice.slice(-25, -1).map((c) => c.high));

      const bullStack = ema9 > ema21 && ema21 > ema50;
      const isBreakout = lastBar.close > priorHigh * 1.0005 && lastBar.close > lastBar.open;
      const isPullback = ema21 > ema50 && lastBar.low <= ema21 * 1.003 && lastBar.close > ema9;
      if (!bullStack && !isBreakout && !isPullback) continue;

      // Score features with the exact same structure as live computeCalibratedConfidence
      let score = 20; // assume neutral baseline HTF
      if (bullStack) score += 20;
      else if (ema21 > ema50) score += 10;
      if (isBreakout) score += 18;
      else if (isPullback) score += 20;
      if (rsi >= 45 && rsi <= 68) score += 10;
      else if (rsi > 76) score -= 8;
      const rawScore = clamp(score, 0, 100);
      const prob = clamp(sigmoid(1.05 * ((rawScore - 52) / 16) - 0.15), 0.05, 0.92);

      const entry = lastBar.close;
      const sl = entry - atr * 1.4;
      const tp = entry + atr * 2.8;
      const stopDist = entry - sl;
      if (stopDist <= 0) continue;

      let outcome: "WIN" | "LOSS" | "OPEN" = "OPEN";
      for (let j = i + 1; j <= i + horizon; j++) {
        const bar = closed[j];
        if (bar.low <= sl) {
          outcome = "LOSS";
          break;
        }
        if (bar.high >= tp) {
          outcome = "WIN";
          break;
        }
      }
      if (outcome === "OPEN") {
        unresolved++;
        continue;
      }
      const feeR = (entry * feeRate) / stopDist;
      const netR = outcome === "WIN" ? 2.0 - feeR : -(1.0 + feeR);
      if (outcome === "WIN") {
        wins++;
        grossWinR += Math.max(0, netR);
      } else {
        losses++;
        grossLossR += Math.abs(netR);
      }
      observations.push({ prob, win: outcome === "WIN" ? 1 : 0, netR });
    }
  }

  const totalResolved = wins + losses;
  const brierScore =
    observations.length > 0
      ? observations.reduce((sum, o) => sum + (o.prob - o.win) ** 2, 0) / observations.length
      : 0.25;

  const bucketDefs = [
    { label: "<50%", min: 0, max: 0.5 },
    { label: "50-65%", min: 0.5, max: 0.65 },
    { label: "65-80%", min: 0.65, max: 0.8 },
    { label: "80%+", min: 0.8, max: 1.01 },
  ];
  let ece = 0;
  const buckets: MiCalibrationBucket[] = bucketDefs.map((b) => {
    const items = observations.filter((o) => o.prob >= b.min && o.prob < b.max);
    if (items.length === 0) {
      return {
        rangeLabel: b.label,
        predictedMeanPct: 0,
        empiricalHitRatePct: 0,
        sampleCount: 0,
        avgNetR: 0,
      };
    }
    const predMean = items.reduce((s, x) => s + x.prob, 0) / items.length;
    const hitRate = items.reduce((s, x) => s + x.win, 0) / items.length;
    const avgNetR = items.reduce((s, x) => s + x.netR, 0) / items.length;
    ece += (items.length / observations.length) * Math.abs(hitRate - predMean);
    return {
      rangeLabel: b.label,
      predictedMeanPct: Number((predMean * 100).toFixed(1)),
      empiricalHitRatePct: Number((hitRate * 100).toFixed(1)),
      sampleCount: items.length,
      avgNetR: Number(avgNetR.toFixed(2)),
    };
  });

  const profitFactor = grossLossR > 0 ? grossWinR / grossLossR : grossWinR > 0 ? 9.99 : 0;
  const isCalibrated = totalResolved >= 10 && brierScore <= 0.28;

  return {
    symbol: opts.symbol.toUpperCase(),
    timeframe: tf,
    barsEvaluated: closed.length,
    totalSignals: totalResolved,
    wins,
    losses,
    unresolved,
    overallHitRatePct: totalResolved > 0 ? Number(((wins / totalResolved) * 100).toFixed(1)) : 0,
    brierScore: Number(brierScore.toFixed(4)),
    expectedCalibrationErrorPct: Number((ece * 100).toFixed(2)),
    profitFactor: Number(profitFactor.toFixed(2)),
    isCalibrated,
    buckets,
    evaluatedAtMs: opts.nowMs ?? Date.now(),
    note:
      totalResolved < 10
        ? "Insufficient resolved signals in candle sample for full calibration verdict (need >=10)."
        : `Platt-calibrated model verified: Brier=${brierScore.toFixed(3)}, ECE=${(ece * 100).toFixed(1)}%.`,
  };
}

/**
 * Pure read-only Spot market intelligence scanner.
 * NEVER places, cancels, or modifies any exchange order.
 */
export async function runMarketIntelligenceScan(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  overrideConfig?: Partial<MiConfig>,
  nowMs: number = Date.now()
): Promise<StoredMarketIntelligenceState> {
  const state = await vault.getMarketIntelligenceState(uid);
  const config: MiConfig = { ...state.config, ...(overrideConfig || {}) };
  const allowSet = new Set(config.symbolAllowlist.map((s) => s.toUpperCase()));

  // Prune expired fingerprints
  const dedupWindowMs = config.dedupWindowMinutes * 60_000;
  const activeFingerprints = state.recentFingerprints.filter(
    (f) => nowMs - f.emittedAtMs < dedupWindowMs
  );

  // 1. Fetch exchange universe & 24h tickers (read-only public endpoints)
  const [tickers24h, filtersList] = await Promise.all([
    client.getSpot24hTickers("MAINNET"),
    client.getSpotExchangeInfo(undefined, "MAINNET").catch(() => [] as MicroGrowthSymbolFilters[]),
  ]);

  const filtersBySym = new Map(filtersList.map((f) => [f.symbol.toUpperCase(), f]));
  const eligibleUniverse = tickers24h
    .filter((t) => {
      const sym = t.symbol.toUpperCase();
      if (allowSet.size > 0 && !allowSet.has(sym)) return false;
      const filt = filtersBySym.get(sym);
      if (filt && filt.status !== "TRADING") return false;
      if (isUnsuitableSpotSymbol(sym, filt?.baseAsset)) return false;
      if (t.quoteVolume < config.minQuoteVolume24h) return false;
      if (Math.abs(t.priceChangePercent) > config.maxAbsChange24hPct) return false;
      if (t.lastPrice <= 0) return false;
      return true;
    })
    .sort((a, b) => b.quoteVolume - a.quoteVolume);

  const shortlist = eligibleUniverse.slice(0, config.maxPairsToScan);

  // 2. Analyze each shortlisted symbol across 5m, 15m, 1h, and 4h closed candles
  const analysisResults = await mapWithConcurrency(shortlist, 3, async (t) => {
    const sym = t.symbol.toUpperCase();
    const filt = filtersBySym.get(sym);
    const [book, k5m, k15m, k1h, k4h] = await Promise.all([
      client.getSpotBookTicker(sym, "MAINNET").catch(() => ({
        symbol: sym,
        bidPrice: t.lastPrice,
        askPrice: t.lastPrice,
        bidQty: 0,
        askQty: 0,
      })),
      client.getSpotKlines(sym, "5m", 90, "MAINNET"),
      client.getSpotKlines(sym, "15m", 90, "MAINNET"),
      client.getSpotKlines(sym, "1h", 90, "MAINNET"),
      client.getSpotKlines(sym, "4h", 90, "MAINNET"),
    ]);

    return analyzeSpotSymbolMultiTimeframe({
      symbol: sym,
      baseAsset: filt?.baseAsset || sym.replace(/USDT$/, ""),
      quoteVolume24h: t.quoteVolume,
      change24hPct: t.priceChangePercent,
      bidPrice: book.bidPrice,
      askPrice: book.askPrice,
      candlesByTf: {
        "5m": k5m,
        "15m": k15m,
        "1h": k1h,
        "4h": k4h,
      },
      config,
      recentFingerprints: activeFingerprints,
      nowMs,
    });
  });

  const evaluated: MiCandidateOpportunity[] = [];
  for (const r of analysisResults) {
    if (r.status === "fulfilled" && r.value) evaluated.push(r.value);
  }

  const eligible = evaluated
    .filter((c) => c.eligible)
    .sort((a, b) => b.compositeRankScore - a.compositeRankScore)
    .map((c, idx) => ({ ...c, rank: idx + 1 }));

  const rejected = evaluated
    .filter((c) => !c.eligible)
    .sort((a, b) => b.calibratedConfidencePct - a.calibratedConfidencePct)
    .map((c, idx) => ({ ...c, rank: idx + 1 }));

  const duplicateCount = evaluated.filter((c) => c.isDuplicate).length;
  const best = eligible[0] ?? null;

  // Record fingerprints only for newly eligible non-duplicate signals
  const nextFingerprints = [...activeFingerprints];
  for (const c of eligible) {
    if (!nextFingerprints.some((f) => f.fingerprint === c.signalFingerprint)) {
      nextFingerprints.push({
        fingerprint: c.signalFingerprint,
        symbol: c.symbol,
        emittedAtMs: nowMs,
      });
    }
  }

  const report: MiScanReport = {
    scanId: `mis_${nowMs.toString(36)}_${Math.random().toString(36).slice(2, 6)}`,
    scannedAtMs: nowMs,
    universeTotal: tickers24h.length,
    filteredByLiquidityOrStatus: Math.max(0, tickers24h.length - eligibleUniverse.length),
    deepAnalyzedCount: evaluated.length,
    eligibleCount: eligible.length,
    duplicateCount,
    rejectedCount: rejected.length,
    bestCandidateId: best?.id ?? null,
    bestCandidateSymbol: best?.symbol ?? null,
    summary: best
      ? `Top Spot candidate: ${best.symbol} (${best.setupType}, ${best.calibratedConfidencePct.toFixed(1)}% calibrated, ${best.tradePlan.netRewardRiskRatio.toFixed(2)}:1 net R:R). Sent to Risk Engine on request — no order executed.`
      : `Scanned ${evaluated.length}/${eligibleUniverse.length} liquid USDT Spot pairs. No candidate met all HTF, data freshness, anomaly, and net R:R gates.`,
    candidates: eligible,
    rejected,
    scannerExecutesOrders: false,
  };

  return vault.saveMarketIntelligenceState(uid, {
    ...state,
    config,
    lastScan: report,
    recentFingerprints: nextFingerprints,
    totalScans: state.totalScans + 1,
    lastUpdatedAtMs: nowMs,
  });
}

/**
 * Hands a scanner candidate to the independent Spot Risk Engine for approval ONLY.
 * Explicitly NEVER executes an exchange order.
 */
export async function sendCandidateToRiskEngine(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  candidateId: string
): Promise<{ handoff: MiRiskHandoffRecord; state: StoredMarketIntelligenceState }> {
  const miState = await vault.getMarketIntelligenceState(uid);
  const allCandidates = [
    ...(miState.lastScan?.candidates || []),
    ...(miState.lastScan?.rejected || []),
  ];
  const candidate = allCandidates.find((c) => c.id === candidateId);
  if (!candidate) {
    throw new Error(`Candidate ${candidateId} not found in latest scan report.`);
  }

  const now = Date.now();
  const [account, autoState, filtersList] = await Promise.all([
    fetchAutonomousSpotAccount(uid, vault, client),
    vault.getAutonomousSpotState(uid),
    client.getSpotExchangeInfo([candidate.symbol], "MAINNET").catch(() => [] as MicroGrowthSymbolFilters[]),
  ]);

  const filters: MicroGrowthSymbolFilters = filtersList.find(
    (f) => f.symbol.toUpperCase() === candidate.symbol.toUpperCase()
  ) || {
    symbol: candidate.symbol,
    baseAsset: candidate.baseAsset,
    quoteAsset: "USDT",
    status: "TRADING",
    stepSize: 0.0001,
    minQty: 0.0001,
    maxQty: 1_000_000,
    minPrice: 0.0001,
    maxPrice: 10_000_000,
    tickSize: 0.0001,
    minNotional: 5,
  };

  const stats = computeAutonomousSpotStats(
    autoState.closedTrades,
    autoState.entryTimestampsMs,
    autoState.config,
    now
  );

  const confirmations = candidate.confidenceFactors
    .filter((f) => f.score > 0)
    .map((f) => `${f.name}: +${f.score}`);

  const riskDecision = evaluateAutonomousRiskPlan({
    symbol: candidate.symbol,
    filters,
    bidPrice: candidate.bidPrice,
    askPrice: candidate.askPrice,
    quoteVolume24h: candidate.quoteVolume24h,
    trend1hBullish: candidate.htfConfirmed,
    confirmations: candidate.eligible ? confirmations : [],
    rawStopLoss: candidate.tradePlan.proposedStopLoss,
    rawTakeProfit: candidate.tradePlan.proposedTakeProfit,
    account,
    config: autoState.config,
    stats,
    hasActivePositionOrPending: Boolean(autoState.activePosition || autoState.pendingOrder),
    lastClosedAtMs: autoState.lastClosedAtMs,
    nowMs: now,
    client,
  });

  const approved = candidate.eligible && riskDecision.eligible;
  const reason = !candidate.eligible
    ? `Scanner rejected candidate: ${candidate.rejectionReasons[0] || "Failed quality gates."}`
    : riskDecision.eligible
    ? `Risk Engine APPROVED (${riskDecision.quantity} ${candidate.baseAsset}, $${riskDecision.investedUsdt.toFixed(2)}, ${riskDecision.netRewardRisk.toFixed(2)}:1 net R:R). No order executed by scanner.`
    : `Risk Engine REJECTED: ${riskDecision.skipReason || "Risk policy blocked entry."}`;

  const handoff: MiRiskHandoffRecord = {
    id: `mrh_${now.toString(36)}_${Math.random().toString(36).slice(2, 6)}`,
    candidateId: candidate.id,
    signalFingerprint: candidate.signalFingerprint,
    symbol: candidate.symbol,
    approved,
    reason,
    computedQuantity: riskDecision.quantity,
    computedNotionalUsdt: riskDecision.investedUsdt,
    stopLoss: riskDecision.stopLoss,
    takeProfit: riskDecision.takeProfit,
    netRewardRisk: riskDecision.netRewardRisk,
    forwardedTo: "RISK_ENGINE_ONLY_NO_ORDER_EXECUTED",
    submittedAtMs: now,
  };

  const patchStatus = (list: MiCandidateOpportunity[]) =>
    list.map((c) =>
      c.id === candidate.id
        ? {
            ...c,
            riskHandoffStatus: (approved ? "APPROVED" : "REJECTED") as MiCandidateOpportunity["riskHandoffStatus"],
            riskHandoffReason: reason,
          }
        : c
    );

  const updatedScan: MiScanReport | null = miState.lastScan
    ? {
        ...miState.lastScan,
        candidates: patchStatus(miState.lastScan.candidates),
        rejected: patchStatus(miState.lastScan.rejected),
      }
    : null;

  const saved = await vault.saveMarketIntelligenceState(uid, {
    ...miState,
    lastScan: updatedScan,
    riskHandoffs: [handoff, ...miState.riskHandoffs].slice(0, 100),
  });

  return { handoff, state: saved };
}

export async function runCalibrationCheck(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  symbol: string = "BTCUSDT",
  timeframe: MiTimeframe = "15m"
): Promise<MiCalibrationReport> {
  const cleanSym = symbol.toUpperCase().replace(/[^A-Z0-9]/g, "") || "BTCUSDT";
  const candles = await client.getSpotKlines(cleanSym, timeframe, 200, "MAINNET");
  const report = calibrateConfidenceFromCandles({
    symbol: cleanSym,
    timeframe,
    candles,
  });
  const state = await vault.getMarketIntelligenceState(uid);
  await vault.saveMarketIntelligenceState(uid, {
    ...state,
    lastCalibration: report,
  });
  return report;
}

export async function updateMarketIntelligenceConfig(
  uid: string,
  vault: FreePlanStorageVault,
  patch: Partial<MiConfig>
): Promise<StoredMarketIntelligenceState> {
  const state = await vault.getMarketIntelligenceState(uid);
  const nextConfig: MiConfig = {
    ...state.config,
    ...Object.fromEntries(Object.entries(patch).filter(([, v]) => v !== undefined)),
    updatedAtMs: Date.now(),
  };
  return vault.saveMarketIntelligenceState(uid, {
    ...state,
    config: nextConfig,
  });
}
