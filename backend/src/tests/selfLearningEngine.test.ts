import assert from "node:assert/strict";
import test from "node:test";
import { BinanceFuturesClient } from "../binanceClient";
import {
  buildLearningReport,
  createCandidateStrategyVersion,
  evaluateCandidateVersionLive,
  IMMUTABLE_RISK_LIMITS,
  logCompletedTradeToJournal,
  promoteStrategyVersion,
  rollbackStrategyVersion,
  runWalkForwardEvaluation,
  sanitizeStrategyParams,
} from "../selfLearningEngine";
import { FreePlanStorageVault } from "../storageVault";
import { OHLCVCandle } from "../technicalAnalysis";

const NOW = Date.UTC(2026, 11, 24, 16, 0, 0);

function makeSyntheticCandles(count: number = 320): OHLCVCandle[] {
  const stepMs = 15 * 60_000;
  const start = NOW - (count + 2) * stepMs;
  const bars: OHLCVCandle[] = [];
  let px = 100.0;
  for (let i = 0; i < count; i++) {
    // Oscillating upward drift with periodic pullbacks
    const cycle = i % 14;
    const delta = cycle < 4 ? -0.45 : cycle === 4 ? 0.72 : 0.24;
    const open = px;
    const close = Math.max(50, px + delta);
    const high = Math.max(open, close) + 0.35;
    const low = Math.min(open, close) - 0.3;
    bars.push({
      openTime: start + i * stepMs,
      open: Number(open.toFixed(4)),
      high: Number(high.toFixed(4)),
      low: Number(low.toFixed(4)),
      close: Number(close.toFixed(4)),
      volume: cycle === 4 ? 2200 : 1100,
      closeTime: start + (i + 1) * stepMs - 1,
    });
    px = close;
  }
  return bars;
}

test("Journal captures full indicator snapshot, flags recurring mistakes, and detects underperforming segments", async () => {
  const vault = new FreePlanStorageVault({});
  const uid = "sl_journal_user";

  // 3 losing trades on DOGEUSDT with overextended RSI, wide spread, and profit giveback
  for (let i = 0; i < 3; i++) {
    await logCompletedTradeToJournal(uid, vault, {
      symbol: "DOGEUSDT",
      entryPrice: 0.2,
      exitPrice: 0.194,
      quantity: 50,
      exitReason: "STOP_LOSS",
      openedAtMs: NOW - (i * 3 + 1) * 3600_000,
      closedAtMs: NOW - (i * 3 + 1) * 3600_000 + 6 * 60_000, // 6 min premature stop
      snapshot: {
        htfBias: "BEARISH",
        rsi14: 74,
        atrPct: 3.9,
        spreadPct: 0.31,
        volumeSurgeRatio: 0.6,
        volatilityRegime: "HIGH",
        setupType: "BREAKOUT",
        pullbackConfirmed: false,
        peakUnrealizedPct: 1.9,
        trailingActivated: false,
      },
    });
  }

  // 2 winning trades on SOLUSDT with disciplined pullback conditions
  for (let i = 0; i < 2; i++) {
    await logCompletedTradeToJournal(uid, vault, {
      symbol: "SOLUSDT",
      entryPrice: 100,
      exitPrice: 104,
      quantity: 0.1,
      exitReason: "TAKE_PROFIT",
      openedAtMs: NOW - (i + 1) * 1800_000,
      closedAtMs: NOW - i * 900_000,
      snapshot: {
        htfBias: "BULLISH",
        rsi14: 51,
        atrPct: 1.4,
        spreadPct: 0.05,
        volumeSurgeRatio: 1.4,
        volatilityRegime: "NORMAL",
        setupType: "PULLBACK",
        pullbackConfirmed: true,
        peakUnrealizedPct: 4.1,
        trailingActivated: true,
      },
    });
  }

  const st = await vault.getSelfLearningState(uid);
  const report = buildLearningReport(st, NOW);

  assert.equal(report.overall.totalTrades, 5);
  assert.equal(report.overall.winningTrades, 2);
  assert.equal(report.overall.losingTrades, 3);
  assert.equal(report.overall.winRatePct, 40);
  assert.ok(report.overall.maxDrawdownUsdt > 0);
  assert.equal(report.sampleAdequate, false); // < 20 trades

  const mistakeCodes = report.recurringMistakes.map((m) => m.code);
  assert.ok(mistakeCodes.includes("OVEREXTENDED_RSI_ENTRY"));
  assert.ok(mistakeCodes.includes("WIDE_SPREAD_ENTRY"));
  assert.ok(mistakeCodes.includes("PROFIT_GIVEBACK_NO_TRAIL"));
  assert.ok(mistakeCodes.includes("STOP_TOO_TIGHT_PREMATURE_EXIT"));

  const dogeSeg = report.underperformingSegments.find((s) => s.segmentKey === "DOGEUSDT");
  assert.ok(dogeSeg && dogeSeg.underperforming === true);
  assert.equal(report.riskLimitsLocked.riskLimitsLockedFromAi, true);
  assert.equal(report.riskLimitsLocked.arbitraryCodeExecutionAllowed, false);
});

