package com.example.modules.quicktrading

import android.content.Context
import com.example.data.remote.BinanceEnvironment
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

  /** Selected Quick environment (MAINNET unless the user chose TESTNET). */
  fun loadEnvironment(): BinanceEnvironment =
    BinanceEnvironment.parseStrict(prefs.getString(KEY_ENVIRONMENT, null))
      ?: BinanceEnvironment.MAINNET

  fun saveEnvironment(env: BinanceEnvironment) {
    prefs.edit().putString(KEY_ENVIRONMENT, env.name).apply()
  }

  /**
   * Per-environment config: Testnet risk settings never leak into Mainnet
   * (and vice versa). The legacy key holds the Mainnet config.
   */
  fun loadConfig(env: BinanceEnvironment = BinanceEnvironment.MAINNET): QuickTradingConfig {
    val raw = prefs.getString(configKey(env), null)
      ?: if (env == BinanceEnvironment.TESTNET) {
        // First Testnet visit: start from safe defaults, not Mainnet amounts.
        return QuickTradingConfig(
          defaultAmountUsdt = 25.0,
          autoTradeEnabled = false
        )
      } else {
        return QuickTradingConfig()
      }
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
        // Calibrated probability scale (<=58). Legacy values from the old
        // uncalibrated 55-95 scale migrate to the new auto threshold.
        minAutoConfidence = obj.optInt("minAutoConfidence", 55).let { if (it > QuickTradingEngine.MAX_AUTO_CONFIDENCE) 55 else QuickTradingEngine.clampAutoConfidence(it) },
        maxTradeAmountUsdt = obj.optDouble("maxTradeAmountUsdt", 100.0).coerceAtLeast(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT),
        maxDailyLossUsdt = obj.optDouble("maxDailyLossUsdt", 100.0).coerceAtLeast(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT),
        cooldownSeconds = obj.optInt("cooldownSeconds", 25).coerceIn(10, 300),
        notificationsEnabled = obj.optBoolean("notificationsEnabled", true),
        favoritePairs = pairs
      )
    }.getOrDefault(QuickTradingConfig())
  }

  fun saveConfig(
    config: QuickTradingConfig,
    env: BinanceEnvironment = BinanceEnvironment.MAINNET
  ) {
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
    prefs.edit().putString(configKey(env), obj.toString()).apply()
  }

  private fun configKey(env: BinanceEnvironment): String =
    if (env == BinanceEnvironment.TESTNET) KEY_CONFIG_TESTNET else KEY_CONFIG

  companion object {
    private const val KEY_CONFIG = "quick_live_prefs_v2"
    private const val KEY_CONFIG_TESTNET = "quick_testnet_prefs_v1"
    private const val KEY_ENVIRONMENT = "quick_environment_v1"
  }
}
