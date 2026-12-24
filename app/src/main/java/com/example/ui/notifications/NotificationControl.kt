package com.example.ui.notifications

import android.content.Context
import java.util.Locale

/** Which trading module a notification belongs to (user control center). */
enum class NotifModule { SIGNAL, QUICK, MICRO, AUTONOMOUS, MANUAL, OTHER }

/** What kind of event a notification reports (user control center). */
enum class NotifType { OPEN, CLOSE, OPPORTUNITY, ERROR, PROTECTION }

enum class NotifSuppressReason { MASTER_OFF, MODULE_OFF, TYPE_OFF, SNOOZED, RATE_LIMITED }

/**
 * User notification-control settings. Defaults preserve the historical
 * behaviour the user asked for: every open and close notifies, while
 * opportunity/error alerts are rate-limited to a sane cadence per module.
 */
data class NotificationControlSettings(
  val masterEnabled: Boolean = true,
  val moduleEnabled: Map<NotifModule, Boolean> = emptyMap(),
  val typeEnabled: Map<NotifType, Boolean> = emptyMap(),
  /** Epoch ms until which all notifications are snoozed; 0 = not snoozed.
   * Long.MAX_VALUE = snoozed until the user re-enables. */
  val snoozeUntilMs: Long = 0L,
  /** Minimum minutes between opportunity alerts of the same module; 0 = off. */
  val opportunityMinIntervalMin: Int = 30,
  /** Minimum minutes between error/rejection alerts of the same module; 0 = off. */
  val errorMinIntervalMin: Int = 15
) {
  fun isModuleEnabled(module: NotifModule): Boolean = moduleEnabled[module] ?: true
  fun isTypeEnabled(type: NotifType): Boolean = typeEnabled[type] ?: true
  fun isSnoozed(nowMs: Long): Boolean = snoozeUntilMs > nowMs
}

/** Pure decision logic for the notification control center (unit-testable). */
object NotificationControlPolicy {

  /**
   * Returns the reason this notification must be suppressed, or null when it
   * may post. [lastPostedAtMs] is the last successful post of the same
   * module+type (0 when none) and only gates OPPORTUNITY/ERROR alerts, so
   * open/close alerts are never rate-limited away.
   */
  fun suppressReason(
    settings: NotificationControlSettings,
    module: NotifModule,
    type: NotifType,
    nowMs: Long,
    lastPostedAtMs: Long = 0L
  ): NotifSuppressReason? {
    if (!settings.masterEnabled) return NotifSuppressReason.MASTER_OFF
    if (settings.isSnoozed(nowMs)) return NotifSuppressReason.SNOOZED
    if (!settings.isModuleEnabled(module)) return NotifSuppressReason.MODULE_OFF
    if (!settings.isTypeEnabled(type)) return NotifSuppressReason.TYPE_OFF
    val intervalMin = when (type) {
      NotifType.OPPORTUNITY -> settings.opportunityMinIntervalMin
      NotifType.ERROR -> settings.errorMinIntervalMin
      else -> 0
    }
    if (intervalMin > 0 && lastPostedAtMs > 0L &&
      nowMs - lastPostedAtMs < intervalMin * 60_000L
    ) {
      return NotifSuppressReason.RATE_LIMITED
    }
    return null
  }

  fun mayPost(
    settings: NotificationControlSettings,
    module: NotifModule,
    type: NotifType,
    nowMs: Long,
    lastPostedAtMs: Long = 0L
  ): Boolean = suppressReason(settings, module, type, nowMs, lastPostedAtMs) == null

  /** Best-effort module classification from caller hints (source/title/key). */
  fun classifyModule(vararg hints: String?): NotifModule {
    val text = hints.filterNotNull().joinToString(" ").uppercase(Locale.US)
    return when {
      "SIGNAL" in text -> NotifModule.SIGNAL
      "QUICK" in text -> NotifModule.QUICK
      "MICRO" in text -> NotifModule.MICRO
      "AUTONOMOUS" in text || "AUTO_ENGINE" in text || "CAPITAL_PROTECTION" in text ||
        "PROTECTION_ENGINE" in text -> NotifModule.AUTONOMOUS
      "MANUAL" in text -> NotifModule.MANUAL
      else -> NotifModule.OTHER
    }
  }

