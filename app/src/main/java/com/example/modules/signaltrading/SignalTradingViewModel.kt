package com.example.modules.signaltrading

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.SecureBinanceVault
import com.example.data.remote.BinanceSpotOrderRequest
import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.repository.MarketDataRepository
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCryptoPrice
import com.example.ui.notifications.TradeNotificationDispatcher
import com.example.ui.notifications.TradeOpenSummary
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
  private val notificationDispatcher: TradeNotificationDispatcher,
  private val secureBinanceVault: SecureBinanceVault,
  private val currentUserId: String,
  private val directBinanceClient: DirectBinanceFuturesClient = DirectBinanceFuturesClient()
) : ViewModel() {

  private val _uiState = MutableStateFlow(SignalTradingUiState())
  val uiState: StateFlow<SignalTradingUiState> = _uiState.asStateFlow()

  private val lastSymbolEntryAtMs = mutableMapOf<String, Long>()
  private val notifiedSignalIds = mutableSetOf<String>()

  init {
    val strategy = store.loadStrategyConfig()
    val risk = store.loadRiskConfig()
    val positions = store.loadOpenPositions()
    val history = store.loadHistory()
    val creds = runCatching { secureBinanceVault.getCredentials(currentUserId) }.getOrNull()
    _uiState.update {
      it.copy(
        strategyConfig = strategy,
        riskConfig = risk,
        openPositions = positions,
        history = history,
        stats = SignalScannerEngine.computeStats(history),
        binanceVaultConnected = creds != null,
        binanceVaultEnv = creds?.environment.orEmpty()
      )
    }
    observeLiveTickers()
    startScannerLoop()
    startPositionMonitorLoop()
  }

  private fun observeLiveTickers() {
    viewModelScope.launch {
      marketRepo.liveTickers.collect { entities ->
        if (entities.isEmpty()) return@collect
        val updates = entities.filter { it.lastPrice > 0.0 }.associate { it.symbol to it.lastPrice }
        if (updates.isNotEmpty()) {
          _uiState.update { cur ->
            val merged = cur.livePrices + updates
            val refreshedPositions = cur.openPositions.map { pos ->
              val mark = merged[pos.symbol] ?: pos.markPrice
              pos.copy(
                markPrice = mark,
                unrealizedPnlUsdt = SignalScannerEngine.computeUnrealizedPnl(pos, mark)
              )
            }
            cur.copy(livePrices = merged, openPositions = refreshedPositions)
          }
        }
      }
    }
  }

  private fun startScannerLoop() {
    viewModelScope.launch {
      delay(800L)
      while (isActive) {
        scanMarketsNow()
        val intervalSec = _uiState.value.strategyConfig.scanIntervalSeconds.coerceIn(10, 180)
        delay(intervalSec * 1000L)
      }
    }
  }

  private fun startPositionMonitorLoop() {
    viewModelScope.launch {
      while (isActive) {
        monitorSimulationPositions()
        delay(2_500L)
      }
    }
  }

  fun refreshVaultStatus() {
    val creds = runCatching { secureBinanceVault.getCredentials(currentUserId) }.getOrNull()
    _uiState.update {
      it.copy(
        binanceVaultConnected = creds != null,
        binanceVaultEnv = creds?.environment.orEmpty()
      )
    }
  }

  fun scanMarketsNow() {
    if (_uiState.value.isScanning) return
    viewModelScope.launch {
      val cfg = _uiState.value.strategyConfig
      _uiState.update { it.copy(isScanning = true, errorMessage = null) }
      try {
        val pairs = cfg.watchlist.distinct().take(12)
        val newSignals = mutableListOf<MarketSignal>()
        val priceMap = mutableMapOf<String, Double>()
        val now = System.currentTimeMillis()

        val tickerRes = withContext(Dispatchers.IO) {
          marketRepo.refreshTickers(symbols = pairs, testnet = cfg.executionMode == SignalExecutionMode.BINANCE_TESTNET)
        }
        tickerRes.getOrNull()?.forEach { t ->
          if (t.lastPrice > 0.0) priceMap[t.symbol] = t.lastPrice
        }

        for (sym in pairs) {
          val klinesRes = withContext(Dispatchers.IO) {
            marketRepo.fetchKlines(
              symbol = sym,
              interval = cfg.timeframe.interval,
              limit = 100,
              testnet = cfg.executionMode == SignalExecutionMode.BINANCE_TESTNET
            )
          }
          val candles = klinesRes.getOrNull().orEmpty()
          if (candles.size < 20) continue
          val snapshot = withContext(Dispatchers.Default) {
            TechnicalIndicators.analyze(sym, candles)
          }
          val sig = withContext(Dispatchers.Default) {
            SignalScannerEngine.evaluateSignal(
              symbol = sym,
              timeframe = cfg.timeframe,
              candles = candles,
              snapshot = snapshot,
              strategy = cfg,
              nowMs = now
            )
          }
          if (sig.entryPrice > 0.0) priceMap[sym] = sig.entryPrice
          newSignals += sig
        }

        val sorted = newSignals.sortedWith(
          compareByDescending<MarketSignal> { it.action != SignalAction.HOLD }
            .thenByDescending { it.confidence }
        )

        _uiState.update { cur ->
          cur.copy(
            signals = sorted,
            livePrices = cur.livePrices + priceMap,
            isScanning = false,
            lastScanAtMs = System.currentTimeMillis(),
            scannedPairsCount = pairs.size
          )
        }

        // Notify high-conviction fresh BUY/SELL signals
        val risk = _uiState.value.riskConfig
        sorted.filter { it.action != SignalAction.HOLD && it.confidence >= cfg.minConfidence }.forEach { sig ->
          if (notifiedSignalIds.add(sig.id)) {
            if (notifiedSignalIds.size > 150) notifiedSignalIds.clear()
            notificationDispatcher.postGenericNotification(
              idKey = "sig_alert_${sig.id}",
              title = "AI Signal ${sig.action.name} ${sig.symbol} (${sig.timeframe.label})",
              body = "Conf ${sig.confidence}% • Entry ${formatCryptoPrice(sig.entryPrice)} | SL ${formatCryptoPrice(sig.stopLoss)} | TP ${formatCryptoPrice(sig.takeProfit)} (R:R ${"%.2f".format(sig.riskRewardRatio)})",
              notificationsEnabled = risk.notificationsEnabled,
              highPriority = true
            )
          }
        }

        // Optional AI Auto-Trading on top qualifying signal
        if (_uiState.value.strategyConfig.autoTradeEnabled) {
          val candidate = sorted.firstOrNull {
            it.action != SignalAction.HOLD && it.confidence >= cfg.minConfidence
          }
          if (candidate != null) {
            executeSignal(candidate, source = "AI_AUTO")
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _uiState.update {
          it.copy(
            isScanning = false,
            errorMessage = "Scanner error: ${e.message ?: "Unable to fetch market data."}"
          )
        }
      }
    }
  }

  fun selectTimeframe(tf: SignalTimeframe) {
    val updated = _uiState.value.strategyConfig.copy(timeframe = tf)
    store.saveStrategyConfig(updated)
    _uiState.update { it.copy(strategyConfig = updated) }
    scanMarketsNow()
  }

  fun selectStrategy(strategyName: String) {
    val updated = _uiState.value.strategyConfig.copy(strategyName = strategyName)
    store.saveStrategyConfig(updated)
    _uiState.update { it.copy(strategyConfig = updated) }
    scanMarketsNow()
  }

  fun toggleAutoTrade(enabled: Boolean) {
    val updated = _uiState.value.strategyConfig.copy(autoTradeEnabled = enabled)
    store.saveStrategyConfig(updated)
    _uiState.update {
      it.copy(
        strategyConfig = updated,
        bannerMessage = if (enabled) {
          "Signal AI Auto-Trade ON (${updated.executionMode.badge} • min ${updated.minConfidence}%)"
        } else {
          "Signal AI Auto-Trade paused."
        }
      )
    }
  }

  fun selectExecutionMode(mode: SignalExecutionMode) {
    refreshVaultStatus()
    if (mode.isRealBinance) {
      val creds = runCatching { secureBinanceVault.getCredentials(currentUserId) }.getOrNull()
      if (creds == null) {
        _uiState.update {
          it.copy(
            bannerMessage = "No Binance API keys found in vault. Staying in SIMULATION mode until connected in Binance Settings."
          )
        }
        return
      }
      val expectedEnv = if (mode == SignalExecutionMode.BINANCE_LIVE) "MAINNET" else "TESTNET"
      if (!creds.environment.equals(expectedEnv, ignoreCase = true)) {
        _uiState.update {
          it.copy(
            bannerMessage = "Connected Binance vault is ${creds.environment}, not $expectedEnv. Switch rejected to protect orders."
          )
        }
        return
      }
    }
    val updated = _uiState.value.strategyConfig.copy(executionMode = mode)
    store.saveStrategyConfig(updated)
    _uiState.update {
      it.copy(
        strategyConfig = updated,
        bannerMessage = "Signal execution mode set to ${mode.badge}."
      )
    }
  }

  fun updateSettings(
    strategyName: String,
    minConfidence: Int,
    minRiskReward: Double,
    atrSlMult: Double,
    atrTpMult: Double,
    scanIntervalSec: Int,
    orderNotionalUsdt: Double,
    leverage: Int,
    maxOpenPositions: Int,
    maxDailyLossUsdt: Double,
    duplicateCooldownMin: Int,
    notificationsEnabled: Boolean
  ) {
    val curS = _uiState.value.strategyConfig
    val curR = _uiState.value.riskConfig
    val nextS = curS.copy(
      strategyName = strategyName,
      minConfidence = minConfidence.coerceIn(50, 95),
      minRiskReward = minRiskReward.coerceIn(1.0, 5.0),
      atrSlMultiplier = atrSlMult.coerceIn(0.6, 5.0),
      atrTpMultiplier = atrTpMult.coerceIn(1.0, 10.0),
      scanIntervalSeconds = scanIntervalSec.coerceIn(10, 180)
    )
    val nextR = curR.copy(
      orderNotionalUsdt = orderNotionalUsdt.coerceIn(5.0, 50_000.0),
      leverage = leverage.coerceIn(1, 20),
      maxOpenPositions = maxOpenPositions.coerceIn(1, 10),
      maxDailyLossUsdt = maxDailyLossUsdt.coerceIn(10.0, 100_000.0),
      duplicateCooldownMinutes = duplicateCooldownMin.coerceIn(1, 240),
      notificationsEnabled = notificationsEnabled
    )
    store.saveStrategyConfig(nextS)
    store.saveRiskConfig(nextR)
    _uiState.update {
      it.copy(
        strategyConfig = nextS,
        riskConfig = nextR,
        bannerMessage = "Signal Trading strategy & risk settings saved (isolated from Main Trading)."
      )
    }
  }

  fun resetVirtualBalance(amount: Double = 5000.0) {
    val updated = _uiState.value.riskConfig.copy(virtualBalanceUsdt = amount.coerceIn(100.0, 1_000_000.0))
    store.saveRiskConfig(updated)
    _uiState.update {
      it.copy(
        riskConfig = updated,
        bannerMessage = "Signal Trading virtual balance set to $${"%.2f".format(updated.virtualBalanceUsdt)} (SIM)."
      )
    }
  }

  fun executeSignal(signal: MarketSignal, source: String = "MANUAL") {
    val state = _uiState.value
    if (state.isExecuting) return
    val now = System.currentTimeMillis()
    val rejection = SignalScannerEngine.validateSignalExecution(
      signal = signal,
      strategy = state.strategyConfig,
      risk = state.riskConfig,
      openPositions = state.openPositions,
      history = state.history,
      lastSymbolEntryAtMs = lastSymbolEntryAtMs,
      nowMs = now
    )
    if (rejection != null) {
      if (source == "MANUAL") _uiState.update { it.copy(bannerMessage = rejection) }
      return
    }

    val mode = state.strategyConfig.executionMode
    val side = if (signal.action == SignalAction.BUY) "LONG" else "SHORT"
    val binanceSide = if (signal.action == SignalAction.BUY) "BUY" else "SELL"

    if (mode.isRealBinance) {
      viewModelScope.launch {
        executeViaExistingBinanceClient(signal, side, binanceSide, mode, source)
      }
    } else {
      openSimulationPosition(signal, side, source, now)
    }
  }

  private fun openSimulationPosition(signal: MarketSignal, side: String, source: String, now: Long) {
    val risk = _uiState.value.riskConfig
    val qty = risk.orderNotionalUsdt / signal.entryPrice
    val pos = SignalPosition(
      id = UUID.randomUUID().toString(),
      signalId = signal.id,
      symbol = signal.symbol,
      side = side,
      mode = SignalExecutionMode.SIMULATION,
      entryPrice = signal.entryPrice,
      markPrice = signal.entryPrice,
      quantity = qty,
      notionalUsdt = risk.orderNotionalUsdt,
      leverage = risk.leverage,
      stopLoss = signal.stopLoss,
      takeProfit = signal.takeProfit,
      openedAtMs = now
    )
    lastSymbolEntryAtMs[signal.symbol.uppercase()] = now
    val updatedPositions = listOf(pos) + _uiState.value.openPositions
    store.saveOpenPositions(updatedPositions)
    _uiState.update { cur ->
      cur.copy(
        openPositions = updatedPositions,
        signals = cur.signals.map { if (it.id == signal.id) it.copy(executed = true) else it },
        bannerMessage = "SIMULATION $side ${signal.symbol} @ ${formatCryptoPrice(signal.entryPrice)} • SL ${formatCryptoPrice(signal.stopLoss)} / TP ${formatCryptoPrice(signal.takeProfit)}"
      )
    }
    notificationDispatcher.postOrderOpenedNotification(
      summary = TradeOpenSummary(
        symbol = signal.symbol,
        positionSide = side,
        leverage = risk.leverage,
        mode = "SIGNAL_SIM",
        source = source,
        entryPrice = signal.entryPrice,
        quantity = qty,
        stopLoss = signal.stopLoss,
        takeProfit = signal.takeProfit,
        orderId = pos.id.take(8)
      ),
      notificationsEnabled = risk.notificationsEnabled
    )
  }

  private suspend fun executeViaExistingBinanceClient(
    signal: MarketSignal,
    side: String,
    binanceSide: String,
    mode: SignalExecutionMode,
    source: String
  ) {
    val creds = runCatching { secureBinanceVault.getCredentials(currentUserId) }.getOrNull()
    val expectedEnv = if (mode == SignalExecutionMode.BINANCE_LIVE) "MAINNET" else "TESTNET"
    if (creds == null || !creds.environment.equals(expectedEnv, ignoreCase = true)) {
      _uiState.update { it.copy(bannerMessage = "Binance $expectedEnv credentials missing or mismatched. Order cancelled.") }
      return
    }
    val risk = _uiState.value.riskConfig
    _uiState.update { it.copy(isExecuting = true) }
    try {
      val req = BinanceSpotOrderRequest(
        symbol = signal.symbol,
        side = binanceSide,
        type = "MARKET",
        notionalUsdt = risk.orderNotionalUsdt,
        stopLoss = signal.stopLoss,
        takeProfit = signal.takeProfit,
        marketCategory = "FUTURES",
        leverage = risk.leverage,
        marginType = "ISOLATED"
      )
      val res = withContext(Dispatchers.IO) {
        directBinanceClient.placeFuturesOrder(
          apiKey = creds.apiKey,
          apiSecret = creds.apiSecret,
          env = expectedEnv,
          req = req
        )
      }
      val order = res.order
      val fillPrice = order.avgFillPrice.takeIf { it > 0.0 } ?: order.price.takeIf { it > 0.0 } ?: signal.entryPrice
      val fillQty = order.executedQty.takeIf { it > 0.0 } ?: order.origQty
      val now = System.currentTimeMillis()
      val pos = SignalPosition(
        id = UUID.randomUUID().toString(),
        signalId = signal.id,
        symbol = signal.symbol,
        side = side,
        mode = mode,
        entryPrice = fillPrice,
        markPrice = fillPrice,
        quantity = fillQty,
        notionalUsdt = risk.orderNotionalUsdt,
        leverage = risk.leverage,
        stopLoss = signal.stopLoss,
        takeProfit = signal.takeProfit,
        openedAtMs = now,
        orderId = order.orderId,
        stopLossVerified = order.stopLossVerified,
        takeProfitVerified = order.takeProfitVerified
      )
      lastSymbolEntryAtMs[signal.symbol.uppercase()] = now
      val updatedPositions = listOf(pos) + _uiState.value.openPositions
      store.saveOpenPositions(updatedPositions)
      _uiState.update { cur ->
        cur.copy(
          isExecuting = false,
          openPositions = updatedPositions,
          signals = cur.signals.map { if (it.id == signal.id) it.copy(executed = true) else it },
          bannerMessage = "${mode.badge} $side ${signal.symbol} filled (#${order.orderId}) @ ${formatCryptoPrice(fillPrice)}"
        )
      }
      notificationDispatcher.postOrderOpenedNotification(
        summary = TradeOpenSummary(
          symbol = signal.symbol,
          positionSide = side,
          leverage = risk.leverage,
          mode = mode.badge,
          source = source,
          entryPrice = fillPrice,
          quantity = fillQty,
          stopLoss = signal.stopLoss,
          takeProfit = signal.takeProfit,
          orderId = order.orderId,
          stopLossVerified = order.stopLossVerified,
          takeProfitVerified = order.takeProfitVerified
        ),
        notificationsEnabled = risk.notificationsEnabled
      )
    } catch (e: CancellationException) {
      _uiState.update { it.copy(isExecuting = false) }
      throw e
    } catch (e: Exception) {
      _uiState.update {
        it.copy(
          isExecuting = false,
          bannerMessage = "Binance order error: ${e.message ?: "execution failed"}"
        )
      }
    }
  }

  fun closePosition(position: SignalPosition, reason: String = "MANUAL_CLOSE") {
    val state = _uiState.value
    val mark = state.livePrices[position.symbol] ?: position.markPrice.takeIf { it > 0.0 } ?: position.entryPrice
    if (position.mode.isRealBinance) {
      // Remove from local Signal tracker without altering Main Trading positions
      val remaining = state.openPositions.filterNot { it.id == position.id }
      store.saveOpenPositions(remaining)
      _uiState.update {
        it.copy(
          openPositions = remaining,
          bannerMessage = "Removed ${position.symbol} from Signal monitor. Manage real exchange position in Portfolio."
        )
      }
      return
    }
    settleSimulationPosition(position, mark, reason)
  }

  private fun monitorSimulationPositions() {
    val state = _uiState.value
    val simPositions = state.openPositions.filter { it.mode == SignalExecutionMode.SIMULATION }
    if (simPositions.isEmpty()) return
    simPositions.forEach { pos ->
      val mark = state.livePrices[pos.symbol] ?: return@forEach
      val exitReason = SignalScannerEngine.evaluatePositionExit(pos, mark)
      if (exitReason != null) {
        settleSimulationPosition(pos, mark, exitReason)
      }
    }
  }

  private fun settleSimulationPosition(position: SignalPosition, exitPrice: Double, reason: String) {
    val state = _uiState.value
    val pnl = SignalScannerEngine.computeUnrealizedPnl(position, exitPrice)
    val margin = (position.notionalUsdt / position.leverage.coerceAtLeast(1)).coerceAtLeast(1.0)
    val roe = (pnl / margin) * 100.0
    val now = System.currentTimeMillis()
    val record = SignalHistoryRecord(
      id = UUID.randomUUID().toString(),
      symbol = position.symbol,
      side = position.side,
      mode = position.mode,
      entryPrice = position.entryPrice,
      exitPrice = exitPrice,
      quantity = position.quantity,
      notionalUsdt = position.notionalUsdt,
      leverage = position.leverage,
      netPnlUsdt = pnl,
      roePct = roe,
      closeReason = reason,
      openedAtMs = position.openedAtMs,
      closedAtMs = now,
      orderId = position.orderId
    )

    val remaining = state.openPositions.filterNot { it.id == position.id }
    val nextHistory = (listOf(record) + state.history).take(200)
    val nextRisk = state.riskConfig.copy(
      virtualBalanceUsdt = (state.riskConfig.virtualBalanceUsdt + pnl).coerceAtLeast(0.0)
    )
    store.saveOpenPositions(remaining)
    store.saveHistory(nextHistory)
    store.saveRiskConfig(nextRisk)

    val sign = if (pnl >= 0.0) "+" else ""
    _uiState.update {
      it.copy(
        openPositions = remaining,
        history = nextHistory,
        riskConfig = nextRisk,
        stats = SignalScannerEngine.computeStats(nextHistory, now),
        bannerMessage = "SIM $reason: ${position.symbol} ${position.side} $sign$${"%.2f".format(pnl)}"
      )
    }
    notificationDispatcher.postGenericNotification(
      idKey = "sig_close_${record.id}",
      title = "Signal ${position.symbol} ${position.side} $reason",
      body = "SIM PnL $sign$${"%.2f".format(pnl)} (${"%.1f".format(roe)}% ROE) • Exit ${formatCryptoPrice(exitPrice)}",
      notificationsEnabled = nextRisk.notificationsEnabled,
      highPriority = true
    )
  }

  fun clearHistory() {
    store.saveHistory(emptyList())
    _uiState.update {
      it.copy(
        history = emptyList(),
        stats = SignalTradingStats(),
        bannerMessage = "Signal Trading history cleared."
      )
    }
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }
}
