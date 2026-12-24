import { BinanceApiError, BinanceFuturesClient } from "./binanceClient";
import { FreePlanStorageVault } from "./storageVault";
import { buildTechnicalSnapshot, OHLCVCandle } from "./technicalAnalysis";
import {
  AutonomousAuditEntry,
  AutonomousClosedTrade,
  AutonomousLifecycleState,
  AutonomousPendingOrder,
  AutonomousScanSummary,
  AutonomousSpotAccountSummary,
  AutonomousSpotConfig,
  AutonomousSpotPosition,
  AutonomousSpotStats,
  AutonomousStateTransition,
  MicroGrowthSymbolFilters,
  StoredAutonomousSpotState,
} from "./types";

const ESTIMATED_SLIPPAGE_RATE = 0.0005; // 5 bps per side
const LOCK_TTL_MS = 45_000;
const MAX_BACKOFF_MS = 5 * 60_000;
const STABLE_BASES = new Set(["USDC", "FDUSD", "TUSD", "BUSD", "DAI", "USDP", "EUR", "AEUR", "EURI", "XUSD"]);

function utcDayKey(tsMs: number): string {
  return new Date(tsMs).toISOString().slice(0, 10);
}

function makeExecId(): string {
  const rand = Math.random().toString(36).slice(2, 8);
  return `ae_${Date.now().toString(36)}_${rand}`;
}

