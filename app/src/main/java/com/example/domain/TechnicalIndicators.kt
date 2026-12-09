package com.example.domain

import kotlin.math.abs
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
  val quantScore: Int = 0
)

object TechnicalIndicators {
  fun computeEma(values: List<Double>, period: Int): List<Double> {
    if (values.isEmpty()) return emptyList()
    val k = 2.0 / (period + 1.0)
    val result = MutableList(values.size) { values[0] }
    for (i in 1 until values.size) {
      result[i] = values[i] * k + result[i - 1] * (1.0 - k)
    }
    return result
  }

  fun computeRsi14(closes: List<Double>): Double {
    if (closes.size < 15) return 50.0
    var gains = 0.0
    var losses = 0.0
    for (i in 1..14) {
      val diff = closes[i] - closes[i - 1]
      if (diff >= 0) gains += diff else losses += abs(diff)
    }
    var avgGain = gains / 14.0
    var avgLoss = losses / 14.0
    for (i in 15 until closes.size) {
      val diff = closes[i] - closes[i - 1]
      val g = if (diff > 0) diff else 0.0
      val l = if (diff < 0) abs(diff) else 0.0
      avgGain = (avgGain * 13.0 + g) / 14.0
      avgLoss = (avgLoss * 13.0 + l) / 14.0
    }
    if (avgLoss == 0.0) return 100.0
    val rs = avgGain / avgLoss
    return 100.0 - (100.0 / (1.0 + rs))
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

  fun computeBollingerBands(closes: List<Double>, period: Int = 20, stdMult: Double = 2.0): Triple<Double, Double, Double> {
    if (closes.isEmpty()) return Triple(0.0, 0.0, 0.0)
    val window = closes.takeLast(period)
    val mid = window.average()
    val variance = if (window.size > 1) {
      window.sumOf { (it - mid) * (it - mid) } / window.size
    } else 0.0
    val std = sqrt(variance)
    return Triple(mid + stdMult * std, mid, mid - stdMult * std)
  }

  fun analyze(symbol: String, candles: List<CandleBar>): IndicatorSnapshot {
    val closes = candles.map { it.close }
    val last = closes.lastOrNull() ?: 0.0
    val ema9 = computeEma(closes, 9).lastOrNull() ?: last
    val ema21 = computeEma(closes, 21).lastOrNull() ?: last
    val ema50 = computeEma(closes, 50).lastOrNull() ?: last
    val ema12 = computeEma(closes, 12)
    val ema26 = computeEma(closes, 26)
    val macdSeries = ema12.mapIndexed { idx, v -> v - (ema26.getOrNull(idx) ?: v) }
    val macdLine = macdSeries.lastOrNull() ?: 0.0
    val macdSignal = computeEma(macdSeries, 9).lastOrNull() ?: 0.0
    val macdHist = macdLine - macdSignal
    val rsi14 = computeRsi14(closes)
    val atr14 = computeAtr14(candles)
    val atrPct = if (last > 0.0) (atr14 / last) * 100.0 else 0.0
    val (bbUpper, _, bbLower) = computeBollingerBands(closes, period = 20, stdMult = 2.0)
    val bbWidth = (bbUpper - bbLower).takeIf { it > 1e-12 } ?: 1.0
    val bbPercentB = ((last - bbLower) / bbWidth).coerceIn(-0.5, 1.5)

    val lookback = candles.takeLast(24)
    val recentSupport = lookback.minOfOrNull { it.low } ?: last
    val recentResistance = lookback.maxOfOrNull { it.high } ?: last

    val recentVol = candles.lastOrNull()?.volume ?: 0.0
    val avgVol = candles.takeLast(20).map { it.volume }.average().takeIf { it > 0 } ?: 1.0
    val volRatio = recentVol / avgVol

    var score = 0
    if (ema9 > ema21) score += 20 else score -= 20
    if (ema21 > ema50) score += 20 else score -= 20
    if (last > ema50) score += 15 else score -= 15
    if (macdHist > 0) score += 15 else score -= 15
    if (rsi14 in 48.0..66.0 && ema9 > ema21) score += 15
    else if (rsi14 in 34.0..52.0 && ema9 < ema21) score -= 15
    else if (rsi14 > 74.0) score -= 15
    else if (rsi14 < 26.0) score += 10
    if (volRatio >= 1.25) {
      score += if (ema9 >= ema21) 15 else -15
    }
    score = score.coerceIn(-100, 100)

    val bias = when {
      ema9 > ema21 && ema21 > ema50 && macdLine > macdSignal -> "BULLISH"
      ema9 < ema21 && ema21 < ema50 && macdLine < macdSignal -> "BEARISH"
      else -> "NEUTRAL"
    }
    return IndicatorSnapshot(
      symbol = symbol,
      lastPrice = last,
      rsi14 = rsi14,
      ema9 = ema9,
      ema21 = ema21,
      ema50 = ema50,
      macdLine = macdLine,
      macdSignal = macdSignal,
      atr14 = atr14,
      volumeRatio = volRatio,
      trendBias = bias,
      macdHistogram = macdHist,
      bbUpper = bbUpper,
      bbLower = bbLower,
      bbPercentB = bbPercentB,
      recentSupport = recentSupport,
      recentResistance = recentResistance,
      atrPct = atrPct,
      quantScore = score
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
    require(candles.size >= 60) { "Need at least 60 candles for walk-forward backtest" }
    val split = (candles.size * 0.7).toInt()
    val inSample = simulate(candles.subList(0, split), fastPeriod, slowPeriod, stopLossPct, takeProfitPct)
    val outStart = max(0, split - 25)
    val outSample = simulate(candles.subList(outStart, candles.size), fastPeriod, slowPeriod, stopLossPct, takeProfitPct)
    val passed = outSample.returnPct > 0.0 && outSample.sharpeRatio >= 0.8 && outSample.maxDrawdownPct <= 15.0 && outSample.tradesCount >= 2
    return WalkForwardSummary(
      strategyName = strategyName,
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
    fastPeriod: Int,
    slowPeriod: Int,
    stopLossPct: Double,
    takeProfitPct: Double
  ): SegmentStats {
    val closes = candles.map { it.close }
    val fast = computeEma(closes, fastPeriod)
    val slow = computeEma(closes, slowPeriod)
    val fee = 0.001
    var equity = 1000.0
    var peak = equity
    var maxDd = 0.0
    var inPos = false
    var entry = 0.0
    var wins = 0
    val returns = mutableListOf<Double>()

    for (i in max(slowPeriod, 15) until candles.size) {
      val c = candles[i]
      if (!inPos) {
        val rsi = computeRsi14(closes.subList(0, i + 1))
        if (fast[i] > slow[i] && fast[i - 1] <= slow[i - 1] && rsi <= 68.0) {
          inPos = true
          entry = c.close * (1.0 + fee)
        }
      } else {
        val sl = entry * (1.0 - stopLossPct / 100.0)
        val tp = entry * (1.0 + takeProfitPct / 100.0)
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
          inPos = false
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
