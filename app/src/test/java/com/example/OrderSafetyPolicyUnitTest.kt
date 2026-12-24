package com.example

import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.remote.DirectTradingHalt
import com.example.data.remote.OrderSafetyPolicy
import kotlinx.coroutines.CancellationException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * C2/C3/C4/C6 Android safety policy: pure logic, no network, no Binance.
 */
class OrderSafetyPolicyUnitTest {

  // --- C2: clientOrderId resolution / reuse ---

  @Test
  fun clientOrderId_suppliedIsReusedVerbatimForSameIntent() {
    val id = OrderSafetyPolicy.resolveClientOrderId("NMQO_abc123", null, "NMFO")
    assertEquals("NMQO_abc123", id)
    // Resolving again for a retry of the same intent yields the same id.
    assertEquals(id, OrderSafetyPolicy.resolveClientOrderId(id, null, "NMFO"))
  }

  @Test
  fun clientOrderId_intentSeedIsDeterministicAndDistinctPerIntent() {
    val a1 = OrderSafetyPolicy.resolveClientOrderId(null, "close-pos-1", "NMCLS")
    val a2 = OrderSafetyPolicy.resolveClientOrderId(null, "close-pos-1", "NMCLS")
    val b = OrderSafetyPolicy.resolveClientOrderId(null, "close-pos-2", "NMCLS")
    assertEquals(a1, a2)
    assertNotEquals(a1, b)
    assertTrue(a1.length <= OrderSafetyPolicy.MAX_CLIENT_ORDER_ID_LENGTH)
  }

  @Test
  fun clientOrderId_generatedIdsAreUniqueAndWithinLimits() {
    val ids = (1..50).map { OrderSafetyPolicy.resolveClientOrderId(null, null, "NMFO") }
    assertEquals(ids.size, ids.toSet().size)
    assertTrue(ids.all { it.length <= 32 && it.matches(Regex("[A-Za-z0-9_-]+")) })
  }

  @Test
  fun clientOrderId_sanitizesAndHashesOverlongIdsWithoutCollision() {
    assertEquals("abc-def", OrderSafetyPolicy.sanitizeClientOrderId(" abc/def "))
    assertNull(OrderSafetyPolicy.sanitizeClientOrderId("   "))
    assertNull(OrderSafetyPolicy.sanitizeClientOrderId(null))
    val long1 = OrderSafetyPolicy.sanitizeClientOrderId("A".repeat(40) + "1")!!
    val long2 = OrderSafetyPolicy.sanitizeClientOrderId("A".repeat(40) + "2")!!
    assertTrue(long1.length <= 32)
    assertNotEquals(long1, long2)
  }

  @Test
  fun clientOrderId_childIdsAreDeterministicAndDistinct() {
    val parent = OrderSafetyPolicy.resolveClientOrderId(null, "intent-9", "NMFO")
    val sl = OrderSafetyPolicy.deriveChildClientOrderId(parent, "SL")
    val tp = OrderSafetyPolicy.deriveChildClientOrderId(parent, "TP")
    val emg = OrderSafetyPolicy.deriveChildClientOrderId(parent, "EMG")
    assertEquals(sl, OrderSafetyPolicy.deriveChildClientOrderId(parent, "SL"))
    assertNotEquals(sl, tp)
    assertNotEquals(sl, emg)
    assertTrue(listOf(sl, tp, emg).all { it.length <= 32 })
  }

  @Test
  fun percentPriceCloseId_acceptsNewAndLegacySuffixes() {
    val pp = OrderSafetyPolicy.deriveChildClientOrderId("NMCLS_test1", "PP")
    assertTrue(pp.endsWith("-PP"))
    assertTrue(OrderSafetyPolicy.isPercentPriceCloseClientOrderId(pp))
    // Legacy backend ids used "_PP" and must still be detected as resting.
    assertTrue(OrderSafetyPolicy.isPercentPriceCloseClientOrderId("NMCLS_test1_PP"))
    assertFalse(OrderSafetyPolicy.isPercentPriceCloseClientOrderId("NMCLS_test1-SL"))
    assertFalse(OrderSafetyPolicy.isPercentPriceCloseClientOrderId(null))
  }

