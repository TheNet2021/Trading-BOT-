package com.example.modules.quicktrading

import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot

enum class QuickTradeDuration(val minutes: Int, val durationMs: Long, val label: String) {
  ONE_MIN(1, 60_000L, "1m"),
  TWO_MIN(2, 120_000L, "2m"),
  FIVE_MIN(5, 300_000L, "5m");

  companion object {
    fun fromLabel(raw: String): QuickTradeDuration =
      entries.firstOrNull { it.label.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
        ?: ONE_MIN
  }
}

enum class QuickDirection {
  UP,
  DOWN,
  NEUTRAL
}

enum class QuickTradeStatus {
  ACTIVE,
  WON,
  LOST,
  TIE
}

enum class QuickExecutionMode(val badge: String) {
  SIMULATION("SIMULATION")
}

data class QuickTradeRecord(
  val id: String,
  val symbol: String,
  val direction: QuickDirection,
  val duration: QuickTradeDuration,
  val stakeUsdt: Double,
  val payoutRate: Double,
  val entryPrice: Double,
  val exitPrice: Double? = null,
  val openedAtMs: Long,
  val expiresAtMs: Long,
  val closedAtMs: Long? = null,
  val status: QuickTradeStatus = QuickTradeStatus.ACTIVE,
  val pnlUsdt: Double = 0.0,
  val source: String = "MANUAL",
  val mode: QuickExecutionMode = QuickExecutionMode.SIMULATION,
  val aiConfidence: Int = 0,
  val aiRationale: String = ""
)

data class QuickTradingConfig(
  val balanceUsdt: Double = 1000.0,
  val defaultStakeUsdt: Double = 25.0,
  val payoutRate: Double = 0.85,
  val defaultDuration: QuickTradeDuration = QuickTradeDuration.ONE_MIN,
  val selectedSymbol: String = "BTCUSDT",
  val autoTradeEnabled: Boolean = false,
  val minAutoConfidence: Int = 74,
  val maxConcurrentTrades: Int = 3,
  val maxStakePerTradeUsdt: Double = 250.0,
  val maxDailyLossUsdt: Double = 200.0,
  val cooldownSeconds: Int = 20,
  val notificationsEnabled: Boolean = true,
  val favoritePairs: List<String> = DEFAULT_QUICK_PAIRS
)

val DEFAULT_QUICK_PAIRS = listOf(
  "BTCUSDT",
  "ETHUSDT",
  "SOLUSDT",
  "BNBUSDT",
  "XRPUSDT",
  "DOGEUSDT",
  "ADAUSDT",
  "AVAXUSDT"
)

data class QuickMarketSignal(
  val symbol: String,
  val direction: QuickDirection,
  val confidence: Int,
  val score: Double,
  val rsi14: Double,
  val macdHistogram: Double,
  val emaTrend: String,
  val momentumPct: Double,
  val volumeRatio: Double,
  val supportLevel: Double,
  val resistanceLevel: Double,
  val rationale: String,
  val computedAtMs: Long
)

data class QuickTradingStats(
  val totalTrades: Int = 0,
  val wins: Int = 0,
  val losses: Int = 0,
  val ties: Int = 0,
  val winRatePct: Double = 0.0,
  val netPnlUsdt: Double = 0.0,
  val bestTradeUsdt: Double = 0.0,
  val worstTradeUsdt: Double = 0.0,
  val currentStreak: Int = 0,
  val maxWinStreak: Int = 0,
  val profitFactor: Double = 0.0,
  val todayPnlUsdt: Double = 0.0
)

data class QuickTradingUiState(
  val config: QuickTradingConfig = QuickTradingConfig(),
  val activeTrades: List<QuickTradeRecord> = emptyList(),
  val history: List<QuickTradeRecord> = emptyList(),
  val livePrices: Map<String, Double> = emptyMap(),
  val liveChangePct: Map<String, Double> = emptyMap(),
  val candles: List<CandleBar> = emptyList(),
  val indicatorSnapshot: IndicatorSnapshot? = null,
  val aiSignal: QuickMarketSignal? = null,
  val stats: QuickTradingStats = QuickTradingStats(),
  val nowMs: Long = System.currentTimeMillis(),
  val isLoadingChart: Boolean = false,
  val isAnalyzing: Boolean = false,
  val lastFeedSyncMs: Long = 0L,
  val lastAutoTradeAtMs: Long = 0L,
  val brokerAvailable: Boolean = false,
  val bannerMessage: String? = null,
  val errorMessage: String? = null
)
