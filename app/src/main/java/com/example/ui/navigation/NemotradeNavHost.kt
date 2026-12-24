package com.example.ui.navigation

import android.Manifest
import android.content.Intent
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.local.AppPreferencesStore
import com.example.data.local.LocalPinSession
import com.example.data.local.NemotradeDatabase
import com.example.data.local.SecureBinanceVault
import com.example.data.model.AiConfig
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingFeaturesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.AppStrings
import com.example.domain.SelfDiagnosisUiModel
import com.example.domain.stringsFor
import androidx.core.content.ContextCompat
import com.example.ui.TradingViewModel
import com.example.ui.UiState
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOutUser
import com.example.ui.notifications.OsNotificationPermission
import com.example.ui.notifications.TradeNotificationDispatcher
import com.example.ui.screens.ai.AiCenterScreen
import com.example.ui.screens.home.HomeDashboardScreen
import com.example.ui.screens.markets.CoinDetailScreen
import com.example.ui.screens.markets.MarketsExplorerScreen
import com.example.ui.screens.notifications.NotificationsScreen
import com.example.ui.screens.portfolio.AiPerformanceScreen
import com.example.ui.screens.portfolio.PortfolioAssetScreen
import com.example.ui.screens.settings.AiAgentConfigScreen
import com.example.ui.screens.settings.BinanceConnectionScreen
import com.example.ui.screens.settings.CapitalManagementScreen
import com.example.ui.screens.settings.ControlHubScreen
import com.example.ui.screens.settings.RiskManagementScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.strategies.AiDecisionLogsScreen
import com.example.ui.screens.strategies.StrategiesScreen
import com.example.ui.screens.strategies.TradingHistoryScreen
import com.example.modules.common.RealModulesBackendClient
import com.example.modules.common.RealModulesDirectGateway
import com.example.modules.autonomousengine.AutonomousEngineBackendClient
import com.example.modules.autonomousengine.AutonomousEngineScreen
import com.example.modules.autonomousengine.AutonomousEngineViewModel
import com.example.modules.marketintelligence.MarketIntelligenceBackendClient
import com.example.modules.marketintelligence.MarketIntelligenceScreen
import com.example.modules.marketintelligence.MarketIntelligenceViewModel
import com.example.modules.capitalprotection.CapitalProtectionBackendClient
import com.example.modules.capitalprotection.CapitalProtectionScreen
import com.example.modules.capitalprotection.CapitalProtectionViewModel
import com.example.modules.profitoptimization.ProfitOptimizationBackendClient
import com.example.modules.profitoptimization.ProfitOptimizationScreen
import com.example.modules.profitoptimization.ProfitOptimizationViewModel
import com.example.modules.selflearning.SelfLearningBackendClient
import com.example.modules.selflearning.SelfLearningScreen
import com.example.modules.selflearning.SelfLearningViewModel
import com.example.modules.microgrowth.MicroGrowthBackendClient
import com.example.modules.microgrowth.MicroGrowthGateway
import com.example.modules.microgrowth.MicroGrowthScreen
import com.example.modules.microgrowth.MicroGrowthViewModel
import com.example.modules.quicktrading.QuickTradingScreen
import com.example.modules.quicktrading.QuickTradingStore
import com.example.modules.quicktrading.QuickTradingViewModel
import com.example.modules.signaltrading.SignalTradingScreen
import com.example.modules.signaltrading.SignalTradingStore
import com.example.modules.signaltrading.SignalTradingViewModel
import com.example.ui.screens.tools.ToolsHubScreen
import com.example.ui.screens.trade.TradeTerminalScreen
import com.example.ui.screens.tradingcenter.TradingCenterScreen
import com.example.ui.components.LanguageSwitcher
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.CreamInset
import com.example.ui.theme.EmeraldGradient
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.HeroEmeraldGradient
import com.example.ui.theme.OnHeroMuted
import com.example.ui.theme.OnHeroText
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.NemotradeTheme
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.ThemeAccentPreset
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.WarningAmber
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

