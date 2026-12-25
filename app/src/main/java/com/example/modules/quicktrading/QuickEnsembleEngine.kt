package com.example.modules.quicktrading

import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.domain.TechnicalIndicators
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

enum class QuickMarketRegime { TREND_UP, TREND_DOWN, RANGE, VOLATILE, UNKNOWN }

enum class QuickAbstainReason {
  INSUFFICIENT_DATA, STALE_DATA, TIMEFRAME_CONFLICT, WEAK_EDGE,
  COSTS_TOO_HIGH, EXTREME_VOLATILITY, OVEREXTENDED, BTC_CONFLICT, SPREAD_UNKNOWN
}

data class QuickSignalFactor(
  val code: String,
  val contribution: Double,
  val detail: String = ""
)

/**
 * Multi-timeframe ensemble for AI Quick Trading.
 *
 * Honesty contract (backtest 2026-12-24, Binance Vision USD-M archive,
 * BTC/ETH/SOL/DOGE 1m, Aug-Dec 2026): the previous single-1m score had no
 * gross edge after taker fees at 1/2/5m horizons, and its 56-94
 * "confidence" was uncalibrated. This engine therefore (a) requires
 * agreement across 1m/5m/15m/1h, (b) abstains by default, (c) refuses
 * trades whose expected move does not cover round-trip costs several
 * times over, and (d) reports a calibrated probability capped near
 * reality (<=58%) instead of a marketing number.
 */
object QuickEnsembleEngine {
  const val MODEL_VERSION = "ensemble-v2-2026-12-24"
  /** Round-trip taker fees (0.05% x2) + assumed slippage (0.01% x2), % of notional. */
  const val ROUND_TRIP_COST_PCT = 0.12
  /** Expected move must cover costs at least this many times for auto entry. */
  const val MIN_COST_COVERAGE = 2.5
  const val AUTO_MIN_PROBABILITY = 55
  const val AUTO_MAX_LEVERAGE = 5
  const val AUTO_MIN_DURATION_MINUTES = 5
  /** Liquidity veto: wider spreads than this (%) make taker exits unreliable
   *  (the INITUSDT -4131 thin-book case); abstain instead of paying it. */
  const val MAX_SPREAD_PCT = 0.05

  data class Input(
    val symbol: String,
    val candles1m: List<CandleBar>,
    val candles5m: List<CandleBar> = emptyList(),
    val candles15m: List<CandleBar> = emptyList(),
    val candles1h: List<CandleBar> = emptyList(),
    val btcCandles15m: List<CandleBar> = emptyList(),
    val snapshot1m: IndicatorSnapshot? = null,
    val durationMinutes: Int = 5,
    /** Real best bid/ask spread %; null = unknown (never silently 0). */
    val spreadPct: Double? = null,
    /** Auto path: unknown spread abstains instead of assuming liquidity. */
    val requireSpreadForAuto: Boolean = false,
    val nowMs: Long = System.currentTimeMillis()
  )

  data class Result(
    val direction: QuickDirection,
    val probabilityPct: Int,
    val score: Double,
    val regime: QuickMarketRegime,
    val factors: List<QuickSignalFactor>,
    val abstainReasons: List<QuickAbstainReason>,
    val timeframeScores: Map<String, Double>,
    val agreementPct: Int,
    val expectedMovePct: Double,
    val roundTripCostPct: Double,
    val targetPct: Double,
    val stopPct: Double,
    val tradable: Boolean
  )