function makeId(prefix: string): string {
  return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 7)}`;
}

function makeClientOrderId(prefix: string, execId: string): string {
  const clean = execId.replace(/[^a-zA-Z0-9_]/g, "");
  return `${prefix}_${clean}`.slice(0, 32);
}

function isRateLimitError(err: unknown): boolean {
  if (err instanceof BinanceApiError) {
    if (err.httpStatus === 429 || err.httpStatus === 418 || err.binanceCode === -1003 || err.binanceCode === -1015) {
      return true;
    }
  }
  const msg = err instanceof Error ? err.message : String(err || "");
  return msg.includes("429") || msg.includes("-1003") || msg.includes("-1015") || /rate limit|too many requests/i.test(msg);
}

function isOrderNotFoundError(err: unknown): boolean {
  if (err instanceof BinanceApiError) {
    if (err.binanceCode === -2013 || err.binanceCode === -2011) return true;
  }
  const msg = err instanceof Error ? err.message : String(err || "");
  return msg.includes("-2013") || /order does not exist/i.test(msg);
}

function isLeveragedOrStableSymbol(symbol: string, baseAsset?: string): boolean {
  const s = symbol.toUpperCase();
  if (s.endsWith("UPUSDT") || s.endsWith("DOWNUSDT") || s.endsWith("BEARUSDT") || s.endsWith("BULLUSDT")) {
    return true;
  }
  const base = (baseAsset || s.replace(/USDT$/, "")).toUpperCase();
  return STABLE_BASES.has(base);
}

function transition(
  state: StoredAutonomousSpotState,
  to: AutonomousLifecycleState,
  reason: string,
  meta?: { executionId?: string; symbol?: string }
): StoredAutonomousSpotState {
  const from = state.lifecycleState;
  const entry: AutonomousStateTransition = {
    id: makeId("ast"),
    from,
    to,
    reason,
    executionId: meta?.executionId,
    symbol: meta?.symbol,
    timestampMs: Date.now(),
  };
  return {
    ...state,
    lifecycleState: to,
    stateHistory: from === to && state.stateHistory[0]?.reason === reason
      ? state.stateHistory
      : [entry, ...state.stateHistory].slice(0, 250),
  };
}

function appendAudit(
  state: StoredAutonomousSpotState,
  action: string,
  symbol: string,
  status: string,
  detail: string,
  meta?: { executionId?: string; orderId?: string }
): StoredAutonomousSpotState {
  const entry: AutonomousAuditEntry = {
    id: makeId("aa"),
    action,
    symbol,
    status,
    executionId: meta?.executionId,
    orderId: meta?.orderId,
    detail,
    timestampMs: Date.now(),
  };
  return { ...state, auditLog: [entry, ...state.auditLog].slice(0, 250) };
}

function recordProcessedExecution(state: StoredAutonomousSpotState, execId: string): StoredAutonomousSpotState {
  if (!execId || state.processedExecutionIds.includes(execId)) return state;
  return {
    ...state,
    processedExecutionIds: [...state.processedExecutionIds, execId].slice(-200),
  };
}

export function computeAutonomousSpotStats(
  closedTrades: AutonomousClosedTrade[],
  entryTimestampsMs: number[],
  config: AutonomousSpotConfig,
  nowMs: number = Date.now()
): AutonomousSpotStats {
  const today = utcDayKey(nowMs);
  let wins = 0;
  let losses = 0;
  let breakEven = 0;
  let totalNet = 0;
  let totalFees = 0;
  let todayNet = 0;

  for (const t of closedTrades) {
    totalFees += Math.max(0, t.tradingFeesUsdt);
    totalNet += t.netRealizedPnlUsdt;
    if (t.netRealizedPnlUsdt > 0.00001) wins++;
    else if (t.netRealizedPnlUsdt < -0.00001) losses++;
    else breakEven++;
    if (utcDayKey(t.closedAtMs) === today) todayNet += t.netRealizedPnlUsdt;
  }

  const todayEntries = entryTimestampsMs.filter((ts) => utcDayKey(ts) === today).length;
  const dailyLossLimitReached = todayNet <= -Math.abs(config.dailyMaxLossUsdt);
  const dailyEntryCapReached = todayEntries >= config.maxTradesPerDay;
  let haltedReason: string | null = null;
  if (dailyLossLimitReached) {
    haltedReason = `Daily max loss limit reached ($${todayNet.toFixed(4)} <= -$${Math.abs(config.dailyMaxLossUsdt).toFixed(2)}).`;
  } else if (dailyEntryCapReached) {
    haltedReason = `Daily trade cap reached (${todayEntries}/${config.maxTradesPerDay}).`;
  }

  return {
    totalTrades: closedTrades.length,
    winningTrades: wins,
    losingTrades: losses,
    breakEvenTrades: breakEven,
    winRatePct: closedTrades.length > 0 ? (wins / closedTrades.length) * 100 : 0,
    totalNetPnlUsdt: totalNet,
    totalFeesUsdt: totalFees,
    todayNetPnlUsdt: todayNet,
    todayEntriesCount: todayEntries,
    dailyLossLimitReached,
    dailyEntryCapReached,
    haltedReason,
  };
}

export function withAutonomousStats(
  state: StoredAutonomousSpotState
): StoredAutonomousSpotState & { stats: AutonomousSpotStats } {
  return {
    ...state,
    stats: computeAutonomousSpotStats(state.closedTrades, state.entryTimestampsMs, state.config),
  };
}

export async function fetchAutonomousSpotAccount(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<AutonomousSpotAccountSummary> {
  const now = Date.now();
  const creds = await vault.getCredentials(uid);
  if (!creds) {
    return {
      connected: false,
      environment: "NONE",
      isMainnet: false,
      spotEnabled: false,
      withdrawalsDisabled: true,
      canTrade: false,
      availableUsdt: 0,
      lockedUsdt: 0,
      investedUsdt: 0,
      totalEquityUsdt: 0,
      reserveUsdt: 0,
      maxAllocationUsdt: 0,
      makerFeeRate: 0.001,
      takerFeeRate: 0.001,
      blockerReason: "Connect a Binance MAINNET Spot trading-only API key on the secure backend.",
      syncedAtMs: now,
    };
  }
  if (creds.environment !== "MAINNET") {
    return {
      connected: false,
      environment: creds.environment,
      isMainnet: false,
      spotEnabled: false,
      withdrawalsDisabled: true,
      canTrade: false,
      availableUsdt: 0,
      lockedUsdt: 0,
      investedUsdt: 0,
      totalEquityUsdt: 0,
      reserveUsdt: 0,
      maxAllocationUsdt: 0,
      makerFeeRate: 0.001,
      takerFeeRate: 0.001,
      blockerReason: "Autonomous AI Trading Engine permits REAL Binance MAINNET Spot only (Testnet blocked).",
      syncedAtMs: now,
    };
  }

  const [spotAcc, restrictions, state] = await Promise.all([
    client.getSpotAccount(creds.apiKey, creds.apiSecret, "MAINNET"),
    client.getSpotApiRestrictions(creds.apiKey, creds.apiSecret, "MAINNET"),
    vault.getAutonomousSpotState(uid),
  ]);

  const usdt = spotAcc.balances.find((b) => b.asset.toUpperCase() === "USDT");
  const availableUsdt = usdt ? usdt.free : 0;
  const lockedUsdt = usdt ? usdt.locked : 0;

  let investedUsdt = 0;
  if (state.activePosition) {
    const posBal = spotAcc.balances.find((b) => b.asset.toUpperCase() === state.activePosition!.baseAsset.toUpperCase());
    const qty = posBal ? posBal.free + posBal.locked : state.activePosition.quantity;
    try {
      const book = await client.getSpotBookTicker(state.activePosition.symbol, "MAINNET");
      investedUsdt = qty * (book.bidPrice > 0 ? book.bidPrice : state.activePosition.lastPrice);
    } catch {
      investedUsdt = qty * state.activePosition.lastPrice;
    }
  }

  const totalEquityUsdt = availableUsdt + lockedUsdt + investedUsdt;
  const maxAllocationPct = Math.min(0.9, Math.max(0.1, state.config.maxAllocationPct));
  const maxAllocationUsdt = availableUsdt * maxAllocationPct;
  const reserveUsdt = Math.max(0, availableUsdt - maxAllocationUsdt);
  const spotEnabled = restrictions.spotTradingEnabled !== false && spotAcc.canTrade;
  const withdrawalsDisabled = restrictions.withdrawalsDisabled;

  let blockerReason: string | null = null;
  if (!withdrawalsDisabled) {
    blockerReason = "Security block: disable withdrawal permissions on your Binance API key.";
  } else if (!spotEnabled) {
    blockerReason = "Binance Spot trading permission is disabled on this API key.";
  }

  return {
    connected: true,
    environment: "MAINNET",
    isMainnet: true,
    spotEnabled,
    withdrawalsDisabled,
    canTrade: spotAcc.canTrade,
    availableUsdt,
    lockedUsdt,
    investedUsdt,
    totalEquityUsdt,
    reserveUsdt,
    maxAllocationUsdt,
    makerFeeRate: spotAcc.makerCommission > 0 ? spotAcc.makerCommission / 10000 : 0.001,
    takerFeeRate: spotAcc.takerCommission > 0 ? spotAcc.takerCommission / 10000 : 0.001,
    blockerReason,
    syncedAtMs: now,
  };
}

export async function updateAutonomousSpotConfig(
  uid: string,
  vault: FreePlanStorageVault,
  patch: Partial<AutonomousSpotConfig>
): Promise<StoredAutonomousSpotState & { stats: AutonomousSpotStats }> {
  const st = await vault.getAutonomousSpotState(uid);
  const nextCfg: AutonomousSpotConfig = {
    ...st.config,
    maxAllocationPct:
      patch.maxAllocationPct !== undefined
        ? Math.min(0.9, Math.max(0.1, patch.maxAllocationPct))
        : st.config.maxAllocationPct,
    riskPerTradePct:
      patch.riskPerTradePct !== undefined
        ? Math.min(0.02, Math.max(0.002, patch.riskPerTradePct))
        : st.config.riskPerTradePct,
    dailyMaxLossUsdt:
      patch.dailyMaxLossUsdt !== undefined ? Math.max(0.01, patch.dailyMaxLossUsdt) : st.config.dailyMaxLossUsdt,
    maxTradesPerDay:
      patch.maxTradesPerDay !== undefined
        ? Math.min(10, Math.max(1, Math.round(patch.maxTradesPerDay)))
        : st.config.maxTradesPerDay,
    minNetRewardRisk:
      patch.minNetRewardRisk !== undefined ? Math.max(1.5, patch.minNetRewardRisk) : st.config.minNetRewardRisk,
    maxSpreadPct:
      patch.maxSpreadPct !== undefined
        ? Math.min(1.0, Math.max(0.02, patch.maxSpreadPct))
        : st.config.maxSpreadPct,
    minQuoteVolume24h:
      patch.minQuoteVolume24h !== undefined
        ? Math.max(50_000, patch.minQuoteVolume24h)
        : st.config.minQuoteVolume24h,
    cooldownSeconds:
      patch.cooldownSeconds !== undefined
        ? Math.min(86_400, Math.max(0, Math.round(patch.cooldownSeconds)))
        : st.config.cooldownSeconds,
    symbolAllowlist: Array.isArray(patch.symbolAllowlist)
      ? patch.symbolAllowlist.map((s) => String(s).trim().toUpperCase()).filter((s) => /^[A-Z0-9]{4,16}$/.test(s) && s.endsWith("USDT"))
      : st.config.symbolAllowlist,
    updatedAtMs: Date.now(),
  };
  let next = { ...st, config: nextCfg };
  next = appendAudit(
    next,
    "CONFIG_UPDATED",
    "SYSTEM",
    "OK",
    `alloc<=${Math.round(nextCfg.maxAllocationPct * 100)}% risk<=${(nextCfg.riskPerTradePct * 100).toFixed(2)}% maxLoss=$${nextCfg.dailyMaxLossUsdt.toFixed(2)} maxTrades=${nextCfg.maxTradesPerDay} minNetRR=${nextCfg.minNetRewardRisk.toFixed(1)}`
  );
  return withAutonomousStats(await vault.saveAutonomousSpotState(uid, next));
}

export interface EvaluatedAutonomousPlan {
  eligible: boolean;
  skipReason: string | null;
  symbol: string;
  baseAsset: string;
  score: number;
  bidPrice: number;
  askPrice: number;
  spreadPct: number;
  quantity: number;
  investedUsdt: number;
  stopLoss: number;
  takeProfit: number;
  expectedGrossProfitUsdt: number;
  expectedFeesUsdt: number;
  expectedNetProfitUsdt: number;
  expectedMaxLossUsdt: number;
  netRewardRisk: number;
  rationale: string;
  filters: MicroGrowthSymbolFilters;
}

export function evaluateAutonomousRiskPlan(input: {
  symbol: string;
  filters: MicroGrowthSymbolFilters;
  bidPrice: number;
  askPrice: number;
  quoteVolume24h: number;
  trend1hBullish: boolean;
  confirmations: string[];
  rawStopLoss: number;
  rawTakeProfit: number;
  account: AutonomousSpotAccountSummary;
  config: AutonomousSpotConfig;
  stats: AutonomousSpotStats;
  hasActivePositionOrPending: boolean;
  lastClosedAtMs: number;
  nowMs?: number;
  client: BinanceFuturesClient;
}): EvaluatedAutonomousPlan {
  const now = input.nowMs ?? Date.now();
  const spreadPct =
    input.bidPrice > 0 && input.askPrice >= input.bidPrice
      ? ((input.askPrice - input.bidPrice) / input.bidPrice) * 100
      : 0;
  const sl = input.client.roundStep(input.rawStopLoss, input.filters.tickSize);
  const tp = input.client.roundStep(input.rawTakeProfit, input.filters.tickSize);

  const empty = (reason: string, score = 0): EvaluatedAutonomousPlan => ({
    eligible: false,
    skipReason: reason,
    symbol: input.symbol,
    baseAsset: input.filters.baseAsset,
    score,
    bidPrice: input.bidPrice,
    askPrice: input.askPrice,
    spreadPct,
    quantity: 0,
    investedUsdt: 0,
    stopLoss: sl,
    takeProfit: tp,
    expectedGrossProfitUsdt: 0,
    expectedFeesUsdt: 0,
    expectedNetProfitUsdt: 0,
    expectedMaxLossUsdt: 0,
    netRewardRisk: 0,
    rationale: input.confirmations.join(" • ") || "Insufficient confluence",
    filters: input.filters,
  });

  if (!input.account.connected || input.account.blockerReason) {
    return empty(input.account.blockerReason || "Binance Spot MAINNET not connected.");
  }
  if (input.hasActivePositionOrPending) {
    return empty("Global single-position guard: active position or pending order exists.");
  }
  if (input.stats.dailyLossLimitReached || input.stats.dailyEntryCapReached) {
    return empty(input.stats.haltedReason || "Daily limit reached.");
  }
  const cooldownMs = input.config.cooldownSeconds * 1000;
  if (cooldownMs > 0 && input.lastClosedAtMs > 0 && now - input.lastClosedAtMs < cooldownMs) {
    const remainSec = Math.ceil((cooldownMs - (now - input.lastClosedAtMs)) / 1000);
    return empty(`Cooldown active (${remainSec}s remaining).`);
  }
  if (!input.trend1hBullish) {
    return empty("1H higher-timeframe trend not bullish.");
  }
  if (input.confirmations.length < 4) {
    return empty(`Needs >=4 bullish confirmations (found ${input.confirmations.length}).`, input.confirmations.length * 10);
  }
  if (input.bidPrice <= 0 || input.askPrice <= 0 || input.askPrice < input.bidPrice) {
    return empty("Invalid Spot bid/ask quote.");
  }
  if (spreadPct > input.config.maxSpreadPct) {
    return empty(`Spread ${spreadPct.toFixed(3)}% > max ${input.config.maxSpreadPct.toFixed(2)}%.`);
  }
  if (sl <= 0 || sl >= input.askPrice || tp <= input.askPrice) {
    return empty("Invalid Stop Loss / Take Profit bounds.");
  }

  const maxAllocPct = Math.min(0.9, Math.max(0.1, input.config.maxAllocationPct));
  const maxAllocationUsdt = input.account.availableUsdt * maxAllocPct;
  const maxRiskUsdt = input.account.totalEquityUsdt * Math.min(0.02, Math.max(0.002, input.config.riskPerTradePct));
  const entryFeeRate = Math.max(0, input.account.takerFeeRate);
  const exitFeeRate = Math.max(0, input.account.makerFeeRate);
  const stopDist = input.askPrice - sl;
  const stopCostPerUnit = stopDist + input.askPrice * (entryFeeRate + exitFeeRate + ESTIMATED_SLIPPAGE_RATE);
  if (stopCostPerUnit <= 0) return empty("Stop distance too tight.");

  const qtyByRisk = maxRiskUsdt / stopCostPerUnit;
  const qtyByAlloc = maxAllocationUsdt / (input.askPrice * (1 + entryFeeRate));
  let qty = input.client.roundStep(Math.min(qtyByRisk, qtyByAlloc), input.filters.stepSize);
  if (input.filters.maxQty > 0 && qty > input.filters.maxQty) {
    qty = input.client.roundStep(input.filters.maxQty, input.filters.stepSize);
  }

  const investedUsdt = qty * input.askPrice;
  if (qty <= 0 || qty < input.filters.minQty) {
    return empty(`Qty below Binance minQty (${input.filters.minQty}) within risk & allocation caps.`);
  }
  if (investedUsdt < input.filters.minNotional) {
    return empty(
      `Order notional $${investedUsdt.toFixed(2)} < Binance MIN_NOTIONAL $${input.filters.minNotional.toFixed(2)} on ${input.symbol}.`
    );
  }

  const grossProfit = Math.max(0, (tp - input.askPrice) * qty);
  const entryFee = investedUsdt * entryFeeRate;
  const exitFee = tp * qty * exitFeeRate;
  const spreadCost = Math.max(0, input.askPrice - input.bidPrice) * qty;
  const slippageCost = investedUsdt * ESTIMATED_SLIPPAGE_RATE * 2;
  const netProfit = grossProfit - entryFee - exitFee - spreadCost - slippageCost;
  const slExitFee = sl * qty * entryFeeRate;
  const maxLoss = Math.max(0, input.askPrice - sl) * qty + entryFee + slExitFee + spreadCost + slippageCost;
  const netRr = maxLoss > 0 ? netProfit / maxLoss : 0;

  if (maxLoss > maxRiskUsdt * 1.05) {
    return empty(`Stop risk $${maxLoss.toFixed(4)} > cap $${maxRiskUsdt.toFixed(4)}.`);
  }
  if (netProfit <= 0) {
    return empty(`Expected NET profit non-positive ($${netProfit.toFixed(4)}) after fees/spread/slippage.`);
  }
  const minRr = Math.max(1.5, input.config.minNetRewardRisk);
  if (netRr < minRr) {
    return empty(`NET R:R ${netRr.toFixed(2)}:1 < required ${minRr.toFixed(1)}:1.`);
  }

  const liquidityScore = Math.min(25, Math.max(0, Math.log10(Math.max(1, input.quoteVolume24h)) * 3.2));
  const spreadScore = Math.max(0, (input.config.maxSpreadPct - spreadPct) * 60);
  const confirmScore = input.confirmations.length * 8;
  const rrScore = Math.min(25, netRr * 8);
  return {
    eligible: true,
    skipReason: null,
    symbol: input.symbol,
    baseAsset: input.filters.baseAsset,
    score: liquidityScore + spreadScore + confirmScore + rrScore,
    bidPrice: input.bidPrice,
    askPrice: input.askPrice,
    spreadPct,
    quantity: qty,
    investedUsdt,
    stopLoss: sl,
    takeProfit: tp,
    expectedGrossProfitUsdt: grossProfit,
    expectedFeesUsdt: entryFee + exitFee,
    expectedNetProfitUsdt: netProfit,
    expectedMaxLossUsdt: maxLoss,
    netRewardRisk: netRr,
    rationale: input.confirmations.join(" • "),
    filters: input.filters,
  };
}

async function queryExactEntryFromBinance(
  creds: { apiKey: string; apiSecret: string },
  client: BinanceFuturesClient,
  symbol: string,
  baseAsset: string,
  orderId: string,
  fallbackPrice: number,
  fallbackFeeRate: number
): Promise<{
  entryFeeUsdt: number;
  entryFeeAsset: string;
  baseFeeDeducted: number;
  verifiedTradesCount: number;
  avgPrice: number;
  totalQty: number;
  totalQuote: number;
}> {
  const trades = await client.getSpotMyTrades(creds.apiKey, creds.apiSecret, "MAINNET", symbol, 40).catch(() => []);
  const buyTrades = trades.filter((t) => t.orderId === orderId && t.isBuyer);
  let baseFeeDeducted = 0;
  let entryFeeUsdt = 0;
  let entryFeeAsset = "USDT";
  let totalQty = 0;
  let totalQuote = 0;
  for (const t of buyTrades) {
    totalQty += t.qty;
    totalQuote += t.quoteQty;
    entryFeeAsset = t.commissionAsset || entryFeeAsset;
    if (t.commissionAsset.toUpperCase() === baseAsset.toUpperCase()) {
      baseFeeDeducted += t.commission;
      entryFeeUsdt += t.commission * (t.price || fallbackPrice);
    } else if (t.commissionAsset.toUpperCase() === "USDT") {
      entryFeeUsdt += t.commission;
    } else {
      entryFeeUsdt += t.quoteQty * fallbackFeeRate;
    }
  }
  const avgPrice = totalQty > 0 ? totalQuote / totalQty : fallbackPrice;
  return {
    entryFeeUsdt: buyTrades.length > 0 ? entryFeeUsdt : totalQuote * fallbackFeeRate,
    entryFeeAsset,
    baseFeeDeducted,
    verifiedTradesCount: buyTrades.length,
    avgPrice,
    totalQty,
    totalQuote,
  };
}

async function finalizeClosedTradeFromBinance(
  creds: { apiKey: string; apiSecret: string },
  client: BinanceFuturesClient,
  pos: AutonomousSpotPosition,
  sellOrderId: string,
  fallbackQty: number,
  fallbackNotional: number,
  exitReason: string
): Promise<AutonomousClosedTrade> {
  const now = Date.now();
  const trades = await client.getSpotMyTrades(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, 50).catch(() => []);
  const sellTrades = trades.filter((t) => !t.isBuyer && (t.orderId === sellOrderId || (sellOrderId === "OCO_FILLED" && t.time >= pos.openedAtMs)));

  let executedQty = sellTrades.reduce((a, b) => a + b.qty, 0);
  let exitNotional = sellTrades.reduce((a, b) => a + b.quoteQty, 0);
  if (executedQty <= 0) executedQty = fallbackQty;
  if (exitNotional <= 0) exitNotional = fallbackNotional;

  const exitPrice = executedQty > 0 ? exitNotional / executedQty : pos.lastPrice;
  let exitFeeUsdt = 0;
  let feeExact = sellTrades.length > 0;
  for (const t of sellTrades) {
    if (t.commissionAsset.toUpperCase() === "USDT") exitFeeUsdt += t.commission;
    else if (t.commissionAsset.toUpperCase() === pos.baseAsset.toUpperCase()) exitFeeUsdt += t.commission * (t.price || exitPrice);
    else {
      feeExact = false;
      exitFeeUsdt += t.quoteQty * 0.001;
    }
  }
  if (sellTrades.length === 0) exitFeeUsdt = exitNotional * 0.001;

  const totalFees = pos.entryFeeUsdt + exitFeeUsdt;
  const grossPnl = exitNotional - pos.investedUsdt;
  const entryFeeInBase = pos.entryFeeAsset.toUpperCase() === pos.baseAsset.toUpperCase();
  const netPnl = grossPnl - exitFeeUsdt - (entryFeeInBase ? 0 : pos.entryFeeUsdt);
  const pnlPct = pos.investedUsdt > 0 ? (netPnl / pos.investedUsdt) * 100 : 0;
  const result: AutonomousClosedTrade["result"] =
    netPnl > 0.00001 ? "WIN" : netPnl < -0.00001 ? "LOSS" : "BREAK_EVEN";

  return {
    executionId: pos.executionId,
    symbol: pos.symbol,
    result,
    entryPrice: pos.entryPrice,
    exitPrice,
    quantity: executedQty,
    investedUsdt: pos.investedUsdt,
    exitNotionalUsdt: exitNotional,
    grossPnlUsdt: grossPnl,
    tradingFeesUsdt: totalFees,
    feeSource: feeExact ? "BINANCE_EXACT" : "ESTIMATED_SPOT",
    netRealizedPnlUsdt: netPnl,
    pnlPct,
    durationMs: Math.max(0, now - pos.openedAtMs),
    openedAtMs: pos.openedAtMs,
    closedAtMs: now,
    entryReason: pos.entryReason,
    exitReason,
    buyOrderId: pos.buyOrderId,
    sellOrderId: sellTrades[sellTrades.length - 1]?.orderId || sellOrderId,
    ocoOrderListId: pos.ocoOrderListId,
    environment: "MAINNET",
  };
}

async function placeAndVerifyProtection(
  creds: { apiKey: string; apiSecret: string },
  client: BinanceFuturesClient,
  pos: AutonomousSpotPosition
): Promise<AutonomousSpotPosition> {
  const now = Date.now();
  const qtyStr = client.formatStep(pos.quantity, pos.stepSize);
  const tpStr = client.formatStep(pos.takeProfit, pos.tickSize);
  const slStopStr = client.formatStep(pos.stopLoss, pos.tickSize);
  const slLimitStr = client.formatStep(pos.stopLoss * 0.997, pos.tickSize);

  let ocoOrderListId = pos.ocoOrderListId;
  let slOrderId = pos.slOrderId;
  let tpOrderId = pos.tpOrderId;
  let protectionError: string | undefined;

  // First check if Binance ALREADY has valid SL/TP open orders (idempotent recovery!)
  const existingOpen = await client.getSpotOpenOrders(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol).catch(() => []);
  let slVerified = existingOpen.some((o) => o.side === "SELL" && o.type.includes("STOP_LOSS"));
  let tpVerified = existingOpen.some((o) => o.side === "SELL" && (o.type.includes("LIMIT_MAKER") || o.type === "LIMIT"));
  if (slVerified && tpVerified) {
    const slOrd = existingOpen.find((o) => o.side === "SELL" && o.type.includes("STOP_LOSS"));
    const tpOrd = existingOpen.find((o) => o.side === "SELL" && (o.type.includes("LIMIT_MAKER") || o.type === "LIMIT"));
    return {
      ...pos,
      slVerified: true,
      tpVerified: true,
      slOrderId: slOrd?.orderId || slOrderId,
      tpOrderId: tpOrd?.orderId || tpOrderId,
      ocoOrderListId: slOrd?.orderListId && slOrd.orderListId > 0 ? slOrd.orderListId : ocoOrderListId,
      protectionError: undefined,
      lastVerifiedAtMs: now,
    };
  }

  try {
    const oco = await client.placeSpotOcoSellOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
      symbol: pos.symbol,
      quantity: qtyStr,
      takeProfitPrice: tpStr,
      stopPrice: slStopStr,
      stopLimitPrice: slLimitStr,
      listClientOrderId: makeClientOrderId("NMAE_O", pos.executionId),
    });
    ocoOrderListId = oco.orderListId;
    slOrderId = oco.slOrderId;
    tpOrderId = oco.tpOrderId;
  } catch (ocoErr) {
    protectionError = ocoErr instanceof Error ? ocoErr.message : "OCO protective order failed.";
    // Fallback single STOP_LOSS_LIMIT so exposure is not left completely unprotected
    if (!slVerified) {
      try {
        const slOnly = await client.placeSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
          symbol: pos.symbol,
          side: "SELL",
          type: "STOP_LOSS_LIMIT",
          quantity: Number(qtyStr),
          stopPrice: Number(slStopStr),
          price: Number(slLimitStr),
          timeInForce: "GTC",
          newClientOrderId: makeClientOrderId("NMAE_S", pos.executionId),
        });
        slOrderId = slOnly.orderId;
      } catch (slErr) {
        protectionError = `${protectionError} | SL fallback failed: ${slErr instanceof Error ? slErr.message : "error"}`;
      }
    }
  }

  // Always verify protection on Binance openOrders before reporting verified
  const afterOpen = await client.getSpotOpenOrders(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol).catch(() => []);
  slVerified = afterOpen.some((o) => o.side === "SELL" && o.type.includes("STOP_LOSS"));
  tpVerified = afterOpen.some((o) => o.side === "SELL" && (o.type.includes("LIMIT_MAKER") || o.type === "LIMIT"));

  return {
    ...pos,
    ocoOrderListId,
    slOrderId,
    tpOrderId,
    slVerified,
    tpVerified,
    protectionRetries: slVerified && tpVerified ? pos.protectionRetries : pos.protectionRetries + 1,
    protectionError: slVerified && tpVerified ? undefined : protectionError || "Protection not confirmed on Binance openOrders.",
    lastVerifiedAtMs: now,
  };
}

async function reconcilePendingBuy(
  state: StoredAutonomousSpotState,
  creds: { apiKey: string; apiSecret: string },
  client: BinanceFuturesClient,
  cancelIfOpen: boolean
): Promise<StoredAutonomousSpotState> {
  const pending = state.pendingOrder;
  if (!pending || pending.side !== "BUY") return state;

  let binanceOrder;
  try {
    binanceOrder = await client.getSpotOrderById(creds.apiKey, creds.apiSecret, "MAINNET", pending.symbol, {
      orderId: pending.binanceOrderId,
      origClientOrderId: pending.clientOrderId,
    });
  } catch (err) {
    if (isOrderNotFoundError(err)) {
      // Order never reached Binance matching engine (safe to clear if old enough or rejected before send)
      const next = appendAudit(
        { ...state, pendingOrder: null },
        "BUY_NOT_FOUND_CLEARED",
        pending.symbol,
        "CLEARED",
        `Order ${pending.clientOrderId} not found on Binance; cleared safely.`,
        { executionId: pending.executionId }
      );
      return transition(next, "IDLE", "Pending BUY order not found on Binance; cleared.", {
        executionId: pending.executionId,
        symbol: pending.symbol,
      });
    }
    throw err;
  }

  let latestStatus = binanceOrder.status;
  let executedQty = binanceOrder.executedQty;
  let quoteQty = binanceOrder.cummulativeQuoteQty;

  // Cancel resting/partial BUY if STOP or EMERGENCY_STOP requested
  if (cancelIfOpen && (latestStatus === "NEW" || latestStatus === "PARTIALLY_FILLED")) {
    await client
      .cancelSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", pending.symbol, binanceOrder.orderId)
      .catch(() => null);
    // Re-query Binance to confirm final executedQty after cancel (handles race partial fills!)
    const afterCancel = await client
      .getSpotOrderById(creds.apiKey, creds.apiSecret, "MAINNET", pending.symbol, {
        orderId: binanceOrder.orderId,
      })
      .catch(() => binanceOrder);
    latestStatus = afterCancel.status;
    executedQty = afterCancel.executedQty;
    quoteQty = afterCancel.cummulativeQuoteQty;
  }

  if (latestStatus === "NEW") {
    return {
      ...state,
      pendingOrder: {
        ...pending,
        binanceOrderId: binanceOrder.orderId,
        status: "NEW",
        executedQty,
        cummulativeQuoteQty: quoteQty,
        updatedAtMs: Date.now(),
      },
    };
  }

  if (latestStatus === "PARTIALLY_FILLED" && !cancelIfOpen) {
    // Still filling on exchange — persist progress without duplicating or assuming complete
    const next = appendAudit(
      {
        ...state,
        pendingOrder: {
          ...pending,
          binanceOrderId: binanceOrder.orderId,
          status: "PARTIALLY_FILLED",
          executedQty,
          cummulativeQuoteQty: quoteQty,
          updatedAtMs: Date.now(),
        },
      },
      "BUY_PARTIAL_FILL",
      pending.symbol,
      "PARTIALLY_FILLED",
      `Executed ${executedQty}/${pending.requestedQty} on order #${binanceOrder.orderId}`,
      { executionId: pending.executionId, orderId: binanceOrder.orderId }
    );
    return next;
  }

  // Terminal order state: FILLED, or CANCELED/EXPIRED/REJECTED with optional partial fill
  if (executedQty <= 0) {
    let next = appendAudit(
      { ...state, pendingOrder: null },
      "BUY_TERMINATED_ZERO_FILL",
      pending.symbol,
      latestStatus,
      `Order #${binanceOrder.orderId} ended ${latestStatus} with 0 filled qty.`,
      { executionId: pending.executionId, orderId: binanceOrder.orderId }
    );
    next = recordProcessedExecution(next, pending.executionId);
    return transition(next, "IDLE", `BUY ${latestStatus} with 0 fill.`, {
      executionId: pending.executionId,
      symbol: pending.symbol,
    });
  }

  // Verified fill via Binance myTrades (Requirement 9 & 10)
  const fallbackPrice = executedQty > 0 && quoteQty > 0 ? quoteQty / executedQty : pending.stopLoss * 1.02;
  const fillData = await queryExactEntryFromBinance(
    creds,
    client,
    pending.symbol,
    pending.baseAsset,
    binanceOrder.orderId,
    fallbackPrice,
    0.001
  );
  const confirmedQty = fillData.totalQty > 0 ? fillData.totalQty : executedQty;
  const confirmedQuote = fillData.totalQuote > 0 ? fillData.totalQuote : quoteQty || confirmedQty * fallbackPrice;
  const entryPrice = confirmedQty > 0 ? confirmedQuote / confirmedQty : fallbackPrice;
  const sellableQty = client.roundStep(Math.max(0, confirmedQty - fillData.baseFeeDeducted), pending.stepSize);
  const now = Date.now();

  const position: AutonomousSpotPosition = {
    executionId: pending.executionId,
    symbol: pending.symbol,
    baseAsset: pending.baseAsset,
    buyOrderId: binanceOrder.orderId,
    buyClientOrderId: pending.clientOrderId,
    entryPrice,
    lastPrice: entryPrice,
    quantity: sellableQty,
    executedBuyQty: confirmedQty,
    investedUsdt: confirmedQuote,
    entryFeeUsdt: fillData.entryFeeUsdt,
    entryFeeAsset: fillData.entryFeeAsset,
    stopLoss: pending.stopLoss,
    takeProfit: pending.takeProfit,
    tickSize: pending.tickSize,
    stepSize: pending.stepSize,
    ocoOrderListId: -1,
    slVerified: false,
    tpVerified: false,
    protectionRetries: 0,
    unrealizedPnlUsdt: 0,
    expectedNetProfitUsdt: Math.max(0, (pending.takeProfit - entryPrice) * sellableQty),
    netRewardRisk:
      entryPrice > pending.stopLoss
        ? (pending.takeProfit - entryPrice) / (entryPrice - pending.stopLoss)
        : 0,
    entryReason: pending.reason,
    openedAtMs: now,
    lastVerifiedAtMs: now,
    environment: "MAINNET",
  };

  let next: StoredAutonomousSpotState = {
    ...state,
    pendingOrder: null,
    activePosition: position,
    entryTimestampsMs: [...state.entryTimestampsMs, now].slice(-100),
  };
  next = recordProcessedExecution(next, pending.executionId);
  next = transition(
    next,
    "POSITION_OPEN",
    `Verified Spot BUY fill (${latestStatus}): qty=${sellableQty} @ $${entryPrice.toFixed(6)} (myTrades=${fillData.verifiedTradesCount}).`,
    { executionId: pending.executionId, symbol: pending.symbol }
  );
  next = appendAudit(
    next,
    "BUY_FILL_VERIFIED",
    pending.symbol,
    latestStatus,
    `Qty=${confirmedQty} (sellable=${sellableQty}) @ $${entryPrice.toFixed(6)} | invested=$${confirmedQuote.toFixed(2)} | fee=$${fillData.entryFeeUsdt.toFixed(4)} ${fillData.entryFeeAsset}`,
    { executionId: pending.executionId, orderId: binanceOrder.orderId }
  );
  return next;
}

