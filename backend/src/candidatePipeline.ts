import {
  EligibilityAccountConfig,
  EligibilityReport,
  evaluateMarketEligibilityBatch,
  evaluateSymbolEligibility,
} from "./eligibilityChecker";
import { AiDecision, AiSetupType, StrategyRulePromptDto } from "./geminiAgent";
import { DeterministicRiskEngine, EngineRuntimeSnapshot, RiskConfig, RiskValidationResult } from "./riskEngine";
import { computeEmaSeries, OHLCVCandle, TechnicalSnapshot } from "./technicalAnalysis";

export type CandidateStatus =
  | "SELECTED"
  | "EXECUTED"
  | "STANDBY_VALID"
  | "REJECTED_TECHNICAL"
  | "REJECTED_STRATEGY"
  | "REJECTED_ELIGIBILITY"
  | "REJECTED_RISK";

export interface RankedCandidateEvaluation {
  rank: number;
  symbol: string;
  direction: "LONG" | "SHORT" | "NO_TRADE";
  confidence: number;
  signalScore: number;
  entryPrice: number;
  stopLoss: number;
  takeProfit: number;
  riskRewardRatio: number;
  positionFraction: number;
  recommendedLeverage: number;
  setupType: AiSetupType;
  source: "AI" | "QUANT";
  technicalValid: boolean;
  technicalReason: string;
  strategyPassed: boolean;
  strategyReason: string;
  executionEligible: boolean;
  eligibilityReason: string;
  minRequiredCapitalUsdt: number;
  estimatedNotionalUsdt: number;
  computedOrderNotionalUsdt?: number;
  computedQuantity?: number;
  minNotional?: number;
  minQty?: number;
  stepSize?: number;
  atrPct?: number;
  adx14?: number;
  rsi14?: number;
  trendBias?: string;
  htfTrendBias?: string;
  fundingRatePct?: number;
  riskApproved: boolean;
  riskReason: string;
  status: CandidateStatus;
  rejectionReason: string;
  technicalSummary: string;
  reasoning: string;
}

export interface RankedSelectionReport {
  totalMarketsAnalyzed: number;
  deepAnalyzedCount: number;
  validLongCount: number;
  validShortCount: number;
  rejectedCount: number;
  executionStatus: string;
  selectedSymbol: string | null;
  selectedDirection: string | null;
  selectedReason: string;
  candidates: RankedCandidateEvaluation[];
}

export interface RankedPipelineResult {
  report: RankedSelectionReport;
  selectedDecision: AiDecision;
  selectedValidation: RiskValidationResult;
  selectedCandidate: RankedCandidateEvaluation | null;
}

/**
 * Selects a balanced deep-scan pool from all scanned markets WITHOUT filtering out
 * strong technical setups based on wallet balance:
 * - Watchlist / pinned pairs
 * - Top liquid momentum movers across the 60 screened USD-M Futures markets
 * - Lowest-capital-requirement contracts so affordable pairs are also covered
 */
export function selectBroadScanPool<
  T extends { symbol: string; lastPrice: number; priceChangePercent: number; quoteVolume: number }
