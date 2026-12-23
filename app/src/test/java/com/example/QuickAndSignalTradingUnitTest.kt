package com.example

import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.modules.quicktrading.QuickDirection
import com.example.modules.quicktrading.QuickTradeDuration
import com.example.modules.quicktrading.QuickTradeRecord
import com.example.modules.quicktrading.QuickTradeStatus
import com.example.modules.quicktrading.QuickTradingConfig
import com.example.modules.quicktrading.QuickTradingEngine
import com.example.modules.signaltrading.MarketSignal
import com.example.modules.signaltrading.SignalAction
import com.example.modules.signaltrading.SignalExecutionMode
import com.example.modules.signaltrading.SignalHistoryRecord
import com.example.modules.signaltrading.SignalPosition
import com.example.modules.signaltrading.SignalRiskConfig
import com.example.modules.signaltrading.SignalScannerEngine
import com.example.modules.signaltrading.SignalStrategyConfig
import com.example.modules.signaltrading.SignalTimeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickAndSignalTradingUnitTest {

  private fun bullishCandles(count: Int = 30, start: Double = 100.0): List<CandleBar> =
    (0 until count).map { i ->
      val close = start + i * 0.6
      CandleBar(
        openTime = 1_700_000_000_000L + i * 60_000L,
        open = close - 0.3,
        high = close + 0.4,
        low = close - 0.5,
        close = close,
        volume = 1200.0 + i * 10
      )
    }

  private fun bullishSnapshot(price: Double = 117.4): IndicatorSnapshot = IndicatorSnapshot(
    symbol = "BTCUSDT",
    lastPrice = price,
    rsi14 = 61.0,
    ema9 = 116.5,
    ema21 = 114.2,
    ema50 = 110.0,
    vwap = 113.5,
    macdLine = 1.2,
    macdSignal = 0.8,
    macdHistogram = 0.4,
    atr14 = 1.5,
    volumeRatio = 1.5,
    trendBias = "BULLISH",
    adx14 = 28.0,
    recentSupport = 112.0,
    recentResistance = 124.0
  )

  private fun bearishSnapshot(price: Double = 90.0): IndicatorSnapshot = IndicatorSnapshot(
    symbol = "ETHUSDT",
    lastPrice = price,
    rsi14 = 38.0,
    ema9 = 91.5,
    ema21 = 94.0,
    ema50 = 98.5,
    vwap = 95.0,
    macdLine = -1.4,
    macdSignal = -0.7,
    macdHistogram = -0.7,
    atr14 = 1.8,
    volumeRatio = 1.6,
    trendBias = "BEARISH",
    adx14 = 29.0,
    recentSupport = 80.0,
    recentResistance = 96.0
  )

  @Test
  fun quickTrading_analyzeDirection_bullishAndBearish() {
    val up = QuickTradingEngine.analyzeDirection("BTCUSDT", bullishCandles(), bullishSnapshot(), 1000L)
    assertEquals(QuickDirection.UP, up.direction)
    assertTrue("Expected confidence >= 65 but got ${up.confidence}", up.confidence >= 65)

    val down = QuickTradingEngine.analyzeDirection("ETHUSDT", bullishCandles(start = 100.0), bearishSnapshot(), 1000L)
    assertEquals(QuickDirection.DOWN, down.direction)
  }

  @Test
  fun quickTrading_settlementAndReturnAmounts() {
    val base = QuickTradeRecord(
      id = "t1",
      symbol = "BTCUSDT",
      direction = QuickDirection.UP,
      duration = QuickTradeDuration.ONE_MIN,
      stakeUsdt = 50.0,
      payoutRate = 0.85,
      entryPrice = 100.0,
      openedAtMs = 1_000L,
      expiresAtMs = 61_000L
    )

    val won = QuickTradingEngine.settleTrade(base, 101.0, 61_000L)
    assertEquals(QuickTradeStatus.WON, won.status)
    assertEquals(42.5, won.pnlUsdt, 0.001)
    assertEquals(92.5, QuickTradingEngine.settlementReturnAmount(won), 0.001)

    val lost = QuickTradingEngine.settleTrade(base, 99.0, 61_000L)
    assertEquals(QuickTradeStatus.LOST, lost.status)
    assertEquals(-50.0, lost.pnlUsdt, 0.001)
    assertEquals(0.0, QuickTradingEngine.settlementReturnAmount(lost), 0.001)

    val tie = QuickTradingEngine.settleTrade(base, 100.0, 61_000L)
    assertEquals(QuickTradeStatus.TIE, tie.status)
    assertEquals(0.0, tie.pnlUsdt, 0.001)
    assertEquals(50.0, QuickTradingEngine.settlementReturnAmount(tie), 0.001)
  }

  @Test
  fun quickTrading_validationPreventsDuplicateAndEnforcesLimits() {
    val cfg = QuickTradingConfig(
      balanceUsdt = 100.0,
      defaultStakeUsdt = 25.0,
      maxConcurrentTrades = 2,
      maxStakePerTradeUsdt = 60.0,
      maxDailyLossUsdt = 50.0,
      cooldownSeconds = 30
    )
    val now = 100_000L
    val active = listOf(
      QuickTradeRecord(
        id = "a1", symbol = "BTCUSDT", direction = QuickDirection.UP,
        duration = QuickTradeDuration.ONE_MIN, stakeUsdt = 25.0, payoutRate = 0.85,
        entryPrice = 50_000.0, openedAtMs = now - 5_000L, expiresAtMs = now + 55_000L
      )
    )

    assertNotNull(QuickTradingEngine.validateNewTrade(cfg, active, emptyList(), "BTCUSDT", QuickDirection.UP, 25.0, 50_000.0, now))
    assertNull(QuickTradingEngine.validateNewTrade(cfg, active, emptyList(), "ETHUSDT", QuickDirection.DOWN, 25.0, 3_000.0, now))
    assertNotNull(QuickTradingEngine.validateNewTrade(cfg, emptyList(), emptyList(), "ETHUSDT", QuickDirection.UP, 80.0, 3_000.0, now))
    assertNotNull(QuickTradingEngine.validateNewTrade(cfg, emptyList(), emptyList(), "ETHUSDT", QuickDirection.UP, 150.0, 3_000.0, now))

    val losingHistory = listOf(
      QuickTradeRecord(
        id = "l1", symbol = "SOLUSDT", direction = QuickDirection.UP,
        duration = QuickTradeDuration.ONE_MIN, stakeUsdt = 55.0, payoutRate = 0.85,
        entryPrice = 100.0, exitPrice = 99.0, openedAtMs = now - 10_000L, expiresAtMs = now - 1_000L,
        closedAtMs = now - 1_000L, status = QuickTradeStatus.LOST, pnlUsdt = -55.0
      )
    )
    assertNotNull(QuickTradingEngine.validateNewTrade(cfg, emptyList(), losingHistory, "ETHUSDT", QuickDirection.UP, 10.0, 3_000.0, now))
  }

  @Test
  fun quickTrading_computeStats() {
    val now = 200_000L
    val history = listOf(
      QuickTradeRecord("1", "BTCUSDT", QuickDirection.UP, QuickTradeDuration.ONE_MIN, 20.0, 0.85, 100.0, 101.0, now - 3000, now - 2000, now - 2000, QuickTradeStatus.WON, 17.0),
      QuickTradeRecord("2", "BTCUSDT", QuickDirection.UP, QuickTradeDuration.ONE_MIN, 20.0, 0.85, 100.0, 99.0, now - 2000, now - 1000, now - 1000, QuickTradeStatus.LOST, -20.0),
      QuickTradeRecord("3", "ETHUSDT", QuickDirection.DOWN, QuickTradeDuration.TWO_MIN, 20.0, 0.85, 100.0, 98.0, now - 1000, now - 500, now - 500, QuickTradeStatus.WON, 17.0)
    )
    val stats = QuickTradingEngine.computeStats(history, now)
    assertEquals(3, stats.totalTrades)
    assertEquals(2, stats.wins)
    assertEquals(1, stats.losses)
    assertEquals(66.666, stats.winRatePct, 0.1)
    assertEquals(14.0, stats.netPnlUsdt, 0.01)
    assertEquals(1.7, stats.profitFactor, 0.01)
  }

  @Test
  fun signalTrading_evaluateSignalComputesValidSlTpAndRr() {
    val strategy = SignalStrategyConfig(
      strategyName = "Balanced AI",
      timeframe = SignalTimeframe.M15,
      atrSlMultiplier = 1.5,
      atrTpMultiplier = 3.0
    )
    val sig = SignalScannerEngine.evaluateSignal(
      symbol = "BTCUSDT",
      timeframe = SignalTimeframe.M15,
      candles = bullishCandles(),
      snapshot = bullishSnapshot(100.0),
      strategy = strategy,
      nowMs = 1_000L
    )
    assertEquals(SignalAction.BUY, sig.action)
    assertTrue(sig.stopLoss < sig.entryPrice)
    assertTrue(sig.takeProfit > sig.entryPrice)
    assertEquals(2.0, sig.riskRewardRatio, 0.05)

    val sellSig = SignalScannerEngine.evaluateSignal(
      symbol = "ETHUSDT",
      timeframe = SignalTimeframe.M15,
      candles = bullishCandles(),
      snapshot = bearishSnapshot(100.0),
      strategy = strategy,
      nowMs = 1_000L
    )
    assertEquals(SignalAction.SELL, sellSig.action)
    assertTrue(sellSig.stopLoss > sellSig.entryPrice)
    assertTrue(sellSig.takeProfit < sellSig.entryPrice)
  }

  @Test
  fun signalTrading_validationAndExitEvaluation() {
    val strategy = SignalStrategyConfig(minConfidence = 70, minRiskReward = 1.5, executionMode = SignalExecutionMode.SIMULATION)
    val risk = SignalRiskConfig(virtualBalanceUsdt = 500.0, orderNotionalUsdt = 100.0, leverage = 5, maxOpenPositions = 2, duplicateCooldownMinutes = 10, maxDailyLossUsdt = 100.0)
    val now = 1_000_000L
    val sig = MarketSignal(
      id = "s1", symbol = "BTCUSDT", action = SignalAction.BUY, timeframe = SignalTimeframe.M15,
      confidence = 80, entryPrice = 100.0, stopLoss = 96.0, takeProfit = 108.0, riskRewardRatio = 2.0,
      strategyName = "Balanced AI", rsi14 = 58.0, macdHistogram = 0.5, adx14 = 26.0,
      trendBias = "BULLISH", setupRegime = "TREND", vwapDistancePct = 0.4, volumeRatio = 1.4,
      rationale = "Test", createdAtMs = now
    )

    assertNull(SignalScannerEngine.validateSignalExecution(sig, strategy, risk, emptyList(), emptyList(), emptyMap(), now))

    // Cooldown duplicate block
    assertNotNull(
      SignalScannerEngine.validateSignalExecution(
        sig, strategy, risk, emptyList(), emptyList(),
        mapOf("BTCUSDT" to now - 60_000L), now
      )
    )

    // Open position duplicate block
    val openPos = SignalPosition(
      id = "p1", signalId = "s0", symbol = "BTCUSDT", side = "LONG",
      mode = SignalExecutionMode.SIMULATION, entryPrice = 100.0, markPrice = 100.0,
      quantity = 1.0, notionalUsdt = 100.0, leverage = 5, stopLoss = 96.0, takeProfit = 108.0,
      openedAtMs = now - 5_000L
    )
    assertNotNull(SignalScannerEngine.validateSignalExecution(sig, strategy, risk, listOf(openPos), emptyList(), emptyMap(), now))

    // TP / SL / Hold checks
    assertEquals("TP_HIT", SignalScannerEngine.evaluatePositionExit(openPos, 108.5))
    assertEquals("SL_HIT", SignalScannerEngine.evaluatePositionExit(openPos, 95.5))
    assertNull(SignalScannerEngine.evaluatePositionExit(openPos, 102.0))
    assertEquals(4.0, SignalScannerEngine.computeUnrealizedPnl(openPos, 104.0), 0.001)

    // Stats check
    val hist = listOf(
      SignalHistoryRecord("h1", "BTCUSDT", "LONG", SignalExecutionMode.SIMULATION, 100.0, 108.0, 1.0, 100.0, 5, 8.0, 40.0, "TP_HIT", now - 10_000L, now - 5_000L),
      SignalHistoryRecord("h2", "ETHUSDT", "SHORT", SignalExecutionMode.SIMULATION, 100.0, 104.0, 1.0, 100.0, 5, -4.0, -20.0, "SL_HIT", now - 8_000L, now - 2_000L)
    )
    val stats = SignalScannerEngine.computeStats(hist, now)
    assertEquals(2, stats.totalClosed)
    assertEquals(50.0, stats.winRatePct, 0.01)
    assertEquals(4.0, stats.netPnlUsdt, 0.01)
    assertFalse(stats.profitFactor.isNaN())
  }
}
