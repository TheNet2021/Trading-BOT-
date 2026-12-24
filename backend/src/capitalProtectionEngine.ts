import { BinanceFuturesClient } from "./binanceClient";
import { FreePlanStorageVault } from "./storageVault";
import {
  CpAlert,
  CpAlertSeverity,
  CpClosedTrade,
  CpConfig,
  CpDailySnapshot,
  CpDecisionCode,
  CpFilterValidation,
  CpProtectedPosition,
  CpReconciliationReport,
  CpSizingEvaluation,
  MicroGrowthSymbolFilters,
  StoredCapitalProtectionState,
} from "./types";

const STABLE_ASSETS = new Set(["USDT", "USDC", "FDUSD", "TUSD", "BUSD", "DAI", "USDP", "EUR", "AEUR", "EURI"]);

function utcDayKey(tsMs: number): string {
  return new Date(tsMs).toISOString().slice(0, 10);
}

function makeId(prefix: string): string {
  return `${prefix}_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 7)}`;
}

function decimalsFromStep(step: number): number {
  if (!Number.isFinite(step) || step <= 0) return 8;
  const s = step.toString();
  if (s.includes("e-")) {
    const exp = Number(s.split("e-")[1]);
    return Number.isFinite(exp) ? Math.min(10, Math.max(0, exp)) : 8;
  }
  const idx = s.indexOf(".");
  return idx >= 0 ? s.length - idx - 1 : 0;
}

export function floorToStep(value: number, step: number): number {
  if (!Number.isFinite(value) || value <= 0) return 0;
  if (!Number.isFinite(step) || step <= 0) return Number(value.toFixed(8));
  const dec = decimalsFromStep(step);
  // Add tiny epsilon to counteract binary floating-point undershoot (e.g. 0.3 / 0.1 = 2.9999999999999996)
  const units = Math.floor(value / step + 1e-12);
  return Number((units * step).toFixed(dec));
}

export function roundToTick(value: number, tick: number): number {
  if (!Number.isFinite(value) || value <= 0) return 0;
  if (!Number.isFinite(tick) || tick <= 0) return Number(value.toFixed(8));
  const dec = decimalsFromStep(tick);
  const units = Math.round(value / tick);
  return Number((units * tick).toFixed(dec));
}

export function formatByStep(value: number, step: number): string {
  const dec = decimalsFromStep(step);
  return value.toFixed(dec);
}

function pushAlert(
  state: StoredCapitalProtectionState,
  severity: CpAlertSeverity,
  code: string,
  symbol: string,
  message: string,
  nowMs: number = Date.now()
): StoredCapitalProtectionState {
  const alert: CpAlert = {
    id: makeId("cpa"),
    severity,
    code,
    symbol: symbol.toUpperCase(),
    message,
    acknowledged: false,
    timestampMs: nowMs,
  };
  return {
    ...state,
    alerts: [alert, ...state.alerts].slice(0, 150),
  };
}

export function computeDailySnapshot(
  state: StoredCapitalProtectionState,
  currentEquityUsdt: number,
  nowMs: number = Date.now()
): CpDailySnapshot {
  const today = utcDayKey(nowMs);
  const startingEquityUsdt =
    state.dailyEquityUtcDay === today && state.dailyStartingEquityUsdt > 0
      ? state.dailyStartingEquityUsdt
      : currentEquityUsdt > 0
      ? currentEquityUsdt
      : 4.5;

  const todayRealizedNetPnlUsdt = state.closedTrades
    .filter((t) => utcDayKey(t.closedAtMs) === today)
    .reduce((sum, t) => sum + t.netRealizedPnlUsdt, 0);

  const todayEntriesCount = state.entryTimestampsMs.filter((ts) => utcDayKey(ts) === today).length;
  const pctLimitUsdt = startingEquityUsdt * Math.min(0.02, Math.max(0.005, state.config.dailyLossLimitPct));
  const effectiveDailyLossLimitUsdt = state.config.absoluteDailyLossCapEnabled
    ? Math.min(pctLimitUsdt, Math.max(0.01, state.config.dailyLossAbsoluteCapUsdt))
    : pctLimitUsdt;

  const dailyLossLimitReached = todayRealizedNetPnlUsdt <= -effectiveDailyLossLimitUsdt + 1e-9;
  const dailyEntryCapReached = todayEntriesCount >= 2; // Hard-locked to 2 entries/day

  let newEntriesBlockedReason: string | null = null;
  if (dailyLossLimitReached) {
    newEntriesBlockedReason = `Daily loss limit reached ($${todayRealizedNetPnlUsdt.toFixed(4)} <= -$${effectiveDailyLossLimitUsdt.toFixed(4)}). New entries halted until next UTC day.`;
  } else if (dailyEntryCapReached) {
    newEntriesBlockedReason = `Daily entry cap reached (${todayEntriesCount}/2 entries today).`;
  }

  return {
    utcDay: today,
    startingEquityUsdt: Number(startingEquityUsdt.toFixed(4)),
    todayRealizedNetPnlUsdt: Number(todayRealizedNetPnlUsdt.toFixed(4)),
    todayEntriesCount,
    effectiveDailyLossLimitUsdt: Number(effectiveDailyLossLimitUsdt.toFixed(4)),
    dailyLossLimitReached,
    dailyEntryCapReached,
    newEntriesBlockedReason,
  };
}

/**
 * Pure deterministic Capital Protection & Position Sizing Evaluator.
 * Strictly enforces:
 *  - REAL Binance Spot only (no leverage, no Futures, no borrowing)
 *  - Max 1 open position, max 2 entries/day
 *  - Target risk 1% of equity, absolute ceiling 2% of equity
 *  - Daily realized loss limit min(2% of starting daily equity, $0.09)
 *  - Fee & cash reserve deduction before sizing
 *  - Live LOT_SIZE, MIN_NOTIONAL / NOTIONAL, and PRICE_FILTER validation
 *  - NEVER increases risk or bypasses minimum order requirements (returns INSUFFICIENT_CAPITAL)
 */
