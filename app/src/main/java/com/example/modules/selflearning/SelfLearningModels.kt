package com.example.modules.selflearning

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class SlImmutableRiskLimitsDto(
  val riskLimitsLockedFromAi: Boolean = true,
  val arbitraryCodeExecutionAllowed: Boolean = false,
  val autoDeployUntestedAllowed: Boolean = false,
  val maxRiskPerTradePct: Double = 0.02,
  val maxDailyLossPct: Double = 0.02,
  val maxOpenPositions: Int = 1,
  val noLeverageOnly: Boolean = true
)

@JsonClass(generateAdapter = true)
data class SlStrategyParamsDto(
  val rsiEntryMin: Double = 36.0,
  val rsiEntryMax: Double = 66.0,
  val maxSpreadPct: Double = 0.20,
  val maxAtrPct: Double = 3.5,
  val minVolumeSurgeRatio: Double = 0.9,
  val atrStopMult: Double = 1.6,
  val atrTargetMult: Double = 3.2,
  val minNetRewardRisk: Double = 1.5,
  val requireHtfBullish: Boolean = true
)

@JsonClass(generateAdapter = true)
data class SlStrategyVersionDto(
  val versionId: String = "v1.0.0",
  val label: String = "",
  val description: String = "",
  val params: SlStrategyParamsDto = SlStrategyParamsDto(),
  val status: String = "PRODUCTION",
  val createdBy: String = "SYSTEM_SEED",
  val createdAtMs: Long = 0L,
  val lastValidatedAtMs: Long? = null,
  val oosVerdict: String? = null,
  val oosNetPnlUsdt: Double? = null,
  val oosProfitFactor: Double? = null,
  val oosTradeCount: Int? = null,
  val promotedAtMs: Long? = null
)

@JsonClass(generateAdapter = true)
data class SlTradeMarketSnapshotDto(
  val htfBias: String = "NEUTRAL",
  val ema9: Double = 0.0,
  val ema21: Double = 0.0,
  val ema50: Double = 0.0,
  val rsi14: Double = 50.0,
  val macdHistogram: Double = 0.0,
  val atrPct: Double = 1.2,
  val spreadPct: Double = 0.06,
  val volumeSurgeRatio: Double = 1.0,
  val volatilityRegime: String = "NORMAL",
  val setupType: String = "PULLBACK",
  val pullbackConfirmed: Boolean = true,
  val peakUnrealizedPct: Double = 0.0,
  val trailingActivated: Boolean = false
)