  // --- C2: cross-host retry safety ---

  @Test
  fun crossHostRetry_orderPostWithoutClientIdIsNeverRetried() {
    assertFalse(
      OrderSafetyPolicy.isSafeToRetryAcrossHosts(
        "POST", "/fapi/v1/order", mapOf("symbol" to "BTCUSDT", "side" to "BUY")
      )
    )
    assertFalse(
      OrderSafetyPolicy.isSafeToRetryAcrossHosts(
        "POST", "/api/v3/order", mapOf("symbol" to "BTCUSDT")
      )
    )
    assertFalse(
      OrderSafetyPolicy.isSafeToRetryAcrossHosts(
        "POST", "/fapi/v1/algoOrder", mapOf("symbol" to "BTCUSDT")
      )
    )
  }

  @Test
  fun crossHostRetry_orderPostWithClientIdMayRetry() {
    assertTrue(
      OrderSafetyPolicy.isSafeToRetryAcrossHosts(
        "POST", "/fapi/v1/order", mapOf("newClientOrderId" to "NMFO-1")
      )
    )
    assertTrue(
      OrderSafetyPolicy.isSafeToRetryAcrossHosts(
        "POST", "/fapi/v1/algoOrder", mapOf("clientAlgoId" to "NMFO-1-SL")
      )
    )
    assertTrue(
      OrderSafetyPolicy.isSafeToRetryAcrossHosts(
        "POST", "/api/v3/orderList/oco", mapOf("listClientOrderId" to "NMMG-1-OCO")
      )
    )
    // Blank id does not count.
    assertFalse(
      OrderSafetyPolicy.isSafeToRetryAcrossHosts(
        "POST", "/fapi/v1/order", mapOf("newClientOrderId" to " ")
      )
    )
  }

  @Test
  fun crossHostRetry_readsDeletesAndStateSettingPostsMayRetry() {
    assertTrue(OrderSafetyPolicy.isSafeToRetryAcrossHosts("GET", "/fapi/v2/account", emptyMap()))
    assertTrue(OrderSafetyPolicy.isSafeToRetryAcrossHosts("DELETE", "/fapi/v1/order", mapOf("orderId" to "1")))
    assertTrue(OrderSafetyPolicy.isSafeToRetryAcrossHosts("POST", "/fapi/v1/leverage", mapOf("leverage" to "5")))
    assertTrue(OrderSafetyPolicy.isSafeToRetryAcrossHosts("POST", "/fapi/v1/marginType", mapOf("marginType" to "ISOLATED")))
  }

  @Test
  fun bracketParams_carryClientIdOnStandardAndAlgoEndpoints() {
    val std = DirectBinanceFuturesClient.buildBracketOrderParams(
      symbol = "BTCUSDT", side = "SELL", type = "STOP_MARKET", formattedTrigger = "90000",
      dualSidePosition = false, positionSide = "LONG", useAlgoEndpoint = false,
      clientOrderId = "NMFO-1-SL"
    )
    assertEquals("NMFO-1-SL", std["newClientOrderId"])
    assertFalse(std.containsKey("clientAlgoId"))

    val algo = DirectBinanceFuturesClient.buildBracketOrderParams(
      symbol = "BTCUSDT", side = "SELL", type = "STOP_MARKET", formattedTrigger = "90000",
      dualSidePosition = false, positionSide = "LONG", useAlgoEndpoint = true,
      clientOrderId = "NMFO-1-SL"
    )
    assertEquals("NMFO-1-SL", algo["clientAlgoId"])
    assertFalse(algo.containsKey("newClientOrderId"))

    val condAlgo = DirectBinanceFuturesClient.buildConditionalOrderAlgoParams(
      mapOf("symbol" to "BTCUSDT", "newClientOrderId" to "NMFO-1", "stopPrice" to "90000")
    )
    assertEquals("NMFO-1", condAlgo["clientAlgoId"])
  }

