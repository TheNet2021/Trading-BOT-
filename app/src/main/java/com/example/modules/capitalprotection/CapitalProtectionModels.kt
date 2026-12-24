package com.example.modules.capitalprotection

data class CpConfigDto(
  val targetRiskPct: Double = 0.01,
  val maxRiskCeilingPct: Double = 0.02,
  val dailyLossLimitPct: Double = 0.02,
  val dailyLossAbsoluteCapUsdt: Double = 0.09,
  val absoluteDailyLossCapEnabled: Boolean = true,
  val maxOpenPositions: Int = 1,
  val maxEntriesPerDay: Int = 2,
  val minNetRewardRisk: Double = 1.5,
  val maxSpreadPct: Double = 0.25,
  val slippageRatePerSide: Double = 0.0005,
  val cashReservePct: Double = 0.05,
  val autoReduceUnprotectedExposure: Boolean = true,
  val updatedAtMs: Long = 0L
)

data class CpFilterValidationDto(
  val symbol: String = "",
  val baseAsset: String = "",
  val status: String = "",
  val stepSize: Double = 0.0,
  val minQty: Double = 0.0,
  val maxQty: Double = 0.0,
  val tickSize: Double = 0.0,
  val minPrice: Double = 0.0,
  val maxPrice: Double = 0.0,
  val minNotional: Double = 5.0,
  val lotSizeValid: Boolean = false,
  val notionalValid: Boolean = false,
  val pricePrecisionValid: Boolean = false,
  val notes: List<String> = emptyList()
)

data class CpSizingEvaluationDto(
  val approved: Boolean = false,
  val decisionCode: String = "",
  val reason: String = "",
  val symbol: String = "",
  val accountEquityUsdt: Double = 0.0,
  val startingDailyEquityUsdt: Double = 0.0,
  val availableUsdt: Double = 0.0,
  val reservedFeeUsdt: Double = 0.0,
  val reservedCashUsdt: Double = 0.0,
  val spendableUsdt: Double = 0.0,
  val effectiveDailyLossLimitUsdt: Double = 0.09,
  val todayRealizedNetPnlUsdt: Double = 0.0,
  val todayEntriesCount: Int = 0,
  val targetRiskUsdt: Double = 0.0,
  val maxRiskCeilingUsdt: Double = 0.0,
  val entryPrice: Double = 0.0,
  val bidPrice: Double = 0.0,
  val askPrice: Double = 0.0,
  val spreadPct: Double = 0.0,
  val roundedStopLoss: Double = 0.0,
  val roundedTakeProfit: Double = 0.0,
  val computedQuantity: Double = 0.0,
  val computedNotionalUsdt: Double = 0.0,
  val maxNotionalWithinRiskCeilingUsdt: Double = 0.0,
  val shortfallForMinNotionalUsdt: Double = 0.0,
  val estimatedEntryFeeUsdt: Double = 0.0,
  val estimatedExitFeeUsdt: Double = 0.0,
  val estimatedSlExitFeeUsdt: Double = 0.0,
  val estimatedSpreadCostUsdt: Double = 0.0,
  val estimatedSlippageCostUsdt: Double = 0.0,
  val totalEstimatedCostUsdt: Double = 0.0,
  val expectedGrossProfitUsdt: Double = 0.0,
  val expectedNetProfitUsdt: Double = 0.0,
  val expectedMaxLossUsdt: Double = 0.0,
  val actualRiskPctOfEquity: Double = 0.0,
  val grossRewardRiskRatio: Double = 0.0,
  val netRewardRiskRatio: Double = 0.0,
  val filters: CpFilterValidationDto? = null,
  val evaluatedAtMs: Long = 0L
)