async function reconcilePendingSell(
  state: StoredAutonomousSpotState,
  creds: { apiKey: string; apiSecret: string },
  client: BinanceFuturesClient
): Promise<StoredAutonomousSpotState> {
  const pending = state.pendingOrder;
  const pos = state.activePosition;
  if (!pending || pending.side !== "SELL" || !pos) return state;

  let binanceOrder;
  try {
    binanceOrder = await client.getSpotOrderById(creds.apiKey, creds.apiSecret, "MAINNET", pending.symbol, {
      orderId: pending.binanceOrderId,
      origClientOrderId: pending.clientOrderId,
    });
  } catch (err) {
    if (isOrderNotFoundError(err)) {
      // Exit order never reached Binance — return to monitoring so we can re-verify/re-exit safely
      let next = appendAudit(
        { ...state, pendingOrder: null },
        "SELL_NOT_FOUND",
        pending.symbol,
        "RECOVERY",
        `Pending SELL ${pending.clientOrderId} not found on Binance; returning to monitoring.`,
        { executionId: pending.executionId }
      );
      return transition(next, "POSITION_MONITORING", "Pending SELL not found; resuming monitoring.", {
        executionId: pending.executionId,
        symbol: pending.symbol,
      });
    }
    throw err;
  }

  if (binanceOrder.status === "NEW" || binanceOrder.status === "PARTIALLY_FILLED") {
    return {
      ...state,
      pendingOrder: {
        ...pending,
        binanceOrderId: binanceOrder.orderId,
        status: binanceOrder.status,
        executedQty: binanceOrder.executedQty,
        cummulativeQuoteQty: binanceOrder.cummulativeQuoteQty,
        updatedAtMs: Date.now(),
      },
    };
  }

  if (binanceOrder.executedQty <= 0) {
    let next = appendAudit(
      { ...state, pendingOrder: null },
      "SELL_ZERO_FILL",
      pending.symbol,
      binanceOrder.status,
      `SELL order ended ${binanceOrder.status} with 0 fill; resuming monitoring.`,
      { executionId: pending.executionId, orderId: binanceOrder.orderId }
    );
    return transition(next, "POSITION_MONITORING", `SELL ended ${binanceOrder.status} with 0 fill.`, {
      executionId: pending.executionId,
      symbol: pending.symbol,
    });
  }

  const closedTrade = await finalizeClosedTradeFromBinance(
    creds,
    client,
    pos,
    binanceOrder.orderId,
    binanceOrder.executedQty,
    binanceOrder.cummulativeQuoteQty,
    pending.reason
  );
  return applyClosedTrade(state, closedTrade);
}