  // --- C6: fallback decision + environment matching ---

  private fun httpError(code: Int, body: String): retrofit2.HttpException =
    retrofit2.HttpException(retrofit2.Response.error<String>(code, body.toResponseBody(null)))

  @Test
  fun fallback_definitiveEdgeBlockWithMatchingEnvIsAllowed() {
    val waf = httpError(
      502,
      """{"error":"Binance Futures API error (403): Edge WAF HTTP 403","wafBlocked":true}"""
    )
    assertTrue(OrderSafetyPolicy.canFallbackOrderToDirect(waf, "LIVE", "MAINNET").allowed)
    assertTrue(OrderSafetyPolicy.canFallbackOrderToDirect(waf, "TESTNET", "TESTNET").allowed)

    val geo = httpError(451, """{"error":"restricted location (451)","geoRestricted":true}""")
    assertTrue(OrderSafetyPolicy.canFallbackOrderToDirect(geo, "LIVE", "MAINNET").allowed)
  }

  @Test
  fun fallback_environmentMismatchIsRefusedFailClosed() {
    val waf = httpError(
      502,
      """{"error":"Binance Futures API error (403): Edge WAF HTTP 403","wafBlocked":true}"""
    )
    // The critical case: a TESTNET request must never become MAINNET.
    assertFalse(OrderSafetyPolicy.canFallbackOrderToDirect(waf, "TESTNET", "MAINNET").allowed)
    assertFalse(OrderSafetyPolicy.canFallbackOrderToDirect(waf, "LIVE", "TESTNET").allowed)
    assertFalse(OrderSafetyPolicy.canFallbackOrderToDirect(waf, "PAPER", "MAINNET").allowed)
    assertFalse(OrderSafetyPolicy.canFallbackOrderToDirect(waf, "LIVE", null).allowed)
    assertFalse(OrderSafetyPolicy.canFallbackOrderToDirect(waf, null, "MAINNET").allowed)
  }

  @Test
  fun fallback_ambiguousOutcomesNeverFallBack() {
    val ambiguous = listOf(
      SocketTimeoutException("timeout"),
      IOException("connection reset"),
      httpError(502, """{"error":"Bad Gateway"}"""),
      httpError(503, """{"error":"Service Unavailable"}"""),
      httpError(504, """{"error":"Gateway Timeout"}"""),
      httpError(429, """{"error":"Too Many Requests"}"""),
      IllegalStateException("Worker request timed out"),
      CancellationException("cancelled")
    )
    for (err in ambiguous) {
      val decision = OrderSafetyPolicy.canFallbackOrderToDirect(err, "LIVE", "MAINNET")
      assertFalse("expected no fallback for $err", decision.allowed)
      assertTrue(OrderSafetyPolicy.isAmbiguousOrderOutcome(err))
    }
  }

  @Test
  fun fallback_credentialRejectionAndPlainRejectionNeverFallBack() {
    val cred = IllegalStateException("Binance API error (-2015): Invalid API-key")
    assertFalse(OrderSafetyPolicy.canFallbackOrderToDirect(cred, "LIVE", "MAINNET").allowed)
    val rejected = httpError(400, """{"error":"INSUFFICIENT BALANCE"}""")
    assertFalse(OrderSafetyPolicy.canFallbackOrderToDirect(rejected, "LIVE", "MAINNET").allowed)
    assertFalse(OrderSafetyPolicy.isAmbiguousOrderOutcome(rejected))
  }

