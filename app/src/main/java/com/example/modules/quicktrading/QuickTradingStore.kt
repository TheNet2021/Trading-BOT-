package com.example.modules.quicktrading

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists ONLY user UI preferences for AI Quick Trading (selected pair, duration, risk limits).
 * Real balances, active positions, trade history, and audit logs live strictly on the backend & Binance Mainnet.
 */
class QuickTradingStore(context: Context, userId: String) {
  private val safeUid = userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
  private val prefs = context.applicationContext.getSharedPreferences(
    "nemotrade_quick_prefs_$safeUid",
    Context.MODE_PRIVATE
  )

  fun loadConfig(): QuickTradingConfig {
    val raw = prefs.getString(KEY_CONFIG, null) ?: return QuickTradingConfig()
    return runCatching {
      val obj = JSONObject(raw)
      val pairsJson = obj.optJSONArray("favoritePairs")
      val pairs = buildList {
        if (pairsJson != null) {
          for (i in 0 until pairsJson.length()) {
            val s = pairsJson.optString(i).trim().uppercase()
            if (s.isNotBlank()) add(s)
          }
        }
      }.ifEmpty { DEFAULT_QUICK_PAIRS }
      QuickTradingConfig(
        defaultAmountUsdt = obj.optDouble("defaultAmountUsdt", 25.0).coerceAtLeast(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT),
        leverage = obj.optInt("leverage", 5).coerceIn(1, 20),
        defaultDuration = QuickTradeDuration.fromLabel(obj.optString("defaultDuration", "1m")),
        selectedSymbol = obj.optString("selectedSymbol", "BTCUSDT").ifBlank { "BTCUSDT" },
        autoTradeEnabled = obj.optBoolean("autoTradeEnabled", false),
        minAutoConfidence = obj.optInt("minAutoConfidence", 78).coerceIn(55, 95),
        maxTradeAmountUsdt = obj.optDouble("maxTradeAmountUsdt", 100.0).coerceAtLeast(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT),
        maxDailyLossUsdt = obj.optDouble("maxDailyLossUsdt", 100.0).coerceAtLeast(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT),
        cooldownSeconds = obj.optInt("cooldownSeconds", 25).coerceIn(10, 300),
        notificationsEnabled = obj.optBoolean("notificationsEnabled", true),
        favoritePairs = pairs
      )
    }.getOrDefault(QuickTradingConfig())
  }

  fun saveConfig(config: QuickTradingConfig) {
    val pairsArr = JSONArray().apply { config.favoritePairs.forEach { put(it) } }
    val obj = JSONObject()
      .put("defaultAmountUsdt", config.defaultAmountUsdt)
      .put("leverage", config.leverage)
      .put("defaultDuration", config.defaultDuration.label)
      .put("selectedSymbol", config.selectedSymbol)
      .put("autoTradeEnabled", config.autoTradeEnabled)
      .put("minAutoConfidence", config.minAutoConfidence)
      .put("maxTradeAmountUsdt", config.maxTradeAmountUsdt)
      .put("maxDailyLossUsdt", config.maxDailyLossUsdt)
      .put("cooldownSeconds", config.cooldownSeconds)
      .put("notificationsEnabled", config.notificationsEnabled)
      .put("favoritePairs", pairsArr)
    prefs.edit().putString(KEY_CONFIG, obj.toString()).apply()
  }

  companion object {
    private const val KEY_CONFIG = "quick_live_prefs_v2"
  }
}
