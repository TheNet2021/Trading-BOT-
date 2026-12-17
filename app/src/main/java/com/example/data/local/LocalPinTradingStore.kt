package com.example.data.local

import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.BacktestReport
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.JournalEntry
import com.example.data.model.OpenOrder
import com.example.data.model.PriceAlert
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.model.TradingStrategy
import com.example.data.model.UserProfile
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

object LocalPinSession {
  const val LOCAL_PIN_USER_ID = "local_pin_1995"
  const val ACCESS_PIN_CODE = "1995"

  fun isValidAccessPin(input: String): Boolean = input.trim() == ACCESS_PIN_CODE
  fun isLocalUser(userId: String): Boolean = userId == LOCAL_PIN_USER_ID
}

object LocalPinTradingStore {
  val profile = MutableStateFlow(
    UserProfile(userId = LocalPinSession.LOCAL_PIN_USER_ID, displayName = "Trader (PIN 1995)", email = "Local PIN Session")
  )
  val tradingConfig = MutableStateFlow(TradingConfig(userId = LocalPinSession.LOCAL_PIN_USER_ID))
  val aiConfig = MutableStateFlow(AiConfig(userId = LocalPinSession.LOCAL_PIN_USER_ID))
  val binanceStatus = MutableStateFlow(BinanceStatus(userId = LocalPinSession.LOCAL_PIN_USER_ID))
  val engineState = MutableStateFlow(EngineState(userId = LocalPinSession.LOCAL_PIN_USER_ID))

  val positions = MutableStateFlow<List<SpotPosition>>(emptyList())
  val trades = MutableStateFlow<List<TradeRecord>>(emptyList())
  val decisions = MutableStateFlow<List<AiDecisionLog>>(emptyList())
  val backtests = MutableStateFlow<List<BacktestReport>>(emptyList())
  val orders = MutableStateFlow<List<OpenOrder>>(emptyList())
  val alerts = MutableStateFlow<List<PriceAlert>>(emptyList())
  val journal = MutableStateFlow<List<JournalEntry>>(emptyList())
  val strategies = MutableStateFlow<List<TradingStrategy>>(emptyList())

  private fun newId(prefix: String): String = "${prefix}_${UUID.randomUUID().toString().take(8)}"

  fun ensureInitialized(displayName: String, email: String) {
    profile.update { cur ->
      cur.copy(
        userId = LocalPinSession.LOCAL_PIN_USER_ID,
        displayName = displayName.ifBlank { "Trader (PIN 1995)" },
        email = email.ifBlank { "Local PIN Session" },
        updatedAt = Timestamp.now()
      )
    }
  }

  fun updateUserSettings(language: String?, backendBaseUrl: String?, liveModeUnlocked: Boolean?) {
    profile.update { cur ->
      cur.copy(
        language = language?.let { if (it == "ar") "ar" else "en" } ?: cur.language,
        backendBaseUrl = backendBaseUrl?.trim()?.take(300) ?: cur.backendBaseUrl,
        liveModeUnlocked = liveModeUnlocked ?: cur.liveModeUnlocked,
        updatedAt = Timestamp.now()
      )
    }
  }

  fun updateTradingConfig(cfg: TradingConfig) {
    tradingConfig.value = cfg.copy(
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      allocatedCapitalUsdt = cfg.allocatedCapitalUsdt.coerceIn(0.0, 10_000_000.0),
      maxRiskPerTradePct = cfg.maxRiskPerTradePct.coerceIn(0.1, 10.0),
      maxDailyLossPct = cfg.maxDailyLossPct.coerceIn(0.5, 25.0),
      maxOpenPositions = cfg.maxOpenPositions.coerceIn(1L, 20L),
      maxExposurePct = cfg.maxExposurePct.coerceIn(5.0, 100.0),
      minRiskRewardRatio = cfg.minRiskRewardRatio.coerceIn(1.0, 10.0),
      stopLossDefaultPct = cfg.stopLossDefaultPct.coerceIn(0.3, 15.0),
      takeProfitDefaultPct = cfg.takeProfitDefaultPct.coerceIn(0.5, 50.0),
      marketCategory = "FUTURES",
      futuresLeverage = if (cfg.noLeverageMode) 1L else cfg.futuresLeverage.coerceIn(1L, 20L),
      noLeverageMode = cfg.noLeverageMode,
      futuresMarginType = if (cfg.futuresMarginType == "CROSSED") "CROSSED" else "ISOLATED",
      watchlistPairs = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().take(15),
      updatedAt = Timestamp.now()
    )
  }

