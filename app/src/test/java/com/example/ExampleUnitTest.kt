package com.example

import com.example.data.local.CachedTickerEntity
import com.example.data.local.LocalPinSession
import com.example.data.local.LocalPinTradingStore
import com.example.data.model.AiConfig
import com.example.data.model.PriceAlert
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.model.TradingStrategy
import com.example.data.remote.AiChatResponse
import com.example.data.remote.AiProviderStatsDto
import com.example.data.remote.AiProvidersTestResponse
import com.example.data.remote.AiTelemetryResponse
import com.example.data.remote.AnalyzeMarketsResponse
import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.remote.EligibilityReportDto
import com.example.data.remote.NetworkFactory
import com.example.data.remote.RankedCandidateDto
import com.example.data.remote.RankedSelectionReportDto
import com.example.data.remote.WorkerPerformanceTradeDto
import com.example.data.repository.BinanceStreamParser
import com.example.domain.AiGatewayHealthResolver
import com.example.domain.AiProviderCatalog
import com.example.domain.AutonomousAiAgent
import com.example.domain.CandleBar
import com.example.domain.DeterministicRiskValidator
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.example.domain.IndicatorSnapshot
import com.example.domain.KeepTrackingAction
import com.example.domain.PerformanceAnalyticsCalculator
import com.example.domain.RiskEvaluationInput
import com.example.domain.ScannerCategory
import com.example.domain.SelfDiagnosisBuilder
import com.example.domain.StrategyGateEvaluator
import com.example.domain.StrategyRuleConfig
import com.example.domain.TechnicalIndicators
import com.example.domain.TradingCalculators
import com.example.domain.formatCompactChartPrice
import com.example.domain.formatCryptoPrice
import com.example.domain.stringsFor
import com.example.ui.notifications.TradeCloseSummary
import com.google.firebase.Timestamp
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import kotlin.math.sin

class ExampleUnitTest {

  @Test
  fun `bilingual strings support English and Arabic navigation and labels`() {
    val en = stringsFor("en")
    val ar = stringsFor("ar")
    assertFalse(en.isArabic)
    assertTrue(ar.isArabic)
    assertEquals("Home", en.navHome)
    assertEquals("Trade", en.navTrade)
    assertEquals("AI Center", en.navAiCenter)
    assertEquals("START AI", en.startAi)
    assertTrue(ar.startAi.contains("تشغيل"))
  }

  @Test
  fun `deterministic risk validator enforces capital cap, live lock, and emergency halt`() {
    val base = RiskEvaluationInput(
      action = "BUY",
      symbol = "BTCUSDT",
      confidence = 0.85,
      entryPrice = 95000.0,
      stopLoss = 93000.0,
      takeProfit = 100000.0,
      positionFraction = 0.25,
      allocatedCapitalUsdt = 2000.0,
      usedCapitalUsdt = 0.0,
      dailyPnlUsdt = 0.0,
      openPositionsCount = 0,
      openSymbols = emptyList(),
      maxRiskPerTradePct = 1.5,
      maxDailyLossPct = 5.0,
      maxOpenPositions = 4,
      maxExposurePct = 60.0,
      minRiskRewardRatio = 1.8,
      engineStatus = "RUNNING",
      tradingMode = "PAPER",
      liveModeUnlocked = false
    )

    val ok = DeterministicRiskValidator.evaluate(base)
    assertTrue(ok.approved)
    assertTrue(ok.notionalUsdt <= 2000.0)
    assertTrue(ok.riskRewardRatio >= 1.8)

    val emergency = DeterministicRiskValidator.evaluate(base.copy(engineStatus = "EMERGENCY_HALT"))
    assertFalse(emergency.approved)

    val liveLocked = DeterministicRiskValidator.evaluate(base.copy(tradingMode = "LIVE", liveModeUnlocked = false))
    assertFalse(liveLocked.approved)
  }

  @Test
  fun `technical indicators, vwap, volatility, correlation, and custom strategy backtest compute accurately`() {
    val barsA = mutableListOf<CandleBar>()
    val barsB = mutableListOf<CandleBar>()
    var priceA = 100.0
    var priceB = 50.0
    for (i in 0 until 120) {
      val nextA = priceA + sin(i / 5.0) * 2.0 + 0.15
      val nextB = priceB + sin(i / 5.0) * 1.1 + 0.08
      barsA.add(CandleBar(1700000000000L + i * 3600_000L, priceA, maxOf(priceA, nextA) + 1.0, minOf(priceA, nextA) - 1.0, nextA, 1200.0 + (i % 7) * 100.0))
      barsB.add(CandleBar(1700000000000L + i * 3600_000L, priceB, maxOf(priceB, nextB) + 0.5, minOf(priceB, nextB) - 0.5, nextB, 800.0 + (i % 5) * 50.0))
      priceA = nextA
      priceB = nextB
    }
    val snap = TechnicalIndicators.analyze("BTCUSDT", barsA)
    assertTrue(snap.rsi14 in 0.0..100.0)
    assertTrue(snap.vwap > 0.0)
    assertTrue(snap.sma20 > 0.0)
    assertTrue(snap.adx14 in 0.0..100.0)
    assertTrue(snap.emaAlignment.isNotBlank())
    assertTrue(snap.setupRegime.isNotBlank())

    val vol = TechnicalIndicators.computeVolatility("BTCUSDT", barsA, "1h")
    assertTrue(vol.atr14 > 0.0)
    assertTrue(vol.annualizedVolPct > 0.0)

    val corr = TechnicalIndicators.computePearsonCorrelationMatrix(mapOf("BTCUSDT" to barsA, "ETHUSDT" to barsB))
    assertEquals(1.0, corr["BTCUSDT" to "BTCUSDT"] ?: 0.0, 0.001)
    assertTrue((corr["BTCUSDT" to "ETHUSDT"] ?: 0.0) > 0.85)

    val bt = TechnicalIndicators.runCustomStrategySimulation(
      candles = barsA,
      symbol = "BTCUSDT",
      timeframe = "1h",
      rule = StrategyRuleConfig(name = "Custom EMA", fastEma = 9, slowEma = 21, rsiBuyMax = 70.0, requireMacdPositive = false, requirePriceAboveVwap = false)
    )
    assertEquals("BTCUSDT", bt.symbol)
  }

  @Test
  fun `trading calculators produce deterministic futures risk, pnl, rr, fee, breakeven, and fibonacci math`() {
    val size = TradingCalculators.calculatePositionSize(1000.0, 2.0, 100.0, 95.0)
    assertEquals(20.0, size.riskAmountUsdt, 0.001)
    assertEquals(4.0, size.assetQuantity, 0.001)
    assertEquals(400.0, size.positionNotionalUsdt, 0.001)

    val pnl = TradingCalculators.calculatePnl(isLong = true, entryPrice = 100.0, exitPrice = 110.0, quantity = 2.0, feeRatePct = 0.10)
    assertEquals(20.0, pnl.grossPnlUsdt, 0.001)
    assertTrue(pnl.totalFeesUsdt > 0.4)
    assertEquals(pnl.grossPnlUsdt - pnl.totalFeesUsdt, pnl.netPnlUsdt, 0.001)

    val rr = TradingCalculators.calculateRiskReward(100.0, 95.0, 115.0)
    assertEquals(3.0, rr.ratio, 0.001)
    assertEquals(25.0, rr.requiredWinRatePct, 0.01)

    val compound = TradingCalculators.calculateCompound(1000.0, 10.0, 2, 0.0)
    assertEquals(1210.0, compound.finalBalance, 0.01)

    val fee = TradingCalculators.calculateTradingFee(500.0, 0.10)
    assertEquals(0.5, fee.feeUsdt, 0.001)

    val liq = TradingCalculators.estimateLiquidationPrice(true, 100.0, 10.0, 0.5)
    assertTrue(liq.estimatedLiquidationPrice in 90.0..91.0)

    val be = TradingCalculators.calculateBreakEven(100.0, 0.10, 0.10)
    assertTrue(be.breakEvenPrice > 100.19 && be.breakEvenPrice < 100.22)

    val fib = TradingCalculators.calculateFibonacci(200.0, 100.0, isUptrend = true)
    val halfLevel = fib.levels.first { it.first.contains("50.0") }.second
    assertEquals(150.0, halfLevel, 0.01)
  }

  @Test
  fun `binance futures public endpoints prioritize fapi host with testnet failover`() {
    assertEquals("https://fapi.binance.com/", NetworkFactory.FUTURES_PUBLIC_HOSTS.first())
    assertEquals("https://demo-fapi.binance.com/", NetworkFactory.FUTURES_TESTNET_HOSTS.first())
    assertTrue(NetworkFactory.publicFuturesApis(testnet = false).size >= 2)
  }

  @Test
  fun `autonomous ai agent sanitizes legacy nvidia models and defaults to gemini-4-hydrogen`() {
    assertEquals("gemini-4-hydrogen", AutonomousAiAgent.sanitizeSupportedModel("nvidia/llama-3.1-nemotron-ultra-253b-v1"))
    assertEquals("gemini-3.5-flash-lite", AutonomousAiAgent.sanitizeSupportedModel("gemini-3.5-flash-lite"))
    val defaults = AiConfig()
    assertEquals("gemini-4-hydrogen", defaults.modelId)
    assertEquals("firebase-ai-logic", defaults.endpointHost)
  }

  @Test
  fun `directional geometry validator verifies LONG SHORT BUY SELL and rejects inverted SL TP`() {
    val validLong = DeterministicRiskValidator.validateDirectionalGeometry("LONG", 458.0, 452.0, 470.0, 1.8)
    assertTrue(validLong.valid)
    assertTrue(validLong.riskRewardRatio >= 1.8)

    val validShort = DeterministicRiskValidator.validateDirectionalGeometry("SHORT", 0.003807, 0.003880, 0.003650, 1.8)
    assertTrue(validShort.valid)
    assertTrue(validShort.riskRewardRatio >= 1.8)

    val invalidShort = DeterministicRiskValidator.validateDirectionalGeometry("SHORT", 0.003807, 0.003700, 0.003900, 1.5)
    assertFalse(invalidShort.valid)

    val invalidBuy = DeterministicRiskValidator.validateDirectionalGeometry("BUY", 100.0, 102.0, 110.0, 1.5)
    assertFalse(invalidBuy.valid)
  }

  @Test
  fun `binance websocket stream parsers decode ticker, sub-cent precision, kline, and zero capital defaults`() {
    assertEquals(0.0, TradingConfig().allocatedCapitalUsdt, 0.0001)

    val wsUrl = BinanceStreamParser.buildCombinedStreamUrl(
      symbols = listOf("BTCUSDT", "ETHUSDT"),
      activeSymbol = "ETHUSDT",
      interval = "15m",
      testnet = false
    )
    assertTrue(wsUrl.startsWith("wss://fstream.binance.com/stream?streams="))
    assertTrue(wsUrl.contains("btcusdt@ticker"))
    assertTrue(wsUrl.contains("ethusdt@kline_15m"))

    val testnetWsUrl = BinanceStreamParser.buildCombinedStreamUrl(
      symbols = listOf("BTCUSDT"),
      activeSymbol = "BTCUSDT",
      interval = "1h",
      testnet = true
    )
    assertTrue(testnetWsUrl.startsWith("wss://demo-fstream.binance.com/stream?streams="))

    val tickerJson = """
      {"stream":"homeusdt@ticker","data":{"e":"24hrTicker","E":1765300000000,"s":"HOMEUSDT","P":"16.03","c":"0.003807","o":"0.003281","h":"0.004213","l":"0.003249","q":"18060000.0"}}
    """.trimIndent()
    val parsedTicker = BinanceStreamParser.parseTickerStreamMessage(tickerJson)
    assertNotNull(parsedTicker)
    assertEquals("HOMEUSDT", parsedTicker!!.symbol)
    assertEquals(0.003807, parsedTicker.lastPrice, 0.000001)
    assertEquals(16.03, parsedTicker.priceChangePercent, 0.001)

    assertEquals("$0.003807", formatCryptoPrice(0.003807))
    assertEquals("$0.003807", formatCompactChartPrice(0.003807))
    assertEquals("$457.80", formatCryptoPrice(457.80))

    val klineJson = """
      {"stream":"bnbusdt@kline_1h","data":{"e":"kline","E":1765300001000,"s":"BNBUSDT","k":{"t":1765299600000,"i":"1h","o":"456.00","c":"457.80","h":"458.20","l":"455.50","v":"12450.5"}}}
    """.trimIndent()
    val parsedKline = BinanceStreamParser.parseKlineStreamMessage(klineJson)
    assertNotNull(parsedKline)
    assertEquals("BNBUSDT", parsedKline!!.first)
    assertEquals("1h", parsedKline.second)
    assertEquals(457.80, parsedKline.third.close, 0.001)
  }

