import assert from "node:assert/strict";
import test from "node:test";
import { computeModuleStats, extractExactOrderFeesAndPnl } from "../modulesService";
import { StoredModuleClosedTrade } from "../types";

test("computeModuleStats calculates strictly from completed real trades after fees", () => {
  const now = Date.now();
  const trades: StoredModuleClosedTrade[] = [
    {
      id: "t1",
      module: "QUICK",
      symbol: "BTCUSDT",
      side: "LONG",
      result: "WIN",
      leverage: 5,
      entryPrice: 60000,
      exitPrice: 60600,
      investedAmountUsdt: 20,
      notionalUsdt: 100,
      quantity: 0.00166,
      grossPnlUsdt: 1.0,
      tradingFeesUsdt: 0.08,
      feeSource: "BINANCE_EXACT",
      netRealizedPnlUsdt: 0.92,
      pnlPct: 4.6,
      durationMs: 60000,
      openedAtMs: now - 120000,
      closedAtMs: now - 60000,
      aiEntryReason: "EMA stack up",
      exitReason: "Timer Expired (1m)",
      openOrderId: "1001",
      closeOrderId: "1002",
      environment: "MAINNET",
    },
    {
      id: "t2",
      module: "QUICK",
      symbol: "ETHUSDT",
      side: "SHORT",
      result: "LOSS",
      leverage: 5,
      entryPrice: 3000,
      exitPrice: 3015,
      investedAmountUsdt: 20,
      notionalUsdt: 100,
      quantity: 0.033,
      grossPnlUsdt: -0.5,
      tradingFeesUsdt: 0.08,
      feeSource: "BINANCE_EXACT",
      netRealizedPnlUsdt: -0.58,
      pnlPct: -2.9,
      durationMs: 120000,
      openedAtMs: now - 180000,
      closedAtMs: now - 50000,
      aiEntryReason: "MACD-",
      exitReason: "Manual Close",
      openOrderId: "1003",
      closeOrderId: "1004",
      environment: "MAINNET",
    },
  ];
  const stats = computeModuleStats(trades, now);
  assert.equal(stats.totalTrades, 2);
  assert.equal(stats.winningTrades, 1);
  assert.equal(stats.losingTrades, 1);
  assert.equal(stats.winRatePct, 50);
  assert.equal(stats.totalRealizedProfitUsdt, 0.92);
  assert.equal(stats.totalRealizedLossUsdt, 0.58);
  assert.equal(stats.totalFeesUsdt, 0.16);
  assert.equal(stats.netProfitAfterFeesUsdt, 0.34);
});

test("extractExactOrderFeesAndPnl sums exact Binance commissions and realizedPnl", () => {
  const res = extractExactOrderFeesAndPnl(
    [
      { orderId: "111", commission: 0.045, commissionAsset: "USDT", realizedPnl: 0, price: 100, qty: 1 },
      { orderId: "222", commission: 0.055, commissionAsset: "USDT", realizedPnl: 4.5, price: 104.5, qty: 1 },
      { orderId: "999", commission: 10.0, commissionAsset: "USDT", realizedPnl: -99, price: 50, qty: 2 },
    ],
    "111",
    "222",
    100
  );
  assert.equal(res.feeSource, "BINANCE_EXACT");
  assert.equal(res.tradingFeesUsdt, 0.1);
  assert.equal(res.exactRealizedPnl, 4.5);
  assert.equal(res.closeAvgPrice, 104.5);
});
