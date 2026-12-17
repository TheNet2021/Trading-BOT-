import {
  EligibilityAccountConfig,
  EligibilityReport,
  evaluateMarketEligibilityBatch,
  evaluateSymbolEligibility,
} from "./eligibilityChecker";
import { AiDecision, AiSetupType, StrategyRulePromptDto } from "./geminiAgent";
import { DeterministicRiskEngine, EngineRuntimeSnapshot, RiskConfig, RiskValidationResult } from "./riskEngine";
import { computeEmaSeries, OHLCVCandle, TechnicalSnapshot } from "./technicalAnalysis";
import { ScannerCategory, SelfDiagnosisReport } from "./types";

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
  qualityScore: number;
  trendScore: number;
  technicalScore: number;
  breakoutSrScore: number;
  riskScore: number;
  breakoutSignal?: "BULL_BREAKOUT" | "BEAR_BREAKOUT" | "NONE";
  breakoutStrength?: number;
  priorSupport?: number;
  priorResistance?: number;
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
  scannerCategory?: ScannerCategory;
  diagnosis?: SelfDiagnosisReport;
  candidates: RankedCandidateEvaluation[];
}

export interface RankedPipelineResult {
  report: RankedSelectionReport;
  selectedDecision: AiDecision;
  selectedValidation: RiskValidationResult;
  selectedCandidate: RankedCandidateEvaluation | null;
}

export function finiteNumber(val: unknown, fallback = 0): number {
  if (typeof val === "number") return Number.isFinite(val) ? val : fallback;
  if (typeof val === "string") {
    const parsed = Number(val.trim());
    return Number.isFinite(parsed) ? parsed : fallback;
  }
  return fallback;
}

export function clampScore(val: unknown, min = 0, max = 100, decimals = 2, fallback = 0): number {
  const num = finiteNumber(val, fallback);
  const clamped = Math.max(min, Math.min(max, num));
  return Number(clamped.toFixed(decimals));
}

export function formatScore(val: unknown, fallback = 0): string {
  const num = finiteNumber(val, fallback);
  return Number.isInteger(num) ? `${num}` : `${Number(num.toFixed(2))}`;
}

export function normalizeScannerCategory(raw: unknown, scanAllFallback?: boolean): ScannerCategory {
  const s = String(raw || "").trim().toUpperCase();
  if (s === "ALL" || s === "FAV" || s === "GAINERS" || s === "LOSERS" || s === "HOT") {
    return s;
  }
  if (s === "TRENDING") return "HOT";
  if (s === "FAVORITES" || s === "WATCHLIST") return "FAV";
  if (scanAllFallback === true) return "ALL";
  if (scanAllFallback === false) return "FAV";
  return "FAV";
}

export function filterTickersByScannerCategory<
  T extends { symbol: string; lastPrice: number; priceChangePercent: number; quoteVolume: number }
>(
  tickers: T[],
  scannerCategory: ScannerCategory,
  watchlistPairs: string[],
  minLiquidityUsdt = 10_000_000,
  isTestnet = false
): T[] {
  const watchSet = new Set(watchlistPairs.map((s) => s.trim().toUpperCase()).filter(Boolean));
  const positivePrice = tickers.filter((t) => t.lastPrice > 0);
  if (scannerCategory === "FAV") {
    return positivePrice.filter((t) => watchSet.has(t.symbol.toUpperCase()));
  }
  const liquidOrPinned = positivePrice.filter(
    (t) => isTestnet || t.quoteVolume >= minLiquidityUsdt || watchSet.has(t.symbol.toUpperCase())
  );
  const basePool = liquidOrPinned.length > 0 ? liquidOrPinned : positivePrice;

  if (scannerCategory === "GAINERS") {
    return basePool
      .filter((t) => t.priceChangePercent > 0)
      .sort((a, b) => b.priceChangePercent - a.priceChangePercent);
  }
  if (scannerCategory === "LOSERS") {
    return basePool
      .filter((t) => t.priceChangePercent < 0)
      .sort((a, b) => a.priceChangePercent - b.priceChangePercent);
  }
  // HOT & ALL rank by momentum x log liquidity so most active pairs lead
  return [...basePool].sort(
    (a, b) =>
      Math.abs(b.priceChangePercent) * Math.log10(b.quoteVolume + 10) -
      Math.abs(a.priceChangePercent) * Math.log10(a.quoteVolume + 10)
  );
}

/**
 * Selects a balanced deep-scan pool from the active scanner category WITHOUT filtering out
 * strong technical setups based on wallet balance.
 */
export function selectBroadScanPool<
  T extends { symbol: string; lastPrice: number; priceChangePercent: number; quoteVolume: number }
