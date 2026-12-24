package com.example.modules.profitoptimization

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class PoConfigDto(
  val capitalReservePct: Double = 0.15,
  val baseRiskPct: Double = 0.01,
  val minNetRewardRisk: Double = 1.5,
  val dailyTargetMinUsdt: Double = 0.10,
  val dailyTargetMaxUsdt: Double = 0.20,
  val stopAfterSoftTargetReached: Boolean = true,
  val stopAtTargetBand: String = "MIN",
  val maxEntriesPerDay: Int = 2,
  val maxSpreadPct: Double = 0.20,
  val maxAtrPct: Double = 3.5,
  val maxAtrSpikeRatio: Double = 2.2,
  val makerFeeRate: Double = 0.001,
  val takerFeeRate: Double = 0.001,
  val slippageRatePerSide: Double = 0.0005,
  val trailingActivateAtR: Double = 1.0,
  val trailingAtrMultiplier: Double = 1.5,
  val trailingMinLockNetUsdt: Double = 0.01,
  val cooldownAfterLossMinutes: Int = 60,
  val updatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class PoCapitalSnapshotDto(
  val startingCapitalBaseUsdt: Double = 4.5,
  val liveAvailableUsdt: Double = 4.5,
  val unrealizedPnlIgnoredUsdt: Double = 0.0,
  val cumulativeRealizedNetPnlUsdt: Double = 0.0,
  val realizedOnlyEquityUsdt: Double = 4.5,
  val reinvestableRealizedProfitUsdt: Double = 0.0,
  val reservedCapitalUsdt: Double = 0.675,
  val deployableCapitalUsdt: Double = 3.825,
  val currentRiskBudgetUsdt: Double = 0.045,
  val consecutiveLosses: Int = 0,
  val lossRecoverySizingBlocked: Boolean = true,
  val unrealizedReinvestmentBlocked: Boolean = true
)

@JsonClass(generateAdapter = true)
data class PoEntryStructureCheckDto(
  val htf1hBias: String = "NEUTRAL",
  val ema9: Double = 0.0,
  val ema21: Double = 0.0,
  val ema50: Double = 0.0,
  val rsi14: Double = 50.0,
  val macdHistogram: Double = 0.0,
  val priorSupport: Double = 0.0,
  val priorResistance: Double = 0.0,
  val swingHigherLowConfirmed: Boolean = false,
  val pullbackToValueZone: Boolean = false,
  val rejectionBounceConfirmed: Boolean = false,
  val structureScore: Int = 0,
  val atr14: Double = 0.0,
  val atrPct: Double = 0.0,
  val atrSpikeRatio: Double = 1.0,
  val spreadPct: Double = 0.0,
  val summary: String = ""
)

@JsonClass(generateAdapter = true)
data class PoDynamicStopsDto(
  val entryPrice: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val slAnchor: String = "",
  val tpAnchor: String = "",
  val stopDistancePct: Double = 0.0,
  val targetDistancePct: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class PoCostAndRewardBreakdownDto(
  val notionalUsdt: Double = 0.0,
  val quantity: Double = 0.0,
  val entryFeeUsdt: Double = 0.0,
  val exitFeeTpUsdt: Double = 0.0,
  val exitFeeSlUsdt: Double = 0.0,
  val spreadCostUsdt: Double = 0.0,
  val slippageCostUsdt: Double = 0.0,
  val totalExpectedCostsUsdt: Double = 0.0,
  val expectedGrossProfitUsdt: Double = 0.0,
  val expectedNetProfitUsdt: Double = 0.0,
  val expectedMaxGrossLossUsdt: Double = 0.0,
  val expectedMaxNetLossUsdt: Double = 0.0,
  val grossRewardRiskRatio: Double = 0.0,
  val netRewardRiskRatio: Double = 0.0,
  val feeDragPctOfGrossProfit: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class PoEvaluationDto(
  val id: String = "",
  val symbol: String = "",
  val status: String = "REJECTED",
  val approved: Boolean = false,
  val rejectionCodes: List<String> = emptyList(),
  val reasons: List<String> = emptyList(),
  val structure: PoEntryStructureCheckDto? = null,
  val stops: PoDynamicStopsDto? = null,
  val economics: PoCostAndRewardBreakdownDto? = null,
  val capital: PoCapitalSnapshotDto = PoCapitalSnapshotDto(),
  val dailySoftTargetLabel: String = "",
  val evaluatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class PoTrailingDto(
  val symbol: String = "",
  val action: String = "HOLD_INITIAL_SL",
  val justified: Boolean = false,
  val reason: String = "",
  val entryPrice: Double = 0.0,
  val currentPrice: Double = 0.0,
  val peakPrice: Double = 0.0,
  val currentStopLoss: Double = 0.0,
  val recommendedStopLoss: Double = 0.0,
  val quantity: Double = 0.0,
  val unrealizedGrossPnlUsdt: Double = 0.0,
  val estimatedRoundTripCostsUsdt: Double = 0.0,
  val unrealizedNetPnlUsdt: Double = 0.0,
  val currentNetR: Double = 0.0,
  val lockedNetProfitAtNewSlUsdt: Double = 0.0,
  val evaluatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class PoTradeRecordDto(
  val id: String = "",
  val symbol: String = "",
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val entryFeeUsdt: Double = 0.0,
  val exitFeeUsdt: Double = 0.0,
  val slippageUsdt: Double = 0.0,
  val totalCostsUsdt: Double = 0.0,
  val expectedNetProfitUsdt: Double = 0.0,
  val realizedGrossPnlUsdt: Double = 0.0,
  val realizedNetPnlUsdt: Double = 0.0,
  val slippageVarianceUsdt: Double = 0.0,
  val exitReason: String = "",
  val trailingUsed: Boolean = false,
  val openedAtMs: Long = 0L,
  val closedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class PoOpportunityLogItemDto(
  val id: String = "",
  val symbol: String = "",
  val category: String = "REJECTED",
  val codes: List<String> = emptyList(),
  val reasons: List<String> = emptyList(),
  val referencePrice: Double = 0.0,
  val proposedStopLoss: Double? = null,
  val proposedTakeProfit: Double? = null,
  val netRewardRiskRatio: Double? = null,
  val expectedNetProfitUsdt: Double? = null,
  val spreadPct: Double? = null,
  val atrPct: Double? = null,
  val followUpPrice: Double? = null,
  val hypotheticalNetOutcomeUsdt: Double? = null,
  val recordedAtMs: Long = 0L,
  val followedUpAtMs: Long? = null
)

@JsonClass(generateAdapter = true)
data class PoBaselineComparisonDto(
  val startingCapitalBaseUsdt: Double = 4.5,
  val strategyEndingEquityUsdt: Double = 4.5,
  val noTradeBaselineEquityUsdt: Double = 4.5,
  val strategyRealizedNetPnlUsdt: Double = 0.0,
  val noTradeBaselinePnlUsdt: Double = 0.0,
  val netAlphaUsdt: Double = 0.0,
  val netAlphaPct: Double = 0.0,
  val totalTrades: Int = 0,
  val winningTrades: Int = 0,
  val losingTrades: Int = 0,
  val winRatePct: Double = 0.0,
  val totalFeesPaidUsdt: Double = 0.0,
  val totalSlippagePaidUsdt: Double = 0.0,
  val feeDragPctOfGrossWins: Double = 0.0,
  val profitFactor: Double = 0.0,
  val expectancyNetUsdt: Double = 0.0,
  val maxDrawdownUsdt: Double = 0.0,
  val riskAdjustedRatio: Double = 0.0,
  val verdict: String = "CAPITAL_PRESERVED_FLAT",
  val summary: String = "No realized trades yet — matching cash baseline."
)

@JsonClass(generateAdapter = true)
data class PoDailyStatusDto(
  val utcDay: String = "",
  val todayRealizedNetPnlUsdt: Double = 0.0,
  val todayEntriesCount: Int = 0,
  val softTargetMinUsdt: Double = 0.10,
  val softTargetMaxUsdt: Double = 0.20,
  val activeStopThresholdUsdt: Double = 0.10,
  val softTargetReached: Boolean = false,
  val mustTradeToHitTarget: Boolean = false,
  val newEntriesAllowed: Boolean = true,
  val blockedReason: String? = null,
  val remainingCooldownSeconds: Int = 0,
  val progressPctToSoftTarget: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class PoStateDto(
  val config: PoConfigDto = PoConfigDto(),
  val startingCapitalBaseUsdt: Double = 4.5,
  val closedTrades: List<PoTradeRecordDto> = emptyList(),
  val rejectedOpportunities: List<PoOpportunityLogItemDto> = emptyList(),
  val missedOpportunities: List<PoOpportunityLogItemDto> = emptyList(),
  val lastEvaluation: PoEvaluationDto? = null,
  val lastTrailingEvaluation: PoTrailingDto? = null,
  val capital: PoCapitalSnapshotDto = PoCapitalSnapshotDto(),
  val daily: PoDailyStatusDto = PoDailyStatusDto(),
  val baseline: PoBaselineComparisonDto = PoBaselineComparisonDto(),
  val lastUpdatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class PoEvaluateRequest(
  val symbol: String,
  val unrealizedPnlIgnoredUsdt: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class PoTrailingRequest(
  val symbol: String,
  val entryPrice: Double,
  val peakPrice: Double,
  val currentStopLoss: Double,
  val initialStopLoss: Double,
  val quantity: Double,
  val currentPrice: Double? = null,
  val atr14: Double? = null
)

@JsonClass(generateAdapter = true)
data class PoRecordTradeRequest(
  val symbol: String,
  val entryPrice: Double,
  val exitPrice: Double,
  val quantity: Double,
  val expectedNetProfitUsdt: Double? = null,
  val exitReason: String = "MANUAL_OR_OCO",
  val trailingUsed: Boolean = false
)

@JsonClass(generateAdapter = true)
data class PoUpdateConfigRequest(
  val startingCapitalBaseUsdt: Double? = null,
  val capitalReservePct: Double? = null,
  val baseRiskPct: Double? = null,
  val minNetRewardRisk: Double? = null,
  val dailyTargetMinUsdt: Double? = null,
  val dailyTargetMaxUsdt: Double? = null,
  val stopAfterSoftTargetReached: Boolean? = null,
  val stopAtTargetBand: String? = null,
  val maxEntriesPerDay: Int? = null,
  val maxSpreadPct: Double? = null,
  val maxAtrPct: Double? = null,
  val trailingActivateAtR: Double? = null,
  val trailingAtrMultiplier: Double? = null,
  val trailingMinLockNetUsdt: Double? = null,
  val cooldownAfterLossMinutes: Int? = null
)

data class ProfitOptimizationUiState(
  val isLoading: Boolean = false,
  val isEvaluating: Boolean = false,
  val isCheckingTrailing: Boolean = false,
  val isUpdatingFollowUps: Boolean = false,
  val isSavingConfig: Boolean = false,
  val state: PoStateDto = PoStateDto(),
  val bannerMessage: String? = null,
  val errorMessage: String? = null
)