>(
  rankedTickers: T[],
  filtersMap: Map<string, { minNotional: number; minQty: number; stepSize: number }>,
  eligibilityCfg: EligibilityAccountConfig,
  maxCandidates = 24
): T[] {
  // Screen ALL loaded valid TRADING perpetual markets dynamically without a hardcoded 60-market cap.
  const screened = rankedTickers;
  if (screened.length === 0) return [];
  if (screened.length <= maxCandidates) return screened;

  const picked: T[] = [];
  const seen = new Set<string>();
  const addTicker = (t: T | undefined) => {
    if (!t) return;
    const sym = t.symbol.toUpperCase();
    if (seen.has(sym)) return;
    seen.add(sym);
    picked.push(t);
  };

  // 1. Balanced directional momentum movers (top gainers + top losers) so LONG & SHORT opportunities compete fairly
  const gainers = [...screened]
    .filter((t) => t.priceChangePercent > 0)
    .sort((a, b) => b.priceChangePercent * Math.log10(b.quoteVolume + 10) - a.priceChangePercent * Math.log10(a.quoteVolume + 10));
  const losers = [...screened]
    .filter((t) => t.priceChangePercent < 0)
    .sort((a, b) => Math.abs(b.priceChangePercent) * Math.log10(b.quoteVolume + 10) - Math.abs(a.priceChangePercent) * Math.log10(a.quoteVolume + 10));

  const momentumQuota = Math.min(maxCandidates, Math.max(8, Math.ceil(maxCandidates * 0.4)));
  let gi = 0;
  let li = 0;
  while (picked.length < momentumQuota && (gi < gainers.length || li < losers.length)) {
    if (gi < gainers.length) addTicker(gainers[gi++]);
    if (picked.length >= momentumQuota) break;
    if (li < losers.length) addTicker(losers[li++]);
  }

  // 2. Top 24h volume liquidity leaders across the market
  const liquidityQuota = Math.min(maxCandidates, picked.length + Math.max(4, Math.ceil(maxCandidates * 0.25)));
  const byVol = [...screened].sort((a, b) => b.quoteVolume - a.quoteVolume);
  for (const t of byVol) {
    if (picked.length >= liquidityQuota) break;
    addTicker(t);
  }

  // 3. Lowest-capital-requirement contracts across all screened liquid pairs so small balances find affordable candidates
  if (filtersMap.size > 0 && picked.length < maxCandidates) {
    const prelim = evaluateMarketEligibilityBatch(
      screened.map((t) => {
        const f = filtersMap.get(t.symbol.toUpperCase());
        return {
          symbol: t.symbol,
          lastPrice: t.lastPrice,
          minNotional: f?.minNotional ?? 5.0,
          minQty: f?.minQty ?? 0,
          stepSize: f?.stepSize ?? 0.001,
          atrPct: 0.6,
          quantScore: 0,
        };
      }),
      eligibilityCfg
    );
    const bySymbol = new Map(screened.map((t) => [t.symbol.toUpperCase(), t]));
    const byCost = [...prelim.results].sort((a, b) => {
      if (a.eligible !== b.eligible) return a.eligible ? -1 : 1;
      if (Math.abs(a.minRequiredCapitalUsdt - b.minRequiredCapitalUsdt) > 0.05) {
        return a.minRequiredCapitalUsdt - b.minRequiredCapitalUsdt;
      }
      const volA = bySymbol.get(a.symbol.toUpperCase())?.quoteVolume ?? 0;
      const volB = bySymbol.get(b.symbol.toUpperCase())?.quoteVolume ?? 0;
      return volB - volA;
    });
    for (const row of byCost) {
      if (picked.length >= maxCandidates) break;
      addTicker(bySymbol.get(row.symbol.toUpperCase()));
    }
  }

  for (const t of screened) {
    if (picked.length >= maxCandidates) break;
    addTicker(t);
  }
  return picked.slice(0, maxCandidates);
}

export function evaluateStrategyRulesDeterministic(
  decision: Pick<AiDecision, "action" | "symbol">,
  strategyRules: StrategyRulePromptDto[],
  candlesForSymbol: OHLCVCandle[],
  snapForSymbol: TechnicalSnapshot | undefined
): string | null {
  const isDirectional = decision.action === "LONG" || decision.action === "SHORT";
  if (!isDirectional || strategyRules.length === 0) return null;
  const applicable = strategyRules.filter((r) => r.symbol === decision.symbol || r.symbol === "ALL");
  if (applicable.length === 0) return null;
  const rulesToCheck = applicable;
  if (!snapForSymbol) return null;

  const closes = candlesForSymbol.map((c) => c.close);
  const anySatisfied = rulesToCheck.some((r) => {
    let fastNow = snapForSymbol.ema9;
    let slowNow = snapForSymbol.ema21;
    if (closes.length >= 20) {
      const fast = computeEmaSeries(closes, r.fastEma);
      const slow = computeEmaSeries(closes, r.slowEma);
      fastNow = fast[fast.length - 1] ?? snapForSymbol.lastPrice;
      slowNow = slow[slow.length - 1] ?? snapForSymbol.lastPrice;
    }
    if (decision.action === "LONG") {
      const emaOk = fastNow > slowNow;
      const rsiOk = snapForSymbol.rsi14 <= r.rsiBuyMax;
      const macdOk = !r.requireMacd || snapForSymbol.macdLine >= snapForSymbol.macdSignal;
      const vwapOk = !r.requireVwap || snapForSymbol.lastPrice >= snapForSymbol.vwap;
      return emaOk && rsiOk && macdOk && vwapOk;
    } else {
      const emaOk = fastNow < slowNow;
      const rsiShortFloor = Math.min(52, 100 - r.rsiBuyMax);
      const rsiOk = snapForSymbol.rsi14 >= rsiShortFloor;
      const macdOk = !r.requireMacd || snapForSymbol.macdLine <= snapForSymbol.macdSignal;
      const vwapOk = !r.requireVwap || snapForSymbol.lastPrice <= snapForSymbol.vwap;
      return emaOk && rsiOk && macdOk && vwapOk;
    }
  });
  return anySatisfied
    ? null
    : `Active strategy rules (${rulesToCheck.map((r) => r.name).join(", ")}) not satisfied for ${decision.action} ${decision.symbol}.`;
}

