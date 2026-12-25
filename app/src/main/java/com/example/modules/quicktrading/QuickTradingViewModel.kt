package com.example.modules.quicktrading

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.remote.BinanceEnvironment
import com.example.data.remote.OrderSafetyPolicy
import com.example.domain.stringsFor
import com.example.data.repository.MarketDataRepository
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCryptoPrice
import com.example.modules.common.ModuleStateDto
import com.example.modules.common.OpenQuickModuleRequest
import com.example.modules.common.RealModulesDirectGateway
import com.example.modules.common.postModuleNotification
import com.example.modules.common.UpdateModuleConfigRequest
import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.TradeNotificationDispatcher
import com.example.ui.notifications.TradeOpenSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
  private var autoCloseFailedAttempts = 0
  private var nextAutoCloseRetryAtMs = 0L
  private var autoClosePositionId: String? = null
  private var lastOpportunityNotifAtMs = 0L

  private val environment: BinanceEnvironment
    get() = _uiState.value.executionMode.environment

  init {
    val env = store.loadEnvironment()
    val cfg = store.loadConfig(env).copy(autoTradeEnabled = false)
    _uiState.update {
      it.copy(
        executionMode = QuickExecutionMode.of(env),
        config = cfg,
        testnetKeyMasked = backendClient.savedTestnetKeyMasked(),
        nowMs = System.currentTimeMillis()
      )
    }

    // Instant restore of last persisted positions/history (per environment)
    // so a restart never flashes a misleading empty/0 state before sync.
    applyBackendState(backendClient.cachedQuickState(env))
    _uiState.update { it.copy(isLoadingAccount = true) }
    startCountdownAndAutoExpiryLoop()
    startTickerLoop()
    startKlineLoop()
    startBackendSyncLoop()
    startMarketsLoop()
    startOpportunityScanLoop()
    observeLiveStreamTicks()
  }

  /**
   * Switches MAINNET LIVE <-> TESTNET. Blocked while a position is active;
   * Auto-Trade is always switched off by a switch; each environment keeps
   * its own saved Quick settings.
   */
  fun switchEnvironment(target: BinanceEnvironment) {
    val current = environment
    if (target == current) return
    val revokedWithOpenPosition = current == BinanceEnvironment.TESTNET &&
      _uiState.value.testnetKeyMasked == null
    if (!revokedWithOpenPosition && !QuickEnvironmentPolicy.canSwitch(_uiState.value.activePosition != null)) {
      _uiState.update {
        it.copy(bannerMessage = "Close the active ${current.name} position before switching environment.")
      }
      return
    }
    store.saveConfig(_uiState.value.config.copy(autoTradeEnabled = false), current)
    store.saveEnvironment(target)
    val cfg = store.loadConfig(target).copy(autoTradeEnabled = false)
    closeAttemptedForPosId = null
    autoCloseFailedAttempts = 0; nextAutoCloseRetryAtMs = 0L; autoClosePositionId = null
    _uiState.update {
      it.copy(
        executionMode = QuickExecutionMode.of(target),
        config = cfg,
        account = com.example.modules.common.ModulesAccountSummaryDto(environment = target.name),
        activePosition = null,
        history = emptyList(),
        auditLog = emptyList(),
        stats = com.example.modules.common.ModuleRealizedStatsDto(),
        livePrices = emptyMap(),
        liveChangePct = emptyMap(),
        candles = emptyList(),
        indicatorSnapshot = null,
        aiSignal = null,
        markets = emptyList(),
        marketsError = null,
        testnetKeyMasked = backendClient.savedTestnetKeyMasked(),
        accountError = null,
        bannerMessage = if (target == BinanceEnvironment.TESTNET) {
          "TESTNET • Virtual funds only. Execution runs directly from this device."
        } else {
          "MAINNET LIVE • Real funds."
        }
      )
    }
    applyBackendState(backendClient.cachedQuickState(target))
    viewModelScope.launch {
      refreshMarkets()
      refreshAccountAndState()
      refreshSelectedChartInternal(showSpinner = true)
    }
  }

  /** Verifies + saves Testnet keys (device vault only, after verification). */
  fun saveTestnetKeys(apiKey: String, apiSecret: String) {
    if (_uiState.value.isSavingTestnetKeys) return
    viewModelScope.launch {
      _uiState.update { it.copy(isSavingTestnetKeys = true, bannerMessage = null) }
      val res = withContext(Dispatchers.IO) {
        backendClient.verifyAndSaveTestnetKeys(apiKey, apiSecret)
      }
      res.onSuccess { summary ->
        _uiState.update { cur ->
          cur.copy(
            isSavingTestnetKeys = false,
            testnetKeyMasked = backendClient.savedTestnetKeyMasked(),
            account = if (environment == BinanceEnvironment.TESTNET) summary else cur.account,
            accountError = if (environment == BinanceEnvironment.TESTNET) summary.blockerReason else cur.accountError,
            bannerMessage = "TESTNET keys verified and saved on this device. Virtual balance $" +
              "%.2f".format(summary.availableUsdt) + " USDT."
          )
        }
      }.onFailure { err ->
        _uiState.update {
          it.copy(
            isSavingTestnetKeys = false,
            bannerMessage = "Testnet key verification failed: ${err.message ?: "check the keys and retry"}"
          )
        }
      }
    }
  }

  fun deleteTestnetKeys() {
    // Never trap the user: Revoke works even with an open/close-failed
    // position, after the explicit warning shown in the dialog. Auto stops
    // immediately; the position remains on Binance unmanaged until the keys
    // are re-added or it is closed directly on Binance Demo.
    val strings = stringsFor(notificationDispatcher.currentLanguage())
    val hadOpenPosition = _uiState.value.activePosition != null
    val deleted = backendClient.deleteTestnetKeys()
    if (!deleted) {
      _uiState.update {
        it.copy(bannerMessage = strings.revokeFailedLabel.replace("{env}", "TESTNET"))
      }
      return
    }
    val cfg = store.loadConfig(BinanceEnvironment.TESTNET).copy(autoTradeEnabled = false)
    store.saveConfig(cfg, BinanceEnvironment.TESTNET)
    autoCloseFailedAttempts = 0; nextAutoCloseRetryAtMs = 0L; autoClosePositionId = null
    closeAttemptedForPosId = null
    _uiState.update { cur ->
      cur.copy(
        config = if (environment == BinanceEnvironment.TESTNET) cfg else cur.config,
        testnetKeyMasked = null,
        account = if (environment == BinanceEnvironment.TESTNET) {
          com.example.modules.common.ModulesAccountSummaryDto(
            environment = BinanceEnvironment.TESTNET.name,
            blockerReason = "Add your Binance Testnet/Demo API keys to practice with virtual funds."
          )
        } else cur.account,
        accountError = if (environment == BinanceEnvironment.TESTNET) {
          "Add your Binance Testnet/Demo API keys to practice with virtual funds."
        } else cur.accountError,
        bannerMessage = strings.revokeSuccessLabel.replace("{env}", "TESTNET") +
          if (hadOpenPosition) " " + strings.revokeOpenPositionWarning else ""
      )
    }
  }

  private fun startMarketsLoop() {
    viewModelScope.launch {
      refreshMarkets()
      while (isActive) {
        delay(60_000L)
        refreshMarkets(silent = true)
      }
    }
  }

  fun refreshMarketsNow() {
    viewModelScope.launch { refreshMarkets() }
  }

  private suspend fun refreshMarkets(silent: Boolean = false) {
    val env = environment
    if (!silent) _uiState.update { it.copy(isLoadingMarkets = true) }
    val res = withContext(Dispatchers.IO) {
      marketRepo.fetchQuickMarkets(testnet = env.isTestnet)
    }
    // Ignore a stale response if the user switched environment meanwhile.
    if (environment != env) return
    res.onSuccess { options ->
      _uiState.update { cur ->
        val watched = (cur.config.favoritePairs + cur.config.selectedSymbol +
          listOfNotNull(cur.activePosition?.symbol)).toSet()
        val seedPrices = options
          .filter { it.symbol in watched && it.lastPrice > 0.0 }
          .associate { it.symbol to it.lastPrice }
        val seedChange = options
          .filter { it.symbol in watched }
          .associate { it.symbol to it.changePct }
        cur.copy(
          markets = options,
          isLoadingMarkets = false,
          marketsError = null,
          livePrices = cur.livePrices + seedPrices,
          liveChangePct = cur.liveChangePct + seedChange
        )
      }
    }.onFailure { err ->
      _uiState.update {
        it.copy(
          isLoadingMarkets = false,
          marketsError = err.message ?: "Could not load the market list."
        )
      }
    }
  }

  private fun observeLiveStreamTicks() {
    viewModelScope.launch {
      marketRepo.mainnetTickers.collect { entities ->
        if (entities.isEmpty() || environment != BinanceEnvironment.MAINNET) return@collect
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
        val st = _uiState.value
        val pairs = (st.config.favoritePairs + st.config.selectedSymbol +
          listOfNotNull(st.activePosition?.symbol)).distinct()
        try {
          val res = withContext(Dispatchers.IO) {
            marketRepo.refreshTickers(symbols = pairs, testnet = environment.isTestnet)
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
        // Protective stop/target monitor (Quick has no exchange bracket;
        // enforced while the app is alive, like the timer itself).
        val autoCloseDue = active != null &&
          (environment != BinanceEnvironment.TESTNET || _uiState.value.testnetKeyMasked != null) &&
          OrderSafetyPolicy.shouldAutoRetryClose(
            if (autoClosePositionId == active.id) autoCloseFailedAttempts else 0,
            now,
            if (autoClosePositionId == active.id) nextAutoCloseRetryAtMs else 0L
          )
        if (active != null && autoCloseDue && closeAttemptedForPosId != active.id && !_uiState.value.isClosingPosition) {
          val mark = _uiState.value.livePrices[active.symbol] ?: active.lastMarkPrice
          val stop = _uiState.value.protectiveStopPrice
          val target = _uiState.value.protectiveTargetPrice
          val isLong = active.side.equals("LONG", ignoreCase = true)
          val breach = when {
            mark <= 0.0 -> null
            stop > 0.0 && ((isLong && mark <= stop) || (!isLong && mark >= stop)) -> "Protective stop"
            target > 0.0 && ((isLong && mark >= target) || (!isLong && mark <= target)) -> "Protective target"
            else -> null
          }
          if (breach != null) {
            closeAttemptedForPosId = active.id
            closeActivePosition(reason = breach, automatic = true)
          }
        }
        if (active != null && active.expiresAtMs != null && now >= active.expiresAtMs) {
          if (autoCloseDue && closeAttemptedForPosId != active.id && !_uiState.value.isClosingPosition) {
            closeAttemptedForPosId = active.id
            closeActivePosition(reason = "Timer Expired (${active.durationMinutes ?: 1}m)", automatic = true)
          }
        }
        delay(1_000L)
      }
    }
  }

  /** Force a fresh AI direction analysis (screen entry / resume). */
  fun refreshAnalysisNow() {
    viewModelScope.launch { refreshSelectedChartInternal(showSpinner = false) }
  }

  fun refreshAllNow() {
    viewModelScope.launch {
      refreshMarkets(silent = true)
      refreshAccountAndState(silent = false)
      refreshSelectedChartInternal(showSpinner = true)
    }
  }

  private suspend fun refreshAccountAndState(silent: Boolean = false) {
    if (!silent) _uiState.update { it.copy(isLoadingAccount = true) }
    val env = environment
    val accRes = withContext(Dispatchers.IO) { backendClient.fetchAccount(env) }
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
          accountError = err.message ?: "Unable to connect to Binance ${env.name}."
        )
      }
    }

    val stateRes = withContext(Dispatchers.IO) { backendClient.syncQuick(env) }
    stateRes.onSuccess { applyBackendState(it) }
      .onFailure { syncErr ->
        // Keep last persisted state visible; never replace it with empty/0
        // just because one sync failed (network/restart).
        applyBackendState(backendClient.cachedQuickState(env))
        _uiState.update {
          it.copy(bannerMessage = "Showing last saved ${env.name} positions/history — sync pending (${syncErr.message ?: "network"}).")
        }
        if (env == BinanceEnvironment.MAINNET) {
          // Fallback read-only state if sync failed temporarily (Mainnet only;
          // Testnet state never comes from the backend).
          val fallback = withContext(Dispatchers.IO) { backendClient.fetchState() }
          fallback.onSuccess { applyBackendState(it.quick) }
        }
      }
  }

  private fun applyBackendState(dto: ModuleStateDto) {
    val active = dto.activePositions.firstOrNull()
    if (active == null) {
      closeAttemptedForPosId = null
      autoCloseFailedAttempts = 0; nextAutoCloseRetryAtMs = 0L; autoClosePositionId = null
    } else if (autoClosePositionId != null && autoClosePositionId != active.id) {
      autoCloseFailedAttempts = 0; nextAutoCloseRetryAtMs = 0L; autoClosePositionId = null
    }
    _uiState.update { cur ->
      val mark = if (active != null) cur.livePrices[active.symbol] ?: active.lastMarkPrice else 0.0
      val refreshedActive = active?.copy(
        lastMarkPrice = mark,
        lastUnrealizedPnlUsdt = QuickTradingEngine.computeUnrealizedPnl(active, mark)
      )
      cur.copy(
        activePosition = refreshedActive,
        history = dto.closedTrades.distinctBy { "${it.id}|${it.openOrderId}|${it.closedAtMs}" },
        auditLog = dto.auditLog,
        stats = dto.stats
      )
    }
    processBackendNotifications(dto)
  }

  private fun processBackendNotifications(state: ModuleStateDto) {
    // Oldest first so an open is never announced after its close.
    val fresh = state.notifications
      .filter { !it.acknowledged && it.id !in dispatchedNotifIds }
      .sortedBy { it.createdAtMs }
    if (fresh.isEmpty()) return
    val enabled = _uiState.value.config.notificationsEnabled
    val ackIds = fresh.filter { n ->
      // Only remember the id once posting is settled (posted, duplicate, or
      // intentionally off). If the OS permission is still missing, leave it
      // un-dispatched so the next sync retries after the user grants it;
      // previously the id was consumed before posting and the phone
      // notification was silently lost for this ViewModel's lifetime.
      val settled = postModuleNotification(
        dispatcher = notificationDispatcher,
        notification = n,
        state = state,
        notificationsEnabled = enabled,
        fallbackLeverage = _uiState.value.config.leverage,
        source = "QUICK",
        destination = TradeNotificationDispatcher.DEST_QUICK
      )
      if (settled) dispatchedNotifIds.add(n.id)
      settled
    }.map { it.id }
    if (ackIds.isNotEmpty()) {
      val env = environment
      viewModelScope.launch(Dispatchers.IO) {
        backendClient.ackNotifications("QUICK", ackIds, env)
      }
    }
  }

  fun selectSymbol(symbol: String) {
    val clean = symbol.trim().uppercase()
    if (clean.isBlank() || clean == _uiState.value.config.selectedSymbol) return
    val markets = _uiState.value.markets
    val option = markets.firstOrNull { it.symbol == clean }
    if (markets.isNotEmpty() && (option == null || !option.status.equals("TRADING", true))) {
      _uiState.update {
        it.copy(bannerMessage = "$clean is not currently TRADING on Binance ${environment.name}.")
      }
      return
    }
    val updated = _uiState.value.config.copy(selectedSymbol = clean)
    store.saveConfig(updated, environment)
    _uiState.update {
      it.copy(
        config = updated,
        candles = emptyList(),
        indicatorSnapshot = null,
        aiSignal = null,
        livePrices = if (option != null && option.lastPrice > 0.0) {
          it.livePrices + (clean to option.lastPrice)
        } else {
          it.livePrices
        },
        liveChangePct = if (option != null) {
          it.liveChangePct + (clean to option.changePct)
        } else {
          it.liveChangePct
        }
      )
    }
    viewModelScope.launch {
      refreshSelectedChartInternal(showSpinner = true)
    }
  }

  fun toggleFavorite(symbol: String) {
    val clean = symbol.trim().uppercase()
    if (clean.isBlank()) return
    updateConfigLocal { cfg ->
      val favorites = if (clean in cfg.favoritePairs) {
        cfg.favoritePairs - clean
      } else {
        cfg.favoritePairs + clean
      }
      cfg.copy(favoritePairs = favorites)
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
    // Hard rule: auto execution is Testnet/Demo-only (no proven edge after
    // fees). The switch cannot even be enabled on Mainnet; manual Mainnet
    // trading remains available.
    if (enabled && environment != BinanceEnvironment.TESTNET) {
      updateConfigLocal { it.copy(autoTradeEnabled = false) }
      _uiState.update {
        it.copy(bannerMessage = stringsFor(notificationDispatcher.currentLanguage()).quickAutoMainnetRestricted)
      }
      return
    }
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
          "AI Quick Auto-Trading ON (${environment.badge} • min ${_uiState.value.config.minAutoConfidence}% conf)"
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
        minAutoConfidence = QuickTradingEngine.clampAutoConfidence(minAutoConfidence),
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
          ),
          environment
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
    source: String = "MANUAL",
    symbolOverride: String? = null,
    signalOverride: QuickMarketSignal? = null
  ) {
    val state = _uiState.value
    if (state.isSubmittingOrder) return
    val config = state.config
    val symbol = symbolOverride ?: config.selectedSymbol
    val amount = amountOverride ?: config.defaultAmountUsdt
    val isAuto = source == "AI_AUTO"
    val requestedDuration = durationOverride ?: config.defaultDuration
    val duration = QuickTradingEngine.effectiveDuration(
      requestedDuration, isAuto, environment == BinanceEnvironment.TESTNET
    )
    val effectiveLeverage = if (isAuto) {
      minOf(config.leverage, QuickEnsembleEngine.AUTO_MAX_LEVERAGE)
    } else config.leverage
    val entryPrice = state.livePrices[symbol] ?: state.markets.firstOrNull { it.symbol == symbol }?.lastPrice ?: state.candles.lastOrNull()?.close ?: 0.0

    val env = environment
    val marketOption = state.markets.firstOrNull { it.symbol == symbol }
    val rejection = QuickTradingEngine.validateRealEntry(
      config = config,
      account = state.account,
      activePosition = state.activePosition,
      stats = state.stats,
      direction = direction,
      amountUsdt = amount,
      entryPrice = entryPrice,
      environment = env,
      marketOption = marketOption,
      strings = stringsFor(notificationDispatcher.currentLanguage())
    )
    if (rejection != null) {
      if (source == "MANUAL") _uiState.update { it.copy(bannerMessage = rejection) }
      return
    }

    val clientOrderId = "NMQO_${UUID.randomUUID().toString().replace("-", "").take(16)}"
    val decisionSignal = signalOverride ?: state.aiSignal
    val reason = buildString {
      append(decisionSignal?.rationale?.takeIf { it.isNotBlank() }
        ?: "$source ${direction.name} ${duration.label}")
      // Calibration record: decision + factors travel with the trade and
      // its net result in history (entryReason on the closed record).
      append(" dir=").append(decisionSignal?.direction?.name ?: "NONE")
      append(" tradable=").append(decisionSignal?.ensemble?.tradable ?: false)
      append(" againstEngine=").append(
        decisionSignal?.ensemble?.tradable != true && source == "MANUAL"
      )
      append(" env=").append(environment.name)
      append(" dur=").append(duration.label)
    }

    viewModelScope.launch {
      _uiState.update { it.copy(isSubmittingOrder = true, bannerMessage = null) }
      // Fresh pre-send check: balance/margin/environment from a just-fetched
      // account, so a stale snapshot cannot send an unaffordable order.
      // Amount is NOTIONAL: $20 at 5x needs ~$4.02 margin+fees, which fits
      // a $4.55 balance; at 1x it is rejected here, locally, in-language.
      val freshAccount = withContext(Dispatchers.IO) { backendClient.fetchAccount(env) }.getOrNull()
      if (freshAccount != null) {
        _uiState.update { it.copy(account = freshAccount, accountError = freshAccount.blockerReason) }
        val freshRejection = QuickTradingEngine.validateRealEntry(
          config = config.copy(leverage = effectiveLeverage),
          account = freshAccount,
          activePosition = _uiState.value.activePosition,
          stats = _uiState.value.stats,
          direction = direction,
          amountUsdt = amount,
          entryPrice = entryPrice,
          environment = env,
          marketOption = marketOption,
          strings = stringsFor(notificationDispatcher.currentLanguage())
        )
        if (freshRejection != null) {
          _uiState.update { it.copy(isSubmittingOrder = false, bannerMessage = freshRejection) }
          return@launch
        }
      }
      val res = withContext(Dispatchers.IO) {
        backendClient.openQuick(
          OpenQuickModuleRequest(
            symbol = symbol,
            direction = direction.name,
            amountUsdt = amount,
            durationMinutes = duration.minutes,
            leverage = effectiveLeverage,
            entryReason = "$source: $reason",
            aiConfidence = (signalOverride ?: state.aiSignal)?.confidence ?: 0,
            clientOrderId = clientOrderId
          ),
          env
        )
      }
      res.onSuccess { opened ->
        closeAttemptedForPosId = null
        applyBackendState(opened.state)
        val pos = opened.position
        val ens = (signalOverride ?: state.aiSignal)?.ensemble
        if (ens != null && pos.entryPrice > 0.0) {
          val isLong = pos.side.equals("LONG", ignoreCase = true)
          val stop = if (isLong) pos.entryPrice * (1 - ens.stopPct / 100.0)
                     else pos.entryPrice * (1 + ens.stopPct / 100.0)
          val target = if (isLong) pos.entryPrice * (1 + ens.targetPct / 100.0)
                       else pos.entryPrice * (1 - ens.targetPct / 100.0)
          _uiState.update { it.copy(protectiveStopPrice = stop, protectiveTargetPrice = target) }
        }
        // Guarantee a real OS notification for this execution even if the
        // returned state carries no module notification. Dedupe keys
        // (order id + fingerprint, environment-scoped) suppress a second
        // post when applyBackendState already notified the same event.
        notificationDispatcher.postOrderOpenedNotification(
          TradeOpenSummary(
            symbol = pos.symbol,
            positionSide = pos.side,
            leverage = pos.leverage.coerceAtLeast(1),
            mode = pos.environment.ifBlank { env.name },
            source = "QUICK",
            entryPrice = pos.entryPrice,
            quantity = pos.quantity,
            stopLoss = pos.stopLoss.takeIf { it > 0.0 },
            takeProfit = pos.takeProfit.takeIf { it > 0.0 },
            orderId = pos.openOrderId.takeIf { it.isNotBlank() },
            stopLossVerified = pos.stopLossVerified,
            takeProfitVerified = pos.takeProfitVerified,
            openedAtMs = pos.openedAtMs,
            destination = TradeNotificationDispatcher.DEST_QUICK
          ),
          notificationsEnabled = config.notificationsEnabled
        )
        _uiState.update {
          it.copy(
            isSubmittingOrder = false,
            lastAutoTradeAtMs = if (source == "AI_AUTO") System.currentTimeMillis() else it.lastAutoTradeAtMs,
            bannerMessage = "${env.badge} ${pos.side} ${pos.symbol} OPENED (#${pos.openOrderId}) @ ${formatCryptoPrice(pos.entryPrice)}"
          )
        }
        // Immediately refresh real Binance available balance
        withContext(Dispatchers.IO) { backendClient.fetchAccount(env) }.onSuccess { acc ->
          _uiState.update { it.copy(account = acc, accountError = acc.blockerReason) }
        }
      }.onFailure { err ->
        val sideLabel = if (direction == QuickDirection.DOWN) "SHORT" else "LONG"
        // Reconcile BEFORE declaring failure: an empty/202/non-JSON reply
        // (or timeout) is ambiguous — the order may exist. Sync positions
        // first; never re-send the order.
        val reconciled = withContext(Dispatchers.IO) { backendClient.syncQuick(env) }.getOrNull()
        if (reconciled != null) applyBackendState(reconciled)
        val adopted = reconciled?.activePositions?.firstOrNull {
          it.symbol.equals(symbol, ignoreCase = true)
        }
        val strings = stringsFor(notificationDispatcher.currentLanguage())
        if (adopted != null) {
          // One truthful opened notification with the ACTUAL executed
          // notional/quantity; dedupe suppresses a duplicate from state sync.
          notificationDispatcher.postOrderOpenedNotification(
            TradeOpenSummary(
              symbol = adopted.symbol,
              positionSide = adopted.side,
              leverage = adopted.leverage.coerceAtLeast(1),
              mode = adopted.environment.ifBlank { env.name },
              source = "QUICK",
              entryPrice = adopted.entryPrice,
              quantity = adopted.quantity,
              stopLoss = adopted.stopLoss.takeIf { it > 0.0 },
              takeProfit = adopted.takeProfit.takeIf { it > 0.0 },
              orderId = adopted.openOrderId.takeIf { it.isNotBlank() },
              stopLossVerified = adopted.stopLossVerified,
              takeProfitVerified = adopted.takeProfitVerified,
              openedAtMs = adopted.openedAtMs,
              destination = TradeNotificationDispatcher.DEST_QUICK
            ),
            notificationsEnabled = config.notificationsEnabled
          )
          _uiState.update {
            it.copy(
              isSubmittingOrder = false,
              bannerMessage = "${env.badge} ${adopted.side} ${adopted.symbol} OPENED (#${adopted.openOrderId}) @ ${formatCryptoPrice(adopted.entryPrice)}"
            )
          }
          return@onFailure
        }
        val userMessage = if (OrderSafetyPolicy.isAmbiguousEmptyResponse(err) ||
          OrderSafetyPolicy.isAmbiguousOrderOutcome(err)
        ) {
          strings.quickAmbiguousEmptyResponse
        } else {
          err.message ?: "Binance execution failed"
        }
        _uiState.update {
          it.copy(
            isSubmittingOrder = false,
            bannerMessage = userMessage
          )
        }
        notificationDispatcher.postGenericNotification(
          idKey = "quick_rej_${env.name}_$clientOrderId",
          title = "${if (env.isTestnet) "[TESTNET] " else ""}AI Quick Trading • $sideLabel $symbol Rejected",
          body = "Amount $${"%.2f".format(amount)} • Entry ${formatCryptoPrice(entryPrice)} • Status FAILED • $userMessage",
          notificationsEnabled = config.notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_QUICK
        )
      }
    }
  }

  fun closeActivePosition(reason: String = "Manual Close", automatic: Boolean = false) {
    val active = _uiState.value.activePosition ?: return
    if (_uiState.value.isClosingPosition) return
    if (!automatic) {
      // Manual close always remains available and resets the auto budget.
      autoCloseFailedAttempts = 0; nextAutoCloseRetryAtMs = 0L; autoClosePositionId = null
    }
    val env = environment
    viewModelScope.launch {
      _uiState.update { it.copy(isClosingPosition = true) }
      val res = withContext(Dispatchers.IO) {
        backendClient.closeQuick(positionId = active.id, reason = reason, env = env)
      }
      res.onSuccess { closed ->
        closeAttemptedForPosId = null
        autoCloseFailedAttempts = 0; nextAutoCloseRetryAtMs = 0L; autoClosePositionId = null
        applyBackendState(closed.state)
        val t = closed.closedTrade
        notificationDispatcher.postTradeClosedNotification(
          TradeCloseSummary(
            symbol = t.symbol,
            positionSide = t.side,
            leverage = t.leverage.coerceAtLeast(1),
            mode = t.environment.ifBlank { env.name },
            entryPrice = t.entryPrice,
            exitPrice = t.exitPrice,
            quantity = t.quantity,
            netPnlUsdt = t.netRealizedPnlUsdt,
            roePct = t.pnlPct,
            totalFeesUsdt = t.tradingFeesUsdt,
            durationMs = t.durationMs,
            closingReason = t.exitReason.ifBlank { reason },
            orderId = t.closeOrderId.takeIf { it.isNotBlank() },
            openedAtMs = t.openedAtMs,
            closedAtMs = t.closedAtMs,
            destination = TradeNotificationDispatcher.DEST_QUICK
          ),
          notificationsEnabled = _uiState.value.config.notificationsEnabled
        )
        val sign = if (t.netRealizedPnlUsdt >= 0) "+" else ""
        _uiState.update {
          it.copy(
            isClosingPosition = false,
            protectiveStopPrice = 0.0,
            protectiveTargetPrice = 0.0,
            bannerMessage = "${t.result}: ${t.symbol} ${t.side} $sign$${"%.2f".format(t.netRealizedPnlUsdt)} (fees $${"%.4f".format(t.tradingFeesUsdt)})"
          )
        }
        withContext(Dispatchers.IO) { backendClient.fetchAccount(env) }.onSuccess { acc ->
          _uiState.update { it.copy(account = acc, accountError = acc.blockerReason) }
        }
      }.onFailure { err ->
        closeAttemptedForPosId = null
        if (automatic) {
          if (autoClosePositionId != active.id) autoCloseFailedAttempts = 0
          autoClosePositionId = active.id
          autoCloseFailedAttempts += 1
          val delayMs = OrderSafetyPolicy.autoCloseRetryDelayMs(autoCloseFailedAttempts)
          nextAutoCloseRetryAtMs =
            if (delayMs == null) Long.MAX_VALUE else System.currentTimeMillis() + delayMs
        }
        val strings = stringsFor(notificationDispatcher.currentLanguage())
        val raw = err.message.orEmpty()
        val isLiquidity = OrderSafetyPolicy.isPercentPriceMarketRejectText(raw)
        val isPending = raw.contains("CLOSE_PENDING", ignoreCase = true)
        val code = Regex("-\\d{4}").find(raw)?.value ?: if (isPending) "CLOSE_PENDING" else "CLOSE_FAILED"
        val body = when {
          isLiquidity && isPending -> strings.closeLiquidityPendingBody.replace("{code}", code)
          isLiquidity -> strings.closeLiquidityFailedBody.replace("{code}", code)
          else -> strings.closeFailedBody.replace("{symbol}", active.symbol).replace("{code}", code)
        }
        val stopped = automatic &&
          OrderSafetyPolicy.autoCloseRetryDelayMs(autoCloseFailedAttempts) == null
        _uiState.update {
          it.copy(
            isClosingPosition = false,
            bannerMessage = body + if (stopped) " " + strings.closeAutoRetryStoppedLabel else ""
          )
        }
        // Stable key (no time bucket): one alert per position+error class.
        // Successful-close notification uses a different key and is unaffected.
        notificationDispatcher.postGenericNotification(
          idKey = OrderSafetyPolicy.closeFailureNotificationKey("quick", env.name, active.id, raw),
          title = (if (env.isTestnet) "[TESTNET] " else "") +
            strings.closeLiquidityTitle.replace("{symbol}", active.symbol),
          body = "${active.side} • Entry ${formatCryptoPrice(active.entryPrice)} • $body",
          notificationsEnabled = _uiState.value.config.notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_QUICK,
          symbol = active.symbol,
          environment = env.name
        )
      }
    }
  }

  /**
   * Keys for [env] were revoked from the connection screen: stop Quick
   * Auto for that environment immediately (persisted + UI), as the revoke
   * warning promises, and refresh Quick key/account state. Stopping first
   * is the safe direction even if key deletion itself then fails (that
   * failure is surfaced by the connection screen, never silent).
   */
  fun onKeysRevoked(env: BinanceEnvironment) {
    val persisted = store.loadConfig(env).copy(autoTradeEnabled = false)
    store.saveConfig(persisted, env)
    _uiState.update { cur ->
      cur.copy(
        config = if (environment == env) persisted else cur.config.copy(autoTradeEnabled = false),
        testnetKeyMasked = if (env == BinanceEnvironment.TESTNET) null
          else backendClient.savedTestnetKeyMasked(),
        account = if (environment == env) {
          com.example.modules.common.ModulesAccountSummaryDto(
            environment = env.name,
            blockerReason = "Keys revoked on this device. Re-add keys to trade."
          )
        } else cur.account,
        accountError = if (environment == env) {
          "Keys revoked on this device. Re-add keys to trade."
        } else cur.accountError
      )
    }
    // Also persist Auto-off for the other environment's stored config so a
    // later environment switch can never resurrect Auto after a revoke.
    val other = if (env == BinanceEnvironment.TESTNET) BinanceEnvironment.MAINNET
      else BinanceEnvironment.TESTNET
    store.saveConfig(store.loadConfig(other).copy(autoTradeEnabled = false), other)
  }

  /** Stops Quick Auto immediately (used by Home EMERGENCY STOP sweep). */
  fun emergencyStopAutoOnly() {
    val cfg = _uiState.value.config.copy(autoTradeEnabled = false)
    store.saveConfig(cfg, environment)
    _uiState.update { it.copy(config = cfg) }
  }

  /**
   * Quick-screen EMERGENCY STOP fallback (when the comprehensive Home
   * sweep is not wired): Auto off now, then verify against the exchange
   * via sync even when no local position is known — never claim
   * "closed 0" without that check. The wired path in NavHost calls the
   * same comprehensive sweep as Home (both environments, pending-order
   * cancellation, verified closes).
   */
  fun emergencyStop() {
    emergencyStopAutoOnly()
    val strings = stringsFor(notificationDispatcher.currentLanguage())
    val env = environment
    _uiState.update { it.copy(bannerMessage = strings.emergencyProgressLabel) }
    if (_uiState.value.activePosition != null) {
      closeActivePosition(reason = "Emergency Stop", automatic = false)
      return
    }
    viewModelScope.launch {
      val res = withContext(Dispatchers.IO) { backendClient.syncQuick(env) }
      res.onSuccess { state ->
        applyBackendState(state)
        if (_uiState.value.activePosition != null) {
          closeActivePosition(reason = "Emergency Stop", automatic = false)
        } else {
          _uiState.update {
            it.copy(bannerMessage = strings.emergencyAllClosedLabel.replace("{closed}", "0"))
          }
        }
      }.onFailure { err ->
        _uiState.update {
          it.copy(
            bannerMessage = strings.emergencyStillOpenLabel
              .replace("{failed}", "?")
              .replace("{symbols}", err.message ?: "exchange check failed")
          )
        }
      }
    }
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }

  private suspend fun refreshSelectedChartInternal(showSpinner: Boolean) {
    val symbol = _uiState.value.config.selectedSymbol
    val env = environment
    if (showSpinner) _uiState.update { it.copy(isLoadingChart = true) }
    try {
      val (fetched, spreadPct) = coroutineScope {
        val c1 = async(Dispatchers.IO) { marketRepo.fetchKlines(symbol, "1m", 120, env.isTestnet).getOrNull().orEmpty() }
        val c5 = async(Dispatchers.IO) { marketRepo.fetchKlines(symbol, "5m", 90, env.isTestnet).getOrNull().orEmpty() }
        val c15 = async(Dispatchers.IO) { marketRepo.fetchKlines(symbol, "15m", 90, env.isTestnet).getOrNull().orEmpty() }
        val c1h = async(Dispatchers.IO) { marketRepo.fetchKlines(symbol, "1h", 90, env.isTestnet).getOrNull().orEmpty() }
        val btc = async(Dispatchers.IO) {
          if (symbol.equals("BTCUSDT", true)) emptyList()
          else marketRepo.fetchKlines("BTCUSDT", "15m", 90, env.isTestnet).getOrNull().orEmpty()
        }
        val spread = async(Dispatchers.IO) { marketRepo.fetchSpreadPct(symbol, env.isTestnet) }
        listOf(c1.await(), c5.await(), c15.await(), c1h.await(), btc.await()) to spread.await()
      }
      // Guard against symbol/environment races while fetching.
      if (_uiState.value.config.selectedSymbol != symbol || environment != env) return
      val candles = fetched[0]
      if (candles.isNotEmpty()) {
        val snapshot = withContext(Dispatchers.Default) { TechnicalIndicators.analyze(symbol, candles) }
        val ensemble = withContext(Dispatchers.Default) {
          QuickEnsembleEngine.analyze(
            QuickEnsembleEngine.Input(
              symbol = symbol,
              candles1m = candles,
              candles5m = fetched[1],
              candles15m = fetched[2],
              candles1h = fetched[3],
              btcCandles15m = fetched[4],
              snapshot1m = snapshot,
              // Real spread from the depth endpoint for this symbol/env;
              // null = unknown and Auto abstains (never assume 0).
              spreadPct = spreadPct,
              requireSpreadForAuto = true,
              durationMinutes = _uiState.value.config.defaultDuration.minutes
            )
          )
        }
        val base = QuickTradingEngine.analyzeDirection(symbol, candles, snapshot, System.currentTimeMillis())
        val signal = base.copy(
          direction = ensemble.direction,
          confidence = ensemble.probabilityPct,
          score = ensemble.score,
          rationale = buildString {
            append(QuickEnsembleEngine.MODEL_VERSION)
            append(" score=").append("%.0f".format(ensemble.score))
            append(" agree=").append(ensemble.agreementPct).append('%')
            append(" regime=").append(ensemble.regime.name)
            if (ensemble.abstainReasons.isNotEmpty()) {
              append(" abstain=").append(ensemble.abstainReasons.joinToString(",") { it.name })
            }
            append(" move=").append("%.2f".format(ensemble.expectedMovePct)).append('%')
            append(" cost=").append("%.2f".format(ensemble.roundTripCostPct)).append('%')
          },
          ensemble = ensemble
        )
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
            lastAnalysisAtMs = System.currentTimeMillis(),
            analysisStale = false,
            errorMessage = null
          )
        }
        maybeNotifyOpportunity(signal, lastClose)
        maybeExecuteAutoTrade(signal)
      } else {
        // Keep the last analysis visible but explicitly stale, never frozen silently.
        _uiState.update {
          it.copy(isLoadingChart = false, analysisStale = true)
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      _uiState.update {
        it.copy(isLoadingChart = false, analysisStale = true)
      }
    }
  }


  /**
   * AI opportunity scan: screens every eligible coin in the active
   * environment, deep-analyzes the top N by liquidity/movement with the
   * ensemble, ranks by edge after costs, and (only when Auto-Trade is on)
   * targets the best tradable candidate instead of the chart symbol.
   */
  private fun startOpportunityScanLoop() {
    viewModelScope.launch {
      while (isActive) {
        runCatching { scanOpportunities() }
        delay(QuickOpportunityScanner.SCAN_INTERVAL_MS)
      }
    }
  }

  private suspend fun scanOpportunities() {
    val state = _uiState.value
    val env = environment
    val markets = state.markets.filter { it.status.equals("TRADING", true) && it.lastPrice > 0.0 }
    if (markets.isEmpty()) return
    val cfg = state.config
    val eligible = markets.filter { option ->
      QuickMarketCatalog.eligibility(
        option, cfg.defaultAmountUsdt, cfg.maxTradeAmountUsdt, cfg.leverage,
        state.account.availableUsdt, state.account.connected
      ).isEligible
    }
    // Stage 1: liquidity + movement pre-filter. Stage 2: deep ensemble top N.
    val shortlist = eligible
      .sortedWith(compareByDescending<com.example.data.repository.QuickMarketOption> { it.quoteVolume }
        .thenByDescending { kotlin.math.abs(it.changePct) })
      .take(QuickOpportunityScanner.DEEP_SCAN_TOP_N)
    val btc15 = withContext(Dispatchers.IO) {
      marketRepo.fetchKlines("BTCUSDT", "15m", 90, env.isTestnet).getOrNull().orEmpty()
    }
    val candidates = mutableListOf<QuickScanCandidate>()
    for (option in shortlist) {
      if (environment != env) return
      val (fetched, spreadPct) = coroutineScope {
        val c1 = async(Dispatchers.IO) { marketRepo.fetchKlines(option.symbol, "1m", 120, env.isTestnet).getOrNull().orEmpty() }
        val c5 = async(Dispatchers.IO) { marketRepo.fetchKlines(option.symbol, "5m", 90, env.isTestnet).getOrNull().orEmpty() }
        val c15 = async(Dispatchers.IO) { marketRepo.fetchKlines(option.symbol, "15m", 90, env.isTestnet).getOrNull().orEmpty() }
        val c1h = async(Dispatchers.IO) { marketRepo.fetchKlines(option.symbol, "1h", 90, env.isTestnet).getOrNull().orEmpty() }
        // Liquidity veto input: real best bid/ask spread for this
        // candidate in this environment; null abstains in Auto.
        val spread = async(Dispatchers.IO) { marketRepo.fetchSpreadPct(option.symbol, env.isTestnet) }
        listOf(c1.await(), c5.await(), c15.await(), c1h.await()) to spread.await()
      }
      if (fetched[0].isEmpty()) continue
      val result = withContext(Dispatchers.Default) {
        QuickEnsembleEngine.analyze(
          QuickEnsembleEngine.Input(
            symbol = option.symbol,
            candles1m = fetched[0], candles5m = fetched[1],
            candles15m = fetched[2], candles1h = fetched[3],
            btcCandles15m = btc15,
            spreadPct = spreadPct,
            requireSpreadForAuto = true,
            durationMinutes = maxOf(cfg.defaultDuration.minutes, QuickEnsembleEngine.AUTO_MIN_DURATION_MINUTES)
          )
        )
      }
      candidates += QuickScanCandidate(option.symbol, result)
    }
    val ranked = QuickOpportunityScanner.rank(candidates)
    val best = ranked.firstOrNull()
    val bestTradableDiag = QuickOpportunityScanner.bestTradable(candidates)
    val nowDiag = System.currentTimeMillis()
    val blockReason = when {
      candidates.isEmpty() -> "NO_DATA"
      !state.config.autoTradeEnabled -> "OFF"
      state.activePosition != null -> "POSITION"
      QuickLossGuard.autoPaused(state.history.map { it.netRealizedPnlUsdt }) -> "LOSS_GUARD"
      QuickHistoryPresentation.statsFor(state.history, QuickHistoryPresentation.Env.TESTNET)
        .todayRealizedPnlUsdt <= -state.config.maxDailyLossUsdt -> "DAILY_LOSS"
      bestTradableDiag == null -> "ABSTAIN"
      bestTradableDiag.result.probabilityPct < state.config.minAutoConfidence -> "THRESHOLD"
      state.lastAutoTradeAtMs > 0L &&
        nowDiag - state.lastAutoTradeAtMs < state.config.cooldownSeconds.coerceAtLeast(15) * 1000L -> "COOLDOWN"
      else -> "READY"
    }
    _uiState.update {
      it.copy(
        scannedCoinsCount = eligible.size,
        deepScannedCount = candidates.size,
        bestCandidateSymbol = best?.symbol,
        bestCandidateProbability = best?.result?.probabilityPct ?: 0,
        bestCandidateTradable = best?.result?.tradable == true,
        bestCandidateAbstain = best?.result?.abstainReasons?.firstOrNull()?.name,
        autoBlockReason = blockReason,
        lastScanAtMs = nowDiag
      )
    }
    val bestTradable = QuickOpportunityScanner.bestTradable(candidates) ?: return
    val cur = _uiState.value
    if (env != BinanceEnvironment.TESTNET) return
    if (QuickLossGuard.autoPaused(cur.history.map { it.netRealizedPnlUsdt })) return
    if (!cur.config.autoTradeEnabled || cur.activePosition != null || cur.isSubmittingOrder) return
    if (bestTradable.result.probabilityPct < cur.config.minAutoConfidence) return
    val now = System.currentTimeMillis()
    val cooldownMs = cur.config.cooldownSeconds.coerceAtLeast(15) * 1000L
    if (cur.lastAutoTradeAtMs > 0L && now - cur.lastAutoTradeAtMs < cooldownMs) return
    val signal = QuickMarketSignal(
      symbol = bestTradable.symbol,
      direction = bestTradable.result.direction,
      confidence = bestTradable.result.probabilityPct,
      score = bestTradable.result.score,
      rsi14 = 50.0, macdHistogram = 0.0, emaTrend = bestTradable.result.regime.name,
      momentumPct = 0.0, volumeRatio = 0.0, supportLevel = 0.0, resistanceLevel = 0.0,
      rationale = "SCAN ${QuickEnsembleEngine.MODEL_VERSION} best of ${eligible.size} eligible, " +
        "deep ${candidates.size}, agree=${bestTradable.result.agreementPct}% " +
        "move=${"%.2f".format(bestTradable.result.expectedMovePct)}% cost=${"%.2f".format(bestTradable.result.roundTripCostPct)}%",
      computedAtMs = now,
      ensemble = bestTradable.result
    )
    _uiState.update { it.copy(lastAutoTradeAtMs = now) }
    placeQuickTrade(
      direction = bestTradable.result.direction,
      source = "AI_AUTO",
      symbolOverride = bestTradable.symbol,
      signalOverride = signal
    )
  }

  private fun maybeNotifyOpportunity(signal: QuickMarketSignal, entryPrice: Double) {
    val cfg = _uiState.value.config
    val now = System.currentTimeMillis()
    if (signal.direction == QuickDirection.NEUTRAL || signal.confidence < cfg.minAutoConfidence) return
    if (now - lastOpportunityNotifAtMs < 120_000L) return
    lastOpportunityNotifAtMs = now
    val dirLabel = if (signal.direction == QuickDirection.DOWN) "SHORT" else "LONG"
    notificationDispatcher.postGenericNotification(
      idKey = "quick_opp_${environment.name}_${signal.symbol}_${dirLabel}_${now / 1_800_000L}",
      title = "${if (environment.isTestnet) "[TESTNET] " else ""}AI Quick Trading • Opportunity $dirLabel ${signal.symbol}",
      body = "Conf ${signal.confidence}% • Entry ${formatCryptoPrice(entryPrice)} • Amt $${"%.2f".format(cfg.defaultAmountUsdt)} • Status SIGNAL_DETECTED • ${signal.rationale}",
      notificationsEnabled = cfg.notificationsEnabled,
      highPriority = false,
      destination = TradeNotificationDispatcher.DEST_QUICK
    )
  }

  private fun maybeExecuteAutoTrade(signal: QuickMarketSignal) {
    // Backtest showed no positive edge after fees: auto execution is
    // Testnet/Demo-only until a proven out-of-sample edge exists.
    if (environment != BinanceEnvironment.TESTNET) return
    if (QuickLossGuard.autoPaused(_uiState.value.history.map { it.netRealizedPnlUsdt })) return
    if (signal.ensemble?.tradable != true) return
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
        nowMs = now,
        environment = environment,
        marketOption = state.markets.firstOrNull { it.symbol == signal.symbol }
      )
    ) {
      placeQuickTrade(direction = signal.direction, source = "AI_AUTO")
    }
  }

  private fun updateConfigLocal(transform: (QuickTradingConfig) -> QuickTradingConfig) {
    val updated = transform(_uiState.value.config)
    store.saveConfig(updated, environment)
    _uiState.update { it.copy(config = updated) }
  }
}
