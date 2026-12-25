package com.example.modules.autonomousengine

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.NotifModule
import com.example.ui.notifications.NotifType
import com.example.ui.notifications.TradeNotificationDispatcher
import com.example.ui.notifications.TradeOpenSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Isolated ViewModel for the Autonomous AI Trading Engine.
 * All Binance credentials, order execution, OCO verification, persistence, and recovery execute on the secure backend.
 */
class AutonomousEngineViewModel(
  private val client: AutonomousEngineBackendClient
) : ViewModel() {

  private val _uiState = MutableStateFlow(AutonomousEngineUiState())
  val uiState: StateFlow<AutonomousEngineUiState> = _uiState.asStateFlow()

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
    startPollingLoop()
  }

  /**
   * The backend executes autonomously, so opens/closes are discovered from
   * state snapshots (including the first sync after the app was closed).
   * The dispatcher's persistent dedupe makes each event notify once.
   */
  private fun notifyTradeTransitions(state: AutonomousSpotStateDto) {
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
            source = "AUTONOMOUS",
            entryPrice = pos.entryPrice,
            quantity = pos.quantity,
            stopLoss = pos.stopLoss.takeIf { it > 0.0 },
            takeProfit = pos.takeProfit.takeIf { it > 0.0 },
            orderId = pos.buyOrderId.takeIf { it.isNotBlank() },
            stopLossVerified = pos.slVerified,
            takeProfitVerified = pos.tpVerified,
            eventKey = "autonomous|open|$key",
            openedAtMs = pos.openedAtMs,
            destination = TradeNotificationDispatcher.DEST_AUTONOMOUS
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
        // If the whole trade happened while the app was closed, announce
        // the open first (dedupe suppresses it if it was already sent).
        if (notifiedOpenIds.add(key)) {
          notificationDispatcher.postOrderOpenedNotification(
            TradeOpenSummary(
              symbol = trade.symbol,
              positionSide = "LONG",
              leverage = 1,
              mode = "SPOT",
              source = "AUTONOMOUS",
              entryPrice = trade.entryPrice,
              quantity = trade.quantity,
              orderId = trade.buyOrderId.takeIf { it.isNotBlank() },
              eventKey = "autonomous|open|$key",
              openedAtMs = trade.openedAtMs,
              destination = TradeNotificationDispatcher.DEST_AUTONOMOUS
            ),
            notificationsEnabled = notificationsEnabled
          )
        }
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
            roePct = trade.pnlPct,
            totalFeesUsdt = trade.tradingFeesUsdt,
            durationMs = trade.durationMs,
            closingReason = trade.exitReason.ifBlank { "Position Closed" },
            eventKey = "autonomous|close|$key",
            orderId = trade.sellOrderId.takeIf { it.isNotBlank() },
            openedAtMs = trade.openedAtMs,
            closedAtMs = trade.closedAtMs,
            destination = TradeNotificationDispatcher.DEST_AUTONOMOUS
          ),
          notificationsEnabled = notificationsEnabled
        )
      }
  }

  private companion object {
    const val RECENT_CLOSE_WINDOW_MS: Long = 48L * 60L * 60L * 1000L
  }

  private fun startPollingLoop() {
    viewModelScope.launch {
      while (isActive) {
        refreshAll(silent = true)
        delay(12_000L)
      }
    }
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }

  fun refreshAll(silent: Boolean = false) {
    viewModelScope.launch {
      _uiState.update {
        it.copy(isLoading = if (silent) it.isLoading else true, errorMessage = if (silent) it.errorMessage else null)
      }
      val stateRes = client.fetchState()
      val accRes = client.fetchAccount()
      val err = stateRes.exceptionOrNull()?.message ?: accRes.exceptionOrNull()?.message
      _uiState.update { curr ->
        curr.copy(
          state = stateRes.getOrElse { curr.state },
          account = accRes.getOrElse { curr.account },
          isLoading = false,
          errorMessage = err
        )
      }
    }
  }

  fun startEngine() {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null, bannerMessage = null) }
      val res = client.start()
      res.onSuccess { st ->
        _uiState.update {
          it.copy(
            isActionInFlight = false,
            state = st,
            bannerMessage = "Autonomous Spot engine STARTED (mode=${st.controlMode}, state=${st.lifecycleState})."
          )
        }
        refreshAll(silent = true)
      }.onFailure { e ->
        _uiState.update { it.copy(isActionInFlight = false, errorMessage = e.message ?: "Failed to start engine.") }
      }
    }
  }

  fun stopEngine() {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null, bannerMessage = null) }
      val res = client.stop()
      res.onSuccess { st ->
        _uiState.update {
          it.copy(
            isActionInFlight = false,
            state = st,
            bannerMessage = if (st.activePosition != null) {
              "Engine STOPPED — new entries paused while ${st.activePosition.symbol} remains protected."
            } else {
              "Engine STOPPED — no new entries will be opened."
            }
          )
        }
      }.onFailure { e ->
        _uiState.update { it.copy(isActionInFlight = false, errorMessage = e.message ?: "Failed to stop engine.") }
      }
    }
  }

  fun emergencyStop() {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null, bannerMessage = "EMERGENCY STOP running — cancelling pending orders and closing exposure…") }
      val res = client.emergencyStop()
      res.onSuccess { st ->
        _uiState.update {
          it.copy(
            isActionInFlight = false,
            state = st,
            bannerMessage = if (st.activePosition == null && st.pendingOrder == null) {
              "EMERGENCY STOP completed — all pending entries cancelled & exposure closed."
            } else {
              "EMERGENCY STOP active — recovery will complete remaining cancel/exit on Binance."
            }
          )
        }
        notificationDispatcher.postGenericNotification(
          idKey = "emergency_stop_result_autonomous_${st.activePosition?.symbol ?: "none"}_${st.pendingOrder?.symbol ?: "none"}",
          title = "EMERGENCY STOP",
          body = _uiState.value.bannerMessage ?: "Emergency stop finished.",
          notificationsEnabled = notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_AUTONOMOUS,
          module = NotifModule.AUTONOMOUS,
          type = NotifType.PROTECTION
        )
        refreshAll(silent = true)
      }.onFailure { e ->
        _uiState.update { it.copy(isActionInFlight = false, errorMessage = "EMERGENCY STOP failed — auto may still be running and exposure may remain open: ${e.message ?: "unknown error"}. Close manually on Binance.") }
      }
    }
  }

  fun tickNow() {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null) }
      val res = client.tick()
      res.onSuccess { st ->
        _uiState.update {
          it.copy(
            isActionInFlight = false,
            state = st,
            bannerMessage = "Cycle completed → state=${st.lifecycleState}."
          )
        }
        refreshAll(silent = true)
      }.onFailure { e ->
        _uiState.update { it.copy(isActionInFlight = false, errorMessage = e.message ?: "Cycle tick failed.") }
      }
    }
  }

  fun recoverNow() {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null) }
      val res = client.recover()
      res.onSuccess { st ->
        _uiState.update {
          it.copy(
            isActionInFlight = false,
            state = st,
            bannerMessage = "Recovered & verified with Binance → state=${st.lifecycleState}."
          )
        }
        refreshAll(silent = true)
      }.onFailure { e ->
        _uiState.update { it.copy(isActionInFlight = false, errorMessage = e.message ?: "Recovery failed.") }
      }
    }
  }

  fun updateConfig(req: UpdateAutonomousConfigRequest) {
    if (_uiState.value.isActionInFlight) return
    viewModelScope.launch {
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null) }
      val res = client.updateConfig(req)
      res.onSuccess { st ->
        _uiState.update {
          it.copy(
            isActionInFlight = false,
            state = st,
            bannerMessage = "Autonomous Spot risk rules updated on backend."
          )
        }
      }.onFailure { e ->
        _uiState.update { it.copy(isActionInFlight = false, errorMessage = e.message ?: "Failed to save config.") }
      }
    }
  }
}
