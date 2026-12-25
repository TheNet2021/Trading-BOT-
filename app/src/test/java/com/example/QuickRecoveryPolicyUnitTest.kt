package com.example

import com.example.data.remote.BinanceEnvironment
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.modules.common.ModulePositionDto
import com.example.modules.common.QuickRecoveryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickRecoveryPolicyUnitTest {
  private fun live(symbol: String, amt: Double) = BinanceFuturesPositionDto(
    symbol = symbol, positionSide = if (amt >= 0) "LONG" else "SHORT",
    positionAmt = amt, entryPrice = 100.0, markPrice = 101.0,
    liquidationPrice = 0.0, unrealizedProfit = 0.5, roePct = 1.0,
    leverage = 5, marginType = "ISOLATED", isolatedMargin = 10.0, notional = 50.0
  )

  @Test
  fun unknownLiveTestnetPositionIsAdoptedAfterRestart() {
    val out = QuickRecoveryPolicy.adoptUnknownPositions(
      existing = emptyList(), live = listOf(live("ETHUSDT", -0.5)),
      environment = BinanceEnvironment.TESTNET, nowMs = 123L
    )
    assertEquals(1, out.size)
    assertEquals("SHORT", out[0].side)
    assertEquals("TESTNET", out[0].environment)
    assertTrue(out[0].entryReason.contains("EXCHANGE_RECOVERED"))
  }

  @Test
  fun knownPositionIsNotDuplicated() {
    val existing = listOf(
      ModulePositionDto(id = "p1", symbol = "ETHUSDT", side = "LONG", environment = "TESTNET")
    )
    val out = QuickRecoveryPolicy.adoptUnknownPositions(
      existing, listOf(live("ETHUSDT", 0.5)), BinanceEnvironment.TESTNET, 1L
    )
    assertEquals(1, out.size)
    assertEquals("p1", out[0].id)
  }

  @Test
  fun flatLivePositionsAreIgnored() {
    val out = QuickRecoveryPolicy.adoptUnknownPositions(
      emptyList(), listOf(live("BTCUSDT", 0.0)), BinanceEnvironment.MAINNET, 1L
    )
    assertTrue(out.isEmpty())
  }
}
