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
import com.example.R
import com.example.domain.formatCryptoPrice
import java.util.Locale
import kotlin.math.abs

/**
 * Unified trade-notification pipeline for NEMOTRADE AI.
 *
 * Every open/close path (manual terminal, Quick, Signal, Micro, autonomous
 * spot, capital protection, worker/backend execution and live-position
 * reconciliation) must post through [TradeNotificationDispatcher] so that:
 *  - opens and closes land on their own Android notification channels,
 *  - titles/bodies follow the language the user picked (Arabic by default),
 *  - the same event discovered twice (local execution + backend sync, or a
 *    re-delivery after process death) notifies exactly once, and
 *  - tapping a notification opens the app carrying a destination extra.
 *
 * Navigation contract for the UI layer (NavHost): the launch intent carries
 * [TradeNotificationDispatcher.EXTRA_DESTINATION] with one of the
 * `DEST_*` values, plus [TradeNotificationDispatcher.EXTRA_EVENT_KIND]
 * ("OPEN"/"CLOSE"/"PROTECTION"/"GENERAL") and
 * [TradeNotificationDispatcher.EXTRA_SYMBOL]. The UI may route on the
 * destination when present; ignoring the extras simply opens the app.
 *
 * Language contract: the selected language is mirrored into
 * SharedPreferences file "nemotrade_ui_prefs", key "language" ("ar"/"en",
 * Arabic default). The dispatcher re-reads it for every notification.
 *
 * Closed-app delivery: there is no FirebaseMessagingService/FCM in this app,
 * so notifications are posted when an event is executed locally or first
 * discovered by a sync/poll after the app returns to the foreground.
 * Instant push while the app is fully closed requires an FCM setup
 * (google-services + a messaging service + server-side sending).
 */

enum class TradeNotificationKind { OPEN, CLOSE, PROTECTION, GENERAL }

enum class OsNotificationPermission { GRANTED, DENIED, DISABLED_IN_SETTINGS }

/**
 * Pure delivery decision, separated from Android calls for unit tests.
 * Android 13+ requires the runtime permission; older versions rely on the
 * system-wide enabled flag. The in-app toggle is an additional gate.
 */
object NotificationDeliveryPolicy {
  fun resolve(
    sdkInt: Int,
    runtimePermissionGranted: Boolean,
    systemNotificationsEnabled: Boolean
  ): OsNotificationPermission = when {
    sdkInt >= 33 && !runtimePermissionGranted -> OsNotificationPermission.DENIED
    !systemNotificationsEnabled -> OsNotificationPermission.DISABLED_IN_SETTINGS
    else -> OsNotificationPermission.GRANTED
  }