export function evaluateCapitalProtectionSizing(input: {
  symbol: string;
  filters: MicroGrowthSymbolFilters;
  bidPrice: number;
  askPrice: number;
  proposedStopLoss: number;
  proposedTakeProfit: number;
  accountEquityUsdt: number;
  availableUsdt: number;
  makerFeeRate: number;
  takerFeeRate: number;
  spotEnabled: boolean;
  withdrawalsDisabled: boolean;
  isMainnet: boolean;
  requestedLeverage?: number;
  state: StoredCapitalProtectionState;
  nowMs?: number;
}): CpSizingEvaluation {
  const now = input.nowMs ?? Date.now();
  const cfg = input.state.config;
  const symbol = input.symbol.toUpperCase();
  const daily = computeDailySnapshot(input.state, input.accountEquityUsdt, now);
  const spreadPct =
    input.bidPrice > 0 && input.askPrice >= input.bidPrice
      ? ((input.askPrice - input.bidPrice) / input.bidPrice) * 100
      : 0;
  const spreadAbs =
    input.bidPrice > 0 && input.askPrice >= input.bidPrice
      ? input.askPrice - input.bidPrice
      : 0;

  const roundedEntry = roundToTick(input.askPrice, input.filters.tickSize);
  const roundedSl = roundToTick(input.proposedStopLoss, input.filters.tickSize);
  const roundedTp = roundToTick(input.proposedTakeProfit, input.filters.tickSize);

  const filterValidation: CpFilterValidation = {
    symbol,
    baseAsset: input.filters.baseAsset,
    status: input.filters.status,
    stepSize: input.filters.stepSize,
    minQty: input.filters.minQty,
    maxQty: input.filters.maxQty,
    tickSize: input.filters.tickSize,
    minPrice: input.filters.minPrice,
    maxPrice: input.filters.maxPrice,
    minNotional: input.filters.minNotional,
    lotSizeValid: false,
    notionalValid: false,
    pricePrecisionValid: false,
    notes: [],
  };

  const targetRiskPct = Math.min(0.02, Math.max(0.0025, cfg.targetRiskPct));
  const maxRiskCeilingPct = Math.min(0.02, Math.max(targetRiskPct, cfg.maxRiskCeilingPct));
  const targetRiskUsdt = input.accountEquityUsdt * targetRiskPct;
  const maxRiskCeilingUsdt = input.accountEquityUsdt * maxRiskCeilingPct;

  // Reserve cash buffer + explicit fee & slippage buffer before sizing
  const reservedCashUsdt = input.availableUsdt * Math.min(0.3, Math.max(0, cfg.cashReservePct));
  const feeBufferRate = Math.max(0, input.takerFeeRate) + Math.max(0, cfg.slippageRatePerSide) * 2;
  const reservedFeeUsdt = Math.max(0, input.availableUsdt - reservedCashUsdt) * (feeBufferRate * 1.15);
  const spendableUsdt = Math.max(0, input.availableUsdt - reservedCashUsdt - reservedFeeUsdt);

  const reject = (
    decisionCode: CpDecisionCode,
    reason: string,
    extras?: Partial<CpSizingEvaluation>
  ): CpSizingEvaluation => ({
    approved: false,
    decisionCode,
    reason,
    symbol,
    accountEquityUsdt: Number(input.accountEquityUsdt.toFixed(4)),
    startingDailyEquityUsdt: daily.startingEquityUsdt,
    availableUsdt: Number(input.availableUsdt.toFixed(4)),
    reservedFeeUsdt: Number(reservedFeeUsdt.toFixed(4)),
    reservedCashUsdt: Number(reservedCashUsdt.toFixed(4)),
    spendableUsdt: Number(spendableUsdt.toFixed(4)),
    effectiveDailyLossLimitUsdt: daily.effectiveDailyLossLimitUsdt,
    todayRealizedNetPnlUsdt: daily.todayRealizedNetPnlUsdt,
    todayEntriesCount: daily.todayEntriesCount,
    targetRiskUsdt: Number(targetRiskUsdt.toFixed(4)),
    maxRiskCeilingUsdt: Number(maxRiskCeilingUsdt.toFixed(4)),
    entryPrice: roundedEntry,
    bidPrice: input.bidPrice,
    askPrice: input.askPrice,
    spreadPct: Number(spreadPct.toFixed(4)),
    roundedStopLoss: roundedSl,
    roundedTakeProfit: roundedTp,
    computedQuantity: 0,
    computedNotionalUsdt: 0,
    maxNotionalWithinRiskCeilingUsdt: 0,
    shortfallForMinNotionalUsdt: 0,
    estimatedEntryFeeUsdt: 0,
    estimatedExitFeeUsdt: 0,
    estimatedSlExitFeeUsdt: 0,
    estimatedSpreadCostUsdt: 0,
    estimatedSlippageCostUsdt: 0,
    totalEstimatedCostUsdt: 0,
    expectedGrossProfitUsdt: 0,
    expectedNetProfitUsdt: 0,
    expectedMaxLossUsdt: 0,
    actualRiskPctOfEquity: 0,
    grossRewardRiskRatio: 0,
    netRewardRiskRatio: 0,
    filters: filterValidation,
    evaluatedAtMs: now,
    ...(extras || {}),
  });

  // Hard security & environment gates
  if ((input.requestedLeverage ?? 1) > 1) {
    return reject("LEVERAGE_BLOCKED", `Leverage ${input.requestedLeverage}x blocked. REAL Binance Spot 1x cash-only.`);
  }
  if (!input.isMainnet) {
    return reject("ENVIRONMENT_BLOCKED", "Only REAL Binance MAINNET Spot is allowed.");
  }
  if (!input.withdrawalsDisabled) {
    return reject("WITHDRAWALS_ENABLED_BLOCK", "Security block: disable withdrawal permission on your Binance API key.");
  }
  if (!input.spotEnabled) {
    return reject("SPOT_NOT_ENABLED", "Binance Spot trading permission is disabled.");
  }
  if (input.state.activePosition) {
    return reject(
      "MAX_OPEN_POSITIONS_REACHED",
      `Max 1 open position rule active (${input.state.activePosition.symbol} already open).`
    );
  }
  if (daily.dailyLossLimitReached) {
    return reject("DAILY_LOSS_LIMIT_REACHED", daily.newEntriesBlockedReason || "Daily loss limit reached.");
  }
  if (daily.dailyEntryCapReached) {
    return reject("DAILY_ENTRY_CAP_REACHED", daily.newEntriesBlockedReason || "Daily entry cap (2/2) reached.");
  }
  if (input.filters.status !== "TRADING") {
    filterValidation.notes.push(`Pair status is ${input.filters.status} (must be TRADING).`);
    return reject("LOT_SIZE_VIOLATION", `${symbol} is not TRADING on Binance Spot.`);
  }
  if (input.bidPrice <= 0 || input.askPrice <= 0 || input.askPrice < input.bidPrice) {
    return reject("INVALID_PROTECTION_BOUNDS", "Invalid live Spot bid/ask quote.");
  }
  if (spreadPct > cfg.maxSpreadPct) {
    return reject(
      "SPREAD_TOO_WIDE",
      `Spread ${spreadPct.toFixed(3)}% exceeds max ${cfg.maxSpreadPct.toFixed(2)}%.`
    );
  }

  // Validate PRICE_FILTER on SL and TP
  const minPx = input.filters.minPrice > 0 ? input.filters.minPrice : 0;
  const maxPx = input.filters.maxPrice > 0 ? input.filters.maxPrice : Number.MAX_SAFE_INTEGER;
  if (roundedSl < minPx || roundedSl > maxPx || roundedTp < minPx || roundedTp > maxPx) {
    filterValidation.notes.push(`SL/TP outside PRICE_FILTER bounds [${minPx}, ${maxPx}].`);
    return reject(
      "PRICE_PRECISION_VIOLATION",
      `Proposed SL/TP outside Binance PRICE_FILTER bounds for ${symbol}.`
    );
  }
  if (roundedSl <= 0 || roundedSl >= input.askPrice || roundedTp <= input.askPrice) {
    return reject(
      "INVALID_PROTECTION_BOUNDS",
      `Invalid protection bounds: SL (${roundedSl}) must be < entry (${input.askPrice}) < TP (${roundedTp}).`
    );
  }
  filterValidation.pricePrecisionValid = true;
  filterValidation.notes.push(`PRICE_FILTER OK (tickSize=${input.filters.tickSize}, SL=${roundedSl}, TP=${roundedTp}).`);

  // Cost-aware risk per 1 unit of base asset
  const entryFeeRate = Math.max(0, input.takerFeeRate);
  const tpExitFeeRate = Math.max(0, input.makerFeeRate);
  const slExitFeeRate = Math.max(0, input.takerFeeRate);
  const stopDist = input.askPrice - roundedSl;
  const unitRiskCost =
    stopDist +
    input.askPrice * entryFeeRate +
    roundedSl * slExitFeeRate +
    spreadAbs +
    input.askPrice * (cfg.slippageRatePerSide * 2);

  if (unitRiskCost <= 0) {
    return reject("INVALID_PROTECTION_BOUNDS", "Stop-loss distance too tight to compute valid risk.");
  }

  // Compute sizing under TARGET risk (1%) and ABSOLUTE ceiling (2%), NEVER exceeding spendable balance
  const qtyByTarget = floorToStep(
    Math.min(targetRiskUsdt / unitRiskCost, spendableUsdt / input.askPrice),
    input.filters.stepSize
  );
  const qtyByCeiling = floorToStep(
    Math.min(maxRiskCeilingUsdt / unitRiskCost, spendableUsdt / input.askPrice),
    input.filters.stepSize
  );
  const maxAllowedQty = input.filters.maxQty > 0 ? Math.min(qtyByCeiling, input.filters.maxQty) : qtyByCeiling;
  const maxNotionalWithinRiskCeilingUsdt = floorToStep(maxAllowedQty * input.askPrice, 0.0001);

  // Pick target risk size first; only allow stepping up to absolute 2% ceiling if target alone misses MIN_NOTIONAL
  let chosenQty = qtyByTarget;
  if (chosenQty * input.askPrice < input.filters.minNotional || chosenQty < input.filters.minQty) {
    chosenQty = maxAllowedQty;
  }
  if (input.filters.maxQty > 0 && chosenQty > input.filters.maxQty) {
    chosenQty = floorToStep(input.filters.maxQty, input.filters.stepSize);
  }

  const chosenNotional = chosenQty * input.askPrice;
  const shortfall = Math.max(0, input.filters.minNotional - maxNotionalWithinRiskCeilingUsdt);

  // Check capital sufficiency strictly BEFORE bypassing any filter
  if (chosenNotional < input.filters.minNotional) {
    filterValidation.notes.push(
      `NOTIONAL FAIL: max safe notional $${maxNotionalWithinRiskCeilingUsdt.toFixed(2)} < Binance MIN_NOTIONAL $${input.filters.minNotional.toFixed(2)} (shortfall $${shortfall.toFixed(2)}).`
    );
    return reject(
      "INSUFFICIENT_CAPITAL",
      `INSUFFICIENT_CAPITAL: At $${input.accountEquityUsdt.toFixed(2)} equity (2% max risk = $${maxRiskCeilingUsdt.toFixed(4)}), maximum safe order on ${symbol} is $${maxNotionalWithinRiskCeilingUsdt.toFixed(2)} vs Binance MIN_NOTIONAL $${input.filters.minNotional.toFixed(2)}. Refusing to raise risk.`,
      {
        maxNotionalWithinRiskCeilingUsdt: Number(maxNotionalWithinRiskCeilingUsdt.toFixed(4)),
        shortfallForMinNotionalUsdt: Number(shortfall.toFixed(4)),
      }
    );
  }
  filterValidation.notionalValid = true;
  filterValidation.notes.push(
    `NOTIONAL OK: $${chosenNotional.toFixed(2)} >= MIN_NOTIONAL $${input.filters.minNotional.toFixed(2)}.`
  );

  if (chosenQty <= 0 || chosenQty < input.filters.minQty) {
    filterValidation.notes.push(
      `LOT_SIZE FAIL: qty ${chosenQty} < minQty ${input.filters.minQty}.`
    );
    return reject(
      "INSUFFICIENT_CAPITAL",
      `INSUFFICIENT_CAPITAL: Safe qty ${chosenQty} is below Binance minQty ${input.filters.minQty} on ${symbol}. Refusing to raise risk.`,
      {
        maxNotionalWithinRiskCeilingUsdt: Number(maxNotionalWithinRiskCeilingUsdt.toFixed(4)),
      }
    );
  }
  filterValidation.lotSizeValid = true;
  filterValidation.notes.push(
    `LOT_SIZE OK: qty ${formatByStep(chosenQty, input.filters.stepSize)} (stepSize=${input.filters.stepSize}).`
  );

  // Compute exact expected costs, gross/net reward, and max risk
  const grossProfit = Math.max(0, (roundedTp - input.askPrice) * chosenQty);
  const entryFee = chosenNotional * entryFeeRate;
  const tpExitFee = roundedTp * chosenQty * tpExitFeeRate;
  const slExitFee = roundedSl * chosenQty * slExitFeeRate;
  const spreadCost = spreadAbs * chosenQty;
  const slippageCost = chosenNotional * cfg.slippageRatePerSide * 2;
  const totalCost = entryFee + tpExitFee + spreadCost + slippageCost;
  const netProfit = grossProfit - totalCost;
  const maxLoss = stopDist * chosenQty + entryFee + slExitFee + spreadCost + slippageCost;
  const actualRiskPct = input.accountEquityUsdt > 0 ? (maxLoss / input.accountEquityUsdt) * 100 : 100;
  const grossRr = stopDist > 0 ? (roundedTp - input.askPrice) / stopDist : 0;
  const netRr = maxLoss > 0 ? netProfit / maxLoss : 0;

  // Enforce absolute 2% risk ceiling (small 1e-6 float guard)
  if (maxLoss > maxRiskCeilingUsdt + 1e-6) {
    return reject(
      "RISK_CEILING_EXCEEDED",
      `Computed stop risk $${maxLoss.toFixed(4)} exceeds absolute 2% ceiling $${maxRiskCeilingUsdt.toFixed(4)}.`,
      {
        computedQuantity: chosenQty,
        computedNotionalUsdt: Number(chosenNotional.toFixed(4)),
        maxNotionalWithinRiskCeilingUsdt: Number(maxNotionalWithinRiskCeilingUsdt.toFixed(4)),
        expectedMaxLossUsdt: Number(maxLoss.toFixed(4)),
        actualRiskPctOfEquity: Number(actualRiskPct.toFixed(3)),
      }
    );
  }

  if (netProfit <= 0) {
    return reject(
      "NON_POSITIVE_NET_REWARD",
      `Expected NET profit non-positive ($${netProfit.toFixed(4)}) after fees/spread/slippage.`,
      {
        computedQuantity: chosenQty,
        computedNotionalUsdt: Number(chosenNotional.toFixed(4)),
        maxNotionalWithinRiskCeilingUsdt: Number(maxNotionalWithinRiskCeilingUsdt.toFixed(4)),
        estimatedEntryFeeUsdt: Number(entryFee.toFixed(4)),
        estimatedExitFeeUsdt: Number(tpExitFee.toFixed(4)),
        estimatedSlExitFeeUsdt: Number(slExitFee.toFixed(4)),
        estimatedSpreadCostUsdt: Number(spreadCost.toFixed(4)),
        estimatedSlippageCostUsdt: Number(slippageCost.toFixed(4)),
        totalEstimatedCostUsdt: Number(totalCost.toFixed(4)),
        expectedGrossProfitUsdt: Number(grossProfit.toFixed(4)),
        expectedNetProfitUsdt: Number(netProfit.toFixed(4)),
        expectedMaxLossUsdt: Number(maxLoss.toFixed(4)),
        actualRiskPctOfEquity: Number(actualRiskPct.toFixed(3)),
        grossRewardRiskRatio: Number(grossRr.toFixed(2)),
        netRewardRiskRatio: Number(netRr.toFixed(2)),
      }
    );
  }

  const minRr = Math.max(1.5, cfg.minNetRewardRisk);
  if (netRr < minRr) {
    return reject(
      "INSUFFICIENT_REWARD_RISK",
      `Net R:R ${netRr.toFixed(2)}:1 below required ${minRr.toFixed(2)}:1 after all costs.`,
      {
        computedQuantity: chosenQty,
        computedNotionalUsdt: Number(chosenNotional.toFixed(4)),
        maxNotionalWithinRiskCeilingUsdt: Number(maxNotionalWithinRiskCeilingUsdt.toFixed(4)),
        estimatedEntryFeeUsdt: Number(entryFee.toFixed(4)),
        estimatedExitFeeUsdt: Number(tpExitFee.toFixed(4)),
        estimatedSlExitFeeUsdt: Number(slExitFee.toFixed(4)),
        estimatedSpreadCostUsdt: Number(spreadCost.toFixed(4)),
        estimatedSlippageCostUsdt: Number(slippageCost.toFixed(4)),
        totalEstimatedCostUsdt: Number(totalCost.toFixed(4)),
        expectedGrossProfitUsdt: Number(grossProfit.toFixed(4)),
        expectedNetProfitUsdt: Number(netProfit.toFixed(4)),
        expectedMaxLossUsdt: Number(maxLoss.toFixed(4)),
        actualRiskPctOfEquity: Number(actualRiskPct.toFixed(3)),
        grossRewardRiskRatio: Number(grossRr.toFixed(2)),
        netRewardRiskRatio: Number(netRr.toFixed(2)),
      }
    );
  }

  return {
    approved: true,
    decisionCode: "APPROVED",
    reason: `APPROVED: ${formatByStep(chosenQty, input.filters.stepSize)} ${input.filters.baseAsset} ($${chosenNotional.toFixed(2)}), risk $${maxLoss.toFixed(4)} (${actualRiskPct.toFixed(2)}% equity), net profit +$${netProfit.toFixed(4)}, net R:R ${netRr.toFixed(2)}:1.`,
    symbol,
    accountEquityUsdt: Number(input.accountEquityUsdt.toFixed(4)),
    startingDailyEquityUsdt: daily.startingEquityUsdt,
    availableUsdt: Number(input.availableUsdt.toFixed(4)),
    reservedFeeUsdt: Number(reservedFeeUsdt.toFixed(4)),
    reservedCashUsdt: Number(reservedCashUsdt.toFixed(4)),
    spendableUsdt: Number(spendableUsdt.toFixed(4)),
    effectiveDailyLossLimitUsdt: daily.effectiveDailyLossLimitUsdt,
    todayRealizedNetPnlUsdt: daily.todayRealizedNetPnlUsdt,
    todayEntriesCount: daily.todayEntriesCount,
    targetRiskUsdt: Number(targetRiskUsdt.toFixed(4)),
    maxRiskCeilingUsdt: Number(maxRiskCeilingUsdt.toFixed(4)),
    entryPrice: roundedEntry,
    bidPrice: input.bidPrice,
    askPrice: input.askPrice,
    spreadPct: Number(spreadPct.toFixed(4)),
    roundedStopLoss: roundedSl,
    roundedTakeProfit: roundedTp,
    computedQuantity: chosenQty,
    computedNotionalUsdt: Number(chosenNotional.toFixed(4)),
    maxNotionalWithinRiskCeilingUsdt: Number(maxNotionalWithinRiskCeilingUsdt.toFixed(4)),
    shortfallForMinNotionalUsdt: 0,
    estimatedEntryFeeUsdt: Number(entryFee.toFixed(4)),
    estimatedExitFeeUsdt: Number(tpExitFee.toFixed(4)),
    estimatedSlExitFeeUsdt: Number(slExitFee.toFixed(4)),
    estimatedSpreadCostUsdt: Number(spreadCost.toFixed(4)),
    estimatedSlippageCostUsdt: Number(slippageCost.toFixed(4)),
    totalEstimatedCostUsdt: Number(totalCost.toFixed(4)),
    expectedGrossProfitUsdt: Number(grossProfit.toFixed(4)),
    expectedNetProfitUsdt: Number(netProfit.toFixed(4)),
    expectedMaxLossUsdt: Number(maxLoss.toFixed(4)),
    actualRiskPctOfEquity: Number(actualRiskPct.toFixed(3)),
    grossRewardRiskRatio: Number(grossRr.toFixed(2)),
    netRewardRiskRatio: Number(netRr.toFixed(2)),
    filters: filterValidation,
    evaluatedAtMs: now,
  };
}

