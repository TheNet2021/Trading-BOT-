package com.example.modules.quicktrading

import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import kotlin.math.abs
import kotlin.math.roundToInt

object QuickTradingEngine {

  private const val DAY_MS = 86_400_000L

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
        rationale = "Waiting for at least 12 live 1m candles to score direction.",
        computedAtMs = nowMs
      )
    }

    var score = 0.0
    val reasons = mutableListOf<String>()

    // 1. EMA Alignment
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

    // 2. RSI(14) momentum & overextension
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

    // 3. MACD Histogram
    if (snapshot.macdHistogram > 0.0) {
      score += if (snapshot.macdLine > snapshot.macdSignal) 1.6 else 0.7
      reasons += "MACD+"
    } else if (snapshot.macdHistogram < 0.0) {
      score -= if (snapshot.macdLine < snapshot.macdSignal) 1.6 else 0.7
      reasons += "MACD-"
    }

    // 4. Short-term 3-bar velocity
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

    // 5. VWAP bias & Volume confirmation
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

    // 6. Nearby support / resistance caution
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
      score >= 1.1 -> QuickDirection.UP
      score <= -1.1 -> QuickDirection.DOWN
      else -> QuickDirection.NEUTRAL
    }
    val confidence = if (direction == QuickDirection.NEUTRAL) {
      (35 + (absScore * 14.0).roundToInt()).coerceIn(25, 52)
    } else {
      (52 + (absScore * 6.8).roundToInt()).coerceIn(55, 94)
    }

    val rationale = if (reasons.isEmpty()) {
      "Mixed signals — no high-conviction direction."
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

  fun validateNewTrade(
    config: QuickTradingConfig,
    activeTrades: List<QuickTradeRecord>,
    history: List<QuickTradeRecord>,
    symbol: String,
    direction: QuickDirection,
    stakeUsdt: Double,
    entryPrice: Double,
    nowMs: Long
  ): String? {
    if (direction == QuickDirection.NEUTRAL) {
      return "Select UP or DOWN direction."
    }
    if (entryPrice <= 0.0 || !entryPrice.isFinite()) {
      return "Live price for $symbol is not ready yet."
    }
    if (stakeUsdt <= 0.0 || !stakeUsdt.isFinite()) {
      return "Trade amount must be greater than $0."
    }
    if (stakeUsdt > config.maxStakePerTradeUsdt) {
      return "Amount exceeds Quick Trading max stake ($${"%.2f".format(config.maxStakePerTradeUsdt)})."
    }
    if (stakeUsdt > config.balanceUsdt) {
      return "Insufficient Quick Trading virtual balance ($${"%.2f".format(config.balanceUsdt)})."
    }
    if (activeTrades.size >= config.maxConcurrentTrades) {
      return "Max concurrent Quick trades reached (${config.maxConcurrentTrades})."
    }
    val cooldownMs = config.cooldownSeconds.coerceAtLeast(0) * 1000L
    val duplicateActive = activeTrades.any {
      it.symbol.equals(symbol, ignoreCase = true) && (cooldownMs == 0L || nowMs - it.openedAtMs < cooldownMs)
    }
    if (duplicateActive) {
      return "Duplicate trade blocked on $symbol (cooldown ${config.cooldownSeconds}s)."
    }
    val todayPnl = computeTodayPnl(history, nowMs)
    if (config.maxDailyLossUsdt > 0.0 && todayPnl <= -config.maxDailyLossUsdt) {
      return "Daily loss limit reached ($${"%.2f".format(todayPnl)}). Trading paused."
    }
    return null
  }

  fun settleTrade(
    trade: QuickTradeRecord,
    exitPrice: Double,
    closedAtMs: Long
  ): QuickTradeRecord {
    val safeExit = if (exitPrice > 0.0 && exitPrice.isFinite()) exitPrice else trade.entryPrice
    val status = when {
      abs(safeExit - trade.entryPrice) <= trade.entryPrice * 1e-8 -> QuickTradeStatus.TIE
      trade.direction == QuickDirection.UP && safeExit > trade.entryPrice -> QuickTradeStatus.WON
      trade.direction == QuickDirection.DOWN && safeExit < trade.entryPrice -> QuickTradeStatus.WON
      else -> QuickTradeStatus.LOST
    }
    val pnl = when (status) {
      QuickTradeStatus.WON -> trade.stakeUsdt * trade.payoutRate
      QuickTradeStatus.LOST -> -trade.stakeUsdt
      QuickTradeStatus.TIE -> 0.0
      QuickTradeStatus.ACTIVE -> 0.0
    }
    return trade.copy(
      exitPrice = safeExit,
      closedAtMs = closedAtMs,
      status = status,
      pnlUsdt = pnl
    )
  }

  /**
   * Computes how much virtual balance is returned upon settlement:
   * - WON: stake + profit
   * - TIE: stake refunded
   * - LOST: 0
   */
  fun settlementReturnAmount(settled: QuickTradeRecord): Double {
    return when (settled.status) {
      QuickTradeStatus.WON -> settled.stakeUsdt + settled.pnlUsdt
      QuickTradeStatus.TIE -> settled.stakeUsdt
      QuickTradeStatus.LOST, QuickTradeStatus.ACTIVE -> 0.0
    }
  }

  fun shouldAutoEnter(
    config: QuickTradingConfig,
    signal: QuickMarketSignal?,
    activeTrades: List<QuickTradeRecord>,
    history: List<QuickTradeRecord>,
    lastAutoTradeAtMs: Long,
    nowMs: Long
  ): Boolean {
    if (!config.autoTradeEnabled || signal == null) return false
    if (signal.direction == QuickDirection.NEUTRAL) return false
    if (signal.confidence < config.minAutoConfidence) return false
    val cooldownMs = config.cooldownSeconds.coerceAtLeast(10) * 1000L
    if (lastAutoTradeAtMs > 0L && nowMs - lastAutoTradeAtMs < cooldownMs) return false
    if (activeTrades.any { it.symbol.equals(signal.symbol, ignoreCase = true) }) return false
    return validateNewTrade(
      config = config,
      activeTrades = activeTrades,
      history = history,
      symbol = signal.symbol,
      direction = signal.direction,
      stakeUsdt = config.defaultStakeUsdt,
      entryPrice = 1.0, // price checked separately by caller
      nowMs = nowMs
    ) == null
  }

  fun computeTodayPnl(history: List<QuickTradeRecord>, nowMs: Long): Double {
    val startOfWindow = nowMs - DAY_MS
    return history
      .filter { (it.closedAtMs ?: it.openedAtMs) >= startOfWindow && it.status != QuickTradeStatus.ACTIVE }
      .sumOf { it.pnlUsdt }
  }

  fun computeStats(history: List<QuickTradeRecord>, nowMs: Long = System.currentTimeMillis()): QuickTradingStats {
    val closed = history.filter { it.status != QuickTradeStatus.ACTIVE }
    if (closed.isEmpty()) return QuickTradingStats()

    val wins = closed.count { it.status == QuickTradeStatus.WON }
    val losses = closed.count { it.status == QuickTradeStatus.LOST }
    val ties = closed.count { it.status == QuickTradeStatus.TIE }
    val decisive = wins + losses
    val winRate = if (decisive > 0) (wins.toDouble() / decisive.toDouble()) * 100.0 else 0.0
    val netPnl = closed.sumOf { it.pnlUsdt }
    val grossWin = closed.filter { it.pnlUsdt > 0.0 }.sumOf { it.pnlUsdt }
    val grossLoss = abs(closed.filter { it.pnlUsdt < 0.0 }.sumOf { it.pnlUsdt })
    val profitFactor = when {
      grossLoss > 0.0 -> grossWin / grossLoss
      grossWin > 0.0 -> grossWin
      else -> 0.0
    }
    val best = closed.maxOfOrNull { it.pnlUsdt } ?: 0.0
    val worst = closed.minOfOrNull { it.pnlUsdt } ?: 0.0

    var maxWinStreak = 0
    var runningWin = 0
    var currentStreak = 0
    val ordered = closed.sortedBy { it.closedAtMs ?: it.openedAtMs }
    for (item in ordered) {
      when (item.status) {
        QuickTradeStatus.WON -> {
          runningWin += 1
          if (runningWin > maxWinStreak) maxWinStreak = runningWin
          currentStreak = if (currentStreak >= 0) currentStreak + 1 else 1
        }
        QuickTradeStatus.LOST -> {
          runningWin = 0
          currentStreak = if (currentStreak <= 0) currentStreak - 1 else -1
        }
        else -> {
          runningWin = 0
        }
      }
    }

    return QuickTradingStats(
      totalTrades = closed.size,
      wins = wins,
      losses = losses,
      ties = ties,
      winRatePct = winRate,
      netPnlUsdt = netPnl,
      bestTradeUsdt = best,
      worstTradeUsdt = worst,
      currentStreak = currentStreak,
      maxWinStreak = maxWinStreak,
      profitFactor = profitFactor,
      todayPnlUsdt = computeTodayPnl(closed, nowMs)
    )
  }
}
