package com.example

import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.modules.common.ModulePositionDto
import com.example.modules.common.ModuleRealizedStatsDto
import com.example.modules.common.ModulesAccountSummaryDto
import com.example.modules.quicktrading.QuickDirection
import com.example.modules.quicktrading.QuickTradingConfig
import com.example.modules.quicktrading.QuickTradingEngine
import com.example.modules.signaltrading.MarketSignal
import com.example.modules.signaltrading.SignalAction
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

  private fun readyMainnetAccount(availableUsdt: Double = 200.0) = ModulesAccountSummaryDto(
    connected = true,
    environment = "MAINNET",
    isMainnet = true,
    futuresEnabled = true,
    spotEnabled = true,
    withdrawalsDisabled = true,
    availableUsdt = availableUsdt,
    walletBalanceUsdt = availableUsdt,
    equityUsdt = availableUsdt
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
  fun quickTrading_validateRealEntry_enforcesMainnetPermissionsAndSinglePosition() {
    val cfg = QuickTradingConfig(
      defaultAmountUsdt = 25.0,
      leverage = 5,
      maxTradeAmountUsdt = 100.0,
      maxDailyLossUsdt = 50.0,
      cooldownSeconds = 30
    )
    val emptyStats = ModuleRealizedStatsDto()

    // Happy path on ready Mainnet account
    assertNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0), null, emptyStats, QuickDirection.UP, 25.0, 50_000.0
      )
    )
    // Neutral direction blocked
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0), null, emptyStats, QuickDirection.NEUTRAL, 25.0, 50_000.0
      )
    )
    // Disconnected blocked
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, ModulesAccountSummaryDto(connected = false), null, emptyStats, QuickDirection.UP, 25.0, 50_000.0
      )
    )
    // Testnet blocked
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0).copy(environment = "TESTNET", isMainnet = false), null, emptyStats, QuickDirection.UP, 25.0, 50_000.0
      )
    )
    // Withdrawal enabled blocked
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0).copy(withdrawalsDisabled = false), null, emptyStats, QuickDirection.UP, 25.0, 50_000.0
      )
    )
    // Futures disabled blocked
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0).copy(futuresEnabled = false), null, emptyStats, QuickDirection.DOWN, 25.0, 50_000.0
      )
    )
    // Only ONE active Quick position allowed
    val active = ModulePositionDto(
      id = "q1", module = "QUICK", symbol = "BTCUSDT", side = "LONG",
      entryPrice = 50_000.0, quantity = 0.001, notionalUsdt = 50.0, leverage = 5
    )
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0), active, emptyStats, QuickDirection.UP, 25.0, 50_000.0
      )
    )
    // Insufficient margin blocked (50 / 5 = 10 > 5 free)
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(5.0), null, emptyStats, QuickDirection.UP, 50.0, 50_000.0
      )
    )
    // Below $5 min notional blocked
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0), null, emptyStats, QuickDirection.UP, 3.0, 50_000.0
      )
    )
    // Max daily loss blocked
    val hitLossStats = ModuleRealizedStatsDto(todayRealizedPnlUsdt = -55.0)
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0), null, hitLossStats, QuickDirection.UP, 25.0, 50_000.0
      )
    )
  }

  @Test
  fun quickTrading_shouldAutoEnterAndUnrealizedPnl() {
    val cfg = QuickTradingConfig(
      autoTradeEnabled = true,
      minAutoConfidence = 70,
      defaultAmountUsdt = 25.0,
      leverage = 5,
      cooldownSeconds = 30
    )
    val sig = QuickTradingEngine.analyzeDirection("BTCUSDT", bullishCandles(), bullishSnapshot(), 100_000L)
    assertTrue(
      QuickTradingEngine.shouldAutoEnter(cfg, readyMainnetAccount(100.0), sig, null, ModuleRealizedStatsDto(), 0L, 100_000L)
    )
    assertFalse(
      QuickTradingEngine.shouldAutoEnter(cfg, readyMainnetAccount(100.0), sig, null, ModuleRealizedStatsDto(), 90_000L, 100_000L)
    )
    val longPos = ModulePositionDto(symbol = "BTCUSDT", side = "LONG", entryPrice = 100.0, quantity = 2.0)
    val shortPos = ModulePositionDto(symbol = "ETHUSDT", side = "SHORT", entryPrice = 100.0, quantity = 2.0)
    assertEquals(10.0, QuickTradingEngine.computeUnrealizedPnl(longPos, 105.0), 0.001)
    assertEquals(10.0, QuickTradingEngine.computeUnrealizedPnl(shortPos, 95.0), 0.001)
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
  fun signalTrading_validateRealExecution_enforcesDuplicatesCooldownAndLimits() {
    val strategy = SignalStrategyConfig(minConfidence = 70, minRiskReward = 1.5)
    val risk = SignalRiskConfig(
      orderNotionalUsdt = 100.0,
      maxTradeAmountUsdt = 250.0,
      leverage = 5,
      maxOpenPositions = 2,
      maxDailyLossUsdt = 100.0,
      duplicateCooldownSeconds = 600
    )
    val now = 1_000_000L
    val sig = MarketSignal(
      id = "s1", symbol = "BTCUSDT", action = SignalAction.BUY, timeframe = SignalTimeframe.M15,
      confidence = 80, entryPrice = 100.0, stopLoss = 96.0, takeProfit = 108.0, riskRewardRatio = 2.0,
      strategyName = "Balanced AI", rsi14 = 58.0, macdHistogram = 0.5, adx14 = 26.0,
      trendBias = "BULLISH", setupRegime = "TREND", vwapDistancePct = 0.4, volumeRatio = 1.4,
      rationale = "Test", createdAtMs = now
    )

    // Happy path
    assertNull(
      SignalScannerEngine.validateRealExecution(
        sig, strategy, risk, readyMainnetAccount(200.0), emptyList(), ModuleRealizedStatsDto(), emptyMap(), now
      )
    )
    // Cooldown duplicate block
    assertNotNull(
      SignalScannerEngine.validateRealExecution(
        sig, strategy, risk, readyMainnetAccount(200.0), emptyList(), ModuleRealizedStatsDto(),
        mapOf("BTCUSDT" to now - 60_000L), now
      )
    )
    // Open position duplicate block
    val openPos = ModulePositionDto(
      id = "p1", module = "SIGNAL", symbol = "BTCUSDT", side = "LONG",
      entryPrice = 100.0, quantity = 1.0, notionalUsdt = 100.0, leverage = 5
    )
    assertNotNull(
      SignalScannerEngine.validateRealExecution(
        sig, strategy, risk, readyMainnetAccount(200.0), listOf(openPos), ModuleRealizedStatsDto(), emptyMap(), now
      )
    )
    // Max open positions block
    val twoOpen = listOf(openPos.copy(id = "p1", symbol = "ETHUSDT"), openPos.copy(id = "p2", symbol = "SOLUSDT"))
    assertNotNull(
      SignalScannerEngine.validateRealExecution(
        sig, strategy, risk, readyMainnetAccount(200.0), twoOpen, ModuleRealizedStatsDto(), emptyMap(), now
      )
    )
    // Insufficient margin block (100 / 5 = 20 > 10 free)
    assertNotNull(
      SignalScannerEngine.validateRealExecution(
        sig, strategy, risk, readyMainnetAccount(10.0), emptyList(), ModuleRealizedStatsDto(), emptyMap(), now
      )
    )
    // Daily loss block
    assertNotNull(
      SignalScannerEngine.validateRealExecution(
        sig, strategy, risk, readyMainnetAccount(200.0), emptyList(),
        ModuleRealizedStatsDto(todayRealizedPnlUsdt = -105.0), emptyMap(), now
      )
    )
    // Unrealized PnL check
    assertEquals(4.0, SignalScannerEngine.computeUnrealizedPnl(openPos, 104.0), 0.001)
  }
}
