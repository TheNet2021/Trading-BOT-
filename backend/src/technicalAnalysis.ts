export interface OHLCVCandle {
  openTime: number;
  open: number;
  high: number;
  low: number;
  close: number;
  volume: number;
  closeTime: number;
}

export interface TechnicalSnapshot {
  symbol: string;
  lastPrice: number;
  change24hPct: number;
  quoteVolume24h: number;
  rsi14: number;
  ema9: number;
  ema21: number;
  ema50: number;
  macdLine: number;
  macdSignal: number;
  atr14: number;
  atrPct: number;
  adx14: number;
  vwap: number;
  vwapDistancePct: number;
  bbPercentB: number;
  emaAlignment: "BULL_STACK" | "BEAR_STACK" | "MIXED";
  recentSupport: number;
  recentResistance: number;
  priorSupport: number;
  priorResistance: number;
  breakoutSignal: "BULL_BREAKOUT" | "BEAR_BREAKOUT" | "NONE";
  breakoutStrength: number;
  volumeSurgeRatio: number;
  trendBias: "BULLISH" | "BEARISH" | "NEUTRAL";
  htfTrendBias: "BULLISH" | "BEARISH" | "NEUTRAL";
  fundingRatePct: number;
  quantScore: number;
}

export function computeEmaSeries(values: number[], period: number): number[] {
  if (values.length === 0) return [];
  const k = 2 / (period + 1);
  const ema: number[] = [values[0]];
  for (let i = 1; i < values.length; i++) {
    ema.push(values[i] * k + ema[i - 1] * (1 - k));
  }
  return ema;
}

export function computeRsi14(closes: number[]): number {
  if (closes.length < 15) return 50;
  let gains = 0;
  let losses = 0;
  for (let i = 1; i <= 14; i++) {
    const diff = closes[i] - closes[i - 1];
    if (diff >= 0) gains += diff;
    else losses += Math.abs(diff);
  }
  let avgGain = gains / 14;
  let avgLoss = losses / 14;
  for (let i = 15; i < closes.length; i++) {
    const diff = closes[i] - closes[i - 1];
    const gain = diff > 0 ? diff : 0;
    const loss = diff < 0 ? Math.abs(diff) : 0;
    avgGain = (avgGain * 13 + gain) / 14;
    avgLoss = (avgLoss * 13 + loss) / 14;
  }
  if (avgLoss === 0) return 100;
  const rs = avgGain / avgLoss;
  return Number((100 - 100 / (1 + rs)).toFixed(2));
}

export function computeAtr14(candles: OHLCVCandle[]): number {
  if (candles.length < 15) return 0;
  const trs: number[] = [];
  for (let i = 1; i < candles.length; i++) {
    const cur = candles[i];
    const prev = candles[i - 1];
    const tr = Math.max(
      cur.high - cur.low,
      Math.abs(cur.high - prev.close),
      Math.abs(cur.low - prev.close)
    );
    trs.push(tr);
  }
  let atr = trs.slice(0, 14).reduce((a, b) => a + b, 0) / 14;
  for (let i = 14; i < trs.length; i++) {
    atr = (atr * 13 + trs[i]) / 14;
  }
  return Number(atr.toFixed(6));
}

export function computeAdx14(candles: OHLCVCandle[]): number {
  if (candles.length < 28) return 20;
  const trList: number[] = [];
  const plusDm: number[] = [];
  const minusDm: number[] = [];

  for (let i = 1; i < candles.length; i++) {
    const cur = candles[i];
    const prev = candles[i - 1];
    const upMove = cur.high - prev.high;
    const downMove = prev.low - cur.low;
    plusDm.push(upMove > downMove && upMove > 0 ? upMove : 0);
    minusDm.push(downMove > upMove && downMove > 0 ? downMove : 0);
    trList.push(
      Math.max(
        cur.high - cur.low,
        Math.abs(cur.high - prev.close),
        Math.abs(cur.low - prev.close)
      )
    );
  }

  let tr14 = trList.slice(0, 14).reduce((a, b) => a + b, 0);
  let pDm14 = plusDm.slice(0, 14).reduce((a, b) => a + b, 0);
  let mDm14 = minusDm.slice(0, 14).reduce((a, b) => a + b, 0);
  const dxList: number[] = [];

  for (let i = 14; i < trList.length; i++) {
    tr14 = tr14 - tr14 / 14 + trList[i];
    pDm14 = pDm14 - pDm14 / 14 + plusDm[i];
    mDm14 = mDm14 - mDm14 / 14 + minusDm[i];
    if (tr14 > 0) {
      const pDi = (pDm14 / tr14) * 100;
      const mDi = (mDm14 / tr14) * 100;
      const diSum = pDi + mDi;
      dxList.push(diSum > 0 ? (Math.abs(pDi - mDi) / diSum) * 100 : 0);
    }
  }
  if (dxList.length === 0) return 20;
  const seedLen = Math.min(14, dxList.length);
  let adx = dxList.slice(0, seedLen).reduce((a, b) => a + b, 0) / seedLen;
  for (let i = seedLen; i < dxList.length; i++) {
    adx = (adx * 13 + dxList[i]) / 14;
  }
  return Number(Math.min(100, Math.max(0, adx)).toFixed(2));
}

