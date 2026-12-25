package com.example.modules.common

import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.TradeNotificationDispatcher
import com.example.ui.notifications.TradeNotificationKind
import com.example.ui.notifications.TradeNotificationText
import com.example.ui.notifications.NotifType
import com.example.ui.notifications.NotificationControlPolicy
import com.example.ui.notifications.TradeOpenSummary

/**
 * Turns a backend/direct-gateway module notification into a structured,
 * localized open/close notification (enriched from the module state that
 * arrived with it), or a classified generic alert for everything else.
 *
 * Returns true when the backend notification may be acknowledged: it was
 * posted, it is a duplicate of an already-posted event, or the user has
 * notifications switched off for the module. It returns false when posting
 * was impossible right now (e.g. OS permission missing) so the event is
 * re-delivered on a later sync instead of being silently dropped.
 */
fun postModuleNotification(
  dispatcher: TradeNotificationDispatcher,
  notification: ModuleNotificationDto,
  state: ModuleStateDto,
  notificationsEnabled: Boolean,
  fallbackLeverage: Int,
  source: String,
  destination: String
): Boolean {
  val n = notification
  val kind = TradeNotificationText.classify(n.eventType)
  val notificationEnv = n.environment.trim().uppercase()
  val eventKey = if (notificationEnv.isNotBlank()) {
    "module|${n.module}|$notificationEnv|${n.id}"
  } else {
    "module|${n.module}|${n.id}"
  }
  if (!notificationsEnabled) return true
  val notifModule = NotificationControlPolicy.classifyModule(source, n.module, n.title)
  val notifType = NotificationControlPolicy.classifyType(kind, n.eventType, n.title, n.body)

  val posted = when (kind) {
    TradeNotificationKind.OPEN -> {
      val pos = state.activePositions.firstOrNull {
        it.symbol.equals(n.symbol, ignoreCase = true) &&
          it.side.equals(n.direction, ignoreCase = true)
      }
      val entry = pos?.entryPrice?.takeIf { it > 0.0 } ?: n.entryPrice
      val qty = pos?.quantity?.takeIf { it > 0.0 }
        ?: if (entry > 0.0 && n.tradeAmountUsdt > 0.0) n.tradeAmountUsdt / entry else 0.0
      dispatcher.postOrderOpenedNotification(
        TradeOpenSummary(
          symbol = n.symbol,
          positionSide = n.direction,
          leverage = pos?.leverage?.coerceAtLeast(1) ?: fallbackLeverage.coerceAtLeast(1),
          mode = pos?.environment?.takeIf { it.isNotBlank() } ?: notificationEnv,
          source = source,
          entryPrice = entry,
          quantity = qty,
          stopLoss = pos?.stopLoss?.takeIf { it > 0.0 },
          takeProfit = pos?.takeProfit?.takeIf { it > 0.0 },
          orderId = pos?.openOrderId?.takeIf { it.isNotBlank() },
          stopLossVerified = pos?.stopLossVerified ?: false,
          takeProfitVerified = pos?.takeProfitVerified ?: false,
          eventKey = eventKey,
          openedAtMs = pos?.openedAtMs ?: n.createdAtMs,
          destination = destination
        ),
        notificationsEnabled = true,
        module = notifModule
      )
    }
    TradeNotificationKind.CLOSE -> {
      val trade = state.closedTrades
        .filter {
          it.symbol.equals(n.symbol, ignoreCase = true) &&
            it.side.equals(n.direction, ignoreCase = true)
        }
        .maxByOrNull { it.closedAtMs }
      val entry = trade?.entryPrice?.takeIf { it > 0.0 } ?: n.entryPrice
      val reason = when (n.eventType.uppercase()) {
        "STOP_LOSS", "STOP_LOSS_TRIGGERED" -> "Stop Loss Triggered"
        "TAKE_PROFIT", "TAKE_PROFIT_TRIGGERED" -> "Take Profit Triggered"
        "EXPIRED_CLOSED", "POSITION_EXPIRED" -> "Timer Expired"
        "MANUAL_CLOSED" -> "Manual Close"
        else -> trade?.exitReason?.takeIf { it.isNotBlank() } ?: "Position Closed"
      }
      dispatcher.postTradeClosedNotification(
        TradeCloseSummary(
          symbol = n.symbol,
          positionSide = n.direction,
          leverage = trade?.leverage?.coerceAtLeast(1) ?: fallbackLeverage.coerceAtLeast(1),
          mode = trade?.environment?.takeIf { it.isNotBlank() } ?: notificationEnv,
          entryPrice = entry,
          exitPrice = trade?.exitPrice?.takeIf { it > 0.0 } ?: entry,
          quantity = trade?.quantity?.takeIf { it > 0.0 }
            ?: if (entry > 0.0 && n.tradeAmountUsdt > 0.0) n.tradeAmountUsdt / entry else 0.0,
          netPnlUsdt = trade?.netRealizedPnlUsdt ?: 0.0,
          roePct = trade?.pnlPct ?: 0.0,
          totalFeesUsdt = trade?.tradingFeesUsdt ?: 0.0,
          durationMs = trade?.durationMs ?: 0L,
          closingReason = reason,
          eventKey = eventKey,
          orderId = trade?.closeOrderId?.takeIf { it.isNotBlank() },
          openedAtMs = trade?.openedAtMs ?: 0L,
          closedAtMs = trade?.closedAtMs ?: n.createdAtMs,
          destination = destination
        ),
        notificationsEnabled = true,
        module = notifModule
      )
    }
    else -> dispatcher.postGenericNotification(
      idKey = eventKey,
      title = n.title,
      body = n.body,
      notificationsEnabled = true,
      highPriority = kind == TradeNotificationKind.PROTECTION,
      kind = kind,
      destination = destination,
      symbol = n.symbol,
      environment = notificationEnv.takeIf { it.isNotBlank() },
      module = notifModule,
      type = notifType
    )
  }
  if (posted) return true
  // Suppressed by the user's notification control center (module/type off,
  // snooze, rate limit): ack it so the backend does not re-deliver forever.
  if (dispatcher.isSuppressedByUserSettings(notifModule, notifType)) return true
  // Duplicate of an event already notified through another path: ack it.
  // Otherwise posting was blocked (permission) and it must be retried later.
  return dispatcher.isEventSeen(
    listOf(eventKey, "gen|$eventKey") +
      if (notificationEnv.isNotBlank()) {
        listOf("gen|env|${TradeNotificationText.environmentTag(notificationEnv)}|$eventKey")
      } else {
        emptyList()
      }
  )
}
