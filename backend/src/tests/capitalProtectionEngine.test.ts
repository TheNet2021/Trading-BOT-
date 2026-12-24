import assert from "node:assert/strict";
import test from "node:test";
import { BinanceFuturesClient } from "../binanceClient";
import {
  computeDailySnapshot,
  evaluateCapitalProtectionSizing,
  executeProtectedSpotOrder,
  floorToStep,
  reconcileCapitalProtectionWithBinance,
  roundToTick,
} from "../capitalProtectionEngine";
import { FreePlanStorageVault } from "../storageVault";
import { MicroGrowthSymbolFilters, StoredCapitalProtectionState } from "../types";

const NOW = Date.UTC(2026, 11, 24, 14, 0, 0);

const SOL_FILTERS: MicroGrowthSymbolFilters = {
  symbol: "SOLUSDT",
  baseAsset: "SOL",
  quoteAsset: "USDT",
  status: "TRADING",
  minQty: 0.01,
  maxQty: 10000,
  stepSize: 0.01,
  minPrice: 0.01,
  maxPrice: 10000,
  tickSize: 0.01,
  minNotional: 5,
};

function makeState(overrides?: Partial<StoredCapitalProtectionState>): StoredCapitalProtectionState {
  return {
    config: {
      targetRiskPct: 0.01,
      maxRiskCeilingPct: 0.02,
      dailyLossLimitPct: 0.02,
      dailyLossAbsoluteCapUsdt: 0.09,
      absoluteDailyLossCapEnabled: true,
      maxOpenPositions: 1,
      maxEntriesPerDay: 2,
      minNetRewardRisk: 1.5,
      maxSpreadPct: 0.25,
      slippageRatePerSide: 0.0005,
      cashReservePct: 0.05,
      autoReduceUnprotectedExposure: true,
      updatedAtMs: 0,
    },
    dailyEquityUtcDay: "2026-12-24",
    dailyStartingEquityUsdt: 4.5,
    activePosition: null,
    closedTrades: [],
    entryTimestampsMs: [],
    alerts: [],
    lastEvaluation: null,
    lastReconciliation: null,
    lastUpdatedAtMs: 0,
    ...(overrides || {}),
  };
}

test("Returns explicit INSUFFICIENT_CAPITAL on $4.50 balance instead of increasing risk past 2%", () => {
  const res = evaluateCapitalProtectionSizing({
    symbol: "SOLUSDT",
    filters: SOL_FILTERS,
    bidPrice: 100.0,
    askPrice: 100.05,
    proposedStopLoss: 96.0, // 4% stop -> max 2% risk ($0.09) allows only ~$2.05 notional < $5 MIN_NOTIONAL
    proposedTakeProfit: 112.0,
    accountEquityUsdt: 4.5,
    availableUsdt: 4.5,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    spotEnabled: true,
    withdrawalsDisabled: true,
    isMainnet: true,
    state: makeState(),
    nowMs: NOW,
  });

  assert.equal(res.approved, false);
  assert.equal(res.decisionCode, "INSUFFICIENT_CAPITAL");
  assert.ok(res.shortfallForMinNotionalUsdt > 0);
  assert.ok(res.reservedFeeUsdt > 0);
  assert.ok(res.reservedCashUsdt > 0);
  assert.ok(res.maxRiskCeilingUsdt <= 0.0901);
  assert.match(res.reason, /INSUFFICIENT_CAPITAL/);
  assert.equal(floorToStep(0.3, 0.1), 0.3);
  assert.equal(roundToTick(12.346, 0.01), 12.35);
});

