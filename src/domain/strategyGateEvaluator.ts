import { StrategyDefinition, StrategyGateResult, TechnicalSnapshot } from '../types/trading';

export function evaluateStrategyGate(
  strategy: StrategyDefinition,
  snapshot: TechnicalSnapshot,
  proposedSide: 'LONG' | 'SHORT',
  confidence: number
): StrategyGateResult {
  const checks: Array<{ label: string; passed: boolean; detail: string }> = [];

  const trendAligned =
    proposedSide === 'LONG' ? snapshot.ema9 >= snapshot.ema21 : snapshot.ema9 <= snapshot.ema21;
  checks.push({
    label: `EMA (${strategy.emaFast}/${strategy.emaSlow}) Alignment`,
    passed: trendAligned,
    detail: trendAligned
      ? `${proposedSide} momentum aligned (EMA9 ${snapshot.ema9.toFixed(2)} vs EMA21 ${snapshot.ema21.toFixed(2)})`
      : `EMA crossover counter to ${proposedSide}`,
  });

  const rsiOk =
    proposedSide === 'LONG'
      ? snapshot.rsi14 <= strategy.rsiBuyMax
      : snapshot.rsi14 >= strategy.rsiSellMin;
  checks.push({
    label: 'RSI Guardrail Window',
    passed: rsiOk,
    detail: `RSI14 = ${snapshot.rsi14.toFixed(1)} (${
      proposedSide === 'LONG' ? `<= ${strategy.rsiBuyMax}` : `>= ${strategy.rsiSellMin}`
    })`,
  });

  const adxOk = snapshot.adx14 >= strategy.minAdx;
  checks.push({
    label: 'ADX Trend Strength',
    passed: adxOk,
    detail: `ADX14 = ${snapshot.adx14.toFixed(1)} (min ${strategy.minAdx})`,
  });

  const confOk = confidence >= strategy.minConfidence;
  checks.push({
    label: 'AI Conviction Threshold',
    passed: confOk,
    detail: `${confidence}% >= ${strategy.minConfidence}%`,
  });

  return {
    passed: checks.every((c) => c.passed),
    strategyName: strategy.name,
    checks,
  };
}

export interface KeepTrackingAdjustment {
  shouldUpdate: boolean;
  newStopLoss: number;
  newTakeProfit: number;
  reason: string;
}

export function evaluateKeepTrackingAdjustment(params: {
  side: 'LONG' | 'SHORT';
  entryPrice: number;
  markPrice: number;
  currentSl: number;
  currentTp: number;
  breakEvenTriggerPct: number;
  trailingLockRatio: number;
  dynamicTpExtendEnabled: boolean;
}): KeepTrackingAdjustment {
  const {
    side,
    entryPrice,
    markPrice,
    currentSl,
    currentTp,
    breakEvenTriggerPct,
    trailingLockRatio,
    dynamicTpExtendEnabled,
  } = params;
  if (entryPrice <= 0 || markPrice <= 0) {
    return { shouldUpdate: false, newStopLoss: currentSl, newTakeProfit: currentTp, reason: 'Invalid mark price' };
  }

  const movePct =
    side === 'LONG'
      ? ((markPrice - entryPrice) / entryPrice) * 100
      : ((entryPrice - markPrice) / entryPrice) * 100;

  if (movePct < breakEvenTriggerPct) {
    return {
      shouldUpdate: false,
      newStopLoss: currentSl,
      newTakeProfit: currentTp,
      reason: `Unrealized move ${movePct.toFixed(2)}% below trigger ${breakEvenTriggerPct}%`,
    };
  }

  let newSl = currentSl;
  let newTp = currentTp;
  let changed = false;
  const reasons: string[] = [];

  const lockDist = Math.abs(markPrice - entryPrice) * Math.min(0.85, Math.max(0.25, trailingLockRatio));
  const candidateSl =
    side === 'LONG'
      ? Math.max(entryPrice * 1.0008, markPrice - lockDist)
      : Math.min(entryPrice * 0.9992, markPrice + lockDist);

  if (side === 'LONG' && (currentSl <= 0 || candidateSl > currentSl * 1.0005)) {
    newSl = candidateSl;
    changed = true;
    reasons.push('Trailed LONG SL above break-even');
  } else if (side === 'SHORT' && (currentSl <= 0 || candidateSl < currentSl * 0.9995)) {
    newSl = candidateSl;
    changed = true;
    reasons.push('Trailed SHORT SL below break-even');
  }

  if (dynamicTpExtendEnabled && currentTp > 0) {
    const distToTp =
      side === 'LONG' ? (currentTp - markPrice) / markPrice : (markPrice - currentTp) / markPrice;
    if (distToTp >= 0 && distToTp < 0.004) {
      newTp = side === 'LONG' ? currentTp * 1.012 : currentTp * 0.988;
      changed = true;
      reasons.push('Extended TP runner by 1.2%');
    }
  }

  return {
    shouldUpdate: changed,
    newStopLoss: newSl,
    newTakeProfit: newTp,
    reason: reasons.join(' + ') || 'Protection unchanged',
  };
}
