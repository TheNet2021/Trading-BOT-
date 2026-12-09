package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppPreferencesStore
import com.example.data.local.CachedTickerEntity
import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.BacktestReport
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.ConnectBinanceRequest
import com.example.data.remote.NemotradeBackendApi
import com.example.data.remote.NetworkFactory
import com.example.data.remote.WalkForwardRequest
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingRepository
import com.example.domain.AiMarketCandidate
import com.example.domain.AutonomousAiAgent
import com.example.domain.CandleBar
import com.example.domain.DeterministicRiskValidator
import com.example.domain.IndicatorSnapshot
import com.example.domain.RiskEvaluationInput
import com.example.domain.TechnicalIndicators
import com.google.firebase.Firebase
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import retrofit2.HttpException
import kotlin.math.max

sealed interface UiState<out T> {
  data object Loading : UiState<Nothing>
  data class Success<T>(val data: T) : UiState<T>
  data class Error(val message: String) : UiState<Nothing>
}

sealed interface AiStreamState {
  data object Idle : AiStreamState
  data object Loading : AiStreamState
  data class Streaming(val modelUsed: String, val text: String) : AiStreamState
  data class Success(val modelUsed: String, val text: String) : AiStreamState
  data class Error(val message: String) : AiStreamState
}

class TradingViewModel(
  private val tradingRepo: TradingRepository,
  private val marketRepo: MarketDataRepository,
  private val prefsStore: AppPreferencesStore,
  private val currentUserId: String,
  private val aiAgent: AutonomousAiAgent = AutonomousAiAgent()
) : ViewModel() {

  val profileState: StateFlow<UiState<UserProfile>> =
    tradingRepo.observeProfile(currentUserId).toUiState("profile")

  val tradingConfigState: StateFlow<UiState<TradingConfig>> =
    tradingRepo.observeTradingConfig(currentUserId).toUiState("tradingConfig")

  val aiConfigState: StateFlow<UiState<AiConfig>> =
    tradingRepo.observeAiConfig(currentUserId).toUiState("aiConfig")

  val binanceStatusState: StateFlow<UiState<BinanceStatus>> =
    tradingRepo.observeBinanceStatus(currentUserId).toUiState("binanceStatus")

  val engineState: StateFlow<UiState<EngineState>> =
    tradingRepo.observeEngineState(currentUserId).toUiState("engineState")

  val positionsState: StateFlow<UiState<List<SpotPosition>>> =
    tradingRepo.observePositions(currentUserId).toUiState("positions")

  val tradesState: StateFlow<UiState<List<TradeRecord>>> =
    tradingRepo.observeTrades(currentUserId).toUiState("trades")

  val decisionsState: StateFlow<UiState<List<AiDecisionLog>>> =
    tradingRepo.observeAiDecisions(currentUserId).toUiState("aiDecisions")

  val backtestsState: StateFlow<UiState<List<BacktestReport>>> =
    tradingRepo.observeBacktests(currentUserId).toUiState("backtests")

  val tickersState: StateFlow<List<CachedTickerEntity>> = marketRepo.cachedTickers
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

  val activeFeedHost: StateFlow<String> = marketRepo.activeFeedHost
  val lastFeedError: StateFlow<String?> = marketRepo.lastFeedError

  val languageState: StateFlow<String> = prefsStore.languageFlow
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "en")

  val backendUrlState: StateFlow<String> = prefsStore.backendUrlFlow
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), "")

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

  private val _aiStreamState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
  val aiStreamState = _aiStreamState.asStateFlow()

  private val _actionBanner = MutableStateFlow<String?>(null)
  val actionBanner = _actionBanner.asStateFlow()

  private val _isBusy = MutableStateFlow(false)
  val isBusy = _isBusy.asStateFlow()

  init {
    viewModelScope.launch {
      val user = Firebase.auth.currentUser
      tradingRepo.ensureUserInitialized(
        userId = currentUserId,
        displayName = user?.displayName ?: "Trader",
        email = user?.email ?: ""
      )
    }
    migrateLegacyAiConfigIfNeeded()
    startLiveMarketPolling()
    loadChartForSymbol(_selectedSymbol.value, _selectedInterval.value)
    observeBinanceWalletSync()
  }

  private fun migrateLegacyAiConfigIfNeeded() {
    viewModelScope.launch {
      aiConfigState.collect { state ->
        if (state is UiState.Success) {
          val cfg = state.data
          if (cfg.modelId.contains("nvidia", ignoreCase = true) ||
            cfg.endpointHost.contains("nvidia", ignoreCase = true)
          ) {
            tradingRepo.updateAiConfig(
              currentUserId,
              cfg.copy(
                modelId = AutonomousAiAgent.DEFAULT_PRIMARY_MODEL,
                endpointHost = "firebase-ai-logic"
              )
            )
          }
        }
      }
    }
  }

  private fun observeBinanceWalletSync() {
    viewModelScope.launch {
      combine(binanceStatusState, backendUrlState, profileState) { statusState, prefUrl, profState ->
        val connected = (statusState as? UiState.Success)?.data?.connected == true
        val url = prefUrl.ifBlank { (profState as? UiState.Success)?.data?.backendBaseUrl.orEmpty() }
        connected to url
      }
        .distinctUntilChanged()
        .collect { (connected, url) ->
          if (connected && url.isNotBlank()) {
            fetchBalancesInternal(showSuccessBanner = false)
          } else if (!connected) {
            _binanceBalances.value = emptyList()
          }
        }
    }
  }

  private fun <T> Flow<T>.toUiState(tag: String): StateFlow<UiState<T>> {
    return this
      .map<T, UiState<T>> { UiState.Success(it) }
      .catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
          .filterIsInstance<FirebaseFirestoreException>()
          .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w("TradingVM", "Error observing $tag", rootError)
        emit(UiState.Error(rootError.message ?: "Failed to load $tag"))
      }
      .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = UiState.Loading
      )
  }

  private suspend fun backendFallbackPair(): Pair<NemotradeBackendApi, Pair<String, String?>>? {
    val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: return null
    val tokens = try {
      authTokens()
    } catch (_: Exception) {
      return null
    }
    return api to tokens
  }

  private fun startLiveMarketPolling() {
    viewModelScope.launch {
      while (isActive) {
        val pairs = (tradingConfigState.value as? UiState.Success)?.data?.watchlistPairs
          ?: listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT")
        marketRepo.refreshTickers(
          symbols = pairs,
          testnet = false,
          backendFallback = {
            backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL configured")
          }
        )
        delay(12_000L)
      }
    }
  }

  fun refreshMarketsNow() {
    viewModelScope.launch {
      val pairs = (tradingConfigState.value as? UiState.Success)?.data?.watchlistPairs
        ?: listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT")
      val res = marketRepo.refreshTickers(
        symbols = pairs,
        testnet = false,
        backendFallback = {
          backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL configured")
        }
      )
      loadChartForSymbol(_selectedSymbol.value, _selectedInterval.value)
      res.onFailure { _actionBanner.value = formatThrowable(it) }
    }
  }

  fun selectSymbolAndInterval(symbol: String, interval: String = _selectedInterval.value) {
    _selectedSymbol.value = symbol
    _selectedInterval.value = interval
    loadChartForSymbol(symbol, interval)
  }

  private fun loadChartForSymbol(symbol: String, interval: String) {
    viewModelScope.launch {
      val res = marketRepo.fetchKlines(
        symbol = symbol,
        interval = interval,
        limit = 90,
        testnet = false,
        backendFallback = {
          backendFallbackPair() ?: throw IllegalStateException("No cloud backend proxy URL configured")
        }
      )
      res.onSuccess { bars ->
        _candles.value = bars
        if (bars.isNotEmpty()) {
          _indicatorSnapshot.value = TechnicalIndicators.analyze(symbol, bars)
        }
      }
    }
  }

  fun clearBanner() {
    _actionBanner.value = null
  }

  fun setLanguage(lang: String) {
    viewModelScope.launch {
      prefsStore.setLanguage(lang)
      tradingRepo.updateUserSettings(currentUserId, language = lang)
    }
  }

  fun saveBackendUrl(url: String) {
    viewModelScope.launch {
      val trimmed = url.trim()
      prefsStore.setBackendUrl(trimmed)
      tradingRepo.updateUserSettings(currentUserId, backendBaseUrl = trimmed)
      _actionBanner.value = "Cloud Backend URL saved."
    }
  }

  fun setLiveModeUnlocked(unlocked: Boolean) {
    viewModelScope.launch {
      tradingRepo.updateUserSettings(currentUserId, liveModeUnlocked = unlocked)
      val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
      if (!unlocked && cfg.tradingMode == "LIVE") {
        tradingRepo.updateTradingConfig(currentUserId, cfg.copy(tradingMode = "PAPER"))
      }
      _actionBanner.value = if (unlocked) "Live Autonomous mode unlocked." else "Live mode locked safely."
    }
  }

  fun updateTradingConfig(updated: TradingConfig) {
    viewModelScope.launch {
      val profile = (profileState.value as? UiState.Success)?.data
      if (updated.tradingMode == "LIVE" && profile?.liveModeUnlocked != true) {
        _actionBanner.value = "Unlock Live Mode in Capital Management before selecting LIVE."
        return@launch
      }
      tradingRepo.updateTradingConfig(currentUserId, updated)
        .onSuccess { _actionBanner.value = "Trading & risk configuration saved." }
        .onFailure { _actionBanner.value = formatThrowable(it) }
    }
  }

  fun updateAiConfig(updated: AiConfig) {
    viewModelScope.launch {
      val cleanModel = AutonomousAiAgent.sanitizeSupportedModel(updated.modelId)
      tradingRepo.updateAiConfig(
        currentUserId,
        updated.copy(modelId = cleanModel, endpointHost = "firebase-ai-logic")
      )
        .onSuccess { _actionBanner.value = "AI Agent configuration saved ($cleanModel)." }
        .onFailure { _actionBanner.value = formatThrowable(it) }
    }
  }

  private suspend fun authTokens(): Pair<String, String?> {
    val idToken = Firebase.auth.currentUser?.getIdToken(false)?.await()?.token
      ?: throw IllegalStateException("Not authenticated")
    val appCheckToken = try {
      FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token
    } catch (_: Exception) {
      null
    }
    return "Bearer $idToken" to appCheckToken
  }

  private fun currentBackendUrl(): String {
    val fromPrefs = backendUrlState.value
    if (fromPrefs.isNotBlank()) return fromPrefs
    return (profileState.value as? UiState.Success)?.data?.backendBaseUrl.orEmpty()
  }

  private fun formatThrowable(t: Throwable): String {
    if (t is HttpException) {
      val code = t.code()
      val errJson = try {
        val raw = t.response()?.errorBody()?.string().orEmpty()
        if (raw.startsWith("{")) JSONObject(raw).optString("error", raw) else raw
      } catch (_: Exception) {
        ""
      }
      if (code == 451 || errJson.contains("451") || errJson.contains("restricted location", ignoreCase = true)) {
        return "Binance HTTP 451: Your Cloud Backend IP is in a geo-restricted region. Deploy /backend to Cloud Run in europe-west2 or asia-southeast1."
      }
      return if (errJson.isNotBlank()) "HTTP $code: $errJson" else "HTTP $code error from server"
    }
    val msg = t.localizedMessage ?: t.message ?: "Unexpected error"
    if (msg.contains("451")) {
      return "Binance HTTP 451: geo-restricted region. Deploy Cloud Run backend in europe-west2 or asia-southeast1."
    }
    return msg
  }

  fun testAiAgentConnectivity() {
    viewModelScope.launch {
      _isBusy.value = true
      val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
      try {
        val res = aiAgent.verifyConnectivity(cfg.modelId)
        val backendApi = NetworkFactory.createBackendApi(currentBackendUrl())
        val backendNote = if (backendApi != null) {
          try {
            val (bearer, appCheck) = authTokens()
            val remote = backendApi.testAiAgent(bearer, appCheck)
            " | Cloud Engine: ${remote.message}"
          } catch (e: Exception) {
            " | Cloud Engine warning: ${formatThrowable(e)}"
          }
        } else {
          ""
        }
        tradingRepo.updateAiConfig(
          currentUserId,
          cfg.copy(
            modelId = AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId),
            endpointHost = "firebase-ai-logic",
            connectionStatus = if (res.ok) "CONNECTED" else "ERROR",
            lastLatencyMs = res.latencyMs
          )
        )
        _actionBanner.value = res.message + backendNote
      } catch (e: TimeoutCancellationException) {
        Log.e("TradingVM", "AI Agent connectivity check timed out", e)
        tradingRepo.updateAiConfig(currentUserId, cfg.copy(connectionStatus = "ERROR"))
        _actionBanner.value = "AI Agent verification timed out. Please try again."
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("TradingVM", "AI Agent connectivity failed", e)
        tradingRepo.updateAiConfig(currentUserId, cfg.copy(connectionStatus = "ERROR"))
        _actionBanner.value = "AI Agent check failed: ${formatThrowable(e)}"
      } finally {
        _isBusy.value = false
      }
    }
  }

  fun askAiAgent(question: String) {
    val cleanQ = question.trim()
    if (cleanQ.isBlank()) return
    viewModelScope.launch {
      _aiStreamState.value = AiStreamState.Loading
      try {
        val cfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        val tradingCfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
        val engine = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
        val openPositions = ((positionsState.value as? UiState.Success)?.data ?: emptyList()).filter { it.status == "OPEN" }

        val tickersText = tickersState.value.take(6).joinToString("; ") {
          "${it.symbol}=$${"%.2f".format(it.lastPrice)} (${"%.2f".format(it.priceChangePercent)}%, Vol=$${"%.1f".format(it.quoteVolume / 1_000_000.0)}M)"
        }.ifBlank { "No cached tickers yet" }

        val snap = indicatorSnapshot.value
        val snapText = if (snap != null) {
          "${snap.symbol} (${selectedInterval.value}): last=$${snap.lastPrice}, EMA9=${"%.2f".format(snap.ema9)}, EMA21=${"%.2f".format(snap.ema21)}, RSI14=${"%.1f".format(snap.rsi14)}, ATR14=${"%.2f".format(snap.atr14)}, Bias=${snap.trendBias}, VolRatio=${"%.2f".format(snap.volumeRatio)}x"
        } else {
          "Chart telemetry loading for ${selectedSymbol.value}"
        }

        val balancesText = if (_binanceBalances.value.isNotEmpty()) {
          _binanceBalances.value.joinToString(", ") { "${it.asset}: ${"%.5f".format(it.free)}" }
        } else {
          "Allocated Bot Cap=${tradingCfg.allocatedCapitalUsdt} USDT, Deployed=${engine.allocatedUsedUsdt} USDT"
        }

        val contextSummary = buildString {
          appendLine("Trading Mode: ${tradingCfg.tradingMode} | Engine: ${engine.status}")
          appendLine("Capital & Wallet: $balancesText | Daily PnL: ${engine.dailyPnlUsdt} USDT")
          appendLine("Risk Limits: MaxRisk/Trade=${tradingCfg.maxRiskPerTradePct}%, MaxDailyLoss=${tradingCfg.maxDailyLossPct}%, MinR:R=${tradingCfg.minRiskRewardRatio}, MaxOpen=${tradingCfg.maxOpenPositions}")
          appendLine("Open Positions (${openPositions.size}): ${openPositions.joinToString { "${it.symbol} @ ${it.entryPrice}" }.ifBlank { "None" }}")
          appendLine("Focus Chart Telemetry: $snapText")
          appendLine("Live Binance Tickers: $tickersText")
        }

        var lastModel = AutonomousAiAgent.sanitizeSupportedModel(cfg.modelId)
        var lastText = ""
        aiAgent.streamAnalystQuery(cleanQ, contextSummary, cfg.modelId).collect { (model, text) ->
          lastModel = model
          lastText = text
          _aiStreamState.value = AiStreamState.Streaming(model, text)
        }
        if (lastText.isNotBlank()) {
          _aiStreamState.value = AiStreamState.Success(lastModel, lastText)
        } else {
          _aiStreamState.value = AiStreamState.Error("AI Agent returned an empty response.")
        }
      } catch (e: TimeoutCancellationException) {
        Log.e("TradingVM", "AI Agent analyst stream timed out", e)
        _aiStreamState.value = AiStreamState.Error("AI Agent analysis timed out. Please try again.")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("TradingVM", "AI Agent analyst stream failed", e)
        _aiStreamState.value = AiStreamState.Error(formatThrowable(e))
      }
    }
  }

  fun connectBinanceSpot(apiKey: String, apiSecret: String, environment: String) {
    viewModelScope.launch {
      _isBusy.value = true
      try {
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
        if (api == null) {
          _actionBanner.value = "Cloud Backend URL required in Settings: Binance Spot keys are signed & encrypted strictly server-side."
          return@launch
        }
        val (bearer, appCheck) = authTokens()
        val res = api.connectBinance(bearer, appCheck, ConnectBinanceRequest(apiKey, apiSecret, environment))
        _binanceBalances.value = res.balances
        _actionBanner.value = "Binance ${res.environment} verified (${res.maskedApiKey}) — ${res.balances.size} Spot assets synced."
      } catch (e: Exception) {
        _actionBanner.value = "Binance connection error: ${formatThrowable(e)}"
      } finally {
        _isBusy.value = false
      }
    }
  }

  fun syncBinanceBalances() {
    viewModelScope.launch {
      _isBusy.value = true
      fetchBalancesInternal(showSuccessBanner = true)
      _isBusy.value = false
    }
  }

  private suspend fun fetchBalancesInternal(showSuccessBanner: Boolean) {
    try {
      val api = NetworkFactory.createBackendApi(currentBackendUrl()) ?: run {
        if (showSuccessBanner) {
          _actionBanner.value = "Set your Cloud Run HTTPS URL in Settings to sync live Binance Spot balances."
        }
        return
      }
      val (bearer, appCheck) = authTokens()
      val res = api.getBinanceBalances(bearer, appCheck)
      _binanceBalances.value = res.balances
      if (showSuccessBanner) {
        _actionBanner.value = "Synced ${res.balances.size} Spot balances from Binance ${res.environment}."
      }
    } catch (e: Exception) {
      if (showSuccessBanner) {
        _actionBanner.value = "Balance sync failed: ${formatThrowable(e)}"
      }
    }
  }

  fun disconnectBinance() {
    viewModelScope.launch {
      _isBusy.value = true
      try {
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
          ?: throw IllegalStateException("Cloud Backend URL not configured.")
        val (bearer, appCheck) = authTokens()
        api.disconnectBinance(bearer, appCheck)
        _binanceBalances.value = emptyList()
        _actionBanner.value = "Binance credentials wiped from server vault."
      } catch (e: Exception) {
        _actionBanner.value = formatThrowable(e)
      } finally {
        _isBusy.value = false
      }
    }
  }

  fun startAiEngine() {
    viewModelScope.launch {
      _isBusy.value = true
      try {
        val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
        val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        val api = NetworkFactory.createBackendApi(currentBackendUrl())

        if (api != null) {
          val (bearer, appCheck) = authTokens()
          val res = api.startEngine(bearer, appCheck)
          _actionBanner.value = res.message
          fetchBalancesInternal(showSuccessBanner = false)
          return@launch
        }

        if (cfg.tradingMode != "PAPER") {
          _actionBanner.value = "${cfg.tradingMode} requires your deployed Cloud Run backend URL in Settings (in europe-west2 / asia-southeast1)."
          return@launch
        }
        if (cfg.allocatedCapitalUsdt < 10.0) {
          _actionBanner.value = "Allocated capital must be at least 10 USDT."
          return@launch
        }

        // Verify both live Binance Spot public market feed and Gemini AI Agent connectivity
        val tickers = marketRepo.refreshTickers(cfg.watchlistPairs, testnet = false).getOrThrow()
        if (tickers.isEmpty()) throw IllegalStateException("Live Binance market feed unavailable.")
        val aiHealth = aiAgent.verifyConnectivity(aiCfg.modelId)
        tradingRepo.updateAiConfig(
          currentUserId,
          aiCfg.copy(
            modelId = AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId),
            endpointHost = "firebase-ai-logic",
            connectionStatus = if (aiHealth.ok) "CONNECTED" else "ERROR",
            lastLatencyMs = aiHealth.latencyMs
          )
        )

        val engine = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
        tradingRepo.updateEngineState(
          userId = currentUserId,
          status = "RUNNING",
          activeMode = "PAPER",
          allocatedUsedUsdt = engine.allocatedUsedUsdt,
          dailyPnlUsdt = engine.dailyPnlUsdt,
          totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt,
          openPositionsCount = engine.openPositionsCount,
          cycleCount = engine.cycleCount,
          lastActionSummary = "AI Engine active (${aiHealth.modelUsed}) with live Binance feed (${marketRepo.activeFeedHost.value})."
        )
        _actionBanner.value = "START AI verified (${aiHealth.modelUsed}): live Binance Spot feed active."
      } catch (e: TimeoutCancellationException) {
        _actionBanner.value = "START AI timed out verifying AI Agent connectivity. Please try again."
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _actionBanner.value = "START AI failed: ${formatThrowable(e)}"
      } finally {
        _isBusy.value = false
      }
    }
  }

  fun stopAiEngine(emergency: Boolean = false) {
    viewModelScope.launch {
      _isBusy.value = true
      try {
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
        if (api != null) {
          val (bearer, appCheck) = authTokens()
          val res = if (emergency) api.emergencyStop(bearer, appCheck) else api.stopEngine(bearer, appCheck)
          _actionBanner.value = res.message
          fetchBalancesInternal(showSuccessBanner = false)
          return@launch
        }

        val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
        val engine = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
        val openPositions = ((positionsState.value as? UiState.Success)?.data ?: emptyList())
          .filter { it.status == "OPEN" }

        var realizedDelta = 0.0
        var remainingOpen = openPositions.size.toLong()
        var remainingUsed = engine.allocatedUsedUsdt

        if (emergency || cfg.stopSafetyPolicy == "CLOSE_ALL_MARKET") {
          val tickerMap = tickersState.value.associateBy { it.symbol }
          for (pos in openPositions) {
            val exitPrice = tickerMap[pos.symbol]?.lastPrice ?: pos.currentPrice
            tradingRepo.closePositionAndRecordTrade(
              currentUserId,
              pos,
              exitPrice,
              if (emergency) "EMERGENCY_CLOSED" else "CLOSED"
            ).onSuccess { pnl ->
              realizedDelta += pnl
              remainingUsed = max(0.0, remainingUsed - pos.notionalUsdt)
              remainingOpen = max(0L, remainingOpen - 1L)
            }
          }
        }

        val newStatus = if (emergency) "EMERGENCY_HALT" else "STOPPED"
        tradingRepo.updateEngineState(
          userId = currentUserId,
          status = newStatus,
          activeMode = cfg.tradingMode,
          allocatedUsedUsdt = remainingUsed,
          dailyPnlUsdt = engine.dailyPnlUsdt + realizedDelta,
          totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt + realizedDelta,
          openPositionsCount = remainingOpen,
          cycleCount = engine.cycleCount,
          lastActionSummary = if (emergency) {
            "EMERGENCY STOP triggered: automated execution halted."
          } else {
            "STOP AI activated (${cfg.stopSafetyPolicy})."
          }
        )
        _actionBanner.value = if (emergency) "EMERGENCY STOP activated." else "Trading engine stopped."
      } catch (e: Exception) {
        _actionBanner.value = formatThrowable(e)
      } finally {
        _isBusy.value = false
      }
    }
  }

  fun analyzeMarketsNow() {
    viewModelScope.launch {
      _isBusy.value = true
      try {
        val cfg = (tradingConfigState.value as? UiState.Success)?.data ?: TradingConfig(userId = currentUserId)
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
        if (api != null) {
          val (bearer, appCheck) = authTokens()
          api.analyzeMarketsNow(bearer, appCheck)
          fetchBalancesInternal(showSuccessBanner = false)
          _actionBanner.value = "Autonomous AI Agent scan & risk validation completed on cloud backend."
          return@launch
        }

        if (cfg.tradingMode != "PAPER") {
          _actionBanner.value = "${cfg.tradingMode} requires your deployed Cloud Backend URL in Settings for real Binance Spot execution."
          return@launch
        }

        val aiCfg = (aiConfigState.value as? UiState.Success)?.data ?: AiConfig(userId = currentUserId)
        val engine = (engineState.value as? UiState.Success)?.data ?: EngineState(userId = currentUserId)
        val profile = (profileState.value as? UiState.Success)?.data ?: UserProfile(userId = currentUserId)
        val openPositions = ((positionsState.value as? UiState.Success)?.data ?: emptyList())
          .filter { it.status == "OPEN" }

        val scanSymbols = (listOf(_selectedSymbol.value) + cfg.watchlistPairs).distinct().take(5)
        val liveTickers = marketRepo.refreshTickers(scanSymbols, testnet = false).getOrElse { emptyList() }
        val tickerBySymbol = liveTickers.associateBy { it.symbol }

        val candidates = mutableListOf<AiMarketCandidate>()
        for (sym in scanSymbols) {
          val klines = marketRepo.fetchKlines(sym, _selectedInterval.value, 90, testnet = false).getOrNull() ?: continue
          if (klines.size < 25) continue
          val snap = TechnicalIndicators.analyze(sym, klines)
          if (sym == _selectedSymbol.value) {
            _candles.value = klines
            _indicatorSnapshot.value = snap
          }
          val t = tickerBySymbol[sym]
          candidates.add(
            AiMarketCandidate(
              symbol = sym,
              lastPrice = t?.lastPrice ?: snap.lastPrice,
              change24hPct = t?.priceChangePercent ?: 0.0,
              quoteVolumeUsdt = t?.quoteVolume ?: 0.0,
              indicators = snap
            )
          )
        }

        if (candidates.isEmpty()) {
          throw IllegalStateException("Unable to fetch live Binance Spot candles for watchlist pairs.")
        }

        val proposal = aiAgent.analyzeMarkets(
          candidates = candidates,
          allocatedCapitalUsdt = cfg.allocatedCapitalUsdt,
          usedCapitalUsdt = engine.allocatedUsedUsdt,
          openSymbols = openPositions.map { it.symbol },
          recentPerformanceSummary = "Daily PnL=${"%.2f".format(engine.dailyPnlUsdt)} USDT, Realized=${"%.2f".format(engine.totalRealizedPnlUsdt)} USDT",
          configuredModel = aiCfg.modelId,
          temperature = aiCfg.temperature,
          minConfidence = aiCfg.minConfidence,
          allowNoTrade = aiCfg.allowNoTrade,
          defaultSlPct = cfg.stopLossDefaultPct,
          defaultTpPct = cfg.takeProfitDefaultPct
        )

        tradingRepo.updateAiConfig(
          currentUserId,
          aiCfg.copy(
            modelId = AutonomousAiAgent.sanitizeSupportedModel(aiCfg.modelId),
            endpointHost = "firebase-ai-logic",
            connectionStatus = "CONNECTED",
            lastLatencyMs = proposal.latencyMs
          )
        )

        val matchedCandidate = candidates.find { it.symbol == proposal.symbol } ?: candidates.first()
        val entry = if (proposal.entryPrice > 0.0) proposal.entryPrice else matchedCandidate.lastPrice
        val sl = if (proposal.stopLoss > 0.0) proposal.stopLoss else entry * (1.0 - cfg.stopLossDefaultPct / 100.0)
        val tp = if (proposal.takeProfit > 0.0) proposal.takeProfit else entry * (1.0 + cfg.takeProfitDefaultPct / 100.0)

        val riskResult = DeterministicRiskValidator.evaluate(
          RiskEvaluationInput(
            action = proposal.action,
            symbol = matchedCandidate.symbol,
            confidence = proposal.confidence,
            entryPrice = entry,
            stopLoss = sl,
            takeProfit = tp,
            positionFraction = proposal.positionFraction.takeIf { it > 0.0 } ?: 0.20,
            allocatedCapitalUsdt = cfg.allocatedCapitalUsdt,
            usedCapitalUsdt = engine.allocatedUsedUsdt,
            dailyPnlUsdt = engine.dailyPnlUsdt,
            openPositionsCount = openPositions.size,
            openSymbols = openPositions.map { it.symbol },
            maxRiskPerTradePct = cfg.maxRiskPerTradePct,
            maxDailyLossPct = cfg.maxDailyLossPct,
            maxOpenPositions = cfg.maxOpenPositions.toInt(),
            maxExposurePct = cfg.maxExposurePct,
            minRiskRewardRatio = cfg.minRiskRewardRatio,
            engineStatus = engine.status,
            tradingMode = cfg.tradingMode,
            liveModeUnlocked = profile.liveModeUnlocked
          )
        )

        val fullReasoning = buildString {
          append(proposal.reasoning)
          if (proposal.rejectedPairs.isNotEmpty()) {
            append("\nPassed pairs: ")
            append(proposal.rejectedPairs.joinToString(" | "))
          }
          append(" [${proposal.modelUsed}]")
        }

        val decisionId = tradingRepo.recordDecision(
          currentUserId,
          AiDecisionLog(
            userId = currentUserId,
            symbol = matchedCandidate.symbol,
            action = proposal.action,
            mode = cfg.tradingMode,
            confidence = proposal.confidence,
            entryPrice = entry,
            stopLoss = sl,
            takeProfit = tp,
            riskRewardRatio = riskResult.riskRewardRatio,
            positionFraction = if (riskResult.approved) proposal.positionFraction else 0.0,
            technicalSummary = proposal.technicalSummary,
            reasoning = fullReasoning.take(1190),
            riskApproved = riskResult.approved,
            rejectionReason = if (riskResult.approved) "" else riskResult.reason
          )
        ).getOrElse { "" }

        if (riskResult.approved && proposal.action == "BUY" && cfg.tradingMode == "PAPER") {
          val fee = riskResult.notionalUsdt * 0.001
          tradingRepo.openPositionAndTrade(
            currentUserId,
            SpotPosition(
              userId = currentUserId,
              symbol = matchedCandidate.symbol,
              mode = "PAPER",
              entryPrice = entry,
              currentPrice = entry,
              quantity = riskResult.quantity,
              notionalUsdt = riskResult.notionalUsdt,
              stopLoss = sl,
              takeProfit = tp,
              unrealizedPnlUsdt = -fee,
              status = "OPEN"
            ),
            TradeRecord(
              userId = currentUserId,
              symbol = matchedCandidate.symbol,
              side = "BUY",
              mode = "PAPER",
              orderType = "MARKET",
              quantity = riskResult.quantity,
              price = entry,
              notionalUsdt = riskResult.notionalUsdt,
              feeUsdt = fee,
              realizedPnlUsdt = 0.0,
              binanceOrderId = "PAPER-${System.currentTimeMillis()}",
              decisionId = decisionId,
              status = "SIMULATED"
            )
          )
          tradingRepo.updateEngineState(
            userId = currentUserId,
            status = engine.status,
            activeMode = "PAPER",
            allocatedUsedUsdt = engine.allocatedUsedUsdt + riskResult.notionalUsdt,
            dailyPnlUsdt = engine.dailyPnlUsdt,
            totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt,
            openPositionsCount = engine.openPositionsCount + 1L,
            cycleCount = engine.cycleCount + 1L,
            lastActionSummary = "Paper BUY ${matchedCandidate.symbol} @ ${"%.2f".format(entry)} (${proposal.modelUsed})"
          )
        } else {
          tradingRepo.updateEngineState(
            userId = currentUserId,
            status = engine.status,
            activeMode = cfg.tradingMode,
            allocatedUsedUsdt = engine.allocatedUsedUsdt,
            dailyPnlUsdt = engine.dailyPnlUsdt,
            totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt,
            openPositionsCount = engine.openPositionsCount,
            cycleCount = engine.cycleCount + 1L,
            lastActionSummary = "${proposal.action} ${matchedCandidate.symbol}: ${riskResult.reason}"
          )
        }
        _actionBanner.value = "${proposal.action} ${matchedCandidate.symbol} (${proposal.modelUsed}) — ${riskResult.reason}"
      } catch (e: TimeoutCancellationException) {
        Log.e("TradingVM", "AI market scan timed out", e)
        _actionBanner.value = "AI Agent scan timed out. Please try again."
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e("TradingVM", "AI market scan failed", e)
        _actionBanner.value = "AI Scan failed: ${formatThrowable(e)}"
      } finally {
        _isBusy.value = false
      }
    }
  }

  fun runWalkForwardValidation(symbol: String, timeframe: String) {
    viewModelScope.launch {
      _isBusy.value = true
      try {
        val api = NetworkFactory.createBackendApi(currentBackendUrl())
        if (api != null) {
          val (bearer, appCheck) = authTokens()
          api.runWalkForward(
            bearer,
            appCheck,
            WalkForwardRequest("EMA 9/21 + RSI Filter", symbol, timeframe)
          )
          _actionBanner.value = "Walk-forward validation saved by cloud backend."
          return@launch
        }

        val candles = marketRepo.fetchKlines(symbol, timeframe, 240, testnet = false).getOrThrow()
        val summary = TechnicalIndicators.runWalkForwardSimulation(
          candles = candles,
          strategyName = "EMA 9/21 + RSI Filter",
          symbol = symbol,
          timeframe = timeframe
        )
        tradingRepo.saveBacktestReport(
          currentUserId,
          BacktestReport(
            userId = currentUserId,
            strategyName = summary.strategyName,
            symbol = summary.symbol,
            timeframe = summary.timeframe,
            inSampleReturnPct = summary.inSampleReturnPct,
            outOfSampleReturnPct = summary.outOfSampleReturnPct,
            winRatePct = summary.winRatePct,
            maxDrawdownPct = summary.maxDrawdownPct,
            sharpeRatio = summary.sharpeRatio,
            tradesCount = summary.tradesCount.toLong(),
            walkForwardPassed = summary.walkForwardPassed,
            promotedToPaper = false,
            notes = if (summary.walkForwardPassed) {
              "Passed 70/30 out-of-sample walk-forward validation. Safe for Paper validation."
            } else {
              "Out-of-sample Sharpe < 0.8 or negative return. Blocked from deployment."
            }
          )
        )
        _actionBanner.value = "Walk-forward completed for $symbol ($timeframe): OOS ${"%.2f".format(summary.outOfSampleReturnPct)}%"
      } catch (e: Exception) {
        _actionBanner.value = "Walk-forward error: ${formatThrowable(e)}"
      } finally {
        _isBusy.value = false
      }
    }
  }

  fun promoteBacktest(reportId: String) {
    viewModelScope.launch {
      tradingRepo.promoteBacktestToPaper(currentUserId, reportId)
        .onSuccess { _actionBanner.value = "Strategy promoted to Paper validation queue." }
        .onFailure { _actionBanner.value = formatThrowable(it) }
    }
  }
}