  @Test
  fun environmentMatching_isStrict() {
    assertTrue(OrderSafetyPolicy.environmentMatches("TESTNET", "TESTNET"))
    assertTrue(OrderSafetyPolicy.environmentMatches("LIVE", "MAINNET"))
    assertTrue(OrderSafetyPolicy.environmentMatches("MAINNET", "MAINNET"))
    assertFalse(OrderSafetyPolicy.environmentMatches("TESTNET", "MAINNET"))
    assertFalse(OrderSafetyPolicy.environmentMatches("LIVE", "TESTNET"))
    assertFalse(OrderSafetyPolicy.environmentMatches("PAPER", "TESTNET"))
    assertFalse(OrderSafetyPolicy.environmentMatches("PAPER", "MAINNET"))
    assertFalse(OrderSafetyPolicy.environmentMatches("", "MAINNET"))
    assertFalse(OrderSafetyPolicy.environmentMatches("LIVE", ""))
  }

  @Test
  fun workerEdgeBlocked_bare502Or503IsNotProofOfNonExecution() {
    assertFalse(DirectBinanceFuturesClient.isWorkerEdgeBlocked(httpError(502, """{"error":"Bad Gateway"}""")))
    assertFalse(DirectBinanceFuturesClient.isWorkerEdgeBlocked(httpError(503, """{"error":"Unavailable"}""")))
    assertTrue(
      DirectBinanceFuturesClient.isWorkerEdgeBlocked(
        httpError(502, """{"error":"Edge WAF HTTP 403","wafBlocked":true}""")
      )
    )
  }

  // --- C3: bracket policy ---

  @Test
  fun bracket_missingStopLossMeansEmergencyClose() {
    assertEquals(
      OrderSafetyPolicy.BracketAction.EMERGENCY_CLOSE,
      OrderSafetyPolicy.bracketAction(
        stopLossRequested = true, stopLossPlaced = false,
        takeProfitRequested = true, takeProfitPlaced = true
      )
    )
    assertEquals(
      OrderSafetyPolicy.BracketAction.EMERGENCY_CLOSE,
      OrderSafetyPolicy.bracketAction(
        stopLossRequested = true, stopLossPlaced = false,
        takeProfitRequested = false, takeProfitPlaced = false
      )
    )
  }

  @Test
  fun bracket_missingTakeProfitWithStopLossIsWarningOnly() {
    assertEquals(
      OrderSafetyPolicy.BracketAction.WARN_TAKE_PROFIT_MISSING,
      OrderSafetyPolicy.bracketAction(
        stopLossRequested = true, stopLossPlaced = true,
        takeProfitRequested = true, takeProfitPlaced = false
      )
    )
    assertEquals(
      OrderSafetyPolicy.BracketAction.OK,
      OrderSafetyPolicy.bracketAction(
        stopLossRequested = true, stopLossPlaced = true,
        takeProfitRequested = true, takeProfitPlaced = true
      )
    )
    assertEquals(
      OrderSafetyPolicy.BracketAction.OK,
      OrderSafetyPolicy.bracketAction(
        stopLossRequested = false, stopLossPlaced = false,
        takeProfitRequested = false, takeProfitPlaced = false
      )
    )
  }

  @Test
  fun bracketDirection_validatesLongAndShortBeforeEntry() {
    assertNull(OrderSafetyPolicy.validateBracketDirection("BUY", 100.0, 95.0, 110.0))
    assertNull(OrderSafetyPolicy.validateBracketDirection("SELL", 100.0, 105.0, 90.0))
    assertNotNull(OrderSafetyPolicy.validateBracketDirection("BUY", 100.0, 105.0, 110.0))
    assertNotNull(OrderSafetyPolicy.validateBracketDirection("BUY", 100.0, 95.0, 90.0))
    assertNotNull(OrderSafetyPolicy.validateBracketDirection("SELL", 100.0, 95.0, 90.0))
    assertNotNull(OrderSafetyPolicy.validateBracketDirection("SELL", 100.0, 105.0, 110.0))
    assertNotNull(OrderSafetyPolicy.validateBracketDirection("BUY", 100.0, Double.NaN, null))
    assertNotNull(OrderSafetyPolicy.validateBracketDirection("BUY", 100.0, -1.0, null))
    assertNull(OrderSafetyPolicy.validateBracketDirection("BUY", 100.0, null, null))
  }