test("Blocks leverage >1x, withdrawals enabled, daily loss limit ($0.09), 2 entries/day, and 1 open position", () => {
  const levBlocked = evaluateCapitalProtectionSizing({
    symbol: "SOLUSDT",
    filters: SOL_FILTERS,
    bidPrice: 10.0,
    askPrice: 10.01,
    proposedStopLoss: 9.8,
    proposedTakeProfit: 10.6,
    accountEquityUsdt: 100,
    availableUsdt: 100,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    spotEnabled: true,
    withdrawalsDisabled: true,
    isMainnet: true,
    requestedLeverage: 3,
    state: makeState({ dailyStartingEquityUsdt: 100 }),
    nowMs: NOW,
  });
  assert.equal(levBlocked.decisionCode, "LEVERAGE_BLOCKED");

  const wdBlocked = evaluateCapitalProtectionSizing({
    symbol: "SOLUSDT",
    filters: SOL_FILTERS,
    bidPrice: 10.0,
    askPrice: 10.01,
    proposedStopLoss: 9.8,
    proposedTakeProfit: 10.6,
    accountEquityUsdt: 100,
    availableUsdt: 100,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    spotEnabled: true,
    withdrawalsDisabled: false,
    isMainnet: true,
    state: makeState({ dailyStartingEquityUsdt: 100 }),
    nowMs: NOW,
  });
  assert.equal(wdBlocked.decisionCode, "WITHDRAWALS_ENABLED_BLOCK");

  const lossHaltedState = makeState({
    closedTrades: [
      {
        executionId: "t1",
        symbol: "SOLUSDT",
        entryPrice: 10,
        exitPrice: 9.8,
        quantity: 0.45,
        grossPnlUsdt: -0.09,
        tradingFeesUsdt: 0.009,
        feeSource: "BINANCE_EXACT",
        netRealizedPnlUsdt: -0.099,
        exitReason: "SL",
        openedAtMs: NOW - 60_000,
        closedAtMs: NOW - 10_000,
        buyOrderId: "b1",
        sellOrderId: "s1",
      },
    ],
  });
  const dailySnap = computeDailySnapshot(lossHaltedState, 4.4, NOW);
  assert.equal(dailySnap.effectiveDailyLossLimitUsdt, 0.09);
  assert.equal(dailySnap.dailyLossLimitReached, true);

  const lossBlocked = evaluateCapitalProtectionSizing({
    symbol: "SOLUSDT",
    filters: SOL_FILTERS,
    bidPrice: 10.0,
    askPrice: 10.01,
    proposedStopLoss: 9.8,
    proposedTakeProfit: 10.6,
    accountEquityUsdt: 4.5,
    availableUsdt: 4.5,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    spotEnabled: true,
    withdrawalsDisabled: true,
    isMainnet: true,
    state: lossHaltedState,
    nowMs: NOW,
  });
  assert.equal(lossBlocked.decisionCode, "DAILY_LOSS_LIMIT_REACHED");

  const capBlocked = evaluateCapitalProtectionSizing({
    symbol: "SOLUSDT",
    filters: SOL_FILTERS,
    bidPrice: 10.0,
    askPrice: 10.01,
    proposedStopLoss: 9.8,
    proposedTakeProfit: 10.6,
    accountEquityUsdt: 100,
    availableUsdt: 100,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    spotEnabled: true,
    withdrawalsDisabled: true,
    isMainnet: true,
    state: makeState({ dailyStartingEquityUsdt: 100, entryTimestampsMs: [NOW - 5000, NOW - 2000] }),
    nowMs: NOW,
  });
  assert.equal(capBlocked.decisionCode, "DAILY_ENTRY_CAP_REACHED");
});

test("Rejects trades with insufficient net R:R after fees/spread/slippage", () => {
  const res = evaluateCapitalProtectionSizing({
    symbol: "SOLUSDT",
    filters: SOL_FILTERS,
    bidPrice: 10.0,
    askPrice: 10.01,
    proposedStopLoss: 9.85,
    proposedTakeProfit: 10.22, // gross ~1.4:1, net much lower after costs
    accountEquityUsdt: 100,
    availableUsdt: 100,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    spotEnabled: true,
    withdrawalsDisabled: true,
    isMainnet: true,
    state: makeState({ dailyStartingEquityUsdt: 100 }),
    nowMs: NOW,
  });
  assert.equal(res.approved, false);
  assert.equal(res.decisionCode, "INSUFFICIENT_REWARD_RISK");
  assert.ok(res.netRewardRiskRatio < 1.5);
  assert.ok(res.totalEstimatedCostUsdt > 0);
});

