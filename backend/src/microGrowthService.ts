import { BinanceFuturesClient } from "./binanceClient";
import { FreePlanStorageVault } from "./storageVault";
import {
  MicroGrowthAccountSummary,
  MicroGrowthAuditEntry,
  MicroGrowthClosedTrade,
  MicroGrowthConfig,
  MicroGrowthNotification,
  MicroGrowthPosition,
  MicroGrowthStats,
  MicroGrowthSymbolFilters,
  StoredMicroGrowthState,
} from "./types";

const ESTIMATED_SLIPPAGE_RATE = 0.0005; // 5 bps per side conservative estimate

function utcDayKey(tsMs: number): string {
  return new Date(tsMs).toISOString().slice(0, 10);
}

function makeId(prefix: string): string {
  return `${prefix}_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
}

export function roundToStep(value: number, stepSize: number): number {
  if (!Number.isFinite(value) || value <= 0) return 0;
  if (!Number.isFinite(stepSize) || stepSize <= 0) return Number(value.toFixed(8));
  const precision = Math.max(0, Math.round(-Math.log10(stepSize)));
  const stepped = Math.floor(value / stepSize + 1e-9) * stepSize;
  return Number(stepped.toFixed(precision));
}

export function formatToStep(value: number, stepSize: number): string {
  const r = roundToStep(value, stepSize);
  if (!Number.isFinite(stepSize) || stepSize <= 0) return String(r);
  const precision = Math.max(0, Math.round(-Math.log10(stepSize)));
  return r.toFixed(precision);
}

export function computeMicroGrowthStats(
  closedTrades: MicroGrowthClosedTrade[],
  entryTimestampsMs: number[],
  config: MicroGrowthConfig,
  nowMs: number = Date.now()
): MicroGrowthStats {
  const today = utcDayKey(nowMs);
  let wins = 0;
  let losses = 0;
  let breakEven = 0;
  let cumProfit = 0;
  let totalLoss = 0;
  let totalFees = 0;
  let todayNet = 0;

  for (const t of closedTrades) {
    totalFees += Math.max(0, t.tradingFeesUsdt);
    cumProfit += t.netRealizedPnlUsdt;
    if (t.netRealizedPnlUsdt > 0.00001) {
      wins++;
    } else if (t.netRealizedPnlUsdt < -0.00001) {
      losses++;
      totalLoss += Math.abs(t.netRealizedPnlUsdt);
    } else {
      breakEven++;
    }
    if (utcDayKey(t.closedAtMs) === today) {
      todayNet += t.netRealizedPnlUsdt;
    }
  }

  const todayEntries = entryTimestampsMs.filter((ts) => utcDayKey(ts) === today).length;
  const dailyLossLimitReached = todayNet <= -Math.abs(config.dailyMaxLossUsdt);
  const dailyTargetReached = todayNet >= Math.abs(config.dailyProfitTargetMinUsdt);
  let haltedReason: string | null = null;
  if (dailyLossLimitReached) {
    haltedReason = `Daily max loss limit reached (-$${Math.abs(config.dailyMaxLossUsdt).toFixed(2)}). Trading paused until next UTC day.`;
  } else if (dailyTargetReached) {
    haltedReason = `Daily profit target reached (+$${todayNet.toFixed(2)} >= +$${config.dailyProfitTargetMinUsdt.toFixed(2)}). Stopping new entries for today.`;
  } else if (todayEntries >= config.maxEntriesPerDay) {
    haltedReason = `Daily entry cap reached (${todayEntries}/${config.maxEntriesPerDay}).`;
  }

  return {
    totalTrades: closedTrades.length,
    winningTrades: wins,
    losingTrades: losses,
    breakEvenTrades: breakEven,
    winRatePct: closedTrades.length > 0 ? (wins / closedTrades.length) * 100 : 0,
    totalCumulativeProfitUsdt: cumProfit,
    totalRealizedLossUsdt: totalLoss,
    totalFeesUsdt: totalFees,
    todayRealizedNetPnlUsdt: todayNet,
    todayEntriesCount: todayEntries,
    dailyTargetReached,
    dailyLossLimitReached,
    tradingHaltedReason: haltedReason,
  };
}

export interface MicroGrowthPlanResult {
  eligible: boolean;
  skipReason: string | null;
  quantity: number;
  investedUsdt: number;
  expectedGrossProfitUsdt: number;
  entryFeeUsdt: number;
  exitFeeUsdt: number;
  spreadCostUsdt: number;
  slippageCostUsdt: number;
  expectedNetProfitUsdt: number;
  expectedMaxLossUsdt: number;
  netRewardRisk: number;
  stopLoss: number;
  takeProfit: number;
}

export function evaluateMicroGrowthTradePlan(input: {
  totalEquityUsdt: number;
  availableUsdt: number;
  config: MicroGrowthConfig;
  stats: MicroGrowthStats;
  hasActivePosition: boolean;
  bidPrice: number;
  askPrice: number;
  stopLoss: number;
  takeProfit: number;
  makerFeeRate: number;
  takerFeeRate: number;
  filters: MicroGrowthSymbolFilters;
}): MicroGrowthPlanResult {
  const empty = (reason: string): MicroGrowthPlanResult => ({
    eligible: false,
    skipReason: reason,
    quantity: 0,
    investedUsdt: 0,
    expectedGrossProfitUsdt: 0,
    entryFeeUsdt: 0,
    exitFeeUsdt: 0,
    spreadCostUsdt: 0,
    slippageCostUsdt: 0,
    expectedNetProfitUsdt: 0,
    expectedMaxLossUsdt: 0,
    netRewardRisk: 0,
    stopLoss: input.stopLoss,
    takeProfit: input.takeProfit,
  });

  if (input.hasActivePosition) {
    return empty("Max 1 open position active. Wait until current position fully closes.");
  }
  if (input.stats.dailyLossLimitReached) {
    return empty(input.stats.tradingHaltedReason || "Daily loss limit reached.");
  }
  if (input.stats.dailyTargetReached) {
    return empty(input.stats.tradingHaltedReason || "Daily profit target reached.");
  }
  if (input.stats.todayEntriesCount >= input.config.maxEntriesPerDay) {
    return empty(`Daily entry limit reached (${input.stats.todayEntriesCount}/${input.config.maxEntriesPerDay}).`);
  }
  if (input.askPrice <= 0 || input.bidPrice <= 0 || input.askPrice < input.bidPrice) {
    return empty("Invalid live Spot bid/ask quote.");
  }
  if (input.stopLoss <= 0 || input.stopLoss >= input.askPrice) {
    return empty("Invalid Stop Loss (must be below entry ask price).");
  }
  if (input.takeProfit <= input.askPrice) {
    return empty("Invalid Take Profit (must be above entry ask price).");
  }

  const maxAllocPct = Math.min(0.9, Math.max(0.1, input.config.maxAllocationPct));
  const maxAllocationUsdt = input.availableUsdt * maxAllocPct;
  const targetRiskPct = Math.min(0.02, Math.max(0.002, input.config.targetRiskPct));
  const maxRiskPct = Math.min(0.02, Math.max(targetRiskPct, input.config.maxRiskPct));

  const targetRiskUsdt = input.totalEquityUsdt * targetRiskPct;
  const maxRiskUsdt = input.totalEquityUsdt * maxRiskPct;
  const stopDist = input.askPrice - input.stopLoss;
  const feeRateEntry = Math.max(0, input.takerFeeRate);
  const feeRateExit = Math.max(0, input.makerFeeRate);
  const stopLossCostPerUnit = stopDist + input.askPrice * (feeRateEntry + feeRateExit + ESTIMATED_SLIPPAGE_RATE);
  if (stopLossCostPerUnit <= 0) return empty("Stop distance too tight.");

  // Target 1% risk first, never exceeding 2% risk or 90% free USDT allocation
  const rawQtyByTargetRisk = targetRiskUsdt / stopLossCostPerUnit;
  const rawQtyByMaxRisk = maxRiskUsdt / stopLossCostPerUnit;
  const rawQtyByAlloc = maxAllocationUsdt / (input.askPrice * (1 + feeRateEntry));

  // If 1% risk falls below MIN_NOTIONAL, we may size up ONLY within the 2% hard risk cap and 90% allocation
  let qty = Math.min(rawQtyByTargetRisk, rawQtyByAlloc);
  if (qty * input.askPrice < input.filters.minNotional) {
    qty = Math.min(rawQtyByMaxRisk, rawQtyByAlloc);
  }
  qty = roundToStep(qty, input.filters.stepSize);

  const investedUsdt = qty * input.askPrice;
  if (qty <= 0 || qty < input.filters.minQty) {
    return empty(`Calculated quantity below Binance minQty (${input.filters.minQty}) within 2% risk & 90% cap.`);
  }
  if (input.filters.maxQty > 0 && qty > input.filters.maxQty) {
    qty = roundToStep(input.filters.maxQty, input.filters.stepSize);
  }
  if (investedUsdt < input.filters.minNotional) {
    return empty(
      `Allocation $${investedUsdt.toFixed(2)} < Binance MIN_NOTIONAL $${input.filters.minNotional.toFixed(2)} on ${input.filters.symbol} (2% risk / 90% cap).`
    );
  }
  if (investedUsdt > maxAllocationUsdt + 1e-6) {
    return empty(`Exceeds 90% max allocation ($${maxAllocationUsdt.toFixed(2)} USDT).`);
  }

  const slRounded = roundToStep(input.stopLoss, input.filters.tickSize);
  const tpRounded = roundToStep(input.takeProfit, input.filters.tickSize);
  const expectedGrossProfitUsdt = (tpRounded - input.askPrice) * qty;
  const entryFeeUsdt = investedUsdt * feeRateEntry;
  const exitFeeUsdt = tpRounded * qty * feeRateExit;
  const spreadCostUsdt = Math.max(0, input.askPrice - input.bidPrice) * qty;
  const slippageCostUsdt = investedUsdt * ESTIMATED_SLIPPAGE_RATE * 2;
  const totalCosts = entryFeeUsdt + exitFeeUsdt + spreadCostUsdt + slippageCostUsdt;
  const expectedNetProfitUsdt = expectedGrossProfitUsdt - totalCosts;

  const grossLossAtSl = Math.max(0, input.askPrice - slRounded) * qty;
  const slExitFee = slRounded * qty * feeRateEntry;
  const expectedMaxLossUsdt = grossLossAtSl + entryFeeUsdt + slExitFee + spreadCostUsdt + slippageCostUsdt;
  if (expectedMaxLossUsdt > maxRiskUsdt * 1.05) {
    return empty(`Risk at Stop Loss ($${expectedMaxLossUsdt.toFixed(4)}) exceeds 2% max risk ($${maxRiskUsdt.toFixed(4)}).`);
  }
  if (expectedNetProfitUsdt <= 0) {
    return empty(`Negative expected NET profit ($${expectedNetProfitUsdt.toFixed(4)}) after fees/spread/slippage.`);
  }
  const netRewardRisk = expectedMaxLossUsdt > 0 ? expectedNetProfitUsdt / expectedMaxLossUsdt : 0;
  const minRr = Math.max(1.5, input.config.minNetRewardRisk);
  if (netRewardRisk < minRr) {
    return empty(`NET Reward:Risk ${netRewardRisk.toFixed(2)}:1 < required ${minRr.toFixed(1)}:1 after costs.`);
  }

  return {
    eligible: true,
    skipReason: null,
    quantity: qty,
    investedUsdt,
    expectedGrossProfitUsdt,
    entryFeeUsdt,
    exitFeeUsdt,
    spreadCostUsdt,
    slippageCostUsdt,
    expectedNetProfitUsdt,
    expectedMaxLossUsdt,
    netRewardRisk,
    stopLoss: slRounded,
    takeProfit: tpRounded,
  };
}

function appendAudit(
  state: StoredMicroGrowthState,
  action: string,
  symbol: string,
  status: string,
  detail: string,
  orderId?: string
): StoredMicroGrowthState {
  const entry: MicroGrowthAuditEntry = {
    id: makeId("mga"),
    action,
    symbol,
    status,
    orderId,
    detail,
    timestampMs: Date.now(),
  };
  return { ...state, auditLog: [entry, ...state.auditLog].slice(0, 200) };
}

function appendNotif(
  state: StoredMicroGrowthState,
  eventType: MicroGrowthNotification["eventType"],
  symbol: string,
  title: string,
  body: string
): StoredMicroGrowthState {
  const notif: MicroGrowthNotification = {
    id: makeId("mgn"),
    eventType,
    symbol,
    title,
    body,
    createdAtMs: Date.now(),
    acknowledged: false,
  };
  return { ...state, notifications: [notif, ...state.notifications].slice(0, 120) };
}

function buildStateWithStats(state: StoredMicroGrowthState): StoredMicroGrowthState & { stats: MicroGrowthStats } {
  return {
    ...state,
    stats: computeMicroGrowthStats(state.closedTrades, state.entryTimestampsMs, state.config),
  };
}

export async function fetchMicroGrowthAccount(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<MicroGrowthAccountSummary> {
  const creds = await vault.getCredentials(uid);
  const now = Date.now();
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
      blockerReason: "Connect your Binance MAINNET Spot trading-only API key in Binance Connection.",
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
      blockerReason: "AI Micro Capital Growth Engine requires Binance MAINNET Spot only (Testnet blocked).",
      syncedAtMs: now,
    };
  }

  const [spotAcc, restrictions, state] = await Promise.all([
    client.getSpotAccount(creds.apiKey, creds.apiSecret, "MAINNET"),
    client.getSpotApiRestrictions(creds.apiKey, creds.apiSecret, "MAINNET"),
    vault.getMicroGrowthState(uid),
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

export async function updateMicroGrowthConfig(
  uid: string,
  vault: FreePlanStorageVault,
  patch: Partial<MicroGrowthConfig>
): Promise<StoredMicroGrowthState & { stats: MicroGrowthStats }> {
  const st = await vault.getMicroGrowthState(uid);
  const next: StoredMicroGrowthState = {
    ...st,
    config: {
      ...st.config,
      maxAllocationPct:
        patch.maxAllocationPct !== undefined
          ? Math.min(0.9, Math.max(0.1, patch.maxAllocationPct))
          : st.config.maxAllocationPct,
      targetRiskPct:
        patch.targetRiskPct !== undefined
          ? Math.min(0.02, Math.max(0.002, patch.targetRiskPct))
          : st.config.targetRiskPct,
      maxRiskPct:
        patch.maxRiskPct !== undefined
          ? Math.min(0.02, Math.max(0.005, patch.maxRiskPct))
          : st.config.maxRiskPct,
      dailyMaxLossUsdt:
        patch.dailyMaxLossUsdt !== undefined
          ? Math.min(0.09, Math.max(0.01, patch.dailyMaxLossUsdt))
          : st.config.dailyMaxLossUsdt,
      dailyProfitTargetMinUsdt:
        patch.dailyProfitTargetMinUsdt !== undefined
          ? Math.max(0.05, patch.dailyProfitTargetMinUsdt)
          : st.config.dailyProfitTargetMinUsdt,
      dailyProfitTargetMaxUsdt:
        patch.dailyProfitTargetMaxUsdt !== undefined
          ? Math.max(0.1, patch.dailyProfitTargetMaxUsdt)
          : st.config.dailyProfitTargetMaxUsdt,
      minNetRewardRisk:
        patch.minNetRewardRisk !== undefined
          ? Math.max(1.5, patch.minNetRewardRisk)
          : st.config.minNetRewardRisk,
      autoTradeEnabled:
        patch.autoTradeEnabled !== undefined ? Boolean(patch.autoTradeEnabled) : st.config.autoTradeEnabled,
      notificationsEnabled:
        patch.notificationsEnabled !== undefined
          ? Boolean(patch.notificationsEnabled)
          : st.config.notificationsEnabled,
      maxOpenPositions: 1,
      maxEntriesPerDay: 2,
      updatedAtMs: Date.now(),
    },
  };
  const saved = await vault.saveMicroGrowthState(uid, next);
  return buildStateWithStats(saved);
}

export async function ackMicroGrowthNotifications(
  uid: string,
  vault: FreePlanStorageVault,
  ids?: string[]
): Promise<StoredMicroGrowthState & { stats: MicroGrowthStats }> {
  const st = await vault.getMicroGrowthState(uid);
  const idSet = ids && ids.length > 0 ? new Set(ids) : null;
  const saved = await vault.saveMicroGrowthState(uid, {
    ...st,
    notifications: st.notifications.map((n) => (!idSet || idSet.has(n.id) ? { ...n, acknowledged: true } : n)),
  });
  return buildStateWithStats(saved);
}

export async function openMicroGrowthSpotPosition(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  input: {
    symbol: string;
    stopLoss: number;
    takeProfit: number;
    entryReason?: string;
    clientOrderId?: string;
  }
): Promise<{ position: MicroGrowthPosition; state: StoredMicroGrowthState & { stats: MicroGrowthStats } }> {
  const symbol = input.symbol.trim().toUpperCase();
  if (!symbol.endsWith("USDT")) {
    throw new Error("Only Spot USDT pairs are supported.");
  }

  const creds = await vault.getCredentials(uid);
  if (!creds || creds.environment !== "MAINNET") {
    throw new Error("Binance MAINNET Spot API credentials required.");
  }

  let state = await vault.getMicroGrowthState(uid);
  const stats = computeMicroGrowthStats(state.closedTrades, state.entryTimestampsMs, state.config);
  if (state.activePosition) {
    throw new Error("Max 1 open position active. Close it before opening another.");
  }

  // Idempotency guard: if clientOrderId already exists on Binance, recover instead of duplicating
  const cid = (input.clientOrderId || `NMMG_${Date.now().toString(36)}`).slice(0, 32);
  const [account, filtersList, book] = await Promise.all([
    fetchMicroGrowthAccount(uid, vault, client),
    client.getSpotExchangeInfo([symbol], "MAINNET"),
    client.getSpotBookTicker(symbol, "MAINNET"),
  ]);
  if (account.blockerReason) throw new Error(account.blockerReason);
  const filters = filtersList.find((f) => f.symbol === symbol);
  if (!filters) throw new Error(`Spot symbol ${symbol} not trading or filters unavailable.`);

  const plan = evaluateMicroGrowthTradePlan({
    totalEquityUsdt: account.totalEquityUsdt,
    availableUsdt: account.availableUsdt,
    config: state.config,
    stats,
    hasActivePosition: false,
    bidPrice: book.bidPrice,
    askPrice: book.askPrice,
    stopLoss: input.stopLoss,
    takeProfit: input.takeProfit,
    makerFeeRate: account.makerFeeRate,
    takerFeeRate: account.takerFeeRate,
    filters,
  });
  if (!plan.eligible) {
    throw new Error(plan.skipReason || "Trade skipped by Micro Growth risk & filter rules.");
  }

  // Submit real Spot MARKET BUY
  const qtyStr = formatToStep(plan.quantity, filters.stepSize);
  let buyResult;
  try {
    buyResult = await client.placeSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
      symbol,
      side: "BUY",
      type: "MARKET",
      quantity: Number(qtyStr),
      newClientOrderId: cid,
    });
  } catch (err) {
    // Safety: check whether order actually executed before reporting failure (never blind-retry)
    const recovered = await client
      .getSpotOrderById(creds.apiKey, creds.apiSecret, "MAINNET", symbol, { origClientOrderId: cid })
      .catch(() => null);
    if (!recovered || recovered.executedQty <= 0) {
      state = appendNotif(
        state,
        "API_ERROR",
        symbol,
        `Micro Growth • Buy Failed (${symbol})`,
        `${err instanceof Error ? err.message : "Order rejected"}`
      );
      state = appendAudit(state, "BUY_FAILED", symbol, "FAILED", err instanceof Error ? err.message : "Error");
      await vault.saveMicroGrowthState(uid, state);
      throw err;
    }
    buyResult = recovered;
  }

  if (buyResult.executedQty <= 0) {
    throw new Error(`Spot BUY ${symbol} did not fill (status=${buyResult.status}).`);
  }

  const fillPrice =
    buyResult.cummulativeQuoteQty > 0
      ? buyResult.cummulativeQuoteQty / buyResult.executedQty
      : book.askPrice;
  const investedUsdt = buyResult.cummulativeQuoteQty > 0 ? buyResult.cummulativeQuoteQty : fillPrice * buyResult.executedQty;

  // Query myTrades for exact buy fee (and subtract base-asset fee from sellable qty!)
  const trades = await client.getSpotMyTrades(creds.apiKey, creds.apiSecret, "MAINNET", symbol, 20).catch(() => []);
  const buyTrades = trades.filter((t) => t.orderId === buyResult.orderId);
  let baseFeeDeducted = 0;
  let entryFeeUsdt = 0;
  let entryFeeAsset = "USDT";
  for (const t of buyTrades) {
    entryFeeAsset = t.commissionAsset || entryFeeAsset;
    if (t.commissionAsset.toUpperCase() === filters.baseAsset.toUpperCase()) {
      baseFeeDeducted += t.commission;
      entryFeeUsdt += t.commission * (t.price || fillPrice);
    } else if (t.commissionAsset.toUpperCase() === "USDT") {
      entryFeeUsdt += t.commission;
    } else {
      entryFeeUsdt += investedUsdt * account.takerFeeRate;
    }
  }
  const sellableQty = roundToStep(Math.max(0, buyResult.executedQty - baseFeeDeducted), filters.stepSize);
  const now = Date.now();

  let ocoOrderListId = -1;
  let slOrderId: string | undefined;
  let tpOrderId: string | undefined;
  let slVerified = false;
  let tpVerified = false;
  let protectionError: string | undefined;

  // Place native Binance Spot OCO protective SELL (LIMIT_MAKER TP + STOP_LOSS_LIMIT SL)
  try {
    const tpStr = formatToStep(plan.takeProfit, filters.tickSize);
    const slStopStr = formatToStep(plan.stopLoss, filters.tickSize);
    const slLimitRaw = plan.stopLoss * 0.997; // 0.3% below trigger to improve fill reliability
    const slLimitStr = formatToStep(slLimitRaw, filters.tickSize);

    const oco = await client.placeSpotOcoSellOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
      symbol,
      quantity: formatToStep(sellableQty, filters.stepSize),
      takeProfitPrice: tpStr,
      stopPrice: slStopStr,
      stopLimitPrice: slLimitStr,
      listClientOrderId: `NMMG_OCO_${now.toString(36)}`,
    });
    ocoOrderListId = oco.orderListId;
    slOrderId = oco.slOrderId;
    tpOrderId = oco.tpOrderId;

    // Verify protection is genuinely open on Binance before reporting verified
    const openOrders = await client.getSpotOpenOrders(creds.apiKey, creds.apiSecret, "MAINNET", symbol).catch(() => []);
    slVerified = openOrders.some((o) => o.type.includes("STOP_LOSS"));
    tpVerified = openOrders.some((o) => o.type.includes("LIMIT_MAKER") || o.type === "LIMIT");
  } catch (ocoErr) {
    protectionError = ocoErr instanceof Error ? ocoErr.message : "OCO protective order failed.";
    // Emergency single STOP_LOSS_LIMIT fallback
    try {
      const slStopStr = formatToStep(plan.stopLoss, filters.tickSize);
      const slLimitStr = formatToStep(plan.stopLoss * 0.997, filters.tickSize);
      const slOnly = await client.placeSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
        symbol,
        side: "SELL",
        type: "STOP_LOSS_LIMIT",
        quantity: Number(formatToStep(sellableQty, filters.stepSize)),
        stopPrice: Number(slStopStr),
        price: Number(slLimitStr),
        timeInForce: "GTC",
      });
      slOrderId = slOnly.orderId;
      const openOrders = await client.getSpotOpenOrders(creds.apiKey, creds.apiSecret, "MAINNET", symbol).catch(() => []);
      slVerified = openOrders.some((o) => o.orderId === slOnly.orderId || o.type.includes("STOP_LOSS"));
    } catch (slErr) {
      protectionError = `${protectionError} | SL fallback failed: ${slErr instanceof Error ? slErr.message : "error"}`;
      // Fail-safe (C3): never sit on an unprotected Spot position with only
      // an alert — emergency market-sell the filled quantity immediately.
      try {
        const emergencySell = await client.placeSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
          symbol,
          side: "SELL",
          type: "MARKET",
          quantity: Number(formatToStep(sellableQty, filters.stepSize)),
          newClientOrderId: `NMMG_EMG_${now.toString(36)}`,
        });
        const emergencyState = appendAudit(
          { ...state, activePosition: null },
          "PROTECTION_FAILED_EMERGENCY_CLOSED",
          symbol,
          "CLOSED",
          `OCO and SL protection failed; position emergency-sold (order ${emergencySell.orderId}). ${protectionError}`,
          emergencySell.orderId
        );
        await vault.saveMicroGrowthState(uid, emergencyState);
        throw new Error(
          `CRITICAL: Micro Growth protection failed for ${symbol}; position emergency-closed via MARKET SELL (order ${emergencySell.orderId}).`
        );
      } catch (emergencyErr) {
        if (emergencyErr instanceof Error && emergencyErr.message.startsWith("CRITICAL: Micro Growth protection failed")) {
          throw emergencyErr;
        }
        protectionError = `${protectionError} | EMERGENCY SELL FAILED: ${emergencyErr instanceof Error ? emergencyErr.message : "error"} — UNPROTECTED, manual intervention required.`;
      }
    }
  }

  const position: MicroGrowthPosition = {
    id: makeId("mgp"),
    symbol,
    baseAsset: filters.baseAsset,
    orderStatus: slVerified && tpVerified ? "PROTECTED" : slVerified ? "OPEN" : "UNPROTECTED_ALERT",
    buyOrderId: buyResult.orderId,
    clientOrderId: cid,
    entryPrice: fillPrice,
    lastPrice: fillPrice,
    quantity: sellableQty,
    investedUsdt,
    entryFeeUsdt,
    entryFeeAsset,
    stopLoss: plan.stopLoss,
    takeProfit: plan.takeProfit,
    expectedGrossProfitUsdt: plan.expectedGrossProfitUsdt,
    expectedFeesUsdt: plan.entryFeeUsdt + plan.exitFeeUsdt,
    expectedNetProfitUsdt: plan.expectedNetProfitUsdt,
    netRewardRisk: plan.netRewardRisk,
    ocoOrderListId,
    slOrderId,
    tpOrderId,
    slVerified,
    tpVerified,
    protectionError,
    unrealizedPnlUsdt: 0,
    openedAtMs: now,
    entryReason: input.entryReason || "1H bullish + 15M EMA/RSI/MACD/ATR/Volume confirmation",
    environment: "MAINNET",
    lastSyncedAtMs: now,
  };

  state = {
    ...state,
    activePosition: position,
    entryTimestampsMs: [...state.entryTimestampsMs, now].slice(-50),
  };
  state = appendNotif(
    state,
    "BUY_CONFIRMED",
    symbol,
    `Micro Growth • Spot BUY Confirmed (${symbol})`,
    `Qty ${sellableQty} @ $${fillPrice.toFixed(6)} • Invested $${investedUsdt.toFixed(2)} • Order #${buyResult.orderId}`
  );
  if (slVerified && tpVerified) {
    state = appendNotif(
      state,
      "PROTECTION_PLACED",
      symbol,
      `Micro Growth • OCO SL/TP Verified (${symbol})`,
      `SL $${plan.stopLoss} • TP $${plan.takeProfit} • List #${ocoOrderListId}`
    );
  } else {
    state = appendNotif(
      state,
      "PROTECTION_FAILED",
      symbol,
      `Micro Growth • Protection Alert (${symbol})`,
      `SL=${slVerified ? "VERIFIED" : "MISSING"} TP=${tpVerified ? "VERIFIED" : "MISSING"} • ${protectionError || "Check Binance immediately."}`
    );
  }
  state = appendAudit(
    state,
    "SPOT_BUY_OPENED",
    symbol,
    position.orderStatus,
    `Qty=${sellableQty} @ ${fillPrice} | SL=${plan.stopLoss} (${slVerified}) TP=${plan.takeProfit} (${tpVerified}) | expNet=$${plan.expectedNetProfitUsdt.toFixed(4)}`,
    buyResult.orderId
  );

  const saved = await vault.saveMicroGrowthState(uid, state);
  return { position, state: buildStateWithStats(saved) };
}