  @Test
  fun directTradingHalt_blocksEntriesOnHaltedEnvOnly() {
    DirectTradingHalt.clear()
    try {
      DirectTradingHalt.checkEntryAllowed("MAINNET")
      DirectTradingHalt.trip("MAINNET", "unprotected BTCUSDT")
      try {
        DirectTradingHalt.checkEntryAllowed("MAINNET")
        fail("expected halt to block MAINNET entries")
      } catch (expected: IllegalStateException) {
        assertTrue(expected.message.orEmpty().contains("EMERGENCY HALT"))
      }
      // Other environment is unaffected.
      DirectTradingHalt.checkEntryAllowed("TESTNET")
    } finally {
      DirectTradingHalt.clear()
    }
    DirectTradingHalt.checkEntryAllowed("MAINNET")
  }

  // --- C4: local exposure cap ---

  @Test
  fun exposure_withinLimitsIsAllowed() {
    assertNull(OrderSafetyPolicy.exposureRejection(emptyList(), 100.0))
    assertNull(OrderSafetyPolicy.exposureRejection(listOf(1_000.0, 2_000.0), 500.0))
  }

  @Test
  fun exposure_singleOrderCapFailsClosed() {
    assertNotNull(OrderSafetyPolicy.exposureRejection(emptyList(), 10_000.01))
    assertNotNull(OrderSafetyPolicy.exposureRejection(emptyList(), Double.NaN))
    assertNotNull(OrderSafetyPolicy.exposureRejection(emptyList(), Double.POSITIVE_INFINITY))
    assertNotNull(OrderSafetyPolicy.exposureRejection(emptyList(), 0.0))
    assertNotNull(OrderSafetyPolicy.exposureRejection(emptyList(), -5.0))
  }

  @Test
  fun exposure_totalAndPositionCountCapsFailClosed() {
    // 24_500 existing + 1_000 new > 25_000 total cap.
    assertNotNull(OrderSafetyPolicy.exposureRejection(listOf(12_000.0, 12_500.0), 1_000.0))
    // 10 existing positions = cap, even for a tiny order.
    assertNotNull(OrderSafetyPolicy.exposureRejection(List(10) { 10.0 }, 10.0))
    assertNull(OrderSafetyPolicy.exposureRejection(List(9) { 10.0 }, 10.0))
    // Non-finite existing exposure fails closed.
    assertNotNull(OrderSafetyPolicy.exposureRejection(listOf(Double.NaN), 10.0))
  }

  // --- PERCENT_PRICE close fallback / bounded retries / revoke ---

  @Test
  fun percentPriceClosePrice_sellIsInsideBandTickRounded() {
    // INIT-like cheap symbol: mark 0.2030, down 0.95, tick 0.0001
    val px = OrderSafetyPolicy.percentPriceLimitClosePrice("SELL", 0.2030, 1.05, 0.95, 0.0001)!!
    assertTrue(px >= 0.2030 * 0.95)
    assertEquals(0.1930, px, 1e-9) // ceil(0.19285)+1 tick
  }

  @Test
  fun percentPriceClosePrice_buyIsInsideBandTickRounded() {
    val px = OrderSafetyPolicy.percentPriceLimitClosePrice("BUY", 0.2030, 1.05, 0.95, 0.0001)!!
    assertTrue(px <= 0.2030 * 1.05)
    assertEquals(0.2130, px, 1e-9) // floor(0.21315)-1 tick
  }

