package com.example

import com.example.data.model.SpotPosition
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.ui.notifications.NotifModule
import com.example.ui.notifications.NotifSuppressReason
import com.example.ui.notifications.NotifType
import com.example.ui.notifications.NotificationControlPolicy
import com.example.ui.notifications.NotificationControlSettings
import com.example.ui.notifications.TradeNotificationKind
import com.example.ui.screens.trade.TerminalPositionsPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class NotificationControlUnitTest {

  private val now = 1_800_000_000_000L

  @Test
  fun defaults_openAndCloseAlwaysNotify() {
    val s = NotificationControlSettings()
    assertTrue(NotificationControlPolicy.mayPost(s, NotifModule.SIGNAL, NotifType.OPEN, now))
    assertTrue(NotificationControlPolicy.mayPost(s, NotifModule.SIGNAL, NotifType.CLOSE, now))
    // Even right after another alert, open/close are never rate-limited.
    assertTrue(
      NotificationControlPolicy.mayPost(s, NotifModule.QUICK, NotifType.CLOSE, now, now - 1_000L)
    )
  }

  @Test
  fun stoppingSignal_doesNotTouchQuick() {
    val s = NotificationControlSettings(
      moduleEnabled = mapOf(NotifModule.SIGNAL to false)
    )
    assertEquals(
      NotifSuppressReason.MODULE_OFF,
      NotificationControlPolicy.suppressReason(s, NotifModule.SIGNAL, NotifType.OPPORTUNITY, now)
    )
    assertEquals(
      NotifSuppressReason.MODULE_OFF,
      NotificationControlPolicy.suppressReason(s, NotifModule.SIGNAL, NotifType.ERROR, now)
    )
    assertNull(
      NotificationControlPolicy.suppressReason(s, NotifModule.QUICK, NotifType.OPPORTUNITY, now)
    )
    assertNull(
      NotificationControlPolicy.suppressReason(s, NotifModule.QUICK, NotifType.OPEN, now)
    )
  }

  @Test
  fun typeSwitch_andMasterSwitch() {
    val noErrors = NotificationControlSettings(
      typeEnabled = mapOf(NotifType.ERROR to false)
    )
    assertEquals(
      NotifSuppressReason.TYPE_OFF,
      NotificationControlPolicy.suppressReason(noErrors, NotifModule.QUICK, NotifType.ERROR, now)
    )
    assertNull(
      NotificationControlPolicy.suppressReason(noErrors, NotifModule.QUICK, NotifType.OPEN, now)
    )
    val masterOff = NotificationControlSettings(masterEnabled = false)
    assertEquals(
      NotifSuppressReason.MASTER_OFF,
      NotificationControlPolicy.suppressReason(masterOff, NotifModule.MANUAL, NotifType.OPEN, now)
    )
  }

  @Test
  fun snooze_expiresAndUntilReEnabled() {
    val hour = NotificationControlSettings(snoozeUntilMs = now + 3_600_000L)
    assertEquals(
      NotifSuppressReason.SNOOZED,
      NotificationControlPolicy.suppressReason(hour, NotifModule.SIGNAL, NotifType.OPEN, now)
    )
    // After the hour passes, notifications flow again without user action.
    assertNull(
      NotificationControlPolicy.suppressReason(
        hour, NotifModule.SIGNAL, NotifType.OPEN, now + 3_600_001L
      )
    )
    val untilOn = NotificationControlSettings(snoozeUntilMs = Long.MAX_VALUE)
    assertTrue(untilOn.isSnoozed(now + 86_400_000L * 365))
    assertFalse(NotificationControlSettings(snoozeUntilMs = 0L).isSnoozed(now))
  }

  @Test
  fun snoozeUntilTomorrow_isNextMidnight() {
    val tz = TimeZone.getTimeZone("Africa/Tunis")
    val end = NotificationControlPolicy.snoozeUntilTomorrowMs(now, tz)
    assertTrue(end > now)
    assertTrue(end - now <= 25L * 3_600_000L)
    val cal = java.util.Calendar.getInstance(tz).apply { timeInMillis = end }
    assertEquals(0, cal.get(java.util.Calendar.HOUR_OF_DAY))
    assertEquals(0, cal.get(java.util.Calendar.MINUTE))
  }

  @Test
  fun rateLimit_opportunityAndErrorPerModule() {
    val s = NotificationControlSettings(
      opportunityMinIntervalMin = 30,
      errorMinIntervalMin = 15
    )
    // 10 minutes after the last Signal opportunity: suppressed.
    assertEquals(
      NotifSuppressReason.RATE_LIMITED,
      NotificationControlPolicy.suppressReason(
        s, NotifModule.SIGNAL, NotifType.OPPORTUNITY, now, now - 10 * 60_000L
      )
    )
    // 31 minutes after: allowed again.
    assertNull(
      NotificationControlPolicy.suppressReason(
        s, NotifModule.SIGNAL, NotifType.OPPORTUNITY, now, now - 31 * 60_000L
      )
    )
    // Error limit is separate and shorter.
    assertEquals(
      NotifSuppressReason.RATE_LIMITED,
      NotificationControlPolicy.suppressReason(
        s, NotifModule.SIGNAL, NotifType.ERROR, now, now - 5 * 60_000L
      )
    )
    assertNull(
      NotificationControlPolicy.suppressReason(
        s, NotifModule.SIGNAL, NotifType.ERROR, now, now - 16 * 60_000L
      )
    )
    // Limit disabled (0) never suppresses.
    val off = s.copy(opportunityMinIntervalMin = 0)
    assertNull(
      NotificationControlPolicy.suppressReason(
        off, NotifModule.SIGNAL, NotifType.OPPORTUNITY, now, now - 1_000L
      )
    )
  }

  @Test
  fun classification_moduleAndType() {
    assertEquals(
      NotifModule.SIGNAL,
      NotificationControlPolicy.classifyModule("AI Signal Trading • LONG Opportunity BTCUSDT")
    )
    assertEquals(
      NotifModule.QUICK,
      NotificationControlPolicy.classifyModule("quick_opp_TESTNET_ETHUSDT")
    )
    assertEquals(
      NotifModule.MICRO,
      NotificationControlPolicy.classifyModule("Micro Growth • Scanner Error")
    )
    assertEquals(
      NotifModule.MANUAL,
      NotificationControlPolicy.classifyModule("MANUAL")
    )
    assertEquals(
      NotifType.OPPORTUNITY,
      NotificationControlPolicy.classifyType(
        TradeNotificationKind.GENERAL, "sig_opp_BTCUSDT_15m_1"
      )
    )
    assertEquals(
      NotifType.ERROR,
      NotificationControlPolicy.classifyType(
        TradeNotificationKind.GENERAL, "AI Signal Trading • BTCUSDT trade rejected"
      )
    )
    assertEquals(
      NotifType.OPEN,
      NotificationControlPolicy.classifyType(TradeNotificationKind.OPEN, "anything")
    )
    assertEquals(
      NotifType.PROTECTION,
      NotificationControlPolicy.classifyType(TradeNotificationKind.PROTECTION, "anything")
    )
  }

  @Test
  fun terminal_livePositionShowsEvenWithEmptyLedger() {
    val live = listOf(
      BinanceFuturesPositionDto(
        symbol = "CATIUSDT", positionSide = "LONG", positionAmt = 140.48,
        entryPrice = 0.042, markPrice = 0.043, leverage = 5, environment = "TESTNET"
      ),
      BinanceFuturesPositionDto(symbol = "ETHUSDT", positionAmt = 0.0, environment = "TESTNET")
    )
    assertEquals(1, TerminalPositionsPolicy.liveOpen(live).size)
    assertEquals(1, TerminalPositionsPolicy.totalOpenCount(emptyList(), live))
    assertEquals("TESTNET", TerminalPositionsPolicy.environmentBadge("testnet"))
    assertEquals("UNKNOWN", TerminalPositionsPolicy.environmentBadge(""))
  }

  @Test
  fun terminal_ledgerNotDuplicatedWhenLiveExists_paperAlwaysShown() {
    val live = listOf(
      BinanceFuturesPositionDto(
        symbol = "INITUSDT", positionSide = "LONG", positionAmt = 123.0,
        environment = "TESTNET"
      )
    )
    val ledger = listOf(
      SpotPosition(
        id = "1", symbol = "INITUSDT", mode = "TESTNET",
        positionSide = "LONG", status = "OPEN"
      ),
      SpotPosition(
        id = "2", symbol = "BTCUSDT", mode = "PAPER",
        positionSide = "LONG", status = "OPEN"
      ),
      SpotPosition(
        id = "3", symbol = "SOLUSDT", mode = "PAPER",
        positionSide = "LONG", status = "CLOSED"
      )
    )
    val shown = TerminalPositionsPolicy.ledgerToShow(ledger, live)
    assertEquals(listOf("2"), shown.map { it.id })
    assertEquals(2, TerminalPositionsPolicy.totalOpenCount(ledger, live))
  }
}
