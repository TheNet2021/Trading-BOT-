import assert from "node:assert/strict";
import test from "node:test";
import { evaluateMarketEligibilityBatch } from "../eligibilityChecker";
import { resolveQuickEffectiveNotionalUsdt } from "../modulesService";
import { DeterministicRiskEngine } from "../riskEngine";

const smallCfg = {
  availableUsdt: 4.55,
  usedMarginUsdt: 0,
  configuredLeverage: 5,
  noLeverageMode: false,
  maxRiskPerTradePct: 1.5,
  maxExposurePct: 80,
  openSymbols: [] as string[],
};

test("small balance $4.55 becomes eligible for $5 min notional within the 5% min-order risk cap", () => {
  const report = evaluateMarketEligibilityBatch(
    [
      // Expensive market listed first: cheapest-to-enter must surface first.
      { symbol: "BTCUSDT", lastPrice: 95000, minNotional: 50, minQty: 0.001, stepSize: 0.001, atrPct: 1.0 },
      // Mirrors the reported case: $5 min notional, ~1.803% stop => $6.01 required at strict 1.5% risk.
      { symbol: "4USDT", lastPrice: 0.01, minNotional: 5, minQty: 1, stepSize: 1, explicitStopDistancePct: 0.01803 },
    ],
    smallCfg
  );
  assert.equal(report.results[0].symbol, "4USDT");
  assert.equal(report.eligibleCount, 1);
  assert.equal(report.cheapestEligibleSymbol, "4USDT");
  const cheap = report.results.find((r) => r.symbol === "4USDT")!;
  assert.equal(cheap.eligible, true);
  assert.ok(cheap.minRequiredCapitalUsdt <= 4.55, `min required ${cheap.minRequiredCapitalUsdt}`);
  // Margin+fees for $5 at 5x is about $1.01, well inside the $4.55 balance.
  assert.ok(cheap.minMarginPlusFeesUsdt > 1.0 && cheap.minMarginPlusFeesUsdt < 1.02);
  assert.match(cheap.rejectionReason, /Small-balance min-order policy/);
  assert.match(report.summaryReason, /1\/2 markets eligible/);
});

test("small balance still skips when min-order SL loss + fees exceed the 5% cap", () => {
  const report = evaluateMarketEligibilityBatch(
    [{ symbol: "4USDT", lastPrice: 0.01, minNotional: 5, minQty: 1, stepSize: 1, explicitStopDistancePct: 0.06 }],
    smallCfg
  );
  assert.equal(report.eligibleCount, 0);
  assert.equal(report.results[0].rejectionCode, "RISK_LIMIT");
  assert.match(report.summaryReason, /^INSUFFICIENT BALANCE — TRADE SKIPPED/);
});

test("risk engine approves exactly the $5 minimum for $4.55 within cap and rejects beyond it", () => {
  const engine = new DeterministicRiskEngine();
  const config = {
    allocatedCapitalUsdt: 4.55,
    tradingMode: "TESTNET" as const,
    liveModeUnlocked: false,
    marketCategory: "FUTURES",
    futuresLeverage: 5,
    noLeverageMode: false,
    maxRiskPerTradePct: 1.5,
    maxDailyLossPct: 10,
    maxOpenPositions: 3,
    maxExposurePct: 80,
    minRiskRewardRatio: 1.5,
    minNotionalUsdt: 5,
    minQty: 0,
    stepSize: 0,
  };
  const runtime = {
    status: "RUNNING" as const,
    allocatedUsedUsdt: 0,
    dailyPnlUsdt: 0,
    openPositionsCount: 0,
    openSymbols: [] as string[],
    recentOrderTimestampsMs: {},
  };
  const decision = {
    action: "LONG",
    symbol: "4USDT",
    confidence: 0.9,
    entryPrice: 100,
    stopLoss: 98.197,
    takeProfit: 104,
    positionFraction: 0.5,
    recommendedLeverage: 5,
    technicalSummary: "Small balance setup",
    reasoning: "Within min-order cap",
    rejectedPairs: [],
  };
  const approved = engine.validateProposal(decision as never, config, runtime);
  assert.equal(approved.approved, true, approved.reason);
  assert.equal(approved.computedOrderNotionalUsdt, 5);
  assert.match(approved.reason, /Small-balance min-order/);

  const rejected = engine.validateProposal(
    { ...decision, stopLoss: 94, takeProfit: 112 } as never,
    config,
    runtime
  );
  assert.equal(rejected.approved, false);
  assert.match(rejected.reason, /^INSUFFICIENT BALANCE — TRADE SKIPPED/);
});

test("Quick amount below $5 is accepted from $1 and raised to the symbol minimum notional", () => {
  const filters = { minNotional: 5, minQty: 0.001, stepSize: 0.001 };
  // $4.50 configured on a $4.55 balance executes at the $5 minimum.
  assert.equal(resolveQuickEffectiveNotionalUsdt(4.5, filters, 100), 5);
  assert.equal(resolveQuickEffectiveNotionalUsdt(1, filters, 100), 5);
  // Amounts at/above the minimum are unchanged.
  assert.equal(resolveQuickEffectiveNotionalUsdt(25, filters, 100), 25);
  // Step-aligned minimum above the raw minNotional is respected.
  assert.equal(
    resolveQuickEffectiveNotionalUsdt(4.5, { minNotional: 5, minQty: 0.1, stepSize: 0.1 }, 60),
    6
  );
  // Below the $1 configurable floor is rejected.
  assert.throws(() => resolveQuickEffectiveNotionalUsdt(0.5, filters, 100), /at least \$1\.00/);
  // A symbol whose minimum is too large is not silently auto-raised.
  assert.throws(
    () => resolveQuickEffectiveNotionalUsdt(4.5, { minNotional: 50, minQty: 0.001, stepSize: 0.001 }, 95000),
    /too large to auto-raise/
  );
});
