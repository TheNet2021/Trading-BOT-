import { BinanceFuturesClient } from "./binanceClient";
import { FreePlanStorageVault } from "./storageVault";
import {
  computeAtr14,
  computeEmaSeries,
  computeRsi14,
  OHLCVCandle,
} from "./technicalAnalysis";
import {
  SlEvaluationVerdict,
  SlHtfBias,
  SlImmutableRiskLimits,
  SlLearningReport,
  SlMistakeCode,
  SlMistakeSummaryItem,
  SlPerformanceMetrics,
  SlSegmentPerformance,
  SlStrategyEvaluationReport,
  SlStrategyParams,
  SlStrategyVersion,
  SlTradeJournalRecord,
  SlTradeMarketSnapshot,
  SlVolatilityRegime,
  SlWalkForwardFoldResult,
  SlWinLossComparison,
  StoredSelfLearningState,
} from "./types";

/**
 * Immutable platform risk boundaries.
 * AI models and candidate strategy configs can NEVER modify these limits or execute arbitrary code.
 */
export const IMMUTABLE_RISK_LIMITS: SlImmutableRiskLimits = Object.freeze({
  riskLimitsLockedFromAi: true,
  arbitraryCodeExecutionAllowed: false,
  autoDeployUntestedAllowed: false,
  maxRiskPerTradePct: 0.02,
  maxDailyLossPct: 0.02,
  maxOpenPositions: 1,
  noLeverageOnly: true,
});

const FORBIDDEN_RISK_KEYS = new Set([
  "maxRiskPerTradePct",
  "maxDailyLossPct",
  "maxOpenPositions",
  "leverage",
  "allowLeverage",
  "noLeverageOnly",
  "code",
  "script",
  "eval",
  "fn",
  "function",
  "autoDeploy",
]);

function roundNum(val: number, digits: number = 4): number {
  if (!Number.isFinite(val)) return 0;
  return Number(val.toFixed(digits));
}

function makeId(prefix: string, nowMs: number): string {
  return `${prefix}_${nowMs}_${Math.random().toString(36).slice(2, 7)}`;
}

function avg(nums: number[]): number {
  if (nums.length === 0) return 0;
  return nums.reduce((a, b) => a + b, 0) / nums.length;
}

/**
 * Normal-CDF approximation for one-sided statistical significance (p-value) of trade expectancy > 0.
 */
function approxNormalCdf(z: number): number {
  const t = 1 / (1 + 0.2316419 * Math.abs(z));
  const d = 0.3989423 * Math.exp((-z * z) / 2);
  const p =
    d *
    t *
    (0.3193815 +
      t * (-0.3565638 + t * (1.781478 + t * (-1.821256 + t * 1.330274))));
  return z > 0 ? 1 - p : p;
}

function estimateOneSidedPValue(netPnls: number[]): number {
  const n = netPnls.length;
  if (n < 5) return 1.0;
  const mean = avg(netPnls);
  const variance = netPnls.reduce((s, x) => s + (x - mean) ** 2, 0) / (n - 1);
  const std = Math.sqrt(variance);
  if (std <= 1e-12) return mean > 0 ? 0.01 : 1.0;
  const tStat = mean / (std / Math.sqrt(n));
  return roundNum(Math.min(1, Math.max(0.001, 1 - approxNormalCdf(tStat))), 4);
}

/**
 * Strictly validates & clamps allowlisted numeric strategy parameters.
 * Rejects any attempt to inject risk-limit overrides or arbitrary code fields.
 */