export async function closeMicroGrowthSpotPosition(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient,
  reason: string = "Manual Close"
): Promise<{ closedTrade: MicroGrowthClosedTrade; state: StoredMicroGrowthState & { stats: MicroGrowthStats } }> {
  const creds = await vault.getCredentials(uid);
  if (!creds || creds.environment !== "MAINNET") {
    throw new Error("Binance MAINNET Spot API credentials required.");
  }
  let state = await vault.getMicroGrowthState(uid);
  const pos = state.activePosition;
  if (!pos) throw new Error("No active Micro Growth Spot position.");

  // Cancel existing OCO or individual SL/TP orders first to free locked base asset
  if (pos.ocoOrderListId > 0) {
    await client.cancelSpotOrderList(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, pos.ocoOrderListId).catch(() => null);
  } else {
    if (pos.slOrderId) await client.cancelSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, pos.slOrderId).catch(() => null);
    if (pos.tpOrderId) await client.cancelSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, pos.tpOrderId).catch(() => null);
  }

  const [spotAcc, filtersList, book] = await Promise.all([
    client.getSpotAccount(creds.apiKey, creds.apiSecret, "MAINNET"),
    client.getSpotExchangeInfo([pos.symbol], "MAINNET"),
    client.getSpotBookTicker(pos.symbol, "MAINNET"),
  ]);
  const filters = filtersList.find((f) => f.symbol === pos.symbol);
  const bal = spotAcc.balances.find((b) => b.asset.toUpperCase() === pos.baseAsset.toUpperCase());
  const freeQty = bal ? bal.free : pos.quantity;
  const sellQty = filters ? roundToStep(Math.min(freeQty, pos.quantity > 0 ? pos.quantity : freeQty), filters.stepSize) : freeQty;
  if (sellQty <= 0) throw new Error(`No free ${pos.baseAsset} balance available to sell.`);

  const sellRes = await client.placeSpotOrder(creds.apiKey, creds.apiSecret, "MAINNET", {
    symbol: pos.symbol,
    side: "SELL",
    type: "MARKET",
    quantity: sellQty,
    newClientOrderId: `NMMG_CLS_${Date.now().toString(36)}`,
  });

  const closedTrade = await finalizeClosedSpotTrade(
    creds,
    client,
    pos,
    sellRes.orderId,
    sellRes.executedQty > 0 ? sellRes.executedQty : sellQty,
    sellRes.cummulativeQuoteQty > 0 ? sellRes.cummulativeQuoteQty : sellQty * (book.bidPrice || pos.lastPrice),
    reason
  );

  state = applyClosedTradeToState(state, closedTrade, "TRADE_CLOSED");
  const saved = await vault.saveMicroGrowthState(uid, state);
  return { closedTrade, state: buildStateWithStats(saved) };
}

