package com.example.modules.signaltrading

import com.example.modules.common.ModuleAuditEntryDto
import com.example.modules.common.ModuleClosedTradeDto
import com.example.modules.common.ModulePositionDto
import com.example.modules.common.ModuleRealizedStatsDto
import com.example.modules.common.ModulesAccountSummaryDto

enum class SignalAction {
  BUY,
  SELL,
  HOLD
}

enum class SignalTimeframe(val interval: String, val label: String) {
  M5("5m", "5m"),
  M15("15m", "15m"),
  H1("1h", "1h"),
  H4("4h", "4h");

  companion object {
    fun fromInterval(raw: String): SignalTimeframe =
      entries.firstOrNull { it.interval.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
        ?: M15
  }
}

enum class SignalExecutionMode(val badge: String) {
  BINANCE_MAINNET("MAINNET LIVE")
}

val DEFAULT_SIGNAL_WATCHLIST = listOf(
  "BTCUSDT",
  "ETHUSDT",
  "SOLUSDT",
  "BNBUSDT",
  "XRPUSDT",
  "DOGEUSDT",
  "ADAUSDT",
  "AVAXUSDT",
  "LINKUSDT",
  "MATICUSDT"
)

val SIGNAL_STRATEGIES = listOf(
  "Balanced AI",
  "Momentum Breakout",
  "EMA Pullback",
  "RSI Reversal"
)

data class SignalStrategyConfig(
  val strategyName: String = "Balanced AI",
  val timeframe: SignalTimeframe = SignalTimeframe.M15,
  val minConfidence: Int = 72,
  val minRiskReward: Double = 1.6,
  val atrSlMultiplier: Double = 1.5,
  val atrTpMultiplier: Double = 2.8,
  val watchlist: List<String> = DEFAULT_SIGNAL_WATCHLIST,
  val scanIntervalSeconds: Int = 25,
  val autoTradeEnabled: Boolean = false,
  val executionMode: SignalExecutionMode = SignalExecutionMode.BINANCE_MAINNET
)

data class SignalRiskConfig(
  val orderNotionalUsdt: Double = 50.0,
  val maxTradeAmountUsdt: Double = 250.0,
  val leverage: Int = 5,
  val maxOpenPositions: Int = 3,
  val maxDailyLossUsdt: Double = 200.0,
  val duplicateCooldownSeconds: Int = 600,
  val notificationsEnabled: Boolean = true
)

data class MarketSignal(
  val id: String,
  val symbol: String,
  val action: SignalAction,
  val timeframe: SignalTimeframe,
  val confidence: Int,
  val entryPrice: Double,
  val stopLoss: Double,
  val takeProfit: Double,
  val riskRewardRatio: Double,
  val strategyName: String,
  val rsi14: Double,
  val macdHistogram: Double,
  val adx14: Double,
  val trendBias: String,
  val setupRegime: String,
  val vwapDistancePct: Double,
  val volumeRatio: Double,
  val rationale: String,
  val createdAtMs: Long,
  val executed: Boolean = false
)

data class SignalTradingUiState(
  val strategyConfig: SignalStrategyConfig = SignalStrategyConfig(),
  val riskConfig: SignalRiskConfig = SignalRiskConfig(),
  val account: ModulesAccountSummaryDto = ModulesAccountSummaryDto(),
  val signals: List<MarketSignal> = emptyList(),
  val openPositions: List<ModulePositionDto> = emptyList(),
  val history: List<ModuleClosedTradeDto> = emptyList(),
  val auditLog: List<ModuleAuditEntryDto> = emptyList(),
  val stats: ModuleRealizedStatsDto = ModuleRealizedStatsDto(),
  val livePrices: Map<String, Double> = emptyMap(),
  val isScanning: Boolean = false,
  val isExecuting: Boolean = false,
  val isLoadingAccount: Boolean = false,
  val closingPositionId: String? = null,
  val lastScanAtMs: Long = 0L,
  val scannedPairsCount: Int = 0,
  val accountError: String? = null,
  val bannerMessage: String? = null,
  val errorMessage: String? = null
)
