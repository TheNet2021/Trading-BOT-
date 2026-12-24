package com.example.modules.marketintelligence

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Isolated ViewModel for the read-only AI Market Intelligence Engine scanner.
 * Scans eligible Binance Spot pairs and forwards selected candidates to the
 * independent Risk Engine without ever executing exchange orders directly.
 */
class MarketIntelligenceViewModel(
  private val client: MarketIntelligenceBackendClient
) : ViewModel() {

  private val _uiState = MutableStateFlow(MarketIntelligenceUiState())
  val uiState: StateFlow<MarketIntelligenceUiState> = _uiState.asStateFlow()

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

  fun runScan() {
    if (_uiState.value.isScanning) return
    viewModelScope.launch {
      _uiState.update { it.copy(isScanning = true, errorMessage = null, bannerMessage = null) }
      client.runScan()
        .onSuccess { st ->
          val scan = st.lastScan
          val msg = if (scan != null) {
            "Scan complete: ${scan.eligibleCount} eligible, ${scan.duplicateCount} dedup, ${scan.rejectedCount} rejected (no orders executed)."
          } else {
            "Scan complete."
          }
          _uiState.update {
            it.copy(
              state = st,
              isScanning = false,
              bannerMessage = msg
            )
          }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(isScanning = false, errorMessage = e.message ?: "Market Intelligence scan failed.")
          }
        }
    }
  }

  fun submitCandidateToRiskEngine(candidateId: String) {
    if (_uiState.value.submittingCandidateId != null) return
    viewModelScope.launch {
      _uiState.update {
        it.copy(submittingCandidateId = candidateId, errorMessage = null, bannerMessage = null)
      }
      client.submitToRisk(candidateId)
        .onSuccess { resp ->
          val h = resp.handoff
          _uiState.update {
            it.copy(
              state = resp.state,
              submittingCandidateId = null,
              bannerMessage = "Risk Engine ${if (h.approved) "APPROVED" else "REJECTED"} ${h.symbol}: ${h.reason}"
            )
          }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(
              submittingCandidateId = null,
              errorMessage = e.message ?: "Failed to submit candidate to Risk Engine."
            )
          }
        }
    }
  }

  fun runCalibration(symbol: String, timeframe: String) {
    if (_uiState.value.isCalibrating) return
    viewModelScope.launch {
      _uiState.update { it.copy(isCalibrating = true, errorMessage = null, bannerMessage = null) }
      client.runCalibration(symbol, timeframe)
        .onSuccess { cal ->
          _uiState.update { curr ->
            curr.copy(
              state = curr.state.copy(lastCalibration = cal),
              isCalibrating = false,
              bannerMessage = "Calibration done for ${cal.symbol} (${cal.timeframe}): Brier=${"%.3f".format(cal.brierScore)}, ECE=${"%.1f".format(cal.expectedCalibrationErrorPct)}%."
            )
          }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(isCalibrating = false, errorMessage = e.message ?: "Calibration failed.")
          }
        }
    }
  }

  fun updateConfig(req: MiUpdateConfigRequest) {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, errorMessage = null, bannerMessage = null) }
      client.updateConfig(req)
        .onSuccess { st ->
          _uiState.update {
            it.copy(
              state = st,
              isLoading = false,
              bannerMessage = "Scanner thresholds saved."
            )
          }
        }
        .onFailure { e ->
          _uiState.update {
            it.copy(isLoading = false, errorMessage = e.message ?: "Failed to update config.")
          }
        }
    }
  }
}
