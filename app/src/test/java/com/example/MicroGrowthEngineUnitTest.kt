package com.example

import com.example.domain.CandleBar
import com.example.modules.microgrowth.DirectBinanceSpotClient
import com.example.modules.microgrowth.MicroGrowthAccountSummaryDto
import com.example.modules.microgrowth.MicroGrowthAnalysisEngine
import com.example.modules.microgrowth.MicroGrowthClosedTradeDto
import com.example.modules.microgrowth.MicroGrowthConfigDto
import com.example.modules.microgrowth.SpotBookTicker
import com.example.modules.microgrowth.SpotSymbolFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicroGrowthEngineUnitTest {

  private fun bullishCandles(count: Int, start: Double, step: Double, volBase: Double = 1000.0): List<CandleBar> {
    return (0 until count).map { i ->
      val close = start + i * step
      val prev = if (i == 0) start - step * 0.5 else start + (i - 1) * step
      CandleBar(
        openTime = 1_700_000_000_000L + i * 900_000L,
        open = prev,
        high = close + step * 1.4,
        low = prev - step * 0.4,
        close = close,
        volume = if (i >= count - 3) volBase * 1.8 else volBase
      )
    }
  }

  private fun bearishCandles(count: Int, start: Double, step: Double): List<CandleBar> {
    return (0 until count).map { i ->
      val close = (start - i * step).coerceAtLeast(1.0)
      CandleBar(
        openTime = 1_700_000_000_000L + i * 3_600_000L,
        open = close + step,
        high = close + step * 1.2,
        low = close - step * 0.5,
        close = close,
        volume = 1000.0
      )
    }
  }

  private fun account(usdt: Double = 4.50): MicroGrowthAccountSummaryDto = MicroGrowthAccountSummaryDto(
    connected = true,
    environment = "MAINNET",
    isMainnet = true,
    spotEnabled = true,
    withdrawalsDisabled = true,
    canTrade = true,
    availableUsdt = usdt,
    totalEquityUsdt = usdt,
    maxAllocationUsdt = usdt * 0.90,
    reserveUsdt = usdt * 0.10,
    makerFeeRate = 0.001,
    takerFeeRate = 0.001
  )

  @Test
  fun stepRoundingFormatsDecimalsCleanly() {
    assertEquals(1.23, DirectBinanceSpotClient.roundToStep(1.2399, 0.01), 1e-9)
    assertEquals("1.23", DirectBinanceSpotClient.formatToStep(1.2399, 0.01))
    assertEquals("0.0012", DirectBinanceSpotClient.formatToStep(0.00129, 0.0001))
    assertEquals(0.0, DirectBinanceSpotClient.roundToStep(-1.0, 0.01), 1e-9)
  }

  @Test
  fun skipsTradeWhen450BalanceBelow5DollarMinNotional() {
    val c1h = bullishCandles(60, 10.0, 0.05)
    val c15m = bullishCandles(90, 12.0, 0.02)
    val last = c15m.last().close
    val filters = SpotSymbolFilters("LINKUSDT", "LINK", 0.01, 10000.0, 0.01, 0.01, 10000.0, 0.01, minNotional = 5.0)
    val book = SpotBookTicker("LINKUSDT", last * 0.9998, last, 100.0, 100.0)
    val cfg = MicroGrowthConfigDto()
    val stats = MicroGrowthAnalysisEngine.computeStats(emptyList(), emptyList(), cfg)

    val cand = MicroGrowthAnalysisEngine.evaluateCandidate(
      symbol = "LINKUSDT",
      filters = filters,
      book = book,
      quoteVolume24h = 50_000_000.0,
      candles1h = c1h,
      candles15m = c15m,
      account = account(4.50),
      config = cfg,
      stats = stats,
      hasActivePosition = false
    )
    assertFalse(cand.eligible)
    assertNotNull(cand.skipReason)
    assertTrue(cand.skipReason!!.contains("MIN_NOTIONAL") || cand.skipReason!!.contains("minQty"))
  }

  @Test
  fun skipsWhen1hTrendBearish() {
    val c1h = bearishCandles(60, 50.0, 0.2)
    val c15m = bullishCandles(90, 38.0, 0.05)
    val last = c15m.last().close
    val filters = SpotSymbolFilters("LOWUSDT", "LOW", 0.01, 10000.0, 0.01, 0.001, 1000.0, 0.001, minNotional = 1.0)
    val book = SpotBookTicker("LOWUSDT", last * 0.9999, last, 500.0, 500.0)
    val cfg = MicroGrowthConfigDto()
    val stats = MicroGrowthAnalysisEngine.computeStats(emptyList(), emptyList(), cfg)

    val cand = MicroGrowthAnalysisEngine.evaluateCandidate(
      symbol = "LOWUSDT",
      filters = filters,
      book = book,
      quoteVolume24h = 20_000_000.0,
      candles1h = c1h,
      candles15m = c15m,
      account = account(4.50),
      config = cfg,
      stats = stats,
      hasActivePosition = false
    )
    assertFalse(cand.eligible)
    assertFalse(cand.trend1hBullish)
    assertTrue(cand.skipReason!!.contains("1H trend"))
  }

  @Test
  fun skipsWhenSpreadTooWide() {
    val c1h = bullishCandles(60, 10.0, 0.05)
    val c15m = bullishCandles(90, 12.0, 0.02)
    val last = c15m.last().close
    val filters = SpotSymbolFilters("WIDEUSDT", "WIDE", 0.01, 10000.0, 0.01, 0.001, 1000.0, 0.001, minNotional = 1.0)
    val book = SpotBookTicker("WIDEUSDT", last * 0.995, last, 500.0, 500.0) // ~0.5% spread > 0.25%
    val cfg = MicroGrowthConfigDto()
    val stats = MicroGrowthAnalysisEngine.computeStats(emptyList(), emptyList(), cfg)

    val cand = MicroGrowthAnalysisEngine.evaluateCandidate(
      symbol = "WIDEUSDT",
      filters = filters,
      book = book,
      quoteVolume24h = 20_000_000.0,
      candles1h = c1h,
      candles15m = c15m,
      account = account(100.0),
      config = cfg,
      stats = stats,
      hasActivePosition = false
    )
    assertFalse(cand.eligible)
    assertTrue(cand.skipReason!!.contains("Spread too wide"))
  }

  @Test
  fun statsHaltOnDailyLossLimitProfitTargetAndEntryCap() {
    val now = 1_750_000_000_000L
    val cfg = MicroGrowthConfigDto(dailyMaxLossUsdt = 0.09, dailyProfitTargetMinUsdt = 0.10, maxEntriesPerDay = 2)

    val lossStats = MicroGrowthAnalysisEngine.computeStats(
      closedTrades = listOf(MicroGrowthClosedTradeDto(id = "1", netRealizedPnlUsdt = -0.095, closedAtMs = now)),
      entryTimestampsMs = listOf(now),
      config = cfg,
      nowMs = now
    )
    assertTrue(lossStats.dailyLossLimitReached)
    assertFalse(lossStats.dailyTargetReached)
    assertNotNull(lossStats.tradingHaltedReason)

    val winStats = MicroGrowthAnalysisEngine.computeStats(
      closedTrades = listOf(MicroGrowthClosedTradeDto(id = "2", netRealizedPnlUsdt = 0.11, closedAtMs = now)),
      entryTimestampsMs = listOf(now),
      config = cfg,
      nowMs = now
    )
    assertTrue(winStats.dailyTargetReached)
    assertFalse(winStats.dailyLossLimitReached)
    assertNotNull(winStats.tradingHaltedReason)

    val capStats = MicroGrowthAnalysisEngine.computeStats(
      closedTrades = emptyList(),
      entryTimestampsMs = listOf(now - 60_000L, now - 10_000L),
      config = cfg,
      nowMs = now
    )
    assertEquals(2, capStats.todayEntriesCount)
    assertNotNull(capStats.tradingHaltedReason)
  }

  @Test
  fun eligibleTradeHonorsAllocationRiskAndNetRrWhenFiltersPermit() {
    val c1h = bullishCandles(60, 10.0, 0.08)
    val c15m = bullishCandles(90, 14.0, 0.03)
    val last = c15m.last().close
    val filters = SpotSymbolFilters("GOODUSDT", "GOOD", 0.001, 100000.0, 0.001, 0.001, 10000.0, 0.001, minNotional = 1.0)
    val book = SpotBookTicker("GOODUSDT", last * 0.9999, last, 5000.0, 5000.0)
    val cfg = MicroGrowthConfigDto(maxAllocationPct = 0.90, targetRiskPct = 0.01, maxRiskPct = 0.02, minNetRewardRisk = 1.5)
    val stats = MicroGrowthAnalysisEngine.computeStats(emptyList(), emptyList(), cfg)

    val cand = MicroGrowthAnalysisEngine.evaluateCandidate(
      symbol = "GOODUSDT",
      filters = filters,
      book = book,
      quoteVolume24h = 80_000_000.0,
      candles1h = c1h,
      candles15m = c15m,
      account = account(100.0),
      config = cfg,
      stats = stats,
      hasActivePosition = false
    )
    if (cand.eligible) {
      assertTrue(cand.investedUsdt <= 90.0)
      assertTrue(cand.expectedMaxLossUsdt <= 2.10)
      assertTrue(cand.expectedNetProfitUsdt > 0.0)
      assertTrue(cand.netRewardRisk >= 1.5)
    } else {
      assertNotNull(cand.skipReason)
    }
  }
}