export function sanitizeStrategyParams(
  raw: Record<string, unknown>,
  base: SlStrategyParams
): { params: SlStrategyParams; rejectedKeys: string[] } {
  const rejectedKeys: string[] = [];
  for (const key of Object.keys(raw)) {
    if (FORBIDDEN_RISK_KEYS.has(key)) {
      rejectedKeys.push(key);
    }
    const v = raw[key];
    if (typeof v === "string" && /[;(){}]|function\s|=>|eval\s*\(/i.test(v)) {
      throw new Error(`Security rejection: disallowed expression in parameter '${key}'.`);
    }
  }
  if (rejectedKeys.length > 0) {
    throw new Error(
      `Security rejection: AI/candidate configs cannot modify immutable risk limits or execute code (${rejectedKeys.join(", ")}).`
    );
  }

  const num = (key: keyof SlStrategyParams, fallback: number, min: number, max: number) => {
    if (raw[key] === undefined || raw[key] === null) return fallback;
    const parsed = Number(raw[key]);
    if (!Number.isFinite(parsed)) {
      throw new Error(`Parameter '${String(key)}' must be a finite number.`);
    }
    return roundNum(Math.min(max, Math.max(min, parsed)), 4);
  };

  const rsiMin = num("rsiEntryMin", base.rsiEntryMin, 25, 55);
  const rsiMax = Math.max(rsiMin + 5, num("rsiEntryMax", base.rsiEntryMax, 55, 78));

  return {
    params: {
      rsiEntryMin: rsiMin,
      rsiEntryMax: Math.min(78, rsiMax),
      maxSpreadPct: num("maxSpreadPct", base.maxSpreadPct, 0.05, 0.5),
      maxAtrPct: num("maxAtrPct", base.maxAtrPct, 1.0, 6.0),
      minVolumeSurgeRatio: num("minVolumeSurgeRatio", base.minVolumeSurgeRatio, 0.5, 3.0),
      atrStopMult: num("atrStopMult", base.atrStopMult, 1.0, 3.5),
      atrTargetMult: num("atrTargetMult", base.atrTargetMult, 1.8, 6.0),
      minNetRewardRisk: Math.max(1.5, num("minNetRewardRisk", base.minNetRewardRisk, 1.5, 4.0)),
      requireHtfBullish:
        raw.requireHtfBullish !== undefined ? Boolean(raw.requireHtfBullish) : base.requireHtfBullish,
    },
    rejectedKeys,
  };
}

/**
 * Classifies recurring entry and exit mistakes on each completed trade.
 */
export function detectTradeMistakes(
  snap: SlTradeMarketSnapshot,
  realizedNetPnlUsdt: number,
  slippageUsdt: number,
  entryNotionalUsdt: number,
  holdMinutes: number,
  exitReason: string
): SlMistakeCode[] {
  const flags: SlMistakeCode[] = [];
  if (snap.rsi14 > 69) flags.push("OVEREXTENDED_RSI_ENTRY");
  if (snap.spreadPct > 0.22) flags.push("WIDE_SPREAD_ENTRY");
  if (snap.atrPct > 3.2 || snap.volatilityRegime === "HIGH") flags.push("EXCESSIVE_VOLATILITY_ENTRY");
  if (snap.htfBias === "BEARISH") flags.push("COUNTER_TREND_HTF_ENTRY");
  if (snap.volumeSurgeRatio < 0.75) flags.push("LOW_VOLUME_ENTRY");
  if (!snap.pullbackConfirmed) flags.push("WEAK_PULLBACK_ENTRY");
  const upperExit = exitReason.toUpperCase();
  if (realizedNetPnlUsdt < 0 && holdMinutes <= 10 && (upperExit.includes("SL") || upperExit.includes("STOP"))) {
    flags.push("STOP_TOO_TIGHT_PREMATURE_EXIT");
  }
  if (realizedNetPnlUsdt <= 0 && snap.peakUnrealizedPct >= 1.5 && !snap.trailingActivated) {
    flags.push("PROFIT_GIVEBACK_NO_TRAIL");
  }
  if (entryNotionalUsdt > 0 && slippageUsdt / entryNotionalUsdt > 0.0025) {
    flags.push("HIGH_SLIPPAGE_EXIT");
  }
  return flags;
}

const MISTAKE_GUIDANCE: Record<SlMistakeCode, string> = {
  OVEREXTENDED_RSI_ENTRY: "Avoid chasing overbought entries (RSI > 69). Lower rsiEntryMax or wait for pullback.",
  WIDE_SPREAD_ENTRY: "Tighten maxSpreadPct filter to stop losing edge to bid/ask friction.",
  EXCESSIVE_VOLATILITY_ENTRY: "Reduce maxAtrPct ceiling during erratic spikes.",
  COUNTER_TREND_HTF_ENTRY: "Require bullish 1H trend alignment before Spot long entries.",
  LOW_VOLUME_ENTRY: "Increase minVolumeSurgeRatio to filter thin breakouts.",
  WEAK_PULLBACK_ENTRY: "Wait for confirmed rejection bounce near EMA21/support.",
  STOP_TOO_TIGHT_PREMATURE_EXIT: "Review ATR stop multiplier so normal noise does not trigger SL.",
  PROFIT_GIVEBACK_NO_TRAIL: "Evaluate intelligent trailing protection after +1.0R net gain.",
  HIGH_SLIPPAGE_EXIT: "Use limit exits / higher-liquidity pairs to reduce execution slippage.",
};

export function computePerformanceMetrics(
  netPnls: number[],
  grossProfits: number[],
  grossLosses: number[],
  totalCosts: number,
  rMultiples: number[],
  startingCapitalUsdt: number
): SlPerformanceMetrics {
  const n = netPnls.length;
  const base = Math.max(1, startingCapitalUsdt);
  if (n === 0) {
    return {
      totalTrades: 0,
      winningTrades: 0,
      losingTrades: 0,
      winRatePct: 0,
      grossProfitUsdt: 0,
      grossLossUsdt: 0,
      totalCostsUsdt: 0,
      netPnlUsdt: 0,
      netReturnPct: 0,
      profitFactor: 0,
      expectancyNetUsdt: 0,
      avgWinNetUsdt: 0,
      avgLossNetUsdt: 0,
      avgRMultiple: 0,
      maxDrawdownUsdt: 0,
      maxDrawdownPct: 0,
      returnToDrawdownRatio: 0,
    };
  }

  const wins = netPnls.filter((x) => x > 0);
  const losses = netPnls.filter((x) => x <= 0);
  const winSum = wins.reduce((a, b) => a + b, 0);
  const lossSumAbs = Math.abs(losses.reduce((a, b) => a + b, 0));
  const netPnl = netPnls.reduce((a, b) => a + b, 0);

  let peak = base;
  let equity = base;
  let maxDd = 0;
  for (const p of netPnls) {
    equity += p;
    if (equity > peak) peak = equity;
    const dd = peak - equity;
    if (dd > maxDd) maxDd = dd;
  }

  const pf = lossSumAbs > 0 ? winSum / lossSumAbs : winSum > 0 ? 9.99 : 0;
  return {
    totalTrades: n,
    winningTrades: wins.length,
    losingTrades: losses.length,
    winRatePct: roundNum((wins.length / n) * 100, 1),
    grossProfitUsdt: roundNum(grossProfits.reduce((a, b) => a + b, 0), 4),
    grossLossUsdt: roundNum(grossLosses.reduce((a, b) => a + b, 0), 4),
    totalCostsUsdt: roundNum(totalCosts, 4),
    netPnlUsdt: roundNum(netPnl, 4),
    netReturnPct: roundNum((netPnl / base) * 100, 2),
    profitFactor: roundNum(Math.min(99, pf), 2),
    expectancyNetUsdt: roundNum(netPnl / n, 4),
    avgWinNetUsdt: roundNum(avg(wins), 4),
    avgLossNetUsdt: roundNum(avg(losses), 4),
    avgRMultiple: roundNum(avg(rMultiples), 2),
    maxDrawdownUsdt: roundNum(maxDd, 4),
    maxDrawdownPct: roundNum((maxDd / base) * 100, 2),
    returnToDrawdownRatio: roundNum(netPnl / Math.max(maxDd, 0.01), 2),
  };
}

/**
 * Generates a full learning report explaining what improved, what deteriorated, and why,
 * flagging recurring mistakes and underperforming market regimes/symbols.
 */
export function buildLearningReport(
  state: StoredSelfLearningState,
  nowMs: number = Date.now()
): SlLearningReport {
  const trades = [...state.tradeJournal].sort((a, b) => a.closedAtMs - b.closedAtMs);
  const overall = computePerformanceMetrics(
    trades.map((t) => t.realizedNetPnlUsdt),
    trades.map((t) => Math.max(0, t.realizedGrossPnlUsdt)),
    trades.map((t) => Math.min(0, t.realizedGrossPnlUsdt)),
    trades.reduce((s, t) => s + t.totalCostsUsdt, 0),
    trades.map((t) => t.rMultipleNet),
    state.startingCapitalUsdt
  );

  const winners = trades.filter((t) => t.isWinner);
  const losers = trades.filter((t) => !t.isWinner);
  const winLoss: SlWinLossComparison = {
    winnersAvgRsi: roundNum(avg(winners.map((t) => t.snapshot.rsi14)), 1),
    losersAvgRsi: roundNum(avg(losers.map((t) => t.snapshot.rsi14)), 1),
    winnersAvgAtrPct: roundNum(avg(winners.map((t) => t.snapshot.atrPct)), 2),
    losersAvgAtrPct: roundNum(avg(losers.map((t) => t.snapshot.atrPct)), 2),
    winnersAvgSpreadPct: roundNum(avg(winners.map((t) => t.snapshot.spreadPct)), 3),
    losersAvgSpreadPct: roundNum(avg(losers.map((t) => t.snapshot.spreadPct)), 3),
    winnersAvgVolumeSurge: roundNum(avg(winners.map((t) => t.snapshot.volumeSurgeRatio)), 2),
    losersAvgVolumeSurge: roundNum(avg(losers.map((t) => t.snapshot.volumeSurgeRatio)), 2),
    winnersAvgHoldMin: roundNum(avg(winners.map((t) => t.holdMinutes)), 1),
    losersAvgHoldMin: roundNum(avg(losers.map((t) => t.holdMinutes)), 1),
  };

  // Recurring mistakes
  const mistakeMap = new Map<SlMistakeCode, { count: number; lossCount: number; drag: number }>();
  for (const t of trades) {
    for (const code of t.mistakeFlags) {
      const prev = mistakeMap.get(code) || { count: 0, lossCount: 0, drag: 0 };
      prev.count += 1;
      if (!t.isWinner) prev.lossCount += 1;
      prev.drag += t.realizedNetPnlUsdt;
      mistakeMap.set(code, prev);
    }
  }
  const recurringMistakes: SlMistakeSummaryItem[] = Array.from(mistakeMap.entries())
    .map(([code, v]) => ({
      code,
      count: v.count,
      lossCount: v.lossCount,
      netPnlDragUsdt: roundNum(v.drag, 4),
      guidance: MISTAKE_GUIDANCE[code],
    }))
    .sort((a, b) => a.netPnlDragUsdt - b.netPnlDragUsdt || b.count - a.count);

  // Segment analysis (symbols, volatility regimes, HTF bias, setup type)
  const segMap = new Map<string, { type: SlSegmentPerformance["segmentType"]; key: string; pnls: number[] }>();
  const addSeg = (type: SlSegmentPerformance["segmentType"], key: string, pnl: number) => {
    const id = `${type}:${key}`;
    const entry = segMap.get(id) || { type, key, pnls: [] };
    entry.pnls.push(pnl);
    segMap.set(id, entry);
  };
  for (const t of trades) {
    addSeg("SYMBOL", t.symbol, t.realizedNetPnlUsdt);
    addSeg("VOLATILITY", t.snapshot.volatilityRegime, t.realizedNetPnlUsdt);
    addSeg("HTF_BIAS", t.snapshot.htfBias, t.realizedNetPnlUsdt);
    addSeg("SETUP", t.snapshot.setupType, t.realizedNetPnlUsdt);
  }
  const allSegments: SlSegmentPerformance[] = Array.from(segMap.values())
    .map((s) => {
      const total = s.pnls.length;
      const w = s.pnls.filter((x) => x > 0).length;
      const net = s.pnls.reduce((a, b) => a + b, 0);
      const wr = total > 0 ? (w / total) * 100 : 0;
      const exp = total > 0 ? net / total : 0;
      return {
        segmentKey: s.key,
        segmentType: s.type,
        totalTrades: total,
        winRatePct: roundNum(wr, 1),
        expectancyNetUsdt: roundNum(exp, 4),
        netPnlUsdt: roundNum(net, 4),
        underperforming: total >= 3 && (exp < 0 || wr < 35),
      };
    })
    .sort((a, b) => a.netPnlUsdt - b.netPnlUsdt);
  const underperformingSegments = allSegments.filter((s) => s.underperforming);

  // Recent half vs earlier half trend diagnosis ("what improved / what deteriorated")
  const whatImproved: string[] = [];
  const whatDeteriorated: string[] = [];
  const sampleAdequate = trades.length >= 20;

  if (trades.length >= 6) {
    const mid = Math.floor(trades.length / 2);
    const early = trades.slice(0, mid);
    const late = trades.slice(mid);
    const earlyWr = (early.filter((t) => t.isWinner).length / early.length) * 100;
    const lateWr = (late.filter((t) => t.isWinner).length / late.length) * 100;
    const earlyExp = avg(early.map((t) => t.realizedNetPnlUsdt));
    const lateExp = avg(late.map((t) => t.realizedNetPnlUsdt));

    if (lateWr > earlyWr + 3) {
      whatImproved.push(`Win rate rose from ${earlyWr.toFixed(1)}% to ${lateWr.toFixed(1)}% in recent trades.`);
    } else if (lateWr < earlyWr - 3) {
      whatDeteriorated.push(`Win rate declined from ${earlyWr.toFixed(1)}% to ${lateWr.toFixed(1)}% in recent trades.`);
    }
    if (lateExp > earlyExp) {
      whatImproved.push(`Net expectancy improved ($${earlyExp.toFixed(4)} → $${lateExp.toFixed(4)} per trade).`);
    } else if (lateExp < earlyExp) {
      whatDeteriorated.push(`Net expectancy deteriorated ($${earlyExp.toFixed(4)} → $${lateExp.toFixed(4)} per trade).`);
    }
  } else {
    whatDeteriorated.push(`Only ${trades.length}/20 completed trades logged — sample size too small to distinguish skill from noise.`);
  }

  if (winners.length > 0 && losers.length > 0) {
    if (winLoss.losersAvgRsi > winLoss.winnersAvgRsi + 4) {
      whatDeteriorated.push(
        `Losing entries averaged higher RSI (${winLoss.losersAvgRsi} vs ${winLoss.winnersAvgRsi} on winners), indicating late chasing.`
      );
    }
    if (winLoss.losersAvgSpreadPct > winLoss.winnersAvgSpreadPct * 1.4 && winLoss.losersAvgSpreadPct > 0.1) {
      whatDeteriorated.push(
        `Losing trades had wider average spread (${winLoss.losersAvgSpreadPct}% vs ${winLoss.winnersAvgSpreadPct}%).`
      );
    }
  }
  if (underperformingSegments.length > 0) {
    whatDeteriorated.push(
      `Underperforming segments detected: ${underperformingSegments.slice(0, 3).map((s) => `${s.segmentType}=${s.segmentKey}`).join(", ")}.`
    );
  }
  if (overall.profitFactor >= 1.25 && overall.netPnlUsdt > 0) {
    whatImproved.push(`Overall profit factor is healthy at ${overall.profitFactor.toFixed(2)} net of fees & slippage.`);
  }

  const whyExplanation =
    trades.length === 0
      ? "Log completed trades with indicator snapshots so the engine can detect entry/exit mistakes and regime weaknesses."
      : recurringMistakes.length > 0
      ? `Top drag is ${recurringMistakes[0].code} (${recurringMistakes[0].count}x, net $${recurringMistakes[0].netPnlDragUsdt.toFixed(4)}). ${recurringMistakes[0].guidance}`
      : overall.netPnlUsdt > 0
      ? "Net edge is positive across logged conditions; continue collecting >=20 trades before promoting parameter changes."
      : "Recent losses reflect insufficient edge after trading costs; test candidate filters via walk-forward OOS validation.";

  return {
    generatedAtMs: nowMs,
    overall,
    winLoss,
    recurringMistakes,
    underperformingSegments,
    allSegments,
    whatImproved: whatImproved.length > 0 ? whatImproved : ["No statistically meaningful improvement confirmed yet."],
    whatDeteriorated: whatDeteriorated.length > 0 ? whatDeteriorated : ["No major deterioration detected."],
    whyExplanation,
    sampleAdequate,
    riskLimitsLocked: IMMUTABLE_RISK_LIMITS,
  };
}

/**
 * Deterministic closed-candle Spot simulator with realistic entry/exit fees, bid/ask spread, and slippage.
 * Strictly chronological (zero lookahead bias).
 */
export function simulateStrategyOnCandles(
  candles: OHLCVCandle[],
  params: SlStrategyParams,
  opts: {
    startingCapitalUsdt: number;
    feeRatePerSide: number;
    spreadPct: number;
    slippageRatePerSide: number;
    notionalPerTradeUsdt?: number;
  }
): { metrics: SlPerformanceMetrics; netPnls: number[] } {
  if (candles.length < 60) {
    return {
      metrics: computePerformanceMetrics([], [], [], 0, [], opts.startingCapitalUsdt),
      netPnls: [],
    };
  }

  const closes = candles.map((c) => c.close);
  const ema9Arr = computeEmaSeries(closes, 9);
  const ema21Arr = computeEmaSeries(closes, 21);
  const ema50Arr = computeEmaSeries(closes, 50);
  const notional = Math.max(5, opts.notionalPerTradeUsdt ?? opts.startingCapitalUsdt);
  const halfSpread = opts.spreadPct / 200; // per side

  const netPnls: number[] = [];
  const grossProfits: number[] = [];
  const grossLosses: number[] = [];
  const rMultiples: number[] = [];
  let totalCosts = 0;

  let i = 52;
  while (i < candles.length - 2) {
    const bar = candles[i];
    const prev = candles[i - 1];
    const ema9 = ema9Arr[i];
    const ema21 = ema21Arr[i];
    const ema50 = ema50Arr[i];
    const rsiSlice = closes.slice(Math.max(0, i - 30), i + 1);
    const rsi14 = computeRsi14(rsiSlice);
    const atrSlice = candles.slice(Math.max(0, i - 25), i + 1);
    const atr14 = computeAtr14(atrSlice);
    const atrPct = bar.close > 0 ? (atr14 / bar.close) * 100 : 0;

    const priorVolWindow = candles.slice(Math.max(0, i - 20), i);
    const avgVol = avg(priorVolWindow.map((c) => c.volume));
    const volSurge = avgVol > 0 ? bar.volume / avgVol : 1;

    const htfBullish = ema21 >= ema50 && bar.close >= ema50;
    const pullbackBounce =
      prev.low <= ema21 * 1.008 && bar.close > bar.open && bar.close >= ema9 * 0.998;

    const entryAllowed =
      (!params.requireHtfBullish || htfBullish) &&
      pullbackBounce &&
      rsi14 >= params.rsiEntryMin &&
      rsi14 <= params.rsiEntryMax &&
      opts.spreadPct <= params.maxSpreadPct &&
      atrPct > 0 &&
      atrPct <= params.maxAtrPct &&
      volSurge >= params.minVolumeSurgeRatio;

    if (!entryAllowed) {
      i += 1;
      continue;
    }

    // Buy at ask + slippage
    const entryPrice = bar.close * (1 + halfSpread + opts.slippageRatePerSide);
    const sl = entryPrice - atr14 * params.atrStopMult;
    const tp = entryPrice + atr14 * params.atrTargetMult;
    const riskDist = entryPrice - sl;
    if (riskDist <= 0 || tp <= entryPrice) {
      i += 1;
      continue;
    }

    // Check net R:R after costs before entering
    const qty = notional / entryPrice;
    const roundTripCostPerUnit =
      entryPrice * (opts.feeRatePerSide * 2 + opts.spreadPct / 100 + opts.slippageRatePerSide * 2);
    const expNetGain = (tp - entryPrice) - roundTripCostPerUnit;
    const expNetRisk = riskDist + roundTripCostPerUnit;
    if (expNetGain <= 0 || expNetGain / expNetRisk < params.minNetRewardRisk) {
      i += 1;
      continue;
    }

    // Walk forward bar-by-bar until SL or TP hit (conservative: SL checked first if both touched same bar)
    let exitPrice = candles[candles.length - 1].close;
    let exitIdx = candles.length - 1;
    let isTp = false;
    for (let j = i + 1; j < Math.min(candles.length, i + 48); j++) {
      const f = candles[j];
      if (f.low <= sl) {
        exitPrice = sl * (1 - halfSpread - opts.slippageRatePerSide);
        exitIdx = j;
        break;
      }
      if (f.high >= tp) {
        exitPrice = tp * (1 - halfSpread);
        exitIdx = j;
        isTp = true;
        break;
      }
      if (j === Math.min(candles.length, i + 48) - 1) {
        exitPrice = f.close * (1 - halfSpread - opts.slippageRatePerSide);
        exitIdx = j;
      }
    }

    const entryFee = qty * entryPrice * opts.feeRatePerSide;
    const exitFee = qty * exitPrice * (isTp ? opts.feeRatePerSide * 0.85 : opts.feeRatePerSide);
    const slippageCost = qty * (bar.close + exitPrice) * opts.slippageRatePerSide;
    const spreadCost = qty * bar.close * (opts.spreadPct / 100);
    const tradeCosts = entryFee + exitFee + slippageCost + spreadCost;
    const grossPnl = (exitPrice - bar.close) * qty;
    const netPnl = grossPnl - (entryFee + exitFee); // price already adjusted for spread+slippage
    const rMult = (riskDist * qty) > 0 ? netPnl / (riskDist * qty) : 0;

    netPnls.push(netPnl);
    if (grossPnl > 0) grossProfits.push(grossPnl);
    else grossLosses.push(grossPnl);
    rMultiples.push(rMult);
    totalCosts += tradeCosts;

    i = exitIdx + 1;
  }

  return {
    metrics: computePerformanceMetrics(
      netPnls,
      grossProfits,
      grossLosses,
      totalCosts,
      rMultiples,
      opts.startingCapitalUsdt
    ),
    netPnls,
  };
}

/**
 * Rolling walk-forward & out-of-sample validator comparing Candidate vs Current Production strategy.
 * Explicitly flags overfitting (IS >> OOS gap) and enforces minimum statistical evidence before recommending promotion.
 */
export function runWalkForwardEvaluation(params: {
  symbol: string;
  candles: OHLCVCandle[];
  candidate: SlStrategyVersion;
  production: SlStrategyVersion;
  startingCapitalUsdt: number;
  feeRatePerSide?: number;
  spreadPctApplied?: number;
  slippageRatePerSide?: number;
  folds?: number;
  minOosTrades?: number;
  nowMs?: number;
}): SlStrategyEvaluationReport {
  const nowMs = params.nowMs ?? Date.now();
  const feeRate = params.feeRatePerSide ?? 0.001;
  const spreadPct = params.spreadPctApplied ?? 0.08;
  const slippageRate = params.slippageRatePerSide ?? 0.0005;
  const folds = Math.min(5, Math.max(2, Math.round(params.folds ?? 3)));
  const minOosTrades = Math.max(10, params.minOosTrades ?? 15);
  const closed = params.candles
    .filter((c) => Number.isFinite(c.close) && c.close > 0)
    .sort((a, b) => a.openTime - b.openTime);

  const foldDetails: SlWalkForwardFoldResult[] = [];
  const allCandIsPnls: number[] = [];
  const allCandOosPnls: number[] = [];
  const allProdOosPnls: number[] = [];
  let candIsCosts = 0;
  let candOosCosts = 0;
  let prodOosCosts = 0;

  // Anchored expanding / rolling split into F sequential OOS blocks
  const totalLen = closed.length;
  const oosBlock = Math.max(60, Math.floor((totalLen * 0.45) / folds));
  const simOpts = {
    startingCapitalUsdt: params.startingCapitalUsdt,
    feeRatePerSide: feeRate,
    spreadPct,
    slippageRatePerSide: slippageRate,
    notionalPerTradeUsdt: Math.max(10, params.startingCapitalUsdt),
  };

  for (let f = 0; f < folds; f++) {
    const oosEnd = totalLen - (folds - 1 - f) * oosBlock;
    const oosStart = Math.max(70, oosEnd - oosBlock);
    if (oosStart >= oosEnd - 15) continue;

    const isSlice = closed.slice(0, oosStart);
    const oosSlice = closed.slice(Math.max(0, oosStart - 52), oosEnd); // include warmup bars only

    const candIs = simulateStrategyOnCandles(isSlice, params.candidate.params, simOpts);
    const candOos = simulateStrategyOnCandles(oosSlice, params.candidate.params, simOpts);
    const prodOos = simulateStrategyOnCandles(oosSlice, params.production.params, simOpts);

    allCandIsPnls.push(...candIs.netPnls);
    allCandOosPnls.push(...candOos.netPnls);
    allProdOosPnls.push(...prodOos.netPnls);
    candIsCosts += candIs.metrics.totalCostsUsdt;
    candOosCosts += candOos.metrics.totalCostsUsdt;
    prodOosCosts += prodOos.metrics.totalCostsUsdt;

    foldDetails.push({
      foldIndex: f + 1,
      inSampleBars: isSlice.length,
      outOfSampleBars: oosEnd - oosStart,
      candidateIs: candIs.metrics,
      candidateOos: candOos.metrics,
      productionOos: prodOos.metrics,
    });
  }

  const aggMetrics = (pnls: number[], costs: number) =>
    computePerformanceMetrics(
      pnls,
      pnls.filter((x) => x > 0),
      pnls.filter((x) => x <= 0),
      costs,
      pnls.map((x) => x / Math.max(0.05, params.startingCapitalUsdt * 0.02)),
      params.startingCapitalUsdt
    );

  const candidateInSample = aggMetrics(allCandIsPnls, candIsCosts);
  const candidateOutOfSample = aggMetrics(allCandOosPnls, candOosCosts);
  const productionOutOfSample = aggMetrics(allProdOosPnls, prodOosCosts);

  const deltaOosNetPnlUsdt = roundNum(candidateOutOfSample.netPnlUsdt - productionOutOfSample.netPnlUsdt, 4);
  const deltaOosProfitFactor = roundNum(candidateOutOfSample.profitFactor - productionOutOfSample.profitFactor, 2);
  const deltaOosExpectancyUsdt = roundNum(
    candidateOutOfSample.expectancyNetUsdt - productionOutOfSample.expectancyNetUsdt,
    4
  );
  const deltaOosMaxDrawdownUsdt = roundNum(
    candidateOutOfSample.maxDrawdownUsdt - productionOutOfSample.maxDrawdownUsdt,
    4
  );

  // Overfitting gap: how much win rate or expectancy degrades from In-Sample to Out-of-Sample
  const wrDrop = candidateInSample.winRatePct - candidateOutOfSample.winRatePct;
  const pfDropPct =
    candidateInSample.profitFactor > 0
      ? ((candidateInSample.profitFactor - candidateOutOfSample.profitFactor) / candidateInSample.profitFactor) * 100
      : 0;
  const overfittingGapPct = roundNum(Math.max(0, Math.max(wrDrop, pfDropPct)), 1);
  const overfittingRisk: SlStrategyEvaluationReport["overfittingRisk"] =
    overfittingGapPct >= 30 || (candidateInSample.netPnlUsdt > 0 && candidateOutOfSample.netPnlUsdt < 0)
      ? "HIGH"
      : overfittingGapPct >= 15
      ? "MODERATE"
      : "LOW";

  const estimatedPValue = estimateOneSidedPValue(allCandOosPnls);
  const evidenceReasons: string[] = [];
  if (candidateOutOfSample.totalTrades < minOosTrades) {
    evidenceReasons.push(`Need >=${minOosTrades} out-of-sample trades (got ${candidateOutOfSample.totalTrades}).`);
  }
  if (overfittingRisk === "HIGH") {
    evidenceReasons.push(`High overfitting risk: IS→OOS degradation ${overfittingGapPct.toFixed(1)}%.`);
  }
  if (candidateOutOfSample.profitFactor < 1.15) {
    evidenceReasons.push(`OOS Profit Factor ${candidateOutOfSample.profitFactor.toFixed(2)} below 1.15 minimum.`);
  }
  if (estimatedPValue > 0.15) {
    evidenceReasons.push(`Statistical significance insufficient (p=${estimatedPValue.toFixed(3)} > 0.15; could be random noise).`);
  }
  if (deltaOosNetPnlUsdt <= 0 && deltaOosProfitFactor <= 0) {
    evidenceReasons.push("Candidate did not outperform current production strategy out-of-sample.");
  }

  const minStatisticalEvidenceMet = evidenceReasons.length === 0;
  let verdict: SlEvaluationVerdict = "INSUFFICIENT_EVIDENCE";
  if (overfittingRisk === "HIGH" && candidateInSample.totalTrades >= 5) {
    verdict = "LIKELY_OVERFIT";
  } else if (candidateOutOfSample.totalTrades < minOosTrades) {
    verdict = "INSUFFICIENT_EVIDENCE";
  } else if (deltaOosNetPnlUsdt < 0 && candidateOutOfSample.expectancyNetUsdt < productionOutOfSample.expectancyNetUsdt) {
    verdict = "DETERIORATED";
  } else if (minStatisticalEvidenceMet) {
    verdict = "GENUINE_IMPROVEMENT";
  } else {
    verdict = "NO_EDGE";
  }

  const whatImproved: string[] = [];
  const whatDeteriorated: string[] = [];
  if (deltaOosNetPnlUsdt > 0) whatImproved.push(`OOS Net PnL beat production by +$${deltaOosNetPnlUsdt.toFixed(4)}.`);
  else if (deltaOosNetPnlUsdt < 0) whatDeteriorated.push(`OOS Net PnL lagged production by $${deltaOosNetPnlUsdt.toFixed(4)}.`);
  if (deltaOosProfitFactor > 0) whatImproved.push(`OOS Profit Factor improved by +${deltaOosProfitFactor.toFixed(2)}.`);
  else if (deltaOosProfitFactor < 0) whatDeteriorated.push(`OOS Profit Factor dropped by ${deltaOosProfitFactor.toFixed(2)}.`);
  if (deltaOosMaxDrawdownUsdt < 0) whatImproved.push(`OOS Max Drawdown decreased by $${Math.abs(deltaOosMaxDrawdownUsdt).toFixed(4)}.`);
  else if (deltaOosMaxDrawdownUsdt > 0) whatDeteriorated.push(`OOS Max Drawdown increased by +$${deltaOosMaxDrawdownUsdt.toFixed(4)}.`);

  const whySummary =
    verdict === "GENUINE_IMPROVEMENT"
      ? `Passed walk-forward OOS validation across ${foldDetails.length} folds with low overfitting gap (${overfittingGapPct.toFixed(1)}%) and p=${estimatedPValue.toFixed(3)}.`
      : verdict === "LIKELY_OVERFIT"
      ? `Strong in-sample fit collapsed out-of-sample (gap ${overfittingGapPct.toFixed(1)}%), indicating curve-fitting to historical noise.`
      : evidenceReasons[0] || "Did not clear statistical evidence gate.";

  const recommendedAction =
    verdict === "GENUINE_IMPROVEMENT"
      ? "Candidate is VALIDATED_READY. Manual review & explicit Promote action required (never auto-deployed)."
      : "Keep current production strategy active. Do NOT deploy this candidate.";

  return {
    id: makeId("sl_eval", nowMs),
    symbol: params.symbol.toUpperCase(),
    candidateVersionId: params.candidate.versionId,
    productionVersionId: params.production.versionId,
    barsAnalyzed: closed.length,
    folds: foldDetails.length,
    feeRatePerSide: feeRate,
    spreadPctApplied: spreadPct,
    slippageRatePerSide: slippageRate,
    candidateInSample,
    candidateOutOfSample,
    productionOutOfSample,
    deltaOosNetPnlUsdt,
    deltaOosProfitFactor,
    deltaOosExpectancyUsdt,
    deltaOosMaxDrawdownUsdt,
    overfittingGapPct,
    overfittingRisk,
    estimatedPValue,
    minStatisticalEvidenceMet,
    statisticalEvidenceReasons: evidenceReasons,
    verdict,
    foldDetails,
    evaluatedAtMs: nowMs,
    whatImproved: whatImproved.length ? whatImproved : ["No OOS metric outperformed production."],
    whatDeteriorated: whatDeteriorated.length ? whatDeteriorated : ["No OOS metric deteriorated vs production."],
    whySummary,
    recommendedAction,
  };
}

export function buildSelfLearningResponse(state: StoredSelfLearningState, nowMs: number = Date.now()) {
  const report = state.lastLearningReport ?? buildLearningReport(state, nowMs);
  return {
    ...state,
    lastLearningReport: report,
    immutableRiskLimits: IMMUTABLE_RISK_LIMITS,
  };
}

export async function logCompletedTradeToJournal(
  uid: string,
  vault: FreePlanStorageVault,
  req: {
    symbol: string;
    entryPrice: number;
    exitPrice: number;
    quantity: number;
    entryFeeUsdt?: number;
    exitFeeUsdt?: number;
    slippageUsdt?: number;
    rMultipleNet?: number;
    exitReason?: string;
    openedAtMs?: number;
    closedAtMs?: number;
    strategyVersionId?: string;
    snapshot: Partial<SlTradeMarketSnapshot>;
  }
) {
  const state = await vault.getSelfLearningState(uid);
  const nowMs = req.closedAtMs ?? Date.now();
  const openedAtMs = req.openedAtMs ?? nowMs - 30 * 60_000;
  const holdMinutes = Math.max(1, Math.round((nowMs - openedAtMs) / 60_000));
  const entryNotional = req.entryPrice * req.quantity;
  const exitNotional = req.exitPrice * req.quantity;
  const entryFee = req.entryFeeUsdt ?? entryNotional * 0.001;
  const exitFee = req.exitFeeUsdt ?? exitNotional * 0.001;
  const slippage = req.slippageUsdt ?? (entryNotional + exitNotional) * 0.0005;
  const totalCosts = entryFee + exitFee + slippage;
  const grossPnl = (req.exitPrice - req.entryPrice) * req.quantity;
  const netPnl = grossPnl - totalCosts;

  const atrPct = req.snapshot.atrPct ?? 1.2;
  const volatilityRegime: SlVolatilityRegime =
    req.snapshot.volatilityRegime ?? (atrPct > 3.0 ? "HIGH" : atrPct < 0.7 ? "LOW" : "NORMAL");
  const htfBias: SlHtfBias = req.snapshot.htfBias ?? "NEUTRAL";

  const snapshot: SlTradeMarketSnapshot = {
    htfBias,
    ema9: req.snapshot.ema9 ?? req.entryPrice,
    ema21: req.snapshot.ema21 ?? req.entryPrice,
    ema50: req.snapshot.ema50 ?? req.entryPrice,
    rsi14: req.snapshot.rsi14 ?? 50,
    macdHistogram: req.snapshot.macdHistogram ?? 0,
    atrPct,
    spreadPct: req.snapshot.spreadPct ?? 0.06,
    volumeSurgeRatio: req.snapshot.volumeSurgeRatio ?? 1.0,
    volatilityRegime,
    setupType: req.snapshot.setupType ?? "PULLBACK",
    pullbackConfirmed: req.snapshot.pullbackConfirmed ?? true,
    peakUnrealizedPct: req.snapshot.peakUnrealizedPct ?? 0,
    trailingActivated: req.snapshot.trailingActivated ?? false,
  };

  const exitReason = req.exitReason ?? "MANUAL_OR_OCO";
  const mistakes = detectTradeMistakes(snapshot, netPnl, slippage, entryNotional, holdMinutes, exitReason);
  const record: SlTradeJournalRecord = {
    id: makeId("sl_trd", nowMs),
    symbol: req.symbol.trim().toUpperCase(),
    strategyVersionId: req.strategyVersionId || state.productionVersionId,
    entryPrice: roundNum(req.entryPrice, 6),
    exitPrice: roundNum(req.exitPrice, 6),
    quantity: roundNum(req.quantity, 6),
    entryFeeUsdt: roundNum(entryFee, 5),
    exitFeeUsdt: roundNum(exitFee, 5),
    slippageUsdt: roundNum(slippage, 5),
    totalCostsUsdt: roundNum(totalCosts, 5),
    realizedGrossPnlUsdt: roundNum(grossPnl, 4),
    realizedNetPnlUsdt: roundNum(netPnl, 4),
    rMultipleNet: roundNum(req.rMultipleNet ?? (entryNotional > 0 ? netPnl / Math.max(0.01, entryNotional * 0.02) : 0), 2),
    isWinner: netPnl > 0,
    exitReason,
    holdMinutes,
    snapshot,
    mistakeFlags: mistakes,
    openedAtMs,
    closedAtMs: nowMs,
  };

  const nextState: StoredSelfLearningState = {
    ...state,
    tradeJournal: [record, ...state.tradeJournal].slice(0, 500),
  };
  nextState.lastLearningReport = buildLearningReport(nextState, nowMs);
  const saved = await vault.saveSelfLearningState(uid, nextState);
  return { trade: record, ...buildSelfLearningResponse(saved, nowMs) };
}

export async function createCandidateStrategyVersion(
  uid: string,
  vault: FreePlanStorageVault,
  req: {
    label: string;
    description?: string;
    params: Record<string, unknown>;
    createdBy?: "USER_MANUAL" | "AI_CANDIDATE_SANDBOXED";
  },
  nowMs: number = Date.now()
) {
  const state = await vault.getSelfLearningState(uid);
  const prod = state.versions.find((v) => v.versionId === state.productionVersionId) ?? state.versions[0];
  const { params } = sanitizeStrategyParams(req.params, prod.params);

  const nextNum = state.versions.length;
  const versionId = `v1.${nextNum}.0`;
  const newVersion: SlStrategyVersion = {
    versionId,
    label: (req.label || `Candidate ${versionId}`).trim().slice(0, 60),
    description: (req.description || "Candidate strategy awaiting walk-forward OOS validation.").trim().slice(0, 200),
    params,
    status: "CANDIDATE_UNTESTED", // NEVER auto-deployed or marked ready until validated!
    createdBy: req.createdBy === "AI_CANDIDATE_SANDBOXED" ? "AI_CANDIDATE_SANDBOXED" : "USER_MANUAL",
    createdAtMs: nowMs,
    lastValidatedAtMs: null,
    oosVerdict: null,
    oosNetPnlUsdt: null,
    oosProfitFactor: null,
    oosTradeCount: null,
    promotedAtMs: null,
  };

  const saved = await vault.saveSelfLearningState(uid, {
    ...state,
    versions: [newVersion, ...state.versions],
  });
  return { version: newVersion, ...buildSelfLearningResponse(saved, nowMs) };
}

export async function evaluateCandidateVersionLive(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  req: {
    symbol: string;
    candidateVersionId: string;
    folds?: number;
    spreadPctApplied?: number;
    feeRatePerSide?: number;
    slippageRatePerSide?: number;
    historicalCandles?: OHLCVCandle[];
  },
  nowMs: number = Date.now()
) {
  const state = await vault.getSelfLearningState(uid);
  const candidate = state.versions.find((v) => v.versionId === req.candidateVersionId);
  if (!candidate) {
    throw new Error(`Strategy version '${req.candidateVersionId}' not found.`);
  }
  const production = state.versions.find((v) => v.versionId === state.productionVersionId) ?? state.versions[0];
  const symbol = req.symbol.trim().toUpperCase();

  let candles = req.historicalCandles && req.historicalCandles.length > 0 ? req.historicalCandles : [];
  if (candles.length === 0) {
    const fetched = await client.getSpotKlines(symbol, "15m", 200, "MAINNET");
    candles = fetched.filter((c) => c.closeTime <= nowMs);
  }

  const evaluation = runWalkForwardEvaluation({
    symbol,
    candles,
    candidate,
    production,
    startingCapitalUsdt: state.startingCapitalUsdt,
    feeRatePerSide: req.feeRatePerSide,
    spreadPctApplied: req.spreadPctApplied,
    slippageRatePerSide: req.slippageRatePerSide,
    folds: req.folds,
    nowMs,
  });

  // Update candidate version validation status (NEVER auto-promotes to PRODUCTION!)
  const nextStatus =
    evaluation.verdict === "GENUINE_IMPROVEMENT"
      ? "VALIDATED_READY"
      : evaluation.verdict === "LIKELY_OVERFIT" || evaluation.verdict === "DETERIORATED"
      ? "REJECTED_OVERFIT"
      : "CANDIDATE_UNTESTED";

  const nextVersions = state.versions.map((v) =>
    v.versionId === candidate.versionId && v.status !== "PRODUCTION"
      ? {
          ...v,
          status: nextStatus as SlStrategyVersion["status"],
          lastValidatedAtMs: nowMs,
          oosVerdict: evaluation.verdict,
          oosNetPnlUsdt: evaluation.candidateOutOfSample.netPnlUsdt,
          oosProfitFactor: evaluation.candidateOutOfSample.profitFactor,
          oosTradeCount: evaluation.candidateOutOfSample.totalTrades,
        }
      : v
  );

  const saved = await vault.saveSelfLearningState(uid, {
    ...state,
    versions: nextVersions,
    evaluations: [evaluation, ...state.evaluations].slice(0, 50),
  });
  return { evaluation, ...buildSelfLearningResponse(saved, nowMs) };
}

export async function promoteStrategyVersion(
  uid: string,
  vault: FreePlanStorageVault,
  versionId: string,
  nowMs: number = Date.now()
) {
  const state = await vault.getSelfLearningState(uid);
  const target = state.versions.find((v) => v.versionId === versionId);
  if (!target) {
    throw new Error(`Strategy version '${versionId}' not found.`);
  }
  if (target.versionId === state.productionVersionId) {
    return buildSelfLearningResponse(state, nowMs);
  }
  // HARD GUARD: Never allow deploying an untested, overfit, or statistically unvalidated strategy!
  if (target.status !== "VALIDATED_READY" || target.oosVerdict !== "GENUINE_IMPROVEMENT") {
    const blockedEvent = {
      id: makeId("sl_blk", nowMs),
      action: "BLOCKED_UNTESTED" as const,
      fromVersionId: state.productionVersionId,
      toVersionId: target.versionId,
      reason: `Blocked promotion of ${target.versionId}: status=${target.status}, verdict=${target.oosVerdict || "UNTESTED"}. Pass walk-forward OOS validation first.`,
      timestampMs: nowMs,
    };
    const saved = await vault.saveSelfLearningState(uid, {
      ...state,
      promotionHistory: [blockedEvent, ...state.promotionHistory].slice(0, 100),
    });
    throw new Error(blockedEvent.reason + (saved ? "" : ""));
  }

  const prevProdId = state.productionVersionId;
  const nextVersions = state.versions.map((v) => {
    if (v.versionId === prevProdId) return { ...v, status: "ARCHIVED" as const };
    if (v.versionId === target.versionId) return { ...v, status: "PRODUCTION" as const, promotedAtMs: nowMs };
    return v;
  });

  const saved = await vault.saveSelfLearningState(uid, {
    ...state,
    productionVersionId: target.versionId,
    versions: nextVersions,
    promotionHistory: [
      {
        id: makeId("sl_pro", nowMs),
        action: "PROMOTE" as const,
        fromVersionId: prevProdId,
        toVersionId: target.versionId,
        reason: `Manually promoted after GENUINE_IMPROVEMENT OOS validation (PF=${target.oosProfitFactor}, net=$${target.oosNetPnlUsdt}).`,
        timestampMs: nowMs,
      },
      ...state.promotionHistory,
    ].slice(0, 100),
  });
  return buildSelfLearningResponse(saved, nowMs);
}

export async function rollbackStrategyVersion(
  uid: string,
  vault: FreePlanStorageVault,
  targetVersionId: string,
  nowMs: number = Date.now()
) {
  const state = await vault.getSelfLearningState(uid);
  const target = state.versions.find((v) => v.versionId === targetVersionId);
  if (!target) {
    throw new Error(`Rollback target '${targetVersionId}' not found.`);
  }
  if (target.status !== "ARCHIVED" && target.status !== "PRODUCTION" && target.versionId !== "v1.0.0") {
    throw new Error(`Cannot rollback to unvalidated version '${targetVersionId}' (status=${target.status}). Only previously deployed or v1.0.0 baseline versions are valid rollback targets.`);
  }

  const prevProdId = state.productionVersionId;
  const nextVersions = state.versions.map((v) => {
    if (v.versionId === prevProdId && v.versionId !== target.versionId) return { ...v, status: "ARCHIVED" as const };
    if (v.versionId === target.versionId) return { ...v, status: "PRODUCTION" as const, promotedAtMs: nowMs };
    return v;
  });

  const saved = await vault.saveSelfLearningState(uid, {
    ...state,
    productionVersionId: target.versionId,
    versions: nextVersions,
    promotionHistory: [
      {
        id: makeId("sl_rbk", nowMs),
        action: "ROLLBACK" as const,
        fromVersionId: prevProdId,
        toVersionId: target.versionId,
        reason: `Manual rollback from ${prevProdId} to ${target.versionId}.`,
        timestampMs: nowMs,
      },
      ...state.promotionHistory,
    ].slice(0, 100),
  });
  return buildSelfLearningResponse(saved, nowMs);
}
