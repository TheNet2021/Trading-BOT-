package com.example.modules.signaltrading

import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import kotlin.math.abs
import kotlin.math.roundToInt

object SignalScannerEngine {

  private const val DAY_MS = 86_400_000L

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
        if (snapshot.adx14 >= 22.0) {
          score *= 1.15; notes += "ADX ${snapshot.adx14.roundToInt()}"
        }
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
        if (snapshot.rsi14 <= 32.0) {
          score += 3.0; notes += "Oversold RSI ${snapshot.rsi14.roundToInt()}"
        } else if (snapshot.rsi14 >= 68.0) {
          score -= 3.0; notes += "Overbought RSI ${snapshot.rsi14.roundToInt()}"
        }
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
        // Balanced AI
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
        if (snapshot.volumeRatio >= 1.2) {
          score *= 1.12; notes += "Vol ${"%.1f".format(snapshot.volumeRatio)}x"
        }
        if (snapshot.adx14 >= 20.0) {
          score *= 1.1; notes += "ADX ${snapshot.adx14.roundToInt()}"
        }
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

  fun validateSignalExecution(
    signal: MarketSignal,
    strategy: SignalStrategyConfig,
    risk: SignalRiskConfig,
    openPositions: List<SignalPosition>,
    history: List<SignalHistoryRecord>,
    lastSymbolEntryAtMs: Map<String, Long>,
    nowMs: Long
  ): String? {
    if (signal.action == SignalAction.HOLD) {
      return "HOLD signals cannot be executed."
    }
    if (signal.entryPrice <= 0.0 || signal.stopLoss <= 0.0 || signal.takeProfit <= 0.0) {
      return "Signal is missing valid Entry/SL/TP prices."
    }
    if (signal.confidence < strategy.minConfidence) {
      return "Confidence ${signal.confidence}% is below strategy minimum ${strategy.minConfidence}%."
    }
    if (signal.riskRewardRatio < strategy.minRiskReward) {
      return "R:R ${"%.2f".format(signal.riskRewardRatio)} is below minimum ${"%.2f".format(strategy.minRiskReward)}."
    }
    if (risk.orderNotionalUsdt <= 0.0 || !risk.orderNotionalUsdt.isFinite()) {
      return "Order notional must be greater than $0."
    }
    if (strategy.executionMode == SignalExecutionMode.SIMULATION) {
      val requiredMargin = risk.orderNotionalUsdt / risk.leverage.coerceAtLeast(1)
      val usedMargin = openPositions
        .filter { it.mode == SignalExecutionMode.SIMULATION }
        .sumOf { it.notionalUsdt / it.leverage.coerceAtLeast(1) }
      if (usedMargin + requiredMargin > risk.virtualBalanceUsdt) {
        return "Insufficient Signal Trading virtual margin ($${"%.2f".format((risk.virtualBalanceUsdt - usedMargin).coerceAtLeast(0.0))} free)."
      }
    }
    if (openPositions.size >= risk.maxOpenPositions) {
      return "Max open Signal positions reached (${risk.maxOpenPositions})."
    }
    if (openPositions.any { it.symbol.equals(signal.symbol, ignoreCase = true) }) {
      return "Duplicate blocked: ${signal.symbol} already has an open Signal position."
    }
    val cooldownMs = risk.duplicateCooldownMinutes.coerceAtLeast(0) * 60_000L
    val prevAt = lastSymbolEntryAtMs[signal.symbol.uppercase()] ?: 0L
    if (cooldownMs > 0L && prevAt > 0L && nowMs - prevAt < cooldownMs) {
      return "Duplicate cooldown active for ${signal.symbol} (${risk.duplicateCooldownMinutes}m)."
    }
    val todayPnl = computeTodayPnl(history, nowMs)
    if (risk.maxDailyLossUsdt > 0.0 && todayPnl <= -risk.maxDailyLossUsdt) {
      return "Signal Trading daily loss limit reached ($${"%.2f".format(todayPnl)})."
    }
    return null
  }

  fun evaluatePositionExit(position: SignalPosition, markPrice: Double): String? {
    if (markPrice <= 0.0 || !markPrice.isFinite()) return null
    return if (position.side.equals("LONG", ignoreCase = true)) {
      when {
        position.takeProfit > 0.0 && markPrice >= position.takeProfit -> "TP_HIT"
        position.stopLoss > 0.0 && markPrice <= position.stopLoss -> "SL_HIT"
        else -> null
      }
    } else {
      when {
        position.takeProfit > 0.0 && markPrice <= position.takeProfit -> "TP_HIT"
        position.stopLoss > 0.0 && markPrice >= position.stopLoss -> "SL_HIT"
        else -> null
      }
    }
  }

  fun computeUnrealizedPnl(position: SignalPosition, markPrice: Double): Double {
    if (markPrice <= 0.0 || position.entryPrice <= 0.0 || position.quantity <= 0.0) return 0.0
    return if (position.side.equals("LONG", ignoreCase = true)) {
      (markPrice - position.entryPrice) * position.quantity
    } else {
      (position.entryPrice - markPrice) * position.quantity
    }
  }

  fun computeTodayPnl(history: List<SignalHistoryRecord>, nowMs: Long): Double {
    val startOfWindow = nowMs - DAY_MS
    return history.filter { it.closedAtMs >= startOfWindow }.sumOf { it.netPnlUsdt }
  }

  fun computeStats(history: List<SignalHistoryRecord>, nowMs: Long = System.currentTimeMillis()): SignalTradingStats {
    if (history.isEmpty()) return SignalTradingStats()
    val wins = history.count { it.netPnlUsdt > 0.0 }
    val losses = history.count { it.netPnlUsdt <= 0.0 }
    val winRate = (wins.toDouble() / history.size.toDouble()) * 100.0
    val netPnl = history.sumOf { it.netPnlUsdt }
    val grossWin = history.filter { it.netPnlUsdt > 0.0 }.sumOf { it.netPnlUsdt }
    val grossLoss = abs(history.filter { it.netPnlUsdt < 0.0 }.sumOf { it.netPnlUsdt })
    val pf = when {
      grossLoss > 0.0 -> grossWin / grossLoss
      grossWin > 0.0 -> grossWin
      else -> 0.0
    }
    val avgRoe = history.map { it.roePct }.average()
    return SignalTradingStats(
      totalClosed = history.size,
      wins = wins,
      losses = losses,
      winRatePct = winRate,
      netPnlUsdt = netPnl,
      profitFactor = pf,
      avgRoePct = avgRoe,
      todayPnlUsdt = computeTodayPnl(history, nowMs)
    )
  }
}
