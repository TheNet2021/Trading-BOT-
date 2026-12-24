package com.example.modules.selflearning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SelfLearningViewModel(
  private val client: SelfLearningBackendClient
) : ViewModel() {

  private val _uiState = MutableStateFlow(SelfLearningUiState())
  val uiState: StateFlow<SelfLearningUiState> = _uiState.asStateFlow()

  init {
    refreshState()
  }

  fun refreshState() {
    viewModelScope.launch {
      _uiState.update { it.copy(isLoading = true, errorMessage = null) }
      client.fetchState()
        .onSuccess { dto -> _uiState.update { it.copy(isLoading = false, state = dto) } }
        .onFailure { err -> _uiState.update { it.copy(isLoading = false, errorMessage = err.message) } }
    }
  }

  fun regenerateReport() {
    viewModelScope.launch {
      _uiState.update { it.copy(isGeneratingReport = true, errorMessage = null, bannerMessage = null) }
      client.refreshReport()
        .onSuccess { dto ->
          _uiState.update {
            it.copy(
              isGeneratingReport = false,
              state = dto,
              bannerMessage = "Learning report updated from completed trade journal."
            )
          }
        }
        .onFailure { err -> _uiState.update { it.copy(isGeneratingReport = false, errorMessage = err.message) } }
    }
  }

  fun createCandidate(label: String, description: String, params: Map<String, Double>) {
    if (label.isBlank()) {
      _uiState.update { it.copy(errorMessage = "Provide a label for the new candidate version.") }
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isMutatingVersion = true, errorMessage = null, bannerMessage = null) }
      client.createVersion(SlCreateVersionRequest(label = label.trim(), description = description.trim(), params = params))
        .onSuccess { dto ->
          _uiState.update {
            it.copy(
              isMutatingVersion = false,
              state = dto,
              bannerMessage = "Created CANDIDATE_UNTESTED version (requires walk-forward validation before promotion)."
            )
          }
        }
        .onFailure { err -> _uiState.update { it.copy(isMutatingVersion = false, errorMessage = err.message) } }
    }
  }

  fun runWalkForward(symbol: String, candidateVersionId: String, folds: Int = 3) {
    val cleanSym = symbol.trim().uppercase()
    if (cleanSym.isBlank() || candidateVersionId.isBlank()) {
      _uiState.update { it.copy(errorMessage = "Select a symbol and candidate version.") }
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isEvaluating = true, errorMessage = null, bannerMessage = null) }
      client.evaluate(SlEvaluateRequest(symbol = cleanSym, candidateVersionId = candidateVersionId, folds = folds))
        .onSuccess { dto ->
          val latest = dto.evaluations.firstOrNull()
          _uiState.update {
            it.copy(
              isEvaluating = false,
              state = dto,
              bannerMessage = "Walk-forward verdict: ${latest?.verdict ?: "DONE"} (${latest?.recommendedAction ?: ""})"
            )
          }
        }
        .onFailure { err -> _uiState.update { it.copy(isEvaluating = false, errorMessage = err.message) } }
    }
  }

  fun promoteVersion(versionId: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isMutatingVersion = true, errorMessage = null, bannerMessage = null) }
      client.promote(versionId)
        .onSuccess { dto ->
          _uiState.update {
            it.copy(
              isMutatingVersion = false,
              state = dto,
              bannerMessage = "Promoted $versionId to PRODUCTION manually."
            )
          }
        }
        .onFailure { err -> _uiState.update { it.copy(isMutatingVersion = false, errorMessage = err.message) } }
    }
  }

  fun rollbackVersion(versionId: String) {
    viewModelScope.launch {
      _uiState.update { it.copy(isMutatingVersion = true, errorMessage = null, bannerMessage = null) }
      client.rollback(versionId)
        .onSuccess { dto ->
          _uiState.update {
            it.copy(
              isMutatingVersion = false,
              state = dto,
              bannerMessage = "Rolled back PRODUCTION strategy to $versionId."
            )
          }
        }
        .onFailure { err -> _uiState.update { it.copy(isMutatingVersion = false, errorMessage = err.message) } }
    }
  }
}