export function buildQuantCandidateFromSnapshot(
  snap: TechnicalSnapshot,
  maxLev: number,
  minConfidence: number,
  minRr: number
): AiDecision {
  const entry = snap.lastPrice;
  const atr = snap.atr14 > 0 ? snap.atr14 : entry * (Math.max(0.5, snap.atrPct) / 100);
  const maxSafeDist = entry * Math.max(0.008, (maxLev > 1 ? 0.7 / maxLev : 0.08));
  const stopDist = Math.min(maxSafeDist, Math.max(entry * 0.004, atr * 1.6));
  const targetRr = Math.max(minRr, 2.0);
  const targetDist = stopDist * targetRr;

  const bullSignal =
    snap.quantScore >= 24 &&
    (snap.emaAlignment === "BULL_STACK" || (snap.lastPrice > snap.ema21 && snap.macdLine >= snap.macdSignal));
  const bearSignal =
    snap.quantScore <= -24 &&
    (snap.emaAlignment === "BEAR_STACK" || (snap.lastPrice < snap.ema21 && snap.macdLine <= snap.macdSignal));

  let action: "LONG" | "SHORT" | "NO_TRADE" = "NO_TRADE";
  let setupType: AiSetupType = "NONE";
  let sl = 0;
  let tp = 0;
  let reason = "";

  if (snap.atrPct < 0.15 || snap.atrPct > 9.0) {
    reason = `Volatility out of safe range (ATR ${snap.atrPct.toFixed(2)}%).`;
  } else if (bullSignal && !bearSignal) {
    const extremeReversalLong = snap.bbPercentB <= 0.25 && snap.macdLine >= snap.macdSignal;
    if (snap.htfTrendBias === "BEARISH" && !extremeReversalLong && snap.adx14 >= 22) {
      reason = `1h bullish bias conflicts with 4h BEARISH HTF (ADX ${snap.adx14.toFixed(1)}, BB %B ${snap.bbPercentB.toFixed(2)}).`;
    } else if (snap.adx14 < 15 || (snap.adx14 < 18 && Math.abs(snap.quantScore) < 28 && snap.volumeSurgeRatio < 1.25 && snap.bbPercentB > 0.15)) {
      reason = `Choppy regime (ADX ${snap.adx14.toFixed(1)} < 18, score ${snap.quantScore}, vol ${snap.volumeSurgeRatio.toFixed(2)}x).`;
    } else if (snap.fundingRatePct > 0.08) {
      reason = `Crowded long funding (${snap.fundingRatePct.toFixed(4)}% > +0.08%).`;
    } else {
      action = "LONG";
      setupType = snap.adx14 >= 22 ? "TREND_CONTINUATION" : snap.bbPercentB <= 0.25 ? "MEAN_REVERSION" : "PULLBACK_RECLAIM";
      sl = Number((entry - stopDist).toFixed(6));
      tp = Number((entry + targetDist).toFixed(6));
      reason = `Bullish alignment (EMA=${snap.emaAlignment}, ADX=${snap.adx14.toFixed(1)}, 4h=${snap.htfTrendBias}, Score=${snap.quantScore}).`;
    }
  } else if (bearSignal && !bullSignal) {
    const extremeReversalShort = snap.bbPercentB >= 0.75 && snap.macdLine <= snap.macdSignal;
    if (snap.htfTrendBias === "BULLISH" && !extremeReversalShort && snap.adx14 >= 22) {
      reason = `1h bearish bias conflicts with 4h BULLISH HTF (ADX ${snap.adx14.toFixed(1)}, BB %B ${snap.bbPercentB.toFixed(2)}).`;
    } else if (snap.adx14 < 15 || (snap.adx14 < 18 && Math.abs(snap.quantScore) < 28 && snap.volumeSurgeRatio < 1.25 && snap.bbPercentB < 0.85)) {
      reason = `Choppy regime (ADX ${snap.adx14.toFixed(1)} < 18, score ${snap.quantScore}, vol ${snap.volumeSurgeRatio.toFixed(2)}x).`;
    } else if (snap.fundingRatePct < -0.08) {
      reason = `Crowded short funding (${snap.fundingRatePct.toFixed(4)}% < -0.08%).`;
    } else {
      action = "SHORT";
      setupType = snap.adx14 >= 22 ? "TREND_CONTINUATION" : snap.bbPercentB >= 0.75 ? "MEAN_REVERSION" : "PULLBACK_RECLAIM";
      sl = Number((entry + stopDist).toFixed(6));
      tp = Number((entry - targetDist).toFixed(6));
      reason = `Bearish alignment (EMA=${snap.emaAlignment}, ADX=${snap.adx14.toFixed(1)}, 4h=${snap.htfTrendBias}, Score=${snap.quantScore}).`;
    }
  } else {
    reason = `Mixed / weak signal (Score=${snap.quantScore}, EMA=${snap.emaAlignment}, ADX=${snap.adx14.toFixed(1)}, RSI=${snap.rsi14.toFixed(1)}).`;
  }

  const htfAligned =
    (action === "LONG" && snap.htfTrendBias === "BULLISH") ||
    (action === "SHORT" && snap.htfTrendBias === "BEARISH");
  const htfBonus = htfAligned ? 0.07 : snap.htfTrendBias === "NEUTRAL" ? 0.03 : 0.0;

  // Honest calibrated confidence without penalizing NEUTRAL higher-timeframe consolidation
  const rawConf =
    action === "NO_TRADE"
      ? Math.min(minConfidence - 0.12, Math.max(0.25, 0.30 + Math.abs(snap.quantScore) * 0.004))
      : Math.min(
          0.92,
          0.54 +
            Math.min(0.22, Math.abs(snap.quantScore) * 0.0032) +
            (snap.adx14 >= 22 ? 0.08 : 0.03) +
            htfBonus +
            (snap.volumeSurgeRatio >= 1.2 ? 0.04 : 0.0)
        );
  const confidence = Number(Math.max(0.1, Math.min(0.95, rawConf)).toFixed(2));

  return {
    action,
    symbol: snap.symbol,
    confidence,
    entryPrice: entry,
    stopLoss: sl,
    takeProfit: tp,
    positionFraction: action === "NO_TRADE" ? 0 : 0.25,
    setupType,
    recommendedLeverage: maxLev,
    technicalSummary: `1h=${snap.trendBias}, 4h=${snap.htfTrendBias}, EMA=${snap.emaAlignment}, ADX=${snap.adx14.toFixed(1)}, RSI=${snap.rsi14.toFixed(1)}, Score=${snap.quantScore}`,
    reasoning: reason,
    rejectedPairs: [],
  };
}

