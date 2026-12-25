package com.example.domain

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

data class CandleBar(
  val openTime: Long,
  val open: Double,
  val high: Double,
  val low: Double,
  val close: Double,
  val volume: Double
)

data class IndicatorSnapshot(
  val symbol: String,
  val lastPrice: Double,
  val rsi14: Double,
  val ema9: Double,
  val ema21: Double,
  val ema50: Double,
  val sma20: Double = 0.0,
  val vwap: Double = 0.0,
  val macdLine: Double,
  val macdSignal: Double,
  val atr14: Double,
  val volumeRatio: Double,
  val trendBias: String,
  val macdHistogram: Double = 0.0,
  val bbUpper: Double = 0.0,
  val bbLower: Double = 0.0,
  val bbPercentB: Double = 0.5,
  val recentSupport: Double = 0.0,
  val recentResistance: Double = 0.0,
  val atrPct: Double = 0.0,
  val adx14: Double = 20.0,
  val vwapDistancePct: Double = 0.0,
  val emaAlignment: String = "MIXED",
  val setupRegime: String = "RANGE",
  val quantScore: Double = 0.0,
  val priorSupport: Double = 0.0,
  val priorResistance: Double = 0.0,
  val breakoutSignal: String = "NONE",
  val breakoutStrength: Double = 0.0,
  val qualityScore: Double = 0.0
)

