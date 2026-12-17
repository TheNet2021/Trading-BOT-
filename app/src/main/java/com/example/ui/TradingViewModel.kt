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
import com.example.data.local.LocalBinanceCredentials
import com.example.data.local.SecureBinanceVault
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
import com.example.data.remote.AckNotificationsRequest
import com.example.data.remote.AiChatHistoryItemDto
import com.example.data.remote.AiChatRequest
import com.example.data.remote.AiProvidersTestResponse
import com.example.data.remote.AiTelemetryResponse
import com.example.data.remote.AiTestRequest
import com.example.data.remote.AiVisionRequest
import com.example.data.remote.AnalyzeMarketsRequest
import com.example.data.remote.AnalyzeMarketsResponse
import com.example.data.remote.BackendTechnicalSnapshotDto
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.BinanceDiagnosticHostDto
import com.example.data.remote.BinanceDiagnosticsResponse
import com.example.data.remote.BinanceFuturesAccountResponse
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceSpotOrderRequest
import com.example.data.remote.ConnectBinanceRequest
import com.example.data.remote.DiagnosticCheckDto
import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.remote.EngineConfigSyncDto
import com.example.data.remote.NemotradeBackendApi
import com.example.data.remote.NetworkFactory
import com.example.data.remote.PlaceBinanceOrderResponse
import com.example.data.remote.RankedCandidateDto
import com.example.data.remote.RankedSelectionReportDto
import com.example.data.remote.SelfDiagnosisDto
import com.example.data.remote.SetFuturesLeverageRequest
import com.example.data.remote.StartEngineRequest
import com.example.data.remote.StrategyRulePromptDto
import com.example.data.remote.SymbolFilterSyncDto
import com.example.data.remote.TestAiProvidersRequest
import com.example.data.remote.EligibilityCheckRequest
import com.example.data.remote.EligibilityReportDto
import com.example.data.remote.UpdateFuturesProtectionRequest
import com.example.data.remote.WalkForwardRequest
import com.example.data.remote.WorkerPerformanceResponse
import java.io.ByteArrayOutputStream
import java.util.UUID
import com.example.data.repository.BinanceStreamParser
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingFeaturesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.AgentChatMessage
import com.example.domain.AiGatewayExecutionSnapshot
import com.example.domain.AiGatewayHealthResolver
import com.example.domain.AiGatewayRuntimeUiState
import com.example.domain.AiMarketCandidate
import com.example.domain.AiProviderCatalog
import com.example.domain.AutonomousAiAgent
import com.example.domain.CandleBar
import com.example.domain.DeterministicRiskValidator
import com.example.domain.EligibilityAccountConfig
import com.example.domain.IndicatorSnapshot
import com.example.domain.KeepTrackingAction
import com.example.domain.LiveEngineEvent
import com.example.domain.MinimumOrderEligibilityChecker
import com.example.domain.PerformanceAnalyticsCalculator
import com.example.domain.PerformanceSummary
import com.example.domain.RiskEvaluationInput
import com.example.domain.ScannerCategory
import com.example.domain.SelfDiagnosisBuilder
import com.example.domain.SelfDiagnosisUiModel
import com.example.domain.StrategyGateEvaluator
import com.example.domain.StrategyGateResult
import com.example.domain.SymbolEligibilityInput
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCryptoPrice
import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.TradeNotificationDispatcher
import com.google.firebase.Firebase
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max

class TradingViewModel(
  private val tradingRepo: TradingRepository,
  private val featuresRepo: TradingFeaturesRepository,
  private val marketRepo: MarketDataRepository,
  private val notificationDao: AppNotificationDao,
  private val prefsStore: AppPreferencesStore,
  private val currentUserId: String,
  private val aiAgent: AutonomousAiAgent = AutonomousAiAgent(),
  private val notificationDispatcher: TradeNotificationDispatcher? = null,
  private val secureBinanceVault: SecureBinanceVault? = null,
  private val directBinanceClient: DirectBinanceFuturesClient = DirectBinanceFuturesClient()
) : ViewModel() {

  private data class TrackedLivePositionMeta(
    val key: String,
    val symbol: String,
    val positionSide: String,
    val leverage: Int,
    val mode: String,
    val openedAtMs: Long,
    val entryPrice: Double,
    val lastMarkPrice: Double,
    val quantity: Double,
    val notionalUsdt: Double,
    val initialMarginUsdt: Double,
    val lastUnrealizedPnlUsdt: Double,
    val liquidationPrice: Double,
    val stopLoss: Double = 0.0,
    val takeProfit: Double = 0.0
  )

  private val _actionBanner = MutableStateFlow<String?>(null)
  val actionBanner = _actionBanner.asStateFlow()

  private val _isBusy = MutableStateFlow(false)
  val isBusy = _isBusy.asStateFlow()

  private val orderCoordinator = OrderExecutionCoordinator(
    tradingRepo = tradingRepo,
    featuresRepo = featuresRepo,
    marketRepo = marketRepo,
    notificationDao = notificationDao,
    userId = currentUserId,
    onBanner = { msg -> _actionBanner.value = msg },
    onTradeClosed = { summary ->
      notificationDispatcher?.postTradeClosedNotification(summary, notificationsEnabledState.value)
    },
    onLiveEvent = { phase, title, detail, sym, pos ->
      emitLiveEvent(phase, title, detail, sym, pos)
    }
  )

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
  val keepTrackingEnabledState = prefsStore.keepTrackingEnabledFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
  val scanAllMarketsState = prefsStore.scanAllMarketsFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)
  val scannerCategoryState = prefsStore.scannerCategoryFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), ScannerCategory.FAV)
  val preferredAiProviderState = prefsStore.preferredAiProviderFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AiProviderCatalog.MODE_AUTO)
  val preferredAiModelState = prefsStore.preferredAiModelFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "")
  val allowAiFailoverState = prefsStore.allowAiFailoverFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
  val widgetOrderState = prefsStore.widgetOrderFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DashboardWidgetIds.DEFAULT_ORDER)
  val hiddenWidgetsState = prefsStore.hiddenWidgetsFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptySet())

  private val _liveEnginePhase = MutableStateFlow("IDLE")
  val liveEnginePhase = _liveEnginePhase.asStateFlow()

  private val _liveActivityFeed = MutableStateFlow<List<LiveEngineEvent>>(emptyList())
  val liveActivityFeed = _liveActivityFeed.asStateFlow()

  private val _lastStrategyGate = MutableStateFlow<StrategyGateResult?>(null)
  val lastStrategyGate = _lastStrategyGate.asStateFlow()

  private val _lastScannedMarketsCount = MutableStateFlow(0)
  val lastScannedMarketsCount = _lastScannedMarketsCount.asStateFlow()

  private val _eligibilityReport = MutableStateFlow<EligibilityReportDto?>(null)
  val eligibilityReport = _eligibilityReport.asStateFlow()

  private val _rankedSelection = MutableStateFlow<RankedSelectionReportDto?>(null)
  val rankedSelection = _rankedSelection.asStateFlow()

  private val _selfDiagnosis = MutableStateFlow<SelfDiagnosisUiModel?>(null)
  val selfDiagnosisState = _selfDiagnosis.asStateFlow()

  private val _workerPerformance = MutableStateFlow<WorkerPerformanceResponse?>(null)
  val workerPerformanceState = _workerPerformance.asStateFlow()

  val performanceSummaryState: StateFlow<PerformanceSummary> = combine(
    combine(tradesState, _workerPerformance, positionsState) { t, wp, p -> Triple(t, wp, p) },
    combine(strategiesState, backtestsState, tradingConfigState) { s, bt, c -> Triple(s, bt, c) }
  ) { (tState, workerPerf, posState), (stratState, btState, cfgState) ->
    val tradesList = (tState as? UiState.Success)?.data.orEmpty()
    val posList = (posState as? UiState.Success)?.data.orEmpty()
    val stratList = (stratState as? UiState.Success)?.data.orEmpty()
    val btList = (btState as? UiState.Success)?.data.orEmpty()
    val cfg = (cfgState as? UiState.Success)?.data
    PerformanceAnalyticsCalculator.compute(
      trades = tradesList,
      workerTrades = workerPerf?.closedTrades.orEmpty(),
      positions = posList,
      strategies = stratList,
      backtests = btList,
      startingCapitalUsdt = cfg?.allocatedCapitalUsdt ?: 0.0
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), PerformanceSummary())

  private val _workerHealthSummary = MutableStateFlow<String?>(null)
  val workerHealthSummary = _workerHealthSummary.asStateFlow()

  private val _workerLatencyMs = MutableStateFlow<Long?>(null)
  val workerLatencyMs = _workerLatencyMs.asStateFlow()

  private val _lastWorkerSyncMs = MutableStateFlow(0L)
  val lastWorkerSyncMs = _lastWorkerSyncMs.asStateFlow()

  private fun recordWorkerSync(startedAtMs: Long, serverTimestampMs: Long = 0L) {
    _workerLatencyMs.value = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
    _lastWorkerSyncMs.value = if (serverTimestampMs > 0L) serverTimestampMs else System.currentTimeMillis()
  }

  private val _binanceDiagnostics = MutableStateFlow<BinanceDiagnosticsResponse?>(null)
  val binanceDiagnostics = _binanceDiagnostics.asStateFlow()

  private val _aiProvidersTestState = MutableStateFlow<AiProvidersTestResponse?>(null)
  val aiProvidersTestState = _aiProvidersTestState.asStateFlow()

  private val _aiTelemetryState = MutableStateFlow<AiTelemetryResponse?>(null)
  val aiTelemetryState = _aiTelemetryState.asStateFlow()

  private val _lastAiGatewayExecution = MutableStateFlow<AiGatewayExecutionSnapshot?>(null)
  private val _backendHealthConfiguredProviders = MutableStateFlow<Map<String, Boolean>>(emptyMap())

  val aiGatewayRuntimeState: StateFlow<AiGatewayRuntimeUiState> = combine(
    combine(preferredAiProviderState, preferredAiModelState, allowAiFailoverState) { p, m, f -> Triple(p, m, f) },
    combine(_aiTelemetryState, _aiProvidersTestState, _lastAiGatewayExecution, _backendHealthConfiguredProviders) { t, pt, ex, cfgMap ->
      AiGatewayInputs(t, pt, ex, cfgMap)
    }
  ) { (prefProv, prefMod, allowFailover), inputs ->
    AiGatewayHealthResolver.resolve(
      requestedModeRaw = prefProv,
      preferredModel = prefMod,
      allowFailover = allowFailover,
      telemetry = inputs.telemetry,
      providersTest = inputs.providersTest,
      lastExecution = inputs.lastExec,
      configuredFallbackMap = inputs.configuredMap
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AiGatewayRuntimeUiState())

  private data class AiGatewayInputs(
    val telemetry: AiTelemetryResponse?,
    val providersTest: AiProvidersTestResponse?,
    val lastExec: AiGatewayExecutionSnapshot?,
    val configuredMap: Map<String, Boolean>
  )

  private val _hasLocalBinanceCreds = MutableStateFlow(secureBinanceVault?.hasCredentials(currentUserId) == true)
  val hasLocalBinanceCredsState = _hasLocalBinanceCreds.asStateFlow()

  private fun localCredsOrNull(): LocalBinanceCredentials? = secureBinanceVault?.getCredentials(currentUserId)

  private val _selectedSymbol = MutableStateFlow("")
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
                val fee = (pos.notionalUsdt + pos.quantity * livePrice) * feeRate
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
  private var keepTrackingJob: Job? = null
  private var walletSyncJob: Job? = null
  private var activeCycleJob: Job? = null
  private val analysisCycleMutex = Mutex()
  private val diagnosticsVerifyMutex = Mutex()
  @Volatile private var isStartingEngine = false
  @Volatile private var lastAutoVerifiedSignature: String = ""
  @Volatile private var lastAutoVerifiedAtMs: Long = 0L
  private val trackedLivePositions = mutableMapOf<String, TrackedLivePositionMeta>()
  private val recentlyClosedLiveKeys = mutableMapOf<String, Long>()
  private val lastKeepTrackingAdjustMs = mutableMapOf<String, Long>()
  private val ackedWorkerNotificationIds = mutableSetOf<String>()

  init {
    viewModelScope.launch {
      prefsStore.workerTokenFlow.collect { token ->
        NetworkFactory.setWorkerAccessToken(token)
      }
    }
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
    viewModelScope.launch {
      tradingConfigState.collect { cfgState ->
        if (cfgState is UiState.Success) {
          val wl = cfgState.data.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }
          val cur = _selectedSymbol.value
          val activeCat = ScannerCategory.normalize(prefsStore.scannerCategoryFlow.first(), prefsStore.scanAllMarketsFlow.first())
          if (wl.isNotEmpty() && (cur.isBlank() || (activeCat == ScannerCategory.FAV && cur !in wl))) {
            selectSymbolAndInterval(wl.first(), _selectedInterval.value)
          }
        }
      }
    }
    observeBinanceWalletSync()
    observeAutonomousEngineLoop()
    observeKeepTrackingLoop()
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
        val pairs = (cfgState as? UiState.Success)?.data?.watchlistPairs.orEmpty()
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
              cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId),
              keepTrackingEnabled = keepTrackingEnabledState.value
            )
          }
        }
      }
    }
  }

  private fun observeBinanceWalletSync() {
    viewModelScope.launch {
      combine(backendUrlState, profileState, workerTokenState) { url, prof, token ->
        val rawUrl = url.ifBlank { (prof as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }.trim()
        val cleanUrl = NetworkFactory.normalizeWorkerBaseUrl(rawUrl)?.trimEnd('/') ?: rawUrl
        cleanUrl to token.trim()
      }.distinctUntilChanged().collect { (cleanUrl, cleanToken) ->
        NetworkFactory.setWorkerAccessToken(cleanToken)
        if (cleanUrl.isNotBlank()) {
          syncWorkerBinanceStatusInternal()
          refreshPerformanceInternal()
          if (cleanToken.isNotBlank() || !LocalPinSession.isLocalUser(currentUserId)) {
            autoVerifyCloudflareIfNeeded(force = false)
          }
        }
      }
    }
    viewModelScope.launch {
      combine(binanceStatusState, backendUrlState, profileState, hasLocalBinanceCredsState) { st, url, prof, hasLocal ->
        val connected = ((st as? UiState.Success)?.data?.connected == true) || hasLocal
        val cleanUrl = url.ifBlank { (prof as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }
        connected to (cleanUrl.isNotBlank() || hasLocal)
      }.distinctUntilChanged().collect { (connected, canSync) ->
        walletSyncJob?.cancel()
        walletSyncJob = null
        if (connected && canSync) {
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
              if (!_isBusy.value && !analysisCycleMutex.isLocked && !isStartingEngine) {
                runAnalysisCycleInternal(false)
              }
            }
          }
        }
      }
    }
  }

  private fun observeKeepTrackingLoop() {
    viewModelScope.launch {
      combine(keepTrackingEnabledState, engineState, binanceStatusState) { ktEnabled, eng, binSt ->
        val engRunning = (eng as? UiState.Success)?.data?.status == "RUNNING"
        val binConnected = (binSt as? UiState.Success)?.data?.connected == true
        Triple(ktEnabled, engRunning, binConnected)
      }.distinctUntilChanged().collect { (ktEnabled, engRunning, binConnected) ->
        keepTrackingJob?.cancel()
        keepTrackingJob = null
        if (ktEnabled && (engRunning || binConnected)) {
          keepTrackingJob = viewModelScope.launch {
            while (isActive) {
              delay(20_000L)
              runKeepTrackingPass()
            }
          }
        }
      }
    }
  }

  private suspend fun runKeepTrackingPass() {
    if (!keepTrackingEnabledState.value) return
    val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
    val now = System.currentTimeMillis()
    val tickerMap = tickersState.value.associate { it.symbol to it.lastPrice }

    // 1. Paper open positions dynamic indicator reassessment (only when engine is RUNNING)
    if (eng.status == "RUNNING") {
      val openPaper = ((positionsState.value as? UiState.Success)?.data ?: emptyList())
        .filter { it.status == "OPEN" && it.mode == "PAPER" }
      for (pos in openPaper) {
        val lastAdj = lastKeepTrackingAdjustMs[pos.id] ?: 0L
        if (now - lastAdj < 45_000L) continue
        val bars = marketRepo.fetchKlines(pos.symbol, "1h", 75, false) {
          backendFallbackPair() ?: throw IllegalStateException("No proxy")
        }.getOrNull()?.takeIf { it.size >= 25 } ?: continue
        val snap = TechnicalIndicators.analyze(pos.symbol, bars)
        val curPrice = tickerMap[pos.symbol] ?: pos.currentPrice.takeIf { it > 0.0 } ?: snap.lastPrice
        val decision = StrategyGateEvaluator.evaluateKeepTrackingAdjustment(
          positionSide = pos.positionSide,
          entryPrice = pos.entryPrice,
          currentPrice = curPrice,
          currentStopLoss = pos.stopLoss,
          currentTakeProfit = pos.takeProfit,
          snap = snap
        )
        if (decision.action != KeepTrackingAction.HOLD && decision.newStopLoss != null) {
          tradingRepo.updatePositionStopLoss(
            userId = currentUserId,
            positionId = pos.id,
            newStopLoss = decision.newStopLoss,
            newTakeProfit = if (decision.action == KeepTrackingAction.ADJUST_SL_AND_TP) decision.newTakeProfit else null
          ).onSuccess {
            lastKeepTrackingAdjustMs[pos.id] = now
            val msg = "${decision.ruleTag}: ${decision.reason}"
            orderCoordinator.recordNotification("KEEP_TRACKING", "KEEP TRACKING ${pos.symbol} (${pos.positionSide})", msg, pos.symbol)
            notificationDispatcher?.postProtectionAdjustedNotification(
              symbol = pos.symbol,
              positionSide = pos.positionSide,
              newStopLoss = decision.newStopLoss,
              newTakeProfit = decision.newTakeProfit,
              reason = decision.reason,
              notificationsEnabled = notificationsEnabledState.value
            )
            emitLiveEvent("KEEP_TRACKING", "KEEP TRACKING: ${pos.symbol}", msg, pos.symbol, true)
          }
        }
      }
    }

    // 2. Live / Testnet Binance Futures open positions dynamic reassessment
    val binConnected = ((binanceStatusState.value as? UiState.Success)?.data?.connected == true) || localCredsOrNull() != null
    val livePositions = _futuresAccount.value?.positions?.filter { abs(it.positionAmt) > 0.0 }.orEmpty()
    val api = NetworkFactory.createBackendApi(currentBackendUrl())
    val localCreds = localCredsOrNull()
    if (binConnected && (api != null || localCreds != null) && livePositions.isNotEmpty()) {
      val tokens = if (api != null) try { authTokens() } catch (_: Exception) { null } else null
      for (pos in livePositions) {
        val key = "${pos.symbol}_${pos.positionSide}"
        val lastAdj = lastKeepTrackingAdjustMs[key] ?: 0L
        if (now - lastAdj < 60_000L) continue
        val bars = marketRepo.fetchKlines(pos.symbol, "1h", 75, false) {
          if (api != null && tokens != null) api to tokens else throw IllegalStateException("Direct Binance public fallback")
        }.getOrNull()?.takeIf { it.size >= 25 } ?: continue
        val snap = TechnicalIndicators.analyze(pos.symbol, bars)
        val openOrdersForSym = runCatching {
          if (api != null && tokens != null) {
            api.getBinanceOpenOrders(tokens.first, tokens.second, symbol = pos.symbol, market = "FUTURES").orders
          } else {
            throw IllegalStateException("No Worker")
          }
        }.recoverCatching { err ->
          if (localCreds != null && (api == null || tokens == null || DirectBinanceFuturesClient.isWorkerEdgeBlocked(err))) {
            directBinanceClient.getOpenOrders(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, pos.symbol)
          } else {
            emptyList()
          }
        }.getOrElse { emptyList() }
        val tracked = trackedLivePositions[key]
        val existingSlOrder = openOrdersForSym.firstOrNull { it.type.contains("STOP", ignoreCase = true) && !it.type.contains("TAKE_PROFIT", ignoreCase = true) }
        val existingTpOrder = openOrdersForSym.firstOrNull { it.type.contains("TAKE_PROFIT", ignoreCase = true) }
        val existingSl = existingSlOrder?.stopPrice ?: tracked?.stopLoss ?: 0.0
        val existingTp = existingTpOrder?.stopPrice ?: tracked?.takeProfit ?: 0.0
        // Re-verify & restore missing exchange SL/TP brackets if position was opened with SL/TP
        val missingExchangeSl = existingSlOrder == null && (tracked?.stopLoss ?: 0.0) > 0.0
        val missingExchangeTp = existingTpOrder == null && (tracked?.takeProfit ?: 0.0) > 0.0
        if (missingExchangeSl || missingExchangeTp) {
          val restoreReq = UpdateFuturesProtectionRequest(
            symbol = pos.symbol,
            positionSide = pos.positionSide,
            stopLoss = if (missingExchangeSl) tracked?.stopLoss else null,
            takeProfit = if (missingExchangeTp) tracked?.takeProfit else null
          )
          runCatching {
            if (api != null && tokens != null) {
              api.updateFuturesProtection(tokens.first, tokens.second, restoreReq)
            } else {
              throw IllegalStateException("No Worker")
            }
          }.recoverCatching { err ->
            if (localCreds != null && (api == null || tokens == null || DirectBinanceFuturesClient.isWorkerEdgeBlocked(err))) {
              directBinanceClient.updateFuturesProtection(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, restoreReq)
            } else {
              throw err
            }
          }.onSuccess { restored ->
            lastKeepTrackingAdjustMs[key] = now
            emitLiveEvent(
              "KEEP_TRACKING",
              "Bracket Re-Attached: ${pos.symbol}",
              "Verified SL=${restored.protection.stopLoss ?: existingSl} • TP=${restored.protection.takeProfit ?: existingTp}",
              pos.symbol,
              true
            )
          }
        }
        val curPrice = pos.markPrice.takeIf { it > 0.0 } ?: tickerMap[pos.symbol] ?: snap.lastPrice
        val decision = StrategyGateEvaluator.evaluateKeepTrackingAdjustment(
          positionSide = pos.positionSide,
          entryPrice = pos.entryPrice,
          currentPrice = curPrice,
          currentStopLoss = existingSl,
          currentTakeProfit = existingTp,
          snap = snap
        )
        if (decision.action != KeepTrackingAction.HOLD && decision.newStopLoss != null) {
          val updReq = UpdateFuturesProtectionRequest(
            symbol = pos.symbol,
            positionSide = pos.positionSide,
            stopLoss = decision.newStopLoss,
            takeProfit = if (decision.action == KeepTrackingAction.ADJUST_SL_AND_TP) decision.newTakeProfit else null
          )
          val updRes = runCatching {
            if (api != null && tokens != null) {
              api.updateFuturesProtection(tokens.first, tokens.second, updReq)
            } else {
              throw IllegalStateException("No Worker")
            }
          }.recoverCatching { err ->
            if (localCreds != null && (api == null || tokens == null || DirectBinanceFuturesClient.isWorkerEdgeBlocked(err))) {
              directBinanceClient.updateFuturesProtection(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, updReq)
            } else {
              throw err
            }
          }.getOrNull()
          if (updRes != null) {
            lastKeepTrackingAdjustMs[key] = now
            tracked?.let {
              trackedLivePositions[key] = it.copy(
                stopLoss = updRes.protection.stopLoss ?: decision.newStopLoss,
                takeProfit = updRes.protection.takeProfit ?: it.takeProfit
              )
            }
            val msg = "${decision.ruleTag} (${updRes.environment}): ${decision.reason}"
            orderCoordinator.recordNotification("KEEP_TRACKING", "KEEP TRACKING ${pos.symbol} (${pos.positionSide})", msg, pos.symbol)
            notificationDispatcher?.postProtectionAdjustedNotification(
              symbol = pos.symbol,
              positionSide = pos.positionSide,
              newStopLoss = updRes.protection.stopLoss ?: decision.newStopLoss,
              newTakeProfit = updRes.protection.takeProfit,
              reason = decision.reason,
              notificationsEnabled = notificationsEnabledState.value
            )
            emitLiveEvent("KEEP_TRACKING", "KEEP TRACKING: ${pos.symbol}", msg, pos.symbol, true)
          }
        }
      }
    }
    syncWorkerStatusAndNotificationsInternal()
  }

  private suspend fun buildEngineConfigSyncDto(
    cfgOverride: TradingConfig? = null,
    keepTrackingOverride: Boolean? = null,
    scanAllOverride: Boolean? = null,
    liveUnlockedOverride: Boolean? = null,
    scannerCategoryOverride: String? = null
  ): EngineConfigSyncDto {
    val cfg = cfgOverride ?: (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
    val prof = (profileState.value as? UiState.Success)?.data
    val activeStrategies = ((strategiesState.value as? UiState.Success)?.data ?: emptyList()).filter { it.active }
    val effLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)
    val keepTracking = keepTrackingOverride ?: prefsStore.keepTrackingEnabledFlow.first()
    val rawCat = scannerCategoryOverride ?: if (scanAllOverride != null) {
      if (scanAllOverride) ScannerCategory.ALL else ScannerCategory.FAV
    } else {
      prefsStore.scannerCategoryFlow.first()
    }
    val scannerCat = ScannerCategory.normalize(rawCat, scanAllOverride ?: prefsStore.scanAllMarketsFlow.first())
    val scanAll = scannerCat != ScannerCategory.FAV
    val (prefProvider, prefModel, allowFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)
    return EngineConfigSyncDto(
      tradingMode = cfg.tradingMode,
      liveModeUnlocked = liveUnlockedOverride ?: (prof?.liveModeUnlocked == true),
      allocatedCapitalUsdt = cfg.allocatedCapitalUsdt,
      futuresLeverage = effLev,
      noLeverageMode = cfg.noLeverageMode,
      futuresMarginType = cfg.futuresMarginType,
      maxRiskPerTradePct = cfg.maxRiskPerTradePct,
      maxDailyLossPct = cfg.maxDailyLossPct,
      maxOpenPositions = cfg.maxOpenPositions.toInt().coerceIn(1, 20),
      maxExposurePct = cfg.maxExposurePct,
      minRiskRewardRatio = cfg.minRiskRewardRatio,
      minConfidence = aiCfg.minConfidence,
      allowNoTrade = aiCfg.allowNoTrade,
      keepTrackingEnabled = keepTracking,
      scanAllMarkets = scanAll,
      scannerCategory = scannerCat,
      watchlistPairs = cfg.watchlistPairs.take(15),
      strategyRules = activeStrategies.map {
        StrategyRulePromptDto(
          name = it.name,
          symbol = it.symbol,
          timeframe = it.timeframe,
          fastEma = it.fastEma.toInt(),
          slowEma = it.slowEma.toInt(),
          rsiBuyMax = it.rsiBuyMax,
          requireMacd = it.requireMacd,
          requireVwap = it.requireVwap
        )
      },
      preferredProvider = prefProvider,
      preferredModel = prefModel,
      allowProviderFailover = allowFailover
    )
  }

  private suspend fun resolveWorkerAiGatewayPrefs(fallbackModel: String = ""): Triple<String, String, Boolean> {
    val provider = AiProviderCatalog.normalizeMode(prefsStore.preferredAiProviderFlow.first())
    val savedModel = prefsStore.preferredAiModelFlow.first().trim()
    val effectiveModel = when {
      savedModel.isNotBlank() -> savedModel
      provider == AiProviderCatalog.PROVIDER_GEMINI -> AutonomousAiAgent.sanitizeSupportedModel(fallbackModel)
      provider == AiProviderCatalog.MODE_AUTO -> ""
      else -> AiProviderCatalog.defaultModelFor(provider)
    }
    val allowFailover = prefsStore.allowAiFailoverFlow.first()
    return Triple(provider, effectiveModel, allowFailover)
  }

  private suspend fun syncEngineConfigToWorker(
    cfgOverride: TradingConfig? = null,
    keepTrackingOverride: Boolean? = null,
    scanAllOverride: Boolean? = null,
    liveUnlockedOverride: Boolean? = null,
    scannerCategoryOverride: String? = null
  ) {
    val pair = backendFallbackPair() ?: return
    val (api, tokens) = pair
    runCatching {
      val t0 = System.currentTimeMillis()
      val dto = buildEngineConfigSyncDto(
        cfgOverride = cfgOverride,
        keepTrackingOverride = keepTrackingOverride,
        scanAllOverride = scanAllOverride,
        liveUnlockedOverride = liveUnlockedOverride,
        scannerCategoryOverride = scannerCategoryOverride
      )
      api.syncEngineConfig(tokens.first, tokens.second, dto)
      recordWorkerSync(t0)
    }
  }

  fun refreshPerformanceNow() = viewModelScope.launch {
    _isBusy.value = true
    try {
      refreshPerformanceInternal()
    } finally {
      _isBusy.value = false
    }
  }

  private suspend fun refreshPerformanceInternal() {
    val pair = backendFallbackPair() ?: return
    val (api, tokens) = pair
    runCatching {
      val t0 = System.currentTimeMillis()
      val perf = api.getPerformance(tokens.first, tokens.second)
      recordWorkerSync(t0, perf.serverTimestampMs)
      _workerPerformance.value = perf
    }
  }

  private suspend fun syncWorkerStatusAndNotificationsInternal() {
    val pair = backendFallbackPair() ?: return
    val (api, tokens) = pair
    val t0 = System.currentTimeMillis()
    val statusRes = runCatching { api.getEngineStatus(tokens.first, tokens.second) }.getOrNull() ?: return
    recordWorkerSync(t0, statusRes.serverTimestampMs)
    statusRes.runtime.lastEligibilityReport?.let { _eligibilityReport.value = it }
    statusRes.runtime.lastRankedSelection?.let { ranked ->
      _rankedSelection.value = ranked
      SelfDiagnosisBuilder.fromPipelineState(ranked, _eligibilityReport.value, _lastStrategyGate.value)?.let {
        _selfDiagnosis.value = it
      }
    }
    var closedTradeReceived = false
    val newIds = mutableListOf<String>()
    for (notif in statusRes.pendingNotifications) {
      if (notif.id.isBlank() || !ackedWorkerNotificationIds.add(notif.id)) continue
      newIds.add(notif.id)
      val tc = notif.tradeClose
      if (tc != null) {
        closedTradeReceived = true
        val closeMode = tc.mode.uppercase().let { if (it in listOf("LIVE", "TESTNET", "PAPER")) it else "TESTNET" }
        val closeSide = if (tc.positionSide.equals("SHORT", ignoreCase = true)) "BUY" else "SELL"
        val exitPx = tc.exitPrice.takeIf { it > 0.0 } ?: tc.entryPrice.takeIf { it > 0.0 } ?: 1.0
        val qty = tc.quantity.takeIf { it > 0.0 } ?: 0.0001
        tradingRepo.recordVerifiedClosedTrade(
          currentUserId,
          TradeRecord(
            userId = currentUserId,
            symbol = tc.symbol,
            side = closeSide,
            mode = closeMode,
            marketCategory = "FUTURES",
            positionSide = tc.positionSide,
            leverage = tc.leverage.toLong().coerceAtLeast(1L),
            orderType = "MARKET",
            quantity = qty,
            price = exitPx,
            notionalUsdt = qty * exitPx,
            feeUsdt = tc.totalFeesUsdt.coerceAtLeast(0.0),
            realizedPnlUsdt = tc.netPnlUsdt,
            binanceOrderId = "CLOSE-${tc.symbol}-${notif.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()}",
            decisionId = "risk_exit",
            status = "FILLED"
          )
        )
        orderCoordinator.notifyTradeCloseSummary(
          TradeCloseSummary(
            symbol = tc.symbol,
            positionSide = tc.positionSide,
            leverage = tc.leverage.coerceAtLeast(1),
            mode = tc.mode,
            entryPrice = tc.entryPrice,
            exitPrice = tc.exitPrice,
            quantity = tc.quantity,
            netPnlUsdt = tc.netPnlUsdt,
            roePct = tc.roePct,
            totalFeesUsdt = tc.totalFeesUsdt,
            durationMs = tc.durationMs.coerceAtLeast(1000L),
            closingReason = tc.closingReason
          )
        )
        emitLiveEvent("CLOSED", notif.title.ifBlank { "Closed ${tc.symbol}" }, notif.body, tc.symbol, tc.netPnlUsdt >= 0.0)
      } else {
        orderCoordinator.recordNotification(notif.category, notif.title, notif.body, notif.symbol)
        emitLiveEvent(notif.category, notif.title, notif.body, notif.symbol, !notif.title.contains("SKIPPED", true))
      }
    }
    if (newIds.isNotEmpty()) {
      runCatching { api.ackNotifications(tokens.first, tokens.second, AckNotificationsRequest(newIds)) }
    }
    if (closedTradeReceived || _workerPerformance.value == null) {
      refreshPerformanceInternal()
    }
  }

  private fun startLiveMarketPolling() {
    viewModelScope.launch {
      var counter = 0
      while (isActive) {
        val pairs = (tradingConfigState.value as? UiState.Success)?.data?.watchlistPairs.orEmpty()
        val wsActive = marketRepo.isWebSocketConnected.value
        if (pairs.isNotEmpty() && (!wsActive || counter % 3 == 0)) {
          marketRepo.refreshTickers(pairs, false) {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }
        }
        val activeSym = _selectedSymbol.value
        if (counter % 2 == 0 && activeSym.isNotBlank()) {
          toolsCoordinator.refreshOrderBookOnly(activeSym)
        }
        if (counter % 8 == 0) {
          marketRepo.fetchExplorerMarkets {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }
          toolsCoordinator.refreshFundingRates()
        }
        if (activeSym.isNotBlank() && (!wsActive || counter % 4 == 0)) {
          marketRepo.fetchKlines(activeSym, _selectedInterval.value, 140, false) {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }.onSuccess { bars ->
            _candles.value = bars
            if (bars.isNotEmpty()) {
              _indicatorSnapshot.value = TechnicalIndicators.analyze(activeSym, bars)
              toolsCoordinator.updateVolatilityForCandles(activeSym, _selectedInterval.value, bars)
            }
          }
        }
        counter++
        delay(if (wsActive) 4_000L else 3_000L)
      }
    }
  }

  private suspend fun authTokens(): Pair<String, String?> {
    val workerToken = workerTokenState.value.trim().ifBlank { prefsStore.workerTokenFlow.first().trim() }
    if (workerToken.isNotBlank()) {
      NetworkFactory.setWorkerAccessToken(workerToken)
    }
    val user = if (AutonomousAiAgent.isFirebaseAiAvailable()) {
      try { Firebase.auth.currentUser } catch (_: Exception) { null }
    } else null
    if (user != null) {
      val idToken = try { user.getIdToken(false).await()?.token } catch (_: Exception) { null }
      if (!idToken.isNullOrBlank()) {
        val appCheckToken = try { FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token } catch (_: Exception) { null }
        return "Bearer $idToken" to appCheckToken
      }
    }
    if (workerToken.isNotBlank()) {
      return "Bearer $workerToken" to null
    }
    if (LocalPinSession.isLocalUser(currentUserId)) {
      throw IllegalStateException("Worker Access Token required in Settings (matching Cloudflare WORKER_ACCESS_TOKEN) when using PIN 1995.")
    }
    throw IllegalStateException("Sign in with Google or set Worker Access Token in Settings.")
  }

  private fun currentBackendUrl(): String {
    val raw = backendUrlState.value.ifBlank { (profileState.value as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }
    return NetworkFactory.normalizeWorkerBaseUrl(raw)?.trimEnd('/') ?: raw.trim()
  }

  private suspend fun backendFallbackPair(): Pair<NemotradeBackendApi, Pair<String, String?>>? {
    val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: return null
    val tokens = try { authTokens() } catch (_: Exception) { return null }
    return api to tokens
  }

  private suspend fun syncWorkerBinanceStatusInternal() {
    var restoredFromWorker = false
    try {
      val pair = backendFallbackPair()
      if (pair != null) {
        val (api, tokens) = pair
        val st = api.getBinanceStatus(tokens.first, tokens.second)
        if (st.connected) {
          val mapped = BinanceStatus(
            userId = currentUserId,
            connected = true,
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
          restoredFromWorker = true
        }
      }
    } catch (_: Exception) {
    }
    if (!restoredFromWorker) {
      val local = localCredsOrNull()
      if (local != null) {
        val mapped = BinanceStatus(
          userId = currentUserId,
          connected = true,
          environment = local.environment,
          maskedApiKey = DirectBinanceFuturesClient.maskApiKey(local.apiKey),
          spotPermissionVerified = false,
          futuresPermissionVerified = true,
          withdrawalsDisabledVerified = true,
          lastSyncMessage = "USD-M Futures ${local.environment} linked via Android Keystore (Edge-WAF Shield Ready)."
        )
        _workerBinanceStatus.value = mapped
        if (LocalPinSession.isLocalUser(currentUserId)) {
          LocalPinTradingStore.updateBinanceStatus(mapped)
        }
      }
    }
  }

  fun refreshMarketsNow() {
    viewModelScope.launch {
      val pairs = (tradingConfigState.value as? UiState.Success)?.data?.watchlistPairs.orEmpty()
      if (pairs.isNotEmpty()) {
        marketRepo.refreshTickers(pairs, false) { backendFallbackPair() ?: throw IllegalStateException("No proxy URL") }
          .onFailure { _actionBanner.value = formatNetworkThrowable(it) }
      }
      val activeSym = _selectedSymbol.value.ifBlank { pairs.firstOrNull().orEmpty() }
      toolsCoordinator.refreshExplorerAndTerminalBook(activeSym)
      if (activeSym.isNotBlank()) {
        loadChartForSymbol(activeSym, _selectedInterval.value)
      }
      refreshEligibilityInternal()
    }
  }

  fun checkOrderEligibilityNow() = viewModelScope.launch {
    _isBusy.value = true
    try {
      val report = refreshEligibilityInternal()
      if (report != null) {
        _actionBanner.value = report.summaryReason
      } else {
        _actionBanner.value = "Unable to evaluate market eligibility yet (waiting for live Futures prices)."
      }
    } finally {
      _isBusy.value = false
    }
  }

  private fun computeEffectiveAvailableUsdt(cfg: TradingConfig): Double {
    val liveAvail = _futuresAccount.value?.availableBalance
      ?: _binanceBalances.value.find { it.asset.equals("USDT", ignoreCase = true) }?.free
    return if (cfg.tradingMode != "PAPER" && liveAvail != null) {
      if (cfg.allocatedCapitalUsdt > 0.0) minOf(cfg.allocatedCapitalUsdt, liveAvail) else liveAvail
    } else {
      cfg.allocatedCapitalUsdt
    }
  }

  private fun resolveMarketDataEnv(cfg: TradingConfig): String =
    when (cfg.tradingMode) {
      "TESTNET" -> "TESTNET"
      "LIVE", "PAPER" -> "MAINNET"
      else -> "MAINNET"
    }

  private suspend fun resolveSymbolFiltersForEnv(env: String): Map<String, DirectBinanceFuturesClient.PublicSymbolFilterSummary> {
    return withTimeoutOrNull(5_000L) {
      runCatching { directBinanceClient.getAllSymbolFilters(env) }.getOrDefault(emptyMap())
    } ?: emptyMap()
  }

  private suspend fun refreshEligibilityInternal(): EligibilityReportDto? {
    if (analysisCycleMutex.isLocked && _eligibilityReport.value != null) {
      return _eligibilityReport.value
    }
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
    val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
    val liveOpenSyms = (
      openPos.map { it.symbol } +
        _futuresAccount.value?.positions?.filter { abs(it.positionAmt) > 0.0 }?.map { it.symbol }.orEmpty()
      ).distinct()
    val binEnv = resolveMarketDataEnv(cfg)
    val scannerCat = ScannerCategory.normalize(prefsStore.scannerCategoryFlow.first(), prefsStore.scanAllMarketsFlow.first())
    val scanAll = scannerCat != ScannerCategory.FAV
    val cleanWatchlist = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct()
    val effectiveAvail = computeEffectiveAvailableUsdt(cfg)
    val hasLiveAcctBalance = cfg.tradingMode != "PAPER" &&
      (_futuresAccount.value != null || _binanceBalances.value.any { it.asset.equals("USDT", ignoreCase = true) })
    val effectiveUsedMargin = if (hasLiveAcctBalance) 0.0 else eng.allocatedUsedUsdt
    val effectiveLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)

    if (!scanAll && cleanWatchlist.isEmpty()) {
      val emptyRep = EligibilityReportDto(
        eligibleCount = 0,
        totalChecked = 0,
        availableUsdt = (effectiveAvail - effectiveUsedMargin).coerceAtLeast(0.0),
        configuredLeverage = effectiveLev,
        noLeverageMode = cfg.noLeverageMode,
        maxRiskPerTradePct = cfg.maxRiskPerTradePct,
        maxExposurePct = cfg.maxExposurePct,
        lowestMinRequiredCapitalUsdt = 0.0,
        summaryReason = "No Watchlist markets selected. Star at least one USD-M Futures pair in Markets Favorites.",
        results = emptyList(),
        checkedAtMs = System.currentTimeMillis()
      )
      _eligibilityReport.value = emptyRep
      _selfDiagnosis.value = SelfDiagnosisUiModel(
        source = "SCANNER",
        errorCode = "WATCHLIST_EMPTY",
        summary = emptyRep.summaryReason,
        detail = "Favorites mode scans only starred Watchlist pairs.",
        actionLabel = "Star a pair in Markets Favorites or switch scanner filter to All / Gainers / Hot."
      )
      return emptyRep
    }

    val explorerList = explorerTickersState.value.ifEmpty {
      withTimeoutOrNull(3_500L) { marketRepo.fetchExplorerMarkets().getOrNull() } ?: emptyList()
    }
    if (!scanAll && cleanWatchlist.any { w -> explorerList.none { it.symbol.equals(w, true) } && tickersState.value.none { it.symbol.equals(w, true) } }) {
      withTimeoutOrNull(3_500L) {
        marketRepo.refreshTickers(cleanWatchlist, binEnv == "TESTNET") {
          backendFallbackPair() ?: throw IllegalStateException("No proxy URL")
        }
      }
    }
    val tickerPool = (explorerList + tickersState.value).associateBy { it.symbol.uppercase() }
    val scanList = if (scanAll) {
      val categoryTickers = ScannerCategory.filterAndRankTickers(
        category = scannerCat,
        allTickers = explorerList,
        watchlist = cleanWatchlist,
        limit = 180
      ).map { it.symbol.uppercase() }
      if (scannerCat == ScannerCategory.ALL) {
        (cleanWatchlist + listOf(_selectedSymbol.value.uppercase()).filter { it.isNotBlank() } + categoryTickers)
          .distinct()
          .take(180)
      } else {
        categoryTickers.distinct().take(180)
      }
    } else {
      cleanWatchlist.take(15)
    }
    val filtersMap = resolveSymbolFiltersForEnv(binEnv)
    val selectedAtrPct = _indicatorSnapshot.value?.atrPct ?: 1.2
    val inputs = scanList.mapNotNull { sym ->
      val px = tickerPool[sym]?.lastPrice
        ?: if (sym == _selectedSymbol.value) _indicatorSnapshot.value?.lastPrice else null
      val validPx = px?.takeIf { it > 0.0 } ?: return@mapNotNull null
      val f = filtersMap[sym]
      if (f != null && !f.status.equals("TRADING", ignoreCase = true)) return@mapNotNull null
      SymbolEligibilityInput(
        symbol = sym,
        lastPrice = validPx,
        minNotional = f?.minNotional ?: 5.0,
        minQty = f?.minQty ?: 0.0,
        stepSize = f?.stepSize ?: 0.001,
        atrPct = if (sym == _selectedSymbol.value) selectedAtrPct else 1.2,
        quantScore = if (sym == _selectedSymbol.value) (_indicatorSnapshot.value?.quantScore ?: 0.0) else 0.0
      )
    }
    if (inputs.isEmpty()) return null
    val report = MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = inputs,
      cfg = EligibilityAccountConfig(
        availableUsdt = effectiveAvail,
        usedMarginUsdt = effectiveUsedMargin,
        configuredLeverage = effectiveLev,
        noLeverageMode = cfg.noLeverageMode,
        maxRiskPerTradePct = cfg.maxRiskPerTradePct,
        maxExposurePct = cfg.maxExposurePct,
        openSymbols = liveOpenSyms
      )
    )
    _eligibilityReport.value = report
    SelfDiagnosisBuilder.fromPipelineState(_rankedSelection.value, report, _lastStrategyGate.value)?.let {
      _selfDiagnosis.value = it
    }
    return report
  }

  fun selectSymbolAndInterval(symbol: String, interval: String = _selectedInterval.value) {
    _selectedSymbol.value = symbol
    _selectedInterval.value = interval
    loadChartForSymbol(symbol, interval)
    viewModelScope.launch { toolsCoordinator.refreshOrderBookOnly(symbol) }
  }

  private fun loadChartForSymbol(symbol: String, interval: String) {
    if (symbol.isBlank()) return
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
  fun setKeepTrackingEnabled(enabled: Boolean) = viewModelScope.launch {
    prefsStore.setKeepTrackingEnabled(enabled)
    syncEngineConfigToWorker(keepTrackingOverride = enabled)
    emitLiveEvent(
      "KEEP_TRACKING",
      if (enabled) "KEEP TRACKING Enabled" else "KEEP TRACKING Paused",
      if (enabled) "Monitoring open positions in real time for Breakeven Lock, ATR Trailing SL & Momentum Guard."
      else "Automatic SL/TP protection adjustments paused.",
      "",
      enabled
    )
    _actionBanner.value = if (enabled) "KEEP TRACKING activated for real-time SL/TP protection." else "KEEP TRACKING paused."
  }
  fun setScanAllMarkets(enabled: Boolean) =
    setScannerCategory(if (enabled) ScannerCategory.ALL else ScannerCategory.FAV)

  fun setScannerCategory(category: String) = viewModelScope.launch {
    val norm = ScannerCategory.normalize(category)
    prefsStore.setScannerCategory(norm)
    syncEngineConfigToWorker(
      scanAllOverride = (norm != ScannerCategory.FAV),
      scannerCategoryOverride = norm
    )
    val cfg = (tradingConfigState.value as? UiState.Success)?.data
    if (norm == ScannerCategory.FAV && cfg != null) {
      val cleanWl = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }
      if (cleanWl.isNotEmpty() && _selectedSymbol.value !in cleanWl) {
        selectSymbolAndInterval(cleanWl.first(), _selectedInterval.value)
      }
    }
    refreshEligibilityInternal()
    val running = (engineState.value as? UiState.Success)?.data?.status == "RUNNING"
    if (running && !isStartingEngine && !analysisCycleMutex.isLocked) {
      activeCycleJob?.cancel()
      activeCycleJob = viewModelScope.launch {
        runAnalysisCycleInternal(showBanner = false, overrideStatus = "RUNNING")
      }
    }
    _actionBanner.value = "Scanner & AI Engine synchronized to: ${ScannerCategory.label(norm)}"
  }

  private fun emitLiveEvent(phase: String, title: String, detail: String, symbol: String = "", isPositive: Boolean = true) {
    _liveEnginePhase.value = phase
    val ev = LiveEngineEvent(
      id = UUID.randomUUID().toString(),
      timestampMs = System.currentTimeMillis(),
      phase = phase,
      title = title,
      detail = detail,
      symbol = symbol,
      isPositive = isPositive
    )
    _liveActivityFeed.value = (listOf(ev) + _liveActivityFeed.value).take(40)
  }
  fun saveBackendUrl(url: String) = viewModelScope.launch {
    val trimmed = url.trim()
    if (trimmed.isBlank()) {
      prefsStore.setBackendUrl("")
      tradingRepo.updateUserSettings(currentUserId, backendBaseUrl = "")
      _workerHealthSummary.value = null
      _actionBanner.value = "Cloudflare Worker URL cleared."
      return@launch
    }
    val normalized = NetworkFactory.normalizeWorkerBaseUrl(trimmed)?.trimEnd('/')
    if (normalized == null) {
      Log.w("TradingVM", "Rejected invalid Worker URL input: $trimmed")
      _actionBanner.value = "Invalid Worker URL. Enter HTTPS endpoint (e.g. https://nemotrade-ai-worker.<name>.workers.dev)."
      return@launch
    }
    prefsStore.setBackendUrl(normalized)
    tradingRepo.updateUserSettings(currentUserId, backendBaseUrl = normalized)
    _actionBanner.value = "Cloudflare Worker URL saved ($normalized). Verifying connection..."
    lastAutoVerifiedSignature = ""
    autoVerifyCloudflareIfNeeded(force = true)
  }

  fun saveWorkerToken(token: String) = viewModelScope.launch {
    val clean = token.trim()
    NetworkFactory.setWorkerAccessToken(clean)
    prefsStore.setWorkerToken(clean)
    if (clean.isNotBlank() && currentBackendUrl().isNotBlank()) {
      syncWorkerBinanceStatusInternal()
      lastAutoVerifiedSignature = ""
      autoVerifyCloudflareIfNeeded(force = true)
    }
    _actionBanner.value = if (clean.isBlank()) "Worker Access Token cleared." else "Worker Access Token saved securely. Verifying Worker..."
  }

  fun autoVerifyCloudflareIfNeeded(force: Boolean = false) = viewModelScope.launch {
    val url = currentBackendUrl()
    if (url.isBlank()) return@launch
    val token = workerTokenState.value.trim().ifBlank { prefsStore.workerTokenFlow.first().trim() }
    val sig = "$url|$token"
    val now = System.currentTimeMillis()
    if (!force && sig == lastAutoVerifiedSignature && (now - lastAutoVerifiedAtMs) < 30_000L && _binanceDiagnostics.value != null) {
      return@launch
    }
    if (diagnosticsVerifyMutex.isLocked) return@launch
    diagnosticsVerifyMutex.withPermitOrTry(
      onRun = {
        lastAutoVerifiedSignature = sig
        lastAutoVerifiedAtMs = System.currentTimeMillis()
        testBackendHealthInternal(showBanner = false)
        runBinanceDiagnosticsInternal(requestedEnv = null, showBanner = false)
      }
    )
  }

  private suspend inline fun Mutex.withPermitOrTry(crossinline onRun: suspend () -> Unit) {
    if (tryLock()) {
      try {
        onRun()
      } finally {
        unlock()
      }
    }
  }

  fun testBackendHealth() = viewModelScope.launch {
    _isBusy.value = true
    try {
      testBackendHealthInternal(showBanner = true)
    } finally {
      _isBusy.value = false
    }
  }

  private suspend fun testBackendHealthInternal(showBanner: Boolean) {
    try {
      val cleanUrl = currentBackendUrl()
      val api = NetworkFactory.createBackendApi(cleanUrl) ?: run {
        _workerHealthSummary.value = "Invalid URL. Must start with https:// (e.g. https://nemotrade-ai-worker.<name>.workers.dev)."
        if (showBanner) _actionBanner.value = "Enter a valid HTTPS Cloudflare Worker URL."
        return
      }
      val t0 = System.currentTimeMillis()
      val health = api.getHealth()
      recordWorkerSync(t0, health.serverTimestampMs)
      health.aiProvidersConfigured?.let { cfgMap ->
        _backendHealthConfiguredProviders.value = mapOf(
          AiProviderCatalog.PROVIDER_GROQ to cfgMap.groq,
          AiProviderCatalog.PROVIDER_OPENROUTER to cfgMap.openrouter,
          AiProviderCatalog.PROVIDER_SAMBANOVA to cfgMap.sambaNova,
          AiProviderCatalog.PROVIDER_GEMINI to cfgMap.gemini
        )
      }
      val rttMs = _workerLatencyMs.value ?: 0L
      Log.i("TradingVM", "Worker /health OK (${rttMs}ms): colo=${health.colo}, gemini=${health.geminiConfigured}, tokenSet=${health.workerTokenConfigured}, kv=${health.kvBound}")
      var authOk = false
      val authDiag = try {
        val (b, ac) = authTokens()
        val st = api.getBinanceStatus(b, ac)
        authOk = true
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
        Log.w("TradingVM", "Worker auth probe failed during health check: ${authErr.message}")
        "Auth=FAILED (${formatNetworkThrowable(authErr)})"
      }

      val aiDiag = if (authOk) {
        try {
          val (b, ac) = authTokens()
          val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
          val (prefProvider, effModel, allowFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)
          val aiRes = api.testAiAgent(b, ac, AiTestRequest(prefProvider, effModel, allowFailover))
          val model = aiRes.aiActiveModel?.takeIf { it.isNotBlank() }
            ?: aiRes.resolvedModel.ifBlank { aiRes.modelUsed }
              .ifBlank { effModel.ifBlank { AiProviderCatalog.defaultModelFor(aiRes.providerUsed.ifBlank { prefProvider }) } }
          val providerLabel = aiRes.aiActiveProvider?.takeIf { it.isNotBlank() }
            ?: aiRes.providerUsed.ifBlank { prefProvider }
          val hostLabel = if (providerLabel == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${providerLabel.lowercase()}"
          _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
            requestedProvider = prefProvider,
            requestedModel = effModel,
            providerUsed = providerLabel,
            modelUsed = model,
            ok = aiRes.ok,
            failoverOccurred = aiRes.failoverOccurred,
            latencyMs = aiRes.latencyMs,
            totalTokens = aiRes.tokenUsage?.totalTokens ?: 0,
            errorMessage = if (aiRes.ok) "" else aiRes.message,
            timestampMs = System.currentTimeMillis(),
            attempts = aiRes.attempts
          )
          tradingRepo.updateAiConfig(
            currentUserId,
            aiCfg.copy(
              modelId = model,
              endpointHost = hostLabel,
              connectionStatus = if (aiRes.ok) "CONNECTED" else "ERROR",
              lastLatencyMs = aiRes.latencyMs
            )
          )
          runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
          if (aiRes.ok) {
            "AI=OK ($providerLabel:$model ${aiRes.latencyMs}ms${if (aiRes.failoverOccurred) " failover" else ""})"
          } else {
            "AI=FAIL (${aiRes.message})"
          }
        } catch (aiErr: Exception) {
          Log.w("TradingVM", "Worker AI Gateway probe failed during health check: ${aiErr.message}")
          "AI=FAIL (${formatNetworkThrowable(aiErr)})"
        }
      } else {
        val anyAi = health.geminiConfigured || health.aiProvidersConfigured?.let { it.groq || it.openrouter || it.sambaNova || it.gemini } == true
        if (anyAi) "AI=AuthBlocked" else "AI=NoSecret"
      }

      val coloSuffix = health.colo.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
      val summary = "OK (${health.runtime.ifBlank { health.service }}$coloSuffix • ${rttMs}ms) | KV=${if (health.kvBound) "Bound" else "Off"} | $authDiag | $aiDiag"
      _workerHealthSummary.value = summary
      if (showBanner) {
        _actionBanner.value = when {
          authOk && aiDiag.startsWith("AI=OK") -> "Cloudflare Worker, Auth & AI Gateway OK (${health.model})"
          authOk -> "Worker & Auth OK, $aiDiag"
          else -> "Worker reachable, $authDiag"
        }
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      Log.e("TradingVM", "Worker /health failed: $msg", e)
      _workerHealthSummary.value = "Health check failed: $msg"
      if (showBanner) _actionBanner.value = msg
    }
  }

  fun runBinanceDiagnostics(requestedEnv: String? = null) = viewModelScope.launch {
    _isBusy.value = true
    try {
      runBinanceDiagnosticsInternal(requestedEnv = requestedEnv, showBanner = true)
    } finally {
      _isBusy.value = false
    }
  }

  private suspend fun runBinanceDiagnosticsInternal(requestedEnv: String? = null, showBanner: Boolean = true) {
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data
      val statusObj = (binanceStatusState.value as? UiState.Success)?.data
      val statusEnv = statusObj?.takeIf { it.connected }?.environment
      val localCreds = localCredsOrNull()
      val binEnv = when {
        requestedEnv.equals("MAINNET", ignoreCase = true) -> "MAINNET"
        requestedEnv.equals("TESTNET", ignoreCase = true) -> "TESTNET"
        !localCreds?.environment.isNullOrBlank() -> localCreds.environment
        !statusEnv.isNullOrBlank() -> statusEnv
        cfg?.tradingMode == "LIVE" -> "MAINNET"
        else -> "TESTNET"
      }

      val cleanUrl = currentBackendUrl()
      val api = NetworkFactory.createBackendApi(cleanUrl)
      var workerDiag: BinanceDiagnosticsResponse? = null
      var workerDiagError: Throwable? = null
      var workerAuthPair: Pair<String, String?>? = null

      if (api != null) {
        try {
          val t0 = System.currentTimeMillis()
          val tokens = authTokens()
          workerAuthPair = tokens
          workerDiag = api.runBinanceDiagnostics(tokens.first, tokens.second, binEnv)
          recordWorkerSync(t0)
          Log.i("TradingVM", "Worker diagnostics succeeded (${_workerLatencyMs.value}ms): colo=${workerDiag.cloudflareColo}, summary=${workerDiag.summary}")
        } catch (e: Exception) {
          workerDiagError = e
          Log.e("TradingVM", "Worker /api/binance/diagnostics failed for $cleanUrl: ${formatNetworkThrowable(e)}", e)
        }
      } else {
        Log.w("TradingVM", "Worker URL missing or invalid during diagnostics: '$cleanUrl'")
      }

      val deviceDiag = directBinanceClient.diagnoseConnectivity(binEnv)

      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      workerDiag?.aiProvidersConfigured?.let { cfgMap ->
        _backendHealthConfiguredProviders.value = mapOf(
          AiProviderCatalog.PROVIDER_GROQ to cfgMap.groq,
          AiProviderCatalog.PROVIDER_OPENROUTER to cfgMap.openrouter,
          AiProviderCatalog.PROVIDER_SAMBANOVA to cfgMap.sambaNova,
          AiProviderCatalog.PROVIDER_GEMINI to cfgMap.gemini
        )
      }
      workerDiag?.aiTelemetry?.let { _aiTelemetryState.value = it }
      if (workerDiag != null) {
        val resolvedRuntime = AiGatewayHealthResolver.resolve(
          requestedModeRaw = preferredAiProviderState.value,
          preferredModel = preferredAiModelState.value,
          allowFailover = allowAiFailoverState.value,
          telemetry = workerDiag.aiTelemetry ?: _aiTelemetryState.value,
          providersTest = _aiProvidersTestState.value,
          lastExecution = _lastAiGatewayExecution.value,
          configuredFallbackMap = _backendHealthConfiguredProviders.value
        )
        val diagGatewayOk = workerDiag.aiGatewayOk ?: resolvedRuntime.gatewayOk
        val activeProv = workerDiag.aiActiveProvider?.takeIf { it.isNotBlank() } ?: resolvedRuntime.activeProvider
        val activeMod = workerDiag.aiActiveModel?.takeIf { it.isNotBlank() }
          ?: resolvedRuntime.activeModel.ifBlank { AiProviderCatalog.defaultModelFor(activeProv) }
        val activeLatency = workerDiag.aiTelemetry?.providers?.get(activeProv)?.lastLatencyMs?.takeIf { it > 0L }
          ?: workerDiag.geminiLatencyMs?.takeIf { it > 0L }
          ?: aiCfg.lastLatencyMs
        val hostLabel = if (activeProv == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${activeProv.lowercase()}"
        val failoverHappened = workerDiag.aiGatewayStatus == "FAILOVER_ACTIVE" ||
          (AiProviderCatalog.normalizeMode(workerDiag.aiGatewayMode) != AiProviderCatalog.MODE_AUTO &&
            AiProviderCatalog.normalizeMode(workerDiag.aiGatewayMode) != activeProv)
        _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
          requestedProvider = preferredAiProviderState.value,
          requestedModel = preferredAiModelState.value,
          providerUsed = activeProv,
          modelUsed = activeMod,
          ok = diagGatewayOk,
          failoverOccurred = failoverHappened,
          latencyMs = activeLatency,
          totalTokens = resolvedRuntime.totalTokensUsed,
          errorMessage = if (diagGatewayOk) "" else (workerDiag.aiSwitchReason ?: resolvedRuntime.switchReason),
          timestampMs = System.currentTimeMillis(),
          attempts = _lastAiGatewayExecution.value?.attempts.orEmpty()
        )
        tradingRepo.updateAiConfig(
          currentUserId,
          aiCfg.copy(
            modelId = activeMod,
            endpointHost = hostLabel,
            connectionStatus = if (diagGatewayOk) "CONNECTED" else "ERROR",
            lastLatencyMs = activeLatency
          )
        )
      }

      val synthesizedChecks: List<DiagnosticCheckDto> = if (workerDiag != null && workerDiag.checks.isNotEmpty()) {
        workerDiag.checks.map { chk ->
          when (chk.key) {
            "MARKET_DATA_CONNECTED" -> if (!chk.ok && deviceDiag.tradingReachable) {
              chk.copy(
                ok = true,
                status = "WARN",
                message = "${chk.message} | Device Direct -> Binance $binEnv REACHABLE.",
                recommendedAction = "Device supplies live candles & snapshots automatically to Worker Gemini AI."
              )
            } else chk
            "BINANCE_AUTHENTICATED", "FUTURES_PERMISSION_ENABLED", "ACCOUNT_BALANCE_SYNCED", "ORDER_EXECUTION_READY" -> {
              if (!chk.ok && localCreds != null && _futuresAccount.value != null) {
                chk.copy(
                  ok = true,
                  status = "WARN",
                  message = "Worker blocked (HTTP ${chk.httpStatus}), but Device Keystore direct $binEnv link is VERIFIED.",
                  recommendedAction = "Direct device fallback is active for balances, orders, SL/TP brackets, and Keep Tracking."
                )
              } else chk
            }
            else -> chk
          }
        }
      } else {
        // Worker diagnostics endpoint failed or Worker URL is unset — probe /health & /api/v1/ai/test-connection
        // so we can surface exact root causes rather than a generic unreachable error.
        val healthProbe = if (api != null) runCatching { api.getHealth() } else null
        val healthOk = healthProbe?.getOrNull()
        val healthErr = healthProbe?.exceptionOrNull()

        val diagHttpCode = (workerDiagError as? retrofit2.HttpException)?.code() ?: 0
        val workerErrText = workerDiagError?.let { formatNetworkThrowable(it) }.orEmpty()

        val cfStatus: String
        val cfMessage: String
        val cfAction: String
        val cfHttp: Int

        when {
          cleanUrl.isBlank() -> {
            cfStatus = "FAIL"
            cfHttp = 0
            cfMessage = "Cloudflare Worker URL is empty in App Settings."
            cfAction = "Open App Settings and save your HTTPS Worker URL (e.g. https://nemotrade-ai-worker.<name>.workers.dev)."
          }
          api == null -> {
            cfStatus = "FAIL"
            cfHttp = 0
            cfMessage = "Invalid Cloudflare Worker URL: '$cleanUrl'."
            cfAction = "Ensure Worker URL starts with https:// in App Settings."
          }
          healthOk == null -> {
            cfStatus = "FAIL"
            cfHttp = (healthErr as? retrofit2.HttpException)?.code() ?: 0
            val causeStr = healthErr?.let { formatNetworkThrowable(it) } ?: workerErrText
            cfMessage = "Worker unreachable at $cleanUrl: $causeStr"
            cfAction = "Verify Worker URL spelling, internet/VPN connectivity, and Cloudflare deployment."
          }
          workerAuthPair == null -> {
            cfStatus = "FAIL"
            cfHttp = 401
            cfMessage = "Worker /health OK (${healthOk.colo.ifBlank { "EDGE" }}), but Android auth missing: $workerErrText"
            cfAction = "Set Worker Access Token in App Settings matching Cloudflare WORKER_ACCESS_TOKEN secret."
          }
          diagHttpCode == 401 || diagHttpCode == 403 -> {
            cfStatus = "FAIL"
            cfHttp = diagHttpCode
            cfMessage = "Worker reachable (${healthOk.colo.ifBlank { "EDGE" }}), auth rejected: $workerErrText"
            cfAction = "Update Worker Access Token in App Settings to match Cloudflare WORKER_ACCESS_TOKEN secret."
          }
          diagHttpCode == 404 -> {
            cfStatus = "FAIL"
            cfHttp = 404
            cfMessage = "Worker reachable (${healthOk.colo.ifBlank { "EDGE" }}), but /api/binance/diagnostics returned HTTP 404 (outdated Worker deployment)."
            cfAction = "Redeploy backend/src/worker.ts via 'npx wrangler deploy' in backend/."
          }
          else -> {
            cfStatus = "FAIL"
            cfHttp = diagHttpCode
            cfMessage = "Worker /health OK (${healthOk.colo.ifBlank { "EDGE" }}), diagnostics failed: $workerErrText"
            cfAction = "Check Cloudflare Worker logs or redeploy latest Worker build."
          }
        }

        // Real AI Gateway probe fallback when Worker /health succeeded & auth exists, or Firebase AI Logic is available
        var geminiOk = AutonomousAiAgent.isFirebaseAiAvailable()
        var geminiStatus = if (geminiOk) "PASS" else "FAIL"
        var geminiHttp = if (geminiOk) 200 else 0
        var geminiComponent = "AI_GATEWAY_ENGINE"
        var geminiMsg = ""
        var geminiAction = "Test AI in AI Agent Config."
        val (diagPrefProvider, diagEffModel, diagFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)

        if (api != null && workerAuthPair != null && healthOk != null &&
          (diagPrefProvider != AiProviderCatalog.PROVIDER_GEMINI || !geminiOk)
        ) {
          val aiAttempt = runCatching {
            api.testAiAgent(
              workerAuthPair.first,
              workerAuthPair.second,
              AiTestRequest(diagPrefProvider, diagEffModel, diagFailover)
            )
          }
          val aiRes = aiAttempt.getOrNull()
          val aiErr = aiAttempt.exceptionOrNull()
          if (aiRes != null && aiRes.ok) {
            val model = aiRes.resolvedModel.ifBlank { aiRes.modelUsed }.ifBlank { diagEffModel.ifBlank { AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId) } }
            val provUsed = aiRes.providerUsed.ifBlank { diagPrefProvider }
            val hostLabel = if (provUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${provUsed.lowercase()}"
            tradingRepo.updateAiConfig(
              currentUserId,
              aiCfg.copy(
                modelId = model,
                endpointHost = hostLabel,
                connectionStatus = "CONNECTED",
                lastLatencyMs = aiRes.latencyMs
              )
            )
            geminiOk = true
            geminiStatus = "PASS"
            geminiHttp = 200
            geminiComponent = aiRes.component ?: "AI_GATEWAY_ENGINE"
            geminiMsg = aiRes.message.ifBlank { "Connected to $provUsed ($model, ${aiRes.latencyMs}ms)" }
            geminiAction = "Ready"
          } else {
            geminiOk = false
            geminiStatus = "FAIL"
            geminiHttp = aiRes?.httpStatus ?: (aiErr as? retrofit2.HttpException)?.code() ?: 502
            geminiComponent = aiRes?.component ?: "AI_GATEWAY_ERROR"
            geminiMsg = aiRes?.message?.takeIf { it.isNotBlank() }
              ?: aiErr?.let { formatNetworkThrowable(it) }
              ?: "AI Gateway connectivity failed."
            geminiAction = "Verify GROQ_API_KEY, OPENROUTER_API_KEY, SAMBANOVA_API_KEY, or GEMINI_API_KEY in Cloudflare Worker Secrets."
            tradingRepo.updateAiConfig(currentUserId, aiCfg.copy(connectionStatus = "ERROR"))
          }
        } else if (geminiOk) {
          val fbRes = runCatching { aiAgent.verifyConnectivity(aiCfg.modelId) }.getOrNull()
          geminiOk = fbRes?.ok == true
          geminiStatus = if (geminiOk) "PASS" else "FAIL"
          geminiHttp = if (geminiOk) 200 else 502
          geminiComponent = "GEMINI_AI_ENGINE"
          geminiMsg = fbRes?.message ?: "Firebase AI Logic check failed."
          geminiAction = if (geminiOk) "Ready" else "Verify Firebase AI Logic setup or Worker AI secrets."
        } else {
          geminiOk = aiCfg.connectionStatus == "CONNECTED"
          geminiStatus = if (geminiOk) "PASS" else "WARN"
          geminiMsg = when {
            geminiOk -> "Gemini AI previously verified (${aiCfg.modelId})."
            cfStatus == "FAIL" -> "Waiting for Cloudflare Worker connection: $cfMessage"
            else -> "Configure Worker URL + Token + GEMINI_API_KEY secret."
          }
          geminiAction = cfAction
        }

        val hasDeviceAuth = localCreds != null && (_futuresAccount.value != null || statusObj?.connected == true)
        val availBal = _futuresAccount.value?.availableBalance ?: realBinanceFreeUsdt.value
        val openPositions = _futuresAccount.value?.positions.orEmpty()
        val hasOpenOrders = if (hasDeviceAuth && openPositions.isNotEmpty() && localCreds != null) {
          runCatching { directBinanceClient.getOpenOrders(localCreds.apiKey, localCreds.apiSecret, localCreds.environment) }.getOrDefault(emptyList())
        } else emptyList()
        val slOk = hasOpenOrders.any { it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true) }
        val tpOk = hasOpenOrders.any { it.type.contains("TAKE_PROFIT", true) }
        listOf(
          DiagnosticCheckDto("GEMINI_CONNECTED", "GEMINI_CONNECTED", geminiOk, geminiStatus, geminiComponent, geminiHttp, null, geminiMsg, geminiAction),
          DiagnosticCheckDto("CLOUDFLARE_CONNECTED", "CLOUDFLARE_CONNECTED", false, cfStatus, "CLOUDFLARE_WORKER", cfHttp, null, cfMessage, cfAction),
          DiagnosticCheckDto("BINANCE_AUTHENTICATED", "BINANCE_AUTHENTICATED", hasDeviceAuth, if (hasDeviceAuth) "PASS" else "FAIL", "BINANCE_AUTH", if (hasDeviceAuth) 200 else 0, null, if (hasDeviceAuth) "Authenticated via Device Keystore ($binEnv)." else "No verified Binance session.", "Save API Key & Secret in Binance Connection."),
          DiagnosticCheckDto("FUTURES_PERMISSION_ENABLED", "FUTURES_PERMISSION_ENABLED", hasDeviceAuth, if (hasDeviceAuth) "PASS" else "FAIL", "BINANCE_FUTURES_PERMISSIONS", if (hasDeviceAuth) 200 else 0, null, if (hasDeviceAuth) "USD-M Futures verified on device." else "Pending Binance verification.", "Enable Futures permission and disable withdrawals."),
          DiagnosticCheckDto("ACCOUNT_BALANCE_SYNCED", "ACCOUNT_BALANCE_SYNCED", _futuresAccount.value != null, if (_futuresAccount.value != null) "PASS" else "WARN", "BINANCE_FUTURES_ACCOUNT", if (_futuresAccount.value != null) 200 else 0, null, "Available Futures margin: $${"%.4f".format(availBal)} USDT.", "Tap Sync Futures Balances."),
          DiagnosticCheckDto("MARKET_DATA_CONNECTED", "MARKET_DATA_CONNECTED", deviceDiag.tradingReachable, if (deviceDiag.tradingReachable) "PASS" else "FAIL", "BINANCE_MARKET_DATA", deviceDiag.hosts.firstOrNull()?.httpStatus ?: 0, null, if (deviceDiag.tradingReachable) "Device -> Binance $binEnv public endpoints OK." else "Device cannot reach Binance market endpoints.", "Check internet/VPN connectivity."),
          DiagnosticCheckDto("ORDER_EXECUTION_READY", "ORDER_EXECUTION_READY", hasDeviceAuth && deviceDiag.tradingReachable, if (hasDeviceAuth && deviceDiag.tradingReachable) "PASS" else "FAIL", "BINANCE_ORDER_ENGINE", if (hasDeviceAuth) 200 else 0, null, if (hasDeviceAuth) "Direct 12-step Futures order verifier ready." else "Connect API key first.", "Ready when Binance is authenticated."),
          DiagnosticCheckDto("STOP_LOSS_VERIFIED", "STOP_LOSS_VERIFIED", slOk, if (slOk) "PASS" else "WARN", "BINANCE_BRACKET_SL", if (slOk) 200 else 0, null, if (slOk) "STOP_MARKET verified in openOrders." else "Verified automatically on next order with SL.", "Place order with Stop Loss."),
          DiagnosticCheckDto("TAKE_PROFIT_VERIFIED", "TAKE_PROFIT_VERIFIED", tpOk, if (tpOk) "PASS" else "WARN", "BINANCE_BRACKET_TP", if (tpOk) 200 else 0, null, if (tpOk) "TAKE_PROFIT_MARKET verified in openOrders." else "Verified automatically on next order with TP.", "Place order with Take Profit."),
          DiagnosticCheckDto("KEEP_TRACKING_ACTIVE", "KEEP_TRACKING_ACTIVE", keepTrackingEnabledState.value, if (keepTrackingEnabledState.value) "PASS" else "WARN", "KEEP_TRACKING_ENGINE", 200, null, if (keepTrackingEnabledState.value) "Device Keep Tracking loop active." else "Keep Tracking is paused.", "Toggle KEEP TRACKING on Home or Risk.")
        )
      }

      val merged = if (workerDiag != null) {
        workerDiag.copy(
          tradingReachable = workerDiag.tradingReachable || deviceDiag.tradingReachable,
          overallReady = synthesizedChecks.count { it.status == "FAIL" && it.key in setOf("GEMINI_CONNECTED", "BINANCE_AUTHENTICATED", "CLOUDFLARE_CONNECTED") } == 0,
          summary = "${synthesizedChecks.count { it.status == "PASS" }}/10 PASS • ${synthesizedChecks.count { it.status == "WARN" }} WARN",
          checks = synthesizedChecks,
          hosts = workerDiag.hosts + deviceDiag.hosts
        )
      } else {
        deviceDiag.copy(
          overallReady = synthesizedChecks.count { it.status == "FAIL" } == 0,
          summary = "${synthesizedChecks.count { it.status == "PASS" }}/10 PASS (Device Probe)",
          checks = synthesizedChecks
        )
      }
      _binanceDiagnostics.value = merged
      val cfCheck = synthesizedChecks.find { it.key == "CLOUDFLARE_CONNECTED" }
      val gemCheck = synthesizedChecks.find { it.key == "GEMINI_CONNECTED" }
      if (workerDiag != null && cfCheck != null) {
        _workerHealthSummary.value = "${cfCheck.status}: ${cfCheck.message} | Gemini=${gemCheck?.status ?: "?"}"
      }
      if (showBanner) {
        _actionBanner.value = when {
          workerDiag == null && cfCheck != null ->
            "Cloudflare ${cfCheck.status}: ${cfCheck.message}"
          workerDiag?.tradingReachable == true ->
            "Worker (${workerDiag.cloudflareColo}) & Device: ${merged.summary}"
          deviceDiag.tradingReachable && workerDiag != null ->
            "Worker (${workerDiag.cloudflareColo}) Edge-blocked, Device Direct READY (${merged.summary})."
          else ->
            "Diagnostics (${workerDiag?.cloudflareColo ?: "DEVICE"}): ${merged.summary}"
        }
      }
    } catch (e: Exception) {
      val errMsg = formatNetworkThrowable(e)
      Log.e("TradingVM", "runBinanceDiagnosticsInternal crashed: $errMsg", e)
      if (showBanner) _actionBanner.value = errMsg
    }
  }
  fun setLiveModeUnlocked(unlocked: Boolean) = viewModelScope.launch {
    tradingRepo.updateUserSettings(currentUserId, liveModeUnlocked = unlocked)
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val nextCfg = if (!unlocked && cfg.tradingMode == "LIVE") {
      cfg.copy(tradingMode = "PAPER").also { tradingRepo.updateTradingConfig(currentUserId, it) }
    } else cfg
    syncEngineConfigToWorker(cfgOverride = nextCfg, liveUnlockedOverride = unlocked)
    _actionBanner.value = if (unlocked) "Live Autonomous mode unlocked." else "Live mode locked safely."
  }
  fun updateTradingConfig(updated: TradingConfig) = viewModelScope.launch {
    val profile = (profileState.value as? UiState.Success)?.data
    if (updated.tradingMode == "LIVE" && profile?.liveModeUnlocked != true) { _actionBanner.value = "Unlock Live Mode in Capital Management first."; return@launch }
    val futuresCfg = updated.copy(
      marketCategory = "FUTURES",
      futuresLeverage = if (updated.noLeverageMode) 1L else updated.futuresLeverage.coerceIn(1L, 20L)
    )
    tradingRepo.updateTradingConfig(currentUserId, futuresCfg).onSuccess {
      syncEngineConfigToWorker(cfgOverride = futuresCfg)
      refreshEligibilityInternal()
      _actionBanner.value = if (futuresCfg.noLeverageMode) {
        "USD-M Futures settings saved (No Leverage Mode: 1x locked)."
      } else {
        "USD-M Futures trading & risk settings saved."
      }
    }.onFailure { _actionBanner.value = formatNetworkThrowable(it) }
  }

  fun setNoLeverageMode(enabled: Boolean) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val nextLev = if (enabled) 1L else cfg.futuresLeverage.coerceIn(1L, 20L)
      val nextCfg = cfg.copy(
        marketCategory = "FUTURES",
        noLeverageMode = enabled,
        futuresLeverage = nextLev
      )
      tradingRepo.updateTradingConfig(currentUserId, nextCfg).onSuccess {
        syncEngineConfigToWorker(cfgOverride = nextCfg)
        if (enabled && cfg.tradingMode != "PAPER") {
          val targetSym = _selectedSymbol.value.takeIf { it.isNotBlank() } ?: cfg.watchlistPairs.firstOrNull().orEmpty()
          val api = NetworkFactory.createBackendApi(currentBackendUrl())
          val localCreds = localCredsOrNull()
          val connected = ((binanceStatusState.value as? UiState.Success)?.data?.connected == true) || localCreds != null
          if (connected && targetSym.isNotBlank()) {
            runCatching {
              if (api != null) {
                val (b, ac) = authTokens()
                api.setBinanceFuturesLeverage(
                  b,
                  ac,
                  SetFuturesLeverageRequest(
                    symbol = targetSym,
                    leverage = 1,
                    marginType = cfg.futuresMarginType,
                    noLeverageMode = true
                  )
                )
              } else if (localCreds != null) {
                directBinanceClient.setLeverageAndMargin(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, targetSym, 1, cfg.futuresMarginType)
              }
            }
          }
        }
        refreshEligibilityInternal()
        _actionBanner.value = if (enabled) {
          "No Leverage Mode (1x) enabled — leverage locked to 1x with no automatic increases."
        } else {
          "No Leverage Mode disabled (${nextLev}x configured)."
        }
      }.onFailure { _actionBanner.value = formatNetworkThrowable(it) }
    } finally {
      _isBusy.value = false
    }
  }
  fun updateWatchlistPairs(pairs: List<String>) {
    val clean = pairs.map { it.trim().uppercase() }.filter { Regex("^[A-Z0-9]{5,16}$").matches(it) }.distinct().take(15)
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val nextCfg = cfg.copy(watchlistPairs = clean)
    viewModelScope.launch {
      tradingRepo.updateTradingConfig(currentUserId, nextCfg).onSuccess {
        if (clean.isNotEmpty() && _selectedSymbol.value !in clean) {
          selectSymbolAndInterval(clean.first(), _selectedInterval.value)
        }
        syncEngineConfigToWorker(cfgOverride = nextCfg)
        if (clean.isNotEmpty()) {
          marketRepo.refreshTickers(clean, cfg.tradingMode == "TESTNET") {
            backendFallbackPair() ?: throw IllegalStateException("No proxy URL")
          }
        }
        refreshEligibilityInternal()
        _actionBanner.value = if (clean.isEmpty()) {
          "Watchlist cleared. Star at least one USD-M Futures pair in Favorites."
        } else {
          "Watchlist updated: ${clean.joinToString(", ")}."
        }
        val running = (engineState.value as? UiState.Success)?.data?.status == "RUNNING"
        if (running && !isStartingEngine && !analysisCycleMutex.isLocked) {
          activeCycleJob?.cancel()
          activeCycleJob = viewModelScope.launch {
            runAnalysisCycleInternal(showBanner = false, overrideStatus = "RUNNING")
          }
        }
      }
    }
  }
  fun toggleFavoritePair(symbol: String) {
    val cleanSym = symbol.trim().uppercase()
    if (!Regex("^[A-Z0-9]{5,16}$").matches(cleanSym)) return
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val current = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct()
    val updated = if (cleanSym in current) current - cleanSym else (current + cleanSym).distinct().take(15)
    updateWatchlistPairs(updated)
  }
  fun updateAiConfig(updated: AiConfig) = viewModelScope.launch {
    val activeProvider = AiProviderCatalog.normalizeMode(preferredAiProviderState.value)
    val cleanModel = if (activeProvider == AiProviderCatalog.PROVIDER_GEMINI) {
      AutonomousAiAgent.sanitizeSupportedModel(updated.modelId)
    } else {
      updated.modelId.trim()
    }
    val host = if (activeProvider == AiProviderCatalog.PROVIDER_GEMINI && AutonomousAiAgent.isFirebaseAiAvailable() && currentBackendUrl().isBlank()) {
      "firebase-ai-logic"
    } else {
      "worker:${activeProvider.lowercase()}"
    }
    tradingRepo.updateAiConfig(currentUserId, updated.copy(modelId = cleanModel.ifBlank { AiProviderCatalog.defaultModelFor(activeProvider) }, endpointHost = host)).onSuccess {
      syncEngineConfigToWorker()
      _actionBanner.value = "AI Agent configuration saved ($activeProvider${if (cleanModel.isNotBlank()) " • $cleanModel" else ""})."
    }
  }

  fun saveAiGatewayConfig(
    provider: String,
    model: String,
    allowFailover: Boolean,
    updated: AiConfig
  ) = viewModelScope.launch {
    val normProvider = AiProviderCatalog.normalizeMode(provider)
    val cleanModel = when {
      model.trim().isBlank() -> ""
      normProvider == AiProviderCatalog.PROVIDER_GEMINI -> AutonomousAiAgent.sanitizeSupportedModel(model)
      else -> model.trim()
    }
    prefsStore.setPreferredAiGateway(normProvider, cleanModel, allowFailover)
    val displayModel = cleanModel.ifBlank { AiProviderCatalog.defaultModelFor(normProvider) }
    val hostLabel = if (normProvider == AiProviderCatalog.PROVIDER_GEMINI && AutonomousAiAgent.isFirebaseAiAvailable() && currentBackendUrl().isBlank()) {
      "firebase-ai-logic"
    } else {
      "worker:${normProvider.lowercase()}"
    }
    _lastAiGatewayExecution.value = null
    tradingRepo.updateAiConfig(
      currentUserId,
      updated.copy(
        modelId = displayModel,
        endpointHost = hostLabel,
        connectionStatus = "SYNCING"
      )
    ).onSuccess {
      syncEngineConfigToWorker()
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null) {
        val verified = runCatching {
          val (b, ac) = authTokens()
          val wRes = api.testAiAgent(b, ac, AiTestRequest(normProvider, cleanModel, allowFailover))
          val activeProv = wRes.aiActiveProvider?.takeIf { it.isNotBlank() }
            ?: wRes.providerUsed.ifBlank { normProvider }
          val activeMod = wRes.aiActiveModel?.takeIf { it.isNotBlank() }
            ?: wRes.resolvedModel.ifBlank { wRes.modelUsed }.ifBlank { displayModel }
          val resolvedHost = if (activeProv == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${activeProv.lowercase()}"
          _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
            requestedProvider = normProvider,
            requestedModel = cleanModel,
            providerUsed = activeProv,
            modelUsed = activeMod,
            ok = wRes.ok,
            failoverOccurred = wRes.failoverOccurred,
            latencyMs = wRes.latencyMs,
            totalTokens = wRes.tokenUsage?.totalTokens ?: 0,
            errorMessage = if (wRes.ok) "" else wRes.message,
            timestampMs = System.currentTimeMillis(),
            attempts = wRes.attempts
          )
          runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
          tradingRepo.updateAiConfig(
            currentUserId,
            updated.copy(
              modelId = activeMod,
              endpointHost = resolvedHost,
              connectionStatus = if (wRes.ok) "CONNECTED" else "ERROR",
              lastLatencyMs = wRes.latencyMs
            )
          )
          Pair(activeProv, activeMod) to wRes.ok
        }.getOrNull()
        if (verified != null) {
          val (pair, isOk) = verified
          _actionBanner.value = if (isOk) {
            "AI Gateway active: ${pair.first} (${pair.second}) • Failover=${if (allowFailover) "ON" else "OFF"}."
          } else {
            "AI Gateway saved ($normProvider), live check failed — see Provider Matrix."
          }
          return@onSuccess
        }
      }
      _actionBanner.value = "AI Gateway saved: $normProvider ($displayModel) • Failover=${if (allowFailover) "ON" else "OFF"}."
    }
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
      val nextCfg = cfg.copy(allocatedCapitalUsdt = freeUsdt, marketCategory = "FUTURES")
      tradingRepo.updateTradingConfig(currentUserId, nextCfg).onSuccess {
        syncEngineConfigToWorker(cfgOverride = nextCfg)
        _actionBanner.value = "Synced bot capital limit to ${"%.2f".format(freeUsdt)} USDT USD-M Futures margin."
      }
    } finally {
      _isBusy.value = false
    }
  }
  fun resetAllocatedCapitalToZero() = viewModelScope.launch {
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val nextCfg = cfg.copy(allocatedCapitalUsdt = 0.0, marketCategory = "FUTURES")
    tradingRepo.updateTradingConfig(currentUserId, nextCfg).onSuccess {
      syncEngineConfigToWorker(cfgOverride = nextCfg)
      _actionBanner.value = "Capital allocation cleared to $0.00 USDT."
    }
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
        val localCreds = localCredsOrNull()
        val hasExecutionPath = (api != null) || (localCreds != null)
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
          hasCloudBackend = hasExecutionPath,
          leverage = leverage,
          marginType = marginType,
          reduceOnly = reduceOnly,
          executeBackendFuturesOrder = if (!hasExecutionPath) null else { sym, s, typ, notional, lmt, stp, slIn, tpIn, lev, mgn, red ->
            runCatching {
              if (cfg.tradingMode == "LIVE" && prof?.liveModeUnlocked != true) {
                throw IllegalStateException("Unlock Live Mode in Capital Management before placing Live orders.")
              }
              val mappedType = if (typ == "STOP_LIMIT") "STOP" else typ
              val effLev = if (cfg.noLeverageMode) 1 else lev.coerceIn(1, 20)
              val req = BinanceSpotOrderRequest(
                symbol = sym,
                side = s,
                type = mappedType,
                notionalUsdt = notional,
                price = lmt.takeIf { it > 0.0 },
                stopPrice = stp.takeIf { it > 0.0 },
                stopLoss = slIn.takeIf { it > 0.0 && !red },
                takeProfit = tpIn.takeIf { it > 0.0 && !red },
                marketCategory = "FUTURES",
                leverage = effLev,
                marginType = mgn,
                reduceOnly = red,
                noLeverageMode = cfg.noLeverageMode
              )
              val res = executeFuturesOrderWithFallback(api, req)
              fetchBalancesInternal(false)
              val ord = res.order
              val bracketNote = buildString {
                if (ord.stopLossVerified || !ord.stopLossOrderId.isNullOrBlank()) append(" +SL")
                if (ord.takeProfitVerified || !ord.takeProfitOrderId.isNullOrBlank()) append(" +TP")
                if (!ord.bracketWarning.isNullOrBlank()) append(" (${ord.bracketWarning})")
              }
              emitLiveEvent(
                "EXECUTED",
                "Manual ${res.environment} ${ord.side} ${ord.symbol} (${effLev}x)",
                "Qty ${ord.executedQty} @ ${formatCryptoPrice(ord.avgFillPrice)}$bracketNote",
                ord.symbol,
                true
              )
              "${res.environment} FUTURES ${ord.side} ${ord.symbol} ${ord.status} (ID ${ord.orderId} • ${effLev}x)$bracketNote"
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
    if (position.mode != "PAPER") { _actionBanner.value = "Use Portfolio Live Close or STOP AI to close ${position.mode} orders."; return@launch }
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
        orderCoordinator.notifyTradeClosed(
          position = position,
          exitPrice = exitPrice,
          netPnlUsdt = pnl,
          closingReason = "Manual Position Close"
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
      val exitSide = if (pos.positionSide.equals("SHORT", ignoreCase = true) || pos.positionAmt < 0.0) "BUY" else "SELL"
      val res = executeFuturesOrderWithFallback(
        api,
        BinanceSpotOrderRequest(
          symbol = pos.symbol,
          side = exitSide,
          type = "MARKET",
          quantity = abs(pos.positionAmt),
          marketCategory = "FUTURES",
          leverage = pos.leverage,
          marginType = pos.marginType,
          reduceOnly = true
        )
      )
      val liveKey = "${pos.symbol}_${pos.positionSide}"
      val tracked = trackedLivePositions.remove(liveKey)
      recentlyClosedLiveKeys[liveKey] = System.currentTimeMillis()
      val qty = abs(pos.positionAmt)
      val exitPx = res.order.avgFillPrice.takeIf { it > 0.0 }
        ?: pos.markPrice.takeIf { it > 0.0 }
        ?: tickersState.value.find { it.symbol == pos.symbol }?.lastPrice
        ?: pos.entryPrice
      val isShort = pos.positionSide.equals("SHORT", ignoreCase = true) || pos.positionAmt < 0.0
      val grossPnl = if (pos.entryPrice > 0.0 && exitPx > 0.0) {
        if (isShort) (pos.entryPrice - exitPx) * qty else (exitPx - pos.entryPrice) * qty
      } else pos.unrealizedProfit
      val estFees = res.order.commissionTotal.takeIf { it > 0.0 } ?: ((pos.entryPrice + exitPx) * qty * 0.0004)
      val netPnl = grossPnl - estFees
      val margin = pos.isolatedMargin.takeIf { it > 0.0 } ?: (abs(pos.notional) / pos.leverage.coerceAtLeast(1))
      val roePct = if (margin > 0.0) (netPnl / margin) * 100.0 else pos.roePct
      val openedMs = tracked?.openedAtMs ?: System.currentTimeMillis()
      val closeMode = res.environment.ifBlank { cfg.tradingMode }.let { if (it in listOf("LIVE", "TESTNET", "PAPER")) it else "TESTNET" }
      tradingRepo.recordVerifiedClosedTrade(
        currentUserId,
        TradeRecord(
          userId = currentUserId,
          symbol = pos.symbol,
          side = exitSide,
          mode = closeMode,
          marketCategory = "FUTURES",
          positionSide = pos.positionSide,
          leverage = pos.leverage.toLong().coerceAtLeast(1L),
          orderType = "MARKET",
          quantity = qty.takeIf { it > 0.0 } ?: 0.0001,
          price = exitPx.takeIf { it > 0.0 } ?: 1.0,
          notionalUsdt = (qty * exitPx).takeIf { it > 0.0 } ?: 5.0,
          feeUsdt = estFees.coerceAtLeast(0.0),
          realizedPnlUsdt = netPnl,
          binanceOrderId = res.order.orderId.ifBlank { "CLOSE-${pos.symbol}-${System.currentTimeMillis()}" },
          decisionId = "risk_exit",
          status = "FILLED"
        )
      )
      orderCoordinator.notifyTradeCloseSummary(
        TradeCloseSummary(
          symbol = pos.symbol,
          positionSide = pos.positionSide,
          leverage = pos.leverage.coerceAtLeast(1),
          mode = closeMode,
          entryPrice = pos.entryPrice,
          exitPrice = exitPx,
          quantity = qty,
          netPnlUsdt = netPnl,
          roePct = roePct,
          totalFeesUsdt = estFees,
          durationMs = (System.currentTimeMillis() - openedMs).coerceAtLeast(1000L),
          closingReason = "Manual Live Futures Close"
        )
      )
      fetchBalancesInternal(false)
      refreshPerformanceInternal()
      _actionBanner.value = "Closed Binance Futures ${pos.symbol} ${pos.positionSide} (${res.order.status})"
    } catch (e: Exception) {
      _actionBanner.value = formatNetworkThrowable(e)
    } finally { _isBusy.value = false }
  }

  fun setFuturesLeverage(symbol: String, leverage: Int, marginType: String) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      if (cfg.noLeverageMode && leverage > 1) {
        _actionBanner.value = "No Leverage Mode (1x) is active — disable No Leverage Mode before setting >1x."
        return@launch
      }
      val cleanLev = if (cfg.noLeverageMode) 1 else leverage.coerceIn(1, 20)
      val cleanMargin = if (marginType.equals("CROSSED", ignoreCase = true)) "CROSSED" else "ISOLATED"
      val updatedCfg = cfg.copy(futuresLeverage = cleanLev.toLong(), futuresMarginType = cleanMargin)
      tradingRepo.updateTradingConfig(currentUserId, updatedCfg)
      syncEngineConfigToWorker(cfgOverride = updatedCfg)
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val localCreds = localCredsOrNull()
      val connected = ((binanceStatusState.value as? UiState.Success)?.data?.connected == true) || localCreds != null
      if (connected && cfg.tradingMode != "PAPER" && (api != null || localCreds != null)) {
        val levRes = try {
          if (api != null) {
            val (b, ac) = authTokens()
            api.setBinanceFuturesLeverage(
              b,
              ac,
              SetFuturesLeverageRequest(
                symbol = symbol,
                leverage = cleanLev,
                marginType = cleanMargin,
                noLeverageMode = cfg.noLeverageMode
              )
            )
          } else {
            throw IllegalStateException("No Worker")
          }
        } catch (err: Exception) {
          if (localCreds != null && (api == null || !DirectBinanceFuturesClient.isBinanceCredentialRejection(err))) {
            directBinanceClient.setLeverageAndMargin(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, symbol, cleanLev, cleanMargin)
          } else {
            throw err
          }
        }
        val appliedLev = levRes.leverage.coerceAtLeast(1)
        if ((cfg.noLeverageMode || cleanLev == 1) && appliedLev != 1) {
          throw IllegalStateException("Binance leverage sync mismatch on $symbol: requested 1x but exchange applied ${appliedLev}x.")
        }
        fetchBalancesInternal(false)
        _actionBanner.value = "Binance Futures $symbol synced to ${appliedLev}x (${levRes.marginType})."
      } else {
        refreshEligibilityInternal()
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
      val (prefProvider, effModel, allowFailover) = resolveWorkerAiGatewayPrefs(cfg.modelId)
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null && (prefProvider != AiProviderCatalog.PROVIDER_GEMINI || !AutonomousAiAgent.isFirebaseAiAvailable())) {
        val (b, ac) = authTokens()
        val wRes = api.testAiAgent(b, ac, AiTestRequest(prefProvider, effModel, allowFailover))
        val provUsed = wRes.aiActiveProvider?.takeIf { it.isNotBlank() } ?: wRes.providerUsed.ifBlank { prefProvider }
        val model = wRes.aiActiveModel?.takeIf { it.isNotBlank() }
          ?: wRes.resolvedModel.ifBlank { wRes.modelUsed }.ifBlank { effModel.ifBlank { AiProviderCatalog.defaultModelFor(provUsed) } }
        val hostLabel = if (provUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${provUsed.lowercase()}"
        _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
          requestedProvider = prefProvider,
          requestedModel = effModel,
          providerUsed = provUsed,
          modelUsed = model,
          ok = wRes.ok,
          failoverOccurred = wRes.failoverOccurred,
          latencyMs = wRes.latencyMs,
          totalTokens = wRes.tokenUsage?.totalTokens ?: 0,
          errorMessage = if (wRes.ok) "" else (wRes.aiSwitchReason ?: wRes.message),
          timestampMs = System.currentTimeMillis(),
          attempts = wRes.attempts
        )
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = model,
            endpointHost = hostLabel,
            connectionStatus = if (wRes.ok) "CONNECTED" else "ERROR",
            lastLatencyMs = wRes.latencyMs
          )
        )
        runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
        val failoverTag = if (wRes.failoverOccurred) " [failover from ${wRes.requestedProvider}]" else ""
        val tokTag = wRes.tokenUsage?.takeIf { it.totalTokens > 0 }?.let { " • ${it.totalTokens} tok" }.orEmpty()
        _actionBanner.value = wRes.message.ifBlank {
          "Worker AI ${if (wRes.ok) "active" else "failed"}: $provUsed ($model)$failoverTag$tokTag"
        }
      } else if (AutonomousAiAgent.isFirebaseAiAvailable()) {
        val res = aiAgent.verifyConnectivity(effModel.ifBlank { cfg.modelId })
        val resolvedMod = AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId)
        _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
          requestedProvider = AiProviderCatalog.PROVIDER_GEMINI,
          requestedModel = resolvedMod,
          providerUsed = AiProviderCatalog.PROVIDER_GEMINI,
          modelUsed = resolvedMod,
          ok = res.ok,
          failoverOccurred = false,
          latencyMs = res.latencyMs,
          errorMessage = if (res.ok) "" else res.message,
          timestampMs = System.currentTimeMillis()
        )
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = resolvedMod,
            endpointHost = "firebase-ai-logic",
            connectionStatus = if (res.ok) "CONNECTED" else "ERROR",
            lastLatencyMs = res.latencyMs
          )
        )
        _actionBanner.value = res.message
      } else {
        throw IllegalStateException("Configure Cloudflare Worker URL + Worker Access Token in Settings (with GROQ_API_KEY, OPENROUTER_API_KEY, SAMBANOVA_API_KEY, or GEMINI_API_KEY in Worker Secrets).")
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
        requestedProvider = preferredAiProviderState.value,
        requestedModel = preferredAiModelState.value,
        ok = false,
        errorMessage = msg,
        timestampMs = System.currentTimeMillis()
      )
      tradingRepo.updateAiConfig(currentUserId, cfg.copy(connectionStatus = "ERROR"))
      _actionBanner.value = "AI Agent check failed: $msg"
    } finally { _isBusy.value = false }
  }

  fun testAllAiProvidersIndependently() = viewModelScope.launch {
    _isBusy.value = true
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
        ?: throw IllegalStateException("Set your Cloudflare Worker HTTPS URL & Token in Settings first.")
      val (b, ac) = authTokens()
      val t0 = System.currentTimeMillis()
      val res = api.testAiProviders(b, ac, TestAiProvidersRequest())
      recordWorkerSync(t0)
      _aiProvidersTestState.value = res
      res.telemetry?.let { _aiTelemetryState.value = it }
      val resolved = AiGatewayHealthResolver.resolve(
        requestedModeRaw = preferredAiProviderState.value,
        preferredModel = preferredAiModelState.value,
        allowFailover = allowAiFailoverState.value,
        telemetry = res.telemetry ?: _aiTelemetryState.value,
        providersTest = res,
        lastExecution = null,
        configuredFallbackMap = _backendHealthConfiguredProviders.value
      )
      val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val activeProv = res.aiActiveProvider?.takeIf { it.isNotBlank() } ?: resolved.activeProvider
      val activeMod = res.aiActiveModel?.takeIf { it.isNotBlank() } ?: resolved.activeModel
      val gatewayOk = res.aiGatewayOk ?: resolved.gatewayOk
      val activeRes = res.results.firstOrNull { it.provider == activeProv }
      _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
        requestedProvider = preferredAiProviderState.value,
        requestedModel = preferredAiModelState.value,
        providerUsed = activeProv,
        modelUsed = activeMod,
        ok = gatewayOk,
        failoverOccurred = resolved.gatewayStatus == "FAILOVER_ACTIVE",
        latencyMs = activeRes?.latencyMs ?: resolved.lastLatencyMs,
        totalTokens = resolved.totalTokensUsed,
        errorMessage = if (gatewayOk) "" else (res.aiSwitchReason ?: resolved.switchReason),
        timestampMs = System.currentTimeMillis()
      )
      tradingRepo.updateAiConfig(
        currentUserId,
        cfg.copy(
          modelId = activeMod,
          endpointHost = if (activeProv == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${activeProv.lowercase()}",
          connectionStatus = if (gatewayOk) "CONNECTED" else "ERROR",
          lastLatencyMs = activeRes?.latencyMs ?: cfg.lastLatencyMs
        )
      )
      val summaryMsg = res.aiSwitchReason?.takeIf { it.isNotBlank() }
        ?: "AI Providers: ${res.passedCount}/${res.results.size} PASS (${res.configuredCount} configured)"
      _actionBanner.value = summaryMsg
    } catch (e: Exception) {
      _actionBanner.value = "Provider matrix test failed: ${formatNetworkThrowable(e)}"
    } finally {
      _isBusy.value = false
    }
  }

  fun testSingleAiProvider(provider: String, modelOverride: String? = null) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val norm = AiProviderCatalog.normalizeMode(provider)
      if (norm == AiProviderCatalog.MODE_AUTO) {
        testAllAiProvidersIndependently()
        return@launch
      }
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
        ?: throw IllegalStateException("Set your Cloudflare Worker HTTPS URL & Token in Settings first.")
      val (b, ac) = authTokens()
      val t0 = System.currentTimeMillis()
      val cleanModel = modelOverride?.trim()?.takeIf { it.isNotBlank() }
      val res = api.testAiProviders(b, ac, TestAiProvidersRequest(provider = norm, modelId = cleanModel))
      recordWorkerSync(t0)
      res.telemetry?.let { _aiTelemetryState.value = it }

      val singleResult = res.results.firstOrNull()
      val existing = _aiProvidersTestState.value
      if (singleResult != null) {
        val mergedResults = if (existing == null || existing.results.isEmpty()) {
          listOf(singleResult)
        } else {
          val updatedList = existing.results.map { if (it.provider == singleResult.provider) singleResult else it }
          if (updatedList.any { it.provider == singleResult.provider }) updatedList else updatedList + singleResult
        }
        val mergedTest = res.copy(
          results = mergedResults,
          anyOk = mergedResults.any { it.ok },
          passedCount = mergedResults.count { it.ok },
          configuredCount = mergedResults.count { it.configured }
        )
        _aiProvidersTestState.value = mergedTest
        val resolved = AiGatewayHealthResolver.resolve(
          requestedModeRaw = preferredAiProviderState.value,
          preferredModel = preferredAiModelState.value,
          allowFailover = allowAiFailoverState.value,
          telemetry = res.telemetry ?: _aiTelemetryState.value,
          providersTest = mergedTest,
          lastExecution = null,
          configuredFallbackMap = _backendHealthConfiguredProviders.value
        )
        val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
          requestedProvider = preferredAiProviderState.value,
          requestedModel = preferredAiModelState.value,
          providerUsed = resolved.activeProvider,
          modelUsed = resolved.activeModel,
          ok = resolved.gatewayOk,
          failoverOccurred = resolved.gatewayStatus == "FAILOVER_ACTIVE",
          latencyMs = resolved.lastLatencyMs,
          totalTokens = resolved.totalTokensUsed,
          errorMessage = if (resolved.gatewayOk) "" else resolved.switchReason,
          timestampMs = System.currentTimeMillis()
        )
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = resolved.activeModel,
            endpointHost = if (resolved.activeProvider == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${resolved.activeProvider.lowercase()}",
            connectionStatus = if (resolved.gatewayOk) "CONNECTED" else "ERROR",
            lastLatencyMs = resolved.lastLatencyMs.takeIf { it > 0L } ?: cfg.lastLatencyMs
          )
        )
        _actionBanner.value = if (singleResult.ok) {
          "${singleResult.provider}: PASS (${singleResult.resolvedModel.ifBlank { singleResult.modelRequested }} • ${singleResult.latencyMs}ms)"
        } else {
          "${singleResult.provider} ${singleResult.status}: ${singleResult.error.ifBlank { singleResult.message }}"
        }
      }
    } catch (e: Exception) {
      _actionBanner.value = "Provider test failed ($provider): ${formatNetworkThrowable(e)}"
    } finally {
      _isBusy.value = false
    }
  }

  fun refreshAiTelemetry() = viewModelScope.launch {
    val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: return@launch
    runCatching {
      val (b, ac) = authTokens()
      val t0 = System.currentTimeMillis()
      val tel = api.getAiTelemetry(b, ac)
      recordWorkerSync(t0)
      _aiTelemetryState.value = tel
      val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val activeProv = tel.aiActiveProvider?.takeIf { it.isNotBlank() }
      val activeMod = tel.aiActiveModel?.takeIf { it.isNotBlank() }
      if (tel.aiGatewayOk != null && activeProv != null && activeMod != null) {
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = activeMod,
            endpointHost = if (activeProv == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${activeProv.lowercase()}",
            connectionStatus = if (tel.aiGatewayOk) "CONNECTED" else "ERROR"
          )
        )
      }
    }.onFailure { e ->
      _actionBanner.value = "AI telemetry refresh failed: ${formatNetworkThrowable(e)}"
    }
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
        val ctxLev = if (tradingCfg.noLeverageMode) "1x (No Leverage)" else "${tradingCfg.futuresLeverage}x"
        val ctx = "Mode=${tradingCfg.tradingMode}, Market=USD-M FUTURES ($ctxLev ${tradingCfg.futuresMarginType}), Engine=${engine.status}, Capital=${tradingCfg.allocatedCapitalUsdt}, UsedMargin=${engine.allocatedUsedUsdt}, RealFuturesMargin=$futMargin, Focus=${snap?.symbol ?: selectedSymbol.value}, Price=${snap?.lastPrice ?: 0.0}, RSI=${snap?.rsi14?.let { "%.1f".format(it) } ?: "--"}, ADX=${snap?.adx14?.let { "%.1f".format(it) } ?: "--"}, VWAP=${snap?.vwap?.let { formatCryptoPrice(it) } ?: "--"}, Funding=${funding?.let { "%.4f%%".format(it) } ?: "--"}, Bias=${snap?.trendBias ?: "--"}, Regime=${snap?.setupRegime ?: "--"}"

        val (prefProvider, effModel, allowFailover) = resolveWorkerAiGatewayPrefs(cfg.modelId)
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
        if (api != null && (prefProvider != AiProviderCatalog.PROVIDER_GEMINI || !AutonomousAiAgent.isFirebaseAiAvailable())) {
          val (b, ac) = authTokens()
          val res = api.chatWithAi(
            b,
            ac,
            AiChatRequest(
              question = cleanQ,
              contextSummary = ctx,
              history = prev.takeLast(8).map { AiChatHistoryItemDto(it.isUser, it.text) },
              modelId = effModel,
              preferredProvider = prefProvider,
              allowProviderFailover = allowFailover
            )
          )
          runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
          if (res.text.isNotBlank()) {
            val provUsed = res.providerUsed.ifBlank { prefProvider }
            val resolved = res.resolvedModel.ifBlank { res.modelUsed }.ifBlank { effModel }
            _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
              requestedProvider = res.requestedProvider.ifBlank { prefProvider },
              requestedModel = effModel,
              providerUsed = provUsed,
              modelUsed = resolved,
              ok = true,
              failoverOccurred = res.failoverOccurred,
              latencyMs = res.latencyMs,
              totalTokens = res.tokenUsage?.totalTokens ?: 0,
              errorMessage = "",
              timestampMs = System.currentTimeMillis(),
              attempts = res.attempts
            )
            tradingRepo.updateAiConfig(
              currentUserId,
              cfg.copy(
                modelId = resolved.ifBlank { cfg.modelId },
                endpointHost = if (provUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${provUsed.lowercase()}",
                connectionStatus = "CONNECTED",
                lastLatencyMs = res.latencyMs.takeIf { it > 0L } ?: cfg.lastLatencyMs
              )
            )
            val label = buildString {
              append(provUsed)
              if (resolved.isNotBlank()) append(":$resolved")
              if (res.failoverOccurred) append(" [failover]")
            }
            _chatHistory.value = _chatHistory.value + AgentChatMessage("a-${System.currentTimeMillis()}", false, res.text, label)
            _aiStreamState.value = AiStreamState.Success(label, res.text)
          } else {
            _aiStreamState.value = AiStreamState.Error("Empty response from Worker AI Gateway.")
          }
        } else if (AutonomousAiAgent.isFirebaseAiAvailable()) {
          var lastModel = AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId); var lastText = ""
          aiAgent.streamAnalystQuery(cleanQ, ctx, prev, cfg.modelId).collect { (m, txt) ->
            lastModel = m; lastText = txt; _aiStreamState.value = AiStreamState.Streaming(m, txt)
          }
          if (lastText.isNotBlank()) {
            _chatHistory.value = _chatHistory.value + AgentChatMessage("a-${System.currentTimeMillis()}", false, lastText, "GEMINI:$lastModel")
            _aiStreamState.value = AiStreamState.Success("GEMINI:$lastModel", lastText)
          } else _aiStreamState.value = AiStreamState.Error("Empty response.")
        } else {
          throw IllegalStateException("AI Chat requires Cloudflare Worker URL + Worker Access Token in Settings (with GROQ_API_KEY / OPENROUTER_API_KEY / SAMBANOVA_API_KEY / GEMINI_API_KEY) OR Firebase AI.")
        }
      } catch (e: CancellationException) { throw e } catch (e: Exception) { _aiStreamState.value = AiStreamState.Error(formatNetworkThrowable(e)) }
    }
  }

  private suspend fun executeFuturesOrderWithFallback(
    api: NemotradeBackendApi?,
    req: BinanceSpotOrderRequest
  ): PlaceBinanceOrderResponse {
    val localCreds = localCredsOrNull()
    val isSpot = req.marketCategory.equals("SPOT", ignoreCase = true)
    if (api != null) {
      try {
        val (b, ac) = authTokens()
        return if (isSpot) {
          api.placeBinanceSpotOrder(b, ac, req)
        } else {
          api.placeBinanceOrder(b, ac, req)
        }
      } catch (err: Exception) {
        if (localCreds != null && !DirectBinanceFuturesClient.isBinanceCredentialRejection(err)) {
          return if (isSpot) {
            directBinanceClient.placeSpotOrder(
              localCreds.apiKey, localCreds.apiSecret, localCreds.environment,
              req.symbol, req.side, req.type, req.quantity, null, req.price, req.stopPrice, null
            )
          } else {
            directBinanceClient.placeFuturesOrder(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, req)
          }
        }
        throw err
      }
    }
    if (localCreds != null) {
      return if (isSpot) {
        directBinanceClient.placeSpotOrder(
          localCreds.apiKey, localCreds.apiSecret, localCreds.environment,
          req.symbol, req.side, req.type, req.quantity, null, req.price, req.stopPrice, null
        )
      } else {
        directBinanceClient.placeFuturesOrder(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, req)
      }
    }
    throw IllegalStateException("Connect Binance ${if (isSpot) "Spot" else "Futures"} keys or set Cloudflare Worker URL in Settings.")
  }

  fun connectBinanceFutures(apiKey: String, apiSecret: String, env: String) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cleanKey = apiKey.trim()
      val cleanSecret = apiSecret.trim()
      val normEnv = if (env.equals("MAINNET", ignoreCase = true)) "MAINNET" else "TESTNET"
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      var usedDirectFallback = false
      val res = if (api != null) {
        try {
          val (b, ac) = authTokens()
          api.connectBinance(b, ac, ConnectBinanceRequest(cleanKey, cleanSecret, normEnv))
        } catch (workerErr: Exception) {
          if (!DirectBinanceFuturesClient.isBinanceCredentialRejection(workerErr)) {
            usedDirectFallback = true
            directBinanceClient.verifyAndGetAccount(cleanKey, cleanSecret, normEnv)
          } else {
            throw workerErr
          }
        }
      } else {
        usedDirectFallback = true
        directBinanceClient.verifyAndGetAccount(cleanKey, cleanSecret, normEnv)
      }

      val resolvedEnv = res.environment.ifBlank { normEnv }
      if (secureBinanceVault?.saveCredentials(currentUserId, cleanKey, cleanSecret, resolvedEnv) == true) {
        _hasLocalBinanceCreds.value = true
      }

      _binanceBalances.value = res.balances
      if (res.futuresAccount != null) _futuresAccount.value = res.futuresAccount
      val walletBal = res.futuresAccount?.totalWalletBalance ?: res.balances.sumOf { it.walletBalance }
      val availMargin = res.futuresAccount?.availableBalance ?: (res.balances.find { it.asset.equals("USDT", ignoreCase = true) }?.free ?: 0.0)
      val curCfg = (tradingConfigState.value as? UiState.Success)?.data
      if (curCfg != null && availMargin > 0.0 && curCfg.allocatedCapitalUsdt <= 0.0) {
        tradingRepo.updateTradingConfig(currentUserId, curCfg.copy(allocatedCapitalUsdt = availMargin, marketCategory = "FUTURES"))
      }
      val routeTag = if (usedDirectFallback) "direct device (Edge WAF bypassed)" else "Worker + Keystore"
      val st = BinanceStatus(
        userId = currentUserId,
        connected = res.connected,
        environment = resolvedEnv,
        maskedApiKey = res.maskedApiKey.ifBlank { DirectBinanceFuturesClient.maskApiKey(cleanKey) },
        spotPermissionVerified = res.restrictions?.spotEnabled ?: false,
        futuresPermissionVerified = res.restrictions?.futuresEnabled ?: true,
        withdrawalsDisabledVerified = res.restrictions?.withdrawalsDisabled ?: true,
        walletBalanceUsdt = walletBal,
        availableMarginUsdt = availMargin,
        lastSyncMessage = "USD-M Futures $resolvedEnv verified via $routeTag (${res.maskedApiKey}) • ${"%.2f".format(availMargin)} USDT."
      )
      _workerBinanceStatus.value = st
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(st)
      }
      if (!usedDirectFallback) {
        fetchBalancesInternal(false)
      }
      val modeHint = when {
        resolvedEnv == "MAINNET" && curCfg?.tradingMode == "TESTNET" -> " Unlock & select LIVE on Home to trade real funds."
        resolvedEnv == "TESTNET" && curCfg?.tradingMode == "LIVE" -> " Select TESTNET on Home for Testnet orders."
        else -> ""
      }
      _actionBanner.value = if (usedDirectFallback) {
        "USD-M Futures $resolvedEnv connected directly on device (${"%.2f".format(availMargin)} USDT).$modeHint"
      } else {
        "USD-M Futures $resolvedEnv verified (${res.maskedApiKey}).$modeHint"
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
      _workerBinanceStatus.value = cur.copy(lastSyncMessage = "Connection failed: $msg")
      _actionBanner.value = msg
    } finally { _isBusy.value = false }
  }

  fun syncBinanceBalances() = viewModelScope.launch {
    _isBusy.value = true
    try {
      fetchBalancesInternal(true)
    } finally {
      _isBusy.value = false
    }
  }

  private suspend fun fetchBalancesInternal(showBanner: Boolean) {
    val api = NetworkFactory.createBackendApi(currentBackendUrl())
    val localCreds = localCredsOrNull()
    try {
      var usedDirectFallback = false
      var authPair: Pair<String, String?>? = null
      val res = if (api != null) {
        try {
          val (b, ac) = authTokens()
          authPair = b to ac
          api.getBinanceBalances(b, ac)
        } catch (workerErr: Exception) {
          val canFallback = localCreds != null && !DirectBinanceFuturesClient.isBinanceCredentialRejection(workerErr)
          if (canFallback && localCreds != null) {
            usedDirectFallback = true
            directBinanceClient.getBalancesResponse(localCreds.apiKey, localCreds.apiSecret, localCreds.environment)
          } else if (localCreds == null && DirectBinanceFuturesClient.isWorkerEdgeBlocked(workerErr)) {
            val wafMsg = "Sync blocked by Cloudflare Edge WAF (HTTP 403). Select Futures Mainnet or Testnet below and save your API Key & Secret on device once to bypass Cloudflare."
            val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
            val errStatus = cur.copy(lastSyncMessage = wafMsg)
            _workerBinanceStatus.value = errStatus
            if (LocalPinSession.isLocalUser(currentUserId)) {
              LocalPinTradingStore.updateBinanceStatus(errStatus)
            }
            if (showBanner) {
              _actionBanner.value = wafMsg
            }
            return
          } else {
            throw workerErr
          }
        }
      } else if (localCreds != null) {
        usedDirectFallback = true
        directBinanceClient.getBalancesResponse(localCreds.apiKey, localCreds.apiSecret, localCreds.environment)
      } else {
        val noKeyMsg = "Connect Binance USD-M Futures API keys on device or configure Cloud Backend URL in Settings."
        if (showBanner) _actionBanner.value = noKeyMsg
        return
      }

      _binanceBalances.value = res.balances
      val futAcc = res.futuresAccount ?: runCatching {
        if (!usedDirectFallback && api != null && authPair != null) {
          api.getBinanceFuturesAccount(authPair.first, authPair.second)
        } else if (localCreds != null) {
          directBinanceClient.getFuturesAccount(localCreds.apiKey, localCreds.apiSecret, localCreds.environment)
        } else null
      }.getOrNull()
      if (futAcc != null) {
        _futuresAccount.value = futAcc
        reconcileLivePositionsForNotifications(
          api = if (usedDirectFallback) null else api,
          bearer = authPair?.first,
          appCheck = authPair?.second,
          futAcc = futAcc
        )
      }
      val avail = futAcc?.availableBalance ?: (res.balances.find { it.asset.equals("USDT", ignoreCase = true) }?.free ?: 0.0)
      val wallet = futAcc?.totalWalletBalance ?: res.balances.sumOf { it.walletBalance }
      val curCfg = (tradingConfigState.value as? UiState.Success)?.data
      if (curCfg != null && avail > 0.0 && curCfg.allocatedCapitalUsdt <= 0.0) {
        tradingRepo.updateTradingConfig(currentUserId, curCfg.copy(allocatedCapitalUsdt = avail, marketCategory = "FUTURES"))
      }
      val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
      val resolvedEnv = res.environment.ifBlank { cur.environment.ifBlank { localCreds?.environment ?: "TESTNET" } }
      val viaNote = if (usedDirectFallback) "direct device (Edge WAF bypassed)" else "Worker"
      val updatedStatus = cur.copy(
        connected = true,
        environment = resolvedEnv,
        maskedApiKey = cur.maskedApiKey.ifBlank { localCreds?.let { DirectBinanceFuturesClient.maskApiKey(it.apiKey) }.orEmpty() },
        futuresPermissionVerified = true,
        withdrawalsDisabledVerified = res.restrictions?.withdrawalsDisabled ?: cur.withdrawalsDisabledVerified,
        walletBalanceUsdt = wallet,
        availableMarginUsdt = avail,
        lastSyncMessage = "USD-M Futures $resolvedEnv synced via $viaNote • Avail ${"%.2f".format(avail)} USDT."
      )
      _workerBinanceStatus.value = updatedStatus
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(updatedStatus)
      }
      refreshEligibilityInternal()
      if (showBanner) {
        val count = futAcc?.assets?.size ?: res.balances.size
        val modePrefix = if (usedDirectFallback) "Synced directly on device" else "Synced USD-M Futures"
        _actionBanner.value = "$modePrefix ($count assets, ${"%.2f".format(avail)} USDT available)."
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
      val errStatus = cur.copy(lastSyncMessage = "Sync failed: $msg")
      _workerBinanceStatus.value = errStatus
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(errStatus)
      }
      if (showBanner) _actionBanner.value = msg
    }
  }

  private suspend fun reconcileLivePositionsForNotifications(
    api: NemotradeBackendApi?,
    bearer: String?,
    appCheck: String?,
    futAcc: BinanceFuturesAccountResponse
  ) {
    val now = System.currentTimeMillis()
    recentlyClosedLiveKeys.entries.removeAll { now - it.value > 60_000L }

    val activePositions = futAcc.positions.filter { abs(it.positionAmt) > 0.0 }
    val activeKeys = mutableSetOf<String>()

    for (pos in activePositions) {
      val key = "${pos.symbol}_${pos.positionSide}"
      activeKeys += key
      val existing = trackedLivePositions[key]
      val qty = abs(pos.positionAmt)
      val margin = pos.isolatedMargin.takeIf { it > 0.0 } ?: (abs(pos.notional) / pos.leverage.coerceAtLeast(1))
      trackedLivePositions[key] = TrackedLivePositionMeta(
        key = key,
        symbol = pos.symbol,
        positionSide = pos.positionSide,
        leverage = pos.leverage.coerceAtLeast(1),
        mode = futAcc.environment.ifBlank { "TESTNET" },
        openedAtMs = existing?.openedAtMs ?: now,
        entryPrice = pos.entryPrice.takeIf { it > 0.0 } ?: (existing?.entryPrice ?: 0.0),
        lastMarkPrice = pos.markPrice.takeIf { it > 0.0 } ?: (existing?.lastMarkPrice ?: pos.entryPrice),
        quantity = qty,
        notionalUsdt = abs(pos.notional).takeIf { it > 0.0 } ?: (qty * pos.entryPrice),
        initialMarginUsdt = margin.coerceAtLeast(0.01),
        lastUnrealizedPnlUsdt = pos.unrealizedProfit,
        liquidationPrice = pos.liquidationPrice,
        stopLoss = existing?.stopLoss ?: 0.0,
        takeProfit = existing?.takeProfit ?: 0.0
      )
    }

    val localCreds = localCredsOrNull()
    val closedMetas = trackedLivePositions.keys.filter { it !in activeKeys }
    for (closedKey in closedMetas) {
      val meta = trackedLivePositions.remove(closedKey) ?: continue
      if (recentlyClosedLiveKeys.containsKey(closedKey)) continue
      val recentTrades = runCatching {
        if (api != null && bearer != null) {
          api.getBinanceTrades(bearer, appCheck, symbol = meta.symbol, limit = 15, market = "FUTURES").trades
        } else throw IllegalStateException("No Worker")
      }.recoverCatching {
        if (localCreds != null) {
          directBinanceClient.getAccountTrades(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, meta.symbol, 15)
        } else emptyList()
      }.getOrElse { emptyList() }
      val exitTrade = recentTrades.lastOrNull { it.time >= meta.openedAtMs - 10_000L }
      val exitPx = exitTrade?.price?.takeIf { it > 0.0 }
        ?: tickersState.value.find { it.symbol == meta.symbol }?.lastPrice
        ?: meta.lastMarkPrice
      val isShort = meta.positionSide.equals("SHORT", ignoreCase = true)
      val grossPnl = if (meta.entryPrice > 0.0 && exitPx > 0.0) {
        if (isShort) (meta.entryPrice - exitPx) * meta.quantity else (exitPx - meta.entryPrice) * meta.quantity
      } else meta.lastUnrealizedPnlUsdt
      val totalFees = recentTrades
        .filter { it.time >= meta.openedAtMs - 10_000L }
        .sumOf { it.commission }
        .takeIf { it > 0.0 } ?: ((meta.entryPrice + exitPx) * meta.quantity * 0.0004)
      val netPnl = grossPnl - totalFees
      val roePct = (netPnl / meta.initialMarginUsdt.coerceAtLeast(0.01)) * 100.0
      val reason = when {
        meta.liquidationPrice > 0.0 && ((isShort && exitPx >= meta.liquidationPrice) || (!isShort && exitPx <= meta.liquidationPrice)) ->
          "Exchange Liquidation Triggered"
        meta.stopLoss > 0.0 && ((isShort && exitPx >= meta.stopLoss * 0.999) || (!isShort && exitPx <= meta.stopLoss * 1.001)) ->
          "Exchange Stop-Loss Triggered"
        meta.takeProfit > 0.0 && ((isShort && exitPx <= meta.takeProfit * 1.001) || (!isShort && exitPx >= meta.takeProfit * 0.999)) ->
          "Exchange Take-Profit Reached"
        else -> "Exchange Position Closed"
      }
      val closeOrderId = exitTrade?.orderId?.takeIf { it.isNotBlank() } ?: "CLOSE-${meta.symbol}-$now"
      val closeSide = if (isShort) "BUY" else "SELL"
      val closeMode = meta.mode.uppercase().let { if (it in listOf("LIVE", "TESTNET", "PAPER")) it else "TESTNET" }
      tradingRepo.recordVerifiedClosedTrade(
        currentUserId,
        TradeRecord(
          userId = currentUserId,
          symbol = meta.symbol,
          side = closeSide,
          mode = closeMode,
          marketCategory = "FUTURES",
          positionSide = meta.positionSide,
          leverage = meta.leverage.toLong().coerceAtLeast(1L),
          orderType = "MARKET",
          quantity = meta.quantity.takeIf { it > 0.0 } ?: 0.0001,
          price = exitPx.takeIf { it > 0.0 } ?: 1.0,
          notionalUsdt = (meta.quantity * exitPx).takeIf { it > 0.0 } ?: 5.0,
          feeUsdt = totalFees.coerceAtLeast(0.0),
          realizedPnlUsdt = netPnl,
          binanceOrderId = closeOrderId,
          decisionId = "risk_exit",
          status = "FILLED"
        )
      )
      orderCoordinator.notifyTradeCloseSummary(
        TradeCloseSummary(
          symbol = meta.symbol,
          positionSide = meta.positionSide,
          leverage = meta.leverage,
          mode = meta.mode,
          entryPrice = meta.entryPrice,
          exitPrice = exitPx,
          quantity = meta.quantity,
          netPnlUsdt = netPnl,
          roePct = roePct,
          totalFeesUsdt = totalFees,
          durationMs = (now - meta.openedAtMs).coerceAtLeast(1000L),
          closingReason = reason
        )
      )
    }
  }

  fun disconnectBinance() = viewModelScope.launch {
    _isBusy.value = true
    try {
      secureBinanceVault?.clearCredentials(currentUserId)
      _hasLocalBinanceCreds.value = false
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null) {
        runCatching {
          val (b, ac) = authTokens()
          api.disconnectBinance(b, ac)
        }
      }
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
    if (isStartingEngine) {
      _actionBanner.value = "Starting AI engine, please wait..."
      return@launch
    }
    isStartingEngine = true
    _isBusy.value = true
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
    try {
      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val prof = (profileState.value as? UiState.Success)?.data
      if (cfg.tradingMode == "LIVE" && prof?.liveModeUnlocked != true) {
        throw IllegalStateException("Unlock Live Mode in Capital Management first.")
      }
      val scannerCatOnStart = ScannerCategory.normalize(prefsStore.scannerCategoryFlow.first(), prefsStore.scanAllMarketsFlow.first())
      val scanAllOnStart = scannerCatOnStart != ScannerCategory.FAV
      val cleanWatchlistOnStart = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct()
      if (!scanAllOnStart && cleanWatchlistOnStart.isEmpty()) {
        _selfDiagnosis.value = SelfDiagnosisUiModel(
          source = "SCANNER",
          errorCode = "WATCHLIST_EMPTY",
          summary = "No valid Watchlist markets selected.",
          detail = "Favorites mode scans only starred Watchlist pairs.",
          actionLabel = "Star a pair in Markets Favorites or switch scanner filter to All / Gainers / Hot."
        )
        throw IllegalStateException("No valid Watchlist markets selected. Star at least one USD-M Futures pair in Markets Favorites before starting AI.")
      }
      val startLevLabel = if (cfg.noLeverageMode) "1x (No Leverage Mode)" else "${cfg.futuresLeverage}x"
      emitLiveEvent("STARTING", "Activating Autonomous Engine", "${cfg.tradingMode} • $startLevLabel • ${ScannerCategory.label(scannerCatOnStart)}", cleanWatchlistOnStart.firstOrNull().orEmpty(), true)
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val localCreds = localCredsOrNull()
      if (api != null) {
        try {
          val (b, ac) = authTokens()
          val syncDto = buildEngineConfigSyncDto(
            cfgOverride = cfg,
            scanAllOverride = scanAllOnStart,
            scannerCategoryOverride = scannerCatOnStart
          )
          val startRes = withTimeout(10_000L) {
            api.startEngine(b, ac, StartEngineRequest(cfg.tradingMode, syncDto))
          }
          if (!startRes.started) {
            throw IllegalStateException(startRes.message.ifBlank { "Unable to start Cloudflare Worker engine." })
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
          isStartingEngine = false
          _isBusy.value = false
          activeCycleJob?.cancel()
          activeCycleJob = viewModelScope.launch {
            withTimeoutOrNull(8_000L) { fetchBalancesInternal(false) }
            syncWorkerStatusAndNotificationsInternal()
            runAnalysisCycleInternal(showBanner = true, overrideStatus = "RUNNING")
          }
          return@launch
        } catch (workerErr: Exception) {
          if (workerErr is CancellationException) throw workerErr
          val canFallbackDirect = (cfg.tradingMode == "PAPER" || localCreds != null) &&
            !DirectBinanceFuturesClient.isBinanceCredentialRejection(workerErr) &&
            !(workerErr is retrofit2.HttpException && workerErr.code() == 401)
          if (!canFallbackDirect) {
            throw workerErr
          }
          // Fall through cleanly to direct device Binance + Worker/Firebase Gemini verification
        }
      }

      if (cfg.tradingMode != "PAPER") {
        val creds = localCreds
          ?: throw IllegalStateException("${cfg.tradingMode} requires Binance API keys saved on device (Binance Connection) because Worker cannot reach Binance.")
        if (cfg.tradingMode == "LIVE" && !creds.environment.equals("MAINNET", ignoreCase = true)) {
          throw IllegalStateException("Device Binance key is TESTNET. Switch mode to TESTNET, or link a MAINNET Futures key.")
        }
        if (cfg.tradingMode == "TESTNET" && !creds.environment.equals("TESTNET", ignoreCase = true)) {
          throw IllegalStateException("Device Binance key is MAINNET. Unlock & switch to LIVE mode (or PAPER) to trade.")
        }
        withTimeout(10_000L) {
          directBinanceClient.verifyAndGetAccount(creds.apiKey, creds.apiSecret, creds.environment)
          fetchBalancesInternal(false)
        }
      }
      val refreshedCfg = (tradingConfigState.value as? UiState.Success)?.data ?: cfg
      if (refreshedCfg.allocatedCapitalUsdt <= 0.0) {
        val hint = if (refreshedCfg.tradingMode == "PAPER") {
          "Set Paper Futures capital in Capital Management before starting."
        } else {
          "INSUFFICIENT BALANCE — TRADE SKIPPED (Synced ${refreshedCfg.tradingMode} Futures margin is $0.00 USDT)."
        }
        throw IllegalStateException(hint)
      }
      val hasWorkerPath = api != null
      val hasFirebaseAi = AutonomousAiAgent.isFirebaseAiAvailable()
      if (!hasFirebaseAi && !hasWorkerPath) {
        throw IllegalStateException("Configure Cloudflare Worker URL + Worker Access Token in Settings (with GEMINI_API_KEY in Cloudflare), OR bundle google-services.json.")
      }
      val refreshRes = withTimeoutOrNull(8_000L) {
        marketRepo.refreshTickers(refreshedCfg.watchlistPairs, false) {
          backendFallbackPair() ?: throw IllegalStateException("No proxy")
        }
      } ?: Result.failure(java.net.SocketTimeoutException("Binance ticker refresh timed out"))
      if (refreshRes.isFailure && tickersState.value.isEmpty()) {
        throw refreshRes.exceptionOrNull() ?: IllegalStateException("Unable to reach Binance market feed.")
      }
      val (startPrefProvider, startEffModel, startFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)
      val aiModelLabel: String
      if (hasWorkerPath && (!hasFirebaseAi || startPrefProvider != AiProviderCatalog.PROVIDER_GEMINI)) {
        val (b, ac) = authTokens()
        val wHealth = withTimeout(10_000L) {
          api!!.testAiAgent(b, ac, AiTestRequest(startPrefProvider, startEffModel, startFailover))
        }
        if (!wHealth.ok) {
          throw IllegalStateException(wHealth.message.ifBlank { "Cloudflare Worker AI Gateway check failed ($startPrefProvider). Verify provider API keys in Worker Secrets." })
        }
        val provUsed = wHealth.providerUsed.ifBlank { startPrefProvider }
        val cleanModel = wHealth.resolvedModel.ifBlank { wHealth.modelUsed }.ifBlank { startEffModel.ifBlank { AiProviderCatalog.defaultModelFor(provUsed) } }
        val hostLabel = if (provUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${provUsed.lowercase()}"
        tradingRepo.updateAiConfig(currentUserId, aiCfg.copy(modelId = cleanModel, endpointHost = hostLabel, connectionStatus = "CONNECTED", lastLatencyMs = wHealth.latencyMs))
        aiModelLabel = "$provUsed:$cleanModel"
      } else {
        val aiHealth = withTimeout(10_000L) { aiAgent.verifyConnectivity(aiCfg.modelId) }
        tradingRepo.updateAiConfig(currentUserId, aiCfg.copy(modelId = AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId), connectionStatus = if (aiHealth.ok) "CONNECTED" else "ERROR", lastLatencyMs = aiHealth.latencyMs))
        aiModelLabel = aiHealth.modelUsed
      }
      val activeMsg = "Direct Device + ${if (hasFirebaseAi) "Firebase" else "Worker"} AI Engine active in ${refreshedCfg.tradingMode} ($aiModelLabel)."
      tradingRepo.updateEngineState(currentUserId, "RUNNING", refreshedCfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount, activeMsg)
      _actionBanner.value = activeMsg
      isStartingEngine = false
      _isBusy.value = false
      activeCycleJob?.cancel()
      activeCycleJob = viewModelScope.launch {
        runAnalysisCycleInternal(showBanner = true, overrideStatus = "RUNNING")
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      emitLiveEvent("BLOCKED", "START AI Blocked", msg, "", false)
      tradingRepo.updateEngineState(
        currentUserId,
        "STOPPED",
        cfg.tradingMode,
        eng.allocatedUsedUsdt,
        eng.dailyPnlUsdt,
        eng.totalRealizedPnlUsdt,
        eng.openPositionsCount,
        eng.cycleCount,
        "START AI blocked: $msg".take(280)
      )
      _actionBanner.value = msg
    } finally {
      isStartingEngine = false
      _isBusy.value = false
    }
  }

  fun stopAiEngine(emergency: Boolean = false) = viewModelScope.launch {
    _isBusy.value = true
    try {
      activeCycleJob?.cancel()
      activeCycleJob = null
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
      val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val workerMsg = if (api != null) {
        withTimeoutOrNull(8_000L) {
          runCatching {
            val (b, ac) = authTokens()
            (if (emergency) api.emergencyStop(b, ac) else api.stopEngine(b, ac)).message
          }.getOrNull()
        }
      } else null

      var realized = 0.0; var remOpen = openPos.size.toLong(); var remUsed = eng.allocatedUsedUsdt
      if (emergency || cfg.stopSafetyPolicy == "CLOSE_ALL_MARKET") {
        val map = tickersState.value.associateBy { it.symbol }
        for (p in openPos.filter { it.mode == "PAPER" }) {
          val exitPx = map[p.symbol]?.lastPrice ?: p.currentPrice
          val statusLabel = if (emergency) "EMERGENCY_CLOSED" else "CLOSED"
          val closeReason = if (emergency) "Emergency Stop Market Exit" else "STOP AI Policy Close"
          tradingRepo.closePositionAndRecordTrade(currentUserId, p, exitPx, statusLabel)
            .onSuccess { pnl ->
              realized += pnl
              remUsed = max(0.0, remUsed - p.effectiveMarginUsdt())
              remOpen = max(0L, remOpen - 1L)
              orderCoordinator.notifyTradeClosed(
                position = p,
                exitPrice = exitPx,
                netPnlUsdt = pnl,
                closingReason = closeReason
              )
            }
        }
      }
      val status = if (emergency) "EMERGENCY_HALT" else "STOPPED"
      val summary = workerMsg?.ifBlank { null } ?: if (emergency) "EMERGENCY STOP triggered." else "STOP AI (${cfg.stopSafetyPolicy})."
      tradingRepo.updateEngineState(currentUserId, status, cfg.tradingMode, remUsed, eng.dailyPnlUsdt + realized, eng.totalRealizedPnlUsdt + realized, remOpen, eng.cycleCount, summary)
      emitLiveEvent(
        "STOPPED",
        if (emergency) "EMERGENCY STOP Activated" else "Autonomous Engine Stopped",
        summary,
        "",
        !emergency
      )
      _actionBanner.value = workerMsg?.ifBlank { null } ?: if (emergency) "EMERGENCY STOP activated." else "Engine stopped."
    } catch (e: Exception) { _actionBanner.value = formatNetworkThrowable(e) } finally { _isBusy.value = false }
  }

  fun analyzeMarketsNow() = viewModelScope.launch {
    if (analysisCycleMutex.isLocked) {
      _actionBanner.value = "Market scan already in progress..."
      return@launch
    }
    _isBusy.value = true
    try { runAnalysisCycleInternal(true) } finally { _isBusy.value = false }
  }

  private suspend fun runAnalysisCycleInternal(showBanner: Boolean, overrideStatus: String? = null) {
    if (!analysisCycleMutex.tryLock()) {
      if (showBanner) _actionBanner.value = "Market scan already in progress..."
      return
    }
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
      val effectiveStatus = overrideStatus ?: eng.status
      val prof = (profileState.value as? UiState.Success)?.data ?: UserProfile(userId = currentUserId)
      val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
      val activeStrategies = ((strategiesState.value as? UiState.Success)?.data ?: emptyList()).filter { it.active }
      val scannerCat = ScannerCategory.normalize(prefsStore.scannerCategoryFlow.first(), prefsStore.scanAllMarketsFlow.first())
      val scanAll = scannerCat != ScannerCategory.FAV
      val cleanWatchlist = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct()

      if (!scanAll && cleanWatchlist.isEmpty()) {
        val emptyMsg = "No valid Watchlist markets selected. Star at least one USD-M Futures pair in Markets Favorites before scanning."
        _rankedSelection.value = null
        _eligibilityReport.value = EligibilityReportDto(
          eligibleCount = 0,
          totalChecked = 0,
          availableUsdt = computeEffectiveAvailableUsdt(cfg),
          configuredLeverage = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20),
          noLeverageMode = cfg.noLeverageMode,
          maxRiskPerTradePct = cfg.maxRiskPerTradePct,
          maxExposurePct = cfg.maxExposurePct,
          lowestMinRequiredCapitalUsdt = 0.0,
          summaryReason = emptyMsg,
          results = emptyList(),
          checkedAtMs = System.currentTimeMillis()
        )
        _selfDiagnosis.value = SelfDiagnosisUiModel(
          source = "SCANNER",
          errorCode = "WATCHLIST_EMPTY",
          summary = "No Watchlist pairs selected in Favorites mode.",
          detail = emptyMsg,
          actionLabel = "Star a pair in Markets Favorites or switch scanner filter to All / Gainers / Losers / Hot.",
          isBlocking = true
        )
        emitLiveEvent("BLOCKED", "No Watchlist Markets Selected", emptyMsg, "", false)
        tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount, emptyMsg.take(280))
        if (showBanner) _actionBanner.value = emptyMsg
        return
      }

      val effectiveConfigLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)
      val levDesc = if (cfg.noLeverageMode) "1x (No Leverage Mode)" else "${effectiveConfigLev}x"
      val catLabel = ScannerCategory.label(scannerCat)
      emitLiveEvent(
        "SCANNING",
        if (scanAll) "Scanning $catLabel USD-M Markets" else "Scanning Favorites (${cleanWatchlist.joinToString(", ")})",
        "${cfg.tradingMode} • $levDesc • ${activeStrategies.size} active rule(s)",
        cleanWatchlist.firstOrNull().orEmpty(),
        true
      )

      val binEnvForFilters = resolveMarketDataEnv(cfg)
      if (cfg.tradingMode != "PAPER" && _futuresAccount.value == null) {
        withTimeoutOrNull(6_000L) { fetchBalancesInternal(false) }
      }
      val liveAvailBalance = _futuresAccount.value?.availableBalance
        ?: _binanceBalances.value.find { it.asset.equals("USDT", ignoreCase = true) }?.free
      val deviceFiltersMap = resolveSymbolFiltersForEnv(binEnvForFilters)
      val watchlistPriority = if (scanAll) {
        (cleanWatchlist + listOf(_selectedSymbol.value))
          .map { it.trim().uppercase() }
          .filter { it.isNotBlank() }
          .distinct()
      } else {
        cleanWatchlist
      }
      val prioritizedFilterSummaries = if (scanAll) {
        (
          watchlistPriority.mapNotNull { deviceFiltersMap[it] } +
            deviceFiltersMap.values
              .filter { it.symbol !in watchlistPriority && (it.symbol.endsWith("USDT") || it.symbol.endsWith("USDC")) }
              .sortedBy { it.minNotional }
          ).distinctBy { it.symbol }.take(200)
      } else {
        watchlistPriority.mapNotNull { deviceFiltersMap[it] }
      }
      val deviceFilterDtos = prioritizedFilterSummaries.map {
        SymbolFilterSyncDto(
          symbol = it.symbol,
          minNotional = it.minNotional,
          minQty = it.minQty,
          stepSize = it.stepSize
        )
      }.ifEmpty { null }

      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val workerScanResult = if (api != null) {
        val (b, ac) = authTokens()
        val aiCfgReq = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        val (reqProvider, reqModel, reqFailover) = resolveWorkerAiGatewayPrefs(aiCfgReq.modelId)
        val liveOpenSyms = (openPos.map { it.symbol } + _futuresAccount.value?.positions?.filter { abs(it.positionAmt) > 0.0 }?.map { it.symbol }.orEmpty()).distinct()
        val baseReq = AnalyzeMarketsRequest(
          symbols = cleanWatchlist.take(15),
          scanAllMarkets = scanAll,
          scannerCategory = scannerCat,
          openPositionSymbols = liveOpenSyms,
          strategyRules = activeStrategies.map {
            StrategyRulePromptDto(
              name = it.name,
              symbol = it.symbol,
              timeframe = it.timeframe,
              fastEma = it.fastEma.toInt(),
              slowEma = it.slowEma.toInt(),
              rsiBuyMax = it.rsiBuyMax,
              requireMacd = it.requireMacd,
              requireVwap = it.requireVwap
            )
          },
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
          futuresLeverage = effectiveConfigLev,
          noLeverageMode = cfg.noLeverageMode,
          availableUsdt = if (cfg.tradingMode != "PAPER") liveAvailBalance else cfg.allocatedCapitalUsdt,
          symbolFilters = deviceFilterDtos,
          modelId = reqModel,
          preferredProvider = reqProvider,
          allowProviderFailover = reqFailover
        )
        runCatching {
          val t0 = System.currentTimeMillis()
          val res = withTimeout(28_000L) { api.analyzeMarketsNow(b, ac, baseReq) }
          recordWorkerSync(t0, res.serverTimestampMs)
          Triple(b to ac, aiCfgReq, liveOpenSyms to res)
        }.recoverCatching { err ->
          if (err is CancellationException && err !is TimeoutCancellationException) throw err
          if (DirectBinanceFuturesClient.isBinanceCredentialRejection(err)) throw err
          val isTokenError = err is retrofit2.HttpException && err.code() == 401
          if (isTokenError) throw err
          if (!DirectBinanceFuturesClient.isWorkerEdgeBlocked(err)) throw err

          emitLiveEvent("SCANNING", "Worker Edge Blocked -> Building Device Snapshots", "Scanning $catLabel USD-M perpetuals directly from device...", "", true)
          val (deviceSnaps, totalScanned) = buildDeviceMarketSnapshotsForWorker(cleanWatchlist, scannerCat)
          if (deviceSnaps.isEmpty()) throw err
          val t0 = System.currentTimeMillis()
          val res = withTimeout(22_000L) {
            api.analyzeMarketsNow(
              b,
              ac,
              baseReq.copy(
                marketSnapshots = deviceSnaps,
                scannedMarketsCount = totalScanned
              )
            )
          }
          recordWorkerSync(t0, res.serverTimestampMs)
          Triple(b to ac, aiCfgReq, liveOpenSyms to res)
        }.onFailure { err ->
          val allowFirebaseFallback = AutonomousAiAgent.isFirebaseAiAvailable() &&
            !DirectBinanceFuturesClient.isBinanceCredentialRejection(err) &&
            !(err is retrofit2.HttpException && err.code() == 401)
          if (!allowFirebaseFallback) {
            throw err
          }
          emitLiveEvent(
            "STAGE_FALLBACK",
            "Worker Fallback -> Direct Multi-Market Scan",
            "Worker timed out or errored (${formatNetworkThrowable(err)}); running device scan + Firebase AI.",
            "",
            false
          )
        }.getOrNull()
      } else null

      if (api != null && workerScanResult != null) {
        val (tokens, aiCfgReq, pair) = workerScanResult
        val (b, ac) = tokens
        val (liveOpenSyms, res) = pair
        handleWorkerScanCycle(
          api = api,
          bearerToken = b,
          appCheckToken = ac,
          aiCfgReq = aiCfgReq,
          liveOpenSyms = liveOpenSyms,
          res = res,
          cfg = cfg,
          eng = eng,
          prof = prof,
          activeStrategies = activeStrategies,
          deviceFiltersMap = deviceFiltersMap,
          effectiveStatus = effectiveStatus,
          scannerCat = scannerCat,
          showBanner = showBanner
        )
        return
      }

      runDeviceFallbackScanCycle(
        api = api,
        cfg = cfg,
        eng = eng,
        prof = prof,
        openPos = openPos,
        activeStrategies = activeStrategies,
        deviceFiltersMap = deviceFiltersMap,
        effectiveStatus = effectiveStatus,
        scannerCat = scannerCat,
        scanAll = scanAll,
        cleanWatchlist = cleanWatchlist,
        showBanner = showBanner
      )
    } catch (e: CancellationException) {
      if (e is TimeoutCancellationException) {
        val msg = formatNetworkThrowable(e)
        _selfDiagnosis.value = SelfDiagnosisBuilder.fromThrowable(e, msg)
        emitLiveEvent("BLOCKED", "Cycle Timeout", msg, "", false)
        if (showBanner) _actionBanner.value = msg
      } else {
        throw e
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      _selfDiagnosis.value = SelfDiagnosisBuilder.fromThrowable(e, msg)
      val title = if (DirectBinanceFuturesClient.isTimeoutError(e)) "Cycle Timeout" else "Cycle Warning"
      emitLiveEvent("BLOCKED", title, msg, "", false)
      if (showBanner) _actionBanner.value = msg
    } finally {
      if (analysisCycleMutex.isLocked) analysisCycleMutex.unlock()
    }
  }

  private suspend fun handleWorkerScanCycle(
    api: NemotradeBackendApi,
    bearerToken: String,
    appCheckToken: String?,
    aiCfgReq: AiConfig,
    liveOpenSyms: List<String>,
    res: AnalyzeMarketsResponse,
    cfg: TradingConfig,
    eng: EngineState,
    prof: UserProfile,
    activeStrategies: List<TradingStrategy>,
    deviceFiltersMap: Map<String, DirectBinanceFuturesClient.PublicSymbolFilterSummary>,
    effectiveStatus: String,
    scannerCat: String,
    showBanner: Boolean
  ) {
    val b = bearerToken
    val ac = appCheckToken
        if (res.providerUsed.isNotBlank()) {
          val resolved = res.resolvedModel.ifBlank { res.modelUsed }
          val usedLabel = buildString {
            append(res.providerUsed)
            if (resolved.isNotBlank()) append(":$resolved")
          }
          _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
            requestedProvider = res.requestedProvider,
            requestedModel = res.requestedModel,
            providerUsed = res.providerUsed,
            modelUsed = resolved,
            ok = res.aiGatewayOk ?: true,
            failoverOccurred = res.failoverOccurred,
            latencyMs = res.cycleDurationMs,
            totalTokens = res.tokenUsage?.totalTokens ?: 0,
            errorMessage = "",
            timestampMs = System.currentTimeMillis(),
            attempts = res.aiAttempts
          )
          tradingRepo.updateAiConfig(
            currentUserId,
            aiCfgReq.copy(
              modelId = resolved.ifBlank { aiCfgReq.modelId },
              endpointHost = if (res.providerUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${res.providerUsed.lowercase()}",
              connectionStatus = "CONNECTED"
            )
          )
          val tokDetail = res.tokenUsage?.takeIf { it.totalTokens > 0 }?.let { " • ${it.totalTokens} tok" }.orEmpty()
          val failoverDetail = if (res.failoverOccurred) " • Failover from ${res.requestedProvider}" else ""
          emitLiveEvent(
            "AI_GATEWAY",
            "AI Gateway: $usedLabel",
            "Requested=${res.requestedProvider}${if (res.requestedModel.isNotBlank()) " (${res.requestedModel})" else ""}$failoverDetail$tokDetail",
            "",
            true
          )
        }
        runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
        res.stageLogs.forEach { st ->
          emitLiveEvent(
            "STAGE_${st.stage}",
            "${st.stage}: ${st.status}",
            buildString {
              append(st.summary)
              if (st.durationMs > 0L) append(" (${st.durationMs}ms)")
            },
            "",
            st.status !in listOf("FAIL", "BLOCKED")
          )
        }
        res.eligibilityReport?.let { rep ->
          _eligibilityReport.value = rep
          emitLiveEvent(
            "ELIGIBILITY",
            "Order Eligibility: ${rep.eligibleCount}/${rep.totalChecked} Markets Eligible",
            rep.summaryReason,
            rep.cheapestEligibleSymbol ?: rep.cheapestOverallSymbol ?: "",
            rep.eligibleCount > 0
          )
        }
        res.rankedSelection?.let { _rankedSelection.value = it }
        val scannedCount = res.scannedMarketsCount.takeIf { it > 0 } ?: cfg.watchlistPairs.size
        _lastScannedMarketsCount.value = scannedCount
        val d = res.decision
        val initialReport = res.rankedSelection
        _selfDiagnosis.value = SelfDiagnosisBuilder.fromWorkerDto(res.diagnosis ?: initialReport?.diagnosis)
          ?: SelfDiagnosisBuilder.fromPipelineState(initialReport, res.eligibilityReport, _lastStrategyGate.value)

        if (initialReport != null) {
          emitLiveEvent(
            "SCORING",
            "Analyzed ${initialReport.totalMarketsAnalyzed} Markets: ${initialReport.validLongCount}L • ${initialReport.validShortCount}S • ${initialReport.rejectedCount} Rej",
            initialReport.selectedReason.ifBlank { res.reason },
            initialReport.selectedSymbol ?: d.symbol,
            initialReport.validLongCount + initialReport.validShortCount > 0
          )
        } else {
          emitLiveEvent(
            "SCORING",
            "Analyzed $scannedCount Markets → ${d.symbol} ${d.action}",
            "Confidence ${(d.confidence * 100).toInt()}% • ${d.setupType.ifBlank { "QUANT" }}",
            d.symbol,
            res.approved
          )
        }

        val workingCandidates = (initialReport?.candidates ?: emptyList()).toMutableList()
        val rawQueue = if (workingCandidates.isNotEmpty()) {
          workingCandidates
            .filter {
              it.direction in listOf("LONG", "SHORT") &&
                it.technicalValid &&
                it.strategyPassed &&
                it.executionEligible &&
                it.riskApproved &&
                (it.status == "SELECTED" || it.status == "STANDBY_VALID" || it.status == "EXECUTED")
            }
            .sortedBy { it.rank }
        } else {
          val actUpper = d.action.uppercase()
          if (actUpper in listOf("BUY", "LONG", "SHORT", "SELL")) {
            val dir = if (actUpper in listOf("SHORT", "SELL")) "SHORT" else "LONG"
            listOf(
              RankedCandidateDto(
                rank = 1,
                symbol = d.symbol,
                direction = dir,
                confidence = d.confidence,
                signalScore = d.confidence * 100.0,
                qualityScore = kotlin.math.round(d.confidence * 1000.0) / 10.0,
                entryPrice = d.entryPrice,
                stopLoss = d.stopLoss,
                takeProfit = d.takeProfit,
                positionFraction = d.positionFraction,
                recommendedLeverage = d.recommendedLeverage,
                setupType = d.setupType.ifBlank { "NONE" },
                source = "AI",
                technicalValid = true,
                strategyPassed = true,
                executionEligible = true,
                riskApproved = res.approved,
                riskReason = res.reason,
                status = if (res.approved) "SELECTED" else "REJECTED_RISK",
                rejectionReason = if (res.approved) "" else res.reason,
                technicalSummary = d.technicalSummary,
                reasoning = d.reasoning
              )
            ).filter { it.riskApproved }
          } else {
            emptyList()
          }
        }

        if (rawQueue.isEmpty() || (res.modelUsed == "eligibility-guard" && d.action == "NO_TRADE")) {
          val reasonText = initialReport?.selectedReason?.ifBlank { res.reason } ?: res.reason.ifBlank { d.reasoning }
          val topSummary = workingCandidates.firstOrNull()?.rejectionReason?.ifBlank { reasonText } ?: reasonText
          _lastStrategyGate.value = StrategyGateResult(
            passed = false,
            checks = workingCandidates.take(5).map { c ->
              com.example.domain.StrategyCheckItem(
                label = "#${c.rank} ${c.symbol} (${c.direction})",
                passed = c.technicalValid && c.strategyPassed && c.executionEligible && c.riskApproved,
                detail = c.rejectionReason.ifBlank { c.technicalReason }
              )
            }.ifEmpty {
              listOf(com.example.domain.StrategyCheckItem("Multi-Candidate Queue", false, topSummary))
            },
            summaryReason = topSummary
          )
          _selfDiagnosis.value = SelfDiagnosisBuilder.fromWorkerDto(res.diagnosis ?: initialReport?.diagnosis)
            ?: SelfDiagnosisBuilder.fromPipelineState(initialReport, res.eligibilityReport ?: _eligibilityReport.value, _lastStrategyGate.value)
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = initialReport?.selectedSymbol ?: d.symbol,
              action = "NO_TRADE",
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = workingCandidates.firstOrNull()?.confidence ?: d.confidence,
              entryPrice = 0.0,
              stopLoss = 0.0,
              takeProfit = 0.0,
              riskRewardRatio = 0.0,
              positionFraction = 0.0,
              technicalSummary = d.technicalSummary.ifBlank { "Multi-candidate pipeline evaluated ${workingCandidates.size} setups; 0 passed all gates." },
              reasoning = reasonText.take(1190),
              riskApproved = false,
              rejectionReason = workingCandidates.take(5).joinToString(" | ") { "${it.symbol}: ${it.rejectionReason}" }
                .ifBlank { d.rejectedPairs.joinToString(" | ").ifBlank { reasonText } }
                .take(590)
            )
          )
          emitLiveEvent("BLOCKED", "No Valid Candidate Executed", topSummary, initialReport?.selectedSymbol ?: d.symbol, false)
          tradingRepo.updateEngineState(
            currentUserId,
            effectiveStatus,
            cfg.tradingMode,
            eng.allocatedUsedUsdt,
            eng.dailyPnlUsdt,
            eng.totalRealizedPnlUsdt,
            eng.openPositionsCount,
            eng.cycleCount + 1L,
            topSummary.take(280)
          )
          if (showBanner) _actionBanner.value = topSummary
          return
        }

        var nextUsed = eng.allocatedUsedUsdt
        var nextOpen = eng.openPositionsCount
        val minNotional = 5.0
        val maxLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)
        val liveAvail = _futuresAccount.value?.availableBalance
        val effectiveCap = if (cfg.tradingMode != "PAPER" && liveAvail != null) {
          if (cfg.allocatedCapitalUsdt > 0.0) minOf(cfg.allocatedCapitalUsdt, liveAvail) else liveAvail
        } else {
          cfg.allocatedCapitalUsdt
        }

        var executedNow = false
        var winningCand: RankedCandidateDto? = null
        var winningEntry = 0.0
        var winningSl = 0.0
        var winningTp = 0.0
        var winningRr = 0.0
        var winningLev = maxLev
        var executionReason = ""

        fun updateWorkingCandidate(sym: String, transform: (RankedCandidateDto) -> RankedCandidateDto) {
          val idx = workingCandidates.indexOfFirst { it.symbol.equals(sym, ignoreCase = true) }
          if (idx >= 0) {
            workingCandidates[idx] = transform(workingCandidates[idx])
          }
        }

        for (candItem in rawQueue) {
          val entry = if (candItem.entryPrice > 0.0) candItem.entryPrice else (tickersState.value.find { it.symbol == candItem.symbol }?.lastPrice ?: 0.0)
          val isShort = candItem.direction == "SHORT"
          val sl = if (candItem.stopLoss > 0.0) candItem.stopLoss else if (isShort) entry * (1.0 + cfg.stopLossDefaultPct / 100.0) else entry * (1.0 - cfg.stopLossDefaultPct / 100.0)
          val tp = if (candItem.takeProfit > 0.0) candItem.takeProfit else if (isShort) entry * (1.0 - cfg.takeProfitDefaultPct / 100.0) else entry * (1.0 + cfg.takeProfitDefaultPct / 100.0)
          val rr = if (entry > 0.0 && sl > 0.0 && tp > 0.0) {
            DeterministicRiskValidator.validateDirectionalGeometry(candItem.direction, entry, sl, tp, cfg.minRiskRewardRatio).riskRewardRatio
          } else candItem.riskRewardRatio
          val lev = if (cfg.noLeverageMode) 1 else (candItem.recommendedLeverage.takeIf { it in 1..maxLev } ?: maxLev)

          val hasScopedCustomRule = activeStrategies.any {
            it.symbol.isBlank() || it.symbol.equals("ALL", true) || it.symbol.equals(candItem.symbol, true)
          }
          val gateResult = if (workingCandidates.isNotEmpty() && candItem.strategyPassed && !hasScopedCustomRule) {
            StrategyGateResult(
              passed = true,
              checks = listOf(
                com.example.domain.StrategyCheckItem(
                  label = "Worker Strategy Gate",
                  passed = true,
                  detail = candItem.strategyReason.ifBlank {
                    "Passed Worker MTF & confluence (${candItem.trendBias}/${candItem.htfTrendBias}, ADX ${"%.1f".format(candItem.adx14)}, RSI ${"%.1f".format(candItem.rsi14)})"
                  }
                )
              ),
              summaryReason = candItem.strategyReason.ifBlank { "Verified by Worker strategy gate." }
            )
          } else {
            val barsForSymbol = marketRepo.fetchKlines(candItem.symbol, "1h", 90, false) { api to (b to ac) }
              .getOrNull()?.takeIf { it.size >= 25 }
            val snapForSymbol = barsForSymbol?.let { TechnicalIndicators.analyze(candItem.symbol, it) }
            val htfBiasForSymbol = marketRepo.fetchKlines(candItem.symbol, "4h", 60, false) { api to (b to ac) }
              .getOrNull()?.takeIf { it.size >= 25 }?.let { TechnicalIndicators.analyze(candItem.symbol, it).trendBias } ?: candItem.htfTrendBias.ifBlank { "NEUTRAL" }
            val fundingForSymbol = fundingRatesState.value.find { it.symbol == candItem.symbol }?.fundingRatePct ?: candItem.fundingRatePct

            StrategyGateEvaluator.evaluateStrategyAndMarketGate(
              action = candItem.direction,
              symbol = candItem.symbol,
              confidence = candItem.confidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              snap = snapForSymbol,
              higherTimeframeBias = htfBiasForSymbol,
              fundingRatePct = fundingForSymbol,
              activeStrategies = activeStrategies,
              candles = barsForSymbol ?: emptyList(),
              minConfidence = aiCfgReq.minConfidence,
              minRiskRewardRatio = cfg.minRiskRewardRatio
            )
          }
          _lastStrategyGate.value = gateResult
          emitLiveEvent(
            "STRATEGY_GATE",
            if (gateResult.passed) "Strategy Gate Passed (#${candItem.rank} ${candItem.symbol})" else "Strategy Gate Blocked (#${candItem.rank} ${candItem.symbol})",
            gateResult.summaryReason,
            candItem.symbol,
            gateResult.passed
          )

          if (!gateResult.passed) {
            updateWorkingCandidate(candItem.symbol) {
              it.copy(
                status = "REJECTED_STRATEGY",
                strategyPassed = false,
                strategyReason = gateResult.summaryReason,
                rejectionReason = gateResult.summaryReason
              )
            }
            executionReason = gateResult.summaryReason
            emitLiveEvent("QUEUE", "Advancing Past #${candItem.rank} ${candItem.symbol}", gateResult.summaryReason, candItem.symbol, false)
            continue
          }

          val candFilter = deviceFiltersMap[candItem.symbol.uppercase()]
          val effectiveUsedForRisk = if (cfg.tradingMode != "PAPER" && liveAvail != null) 0.0 else eng.allocatedUsedUsdt
          val risk = DeterministicRiskValidator.evaluate(
            RiskEvaluationInput(
              action = candItem.direction,
              symbol = candItem.symbol,
              confidence = candItem.confidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              positionFraction = candItem.positionFraction.takeIf { it > 0.0 } ?: 0.25,
              allocatedCapitalUsdt = effectiveCap,
              usedCapitalUsdt = effectiveUsedForRisk,
              dailyPnlUsdt = eng.dailyPnlUsdt,
              openPositionsCount = liveOpenSyms.size,
              openSymbols = liveOpenSyms,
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
              futuresLeverage = lev,
              noLeverageMode = cfg.noLeverageMode,
              minNotionalUsdt = candFilter?.minNotional ?: candItem.minNotional.coerceAtLeast(minNotional),
              minQty = candFilter?.minQty ?: candItem.minQty,
              stepSize = candFilter?.stepSize ?: candItem.stepSize
            )
          )
          executionReason = risk.reason
          if (!risk.approved || risk.notionalUsdt < minNotional) {
            updateWorkingCandidate(candItem.symbol) {
              it.copy(
                status = "REJECTED_RISK",
                riskApproved = false,
                riskReason = risk.reason,
                rejectionReason = risk.reason
              )
            }
            emitLiveEvent("QUEUE", "Risk Rejected #${candItem.rank} ${candItem.symbol}", risk.reason, candItem.symbol, false)
            continue
          }

          if (cfg.tradingMode == "PAPER") {
            val setupTag = candItem.setupType.takeIf { it.isNotBlank() && it != "NONE" }?.let { "[$it] " } ?: ""
            val decId = tradingRepo.recordDecision(
              currentUserId,
              AiDecisionLog(
                userId = currentUserId,
                symbol = candItem.symbol,
                action = candItem.direction,
                mode = "${cfg.tradingMode}_FUTURES",
                confidence = candItem.confidence,
                entryPrice = entry,
                stopLoss = sl,
                takeProfit = tp,
                riskRewardRatio = rr,
                positionFraction = candItem.positionFraction,
                technicalSummary = "$setupTag${candItem.technicalSummary}".take(590),
                reasoning = "${candItem.reasoning} [${res.modelUsed.ifBlank { candItem.source }}]".take(1190),
                riskApproved = true,
                rejectionReason = ""
              )
            ).getOrElse { "" }
            val posSide = if (isShort) "SHORT" else "LONG"
            val orderSide = if (isShort) "SELL" else "BUY"
            val fee = risk.notionalUsdt * 0.0004
            val marginUsed = risk.notionalUsdt / lev.toDouble()
            tradingRepo.openPositionAndTrade(
              currentUserId,
              SpotPosition(
                userId = currentUserId,
                symbol = candItem.symbol,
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
                symbol = candItem.symbol,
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
            executedNow = true
            winningCand = candItem
            winningEntry = entry
            winningSl = sl
            winningTp = tp
            winningRr = rr
            winningLev = lev
            updateWorkingCandidate(candItem.symbol) { it.copy(status = "EXECUTED", rejectionReason = "") }
            orderCoordinator.recordNotification("AI", "AI Paper Futures $posSide ${lev}x", "#${candItem.rank} ${candItem.symbol} @ ${formatCryptoPrice(entry)}", candItem.symbol)
            emitLiveEvent("EXECUTED", "Opened Paper $posSide ${lev}x: #${candItem.rank} ${candItem.symbol}", "Entry ${formatCryptoPrice(entry)} • SL ${formatCryptoPrice(sl)} • TP ${formatCryptoPrice(tp)}", candItem.symbol, true)
            break
          } else if (effectiveStatus == "RUNNING") {
            val posSide = if (isShort) "SHORT" else "LONG"
            val orderSide = if (isShort) "SELL" else "BUY"
            val orderAttempt = runCatching {
              executeFuturesOrderWithFallback(
                api,
                BinanceSpotOrderRequest(
                  symbol = candItem.symbol,
                  side = orderSide,
                  type = "MARKET",
                  quantity = risk.quantity.takeIf { it > 0.0 },
                  notionalUsdt = risk.notionalUsdt,
                  stopLoss = sl,
                  takeProfit = tp,
                  marketCategory = "FUTURES",
                  leverage = lev,
                  marginType = cfg.futuresMarginType,
                  reduceOnly = false,
                  noLeverageMode = cfg.noLeverageMode
                )
              )
            }
            if (orderAttempt.isFailure) {
              val orderErr = orderAttempt.exceptionOrNull()!!
              if (orderErr is CancellationException ||
                DirectBinanceFuturesClient.isBinanceCredentialRejection(orderErr) ||
                DirectBinanceFuturesClient.isTimeoutError(orderErr)
              ) {
                throw orderErr
              }
              val errMsg = formatNetworkThrowable(orderErr)
              executionReason = "Order failed on ${candItem.symbol}: $errMsg"
              updateWorkingCandidate(candItem.symbol) {
                it.copy(
                  status = "REJECTED_RISK",
                  riskApproved = false,
                  riskReason = executionReason,
                  rejectionReason = executionReason
                )
              }
              emitLiveEvent("QUEUE", "Order Rejected #${candItem.rank} ${candItem.symbol}, Trying Next", errMsg, candItem.symbol, false)
              continue
            }

            val placed = orderAttempt.getOrThrow()
            executedNow = true
            winningCand = candItem
            winningEntry = placed.order.avgFillPrice.takeIf { it > 0.0 } ?: entry
            winningSl = sl
            winningTp = tp
            winningRr = rr
            winningLev = lev
            val setupTag = candItem.setupType.takeIf { it.isNotBlank() && it != "NONE" }?.let { "[$it] " } ?: ""
            tradingRepo.recordDecision(
              currentUserId,
              AiDecisionLog(
                userId = currentUserId,
                symbol = candItem.symbol,
                action = candItem.direction,
                mode = "${cfg.tradingMode}_FUTURES",
                confidence = candItem.confidence,
                entryPrice = winningEntry,
                stopLoss = sl,
                takeProfit = tp,
                riskRewardRatio = rr,
                positionFraction = candItem.positionFraction,
                technicalSummary = "$setupTag${candItem.technicalSummary}".take(590),
                reasoning = "${candItem.reasoning} [${res.modelUsed.ifBlank { candItem.source }}]".take(1190),
                riskApproved = true,
                rejectionReason = ""
              )
            )
            val liveKey = "${candItem.symbol}_$posSide"
            trackedLivePositions[liveKey] = TrackedLivePositionMeta(
              key = liveKey,
              symbol = candItem.symbol,
              positionSide = posSide,
              leverage = lev,
              mode = cfg.tradingMode,
              openedAtMs = System.currentTimeMillis(),
              entryPrice = winningEntry,
              lastMarkPrice = winningEntry,
              quantity = placed.order.executedQty.takeIf { it > 0.0 } ?: risk.quantity,
              notionalUsdt = risk.notionalUsdt,
              initialMarginUsdt = (risk.notionalUsdt / lev.toDouble()).coerceAtLeast(0.01),
              lastUnrealizedPnlUsdt = 0.0,
              liquidationPrice = 0.0,
              stopLoss = sl,
              takeProfit = tp
            )
            fetchBalancesInternal(false)
            val slTpNote = "SL=${if (placed.order.stopLossVerified) "OK(${placed.order.stopLossOrderId})" else "PENDING"} TP=${if (placed.order.takeProfitVerified) "OK(${placed.order.takeProfitOrderId})" else "PENDING"}${placed.order.bracketWarning?.let { " [$it]" } ?: ""}"
            updateWorkingCandidate(candItem.symbol) { it.copy(status = "EXECUTED", rejectionReason = "") }
            orderCoordinator.recordNotification(
              "AI",
              "AI ${cfg.tradingMode} Futures $posSide ${lev}x",
              "#${candItem.rank} ${candItem.symbol} ID ${placed.order.orderId} Qty ${placed.order.executedQty} @ ${formatCryptoPrice(winningEntry)} ($slTpNote)",
              candItem.symbol
            )
            emitLiveEvent(
              "EXECUTED",
              "Executed ${cfg.tradingMode} $posSide ${lev}x: #${candItem.rank} ${candItem.symbol}",
              "Fill ${formatCryptoPrice(winningEntry)} • Qty ${placed.order.executedQty} • $slTpNote",
              candItem.symbol,
              true
            )
            break
          } else {
            winningCand = candItem
            winningEntry = entry
            winningSl = sl
            winningTp = tp
            winningRr = rr
            winningLev = lev
            executionReason = "Engine STOPPED; #${candItem.rank} ${candItem.symbol} ${candItem.direction} validated (${risk.reason})."
            break
          }
        }

        if (winningCand == null) {
          val fallbackCand = rawQueue.first()
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = fallbackCand.symbol,
              action = fallbackCand.direction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = fallbackCand.confidence,
              entryPrice = fallbackCand.entryPrice,
              stopLoss = fallbackCand.stopLoss,
              takeProfit = fallbackCand.takeProfit,
              riskRewardRatio = fallbackCand.riskRewardRatio,
              positionFraction = 0.0,
              technicalSummary = fallbackCand.technicalSummary.take(590),
              reasoning = fallbackCand.reasoning.take(1190),
              riskApproved = false,
              rejectionReason = executionReason.take(590)
            )
          )
          emitLiveEvent("BLOCKED", "All ${rawQueue.size} Valid Candidates Rejected", executionReason, fallbackCand.symbol, false)
        } else if (!executedNow) {
          val w = winningCand
          val setupTag = w.setupType.takeIf { it.isNotBlank() && it != "NONE" }?.let { "[$it] " } ?: ""
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = w.symbol,
              action = w.direction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = w.confidence,
              entryPrice = winningEntry,
              stopLoss = winningSl,
              takeProfit = winningTp,
              riskRewardRatio = winningRr,
              positionFraction = w.positionFraction,
              technicalSummary = "$setupTag${w.technicalSummary}".take(590),
              reasoning = "${w.reasoning} [${res.modelUsed.ifBlank { w.source }}]".take(1190),
              riskApproved = true,
              rejectionReason = ""
            )
          )
          emitLiveEvent("BLOCKED", "${w.direction} ${w.symbol} Awaiting START AI", executionReason, w.symbol, false)
        }

        if (workingCandidates.isNotEmpty()) {
          val finalExecStatus = when {
            executedNow -> "EXECUTED"
            winningCand != null -> "READY_AWAITING_START"
            else -> "NO_VALID_CANDIDATE"
          }
          val resolvedWinner = winningCand
          val normalizedCandidates = workingCandidates.map { c ->
            when {
              resolvedWinner != null && c.symbol.equals(resolvedWinner.symbol, ignoreCase = true) ->
                c.copy(status = if (executedNow) "EXECUTED" else "SELECTED", rejectionReason = "")
              c.status == "SELECTED" && resolvedWinner != null ->
                c.copy(status = "REJECTED_RISK")
              else -> c
            }
          }
          val updatedReport = RankedSelectionReportDto(
            totalMarketsAnalyzed = initialReport?.totalMarketsAnalyzed ?: scannedCount,
            deepAnalyzedCount = initialReport?.deepAnalyzedCount ?: normalizedCandidates.size,
            validLongCount = normalizedCandidates.count { it.direction == "LONG" && it.technicalValid && it.strategyPassed },
            validShortCount = normalizedCandidates.count { it.direction == "SHORT" && it.technicalValid && it.strategyPassed },
            rejectedCount = normalizedCandidates.count { it.status.startsWith("REJECTED_") },
            executionStatus = finalExecStatus,
            scannerCategory = scannerCat,
            selectedSymbol = resolvedWinner?.symbol,
            selectedDirection = resolvedWinner?.direction,
            selectedReason = if (resolvedWinner != null) {
              "${if (executedNow) "Executed" else "Selected"} #${resolvedWinner.rank} ${resolvedWinner.symbol} ${resolvedWinner.direction} (${(resolvedWinner.confidence * 100).toInt()}%, R:R 1:${"%.2f".format(winningRr)})"
            } else {
              executionReason
            },
            diagnosis = initialReport?.diagnosis ?: res.diagnosis,
            candidates = normalizedCandidates
          )
          _rankedSelection.value = updatedReport
          _selfDiagnosis.value = SelfDiagnosisBuilder.fromPipelineState(
            updatedReport,
            _eligibilityReport.value,
            _lastStrategyGate.value
          )
        }

        val summarySym = winningCand?.symbol ?: d.symbol
        val summaryAct = winningCand?.direction ?: d.action
        val cycleSummary = "$summaryAct $summarySym (${winningLev}x) • ${if (executedNow) "EXECUTED" else executionReason}".take(280)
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
        if (showBanner) _actionBanner.value = "$summaryAct $summarySym (${winningLev}x) — $executionReason"
        return
      }

  private suspend fun runDeviceFallbackScanCycle(
    api: NemotradeBackendApi?,
    cfg: TradingConfig,
    eng: EngineState,
    prof: UserProfile,
    openPos: List<SpotPosition>,
    activeStrategies: List<TradingStrategy>,
    deviceFiltersMap: Map<String, DirectBinanceFuturesClient.PublicSymbolFilterSummary>,
    effectiveStatus: String,
    scannerCat: String,
    scanAll: Boolean,
    cleanWatchlist: List<String>,
    showBanner: Boolean
  ) {
    val catLabel = ScannerCategory.label(scannerCat)

      if (cfg.tradingMode != "PAPER" && localCredsOrNull() == null) {
        val msg = "${cfg.tradingMode} requires Binance API keys saved on device (Binance Connection) because Worker cannot reach Binance."
        _selfDiagnosis.value = SelfDiagnosisUiModel(
          source = "BINANCE_API",
          errorCode = "BINANCE_CREDENTIALS_MISSING",
          summary = msg,
          detail = "Cloudflare Worker cannot reach Binance from this edge and no local Keystore keys exist.",
          actionLabel = "Open Binance Connection and save your USD-M Futures API Key & Secret."
        )
        emitLiveEvent("BLOCKED", "${cfg.tradingMode} Key Required", msg, "", false)
        tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount, msg.take(280))
        if (showBanner) _actionBanner.value = msg
        return
      }
      if (!AutonomousAiAgent.isFirebaseAiAvailable()) {
        throw IllegalStateException("Configure Cloudflare Worker URL + Worker Access Token in Settings (with GEMINI_API_KEY in Worker Secrets) OR bundle google-services.json.")
      }
      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)

      val symsToScan = if (scanAll) {
        val allMarketTickers = explorerTickersState.value.ifEmpty {
          marketRepo.fetchExplorerMarkets().getOrElse { emptyList() }
        }
        val rankedPool = ScannerCategory.filterAndRankTickers(scannerCat, allMarketTickers, cleanWatchlist, 24)
        _lastScannedMarketsCount.value = allMarketTickers.size.coerceAtLeast(rankedPool.size)
        rankedPool.map { it.symbol }
      } else {
        val list = cleanWatchlist.take(15)
        _lastScannedMarketsCount.value = list.size
        list
      }
      if (symsToScan.isEmpty()) {
        throw IllegalStateException("No tradable USD-M Futures markets matched category ${ScannerCategory.label(scannerCat)}.")
      }

      val tickers = marketRepo.refreshTickers(symsToScan, false).getOrElse { emptyList() }.associateBy { it.symbol }
      val fundingMap = fundingRatesState.value.associate { it.symbol to it.fundingRatePct }
      val htf = if (_selectedInterval.value in listOf("1m", "5m", "15m", "1h")) "4h" else "1d"

      val initialSnaps = coroutineScope {
        symsToScan.map { s ->
          async {
            val bars = marketRepo.fetchKlines(s, _selectedInterval.value, 90, false).getOrNull()?.takeIf { it.size >= 25 }
              ?: return@async null
            Triple(s, bars, TechnicalIndicators.analyze(s, bars))
          }
        }.awaitAll().filterNotNull()
      }
      if (initialSnaps.isEmpty()) throw IllegalStateException("No Binance USD-M Futures candles available.")

      val bullFinalists = initialSnaps.filter { it.third.quantScore > 0 }
        .sortedByDescending { it.third.qualityScore * 100 + it.third.quantScore }
        .take(6)
      val bearFinalists = initialSnaps.filter { it.third.quantScore < 0 }
        .sortedByDescending { it.third.qualityScore * 100 + abs(it.third.quantScore) }
        .take(6)
      val finalists = (bullFinalists + bearFinalists)
        .ifEmpty { initialSnaps.sortedByDescending { it.third.qualityScore * 100 + abs(it.third.quantScore) }.take(12) }
        .distinctBy { it.first }
        .sortedByDescending { it.third.qualityScore * 100 + abs(it.third.quantScore) }
        .take(12)

      val candidates = coroutineScope {
        finalists.map { (s, _, snap) ->
          async {
            val htfBias = marketRepo.fetchKlines(s, htf, 60, false).getOrNull()
              ?.takeIf { it.size >= 25 }
              ?.let { TechnicalIndicators.analyze(s, it).trendBias } ?: "NEUTRAL"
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
        }.awaitAll()
      }
      val barsBySymbol = finalists.associate { it.first to it.second }

      val maxLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)
      val effectiveAvailFallback = computeEffectiveAvailableUsdt(cfg)
      val hasLiveAcctFallback = cfg.tradingMode != "PAPER" &&
        (_futuresAccount.value != null || _binanceBalances.value.any { it.asset.equals("USDT", ignoreCase = true) })
      val effectiveUsedFallback = if (hasLiveAcctFallback) 0.0 else eng.allocatedUsedUsdt
      val liveOpenSymsFallback = (
        openPos.map { it.symbol } +
          _futuresAccount.value?.positions?.filter { abs(it.positionAmt) > 0.0 }?.map { it.symbol }.orEmpty()
        ).distinct()
      val eligibilityReport = MinimumOrderEligibilityChecker.evaluateBatch(
        candidates = candidates.map { c ->
          val f = deviceFiltersMap[c.symbol.uppercase()]
          SymbolEligibilityInput(
            symbol = c.symbol,
            lastPrice = c.lastPrice,
            minNotional = f?.minNotional ?: 5.0,
            minQty = f?.minQty ?: 0.0,
            stepSize = f?.stepSize ?: 0.001,
            atrPct = c.indicators.atrPct,
            quantScore = c.indicators.quantScore
          )
        },
        cfg = EligibilityAccountConfig(
          availableUsdt = effectiveAvailFallback,
          usedMarginUsdt = effectiveUsedFallback,
          configuredLeverage = maxLev,
          noLeverageMode = cfg.noLeverageMode,
          maxRiskPerTradePct = cfg.maxRiskPerTradePct,
          maxExposurePct = cfg.maxExposurePct,
          openSymbols = liveOpenSymsFallback
        )
      )
      _eligibilityReport.value = eligibilityReport
      emitLiveEvent(
        "ELIGIBILITY",
        "Order Eligibility: ${eligibilityReport.eligibleCount}/${eligibilityReport.totalChecked} Markets Eligible",
        eligibilityReport.summaryReason,
        eligibilityReport.cheapestEligibleSymbol ?: eligibilityReport.cheapestOverallSymbol ?: "",
        eligibilityReport.eligibleCount > 0
      )
      val eligBySym = eligibilityReport.results.associateBy { it.symbol.uppercase() }
      val eligibleSet = eligibilityReport.results.filter { it.eligible }.map { it.symbol }.toSet()
      val eligibleCandidates = candidates.filter { it.symbol.uppercase() in eligibleSet }
      if (eligibleCandidates.isEmpty()) {
        val fallbackSym = eligibilityReport.cheapestOverallSymbol ?: candidates.first().symbol
        val rejectedItems = candidates.mapIndexed { idx, cItem ->
          val cElig = eligBySym[cItem.symbol.uppercase()]
          val cDir = if (cItem.indicators.quantScore >= 0) "LONG" else "SHORT"
          RankedCandidateDto(
            rank = idx + 1,
            symbol = cItem.symbol,
            direction = cDir,
            confidence = 0.0,
            signalScore = cItem.indicators.qualityScore,
            qualityScore = cItem.indicators.qualityScore,
            entryPrice = cItem.lastPrice,
            recommendedLeverage = maxLev,
            setupType = cItem.indicators.setupRegime,
            source = "ELIGIBILITY_GUARD",
            trendBias = cItem.indicators.trendBias,
            htfTrendBias = cItem.higherTimeframeBias,
            adx14 = cItem.indicators.adx14,
            rsi14 = cItem.indicators.rsi14,
            atrPct = cItem.indicators.atrPct,
            fundingRatePct = cItem.fundingRatePct,
            priorSupport = cItem.indicators.priorSupport,
            priorResistance = cItem.indicators.priorResistance,
            breakoutSignal = cItem.indicators.breakoutSignal,
            breakoutStrength = cItem.indicators.breakoutStrength,
            technicalValid = abs(cItem.indicators.quantScore) >= 24.0,
            technicalReason = "Quality ${com.example.domain.formatScoreDisplay(cItem.indicators.qualityScore)}/100 • Quant ${com.example.domain.formatScoreDisplay(cItem.indicators.quantScore)}",
            strategyPassed = false,
            executionEligible = false,
            eligibilityReason = cElig?.rejectionReason ?: eligibilityReport.summaryReason,
            minRequiredCapitalUsdt = cElig?.minRequiredCapitalUsdt ?: 0.0,
            riskApproved = false,
            status = "REJECTED_ELIGIBILITY",
            rejectionReason = cElig?.rejectionReason ?: eligibilityReport.summaryReason
          )
        }
        val eligBlockedReport = RankedSelectionReportDto(
          totalMarketsAnalyzed = _lastScannedMarketsCount.value,
          deepAnalyzedCount = rejectedItems.size,
          validLongCount = 0,
          validShortCount = 0,
          rejectedCount = rejectedItems.size,
          executionStatus = "NO_VALID_CANDIDATE",
          scannerCategory = scannerCat,
          selectedSymbol = null,
          selectedDirection = null,
          selectedReason = eligibilityReport.summaryReason,
          candidates = rejectedItems
        )
        _rankedSelection.value = eligBlockedReport
        _selfDiagnosis.value = SelfDiagnosisBuilder.fromPipelineState(eligBlockedReport, eligibilityReport, null)
        tradingRepo.recordDecision(
          currentUserId,
          AiDecisionLog(
            userId = currentUserId,
            symbol = fallbackSym,
            action = "NO_TRADE",
            mode = "${cfg.tradingMode}_FUTURES",
            confidence = 0.0,
            entryPrice = 0.0,
            stopLoss = 0.0,
            takeProfit = 0.0,
            riskRewardRatio = 0.0,
            positionFraction = 0.0,
            technicalSummary = "Minimum Order Eligibility Checker blocked all markets.",
            reasoning = eligibilityReport.summaryReason.take(1190),
            riskApproved = false,
            rejectionReason = eligibilityReport.results.joinToString(" | ") { it.rejectionReason }.take(590)
          )
        )
        tradingRepo.updateEngineState(
          currentUserId,
          effectiveStatus,
          cfg.tradingMode,
          eng.allocatedUsedUsdt,
          eng.dailyPnlUsdt,
          eng.totalRealizedPnlUsdt,
          eng.openPositionsCount,
          eng.cycleCount + 1L,
          eligibilityReport.summaryReason.take(280)
        )
        if (showBanner) _actionBanner.value = eligibilityReport.summaryReason
        return
      }

      val skippedEligSummary = eligibilityReport.results.filter { !it.eligible }
        .joinToString("; ") { "${it.symbol}: ${it.rejectionCode} (min $${"%.2f".format(it.minRequiredCapitalUsdt)})" }
      val prop = aiAgent.analyzeMarkets(
        candidates = eligibleCandidates,
        allocatedCapitalUsdt = effectiveAvailFallback,
        usedCapitalUsdt = effectiveUsedFallback,
        openSymbols = liveOpenSymsFallback,
        recentPerformanceSummary = "Futures Daily=${eng.dailyPnlUsdt} | Scanner=$catLabel | Scanned=${_lastScannedMarketsCount.value}" +
          (if (skippedEligSummary.isNotBlank()) " | Eligibility Skipped: $skippedEligSummary" else ""),
        configuredModel = aiCfg.modelId,
        temperature = aiCfg.temperature,
        minConfidence = aiCfg.minConfidence,
        allowNoTrade = aiCfg.allowNoTrade,
        defaultSlPct = cfg.stopLossDefaultPct,
        defaultTpPct = cfg.takeProfitDefaultPct,
        marketCategory = "FUTURES",
        futuresLeverage = maxLev,
        noLeverageMode = cfg.noLeverageMode
      )
      val aiTopSym = prop.symbol.trim().uppercase()
      val propActionUpper = prop.action.uppercase()
      val aiHasDirection = propActionUpper in listOf("BUY", "LONG", "SHORT", "SELL")
      val orderedQueue = buildList {
        val aiCand = eligibleCandidates.firstOrNull { it.symbol.equals(aiTopSym, ignoreCase = true) }
        if (aiCand != null && aiHasDirection) add(aiCand)
        eligibleCandidates
          .filterNot { aiCand != null && aiHasDirection && it.symbol.equals(aiCand.symbol, ignoreCase = true) }
          .sortedWith(compareByDescending<AiMarketCandidate> { it.indicators.qualityScore }.thenByDescending { abs(it.indicators.quantScore) })
          .forEach { add(it) }
      }
      emitLiveEvent(
        "SCORING",
        "AI Top Pick ${aiTopSym.ifBlank { orderedQueue.first().symbol }}: ${prop.action} • Evaluating ${orderedQueue.size} Ranked",
        "Scanned ${_lastScannedMarketsCount.value} $catLabel markets • Conf ${(prop.confidence * 100).toInt()}%",
        aiTopSym.ifBlank { orderedQueue.first().symbol },
        aiHasDirection
      )

      var fallbackWinner: RankedCandidateDto? = null
      var fallbackWinnerCand: AiMarketCandidate? = null
      var fallbackWinEntry = 0.0
      var fallbackWinSl = 0.0
      var fallbackWinTp = 0.0
      var fallbackWinRr = 0.0
      var fallbackWinLev = maxLev
      var fallbackExecuted = false
      var lastFallbackReason = prop.reasoning
      val evaluatedMap = linkedMapOf<String, RankedCandidateDto>()

      for ((qIdx, cItem) in orderedQueue.withIndex()) {
        val isAiTop = cItem.symbol.equals(aiTopSym, ignoreCase = true) && aiHasDirection
        val cAction = if (isAiTop) {
          if (propActionUpper in listOf("SHORT", "SELL")) "SHORT" else "LONG"
        } else {
          if (cItem.indicators.quantScore >= 0) "LONG" else "SHORT"
        }
        val isShort = cAction == "SHORT"
        val entry = if (isAiTop && prop.entryPrice > 0.0) prop.entryPrice else cItem.lastPrice
        val slDistPct = maxOf(cfg.stopLossDefaultPct / 100.0, (cItem.indicators.atrPct * 1.35) / 100.0).coerceIn(0.005, 0.08)
        val sl = if (isAiTop && prop.stopLoss > 0.0) {
          prop.stopLoss
        } else if (isShort) {
          entry * (1.0 + slDistPct)
        } else {
          entry * (1.0 - slDistPct)
        }
        val tpDistPct = maxOf(cfg.takeProfitDefaultPct / 100.0, slDistPct * cfg.minRiskRewardRatio.coerceAtLeast(1.8))
        val tp = if (isAiTop && prop.takeProfit > 0.0) {
          prop.takeProfit
        } else if (isShort) {
          entry * (1.0 - tpDistPct)
        } else {
          entry * (1.0 + tpDistPct)
        }
        val cConfidence = if (isAiTop && prop.confidence > 0.0) {
          prop.confidence
        } else {
          (0.56 + cItem.indicators.qualityScore * 0.0038).coerceIn(0.56, 0.91)
        }
        val lev = if (cfg.noLeverageMode) 1 else ((if (isAiTop) prop.recommendedLeverage.takeIf { it in 1..maxLev } else null) ?: maxLev)
        val candFilterFallback = deviceFiltersMap[cItem.symbol.uppercase()]
        val cElig = eligBySym[cItem.symbol.uppercase()]

        val gateResult = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
          action = cAction,
          symbol = cItem.symbol,
          confidence = cConfidence,
          entryPrice = entry,
          stopLoss = sl,
          takeProfit = tp,
          snap = cItem.indicators,
          higherTimeframeBias = cItem.higherTimeframeBias,
          fundingRatePct = cItem.fundingRatePct,
          activeStrategies = activeStrategies,
          candles = barsBySymbol[cItem.symbol] ?: emptyList(),
          minConfidence = aiCfg.minConfidence,
          minRiskRewardRatio = cfg.minRiskRewardRatio
        )
        _lastStrategyGate.value = gateResult
        emitLiveEvent(
          "STRATEGY_GATE",
          if (gateResult.passed) "Strategy Gate Passed (#${qIdx + 1} ${cItem.symbol})" else "Strategy Gate Blocked (#${qIdx + 1} ${cItem.symbol})",
          gateResult.summaryReason,
          cItem.symbol,
          gateResult.passed
        )

        val risk = DeterministicRiskValidator.evaluate(
          RiskEvaluationInput(
            action = cAction,
            symbol = cItem.symbol,
            confidence = cConfidence,
            entryPrice = entry,
            stopLoss = sl,
            takeProfit = tp,
            positionFraction = (if (isAiTop) prop.positionFraction.takeIf { it > 0.0 } else null) ?: 0.35,
            allocatedCapitalUsdt = effectiveAvailFallback,
            usedCapitalUsdt = effectiveUsedFallback,
            dailyPnlUsdt = eng.dailyPnlUsdt,
            openPositionsCount = liveOpenSymsFallback.size,
            openSymbols = liveOpenSymsFallback,
            maxRiskPerTradePct = cfg.maxRiskPerTradePct,
            maxDailyLossPct = cfg.maxDailyLossPct,
            maxOpenPositions = cfg.maxOpenPositions.toInt(),
            maxExposurePct = cfg.maxExposurePct,
            minRiskRewardRatio = cfg.minRiskRewardRatio,
            engineStatus = effectiveStatus,
            tradingMode = cfg.tradingMode,
            liveModeUnlocked = prof.liveModeUnlocked,
            minConfidence = aiCfg.minConfidence,
            marketCategory = "FUTURES",
            futuresLeverage = lev,
            noLeverageMode = cfg.noLeverageMode,
            minNotionalUsdt = candFilterFallback?.minNotional ?: 5.0,
            minQty = candFilterFallback?.minQty ?: 0.0,
            stepSize = candFilterFallback?.stepSize ?: 0.0
          )
        )

        val trendScore = ((abs(cItem.indicators.quantScore) / 100.0) * 25.0).coerceIn(0.0, 25.0)
        val techScore = (cItem.indicators.qualityScore * 0.25).coerceIn(0.0, 25.0)
        val srScore = (if (cItem.indicators.breakoutSignal != "NONE") 15.0 + (cItem.indicators.breakoutStrength / 10.0) else 10.0).coerceIn(0.0, 25.0)
        val riskScore = if (risk.approved && gateResult.passed) 25.0 else if (gateResult.passed) 12.0 else 4.0
        val dtoBase = RankedCandidateDto(
          rank = qIdx + 1,
          symbol = cItem.symbol,
          direction = cAction,
          confidence = cConfidence,
          signalScore = cItem.indicators.qualityScore,
          qualityScore = cItem.indicators.qualityScore,
          trendScore = trendScore,
          technicalScore = techScore,
          breakoutSrScore = srScore,
          riskScore = riskScore,
          entryPrice = entry,
          stopLoss = sl,
          takeProfit = tp,
          riskRewardRatio = risk.riskRewardRatio,
          positionFraction = if (isAiTop) prop.positionFraction else 0.35,
          recommendedLeverage = lev,
          setupType = if (isAiTop && prop.setupType.isNotBlank()) prop.setupType else cItem.indicators.setupRegime,
          source = if (isAiTop) prop.modelUsed else "DEVICE_QUANT_QUEUE",
          trendBias = cItem.indicators.trendBias,
          htfTrendBias = cItem.higherTimeframeBias,
          adx14 = cItem.indicators.adx14,
          rsi14 = cItem.indicators.rsi14,
          atrPct = cItem.indicators.atrPct,
          fundingRatePct = cItem.fundingRatePct,
          priorSupport = cItem.indicators.priorSupport,
          priorResistance = cItem.indicators.priorResistance,
          breakoutSignal = cItem.indicators.breakoutSignal,
          breakoutStrength = cItem.indicators.breakoutStrength,
          technicalValid = abs(cItem.indicators.quantScore) >= 24.0,
          technicalReason = "Quality ${com.example.domain.formatScoreDisplay(cItem.indicators.qualityScore)}/100 • ADX ${"%.1f".format(cItem.indicators.adx14)} • RSI ${"%.1f".format(cItem.indicators.rsi14)}",
          strategyPassed = gateResult.passed,
          strategyReason = gateResult.summaryReason,
          executionEligible = true,
          eligibilityReason = cElig?.rejectionReason.orEmpty(),
          minRequiredCapitalUsdt = cElig?.minRequiredCapitalUsdt ?: 0.0,
          riskApproved = risk.approved,
          riskReason = risk.reason,
          status = "STANDBY_VALID",
          rejectionReason = "",
          technicalSummary = if (isAiTop) prop.technicalSummary else cItem.indicators.setupRegime,
          reasoning = if (isAiTop) prop.reasoning else gateResult.summaryReason
        )

        if (!gateResult.passed) {
          lastFallbackReason = gateResult.summaryReason
          evaluatedMap[cItem.symbol.uppercase()] = dtoBase.copy(
            status = "REJECTED_STRATEGY",
            rejectionReason = gateResult.summaryReason
          )
          emitLiveEvent("QUEUE", "Advancing Past #${qIdx + 1} ${cItem.symbol}", gateResult.summaryReason, cItem.symbol, false)
          continue
        }
        if (!risk.approved) {
          lastFallbackReason = risk.reason
          evaluatedMap[cItem.symbol.uppercase()] = dtoBase.copy(
            status = "REJECTED_RISK",
            rejectionReason = risk.reason
          )
          emitLiveEvent("QUEUE", "Risk Rejected #${qIdx + 1} ${cItem.symbol}", risk.reason, cItem.symbol, false)
          continue
        }

        val setupTag = dtoBase.setupType.takeIf { it.isNotBlank() && it != "NONE" }?.let { "[$it] " } ?: ""
        if (cfg.tradingMode == "PAPER") {
          val decId = tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = cItem.symbol,
              action = cAction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = cConfidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              riskRewardRatio = risk.riskRewardRatio,
              positionFraction = dtoBase.positionFraction,
              technicalSummary = "$setupTag${dtoBase.technicalSummary}".take(590),
              reasoning = "${dtoBase.reasoning} [${dtoBase.source}]".take(1190),
              riskApproved = true,
              rejectionReason = ""
            )
          ).getOrElse { "" }
          val posSide = if (isShort) "SHORT" else "LONG"
          val orderSide = if (isShort) "SELL" else "BUY"
          val fee = risk.notionalUsdt * 0.0004
          val marginUsed = risk.notionalUsdt / lev.toDouble()
          tradingRepo.openPositionAndTrade(
            currentUserId,
            SpotPosition(userId = currentUserId, symbol = cItem.symbol, mode = "PAPER", marketCategory = "FUTURES", positionSide = posSide, leverage = lev.toLong(), marginUsdt = marginUsed, entryPrice = entry, currentPrice = entry, quantity = risk.quantity, notionalUsdt = risk.notionalUsdt, stopLoss = sl, takeProfit = tp, unrealizedPnlUsdt = -fee, status = "OPEN"),
            TradeRecord(userId = currentUserId, symbol = cItem.symbol, side = orderSide, mode = "PAPER", marketCategory = "FUTURES", positionSide = posSide, leverage = lev.toLong(), orderType = "MARKET", quantity = risk.quantity, price = entry, notionalUsdt = risk.notionalUsdt, feeUsdt = fee, realizedPnlUsdt = 0.0, binanceOrderId = "PAPER-FUT-${System.currentTimeMillis()}", decisionId = decId, status = "SIMULATED")
          )
          fallbackWinner = dtoBase.copy(status = "EXECUTED", rejectionReason = "")
          evaluatedMap[cItem.symbol.uppercase()] = fallbackWinner
          fallbackWinnerCand = cItem
          fallbackWinEntry = entry
          fallbackWinSl = sl
          fallbackWinTp = tp
          fallbackWinRr = risk.riskRewardRatio
          fallbackWinLev = lev
          fallbackExecuted = true
          lastFallbackReason = risk.reason
          tradingRepo.updateEngineState(currentUserId, effectiveStatus, "PAPER", eng.allocatedUsedUsdt + marginUsed, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount + 1L, eng.cycleCount + 1L, "AI Paper Futures $posSide ${lev}x ${cItem.symbol} @ ${formatCryptoPrice(entry)}")
          orderCoordinator.recordNotification("AI", "AI Paper Futures $posSide ${lev}x", "#${qIdx + 1} ${cItem.symbol} @ ${formatCryptoPrice(entry)}", cItem.symbol)
          emitLiveEvent("EXECUTED", "Opened Paper $posSide ${lev}x: #${qIdx + 1} ${cItem.symbol}", "Entry ${formatCryptoPrice(entry)} • SL ${formatCryptoPrice(sl)} • TP ${formatCryptoPrice(tp)}", cItem.symbol, true)
          break
        } else if (effectiveStatus == "RUNNING") {
          val posSide = if (isShort) "SHORT" else "LONG"
          val orderSide = if (isShort) "SELL" else "BUY"
          val orderAttempt = runCatching {
            executeFuturesOrderWithFallback(
              api,
              BinanceSpotOrderRequest(
                symbol = cItem.symbol,
                side = orderSide,
                type = "MARKET",
                quantity = risk.quantity.takeIf { it > 0.0 },
                notionalUsdt = risk.notionalUsdt,
                stopLoss = sl,
                takeProfit = tp,
                marketCategory = "FUTURES",
                leverage = lev,
                marginType = cfg.futuresMarginType,
                reduceOnly = false,
                noLeverageMode = cfg.noLeverageMode
              )
            )
          }
          if (orderAttempt.isFailure) {
            val orderErr = orderAttempt.exceptionOrNull()!!
            if (orderErr is CancellationException ||
              DirectBinanceFuturesClient.isBinanceCredentialRejection(orderErr) ||
              DirectBinanceFuturesClient.isTimeoutError(orderErr)
            ) {
              throw orderErr
            }
            val errMsg = formatNetworkThrowable(orderErr)
            lastFallbackReason = "Order failed on ${cItem.symbol}: $errMsg"
            evaluatedMap[cItem.symbol.uppercase()] = dtoBase.copy(status = "REJECTED_RISK", riskApproved = false, riskReason = lastFallbackReason, rejectionReason = lastFallbackReason)
            emitLiveEvent("QUEUE", "Order Rejected #${qIdx + 1} ${cItem.symbol}, Trying Next", errMsg, cItem.symbol, false)
            continue
          }
          val placed = orderAttempt.getOrThrow()
          val fillPx = placed.order.avgFillPrice.takeIf { it > 0.0 } ?: entry
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = cItem.symbol,
              action = cAction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = cConfidence,
              entryPrice = fillPx,
              stopLoss = sl,
              takeProfit = tp,
              riskRewardRatio = risk.riskRewardRatio,
              positionFraction = dtoBase.positionFraction,
              technicalSummary = "$setupTag${dtoBase.technicalSummary}".take(590),
              reasoning = "${dtoBase.reasoning} [${dtoBase.source}]".take(1190),
              riskApproved = true,
              rejectionReason = ""
            )
          )
          val liveKey = "${cItem.symbol}_$posSide"
          trackedLivePositions[liveKey] = TrackedLivePositionMeta(
            key = liveKey,
            symbol = cItem.symbol,
            positionSide = posSide,
            leverage = lev,
            mode = cfg.tradingMode,
            openedAtMs = System.currentTimeMillis(),
            entryPrice = fillPx,
            lastMarkPrice = fillPx,
            quantity = placed.order.executedQty.takeIf { it > 0.0 } ?: risk.quantity,
            notionalUsdt = risk.notionalUsdt,
            initialMarginUsdt = (risk.notionalUsdt / lev.toDouble()).coerceAtLeast(0.01),
            lastUnrealizedPnlUsdt = 0.0,
            liquidationPrice = 0.0,
            stopLoss = sl,
            takeProfit = tp
          )
          fetchBalancesInternal(false)
          val slTpNote = "SL=${if (placed.order.stopLossVerified) "OK(${placed.order.stopLossOrderId})" else "PENDING"} TP=${if (placed.order.takeProfitVerified) "OK(${placed.order.takeProfitOrderId})" else "PENDING"}${placed.order.bracketWarning?.let { " [$it]" } ?: ""}"
          fallbackWinner = dtoBase.copy(status = "EXECUTED", rejectionReason = "")
          evaluatedMap[cItem.symbol.uppercase()] = fallbackWinner
          fallbackWinnerCand = cItem
          fallbackWinEntry = fillPx
          fallbackWinSl = sl
          fallbackWinTp = tp
          fallbackWinRr = risk.riskRewardRatio
          fallbackWinLev = lev
          fallbackExecuted = true
          lastFallbackReason = risk.reason
          tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount + 1L, "AI ${cfg.tradingMode} Futures $posSide ${lev}x ${cItem.symbol} @ ${formatCryptoPrice(fillPx)} ($slTpNote)")
          orderCoordinator.recordNotification("AI", "AI ${cfg.tradingMode} Futures $posSide ${lev}x", "#${qIdx + 1} ${cItem.symbol} ID ${placed.order.orderId} Qty ${placed.order.executedQty} @ ${formatCryptoPrice(fillPx)} ($slTpNote)", cItem.symbol)
          emitLiveEvent("EXECUTED", "Executed ${cfg.tradingMode} $posSide ${lev}x: #${qIdx + 1} ${cItem.symbol}", "Fill ${formatCryptoPrice(fillPx)} • Qty ${placed.order.executedQty} • $slTpNote", cItem.symbol, true)
          break
        } else {
          fallbackWinner = dtoBase.copy(status = "SELECTED", rejectionReason = "")
          evaluatedMap[cItem.symbol.uppercase()] = fallbackWinner
          fallbackWinnerCand = cItem
          fallbackWinEntry = entry
          fallbackWinSl = sl
          fallbackWinTp = tp
          fallbackWinRr = risk.riskRewardRatio
          fallbackWinLev = lev
          lastFallbackReason = "Engine STOPPED; #${qIdx + 1} ${cItem.symbol} $cAction validated (${risk.reason})."
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = cItem.symbol,
              action = cAction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = cConfidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              riskRewardRatio = risk.riskRewardRatio,
              positionFraction = dtoBase.positionFraction,
              technicalSummary = "$setupTag${dtoBase.technicalSummary}".take(590),
              reasoning = "${dtoBase.reasoning} [${dtoBase.source}]".take(1190),
              riskApproved = true,
              rejectionReason = ""
            )
          )
          tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount + 1L, "$cAction ${cItem.symbol} • Engine not RUNNING".take(280))
          emitLiveEvent("BLOCKED", "$cAction ${cItem.symbol} Awaiting START AI", lastFallbackReason, cItem.symbol, false)
          break
        }
      }

      if (fallbackWinner == null) {
        val leadCand = orderedQueue.first()
        tradingRepo.recordDecision(
          currentUserId,
          AiDecisionLog(
            userId = currentUserId,
            symbol = leadCand.symbol,
            action = "NO_TRADE",
            mode = "${cfg.tradingMode}_FUTURES",
            confidence = prop.confidence,
            entryPrice = 0.0,
            stopLoss = 0.0,
            takeProfit = 0.0,
            riskRewardRatio = 0.0,
            positionFraction = 0.0,
            technicalSummary = "Evaluated ${orderedQueue.size} ranked candidates; 0 passed all gates.",
            reasoning = lastFallbackReason.take(1190),
            riskApproved = false,
            rejectionReason = evaluatedMap.values.take(5).joinToString(" | ") { "${it.symbol}: ${it.rejectionReason}" }.take(590)
          )
        )
        tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount + 1L, "NO_TRADE • $lastFallbackReason".take(280))
        emitLiveEvent("BLOCKED", "All ${orderedQueue.size} Ranked Candidates Blocked", lastFallbackReason, leadCand.symbol, false)
      }

      var rankCounter = 1
      val fullFallbackRanked = buildList {
        orderedQueue.forEach { cItem ->
          val evaluated = evaluatedMap[cItem.symbol.uppercase()]
          if (evaluated != null) {
            add(evaluated.copy(rank = rankCounter++))
          } else {
            val cDir = if (cItem.indicators.quantScore >= 0) "LONG" else "SHORT"
            add(
              RankedCandidateDto(
                rank = rankCounter++,
                symbol = cItem.symbol,
                direction = cDir,
                confidence = (0.55 + cItem.indicators.qualityScore * 0.0038).coerceIn(0.55, 0.91),
                signalScore = cItem.indicators.qualityScore,
                qualityScore = cItem.indicators.qualityScore,
                entryPrice = cItem.lastPrice,
                recommendedLeverage = maxLev,
                setupType = cItem.indicators.setupRegime,
                source = "DEVICE_QUANT_QUEUE",
                trendBias = cItem.indicators.trendBias,
                htfTrendBias = cItem.higherTimeframeBias,
                adx14 = cItem.indicators.adx14,
                rsi14 = cItem.indicators.rsi14,
                atrPct = cItem.indicators.atrPct,
                fundingRatePct = cItem.fundingRatePct,
                priorSupport = cItem.indicators.priorSupport,
                priorResistance = cItem.indicators.priorResistance,
                breakoutSignal = cItem.indicators.breakoutSignal,
                breakoutStrength = cItem.indicators.breakoutStrength,
                technicalValid = abs(cItem.indicators.quantScore) >= 24.0,
                technicalReason = "Quality ${com.example.domain.formatScoreDisplay(cItem.indicators.qualityScore)}/100 • ADX ${"%.1f".format(cItem.indicators.adx14)} • RSI ${"%.1f".format(cItem.indicators.rsi14)}",
                strategyPassed = true,
                executionEligible = true,
                minRequiredCapitalUsdt = eligBySym[cItem.symbol.uppercase()]?.minRequiredCapitalUsdt ?: 0.0,
                riskApproved = true,
                status = "STANDBY_VALID"
              )
            )
          }
        }
        candidates.filter { it.symbol.uppercase() !in eligibleSet }.forEach { cItem ->
          val cElig = eligBySym[cItem.symbol.uppercase()]
          add(
            RankedCandidateDto(
              rank = rankCounter++,
              symbol = cItem.symbol,
              direction = if (cItem.indicators.quantScore >= 0.0) "LONG" else "SHORT",
              confidence = 0.0,
              signalScore = cItem.indicators.qualityScore,
              qualityScore = cItem.indicators.qualityScore,
              entryPrice = cItem.lastPrice,
              recommendedLeverage = maxLev,
              setupType = cItem.indicators.setupRegime,
              source = "ELIGIBILITY_GUARD",
              trendBias = cItem.indicators.trendBias,
              htfTrendBias = cItem.higherTimeframeBias,
              adx14 = cItem.indicators.adx14,
              rsi14 = cItem.indicators.rsi14,
              atrPct = cItem.indicators.atrPct,
              fundingRatePct = cItem.fundingRatePct,
              priorSupport = cItem.indicators.priorSupport,
              priorResistance = cItem.indicators.priorResistance,
              breakoutSignal = cItem.indicators.breakoutSignal,
              breakoutStrength = cItem.indicators.breakoutStrength,
              technicalValid = abs(cItem.indicators.quantScore) >= 24.0,
              technicalReason = "Quality ${com.example.domain.formatScoreDisplay(cItem.indicators.qualityScore)}/100",
              strategyPassed = false,
              executionEligible = false,
              eligibilityReason = cElig?.rejectionReason.orEmpty(),
              minRequiredCapitalUsdt = cElig?.minRequiredCapitalUsdt ?: 0.0,
              riskApproved = false,
              status = "REJECTED_ELIGIBILITY",
              rejectionReason = cElig?.rejectionReason ?: "Below minimum capital/notional requirement"
            )
          )
        }
      }

      val fallbackReport = RankedSelectionReportDto(
        totalMarketsAnalyzed = _lastScannedMarketsCount.value,
        deepAnalyzedCount = fullFallbackRanked.size,
        validLongCount = fullFallbackRanked.count { it.direction == "LONG" && it.technicalValid && it.strategyPassed },
        validShortCount = fullFallbackRanked.count { it.direction == "SHORT" && it.technicalValid && it.strategyPassed },
        rejectedCount = fullFallbackRanked.count { it.status.startsWith("REJECTED_") },
        executionStatus = when {
          fallbackExecuted -> "EXECUTED"
          fallbackWinner != null -> "READY_AWAITING_START"
          else -> "NO_VALID_CANDIDATE"
        },
        scannerCategory = scannerCat,
        selectedSymbol = fallbackWinner?.symbol,
        selectedDirection = fallbackWinner?.direction,
        selectedReason = if (fallbackWinner != null) {
          "${if (fallbackExecuted) "Executed" else "Selected"} #${fallbackWinner.rank} ${fallbackWinner.symbol} ${fallbackWinner.direction} (${(fallbackWinner.confidence * 100).toInt()}%, R:R 1:${"%.2f".format(fallbackWinRr)})"
        } else {
          lastFallbackReason.ifBlank { prop.reasoning }
        },
        candidates = fullFallbackRanked
      )
      _rankedSelection.value = fallbackReport
      _selfDiagnosis.value = SelfDiagnosisBuilder.fromPipelineState(fallbackReport, eligibilityReport, _lastStrategyGate.value)
      val bannerSym = fallbackWinnerCand?.symbol ?: orderedQueue.first().symbol
      val bannerAct = fallbackWinner?.direction ?: "NO_TRADE"
      if (showBanner) _actionBanner.value = "$bannerAct $bannerSym (${fallbackWinLev}x) — $lastFallbackReason"
  }

  private suspend fun buildDeviceMarketSnapshotsForWorker(
    watchlist: List<String>,
    scannerCategory: String
  ): Pair<List<BackendTechnicalSnapshotDto>, Int> {
    val normCat = ScannerCategory.normalize(scannerCategory)
    val scanBroad = normCat != ScannerCategory.FAV
    val allTickers = if (scanBroad) {
      explorerTickersState.value.ifEmpty {
        withTimeoutOrNull(5_000L) { marketRepo.fetchExplorerMarkets().getOrNull() } ?: emptyList()
      }
    } else emptyList()
    val scannedTotal = if (allTickers.isNotEmpty()) allTickers.size else watchlist.size
    val symbolsPool = if (scanBroad && allTickers.isNotEmpty()) {
      ScannerCategory.filterAndRankTickers(normCat, allTickers, watchlist, 24).map { it.symbol }
    } else {
      watchlist.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().take(15)
    }
    val tickerBySym = (allTickers + tickersState.value).associateBy { it.symbol }
    val fundingBySym = fundingRatesState.value.associate { it.symbol to it.fundingRatePct }
    val sem = Semaphore(4)

    val initial = withTimeoutOrNull(10_000L) {
      coroutineScope {
        symbolsPool.map { sym ->
          async {
            sem.withPermit {
              val bars = withTimeoutOrNull(4_000L) {
                marketRepo.fetchKlines(sym, "1h", 80, false).getOrNull()
              }?.takeIf { it.size >= 25 } ?: return@async null
              sym to TechnicalIndicators.analyze(sym, bars)
            }
          }
        }.awaitAll().filterNotNull()
      }
    } ?: emptyList()
    if (initial.isEmpty()) return emptyList<BackendTechnicalSnapshotDto>() to scannedTotal

    val bullTop = initial.filter { it.second.quantScore > 0 }.sortedByDescending { it.second.qualityScore * 100 + it.second.quantScore }.take(6)
    val bearTop = initial.filter { it.second.quantScore < 0 }.sortedByDescending { it.second.qualityScore * 100 + abs(it.second.quantScore) }.take(6)
    val topFinalists = (bullTop + bearTop)
      .ifEmpty { initial.sortedByDescending { it.second.qualityScore * 100 + abs(it.second.quantScore) }.take(12) }
      .distinctBy { it.first }
      .sortedByDescending { it.second.qualityScore * 100 + abs(it.second.quantScore) }
      .take(12)
    val snapshots = withTimeoutOrNull(6_000L) {
      coroutineScope {
        topFinalists.map { (sym, snap) ->
          async {
            sem.withPermit {
              val htfBias = withTimeoutOrNull(3_000L) {
                marketRepo.fetchKlines(sym, "4h", 60, false).getOrNull()
              }?.takeIf { it.size >= 25 }
                ?.let { TechnicalIndicators.analyze(sym, it).trendBias } ?: "NEUTRAL"
              val t = tickerBySym[sym]
              BackendTechnicalSnapshotDto(
                symbol = sym,
                lastPrice = t?.lastPrice ?: snap.lastPrice,
                change24hPct = t?.priceChangePercent ?: 0.0,
                quoteVolume24h = t?.quoteVolume ?: 0.0,
                rsi14 = snap.rsi14,
                ema9 = snap.ema9,
                ema21 = snap.ema21,
                ema50 = snap.ema50,
                macdLine = snap.macdLine,
                macdSignal = snap.macdSignal,
                atr14 = snap.atr14,
                atrPct = snap.atrPct,
                adx14 = snap.adx14,
                vwap = snap.vwap,
                vwapDistancePct = snap.vwapDistancePct,
                bbPercentB = snap.bbPercentB,
                emaAlignment = snap.emaAlignment,
                recentSupport = snap.recentSupport,
                recentResistance = snap.recentResistance,
                priorSupport = snap.priorSupport,
                priorResistance = snap.priorResistance,
                breakoutSignal = snap.breakoutSignal,
                breakoutStrength = snap.breakoutStrength,
                volumeSurgeRatio = snap.volumeRatio,
                trendBias = snap.trendBias,
                htfTrendBias = htfBias,
                fundingRatePct = fundingBySym[sym] ?: 0.0,
                quantScore = snap.quantScore
              )
            }
          }
        }.awaitAll()
      }
    } ?: topFinalists.map { (sym, snap) ->
      val t = tickerBySym[sym]
      BackendTechnicalSnapshotDto(
        symbol = sym,
        lastPrice = t?.lastPrice ?: snap.lastPrice,
        change24hPct = t?.priceChangePercent ?: 0.0,
        quoteVolume24h = t?.quoteVolume ?: 0.0,
        rsi14 = snap.rsi14,
        ema9 = snap.ema9,
        ema21 = snap.ema21,
        ema50 = snap.ema50,
        macdLine = snap.macdLine,
        macdSignal = snap.macdSignal,
        atr14 = snap.atr14,
        atrPct = snap.atrPct,
        adx14 = snap.adx14,
        vwap = snap.vwap,
        vwapDistancePct = snap.vwapDistancePct,
        bbPercentB = snap.bbPercentB,
        emaAlignment = snap.emaAlignment,
        recentSupport = snap.recentSupport,
        recentResistance = snap.recentResistance,
        priorSupport = snap.priorSupport,
        priorResistance = snap.priorResistance,
        breakoutSignal = snap.breakoutSignal,
        breakoutStrength = snap.breakoutStrength,
        volumeSurgeRatio = snap.volumeRatio,
        trendBias = snap.trendBias,
        htfTrendBias = "NEUTRAL",
        fundingRatePct = fundingBySym[sym] ?: 0.0,
        quantScore = snap.quantScore
      )
    }
    return snapshots to scannedTotal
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
        val (visionProvider, _, visionFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)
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
            modelId = if (visionProvider == AiProviderCatalog.PROVIDER_GEMINI) AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId) else "",
            preferredProvider = visionProvider,
            allowProviderFailover = visionFailover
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

=======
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
import com.example.data.local.LocalBinanceCredentials
import com.example.data.local.SecureBinanceVault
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
import com.example.data.remote.AckNotificationsRequest
import com.example.data.remote.AiChatHistoryItemDto
import com.example.data.remote.AiChatRequest
import com.example.data.remote.AiProvidersTestResponse
import com.example.data.remote.AiTelemetryResponse
import com.example.data.remote.AiTestRequest
import com.example.data.remote.AiVisionRequest
import com.example.data.remote.AnalyzeMarketsRequest
import com.example.data.remote.AnalyzeMarketsResponse
import com.example.data.remote.BackendTechnicalSnapshotDto
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.BinanceDiagnosticHostDto
import com.example.data.remote.BinanceDiagnosticsResponse
import com.example.data.remote.BinanceFuturesAccountResponse
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceSpotOrderRequest
import com.example.data.remote.ConnectBinanceRequest
import com.example.data.remote.DiagnosticCheckDto
import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.remote.EngineConfigSyncDto
import com.example.data.remote.NemotradeBackendApi
import com.example.data.remote.NetworkFactory
import com.example.data.remote.PlaceBinanceOrderResponse
import com.example.data.remote.RankedCandidateDto
import com.example.data.remote.RankedSelectionReportDto
import com.example.data.remote.SelfDiagnosisDto
import com.example.data.remote.SetFuturesLeverageRequest
import com.example.data.remote.StartEngineRequest
import com.example.data.remote.StrategyRulePromptDto
import com.example.data.remote.SymbolFilterSyncDto
import com.example.data.remote.TestAiProvidersRequest
import com.example.data.remote.EligibilityCheckRequest
import com.example.data.remote.EligibilityReportDto
import com.example.data.remote.UpdateFuturesProtectionRequest
import com.example.data.remote.WalkForwardRequest
import com.example.data.remote.WorkerPerformanceResponse
import java.io.ByteArrayOutputStream
import java.util.UUID
import com.example.data.repository.BinanceStreamParser
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingFeaturesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.AgentChatMessage
import com.example.domain.AiGatewayExecutionSnapshot
import com.example.domain.AiGatewayHealthResolver
import com.example.domain.AiGatewayRuntimeUiState
import com.example.domain.AiMarketCandidate
import com.example.domain.AiProviderCatalog
import com.example.domain.AutonomousAiAgent
import com.example.domain.CandleBar
import com.example.domain.DeterministicRiskValidator
import com.example.domain.EligibilityAccountConfig
import com.example.domain.IndicatorSnapshot
import com.example.domain.KeepTrackingAction
import com.example.domain.LiveEngineEvent
import com.example.domain.MinimumOrderEligibilityChecker
import com.example.domain.PerformanceAnalyticsCalculator
import com.example.domain.PerformanceSummary
import com.example.domain.RiskEvaluationInput
import com.example.domain.ScannerCategory
import com.example.domain.SelfDiagnosisBuilder
import com.example.domain.SelfDiagnosisUiModel
import com.example.domain.StrategyGateEvaluator
import com.example.domain.StrategyGateResult
import com.example.domain.SymbolEligibilityInput
import com.example.domain.TechnicalIndicators
import com.example.domain.formatCryptoPrice
import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.TradeNotificationDispatcher
import com.google.firebase.Firebase
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max

class TradingViewModel(
  private val tradingRepo: TradingRepository,
  private val featuresRepo: TradingFeaturesRepository,
  private val marketRepo: MarketDataRepository,
  private val notificationDao: AppNotificationDao,
  private val prefsStore: AppPreferencesStore,
  private val currentUserId: String,
  private val aiAgent: AutonomousAiAgent = AutonomousAiAgent(),
  private val notificationDispatcher: TradeNotificationDispatcher? = null,
  private val secureBinanceVault: SecureBinanceVault? = null,
  private val directBinanceClient: DirectBinanceFuturesClient = DirectBinanceFuturesClient()
) : ViewModel() {

  private data class TrackedLivePositionMeta(
    val key: String,
    val symbol: String,
    val positionSide: String,
    val leverage: Int,
    val mode: String,
    val openedAtMs: Long,
    val entryPrice: Double,
    val lastMarkPrice: Double,
    val quantity: Double,
    val notionalUsdt: Double,
    val initialMarginUsdt: Double,
    val lastUnrealizedPnlUsdt: Double,
    val liquidationPrice: Double,
    val stopLoss: Double = 0.0,
    val takeProfit: Double = 0.0
  )

  private val _actionBanner = MutableStateFlow<String?>(null)
  val actionBanner = _actionBanner.asStateFlow()

  private val _isBusy = MutableStateFlow(false)
  val isBusy = _isBusy.asStateFlow()

  private val orderCoordinator = OrderExecutionCoordinator(
    tradingRepo = tradingRepo,
    featuresRepo = featuresRepo,
    marketRepo = marketRepo,
    notificationDao = notificationDao,
    userId = currentUserId,
    onBanner = { msg -> _actionBanner.value = msg },
    onTradeClosed = { summary ->
      notificationDispatcher?.postTradeClosedNotification(summary, notificationsEnabledState.value)
    },
    onLiveEvent = { phase, title, detail, sym, pos ->
      emitLiveEvent(phase, title, detail, sym, pos)
    }
  )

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
  val keepTrackingEnabledState = prefsStore.keepTrackingEnabledFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
  val scanAllMarketsState = prefsStore.scanAllMarketsFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)
  val scannerCategoryState = prefsStore.scannerCategoryFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), ScannerCategory.FAV)
  val preferredAiProviderState = prefsStore.preferredAiProviderFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AiProviderCatalog.MODE_AUTO)
  val preferredAiModelState = prefsStore.preferredAiModelFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "")
  val allowAiFailoverState = prefsStore.allowAiFailoverFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), true)
  val widgetOrderState = prefsStore.widgetOrderFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), DashboardWidgetIds.DEFAULT_ORDER)
  val hiddenWidgetsState = prefsStore.hiddenWidgetsFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptySet())

  private val _liveEnginePhase = MutableStateFlow("IDLE")
  val liveEnginePhase = _liveEnginePhase.asStateFlow()

  private val _liveActivityFeed = MutableStateFlow<List<LiveEngineEvent>>(emptyList())
  val liveActivityFeed = _liveActivityFeed.asStateFlow()

  private val _lastStrategyGate = MutableStateFlow<StrategyGateResult?>(null)
  val lastStrategyGate = _lastStrategyGate.asStateFlow()

  private val _lastScannedMarketsCount = MutableStateFlow(0)
  val lastScannedMarketsCount = _lastScannedMarketsCount.asStateFlow()

  private val _eligibilityReport = MutableStateFlow<EligibilityReportDto?>(null)
  val eligibilityReport = _eligibilityReport.asStateFlow()

  private val _rankedSelection = MutableStateFlow<RankedSelectionReportDto?>(null)
  val rankedSelection = _rankedSelection.asStateFlow()

  private val _selfDiagnosis = MutableStateFlow<SelfDiagnosisUiModel?>(null)
  val selfDiagnosisState = _selfDiagnosis.asStateFlow()

  private val _workerPerformance = MutableStateFlow<WorkerPerformanceResponse?>(null)
  val workerPerformanceState = _workerPerformance.asStateFlow()

  val performanceSummaryState: StateFlow<PerformanceSummary> = combine(
    combine(tradesState, _workerPerformance, positionsState) { t, wp, p -> Triple(t, wp, p) },
    combine(strategiesState, backtestsState, tradingConfigState) { s, bt, c -> Triple(s, bt, c) }
  ) { (tState, workerPerf, posState), (stratState, btState, cfgState) ->
    val tradesList = (tState as? UiState.Success)?.data.orEmpty()
    val posList = (posState as? UiState.Success)?.data.orEmpty()
    val stratList = (stratState as? UiState.Success)?.data.orEmpty()
    val btList = (btState as? UiState.Success)?.data.orEmpty()
    val cfg = (cfgState as? UiState.Success)?.data
    PerformanceAnalyticsCalculator.compute(
      trades = tradesList,
      workerTrades = workerPerf?.closedTrades.orEmpty(),
      positions = posList,
      strategies = stratList,
      backtests = btList,
      startingCapitalUsdt = cfg?.allocatedCapitalUsdt ?: 0.0
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), PerformanceSummary())

  private val _workerHealthSummary = MutableStateFlow<String?>(null)
  val workerHealthSummary = _workerHealthSummary.asStateFlow()

  private val _workerLatencyMs = MutableStateFlow<Long?>(null)
  val workerLatencyMs = _workerLatencyMs.asStateFlow()

  private val _lastWorkerSyncMs = MutableStateFlow(0L)
  val lastWorkerSyncMs = _lastWorkerSyncMs.asStateFlow()

  private fun recordWorkerSync(startedAtMs: Long, serverTimestampMs: Long = 0L) {
    _workerLatencyMs.value = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
    _lastWorkerSyncMs.value = if (serverTimestampMs > 0L) serverTimestampMs else System.currentTimeMillis()
  }

  private val _binanceDiagnostics = MutableStateFlow<BinanceDiagnosticsResponse?>(null)
  val binanceDiagnostics = _binanceDiagnostics.asStateFlow()

  private val _aiProvidersTestState = MutableStateFlow<AiProvidersTestResponse?>(null)
  val aiProvidersTestState = _aiProvidersTestState.asStateFlow()

  private val _aiTelemetryState = MutableStateFlow<AiTelemetryResponse?>(null)
  val aiTelemetryState = _aiTelemetryState.asStateFlow()

  private val _lastAiGatewayExecution = MutableStateFlow<AiGatewayExecutionSnapshot?>(null)
  private val _backendHealthConfiguredProviders = MutableStateFlow<Map<String, Boolean>>(emptyMap())

  val aiGatewayRuntimeState: StateFlow<AiGatewayRuntimeUiState> = combine(
    combine(preferredAiProviderState, preferredAiModelState, allowAiFailoverState) { p, m, f -> Triple(p, m, f) },
    combine(_aiTelemetryState, _aiProvidersTestState, _lastAiGatewayExecution, _backendHealthConfiguredProviders) { t, pt, ex, cfgMap ->
      AiGatewayInputs(t, pt, ex, cfgMap)
    }
  ) { (prefProv, prefMod, allowFailover), inputs ->
    AiGatewayHealthResolver.resolve(
      requestedModeRaw = prefProv,
      preferredModel = prefMod,
      allowFailover = allowFailover,
      telemetry = inputs.telemetry,
      providersTest = inputs.providersTest,
      lastExecution = inputs.lastExec,
      configuredFallbackMap = inputs.configuredMap
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), AiGatewayRuntimeUiState())

  private data class AiGatewayInputs(
    val telemetry: AiTelemetryResponse?,
    val providersTest: AiProvidersTestResponse?,
    val lastExec: AiGatewayExecutionSnapshot?,
    val configuredMap: Map<String, Boolean>
  )

  private val _hasLocalBinanceCreds = MutableStateFlow(secureBinanceVault?.hasCredentials(currentUserId) == true)
  val hasLocalBinanceCredsState = _hasLocalBinanceCreds.asStateFlow()

  private fun localCredsOrNull(): LocalBinanceCredentials? = secureBinanceVault?.getCredentials(currentUserId)

  private val _selectedSymbol = MutableStateFlow("")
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
                val fee = (pos.notionalUsdt + pos.quantity * livePrice) * feeRate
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
  private var keepTrackingJob: Job? = null
  private var walletSyncJob: Job? = null
  private var activeCycleJob: Job? = null
  private val analysisCycleMutex = Mutex()
  private val diagnosticsVerifyMutex = Mutex()
  @Volatile private var isStartingEngine = false
  @Volatile private var lastAutoVerifiedSignature: String = ""
  @Volatile private var lastAutoVerifiedAtMs: Long = 0L
  private val trackedLivePositions = mutableMapOf<String, TrackedLivePositionMeta>()
  private val recentlyClosedLiveKeys = mutableMapOf<String, Long>()
  private val lastKeepTrackingAdjustMs = mutableMapOf<String, Long>()
  private val ackedWorkerNotificationIds = mutableSetOf<String>()

  init {
    viewModelScope.launch {
      prefsStore.workerTokenFlow.collect { token ->
        NetworkFactory.setWorkerAccessToken(token)
      }
    }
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
    viewModelScope.launch {
      tradingConfigState.collect { cfgState ->
        if (cfgState is UiState.Success) {
          val wl = cfgState.data.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }
          val cur = _selectedSymbol.value
          val activeCat = ScannerCategory.normalize(prefsStore.scannerCategoryFlow.first(), prefsStore.scanAllMarketsFlow.first())
          if (wl.isNotEmpty() && (cur.isBlank() || (activeCat == ScannerCategory.FAV && cur !in wl))) {
            selectSymbolAndInterval(wl.first(), _selectedInterval.value)
          }
        }
      }
    }
    observeBinanceWalletSync()
    observeAutonomousEngineLoop()
    observeKeepTrackingLoop()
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
        val pairs = (cfgState as? UiState.Success)?.data?.watchlistPairs.orEmpty()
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
              cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId),
              keepTrackingEnabled = keepTrackingEnabledState.value
            )
          }
        }
      }
    }
  }

  private fun observeBinanceWalletSync() {
    viewModelScope.launch {
      combine(backendUrlState, profileState, workerTokenState) { url, prof, token ->
        val rawUrl = url.ifBlank { (prof as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }.trim()
        val cleanUrl = NetworkFactory.normalizeWorkerBaseUrl(rawUrl)?.trimEnd('/') ?: rawUrl
        cleanUrl to token.trim()
      }.distinctUntilChanged().collect { (cleanUrl, cleanToken) ->
        NetworkFactory.setWorkerAccessToken(cleanToken)
        if (cleanUrl.isNotBlank()) {
          syncWorkerBinanceStatusInternal()
          refreshPerformanceInternal()
          if (cleanToken.isNotBlank() || !LocalPinSession.isLocalUser(currentUserId)) {
            autoVerifyCloudflareIfNeeded(force = false)
          }
        }
      }
    }
    viewModelScope.launch {
      combine(binanceStatusState, backendUrlState, profileState, hasLocalBinanceCredsState) { st, url, prof, hasLocal ->
        val connected = ((st as? UiState.Success)?.data?.connected == true) || hasLocal
        val cleanUrl = url.ifBlank { (prof as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }
        connected to (cleanUrl.isNotBlank() || hasLocal)
      }.distinctUntilChanged().collect { (connected, canSync) ->
        walletSyncJob?.cancel()
        walletSyncJob = null
        if (connected && canSync) {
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
              if (!_isBusy.value && !analysisCycleMutex.isLocked && !isStartingEngine) {
                runAnalysisCycleInternal(false)
              }
            }
          }
        }
      }
    }
  }

  private fun observeKeepTrackingLoop() {
    viewModelScope.launch {
      combine(keepTrackingEnabledState, engineState, binanceStatusState) { ktEnabled, eng, binSt ->
        val engRunning = (eng as? UiState.Success)?.data?.status == "RUNNING"
        val binConnected = (binSt as? UiState.Success)?.data?.connected == true
        Triple(ktEnabled, engRunning, binConnected)
      }.distinctUntilChanged().collect { (ktEnabled, engRunning, binConnected) ->
        keepTrackingJob?.cancel()
        keepTrackingJob = null
        if (ktEnabled && (engRunning || binConnected)) {
          keepTrackingJob = viewModelScope.launch {
            while (isActive) {
              delay(20_000L)
              runKeepTrackingPass()
            }
          }
        }
      }
    }
  }

  private suspend fun runKeepTrackingPass() {
    if (!keepTrackingEnabledState.value) return
    val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
    val now = System.currentTimeMillis()
    val tickerMap = tickersState.value.associate { it.symbol to it.lastPrice }

    // 1. Paper open positions dynamic indicator reassessment (only when engine is RUNNING)
    if (eng.status == "RUNNING") {
      val openPaper = ((positionsState.value as? UiState.Success)?.data ?: emptyList())
        .filter { it.status == "OPEN" && it.mode == "PAPER" }
      for (pos in openPaper) {
        val lastAdj = lastKeepTrackingAdjustMs[pos.id] ?: 0L
        if (now - lastAdj < 45_000L) continue
        val bars = marketRepo.fetchKlines(pos.symbol, "1h", 75, false) {
          backendFallbackPair() ?: throw IllegalStateException("No proxy")
        }.getOrNull()?.takeIf { it.size >= 25 } ?: continue
        val snap = TechnicalIndicators.analyze(pos.symbol, bars)
        val curPrice = tickerMap[pos.symbol] ?: pos.currentPrice.takeIf { it > 0.0 } ?: snap.lastPrice
        val decision = StrategyGateEvaluator.evaluateKeepTrackingAdjustment(
          positionSide = pos.positionSide,
          entryPrice = pos.entryPrice,
          currentPrice = curPrice,
          currentStopLoss = pos.stopLoss,
          currentTakeProfit = pos.takeProfit,
          snap = snap
        )
        if (decision.action != KeepTrackingAction.HOLD && decision.newStopLoss != null) {
          tradingRepo.updatePositionStopLoss(
            userId = currentUserId,
            positionId = pos.id,
            newStopLoss = decision.newStopLoss,
            newTakeProfit = if (decision.action == KeepTrackingAction.ADJUST_SL_AND_TP) decision.newTakeProfit else null
          ).onSuccess {
            lastKeepTrackingAdjustMs[pos.id] = now
            val msg = "${decision.ruleTag}: ${decision.reason}"
            orderCoordinator.recordNotification("KEEP_TRACKING", "KEEP TRACKING ${pos.symbol} (${pos.positionSide})", msg, pos.symbol)
            notificationDispatcher?.postProtectionAdjustedNotification(
              symbol = pos.symbol,
              positionSide = pos.positionSide,
              newStopLoss = decision.newStopLoss,
              newTakeProfit = decision.newTakeProfit,
              reason = decision.reason,
              notificationsEnabled = notificationsEnabledState.value
            )
            emitLiveEvent("KEEP_TRACKING", "KEEP TRACKING: ${pos.symbol}", msg, pos.symbol, true)
          }
        }
      }
    }

    // 2. Live / Testnet Binance Futures open positions dynamic reassessment
    val binConnected = ((binanceStatusState.value as? UiState.Success)?.data?.connected == true) || localCredsOrNull() != null
    val livePositions = _futuresAccount.value?.positions?.filter { abs(it.positionAmt) > 0.0 }.orEmpty()
    val api = NetworkFactory.createBackendApi(currentBackendUrl())
    val localCreds = localCredsOrNull()
    if (binConnected && (api != null || localCreds != null) && livePositions.isNotEmpty()) {
      val tokens = if (api != null) try { authTokens() } catch (_: Exception) { null } else null
      for (pos in livePositions) {
        val key = "${pos.symbol}_${pos.positionSide}"
        val lastAdj = lastKeepTrackingAdjustMs[key] ?: 0L
        if (now - lastAdj < 60_000L) continue
        val bars = marketRepo.fetchKlines(pos.symbol, "1h", 75, false) {
          if (api != null && tokens != null) api to tokens else throw IllegalStateException("Direct Binance public fallback")
        }.getOrNull()?.takeIf { it.size >= 25 } ?: continue
        val snap = TechnicalIndicators.analyze(pos.symbol, bars)
        val openOrdersForSym = runCatching {
          if (api != null && tokens != null) {
            api.getBinanceOpenOrders(tokens.first, tokens.second, symbol = pos.symbol, market = "FUTURES").orders
          } else {
            throw IllegalStateException("No Worker")
          }
        }.recoverCatching { err ->
          if (localCreds != null && (api == null || tokens == null || DirectBinanceFuturesClient.isWorkerEdgeBlocked(err))) {
            directBinanceClient.getOpenOrders(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, pos.symbol)
          } else {
            emptyList()
          }
        }.getOrElse { emptyList() }
        val tracked = trackedLivePositions[key]
        val existingSlOrder = openOrdersForSym.firstOrNull { it.type.contains("STOP", ignoreCase = true) && !it.type.contains("TAKE_PROFIT", ignoreCase = true) }
        val existingTpOrder = openOrdersForSym.firstOrNull { it.type.contains("TAKE_PROFIT", ignoreCase = true) }
        val existingSl = existingSlOrder?.stopPrice ?: tracked?.stopLoss ?: 0.0
        val existingTp = existingTpOrder?.stopPrice ?: tracked?.takeProfit ?: 0.0
        // Re-verify & restore missing exchange SL/TP brackets if position was opened with SL/TP
        val missingExchangeSl = existingSlOrder == null && (tracked?.stopLoss ?: 0.0) > 0.0
        val missingExchangeTp = existingTpOrder == null && (tracked?.takeProfit ?: 0.0) > 0.0
        if (missingExchangeSl || missingExchangeTp) {
          val restoreReq = UpdateFuturesProtectionRequest(
            symbol = pos.symbol,
            positionSide = pos.positionSide,
            stopLoss = if (missingExchangeSl) tracked?.stopLoss else null,
            takeProfit = if (missingExchangeTp) tracked?.takeProfit else null
          )
          runCatching {
            if (api != null && tokens != null) {
              api.updateFuturesProtection(tokens.first, tokens.second, restoreReq)
            } else {
              throw IllegalStateException("No Worker")
            }
          }.recoverCatching { err ->
            if (localCreds != null && (api == null || tokens == null || DirectBinanceFuturesClient.isWorkerEdgeBlocked(err))) {
              directBinanceClient.updateFuturesProtection(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, restoreReq)
            } else {
              throw err
            }
          }.onSuccess { restored ->
            lastKeepTrackingAdjustMs[key] = now
            emitLiveEvent(
              "KEEP_TRACKING",
              "Bracket Re-Attached: ${pos.symbol}",
              "Verified SL=${restored.protection.stopLoss ?: existingSl} • TP=${restored.protection.takeProfit ?: existingTp}",
              pos.symbol,
              true
            )
          }
        }
        val curPrice = pos.markPrice.takeIf { it > 0.0 } ?: tickerMap[pos.symbol] ?: snap.lastPrice
        val decision = StrategyGateEvaluator.evaluateKeepTrackingAdjustment(
          positionSide = pos.positionSide,
          entryPrice = pos.entryPrice,
          currentPrice = curPrice,
          currentStopLoss = existingSl,
          currentTakeProfit = existingTp,
          snap = snap
        )
        if (decision.action != KeepTrackingAction.HOLD && decision.newStopLoss != null) {
          val updReq = UpdateFuturesProtectionRequest(
            symbol = pos.symbol,
            positionSide = pos.positionSide,
            stopLoss = decision.newStopLoss,
            takeProfit = if (decision.action == KeepTrackingAction.ADJUST_SL_AND_TP) decision.newTakeProfit else null
          )
          val updRes = runCatching {
            if (api != null && tokens != null) {
              api.updateFuturesProtection(tokens.first, tokens.second, updReq)
            } else {
              throw IllegalStateException("No Worker")
            }
          }.recoverCatching { err ->
            if (localCreds != null && (api == null || tokens == null || DirectBinanceFuturesClient.isWorkerEdgeBlocked(err))) {
              directBinanceClient.updateFuturesProtection(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, updReq)
            } else {
              throw err
            }
          }.getOrNull()
          if (updRes != null) {
            lastKeepTrackingAdjustMs[key] = now
            tracked?.let {
              trackedLivePositions[key] = it.copy(
                stopLoss = updRes.protection.stopLoss ?: decision.newStopLoss,
                takeProfit = updRes.protection.takeProfit ?: it.takeProfit
              )
            }
            val msg = "${decision.ruleTag} (${updRes.environment}): ${decision.reason}"
            orderCoordinator.recordNotification("KEEP_TRACKING", "KEEP TRACKING ${pos.symbol} (${pos.positionSide})", msg, pos.symbol)
            notificationDispatcher?.postProtectionAdjustedNotification(
              symbol = pos.symbol,
              positionSide = pos.positionSide,
              newStopLoss = updRes.protection.stopLoss ?: decision.newStopLoss,
              newTakeProfit = updRes.protection.takeProfit,
              reason = decision.reason,
              notificationsEnabled = notificationsEnabledState.value
            )
            emitLiveEvent("KEEP_TRACKING", "KEEP TRACKING: ${pos.symbol}", msg, pos.symbol, true)
          }
        }
      }
    }
    syncWorkerStatusAndNotificationsInternal()
  }

  private suspend fun buildEngineConfigSyncDto(
    cfgOverride: TradingConfig? = null,
    keepTrackingOverride: Boolean? = null,
    scanAllOverride: Boolean? = null,
    liveUnlockedOverride: Boolean? = null,
    scannerCategoryOverride: String? = null
  ): EngineConfigSyncDto {
    val cfg = cfgOverride ?: (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
    val prof = (profileState.value as? UiState.Success)?.data
    val activeStrategies = ((strategiesState.value as? UiState.Success)?.data ?: emptyList()).filter { it.active }
    val effLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)
    val keepTracking = keepTrackingOverride ?: prefsStore.keepTrackingEnabledFlow.first()
    val rawCat = scannerCategoryOverride ?: if (scanAllOverride != null) {
      if (scanAllOverride) ScannerCategory.ALL else ScannerCategory.FAV
    } else {
      prefsStore.scannerCategoryFlow.first()
    }
    val scannerCat = ScannerCategory.normalize(rawCat, scanAllOverride ?: prefsStore.scanAllMarketsFlow.first())
    val scanAll = scannerCat != ScannerCategory.FAV
    val (prefProvider, prefModel, allowFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)
    return EngineConfigSyncDto(
      tradingMode = cfg.tradingMode,
      liveModeUnlocked = liveUnlockedOverride ?: (prof?.liveModeUnlocked == true),
      allocatedCapitalUsdt = cfg.allocatedCapitalUsdt,
      futuresLeverage = effLev,
      noLeverageMode = cfg.noLeverageMode,
      futuresMarginType = cfg.futuresMarginType,
      maxRiskPerTradePct = cfg.maxRiskPerTradePct,
      maxDailyLossPct = cfg.maxDailyLossPct,
      maxOpenPositions = cfg.maxOpenPositions.toInt().coerceIn(1, 20),
      maxExposurePct = cfg.maxExposurePct,
      minRiskRewardRatio = cfg.minRiskRewardRatio,
      minConfidence = aiCfg.minConfidence,
      allowNoTrade = aiCfg.allowNoTrade,
      keepTrackingEnabled = keepTracking,
      scanAllMarkets = scanAll,
      scannerCategory = scannerCat,
      watchlistPairs = cfg.watchlistPairs.take(15),
      strategyRules = activeStrategies.map {
        StrategyRulePromptDto(
          name = it.name,
          symbol = it.symbol,
          timeframe = it.timeframe,
          fastEma = it.fastEma.toInt(),
          slowEma = it.slowEma.toInt(),
          rsiBuyMax = it.rsiBuyMax,
          requireMacd = it.requireMacd,
          requireVwap = it.requireVwap
        )
      },
      preferredProvider = prefProvider,
      preferredModel = prefModel,
      allowProviderFailover = allowFailover
    )
  }

  private suspend fun resolveWorkerAiGatewayPrefs(fallbackModel: String = ""): Triple<String, String, Boolean> {
    val provider = AiProviderCatalog.normalizeMode(prefsStore.preferredAiProviderFlow.first())
    val savedModel = prefsStore.preferredAiModelFlow.first().trim()
    val effectiveModel = when {
      savedModel.isNotBlank() -> savedModel
      provider == AiProviderCatalog.PROVIDER_GEMINI -> AutonomousAiAgent.sanitizeSupportedModel(fallbackModel)
      provider == AiProviderCatalog.MODE_AUTO -> ""
      else -> AiProviderCatalog.defaultModelFor(provider)
    }
    val allowFailover = prefsStore.allowAiFailoverFlow.first()
    return Triple(provider, effectiveModel, allowFailover)
  }

  private suspend fun syncEngineConfigToWorker(
    cfgOverride: TradingConfig? = null,
    keepTrackingOverride: Boolean? = null,
    scanAllOverride: Boolean? = null,
    liveUnlockedOverride: Boolean? = null,
    scannerCategoryOverride: String? = null
  ) {
    val pair = backendFallbackPair() ?: return
    val (api, tokens) = pair
    runCatching {
      val t0 = System.currentTimeMillis()
      val dto = buildEngineConfigSyncDto(
        cfgOverride = cfgOverride,
        keepTrackingOverride = keepTrackingOverride,
        scanAllOverride = scanAllOverride,
        liveUnlockedOverride = liveUnlockedOverride,
        scannerCategoryOverride = scannerCategoryOverride
      )
      api.syncEngineConfig(tokens.first, tokens.second, dto)
      recordWorkerSync(t0)
    }
  }

  fun refreshPerformanceNow() = viewModelScope.launch {
    _isBusy.value = true
    try {
      refreshPerformanceInternal()
    } finally {
      _isBusy.value = false
    }
  }

  private suspend fun refreshPerformanceInternal() {
    val pair = backendFallbackPair() ?: return
    val (api, tokens) = pair
    runCatching {
      val t0 = System.currentTimeMillis()
      val perf = api.getPerformance(tokens.first, tokens.second)
      recordWorkerSync(t0, perf.serverTimestampMs)
      _workerPerformance.value = perf
    }
  }

  private suspend fun syncWorkerStatusAndNotificationsInternal() {
    val pair = backendFallbackPair() ?: return
    val (api, tokens) = pair
    val t0 = System.currentTimeMillis()
    val statusRes = runCatching { api.getEngineStatus(tokens.first, tokens.second) }.getOrNull() ?: return
    recordWorkerSync(t0, statusRes.serverTimestampMs)
    statusRes.runtime.lastEligibilityReport?.let { _eligibilityReport.value = it }
    statusRes.runtime.lastRankedSelection?.let { ranked ->
      _rankedSelection.value = ranked
      SelfDiagnosisBuilder.fromPipelineState(ranked, _eligibilityReport.value, _lastStrategyGate.value)?.let {
        _selfDiagnosis.value = it
      }
    }
    var closedTradeReceived = false
    val newIds = mutableListOf<String>()
    for (notif in statusRes.pendingNotifications) {
      if (notif.id.isBlank() || !ackedWorkerNotificationIds.add(notif.id)) continue
      newIds.add(notif.id)
      val tc = notif.tradeClose
      if (tc != null) {
        closedTradeReceived = true
        val closeMode = tc.mode.uppercase().let { if (it in listOf("LIVE", "TESTNET", "PAPER")) it else "TESTNET" }
        val closeSide = if (tc.positionSide.equals("SHORT", ignoreCase = true)) "BUY" else "SELL"
        val exitPx = tc.exitPrice.takeIf { it > 0.0 } ?: tc.entryPrice.takeIf { it > 0.0 } ?: 1.0
        val qty = tc.quantity.takeIf { it > 0.0 } ?: 0.0001
        tradingRepo.recordVerifiedClosedTrade(
          currentUserId,
          TradeRecord(
            userId = currentUserId,
            symbol = tc.symbol,
            side = closeSide,
            mode = closeMode,
            marketCategory = "FUTURES",
            positionSide = tc.positionSide,
            leverage = tc.leverage.toLong().coerceAtLeast(1L),
            orderType = "MARKET",
            quantity = qty,
            price = exitPx,
            notionalUsdt = qty * exitPx,
            feeUsdt = tc.totalFeesUsdt.coerceAtLeast(0.0),
            realizedPnlUsdt = tc.netPnlUsdt,
            binanceOrderId = "CLOSE-${tc.symbol}-${notif.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()}",
            decisionId = "risk_exit",
            status = "FILLED"
          )
        )
        orderCoordinator.notifyTradeCloseSummary(
          TradeCloseSummary(
            symbol = tc.symbol,
            positionSide = tc.positionSide,
            leverage = tc.leverage.coerceAtLeast(1),
            mode = tc.mode,
            entryPrice = tc.entryPrice,
            exitPrice = tc.exitPrice,
            quantity = tc.quantity,
            netPnlUsdt = tc.netPnlUsdt,
            roePct = tc.roePct,
            totalFeesUsdt = tc.totalFeesUsdt,
            durationMs = tc.durationMs.coerceAtLeast(1000L),
            closingReason = tc.closingReason
          )
        )
        emitLiveEvent("CLOSED", notif.title.ifBlank { "Closed ${tc.symbol}" }, notif.body, tc.symbol, tc.netPnlUsdt >= 0.0)
      } else {
        orderCoordinator.recordNotification(notif.category, notif.title, notif.body, notif.symbol)
        emitLiveEvent(notif.category, notif.title, notif.body, notif.symbol, !notif.title.contains("SKIPPED", true))
      }
    }
    if (newIds.isNotEmpty()) {
      runCatching { api.ackNotifications(tokens.first, tokens.second, AckNotificationsRequest(newIds)) }
    }
    if (closedTradeReceived || _workerPerformance.value == null) {
      refreshPerformanceInternal()
    }
  }

  private fun startLiveMarketPolling() {
    viewModelScope.launch {
      var counter = 0
      while (isActive) {
        val pairs = (tradingConfigState.value as? UiState.Success)?.data?.watchlistPairs.orEmpty()
        val wsActive = marketRepo.isWebSocketConnected.value
        if (pairs.isNotEmpty() && (!wsActive || counter % 3 == 0)) {
          marketRepo.refreshTickers(pairs, false) {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }
        }
        val activeSym = _selectedSymbol.value
        if (counter % 2 == 0 && activeSym.isNotBlank()) {
          toolsCoordinator.refreshOrderBookOnly(activeSym)
        }
        if (counter % 8 == 0) {
          marketRepo.fetchExplorerMarkets {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }
          toolsCoordinator.refreshFundingRates()
        }
        if (activeSym.isNotBlank() && (!wsActive || counter % 4 == 0)) {
          marketRepo.fetchKlines(activeSym, _selectedInterval.value, 140, false) {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL")
          }.onSuccess { bars ->
            _candles.value = bars
            if (bars.isNotEmpty()) {
              _indicatorSnapshot.value = TechnicalIndicators.analyze(activeSym, bars)
              toolsCoordinator.updateVolatilityForCandles(activeSym, _selectedInterval.value, bars)
            }
          }
        }
        counter++
        delay(if (wsActive) 4_000L else 3_000L)
      }
    }
  }

  private suspend fun authTokens(): Pair<String, String?> {
    val workerToken = workerTokenState.value.trim().ifBlank { prefsStore.workerTokenFlow.first().trim() }
    if (workerToken.isNotBlank()) {
      NetworkFactory.setWorkerAccessToken(workerToken)
    }
    val user = if (AutonomousAiAgent.isFirebaseAiAvailable()) {
      try { Firebase.auth.currentUser } catch (_: Exception) { null }
    } else null
    if (user != null) {
      val idToken = try { user.getIdToken(false).await()?.token } catch (_: Exception) { null }
      if (!idToken.isNullOrBlank()) {
        val appCheckToken = try { FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token } catch (_: Exception) { null }
        return "Bearer $idToken" to appCheckToken
      }
    }
    if (workerToken.isNotBlank()) {
      return "Bearer $workerToken" to null
    }
    if (LocalPinSession.isLocalUser(currentUserId)) {
      throw IllegalStateException("Worker Access Token required in Settings (matching Cloudflare WORKER_ACCESS_TOKEN) when using PIN 1995.")
    }
    throw IllegalStateException("Sign in with Google or set Worker Access Token in Settings.")
  }

  private fun currentBackendUrl(): String {
    val raw = backendUrlState.value.ifBlank { (profileState.value as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }
    return NetworkFactory.normalizeWorkerBaseUrl(raw)?.trimEnd('/') ?: raw.trim()
  }

  private suspend fun backendFallbackPair(): Pair<NemotradeBackendApi, Pair<String, String?>>? {
    val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: return null
    val tokens = try { authTokens() } catch (_: Exception) { return null }
    return api to tokens
  }

  private suspend fun syncWorkerBinanceStatusInternal() {
    var restoredFromWorker = false
    try {
      val pair = backendFallbackPair()
      if (pair != null) {
        val (api, tokens) = pair
        val st = api.getBinanceStatus(tokens.first, tokens.second)
        if (st.connected) {
          val mapped = BinanceStatus(
            userId = currentUserId,
            connected = true,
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
          restoredFromWorker = true
        }
      }
    } catch (_: Exception) {
    }
    if (!restoredFromWorker) {
      val local = localCredsOrNull()
      if (local != null) {
        val mapped = BinanceStatus(
          userId = currentUserId,
          connected = true,
          environment = local.environment,
          maskedApiKey = DirectBinanceFuturesClient.maskApiKey(local.apiKey),
          spotPermissionVerified = false,
          futuresPermissionVerified = true,
          withdrawalsDisabledVerified = true,
          lastSyncMessage = "USD-M Futures ${local.environment} linked via Android Keystore (Edge-WAF Shield Ready)."
        )
        _workerBinanceStatus.value = mapped
        if (LocalPinSession.isLocalUser(currentUserId)) {
          LocalPinTradingStore.updateBinanceStatus(mapped)
        }
      }
    }
  }

  fun refreshMarketsNow() {
    viewModelScope.launch {
      val pairs = (tradingConfigState.value as? UiState.Success)?.data?.watchlistPairs.orEmpty()
      if (pairs.isNotEmpty()) {
        marketRepo.refreshTickers(pairs, false) { backendFallbackPair() ?: throw IllegalStateException("No proxy URL") }
          .onFailure { _actionBanner.value = formatNetworkThrowable(it) }
      }
      val activeSym = _selectedSymbol.value.ifBlank { pairs.firstOrNull().orEmpty() }
      toolsCoordinator.refreshExplorerAndTerminalBook(activeSym)
      if (activeSym.isNotBlank()) {
        loadChartForSymbol(activeSym, _selectedInterval.value)
      }
      refreshEligibilityInternal()
    }
  }

  fun checkOrderEligibilityNow() = viewModelScope.launch {
    _isBusy.value = true
    try {
      val report = refreshEligibilityInternal()
      if (report != null) {
        _actionBanner.value = report.summaryReason
      } else {
        _actionBanner.value = "Unable to evaluate market eligibility yet (waiting for live Futures prices)."
      }
    } finally {
      _isBusy.value = false
    }
  }

  private fun computeEffectiveAvailableUsdt(cfg: TradingConfig): Double {
    val liveAvail = _futuresAccount.value?.availableBalance
      ?: _binanceBalances.value.find { it.asset.equals("USDT", ignoreCase = true) }?.free
    return if (cfg.tradingMode != "PAPER" && liveAvail != null) {
      if (cfg.allocatedCapitalUsdt > 0.0) minOf(cfg.allocatedCapitalUsdt, liveAvail) else liveAvail
    } else {
      cfg.allocatedCapitalUsdt
    }
  }

  private fun resolveMarketDataEnv(cfg: TradingConfig): String =
    when (cfg.tradingMode) {
      "TESTNET" -> "TESTNET"
      "LIVE", "PAPER" -> "MAINNET"
      else -> "MAINNET"
    }

  private suspend fun resolveSymbolFiltersForEnv(env: String): Map<String, DirectBinanceFuturesClient.PublicSymbolFilterSummary> {
    return withTimeoutOrNull(5_000L) {
      runCatching { directBinanceClient.getAllSymbolFilters(env) }.getOrDefault(emptyMap())
    } ?: emptyMap()
  }

  private suspend fun refreshEligibilityInternal(): EligibilityReportDto? {
    if (analysisCycleMutex.isLocked && _eligibilityReport.value != null) {
      return _eligibilityReport.value
    }
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
    val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
    val liveOpenSyms = (
      openPos.map { it.symbol } +
        _futuresAccount.value?.positions?.filter { abs(it.positionAmt) > 0.0 }?.map { it.symbol }.orEmpty()
      ).distinct()
    val binEnv = resolveMarketDataEnv(cfg)
    val scannerCat = ScannerCategory.normalize(prefsStore.scannerCategoryFlow.first(), prefsStore.scanAllMarketsFlow.first())
    val scanAll = scannerCat != ScannerCategory.FAV
    val cleanWatchlist = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct()
    val effectiveAvail = computeEffectiveAvailableUsdt(cfg)
    val hasLiveAcctBalance = cfg.tradingMode != "PAPER" &&
      (_futuresAccount.value != null || _binanceBalances.value.any { it.asset.equals("USDT", ignoreCase = true) })
    val effectiveUsedMargin = if (hasLiveAcctBalance) 0.0 else eng.allocatedUsedUsdt
    val effectiveLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)

    if (!scanAll && cleanWatchlist.isEmpty()) {
      val emptyRep = EligibilityReportDto(
        eligibleCount = 0,
        totalChecked = 0,
        availableUsdt = (effectiveAvail - effectiveUsedMargin).coerceAtLeast(0.0),
        configuredLeverage = effectiveLev,
        noLeverageMode = cfg.noLeverageMode,
        maxRiskPerTradePct = cfg.maxRiskPerTradePct,
        maxExposurePct = cfg.maxExposurePct,
        lowestMinRequiredCapitalUsdt = 0.0,
        summaryReason = "No Watchlist markets selected. Star at least one USD-M Futures pair in Markets Favorites.",
        results = emptyList(),
        checkedAtMs = System.currentTimeMillis()
      )
      _eligibilityReport.value = emptyRep
      _selfDiagnosis.value = SelfDiagnosisUiModel(
        source = "SCANNER",
        errorCode = "WATCHLIST_EMPTY",
        summary = emptyRep.summaryReason,
        detail = "Favorites mode scans only starred Watchlist pairs.",
        actionLabel = "Star a pair in Markets Favorites or switch scanner filter to All / Gainers / Hot."
      )
      return emptyRep
    }

    val explorerList = explorerTickersState.value.ifEmpty {
      withTimeoutOrNull(3_500L) { marketRepo.fetchExplorerMarkets().getOrNull() } ?: emptyList()
    }
    if (!scanAll && cleanWatchlist.any { w -> explorerList.none { it.symbol.equals(w, true) } && tickersState.value.none { it.symbol.equals(w, true) } }) {
      withTimeoutOrNull(3_500L) {
        marketRepo.refreshTickers(cleanWatchlist, binEnv == "TESTNET") {
          backendFallbackPair() ?: throw IllegalStateException("No proxy URL")
        }
      }
    }
    val tickerPool = (explorerList + tickersState.value).associateBy { it.symbol.uppercase() }
    val scanList = if (scanAll) {
      val categoryTickers = ScannerCategory.filterAndRankTickers(
        category = scannerCat,
        allTickers = explorerList,
        watchlist = cleanWatchlist,
        limit = 180
      ).map { it.symbol.uppercase() }
      if (scannerCat == ScannerCategory.ALL) {
        (cleanWatchlist + listOf(_selectedSymbol.value.uppercase()).filter { it.isNotBlank() } + categoryTickers)
          .distinct()
          .take(180)
      } else {
        categoryTickers.distinct().take(180)
      }
    } else {
      cleanWatchlist.take(15)
    }
    val filtersMap = resolveSymbolFiltersForEnv(binEnv)
    val selectedAtrPct = _indicatorSnapshot.value?.atrPct ?: 1.2
    val inputs = scanList.mapNotNull { sym ->
      val px = tickerPool[sym]?.lastPrice
        ?: if (sym == _selectedSymbol.value) _indicatorSnapshot.value?.lastPrice else null
      val validPx = px?.takeIf { it > 0.0 } ?: return@mapNotNull null
      val f = filtersMap[sym]
      if (f != null && !f.status.equals("TRADING", ignoreCase = true)) return@mapNotNull null
      SymbolEligibilityInput(
        symbol = sym,
        lastPrice = validPx,
        minNotional = f?.minNotional ?: 5.0,
        minQty = f?.minQty ?: 0.0,
        stepSize = f?.stepSize ?: 0.001,
        atrPct = if (sym == _selectedSymbol.value) selectedAtrPct else 1.2,
        quantScore = if (sym == _selectedSymbol.value) (_indicatorSnapshot.value?.quantScore ?: 0.0) else 0.0
      )
    }
    if (inputs.isEmpty()) return null
    val report = MinimumOrderEligibilityChecker.evaluateBatch(
      candidates = inputs,
      cfg = EligibilityAccountConfig(
        availableUsdt = effectiveAvail,
        usedMarginUsdt = effectiveUsedMargin,
        configuredLeverage = effectiveLev,
        noLeverageMode = cfg.noLeverageMode,
        maxRiskPerTradePct = cfg.maxRiskPerTradePct,
        maxExposurePct = cfg.maxExposurePct,
        openSymbols = liveOpenSyms
      )
    )
    _eligibilityReport.value = report
    SelfDiagnosisBuilder.fromPipelineState(_rankedSelection.value, report, _lastStrategyGate.value)?.let {
      _selfDiagnosis.value = it
    }
    return report
  }

  fun selectSymbolAndInterval(symbol: String, interval: String = _selectedInterval.value) {
    _selectedSymbol.value = symbol
    _selectedInterval.value = interval
    loadChartForSymbol(symbol, interval)
    viewModelScope.launch { toolsCoordinator.refreshOrderBookOnly(symbol) }
  }

  private fun loadChartForSymbol(symbol: String, interval: String) {
    if (symbol.isBlank()) return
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
  fun setKeepTrackingEnabled(enabled: Boolean) = viewModelScope.launch {
    prefsStore.setKeepTrackingEnabled(enabled)
    syncEngineConfigToWorker(keepTrackingOverride = enabled)
    emitLiveEvent(
      "KEEP_TRACKING",
      if (enabled) "KEEP TRACKING Enabled" else "KEEP TRACKING Paused",
      if (enabled) "Monitoring open positions in real time for Breakeven Lock, ATR Trailing SL & Momentum Guard."
      else "Automatic SL/TP protection adjustments paused.",
      "",
      enabled
    )
    _actionBanner.value = if (enabled) "KEEP TRACKING activated for real-time SL/TP protection." else "KEEP TRACKING paused."
  }
  fun setScanAllMarkets(enabled: Boolean) =
    setScannerCategory(if (enabled) ScannerCategory.ALL else ScannerCategory.FAV)

  fun setScannerCategory(category: String) = viewModelScope.launch {
    val norm = ScannerCategory.normalize(category)
    prefsStore.setScannerCategory(norm)
    syncEngineConfigToWorker(
      scanAllOverride = (norm != ScannerCategory.FAV),
      scannerCategoryOverride = norm
    )
    val cfg = (tradingConfigState.value as? UiState.Success)?.data
    if (norm == ScannerCategory.FAV && cfg != null) {
      val cleanWl = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }
      if (cleanWl.isNotEmpty() && _selectedSymbol.value !in cleanWl) {
        selectSymbolAndInterval(cleanWl.first(), _selectedInterval.value)
      }
    }
    refreshEligibilityInternal()
    val running = (engineState.value as? UiState.Success)?.data?.status == "RUNNING"
    if (running && !isStartingEngine && !analysisCycleMutex.isLocked) {
      activeCycleJob?.cancel()
      activeCycleJob = viewModelScope.launch {
        runAnalysisCycleInternal(showBanner = false, overrideStatus = "RUNNING")
      }
    }
    _actionBanner.value = "Scanner & AI Engine synchronized to: ${ScannerCategory.label(norm)}"
  }

  private fun emitLiveEvent(phase: String, title: String, detail: String, symbol: String = "", isPositive: Boolean = true) {
    _liveEnginePhase.value = phase
    val ev = LiveEngineEvent(
      id = UUID.randomUUID().toString(),
      timestampMs = System.currentTimeMillis(),
      phase = phase,
      title = title,
      detail = detail,
      symbol = symbol,
      isPositive = isPositive
    )
    _liveActivityFeed.value = (listOf(ev) + _liveActivityFeed.value).take(40)
  }
  fun saveBackendUrl(url: String) = viewModelScope.launch {
    val trimmed = url.trim()
    if (trimmed.isBlank()) {
      prefsStore.setBackendUrl("")
      tradingRepo.updateUserSettings(currentUserId, backendBaseUrl = "")
      _workerHealthSummary.value = null
      _actionBanner.value = "Cloudflare Worker URL cleared."
      return@launch
    }
    val normalized = NetworkFactory.normalizeWorkerBaseUrl(trimmed)?.trimEnd('/')
    if (normalized == null) {
      Log.w("TradingVM", "Rejected invalid Worker URL input: $trimmed")
      _actionBanner.value = "Invalid Worker URL. Enter HTTPS endpoint (e.g. https://nemotrade-ai-worker.<name>.workers.dev)."
      return@launch
    }
    prefsStore.setBackendUrl(normalized)
    tradingRepo.updateUserSettings(currentUserId, backendBaseUrl = normalized)
    _actionBanner.value = "Cloudflare Worker URL saved ($normalized). Verifying connection..."
    lastAutoVerifiedSignature = ""
    autoVerifyCloudflareIfNeeded(force = true)
  }

  fun saveWorkerToken(token: String) = viewModelScope.launch {
    val clean = token.trim()
    NetworkFactory.setWorkerAccessToken(clean)
    prefsStore.setWorkerToken(clean)
    if (clean.isNotBlank() && currentBackendUrl().isNotBlank()) {
      syncWorkerBinanceStatusInternal()
      lastAutoVerifiedSignature = ""
      autoVerifyCloudflareIfNeeded(force = true)
    }
    _actionBanner.value = if (clean.isBlank()) "Worker Access Token cleared." else "Worker Access Token saved securely. Verifying Worker..."
  }

  fun autoVerifyCloudflareIfNeeded(force: Boolean = false) = viewModelScope.launch {
    val url = currentBackendUrl()
    if (url.isBlank()) return@launch
    val token = workerTokenState.value.trim().ifBlank { prefsStore.workerTokenFlow.first().trim() }
    val sig = "$url|$token"
    val now = System.currentTimeMillis()
    if (!force && sig == lastAutoVerifiedSignature && (now - lastAutoVerifiedAtMs) < 30_000L && _binanceDiagnostics.value != null) {
      return@launch
    }
    if (diagnosticsVerifyMutex.isLocked) return@launch
    diagnosticsVerifyMutex.withPermitOrTry(
      onRun = {
        lastAutoVerifiedSignature = sig
        lastAutoVerifiedAtMs = System.currentTimeMillis()
        testBackendHealthInternal(showBanner = false)
        runBinanceDiagnosticsInternal(requestedEnv = null, showBanner = false)
      }
    )
  }

  private suspend inline fun Mutex.withPermitOrTry(crossinline onRun: suspend () -> Unit) {
    if (tryLock()) {
      try {
        onRun()
      } finally {
        unlock()
      }
    }
  }

  fun testBackendHealth() = viewModelScope.launch {
    _isBusy.value = true
    try {
      testBackendHealthInternal(showBanner = true)
    } finally {
      _isBusy.value = false
    }
  }

  private suspend fun testBackendHealthInternal(showBanner: Boolean) {
    try {
      val cleanUrl = currentBackendUrl()
      val api = NetworkFactory.createBackendApi(cleanUrl) ?: run {
        _workerHealthSummary.value = "Invalid URL. Must start with https:// (e.g. https://nemotrade-ai-worker.<name>.workers.dev)."
        if (showBanner) _actionBanner.value = "Enter a valid HTTPS Cloudflare Worker URL."
        return
      }
      val t0 = System.currentTimeMillis()
      val health = api.getHealth()
      recordWorkerSync(t0, health.serverTimestampMs)
      health.aiProvidersConfigured?.let { cfgMap ->
        _backendHealthConfiguredProviders.value = mapOf(
          AiProviderCatalog.PROVIDER_GROQ to cfgMap.groq,
          AiProviderCatalog.PROVIDER_OPENROUTER to cfgMap.openrouter,
          AiProviderCatalog.PROVIDER_SAMBANOVA to cfgMap.sambaNova,
          AiProviderCatalog.PROVIDER_GEMINI to cfgMap.gemini
        )
      }
      val rttMs = _workerLatencyMs.value ?: 0L
      Log.i("TradingVM", "Worker /health OK (${rttMs}ms): colo=${health.colo}, gemini=${health.geminiConfigured}, tokenSet=${health.workerTokenConfigured}, kv=${health.kvBound}")
      var authOk = false
      val authDiag = try {
        val (b, ac) = authTokens()
        val st = api.getBinanceStatus(b, ac)
        authOk = true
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
        Log.w("TradingVM", "Worker auth probe failed during health check: ${authErr.message}")
        "Auth=FAILED (${formatNetworkThrowable(authErr)})"
      }

      val aiDiag = if (authOk) {
        try {
          val (b, ac) = authTokens()
          val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
          val (prefProvider, effModel, allowFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)
          val aiRes = api.testAiAgent(b, ac, AiTestRequest(prefProvider, effModel, allowFailover))
          val model = aiRes.aiActiveModel?.takeIf { it.isNotBlank() }
            ?: aiRes.resolvedModel.ifBlank { aiRes.modelUsed }
              .ifBlank { effModel.ifBlank { AiProviderCatalog.defaultModelFor(aiRes.providerUsed.ifBlank { prefProvider }) } }
          val providerLabel = aiRes.aiActiveProvider?.takeIf { it.isNotBlank() }
            ?: aiRes.providerUsed.ifBlank { prefProvider }
          val hostLabel = if (providerLabel == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${providerLabel.lowercase()}"
          _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
            requestedProvider = prefProvider,
            requestedModel = effModel,
            providerUsed = providerLabel,
            modelUsed = model,
            ok = aiRes.ok,
            failoverOccurred = aiRes.failoverOccurred,
            latencyMs = aiRes.latencyMs,
            totalTokens = aiRes.tokenUsage?.totalTokens ?: 0,
            errorMessage = if (aiRes.ok) "" else aiRes.message,
            timestampMs = System.currentTimeMillis(),
            attempts = aiRes.attempts
          )
          tradingRepo.updateAiConfig(
            currentUserId,
            aiCfg.copy(
              modelId = model,
              endpointHost = hostLabel,
              connectionStatus = if (aiRes.ok) "CONNECTED" else "ERROR",
              lastLatencyMs = aiRes.latencyMs
            )
          )
          runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
          if (aiRes.ok) {
            "AI=OK ($providerLabel:$model ${aiRes.latencyMs}ms${if (aiRes.failoverOccurred) " failover" else ""})"
          } else {
            "AI=FAIL (${aiRes.message})"
          }
        } catch (aiErr: Exception) {
          Log.w("TradingVM", "Worker AI Gateway probe failed during health check: ${aiErr.message}")
          "AI=FAIL (${formatNetworkThrowable(aiErr)})"
        }
      } else {
        val anyAi = health.geminiConfigured || health.aiProvidersConfigured?.let { it.groq || it.openrouter || it.sambaNova || it.gemini } == true
        if (anyAi) "AI=AuthBlocked" else "AI=NoSecret"
      }

      val coloSuffix = health.colo.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
      val summary = "OK (${health.runtime.ifBlank { health.service }}$coloSuffix • ${rttMs}ms) | KV=${if (health.kvBound) "Bound" else "Off"} | $authDiag | $aiDiag"
      _workerHealthSummary.value = summary
      if (showBanner) {
        _actionBanner.value = when {
          authOk && aiDiag.startsWith("AI=OK") -> "Cloudflare Worker, Auth & AI Gateway OK (${health.model})"
          authOk -> "Worker & Auth OK, $aiDiag"
          else -> "Worker reachable, $authDiag"
        }
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      Log.e("TradingVM", "Worker /health failed: $msg", e)
      _workerHealthSummary.value = "Health check failed: $msg"
      if (showBanner) _actionBanner.value = msg
    }
  }

  fun runBinanceDiagnostics(requestedEnv: String? = null) = viewModelScope.launch {
    _isBusy.value = true
    try {
      runBinanceDiagnosticsInternal(requestedEnv = requestedEnv, showBanner = true)
    } finally {
      _isBusy.value = false
    }
  }

  private suspend fun runBinanceDiagnosticsInternal(requestedEnv: String? = null, showBanner: Boolean = true) {
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data
      val statusObj = (binanceStatusState.value as? UiState.Success)?.data
      val statusEnv = statusObj?.takeIf { it.connected }?.environment
      val localCreds = localCredsOrNull()
      val binEnv = when {
        requestedEnv.equals("MAINNET", ignoreCase = true) -> "MAINNET"
        requestedEnv.equals("TESTNET", ignoreCase = true) -> "TESTNET"
        !localCreds?.environment.isNullOrBlank() -> localCreds.environment
        !statusEnv.isNullOrBlank() -> statusEnv
        cfg?.tradingMode == "LIVE" -> "MAINNET"
        else -> "TESTNET"
      }

      val cleanUrl = currentBackendUrl()
      val api = NetworkFactory.createBackendApi(cleanUrl)
      var workerDiag: BinanceDiagnosticsResponse? = null
      var workerDiagError: Throwable? = null
      var workerAuthPair: Pair<String, String?>? = null

      if (api != null) {
        try {
          val t0 = System.currentTimeMillis()
          val tokens = authTokens()
          workerAuthPair = tokens
          workerDiag = api.runBinanceDiagnostics(tokens.first, tokens.second, binEnv)
          recordWorkerSync(t0)
          Log.i("TradingVM", "Worker diagnostics succeeded (${_workerLatencyMs.value}ms): colo=${workerDiag.cloudflareColo}, summary=${workerDiag.summary}")
        } catch (e: Exception) {
          workerDiagError = e
          Log.e("TradingVM", "Worker /api/binance/diagnostics failed for $cleanUrl: ${formatNetworkThrowable(e)}", e)
        }
      } else {
        Log.w("TradingVM", "Worker URL missing or invalid during diagnostics: '$cleanUrl'")
      }

      val deviceDiag = directBinanceClient.diagnoseConnectivity(binEnv)

      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      workerDiag?.aiProvidersConfigured?.let { cfgMap ->
        _backendHealthConfiguredProviders.value = mapOf(
          AiProviderCatalog.PROVIDER_GROQ to cfgMap.groq,
          AiProviderCatalog.PROVIDER_OPENROUTER to cfgMap.openrouter,
          AiProviderCatalog.PROVIDER_SAMBANOVA to cfgMap.sambaNova,
          AiProviderCatalog.PROVIDER_GEMINI to cfgMap.gemini
        )
      }
      workerDiag?.aiTelemetry?.let { _aiTelemetryState.value = it }
      if (workerDiag != null) {
        val resolvedRuntime = AiGatewayHealthResolver.resolve(
          requestedModeRaw = preferredAiProviderState.value,
          preferredModel = preferredAiModelState.value,
          allowFailover = allowAiFailoverState.value,
          telemetry = workerDiag.aiTelemetry ?: _aiTelemetryState.value,
          providersTest = _aiProvidersTestState.value,
          lastExecution = _lastAiGatewayExecution.value,
          configuredFallbackMap = _backendHealthConfiguredProviders.value
        )
        val diagGatewayOk = workerDiag.aiGatewayOk ?: resolvedRuntime.gatewayOk
        val activeProv = workerDiag.aiActiveProvider?.takeIf { it.isNotBlank() } ?: resolvedRuntime.activeProvider
        val activeMod = workerDiag.aiActiveModel?.takeIf { it.isNotBlank() }
          ?: resolvedRuntime.activeModel.ifBlank { AiProviderCatalog.defaultModelFor(activeProv) }
        val activeLatency = workerDiag.aiTelemetry?.providers?.get(activeProv)?.lastLatencyMs?.takeIf { it > 0L }
          ?: workerDiag.geminiLatencyMs?.takeIf { it > 0L }
          ?: aiCfg.lastLatencyMs
        val hostLabel = if (activeProv == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${activeProv.lowercase()}"
        val failoverHappened = workerDiag.aiGatewayStatus == "FAILOVER_ACTIVE" ||
          (AiProviderCatalog.normalizeMode(workerDiag.aiGatewayMode) != AiProviderCatalog.MODE_AUTO &&
            AiProviderCatalog.normalizeMode(workerDiag.aiGatewayMode) != activeProv)
        _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
          requestedProvider = preferredAiProviderState.value,
          requestedModel = preferredAiModelState.value,
          providerUsed = activeProv,
          modelUsed = activeMod,
          ok = diagGatewayOk,
          failoverOccurred = failoverHappened,
          latencyMs = activeLatency,
          totalTokens = resolvedRuntime.totalTokensUsed,
          errorMessage = if (diagGatewayOk) "" else (workerDiag.aiSwitchReason ?: resolvedRuntime.switchReason),
          timestampMs = System.currentTimeMillis(),
          attempts = _lastAiGatewayExecution.value?.attempts.orEmpty()
        )
        tradingRepo.updateAiConfig(
          currentUserId,
          aiCfg.copy(
            modelId = activeMod,
            endpointHost = hostLabel,
            connectionStatus = if (diagGatewayOk) "CONNECTED" else "ERROR",
            lastLatencyMs = activeLatency
          )
        )
      }

      val synthesizedChecks: List<DiagnosticCheckDto> = if (workerDiag != null && workerDiag.checks.isNotEmpty()) {
        workerDiag.checks.map { chk ->
          when (chk.key) {
            "MARKET_DATA_CONNECTED" -> if (!chk.ok && deviceDiag.tradingReachable) {
              chk.copy(
                ok = true,
                status = "WARN",
                message = "${chk.message} | Device Direct -> Binance $binEnv REACHABLE.",
                recommendedAction = "Device supplies live candles & snapshots automatically to Worker Gemini AI."
              )
            } else chk
            "BINANCE_AUTHENTICATED", "FUTURES_PERMISSION_ENABLED", "ACCOUNT_BALANCE_SYNCED", "ORDER_EXECUTION_READY" -> {
              if (!chk.ok && localCreds != null && _futuresAccount.value != null) {
                chk.copy(
                  ok = true,
                  status = "WARN",
                  message = "Worker blocked (HTTP ${chk.httpStatus}), but Device Keystore direct $binEnv link is VERIFIED.",
                  recommendedAction = "Direct device fallback is active for balances, orders, SL/TP brackets, and Keep Tracking."
                )
              } else chk
            }
            else -> chk
          }
        }
      } else {
        // Worker diagnostics endpoint failed or Worker URL is unset — probe /health & /api/v1/ai/test-connection
        // so we can surface exact root causes rather than a generic unreachable error.
        val healthProbe = if (api != null) runCatching { api.getHealth() } else null
        val healthOk = healthProbe?.getOrNull()
        val healthErr = healthProbe?.exceptionOrNull()

        val diagHttpCode = (workerDiagError as? retrofit2.HttpException)?.code() ?: 0
        val workerErrText = workerDiagError?.let { formatNetworkThrowable(it) }.orEmpty()

        val cfStatus: String
        val cfMessage: String
        val cfAction: String
        val cfHttp: Int

        when {
          cleanUrl.isBlank() -> {
            cfStatus = "FAIL"
            cfHttp = 0
            cfMessage = "Cloudflare Worker URL is empty in App Settings."
            cfAction = "Open App Settings and save your HTTPS Worker URL (e.g. https://nemotrade-ai-worker.<name>.workers.dev)."
          }
          api == null -> {
            cfStatus = "FAIL"
            cfHttp = 0
            cfMessage = "Invalid Cloudflare Worker URL: '$cleanUrl'."
            cfAction = "Ensure Worker URL starts with https:// in App Settings."
          }
          healthOk == null -> {
            cfStatus = "FAIL"
            cfHttp = (healthErr as? retrofit2.HttpException)?.code() ?: 0
            val causeStr = healthErr?.let { formatNetworkThrowable(it) } ?: workerErrText
            cfMessage = "Worker unreachable at $cleanUrl: $causeStr"
            cfAction = "Verify Worker URL spelling, internet/VPN connectivity, and Cloudflare deployment."
          }
          workerAuthPair == null -> {
            cfStatus = "FAIL"
            cfHttp = 401
            cfMessage = "Worker /health OK (${healthOk.colo.ifBlank { "EDGE" }}), but Android auth missing: $workerErrText"
            cfAction = "Set Worker Access Token in App Settings matching Cloudflare WORKER_ACCESS_TOKEN secret."
          }
          diagHttpCode == 401 || diagHttpCode == 403 -> {
            cfStatus = "FAIL"
            cfHttp = diagHttpCode
            cfMessage = "Worker reachable (${healthOk.colo.ifBlank { "EDGE" }}), auth rejected: $workerErrText"
            cfAction = "Update Worker Access Token in App Settings to match Cloudflare WORKER_ACCESS_TOKEN secret."
          }
          diagHttpCode == 404 -> {
            cfStatus = "FAIL"
            cfHttp = 404
            cfMessage = "Worker reachable (${healthOk.colo.ifBlank { "EDGE" }}), but /api/binance/diagnostics returned HTTP 404 (outdated Worker deployment)."
            cfAction = "Redeploy backend/src/worker.ts via 'npx wrangler deploy' in backend/."
          }
          else -> {
            cfStatus = "FAIL"
            cfHttp = diagHttpCode
            cfMessage = "Worker /health OK (${healthOk.colo.ifBlank { "EDGE" }}), diagnostics failed: $workerErrText"
            cfAction = "Check Cloudflare Worker logs or redeploy latest Worker build."
          }
        }

        // Real AI Gateway probe fallback when Worker /health succeeded & auth exists, or Firebase AI Logic is available
        var geminiOk = AutonomousAiAgent.isFirebaseAiAvailable()
        var geminiStatus = if (geminiOk) "PASS" else "FAIL"
        var geminiHttp = if (geminiOk) 200 else 0
        var geminiComponent = "AI_GATEWAY_ENGINE"
        var geminiMsg = ""
        var geminiAction = "Test AI in AI Agent Config."
        val (diagPrefProvider, diagEffModel, diagFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)

        if (api != null && workerAuthPair != null && healthOk != null &&
          (diagPrefProvider != AiProviderCatalog.PROVIDER_GEMINI || !geminiOk)
        ) {
          val aiAttempt = runCatching {
            api.testAiAgent(
              workerAuthPair.first,
              workerAuthPair.second,
              AiTestRequest(diagPrefProvider, diagEffModel, diagFailover)
            )
          }
          val aiRes = aiAttempt.getOrNull()
          val aiErr = aiAttempt.exceptionOrNull()
          if (aiRes != null && aiRes.ok) {
            val model = aiRes.resolvedModel.ifBlank { aiRes.modelUsed }.ifBlank { diagEffModel.ifBlank { AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId) } }
            val provUsed = aiRes.providerUsed.ifBlank { diagPrefProvider }
            val hostLabel = if (provUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${provUsed.lowercase()}"
            tradingRepo.updateAiConfig(
              currentUserId,
              aiCfg.copy(
                modelId = model,
                endpointHost = hostLabel,
                connectionStatus = "CONNECTED",
                lastLatencyMs = aiRes.latencyMs
              )
            )
            geminiOk = true
            geminiStatus = "PASS"
            geminiHttp = 200
            geminiComponent = aiRes.component ?: "AI_GATEWAY_ENGINE"
            geminiMsg = aiRes.message.ifBlank { "Connected to $provUsed ($model, ${aiRes.latencyMs}ms)" }
            geminiAction = "Ready"
          } else {
            geminiOk = false
            geminiStatus = "FAIL"
            geminiHttp = aiRes?.httpStatus ?: (aiErr as? retrofit2.HttpException)?.code() ?: 502
            geminiComponent = aiRes?.component ?: "AI_GATEWAY_ERROR"
            geminiMsg = aiRes?.message?.takeIf { it.isNotBlank() }
              ?: aiErr?.let { formatNetworkThrowable(it) }
              ?: "AI Gateway connectivity failed."
            geminiAction = "Verify GROQ_API_KEY, OPENROUTER_API_KEY, SAMBANOVA_API_KEY, or GEMINI_API_KEY in Cloudflare Worker Secrets."
            tradingRepo.updateAiConfig(currentUserId, aiCfg.copy(connectionStatus = "ERROR"))
          }
        } else if (geminiOk) {
          val fbRes = runCatching { aiAgent.verifyConnectivity(aiCfg.modelId) }.getOrNull()
          geminiOk = fbRes?.ok == true
          geminiStatus = if (geminiOk) "PASS" else "FAIL"
          geminiHttp = if (geminiOk) 200 else 502
          geminiComponent = "GEMINI_AI_ENGINE"
          geminiMsg = fbRes?.message ?: "Firebase AI Logic check failed."
          geminiAction = if (geminiOk) "Ready" else "Verify Firebase AI Logic setup or Worker AI secrets."
        } else {
          geminiOk = aiCfg.connectionStatus == "CONNECTED"
          geminiStatus = if (geminiOk) "PASS" else "WARN"
          geminiMsg = when {
            geminiOk -> "Gemini AI previously verified (${aiCfg.modelId})."
            cfStatus == "FAIL" -> "Waiting for Cloudflare Worker connection: $cfMessage"
            else -> "Configure Worker URL + Token + GEMINI_API_KEY secret."
          }
          geminiAction = cfAction
        }

        val hasDeviceAuth = localCreds != null && (_futuresAccount.value != null || statusObj?.connected == true)
        val availBal = _futuresAccount.value?.availableBalance ?: realBinanceFreeUsdt.value
        val openPositions = _futuresAccount.value?.positions.orEmpty()
        val hasOpenOrders = if (hasDeviceAuth && openPositions.isNotEmpty() && localCreds != null) {
          runCatching { directBinanceClient.getOpenOrders(localCreds.apiKey, localCreds.apiSecret, localCreds.environment) }.getOrDefault(emptyList())
        } else emptyList()
        val slOk = hasOpenOrders.any { it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true) }
        val tpOk = hasOpenOrders.any { it.type.contains("TAKE_PROFIT", true) }
        listOf(
          DiagnosticCheckDto("GEMINI_CONNECTED", "GEMINI_CONNECTED", geminiOk, geminiStatus, geminiComponent, geminiHttp, null, geminiMsg, geminiAction),
          DiagnosticCheckDto("CLOUDFLARE_CONNECTED", "CLOUDFLARE_CONNECTED", false, cfStatus, "CLOUDFLARE_WORKER", cfHttp, null, cfMessage, cfAction),
          DiagnosticCheckDto("BINANCE_AUTHENTICATED", "BINANCE_AUTHENTICATED", hasDeviceAuth, if (hasDeviceAuth) "PASS" else "FAIL", "BINANCE_AUTH", if (hasDeviceAuth) 200 else 0, null, if (hasDeviceAuth) "Authenticated via Device Keystore ($binEnv)." else "No verified Binance session.", "Save API Key & Secret in Binance Connection."),
          DiagnosticCheckDto("FUTURES_PERMISSION_ENABLED", "FUTURES_PERMISSION_ENABLED", hasDeviceAuth, if (hasDeviceAuth) "PASS" else "FAIL", "BINANCE_FUTURES_PERMISSIONS", if (hasDeviceAuth) 200 else 0, null, if (hasDeviceAuth) "USD-M Futures verified on device." else "Pending Binance verification.", "Enable Futures permission and disable withdrawals."),
          DiagnosticCheckDto("ACCOUNT_BALANCE_SYNCED", "ACCOUNT_BALANCE_SYNCED", _futuresAccount.value != null, if (_futuresAccount.value != null) "PASS" else "WARN", "BINANCE_FUTURES_ACCOUNT", if (_futuresAccount.value != null) 200 else 0, null, "Available Futures margin: $${"%.4f".format(availBal)} USDT.", "Tap Sync Futures Balances."),
          DiagnosticCheckDto("MARKET_DATA_CONNECTED", "MARKET_DATA_CONNECTED", deviceDiag.tradingReachable, if (deviceDiag.tradingReachable) "PASS" else "FAIL", "BINANCE_MARKET_DATA", deviceDiag.hosts.firstOrNull()?.httpStatus ?: 0, null, if (deviceDiag.tradingReachable) "Device -> Binance $binEnv public endpoints OK." else "Device cannot reach Binance market endpoints.", "Check internet/VPN connectivity."),
          DiagnosticCheckDto("ORDER_EXECUTION_READY", "ORDER_EXECUTION_READY", hasDeviceAuth && deviceDiag.tradingReachable, if (hasDeviceAuth && deviceDiag.tradingReachable) "PASS" else "FAIL", "BINANCE_ORDER_ENGINE", if (hasDeviceAuth) 200 else 0, null, if (hasDeviceAuth) "Direct 12-step Futures order verifier ready." else "Connect API key first.", "Ready when Binance is authenticated."),
          DiagnosticCheckDto("STOP_LOSS_VERIFIED", "STOP_LOSS_VERIFIED", slOk, if (slOk) "PASS" else "WARN", "BINANCE_BRACKET_SL", if (slOk) 200 else 0, null, if (slOk) "STOP_MARKET verified in openOrders." else "Verified automatically on next order with SL.", "Place order with Stop Loss."),
          DiagnosticCheckDto("TAKE_PROFIT_VERIFIED", "TAKE_PROFIT_VERIFIED", tpOk, if (tpOk) "PASS" else "WARN", "BINANCE_BRACKET_TP", if (tpOk) 200 else 0, null, if (tpOk) "TAKE_PROFIT_MARKET verified in openOrders." else "Verified automatically on next order with TP.", "Place order with Take Profit."),
          DiagnosticCheckDto("KEEP_TRACKING_ACTIVE", "KEEP_TRACKING_ACTIVE", keepTrackingEnabledState.value, if (keepTrackingEnabledState.value) "PASS" else "WARN", "KEEP_TRACKING_ENGINE", 200, null, if (keepTrackingEnabledState.value) "Device Keep Tracking loop active." else "Keep Tracking is paused.", "Toggle KEEP TRACKING on Home or Risk.")
        )
      }

      val merged = if (workerDiag != null) {
        workerDiag.copy(
          tradingReachable = workerDiag.tradingReachable || deviceDiag.tradingReachable,
          overallReady = synthesizedChecks.count { it.status == "FAIL" && it.key in setOf("GEMINI_CONNECTED", "BINANCE_AUTHENTICATED", "CLOUDFLARE_CONNECTED") } == 0,
          summary = "${synthesizedChecks.count { it.status == "PASS" }}/10 PASS • ${synthesizedChecks.count { it.status == "WARN" }} WARN",
          checks = synthesizedChecks,
          hosts = workerDiag.hosts + deviceDiag.hosts
        )
      } else {
        deviceDiag.copy(
          overallReady = synthesizedChecks.count { it.status == "FAIL" } == 0,
          summary = "${synthesizedChecks.count { it.status == "PASS" }}/10 PASS (Device Probe)",
          checks = synthesizedChecks
        )
      }
      _binanceDiagnostics.value = merged
      val cfCheck = synthesizedChecks.find { it.key == "CLOUDFLARE_CONNECTED" }
      val gemCheck = synthesizedChecks.find { it.key == "GEMINI_CONNECTED" }
      if (workerDiag != null && cfCheck != null) {
        _workerHealthSummary.value = "${cfCheck.status}: ${cfCheck.message} | Gemini=${gemCheck?.status ?: "?"}"
      }
      if (showBanner) {
        _actionBanner.value = when {
          workerDiag == null && cfCheck != null ->
            "Cloudflare ${cfCheck.status}: ${cfCheck.message}"
          workerDiag?.tradingReachable == true ->
            "Worker (${workerDiag.cloudflareColo}) & Device: ${merged.summary}"
          deviceDiag.tradingReachable && workerDiag != null ->
            "Worker (${workerDiag.cloudflareColo}) Edge-blocked, Device Direct READY (${merged.summary})."
          else ->
            "Diagnostics (${workerDiag?.cloudflareColo ?: "DEVICE"}): ${merged.summary}"
        }
      }
    } catch (e: Exception) {
      val errMsg = formatNetworkThrowable(e)
      Log.e("TradingVM", "runBinanceDiagnosticsInternal crashed: $errMsg", e)
      if (showBanner) _actionBanner.value = errMsg
    }
  }
  fun setLiveModeUnlocked(unlocked: Boolean) = viewModelScope.launch {
    tradingRepo.updateUserSettings(currentUserId, liveModeUnlocked = unlocked)
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val nextCfg = if (!unlocked && cfg.tradingMode == "LIVE") {
      cfg.copy(tradingMode = "PAPER").also { tradingRepo.updateTradingConfig(currentUserId, it) }
    } else cfg
    syncEngineConfigToWorker(cfgOverride = nextCfg, liveUnlockedOverride = unlocked)
    _actionBanner.value = if (unlocked) "Live Autonomous mode unlocked." else "Live mode locked safely."
  }
  fun updateTradingConfig(updated: TradingConfig) = viewModelScope.launch {
    val profile = (profileState.value as? UiState.Success)?.data
    if (updated.tradingMode == "LIVE" && profile?.liveModeUnlocked != true) { _actionBanner.value = "Unlock Live Mode in Capital Management first."; return@launch }
    val futuresCfg = updated.copy(
      marketCategory = "FUTURES",
      futuresLeverage = if (updated.noLeverageMode) 1L else updated.futuresLeverage.coerceIn(1L, 20L)
    )
    tradingRepo.updateTradingConfig(currentUserId, futuresCfg).onSuccess {
      syncEngineConfigToWorker(cfgOverride = futuresCfg)
      refreshEligibilityInternal()
      _actionBanner.value = if (futuresCfg.noLeverageMode) {
        "USD-M Futures settings saved (No Leverage Mode: 1x locked)."
      } else {
        "USD-M Futures trading & risk settings saved."
      }
    }.onFailure { _actionBanner.value = formatNetworkThrowable(it) }
  }

  fun setNoLeverageMode(enabled: Boolean) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val nextLev = if (enabled) 1L else cfg.futuresLeverage.coerceIn(1L, 20L)
      val nextCfg = cfg.copy(
        marketCategory = "FUTURES",
        noLeverageMode = enabled,
        futuresLeverage = nextLev
      )
      tradingRepo.updateTradingConfig(currentUserId, nextCfg).onSuccess {
        syncEngineConfigToWorker(cfgOverride = nextCfg)
        if (enabled && cfg.tradingMode != "PAPER") {
          val targetSym = _selectedSymbol.value.takeIf { it.isNotBlank() } ?: cfg.watchlistPairs.firstOrNull().orEmpty()
          val api = NetworkFactory.createBackendApi(currentBackendUrl())
          val localCreds = localCredsOrNull()
          val connected = ((binanceStatusState.value as? UiState.Success)?.data?.connected == true) || localCreds != null
          if (connected && targetSym.isNotBlank()) {
            runCatching {
              if (api != null) {
                val (b, ac) = authTokens()
                api.setBinanceFuturesLeverage(
                  b,
                  ac,
                  SetFuturesLeverageRequest(
                    symbol = targetSym,
                    leverage = 1,
                    marginType = cfg.futuresMarginType,
                    noLeverageMode = true
                  )
                )
              } else if (localCreds != null) {
                directBinanceClient.setLeverageAndMargin(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, targetSym, 1, cfg.futuresMarginType)
              }
            }
          }
        }
        refreshEligibilityInternal()
        _actionBanner.value = if (enabled) {
          "No Leverage Mode (1x) enabled — leverage locked to 1x with no automatic increases."
        } else {
          "No Leverage Mode disabled (${nextLev}x configured)."
        }
      }.onFailure { _actionBanner.value = formatNetworkThrowable(it) }
    } finally {
      _isBusy.value = false
    }
  }
  fun updateWatchlistPairs(pairs: List<String>) {
    val clean = pairs.map { it.trim().uppercase() }.filter { Regex("^[A-Z0-9]{5,16}$").matches(it) }.distinct().take(15)
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val nextCfg = cfg.copy(watchlistPairs = clean)
    viewModelScope.launch {
      tradingRepo.updateTradingConfig(currentUserId, nextCfg).onSuccess {
        if (clean.isNotEmpty() && _selectedSymbol.value !in clean) {
          selectSymbolAndInterval(clean.first(), _selectedInterval.value)
        }
        syncEngineConfigToWorker(cfgOverride = nextCfg)
        if (clean.isNotEmpty()) {
          marketRepo.refreshTickers(clean, cfg.tradingMode == "TESTNET") {
            backendFallbackPair() ?: throw IllegalStateException("No proxy URL")
          }
        }
        refreshEligibilityInternal()
        _actionBanner.value = if (clean.isEmpty()) {
          "Watchlist cleared. Star at least one USD-M Futures pair in Favorites."
        } else {
          "Watchlist updated: ${clean.joinToString(", ")}."
        }
        val running = (engineState.value as? UiState.Success)?.data?.status == "RUNNING"
        if (running && !isStartingEngine && !analysisCycleMutex.isLocked) {
          activeCycleJob?.cancel()
          activeCycleJob = viewModelScope.launch {
            runAnalysisCycleInternal(showBanner = false, overrideStatus = "RUNNING")
          }
        }
      }
    }
  }
  fun toggleFavoritePair(symbol: String) {
    val cleanSym = symbol.trim().uppercase()
    if (!Regex("^[A-Z0-9]{5,16}$").matches(cleanSym)) return
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val current = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct()
    val updated = if (cleanSym in current) current - cleanSym else (current + cleanSym).distinct().take(15)
    updateWatchlistPairs(updated)
  }
  fun updateAiConfig(updated: AiConfig) = viewModelScope.launch {
    val activeProvider = AiProviderCatalog.normalizeMode(preferredAiProviderState.value)
    val cleanModel = if (activeProvider == AiProviderCatalog.PROVIDER_GEMINI) {
      AutonomousAiAgent.sanitizeSupportedModel(updated.modelId)
    } else {
      updated.modelId.trim()
    }
    val host = if (activeProvider == AiProviderCatalog.PROVIDER_GEMINI && AutonomousAiAgent.isFirebaseAiAvailable() && currentBackendUrl().isBlank()) {
      "firebase-ai-logic"
    } else {
      "worker:${activeProvider.lowercase()}"
    }
    tradingRepo.updateAiConfig(currentUserId, updated.copy(modelId = cleanModel.ifBlank { AiProviderCatalog.defaultModelFor(activeProvider) }, endpointHost = host)).onSuccess {
      syncEngineConfigToWorker()
      _actionBanner.value = "AI Agent configuration saved ($activeProvider${if (cleanModel.isNotBlank()) " • $cleanModel" else ""})."
    }
  }

  fun saveAiGatewayConfig(
    provider: String,
    model: String,
    allowFailover: Boolean,
    updated: AiConfig
  ) = viewModelScope.launch {
    val normProvider = AiProviderCatalog.normalizeMode(provider)
    val cleanModel = when {
      model.trim().isBlank() -> ""
      normProvider == AiProviderCatalog.PROVIDER_GEMINI -> AutonomousAiAgent.sanitizeSupportedModel(model)
      else -> model.trim()
    }
    prefsStore.setPreferredAiGateway(normProvider, cleanModel, allowFailover)
    val displayModel = cleanModel.ifBlank { AiProviderCatalog.defaultModelFor(normProvider) }
    val hostLabel = if (normProvider == AiProviderCatalog.PROVIDER_GEMINI && AutonomousAiAgent.isFirebaseAiAvailable() && currentBackendUrl().isBlank()) {
      "firebase-ai-logic"
    } else {
      "worker:${normProvider.lowercase()}"
    }
    _lastAiGatewayExecution.value = null
    tradingRepo.updateAiConfig(
      currentUserId,
      updated.copy(
        modelId = displayModel,
        endpointHost = hostLabel,
        connectionStatus = "SYNCING"
      )
    ).onSuccess {
      syncEngineConfigToWorker()
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null) {
        val verified = runCatching {
          val (b, ac) = authTokens()
          val wRes = api.testAiAgent(b, ac, AiTestRequest(normProvider, cleanModel, allowFailover))
          val activeProv = wRes.aiActiveProvider?.takeIf { it.isNotBlank() }
            ?: wRes.providerUsed.ifBlank { normProvider }
          val activeMod = wRes.aiActiveModel?.takeIf { it.isNotBlank() }
            ?: wRes.resolvedModel.ifBlank { wRes.modelUsed }.ifBlank { displayModel }
          val resolvedHost = if (activeProv == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${activeProv.lowercase()}"
          _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
            requestedProvider = normProvider,
            requestedModel = cleanModel,
            providerUsed = activeProv,
            modelUsed = activeMod,
            ok = wRes.ok,
            failoverOccurred = wRes.failoverOccurred,
            latencyMs = wRes.latencyMs,
            totalTokens = wRes.tokenUsage?.totalTokens ?: 0,
            errorMessage = if (wRes.ok) "" else wRes.message,
            timestampMs = System.currentTimeMillis(),
            attempts = wRes.attempts
          )
          runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
          tradingRepo.updateAiConfig(
            currentUserId,
            updated.copy(
              modelId = activeMod,
              endpointHost = resolvedHost,
              connectionStatus = if (wRes.ok) "CONNECTED" else "ERROR",
              lastLatencyMs = wRes.latencyMs
            )
          )
          Pair(activeProv, activeMod) to wRes.ok
        }.getOrNull()
        if (verified != null) {
          val (pair, isOk) = verified
          _actionBanner.value = if (isOk) {
            "AI Gateway active: ${pair.first} (${pair.second}) • Failover=${if (allowFailover) "ON" else "OFF"}."
          } else {
            "AI Gateway saved ($normProvider), live check failed — see Provider Matrix."
          }
          return@onSuccess
        }
      }
      _actionBanner.value = "AI Gateway saved: $normProvider ($displayModel) • Failover=${if (allowFailover) "ON" else "OFF"}."
    }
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
      val nextCfg = cfg.copy(allocatedCapitalUsdt = freeUsdt, marketCategory = "FUTURES")
      tradingRepo.updateTradingConfig(currentUserId, nextCfg).onSuccess {
        syncEngineConfigToWorker(cfgOverride = nextCfg)
        _actionBanner.value = "Synced bot capital limit to ${"%.2f".format(freeUsdt)} USDT USD-M Futures margin."
      }
    } finally {
      _isBusy.value = false
    }
  }
  fun resetAllocatedCapitalToZero() = viewModelScope.launch {
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val nextCfg = cfg.copy(allocatedCapitalUsdt = 0.0, marketCategory = "FUTURES")
    tradingRepo.updateTradingConfig(currentUserId, nextCfg).onSuccess {
      syncEngineConfigToWorker(cfgOverride = nextCfg)
      _actionBanner.value = "Capital allocation cleared to $0.00 USDT."
    }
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
        val localCreds = localCredsOrNull()
        val hasExecutionPath = (api != null) || (localCreds != null)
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
          hasCloudBackend = hasExecutionPath,
          leverage = leverage,
          marginType = marginType,
          reduceOnly = reduceOnly,
          executeBackendFuturesOrder = if (!hasExecutionPath) null else { sym, s, typ, notional, lmt, stp, slIn, tpIn, lev, mgn, red ->
            runCatching {
              if (cfg.tradingMode == "LIVE" && prof?.liveModeUnlocked != true) {
                throw IllegalStateException("Unlock Live Mode in Capital Management before placing Live orders.")
              }
              val mappedType = if (typ == "STOP_LIMIT") "STOP" else typ
              val effLev = if (cfg.noLeverageMode) 1 else lev.coerceIn(1, 20)
              val req = BinanceSpotOrderRequest(
                symbol = sym,
                side = s,
                type = mappedType,
                notionalUsdt = notional,
                price = lmt.takeIf { it > 0.0 },
                stopPrice = stp.takeIf { it > 0.0 },
                stopLoss = slIn.takeIf { it > 0.0 && !red },
                takeProfit = tpIn.takeIf { it > 0.0 && !red },
                marketCategory = "FUTURES",
                leverage = effLev,
                marginType = mgn,
                reduceOnly = red,
                noLeverageMode = cfg.noLeverageMode
              )
              val res = executeFuturesOrderWithFallback(api, req)
              fetchBalancesInternal(false)
              val ord = res.order
              val bracketNote = buildString {
                if (ord.stopLossVerified || !ord.stopLossOrderId.isNullOrBlank()) append(" +SL")
                if (ord.takeProfitVerified || !ord.takeProfitOrderId.isNullOrBlank()) append(" +TP")
                if (!ord.bracketWarning.isNullOrBlank()) append(" (${ord.bracketWarning})")
              }
              emitLiveEvent(
                "EXECUTED",
                "Manual ${res.environment} ${ord.side} ${ord.symbol} (${effLev}x)",
                "Qty ${ord.executedQty} @ ${formatCryptoPrice(ord.avgFillPrice)}$bracketNote",
                ord.symbol,
                true
              )
              "${res.environment} FUTURES ${ord.side} ${ord.symbol} ${ord.status} (ID ${ord.orderId} • ${effLev}x)$bracketNote"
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
    if (position.mode != "PAPER") { _actionBanner.value = "Use Portfolio Live Close or STOP AI to close ${position.mode} orders."; return@launch }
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
        orderCoordinator.notifyTradeClosed(
          position = position,
          exitPrice = exitPrice,
          netPnlUsdt = pnl,
          closingReason = "Manual Position Close"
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
      val exitSide = if (pos.positionSide.equals("SHORT", ignoreCase = true) || pos.positionAmt < 0.0) "BUY" else "SELL"
      val res = executeFuturesOrderWithFallback(
        api,
        BinanceSpotOrderRequest(
          symbol = pos.symbol,
          side = exitSide,
          type = "MARKET",
          quantity = abs(pos.positionAmt),
          marketCategory = "FUTURES",
          leverage = pos.leverage,
          marginType = pos.marginType,
          reduceOnly = true
        )
      )
      val liveKey = "${pos.symbol}_${pos.positionSide}"
      val tracked = trackedLivePositions.remove(liveKey)
      recentlyClosedLiveKeys[liveKey] = System.currentTimeMillis()
      val qty = abs(pos.positionAmt)
      val exitPx = res.order.avgFillPrice.takeIf { it > 0.0 }
        ?: pos.markPrice.takeIf { it > 0.0 }
        ?: tickersState.value.find { it.symbol == pos.symbol }?.lastPrice
        ?: pos.entryPrice
      val isShort = pos.positionSide.equals("SHORT", ignoreCase = true) || pos.positionAmt < 0.0
      val grossPnl = if (pos.entryPrice > 0.0 && exitPx > 0.0) {
        if (isShort) (pos.entryPrice - exitPx) * qty else (exitPx - pos.entryPrice) * qty
      } else pos.unrealizedProfit
      val estFees = res.order.commissionTotal.takeIf { it > 0.0 } ?: ((pos.entryPrice + exitPx) * qty * 0.0004)
      val netPnl = grossPnl - estFees
      val margin = pos.isolatedMargin.takeIf { it > 0.0 } ?: (abs(pos.notional) / pos.leverage.coerceAtLeast(1))
      val roePct = if (margin > 0.0) (netPnl / margin) * 100.0 else pos.roePct
      val openedMs = tracked?.openedAtMs ?: System.currentTimeMillis()
      val closeMode = res.environment.ifBlank { cfg.tradingMode }.let { if (it in listOf("LIVE", "TESTNET", "PAPER")) it else "TESTNET" }
      tradingRepo.recordVerifiedClosedTrade(
        currentUserId,
        TradeRecord(
          userId = currentUserId,
          symbol = pos.symbol,
          side = exitSide,
          mode = closeMode,
          marketCategory = "FUTURES",
          positionSide = pos.positionSide,
          leverage = pos.leverage.toLong().coerceAtLeast(1L),
          orderType = "MARKET",
          quantity = qty.takeIf { it > 0.0 } ?: 0.0001,
          price = exitPx.takeIf { it > 0.0 } ?: 1.0,
          notionalUsdt = (qty * exitPx).takeIf { it > 0.0 } ?: 5.0,
          feeUsdt = estFees.coerceAtLeast(0.0),
          realizedPnlUsdt = netPnl,
          binanceOrderId = res.order.orderId.ifBlank { "CLOSE-${pos.symbol}-${System.currentTimeMillis()}" },
          decisionId = "risk_exit",
          status = "FILLED"
        )
      )
      orderCoordinator.notifyTradeCloseSummary(
        TradeCloseSummary(
          symbol = pos.symbol,
          positionSide = pos.positionSide,
          leverage = pos.leverage.coerceAtLeast(1),
          mode = closeMode,
          entryPrice = pos.entryPrice,
          exitPrice = exitPx,
          quantity = qty,
          netPnlUsdt = netPnl,
          roePct = roePct,
          totalFeesUsdt = estFees,
          durationMs = (System.currentTimeMillis() - openedMs).coerceAtLeast(1000L),
          closingReason = "Manual Live Futures Close"
        )
      )
      fetchBalancesInternal(false)
      refreshPerformanceInternal()
      _actionBanner.value = "Closed Binance Futures ${pos.symbol} ${pos.positionSide} (${res.order.status})"
    } catch (e: Exception) {
      _actionBanner.value = formatNetworkThrowable(e)
    } finally { _isBusy.value = false }
  }

  fun setFuturesLeverage(symbol: String, leverage: Int, marginType: String) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      if (cfg.noLeverageMode && leverage > 1) {
        _actionBanner.value = "No Leverage Mode (1x) is active — disable No Leverage Mode before setting >1x."
        return@launch
      }
      val cleanLev = if (cfg.noLeverageMode) 1 else leverage.coerceIn(1, 20)
      val cleanMargin = if (marginType.equals("CROSSED", ignoreCase = true)) "CROSSED" else "ISOLATED"
      val updatedCfg = cfg.copy(futuresLeverage = cleanLev.toLong(), futuresMarginType = cleanMargin)
      tradingRepo.updateTradingConfig(currentUserId, updatedCfg)
      syncEngineConfigToWorker(cfgOverride = updatedCfg)
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val localCreds = localCredsOrNull()
      val connected = ((binanceStatusState.value as? UiState.Success)?.data?.connected == true) || localCreds != null
      if (connected && cfg.tradingMode != "PAPER" && (api != null || localCreds != null)) {
        val levRes = try {
          if (api != null) {
            val (b, ac) = authTokens()
            api.setBinanceFuturesLeverage(
              b,
              ac,
              SetFuturesLeverageRequest(
                symbol = symbol,
                leverage = cleanLev,
                marginType = cleanMargin,
                noLeverageMode = cfg.noLeverageMode
              )
            )
          } else {
            throw IllegalStateException("No Worker")
          }
        } catch (err: Exception) {
          if (localCreds != null && (api == null || !DirectBinanceFuturesClient.isBinanceCredentialRejection(err))) {
            directBinanceClient.setLeverageAndMargin(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, symbol, cleanLev, cleanMargin)
          } else {
            throw err
          }
        }
        val appliedLev = levRes.leverage.coerceAtLeast(1)
        if ((cfg.noLeverageMode || cleanLev == 1) && appliedLev != 1) {
          throw IllegalStateException("Binance leverage sync mismatch on $symbol: requested 1x but exchange applied ${appliedLev}x.")
        }
        fetchBalancesInternal(false)
        _actionBanner.value = "Binance Futures $symbol synced to ${appliedLev}x (${levRes.marginType})."
      } else {
        refreshEligibilityInternal()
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
      val (prefProvider, effModel, allowFailover) = resolveWorkerAiGatewayPrefs(cfg.modelId)
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null && (prefProvider != AiProviderCatalog.PROVIDER_GEMINI || !AutonomousAiAgent.isFirebaseAiAvailable())) {
        val (b, ac) = authTokens()
        val wRes = api.testAiAgent(b, ac, AiTestRequest(prefProvider, effModel, allowFailover))
        val provUsed = wRes.aiActiveProvider?.takeIf { it.isNotBlank() } ?: wRes.providerUsed.ifBlank { prefProvider }
        val model = wRes.aiActiveModel?.takeIf { it.isNotBlank() }
          ?: wRes.resolvedModel.ifBlank { wRes.modelUsed }.ifBlank { effModel.ifBlank { AiProviderCatalog.defaultModelFor(provUsed) } }
        val hostLabel = if (provUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${provUsed.lowercase()}"
        _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
          requestedProvider = prefProvider,
          requestedModel = effModel,
          providerUsed = provUsed,
          modelUsed = model,
          ok = wRes.ok,
          failoverOccurred = wRes.failoverOccurred,
          latencyMs = wRes.latencyMs,
          totalTokens = wRes.tokenUsage?.totalTokens ?: 0,
          errorMessage = if (wRes.ok) "" else (wRes.aiSwitchReason ?: wRes.message),
          timestampMs = System.currentTimeMillis(),
          attempts = wRes.attempts
        )
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = model,
            endpointHost = hostLabel,
            connectionStatus = if (wRes.ok) "CONNECTED" else "ERROR",
            lastLatencyMs = wRes.latencyMs
          )
        )
        runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
        val failoverTag = if (wRes.failoverOccurred) " [failover from ${wRes.requestedProvider}]" else ""
        val tokTag = wRes.tokenUsage?.takeIf { it.totalTokens > 0 }?.let { " • ${it.totalTokens} tok" }.orEmpty()
        _actionBanner.value = wRes.message.ifBlank {
          "Worker AI ${if (wRes.ok) "active" else "failed"}: $provUsed ($model)$failoverTag$tokTag"
        }
      } else if (AutonomousAiAgent.isFirebaseAiAvailable()) {
        val res = aiAgent.verifyConnectivity(effModel.ifBlank { cfg.modelId })
        val resolvedMod = AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId)
        _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
          requestedProvider = AiProviderCatalog.PROVIDER_GEMINI,
          requestedModel = resolvedMod,
          providerUsed = AiProviderCatalog.PROVIDER_GEMINI,
          modelUsed = resolvedMod,
          ok = res.ok,
          failoverOccurred = false,
          latencyMs = res.latencyMs,
          errorMessage = if (res.ok) "" else res.message,
          timestampMs = System.currentTimeMillis()
        )
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = resolvedMod,
            endpointHost = "firebase-ai-logic",
            connectionStatus = if (res.ok) "CONNECTED" else "ERROR",
            lastLatencyMs = res.latencyMs
          )
        )
        _actionBanner.value = res.message
      } else {
        throw IllegalStateException("Configure Cloudflare Worker URL + Worker Access Token in Settings (with GROQ_API_KEY, OPENROUTER_API_KEY, SAMBANOVA_API_KEY, or GEMINI_API_KEY in Worker Secrets).")
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
        requestedProvider = preferredAiProviderState.value,
        requestedModel = preferredAiModelState.value,
        ok = false,
        errorMessage = msg,
        timestampMs = System.currentTimeMillis()
      )
      tradingRepo.updateAiConfig(currentUserId, cfg.copy(connectionStatus = "ERROR"))
      _actionBanner.value = "AI Agent check failed: $msg"
    } finally { _isBusy.value = false }
  }

  fun testAllAiProvidersIndependently() = viewModelScope.launch {
    _isBusy.value = true
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
        ?: throw IllegalStateException("Set your Cloudflare Worker HTTPS URL & Token in Settings first.")
      val (b, ac) = authTokens()
      val t0 = System.currentTimeMillis()
      val res = api.testAiProviders(b, ac, TestAiProvidersRequest())
      recordWorkerSync(t0)
      _aiProvidersTestState.value = res
      res.telemetry?.let { _aiTelemetryState.value = it }
      val resolved = AiGatewayHealthResolver.resolve(
        requestedModeRaw = preferredAiProviderState.value,
        preferredModel = preferredAiModelState.value,
        allowFailover = allowAiFailoverState.value,
        telemetry = res.telemetry ?: _aiTelemetryState.value,
        providersTest = res,
        lastExecution = null,
        configuredFallbackMap = _backendHealthConfiguredProviders.value
      )
      val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val activeProv = res.aiActiveProvider?.takeIf { it.isNotBlank() } ?: resolved.activeProvider
      val activeMod = res.aiActiveModel?.takeIf { it.isNotBlank() } ?: resolved.activeModel
      val gatewayOk = res.aiGatewayOk ?: resolved.gatewayOk
      val activeRes = res.results.firstOrNull { it.provider == activeProv }
      _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
        requestedProvider = preferredAiProviderState.value,
        requestedModel = preferredAiModelState.value,
        providerUsed = activeProv,
        modelUsed = activeMod,
        ok = gatewayOk,
        failoverOccurred = resolved.gatewayStatus == "FAILOVER_ACTIVE",
        latencyMs = activeRes?.latencyMs ?: resolved.lastLatencyMs,
        totalTokens = resolved.totalTokensUsed,
        errorMessage = if (gatewayOk) "" else (res.aiSwitchReason ?: resolved.switchReason),
        timestampMs = System.currentTimeMillis()
      )
      tradingRepo.updateAiConfig(
        currentUserId,
        cfg.copy(
          modelId = activeMod,
          endpointHost = if (activeProv == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${activeProv.lowercase()}",
          connectionStatus = if (gatewayOk) "CONNECTED" else "ERROR",
          lastLatencyMs = activeRes?.latencyMs ?: cfg.lastLatencyMs
        )
      )
      val summaryMsg = res.aiSwitchReason?.takeIf { it.isNotBlank() }
        ?: "AI Providers: ${res.passedCount}/${res.results.size} PASS (${res.configuredCount} configured)"
      _actionBanner.value = summaryMsg
    } catch (e: Exception) {
      _actionBanner.value = "Provider matrix test failed: ${formatNetworkThrowable(e)}"
    } finally {
      _isBusy.value = false
    }
  }

  fun testSingleAiProvider(provider: String, modelOverride: String? = null) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val norm = AiProviderCatalog.normalizeMode(provider)
      if (norm == AiProviderCatalog.MODE_AUTO) {
        testAllAiProvidersIndependently()
        return@launch
      }
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
        ?: throw IllegalStateException("Set your Cloudflare Worker HTTPS URL & Token in Settings first.")
      val (b, ac) = authTokens()
      val t0 = System.currentTimeMillis()
      val cleanModel = modelOverride?.trim()?.takeIf { it.isNotBlank() }
      val res = api.testAiProviders(b, ac, TestAiProvidersRequest(provider = norm, modelId = cleanModel))
      recordWorkerSync(t0)
      res.telemetry?.let { _aiTelemetryState.value = it }

      val singleResult = res.results.firstOrNull()
      val existing = _aiProvidersTestState.value
      if (singleResult != null) {
        val mergedResults = if (existing == null || existing.results.isEmpty()) {
          listOf(singleResult)
        } else {
          val updatedList = existing.results.map { if (it.provider == singleResult.provider) singleResult else it }
          if (updatedList.any { it.provider == singleResult.provider }) updatedList else updatedList + singleResult
        }
        val mergedTest = res.copy(
          results = mergedResults,
          anyOk = mergedResults.any { it.ok },
          passedCount = mergedResults.count { it.ok },
          configuredCount = mergedResults.count { it.configured }
        )
        _aiProvidersTestState.value = mergedTest
        val resolved = AiGatewayHealthResolver.resolve(
          requestedModeRaw = preferredAiProviderState.value,
          preferredModel = preferredAiModelState.value,
          allowFailover = allowAiFailoverState.value,
          telemetry = res.telemetry ?: _aiTelemetryState.value,
          providersTest = mergedTest,
          lastExecution = null,
          configuredFallbackMap = _backendHealthConfiguredProviders.value
        )
        val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
          requestedProvider = preferredAiProviderState.value,
          requestedModel = preferredAiModelState.value,
          providerUsed = resolved.activeProvider,
          modelUsed = resolved.activeModel,
          ok = resolved.gatewayOk,
          failoverOccurred = resolved.gatewayStatus == "FAILOVER_ACTIVE",
          latencyMs = resolved.lastLatencyMs,
          totalTokens = resolved.totalTokensUsed,
          errorMessage = if (resolved.gatewayOk) "" else resolved.switchReason,
          timestampMs = System.currentTimeMillis()
        )
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = resolved.activeModel,
            endpointHost = if (resolved.activeProvider == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${resolved.activeProvider.lowercase()}",
            connectionStatus = if (resolved.gatewayOk) "CONNECTED" else "ERROR",
            lastLatencyMs = resolved.lastLatencyMs.takeIf { it > 0L } ?: cfg.lastLatencyMs
          )
        )
        _actionBanner.value = if (singleResult.ok) {
          "${singleResult.provider}: PASS (${singleResult.resolvedModel.ifBlank { singleResult.modelRequested }} • ${singleResult.latencyMs}ms)"
        } else {
          "${singleResult.provider} ${singleResult.status}: ${singleResult.error.ifBlank { singleResult.message }}"
        }
      }
    } catch (e: Exception) {
      _actionBanner.value = "Provider test failed ($provider): ${formatNetworkThrowable(e)}"
    } finally {
      _isBusy.value = false
    }
  }

  fun refreshAiTelemetry() = viewModelScope.launch {
    val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: return@launch
    runCatching {
      val (b, ac) = authTokens()
      val t0 = System.currentTimeMillis()
      val tel = api.getAiTelemetry(b, ac)
      recordWorkerSync(t0)
      _aiTelemetryState.value = tel
      val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val activeProv = tel.aiActiveProvider?.takeIf { it.isNotBlank() }
      val activeMod = tel.aiActiveModel?.takeIf { it.isNotBlank() }
      if (tel.aiGatewayOk != null && activeProv != null && activeMod != null) {
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = activeMod,
            endpointHost = if (activeProv == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${activeProv.lowercase()}",
            connectionStatus = if (tel.aiGatewayOk) "CONNECTED" else "ERROR"
          )
        )
      }
    }.onFailure { e ->
      _actionBanner.value = "AI telemetry refresh failed: ${formatNetworkThrowable(e)}"
    }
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
        val ctxLev = if (tradingCfg.noLeverageMode) "1x (No Leverage)" else "${tradingCfg.futuresLeverage}x"
        val ctx = "Mode=${tradingCfg.tradingMode}, Market=USD-M FUTURES ($ctxLev ${tradingCfg.futuresMarginType}), Engine=${engine.status}, Capital=${tradingCfg.allocatedCapitalUsdt}, UsedMargin=${engine.allocatedUsedUsdt}, RealFuturesMargin=$futMargin, Focus=${snap?.symbol ?: selectedSymbol.value}, Price=${snap?.lastPrice ?: 0.0}, RSI=${snap?.rsi14?.let { "%.1f".format(it) } ?: "--"}, ADX=${snap?.adx14?.let { "%.1f".format(it) } ?: "--"}, VWAP=${snap?.vwap?.let { formatCryptoPrice(it) } ?: "--"}, Funding=${funding?.let { "%.4f%%".format(it) } ?: "--"}, Bias=${snap?.trendBias ?: "--"}, Regime=${snap?.setupRegime ?: "--"}"

        val (prefProvider, effModel, allowFailover) = resolveWorkerAiGatewayPrefs(cfg.modelId)
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
        if (api != null && (prefProvider != AiProviderCatalog.PROVIDER_GEMINI || !AutonomousAiAgent.isFirebaseAiAvailable())) {
          val (b, ac) = authTokens()
          val res = api.chatWithAi(
            b,
            ac,
            AiChatRequest(
              question = cleanQ,
              contextSummary = ctx,
              history = prev.takeLast(8).map { AiChatHistoryItemDto(it.isUser, it.text) },
              modelId = effModel,
              preferredProvider = prefProvider,
              allowProviderFailover = allowFailover
            )
          )
          runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
          if (res.text.isNotBlank()) {
            val provUsed = res.providerUsed.ifBlank { prefProvider }
            val resolved = res.resolvedModel.ifBlank { res.modelUsed }.ifBlank { effModel }
            _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
              requestedProvider = res.requestedProvider.ifBlank { prefProvider },
              requestedModel = effModel,
              providerUsed = provUsed,
              modelUsed = resolved,
              ok = true,
              failoverOccurred = res.failoverOccurred,
              latencyMs = res.latencyMs,
              totalTokens = res.tokenUsage?.totalTokens ?: 0,
              errorMessage = "",
              timestampMs = System.currentTimeMillis(),
              attempts = res.attempts
            )
            tradingRepo.updateAiConfig(
              currentUserId,
              cfg.copy(
                modelId = resolved.ifBlank { cfg.modelId },
                endpointHost = if (provUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${provUsed.lowercase()}",
                connectionStatus = "CONNECTED",
                lastLatencyMs = res.latencyMs.takeIf { it > 0L } ?: cfg.lastLatencyMs
              )
            )
            val label = buildString {
              append(provUsed)
              if (resolved.isNotBlank()) append(":$resolved")
              if (res.failoverOccurred) append(" [failover]")
            }
            _chatHistory.value = _chatHistory.value + AgentChatMessage("a-${System.currentTimeMillis()}", false, res.text, label)
            _aiStreamState.value = AiStreamState.Success(label, res.text)
          } else {
            _aiStreamState.value = AiStreamState.Error("Empty response from Worker AI Gateway.")
          }
        } else if (AutonomousAiAgent.isFirebaseAiAvailable()) {
          var lastModel = AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId); var lastText = ""
          aiAgent.streamAnalystQuery(cleanQ, ctx, prev, cfg.modelId).collect { (m, txt) ->
            lastModel = m; lastText = txt; _aiStreamState.value = AiStreamState.Streaming(m, txt)
          }
          if (lastText.isNotBlank()) {
            _chatHistory.value = _chatHistory.value + AgentChatMessage("a-${System.currentTimeMillis()}", false, lastText, "GEMINI:$lastModel")
            _aiStreamState.value = AiStreamState.Success("GEMINI:$lastModel", lastText)
          } else _aiStreamState.value = AiStreamState.Error("Empty response.")
        } else {
          throw IllegalStateException("AI Chat requires Cloudflare Worker URL + Worker Access Token in Settings (with GROQ_API_KEY / OPENROUTER_API_KEY / SAMBANOVA_API_KEY / GEMINI_API_KEY) OR Firebase AI.")
        }
      } catch (e: CancellationException) { throw e } catch (e: Exception) { _aiStreamState.value = AiStreamState.Error(formatNetworkThrowable(e)) }
    }
  }

  private suspend fun executeFuturesOrderWithFallback(
    api: NemotradeBackendApi?,
    req: BinanceSpotOrderRequest
  ): PlaceBinanceOrderResponse {
    val localCreds = localCredsOrNull()
    if (api != null) {
      try {
        val (b, ac) = authTokens()
        return api.placeBinanceOrder(b, ac, req)
      } catch (err: Exception) {
        if (localCreds != null && !DirectBinanceFuturesClient.isBinanceCredentialRejection(err)) {
          return directBinanceClient.placeFuturesOrder(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, req)
        }
        throw err
      }
    }
    if (localCreds != null) {
      return directBinanceClient.placeFuturesOrder(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, req)
    }
    throw IllegalStateException("Connect Binance Futures keys or set Cloudflare Worker URL in Settings.")
  }

  fun connectBinanceFutures(apiKey: String, apiSecret: String, env: String) = viewModelScope.launch {
    _isBusy.value = true
    try {
      val cleanKey = apiKey.trim()
      val cleanSecret = apiSecret.trim()
      val normEnv = if (env.equals("MAINNET", ignoreCase = true)) "MAINNET" else "TESTNET"
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      var usedDirectFallback = false
      val res = if (api != null) {
        try {
          val (b, ac) = authTokens()
          api.connectBinance(b, ac, ConnectBinanceRequest(cleanKey, cleanSecret, normEnv))
        } catch (workerErr: Exception) {
          if (!DirectBinanceFuturesClient.isBinanceCredentialRejection(workerErr)) {
            usedDirectFallback = true
            directBinanceClient.verifyAndGetAccount(cleanKey, cleanSecret, normEnv)
          } else {
            throw workerErr
          }
        }
      } else {
        usedDirectFallback = true
        directBinanceClient.verifyAndGetAccount(cleanKey, cleanSecret, normEnv)
      }

      val resolvedEnv = res.environment.ifBlank { normEnv }
      if (secureBinanceVault?.saveCredentials(currentUserId, cleanKey, cleanSecret, resolvedEnv) == true) {
        _hasLocalBinanceCreds.value = true
      }

      _binanceBalances.value = res.balances
      if (res.futuresAccount != null) _futuresAccount.value = res.futuresAccount
      val walletBal = res.futuresAccount?.totalWalletBalance ?: res.balances.sumOf { it.walletBalance }
      val availMargin = res.futuresAccount?.availableBalance ?: (res.balances.find { it.asset.equals("USDT", ignoreCase = true) }?.free ?: 0.0)
      val curCfg = (tradingConfigState.value as? UiState.Success)?.data
      if (curCfg != null && availMargin > 0.0 && curCfg.allocatedCapitalUsdt <= 0.0) {
        tradingRepo.updateTradingConfig(currentUserId, curCfg.copy(allocatedCapitalUsdt = availMargin, marketCategory = "FUTURES"))
      }
      val routeTag = if (usedDirectFallback) "direct device (Edge WAF bypassed)" else "Worker + Keystore"
      val st = BinanceStatus(
        userId = currentUserId,
        connected = res.connected,
        environment = resolvedEnv,
        maskedApiKey = res.maskedApiKey.ifBlank { DirectBinanceFuturesClient.maskApiKey(cleanKey) },
        spotPermissionVerified = res.restrictions?.spotEnabled ?: false,
        futuresPermissionVerified = res.restrictions?.futuresEnabled ?: true,
        withdrawalsDisabledVerified = res.restrictions?.withdrawalsDisabled ?: true,
        walletBalanceUsdt = walletBal,
        availableMarginUsdt = availMargin,
        lastSyncMessage = "USD-M Futures $resolvedEnv verified via $routeTag (${res.maskedApiKey}) • ${"%.2f".format(availMargin)} USDT."
      )
      _workerBinanceStatus.value = st
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(st)
      }
      if (!usedDirectFallback) {
        fetchBalancesInternal(false)
      }
      val modeHint = when {
        resolvedEnv == "MAINNET" && curCfg?.tradingMode == "TESTNET" -> " Unlock & select LIVE on Home to trade real funds."
        resolvedEnv == "TESTNET" && curCfg?.tradingMode == "LIVE" -> " Select TESTNET on Home for Testnet orders."
        else -> ""
      }
      _actionBanner.value = if (usedDirectFallback) {
        "USD-M Futures $resolvedEnv connected directly on device (${"%.2f".format(availMargin)} USDT).$modeHint"
      } else {
        "USD-M Futures $resolvedEnv verified (${res.maskedApiKey}).$modeHint"
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
      _workerBinanceStatus.value = cur.copy(lastSyncMessage = "Connection failed: $msg")
      _actionBanner.value = msg
    } finally { _isBusy.value = false }
  }

  fun syncBinanceBalances() = viewModelScope.launch {
    _isBusy.value = true
    try {
      fetchBalancesInternal(true)
    } finally {
      _isBusy.value = false
    }
  }

  private suspend fun fetchBalancesInternal(showBanner: Boolean) {
    val api = NetworkFactory.createBackendApi(currentBackendUrl())
    val localCreds = localCredsOrNull()
    try {
      var usedDirectFallback = false
      var authPair: Pair<String, String?>? = null
      val res = if (api != null) {
        try {
          val (b, ac) = authTokens()
          authPair = b to ac
          api.getBinanceBalances(b, ac)
        } catch (workerErr: Exception) {
          val canFallback = localCreds != null && !DirectBinanceFuturesClient.isBinanceCredentialRejection(workerErr)
          if (canFallback && localCreds != null) {
            usedDirectFallback = true
            directBinanceClient.getBalancesResponse(localCreds.apiKey, localCreds.apiSecret, localCreds.environment)
          } else if (localCreds == null && DirectBinanceFuturesClient.isWorkerEdgeBlocked(workerErr)) {
            val wafMsg = "Sync blocked by Cloudflare Edge WAF (HTTP 403). Select Futures Mainnet or Testnet below and save your API Key & Secret on device once to bypass Cloudflare."
            val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
            val errStatus = cur.copy(lastSyncMessage = wafMsg)
            _workerBinanceStatus.value = errStatus
            if (LocalPinSession.isLocalUser(currentUserId)) {
              LocalPinTradingStore.updateBinanceStatus(errStatus)
            }
            if (showBanner) {
              _actionBanner.value = wafMsg
            }
            return
          } else {
            throw workerErr
          }
        }
      } else if (localCreds != null) {
        usedDirectFallback = true
        directBinanceClient.getBalancesResponse(localCreds.apiKey, localCreds.apiSecret, localCreds.environment)
      } else {
        val noKeyMsg = "Connect Binance USD-M Futures API keys on device or configure Cloud Backend URL in Settings."
        if (showBanner) _actionBanner.value = noKeyMsg
        return
      }

      _binanceBalances.value = res.balances
      val futAcc = res.futuresAccount ?: runCatching {
        if (!usedDirectFallback && api != null && authPair != null) {
          api.getBinanceFuturesAccount(authPair.first, authPair.second)
        } else if (localCreds != null) {
          directBinanceClient.getFuturesAccount(localCreds.apiKey, localCreds.apiSecret, localCreds.environment)
        } else null
      }.getOrNull()
      if (futAcc != null) {
        _futuresAccount.value = futAcc
        reconcileLivePositionsForNotifications(
          api = if (usedDirectFallback) null else api,
          bearer = authPair?.first,
          appCheck = authPair?.second,
          futAcc = futAcc
        )
      }
      val avail = futAcc?.availableBalance ?: (res.balances.find { it.asset.equals("USDT", ignoreCase = true) }?.free ?: 0.0)
      val wallet = futAcc?.totalWalletBalance ?: res.balances.sumOf { it.walletBalance }
      val curCfg = (tradingConfigState.value as? UiState.Success)?.data
      if (curCfg != null && avail > 0.0 && curCfg.allocatedCapitalUsdt <= 0.0) {
        tradingRepo.updateTradingConfig(currentUserId, curCfg.copy(allocatedCapitalUsdt = avail, marketCategory = "FUTURES"))
      }
      val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
      val resolvedEnv = res.environment.ifBlank { cur.environment.ifBlank { localCreds?.environment ?: "TESTNET" } }
      val viaNote = if (usedDirectFallback) "direct device (Edge WAF bypassed)" else "Worker"
      val updatedStatus = cur.copy(
        connected = true,
        environment = resolvedEnv,
        maskedApiKey = cur.maskedApiKey.ifBlank { localCreds?.let { DirectBinanceFuturesClient.maskApiKey(it.apiKey) }.orEmpty() },
        futuresPermissionVerified = true,
        withdrawalsDisabledVerified = res.restrictions?.withdrawalsDisabled ?: cur.withdrawalsDisabledVerified,
        walletBalanceUsdt = wallet,
        availableMarginUsdt = avail,
        lastSyncMessage = "USD-M Futures $resolvedEnv synced via $viaNote • Avail ${"%.2f".format(avail)} USDT."
      )
      _workerBinanceStatus.value = updatedStatus
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(updatedStatus)
      }
      refreshEligibilityInternal()
      if (showBanner) {
        val count = futAcc?.assets?.size ?: res.balances.size
        val modePrefix = if (usedDirectFallback) "Synced directly on device" else "Synced USD-M Futures"
        _actionBanner.value = "$modePrefix ($count assets, ${"%.2f".format(avail)} USDT available)."
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      val cur = _workerBinanceStatus.value ?: (binanceStatusState.value as? UiState.Success)?.data ?: BinanceStatus(userId = currentUserId)
      val errStatus = cur.copy(lastSyncMessage = "Sync failed: $msg")
      _workerBinanceStatus.value = errStatus
      if (LocalPinSession.isLocalUser(currentUserId)) {
        LocalPinTradingStore.updateBinanceStatus(errStatus)
      }
      if (showBanner) _actionBanner.value = msg
    }
  }

  private suspend fun reconcileLivePositionsForNotifications(
    api: NemotradeBackendApi?,
    bearer: String?,
    appCheck: String?,
    futAcc: BinanceFuturesAccountResponse
  ) {
    val now = System.currentTimeMillis()
    recentlyClosedLiveKeys.entries.removeAll { now - it.value > 60_000L }

    val activePositions = futAcc.positions.filter { abs(it.positionAmt) > 0.0 }
    val activeKeys = mutableSetOf<String>()

    for (pos in activePositions) {
      val key = "${pos.symbol}_${pos.positionSide}"
      activeKeys += key
      val existing = trackedLivePositions[key]
      val qty = abs(pos.positionAmt)
      val margin = pos.isolatedMargin.takeIf { it > 0.0 } ?: (abs(pos.notional) / pos.leverage.coerceAtLeast(1))
      trackedLivePositions[key] = TrackedLivePositionMeta(
        key = key,
        symbol = pos.symbol,
        positionSide = pos.positionSide,
        leverage = pos.leverage.coerceAtLeast(1),
        mode = futAcc.environment.ifBlank { "TESTNET" },
        openedAtMs = existing?.openedAtMs ?: now,
        entryPrice = pos.entryPrice.takeIf { it > 0.0 } ?: (existing?.entryPrice ?: 0.0),
        lastMarkPrice = pos.markPrice.takeIf { it > 0.0 } ?: (existing?.lastMarkPrice ?: pos.entryPrice),
        quantity = qty,
        notionalUsdt = abs(pos.notional).takeIf { it > 0.0 } ?: (qty * pos.entryPrice),
        initialMarginUsdt = margin.coerceAtLeast(0.01),
        lastUnrealizedPnlUsdt = pos.unrealizedProfit,
        liquidationPrice = pos.liquidationPrice,
        stopLoss = existing?.stopLoss ?: 0.0,
        takeProfit = existing?.takeProfit ?: 0.0
      )
    }

    val localCreds = localCredsOrNull()
    val closedMetas = trackedLivePositions.keys.filter { it !in activeKeys }
    for (closedKey in closedMetas) {
      val meta = trackedLivePositions.remove(closedKey) ?: continue
      if (recentlyClosedLiveKeys.containsKey(closedKey)) continue
      val recentTrades = runCatching {
        if (api != null && bearer != null) {
          api.getBinanceTrades(bearer, appCheck, symbol = meta.symbol, limit = 15, market = "FUTURES").trades
        } else throw IllegalStateException("No Worker")
      }.recoverCatching {
        if (localCreds != null) {
          directBinanceClient.getAccountTrades(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, meta.symbol, 15)
        } else emptyList()
      }.getOrElse { emptyList() }
      val exitTrade = recentTrades.lastOrNull { it.time >= meta.openedAtMs - 10_000L }
      val exitPx = exitTrade?.price?.takeIf { it > 0.0 }
        ?: tickersState.value.find { it.symbol == meta.symbol }?.lastPrice
        ?: meta.lastMarkPrice
      val isShort = meta.positionSide.equals("SHORT", ignoreCase = true)
      val grossPnl = if (meta.entryPrice > 0.0 && exitPx > 0.0) {
        if (isShort) (meta.entryPrice - exitPx) * meta.quantity else (exitPx - meta.entryPrice) * meta.quantity
      } else meta.lastUnrealizedPnlUsdt
      val totalFees = recentTrades
        .filter { it.time >= meta.openedAtMs - 10_000L }
        .sumOf { it.commission }
        .takeIf { it > 0.0 } ?: ((meta.entryPrice + exitPx) * meta.quantity * 0.0004)
      val netPnl = grossPnl - totalFees
      val roePct = (netPnl / meta.initialMarginUsdt.coerceAtLeast(0.01)) * 100.0
      val reason = when {
        meta.liquidationPrice > 0.0 && ((isShort && exitPx >= meta.liquidationPrice) || (!isShort && exitPx <= meta.liquidationPrice)) ->
          "Exchange Liquidation Triggered"
        meta.stopLoss > 0.0 && ((isShort && exitPx >= meta.stopLoss * 0.999) || (!isShort && exitPx <= meta.stopLoss * 1.001)) ->
          "Exchange Stop-Loss Triggered"
        meta.takeProfit > 0.0 && ((isShort && exitPx <= meta.takeProfit * 1.001) || (!isShort && exitPx >= meta.takeProfit * 0.999)) ->
          "Exchange Take-Profit Reached"
        else -> "Exchange Position Closed"
      }
      val closeOrderId = exitTrade?.orderId?.takeIf { it.isNotBlank() } ?: "CLOSE-${meta.symbol}-$now"
      val closeSide = if (isShort) "BUY" else "SELL"
      val closeMode = meta.mode.uppercase().let { if (it in listOf("LIVE", "TESTNET", "PAPER")) it else "TESTNET" }
      tradingRepo.recordVerifiedClosedTrade(
        currentUserId,
        TradeRecord(
          userId = currentUserId,
          symbol = meta.symbol,
          side = closeSide,
          mode = closeMode,
          marketCategory = "FUTURES",
          positionSide = meta.positionSide,
          leverage = meta.leverage.toLong().coerceAtLeast(1L),
          orderType = "MARKET",
          quantity = meta.quantity.takeIf { it > 0.0 } ?: 0.0001,
          price = exitPx.takeIf { it > 0.0 } ?: 1.0,
          notionalUsdt = (meta.quantity * exitPx).takeIf { it > 0.0 } ?: 5.0,
          feeUsdt = totalFees.coerceAtLeast(0.0),
          realizedPnlUsdt = netPnl,
          binanceOrderId = closeOrderId,
          decisionId = "risk_exit",
          status = "FILLED"
        )
      )
      orderCoordinator.notifyTradeCloseSummary(
        TradeCloseSummary(
          symbol = meta.symbol,
          positionSide = meta.positionSide,
          leverage = meta.leverage,
          mode = meta.mode,
          entryPrice = meta.entryPrice,
          exitPrice = exitPx,
          quantity = meta.quantity,
          netPnlUsdt = netPnl,
          roePct = roePct,
          totalFeesUsdt = totalFees,
          durationMs = (now - meta.openedAtMs).coerceAtLeast(1000L),
          closingReason = reason
        )
      )
    }
  }

  fun disconnectBinance() = viewModelScope.launch {
    _isBusy.value = true
    try {
      secureBinanceVault?.clearCredentials(currentUserId)
      _hasLocalBinanceCreds.value = false
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      if (api != null) {
        runCatching {
          val (b, ac) = authTokens()
          api.disconnectBinance(b, ac)
        }
      }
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
    if (isStartingEngine) {
      _actionBanner.value = "Starting AI engine, please wait..."
      return@launch
    }
    isStartingEngine = true
    _isBusy.value = true
    val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
    val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
    try {
      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      val prof = (profileState.value as? UiState.Success)?.data
      if (cfg.tradingMode == "LIVE" && prof?.liveModeUnlocked != true) {
        throw IllegalStateException("Unlock Live Mode in Capital Management first.")
      }
      val scannerCatOnStart = ScannerCategory.normalize(prefsStore.scannerCategoryFlow.first(), prefsStore.scanAllMarketsFlow.first())
      val scanAllOnStart = scannerCatOnStart != ScannerCategory.FAV
      val cleanWatchlistOnStart = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct()
      if (!scanAllOnStart && cleanWatchlistOnStart.isEmpty()) {
        _selfDiagnosis.value = SelfDiagnosisUiModel(
          source = "SCANNER",
          errorCode = "WATCHLIST_EMPTY",
          summary = "No valid Watchlist markets selected.",
          detail = "Favorites mode scans only starred Watchlist pairs.",
          actionLabel = "Star a pair in Markets Favorites or switch scanner filter to All / Gainers / Hot."
        )
        throw IllegalStateException("No valid Watchlist markets selected. Star at least one USD-M Futures pair in Markets Favorites before starting AI.")
      }
      val startLevLabel = if (cfg.noLeverageMode) "1x (No Leverage Mode)" else "${cfg.futuresLeverage}x"
      emitLiveEvent("STARTING", "Activating Autonomous Engine", "${cfg.tradingMode} • $startLevLabel • ${ScannerCategory.label(scannerCatOnStart)}", cleanWatchlistOnStart.firstOrNull().orEmpty(), true)
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val localCreds = localCredsOrNull()
      if (api != null) {
        try {
          val (b, ac) = authTokens()
          val syncDto = buildEngineConfigSyncDto(
            cfgOverride = cfg,
            scanAllOverride = scanAllOnStart,
            scannerCategoryOverride = scannerCatOnStart
          )
          val startRes = withTimeout(10_000L) {
            api.startEngine(b, ac, StartEngineRequest(cfg.tradingMode, syncDto))
          }
          if (!startRes.started) {
            throw IllegalStateException(startRes.message.ifBlank { "Unable to start Cloudflare Worker engine." })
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
          isStartingEngine = false
          _isBusy.value = false
          activeCycleJob?.cancel()
          activeCycleJob = viewModelScope.launch {
            withTimeoutOrNull(8_000L) { fetchBalancesInternal(false) }
            syncWorkerStatusAndNotificationsInternal()
            runAnalysisCycleInternal(showBanner = true, overrideStatus = "RUNNING")
          }
          return@launch
        } catch (workerErr: Exception) {
          if (workerErr is CancellationException) throw workerErr
          val canFallbackDirect = (cfg.tradingMode == "PAPER" || localCreds != null) &&
            !DirectBinanceFuturesClient.isBinanceCredentialRejection(workerErr) &&
            !(workerErr is retrofit2.HttpException && workerErr.code() == 401)
          if (!canFallbackDirect) {
            throw workerErr
          }
          // Fall through cleanly to direct device Binance + Worker/Firebase Gemini verification
        }
      }

      if (cfg.tradingMode != "PAPER") {
        val creds = localCreds
          ?: throw IllegalStateException("${cfg.tradingMode} requires Binance API keys saved on device (Binance Connection) because Worker cannot reach Binance.")
        if (cfg.tradingMode == "LIVE" && !creds.environment.equals("MAINNET", ignoreCase = true)) {
          throw IllegalStateException("Device Binance key is TESTNET. Switch mode to TESTNET, or link a MAINNET Futures key.")
        }
        if (cfg.tradingMode == "TESTNET" && !creds.environment.equals("TESTNET", ignoreCase = true)) {
          throw IllegalStateException("Device Binance key is MAINNET. Unlock & switch to LIVE mode (or PAPER) to trade.")
        }
        withTimeout(10_000L) {
          directBinanceClient.verifyAndGetAccount(creds.apiKey, creds.apiSecret, creds.environment)
          fetchBalancesInternal(false)
        }
      }
      val refreshedCfg = (tradingConfigState.value as? UiState.Success)?.data ?: cfg
      if (refreshedCfg.allocatedCapitalUsdt <= 0.0) {
        val hint = if (refreshedCfg.tradingMode == "PAPER") {
          "Set Paper Futures capital in Capital Management before starting."
        } else {
          "INSUFFICIENT BALANCE — TRADE SKIPPED (Synced ${refreshedCfg.tradingMode} Futures margin is $0.00 USDT)."
        }
        throw IllegalStateException(hint)
      }
      val hasWorkerPath = api != null
      val hasFirebaseAi = AutonomousAiAgent.isFirebaseAiAvailable()
      if (!hasFirebaseAi && !hasWorkerPath) {
        throw IllegalStateException("Configure Cloudflare Worker URL + Worker Access Token in Settings (with GEMINI_API_KEY in Cloudflare), OR bundle google-services.json.")
      }
      val refreshRes = withTimeoutOrNull(8_000L) {
        marketRepo.refreshTickers(refreshedCfg.watchlistPairs, false) {
          backendFallbackPair() ?: throw IllegalStateException("No proxy")
        }
      } ?: Result.failure(java.net.SocketTimeoutException("Binance ticker refresh timed out"))
      if (refreshRes.isFailure && tickersState.value.isEmpty()) {
        throw refreshRes.exceptionOrNull() ?: IllegalStateException("Unable to reach Binance market feed.")
      }
      val (startPrefProvider, startEffModel, startFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)
      val aiModelLabel: String
      if (hasWorkerPath && (!hasFirebaseAi || startPrefProvider != AiProviderCatalog.PROVIDER_GEMINI)) {
        val (b, ac) = authTokens()
        val wHealth = withTimeout(10_000L) {
          api!!.testAiAgent(b, ac, AiTestRequest(startPrefProvider, startEffModel, startFailover))
        }
        if (!wHealth.ok) {
          throw IllegalStateException(wHealth.message.ifBlank { "Cloudflare Worker AI Gateway check failed ($startPrefProvider). Verify provider API keys in Worker Secrets." })
        }
        val provUsed = wHealth.providerUsed.ifBlank { startPrefProvider }
        val cleanModel = wHealth.resolvedModel.ifBlank { wHealth.modelUsed }.ifBlank { startEffModel.ifBlank { AiProviderCatalog.defaultModelFor(provUsed) } }
        val hostLabel = if (provUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${provUsed.lowercase()}"
        tradingRepo.updateAiConfig(currentUserId, aiCfg.copy(modelId = cleanModel, endpointHost = hostLabel, connectionStatus = "CONNECTED", lastLatencyMs = wHealth.latencyMs))
        aiModelLabel = "$provUsed:$cleanModel"
      } else {
        val aiHealth = withTimeout(10_000L) { aiAgent.verifyConnectivity(aiCfg.modelId) }
        tradingRepo.updateAiConfig(currentUserId, aiCfg.copy(modelId = AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId), connectionStatus = if (aiHealth.ok) "CONNECTED" else "ERROR", lastLatencyMs = aiHealth.latencyMs))
        aiModelLabel = aiHealth.modelUsed
      }
      val activeMsg = "Direct Device + ${if (hasFirebaseAi) "Firebase" else "Worker"} AI Engine active in ${refreshedCfg.tradingMode} ($aiModelLabel)."
      tradingRepo.updateEngineState(currentUserId, "RUNNING", refreshedCfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount, activeMsg)
      _actionBanner.value = activeMsg
      isStartingEngine = false
      _isBusy.value = false
      activeCycleJob?.cancel()
      activeCycleJob = viewModelScope.launch {
        runAnalysisCycleInternal(showBanner = true, overrideStatus = "RUNNING")
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      emitLiveEvent("BLOCKED", "START AI Blocked", msg, "", false)
      tradingRepo.updateEngineState(
        currentUserId,
        "STOPPED",
        cfg.tradingMode,
        eng.allocatedUsedUsdt,
        eng.dailyPnlUsdt,
        eng.totalRealizedPnlUsdt,
        eng.openPositionsCount,
        eng.cycleCount,
        "START AI blocked: $msg".take(280)
      )
      _actionBanner.value = msg
    } finally {
      isStartingEngine = false
      _isBusy.value = false
    }
  }

  fun stopAiEngine(emergency: Boolean = false) = viewModelScope.launch {
    _isBusy.value = true
    try {
      activeCycleJob?.cancel()
      activeCycleJob = null
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
      val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val workerMsg = if (api != null) {
        withTimeoutOrNull(8_000L) {
          runCatching {
            val (b, ac) = authTokens()
            (if (emergency) api.emergencyStop(b, ac) else api.stopEngine(b, ac)).message
          }.getOrNull()
        }
      } else null

      var realized = 0.0; var remOpen = openPos.size.toLong(); var remUsed = eng.allocatedUsedUsdt
      if (emergency || cfg.stopSafetyPolicy == "CLOSE_ALL_MARKET") {
        val map = tickersState.value.associateBy { it.symbol }
        for (p in openPos.filter { it.mode == "PAPER" }) {
          val exitPx = map[p.symbol]?.lastPrice ?: p.currentPrice
          val statusLabel = if (emergency) "EMERGENCY_CLOSED" else "CLOSED"
          val closeReason = if (emergency) "Emergency Stop Market Exit" else "STOP AI Policy Close"
          tradingRepo.closePositionAndRecordTrade(currentUserId, p, exitPx, statusLabel)
            .onSuccess { pnl ->
              realized += pnl
              remUsed = max(0.0, remUsed - p.effectiveMarginUsdt())
              remOpen = max(0L, remOpen - 1L)
              orderCoordinator.notifyTradeClosed(
                position = p,
                exitPrice = exitPx,
                netPnlUsdt = pnl,
                closingReason = closeReason
              )
            }
        }
      }
      val status = if (emergency) "EMERGENCY_HALT" else "STOPPED"
      val summary = workerMsg?.ifBlank { null } ?: if (emergency) "EMERGENCY STOP triggered." else "STOP AI (${cfg.stopSafetyPolicy})."
      tradingRepo.updateEngineState(currentUserId, status, cfg.tradingMode, remUsed, eng.dailyPnlUsdt + realized, eng.totalRealizedPnlUsdt + realized, remOpen, eng.cycleCount, summary)
      emitLiveEvent(
        "STOPPED",
        if (emergency) "EMERGENCY STOP Activated" else "Autonomous Engine Stopped",
        summary,
        "",
        !emergency
      )
      _actionBanner.value = workerMsg?.ifBlank { null } ?: if (emergency) "EMERGENCY STOP activated." else "Engine stopped."
    } catch (e: Exception) { _actionBanner.value = formatNetworkThrowable(e) } finally { _isBusy.value = false }
  }

  fun analyzeMarketsNow() = viewModelScope.launch {
    if (analysisCycleMutex.isLocked) {
      _actionBanner.value = "Market scan already in progress..."
      return@launch
    }
    _isBusy.value = true
    try { runAnalysisCycleInternal(true) } finally { _isBusy.value = false }
  }

  private suspend fun runAnalysisCycleInternal(showBanner: Boolean, overrideStatus: String? = null) {
    if (!analysisCycleMutex.tryLock()) {
      if (showBanner) _actionBanner.value = "Market scan already in progress..."
      return
    }
    try {
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      val eng = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
      val effectiveStatus = overrideStatus ?: eng.status
      val prof = (profileState.value as? UiState.Success)?.data ?: UserProfile(userId = currentUserId)
      val openPos = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }
      val activeStrategies = ((strategiesState.value as? UiState.Success)?.data ?: emptyList()).filter { it.active }
      val scannerCat = ScannerCategory.normalize(prefsStore.scannerCategoryFlow.first(), prefsStore.scanAllMarketsFlow.first())
      val scanAll = scannerCat != ScannerCategory.FAV
      val cleanWatchlist = cfg.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct()

      if (!scanAll && cleanWatchlist.isEmpty()) {
        val emptyMsg = "No valid Watchlist markets selected. Star at least one USD-M Futures pair in Markets Favorites before scanning."
        _rankedSelection.value = null
        _eligibilityReport.value = EligibilityReportDto(
          eligibleCount = 0,
          totalChecked = 0,
          availableUsdt = computeEffectiveAvailableUsdt(cfg),
          configuredLeverage = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20),
          noLeverageMode = cfg.noLeverageMode,
          maxRiskPerTradePct = cfg.maxRiskPerTradePct,
          maxExposurePct = cfg.maxExposurePct,
          lowestMinRequiredCapitalUsdt = 0.0,
          summaryReason = emptyMsg,
          results = emptyList(),
          checkedAtMs = System.currentTimeMillis()
        )
        _selfDiagnosis.value = SelfDiagnosisUiModel(
          source = "SCANNER",
          errorCode = "WATCHLIST_EMPTY",
          summary = "No Watchlist pairs selected in Favorites mode.",
          detail = emptyMsg,
          actionLabel = "Star a pair in Markets Favorites or switch scanner filter to All / Gainers / Losers / Hot.",
          isBlocking = true
        )
        emitLiveEvent("BLOCKED", "No Watchlist Markets Selected", emptyMsg, "", false)
        tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount, emptyMsg.take(280))
        if (showBanner) _actionBanner.value = emptyMsg
        return
      }

      val effectiveConfigLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)
      val levDesc = if (cfg.noLeverageMode) "1x (No Leverage Mode)" else "${effectiveConfigLev}x"
      val catLabel = ScannerCategory.label(scannerCat)
      emitLiveEvent(
        "SCANNING",
        if (scanAll) "Scanning $catLabel USD-M Markets" else "Scanning Favorites (${cleanWatchlist.joinToString(", ")})",
        "${cfg.tradingMode} • $levDesc • ${activeStrategies.size} active rule(s)",
        cleanWatchlist.firstOrNull().orEmpty(),
        true
      )

      val binEnvForFilters = resolveMarketDataEnv(cfg)
      if (cfg.tradingMode != "PAPER" && _futuresAccount.value == null) {
        withTimeoutOrNull(6_000L) { fetchBalancesInternal(false) }
      }
      val liveAvailBalance = _futuresAccount.value?.availableBalance
        ?: _binanceBalances.value.find { it.asset.equals("USDT", ignoreCase = true) }?.free
      val deviceFiltersMap = resolveSymbolFiltersForEnv(binEnvForFilters)
      val watchlistPriority = if (scanAll) {
        (cleanWatchlist + listOf(_selectedSymbol.value))
          .map { it.trim().uppercase() }
          .filter { it.isNotBlank() }
          .distinct()
      } else {
        cleanWatchlist
      }
      val prioritizedFilterSummaries = if (scanAll) {
        (
          watchlistPriority.mapNotNull { deviceFiltersMap[it] } +
            deviceFiltersMap.values
              .filter { it.symbol !in watchlistPriority && (it.symbol.endsWith("USDT") || it.symbol.endsWith("USDC")) }
              .sortedBy { it.minNotional }
          ).distinctBy { it.symbol }.take(200)
      } else {
        watchlistPriority.mapNotNull { deviceFiltersMap[it] }
      }
      val deviceFilterDtos = prioritizedFilterSummaries.map {
        SymbolFilterSyncDto(
          symbol = it.symbol,
          minNotional = it.minNotional,
          minQty = it.minQty,
          stepSize = it.stepSize
        )
      }.ifEmpty { null }

      val api = NetworkFactory.createBackendApi(currentBackendUrl())
      val workerScanResult = if (api != null) {
        val (b, ac) = authTokens()
        val aiCfgReq = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        val (reqProvider, reqModel, reqFailover) = resolveWorkerAiGatewayPrefs(aiCfgReq.modelId)
        val liveOpenSyms = (openPos.map { it.symbol } + _futuresAccount.value?.positions?.filter { abs(it.positionAmt) > 0.0 }?.map { it.symbol }.orEmpty()).distinct()
        val baseReq = AnalyzeMarketsRequest(
          symbols = cleanWatchlist.take(15),
          scanAllMarkets = scanAll,
          scannerCategory = scannerCat,
          openPositionSymbols = liveOpenSyms,
          strategyRules = activeStrategies.map {
            StrategyRulePromptDto(
              name = it.name,
              symbol = it.symbol,
              timeframe = it.timeframe,
              fastEma = it.fastEma.toInt(),
              slowEma = it.slowEma.toInt(),
              rsiBuyMax = it.rsiBuyMax,
              requireMacd = it.requireMacd,
              requireVwap = it.requireVwap
            )
          },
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
          futuresLeverage = effectiveConfigLev,
          noLeverageMode = cfg.noLeverageMode,
          availableUsdt = if (cfg.tradingMode != "PAPER") liveAvailBalance else cfg.allocatedCapitalUsdt,
          symbolFilters = deviceFilterDtos,
          modelId = reqModel,
          preferredProvider = reqProvider,
          allowProviderFailover = reqFailover
        )
        runCatching {
          val t0 = System.currentTimeMillis()
          val res = withTimeout(28_000L) { api.analyzeMarketsNow(b, ac, baseReq) }
          recordWorkerSync(t0, res.serverTimestampMs)
          Triple(b to ac, aiCfgReq, liveOpenSyms to res)
        }.recoverCatching { err ->
          if (err is CancellationException && err !is TimeoutCancellationException) throw err
          if (DirectBinanceFuturesClient.isBinanceCredentialRejection(err)) throw err
          val isTokenError = err is retrofit2.HttpException && err.code() == 401
          if (isTokenError) throw err
          if (!DirectBinanceFuturesClient.isWorkerEdgeBlocked(err)) throw err

          emitLiveEvent("SCANNING", "Worker Edge Blocked -> Building Device Snapshots", "Scanning $catLabel USD-M perpetuals directly from device...", "", true)
          val (deviceSnaps, totalScanned) = buildDeviceMarketSnapshotsForWorker(cleanWatchlist, scannerCat)
          if (deviceSnaps.isEmpty()) throw err
          val t0 = System.currentTimeMillis()
          val res = withTimeout(22_000L) {
            api.analyzeMarketsNow(
              b,
              ac,
              baseReq.copy(
                marketSnapshots = deviceSnaps,
                scannedMarketsCount = totalScanned
              )
            )
          }
          recordWorkerSync(t0, res.serverTimestampMs)
          Triple(b to ac, aiCfgReq, liveOpenSyms to res)
        }.onFailure { err ->
          val allowFirebaseFallback = AutonomousAiAgent.isFirebaseAiAvailable() &&
            !DirectBinanceFuturesClient.isBinanceCredentialRejection(err) &&
            !(err is retrofit2.HttpException && err.code() == 401)
          if (!allowFirebaseFallback) {
            throw err
          }
          emitLiveEvent(
            "STAGE_FALLBACK",
            "Worker Fallback -> Direct Multi-Market Scan",
            "Worker timed out or errored (${formatNetworkThrowable(err)}); running device scan + Firebase AI.",
            "",
            false
          )
        }.getOrNull()
      } else null

      if (api != null && workerScanResult != null) {
        val (tokens, aiCfgReq, pair) = workerScanResult
        val (b, ac) = tokens
        val (liveOpenSyms, res) = pair
        handleWorkerScanCycle(
          api = api,
          bearerToken = b,
          appCheckToken = ac,
          aiCfgReq = aiCfgReq,
          liveOpenSyms = liveOpenSyms,
          res = res,
          cfg = cfg,
          eng = eng,
          prof = prof,
          activeStrategies = activeStrategies,
          deviceFiltersMap = deviceFiltersMap,
          effectiveStatus = effectiveStatus,
          scannerCat = scannerCat,
          showBanner = showBanner
        )
        return
      }

      runDeviceFallbackScanCycle(
        api = api,
        cfg = cfg,
        eng = eng,
        prof = prof,
        openPos = openPos,
        activeStrategies = activeStrategies,
        deviceFiltersMap = deviceFiltersMap,
        effectiveStatus = effectiveStatus,
        scannerCat = scannerCat,
        scanAll = scanAll,
        cleanWatchlist = cleanWatchlist,
        showBanner = showBanner
      )
    } catch (e: CancellationException) {
      if (e is TimeoutCancellationException) {
        val msg = formatNetworkThrowable(e)
        _selfDiagnosis.value = SelfDiagnosisBuilder.fromThrowable(e, msg)
        emitLiveEvent("BLOCKED", "Cycle Timeout", msg, "", false)
        if (showBanner) _actionBanner.value = msg
      } else {
        throw e
      }
    } catch (e: Exception) {
      val msg = formatNetworkThrowable(e)
      _selfDiagnosis.value = SelfDiagnosisBuilder.fromThrowable(e, msg)
      val title = if (DirectBinanceFuturesClient.isTimeoutError(e)) "Cycle Timeout" else "Cycle Warning"
      emitLiveEvent("BLOCKED", title, msg, "", false)
      if (showBanner) _actionBanner.value = msg
    } finally {
      if (analysisCycleMutex.isLocked) analysisCycleMutex.unlock()
    }
  }

  private suspend fun handleWorkerScanCycle(
    api: NemotradeBackendApi,
    bearerToken: String,
    appCheckToken: String?,
    aiCfgReq: AiConfig,
    liveOpenSyms: List<String>,
    res: AnalyzeMarketsResponse,
    cfg: TradingConfig,
    eng: EngineState,
    prof: UserProfile,
    activeStrategies: List<TradingStrategy>,
    deviceFiltersMap: Map<String, DirectBinanceFuturesClient.PublicSymbolFilterSummary>,
    effectiveStatus: String,
    scannerCat: String,
    showBanner: Boolean
  ) {
    val b = bearerToken
    val ac = appCheckToken
        if (res.providerUsed.isNotBlank()) {
          val resolved = res.resolvedModel.ifBlank { res.modelUsed }
          val usedLabel = buildString {
            append(res.providerUsed)
            if (resolved.isNotBlank()) append(":$resolved")
          }
          _lastAiGatewayExecution.value = AiGatewayExecutionSnapshot(
            requestedProvider = res.requestedProvider,
            requestedModel = res.requestedModel,
            providerUsed = res.providerUsed,
            modelUsed = resolved,
            ok = res.aiGatewayOk ?: true,
            failoverOccurred = res.failoverOccurred,
            latencyMs = res.cycleDurationMs,
            totalTokens = res.tokenUsage?.totalTokens ?: 0,
            errorMessage = "",
            timestampMs = System.currentTimeMillis(),
            attempts = res.aiAttempts
          )
          tradingRepo.updateAiConfig(
            currentUserId,
            aiCfgReq.copy(
              modelId = resolved.ifBlank { aiCfgReq.modelId },
              endpointHost = if (res.providerUsed == AiProviderCatalog.PROVIDER_GEMINI) "cloudflare-worker" else "worker:${res.providerUsed.lowercase()}",
              connectionStatus = "CONNECTED"
            )
          )
          val tokDetail = res.tokenUsage?.takeIf { it.totalTokens > 0 }?.let { " • ${it.totalTokens} tok" }.orEmpty()
          val failoverDetail = if (res.failoverOccurred) " • Failover from ${res.requestedProvider}" else ""
          emitLiveEvent(
            "AI_GATEWAY",
            "AI Gateway: $usedLabel",
            "Requested=${res.requestedProvider}${if (res.requestedModel.isNotBlank()) " (${res.requestedModel})" else ""}$failoverDetail$tokDetail",
            "",
            true
          )
        }
        runCatching { _aiTelemetryState.value = api.getAiTelemetry(b, ac) }
        res.stageLogs.forEach { st ->
          emitLiveEvent(
            "STAGE_${st.stage}",
            "${st.stage}: ${st.status}",
            buildString {
              append(st.summary)
              if (st.durationMs > 0L) append(" (${st.durationMs}ms)")
            },
            "",
            st.status !in listOf("FAIL", "BLOCKED")
          )
        }
        res.eligibilityReport?.let { rep ->
          _eligibilityReport.value = rep
          emitLiveEvent(
            "ELIGIBILITY",
            "Order Eligibility: ${rep.eligibleCount}/${rep.totalChecked} Markets Eligible",
            rep.summaryReason,
            rep.cheapestEligibleSymbol ?: rep.cheapestOverallSymbol ?: "",
            rep.eligibleCount > 0
          )
        }
        res.rankedSelection?.let { _rankedSelection.value = it }
        val scannedCount = res.scannedMarketsCount.takeIf { it > 0 } ?: cfg.watchlistPairs.size
        _lastScannedMarketsCount.value = scannedCount
        val d = res.decision
        val initialReport = res.rankedSelection
        _selfDiagnosis.value = SelfDiagnosisBuilder.fromWorkerDto(res.diagnosis ?: initialReport?.diagnosis)
          ?: SelfDiagnosisBuilder.fromPipelineState(initialReport, res.eligibilityReport, _lastStrategyGate.value)

        if (initialReport != null) {
          emitLiveEvent(
            "SCORING",
            "Analyzed ${initialReport.totalMarketsAnalyzed} Markets: ${initialReport.validLongCount}L • ${initialReport.validShortCount}S • ${initialReport.rejectedCount} Rej",
            initialReport.selectedReason.ifBlank { res.reason },
            initialReport.selectedSymbol ?: d.symbol,
            initialReport.validLongCount + initialReport.validShortCount > 0
          )
        } else {
          emitLiveEvent(
            "SCORING",
            "Analyzed $scannedCount Markets → ${d.symbol} ${d.action}",
            "Confidence ${(d.confidence * 100).toInt()}% • ${d.setupType.ifBlank { "QUANT" }}",
            d.symbol,
            res.approved
          )
        }

        val workingCandidates = (initialReport?.candidates ?: emptyList()).toMutableList()
        val rawQueue = if (workingCandidates.isNotEmpty()) {
          workingCandidates
            .filter {
              it.direction in listOf("LONG", "SHORT") &&
                it.technicalValid &&
                it.strategyPassed &&
                it.executionEligible &&
                it.riskApproved &&
                (it.status == "SELECTED" || it.status == "STANDBY_VALID" || it.status == "EXECUTED")
            }
            .sortedBy { it.rank }
        } else {
          val actUpper = d.action.uppercase()
          if (actUpper in listOf("BUY", "LONG", "SHORT", "SELL")) {
            val dir = if (actUpper in listOf("SHORT", "SELL")) "SHORT" else "LONG"
            listOf(
              RankedCandidateDto(
                rank = 1,
                symbol = d.symbol,
                direction = dir,
                confidence = d.confidence,
                signalScore = d.confidence * 100.0,
                qualityScore = kotlin.math.round(d.confidence * 1000.0) / 10.0,
                entryPrice = d.entryPrice,
                stopLoss = d.stopLoss,
                takeProfit = d.takeProfit,
                positionFraction = d.positionFraction,
                recommendedLeverage = d.recommendedLeverage,
                setupType = d.setupType.ifBlank { "NONE" },
                source = "AI",
                technicalValid = true,
                strategyPassed = true,
                executionEligible = true,
                riskApproved = res.approved,
                riskReason = res.reason,
                status = if (res.approved) "SELECTED" else "REJECTED_RISK",
                rejectionReason = if (res.approved) "" else res.reason,
                technicalSummary = d.technicalSummary,
                reasoning = d.reasoning
              )
            ).filter { it.riskApproved }
          } else {
            emptyList()
          }
        }

        if (rawQueue.isEmpty() || (res.modelUsed == "eligibility-guard" && d.action == "NO_TRADE")) {
          val reasonText = initialReport?.selectedReason?.ifBlank { res.reason } ?: res.reason.ifBlank { d.reasoning }
          val topSummary = workingCandidates.firstOrNull()?.rejectionReason?.ifBlank { reasonText } ?: reasonText
          _lastStrategyGate.value = StrategyGateResult(
            passed = false,
            checks = workingCandidates.take(5).map { c ->
              com.example.domain.StrategyCheckItem(
                label = "#${c.rank} ${c.symbol} (${c.direction})",
                passed = c.technicalValid && c.strategyPassed && c.executionEligible && c.riskApproved,
                detail = c.rejectionReason.ifBlank { c.technicalReason }
              )
            }.ifEmpty {
              listOf(com.example.domain.StrategyCheckItem("Multi-Candidate Queue", false, topSummary))
            },
            summaryReason = topSummary
          )
          _selfDiagnosis.value = SelfDiagnosisBuilder.fromWorkerDto(res.diagnosis ?: initialReport?.diagnosis)
            ?: SelfDiagnosisBuilder.fromPipelineState(initialReport, res.eligibilityReport ?: _eligibilityReport.value, _lastStrategyGate.value)
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = initialReport?.selectedSymbol ?: d.symbol,
              action = "NO_TRADE",
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = workingCandidates.firstOrNull()?.confidence ?: d.confidence,
              entryPrice = 0.0,
              stopLoss = 0.0,
              takeProfit = 0.0,
              riskRewardRatio = 0.0,
              positionFraction = 0.0,
              technicalSummary = d.technicalSummary.ifBlank { "Multi-candidate pipeline evaluated ${workingCandidates.size} setups; 0 passed all gates." },
              reasoning = reasonText.take(1190),
              riskApproved = false,
              rejectionReason = workingCandidates.take(5).joinToString(" | ") { "${it.symbol}: ${it.rejectionReason}" }
                .ifBlank { d.rejectedPairs.joinToString(" | ").ifBlank { reasonText } }
                .take(590)
            )
          )
          emitLiveEvent("BLOCKED", "No Valid Candidate Executed", topSummary, initialReport?.selectedSymbol ?: d.symbol, false)
          tradingRepo.updateEngineState(
            currentUserId,
            effectiveStatus,
            cfg.tradingMode,
            eng.allocatedUsedUsdt,
            eng.dailyPnlUsdt,
            eng.totalRealizedPnlUsdt,
            eng.openPositionsCount,
            eng.cycleCount + 1L,
            topSummary.take(280)
          )
          if (showBanner) _actionBanner.value = topSummary
          return
        }

        var nextUsed = eng.allocatedUsedUsdt
        var nextOpen = eng.openPositionsCount
        val minNotional = 5.0
        val maxLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)
        val liveAvail = _futuresAccount.value?.availableBalance
        val effectiveCap = if (cfg.tradingMode != "PAPER" && liveAvail != null) {
          if (cfg.allocatedCapitalUsdt > 0.0) minOf(cfg.allocatedCapitalUsdt, liveAvail) else liveAvail
        } else {
          cfg.allocatedCapitalUsdt
        }

        var executedNow = false
        var winningCand: RankedCandidateDto? = null
        var winningEntry = 0.0
        var winningSl = 0.0
        var winningTp = 0.0
        var winningRr = 0.0
        var winningLev = maxLev
        var executionReason = ""

        fun updateWorkingCandidate(sym: String, transform: (RankedCandidateDto) -> RankedCandidateDto) {
          val idx = workingCandidates.indexOfFirst { it.symbol.equals(sym, ignoreCase = true) }
          if (idx >= 0) {
            workingCandidates[idx] = transform(workingCandidates[idx])
          }
        }

        for (candItem in rawQueue) {
          val entry = if (candItem.entryPrice > 0.0) candItem.entryPrice else (tickersState.value.find { it.symbol == candItem.symbol }?.lastPrice ?: 0.0)
          val isShort = candItem.direction == "SHORT"
          val sl = if (candItem.stopLoss > 0.0) candItem.stopLoss else if (isShort) entry * (1.0 + cfg.stopLossDefaultPct / 100.0) else entry * (1.0 - cfg.stopLossDefaultPct / 100.0)
          val tp = if (candItem.takeProfit > 0.0) candItem.takeProfit else if (isShort) entry * (1.0 - cfg.takeProfitDefaultPct / 100.0) else entry * (1.0 + cfg.takeProfitDefaultPct / 100.0)
          val rr = if (entry > 0.0 && sl > 0.0 && tp > 0.0) {
            DeterministicRiskValidator.validateDirectionalGeometry(candItem.direction, entry, sl, tp, cfg.minRiskRewardRatio).riskRewardRatio
          } else candItem.riskRewardRatio
          val lev = if (cfg.noLeverageMode) 1 else (candItem.recommendedLeverage.takeIf { it in 1..maxLev } ?: maxLev)

          val hasScopedCustomRule = activeStrategies.any {
            it.symbol.isBlank() || it.symbol.equals("ALL", true) || it.symbol.equals(candItem.symbol, true)
          }
          val gateResult = if (workingCandidates.isNotEmpty() && candItem.strategyPassed && !hasScopedCustomRule) {
            StrategyGateResult(
              passed = true,
              checks = listOf(
                com.example.domain.StrategyCheckItem(
                  label = "Worker Strategy Gate",
                  passed = true,
                  detail = candItem.strategyReason.ifBlank {
                    "Passed Worker MTF & confluence (${candItem.trendBias}/${candItem.htfTrendBias}, ADX ${"%.1f".format(candItem.adx14)}, RSI ${"%.1f".format(candItem.rsi14)})"
                  }
                )
              ),
              summaryReason = candItem.strategyReason.ifBlank { "Verified by Worker strategy gate." }
            )
          } else {
            val barsForSymbol = marketRepo.fetchKlines(candItem.symbol, "1h", 90, false) { api to (b to ac) }
              .getOrNull()?.takeIf { it.size >= 25 }
            val snapForSymbol = barsForSymbol?.let { TechnicalIndicators.analyze(candItem.symbol, it) }
            val htfBiasForSymbol = marketRepo.fetchKlines(candItem.symbol, "4h", 60, false) { api to (b to ac) }
              .getOrNull()?.takeIf { it.size >= 25 }?.let { TechnicalIndicators.analyze(candItem.symbol, it).trendBias } ?: candItem.htfTrendBias.ifBlank { "NEUTRAL" }
            val fundingForSymbol = fundingRatesState.value.find { it.symbol == candItem.symbol }?.fundingRatePct ?: candItem.fundingRatePct

            StrategyGateEvaluator.evaluateStrategyAndMarketGate(
              action = candItem.direction,
              symbol = candItem.symbol,
              confidence = candItem.confidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              snap = snapForSymbol,
              higherTimeframeBias = htfBiasForSymbol,
              fundingRatePct = fundingForSymbol,
              activeStrategies = activeStrategies,
              candles = barsForSymbol ?: emptyList(),
              minConfidence = aiCfgReq.minConfidence,
              minRiskRewardRatio = cfg.minRiskRewardRatio
            )
          }
          _lastStrategyGate.value = gateResult
          emitLiveEvent(
            "STRATEGY_GATE",
            if (gateResult.passed) "Strategy Gate Passed (#${candItem.rank} ${candItem.symbol})" else "Strategy Gate Blocked (#${candItem.rank} ${candItem.symbol})",
            gateResult.summaryReason,
            candItem.symbol,
            gateResult.passed
          )

          if (!gateResult.passed) {
            updateWorkingCandidate(candItem.symbol) {
              it.copy(
                status = "REJECTED_STRATEGY",
                strategyPassed = false,
                strategyReason = gateResult.summaryReason,
                rejectionReason = gateResult.summaryReason
              )
            }
            executionReason = gateResult.summaryReason
            emitLiveEvent("QUEUE", "Advancing Past #${candItem.rank} ${candItem.symbol}", gateResult.summaryReason, candItem.symbol, false)
            continue
          }

          val candFilter = deviceFiltersMap[candItem.symbol.uppercase()]
          val effectiveUsedForRisk = if (cfg.tradingMode != "PAPER" && liveAvail != null) 0.0 else eng.allocatedUsedUsdt
          val risk = DeterministicRiskValidator.evaluate(
            RiskEvaluationInput(
              action = candItem.direction,
              symbol = candItem.symbol,
              confidence = candItem.confidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              positionFraction = candItem.positionFraction.takeIf { it > 0.0 } ?: 0.25,
              allocatedCapitalUsdt = effectiveCap,
              usedCapitalUsdt = effectiveUsedForRisk,
              dailyPnlUsdt = eng.dailyPnlUsdt,
              openPositionsCount = liveOpenSyms.size,
              openSymbols = liveOpenSyms,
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
              futuresLeverage = lev,
              noLeverageMode = cfg.noLeverageMode,
              minNotionalUsdt = candFilter?.minNotional ?: candItem.minNotional.coerceAtLeast(minNotional),
              minQty = candFilter?.minQty ?: candItem.minQty,
              stepSize = candFilter?.stepSize ?: candItem.stepSize
            )
          )
          executionReason = risk.reason
          if (!risk.approved || risk.notionalUsdt < minNotional) {
            updateWorkingCandidate(candItem.symbol) {
              it.copy(
                status = "REJECTED_RISK",
                riskApproved = false,
                riskReason = risk.reason,
                rejectionReason = risk.reason
              )
            }
            emitLiveEvent("QUEUE", "Risk Rejected #${candItem.rank} ${candItem.symbol}", risk.reason, candItem.symbol, false)
            continue
          }

          if (cfg.tradingMode == "PAPER") {
            val setupTag = candItem.setupType.takeIf { it.isNotBlank() && it != "NONE" }?.let { "[$it] " } ?: ""
            val decId = tradingRepo.recordDecision(
              currentUserId,
              AiDecisionLog(
                userId = currentUserId,
                symbol = candItem.symbol,
                action = candItem.direction,
                mode = "${cfg.tradingMode}_FUTURES",
                confidence = candItem.confidence,
                entryPrice = entry,
                stopLoss = sl,
                takeProfit = tp,
                riskRewardRatio = rr,
                positionFraction = candItem.positionFraction,
                technicalSummary = "$setupTag${candItem.technicalSummary}".take(590),
                reasoning = "${candItem.reasoning} [${res.modelUsed.ifBlank { candItem.source }}]".take(1190),
                riskApproved = true,
                rejectionReason = ""
              )
            ).getOrElse { "" }
            val posSide = if (isShort) "SHORT" else "LONG"
            val orderSide = if (isShort) "SELL" else "BUY"
            val fee = risk.notionalUsdt * 0.0004
            val marginUsed = risk.notionalUsdt / lev.toDouble()
            tradingRepo.openPositionAndTrade(
              currentUserId,
              SpotPosition(
                userId = currentUserId,
                symbol = candItem.symbol,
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
                symbol = candItem.symbol,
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
            executedNow = true
            winningCand = candItem
            winningEntry = entry
            winningSl = sl
            winningTp = tp
            winningRr = rr
            winningLev = lev
            updateWorkingCandidate(candItem.symbol) { it.copy(status = "EXECUTED", rejectionReason = "") }
            orderCoordinator.recordNotification("AI", "AI Paper Futures $posSide ${lev}x", "#${candItem.rank} ${candItem.symbol} @ ${formatCryptoPrice(entry)}", candItem.symbol)
            emitLiveEvent("EXECUTED", "Opened Paper $posSide ${lev}x: #${candItem.rank} ${candItem.symbol}", "Entry ${formatCryptoPrice(entry)} • SL ${formatCryptoPrice(sl)} • TP ${formatCryptoPrice(tp)}", candItem.symbol, true)
            break
          } else if (effectiveStatus == "RUNNING") {
            val posSide = if (isShort) "SHORT" else "LONG"
            val orderSide = if (isShort) "SELL" else "BUY"
            val orderAttempt = runCatching {
              executeFuturesOrderWithFallback(
                api,
                BinanceSpotOrderRequest(
                  symbol = candItem.symbol,
                  side = orderSide,
                  type = "MARKET",
                  quantity = risk.quantity.takeIf { it > 0.0 },
                  notionalUsdt = risk.notionalUsdt,
                  stopLoss = sl,
                  takeProfit = tp,
                  marketCategory = "FUTURES",
                  leverage = lev,
                  marginType = cfg.futuresMarginType,
                  reduceOnly = false,
                  noLeverageMode = cfg.noLeverageMode
                )
              )
            }
            if (orderAttempt.isFailure) {
              val orderErr = orderAttempt.exceptionOrNull()!!
              if (orderErr is CancellationException ||
                DirectBinanceFuturesClient.isBinanceCredentialRejection(orderErr) ||
                DirectBinanceFuturesClient.isTimeoutError(orderErr)
              ) {
                throw orderErr
              }
              val errMsg = formatNetworkThrowable(orderErr)
              executionReason = "Order failed on ${candItem.symbol}: $errMsg"
              updateWorkingCandidate(candItem.symbol) {
                it.copy(
                  status = "REJECTED_RISK",
                  riskApproved = false,
                  riskReason = executionReason,
                  rejectionReason = executionReason
                )
              }
              emitLiveEvent("QUEUE", "Order Rejected #${candItem.rank} ${candItem.symbol}, Trying Next", errMsg, candItem.symbol, false)
              continue
            }

            val placed = orderAttempt.getOrThrow()
            executedNow = true
            winningCand = candItem
            winningEntry = placed.order.avgFillPrice.takeIf { it > 0.0 } ?: entry
            winningSl = sl
            winningTp = tp
            winningRr = rr
            winningLev = lev
            val setupTag = candItem.setupType.takeIf { it.isNotBlank() && it != "NONE" }?.let { "[$it] " } ?: ""
            tradingRepo.recordDecision(
              currentUserId,
              AiDecisionLog(
                userId = currentUserId,
                symbol = candItem.symbol,
                action = candItem.direction,
                mode = "${cfg.tradingMode}_FUTURES",
                confidence = candItem.confidence,
                entryPrice = winningEntry,
                stopLoss = sl,
                takeProfit = tp,
                riskRewardRatio = rr,
                positionFraction = candItem.positionFraction,
                technicalSummary = "$setupTag${candItem.technicalSummary}".take(590),
                reasoning = "${candItem.reasoning} [${res.modelUsed.ifBlank { candItem.source }}]".take(1190),
                riskApproved = true,
                rejectionReason = ""
              )
            )
            val liveKey = "${candItem.symbol}_$posSide"
            trackedLivePositions[liveKey] = TrackedLivePositionMeta(
              key = liveKey,
              symbol = candItem.symbol,
              positionSide = posSide,
              leverage = lev,
              mode = cfg.tradingMode,
              openedAtMs = System.currentTimeMillis(),
              entryPrice = winningEntry,
              lastMarkPrice = winningEntry,
              quantity = placed.order.executedQty.takeIf { it > 0.0 } ?: risk.quantity,
              notionalUsdt = risk.notionalUsdt,
              initialMarginUsdt = (risk.notionalUsdt / lev.toDouble()).coerceAtLeast(0.01),
              lastUnrealizedPnlUsdt = 0.0,
              liquidationPrice = 0.0,
              stopLoss = sl,
              takeProfit = tp
            )
            fetchBalancesInternal(false)
            val slTpNote = "SL=${if (placed.order.stopLossVerified) "OK(${placed.order.stopLossOrderId})" else "PENDING"} TP=${if (placed.order.takeProfitVerified) "OK(${placed.order.takeProfitOrderId})" else "PENDING"}${placed.order.bracketWarning?.let { " [$it]" } ?: ""}"
            updateWorkingCandidate(candItem.symbol) { it.copy(status = "EXECUTED", rejectionReason = "") }
            orderCoordinator.recordNotification(
              "AI",
              "AI ${cfg.tradingMode} Futures $posSide ${lev}x",
              "#${candItem.rank} ${candItem.symbol} ID ${placed.order.orderId} Qty ${placed.order.executedQty} @ ${formatCryptoPrice(winningEntry)} ($slTpNote)",
              candItem.symbol
            )
            emitLiveEvent(
              "EXECUTED",
              "Executed ${cfg.tradingMode} $posSide ${lev}x: #${candItem.rank} ${candItem.symbol}",
              "Fill ${formatCryptoPrice(winningEntry)} • Qty ${placed.order.executedQty} • $slTpNote",
              candItem.symbol,
              true
            )
            break
          } else {
            winningCand = candItem
            winningEntry = entry
            winningSl = sl
            winningTp = tp
            winningRr = rr
            winningLev = lev
            executionReason = "Engine STOPPED; #${candItem.rank} ${candItem.symbol} ${candItem.direction} validated (${risk.reason})."
            break
          }
        }

        if (winningCand == null) {
          val fallbackCand = rawQueue.first()
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = fallbackCand.symbol,
              action = fallbackCand.direction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = fallbackCand.confidence,
              entryPrice = fallbackCand.entryPrice,
              stopLoss = fallbackCand.stopLoss,
              takeProfit = fallbackCand.takeProfit,
              riskRewardRatio = fallbackCand.riskRewardRatio,
              positionFraction = 0.0,
              technicalSummary = fallbackCand.technicalSummary.take(590),
              reasoning = fallbackCand.reasoning.take(1190),
              riskApproved = false,
              rejectionReason = executionReason.take(590)
            )
          )
          emitLiveEvent("BLOCKED", "All ${rawQueue.size} Valid Candidates Rejected", executionReason, fallbackCand.symbol, false)
        } else if (!executedNow) {
          val w = winningCand
          val setupTag = w.setupType.takeIf { it.isNotBlank() && it != "NONE" }?.let { "[$it] " } ?: ""
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = w.symbol,
              action = w.direction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = w.confidence,
              entryPrice = winningEntry,
              stopLoss = winningSl,
              takeProfit = winningTp,
              riskRewardRatio = winningRr,
              positionFraction = w.positionFraction,
              technicalSummary = "$setupTag${w.technicalSummary}".take(590),
              reasoning = "${w.reasoning} [${res.modelUsed.ifBlank { w.source }}]".take(1190),
              riskApproved = true,
              rejectionReason = ""
            )
          )
          emitLiveEvent("BLOCKED", "${w.direction} ${w.symbol} Awaiting START AI", executionReason, w.symbol, false)
        }

        if (workingCandidates.isNotEmpty()) {
          val finalExecStatus = when {
            executedNow -> "EXECUTED"
            winningCand != null -> "READY_AWAITING_START"
            else -> "NO_VALID_CANDIDATE"
          }
          val resolvedWinner = winningCand
          val normalizedCandidates = workingCandidates.map { c ->
            when {
              resolvedWinner != null && c.symbol.equals(resolvedWinner.symbol, ignoreCase = true) ->
                c.copy(status = if (executedNow) "EXECUTED" else "SELECTED", rejectionReason = "")
              c.status == "SELECTED" && resolvedWinner != null ->
                c.copy(status = "REJECTED_RISK")
              else -> c
            }
          }
          val updatedReport = RankedSelectionReportDto(
            totalMarketsAnalyzed = initialReport?.totalMarketsAnalyzed ?: scannedCount,
            deepAnalyzedCount = initialReport?.deepAnalyzedCount ?: normalizedCandidates.size,
            validLongCount = normalizedCandidates.count { it.direction == "LONG" && it.technicalValid && it.strategyPassed },
            validShortCount = normalizedCandidates.count { it.direction == "SHORT" && it.technicalValid && it.strategyPassed },
            rejectedCount = normalizedCandidates.count { it.status.startsWith("REJECTED_") },
            executionStatus = finalExecStatus,
            scannerCategory = scannerCat,
            selectedSymbol = resolvedWinner?.symbol,
            selectedDirection = resolvedWinner?.direction,
            selectedReason = if (resolvedWinner != null) {
              "${if (executedNow) "Executed" else "Selected"} #${resolvedWinner.rank} ${resolvedWinner.symbol} ${resolvedWinner.direction} (${(resolvedWinner.confidence * 100).toInt()}%, R:R 1:${"%.2f".format(winningRr)})"
            } else {
              executionReason
            },
            diagnosis = initialReport?.diagnosis ?: res.diagnosis,
            candidates = normalizedCandidates
          )
          _rankedSelection.value = updatedReport
          _selfDiagnosis.value = SelfDiagnosisBuilder.fromPipelineState(
            updatedReport,
            _eligibilityReport.value,
            _lastStrategyGate.value
          )
        }

        val summarySym = winningCand?.symbol ?: d.symbol
        val summaryAct = winningCand?.direction ?: d.action
        val cycleSummary = "$summaryAct $summarySym (${winningLev}x) • ${if (executedNow) "EXECUTED" else executionReason}".take(280)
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
        if (showBanner) _actionBanner.value = "$summaryAct $summarySym (${winningLev}x) — $executionReason"
        return
      }

  private suspend fun runDeviceFallbackScanCycle(
    api: NemotradeBackendApi?,
    cfg: TradingConfig,
    eng: EngineState,
    prof: UserProfile,
    openPos: List<SpotPosition>,
    activeStrategies: List<TradingStrategy>,
    deviceFiltersMap: Map<String, DirectBinanceFuturesClient.PublicSymbolFilterSummary>,
    effectiveStatus: String,
    scannerCat: String,
    scanAll: Boolean,
    cleanWatchlist: List<String>,
    showBanner: Boolean
  ) {
    val catLabel = ScannerCategory.label(scannerCat)

      if (cfg.tradingMode != "PAPER" && localCredsOrNull() == null) {
        val msg = "${cfg.tradingMode} requires Binance API keys saved on device (Binance Connection) because Worker cannot reach Binance."
        _selfDiagnosis.value = SelfDiagnosisUiModel(
          source = "BINANCE_API",
          errorCode = "BINANCE_CREDENTIALS_MISSING",
          summary = msg,
          detail = "Cloudflare Worker cannot reach Binance from this edge and no local Keystore keys exist.",
          actionLabel = "Open Binance Connection and save your USD-M Futures API Key & Secret."
        )
        emitLiveEvent("BLOCKED", "${cfg.tradingMode} Key Required", msg, "", false)
        tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount, msg.take(280))
        if (showBanner) _actionBanner.value = msg
        return
      }
      if (!AutonomousAiAgent.isFirebaseAiAvailable()) {
        throw IllegalStateException("Configure Cloudflare Worker URL + Worker Access Token in Settings (with GEMINI_API_KEY in Worker Secrets) OR bundle google-services.json.")
      }
      val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)

      val symsToScan = if (scanAll) {
        val allMarketTickers = explorerTickersState.value.ifEmpty {
          marketRepo.fetchExplorerMarkets().getOrElse { emptyList() }
        }
        val rankedPool = ScannerCategory.filterAndRankTickers(scannerCat, allMarketTickers, cleanWatchlist, 24)
        _lastScannedMarketsCount.value = allMarketTickers.size.coerceAtLeast(rankedPool.size)
        rankedPool.map { it.symbol }
      } else {
        val list = cleanWatchlist.take(15)
        _lastScannedMarketsCount.value = list.size
        list
      }
      if (symsToScan.isEmpty()) {
        throw IllegalStateException("No tradable USD-M Futures markets matched category ${ScannerCategory.label(scannerCat)}.")
      }

      val tickers = marketRepo.refreshTickers(symsToScan, false).getOrElse { emptyList() }.associateBy { it.symbol }
      val fundingMap = fundingRatesState.value.associate { it.symbol to it.fundingRatePct }
      val htf = if (_selectedInterval.value in listOf("1m", "5m", "15m", "1h")) "4h" else "1d"

      val initialSnaps = coroutineScope {
        symsToScan.map { s ->
          async {
            val bars = marketRepo.fetchKlines(s, _selectedInterval.value, 90, false).getOrNull()?.takeIf { it.size >= 25 }
              ?: return@async null
            Triple(s, bars, TechnicalIndicators.analyze(s, bars))
          }
        }.awaitAll().filterNotNull()
      }
      if (initialSnaps.isEmpty()) throw IllegalStateException("No Binance USD-M Futures candles available.")

      val bullFinalists = initialSnaps.filter { it.third.quantScore > 0 }
        .sortedByDescending { it.third.qualityScore * 100 + it.third.quantScore }
        .take(6)
      val bearFinalists = initialSnaps.filter { it.third.quantScore < 0 }
        .sortedByDescending { it.third.qualityScore * 100 + abs(it.third.quantScore) }
        .take(6)
      val finalists = (bullFinalists + bearFinalists)
        .ifEmpty { initialSnaps.sortedByDescending { it.third.qualityScore * 100 + abs(it.third.quantScore) }.take(12) }
        .distinctBy { it.first }
        .sortedByDescending { it.third.qualityScore * 100 + abs(it.third.quantScore) }
        .take(12)

      val candidates = coroutineScope {
        finalists.map { (s, _, snap) ->
          async {
            val htfBias = marketRepo.fetchKlines(s, htf, 60, false).getOrNull()
              ?.takeIf { it.size >= 25 }
              ?.let { TechnicalIndicators.analyze(s, it).trendBias } ?: "NEUTRAL"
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
        }.awaitAll()
      }
      val barsBySymbol = finalists.associate { it.first to it.second }

      val maxLev = if (cfg.noLeverageMode) 1 else cfg.futuresLeverage.toInt().coerceIn(1, 20)
      val effectiveAvailFallback = computeEffectiveAvailableUsdt(cfg)
      val hasLiveAcctFallback = cfg.tradingMode != "PAPER" &&
        (_futuresAccount.value != null || _binanceBalances.value.any { it.asset.equals("USDT", ignoreCase = true) })
      val effectiveUsedFallback = if (hasLiveAcctFallback) 0.0 else eng.allocatedUsedUsdt
      val liveOpenSymsFallback = (
        openPos.map { it.symbol } +
          _futuresAccount.value?.positions?.filter { abs(it.positionAmt) > 0.0 }?.map { it.symbol }.orEmpty()
        ).distinct()
      val eligibilityReport = MinimumOrderEligibilityChecker.evaluateBatch(
        candidates = candidates.map { c ->
          val f = deviceFiltersMap[c.symbol.uppercase()]
          SymbolEligibilityInput(
            symbol = c.symbol,
            lastPrice = c.lastPrice,
            minNotional = f?.minNotional ?: 5.0,
            minQty = f?.minQty ?: 0.0,
            stepSize = f?.stepSize ?: 0.001,
            atrPct = c.indicators.atrPct,
            quantScore = c.indicators.quantScore
          )
        },
        cfg = EligibilityAccountConfig(
          availableUsdt = effectiveAvailFallback,
          usedMarginUsdt = effectiveUsedFallback,
          configuredLeverage = maxLev,
          noLeverageMode = cfg.noLeverageMode,
          maxRiskPerTradePct = cfg.maxRiskPerTradePct,
          maxExposurePct = cfg.maxExposurePct,
          openSymbols = liveOpenSymsFallback
        )
      )
      _eligibilityReport.value = eligibilityReport
      emitLiveEvent(
        "ELIGIBILITY",
        "Order Eligibility: ${eligibilityReport.eligibleCount}/${eligibilityReport.totalChecked} Markets Eligible",
        eligibilityReport.summaryReason,
        eligibilityReport.cheapestEligibleSymbol ?: eligibilityReport.cheapestOverallSymbol ?: "",
        eligibilityReport.eligibleCount > 0
      )
      val eligBySym = eligibilityReport.results.associateBy { it.symbol.uppercase() }
      val eligibleSet = eligibilityReport.results.filter { it.eligible }.map { it.symbol }.toSet()
      val eligibleCandidates = candidates.filter { it.symbol.uppercase() in eligibleSet }
      if (eligibleCandidates.isEmpty()) {
        val fallbackSym = eligibilityReport.cheapestOverallSymbol ?: candidates.first().symbol
        val rejectedItems = candidates.mapIndexed { idx, cItem ->
          val cElig = eligBySym[cItem.symbol.uppercase()]
          val cDir = if (cItem.indicators.quantScore >= 0) "LONG" else "SHORT"
          RankedCandidateDto(
            rank = idx + 1,
            symbol = cItem.symbol,
            direction = cDir,
            confidence = 0.0,
            signalScore = cItem.indicators.qualityScore,
            qualityScore = cItem.indicators.qualityScore,
            entryPrice = cItem.lastPrice,
            recommendedLeverage = maxLev,
            setupType = cItem.indicators.setupRegime,
            source = "ELIGIBILITY_GUARD",
            trendBias = cItem.indicators.trendBias,
            htfTrendBias = cItem.higherTimeframeBias,
            adx14 = cItem.indicators.adx14,
            rsi14 = cItem.indicators.rsi14,
            atrPct = cItem.indicators.atrPct,
            fundingRatePct = cItem.fundingRatePct,
            priorSupport = cItem.indicators.priorSupport,
            priorResistance = cItem.indicators.priorResistance,
            breakoutSignal = cItem.indicators.breakoutSignal,
            breakoutStrength = cItem.indicators.breakoutStrength,
            technicalValid = abs(cItem.indicators.quantScore) >= 24.0,
            technicalReason = "Quality ${com.example.domain.formatScoreDisplay(cItem.indicators.qualityScore)}/100 • Quant ${com.example.domain.formatScoreDisplay(cItem.indicators.quantScore)}",
            strategyPassed = false,
            executionEligible = false,
            eligibilityReason = cElig?.rejectionReason ?: eligibilityReport.summaryReason,
            minRequiredCapitalUsdt = cElig?.minRequiredCapitalUsdt ?: 0.0,
            riskApproved = false,
            status = "REJECTED_ELIGIBILITY",
            rejectionReason = cElig?.rejectionReason ?: eligibilityReport.summaryReason
          )
        }
        val eligBlockedReport = RankedSelectionReportDto(
          totalMarketsAnalyzed = _lastScannedMarketsCount.value,
          deepAnalyzedCount = rejectedItems.size,
          validLongCount = 0,
          validShortCount = 0,
          rejectedCount = rejectedItems.size,
          executionStatus = "NO_VALID_CANDIDATE",
          scannerCategory = scannerCat,
          selectedSymbol = null,
          selectedDirection = null,
          selectedReason = eligibilityReport.summaryReason,
          candidates = rejectedItems
        )
        _rankedSelection.value = eligBlockedReport
        _selfDiagnosis.value = SelfDiagnosisBuilder.fromPipelineState(eligBlockedReport, eligibilityReport, null)
        tradingRepo.recordDecision(
          currentUserId,
          AiDecisionLog(
            userId = currentUserId,
            symbol = fallbackSym,
            action = "NO_TRADE",
            mode = "${cfg.tradingMode}_FUTURES",
            confidence = 0.0,
            entryPrice = 0.0,
            stopLoss = 0.0,
            takeProfit = 0.0,
            riskRewardRatio = 0.0,
            positionFraction = 0.0,
            technicalSummary = "Minimum Order Eligibility Checker blocked all markets.",
            reasoning = eligibilityReport.summaryReason.take(1190),
            riskApproved = false,
            rejectionReason = eligibilityReport.results.joinToString(" | ") { it.rejectionReason }.take(590)
          )
        )
        tradingRepo.updateEngineState(
          currentUserId,
          effectiveStatus,
          cfg.tradingMode,
          eng.allocatedUsedUsdt,
          eng.dailyPnlUsdt,
          eng.totalRealizedPnlUsdt,
          eng.openPositionsCount,
          eng.cycleCount + 1L,
          eligibilityReport.summaryReason.take(280)
        )
        if (showBanner) _actionBanner.value = eligibilityReport.summaryReason
        return
      }

      val skippedEligSummary = eligibilityReport.results.filter { !it.eligible }
        .joinToString("; ") { "${it.symbol}: ${it.rejectionCode} (min $${"%.2f".format(it.minRequiredCapitalUsdt)})" }
      val prop = aiAgent.analyzeMarkets(
        candidates = eligibleCandidates,
        allocatedCapitalUsdt = effectiveAvailFallback,
        usedCapitalUsdt = effectiveUsedFallback,
        openSymbols = liveOpenSymsFallback,
        recentPerformanceSummary = "Futures Daily=${eng.dailyPnlUsdt} | Scanner=$catLabel | Scanned=${_lastScannedMarketsCount.value}" +
          (if (skippedEligSummary.isNotBlank()) " | Eligibility Skipped: $skippedEligSummary" else ""),
        configuredModel = aiCfg.modelId,
        temperature = aiCfg.temperature,
        minConfidence = aiCfg.minConfidence,
        allowNoTrade = aiCfg.allowNoTrade,
        defaultSlPct = cfg.stopLossDefaultPct,
        defaultTpPct = cfg.takeProfitDefaultPct,
        marketCategory = "FUTURES",
        futuresLeverage = maxLev,
        noLeverageMode = cfg.noLeverageMode
      )
      val aiTopSym = prop.symbol.trim().uppercase()
      val propActionUpper = prop.action.uppercase()
      val aiHasDirection = propActionUpper in listOf("BUY", "LONG", "SHORT", "SELL")
      val orderedQueue = buildList {
        val aiCand = eligibleCandidates.firstOrNull { it.symbol.equals(aiTopSym, ignoreCase = true) }
        if (aiCand != null && aiHasDirection) add(aiCand)
        eligibleCandidates
          .filterNot { aiCand != null && aiHasDirection && it.symbol.equals(aiCand.symbol, ignoreCase = true) }
          .sortedWith(compareByDescending<AiMarketCandidate> { it.indicators.qualityScore }.thenByDescending { abs(it.indicators.quantScore) })
          .forEach { add(it) }
      }
      emitLiveEvent(
        "SCORING",
        "AI Top Pick ${aiTopSym.ifBlank { orderedQueue.first().symbol }}: ${prop.action} • Evaluating ${orderedQueue.size} Ranked",
        "Scanned ${_lastScannedMarketsCount.value} $catLabel markets • Conf ${(prop.confidence * 100).toInt()}%",
        aiTopSym.ifBlank { orderedQueue.first().symbol },
        aiHasDirection
      )

      var fallbackWinner: RankedCandidateDto? = null
      var fallbackWinnerCand: AiMarketCandidate? = null
      var fallbackWinEntry = 0.0
      var fallbackWinSl = 0.0
      var fallbackWinTp = 0.0
      var fallbackWinRr = 0.0
      var fallbackWinLev = maxLev
      var fallbackExecuted = false
      var lastFallbackReason = prop.reasoning
      val evaluatedMap = linkedMapOf<String, RankedCandidateDto>()

      for ((qIdx, cItem) in orderedQueue.withIndex()) {
        val isAiTop = cItem.symbol.equals(aiTopSym, ignoreCase = true) && aiHasDirection
        val cAction = if (isAiTop) {
          if (propActionUpper in listOf("SHORT", "SELL")) "SHORT" else "LONG"
        } else {
          if (cItem.indicators.quantScore >= 0) "LONG" else "SHORT"
        }
        val isShort = cAction == "SHORT"
        val entry = if (isAiTop && prop.entryPrice > 0.0) prop.entryPrice else cItem.lastPrice
        val slDistPct = maxOf(cfg.stopLossDefaultPct / 100.0, (cItem.indicators.atrPct * 1.35) / 100.0).coerceIn(0.005, 0.08)
        val sl = if (isAiTop && prop.stopLoss > 0.0) {
          prop.stopLoss
        } else if (isShort) {
          entry * (1.0 + slDistPct)
        } else {
          entry * (1.0 - slDistPct)
        }
        val tpDistPct = maxOf(cfg.takeProfitDefaultPct / 100.0, slDistPct * cfg.minRiskRewardRatio.coerceAtLeast(1.8))
        val tp = if (isAiTop && prop.takeProfit > 0.0) {
          prop.takeProfit
        } else if (isShort) {
          entry * (1.0 - tpDistPct)
        } else {
          entry * (1.0 + tpDistPct)
        }
        val cConfidence = if (isAiTop && prop.confidence > 0.0) {
          prop.confidence
        } else {
          (0.56 + cItem.indicators.qualityScore * 0.0038).coerceIn(0.56, 0.91)
        }
        val lev = if (cfg.noLeverageMode) 1 else ((if (isAiTop) prop.recommendedLeverage.takeIf { it in 1..maxLev } else null) ?: maxLev)
        val candFilterFallback = deviceFiltersMap[cItem.symbol.uppercase()]
        val cElig = eligBySym[cItem.symbol.uppercase()]

        val gateResult = StrategyGateEvaluator.evaluateStrategyAndMarketGate(
          action = cAction,
          symbol = cItem.symbol,
          confidence = cConfidence,
          entryPrice = entry,
          stopLoss = sl,
          takeProfit = tp,
          snap = cItem.indicators,
          higherTimeframeBias = cItem.higherTimeframeBias,
          fundingRatePct = cItem.fundingRatePct,
          activeStrategies = activeStrategies,
          candles = barsBySymbol[cItem.symbol] ?: emptyList(),
          minConfidence = aiCfg.minConfidence,
          minRiskRewardRatio = cfg.minRiskRewardRatio
        )
        _lastStrategyGate.value = gateResult
        emitLiveEvent(
          "STRATEGY_GATE",
          if (gateResult.passed) "Strategy Gate Passed (#${qIdx + 1} ${cItem.symbol})" else "Strategy Gate Blocked (#${qIdx + 1} ${cItem.symbol})",
          gateResult.summaryReason,
          cItem.symbol,
          gateResult.passed
        )

        val risk = DeterministicRiskValidator.evaluate(
          RiskEvaluationInput(
            action = cAction,
            symbol = cItem.symbol,
            confidence = cConfidence,
            entryPrice = entry,
            stopLoss = sl,
            takeProfit = tp,
            positionFraction = (if (isAiTop) prop.positionFraction.takeIf { it > 0.0 } else null) ?: 0.35,
            allocatedCapitalUsdt = effectiveAvailFallback,
            usedCapitalUsdt = effectiveUsedFallback,
            dailyPnlUsdt = eng.dailyPnlUsdt,
            openPositionsCount = liveOpenSymsFallback.size,
            openSymbols = liveOpenSymsFallback,
            maxRiskPerTradePct = cfg.maxRiskPerTradePct,
            maxDailyLossPct = cfg.maxDailyLossPct,
            maxOpenPositions = cfg.maxOpenPositions.toInt(),
            maxExposurePct = cfg.maxExposurePct,
            minRiskRewardRatio = cfg.minRiskRewardRatio,
            engineStatus = effectiveStatus,
            tradingMode = cfg.tradingMode,
            liveModeUnlocked = prof.liveModeUnlocked,
            minConfidence = aiCfg.minConfidence,
            marketCategory = "FUTURES",
            futuresLeverage = lev,
            noLeverageMode = cfg.noLeverageMode,
            minNotionalUsdt = candFilterFallback?.minNotional ?: 5.0,
            minQty = candFilterFallback?.minQty ?: 0.0,
            stepSize = candFilterFallback?.stepSize ?: 0.0
          )
        )

        val trendScore = ((abs(cItem.indicators.quantScore) / 100.0) * 25.0).coerceIn(0.0, 25.0)
        val techScore = (cItem.indicators.qualityScore * 0.25).coerceIn(0.0, 25.0)
        val srScore = (if (cItem.indicators.breakoutSignal != "NONE") 15.0 + (cItem.indicators.breakoutStrength / 10.0) else 10.0).coerceIn(0.0, 25.0)
        val riskScore = if (risk.approved && gateResult.passed) 25.0 else if (gateResult.passed) 12.0 else 4.0
        val dtoBase = RankedCandidateDto(
          rank = qIdx + 1,
          symbol = cItem.symbol,
          direction = cAction,
          confidence = cConfidence,
          signalScore = cItem.indicators.qualityScore,
          qualityScore = cItem.indicators.qualityScore,
          trendScore = trendScore,
          technicalScore = techScore,
          breakoutSrScore = srScore,
          riskScore = riskScore,
          entryPrice = entry,
          stopLoss = sl,
          takeProfit = tp,
          riskRewardRatio = risk.riskRewardRatio,
          positionFraction = if (isAiTop) prop.positionFraction else 0.35,
          recommendedLeverage = lev,
          setupType = if (isAiTop && prop.setupType.isNotBlank()) prop.setupType else cItem.indicators.setupRegime,
          source = if (isAiTop) prop.modelUsed else "DEVICE_QUANT_QUEUE",
          trendBias = cItem.indicators.trendBias,
          htfTrendBias = cItem.higherTimeframeBias,
          adx14 = cItem.indicators.adx14,
          rsi14 = cItem.indicators.rsi14,
          atrPct = cItem.indicators.atrPct,
          fundingRatePct = cItem.fundingRatePct,
          priorSupport = cItem.indicators.priorSupport,
          priorResistance = cItem.indicators.priorResistance,
          breakoutSignal = cItem.indicators.breakoutSignal,
          breakoutStrength = cItem.indicators.breakoutStrength,
          technicalValid = abs(cItem.indicators.quantScore) >= 24.0,
          technicalReason = "Quality ${com.example.domain.formatScoreDisplay(cItem.indicators.qualityScore)}/100 • ADX ${"%.1f".format(cItem.indicators.adx14)} • RSI ${"%.1f".format(cItem.indicators.rsi14)}",
          strategyPassed = gateResult.passed,
          strategyReason = gateResult.summaryReason,
          executionEligible = true,
          eligibilityReason = cElig?.rejectionReason.orEmpty(),
          minRequiredCapitalUsdt = cElig?.minRequiredCapitalUsdt ?: 0.0,
          riskApproved = risk.approved,
          riskReason = risk.reason,
          status = "STANDBY_VALID",
          rejectionReason = "",
          technicalSummary = if (isAiTop) prop.technicalSummary else cItem.indicators.setupRegime,
          reasoning = if (isAiTop) prop.reasoning else gateResult.summaryReason
        )

        if (!gateResult.passed) {
          lastFallbackReason = gateResult.summaryReason
          evaluatedMap[cItem.symbol.uppercase()] = dtoBase.copy(
            status = "REJECTED_STRATEGY",
            rejectionReason = gateResult.summaryReason
          )
          emitLiveEvent("QUEUE", "Advancing Past #${qIdx + 1} ${cItem.symbol}", gateResult.summaryReason, cItem.symbol, false)
          continue
        }
        if (!risk.approved) {
          lastFallbackReason = risk.reason
          evaluatedMap[cItem.symbol.uppercase()] = dtoBase.copy(
            status = "REJECTED_RISK",
            rejectionReason = risk.reason
          )
          emitLiveEvent("QUEUE", "Risk Rejected #${qIdx + 1} ${cItem.symbol}", risk.reason, cItem.symbol, false)
          continue
        }

        val setupTag = dtoBase.setupType.takeIf { it.isNotBlank() && it != "NONE" }?.let { "[$it] " } ?: ""
        if (cfg.tradingMode == "PAPER") {
          val decId = tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = cItem.symbol,
              action = cAction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = cConfidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              riskRewardRatio = risk.riskRewardRatio,
              positionFraction = dtoBase.positionFraction,
              technicalSummary = "$setupTag${dtoBase.technicalSummary}".take(590),
              reasoning = "${dtoBase.reasoning} [${dtoBase.source}]".take(1190),
              riskApproved = true,
              rejectionReason = ""
            )
          ).getOrElse { "" }
          val posSide = if (isShort) "SHORT" else "LONG"
          val orderSide = if (isShort) "SELL" else "BUY"
          val fee = risk.notionalUsdt * 0.0004
          val marginUsed = risk.notionalUsdt / lev.toDouble()
          tradingRepo.openPositionAndTrade(
            currentUserId,
            SpotPosition(userId = currentUserId, symbol = cItem.symbol, mode = "PAPER", marketCategory = "FUTURES", positionSide = posSide, leverage = lev.toLong(), marginUsdt = marginUsed, entryPrice = entry, currentPrice = entry, quantity = risk.quantity, notionalUsdt = risk.notionalUsdt, stopLoss = sl, takeProfit = tp, unrealizedPnlUsdt = -fee, status = "OPEN"),
            TradeRecord(userId = currentUserId, symbol = cItem.symbol, side = orderSide, mode = "PAPER", marketCategory = "FUTURES", positionSide = posSide, leverage = lev.toLong(), orderType = "MARKET", quantity = risk.quantity, price = entry, notionalUsdt = risk.notionalUsdt, feeUsdt = fee, realizedPnlUsdt = 0.0, binanceOrderId = "PAPER-FUT-${System.currentTimeMillis()}", decisionId = decId, status = "SIMULATED")
          )
          fallbackWinner = dtoBase.copy(status = "EXECUTED", rejectionReason = "")
          evaluatedMap[cItem.symbol.uppercase()] = fallbackWinner
          fallbackWinnerCand = cItem
          fallbackWinEntry = entry
          fallbackWinSl = sl
          fallbackWinTp = tp
          fallbackWinRr = risk.riskRewardRatio
          fallbackWinLev = lev
          fallbackExecuted = true
          lastFallbackReason = risk.reason
          tradingRepo.updateEngineState(currentUserId, effectiveStatus, "PAPER", eng.allocatedUsedUsdt + marginUsed, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount + 1L, eng.cycleCount + 1L, "AI Paper Futures $posSide ${lev}x ${cItem.symbol} @ ${formatCryptoPrice(entry)}")
          orderCoordinator.recordNotification("AI", "AI Paper Futures $posSide ${lev}x", "#${qIdx + 1} ${cItem.symbol} @ ${formatCryptoPrice(entry)}", cItem.symbol)
          emitLiveEvent("EXECUTED", "Opened Paper $posSide ${lev}x: #${qIdx + 1} ${cItem.symbol}", "Entry ${formatCryptoPrice(entry)} • SL ${formatCryptoPrice(sl)} • TP ${formatCryptoPrice(tp)}", cItem.symbol, true)
          break
        } else if (effectiveStatus == "RUNNING") {
          val posSide = if (isShort) "SHORT" else "LONG"
          val orderSide = if (isShort) "SELL" else "BUY"
          val orderAttempt = runCatching {
            executeFuturesOrderWithFallback(
              api,
              BinanceSpotOrderRequest(
                symbol = cItem.symbol,
                side = orderSide,
                type = "MARKET",
                quantity = risk.quantity.takeIf { it > 0.0 },
                notionalUsdt = risk.notionalUsdt,
                stopLoss = sl,
                takeProfit = tp,
                marketCategory = "FUTURES",
                leverage = lev,
                marginType = cfg.futuresMarginType,
                reduceOnly = false,
                noLeverageMode = cfg.noLeverageMode
              )
            )
          }
          if (orderAttempt.isFailure) {
            val orderErr = orderAttempt.exceptionOrNull()!!
            if (orderErr is CancellationException ||
              DirectBinanceFuturesClient.isBinanceCredentialRejection(orderErr) ||
              DirectBinanceFuturesClient.isTimeoutError(orderErr)
            ) {
              throw orderErr
            }
            val errMsg = formatNetworkThrowable(orderErr)
            lastFallbackReason = "Order failed on ${cItem.symbol}: $errMsg"
            evaluatedMap[cItem.symbol.uppercase()] = dtoBase.copy(status = "REJECTED_RISK", riskApproved = false, riskReason = lastFallbackReason, rejectionReason = lastFallbackReason)
            emitLiveEvent("QUEUE", "Order Rejected #${qIdx + 1} ${cItem.symbol}, Trying Next", errMsg, cItem.symbol, false)
            continue
          }
          val placed = orderAttempt.getOrThrow()
          val fillPx = placed.order.avgFillPrice.takeIf { it > 0.0 } ?: entry
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = cItem.symbol,
              action = cAction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = cConfidence,
              entryPrice = fillPx,
              stopLoss = sl,
              takeProfit = tp,
              riskRewardRatio = risk.riskRewardRatio,
              positionFraction = dtoBase.positionFraction,
              technicalSummary = "$setupTag${dtoBase.technicalSummary}".take(590),
              reasoning = "${dtoBase.reasoning} [${dtoBase.source}]".take(1190),
              riskApproved = true,
              rejectionReason = ""
            )
          )
          val liveKey = "${cItem.symbol}_$posSide"
          trackedLivePositions[liveKey] = TrackedLivePositionMeta(
            key = liveKey,
            symbol = cItem.symbol,
            positionSide = posSide,
            leverage = lev,
            mode = cfg.tradingMode,
            openedAtMs = System.currentTimeMillis(),
            entryPrice = fillPx,
            lastMarkPrice = fillPx,
            quantity = placed.order.executedQty.takeIf { it > 0.0 } ?: risk.quantity,
            notionalUsdt = risk.notionalUsdt,
            initialMarginUsdt = (risk.notionalUsdt / lev.toDouble()).coerceAtLeast(0.01),
            lastUnrealizedPnlUsdt = 0.0,
            liquidationPrice = 0.0,
            stopLoss = sl,
            takeProfit = tp
          )
          fetchBalancesInternal(false)
          val slTpNote = "SL=${if (placed.order.stopLossVerified) "OK(${placed.order.stopLossOrderId})" else "PENDING"} TP=${if (placed.order.takeProfitVerified) "OK(${placed.order.takeProfitOrderId})" else "PENDING"}${placed.order.bracketWarning?.let { " [$it]" } ?: ""}"
          fallbackWinner = dtoBase.copy(status = "EXECUTED", rejectionReason = "")
          evaluatedMap[cItem.symbol.uppercase()] = fallbackWinner
          fallbackWinnerCand = cItem
          fallbackWinEntry = fillPx
          fallbackWinSl = sl
          fallbackWinTp = tp
          fallbackWinRr = risk.riskRewardRatio
          fallbackWinLev = lev
          fallbackExecuted = true
          lastFallbackReason = risk.reason
          tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount + 1L, "AI ${cfg.tradingMode} Futures $posSide ${lev}x ${cItem.symbol} @ ${formatCryptoPrice(fillPx)} ($slTpNote)")
          orderCoordinator.recordNotification("AI", "AI ${cfg.tradingMode} Futures $posSide ${lev}x", "#${qIdx + 1} ${cItem.symbol} ID ${placed.order.orderId} Qty ${placed.order.executedQty} @ ${formatCryptoPrice(fillPx)} ($slTpNote)", cItem.symbol)
          emitLiveEvent("EXECUTED", "Executed ${cfg.tradingMode} $posSide ${lev}x: #${qIdx + 1} ${cItem.symbol}", "Fill ${formatCryptoPrice(fillPx)} • Qty ${placed.order.executedQty} • $slTpNote", cItem.symbol, true)
          break
        } else {
          fallbackWinner = dtoBase.copy(status = "SELECTED", rejectionReason = "")
          evaluatedMap[cItem.symbol.uppercase()] = fallbackWinner
          fallbackWinnerCand = cItem
          fallbackWinEntry = entry
          fallbackWinSl = sl
          fallbackWinTp = tp
          fallbackWinRr = risk.riskRewardRatio
          fallbackWinLev = lev
          lastFallbackReason = "Engine STOPPED; #${qIdx + 1} ${cItem.symbol} $cAction validated (${risk.reason})."
          tradingRepo.recordDecision(
            currentUserId,
            AiDecisionLog(
              userId = currentUserId,
              symbol = cItem.symbol,
              action = cAction,
              mode = "${cfg.tradingMode}_FUTURES",
              confidence = cConfidence,
              entryPrice = entry,
              stopLoss = sl,
              takeProfit = tp,
              riskRewardRatio = risk.riskRewardRatio,
              positionFraction = dtoBase.positionFraction,
              technicalSummary = "$setupTag${dtoBase.technicalSummary}".take(590),
              reasoning = "${dtoBase.reasoning} [${dtoBase.source}]".take(1190),
              riskApproved = true,
              rejectionReason = ""
            )
          )
          tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount + 1L, "$cAction ${cItem.symbol} • Engine not RUNNING".take(280))
          emitLiveEvent("BLOCKED", "$cAction ${cItem.symbol} Awaiting START AI", lastFallbackReason, cItem.symbol, false)
          break
        }
      }

      if (fallbackWinner == null) {
        val leadCand = orderedQueue.first()
        tradingRepo.recordDecision(
          currentUserId,
          AiDecisionLog(
            userId = currentUserId,
            symbol = leadCand.symbol,
            action = "NO_TRADE",
            mode = "${cfg.tradingMode}_FUTURES",
            confidence = prop.confidence,
            entryPrice = 0.0,
            stopLoss = 0.0,
            takeProfit = 0.0,
            riskRewardRatio = 0.0,
            positionFraction = 0.0,
            technicalSummary = "Evaluated ${orderedQueue.size} ranked candidates; 0 passed all gates.",
            reasoning = lastFallbackReason.take(1190),
            riskApproved = false,
            rejectionReason = evaluatedMap.values.take(5).joinToString(" | ") { "${it.symbol}: ${it.rejectionReason}" }.take(590)
          )
        )
        tradingRepo.updateEngineState(currentUserId, effectiveStatus, cfg.tradingMode, eng.allocatedUsedUsdt, eng.dailyPnlUsdt, eng.totalRealizedPnlUsdt, eng.openPositionsCount, eng.cycleCount + 1L, "NO_TRADE • $lastFallbackReason".take(280))
        emitLiveEvent("BLOCKED", "All ${orderedQueue.size} Ranked Candidates Blocked", lastFallbackReason, leadCand.symbol, false)
      }

      var rankCounter = 1
      val fullFallbackRanked = buildList {
        orderedQueue.forEach { cItem ->
          val evaluated = evaluatedMap[cItem.symbol.uppercase()]
          if (evaluated != null) {
            add(evaluated.copy(rank = rankCounter++))
          } else {
            val cDir = if (cItem.indicators.quantScore >= 0) "LONG" else "SHORT"
            add(
              RankedCandidateDto(
                rank = rankCounter++,
                symbol = cItem.symbol,
                direction = cDir,
                confidence = (0.55 + cItem.indicators.qualityScore * 0.0038).coerceIn(0.55, 0.91),
                signalScore = cItem.indicators.qualityScore,
                qualityScore = cItem.indicators.qualityScore,
                entryPrice = cItem.lastPrice,
                recommendedLeverage = maxLev,
                setupType = cItem.indicators.setupRegime,
                source = "DEVICE_QUANT_QUEUE",
                trendBias = cItem.indicators.trendBias,
                htfTrendBias = cItem.higherTimeframeBias,
                adx14 = cItem.indicators.adx14,
                rsi14 = cItem.indicators.rsi14,
                atrPct = cItem.indicators.atrPct,
                fundingRatePct = cItem.fundingRatePct,
                priorSupport = cItem.indicators.priorSupport,
                priorResistance = cItem.indicators.priorResistance,
                breakoutSignal = cItem.indicators.breakoutSignal,
                breakoutStrength = cItem.indicators.breakoutStrength,
                technicalValid = abs(cItem.indicators.quantScore) >= 24.0,
                technicalReason = "Quality ${com.example.domain.formatScoreDisplay(cItem.indicators.qualityScore)}/100 • ADX ${"%.1f".format(cItem.indicators.adx14)} • RSI ${"%.1f".format(cItem.indicators.rsi14)}",
                strategyPassed = true,
                executionEligible = true,
                minRequiredCapitalUsdt = eligBySym[cItem.symbol.uppercase()]?.minRequiredCapitalUsdt ?: 0.0,
                riskApproved = true,
                status = "STANDBY_VALID"
              )
            )
          }
        }
        candidates.filter { it.symbol.uppercase() !in eligibleSet }.forEach { cItem ->
          val cElig = eligBySym[cItem.symbol.uppercase()]
          add(
            RankedCandidateDto(
              rank = rankCounter++,
              symbol = cItem.symbol,
              direction = if (cItem.indicators.quantScore >= 0.0) "LONG" else "SHORT",
              confidence = 0.0,
              signalScore = cItem.indicators.qualityScore,
              qualityScore = cItem.indicators.qualityScore,
              entryPrice = cItem.lastPrice,
              recommendedLeverage = maxLev,
              setupType = cItem.indicators.setupRegime,
              source = "ELIGIBILITY_GUARD",
              trendBias = cItem.indicators.trendBias,
              htfTrendBias = cItem.higherTimeframeBias,
              adx14 = cItem.indicators.adx14,
              rsi14 = cItem.indicators.rsi14,
              atrPct = cItem.indicators.atrPct,
              fundingRatePct = cItem.fundingRatePct,
              priorSupport = cItem.indicators.priorSupport,
              priorResistance = cItem.indicators.priorResistance,
              breakoutSignal = cItem.indicators.breakoutSignal,
              breakoutStrength = cItem.indicators.breakoutStrength,
              technicalValid = abs(cItem.indicators.quantScore) >= 24.0,
              technicalReason = "Quality ${com.example.domain.formatScoreDisplay(cItem.indicators.qualityScore)}/100",
              strategyPassed = false,
              executionEligible = false,
              eligibilityReason = cElig?.rejectionReason.orEmpty(),
              minRequiredCapitalUsdt = cElig?.minRequiredCapitalUsdt ?: 0.0,
              riskApproved = false,
              status = "REJECTED_ELIGIBILITY",
              rejectionReason = cElig?.rejectionReason ?: "Below minimum capital/notional requirement"
            )
          )
        }
      }

      val fallbackReport = RankedSelectionReportDto(
        totalMarketsAnalyzed = _lastScannedMarketsCount.value,
        deepAnalyzedCount = fullFallbackRanked.size,
        validLongCount = fullFallbackRanked.count { it.direction == "LONG" && it.technicalValid && it.strategyPassed },
        validShortCount = fullFallbackRanked.count { it.direction == "SHORT" && it.technicalValid && it.strategyPassed },
        rejectedCount = fullFallbackRanked.count { it.status.startsWith("REJECTED_") },
        executionStatus = when {
          fallbackExecuted -> "EXECUTED"
          fallbackWinner != null -> "READY_AWAITING_START"
          else -> "NO_VALID_CANDIDATE"
        },
        scannerCategory = scannerCat,
        selectedSymbol = fallbackWinner?.symbol,
        selectedDirection = fallbackWinner?.direction,
        selectedReason = if (fallbackWinner != null) {
          "${if (fallbackExecuted) "Executed" else "Selected"} #${fallbackWinner.rank} ${fallbackWinner.symbol} ${fallbackWinner.direction} (${(fallbackWinner.confidence * 100).toInt()}%, R:R 1:${"%.2f".format(fallbackWinRr)})"
        } else {
          lastFallbackReason.ifBlank { prop.reasoning }
        },
        candidates = fullFallbackRanked
      )
      _rankedSelection.value = fallbackReport
      _selfDiagnosis.value = SelfDiagnosisBuilder.fromPipelineState(fallbackReport, eligibilityReport, _lastStrategyGate.value)
      val bannerSym = fallbackWinnerCand?.symbol ?: orderedQueue.first().symbol
      val bannerAct = fallbackWinner?.direction ?: "NO_TRADE"
      if (showBanner) _actionBanner.value = "$bannerAct $bannerSym (${fallbackWinLev}x) — $lastFallbackReason"
  }

  private suspend fun buildDeviceMarketSnapshotsForWorker(
    watchlist: List<String>,
    scannerCategory: String
  ): Pair<List<BackendTechnicalSnapshotDto>, Int> {
    val normCat = ScannerCategory.normalize(scannerCategory)
    val scanBroad = normCat != ScannerCategory.FAV
    val allTickers = if (scanBroad) {
      explorerTickersState.value.ifEmpty {
        withTimeoutOrNull(5_000L) { marketRepo.fetchExplorerMarkets().getOrNull() } ?: emptyList()
      }
    } else emptyList()
    val scannedTotal = if (allTickers.isNotEmpty()) allTickers.size else watchlist.size
    val symbolsPool = if (scanBroad && allTickers.isNotEmpty()) {
      ScannerCategory.filterAndRankTickers(normCat, allTickers, watchlist, 24).map { it.symbol }
    } else {
      watchlist.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().take(15)
    }
    val tickerBySym = (allTickers + tickersState.value).associateBy { it.symbol }
    val fundingBySym = fundingRatesState.value.associate { it.symbol to it.fundingRatePct }
    val sem = Semaphore(4)

    val initial = withTimeoutOrNull(10_000L) {
      coroutineScope {
        symbolsPool.map { sym ->
          async {
            sem.withPermit {
              val bars = withTimeoutOrNull(4_000L) {
                marketRepo.fetchKlines(sym, "1h", 80, false).getOrNull()
              }?.takeIf { it.size >= 25 } ?: return@async null
              sym to TechnicalIndicators.analyze(sym, bars)
            }
          }
        }.awaitAll().filterNotNull()
      }
    } ?: emptyList()
    if (initial.isEmpty()) return emptyList<BackendTechnicalSnapshotDto>() to scannedTotal

    val bullTop = initial.filter { it.second.quantScore > 0 }.sortedByDescending { it.second.qualityScore * 100 + it.second.quantScore }.take(6)
    val bearTop = initial.filter { it.second.quantScore < 0 }.sortedByDescending { it.second.qualityScore * 100 + abs(it.second.quantScore) }.take(6)
    val topFinalists = (bullTop + bearTop)
      .ifEmpty { initial.sortedByDescending { it.second.qualityScore * 100 + abs(it.second.quantScore) }.take(12) }
      .distinctBy { it.first }
      .sortedByDescending { it.second.qualityScore * 100 + abs(it.second.quantScore) }
      .take(12)
    val snapshots = withTimeoutOrNull(6_000L) {
      coroutineScope {
        topFinalists.map { (sym, snap) ->
          async {
            sem.withPermit {
              val htfBias = withTimeoutOrNull(3_000L) {
                marketRepo.fetchKlines(sym, "4h", 60, false).getOrNull()
              }?.takeIf { it.size >= 25 }
                ?.let { TechnicalIndicators.analyze(sym, it).trendBias } ?: "NEUTRAL"
              val t = tickerBySym[sym]
              BackendTechnicalSnapshotDto(
                symbol = sym,
                lastPrice = t?.lastPrice ?: snap.lastPrice,
                change24hPct = t?.priceChangePercent ?: 0.0,
                quoteVolume24h = t?.quoteVolume ?: 0.0,
                rsi14 = snap.rsi14,
                ema9 = snap.ema9,
                ema21 = snap.ema21,
                ema50 = snap.ema50,
                macdLine = snap.macdLine,
                macdSignal = snap.macdSignal,
                atr14 = snap.atr14,
                atrPct = snap.atrPct,
                adx14 = snap.adx14,
                vwap = snap.vwap,
                vwapDistancePct = snap.vwapDistancePct,
                bbPercentB = snap.bbPercentB,
                emaAlignment = snap.emaAlignment,
                recentSupport = snap.recentSupport,
                recentResistance = snap.recentResistance,
                priorSupport = snap.priorSupport,
                priorResistance = snap.priorResistance,
                breakoutSignal = snap.breakoutSignal,
                breakoutStrength = snap.breakoutStrength,
                volumeSurgeRatio = snap.volumeRatio,
                trendBias = snap.trendBias,
                htfTrendBias = htfBias,
                fundingRatePct = fundingBySym[sym] ?: 0.0,
                quantScore = snap.quantScore
              )
            }
          }
        }.awaitAll()
      }
    } ?: topFinalists.map { (sym, snap) ->
      val t = tickerBySym[sym]
      BackendTechnicalSnapshotDto(
        symbol = sym,
        lastPrice = t?.lastPrice ?: snap.lastPrice,
        change24hPct = t?.priceChangePercent ?: 0.0,
        quoteVolume24h = t?.quoteVolume ?: 0.0,
        rsi14 = snap.rsi14,
        ema9 = snap.ema9,
        ema21 = snap.ema21,
        ema50 = snap.ema50,
        macdLine = snap.macdLine,
        macdSignal = snap.macdSignal,
        atr14 = snap.atr14,
        atrPct = snap.atrPct,
        adx14 = snap.adx14,
        vwap = snap.vwap,
        vwapDistancePct = snap.vwapDistancePct,
        bbPercentB = snap.bbPercentB,
        emaAlignment = snap.emaAlignment,
        recentSupport = snap.recentSupport,
        recentResistance = snap.recentResistance,
        priorSupport = snap.priorSupport,
        priorResistance = snap.priorResistance,
        breakoutSignal = snap.breakoutSignal,
        breakoutStrength = snap.breakoutStrength,
        volumeSurgeRatio = snap.volumeRatio,
        trendBias = snap.trendBias,
        htfTrendBias = "NEUTRAL",
        fundingRatePct = fundingBySym[sym] ?: 0.0,
        quantScore = snap.quantScore
      )
    }
    return snapshots to scannedTotal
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
        val (visionProvider, _, visionFailover) = resolveWorkerAiGatewayPrefs(aiCfg.modelId)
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
            modelId = if (visionProvider == AiProviderCatalog.PROVIDER_GEMINI) AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId) else "",
            preferredProvider = visionProvider,
            allowProviderFailover = visionFailover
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

