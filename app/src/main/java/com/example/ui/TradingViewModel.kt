package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppNotificationDao
import com.example.data.local.AppNotificationEntity
import com.example.data.local.AppPreferencesStore
import com.example.data.local.CachedTickerEntity
import com.example.data.local.DashboardWidgetIds
import com.example.data.local.LocalPinSession
import com.example.data.local.LocalPinTradingStore
import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.BacktestReport
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.JournalEntry
import com.example.data.model.OpenOrder
import com.example.data.model.PriceAlert
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.model.TradingStrategy
import com.example.data.model.UserProfile
import com.example.data.remote.AiChatHistoryItemDto
import com.example.data.remote.AiChatRequest
import com.example.data.remote.AiVisionRequest
import com.example.data.remote.AnalyzeMarketsRequest
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.BinanceDiagnosticsResponse
import com.example.data.remote.BinanceFuturesAccountResponse
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceSpotOrderRequest
import com.example.data.remote.ConnectBinanceRequest
import com.example.data.remote.NemotradeBackendApi
import com.example.data.remote.NetworkFactory
import com.example.data.remote.SetFuturesLeverageRequest
import com.example.data.remote.StartEngineRequest
import com.example.data.remote.WalkForwardRequest
import java.io.ByteArrayOutputStream
import com.example.data.repository.BinanceStreamParser
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingFeaturesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.AgentChatMessage
import com.example.domain.AiMarketCandidate
import com.example.domain.AutonomousAiAgent
import com.example.domain.CandleBar
import com.example.domain.DeterministicRiskValidator
import com.example.domain.IndicatorSnapshot
import com.example.domain.RiskEvaluationInput
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCryptoPrice
import com.google.firebase.Firebase
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.max