  /** Best-effort type classification; explicit caller type always wins. */
  fun classifyType(
    kind: TradeNotificationKind,
    vararg hints: String?
  ): NotifType {
    val text = hints.filterNotNull().joinToString(" ").uppercase(Locale.US)
    return when {
      kind == TradeNotificationKind.PROTECTION -> NotifType.PROTECTION
      kind == TradeNotificationKind.OPEN -> NotifType.OPEN
      kind == TradeNotificationKind.CLOSE -> NotifType.CLOSE
      "OPPORTUNITY" in text || "SIG_OPP" in text || "SIGNAL_DETECTED" in text ->
        NotifType.OPPORTUNITY
      "REJECT" in text || "FAILED" in text || "FAILURE" in text || "ERROR" in text ||
        "SKIPPED" in text || "BLOCKED" in text || "رُفضت" in text || "فشل" in text ->
        NotifType.ERROR
      else -> NotifType.OPPORTUNITY
    }
  }

  /** Snooze end for "until tomorrow" (next local midnight). */
  fun snoozeUntilTomorrowMs(nowMs: Long, timeZone: java.util.TimeZone): Long {
    val cal = java.util.Calendar.getInstance(timeZone)
    cal.timeInMillis = nowMs
    cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
    cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
    cal.set(java.util.Calendar.MINUTE, 0)
    cal.set(java.util.Calendar.SECOND, 0)
    cal.set(java.util.Calendar.MILLISECOND, 0)
    return cal.timeInMillis
  }
}

/**
 * Persistent store for the control-center settings plus last-posted
 * timestamps used by the rate limit. SharedPreferences (not DataStore) so
 * the dispatcher can read it synchronously on every post, from any module,
 * without a coroutine — the same pattern as the dedupe store.
 */
object NotificationControlStore {
  private const val PREFS_NAME = "nemotrade_notification_control"

  fun load(context: Context): NotificationControlSettings {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return NotificationControlSettings(
      masterEnabled = prefs.getBoolean("master", true),
      moduleEnabled = NotifModule.entries.associateWith {
        prefs.getBoolean("module_${it.name}", true)
      },
      typeEnabled = NotifType.entries.associateWith {
        prefs.getBoolean("type_${it.name}", true)
      },
      snoozeUntilMs = prefs.getLong("snooze_until_ms", 0L),
      opportunityMinIntervalMin = prefs.getInt("opp_interval_min", 30),
      errorMinIntervalMin = prefs.getInt("err_interval_min", 15)
    )
  }

  fun save(context: Context, settings: NotificationControlSettings) {
    val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
    editor.putBoolean("master", settings.masterEnabled)
    NotifModule.entries.forEach {
      editor.putBoolean("module_${it.name}", settings.isModuleEnabled(it))
    }
    NotifType.entries.forEach {
      editor.putBoolean("type_${it.name}", settings.isTypeEnabled(it))
    }
    editor.putLong("snooze_until_ms", settings.snoozeUntilMs)
    editor.putInt("opp_interval_min", settings.opportunityMinIntervalMin)
    editor.putInt("err_interval_min", settings.errorMinIntervalMin)
    editor.apply()
  }

  fun lastPostedAtMs(context: Context, module: NotifModule, type: NotifType): Long =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .getLong("last_${module.name}_${type.name}", 0L)

  fun recordPosted(context: Context, module: NotifModule, type: NotifType, nowMs: Long) {
    if (type != NotifType.OPPORTUNITY && type != NotifType.ERROR) return
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
      .putLong("last_${module.name}_${type.name}", nowMs)
      .apply()
  }
}