function computeCandidateSignalScore(
  decision: AiDecision,
  snap: TechnicalSnapshot | undefined,
  rr: number
): number {
  const isDir = decision.action === "LONG" || decision.action === "SHORT";
  const baseConf = decision.confidence * 45;
  const quantBonus = snap ? Math.min(25, Math.abs(snap.quantScore) * 0.25) : 10;
  const alignBonus =
    snap &&
    ((decision.action === "LONG" && snap.emaAlignment === "BULL_STACK") ||
      (decision.action === "SHORT" && snap.emaAlignment === "BEAR_STACK"))
      ? 10
      : 2;
  const htfBonus =
    snap &&
    ((decision.action === "LONG" && snap.htfTrendBias === "BULLISH") ||
      (decision.action === "SHORT" && snap.htfTrendBias === "BEARISH"))
      ? 6
      : 0;
  const adxBonus = snap ? Math.min(8, snap.adx14 * 0.2) : 3;
  const volBonus = snap ? Math.min(4, snap.volumeSurgeRatio * 1.5) : 1;
  const liqBonus = snap && snap.quoteVolume24h > 0 ? Math.min(4, Math.max(0, Math.log10(snap.quoteVolume24h) - 6)) : 1;
  const rrBonus = isDir ? Math.min(6, rr * 2) : 0;
  const raw = (isDir ? 0 : -40) + baseConf + quantBonus + alignBonus + htfBonus + adxBonus + volBonus + liqBonus + rrBonus;
  return Number(Math.max(0, Math.min(100, raw)).toFixed(1));
}