  @Test
  fun `backend api factory enforces https and accepts cloudflare workers dev urls`() {
    val workerApi = NetworkFactory.createBackendApi("https://nemotrade-ai-worker.example.workers.dev")
    assertNotNull(workerApi)
    val insecureApi = NetworkFactory.createBackendApi("http://evil.example.com")
    assertEquals(null, insecureApi)
    val blankApi = NetworkFactory.createBackendApi("   ")
    assertEquals(null, blankApi)
  }

  @Test
  fun `4-digit access code login accepts 1995 and rejects invalid PINs`() {
    assertTrue(LocalPinSession.isValidAccessPin("1995"))
    assertTrue(LocalPinSession.isValidAccessPin(" 1995 "))
    assertFalse(LocalPinSession.isValidAccessPin("0000"))
    assertFalse(LocalPinSession.isValidAccessPin("199"))
    assertFalse(LocalPinSession.isValidAccessPin("19950"))
    assertTrue(LocalPinSession.isLocalUser(LocalPinSession.LOCAL_PIN_USER_ID))
    assertFalse(LocalPinSession.isLocalUser("firebase_uid_abc"))

    val alertId = LocalPinTradingStore.createPriceAlert(
      PriceAlert(symbol = "BTCUSDT", targetPrice = 100_000.0, condition = "ABOVE", note = "Test")
    )
    assertTrue(LocalPinTradingStore.alerts.value.any { it.id == alertId && it.symbol == "BTCUSDT" })
    LocalPinTradingStore.deleteAlert(alertId)
    assertFalse(LocalPinTradingStore.alerts.value.any { it.id == alertId })
  }

  @Test
  fun `local pin store syncs binance status, error formatter extracts json detail, and chart vision validates geometry`() {
    val status = com.example.data.model.BinanceStatus(
      connected = true,
      environment = "TESTNET",
      maskedApiKey = "6KhE****8ysV",
      spotPermissionVerified = true,
      withdrawalsDisabledVerified = true,
      lastSyncMessage = "Verified"
    )
    LocalPinTradingStore.updateBinanceStatus(status)
    assertTrue(LocalPinTradingStore.binanceStatus.value.connected)
    assertEquals("6KhE****8ysV", LocalPinTradingStore.binanceStatus.value.maskedApiKey)

    val errJson = """{"error":"Unauthorized","detail":"Missing Authorization Bearer token or X-Worker-Token."}"""
    val httpEx = retrofit2.HttpException(
      retrofit2.Response.error<String>(
        401,
        errJson.toResponseBody(null)
      )
    )
    val formatted = com.example.ui.formatNetworkThrowable(httpEx)
    assertTrue(formatted.contains("HTTP 401"))
    assertTrue(formatted.contains("Missing Authorization Bearer token"))

    val vision = AutonomousAiAgent().validateChartVisionFields(
      rawSymbol = "BTC/USDT",
      rawMarketType = "SPOT",
      detectedPrice = 95000.0,
      detectedMa60 = 94000.0,
      rawAction = "BUY",
      rawConfidence = 0.85,
      rawEntryPrice = 95000.0,
      rawStopLoss = 93000.0,
      rawTakeProfit = 99000.0,
      supportLevel = 92500.0,
      resistanceLevel = 100000.0,
      patternDetected = "Breakout",
      volumeAnalysis = "Strong",
      invalidationCondition = "Below 93000",
      reasoning = "Clean R:R setup",
      minConfidence = 0.7,
      minRiskRewardRatio = 1.6,
      modelUsed = "gemini-4-hydrogen",
      latencyMs = 420L,
      liveBinanceMatched = true
    )
    assertEquals("BTCUSDT", vision.symbol)
    assertEquals("PERP", vision.marketType)
    assertEquals("LONG", vision.action)
    assertEquals("LONG", vision.futuresExecutionAction)
    assertTrue(vision.geometryVerified)
    assertTrue(vision.riskRewardRatio >= 1.9)
  }

  @Test
  fun `futures risk validator supports LONG and SHORT with leverage, $1_80 account, and liquidation buffer guard`() {
    val futShortInput = RiskEvaluationInput(
      action = "SHORT",
      symbol = "BTCUSDT",
      confidence = 0.85,
      entryPrice = 95000.0,
      stopLoss = 97000.0,
      takeProfit = 90000.0,
      positionFraction = 0.25,
      allocatedCapitalUsdt = 100.0,
      usedCapitalUsdt = 0.0,
      dailyPnlUsdt = 0.0,
      openPositionsCount = 0,
      openSymbols = emptyList(),
      maxRiskPerTradePct = 5.0,
      maxDailyLossPct = 10.0,
      maxOpenPositions = 4,
      maxExposurePct = 80.0,
      minRiskRewardRatio = 1.8,
      engineStatus = "RUNNING",
      tradingMode = "PAPER",
      liveModeUnlocked = false,
      minConfidence = 0.7,
      marketCategory = "FUTURES",
      futuresLeverage = 5
    )

    val okShort = DeterministicRiskValidator.evaluate(futShortInput)
    assertTrue(okShort.approved)
    assertTrue(okShort.notionalUsdt >= 5.0)
    assertEquals(2.5, okShort.riskRewardRatio, 0.01)

    val okLong = DeterministicRiskValidator.evaluate(
      futShortInput.copy(action = "LONG", stopLoss = 93000.0, takeProfit = 100000.0)
    )
    assertTrue(okLong.approved)

    val invertedShort = DeterministicRiskValidator.evaluate(
      futShortInput.copy(stopLoss = 93000.0, takeProfit = 100000.0)
    )
    assertFalse(invertedShort.approved)

    // Small $1.80 USD-M account at 10x leverage ($1.80 * 10 = $18 capacity >= $5 min notional)
    val smallAcctOk = DeterministicRiskValidator.evaluate(
      futShortInput.copy(
        action = "LONG",
        allocatedCapitalUsdt = 1.80,
        futuresLeverage = 10,
        positionFraction = 0.50,
        entryPrice = 100.0,
        stopLoss = 98.5,
        takeProfit = 103.5
      )
    )
    assertTrue(smallAcctOk.approved)
    assertTrue(smallAcctOk.notionalUsdt >= 5.0)

    // Wide 10% SL at 10x leverage violates liquidation safety buffer (0.80 / 10 = 8%)
    val liqUnsafe = DeterministicRiskValidator.evaluate(
      futShortInput.copy(
        action = "LONG",
        allocatedCapitalUsdt = 100.0,
        futuresLeverage = 10,
        entryPrice = 100.0,
        stopLoss = 90.0,
        takeProfit = 125.0
      )
    )
    assertFalse(liqUnsafe.approved)
  }

  @Test
  fun `local pin store calculates Futures SHORT PnL and effective margin accurately`() {
    LocalPinTradingStore.positions.value = emptyList()
    LocalPinTradingStore.trades.value = emptyList()

    val posProfit = SpotPosition(
      symbol = "ETHUSDT",
      mode = "PAPER",
      marketCategory = "FUTURES",
      positionSide = "SHORT",
      leverage = 5L,
      marginUsdt = 20.0,
      entryPrice = 2000.0,
      currentPrice = 2000.0,
      quantity = 0.05,
      notionalUsdt = 100.0,
      stopLoss = 2100.0,
      takeProfit = 1800.0,
      status = "OPEN"
    )
    assertEquals(20.0, posProfit.effectiveMarginUsdt(), 0.0001)

    LocalPinTradingStore.openPositionAndTrade(
      posProfit,
      TradeRecord(
        symbol = "ETHUSDT",
        side = "SELL",
        mode = "PAPER",
        marketCategory = "FUTURES",
        positionSide = "SHORT",
        leverage = 5L,
        quantity = 0.05,
        price = 2000.0,
        notionalUsdt = 100.0
      )
    )
    val storedPos = LocalPinTradingStore.positions.value.first()
    val pnlGain = LocalPinTradingStore.closePositionAndRecordTrade(storedPos, 1800.0, "CLOSED")
    assertTrue(pnlGain > 9.9)
    assertEquals("BUY", LocalPinTradingStore.trades.value.first().side)

    val posLoss = storedPos.copy(id = "loss_short_pos")
    val pnlLoss = LocalPinTradingStore.closePositionAndRecordTrade(posLoss, 2100.0, "CLOSED")
    assertTrue(pnlLoss < -5.0)
  }

  @Test
  fun `strategy gate evaluator enforces confluence, funding safety, and active user strategy rules`() {
    val uptrendBars = (0 until 60).map { i ->
      val base = 100.0 + i * 0.6
      CandleBar(1700000000000L + i * 3600_000L, base, base + 0.8, base - 0.3, base + 0.4, 2500.0)
    }
    val snap = TechnicalIndicators.analyze("BTCUSDT", uptrendBars).copy(
      adx14 = 32.0,
      rsi14 = 56.0,
      macdLine = 1.2,
      macdSignal = 0.6,
      vwap = 128.0,
      lastPrice = 135.0,
      atrPct = 1.8,
      quantScore = 65.0
    )
    val matchingStrategy = TradingStrategy(
      name = "Trend EMA 9/21",
      symbol = "BTCUSDT",
      fastEma = 9L,
      slowEma = 21L,
      rsiBuyMax = 70.0,
      requireMacd = true,
      requireVwap = true,
      active = true
    )

    val passGate = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
      action = "LONG",
      symbol = "BTCUSDT",
      confidence = 0.82,
      entryPrice = 135.0,
      stopLoss = 131.0,
      takeProfit = 144.0,
      snap = snap,
      higherTimeframeBias = "BULLISH",
      fundingRatePct = 0.01,
      activeStrategies = listOf(matchingStrategy),
      candles = uptrendBars,
      minConfidence = 0.70,
      minRiskRewardRatio = 1.8
    )
    assertTrue(passGate.passed)

