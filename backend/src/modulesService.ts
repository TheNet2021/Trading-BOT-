import { BinanceFuturesClient } from "./binanceClient";
import { autoCloseRetryDelayMs, MAX_AUTO_CLOSE_ATTEMPTS, resolveClientOrderId } from "./criticalSafety";
import { FreePlanStorageVault } from "./storageVault";
import {
  BinanceEnvironment,
  ModuleOrderStatus,
  ModuleRealizedStats,
  ModuleRiskConfig,
  StoredModuleAuditEntry,
  StoredModuleClosedTrade,
  StoredModuleNotification,
  StoredModulePosition,
  StoredModuleState,
  TradingModuleId,
} from "./types";

const DAY_MS = 86_400_000;
// Bounded automatic overdue-close retries per position (manual close bypasses).
const autoCloseRetryState = new Map<string, { attempts: number; nextRetryAtMs: number }>();

/** Smallest Quick Default Amount a user may configure (small-balance support). */
export const MIN_CONFIGURABLE_QUICK_AMOUNT_USDT = 1.0;
/** A sub-minimum amount is only raised to the exchange minimum up to this notional. */
export const SMALL_ACCOUNT_QUICK_BUMP_MAX_NOTIONAL_USDT = 10.0;

/**
 * Resolve the effective Quick order notional. Amounts below the symbol's
 * step-aligned minimum notional (e.g. $4.50 configured on a $4.55 balance)
 * are raised to exactly that minimum instead of being rejected, as long as
 * the minimum itself is genuinely small. Margin+fees and max-trade checks
 * are enforced by the caller on the returned value.
 */
export function resolveQuickEffectiveNotionalUsdt(
  amountUsdt: number,
  filters: { minNotional: number; minQty: number; stepSize: number },
  markPrice: number
): number {
  if (!Number.isFinite(amountUsdt) || amountUsdt < MIN_CONFIGURABLE_QUICK_AMOUNT_USDT) {
    throw new Error(`Trade amount must be at least $${MIN_CONFIGURABLE_QUICK_AMOUNT_USDT.toFixed(2)} USDT.`);
  }
  if (!(markPrice > 0) || !Number.isFinite(markPrice)) {
    throw new Error("Could not fetch live Binance mark price.");
  }
  const minNotional = Math.max(1.0, Number.isFinite(filters.minNotional) ? filters.minNotional : 5.0);
  const rawMinQty = Math.max(Math.max(0, filters.minQty || 0), minNotional / markPrice);
  const step = filters.stepSize > 0 ? filters.stepSize : 0;
  const stepAlignedMinQty = step > 0 ? Math.ceil((rawMinQty - 1e-12) / step) * step : rawMinQty;
  const effectiveMinNotional = Math.max(minNotional, stepAlignedMinQty * markPrice);
  if (amountUsdt < effectiveMinNotional && effectiveMinNotional > SMALL_ACCOUNT_QUICK_BUMP_MAX_NOTIONAL_USDT) {
    throw new Error(
      `Order notional $${amountUsdt.toFixed(2)} is below Binance MIN_NOTIONAL ($${effectiveMinNotional.toFixed(2)}) for this symbol, which is too large to auto-raise for a small balance.`
    );
  }
  return Math.max(amountUsdt, effectiveMinNotional);
}

export interface RealModulesAccountSummary {
  connected: boolean;
  environment: BinanceEnvironment | "NONE";
  isMainnet: boolean;
  futuresEnabled: boolean;
  spotEnabled: boolean;
  withdrawalsDisabled: boolean;
  availableUsdt: number;
  walletBalanceUsdt: number;
  equityUsdt: number;
  allocatedMarginUsdt: number;
  lockedMarginUsdt: number;
  unrealizedProfitUsdt: number;
  spotUsdtAvailable: number;
  openPositionsCount: number;
  blockerReason: string | null;
  syncedAtMs: number;
}

export function computeModuleStats(closedTrades: StoredModuleClosedTrade[], nowMs = Date.now()): ModuleRealizedStats {
  if (closedTrades.length === 0) {
    return {
      totalTrades: 0,
      winningTrades: 0,
      losingTrades: 0,
      breakEvenTrades: 0,
      winRatePct: 0,
      totalRealizedProfitUsdt: 0,
      totalRealizedLossUsdt: 0,
      totalFeesUsdt: 0,
      netProfitAfterFeesUsdt: 0,
      todayRealizedPnlUsdt: 0,
    };
  }
  let wins = 0;
  let losses = 0;
  let breakEven = 0;
  let totalProfit = 0;
  let totalLoss = 0;
  let totalFees = 0;
  let netTotal = 0;
  let todayPnl = 0;
  const startWindow = nowMs - DAY_MS;

  for (const t of closedTrades) {
    if (t.result === "WIN") wins += 1;
    else if (t.result === "LOSS") losses += 1;
    else breakEven += 1;

    if (t.netRealizedPnlUsdt > 0) totalProfit += t.netRealizedPnlUsdt;
    else if (t.netRealizedPnlUsdt < 0) totalLoss += Math.abs(t.netRealizedPnlUsdt);

    totalFees += Math.max(0, t.tradingFeesUsdt);
    netTotal += t.netRealizedPnlUsdt;
    if (t.closedAtMs >= startWindow) todayPnl += t.netRealizedPnlUsdt;
  }

  const decisive = wins + losses;
  const winRate = decisive > 0 ? (wins / decisive) * 100 : 0;
  return {
    totalTrades: closedTrades.length,
    winningTrades: wins,
    losingTrades: losses,
    breakEvenTrades: breakEven,
    winRatePct: Number(winRate.toFixed(2)),
    totalRealizedProfitUsdt: Number(totalProfit.toFixed(4)),
    totalRealizedLossUsdt: Number(totalLoss.toFixed(4)),
    totalFeesUsdt: Number(totalFees.toFixed(4)),
    netProfitAfterFeesUsdt: Number(netTotal.toFixed(4)),
    todayRealizedPnlUsdt: Number(todayPnl.toFixed(4)),
  };
}

function makeId(prefix: string): string {
  return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
}

