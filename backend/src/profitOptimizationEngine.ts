import { BinanceFuturesClient } from "./binanceClient";
import { FreePlanStorageVault } from "./storageVault";
import {
  computeAtr14,
  computeEmaSeries,
  computeRsi14,
  OHLCVCandle,
} from "./technicalAnalysis";
import {
  PoBaselineComparison,
  PoCapitalSnapshot,
  PoConfig,
  PoCostAndRewardBreakdown,
  PoDailyStatus,
  PoDecisionStatus,
  PoDynamicStops,
  PoEntryStructureCheck,
  PoOpportunityLogItem,
  PoOptimizationEvaluation,
  PoRejectionCode,
  PoTradeRecord,
  PoTrailingEvaluation,
  StoredProfitOptimizationState,
} from "./types";

function utcDayString(nowMs: number): string {
  return new Date(nowMs).toISOString().slice(0, 10);
}

function makeId(prefix: string, nowMs: number): string {
  const rand = Math.random().toString(36).slice(2, 7);
  return `${prefix}_${nowMs}_${rand}`;
}

function roundNum(val: number, digits: number = 6): number {
  if (!Number.isFinite(val)) return 0;
  return Number(val.toFixed(digits));
}

function filterClosedCandles(candles: OHLCVCandle[], nowMs: number): OHLCVCandle[] {
  return candles
    .filter((c) => Number.isFinite(c.close) && c.close > 0 && c.closeTime > 0 && c.closeTime <= nowMs)
    .sort((a, b) => a.openTime - b.openTime);
}

function computeMacdHistogram(closes: number[]): number {
  if (closes.length < 35) return 0;
  const ema12 = computeEmaSeries(closes, 12);
  const ema26 = computeEmaSeries(closes, 26);
  const macdLine = ema12.map((v, i) => v - ema26[i]);
  const signal = computeEmaSeries(macdLine, 9);
  const idx = macdLine.length - 1;
  return roundNum(macdLine[idx] - signal[idx], 8);
}

function countConsecutiveLosses(closedTrades: PoTradeRecord[]): number {
  const sorted = [...closedTrades].sort((a, b) => b.closedAtMs - a.closedAtMs);
  let count = 0;
  for (const t of sorted) {
    if (t.realizedNetPnlUsdt < 0) count += 1;
    else break;
  }
  return count;
}

function lastLossTimestampMs(closedTrades: PoTradeRecord[]): number | null {
  let latest: number | null = null;
  for (const t of closedTrades) {
    if (t.realizedNetPnlUsdt < 0) {
      if (latest === null || t.closedAtMs > latest) latest = t.closedAtMs;
    }
  }
  return latest;
}

/**
 * Computes capital allocation using ONLY realized profits (never unrealized PnL)
 * and deducting the configurable reserve buffer before sizing.
 * Never increases position size to recover losses.
 */
export function computeCapitalSnapshot(
  state: StoredProfitOptimizationState,
  liveAvailableUsdt?: number,
  unrealizedPnlIgnoredUsdt: number = 0
): PoCapitalSnapshot {
  const startingBase = Math.max(1, state.startingCapitalBaseUsdt);
  const cumulativeRealizedNet = state.closedTrades.reduce((s, t) => s + t.realizedNetPnlUsdt, 0);
  // Realized-only equity strictly excludes open/unrealized PnL
  const realizedOnlyEquity = Math.max(0, startingBase + cumulativeRealizedNet);
  const reinvestableProfit = Math.max(0, cumulativeRealizedNet);

  // If liveAvailableUsdt is provided, cap against realized-only ceiling so unrealized gains can NEVER enlarge sizing
  const effectivePool =
    liveAvailableUsdt !== undefined && Number.isFinite(liveAvailableUsdt) && liveAvailableUsdt >= 0
      ? Math.min(liveAvailableUsdt, realizedOnlyEquity)
      : realizedOnlyEquity;

  const reservedCapitalUsdt = effectivePool * state.config.capitalReservePct;
  const deployableCapitalUsdt = Math.max(0, effectivePool - reservedCapitalUsdt);
  const consecutiveLosses = countConsecutiveLosses(state.closedTrades);

  // Anti-martingale: risk stays strictly flat at baseRiskPct of realized-only equity (never enlarged after losses)
  const currentRiskBudgetUsdt = Math.max(0, realizedOnlyEquity * state.config.baseRiskPct);

  return {
    startingCapitalBaseUsdt: roundNum(startingBase, 4),
    liveAvailableUsdt: roundNum(
      liveAvailableUsdt !== undefined && Number.isFinite(liveAvailableUsdt) ? liveAvailableUsdt : effectivePool,
      4
    ),
    unrealizedPnlIgnoredUsdt: roundNum(unrealizedPnlIgnoredUsdt, 4),
    cumulativeRealizedNetPnlUsdt: roundNum(cumulativeRealizedNet, 4),
    realizedOnlyEquityUsdt: roundNum(realizedOnlyEquity, 4),
    reinvestableRealizedProfitUsdt: roundNum(reinvestableProfit, 4),
    reservedCapitalUsdt: roundNum(reservedCapitalUsdt, 4),
    deployableCapitalUsdt: roundNum(deployableCapitalUsdt, 4),
    currentRiskBudgetUsdt: roundNum(currentRiskBudgetUsdt, 4),
    consecutiveLosses,
    lossRecoverySizingBlocked: true,
    unrealizedReinvestmentBlocked: true,
  };
}

/**
 * Evaluates the optional soft daily target (0.10-0.20 USDT default) and anti-chase rules.
 * Never forces trades to reach the target, and stops opening new entries once reached.
 */
