package com.example.modules.quicktrading

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.repository.MarketDataRepository
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCryptoPrice
import com.example.ui.notifications.TradeNotificationDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class QuickTradingViewModel(
  private val marketRepo: MarketDataRepository,
  private val store: QuickTradingStore,
  private val notificationDispatcher: TradeNotificationDispatcher
) : ViewModel() {

  private val _uiState = MutableStateFlow(QuickTradingUiState())
  val uiState: StateFlow<QuickTradingUiState> = _uiState.asStateFlow()

  init {
    val config = store.loadConfig()
    val active = store.loadActiveTrades()
    val history = store.loadHistory()
    val stats = QuickTradingEngine.computeStats(history)
    _uiState.update {
      it.copy(
        config = config,
        activeTrades = active,
        history = history,
        stats = stats,
        nowMs = System.currentTimeMillis()
      )
    }

    startCountdownAndSettlementLoop()
    startTickerLoop()
    startKlineLoop()
    observeLiveStreamTicks()
  }

  private fun observeLiveStreamTicks() {
    viewModelScope.launch {
      marketRepo.liveTickers.collect { entities ->
        if (entities.isEmpty()) return@collect
        val priceUpdates = mutableMapOf<String, Double>()
        val pctUpdates = mutableMapOf<String, Double>()
        entities.forEach { entity ->
          if (entity.lastPrice > 0.0) {
            priceUpdates[entity.symbol] = entity.lastPrice
            pctUpdates[entity.symbol] = entity.priceChangePercent
          }
        }
        if (priceUpdates.isNotEmpty()) {
          _uiState.update { cur ->
            cur.copy(
              livePrices = cur.livePrices + priceUpdates,
              liveChangePct = cur.liveChangePct + pctUpdates,
              lastFeedSyncMs = System.currentTimeMillis()
            )
          }
        }
      }
    }
  }

  private fun startTickerLoop() {
    viewModelScope.launch {
      while (isActive) {
        val pairs = _uiState.value.config.favoritePairs
        try {
          val res = withContext(Dispatchers.IO) {
            marketRepo.refreshTickers(symbols = pairs, testnet = false)
          }
          res.getOrNull()?.let { entities ->
            val pMap = entities.filter { it.lastPrice > 0.0 }.associate { it.symbol to it.lastPrice }
            val cMap = entities.associate { it.symbol to it.priceChangePercent }
            _uiState.update { cur ->
              cur.copy(
                livePrices = cur.livePrices + pMap,
                liveChangePct = cur.liveChangePct + cMap,
                lastFeedSyncMs = System.currentTimeMillis(),
                errorMessage = null
              )
            }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          _uiState.update { it.copy(errorMessage = "Quick feed sync warning: ${e.message ?: "network error"}") }
        }
        delay(3_000L)
      }
    }
  }

  private fun startKlineLoop() {
    viewModelScope.launch {
      while (isActive) {
        refreshSelectedChartInternal(showSpinner = _uiState.value.candles.isEmpty())
        delay(6_000L)
      }
    }
  }

  private fun startCountdownAndSettlementLoop() {
    viewModelScope.launch {
      while (isActive) {
        val now = System.currentTimeMillis()
        settleExpiredTradesIfNeeded(now)
        _uiState.update { it.copy(nowMs = now) }
        delay(1_000L)
      }
    }
  }

  fun selectSymbol(symbol: String) {
    val clean = symbol.trim().uppercase()
    if (clean.isBlank() || clean == _uiState.value.config.selectedSymbol) return
    val updated = _uiState.value.config.copy(selectedSymbol = clean)
    store.saveConfig(updated)
    _uiState.update {
      it.copy(
        config = updated,
        candles = emptyList(),
        indicatorSnapshot = null,
        aiSignal = null
      )
    }
    viewModelScope.launch {
      refreshSelectedChartInternal(showSpinner = true)
    }
  }

  fun selectDuration(duration: QuickTradeDuration) {
    updateConfig { it.copy(defaultDuration = duration) }
  }

  fun updateStake(stakeUsdt: Double) {
    val safe = stakeUsdt.coerceIn(1.0, _uiState.value.config.maxStakePerTradeUsdt)
    updateConfig { it.copy(defaultStakeUsdt = safe) }
  }

  fun toggleAutoTrade(enabled: Boolean) {
    updateConfig { it.copy(autoTradeEnabled = enabled) }
    val msg = if (enabled) {
      "AI Auto-Trading ON (Simulation Mode • min ${_uiState.value.config.minAutoConfidence}% confidence)"
    } else {
      "AI Auto-Trading paused."
    }
    _uiState.update { it.copy(bannerMessage = msg) }
  }

  fun updateSettings(
    defaultStake: Double,
    payoutRate: Double,
    minAutoConfidence: Int,
    maxConcurrentTrades: Int,
    maxStakePerTrade: Double,
    maxDailyLoss: Double,
    cooldownSeconds: Int,
    notificationsEnabled: Boolean
  ) {
    updateConfig {
      it.copy(
        defaultStakeUsdt = defaultStake.coerceIn(1.0, maxStakePerTrade.coerceAtLeast(10.0)),
        payoutRate = payoutRate.coerceIn(0.50, 0.98),
        minAutoConfidence = minAutoConfidence.coerceIn(55, 95),
        maxConcurrentTrades = maxConcurrentTrades.coerceIn(1, 10),
        maxStakePerTradeUsdt = maxStakePerTrade.coerceAtLeast(10.0),
        maxDailyLossUsdt = maxDailyLoss.coerceAtLeast(10.0),
        cooldownSeconds = cooldownSeconds.coerceIn(5, 300),
        notificationsEnabled = notificationsEnabled
      )
    }
    _uiState.update { it.copy(bannerMessage = "Quick Trading settings saved (isolated from Main Trading).") }
  }

  fun resetVirtualBalance(newBalance: Double = 1000.0) {
    val safe = newBalance.coerceIn(50.0, 1_000_000.0)
    updateConfig { it.copy(balanceUsdt = safe) }
    _uiState.update { it.copy(bannerMessage = "Virtual balance set to $${"%.2f".format(safe)} (Simulation).") }
  }

  fun clearHistory() {
    store.saveHistory(emptyList())
    _uiState.update {
      it.copy(
        history = emptyList(),
        stats = QuickTradingStats(),
        bannerMessage = "Quick Trading history cleared."
      )
    }
  }

  fun refreshAnalysisNow() {
    viewModelScope.launch {
      refreshSelectedChartInternal(showSpinner = true)
    }
  }

  fun placeQuickTrade(
    direction: QuickDirection,
    stakeOverride: Double? = null,
    durationOverride: QuickTradeDuration? = null,
    source: String = "MANUAL"
  ) {
    val state = _uiState.value
    val config = state.config
    val symbol = config.selectedSymbol
    val stake = stakeOverride ?: config.defaultStakeUsdt
    val duration = durationOverride ?: config.defaultDuration
    val now = System.currentTimeMillis()
    val entryPrice = state.livePrices[symbol]
      ?: state.candles.lastOrNull()?.close
      ?: 0.0

    val rejection = QuickTradingEngine.validateNewTrade(
      config = config,
      activeTrades = state.activeTrades,
      history = state.history,
      symbol = symbol,
      direction = direction,
      stakeUsdt = stake,
      entryPrice = entryPrice,
      nowMs = now
    )
    if (rejection != null) {
      if (source == "MANUAL") {
        _uiState.update { it.copy(bannerMessage = rejection) }
      }
      return
    }

    val record = QuickTradeRecord(
      id = UUID.randomUUID().toString(),
      symbol = symbol,
      direction = direction,
      duration = duration,
      stakeUsdt = stake,
      payoutRate = config.payoutRate,
      entryPrice = entryPrice,
      openedAtMs = now,
      expiresAtMs = now + duration.durationMs,
      status = QuickTradeStatus.ACTIVE,
      source = source,
      mode = QuickExecutionMode.SIMULATION,
      aiConfidence = state.aiSignal?.confidence ?: 0,
      aiRationale = state.aiSignal?.rationale.orEmpty()
    )

    val updatedConfig = config.copy(balanceUsdt = (config.balanceUsdt - stake).coerceAtLeast(0.0))
    val updatedActive = listOf(record) + state.activeTrades
    store.saveConfig(updatedConfig)
    store.saveActiveTrades(updatedActive)

    _uiState.update {
      it.copy(
        config = updatedConfig,
        activeTrades = updatedActive,
        lastAutoTradeAtMs = if (source == "AI_AUTO") now else it.lastAutoTradeAtMs,
        bannerMessage = "SIMULATION ${direction.name} $symbol • $${"%.2f".format(stake)} (${duration.label}) @ ${formatCryptoPrice(entryPrice)}"
      )
    }

    notificationDispatcher.postGenericNotification(
      idKey = "quick_open_${record.id}",
      title = "Quick Trade (SIM) ${direction.name} $symbol",
      body = "$source • Stake $${"%.2f".format(stake)} • ${duration.label} @ ${formatCryptoPrice(entryPrice)}",
      notificationsEnabled = updatedConfig.notificationsEnabled,
      highPriority = false
    )
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }

  private suspend fun refreshSelectedChartInternal(showSpinner: Boolean) {
    val symbol = _uiState.value.config.selectedSymbol
    if (showSpinner) {
      _uiState.update { it.copy(isLoadingChart = true, isAnalyzing = true) }
    } else {
      _uiState.update { it.copy(isAnalyzing = true) }
    }
    try {
      val result = withContext(Dispatchers.IO) {
        marketRepo.fetchKlines(symbol = symbol, interval = "1m", limit = 90, testnet = false)
      }
      val candles = result.getOrNull().orEmpty()
      if (candles.isNotEmpty()) {
        val snapshot = withContext(Dispatchers.Default) {
          TechnicalIndicators.analyze(symbol, candles)
        }
        val signal = withContext(Dispatchers.Default) {
          QuickTradingEngine.analyzeDirection(symbol, candles, snapshot, System.currentTimeMillis())
        }
        val lastClose = candles.last().close
        _uiState.update { cur ->
          val updatedPrices = if (lastClose > 0.0) cur.livePrices + (symbol to lastClose) else cur.livePrices
          cur.copy(
            candles = candles,
            indicatorSnapshot = snapshot,
            aiSignal = signal,
            livePrices = updatedPrices,
            isLoadingChart = false,
            isAnalyzing = false,
            lastFeedSyncMs = System.currentTimeMillis(),
            errorMessage = null
          )
        }
        maybeExecuteAutoTrade(signal)
      } else {
        _uiState.update {
          it.copy(
            isLoadingChart = false,
            isAnalyzing = false,
            errorMessage = result.exceptionOrNull()?.message ?: "No live 1m candles returned for $symbol."
          )
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      _uiState.update {
        it.copy(
          isLoadingChart = false,
          isAnalyzing = false,
          errorMessage = e.message ?: "Unable to fetch live 1m candles."
        )
      }
    }
  }

  private fun maybeExecuteAutoTrade(signal: QuickMarketSignal) {
    val state = _uiState.value
    val now = System.currentTimeMillis()
    val entryPrice = state.livePrices[signal.symbol] ?: state.candles.lastOrNull()?.close ?: 0.0
    if (entryPrice <= 0.0) return
    if (QuickTradingEngine.shouldAutoEnter(
        config = state.config,
        signal = signal,
        activeTrades = state.activeTrades,
        history = state.history,
        lastAutoTradeAtMs = state.lastAutoTradeAtMs,
        nowMs = now
      )
    ) {
      placeQuickTrade(direction = signal.direction, source = "AI_AUTO")
    }
  }

  private fun settleExpiredTradesIfNeeded(nowMs: Long) {
    val state = _uiState.value
    if (state.activeTrades.isEmpty()) return
    val expired = state.activeTrades.filter { nowMs >= it.expiresAtMs }
    if (expired.isEmpty()) return

    val remaining = state.activeTrades.filterNot { nowMs >= it.expiresAtMs }
    var returnedBalance = 0.0
    val settledList = expired.map { trade ->
      val exitPrice: Double = state.livePrices[trade.symbol]
        ?: (if (trade.symbol == state.config.selectedSymbol) state.candles.lastOrNull()?.close else null)
        ?: trade.entryPrice
      val settled = QuickTradingEngine.settleTrade(trade, exitPrice, nowMs)
      returnedBalance += QuickTradingEngine.settlementReturnAmount(settled)
      settled
    }

    val updatedConfig = state.config.copy(balanceUsdt = state.config.balanceUsdt + returnedBalance)
    val updatedHistory = (settledList + state.history).take(200)
    val updatedStats = QuickTradingEngine.computeStats(updatedHistory, nowMs)

    store.saveConfig(updatedConfig)
    store.saveActiveTrades(remaining)
    store.saveHistory(updatedHistory)

    val latest = settledList.first()
    val sign = if (latest.pnlUsdt >= 0.0) "+" else ""
    val banner = "SIM ${latest.status.name}: ${latest.symbol} ${latest.direction.name} $sign$${"%.2f".format(latest.pnlUsdt)}"
    _uiState.update {
      it.copy(
        config = updatedConfig,
        activeTrades = remaining,
        history = updatedHistory,
        stats = updatedStats,
        bannerMessage = banner
      )
    }

    settledList.forEach { settled ->
      val pnlSign = if (settled.pnlUsdt >= 0.0) "+" else ""
      notificationDispatcher.postGenericNotification(
        idKey = "quick_close_${settled.id}",
        title = "Quick Trade ${settled.status.name} • ${settled.symbol}",
        body = "SIM ${settled.direction.name} ${settled.duration.label}: $pnlSign$${"%.2f".format(settled.pnlUsdt)} (${formatCryptoPrice(settled.entryPrice)} → ${formatCryptoPrice(settled.exitPrice ?: settled.entryPrice)})",
        notificationsEnabled = updatedConfig.notificationsEnabled,
        highPriority = true
      )
    }
  }

  private fun updateConfig(transform: (QuickTradingConfig) -> QuickTradingConfig) {
    val updated = transform(_uiState.value.config)
    store.saveConfig(updated)
    _uiState.update { it.copy(config = updated) }
  }
}