  @Test
  fun percentPriceClosePrice_missingFiltersFailClosed() {
    assertNull(OrderSafetyPolicy.percentPriceLimitClosePrice("SELL", 0.2030, 0.0, 0.0, 0.0001))
    assertNull(OrderSafetyPolicy.percentPriceLimitClosePrice("SELL", 0.0, 1.05, 0.95, 0.0001))
    assertNull(OrderSafetyPolicy.percentPriceLimitClosePrice("HOLD", 1.0, 1.05, 0.95, 0.01))
  }

  @Test
  fun percentPriceRejectDetection() {
    assertTrue(OrderSafetyPolicy.isPercentPriceMarketRejectText(
      "Binance Futures API error (400/-4131): The counterparty's best price does not meet the PERCENT_PRICE filter limit."))
    assertTrue(OrderSafetyPolicy.isPercentPriceMarketRejectText("CLOSE_PENDING_PERCENT_PRICE (-4131)"))
    assertFalse(OrderSafetyPolicy.isPercentPriceMarketRejectText("Binance error -2019 margin insufficient"))
  }

  @Test
  fun autoCloseRetry_isBoundedWithBackoff() {
    assertEquals(15_000L, OrderSafetyPolicy.autoCloseRetryDelayMs(1))
    assertEquals(45_000L, OrderSafetyPolicy.autoCloseRetryDelayMs(2))
    assertNull(OrderSafetyPolicy.autoCloseRetryDelayMs(3))
    assertTrue(OrderSafetyPolicy.shouldAutoRetryClose(0, 1000L, 0L))
    assertFalse(OrderSafetyPolicy.shouldAutoRetryClose(1, 1000L, 2000L))
    assertFalse(OrderSafetyPolicy.shouldAutoRetryClose(3, Long.MAX_VALUE - 1, 0L))
  }

  @Test
  fun closeFailureNotificationKey_isStableAcrossRetries() {
    val a = OrderSafetyPolicy.closeFailureNotificationKey("quick", "TESTNET", "pos1", "error -4131 PERCENT_PRICE")
    val b = OrderSafetyPolicy.closeFailureNotificationKey("quick", "TESTNET", "pos1", "CLOSE_PENDING_PERCENT_PRICE (-4131) resting")
    assertEquals(a, b)
    assertFalse(a.contains("1700000000"))
  }

  @Test
  fun revoke_neverSilentlyBlockedByOpenPosition() {
    assertEquals(OrderSafetyPolicy.RevokeDecision.DELETE, OrderSafetyPolicy.revokeDecision(false))
    assertEquals(
      OrderSafetyPolicy.RevokeDecision.DELETE_WITH_OPEN_POSITION_WARNING,
      OrderSafetyPolicy.revokeDecision(true)
    )
  }

  @Test
  fun emergencyStop_sweepsEveryEnvironmentWithKeysRegardlessOfMode() {
    assertEquals(listOf("TESTNET", "MAINNET"), OrderSafetyPolicy.emergencyEnvironmentsToSweep(true, true))
    assertEquals(listOf("TESTNET"), OrderSafetyPolicy.emergencyEnvironmentsToSweep(false, true))
    assertEquals(listOf("MAINNET"), OrderSafetyPolicy.emergencyEnvironmentsToSweep(true, false))
    assertEquals(emptyList<String>(), OrderSafetyPolicy.emergencyEnvironmentsToSweep(false, false))
  }

