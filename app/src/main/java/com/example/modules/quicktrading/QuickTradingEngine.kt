package com.example.modules.quicktrading

import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.modules.common.ModulePositionDto
import com.example.modules.common.ModuleRealizedStatsDto
import com.example.modules.common.ModulesAccountSummaryDto
import kotlin.math.abs
import kotlin.math.roundToInt

object QuickTradingEngine {
  /** Smallest Default Amount the user may configure (small-balance support). */
  const val MIN_CONFIGURABLE_AMOUNT_USDT = 1.0

  /** Typical Binance USD-M minimum notional; execution raises sub-minimum amounts to the symbol minimum. */
  const val TYPICAL_MIN_NOTIONAL_USDT = 5.0

  /**
   * Effective order notional for a configured amount: amounts below the
   * exchange minimum (e.g. $4.50 on a $4.55 balance) execute at the minimum
   * notional instead of being rejected, provided margin+fees fit the balance.
   */
  fun effectiveNotionalUsdt(amountUsdt: Double): Double =
    maxOf(amountUsdt, TYPICAL_MIN_NOTIONAL_USDT)

  fun analyzeDirection(
    symbol: String,
    candles: List<CandleBar>,
    snapshot: IndicatorSnapshot,
    nowMs: Long = System.currentTimeMillis()
  ): QuickMarketSignal {
    if (candles.size < 12 || snapshot.lastPrice <= 0.0) {
      return QuickMarketSignal(
        symbol = symbol,
        direction = QuickDirection.NEUTRAL,
        confidence = 0,
        score = 0.0,
        rsi14 = snapshot.rsi14,
        macdHistogram = snapshot.macdHistogram,
        emaTrend = "INSUFFICIENT",
        momentumPct = 0.0,
        volumeRatio = snapshot.volumeRatio,
        supportLevel = snapshot.recentSupport,
        resistanceLevel = snapshot.recentResistance,
        rationale = "Waiting for at least 12 live 1m Binance candles to analyze direction.",
        computedAtMs = nowMs
      )
    }

    var score = 0.0
    val reasons = mutableListOf<String>()

    val emaTrend = when {
      snapshot.ema9 > snapshot.ema21 && snapshot.ema21 >= snapshot.ema50 -> {
        score += 2.4
        reasons += "EMA bullish stack"
        "BULLISH"
      }
      snapshot.ema9 < snapshot.ema21 && snapshot.ema21 <= snapshot.ema50 -> {
        score -= 2.4
        reasons += "EMA bearish stack"
        "BEARISH"
      }
      snapshot.ema9 > snapshot.ema21 -> {
        score += 1.2
        reasons += "EMA9 > EMA21"
        "MILD_UP"
      }
      snapshot.ema9 < snapshot.ema21 -> {
        score -= 1.2
        reasons += "EMA9 < EMA21"
        "MILD_DOWN"
      }
      else -> "FLAT"
    }

    when {
      snapshot.rsi14 in 52.0..69.0 -> {
        score += 1.4
        reasons += "RSI ${snapshot.rsi14.roundToInt()} bullish"
      }
      snapshot.rsi14 in 31.0..48.0 -> {
        score -= 1.4
        reasons += "RSI ${snapshot.rsi14.roundToInt()} bearish"
      }
      snapshot.rsi14 > 74.0 -> {
        score -= 1.1
        reasons += "RSI ${snapshot.rsi14.roundToInt()} overbought"
      }
      snapshot.rsi14 < 26.0 -> {
        score += 1.1
        reasons += "RSI ${snapshot.rsi14.roundToInt()} oversold"
      }
    }

    if (snapshot.macdHistogram > 0.0) {
      score += if (snapshot.macdLine > snapshot.macdSignal) 1.6 else 0.7
      reasons += "MACD+"
    } else if (snapshot.macdHistogram < 0.0) {
      score -= if (snapshot.macdLine < snapshot.macdSignal) 1.6 else 0.7
      reasons += "MACD-"
    }

    val recent = candles.takeLast(4)
    val baseClose = recent.first().close
    val lastClose = recent.last().close
    val momentumPct = if (baseClose > 0.0) ((lastClose - baseClose) / baseClose) * 100.0 else 0.0
    when {
      momentumPct >= 0.12 -> {
        score += 1.5
        reasons += "3-bar thrust +${"%.2f".format(momentumPct)}%"
      }
      momentumPct <= -0.12 -> {
        score -= 1.5
        reasons += "3-bar thrust ${"%.2f".format(momentumPct)}%"
      }
    }

    if (snapshot.vwap > 0.0) {
      if (snapshot.lastPrice > snapshot.vwap) {
        score += 0.8
        reasons += "Above VWAP"
      } else if (snapshot.lastPrice < snapshot.vwap) {
        score -= 0.8
        reasons += "Below VWAP"
      }
    }

    if (snapshot.volumeRatio >= 1.25) {
      score *= 1.15
      reasons += "Vol ${"%.1f".format(snapshot.volumeRatio)}x"
    }

    val last = snapshot.lastPrice
    if (snapshot.recentResistance > last && (snapshot.recentResistance - last) / last < 0.0012 && score > 0) {
      score -= 0.7
      reasons += "Near resistance"
    } else if (snapshot.recentSupport > 0.0 && last > snapshot.recentSupport && (last - snapshot.recentSupport) / last < 0.0012 && score < 0) {
      score += 0.7
      reasons += "Near support"
    }

    val absScore = abs(score)
    val direction = when {
      score >= 1.2 -> QuickDirection.UP
      score <= -1.2 -> QuickDirection.DOWN
      else -> QuickDirection.NEUTRAL
    }
    val confidence = if (direction == QuickDirection.NEUTRAL) {
      (35 + (absScore * 14.0).roundToInt()).coerceIn(25, 52)
    } else {
      (54 + (absScore * 6.8).roundToInt()).coerceIn(56, 94)
    }

    val rationale = if (reasons.isEmpty()) {
      "Mixed signals — waiting for high-conviction directional momentum."
    } else {
      reasons.take(4).joinToString(" • ")
    }

    return QuickMarketSignal(
      symbol = symbol,
      direction = direction,
      confidence = confidence,
      score = score,
      rsi14 = snapshot.rsi14,
      macdHistogram = snapshot.macdHistogram,
      emaTrend = emaTrend,
      momentumPct = momentumPct,
      volumeRatio = snapshot.volumeRatio,
      supportLevel = snapshot.recentSupport,
      resistanceLevel = snapshot.recentResistance,
      rationale = rationale,
      computedAtMs = nowMs
    )
  }