function makeClientOrderId(module: TradingModuleId, kind: "O" | "C"): string {
  const tag = module === "QUICK" ? "NMQ" : "NMS";
  const ts = Date.now().toString(36).slice(-8);
  const rnd = Math.random().toString(36).slice(2, 8);
  return `${tag}${kind}_${ts}_${rnd}`.slice(0, 32);
}

function pushAudit(
  state: StoredModuleState,
  action: string,
  symbol: string,
  side: "LONG" | "SHORT" | "NONE",
  status: string,
  detail: string,
  orderId?: string,
  clientOrderId?: string
): StoredModuleAuditEntry[] {
  const entry: StoredModuleAuditEntry = {
    id: makeId("aud"),
    module: state.module,
    action,
    symbol,
    side,
    status,
    orderId,
    clientOrderId,
    detail: detail.slice(0, 400),
    timestampMs: Date.now(),
  };
  return [entry, ...state.auditLog].slice(0, 200);
}

function pushNotification(
  state: StoredModuleState,
  eventType: StoredModuleNotification["eventType"],
  symbol: string,
  direction: "LONG" | "SHORT",
  entryPrice: number,
  tradeAmountUsdt: number,
  orderStatus: string,
  title: string,
  body: string
): StoredModuleNotification[] {
  // One unacknowledged notification per module/event/symbol/direction/title:
  // a scanner retrying the same failing order must not stack identical
  // error notifications with fresh ids every cycle.
  const duplicate = state.notifications.some(
    (x) =>
      !x.acknowledged &&
      x.eventType === eventType &&
      x.symbol === symbol &&
      x.direction === direction &&
      x.title === title
  );
  if (duplicate) return state.notifications;
  const n: StoredModuleNotification = {
    id: makeId("mnotif"),
    module: state.module,
    eventType,
    symbol,
    direction,
    entryPrice: Number(entryPrice.toFixed(6)),
    tradeAmountUsdt: Number(tradeAmountUsdt.toFixed(2)),
    orderStatus,
    title,
    body,
    createdAtMs: Date.now(),
    acknowledged: false,
  };
  return [n, ...state.notifications].slice(0, 120);
}

function moduleLabel(module: TradingModuleId): string {
  return module === "QUICK" ? "AI Quick Trading" : "AI Signal Trading";
}

function classifyOrderStatus(rawStatus: string, executedQty: number, origQty: number): ModuleOrderStatus {
  const s = rawStatus.toUpperCase();
  if (s === "FILLED") return "OPEN";
  if (s === "PARTIALLY_FILLED" || (executedQty > 0 && origQty > 0 && executedQty < origQty)) return "PARTIALLY_FILLED";
  if (s === "REJECTED" || s === "EXPIRED" || s === "CANCELED") return "REJECTED";
  return "PENDING";
}

export function extractExactOrderFeesAndPnl(
  trades: Array<{ orderId: string; commission: number; commissionAsset: string; realizedPnl?: number; price: number; qty: number }>,
  openOrderId: string,
  closeOrderId: string,
  fallbackNotional: number
): { tradingFeesUsdt: number; exactRealizedPnl: number | null; feeSource: "BINANCE_EXACT" | "ESTIMATED_TAKER"; closeAvgPrice: number } {
  const openMatches = openOrderId ? trades.filter((t) => t.orderId === openOrderId) : [];
  const closeMatches = closeOrderId ? trades.filter((t) => t.orderId === closeOrderId) : [];
  const allMatches = [...openMatches, ...closeMatches];

  let fees = 0;
  let hasUsdtFee = false;
  for (const t of allMatches) {
    if (Number.isFinite(t.commission) && t.commission > 0) {
      if (!t.commissionAsset || t.commissionAsset.toUpperCase() === "USDT" || t.commissionAsset.toUpperCase() === "BUSD") {
        fees += t.commission;
        hasUsdtFee = true;
      }
    }
  }

  let exactPnlSum = 0;
  let hasRealizedPnl = false;
  let closeQty = 0;
  let closeQuote = 0;
  for (const t of closeMatches) {
    if (t.realizedPnl !== undefined && Number.isFinite(t.realizedPnl)) {
      exactPnlSum += t.realizedPnl;
      hasRealizedPnl = true;
    }
    if (t.qty > 0 && t.price > 0) {
      closeQty += t.qty;
      closeQuote += t.qty * t.price;
    }
  }

  const feeSource: "BINANCE_EXACT" | "ESTIMATED_TAKER" = hasUsdtFee ? "BINANCE_EXACT" : "ESTIMATED_TAKER";
  const tradingFeesUsdt = hasUsdtFee ? Number(fees.toFixed(6)) : Number((fallbackNotional * 2 * 0.0005).toFixed(6));
  const closeAvgPrice = closeQty > 0 ? closeQuote / closeQty : 0;

  return {
    tradingFeesUsdt,
    exactRealizedPnl: hasRealizedPnl ? Number(exactPnlSum.toFixed(6)) : null,
    feeSource,
    closeAvgPrice,
  };
}