  @Test
  fun emergencyStop_outcomeNeverClaimsClosedWhenPendingOrFailed() {
    assertEquals(OrderSafetyPolicy.EmergencyOutcome.ALL_CLOSED, OrderSafetyPolicy.emergencyOutcome(1, 0, 0, 1))
    assertEquals(OrderSafetyPolicy.EmergencyOutcome.PENDING_EXIT, OrderSafetyPolicy.emergencyOutcome(0, 1, 0, 1))
    assertEquals(OrderSafetyPolicy.EmergencyOutcome.STILL_OPEN, OrderSafetyPolicy.emergencyOutcome(1, 1, 1, 2))
    assertEquals(OrderSafetyPolicy.EmergencyOutcome.NO_KEYS, OrderSafetyPolicy.emergencyOutcome(0, 0, 0, 0))
    assertEquals(
      OrderSafetyPolicy.emergencyResultNotificationKey(OrderSafetyPolicy.EmergencyOutcome.PENDING_EXIT, listOf("INITUSDT")),
      OrderSafetyPolicy.emergencyResultNotificationKey(OrderSafetyPolicy.EmergencyOutcome.PENDING_EXIT, listOf("initusdt"))
    )
  }

  // --- Portfolio Testnet close / mark price (2026-12-24 screenshot) ---

  @Test
  fun positionMode_adoptedTestnetPositionIgnoresPaperSelector() {
    assertEquals("TESTNET", OrderSafetyPolicy.resolvePositionMode("TESTNET", "TESTNET"))
    assertEquals("TESTNET", OrderSafetyPolicy.resolvePositionMode("", "TESTNET"))
    assertEquals("LIVE", OrderSafetyPolicy.resolvePositionMode("MAINNET", "MAINNET"))
    assertNull(OrderSafetyPolicy.resolvePositionMode("", ""))
    assertNull(OrderSafetyPolicy.resolvePositionMode("PAPER", "PAPER"))
    assertTrue(OrderSafetyPolicy.isDeviceOnlyMode("TESTNET"))
    assertFalse(OrderSafetyPolicy.isDeviceOnlyMode("LIVE"))
    // Cross-environment execution stays refused.
    assertFalse(OrderSafetyPolicy.environmentMatches("TESTNET", "MAINNET"))
    assertFalse(OrderSafetyPolicy.environmentMatches("LIVE", "TESTNET"))
    assertTrue(OrderSafetyPolicy.environmentMatches("TESTNET", "TESTNET"))
  }

  @Test
  fun deriveMarkPrice_fromSignedNotionalWhenMarkMissing() {
    // INITUSDT screenshot shape: entry 0.1929, qty 123, exchange PnL +1.26
    // implies mark ~0.2031, not entry. notional = 123 * 0.2031.
    val mark = OrderSafetyPolicy.deriveMarkPrice(0.1929, 0.0, 123.0 * 0.2031, 123.0)
    assertEquals(0.2031, mark, 1e-9)
    val pnl = OrderSafetyPolicy.impliedUnrealizedPnl(0.1929, mark, 123.0)
    assertEquals(1.2546, pnl, 1e-6)
    // Real markPrice wins; short signed notional derives positive mark.
    assertEquals(0.21, OrderSafetyPolicy.deriveMarkPrice(0.1929, 0.21, 24.98, 123.0), 1e-9)
    assertEquals(0.19, OrderSafetyPolicy.deriveMarkPrice(0.20, 0.0, -123.0 * 0.19, -123.0), 1e-9)
    assertEquals(0.20, OrderSafetyPolicy.deriveMarkPrice(0.20, 0.0, 0.0, 123.0), 1e-9)
  }

  @Test
  fun signalFailureKey_stableAcrossRegeneratedIdsAndVolatileNumbers() {
    val a = OrderSafetyPolicy.signalFailureNotificationKey(
      "ETHUSDT", "LONG", "Worker error: HTTP 502 order NMSO_abc123 amount 5.00"
    )
    val b = OrderSafetyPolicy.signalFailureNotificationKey(
      "ETHUSDT", "LONG", "Worker error: HTTP 503 order NMSO_xyz999 amount 7.50"
    )
    assertEquals(a, b)
    assertEquals(
      OrderSafetyPolicy.signalFailureNotificationKey("INITUSDT", "LONG", "Binance -4131 PERCENT_PRICE"),
      OrderSafetyPolicy.signalFailureNotificationKey("INITUSDT", "LONG", "rejected -4131 again 123.45")
    )
    assertNotEquals(a, OrderSafetyPolicy.signalFailureNotificationKey("BTCUSDT", "LONG", "HTTP 502"))
    assertNotEquals(a, OrderSafetyPolicy.signalFailureNotificationKey("ETHUSDT", "SHORT", "HTTP 502"))
    assertEquals(5 * 60_000L, OrderSafetyPolicy.signalFailureBackoffMs(1))
    assertEquals(15 * 60_000L, OrderSafetyPolicy.signalFailureBackoffMs(2))
    assertEquals(45 * 60_000L, OrderSafetyPolicy.signalFailureBackoffMs(3))
    assertEquals(45 * 60_000L, OrderSafetyPolicy.signalFailureBackoffMs(9))
  }

