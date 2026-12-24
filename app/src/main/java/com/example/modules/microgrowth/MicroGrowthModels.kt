package com.example.modules.microgrowth

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class MicroGrowthConfigDto(
  val maxAllocationPct: Double = 0.90,
  val targetRiskPct: Double = 0.01,
  val maxRiskPct: Double = 0.02,
  val dailyMaxLossUsdt: Double = 0.09,
  val dailyProfitTargetMinUsdt: Double = 0.10,
  val dailyProfitTargetMaxUsdt: Double = 0.20,
  val maxOpenPositions: Int = 1,
  val maxEntriesPerDay: Int = 2,
  val minNetRewardRisk: Double = 1.5,
  val autoTradeEnabled: Boolean = false,
  val notificationsEnabled: Boolean = true,
  val updatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class MicroGrowthAccountSummaryDto(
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
  val syncedAtMs: Long = 0L,
  val viaDirectBypass: Boolean = false
)

@JsonClass(generateAdapter = true)
data class MicroGrowthPositionDto(
  val id: String = "",
  val symbol: String = "",
  val baseAsset: String = "",
  val orderStatus: String = "OPEN",
  val buyOrderId: String = "",
  val clientOrderId: String = "",
  val entryPrice: Double = 0.0,
  val lastPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val investedUsdt: Double = 0.0,
  val entryFeeUsdt: Double = 0.0,
  val entryFeeAsset: String = "USDT",
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val expectedGrossProfitUsdt: Double = 0.0,
  val expectedFeesUsdt: Double = 0.0,
  val expectedNetProfitUsdt: Double = 0.0,
  val netRewardRisk: Double = 0.0,
  val ocoOrderListId: Long = -1L,
  val slOrderId: String? = null,
  val tpOrderId: String? = null,
  val slVerified: Boolean = false,
  val tpVerified: Boolean = false,
  val protectionError: String? = null,
  val unrealizedPnlUsdt: Double = 0.0,
  val openedAtMs: Long = 0L,
  val entryReason: String = "",
  val environment: String = "MAINNET",
  val lastSyncedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class MicroGrowthClosedTradeDto(
  val id: String = "",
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
data class MicroGrowthNotificationDto(
  val id: String = "",
  val eventType: String = "TRADE_CLOSED",
  val symbol: String = "",
  val title: String = "",
  val body: String = "",
  val createdAtMs: Long = 0L,
  val acknowledged: Boolean = false
)

@JsonClass(generateAdapter = true)
data class MicroGrowthAuditEntryDto(
  val id: String = "",
  val action: String = "",
  val symbol: String = "",
  val status: String = "",
  val orderId: String? = null,
  val detail: String = "",
  val timestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class MicroGrowthStatsDto(
  val totalTrades: Int = 0,
  val winningTrades: Int = 0,
  val losingTrades: Int = 0,
  val breakEvenTrades: Int = 0,
  val winRatePct: Double = 0.0,
  val totalCumulativeProfitUsdt: Double = 0.0,
  val totalRealizedLossUsdt: Double = 0.0,
  val totalFeesUsdt: Double = 0.0,
  val todayRealizedNetPnlUsdt: Double = 0.0,
  val todayEntriesCount: Int = 0,
  val dailyTargetReached: Boolean = false,
  val dailyLossLimitReached: Boolean = false,
  val tradingHaltedReason: String? = null
)

@JsonClass(generateAdapter = true)
data class MicroGrowthStateDto(
  val config: MicroGrowthConfigDto = MicroGrowthConfigDto(),
  val activePosition: MicroGrowthPositionDto? = null,
  val closedTrades: List<MicroGrowthClosedTradeDto> = emptyList(),
  val notifications: List<MicroGrowthNotificationDto> = emptyList(),
  val auditLog: List<MicroGrowthAuditEntryDto> = emptyList(),
  val entryTimestampsMs: List<Long> = emptyList(),
  val stats: MicroGrowthStatsDto = MicroGrowthStatsDto(),
  val lastSyncAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class OpenMicroGrowthRequest(
  val symbol: String,
  val stopLoss: Double,
  val takeProfit: Double,
  val entryReason: String,
  val clientOrderId: String
)

@JsonClass(generateAdapter = true)
data class CloseMicroGrowthRequest(
  val reason: String = "Manual Close"
)

@JsonClass(generateAdapter = true)
data class UpdateMicroGrowthConfigRequest(
  val maxAllocationPct: Double? = null,
  val targetRiskPct: Double? = null,
  val maxRiskPct: Double? = null,
  val dailyMaxLossUsdt: Double? = null,
  val dailyProfitTargetMinUsdt: Double? = null,
  val dailyProfitTargetMaxUsdt: Double? = null,
  val minNetRewardRisk: Double? = null,
  val autoTradeEnabled: Boolean? = null,
  val notificationsEnabled: Boolean? = null
)

@JsonClass(generateAdapter = true)
data class AckMicroGrowthNotificationsRequest(
  val ids: List<String>
)

@JsonClass(generateAdapter = true)
data class MicroGrowthOpenResponseDto(
  val position: MicroGrowthPositionDto = MicroGrowthPositionDto(),
  val state: MicroGrowthStateDto = MicroGrowthStateDto()
)

@JsonClass(generateAdapter = true)
data class MicroGrowthCloseResponseDto(
  val closedTrade: MicroGrowthClosedTradeDto = MicroGrowthClosedTradeDto(),
  val state: MicroGrowthStateDto = MicroGrowthStateDto()
)

data class SpotSymbolFilters(
  val symbol: String,
  val baseAsset: String,
  val minQty: Double,
  val maxQty: Double,
  val stepSize: Double,
  val minPrice: Double,
  val maxPrice: Double,
  val tickSize: Double,
  val minNotional: Double
)

data class SpotBookTicker(
  val symbol: String,
  val bidPrice: Double,
  val askPrice: Double,
  val bidQty: Double,
  val askQty: Double
) {
  val spreadPct: Double
    get() = if (bidPrice > 0.0 && askPrice >= bidPrice) ((askPrice - bidPrice) / bidPrice) * 100.0 else 0.0
}

data class SpotTicker24h(
  val symbol: String,
  val lastPrice: Double,
  val quoteVolume: Double,
  val priceChangePercent: Double
)

data class MicroGrowthCandidate(
  val symbol: String,
  val baseAsset: String,
  val rankScore: Double,
  val eligible: Boolean,
  val skipReason: String?,
  val bidPrice: Double,
  val askPrice: Double,
  val spreadPct: Double,
  val quoteVolume24h: Double,
  val trend1hBullish: Boolean,
  val ema9_15m: Double,
  val ema21_15m: Double,
  val rsi14_15m: Double,
  val macdHistogram15m: Double,
  val atr14_15m: Double,
  val volumeRatio15m: Double,
  val support15m: Double,
  val resistance15m: Double,
  val stopLoss: Double,
  val takeProfit: Double,
  val quantity: Double,
  val investedUsdt: Double,
  val minNotionalUsdt: Double,
  val expectedGrossProfitUsdt: Double,
  val entryFeeUsdt: Double,
  val exitFeeUsdt: Double,
  val spreadCostUsdt: Double,
  val slippageCostUsdt: Double,
  val expectedNetProfitUsdt: Double,
  val expectedMaxLossUsdt: Double,
  val netRewardRisk: Double,
  val confirmations: List<String>,
  val rationale: String,
  val scannedAtMs: Long
)

data class MicroGrowthUiState(
  val account: MicroGrowthAccountSummaryDto = MicroGrowthAccountSummaryDto(),
  val state: MicroGrowthStateDto = MicroGrowthStateDto(),
  val candidates: List<MicroGrowthCandidate> = emptyList(),
  val isLoadingAccount: Boolean = false,
  val isScanning: Boolean = false,
  val isExecutingOrder: Boolean = false,
  val isClosingPosition: Boolean = false,
  val lastScanAtMs: Long = 0L,
  val scannedPairsCount: Int = 0,
  val accountError: String? = null,
  val scannerError: String? = null,
  val bannerMessage: String? = null
)
