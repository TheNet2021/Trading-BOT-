package com.example

import com.example.domain.stringsFor
import com.example.modules.common.ModuleClosedTradeDto
import com.example.modules.quicktrading.QuickEnsembleEngine
import com.example.modules.quicktrading.QuickHistoryPresentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickHistoryPresentationUnitTest {
  private fun trade(
    id: String,
    env: String,
    reason: String,
    net: Double,
    exit: String = "Protective target"
  ) = ModuleClosedTradeDto(
    id = id, symbol = "BTCUSDT", side = "LONG", leverage = 5,
    netRealizedPnlUsdt = net, tradingFeesUsdt = 0.08,
    aiEntryReason = reason, exitReason = exit, environment = env
  )

  private val manualTestnet = trade(
    "1", "TESTNET",
    "MANUAL: ensemble-v2-2026-12-24 score=80 agree=100% regime=TREND_UP " +
      "abstain=COSTS_TOO_HIGH move=0.19% cost=0.13% dir=NEUTRAL tradable=false " +
      "againstEngine=true env=TESTNET dur=5m",
    0.35
  )
  private val autoTestnet = trade(
    "2", "TESTNET",
    "AI_AUTO: ensemble score=70 regime=TREND_UP dir=UP tradable=true againstEngine=false env=TESTNET dur=15m",
    -0.10, exit = "Timer Expired (15m)"
  )
  private val mainnet = trade("3", "MAINNET", "MANUAL: x env=MAINNET", 1.0)
  private val unknown = trade("4", "", "MANUAL: legacy", 5.0)

  @Test fun statsAreSeparatedByEnvironment() {
    val history = listOf(manualTestnet, autoTestnet, mainnet, unknown)
    val tn = QuickHistoryPresentation.statsFor(history, QuickHistoryPresentation.Env.TESTNET)
    val mn = QuickHistoryPresentation.statsFor(history, QuickHistoryPresentation.Env.MAINNET)
    assertEquals(2, tn.totalTrades)
    assertEquals(1, mn.totalTrades)
    assertEquals(0.25, tn.netProfitAfterFeesUsdt, 0.0001)
    assertEquals(1.0, mn.netProfitAfterFeesUsdt, 0.0001)
    assertEquals(1, QuickHistoryPresentation.unknownCount(history))
  }

  @Test fun manualAgainstEngineTradeIsExcludedFromEvidence() {
    assertFalse(QuickHistoryPresentation.evidenceEligible(manualTestnet))
    assertEquals("MANUAL", QuickHistoryPresentation.evidenceExclusionKey(manualTestnet))
    assertTrue(QuickHistoryPresentation.evidenceEligible(autoTestnet))
    assertEquals(1, QuickHistoryPresentation.evidenceCount(listOf(manualTestnet, autoTestnet, mainnet)))
  }

  @Test fun entrySummaryIsHumanAndTranslated() {
    val ar = QuickHistoryPresentation.entrySummary(stringsFor("ar"), manualTestnet)
    assertTrue(ar.contains("يدوي"))
    assertTrue(ar.contains("ضد قرار المحرك"))
    assertTrue(ar.contains("الرسوم"))
    assertFalse(ar.contains("ensemble"))
    assertFalse(ar.contains("againstEngine"))
    val en = QuickHistoryPresentation.entrySummary(stringsFor("en"), autoTestnet)
    assertTrue(en.contains("Auto entry"))
    assertTrue(en.contains("with the engine"))
  }

  @Test fun exitSummaryExplainsEarlyTargetClose() {
    val ar = QuickHistoryPresentation.exitSummary(stringsFor("ar"), manualTestnet)
    assertTrue(ar.contains("الهدف الوقائي"))
    assertTrue(ar.contains("حد أقصى"))
    val en = QuickHistoryPresentation.exitSummary(stringsFor("en"), manualTestnet)
    assertTrue(en.contains("protective target"))
    assertTrue(en.contains("maximum"))
  }

  @Test fun threshold58IsTheCapAndRare() {
    // 58 is the calibrated cap: even a strong score/agreement only reaches it,
    // and a merely tradable signal sits well below it.
    assertEquals(58, QuickEnsembleEngine.calibratedProbability(200.0, 100))
    assertTrue(QuickEnsembleEngine.calibratedProbability(30.0, 70) < 55)
    assertEquals(55, QuickEnsembleEngine.AUTO_MIN_PROBABILITY)
  }

  @Test fun feeGateMathMatchesScreenshotCase() {
    // 0.22% expected vs 0.13% costs: required 0.325%, gate not passed.
    assertEquals(0.325, QuickHistoryPresentation.requiredMovePct(0.13), 0.0001)
    assertFalse(QuickHistoryPresentation.gatePassed(0.22, 0.13))
    assertTrue(QuickHistoryPresentation.gateProgress(0.22, 0.13) in 0.6f..0.75f)
    assertTrue(QuickHistoryPresentation.gatePassed(0.40, 0.13))
  }

  @Test fun exactScreenshotTradeAndCorruptRowsDoNotCrash() {
    val exact = manualTestnet.copy(
      entryPrice = 49852.60, exitPrice = 50069.15, quantity = 0.002,
      grossPnlUsdt = 0.43, tradingFeesUsdt = 0.08, netRealizedPnlUsdt = 0.35,
      durationMs = 106_000L
    )
    val corrupt = exact.copy(id = exact.id, netRealizedPnlUsdt = Double.NaN, entryPrice = Double.POSITIVE_INFINITY)
    val history = listOf(exact, corrupt)
    val tn = QuickHistoryPresentation.statsFor(history, QuickHistoryPresentation.Env.TESTNET)
    assertEquals(2, tn.totalTrades)
    assertTrue(tn.netProfitAfterFeesUsdt.isFinite())
    assertTrue(QuickHistoryPresentation.listKey(0, exact) != QuickHistoryPresentation.listKey(1, corrupt))
    assertTrue(QuickHistoryPresentation.entrySummary(stringsFor("ar"), exact).contains("يدوي"))
    assertTrue(QuickHistoryPresentation.exitSummary(stringsFor("ar"), exact).contains("الهدف الوقائي"))
    assertFalse(QuickHistoryPresentation.evidenceEligible(exact))
  }
}
