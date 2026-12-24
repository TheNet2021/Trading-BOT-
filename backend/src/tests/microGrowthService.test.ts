import test from "node:test";
import assert from "node:assert/strict";
import { computeMicroGrowthStats, evaluateMicroGrowthTradePlan } from "../microGrowthService";
import { MicroGrowthConfig, MicroGrowthSymbolFilters } from "../types";

const BASE_CONFIG: MicroGrowthConfig = {
  maxAllocationPct: 0.9,
  targetRiskPct: 0.01,
  maxRiskPct: 0.02,
  dailyMaxLossUsdt: 0.09,
  dailyProfitTargetMinUsdt: 0.1,
  dailyProfitTargetMaxUsdt: 0.2,
  maxOpenPositions: 1,
  maxEntriesPerDay: 2,
  minNetRewardRisk: 1.5,
  autoTradeEnabled: false,
  notificationsEnabled: true,
  updatedAtMs: 0,
};

const FILTERS_MIN5: MicroGrowthSymbolFilters = {
  symbol: "SOLUSDT",
  baseAsset: "SOL",
  quoteAsset: "USDT",
  status: "TRADING",
  minQty: 0.001,
  maxQty: 10000,
  stepSize: 0.001,
  minPrice: 0.01,
  maxPrice: 100000,
  tickSize: 0.01,
  minNotional: 5.0,
};

const FILTERS_MIN1: MicroGrowthSymbolFilters = {
  ...FILTERS_MIN5,
  symbol: "DOGEUSDT",
  baseAsset: "DOGE",
  stepSize: 1,
  tickSize: 0.0001,
  minQty: 1,
  minNotional: 1.0,
};

test("skips $4.50 balance when Binance MIN_NOTIONAL is $5.00", () => {
  const stats = computeMicroGrowthStats([], [], BASE_CONFIG, 1_700_000_000_000);
  const plan = evaluateMicroGrowthTradePlan({
    totalEquityUsdt: 4.5,
    availableUsdt: 4.5,
    config: BASE_CONFIG,
    stats,
    hasActivePosition: false,
    bidPrice: 100.0,
    askPrice: 100.05,
    stopLoss: 98.5,
    takeProfit: 104.5,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    filters: FILTERS_MIN5,
  });
  assert.equal(plan.eligible, false);
  assert.match(plan.skipReason || "", /MIN_NOTIONAL/i);
});

test("approves valid low-minNotional trade within 90% alloc, 2% risk, and >= 1.5:1 NET R:R", () => {
  const stats = computeMicroGrowthStats([], [], BASE_CONFIG, 1_700_000_000_000);
  const plan = evaluateMicroGrowthTradePlan({
    totalEquityUsdt: 4.5,
    availableUsdt: 4.5,
    config: BASE_CONFIG,
    stats,
    hasActivePosition: false,
    bidPrice: 0.1,
    askPrice: 0.1001,
    stopLoss: 0.0975,
    takeProfit: 0.108,
    makerFeeRate: 0.001,
    takerFeeRate: 0.001,
    filters: FILTERS_MIN1,
  });
  assert.equal(plan.eligible, true, plan.skipReason || "expected eligible");
  assert.ok(plan.investedUsdt <= 4.5 * 0.9 + 1e-6);
  assert.ok(plan.expectedNetProfitUsdt > 0);
  assert.ok(plan.netRewardRisk >= 1.5);
  assert.ok(plan.expectedMaxLossUsdt <= 4.5 * 0.02 * 1.05);
});

test("halts after $0.09 daily loss, $0.10 daily profit target, or 2 entries/day", () => {
  const now = Date.UTC(2026, 11, 24, 12, 0, 0);
  const lossStats = computeMicroGrowthStats(
    [
      {
        id: "t1",
        symbol: "DOGEUSDT",
        result: "LOSS",
        entryPrice: 0.1,
        exitPrice: 0.095,
        quantity: 10,
        investedUsdt: 1.0,
        exitNotionalUsdt: 0.9,
        grossPnlUsdt: -0.1,
        tradingFeesUsdt: 0.002,
        feeSource: "BINANCE_EXACT",
        netRealizedPnlUsdt: -0.095,
        pnlPct: -9.5,
        durationMs: 60000,
        openedAtMs: now - 10000,
        closedAtMs: now - 1000,
        entryReason: "test",
        exitReason: "SL",
        buyOrderId: "1",
        sellOrderId: "2",
        ocoOrderListId: 10,
        environment: "MAINNET",
      },
    ],
    [now - 10000],
    BASE_CONFIG,
    now
  );
  assert.equal(lossStats.dailyLossLimitReached, true);

  const profitStats = computeMicroGrowthStats(
    [
      {
        id: "t2",
        symbol: "DOGEUSDT",
        result: "WIN",
        entryPrice: 0.1,
        exitPrice: 0.11,
        quantity: 12,
        investedUsdt: 1.2,
        exitNotionalUsdt: 1.32,
        grossPnlUsdt: 0.12,
        tradingFeesUsdt: 0.002,
        feeSource: "BINANCE_EXACT",
        netRealizedPnlUsdt: 0.118,
        pnlPct: 9.8,
        durationMs: 60000,
        openedAtMs: now - 10000,
        closedAtMs: now - 1000,
        entryReason: "test",
        exitReason: "TP",
        buyOrderId: "3",
        sellOrderId: "4",
        ocoOrderListId: 11,
        environment: "MAINNET",
      },
    ],
    [now - 10000],
    BASE_CONFIG,
    now
  );
  assert.equal(profitStats.dailyTargetReached, true);

  const capStats = computeMicroGrowthStats([], [now - 5000, now - 1000], BASE_CONFIG, now);
  assert.equal(capStats.todayEntriesCount, 2);
  assert.match(capStats.tradingHaltedReason || "", /2\/2/);
});