async function finalizeClosedSpotTrade(
  creds: { apiKey: string; apiSecret: string; environment: "MAINNET" | "TESTNET" },
  client: BinanceFuturesClient,
  pos: MicroGrowthPosition,
  sellOrderId: string,
  executedQty: number,
  exitNotionalUsdt: number,
  exitReason: string
): Promise<MicroGrowthClosedTrade> {
  const now = Date.now();
  const exitPrice = executedQty > 0 ? exitNotionalUsdt / executedQty : pos.lastPrice;
  const trades = await client.getSpotMyTrades(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, 40).catch(() => []);
  const sellTrades = trades.filter((t) => t.orderId === sellOrderId);
  let exitFeeUsdt = 0;
  let feeExact = sellTrades.length > 0;
  for (const t of sellTrades) {
    if (t.commissionAsset.toUpperCase() === "USDT") {
      exitFeeUsdt += t.commission;
    } else if (t.commissionAsset.toUpperCase() === pos.baseAsset.toUpperCase()) {
      exitFeeUsdt += t.commission * (t.price || exitPrice);
    } else {
      feeExact = false;
      exitFeeUsdt += t.quoteQty * 0.001;
    }
  }
  if (sellTrades.length === 0) {
    exitFeeUsdt = exitNotionalUsdt * 0.001;
  }
  const totalFeesUsdt = pos.entryFeeUsdt + exitFeeUsdt;
  const grossPnlUsdt = exitNotionalUsdt - pos.investedUsdt;
  const entryFeeInBase = pos.entryFeeAsset.toUpperCase() === pos.baseAsset.toUpperCase();
  const netRealizedPnlUsdt = grossPnlUsdt - exitFeeUsdt - (entryFeeInBase ? 0 : pos.entryFeeUsdt);
  const pnlPct = pos.investedUsdt > 0 ? (netRealizedPnlUsdt / pos.investedUsdt) * 100 : 0;
  const result: MicroGrowthClosedTrade["result"] =
    netRealizedPnlUsdt > 0.00001 ? "WIN" : netRealizedPnlUsdt < -0.00001 ? "LOSS" : "BREAK_EVEN";

  return {
    id: pos.id,
    symbol: pos.symbol,
    result,
    entryPrice: pos.entryPrice,
    exitPrice,
    quantity: executedQty,
    investedUsdt: pos.investedUsdt,
    exitNotionalUsdt,
    grossPnlUsdt,
    tradingFeesUsdt: totalFeesUsdt,
    feeSource: feeExact ? "BINANCE_EXACT" : "ESTIMATED_SPOT",
    netRealizedPnlUsdt,
    pnlPct,
    durationMs: Math.max(0, now - pos.openedAtMs),
    openedAtMs: pos.openedAtMs,
    closedAtMs: now,
    entryReason: pos.entryReason,
    exitReason,
    buyOrderId: pos.buyOrderId,
    sellOrderId,
    ocoOrderListId: pos.ocoOrderListId,
    environment: "MAINNET",
  };
}