function validateTechnicalAndStrategy(
  decision: AiDecision,
  source: "AI" | "QUANT",
  snap: TechnicalSnapshot | undefined,
  candles: OHLCVCandle[],
  strategyRules: StrategyRulePromptDto[],
  minConfidence: number,
  minRiskRewardRatio: number
): {
  direction: "LONG" | "SHORT" | "NO_TRADE";
  rr: number;
  technicalValid: boolean;
  technicalReason: string;
  strategyPassed: boolean;
  strategyReason: string;
} {
  const rawAct = decision.action.toUpperCase();
  const direction: "LONG" | "SHORT" | "NO_TRADE" =
    rawAct === "LONG" || rawAct === "BUY"
      ? "LONG"
      : rawAct === "SHORT" || rawAct === "SELL"
      ? "SHORT"
      : "NO_TRADE";

  if (direction === "NO_TRADE") {
    return {
      direction: "NO_TRADE",
      rr: 0,
      technicalValid: false,
      technicalReason: decision.reasoning || "No valid directional signal (NO_TRADE).",
      strategyPassed: false,
      strategyReason: "Signal direction is NO_TRADE.",
    };
  }

  const entry = decision.entryPrice > 0 ? decision.entryPrice : snap?.lastPrice ?? 0;
  const sl = decision.stopLoss;
  const tp = decision.takeProfit;
  let rr = 0;

  if (entry <= 0 || sl <= 0 || tp <= 0) {
    return {
      direction,
      rr: 0,
      technicalValid: false,
      technicalReason: "Invalid entry, stop-loss, or take-profit levels.",
      strategyPassed: false,
      strategyReason: "Missing directional SL/TP price geometry.",
    };
  }

  if (direction === "LONG") {
    if (sl >= entry || tp <= entry) {
      return {
        direction,
        rr: 0,
        technicalValid: false,
        technicalReason: "LONG requires StopLoss < Entry < TakeProfit.",
        strategyPassed: false,
        strategyReason: "Invalid LONG geometry.",
      };
    }
    rr = Number(((tp - entry) / (entry - sl)).toFixed(2));
  } else {
    if (sl <= entry || tp >= entry) {
      return {
        direction,
        rr: 0,
        technicalValid: false,
        technicalReason: "SHORT requires TakeProfit < Entry < StopLoss.",
        strategyPassed: false,
        strategyReason: "Invalid SHORT geometry.",
      };
    }
    rr = Number(((entry - tp) / (sl - entry)).toFixed(2));
  }

  if (decision.confidence < minConfidence) {
    return {
      direction,
      rr,
      technicalValid: false,
      technicalReason: `Confidence ${(decision.confidence * 100).toFixed(0)}% below threshold ${(minConfidence * 100).toFixed(0)}%.`,
      strategyPassed: false,
      strategyReason: `Confidence gate failed (${(decision.confidence * 100).toFixed(0)}% < ${(minConfidence * 100).toFixed(0)}%).`,
    };
  }

  if (rr < minRiskRewardRatio) {
    return {
      direction,
      rr,
      technicalValid: false,
      technicalReason: `R:R ${rr.toFixed(2)} below minimum ${minRiskRewardRatio.toFixed(2)}.`,
      strategyPassed: false,
      strategyReason: `R:R ${rr.toFixed(2)} < ${minRiskRewardRatio.toFixed(2)}.`,
    };
  }

  if (source === "QUANT" && snap) {
    if (snap.atrPct < 0.15 || snap.atrPct > 9.0) {
      return {
        direction,
        rr,
        technicalValid: true,
        technicalReason: `${direction} setup identified (Conf ${(decision.confidence * 100).toFixed(0)}%, R:R 1:${rr.toFixed(2)}).`,
        strategyPassed: false,
        strategyReason: `Volatility regime blocked: ATR ${snap.atrPct.toFixed(2)}% outside 0.15%..9.0%.`,
      };
    }
    const htfOpposing =
      (direction === "SHORT" && snap.htfTrendBias === "BULLISH") ||
      (direction === "LONG" && snap.htfTrendBias === "BEARISH");
    const validReversal = direction === "SHORT" ? snap.bbPercentB >= 0.75 : snap.bbPercentB <= 0.25;
    if (htfOpposing && !validReversal && snap.adx14 >= 22) {
      return {
        direction,
        rr,
        technicalValid: true,
        technicalReason: `${direction} setup identified (Conf ${(decision.confidence * 100).toFixed(0)}%, R:R 1:${rr.toFixed(2)}).`,
        strategyPassed: false,
        strategyReason: `4h HTF bias (${snap.htfTrendBias}) opposes ${direction} (ADX=${snap.adx14.toFixed(1)}, BB %B=${snap.bbPercentB.toFixed(2)}).`,
      };
    }
    if (!htfOpposing && (snap.adx14 < 15 || (snap.adx14 < 18 && Math.abs(snap.quantScore) < 26 && snap.volumeSurgeRatio < 1.25))) {
      return {
        direction,
        rr,
        technicalValid: true,
        technicalReason: `${direction} setup identified (Conf ${(decision.confidence * 100).toFixed(0)}%, R:R 1:${rr.toFixed(2)}).`,
        strategyPassed: false,
        strategyReason: `Choppy low-momentum regime (ADX ${snap.adx14.toFixed(1)}, Score ${snap.quantScore}, Vol ${snap.volumeSurgeRatio.toFixed(2)}x).`,
      };
    }
    if ((direction === "LONG" && snap.fundingRatePct > 0.08) || (direction === "SHORT" && snap.fundingRatePct < -0.08)) {
      return {
        direction,
        rr,
        technicalValid: true,
        technicalReason: `${direction} setup identified.`,
        strategyPassed: false,
        strategyReason: `Crowded funding (${snap.fundingRatePct.toFixed(4)}%).`,
      };
    }
  }

  const ruleFailure = evaluateStrategyRulesDeterministic(
    { action: direction, symbol: decision.symbol },
    strategyRules,
    candles,
    snap
  );
  if (ruleFailure) {
    return {
      direction,
      rr,
      technicalValid: true,
      technicalReason: `${direction} setup identified (Conf ${(decision.confidence * 100).toFixed(0)}%, R:R 1:${rr.toFixed(2)}).`,
      strategyPassed: false,
      strategyReason: ruleFailure,
    };
  }

  return {
    direction,
    rr,
    technicalValid: true,
    technicalReason: `${direction} technical setup valid (Conf ${(decision.confidence * 100).toFixed(0)}%, R:R 1:${rr.toFixed(2)}).`,
    strategyPassed: true,
    strategyReason: `All strategy & multi-TF conditions passed (${direction} ${decision.symbol}).`,
  };
}