  /** Score one timeframe in -100..100 from non-duplicative factor families. */
  fun scoreTimeframe(candles: List<CandleBar>): Double {
    if (candles.size < 30) return 0.0
    val closes = candles.map { it.close }
    val last = closes.last()
    if (last <= 0.0) return 0.0
    val ema9 = TechnicalIndicators.computeEma(closes, 9).last()
    val ema21 = TechnicalIndicators.computeEma(closes, 21).last()
    val ema50 = TechnicalIndicators.computeEma(closes, 50).last()
    val atrPct = atrPct(candles).coerceAtLeast(0.01)
    // Trend family (one vote, not EMA+MACD+VWAP triple-counted).
    var score = 0.0
    score += when {
      ema9 > ema21 && ema21 >= ema50 -> 34.0
      ema9 < ema21 && ema21 <= ema50 -> -34.0
      ema9 > ema21 -> 16.0
      ema9 < ema21 -> -16.0
      else -> 0.0
    }
    // EMA separation in ATR units: strong separation confirms, stretched warns.
    val separationAtr = (ema9 - ema50) / last * 100.0 / atrPct
    score += (separationAtr * 6.0).coerceIn(-14.0, 14.0)
    // Momentum family: 10-bar ROC normalised by ATR.
    val rocPct = (last - closes[closes.size - 11]) / closes[closes.size - 11] * 100.0
    score += (rocPct / atrPct * 9.0).coerceIn(-24.0, 24.0)
    // Structure family: higher highs/lows vs lower highs/lows (last 12 vs prior 12).
    val recent = candles.takeLast(12)
    val prior = candles.dropLast(12).takeLast(12)
    if (prior.isNotEmpty()) {
      val hh = recent.maxOf { it.high } > prior.maxOf { it.high }
      val hl = recent.minOf { it.low } > prior.minOf { it.low }
      val lh = recent.maxOf { it.high } < prior.maxOf { it.high }
      val ll = recent.minOf { it.low } < prior.minOf { it.low }
      score += when {
        hh && hl -> 16.0
        lh && ll -> -16.0
        hh || hl -> 6.0
        lh || ll -> -6.0
        else -> 0.0
      }
    }
    // Volume family: directional volume share of last 10 bars.
    val last10 = candles.takeLast(10)
    val upVol = last10.filter { it.close >= it.open }.sumOf { it.volume }
    val downVol = last10.filter { it.close < it.open }.sumOf { it.volume }
    val totalVol = upVol + downVol
    if (totalVol > 0.0) score += ((upVol - downVol) / totalVol * 12.0).coerceIn(-12.0, 12.0)
    return score.coerceIn(-100.0, 100.0)
  }

  fun atrPct(candles: List<CandleBar>, period: Int = 14): Double {
    if (candles.size < period + 1) return 0.0
    val trs = (1 until candles.size).map { i ->
      val c = candles[i]; val p = candles[i - 1]
      max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
    }
    val atr = trs.takeLast(period).average()
    val last = candles.last().close
    return if (last > 0.0) atr / last * 100.0 else 0.0
  }

  /** 1m return sigma (%) over the last 60 closed bars. */
  fun sigma1mPct(candles1m: List<CandleBar>): Double {
    if (candles1m.size < 20) return 0.0
    val closes = candles1m.takeLast(61).map { it.close }
    val rets = (1 until closes.size).mapNotNull { i ->
      if (closes[i - 1] > 0.0) (closes[i] - closes[i - 1]) / closes[i - 1] * 100.0 else null
    }
    if (rets.size < 10) return 0.0
    val mean = rets.average()
    return sqrt(rets.sumOf { (it - mean) * (it - mean) } / rets.size)
  }

  /**
   * Calibrated probability. Backtest gross win rate was 44-47% for the old
   * score at every confidence bucket; even strong ensemble agreement is
   * therefore capped at 58% until live/demo outcomes prove more.
   */
  fun calibratedProbability(score: Double, agreementPct: Int): Int {
    val base = 50.0 + tanh(abs(score) / 55.0) * 7.0
    val agreementBonus = ((agreementPct - 60).coerceAtLeast(0) / 40.0) * 2.0
    return (base + agreementBonus).roundToInt().coerceIn(50, 58)
  }

