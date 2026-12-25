package com.example.modules.quicktrading

import com.example.data.remote.BinanceEnvironment
import com.example.data.repository.QuickMarketOption
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.modules.common.ModuleAuditEntryDto
import com.example.modules.common.ModuleClosedTradeDto
import com.example.modules.common.ModulePositionDto
import com.example.modules.common.ModuleRealizedStatsDto
import com.example.modules.common.ModulesAccountSummaryDto

enum class QuickTradeDuration(val minutes: Int, val durationMs: Long, val label: String) {
  ONE_MIN(1, 60_000L, "1m"),
  TWO_MIN(2, 120_000L, "2m"),
  FIVE_MIN(5, 300_000L, "5m"),
  FIFTEEN_MIN(15, 900_000L, "15m"),
  THIRTY_MIN(30, 1_800_000L, "30m");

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

enum class QuickExecutionMode(val badge: String, val environment: BinanceEnvironment) {
  BINANCE_MAINNET("MAINNET LIVE", BinanceEnvironment.MAINNET),
  BINANCE_TESTNET("TESTNET / DEMO", BinanceEnvironment.TESTNET);

  companion object {
    fun of(env: BinanceEnvironment): QuickExecutionMode =
      if (env == BinanceEnvironment.TESTNET) BINANCE_TESTNET else BINANCE_MAINNET
  }
}

/** Environment switching is blocked while a position is active. */
object QuickEnvironmentPolicy {
  fun canSwitch(hasActivePosition: Boolean): Boolean = !hasActivePosition
}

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

data class QuickTradingConfig(
  val defaultAmountUsdt: Double = 25.0,
  val leverage: Int = 5,
  val defaultDuration: QuickTradeDuration = QuickTradeDuration.FIVE_MIN,
  val selectedSymbol: String = "BTCUSDT",
  val autoTradeEnabled: Boolean = false,
  val minAutoConfidence: Int = 55,
  val maxTradeAmountUsdt: Double = 100.0,
  val maxDailyLossUsdt: Double = 100.0,
  val cooldownSeconds: Int = 25,
  val notificationsEnabled: Boolean = true,
  val favoritePairs: List<String> = DEFAULT_QUICK_PAIRS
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
  val computedAtMs: Long,
  val ensemble: QuickEnsembleEngine.Result? = null
)

data class QuickTradingUiState(
  val executionMode: QuickExecutionMode = QuickExecutionMode.BINANCE_MAINNET,
  /** All tradable perpetuals of the active environment (hundreds). */
  val markets: List<QuickMarketOption> = emptyList(),
  val isLoadingMarkets: Boolean = false,
  val marketsError: String? = null,
  /** Masked saved Testnet key (first4****last4), null when none saved. */
  val testnetKeyMasked: String? = null,
  val isSavingTestnetKeys: Boolean = false,
  val config: QuickTradingConfig = QuickTradingConfig(),
  val account: ModulesAccountSummaryDto = ModulesAccountSummaryDto(),
  val activePosition: ModulePositionDto? = null,
  val history: List<ModuleClosedTradeDto> = emptyList(),
  val auditLog: List<ModuleAuditEntryDto> = emptyList(),
  val stats: ModuleRealizedStatsDto = ModuleRealizedStatsDto(),
  val livePrices: Map<String, Double> = emptyMap(),
  val liveChangePct: Map<String, Double> = emptyMap(),
  val candles: List<CandleBar> = emptyList(),
  val indicatorSnapshot: IndicatorSnapshot? = null,
  val aiSignal: QuickMarketSignal? = null,
  val nowMs: Long = System.currentTimeMillis(),
  val isLoadingChart: Boolean = false,
  val isLoadingAccount: Boolean = false,
  val isSubmittingOrder: Boolean = false,
  val isClosingPosition: Boolean = false,
  val lastFeedSyncMs: Long = 0L,
  val lastAutoTradeAtMs: Long = 0L,
  val accountError: String? = null,
  val scannedCoinsCount: Int = 0,
  val deepScannedCount: Int = 0,
  val bestCandidateSymbol: String? = null,
  val bestCandidateProbability: Int = 0,
  val bestCandidateTradable: Boolean = false,
  val lastScanAtMs: Long = 0L,
  /** Main abstain reason of best candidate (enum name), for diagnostics. */
  val bestCandidateAbstain: String? = null,
  /** Why Auto is waiting: OFF/POSITION/COOLDOWN/LOSS_GUARD/THRESHOLD/ABSTAIN/NO_DATA/READY */
  val autoBlockReason: String = "NO_DATA",
  val lastAnalysisAtMs: Long = 0L,
  val analysisStale: Boolean = false,
  val protectiveStopPrice: Double = 0.0,
  val protectiveTargetPrice: Double = 0.0,
  val bannerMessage: String? = null,
  val errorMessage: String? = null
)