test("Handles partial fill, deducts base fee, and verifies OCO only after Binance openOrders confirms", async () => {
  const vault = new FreePlanStorageVault({});
  vault.getCredentials = async () => ({
    apiKey: "k",
    apiSecret: "s",
    environment: "MAINNET",
    source: "MEMORY_EPHEMERAL",
  });

  let ocoQtySent = "";
  let openOrders: any[] = [];
  const fakeClient = {
    getSpotAccount: async () => ({
      canTrade: true,
      makerCommission: 10,
      takerCommission: 10,
      balances: [
        { asset: "USDT", free: 200, locked: 0 },
        { asset: "SOL", free: 0, locked: 0 },
      ],
    }),
    getSpotApiRestrictions: async () => ({ withdrawalsDisabled: true, spotTradingEnabled: true }),
    getSpotExchangeInfo: async () => [SOL_FILTERS],
    getSpotBookTicker: async () => ({ symbol: "SOLUSDT", bidPrice: 10.0, askPrice: 10.01, bidQty: 100, askQty: 100 }),
    placeSpotOrder: async (_k: string, _s: string, _e: string, ord: any) => ({
      symbol: "SOLUSDT",
      orderId: "buy_1",
      orderListId: -1,
      clientOrderId: ord.newClientOrderId || "",
      price: 10.01,
      origQty: Number(ord.quantity),
      executedQty: 1.5, // PARTIAL FILL (less than requested!)
      cummulativeQuoteQty: 15.015,
      status: "PARTIALLY_FILLED",
      timeInForce: "",
      type: "MARKET",
      side: "BUY",
      stopPrice: 0,
      icebergQty: 0,
      time: NOW,
      updateTime: NOW,
      isWorking: false,
      origQuoteOrderQty: 0,
    }),
    getSpotOrderById: async () => ({
      symbol: "SOLUSDT",
      orderId: "buy_1",
      orderListId: -1,
      clientOrderId: "cp",
      price: 10.01,
      origQty: 5,
      executedQty: 1.5,
      cummulativeQuoteQty: 15.015,
      status: "PARTIALLY_FILLED",
    }),
    getSpotMyTrades: async () => [
      {
        id: "tr1",
        orderId: "buy_1",
        symbol: "SOLUSDT",
        price: 10.01,
        qty: 1.5,
        quoteQty: 15.015,
        commission: 0.01, // base-asset fee!
        commissionAsset: "SOL",
        isBuyer: true,
        time: NOW,
      },
    ],
    placeSpotOcoSellOrder: async (_k: string, _s: string, _e: string, ord: any) => {
      ocoQtySent = ord.quantity;
      const q = Number(ord.quantity);
      openOrders = [
        { symbol: "SOLUSDT", orderId: "sl_1", orderListId: 77, side: "SELL", type: "STOP_LOSS_LIMIT", status: "NEW", price: 9.75, stopPrice: 9.76, origQty: q, executedQty: 0 },
        { symbol: "SOLUSDT", orderId: "tp_1", orderListId: 77, side: "SELL", type: "LIMIT_MAKER", status: "NEW", price: 10.8, stopPrice: 0, origQty: q, executedQty: 0 },
      ];
      return { orderListId: 77, symbol: "SOLUSDT", listOrderStatus: "EXECUTING", slOrderId: "sl_1", tpOrderId: "tp_1" };
    },
    getSpotOpenOrders: async () => openOrders,
    cancelSpotOrderList: async () => ({ orderListId: 77, listOrderStatus: "ALL_DONE" }),
  } as unknown as BinanceFuturesClient;

  const { evaluation, state } = await executeProtectedSpotOrder(
    "u_cp_1",
    vault,
    fakeClient,
    { symbol: "SOLUSDT", stopLoss: 9.76, takeProfit: 10.8 },
    NOW
  );
  assert.equal(evaluation.approved, true);
  assert.equal(state.activePosition?.isPartialFill, true);
  // Filled 1.5 - 0.01 base fee = 1.49 sellable protected qty!
  assert.equal(ocoQtySent, "1.49");
  assert.equal(state.activePosition?.slVerified, true);
  assert.equal(state.activePosition?.tpVerified, true);
  assert.equal(state.activePosition?.protectionState, "ACTIVE_VERIFIED");
  assert.ok(state.alerts.some((a) => a.code === "PARTIAL_FILL_DETECTED"));
});