export async function fetchRealModulesAccountSummary(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<RealModulesAccountSummary> {
  const now = Date.now();
  const creds = await vault.getCredentials(uid);
  if (!creds) {
    return {
      connected: false,
      environment: "NONE",
      isMainnet: false,
      futuresEnabled: false,
      spotEnabled: false,
      withdrawalsDisabled: true,
      availableUsdt: 0,
      walletBalanceUsdt: 0,
      equityUsdt: 0,
      allocatedMarginUsdt: 0,
      lockedMarginUsdt: 0,
      unrealizedProfitUsdt: 0,
      spotUsdtAvailable: 0,
      openPositionsCount: 0,
      blockerReason: "Connect your Binance Mainnet API keys (trading only, withdrawals disabled) in Binance Connection settings.",
      syncedAtMs: now,
    };
  }

  const isMainnet = creds.environment === "MAINNET";
  const verify = await client.verifyFuturesAccountAndPermissions(creds.apiKey, creds.apiSecret, creds.environment);
  const acc = verify.futuresAccount;
  const allocated = acc.positions.reduce(
    (s, p) => s + Math.max(0, p.isolatedMargin > 0 ? p.isolatedMargin : Math.abs(p.notional) / Math.max(1, p.leverage)),
    0
  );
  const locked = Math.max(0, acc.totalWalletBalance - acc.availableBalance);

  let spotUsdt = 0;
  let spotEnabled = Boolean(verify.restrictions.spotEnabled);
  try {
    const spotAcc = await client.getSpotAccount(creds.apiKey, creds.apiSecret, creds.environment);
    spotEnabled = spotAcc.canTrade;
    const usdtRow = spotAcc.balances.find((b) => b.asset.toUpperCase() === "USDT");
    if (usdtRow) spotUsdt = Math.max(0, usdtRow.free);
  } catch {
    // Non-fatal: Spot permission might not be enabled on Futures-only key
  }

  let blockerReason: string | null = null;
  if (!isMainnet) {
    blockerReason = "Connected Binance key is TESTNET. Switch to a Binance MAINNET key in Binance Connection for real-money trading.";
  } else if (!verify.restrictions.withdrawalsDisabled) {
    blockerReason = "Safety lock: disable Withdrawal permission on your Binance API key before trading.";
  } else if (!verify.restrictions.futuresEnabled) {
    blockerReason = verify.restrictions.futuresRestrictionReason || "USD-M Futures trading permission is disabled on this Binance API key. Real LONG/SHORT timed positions require Futures permission.";
  }

  return {
    connected: true,
    environment: creds.environment,
    isMainnet,
    futuresEnabled: Boolean(verify.restrictions.futuresEnabled),
    spotEnabled,
    withdrawalsDisabled: Boolean(verify.restrictions.withdrawalsDisabled),
    availableUsdt: Number(Math.max(0, acc.availableBalance).toFixed(4)),
    walletBalanceUsdt: Number(Math.max(0, acc.totalWalletBalance).toFixed(4)),
    equityUsdt: Number(Math.max(0, acc.totalMarginBalance).toFixed(4)),
    allocatedMarginUsdt: Number(allocated.toFixed(4)),
    lockedMarginUsdt: Number(locked.toFixed(4)),
    unrealizedProfitUsdt: Number(acc.totalUnrealizedProfit.toFixed(4)),
    spotUsdtAvailable: Number(spotUsdt.toFixed(4)),
    openPositionsCount: acc.positions.length,
    blockerReason,
    syncedAtMs: now,
  };
}

async function requireLiveMainnetFuturesCreds(uid: string, vault: FreePlanStorageVault, client: BinanceFuturesClient) {
  const creds = await vault.getCredentials(uid);
  if (!creds) {
    throw new Error("No Binance Mainnet credentials configured on the backend. Connect your trading-only API key first.");
  }
  if (creds.environment !== "MAINNET") {
    throw new Error(`Real-money mode requires Binance MAINNET keys, but backend currently holds ${creds.environment} keys.`);
  }
  const verify = await client.verifyFuturesAccountAndPermissions(creds.apiKey, creds.apiSecret, "MAINNET");
  if (!verify.restrictions.withdrawalsDisabled) {
    throw new Error("Safety block: API key has withdrawal permission enabled. Disable withdrawals on Binance immediately.");
  }
  if (!verify.restrictions.futuresEnabled) {
    throw new Error(
      verify.restrictions.futuresRestrictionReason ||
        "USD-M Futures trading permission is not enabled on this Binance Mainnet key. Cannot execute real LONG/SHORT positions."
    );
  }
  return { creds, account: verify.futuresAccount };
}

function finalizeClosedTradeRecord(
  pos: StoredModulePosition,
  exitPrice: number,
  closeOrderId: string,
  exitReason: string,
  feeInfo: { tradingFeesUsdt: number; exactRealizedPnl: number | null; feeSource: "BINANCE_EXACT" | "ESTIMATED_TAKER"; closeAvgPrice: number },
  nowMs: number
): StoredModuleClosedTrade {
  const resolvedExit = feeInfo.closeAvgPrice > 0 ? feeInfo.closeAvgPrice : exitPrice > 0 ? exitPrice : pos.lastMarkPrice || pos.entryPrice;
  const computedGross =
    pos.side === "LONG"
      ? (resolvedExit - pos.entryPrice) * pos.quantity
      : (pos.entryPrice - resolvedExit) * pos.quantity;
  const grossPnl = feeInfo.exactRealizedPnl !== null ? feeInfo.exactRealizedPnl : computedGross;
  const fees = Math.max(0, feeInfo.tradingFeesUsdt);
  const netPnl = grossPnl - fees;
  const invested = Math.max(0.01, pos.initialMarginUsdt || pos.notionalUsdt / Math.max(1, pos.leverage));
  const pnlPct = (netPnl / invested) * 100;
  const result: "WIN" | "LOSS" | "BREAK_EVEN" =
    netPnl > 0.0001 ? "WIN" : netPnl < -0.0001 ? "LOSS" : "BREAK_EVEN";

  return {
    id: makeId("mclose"),
    module: pos.module,
    symbol: pos.symbol,
    side: pos.side,
    result,
    leverage: pos.leverage,
    entryPrice: Number(pos.entryPrice.toFixed(6)),
    exitPrice: Number(resolvedExit.toFixed(6)),
    investedAmountUsdt: Number(invested.toFixed(4)),
    notionalUsdt: Number(pos.notionalUsdt.toFixed(4)),
    quantity: pos.quantity,
    grossPnlUsdt: Number(grossPnl.toFixed(4)),
    tradingFeesUsdt: Number(fees.toFixed(4)),
    feeSource: feeInfo.feeSource,
    netRealizedPnlUsdt: Number(netPnl.toFixed(4)),
    pnlPct: Number(pnlPct.toFixed(2)),
    durationMs: Math.max(1000, nowMs - pos.openedAtMs),
    openedAtMs: pos.openedAtMs,
    closedAtMs: nowMs,
    aiEntryReason: pos.entryReason,
    exitReason,
    openOrderId: pos.openOrderId,
    closeOrderId,
    environment: pos.environment,
  };
}

export async function openQuickLivePosition(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  input: {
    symbol: string;
    direction: "UP" | "DOWN";
    amountUsdt: number;
    durationMinutes: number;
    leverage?: number;
    entryReason?: string;
    aiConfidence?: number;
    clientOrderId?: string;
  }
): Promise<{ position: StoredModulePosition; state: StoredModuleState }> {
  const symbol = input.symbol.trim().toUpperCase();
  if (!/^[A-Z0-9]{5,20}$/.test(symbol)) throw new Error("Invalid Binance trading pair symbol.");
  const durationMinutes = [1, 2, 5, 15, 30].includes(input.durationMinutes) ? input.durationMinutes : 5;
  const side: "LONG" | "SHORT" = input.direction === "DOWN" ? "SHORT" : "LONG";
  const binanceSide: "BUY" | "SELL" = side === "LONG" ? "BUY" : "SELL";

  let state = await vault.getModuleState(uid, "QUICK");
  if (state.activePositions.length >= 1) {
    throw new Error("AI Quick Trading allows only ONE active real position at a time. Wait for expiry or close it first.");
  }

  const todayStats = computeModuleStats(state.closedTrades);
  if (state.riskConfig.maxDailyLossUsdt > 0 && todayStats.todayRealizedPnlUsdt <= -state.riskConfig.maxDailyLossUsdt) {
    throw new Error(`Daily loss limit reached ($${todayStats.todayRealizedPnlUsdt.toFixed(2)}). Real execution blocked.`);
  }

  const amountUsdt = Number(input.amountUsdt || 0);
  if (!Number.isFinite(amountUsdt) || amountUsdt < MIN_CONFIGURABLE_QUICK_AMOUNT_USDT) {
    throw new Error(`Trade amount must be at least $${MIN_CONFIGURABLE_QUICK_AMOUNT_USDT.toFixed(2)} USDT.`);
  }
  if (amountUsdt > state.riskConfig.maxTradeAmountUsdt) {
    throw new Error(`Amount $${amountUsdt.toFixed(2)} exceeds Quick Trading max trade limit ($${state.riskConfig.maxTradeAmountUsdt.toFixed(2)}).`);
  }

  const { creds, account } = await requireLiveMainnetFuturesCreds(uid, vault, client);
  const leverage = Math.min(20, Math.max(1, Math.round(input.leverage ?? state.riskConfig.leverage ?? 1)));
  const filters = await client.getFuturesSymbolFilters(symbol, "MAINNET");
  const markPrice = await client.getFuturesMarkPrice(symbol, "MAINNET");
  if (!(markPrice > 0)) throw new Error(`Could not fetch live Binance mark price for ${symbol}.`);
  // Small-balance support: raise a sub-minimum configured amount (e.g. $4.50)
  // to the symbol minimum notional (~$5) instead of rejecting it.
  const effectiveNotionalUsdt = resolveQuickEffectiveNotionalUsdt(amountUsdt, filters, markPrice);
  if (effectiveNotionalUsdt > state.riskConfig.maxTradeAmountUsdt) {
    throw new Error(
      `Effective order notional $${effectiveNotionalUsdt.toFixed(2)} (Binance minimum) exceeds Quick Trading max trade limit ($${state.riskConfig.maxTradeAmountUsdt.toFixed(2)}).`
    );
  }
  const requiredMarginAndFees = effectiveNotionalUsdt / leverage + effectiveNotionalUsdt * 0.001;
  if (requiredMarginAndFees > account.availableBalance) {
    throw new Error(
      `Insufficient real Binance USDT available margin ($${account.availableBalance.toFixed(2)} free, need $${requiredMarginAndFees.toFixed(2)} margin+fees for $${effectiveNotionalUsdt.toFixed(2)} notional at ${leverage}x).`
    );
  }
  const qty = effectiveNotionalUsdt / markPrice;

  // Guard against conflicting existing open position on same symbol in Quick module
  const clientOrderId = (input.clientOrderId || makeClientOrderId("QUICK", "O")).replace(/[^A-Za-z0-9_-]/g, "").slice(0, 32);

  // Check if this clientOrderId was already executed (prevent blind duplicate retries)
  try {
    const existingOrder = await client.getFuturesOrderByClientId(creds.apiKey, creds.apiSecret, "MAINNET", symbol, clientOrderId);
    if (existingOrder.orderId && existingOrder.executedQty > 0) {
      throw new Error(`Order already executed on Binance (orderId ${existingOrder.orderId}). Syncing state instead of duplicating.`);
    }
  } catch (lookupErr) {
    const msg = lookupErr instanceof Error ? lookupErr.message : String(lookupErr);
    if (msg.includes("already executed on Binance")) throw lookupErr;
    // -2013 Order does not exist is expected for a fresh clientOrderId
  }

  try {
    const order = await client.placeFuturesOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
      symbol,
      side: binanceSide,
      type: "MARKET",
      quantity: qty,
      leverage,
      marginType: state.riskConfig.marginType || "ISOLATED",
      noLeverageMode: leverage === 1,
      newClientOrderId: clientOrderId,
    });

    const verifiedStatus = classifyOrderStatus(order.status, order.executedQty, order.origQty);
    if (verifiedStatus === "REJECTED" || order.executedQty <= 0) {
      throw new Error(`Binance did not fill order (${order.status}). No position opened.`);
    }

    const now = Date.now();
    const fillPx = order.avgFillPrice > 0 ? order.avgFillPrice : order.price > 0 ? order.price : markPrice;
    const filledNotional = order.cummulativeQuoteQty > 0 ? order.cummulativeQuoteQty : order.executedQty * fillPx;
    const pos: StoredModulePosition = {
      id: makeId("qp"),
      module: "QUICK",
      symbol,
      side,
      leverage,
      marginType: state.riskConfig.marginType || "ISOLATED",
      orderStatus: verifiedStatus,
      openOrderId: order.orderId,
      clientOrderId,
      entryPrice: fillPx,
      lastMarkPrice: fillPx,
      quantity: order.executedQty,
      notionalUsdt: filledNotional,
      initialMarginUsdt: filledNotional / leverage,
      entryFeeUsdt: Number((filledNotional * 0.0005).toFixed(4)),
      lastUnrealizedPnlUsdt: 0,
      stopLoss: 0,
      takeProfit: 0,
      stopLossVerified: false,
      takeProfitVerified: false,
      durationMinutes,
      openedAtMs: now,
      expiresAtMs: now + durationMinutes * 60_000,
      entryReason: (input.entryReason || `AI Quick ${input.direction} ${durationMinutes}m`).slice(0, 220),
      aiConfidence: Math.min(100, Math.max(0, Math.round(input.aiConfidence || 0))),
      environment: "MAINNET",
      lastSyncedAtMs: now,
    };

    state = {
      ...state,
      activePositions: [pos],
      auditLog: pushAudit(
        state,
        "OPEN_TIMED_POSITION",
        symbol,
        side,
        order.status,
        `Opened ${side} ${durationMinutes}m timed Futures position @ ${fillPx} qty ${order.executedQty}`,
        order.orderId,
        clientOrderId
      ),
      notifications: pushNotification(
        state,
        "ORDER_OPENED",
        symbol,
        side,
        fillPx,
        filledNotional,
        order.status,
        `AI Quick Trading • ${side} ${symbol} Opened`,
        `LIVE ${side} ${durationMinutes}m • Entry ${fillPx.toFixed(4)} • Amt $${filledNotional.toFixed(2)} • Status ${order.status} • Order #${order.orderId}`
      ),
    };
    const saved = await vault.saveModuleState(uid, "QUICK", state);
    return { position: pos, state: saved };
  } catch (err) {
    const errMsg = err instanceof Error ? err.message : String(err);
    const failedState: StoredModuleState = {
      ...state,
      auditLog: pushAudit(state, "OPEN_FAILED", symbol, side, "FAILED", errMsg, undefined, clientOrderId),
      notifications: pushNotification(
        state,
        "ORDER_FAILED",
        symbol,
        side,
        markPrice,
        effectiveNotionalUsdt,
        "FAILED",
        `AI Quick Trading • ${side} ${symbol} Rejected`,
        `Order failed: ${errMsg}`
      ),
    };
    await vault.saveModuleState(uid, "QUICK", failedState);
    throw err;
  }
}