  /**
   * Strict pre-flight validation before calling real Binance Mainnet backend execution.
   * Returns null if valid, or a clear user-facing blocker message.
   */
  fun validateRealEntry(
    config: QuickTradingConfig,
    account: ModulesAccountSummaryDto,
    activePosition: ModulePositionDto?,
    stats: ModuleRealizedStatsDto,
    direction: QuickDirection,
    amountUsdt: Double,
    entryPrice: Double
  ): String? {
    if (direction == QuickDirection.NEUTRAL) {
      return "Select UP (LONG) or DOWN (SHORT)."
    }
    if (!account.connected) {
      return account.blockerReason ?: "Connect Binance Mainnet API keys on the backend first."
    }
    if (!account.isMainnet) {
      return "Real-money mode requires Binance MAINNET keys (current key is ${account.environment})."
    }
    if (!account.withdrawalsDisabled) {
      return "Safety block: disable Withdrawal permission on your Binance API key."
    }
    if (!account.futuresEnabled) {
      return account.blockerReason ?: "USD-M Futures permission is disabled on your Binance key. Real LONG/SHORT timed positions require Futures trading."
    }
    if (activePosition != null) {
      return "AI Quick Trading allows only ONE active real position at a time (${activePosition.symbol} ${activePosition.side} is open)."
    }
    if (entryPrice <= 0.0 || !entryPrice.isFinite()) {
      return "Waiting for live Binance market price."
    }
    if (amountUsdt < MIN_CONFIGURABLE_AMOUNT_USDT || !amountUsdt.isFinite()) {
      return "Trade amount must be at least $${"%.2f".format(MIN_CONFIGURABLE_AMOUNT_USDT)} USDT."
    }
    val effectiveNotional = effectiveNotionalUsdt(amountUsdt)
    if (effectiveNotional > config.maxTradeAmountUsdt) {
      return "Effective order notional $${"%.2f".format(effectiveNotional)} (Binance minimum) exceeds Quick Trading max trade limit ($${"%.2f".format(config.maxTradeAmountUsdt)})."
    }
    val requiredMarginAndFees = effectiveNotional / config.leverage.coerceAtLeast(1) +
      effectiveNotional * 0.001 // round-trip taker fee estimate
    if (requiredMarginAndFees > account.availableUsdt) {
      return "Insufficient real Binance USDT available margin ($${"%.2f".format(account.availableUsdt)} free, need $${"%.2f".format(requiredMarginAndFees)} margin+fees for $${"%.2f".format(effectiveNotional)} notional)."
    }
    if (config.maxDailyLossUsdt > 0.0 && stats.todayRealizedPnlUsdt <= -config.maxDailyLossUsdt) {
      return "Daily loss limit reached ($${"%.2f".format(stats.todayRealizedPnlUsdt)}). Trading paused for safety."
    }
    return null
  }

  fun shouldAutoEnter(
    config: QuickTradingConfig,
    account: ModulesAccountSummaryDto,
    signal: QuickMarketSignal?,
    activePosition: ModulePositionDto?,
    stats: ModuleRealizedStatsDto,
    lastAutoTradeAtMs: Long,
    nowMs: Long
  ): Boolean {
    if (!config.autoTradeEnabled || signal == null) return false
    if (signal.direction == QuickDirection.NEUTRAL) return false
    if (signal.confidence < config.minAutoConfidence) return false
    val cooldownMs = config.cooldownSeconds.coerceAtLeast(15) * 1000L
    if (lastAutoTradeAtMs > 0L && nowMs - lastAutoTradeAtMs < cooldownMs) return false
    return validateRealEntry(
      config = config,
      account = account,
      activePosition = activePosition,
      stats = stats,
      direction = signal.direction,
      amountUsdt = config.defaultAmountUsdt,
      entryPrice = 1.0
    ) == null
  }

  fun computeUnrealizedPnl(pos: ModulePositionDto, markPrice: Double): Double {
    if (markPrice <= 0.0 || pos.entryPrice <= 0.0 || pos.quantity <= 0.0) return pos.lastUnrealizedPnlUsdt
    return if (pos.side.equals("LONG", ignoreCase = true)) {
      (markPrice - pos.entryPrice) * pos.quantity
    } else {
      (pos.entryPrice - markPrice) * pos.quantity
    }
  }
}
