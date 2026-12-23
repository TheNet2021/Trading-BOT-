package com.example.modules.signaltrading

import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.modules.common.ModulePositionDto
import com.example.modules.common.ModuleRealizedStatsDto
import com.example.modules.common.ModulesAccountSummaryDto
import kotlin.math.abs
import kotlin.math.roundToInt

object SignalScannerEngine {

  fun evaluateSignal(
    symbol: String,
    timeframe: SignalTimeframe,
    candles: List<CandleBar>,
    snapshot: IndicatorSnapshot,
    strategy: SignalStrategyConfig,
    nowMs: Long = System.currentTimeMillis()
  ): MarketSignal {
    val entry = snapshot.lastPrice.takeIf { it > 0.0 } ?: candles.lastOrNull()?.close ?: 0.0
    if (candles.size < 20 || entry <= 0.0) {
      return MarketSignal(
        id = "sig_${symbol}_${timeframe.interval}_$nowMs",
        symbol = symbol,
        action = SignalAction.HOLD,
        timeframe = timeframe,
        confidence = 0,
        entryPrice = entry,
        stopLoss = 0.0,
        takeProfit = 0.0,
        riskRewardRatio = 0.0,
        strategyName = strategy.strategyName,
        rsi14 = snapshot.rsi14,
        macdHistogram = snapshot.macdHistogram,
        adx14 = snapshot.adx14,
        trendBias = snapshot.trendBias,
        setupRegime = snapshot.setupRegime,
        vwapDistancePct = snapshot.vwapDistancePct,
        volumeRatio = snapshot.volumeRatio,
        rationale = "Insufficient candle history for scanner.",
        createdAtMs = nowMs
      )
    }

    var score = 0.0
    val notes = mutableListOf<String>()

    val bullEma = snapshot.ema9 > snapshot.ema21 && snapshot.ema21 >= snapshot.ema50
    val bearEma = snapshot.ema9 < snapshot.ema21 && snapshot.ema21 <= snapshot.ema50

    when (strategy.strategyName) {
      "Momentum Breakout" -> {
        if (bullEma) { score += 2.2; notes += "EMA breakout up" }
        if (bearEma) { score -= 2.2; notes += "EMA breakdown" }
        if (snapshot.volumeRatio >= 1.35 && snapshot.macdHistogram > 0) {
          score += 2.2; notes += "High-vol MACD+"
        } else if (snapshot.volumeRatio >= 1.35 && snapshot.macdHistogram < 0) {
          score -= 2.2; notes += "High-vol MACD-"
        }
        if (snapshot.adx14 >= 22.0) { score *= 1.15; notes += "ADX ${snapshot.adx14.roundToInt()}" }
        if (snapshot.bbPercentB > 0.85) { score += 1.0; notes += "Upper BB thrust" }
        if (snapshot.bbPercentB < 0.15) { score -= 1.0; notes += "Lower BB break" }
      }
      "EMA Pullback" -> {
        if (bullEma && snapshot.rsi14 in 42.0..58.0 && snapshot.lastPrice >= snapshot.ema50) {
          score += 3.2; notes += "Bullish pullback to EMA"
        }
        if (bearEma && snapshot.rsi14 in 42.0..58.0 && snapshot.lastPrice <= snapshot.ema50) {
          score -= 3.2; notes += "Bearish pullback to EMA"
        }
        if (snapshot.macdHistogram > 0.0) { score += 1.2; notes += "MACD curl up" }
        if (snapshot.macdHistogram < 0.0) { score -= 1.2; notes += "MACD curl down" }
        if (snapshot.vwapDistancePct in -0.5..0.5 && bullEma) {
          score += 1.0; notes += "VWAP retest support"
        } else if (snapshot.vwapDistancePct in -0.5..0.5 && bearEma) {
          score -= 1.0; notes += "VWAP retest resist"
        }
      }
      "RSI Reversal" -> {
        if (snapshot.rsi14 <= 32.0) { score += 3.0; notes += "Oversold RSI ${snapshot.rsi14.roundToInt()}" }
        else if (snapshot.rsi14 >= 68.0) { score -= 3.0; notes += "Overbought RSI ${snapshot.rsi14.roundToInt()}" }
        if (snapshot.bbPercentB <= 0.1) { score += 1.5; notes += "Below lower BB" }
        if (snapshot.bbPercentB >= 0.9) { score -= 1.5; notes += "Above upper BB" }
        if (snapshot.recentSupport > 0.0 && abs(entry - snapshot.recentSupport) / entry < 0.008) {
          score += 1.1; notes += "At support"
        }
        if (snapshot.recentResistance > 0.0 && abs(snapshot.recentResistance - entry) / entry < 0.008) {
          score -= 1.1; notes += "At resistance"
        }
      }
      else -> {
        if (bullEma) { score += 2.3; notes += "EMA bull stack" }
        else if (bearEma) { score -= 2.3; notes += "EMA bear stack" }
        else if (snapshot.ema9 > snapshot.ema21) { score += 1.0; notes += "EMA9>21" }
        else if (snapshot.ema9 < snapshot.ema21) { score -= 1.0; notes += "EMA9<21" }

        if (snapshot.macdHistogram > 0.0) { score += 1.4; notes += "MACD+" }
        else if (snapshot.macdHistogram < 0.0) { score -= 1.4; notes += "MACD-" }

        when {
          snapshot.rsi14 in 50.0..66.0 -> { score += 1.2; notes += "RSI ${snapshot.rsi14.roundToInt()}" }
          snapshot.rsi14 in 34.0..50.0 -> { score -= 1.2; notes += "RSI ${snapshot.rsi14.roundToInt()}" }
          snapshot.rsi14 < 30.0 -> { score += 1.3; notes += "RSI oversold" }
          snapshot.rsi14 > 70.0 -> { score -= 1.3; notes += "RSI overbought" }
        }
        if (snapshot.vwap > 0.0) {
          if (entry > snapshot.vwap) score += 0.8 else score -= 0.8
        }
        if (snapshot.volumeRatio >= 1.2) { score *= 1.12; notes += "Vol ${"%.1f".format(snapshot.volumeRatio)}x" }
        if (snapshot.adx14 >= 20.0) { score *= 1.1; notes += "ADX ${snapshot.adx14.roundToInt()}" }
      }
    }

    val absScore = abs(score)
    val action = when {
      score >= 2.0 -> SignalAction.BUY
      score <= -2.0 -> SignalAction.SELL
      else -> SignalAction.HOLD
    }

    val rawAtr = snapshot.atr14.takeIf { it > 0.0 && it.isFinite() } ?: (entry * 0.008)
    val safeAtr = rawAtr.coerceIn(entry * 0.0025, entry * 0.045)
    val slDist = safeAtr * strategy.atrSlMultiplier.coerceIn(0.6, 5.0)
    val tpDist = safeAtr * strategy.atrTpMultiplier.coerceIn(1.0, 10.0)

    val (stopLoss, takeProfit) = when (action) {
      SignalAction.BUY -> (entry - slDist).coerceAtLeast(entry * 0.5) to (entry + tpDist)
      SignalAction.SELL -> (entry + slDist) to (entry - tpDist).coerceAtLeast(entry * 0.5)
      SignalAction.HOLD -> 0.0 to 0.0
    }
    val rr = if (action != SignalAction.HOLD && slDist > 0.0) tpDist / slDist else 0.0

    val confidence = if (action == SignalAction.HOLD) {
      (30 + (absScore * 12.0).roundToInt()).coerceIn(20, 56)
    } else {
      (56 + (absScore * 6.5).roundToInt()).coerceIn(58, 95)
    }

    val rationale = if (notes.isEmpty()) {
      "${strategy.strategyName}: sideways regime, awaiting directional catalyst."
    } else {
      "${strategy.strategyName}: ${notes.take(4).joinToString(" • ")}"
    }

    return MarketSignal(
      id = "sig_${symbol}_${timeframe.interval}_${nowMs / 60_000L}",
      symbol = symbol,
      action = action,
      timeframe = timeframe,
      confidence = confidence,
      entryPrice = entry,
      stopLoss = stopLoss,
      takeProfit = takeProfit,
      riskRewardRatio = rr,
      strategyName = strategy.strategyName,
      rsi14 = snapshot.rsi14,
      macdHistogram = snapshot.macdHistogram,
      adx14 = snapshot.adx14,
      trendBias = snapshot.trendBias,
      setupRegime = snapshot.setupRegime,
      vwapDistancePct = snapshot.vwapDistancePct,
      volumeRatio = snapshot.volumeRatio,
      rationale = rationale,
      createdAtMs = nowMs
    )
  }