test("Detects missing protection during reconciliation, triggers safe MARKET SELL exposure reduction, and alerts user", async () => {
  const vault = new FreePlanStorageVault({});
  vault.getCredentials = async () => ({
    apiKey: "k",
    apiSecret: "s",
    environment: "MAINNET",
    source: "MEMORY_EPHEMERAL",
  });

  await vault.saveCapitalProtectionState(
    "u_cp_2",
    makeState({
      activePosition: {
        executionId: "cp_old",
        symbol: "SOLUSDT",
        baseAsset: "SOL",
        buyOrderId: "b_old",
        requestedBuyQty: 2,
        filledBuyQty: 2,
        sellableQty: 2,
        isPartialFill: false,
        entryPrice: 10,
        lastPrice: 9.95,
        investedUsdt: 20,
        entryFeeUsdt: 0.02,
        entryFeeAsset: "USDT",
        stopLoss: 9.75,
        takeProfit: 10.8,
        ocoOrderListId: 55,
        slOrderId: "sl_gone",
        tpOrderId: "tp_gone",
        slVerified: true,
        tpVerified: true,
        protectedQty: 2,
        protectionState: "ACTIVE_VERIFIED",
        protectionNote: "ok",
        openedAtMs: NOW - 60_000,
        lastVerifiedAtMs: NOW - 60_000,
        tickSize: 0.01,
        stepSize: 0.01,
        minNotional: 5,
        minQty: 0.01,
      },
    })
  );

  let marketSellTriggered = false;
  const fakeClient = {
    getSpotAccount: async () => ({
      canTrade: true,
      makerCommission: 10,
      takerCommission: 10,
      balances: [
        { asset: "USDT", free: 50, locked: 0 },
        { asset: "SOL", free: 2.0, locked: 0 }, // STILL HELD, NO OPEN ORDERS!
      ],
    }),
    getSpotOpenOrders: async () => [], // protection vanished!
    placeSpotOcoSellOrder: async () => {
      throw new Error("OCO rejected by exchange");
    },
    placeSpotOrder: async (_k: string, _s: string, _e: string, ord: any) => {
      if (ord.type === "STOP_LOSS_LIMIT") throw new Error("SL rejected too");
      if (ord.type === "MARKET" && ord.side === "SELL") {
        marketSellTriggered = true;
        return {
          symbol: "SOLUSDT",
          orderId: "sell_reduce_1",
          orderListId: -1,
          clientOrderId: ord.newClientOrderId || "",
          price: 9.94,
          origQty: 2,
          executedQty: 2,
          cummulativeQuoteQty: 19.88,
          status: "FILLED",
          timeInForce: "",
          type: "MARKET",
          side: "SELL",
          stopPrice: 0,
          icebergQty: 0,
          time: NOW,
          updateTime: NOW,
          isWorking: false,
          origQuoteOrderQty: 0,
        };
      }
      throw new Error("Unexpected order");
    },
    getSpotMyTrades: async () => [
      {
        id: "ts1",
        orderId: "sell_reduce_1",
        symbol: "SOLUSDT",
        price: 9.94,
        qty: 2,
        quoteQty: 19.88,
        commission: 0.01988,
        commissionAsset: "USDT",
        isBuyer: false,
        time: NOW,
      },
    ],
  } as unknown as BinanceFuturesClient;

  const { report, state } = await reconcileCapitalProtectionWithBinance("u_cp_2", vault, fakeClient, NOW);
  assert.equal(marketSellTriggered, true);
  assert.equal(report.status, "EXPOSURE_REDUCED");
  assert.equal(state.activePosition, null);
  assert.equal(state.closedTrades.length, 1);
  assert.equal(state.closedTrades[0].exitReason, "AUTO_EXPOSURE_REDUCTION_UNPROTECTED");
  assert.ok(state.alerts.some((a) => a.code === "PROTECTION_MISSING" && a.severity === "CRITICAL"));
  assert.ok(state.alerts.some((a) => a.code === "AUTO_EXPOSURE_REDUCTION" && a.severity === "CRITICAL"));
});