>(
  rankedTickers: T[],
  filtersMap: Map<string, { minNotional: number; minQty: number; stepSize: number }>,
  eligibilityCfg: EligibilityAccountConfig,
  maxCandidates = 24,
  scannerCategory: ScannerCategory = "ALL"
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

  if (scannerCategory === "GAINERS") {
    const sorted = [...screened].sort((a, b) => b.priceChangePercent - a.priceChangePercent);
    sorted.slice(0, Math.ceil(maxCandidates * 0.7)).forEach((t) => addTicker(t));
  } else if (scannerCategory === "LOSERS") {
    const sorted = [...screened].sort((a, b) => a.priceChangePercent - b.priceChangePercent);
    sorted.slice(0, Math.ceil(maxCandidates * 0.7)).forEach((t) => addTicker(t));
  } else if (scannerCategory === "HOT") {
    const sorted = [...screened].sort(
      (a, b) =>
        Math.abs(b.priceChangePercent) * Math.log10(b.quoteVolume + 10) -
        Math.abs(a.priceChangePercent) * Math.log10(a.quoteVolume + 10)
    );
    sorted.slice(0, Math.ceil(maxCandidates * 0.7)).forEach((t) => addTicker(t));
  } else {
    // Balanced directional momentum movers (top gainers + top losers) so LONG & SHORT opportunities compete fairly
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
    (snap.quantScore >= 24 || snap.breakoutSignal === "BULL_BREAKOUT") &&
    (snap.emaAlignment === "BULL_STACK" || (snap.lastPrice > snap.ema21 && snap.macdLine >= snap.macdSignal));
  const bearSignal =
    (snap.quantScore <= -24 || snap.breakoutSignal === "BEAR_BREAKOUT") &&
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
    } else if (
      snap.adx14 < 15 ||
      (snap.adx14 < 18 &&
        Math.abs(snap.quantScore) < 28 &&
        snap.volumeSurgeRatio < 1.25 &&
        snap.bbPercentB > 0.15 &&
        snap.breakoutSignal !== "BULL_BREAKOUT")
    ) {
      reason = `Choppy regime (ADX ${snap.adx14.toFixed(1)} < 18, score ${snap.quantScore}, vol ${snap.volumeSurgeRatio.toFixed(2)}x).`;
    } else if (snap.fundingRatePct > 0.08) {
      reason = `Crowded long funding (${snap.fundingRatePct.toFixed(4)}% > +0.08%).`;
    } else {
      action = "LONG";
      setupType =
        snap.breakoutSignal === "BULL_BREAKOUT"
          ? "BREAKOUT"
          : snap.adx14 >= 22
          ? "TREND_CONTINUATION"
          : snap.bbPercentB <= 0.25
          ? "MEAN_REVERSION"
          : "PULLBACK_RECLAIM";
      sl = Number((entry - stopDist).toFixed(6));
      tp = Number((entry + targetDist).toFixed(6));
      reason = `Bullish alignment (${setupType}, EMA=${snap.emaAlignment}, ADX=${snap.adx14.toFixed(1)}, 4h=${snap.htfTrendBias}, Score=${snap.quantScore}).`;
    }
  } else if (bearSignal && !bullSignal) {
    const extremeReversalShort = snap.bbPercentB >= 0.75 && snap.macdLine <= snap.macdSignal;
    if (snap.htfTrendBias === "BULLISH" && !extremeReversalShort && snap.adx14 >= 22) {
      reason = `1h bearish bias conflicts with 4h BULLISH HTF (ADX ${snap.adx14.toFixed(1)}, BB %B ${snap.bbPercentB.toFixed(2)}).`;
    } else if (
      snap.adx14 < 15 ||
      (snap.adx14 < 18 &&
        Math.abs(snap.quantScore) < 28 &&
        snap.volumeSurgeRatio < 1.25 &&
        snap.bbPercentB < 0.85 &&
        snap.breakoutSignal !== "BEAR_BREAKOUT")
    ) {
      reason = `Choppy regime (ADX ${snap.adx14.toFixed(1)} < 18, score ${snap.quantScore}, vol ${snap.volumeSurgeRatio.toFixed(2)}x).`;
    } else if (snap.fundingRatePct < -0.08) {
      reason = `Crowded short funding (${snap.fundingRatePct.toFixed(4)}% < -0.08%).`;
    } else {
      action = "SHORT";
      setupType =
        snap.breakoutSignal === "BEAR_BREAKOUT"
          ? "BREAKOUT"
          : snap.adx14 >= 22
          ? "TREND_CONTINUATION"
          : snap.bbPercentB >= 0.75
          ? "MEAN_REVERSION"
          : "PULLBACK_RECLAIM";
      sl = Number((entry + stopDist).toFixed(6));
      tp = Number((entry - targetDist).toFixed(6));
      reason = `Bearish alignment (${setupType}, EMA=${snap.emaAlignment}, ADX=${snap.adx14.toFixed(1)}, 4h=${snap.htfTrendBias}, Score=${snap.quantScore}).`;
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

interface MultiLayerQualityBreakdown {
  qualityScore: number;
  trendScore: number;
  technicalScore: number;
  breakoutSrScore: number;
  riskScore: number;
}

export function computeMultiLayerQualityBreakdown(
  decision: AiDecision,
  snap: TechnicalSnapshot | undefined,
  rr: number,
  eligible: boolean
): MultiLayerQualityBreakdown {
  const isLong = decision.action === "LONG" || decision.action === "BUY";
  const isShort = decision.action === "SHORT" || decision.action === "SELL";
  const isDir = isLong || isShort;
  const safeConf = clampScore(decision.confidence, 0, 1, 4, 0);
  const safeRr = Math.max(0, finiteNumber(rr, 0));

  if (!snap) {
    const confPart = safeConf * 20;
    const rrPart = isDir ? Math.min(20, safeRr * 8) : 0;
    const total = clampScore((isDir ? 35 : 5) + confPart + rrPart, 0, 100, 2);
    return {
      qualityScore: total,
      trendScore: isDir ? 12 : 4,
      technicalScore: isDir ? 12 : 4,
      breakoutSrScore: isDir ? 8 : 2,
      riskScore: eligible ? clampScore(rrPart + 5, 0, 25, 2) : 4,
    };
  }

  const adx14 = Math.max(0, finiteNumber(snap.adx14, 20));
  const rsi14 = clampScore(snap.rsi14, 0, 100, 2, 50);
  const volRatio = Math.max(0, finiteNumber(snap.volumeSurgeRatio, 1));
  const atrPct = Math.max(0, finiteNumber(snap.atrPct, 1));
  const fundingRatePct = finiteNumber(snap.fundingRatePct, 0);
  const quoteVol = Math.max(0, finiteNumber(snap.quoteVolume24h, 0));
  const macdLine = finiteNumber(snap.macdLine, 0);
  const macdSignal = finiteNumber(snap.macdSignal, 0);
  const lastPrice = Math.max(0, finiteNumber(snap.lastPrice, 0));
  const vwap = Math.max(0, finiteNumber(snap.vwap, lastPrice));
  const recentSupport = Math.max(0, finiteNumber(snap.recentSupport, lastPrice));
  const recentResistance = Math.max(recentSupport, finiteNumber(snap.recentResistance, lastPrice));

  // Layer 1: Trend Analysis (0..25) — EMA stack + 4h HTF + ADX
  let trendScore = 0;
  if ((isLong && snap.emaAlignment === "BULL_STACK") || (isShort && snap.emaAlignment === "BEAR_STACK")) {
    trendScore += 10;
  } else if (snap.emaAlignment !== "MIXED" && isDir) {
    trendScore += 2;
  } else {
    trendScore += 5;
  }
  if ((isLong && snap.htfTrendBias === "BULLISH") || (isShort && snap.htfTrendBias === "BEARISH")) {
    trendScore += 8;
  } else if (snap.htfTrendBias === "NEUTRAL") {
    trendScore += 4;
  }
  trendScore += Math.min(7, Math.max(0, (adx14 - 12) * 0.35));
  trendScore = clampScore(trendScore, 0, 25, 2);

  // Layer 2: Technical Indicators (0..25) — RSI + MACD + VWAP + Volume
  let technicalScore = 0;
  if ((isLong && macdLine > macdSignal) || (isShort && macdLine < macdSignal)) {
    technicalScore += 8;
  }
  if ((isLong && rsi14 >= 50 && rsi14 <= 72) || (isShort && rsi14 <= 50 && rsi14 >= 28)) {
    technicalScore += 7;
  } else if ((isLong && rsi14 < 30) || (isShort && rsi14 > 70)) {
    technicalScore += 4; // Reversal zone
  }
  if ((isLong && lastPrice >= vwap) || (isShort && lastPrice <= vwap)) {
    technicalScore += 5;
  }
  technicalScore += Math.min(5, Math.max(0, (volRatio - 0.6) * 4));
  technicalScore = clampScore(technicalScore, 0, 25, 2);

  // Layer 3: S/R & Breakout Analysis (0..25)
  let breakoutSrScore = 6;
  if (
    (isLong && snap.breakoutSignal === "BULL_BREAKOUT") ||
    (isShort && snap.breakoutSignal === "BEAR_BREAKOUT")
  ) {
    breakoutSrScore += 12;
  } else {
    const range = Math.max(1e-9, recentResistance - recentSupport);
    const posInRange = (lastPrice - recentSupport) / range;
    if ((isLong && posInRange <= 0.45) || (isShort && posInRange >= 0.55)) {
      breakoutSrScore += 7; // favorable S/R entry zone
    } else {
      breakoutSrScore += 3;
    }
  }
  const liqScore = quoteVol > 0 ? Math.min(7, Math.max(0, Math.log10(quoteVol) - 5.5)) : 2;
  breakoutSrScore = clampScore(breakoutSrScore + liqScore, 0, 25, 2);

  // Layer 4: Risk Analysis (0..25) — R:R + safe volatility + funding + confidence + capital eligibility
  let riskScore = 0;
  riskScore += isDir ? Math.min(9, safeRr * 3.5) : 0;
  riskScore += atrPct >= 0.2 && atrPct <= 5.5 ? 5 : atrPct <= 9.0 ? 2 : 0;
  const fundingOk = isLong ? fundingRatePct <= 0.05 : isShort ? fundingRatePct >= -0.05 : true;
  if (fundingOk) riskScore += 4;
  riskScore += Math.min(4, safeConf * 4.5);
  if (eligible) riskScore += 3;
  riskScore = clampScore(riskScore, 0, 25, 2);

  const rawTotal = trendScore + technicalScore + breakoutSrScore + riskScore;
  const qualityScore = clampScore(isDir ? rawTotal : Math.min(44, rawTotal * 0.6), 0, 100, 1);
  return {
    qualityScore,
    trendScore,
    technicalScore,
    breakoutSrScore,
    riskScore,
  };
}

export function buildSelfDiagnosisReport(params: {
  evaluated: RankedCandidateEvaluation[];
  eligibilityReport: EligibilityReport;
  scannerCategory: ScannerCategory;
  watchlistPairs: string[];
  selectedCandidate: RankedCandidateEvaluation | null;
  engineStatus: "STOPPED" | "RUNNING" | "EMERGENCY_HALT";
  nowMs?: number;
}): SelfDiagnosisReport {
  const { evaluated, eligibilityReport, scannerCategory, watchlistPairs, selectedCandidate, engineStatus, nowMs = Date.now() } = params;

  if (scannerCategory === "FAV" && watchlistPairs.length === 0) {
    return {
      source: "MARKET_DATA",
      code: "WATCHLIST_EMPTY",
      title: "Watchlist Favorites Empty",
      explanation: "Favorites mode (FAV) is selected, but no trading pairs are currently starred in your Watchlist.",
      remediation: "Open Markets and star at least one USD-M Futures symbol, or switch the scanner filter to ALL / HOT.",
      timestampMs: nowMs,
    };
  }

  if (selectedCandidate) {
    if (engineStatus !== "RUNNING") {
      return {
        source: "AI_ENGINE",
        code: "READY_AWAITING_START",
        title: `Valid Setup Ready (${selectedCandidate.symbol} ${selectedCandidate.direction})`,
        explanation: `${selectedCandidate.symbol} passed all 4 AI layers (Quality ${formatScore(selectedCandidate.qualityScore)}/100) and risk checks, but Autonomous AI is currently STOPPED.`,
        remediation: "Press START AI on Home or AI Center to enable autonomous order placement.",
        timestampMs: nowMs,
      };
    }
    return {
      source: "AI_ENGINE",
      code: "OPPORTUNITY_VALID",
      title: `Top Candidate Qualified (${selectedCandidate.symbol} ${selectedCandidate.direction})`,
      explanation: `Ranked #${selectedCandidate.rank} with Quality ${formatScore(selectedCandidate.qualityScore)}/100 (Trend ${formatScore(selectedCandidate.trendScore)}/25, Tech ${formatScore(selectedCandidate.technicalScore)}/25, S/R ${formatScore(selectedCandidate.breakoutSrScore)}/25, Risk ${formatScore(selectedCandidate.riskScore)}/25).`,
      remediation: "Execution & Keep Tracking protection active.",
      timestampMs: nowMs,
    };
  }

  if (evaluated.length === 0 || eligibilityReport.totalChecked === 0) {
    return {
      source: "MARKET_DATA",
      code: "NO_MARKET_DATA",
      title: "No Market Telemetry Available",
      explanation: `No liquid USD-M Futures candles matched scanner mode ${scannerCategory}.`,
      remediation: "Refresh Markets or check network & Binance market data connectivity.",
      timestampMs: nowMs,
    };
  }

  const techValidCandidates = evaluated.filter((c) => c.technicalValid && c.strategyPassed);
  if (techValidCandidates.length > 0 && eligibilityReport.eligibleCount === 0) {
    const cheapest = eligibilityReport.cheapestOverallSymbol;
    const minReq = eligibilityReport.lowestMinRequiredCapitalUsdt;
    return {
      source: "CAPITAL",
      code: "MIN_NOTIONAL_AND_BALANCE",
      title: "Valid Signals Blocked by Minimum Order Capital",
      explanation: `${techValidCandidates.length} valid setup(s) found (${techValidCandidates.slice(0, 2).map((c) => c.symbol).join(", ")}), but $${eligibilityReport.availableUsdt.toFixed(2)} USDT available cannot cover Binance MIN_NOTIONAL + fee/SL buffer (lowest ${cheapest || "market"} requires ~$${minReq.toFixed(2)}).`,
      remediation: "Deposit USDT, switch to ALL/HOT scanner to find lower min-notional pairs, or adjust risk/leverage within safe limits.",
      timestampMs: nowMs,
    };
  }

  if (eligibilityReport.eligibleCount === 0) {
    return {
      source: "CAPITAL",
      code: "INSUFFICIENT_BALANCE",
      title: "Zero Markets Eligible for Current Balance",
      explanation: eligibilityReport.summaryReason,
      remediation: "Add Futures USDT margin or scan ALL markets for lower MIN_NOTIONAL contracts.",
      timestampMs: nowMs,
    };
  }

  const riskRejected = evaluated.filter((c) => c.status === "REJECTED_RISK");
  if (riskRejected.length > 0) {
    const top = riskRejected[0];
    return {
      source: "STRATEGY",
      code: "RISK_LIMIT",
      title: `Risk Engine Blocked #1 ${top.symbol}`,
      explanation: top.rejectionReason,
      remediation: "Review exposure, max open positions, daily loss limit, or margin requirement in Risk Management.",
      timestampMs: nowMs,
    };
  }

  const topEval = evaluated[0];
  return {
    source: "STRATEGY",
    code: "STRATEGY_GATE",
    title: "All Candidates Below Strategy / Confidence Threshold",
    explanation: `Evaluated ${evaluated.length} markets (${scannerCategory}); #1 ${topEval.symbol} (${formatScore(topEval.qualityScore)}/100) rejected: ${topEval.rejectionReason}`,
    remediation: "Wait for cleaner multi-timeframe momentum/breakout alignment or inspect individual candidate rejections below.",
    timestampMs: nowMs,
  };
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
  scannerCategory?: ScannerCategory;
  watchlistPairs?: string[];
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
    scannerCategory = "ALL",
    watchlistPairs = [],
    nowMs = Date.now(),
  } = params;

  const effectiveCeilingLev = noLeverageMode ? 1 : Math.min(20, Math.max(1, Math.round(futuresLeverage || 5)));
  const snapBySym = new Map(
    allSnapshots
      .filter((s) => s && typeof s.symbol === "string" && s.symbol.trim().length > 0)
      .map((s) => [s.symbol.trim().toUpperCase(), s])
  );
  const eligBySym = new Map(
    eligibilityReport.results
      .filter((r) => r && typeof r.symbol === "string" && r.symbol.trim().length > 0)
      .map((r) => [r.symbol.trim().toUpperCase(), r])
  );
  const merged = new Map<string, { decision: AiDecision; source: "AI" | "QUANT"; isolatedError?: string }>();

  for (const d of aiDecisions) {
    const sym = String(d?.symbol || "").trim().toUpperCase();
    if (!sym || merged.has(sym)) continue;
    const clampedLev = noLeverageMode ? 1 : Math.min(effectiveCeilingLev, Math.max(1, Math.round(finiteNumber(d.recommendedLeverage, effectiveCeilingLev))));
    merged.set(sym, {
      decision: {
        ...d,
        symbol: sym,
        confidence: clampScore(d.confidence, 0, 1, 4, 0),
        entryPrice: Math.max(0, finiteNumber(d.entryPrice, 0)),
        stopLoss: Math.max(0, finiteNumber(d.stopLoss, 0)),
        takeProfit: Math.max(0, finiteNumber(d.takeProfit, 0)),
        positionFraction: clampScore(d.positionFraction, 0, 1, 4, 0),
        recommendedLeverage: clampedLev,
      },
      source: "AI",
    });
  }
  for (const s of allSnapshots) {
    const sym = String(s?.symbol || "").trim().toUpperCase();
    if (!sym || merged.has(sym)) continue;
    try {
      merged.set(sym, {
        decision: buildQuantCandidateFromSnapshot(s, effectiveCeilingLev, minConfidence, minRiskRewardRatio),
        source: "QUANT",
      });
    } catch (err) {
      const msg = err instanceof Error ? err.message : "Invalid candidate snapshot";
      merged.set(sym, {
        decision: {
          action: "NO_TRADE",
          symbol: sym,
          confidence: 0,
          entryPrice: 0,
          stopLoss: 0,
          takeProfit: 0,
          positionFraction: 0,
          setupType: "NONE",
          recommendedLeverage: effectiveCeilingLev,
          technicalSummary: "Isolated candidate evaluation failure",
          reasoning: msg,
          rejectedPairs: [],
        },
        source: "QUANT",
        isolatedError: `Candidate snapshot isolated: ${msg}`,
      });
    }
  }

  // Build sortable candidate entries with INDEPENDENT Technical vs Eligibility evaluations,
  // isolating any malformed candidate so one invalid candidate never crashes the ranking pipeline.
  const preliminary = Array.from(merged.values()).map(({ decision, source, isolatedError }) => {
    const sym = decision.symbol.toUpperCase();
    const snap = snapBySym.get(sym);
    const candles = klines1hMap.get(sym) || [];
    const f = filtersMap.get(sym);

    if (isolatedError) {
      const fallbackElig = eligBySym.get(sym) ?? {
        symbol: sym,
        eligible: false,
        lastPrice: 0,
        quantScore: 0,
        exchangeMinNotionalUsdt: f?.minNotional ?? 5,
        effectiveMinNotionalUsdt: f?.minNotional ?? 5,
        minQty: f?.minQty ?? 0,
        effectiveLeverage: effectiveCeilingLev,
        estimatedStopPct: 0.015,
        maxSafeStopPct: 0.15,
        liquidationSafe: true,
        minMarginUsdt: 0,
        estimatedFeesUsdt: 0,
        minMarginPlusFeesUsdt: 0,
        minCapitalForRiskUsdt: 0,
        minCapitalForExposureUsdt: 0,
        minRequiredCapitalUsdt: 0,
        maxAffordableNotionalUsdt: 0,
        capitalShortfallUsdt: 0,
        rejectionCode: "INVALID_CANDIDATE",
        rejectionReason: isolatedError,
      };
      return {
        decision,
        source,
        snap,
        tech: {
          direction: "NO_TRADE" as const,
          rr: 0,
          technicalValid: false,
          technicalReason: isolatedError,
          strategyPassed: false,
          strategyReason: isolatedError,
        },
        exactElig: fallbackElig,
        filterMinNotional: f?.minNotional ?? 5.0,
        filterMinQty: f?.minQty ?? 0,
        filterStepSize: f?.stepSize ?? 0.001,
        signalScore: 0,
        layers: { qualityScore: 0, trendScore: 0, technicalScore: 0, breakoutSrScore: 0, riskScore: 0 },
        isolatedError,
      };
    }

    try {
      const tech = validateTechnicalAndStrategy(
        decision,
        source,
        snap,
        candles,
        strategyRules,
        minConfidence,
        minRiskRewardRatio
      );

      const stopDistPct =
        tech.direction !== "NO_TRADE" && decision.entryPrice > 0 && decision.stopLoss > 0
          ? Math.abs(decision.entryPrice - decision.stopLoss) / decision.entryPrice
          : undefined;
      const safeLastPrice = Math.max(0, finiteNumber(decision.entryPrice > 0 ? decision.entryPrice : snap?.lastPrice, 0));
      const exactElig =
        stopDistPct !== undefined && Number.isFinite(stopDistPct) && snap && safeLastPrice > 0
          ? evaluateSymbolEligibility(
              {
                symbol: sym,
                lastPrice: safeLastPrice,
                minNotional: f?.minNotional ?? 5.0,
                minQty: f?.minQty ?? 0,
                stepSize: f?.stepSize ?? 0.001,
                atrPct: Math.max(0.1, finiteNumber(snap.atrPct, 1.2)),
                explicitStopDistancePct: stopDistPct,
                quantScore: finiteNumber(snap.quantScore, 0),
              },
              eligibilityCfg
            )
          : eligBySym.get(sym) ??
            evaluateSymbolEligibility(
              {
                symbol: sym,
                lastPrice: safeLastPrice,
                minNotional: f?.minNotional ?? 5.0,
                minQty: f?.minQty ?? 0,
                stepSize: f?.stepSize ?? 0.001,
                atrPct: Math.max(0.1, finiteNumber(snap?.atrPct, 1.2)),
                quantScore: finiteNumber(snap?.quantScore, 0),
              },
              eligibilityCfg
            );

      const layers = computeMultiLayerQualityBreakdown(decision, snap, tech.rr, exactElig.eligible);
      return {
        decision,
        source,
        snap,
        tech,
        exactElig,
        filterMinNotional: finiteNumber(f?.minNotional, exactElig.exchangeMinNotionalUsdt),
        filterMinQty: finiteNumber(f?.minQty, exactElig.minQty),
        filterStepSize: finiteNumber(f?.stepSize, 0.001),
        signalScore: layers.qualityScore,
        layers,
        isolatedError: undefined,
      };
    } catch (err) {
      const msg = err instanceof Error ? err.message : "Candidate evaluation failed";
      const safeElig = eligBySym.get(sym) ?? {
        symbol: sym,
        eligible: false,
        lastPrice: 0,
        quantScore: 0,
        exchangeMinNotionalUsdt: f?.minNotional ?? 5,
        effectiveMinNotionalUsdt: f?.minNotional ?? 5,
        minQty: f?.minQty ?? 0,
        effectiveLeverage: effectiveCeilingLev,
        estimatedStopPct: 0.015,
        maxSafeStopPct: 0.15,
        liquidationSafe: true,
        minMarginUsdt: 0,
        estimatedFeesUsdt: 0,
        minMarginPlusFeesUsdt: 0,
        minCapitalForRiskUsdt: 0,
        minCapitalForExposureUsdt: 0,
        minRequiredCapitalUsdt: 0,
        maxAffordableNotionalUsdt: 0,
        capitalShortfallUsdt: 0,
        rejectionCode: "INVALID_CANDIDATE",
        rejectionReason: msg,
      };
      return {
        decision: { ...decision, action: "NO_TRADE" as const },
        source,
        snap,
        tech: {
          direction: "NO_TRADE" as const,
          rr: 0,
          technicalValid: false,
          technicalReason: `Isolated candidate error: ${msg}`,
          strategyPassed: false,
          strategyReason: `Isolated candidate error: ${msg}`,
        },
        exactElig: safeElig,
        filterMinNotional: finiteNumber(f?.minNotional, 5.0),
        filterMinQty: finiteNumber(f?.minQty, 0),
        filterStepSize: finiteNumber(f?.stepSize, 0.001),
        signalScore: 0,
        layers: { qualityScore: 0, trendScore: 0, technicalScore: 0, breakoutSrScore: 0, riskScore: 0 },
        isolatedError: `Isolated candidate error: ${msg}`,
      };
    }
  });

  // Sort strictly by descending signal quality across all 4 AI layers
  preliminary.sort((a, b) => {
    const aIsolated = a.isolatedError ? 1 : 0;
    const bIsolated = b.isolatedError ? 1 : 0;
    if (aIsolated !== bIsolated) return aIsolated - bIsolated;

    const aValidTech = a.tech.technicalValid && a.tech.strategyPassed ? 1 : 0;
    const bValidTech = b.tech.technicalValid && b.tech.strategyPassed ? 1 : 0;
    if (aValidTech !== bValidTech) return bValidTech - aValidTech;

    if (aValidTech === 1 && bValidTech === 1 && a.source !== b.source) {
      return a.source === "AI" ? -1 : 1;
    }

    const aDir = a.tech.direction !== "NO_TRADE" ? 1 : 0;
    const bDir = b.tech.direction !== "NO_TRADE" ? 1 : 0;
    if (aDir !== bDir) return bDir - aDir;

    const bSig = finiteNumber(b.signalScore, 0);
    const aSig = finiteNumber(a.signalScore, 0);
    if (Math.abs(bSig - aSig) > 0.01) return bSig - aSig;

    const bConf = finiteNumber(b.decision.confidence, 0);
    const aConf = finiteNumber(a.decision.confidence, 0);
    if (Math.abs(bConf - aConf) > 0.001) {
      return bConf - aConf;
    }
    return finiteNumber(b.snap?.quoteVolume24h, 0) - finiteNumber(a.snap?.quoteVolume24h, 0);
  });

  let selectedCandidate: RankedCandidateEvaluation | null = null;
  let selectedDecision: AiDecision | null = null;
  let selectedValidation: RiskValidationResult | null = null;

  const evaluated: RankedCandidateEvaluation[] = preliminary.map((item, idx) => {
    const rank = idx + 1;
    const { decision, source, snap, tech, exactElig, filterMinNotional, filterMinQty, filterStepSize, signalScore, layers, isolatedError } = item;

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

    if (isolatedError) {
      status = "REJECTED_TECHNICAL";
      rejectionReason = isolatedError;
    } else if (!tech.technicalValid) {
      status = "REJECTED_TECHNICAL";
      rejectionReason = tech.technicalReason;
    } else if (!tech.strategyPassed) {
      status = "REJECTED_STRATEGY";
      rejectionReason = tech.strategyReason;
    } else if (!exactElig.eligible) {
      status = "REJECTED_ELIGIBILITY";
      rejectionReason = exactElig.rejectionReason;
    } else {
      try {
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
      } catch (riskErr) {
        riskRes = {
          approved: false,
          reason: riskErr instanceof Error ? `Risk validation error: ${riskErr.message}` : "Risk validation error",
          computedOrderNotionalUsdt: 0,
          computedQuantity: 0,
          riskRewardRatio: tech.rr,
          effectiveLeverage: effectiveCeilingLev,
        };
      }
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
      confidence: clampScore(decision.confidence, 0, 1, 4, 0),
      signalScore: clampScore(signalScore, 0, 100, 2, 0),
      qualityScore: clampScore(layers.qualityScore, 0, 100, 2, 0),
      trendScore: clampScore(layers.trendScore, 0, 25, 2, 0),
      technicalScore: clampScore(layers.technicalScore, 0, 25, 2, 0),
      breakoutSrScore: clampScore(layers.breakoutSrScore, 0, 25, 2, 0),
      riskScore: clampScore(layers.riskScore, 0, 25, 2, 0),
      breakoutSignal: snap?.breakoutSignal,
      breakoutStrength: clampScore(snap?.breakoutStrength, 0, 100, 2, 0),
      priorSupport: finiteNumber(snap?.priorSupport, 0),
      priorResistance: finiteNumber(snap?.priorResistance, 0),
      entryPrice: finiteNumber(decision.entryPrice, 0),
      stopLoss: finiteNumber(decision.stopLoss, 0),
      takeProfit: finiteNumber(decision.takeProfit, 0),
      riskRewardRatio: clampScore(tech.rr, 0, 100, 2, 0),
      positionFraction: clampScore(decision.positionFraction, 0, 1, 4, 0),
      recommendedLeverage: noLeverageMode ? 1 : decision.recommendedLeverage || effectiveCeilingLev,
      setupType: decision.setupType || "NONE",
      source,
      technicalValid: tech.technicalValid,
      technicalReason: tech.technicalReason,
      strategyPassed: tech.strategyPassed,
      strategyReason: tech.strategyReason,
      executionEligible: exactElig.eligible,
      eligibilityReason: exactElig.rejectionReason,
      minRequiredCapitalUsdt: finiteNumber(exactElig.minRequiredCapitalUsdt, 0),
      estimatedNotionalUsdt: finiteNumber(
        riskRes.computedOrderNotionalUsdt > 0
          ? riskRes.computedOrderNotionalUsdt
          : exactElig.maxAffordableNotionalUsdt,
        0
      ),
      computedOrderNotionalUsdt: finiteNumber(riskRes.computedOrderNotionalUsdt, 0),
      computedQuantity: finiteNumber(riskRes.computedQuantity, 0),
      minNotional: filterMinNotional,
      minQty: filterMinQty,
      stepSize: filterStepSize,
      atrPct: finiteNumber(snap?.atrPct, 1),
      adx14: finiteNumber(snap?.adx14, 20),
      rsi14: finiteNumber(snap?.rsi14, 50),
      trendBias: snap?.trendBias,
      htfTrendBias: snap?.htfTrendBias,
      fundingRatePct: finiteNumber(snap?.fundingRatePct, 0),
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
    ? `Selected #${pickedCandidate.rank} ${pickedCandidate.symbol} ${pickedCandidate.direction} (Quality ${formatScore(pickedCandidate.qualityScore)}/100, ${(pickedCandidate.confidence * 100).toFixed(0)}%, R:R 1:${pickedCandidate.riskRewardRatio.toFixed(2)})`
    : finalValidation.reason;

  const diagnosis = buildSelfDiagnosisReport({
    evaluated,
    eligibilityReport,
    scannerCategory,
    watchlistPairs,
    selectedCandidate: pickedCandidate,
    engineStatus: runtimeSnapshot.status,
    nowMs,
  });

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
      scannerCategory,
      diagnosis,
      candidates: evaluated,
    },
    selectedDecision: finalDecision,
    selectedValidation: finalValidation,
    selectedCandidate: pickedCandidate,
  };
}