class TradingViewModel(
  private val tradingRepo: TradingRepository,
  private val featuresRepo: TradingFeaturesRepository,
  private val marketRepo: MarketDataRepository,
  private val notificationDao: AppNotificationDao,
  private val prefsStore: AppPreferencesStore,
  private val currentUserId: String,
  private val aiAgent: AutonomousAiAgent = AutonomousAiAgent()
) : ViewModel() {

  private val _actionBanner = MutableStateFlow<String?>(null)
  val actionBanner = _actionBanner.asStateFlow()

  private val _isBusy = MutableStateFlow(false)
  val isBusy = _isBusy.asStateFlow()

  private val orderCoordinator = OrderExecutionCoordinator(
    tradingRepo, featuresRepo, marketRepo, notificationDao, currentUserId
  ) { msg -> _actionBanner.value = msg }

  val toolsCoordinator = ToolsAndStrategyCoordinator(
    tradingRepo = tradingRepo,
    featuresRepo = featuresRepo,
    marketRepo = marketRepo,
    notificationDao = notificationDao,
    prefsStore = prefsStore,
    userId = currentUserId,
    backendFallback = { backendFallbackPair() }
  ) { msg -> _actionBanner.value = msg }

  private val _workerBinanceStatus = MutableStateFlow<BinanceStatus?>(null)

  val profileState: StateFlow<UiState<UserProfile>> = tradingRepo.observeProfile(currentUserId).toUiState(viewModelScope, "profile")
  val tradingConfigState: StateFlow<UiState<TradingConfig>> = tradingRepo.observeTradingConfig(currentUserId).toUiState(viewModelScope, "tradingConfig")
  val aiConfigState: StateFlow<UiState<AiConfig>> = tradingRepo.observeAiConfig(currentUserId).toUiState(viewModelScope, "aiConfig")
  val binanceStatusState: StateFlow<UiState<BinanceStatus>> = combine(
    tradingRepo.observeBinanceStatus(currentUserId),
    _workerBinanceStatus
  ) { repoStatus, workerStatus ->
    workerStatus ?: repoStatus
  }.toUiState(viewModelScope, "binanceStatus")
  val engineState: StateFlow<UiState<EngineState>> = tradingRepo.observeEngineState(currentUserId).toUiState(viewModelScope, "engineState")
  val positionsState: StateFlow<UiState<List<SpotPosition>>> = tradingRepo.observePositions(currentUserId).toUiState(viewModelScope, "positions")
  val tradesState: StateFlow<UiState<List<TradeRecord>>> = tradingRepo.observeTrades(currentUserId).toUiState(viewModelScope, "trades")
  val decisionsState: StateFlow<UiState<List<AiDecisionLog>>> = tradingRepo.observeAiDecisions(currentUserId).toUiState(viewModelScope, "aiDecisions")
  val backtestsState: StateFlow<UiState<List<BacktestReport>>> = tradingRepo.observeBacktests(currentUserId).toUiState(viewModelScope, "backtests")

  val openOrdersState: StateFlow<UiState<List<OpenOrder>>> = featuresRepo.observeOrders(currentUserId).toUiState(viewModelScope, "orders")
  val alertsState: StateFlow<UiState<List<PriceAlert>>> = featuresRepo.observeAlerts(currentUserId).toUiState(viewModelScope, "alerts")
  val journalState: StateFlow<UiState<List<JournalEntry>>> = featuresRepo.observeJournal(currentUserId).toUiState(viewModelScope, "journal")
  val strategiesState: StateFlow<UiState<List<TradingStrategy>>> = featuresRepo.observeStrategies(currentUserId).toUiState(viewModelScope, "strategies")

  val notificationsState: StateFlow<List<AppNotificationEntity>> = notificationDao.observeAll()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val tickersState: StateFlow<List<CachedTickerEntity>> = marketRepo.liveTickers
  val explorerTickersState: StateFlow<List<CachedTickerEntity>> = marketRepo.explorerTickers
  val orderBookState = marketRepo.orderBook
  val recentTradesState = marketRepo.recentTrades
  val fundingRatesState = marketRepo.fundingRates
  val fundingRatesError = marketRepo.fundingRatesError
  val activeFeedHost: StateFlow<String> = marketRepo.activeFeedHost
  val lastFeedError: StateFlow<String?> = marketRepo.lastFeedError
  val isWebSocketConnected: StateFlow<Boolean> = marketRepo.isWebSocketConnected
  val lastMarketSyncMs: StateFlow<Long> = marketRepo.liveStreamTickMs

  val languageState = prefsStore.languageFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "en")
  val backendUrlState = prefsStore.backendUrlFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "")
  val workerTokenState = prefsStore.workerTokenFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "")
  val accentPresetState = prefsStore.accentPresetFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "CYBER_VIOLET")
  val currencyDisplayState = prefsStore.currencyDisplayFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "USDT")
  val notificationsEnabledState = prefsStore.notificationsEnabledFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
  val widgetOrderState = prefsStore.widgetOrderFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DashboardWidgetIds.DEFAULT_ORDER)
  val hiddenWidgetsState = prefsStore.hiddenWidgetsFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptySet())

  private val _workerHealthSummary = MutableStateFlow<String?>(null)
  val workerHealthSummary = _workerHealthSummary.asStateFlow()

  private val _binanceDiagnostics = MutableStateFlow<BinanceDiagnosticsResponse?>(null)
  val binanceDiagnostics = _binanceDiagnostics.asStateFlow()

  private val _selectedSymbol = MutableStateFlow("BTCUSDT")
  val selectedSymbol = _selectedSymbol.asStateFlow()

  private val _selectedInterval = MutableStateFlow("1h")
  val selectedInterval = _selectedInterval.asStateFlow()

  private val _candles = MutableStateFlow<List<CandleBar>>(emptyList())
  val candles = _candles.asStateFlow()

  private val _indicatorSnapshot = MutableStateFlow<IndicatorSnapshot?>(null)
  val indicatorSnapshot = _indicatorSnapshot.asStateFlow()

  private val _binanceBalances = MutableStateFlow<List<BinanceBalanceDto>>(emptyList())
  val binanceBalances = _binanceBalances.asStateFlow()

  private val _futuresAccount = MutableStateFlow<BinanceFuturesAccountResponse?>(null)
  val futuresAccount = _futuresAccount.asStateFlow()

  val realBinanceFreeUsdt: StateFlow<Double> = combine(_futuresAccount, _binanceBalances) { futAcc, list ->
    val usdtBal = list.find { it.asset.equals("USDT", ignoreCase = true) }?.free ?: 0.0
    if (futAcc != null && futAcc.availableBalance > 0.0) futAcc.availableBalance else usdtBal
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0.0)

  val realBinanceEquityUsdt: StateFlow<Double> = combine(_futuresAccount, _binanceBalances, tickersState) { futAcc, balances, tickers ->
    if (futAcc != null && (futAcc.totalMarginBalance > 0.0 || futAcc.totalWalletBalance > 0.0)) {
      futAcc.totalMarginBalance.takeIf { it > 0.0 } ?: (futAcc.totalWalletBalance + futAcc.totalUnrealizedProfit)
    } else {
      val priceMap = tickers.associate { it.symbol.uppercase() to it.lastPrice }
      balances.sumOf { b ->
        val qty = if (b.marginBalance > 0.0) b.marginBalance else (b.free + b.locked)
        if (qty <= 0.0) 0.0
        else when (b.asset.uppercase()) {
          "USDT", "USDC", "FDUSD", "BUSD", "BFUSD" -> qty
          else -> qty * (priceMap["${b.asset.uppercase()}USDT"] ?: 0.0)
        }
      }
    }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0.0)

  private val _aiStreamState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
  val aiStreamState = _aiStreamState.asStateFlow()

  private val _chatHistory = MutableStateFlow<List<AgentChatMessage>>(emptyList())
  val chatHistory = _chatHistory.asStateFlow()

  private val _chartVisionState = MutableStateFlow<ChartVisionUiState>(ChartVisionUiState.Idle)
  val chartVisionState = _chartVisionState.asStateFlow()

  private val _selectedChartBitmap = MutableStateFlow<Bitmap?>(null)
  val selectedChartBitmap = _selectedChartBitmap.asStateFlow()

  val livePositionsState: StateFlow<UiState<List<SpotPosition>>> =
    combine(positionsState, tickersState) { posState, tickers ->
      when (posState) {
        is UiState.Success -> {
          val priceMap = tickers.associate { it.symbol to it.lastPrice }
          UiState.Success(
            posState.data.map { pos ->
              if (pos.status != "OPEN") pos
              else {
                val livePrice = priceMap[pos.symbol] ?: return@map pos
                val isShort = pos.positionSide.equals("SHORT", ignoreCase = true)
                val feeRate = 0.0004
                val fee = pos.notionalUsdt * feeRate
                val unrealized = if (isShort) {
                  (pos.entryPrice - livePrice) * pos.quantity - fee
                } else {
                  (livePrice - pos.entryPrice) * pos.quantity - fee
                }
                pos.copy(currentPrice = livePrice, unrealizedPnlUsdt = unrealized)
              }
            }
          )
        }
        else -> posState
      }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

  private var lastMtmCheckMs = 0L
  private var autonomousLoopJob: Job? = null
  private var walletSyncJob: Job? = null

  init {
    viewModelScope.launch {
      val user = if (AutonomousAiAgent.isFirebaseAiAvailable()) {
        try { Firebase.auth.currentUser } catch (_: Exception) { null }
      } else null
      val isLocalPin = LocalPinSession.isLocalUser(currentUserId)
      tradingRepo.ensureUserInitialized(
        currentUserId,
        user?.displayName ?: if (isLocalPin) "Trader (PIN 1995)" else "Trader",
        user?.email ?: if (isLocalPin) "Local PIN Session" else ""
      )
    }
    migrateLegacyConfigs()
    startRealtimeBinanceWebSocket()
    startLiveMarketPolling()
    loadChartForSymbol(_selectedSymbol.value, _selectedInterval.value)
    viewModelScope.launch {
      toolsCoordinator.refreshExplorerAndTerminalBook(_selectedSymbol.value)
      toolsCoordinator.refreshFundingRates()
    }
    observeBinanceWalletSync()
    observeAutonomousEngineLoop()
  }

  private fun migrateLegacyConfigs() {
    viewModelScope.launch {
      try {
        if (!prefsStore.capitalResetMigratedFlow.first()) {
          val cfg = (tradingConfigState.filter { it is UiState.Success }.first() as UiState.Success).data
          val binance = (binanceStatusState.filter { it is UiState.Success }.first() as UiState.Success).data
          val trades = (tradesState.filter { it is UiState.Success }.first() as UiState.Success).data
          val positions = (positionsState.filter { it is UiState.Success }.first() as UiState.Success).data
          val ok = if (!binance.connected && trades.isEmpty() && positions.isEmpty() && cfg.allocatedCapitalUsdt > 0.0) {
            tradingRepo.updateTradingConfig(currentUserId, cfg.copy(allocatedCapitalUsdt = 0.0)).isSuccess
          } else true
          if (ok) prefsStore.setCapitalResetMigrated(true)
        }
      } catch (e: CancellationException) { throw e } catch (_: Exception) {}
    }
    viewModelScope.launch {
      aiConfigState.collect { state ->
        if (state is UiState.Success) {
          val cfg = state.data
          if (cfg.modelId.contains("nvidia", ignoreCase = true) || cfg.endpointHost.contains("nvidia", ignoreCase = true)) {
            tradingRepo.updateAiConfig(currentUserId, cfg.copy(modelId = AutonomousAiAgent.DEFAULT_PRIMARY_MODEL, endpointHost = "firebase-ai-logic"))
          }
        }
      }
    }
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  private fun startRealtimeBinanceWebSocket() {
    viewModelScope.launch {
      combine(tradingConfigState, _selectedSymbol, _selectedInterval) { cfgState, sym, tf ->
        val pairs = (cfgState as? UiState.Success)?.data?.watchlistPairs ?: listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT")
        Triple(pairs, sym, tf)
      }.distinctUntilChanged().flatMapLatest { (pairs, sym, tf) ->
        marketRepo.observeBinanceStream(pairs, sym, tf, testnet = false)
      }.collectLatest {}
    }

    viewModelScope.launch {
      marketRepo.liveKlineTicks.collect { (sym, tf, liveBar) ->
        if (sym == _selectedSymbol.value && tf == _selectedInterval.value) {
          val updated = BinanceStreamParser.mergeCandleBar(_candles.value, liveBar, maxBars = 180)
          _candles.value = updated
          if (updated.size >= 2) {
            _indicatorSnapshot.value = TechnicalIndicators.analyze(sym, updated)
            toolsCoordinator.updateVolatilityForCandles(sym, tf, updated)
          }
        }
      }
    }

    viewModelScope.launch {
      tickersState.collect { liveTickers ->
        if (liveTickers.isNotEmpty()) {
          val now = System.currentTimeMillis()
          if (now - lastMtmCheckMs >= 2000L) {
            lastMtmCheckMs = now
            orderCoordinator.evaluateLiveTicks(
              liveTickers = liveTickers,
              positions = (positionsState.value as? UiState.Success)?.data ?: emptyList(),
              openOrders = (openOrdersState.value as? UiState.Success)?.data ?: emptyList(),
              alerts = (alertsState.value as? UiState.Success)?.data ?: emptyList(),
              engine = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId),
              cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
            )
          }
        }
      }
    }
  }

  private fun observeBinanceWalletSync() {
    viewModelScope.launch {
      combine(backendUrlState, profileState, workerTokenState) { url, prof, token ->
        val cleanUrl = url.ifBlank { (prof as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }.trim()
        cleanUrl to token.trim()
      }.distinctUntilChanged().collect { (cleanUrl, _) ->
        if (cleanUrl.isNotBlank()) {
          syncWorkerBinanceStatusInternal()
        }
      }
    }
    viewModelScope.launch {
      combine(binanceStatusState, backendUrlState, profileState) { st, url, prof ->
        val connected = (st as? UiState.Success)?.data?.connected == true
        val cleanUrl = url.ifBlank { (prof as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }
        connected to cleanUrl
      }.distinctUntilChanged().collect { (connected, url) ->
        walletSyncJob?.cancel()
        walletSyncJob = null
        if (connected && url.isNotBlank()) {
          walletSyncJob = viewModelScope.launch {
            while (isActive) {
              fetchBalancesInternal(false)
              delay(10_000L)
            }
          }
        } else if (!connected) {
          _binanceBalances.value = emptyList()
          _futuresAccount.value = null
        }
      }
    }
  }

  private fun observeAutonomousEngineLoop() {
    viewModelScope.launch {
      combine(engineState, aiConfigState) { eng, aiCfg ->
        val running = (eng as? UiState.Success)?.data?.status == "RUNNING"
        val intervalSec = ((aiCfg as? UiState.Success)?.data?.analysisIntervalSec ?: 60L).coerceIn(20L, 600L)
        running to intervalSec
      }.distinctUntilChanged().collect { (shouldRun, intervalSec) ->
        autonomousLoopJob?.cancel()
        autonomousLoopJob = null
        if (shouldRun) {
          autonomousLoopJob = viewModelScope.launch {
            while (isActive) {
              delay(intervalSec * 1000L)
              if (!_isBusy.value) runAnalysisCycleInternal(false)
            }
          }
        }
      }
    }
  }

  private fun startLiveMarketPolling() {
    viewModelScope.launch {
      var counter = 0
      while (isActive) {
        val pairs = (tradingConfigState.value as? UiState.Success)?.data?.watchlistPairs
          ?: listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT")
        val wsActive = marketRepo.isWebSocketConnected.value
        if (!wsActive || counter % 3 == 0) {
          marketRepo.refreshTickers(pairs, false) {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }
        }
        if (counter % 2 == 0) {
          toolsCoordinator.refreshOrderBookOnly(_selectedSymbol.value)
        }
        if (counter % 8 == 0) {
          marketRepo.fetchExplorerMarkets {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }
          toolsCoordinator.refreshFundingRates()
        }
        if (!wsActive || counter % 4 == 0) {
          marketRepo.fetchKlines(_selectedSymbol.value, _selectedInterval.value, 140, false) {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }.onSuccess { bars ->
            _candles.value = bars
            if (bars.isNotEmpty()) {
              _indicatorSnapshot.value = TechnicalIndicators.analyze(_selectedSymbol.value, bars)
              toolsCoordinator.updateVolatilityForCandles(_selectedSymbol.value, _selectedInterval.value, bars)
            }
          }
        }
        counter++
        delay(if (wsActive) 4_000L else 3_000L)
      }
    }
  }

  private suspend fun authTokens(): Pair<String, String?> {
    val user = if (AutonomousAiAgent.isFirebaseAiAvailable()) {
      try { Firebase.auth.currentUser } catch (_: Exception) { null }
    } else null
    if (user != null) {
      val idToken = user.getIdToken(false).await()?.token ?: throw IllegalStateException("Not authenticated")
      val appCheckToken = try { FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token } catch (_: Exception) { null }
      return "Bearer $idToken" to appCheckToken
    }
    val workerToken = workerTokenState.value.trim().ifBlank { prefsStore.workerTokenFlow.first().trim() }
    if (workerToken.isNotBlank()) {
      return "Bearer $workerToken" to null
    }
    if (LocalPinSession.isLocalUser(currentUserId)) {
      throw IllegalStateException("Worker Access Token required in Settings (matching Cloudflare WORKER_ACCESS_TOKEN) when using PIN 1995.")
    }
    throw IllegalStateException("Sign in with Google or set Worker Access Token in Settings.")
  }

  private fun currentBackendUrl(): String =
    backendUrlState.value.ifBlank { (profileState.value as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }

  private suspend fun backendFallbackPair(): Pair<NemotradeBackendApi, Pair<String, String?>>? {
    val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: return null
    val tokens = try { authTokens() } catch (_: Exception) { return null }
    return api to tokens
  }

  private suspend fun syncWorkerBinanceStatusInternal() {
    try {
      val pair = backendFallbackPair() ?: return
      val (api, tokens) = pair
      val st = api.getBinanceStatus(tokens.first, tokens.second)
      val mapped = BinanceStatus(
        userId = currentUserId,
        connected = st.connected,
        environment = st.environment.ifBlank { "TESTNET" },
        maskedApiKey = st.maskedApiKey,
        spotPermissionVerified = st.spotPermissionVerified,
        futuresPermissionVerified = st.futuresPermissionVerified,
        withdrawalsDisabledVerified = st.withdrawalsDisabledVerified,
        walletBalanceUsdt = st.walletBalanceUsdt,
        availableMarginUsdt = st.availableMarginUsdt,
        lastSyncMessage = st.lastSyncMessage
      )
      _workerBinanceStatus.value = mapped
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(mapped)
      }
    } catch (_: Exception) {
    }
  }

  fun refreshMarketsNow() {
    viewModelScope.launch {
      val pairs = (tradingConfigState.value as? UiState.Success)?.data?.watchlistPairs ?: listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT")
      marketRepo.refreshTickers(pairs, false) { backendFallbackPair() ?: throw IllegalStateException("No proxy URL") }
        .onFailure { _actionBanner.value = formatNetworkThrowable(it) }
      toolsCoordinator.refreshExplorerAndTerminalBook(_selectedSymbol.value)
      loadChartForSymbol(_selectedSymbol.value, _selectedInterval.value)
    }
  }

  fun selectSymbolAndInterval(symbol: String, interval: String = _selectedInterval.value) {
    _selectedSymbol.value = symbol
    _selectedInterval.value = interval
    loadChartForSymbol(symbol, interval)
    viewModelScope.launch { toolsCoordinator.refreshOrderBookOnly(symbol) }
  }

  private fun loadChartForSymbol(symbol: String, interval: String) {
    viewModelScope.launch {
      marketRepo.fetchKlines(symbol, interval, 140, false) {
        backendFallbackPair() ?: throw IllegalStateException("No proxy URL")
      }.onSuccess { bars ->
        _candles.value = bars
        if (bars.isNotEmpty()) {
          _indicatorSnapshot.value = TechnicalIndicators.analyze(symbol, bars)
          toolsCoordinator.updateVolatilityForCandles(symbol, interval, bars)
        }
      }
    }
  }

  fun clearBanner() { _actionBanner.value = null }
  fun showBannerMessage(msg: String) { _actionBanner.value = msg }
  fun setLanguage(lang: String) = viewModelScope.launch { prefsStore.setLanguage(lang); tradingRepo.updateUserSettings(currentUserId, language = lang) }
  fun setAccentPreset(preset: String) = viewModelScope.launch { prefsStore.setAccentPreset(preset) }
  fun setCurrencyDisplay(curr: String) = viewModelScope.launch { prefsStore.setCurrencyDisplay(curr) }
  fun setNotificationsEnabled(enabled: Boolean) = viewModelScope.launch { prefsStore.setNotificationsEnabled(enabled) }
  fun saveBackendUrl(url: String) = viewModelScope.launch {
    prefsStore.setBackendUrl(url.trim()); tradingRepo.updateUserSettings(currentUserId, backendBaseUrl = url.trim()); _actionBanner.value = "Cloudflare Worker URL saved."
  }
  fun saveWorkerToken(token: String) = viewModelScope.launch {
    val clean = token.trim()
    prefsStore.setWorkerToken(clean)
    if (clean.isNotBlank() && currentBackendUrl().isNotBlank()) {
      syncWorkerBinanceStatusInternal()
    }
    _actionBanner.value = if (clean.isBlank()) "Worker Access Token cleared." else "Worker Access Token saved securely."
  }
  fun testBackendHealth() = viewModelScope.launch {
    _isBusy.value = true
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: run {
        _workerHealthSummary.value = "Invalid URL. Must start with https:// (e.g. https://nemotrade-ai-worker.<name>.workers.dev)."
        _actionBanner.value = "Enter a valid HTTPS Cloudflare Worker URL."
        return@launch
      }
      val health = api.getHealth()
      val authDiag = try {
        val (b, ac) = authTokens()
        val st = api.getBinanceStatus(b, ac)
        val mapped = BinanceStatus(
          userId = currentUserId,
          connected = st.connected,
          environment = st.environment.ifBlank { "TESTNET" },
          maskedApiKey = st.maskedApiKey,
          spotPermissionVerified = st.spotPermissionVerified,
          futuresPermissionVerified = st.futuresPermissionVerified,
          withdrawalsDisabledVerified = st.withdrawalsDisabledVerified,
          walletBalanceUsdt = st.walletBalanceUsdt,
          availableMarginUsdt = st.availableMarginUsdt,
          lastSyncMessage = st.lastSyncMessage
        )
        _workerBinanceStatus.value = mapped
        if (LocalPinSession.isLocalUser(currentUserId)) {
          LocalPinTradingStore.updateBinanceStatus(mapped)
        }
        "Auth=OK (${if (st.connected) "Futures=${st.environment}" else "Binance=Unlinked"})"
      } catch (authErr: Exception) {
        "Auth=FAILED (${formatNetworkThrowable(authErr)})"
      }
      val summary = "OK (${health.runtime.ifBlank { health.service }}) | KV=${if (health.kvBound) "Bound" else "Off"} | Secrets=${if (health.binanceSecretsConfigured) "Set" else "Unset"} | $authDiag"
      _workerHealthSummary.value = summary
      _actionBanner.value = if (authDiag.startsWith("Auth=OK")) {
        "Worker & Auth OK (${health.model})"
      } else {
        "Worker reachable, $authDiag"
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      _workerHealthSummary.value = "Health check failed: $msg"
      _actionBanner.value = msg
    } finally { _isBusy.value = false }
  }
  fun runBinanceDiagnostics() = viewModelScope.launch {
    _isBusy.value = true
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: run {
        _actionBanner.value = "Set Cloudflare Worker URL in Settings first."
        return@launch
      }
      val (b, ac) = authTokens()
      val cfg = (tradingConfigState.value as? UiState.Success)?.data
      val binEnv = if (cfg?.tradingMode == "LIVE") "MAINNET" else "TESTNET"
      val diag = api.runBinanceDiagnostics(b, ac, binEnv)
      _binanceDiagnostics.value = diag
      _actionBanner.value = if (diag.geoRestrictedDetected) {
        "Diagnostics (${diag.cloudflareColo}/${diag.cloudflareCountry}): HTTP 451 geo-restriction detected."
      } else {
        "Diagnostics (${diag.cloudflareColo}/${diag.cloudflareCountry}): Binance ${diag.environment} reachable=${diag.tradingReachable}"
      }
    } catch (e: Exception) {
      _actionBanner.value = formatNetworkThrowable(e)
    } finally { _isBusy.value = false }
  }
  fun setLiveModeUnlocked(unlocked: Boolean) = viewModelScope.launch {
    tradingRepo.updateUserSettings(currentUserId, liveModeUnlocked = unlocked)
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    if (!unlocked && cfg.tradingMode == "LIVE") tradingRepo.updateTradingConfig(currentUserId, cfg.copy(tradingMode = "PAPER"))
    _actionBanner.value = if (unlocked) "Live Autonomous mode unlocked." else "Live mode locked safely."
  }
  fun updateTradingConfig(updated: TradingConfig) = viewModelScope.launch {
    val profile = (profileState.value as? UiState.Success)?.data
    if (updated.tradingMode == "LIVE" && profile?.liveModeUnlocked != true) { _actionBanner.value = "Unlock Live Mode in Capital Management first."; return@launch }
    tradingRepo.updateTradingConfig(currentUserId, updated.copy(marketCategory = "FUTURES")).onSuccess { _actionBanner.value = "USD-M Futures trading & risk settings saved." }.onFailure { _actionBanner.value = formatNetworkThrowable(it) }
  }
  fun updateWatchlistPairs(pairs: List<String>) {
    val clean = pairs.map { it.trim().uppercase() }.filter { Regex("^[A-Z0-9]{5,16}$").matches(it) }.distinct().take(15)
    if (clean.isEmpty()) { _actionBanner.value = "Keep at least 1 valid USD-M Futures symbol."; return }
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    viewModelScope.launch { tradingRepo.updateTradingConfig(currentUserId, cfg.copy(watchlistPairs = clean)).onSuccess { refreshMarketsNow(); _actionBanner.value = "Watchlist updated (${clean.size} Futures pairs)." } }
  }
  fun toggleFavoritePair(symbol: String) {
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val current = cfg.watchlistPairs
    val updated = if (symbol in current && current.size > 1) current - symbol else (current + symbol).distinct().take(15)
    updateWatchlistPairs(updated)
  }
  fun updateAiConfig(updated: AiConfig) = viewModelScope.launch {
    val clean = AutonomousAiAgent.sanitizeSupportedModel(updated.modelId)
    tradingRepo.updateAiConfig(currentUserId, updated.copy(modelId = clean, endpointHost = "firebase-ai-logic")).onSuccess { _actionBanner.value = "AI Agent configuration saved ($clean)." }
  }
  fun syncAllocatedCapitalToRealBinance() = viewModelScope.launch {
    _isBusy.value = true
    try {
      fetchBalancesInternal(false)
      val freeUsdt = realBinanceFreeUsdt.value
      val connected = (binanceStatusState.value as? UiState.Success)?.data?.connected == true || _futuresAccount.value != null
      if (!connected) {
        _actionBanner.value = "Link Binance USD-M Futures API keys first to sync available margin."
        return@launch
      }
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      tradingRepo.updateTradingConfig(currentUserId, cfg.copy(allocatedCapitalUsdt = freeUsdt, marketCategory = "FUTURES")).onSuccess {
        _actionBanner.value = "Synced bot capital limit to ${"%.2f".format(freeUsdt)} USDT USD-M Futures margin."
      }
    } finally {
      _isBusy.value = false
    }
  }
  fun resetAllocatedCapitalToZero() = viewModelScope.launch {
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    tradingRepo.updateTradingConfig(currentUserId, cfg.copy(allocatedCapitalUsdt = 0.0, marketCategory = "FUTURES")).onSuccess { _actionBanner.value = "Capital allocation cleared to $0.00 USDT." }
  }

  fun placeManualFuturesOrder(
    symbol: String,
    side: String,
    orderType: String,
    notionalUsdt: Double,
    limitPrice: Double,
    stopPrice: Double,
    stopLoss: Double,
    takeProfit: Double,
    leverage: Int = 5,
    marginType: String = "ISOLATED",
    reduceOnly: Boolean = false
  ) {
    viewModelScope.launch {
      _isBusy.value = true
      try {
        val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
        val engine = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
        val positions = (positionsState.value as? UiState.Success)?.data ?: emptyList()
        val prof = (profileState.value as? UiState.Success)?.data
        val livePrice = (tickersState.value.find { it.symbol == symbol } ?: explorerTickersState.value.find { it.symbol == symbol })?.lastPrice
          ?: _candles.value.lastOrNull()?.close ?: 0.0
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
        orderCoordinator.placeManualFuturesOrder(
          symbol = symbol,
          side = side,
          orderType = orderType,
          notionalUsdt = notionalUsdt,
          limitPriceInput = limitPrice,
          stopPriceInput = stopPrice,
          stopLossInput = stopLoss,
          takeProfitInput = takeProfit,
          currentMarketPrice = livePrice,
          cfg = cfg,
          engine = engine,
          openPositions = positions,
          hasCloudBackend = api != null,
          leverage = leverage,
          marginType = marginType,
          reduceOnly = reduceOnly,
          executeBackendFuturesOrder = if (api == null) null else { sym, s, typ, notional, lmt, stp, slIn, tpIn, lev, mgn, red ->
            runCatching {
              if (cfg.tradingMode == "LIVE" && prof?.liveModeUnlocked != true) {
                throw IllegalStateException("Unlock Live Mode in Capital Management before placing Live orders.")
              }
              val (b, ac) = authTokens()
              val mappedType = if (typ == "STOP_LIMIT") "STOP" else typ
              val res = api.placeBinanceOrder(
                b,
                ac,
                BinanceSpotOrderRequest(
                  symbol = sym,
                  side = s,
                  type = mappedType,
                  notionalUsdt = notional,
                  price = lmt.takeIf { it > 0.0 },
                  stopPrice = stp.takeIf { it > 0.0 },
                  stopLoss = slIn.takeIf { it > 0.0 && !red },
                  takeProfit = tpIn.takeIf { it > 0.0 && !red },
                  marketCategory = "FUTURES",
                  leverage = lev,
                  marginType = mgn,
                  reduceOnly = red
                )
              )
              fetchBalancesInternal(false)
              val ord = res.order
              val bracketNote = buildString {
                if (!ord.stopLossOrderId.isNullOrBlank()) append(" +SL")
                if (!ord.takeProfitOrderId.isNullOrBlank()) append(" +TP")
                if (!ord.bracketWarning.isNullOrBlank()) append(" (${ord.bracketWarning})")
              }
              "${res.environment} FUTURES ${ord.side} ${ord.symbol} ${ord.status} (ID ${ord.orderId})$bracketNote"
            }
          }
        )
      } finally { _isBusy.value = false }
    }
  }
  fun cancelOpenOrder(orderId: String) = viewModelScope.launch {
    featuresRepo.updateOrderStatus(currentUserId, orderId, "CANCELED").onSuccess { _actionBanner.value = "Order canceled." }
  }
  fun closePositionManually(position: SpotPosition) = viewModelScope.launch {
    if (position.mode != "PAPER") { _actionBanner.value = "Use STOP AI or Cloud Backend to close ${position.mode} orders."; return@launch }
    _isBusy.value = true
    try {
      val exitPrice = tickersState.value.find { it.symbol == position.symbol }?.lastPrice ?: position.currentPrice
      val engine = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
      tradingRepo.closePositionAndRecordTrade(currentUserId, position, exitPrice, "CLOSED").onSuccess { pnl ->
        tradingRepo.updateEngineState(
          currentUserId,
          engine.status,
          engine.activeMode,
          max(0.0, engine.allocatedUsedUsdt - position.effectiveMarginUsdt()),
          engine.dailyPnlUsdt + pnl,
          engine.totalRealizedPnlUsdt + pnl,
          max(0L, engine.openPositionsCount - 1L),
          engine.cycleCount,
          "Manual exit ${position.symbol} @ ${formatCryptoPrice(exitPrice)}"
        )
        _actionBanner.value = "Closed ${position.symbol} @ ${formatCryptoPrice(exitPrice)} (${if (pnl >= 0) "+" else ""}${"%.2f".format(pnl)} USDT)"
      }
    } finally { _isBusy.value = false }
  }

  fun closeLiveFuturesPosition(pos: BinanceFuturesPositionDto) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val prof = (profileState.value as? UiState.Success)?.data
      if (cfg.tradingMode == "LIVE" && prof?.liveModeUnlocked != true) {
        _actionBanner.value = "Unlock Live Mode in Capital Management before closing Live Futures positions."
        return@launch
      }
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
        ?: throw IllegalStateException("Cloudflare Worker URL required to close live Futures positions.")
      val (b, ac) = authTokens()
      val exitSide = if (pos.positionSide.equals("SHORT", ignoreCase = true) || pos.positionAmt < 0.0) "BUY" else "SELL"
      val res = api.placeBinanceOrder(
        b,
        ac,
        BinanceSpotOrderRequest(
          symbol = pos.symbol,
          side = exitSide,
          type = "MARKET",
          quantity = kotlin.math.abs(pos.positionAmt),
          marketCategory = "FUTURES",
          leverage = pos.leverage,
          marginType = pos.marginType,
          reduceOnly = true
        )
      )
      fetchBalancesInternal(false)
      _actionBanner.value = "Closed Binance Futures ${pos.symbol} ${pos.positionSide} (${res.order.status})"
    } catch (e: Exception) {
      _actionBanner.value = formatNetworkThrowable(e)
    } finally { _isBusy.value = false }
  }

  fun setFuturesLeverage(symbol: String, leverage: Int, marginType: String) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cleanLev = leverage.coerceIn(1, 20)
      val cleanMargin = if (marginType.equals("CROSSED", ignoreCase = true)) "CROSSED" else "ISOLATED"
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      tradingRepo.updateTradingConfig(
        currentUserId,
        cfg.copy(futuresLeverage = cleanLev.toLong(), futuresMarginType = cleanMargin)
      )
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val connected = (binanceStatusState.value as? UiState.Success)?.data?.connected == true
      if (api != null && connected && cfg.tradingMode != "PAPER") {
        val (b, ac) = authTokens()
        api.setBinanceFuturesLeverage(b, ac, SetFuturesLeverageRequest(symbol = symbol, leverage = cleanLev, marginType = cleanMargin))
        fetchBalancesInternal(false)
        _actionBanner.value = "Binance Futures $symbol set to ${cleanLev}x ($cleanMargin)."
      } else {
        _actionBanner.value = "Default Futures leverage updated to ${cleanLev}x ($cleanMargin)."
      }
    } catch (e: Exception) {
      _actionBanner.value = formatNetworkThrowable(e)
    } finally { _isBusy.value = false }
  }

  fun testAiAgentConnectivity() = viewModelScope.launch {
    _isBusy.value = true
    val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
    try {
      if (AutonomousAiAgent.isFirebaseAiAvailable()) {
        val res = aiAgent.verifyConnectivity(cfg.modelId)
        tradingRepo.updateAiConfig(currentUserId, cfg.copy(modelId = AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId), endpointHost = "firebase-ai-logic", connectionStatus = if (res.ok) "CONNECTED" else "ERROR", lastLatencyMs = res.latencyMs))
        _actionBanner.value = res.message
      } else {
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
          ?: throw IllegalStateException("AI requires google-services.json OR Cloudflare Worker URL + Worker Access Token + GEMINI_API_KEY in Settings.")
        val (b, ac) = authTokens()
        val wRes = api.testAiAgent(b, ac)
        val model = wRes.modelUsed.ifBlank { AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId) }
        tradingRepo.updateAiConfig(currentUserId, cfg.copy(modelId = model, endpointHost = "cloudflare-worker", connectionStatus = if (wRes.ok) "CONNECTED" else "ERROR", lastLatencyMs = wRes.latencyMs))
        _actionBanner.value = wRes.message.ifBlank { "Worker AI ${if (wRes.ok) "active" else "failed"} ($model)" }
      }
    } catch (e: Exception) {
      tradingRepo.updateAiConfig(currentUserId, cfg.copy(connectionStatus = "ERROR"))
      _actionBanner.value = "AI Agent check failed: ${formatNetworkThrowable(e)}"
    } finally { _isBusy.value = false }
  }

  fun clearAiChat() { _chatHistory.value = emptyList(); _aiStreamState.value = AiStreamState.Idle }
  fun askAiAgent(question: String) {
    val cleanQ = question.trim(); if (cleanQ.isBlank()) return
    val prev = _chatHistory.value
    _chatHistory.value = prev + AgentChatMessage("u-${System.currentTimeMillis()}", true, cleanQ)
    viewModelScope.launch {
      _aiStreamState.value = AiStreamState.Loading
      try {
        val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        val tradingCfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
        val engine = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
        val snap = indicatorSnapshot.value
        val funding = fundingRatesState.value.find { it.symbol == (snap?.symbol ?: selectedSymbol.value) }?.fundingRatePct
        val futMargin = realBinanceFreeUsdt.value
        val ctx = "Mode=${tradingCfg.tradingMode}, Market=USD-M FUTURES (${tradingCfg.futuresLeverage}x ${tradingCfg.futuresMarginType}), Engine=${engine.status}, Capital=${tradingCfg.allocatedCapitalUsdt}, UsedMargin=${engine.allocatedUsedUsdt}, RealFuturesMargin=$futMargin, Focus=${snap?.symbol ?: selectedSymbol.value}, Price=${snap?.lastPrice ?: 0.0}, RSI=${snap?.rsi14?.let { "%.1f".format(it) } ?: "--"}, ADX=${snap?.adx14?.let { "%.1f".format(it) } ?: "--"}, VWAP=${snap?.vwap?.let { formatCryptoPrice(it) } ?: "--"}, Funding=${funding?.let { "%.4f%%".format(it) } ?: "--"}, Bias=${snap?.trendBias ?: "--"}, Regime=${snap?.setupRegime ?: "--"}"
        if (AutonomousAiAgent.isFirebaseAiAvailable()) {
          var lastModel = AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId); var lastText = ""
          aiAgent.streamAnalystQuery(cleanQ, ctx, prev, cfg.modelId).collect { (m, txt) ->
            lastModel = m; lastText = txt; _aiStreamState.value = AiStreamState.Streaming(m, txt)
          }
          if (lastText.isNotBlank()) {
            _chatHistory.value = _chatHistory.value + AgentChatMessage("a-${System.currentTimeMillis()}", false, lastText, lastModel)
            _aiStreamState.value = AiStreamState.Success(lastModel, lastText)
          } else _aiStreamState.value = AiStreamState.Error("Empty response.")
        } else {
          val api = NetworkFactory.createBackendApi(currentBackendUrl())
            ?: throw IllegalStateException("AI Chat requires google-services.json OR Cloudflare Worker URL + Worker Access Token + GEMINI_API_KEY in Settings.")
          val (b, ac) = authTokens()
          val res = api.chatWithAi(
            b,
            ac,
            AiChatRequest(
              question = cleanQ,
              contextSummary = ctx,
              history = prev.takeLast(8).map { AiChatHistoryItemDto(it.isUser, it.text) },
              modelId = cfg.modelId
            )
          )
          if (res.text.isNotBlank()) {
            val model = res.modelUsed.ifBlank { AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId) }
            _chatHistory.value = _chatHistory.value + AgentChatMessage("a-${System.currentTimeMillis()}", false, res.text, model)
            _aiStreamState.value = AiStreamState.Success(model, res.text)
          } else {
            _aiStreamState.value = AiStreamState.Error("Empty response from Worker AI.")
          }
        }
      } catch (e: CancellationException) { throw e } catch (e: Exception) { _aiStreamState.value = AiStreamState.Error(formatNetworkThrowable(e)) }
    }
  }

  fun connectBinanceFutures(apiKey: String, apiSecret: String, env: String) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: run { _actionBanner.value = "Cloud Backend URL required in Settings."; return@launch }
      val (b, ac) = authTokens(); val res = api.connectBinance(b, ac, ConnectBinanceRequest(apiKey, apiSecret, env))
      _binanceBalances.value = res.balances
      if (res.futuresAccount != null) _futuresAccount.value = res.futuresAccount
      val walletBal = res.futuresAccount?.totalWalletBalance ?: res.balances.sumOf { it.walletBalance }
      val availMargin = res.futuresAccount?.availableBalance ?: (res.balances.find { it.asset.equals("USDT", ignoreCase = true) }?.free ?: 0.0)
      val st = BinanceStatus(
        userId = currentUserId,
        connected = res.connected,
        environment = res.environment.ifBlank { env },
        maskedApiKey = res.maskedApiKey,
        spotPermissionVerified = res.restrictions?.spotEnabled ?: false,
        futuresPermissionVerified = res.restrictions?.futuresEnabled ?: true,
        withdrawalsDisabledVerified = res.restrictions?.withdrawalsDisabled ?: true,
        walletBalanceUsdt = walletBal,
        availableMarginUsdt = availMargin,
        lastSyncMessage = "USD-M Futures ${res.environment} verified (${res.maskedApiKey}) • ${"%.2f".format(availMargin)} USDT."
      )
      _workerBinanceStatus.value = st
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(st)
      }
      fetchBalancesInternal(false)
      _actionBanner.value = "USD-M Futures ${res.environment} verified (${res.maskedApiKey})."
    } catch (e: Exception) { _actionBanner.value = formatNetworkThrowable(e) } finally { _isBusy.value = false }
  }
  fun syncBinanceBalances() = viewModelScope.launch { _isBusy.value = true; fetchBalancesInternal(true); _isBusy.value = false }
  private suspend fun fetchBalancesInternal(showBanner: Boolean) {
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: run { if (showBanner) _actionBanner.value = "Set Cloud Backend URL in Settings."; return }
      val (b, ac) = authTokens()
      val res = api.getBinanceBalances(b, ac)
      _binanceBalances.value = res.balances
      val futAcc = res.futuresAccount ?: runCatching { api.getBinanceFuturesAccount(b, ac) }.getOrNull()
      if (futAcc != null) _futuresAccount.value = futAcc
      val avail = futAcc?.availableBalance ?: (res.balances.find { it.asset.equals("USDT", ignoreCase = true) }?.free ?: 0.0)
      val wallet = futAcc?.totalWalletBalance ?: res.balances.sumOf { it.walletBalance }
      val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
      val updatedStatus = cur.copy(
        connected = true,
        environment = res.environment.ifBlank { cur.environment },
        futuresPermissionVerified = true,
        withdrawalsDisabledVerified = res.restrictions?.withdrawalsDisabled ?: cur.withdrawalsDisabledVerified,
        walletBalanceUsdt = wallet,
        availableMarginUsdt = avail,
        lastSyncMessage = "USD-M Futures ${res.environment} synced • Avail ${"%.2f".format(avail)} USDT."
      )
      _workerBinanceStatus.value = updatedStatus
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(updatedStatus)
      }
      if (showBanner) {
        val count = futAcc?.assets?.size ?: res.balances.size
        _actionBanner.value = "Synced USD-M Futures ($count assets, ${"%.2f".format(avail)} USDT available)."
      }
    } catch (e: Exception) { if (showBanner) _actionBanner.value = formatNetworkThrowable(e) }
  }
  fun disconnectBinance() = viewModelScope.launch {
    _isBusy.value = true
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: throw IllegalStateException("Backend URL not configured.")
      val (b, ac) = authTokens(); api.disconnectBinance(b, ac)
      _binanceBalances.value = emptyList()
      _futuresAccount.value = null
      val st = BinanceStatus(
        userId = currentUserId,
        connected = false,
        environment = "TESTNET",
        maskedApiKey = "",
        spotPermissionVerified = false,
        futuresPermissionVerified = false,
        withdrawalsDisabledVerified = true,
        lastSyncMessage = "Binance keys wiped from vault."
      )
      _workerBinanceStatus.value = st
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(st)
      }
      _actionBanner.value = "Binance keys wiped from vault."
    } catch (e: Exception) { _actionBanner.value = formatNetworkThrowable(e) } finally { _isBusy.value = false }
  }

  fun startAiEngine() = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val prof = (profileState.value as? UiState.Success)?.data
      if (cfg.tradingMode == "LIVE" && prof?.liveModeUnlocked != true) {
        _actionBanner.value = "Unlock Live Mode in Capital Management first."
        return@launch
      }
      val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null) {
        val (b, ac) = authTokens()
        val startRes = api.startEngine(b, ac, StartEngineRequest(cfg.tradingMode))
        if (!startRes.started) {
          val msg = startRes.message.ifBlank { "Unable to start Cloudflare Worker engine." }
          _actionBanner.value = msg
          return@launch
        }
        val activeMsg = startRes.message.ifBlank { "Cloudflare Worker engine active in ${cfg.tradingMode} mode." }
        tradingRepo.updateEngineState(
          currentUserId,
          "RUNNING",
          cfg.tradingMode,
          eng.allocatedUsedUsdt,
          eng.dailyPnlUsdt,
          eng.totalRealizedPnlUsdt,
          eng.openPositionsCount,
          eng.cycleCount,
          activeMsg
        )
        _actionBanner.value = activeMsg
        fetchBalancesInternal(false)
        runAnalysisCycleInternal(showBanner = true, overrideStatus = "RUNNING")
        return@launch
      }
      if (cfg.tradingMode != "PAPER") { _actionBanner.value = "${cfg.tradingMode} requires Cloudflare Worker URL in Settings."; return@launch }
      if (!AutonomousAiAgent.isFirebaseAiAvailable()) {
        throw IllegalStateException("Bundle google-services.json OR configure Cloudflare Worker URL + Worker Access Token + GEMINI_API_KEY in Settings.")
      }
      marketRepo.refreshTickers(cfg.watchlistPairs, false).getOrThrow()
      val aiHealth = aiAgent.verifyConnectivity(aiCfg.modelId)
      tradingRepo.updateAiConfig(currentUserId, aiCfg.copy(modelId = AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId), connectionStatus = if (aiHealth.ok) "CONNECTED" else "ERROR", lastLatencyMs = aiHealth.latencyMs))
      tradingRepo.updateEngineState(currentUserId, "RUNNING", "PAPER", eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount, "AI Engine active (${aiHealth.modelUsed}).")
      _actionBanner.value = "START AI active (${aiHealth.modelUsed})."
      runAnalysisCycleInternal(showBanner = false, overrideStatus = "RUNNING")
    } catch (e: CancellationException) { throw e } catch (e: Exception) { _actionBanner.value = formatNetworkThrowable(e) } finally { _isBusy.value = false }
  }

  fun stopAiEngine(emergency: Boolean = false) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
      val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val workerMsg = if (api != null) {
        val (b, ac) = authTokens()
        (if (emergency) api.emergencyStop(b, ac) else api.stopEngine(b, ac)).message
      } else null

      var realized = 0.0; var remOpen = openPos.size.toLong(); var remUsed = eng.allocatedUsedUsdt
      if (emergency || cfg.stopSafetyPolicy == "CLOSE_ALL_MARKET") {
        val map = tickersState.value.associateBy { it.symbol }
        for (p in openPos.filter { it.mode == "PAPER" }) {
          tradingRepo.closePositionAndRecordTrade(currentUserId, p, map[p.symbol]?.lastPrice ?: p.currentPrice, if (emergency) "EMERGENCY_CLOSED" else "CLOSED")
            .onSuccess { pnl -> realized += pnl; remUsed = max(0.0, remUsed - p.effectiveMarginUsdt()); remOpen = max(0L, remOpen - 1L) }
        }
      }
      val status = if (emergency) "EMERGENCY_HALT" else "STOPPED"
      val summary = workerMsg?.ifBlank { null } ?: if (emergency) "EMERGENCY STOP triggered." else "STOP AI (${cfg.stopSafetyPolicy})."
      tradingRepo.updateEngineState(currentUserId, status, cfg.tradingMode, remUsed, eng.dailyPnlUsdt + realized, eng.totalRealizedPnlUsdt + realized, remOpen, eng.cycleCount, summary)
      _actionBanner.value = workerMsg?.ifBlank { null } ?: if (emergency) "EMERGENCY STOP activated." else "Engine stopped."
    } catch (e: Exception) { _actionBanner.value = formatNetworkThrowable(e) } finally { _isBusy.value = false }
  }

  fun analyzeMarketsNow() = viewModelScope.launch { _isBusy.value = true; try { runAnalysisCycleInternal(true) } finally { _isBusy.value = false } }
  private suspend fun runAnalysisCycleInternal(showBanner: Boolean, overrideStatus: String? = null) {
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
      val effectiveStatus = overrideStatus ?: eng.status
      val prof = (profileState.value as? UiState.Success)?.data ?: UserProfile(userId = currentUserId)
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null) {
        val (b, ac) = authTokens()
        val aiCfgReq = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        val res = api.analyzeMarketsNow(
          b,
          ac,
          AnalyzeMarketsRequest(
            symbols = cfg.watchlistPairs.take(6),
            allocatedCapitalUsdt = cfg.allocatedCapitalUsdt,
            minConfidence = aiCfgReq.minConfidence,
            maxRiskPerTradePct = cfg.maxRiskPerTradePct,
            maxDailyLossPct = cfg.maxDailyLossPct,
            maxOpenPositions = cfg.maxOpenPositions,
            maxExposurePct = cfg.maxExposurePct,
            minRiskRewardRatio = cfg.minRiskRewardRatio,
            allowNoTrade = aiCfgReq.allowNoTrade,
            tradingMode = cfg.tradingMode,
            engineRunning = effectiveStatus == "RUNNING",
            liveModeUnlocked = prof.liveModeUnlocked,
            marketCategory = "FUTURES",
            futuresLeverage = cfg.futuresLeverage.toInt().coerceIn(1, 20)
          )
        )
        val d = res.decision
        val entry = if (d.entryPrice > 0.0) d.entryPrice else (tickersState.value.find { it.symbol == d.symbol }?.lastPrice ?: 0.0)
        val rr = if (entry > 0.0 && d.stopLoss > 0.0 && d.takeProfit > 0.0) {
          DeterministicRiskValidator.validateDirectionalGeometry(d.action, entry, d.stopLoss, d.takeProfit, cfg.minRiskRewardRatio).riskRewardRatio
        } else 0.0
        val setupTag = d.setupType.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: ""
        val decId = tradingRepo.recordDecision(
          currentUserId,
          AiDecisionLog(
            userId = currentUserId,
            symbol = d.symbol,
            action = d.action,
            mode = "${cfg.tradingMode}_FUTURES",
            confidence = d.confidence,
            entryPrice = entry,
            stopLoss = d.stopLoss,
            takeProfit = d.takeProfit,
            riskRewardRatio = rr,
            positionFraction = if (res.approved) d.positionFraction else 0.0,
            technicalSummary = "$setupTag${d.technicalSummary}".take(590),
            reasoning = "${d.reasoning} [${res.modelUsed.ifBlank { "worker" }}]".take(1190),
            riskApproved = res.approved,
            rejectionReason = if (res.approved) "" else res.reason
          )
        ).getOrElse { "" }
        var nextUsed = eng.allocatedUsedUsdt
        var nextOpen = eng.openPositionsCount
        val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
        val minNotional = 5.0
        val actionUpper = d.action.uppercase()
        val isEntryAction = actionUpper in listOf("BUY", "LONG", "SHORT", "SELL")
        val maxLev = cfg.futuresLeverage.toInt().coerceIn(1, 20)
        val lev = d.recommendedLeverage.takeIf { it in 1..maxLev } ?: maxLev
        if (res.approved && isEntryAction && cfg.allocatedCapitalUsdt >= 1.0) {
          val isShort = actionUpper in listOf("SHORT", "SELL")
          val sl = if (d.stopLoss > 0.0) d.stopLoss else if (isShort) entry * (1.0 + cfg.stopLossDefaultPct / 100.0) else entry * (1.0 - cfg.stopLossDefaultPct / 100.0)
          val tp = if (d.takeProfit > 0.0) d.takeProfit else if (isShort) entry * (1.0 - cfg.takeProfitDefaultPct / 100.0) else entry * (1.0 + cfg.takeProfitDefaultPct / 100.0)
          val risk = DeterministicRiskValidator.evaluate(
            RiskEvaluationInput(
              action = d.action,
              symbol = d.symbol,
              confidence = d.confidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              positionFraction = d.positionFraction.takeIf { it > 0.0 } ?: 0.25,
              allocatedCapitalUsdt = cfg.allocatedCapitalUsdt,
              usedCapitalUsdt = eng.allocatedUsedUsdt,
              dailyPnlUsdt = eng.dailyPnlUsdt,
              openPositionsCount = openPos.size,
              openSymbols = openPos.map { it.symbol },
              maxRiskPerTradePct = cfg.maxRiskPerTradePct,
              maxDailyLossPct = cfg.maxDailyLossPct,
              maxOpenPositions = cfg.maxOpenPositions.toInt(),
              maxExposurePct = cfg.maxExposurePct,
              minRiskRewardRatio = cfg.minRiskRewardRatio,
              engineStatus = effectiveStatus,
              tradingMode = cfg.tradingMode,
              liveModeUnlocked = prof.liveModeUnlocked,
              minConfidence = aiCfgReq.minConfidence,
              marketCategory = "FUTURES",
              futuresLeverage = lev
            )
          )
          if (risk.approved && risk.notionalUsdt >= minNotional) {
            val posSide = if (isShort) "SHORT" else "LONG"
            val orderSide = if (isShort) "SELL" else "BUY"
            if (cfg.tradingMode == "PAPER") {
              val fee = risk.notionalUsdt * 0.0004
              val marginUsed = risk.notionalUsdt / lev.toDouble()
              tradingRepo.openPositionAndTrade(
                currentUserId,
                SpotPosition(
                  userId = currentUserId,
                  symbol = d.symbol,
                  mode = "PAPER",
                  marketCategory = "FUTURES",
                  positionSide = posSide,
                  leverage = lev.toLong(),
                  marginUsdt = marginUsed,
                  entryPrice = entry,
                  currentPrice = entry,
                  quantity = risk.quantity,
                  notionalUsdt = risk.notionalUsdt,
                  stopLoss = sl,
                  takeProfit = tp,
                  unrealizedPnlUsdt = -fee,
                  status = "OPEN"
                ),
                TradeRecord(
                  userId = currentUserId,
                  symbol = d.symbol,
                  side = orderSide,
                  mode = "PAPER",
                  marketCategory = "FUTURES",
                  positionSide = posSide,
                  leverage = lev.toLong(),
                  orderType = "MARKET",
                  quantity = risk.quantity,
                  price = entry,
                  notionalUsdt = risk.notionalUsdt,
                  feeUsdt = fee,
                  realizedPnlUsdt = 0.0,
                  binanceOrderId = "PAPER-FUT-${System.currentTimeMillis()}",
                  decisionId = decId,
                  status = "SIMULATED"
                )
              )
              nextUsed += marginUsed
              nextOpen += 1L
              orderCoordinator.recordNotification("AI", "AI Paper Futures $posSide ${lev}x", "${d.symbol} @ ${formatCryptoPrice(entry)}", d.symbol)
            } else if (effectiveStatus == "RUNNING") {
              val placed = api.placeBinanceOrder(
                b,
                ac,
                BinanceSpotOrderRequest(
                  symbol = d.symbol,
                  side = orderSide,
                  type = "MARKET",
                  notionalUsdt = risk.notionalUsdt,
                  stopLoss = sl,
                  takeProfit = tp,
                  marketCategory = "FUTURES",
                  leverage = lev,
                  marginType = cfg.futuresMarginType,
                  reduceOnly = false
                )
              )
              fetchBalancesInternal(false)
              orderCoordinator.recordNotification(
                "AI",
                "AI ${cfg.tradingMode} Futures $posSide ${lev}x",
                "${d.symbol} ID ${placed.order.orderId} @ ${formatCryptoPrice(placed.order.avgFillPrice.takeIf { it > 0 } ?: entry)}",
                d.symbol
              )
            }
          }
        }
        val cycleSummary = "${d.action} ${d.symbol} (${lev}x) • ${if (res.approved) "APPROVED" else res.reason}".take(280)
        tradingRepo.updateEngineState(
          currentUserId,
          effectiveStatus,
          cfg.tradingMode,
          nextUsed,
          eng.dailyPnlUsdt,
          eng.totalRealizedPnlUsdt,
          nextOpen,
          eng.cycleCount + 1L,
          cycleSummary
        )
        if (showBanner) _actionBanner.value = "${d.action} ${d.symbol} (${lev}x) — ${res.reason}"
        return
      }
      if (cfg.tradingMode != "PAPER") { if (showBanner) _actionBanner.value = "${cfg.tradingMode} requires Cloud Backend URL."; return }
      if (!AutonomousAiAgent.isFirebaseAiAvailable()) {
        throw IllegalStateException("Bundle google-services.json OR configure Cloudflare Worker URL + Worker Access Token + GEMINI_API_KEY in Settings for AI scans.")
      }
      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
      val syms = (listOf(_selectedSymbol.value) + cfg.watchlistPairs).distinct().take(5)
      val tickers = marketRepo.refreshTickers(syms, false).getOrElse { emptyList() }.associateBy { it.symbol }
      val fundingMap = fundingRatesState.value.associate { it.symbol to it.fundingRatePct }
      val htf = if (_selectedInterval.value in listOf("1m", "5m", "15m", "1h")) "4h" else "1d"
      val candidates = syms.mapNotNull { s ->
        val bars = marketRepo.fetchKlines(s, _selectedInterval.value, 90, false).getOrNull()?.takeIf { it.size >= 25 } ?: return@mapNotNull null
        val snap = TechnicalIndicators.analyze(s, bars)
        val htfBias = marketRepo.fetchKlines(s, htf, 60, false).getOrNull()?.takeIf { it.size >= 25 }?.let { TechnicalIndicators.analyze(s, it).trendBias } ?: "NEUTRAL"
        val t = tickers[s]
        AiMarketCandidate(
          symbol = s,
          lastPrice = t?.lastPrice ?: snap.lastPrice,
          change24hPct = t?.priceChangePercent ?: 0.0,
          quoteVolumeUsdt = t?.quoteVolume ?: 0.0,
          indicators = snap,
          higherTimeframeBias = htfBias,
          fundingRatePct = fundingMap[s] ?: 0.0
        )
      }
      if (candidates.isEmpty()) throw IllegalStateException("No Binance USD-M Futures candles available.")
      val maxLev = cfg.futuresLeverage.toInt().coerceIn(1, 20)
      val prop = aiAgent.analyzeMarkets(candidates, cfg.allocatedCapitalUsdt, eng.allocatedUsedUsdt, openPos.map { it.symbol }, "Futures Daily=${eng.dailyPnlUsdt}", aiCfg.modelId, aiCfg.temperature, aiCfg.minConfidence, aiCfg.allowNoTrade, cfg.stopLossDefaultPct, cfg.takeProfitDefaultPct, "FUTURES", maxLev)
      val cand = candidates.find { it.symbol == prop.symbol } ?: candidates.first()
      val entry = if (prop.entryPrice > 0.0) prop.entryPrice else cand.lastPrice
      val actionUpper = prop.action.uppercase()
      val isShort = actionUpper in listOf("SHORT", "SELL")
      val sl = if (prop.stopLoss > 0.0) prop.stopLoss else if (isShort) entry * (1.0 + cfg.stopLossDefaultPct / 100.0) else entry * (1.0 - cfg.stopLossDefaultPct / 100.0)
      val tp = if (prop.takeProfit > 0.0) prop.takeProfit else if (isShort) entry * (1.0 - cfg.takeProfitDefaultPct / 100.0) else entry * (1.0 + cfg.takeProfitDefaultPct / 100.0)
      val lev = prop.recommendedLeverage.takeIf { it in 1..maxLev } ?: maxLev
      val risk = DeterministicRiskValidator.evaluate(RiskEvaluationInput(prop.action, cand.symbol, prop.confidence, entry, sl, tp, prop.positionFraction.takeIf { it > 0.0 } ?: 0.25, cfg.allocatedCapitalUsdt, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, openPos.size, openPos.map { it.symbol }, cfg.maxRiskPerTradePct, cfg.maxDailyLossPct, cfg.maxOpenPositions.toInt(), cfg.maxExposurePct, cfg.minRiskRewardRatio, effectiveStatus, cfg.tradingMode, prof.liveModeUnlocked, aiCfg.minConfidence, "FUTURES", lev))
      val setupTag = prop.setupType.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: ""
      val decId = tradingRepo.recordDecision(currentUserId, AiDecisionLog(userId = currentUserId, symbol = cand.symbol, action = prop.action, mode = "${cfg.tradingMode}_FUTURES", confidence = prop.confidence, entryPrice = entry, stopLoss = sl, takeProfit = tp, riskRewardRatio = risk.riskRewardRatio, positionFraction = if (risk.approved) prop.positionFraction else 0.0, technicalSummary = "$setupTag${prop.technicalSummary}".take(590), reasoning = "${prop.reasoning} [${prop.modelUsed}]".take(1190), riskApproved = risk.approved, rejectionReason = if (risk.approved) "" else risk.reason)).getOrElse { "" }
      val isEntryAction = actionUpper in listOf("BUY", "LONG", "SHORT", "SELL")
      if (risk.approved && isEntryAction) {
        val fee = risk.notionalUsdt * 0.0004
        val posSide = if (isShort) "SHORT" else "LONG"
        val orderSide = if (isShort) "SELL" else "BUY"
        val marginUsed = risk.notionalUsdt / lev.toDouble()
        tradingRepo.openPositionAndTrade(currentUserId, SpotPosition(userId = currentUserId, symbol = cand.symbol, mode = "PAPER", marketCategory = "FUTURES", positionSide = posSide, leverage = lev.toLong(), marginUsdt = marginUsed, entryPrice = entry, currentPrice = entry, quantity = risk.quantity, notionalUsdt = risk.notionalUsdt, stopLoss = sl, takeProfit = tp, unrealizedPnlUsdt = -fee, status = "OPEN"), TradeRecord(userId = currentUserId, symbol = cand.symbol, side = orderSide, mode = "PAPER", marketCategory = "FUTURES", positionSide = posSide, leverage = lev.toLong(), orderType = "MARKET", quantity = risk.quantity, price = entry, notionalUsdt = risk.notionalUsdt, feeUsdt = fee, realizedPnlUsdt = 0.0, binanceOrderId = "PAPER-FUT-${System.currentTimeMillis()}", decisionId = decId, status = "SIMULATED"))
        tradingRepo.updateEngineState(currentUserId, effectiveStatus, "PAPER", eng.allocatedUsedUsdt + marginUsed, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount + 1L, eng.cycleCount + 1L, "AI Paper Futures $posSide ${lev}x ${cand.symbol} @ ${formatCryptoPrice(entry)}")
        orderCoordinator.recordNotification("AI", "AI Paper Futures $posSide ${lev}x", "${cand.symbol} @ ${formatCryptoPrice(entry)}", cand.symbol)
      } else {
        tradingRepo.updateEngineState(currentUserId, effectiveStatus, "PAPER", eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount + 1L, "${prop.action} ${cand.symbol} • ${risk.reason}".take(280))
      }
      if (showBanner) _actionBanner.value = "${prop.action} ${cand.symbol} (${lev}x) — ${risk.reason}"
    } catch (e: CancellationException) { throw e } catch (e: Exception) { if (showBanner) _actionBanner.value = formatNetworkThrowable(e) }
  }

  fun clearChartVisionAnalysis() { _chartVisionState.value = ChartVisionUiState.Idle; _selectedChartBitmap.value = null }
  fun analyzeChartScreenshotUri(context: Context, uri: Uri, note: String = "") = viewModelScope.launch {
    _chartVisionState.value = ChartVisionUiState.Analyzing
    try {
      val bmp = withContext(Dispatchers.IO) { decodeScaledBitmapFromUri(context, uri, 1600) } ?: throw IllegalStateException("Cannot decode chart image.")
      _selectedChartBitmap.value = bmp
      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val tCfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val ctx = tickersState.value.take(8).joinToString("; ") { "${it.symbol}: ${it.lastPrice} (24h=${"%.2f".format(it.priceChangePercent)}%)" }
      val res = if (AutonomousAiAgent.isFirebaseAiAvailable()) {
        aiAgent.analyzeChartScreenshot(bmp, note.trim(), ctx, aiCfg.minConfidence, tCfg.minRiskRewardRatio, aiCfg.modelId)
      } else {
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
          ?: throw IllegalStateException("Chart Vision requires google-services.json OR Cloudflare Worker URL + Worker Access Token + GEMINI_API_KEY in Settings.")
        val (b, ac) = authTokens()
        val scaled = AutonomousAiAgent.downscaleForVision(bmp)
        val jpegB64 = withContext(Dispatchers.Default) {
          val baos = ByteArrayOutputStream()
          scaled.compress(Bitmap.CompressFormat.JPEG, 85, baos)
          Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        }
        val wRes = api.analyzeChartVision(
          b,
          ac,
          AiVisionRequest(
            imageBase64 = jpegB64,
            mimeType = "image/jpeg",
            note = note.trim(),
            liveTickerContext = ctx,
            minConfidence = aiCfg.minConfidence,
            minRiskRewardRatio = tCfg.minRiskRewardRatio,
            modelId = aiCfg.modelId
          )
        )
        val v = wRes.vision
        aiAgent.validateChartVisionFields(
          rawSymbol = v.symbol,
          rawMarketType = v.marketType,
          detectedPrice = v.detectedPrice,
          detectedMa60 = v.detectedMa60,
          rawAction = v.action,
          rawConfidence = v.confidence,
          rawEntryPrice = v.entryPrice,
          rawStopLoss = v.stopLoss,
          rawTakeProfit = v.takeProfit,
          supportLevel = v.supportLevel,
          resistanceLevel = v.resistanceLevel,
          patternDetected = v.patternDetected,
          volumeAnalysis = v.volumeAnalysis,
          invalidationCondition = v.invalidationCondition,
          reasoning = v.reasoning,
          minConfidence = aiCfg.minConfidence,
          minRiskRewardRatio = tCfg.minRiskRewardRatio,
          modelUsed = wRes.modelUsed.ifBlank { AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId) },
          latencyMs = wRes.latencyMs,
          liveBinanceMatched = ctx.isNotBlank()
        )
      }
      tradingRepo.recordDecision(currentUserId, AiDecisionLog(userId = currentUserId, symbol = res.symbol, action = res.action, mode = "VISION_${res.marketType}", confidence = res.confidence, entryPrice = res.entryPrice, stopLoss = res.stopLoss, takeProfit = res.takeProfit, riskRewardRatio = res.riskRewardRatio, positionFraction = 0.0, technicalSummary = "${res.patternDetected} | ${res.volumeAnalysis}".take(500), reasoning = "${res.reasoning}\nInvalidation: ${res.invalidationCondition}".take(1190), riskApproved = res.geometryVerified && res.action != "NO_TRADE", rejectionReason = res.validationNote))
      _chartVisionState.value = ChartVisionUiState.Success(res)
    } catch (e: CancellationException) { throw e } catch (e: Exception) { _chartVisionState.value = ChartVisionUiState.Error(formatNetworkThrowable(e)) }
  }

  fun runWalkForwardValidation(symbol: String, timeframe: String) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null) { val (b, ac) = authTokens(); api.runWalkForward(b, ac, WalkForwardRequest("EMA 9/21 + RSI Filter", symbol, timeframe)); _actionBanner.value = "Walk-forward completed on backend."; return@launch }
      toolsCoordinator.runCustomStrategyBacktest(TradingStrategy(name = "EMA 9/21 + RSI Filter", symbol = symbol, timeframe = timeframe))
    } finally { _isBusy.value = false }
  }
  fun promoteBacktest(reportId: String) = viewModelScope.launch { tradingRepo.promoteBacktestToPaper(currentUserId, reportId).onSuccess { _actionBanner.value = "Promoted to Paper queue." } }
  fun runStrategyBacktest(strategy: TradingStrategy) = viewModelScope.launch { _isBusy.value = true; try { toolsCoordinator.runCustomStrategyBacktest(strategy) } finally { _isBusy.value = false } }
  fun toggleStrategyActive(id: String, active: Boolean) = viewModelScope.launch { toolsCoordinator.toggleStrategy(id, active) }
  fun deleteStrategy(id: String) = viewModelScope.launch { toolsCoordinator.deleteStrategy(id) }
  fun createPriceAlert(sym: String, price: Double, cond: String, note: String) = viewModelScope.launch { toolsCoordinator.createPriceAlert(sym, price, cond, note) }
  fun deletePriceAlert(id: String) = viewModelScope.launch { toolsCoordinator.deletePriceAlert(id) }
  fun saveJournalEntry(entry: JournalEntry) = viewModelScope.launch { toolsCoordinator.saveJournalEntry(entry) }
  fun deleteJournalEntry(id: String) = viewModelScope.launch { toolsCoordinator.deleteJournalEntry(id) }
  fun fetchFundingRates() = viewModelScope.launch { toolsCoordinator.refreshFundingRates() }
  fun computeCorrelation(symbols: List<String>, interval: String) = viewModelScope.launch { toolsCoordinator.computeCorrelationMatrix(symbols, interval) }
  fun markAllNotificationsRead() = viewModelScope.launch { toolsCoordinator.markAllNotificationsRead() }
  fun clearNotifications() = viewModelScope.launch { toolsCoordinator.clearAllNotifications() }
  fun moveDashboardWidget(id: String, up: Boolean) = viewModelScope.launch { toolsCoordinator.moveDashboardWidget(widgetOrderState.value, id, up) }
  fun toggleDashboardWidget(id: String) = viewModelScope.launch { toolsCoordinator.toggleWidgetVisibility(hiddenWidgetsState.value, id) }
}
