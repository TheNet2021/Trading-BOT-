package com.example.modules.marketintelligence

data class MiConfigDto(
  val maxPairsToScan: Int = 12,
  val minQuoteVolume24h: Double = 5_000_000.0,
  val maxSpreadPct: Double = 0.25,
  val maxAbsChange24hPct: Double = 35.0,
  val minNetRewardRisk: Double = 1.5,
  val minConfidencePct: Double = 58.0,
  val requireStrictBothHtf: Boolean = true,
  val referenceNotionalUsdt: Double = 25.0,
  val makerFeeRate: Double = 0.001,
  val takerFeeRate: Double = 0.001,
  val slippageRatePerSide: Double = 0.0005,
  val dedupWindowMinutes: Int = 60,
  val symbolAllowlist: List<String> = emptyList(),
  val updatedAtMs: Long = 0L
)

data class MiTimeframeMetricsDto(
  val timeframe: String = "",
  val closedBarsCount: Int = 0,
  val droppedIncompleteCount: Int = 0,
  val latestClosedOpenTimeMs: Long = 0L,
  val latestClosedCloseTimeMs: Long = 0L,
  val dataAgeMs: Long = 0L,
  val isStale: Boolean = false,
  val lastClose: Double = 0.0,
  val ema9: Double = 0.0,
  val ema21: Double = 0.0,
  val ema50: Double = 0.0,
  val emaAlignment: String = "MIXED",
  val rsi14: Double = 50.0,
  val macdLine: Double = 0.0,
  val macdSignal: Double = 0.0,
  val macdHistogram: Double = 0.0,
  val atr14: Double = 0.0,
  val atrPct: Double = 0.0,
  val atrSpikeRatio: Double = 1.0,
  val adx14: Double = 0.0,
  val volumeSurgeRatio: Double = 1.0,
  val priorSupport: Double = 0.0,
  val priorResistance: Double = 0.0,
  val trendBias: String = "NEUTRAL",
  val breakoutSignal: String = "NONE"
)

data class MiConfidenceFactorDto(
  val name: String = "",
  val score: Double = 0.0,
  val maxScore: Double = 0.0,
  val detail: String = ""
)

data class MiTradeStructureDto(
  val entryZoneLow: Double = 0.0,
  val entryZoneHigh: Double = 0.0,
  val referenceEntryPrice: Double = 0.0,
  val invalidationLevel: Double = 0.0,
  val proposedStopLoss: Double = 0.0,
  val proposedTakeProfit: Double = 0.0,
  val referenceNotionalUsdt: Double = 0.0,
  val estimatedEntryFeeUsdt: Double = 0.0,
  val estimatedExitFeeUsdt: Double = 0.0,
  val estimatedSpreadCostUsdt: Double = 0.0,
  val estimatedSlippageCostUsdt: Double = 0.0,
  val totalEstimatedCostUsdt: Double = 0.0,
  val expectedGrossPnlUsdt: Double = 0.0,
  val expectedNetPnlUsdt: Double = 0.0,
  val expectedMaxLossUsdt: Double = 0.0,
  val grossRewardRiskRatio: Double = 0.0,
  val netRewardRiskRatio: Double = 0.0
)

data class MiCandidateOpportunityDto(
  val id: String = "",
  val signalFingerprint: String = "",
  val rank: Int = 0,
  val symbol: String = "",
  val baseAsset: String = "",
  val direction: String = "AVOID",
  val setupType: String = "RANGE_BOUND",
  val eligible: Boolean = false,
  val isDuplicate: Boolean = false,
  val htfConfirmed: Boolean = false,
  val htf4hBias: String = "NEUTRAL",
  val htf1hBias: String = "NEUTRAL",
  val quoteVolume24h: Double = 0.0,
  val change24hPct: Double = 0.0,
  val bidPrice: Double = 0.0,
  val askPrice: Double = 0.0,
  val spreadPct: Double = 0.0,
  val rawEvidenceScore: Double = 0.0,
  val calibratedConfidencePct: Double = 0.0,
  val compositeRankScore: Double = 0.0,
  val confidenceFactors: List<MiConfidenceFactorDto> = emptyList(),
  val anomalies: List<String> = emptyList(),
  val tradePlan: MiTradeStructureDto = MiTradeStructureDto(),
  val timeframes: List<MiTimeframeMetricsDto> = emptyList(),
  val rejectionReasons: List<String> = emptyList(),
  val analyzedAtMs: Long = 0L,
  val dataFreshnessMs: Long = 0L,
  val riskHandoffStatus: String = "NOT_SUBMITTED",
  val riskHandoffReason: String? = null
)

