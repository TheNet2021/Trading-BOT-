package com.example.modules.quicktrading

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class QuickTradingStore(context: Context, userId: String) {
  private val safeUid = userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
  private val prefs = context.applicationContext.getSharedPreferences(
    "nemotrade_quick_trading_$safeUid",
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
        balanceUsdt = obj.optDouble("balanceUsdt", 1000.0).coerceAtLeast(0.0),
        defaultStakeUsdt = obj.optDouble("defaultStakeUsdt", 25.0).coerceAtLeast(1.0),
        payoutRate = obj.optDouble("payoutRate", 0.85).coerceIn(0.50, 0.98),
        defaultDuration = QuickTradeDuration.fromLabel(obj.optString("defaultDuration", "1m")),
        selectedSymbol = obj.optString("selectedSymbol", "BTCUSDT").ifBlank { "BTCUSDT" },
        autoTradeEnabled = obj.optBoolean("autoTradeEnabled", false),
        minAutoConfidence = obj.optInt("minAutoConfidence", 74).coerceIn(55, 95),
        maxConcurrentTrades = obj.optInt("maxConcurrentTrades", 3).coerceIn(1, 10),
        maxStakePerTradeUsdt = obj.optDouble("maxStakePerTradeUsdt", 250.0).coerceAtLeast(10.0),
        maxDailyLossUsdt = obj.optDouble("maxDailyLossUsdt", 200.0).coerceAtLeast(10.0),
        cooldownSeconds = obj.optInt("cooldownSeconds", 20).coerceIn(5, 300),
        notificationsEnabled = obj.optBoolean("notificationsEnabled", true),
        favoritePairs = pairs
      )
    }.getOrDefault(QuickTradingConfig())
  }

  fun saveConfig(config: QuickTradingConfig) {
    val pairsArr = JSONArray().apply { config.favoritePairs.forEach { put(it) } }
    val obj = JSONObject()
      .put("balanceUsdt", config.balanceUsdt)
      .put("defaultStakeUsdt", config.defaultStakeUsdt)
      .put("payoutRate", config.payoutRate)
      .put("defaultDuration", config.defaultDuration.label)
      .put("selectedSymbol", config.selectedSymbol)
      .put("autoTradeEnabled", config.autoTradeEnabled)
      .put("minAutoConfidence", config.minAutoConfidence)
      .put("maxConcurrentTrades", config.maxConcurrentTrades)
      .put("maxStakePerTradeUsdt", config.maxStakePerTradeUsdt)
      .put("maxDailyLossUsdt", config.maxDailyLossUsdt)
      .put("cooldownSeconds", config.cooldownSeconds)
      .put("notificationsEnabled", config.notificationsEnabled)
      .put("favoritePairs", pairsArr)
    prefs.edit().putString(KEY_CONFIG, obj.toString()).apply()
  }

  fun loadActiveTrades(): List<QuickTradeRecord> = loadTradeList(KEY_ACTIVE)

  fun saveActiveTrades(trades: List<QuickTradeRecord>) = saveTradeList(KEY_ACTIVE, trades)

  fun loadHistory(): List<QuickTradeRecord> = loadTradeList(KEY_HISTORY)

  fun saveHistory(trades: List<QuickTradeRecord>) = saveTradeList(KEY_HISTORY, trades.take(200))

  private fun loadTradeList(key: String): List<QuickTradeRecord> {
    val raw = prefs.getString(key, null) ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          add(
            QuickTradeRecord(
              id = o.optString("id"),
              symbol = o.optString("symbol", "BTCUSDT"),
              direction = runCatching { QuickDirection.valueOf(o.optString("direction", "UP")) }.getOrDefault(QuickDirection.UP),
              duration = QuickTradeDuration.fromLabel(o.optString("duration", "1m")),
              stakeUsdt = o.optDouble("stakeUsdt", 0.0),
              payoutRate = o.optDouble("payoutRate", 0.85),
              entryPrice = o.optDouble("entryPrice", 0.0),
              exitPrice = if (o.has("exitPrice") && !o.isNull("exitPrice")) o.optDouble("exitPrice") else null,
              openedAtMs = o.optLong("openedAtMs", 0L),
              expiresAtMs = o.optLong("expiresAtMs", 0L),
              closedAtMs = if (o.has("closedAtMs") && !o.isNull("closedAtMs")) o.optLong("closedAtMs") else null,
              status = runCatching { QuickTradeStatus.valueOf(o.optString("status", "ACTIVE")) }.getOrDefault(QuickTradeStatus.ACTIVE),
              pnlUsdt = o.optDouble("pnlUsdt", 0.0),
              source = o.optString("source", "MANUAL"),
              mode = QuickExecutionMode.SIMULATION,
              aiConfidence = o.optInt("aiConfidence", 0),
              aiRationale = o.optString("aiRationale", "")
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  private fun saveTradeList(key: String, trades: List<QuickTradeRecord>) {
    val arr = JSONArray()
    trades.forEach { t ->
      val o = JSONObject()
        .put("id", t.id)
        .put("symbol", t.symbol)
        .put("direction", t.direction.name)
        .put("duration", t.duration.label)
        .put("stakeUsdt", t.stakeUsdt)
        .put("payoutRate", t.payoutRate)
        .put("entryPrice", t.entryPrice)
        .put("exitPrice", t.exitPrice ?: JSONObject.NULL)
        .put("openedAtMs", t.openedAtMs)
        .put("expiresAtMs", t.expiresAtMs)
        .put("closedAtMs", t.closedAtMs ?: JSONObject.NULL)
        .put("status", t.status.name)
        .put("pnlUsdt", t.pnlUsdt)
        .put("source", t.source)
        .put("mode", t.mode.name)
        .put("aiConfidence", t.aiConfidence)
        .put("aiRationale", t.aiRationale)
      arr.put(o)
    }
    prefs.edit().putString(key, arr.toString()).apply()
  }

  companion object {
    private const val KEY_CONFIG = "config_v1"
    private const val KEY_ACTIVE = "active_trades_v1"
    private const val KEY_HISTORY = "history_v1"
  }
}
