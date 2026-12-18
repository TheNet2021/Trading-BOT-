package com.example.ui.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.domain.formatCryptoPrice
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
        appendLine("Net PnL: $pnlSign${"%.2f".format(s.netPnlUsdt)} USDT ($roeSign${"%.2f".format(s.roePct)}% ROE)")
        appendLine("Fees: ${"%.4f".format(abs(s.totalFeesUsdt))} USDT | Duration: ${formatDuration(s.durationMs)}")
        append("Reason: ${s.closingReason}")
      }
    }
  }
}

data class TradeOpenSummary(
  val symbol: String,
  val positionSide: String,
  val leverage: Int,
  val mode: String,
  val source: String,
  val entryPrice: Double,
  val quantity: Double,
  val stopLoss: Double? = null,
  val takeProfit: Double? = null,
  val orderId: String? = null,
  val stopLossVerified: Boolean = false,
  val takeProfitVerified: Boolean = false
) {
  companion object {
    fun buildTitle(s: TradeOpenSummary): String {
      val srcPrefix = if (s.source.isNotBlank()) "${s.source.uppercase()} " else ""
      return "${srcPrefix}${s.mode.uppercase()} ${s.symbol} ${s.positionSide} ${s.leverage}x Opened"
    }

    fun buildDetailedBody(s: TradeOpenSummary): String {
      return buildString {
        append("Entry ${formatCryptoPrice(s.entryPrice)} | Qty ${"%.4f".format(s.quantity)}")
        val slTxt = s.stopLoss?.takeIf { it > 0.0 }?.let {
          "SL ${formatCryptoPrice(it)}${if (s.stopLossVerified) " ✓" else ""}"
        }
        val tpTxt = s.takeProfit?.takeIf { it > 0.0 }?.let {
          "TP ${formatCryptoPrice(it)}${if (s.takeProfitVerified) " ✓" else ""}"
        }
        if (slTxt != null || tpTxt != null) {
          appendLine()
          append(listOfNotNull(slTxt, tpTxt).joinToString(" | "))
        }
        s.orderId?.takeIf { it.isNotBlank() }?.let {
          appendLine()
          append("Order ID: $it")
        }
      }
    }
  }
}

class TradeNotificationDispatcher(private val context: Context) {
  companion object {
    const val CHANNEL_ID = "nemotrade_trade_alerts"
  }

  private val appContext = context.applicationContext

  init {
    ensureChannel()
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val mgr = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val existing = mgr.getNotificationChannel(CHANNEL_ID)
      if (existing == null) {
        val channel = NotificationChannel(
          CHANNEL_ID,
          "Trade Executions & Protection",
          NotificationManager.IMPORTANCE_HIGH
        ).apply {
          description = "Order execution alerts, trade close summaries, and real-time Keep Tracking stop-loss updates."
        }
        mgr.createNotificationChannel(channel)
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

  fun postOrderOpenedNotification(summary: TradeOpenSummary, notificationsEnabled: Boolean) {
    if (!notificationsEnabled || !canPostOsNotification()) return
    ensureChannel()
    val title = TradeOpenSummary.buildTitle(summary)
    val body = TradeOpenSummary.buildDetailedBody(summary)
    val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title)
      .setContentText("Entry ${formatCryptoPrice(summary.entryPrice)} | Qty ${"%.4f".format(summary.quantity)}")
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setAutoCancel(true)
    val key = summary.orderId?.takeIf { it.isNotBlank() } ?: "${summary.symbol}_${summary.positionSide}_${summary.entryPrice}"
    val id = ((key.hashCode() and 0x7FFF) + 100_000)
    try {
      NotificationManagerCompat.from(appContext).notify(id, builder.build())
    } catch (_: SecurityException) {
      // Ignore if OS revoked notification permission at runtime
    }
  }

  fun postGenericNotification(
    idKey: String,
    title: String,
    body: String,
    notificationsEnabled: Boolean,
    highPriority: Boolean = true
  ) {
    if (!notificationsEnabled || !canPostOsNotification()) return
    ensureChannel()
    val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(if (highPriority) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
      .setAutoCancel(true)
    val id = ((idKey.hashCode() and 0x7FFF) + 150_000)
    try {
      NotificationManagerCompat.from(appContext).notify(id, builder.build())
    } catch (_: SecurityException) {
      // Ignore if OS revoked permission
    }
  }

  fun postTradeClosedNotification(summary: TradeCloseSummary, notificationsEnabled: Boolean) {
    if (!notificationsEnabled || !canPostOsNotification()) return
    ensureChannel()
    val title = TradeCloseSummary.buildTitle(summary)
    val body = TradeCloseSummary.buildDetailedBody(summary)
    val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title)
      .setContentText(
        "${summary.closingReason} | ${formatCryptoPrice(summary.entryPrice)} → ${formatCryptoPrice(summary.exitPrice)}"
      )
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setAutoCancel(true)
    val id = (System.currentTimeMillis() % 1_000_000L).toInt()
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
    notificationsEnabled: Boolean
  ) {
    if (!notificationsEnabled || !canPostOsNotification()) return
    ensureChannel()
    val tpText = newTakeProfit?.takeIf { it > 0.0 }?.let { " | TP ${formatCryptoPrice(it)}" } ?: ""
    val title = "KEEP TRACKING: $symbol $positionSide Protection Updated"
    val body = "SL ${formatCryptoPrice(newStopLoss)}$tpText — $reason"
    val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.ic_dialog_info)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(NotificationCompat.PRIORITY_DEFAULT)
      .setAutoCancel(true)
    val id = ((symbol.hashCode() and 0x7FFF) + 50_000)
    try {
      NotificationManagerCompat.from(appContext).notify(id, builder.build())
    } catch (_: SecurityException) {
      // Ignore if OS revoked permission
    }
  }
}
