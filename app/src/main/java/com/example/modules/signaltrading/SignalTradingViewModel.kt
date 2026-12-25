package com.example.modules.signaltrading

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.repository.MarketDataRepository
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCryptoPrice
import com.example.data.remote.OrderSafetyPolicy
import com.example.domain.stringsFor
import com.example.modules.common.ModulePositionDto
import com.example.modules.common.ModuleStateDto
import com.example.modules.common.OpenSignalModuleRequest
import com.example.modules.common.RealModulesDirectGateway
import com.example.modules.common.postModuleNotification
import com.example.modules.common.UpdateModuleConfigRequest
import com.example.ui.notifications.NotifModule
import com.example.ui.notifications.NotifType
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

class SignalTradingViewModel(
  private val marketRepo: MarketDataRepository,
  private val store: SignalTradingStore,
  private val backendClient: RealModulesDirectGateway,
  private val notificationDispatcher: TradeNotificationDispatcher
) : ViewModel() {

  private val _uiState = MutableStateFlow(SignalTradingUiState())
  val uiState: StateFlow<SignalTradingUiState> = _uiState.asStateFlow()

  private val dispatchedNotifIds = mutableSetOf<String>()
  private val lastSignalNotifAtMs = mutableMapOf<String, Long>()
  private val lastSymbolEntryAtMs = mutableMapOf<String, Long>()
  private val executedSignalIds = mutableSetOf<String>()
  // symbol|side -> (consecutive failures, next auto-retry time). Signal ids
  // are regenerated every scan, so failure state must key on symbol+side.
  private val autoFailureBackoff = mutableMapOf<String, Pair<Int, Long>>()

  init {
    val strategy = store.loadStrategyConfig()
    val risk = store.loadRiskConfig()
    _uiState.update { it.copy(strategyConfig = strategy, riskConfig = risk) }

    observeLiveStreamTicks()
    startBackendSyncLoop()
    startScannerLoop()
  }

  private fun observeLiveStreamTicks() {
    viewModelScope.launch {
      marketRepo.mainnetTickers.collect { entities ->
        if (entities.isEmpty()) return@collect
        val priceUpdates = mutableMapOf<String, Double>()
        entities.forEach { entity ->
          if (entity.lastPrice > 0.0) {
            priceUpdates[entity.symbol] = entity.lastPrice
          }
        }
        if (priceUpdates.isNotEmpty()) {
          _uiState.update { cur ->
            val merged = cur.livePrices + priceUpdates
            val refreshedPositions = cur.openPositions.map { pos ->
              val mark = merged[pos.symbol] ?: pos.lastMarkPrice
              pos.copy(
                lastMarkPrice = mark,
                lastUnrealizedPnlUsdt = SignalScannerEngine.computeUnrealizedPnl(pos, mark)
              )
            }
            cur.copy(livePrices = merged, openPositions = refreshedPositions)
          }
        }
      }
    }
  }

  private fun startBackendSyncLoop() {
    viewModelScope.launch {
      refreshAccountAndState(silent = false)
      while (isActive) {
        delay(10_000L)
        refreshAccountAndState(silent = true)
      }
    }
  }

  private fun startScannerLoop() {
    viewModelScope.launch {
      while (isActive) {
        runScanNowInternal()
        val waitSec = _uiState.value.strategyConfig.scanIntervalSeconds.coerceIn(10, 180)
        delay(waitSec * 1_000L)
      }
    }
  }

  fun refreshAllNow() {
    viewModelScope.launch {
      refreshAccountAndState(silent = false)
      runScanNowInternal()
    }
  }

  fun scanNow() {
    viewModelScope.launch {
      runScanNowInternal()
    }
  }

  private suspend fun refreshAccountAndState(silent: Boolean) {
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

    val stateRes = withContext(Dispatchers.IO) { backendClient.syncSignal() }
    stateRes.onSuccess { applyBackendState(it) }
      .onFailure {
        val fallback = withContext(Dispatchers.IO) { backendClient.fetchState() }
        fallback.onSuccess { applyBackendState(it.signal) }
      }
  }

  private fun applyBackendState(dto: ModuleStateDto) {
    dto.activePositions.forEach { pos ->
      val prev = lastSymbolEntryAtMs[pos.symbol.uppercase()] ?: 0L
      if (pos.openedAtMs > prev) lastSymbolEntryAtMs[pos.symbol.uppercase()] = pos.openedAtMs
    }
    _uiState.update { cur ->
      val refreshedPositions = dto.activePositions.map { pos ->
        val mark = cur.livePrices[pos.symbol] ?: pos.lastMarkPrice
        pos.copy(
          lastMarkPrice = mark,
          lastUnrealizedPnlUsdt = SignalScannerEngine.computeUnrealizedPnl(pos, mark)
        )
      }
      cur.copy(
        openPositions = refreshedPositions,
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
      .filter { !it.acknowledged && it.id !in dispatchedNotifIds }
      .sortedBy { it.createdAtMs }
    if (fresh.isEmpty()) return
    val enabled = _uiState.value.riskConfig.notificationsEnabled
    val ackIds = fresh.filter { n ->
      val settled = postModuleNotification(
        dispatcher = notificationDispatcher,
        notification = n,
        state = state,
        notificationsEnabled = enabled,
        fallbackLeverage = _uiState.value.riskConfig.leverage,
        source = "SIGNAL",
        destination = TradeNotificationDispatcher.DEST_SIGNAL
      )
      // Consume the id only once posting settled; a missing OS permission
      // must leave the event retryable on the next sync.
      if (settled) dispatchedNotifIds.add(n.id)
      settled
    }.map { it.id }
    if (ackIds.isNotEmpty()) {
      viewModelScope.launch(Dispatchers.IO) {
        backendClient.ackNotifications("SIGNAL", ackIds)
      }
    }
  }

  private suspend fun runScanNowInternal() {
    if (_uiState.value.isScanning) return
    val strategy = _uiState.value.strategyConfig
    val watchlist = strategy.watchlist.ifEmpty { DEFAULT_SIGNAL_WATCHLIST }
    _uiState.update { it.copy(isScanning = true, errorMessage = null) }

    val scanned = mutableListOf<MarketSignal>()
    val priceMap = mutableMapOf<String, Double>()

    try {
      // Refresh prices first for accurate live PnL
      val tickRes = withContext(Dispatchers.IO) {
        marketRepo.refreshTickers(symbols = watchlist, testnet = false)
      }
      tickRes.getOrNull()?.forEach { t ->
        if (t.lastPrice > 0.0) priceMap[t.symbol] = t.lastPrice
      }

      for (symbol in watchlist) {
        try {
          val kRes = withContext(Dispatchers.IO) {
            marketRepo.fetchKlines(
              symbol = symbol,
              interval = strategy.timeframe.interval,
              limit = 90,
              testnet = false
            )
          }
          val candles = kRes.getOrNull().orEmpty()
          if (candles.isEmpty()) continue
          val lastClose = candles.last().close
          if (lastClose > 0.0) priceMap[symbol] = lastClose

          val snapshot = withContext(Dispatchers.Default) {
            TechnicalIndicators.analyze(symbol, candles)
          }
          val sig = withContext(Dispatchers.Default) {
            SignalScannerEngine.evaluateSignal(
              symbol = symbol,
              timeframe = strategy.timeframe,
              candles = candles,
              snapshot = snapshot,
              strategy = strategy,
              nowMs = System.currentTimeMillis()
            )
          }
          scanned += sig.copy(executed = sig.id in executedSignalIds)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          // Continue scanning remaining pairs even if one symbol fails transiently
        }
      }

      val sorted = scanned.sortedWith(
        compareByDescending<MarketSignal> { it.action != SignalAction.HOLD }
          .thenByDescending { it.confidence }
      )
      val now = System.currentTimeMillis()
      _uiState.update { cur ->
        val mergedPrices = cur.livePrices + priceMap
        val refreshedPos = cur.openPositions.map { pos ->
          val mark = mergedPrices[pos.symbol] ?: pos.lastMarkPrice
          pos.copy(
            lastMarkPrice = mark,
            lastUnrealizedPnlUsdt = SignalScannerEngine.computeUnrealizedPnl(pos, mark)
          )
        }
        cur.copy(
          signals = sorted,
          livePrices = mergedPrices,
          openPositions = refreshedPos,
          isScanning = false,
          lastScanAtMs = now,
          scannedPairsCount = sorted.size
        )
      }

      notifyHighConvictionOpportunities(sorted, now)
      maybeAutoExecuteBestSignal(sorted, now)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      _uiState.update {
        it.copy(
          isScanning = false,
          errorMessage = "Scanner error: ${e.message ?: "network failure"}"
        )
      }
    }
  }

  private fun notifyHighConvictionOpportunities(signals: List<MarketSignal>, nowMs: Long) {
    val risk = _uiState.value.riskConfig
    val strategy = _uiState.value.strategyConfig
    if (!risk.notificationsEnabled) return
    signals.asSequence()
      .filter { it.action != SignalAction.HOLD && it.confidence >= strategy.minConfidence }
      .take(2)
      .forEach { sig ->
        val lastAt = lastSignalNotifAtMs[sig.symbol] ?: 0L
        if (nowMs - lastAt < 180_000L) return@forEach
        lastSignalNotifAtMs[sig.symbol] = nowMs
        val dir = if (sig.action == SignalAction.BUY) "LONG" else "SHORT"
        notificationDispatcher.postGenericNotification(
          // 6h bucket + persistent dispatcher dedupe: no repeat after restart.
          idKey = "sig_opp_${sig.symbol}_${sig.timeframe.interval}_${nowMs / (6 * 3_600_000L)}",
          title = "AI Signal Trading • $dir Opportunity ${sig.symbol}",
          body = "Conf ${sig.confidence}% • Entry ${formatCryptoPrice(sig.entryPrice)} • Amt $${"%.2f".format(risk.orderNotionalUsdt)} • Status SIGNAL_DETECTED • SL ${formatCryptoPrice(sig.stopLoss)} / TP ${formatCryptoPrice(sig.takeProfit)}",
          notificationsEnabled = true,
          highPriority = false,
          destination = TradeNotificationDispatcher.DEST_SIGNAL,
          module = NotifModule.SIGNAL,
          type = NotifType.OPPORTUNITY
        )
      }
  }

  private fun maybeAutoExecuteBestSignal(signals: List<MarketSignal>, nowMs: Long) {
    val state = _uiState.value
    if (!state.strategyConfig.autoTradeEnabled) return
    if (state.isExecuting) return
    val candidate = signals.firstOrNull { sig ->
      val sideKey = "${sig.symbol.uppercase()}|${if (sig.action == SignalAction.BUY) "LONG" else "SHORT"}"
      sig.action != SignalAction.HOLD &&
        sig.id !in executedSignalIds &&
        (autoFailureBackoff[sideKey]?.second ?: 0L) <= nowMs &&
        SignalScannerEngine.validateRealExecution(
          signal = sig,
          strategy = state.strategyConfig,
          risk = state.riskConfig,
          account = state.account,
          openPositions = state.openPositions,
          stats = state.stats,
          lastSymbolEntryAtMs = lastSymbolEntryAtMs,
          nowMs = nowMs
        ) == null
    } ?: return
    executeSignal(candidate, source = "AI_AUTO")
  }

  fun selectTimeframe(timeframe: SignalTimeframe) {
    val updated = _uiState.value.strategyConfig.copy(timeframe = timeframe)
    store.saveStrategyConfig(updated)
    _uiState.update { it.copy(strategyConfig = updated) }
    scanNow()
  }

  fun selectStrategy(strategyName: String) {
    val updated = _uiState.value.strategyConfig.copy(strategyName = strategyName)
    store.saveStrategyConfig(updated)
    _uiState.update { it.copy(strategyConfig = updated) }
    scanNow()
  }

  fun toggleAutoTrade(enabled: Boolean) {
    if (enabled && _uiState.value.account.blockerReason != null) {
      _uiState.update {
        it.copy(bannerMessage = "Cannot enable Auto-Trade: ${_uiState.value.account.blockerReason}")
      }
      return
    }
    val updated = _uiState.value.strategyConfig.copy(autoTradeEnabled = enabled)
    store.saveStrategyConfig(updated)
    _uiState.update {
      it.copy(
        strategyConfig = updated,
        bannerMessage = if (enabled) {
          "AI Signal Auto-Trading ON (REAL BINANCE MAINNET • min ${updated.minConfidence}% conf)"
        } else {
          "AI Signal Auto-Trading paused."
        }
      )
    }
  }

  fun updateSettings(
    strategyName: String,
    timeframe: SignalTimeframe,
    minConfidence: Int,
    minRiskReward: Double,
    scanIntervalSeconds: Int,
    orderNotionalUsdt: Double,
    maxTradeAmountUsdt: Double,
    leverage: Int,
    maxOpenPositions: Int,
    maxDailyLossUsdt: Double,
    duplicateCooldownSeconds: Int,
    notificationsEnabled: Boolean
  ) {
    val safeMaxTrade = maxTradeAmountUsdt.coerceAtLeast(5.0)
    val safeLev = leverage.coerceIn(1, 20)
    val safeMaxOpen = maxOpenPositions.coerceIn(1, 10)
    val safeDaily = maxDailyLossUsdt.coerceAtLeast(5.0)
    val safeCooldown = duplicateCooldownSeconds.coerceIn(30, 7200)

    val newStrategy = _uiState.value.strategyConfig.copy(
      strategyName = strategyName,
      timeframe = timeframe,
      minConfidence = minConfidence.coerceIn(50, 95),
      minRiskReward = minRiskReward.coerceIn(1.0, 5.0),
      scanIntervalSeconds = scanIntervalSeconds.coerceIn(10, 180)
    )
    val newRisk = SignalRiskConfig(
      orderNotionalUsdt = orderNotionalUsdt.coerceIn(5.0, safeMaxTrade),
      maxTradeAmountUsdt = safeMaxTrade,
      leverage = safeLev,
      maxOpenPositions = safeMaxOpen,
      maxDailyLossUsdt = safeDaily,
      duplicateCooldownSeconds = safeCooldown,
      notificationsEnabled = notificationsEnabled
    )
    store.saveStrategyConfig(newStrategy)
    store.saveRiskConfig(newRisk)
    _uiState.update {
      it.copy(strategyConfig = newStrategy, riskConfig = newRisk)
    }

    viewModelScope.launch {
      val res = withContext(Dispatchers.IO) {
        backendClient.updateSignalConfig(
          UpdateModuleConfigRequest(
            maxTradeAmountUsdt = safeMaxTrade,
            maxDailyLossUsdt = safeDaily,
            leverage = safeLev,
            marginType = "ISOLATED",
            maxOpenPositions = safeMaxOpen,
            cooldownSeconds = safeCooldown
          )
        )
      }
      res.onSuccess {
        applyBackendState(it)
        val target = if (_uiState.value.account.viaDirectBypass) "device direct ledger" else "backend"
        _uiState.update { st -> st.copy(bannerMessage = "Signal Trading risk settings synced to $target.") }
      }.onFailure { err ->
        _uiState.update { st -> st.copy(bannerMessage = "Saved locally; sync failed: ${err.message}") }
      }
    }
  }

  fun executeSignal(signal: MarketSignal, source: String = "MANUAL") {
    val state = _uiState.value
    if (state.isExecuting) return
    val now = System.currentTimeMillis()
    val rejection = SignalScannerEngine.validateRealExecution(
      signal = signal,
      strategy = state.strategyConfig,
      risk = state.riskConfig,
      account = state.account,
      openPositions = state.openPositions,
      stats = state.stats,
      lastSymbolEntryAtMs = lastSymbolEntryAtMs,
      nowMs = now
    )
    if (rejection != null) {
      if (source == "MANUAL") _uiState.update { it.copy(bannerMessage = rejection) }
      return
    }

    val side = if (signal.action == SignalAction.BUY) "LONG" else "SHORT"
    val clientOrderId = "NMSO_${UUID.randomUUID().toString().replace("-", "").take(16)}"
    val amount = state.riskConfig.orderNotionalUsdt

    viewModelScope.launch {
      _uiState.update { it.copy(isExecuting = true, bannerMessage = null) }
      val res = withContext(Dispatchers.IO) {
        backendClient.openSignal(
          OpenSignalModuleRequest(
            symbol = signal.symbol,
            side = side,
            amountUsdt = amount,
            leverage = state.riskConfig.leverage,
            stopLoss = signal.stopLoss,
            takeProfit = signal.takeProfit,
            entryReason = "$source [${signal.strategyName} ${signal.timeframe.label}]: ${signal.rationale}",
            aiConfidence = signal.confidence,
            clientOrderId = clientOrderId
          )
        )
      }
      res.onSuccess { opened ->
        executedSignalIds.add(signal.id)
        lastSymbolEntryAtMs[signal.symbol.uppercase()] = System.currentTimeMillis()
        applyBackendState(opened.state)
        val pos = opened.position
        _uiState.update { cur ->
          cur.copy(
            isExecuting = false,
            signals = cur.signals.map { if (it.id == signal.id) it.copy(executed = true) else it },
            bannerMessage = "LIVE ${pos.side} ${pos.symbol} OPENED (#${pos.openOrderId}) @ ${formatCryptoPrice(pos.entryPrice)}"
          )
        }
        withContext(Dispatchers.IO) { backendClient.fetchAccount() }.onSuccess { acc ->
          _uiState.update { it.copy(account = acc, accountError = acc.blockerReason) }
        }
      }.onFailure { err ->
        val strings = stringsFor(notificationDispatcher.currentLanguage())
        val raw = err.message.orEmpty()
        val code = Regex("-\\d{3,4}").find(raw)?.value
          ?: if (raw.contains("HTTP 502") || raw.contains("HTTP 503")) "HTTP 502" else "FAILED"
        if (source == "AI_AUTO") {
          val sideKey = "${signal.symbol.uppercase()}|$side"
          val failures = (autoFailureBackoff[sideKey]?.first ?: 0) + 1
          autoFailureBackoff[sideKey] =
            failures to (System.currentTimeMillis() + OrderSafetyPolicy.signalFailureBackoffMs(failures))
        }
        val body = strings.signalRejectedBody
          .replace("{side}", side).replace("{symbol}", signal.symbol).replace("{code}", code)
        _uiState.update {
          it.copy(isExecuting = false, bannerMessage = body)
        }
        notificationDispatcher.postGenericNotification(
          // Stable per symbol/side/cause — never the random clientOrderId.
          idKey = OrderSafetyPolicy.signalFailureNotificationKey(signal.symbol, side, raw),
          title = strings.signalRejectedTitle.replace("{symbol}", signal.symbol),
          body = body,
          notificationsEnabled = state.riskConfig.notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_SIGNAL,
          module = NotifModule.SIGNAL,
          type = NotifType.ERROR
        )
        // Reconcile state with Binance to prevent duplicate retries
        withContext(Dispatchers.IO) { backendClient.syncSignal() }.onSuccess { applyBackendState(it) }
      }
    }
  }

  fun closePosition(position: ModulePositionDto, reason: String = "Manual Close") {
    if (_uiState.value.closingPositionId != null) return
    viewModelScope.launch {
      _uiState.update { it.copy(closingPositionId = position.id) }
      val res = withContext(Dispatchers.IO) {
        backendClient.closeSignal(position.id, reason)
      }
      res.onSuccess { closed ->
        applyBackendState(closed.state)
        val t = closed.closedTrade
        val sign = if (t.netRealizedPnlUsdt >= 0) "+" else ""
        _uiState.update {
          it.copy(
            closingPositionId = null,
            bannerMessage = "${t.result}: ${t.symbol} ${t.side} $sign$${"%.2f".format(t.netRealizedPnlUsdt)} (fees $${"%.4f".format(t.tradingFeesUsdt)})"
          )
        }
        withContext(Dispatchers.IO) { backendClient.fetchAccount() }.onSuccess { acc ->
          _uiState.update { it.copy(account = acc, accountError = acc.blockerReason) }
        }
      }.onFailure { err ->
        val strings = stringsFor(notificationDispatcher.currentLanguage())
        val raw = err.message.orEmpty()
        val isLiquidity = OrderSafetyPolicy.isPercentPriceMarketRejectText(raw)
        val isPending = raw.contains("CLOSE_PENDING", ignoreCase = true)
        val code = Regex("-\\d{4}").find(raw)?.value ?: if (isPending) "CLOSE_PENDING" else "CLOSE_FAILED"
        val body = when {
          isLiquidity && isPending -> strings.closeLiquidityPendingBody.replace("{code}", code)
          isLiquidity -> strings.closeLiquidityFailedBody.replace("{code}", code)
          else -> strings.closeFailedBody.replace("{symbol}", position.symbol).replace("{code}", code)
        }
        _uiState.update {
          it.copy(closingPositionId = null, bannerMessage = body)
        }
        notificationDispatcher.postGenericNotification(
          idKey = OrderSafetyPolicy.closeFailureNotificationKey("signal", "MAINNET", position.id, raw),
          title = strings.closeLiquidityTitle.replace("{symbol}", position.symbol),
          body = "${position.side} • Entry ${formatCryptoPrice(position.entryPrice)} • $body",
          notificationsEnabled = _uiState.value.riskConfig.notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_SIGNAL,
          symbol = position.symbol,
          environment = "MAINNET",
          module = NotifModule.SIGNAL,
          type = NotifType.ERROR
        )
      }
    }
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }
}