async function closeModulePositionInternal(
  uid: string,
  module: TradingModuleId,
  pos: StoredModulePosition,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  exitReason: string,
  eventType: StoredModuleNotification["eventType"]
): Promise<{ closedTrade: StoredModuleClosedTrade; state: StoredModuleState }> {
  const { creds } = await requireLiveMainnetFuturesCreds(uid, vault, client);
  const closeSide: "BUY" | "SELL" = pos.side === "LONG" ? "SELL" : "BUY";
  const clientOrderId = resolveClientOrderId(null, `close-${pos.id}-${pos.quantity}`, module === "QUICK" ? "NMQC" : "NMSC");
  let state = await vault.getModuleState(uid, module);

  let closeOrderId = "";
  let exitPrice = pos.lastMarkPrice || pos.entryPrice;

  // First check live Binance position risk to avoid sending redundant close order if already flat
  // Never fabricate EXCHANGE_CLOSED on lookup failure: the real position may
  // still be open. Propagate so the caller retries/alerts instead.
  const liveRisk = await client.getFuturesPositionRisk(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol);
  const matchingLive = liveRisk.find((p) => {
    const amt = Math.abs(p.positionAmt);
    if (amt <= 0) return false;
    return pos.side === "LONG" ? p.positionAmt > 0 : p.positionAmt < 0;
  });

  if (matchingLive && Math.abs(matchingLive.positionAmt) > 0) {
    // Cancel known brackets first so they cannot conflict with the exit.
    for (const bracketId of [pos.stopLossOrderId, pos.takeProfitOrderId]) {
      if (bracketId) {
        await client.cancelFuturesOrder(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, bracketId).catch(() => undefined);
      }
    }
    const closeQty = Math.min(pos.quantity, Math.abs(matchingLive.positionAmt));
    const closeRes = await client.placeFuturesOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
      symbol: pos.symbol,
      side: closeSide,
      type: "MARKET",
      quantity: closeQty,
      reduceOnly: true,
      positionSide: pos.side,
      skipBalanceCheck: true,
      newClientOrderId: clientOrderId,
      verifyFlatAfterClose: true,
    });
    closeOrderId = closeRes.orderId;
    exitPrice = closeRes.avgFillPrice > 0 ? closeRes.avgFillPrice : closeRes.price > 0 ? closeRes.price : matchingLive.markPrice || exitPrice;
  } else {
    closeOrderId = "EXCHANGE_CLOSED";
  }

  // Fetch exact real fees & realized PnL from Binance userTrades
  let trades: Array<{ orderId: string; commission: number; commissionAsset: string; realizedPnl?: number; price: number; qty: number }> = [];
  try {
    trades = await client.getFuturesTrades(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, 40);
    if (closeOrderId === "EXCHANGE_CLOSED") {
      const recentClosing = trades.find((t) => t.realizedPnl !== undefined && Math.abs(t.realizedPnl) > 0);
      if (recentClosing) closeOrderId = recentClosing.orderId;
    }
  } catch {
    // Non-fatal; fallback fee clearly tagged ESTIMATED_TAKER
  }

  const feeInfo = extractExactOrderFeesAndPnl(trades, pos.openOrderId, closeOrderId, pos.notionalUsdt);
  const now = Date.now();
  const closedTrade = finalizeClosedTradeRecord(pos, exitPrice, closeOrderId, exitReason, feeInfo, now);
  const pnlSign = closedTrade.netRealizedPnlUsdt >= 0 ? "+" : "";
  const feeNote = closedTrade.feeSource === "BINANCE_EXACT" ? "exact" : "est";

  state = {
    ...state,
    activePositions: state.activePositions.filter((p) => p.id !== pos.id),
    closedTrades: [closedTrade, ...state.closedTrades].slice(0, 200),
    auditLog: pushAudit(
      state,
      "CLOSE_POSITION",
      pos.symbol,
      pos.side,
      "CLOSED",
      `${closedTrade.result} ${pnlSign}$${closedTrade.netRealizedPnlUsdt.toFixed(2)} (fees $${closedTrade.tradingFeesUsdt.toFixed(4)} ${feeNote}) • ${exitReason}`,
      closeOrderId,
      clientOrderId
    ),
    notifications: pushNotification(
      state,
      eventType,
      pos.symbol,
      pos.side,
      pos.entryPrice,
      pos.notionalUsdt,
      `CLOSED • ${closedTrade.result}`,
      `${moduleLabel(module)} • ${closedTrade.result} ${pos.symbol} ${pos.side}`,
      `Net PnL ${pnlSign}$${closedTrade.netRealizedPnlUsdt.toFixed(2)} (${closedTrade.pnlPct.toFixed(1)}%) • Fees $${closedTrade.tradingFeesUsdt.toFixed(4)} (${feeNote}) • Entry ${pos.entryPrice.toFixed(4)} → Exit ${closedTrade.exitPrice.toFixed(4)} • ${exitReason}`
    ),
  };

  const saved = await vault.saveModuleState(uid, module, state);
  return { closedTrade, state: saved };
}