export function computeDailyStatus(
  state: StoredProfitOptimizationState,
  nowMs: number = Date.now()
): PoDailyStatus {
  const today = utcDayString(nowMs);
  const todayRealized = state.closedTrades
    .filter((t) => utcDayString(t.closedAtMs) === today)
    .reduce((s, t) => s + t.realizedNetPnlUsdt, 0);
  const todayEntries = state.entryTimestampsMs.filter((ts) => utcDayString(ts) === today).length;
  const threshold =
    state.config.stopAtTargetBand === "MAX" ? state.config.dailyTargetMaxUsdt : state.config.dailyTargetMinUsdt;
  const softTargetReached = todayRealized >= threshold;
  const progressPct = threshold > 0 ? Math.min(100, Math.max(0, (todayRealized / threshold) * 100)) : 0;

  const lastLoss = lastLossTimestampMs(state.closedTrades);
  const cooldownMs = state.config.cooldownAfterLossMinutes * 60_000;
  const remainingCooldownSec =
    lastLoss !== null && nowMs - lastLoss < cooldownMs
      ? Math.ceil((cooldownMs - (nowMs - lastLoss)) / 1000)
      : 0;

  let blockedReason: string | null = null;
  if (state.config.stopAfterSoftTargetReached && softTargetReached) {
    blockedReason = `Optional daily soft target reached (+$${todayRealized.toFixed(4)} >= $${threshold.toFixed(2)}). New entries halted to preserve gains.`;
  } else if (todayEntries >= state.config.maxEntriesPerDay) {
    blockedReason = `Daily entry cap reached (${todayEntries}/${state.config.maxEntriesPerDay}). Never increasing trade frequency.`;
  } else if (remainingCooldownSec > 0) {
    blockedReason = `Post-loss cooldown active (${Math.ceil(remainingCooldownSec / 60)}m left). Never chasing losses.`;
  }

  return {
    utcDay: today,
    todayRealizedNetPnlUsdt: roundNum(todayRealized, 4),
    todayEntriesCount: todayEntries,
    softTargetMinUsdt: roundNum(state.config.dailyTargetMinUsdt, 2),
    softTargetMaxUsdt: roundNum(state.config.dailyTargetMaxUsdt, 2),
    activeStopThresholdUsdt: roundNum(threshold, 2),
    softTargetReached,
    mustTradeToHitTarget: false,
    newEntriesAllowed: blockedReason === null,
    blockedReason,
    remainingCooldownSeconds: remainingCooldownSec,
    progressPctToSoftTarget: roundNum(progressPct, 1),
  };
}

/**
 * Compares realized strategy performance against a strict cash / no-trade baseline.
 */
export function computeBaselineComparison(
  state: StoredProfitOptimizationState
): PoBaselineComparison {
  const base = Math.max(1, state.startingCapitalBaseUsdt);
  const trades = [...state.closedTrades].sort((a, b) => a.closedAtMs - b.closedAtMs);
  const totalTrades = trades.length;
  const winningTrades = trades.filter((t) => t.realizedNetPnlUsdt > 0);
  const losingTrades = trades.filter((t) => t.realizedNetPnlUsdt <= 0);
  const netPnl = trades.reduce((s, t) => s + t.realizedNetPnlUsdt, 0);
  const totalFees = trades.reduce((s, t) => s + t.entryFeeUsdt + t.exitFeeUsdt, 0);
  const totalSlippage = trades.reduce((s, t) => s + t.slippageUsdt, 0);
  const grossWinSum = winningTrades.reduce((s, t) => s + Math.max(0, t.realizedGrossPnlUsdt), 0);
  const netWinSum = winningTrades.reduce((s, t) => s + t.realizedNetPnlUsdt, 0);
  const netLossAbs = Math.abs(losingTrades.reduce((s, t) => s + t.realizedNetPnlUsdt, 0));

  let peakEquity = base;
  let runningEquity = base;
  let maxDd = 0;
  for (const t of trades) {
    runningEquity += t.realizedNetPnlUsdt;
    if (runningEquity > peakEquity) peakEquity = runningEquity;
    const dd = peakEquity - runningEquity;
    if (dd > maxDd) maxDd = dd;
  }

  const profitFactor = netLossAbs > 0 ? netWinSum / netLossAbs : netWinSum > 0 ? 9.99 : 0;
  const expectancy = totalTrades > 0 ? netPnl / totalTrades : 0;
  const winRatePct = totalTrades > 0 ? (winningTrades.length / totalTrades) * 100 : 0;
  const feeDragPct = grossWinSum > 0 ? ((totalFees + totalSlippage) / grossWinSum) * 100 : 0;
  const riskAdjustedRatio = netPnl / Math.max(maxDd, 0.01);
  const endingEquity = base + netPnl;
  const netAlphaPct = (netPnl / base) * 100;

  let verdict: PoBaselineComparison["verdict"] = "CAPITAL_PRESERVED_FLAT";
  let summary = `No realized trades yet — capital matches no-trade baseline ($${base.toFixed(2)}).`;
  if (totalTrades > 0) {
    if (netPnl > 0.0001) {
      verdict = "OUTPERFORMING_NO_TRADE";
      summary = `Outperforming cash by +$${netPnl.toFixed(4)} (${netAlphaPct >= 0 ? "+" : ""}${netAlphaPct.toFixed(2)}%) net of fees & slippage.`;
    } else if (netPnl < -0.0001) {
      verdict = "UNDERPERFORMING_NO_TRADE";
      summary = `Trailing cash baseline by -$${Math.abs(netPnl).toFixed(4)} (${netAlphaPct.toFixed(2)}%). Prioritize selectivity over trade count.`;
    } else {
      summary = `Flat against no-trade baseline after ${totalTrades} trades.`;
    }
  }

  return {
    startingCapitalBaseUsdt: roundNum(base, 4),
    strategyEndingEquityUsdt: roundNum(endingEquity, 4),
    noTradeBaselineEquityUsdt: roundNum(base, 4),
    strategyRealizedNetPnlUsdt: roundNum(netPnl, 4),
    noTradeBaselinePnlUsdt: 0,
    netAlphaUsdt: roundNum(netPnl, 4),
    netAlphaPct: roundNum(netAlphaPct, 2),
    totalTrades,
    winningTrades: winningTrades.length,
    losingTrades: losingTrades.length,
    winRatePct: roundNum(winRatePct, 1),
    totalFeesPaidUsdt: roundNum(totalFees, 4),
    totalSlippagePaidUsdt: roundNum(totalSlippage, 4),
    feeDragPctOfGrossWins: roundNum(feeDragPct, 1),
    profitFactor: roundNum(Math.min(99, profitFactor), 2),
    expectancyNetUsdt: roundNum(expectancy, 4),
    maxDrawdownUsdt: roundNum(maxDd, 4),
    riskAdjustedRatio: roundNum(riskAdjustedRatio, 2),
    verdict,
    summary,
  };
}

