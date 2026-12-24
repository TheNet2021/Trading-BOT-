package com.example.modules.profitoptimization

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ProfitOptimizationViewModel(
  private val client: ProfitOptimizationBackendClient
) : ViewModel() {

  private val _uiState = MutableStateFlow(ProfitOptimizationUiState())
  val uiState: StateFlow<ProfitOptimizationUiState> = _uiState.asStateFlow()

  init {
    refreshState()
  }

  fun refreshState() {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, errorMessage = null) }
      client.fetchState()
        .onSuccess { dto ->
          _uiState.update { it.copy(isLoading = false, state = dto) }
        }
        .onFailure { err ->
          _uiState.update { it.copy(isLoading = false, errorMessage = err.message) }
        }
    }
  }

  fun evaluateSymbol(symbol: String, unrealizedPnlIgnored: Double = 0.0) {
    val clean = symbol.trim().uppercase()
    if (clean.isBlank()) {
      _uiState.update { it.copy(errorMessage = "Enter a valid Spot USDT symbol (e.g. SOLUSDT).") }
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isEvaluating = true, errorMessage = null, bannerMessage = null) }
      client.evaluate(PoEvaluateRequest(symbol = clean, unrealizedPnlIgnoredUsdt = unrealizedPnlIgnored))
        .onSuccess { dto ->
          val eval = dto.lastEvaluation
          val msg = when (eval?.status) {
            "OPTIMIZED_READY" -> "$clean passed pullback, volatility, spread & NET R:R gates."
            "MISSED_SKIPPED" -> "$clean valid setup skipped intentionally (soft target / cap / cooldown)."
            else -> "$clean rejected: ${eval?.rejectionCodes?.joinToString(", ") ?: "Check report"}."
          }
          _uiState.update { it.copy(isEvaluating = false, state = dto, bannerMessage = msg) }
        }
        .onFailure { err ->
          _uiState.update { it.copy(isEvaluating = false, errorMessage = err.message) }
        }
    }
  }

  fun checkTrailing(req: PoTrailingRequest) {
    viewModelScope.launch {
      _uiState.update { it.copy(isCheckingTrailing = true, errorMessage = null, bannerMessage = null) }
      client.evaluateTrailing(req)
        .onSuccess { dto ->
          val t = dto.lastTrailingEvaluation
          _uiState.update {
            it.copy(
              isCheckingTrailing = false,
              state = dto,
              bannerMessage = t?.reason ?: "Trailing evaluation complete."
            )
          }
        }
        .onFailure { err ->
          _uiState.update { it.copy(isCheckingTrailing = false, errorMessage = err.message) }
        }
    }
  }

  fun refreshFollowUps() {
    viewModelScope.launch {
      _uiState.update { it.copy(isUpdatingFollowUps = true, errorMessage = null, bannerMessage = null) }
      client.refreshFollowUps()
        .onSuccess { dto ->
          _uiState.update {
            it.copy(
              isUpdatingFollowUps = false,
              state = dto,
              bannerMessage = "Updated counterfactual prices for rejected & missed setups."
            )
          }
        }
        .onFailure { err ->
          _uiState.update { it.copy(isUpdatingFollowUps = false, errorMessage = err.message) }
        }
    }
  }

  fun updateConfig(req: PoUpdateConfigRequest) {
    viewModelScope.launch {
      _uiState.update { it.copy(isSavingConfig = true, errorMessage = null, bannerMessage = null) }
      client.updateConfig(req)
        .onSuccess { dto ->
          _uiState.update {
            it.copy(
              isSavingConfig = false,
              state = dto,
              bannerMessage = "Profit optimization policy saved (server-side risk limits enforced)."
            )
          }
        }
        .onFailure { err ->
          _uiState.update { it.copy(isSavingConfig = false, errorMessage = err.message) }
        }
    }
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null, errorMessage = null) }
  }
}