@JsonClass(generateAdapter = true)
data class SlTradeJournalRecordDto(
  val id: String = "",
  val symbol: String = "",
  val strategyVersionId: String = "",
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val totalCostsUsdt: Double = 0.0,
  val realizedGrossPnlUsdt: Double = 0.0,
  val realizedNetPnlUsdt: Double = 0.0,
  val rMultipleNet: Double = 0.0,
  val isWinner: Boolean = false,
  val exitReason: String = "",
  val holdMinutes: Int = 0,
  val snapshot: SlTradeMarketSnapshotDto = SlTradeMarketSnapshotDto(),
  val mistakeFlags: List<String> = emptyList(),
  val closedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class SlPerformanceMetricsDto(
  val totalTrades: Int = 0,
  val winningTrades: Int = 0,
  val losingTrades: Int = 0,
  val winRatePct: Double = 0.0,
  val grossProfitUsdt: Double = 0.0,
  val grossLossUsdt: Double = 0.0,
  val totalCostsUsdt: Double = 0.0,
  val netPnlUsdt: Double = 0.0,
  val netReturnPct: Double = 0.0,
  val profitFactor: Double = 0.0,
  val expectancyNetUsdt: Double = 0.0,
  val avgWinNetUsdt: Double = 0.0,
  val avgLossNetUsdt: Double = 0.0,
  val avgRMultiple: Double = 0.0,
  val maxDrawdownUsdt: Double = 0.0,
  val maxDrawdownPct: Double = 0.0,
  val returnToDrawdownRatio: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class SlMistakeSummaryItemDto(
  val code: String = "",
  val count: Int = 0,
  val lossCount: Int = 0,
  val netPnlDragUsdt: Double = 0.0,
  val guidance: String = ""
)

@JsonClass(generateAdapter = true)
data class SlSegmentPerformanceDto(
  val segmentKey: String = "",
  val segmentType: String = "",
  val totalTrades: Int = 0,
  val winRatePct: Double = 0.0,
  val expectancyNetUsdt: Double = 0.0,
  val netPnlUsdt: Double = 0.0,
  val underperforming: Boolean = false
)

@JsonClass(generateAdapter = true)
data class SlWinLossComparisonDto(
  val winnersAvgRsi: Double = 0.0,
  val losersAvgRsi: Double = 0.0,
  val winnersAvgAtrPct: Double = 0.0,
  val losersAvgAtrPct: Double = 0.0,
  val winnersAvgSpreadPct: Double = 0.0,
  val losersAvgSpreadPct: Double = 0.0,
  val winnersAvgVolumeSurge: Double = 0.0,
  val losersAvgVolumeSurge: Double = 0.0,
  val winnersAvgHoldMin: Double = 0.0,
  val losersAvgHoldMin: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class SlEvaluationReportDto(
  val id: String = "",
  val symbol: String = "",
  val candidateVersionId: String = "",
  val productionVersionId: String = "",
  val barsAnalyzed: Int = 0,
  val folds: Int = 0,
  val feeRatePerSide: Double = 0.001,
  val spreadPctApplied: Double = 0.08,
  val slippageRatePerSide: Double = 0.0005,
  val candidateInSample: SlPerformanceMetricsDto = SlPerformanceMetricsDto(),
  val candidateOutOfSample: SlPerformanceMetricsDto = SlPerformanceMetricsDto(),
  val productionOutOfSample: SlPerformanceMetricsDto = SlPerformanceMetricsDto(),
  val deltaOosNetPnlUsdt: Double = 0.0,
  val deltaOosProfitFactor: Double = 0.0,
  val deltaOosExpectancyUsdt: Double = 0.0,
  val deltaOosMaxDrawdownUsdt: Double = 0.0,
  val overfittingGapPct: Double = 0.0,
  val overfittingRisk: String = "LOW",
  val estimatedPValue: Double = 1.0,
  val minStatisticalEvidenceMet: Boolean = false,
  val statisticalEvidenceReasons: List<String> = emptyList(),
  val verdict: String = "INSUFFICIENT_EVIDENCE",
  val evaluatedAtMs: Long = 0L,
  val whatImproved: List<String> = emptyList(),
  val whatDeteriorated: List<String> = emptyList(),
  val whySummary: String = "",
  val recommendedAction: String = ""
)

@JsonClass(generateAdapter = true)
data class SlPromotionEventDto(
  val id: String = "",
  val action: String = "",
  val fromVersionId: String = "",
  val toVersionId: String = "",
  val reason: String = "",
  val timestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class SlLearningReportDto(
  val generatedAtMs: Long = 0L,
  val overall: SlPerformanceMetricsDto = SlPerformanceMetricsDto(),
  val winLoss: SlWinLossComparisonDto = SlWinLossComparisonDto(),
  val recurringMistakes: List<SlMistakeSummaryItemDto> = emptyList(),
  val underperformingSegments: List<SlSegmentPerformanceDto> = emptyList(),
  val allSegments: List<SlSegmentPerformanceDto> = emptyList(),
  val whatImproved: List<String> = emptyList(),
  val whatDeteriorated: List<String> = emptyList(),
  val whyExplanation: String = "",
  val sampleAdequate: Boolean = false,
  val riskLimitsLocked: SlImmutableRiskLimitsDto = SlImmutableRiskLimitsDto()
)

@JsonClass(generateAdapter = true)
data class SlStateDto(
  val startingCapitalUsdt: Double = 4.5,
  val productionVersionId: String = "v1.0.0",
  val versions: List<SlStrategyVersionDto> = emptyList(),
  val tradeJournal: List<SlTradeJournalRecordDto> = emptyList(),
  val evaluations: List<SlEvaluationReportDto> = emptyList(),
  val promotionHistory: List<SlPromotionEventDto> = emptyList(),
  val lastLearningReport: SlLearningReportDto? = null,
  val immutableRiskLimits: SlImmutableRiskLimitsDto = SlImmutableRiskLimitsDto(),
  val lastUpdatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class SlCreateVersionRequest(
  val label: String,
  val description: String = "",
  val params: Map<String, Double>,
  val createdBy: String = "USER_MANUAL"
)

@JsonClass(generateAdapter = true)
data class SlEvaluateRequest(
  val symbol: String,
  val candidateVersionId: String,
  val folds: Int = 3,
  val spreadPctApplied: Double = 0.08,
  val feeRatePerSide: Double = 0.001,
  val slippageRatePerSide: Double = 0.0005
)

@JsonClass(generateAdapter = true)
data class SlVersionActionRequest(
  val versionId: String
)

data class SelfLearningUiState(
  val isLoading: Boolean = false,
  val isGeneratingReport: Boolean = false,
  val isEvaluating: Boolean = false,
  val isMutatingVersion: Boolean = false,
  val state: SlStateDto = SlStateDto(),
  val bannerMessage: String? = null,
  val errorMessage: String? = null
)
