package com.example.modules.capitalprotection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.TradeNotificationDispatcher
import com.example.ui.notifications.TradeOpenSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CapitalProtectionViewModel(
  private val client: CapitalProtectionBackendClient
) : ViewModel() {

  private val _uiState = MutableStateFlow(CapitalProtectionUiState())
  val uiState: StateFlow<CapitalProtectionUiState> = _uiState.asStateFlow()

  private val notificationDispatcher by lazy {
    TradeNotificationDispatcher(client.prefsStore.applicationContext())
  }
  private val notifiedOpenIds = mutableSetOf<String>()
  private val notifiedCloseIds = mutableSetOf<String>()
  @Volatile private var notificationsEnabled = true

  init {
    viewModelScope.launch {
      client.prefsStore.notificationsEnabledFlow.collect { notificationsEnabled = it }
    }
    viewModelScope.launch {
      _uiState.collect { notifyTradeTransitions(it.state) }
    }
    refreshState(silent = true)
  }

  /**
   * Opens/closes are discovered from state snapshots (execute, reconcile
   * and refresh all funnel through here), including the first sync after
   * the app was closed. Persistent dedupe in the dispatcher keeps each
   * event to exactly one notification.
   */
  private fun notifyTradeTransitions(state: CpStateDto) {
    val now = System.currentTimeMillis()
    state.activePosition?.let { pos ->
      val key = pos.executionId.ifBlank { "${pos.symbol}|${pos.openedAtMs}" }
      if (notifiedOpenIds.add(key)) {
        notificationDispatcher.postOrderOpenedNotification(
          TradeOpenSummary(
            symbol = pos.symbol,
            positionSide = "LONG",
            leverage = 1,
            mode = "SPOT",
            source = "CAPITAL_PROTECTION",
            entryPrice = pos.entryPrice,
            quantity = pos.sellableQty.takeIf { it > 0.0 } ?: pos.filledBuyQty,
            stopLoss = pos.stopLoss.takeIf { it > 0.0 },
            takeProfit = pos.takeProfit.takeIf { it > 0.0 },
            orderId = pos.buyOrderId.takeIf { it.isNotBlank() },
            stopLossVerified = pos.slVerified,
            takeProfitVerified = pos.tpVerified,
            eventKey = "capital|open|$key",
            openedAtMs = pos.openedAtMs,
            destination = TradeNotificationDispatcher.DEST_CAPITAL_PROTECTION
          ),
          notificationsEnabled = notificationsEnabled
        )
      }
    }
    state.closedTrades
      .filter { it.closedAtMs > 0L && now - it.closedAtMs <= RECENT_CLOSE_WINDOW_MS }
      .sortedBy { it.closedAtMs }
      .takeLast(5)
      .forEach { trade ->
        val key = trade.executionId.ifBlank { "${trade.symbol}|${trade.openedAtMs}" }
        if (!notifiedCloseIds.add(key)) return@forEach
        if (notifiedOpenIds.add(key)) {
          notificationDispatcher.postOrderOpenedNotification(
            TradeOpenSummary(
              symbol = trade.symbol,
              positionSide = "LONG",
              leverage = 1,
              mode = "SPOT",
              source = "CAPITAL_PROTECTION",
              entryPrice = trade.entryPrice,
              quantity = trade.quantity,
              eventKey = "capital|open|$key",
              openedAtMs = trade.openedAtMs,
              destination = TradeNotificationDispatcher.DEST_CAPITAL_PROTECTION
            ),
            notificationsEnabled = notificationsEnabled
          )
        }
        val invested = trade.entryPrice * trade.quantity
        notificationDispatcher.postTradeClosedNotification(
          TradeCloseSummary(
            symbol = trade.symbol,
            positionSide = "LONG",
            leverage = 1,
            mode = "SPOT",
            entryPrice = trade.entryPrice,
            exitPrice = trade.exitPrice,
            quantity = trade.quantity,
            netPnlUsdt = trade.netRealizedPnlUsdt,
            roePct = if (invested > 0.0) trade.netRealizedPnlUsdt / invested * 100.0 else 0.0,
            totalFeesUsdt = trade.tradingFeesUsdt,
            durationMs = (trade.closedAtMs - trade.openedAtMs).coerceAtLeast(0L),
            closingReason = trade.exitReason.ifBlank { "Position Closed" },
            eventKey = "capital|close|$key",
            openedAtMs = trade.openedAtMs,
            closedAtMs = trade.closedAtMs,
            destination = TradeNotificationDispatcher.DEST_CAPITAL_PROTECTION
          ),
          notificationsEnabled = notificationsEnabled
        )
      }
  }

  private companion object {
    const val RECENT_CLOSE_WINDOW_MS: Long = 48L * 60L * 60L * 1000L
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null, errorMessage = null) }
  }

  fun refreshState(silent: Boolean = false) {
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          isLoading = if (silent) it.isLoading else true,
          errorMessage = if (silent) it.errorMessage else null
        )
      }
      client.fetchState()
        .onSuccess { st ->
          _uiState.update { it.copy(state = st, isLoading = false, errorMessage = null) }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(isLoading = false, errorMessage = if (silent) it.errorMessage else e.message)
          }
        }
    }
  }

  fun evaluateProposal(symbol: String, stopLoss: Double, takeProfit: Double) {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null, bannerMessage = null) }
      client.evaluate(CpProposalRequest(symbol.trim().uppercase(), stopLoss, takeProfit))
        .onSuccess { resp ->
          _uiState.update {
            it.copy(
              state = resp.state.copy(lastEvaluation = resp.evaluation),
              isActionInFlight = false,
              bannerMessage = "${resp.evaluation.decisionCode}: ${resp.evaluation.reason}"
            )
          }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(isActionInFlight = false, errorMessage = e.message ?: "Evaluation failed.")
          }
        }
    }
  }

  fun executeApprovedProposal(symbol: String, stopLoss: Double, takeProfit: Double) {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null, bannerMessage = null) }
      client.execute(CpProposalRequest(symbol.trim().uppercase(), stopLoss, takeProfit))
        .onSuccess { resp ->
          _uiState.update {
            it.copy(
              state = resp.state.copy(lastEvaluation = resp.evaluation),
              isActionInFlight = false,
              bannerMessage = if (resp.evaluation.approved) {
                "Order processed: ${resp.state.activePosition?.protectionNote ?: resp.evaluation.reason}"
              } else {
                "BLOCKED (${resp.evaluation.decisionCode}): ${resp.evaluation.reason}"
              }
            )
          }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(isActionInFlight = false, errorMessage = e.message ?: "Execution failed.")
          }
        }
    }
  }

  fun reconcileNow() {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null, bannerMessage = null) }
      client.reconcile()
        .onSuccess { resp ->
          _uiState.update {
            it.copy(
              state = resp.state,
              isActionInFlight = false,
              bannerMessage = "Reconcile (${resp.report.status}): ${resp.report.actionTaken}"
            )
          }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(isActionInFlight = false, errorMessage = e.message ?: "Reconciliation failed.")
          }
        }
    }
  }

  fun ackAllAlerts() {
    viewModelScope.launch {
      client.ackAlerts()
        .onSuccess { st ->
          _uiState.update { it.copy(state = st, bannerMessage = "Alerts acknowledged.") }
        }
        .onFailure { e ->
          _uiState.update { it.copy(errorMessage = e.message ?: "Failed to acknowledge alerts.") }
        }
    }
  }

  fun updateConfig(req: CpUpdateConfigRequest) {
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null, bannerMessage = null) }
      client.updateConfig(req)
        .onSuccess { st ->
          _uiState.update {
            it.copy(state = st, isActionInFlight = false, bannerMessage = "Risk policy updated (hard caps enforced server-side).")
          }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(isActionInFlight = false, errorMessage = e.message ?: "Failed to update risk policy.")
          }
        }
    }
  }
}
