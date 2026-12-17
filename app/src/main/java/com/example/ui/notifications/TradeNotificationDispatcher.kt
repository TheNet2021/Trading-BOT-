package com.example.ui.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.domain.UnifiedTradeNotificationPayload
import com.example.domain.formatCryptoPrice
import java.util.Collections
import java.util.LinkedHashMap
import kotlin.math.abs

data class TradeCloseSummary(
  val symbol: String,
  val positionSide: String,
  val leverage: Int,
  val mode: String,
  val entryPrice: Double,
  val exitPrice: Double,
  val quantity: Double,
  val netPnlUsdt: Double,
  val roePct: Double,
  val totalFeesUsdt: Double,
  val durationMs: Long,
  val closingReason: String
) {
  companion object {
    fun formatDuration(durationMs: Long): String {
      val safeSec = (durationMs.coerceAtLeast(0L) / 1000L)
      val days = safeSec / 86_400L
      val hours = (safeSec % 86_400L) / 3600L
      val mins = (safeSec % 3600L) / 60L
      val secs = safeSec % 60L
      return when {
        days > 0 -> "${days}d ${hours}h ${mins}m"
        hours > 0 -> "${hours}h ${mins}m"
        mins > 0 -> "${mins}m ${secs}s"
        else -> "${secs}s"
      }
    }

    fun buildTitle(s: TradeCloseSummary): String {
      val sign = if (s.netPnlUsdt >= 0.0) "+" else ""
      return "${s.symbol} ${s.positionSide} ${s.leverage}x Closed • $sign${"%.2f".format(s.netPnlUsdt)} USDT"
    }

    fun buildDetailedBody(s: TradeCloseSummary): String {
      val pnlSign = if (s.netPnlUsdt >= 0.0) "+" else ""
      val roeSign = if (s.roePct >= 0.0) "+" else ""
      return buildString {
        appendLine("Market: ${s.symbol} USD-M PERP (${s.positionSide} ${s.leverage}x • ${s.mode})")
        appendLine("Entry → Exit: ${formatCryptoPrice(s.entryPrice)} → ${formatCryptoPrice(s.exitPrice)}")
        appendLine("Qty: ${"%.4f".format(s.quantity)}")
        appendLine("Net PnL: $pnlSign${"%.2f".format(s.netPnlUsdt)} USDT ($roeSign${"%.2f".format(s.roePct)}% ROE)")
        appendLine("Fees: ${"%.4f".format(abs(s.totalFeesUsdt))} USDT | Duration: ${formatDuration(s.durationMs)}")
        append("Status: CLOSED | Reason: ${s.closingReason}")
      }
    }
  }
}

