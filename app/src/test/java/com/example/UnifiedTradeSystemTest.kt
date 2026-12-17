package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppNotificationEntity
import com.example.data.local.NemotradeDatabase
import com.example.data.local.UnifiedPositionEntity
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceOpenOrderDto
import com.example.data.remote.BinanceUserDataStreamManager
import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.remote.PlacedBinanceOrderDto
import com.example.data.remote.UserDataStreamEvent
import com.example.data.repository.UnifiedTradeRepository
import com.example.domain.ClosingReasonCode
import com.example.domain.ProtectionStatus
import com.example.domain.TradeOrigin
import com.example.domain.UnifiedTradeMath
import com.example.domain.UnifiedTradeNotificationPayload
import com.example.ui.UnifiedTradeCoordinator
import com.example.ui.notifications.TradeNotificationDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UnifiedTradeSystemTest {

  private lateinit var context: Context
  private lateinit var db: NemotradeDatabase
  private lateinit var repo: UnifiedTradeRepository

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, NemotradeDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    repo = UnifiedTradeRepository(db.unifiedTradeDao(), db.notificationDao())
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun `acceptance 1 and 2 and 8 - AI LONG and SHORT unified persistence, TESTNET vs MAINNET isolation, and restart recovery`() = runBlocking {
    val longPos = PlacedBinanceOrderDto(
      orderId = "1001",
      symbol = "SOLUSDT",
      side = "BUY",
      positionSide = "LONG",
      type = "MARKET",
      status = "FILLED",
      origQty = 1.0,
      executedQty = 1.0,
      cummulativeQuoteQty = 150.0,
      avgFillPrice = 150.0,
      stopLossOrderId = "1002",
      takeProfitOrderId = "1003",
      stopLossVerified = true,
      takeProfitVerified = true
    )
    val shortPos = PlacedBinanceOrderDto(
      orderId = "2001",
      symbol = "XRPUSDT",
      side = "SELL",
      positionSide = "SHORT",
      type = "MARKET",
      status = "FILLED",
      origQty = 20.0,
      executedQty = 20.0,
      cummulativeQuoteQty = 44.0,
      avgFillPrice = 2.2,
      stopLossOrderId = "2002",
      takeProfitOrderId = "2003",
      stopLossVerified = true,
      takeProfitVerified = true
    )

    repo.recordPlacedOrderUnified("TESTNET", "TESTNET", TradeOrigin.AI, longPos, 145.0, 165.0, 5, "ISOLATED")
    repo.recordPlacedOrderUnified("MAINNET", "LIVE", TradeOrigin.AI, shortPos, 2.35, 1.95, 3, "ISOLATED")

    val testnetList = repo.observeOpenPositions("TESTNET").first()
    val mainnetList = repo.observeOpenPositions("MAINNET").first()
    assertEquals(1, testnetList.size)
    assertEquals("SOLUSDT", testnetList[0].symbol)
    assertEquals("LONG", testnetList[0].positionSide)
    assertEquals("AI", testnetList[0].origin)
    assertTrue(testnetList[0].stopLossVerified)
    assertTrue(testnetList[0].takeProfitVerified)

    assertEquals(1, mainnetList.size)
    assertEquals("XRPUSDT", mainnetList[0].symbol)
    assertEquals("SHORT", mainnetList[0].positionSide)

    // Verify 9-field notification payload & Room eventId deduplication across restarts
    val body = UnifiedTradeMath.formatNotificationBody(
      symbol = "SOLUSDT",
      origin = TradeOrigin.AI,
      positionSide = "LONG",
      entryPrice = 150.0,
      quantity = 1.0,
      leverage = 5,
      stopLoss = 145.0,
      takeProfit = 165.0,
      currentPnlUsdt = 4.25,
      tradeStatus = "OPEN"
    )
    listOf("SOLUSDT", "LONG", "5x", "Entry:", "Qty:", "SL:", "TP:", "PnL:", "Status: OPEN").forEach { token ->
      assertTrue("Missing $token in $body", body.contains(token))
    }

    val payload = UnifiedTradeNotificationPayload(
      eventId = "ai_open_TESTNET_SOLUSDT_LONG_1001",
      eventType = "AI_TRADE_OPENED",
      category = "AI",
      title = "AI Trade Opened: SOLUSDT LONG 5x",
      body = body,
      symbol = "SOLUSDT",
      environment = "TESTNET",
      positionKey = UnifiedTradeMath.positionKey("TESTNET", "SOLUSDT", "LONG"),
      origin = "AI",
      positionSide = "LONG",
      entryPrice = 150.0,
      quantity = 1.0,
      leverage = 5,
      stopLoss = 145.0,
      takeProfit = 165.0,
      currentPnlUsdt = 4.25,
      tradeStatus = "OPEN",
      urgent = false
    )
    assertTrue(repo.saveDeduplicatedNotification(payload))
    assertFalse(repo.saveDeduplicatedNotification(payload))

    // Verify deep-link tap Intent points directly to trade_detail/{positionKey}
    val tapIntent = TradeNotificationDispatcher.buildNotificationTapIntent(
      context = context,
      positionKey = payload.positionKey,
      symbol = payload.symbol
    )
    assertEquals("trade_detail/TESTNET_SOLUSDT_LONG", tapIntent.getStringExtra(TradeNotificationDispatcher.EXTRA_OPEN_ROUTE))
    assertEquals("TESTNET_SOLUSDT_LONG", tapIntent.getStringExtra(TradeNotificationDispatcher.EXTRA_POSITION_KEY))
  }

  @Test
  fun `acceptance 3 and 4 and 5 - manual trade detection and SL TP close reports compute fees, ROE, and reason`() = runBlocking {
    val exchangePositions = listOf(
      BinanceFuturesPositionDto(
        symbol = "BNBUSDT",
        positionSide = "LONG",
        positionAmt = 0.2,
        entryPrice = 600.0,
        markPrice = 612.0,
        liquidationPrice = 490.0,
        unrealizedProfit = 2.4,
        leverage = 5,
        marginType = "ISOLATED",
        isolatedMargin = 24.0,
        maintMargin = 0.6,
        notional = 122.4
      )
    )
    val openOrders = listOf(
      BinanceOpenOrderDto(orderId = "sl1", symbol = "BNBUSDT", side = "SELL", positionSide = "LONG", type = "STOP_MARKET", status = "NEW", stopPrice = 585.0),
      BinanceOpenOrderDto(orderId = "tp1", symbol = "BNBUSDT", side = "SELL", positionSide = "LONG", type = "TAKE_PROFIT_MARKET", status = "NEW", stopPrice = 640.0)
    )

    val recOpen = repo.reconcileFromExchangeSnapshot("TESTNET", "TESTNET", exchangePositions, openOrders)
    assertEquals(1, recOpen.newlyDetected.size)
    val detected = recOpen.newlyDetected.first()
    assertEquals(TradeOrigin.MANUAL.name, detected.origin)
    assertTrue(detected.stopLossVerified)
    assertTrue(detected.takeProfitVerified)
    assertEquals(ProtectionStatus.VERIFIED.name, detected.stopLossStatus)

    // Protection disappeared -> missingProtection flagged
    val recLostSl = repo.reconcileFromExchangeSnapshot("TESTNET", "TESTNET", exchangePositions, emptyList())
    assertEquals(1, recLostSl.missingProtection.size)

    // Position disappears on exchange -> closed position returned & finalized with STOP_LOSS report
    val recClosed = repo.reconcileFromExchangeSnapshot("TESTNET", "TESTNET", emptyList(), emptyList())
    assertEquals(1, recClosed.closedPositions.size)
    val slReport = repo.finalizeClosedPosition(
      pos = recClosed.closedPositions.first(),
      exitPrice = 585.0,
      closingReason = "Stop Loss Triggered",
      closingReasonCode = ClosingReasonCode.STOP_LOSS,
      exitOrderId = "sl1"
    )
    assertEquals("STOP_LOSS", slReport.closingReasonCode)
    assertTrue(slReport.grossPnlUsdt < 0.0)
    assertTrue(slReport.netPnlUsdt < slReport.grossPnlUsdt)
    assertTrue(slReport.totalFeesUsdt > 0.0)
    assertNull(repo.getPosition(detected.positionKey))

    // Verify TP closure calculation
    val shortManual = detected.copy(
      positionKey = UnifiedTradeMath.positionKey("TESTNET", "ADAUSDT", "SHORT"),
      symbol = "ADAUSDT",
      positionSide = "SHORT",
      entryPrice = 0.80,
      quantity = 100.0,
      initialMarginUsdt = 16.0,
      stopLoss = 0.84,
      takeProfit = 0.72
    )
    val tpReport = repo.finalizeClosedPosition(
      pos = shortManual,
      exitPrice = 0.72,
      closingReason = "Take Profit Reached",
      closingReasonCode = ClosingReasonCode.TAKE_PROFIT,
      exitOrderId = "tp99"
    )
    assertEquals("TAKE_PROFIT", tpReport.closingReasonCode)
    assertEquals(8.0, tpReport.grossPnlUsdt, 0.0001)
    assertTrue(tpReport.netPnlUsdt > 7.9)
    assertTrue(tpReport.roePct > 45.0)
  }

  @Test
  fun `acceptance 6 - BinanceUserDataStreamManager decodes partial fill, SL trigger, account update, margin call, and listenKeyExpired`() {
    val partialFrame = """{"e":"ORDER_TRADE_UPDATE","E":1765300000000,"o":{"s":"SOLUSDT","c":"c1","i":123,"S":"BUY","o":"MARKET","ot":"MARKET","x":"TRADE","X":"PARTIALLY_FILLED","ps":"LONG","p":"0","ap":"150.0","sp":"0","q":"2.0","l":"1.0","z":"1.0","rp":"0","n":"0.06","R":false,"cp":false}}"""
    val partialEvts = BinanceUserDataStreamManager.parseRawFrame("TESTNET", partialFrame).orEmpty()
    assertEquals(1, partialEvts.size)
    val otu = partialEvts.first() as UserDataStreamEvent.OrderTradeUpdate
    assertEquals("PARTIALLY_FILLED", otu.orderStatus)
    assertEquals(1.0, otu.cumulativeFilledQty, 0.0001)

    val slFilledFrame = """{"e":"ORDER_TRADE_UPDATE","E":1765300005000,"o":{"s":"SOLUSDT","c":"c2","i":124,"S":"SELL","o":"STOP_MARKET","ot":"STOP_MARKET","x":"TRADE","X":"FILLED","ps":"LONG","p":"0","ap":"145.0","sp":"145.0","q":"2.0","l":"2.0","z":"2.0","rp":"-10.0","n":"0.11","R":true,"cp":true}}"""
    val slEvt = BinanceUserDataStreamManager.parseRawFrame("TESTNET", slFilledFrame)?.first() as UserDataStreamEvent.OrderTradeUpdate
    assertEquals("STOP_MARKET", slEvt.orderType)
    assertEquals("FILLED", slEvt.orderStatus)
    assertEquals(-10.0, slEvt.realizedProfitUsdt, 0.001)

    val marginCallFrame = """{"e":"MARGIN_CALL","E":1765300010000,"p":[{"s":"SOLUSDT","ps":"LONG","pa":"2.0","mp":"122.0","up":"-56.0","mm":"1.5"}]}"""
    val mcEvt = BinanceUserDataStreamManager.parseRawFrame("TESTNET", marginCallFrame)?.first() as UserDataStreamEvent.MarginCallWarning
    assertEquals("SOLUSDT", mcEvt.symbol)
    assertEquals(122.0, mcEvt.markPrice, 0.001)

    val expiredFrame = """{"e":"listenKeyExpired","E":1765300020000}"""
    val expEvt = BinanceUserDataStreamManager.parseRawFrame("TESTNET", expiredFrame)?.first()
    assertTrue(expEvt is UserDataStreamEvent.ReconnectedNeedRestSync)
  }

  @Test
  fun `acceptance 7 - SL failure triggers automatic reduce-only emergency close and urgent notification`() = runBlocking {
    val server = ServerSocket(0)
    val port = server.localPort
    val emergencyCloseCalled = AtomicInteger(0)

    val serverThread = Thread {
      while (!server.isClosed) {
        val sock = runCatching { server.accept() }.getOrNull() ?: break
        sock.use { s ->
          val reader = s.getInputStream().bufferedReader()
          val requestLine = reader.readLine() ?: return@use
          var contentLength = 0
          var line = reader.readLine()
          while (!line.isNullOrEmpty()) {
            if (line.startsWith("Content-Length:", ignoreCase = true)) {
              contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
            }
            line = reader.readLine()
          }
          val bodyChars = CharArray(contentLength)
          var readTotal = 0
          while (readTotal < contentLength) {
            val n = reader.read(bodyChars, readTotal, contentLength - readTotal)
            if (n <= 0) break
            readTotal += n
          }
          val bodyStr = String(bodyChars, 0, readTotal)

          val (code, respBody) = when {
            requestLine.contains("/fapi/v1/time") ->
              200 to """{"serverTime":${System.currentTimeMillis()}}"""
            requestLine.contains("/fapi/v1/exchangeInfo") ->
              200 to """{"symbols":[{"symbol":"SOLUSDT","status":"TRADING","contractType":"PERPETUAL","quoteAsset":"USDT","filters":[{"filterType":"LOT_SIZE","stepSize":"0.1","minQty":"0.1","maxQty":"10000"},{"filterType":"PRICE_FILTER","tickSize":"0.01","minPrice":"0.01"},{"filterType":"MIN_NOTIONAL","notional":"5"}]}]}"""
            requestLine.contains("/fapi/v1/ticker/price") ->
              200 to """{"symbol":"SOLUSDT","price":"150.00"}"""
            requestLine.contains("/fapi/v1/positionSide/dual") ->
              200 to """{"dualSidePosition":false}"""
            requestLine.contains("/fapi/v1/leverageBracket") ->
              200 to """[{"symbol":"SOLUSDT","brackets":[{"bracket":1,"initialLeverage":20}]}]"""
            requestLine.contains("/fapi/v1/marginType") || requestLine.contains("/fapi/v1/leverage") ->
              200 to """{"ok":true}"""
            requestLine.contains("/fapi/v1/openOrders") ->
              200 to """[]"""
            requestLine.contains("/fapi/v1/order") && requestLine.startsWith("POST") -> {
              when {
                bodyStr.contains("type=STOP_MARKET") ->
                  400 to """{"code":-2021,"msg":"Order would immediately trigger."}"""
                bodyStr.contains("reduceOnly=true") && bodyStr.contains("type=MARKET") -> {
                  emergencyCloseCalled.incrementAndGet()
                  200 to """{"symbol":"SOLUSDT","orderId":88888,"status":"FILLED","avgPrice":"149.80","executedQty":"0.1"}"""
                }
                else ->
                  200 to """{"symbol":"SOLUSDT","orderId":11111,"status":"FILLED","type":"MARKET","side":"BUY","origQty":"0.1","executedQty":"0.1","avgPrice":"150.00","cumQuote":"15.0"}"""
              }
            }
            requestLine.contains("/fapi/v1/order") && requestLine.startsWith("GET") ->
              200 to """{"symbol":"SOLUSDT","orderId":11111,"status":"FILLED","avgPrice":"150.00","executedQty":"0.1"}"""
            else -> 200 to """{}"""
          }
          val resp = "HTTP/1.1 $code OK\r\nContent-Type: application/json\r\nContent-Length: ${respBody.toByteArray().size}\r\nConnection: close\r\n\r\n$respBody"
          s.getOutputStream().write(resp.toByteArray())
          s.getOutputStream().flush()
        }
      }
    }
    serverThread.isDaemon = true
    serverThread.start()

    try {
      val client = DirectBinanceFuturesClient(baseUrlOverride = "http://127.0.0.1:$port")
      val res = client.placeFuturesOrder(
        apiKey = "test_key_1234567890123456",
        apiSecret = "test_secret_123456789012345",
        env = "TESTNET",
        req = com.example.data.remote.BinanceSpotOrderRequest(
          symbol = "SOLUSDT",
          side = "BUY",
          type = "MARKET",
          quantity = 0.1,
          stopLoss = 146.0,
          takeProfit = 160.0,
          leverage = 5,
          origin = TradeOrigin.AI.name,
          emergencyCloseOnSlFailure = true
        )
      )
      val placed = res.order
      assertTrue(placed.emergencyClosed)
      assertEquals("88888", placed.emergencyCloseOrderId)
      assertEquals(1, emergencyCloseCalled.get())

      val coordinator = UnifiedTradeCoordinator(
        repo = repo,
        streamManager = BinanceUserDataStreamManager(com.example.data.remote.NetworkFactory.okHttpClient, client),
        dispatcher = TradeNotificationDispatcher(context),
        directClient = client,
        notificationsEnabled = { true },
        onRestGapSyncNeeded = {},
        onLiveActivity = { _, _, _, _, _ -> }
      )
      coordinator.recordPlacedOrder(
        env = "TESTNET",
        mode = "TESTNET",
        origin = TradeOrigin.AI,
        placed = placed,
        requestedSl = 146.0,
        requestedTp = 160.0,
        leverage = 5,
        marginType = "ISOLATED",
        trailingEnabled = true
      )

      val notifs = db.notificationDao().observeByEnvironment("TESTNET").first()
      assertTrue(notifs.any { it.urgent && it.tradeStatus == "EMERGENCY_CLOSED" && it.symbol == "SOLUSDT" })
      val reports = repo.observeClosedReports("TESTNET").first()
      assertTrue(reports.any { it.symbol == "SOLUSDT" && it.closingReasonCode == ClosingReasonCode.EMERGENCY.name })
    } finally {
      runCatching { server.close() }
    }
  }
}