/**
 * Analyzes closed 15m + 1h Spot candles for confirmed bullish pullback & market structure,
 * calculates dynamic ATR + Support/Resistance SL & TP, and evaluates NET economics.
 */
export function evaluateProfitOptimization(params: {
  symbol: string;
  candles15m: OHLCVCandle[];
  candles1h: OHLCVCandle[];
  bidPrice: number;
  askPrice: number;
  state: StoredProfitOptimizationState;
  liveAvailableUsdt?: number;
  unrealizedPnlIgnoredUsdt?: number;
  nowMs?: number;
}): PoOptimizationEvaluation {
  const nowMs = params.nowMs ?? Date.now();
  const cfg = params.state.config;
  const symbol = params.symbol.trim().toUpperCase();
  const capital = computeCapitalSnapshot(params.state, params.liveAvailableUsdt, params.unrealizedPnlIgnoredUsdt ?? 0);
  const daily = computeDailyStatus(params.state, nowMs);
  const softTargetLabel = `Optional Soft Target: $${cfg.dailyTargetMinUsdt.toFixed(2)}–$${cfg.dailyTargetMaxUsdt.toFixed(2)}/day (never forced)`;

  const rejectionCodes: PoRejectionCode[] = [];
  const reasons: string[] = [];

  const closed15m = filterClosedCandles(params.candles15m, nowMs);
  const closed1h = filterClosedCandles(params.candles1h, nowMs);

  if (closed15m.length < 55 || closed1h.length < 30) {
    rejectionCodes.push("INSUFFICIENT_CLOSED_CANDLES");
    reasons.push(`Need >=55 closed 15m and >=30 closed 1h bars (got ${closed15m.length} / ${closed1h.length}).`);
    return {
      id: makeId("po_eval", nowMs),
      symbol,
      status: "REJECTED",
      approved: false,
      rejectionCodes,
      reasons,
      structure: null,
      stops: null,
      economics: null,
      capital,
      dailySoftTargetLabel: softTargetLabel,
      evaluatedAtMs: nowMs,
    };
  }

  // Staleness check (> 45 min on 15m closed candle)
  const last15m = closed15m[closed15m.length - 1];
  const prev15m = closed15m[closed15m.length - 2];
  if (nowMs - last15m.closeTime > 45 * 60_000) {
    rejectionCodes.push("STALE_DATA");
    reasons.push(`Latest closed 15m candle is stale (${Math.round((nowMs - last15m.closeTime) / 60_000)}m old).`);
  }

  const bid = params.bidPrice > 0 ? params.bidPrice : last15m.close;
  const ask = params.askPrice > 0 ? params.askPrice : last15m.close;
  const mid = (bid + ask) / 2;
  const spreadPct = mid > 0 ? ((ask - bid) / mid) * 100 : 0;

  if (spreadPct > cfg.maxSpreadPct) {
    rejectionCodes.push("SPREAD_UNFAVORABLE");
    reasons.push(`Spread ${spreadPct.toFixed(3)}% exceeds max ${cfg.maxSpreadPct.toFixed(3)}%.`);
  }

  // 1H higher-timeframe trend check
  const closes1h = closed1h.map((c) => c.close);
  const ema21_1h = computeEmaSeries(closes1h, 21);
  const ema50_1h = computeEmaSeries(closes1h, Math.min(50, closes1h.length));
  const last1hClose = closes1h[closes1h.length - 1];
  const e21_1h = ema21_1h[ema21_1h.length - 1];
  const e50_1h = ema50_1h[ema50_1h.length - 1];
  const htf1hBias: "BULLISH" | "BEARISH" | "NEUTRAL" =
    last1hClose >= e21_1h && e21_1h >= e50_1h
      ? "BULLISH"
      : last1hClose < e21_1h && e21_1h < e50_1h
      ? "BEARISH"
      : "NEUTRAL";

  if (htf1hBias !== "BULLISH") {
    rejectionCodes.push("HTF_TREND_NOT_BULLISH");
    reasons.push(`1H trend bias is ${htf1hBias} (Spot long requires BULLISH 1H structure).`);
  }

  // 15M indicators & volatility regime (ATR spike compared strictly to PRIOR window to prevent self-dilution)
  const closes15m = closed15m.map((c) => c.close);
  const ema9Arr = computeEmaSeries(closes15m, 9);
  const ema21Arr = computeEmaSeries(closes15m, 21);
  const ema50Arr = computeEmaSeries(closes15m, 50);
  const ema9 = ema9Arr[ema9Arr.length - 1];
  const ema21 = ema21Arr[ema21Arr.length - 1];
  const ema50 = ema50Arr[ema50Arr.length - 1];
  const rsi14 = computeRsi14(closes15m);
  const macdHist = computeMacdHistogram(closes15m);
  const atr14 = computeAtr14(closed15m);
  const atrPct = mid > 0 ? (atr14 / mid) * 100 : 0;

  // Prior ATR baseline (exclude latest 3 bars so a spike stands out cleanly)
  const priorBars = closed15m.slice(0, closed15m.length - 3);
  const priorAtr = computeAtr14(priorBars);
  const atrSpikeRatio = priorAtr > 0 ? atr14 / priorAtr : 1;

  if (atrPct > cfg.maxAtrPct || atrSpikeRatio > cfg.maxAtrSpikeRatio) {
    rejectionCodes.push("VOLATILITY_EXCESSIVE");
    reasons.push(
      `Excessive volatility: ATR=${atrPct.toFixed(2)}% (max ${cfg.maxAtrPct.toFixed(2)}%), spike=${atrSpikeRatio.toFixed(2)}x (max ${cfg.maxAtrSpikeRatio.toFixed(2)}x).`
    );
  }

  // Market structure: compare recent swing low (last 12 bars excluding current) vs prior swing low (bars -32..-12)
  const recentWindow = closed15m.slice(-13, -1);
  const olderWindow = closed15m.slice(-33, -13);
  const recentSwingLow = Math.min(...recentWindow.map((c) => c.low));
  const olderSwingLow = Math.min(...olderWindow.map((c) => c.low));
  const recentSwingHigh = Math.max(...closed15m.slice(-28, -1).map((c) => c.high));
  const swingHigherLowConfirmed = recentSwingLow >= olderSwingLow * 0.998;

  // Confirmed pullback into EMA21 / prior support zone (not chasing extended top)
  const pullbackBars = closed15m.slice(-6);
  const touchedValueZone = pullbackBars.some((c) => c.low <= ema21 * 1.006 && c.low >= ema50 * 0.985);
  const notOverextended = last15m.close <= ema9 + Math.max(atr14 * 1.25, last15m.close * 0.008);
  const pullbackToValueZone = touchedValueZone && notOverextended;

  // Bullish rejection / confirmation bounce (close back above open & EMA9, stabilizing RSI)
  const lowerWick = Math.min(last15m.open, last15m.close) - last15m.low;
  const body = Math.abs(last15m.close - last15m.open);
  const rejectionBounceConfirmed =
    (last15m.close > last15m.open && last15m.close >= ema9 * 0.999) ||
    (lowerWick >= body * 1.1 && last15m.close >= prev15m.low && last15m.close >= ema21 * 0.998);

  if (!swingHigherLowConfirmed) {
    rejectionCodes.push("STRUCTURE_UNFAVORABLE");
    reasons.push(
      `No higher-low structure (recent low ${recentSwingLow.toFixed(4)} < prior low ${olderSwingLow.toFixed(4)}).`
    );
  }
  if (!pullbackToValueZone || !rejectionBounceConfirmed || rsi14 > 70 || rsi14 < 34) {
    rejectionCodes.push("NO_CONFIRMED_PULLBACK");
    reasons.push(
      `Pullback confirmation incomplete (valueZone=${pullbackToValueZone}, bounce=${rejectionBounceConfirmed}, RSI=${rsi14.toFixed(1)}).`
    );
  }

  let structureScore = 0;
  if (htf1hBias === "BULLISH") structureScore += 25;
  if (swingHigherLowConfirmed) structureScore += 25;
  if (pullbackToValueZone) structureScore += 25;
  if (rejectionBounceConfirmed) structureScore += 15;
  if (macdHist >= -0.0001 && rsi14 >= 40 && rsi14 <= 64) structureScore += 10;

  const structure: PoEntryStructureCheck = {
    htf1hBias,
    ema9: roundNum(ema9, 6),
    ema21: roundNum(ema21, 6),
    ema50: roundNum(ema50, 6),
    rsi14: roundNum(rsi14, 2),
    macdHistogram: roundNum(macdHist, 8),
    priorSupport: roundNum(recentSwingLow, 6),
    priorResistance: roundNum(recentSwingHigh, 6),
    swingHigherLowConfirmed,
    pullbackToValueZone,
    rejectionBounceConfirmed,
    structureScore,
    atr14: roundNum(atr14, 6),
    atrPct: roundNum(atrPct, 3),
    atrSpikeRatio: roundNum(atrSpikeRatio, 2),
    spreadPct: roundNum(spreadPct, 3),
    summary:
      structureScore >= 80
        ? "Confirmed bullish pullback with higher-low structure."
        : "Waiting for cleaner pullback/structure alignment.",
  };

  // Dynamic SL & TP using ATR and Support/Resistance
  const entryPrice = ask; // Conservative buy fill at ask
  const effectiveAtr = atr14 > 0 ? atr14 : entryPrice * 0.008;
  const supportSl = recentSwingLow - effectiveAtr * 0.35;
  const atrSl = entryPrice - effectiveAtr * 1.6;
  const stopLoss = Math.min(supportSl, atrSl);
  const slAnchor = supportSl <= atrSl ? "SWING_SUPPORT_MINUS_0.35_ATR" : "ENTRY_MINUS_1.6_ATR";

  const minFloorSl = entryPrice * 0.92;
  const finalStopLoss = Math.max(minFloorSl, Math.min(entryPrice * 0.994, stopLoss));

  // Take profit anchored to resistance (only if it clears cost-adjusted net R:R) or ATR extension
  const perUnitRoundTripCost =
    entryPrice * (cfg.takerFeeRate + cfg.makerFeeRate + spreadPct / 100 + cfg.slippageRatePerSide * 2);
  const resistanceTp = recentSwingHigh - effectiveAtr * 0.15;
  const riskDist = Math.max(entryPrice - finalStopLoss, entryPrice * 0.005);
  const minCostAdjustedGain = cfg.minNetRewardRisk * (riskDist + perUnitRoundTripCost) + perUnitRoundTripCost;
  const atrTp = entryPrice + Math.max(minCostAdjustedGain * 1.08, effectiveAtr * 3.5);
  const useResistance = resistanceTp > entryPrice + minCostAdjustedGain;
  const finalTakeProfit = useResistance ? resistanceTp : atrTp;
  const tpAnchor = useResistance ? "RESISTANCE_MINUS_0.15_ATR" : "COST_AWARE_ATR_EXTENSION";

  const stops: PoDynamicStops = {
    entryPrice: roundNum(entryPrice, 6),
    stopLoss: roundNum(finalStopLoss, 6),
    takeProfit: roundNum(finalTakeProfit, 6),
    slAnchor,
    tpAnchor,
    stopDistancePct: roundNum(((entryPrice - finalStopLoss) / entryPrice) * 100, 3),
    targetDistancePct: roundNum(((finalTakeProfit - entryPrice) / entryPrice) * 100, 3),
  };

  // Calculate size from risk budget (realized-only equity) & cap by deployable capital after reserve
  const perUnitRisk = Math.max(entryPrice - finalStopLoss, 1e-9);
  const qtyFromRisk = capital.currentRiskBudgetUsdt / perUnitRisk;
  const maxQtyFromDeployable =
    entryPrice > 0 ? capital.deployableCapitalUsdt / (entryPrice * (1 + cfg.takerFeeRate + cfg.slippageRatePerSide)) : 0;
  const quantity = Math.max(0, Math.min(qtyFromRisk, maxQtyFromDeployable));
  const notionalUsdt = quantity * entryPrice;

  const entryFeeUsdt = notionalUsdt * cfg.takerFeeRate;
  const exitTpNotional = quantity * finalTakeProfit;
  const exitSlNotional = quantity * finalStopLoss;
  const exitFeeTpUsdt = exitTpNotional * cfg.makerFeeRate;
  const exitFeeSlUsdt = exitSlNotional * cfg.takerFeeRate;
  const spreadCostUsdt = notionalUsdt * (spreadPct / 100);
  const slippageCostUsdt = (notionalUsdt + exitTpNotional) * cfg.slippageRatePerSide;
  const totalExpectedCostsUsdt = entryFeeUsdt + exitFeeTpUsdt + spreadCostUsdt + slippageCostUsdt;

  const expectedGrossProfitUsdt = Math.max(0, (finalTakeProfit - entryPrice) * quantity);
  const expectedNetProfitUsdt = expectedGrossProfitUsdt - totalExpectedCostsUsdt;
  const expectedMaxGrossLossUsdt = Math.max(0, (entryPrice - finalStopLoss) * quantity);
  const expectedMaxNetLossUsdt =
    expectedMaxGrossLossUsdt + entryFeeUsdt + exitFeeSlUsdt + spreadCostUsdt + (notionalUsdt + exitSlNotional) * cfg.slippageRatePerSide;

  const grossRr = expectedMaxGrossLossUsdt > 0 ? expectedGrossProfitUsdt / expectedMaxGrossLossUsdt : 0;
  const netRr = expectedMaxNetLossUsdt > 0 ? expectedNetProfitUsdt / expectedMaxNetLossUsdt : 0;
  const feeDragPct = expectedGrossProfitUsdt > 0 ? (totalExpectedCostsUsdt / expectedGrossProfitUsdt) * 100 : 100;

  const economics: PoCostAndRewardBreakdown = {
    notionalUsdt: roundNum(notionalUsdt, 4),
    quantity: roundNum(quantity, 6),
    entryFeeUsdt: roundNum(entryFeeUsdt, 5),
    exitFeeTpUsdt: roundNum(exitFeeTpUsdt, 5),
    exitFeeSlUsdt: roundNum(exitFeeSlUsdt, 5),
    spreadCostUsdt: roundNum(spreadCostUsdt, 5),
    slippageCostUsdt: roundNum(slippageCostUsdt, 5),
    totalExpectedCostsUsdt: roundNum(totalExpectedCostsUsdt, 5),
    expectedGrossProfitUsdt: roundNum(expectedGrossProfitUsdt, 4),
    expectedNetProfitUsdt: roundNum(expectedNetProfitUsdt, 4),
    expectedMaxGrossLossUsdt: roundNum(expectedMaxGrossLossUsdt, 4),
    expectedMaxNetLossUsdt: roundNum(expectedMaxNetLossUsdt, 4),
    grossRewardRiskRatio: roundNum(grossRr, 2),
    netRewardRiskRatio: roundNum(netRr, 2),
    feeDragPctOfGrossProfit: roundNum(feeDragPct, 1),
  };

  if (capital.deployableCapitalUsdt <= 0 || notionalUsdt <= 0) {
    rejectionCodes.push("INSUFFICIENT_DEPLOYABLE_AFTER_RESERVE");
    reasons.push(
      `Insufficient deployable capital after ${(cfg.capitalReservePct * 100).toFixed(0)}% reserve ($${capital.deployableCapitalUsdt.toFixed(2)}).`
    );
  }
  if (expectedNetProfitUsdt <= 0) {
    rejectionCodes.push("NON_POSITIVE_NET_PROFIT");
    reasons.push(`Expected net profit after fees & slippage is non-positive ($${expectedNetProfitUsdt.toFixed(4)}).`);
  }
  if (netRr < cfg.minNetRewardRisk) {
    rejectionCodes.push("INSUFFICIENT_NET_RR");
    reasons.push(`Net R:R ${netRr.toFixed(2)}:1 is below minimum ${cfg.minNetRewardRisk.toFixed(2)}:1 after all costs.`);
  }

  // Distinguish MISSED_SKIPPED (valid technical setup skipped intentionally due to soft target / cooldown / entry cap)
  const technicalValid = rejectionCodes.length === 0;
  if (!daily.newEntriesAllowed) {
    if (daily.softTargetReached && cfg.stopAfterSoftTargetReached) {
      rejectionCodes.push("DAILY_SOFT_TARGET_REACHED");
    } else if (daily.remainingCooldownSeconds > 0) {
      rejectionCodes.push("LOSS_RECOVERY_GUARD_ACTIVE");
    } else {
      rejectionCodes.push("DAILY_ENTRY_CAP_REACHED");
    }
    if (daily.blockedReason) reasons.push(daily.blockedReason);
  }

  let status: PoDecisionStatus = "OPTIMIZED_READY";
  let approved = true;
  if (!technicalValid) {
    status = "REJECTED";
    approved = false;
  } else if (!daily.newEntriesAllowed) {
    status = "MISSED_SKIPPED";
    approved = false;
  }

  return {
    id: makeId("po_eval", nowMs),
    symbol,
    status,
    approved,
    rejectionCodes,
    reasons: reasons.length > 0 ? reasons : [`Passed pullback, structure, volatility, spread, reserve & NET R:R (${netRr.toFixed(2)}:1) gates.`],
    structure,
    stops,
    economics,
    capital,
    dailySoftTargetLabel: softTargetLabel,
    evaluatedAtMs: nowMs,
  };
}

