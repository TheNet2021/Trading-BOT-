package com.example.modules.quicktrading

import com.example.data.remote.BinanceEnvironment
import com.example.data.repository.QuickMarketOption
import com.example.domain.AppStrings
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
   * Auto probability threshold range. 58 is the ensemble's capped maximum
   * estimated probability — claiming a higher threshold would be dishonest,
   * and a 0-100 slider made everything above 58 a dead zone that snapped
   * back to 58 on save. The slider/field live exactly in this range.
   */
  const val MIN_AUTO_CONFIDENCE = 50
  const val MAX_AUTO_CONFIDENCE = 58

  /**
   * Effective Quick duration: 1m is manual Testnet practice only. Auto
   * (any environment) keeps a 5-minute minimum so the cost gate is never
   * weakened; manual Mainnet 1m is raised to 5m.
   */
  fun effectiveDuration(
    requested: QuickTradeDuration,
    isAuto: Boolean,
    isTestnet: Boolean
  ): QuickTradeDuration = when {
    isAuto && requested.minutes < 5 -> QuickTradeDuration.FIVE_MIN
    !isAuto && !isTestnet && requested == QuickTradeDuration.ONE_MIN ->
      QuickTradeDuration.FIVE_MIN
    else -> requested
  }

  fun clampAutoConfidence(value: Int): Int =
    value.coerceIn(MIN_AUTO_CONFIDENCE, MAX_AUTO_CONFIDENCE)

  /** Suggested (never silently applied) risk limits for a balance. */
  fun suggestedMaxTradeUsdt(availableUsdt: Double): Double =
    if (availableUsdt > 0.0) maxOf(TYPICAL_MIN_NOTIONAL_USDT, availableUsdt * 2.0) else TYPICAL_MIN_NOTIONAL_USDT

  fun suggestedMaxDailyLossUsdt(availableUsdt: Double): Double =
    if (availableUsdt > 0.0) maxOf(0.10, availableUsdt * 0.05) else 0.10

  /** True when configured limits dwarf the actual balance (e.g. 100/100 on $4.55). */
  fun riskLimitsDwarfBalance(maxTradeUsdt: Double, maxDailyLossUsdt: Double, availableUsdt: Double): Boolean =
    availableUsdt > 0.0 &&
      (maxDailyLossUsdt > availableUsdt * 0.20 || maxTradeUsdt > availableUsdt * 5.0)

  /**
   * Effective order notional for a configured amount: amounts below the
   * exchange minimum (e.g. $4.50 on a $4.55 balance) execute at the minimum
   * notional instead of being rejected, provided margin+fees fit the balance.
   */
  fun effectiveNotionalUsdt(amountUsdt: Double): Double =
    maxOf(amountUsdt, TYPICAL_MIN_NOTIONAL_USDT)

  /** Effective notional for a concrete symbol (step-aligned minimum). */
  fun effectiveNotionalUsdt(amountUsdt: Double, option: QuickMarketOption?): Double =
    if (option == null) effectiveNotionalUsdt(amountUsdt)
    else maxOf(amountUsdt, QuickMarketCatalog.effectiveMinNotionalUsdt(option))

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
    entryPrice: Double,
    environment: BinanceEnvironment = BinanceEnvironment.MAINNET,
    marketOption: QuickMarketOption? = null,
    strings: AppStrings? = null
  ): String? {
    if (direction == QuickDirection.NEUTRAL) {
      return "Select UP (LONG) or DOWN (SHORT)."
    }
    if (!account.connected) {
      return account.blockerReason
        ?: "Connect Binance ${environment.name} API keys first."
    }
    // Unknown or mismatched environment blocks execution — never guessed.
    if (!account.environment.equals(environment.name, ignoreCase = true)) {
      return "Environment mismatch: Quick Trading is set to ${environment.name} but the connected " +
        "account reports '${account.environment.ifBlank { "UNKNOWN" }}'. Refusing to trade."
    }
    if (environment == BinanceEnvironment.MAINNET && !account.isMainnet) {
      return "Real-money mode requires Binance MAINNET keys (current key is ${account.environment})."
    }
    if (!account.withdrawalsDisabled) {
      return "Safety block: disable Withdrawal permission on your Binance API key."
    }
    if (!account.futuresEnabled) {
      return account.blockerReason ?: "USD-M Futures permission is disabled on your Binance key. Real LONG/SHORT timed positions require Futures trading."
    }
    if (activePosition != null) {
      return strings?.quickRejectActivePosition
        ?.replace("{symbol}", activePosition.symbol)
        ?.replace("{side}", activePosition.side)
        ?: "AI Quick Trading allows only ONE active real position at a time (${activePosition.symbol} ${activePosition.side} is open)."
    }
    if (entryPrice <= 0.0 || !entryPrice.isFinite()) {
      return "Waiting for live Binance market price."
    }
    if (amountUsdt < MIN_CONFIGURABLE_AMOUNT_USDT || !amountUsdt.isFinite()) {
      return "Trade amount must be at least $${"%.2f".format(MIN_CONFIGURABLE_AMOUNT_USDT)} USDT."
    }
    val symbolMinNotional = marketOption?.let { QuickMarketCatalog.effectiveMinNotionalUsdt(it) }
    if (symbolMinNotional != null &&
      amountUsdt < symbolMinNotional &&
      symbolMinNotional > QuickMarketCatalog.SMALL_ACCOUNT_BUMP_MAX_NOTIONAL_USDT
    ) {
      return strings?.quickRejectMinTooLarge
        ?.replace("{amount}", "%.2f".format(amountUsdt))
        ?.replace("{symbol}", marketOption.symbol)
        ?.replace("{min}", "%.2f".format(symbolMinNotional))
        ?: ("Order notional $${"%.2f".format(amountUsdt)} is below Binance MIN_NOTIONAL " +
          "($${"%.2f".format(symbolMinNotional)}) for ${marketOption.symbol}, which is too large " +
          "to auto-raise for a small balance. Increase the amount.")
    }
    val effectiveNotional = effectiveNotionalUsdt(amountUsdt, marketOption)
    if (effectiveNotional > config.maxTradeAmountUsdt) {
      return strings?.quickRejectMaxTrade
        ?.replace("{amount}", "%.2f".format(amountUsdt))
        ?.replace("{effective}", "%.2f".format(effectiveNotional))
        ?.replace("{max}", "%.2f".format(config.maxTradeAmountUsdt))
        ?: "Effective order notional $${"%.2f".format(effectiveNotional)} (Binance minimum) exceeds Quick Trading max trade limit ($${"%.2f".format(config.maxTradeAmountUsdt)})."
    }
    val requiredMarginAndFees = effectiveNotional / config.leverage.coerceAtLeast(1) +
      effectiveNotional * 0.001 // round-trip taker fee estimate
    if (requiredMarginAndFees > account.availableUsdt) {
      // Smallest leverage that would make margin+fees fit the free balance.
      val minLev = (1..20).firstOrNull { lev ->
        effectiveNotional / lev + effectiveNotional * 0.001 <= account.availableUsdt
      } ?: 20
      return strings?.quickRejectInsufficientMargin
        ?.replace("{amount}", "%.2f".format(amountUsdt))
        ?.replace("{effective}", "%.2f".format(effectiveNotional))
        ?.replace("{required}", "%.2f".format(requiredMarginAndFees))
        ?.replace("{available}", "%.2f".format(account.availableUsdt))
        ?.replace("{lev}", config.leverage.coerceAtLeast(1).toString())
        ?.replace("{minLev}", minLev.toString())
        ?: "Insufficient Binance ${environment.name} USDT available margin ($${"%.2f".format(account.availableUsdt)} free, need $${"%.2f".format(requiredMarginAndFees)} margin+fees for $${"%.2f".format(effectiveNotional)} notional)."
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
    nowMs: Long,
    environment: BinanceEnvironment = BinanceEnvironment.MAINNET,
    marketOption: QuickMarketOption? = null
  ): Boolean {
    if (!config.autoTradeEnabled || signal == null) return false
    if (signal.direction == QuickDirection.NEUTRAL) return false
    if (signal.confidence < config.minAutoConfidence) return false
    // Ensemble gate: abstention (conflict/costs/volatility) blocks auto entry.
    if (signal.ensemble != null && !signal.ensemble.tradable) return false
    val cooldownMs = config.cooldownSeconds.coerceAtLeast(15) * 1000L
    if (lastAutoTradeAtMs > 0L && nowMs - lastAutoTradeAtMs < cooldownMs) return false
    return validateRealEntry(
      config = config,
      account = account,
      activePosition = activePosition,
      stats = stats,
      direction = signal.direction,
      amountUsdt = config.defaultAmountUsdt,
      entryPrice = marketOption?.lastPrice?.takeIf { it > 0.0 } ?: 1.0,
      environment = environment,
      marketOption = marketOption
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
