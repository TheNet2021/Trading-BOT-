package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AiConfig
import com.example.data.model.TradingConfig
import com.example.data.remote.NetworkFactory
import com.example.data.repository.BinanceStreamParser
import com.example.domain.AutonomousAiAgent
import com.example.domain.CandleBar
import com.example.domain.DeterministicRiskValidator
import com.example.domain.RiskEvaluationInput
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCompactChartPrice
import com.example.domain.formatCryptoPrice
import com.example.domain.stringsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `app name matches NEMOTRADE AI`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("NEMOTRADE AI", appName)
  }

  @Test
  fun `bilingual strings support English and Arabic`() {
    val en = stringsFor("en")
    val ar = stringsFor("ar")
    assertFalse(en.isArabic)
    assertTrue(ar.isArabic)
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
  fun `technical indicators and walk-forward simulation execute cleanly`() {
    val bars = mutableListOf<CandleBar>()
    var price = 100.0
    for (i in 0 until 120) {
      val next = price + sin(i / 5.0) * 2.0 + 0.15
      bars.add(
        CandleBar(
          openTime = 1700000000000L + i * 3600_000L,
          open = price,
          high = maxOf(price, next) + 1.0,
          low = minOf(price, next) - 1.0,
          close = next,
          volume = 1200.0 + (i % 7) * 100.0
        )
      )
      price = next
    }
    val snap = TechnicalIndicators.analyze("BTCUSDT", bars)
    assertTrue(snap.rsi14 in 0.0..100.0)
    val bt = TechnicalIndicators.runWalkForwardSimulation(bars, "Test", "BTCUSDT", "1h")
    assertEquals("BTCUSDT", bt.symbol)
  }

  @Test
  fun `binance public market endpoints prioritize vision host to prevent HTTP 451`() {
    assertEquals("https://data-api.binance.vision/", NetworkFactory.PUBLIC_MARKET_HOSTS.first())
    assertEquals("https://testnet.binance.vision/", NetworkFactory.TESTNET_MARKET_HOSTS.first())
    assertTrue(NetworkFactory.publicMarketApis(testnet = false).size >= 4)
  }

  @Test
  fun `autonomous ai agent sanitizes legacy nvidia models and defaults to gemini-4-hydrogen`() {
    assertEquals(
      "gemini-4-hydrogen",
      AutonomousAiAgent.sanitizeSupportedModel("nvidia/llama-3.1-nemotron-ultra-253b-v1")
    )
    assertEquals(
      "gemini-3.5-flash-lite",
      AutonomousAiAgent.sanitizeSupportedModel("gemini-3.5-flash-lite")
    )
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
  fun `spot risk engine blocks SHORT execution and low confidence guesses`() {
    val shortAttempt = RiskEvaluationInput(
      action = "SHORT",
      symbol = "HOMEUSDT",
      confidence = 0.92,
      entryPrice = 0.003807,
      stopLoss = 0.003880,
      takeProfit = 0.003650,
      positionFraction = 0.2,
      allocatedCapitalUsdt = 1000.0,
      usedCapitalUsdt = 0.0,
      dailyPnlUsdt = 0.0,
      openPositionsCount = 0,
      openSymbols = emptyList(),
      maxRiskPerTradePct = 1.5,
      maxDailyLossPct = 5.0,
      maxOpenPositions = 3,
      maxExposurePct = 60.0,
      minRiskRewardRatio = 1.6,
      engineStatus = "RUNNING",
      tradingMode = "PAPER",
      liveModeUnlocked = false,
      minConfidence = 0.65
    )
    assertFalse(DeterministicRiskValidator.evaluate(shortAttempt).approved)

    val lowConfBuy = shortAttempt.copy(
      action = "BUY",
      symbol = "BNBUSDT",
      confidence = 0.45,
      entryPrice = 458.0,
      stopLoss = 452.0,
      takeProfit = 472.0
    )
    assertFalse(DeterministicRiskValidator.evaluate(lowConfBuy).approved)
  }

  @Test
  fun `binance websocket stream parsers decode ticker, sub-cent precision, kline, and zero capital defaults`() {
    assertEquals(0.0, TradingConfig().allocatedCapitalUsdt, 0.0001)

    val wsUrl = BinanceStreamParser.buildCombinedStreamUrl(
      symbols = listOf("BTCUSDT", "HOMEUSDT"),
      activeSymbol = "HOMEUSDT",
      interval = "15m",
      testnet = false
    )
    assertTrue(wsUrl.startsWith("wss://data-stream.binance.vision/stream?streams="))
    assertTrue(wsUrl.contains("btcusdt@ticker"))
    assertTrue(wsUrl.contains("homeusdt@kline_15m"))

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

    val mergedSameBar = BinanceStreamParser.mergeCandleBar(
      existing = listOf(CandleBar(1765299600000L, 456.0, 457.0, 455.5, 456.5, 9000.0)),
      liveBar = parsedKline.third
    )
    assertEquals(1, mergedSameBar.size)
    assertEquals(457.80, mergedSameBar.first().close, 0.001)

    val mergedNextBar = BinanceStreamParser.mergeCandleBar(
      existing = mergedSameBar,
      liveBar = CandleBar(1765303200000L, 457.8, 459.0, 457.5, 458.9, 500.0)
    )
    assertEquals(2, mergedNextBar.size)
  }
}