@Composable
fun AppRoot(
  pendingNotificationDestination: String? = null,
  onNotificationDestinationConsumed: () -> Unit = {}
) {
  val context = LocalContext.current
  val prefsStore = remember(context) { AppPreferencesStore(context.applicationContext) }
  val savedLang by prefsStore.languageFlow.collectAsStateWithLifecycle(initialValue = "ar")
  val savedThemeMode by prefsStore.themeModeFlow.collectAsStateWithLifecycle(
    initialValue = prefsStore.mirroredThemeModeOrDefault()
  )
  val rootScope = rememberCoroutineScope()

  val hasFirebase = remember(context) { FirebaseApp.getApps(context.applicationContext).isNotEmpty() }
  var currentUser by remember { mutableStateOf(if (hasFirebase) Firebase.auth.currentUser else null) }
  var isPinUnlocked by remember { mutableStateOf(false) }

  DisposableEffect(hasFirebase) {
    if (!hasFirebase) {
      onDispose {}
    } else {
      val listener = FirebaseAuth.AuthStateListener { auth ->
        currentUser = auth.currentUser
      }
      Firebase.auth.addAuthStateListener(listener)
      onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }
  }

  val activeUid: String? = when {
    currentUser != null -> currentUser!!.uid
    isPinUnlocked -> LocalPinSession.LOCAL_PIN_USER_ID
    else -> null
  }
  if (activeUid == null) {
    NemotradeTheme(
      isArabic = savedLang == "ar",
      themeMode = ThemeMode.fromId(savedThemeMode)
    ) {
      AuthScreen(
        language = savedLang,
        onLanguageChanged = { lang -> rootScope.launch { prefsStore.setLanguage(lang) } },
        onAuthSuccess = {
          currentUser = if (hasFirebase) Firebase.auth.currentUser else null
        },
        onPinLoginSuccess = {
          isPinUnlocked = true
        }
      )
    }
  } else {
    key(activeUid) {
      // One shared market repository: explorer/ticker state is common to the
      // main, Quick and Signal view models instead of three empty copies.
      val sharedMarketRepo = remember(activeUid) {
        MarketDataRepository(
          NemotradeDatabase.getInstance(context.applicationContext).tickerDao()
        )
      }
      val vm: TradingViewModel = viewModel(
        key = activeUid,
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            val db = NemotradeDatabase.getInstance(app)
            TradingViewModel(
              tradingRepo = TradingRepository(app),
              featuresRepo = TradingFeaturesRepository(app),
              marketRepo = sharedMarketRepo,
              notificationDao = db.notificationDao(),
              prefsStore = AppPreferencesStore(app),
              currentUserId = activeUid,
              notificationDispatcher = TradeNotificationDispatcher(app),
              secureBinanceVault = SecureBinanceVault(app)
            )
          }
        }
      )
      val quickVm: QuickTradingViewModel = viewModel(
        key = "quick_$activeUid",
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            val db = NemotradeDatabase.getInstance(app)
            QuickTradingViewModel(
              marketRepo = sharedMarketRepo,
              store = QuickTradingStore(app, activeUid),
              backendClient = RealModulesDirectGateway(
                context = app,
                userId = activeUid,
                backendClient = RealModulesBackendClient(AppPreferencesStore(app), activeUid),
                secureBinanceVault = SecureBinanceVault(app)
              ),
              notificationDispatcher = TradeNotificationDispatcher(app)
            )
          }
        }
      )
      val signalVm: SignalTradingViewModel = viewModel(
        key = "signal_$activeUid",
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            val db = NemotradeDatabase.getInstance(app)
            SignalTradingViewModel(
              marketRepo = sharedMarketRepo,
              store = SignalTradingStore(app, activeUid),
              backendClient = RealModulesDirectGateway(
                context = app,
                userId = activeUid,
                backendClient = RealModulesBackendClient(AppPreferencesStore(app), activeUid),
                secureBinanceVault = SecureBinanceVault(app)
              ),
              notificationDispatcher = TradeNotificationDispatcher(app)
            )
          }
        }
      )
      val microVm: MicroGrowthViewModel = viewModel(
        key = "micro_growth_$activeUid",
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            MicroGrowthViewModel(
              gateway = MicroGrowthGateway(
                context = app,
                userId = activeUid,
                backendClient = MicroGrowthBackendClient(AppPreferencesStore(app), activeUid),
                secureBinanceVault = SecureBinanceVault(app)
              ),
              notificationDispatcher = TradeNotificationDispatcher(app)
            )
          }
        }
      )
      val autoVm: AutonomousEngineViewModel = viewModel(
        key = "autonomous_engine_$activeUid",
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            AutonomousEngineViewModel(
              client = AutonomousEngineBackendClient(AppPreferencesStore(app), activeUid)
            )
          }
        }
      )
      val marketIntelVm: MarketIntelligenceViewModel = viewModel(
        key = "market_intelligence_$activeUid",
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            MarketIntelligenceViewModel(
              client = MarketIntelligenceBackendClient(AppPreferencesStore(app), activeUid)
            )
          }
        }
      )
      val capitalProtectionVm: CapitalProtectionViewModel = viewModel(
        key = "capital_protection_$activeUid",
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            CapitalProtectionViewModel(
              client = CapitalProtectionBackendClient(AppPreferencesStore(app), activeUid)
            )
          }
        }
      )
      val profitOptimizationVm: ProfitOptimizationViewModel = viewModel(
        key = "profit_optimization_$activeUid",
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            ProfitOptimizationViewModel(
              client = ProfitOptimizationBackendClient(AppPreferencesStore(app), activeUid)
            )
          }
        }
      )
      val selfLearningVm: SelfLearningViewModel = viewModel(
        key = "self_learning_$activeUid",
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            SelfLearningViewModel(
              client = SelfLearningBackendClient(AppPreferencesStore(app), activeUid)
            )
          }
        }
      )
      AuthenticatedAppShell(
        vm = vm,
        quickVm = quickVm,
        signalVm = signalVm,
        microVm = microVm,
        autoVm = autoVm,
        marketIntelVm = marketIntelVm,
        capitalProtectionVm = capitalProtectionVm,
        profitOptimizationVm = profitOptimizationVm,
        selfLearningVm = selfLearningVm,
        pendingNotificationDestination = pendingNotificationDestination,
        onNotificationDestinationConsumed = onNotificationDestinationConsumed,
        onSignedOut = {
          isPinUnlocked = false
          currentUser = null
        }
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedAppShell(
  vm: TradingViewModel,
  quickVm: QuickTradingViewModel,
  signalVm: SignalTradingViewModel,
  microVm: MicroGrowthViewModel,
  autoVm: AutonomousEngineViewModel,
  marketIntelVm: MarketIntelligenceViewModel,
  capitalProtectionVm: CapitalProtectionViewModel,
  profitOptimizationVm: ProfitOptimizationViewModel,
  selfLearningVm: SelfLearningViewModel,
  pendingNotificationDestination: String? = null,
  onNotificationDestinationConsumed: () -> Unit = {},
  onSignedOut: () -> Unit
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember { CredentialManager.create(context) }

  val language by vm.languageState.collectAsStateWithLifecycle()
  val backendUrl by vm.backendUrlState.collectAsStateWithLifecycle()
  val workerToken by vm.workerTokenState.collectAsStateWithLifecycle()
  val workerHealthSummary by vm.workerHealthSummary.collectAsStateWithLifecycle()
  val workerLatencyMs by vm.workerLatencyMs.collectAsStateWithLifecycle()
  val binanceDiagnostics by vm.binanceDiagnostics.collectAsStateWithLifecycle()
  val hasLocalBinanceCreds by vm.hasLocalBinanceCredsState.collectAsStateWithLifecycle()
  val savedBinanceKeyMasks by vm.savedBinanceKeyMasksState.collectAsStateWithLifecycle()
  val accentPresetId by vm.accentPresetState.collectAsStateWithLifecycle()
  val themeModeId by vm.themeModeState.collectAsStateWithLifecycle()
  val currencyDisplay by vm.currencyDisplayState.collectAsStateWithLifecycle()
  val notificationsEnabled by vm.notificationsEnabledState.collectAsStateWithLifecycle()
  val keepTrackingEnabled by vm.keepTrackingEnabledState.collectAsStateWithLifecycle()
  val scanAllMarkets by vm.scanAllMarketsState.collectAsStateWithLifecycle()
  val scannerCategory by vm.scannerCategoryState.collectAsStateWithLifecycle()
  val preferredAiProvider by vm.preferredAiProviderState.collectAsStateWithLifecycle()
  val preferredAiModel by vm.preferredAiModelState.collectAsStateWithLifecycle()
  val allowAiFailover by vm.allowAiFailoverState.collectAsStateWithLifecycle()
  val aiProvidersTest by vm.aiProvidersTestState.collectAsStateWithLifecycle()
  val aiTelemetry by vm.aiTelemetryState.collectAsStateWithLifecycle()
  val aiGatewayRuntime by vm.aiGatewayRuntimeState.collectAsStateWithLifecycle()
  val selfDiagnosis by vm.selfDiagnosisState.collectAsStateWithLifecycle()
  val performanceSummary by vm.performanceSummaryState.collectAsStateWithLifecycle()
  val liveEnginePhase by vm.liveEnginePhase.collectAsStateWithLifecycle()
  val liveActivityFeed by vm.liveActivityFeed.collectAsStateWithLifecycle()
  val lastStrategyGate by vm.lastStrategyGate.collectAsStateWithLifecycle()
  val lastScannedMarketsCount by vm.lastScannedMarketsCount.collectAsStateWithLifecycle()
  val eligibilityReport by vm.eligibilityReport.collectAsStateWithLifecycle()
  val rankedSelection by vm.rankedSelection.collectAsStateWithLifecycle()
  val widgetOrder by vm.widgetOrderState.collectAsStateWithLifecycle()
  val hiddenWidgets by vm.hiddenWidgetsState.collectAsStateWithLifecycle()

  val tradeNotificationDispatcher = remember(context) {
    TradeNotificationDispatcher(context.applicationContext)
  }
  var osNotificationPermission by remember(tradeNotificationDispatcher) {
    mutableStateOf(tradeNotificationDispatcher.osNotificationPermission())
  }
  val notificationPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) {
    osNotificationPermission = tradeNotificationDispatcher.osNotificationPermission()
  }

  fun ensureNotificationPermissionIfNeeded() {
    osNotificationPermission = tradeNotificationDispatcher.osNotificationPermission()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && notificationsEnabled) {
      val granted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
      ) == PackageManager.PERMISSION_GRANTED
      if (!granted) {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
  }

  // Ask as soon as the signed-in shell appears (notifications default on).
  // Previously permission was only requested from Start-AI / toggling the
  // settings switch, so a Quick/Demo trade could open with no OS permission
  // and only the in-app banner showed.
  LaunchedEffect(notificationsEnabled) {
    if (notificationsEnabled) ensureNotificationPermissionIfNeeded()
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner, tradeNotificationDispatcher) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        osNotificationPermission = tradeNotificationDispatcher.osNotificationPermission()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val profileState by vm.profileState.collectAsStateWithLifecycle()
  val tradingConfigState by vm.tradingConfigState.collectAsStateWithLifecycle()
  val aiConfigState by vm.aiConfigState.collectAsStateWithLifecycle()
  val binanceStatusState by vm.binanceStatusState.collectAsStateWithLifecycle()
  val engineState by vm.engineState.collectAsStateWithLifecycle()
  val positionsState by vm.livePositionsState.collectAsStateWithLifecycle()
  val openOrdersState by vm.openOrdersState.collectAsStateWithLifecycle()
  val liveOpenOrders by vm.liveOpenOrders.collectAsStateWithLifecycle()
  val lastPositionsSyncMs by vm.lastPositionsSyncMs.collectAsStateWithLifecycle()
  val positionsSyncError by vm.positionsSyncError.collectAsStateWithLifecycle()
  val tradesState by vm.tradesState.collectAsStateWithLifecycle()
  val decisionsState by vm.decisionsState.collectAsStateWithLifecycle()
  val backtestsState by vm.backtestsState.collectAsStateWithLifecycle()
  val alertsState by vm.alertsState.collectAsStateWithLifecycle()
  val journalState by vm.journalState.collectAsStateWithLifecycle()
  val strategiesState by vm.strategiesState.collectAsStateWithLifecycle()
  val notifications by vm.notificationsState.collectAsStateWithLifecycle()

  val tickers by vm.tickersState.collectAsStateWithLifecycle()
  val explorerTickers by vm.explorerTickersState.collectAsStateWithLifecycle()
  val orderBook by vm.orderBookState.collectAsStateWithLifecycle()
  val recentTrades by vm.recentTradesState.collectAsStateWithLifecycle()
  val fundingRates by vm.fundingRatesState.collectAsStateWithLifecycle()
  val fundingRatesError by vm.fundingRatesError.collectAsStateWithLifecycle()
  val correlationState by vm.toolsCoordinator.correlationState.collectAsStateWithLifecycle()
  val volatilitySnapshot by vm.toolsCoordinator.volatilitySnapshot.collectAsStateWithLifecycle()

  val activeFeedHost by vm.activeFeedHost.collectAsStateWithLifecycle()
  val lastFeedError by vm.lastFeedError.collectAsStateWithLifecycle()
  val binanceBalances by vm.binanceBalances.collectAsStateWithLifecycle()
  val futuresAccount by vm.futuresAccount.collectAsStateWithLifecycle()
  val realBinanceFreeUsdt by vm.realBinanceFreeUsdt.collectAsStateWithLifecycle()
  val realBinanceEquityUsdt by vm.realBinanceEquityUsdt.collectAsStateWithLifecycle()
  val lastMarketSyncMs by vm.lastMarketSyncMs.collectAsStateWithLifecycle()
  val isWebSocketConnected by vm.isWebSocketConnected.collectAsStateWithLifecycle()

  val aiStreamState by vm.aiStreamState.collectAsStateWithLifecycle()
  val chatHistory by vm.chatHistory.collectAsStateWithLifecycle()
  val chartVisionState by vm.chartVisionState.collectAsStateWithLifecycle()
  val selectedChartBitmap by vm.selectedChartBitmap.collectAsStateWithLifecycle()
  val selectedSymbol by vm.selectedSymbol.collectAsStateWithLifecycle()
  val selectedInterval by vm.selectedInterval.collectAsStateWithLifecycle()
  val candles by vm.candles.collectAsStateWithLifecycle()
  val indicatorSnapshot by vm.indicatorSnapshot.collectAsStateWithLifecycle()
  val actionBanner by vm.actionBanner.collectAsStateWithLifecycle()
  val isBusy by vm.isBusy.collectAsStateWithLifecycle()

  // Memoized: rebuilding AppStrings on every recomposition broke Compose
  // skipping for the whole shell and froze returning to the Main tab.
  val strings = remember(language) { stringsFor(language) }
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = backStackEntry?.destination?.route ?: "home"
  val snackbarHostState = remember { SnackbarHostState() }
  val drawerState = rememberDrawerState(DrawerValue.Closed)

  LaunchedEffect(actionBanner) {
    val msg = actionBanner
    if (msg != null) {
      snackbarHostState.showSnackbar(msg)
      vm.clearBanner()
    }
  }

  val topLevelRoutes = NavigationPolicy.topLevelRoutes
  val navItems = listOf(
    Triple("home", strings.navHome, Icons.Default.Dashboard),
    Triple("markets", strings.navMarkets, Icons.AutoMirrored.Filled.ShowChart),
    Triple("trade", strings.navTrade, Icons.Default.CandlestickChart),
    Triple("agent", strings.navAiCenter, Icons.Default.Psychology),
    Triple("portfolio", strings.navPortfolio, Icons.Default.AccountBalanceWallet)
  )

  val profile = (profileState as? UiState.Success)?.data ?: UserProfile()
  val tradingConfig = (tradingConfigState as? UiState.Success)?.data ?: TradingConfig()
  val aiConfig = (aiConfigState as? UiState.Success)?.data ?: AiConfig()
  val binanceStatus = (binanceStatusState as? UiState.Success)?.data ?: BinanceStatus()
  val engine = (engineState as? UiState.Success)?.data ?: EngineState()
  val positions = (positionsState as? UiState.Success)?.data ?: emptyList()
  val openOrders = (openOrdersState as? UiState.Success)?.data ?: emptyList()
  val trades = (tradesState as? UiState.Success)?.data ?: emptyList()
  val decisions = (decisionsState as? UiState.Success)?.data ?: emptyList()
  val backtests = (backtestsState as? UiState.Success)?.data ?: emptyList()
  val alerts = (alertsState as? UiState.Success)?.data ?: emptyList()
  val journalEntries = (journalState as? UiState.Success)?.data ?: emptyList()
  val strategies = (strategiesState as? UiState.Success)?.data ?: emptyList()
  val unreadCount = remember(notifications) { notifications.count { !it.isRead } }

  // Re-sync live positions whenever the user enters the Trade Terminal so
  // a just-opened position is never missing there.
  LaunchedEffect(currentRoute) {
    if (currentRoute == "trade") vm.refreshTerminalPositions()
  }

  val isInitialLoading = profileState is UiState.Loading && tradingConfigState is UiState.Loading

  fun navigateSingleTop(route: String) {
    // Guard: never navigate before the graph exists or while initial
    // loading is showing (findStartDestination would throw), and never
    // re-navigate to the current route.
    val graphReady = runCatching {
      navController.graph.findStartDestination().id
    }.isSuccess
    if (!NavigationPolicy.shouldNavigate(currentRoute, route, graphReady, isInitialLoading)) {
      return
    }
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  // Trade notification taps land on the relevant screen exactly once.
  LaunchedEffect(pendingNotificationDestination, isInitialLoading) {
    val destination = pendingNotificationDestination ?: return@LaunchedEffect
    // Wait for the graph/loading to settle; do not consume the destination
    // (or crash on findStartDestination) on a cold start.
    if (isInitialLoading) return@LaunchedEffect
    val graphReady = runCatching {
      navController.graph.findStartDestination().id
    }.isSuccess
    if (!graphReady) return@LaunchedEffect
    val route = when (destination) {
      "home" -> "home"
      "positions" -> "portfolio"
      "history" -> "history"
      "quick" -> "quick_trading"
      "signal" -> "signal_trading"
      "micro" -> "micro_growth"
      "autonomous" -> "autonomous_engine"
      "capital_protection" -> "capital_protection"
      else -> null
    }
    if (route != null && route != currentRoute) {
      navigateSingleTop(route)
    }
    onNotificationDestinationConsumed()
  }

  fun handleDiagnosisAction(diag: SelfDiagnosisUiModel) {
    when {
      diag.errorCode == "WATCHLIST_EMPTY" || diag.source == "SCANNER" -> navigateSingleTop("markets")
      diag.errorCode in setOf("INSUFFICIENT_BALANCE", "MIN_NOTIONAL_AND_BALANCE", "RISK_LIMIT") -> navController.navigate("capital")
      diag.source == "BINANCE_API" || diag.errorCode == "BINANCE_CREDENTIALS_MISSING" -> navController.navigate("binance")
      diag.source == "GEMINI_AI" -> navController.navigate("ai_config")
      diag.source == "NETWORK" -> navController.navigate("settings")
      diag.errorCode == "READY_AWAITING_START" -> {
        ensureNotificationPermissionIfNeeded()
        vm.startAiEngine()
      }
      diag.errorCode == "OPPORTUNITY_VALID" -> navigateSingleTop("portfolio")
      else -> navigateSingleTop("agent")
    }
  }

  NemotradeTheme(
    isArabic = strings.isArabic,
    accentPreset = ThemeAccentPreset.fromId(accentPresetId),
    themeMode = ThemeMode.fromId(themeModeId)
  ) {
    CompositionLocalProvider(
      LocalLayoutDirection provides if (strings.isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
      BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        ModalNavigationDrawer(
          drawerState = drawerState,
          drawerContent = {
            PremiumDrawerContent(
              strings = strings,
              language = language,
              onLanguageChanged = { lang -> vm.setLanguage(lang) },
              themeMode = ThemeMode.fromId(themeModeId),
              onThemeModeChanged = { mode -> vm.setThemeMode(mode.name) },
              navController = navController,
              drawerState = drawerState,
              onNavigate = { route ->
                navigateSingleTop(route)
                scope.launch { drawerState.close() }
              }
            )
          }
        ) {
          Scaffold(
            containerColor = CreamBackground,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
              PremiumTopAppBar(
                currentRoute = currentRoute,
                strings = strings,
                language = language,
                onLanguageChanged = { lang -> vm.setLanguage(lang) },
                isWebSocketConnected = isWebSocketConnected,
                unreadCount = unreadCount,
                selectedSymbol = selectedSymbol,
                onBack = { navController.popBackStack() },
                onNotifications = { navigateSingleTop("notifications") },
                onHub = {
                  scope.launch { drawerState.open() }
                },
                onSettings = { navigateSingleTop("settings") }
              )
            },
            bottomBar = {
              if (!useRail && NavigationPolicy.isBottomBarVisible(currentRoute)) {
                PremiumBottomNav(
                  navItems = navItems,
                  currentRoute = currentRoute,
                  navigateSingleTop = ::navigateSingleTop
                )
              }
            }
          ) { innerPadding ->
            Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
              if (useRail) {
                PremiumNavRail(
                  navItems = navItems,
                  currentRoute = currentRoute,
                  navigateSingleTop = ::navigateSingleTop
                )
              }

              Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                // NavHost stays composed during initial loading so the graph
                // always exists; a spinner overlays it instead of replacing it.
                Box(modifier = Modifier.widthIn(max = 880.dp).fillMaxSize()) {
                    NavHost(
                      navController = navController,
                      startDestination = "home",
                      enterTransition = { fadeIn(animationSpec = tween(250)) },
                      exitTransition = { fadeOut(animationSpec = tween(250)) },
                      popEnterTransition = { fadeIn(animationSpec = tween(250)) },
                      popExitTransition = { fadeOut(animationSpec = tween(250)) }
                    ) {
                      composable("home") {
                        HomeDashboardScreen(
                          profile = profile,
                          tradingConfig = tradingConfig,
                          aiConfig = aiConfig,
                          engineState = engine,
                          binanceStatus = binanceStatus,
                          positions = positions,
                          openOrders = openOrders,
                          trades = trades,
                          decisions = decisions,
                          tickers = tickers,
                          realBinanceFreeUsdt = realBinanceFreeUsdt,
                          realBinanceEquityUsdt = realBinanceEquityUsdt,
                          lastMarketSyncMs = lastMarketSyncMs,
                          isWebSocketConnected = isWebSocketConnected,
                          workerLatencyMs = workerLatencyMs ?: 0L,
                          liveFuturesPositions = futuresAccount?.positions.orEmpty(),
                          currencyDisplay = currencyDisplay,
                          widgetOrder = widgetOrder,
                          hiddenWidgets = hiddenWidgets,
                          isBusy = isBusy,
                          strings = strings,
                          keepTrackingEnabled = keepTrackingEnabled,
                          scanAllMarkets = scanAllMarkets,
                          scannerCategory = scannerCategory,
                          selfDiagnosis = selfDiagnosis,
                          liveEnginePhase = liveEnginePhase,
                          liveActivityFeed = liveActivityFeed,
                          lastScannedMarketsCount = lastScannedMarketsCount,
                          eligibilityReport = eligibilityReport,
                          rankedSelection = rankedSelection,
                          onStartAi = {
                            ensureNotificationPermissionIfNeeded()
                            vm.startAiEngine()
                          },
                          onStopAi = { vm.stopAiEngine(false) },
                          onEmergencyStop = { quickVm.emergencyStopAutoOnly(); vm.stopAiEngine(true) },
                          onSelectMode = { mode -> vm.updateTradingConfig(tradingConfig.copy(tradingMode = mode)) },
                          onSelectLeverage = { lev -> vm.setFuturesLeverage(selectedSymbol, lev, tradingConfig.futuresMarginType) },
                          onToggleNoLeverageMode = { enabled -> vm.setNoLeverageMode(enabled) },
                          onToggleKeepTracking = { enabled -> vm.setKeepTrackingEnabled(enabled) },
                          onToggleScanAllMarkets = { enabled -> vm.setScanAllMarkets(enabled) },
                          onSelectScannerCategory = { cat -> vm.setScannerCategory(cat) },
                          onFixDiagnosis = ::handleDiagnosisAction,
                          onAnalyzeNow = { vm.analyzeMarketsNow() },
                          onCheckEligibility = { vm.checkOrderEligibilityNow() },
                          onSyncRealCapital = { vm.syncAllocatedCapitalToRealBinance() },
                          onResetCapital = { vm.resetAllocatedCapitalToZero() },
                          onOpenCoinDetail = { sym ->
                            vm.selectSymbolAndInterval(sym)
                            navController.navigate("coin_detail")
                          },
                          onNavigateRoute = { route ->
                            if (route in topLevelRoutes) navigateSingleTop(route) else navController.navigate(route)
                          },
                          onMoveWidget = { id, up -> vm.moveDashboardWidget(id, up) },
                          onToggleWidget = { id -> vm.toggleDashboardWidget(id) }
                        )
                      }
                      composable("markets") {
                        MarketsExplorerScreen(
                          tickers = tickers,
                          explorerTickers = explorerTickers,
                          watchlistPairs = tradingConfig.watchlistPairs,
                          activeFeedHost = activeFeedHost,
                          lastFeedError = lastFeedError,
                          lastMarketSyncMs = lastMarketSyncMs,
                          isWebSocketConnected = isWebSocketConnected,
                          strings = strings,
                          scannerCategory = scannerCategory,
                          onSelectScannerCategory = { cat -> vm.setScannerCategory(cat) },
                          onToggleFavorite = { sym -> vm.toggleFavoritePair(sym) },
                          onOpenCoinDetail = { sym ->
                            vm.selectSymbolAndInterval(sym)
                            navController.navigate("coin_detail")
                          },
                          onRefreshMarkets = { vm.refreshMarketsNow() }
                        )
                      }
                      composable("coin_detail") {
                        val coinTicker = tickers.find { it.symbol == selectedSymbol } ?: explorerTickers.find { it.symbol == selectedSymbol }
                        CoinDetailScreen(
                          symbol = selectedSymbol,
                          ticker = coinTicker,
                          isFavorite = selectedSymbol in tradingConfig.watchlistPairs,
                          selectedInterval = selectedInterval,
                          candles = candles,
                          indicatorSnapshot = indicatorSnapshot,
                          volatility = volatilitySnapshot,
                          onSelectInterval = { tf -> vm.selectSymbolAndInterval(selectedSymbol, tf) },
                          onToggleFavorite = { vm.toggleFavoritePair(selectedSymbol) },
                          onCreateAlert = { px, cond, note -> vm.createPriceAlert(selectedSymbol, px, cond, note) },
                          onOpenTradeTerminal = { navigateSingleTop("trade") },
                          onAskAiAboutCoin = {
                            vm.askAiAgent("Provide a crisp multi-timeframe USD-M Perpetual technical & risk assessment for $selectedSymbol (LONG vs SHORT, key S/R, and R:R).")
                            navigateSingleTop("agent")
                          }
                        )
                      }
                      composable("trade") {
                        Column(modifier = Modifier.fillMaxSize()) {
                          TradingCenterMiniSwitcher(
                            strings = strings,
                            activeKey = "trade",
                            onSelect = { target -> navigateSingleTop(target) }
                          )
                          TradeTerminalScreen(
                            strings = strings,
                            selectedSymbol = selectedSymbol,
                            selectedInterval = selectedInterval,
                            candles = candles,
                            indicatorSnapshot = indicatorSnapshot,
                            tickers = tickers,
                            explorerTickers = explorerTickers,
                            orderBook = orderBook,
                            recentTrades = recentTrades,
                            fundingRates = fundingRates,
                            tradingConfig = tradingConfig,
                            engineState = engine,
                            positions = positions,
                            livePositions = futuresAccount?.positions.orEmpty(),
                            liveOpenOrders = liveOpenOrders,
                            positionsSyncError = positionsSyncError,
                            lastPositionsSyncMs = lastPositionsSyncMs,
                            onCloseLivePosition = { fp -> vm.closeLiveFuturesPosition(fp) },
                            onRefreshPositions = { vm.refreshTerminalPositions() },
                            openOrders = openOrders,
                            trades = trades,
                            isBusy = isBusy,
                            onSelectSymbolAndInterval = { sym, tf -> vm.selectSymbolAndInterval(sym, tf) },
                            onPlaceOrder = { sym, side, type, notional, limit, stop, sl, tp, lev, mgn, red ->
                              vm.placeManualFuturesOrder(sym, side, type, notional, limit, stop, sl, tp, lev, mgn, red)
                            },
                            onSetFuturesLeverage = { sym, lev, mgn -> vm.setFuturesLeverage(sym, lev, mgn) },
                            onCancelOrder = { id -> vm.cancelOpenOrder(id) },
                            onCreatePriceAlert = { px, cond, note -> vm.createPriceAlert(selectedSymbol, px, cond, note) }
                          )
                        }
                      }
                      composable("trading_center") {
                        val quickState by quickVm.uiState.collectAsStateWithLifecycle()
                        val signalState by signalVm.uiState.collectAsStateWithLifecycle()
                        val microState by microVm.uiState.collectAsStateWithLifecycle()
                        val autoState by autoVm.uiState.collectAsStateWithLifecycle()
                        val miState by marketIntelVm.uiState.collectAsStateWithLifecycle()
                        val cpState by capitalProtectionVm.uiState.collectAsStateWithLifecycle()
                        val poState by profitOptimizationVm.uiState.collectAsStateWithLifecycle()
                        val slState by selfLearningVm.uiState.collectAsStateWithLifecycle()
                        TradingCenterScreen(
                          mainTradingMode = tradingConfig.tradingMode,
                          mainEngineRunning = engine.status.equals("RUNNING", ignoreCase = true),
                          mainPositionsCount = positions.size,
                          quickState = quickState,
                          signalState = signalState,
                          microGrowthState = microState,
                          autonomousState = autoState,
                          marketIntelState = miState,
                          capitalProtectionState = cpState,
                          profitOptimizationState = poState,
                          selfLearningState = slState,
                          onOpenMainTrading = { navigateSingleTop("trade") },
                          onOpenQuickTrading = { navigateSingleTop("quick_trading") },
                          onOpenSignalTrading = { navigateSingleTop("signal_trading") },
                          onOpenMicroGrowth = { navigateSingleTop("micro_growth") },
                          onOpenAutonomousEngine = { navigateSingleTop("autonomous_engine") },
                          onOpenMarketIntelligence = { navigateSingleTop("market_intelligence") },
                          onOpenCapitalProtection = { navigateSingleTop("capital_protection") },
                          onOpenProfitOptimization = { navigateSingleTop("profit_optimization") },
                          onOpenSelfLearning = { navigateSingleTop("self_learning") }
                        )
                      }
                      composable("quick_trading") {
                        Column(modifier = Modifier.fillMaxSize()) {
                          TradingCenterMiniSwitcher(
                            strings = strings,
                            activeKey = "quick_trading",
                            onSelect = { target -> navigateSingleTop(target) }
                          )
                          QuickTradingScreen(
                            strings = strings,
                            viewModel = quickVm,
                            onOpenTradingCenter = { navigateSingleTop("trading_center") },
                            onOpenBinanceConnection = { navigateSingleTop("binance") },
                            onEmergencyStopAll = { vm.stopAiEngine(true) }
                          )
                        }
                      }
                      composable("signal_trading") {
                        Column(modifier = Modifier.fillMaxSize()) {
                          TradingCenterMiniSwitcher(
                            strings = strings,
                            activeKey = "signal_trading",
                            onSelect = { target -> navigateSingleTop(target) }
                          )
                          SignalTradingScreen(
                            viewModel = signalVm,
                            onOpenTradingCenter = { navigateSingleTop("trading_center") },
                            onOpenBinanceConnection = { navigateSingleTop("binance") }
                          )
                        }
                      }
                      composable("micro_growth") {
                        Column(modifier = Modifier.fillMaxSize()) {
                          TradingCenterMiniSwitcher(
                            strings = strings,
                            activeKey = "micro_growth",
                            onSelect = { target -> navigateSingleTop(target) }
                          )
                          MicroGrowthScreen(
                            viewModel = microVm,
                            onOpenTradingCenter = { navigateSingleTop("trading_center") },
                            onOpenBinanceConnection = { navigateSingleTop("binance") }
                          )
                        }
                      }
                      composable("autonomous_engine") {
                        AutonomousEngineScreen(
                          viewModel = autoVm,
                          onOpenBinanceConnection = { navigateSingleTop("binance") }
                        )
                      }
                      composable("market_intelligence") {
                        MarketIntelligenceScreen(
                          viewModel = marketIntelVm,
                          onOpenAutonomousEngine = { navigateSingleTop("autonomous_engine") }
                        )
                      }
                      composable("capital_protection") {
                        CapitalProtectionScreen(viewModel = capitalProtectionVm)
                      }
                      composable("profit_optimization") {
                        ProfitOptimizationScreen(viewModel = profitOptimizationVm)
                      }
                      composable("self_learning") {
                        SelfLearningScreen(viewModel = selfLearningVm)
                      }
                      composable("agent") {
                        AiCenterScreen(
                          aiConfig = aiConfig,
                          engineState = engine,
                          indicatorSnapshot = indicatorSnapshot,
                          volatility = volatilitySnapshot,
                          fundingRate = fundingRates.firstOrNull { it.symbol.equals(selectedSymbol, ignoreCase = true) },
                          decisions = decisions,
                          aiStreamState = aiStreamState,
                          chatHistory = chatHistory,
                          chartVisionState = chartVisionState,
                          selectedChartBitmap = selectedChartBitmap,
                          isBusy = isBusy,
                          strings = strings,
                          lastScannedMarketsCount = lastScannedMarketsCount,
                          lastStrategyGate = lastStrategyGate,
                          liveActivityFeed = liveActivityFeed,
                          keepTrackingEnabled = keepTrackingEnabled,
                          scanAllMarkets = scanAllMarkets,
                          scannerCategory = scannerCategory,
                          selfDiagnosis = selfDiagnosis,
                          eligibilityReport = eligibilityReport,
                          rankedSelection = rankedSelection,
                          preferredProvider = preferredAiProvider,
                          preferredModel = preferredAiModel,
                          allowProviderFailover = allowAiFailover,
                          aiTelemetry = aiTelemetry,
                          gatewayRuntime = aiGatewayRuntime,
                          liveEnginePhase = liveEnginePhase,
                          onAnalyzeNow = { vm.analyzeMarketsNow() },
                          onCheckEligibility = { vm.checkOrderEligibilityNow() },
                          onFixDiagnosis = ::handleDiagnosisAction,
                          onOpenPerformance = { navController.navigate("performance") },
                          onAskAgent = { q -> vm.askAiAgent(q) },
                          onClearChat = { vm.clearAiChat() },
                          onAnalyzeChartUri = { uri, note -> vm.analyzeChartScreenshotUri(context, uri, note) },
                          onClearChartVision = { vm.clearChartVisionAnalysis() },
                          onOpenConfig = { navController.navigate("ai_config") }
                        )
                      }
                      composable("portfolio") {
                        LaunchedEffect(Unit) {
                          vm.refreshLiveOpenOrdersNow(null)
                        }
                        PortfolioAssetScreen(
                          tradingConfig = tradingConfig,
                          engineState = engine,
                          binanceStatus = binanceStatus,
                          binanceBalances = binanceBalances,
                          positions = positions,
                          trades = trades,
                          tickers = tickers,
                          realBinanceFreeUsdt = realBinanceFreeUsdt,
                          realBinanceEquityUsdt = realBinanceEquityUsdt,
                          currencyDisplay = currencyDisplay,
                          isBusy = isBusy,
                          strings = strings,
                          futuresAccount = futuresAccount,
                          openOrders = openOrders,
                          liveOpenOrders = liveOpenOrders,
                          onSyncBalances = { vm.syncBinanceBalances() },
                          onOpenBinanceSetup = { navController.navigate("binance") },
                          onOpenTradeTerminal = { navigateSingleTop("trade") },
                          onOpenHistory = { navController.navigate("history") },
                          onOpenPerformance = { navController.navigate("performance") },
                          onClosePosition = { pos -> vm.closePositionManually(pos) },
                          onCloseLiveFuturesPosition = { fp -> vm.closeLiveFuturesPosition(fp) },
                          onRefreshLiveOpenOrders = { sym -> vm.refreshLiveOpenOrdersNow(sym) },
                          onUpdateProtection = { sym, side, isPaper, posId, sl, tp ->
                            vm.updateFuturesPositionProtection(sym, side, isPaper, posId, sl, tp)
                          },
                          onCancelPaperOrder = { orderId -> vm.cancelOpenOrder(orderId) },
                          onCancelLiveOrder = { sym, orderId -> vm.cancelLiveFuturesOrder(sym, orderId) },
                          onOpenCoinChart = { sym ->
                            vm.selectSymbolAndInterval(sym, selectedInterval)
                            navController.navigate("coin_detail")
                          },
                          onOpenTradeSymbol = { sym ->
                            vm.selectSymbolAndInterval(sym, selectedInterval)
                            navigateSingleTop("trade")
                          }
                        )
                      }
                      composable("performance") {
                        AiPerformanceScreen(
                          summary = performanceSummary,
                          isBusy = isBusy,
                          strings = strings,
                          onRefresh = { vm.refreshPerformanceNow() },
                          onOpenAiCenter = { navigateSingleTop("agent") },
                          onOpenTradeHistory = { navController.navigate("history") }
                        )
                      }
                      composable("strategies") {
                        StrategiesScreen(
                          strategies = strategies,
                          backtests = backtests,
                          watchlistPairs = tradingConfig.watchlistPairs,
                          isBusy = isBusy,
                          strings = strings,
                          onRunBacktest = { st -> vm.runStrategyBacktest(st) },
                          onToggleStrategy = { id, active -> vm.toggleStrategyActive(id, active) },
                          onDeleteStrategy = { id -> vm.deleteStrategy(id) },
                          onPromoteBacktest = { id -> vm.promoteBacktest(id) },
                          onOpenTradeLogs = { navController.navigate("history") },
                          onOpenAiLogs = { navController.navigate("decisions") }
                        )
                      }
                      composable("tools") {
                        ToolsHubScreen(
                          selectedSymbol = selectedSymbol,
                          selectedInterval = selectedInterval,
                          tickers = tickers,
                          candles = candles,
                          indicatorSnapshot = indicatorSnapshot,
                          volatilitySnapshot = volatilitySnapshot,
                          correlationState = correlationState,
                          fundingRates = fundingRates,
                          fundingRatesError = fundingRatesError,
                          alerts = alerts,
                          journalEntries = journalEntries,
                          watchlistPairs = tradingConfig.watchlistPairs,
                          allocatedCapitalUsdt = tradingConfig.allocatedCapitalUsdt,
                          strings = strings,
                          onSelectSymbolAndInterval = { sym, tf -> vm.selectSymbolAndInterval(sym, tf) },
                          onFetchFundingRates = { vm.fetchFundingRates() },
                          onComputeCorrelation = { syms, tf -> vm.computeCorrelation(syms, tf) },
                          onCreateAlert = { sym, px, cond, note -> vm.createPriceAlert(sym, px, cond, note) },
                          onDeleteAlert = { id -> vm.deletePriceAlert(id) },
                          onSaveJournal = { entry -> vm.saveJournalEntry(entry) },
                          onDeleteJournal = { id -> vm.deleteJournalEntry(id) }
                        )
                      }
                      composable("notifications") {
                        NotificationsScreen(
                          notifications = notifications,
                          strings = strings,
                          onMarkAllRead = { vm.markAllNotificationsRead() },
                          onClearAll = { vm.clearNotifications() },
                          onOpenSymbol = { sym ->
                            vm.selectSymbolAndInterval(sym)
                            navController.navigate("coin_detail")
                          }
                        )
                      }
                      composable("hub") {
                        ControlHubScreen(strings = strings, onNavigate = { route -> navController.navigate(route) })
                      }
                      composable("history") {
                        TradingHistoryScreen(trades = trades, strings = strings)
                      }
                      composable("decisions") {
                        AiDecisionLogsScreen(
                          decisions = decisions,
                          strings = strings,
                          selfDiagnosis = selfDiagnosis,
                          onFixDiagnosis = ::handleDiagnosisAction
                        )
                      }
                      composable("binance") {
                        val hasWorkerAuth = workerToken.isNotBlank() || (
                          FirebaseApp.getApps(context.applicationContext).isNotEmpty() &&
                            try { Firebase.auth.currentUser != null } catch (_: Exception) { false }
                        )
                        BinanceConnectionScreen(
                          binanceStatus = binanceStatus,
                          backendUrl = backendUrl.ifBlank { profile.backendBaseUrl },
                          hasWorkerAuth = hasWorkerAuth,
                          hasLocalFallback = hasLocalBinanceCreds,
                          savedKeyMasks = savedBinanceKeyMasks,
                          workerHealthSummary = workerHealthSummary,
                          binanceBalances = binanceBalances,
                          diagnostics = binanceDiagnostics,
                          isBusy = isBusy,
                          strings = strings,
                          onConnectBinance = { key, sec, env -> vm.connectBinanceFutures(key, sec, env) },
                          onDisconnectBinance = { env ->
                            // Revoke stops Quick Auto immediately (both envs'
                            // stored configs), then deletes the keys.
                            runCatching {
                              quickVm.onKeysRevoked(
                                com.example.data.remote.BinanceEnvironment.requireStrict(env)
                              )
                            }
                            vm.disconnectBinance(env)
                          },
                          onSyncBalances = { vm.syncBinanceBalances() },
                          onRunDiagnostics = { diagEnv -> vm.runBinanceDiagnostics(diagEnv) },
                          onAutoVerifyDiagnostics = { vm.autoVerifyCloudflareIfNeeded(force = false) },
                          onOpenSettings = { navController.navigate("settings") }
                        )
                      }
                      composable("ai_config") {
                        AiAgentConfigScreen(
                          aiConfig = aiConfig,
                          preferredProvider = preferredAiProvider,
                          preferredModel = preferredAiModel,
                          allowProviderFailover = allowAiFailover,
                          providersTestResult = aiProvidersTest,
                          aiTelemetry = aiTelemetry,
                          gatewayRuntime = aiGatewayRuntime,
                          isBusy = isBusy,
                          strings = strings,
                          onSaveAiConfig = { updated -> vm.updateAiConfig(updated) },
                          onSaveAiGatewayConfig = { prov, mod, failover, updated ->
                            vm.saveAiGatewayConfig(prov, mod, failover, updated)
                          },
                          onTestConnection = { vm.testAiAgentConnectivity() },
                          onTestAllProviders = { vm.testAllAiProvidersIndependently() },
                          onTestSingleProvider = { prov, mod -> vm.testSingleAiProvider(prov, mod) },
                          onRefreshTelemetry = { vm.refreshAiTelemetry() }
                        )
                      }
                      composable("capital") {
                        CapitalManagementScreen(
                          profile = profile,
                          tradingConfig = tradingConfig,
                          strings = strings,
                          onSaveConfig = { updated -> vm.updateTradingConfig(updated) },
                          onToggleLiveUnlock = { unlocked -> vm.setLiveModeUnlocked(unlocked) },
                          binanceConnected = binanceStatus.connected,
                          realBinanceFreeUsdt = realBinanceFreeUsdt,
                          realBinanceEquityUsdt = realBinanceEquityUsdt,
                          onSyncFromBinance = { vm.syncAllocatedCapitalToRealBinance() },
                          onResetToZero = { vm.resetAllocatedCapitalToZero() },
                          onOpenBinanceConnection = { navController.navigate("binance") },
                          onValidationError = { msg -> vm.showBannerMessage(msg) },
                          eligibilityReport = eligibilityReport,
                          isBusy = isBusy,
                          onCheckEligibility = { vm.checkOrderEligibilityNow() },
                          onToggleNoLeverageMode = { enabled -> vm.setNoLeverageMode(enabled) }
                        )
                      }
                      composable("risk") {
                        RiskManagementScreen(
                          tradingConfig = tradingConfig,
                          strings = strings,
                          keepTrackingEnabled = keepTrackingEnabled,
                          scanAllMarkets = scanAllMarkets,
                          scannerCategory = scannerCategory,
                          onToggleKeepTracking = { enabled -> vm.setKeepTrackingEnabled(enabled) },
                          onToggleScanAllMarkets = { enabled -> vm.setScanAllMarkets(enabled) },
                          onSelectScannerCategory = { cat -> vm.setScannerCategory(cat) },
                          onSaveConfig = { updated -> vm.updateTradingConfig(updated) }
                        )
                      }
                      composable("settings") {
                        SettingsScreen(
                          profile = profile,
                          language = language,
                          accentPreset = accentPresetId,
                          currencyDisplay = currencyDisplay,
                          notificationsEnabled = notificationsEnabled,
                          backendUrl = backendUrl.ifBlank { profile.backendBaseUrl },
                          workerToken = workerToken,
                          workerHealthSummary = workerHealthSummary,
                          strings = strings,
                          onLanguageChanged = { lang -> vm.setLanguage(lang) },
                          themeMode = ThemeMode.fromId(themeModeId),
                          onThemeModeChanged = { mode -> vm.setThemeMode(mode.name) },
                          onAccentChanged = { preset -> vm.setAccentPreset(preset) },
                          onCurrencyChanged = { curr -> vm.setCurrencyDisplay(curr) },
                          onNotificationsChanged = { enabled ->
                            vm.setNotificationsEnabled(enabled)
                            if (enabled) ensureNotificationPermissionIfNeeded()
                          },
                          notificationPermissionGranted =
                            osNotificationPermission == OsNotificationPermission.GRANTED,
                          onSendTestNotification = {
                            if (osNotificationPermission != OsNotificationPermission.GRANTED) {
                              ensureNotificationPermissionIfNeeded()
                              false
                            } else {
                              tradeNotificationDispatcher.postTestNotification(
                                title = strings.testNotificationTitle,
                                body = strings.testNotificationBody
                              )
                            }
                          },
                          onOpenNotificationSettings = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                              putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            runCatching { context.startActivity(intent) }
                          },
                          onSaveBackendUrl = { url -> vm.saveBackendUrl(url) },
                          onSaveWorkerToken = { token -> vm.saveWorkerToken(token) },
                          onTestWorkerHealth = { vm.testBackendHealth() },
                          onOpenBinance = { navController.navigate("binance") },
                          onSignOut = {
                            signOutUser(credentialManager, scope) {
                              onSignedOut()
                            }
                          }
                        )
                      }
                    }
                }
                if (isInitialLoading) {
                  Box(
                    modifier = Modifier
                      .fillMaxSize()
                      .background(CreamBackground)
                      // Block touches to the (invisible) content underneath.
                      .clickable(enabled = false) {},
                    contentAlignment = Alignment.Center
                  ) {
                    CircularProgressIndicator(
                      modifier = Modifier.size(48.dp),
                      strokeWidth = 3.dp
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PremiumTopAppBar(
  currentRoute: String,
  strings: AppStrings,
  language: String,
  onLanguageChanged: (String) -> Unit,
  isWebSocketConnected: Boolean,
  unreadCount: Int,
  selectedSymbol: String,
  onBack: () -> Unit,
  onNotifications: () -> Unit,
  onHub: () -> Unit,
  onSettings: () -> Unit
) {
  TopAppBar(
    title = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          // Status pulse indicator with glow
          Box(
            modifier = Modifier
              .size(10.dp)
              .clip(CircleShape)
              .background(
                if (isWebSocketConnected) ProfitEmerald else WarningAmber,
                CircleShape
              )
              .then(
                if (isWebSocketConnected)
                  Modifier.border(1.5.dp, ProfitEmerald.copy(alpha = 0.5f), CircleShape)
                else
                  Modifier.border(1.5.dp, WarningAmber.copy(alpha = 0.4f), CircleShape)
              )
          )
          Text(
            text = when (currentRoute) {
              "home" -> strings.appName
              "markets" -> strings.screenLiveMarkets
              "coin_detail" -> "${com.example.ui.components.ltrIsolate(selectedSymbol)} • ${strings.screenCoinDetail}"
              "trade" -> strings.screenTradeTerminal
              "trading_center" -> strings.tradingCenterLabel
              "quick_trading" -> strings.quickTradingLabel
              "signal_trading" -> strings.signalTradingLabel
              "micro_growth" -> strings.microGrowthLabel
              "autonomous_engine" -> strings.autonomousEngineLabel
              "market_intelligence" -> strings.marketIntelligenceLabel
              "capital_protection" -> strings.capitalProtectionLabel
              "profit_optimization" -> strings.profitOptimizationLabel
              "self_learning" -> strings.selfLearningLabel
              "agent" -> strings.screenAiAgent
              "portfolio" -> strings.screenPortfolio
              "performance" -> strings.screenAiPerformance
              "strategies" -> strings.screenStrategies
              "tools" -> strings.screenTools
              "notifications" -> strings.screenNotifications
              "hub" -> strings.navMore
              "history" -> strings.screenTradingHistory
              "decisions" -> strings.screenAiDecisionLogs
              "binance" -> strings.screenBinanceConnection
              "ai_config" -> strings.screenAiAgentConfig
              "capital" -> strings.screenCapitalManagement
              "risk" -> strings.screenRiskManagement
              "settings" -> strings.screenAppSettings
              else -> strings.appName
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
          )
        }
      }
    },
    navigationIcon = {
      if (currentRoute !in setOf("home", "markets", "trade", "agent", "portfolio")) {
        IconButton(onClick = onBack) {
          Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = strings.backLabel,
            tint = TextPrimary
          )
        }
      }
    },
    actions = {
      // Language toggle: shows the *other* language in its own script.
      // Fixed minimum touch target, text never wraps or squeezes the title
      // because the title column is weighted and ellipsizes first.
      Box(
        modifier = Modifier
          .heightIn(min = 48.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(CreamInset)
          .border(1.dp, WarmBorder, RoundedCornerShape(999.dp))
          .clickable { onLanguageChanged(if (language == "ar") "en" else "ar") }
          .padding(horizontal = 12.dp, vertical = 8.dp)
          .testTag("topbar_language_toggle"),
        contentAlignment = Alignment.Center
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
          Icon(
            Icons.Default.Language,
            contentDescription = strings.languageLabel,
            tint = EmeraldPrimary,
            modifier = Modifier.size(18.dp)
          )
          Text(
            text = if (language == "ar") "EN" else "عربي",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = EmeraldPrimary,
            maxLines = 1,
            softWrap = false
          )
        }
      }
      // Notification badge with crimson accent
      IconButton(
        onClick = onNotifications,
        modifier = Modifier.testTag("topbar_notifications_btn")
      ) {
        BadgedBox(
          badge = {
            if (unreadCount > 0) {
              Badge(containerColor = LossCrimson) {
                Text("$unreadCount")
              }
            }
          }
        ) {
          Icon(Icons.Default.Notifications, contentDescription = strings.notificationsLabel, tint = TextPrimary)
        }
      }
      // Hub icon with electric blue accent
      IconButton(
        onClick = onHub,
        modifier = Modifier.testTag("topbar_hub_btn")
      ) {
        Icon(Icons.Default.Tune, contentDescription = strings.controlHubLabel, tint = EmeraldPrimary)
      }
      // Settings icon
      IconButton(
        onClick = onSettings,
        modifier = Modifier.testTag("topbar_settings_btn")
      ) {
        Icon(Icons.Default.Settings, contentDescription = strings.screenAppSettings, tint = TextPrimary)
      }
    },
    colors = TopAppBarDefaults.topAppBarColors(
      containerColor = CreamBackground.copy(alpha = 0.96f),
      titleContentColor = TextPrimary,
      actionIconContentColor = TextPrimary,
      navigationIconContentColor = TextPrimary
    ),
    windowInsets = WindowInsets.safeDrawing
  )
}

@Composable
private fun PremiumBottomNav(
  navItems: List<Triple<String, String, androidx.compose.ui.graphics.vector.ImageVector>>,
  currentRoute: String,
  navigateSingleTop: (String) -> Unit
) {
  // Floating pill bar with five equal flexible columns. A custom row (not
  // NavigationBarItem) keeps labels fully visible on narrow phones: the
  // Material item's internal padding clipped "AI Center"/"Portfolio".
  //
  // navigationBarsPadding() is load-bearing: MainActivity is edge-to-edge
  // and Scaffold does not inset the bottomBar slot, so without it the pill
  // sat under the Android system navigation bar — labels obscured and all
  // five tabs unpressable on 3-button devices (see NavigationPolicy).
  // Order matters: background first so the inset strip behind the system
  // bar is painted with the app background, then the inset padding lifts
  // the pill fully above the system buttons, plus the constant floating
  // gap (gesture mode included). Scaffold reserves this whole height in
  // the content padding, so content is never hidden behind the pill.
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .background(CreamBackground)
      .navigationBarsPadding()
      .padding(
        start = 8.dp,
        end = 8.dp,
        top = 8.dp,
        bottom = NavigationPolicy.BOTTOM_BAR_FLOAT_GAP_DP.dp
      )
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .shadow(elevation = 10.dp, shape = RoundedCornerShape(28.dp), clip = false)
        .clip(RoundedCornerShape(28.dp))
        .background(CardWhite)
        .border(1.dp, GoldAccent.copy(alpha = 0.35f), RoundedCornerShape(28.dp))
        .padding(horizontal = 4.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      navItems.forEach { (route, label, icon) ->
        val selected = NavigationPolicy.activeTabFor(currentRoute) == route
        Column(
          modifier = Modifier
            .weight(1f)
            // Whole column is the touch target: >= 56dp tall and one
            // fifth of the bar wide, comfortably above the 48dp minimum.
            .heightIn(min = NavigationPolicy.BOTTOM_BAR_MIN_TOUCH_TARGET_DP.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
              if (selected) EmeraldPrimary.copy(alpha = 0.16f)
              else androidx.compose.ui.graphics.Color.Transparent
            )
            .selectable(selected = selected, role = Role.Tab) {
              navigateSingleTop(route)
            }
            .padding(horizontal = 1.dp, vertical = 6.dp)
            .testTag("nav_tab_$route"),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center
        ) {
          Icon(
            icon,
            contentDescription = label,
            // TextSecondary (not TextMuted) keeps unselected tabs clearly
            // legible in both palettes: ~7.7:1 light, ~9.9:1 dark.
            tint = if (selected) EmeraldPrimary else TextSecondary,
            modifier = Modifier.size(22.dp)
          )
          Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
              fontSize = 11.sp,
              lineHeight = 13.sp,
              letterSpacing = 0.sp
            ),
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) EmeraldPrimary else TextSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
          // Gold dot space is always reserved so labels never shift when
          // the active tab changes.
          Box(
            modifier = Modifier
              .padding(top = 2.dp)
              .size(5.dp)
              .clip(RoundedCornerShape(50))
              .background(
                if (selected) GoldAccent
                else androidx.compose.ui.graphics.Color.Transparent
              )
          )
        }
      }
    }
  }
}

@Composable
private fun PremiumNavRail(
  navItems: List<Triple<String, String, androidx.compose.ui.graphics.vector.ImageVector>>,
  currentRoute: String,
  navigateSingleTop: (String) -> Unit
) {
  NavigationRail(
    containerColor = CardWhite,
    contentColor = TextPrimary,
    modifier = Modifier
      .widthIn(min = 76.dp)
      .padding(12.dp)
      .shadow(elevation = 6.dp, shape = RoundedCornerShape(28.dp), clip = false)
      .clip(RoundedCornerShape(28.dp))
      .border(1.dp, WarmBorder, RoundedCornerShape(28.dp))
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(14.dp),
      modifier = Modifier.padding(vertical = 14.dp)
    ) {
      navItems.forEach { (route, label, icon) ->
        val selected = NavigationPolicy.activeTabFor(currentRoute) == route
        NavigationRailItem(
          selected = selected,
          onClick = { navigateSingleTop(route) },
          icon = {
            Icon(
              icon,
              contentDescription = label,
              tint = if (selected) EmeraldPrimary else TextSecondary,
              modifier = Modifier.size(26.dp)
            )
          },
          label = {
            Text(
              label,
              fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
              color = if (selected) EmeraldPrimary else TextSecondary,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis
            )
          },
          colors = NavigationRailItemDefaults.colors(
            selectedIconColor = EmeraldPrimary,
            selectedTextColor = EmeraldPrimary,
            unselectedIconColor = TextSecondary,
            unselectedTextColor = TextSecondary,
            indicatorColor = EmeraldPrimary.copy(alpha = 0.14f)
          )
        )
      }
    }
  }
}

@Composable
private fun PremiumDrawerContent(
  strings: AppStrings,
  language: String,
  onLanguageChanged: (String) -> Unit,
  themeMode: ThemeMode,
  onThemeModeChanged: (ThemeMode) -> Unit,
  navController: androidx.navigation.NavController,
  drawerState: DrawerState,
  onNavigate: (String) -> Unit
) {
  ModalDrawerSheet(
    drawerContainerColor = CreamBackground,
    drawerContentColor = TextPrimary,
    modifier = Modifier.fillMaxWidth(0.86f)
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(20.dp),
      horizontalAlignment = Alignment.Start,
      verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      // Emerald hero header
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(24.dp))
          .background(HeroEmeraldGradient)
          .border(1.dp, GoldAccent.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
          .padding(18.dp)
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            strings.appName,
            fontWeight = FontWeight.ExtraBold,
            style = MaterialTheme.typography.titleLarge,
            color = OnHeroText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
          Text(
            strings.drawerSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = OnHeroMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
          )
        }
      }

      // Language switcher — applies instantly, identical shape in RTL/LTR
      Text(
        strings.languageLabel,
        style = MaterialTheme.typography.labelLarge,
        color = TextSecondary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp)
      )
      LanguageSwitcher(
        language = language,
        onLanguageChanged = onLanguageChanged,
        modifier = Modifier.fillMaxWidth().testTag("drawer_language_switcher")
      )

      Text(
        strings.themeModeTitle,
        style = MaterialTheme.typography.labelLarge,
        color = TextSecondary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp)
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        listOf(
          ThemeMode.LIGHT to strings.themeLightLabel,
          ThemeMode.DARK to strings.themeDarkLabel,
          ThemeMode.SYSTEM to strings.themeSystemLabel
        ).forEach { (mode, label) ->
          val selected = themeMode == mode
          Box(
            modifier = Modifier
              .weight(1f)
              .heightIn(min = 48.dp)
              .clip(RoundedCornerShape(14.dp))
              .background(if (selected) EmeraldPrimary else CardWhite)
              .border(
                1.dp,
                if (selected) EmeraldPrimary else WarmBorder,
                RoundedCornerShape(14.dp)
              )
              .clickable { onThemeModeChanged(mode) }
              .padding(horizontal = 6.dp, vertical = 10.dp)
              .testTag("drawer_theme_${mode.name}"),
            contentAlignment = Alignment.Center
          ) {
            Text(
              text = label,
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.Bold,
              color = if (selected) {
                com.example.ui.theme.OnAccent
              } else {
                TextSecondary
              },
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis
            )
          }
        }
      }

      HorizontalDivider(color = WarmBorder, modifier = Modifier.padding(vertical = 6.dp))

      val drawerItems = listOf(
        strings.navHome to "home",
        strings.navMarkets to "markets",
        strings.navTrade to "trade",
        strings.navAiCenter to "agent",
        strings.navPortfolio to "portfolio",
        strings.tradingCenterLabel to "trading_center",
        strings.quickTradingLabel to "quick_trading",
        strings.signalTradingLabel to "signal_trading",
        strings.microGrowthLabel to "micro_growth",
        strings.autonomousEngineLabel to "autonomous_engine",
        strings.marketIntelligenceLabel to "market_intelligence",
        strings.capitalProtectionLabel to "capital_protection",
        strings.profitOptimizationLabel to "profit_optimization",
        strings.selfLearningLabel to "self_learning",
        strings.screenBinanceConnection to "binance",
        strings.screenAiAgentConfig to "ai_config",
        strings.screenCapitalManagement to "capital",
        strings.screenRiskManagement to "risk",
        strings.screenAppSettings to "settings",
        strings.screenTradingHistory to "history",
        strings.screenAiDecisionLogs to "decisions",
        strings.screenTools to "tools",
        strings.screenNotifications to "notifications",
        strings.screenAiPerformance to "performance",
        strings.screenStrategies to "strategies"
      )

      drawerItems.forEach { (title, route) ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .shadow(elevation = 2.dp, shape = RoundedCornerShape(16.dp), clip = false)
            .clip(RoundedCornerShape(16.dp))
            .background(CardWhite)
            .border(1.dp, WarmBorder, RoundedCornerShape(16.dp))
            .clickable { onNavigate(route) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Text(
            title,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
          )
          Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(20.dp)
          )
        }
      }
    }
  }
}