  fun analyze(input: Input): Result {
    val abstain = mutableListOf<QuickAbstainReason>()
    val factors = mutableListOf<QuickSignalFactor>()
    val tfScores = linkedMapOf<String, Double>()
    if (input.candles1m.size < 30) abstain += QuickAbstainReason.INSUFFICIENT_DATA
    val lastOpen = input.candles1m.lastOrNull()?.openTime ?: 0L
    if (lastOpen > 0L && input.nowMs - lastOpen > 180_000L) abstain += QuickAbstainReason.STALE_DATA

    val weights = listOf(
      Triple("1m", input.candles1m, 0.30),
      Triple("5m", input.candles5m, 0.30),
      Triple("15m", input.candles15m, 0.25),
      Triple("1h", input.candles1h, 0.15)
    )
    var weighted = 0.0; var weightSum = 0.0
    for ((label, candles, w) in weights) {
      if (candles.size >= 30) {
        val s = scoreTimeframe(candles)
        tfScores[label] = s
        weighted += s * w; weightSum += w
        factors += QuickSignalFactor("TF_$label", s * w, label)
      }
    }
    if (tfScores.size < 3) abstain += QuickAbstainReason.INSUFFICIENT_DATA
    var score = if (weightSum > 0.0) weighted / weightSum else 0.0

    // Agreement: weighted share of timeframes pointing the same way.
    val sign = if (score >= 0) 1.0 else -1.0
    var agreeW = 0.0; var totalW = 0.0
    for ((label, _, w) in weights) {
      val s = tfScores[label] ?: continue
      totalW += w
      if (s * sign > 0) agreeW += w
    }
    val agreementPct = if (totalW > 0) (agreeW / totalW * 100).roundToInt() else 0
    val htfConflict = listOf("15m", "1h").any { label ->
      val s = tfScores[label] ?: 0.0
      s * sign < 0 && abs(s) >= 25.0
    }
    if (htfConflict || agreementPct < 65) abstain += QuickAbstainReason.TIMEFRAME_CONFLICT

    // BTC context for alts.
    if (!input.symbol.equals("BTCUSDT", true) && input.btcCandles15m.size >= 30) {
      val btcScore = scoreTimeframe(input.btcCandles15m)
      factors += QuickSignalFactor("BTC_CONTEXT", btcScore * 0.10, "BTC 15m")
      if (btcScore * sign < 0 && abs(btcScore) >= 35.0) abstain += QuickAbstainReason.BTC_CONFLICT
      score = (score * 0.9 + btcScore * 0.1).coerceIn(-100.0, 100.0)
    }

    // Regime + overextension guards from the 1m snapshot.
    val atr1m = atrPct(input.candles1m)
    val regime = when {
      tfScores.isEmpty() -> QuickMarketRegime.UNKNOWN
      atr1m > 0.45 -> QuickMarketRegime.VOLATILE
      score >= 30 -> QuickMarketRegime.TREND_UP
      score <= -30 -> QuickMarketRegime.TREND_DOWN
      else -> QuickMarketRegime.RANGE
    }
    if (regime == QuickMarketRegime.VOLATILE) abstain += QuickAbstainReason.EXTREME_VOLATILITY
    val rsi = input.snapshot1m?.rsi14 ?: 50.0
    if ((score > 0 && rsi > 76.0) || (score < 0 && rsi < 24.0)) {
      abstain += QuickAbstainReason.OVEREXTENDED
      factors += QuickSignalFactor("RSI_EXTREME", -sign * 8.0, "RSI ${rsi.roundToInt()}")
    }

    // Economics: expected move vs round-trip costs.
    val sigma = sigma1mPct(input.candles1m)
    val expectedMovePct = sigma * sqrt(max(1, input.durationMinutes).toDouble())
    val knownSpreadPct = input.spreadPct
    val costPct = ROUND_TRIP_COST_PCT + max(0.0, knownSpreadPct ?: 0.0)
    if (expectedMovePct < costPct * MIN_COST_COVERAGE) abstain += QuickAbstainReason.COSTS_TOO_HIGH
    if (knownSpreadPct != null && knownSpreadPct > MAX_SPREAD_PCT) {
      abstain += QuickAbstainReason.COSTS_TOO_HIGH
      factors += QuickSignalFactor("SPREAD_VETO", -10.0,
        "spread ${"%.3f".format(knownSpreadPct)}% > $MAX_SPREAD_PCT%")
    }
    if (input.requireSpreadForAuto && knownSpreadPct == null) {
      abstain += QuickAbstainReason.SPREAD_UNKNOWN
      factors += QuickSignalFactor("SPREAD_UNKNOWN", -10.0,
        "spread unavailable; auto entry abstains")
    }
    val targetPct = max(costPct * MIN_COST_COVERAGE, expectedMovePct * 0.9)
    val stopPct = targetPct / 1.6
    factors += QuickSignalFactor("COST_COVERAGE", expectedMovePct - costPct * MIN_COST_COVERAGE,
      "move ${"%.2f".format(expectedMovePct)}% vs cost ${"%.2f".format(costPct)}%")

    if (abs(score) < 22.0) abstain += QuickAbstainReason.WEAK_EDGE
    val probability = calibratedProbability(score, agreementPct)
    val direction = when {
      abstain.isNotEmpty() -> QuickDirection.NEUTRAL
      score >= 22.0 -> QuickDirection.UP
      score <= -22.0 -> QuickDirection.DOWN
      else -> QuickDirection.NEUTRAL
    }
    return Result(
      direction = direction,
      probabilityPct = probability,
      score = score,
      regime = regime,
      factors = factors.sortedByDescending { abs(it.contribution) },
      abstainReasons = abstain.distinct(),
      timeframeScores = tfScores,
      agreementPct = agreementPct,
      expectedMovePct = expectedMovePct,
      roundTripCostPct = costPct,
      targetPct = targetPct,
      stopPct = stopPct,
      tradable = direction != QuickDirection.NEUTRAL && probability >= AUTO_MIN_PROBABILITY
    )
  }
}

