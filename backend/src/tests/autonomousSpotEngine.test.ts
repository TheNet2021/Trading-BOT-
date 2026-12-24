import assert from "node:assert/strict";
import test from "node:test";
import {
  computeAutonomousSpotStats,
  emergencyStopAutonomousSpotEngine,
  evaluateAutonomousRiskPlan,
  recoverAutonomousSpotEngine,
  stopAutonomousSpotEngine,
  tickAutonomousSpotEngine,
} from "../autonomousSpotEngine";
import { BinanceApiError, BinanceFuturesClient } from "../binanceClient";
import { FreePlanStorageVault } from "../storageVault";
import { WorkerEnv } from "../types";

function makeEnv(): WorkerEnv {
  return {
    CREDENTIAL_ENCRYPTION_KEY: "test_master_key_32_bytes_minimum_ok!",
    WORKER_ACCESS_TOKEN: "test_token",
    FIREBASE_PROJECT_ID: "test-proj",
  } as WorkerEnv;
}

function makeBullishCandles(count: number, start: number, step: number) {
  return Array.from({ length: count }, (_, i) => {
    const close = start + i * step;
    const prev = i === 0 ? start - step * 0.5 : start + (i - 1) * step;
    return {
      openTime: 1_700_000_000_000 + i * 900_000,
      open: prev,
      high: close + step * 1.4,
      low: prev - step * 0.3,
      close,
      volume: i >= count - 3 ? 2000 : 1000,
    };
  });
}

