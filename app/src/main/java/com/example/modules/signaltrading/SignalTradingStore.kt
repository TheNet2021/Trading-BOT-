package com.example.modules.signaltrading

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class SignalTradingStore(context: Context, userId: String) {
  private val safeUid = userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
  private val prefs = context.applicationContext.getSharedPreferences(
    "nemotrade_signal_trading_$safeUid",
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
        minConfidence = o.optInt("minConfidence", 70).coerceIn(50, 95),
        minRiskReward = o.optDouble("minRiskReward", 1.6).coerceIn(1.0, 5.0),
        atrSlMultiplier = o.optDouble("atrSlMultiplier", 1.5).coerceIn(0.6, 5.0),
        atrTpMultiplier = o.optDouble("atrTpMultiplier", 2.8).coerceIn(1.0, 10.0),
        watchlist = wl,
        scanIntervalSeconds = o.optInt("scanIntervalSeconds", 25).coerceIn(10, 180),
        autoTradeEnabled = o.optBoolean("autoTradeEnabled", false),
        executionMode = SignalExecutionMode.fromName(o.optString("executionMode", "SIMULATION"))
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
      .put("executionMode", cfg.executionMode.name)
    prefs.edit().putString(KEY_STRATEGY, o.toString()).apply()
  }

  fun loadRiskConfig(): SignalRiskConfig {
    val raw = prefs.getString(KEY_RISK, null) ?: return SignalRiskConfig()
    return runCatching {
      val o = JSONObject(raw)
      SignalRiskConfig(
        virtualBalanceUsdt = o.optDouble("virtualBalanceUsdt", 5000.0).coerceAtLeast(0.0),
        orderNotionalUsdt = o.optDouble("orderNotionalUsdt", 100.0).coerceAtLeast(5.0),
        leverage = o.optInt("leverage", 5).coerceIn(1, 20),
        maxOpenPositions = o.optInt("maxOpenPositions", 3).coerceIn(1, 10),
        maxDailyLossUsdt = o.optDouble("maxDailyLossUsdt", 250.0).coerceAtLeast(10.0),
        duplicateCooldownMinutes = o.optInt("duplicateCooldownMinutes", 15).coerceIn(1, 240),
        notificationsEnabled = o.optBoolean("notificationsEnabled", true)
      )
    }.getOrDefault(SignalRiskConfig())
  }

  fun saveRiskConfig(cfg: SignalRiskConfig) {
    val o = JSONObject()
      .put("virtualBalanceUsdt", cfg.virtualBalanceUsdt)
      .put("orderNotionalUsdt", cfg.orderNotionalUsdt)
      .put("leverage", cfg.leverage)
      .put("maxOpenPositions", cfg.maxOpenPositions)
      .put("maxDailyLossUsdt", cfg.maxDailyLossUsdt)
      .put("duplicateCooldownMinutes", cfg.duplicateCooldownMinutes)
      .put("notificationsEnabled", cfg.notificationsEnabled)
    prefs.edit().putString(KEY_RISK, o.toString()).apply()
  }

  fun loadOpenPositions(): List<SignalPosition> {
    val raw = prefs.getString(KEY_POSITIONS, null) ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          add(
            SignalPosition(
              id = o.optString("id"),
              signalId = o.optString("signalId"),
              symbol = o.optString("symbol"),
              side = o.optString("side", "LONG"),
              mode = SignalExecutionMode.fromName(o.optString("mode", "SIMULATION")),
              entryPrice = o.optDouble("entryPrice", 0.0),
              markPrice = o.optDouble("markPrice", 0.0),
              quantity = o.optDouble("quantity", 0.0),
              notionalUsdt = o.optDouble("notionalUsdt", 0.0),
              leverage = o.optInt("leverage", 5),
              stopLoss = o.optDouble("stopLoss", 0.0),
              takeProfit = o.optDouble("takeProfit", 0.0),
              unrealizedPnlUsdt = o.optDouble("unrealizedPnlUsdt", 0.0),
              openedAtMs = o.optLong("openedAtMs", 0L),
              orderId = o.optString("orderId").takeIf { it.isNotBlank() && it != "null" },
              stopLossVerified = o.optBoolean("stopLossVerified", false),
              takeProfitVerified = o.optBoolean("takeProfitVerified", false)
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  fun saveOpenPositions(positions: List<SignalPosition>) {
    val arr = JSONArray()
    positions.forEach { p ->
      val o = JSONObject()
        .put("id", p.id)
        .put("signalId", p.signalId)
        .put("symbol", p.symbol)
        .put("side", p.side)
        .put("mode", p.mode.name)
        .put("entryPrice", p.entryPrice)
        .put("markPrice", p.markPrice)
        .put("quantity", p.quantity)
        .put("notionalUsdt", p.notionalUsdt)
        .put("leverage", p.leverage)
        .put("stopLoss", p.stopLoss)
        .put("takeProfit", p.takeProfit)
        .put("unrealizedPnlUsdt", p.unrealizedPnlUsdt)
        .put("openedAtMs", p.openedAtMs)
        .put("orderId", p.orderId ?: JSONObject.NULL)
        .put("stopLossVerified", p.stopLossVerified)
        .put("takeProfitVerified", p.takeProfitVerified)
      arr.put(o)
    }
    prefs.edit().putString(KEY_POSITIONS, arr.toString()).apply()
  }

  fun loadHistory(): List<SignalHistoryRecord> {
    val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          add(
            SignalHistoryRecord(
              id = o.optString("id"),
              symbol = o.optString("symbol"),
              side = o.optString("side", "LONG"),
              mode = SignalExecutionMode.fromName(o.optString("mode", "SIMULATION")),
              entryPrice = o.optDouble("entryPrice", 0.0),
              exitPrice = o.optDouble("exitPrice", 0.0),
              quantity = o.optDouble("quantity", 0.0),
              notionalUsdt = o.optDouble("notionalUsdt", 0.0),
              leverage = o.optInt("leverage", 5),
              netPnlUsdt = o.optDouble("netPnlUsdt", 0.0),
              roePct = o.optDouble("roePct", 0.0),
              closeReason = o.optString("closeReason", "MANUAL_CLOSE"),
              openedAtMs = o.optLong("openedAtMs", 0L),
              closedAtMs = o.optLong("closedAtMs", 0L),
              orderId = o.optString("orderId").takeIf { it.isNotBlank() && it != "null" }
            )
          )
        }
      }
    }.getOrDefault(emptyList())
  }

  fun saveHistory(history: List<SignalHistoryRecord>) {
    val arr = JSONArray()
    history.take(200).forEach { h ->
      val o = JSONObject()
        .put("id", h.id)
        .put("symbol", h.symbol)
        .put("side", h.side)
        .put("mode", h.mode.name)
        .put("entryPrice", h.entryPrice)
        .put("exitPrice", h.exitPrice)
        .put("quantity", h.quantity)
        .put("notionalUsdt", h.notionalUsdt)
        .put("leverage", h.leverage)
        .put("netPnlUsdt", h.netPnlUsdt)
        .put("roePct", h.roePct)
        .put("closeReason", h.closeReason)
        .put("openedAtMs", h.openedAtMs)
        .put("closedAtMs", h.closedAtMs)
        .put("orderId", h.orderId ?: JSONObject.NULL)
      arr.put(o)
    }
    prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
  }

  companion object {
    private const val KEY_STRATEGY = "strategy_v1"
    private const val KEY_RISK = "risk_v1"
    private const val KEY_POSITIONS = "positions_v1"
    private const val KEY_HISTORY = "history_v1"
  }
}