function applyClosedTrade(
  state: StoredAutonomousSpotState,
  trade: AutonomousClosedTrade
): StoredAutonomousSpotState {
  let next: StoredAutonomousSpotState = {
    ...state,
    pendingOrder: null,
    activePosition: null,
    closedTrades: [trade, ...state.closedTrades].slice(0, 200),
    lastClosedAtMs: trade.closedAtMs,
    consecutiveFailures: 0,
    backoffUntilMs: 0,
  };
  next = transition(
    next,
    "CLOSED",
    `${trade.exitReason} • ${trade.result} (${trade.netRealizedPnlUsdt >= 0 ? "+" : ""}$${trade.netRealizedPnlUsdt.toFixed(4)} net after $${trade.tradingFeesUsdt.toFixed(4)} fees).`,
    { executionId: trade.executionId, symbol: trade.symbol }
  );
  next = appendAudit(
    next,
    "POSITION_CLOSED",
    trade.symbol,
    trade.result,
    `${trade.exitReason} | net=${trade.netRealizedPnlUsdt >= 0 ? "+" : ""}${trade.netRealizedPnlUsdt.toFixed(4)} | fees=${trade.tradingFeesUsdt.toFixed(4)} (${trade.feeSource})`,
    { executionId: trade.executionId, orderId: trade.sellOrderId }
  );
  return next;
}