/**
 * Intelligent trailing protection: NEVER trails prematurely in noise.
 * Activates only when unrealized NET gain >= trailingActivateAtR (default 1.0R)
 * AND the raised SL locks >= trailingMinLockNetUsdt AFTER round-trip fees + slippage.
 * Only ever moves Spot LONG SL upward.
 */
export function evaluateIntelligentTrailingStop(params: {
  symbol: string;
  entryPrice: number;
  currentPrice: number;
  peakPrice: number;
  currentStopLoss: number;
  initialStopLoss: number;
  quantity: number;
  atr14: number;
  config: PoConfig;
  nowMs?: number;
}): PoTrailingEvaluation {
  const nowMs = params.nowMs ?? Date.now();
  const { entryPrice, currentPrice, peakPrice, currentStopLoss, initialStopLoss, quantity, atr14, config } = params;
  const effectivePeak = Math.max(peakPrice, currentPrice);
  const entryNotional = entryPrice * quantity;
  const currentNotional = currentPrice * quantity;
  const estCosts =
    entryNotional * config.takerFeeRate +
    currentNotional * config.takerFeeRate +
    (entryNotional + currentNotional) * config.slippageRatePerSide;

  const unrealizedGross = (currentPrice - entryPrice) * quantity;
  const unrealizedNet = unrealizedGross - estCosts;
  const initialRiskUsdt = Math.max(0.0001, (entryPrice - initialStopLoss) * quantity + estCosts);
  const currentNetR = unrealizedNet / initialRiskUsdt;

  // Breakeven price covering entry/exit fees + slippage + min net profit lock
  const costPerUnit = quantity > 0 ? (estCosts + config.trailingMinLockNetUsdt) / quantity : 0;
  const minProfitLockSl = entryPrice + costPerUnit;
  const atrTrailSl = effectivePeak - Math.max(atr14, currentPrice * 0.004) * config.trailingAtrMultiplier;
  const candidateSl = Math.max(minProfitLockSl, atrTrailSl);

  if (currentNetR < config.trailingActivateAtR) {
    return {
      symbol: params.symbol.toUpperCase(),
      action: "HOLD_INITIAL_SL",
      justified: false,
      reason: `Unrealized net gain is ${currentNetR.toFixed(2)}R (< ${config.trailingActivateAtR.toFixed(2)}R activation). Hold initial SL to avoid premature shakeout.`,
      entryPrice: roundNum(entryPrice, 6),
      currentPrice: roundNum(currentPrice, 6),
      peakPrice: roundNum(effectivePeak, 6),
      currentStopLoss: roundNum(currentStopLoss, 6),
      recommendedStopLoss: roundNum(currentStopLoss, 6),
      quantity: roundNum(quantity, 6),
      unrealizedGrossPnlUsdt: roundNum(unrealizedGross, 4),
      estimatedRoundTripCostsUsdt: roundNum(estCosts, 4),
      unrealizedNetPnlUsdt: roundNum(unrealizedNet, 4),
      currentNetR: roundNum(currentNetR, 2),
      lockedNetProfitAtNewSlUsdt: 0,
      evaluatedAtMs: nowMs,
    };
  }

  // Must strictly raise SL (never widen risk) and stay safely below current price
  const maxAllowedSl = currentPrice * 0.997;
  const boundedCandidate = Math.min(candidateSl, maxAllowedSl);
  const lockedNetAtCandidate = (boundedCandidate - entryPrice) * quantity - estCosts;

  if (boundedCandidate <= currentStopLoss * 1.0005 || lockedNetAtCandidate < config.trailingMinLockNetUsdt) {
    return {
      symbol: params.symbol.toUpperCase(),
      action: "NO_JUSTIFICATION",
      justified: false,
      reason:
        boundedCandidate <= currentStopLoss * 1.0005
          ? `Candidate trailing SL (${boundedCandidate.toFixed(4)}) does not materially improve current SL (${currentStopLoss.toFixed(4)}).`
          : `Candidate trailing SL would lock only $${lockedNetAtCandidate.toFixed(4)} net (< $${config.trailingMinLockNetUsdt.toFixed(2)} min lock).`,
      entryPrice: roundNum(entryPrice, 6),
      currentPrice: roundNum(currentPrice, 6),
      peakPrice: roundNum(effectivePeak, 6),
      currentStopLoss: roundNum(currentStopLoss, 6),
      recommendedStopLoss: roundNum(currentStopLoss, 6),
      quantity: roundNum(quantity, 6),
      unrealizedGrossPnlUsdt: roundNum(unrealizedGross, 4),
      estimatedRoundTripCostsUsdt: roundNum(estCosts, 4),
      unrealizedNetPnlUsdt: roundNum(unrealizedNet, 4),
      currentNetR: roundNum(currentNetR, 2),
      lockedNetProfitAtNewSlUsdt: roundNum(Math.max(0, lockedNetAtCandidate), 4),
      evaluatedAtMs: nowMs,
    };
  }

  const isFirstTrail = currentStopLoss < minProfitLockSl;
  return {
    symbol: params.symbol.toUpperCase(),
    action: isFirstTrail ? "ACTIVATE_TRAILING" : "RAISE_TRAILING_SL",
    justified: true,
    reason: `At +${currentNetR.toFixed(2)}R net, raising SL locks ~+$${lockedNetAtCandidate.toFixed(4)} net profit after fees & slippage.`,
    entryPrice: roundNum(entryPrice, 6),
    currentPrice: roundNum(currentPrice, 6),
    peakPrice: roundNum(effectivePeak, 6),
    currentStopLoss: roundNum(currentStopLoss, 6),
    recommendedStopLoss: roundNum(boundedCandidate, 6),
    quantity: roundNum(quantity, 6),
    unrealizedGrossPnlUsdt: roundNum(unrealizedGross, 4),
    estimatedRoundTripCostsUsdt: roundNum(estCosts, 4),
    unrealizedNetPnlUsdt: roundNum(unrealizedNet, 4),
    currentNetR: roundNum(currentNetR, 2),
    lockedNetProfitAtNewSlUsdt: roundNum(lockedNetAtCandidate, 4),
    evaluatedAtMs: nowMs,
  };
}

