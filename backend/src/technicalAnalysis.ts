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
  volumeSurgeRatio: number;
  trendBias: "BULLISH" | "BEARISH" | "NEUTRAL";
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

export function buildTechnicalSnapshot(
  symbol: string,
  candles: OHLCVCandle[],
  change24hPct: number,
  quoteVolume24h: number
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

  const ema9 = Number((ema9Series[ema9Series.length - 1] ?? lastPrice).toFixed(4));
  const ema21 = Number((ema21Series[ema21Series.length - 1] ?? lastPrice).toFixed(4));
  const ema50 = Number((ema50Series[ema50Series.length - 1] ?? lastPrice).toFixed(4));
  const macdLine = Number((macdSeries[macdSeries.length - 1] ?? 0).toFixed(4));
  const macdSignal = Number((signalSeries[signalSeries.length - 1] ?? 0).toFixed(4));
  const rsi14 = computeRsi14(closes);
  const atr14 = computeAtr14(candles);
  const atrPct = lastPrice > 0 ? Number(((atr14 / lastPrice) * 100).toFixed(2)) : 0;

  const volumes = candles.map((c) => c.volume);
  const recentVol = volumes[volumes.length - 1] ?? 0;
  const avgVol =
    volumes.slice(-20).reduce((a, b) => a + b, 0) / Math.max(1, Math.min(20, volumes.length));
  const volumeSurgeRatio = avgVol > 0 ? Number((recentVol / avgVol).toFixed(2)) : 1;

  let trendBias: "BULLISH" | "BEARISH" | "NEUTRAL" = "NEUTRAL";
  if (ema9 > ema21 && ema21 > ema50 && macdLine > macdSignal) trendBias = "BULLISH";
  else if (ema9 < ema21 && ema21 < ema50 && macdLine < macdSignal) trendBias = "BEARISH";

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
    volumeSurgeRatio,
    trendBias,
  };
}
