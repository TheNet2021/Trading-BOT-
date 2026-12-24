package com.example

import com.example.domain.CandleBar
import com.example.domain.stringsFor
import com.example.domain.IndicatorSnapshot
import com.example.data.remote.BinanceAccountTradeDto
import com.example.data.remote.BinanceFuturesAccountResponse
import com.example.data.remote.BinanceFuturesAssetDto
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.modules.common.ModuleClosedTradeDto
import com.example.modules.common.ModulePositionDto
import com.example.modules.common.ModuleRealizedStatsDto
import com.example.modules.common.ModulesAccountSummaryDto
import com.example.modules.common.RealModulesDirectMath
import com.example.modules.quicktrading.QuickDirection
import com.example.modules.quicktrading.QuickTradingConfig
import com.example.modules.quicktrading.QuickTradeDuration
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
  fun confidenceThreshold_sliderRangeClampAndSuggestedLimits() {
    // Slider/field/save all share 50..58: above the engine cap clamps to
    // 58 instead of snapping back mysteriously after save.
    assertEquals(58, QuickTradingEngine.clampAutoConfidence(100))
    assertEquals(58, QuickTradingEngine.clampAutoConfidence(58))
    assertEquals(55, QuickTradingEngine.clampAutoConfidence(55))
    assertEquals(50, QuickTradingEngine.clampAutoConfidence(0))
    // 100/100 limits dwarf a $4.55 balance; suggested values are proportional.
    assertTrue(QuickTradingEngine.riskLimitsDwarfBalance(100.0, 100.0, 4.55))
    assertFalse(QuickTradingEngine.riskLimitsDwarfBalance(9.10, 0.23, 4.55))
    assertEquals(9.10, QuickTradingEngine.suggestedMaxTradeUsdt(4.55), 0.001)
    assertEquals(0.2275, QuickTradingEngine.suggestedMaxDailyLossUsdt(4.55), 0.001)
    assertFalse(QuickTradingEngine.riskLimitsDwarfBalance(100.0, 100.0, 0.0))
  }

  @Test
  fun oneMinuteDuration_testnetManualOnly() {
    assertEquals(
      QuickTradeDuration.ONE_MIN,
      QuickTradingEngine.effectiveDuration(QuickTradeDuration.ONE_MIN, isAuto = false, isTestnet = true)
    )
    assertEquals(
      QuickTradeDuration.FIVE_MIN,
      QuickTradingEngine.effectiveDuration(QuickTradeDuration.ONE_MIN, isAuto = false, isTestnet = false)
    )
    assertEquals(
      QuickTradeDuration.FIVE_MIN,
      QuickTradingEngine.effectiveDuration(QuickTradeDuration.ONE_MIN, isAuto = true, isTestnet = true)
    )
    assertEquals(
      QuickTradeDuration.FIVE_MIN,
      QuickTradingEngine.effectiveDuration(QuickTradeDuration.TWO_MIN, isAuto = true, isTestnet = true)
    )
    assertEquals(
      QuickTradeDuration.FIFTEEN_MIN,
      QuickTradingEngine.effectiveDuration(QuickTradeDuration.FIFTEEN_MIN, isAuto = true, isTestnet = false)
    )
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
    // $20 is NOTIONAL: at 5x margin+fees ~$4.02 fits a $4.55 balance
    // (the TRXUSDT screenshot case); at 1x it must be rejected locally.
    assertNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(4.55), null, emptyStats, QuickDirection.UP, 20.0, 0.2863
      )
    )
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg.copy(leverage = 1), readyMainnetAccount(4.55), null, emptyStats,
        QuickDirection.UP, 20.0, 0.2863
      )
    )
    // Small-balance support: $4.50 configured on a $4.55 balance is accepted;
    // execution raises it to the ~$5 Binance minimum (margin+fees ~$1.01 at 5x).
    assertNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(4.55), null, emptyStats, QuickDirection.UP, 4.50, 50_000.0
      )
    )
    assertEquals(5.0, QuickTradingEngine.effectiveNotionalUsdt(4.50), 0.0001)
    assertEquals(25.0, QuickTradingEngine.effectiveNotionalUsdt(25.0), 0.0001)
    // Below the $1 configurable floor still blocked
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(200.0), null, emptyStats, QuickDirection.UP, 0.50, 50_000.0
      )
    )
    // Sub-minimum amount still blocked when margin+fees exceed the balance (1x)
    assertNotNull(
      QuickTradingEngine.validateRealEntry(
        cfg.copy(leverage = 1), readyMainnetAccount(4.55), null, emptyStats, QuickDirection.UP, 4.50, 50_000.0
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
  fun quickTrading_fourDollarAmountOnFourFiftyFiveBalance() {
    val ar = stringsFor("ar")
    val cfg = QuickTradingConfig(
      defaultAmountUsdt = 4.0, leverage = 5, maxTradeAmountUsdt = 100.0,
      maxDailyLossUsdt = 50.0, cooldownSeconds = 30
    )
    // $4 is notional, auto-raised to the $5 Binance minimum; margin+fees
    // at 5x is ~$1.01, which fits a $4.55 available balance.
    assertEquals(5.0, QuickTradingEngine.effectiveNotionalUsdt(4.0), 0.0001)
    assertNull(
      QuickTradingEngine.validateRealEntry(
        cfg, readyMainnetAccount(4.55), null, ModuleRealizedStatsDto(),
        QuickDirection.UP, 4.0, 50_000.0, strings = ar
      )
    )
    // At 1x the same $4 needs $5.01 margin+fees > $4.55: rejection must
    // state required/available and the minimum leverage that would fit.
    val lev1 = QuickTradingEngine.validateRealEntry(
      cfg.copy(leverage = 1), readyMainnetAccount(4.55), null, ModuleRealizedStatsDto(),
      QuickDirection.UP, 4.0, 50_000.0, strings = ar
    )
    assertNotNull(lev1)
    assertTrue(lev1!!.contains("5.01") && lev1.contains("4.55") && lev1.contains("2x"))
    // Max-trade below the $5 minimum blocks with the exact raise needed.
    val maxTrade = QuickTradingEngine.validateRealEntry(
      cfg.copy(maxTradeAmountUsdt = 4.0), readyMainnetAccount(4.55), null,
      ModuleRealizedStatsDto(), QuickDirection.UP, 4.0, 50_000.0, strings = ar
    )
    assertNotNull(maxTrade)
    assertTrue(maxTrade!!.contains("5.00") && maxTrade.contains("4.00"))
    // A stuck active position (e.g. INITUSDT) blocks with its symbol named.
    val active = ModulePositionDto(
      id = "q-init", module = "QUICK", symbol = "INITUSDT", side = "LONG",
      entryPrice = 0.19, quantity = 30.0, notionalUsdt = 5.7, leverage = 5
    )
    val blocked = QuickTradingEngine.validateRealEntry(
      cfg, readyMainnetAccount(4.55), active, ModuleRealizedStatsDto(),
      QuickDirection.UP, 4.0, 0.19, strings = ar
    )
    assertNotNull(blocked)
    assertTrue(blocked!!.contains("INITUSDT"))
    // Margin locked by that position: only $0.50 free at 5x also rejects
    // with required ~$1.01 vs available $0.50.
    val locked = QuickTradingEngine.validateRealEntry(
      cfg, readyMainnetAccount(0.50), null, ModuleRealizedStatsDto(),
      QuickDirection.UP, 4.0, 50_000.0, strings = stringsFor("en")
    )
    assertNotNull(locked)
    assertTrue(locked!!.contains("1.01") && locked.contains("0.50"))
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

  @Test
  fun directGatewayMath_detectsEdgeWaf403AndComputesExactFeesAndStats() {
    assertTrue(RealModulesDirectMath.isEdgeBlockedMessage("Binance Futures API error (403): Edge WAF HTTP 403"))
    assertTrue(RealModulesDirectMath.shouldFallbackToDirect(IllegalStateException("Binance Futures API error (403): Edge WAF HTTP 403")))
    assertFalse(RealModulesDirectMath.shouldFallbackToDirect(IllegalStateException("Binance API error (-2015): Invalid API-key, IP, or permissions for action.")))

    assertEquals(20.0, RealModulesDirectMath.computeGrossPnl("LONG", 100.0, 110.0, 2.0), 0.001)
    assertEquals(20.0, RealModulesDirectMath.computeGrossPnl("SHORT", 110.0, 100.0, 2.0), 0.001)

    val trades = listOf(
      BinanceAccountTradeDto(id = "1", orderId = "ord_open", symbol = "BTCUSDT", price = 50000.0, qty = 0.01, commission = 0.25, commissionAsset = "USDT"),
      BinanceAccountTradeDto(id = "2", orderId = "ord_close", symbol = "BTCUSDT", price = 51000.0, qty = 0.01, commission = 0.255, commissionAsset = "USDT"),
      BinanceAccountTradeDto(id = "3", orderId = "other", symbol = "BTCUSDT", price = 50500.0, qty = 0.02, commission = 1.0, commissionAsset = "USDT")
    )
    assertEquals(0.505, RealModulesDirectMath.extractFeeUsdtForOrders(trades, setOf("ord_open", "ord_close"), 51000.0) ?: -1.0, 0.0001)
    assertNull(RealModulesDirectMath.extractFeeUsdtForOrders(trades, setOf("missing"), 51000.0))

    val now = 1_700_000_000_000L
    val stats = RealModulesDirectMath.computeStats(
      listOf(
        ModuleClosedTradeDto(id = "t1", netRealizedPnlUsdt = 12.0, tradingFeesUsdt = 0.5, closedAtMs = now),
        ModuleClosedTradeDto(id = "t2", netRealizedPnlUsdt = -4.0, tradingFeesUsdt = 0.4, closedAtMs = now)
      ),
      nowMs = now
    )
    assertEquals(2, stats.totalTrades)
    assertEquals(1, stats.winningTrades)
    assertEquals(1, stats.losingTrades)
    assertEquals(50.0, stats.winRatePct, 0.01)
    assertEquals(8.0, stats.netProfitAfterFeesUsdt, 0.01)
    assertEquals(0.9, stats.totalFeesUsdt, 0.01)

    val summary = RealModulesDirectMath.buildAccountSummary(
      futuresAccount = BinanceFuturesAccountResponse(
        environment = "MAINNET",
        canTrade = true,
        totalWalletBalance = 100.0,
        totalMarginBalance = 105.0,
        availableBalance = 80.0,
        totalUnrealizedProfit = 5.0,
        assets = listOf(BinanceFuturesAssetDto("USDT", walletBalance = 100.0, unrealizedProfit = 5.0, marginBalance = 105.0, availableBalance = 80.0)),
        positions = listOf(BinanceFuturesPositionDto("BTCUSDT", "LONG", 0.002, 50000.0, 52500.0, 0.0, 5.0, 25.0, 5, "ISOLATED", isolatedMargin = 20.0, notional = 105.0))
      ),
      withdrawalsDisabled = true,
      futuresEnabled = true,
      viaDirectBypass = true
    )
    assertTrue(summary.connected)
    assertTrue(summary.isMainnet)
    assertTrue(summary.viaDirectBypass)
    assertNull(summary.blockerReason)
    assertEquals(80.0, summary.availableUsdt, 0.01)
    assertEquals(20.0, summary.allocatedMarginUsdt, 0.01)
    assertEquals(25.0, summary.lockedMarginUsdt, 0.01)
  }
}
