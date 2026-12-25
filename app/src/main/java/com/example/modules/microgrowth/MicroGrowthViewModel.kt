package com.example.modules.microgrowth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.TradeNotificationDispatcher
import com.example.ui.notifications.TradeNotificationKind
import com.example.ui.notifications.TradeNotificationText
import com.example.ui.notifications.TradeOpenSummary
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Completely isolated ViewModel for the AI Micro Capital Growth Engine.
 * - Real Binance Spot MAINNET only (no Futures, leverage, borrowing, or simulation).
 * - Syncs account & open OCO protection every ~12s.
 * - Scans top liquid USDT Spot pairs (1H trend + 15M entry) every ~45s.
 * - Dispatches deduplicated Android notifications for all trade, protection, target, loss, and error events.
 */
class MicroGrowthViewModel(
  private val gateway: MicroGrowthGateway,
  private val notificationDispatcher: TradeNotificationDispatcher,
  private val spotClient: DirectBinanceSpotClient = DirectBinanceSpotClient()
) : ViewModel() {

  private val _uiState = MutableStateFlow(MicroGrowthUiState())
  val uiState: StateFlow<MicroGrowthUiState> = _uiState.asStateFlow()

  private val dispatchedNotifIds = mutableSetOf<String>()
  private val detectedOpportunityKeys = mutableSetOf<String>()
  private val scanSemaphore = Semaphore(4)

  init {
    startAccountSyncLoop()
    startScannerLoop()
  }

  private fun startAccountSyncLoop() {
    viewModelScope.launch {
      while (isActive) {
        syncAccountAndState(silent = true)
        delay(12_000L)
      }
    }
  }

  private fun startScannerLoop() {
    viewModelScope.launch {
      delay(1_200L)
      while (isActive) {
        scanNow(allowAutoTrade = true)
        delay(45_000L)
      }
    }
  }

  fun refreshAllNow() {
    viewModelScope.launch {
      syncAccountAndState(silent = false)
      scanNow(allowAutoTrade = false)
    }
  }

  fun clearBanner() {
    _uiState.update { it.copy(bannerMessage = null) }
  }

  private suspend fun syncAccountAndState(silent: Boolean) {
    if (!silent) {
      _uiState.update { it.copy(isLoadingAccount = true, accountError = null) }
    } else {
      _uiState.update { it.copy(isLoadingAccount = true) }
    }

    val stateRes = gateway.sync()
    val fetchedState = stateRes.getOrElse { gateway.fetchState().getOrNull() }
    val accRes = gateway.fetchAccount()

    _uiState.update { curr ->
      val nextAcc = accRes.getOrElse { curr.account }
      val nextState = fetchedState ?: curr.state
      curr.copy(
        account = nextAcc,
        state = nextState,
        isLoadingAccount = false,
        accountError = accRes.exceptionOrNull()?.message
      )
    }

    if (fetchedState != null) {
      dispatchUnacknowledgedNotifications(fetchedState)
    }
  }

  private fun dispatchUnacknowledgedNotifications(state: MicroGrowthStateDto) {
    val enabled = state.config.notificationsEnabled
    // Oldest first so a buy is never announced after its close.
    val unacked = state.notifications
      .filter { !it.acknowledged && it.id !in dispatchedNotifIds }
      .sortedBy { it.createdAtMs }
    if (unacked.isEmpty()) return

    val ackIds = mutableListOf<String>()
    for (n in unacked.take(10)) {
      // Consume the id only once posting settled; a missing OS permission
      // must leave the event retryable on the next sync.
      if (postMicroNotification(n, state, enabled)) {
        dispatchedNotifIds += n.id
        ackIds += n.id
      }
    }
    if (ackIds.isNotEmpty()) {
      viewModelScope.launch {
        gateway.ackNotifications(ackIds)
      }
    }
  }

  /**
   * Structured open/close posting for Micro Growth events, enriched from
   * the active position / closed-trade record in the same state snapshot.
   * Returns true when the event may be acknowledged upstream.
   */
  private fun postMicroNotification(
    n: MicroGrowthNotificationDto,
    state: MicroGrowthStateDto,
    enabled: Boolean
  ): Boolean {
    if (!enabled) return true
    // The open notification already shows verified SL/TP; a second
    // "protection placed" alert would only add noise.
    if (n.eventType == "PROTECTION_PLACED") return true
    val eventKey = "micro|${n.id}"
    val kind = TradeNotificationText.classify(n.eventType)
    val posted = when (kind) {
      TradeNotificationKind.OPEN -> {
        val pos = state.activePosition?.takeIf { it.symbol.equals(n.symbol, true) }
        val closed = state.closedTrades
          .filter { it.symbol.equals(n.symbol, true) }
          .maxByOrNull { it.closedAtMs }
        notificationDispatcher.postOrderOpenedNotification(
          TradeOpenSummary(
            symbol = n.symbol,
            positionSide = "LONG",
            leverage = 1,
            mode = "SPOT",
            source = "MICRO",
            entryPrice = pos?.entryPrice ?: closed?.entryPrice ?: 0.0,
            quantity = pos?.quantity ?: closed?.quantity ?: 0.0,
            stopLoss = pos?.stopLoss?.takeIf { it > 0.0 },
            takeProfit = pos?.takeProfit?.takeIf { it > 0.0 },
            orderId = pos?.buyOrderId?.takeIf { it.isNotBlank() }
              ?: closed?.buyOrderId?.takeIf { it.isNotBlank() },
            stopLossVerified = pos?.slVerified ?: false,
            takeProfitVerified = pos?.tpVerified ?: false,
            eventKey = eventKey,
            openedAtMs = pos?.openedAtMs ?: n.createdAtMs,
            destination = TradeNotificationDispatcher.DEST_MICRO
          ),
          notificationsEnabled = true
        )
      }
      TradeNotificationKind.CLOSE -> {
        val trade = state.closedTrades
          .filter { it.symbol.equals(n.symbol, true) }
          .maxByOrNull { it.closedAtMs }
        val reason = when (n.eventType) {
          "SL_TRIGGERED" -> "Stop Loss Triggered"
          "TP_TRIGGERED" -> "Take Profit Triggered"
          else -> trade?.exitReason?.takeIf { it.isNotBlank() } ?: "Position Closed"
        }
        val invested = trade?.investedUsdt?.takeIf { it > 0.0 } ?: 0.0
        notificationDispatcher.postTradeClosedNotification(
          TradeCloseSummary(
            symbol = n.symbol,
            positionSide = "LONG",
            leverage = 1,
            mode = "SPOT",
            entryPrice = trade?.entryPrice ?: 0.0,
            exitPrice = trade?.exitPrice ?: 0.0,
            quantity = trade?.quantity ?: 0.0,
            netPnlUsdt = trade?.netRealizedPnlUsdt ?: 0.0,
            roePct = if (invested > 0.0) {
              (trade?.netRealizedPnlUsdt ?: 0.0) / invested * 100.0
            } else 0.0,
            totalFeesUsdt = trade?.tradingFeesUsdt ?: 0.0,
            durationMs = trade?.durationMs ?: 0L,
            closingReason = reason,
            eventKey = eventKey,
            orderId = trade?.sellOrderId?.takeIf { it.isNotBlank() },
            openedAtMs = trade?.openedAtMs ?: 0L,
            closedAtMs = trade?.closedAtMs ?: n.createdAtMs,
            destination = TradeNotificationDispatcher.DEST_MICRO
          ),
          notificationsEnabled = true
        )
      }
      else -> notificationDispatcher.postGenericNotification(
        idKey = eventKey,
        title = n.title,
        body = n.body,
        notificationsEnabled = true,
        highPriority = n.eventType in setOf(
          "PROTECTION_FAILED", "API_ERROR",
          "DAILY_LOSS_LIMIT_REACHED", "DAILY_TARGET_REACHED"
        ),
        kind = kind,
        destination = TradeNotificationDispatcher.DEST_MICRO,
        symbol = n.symbol
      )
    }
    if (posted) return true
    return notificationDispatcher.isEventSeen(listOf(eventKey, "gen|$eventKey"))
  }

  fun scanNow(allowAutoTrade: Boolean = false) {
    if (_uiState.value.isScanning) return
    viewModelScope.launch {
      _uiState.update { it.copy(isScanning = true, scannerError = null) }
      try {
        val snapshot = _uiState.value
        val acc = snapshot.account
        val st = snapshot.state
        val cfg = st.config
        val stats = MicroGrowthAnalysisEngine.computeStats(st.closedTrades, st.entryTimestampsMs, cfg)
        val hasOpen = st.activePosition != null

        val tickers = spotClient.getSpotTickers24h()
          .filter { t ->
            t.symbol.endsWith("USDT") &&
              !t.symbol.endsWith("UPUSDT") &&
              !t.symbol.endsWith("DOWNUSDT") &&
              !t.symbol.endsWith("BEARUSDT") &&
              !t.symbol.endsWith("BULLUSDT") &&
              t.quoteVolume >= 1_000_000.0
          }
          .sortedByDescending { it.quoteVolume }
          .take(20)

        val symbols = tickers.map { it.symbol }
        val filtersBySym = spotClient.getSpotExchangeInfo(symbols).associateBy { it.symbol }
        val eligibleTickers = tickers.filter { filtersBySym.containsKey(it.symbol) }.take(16)
        val nowMs = System.currentTimeMillis()

        val evaluated = coroutineScope {
          eligibleTickers.map { ticker ->
            async {
              scanSemaphore.withPermit {
                runCatching {
                  val f = filtersBySym[ticker.symbol] ?: return@runCatching null
                  val book = spotClient.getSpotBookTicker(ticker.symbol)
                  val candles1h = spotClient.getSpotKlines(ticker.symbol, "1h", 60)
                  val candles15m = spotClient.getSpotKlines(ticker.symbol, "15m", 90)
                  if (candles1h.size < 30 || candles15m.size < 35) return@runCatching null
                  MicroGrowthAnalysisEngine.evaluateCandidate(
                    symbol = ticker.symbol,
                    filters = f,
                    book = book,
                    quoteVolume24h = ticker.quoteVolume,
                    candles1h = candles1h,
                    candles15m = candles15m,
                    account = acc,
                    config = cfg,
                    stats = stats,
                    hasActivePosition = hasOpen,
                    nowMs = nowMs
                  )
                }.getOrNull()
              }
            }
          }.awaitAll().filterNotNull()
        }

        val ranked = evaluated.sortedWith(
          compareByDescending<MicroGrowthCandidate> { it.eligible }
            .thenByDescending { it.rankScore }
        )

        _uiState.update {
          it.copy(
            candidates = ranked,
            isScanning = false,
            lastScanAtMs = nowMs,
            scannedPairsCount = ranked.size,
            scannerError = null
          )
        }

        // Notify once per UTC day per newly detected eligible opportunity
        val best = ranked.firstOrNull { it.eligible }
        if (best != null) {
          val oppKey = "${MicroGrowthAnalysisEngine.utcDayKey(nowMs)}_${best.symbol}"
          if (oppKey !in detectedOpportunityKeys) {
            detectedOpportunityKeys += oppKey
            notificationDispatcher.postGenericNotification(
              idKey = "mg_opp_$oppKey",
              title = "Micro Growth • Opportunity Detected (${best.symbol})",
              body = "1H+15M bullish • Exp NET +$${"%.4f".format(best.expectedNetProfitUsdt)} • NET R:R ${"%.2f".format(best.netRewardRisk)}:1",
              notificationsEnabled = cfg.notificationsEnabled,
              highPriority = true,
              destination = TradeNotificationDispatcher.DEST_MICRO
            )
          }

          if (allowAutoTrade && cfg.autoTradeEnabled && !hasOpen && acc.connected && acc.blockerReason == null && !stats.dailyLossLimitReached && !stats.dailyTargetReached && stats.todayEntriesCount < cfg.maxEntriesPerDay) {
            executeCandidate(best, sourceLabel = "AI Auto-Entry")
          }
        }
      } catch (e: Exception) {
        _uiState.update {
          it.copy(
            isScanning = false,
            scannerError = e.message ?: "Unable to scan Binance Spot markets."
          )
        }
        notificationDispatcher.postGenericNotification(
          idKey = "mg_scan_err_${MicroGrowthAnalysisEngine.utcDayKey(System.currentTimeMillis())}_${(e.message ?: "scan").hashCode()}",
          title = "Micro Growth • Scanner Error",
          body = e.message ?: "Market scan failed.",
          notificationsEnabled = _uiState.value.state.config.notificationsEnabled,
          highPriority = false,
          destination = TradeNotificationDispatcher.DEST_MICRO
        )
      }
    }
  }

  fun executeCandidate(candidate: MicroGrowthCandidate, sourceLabel: String = "Manual Spot Entry") {
    if (_uiState.value.isExecutingOrder) return
    val curr = _uiState.value
    if (!candidate.eligible) {
      _uiState.update { it.copy(bannerMessage = candidate.skipReason ?: "Candidate skipped by risk/filter rules.") }
      return
    }
    if (curr.state.activePosition != null) {
      _uiState.update { it.copy(bannerMessage = "Max 1 open position active. Close it first.") }
      return
    }
    if (!curr.account.connected || curr.account.blockerReason != null) {
      _uiState.update { it.copy(bannerMessage = curr.account.blockerReason ?: "Connect Binance MAINNET Spot key first.") }
      return
    }

    viewModelScope.launch {
      _uiState.update { it.copy(isExecutingOrder = true, bannerMessage = null) }
      val cid = "NMMG_${System.currentTimeMillis().toString(36)}"

      val req = OpenMicroGrowthRequest(
        symbol = candidate.symbol,
        stopLoss = candidate.stopLoss,
        takeProfit = candidate.takeProfit,
        entryReason = "$sourceLabel: ${candidate.rationale}",
        clientOrderId = cid
      )
      val res = gateway.open(req)
      if (res.isSuccess) {
        val resp = res.getOrThrow()
        _uiState.update {
          it.copy(
            isExecutingOrder = false,
            state = resp.state,
            bannerMessage = if (resp.position.slVerified && resp.position.tpVerified) {
              "Spot BUY confirmed & OCO SL/TP verified on ${resp.position.symbol}."
            } else {
              "Spot BUY confirmed on ${resp.position.symbol} — verify SL/TP alert!"
            }
          )
        }
        dispatchUnacknowledgedNotifications(resp.state)
        syncAccountAndState(silent = true)
      } else {
        val errMsg = res.exceptionOrNull()?.message ?: "Spot order rejected."
        _uiState.update { it.copy(isExecutingOrder = false, bannerMessage = errMsg) }
        notificationDispatcher.postGenericNotification(
          idKey = "mg_err_$cid",
          title = "Micro Growth • Order Error (${candidate.symbol})",
          body = errMsg,
          notificationsEnabled = curr.state.config.notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_MICRO
        )
        syncAccountAndState(silent = true)
      }
    }
  }

  fun closeActivePosition(reason: String = "Manual Close") {
    if (_uiState.value.isClosingPosition) return
    val pos = _uiState.value.state.activePosition ?: return
    viewModelScope.launch {
      _uiState.update { it.copy(isClosingPosition = true, bannerMessage = null) }
      val res = gateway.close(reason)
      if (res.isSuccess) {
        val resp = res.getOrThrow()
        val pnl = resp.closedTrade.netRealizedPnlUsdt
        val sign = if (pnl >= 0.0) "+" else ""
        _uiState.update {
          it.copy(
            isClosingPosition = false,
            state = resp.state,
            bannerMessage = "Closed ${pos.symbol}: ${resp.closedTrade.result} ($sign$${"%.4f".format(pnl)} net after fees)."
          )
        }
        dispatchUnacknowledgedNotifications(resp.state)
        syncAccountAndState(silent = true)
      } else {
        val errMsg = res.exceptionOrNull()?.message ?: "Failed to close position."
        _uiState.update { it.copy(isClosingPosition = false, bannerMessage = errMsg) }
        notificationDispatcher.postGenericNotification(
          idKey = "mg_close_err_${pos.id}_${errMsg.hashCode()}",
          title = "Micro Growth • Close Error (${pos.symbol})",
          body = errMsg,
          notificationsEnabled = _uiState.value.state.config.notificationsEnabled,
          highPriority = true,
          destination = TradeNotificationDispatcher.DEST_MICRO
        )
      }
    }
  }

  fun toggleAutoTrade(enabled: Boolean) {
    viewModelScope.launch {
      val res = gateway.updateConfig(UpdateMicroGrowthConfigRequest(autoTradeEnabled = enabled))
      res.onSuccess { st ->
        _uiState.update {
          it.copy(
            state = st,
            bannerMessage = if (enabled) {
              "Auto-Trade ON — only executes when all strict Spot rules & MIN_NOTIONAL pass."
            } else {
              "Auto-Trade paused."
            }
          )
        }
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = err.message ?: "Unable to update Auto-Trade.") }
      }
    }
  }

  fun updateSettings(
    maxAllocationPct: Double? = null,
    targetRiskPct: Double? = null,
    maxRiskPct: Double? = null,
    dailyMaxLossUsdt: Double? = null,
    dailyProfitTargetMinUsdt: Double? = null,
    dailyProfitTargetMaxUsdt: Double? = null,
    minNetRewardRisk: Double? = null,
    notificationsEnabled: Boolean? = null
  ) {
    viewModelScope.launch {
      val res = gateway.updateConfig(
        UpdateMicroGrowthConfigRequest(
          maxAllocationPct = maxAllocationPct?.coerceIn(0.10, 0.90),
          targetRiskPct = targetRiskPct?.coerceIn(0.002, 0.02),
          maxRiskPct = maxRiskPct?.coerceIn(0.005, 0.02),
          dailyMaxLossUsdt = dailyMaxLossUsdt?.coerceIn(0.01, 0.09),
          dailyProfitTargetMinUsdt = dailyProfitTargetMinUsdt?.coerceAtLeast(0.05),
          dailyProfitTargetMaxUsdt = dailyProfitTargetMaxUsdt?.coerceAtLeast(0.10),
          minNetRewardRisk = minNetRewardRisk?.coerceAtLeast(1.5),
          notificationsEnabled = notificationsEnabled
        )
      )
      res.onSuccess { st ->
        _uiState.update { it.copy(state = st, bannerMessage = "Micro Growth rules saved (hard safety caps enforced).") }
      }.onFailure { err ->
        _uiState.update { it.copy(bannerMessage = err.message ?: "Failed to save rules.") }
      }
    }
  }
}