function createFakeSpotClient(opts?: {
  usdtFree?: number;
  minNotional?: number;
  buyOrderStatus?: string;
  buyExecutedQty?: number;
  buyQuoteQty?: number;
  buySubmitError?: Error;
  openOrdersAfterOco?: Array<any>;
  sellTrades?: Array<any>;
  cancelCalledRef?: { count: number };
  buyPostCountRef?: { count: number };
  sellPostCountRef?: { count: number };
  rateLimitOnTick?: boolean;
  initialHeldBase?: number;
}) {
  const usdtFree = opts?.usdtFree ?? 100;
  const minNotional = opts?.minNotional ?? 1.0;
  const buyStatus = opts?.buyOrderStatus ?? "FILLED";
  const buyExecutedQty = opts?.buyExecutedQty ?? 1.0;
  const buyQuoteQty = opts?.buyQuoteQty ?? 10.0;
  let heldBase = opts?.initialHeldBase ?? 0;
  let openOrders: Array<any> = [];
  let myTrades: Array<any> = [];
  let lastBuyOrderId = "1001";
  let lastSellOrderId = "2002";

  const real = new BinanceFuturesClient();
  const fake: any = {
    roundStep: (v: number, s: number) => real.roundStep(v, s),
    formatStep: (v: number, s: number) => real.formatStep(v, s),
    getSpotAccount: async () => ({
      makerCommission: 10,
      takerCommission: 10,
      canTrade: true,
      canWithdraw: false,
      balances: [
        { asset: "USDT", free: Math.max(0, usdtFree - heldBase * 10), locked: 0 },
        { asset: "SOL", free: heldBase, locked: 0 },
      ],
    }),
    getSpotApiRestrictions: async () => ({ withdrawalsDisabled: true, spotTradingEnabled: true }),
    getSpot24hTickers: async () => {
      if (opts?.rateLimitOnTick) {
        throw new BinanceApiError({
          message: "Too many requests",
          httpStatus: 429,
          binanceCode: -1003,
          component: "BINANCE_RATE_LIMIT",
        });
      }
      return [{ symbol: "SOLUSDT", lastPrice: 10, quoteVolume: 50_000_000, priceChangePercent: 3.5 }];
    },
    getSpotExchangeInfo: async () => [
      {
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
        minNotional,
      },
    ],
    getSpotBookTicker: async () => ({ symbol: "SOLUSDT", bidPrice: 9.99, askPrice: 10.0, bidQty: 100, askQty: 100 }),
    getSpotKlines: async (_sym: string, interval: string) =>
      makeBullishCandles(interval === "1h" ? 60 : 90, 8.0, 0.03),
    placeSpotOrder: async (_k: string, _s: string, _e: string, ord: any) => {
      if (ord.side === "BUY") {
        if (opts?.buyPostCountRef) opts.buyPostCountRef.count++;
        if (opts?.buySubmitError) throw opts.buySubmitError;
        heldBase = buyExecutedQty;
        myTrades = [
          ...myTrades,
          {
            id: "t1",
            orderId: lastBuyOrderId,
            symbol: "SOLUSDT",
            price: buyQuoteQty / Math.max(0.0001, buyExecutedQty),
            qty: buyExecutedQty,
            quoteQty: buyQuoteQty,
            commission: buyExecutedQty * 0.001,
            commissionAsset: "SOL",
            isBuyer: true,
            time: Date.now(),
          },
        ];
        return {
          symbol: "SOLUSDT",
          orderId: lastBuyOrderId,
          clientOrderId: ord.newClientOrderId,
          status: buyStatus,
          executedQty: buyExecutedQty,
          cummulativeQuoteQty: buyQuoteQty,
        };
      }
      // SELL
      if (opts?.sellPostCountRef) opts.sellPostCountRef.count++;
      const soldQty = ord.quantity || heldBase;
      const soldQuote = soldQty * 10.4;
      heldBase = 0;
      openOrders = [];
      myTrades = [
        ...myTrades,
        ...(opts?.sellTrades ?? [
          {
            id: "t2",
            orderId: lastSellOrderId,
            symbol: "SOLUSDT",
            price: 10.4,
            qty: soldQty,
            quoteQty: soldQuote,
            commission: soldQuote * 0.001,
            commissionAsset: "USDT",
            isBuyer: false,
            time: Date.now(),
          },
        ]),
      ];
      return {
        symbol: "SOLUSDT",
        orderId: lastSellOrderId,
        clientOrderId: ord.newClientOrderId,
        status: "FILLED",
        executedQty: soldQty,
        cummulativeQuoteQty: soldQuote,
      };
    },
    getSpotOrderById: async (_k: string, _s: string, _e: string, _sym: string, q: any) => {
      if (String(q.origClientOrderId || "").includes("NMAE_C") || q.orderId === lastSellOrderId) {
        return {
          symbol: "SOLUSDT",
          orderId: lastSellOrderId,
          clientOrderId: q.origClientOrderId || "sell",
          status: "FILLED",
          executedQty: myTrades.filter((t) => !t.isBuyer).reduce((a, b) => a + b.qty, 0) || buyExecutedQty,
          cummulativeQuoteQty: myTrades.filter((t) => !t.isBuyer).reduce((a, b) => a + b.quoteQty, 0) || buyExecutedQty * 10.4,
        };
      }
      return {
        symbol: "SOLUSDT",
        orderId: lastBuyOrderId,
        clientOrderId: q.origClientOrderId || "buy",
        status: buyStatus,
        executedQty: buyExecutedQty,
        cummulativeQuoteQty: buyQuoteQty,
      };
    },
    cancelSpotOrder: async () => {
      if (opts?.cancelCalledRef) opts.cancelCalledRef.count++;
      return { orderId: lastBuyOrderId, status: "CANCELED" };
    },
    cancelSpotOrderList: async () => {
      if (opts?.cancelCalledRef) opts.cancelCalledRef.count++;
      openOrders = [];
      return { orderListId: 777, listOrderStatus: "ALL_DONE" };
    },
    placeSpotOcoSellOrder: async () => {
      openOrders = opts?.openOrdersAfterOco ?? [
        { symbol: "SOLUSDT", orderId: "3001", orderListId: 777, side: "SELL", type: "STOP_LOSS_LIMIT", status: "NEW", price: 9.7, stopPrice: 9.72, origQty: buyExecutedQty },
        { symbol: "SOLUSDT", orderId: "3002", orderListId: 777, side: "SELL", type: "LIMIT_MAKER", status: "NEW", price: 10.8, stopPrice: 0, origQty: buyExecutedQty },
      ];
      return { orderListId: 777, symbol: "SOLUSDT", listOrderStatus: "EXECUTING", slOrderId: "3001", tpOrderId: "3002" };
    },
    getSpotOpenOrders: async () => openOrders,
    getSpotMyTrades: async () => myTrades,
    setExternalClosed: () => {
      heldBase = 0;
      openOrders = [];
      myTrades = [
        ...myTrades,
        {
          id: "t_tp",
          orderId: "3002",
          symbol: "SOLUSDT",
          price: 10.8,
          qty: buyExecutedQty * 0.999,
          quoteQty: buyExecutedQty * 0.999 * 10.8,
          commission: 0.01,
          commissionAsset: "USDT",
          isBuyer: false,
          time: Date.now() + 1000,
        },
      ];
    },
  };
  return fake as BinanceFuturesClient;
}