export function evaluateRankedCandidatesPipeline(params: {
  totalMarketsAnalyzed: number;
  allSnapshots: TechnicalSnapshot[];
  aiDecisions: AiDecision[];
  filtersMap: Map<string, { minNotional: number; minQty: number; stepSize: number }>;
  eligibilityReport: EligibilityReport;
  eligibilityCfg: EligibilityAccountConfig;
  strategyRules: StrategyRulePromptDto[];
  klines1hMap: Map<string, OHLCVCandle[]>;
  riskEngine: DeterministicRiskEngine;
  riskConfigBase: Omit<RiskConfig, "minNotionalUsdt" | "minQty" | "stepSize">;
  runtimeSnapshot: EngineRuntimeSnapshot;
  minConfidence: number;
  minRiskRewardRatio: number;
  futuresLeverage: number;
  noLeverageMode?: boolean;
  nowMs?: number;
}): RankedPipelineResult {
  const {
    totalMarketsAnalyzed,
    allSnapshots,
    aiDecisions,
    filtersMap,
    eligibilityReport,
    eligibilityCfg,
    strategyRules,
    klines1hMap,
    riskEngine,
    riskConfigBase,
    runtimeSnapshot,
    minConfidence,
    minRiskRewardRatio,
    futuresLeverage,
    noLeverageMode = false,
    nowMs = Date.now(),
  } = params;

  const effectiveCeilingLev = noLeverageMode ? 1 : Math.min(20, Math.max(1, Math.round(futuresLeverage || 5)));
  const snapBySym = new Map(allSnapshots.map((s) => [s.symbol.toUpperCase(), s]));
  const eligBySym = new Map(eligibilityReport.results.map((r) => [r.symbol.toUpperCase(), r]));
  const merged = new Map<string, { decision: AiDecision; source: "AI" | "QUANT" }>();

  for (const d of aiDecisions) {
    const sym = d.symbol.toUpperCase();
    if (!merged.has(sym)) {
      const clampedLev = noLeverageMode ? 1 : Math.min(effectiveCeilingLev, Math.max(1, d.recommendedLeverage || effectiveCeilingLev));
      merged.set(sym, { decision: { ...d, symbol: sym, recommendedLeverage: clampedLev }, source: "AI" });
    }
  }
  for (const s of allSnapshots) {
    const sym = s.symbol.toUpperCase();
    if (!merged.has(sym)) {
      merged.set(sym, {
        decision: buildQuantCandidateFromSnapshot(s, effectiveCeilingLev, minConfidence, minRiskRewardRatio),
        source: "QUANT",
      });
    }
  }

  // Build sortable candidate entries with INDEPENDENT Technical vs Eligibility evaluations
  const preliminary = Array.from(merged.values()).map(({ decision, source }) => {
    const sym = decision.symbol.toUpperCase();
    const snap = snapBySym.get(sym);
    const candles = klines1hMap.get(sym) || [];
    const tech = validateTechnicalAndStrategy(
      decision,
      source,
      snap,
      candles,
      strategyRules,
      minConfidence,
      minRiskRewardRatio
    );

    const f = filtersMap.get(sym);
    const stopDistPct =
      tech.direction !== "NO_TRADE" && decision.entryPrice > 0 && decision.stopLoss > 0
        ? Math.abs(decision.entryPrice - decision.stopLoss) / decision.entryPrice
        : undefined;
    const exactElig =
      stopDistPct !== undefined && snap
        ? evaluateSymbolEligibility(
            {
              symbol: sym,
              lastPrice: decision.entryPrice > 0 ? decision.entryPrice : snap.lastPrice,
              minNotional: f?.minNotional ?? 5.0,
              minQty: f?.minQty ?? 0,
              stepSize: f?.stepSize ?? 0.001,
              atrPct: snap.atrPct,
              explicitStopDistancePct: stopDistPct,
              quantScore: snap.quantScore,
            },
            eligibilityCfg
          )
        : eligBySym.get(sym) ??
          evaluateSymbolEligibility(
            {
              symbol: sym,
              lastPrice: decision.entryPrice > 0 ? decision.entryPrice : snap?.lastPrice ?? 0,
              minNotional: f?.minNotional ?? 5.0,
              minQty: f?.minQty ?? 0,
              stepSize: f?.stepSize ?? 0.001,
              atrPct: snap?.atrPct ?? 1.2,
              quantScore: snap?.quantScore ?? 0,
            },
            eligibilityCfg
          );

    const signalScore = computeCandidateSignalScore(decision, snap, tech.rr);
    return {
      decision,
      source,
      snap,
      tech,
      exactElig,
      filterMinNotional: f?.minNotional ?? exactElig.exchangeMinNotionalUsdt,
      filterMinQty: f?.minQty ?? exactElig.minQty,
      filterStepSize: f?.stepSize ?? 0.001,
      signalScore,
    };
  });

  // Sort strictly by descending signal quality:
  // 1) Valid technical + strategy signals first
  // 2) Within valid signals, AI-vetted opportunities rank ahead of unvetted secondary QUANT fallbacks
  // 3) Directional signals over NO_TRADE
  // 4) Highest signalScore & confidence
  preliminary.sort((a, b) => {
    const aValidTech = a.tech.technicalValid && a.tech.strategyPassed ? 1 : 0;
    const bValidTech = b.tech.technicalValid && b.tech.strategyPassed ? 1 : 0;
    if (aValidTech !== bValidTech) return bValidTech - aValidTech;

    if (aValidTech === 1 && bValidTech === 1 && a.source !== b.source) {
      return a.source === "AI" ? -1 : 1;
    }

    const aDir = a.tech.direction !== "NO_TRADE" ? 1 : 0;
    const bDir = b.tech.direction !== "NO_TRADE" ? 1 : 0;
    if (aDir !== bDir) return bDir - aDir;

    if (Math.abs(b.signalScore - a.signalScore) > 0.05) return b.signalScore - a.signalScore;
    if (Math.abs(b.decision.confidence - a.decision.confidence) > 0.001) {
      return b.decision.confidence - a.decision.confidence;
    }
    return (b.snap?.quoteVolume24h ?? 0) - (a.snap?.quoteVolume24h ?? 0);
  });

  let selectedCandidate: RankedCandidateEvaluation | null = null;
  let selectedDecision: AiDecision | null = null;
  let selectedValidation: RiskValidationResult | null = null;

  const evaluated: RankedCandidateEvaluation[] = preliminary.map((item, idx) => {
    const rank = idx + 1;
    const { decision, source, snap, tech, exactElig, filterMinNotional, filterMinQty, filterStepSize, signalScore } = item;

    let riskRes: RiskValidationResult = {
      approved: false,
      reason: "Skipped before risk check.",
      computedOrderNotionalUsdt: 0,
      computedQuantity: 0,
      riskRewardRatio: tech.rr,
      effectiveLeverage: effectiveCeilingLev,
    };

    let status: CandidateStatus;
    let rejectionReason = "";

    if (!tech.technicalValid) {
      status = "REJECTED_TECHNICAL";
      rejectionReason = tech.technicalReason;
    } else if (!tech.strategyPassed) {
      status = "REJECTED_STRATEGY";
      rejectionReason = tech.strategyReason;
    } else if (!exactElig.eligible) {
      status = "REJECTED_ELIGIBILITY";
      rejectionReason = exactElig.rejectionReason;
    } else {
      riskRes = riskEngine.validateProposal(
        {
          ...decision,
          action: tech.direction,
        },
        {
          ...riskConfigBase,
          futuresLeverage: effectiveCeilingLev,
          noLeverageMode,
          minNotionalUsdt: filterMinNotional,
          minQty: filterMinQty,
          stepSize: filterStepSize,
        },
        runtimeSnapshot,
        nowMs
      );
      if (!riskRes.approved) {
        status = "REJECTED_RISK";
        rejectionReason = riskRes.reason;
      } else if (selectedCandidate === null) {
        status = "SELECTED";
        selectedDecision = { ...decision, action: tech.direction };
        selectedValidation = riskRes;
      } else {
        status = "STANDBY_VALID";
        rejectionReason = `Valid backup candidate (#${rank}); higher-ranked ${selectedCandidate.symbol} selected first.`;
      }
    }

    const row: RankedCandidateEvaluation = {
      rank,
      symbol: decision.symbol,
      direction: tech.direction,
      confidence: decision.confidence,
      signalScore,
      entryPrice: decision.entryPrice,
      stopLoss: decision.stopLoss,
      takeProfit: decision.takeProfit,
      riskRewardRatio: tech.rr,
      positionFraction: decision.positionFraction,
      recommendedLeverage: noLeverageMode ? 1 : decision.recommendedLeverage || effectiveCeilingLev,
      setupType: decision.setupType || "NONE",
      source,
      technicalValid: tech.technicalValid,
      technicalReason: tech.technicalReason,
      strategyPassed: tech.strategyPassed,
      strategyReason: tech.strategyReason,
      executionEligible: exactElig.eligible,
      eligibilityReason: exactElig.rejectionReason,
      minRequiredCapitalUsdt: exactElig.minRequiredCapitalUsdt,
      estimatedNotionalUsdt:
        riskRes.computedOrderNotionalUsdt > 0
          ? riskRes.computedOrderNotionalUsdt
          : exactElig.maxAffordableNotionalUsdt,
      computedOrderNotionalUsdt: riskRes.computedOrderNotionalUsdt,
      computedQuantity: riskRes.computedQuantity,
      minNotional: filterMinNotional,
      minQty: filterMinQty,
      stepSize: filterStepSize,
      atrPct: snap?.atrPct,
      adx14: snap?.adx14,
      rsi14: snap?.rsi14,
      trendBias: snap?.trendBias,
      htfTrendBias: snap?.htfTrendBias,
      fundingRatePct: snap?.fundingRatePct,
      riskApproved: riskRes.approved,
      riskReason: riskRes.reason,
      status,
      rejectionReason,
      technicalSummary: decision.technicalSummary,
      reasoning: decision.reasoning,
    };

    if (status === "SELECTED" && selectedCandidate === null) {
      selectedCandidate = row;
    }
    return row;
  });

  const validLongCount = evaluated.filter((c) => c.direction === "LONG" && c.technicalValid && c.strategyPassed).length;
  const validShortCount = evaluated.filter((c) => c.direction === "SHORT" && c.technicalValid && c.strategyPassed).length;
  const rejectedCount = evaluated.filter((c) => c.status.startsWith("REJECTED_")).length;

  const fallbackTop = evaluated[0];
  const finalDecision: AiDecision =
    selectedDecision ??
    (fallbackTop
      ? {
          action: "NO_TRADE",
          symbol: fallbackTop.symbol,
          confidence: fallbackTop.confidence,
          entryPrice: fallbackTop.entryPrice,
          stopLoss: fallbackTop.stopLoss,
          takeProfit: fallbackTop.takeProfit,
          positionFraction: 0,
          setupType: fallbackTop.setupType,
          recommendedLeverage: effectiveCeilingLev,
          technicalSummary: fallbackTop.technicalSummary,
          reasoning:
            evaluated
              .slice(0, 5)
              .map((c) => `#${c.rank} ${c.symbol} (${c.direction}): ${c.rejectionReason}`)
              .join(" | ") || "All scanned candidates rejected.",
          rejectedPairs: evaluated.map((c) => `${c.symbol}: ${c.rejectionReason}`).slice(0, 12),
        }
      : {
          action: "NO_TRADE",
          symbol: allSnapshots[0]?.symbol || "NONE",
          confidence: 0,
          entryPrice: 0,
          stopLoss: 0,
          takeProfit: 0,
          positionFraction: 0,
          setupType: "NONE",
          recommendedLeverage: effectiveCeilingLev,
          technicalSummary: "No candidates scanned.",
          reasoning: "No liquid USD-M Futures candidates available.",
          rejectedPairs: [],
        });

  const finalValidation: RiskValidationResult = selectedValidation ?? {
    approved: false,
    reason:
      evaluated.length > 0
        ? evaluated
            .slice(0, 4)
            .map((c) => `${c.symbol}: ${c.rejectionReason}`)
            .join(" | ")
        : "No valid candidates found.",
    computedOrderNotionalUsdt: 0,
    computedQuantity: 0,
    riskRewardRatio: 0,
    effectiveLeverage: effectiveCeilingLev,
  };

  const pickedCandidate = selectedCandidate as RankedCandidateEvaluation | null;
  const executionStatus = pickedCandidate
    ? "SELECTED_FOR_EXECUTION"
    : runtimeSnapshot.status === "STOPPED" && evaluated.some((c) => c.technicalValid && c.strategyPassed && c.executionEligible)
    ? "READY_AWAITING_START"
    : "NO_VALID_CANDIDATE";

  const selectedReason = pickedCandidate
    ? `Selected #${pickedCandidate.rank} ${pickedCandidate.symbol} ${pickedCandidate.direction} (${(pickedCandidate.confidence * 100).toFixed(0)}%, R:R 1:${pickedCandidate.riskRewardRatio.toFixed(2)})`
    : finalValidation.reason;

  return {
    report: {
      totalMarketsAnalyzed: Math.max(totalMarketsAnalyzed, evaluated.length),
      deepAnalyzedCount: evaluated.length,
      validLongCount,
      validShortCount,
      rejectedCount,
      executionStatus,
      selectedSymbol: pickedCandidate ? pickedCandidate.symbol : null,
      selectedDirection: pickedCandidate ? pickedCandidate.direction : null,
      selectedReason,
      candidates: evaluated,
    },
    selectedDecision: finalDecision,
    selectedValidation: finalValidation,
    selectedCandidate: pickedCandidate,
  };
}
