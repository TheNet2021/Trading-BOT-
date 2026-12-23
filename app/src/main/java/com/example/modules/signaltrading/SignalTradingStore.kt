package com.example.modules.signaltrading

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists ONLY local UI preferences for AI Signal Trading.
 * Real positions, closed trades, audit logs, and balances live strictly on the backend & Binance Mainnet.
 */
class SignalTradingStore(context: Context, userId: String) {
  private val safeUid = userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
  private val prefs = context.applicationContext.getSharedPreferences(
    "nemotrade_signal_prefs_$safeUid",
    Context.MODE_PRIVATE
  )

  fun loadStrategyConfig(): SignalStrategyConfig {
    val raw = prefs.getString(KEY_STRATEGY, null) ?: return SignalStrategyConfig()
    return runCatching {
      val o = JSONObject(raw)
      val wlArr = o.optJSONArray("watchlist")
      val wl = buildList {
        if (wlArr != null) {
          for (i in 0 until wlArr.length()) {
            val s = wlArr.optString(i).trim().uppercase()
            if (s.isNotBlank()) add(s)
          }
        }
      }.ifEmpty { DEFAULT_SIGNAL_WATCHLIST }
      SignalStrategyConfig(
        strategyName = o.optString("strategyName", "Balanced AI").ifBlank { "Balanced AI" },
        timeframe = SignalTimeframe.fromInterval(o.optString("timeframe", "15m")),
        minConfidence = o.optInt("minConfidence", 72).coerceIn(50, 95),
        minRiskReward = o.optDouble("minRiskReward", 1.6).coerceIn(1.0, 5.0),
        atrSlMultiplier = o.optDouble("atrSlMultiplier", 1.5).coerceIn(0.6, 5.0),
        atrTpMultiplier = o.optDouble("atrTpMultiplier", 2.8).coerceIn(1.0, 10.0),
        watchlist = wl,
        scanIntervalSeconds = o.optInt("scanIntervalSeconds", 25).coerceIn(10, 180),
        autoTradeEnabled = o.optBoolean("autoTradeEnabled", false),
        executionMode = SignalExecutionMode.BINANCE_MAINNET
      )
    }.getOrDefault(SignalStrategyConfig())
  }

  fun saveStrategyConfig(cfg: SignalStrategyConfig) {
    val arr = JSONArray().apply { cfg.watchlist.forEach { put(it) } }
    val o = JSONObject()
      .put("strategyName", cfg.strategyName)
      .put("timeframe", cfg.timeframe.interval)
      .put("minConfidence", cfg.minConfidence)
      .put("minRiskReward", cfg.minRiskReward)
      .put("atrSlMultiplier", cfg.atrSlMultiplier)
      .put("atrTpMultiplier", cfg.atrTpMultiplier)
      .put("watchlist", arr)
      .put("scanIntervalSeconds", cfg.scanIntervalSeconds)
      .put("autoTradeEnabled", cfg.autoTradeEnabled)
    prefs.edit().putString(KEY_STRATEGY, o.toString()).apply()
  }

  fun loadRiskConfig(): SignalRiskConfig {
    val raw = prefs.getString(KEY_RISK, null) ?: return SignalRiskConfig()
    return runCatching {
      val o = JSONObject(raw)
      SignalRiskConfig(
        orderNotionalUsdt = o.optDouble("orderNotionalUsdt", 50.0).coerceAtLeast(5.0),
        maxTradeAmountUsdt = o.optDouble("maxTradeAmountUsdt", 250.0).coerceAtLeast(5.0),
        leverage = o.optInt("leverage", 5).coerceIn(1, 20),
        maxOpenPositions = o.optInt("maxOpenPositions", 3).coerceIn(1, 10),
        maxDailyLossUsdt = o.optDouble("maxDailyLossUsdt", 200.0).coerceAtLeast(5.0),
        duplicateCooldownSeconds = o.optInt("duplicateCooldownSeconds", 600).coerceIn(30, 7200),
        notificationsEnabled = o.optBoolean("notificationsEnabled", true)
      )
    }.getOrDefault(SignalRiskConfig())
  }

  fun saveRiskConfig(cfg: SignalRiskConfig) {
    val o = JSONObject()
      .put("orderNotionalUsdt", cfg.orderNotionalUsdt)
      .put("maxTradeAmountUsdt", cfg.maxTradeAmountUsdt)
      .put("leverage", cfg.leverage)
      .put("maxOpenPositions", cfg.maxOpenPositions)
      .put("maxDailyLossUsdt", cfg.maxDailyLossUsdt)
      .put("duplicateCooldownSeconds", cfg.duplicateCooldownSeconds)
      .put("notificationsEnabled", cfg.notificationsEnabled)
    prefs.edit().putString(KEY_RISK, o.toString()).apply()
  }

  companion object {
    private const val KEY_STRATEGY = "signal_live_strategy_v2"
    private const val KEY_RISK = "signal_live_risk_v2"
  }
}
