package com.example.modules.autonomousengine

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class AutonomousSpotConfigDto(
  val maxAllocationPct: Double = 0.90,
  val riskPerTradePct: Double = 0.015,
  val dailyMaxLossUsdt: Double = 0.50,
  val maxTradesPerDay: Int = 3,
  val minNetRewardRisk: Double = 1.5,
  val maxSpreadPct: Double = 0.25,
  val minQuoteVolume24h: Double = 1_000_000.0,
  val cooldownSeconds: Int = 180,
  val symbolAllowlist: List<String> = emptyList(),
  val updatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AutonomousPendingOrderDto(
  val executionId: String = "",
  val clientOrderId: String = "",
  val binanceOrderId: String? = null,
  val symbol: String = "",
  val baseAsset: String = "",
  val side: String = "BUY",
  val type: String = "MARKET",
  val requestedQty: Double = 0.0,
  val requestedQuoteUsdt: Double = 0.0,
  val executedQty: Double = 0.0,
  val cummulativeQuoteQty: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val status: String = "SUBMITTING",
  val reason: String = "",
  val attempts: Int = 0,
  val createdAtMs: Long = 0L,
  val updatedAtMs: Long = 0L,
  val lastError: String? = null
)

@JsonClass(generateAdapter = true)
data class AutonomousSpotPositionDto(
  val executionId: String = "",
  val symbol: String = "",
  val baseAsset: String = "",
  val buyOrderId: String = "",
  val buyClientOrderId: String = "",
  val entryPrice: Double = 0.0,
  val lastPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val executedBuyQty: Double = 0.0,
  val investedUsdt: Double = 0.0,
  val entryFeeUsdt: Double = 0.0,
  val entryFeeAsset: String = "USDT",
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val ocoOrderListId: Long = -1L,
  val slOrderId: String? = null,
  val tpOrderId: String? = null,
  val slVerified: Boolean = false,
  val tpVerified: Boolean = false,
  val protectionRetries: Int = 0,
  val protectionError: String? = null,
  val unrealizedPnlUsdt: Double = 0.0,
  val expectedNetProfitUsdt: Double = 0.0,
  val netRewardRisk: Double = 0.0,
  val entryReason: String = "",
  val openedAtMs: Long = 0L,
  val lastVerifiedAtMs: Long = 0L,
  val environment: String = "MAINNET"
)

@JsonClass(generateAdapter = true)
data class AutonomousClosedTradeDto(
  val executionId: String = "",
  val symbol: String = "",
  val result: String = "BREAK_EVEN",
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val investedUsdt: Double = 0.0,
  val exitNotionalUsdt: Double = 0.0,
  val grossPnlUsdt: Double = 0.0,
  val tradingFeesUsdt: Double = 0.0,
  val feeSource: String = "BINANCE_EXACT",
  val netRealizedPnlUsdt: Double = 0.0,
  val pnlPct: Double = 0.0,
  val durationMs: Long = 0L,
  val openedAtMs: Long = 0L,
  val closedAtMs: Long = 0L,
  val entryReason: String = "",
  val exitReason: String = "",
  val buyOrderId: String = "",
  val sellOrderId: String = "",
  val ocoOrderListId: Long = -1L,
  val environment: String = "MAINNET"
)

@JsonClass(generateAdapter = true)
data class AutonomousStateTransitionDto(
  val id: String = "",
  val from: String = "IDLE",
  val to: String = "IDLE",
  val reason: String = "",
  val executionId: String? = null,
  val symbol: String? = null,
  val timestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AutonomousAuditEntryDto(
  val id: String = "",
  val action: String = "",
  val symbol: String = "",
  val status: String = "",
  val executionId: String? = null,
  val orderId: String? = null,
  val detail: String = "",
  val timestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AutonomousScanSummaryDto(
  val scannedAtMs: Long = 0L,
  val pairsScanned: Int = 0,
  val topCandidateSymbol: String? = null,
  val topCandidateScore: Double? = null,
  val topCandidateNetRr: Double? = null,
  val topCandidateEligible: Boolean = false,
  val decisionReason: String = ""
)

@JsonClass(generateAdapter = true)
data class AutonomousSpotAccountSummaryDto(
  val connected: Boolean = false,
  val environment: String = "NONE",
  val isMainnet: Boolean = false,
  val spotEnabled: Boolean = false,
  val withdrawalsDisabled: Boolean = true,
  val canTrade: Boolean = false,
  val availableUsdt: Double = 0.0,
  val lockedUsdt: Double = 0.0,
  val investedUsdt: Double = 0.0,
  val totalEquityUsdt: Double = 0.0,
  val reserveUsdt: Double = 0.0,
  val maxAllocationUsdt: Double = 0.0,
  val makerFeeRate: Double = 0.001,
  val takerFeeRate: Double = 0.001,
  val blockerReason: String? = null,
  val syncedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AutonomousSpotStatsDto(
  val totalTrades: Int = 0,
  val winningTrades: Int = 0,
  val losingTrades: Int = 0,
  val breakEvenTrades: Int = 0,
  val winRatePct: Double = 0.0,
  val totalNetPnlUsdt: Double = 0.0,
  val totalFeesUsdt: Double = 0.0,
  val todayNetPnlUsdt: Double = 0.0,
  val todayEntriesCount: Int = 0,
  val dailyLossLimitReached: Boolean = false,
  val dailyEntryCapReached: Boolean = false,
  val haltedReason: String? = null
)

@JsonClass(generateAdapter = true)
data class AutonomousSpotStateDto(
  val controlMode: String = "STOPPED",
  val lifecycleState: String = "IDLE",
  val config: AutonomousSpotConfigDto = AutonomousSpotConfigDto(),
  val pendingOrder: AutonomousPendingOrderDto? = null,
  val activePosition: AutonomousSpotPositionDto? = null,
  val closedTrades: List<AutonomousClosedTradeDto> = emptyList(),
  val stateHistory: List<AutonomousStateTransitionDto> = emptyList(),
  val auditLog: List<AutonomousAuditEntryDto> = emptyList(),
  val processedExecutionIds: List<String> = emptyList(),
  val lastScan: AutonomousScanSummaryDto? = null,
  val lastError: String? = null,
  val lastRecoveryAtMs: Long = 0L,
  val lastClosedAtMs: Long = 0L,
  val lastTickAtMs: Long = 0L,
  val backoffUntilMs: Long = 0L,
  val consecutiveFailures: Int = 0,
  val version: Int = 1,
  val stats: AutonomousSpotStatsDto = AutonomousSpotStatsDto()
)

@JsonClass(generateAdapter = true)
data class UpdateAutonomousConfigRequest(
  val maxAllocationPct: Double? = null,
  val riskPerTradePct: Double? = null,
  val dailyMaxLossUsdt: Double? = null,
  val maxTradesPerDay: Int? = null,
  val minNetRewardRisk: Double? = null,
  val maxSpreadPct: Double? = null,
  val minQuoteVolume24h: Double? = null,
  val cooldownSeconds: Int? = null,
  val symbolAllowlist: List<String>? = null
)

data class AutonomousEngineUiState(
  val account: AutonomousSpotAccountSummaryDto = AutonomousSpotAccountSummaryDto(),
  val state: AutonomousSpotStateDto = AutonomousSpotStateDto(),
  val isLoading: Boolean = false,
  val isActionInFlight: Boolean = false,
  val errorMessage: String? = null,
  val bannerMessage: String? = null
)

object AutonomousLifecycleOrder {
  val STAGES = listOf(
    "IDLE",
    "SCANNING",
    "ANALYZING",
    "RISK_CHECK",
    "BUY_PENDING",
    "POSITION_OPEN",
    "PROTECTION_VERIFICATION",
    "POSITION_MONITORING",
    "EXIT_PENDING",
    "CLOSED"
  )

  fun shortLabel(stage: String): String = when (stage) {
    "IDLE" -> "IDLE"
    "SCANNING" -> "SCAN"
    "ANALYZING" -> "ANALYZE"
    "RISK_CHECK" -> "RISK"
    "BUY_PENDING" -> "BUY"
    "POSITION_OPEN" -> "OPEN"
    "PROTECTION_VERIFICATION" -> "PROTECT"
    "POSITION_MONITORING" -> "MONITOR"
    "EXIT_PENDING" -> "EXIT"
    "CLOSED" -> "CLOSED"
    else -> stage
  }
}