function applyClosedTradeToState(
  state: StoredMicroGrowthState,
  trade: MicroGrowthClosedTrade,
  eventType: MicroGrowthNotification["eventType"]
): StoredMicroGrowthState {
  const closedTrades = [trade, ...state.closedTrades].slice(0, 200);
  let next: StoredMicroGrowthState = {
    ...state,
    activePosition: null,
    closedTrades,
  };
  const sign = trade.netRealizedPnlUsdt >= 0 ? "+" : "";
  next = appendNotif(
    next,
    eventType,
    trade.symbol,
    `Micro Growth • ${trade.result} ${trade.symbol} (${sign}$${trade.netRealizedPnlUsdt.toFixed(4)})`,
    `${trade.exitReason} • Entry $${trade.entryPrice.toFixed(6)} → Exit $${trade.exitPrice.toFixed(6)} • Fees $${trade.tradingFeesUsdt.toFixed(4)}`
  );
  next = appendAudit(
    next,
    "SPOT_TRADE_CLOSED",
    trade.symbol,
    trade.result,
    `${trade.exitReason} | net=${sign}${trade.netRealizedPnlUsdt.toFixed(4)} fees=${trade.tradingFeesUsdt.toFixed(4)}`,
    trade.sellOrderId
  );

  const stats = computeMicroGrowthStats(closedTrades, next.entryTimestampsMs, next.config);
  if (stats.dailyTargetReached) {
    next = appendNotif(
      next,
      "DAILY_TARGET_REACHED",
      trade.symbol,
      "Micro Growth • Daily Profit Target Reached",
      `Today's net realized PnL is +$${stats.todayRealizedNetPnlUsdt.toFixed(4)} (target $${next.config.dailyProfitTargetMinUsdt.toFixed(2)}). Pausing new entries.`
    );
  } else if (stats.dailyLossLimitReached) {
    next = appendNotif(
      next,
      "DAILY_LOSS_LIMIT_REACHED",
      trade.symbol,
      "Micro Growth • Daily Loss Limit Reached",
      `Today's net realized PnL is $${stats.todayRealizedNetPnlUsdt.toFixed(4)} (limit -$${next.config.dailyMaxLossUsdt.toFixed(2)}). Trading halted.`
    );
  }
  return next;
}