/**
 * Fetches live Binance Spot account, filters, and book quote, snapshots daily starting equity,
 * and evaluates a proposed trade without executing any order.
 */
export async function evaluateProposalLive(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  req: { symbol: string; stopLoss: number; takeProfit: number; requestedLeverage?: number },
  nowMs: number = Date.now()
): Promise<{ evaluation: CpSizingEvaluation; state: StoredCapitalProtectionState }> {
  let state = await vault.getCapitalProtectionState(uid);
  const symbol = req.symbol.toUpperCase().replace(/[^A-Z0-9]/g, "");
  const creds = await vault.getCredentials(uid);

  const fallbackFilters: MicroGrowthSymbolFilters = {
    symbol,
    baseAsset: symbol.replace(/USDT$/, ""),
    quoteAsset: "USDT",
    status: "UNKNOWN",
    minQty: 0,
    maxQty: 0,
    stepSize: 0.0001,
    minPrice: 0,
    maxPrice: 0,
    tickSize: 0.0001,
    minNotional: 5,
  };

  if (!creds) {
    const evalRes = evaluateCapitalProtectionSizing({
      symbol,
      filters: fallbackFilters,
      bidPrice: 0,
      askPrice: 0,
      proposedStopLoss: req.stopLoss,
      proposedTakeProfit: req.takeProfit,
      accountEquityUsdt: 0,
      availableUsdt: 0,
      makerFeeRate: 0.001,
      takerFeeRate: 0.001,
      spotEnabled: false,
      withdrawalsDisabled: true,
      isMainnet: false,
      requestedLeverage: req.requestedLeverage,
      state,
      nowMs,
    });
    const patched = { ...evalRes, decisionCode: "ACCOUNT_DISCONNECTED" as CpDecisionCode, reason: "Connect a Binance MAINNET Spot API key on the secure backend." };
    state = await vault.saveCapitalProtectionState(uid, { ...state, lastEvaluation: patched });
    return { evaluation: patched, state };
  }

  const [spotAcc, restrictions, filtersList, book] = await Promise.all([
    client.getSpotAccount(creds.apiKey, creds.apiSecret, creds.environment),
    client.getSpotApiRestrictions(creds.apiKey, creds.apiSecret, creds.environment),
    client.getSpotExchangeInfo([symbol], creds.environment),
    client.getSpotBookTicker(symbol, creds.environment),
  ]);

  const filters = filtersList.find((f) => f.symbol.toUpperCase() === symbol);
  if (!filters) {
    throw new Error(`Binance Spot exchange filter not found for ${symbol}.`);
  }

  const usdtBal = spotAcc.balances.find((b) => b.asset.toUpperCase() === "USDT");
  const availableUsdt = usdtBal?.free ?? 0;
  const lockedUsdt = usdtBal?.locked ?? 0;
  let heldValue = 0;
  if (state.activePosition) {
    const posBal = spotAcc.balances.find((b) => b.asset.toUpperCase() === state.activePosition!.baseAsset.toUpperCase());
    const qty = posBal ? posBal.free + posBal.locked : state.activePosition.sellableQty;
    heldValue = qty * state.activePosition.lastPrice;
  }
  const equityUsdt = availableUsdt + lockedUsdt + heldValue;
  const today = utcDayKey(nowMs);
  if (state.dailyEquityUtcDay !== today || state.dailyStartingEquityUsdt <= 0) {
    state = { ...state, dailyEquityUtcDay: today, dailyStartingEquityUsdt: equityUsdt };
  }

  const evaluation = evaluateCapitalProtectionSizing({
    symbol,
    filters,
    bidPrice: book.bidPrice,
    askPrice: book.askPrice,
    proposedStopLoss: req.stopLoss,
    proposedTakeProfit: req.takeProfit,
    accountEquityUsdt: equityUsdt,
    availableUsdt,
    makerFeeRate: spotAcc.makerCommission > 0 ? spotAcc.makerCommission / 10000 : 0.001,
    takerFeeRate: spotAcc.takerCommission > 0 ? spotAcc.takerCommission / 10000 : 0.001,
    spotEnabled: restrictions.spotTradingEnabled !== false && spotAcc.canTrade,
    withdrawalsDisabled: restrictions.withdrawalsDisabled,
    isMainnet: creds.environment === "MAINNET",
    requestedLeverage: req.requestedLeverage,
    state,
    nowMs,
  });

  state = await vault.saveCapitalProtectionState(uid, { ...state, lastEvaluation: evaluation });
  return { evaluation, state };
}