  @Test
  fun analysisStaleness_ageAndFailure() {
    assertEquals(-1L, OrderSafetyPolicy.analysisAgeSec(0L, 100_000L))
    assertEquals(10L, OrderSafetyPolicy.analysisAgeSec(90_000L, 100_000L))
    assertFalse(OrderSafetyPolicy.isAnalysisStale(90_000L, 100_000L, fetchFailed = false))
    assertTrue(OrderSafetyPolicy.isAnalysisStale(60_000L, 100_000L, fetchFailed = false))
    assertTrue(OrderSafetyPolicy.isAnalysisStale(99_000L, 100_000L, fetchFailed = true))
    assertTrue(OrderSafetyPolicy.isAnalysisStale(0L, 100_000L, fetchFailed = false))
  }

  @Test
  fun snapshotValidity_requiresCandlesPriceAndFreshness() {
    val now = 10_000_000L
    assertTrue(OrderSafetyPolicy.isValidSnapshotCandles(80, 100.0, now - 60_000L, now, 3_600_000L))
    assertFalse(OrderSafetyPolicy.isValidSnapshotCandles(10, 100.0, now, now, 3_600_000L))
    assertFalse(OrderSafetyPolicy.isValidSnapshotCandles(80, 0.0, now, now, 3_600_000L))
    assertFalse(OrderSafetyPolicy.isValidSnapshotCandles(80, 100.0, now - 4 * 3_600_000L, now, 3_600_000L))
    assertFalse(OrderSafetyPolicy.isValidSnapshotCandles(80, Double.NaN, now, now, 3_600_000L))
  }

  @Test
  fun emptyOr202Response_isAmbiguousNeverBlindRetry() {
    // Moshi / org.json empty-body parse error, as in the TRXUSDT screenshot.
    val eof = IllegalStateException("End of input at character 0 of ")
    assertTrue(OrderSafetyPolicy.isAmbiguousEmptyResponse(eof))
    assertTrue(OrderSafetyPolicy.isAmbiguousOrderOutcome(eof))
    assertTrue(
      OrderSafetyPolicy.isAmbiguousEmptyResponse(
        java.io.IOException("AMBIGUOUS_EMPTY_RESPONSE HTTP 202 empty/non-JSON body")
      )
    )
    assertFalse(
      OrderSafetyPolicy.canFallbackOrderToDirect(eof, "LIVE", "MAINNET").allowed
    )
    assertTrue(OrderSafetyPolicy.isEmptyOrNonJsonBody(""))
    assertTrue(OrderSafetyPolicy.isEmptyOrNonJsonBody("   "))
    assertTrue(OrderSafetyPolicy.isEmptyOrNonJsonBody("<html>challenge</html>"))
    assertFalse(OrderSafetyPolicy.isEmptyOrNonJsonBody("{\"orderId\":1}"))
    assertFalse(OrderSafetyPolicy.isEmptyOrNonJsonBody("[1]"))
    assertFalse(
      OrderSafetyPolicy.isAmbiguousEmptyResponse(
        IllegalStateException("Binance Futures API error (400/-2019): Margin is insufficient")
      )
    )
  }
}