export function computeVwapAndBollinger(candles: OHLCVCandle[]): {
  vwap: number;
  bbPercentB: number;
} {
  if (candles.length === 0) return { vwap: 0, bbPercentB: 0.5 };
  const windowBars = candles.slice(-48);
  let cumPv = 0;
  let cumV = 0;
  for (const c of windowBars) {
    const typical = (c.high + c.low + c.close) / 3;
    const v = Math.max(c.volume, 0);
    cumPv += typical * v;
    cumV += v;
  }
  const lastClose = candles[candles.length - 1].close;
  const vwap = cumV > 0 ? cumPv / cumV : lastClose;

  const bbSlice = candles.slice(-20).map((c) => c.close);
  const mean = bbSlice.reduce((a, b) => a + b, 0) / Math.max(1, bbSlice.length);
  const variance =
    bbSlice.reduce((acc, v) => acc + (v - mean) ** 2, 0) / Math.max(1, bbSlice.length);
  const std = Math.sqrt(variance);
  const upper = mean + 2 * std;
  const lower = mean - 2 * std;
  const width = upper - lower;
  const bbPercentB = width > 1e-12 ? (lastClose - lower) / width : 0.5;
  return {
    vwap: Number(vwap.toFixed(6)),
    bbPercentB: Number(bbPercentB.toFixed(3)),
  };
}

