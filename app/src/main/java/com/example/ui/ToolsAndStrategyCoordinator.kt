package com.example.ui

import com.example.data.local.AppNotificationDao
import com.example.data.local.AppPreferencesStore
import com.example.data.model.BacktestReport
import com.example.data.model.JournalEntry
import com.example.data.model.PriceAlert
import com.example.data.model.TradingStrategy
import com.example.data.remote.NemotradeBackendApi
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingFeaturesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.CandleBar
import com.example.domain.StrategyRuleConfig
import com.example.domain.TechnicalIndicators
import com.example.domain.VolatilitySnapshot
import com.example.domain.formatCryptoPrice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class ToolsAndStrategyCoordinator(
  private val tradingRepo: TradingRepository,
  private val featuresRepo: TradingFeaturesRepository,
  private val marketRepo: MarketDataRepository,
  private val notificationDao: AppNotificationDao,
  private val prefsStore: AppPreferencesStore,
  private val userId: String,
  private val backendFallback: (suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>?)? = null,
  private val onBanner: (String) -> Unit
) {
  private val _correlationState = MutableStateFlow(CorrelationMatrixState())
  val correlationState = _correlationState.asStateFlow()

  private val _volatilitySnapshot = MutableStateFlow<VolatilitySnapshot?>(null)
  val volatilitySnapshot = _volatilitySnapshot.asStateFlow()

  private suspend fun safeFallback(): Pair<NemotradeBackendApi, Pair<String, String?>> =
    backendFallback?.invoke() ?: throw IllegalStateException("Cloudflare Worker URL not configured")

  suspend fun refreshExplorerAndTerminalBook(activeSymbol: String) {
    marketRepo.fetchExplorerMarkets { safeFallback() }
    if (activeSymbol.isNotBlank()) {
      marketRepo.fetchOrderBookAndTrades(activeSymbol) { safeFallback() }
    }
  }

  suspend fun refreshOrderBookOnly(symbol: String) {
    if (symbol.isNotBlank()) {
      marketRepo.fetchOrderBookAndTrades(symbol) { safeFallback() }
    }
  }

  suspend fun refreshFundingRates() {
    marketRepo.fetchFundingRates { safeFallback() }
  }

  fun updateVolatilityForCandles(symbol: String, interval: String, candles: List<CandleBar>) {
    if (candles.size >= 16) {
      _volatilitySnapshot.value = TechnicalIndicators.computeVolatility(symbol, candles, interval)
    }
  }

  suspend fun computeCorrelationMatrix(symbols: List<String>, interval: String) {
    val clean = symbols.distinct().take(6)
    if (clean.size < 2) {
      _correlationState.value = CorrelationMatrixState(error = "Add at least 2 watchlist symbols to compute correlation.")
      return
    }
    _correlationState.value = _correlationState.value.copy(isLoading = true, error = null)
    try {
      val series = linkedMapOf<String, List<CandleBar>>()
      for (sym in clean) {
        val bars = marketRepo.fetchKlines(sym, interval, limit = 80, testnet = false) { safeFallback() }.getOrNull()
        if (!bars.isNullOrEmpty()) series[sym] = bars
      }
      if (series.size < 2) {
        _correlationState.value = CorrelationMatrixState(error = "Insufficient live klines from Binance.")
      } else {
        val matrix = TechnicalIndicators.computePearsonCorrelationMatrix(series)
        _correlationState.value = CorrelationMatrixState(
          isLoading = false,
          symbols = series.keys.toList(),
          matrix = matrix,
          error = null
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      _correlationState.value = CorrelationMatrixState(error = formatNetworkThrowable(e))
    }
  }

  suspend fun runCustomStrategyBacktest(strategy: TradingStrategy) {
    try {
      val candles = marketRepo.fetchKlines(strategy.symbol, strategy.timeframe, limit = 240, testnet = false) { safeFallback() }.getOrThrow()
      val rule = StrategyRuleConfig(
        name = strategy.name,
        fastEma = strategy.fastEma.toInt(),
        slowEma = strategy.slowEma.toInt(),
        rsiBuyMax = strategy.rsiBuyMax,
        requireMacdPositive = strategy.requireMacd,
        requirePriceAboveVwap = strategy.requireVwap,
        stopLossPct = strategy.stopLossPct,
        takeProfitPct = strategy.takeProfitPct
      )
      val summary = TechnicalIndicators.runCustomStrategySimulation(candles, strategy.symbol, strategy.timeframe, rule)
      tradingRepo.saveBacktestReport(
        userId,
        BacktestReport(
          userId = userId,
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
            "Passed 70/30 OOS walk-forward (${"%.1f".format(summary.winRatePct)}% win rate)."
          } else {
            "OOS Sharpe < 0.8 or negative return — optimize rules before Paper deployment."
          }
        )
      )
      featuresRepo.saveStrategy(
        userId,
        strategy.copy(
          lastReturnPct = summary.outOfSampleReturnPct,
          winRatePct = summary.winRatePct
        )
      )
      onBanner("${strategy.name} tested on ${strategy.symbol}: OOS ${"%.2f".format(summary.outOfSampleReturnPct)}%")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      onBanner("Strategy backtest error: ${formatNetworkThrowable(e)}")
    }
  }

  suspend fun toggleStrategy(strategyId: String, active: Boolean) {
    featuresRepo.toggleStrategyActive(userId, strategyId, active)
      .onSuccess { onBanner(if (active) "Strategy activated in Paper ruleset." else "Strategy paused.") }
      .onFailure { onBanner(formatNetworkThrowable(it)) }
  }

  suspend fun deleteStrategy(strategyId: String) {
    featuresRepo.deleteStrategy(userId, strategyId)
  }

  suspend fun createPriceAlert(symbol: String, targetPrice: Double, condition: String, note: String) {
    if (targetPrice <= 0.0) {
      onBanner("Enter a positive target price.")
      return
    }
    featuresRepo.createPriceAlert(
      userId,
      PriceAlert(userId = userId, symbol = symbol, targetPrice = targetPrice, condition = condition, note = note)
    )
      .onSuccess { onBanner("Alert armed: $symbol $condition ${formatCryptoPrice(targetPrice)}") }
      .onFailure { onBanner(formatNetworkThrowable(it)) }
  }

  suspend fun deletePriceAlert(alertId: String) {
    featuresRepo.deleteAlert(userId, alertId)
  }

  suspend fun saveJournalEntry(entry: JournalEntry) {
    featuresRepo.saveJournalEntry(userId, entry)
      .onSuccess { onBanner("Journal entry recorded.") }
      .onFailure { onBanner(formatNetworkThrowable(it)) }
  }

  suspend fun deleteJournalEntry(entryId: String) {
    featuresRepo.deleteJournalEntry(userId, entryId)
  }

  suspend fun markAllNotificationsRead() {
    notificationDao.markAllRead()
  }

  suspend fun clearAllNotifications() {
    notificationDao.clearAll()
  }

  suspend fun moveDashboardWidget(currentOrder: List<String>, widgetId: String, moveUp: Boolean) {
    val list = currentOrder.toMutableList()
    val idx = list.indexOf(widgetId)
    if (idx < 0) return
    val targetIdx = if (moveUp) idx - 1 else idx + 1
    if (targetIdx !in list.indices) return
    list[idx] = list[targetIdx]
    list[targetIdx] = widgetId
    prefsStore.setWidgetOrder(list)
  }

  suspend fun toggleWidgetVisibility(hiddenSet: Set<String>, widgetId: String) {
    val next = if (widgetId in hiddenSet) hiddenSet - widgetId else hiddenSet + widgetId
    prefsStore.setHiddenWidgets(next)
  }
}