/**
 * Verifies live SL/TP protection orders on Binance `/api/v3/openOrders`.
 * Never marks SL or TP active until confirmed by Binance AND covering the actually filled qty.
 */
async function verifyExchangeProtection(
  client: BinanceFuturesClient,
  apiKey: string,
  apiSecret: string,
  env: "MAINNET" | "TESTNET",
  symbol: string,
  expectedQty: number,
  targetSlOrderId?: string | null,
  targetTpOrderId?: string | null
): Promise<{
  slVerified: boolean;
  tpVerified: boolean;
  slOrderId: string | null;
  tpOrderId: string | null;
  protectedQty: number;
  openOrdersCount: number;
}> {
  const openOrders = await client.getSpotOpenOrders(apiKey, apiSecret, env, symbol);
  const sellOrders = openOrders.filter((o) => o.side.toUpperCase() === "SELL");

  const slMatch = sellOrders.find(
    (o) =>
      (targetSlOrderId && o.orderId === targetSlOrderId) ||
      o.type.toUpperCase().includes("STOP_LOSS")
  );
  const tpMatch = sellOrders.find(
    (o) =>
      (targetTpOrderId && o.orderId === targetTpOrderId) ||
      o.type.toUpperCase() === "LIMIT_MAKER" ||
      o.type.toUpperCase() === "LIMIT"
  );

  const slRemaining = slMatch ? Math.max(0, slMatch.origQty - slMatch.executedQty) : 0;
  const tpRemaining = tpMatch ? Math.max(0, tpMatch.origQty - tpMatch.executedQty) : 0;
  const qtyOkSl = slMatch ? slRemaining >= expectedQty * 0.98 : false;
  const qtyOkTp = tpMatch ? tpRemaining >= expectedQty * 0.98 : false;

  return {
    slVerified: Boolean(slMatch && qtyOkSl),
    tpVerified: Boolean(tpMatch && qtyOkTp),
    slOrderId: slMatch?.orderId ?? null,
    tpOrderId: tpMatch?.orderId ?? null,
    protectedQty: Math.min(slRemaining || 0, tpRemaining || slRemaining || 0),
    openOrdersCount: openOrders.length,
  };
}