export function buildFullResponse(
  state: StoredProfitOptimizationState,
  liveAvailableUsdt?: number,
  unrealizedPnlIgnoredUsdt: number = 0,
  nowMs: number = Date.now()
) {
  return {
    ...state,
    capital: computeCapitalSnapshot(state, liveAvailableUsdt, unrealizedPnlIgnoredUsdt),
    daily: computeDailyStatus(state, nowMs),
    baseline: computeBaselineComparison(state),
  };
}

export async function updateProfitOptimizationConfig(
  uid: string,
  vault: FreePlanStorageVault,
  patch: Partial<PoConfig> & { startingCapitalBaseUsdt?: number }
): Promise<StoredProfitOptimizationState> {
  const current = await vault.getProfitOptimizationState(uid);
  const next: StoredProfitOptimizationState = {
    ...current,
    startingCapitalBaseUsdt:
      patch.startingCapitalBaseUsdt !== undefined && Number.isFinite(patch.startingCapitalBaseUsdt)
        ? Math.max(1, patch.startingCapitalBaseUsdt)
        : current.startingCapitalBaseUsdt,
    config: {
      ...current.config,
      capitalReservePct:
        patch.capitalReservePct !== undefined ? patch.capitalReservePct : current.config.capitalReservePct,
      baseRiskPct: patch.baseRiskPct !== undefined ? patch.baseRiskPct : current.config.baseRiskPct,
      minNetRewardRisk:
        patch.minNetRewardRisk !== undefined ? Math.max(1.5, patch.minNetRewardRisk) : current.config.minNetRewardRisk,
      dailyTargetMinUsdt:
        patch.dailyTargetMinUsdt !== undefined ? patch.dailyTargetMinUsdt : current.config.dailyTargetMinUsdt,
      dailyTargetMaxUsdt:
        patch.dailyTargetMaxUsdt !== undefined ? patch.dailyTargetMaxUsdt : current.config.dailyTargetMaxUsdt,
      stopAfterSoftTargetReached:
        patch.stopAfterSoftTargetReached !== undefined
          ? patch.stopAfterSoftTargetReached
          : current.config.stopAfterSoftTargetReached,
      stopAtTargetBand: patch.stopAtTargetBand === "MAX" ? "MAX" : patch.stopAtTargetBand === "MIN" ? "MIN" : current.config.stopAtTargetBand,
      maxEntriesPerDay:
        patch.maxEntriesPerDay !== undefined ? patch.maxEntriesPerDay : current.config.maxEntriesPerDay,
      maxSpreadPct: patch.maxSpreadPct !== undefined ? patch.maxSpreadPct : current.config.maxSpreadPct,
      maxAtrPct: patch.maxAtrPct !== undefined ? patch.maxAtrPct : current.config.maxAtrPct,
      maxAtrSpikeRatio:
        patch.maxAtrSpikeRatio !== undefined ? patch.maxAtrSpikeRatio : current.config.maxAtrSpikeRatio,
      makerFeeRate: patch.makerFeeRate !== undefined ? patch.makerFeeRate : current.config.makerFeeRate,
      takerFeeRate: patch.takerFeeRate !== undefined ? patch.takerFeeRate : current.config.takerFeeRate,
      slippageRatePerSide:
        patch.slippageRatePerSide !== undefined ? patch.slippageRatePerSide : current.config.slippageRatePerSide,
      trailingActivateAtR:
        patch.trailingActivateAtR !== undefined ? patch.trailingActivateAtR : current.config.trailingActivateAtR,
      trailingAtrMultiplier:
        patch.trailingAtrMultiplier !== undefined ? patch.trailingAtrMultiplier : current.config.trailingAtrMultiplier,
      trailingMinLockNetUsdt:
        patch.trailingMinLockNetUsdt !== undefined ? patch.trailingMinLockNetUsdt : current.config.trailingMinLockNetUsdt,
      cooldownAfterLossMinutes:
        patch.cooldownAfterLossMinutes !== undefined
          ? patch.cooldownAfterLossMinutes
          : current.config.cooldownAfterLossMinutes,
      updatedAtMs: Date.now(),
    },
  };
  return vault.saveProfitOptimizationState(uid, next);
}

