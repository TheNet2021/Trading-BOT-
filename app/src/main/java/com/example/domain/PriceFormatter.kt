package com.example.domain

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatCryptoPrice(price: Double): String {
  return when {
    price <= 0.0 -> "$0.00"
    price < 0.01 -> "$%.6f".format(Locale.US, price)
    price < 1.0 -> "$%.4f".format(Locale.US, price)
    price >= 1000.0 -> "$%,.2f".format(Locale.US, price)
    else -> "$%.2f".format(Locale.US, price)
  }
}

fun formatCompactChartPrice(price: Double): String {
  return when {
    price <= 0.0 -> "$0"
    price < 0.01 -> "$%.6f".format(Locale.US, price)
    price < 1.0 -> "$%.4f".format(Locale.US, price)
    price >= 1000.0 -> "$%,.0f".format(Locale.US, price)
    else -> "$%.2f".format(Locale.US, price)
  }
}

fun formatLiveClock(timestampMs: Long): String {
  if (timestampMs <= 0L) return "--:--:--"
  return SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMs))
}

fun formatSyncAgeLabel(lastSyncMs: Long, nowMs: Long): String {
  if (lastSyncMs <= 0L) return "Syncing..."
  val diffSec = ((nowMs - lastSyncMs) / 1000L).coerceAtLeast(0L)
  return when {
    diffSec <= 1L -> "LIVE NOW"
    diffSec < 60L -> "${diffSec}s ago"
    else -> "${diffSec / 60L}m ago"
  }
}