data class CpProtectedPositionDto(
  val executionId: String = "",
  val symbol: String = "",
  val baseAsset: String = "",
  val buyOrderId: String = "",
  val requestedBuyQty: Double = 0.0,
  val filledBuyQty: Double = 0.0,
  val sellableQty: Double = 0.0,
  val isPartialFill: Boolean = false,
  val entryPrice: Double = 0.0,
  val lastPrice: Double = 0.0,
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
  val protectedQty: Double = 0.0,
  val protectionState: String = "MISSING",
  val protectionNote: String = "",
  val openedAtMs: Long = 0L,
  val lastVerifiedAtMs: Long = 0L
)

data class CpAlertDto(
  val id: String = "",
  val severity: String = "INFO",
  val code: String = "",
  val symbol: String = "",
  val message: String = "",
  val acknowledged: Boolean = false,
  val timestampMs: Long = 0L
)

data class CpClosedTradeDto(
  val executionId: String = "",
  val symbol: String = "",
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val grossPnlUsdt: Double = 0.0,
  val tradingFeesUsdt: Double = 0.0,
  val feeSource: String = "ESTIMATED_SPOT",
  val netRealizedPnlUsdt: Double = 0.0,
  val exitReason: String = "",
  val openedAtMs: Long = 0L,
  val closedAtMs: Long = 0L
)

data class CpOrphanAssetDto(
  val asset: String = "",
  val totalQty: Double = 0.0
)

data class CpReconciliationReportDto(
  val status: String = "NO_POSITION",
  val symbol: String? = null,
  val backendQty: Double = 0.0,
  val exchangeFreeQty: Double = 0.0,
  val exchangeLockedQty: Double = 0.0,
  val exchangeTotalQty: Double = 0.0,
  val verifiedProtectedQty: Double = 0.0,
  val slOrderActive: Boolean = false,
  val tpOrderActive: Boolean = false,
  val openOrdersCount: Int = 0,
  val orphanAssets: List<CpOrphanAssetDto> = emptyList(),
  val actionTaken: String = "",
  val checkedAtMs: Long = 0L
)

data class CpDailySnapshotDto(
  val utcDay: String = "",
  val startingEquityUsdt: Double = 4.5,
  val todayRealizedNetPnlUsdt: Double = 0.0,
  val todayEntriesCount: Int = 0,
  val effectiveDailyLossLimitUsdt: Double = 0.09,
  val dailyLossLimitReached: Boolean = false,
  val dailyEntryCapReached: Boolean = false,
  val newEntriesBlockedReason: String? = null
)

data class CpStateDto(
  val config: CpConfigDto = CpConfigDto(),
  val daily: CpDailySnapshotDto = CpDailySnapshotDto(),
  val dailyStartingEquityUsdt: Double = 4.5,
  val activePosition: CpProtectedPositionDto? = null,
  val closedTrades: List<CpClosedTradeDto> = emptyList(),
  val alerts: List<CpAlertDto> = emptyList(),
  val lastEvaluation: CpSizingEvaluationDto? = null,
  val lastReconciliation: CpReconciliationReportDto? = null,
  val lastUpdatedAtMs: Long = 0L
)

data class CpProposalRequest(
  val symbol: String,
  val stopLoss: Double,
  val takeProfit: Double
)

data class CpProposalResponse(
  val evaluation: CpSizingEvaluationDto,
  val state: CpStateDto
)

data class CpReconcileResponse(
  val report: CpReconciliationReportDto,
  val state: CpStateDto
)

data class CpUpdateConfigRequest(
  val targetRiskPct: Double? = null,
  val maxRiskCeilingPct: Double? = null,
  val dailyLossLimitPct: Double? = null,
  val dailyLossAbsoluteCapUsdt: Double? = null,
  val absoluteDailyLossCapEnabled: Boolean? = null,
  val minNetRewardRisk: Double? = null,
  val maxSpreadPct: Double? = null,
  val cashReservePct: Double? = null,
  val autoReduceUnprotectedExposure: Boolean? = null
)

data class CapitalProtectionUiState(
  val state: CpStateDto = CpStateDto(),
  val isLoading: Boolean = false,
  val isActionInFlight: Boolean = false,
  val bannerMessage: String? = null,
  val errorMessage: String? = null
)