/**
 * Places verified Binance Spot OCO protection for the ACTUALLY filled quantity.
 * If protection cannot be established or verified, initiates safe MARKET SELL exposure
 * reduction and records a CRITICAL alert for the user.
 */
async function attachProtectionOrReduceExposure(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  apiKey: string,
  apiSecret: string,
  state: StoredCapitalProtectionState,
  pos: CpProtectedPosition,
  nowMs: number
): Promise<StoredCapitalProtectionState> {
  const qtyRounded = floorToStep(pos.sellableQty, pos.stepSize);
  const notionalAtSl = qtyRounded * pos.stopLoss;
  let nextState = state;

  // Attempt native OCO placement only when filled qty satisfies Binance LOT_SIZE & MIN_NOTIONAL
  if (qtyRounded >= pos.minQty && notionalAtSl >= pos.minNotional) {
    try {
      const stopLimit = roundToTick(pos.stopLoss * 0.9985, pos.tickSize);
      const oco = await client.placeSpotOcoSellOrder(apiKey, apiSecret, "MAINNET", {
        symbol: pos.symbol,
        quantity: formatByStep(qtyRounded, pos.stepSize),
        takeProfitPrice: formatByStep(roundToTick(pos.takeProfit, pos.tickSize), pos.tickSize),
        stopPrice: formatByStep(roundToTick(pos.stopLoss, pos.tickSize), pos.tickSize),
        stopLimitPrice: formatByStep(stopLimit, pos.tickSize),
        listClientOrderId: `CPOCO_${pos.executionId}`.slice(0, 32),
      });

      // Confirm on Binance /api/v3/openOrders — NEVER trust placement response alone
      const verified = await verifyExchangeProtection(
        client,
        apiKey,
        apiSecret,
        "MAINNET",
        pos.symbol,
        qtyRounded,
        oco.slOrderId,
        oco.tpOrderId
      );

      if (verified.slVerified && verified.tpVerified) {
        const updatedPos: CpProtectedPosition = {
          ...pos,
          ocoOrderListId: oco.orderListId,
          slOrderId: verified.slOrderId,
          tpOrderId: verified.tpOrderId,
          slVerified: true,
          tpVerified: true,
          protectedQty: verified.protectedQty,
          protectionState: "ACTIVE_VERIFIED",
          protectionNote: `Binance confirmed OCO #${oco.orderListId} covering ${formatByStep(qtyRounded, pos.stepSize)} ${pos.baseAsset}.`,
          lastVerifiedAtMs: nowMs,
        };
        nextState = pushAlert(
          { ...nextState, activePosition: updatedPos },
          "INFO",
          "PROTECTION_VERIFIED",
          pos.symbol,
          `Verified OCO SL/TP active for ${pos.isPartialFill ? "partial fill " : ""}${formatByStep(qtyRounded, pos.stepSize)} ${pos.baseAsset}.`,
          nowMs
        );
        return vault.saveCapitalProtectionState(uid, nextState);
      }

      // If OCO returned but failed live verification, cancel before safe exposure reduction
      if (oco.orderListId > 0) {
        await client.cancelSpotOrderList(apiKey, apiSecret, "MAINNET", pos.symbol, oco.orderListId).catch(() => undefined);
      }
      nextState = pushAlert(
        nextState,
        "WARNING",
        "PROTECTION_VERIFY_FAILED",
        pos.symbol,
        `OCO #${oco.orderListId} could not be verified on Binance openOrders (SL=${verified.slVerified}, TP=${verified.tpVerified}). Initiating safe exposure reduction.`,
        nowMs
      );
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      nextState = pushAlert(
        nextState,
        "WARNING",
        "OCO_PLACEMENT_FAILED",
        pos.symbol,
        `Binance OCO placement failed (${msg}). Attempting fallback STOP_LOSS_LIMIT.`,
        nowMs
      );
      // Fallback single STOP_LOSS_LIMIT verified against Binance
      try {
        const slLimit = roundToTick(pos.stopLoss * 0.9985, pos.tickSize);
        const slRes = await client.placeSpotOrder(apiKey, apiSecret, "MAINNET", {
          symbol: pos.symbol,
          side: "SELL",
          type: "STOP_LOSS_LIMIT",
          quantity: Number(formatByStep(qtyRounded, pos.stepSize)),
          stopPrice: Number(formatByStep(roundToTick(pos.stopLoss, pos.tickSize), pos.tickSize)),
          price: Number(formatByStep(slLimit, pos.tickSize)),
          timeInForce: "GTC",
          newClientOrderId: `CPSL_${pos.executionId}`.slice(0, 32),
        });
        const verified = await verifyExchangeProtection(
          client,
          apiKey,
          apiSecret,
          "MAINNET",
          pos.symbol,
          qtyRounded,
          slRes.orderId,
          null
        );
        if (verified.slVerified) {
          const degradedPos: CpProtectedPosition = {
            ...pos,
            slOrderId: verified.slOrderId,
            tpOrderId: null,
            slVerified: true,
            tpVerified: false,
            protectedQty: qtyRounded,
            protectionState: "DEGRADED",
            protectionNote: `Verified fallback STOP_LOSS_LIMIT #${verified.slOrderId} active (TP not active).`,
            lastVerifiedAtMs: nowMs,
          };
          nextState = pushAlert(
            { ...nextState, activePosition: degradedPos },
            "WARNING",
            "PROTECTION_DEGRADED_SL_ONLY",
            pos.symbol,
            `Fallback STOP_LOSS_LIMIT verified for ${formatByStep(qtyRounded, pos.stepSize)} ${pos.baseAsset}. Monitor TP manually.`,
            nowMs
          );
          return vault.saveCapitalProtectionState(uid, nextState);
        }
      } catch {
        // Proceed to safe exposure reduction
      }
    }
  } else {
    nextState = pushAlert(
      nextState,
      "CRITICAL",
      "PARTIAL_FILL_BELOW_OCO_MIN",
      pos.symbol,
      `Filled quantity (${qtyRounded} ${pos.baseAsset}, ~$${notionalAtSl.toFixed(2)} at SL) is below Binance OCO MIN_NOTIONAL ($${pos.minNotional}).`,
      nowMs
    );
  }

  // SAFE EXPOSURE REDUCTION: protection could not be confirmed!
  if (nextState.config.autoReduceUnprotectedExposure && qtyRounded >= pos.minQty) {
    try {
      const sell = await client.placeSpotOrder(apiKey, apiSecret, "MAINNET", {
        symbol: pos.symbol,
        side: "SELL",
        type: "MARKET",
        quantity: Number(formatByStep(qtyRounded, pos.stepSize)),
        newClientOrderId: `CPRED_${pos.executionId}`.slice(0, 32),
      });
      const trades = await client.getSpotMyTrades(apiKey, apiSecret, "MAINNET", pos.symbol, 20).catch(() => []);
      const sellTrades = trades.filter((t) => t.orderId === sell.orderId);
      const exactFee = sellTrades.reduce((s, t) => s + (t.commissionAsset === "USDT" ? t.commission : 0), 0);
      const exitQty = sell.executedQty > 0 ? sell.executedQty : qtyRounded;
      const exitPx = exitQty > 0 && sell.cummulativeQuoteQty > 0 ? sell.cummulativeQuoteQty / exitQty : pos.lastPrice;
      const grossPnl = (exitPx - pos.entryPrice) * exitQty;
      const totalFees = pos.entryFeeUsdt + (exactFee > 0 ? exactFee : exitQty * exitPx * 0.001);
      const closed: CpClosedTrade = {
        executionId: pos.executionId,
        symbol: pos.symbol,
        entryPrice: pos.entryPrice,
        exitPrice: exitPx,
        quantity: exitQty,
        grossPnlUsdt: Number(grossPnl.toFixed(4)),
        tradingFeesUsdt: Number(totalFees.toFixed(4)),
        feeSource: exactFee > 0 ? "BINANCE_EXACT" : "ESTIMATED_SPOT",
        netRealizedPnlUsdt: Number((grossPnl - totalFees).toFixed(4)),
        exitReason: "AUTO_EXPOSURE_REDUCTION_UNPROTECTED",
        openedAtMs: pos.openedAtMs,
        closedAtMs: nowMs,
        buyOrderId: pos.buyOrderId,
        sellOrderId: sell.orderId,
      };
      nextState = pushAlert(
        {
          ...nextState,
          activePosition: null,
          closedTrades: [closed, ...nextState.closedTrades].slice(0, 200),
        },
        "CRITICAL",
        "AUTO_EXPOSURE_REDUCTION",
        pos.symbol,
        `Closed ${formatByStep(exitQty, pos.stepSize)} ${pos.baseAsset} via MARKET SELL because SL/TP protection could not be verified on Binance.`,
        nowMs
      );
      return vault.saveCapitalProtectionState(uid, nextState);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      nextState = pushAlert(
        {
          ...nextState,
          activePosition: {
            ...pos,
            slVerified: false,
            tpVerified: false,
            protectionState: "MISSING",
            protectionNote: `UNPROTECTED! Auto exposure reduction failed: ${msg}`,
            lastVerifiedAtMs: nowMs,
          },
        },
        "CRITICAL",
        "MANUAL_INTERVENTION_REQUIRED",
        pos.symbol,
        `URGENT: Protection failed AND safe exposure reduction failed (${msg}). Reduce ${pos.symbol} exposure manually on Binance!`,
        nowMs
      );
      return vault.saveCapitalProtectionState(uid, nextState);
    }
  }

  nextState = pushAlert(
    {
      ...nextState,
      activePosition: {
        ...pos,
        slVerified: false,
        tpVerified: false,
        protectionState: "MISSING",
        protectionNote: "Protection could not be established on Binance.",
        lastVerifiedAtMs: nowMs,
      },
    },
    "CRITICAL",
    "UNPROTECTED_POSITION_ALERT",
    pos.symbol,
    `CRITICAL: ${pos.symbol} has NO verified Binance SL/TP protection.`,
    nowMs
  );
  return vault.saveCapitalProtectionState(uid, nextState);
}

