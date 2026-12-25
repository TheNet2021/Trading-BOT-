package com.example

import com.example.domain.stringsFor
import com.example.ui.notifications.NotificationDeliveryPolicy
import com.example.ui.notifications.OsNotificationPermission
import com.example.ui.notifications.SeenEventStore
import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.TradeNotificationKind
import com.example.ui.notifications.TradeNotificationText
import com.example.ui.notifications.TradeOpenSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TradeNotificationUnitTest {

  private val open = TradeOpenSummary(
    symbol = "BTCUSDT",
    positionSide = "LONG",
    leverage = 5,
    mode = "MAINNET",
    source = "QUICK",
    entryPrice = 67000.0,
    quantity = 0.001,
    stopLoss = 66000.0,
    takeProfit = 69000.0,
    orderId = "12345",
    stopLossVerified = true,
    takeProfitVerified = true
  )

  private val close = TradeCloseSummary(
    symbol = "BTCUSDT",
    positionSide = "LONG",
    leverage = 5,
    mode = "MAINNET",
    entryPrice = 67000.0,
    exitPrice = 69000.0,
    quantity = 0.001,
    netPnlUsdt = 1.92,
    roePct = 14.3,
    totalFeesUsdt = 0.08,
    durationMs = 3_600_000L,
    closingReason = "Take Profit Triggered",
    orderId = "67890"
  )

  @Test
  fun `arabic is the default language and english is explicit`() {
    assertEquals("ar", TradeNotificationText.normalizeLanguage(null))
    assertEquals("ar", TradeNotificationText.normalizeLanguage(""))
    assertEquals("ar", TradeNotificationText.normalizeLanguage("ar"))
    assertEquals("ar", TradeNotificationText.normalizeLanguage("fr"))
    assertEquals("en", TradeNotificationText.normalizeLanguage("en"))
    assertEquals("en", TradeNotificationText.normalizeLanguage(" EN "))
  }

  @Test
  fun `open notification text in arabic and english`() {
    val arTitle = TradeNotificationText.openTitle(open, "ar")
    assertTrue(arTitle.contains("تم فتح صفقة"))
    assertTrue(arTitle.contains("BTCUSDT"))
    assertTrue(arTitle.contains("LONG"))
    assertTrue(arTitle.contains("5x"))
    val arBody = TradeNotificationText.openBody(open, "ar")
    assertTrue(arBody.contains("سعر الدخول"))
    assertTrue(arBody.contains("وقف الخسارة"))
    assertTrue(arBody.contains("جني الربح"))
    assertTrue(arBody.contains("تداول سريع"))

    val enTitle = TradeNotificationText.openTitle(open, "en")
    assertTrue(enTitle.contains("Trade opened"))
    assertTrue(enTitle.contains("BTCUSDT"))
    val enBody = TradeNotificationText.openBody(open, "en")
    assertTrue(enBody.contains("Entry"))
    assertTrue(enBody.contains("Stop loss"))
    assertTrue(enBody.contains("Quick Trading"))
    assertTrue(enBody.contains("Order ID: 12345"))
  }

  @Test
  fun `close notification text carries pnl and localized reason`() {
    val arTitle = TradeNotificationText.closeTitle(close, "ar")
    assertTrue(arTitle.contains("تم إغلاق صفقة"))
    assertTrue(arTitle.contains("+1.92 USDT"))
    val arBody = TradeNotificationText.closeBody(close, "ar")
    assertTrue(arBody.contains("صافي الربح/الخسارة +1.92 USDT"))
    assertTrue(arBody.contains("الهدف الوقائي"))
    assertTrue(arBody.contains("حد أقصى"))
    assertTrue(arBody.contains("ساعة"))

    val enTitle = TradeNotificationText.closeTitle(close, "en")
    assertTrue(enTitle.contains("Trade closed"))
    assertTrue(enTitle.contains("+1.92 USDT"))
    val enBody = TradeNotificationText.closeBody(close, "en")
    assertTrue(enBody.contains("Net PnL +1.92 USDT"))
    assertTrue(enBody.contains("protective target"))
    assertTrue(enBody.contains("duration is a maximum"))

    val loss = close.copy(netPnlUsdt = -0.50, closingReason = "Stop Loss Triggered")
    assertTrue(TradeNotificationText.closeTitle(loss, "ar").contains("-0.50 USDT"))
    assertTrue(TradeNotificationText.closeBody(loss, "ar").contains("تفعيل وقف الخسارة"))
  }

  @Test
  fun `partial close and addition are labelled distinctly`() {
    val partial = close.copy(isPartial = true, quantity = 0.0004)
    assertTrue(TradeNotificationText.closeTitle(partial, "ar").contains("إغلاق جزئي"))
    assertTrue(TradeNotificationText.closeTitle(partial, "en").contains("Partial close"))
    val addition = open.copy(isAddition = true, quantity = 0.0005)
    assertTrue(TradeNotificationText.openTitle(addition, "en").contains("Position increased"))
  }

  @Test
  fun `event classification covers worker module and micro vocabularies`() {
    assertEquals(TradeNotificationKind.OPEN, TradeNotificationText.classify("ORDER_OPENED"))
    assertEquals(TradeNotificationKind.OPEN, TradeNotificationText.classify("BUY_CONFIRMED"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify("MANUAL_CLOSED"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify("EXPIRED_CLOSED"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify("STOP_LOSS"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify("TAKE_PROFIT_TRIGGERED"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify("POSITION_EXPIRED"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify("SL_TRIGGERED"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify("TP_TRIGGERED"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify("TRADE_CLOSED"))
    assertEquals(TradeNotificationKind.PROTECTION, TradeNotificationText.classify("PROTECTION_FAILED"))
    assertEquals(TradeNotificationKind.PROTECTION, TradeNotificationText.classify(null, "KEEP_TRACKING"))
    assertEquals(TradeNotificationKind.CLOSE, TradeNotificationText.classify(null, "TRADE_CLOSE"))
    assertEquals(
      TradeNotificationKind.OPEN,
      TradeNotificationText.classify(null, "ORDER", "Autonomous MAINNET LONG 5x: BTCUSDT")
    )
    assertEquals(
      TradeNotificationKind.GENERAL,
      TradeNotificationText.classify(null, "ORDER", "INSUFFICIENT BALANCE — TRADE SKIPPED")
    )
    assertEquals(TradeNotificationKind.GENERAL, TradeNotificationText.classify("ORDER_FAILED"))
    assertEquals(TradeNotificationKind.GENERAL, TradeNotificationText.classify("OPPORTUNITY"))
    assertEquals(TradeNotificationKind.GENERAL, TradeNotificationText.classify(null, null, null))
  }

  @Test
  fun `dedupe posts same event once but open and close both post`() {
    var blob = ""
    val store = SeenEventStore(load = { blob }, save = { blob = it })
    val now = 1_700_000_000_000L

    val openKeys = TradeNotificationText.openEventKeys(open)
    assertTrue(store.tryMark(openKeys, now))
    // Same event re-delivered (backend sync / process restart): suppressed.
    assertFalse(store.tryMark(openKeys, now + 1000L))
    // A fresh store over the same persisted blob still suppresses it.
    val restarted = SeenEventStore(load = { blob }, save = { blob = it })
    assertFalse(restarted.tryMark(openKeys, now + 2000L))
    assertTrue(restarted.isSeen(openKeys, now + 2000L))

    // Closing the same position is a different event: must post.
    val closeKeys = TradeNotificationText.closeEventKeys(close)
    assertTrue(restarted.tryMark(closeKeys, now + 3000L))
    assertFalse(restarted.tryMark(closeKeys, now + 4000L))
  }

  @Test
  fun `dedupe cross-source fingerprint and partial close distinction`() {
    var blob = ""
    val store = SeenEventStore(load = { blob }, save = { blob = it })
    val now = 1_700_000_000_000L

    // Local execution announces the open with its order id...
    assertTrue(store.tryMark(TradeNotificationText.openEventKeys(open), now))
    // ...then reconciliation discovers the same position without an order
    // id: same fingerprint, so no second notification.
    val discovered = open.copy(orderId = null, source = "EXCHANGE")
    assertFalse(store.tryMark(TradeNotificationText.openEventKeys(discovered), now + 1000L))

    // A partial close, then the remaining full close: different quantities,
    // both must notify.
    val partial = close.copy(quantity = 0.0004, orderId = "p1", isPartial = true)
    val remainder = close.copy(quantity = 0.0006, orderId = "p2")
    assertTrue(store.tryMark(TradeNotificationText.closeEventKeys(partial), now + 2000L))
    assertTrue(store.tryMark(TradeNotificationText.closeEventKeys(remainder), now + 3000L))
    // But re-delivery of the same partial close is suppressed.
    assertFalse(store.tryMark(TradeNotificationText.closeEventKeys(partial), now + 4000L))
  }

  @Test
  fun `dedupe entries expire and registry is capped`() {
    var blob = ""
    val store = SeenEventStore(load = { blob }, save = { blob = it })
    val now = 1_700_000_000_000L
    assertTrue(store.tryMark(listOf("evt|old"), now))
    val afterRetention = now + SeenEventStore.RETENTION_MS + 1L
    assertFalse(store.isSeen(listOf("evt|old"), afterRetention))
    assertTrue(store.tryMark(listOf("evt|old"), afterRetention))

    for (i in 0 until SeenEventStore.MAX_ENTRIES + 50) {
      store.tryMark(listOf("evt|$i"), afterRetention + i)
    }
    val lines = blob.lineSequence().filter { it.isNotBlank() }.count()
    assertTrue(lines <= SeenEventStore.MAX_ENTRIES)
  }

  @Test
  fun `os permission decision gates phone notifications`() {
    // Android 13+ without runtime permission: blocked even if the
    // in-app toggle is on (the reported Demo-trade failure mode).
    assertEquals(
      OsNotificationPermission.DENIED,
      NotificationDeliveryPolicy.resolve(33, runtimePermissionGranted = false, systemNotificationsEnabled = true)
    )
    assertFalse(NotificationDeliveryPolicy.canPost(OsNotificationPermission.DENIED, appNotificationsEnabled = true))
    // Granted runtime permission but notifications off in system settings.
    assertEquals(
      OsNotificationPermission.DISABLED_IN_SETTINGS,
      NotificationDeliveryPolicy.resolve(34, runtimePermissionGranted = true, systemNotificationsEnabled = false)
    )
    // Pre-13 devices have no runtime permission to deny.
    assertEquals(
      OsNotificationPermission.GRANTED,
      NotificationDeliveryPolicy.resolve(32, runtimePermissionGranted = false, systemNotificationsEnabled = true)
    )
    assertTrue(NotificationDeliveryPolicy.canPost(OsNotificationPermission.GRANTED, appNotificationsEnabled = true))
    assertFalse(NotificationDeliveryPolicy.canPost(OsNotificationPermission.GRANTED, appNotificationsEnabled = false))
  }

  @Test
  fun `unmark rolls back dedupe so a blocked event can notify later`() {
    var blob = ""
    val store = SeenEventStore(load = { blob }, save = { blob = it })
    val now = 1_700_000_000_000L
    val keys = TradeNotificationText.openEventKeys(open)
    assertTrue(store.tryMark(keys, now))
    store.unmark(keys, now + 1000L)
    assertFalse(store.isSeen(keys, now + 2000L))
    // First real delivery after permission is granted still posts once.
    assertTrue(store.tryMark(keys, now + 3000L))
    assertFalse(store.tryMark(keys, now + 4000L))
  }

  @Test
  fun `revoke and test notification strings exist in both languages`() {
    val ar = stringsFor("ar")
    val en = stringsFor("en")
    assertTrue(ar.revokeKeysLabel.contains("Revoke"))
    assertEquals("Revoke keys", en.revokeKeysLabel)
    assertTrue(ar.sendTestNotificationLabel.isNotBlank())
    assertTrue(en.sendTestNotificationLabel.isNotBlank())
    assertTrue(ar.notificationPermissionDeniedLabel.isNotBlank())
    assertTrue(en.notificationPermissionDeniedLabel.isNotBlank())
    assertTrue(ar.testNotificationTitle.isNotBlank())
    assertTrue(en.testNotificationTitle.isNotBlank())
  }

  @Test
  fun `channel names follow language`() {
    assertEquals("فتح الصفقات", TradeNotificationText.channelName(TradeNotificationKind.OPEN, "ar"))
    assertEquals("إغلاق الصفقات", TradeNotificationText.channelName(TradeNotificationKind.CLOSE, "ar"))
    assertEquals("Trade opened", TradeNotificationText.channelName(TradeNotificationKind.OPEN, "en"))
    assertEquals("Trade closed", TradeNotificationText.channelName(TradeNotificationKind.CLOSE, "en"))
  }

  @Test
  fun `dedupe survives restart via persisted blob and canonical id is stable`() {
    var blob = ""
    val now = 1_700_000_000_000L
    val directKeys = TradeNotificationText.closeEventKeys(close)
    val beforeRestart = SeenEventStore(load = { blob }, save = { blob = it })
    assertTrue(beforeRestart.tryMark(directKeys, now))
    assertTrue(blob.isNotBlank())
    // Simulate process death + relaunch: brand-new store over same persisted blob.
    val afterRestart = SeenEventStore(load = { blob }, save = { blob = it })
    assertFalse(afterRestart.tryMark(directKeys, now + 60_000L))
    // Sync path aliases (module event key + same fingerprint) also suppressed.
    val syncKeys = listOf("module|QUICK|MAINNET|evt1") + directKeys
    assertFalse(afterRestart.tryMark(syncKeys, now + 120_000L))
    // Same Android notification id regardless of alias order/source.
    assertEquals(
      TradeNotificationText.notificationIdFor(directKeys, TradeNotificationKind.CLOSE),
      TradeNotificationText.notificationIdFor(syncKeys.reversed(), TradeNotificationKind.CLOSE)
    )
    // A later successful close of a different order still notifies.
    val other = close.copy(orderId = "99999", quantity = 0.002)
    assertTrue(afterRestart.tryMark(TradeNotificationText.closeEventKeys(other), now + 180_000L))
  }

  @Test
  fun `close liquidity and revoke strings exist in both languages`() {
    val ar = stringsFor("ar"); val en = stringsFor("en")
    assertTrue(ar.closeLiquidityPendingBody.contains("{code}"))
    assertTrue(en.closeLiquidityPendingBody.contains("{code}"))
    assertTrue(ar.revokeOpenPositionWarning.isNotBlank())
    assertTrue(en.revokeOpenPositionWarning.contains("remain on Binance"))
    assertTrue(ar.revokeSuccessLabel.contains("{env}"))
    assertTrue(en.revokeFailedLabel.contains("{env}"))
  }
}