test("Blocks AI/candidate attempts to modify immutable risk limits or inject arbitrary code", () => {
  const base = {
    rsiEntryMin: 36,
    rsiEntryMax: 66,
    maxSpreadPct: 0.2,
    maxAtrPct: 3.5,
    minVolumeSurgeRatio: 0.9,
    atrStopMult: 1.6,
    atrTargetMult: 3.2,
    minNetRewardRisk: 1.5,
    requireHtfBullish: true,
  };

  assert.throws(() => {
    sanitizeStrategyParams({ maxRiskPerTradePct: 0.1 }, base);
  }, /immutable risk limits/i);

  assert.throws(() => {
    sanitizeStrategyParams({ leverage: 10 }, base);
  }, /immutable risk limits/i);

  assert.throws(() => {
    sanitizeStrategyParams({ rsiEntryMax: "eval('hack')" }, base);
  }, /disallowed expression/i);

  // Valid numeric params get safely clamped (minNetRewardRisk never below 1.5)
  const clean = sanitizeStrategyParams({ minNetRewardRisk: 0.8, rsiEntryMax: 64 }, base);
  assert.equal(clean.params.minNetRewardRisk, 1.5);
  assert.equal(clean.params.rsiEntryMax, 64);
  assert.equal(IMMUTABLE_RISK_LIMITS.autoDeployUntestedAllowed, false);
});

test("Walk-forward OOS evaluation applies realistic fees/spread/slippage and gates statistical evidence", async () => {
  const vault = new FreePlanStorageVault({});
  const client = new BinanceFuturesClient();
  const uid = "sl_wf_user";

  const created = await createCandidateStrategyVersion(
    uid,
    vault,
    {
      label: "Tighter Pullback v1.1.0",
      description: "Narrow RSI window and higher target multiplier",
      createdBy: "AI_CANDIDATE_SANDBOXED",
      params: { rsiEntryMin: 40, rsiEntryMax: 65, atrTargetMult: 3.8, minNetRewardRisk: 1.5 },
    },
    NOW
  );
  assert.equal(created.version.status, "CANDIDATE_UNTESTED");

  const candles = makeSyntheticCandles(340);
  const st = await vault.getSelfLearningState(uid);
  const prod = st.versions.find((v) => v.versionId === "v1.0.0")!;
  const wf = runWalkForwardEvaluation({
    symbol: "SOLUSDT",
    candles,
    candidate: created.version,
    production: prod,
    startingCapitalUsdt: 4.5,
    feeRatePerSide: 0.001,
    spreadPctApplied: 0.08,
    slippageRatePerSide: 0.0005,
    folds: 3,
    minOosTrades: 15,
    nowMs: NOW,
  });

  assert.ok(wf.folds >= 2);
  assert.ok(wf.feeRatePerSide === 0.001);
  assert.ok(wf.spreadPctApplied === 0.08);
  assert.ok(wf.slippageRatePerSide === 0.0005);
  assert.ok(Array.isArray(wf.whatImproved));
  assert.ok(Array.isArray(wf.whatDeteriorated));
  assert.ok(["GENUINE_IMPROVEMENT", "INSUFFICIENT_EVIDENCE", "LIKELY_OVERFIT", "DETERIORATED", "NO_EDGE"].includes(wf.verdict));

  // Verify live wrapper stores evaluation and does NOT auto-promote
  const res = await evaluateCandidateVersionLive(
    uid,
    vault,
    client,
    { symbol: "SOLUSDT", candidateVersionId: created.version.versionId, historicalCandles: candles },
    NOW
  );
  assert.equal(res.productionVersionId, "v1.0.0"); // Never auto-deployed!
});

test("Blocks deploying untested or unvalidated strategies; supports manual promotion and rollback", async () => {
  const vault = new FreePlanStorageVault({});
  const uid = "sl_promo_user";

  const created = await createCandidateStrategyVersion(
    uid,
    vault,
    { label: "Untested v1.1.0", params: { rsiEntryMax: 62 } },
    NOW
  );

  // Promoting untested candidate MUST throw and record BLOCKED_UNTESTED
  await assert.rejects(
    () => promoteStrategyVersion(uid, vault, created.version.versionId, NOW),
    /Blocked promotion/i
  );
  const afterBlock = await vault.getSelfLearningState(uid);
  assert.equal(afterBlock.productionVersionId, "v1.0.0");
  assert.equal(afterBlock.promotionHistory[0].action, "BLOCKED_UNTESTED");

  // Simulate a validated candidate that passed OOS GENUINE_IMPROVEMENT gate
  await vault.saveSelfLearningState(uid, {
    ...afterBlock,
    versions: afterBlock.versions.map((v) =>
      v.versionId === created.version.versionId
        ? {
            ...v,
            status: "VALIDATED_READY",
            oosVerdict: "GENUINE_IMPROVEMENT",
            oosProfitFactor: 1.65,
            oosNetPnlUsdt: 0.42,
            oosTradeCount: 22,
          }
        : v
    ),
  });

  const promoted = await promoteStrategyVersion(uid, vault, created.version.versionId, NOW + 1000);
  assert.equal(promoted.productionVersionId, created.version.versionId);
  assert.equal(promoted.versions.find((v) => v.versionId === "v1.0.0")?.status, "ARCHIVED");

  // Instant rollback back to v1.0.0
  const rolledBack = await rollbackStrategyVersion(uid, vault, "v1.0.0", NOW + 2000);
  assert.equal(rolledBack.productionVersionId, "v1.0.0");
  assert.equal(rolledBack.promotionHistory[0].action, "ROLLBACK");
});
