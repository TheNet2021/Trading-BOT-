import { BacktestReport, Candle, StrategyDefinition, TechnicalSnapshot } from '../types/trading';

export function computeEmaSeries(values: number[], period: number): number[] {
  if (values.length === 0) return [];
  const k = 2 / (period + 1);
  const out: number[] = [values[0]];
  for (let i = 1; i < values.length; i++) {
    out.push(values[i] * k + out[i - 1] * (1 - k));
  }
  return out;
}

export function computeSmaSeries(values: number[], period: number): number[] {
  const out: number[] = [];
  for (let i = 0; i < values.length; i++) {
    const start = Math.max(0, i - period + 1);
    const slice = values.slice(start, i + 1);
    out.push(slice.reduce((a, b) => a + b, 0) / slice.length);
  }
  return out;
}

export function computeRsiSeries(closes: number[], period = 14): number[] {
  if (closes.length < 2) return closes.map(() => 50);
  const out: number[] = [50];
  let avgGain = 0;
  let avgLoss = 0;
  for (let i = 1; i < closes.length; i++) {
    const change = closes[i] - closes[i - 1];
    const gain = Math.max(0, change);
    const loss = Math.max(0, -change);
    if (i <= period) {
      avgGain += gain / period;
      avgLoss += loss / period;
    } else {
      avgGain = (avgGain * (period - 1) + gain) / period;
      avgLoss = (avgLoss * (period - 1) + loss) / period;
    }
    if (avgLoss === 0) {
      out.push(100);
    } else {
      const rs = avgGain / avgLoss;
      out.push(100 - 100 / (1 + rs));
    }
  }
  return out;
}

export function computeMacdSeries(closes: number[]) {
  const ema12 = computeEmaSeries(closes, 12);
  const ema26 = computeEmaSeries(closes, 26);
  const macdLine = closes.map((_, i) => (ema12[i] ?? 0) - (ema26[i] ?? 0));
  const signalLine = computeEmaSeries(macdLine, 9);
  const histogram = macdLine.map((m, i) => m - (signalLine[i] ?? 0));
  return { macdLine, signalLine, histogram };
}

export function computeBollingerSeries(closes: number[], period = 20, mult = 2) {
  const middle = computeSmaSeries(closes, period);
  const upper: number[] = [];
  const lower: number[] = [];
  for (let i = 0; i < closes.length; i++) {
    const start = Math.max(0, i - period + 1);
    const slice = closes.slice(start, i + 1);
    const mean = middle[i];
    const variance = slice.reduce((acc, val) => acc + (val - mean) ** 2, 0) / slice.length;
    const std = Math.sqrt(variance);
    upper.push(mean + mult * std);
    lower.push(mean - mult * std);
  }
  return { upper, middle, lower };
}

export function computeAtrSeries(candles: Candle[], period = 14): number[] {
  if (candles.length === 0) return [];
  const trs: number[] = [candles[0].high - candles[0].low];
  for (let i = 1; i < candles.length; i++) {
    const c = candles[i];
    const prevClose = candles[i - 1].close;
    const tr = Math.max(c.high - c.low, Math.abs(c.high - prevClose), Math.abs(c.low - prevClose));
    trs.push(tr);
  }
  return computeEmaSeries(trs, period);
}

export function computeAdx14(candles: Candle[]): number {
  if (candles.length < 20) return 22;
  const slice = candles.slice(-30);
  let plusDmSum = 0;
  let minusDmSum = 0;
  let trSum = 0;
  for (let i = 1; i < slice.length; i++) {
    const up = slice[i].high - slice[i - 1].high;
    const down = slice[i - 1].low - slice[i].low;
    plusDmSum += up > down && up > 0 ? up : 0;
    minusDmSum += down > up && down > 0 ? down : 0;
    trSum += Math.max(
      slice[i].high - slice[i].low,
      Math.abs(slice[i].high - slice[i - 1].close),
      Math.abs(slice[i].low - slice[i - 1].close)
    );
  }
  if (trSum <= 0) return 20;
  const plusDi = (plusDmSum / trSum) * 100;
  const minusDi = (minusDmSum / trSum) * 100;
  const denom = plusDi + minusDi;
  if (denom <= 0) return 15;
  return Math.min(85, Math.max(10, (Math.abs(plusDi - minusDi) / denom) * 100));
}

export function computeVwapSeries(candles: Candle[]): number[] {
  let cumPv = 0;
  let cumVol = 0;
  return candles.map((c) => {
    const typical = (c.high + c.low + c.close) / 3;
    cumPv += typical * c.volume;
    cumVol += c.volume;
    return cumVol > 0 ? cumPv / cumVol : c.close;
  });
}