export function buildTechnicalSnapshot(
  symbol: string,
  candles: OHLCVCandle[],
  change24hPct: number,
  quoteVolume24h: number,
  htfTrendBias: "BULLISH" | "BEARISH" | "NEUTRAL" = "NEUTRAL",
  fundingRatePct = 0
): TechnicalSnapshot {
  const closes = candles.map((c) => c.close);
  const lastPrice = closes[closes.length - 1] || 0;
  const ema9Series = computeEmaSeries(closes, 9);
  const ema21Series = computeEmaSeries(closes, 21);
  const ema50Series = computeEmaSeries(closes, 50);
  const ema12Series = computeEmaSeries(closes, 12);
  const ema26Series = computeEmaSeries(closes, 26);

  const macdSeries = ema12Series.map((v, i) => v - (ema26Series[i] ?? v));
  const signalSeries = computeEmaSeries(macdSeries, 9);

  const ema9 = Number((ema9Series[ema9Series.length - 1] ?? lastPrice).toFixed(6));
  const ema21 = Number((ema21Series[ema21Series.length - 1] ?? lastPrice).toFixed(6));
  const ema50 = Number((ema50Series[ema50Series.length - 1] ?? lastPrice).toFixed(6));
  const macdLine = Number((macdSeries[macdSeries.length - 1] ?? 0).toFixed(6));
  const macdSignal = Number((signalSeries[signalSeries.length - 1] ?? 0).toFixed(6));
  const rsi14 = computeRsi14(closes);
  const atr14 = computeAtr14(candles);
  const atrPct = lastPrice > 0 ? Number(((atr14 / lastPrice) * 100).toFixed(2)) : 0;
  const adx14 = computeAdx14(candles);
  const { vwap, bbPercentB } = computeVwapAndBollinger(candles);
  const vwapDistancePct = vwap > 0 ? Number((((lastPrice - vwap) / vwap) * 100).toFixed(2)) : 0;

  const recentSlice = candles.slice(-24);
  const recentSupport = recentSlice.length
    ? Math.min(...recentSlice.map((c) => c.low))
    : lastPrice * 0.98;
  const recentResistance = recentSlice.length
    ? Math.max(...recentSlice.map((c) => c.high))
    : lastPrice * 1.02;

  // Exclude latest bar when locating prior Support/Resistance zones to prevent lookahead bias
  const priorWindow = candles.length > 2 ? candles.slice(-25, -1) : candles.slice(0, Math.max(1, candles.length - 1));
  const priorSupport = priorWindow.length
    ? Math.min(...priorWindow.map((c) => c.low))
    : lastPrice * 0.98;
  const priorResistance = priorWindow.length
    ? Math.max(...priorWindow.map((c) => c.high))
    : lastPrice * 1.02;

  const volumes = candles.map((c) => c.volume);
  const recentVol = volumes[volumes.length - 1] ?? 0;
  const avgVol =
    volumes.slice(-20).reduce((a, b) => a + b, 0) / Math.max(1, Math.min(20, volumes.length));
  const volumeSurgeRatio = avgVol > 0 ? Number((recentVol / avgVol).toFixed(2)) : 1;

  const emaAlignment: "BULL_STACK" | "BEAR_STACK" | "MIXED" =
    ema9 > ema21 && ema21 > ema50
      ? "BULL_STACK"
      : ema9 < ema21 && ema21 < ema50
      ? "BEAR_STACK"
      : "MIXED";

  let breakoutSignal: "BULL_BREAKOUT" | "BEAR_BREAKOUT" | "NONE" = "NONE";
  let breakoutStrength = 0;
  if (priorWindow.length >= 6 && priorResistance > 0 && priorSupport > 0) {
    if (lastPrice > priorResistance * 1.0005 && emaAlignment !== "BEAR_STACK") {
      breakoutSignal = "BULL_BREAKOUT";
      const pctThrough = ((lastPrice - priorResistance) / priorResistance) * 100;
      breakoutStrength = Math.min(
        100,
        Math.round(45 + Math.min(30, pctThrough * 20) + Math.min(25, Math.max(0, volumeSurgeRatio - 0.8) * 18))
      );
    } else if (lastPrice < priorSupport * 0.9995 && emaAlignment !== "BULL_STACK") {
      breakoutSignal = "BEAR_BREAKOUT";
      const pctThrough = ((priorSupport - lastPrice) / priorSupport) * 100;
      breakoutStrength = Math.min(
        100,
        Math.round(45 + Math.min(30, pctThrough * 20) + Math.min(25, Math.max(0, volumeSurgeRatio - 0.8) * 18))
      );
    }
  }

  let trendBias: "BULLISH" | "BEARISH" | "NEUTRAL" = "NEUTRAL";
  if (emaAlignment === "BULL_STACK" && macdLine >= macdSignal) trendBias = "BULLISH";
  else if (emaAlignment === "BEAR_STACK" && macdLine <= macdSignal) trendBias = "BEARISH";
  else if (lastPrice > ema21 && macdLine > macdSignal) trendBias = "BULLISH";
  else if (lastPrice < ema21 && macdLine < macdSignal) trendBias = "BEARISH";

  // Institutional composite quant score (-100 strong short .. +100 strong long)
  let score = 0;
  if (emaAlignment === "BULL_STACK") score += 28;
  else if (emaAlignment === "BEAR_STACK") score -= 28;
  if (macdLine > macdSignal) score += 16;
  else if (macdLine < macdSignal) score -= 16;
  if (lastPrice > vwap) score += 12;
  else if (lastPrice < vwap) score -= 12;
  if (htfTrendBias === "BULLISH") score += 20;
  else if (htfTrendBias === "BEARISH") score -= 20;
  if (rsi14 >= 53 && rsi14 <= 72) score += 10;
  else if (rsi14 <= 47 && rsi14 >= 28) score -= 10;
  else if (rsi14 > 78) score -= 8; // overheated longs
  else if (rsi14 < 22) score += 8; // oversold bounce risk
  if (breakoutSignal === "BULL_BREAKOUT" && volumeSurgeRatio >= 1.1) score += 8;
  else if (breakoutSignal === "BEAR_BREAKOUT" && volumeSurgeRatio >= 1.1) score -= 8;
  if (adx14 >= 24) {
    score = Math.round(score * 1.15);
  }
  if (fundingRatePct > 0.05) score -= 8; // crowded long squeeze risk
  else if (fundingRatePct < -0.05) score += 8; // crowded short squeeze opportunity

  const quantScore = Math.max(-100, Math.min(100, score));

  return {
    symbol,
    lastPrice,
    change24hPct,
    quoteVolume24h,
    rsi14,
    ema9,
    ema21,
    ema50,
    macdLine,
    macdSignal,
    atr14,
    atrPct,
    adx14,
    vwap,
    vwapDistancePct,
    bbPercentB,
    emaAlignment,
    recentSupport,
    recentResistance,
    priorSupport,
    priorResistance,
    breakoutSignal,
    breakoutStrength,
    volumeSurgeRatio,
    trendBias,
    htfTrendBias,
    fundingRatePct: Number(fundingRatePct.toFixed(4)),
    quantScore,
  };
}