fun formatScoreDisplay(score: Double): String {
  val safe = if (score.isFinite()) score else 0.0
  val rounded = kotlin.math.round(safe * 100.0) / 100.0
  return if (rounded % 1.0 == 0.0) {
    rounded.toLong().toString()
  } else {
    String.format(java.util.Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
  }
}

data class BollingerPoint(val upper: Double, val middle: Double, val lower: Double)

data class MacdPoint(val line: Double, val signal: Double, val histogram: Double)

data class VolatilitySnapshot(
  val symbol: String,
  val atr14: Double,
  val atrPct: Double,
  val bbWidthPct: Double,
  val annualizedVolPct: Double,
  val regime: String
)

data class StrategyRuleConfig(
  val name: String = "EMA Cross + RSI Filter",
  val fastEma: Int = 9,
  val slowEma: Int = 21,
  val rsiBuyMax: Double = 68.0,
  val requireMacdPositive: Boolean = true,
  val requirePriceAboveVwap: Boolean = false,
  val stopLossPct: Double = 2.0,
  val takeProfitPct: Double = 4.5
)

data class WalkForwardSummary(
  val strategyName: String,
  val symbol: String,
  val timeframe: String,
  val inSampleReturnPct: Double,
  val outOfSampleReturnPct: Double,
  val winRatePct: Double,
  val maxDrawdownPct: Double,
  val sharpeRatio: Double,
  val tradesCount: Int,
  val walkForwardPassed: Boolean
)

object TechnicalIndicators {
  fun computeEma(values: List<Double>, period: Int): List<Double> {
    if (values.isEmpty()) return emptyList()
    val safePeriod = period.coerceAtLeast(1)
    val k = 2.0 / (safePeriod + 1.0)
    val result = MutableList(values.size) { values[0] }
    for (i in 1 until values.size) {
      result[i] = values[i] * k + result[i - 1] * (1.0 - k)
    }
    return result
  }

  fun computeSma(values: List<Double>, period: Int): List<Double> {
    if (values.isEmpty()) return emptyList()
    val p = period.coerceAtLeast(1)
    var sum = 0.0
    return values.mapIndexed { idx, v ->
      sum += v
      if (idx >= p) sum -= values[idx - p]
      val count = minOf(idx + 1, p)
      sum / count
    }
  }

  fun computeVwap(candles: List<CandleBar>): List<Double> {
    if (candles.isEmpty()) return emptyList()
    var cumPv = 0.0
    var cumVol = 0.0
    return candles.map { bar ->
      val typical = (bar.high + bar.low + bar.close) / 3.0
      val vol = bar.volume.coerceAtLeast(0.0)
      cumPv += typical * vol
      cumVol += vol
      if (cumVol > 0.0) cumPv / cumVol else typical
    }
  }

  fun computeRsiSeries(closes: List<Double>, period: Int = 14): List<Double> {
    if (closes.isEmpty()) return emptyList()
    val result = MutableList(closes.size) { 50.0 }
    if (closes.size <= period) return result
    var gains = 0.0
    var losses = 0.0
    for (i in 1..period) {
      val diff = closes[i] - closes[i - 1]
      if (diff >= 0) gains += diff else losses += abs(diff)
    }
    var avgGain = gains / period
    var avgLoss = losses / period
    result[period] = if (avgLoss == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))
    for (i in (period + 1) until closes.size) {
      val diff = closes[i] - closes[i - 1]
      val g = if (diff > 0) diff else 0.0
      val l = if (diff < 0) abs(diff) else 0.0
      avgGain = (avgGain * (period - 1) + g) / period
      avgLoss = (avgLoss * (period - 1) + l) / period
      result[i] = if (avgLoss == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))
    }
    return result
  }

  fun computeRsi14(closes: List<Double>): Double = computeRsiSeries(closes, 14).lastOrNull() ?: 50.0

  fun computeMacdSeries(closes: List<Double>): List<MacdPoint> {
    if (closes.isEmpty()) return emptyList()
    val ema12 = computeEma(closes, 12)
    val ema26 = computeEma(closes, 26)
    val line = ema12.mapIndexed { idx, v -> v - ema26[idx] }
    val signal = computeEma(line, 9)
    return line.mapIndexed { idx, l ->
      val s = signal[idx]
      MacdPoint(line = l, signal = s, histogram = l - s)
    }
  }

  fun computeBollingerSeries(
    closes: List<Double>,
    period: Int = 20,
    stdMult: Double = 2.0
  ): List<BollingerPoint> {
    if (closes.isEmpty()) return emptyList()
    val p = period.coerceAtLeast(2)
    return closes.indices.map { i ->
      val start = max(0, i - p + 1)
      val window = closes.subList(start, i + 1)
      val mid = window.average()
      val variance = if (window.size > 1) {
        window.sumOf { (it - mid) * (it - mid) } / window.size
      } else 0.0
      val std = sqrt(variance)
      BollingerPoint(mid + stdMult * std, mid, mid - stdMult * std)
    }
  }

  fun computeBollingerBands(
    closes: List<Double>,
    period: Int = 20,
    stdMult: Double = 2.0
  ): Triple<Double, Double, Double> {
    val last = computeBollingerSeries(closes, period, stdMult).lastOrNull()
      ?: return Triple(0.0, 0.0, 0.0)
    return Triple(last.upper, last.middle, last.lower)
  }

  fun computeAtr14(candles: List<CandleBar>): Double {
    if (candles.size < 15) return 0.0
    val trs = ArrayList<Double>(candles.size)
    for (i in 1 until candles.size) {
      val c = candles[i]
      val p = candles[i - 1]
      trs.add(max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close))))
    }
    var atr = trs.take(14).average()
    for (i in 14 until trs.size) {
      atr = (atr * 13.0 + trs[i]) / 14.0
    }
    return atr
  }

  fun computeAdx14(candles: List<CandleBar>, period: Int = 14): Double {
    if (candles.size < period * 2 + 2) return 20.0
    val tr = ArrayList<Double>(candles.size)
    val plusDm = ArrayList<Double>(candles.size)
    val minusDm = ArrayList<Double>(candles.size)
    for (i in 1 until candles.size) {
      val cur = candles[i]
      val prev = candles[i - 1]
      val upMove = cur.high - prev.high
      val downMove = prev.low - cur.low
      plusDm.add(if (upMove > downMove && upMove > 0.0) upMove else 0.0)
      minusDm.add(if (downMove > upMove && downMove > 0.0) downMove else 0.0)
      tr.add(max(cur.high - cur.low, max(abs(cur.high - prev.close), abs(cur.low - prev.close))))
    }
    if (tr.size < period) return 20.0
    var smTr = tr.take(period).sum()
    var smPlus = plusDm.take(period).sum()
    var smMinus = minusDm.take(period).sum()
    val dxList = ArrayList<Double>()
    for (i in period until tr.size) {
      smTr = smTr - (smTr / period) + tr[i]
      smPlus = smPlus - (smPlus / period) + plusDm[i]
      smMinus = smMinus - (smMinus / period) + minusDm[i]
      if (smTr > 1e-12) {
        val pdi = (smPlus / smTr) * 100.0
        val ndi = (smMinus / smTr) * 100.0
        val sum = pdi + ndi
        if (sum > 1e-12) dxList.add((abs(pdi - ndi) / sum) * 100.0)
      }
    }
    if (dxList.isEmpty()) return 20.0
    var adx = dxList.take(minOf(period, dxList.size)).average()
    for (i in period until dxList.size) {
      adx = ((adx * (period - 1)) + dxList[i]) / period
    }
    return adx.coerceIn(0.0, 100.0)
  }

  fun computeVolatility(symbol: String, candles: List<CandleBar>, timeframe: String = "1h"): VolatilitySnapshot {
    if (candles.size < 16) {
      return VolatilitySnapshot(symbol, 0.0, 0.0, 0.0, 0.0, "INSUFFICIENT_DATA")
    }
    val closes = candles.map { it.close }
    val last = closes.last().coerceAtLeast(1e-9)
    val atr14 = computeAtr14(candles)
    val atrPct = (atr14 / last) * 100.0
    val (upper, mid, lower) = computeBollingerBands(closes)
    val bbWidthPct = if (mid > 0.0) ((upper - lower) / mid) * 100.0 else 0.0

    val logReturns = (1 until closes.size).mapNotNull { i ->
      val prev = closes[i - 1]
      val cur = closes[i]
      if (prev > 0.0 && cur > 0.0) ln(cur / prev) else null
    }
    val mean = if (logReturns.isEmpty()) 0.0 else logReturns.average()
    val std = if (logReturns.size > 1) {
      sqrt(logReturns.sumOf { (it - mean) * (it - mean) } / (logReturns.size - 1))
    } else 0.0
    val barsPerYear = when (timeframe) {
      "1m" -> 525_600.0
      "5m" -> 105_120.0
      "15m" -> 35_040.0
      "4h" -> 2_190.0
      "1d" -> 365.0
      else -> 8_760.0
    }
    val annualizedVolPct = std * sqrt(barsPerYear) * 100.0
    val regime = when {
      atrPct < 0.8 -> "LOW"
      atrPct < 2.2 -> "NORMAL"
      atrPct < 4.5 -> "HIGH"
      else -> "EXTREME"
    }
    return VolatilitySnapshot(symbol, atr14, atrPct, bbWidthPct, annualizedVolPct, regime)
  }

  fun computePearsonCorrelationMatrix(
    seriesBySymbol: Map<String, List<CandleBar>>
  ): Map<Pair<String, String>, Double> {
    val returnsMap = seriesBySymbol.mapValues { (_, bars) ->
      val closes = bars.map { it.close }
      (1 until closes.size).map { i ->
        val p = closes[i - 1]
        if (p > 0.0) (closes[i] - p) / p else 0.0
      }
    }
    val symbols = returnsMap.keys.toList()
    val out = linkedMapOf<Pair<String, String>, Double>()
    for (a in symbols) {
      for (b in symbols) {
        if (a == b) {
          out[a to b] = 1.0
        } else {
          val ra = returnsMap[a].orEmpty()
          val rb = returnsMap[b].orEmpty()
          val n = minOf(ra.size, rb.size)
          if (n < 10) {
            out[a to b] = 0.0
          } else {
            val xa = ra.takeLast(n)
            val xb = rb.takeLast(n)
            val ma = xa.average()
            val mb = xb.average()
            var num = 0.0
            var da = 0.0
            var db = 0.0
            for (k in 0 until n) {
              val va = xa[k] - ma
              val vb = xb[k] - mb
              num += va * vb
              da += va * va
              db += vb * vb
            }
            val denom = sqrt(da * db)
            out[a to b] = if (denom > 1e-12) (num / denom).coerceIn(-1.0, 1.0) else 0.0
          }
        }
      }
    }
    return out
  }

  fun analyze(symbol: String, candles: List<CandleBar>): IndicatorSnapshot {
    val closes = candles.map { it.close }
    val last = closes.lastOrNull() ?: 0.0
    val ema9 = computeEma(closes, 9).lastOrNull() ?: last
    val ema21 = computeEma(closes, 21).lastOrNull() ?: last
    val ema50 = computeEma(closes, 50).lastOrNull() ?: last
    val sma20 = computeSma(closes, 20).lastOrNull() ?: last
    val vwap = computeVwap(candles).lastOrNull() ?: last
    val macdPoint = computeMacdSeries(closes).lastOrNull() ?: MacdPoint(0.0, 0.0, 0.0)
    val rsi14 = computeRsi14(closes)
    val atr14 = computeAtr14(candles)
    val adx14 = computeAdx14(candles)
    val atrPct = if (last > 0.0) (atr14 / last) * 100.0 else 0.0
    val vwapDistancePct = if (vwap > 0.0) ((last - vwap) / vwap) * 100.0 else 0.0
    val (bbUpper, _, bbLower) = computeBollingerBands(closes, period = 20, stdMult = 2.0)
    val bbWidth = (bbUpper - bbLower).takeIf { it > 1e-12 } ?: 1.0
    val bbPercentB = ((last - bbLower) / bbWidth).coerceIn(-0.5, 1.5)

    val lookback = candles.takeLast(24)
    val recentSupport = lookback.minOfOrNull { it.low } ?: last
    val recentResistance = lookback.maxOfOrNull { it.high } ?: last

    val priorLookback = if (candles.size > 1) candles.dropLast(1).takeLast(24) else candles
    val priorSupport = priorLookback.minOfOrNull { it.low } ?: last
    val priorResistance = priorLookback.maxOfOrNull { it.high } ?: last

    // Last candle is still forming (volume ~0 at minute start, esp. Demo):
    // compare the last COMPLETED candle with the prior completed average.
    val completed = if (candles.size > 1) candles.dropLast(1) else candles
    val recentVol = completed.lastOrNull()?.volume ?: 0.0
    val avgVol = completed.takeLast(20).map { it.volume }.average().takeIf { it > 0 } ?: 1.0
    val volRatio = recentVol / avgVol
    val prevClose = if (candles.size >= 2) candles[candles.size - 2].close else last

    val breakoutSignal = when {
      priorResistance > 0.0 && last > priorResistance * 1.001 && (volRatio >= 1.15 || prevClose <= priorResistance * 1.002) -> "BULL_BREAKOUT"
      priorSupport > 0.0 && last < priorSupport * 0.999 && (volRatio >= 1.15 || prevClose >= priorSupport * 0.998) -> "BEAR_BREAKOUT"
      else -> "NONE"
    }
    val breakoutStrength = when (breakoutSignal) {
      "BULL_BREAKOUT" -> {
        val distAtr = if (atr14 > 0.0) ((last - priorResistance) / atr14).coerceIn(0.0, 2.5) else 0.5
        kotlin.math.round((45.0 + distAtr * 18.0 + (volRatio.coerceIn(0.5, 2.5) - 0.5) * 15.0).coerceIn(0.0, 100.0) * 10.0) / 10.0
      }
      "BEAR_BREAKOUT" -> {
        val distAtr = if (atr14 > 0.0) ((priorSupport - last) / atr14).coerceIn(0.0, 2.5) else 0.5
        kotlin.math.round((45.0 + distAtr * 18.0 + (volRatio.coerceIn(0.5, 2.5) - 0.5) * 15.0).coerceIn(0.0, 100.0) * 10.0) / 10.0
      }
      else -> 0.0
    }

    val emaAlignment = when {
      ema9 > ema21 && ema21 > ema50 -> "BULL_STACK"
      ema9 < ema21 && ema21 < ema50 -> "BEAR_STACK"
      else -> "MIXED"
    }

    var score = 0.0
    if (ema9 > ema21) score += 18.0 else score -= 18.0
    if (ema21 > ema50) score += 18.0 else score -= 18.0
    if (last > ema50) score += 12.0 else score -= 12.0
    if (last > vwap) score += 10.0 else score -= 10.0
    if (macdPoint.histogram > 0) score += 14.0 else score -= 14.0
    if (rsi14 in 48.0..66.0 && ema9 > ema21) score += 14.0
    else if (rsi14 in 34.0..52.0 && ema9 < ema21) score -= 14.0
    else if (rsi14 > 74.0) score -= 15.0
    else if (rsi14 < 26.0) score += 10.0
    if (volRatio >= 1.25) {
      score += if (ema9 >= ema21) 14.0 else -14.0
    }
    if (adx14 >= 25.0) {
      score += if (emaAlignment == "BULL_STACK") 10.0 else if (emaAlignment == "BEAR_STACK") -10.0 else 0.0
    }
    score = score.coerceIn(-100.0, 100.0)

    val bias = when {
      ema9 > ema21 && ema21 > ema50 && macdPoint.line > macdPoint.signal -> "BULLISH"
      ema9 < ema21 && ema21 < ema50 && macdPoint.line < macdPoint.signal -> "BEARISH"
      else -> "NEUTRAL"
    }
    val setupRegime = when {
      adx14 >= 25.0 && emaAlignment == "BULL_STACK" -> "STRONG_UPTREND"
      adx14 >= 25.0 && emaAlignment == "BEAR_STACK" -> "STRONG_DOWNTREND"
      adx14 >= 18.0 && (bbPercentB < 0.25 || bbPercentB > 0.75) -> "PULLBACK"
      else -> "RANGE"
    }
    val isBull = score >= 0.0
    val trendLayer = ((if (emaAlignment != "MIXED") 14.0 else 6.0) + if (adx14 >= 25.0) 11.0 else if (adx14 >= 18.0) 7.0 else 2.0).coerceIn(0.0, 25.0)
    val techLayer = ((abs(score) / 100.0 * 16.0) + if ((isBull && macdPoint.histogram > 0) || (!isBull && macdPoint.histogram < 0)) 9.0 else 2.0).coerceIn(0.0, 25.0)
    val breakoutLayer = if (breakoutSignal != "NONE") (14.0 + (breakoutStrength / 100.0 * 11.0)).coerceIn(0.0, 25.0) else if ((isBull && last >= vwap) || (!isBull && last <= vwap)) 11.0 else 5.0
    val riskLayer = ((if (atrPct in 0.2..5.0) 18.0 else 9.0) + if (volRatio >= 1.0) 7.0 else 3.0).coerceIn(0.0, 25.0)
    val qualityScore = kotlin.math.round((trendLayer + techLayer + breakoutLayer + riskLayer).coerceIn(0.0, 100.0) * 10.0) / 10.0

    return IndicatorSnapshot(
      symbol = symbol,
      lastPrice = last,
      rsi14 = rsi14,
      ema9 = ema9,
      ema21 = ema21,
      ema50 = ema50,
      sma20 = sma20,
      vwap = vwap,
      macdLine = macdPoint.line,
      macdSignal = macdPoint.signal,
      atr14 = atr14,
      volumeRatio = volRatio,
      trendBias = bias,
      macdHistogram = macdPoint.histogram,
      bbUpper = bbUpper,
      bbLower = bbLower,
      bbPercentB = bbPercentB,
      recentSupport = recentSupport,
      recentResistance = recentResistance,
      atrPct = atrPct,
      adx14 = adx14,
      vwapDistancePct = vwapDistancePct,
      emaAlignment = emaAlignment,
      setupRegime = setupRegime,
      quantScore = score,
      priorSupport = priorSupport,
      priorResistance = priorResistance,
      breakoutSignal = breakoutSignal,
      breakoutStrength = breakoutStrength,
      qualityScore = qualityScore
    )
  }

  fun runWalkForwardSimulation(
    candles: List<CandleBar>,
    strategyName: String,
    symbol: String,
    timeframe: String,
    fastPeriod: Int = 9,
    slowPeriod: Int = 21,
    stopLossPct: Double = 2.0,
    takeProfitPct: Double = 4.5
  ): WalkForwardSummary {
    return runCustomStrategySimulation(
      candles = candles,
      symbol = symbol,
      timeframe = timeframe,
      rule = StrategyRuleConfig(
        name = strategyName,
        fastEma = fastPeriod,
        slowEma = slowPeriod,
        stopLossPct = stopLossPct,
        takeProfitPct = takeProfitPct
      )
    )
  }

  fun runCustomStrategySimulation(
    candles: List<CandleBar>,
    symbol: String,
    timeframe: String,
    rule: StrategyRuleConfig
  ): WalkForwardSummary {
    require(candles.size >= 60) { "Need at least 60 candles for walk-forward backtest" }
    val split = (candles.size * 0.7).toInt()
    val inSample = simulate(candles.subList(0, split), rule)
    val outStart = max(0, split - 25)
    val outSample = simulate(candles.subList(outStart, candles.size), rule)
    val passed = outSample.returnPct > 0.0 &&
      outSample.sharpeRatio >= 0.8 &&
      outSample.maxDrawdownPct <= 15.0 &&
      outSample.tradesCount >= 2
    return WalkForwardSummary(
      strategyName = rule.name,
      symbol = symbol,
      timeframe = timeframe,
      inSampleReturnPct = inSample.returnPct,
      outOfSampleReturnPct = outSample.returnPct,
      winRatePct = outSample.winRatePct,
      maxDrawdownPct = outSample.maxDrawdownPct,
      sharpeRatio = outSample.sharpeRatio,
      tradesCount = inSample.tradesCount + outSample.tradesCount,
      walkForwardPassed = passed
    )
  }

  private data class SegmentStats(
    val returnPct: Double,
    val winRatePct: Double,
    val maxDrawdownPct: Double,
    val sharpeRatio: Double,
    val tradesCount: Int
  )

  private fun simulate(
    candles: List<CandleBar>,
    rule: StrategyRuleConfig
  ): SegmentStats {
    val closes = candles.map { it.close }
    val fast = computeEma(closes, rule.fastEma)
    val slow = computeEma(closes, rule.slowEma)
    val rsiSeries = computeRsiSeries(closes, 14)
    val macdSeries = computeMacdSeries(closes)
    val vwapSeries = computeVwap(candles)

    val fee = 0.0004
    var equity = 1000.0
    var peak = equity
    var maxDd = 0.0
    var posSide = 0 // 0 = flat, 1 = LONG, -1 = SHORT
    var entry = 0.0
    var wins = 0
    val returns = mutableListOf<Double>()

    for (i in max(rule.slowEma, 15) until candles.size) {
      val c = candles[i]
      if (posSide == 0) {
        val bullCross = fast[i] > slow[i] && fast[i - 1] <= slow[i - 1]
        val bearCross = fast[i] < slow[i] && fast[i - 1] >= slow[i - 1]
        val rsiLongOk = rsiSeries[i] <= rule.rsiBuyMax
        val rsiShortOk = rsiSeries[i] >= (100.0 - rule.rsiBuyMax).coerceAtMost(52.0)
        val macdLongOk = !rule.requireMacdPositive || macdSeries[i].histogram >= 0.0
        val macdShortOk = !rule.requireMacdPositive || macdSeries[i].histogram <= 0.0
        val vwapLongOk = !rule.requirePriceAboveVwap || c.close >= vwapSeries[i]
        val vwapShortOk = !rule.requirePriceAboveVwap || c.close <= vwapSeries[i]
        if (bullCross && rsiLongOk && macdLongOk && vwapLongOk) {
          posSide = 1
          entry = c.close * (1.0 + fee)
        } else if (bearCross && rsiShortOk && macdShortOk && vwapShortOk) {
          posSide = -1
          entry = c.close * (1.0 - fee)
        }
      } else if (posSide == 1) {
        val sl = entry * (1.0 - rule.stopLossPct / 100.0)
        val tp = entry * (1.0 + rule.takeProfitPct / 100.0)
        val exit: Double? = when {
          c.low <= sl -> sl * (1.0 - fee)
          c.high >= tp -> tp * (1.0 - fee)
          fast[i] < slow[i] -> c.close * (1.0 - fee)
          else -> null
        }
        if (exit != null) {
          val r = (exit - entry) / entry
          equity *= (1.0 + r)
          returns.add(r)
          if (r > 0) wins++
          if (equity > peak) peak = equity
          val dd = ((peak - equity) / peak) * 100.0
          if (dd > maxDd) maxDd = dd
          posSide = 0
        }
      } else {
        val sl = entry * (1.0 + rule.stopLossPct / 100.0)
        val tp = entry * (1.0 - rule.takeProfitPct / 100.0)
        val exit: Double? = when {
          c.high >= sl -> sl * (1.0 + fee)
          c.low <= tp -> tp * (1.0 + fee)
          fast[i] > slow[i] -> c.close * (1.0 + fee)
          else -> null
        }
        if (exit != null) {
          val r = (entry - exit) / entry
          equity *= (1.0 + r)
          returns.add(r)
          if (r > 0) wins++
          if (equity > peak) peak = equity
          val dd = ((peak - equity) / peak) * 100.0
          if (dd > maxDd) maxDd = dd
          posSide = 0
        }
      }
    }

    val retPct = ((equity - 1000.0) / 1000.0) * 100.0
    val winRate = if (returns.isEmpty()) 0.0 else (wins.toDouble() / returns.size) * 100.0
    val mean = if (returns.isEmpty()) 0.0 else returns.average()
    val std = if (returns.size > 1) {
      sqrt(returns.sumOf { (it - mean) * (it - mean) } / (returns.size - 1))
    } else 0.0
    val sharpe = if (std > 0.0) (mean / std) * sqrt(returns.size.toDouble()) else 0.0
    return SegmentStats(retPct, winRate, maxDd, sharpe, returns.size)
  }
}