export function analyzeTechnicalSnapshot(symbol: string, candles: Candle[]): TechnicalSnapshot {
  if (candles.length === 0) {
    return {
      symbol,
      price: 0,
      ema9: 0,
      ema21: 0,
      ema50: 0,
      sma20: 0,
      rsi14: 50,
      macdLine: 0,
      macdSignal: 0,
      macdHist: 0,
      bbUpper: 0,
      bbMiddle: 0,
      bbLower: 0,
      atr14: 0,
      adx14: 20,
      vwap: 0,
      support: 0,
      resistance: 0,
      quantScore: 0,
      volatilityAnnualizedPct: 0,
      trendLabel: 'NEUTRAL',
    };
  }
  const closes = candles.map((c) => c.close);
  const price = closes[closes.length - 1];
  const ema9 = computeEmaSeries(closes, 9).at(-1) ?? price;
  const ema21 = computeEmaSeries(closes, 21).at(-1) ?? price;
  const ema50 = computeEmaSeries(closes, 50).at(-1) ?? price;
  const sma20 = computeSmaSeries(closes, 20).at(-1) ?? price;
  const rsi14 = computeRsiSeries(closes, 14).at(-1) ?? 50;
  const macd = computeMacdSeries(closes);
  const macdLine = macd.macdLine.at(-1) ?? 0;
  const macdSignal = macd.signalLine.at(-1) ?? 0;
  const macdHist = macd.histogram.at(-1) ?? 0;
  const bb = computeBollingerSeries(closes, 20, 2);
  const bbUpper = bb.upper.at(-1) ?? price * 1.02;
  const bbMiddle = bb.middle.at(-1) ?? price;
  const bbLower = bb.lower.at(-1) ?? price * 0.98;
  const atr14 = computeAtrSeries(candles, 14).at(-1) ?? price * 0.015;
  const adx14 = computeAdx14(candles);
  const vwap = computeVwapSeries(candles.slice(-48)).at(-1) ?? price;

  const recent = candles.slice(-30);
  const support = Math.min(...recent.map((c) => c.low));
  const resistance = Math.max(...recent.map((c) => c.high));

  // Volatility annualized from log returns (15m bars -> 35040 bars/yr, approximate 96 bars/day)
  const returns: number[] = [];
  for (let i = Math.max(1, closes.length - 40); i < closes.length; i++) {
    if (closes[i - 1] > 0) returns.push(Math.log(closes[i] / closes[i - 1]));
  }
  const meanR = returns.reduce((a, b) => a + b, 0) / Math.max(1, returns.length);
  const variance = returns.reduce((a, r) => a + (r - meanR) ** 2, 0) / Math.max(1, returns.length);
  const volatilityAnnualizedPct = Math.sqrt(variance) * Math.sqrt(35040) * 100;

  // Quant Score (-100 to +100)
  let score = 0;
  if (ema9 > ema21) score += 22;
  else score -= 22;
  if (ema21 > ema50) score += 18;
  else score -= 18;
  if (price > vwap) score += 14;
  else score -= 14;
  if (macdHist > 0) score += 16;
  else score -= 16;
  if (rsi14 > 52 && rsi14 < 72) score += 15;
  else if (rsi14 >= 72) score -= 8;
  else if (rsi14 < 48 && rsi14 > 28) score -= 15;
  else if (rsi14 <= 28) score += 10;

  if (adx14 > 25) score = Math.round(score * 1.15);
  score = Math.max(-100, Math.min(100, Math.round(score)));

  let trendLabel: TechnicalSnapshot['trendLabel'] = 'NEUTRAL';
  if (score >= 55) trendLabel = 'STRONG_BULL';
  else if (score >= 20) trendLabel = 'BULLISH';
  else if (score <= -55) trendLabel = 'STRONG_BEAR';
  else if (score <= -20) trendLabel = 'BEARISH';

  return {
    symbol,
    price,
    ema9,
    ema21,
    ema50,
    sma20,
    rsi14,
    macdLine,
    macdSignal,
    macdHist,
    bbUpper,
    bbMiddle,
    bbLower,
    atr14,
    adx14,
    vwap,
    support,
    resistance,
    quantScore: score,
    volatilityAnnualizedPct: Number.isFinite(volatilityAnnualizedPct) ? volatilityAnnualizedPct : 42,
    trendLabel,
  };
}

export function computePearsonCorrelation(seriesA: number[], seriesB: number[]): number {
  const n = Math.min(seriesA.length, seriesB.length);
  if (n < 5) return 0;
  const a = seriesA.slice(-n);
  const b = seriesB.slice(-n);
  const meanA = a.reduce((s, x) => s + x, 0) / n;
  const meanB = b.reduce((s, x) => s + x, 0) / n;
  let num = 0;
  let denA = 0;
  let denB = 0;
  for (let i = 0; i < n; i++) {
    const da = a[i] - meanA;
    const db = b[i] - meanB;
    num += da * db;
    denA += da * da;
    denB += db * db;
  }
  const denom = Math.sqrt(denA * denB);
  return denom === 0 ? 0 : Math.max(-1, Math.min(1, num / denom));
}

