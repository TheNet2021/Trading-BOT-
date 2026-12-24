package com.example.modules.quicktrading

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.repository.MarketDataRepository
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCryptoPrice
import com.example.modules.common.ModuleStateDto
import com.example.modules.common.OpenQuickModuleRequest
import com.example.modules.common.RealModulesDirectGateway
import com.example.modules.common.postModuleNotification
import com.example.modules.common.UpdateModuleConfigRequest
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
  private val backendClient: RealModulesDirectGateway,
  private val notificationDispatcher: TradeNotificationDispatcher
) : ViewModel() {

  private val _uiState = MutableStateFlow(QuickTradingUiState())
  val uiState: StateFlow<QuickTradingUiState> = _uiState.asStateFlow()

  private val dispatchedNotifIds = mutableSetOf<String>()
  private var closeAttemptedForPosId: String? = null
  private var lastOpportunityNotifAtMs = 0L

  init {
    val cfg = store.loadConfig()
    _uiState.update { it.copy(config = cfg, nowMs = System.currentTimeMillis()) }

    startCountdownAndAutoExpiryLoop()
    startTickerLoop()
    startKlineLoop()
    startBackendSyncLoop()
    observeLiveStreamTicks()
  }

  private fun observeLiveStreamTicks() {
    viewModelScope.launch {
      marketRepo.mainnetTickers.collect { entities ->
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
            val merged = cur.livePrices + priceUpdates
            val updatedPos = cur.activePosition?.let { pos ->
              val mark = merged[pos.symbol] ?: pos.lastMarkPrice
              pos.copy(
                lastMarkPrice = mark,
                lastUnrealizedPnlUsdt = QuickTradingEngine.computeUnrealizedPnl(pos, mark)
              )
            }
            cur.copy(
              livePrices = merged,
              liveChangePct = cur.liveChangePct + pctUpdates,
              activePosition = updatedPos,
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
              val merged = cur.livePrices + pMap
              val updatedPos = cur.activePosition?.let { pos ->
                val mark = merged[pos.symbol] ?: pos.lastMarkPrice
                pos.copy(
                  lastMarkPrice = mark,
                  lastUnrealizedPnlUsdt = QuickTradingEngine.computeUnrealizedPnl(pos, mark)
                )
              }
              cur.copy(
                livePrices = merged,
                liveChangePct = cur.liveChangePct + cMap,
                activePosition = updatedPos,
                lastFeedSyncMs = System.currentTimeMillis(),
                errorMessage = null
              )
            }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          _uiState.update { it.copy(errorMessage = "Market feed warning: ${e.message ?: "network error"}") }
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

  private fun startBackendSyncLoop() {
    viewModelScope.launch {
      refreshAccountAndState()
      while (isActive) {
        delay(10_000L)
        refreshAccountAndState(silent = true)
      }
    }
  }

  private fun startCountdownAndAutoExpiryLoop() {
    viewModelScope.launch {
      while (isActive) {
        val now = System.currentTimeMillis()
        _uiState.update { it.copy(nowMs = now) }
        val active = _uiState.value.activePosition
        if (active != null && active.expiresAtMs != null && now >= active.expiresAtMs) {
          if (closeAttemptedForPosId != active.id && !_uiState.value.isClosingPosition) {
            closeAttemptedForPosId = active.id
            closeActivePosition(reason = "Timer Expired (${active.durationMinutes ?: 1}m)")
          }
        }
        delay(1_000L)
      }
    }
  }

  fun refreshAllNow() {
    viewModelScope.launch {
      refreshAccountAndState(silent = false)
      refreshSelectedChartInternal(showSpinner = true)
    }
  }

  private suspend fun refreshAccountAndState(silent: Boolean = false) {
    if (!silent) _uiState.update { it.copy(isLoadingAccount = true) }
    val accRes = withContext(Dispatchers.IO) { backendClient.fetchAccount() }
    accRes.onSuccess { acc ->
      _uiState.update {
        it.copy(
          account = acc,
          isLoadingAccount = false,
          accountError = acc.blockerReason
        )
      }
    }.onFailure { err ->
      _uiState.update {
        it.copy(
          isLoadingAccount = false,
          accountError = err.message ?: "Unable to connect to Binance Mainnet backend."
        )
      }
    }

    val stateRes = withContext(Dispatchers.IO) { backendClient.syncQuick() }
    stateRes.onSuccess { applyBackendState(it) }
      .onFailure {
        // Fallback read-only state if sync failed temporarily
        val fallback = withContext(Dispatchers.IO) { backendClient.fetchState() }
        fallback.onSuccess { applyBackendState(it.quick) }
      }
  }

  private fun applyBackendState(dto: ModuleStateDto) {
    val active = dto.activePositions.firstOrNull()
    if (active == null) {
      closeAttemptedForPosId = null
    }
    _uiState.update { cur ->
      val mark = if (active != null) cur.livePrices[active.symbol] ?: active.lastMarkPrice else 0.0
      val refreshedActive = active?.copy(
        lastMarkPrice = mark,
        lastUnrealizedPnlUsdt = QuickTradingEngine.computeUnrealizedPnl(active, mark)
      )
      cur.copy(
        activePosition = refreshedActive,
        history = dto.closedTrades,
        auditLog = dto.auditLog,
        stats = dto.stats
      )
    }
    processBackendNotifications(dto)
  }

  private fun processBackendNotifications(state: ModuleStateDto) {
    // Oldest first so an open is never announced after its close.
    val fresh = state.notifications
      .filter { !it.acknowledged && dispatchedNotifIds.add(it.id) }
      .sortedBy { it.createdAtMs }
    if (fresh.isEmpty()) return
    val enabled = _uiState.value.config.notificationsEnabled
    val ackIds = fresh.filter { n ->
      postModuleNotification(
        dispatcher = notificationDispatcher,
        notification = n,
        state = state,
        notificationsEnabled = enabled,
        fallbackLeverage = _uiState.value.config.leverage,
        source = "QUICK",
        destination = TradeNotificationDispatcher.DEST_QUICK
      )
    }.map { it.id }
    if (ackIds.isNotEmpty()) {
      viewModelScope.launch(Dispatchers.IO) {
        backendClient.ackNotifications("QUICK", ackIds)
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
    updateConfigLocal { it.copy(defaultDuration = duration) }
  }

  fun updateAmount(amountUsdt: Double) {
    val safe = amountUsdt.coerceIn(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT, _uiState.value.config.maxTradeAmountUsdt.coerceAtLeast(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT))
    updateConfigLocal { it.copy(defaultAmountUsdt = safe) }
  }

  fun updateLeverage(leverage: Int) {
    updateConfigLocal { it.copy(leverage = leverage.coerceIn(1, 20)) }
  }

  fun toggleAutoTrade(enabled: Boolean) {
    if (enabled && _uiState.value.account.blockerReason != null) {
      _uiState.update {
        it.copy(bannerMessage = "Cannot enable Auto-Trade: ${_uiState.value.account.blockerReason}")
      }
      return
    }
    updateConfigLocal { it.copy(autoTradeEnabled = enabled) }
    _uiState.update {
      it.copy(
        bannerMessage = if (enabled) {
          "AI Quick Auto-Trading ON (REAL BINANCE MAINNET • min ${_uiState.value.config.minAutoConfidence}% conf)"
        } else {
          "AI Quick Auto-Trading paused."
        }
      )
    }
  }

  fun updateSettings(
    defaultAmount: Double,
    leverage: Int,
    minAutoConfidence: Int,
    maxTradeAmount: Double,
    maxDailyLoss: Double,
    cooldownSeconds: Int,
    notificationsEnabled: Boolean
  ) {
    val safeMaxTrade = maxTradeAmount.coerceAtLeast(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT)
    val safeLev = leverage.coerceIn(1, 20)
    val safeDaily = maxDailyLoss.coerceAtLeast(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT)
    val safeCooldown = cooldownSeconds.coerceIn(10, 300)
    updateConfigLocal {
      it.copy(
        defaultAmountUsdt = defaultAmount.coerceIn(QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT, safeMaxTrade),
        leverage = safeLev,
        minAutoConfidence = minAutoConfidence.coerceIn(55, 95),
        maxTradeAmountUsdt = safeMaxTrade,
        maxDailyLossUsdt = safeDaily,
        cooldownSeconds = safeCooldown,
        notificationsEnabled = notificationsEnabled
      )
    }
    viewModelScope.launch {
      val res = withContext(Dispatchers.IO) {
        backendClient.updateQuickConfig(
          UpdateModuleConfigRequest(
            maxTradeAmountUsdt = safeMaxTrade,
            maxDailyLossUsdt = safeDaily,
            leverage = safeLev,
            marginType = "ISOLATED",
            maxOpenPositions = 1,
            cooldownSeconds = safeCooldown
          )
        )
      }
      res.onSuccess {
        applyBackendState(it)
        val target = if (_uiState.value.account.viaDirectBypass) "device direct ledger" else "backend"
        _uiState.update { st -> st.copy(bannerMessage = "Quick Trading risk settings synced to $target.") }
      }.onFailure { err ->
        _uiState.update { st -> st.copy(bannerMessage = "Saved locally; sync failed: ${err.message}") }
      }
    }
  }

  fun placeQuickTrade(
    direction: QuickDirection,
    amountOverride: Double? = null,
    durationOverride: QuickTradeDuration? = null,
    source: String = "MANUAL"
  ) {
    val state = _uiState.value
    if (state.isSubmittingOrder) return
    val config = state.config
    val symbol = config.selectedSymbol
    val amount = amountOverride ?: config.defaultAmountUsdt
    val duration = durationOverride ?: config.defaultDuration
    val entryPrice = state.livePrices[symbol] ?: state.candles.lastOrNull()?.close ?: 0.0

    val rejection = QuickTradingEngine.validateRealEntry(
      config = config,
      account = state.account,
      activePosition = state.activePosition,
      stats = state.stats,
      direction = direction,
      amountUsdt = amount,
      entryPrice = entryPrice
    )
    if (rejection != null) {
      if (source == "MANUAL") _uiState.update { it.copy(bannerMessage = rejection) }
      return
    }

    val clientOrderId = "NMQO_${UUID.randomUUID().toString().replace("-", "").take(16)}"
    val reason = state.aiSignal?.rationale?.takeIf { it.isNotBlank() }
      ?: "$source ${direction.name} ${duration.label}"

    viewModelScope.launch {
      _uiState.update { it.copy(isSubmittingOrder = true, bannerMessage = null) }
      val res = withContext(Dispatchers.IO) {
        backendClient.openQuick(
          OpenQuickModuleRequest(
            symbol = symbol,
            direction = direction.name,
            amountUsdt = amount,
            durationMinutes = duration.minutes,
            leverage = config.leverage,
            entryReason = "$source: $reason",
            aiConfidence = state.aiSignal?.confidence ?: 0,
            clientOrderId = clientOrderId
          )
        )
      }
      res.onSuccess { opened ->
        closeAttemptedForPosId = null
        applyBackendState(opened.state)
        val pos = opened.position
        _uiState.update {
          it.copy(
            isSubmittingOrder = false,
            lastAutoTradeAtMs = if (source == "AI_AUTO") System.currentTimeMillis() else it.lastAutoTradeAtMs,
            bannerMessage = "LIVE ${pos.side} ${pos.symbol} OPENED (#${pos.openOrderId}) @ ${formatCryptoPrice(pos.entryPrice)}"
          )
        }
        // Immediately refresh real Binance available balance
        withContext(Dispatchers.IO) { backendClient.fetchAccount() }.onSuccess { acc ->
          _uiState.update { it.copy(account = acc, accountError = acc.blockerReason) }
        }
      }.onFailure { err ->
        val sideLabel = if (direction == QuickDirection.DOWN) "SHORT" else "LONG"
        _uiState.update {
          it.copy(
            isSubmittingOrder = false,
            bannerMessage = "Order rejected: ${err.message ?: "Binance execution failed"}"
          )
        }
        notificationDispatcher.postGenericNotification(
          idKey = "quick_rej_$clientOrderId",
          title = "AI Quick Trading • $sideLabel $symbol Rejected",
          body = "Amount $${"%.2f".format(amount)} • Entry ${formatCryptoPrice(entryPrice)} • Status FAILED • ${err.message ?: "Rejected"}",
          notificationsEnabled = config.notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_QUICK
        )
        // Reconcile state in case order succeeded before network timeout
        withContext(Dispatchers.IO) { backendClient.syncQuick() }.onSuccess { applyBackendState(it) }
      }
    }
  }

  fun closeActivePosition(reason: String = "Manual Close") {
    val active = _uiState.value.activePosition ?: return
    if (_uiState.value.isClosingPosition) return
    viewModelScope.launch {
      _uiState.update { it.copy(isClosingPosition = true) }
      val res = withContext(Dispatchers.IO) {
        backendClient.closeQuick(positionId = active.id, reason = reason)
      }
      res.onSuccess { closed ->
        closeAttemptedForPosId = null
        applyBackendState(closed.state)
        val t = closed.closedTrade
        val sign = if (t.netRealizedPnlUsdt >= 0) "+" else ""
        _uiState.update {
          it.copy(
            isClosingPosition = false,
            bannerMessage = "${t.result}: ${t.symbol} ${t.side} $sign$${"%.2f".format(t.netRealizedPnlUsdt)} (fees $${"%.4f".format(t.tradingFeesUsdt)})"
          )
        }
        withContext(Dispatchers.IO) { backendClient.fetchAccount() }.onSuccess { acc ->
          _uiState.update { it.copy(account = acc, accountError = acc.blockerReason) }
        }
      }.onFailure { err ->
        closeAttemptedForPosId = null
        _uiState.update {
          it.copy(
            isClosingPosition = false,
            bannerMessage = "Close failed: ${err.message ?: "Retry after syncing"}"
          )
        }
        notificationDispatcher.postGenericNotification(
          idKey = "quick_close_err_${active.id}_${System.currentTimeMillis() / 10_000L}",
          title = "AI Quick Trading • Close Failed (${active.symbol})",
          body = "${active.side} • Entry ${formatCryptoPrice(active.entryPrice)} • Status CLOSE_FAILED • ${err.message}",
          notificationsEnabled = _uiState.value.config.notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_QUICK
        )
      }
    }
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }

  private suspend fun refreshSelectedChartInternal(showSpinner: Boolean) {
    val symbol = _uiState.value.config.selectedSymbol
    if (showSpinner) _uiState.update { it.copy(isLoadingChart = true) }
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
            lastFeedSyncMs = System.currentTimeMillis(),
            errorMessage = null
          )
        }
        maybeNotifyOpportunity(signal, lastClose)
        maybeExecuteAutoTrade(signal)
      } else {
        _uiState.update {
          it.copy(
            isLoadingChart = false,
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
          errorMessage = e.message ?: "Unable to fetch live 1m candles."
        )
      }
    }
  }

  private fun maybeNotifyOpportunity(signal: QuickMarketSignal, entryPrice: Double) {
    val cfg = _uiState.value.config
    val now = System.currentTimeMillis()
    if (signal.direction == QuickDirection.NEUTRAL || signal.confidence < cfg.minAutoConfidence) return
    if (now - lastOpportunityNotifAtMs < 120_000L) return
    lastOpportunityNotifAtMs = now
    val dirLabel = if (signal.direction == QuickDirection.DOWN) "SHORT" else "LONG"
    notificationDispatcher.postGenericNotification(
      idKey = "quick_opp_${signal.symbol}_${now / 60_000L}",
      title = "AI Quick Trading • Opportunity $dirLabel ${signal.symbol}",
      body = "Conf ${signal.confidence}% • Entry ${formatCryptoPrice(entryPrice)} • Amt $${"%.2f".format(cfg.defaultAmountUsdt)} • Status SIGNAL_DETECTED • ${signal.rationale}",
      notificationsEnabled = cfg.notificationsEnabled,
      highPriority = false,
      destination = TradeNotificationDispatcher.DEST_QUICK
    )
  }

  private fun maybeExecuteAutoTrade(signal: QuickMarketSignal) {
    val state = _uiState.value
    val now = System.currentTimeMillis()
    val entryPrice = state.livePrices[signal.symbol] ?: state.candles.lastOrNull()?.close ?: 0.0
    if (entryPrice <= 0.0) return
    if (QuickTradingEngine.shouldAutoEnter(
        config = state.config,
        account = state.account,
        signal = signal,
        activePosition = state.activePosition,
        stats = state.stats,
        lastAutoTradeAtMs = state.lastAutoTradeAtMs,
        nowMs = now
      )
    ) {
      placeQuickTrade(direction = signal.direction, source = "AI_AUTO")
    }
  }

  private fun updateConfigLocal(transform: (QuickTradingConfig) -> QuickTradingConfig) {
    val updated = transform(_uiState.value.config)
    store.saveConfig(updated)
    _uiState.update { it.copy(config = updated) }
  }
}