data class MiCalibrationBucketDto(
  val rangeLabel: String = "",
  val predictedMeanPct: Double = 0.0,
  val empiricalHitRatePct: Double = 0.0,
  val sampleCount: Int = 0,
  val avgNetR: Double = 0.0
)

data class MiCalibrationReportDto(
  val symbol: String = "BTCUSDT",
  val timeframe: String = "15m",
  val barsEvaluated: Int = 0,
  val totalSignals: Int = 0,
  val wins: Int = 0,
  val losses: Int = 0,
  val unresolved: Int = 0,
  val overallHitRatePct: Double = 0.0,
  val brierScore: Double = 0.0,
  val expectedCalibrationErrorPct: Double = 0.0,
  val profitFactor: Double = 0.0,
  val isCalibrated: Boolean = false,
  val buckets: List<MiCalibrationBucketDto> = emptyList(),
  val evaluatedAtMs: Long = 0L,
  val note: String = ""
)

data class MiRiskHandoffRecordDto(
  val id: String = "",
  val candidateId: String = "",
  val signalFingerprint: String = "",
  val symbol: String = "",
  val approved: Boolean = false,
  val reason: String = "",
  val computedQuantity: Double = 0.0,
  val computedNotionalUsdt: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val netRewardRisk: Double = 0.0,
  val forwardedTo: String = "RISK_ENGINE_ONLY_NO_ORDER_EXECUTED",
  val submittedAtMs: Long = 0L
)

data class MiScanReportDto(
  val scanId: String = "",
  val scannedAtMs: Long = 0L,
  val universeTotal: Int = 0,
  val filteredByLiquidityOrStatus: Int = 0,
  val deepAnalyzedCount: Int = 0,
  val eligibleCount: Int = 0,
  val duplicateCount: Int = 0,
  val rejectedCount: Int = 0,
  val bestCandidateId: String? = null,
  val bestCandidateSymbol: String? = null,
  val summary: String = "",
  val candidates: List<MiCandidateOpportunityDto> = emptyList(),
  val rejected: List<MiCandidateOpportunityDto> = emptyList(),
  val scannerExecutesOrders: Boolean = false
)

data class MiStateDto(
  val config: MiConfigDto = MiConfigDto(),
  val lastScan: MiScanReportDto? = null,
  val riskHandoffs: List<MiRiskHandoffRecordDto> = emptyList(),
  val lastCalibration: MiCalibrationReportDto? = null,
  val totalScans: Int = 0,
  val lastUpdatedAtMs: Long = 0L
)

data class MiSubmitRiskRequest(
  val candidateId: String
)

data class MiSubmitRiskResponse(
  val handoff: MiRiskHandoffRecordDto,
  val state: MiStateDto
)

data class MiCalibrationRequest(
  val symbol: String = "BTCUSDT",
  val timeframe: String = "15m"
)

data class MiUpdateConfigRequest(
  val maxPairsToScan: Int? = null,
  val minQuoteVolume24h: Double? = null,
  val maxSpreadPct: Double? = null,
  val maxAbsChange24hPct: Double? = null,
  val minNetRewardRisk: Double? = null,
  val minConfidencePct: Double? = null,
  val requireStrictBothHtf: Boolean? = null,
  val referenceNotionalUsdt: Double? = null,
  val dedupWindowMinutes: Int? = null,
  val symbolAllowlist: List<String>? = null
)

data class MarketIntelligenceUiState(
  val state: MiStateDto = MiStateDto(),
  val isLoading: Boolean = false,
  val isScanning: Boolean = false,
  val isCalibrating: Boolean = false,
  val submittingCandidateId: String? = null,
  val bannerMessage: String? = null,
  val errorMessage: String? = null
)