export function runWalkForwardBacktest(
  strategy: StrategyDefinition,
  symbol: string,
  candles: Candle[]
): BacktestReport {
  const closes = candles.map((c) => c.close);
  const emaFast = computeEmaSeries(closes, strategy.emaFast);
  const emaSlow = computeEmaSeries(closes, strategy.emaSlow);
  const rsi = computeRsiSeries(closes, 14);
  const atr = computeAtrSeries(candles, 14);

  const feeRate = 0.0004; // 0.04% Binance Futures fee per side
  const splitIdx = Math.floor(candles.length * 0.7);

  let equity = 10000;
  let peak = equity;
  let maxDd = 0;
  let wins = 0;
  let totalTrades = 0;
  let grossProfit = 0;
  let grossLoss = 0;
  const returns: number[] = [];
  const curve: number[] = [equity];

  let inSampleStartEq = equity;
  let inSampleEndEq = equity;

  let pos: { side: 'LONG' | 'SHORT'; entry: number; sl: number; tp: number } | null = null;

  for (let i = Math.max(strategy.emaSlow, 20); i < candles.length; i++) {
    if (i === splitIdx) inSampleEndEq = equity;
    const c = candles[i];

    if (pos) {
      let exitPrice: number | null = null;
      if (pos.side === 'LONG') {
        if (c.low <= pos.sl) exitPrice = pos.sl;
        else if (c.high >= pos.tp) exitPrice = pos.tp;
      } else {
        if (c.high >= pos.sl) exitPrice = pos.sl;
        else if (c.low <= pos.tp) exitPrice = pos.tp;
      }
      if (exitPrice !== null) {
        const rawRet = pos.side === 'LONG' ? (exitPrice - pos.entry) / pos.entry : (pos.entry - exitPrice) / pos.entry;
        const netRet = rawRet - feeRate * 2;
        const pnl = equity * 0.25 * netRet; // 25% capital per simulated trade
        equity += pnl;
        totalTrades++;
        returns.push(netRet);
        if (pnl >= 0) {
          wins++;
          grossProfit += pnl;
        } else {
          grossLoss += Math.abs(pnl);
        }
        peak = Math.max(peak, equity);
        maxDd = Math.max(maxDd, ((peak - equity) / peak) * 100);
        curve.push(Number(equity.toFixed(2)));
        pos = null;
      }
    } else {
      const fast = emaFast[i];
      const slow = emaSlow[i];
      const r = rsi[i];
      const a = Math.max(atr[i], c.close * 0.005);
      if (fast > slow && r <= strategy.rsiBuyMax) {
        const sl = c.close - a * strategy.stopAtrMult;
        const tp = c.close + (c.close - sl) * strategy.tpRiskReward;
        pos = { side: 'LONG', entry: c.close, sl, tp };
      } else if (fast < slow && r >= strategy.rsiSellMin) {
        const sl = c.close + a * strategy.stopAtrMult;
        const tp = c.close - (sl - c.close) * strategy.tpRiskReward;
        pos = { side: 'SHORT', entry: c.close, sl, tp };
      }
    }
  }

  const totalReturnPct = ((equity - 10000) / 10000) * 100;
  const inSampleReturnPct = ((inSampleEndEq - inSampleStartEq) / inSampleStartEq) * 100;
  const outSampleReturnPct = inSampleEndEq > 0 ? ((equity - inSampleEndEq) / inSampleEndEq) * 100 : 0;
  const meanR = returns.reduce((s, x) => s + x, 0) / Math.max(1, returns.length);
  const stdR = Math.sqrt(returns.reduce((s, x) => s + (x - meanR) ** 2, 0) / Math.max(1, returns.length));
  const sharpe = stdR > 0 ? (meanR / stdR) * Math.sqrt(Math.max(1, totalTrades)) : 0;

  return {
    id: `bt_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
    strategyId: strategy.id,
    strategyName: strategy.name,
    symbol,
    timeframe: strategy.timeframe,
    totalTrades,
    winRatePct: totalTrades > 0 ? (wins / totalTrades) * 100 : 0,
    profitFactor: grossLoss > 0 ? grossProfit / grossLoss : grossProfit > 0 ? 3.5 : 0,
    totalReturnPct,
    maxDrawdownPct: maxDd,
    sharpeRatio: Number(sharpe.toFixed(2)),
    inSampleReturnPct,
    outSampleReturnPct,
    equityCurve: curve.length > 1 ? curve : [10000, equity],
    runAt: Date.now(),
  };
}