/**
 * Executes a risk-approved REAL Binance Spot entry with fresh exchange filters,
 * partial-fill verification, base-asset fee deduction, and verified OCO protection.
 */
export async function executeProtectedSpotOrder(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  req: { symbol: string; stopLoss: number; takeProfit: number; requestedLeverage?: number },
  nowMs: number = Date.now()
): Promise<{ evaluation: CpSizingEvaluation; state: StoredCapitalProtectionState }> {
  const { evaluation, state: preState } = await evaluateProposalLive(uid, vault, client, req, nowMs);
  if (!evaluation.approved || !evaluation.filters) {
    return { evaluation, state: preState };
  }
  const creds = await vault.getCredentials(uid);
  if (!creds || creds.environment !== "MAINNET") {
    throw new Error("REAL Binance MAINNET Spot credentials required.");
  }

  const execId = makeId("cp");
  const qtyStr = formatByStep(evaluation.computedQuantity, evaluation.filters.stepSize);
  const buy = await client.placeSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
    symbol: evaluation.symbol,
    side: "BUY",
    type: "MARKET",
    quantity: Number(qtyStr),
    newClientOrderId: `CPBUY_${execId}`.slice(0, 32),
  });

  // Verify fill from Binance order record + myTrades
  const verifiedBuy = await client
    .getSpotOrderById(creds.apiKey, creds.apiSecret, "MAINNET", evaluation.symbol, { orderId: buy.orderId })
    .catch(() => buy);
  const trades = await client.getSpotMyTrades(creds.apiKey, creds.apiSecret, "MAINNET", evaluation.symbol, 20).catch(() => []);
  const buyTrades = trades.filter((t) => t.orderId === buy.orderId);
  const filledQty = verifiedBuy.executedQty > 0 ? verifiedBuy.executedQty : buy.executedQty;
  const quoteSpent = verifiedBuy.cummulativeQuoteQty > 0 ? verifiedBuy.cummulativeQuoteQty : buy.cummulativeQuoteQty;
  const avgEntry = filledQty > 0 && quoteSpent > 0 ? quoteSpent / filledQty : evaluation.entryPrice;

  let baseFee = 0;
  let usdtFee = 0;
  let feeAsset = "USDT";
  for (const t of buyTrades) {
    if (t.commissionAsset.toUpperCase() === evaluation.filters.baseAsset.toUpperCase()) {
      baseFee += t.commission;
      feeAsset = t.commissionAsset;
    } else if (t.commissionAsset.toUpperCase() === "USDT") {
      usdtFee += t.commission;
    }
  }
  const sellableQty = floorToStep(Math.max(0, filledQty - baseFee), evaluation.filters.stepSize);
  const entryFeeUsdt = usdtFee > 0 ? usdtFee : baseFee * avgEntry;
  const isPartialFill = filledQty < evaluation.computedQuantity * 0.995;

  if (filledQty <= 0 || sellableQty <= 0) {
    const failedState = pushAlert(
      preState,
      "WARNING",
      "BUY_ZERO_FILL",
      evaluation.symbol,
      `Buy order #${buy.orderId} returned zero filled quantity (status=${verifiedBuy.status}).`,
      nowMs
    );
    const saved = await vault.saveCapitalProtectionState(uid, failedState);
    return { evaluation, state: saved };
  }

  const pos: CpProtectedPosition = {
    executionId: execId,
    symbol: evaluation.symbol,
    baseAsset: evaluation.filters.baseAsset,
    buyOrderId: buy.orderId,
    requestedBuyQty: evaluation.computedQuantity,
    filledBuyQty: filledQty,
    sellableQty,
    isPartialFill,
    entryPrice: avgEntry,
    lastPrice: avgEntry,
    investedUsdt: quoteSpent,
    entryFeeUsdt,
    entryFeeAsset: feeAsset,
    stopLoss: evaluation.roundedStopLoss,
    takeProfit: evaluation.roundedTakeProfit,
    ocoOrderListId: -1,
    slOrderId: null,
    tpOrderId: null,
    slVerified: false,
    tpVerified: false,
    protectedQty: 0,
    protectionState: "MISSING",
    protectionNote: "Awaiting Binance SL/TP confirmation...",
    openedAtMs: nowMs,
    lastVerifiedAtMs: nowMs,
    tickSize: evaluation.filters.tickSize,
    stepSize: evaluation.filters.stepSize,
    minNotional: evaluation.filters.minNotional,
    minQty: evaluation.filters.minQty,
  };

  let stateWithPos: StoredCapitalProtectionState = {
    ...preState,
    activePosition: pos,
    entryTimestampsMs: [...preState.entryTimestampsMs, nowMs].slice(-100),
  };
  if (isPartialFill) {
    stateWithPos = pushAlert(
      stateWithPos,
      "WARNING",
      "PARTIAL_FILL_DETECTED",
      pos.symbol,
      `Partial fill: requested ${qtyStr}, actually filled ${filledQty} (net sellable ${sellableQty}). Protecting actual filled quantity only.`,
      nowMs
    );
  }
  await vault.saveCapitalProtectionState(uid, stateWithPos);

  const finalState = await attachProtectionOrReduceExposure(
    uid,
    vault,
    client,
    creds.apiKey,
    creds.apiSecret,
    stateWithPos,
    pos,
    nowMs
  );
  return { evaluation, state: finalState };
}