class TradeNotificationDispatcher(private val context: Context) {
  companion object {
    const val CHANNEL_EXECUTIONS = "nemotrade_trade_executions"
    const val CHANNEL_PROTECTION = "nemotrade_protection_safety"
    const val CHANNEL_RISK_ALERTS = "nemotrade_risk_alerts"
    const val CHANNEL_ID = CHANNEL_EXECUTIONS

    const val EXTRA_OPEN_ROUTE = "extra_open_route"
    const val EXTRA_POSITION_KEY = "extra_position_key"
    const val EXTRA_SYMBOL = "extra_symbol"

    fun buildNotificationTapIntent(
      context: Context,
      positionKey: String,
      symbol: String
    ): Intent {
      val route = if (positionKey.isNotBlank()) "trade_detail/$positionKey" else "notifications"
      return Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        putExtra(EXTRA_OPEN_ROUTE, route)
        putExtra(EXTRA_POSITION_KEY, positionKey)
        putExtra(EXTRA_SYMBOL, symbol)
      }
    }
  }

  private val appContext = context.applicationContext
  private val dispatchedEventIds: MutableSet<String> = Collections.newSetFromMap(
    Collections.synchronizedMap(
      object : LinkedHashMap<String, Boolean>(256, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 500
      }
    )
  )

  init {
    ensureChannels()
  }

  private fun ensureChannels() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val mgr = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val specs = listOf(
        Triple(
          CHANNEL_EXECUTIONS,
          "Trade Executions",
          "AI and manual position opens, fills, closes, and P&L reports."
        ),
        Triple(
          CHANNEL_PROTECTION,
          "SL/TP Protection & Tracking",
          "Stop Loss / Take Profit placement, triggers, trailing adjustments, and bracket verification."
        ),
        Triple(
          CHANNEL_RISK_ALERTS,
          "Urgent Risk & Safety Alerts",
          "SL rejection emergency closes, lost brackets, connection drops, and liquidation warnings."
        )
      )
      for ((id, name, desc) in specs) {
        if (mgr.getNotificationChannel(id) == null) {
          val ch = NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
            description = desc
            enableVibration(true)
          }
          mgr.createNotificationChannel(ch)
        }
      }
    }
  }

  private fun canPostOsNotification(): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted = ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.POST_NOTIFICATIONS
      ) == PackageManager.PERMISSION_GRANTED
      if (!granted) return false
    }
    return NotificationManagerCompat.from(appContext).areNotificationsEnabled()
  }

  private fun selectChannelId(payload: UnifiedTradeNotificationPayload): String {
    return when {
      payload.urgent || payload.eventType in setOf(
        "EMERGENCY_CLOSURE",
        "PROTECTIVE_ORDER_REJECTED",
        "PROTECTIVE_ORDER_CANCELED",
        "TRACKING_CONNECTION_LOST",
        "LIQUIDATION_WARNING"
      ) -> CHANNEL_RISK_ALERTS
      payload.eventType in setOf(
        "SL_PLACED",
        "TP_PLACED",
        "SL_TRIGGERED",
        "TP_TRIGGERED",
        "KEEP_TRACKING_UPDATE"
      ) -> CHANNEL_PROTECTION
      else -> CHANNEL_EXECUTIONS
    }
  }

  private fun buildTapPendingIntent(positionKey: String, symbol: String, requestCode: Int): PendingIntent {
    val intent = buildNotificationTapIntent(appContext, positionKey, symbol)
    return PendingIntent.getActivity(
      appContext,
      requestCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
  }

  fun postUnifiedTradeNotification(
    payload: UnifiedTradeNotificationPayload,
    notificationsEnabled: Boolean
  ) {
    if (!notificationsEnabled || !canPostOsNotification()) return
    if (payload.eventId.isNotBlank() && !dispatchedEventIds.add(payload.eventId)) {
      return
    }
    ensureChannels()
    val channelId = selectChannelId(payload)
    val notifId = (payload.eventId.ifBlank { "${payload.symbol}_${payload.createdAtMs}" }.hashCode() and 0x7FFFFFFF)
    val tapIntent = buildTapPendingIntent(payload.positionKey, payload.symbol, notifId)
    val shortLine = "${payload.symbol} ${payload.positionSide} ${payload.leverage}x (${payload.origin}) • ${payload.tradeStatus}"
    val builder = NotificationCompat.Builder(appContext, channelId)
      .setSmallIcon(
        if (payload.urgent) android.R.drawable.ic_dialog_alert else android.R.drawable.ic_dialog_info
      )
      .setContentTitle(payload.title)
      .setContentText(shortLine)
      .setStyle(NotificationCompat.BigTextStyle().bigText(payload.body))
      .setPriority(if (payload.urgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
      .setContentIntent(tapIntent)
      .setAutoCancel(true)
    try {
      NotificationManagerCompat.from(appContext).notify(notifId, builder.build())
    } catch (_: SecurityException) {
      // Ignored if OS permission revoked
    }
  }

  fun postTradeClosedNotification(
    summary: TradeCloseSummary,
    notificationsEnabled: Boolean,
    positionKey: String = ""
  ) {
    if (!notificationsEnabled || !canPostOsNotification()) return
    ensureChannels()
    val title = TradeCloseSummary.buildTitle(summary)
    val body = TradeCloseSummary.buildDetailedBody(summary)
    val id = ((positionKey.ifBlank { "${summary.symbol}_${summary.closingReason}" }).hashCode() and 0x7FFFFFFF)
    val tapIntent = buildTapPendingIntent(positionKey, summary.symbol, id)
    val builder = NotificationCompat.Builder(appContext, CHANNEL_EXECUTIONS)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title)
      .setContentText(
        "${summary.closingReason} | ${formatCryptoPrice(summary.entryPrice)} → ${formatCryptoPrice(summary.exitPrice)}"
      )
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setContentIntent(tapIntent)
      .setAutoCancel(true)
    try {
      NotificationManagerCompat.from(appContext).notify(id, builder.build())
    } catch (_: SecurityException) {
      // Ignore if OS revoked notification permission at runtime
    }
  }

  fun postProtectionAdjustedNotification(
    symbol: String,
    positionSide: String,
    newStopLoss: Double,
    newTakeProfit: Double?,
    reason: String,
    notificationsEnabled: Boolean,
    positionKey: String = ""
  ) {
    if (!notificationsEnabled || !canPostOsNotification()) return
    ensureChannels()
    val tpText = newTakeProfit?.takeIf { it > 0.0 }?.let { " | TP ${formatCryptoPrice(it)}" } ?: ""
    val title = "KEEP TRACKING: $symbol $positionSide Protection Updated"
    val body = "SL ${formatCryptoPrice(newStopLoss)}$tpText — $reason"
    val id = ((symbol.hashCode() and 0x7FFF) + 50_000)
    val tapIntent = buildTapPendingIntent(positionKey, symbol, id)
    val builder = NotificationCompat.Builder(appContext, CHANNEL_PROTECTION)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .setContentIntent(tapIntent)
      .setAutoCancel(true)
    try {
      NotificationManagerCompat.from(appContext).notify(id, builder.build())
    } catch (_: SecurityException) {
      // Ignore if OS revoked permission
    }
  }
}
