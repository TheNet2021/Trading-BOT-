package com.example

import com.example.data.local.LocalPinSession
import com.example.data.local.LocalPinTradingStore
import com.example.data.model.AiConfig
import com.example.data.model.PriceAlert
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.remote.NetworkFactory
import com.example.data.repository.BinanceStreamParser
import com.example.domain.AutonomousAiAgent
import com.example.domain.CandleBar
import com.example.domain.DeterministicRiskValidator
import com.example.domain.RiskEvaluationInput
import com.example.domain.StrategyRuleConfig
import com.example.domain.TechnicalIndicators
import com.example.domain.TradingCalculators
import com.example.domain.formatCompactChartPrice
import com.example.domain.formatCryptoPrice
import com.example.domain.stringsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
    assertEquals("https://testnet.binancefuture.com/", NetworkFactory.FUTURES_TESTNET_HOSTS.first())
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
    assertTrue(testnetWsUrl.startsWith("wss://stream.binancefuture.com/stream?streams="))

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
        okhttp3.ResponseBody.create(null, errJson)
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
}