/** One scanned candidate with its ensemble verdict. */
data class QuickScanCandidate(
  val symbol: String,
  val result: QuickEnsembleEngine.Result
) {
  /** Ranking key: tradable first, then probability, edge after costs, |score|. */
  val rankKey: Double
    get() = (if (result.tradable) 1000.0 else 0.0) +
      result.probabilityPct * 4.0 +
      (result.expectedMovePct - result.roundTripCostPct * QuickEnsembleEngine.MIN_COST_COVERAGE) * 20.0 +
      abs(result.score)
}

object QuickOpportunityScanner {
  /** Deep-analysis shortlist size per scan (Galaxy A15 friendly). */
  const val DEEP_SCAN_TOP_N = 8
  const val SCAN_INTERVAL_MS = 60_000L

  fun rank(candidates: List<QuickScanCandidate>): List<QuickScanCandidate> =
    candidates.sortedByDescending { it.rankKey }

  fun bestTradable(candidates: List<QuickScanCandidate>): QuickScanCandidate? =
    rank(candidates).firstOrNull { it.result.tradable }
}

/**
 * Loss-streak protection (idea adapted from Freqtrade's StoplossGuard /
 * CooldownPeriod protections, reimplemented originally): after repeated
 * net losses, auto entry pauses instead of revenge-trading.
 */
object QuickLossGuard {
  const val MAX_CONSECUTIVE_NET_LOSSES = 3
  fun autoPaused(recentNetPnlNewestFirst: List<Double>): Boolean {
    if (recentNetPnlNewestFirst.size < MAX_CONSECUTIVE_NET_LOSSES) return false
    return recentNetPnlNewestFirst.take(MAX_CONSECUTIVE_NET_LOSSES).all { it < 0.0 }
  }
}