  fun canPost(permission: OsNotificationPermission, appNotificationsEnabled: Boolean): Boolean =
    appNotificationsEnabled && permission == OsNotificationPermission.GRANTED
}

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
  val closingReason: String,
  /** Stable identity of this close event (order id / backend event id). */
  val eventKey: String? = null,
  val orderId: String? = null,
  val openedAtMs: Long = 0L,
  val closedAtMs: Long = 0L,
  /** True for a partial reduction that leaves part of the position open. */
  val isPartial: Boolean = false,
  val destination: String? = null
) {
  companion object {
    fun formatDuration(durationMs: Long): String =
      TradeNotificationText.formatDuration(durationMs, "en")

    fun buildTitle(s: TradeCloseSummary): String =
      TradeNotificationText.closeTitle(s, "en")

    fun buildDetailedBody(s: TradeCloseSummary): String =
      TradeNotificationText.closeBody(s, "en")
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
  val takeProfitVerified: Boolean = false,
  /** Stable identity of this open event (order id / backend event id). */
  val eventKey: String? = null,
  val openedAtMs: Long = 0L,
  /** True when this is an addition to an already-open position. */
  val isAddition: Boolean = false,
  val destination: String? = null
) {
  companion object {
    fun buildTitle(s: TradeOpenSummary): String =
      TradeNotificationText.openTitle(s, "en")

    fun buildDetailedBody(s: TradeOpenSummary): String =
      TradeNotificationText.openBody(s, "en")
  }
}

/**
 * Pure text/classification/dedupe-key logic. Kept Android-free so it is
 * unit-testable on the JVM.
 */
object TradeNotificationText {

  fun normalizeLanguage(raw: String?): String =
    if (raw?.trim()?.lowercase(Locale.US) == "en") "en" else "ar"

  fun isArabic(lang: String): Boolean = normalizeLanguage(lang) == "ar"

  /**
   * Classify a backend/module event into open / close / protection / general.
   * Covers the vocabularies of the worker, the Quick/Signal module service,
   * the direct on-device gateway and Micro Growth.
   */
  fun classify(eventType: String?, category: String? = null, title: String? = null): TradeNotificationKind {
    val type = (eventType ?: "").trim().uppercase(Locale.US)
    val cat = (category ?: "").trim().uppercase(Locale.US)
    val t = (title ?: "").uppercase(Locale.US)
    return when {
      type in OPEN_EVENT_TYPES || cat == "TRADE_OPEN" -> TradeNotificationKind.OPEN
      type in CLOSE_EVENT_TYPES || cat == "TRADE_CLOSE" -> TradeNotificationKind.CLOSE
      type.contains("PROTECTION") || type.contains("KEEP_TRACKING") ||
        cat == "KEEP_TRACKING" || cat == "PROTECTION" -> TradeNotificationKind.PROTECTION
      cat == "ORDER" && (t.startsWith("AUTONOMOUS") || t.contains(" OPENED")) &&
        !t.contains("SKIPPED") && !t.contains("FAILED") && !t.contains("REJECTED") ->
        TradeNotificationKind.OPEN
      else -> TradeNotificationKind.GENERAL
    }
  }

  private val OPEN_EVENT_TYPES = setOf(
    "ORDER_OPENED", "BUY_CONFIRMED", "POSITION_OPENED", "TRADE_OPENED",
    "OPEN", "OPENED", "ENTRY_FILLED"
  )

  private val CLOSE_EVENT_TYPES = setOf(
    "POSITION_CLOSED", "TRADE_CLOSED", "MANUAL_CLOSED", "EXPIRED_CLOSED",
    "POSITION_EXPIRED", "STOP_LOSS", "TAKE_PROFIT", "STOP_LOSS_TRIGGERED",
    "TAKE_PROFIT_TRIGGERED", "SL_TRIGGERED", "TP_TRIGGERED", "CLOSE",
    "CLOSED", "EMERGENCY_CLOSED", "LIQUIDATED", "PARTIAL_CLOSE",
    "PARTIALLY_CLOSED"
  )

  private fun num(value: Double): String =
    if (value.isFinite() && value != 0.0) "%.6g".format(Locale.US, value) else "0"

  /**
   * Cross-source fingerprint: the same fill seen by local execution, by a
   * backend notification and by live-position reconciliation produces the
   * same key, while an open and a close of the same position (different
   * kind) or a later partial close (different quantity) do not collide.
   */
  fun fingerprint(
    kind: TradeNotificationKind,
    symbol: String,
    positionSide: String,
    entryPrice: Double,
    quantity: Double
  ): String =
    "fp|${kind.name}|${symbol.trim().uppercase(Locale.US)}|" +
      "${positionSide.trim().uppercase(Locale.US)}|${num(entryPrice)}|${num(abs(quantity))}"

  fun orderKey(kind: TradeNotificationKind, orderId: String?): String? =
    orderId?.trim()?.takeIf { it.isNotBlank() }?.let { "ord|${kind.name}|$it" }

  /** Normalized environment tag for titles/dedupe; unknown stays UNKNOWN. */
  fun environmentTag(mode: String?): String =
    when (mode?.trim()?.uppercase(Locale.US)) {
      "TESTNET" -> "TESTNET"
      "MAINNET", "LIVE", "REAL" -> "MAINNET"
      "PAPER" -> "PAPER"
      "SPOT" -> "SPOT"
      else -> "UNKNOWN"
    }

  fun isTestnetMode(mode: String?): Boolean = environmentTag(mode) == "TESTNET"

  /** [TESTNET] title prefix in both languages; other modes unchanged. */
  fun withEnvironmentPrefix(title: String, mode: String?): String =
    if (isTestnetMode(mode) && !title.startsWith("[TESTNET]")) "[TESTNET] $title" else title

  /**
   * Dedupe keys carry the environment so a Testnet fill can never suppress
   * (or be suppressed by) an identical Mainnet fill. Mainnet keeps its
   * legacy unscoped keys too, so events notified before this change are not
   * re-notified after updating.
   */
  private fun scopedKeys(mode: String?, keys: List<String?>): List<String> {
    val clean = keys.mapNotNull { it?.trim()?.takeIf { k -> k.isNotBlank() } }.distinct()
    val tag = environmentTag(mode)
    val scoped = clean.map { "env|$tag|$it" }
    return if (tag == "MAINNET") (clean + scoped).distinct() else scoped
  }

  fun openEventKeys(s: TradeOpenSummary): List<String> = scopedKeys(
    s.mode,
    listOf(
      s.eventKey,
      orderKey(TradeNotificationKind.OPEN, s.orderId),
      fingerprint(TradeNotificationKind.OPEN, s.symbol, s.positionSide, s.entryPrice, s.quantity)
    )
  )

  fun closeEventKeys(s: TradeCloseSummary): List<String> = scopedKeys(
    s.mode,
    listOf(
      s.eventKey,
      orderKey(TradeNotificationKind.CLOSE, s.orderId),
      fingerprint(TradeNotificationKind.CLOSE, s.symbol, s.positionSide, s.entryPrice, s.quantity)
    )
  )

  /**
   * Canonical Android notification id for an event: the cross-source
   * fingerprint when present, otherwise the lexicographically smallest key.
   * Direct execution and later sync therefore update the SAME notification
   * instead of stacking copies, regardless of alias order.
   */
  fun notificationIdFor(keys: List<String>, kind: TradeNotificationKind): Int {
    val clean = keys.map { it.trim() }.filter { it.isNotBlank() }.distinct()
    val rawBasis = clean.firstOrNull { it.contains("|fp|") || it.startsWith("fp|") }
      ?: clean.minOrNull() ?: kind.name
    // Normalize env-scoped aliases (env|MAINNET|fp|...) to the bare fingerprint
    // so direct and sync deliveries share one Android notification id.
    val basis = rawBasis.replace(Regex("^env\\|[^|]+\\|"), "")
    val base = when (kind) {
      TradeNotificationKind.OPEN -> 100_000
      TradeNotificationKind.CLOSE -> 200_000
      TradeNotificationKind.PROTECTION -> 300_000
      TradeNotificationKind.GENERAL -> 400_000
    }
    return base + (basis.hashCode() and 0x7FFF)
  }

  fun sideLabel(positionSide: String, lang: String): String {
    val side = positionSide.trim().uppercase(Locale.US)
    return if (isArabic(lang)) {
      when (side) {
        "LONG", "BUY" -> "شراء LONG"
        "SHORT", "SELL" -> "بيع SHORT"
        else -> side.ifBlank { "—" }
      }
    } else {
      when (side) {
        "BUY" -> "LONG"
        "SELL" -> "SHORT"
        else -> side.ifBlank { "—" }
      }
    }
  }

  fun modeLabel(mode: String, lang: String): String {
    val m = mode.trim().uppercase(Locale.US)
    return if (isArabic(lang)) {
      when (m) {
        "LIVE", "MAINNET", "REAL" -> "حقيقي"
        "TESTNET" -> "تجريبي (Testnet)"
        "PAPER" -> "ورقي"
        "SPOT" -> "فوري Spot"
        else -> m
      }
    } else {
      when (m) {
        "MAINNET" -> "LIVE"
        else -> m
      }
    }
  }

  fun sourceLabel(source: String, lang: String): String {
    val s = source.trim().uppercase(Locale.US)
    if (s.isBlank()) return ""
    return if (isArabic(lang)) {
      when {
        s.startsWith("MANUAL") -> "يدوي"
        s == "AI" || s.startsWith("AI_") -> "ذكاء اصطناعي"
        s == "EXCHANGE" -> "اكتُشف على المنصة"
        s == "QUICK" -> "تداول سريع"
        s == "SIGNAL" -> "تداول بالإشارات"
        s == "MICRO" -> "نمو مصغّر"
        s == "AUTONOMOUS" -> "محرك ذاتي"
        s == "CAPITAL" || s == "CAPITAL_PROTECTION" -> "حماية رأس المال"
        s == "WORKER" || s == "BACKEND" -> "الخادم"
        s == "LIMIT" || s == "STOP_LIMIT" -> "أمر معلّق"
        else -> s
      }
    } else {
      when (s) {
        "QUICK" -> "Quick Trading"
        "SIGNAL" -> "Signal Trading"
        "MICRO" -> "Micro Growth"
        "AUTONOMOUS" -> "Autonomous Engine"
        "CAPITAL", "CAPITAL_PROTECTION" -> "Capital Protection"
        "EXCHANGE" -> "Exchange sync"
        else -> s
      }
    }
  }

  /** Localize the well-known closing reasons; unknown text passes through. */
  fun reasonLabel(reason: String, lang: String): String {
    val r = reason.trim()
    if (r.isBlank()) return r
    val u = r.uppercase(Locale.US)
    // Duration is a maximum: protective target/stop may close earlier.
    if (u.contains("PROTECTIVE TARGET") || (u.contains("TAKE") && u.contains("PROFIT"))) {
      return if (isArabic(lang)) {
        "أُغلقت عند الهدف الوقائي قبل المؤقّت (المدة حد أقصى)"
      } else {
        "Closed at protective target before the timer (duration is a maximum)"
      }
    }
    if (u.contains("PROTECTIVE STOP")) {
      return if (isArabic(lang)) {
        "أُغلقت عند وقف الحماية قبل المؤقّت (المدة حد أقصى)"
      } else {
        "Closed at protective stop before the timer (duration is a maximum)"
      }
    }
    if (!isArabic(lang)) return r
    return when {
      u.contains("LIQUIDAT") -> "تصفية على المنصة"
      u.contains("STOP") && u.contains("LOSS") -> "تفعيل وقف الخسارة"
      u.contains("TAKE") && u.contains("PROFIT") -> "تحقيق جني الربح"
      u.contains("EMERGENCY") -> "إغلاق طارئ"
      u.contains("EXPIR") || u.contains("TIMER") -> "انتهاء المؤقّت"
      u.contains("PARTIAL") -> "إغلاق جزئي"
      u.contains("MANUAL") -> "إغلاق يدوي"
      u.contains("EXCHANGE") && u.contains("CLOSED") -> "أُغلق على المنصة"
      u.contains("REDUCE") -> "أمر تخفيض المركز"
      u.contains("PROTECTION") -> "حماية رأس المال"
      else -> r
    }
  }

  fun formatDuration(durationMs: Long, lang: String): String {
    val safeSec = durationMs.coerceAtLeast(0L) / 1000L
    val days = safeSec / 86_400L
    val hours = (safeSec % 86_400L) / 3600L
    val mins = (safeSec % 3600L) / 60L
    val secs = safeSec % 60L
    return if (isArabic(lang)) {
      when {
        days > 0 -> "$days يوم و$hours ساعة"
        hours > 0 -> "$hours ساعة و$mins دقيقة"
        mins > 0 -> "$mins دقيقة و$secs ثانية"
        else -> "$secs ثانية"
      }
    } else {
      when {
        days > 0 -> "${days}d ${hours}h ${mins}m"
        hours > 0 -> "${hours}h ${mins}m"
        mins > 0 -> "${mins}m ${secs}s"
        else -> "${secs}s"
      }
    }
  }

  private fun signed(value: Double, decimals: Int = 2): String {
    val sign = if (value >= 0.0) "+" else "-"
    return sign + "%.${decimals}f".format(Locale.US, abs(value))
  }

  private fun qty(value: Double): String = "%.6g".format(Locale.US, value)

  fun openTitle(s: TradeOpenSummary, lang: String): String {
    val side = sideLabel(s.positionSide, lang)
    val lev = if (s.leverage > 1) " ${s.leverage}x" else ""
    val base = if (isArabic(lang)) {
      val verb = if (s.isAddition) "تمت زيادة المركز" else "تم فتح صفقة"
      "$verb • ${s.symbol} $side$lev"
    } else {
      val verb = if (s.isAddition) "Position increased" else "Trade opened"
      "$verb • ${s.symbol} $side$lev"
    }
    return withEnvironmentPrefix(base, s.mode)
  }

  fun openBody(s: TradeOpenSummary, lang: String): String {
    val ar = isArabic(lang)
    val notional = abs(s.quantity) * s.entryPrice
    val sl = s.stopLoss?.takeIf { it > 0.0 }
    val tp = s.takeProfit?.takeIf { it > 0.0 }
    val src = sourceLabel(s.source, lang)
    val mode = modeLabel(s.mode, lang)
    val meta = listOf(src, mode).filter { it.isNotBlank() }.joinToString(" • ")
    return buildString {
      if (ar) {
        append("سعر الدخول ${formatCryptoPrice(s.entryPrice)} • الكمية ${qty(abs(s.quantity))}")
        if (notional > 0.0) append(" • القيمة ${"%.2f".format(Locale.US, notional)} USDT")
        if (sl != null || tp != null) {
          appendLine()
          append(
            listOfNotNull(
              sl?.let { "وقف الخسارة ${formatCryptoPrice(it)}${if (s.stopLossVerified) " ✓" else ""}" },
              tp?.let { "جني الربح ${formatCryptoPrice(it)}${if (s.takeProfitVerified) " ✓" else ""}" }
            ).joinToString(" • ")
          )
        }
        if (meta.isNotBlank()) {
          appendLine()
          append(meta)
        }
        s.orderId?.takeIf { it.isNotBlank() }?.let {
          appendLine()
          append("رقم الأمر: $it")
        }
      } else {
        append("Entry ${formatCryptoPrice(s.entryPrice)} • Qty ${qty(abs(s.quantity))}")
        if (notional > 0.0) append(" • Value ${"%.2f".format(Locale.US, notional)} USDT")
        if (sl != null || tp != null) {
          appendLine()
          append(
            listOfNotNull(
              sl?.let { "Stop loss ${formatCryptoPrice(it)}${if (s.stopLossVerified) " ✓" else ""}" },
              tp?.let { "Take profit ${formatCryptoPrice(it)}${if (s.takeProfitVerified) " ✓" else ""}" }
            ).joinToString(" • ")
          )
        }
        if (meta.isNotBlank()) {
          appendLine()
          append(meta)
        }
        s.orderId?.takeIf { it.isNotBlank() }?.let {
          appendLine()
          append("Order ID: $it")
        }
      }
    }
  }

  fun openShortText(s: TradeOpenSummary, lang: String): String =
    if (isArabic(lang)) {
      "الدخول ${formatCryptoPrice(s.entryPrice)} • الكمية ${qty(abs(s.quantity))}"
    } else {
      "Entry ${formatCryptoPrice(s.entryPrice)} • Qty ${qty(abs(s.quantity))}"
    }

  fun closeTitle(s: TradeCloseSummary, lang: String): String {
    val side = sideLabel(s.positionSide, lang)
    val lev = if (s.leverage > 1) " ${s.leverage}x" else ""
    val pnl = "${signed(s.netPnlUsdt)} USDT"
    val base = if (isArabic(lang)) {
      val verb = if (s.isPartial) "إغلاق جزئي" else "تم إغلاق صفقة"
      "$verb • ${s.symbol} $side$lev • $pnl"
    } else {
      val verb = if (s.isPartial) "Partial close" else "Trade closed"
      "$verb • ${s.symbol} $side$lev • $pnl"
    }
    return withEnvironmentPrefix(base, s.mode)
  }

  fun closeBody(s: TradeCloseSummary, lang: String): String {
    val ar = isArabic(lang)
    val reason = reasonLabel(s.closingReason, lang)
    val mode = modeLabel(s.mode, lang)
    return buildString {
      if (ar) {
        append("${s.symbol} • صافي الربح/الخسارة ${signed(s.netPnlUsdt)} USDT (${signed(s.roePct)}%)")
        appendLine()
        append("الدخول ${formatCryptoPrice(s.entryPrice)} ← الخروج ${formatCryptoPrice(s.exitPrice)} • الكمية ${qty(abs(s.quantity))}")
        appendLine()
        append("الرسوم: ${"%.4f".format(Locale.US, abs(s.totalFeesUsdt))} USDT • المدة ${formatDuration(s.durationMs, lang)}")
        if (reason.isNotBlank()) {
          appendLine()
          append("السبب: $reason")
        }
        if (mode.isNotBlank()) {
          appendLine()
          append(mode)
        }
      } else {
        append("${s.symbol} • Net PnL ${signed(s.netPnlUsdt)} USDT (${signed(s.roePct)}% ROE)")
        appendLine()
        append("Entry ${formatCryptoPrice(s.entryPrice)} → Exit ${formatCryptoPrice(s.exitPrice)} • Qty ${qty(abs(s.quantity))}")
        appendLine()
        append("Fees: ${"%.4f".format(Locale.US, abs(s.totalFeesUsdt))} USDT • Duration ${formatDuration(s.durationMs, lang)}")
        if (reason.isNotBlank()) {
          appendLine()
          append("Reason: $reason")
        }
        if (mode.isNotBlank()) {
          appendLine()
          append(mode)
        }
      }
    }
  }

  fun closeShortText(s: TradeCloseSummary, lang: String): String {
    val reason = reasonLabel(s.closingReason, lang)
    val prices = "${formatCryptoPrice(s.entryPrice)} → ${formatCryptoPrice(s.exitPrice)}"
    return if (reason.isNotBlank()) "$reason • $prices" else prices
  }

  fun protectionTitle(symbol: String, positionSide: String, lang: String): String =
    if (isArabic(lang)) {
      "تحديث الحماية • $symbol ${sideLabel(positionSide, lang)}"
    } else {
      "Protection updated • $symbol ${sideLabel(positionSide, lang)}"
    }

  fun protectionBody(
    newStopLoss: Double,
    newTakeProfit: Double?,
    reason: String,
    lang: String
  ): String {
    val tp = newTakeProfit?.takeIf { it > 0.0 }
    return if (isArabic(lang)) {
      buildString {
        append("وقف الخسارة ${formatCryptoPrice(newStopLoss)}")
        if (tp != null) append(" • جني الربح ${formatCryptoPrice(tp)}")
        if (reason.isNotBlank()) append(" — ${reasonLabel(reason, lang)}")
      }
    } else {
      buildString {
        append("Stop loss ${formatCryptoPrice(newStopLoss)}")
        if (tp != null) append(" • Take profit ${formatCryptoPrice(tp)}")
        if (reason.isNotBlank()) append(" — $reason")
      }
    }
  }

  fun genericTitle(kind: TradeNotificationKind, symbol: String?, lang: String): String {
    val sym = symbol?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
    val suffix = if (sym != null) " • $sym" else ""
    return if (isArabic(lang)) {
      when (kind) {
        TradeNotificationKind.OPEN -> "تم فتح صفقة$suffix"
        TradeNotificationKind.CLOSE -> "تم إغلاق صفقة$suffix"
        TradeNotificationKind.PROTECTION -> "تحديث حماية الصفقة$suffix"
        TradeNotificationKind.GENERAL -> "تنبيه تداول$suffix"
      }
    } else {
      when (kind) {
        TradeNotificationKind.OPEN -> "Trade opened$suffix"
        TradeNotificationKind.CLOSE -> "Trade closed$suffix"
        TradeNotificationKind.PROTECTION -> "Trade protection update$suffix"
        TradeNotificationKind.GENERAL -> "Trading alert$suffix"
      }
    }
  }

  fun channelName(kind: TradeNotificationKind, lang: String): String =
    if (isArabic(lang)) {
      when (kind) {
        TradeNotificationKind.OPEN -> "فتح الصفقات"
        TradeNotificationKind.CLOSE -> "إغلاق الصفقات"
        TradeNotificationKind.PROTECTION -> "حماية الصفقات"
        TradeNotificationKind.GENERAL -> "تنبيهات التداول"
      }
    } else {
      when (kind) {
        TradeNotificationKind.OPEN -> "Trade opened"
        TradeNotificationKind.CLOSE -> "Trade closed"
        TradeNotificationKind.PROTECTION -> "Trade protection"
        TradeNotificationKind.GENERAL -> "Trading alerts"
      }
    }

  fun testnetChannelName(lang: String): String =
    if (isArabic(lang)) "صفقات Testnet التجريبية" else "Testnet practice trades"

  fun testnetChannelDescription(lang: String): String =
    if (isArabic(lang)) {
      "إشعارات صفقات Testnet بأموال افتراضية فقط"
    } else {
      "Testnet practice-trade notifications (virtual funds only)"
    }

  fun channelDescription(kind: TradeNotificationKind, lang: String): String =
    if (isArabic(lang)) {
      when (kind) {
        TradeNotificationKind.OPEN -> "إشعار عند فتح أي صفقة جديدة"
        TradeNotificationKind.CLOSE -> "إشعار عند إغلاق أي صفقة مع الربح أو الخسارة"
        TradeNotificationKind.PROTECTION -> "تحديثات وقف الخسارة وجني الربح"
        TradeNotificationKind.GENERAL -> "فرص وأخطاء وتنبيهات تداول عامة"
      }
    } else {
      when (kind) {
        TradeNotificationKind.OPEN -> "Notifies whenever a trade is opened"
        TradeNotificationKind.CLOSE -> "Notifies whenever a trade is closed, with profit or loss"
        TradeNotificationKind.PROTECTION -> "Stop-loss and take-profit updates"
        TradeNotificationKind.GENERAL -> "Opportunities, errors and general trading alerts"
      }
    }
}

/**
 * Persistent "already notified" registry. Storage is injected as load/save
 * of a compact text blob so the logic is JVM-testable; the dispatcher backs
 * it with SharedPreferences. Entries expire after [RETENTION_MS] and the
 * registry is capped at [MAX_ENTRIES] newest keys.
 */
class SeenEventStore(
  private val load: () -> String,
  private val save: (String) -> Unit
) {
  companion object {
    const val RETENTION_MS: Long = 90L * 24L * 60L * 60L * 1000L
    const val MAX_ENTRIES: Int = 5000
  }

  @Synchronized
  fun isSeen(keys: List<String>, nowMs: Long): Boolean {
    if (keys.isEmpty()) return false
    val entries = readPruned(nowMs)
    return keys.any { entries.containsKey(it) }
  }

  /**
   * Atomically record [keys] if none was seen before. Returns true exactly
   * once per event (the caller should notify), false for duplicates.
   */
  @Synchronized
  fun tryMark(keys: List<String>, nowMs: Long): Boolean {
    val clean = keys.map { it.trim() }.filter { it.isNotBlank() }.distinct()
    if (clean.isEmpty()) return true
    val entries = readPruned(nowMs)
    if (clean.any { entries.containsKey(it) }) {
      // Merge the new aliases into the registry so this exact delivery is
      // recognised as seen next time (and can be acknowledged upstream).
      clean.forEach { if (!entries.containsKey(it)) entries[it] = nowMs }
      write(entries)
      return false
    }
    clean.forEach { entries[it] = nowMs }
    write(entries)
    return true
  }

  /** Rolls back a mark when the OS rejected the actual post. */
  @Synchronized
  fun unmark(keys: List<String>, nowMs: Long) {
    val clean = keys.map { it.trim() }.filter { it.isNotBlank() }.toSet()
    if (clean.isEmpty()) return
    val entries = readPruned(nowMs)
    clean.forEach { entries.remove(it) }
    write(entries)
  }

  private fun readPruned(nowMs: Long): LinkedHashMap<String, Long> {
    val out = LinkedHashMap<String, Long>()
    val raw = runCatching { load() }.getOrDefault("")
    for (line in raw.lineSequence()) {
      val sep = line.lastIndexOf('\t')
      if (sep <= 0) continue
      val key = line.substring(0, sep)
      val ts = line.substring(sep + 1).toLongOrNull() ?: continue
      if (nowMs - ts in 0..RETENTION_MS) out[key] = ts
    }
    return out
  }

  private fun write(entries: LinkedHashMap<String, Long>) {
    val kept = if (entries.size <= MAX_ENTRIES) {
      entries
    } else {
      val sorted = entries.entries.sortedByDescending { it.value }.take(MAX_ENTRIES)
      LinkedHashMap<String, Long>().apply { sorted.forEach { put(it.key, it.value) } }
    }
    val blob = kept.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    runCatching { save(blob) }
  }
}

class TradeNotificationDispatcher(private val context: Context) {

  companion object {
    /** Legacy/general channel, kept so existing user settings survive. */
    const val CHANNEL_ID = "nemotrade_trade_alerts"
    const val CHANNEL_OPEN_ID = "nemotrade_trade_opened"
    const val CHANNEL_CLOSE_ID = "nemotrade_trade_closed"
    const val CHANNEL_PROTECTION_ID = "nemotrade_trade_protection"
    // New id: the previous Testnet channel was created at IMPORTANCE_DEFAULT,
    // and Android never raises an existing channel's importance. A fresh
    // high-importance channel makes Demo open/close alerts heads-up like
    // Mainnet instead of landing silently in the shade.
    const val CHANNEL_TESTNET_ID = "nemotrade_trade_testnet_high_v2"

    const val UI_PREFS_NAME = "nemotrade_ui_prefs"
    const val UI_PREFS_LANGUAGE_KEY = "language"

    private const val DEDUPE_PREFS_NAME = "nemotrade_notification_dedupe"
    private const val DEDUPE_KEY = "seen_event_keys"
    private const val SNAPSHOT_KEY = "live_position_snapshots"

    // Intent-extra contract read by the navigation layer.
    const val EXTRA_DESTINATION = "nemotrade_destination"
    const val EXTRA_EVENT_KIND = "nemotrade_event_kind"
    const val EXTRA_SYMBOL = "nemotrade_symbol"

    const val DEST_HOME = "home"
    const val DEST_POSITIONS = "positions"
    const val DEST_HISTORY = "history"
    const val DEST_QUICK = "quick"
    const val DEST_SIGNAL = "signal"
    const val DEST_MICRO = "micro"
    const val DEST_AUTONOMOUS = "autonomous"
    const val DEST_CAPITAL_PROTECTION = "capital_protection"
  }

  private val appContext = context.applicationContext

  private val dedupePrefs by lazy {
    appContext.getSharedPreferences(DEDUPE_PREFS_NAME, Context.MODE_PRIVATE)
  }

  private val seenStore = SeenEventStore(
    load = { dedupePrefs.getString(DEDUPE_KEY, "") ?: "" },
    // commit(), not apply(): dedupe must survive immediate process death /
    // app restart, otherwise the same event re-notifies after relaunch.
    save = { blob -> dedupePrefs.edit().putString(DEDUPE_KEY, blob).commit() }
  )

  init {
    ensureChannels()
  }

  /** Current UI language ("ar" default), re-read for every notification. */
  fun currentLanguage(): String {
    val raw = runCatching {
      appContext.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
        .getString(UI_PREFS_LANGUAGE_KEY, null)
    }.getOrNull()
    return TradeNotificationText.normalizeLanguage(raw)
  }

  fun isEventSeen(keys: List<String>): Boolean =
    seenStore.isSeen(keys, System.currentTimeMillis())

  /**
   * Opaque persistence for the live-position reconciliation snapshot, so a
   * position that closes while the app is dead is still reported on the
   * next sync. The dispatcher only stores the blob; the ViewModel owns
   * its format.
   */
  fun saveLivePositionSnapshots(blob: String) {
    runCatching { dedupePrefs.edit().putString(SNAPSHOT_KEY, blob).apply() }
  }

  fun loadLivePositionSnapshots(): String =
    runCatching { dedupePrefs.getString(SNAPSHOT_KEY, "") ?: "" }.getOrDefault("")

  private fun channelIdFor(kind: TradeNotificationKind): String = when (kind) {
    TradeNotificationKind.OPEN -> CHANNEL_OPEN_ID
    TradeNotificationKind.CLOSE -> CHANNEL_CLOSE_ID
    TradeNotificationKind.PROTECTION -> CHANNEL_PROTECTION_ID
    TradeNotificationKind.GENERAL -> CHANNEL_ID
  }

  private fun ensureChannels() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val mgr = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return
    val lang = currentLanguage()
    // Re-creating a channel updates its name/description, so channel labels
    // follow the selected language; importance is fixed at first creation.
    val specs = listOf(
      Triple(TradeNotificationKind.OPEN, CHANNEL_OPEN_ID, NotificationManager.IMPORTANCE_HIGH),
      Triple(TradeNotificationKind.CLOSE, CHANNEL_CLOSE_ID, NotificationManager.IMPORTANCE_HIGH),
      Triple(TradeNotificationKind.PROTECTION, CHANNEL_PROTECTION_ID, NotificationManager.IMPORTANCE_DEFAULT),
      Triple(TradeNotificationKind.GENERAL, CHANNEL_ID, NotificationManager.IMPORTANCE_HIGH)
    )
    for ((kind, id, importance) in specs) {
      val channel = NotificationChannel(
        id,
        TradeNotificationText.channelName(kind, lang),
        importance
      ).apply {
        description = TradeNotificationText.channelDescription(kind, lang)
        enableVibration(kind == TradeNotificationKind.OPEN || kind == TradeNotificationKind.CLOSE)
      }
      runCatching { mgr.createNotificationChannel(channel) }
    }
    val testnetChannel = NotificationChannel(
      CHANNEL_TESTNET_ID,
      TradeNotificationText.testnetChannelName(lang),
      NotificationManager.IMPORTANCE_HIGH
    ).apply {
      description = TradeNotificationText.testnetChannelDescription(lang)
      enableVibration(true)
    }
    runCatching { mgr.createNotificationChannel(testnetChannel) }
  }

  fun osNotificationPermission(): OsNotificationPermission {
    val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
      ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.POST_NOTIFICATIONS
      ) == PackageManager.PERMISSION_GRANTED
    return NotificationDeliveryPolicy.resolve(
      sdkInt = Build.VERSION.SDK_INT,
      runtimePermissionGranted = runtimeGranted,
      systemNotificationsEnabled = NotificationManagerCompat.from(appContext).areNotificationsEnabled()
    )
  }

  private fun canPostOsNotification(): Boolean =
    osNotificationPermission() == OsNotificationPermission.GRANTED

  /**
   * User-triggered diagnostic: posts a real system notification now,
   * bypassing dedupe and the in-app trade toggle so the result reflects
   * only the OS permission/channel state. Returns false when blocked.
   */
  fun postTestNotification(title: String, body: String): Boolean {
    if (!canPostOsNotification()) return false
    ensureChannels()
    val id = 900_001
    val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_trade)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_STATUS)
      .setAutoCancel(true)
    contentIntent(id, TradeNotificationKind.GENERAL, DEST_HOME, null)
      ?.let { builder.setContentIntent(it) }
    return try {
      NotificationManagerCompat.from(appContext).notify(id, builder.build())
      true
    } catch (_: SecurityException) {
      false
    }
  }

  private fun defaultDestination(kind: TradeNotificationKind): String = when (kind) {
    TradeNotificationKind.OPEN, TradeNotificationKind.PROTECTION -> DEST_POSITIONS
    TradeNotificationKind.CLOSE -> DEST_HISTORY
    TradeNotificationKind.GENERAL -> DEST_HOME
  }

  private fun contentIntent(
    notificationId: Int,
    kind: TradeNotificationKind,
    destination: String?,
    symbol: String?
  ): PendingIntent? {
    val launch = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)
      ?: return null
    val intent = Intent(launch).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TOP or
        Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(EXTRA_DESTINATION, destination ?: defaultDestination(kind))
      putExtra(EXTRA_EVENT_KIND, kind.name)
      if (!symbol.isNullOrBlank()) putExtra(EXTRA_SYMBOL, symbol)
    }
    return PendingIntent.getActivity(
      appContext,
      notificationId,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
  }

  /**
   * Single posting path. Returns true only when a notification was posted.
   * When notifications are disabled or the OS permission is missing the
   * event is NOT marked seen, so a later re-delivery can still notify.
   */
  private fun post(
    kind: TradeNotificationKind,
    eventKeys: List<String>,
    title: String,
    shortText: String,
    body: String,
    notificationsEnabled: Boolean,
    highPriority: Boolean,
    destination: String?,
    symbol: String?,
    testnet: Boolean = false,
    module: NotifModule? = null,
    type: NotifType? = null
  ): Boolean {
    if (!notificationsEnabled || !canPostOsNotification()) return false
    // User notification control center: master/module/type switches, snooze
    // and the opportunity/error rate limit gate every posting path here, so
    // no module can bypass the user's settings. A suppressed event is NOT
    // marked seen (dedupe untouched); backend callers ack it via
    // isSuppressedByUserSettings instead of retrying forever.
    val effModule = module ?: NotificationControlPolicy.classifyModule(
      title, body, eventKeys.joinToString(" ")
    )
    val effType = type ?: NotificationControlPolicy.classifyType(
      kind, title, body, eventKeys.joinToString(" ")
    )
    val nowMs = System.currentTimeMillis()
    val control = NotificationControlStore.load(appContext)
    if (!NotificationControlPolicy.mayPost(
        control, effModule, effType, nowMs,
        NotificationControlStore.lastPostedAtMs(appContext, effModule, effType)
      )
    ) {
      return false
    }
    if (!seenStore.tryMark(eventKeys, System.currentTimeMillis())) return false
    ensureChannels()
    val id = TradeNotificationText.notificationIdFor(eventKeys, kind)
    val builder = NotificationCompat.Builder(
      appContext,
      if (testnet) CHANNEL_TESTNET_ID else channelIdFor(kind)
    )
      .setSmallIcon(R.drawable.ic_stat_trade)
      .setContentTitle(title)
      .setContentText(shortText)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(
        if (highPriority) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT
      )
      .setCategory(NotificationCompat.CATEGORY_STATUS)
      .setAutoCancel(true)
      .setOnlyAlertOnce(true)
    contentIntent(id, kind, destination, symbol)?.let { builder.setContentIntent(it) }
    return try {
      NotificationManagerCompat.from(appContext).notify(id, builder.build())
      NotificationControlStore.recordPosted(appContext, effModule, effType, nowMs)
      true
    } catch (_: SecurityException) {
      // The OS rejected the post after dedupe marking; roll back so the
      // event can notify once permission is granted instead of being lost.
      seenStore.unmark(eventKeys, System.currentTimeMillis())
      false
    }
  }

  fun postOrderOpenedNotification(
    summary: TradeOpenSummary,
    notificationsEnabled: Boolean,
    module: NotifModule? = null
  ): Boolean {
    val lang = currentLanguage()
    return post(
      kind = TradeNotificationKind.OPEN,
      eventKeys = TradeNotificationText.openEventKeys(summary),
      title = TradeNotificationText.openTitle(summary, lang),
      shortText = TradeNotificationText.openShortText(summary, lang),
      body = TradeNotificationText.openBody(summary, lang),
      notificationsEnabled = notificationsEnabled,
      highPriority = true,
      destination = summary.destination,
      symbol = summary.symbol,
      testnet = TradeNotificationText.isTestnetMode(summary.mode),
      module = module ?: NotificationControlPolicy.classifyModule(summary.source),
      type = NotifType.OPEN
    )
  }

  fun postTradeClosedNotification(
    summary: TradeCloseSummary,
    notificationsEnabled: Boolean,
    module: NotifModule? = null
  ): Boolean {
    val lang = currentLanguage()
    return post(
      kind = TradeNotificationKind.CLOSE,
      eventKeys = TradeNotificationText.closeEventKeys(summary),
      title = TradeNotificationText.closeTitle(summary, lang),
      shortText = TradeNotificationText.closeShortText(summary, lang),
      body = TradeNotificationText.closeBody(summary, lang),
      notificationsEnabled = notificationsEnabled,
      highPriority = true,
      destination = summary.destination,
      symbol = summary.symbol,
      testnet = TradeNotificationText.isTestnetMode(summary.mode),
      module = module ?: NotificationControlPolicy.classifyModule(
        summary.closingReason, summary.eventKey
      ),
      type = NotifType.CLOSE
    )
  }

  fun postProtectionAdjustedNotification(
    symbol: String,
    positionSide: String,
    newStopLoss: Double,
    newTakeProfit: Double?,
    reason: String,
    notificationsEnabled: Boolean,
    module: NotifModule? = null
  ): Boolean {
    val lang = currentLanguage()
    val body = TradeNotificationText.protectionBody(newStopLoss, newTakeProfit, reason, lang)
    val key = "prot|${symbol.uppercase(Locale.US)}|${positionSide.uppercase(Locale.US)}|" +
      "${"%.6g".format(Locale.US, newStopLoss)}|" +
      "${newTakeProfit?.let { "%.6g".format(Locale.US, it) } ?: "-"}"
    return post(
      kind = TradeNotificationKind.PROTECTION,
      eventKeys = listOf(key),
      title = TradeNotificationText.protectionTitle(symbol, positionSide, lang),
      shortText = body,
      body = body,
      notificationsEnabled = notificationsEnabled,
      highPriority = false,
      destination = DEST_POSITIONS,
      symbol = symbol,
      module = module,
      type = NotifType.PROTECTION
    )
  }

  /**
   * Localized-title notification for events whose detail text comes from
   * the backend (e.g. worker keep-tracking updates).
   */
  fun postClassifiedNotification(
    eventKey: String,
    kind: TradeNotificationKind,
    symbol: String?,
    detail: String,
    notificationsEnabled: Boolean,
    destination: String? = null,
    highPriority: Boolean = true,
    module: NotifModule? = null,
    type: NotifType? = null
  ): Boolean {
    val lang = currentLanguage()
    return post(
      kind = kind,
      eventKeys = listOf(eventKey),
      title = TradeNotificationText.genericTitle(kind, symbol, lang),
      shortText = detail,
      body = detail,
      notificationsEnabled = notificationsEnabled,
      highPriority = highPriority,
      destination = destination,
      symbol = symbol,
      module = module,
      type = type
    )
  }

  fun postGenericNotification(
    idKey: String,
    title: String,
    body: String,
    notificationsEnabled: Boolean,
    highPriority: Boolean = true,
    kind: TradeNotificationKind = TradeNotificationKind.GENERAL,
    destination: String? = null,
    symbol: String? = null,
    environment: String? = null,
    module: NotifModule? = null,
    type: NotifType? = null
  ): Boolean {
    val tag = TradeNotificationText.environmentTag(environment)
    val scopedId = if (environment == null) idKey else "env|$tag|$idKey"
    return post(
      kind = kind,
      eventKeys = listOf("gen|$scopedId"),
      title = TradeNotificationText.withEnvironmentPrefix(title, environment),
      shortText = body,
      body = body,
      notificationsEnabled = notificationsEnabled,
      highPriority = highPriority,
      destination = destination,
      symbol = symbol,
      testnet = TradeNotificationText.isTestnetMode(environment),
      module = module,
      type = type
    )
  }

  /**
   * True when the user's control-center settings (master/module/type off,
   * snooze, or rate limit) suppress this module+type right now. Backend
   * notification callers use this to acknowledge the event instead of
   * re-delivering it on every sync.
   */
  fun isSuppressedByUserSettings(module: NotifModule, type: NotifType): Boolean {
    val nowMs = System.currentTimeMillis()
    return !NotificationControlPolicy.mayPost(
      NotificationControlStore.load(appContext), module, type, nowMs,
      NotificationControlStore.lastPostedAtMs(appContext, module, type)
    )
  }
}
