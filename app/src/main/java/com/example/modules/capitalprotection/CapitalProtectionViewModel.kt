package com.example.modules.capitalprotection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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

  init {
    refreshState(silent = true)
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