async function submitEmergencyOrManualExit(
  state: StoredAutonomousSpotState,
  creds: { apiKey: string; apiSecret: string },
  client: BinanceFuturesClient,
  reason: string
): Promise<StoredAutonomousSpotState> {
  const pos = state.activePosition;
  if (!pos) return state;

  const sellExecId = makeExecId();
  const sellCid = makeClientOrderId("NMAE_C", sellExecId);
  let next = transition(state, "EXIT_PENDING", reason, { executionId: pos.executionId, symbol: pos.symbol });

  // Cancel open OCO or standalone SL/TP orders first to free locked base asset
  if (pos.ocoOrderListId > 0) {
    await client.cancelSpotOrderList(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, pos.ocoOrderListId).catch(() => null);
  } else {
    if (pos.slOrderId) await client.cancelSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, pos.slOrderId).catch(() => null);
    if (pos.tpOrderId) await client.cancelSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, pos.tpOrderId).catch(() => null);
  }

  const [spotAcc, book] = await Promise.all([
    client.getSpotAccount(creds.apiKey, creds.apiSecret, "MAINNET"),
    client.getSpotBookTicker(pos.symbol, "MAINNET").catch(() => null),
  ]);
  const bal = spotAcc.balances.find((b) => b.asset.toUpperCase() === pos.baseAsset.toUpperCase());
  const freeQty = bal ? bal.free : 0;
  const sellQty = client.roundStep(Math.min(freeQty, pos.quantity > 0 ? pos.quantity : freeQty), pos.stepSize);

  // If balance is already empty (e.g., OCO filled right before emergency cancel!), finalize directly from myTrades
  if (sellQty <= 0) {
    const trade = await finalizeClosedTradeFromBinance(
      creds,
      client,
      pos,
      "OCO_FILLED",
      pos.quantity,
      pos.quantity * (book?.bidPrice || pos.lastPrice),
      `${reason} (already closed on Binance)`
    );
    return applyClosedTrade(next, trade);
  }

  // Persist pending EXIT order BEFORE sending to Binance for crash safety & idempotency
  const pendingSell: AutonomousPendingOrder = {
    executionId: pos.executionId,
    clientOrderId: sellCid,
    symbol: pos.symbol,
    baseAsset: pos.baseAsset,
    side: "SELL",
    type: "MARKET",
    requestedQty: sellQty,
    requestedQuoteUsdt: sellQty * (book?.bidPrice || pos.lastPrice),
    executedQty: 0,
    cummulativeQuoteQty: 0,
    stopLoss: pos.stopLoss,
    takeProfit: pos.takeProfit,
    minNotional: 0,
    tickSize: pos.tickSize,
    stepSize: pos.stepSize,
    status: "SUBMITTING",
    reason,
    attempts: 1,
    createdAtMs: Date.now(),
    updatedAtMs: Date.now(),
  };
  next = { ...next, pendingOrder: pendingSell };

  try {
    const res = await client.placeSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
      symbol: pos.symbol,
      side: "SELL",
      type: "MARKET",
      quantity: Number(client.formatStep(sellQty, pos.stepSize)),
      newClientOrderId: sellCid,
    });
    next = {
      ...next,
      pendingOrder: {
        ...pendingSell,
        binanceOrderId: res.orderId,
        status: (res.status as AutonomousPendingOrder["status"]) || "FILLED",
        executedQty: res.executedQty,
        cummulativeQuoteQty: res.cummulativeQuoteQty,
        updatedAtMs: Date.now(),
      },
    };
  } catch (err) {
    next = appendAudit(
      next,
      "EXIT_SUBMIT_UNCERTAIN",
      pos.symbol,
      "VERIFYING",
      `Submit error (${err instanceof Error ? err.message : "unknown"}); verifying via origClientOrderId ${sellCid}.`,
      { executionId: pos.executionId }
    );
  }

  // Always verify final fill via GET /api/v3/order + myTrades
  return reconcilePendingSell(next, creds, client);
}