export async function evaluateSymbolLive(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  symbol: string,
  unrealizedPnlIgnoredUsdt: number = 0,
  nowMs: number = Date.now()
) {
  const cleanSym = symbol.trim().toUpperCase();
  if (!/^[A-Z0-9]{4,16}$/.test(cleanSym) || !cleanSym.endsWith("USDT")) {
    throw new Error("Provide a valid Spot USDT symbol (e.g. BTCUSDT, SOLUSDT).");
  }
  const state = await vault.getProfitOptimizationState(uid);
  const creds = await vault.getCredentials(uid);

  const [candles15m, candles1h, book, spotAcc] = await Promise.all([
    client.getSpotKlines(cleanSym, "15m", 90, "MAINNET"),
    client.getSpotKlines(cleanSym, "1h", 70, "MAINNET"),
    client.getSpotBookTicker(cleanSym, "MAINNET"),
    creds && creds.environment === "MAINNET"
      ? client.getSpotAccount(creds.apiKey, creds.apiSecret, "MAINNET").catch(() => null)
      : Promise.resolve(null),
  ]);

  const liveUsdt = spotAcc
    ? (spotAcc.balances.find((b) => b.asset.toUpperCase() === "USDT")?.free ?? 0)
    : undefined;
  const evaluation = evaluateProfitOptimization({
    symbol: cleanSym,
    candles15m,
    candles1h,
    bidPrice: book.bidPrice,
    askPrice: book.askPrice,
    state,
    liveAvailableUsdt: liveUsdt,
    unrealizedPnlIgnoredUsdt,
    nowMs,
  });

  let rejected = state.rejectedOpportunities;
  let missed = state.missedOpportunities;
  if (evaluation.status === "REJECTED" || evaluation.status === "MISSED_SKIPPED") {
    const logItem: PoOpportunityLogItem = {
      id: makeId("po_opp", nowMs),
      symbol: cleanSym,
      category: evaluation.status === "MISSED_SKIPPED" ? "MISSED" : "REJECTED",
      codes: evaluation.rejectionCodes,
      reasons: evaluation.reasons,
      referencePrice: evaluation.stops?.entryPrice ?? book.askPrice,
      proposedStopLoss: evaluation.stops?.stopLoss ?? null,
      proposedTakeProfit: evaluation.stops?.takeProfit ?? null,
      netRewardRiskRatio: evaluation.economics?.netRewardRiskRatio ?? null,
      expectedNetProfitUsdt: evaluation.economics?.expectedNetProfitUsdt ?? null,
      spreadPct: evaluation.structure?.spreadPct ?? null,
      atrPct: evaluation.structure?.atrPct ?? null,
      followUpPrice: null,
      hypotheticalNetOutcomeUsdt: null,
      recordedAtMs: nowMs,
      followedUpAtMs: null,
    };
    if (logItem.category === "MISSED") {
      missed = [logItem, ...missed].slice(0, 150);
    } else {
      rejected = [logItem, ...rejected].slice(0, 150);
    }
  }

  const saved = await vault.saveProfitOptimizationState(uid, {
    ...state,
    rejectedOpportunities: rejected,
    missedOpportunities: missed,
    lastEvaluation: evaluation,
  });

  return {
    evaluation,
    ...buildFullResponse(saved, liveUsdt, unrealizedPnlIgnoredUsdt, nowMs),
  };
}

