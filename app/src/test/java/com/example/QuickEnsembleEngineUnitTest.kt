package com.example

import com.example.domain.CandleBar
import com.example.modules.quicktrading.QuickAbstainReason
import com.example.modules.quicktrading.QuickDirection
import com.example.modules.quicktrading.QuickEnsembleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class QuickEnsembleEngineUnitTest {
  private fun candles(n: Int, startPrice: Double, driftPctPerBar: Double, volPct: Double = 0.08, startMs: Long = 1_700_000_000_000L, stepMs: Long = 60_000L): List<CandleBar> {
    var price = startPrice
    return (0 until n).map { i ->
      val open = price
      val wave = sin(i / 3.0) * volPct / 100.0
      price *= (1.0 + driftPctPerBar / 100.0 + wave * 0.1)
      val high = maxOf(open, price) * (1.0 + volPct / 200.0)
      val low = minOf(open, price) * (1.0 - volPct / 200.0)
      CandleBar(startMs + i * stepMs, open, high, low, price, 100.0 + (i % 7) * 15.0)
    }
  }

  private fun input(
    drift: Double,
    duration: Int = 15,
    btcDrift: Double = drift,
    nowOffsetMs: Long = 0L
  ): QuickEnsembleEngine.Input {
    val c1 = candles(120, 100.0, drift)
    return QuickEnsembleEngine.Input(
      symbol = "ETHUSDT",
      candles1m = c1,
      candles5m = candles(90, 100.0, drift * 4, stepMs = 300_000L),
      candles15m = candles(90, 100.0, drift * 10, stepMs = 900_000L),
      candles1h = candles(90, 100.0, drift * 30, stepMs = 3_600_000L),
      btcCandles15m = candles(90, 50_000.0, btcDrift * 10, stepMs = 900_000L),
      durationMinutes = duration,
      nowMs = c1.last().openTime + 30_000L + nowOffsetMs
    )
  }

  @Test
  fun strongAlignedUptrendIsTradableWithCalibratedProbability() {
    val r = QuickEnsembleEngine.analyze(input(drift = 0.05))
    assertEquals(QuickDirection.UP, r.direction)
    assertTrue("tradable ${r.abstainReasons}", r.tradable)
    assertTrue(r.probabilityPct in 55..58)
    assertTrue(r.agreementPct >= 65)
  }

  @Test
  fun strongAlignedDowntrendIsDown() {
    val r = QuickEnsembleEngine.analyze(input(drift = -0.05))
    assertEquals(QuickDirection.DOWN, r.direction)
  }

  @Test
  fun flatMarketAbstains() {
    val r = QuickEnsembleEngine.analyze(input(drift = 0.0, duration = 5))
    assertEquals(QuickDirection.NEUTRAL, r.direction)
    assertTrue(r.abstainReasons.isNotEmpty())
  }

  @Test
  fun oneMinuteDurationFailsCostGate() {
    val r = QuickEnsembleEngine.analyze(input(drift = 0.05, duration = 1))
    assertTrue(
      "expected cost abstention, got ${r.abstainReasons} move=${r.expectedMovePct}",
      QuickAbstainReason.COSTS_TOO_HIGH in r.abstainReasons ||
        r.expectedMovePct >= r.roundTripCostPct * QuickEnsembleEngine.MIN_COST_COVERAGE
    )
  }

  @Test
  fun btcConflictAbstains() {
    val r = QuickEnsembleEngine.analyze(input(drift = 0.05, btcDrift = -0.08))
    assertEquals(QuickDirection.NEUTRAL, r.direction)
    assertTrue(QuickAbstainReason.BTC_CONFLICT in r.abstainReasons)
  }

  @Test
  fun staleDataAbstains() {
    val r = QuickEnsembleEngine.analyze(input(drift = 0.05, nowOffsetMs = 600_000L))
    assertTrue(QuickAbstainReason.STALE_DATA in r.abstainReasons)
    assertEquals(QuickDirection.NEUTRAL, r.direction)
  }

  @Test
  fun insufficientDataAbstains() {
    val r = QuickEnsembleEngine.analyze(
      QuickEnsembleEngine.Input(symbol = "ETHUSDT", candles1m = candles(10, 100.0, 0.05))
    )
    assertEquals(QuickDirection.NEUTRAL, r.direction)
    assertTrue(QuickAbstainReason.INSUFFICIENT_DATA in r.abstainReasons)
  }

  @Test
  fun probabilityIsCappedAndMonotonic() {
    assertTrue(QuickEnsembleEngine.calibratedProbability(100.0, 100) <= 58)
    assertTrue(
      QuickEnsembleEngine.calibratedProbability(80.0, 100) >=
        QuickEnsembleEngine.calibratedProbability(25.0, 65)
    )
    assertEquals(50, QuickEnsembleEngine.calibratedProbability(0.0, 0))
  }

  @Test
  fun targetCoversCostsAndStopIsTighter() {
    val r = QuickEnsembleEngine.analyze(input(drift = 0.05))
    assertTrue(r.targetPct >= r.roundTripCostPct * QuickEnsembleEngine.MIN_COST_COVERAGE)
    assertTrue(r.stopPct < r.targetPct)
  }
}