async function acquireLock(
  uid: string,
  vault: FreePlanStorageVault
): Promise<{ ownerId: string; state: StoredAutonomousSpotState } | null> {
  const now = Date.now();
  const state = await vault.getAutonomousSpotState(uid);
  if (state.lockOwnerId && state.lockExpiresAtMs > now) {
    return null;
  }
  const ownerId = makeId("lock");
  const locked = await vault.saveAutonomousSpotState(uid, {
    ...state,
    lockOwnerId: ownerId,
    lockExpiresAtMs: now + LOCK_TTL_MS,
  });
  return { ownerId, state: locked };
}

async function releaseLock(
  uid: string,
  vault: FreePlanStorageVault,
  ownerId: string,
  state: StoredAutonomousSpotState
): Promise<StoredAutonomousSpotState & { stats: AutonomousSpotStats }> {
  const saved = await vault.saveAutonomousSpotState(uid, {
    ...state,
    lockOwnerId: state.lockOwnerId === ownerId ? null : state.lockOwnerId,
    lockExpiresAtMs: state.lockOwnerId === ownerId ? 0 : state.lockExpiresAtMs,
    lastTickAtMs: Date.now(),
  });
  return withAutonomousStats(saved);
}

export async function startAutonomousSpotEngine(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<StoredAutonomousSpotState & { stats: AutonomousSpotStats }> {
  const account = await fetchAutonomousSpotAccount(uid, vault, client);
  if (account.blockerReason) {
    throw new Error(account.blockerReason);
  }
  let state = await vault.getAutonomousSpotState(uid);
  state = {
    ...state,
    controlMode: "RUNNING",
    backoffUntilMs: 0,
    consecutiveFailures: 0,
    lastError: null,
  };
  state = appendAudit(state, "ENGINE_STARTED", "SYSTEM", "RUNNING", "Autonomous Spot engine started.");
  await vault.saveAutonomousSpotState(uid, state);
  return tickAutonomousSpotEngine(uid, vault, client);
}

export async function stopAutonomousSpotEngine(
  uid: string,
  vault: FreePlanStorageVault
): Promise<StoredAutonomousSpotState & { stats: AutonomousSpotStats }> {
  let state = await vault.getAutonomousSpotState(uid);
  state = { ...state, controlMode: "STOPPED" };
  const detail = state.activePosition
    ? `New entries paused. Existing ${state.activePosition.symbol} position remains protected and monitored.`
    : "New entries paused. Engine IDLE.";
  state = appendAudit(state, "ENGINE_STOPPED", state.activePosition?.symbol || "SYSTEM", "STOPPED", detail);
  if (!state.activePosition && !state.pendingOrder) {
    state = transition(state, "IDLE", "Engine STOPPED by user.");
  }
  return withAutonomousStats(await vault.saveAutonomousSpotState(uid, state));
}

export async function emergencyStopAutonomousSpotEngine(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<StoredAutonomousSpotState & { stats: AutonomousSpotStats }> {
  const lock = await acquireLock(uid, vault);
  if (!lock) {
    // Still force EMERGENCY_STOP flag immediately even if a tick is mid-flight
    const st = await vault.getAutonomousSpotState(uid);
    const saved = await vault.saveAutonomousSpotState(uid, {
      ...st,
      controlMode: "EMERGENCY_STOP",
    });
    return withAutonomousStats(saved);
  }
  let state: StoredAutonomousSpotState = { ...lock.state, controlMode: "EMERGENCY_STOP" };
  try {
    state = appendAudit(state, "EMERGENCY_STOP_TRIGGERED", state.activePosition?.symbol || state.pendingOrder?.symbol || "SYSTEM", "EMERGENCY_STOP", "Cancelling pending entries and safely closing open exposure.");
    const creds = await vault.getCredentials(uid);
    if (!creds || creds.environment !== "MAINNET") {
      state = { ...state, lastError: "No MAINNET credentials available to cancel/close on Binance." };
      return await releaseLock(uid, vault, lock.ownerId, state);
    }

    // 1. Cancel any pending BUY order (and protect/handle any partial fill!)
    if (state.pendingOrder && state.pendingOrder.side === "BUY") {
      state = await reconcilePendingBuy(state, creds, client, true);
    } else if (state.pendingOrder && state.pendingOrder.side === "SELL") {
      state = await reconcilePendingSell(state, creds, client);
    }

    // 2. Safely close any active Spot position (including any partial fill from step 1!)
    if (state.activePosition) {
      state = await submitEmergencyOrManualExit(state, creds, client, "Emergency Stop Safe Exit");
    } else if (state.lifecycleState !== "CLOSED") {
      state = transition(state, "IDLE", "Emergency Stop completed (no open exposure).");
    }
    return await releaseLock(uid, vault, lock.ownerId, state);
  } catch (err) {
    state = {
      ...state,
      lastError: err instanceof Error ? err.message : "Emergency stop encountered an API error; will retry on recovery.",
    };
    state = appendAudit(state, "EMERGENCY_STOP_ERROR", state.activePosition?.symbol || "SYSTEM", "ERROR", state.lastError || "error");
    return await releaseLock(uid, vault, lock.ownerId, state);
  }
}

export async function recoverAutonomousSpotEngine(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<StoredAutonomousSpotState & { stats: AutonomousSpotStats }> {
  const lock = await acquireLock(uid, vault);
  if (!lock) return withAutonomousStats(await vault.getAutonomousSpotState(uid));
  let state = lock.state;
  try {
    const creds = await vault.getCredentials(uid);
    if (!creds || creds.environment !== "MAINNET") {
      return await releaseLock(uid, vault, lock.ownerId, state);
    }
    state = await runRecoveryAndMonitoring(state, creds, client);
    state = { ...state, lastRecoveryAtMs: Date.now() };
    state = appendAudit(state, "RECOVERY_COMPLETED", state.activePosition?.symbol || "SYSTEM", state.lifecycleState, `Verified state=${state.lifecycleState}`);
    return await releaseLock(uid, vault, lock.ownerId, state);
  } catch (err) {
    state = {
      ...state,
      lastError: err instanceof Error ? err.message : "Recovery failed.",
      consecutiveFailures: state.consecutiveFailures + 1,
    };
    return await releaseLock(uid, vault, lock.ownerId, state);
  }
}

async function runRecoveryAndMonitoring(
  initialState: StoredAutonomousSpotState,
  creds: { apiKey: string; apiSecret: string },
  client: BinanceFuturesClient
): Promise<StoredAutonomousSpotState> {
  let state = initialState;

  // 1. Reconcile pending orders FIRST (crash/restart safety)
  if (state.pendingOrder) {
    const cancelIfStopped = state.controlMode !== "RUNNING";
    if (state.pendingOrder.side === "BUY") {
      state = await reconcilePendingBuy(state, creds, client, cancelIfStopped);
    } else {
      state = await reconcilePendingSell(state, creds, client);
    }
  }

  // 2. Handle active position lifecycle: POSITION_OPEN -> PROTECTION_VERIFICATION -> POSITION_MONITORING -> CLOSED
  if (state.activePosition) {
    const pos = state.activePosition;
    // Emergency stop always prioritizes closing remaining exposure cleanly
    if (state.controlMode === "EMERGENCY_STOP") {
      return submitEmergencyOrManualExit(state, creds, client, "Emergency Stop Safe Exit");
    }

    const [spotAcc, openOrders, book] = await Promise.all([
      client.getSpotAccount(creds.apiKey, creds.apiSecret, "MAINNET"),
      client.getSpotOpenOrders(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol).catch(() => []),
      client.getSpotBookTicker(pos.symbol, "MAINNET").catch(() => null),
    ]);
    const bal = spotAcc.balances.find((b) => b.asset.toUpperCase() === pos.baseAsset.toUpperCase());
    const heldQty = bal ? bal.free + bal.locked : 0;
    const markPrice = book && book.bidPrice > 0 ? book.bidPrice : pos.lastPrice;

    // Position closed externally or via OCO TP/SL
    if (heldQty <= pos.quantity * 0.05 || (heldQty * markPrice < 0.5 && openOrders.length === 0)) {
      const trades = await client.getSpotMyTrades(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, 40).catch(() => []);
      const sellTrades = trades.filter((t) => !t.isBuyer && t.time >= pos.openedAtMs);
      const totalSellQty = sellTrades.reduce((a, b) => a + b.qty, 0);
      const totalSellQuote = sellTrades.reduce((a, b) => a + b.quoteQty, 0);
      const avgExit = totalSellQty > 0 ? totalSellQuote / totalSellQty : markPrice;
      const reason =
        avgExit >= pos.takeProfit * 0.995
          ? "Take Profit (OCO) Triggered"
          : avgExit <= pos.stopLoss * 1.005
          ? "Stop Loss (OCO) Triggered"
          : "Closed on Binance Spot";
      const trade = await finalizeClosedTradeFromBinance(
        creds,
        client,
        pos,
        sellTrades[sellTrades.length - 1]?.orderId || "OCO_FILLED",
        totalSellQty > 0 ? totalSellQty : pos.quantity,
        totalSellQuote > 0 ? totalSellQuote : pos.quantity * avgExit,
        reason
      );
      return applyClosedTrade(state, trade);
    }

    const slOpen = openOrders.some((o) => o.side === "SELL" && o.type.includes("STOP_LOSS"));
    const tpOpen = openOrders.some((o) => o.side === "SELL" && (o.type.includes("LIMIT_MAKER") || o.type === "LIMIT"));

    if (!slOpen || !tpOpen || state.lifecycleState === "POSITION_OPEN" || state.lifecycleState === "PROTECTION_VERIFICATION") {
      state = transition(state, "PROTECTION_VERIFICATION", "Verifying native Binance Spot OCO SL/TP protection.", {
        executionId: pos.executionId,
        symbol: pos.symbol,
      });
      const verifiedPos = await placeAndVerifyProtection(creds, client, {
        ...pos,
        lastPrice: markPrice,
        unrealizedPnlUsdt: heldQty * markPrice - pos.investedUsdt,
      });
      state = { ...state, activePosition: verifiedPos };
      if (verifiedPos.slVerified && verifiedPos.tpVerified) {
        state = appendAudit(
          state,
          "PROTECTION_VERIFIED",
          verifiedPos.symbol,
          "PROTECTED",
          `OCO #${verifiedPos.ocoOrderListId} SL=${verifiedPos.stopLoss} TP=${verifiedPos.takeProfit} verified on openOrders.`,
          { executionId: verifiedPos.executionId, orderId: verifiedPos.slOrderId }
        );
        state = transition(state, "POSITION_MONITORING", "OCO SL/TP confirmed on Binance; monitoring position.", {
          executionId: verifiedPos.executionId,
          symbol: verifiedPos.symbol,
        });
      } else {
        state = appendAudit(
          state,
          "PROTECTION_ALERT",
          verifiedPos.symbol,
          "UNPROTECTED",
          `SL=${verifiedPos.slVerified} TP=${verifiedPos.tpVerified} | ${verifiedPos.protectionError || "missing"}`,
          { executionId: verifiedPos.executionId }
        );
      }
      return state;
    }

    // Fully protected & monitoring
    state = {
      ...state,
      activePosition: {
        ...pos,
        lastPrice: markPrice,
        slVerified: true,
        tpVerified: true,
        protectionError: undefined,
        unrealizedPnlUsdt: heldQty * markPrice - pos.investedUsdt,
        lastVerifiedAtMs: Date.now(),
      },
    };
    if (state.lifecycleState !== "POSITION_MONITORING") {
      state = transition(state, "POSITION_MONITORING", "Active Spot position monitored with verified OCO SL/TP.", {
        executionId: pos.executionId,
        symbol: pos.symbol,
      });
    }
  }

  return state;
}

export async function tickAutonomousSpotEngine(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<StoredAutonomousSpotState & { stats: AutonomousSpotStats }> {
  const lock = await acquireLock(uid, vault);
  if (!lock) return withAutonomousStats(await vault.getAutonomousSpotState(uid));

  let state = lock.state;
  const now = Date.now();
  try {
    const creds = await vault.getCredentials(uid);
    if (!creds || creds.environment !== "MAINNET") {
      return await releaseLock(uid, vault, lock.ownerId, {
        ...state,
        lastError: "Connect a Binance MAINNET Spot trading-only API key on the backend.",
      });
    }

    // Respect exponential backoff after rate limit / transient errors (unless emergency exit needed)
    if (state.controlMode !== "EMERGENCY_STOP" && state.backoffUntilMs > now) {
      return await releaseLock(uid, vault, lock.ownerId, state);
    }

    // Step 1: Always recover pending orders and monitor/protect any open position (even when STOPPED!)
    state = await runRecoveryAndMonitoring(state, creds, client);

    // If active position or pending order exists, stay in protection/monitoring lifecycle
    if (state.activePosition || state.pendingOrder) {
      return await releaseLock(uid, vault, lock.ownerId, { ...state, consecutiveFailures: 0, backoffUntilMs: 0, lastError: null });
    }

    // Step 2: Advance CLOSED -> IDLE cleanly
    if (state.lifecycleState === "CLOSED") {
      state = transition(state, "IDLE", "Previous trade finalized and archived.");
    }

    // Step 3: STOP / EMERGENCY_STOP never open new entries!
    if (state.controlMode !== "RUNNING") {
      if (state.lifecycleState !== "IDLE") {
        state = transition(state, "IDLE", `Engine mode is ${state.controlMode}; new entries disabled.`);
      }
      return await releaseLock(uid, vault, lock.ownerId, state);
    }

    // Step 4: SCANNING
    state = transition(state, "SCANNING", "Scanning live Binance Spot USDT markets.");
    const tickers = (await client.getSpot24hTickers("MAINNET"))
      .filter((t) => {
        if (isLeveragedOrStableSymbol(t.symbol)) return false;
        if (state.config.symbolAllowlist.length > 0 && !state.config.symbolAllowlist.includes(t.symbol)) return false;
        return t.quoteVolume >= state.config.minQuoteVolume24h;
      })
      .sort((a, b) => b.quoteVolume - a.quoteVolume)
      .slice(0, 14);

    if (tickers.length === 0) {
      state = {
        ...state,
        lastScan: {
          scannedAtMs: Date.now(),
          pairsScanned: 0,
          topCandidateEligible: false,
          decisionReason: "No liquid Spot USDT pairs matched scanner filters.",
        },
      };
      state = transition(state, "IDLE", "Scan found 0 eligible liquid Spot pairs.");
      return await releaseLock(uid, vault, lock.ownerId, state);
    }

    const filtersList = await client.getSpotExchangeInfo(
      tickers.map((t) => t.symbol),
      "MAINNET"
    );
    const filtersBySym = new Map<string, MicroGrowthSymbolFilters>();
    for (const f of filtersList) {
      if (!isLeveragedOrStableSymbol(f.symbol, f.baseAsset)) {
        filtersBySym.set(f.symbol, f);
      }
    }

    // Step 5: ANALYZING (1H trend + 15M entry via existing technicalAnalysis.ts)
    state = transition(state, "ANALYZING", `Analyzing ${filtersBySym.size} liquid Spot pairs (1H + 15M).`);
    const account = await fetchAutonomousSpotAccount(uid, vault, client);
    const stats = computeAutonomousSpotStats(state.closedTrades, state.entryTimestampsMs, state.config);

    const plans: EvaluatedAutonomousPlan[] = [];
    for (const t of tickers.slice(0, 10)) {
      const f = filtersBySym.get(t.symbol);
      if (!f) continue;
      try {
        const [book, k1hRaw, k15Raw] = await Promise.all([
          client.getSpotBookTicker(t.symbol, "MAINNET"),
          client.getSpotKlines(t.symbol, "1h", 60, "MAINNET"),
          client.getSpotKlines(t.symbol, "15m", 90, "MAINNET"),
        ]);
        if (k1hRaw.length < 30 || k15Raw.length < 35) continue;
        const c1h: OHLCVCandle[] = k1hRaw.map((c) => ({ ...c, closeTime: c.openTime + 3_600_000 }));
        const c15: OHLCVCandle[] = k15Raw.map((c) => ({ ...c, closeTime: c.openTime + 900_000 }));
        const snap1h = buildTechnicalSnapshot(t.symbol, c1h, t.priceChangePercent, t.quoteVolume);
        const snap15 = buildTechnicalSnapshot(t.symbol, c15, t.priceChangePercent, t.quoteVolume);

        const trend1hBullish = snap1h.ema9 > snap1h.ema21 && snap1h.lastPrice >= snap1h.ema21;
        const confirmations: string[] = [];
        if (trend1hBullish) confirmations.push("1H EMA9>EMA21");
        if (snap15.ema9 > snap15.ema21) confirmations.push("15M EMA9>EMA21");
        if (snap15.rsi14 >= 45 && snap15.rsi14 <= 68) confirmations.push(`RSI ${snap15.rsi14}`);
        if (snap15.macdLine > snap15.macdSignal) confirmations.push("MACD Bull");
        if (snap15.volumeSurgeRatio >= 1.05) confirmations.push(`Vol ${snap15.volumeSurgeRatio.toFixed(2)}x`);
        if (snap15.adx14 >= 18) confirmations.push(`ADX ${snap15.adx14.toFixed(0)}`);

        const ask = book.askPrice > 0 ? book.askPrice : snap15.lastPrice;
        const atr = snap15.atr14 > 0 ? snap15.atr14 : ask * 0.008;
        const supportBound =
          snap15.recentSupport >= ask * 0.94 && snap15.recentSupport < ask ? snap15.recentSupport * 0.998 : ask - atr * 1.5;
        const rawSl = Math.max(ask * 0.97, Math.min(ask - atr * 1.2, supportBound));
        const resBound = snap15.recentResistance > ask * 1.015 ? snap15.recentResistance * 0.998 : ask + atr * 3.0;
        const rawTp = Math.max(ask + (ask - rawSl) * 2.2, resBound);

        plans.push(
          evaluateAutonomousRiskPlan({
            symbol: t.symbol,
            filters: f,
            bidPrice: book.bidPrice,
            askPrice: ask,
            quoteVolume24h: t.quoteVolume,
            trend1hBullish,
            confirmations,
            rawStopLoss: rawSl,
            rawTakeProfit: rawTp,
            account,
            config: state.config,
            stats,
            hasActivePositionOrPending: false,
            lastClosedAtMs: state.lastClosedAtMs,
            client,
          })
        );
      } catch {
        // Isolate per-pair fetch errors
      }
    }

    plans.sort((a, b) => Number(b.eligible) - Number(a.eligible) || b.score - a.score);
    const best = plans[0] || null;
    const scanSummary: AutonomousScanSummary = {
      scannedAtMs: Date.now(),
      pairsScanned: plans.length,
      topCandidateSymbol: best?.symbol,
      topCandidateScore: best?.score,
      topCandidateNetRr: best?.netRewardRisk,
      topCandidateEligible: Boolean(best?.eligible),
      decisionReason: best ? best.skipReason || `Eligible: ${best.rationale}` : "No analyzable pairs returned.",
    };
    state = { ...state, lastScan: scanSummary };

    // Step 6: RISK_CHECK
    state = transition(state, "RISK_CHECK", scanSummary.decisionReason, { symbol: best?.symbol });
    if (!best || !best.eligible) {
      state = appendAudit(state, "ENTRY_SKIPPED", best?.symbol || "NONE", "SKIPPED", scanSummary.decisionReason);
      state = transition(state, "IDLE", scanSummary.decisionReason, { symbol: best?.symbol });
      return await releaseLock(uid, vault, lock.ownerId, { ...state, consecutiveFailures: 0, backoffUntilMs: 0, lastError: null });
    }

    // Step 7: BUY_PENDING — generate unique executionId & persist BEFORE calling Binance!
    const execId = makeExecId();
    if (state.processedExecutionIds.includes(execId)) {
      state = transition(state, "IDLE", "Duplicate execution ID prevented.");
      return await releaseLock(uid, vault, lock.ownerId, state);
    }
    const clientOrderId = makeClientOrderId("NMAE", execId);
    const pendingBuy: AutonomousPendingOrder = {
      executionId: execId,
      clientOrderId,
      symbol: best.symbol,
      baseAsset: best.baseAsset,
      side: "BUY",
      type: "MARKET",
      requestedQty: best.quantity,
      requestedQuoteUsdt: best.investedUsdt,
      executedQty: 0,
      cummulativeQuoteQty: 0,
      stopLoss: best.stopLoss,
      takeProfit: best.takeProfit,
      minNotional: best.filters.minNotional,
      tickSize: best.filters.tickSize,
      stepSize: best.filters.stepSize,
      status: "SUBMITTING",
      reason: best.rationale,
      attempts: 1,
      createdAtMs: Date.now(),
      updatedAtMs: Date.now(),
    };
    state = transition(state, "BUY_PENDING", `Submitting idempotent Spot BUY ${clientOrderId} on ${best.symbol}.`, {
      executionId: execId,
      symbol: best.symbol,
    });
    state = { ...state, pendingOrder: pendingBuy };
    // Persist BEFORE network order call so crash/restart ALWAYS recovers via origClientOrderId!
    state = await vault.saveAutonomousSpotState(uid, state);

    try {
      const submitted = await client.placeSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
        symbol: best.symbol,
        side: "BUY",
        type: "MARKET",
        quantity: Number(client.formatStep(best.quantity, best.filters.stepSize)),
        newClientOrderId: clientOrderId,
      });
      state = {
        ...state,
        pendingOrder: {
          ...pendingBuy,
          binanceOrderId: submitted.orderId,
          status: (submitted.status as AutonomousPendingOrder["status"]) || "NEW",
          executedQty: submitted.executedQty,
          cummulativeQuoteQty: submitted.cummulativeQuoteQty,
          updatedAtMs: Date.now(),
        },
      };
      state = appendAudit(
        state,
        "BUY_SUBMITTED",
        best.symbol,
        submitted.status,
        `Submitted ${clientOrderId} → order #${submitted.orderId}; verifying fill via Binance order/myTrades.`,
        { executionId: execId, orderId: submitted.orderId }
      );
    } catch (err) {
      state = appendAudit(
        state,
        "BUY_SUBMIT_UNCERTAIN",
        best.symbol,
        "VERIFYING",
        `POST error (${err instanceof Error ? err.message : "timeout"}); querying origClientOrderId ${clientOrderId}.`,
        { executionId: execId }
      );
    }

    // Step 8: Verify actual fill on Binance (NEVER trust submission response alone!)
    state = await reconcilePendingBuy(state, creds, client, false);

    // Step 9: If filled -> PROTECTION_VERIFICATION -> POSITION_MONITORING
    if (state.activePosition) {
      state = await runRecoveryAndMonitoring(state, creds, client);
    }

    return await releaseLock(uid, vault, lock.ownerId, {
      ...state,
      consecutiveFailures: 0,
      backoffUntilMs: 0,
      lastError: null,
    });
  } catch (err) {
    const failures = state.consecutiveFailures + 1;
    const isRl = isRateLimitError(err);
    const delayMs = Math.min(MAX_BACKOFF_MS, (isRl ? 30_000 : 10_000) * Math.pow(2, Math.min(4, failures - 1)));
    const message = err instanceof Error ? err.message : "Autonomous Spot tick failed.";
    state = {
      ...state,
      consecutiveFailures: failures,
      backoffUntilMs: Date.now() + delayMs,
      lastError: message,
    };
    state = appendAudit(
      state,
      isRl ? "RATE_LIMIT_BACKOFF" : "TICK_ERROR",
      state.activePosition?.symbol || state.pendingOrder?.symbol || "SYSTEM",
      "BACKOFF",
      `${message} (backoff ${Math.round(delayMs / 1000)}s)`
    );
    return await releaseLock(uid, vault, lock.ownerId, state);
  }
}

export async function monitorAutonomousSpotForUser(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<void> {
  const st = await vault.getAutonomousSpotState(uid);
  // Only invoke API calls when running OR when there's an open position / pending order to protect/recover
  if (st.controlMode === "STOPPED" && !st.activePosition && !st.pendingOrder) return;
  if (st.controlMode === "EMERGENCY_STOP" && !st.activePosition && !st.pendingOrder) return;
  await tickAutonomousSpotEngine(uid, vault, client);
}