export async function evaluateTrailingLive(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  req: {
    symbol: string;
    entryPrice: number;
    peakPrice: number;
    currentStopLoss: number;
    initialStopLoss: number;
    quantity: number;
    currentPrice?: number;
    atr14?: number;
  },
  nowMs: number = Date.now()
) {
  const cleanSym = req.symbol.trim().toUpperCase();
  const state = await vault.getProfitOptimizationState(uid);
  let livePrice = req.currentPrice && req.currentPrice > 0 ? req.currentPrice : 0;
  let atr14 = req.atr14 && req.atr14 > 0 ? req.atr14 : 0;

  if (livePrice <= 0) {
    const ticker = await client.getSpotTicker(cleanSym, "MAINNET");
    livePrice = ticker.price;
  }
  if (atr14 <= 0) {
    const candles = await client.getSpotKlines(cleanSym, "15m", 40, "MAINNET");
    const closed = filterClosedCandles(candles, nowMs);
    atr14 = computeAtr14(closed);
  }

  const trailing = evaluateIntelligentTrailingStop({
    symbol: cleanSym,
    entryPrice: req.entryPrice,
    currentPrice: livePrice,
    peakPrice: req.peakPrice,
    currentStopLoss: req.currentStopLoss,
    initialStopLoss: req.initialStopLoss,
    quantity: req.quantity,
    atr14,
    config: state.config,
    nowMs,
  });

  const saved = await vault.saveProfitOptimizationState(uid, {
    ...state,
    lastTrailingEvaluation: trailing,
  });

  return {
    trailing,
    ...buildFullResponse(saved, undefined, 0, nowMs),
  };
}