    val crowdedFundingFail = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
      action = "LONG",
      symbol = "BTCUSDT",
      confidence = 0.82,
      entryPrice = 135.0,
      stopLoss = 131.0,
      takeProfit = 144.0,
      snap = snap,
      higherTimeframeBias = "BULLISH",
      fundingRatePct = 0.14,
      activeStrategies = listOf(matchingStrategy),
      candles = uptrendBars,
      minConfidence = 0.70,
      minRiskRewardRatio = 1.8
    )
    assertFalse(crowdedFundingFail.passed)

    val rsiFailStrategy = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
      action = "LONG",
      symbol = "BTCUSDT",
      confidence = 0.82,
      entryPrice = 135.0,
      stopLoss = 131.0,
      takeProfit = 144.0,
      snap = snap.copy(rsi14 = 80.0),
      higherTimeframeBias = "BULLISH",
      fundingRatePct = 0.01,
      activeStrategies = listOf(matchingStrategy),
      candles = uptrendBars,
      minConfidence = 0.70,
      minRiskRewardRatio = 1.8
    )
    assertFalse(rsiFailStrategy.passed)
  }

  @Test
  fun `keep tracking dynamically locks breakeven, trails ATR, never widens loss, and formats close summary`() {
    val snap = IndicatorSnapshot(
      symbol = "SOLUSDT",
      lastPrice = 104.0,
      ema9 = 103.5,
      ema21 = 101.0,
      ema50 = 98.0,
      emaAlignment = "BULLISH_STACK",
      vwap = 101.5,
      vwapDistancePct = 2.4,
      rsi14 = 61.0,
      adx14 = 24.0,
      macdLine = 0.9,
      macdSignal = 0.4,
      macdHistogram = 0.5,
      bbUpper = 106.0,
      bbLower = 97.0,
      bbPercentB = 0.78,
      atr14 = 2.0,
      atrPct = 1.9,
      recentSupport = 98.0,
      recentResistance = 108.0,
      volumeRatio = 1.4,
      quantScore = 60.0,
      trendBias = "BULLISH",
      setupRegime = "TREND_UP"
    )

    // Price in drawdown: HOLD, never widen SL
    val holdLoss = StrategyGateEvaluator.evaluateKeepTrackingAdjustment(
      positionSide = "LONG",
      entryPrice = 100.0,
      currentPrice = 99.0,
      currentStopLoss = 96.0,
      currentTakeProfit = 108.0,
      snap = snap
    )
    assertEquals(KeepTrackingAction.HOLD, holdLoss.action)

    // Price moved >= 1.5x ATR (3.0 pts) -> ATR_TRAIL tightens SL above entry
    val trail = StrategyGateEvaluator.evaluateKeepTrackingAdjustment(
      positionSide = "LONG",
      entryPrice = 100.0,
      currentPrice = 104.5,
      currentStopLoss = 96.0,
      currentTakeProfit = 110.0,
      snap = snap.copy(lastPrice = 104.5)
    )
    assertEquals(KeepTrackingAction.ADJUST_SL, trail.action)
    assertTrue((trail.newStopLoss ?: 0.0) > 100.0)

    // Strong runner near TP -> ADJUST_SL_AND_TP
    val runner = StrategyGateEvaluator.evaluateKeepTrackingAdjustment(
      positionSide = "LONG",
      entryPrice = 100.0,
      currentPrice = 107.6,
      currentStopLoss = 101.0,
      currentTakeProfit = 108.0,
      snap = snap.copy(adx14 = 33.0, lastPrice = 107.6)
    )
    assertEquals(KeepTrackingAction.ADJUST_SL_AND_TP, runner.action)
    assertTrue((runner.newTakeProfit ?: 0.0) > 108.0)

    val closeSummary = TradeCloseSummary(
      symbol = "SOLUSDT",
      positionSide = "LONG",
      leverage = 5,
      mode = "TESTNET",
      entryPrice = 100.0,
      exitPrice = 107.6,
      quantity = 2.0,
      netPnlUsdt = 15.04,
      roePct = 37.6,
      totalFeesUsdt = 0.16,
      durationMs = 3_725_000L,
      closingReason = "Take-Profit Target Reached"
    )
    assertEquals("1h 2m", TradeCloseSummary.formatDuration(closeSummary.durationMs))
    val body = TradeCloseSummary.buildDetailedBody(closeSummary)
    assertTrue(body.contains("SOLUSDT"))
    assertTrue(body.contains("Fees:"))
    assertTrue(body.contains("Reason: Closed at protective target before the timer (duration is a maximum)"))
  }

  @Test
  fun `direct binance futures client signs hmac-sha256, rounds steps, and distinguishes Edge WAF from permission errors`() {
    // Official Binance HMAC-SHA256 test vector
    val query = "symbol=LTCBTC&side=BUY&type=LIMIT&timeInForce=GTC&quantity=1&price=0.1&recvWindow=5000&timestamp=1499827319559"
    val secret = "NhqPtmdSJYdKjVHjA7PZj4Mge3R5YNiP1e3UZjInClVN65XAbvqqM6A7H5fATj0j"
    val sig = DirectBinanceFuturesClient.hmacSha256Hex(query, secret)
    assertEquals("c8db56825ae71d6d79447849e617115f4a920fa2acdcab2b053c4b2838bd6b71", sig)

    assertEquals(1.23, DirectBinanceFuturesClient.roundStep(1.239, 0.01), 0.0001)
    assertEquals("0.005", DirectBinanceFuturesClient.formatStep(0.0054, 0.001))
    assertEquals("ABCD****WXYZ", DirectBinanceFuturesClient.maskApiKey("ABCD12345678WXYZ"))

    val wafEx = retrofit2.HttpException(
      retrofit2.Response.error<String>(
        502,
        """{"error":"Binance Futures API error (403): Edge WAF HTTP 403","wafBlocked":true}""".toResponseBody(null)
      )
    )
    assertTrue(DirectBinanceFuturesClient.isWorkerEdgeBlocked(wafEx))
    val formattedWaf = com.example.ui.formatNetworkThrowable(wafEx)
    assertTrue(formattedWaf.contains("Edge WAF"))

    val permRejectEx = retrofit2.HttpException(
      retrofit2.Response.error<String>(
        403,
        """{"error":"SECURITY REJECTION: Disable withdrawal permissions on your Binance API key before connecting."}""".toResponseBody(null)
      )
    )
    assertFalse(DirectBinanceFuturesClient.isWorkerEdgeBlocked(permRejectEx))
  }

  @Test
  fun `safe server time offset prevents -1021 ahead errors under asymmetric 4G TLS handshake latency`() {
    // Device clock equals Binance clock (0ms true skew), but cold 4G+ TLS handshake takes 2200ms
    // before Binance records serverTime and 100ms for response return: t0=10000, serverTime=12200, t1=12300.
    val t0 = 10_000L
    val serverTime = 12_200L
    val t1 = 12_300L

    val offset = DirectBinanceFuturesClient.computeSafeServerOffsetMs(
      serverTimeMs = serverTime,
      t0Ms = t0,
      t1Ms = t1,
      safetyBehindMs = 400L
    )
    // Next warm request fires immediately at t1 (true Binance server time = 12300) and arrives in 50ms (12350).
    val signedTimestamp = t1 + offset
    val binanceReceiveServerTime = t1 + 50L
    val diffAhead = signedTimestamp - binanceReceiveServerTime

    // Must be strictly <= 0 (never ahead of Binance serverTime) and well inside 15000ms recvWindow.
    assertTrue("Expected signedTimestamp <= serverTime, diff=$diffAhead", diffAhead <= 0L)
    assertTrue("Expected signedTimestamp within recvWindow, diff=$diffAhead", -diffAhead < DirectBinanceFuturesClient.DEFAULT_RECV_WINDOW_MS)

    assertTrue(
      DirectBinanceFuturesClient.isTimestampError(
        IllegalStateException("Binance Futures API error (400/-1021): Timestamp for this request was 1000ms ahead of the server's time")
      )
    )
    assertFalse(
      DirectBinanceFuturesClient.isTimestampError(
        IllegalStateException("Binance Futures API error (401/-2015): Invalid API-key, IP, or permissions for action.")
      )
    )
  }

  @Test
  fun `ipv4 first dns places IPv4 before IPv6 and credential rejection helper separates auth from worker WAF`() {
    val v6a = InetAddress.getByAddress("fapi.binance.com", ByteArray(16) { if (it == 0) 0x26 else 1 })
    val v4a = InetAddress.getByAddress("fapi.binance.com", byteArrayOf(52, 84, 1, 2))
    val v6b = InetAddress.getByAddress("fapi.binance.com", ByteArray(16) { if (it == 0) 0x2a else 2 })
    val v4b = InetAddress.getByAddress("fapi.binance.com", byteArrayOf(54, 192.toByte(), 3, 4))

    val sorted = NetworkFactory.sortIpv4First(listOf(v6a, v4a, v6b, v4b))
    assertEquals(listOf(v4a, v4b, v6a, v6b), sorted)

    // IPv6-only list remains intact as fallback
    assertEquals(listOf(v6a, v6b), NetworkFactory.sortIpv4First(listOf(v6a, v6b)))

    assertTrue(
      DirectBinanceFuturesClient.isBinanceCredentialRejection(
        IllegalStateException("Binance USD-M Futures rejected API key (-2015).")
      )
    )
    assertFalse(
      DirectBinanceFuturesClient.isBinanceCredentialRejection(
        IllegalStateException("Worker Access Token required in Settings")
      )
    )
  }

  @Test
  fun `risk validator emits INSUFFICIENT BALANCE TRADE SKIPPED without escalating leverage or risk limits`() {
    val zeroCap = RiskEvaluationInput(
      action = "LONG",
      symbol = "BTCUSDT",
      confidence = 0.90,
      entryPrice = 90000.0,
      stopLoss = 88500.0,
      takeProfit = 93500.0,
      positionFraction = 0.50,
      allocatedCapitalUsdt = 0.0,
      usedCapitalUsdt = 0.0,
      dailyPnlUsdt = 0.0,
      openPositionsCount = 0,
      openSymbols = emptyList(),
      maxRiskPerTradePct = 2.0,
      maxDailyLossPct = 5.0,
      maxOpenPositions = 3,
      maxExposurePct = 80.0,
      minRiskRewardRatio = 1.5,
      engineStatus = "RUNNING",
      tradingMode = "TESTNET",
      liveModeUnlocked = false,
      minConfidence = 0.70,
      marketCategory = "FUTURES",
      futuresLeverage = 5,
      minNotionalUsdt = 5.0,
      minQty = 0.001
    )
    val zeroOut = DeterministicRiskValidator.evaluate(zeroCap)
    assertFalse(zeroOut.approved)
    assertEquals(0.0, zeroOut.notionalUsdt, 0.0001)
    assertTrue(zeroOut.reason.startsWith("INSUFFICIENT BALANCE — TRADE SKIPPED"))

    // $0.50 * 5x * 0.50 = $1.25 < $5 minNotional: must SKIP, never force leverage higher
    val tinyOut = DeterministicRiskValidator.evaluate(zeroCap.copy(allocatedCapitalUsdt = 0.50))
    assertFalse(tinyOut.approved)
    assertEquals(0.0, tinyOut.quantity, 0.0001)
    assertTrue(tinyOut.reason.startsWith("INSUFFICIENT BALANCE — TRADE SKIPPED"))
    assertTrue(tinyOut.reason.contains("5x leverage preserved"))

    // Below Binance symbol minQty even when notional >= $5
    val minQtyOut = DeterministicRiskValidator.evaluate(
      zeroCap.copy(
        allocatedCapitalUsdt = 100.0,
        positionFraction = 0.25,
        futuresLeverage = 5,
        maxRiskPerTradePct = 1.0,
        entryPrice = 90000.0,
        stopLoss = 88000.0,
        takeProfit = 95000.0,
        minQty = 0.01
      )
    )
    assertFalse(minQtyOut.approved)
    assertTrue(minQtyOut.reason.startsWith("INSUFFICIENT BALANCE — TRADE SKIPPED"))
    assertTrue(minQtyOut.reason.contains("minQty"))
  }

  @Test
  fun `formatNetworkThrowable extracts structured Worker component, binanceCode, and recommendedAction`() {
    val errJson = """{"error":"Order rejected by Binance","component":"BINANCE_ORDER_ENGINE","binanceCode":-2019,"recommendedAction":"Deposit USDT or reduce position size."}"""
    val httpEx = retrofit2.HttpException(
      retrofit2.Response.error<String>(
        400,
        errJson.toResponseBody(null)
      )
    )
    val formatted = com.example.ui.formatNetworkThrowable(httpEx)
    assertTrue(formatted.contains("HTTP 400"))
    assertTrue(formatted.contains("Order rejected by Binance"))
    assertTrue(formatted.contains("BINANCE_ORDER_ENGINE"))
    assertTrue(formatted.contains("code=-2019"))
    assertTrue(formatted.contains("Deposit USDT or reduce position size."))

    val check = com.example.data.remote.DiagnosticCheckDto(
      key = "STOP_LOSS_VERIFIED",
      label = "STOP_LOSS_VERIFIED",
      ok = true,
      status = "PASS",
      component = "BINANCE_BRACKET_SL",
      httpStatus = 200,
      message = "Verified"
    )
    assertTrue(check.ok)
    assertEquals("PASS", check.status)
  }

  @Test
  fun `minimum order eligibility checker skips expensive pairs, checks fees risk exposure liq safety, and never increases leverage`() {
    val btc = com.example.domain.SymbolEligibilityInput(
      symbol = "BTCUSDT",
      lastPrice = 95000.0,
      minNotional = 50.0,
      minQty = 0.001,
      stepSize = 0.001,
      atrPct = 1.0
    )
    val sol = com.example.domain.SymbolEligibilityInput(
      symbol = "SOLUSDT",
      lastPrice = 150.0,
      minNotional = 5.0,
      minQty = 0.1,
      stepSize = 0.1,
      atrPct = 1.2
    )

    // With $2.50 USDT at 5x & 5% risk: BTCUSDT ($95 min order at 0.001 step -> $19+ margin) is skipped; SOLUSDT ($15 min order at 0.1 step) is checked precisely!
    val reportLow = com.example.domain.MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = listOf(btc, sol),
      cfg = com.example.domain.EligibilityAccountConfig(
        availableUsdt = 5.50,
        usedMarginUsdt = 0.0,
        configuredLeverage = 5,
        maxRiskPerTradePct = 5.0,
        maxExposurePct = 80.0
      )
    )
    assertEquals(1, reportLow.eligibleCount)
    assertEquals("SOLUSDT", reportLow.cheapestEligibleSymbol)
    val btcRes = reportLow.results.first { it.symbol == "BTCUSDT" }
    assertFalse(btcRes.eligible)
    assertEquals("MARGIN_AND_FEES", btcRes.rejectionCode)
    assertEquals(5, btcRes.effectiveLeverage) // Leverage strictly preserved!

    // With $1.80 USDT at 5x & 1.5% risk: 0 markets eligible -> summaryReason clearly states min required capital
    val reportZero = com.example.domain.MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = listOf(
        btc,
        sol.copy(lastPrice = 10.0, minNotional = 5.0, minQty = 0.1, stepSize = 0.1) // effectiveMin = $5
      ),
      cfg = com.example.domain.EligibilityAccountConfig(
        availableUsdt = 1.80,
        configuredLeverage = 5,
        maxRiskPerTradePct = 1.5,
        maxExposurePct = 80.0
      )
    )
    assertEquals(0, reportZero.eligibleCount)
    assertTrue(reportZero.summaryReason.startsWith("INSUFFICIENT BALANCE — TRADE SKIPPED"))
    val cheapRes = reportZero.results.first { it.symbol == "SOLUSDT" }
    assertFalse(cheapRes.eligible)
    assertEquals("RISK_LIMIT", cheapRes.rejectionCode)
    assertTrue(cheapRes.minRequiredCapitalUsdt > 1.80)
    assertTrue(cheapRes.rejectionReason.contains("5x leverage preserved"))

    // Liquidation safety check: wide 12% stop at 10x leverage exceeds 8% buffer
    val liqUnsafe = com.example.domain.MinimumOrderEligibilityChecker.evaluateSymbol(
      sym = sol.copy(lastPrice = 10.0, minNotional = 5.0, explicitStopDistancePct = 0.12),
      cfg = com.example.domain.EligibilityAccountConfig(
        availableUsdt = 500.0,
        configuredLeverage = 10,
        maxRiskPerTradePct = 5.0,
        maxExposurePct = 80.0
      )
    )
    assertFalse(liqUnsafe.eligible)
    assertFalse(liqUnsafe.liquidationSafe)
    assertEquals("LIQUIDATION_SAFETY", liqUnsafe.rejectionCode)
  }

  @Test
  fun `small balance min order policy makes 4_55 USDT eligible within 5 pct cap and rejects beyond it`() {
    val cheap = com.example.domain.SymbolEligibilityInput(
      symbol = "4USDT",
      lastPrice = 0.01,
      minNotional = 5.0,
      minQty = 1.0,
      stepSize = 1.0,
      explicitStopDistancePct = 0.01803 // mirrors the reported $6.01 requirement at 1.5% risk
    )
    val expensive = com.example.domain.SymbolEligibilityInput(
      symbol = "BTCUSDT",
      lastPrice = 95000.0,
      minNotional = 50.0,
      minQty = 0.001,
      stepSize = 0.001,
      atrPct = 1.0
    )
    val cfg = com.example.domain.EligibilityAccountConfig(
      availableUsdt = 4.55,
      configuredLeverage = 5,
      maxRiskPerTradePct = 1.5,
      maxExposurePct = 80.0
    )
    val report = com.example.domain.MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = listOf(expensive, cheap),
      cfg = cfg
    )
    // Cheapest-to-enter market is surfaced first and is now eligible:
    // $5 notional at 5x needs ~$1.01 margin+fees; SL+fees ~$0.10 = ~2.1% of $4.55 (<= 5% cap).
    assertEquals("4USDT", report.results.first().symbol)
    assertEquals(1, report.eligibleCount)
    assertEquals("4USDT", report.cheapestEligibleSymbol)
    val cheapRes = report.results.first { it.symbol == "4USDT" }
    assertTrue(cheapRes.eligible)
    assertTrue(cheapRes.minRequiredCapitalUsdt <= 4.55)
    assertTrue(cheapRes.rejectionReason.contains("Small-balance min-order policy"))

    // A wide 6% stop makes SL+fees ~$0.31 = ~6.7% of $4.55: beyond the cap, still skipped.
    val wideStop = com.example.domain.MinimumOrderEligibilityChecker.evaluateSymbol(
      sym = cheap.copy(explicitStopDistancePct = 0.06),
      cfg = cfg
    )
    assertFalse(wideStop.eligible)
    assertEquals("RISK_LIMIT", wideStop.rejectionCode)

    // Risk validator agrees: $4.55 approves exactly the $5 minimum within the cap...
    val base = RiskEvaluationInput(
      action = "LONG",
      symbol = "4USDT",
      confidence = 0.90,
      entryPrice = 100.0,
      stopLoss = 98.197,
      takeProfit = 104.0,
      positionFraction = 0.50,
      allocatedCapitalUsdt = 4.55,
      usedCapitalUsdt = 0.0,
      dailyPnlUsdt = 0.0,
      openPositionsCount = 0,
      openSymbols = emptyList(),
      maxRiskPerTradePct = 1.5,
      maxDailyLossPct = 10.0,
      maxOpenPositions = 3,
      maxExposurePct = 80.0,
      minRiskRewardRatio = 1.5,
      engineStatus = "RUNNING",
      tradingMode = "TESTNET",
      liveModeUnlocked = false,
      minConfidence = 0.70,
      marketCategory = "FUTURES",
      futuresLeverage = 5,
      minNotionalUsdt = 5.0,
      minQty = 0.0,
      stepSize = 0.0
    )
    val approved = DeterministicRiskValidator.evaluate(base)
    assertTrue(approved.reason, approved.approved)
    assertEquals(5.0, approved.notionalUsdt, 0.0001)
    assertTrue(approved.reason.contains("small-balance min-order"))

    // ...and rejects when the stop loss would breach the 5% cap.
    val rejected = DeterministicRiskValidator.evaluate(
      base.copy(stopLoss = 94.0, takeProfit = 112.0)
    )
    assertFalse(rejected.approved)
    assertTrue(rejected.reason.startsWith("INSUFFICIENT BALANCE — TRADE SKIPPED"))
  }

  @Test
  fun `timeout errors are never misclassified as Edge WAF and never produce bare timeout text`() {
    val socketTimeout = java.net.SocketTimeoutException("timeout")
    assertTrue(DirectBinanceFuturesClient.isTimeoutError(socketTimeout))
    assertFalse(DirectBinanceFuturesClient.isWorkerEdgeBlocked(socketTimeout))
    val formattedSocket = com.example.ui.formatNetworkThrowable(socketTimeout)
    assertFalse(formattedSocket.equals("timeout", ignoreCase = true))
    assertTrue(formattedSocket.contains("timed out", ignoreCase = true))

    val http504 = retrofit2.HttpException(
      retrofit2.Response.error<String>(
        504,
        """{"error":"Gemini AI request timed out","component":"GEMINI_AI_TIMEOUT","httpStatus":504,"wafBlocked":false,"recommendedAction":"Retry Scan"}""".toResponseBody(null)
      )
    )
    assertTrue(DirectBinanceFuturesClient.isTimeoutError(http504))
    assertFalse(DirectBinanceFuturesClient.isWorkerEdgeBlocked(http504))
    val formatted504 = com.example.ui.formatNetworkThrowable(http504)
    assertTrue(formatted504.contains("HTTP 504 Timeout"))
    assertTrue(formatted504.contains("Gemini AI request timed out"))

    val connectEx = java.net.ConnectException("Failed to connect")
    assertFalse(DirectBinanceFuturesClient.isTimeoutError(connectEx))
    assertTrue(com.example.ui.formatNetworkThrowable(connectEx).contains("Network unreachable"))
  }

  @Test
  fun `gemini 503 high demand wrapped as 502 or 503 is never treated as Binance Edge WAF`() {
    val wrapped502 = retrofit2.HttpException(
      retrofit2.Response.error<String>(
        502,
        """{"error":"Gemini API HTTP 503: This model is currently experiencing high demand. Spikes in demand are usually temporary.","component":"WORKER_RUNTIME","httpStatus":502,"wafBlocked":false}""".toResponseBody(null)
      )
    )
    assertTrue(DirectBinanceFuturesClient.isGeminiAiError(wrapped502))
    assertFalse(DirectBinanceFuturesClient.isWorkerEdgeBlocked(wrapped502))
    val formatted502 = com.example.ui.formatNetworkThrowable(wrapped502)
    assertTrue(formatted502.contains("HTTP 503 high demand"))
    assertFalse(formatted502.contains("Edge WAF", ignoreCase = true))

    val clean503 = retrofit2.HttpException(
      retrofit2.Response.error<String>(
        503,
        """{"error":"Gemini AI temporarily overloaded (HTTP 503 across gemini-4-hydrogen, gemini-3.8-flash)","component":"GEMINI_AI_UNAVAILABLE","httpStatus":503,"wafBlocked":false}""".toResponseBody(null)
      )
    )
    assertTrue(DirectBinanceFuturesClient.isGeminiAiError(clean503))
    assertFalse(DirectBinanceFuturesClient.isWorkerEdgeBlocked(clean503))
    assertTrue(com.example.ui.formatNetworkThrowable(clean503).contains("HTTP 503 high demand"))

    val chain = AutonomousAiAgent.buildFailoverChain("gemini-3.5-flash-lite")
    assertEquals("gemini-3.5-flash-lite", chain.first())
    assertTrue(chain.containsAll(listOf("gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-argon")))
  }

  @Test
  fun `strategy gate scopes symbol-specific rules and moshi parses ranked multi-candidate response`() {
    val bars = (0 until 60).map { i ->
      val base = 0.20 + i * 0.001
      CandleBar(1700000000000L + i * 3600_000L, base, base + 0.002, base - 0.001, base + 0.0005, 50000.0)
    }
    val snap = TechnicalIndicators.analyze("DOGEUSDT", bars).copy(
      adx14 = 29.0,
      rsi14 = 58.0,
      macdLine = 0.002,
      macdSignal = 0.001,
      vwap = 0.25,
      lastPrice = 0.26,
      atrPct = 0.8,
      quantScore = 52.0
    )
    // Rule strictly scoped to XRPUSDT with impossible RSI limit must NOT block DOGEUSDT
    val xrpOnlyRule = TradingStrategy(
      name = "XRP Tight Pullback",
      symbol = "XRPUSDT",
      fastEma = 9L,
      slowEma = 21L,
      rsiBuyMax = 25.0,
      requireMacd = true,
      requireVwap = true,
      active = true
    )
    val dogeGate = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
      action = "LONG",
      symbol = "DOGEUSDT",
      confidence = 0.78,
      entryPrice = 0.26,
      stopLoss = 0.254,
      takeProfit = 0.275,
      snap = snap,
      higherTimeframeBias = "BULLISH",
      fundingRatePct = 0.01,
      activeStrategies = listOf(xrpOnlyRule),
      candles = bars,
      minConfidence = 0.70,
      minRiskRewardRatio = 1.6
    )
    assertTrue("XRP-only rule should not block DOGEUSDT: ${dogeGate.summaryReason}", dogeGate.passed)

    val json = """
      {
        "decision": {"action":"LONG","symbol":"DOGEUSDT","confidence":0.82,"entryPrice":0.26,"stopLoss":0.254,"takeProfit":0.275,"positionFraction":0.3,"recommendedLeverage":5,"setupType":"TREND_CONTINUATION"},
        "approved": true,
        "reason": "Selected #3 DOGEUSDT LONG",
        "modelUsed": "gemini-4-hydrogen",
        "scannedMarketsCount": 60,
        "deepAnalyzedCount": 3,
        "rankedSelection": {
          "totalMarketsAnalyzed": 60,
          "deepAnalyzedCount": 3,
          "validLongCount": 2,
          "validShortCount": 0,
          "rejectedCount": 2,
          "executionStatus": "SELECTED_FOR_EXECUTION",
          "selectedSymbol": "DOGEUSDT",
          "selectedDirection": "LONG",
          "selectedReason": "Selected #3 DOGEUSDT LONG (82%, R:R 1:2.50)",
          "candidates": [
            {"rank":1,"symbol":"BNBUSDT","direction":"NO_TRADE","confidence":0.35,"signalScore":12.0,"technicalValid":false,"strategyPassed":false,"executionEligible":true,"minRequiredCapitalUsdt":2.97,"riskApproved":false,"status":"REJECTED_TECHNICAL","rejectionReason":"Confidence 35% below threshold."},
            {"rank":2,"symbol":"BTCUSDT","direction":"LONG","confidence":0.85,"signalScore":84.5,"technicalValid":true,"strategyPassed":true,"executionEligible":false,"minRequiredCapitalUsdt":31.20,"riskApproved":false,"status":"REJECTED_ELIGIBILITY","rejectionReason":"Requires $31.20 > $4.55."},
            {"rank":3,"symbol":"DOGEUSDT","direction":"LONG","confidence":0.82,"signalScore":81.0,"entryPrice":0.26,"stopLoss":0.254,"takeProfit":0.275,"riskRewardRatio":2.5,"recommendedLeverage":5,"technicalValid":true,"strategyPassed":true,"executionEligible":true,"minRequiredCapitalUsdt":2.10,"riskApproved":true,"status":"SELECTED","rejectionReason":""}
          ]
        }
      }
    """.trimIndent()
    val moshi = com.squareup.moshi.Moshi.Builder().build()
    val adapter = moshi.adapter(com.example.data.remote.AnalyzeMarketsResponse::class.java)
    val parsed = adapter.fromJson(json)
    assertNotNull(parsed)
    val rep = parsed!!.rankedSelection
    assertNotNull(rep)
    assertEquals(60, rep!!.totalMarketsAnalyzed)
    assertEquals(2, rep.validLongCount)
    assertEquals(0, rep.validShortCount)
    assertEquals(2, rep.rejectedCount)
    assertEquals("DOGEUSDT", rep.selectedSymbol)
    assertEquals(3, rep.candidates.size)
    assertFalse(rep.candidates[0].technicalValid)
    assertTrue(rep.candidates[0].executionEligible)
    assertTrue(rep.candidates[1].technicalValid)
    assertFalse(rep.candidates[1].executionEligible)
    assertEquals("SELECTED", rep.candidates[2].status)
  }

  @Test
  fun `normalizeWorkerBaseUrl cleans user inputs and attaches X-Worker-Token header cleanly`() {
    assertEquals(
      "https://nemotrade-ai-worker.demo.workers.dev/",
      com.example.data.remote.NetworkFactory.normalizeWorkerBaseUrl("https://nemotrade-ai-worker.demo.workers.dev/health")
    )
    assertEquals(
      "https://nemotrade-ai-worker.demo.workers.dev/",
      com.example.data.remote.NetworkFactory.normalizeWorkerBaseUrl("  nemotrade-ai-worker.demo.workers.dev/api/binance/diagnostics  ")
    )
    assertEquals(
      null,
      com.example.data.remote.NetworkFactory.normalizeWorkerBaseUrl("   ")
    )
    assertEquals(
      null,
      com.example.data.remote.NetworkFactory.normalizeWorkerBaseUrl("not a url")
    )

    // Verify X-Worker-Token is transmitted over the wire alongside Authorization
    val capturedHeaders = java.util.Collections.synchronizedList(mutableListOf<String>())
    val server = java.net.ServerSocket(0)
    val port = server.localPort
    val thread = Thread {
      server.accept().use { sock ->
        val reader = sock.getInputStream().bufferedReader()
        var line = reader.readLine()
        while (!line.isNullOrEmpty()) {
          capturedHeaders.add(line)
          line = reader.readLine()
        }
        val body = """{"environment":"MAINNET","market":"FUTURES","cloudflareColo":"LHR","cloudflareCountry":"GB","tradingReachable":true,"geoRestrictedDetected":false,"overallReady":true,"summary":"10/10","checks":[],"hosts":[]}"""
        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
        sock.getOutputStream().write(resp.toByteArray())
        sock.getOutputStream().flush()
      }
      server.close()
    }
    thread.start()

    try {
      com.example.data.remote.NetworkFactory.setWorkerAccessToken("my-secret-worker-token")
      val api = com.example.data.remote.NetworkFactory.createBackendApi("http://127.0.0.1:$port")
      assertNotNull(api)
      val res = kotlinx.coroutines.runBlocking {
        api!!.runBinanceDiagnostics("Bearer firebase-jwt-placeholder", null, "MAINNET")
      }
      thread.join(2_000)
      assertEquals("LHR", res.cloudflareColo)
      assertTrue(capturedHeaders.any { it.equals("X-Worker-Token: my-secret-worker-token", ignoreCase = true) })
      assertTrue(capturedHeaders.any { it.equals("Authorization: Bearer firebase-jwt-placeholder", ignoreCase = true) })
    } finally {
      com.example.data.remote.NetworkFactory.setWorkerAccessToken("")
      runCatching { server.close() }
    }
  }

  @Test
  fun `filterAndMergePerpetualMarkets dynamically includes all TRADING PERPETUAL USDT contracts including TRXUSDT and HOMEUSDT beyond 60`() {
    val exchangeSymbols = (1..65).map { idx ->
      com.example.data.remote.BinanceExchangeSymbolDto(
        symbol = "PAIR${idx}USDT",
        contractType = "PERPETUAL",
        status = "TRADING",
        quoteAsset = "USDT"
      )
    } + listOf(
      com.example.data.remote.BinanceExchangeSymbolDto(
        symbol = "TRXUSDT",
        contractType = "PERPETUAL",
        status = "TRADING",
        quoteAsset = "USDT"
      ),
      com.example.data.remote.BinanceExchangeSymbolDto(
        symbol = "HOMEUSDT",
        contractType = "PERPETUAL",
        status = "TRADING",
        quoteAsset = "USDT"
      ),
      com.example.data.remote.BinanceExchangeSymbolDto(
        symbol = "BTCUSDT_260626",
        contractType = "CURRENT_QUARTER",
        status = "TRADING",
        quoteAsset = "USDT"
      ),
      com.example.data.remote.BinanceExchangeSymbolDto(
        symbol = "OLDUSDT",
        contractType = "PERPETUAL",
        status = "SETTLING",
        quoteAsset = "USDT"
      ),
      com.example.data.remote.BinanceExchangeSymbolDto(
        symbol = "ETHBUSD",
        contractType = "PERPETUAL",
        status = "TRADING",
        quoteAsset = "BUSD"
      )
    )

    val tickers = (1..65).map { idx ->
      com.example.data.remote.BinanceTicker24hDto(
        symbol = "PAIR${idx}USDT",
        lastPrice = (10.0 + idx).toString(),
        priceChangePercent = "1.25",
        quoteVolume = (5_000_000.0 + idx * 10_000.0).toString(),
        highPrice = (11.0 + idx).toString(),
        lowPrice = (9.0 + idx).toString()
      )
    } + listOf(
      com.example.data.remote.BinanceTicker24hDto(
        symbol = "TRXUSDT",
        lastPrice = "0.245",
        priceChangePercent = "2.10",
        quoteVolume = "450000.0", // Below old $2M cutoff — must NOT be filtered out!
        highPrice = "0.25",
        lowPrice = "0.24"
      ),
      com.example.data.remote.BinanceTicker24hDto(
        symbol = "HOMEUSDT",
        lastPrice = "0.029",
        priceChangePercent = "4.80",
        quoteVolume = "180000.0", // Newly listed / low volume — must NOT be filtered out!
        highPrice = "0.031",
        lowPrice = "0.027"
      ),
      com.example.data.remote.BinanceTicker24hDto(
        symbol = "BTCUSDT_260626",
        lastPrice = "96000.0",
        priceChangePercent = "1.0",
        quoteVolume = "9000000.0",
        highPrice = "97000.0",
        lowPrice = "95000.0"
      )
    )

    val merged = com.example.data.repository.MarketDataRepository.filterAndMergePerpetualMarkets(
      exchangeSymbols = exchangeSymbols,
      tickers = tickers,
      nowMs = 1700000000000L
    )

    assertEquals(67, merged.size)
    val symbols = merged.map { it.symbol }.toSet()
    assertTrue(symbols.contains("TRXUSDT"))
    assertTrue(symbols.contains("HOMEUSDT"))
    assertFalse(symbols.contains("BTCUSDT_260626"))
    assertFalse(symbols.contains("OLDUSDT"))
    assertFalse(symbols.contains("ETHBUSD"))
  }

  @Test
  fun `risk validator resolves conservative positionFraction up to effectiveMinNotional and enforces strict 1x in No Leverage Mode`() {
    // 1. Small positionFraction (0.15) on $4.55 @ 5x: requested=$3.41 < $5, yet maxSafeNotional >= $5.00 -> must approve!
    val smallFractionInput = com.example.domain.RiskEvaluationInput(
      action = "LONG",
      symbol = "TRXUSDT",
      confidence = 0.78,
      entryPrice = 0.25,
      stopLoss = 0.245,
      takeProfit = 0.262,
      positionFraction = 0.15,
      allocatedCapitalUsdt = 4.55,
      usedCapitalUsdt = 0.0,
      dailyPnlUsdt = 0.0,
      openPositionsCount = 0,
      openSymbols = emptyList(),
      maxRiskPerTradePct = 3.0,
      maxDailyLossPct = 5.0,
      maxOpenPositions = 3,
      maxExposurePct = 80.0,
      minRiskRewardRatio = 1.5,
      engineStatus = "RUNNING",
      tradingMode = "LIVE",
      liveModeUnlocked = true,
      minConfidence = 0.65,
      futuresLeverage = 5,
      noLeverageMode = false,
      minNotionalUsdt = 5.0,
      minQty = 1.0,
      stepSize = 1.0
    )
    val approvedSmallFrac = DeterministicRiskValidator.evaluate(smallFractionInput)
    assertTrue("Expected approval when maxSafeNotional >= minNotional: ${approvedSmallFrac.reason}", approvedSmallFrac.approved)
    assertTrue(approvedSmallFrac.notionalUsdt >= 5.0)
    assertTrue(approvedSmallFrac.quantity >= 20.0)

    // 2. Strict No Leverage Mode (1x): overrides futuresLeverage=10 down to 1x and skips $4.55 < $5.00 without auto-escalating leverage
    val noLevTooSmall = DeterministicRiskValidator.evaluate(
      smallFractionInput.copy(
        futuresLeverage = 10,
        noLeverageMode = true,
        maxRiskPerTradePct = 10.0,
        maxExposurePct = 100.0
      )
    )
    assertFalse(noLevTooSmall.approved)
    assertTrue(noLevTooSmall.reason.contains("1x (No Leverage Mode)"))

    // 3. Strict No Leverage Mode (1x) approves cleanly when allocated capital >= $6.00
    val noLevApproved = DeterministicRiskValidator.evaluate(
      smallFractionInput.copy(
        allocatedCapitalUsdt = 10.0,
        futuresLeverage = 10,
        noLeverageMode = true,
        maxRiskPerTradePct = 3.0,
        maxExposurePct = 80.0
      )
    )
    assertTrue("Expected 1x No Leverage approval with $10 capital: ${noLevApproved.reason}", noLevApproved.approved)
    assertTrue(noLevApproved.reason.contains("1x (No Leverage Mode)"))
  }

  @Test
  fun `minimum order eligibility checker locks effectiveLeverage to 1x when noLeverageMode is enabled`() {
    val trx = com.example.domain.SymbolEligibilityInput(
      symbol = "TRXUSDT",
      lastPrice = 0.25,
      minNotional = 5.0,
      minQty = 1.0,
      stepSize = 1.0,
      atrPct = 1.0
    )
    val report = com.example.domain.MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = listOf(trx),
      cfg = com.example.domain.EligibilityAccountConfig(
        availableUsdt = 4.55,
        configuredLeverage = 10,
        noLeverageMode = true,
        maxRiskPerTradePct = 5.0,
        maxExposurePct = 80.0
      )
    )
    assertTrue(report.noLeverageMode)
    assertEquals(1, report.configuredLeverage)
    assertEquals(0, report.eligibleCount)
    assertEquals(1, report.results.first().effectiveLeverage)
    assertTrue(report.summaryReason.contains("1x (No Leverage)"))
  }

  @Test
  fun `eligibility and risk validator reconcile $6_26 exposure vs $5_02 margin and report affordableMinLeverage for $4_55`() {
    val trx = com.example.domain.SymbolEligibilityInput(
      symbol = "TRXUSDT",
      lastPrice = 0.25,
      minNotional = 5.0,
      minQty = 1.0,
      stepSize = 1.0,
      atrPct = 1.0
    )
    // With $4.55 at 1x (No Leverage), 80% max exposure, 5% max risk:
    // Margin+Fee = ~$5.01, Exposure req = ceil2(5.0 / (1 * 0.80)) = $6.26
    // affordableMinLeverage = 2x (since at 2x margin+fee=$2.51, exp=$3.13 <= $4.55)
    val report1x = com.example.domain.MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = listOf(trx),
      cfg = com.example.domain.EligibilityAccountConfig(
        availableUsdt = 4.55,
        configuredLeverage = 1,
        noLeverageMode = true,
        maxRiskPerTradePct = 5.0,
        maxExposurePct = 80.0
      )
    )
    val r1 = report1x.results.first()
    assertFalse(r1.eligible)
    assertEquals(1, r1.effectiveLeverage)
    assertTrue("Expected margin+fee ~$5.01, got ${r1.minMarginPlusFeesUsdt}", r1.minMarginPlusFeesUsdt in 5.00..5.05)
    assertTrue("Expected exposure req >= $6.25, got ${r1.minCapitalForExposureUsdt}", r1.minCapitalForExposureUsdt >= 6.25)
    assertTrue(r1.rejectionReason.contains("Margin+Fee"))
    assertTrue(r1.rejectionReason.contains("Exp(80%)"))
    assertEquals(2, r1.affordableMinLeverage)

    // With $4.55 at 2x leverage and 5% max risk, TRXUSDT becomes eligible and risk-approved!
    val report2x = com.example.domain.MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = listOf(trx),
      cfg = com.example.domain.EligibilityAccountConfig(
        availableUsdt = 4.55,
        configuredLeverage = 2,
        noLeverageMode = false,
        maxRiskPerTradePct = 5.0,
        maxExposurePct = 80.0
      )
    )
    assertEquals(1, report2x.eligibleCount)
    assertTrue(report2x.results.first().eligible)

    val risk2x = DeterministicRiskValidator.evaluate(
      RiskEvaluationInput(
        action = "LONG",
        symbol = "TRXUSDT",
        confidence = 0.80,
        entryPrice = 0.25,
        stopLoss = 0.242, // ~3.2% stop
        takeProfit = 0.268,
        positionFraction = 0.80,
        allocatedCapitalUsdt = 4.55,
        usedCapitalUsdt = 0.0,
        dailyPnlUsdt = 0.0,
        openPositionsCount = 0,
        openSymbols = emptyList(),
        maxRiskPerTradePct = 5.0,
        maxDailyLossPct = 5.0,
        maxOpenPositions = 3,
        maxExposurePct = 80.0,
        minRiskRewardRatio = 1.5,
        engineStatus = "RUNNING",
        tradingMode = "LIVE",
        liveModeUnlocked = true,
        minConfidence = 0.65,
        futuresLeverage = 2,
        noLeverageMode = false,
        minNotionalUsdt = 5.0,
        minQty = 1.0,
        stepSize = 1.0
      )
    )
    assertTrue("Expected 2x $4.55 risk approval: ${risk2x.reason}", risk2x.approved)
    assertTrue(risk2x.notionalUsdt >= 5.0)
  }

  @Test
  fun `strategy gate evaluator allows neutral 4h and BB mean reversion while preserving safety guards`() {
    val bars = (0 until 60).map { i ->
      val base = 10.0 + i * 0.05
      CandleBar(1700000000000L + i * 3600_000L, base, base + 0.08, base - 0.04, base + 0.03, 5000.0)
    }
    val snapNeutralHtf = TechnicalIndicators.analyze("AVAXUSDT", bars).copy(
      adx14 = 16.5,
      rsi14 = 57.0,
      macdLine = 0.08,
      macdSignal = 0.03,
      vwap = 12.6,
      lastPrice = 12.95,
      atrPct = 1.2,
      volumeRatio = 1.25,
      quantScore = 44.0
    )
    val gateNeutral = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
      action = "LONG",
      symbol = "AVAXUSDT",
      confidence = 0.72,
      entryPrice = 12.95,
      stopLoss = 12.70,
      takeProfit = 13.45,
      snap = snapNeutralHtf,
      higherTimeframeBias = "NEUTRAL",
      fundingRatePct = 0.01,
      activeStrategies = emptyList(),
      candles = bars,
      minConfidence = 0.65,
      minRiskRewardRatio = 1.6
    )
    assertTrue("Neutral 4h + strong quantScore should pass: ${gateNeutral.summaryReason}", gateNeutral.passed)

    // Oversold BB mean-reversion bounce against BEARISH 4h must pass when bbPercentB <= 0.16 and RSI <= 36
    val snapReversal = snapNeutralHtf.copy(
      adx14 = 17.0,
      rsi14 = 31.0,
      bbPercentB = 0.11,
      macdLine = 0.02,
      macdSignal = -0.01,
      quantScore = 36.0
    )
    val gateReversal = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
      action = "LONG",
      symbol = "AVAXUSDT",
      confidence = 0.72,
      entryPrice = 12.95,
      stopLoss = 12.70,
      takeProfit = 13.45,
      snap = snapReversal,
      higherTimeframeBias = "BEARISH",
      fundingRatePct = 0.01,
      activeStrategies = emptyList(),
      candles = bars,
      minConfidence = 0.65,
      minRiskRewardRatio = 1.6
    )
    assertTrue("Oversold BB reversal should pass: ${gateReversal.summaryReason}", gateReversal.passed)

    // Essential safety guard: crowded funding still blocked
    val crowded = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
      action = "LONG",
      symbol = "AVAXUSDT",
      confidence = 0.80,
      entryPrice = 12.95,
      stopLoss = 12.70,
      takeProfit = 13.45,
      snap = snapNeutralHtf,
      higherTimeframeBias = "BULLISH",
      fundingRatePct = 0.15,
      activeStrategies = emptyList(),
      candles = bars,
      minConfidence = 0.65,
      minRiskRewardRatio = 1.6
    )
    assertFalse(crowded.passed)
  }

  @Test
  fun `moshi decodes worker stageLogs, affordableMinLeverage, and diagnostics telemetry`() {
    val json = """
      {
        "decision": {"action":"LONG","symbol":"DOGEUSDT","confidence":0.82,"entryPrice":0.25,"stopLoss":0.24,"takeProfit":0.275},
        "approved": true,
        "reason": "OK",
        "eligibilityReport": {
          "availableUsdt": 4.55,
          "configuredLeverage": 1,
          "noLeverageMode": true,
          "totalChecked": 1,
          "eligibleCount": 0,
          "rejectedCount": 1,
          "results": [
            {
              "symbol": "TRXUSDT",
              "eligible": false,
              "affordableMinLeverage": 2,
              "rejectionCode": "EXPOSURE_LIMIT",
              "rejectionReason": "Needs $6.26"
            }
          ]
        },
        "stageLogs": [
          {"stage": "1_AUTH_AND_BALANCE", "status": "PASS", "summary": "Avail $4.55 USDT", "durationMs": 12},
          {"stage": "2_MARKET_DISCOVERY", "status": "PASS", "summary": "Scanned 84 USD-M markets", "durationMs": 95}
        ]
      }
    """.trimIndent()
    val moshi = com.squareup.moshi.Moshi.Builder().build()
    val res = moshi.adapter(com.example.data.remote.AnalyzeMarketsResponse::class.java).fromJson(json)
    assertNotNull(res)
    assertEquals(2, res!!.stageLogs.size)
    assertEquals("1_AUTH_AND_BALANCE", res.stageLogs[0].stage)
    assertEquals("Avail $4.55 USDT", res.stageLogs[0].summary)
    assertEquals(2, res.eligibilityReport!!.results.first().affordableMinLeverage)

    val diagJson = """
      {
        "environment": "TESTNET",
        "overallReady": true,
        "summary": "10/10 PASS",
        "geminiLatencyMs": 340,
        "geminiModel": "gemini-4-hydrogen",
        "lastCycleSummary": "DOGEUSDT LONG"
      }
    """.trimIndent()
    val diag = moshi.adapter(com.example.data.remote.BinanceDiagnosticsResponse::class.java).fromJson(diagJson)
    assertNotNull(diag)
    assertEquals(340L, diag!!.geminiLatencyMs)
    assertEquals("gemini-4-hydrogen", diag.geminiModel)
    assertEquals("DOGEUSDT LONG", diag.lastCycleSummary)
  }

  @Test
  fun `watchlist single source of truth has no BTCUSDT default and capital math validates TRXUSDT at 1x`() {
    val defaultCfg = TradingConfig()
    assertTrue(defaultCfg.watchlistPairs.isEmpty())
    val defaultMap = defaultCfg.toCreateMap()
    @Suppress("UNCHECKED_CAST")
    val defaultList = defaultMap["watchlistPairs"] as List<String>
    assertTrue(defaultList.isEmpty())
    assertFalse(defaultList.contains("BTCUSDT"))

    LocalPinTradingStore.updateTradingConfig(TradingConfig(watchlistPairs = listOf("TRXUSDT"), noLeverageMode = true, futuresLeverage = 1L))
    assertEquals(listOf("TRXUSDT"), LocalPinTradingStore.tradingConfig.value.watchlistPairs)
    LocalPinTradingStore.updateTradingConfig(TradingConfig(watchlistPairs = emptyList()))
    assertTrue(LocalPinTradingStore.tradingConfig.value.watchlistPairs.isEmpty())

    val streamUrl = BinanceStreamParser.buildCombinedStreamUrl(
      symbols = listOf("TRXUSDT"),
      activeSymbol = "TRXUSDT",
      interval = "1h",
      testnet = true
    )
    assertTrue(streamUrl.contains("trxusdt@ticker"))
    assertFalse(streamUrl.contains("btcusdt"))
    assertEquals("", BinanceStreamParser.buildCombinedStreamUrl(emptyList(), "", "1h", false))

    val trx455 = com.example.domain.MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = listOf(
        com.example.domain.SymbolEligibilityInput("TRXUSDT", lastPrice = 0.25, minNotional = 5.0, minQty = 1.0, stepSize = 1.0)
      ),
      cfg = com.example.domain.EligibilityAccountConfig(
        availableUsdt = 4.55,
        usedMarginUsdt = 0.0,
        configuredLeverage = 1,
        noLeverageMode = true,
        maxRiskPerTradePct = 5.0,
        maxExposurePct = 90.0
      )
    )
    assertEquals(0, trx455.eligibleCount)
    assertTrue(trx455.results.first().rejectionReason.contains("TRXUSDT"))

    val trx650 = DeterministicRiskValidator.evaluate(
      RiskEvaluationInput(
        action = "LONG",
        symbol = "TRXUSDT",
        confidence = 0.88,
        entryPrice = 0.25,
        stopLoss = 0.245,
        takeProfit = 0.265,
        positionFraction = 0.8,
        allocatedCapitalUsdt = 6.50,
        usedCapitalUsdt = 0.0,
        dailyPnlUsdt = 0.0,
        openPositionsCount = 0,
        openSymbols = emptyList(),
        maxRiskPerTradePct = 5.0,
        maxDailyLossPct = 10.0,
        maxOpenPositions = 4,
        maxExposurePct = 90.0,
        minRiskRewardRatio = 1.5,
        engineStatus = "RUNNING",
        tradingMode = "TESTNET",
        liveModeUnlocked = false,
        minConfidence = 0.7,
        marketCategory = "FUTURES",
        futuresLeverage = 1,
        noLeverageMode = true,
        minNotionalUsdt = 5.0,
        minQty = 1.0,
        stepSize = 1.0
      )
    )
    assertTrue("Expected $6.50 @ 1x TRXUSDT to approve: ${trx650.reason}", trx650.approved)
    assertTrue("Expected 1x leverage in reason: ${trx650.reason}", trx650.reason.contains("1x"))
    assertTrue(trx650.notionalUsdt >= 5.0 && trx650.notionalUsdt <= 6.50)
  }

  @Test
  fun `performance analytics calculator handles empty state, real metrics, and deduplication`() {
    val empty = PerformanceAnalyticsCalculator.compute(
      trades = listOf(
        TradeRecord(
          id = "entry_only",
          symbol = "TRXUSDT",
          side = "BUY",
          mode = "TESTNET",
          price = 0.25,
          quantity = 20.0,
          notionalUsdt = 5.0,
          realizedPnlUsdt = 0.0,
          decisionId = "ai_entry"
        )
      )
    )
    assertTrue(empty.isEmpty)
    assertEquals(0, empty.totalTrades)

    val t1Ms = 1_700_000_000_000L
    val t2Ms = t1Ms + 300_000L
    val t3Ms = t2Ms + 600_000L

    val workerTrades = listOf(
      WorkerPerformanceTradeDto(
        id = "wt_1",
        symbol = "TRXUSDT",
        mode = "TESTNET",
        positionSide = "LONG",
        leverage = 1,
        entryPrice = 0.25,
        exitPrice = 0.26,
        quantity = 20.0,
        netPnlUsdt = 0.20,
        totalFeesUsdt = 0.004,
        roePct = 4.0,
        durationMs = 120_000L,
        closedAtMs = t1Ms,
        closingReason = "Take Profit Hit"
      )
    )
    val ledgerTrades = listOf(
      // Overlaps with wt_1 within 10s bucket and should be deduplicated
      TradeRecord(
        id = "dup_1",
        symbol = "TRXUSDT",
        side = "SELL",
        mode = "TESTNET",
        price = 0.26,
        quantity = 20.0,
        notionalUsdt = 5.20,
        feeUsdt = 0.004,
        realizedPnlUsdt = 0.20,
        binanceOrderId = "CLOSE-1001",
        decisionId = "risk_exit",
        createdAt = Timestamp(java.util.Date(t1Ms + 2_000L))
      ),
      TradeRecord(
        id = "loss_2",
        symbol = "DOGEUSDT",
        side = "SELL",
        mode = "PAPER",
        price = 0.14,
        quantity = 50.0,
        notionalUsdt = 7.0,
        feeUsdt = 0.006,
        realizedPnlUsdt = -0.10,
        binanceOrderId = "PAPER-EXIT-2",
        decisionId = "risk_exit",
        createdAt = Timestamp(java.util.Date(t2Ms))
      ),
      TradeRecord(
        id = "win_3",
        symbol = "XRPUSDT",
        side = "BUY",
        mode = "PAPER",
        price = 0.50,
        quantity = 10.0,
        notionalUsdt = 5.0,
        feeUsdt = 0.004,
        realizedPnlUsdt = 0.30,
        binanceOrderId = "PAPER-EXIT-3",
        decisionId = "risk_exit",
        createdAt = Timestamp(java.util.Date(t3Ms))
      )
    )

    val summary = PerformanceAnalyticsCalculator.compute(
      trades = ledgerTrades,
      workerTrades = workerTrades,
      startingCapitalUsdt = 10.0
    )
    assertFalse(summary.isEmpty)
    assertEquals(3, summary.totalTrades)
    assertEquals(2, summary.wins)
    assertEquals(1, summary.losses)
    assertEquals(66.666, summary.winRatePct, 0.2)
    assertEquals(0.40, summary.netPnlUsdt, 1e-6)
    assertEquals(0.014, summary.totalFeesUsdt, 1e-6)
    assertEquals(5.0, summary.profitFactor, 1e-3) // 0.50 / 0.10
    assertEquals(0.10, summary.maxDrawdownUsdt, 1e-6)
    assertTrue(summary.maxDrawdownPct > 0.0)
    assertEquals(120_000L, summary.avgDurationMs)
    assertEquals(3, summary.equityCurve.size)
  }

  @Test
  fun `technical indicators compute non-lookahead support resistance, breakout, and 4-layer qualityScore`() {
    val bars = (0 until 60).map { i ->
      val base = 100.0 + i * 0.2
      CandleBar(
        openTime = i * 60_000L,
        open = base - 0.1,
        high = base + 0.5,
        low = base - 0.4,
        close = base,
        volume = 1000.0
      )
    } + CandleBar(
      openTime = 60 * 60_000L,
      open = 112.0,
      high = 116.0,
      low = 111.8,
      close = 115.5,
      volume = 2800.0
    )

    val snap = TechnicalIndicators.analyze("SOLUSDT", bars)
    assertEquals("BULL_BREAKOUT", snap.breakoutSignal)
    assertTrue(snap.breakoutStrength > 40.0)
    assertTrue(snap.priorResistance < snap.lastPrice)
    assertTrue(snap.priorSupport < snap.priorResistance)
    assertTrue(snap.qualityScore in 50.0..100.0)
  }

  @Test
  fun `scanner category filters enforce FAV without BTC fallback and rank gainers losers hot`() {
    val tickers = listOf(
      CachedTickerEntity("BTCUSDT", 90000.0, 1.2, 500_000_000.0, 91000.0, 88000.0, 0L),
      CachedTickerEntity("TRXUSDT", 0.25, 6.5, 45_000_000.0, 0.26, 0.23, 0L),
      CachedTickerEntity("DOGEUSDT", 0.15, -4.8, 120_000_000.0, 0.16, 0.14, 0L),
      CachedTickerEntity("ILLIQUIDUSDT", 0.10, 25.0, 10_000.0, 0.12, 0.09, 0L)
    )

    val emptyFav = ScannerCategory.filterAndRankTickers(ScannerCategory.FAV, tickers, emptyList())
    assertTrue("Empty FAV watchlist must return empty without BTCUSDT fallback", emptyFav.isEmpty())

    val trxFav = ScannerCategory.filterAndRankTickers(ScannerCategory.FAV, tickers, listOf("trxusdt"))
    assertEquals(listOf("TRXUSDT"), trxFav.map { it.symbol })

    val gainers = ScannerCategory.filterAndRankTickers(ScannerCategory.GAINERS, tickers, emptyList())
    assertEquals("TRXUSDT", gainers.first().symbol)
    assertFalse(gainers.any { it.symbol == "DOGEUSDT" || it.symbol == "ILLIQUIDUSDT" })

    val losers = ScannerCategory.filterAndRankTickers(ScannerCategory.LOSERS, tickers, emptyList())
    assertEquals(listOf("DOGEUSDT"), losers.map { it.symbol })

    val hot = ScannerCategory.filterAndRankTickers(ScannerCategory.HOT, tickers, emptyList())
    assertEquals("TRXUSDT", hot.first().symbol)
  }

  @Test
  fun `self diagnosis builder maps ready, eligibility, strategy, and throwable causes accurately`() {
    val readyReport = RankedSelectionReportDto(
      executionStatus = "READY_AWAITING_START",
      selectedSymbol = "TRXUSDT",
      selectedDirection = "LONG",
      selectedReason = "Valid setup ready"
    )
    val readyDiag = SelfDiagnosisBuilder.fromPipelineState(readyReport, null, null)
    assertNotNull(readyDiag)
    assertEquals("READY_AWAITING_START", readyDiag!!.errorCode)
    assertTrue(readyDiag.isReady)

    val rejectedReport = RankedSelectionReportDto(
      executionStatus = "NO_VALID_CANDIDATE",
      selectedReason = "TRXUSDT needs $5.04 margin at 1x",
      candidates = listOf(
        RankedCandidateDto(
          rank = 1,
          symbol = "TRXUSDT",
          direction = "LONG",
          status = "REJECTED_ELIGIBILITY",
          rejectionReason = "Available $4.55 < min required $5.04"
        )
      )
    )
    val eligReport = EligibilityReportDto(
      availableUsdt = 4.55,
      totalChecked = 1,
      eligibleCount = 0,
      rejectedCount = 1,
      cheapestOverallSymbol = "TRXUSDT",
      lowestMinRequiredCapitalUsdt = 5.04
    )
    val eligDiag = SelfDiagnosisBuilder.fromPipelineState(rejectedReport, eligReport, null)
    assertNotNull(eligDiag)
    assertEquals("MIN_NOTIONAL_AND_BALANCE", eligDiag!!.errorCode)
    assertEquals("RISK_CAPITAL", eligDiag.source)
    assertTrue(eligDiag.isBlocking)

    val wlDiag = SelfDiagnosisBuilder.fromThrowable(
      IllegalStateException("empty watchlist"),
      "Watchlist is empty. Star at least one pair."
    )
    assertEquals("WATCHLIST_EMPTY", wlDiag.errorCode)
    assertEquals("SCANNER", wlDiag.source)
  }

  @Test
  fun `ai provider catalog normalizes providers, defaults, vision capabilities, and exposes no secrets`() {
    assertEquals(AiProviderCatalog.MODE_AUTO, AiProviderCatalog.normalizeMode(null))
    assertEquals(AiProviderCatalog.MODE_AUTO, AiProviderCatalog.normalizeMode("auto"))
    assertEquals(AiProviderCatalog.PROVIDER_GROQ, AiProviderCatalog.normalizeMode("groq"))
    assertEquals(AiProviderCatalog.PROVIDER_OPENROUTER, AiProviderCatalog.normalizeMode("openrouter"))
    assertEquals(AiProviderCatalog.PROVIDER_SAMBANOVA, AiProviderCatalog.normalizeMode("samba-nova"))
    assertEquals(AiProviderCatalog.PROVIDER_GEMINI, AiProviderCatalog.normalizeMode("google"))

    assertEquals("openai/gpt-oss-120b", AiProviderCatalog.defaultModelFor("GROQ"))
    assertEquals("openrouter/free", AiProviderCatalog.defaultModelFor("OPENROUTER"))
    assertEquals("gpt-oss-120b", AiProviderCatalog.defaultModelFor("SAMBANOVA"))
    assertEquals("gemini-4-hydrogen", AiProviderCatalog.defaultModelFor("GEMINI"))

    assertFalse(AiProviderCatalog.findOption("GROQ").supportsVision)
    assertFalse(AiProviderCatalog.findOption("OPENROUTER").supportsVision)
    assertFalse(AiProviderCatalog.findOption("SAMBANOVA").supportsVision)
    assertTrue(AiProviderCatalog.findOption("GEMINI").supportsVision)

    // Ensure no API keys are embedded anywhere in provider catalog metadata
    AiProviderCatalog.OPTIONS.forEach { opt ->
      assertFalse(opt.subtitle.contains("gsk_"))
      assertFalse(opt.subtitle.contains("sk-or-"))
      assertFalse(opt.subtitle.contains("AIza"))
    }
  }

  @Test
  fun `moshi deserializes multi-provider test matrix, telemetry, chat, and analyze-now gateway metadata`() {
    val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()

    val testMatrixJson = """
      {
        "results": [
          {
            "provider": "GROQ",
            "displayName": "Groq — GPT-OSS-120B",
            "configured": true,
            "ok": true,
            "status": "PASS",
            "modelRequested": "openai/gpt-oss-120b",
            "resolvedModel": "openai/gpt-oss-120b",
            "httpStatus": 200,
            "latencyMs": 312,
            "tokenUsage": { "promptTokens": 24, "completionTokens": 12, "totalTokens": 36 },
            "remainingRequests": 28,
            "remainingTokens": 5900,
            "cooldownUntilMs": 0,
            "message": "PASS (READY)",
            "error": ""
          },
          {
            "provider": "OPENROUTER",
            "displayName": "OpenRouter — Free Models Router",
            "configured": false,
            "ok": false,
            "status": "UNCONFIGURED",
            "modelRequested": "openrouter/free",
            "resolvedModel": "openrouter/free",
            "httpStatus": 0,
            "latencyMs": 0,
            "tokenUsage": { "promptTokens": 0, "completionTokens": 0, "totalTokens": 0 },
            "message": "Configure OPENROUTER_API_KEY",
            "error": "Missing secret"
          }
        ],
        "anyOk": true,
        "passedCount": 1,
        "configuredCount": 1,
        "testedAtMs": 1700000005000
      }
    """.trimIndent()

    val matrix = moshi.adapter(AiProvidersTestResponse::class.java).fromJson(testMatrixJson)
    assertNotNull(matrix)
    assertEquals(1, matrix!!.passedCount)
    assertEquals(2, matrix.results.size)
    assertEquals("GROQ", matrix.results[0].provider)
    assertEquals(36, matrix.results[0].tokenUsage.totalTokens)
    assertEquals(28, matrix.results[0].remainingRequests)
    assertEquals("UNCONFIGURED", matrix.results[1].status)

    val telemetryJson = """
      {
        "userId": "worker_owner",
        "providers": {
          "SAMBANOVA": {
            "provider": "SAMBANOVA",
            "displayName": "SambaNova — GPT-OSS-120B",
            "defaultModel": "gpt-oss-120b",
            "configured": true,
            "requestsTotal": 4,
            "successTotal": 4,
            "failureTotal": 0,
            "promptTokens": 200,
            "completionTokens": 80,
            "totalTokens": 280,
            "lastLatencyMs": 420,
            "lastHttpStatus": 200,
            "lastResolvedModel": "gpt-oss-120b",
            "cooldownUntilMs": 0,
            "remainingRequests": 50,
            "remainingTokens": 9000,
            "lastError": ""
          }
        },
        "recentAttempts": [
          {
            "provider": "SAMBANOVA",
            "model": "gpt-oss-120b",
            "resolvedModel": "gpt-oss-120b",
            "ok": true,
            "httpStatus": 200,
            "latencyMs": 420,
            "promptTokens": 50,
            "completionTokens": 20,
            "totalTokens": 70,
            "rateLimited": false,
            "cooldownAppliedMs": 0,
            "error": "",
            "timestampMs": 1700000006000
          }
        ],
        "updatedAtMs": 1700000006000
      }
    """.trimIndent()
    val telemetry = moshi.adapter(AiTelemetryResponse::class.java).fromJson(telemetryJson)
    assertNotNull(telemetry)
    assertEquals(280, telemetry!!.providers["SAMBANOVA"]!!.totalTokens)
    assertEquals(1, telemetry.recentAttempts.size)

    val chatJson = """
      {
        "text": "TRXUSDT 1x LONG above VWAP",
        "modelUsed": "openrouter/free",
        "resolvedModel": "qwen/qwen3-coder:free",
        "providerUsed": "OPENROUTER",
        "requestedProvider": "AUTO",
        "failoverOccurred": true,
        "latencyMs": 610,
        "tokenUsage": { "promptTokens": 80, "completionTokens": 40, "totalTokens": 120 },
        "attempts": []
      }
    """.trimIndent()
    val chat = moshi.adapter(AiChatResponse::class.java).fromJson(chatJson)
    assertNotNull(chat)
    assertEquals("OPENROUTER", chat!!.providerUsed)
    assertEquals("qwen/qwen3-coder:free", chat.resolvedModel)
    assertTrue(chat.failoverOccurred)
    assertEquals(120, chat.tokenUsage?.totalTokens)

    val analyzeJson = """
      {
        "approved": false,
        "reason": "Balance below minimum",
        "modelUsed": "GROQ:openai/gpt-oss-120b",
        "providerUsed": "GROQ",
        "requestedProvider": "GROQ",
        "requestedModel": "openai/gpt-oss-120b",
        "resolvedModel": "openai/gpt-oss-120b",
        "failoverOccurred": false,
        "tokenUsage": { "promptTokens": 300, "completionTokens": 90, "totalTokens": 390 },
        "aiAttempts": []
      }
    """.trimIndent()
    val analyze = moshi.adapter(AnalyzeMarketsResponse::class.java).fromJson(analyzeJson)
    assertNotNull(analyze)
    assertEquals("GROQ", analyze!!.providerUsed)
    assertEquals("openai/gpt-oss-120b", analyze.resolvedModel)
    assertFalse(analyze.failoverOccurred)
    assertEquals(390, analyze.tokenUsage?.totalTokens)
  }

  @Test
  fun `moshi parses decimal qualityScore 21_6 23_4 65_75 99_99 across 1 10 50 and 100 candidates`() {
    val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    val adapter = moshi.adapter(AnalyzeMarketsResponse::class.java)
    val scoresSample = listOf(21.6, 48.25, 55.5, 65.75, 72.1, 80.4, 88.8, 91.2, 99.99, 23.4)

    for (count in listOf(1, 10, 50, 100)) {
      val candidatesJson = (0 until count).joinToString(",") { idx ->
        val qScore = when (idx) {
          0 -> 21.6
          9 -> 23.4
          2 -> 65.75
          3 -> 99.99
          else -> scoresSample[idx % scoresSample.size]
        }
        """
          {
            "rank": ${idx + 1},
            "symbol": "PAIR${idx}USDT",
            "direction": "LONG",
            "confidence": 0.78,
            "signalScore": $qScore,
            "qualityScore": $qScore,
            "trendScore": 16.5,
            "technicalScore": 18.25,
            "breakoutSrScore": 14.75,
            "riskScore": 16.25,
            "breakoutStrength": 71.5,
            "status": "STANDBY_VALID"
          }
        """.trimIndent()
      }
      val raw = """
        {
          "approved": false,
          "reason": "Scan $count",
          "providerUsed": "GROQ",
          "resolvedModel": "openai/gpt-oss-120b",
          "aiGatewayOk": true,
          "aiGatewayStatus": "HEALTHY",
          "aiActiveProvider": "GROQ",
          "aiActiveModel": "openai/gpt-oss-120b",
          "rankedSelection": {
            "totalMarketsAnalyzed": $count,
            "deepAnalyzedCount": $count,
            "candidates": [$candidatesJson]
          }
        }
      """.trimIndent()

      val parsed = adapter.fromJson(raw)
      assertNotNull(parsed)
      val list = parsed!!.rankedSelection!!.candidates
      assertEquals(count, list.size)
      assertEquals(21.6, list[0].qualityScore, 0.001)
      if (count >= 10) {
        assertEquals(23.4, list[9].qualityScore, 0.001)
        assertEquals(65.75, list[2].qualityScore, 0.001)
        assertEquals(99.99, list[3].qualityScore, 0.001)
      }
      assertEquals(16.5, list[0].trendScore, 0.001)
      assertEquals(18.25, list[0].technicalScore, 0.001)
      assertEquals(71.5, list[0].breakoutStrength, 0.001)
    }
  }

  @Test
  fun `ai gateway resolver separates configured reachable healthy selected and recovers from gemini 504 to groq 200`() {
    val telemetry = AiTelemetryResponse(
      userId = "u1",
      providers = mapOf(
        "GROQ" to AiProviderStatsDto(
          provider = "GROQ",
          configured = true,
          requestsTotal = 3,
          successTotal = 3,
          failureTotal = 0,
          totalTokens = 450,
          lastLatencyMs = 180L,
          lastHttpStatus = 200,
          lastResolvedModel = "openai/gpt-oss-120b",
          lastError = "",
          lastSuccessAtMs = 1_000_000L,
          lastAttemptAtMs = 1_000_000L
        ),
        "OPENROUTER" to AiProviderStatsDto(
          provider = "OPENROUTER",
          configured = true,
          requestsTotal = 2,
          successTotal = 0,
          failureTotal = 2,
          lastHttpStatus = 502,
          lastError = "Bad gateway",
          lastSuccessAtMs = 0L,
          lastAttemptAtMs = 1_000_000L
        ),
        "SAMBANOVA" to AiProviderStatsDto(
          provider = "SAMBANOVA",
          configured = true,
          requestsTotal = 2,
          successTotal = 0,
          failureTotal = 2,
          lastHttpStatus = 504,
          lastError = "Gateway timeout",
          lastSuccessAtMs = 0L,
          lastAttemptAtMs = 1_000_000L
        ),
        "GEMINI" to AiProviderStatsDto(
          provider = "GEMINI",
          configured = true,
          requestsTotal = 5,
          successTotal = 2,
          failureTotal = 3,
          lastHttpStatus = 504,
          lastError = "Gemini timed out (HTTP 504)",
          lastResolvedModel = "gemini-4-hydrogen",
          lastSuccessAtMs = 900_000L,
          lastAttemptAtMs = 1_000_000L
        )
      ),
      updatedAtMs = 1_000_000L
    )

    val autoState = AiGatewayHealthResolver.resolve(
      requestedModeRaw = "AUTO",
      preferredModel = "",
      allowFailover = true,
      telemetry = telemetry,
      providersTest = null,
      lastExecution = null,
      nowMs = 1_001_000L
    )
    assertEquals("GROQ", autoState.activeProvider)
    assertEquals("openai/gpt-oss-120b", autoState.activeModel)
    assertEquals(4, autoState.configuredCount)
    assertEquals(1, autoState.reachableCount)
    assertEquals(1, autoState.healthyCount)
    assertTrue(autoState.gatewayOk)
    assertEquals("HEALTHY", autoState.gatewayStatus)
    val geminiRow = autoState.providers.first { it.provider == "GEMINI" }
    assertFalse("Gemini with historical successTotal>0 followed by 504 must NOT be healthy", geminiRow.healthy)
    assertEquals("FAIL", geminiRow.status)

    val failoverState = AiGatewayHealthResolver.resolve(
      requestedModeRaw = "GEMINI",
      preferredModel = "gemini-4-hydrogen",
      allowFailover = true,
      telemetry = telemetry,
      providersTest = null,
      lastExecution = null,
      nowMs = 1_001_000L
    )
    assertEquals("GROQ", failoverState.activeProvider)
    assertEquals("FAILOVER_ACTIVE", failoverState.gatewayStatus)
    assertTrue(failoverState.gatewayOk)
    assertTrue(failoverState.switchReason.contains("GROQ"))

    val pinnedState = AiGatewayHealthResolver.resolve(
      requestedModeRaw = "GEMINI",
      preferredModel = "gemini-4-hydrogen",
      allowFailover = false,
      telemetry = telemetry,
      providersTest = null,
      lastExecution = null,
      nowMs = 1_001_000L
    )
    assertEquals("GEMINI", pinnedState.activeProvider)
    assertFalse(pinnedState.gatewayOk)
    assertEquals("ERROR", pinnedState.gatewayStatus)
  }

  @Test
  fun `DirectBinanceFuturesClient algo order mapping handles -4120 and openAlgoOrders`() {
    assertTrue(
      com.example.data.remote.DirectBinanceFuturesClient.isAlgoOrderUnsupportedError(
        "Binance Futures API error (400/-4120): Order type not supported for this endpoint. Please use the Algo Order API endpoints instead."
      )
    )
    assertTrue(
      com.example.data.remote.DirectBinanceFuturesClient.isAlgoCancellationFallbackError(
        "Binance Futures API error (400/-2011): Unknown order sent."
      )
    )
    assertFalse(
      com.example.data.remote.DirectBinanceFuturesClient.isAlgoOrderUnsupportedError(
        "Binance Futures API error (400/-2021): Order would immediately trigger."
      )
    )

    val algoBracket = com.example.data.remote.DirectBinanceFuturesClient.buildBracketOrderParams(
      symbol = "TAKEUSDT",
      side = "SELL",
      type = "STOP_MARKET",
      formattedTrigger = "0.0602",
      dualSidePosition = true,
      positionSide = "LONG",
      useAlgoEndpoint = true
    )
    assertEquals("CONDITIONAL", algoBracket["algoType"])
    assertEquals("TAKEUSDT", algoBracket["symbol"])
    assertEquals("0.0602", algoBracket["triggerPrice"])
    assertFalse(algoBracket.containsKey("stopPrice"))
    assertEquals("true", algoBracket["closePosition"])
    assertEquals("MARK_PRICE", algoBracket["workingType"])
    assertEquals("TRUE", algoBracket["priceProtect"])
    assertEquals("LONG", algoBracket["positionSide"])

    val stdBracket = com.example.data.remote.DirectBinanceFuturesClient.buildBracketOrderParams(
      symbol = "TAKEUSDT",
      side = "SELL",
      type = "TAKE_PROFIT_MARKET",
      formattedTrigger = "0.0650",
      dualSidePosition = false,
      positionSide = "LONG",
      useAlgoEndpoint = false
    )
    assertFalse(stdBracket.containsKey("algoType"))
    assertEquals("0.0650", stdBracket["stopPrice"])
    assertFalse(stdBracket.containsKey("positionSide"))

    val parsedAlgo = com.example.data.remote.DirectBinanceFuturesClient.parseOpenOrderFields(
      symbol = "TAKEUSDT",
      orderId = "",
      algoId = "99887766",
      side = "SELL",
      type = "",
      orderType = "STOP_MARKET",
      algoType = "CONDITIONAL",
      status = "",
      algoStatus = "NEW",
      price = "0",
      stopPrice = "0",
      triggerPrice = "0.0602",
      origQty = "0",
      quantity = "1388",
      executedQty = "0",
      time = 0L,
      createTime = 1766050000000L,
      updateTime = 0L,
      isAlgo = true
    )
    assertEquals("99887766", parsedAlgo.orderId)
    assertEquals("TAKEUSDT", parsedAlgo.symbol)
    assertEquals("STOP_MARKET", parsedAlgo.type)
    assertEquals("NEW", parsedAlgo.status)
    assertEquals(0.0602, parsedAlgo.stopPrice, 1e-6)
    assertEquals(1388.0, parsedAlgo.origQty, 1e-6)
    assertEquals(1766050000000L, parsedAlgo.time)

    val condAlgo = com.example.data.remote.DirectBinanceFuturesClient.buildConditionalOrderAlgoParams(
      mapOf(
        "symbol" to "TAKEUSDT",
        "side" to "SELL",
        "type" to "TAKE_PROFIT_MARKET",
        "quantity" to "1388",
        "stopPrice" to "0.0650"
      )
    )
    assertEquals("CONDITIONAL", condAlgo["algoType"])
    assertEquals("0.0650", condAlgo["triggerPrice"])
    assertFalse(condAlgo.containsKey("stopPrice"))
  }

  @Test
  fun tradeOpenSummary_formatsAiAndManualOrderNotifications() {
    val aiSummary = com.example.ui.notifications.TradeOpenSummary(
      symbol = "TAKEUSDT",
      positionSide = "LONG",
      leverage = 20,
      mode = "TESTNET",
      source = "AI",
      entryPrice = 0.0618,
      quantity = 1388.0,
      stopLoss = 0.0602,
      takeProfit = 0.0650,
      orderId = "275576170",
      stopLossVerified = true,
      takeProfitVerified = true
    )
    val aiTitle = com.example.ui.notifications.TradeOpenSummary.buildTitle(aiSummary)
    val aiBody = com.example.ui.notifications.TradeOpenSummary.buildDetailedBody(aiSummary)
    assertEquals("[TESTNET] Trade opened • TAKEUSDT LONG 20x", aiTitle)
    assertTrue(aiBody.contains("Qty 1388"))
    assertTrue(aiBody.contains("✓"))
    assertTrue(aiBody.contains("Order ID: 275576170"))

    val manualSummary = com.example.ui.notifications.TradeOpenSummary(
      symbol = "BTCUSDT",
      positionSide = "SHORT",
      leverage = 10,
      mode = "LIVE",
      source = "MANUAL",
      entryPrice = 95000.0,
      quantity = 0.015,
      stopLoss = 96500.0,
      takeProfit = 92000.0,
      orderId = "987654321",
      stopLossVerified = false,
      takeProfitVerified = false
    )
    val manualTitle = com.example.ui.notifications.TradeOpenSummary.buildTitle(manualSummary)
    val manualBody = com.example.ui.notifications.TradeOpenSummary.buildDetailedBody(manualSummary)
    assertEquals("Trade opened • BTCUSDT SHORT 10x", manualTitle)
    assertFalse(manualBody.contains("✓"))
    assertTrue(manualBody.contains("Order ID: 987654321"))
  }

  @Test
  fun portfolioOrderMatcher_resolvesSourceAndSlTpBrackets() {
    val trades = listOf(
      TradeRecord(
        symbol = "TAKEUSDT",
        positionSide = "LONG",
        binanceOrderId = "275576170",
        decisionId = "ai_cycle_4",
        realizedPnlUsdt = 0.0
      ),
      TradeRecord(
        symbol = "BTCUSDT",
        positionSide = "SHORT",
        binanceOrderId = "999888777",
        decisionId = "manual_terminal",
        realizedPnlUsdt = 0.0
      )
    )
    val takeEntry = com.example.ui.screens.portfolio.PortfolioOrderMatcher.findMatchingEntryTrade("TAKEUSDT", "LONG", trades)
    assertEquals("275576170", takeEntry?.binanceOrderId)
    assertEquals("AI", com.example.ui.screens.portfolio.PortfolioOrderMatcher.resolveSourceLabel(takeEntry))

    val btcEntry = com.example.ui.screens.portfolio.PortfolioOrderMatcher.findMatchingEntryTrade("BTCUSDT", "SHORT", trades)
    assertEquals("MANUAL", com.example.ui.screens.portfolio.PortfolioOrderMatcher.resolveSourceLabel(btcEntry))
    assertEquals("EXCHANGE", com.example.ui.screens.portfolio.PortfolioOrderMatcher.resolveSourceLabel(null))

    val liveOrders = listOf(
      com.example.data.remote.BinanceOpenOrderDto(symbol = "TAKEUSDT", orderId = "SL1", side = "SELL", type = "STOP_MARKET", stopPrice = 0.0602),
      com.example.data.remote.BinanceOpenOrderDto(symbol = "TAKEUSDT", orderId = "TP1", side = "SELL", type = "TAKE_PROFIT_MARKET", stopPrice = 0.0650)
    )
    assertEquals("SL1", com.example.ui.screens.portfolio.PortfolioOrderMatcher.findSlOrder("TAKEUSDT", liveOrders)?.orderId)
    assertEquals("TP1", com.example.ui.screens.portfolio.PortfolioOrderMatcher.findTpOrder("TAKEUSDT", liveOrders)?.orderId)
    assertEquals("-3.22%", com.example.ui.screens.portfolio.PortfolioOrderMatcher.distancePctFromMark(0.0622, 0.0602))
  }
}