export async function closeQuickLivePosition(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  positionId?: string,
  reason = "Manual Close"
): Promise<{ closedTrade: StoredModuleClosedTrade; state: StoredModuleState }> {
  const state = await vault.getModuleState(uid, "QUICK");
  const pos = positionId ? state.activePositions.find((p) => p.id === positionId) : state.activePositions[0];
  if (!pos) throw new Error("No active AI Quick Trading position found to close.");
  const evt = reason.toLowerCase().includes("expir") ? "EXPIRED_CLOSED" : "MANUAL_CLOSED";
  return closeModulePositionInternal(uid, "QUICK", pos, vault, client, reason, evt);
}

export async function openSignalLivePosition(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  input: {
    symbol: string;
    side: "LONG" | "SHORT";
    amountUsdt: number;
    leverage?: number;
    stopLoss: number;
    takeProfit: number;
    entryReason?: string;
    aiConfidence?: number;
    clientOrderId?: string;
  }
): Promise<{ position: StoredModulePosition; state: StoredModuleState }> {
  const symbol = input.symbol.trim().toUpperCase();
  if (!/^[A-Z0-9]{5,20}$/.test(symbol)) throw new Error("Invalid Binance trading pair symbol.");
  const side: "LONG" | "SHORT" = input.side === "SHORT" ? "SHORT" : "LONG";
  const binanceSide: "BUY" | "SELL" = side === "LONG" ? "BUY" : "SELL";

  let state = await vault.getModuleState(uid, "SIGNAL");
  if (state.activePositions.length >= state.riskConfig.maxOpenPositions) {
    throw new Error(`Max open Signal positions reached (${state.riskConfig.maxOpenPositions}).`);
  }
  if (state.activePositions.some((p) => p.symbol === symbol)) {
    throw new Error(`Duplicate blocked: ${symbol} already has an active AI Signal Trading position.`);
  }

  const todayStats = computeModuleStats(state.closedTrades);
  if (state.riskConfig.maxDailyLossUsdt > 0 && todayStats.todayRealizedPnlUsdt <= -state.riskConfig.maxDailyLossUsdt) {
    throw new Error(`Daily loss limit reached ($${todayStats.todayRealizedPnlUsdt.toFixed(2)}). Real execution blocked.`);
  }

  const amountUsdt = Number(input.amountUsdt || 0);
  if (!Number.isFinite(amountUsdt) || amountUsdt <= 0) throw new Error("Order notional must be greater than $0.");
  if (amountUsdt > state.riskConfig.maxTradeAmountUsdt) {
    throw new Error(`Amount $${amountUsdt.toFixed(2)} exceeds Signal max trade limit ($${state.riskConfig.maxTradeAmountUsdt.toFixed(2)}).`);
  }
  if (!(input.stopLoss > 0) || !(input.takeProfit > 0)) {
    throw new Error("Real Signal execution requires valid Stop Loss and Take Profit prices.");
  }

  const { creds, account } = await requireLiveMainnetFuturesCreds(uid, vault, client);
  const leverage = Math.min(20, Math.max(1, Math.round(input.leverage ?? state.riskConfig.leverage ?? 5)));
  const requiredMargin = amountUsdt / leverage;
  if (requiredMargin > account.availableBalance) {
    throw new Error(
      `Insufficient real Binance USDT available margin ($${account.availableBalance.toFixed(2)} free, need $${requiredMargin.toFixed(2)}).`
    );
  }

  const filters = await client.getFuturesSymbolFilters(symbol, "MAINNET");
  if (amountUsdt < filters.minNotional) {
    throw new Error(`Order notional $${amountUsdt.toFixed(2)} is below Binance MIN_NOTIONAL ($${filters.minNotional}) for ${symbol}.`);
  }
  const markPrice = await client.getFuturesMarkPrice(symbol, "MAINNET");
  if (!(markPrice > 0)) throw new Error(`Could not fetch live Binance mark price for ${symbol}.`);
  const qty = amountUsdt / markPrice;

  const clientOrderId = (input.clientOrderId || makeClientOrderId("SIGNAL", "O")).replace(/[^A-Za-z0-9_-]/g, "").slice(0, 32);
  try {
    const existingOrder = await client.getFuturesOrderByClientId(creds.apiKey, creds.apiSecret, "MAINNET", symbol, clientOrderId);
    if (existingOrder.orderId && existingOrder.executedQty > 0) {
      throw new Error(`Order already executed on Binance (orderId ${existingOrder.orderId}). Syncing instead of duplicating.`);
    }
  } catch (lookupErr) {
    const msg = lookupErr instanceof Error ? lookupErr.message : String(lookupErr);
    if (msg.includes("already executed on Binance")) throw lookupErr;
  }

  try {
    const order = await client.placeFuturesOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
      symbol,
      side: binanceSide,
      type: "MARKET",
      quantity: qty,
      stopLoss: input.stopLoss,
      takeProfit: input.takeProfit,
      leverage,
      marginType: state.riskConfig.marginType || "ISOLATED",
      noLeverageMode: leverage === 1,
      newClientOrderId: clientOrderId,
      requireStopLoss: true,
    });

    const verifiedStatus = classifyOrderStatus(order.status, order.executedQty, order.origQty);
    if (verifiedStatus === "REJECTED" || order.executedQty <= 0) {
      throw new Error(`Binance did not fill Signal order (${order.status}).`);
    }

    const now = Date.now();
    const fillPx = order.avgFillPrice > 0 ? order.avgFillPrice : order.price > 0 ? order.price : markPrice;
    const filledNotional = order.cummulativeQuoteQty > 0 ? order.cummulativeQuoteQty : order.executedQty * fillPx;
    const pos: StoredModulePosition = {
      id: makeId("sp"),
      module: "SIGNAL",
      symbol,
      side,
      leverage,
      marginType: state.riskConfig.marginType || "ISOLATED",
      orderStatus: verifiedStatus,
      openOrderId: order.orderId,
      clientOrderId,
      entryPrice: fillPx,
      lastMarkPrice: fillPx,
      quantity: order.executedQty,
      notionalUsdt: filledNotional,
      initialMarginUsdt: filledNotional / leverage,
      entryFeeUsdt: Number((filledNotional * 0.0005).toFixed(4)),
      lastUnrealizedPnlUsdt: 0,
      stopLoss: input.stopLoss,
      takeProfit: input.takeProfit,
      stopLossOrderId: order.stopLossOrderId,
      takeProfitOrderId: order.takeProfitOrderId,
      stopLossVerified: Boolean(order.stopLossVerified),
      takeProfitVerified: Boolean(order.takeProfitVerified),
      openedAtMs: now,
      entryReason: (input.entryReason || `AI Signal ${side}`).slice(0, 220),
      aiConfidence: Math.min(100, Math.max(0, Math.round(input.aiConfidence || 0))),
      environment: "MAINNET",
      lastSyncedAtMs: now,
    };

    const warnNote = order.bracketWarning ? ` • Bracket warn: ${order.bracketWarning}` : "";
    state = {
      ...state,
      activePositions: [pos, ...state.activePositions],
      auditLog: pushAudit(
        state,
        "OPEN_SIGNAL_POSITION",
        symbol,
        side,
        order.status,
        `Opened ${side} ${leverage}x @ ${fillPx} qty ${order.executedQty} (SL=${pos.stopLossVerified ? "OK" : "WARN"} TP=${pos.takeProfitVerified ? "OK" : "WARN"})${warnNote}`,
        order.orderId,
        clientOrderId
      ),
      notifications: pushNotification(
        state,
        "ORDER_OPENED",
        symbol,
        side,
        fillPx,
        filledNotional,
        order.status,
        `AI Signal Trading • ${side} ${symbol} Opened`,
        `LIVE ${side} ${leverage}x • Entry ${fillPx.toFixed(4)} • Amt $${filledNotional.toFixed(2)} • SL ${input.stopLoss.toFixed(4)} / TP ${input.takeProfit.toFixed(4)} • #${order.orderId}${warnNote}`
      ),
    };
    const saved = await vault.saveModuleState(uid, "SIGNAL", state);
    return { position: pos, state: saved };
  } catch (err) {
    const errMsg = err instanceof Error ? err.message : String(err);
    const failedState: StoredModuleState = {
      ...state,
      auditLog: pushAudit(state, "OPEN_FAILED", symbol, side, "FAILED", errMsg, undefined, clientOrderId),
      notifications: pushNotification(
        state,
        "ORDER_FAILED",
        symbol,
        side,
        markPrice,
        amountUsdt,
        "FAILED",
        `AI Signal Trading • ${side} ${symbol} Rejected`,
        `Order failed: ${errMsg}`
      ),
    };
    await vault.saveModuleState(uid, "SIGNAL", failedState);
    throw err;
  }
}