export async function recordRealizedTrade(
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
    expectedNetProfitUsdt?: number;
    exitReason?: string;
    trailingUsed?: boolean;
    openedAtMs?: number;
    closedAtMs?: number;
  }
) {
  const state = await vault.getProfitOptimizationState(uid);
  const nowMs = req.closedAtMs ?? Date.now();
  const entryNotional = req.entryPrice * req.quantity;
  const exitNotional = req.exitPrice * req.quantity;
  const entryFee = req.entryFeeUsdt !== undefined ? req.entryFeeUsdt : entryNotional * state.config.takerFeeRate;
  const exitFee = req.exitFeeUsdt !== undefined ? req.exitFeeUsdt : exitNotional * state.config.takerFeeRate;
  const slippage =
    req.slippageUsdt !== undefined
      ? req.slippageUsdt
      : (entryNotional + exitNotional) * state.config.slippageRatePerSide;
  const totalCosts = entryFee + exitFee + slippage;
  const grossPnl = (req.exitPrice - req.entryPrice) * req.quantity;
  const netPnl = grossPnl - totalCosts;
  const expectedNet = req.expectedNetProfitUsdt ?? netPnl;

  const record: PoTradeRecord = {
    id: makeId("po_trd", nowMs),
    symbol: req.symbol.trim().toUpperCase(),
    entryPrice: roundNum(req.entryPrice, 6),
    exitPrice: roundNum(req.exitPrice, 6),
    quantity: roundNum(req.quantity, 6),
    entryFeeUsdt: roundNum(entryFee, 5),
    exitFeeUsdt: roundNum(exitFee, 5),
    slippageUsdt: roundNum(slippage, 5),
    totalCostsUsdt: roundNum(totalCosts, 5),
    expectedNetProfitUsdt: roundNum(expectedNet, 4),
    realizedGrossPnlUsdt: roundNum(grossPnl, 4),
    realizedNetPnlUsdt: roundNum(netPnl, 4),
    slippageVarianceUsdt: roundNum(netPnl - expectedNet, 4),
    exitReason: (req.exitReason || "MANUAL_OR_OCO").slice(0, 64),
    trailingUsed: Boolean(req.trailingUsed),
    openedAtMs: req.openedAtMs ?? nowMs,
    closedAtMs: nowMs,
  };

  const saved = await vault.saveProfitOptimizationState(uid, {
    ...state,
    closedTrades: [record, ...state.closedTrades].slice(0, 250),
    entryTimestampsMs: [...state.entryTimestampsMs, record.openedAtMs].slice(-100),
  });

  return {
    trade: record,
    ...buildFullResponse(saved, undefined, 0, nowMs),
  };
}

export async function refreshOpportunityFollowUps(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  nowMs: number = Date.now()
) {
  const state = await vault.getProfitOptimizationState(uid);
  const allTickers = await client.getSpot24hTickers("MAINNET").catch(() => []);
  const priceMap = new Map<string, number>();
  for (const t of allTickers) priceMap.set(t.symbol, t.lastPrice);

  const updateItem = (item: PoOpportunityLogItem): PoOpportunityLogItem => {
    const px = priceMap.get(item.symbol);
    if (!px || px <= 0 || item.referencePrice <= 0) return item;
    // Assume $10 reference counterfactual net move after round-trip taker+slippage so comparisons are apples-to-apples
    const refQty = 10 / item.referencePrice;
    const gross = (px - item.referencePrice) * refQty;
    const costs = 10 * (state.config.takerFeeRate * 2 + state.config.slippageRatePerSide * 2);
    return {
      ...item,
      followUpPrice: roundNum(px, 6),
      hypotheticalNetOutcomeUsdt: roundNum(gross - costs, 4),
      followedUpAtMs: nowMs,
    };
  };

  const saved = await vault.saveProfitOptimizationState(uid, {
    ...state,
    rejectedOpportunities: state.rejectedOpportunities.map((item, idx) => (idx < 25 ? updateItem(item) : item)),
    missedOpportunities: state.missedOpportunities.map((item, idx) => (idx < 25 ? updateItem(item) : item)),
  });

  return buildFullResponse(saved, undefined, 0, nowMs);
}
