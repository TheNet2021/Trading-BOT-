package com.example.modules.signaltrading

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

enum class SignalExecutionMode(val badge: String, val isRealBinance: Boolean) {
  SIMULATION("SIMULATION", false),
  BINANCE_TESTNET("TESTNET", true),
  BINANCE_LIVE("LIVE", true);

  companion object {
    fun fromName(raw: String): SignalExecutionMode =
      entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SIMULATION
  }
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
  val minConfidence: Int = 70,
  val minRiskReward: Double = 1.6,
  val atrSlMultiplier: Double = 1.5,
  val atrTpMultiplier: Double = 2.8,
  val watchlist: List<String> = DEFAULT_SIGNAL_WATCHLIST,
  val scanIntervalSeconds: Int = 25,
  val autoTradeEnabled: Boolean = false,
  val executionMode: SignalExecutionMode = SignalExecutionMode.SIMULATION
)

data class SignalRiskConfig(
  val virtualBalanceUsdt: Double = 5000.0,
  val orderNotionalUsdt: Double = 100.0,
  val leverage: Int = 5,
  val maxOpenPositions: Int = 3,
  val maxDailyLossUsdt: Double = 250.0,
  val duplicateCooldownMinutes: Int = 15,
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

data class SignalPosition(
  val id: String,
  val signalId: String,
  val symbol: String,
  val side: String, // "LONG" or "SHORT"
  val mode: SignalExecutionMode = SignalExecutionMode.SIMULATION,
  val entryPrice: Double,
  val markPrice: Double,
  val quantity: Double,
  val notionalUsdt: Double,
  val leverage: Int,
  val stopLoss: Double,
  val takeProfit: Double,
  val unrealizedPnlUsdt: Double = 0.0,
  val openedAtMs: Long,
  val orderId: String? = null,
  val stopLossVerified: Boolean = false,
  val takeProfitVerified: Boolean = false
)

data class SignalHistoryRecord(
  val id: String,
  val symbol: String,
  val side: String,
  val mode: SignalExecutionMode = SignalExecutionMode.SIMULATION,
  val entryPrice: Double,
  val exitPrice: Double,
  val quantity: Double,
  val notionalUsdt: Double,
  val leverage: Int,
  val netPnlUsdt: Double,
  val roePct: Double,
  val closeReason: String,
  val openedAtMs: Long,
  val closedAtMs: Long,
  val orderId: String? = null
)

data class SignalTradingStats(
  val totalClosed: Int = 0,
  val wins: Int = 0,
  val losses: Int = 0,
  val winRatePct: Double = 0.0,
  val netPnlUsdt: Double = 0.0,
  val profitFactor: Double = 0.0,
  val avgRoePct: Double = 0.0,
  val todayPnlUsdt: Double = 0.0
)

data class SignalTradingUiState(
  val strategyConfig: SignalStrategyConfig = SignalStrategyConfig(),
  val riskConfig: SignalRiskConfig = SignalRiskConfig(),
  val signals: List<MarketSignal> = emptyList(),
  val openPositions: List<SignalPosition> = emptyList(),
  val history: List<SignalHistoryRecord> = emptyList(),
  val livePrices: Map<String, Double> = emptyMap(),
  val stats: SignalTradingStats = SignalTradingStats(),
  val isScanning: Boolean = false,
  val isExecuting: Boolean = false,
  val lastScanAtMs: Long = 0L,
  val scannedPairsCount: Int = 0,
  val binanceVaultConnected: Boolean = false,
  val binanceVaultEnv: String = "",
  val bannerMessage: String? = null,
  val errorMessage: String? = null
)
