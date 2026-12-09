package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AiConfig
import com.example.data.remote.NetworkFactory
import com.example.domain.AutonomousAiAgent
import com.example.domain.CandleBar
import com.example.domain.DeterministicRiskValidator
import com.example.domain.RiskEvaluationInput
import com.example.domain.TechnicalIndicators
import com.example.domain.stringsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