  fun validateRealExecution(
    signal: MarketSignal,
    strategy: SignalStrategyConfig,
    risk: SignalRiskConfig,
    account: ModulesAccountSummaryDto,
    openPositions: List<ModulePositionDto>,
    stats: ModuleRealizedStatsDto,
    lastSymbolEntryAtMs: Map<String, Long>,
    nowMs: Long
  ): String? {
    if (signal.action == SignalAction.HOLD) return "HOLD signals cannot be executed."
    if (!account.connected) return account.blockerReason ?: "Connect Binance Mainnet API keys on backend first."
    if (!account.isMainnet) return "Real-money Signal Trading requires Binance MAINNET keys (current: ${account.environment})."
    if (!account.withdrawalsDisabled) return "Safety lock: disable Withdrawal permission on your Binance API key."
    if (!account.futuresEnabled) return account.blockerReason ?: "USD-M Futures permission is disabled on this Binance API key."
    if (signal.entryPrice <= 0.0 || signal.stopLoss <= 0.0 || signal.takeProfit <= 0.0) {
      return "Signal is missing valid Entry/SL/TP prices."
    }
    if (signal.confidence < strategy.minConfidence) {
      return "Confidence ${signal.confidence}% is below strategy minimum ${strategy.minConfidence}%."
    }
    if (signal.riskRewardRatio < strategy.minRiskReward) {
      return "R:R ${"%.2f".format(signal.riskRewardRatio)} is below minimum ${"%.2f".format(strategy.minRiskReward)}."
    }
    if (risk.orderNotionalUsdt < 5.0 || risk.orderNotionalUsdt > risk.maxTradeAmountUsdt) {
      return "Order notional must be between $5.00 and $${"%.2f".format(risk.maxTradeAmountUsdt)}."
    }
    val requiredMargin = risk.orderNotionalUsdt / risk.leverage.coerceAtLeast(1)
    if (requiredMargin > account.availableUsdt) {
      return "Insufficient real Binance USDT available margin ($${"%.2f".format(account.availableUsdt)} free, need $${"%.2f".format(requiredMargin)})."
    }
    if (openPositions.size >= risk.maxOpenPositions) {
      return "Max open Signal positions reached (${risk.maxOpenPositions})."
    }
    if (openPositions.any { it.symbol.equals(signal.symbol, ignoreCase = true) }) {
      return "Duplicate blocked: ${signal.symbol} already has an open Signal position."
    }
    val cooldownMs = risk.duplicateCooldownSeconds.coerceAtLeast(0) * 1000L
    val prev = lastSymbolEntryAtMs[signal.symbol.uppercase()] ?: 0L
    if (cooldownMs > 0L && prev > 0L && nowMs - prev < cooldownMs) {
      return "Cooldown active for ${signal.symbol} (${risk.duplicateCooldownSeconds}s)."
    }
    if (risk.maxDailyLossUsdt > 0.0 && stats.todayRealizedPnlUsdt <= -risk.maxDailyLossUsdt) {
      return "Daily loss limit reached ($${"%.2f".format(stats.todayRealizedPnlUsdt)}). Signal execution paused."
    }
    return null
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
