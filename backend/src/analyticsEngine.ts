import { OHLCVCandle, computeEmaSeries, computeRsi14 } from "./technicalAnalysis";

export interface BacktestParams {
  strategyName: string;
  symbol: string;
  timeframe: string;
  fastEma: number;
  slowEma: number;
  rsiBuyMax: number;
  stopLossPct: number;
  takeProfitPct: number;
}

export interface BacktestResult {
  strategyName: string;
  symbol: string;
  timeframe: string;
  inSampleReturnPct: number;
  outOfSampleReturnPct: number;
  winRatePct: number;
  maxDrawdownPct: number;
  sharpeRatio: number;
  tradesCount: number;
  walkForwardPassed: boolean;
  notes: string;
}

const FEE_RATE = 0.0004; // 0.04% Binance USD-M Futures taker fee per side

export function runWalkForwardBacktest(
  candles: OHLCVCandle[],
  params: BacktestParams
): BacktestResult {
  if (candles.length < 60) {
    throw new Error("At least 60 historical Futures candles are required for walk-forward validation.");
  }

  const splitIndex = Math.floor(candles.length * 0.7);
  const inSample = simulateSegment(candles.slice(0, splitIndex), params);
  const outSample = simulateSegment(candles.slice(splitIndex - 30), params);

  const walkForwardPassed =
    outSample.returnPct > 0 &&
    outSample.sharpeRatio >= 0.8 &&
    outSample.maxDrawdownPct <= 15 &&
    outSample.tradesCount >= 3;

  const notes = walkForwardPassed
    ? "USD-M Futures out-of-sample walk-forward check passed (0.04% taker fee). Ready for Paper Futures promotion."
    : "Out-of-sample Futures metrics did not clear Sharpe >= 0.8 & positive expectancy threshold.";

  return {
    strategyName: params.strategyName,
    symbol: params.symbol,
    timeframe: params.timeframe,
    inSampleReturnPct: Number(inSample.returnPct.toFixed(2)),
    outOfSampleReturnPct: Number(outSample.returnPct.toFixed(2)),
    winRatePct: Number(outSample.winRatePct.toFixed(2)),
    maxDrawdownPct: Number(outSample.maxDrawdownPct.toFixed(2)),
    sharpeRatio: Number(outSample.sharpeRatio.toFixed(2)),
    tradesCount: inSample.tradesCount + outSample.tradesCount,
    walkForwardPassed,
    notes,
  };
}

function simulateSegment(candles: OHLCVCandle[], params: BacktestParams): {
  returnPct: number;
  winRatePct: number;
  maxDrawdownPct: number;
  sharpeRatio: number;
  tradesCount: number;
} {
  const closes = candles.map((c) => c.close);
  const fast = computeEmaSeries(closes, params.fastEma);
  const slow = computeEmaSeries(closes, params.slowEma);

  let equity = 1000.0;
  let peakEquity = equity;
  let maxDrawdownPct = 0;
  let positionSide: "NONE" | "LONG" | "SHORT" = "NONE";
  let entryPrice = 0;
  let wins = 0;
  let tradesCount = 0;
  const tradeReturns: number[] = [];
  const rsiSellMin = Math.max(25, 100 - params.rsiBuyMax);

  for (let i = Math.max(params.slowEma, 20); i < candles.length; i++) {
    const price = candles[i].close;
    const rsi = computeRsi14(closes.slice(0, i + 1));

    if (positionSide === "NONE") {
      if (fast[i] > slow[i] && fast[i - 1] <= slow[i - 1] && rsi <= params.rsiBuyMax) {
        positionSide = "LONG";
        entryPrice = price * (1 + FEE_RATE);
      } else if (fast[i] < slow[i] && fast[i - 1] >= slow[i - 1] && rsi >= rsiSellMin) {
        positionSide = "SHORT";
        entryPrice = price * (1 - FEE_RATE);
      }
    } else if (positionSide === "LONG") {
      const stopPrice = entryPrice * (1 - params.stopLossPct / 100);
      const takePrice = entryPrice * (1 + params.takeProfitPct / 100);
      let exitPrice: number | null = null;

      if (candles[i].low <= stopPrice) exitPrice = stopPrice * (1 - FEE_RATE);
      else if (candles[i].high >= takePrice) exitPrice = takePrice * (1 - FEE_RATE);
      else if (fast[i] < slow[i]) exitPrice = price * (1 - FEE_RATE);

      if (exitPrice !== null) {
        const ret = (exitPrice - entryPrice) / entryPrice;
        equity *= 1 + ret;
        tradeReturns.push(ret);
        tradesCount += 1;
        if (ret > 0) wins += 1;
        if (equity > peakEquity) peakEquity = equity;
        const dd = ((peakEquity - equity) / peakEquity) * 100;
        if (dd > maxDrawdownPct) maxDrawdownPct = dd;
        positionSide = "NONE";
      }
    } else {
      const stopPrice = entryPrice * (1 + params.stopLossPct / 100);
      const takePrice = entryPrice * (1 - params.takeProfitPct / 100);
      let exitPrice: number | null = null;

      if (candles[i].high >= stopPrice) exitPrice = stopPrice * (1 + FEE_RATE);
      else if (candles[i].low <= takePrice) exitPrice = takePrice * (1 + FEE_RATE);
      else if (fast[i] > slow[i]) exitPrice = price * (1 + FEE_RATE);

      if (exitPrice !== null) {
        const ret = (entryPrice - exitPrice) / entryPrice;
        equity *= 1 + ret;
        tradeReturns.push(ret);
        tradesCount += 1;
        if (ret > 0) wins += 1;
        if (equity > peakEquity) peakEquity = equity;
        const dd = ((peakEquity - equity) / peakEquity) * 100;
        if (dd > maxDrawdownPct) maxDrawdownPct = dd;
        positionSide = "NONE";
      }
    }
  }

  const returnPct = ((equity - 1000) / 1000) * 100;
  const winRatePct = tradesCount > 0 ? (wins / tradesCount) * 100 : 0;
  const avg =
    tradeReturns.length > 0
      ? tradeReturns.reduce((a, b) => a + b, 0) / tradeReturns.length
      : 0;
  const variance =
    tradeReturns.length > 1
      ? tradeReturns.reduce((a, r) => a + (r - avg) ** 2, 0) / (tradeReturns.length - 1)
      : 0;
  const std = Math.sqrt(variance);
  const sharpeRatio = std > 0 ? (avg / std) * Math.sqrt(tradeReturns.length) : 0;

  return {
    returnPct,
    winRatePct,
    maxDrawdownPct,
    sharpeRatio,
    tradesCount,
  };
}