  fun updateAiConfig(cfg: AiConfig) {
    aiConfig.value = cfg.copy(
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      modelId = cfg.modelId.take(120).ifBlank { "gemini-4-hydrogen" },
      endpointHost = cfg.endpointHost.take(180).ifBlank { "firebase-ai-logic" },
      temperature = cfg.temperature.coerceIn(0.0, 1.0),
      analysisIntervalSec = cfg.analysisIntervalSec.coerceIn(15L, 3600L),
      minConfidence = cfg.minConfidence.coerceIn(0.5, 0.99),
      lastLatencyMs = cfg.lastLatencyMs.coerceIn(0L, 120_000L),
      updatedAt = Timestamp.now()
    )
  }

  fun updateBinanceStatus(status: BinanceStatus) {
    binanceStatus.value = status.copy(
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      updatedAt = Timestamp.now()
    )
  }

  fun updateEngineState(
    status: String,
    activeMode: String,
    allocatedUsedUsdt: Double,
    dailyPnlUsdt: Double,
    totalRealizedPnlUsdt: Double,
    openPositionsCount: Long,
    cycleCount: Long,
    lastActionSummary: String
  ) {
    engineState.value = engineState.value.copy(
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      status = status,
      activeMode = activeMode,
      allocatedUsedUsdt = allocatedUsedUsdt.coerceAtLeast(0.0),
      dailyPnlUsdt = dailyPnlUsdt,
      totalRealizedPnlUsdt = totalRealizedPnlUsdt,
      openPositionsCount = openPositionsCount.coerceIn(0L, 100L),
      cycleCount = cycleCount.coerceAtLeast(0L),
      lastActionSummary = lastActionSummary.take(300),
      lastCycleTimestampMs = System.currentTimeMillis(),
      updatedAt = Timestamp.now()
    )
  }

  fun recordDecision(log: AiDecisionLog): String {
    val id = newId("dec")
    val now = Timestamp.now()
    val item = log.copy(
      id = id,
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      symbol = log.symbol.take(20),
      confidence = log.confidence.coerceIn(0.0, 1.0),
      technicalSummary = log.technicalSummary.take(600).ifBlank { "Market scanned." },
      reasoning = log.reasoning.take(1200).ifBlank { "Quantitative evaluation completed." },
      createdAt = now,
      updatedAt = now
    )
    decisions.update { listOf(item) + it }
    return id
  }

  fun openPositionAndTrade(position: SpotPosition, trade: TradeRecord) {
    val now = Timestamp.now()
    val posItem = position.copy(
      id = newId("pos"),
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      status = "OPEN",
      createdAt = now,
      updatedAt = now
    )
    val tradeItem = trade.copy(
      id = newId("trd"),
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      createdAt = now,
      updatedAt = now
    )
    positions.update { listOf(posItem) + it }
    trades.update { listOf(tradeItem) + it }
  }

  fun closePositionAndRecordTrade(position: SpotPosition, exitPrice: Double, terminalStatus: String): Double {
    val isShort = position.positionSide.equals("SHORT", ignoreCase = true)
    val feeRate = 0.0004
    val fee = (position.quantity * exitPrice) * feeRate
    val grossPnl = if (isShort) {
      (position.entryPrice - exitPrice) * position.quantity
    } else {
      (exitPrice - position.entryPrice) * position.quantity
    }
    val realized = grossPnl - fee
    val now = Timestamp.now()
    positions.update { list ->
      list.map { p ->
        if (p.id == position.id) p.copy(currentPrice = exitPrice, unrealizedPnlUsdt = realized, status = terminalStatus, updatedAt = now)
        else p
      }
    }
    val exitTrade = TradeRecord(
      id = newId("trd"),
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      symbol = position.symbol,
      side = if (isShort) "BUY" else "SELL",
      mode = position.mode,
      marketCategory = position.marketCategory,
      positionSide = position.positionSide,
      leverage = position.leverage,
      orderType = "MARKET",
      quantity = position.quantity,
      price = exitPrice,
      notionalUsdt = position.quantity * exitPrice,
      feeUsdt = fee,
      realizedPnlUsdt = realized,
      binanceOrderId = "${position.mode}-EXIT-${System.currentTimeMillis()}",
      decisionId = "risk_exit",
      status = if (position.mode == "PAPER") "SIMULATED" else "FILLED",
      createdAt = now,
      updatedAt = now
    )
    trades.update { listOf(exitTrade) + it }
    return realized
  }

  fun recordVerifiedClosedTrade(trade: TradeRecord) {
    val now = Timestamp.now()
    val cleanOrderId = trade.binanceOrderId.ifBlank { "CLOSE-${trade.symbol}-${System.currentTimeMillis()}" }
    val existing = trades.value
    if (existing.any { it.binanceOrderId.equals(cleanOrderId, ignoreCase = true) }) return
    val item = trade.copy(
      id = newId("trd"),
      userId = LocalPinSession.LOCAL_PIN_USER_ID,
      binanceOrderId = cleanOrderId.take(80),
      decisionId = trade.decisionId.ifBlank { "risk_exit" }.take(128),
      createdAt = trade.createdAt ?: now,
      updatedAt = now
    )
    trades.update { listOf(item) + it }
  }