test("Autonomous risk plan blocks MIN_NOTIONAL violation and enforces global single-position guard", () => {
  const real = new BinanceFuturesClient();
  const cfg = {
    maxAllocationPct: 0.9,
    riskPerTradePct: 0.02,
    dailyMaxLossUsdt: 0.5,
    maxTradesPerDay: 3,
    minNetRewardRisk: 1.5,
    maxSpreadPct: 0.25,
    minQuoteVolume24h: 1_000_000,
    cooldownSeconds: 0,
    symbolAllowlist: [],
    updatedAtMs: 0,
  };
  const stats = computeAutonomousSpotStats([], [], cfg);
  const filters = {
    symbol: "BTCUSDT",
    baseAsset: "BTC",
    quoteAsset: "USDT",
    status: "TRADING",
    minQty: 0.0001,
    maxQty: 100,
    stepSize: 0.0001,
    minPrice: 0.01,
    maxPrice: 1_000_000,
    tickSize: 0.01,
    minNotional: 5.0,
  };
  const account = {
    connected: true,
    environment: "MAINNET" as const,
    isMainnet: true,
    spotEnabled: true,
    withdrawalsDisabled: true,
    canTrade: true,
    availableUsdt: 4.5,
    lockedUsdt: 0,
    investedUsdt: 0,
    totalEquityUsdt: 4.5,
    reserveUsdt: 0.45,
    maxAllocationUsdt: 4.05,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    blockerReason: null,
    syncedAtMs: Date.now(),
  };

  const minNotionalPlan = evaluateAutonomousRiskPlan({
    symbol: "BTCUSDT",
    filters,
    bidPrice: 99.98,
    askPrice: 100,
    quoteVolume24h: 50_000_000,
    trend1hBullish: true,
    confirmations: ["1H", "15M", "RSI", "MACD"],
    rawStopLoss: 98.5,
    rawTakeProfit: 105,
    account,
    config: cfg,
    stats,
    hasActivePositionOrPending: false,
    lastClosedAtMs: 0,
    client: real,
  });
  assert.equal(minNotionalPlan.eligible, false);
  assert.match(minNotionalPlan.skipReason || "", /MIN_NOTIONAL/);

  const singlePosPlan = evaluateAutonomousRiskPlan({
    symbol: "BTCUSDT",
    filters: { ...filters, minNotional: 1.0 },
    bidPrice: 99.98,
    askPrice: 100,
    quoteVolume24h: 50_000_000,
    trend1hBullish: true,
    confirmations: ["1H", "15M", "RSI", "MACD"],
    rawStopLoss: 98.5,
    rawTakeProfit: 105,
    account: { ...account, availableUsdt: 100, totalEquityUsdt: 100, maxAllocationUsdt: 90 },
    config: cfg,
    stats,
    hasActivePositionOrPending: true,
    lastClosedAtMs: 0,
    client: real,
  });
  assert.equal(singlePosPlan.eligible, false);
  assert.match(singlePosPlan.skipReason || "", /single-position/i);
});

