package com.example.modules.autonomousengine

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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

  init {
    startPollingLoop()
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
      _uiState.update { it.copy(isActionInFlight = true, errorMessage = null, bannerMessage = null) }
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
        refreshAll(silent = true)
      }.onFailure { e ->
        _uiState.update { it.copy(isActionInFlight = false, errorMessage = e.message ?: "Emergency stop failed.") }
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
