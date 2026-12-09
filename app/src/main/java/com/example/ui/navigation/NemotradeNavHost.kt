package com.example.ui.navigation

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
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
import com.example.data.local.NemotradeDatabase
import com.example.data.model.AiConfig
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingRepository
import com.example.domain.stringsFor
import com.example.ui.TradingViewModel
import com.example.ui.UiState
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.signOutUser
import com.example.ui.screens.AiAgentConfigScreen
import com.example.ui.screens.AiAgentScreen
import com.example.ui.screens.AiDecisionLogsScreen
import com.example.ui.screens.BinanceConnectionScreen
import com.example.ui.screens.CapitalManagementScreen
import com.example.ui.screens.ControlHubScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LiveMarketsScreen
import com.example.ui.screens.PortfolioScreen
import com.example.ui.screens.RiskManagementScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TradingHistoryScreen
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.NemotradeTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

@Composable
fun AppRoot() {
  var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
  var preAuthLanguage by remember { mutableStateOf("en") }

  DisposableEffect(Unit) {
    val listener = FirebaseAuth.AuthStateListener { auth ->
      currentUser = auth.currentUser
    }
    Firebase.auth.addAuthStateListener(listener)
    onDispose { Firebase.auth.removeAuthStateListener(listener) }
  }

  val user = currentUser
  if (user == null) {
    NemotradeTheme(isArabic = preAuthLanguage == "ar") {
      AuthScreen(
        language = preAuthLanguage,
        onLanguageChanged = { preAuthLanguage = it },
        onAuthSuccess = { currentUser = Firebase.auth.currentUser }
      )
    }
  } else {
    val uid = user.uid
    key(uid) {
      val vm: TradingViewModel = viewModel(
        key = uid,
        factory = viewModelFactory {
          initializer {
            val app = checkNotNull(this[APPLICATION_KEY])
            val db = NemotradeDatabase.getInstance(app)
            val tradingRepo = TradingRepository(app)
            val marketRepo = MarketDataRepository(db.tickerDao())
            val prefsStore = AppPreferencesStore(app)
            TradingViewModel(tradingRepo, marketRepo, prefsStore, uid)
          }
        }
      )
      AuthenticatedAppShell(vm = vm)
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedAppShell(vm: TradingViewModel) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val credentialManager = remember { CredentialManager.create(context) }

  val language by vm.languageState.collectAsStateWithLifecycle()
  val backendUrl by vm.backendUrlState.collectAsStateWithLifecycle()
  val profileState by vm.profileState.collectAsStateWithLifecycle()
  val tradingConfigState by vm.tradingConfigState.collectAsStateWithLifecycle()
  val aiConfigState by vm.aiConfigState.collectAsStateWithLifecycle()
  val binanceStatusState by vm.binanceStatusState.collectAsStateWithLifecycle()
  val engineState by vm.engineState.collectAsStateWithLifecycle()
  val positionsState by vm.livePositionsState.collectAsStateWithLifecycle()
  val tradesState by vm.tradesState.collectAsStateWithLifecycle()
  val decisionsState by vm.decisionsState.collectAsStateWithLifecycle()
  val backtestsState by vm.backtestsState.collectAsStateWithLifecycle()
  val tickers by vm.tickersState.collectAsStateWithLifecycle()
  val activeFeedHost by vm.activeFeedHost.collectAsStateWithLifecycle()
  val lastFeedError by vm.lastFeedError.collectAsStateWithLifecycle()
  val binanceBalances by vm.binanceBalances.collectAsStateWithLifecycle()
  val realBinanceFreeUsdt by vm.realBinanceFreeUsdt.collectAsStateWithLifecycle()
  val realBinanceTotalSpotUsdt by vm.realBinanceTotalSpotUsdt.collectAsStateWithLifecycle()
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

  val strings = stringsFor(language)
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = backStackEntry?.destination?.route ?: "dashboard"
  val snackbarHostState = remember { SnackbarHostState() }

  LaunchedEffect(actionBanner) {
    val msg = actionBanner
    if (msg != null) {
      snackbarHostState.showSnackbar(msg)
      vm.clearBanner()
    }
  }

  val topLevelRoutes = setOf("dashboard", "agent", "markets", "portfolio", "hub")
  val navItems = listOf(
    Triple("dashboard", strings.navDashboard, Icons.Default.Dashboard),
    Triple("agent", strings.navAgent, Icons.Default.Psychology),
    Triple("markets", strings.navMarkets, Icons.AutoMirrored.Filled.ShowChart),
    Triple("portfolio", strings.navPortfolio, Icons.Default.AccountBalanceWallet),
    Triple("hub", strings.navMore, Icons.Default.Tune)
  )

  val profile = (profileState as? UiState.Success)?.data ?: UserProfile()
  val tradingConfig = (tradingConfigState as? UiState.Success)?.data ?: TradingConfig()
  val aiConfig = (aiConfigState as? UiState.Success)?.data ?: AiConfig()
  val binanceStatus = (binanceStatusState as? UiState.Success)?.data ?: BinanceStatus()
  val engine = (engineState as? UiState.Success)?.data ?: EngineState()
  val positions = (positionsState as? UiState.Success)?.data ?: emptyList()
  val trades = (tradesState as? UiState.Success)?.data ?: emptyList()
  val decisions = (decisionsState as? UiState.Success)?.data ?: emptyList()
  val backtests = (backtestsState as? UiState.Success)?.data ?: emptyList()

  val isInitialLoading = profileState is UiState.Loading && tradingConfigState is UiState.Loading

  fun navigateSingleTop(route: String) {
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  NemotradeTheme(isArabic = strings.isArabic) {
    CompositionLocalProvider(
      LocalLayoutDirection provides if (strings.isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
      BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp
        Scaffold(
          containerColor = DeepBlack,
          contentWindowInsets = WindowInsets.safeDrawing,
          snackbarHost = { SnackbarHost(snackbarHostState) },
          topBar = {
            TopAppBar(
              title = {
                Text(
                  text = when (currentRoute) {
                    "dashboard" -> strings.appName
                    "agent" -> strings.screenAiAgent
                    "markets" -> strings.screenLiveMarkets
                    "portfolio" -> strings.screenPortfolio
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
                  fontWeight = FontWeight.Bold
                )
              },
              navigationIcon = {
                if (currentRoute !in topLevelRoutes) {
                  IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                  }
                }
              },
              colors = TopAppBarDefaults.topAppBarColors(
                containerColor = DeepBlack
              )
            )
          },
          bottomBar = {
            if (!useRail && currentRoute in topLevelRoutes) {
              NavigationBar(containerColor = DarkNavySurface) {
                navItems.forEach { (route, label, icon) ->
                  NavigationBarItem(
                    selected = currentRoute == route,
                    onClick = { navigateSingleTop(route) },
                    icon = { Icon(icon, contentDescription = label) },
                    label = { Text(label, maxLines = 1) }
                  )
                }
              }
            }
          }
        ) { innerPadding ->
          Row(
            modifier = Modifier
              .fillMaxSize()
              .padding(innerPadding)
          ) {
            if (useRail) {
              NavigationRail(containerColor = DarkNavySurface) {
                navItems.forEach { (route, label, icon) ->
                  NavigationRailItem(
                    selected = currentRoute == route,
                    onClick = { navigateSingleTop(route) },
                    icon = { Icon(icon, contentDescription = label) },
                    label = { Text(label) }
                  )
                }
              }
            }

            Box(
              modifier = Modifier
                .fillMaxSize(),
              contentAlignment = Alignment.TopCenter
            ) {
              if (isInitialLoading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                  CircularProgressIndicator()
                }
              } else {
                Box(modifier = Modifier.widthIn(max = 860.dp).fillMaxSize()) {
                  NavHost(
                    navController = navController,
                    startDestination = "dashboard"
                  ) {
                    composable("dashboard") {
                      DashboardScreen(
                        profile = profile,
                        tradingConfig = tradingConfig,
                        engineState = engine,
                        binanceStatus = binanceStatus,
                        positions = positions,
                        trades = trades,
                        decisions = decisions,
                        tickers = tickers,
                        isBusy = isBusy,
                        strings = strings,
                        onStartAi = { vm.startAiEngine() },
                        onStopAi = { vm.stopAiEngine(false) },
                        onEmergencyStop = { vm.stopAiEngine(true) },
                        onSelectMode = { mode ->
                          vm.updateTradingConfig(tradingConfig.copy(tradingMode = mode))
                        },
                        onAnalyzeNow = { vm.analyzeMarketsNow() },
                        onNavigateRoute = { route -> navController.navigate(route) },
                        aiConfig = aiConfig,
                        realBinanceFreeUsdt = realBinanceFreeUsdt,
                        realBinanceTotalSpotUsdt = realBinanceTotalSpotUsdt,
                        lastMarketSyncMs = lastMarketSyncMs,
                        isWebSocketConnected = isWebSocketConnected,
                        onSyncRealCapital = { vm.syncAllocatedCapitalToRealBinance() },
                        onResetCapital = { vm.resetAllocatedCapitalToZero() }
                      )
                    }
                    composable("agent") {
                      AiAgentScreen(
                        aiConfig = aiConfig,
                        engineState = engine,
                        indicatorSnapshot = indicatorSnapshot,
                        decisions = decisions,
                        aiStreamState = aiStreamState,
                        isBusy = isBusy,
                        strings = strings,
                        onAnalyzeNow = { vm.analyzeMarketsNow() },
                        onAskAgent = { q -> vm.askAiAgent(q) },
                        onOpenConfig = { navController.navigate("ai_config") },
                        chatHistory = chatHistory,
                        onClearChat = { vm.clearAiChat() },
                        chartVisionState = chartVisionState,
                        selectedChartBitmap = selectedChartBitmap,
                        onAnalyzeChartUri = { uri, note -> vm.analyzeChartScreenshotUri(context, uri, note) },
                        onClearChartVision = { vm.clearChartVisionAnalysis() }
                      )
                    }
                    composable("markets") {
                      LiveMarketsScreen(
                        selectedSymbol = selectedSymbol,
                        selectedInterval = selectedInterval,
                        candles = candles,
                        indicatorSnapshot = indicatorSnapshot,
                        tickers = tickers,
                        activeFeedHost = activeFeedHost,
                        lastFeedError = lastFeedError,
                        strings = strings,
                        onSelectSymbolAndInterval = { sym, tf -> vm.selectSymbolAndInterval(sym, tf) },
                        onRefreshMarkets = { vm.refreshMarketsNow() },
                        watchlistPairs = tradingConfig.watchlistPairs,
                        onUpdateWatchlistPairs = { pairs -> vm.updateWatchlistPairs(pairs) },
                        lastMarketSyncMs = lastMarketSyncMs,
                        isWebSocketConnected = isWebSocketConnected
                      )
                    }
                    composable("portfolio") {
                      PortfolioScreen(
                        tradingConfig = tradingConfig,
                        engineState = engine,
                        binanceStatus = binanceStatus,
                        binanceBalances = binanceBalances,
                        positions = positions,
                        isBusy = isBusy,
                        strings = strings,
                        onSyncBalances = { vm.syncBinanceBalances() },
                        onOpenBinanceSetup = { navController.navigate("binance") },
                        onClosePosition = { pos -> vm.closePositionManually(pos) },
                        realBinanceFreeUsdt = realBinanceFreeUsdt,
                        realBinanceTotalSpotUsdt = realBinanceTotalSpotUsdt,
                        lastMarketSyncMs = lastMarketSyncMs,
                        isWebSocketConnected = isWebSocketConnected
                      )
                    }
                    composable("hub") {
                      ControlHubScreen(
                        strings = strings,
                        onNavigate = { route -> navController.navigate(route) }
                      )
                    }
                    composable("history") {
                      TradingHistoryScreen(trades = trades, strings = strings)
                    }
                    composable("decisions") {
                      AiDecisionLogsScreen(decisions = decisions, strings = strings)
                    }
                    composable("binance") {
                      BinanceConnectionScreen(
                        binanceStatus = binanceStatus,
                        backendUrl = backendUrl.ifBlank { profile.backendBaseUrl },
                        binanceBalances = binanceBalances,
                        isBusy = isBusy,
                        strings = strings,
                        onConnectBinance = { key, sec, env -> vm.connectBinanceSpot(key, sec, env) },
                        onDisconnectBinance = { vm.disconnectBinance() },
                        onSyncBalances = { vm.syncBinanceBalances() },
                        onOpenSettings = { navController.navigate("settings") }
                      )
                    }
                    composable("ai_config") {
                      AiAgentConfigScreen(
                        aiConfig = aiConfig,
                        isBusy = isBusy,
                        strings = strings,
                        onSaveAiConfig = { updated -> vm.updateAiConfig(updated) },
                        onTestConnection = { vm.testAiAgentConnectivity() }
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
                        realBinanceTotalSpotUsdt = realBinanceTotalSpotUsdt,
                        onSyncFromBinance = { vm.syncAllocatedCapitalToRealBinance() },
                        onResetToZero = { vm.resetAllocatedCapitalToZero() },
                        onOpenBinanceConnection = { navController.navigate("binance") },
                        onValidationError = { msg -> vm.showBannerMessage(msg) }
                      )
                    }
                    composable("risk") {
                      RiskManagementScreen(
                        tradingConfig = tradingConfig,
                        strings = strings,
                        onSaveConfig = { updated -> vm.updateTradingConfig(updated) }
                      )
                    }
                    composable("settings") {
                      SettingsScreen(
                        profile = profile,
                        language = language,
                        backendUrl = backendUrl.ifBlank { profile.backendBaseUrl },
                        backtests = backtests,
                        isBusy = isBusy,
                        strings = strings,
                        onLanguageChanged = { lang -> vm.setLanguage(lang) },
                        onSaveBackendUrl = { url -> vm.saveBackendUrl(url) },
                        onRunWalkForward = { sym, tf -> vm.runWalkForwardValidation(sym, tf) },
                        onPromoteBacktest = { id -> vm.promoteBacktest(id) },
                        onSignOut = {
                          scope.launch {
                            signOutUser(credentialManager, scope) {}
                          }
                        },
                        watchlistPairs = tradingConfig.watchlistPairs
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
}