@Composable
private fun TradingCenterMiniSwitcher(
  strings: AppStrings,
  activeKey: String,
  onSelect: (String) -> Unit
) {
  val tabs = listOf(
    "trade" to strings.mainTabLabel,
    "quick_trading" to strings.quickTabLabel,
    "signal_trading" to strings.signalsTabLabel,
    "micro_growth" to strings.microTabLabel
  )
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .background(CreamBackground)
      .padding(horizontal = 16.dp, vertical = 8.dp)
      .clip(RoundedCornerShape(20.dp))
      .background(CreamInset)
      .border(1.dp, WarmBorder, RoundedCornerShape(20.dp))
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    tabs.forEach { (route, label) ->
      val selected = route == activeKey
      Box(
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .clip(RoundedCornerShape(16.dp))
          .background(
            if (selected) EmeraldGradient
            else Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color.Transparent, androidx.compose.ui.graphics.Color.Transparent))
          )
          .border(
            width = 1.dp,
            color = if (selected) GoldAccent.copy(alpha = 0.55f) else androidx.compose.ui.graphics.Color.Transparent,
            shape = RoundedCornerShape(16.dp)
          )
          .clickable { onSelect(route) }
          .padding(horizontal = 8.dp, vertical = 10.dp)
          .testTag("trading_switcher_$route"),
        contentAlignment = Alignment.Center
      ) {
        Text(
          text = label,
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.Bold,
          color = if (selected) OnHeroText else TextSecondary,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
          textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
      }
    }
  }
}