export async function syncMicroGrowthWithBinance(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<StoredMicroGrowthState & { stats: MicroGrowthStats }> {
  let state = await vault.getMicroGrowthState(uid);
  const pos = state.activePosition;
  if (!pos) return buildStateWithStats(state);

  const creds = await vault.getCredentials(uid);
  if (!creds || creds.environment !== "MAINNET") {
    return buildStateWithStats(state);
  }

  const [spotAcc, openOrders, book] = await Promise.all([
    client.getSpotAccount(creds.apiKey, creds.apiSecret, "MAINNET"),
    client.getSpotOpenOrders(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol).catch(() => []),
    client.getSpotBookTicker(pos.symbol, "MAINNET").catch(() => null),
  ]);

  const bal = spotAcc.balances.find((b) => b.asset.toUpperCase() === pos.baseAsset.toUpperCase());
  const heldQty = bal ? bal.free + bal.locked : 0;
  const markPrice = book && book.bidPrice > 0 ? book.bidPrice : pos.lastPrice;

  // Position closed on Binance (SL or TP triggered or sold manually)
  if (heldQty <= pos.quantity * 0.05 || (heldQty * markPrice < 0.5 && openOrders.length === 0)) {
    const trades = await client.getSpotMyTrades(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, 40).catch(() => []);
    const sellTrades = trades.filter((t) => !t.isBuyer && t.time >= pos.openedAtMs);
    const totalSellQty = sellTrades.reduce((a, b) => a + b.qty, 0);
    const totalSellQuote = sellTrades.reduce((a, b) => a + b.quoteQty, 0);
    const sellOrderId = sellTrades[sellTrades.length - 1]?.orderId || "OCO_FILLED";
    const avgExit = totalSellQty > 0 ? totalSellQuote / totalSellQty : markPrice;
    const hitTp = avgExit >= pos.takeProfit * 0.995;
    const hitSl = avgExit <= pos.stopLoss * 1.005;
    const reason = hitTp ? "Take Profit (OCO) Triggered" : hitSl ? "Stop Loss (OCO) Triggered" : "Closed on Binance Spot";
    const eventType: MicroGrowthNotification["eventType"] = hitTp
      ? "TP_TRIGGERED"
      : hitSl
      ? "SL_TRIGGERED"
      : "TRADE_CLOSED";

    const trade = await finalizeClosedSpotTrade(
      creds,
      client,
      pos,
      sellOrderId,
      totalSellQty > 0 ? totalSellQty : pos.quantity,
      totalSellQuote > 0 ? totalSellQuote : pos.quantity * avgExit,
      reason
    );
    state = applyClosedTradeToState(state, trade, eventType);
    const saved = await vault.saveMicroGrowthState(uid, state);
    return buildStateWithStats(saved);
  }

  const slVerified = openOrders.some((o) => o.type.includes("STOP_LOSS"));
  const tpVerified = openOrders.some((o) => o.type.includes("LIMIT_MAKER") || o.type === "LIMIT");
  const updatedPos: MicroGrowthPosition = {
    ...pos,
    lastPrice: markPrice,
    slVerified,
    tpVerified,
    orderStatus: slVerified && tpVerified ? "PROTECTED" : slVerified ? "OPEN" : "UNPROTECTED_ALERT",
    unrealizedPnlUsdt: heldQty * markPrice - pos.investedUsdt,
    lastSyncedAtMs: Date.now(),
  };
  const saved = await vault.saveMicroGrowthState(uid, { ...state, activePosition: updatedPos });
  return buildStateWithStats(saved);
}

export async function monitorMicroGrowthForUser(
  uid: string,
  vault: FreePlanStorageVault,
  client: BinanceFuturesClient
): Promise<void> {
  const st = await vault.getMicroGrowthState(uid);
  if (!st.activePosition) return;
  await syncMicroGrowthWithBinance(uid, vault, client);
}