/**
 * Reconciles backend state against ACTUAL Binance Spot balances and open orders.
 * Detects missing/canceled SL/TP, partial-fill qty drift, external closes, and orphan balances.
 */
export async function reconcileCapitalProtectionWithBinance(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  nowMs: number = Date.now()
): Promise<{ report: CpReconciliationReport; state: StoredCapitalProtectionState }> {
  let state = await vault.getCapitalProtectionState(uid);
  const creds = await vault.getCredentials(uid);
  if (!creds || creds.environment !== "MAINNET") {
    const report: CpReconciliationReport = {
      status: "ERROR",
      symbol: state.activePosition?.symbol ?? null,
      backendQty: state.activePosition?.sellableQty ?? 0,
      exchangeFreeQty: 0,
      exchangeLockedQty: 0,
      exchangeTotalQty: 0,
      verifiedProtectedQty: 0,
      slOrderActive: false,
      tpOrderActive: false,
      openOrdersCount: 0,
      orphanAssets: [],
      actionTaken: "Cannot reconcile: Binance MAINNET Spot credentials not connected.",
      checkedAtMs: nowMs,
    };
    state = await vault.saveCapitalProtectionState(uid, { ...state, lastReconciliation: report });
    return { report, state };
  }

  const [spotAcc, allOpenOrders] = await Promise.all([
    client.getSpotAccount(creds.apiKey, creds.apiSecret, "MAINNET"),
    client.getSpotOpenOrders(creds.apiKey, creds.apiSecret, "MAINNET"),
  ]);

  const activeBase = state.activePosition?.baseAsset.toUpperCase();
  const orphanAssets = spotAcc.balances
    .filter(
      (b) =>
        !STABLE_ASSETS.has(b.asset.toUpperCase()) &&
        b.asset.toUpperCase() !== activeBase &&
        b.free + b.locked > 0.0001
    )
    .map((b) => ({ asset: b.asset.toUpperCase(), totalQty: b.free + b.locked }));

  if (!state.activePosition) {
    const status = orphanAssets.length > 0 ? "ORPHAN_EXCHANGE_BALANCE" : "NO_POSITION";
    const actionTaken =
      orphanAssets.length > 0
        ? `Detected unmanaged Binance Spot balances: ${orphanAssets.map((o) => `${o.totalQty} ${o.asset}`).join(", ")}.`
        : "Backend and Binance agree: no active Spot position.";
    const report: CpReconciliationReport = {
      status,
      symbol: null,
      backendQty: 0,
      exchangeFreeQty: 0,
      exchangeLockedQty: 0,
      exchangeTotalQty: 0,
      verifiedProtectedQty: 0,
      slOrderActive: false,
      tpOrderActive: false,
      openOrdersCount: allOpenOrders.length,
      orphanAssets,
      actionTaken,
      checkedAtMs: nowMs,
    };
    if (orphanAssets.length > 0) {
      state = pushAlert(state, "WARNING", "ORPHAN_EXCHANGE_BALANCE", orphanAssets[0].asset, actionTaken, nowMs);
    }
    state = await vault.saveCapitalProtectionState(uid, { ...state, lastReconciliation: report });
    return { report, state };
  }

  const pos = state.activePosition;
  const bal = spotAcc.balances.find((b) => b.asset.toUpperCase() === pos.baseAsset.toUpperCase());
  const freeQty = bal?.free ?? 0;
  const lockedQty = bal?.locked ?? 0;
  const totalQty = freeQty + lockedQty;

  // Case 1: Position closed externally (or SL/TP filled on Binance)
  if (totalQty < Math.max(pos.minQty * 0.5, pos.sellableQty * 0.05)) {
    const trades = await client.getSpotMyTrades(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, 25).catch(() => []);
    const sellTrades = trades.filter((t) => !t.isBuyer && t.time >= pos.openedAtMs - 5_000);
    const soldQty = sellTrades.reduce((s, t) => s + t.qty, 0) || pos.sellableQty;
    const soldQuote = sellTrades.reduce((s, t) => s + t.quoteQty, 0);
    const exitPx = soldQty > 0 && soldQuote > 0 ? soldQuote / soldQty : pos.lastPrice;
    const exactFees = sellTrades.reduce((s, t) => s + (t.commissionAsset === "USDT" ? t.commission : 0), 0);
    const totalFees = pos.entryFeeUsdt + (exactFees > 0 ? exactFees : soldQty * exitPx * 0.001);
    const gross = (exitPx - pos.entryPrice) * soldQty;
    const closed: CpClosedTrade = {
      executionId: pos.executionId,
      symbol: pos.symbol,
      entryPrice: pos.entryPrice,
      exitPrice: exitPx,
      quantity: soldQty,
      grossPnlUsdt: Number(gross.toFixed(4)),
      tradingFeesUsdt: Number(totalFees.toFixed(4)),
      feeSource: exactFees > 0 ? "BINANCE_EXACT" : "ESTIMATED_SPOT",
      netRealizedPnlUsdt: Number((gross - totalFees).toFixed(4)),
      exitReason: "BINANCE_RECONCILED_CLOSE",
      openedAtMs: pos.openedAtMs,
      closedAtMs: nowMs,
      buyOrderId: pos.buyOrderId,
      sellOrderId: sellTrades[sellTrades.length - 1]?.orderId || "RECONCILED",
    };
    const report: CpReconciliationReport = {
      status: "EXTERNALLY_CLOSED",
      symbol: pos.symbol,
      backendQty: pos.sellableQty,
      exchangeFreeQty: freeQty,
      exchangeLockedQty: lockedQty,
      exchangeTotalQty: totalQty,
      verifiedProtectedQty: 0,
      slOrderActive: false,
      tpOrderActive: false,
      openOrdersCount: allOpenOrders.length,
      orphanAssets,
      actionTaken: `Reconciled closure of ${pos.symbol} (net ${closed.netRealizedPnlUsdt >= 0 ? "+" : ""}$${closed.netRealizedPnlUsdt.toFixed(4)}).`,
      checkedAtMs: nowMs,
    };
    state = pushAlert(
      {
        ...state,
        activePosition: null,
        closedTrades: [closed, ...state.closedTrades].slice(0, 200),
        lastReconciliation: report,
      },
      "INFO",
      "POSITION_RECONCILED_CLOSED",
      pos.symbol,
      report.actionTaken,
      nowMs
    );
    state = await vault.saveCapitalProtectionState(uid, state);
    return { report, state };
  }

  // Case 2: Verify SL/TP open orders match actual held qty
  const verified = await verifyExchangeProtection(
    client,
    creds.apiKey,
    creds.apiSecret,
    "MAINNET",
    pos.symbol,
    totalQty,
    pos.slOrderId,
    pos.tpOrderId
  );

  const qtyDrifted = Math.abs(totalQty - pos.sellableQty) > pos.stepSize * 2;
  if (verified.slVerified && verified.tpVerified && !qtyDrifted) {
    const report: CpReconciliationReport = {
      status: "MATCHED",
      symbol: pos.symbol,
      backendQty: pos.sellableQty,
      exchangeFreeQty: freeQty,
      exchangeLockedQty: lockedQty,
      exchangeTotalQty: totalQty,
      verifiedProtectedQty: verified.protectedQty,
      slOrderActive: true,
      tpOrderActive: true,
      openOrdersCount: verified.openOrdersCount,
      orphanAssets,
      actionTaken: `Verified match: ${formatByStep(totalQty, pos.stepSize)} ${pos.baseAsset} protected by active Binance OCO.`,
      checkedAtMs: nowMs,
    };
    state = await vault.saveCapitalProtectionState(uid, {
      ...state,
      activePosition: {
        ...pos,
        slVerified: true,
        tpVerified: true,
        protectedQty: verified.protectedQty,
        protectionState: "ACTIVE_VERIFIED",
        lastVerifiedAtMs: nowMs,
      },
      lastReconciliation: report,
    });
    return { report, state };
  }

  // Case 3: Missing / canceled protection or qty drift! Alert and attempt repair or safe exposure reduction.
  const driftCode = !verified.slVerified ? "PROTECTION_MISSING" : "PARTIAL_FILL_QTY_DRIFT";
  state = pushAlert(
    state,
    "CRITICAL",
    driftCode,
    pos.symbol,
    `${driftCode}: exchange holds ${totalQty} ${pos.baseAsset}, SL verified=${verified.slVerified}, TP verified=${verified.tpVerified}. Repairing protection or reducing exposure.`,
    nowMs
  );

  // Repair using actual exchange qty
  const repairedState = await attachProtectionOrReduceExposure(
    uid,
    vault,
    client,
    creds.apiKey,
    creds.apiSecret,
    state,
    { ...pos, sellableQty: floorToStep(totalQty, pos.stepSize) },
    nowMs
  );

  const reduced = repairedState.activePosition === null;
  const report: CpReconciliationReport = {
    status: reduced ? "EXPOSURE_REDUCED" : driftCode,
    symbol: pos.symbol,
    backendQty: pos.sellableQty,
    exchangeFreeQty: freeQty,
    exchangeLockedQty: lockedQty,
    exchangeTotalQty: totalQty,
    verifiedProtectedQty: repairedState.activePosition?.protectedQty ?? 0,
    slOrderActive: repairedState.activePosition?.slVerified ?? false,
    tpOrderActive: repairedState.activePosition?.tpVerified ?? false,
    openOrdersCount: verified.openOrdersCount,
    orphanAssets,
    actionTaken: reduced
      ? `Protection could not be verified — safely reduced exposure on ${pos.symbol} via MARKET SELL.`
      : `Re-verified protection on ${pos.symbol} (SL=${repairedState.activePosition?.slVerified}, TP=${repairedState.activePosition?.tpVerified}).`,
    checkedAtMs: nowMs,
  };
  const finalSaved = await vault.saveCapitalProtectionState(uid, {
    ...repairedState,
    lastReconciliation: report,
  });
  return { report, state: finalSaved };
}

export async function updateCapitalProtectionConfig(
  uid: string,
  vault: FreePlanStorageVault,
  patch: Partial<CpConfig>
): Promise<StoredCapitalProtectionState> {
  const state = await vault.getCapitalProtectionState(uid);
  const next: CpConfig = {
    ...state.config,
    ...Object.fromEntries(Object.entries(patch).filter(([, v]) => v !== undefined)),
    maxOpenPositions: 1,
    maxEntriesPerDay: 2,
    updatedAtMs: Date.now(),
  };
  return vault.saveCapitalProtectionState(uid, { ...state, config: next });
}

export async function ackCapitalProtectionAlerts(
  uid: string,
  vault: FreePlanStorageVault,
  ids?: string[]
): Promise<StoredCapitalProtectionState> {
  const state = await vault.getCapitalProtectionState(uid);
  const idSet = ids && ids.length > 0 ? new Set(ids) : null;
  const alerts = state.alerts.map((a) =>
    !idSet || idSet.has(a.id) ? { ...a, acknowledged: true } : a
  );
  return vault.saveCapitalProtectionState(uid, { ...state, alerts });
}