export interface KeepTrackingAdjustment {
  action: "HOLD" | "TIGHTEN_SL" | "ADJUST_SL_AND_TP";
  newStopLoss?: number;
  newTakeProfit?: number;
  reason: string;
  ruleTag: string;
}

export function evaluateKeepTrackingAdjustment(opts: {
  positionSide: "LONG" | "SHORT";
  entryPrice: number;
  currentPrice: number;
  currentStopLoss: number;
  currentTakeProfit: number;
  snap: TechnicalSnapshot;
}): KeepTrackingAdjustment {
  const { positionSide, entryPrice, currentPrice, currentStopLoss, currentTakeProfit, snap } = opts;
  if (entryPrice <= 0 || currentPrice <= 0) {
    return { action: "HOLD", reason: "Awaiting valid live entry/mark price.", ruleTag: "KEEP_TRACKING_HOLD" };
  }
  const isShort = positionSide === "SHORT";
  const atr = snap.atr14 > 0 ? snap.atr14 : currentPrice * 0.012;
  const favorableMove = isShort ? entryPrice - currentPrice : currentPrice - entryPrice;
  const tpDist = currentTakeProfit > 0 ? Math.abs(currentTakeProfit - entryPrice) : atr * 2.5;
  const progressRatio = tpDist > 0 ? favorableMove / tpDist : 0;

  // 1. Trend reversal momentum tighten when in modest profit
  const momentumReversed = isShort
    ? snap.trendBias === "BULLISH" && snap.macdLine > snap.macdSignal && snap.rsi14 > 58
    : snap.trendBias === "BEARISH" && snap.macdLine < snap.macdSignal && snap.rsi14 < 42;

  if (momentumReversed && favorableMove > atr * 0.25) {
    const tightenSl = isShort
      ? Math.min(entryPrice * 0.999, currentPrice + atr * 0.75)
      : Math.max(entryPrice * 1.001, currentPrice - atr * 0.75);
    const improves = isShort
      ? currentStopLoss <= 0 || tightenSl < currentStopLoss * 0.999
      : tightenSl > currentStopLoss * 1.001;
    const safeSide = isShort ? tightenSl > currentPrice : tightenSl < currentPrice;
    if (improves && safeSide) {
      return {
        action: "TIGHTEN_SL",
        newStopLoss: tightenSl,
        reason: `Momentum shift (${snap.trendBias}, RSI=${snap.rsi14.toFixed(1)}) — locking profit SL to ${tightenSl.toFixed(4)}.`,
        ruleTag: "MOMENTUM_LOCK",
      };
    }
  }

  // 2. Trailing lock at >= 70% of Take-Profit target
  if (progressRatio >= 0.7) {
    const lockPrice = isShort
      ? Math.min(entryPrice - favorableMove * 0.5, currentPrice + atr * 0.8)
      : Math.max(entryPrice + favorableMove * 0.5, currentPrice - atr * 0.8);
    const improves = isShort
      ? currentStopLoss <= 0 || lockPrice < currentStopLoss * 0.9985
      : lockPrice > currentStopLoss * 1.0015;
    const safeSide = isShort ? lockPrice > currentPrice : lockPrice < currentPrice;
    if (improves && safeSide) {
      return {
        action: "TIGHTEN_SL",
        newStopLoss: lockPrice,
        reason: `Captured ${(progressRatio * 100).toFixed(0)}% of target — ATR trailing SL locked at ${lockPrice.toFixed(4)}.`,
        ruleTag: "ATR_TRAILING_SL",
      };
    }
  }

  // 3. Breakeven lock at >= 45% of Take-Profit target
  if (progressRatio >= 0.45) {
    const beSl = isShort ? entryPrice * 0.9994 : entryPrice * 1.0006;
    const needsBe = isShort
      ? currentStopLoss <= 0 || currentStopLoss > beSl
      : currentStopLoss < beSl;
    const safeSide = isShort ? beSl > currentPrice : beSl < currentPrice;
    if (needsBe && safeSide) {
      return {
        action: "TIGHTEN_SL",
        newStopLoss: beSl,
        reason: "Reached >=45% of target — Stop-Loss moved to breakeven buffer.",
        ruleTag: "BREAKEVEN_LOCK",
      };
    }
  }

  return {
    action: "HOLD",
    reason: `Position healthy (${positionSide}, ADX=${snap.adx14.toFixed(1)}, RSI=${snap.rsi14.toFixed(1)}).`,
    ruleTag: "KEEP_TRACKING_HOLD",
  };
}