  fun updatePositionsMarkToMarket(updates: List<Triple<String, Double, Double>>) {
    if (updates.isEmpty()) return
    val map = updates.associateBy { it.first }
    val now = Timestamp.now()
    positions.update { list ->
      list.map { p ->
        val upd = map[p.id] ?: return@map p
        p.copy(currentPrice = upd.second, unrealizedPnlUsdt = upd.third, updatedAt = now)
      }
    }
  }

  fun updatePositionStopLoss(positionId: String, newStopLoss: Double, newTakeProfit: Double? = null) {
    val now = Timestamp.now()
    positions.update { list ->
      list.map { p ->
        if (p.id == positionId) {
          p.copy(
            stopLoss = newStopLoss,
            takeProfit = newTakeProfit?.takeIf { it > 0.0 } ?: p.takeProfit,
            updatedAt = now
          )
        } else p
      }
    }
  }

  fun saveBacktestReport(report: BacktestReport) {
    val now = Timestamp.now()
    backtests.update {
      listOf(
        report.copy(
          id = newId("bt"),
          userId = LocalPinSession.LOCAL_PIN_USER_ID,
          createdAt = now,
          updatedAt = now
        )
      ) + it
    }
  }

  fun promoteBacktestToPaper(backtestId: String) {
    val now = Timestamp.now()
    backtests.update { list ->
      list.map { b ->
        if (b.id == backtestId) b.copy(promotedToPaper = true, notes = "Promoted to Paper Trading validation queue (never auto-deployed to Live).", updatedAt = now)
        else b
      }
    }
  }

  fun createOpenOrder(order: OpenOrder): String {
    val id = newId("ord")
    val now = Timestamp.now()
    orders.update { listOf(order.copy(id = id, userId = LocalPinSession.LOCAL_PIN_USER_ID, status = "OPEN", createdAt = now, updatedAt = now)) + it }
    return id
  }

  fun updateOrderStatus(orderId: String, newStatus: String) {
    val now = Timestamp.now()
    orders.update { list -> list.map { if (it.id == orderId) it.copy(status = newStatus, updatedAt = now) else it } }
  }

  fun createPriceAlert(alert: PriceAlert): String {
    val id = newId("alt")
    val now = Timestamp.now()
    alerts.update {
      listOf(
        alert.copy(
          id = id,
          userId = LocalPinSession.LOCAL_PIN_USER_ID,
          condition = if (alert.condition == "BELOW") "BELOW" else "ABOVE",
          active = true,
          triggeredAtMs = 0L,
          createdAt = now,
          updatedAt = now
        )
      ) + it
    }
    return id
  }

  fun markAlertTriggered(alertId: String, triggeredMs: Long) {
    val now = Timestamp.now()
    alerts.update { list -> list.map { if (it.id == alertId) it.copy(active = false, triggeredAtMs = triggeredMs, updatedAt = now) else it } }
  }

  fun deleteAlert(alertId: String) {
    alerts.update { list -> list.filterNot { it.id == alertId } }
  }

  fun saveJournalEntry(entry: JournalEntry) {
    val now = Timestamp.now()
    journal.update {
      listOf(
        entry.copy(
          id = newId("jrn"),
          userId = LocalPinSession.LOCAL_PIN_USER_ID,
          symbol = entry.symbol.take(20).ifBlank { "BTCUSDT" },
          side = if (entry.side == "SELL") "SELL" else "BUY",
          createdAt = now,
          updatedAt = now
        )
      ) + it
    }
  }

  fun deleteJournalEntry(entryId: String) {
    journal.update { list -> list.filterNot { it.id == entryId } }
  }

  fun saveStrategy(strategy: TradingStrategy) {
    val now = Timestamp.now()
    strategies.update {
      listOf(
        strategy.copy(
          id = newId("str"),
          userId = LocalPinSession.LOCAL_PIN_USER_ID,
          name = strategy.name.take(80).ifBlank { "Custom Futures Strategy" },
          createdAt = now,
          updatedAt = now
        )
      ) + it
    }
  }

  fun toggleStrategyActive(strategyId: String, active: Boolean) {
    val now = Timestamp.now()
    strategies.update { list -> list.map { if (it.id == strategyId) it.copy(active = active, updatedAt = now) else it } }
  }

  fun deleteStrategy(strategyId: String) {
    strategies.update { list -> list.filterNot { it.id == strategyId } }
  }
}