export async function closeSignalLivePosition(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  positionId: string,
  reason = "Manual Close"
): Promise<{ closedTrade: StoredModuleClosedTrade; state: StoredModuleState }> {
  const state = await vault.getModuleState(uid, "SIGNAL");
  const pos = state.activePositions.find((p) => p.id === positionId);
  if (!pos) throw new Error("Signal Trading position not found.");
  return closeModulePositionInternal(uid, "SIGNAL", pos, vault, client, reason, "MANUAL_CLOSED");
}

export async function syncModuleWithBinance(
  uid: string,
  module: TradingModuleId,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<StoredModuleState> {
  let state = await vault.getModuleState(uid, module);
  if (state.activePositions.length === 0) {
    return state;
  }
  const creds = await vault.getCredentials(uid);
  if (!creds || creds.environment !== "MAINNET") {
    return state;
  }
  const now = Date.now();
  const livePositions = await client.getFuturesPositionRisk(creds.apiKey, creds.apiSecret, "MAINNET").catch(() => null);
  if (!livePositions) return state;

  const positionsSnapshot = [...state.activePositions];
  for (const pos of positionsSnapshot) {
    // Auto-close overdue Quick Trading position
    if (module === "QUICK" && pos.expiresAtMs && now >= pos.expiresAtMs) {
      const retry = autoCloseRetryState.get(pos.id);
      if (retry && (retry.attempts >= MAX_AUTO_CLOSE_ATTEMPTS || now < retry.nextRetryAtMs)) {
        // Bounded auto-retry exhausted/not due; manual close remains available.
      } else try {
        const res = await closeModulePositionInternal(
          uid,
          "QUICK",
          pos,
          vault,
          client,
          `Timer Expired (${pos.durationMinutes || 1}m)`,
          "EXPIRED_CLOSED"
        );
        state = res.state;
        autoCloseRetryState.delete(pos.id);
        continue;
      } catch {
        const attempts = (retry?.attempts || 0) + 1;
        const delayMs = autoCloseRetryDelayMs(attempts);
        autoCloseRetryState.set(pos.id, {
          attempts,
          nextRetryAtMs: delayMs === null ? Number.MAX_SAFE_INTEGER : now + delayMs,
        });
      }
    }

    const match = livePositions.find((lp) => {
      if (lp.symbol.toUpperCase() !== pos.symbol.toUpperCase()) return false;
      if (Math.abs(lp.positionAmt) <= 0) return false;
      return pos.side === "LONG" ? lp.positionAmt > 0 : lp.positionAmt < 0;
    });

    if (match) {
      state = {
        ...state,
        activePositions: state.activePositions.map((cur) =>
          cur.id === pos.id
            ? {
                ...cur,
                lastMarkPrice: match.markPrice > 0 ? match.markPrice : cur.lastMarkPrice,
                lastUnrealizedPnlUsdt: match.unrealizedProfit,
                quantity: Math.abs(match.positionAmt),
                orderStatus: "OPEN",
                lastSyncedAtMs: now,
              }
            : cur
        ),
      };
    } else {
      // Position is closed on Binance (SL, TP, liquidation, or manual exchange close)
      let trades: Array<{ orderId: string; commission: number; commissionAsset: string; realizedPnl?: number; price: number; qty: number; time: number }> = [];
      try {
        trades = await client.getFuturesTrades(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, 40);
      } catch {
        // Fallback if trade feed unavailable
      }
      const closingFill = trades.find((t) => t.time >= pos.openedAtMs && t.realizedPnl !== undefined && Math.abs(t.realizedPnl) > 0);
      const closeOrderId = closingFill?.orderId || pos.takeProfitOrderId || pos.stopLossOrderId || "EXCHANGE_CLOSED";
      const exitPx = closingFill?.price || pos.lastMarkPrice || pos.entryPrice;
      const feeInfo = extractExactOrderFeesAndPnl(trades, pos.openOrderId, closeOrderId, pos.notionalUsdt);

      let exitReason =
        pos.expiresAtMs && now >= pos.expiresAtMs
          ? `Timer Expired (${pos.durationMinutes || 1}m)`
          : "Exchange Position Closed";
      let eventType: StoredModuleNotification["eventType"] = "POSITION_CLOSED";
      if (pos.takeProfit > 0 && ((pos.side === "LONG" && exitPx >= pos.takeProfit * 0.997) || (pos.side === "SHORT" && exitPx <= pos.takeProfit * 1.003))) {
        exitReason = "Take Profit Triggered";
        eventType = "TAKE_PROFIT";
      } else if (pos.stopLoss > 0 && ((pos.side === "LONG" && exitPx <= pos.stopLoss * 1.003) || (pos.side === "SHORT" && exitPx >= pos.stopLoss * 0.997))) {
        exitReason = "Stop Loss Triggered";
        eventType = "STOP_LOSS";
      }

      const closedTrade = finalizeClosedTradeRecord(pos, exitPx, closeOrderId, exitReason, feeInfo, now);
      const pnlSign = closedTrade.netRealizedPnlUsdt >= 0 ? "+" : "";
      state = {
        ...state,
        activePositions: state.activePositions.filter((p) => p.id !== pos.id),
        closedTrades: [closedTrade, ...state.closedTrades].slice(0, 200),
        auditLog: pushAudit(
          state,
          "SYNC_CLOSED",
          pos.symbol,
          pos.side,
          "CLOSED",
          `${closedTrade.result} ${pnlSign}$${closedTrade.netRealizedPnlUsdt.toFixed(2)} • ${exitReason}`,
          closeOrderId
        ),
        notifications: pushNotification(
          state,
          eventType,
          pos.symbol,
          pos.side,
          pos.entryPrice,
          pos.notionalUsdt,
          `CLOSED • ${closedTrade.result}`,
          `${moduleLabel(module)} • ${exitReason} (${pos.symbol})`,
          `${closedTrade.result} • Net ${pnlSign}$${closedTrade.netRealizedPnlUsdt.toFixed(2)} (${closedTrade.pnlPct.toFixed(1)}%) • Fees $${closedTrade.tradingFeesUsdt.toFixed(4)} • Entry ${pos.entryPrice.toFixed(4)} → Exit ${closedTrade.exitPrice.toFixed(4)}`
        ),
      };
    }
  }

  return vault.saveModuleState(uid, module, state);
}

export async function updateModuleRiskConfig(
  uid: string,
  module: TradingModuleId,
  vault: FreePlanStorageVault,
  patch: Partial<ModuleRiskConfig>
): Promise<StoredModuleState> {
  const state = await vault.getModuleState(uid, module);
  const nextRisk: ModuleRiskConfig = {
    maxTradeAmountUsdt: Math.max(MIN_CONFIGURABLE_QUICK_AMOUNT_USDT, Number(patch.maxTradeAmountUsdt ?? state.riskConfig.maxTradeAmountUsdt)),
    maxDailyLossUsdt: Math.max(MIN_CONFIGURABLE_QUICK_AMOUNT_USDT, Number(patch.maxDailyLossUsdt ?? state.riskConfig.maxDailyLossUsdt)),
    leverage: Math.min(20, Math.max(1, Math.round(Number(patch.leverage ?? state.riskConfig.leverage)))),
    marginType: patch.marginType === "CROSSED" ? "CROSSED" : "ISOLATED",
    maxOpenPositions: module === "QUICK" ? 1 : Math.min(10, Math.max(1, Math.round(Number(patch.maxOpenPositions ?? state.riskConfig.maxOpenPositions)))),
    cooldownSeconds: Math.min(600, Math.max(5, Math.round(Number(patch.cooldownSeconds ?? state.riskConfig.cooldownSeconds)))),
    updatedAtMs: Date.now(),
  };
  return vault.saveModuleState(uid, module, {
    ...state,
    riskConfig: nextRisk,
    auditLog: pushAudit(state, "UPDATE_CONFIG", "ALL", "NONE", "SAVED", `Max $${nextRisk.maxTradeAmountUsdt}, DailyLoss $${nextRisk.maxDailyLossUsdt}, Lev ${nextRisk.leverage}x`),
  });
}

export async function ackModuleNotifications(
  uid: string,
  module: TradingModuleId,
  vault: FreePlanStorageVault,
  ids?: string[]
): Promise<StoredModuleState> {
  const state = await vault.getModuleState(uid, module);
  const idSet = ids && ids.length > 0 ? new Set(ids) : null;
  const nextNotifs = state.notifications.map((n) =>
    !idSet || idSet.has(n.id) ? { ...n, acknowledged: true } : n
  );
  return vault.saveModuleState(uid, module, { ...state, notifications: nextNotifs });
}

export async function monitorAllModulesForUser(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<void> {
  await syncModuleWithBinance(uid, "QUICK", vault, client).catch(() => {});
  await syncModuleWithBinance(uid, "SIGNAL", vault, client).catch(() => {});
}