test("Full lifecycle: STOP protects open position without new entries; EMERGENCY_STOP cancels & closes cleanly", async () => {
  const uid = "ae_test_lifecycle";
  const vault = new FreePlanStorageVault(makeEnv());
  await vault.saveEncryptedCredentials(uid, "testKey123456", "testSec123456", "MAINNET", 2, true, 100, 100);
  const cancelRef = { count: 0 };
  const buyPostRef = { count: 0 };
  const sellPostRef = { count: 0 };
  const client = createFakeSpotClient({
    usdtFree: 100,
    minNotional: 1.0,
    buyOrderStatus: "FILLED",
    buyExecutedQty: 0.5,
    buyQuoteQty: 5.0,
    initialHeldBase: 0.5,
    cancelCalledRef: cancelRef,
    buyPostCountRef: buyPostRef,
    sellPostCountRef: sellPostRef,
  });

  // Seed persisted state with active BUY_PENDING order to test crash recovery + protection + STOP + EMERGENCY_STOP
  const baseState = await vault.getAutonomousSpotState(uid);
  await vault.saveAutonomousSpotState(uid, {
    ...baseState,
    controlMode: "RUNNING",
    lifecycleState: "BUY_PENDING",
    pendingOrder: {
      executionId: "ae_exec_001",
      clientOrderId: "NMAE_ae_exec_001",
      binanceOrderId: "1001",
      symbol: "SOLUSDT",
      baseAsset: "SOL",
      side: "BUY",
      type: "MARKET",
      requestedQty: 0.5,
      requestedQuoteUsdt: 5.0,
      executedQty: 0,
      cummulativeQuoteQty: 0,
      stopLoss: 9.7,
      takeProfit: 10.8,
      minNotional: 1.0,
      tickSize: 0.01,
      stepSize: 0.01,
      status: "SUBMITTING",
      reason: "Test crash recovery",
      attempts: 1,
      createdAtMs: Date.now() - 5_000,
      updatedAtMs: Date.now() - 5_000,
    },
  });

  // Simulate post-restart tick -> verifies order on Binance -> POSITION_OPEN -> PROTECTION_VERIFICATION -> POSITION_MONITORING
  const afterRecovery = await tickAutonomousSpotEngine(uid, vault, client);
  assert.equal(buyPostRef.count, 0, "Recovery must NOT re-submit duplicate BUY");
  assert.equal(afterRecovery.lifecycleState, "POSITION_MONITORING");
  assert.equal(afterRecovery.activePosition?.slVerified, true);
  assert.equal(afterRecovery.activePosition?.tpVerified, true);
  assert.ok(afterRecovery.processedExecutionIds.includes("ae_exec_001"));

  // STOP must keep existing position protected and monitored
  const stopped = await stopAutonomousSpotEngine(uid, vault);
  assert.equal(stopped.controlMode, "STOPPED");
  assert.ok(stopped.activePosition);
  const monitoredWhileStopped = await tickAutonomousSpotEngine(uid, vault, client);
  assert.equal(monitoredWhileStopped.lifecycleState, "POSITION_MONITORING");
  assert.equal(buyPostRef.count, 0);

  // EMERGENCY_STOP cancels OCO, sells exposure, verifies fill, moves to CLOSED
  const emerged = await emergencyStopAutonomousSpotEngine(uid, vault, client);
  assert.equal(emerged.controlMode, "EMERGENCY_STOP");
  assert.equal(emerged.lifecycleState, "CLOSED");
  assert.equal(emerged.activePosition, null);
  assert.equal(cancelRef.count, 1);
  assert.equal(sellPostRef.count, 1);
  assert.equal(emerged.closedTrades.length, 1);
  assert.equal(emerged.closedTrades[0].feeSource, "BINANCE_EXACT");
});

test("Rate limit (HTTP 429 / -1003) triggers exponential backoff without corrupting state", async () => {
  const uid = "ae_test_ratelimit";
  const vault = new FreePlanStorageVault(makeEnv());
  await vault.saveEncryptedCredentials(uid, "testKey123456", "testSec123456", "MAINNET", 2, true, 100, 100);
  const st = await vault.getAutonomousSpotState(uid);
  await vault.saveAutonomousSpotState(uid, { ...st, controlMode: "RUNNING", lifecycleState: "IDLE" });

  const rlClient = createFakeSpotClient({ rateLimitOnTick: true });
  const after = await tickAutonomousSpotEngine(uid, vault, rlClient);
  assert.equal(after.consecutiveFailures, 1);
  assert.ok(after.backoffUntilMs > Date.now());
  assert.equal(after.activePosition, null);
  assert.equal(after.auditLog[0]?.action, "RATE_LIMIT_BACKOFF");
});

test("Recover handles zero-fill REJECTED buy cleanly without opening fake position", async () => {
  const uid = "ae_test_rejected";
  const vault = new FreePlanStorageVault(makeEnv());
  await vault.saveEncryptedCredentials(uid, "testKey123456", "testSec123456", "MAINNET", 2, true, 100, 100);
  const st = await vault.getAutonomousSpotState(uid);
  await vault.saveAutonomousSpotState(uid, {
    ...st,
    controlMode: "RUNNING",
    lifecycleState: "BUY_PENDING",
    pendingOrder: {
      executionId: "ae_rej_001",
      clientOrderId: "NMAE_ae_rej_001",
      binanceOrderId: "1001",
      symbol: "SOLUSDT",
      baseAsset: "SOL",
      side: "BUY",
      type: "MARKET",
      requestedQty: 0.5,
      requestedQuoteUsdt: 5.0,
      executedQty: 0,
      cummulativeQuoteQty: 0,
      stopLoss: 9.7,
      takeProfit: 10.8,
      minNotional: 1.0,
      tickSize: 0.01,
      stepSize: 0.01,
      status: "SUBMITTING",
      reason: "Test rejected buy",
      attempts: 1,
      createdAtMs: Date.now(),
      updatedAtMs: Date.now(),
    },
  });

  const rejectedClient = createFakeSpotClient({ buyOrderStatus: "REJECTED", buyExecutedQty: 0, buyQuoteQty: 0 });
  const recovered = await recoverAutonomousSpotEngine(uid, vault, rejectedClient);
  assert.equal(recovered.lifecycleState, "IDLE");
  assert.equal(recovered.pendingOrder, null);
  assert.equal(recovered.activePosition, null);
});
