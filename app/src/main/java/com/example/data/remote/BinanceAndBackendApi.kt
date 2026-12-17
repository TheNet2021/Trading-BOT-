package com.example.data.remote

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Query
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class BinanceTicker24hDto(
  val symbol: String = "",
  val lastPrice: String = "0",
  val priceChangePercent: String = "0",
  val quoteVolume: String = "0",
  val highPrice: String = "0",
  val lowPrice: String = "0"
)

@JsonClass(generateAdapter = true)
data class BinanceOrderBookDto(
  val lastUpdateId: Long = 0L,
  val bids: List<List<String>> = emptyList(),
  val asks: List<List<String>> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BinancePublicTradeDto(
  val id: Long = 0L,
  val price: String = "0",
  val qty: String = "0",
  val time: Long = 0L,
  val isBuyerMaker: Boolean = false
)

@JsonClass(generateAdapter = true)
data class BinanceFundingRateDto(
  val symbol: String = "",
  val markPrice: String = "0",
  val indexPrice: String = "0",
  val lastFundingRate: String = "0",
  val nextFundingTime: Long = 0L
)

@JsonClass(generateAdapter = true)
data class BinanceBalanceDto(
  val asset: String = "",
  val free: Double = 0.0,
  val locked: Double = 0.0,
  val walletBalance: Double = 0.0,
  val marginBalance: Double = 0.0,
  val unrealizedProfit: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class BinanceRestrictionsDto(
  val spotEnabled: Boolean = false,
  val futuresEnabled: Boolean = false,
  val withdrawalsDisabled: Boolean = true,
  val permissions: List<String> = emptyList(),
  val futuresRestrictionReason: String? = null
)

@JsonClass(generateAdapter = true)
data class BinanceExchangeFilterDto(
  val filterType: String = "",
  val stepSize: String? = null,
  val minQty: String? = null,
  val maxQty: String? = null,
  val tickSize: String? = null,
  val notional: String? = null,
  val minNotional: String? = null
)

@JsonClass(generateAdapter = true)
data class BinanceExchangeSymbolDto(
  val symbol: String = "",
  val status: String = "",
  val contractType: String = "",
  val baseAsset: String = "",
  val quoteAsset: String = "",
  val filters: List<BinanceExchangeFilterDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BinanceExchangeInfoDto(
  val serverTime: Long = 0L,
  val symbols: List<BinanceExchangeSymbolDto> = emptyList()
)

interface PublicBinanceFuturesApi {
  @GET("fapi/v1/exchangeInfo")
  suspend fun getExchangeInfo(): BinanceExchangeInfoDto

  @GET("fapi/v1/ticker/24hr")
  suspend fun getAllTickers24h(): List<BinanceTicker24hDto>

  @GET("fapi/v1/klines")
  suspend fun getKlines(
    @Query("symbol") symbol: String,
    @Query("interval") interval: String = "1h",
    @Query("limit") limit: Int = 90
  ): List<List<Any>>

  @GET("fapi/v1/depth")
  suspend fun getOrderBook(
    @Query("symbol") symbol: String,
    @Query("limit") limit: Int = 20
  ): BinanceOrderBookDto

  @GET("fapi/v1/trades")
  suspend fun getRecentTrades(
    @Query("symbol") symbol: String,
    @Query("limit") limit: Int = 30
  ): List<BinancePublicTradeDto>

  @GET("fapi/v1/premiumIndex")
  suspend fun getPremiumIndex(): List<BinanceFundingRateDto>
}

@JsonClass(generateAdapter = true)
data class AiProvidersConfiguredDto(
  val groq: Boolean = false,
  val openrouter: Boolean = false,
  val sambaNova: Boolean = false,
  val gemini: Boolean = false
)

@JsonClass(generateAdapter = true)
data class AiTokenUsageDto(
  val promptTokens: Int = 0,
  val completionTokens: Int = 0,
  val totalTokens: Int = 0
)

@JsonClass(generateAdapter = true)
data class AiAttemptLogDto(
  val provider: String = "",
  val model: String = "",
  val resolvedModel: String = "",
  val ok: Boolean = false,
  val httpStatus: Int = 0,
  val latencyMs: Long = 0L,
  val promptTokens: Int = 0,
  val completionTokens: Int = 0,
  val totalTokens: Int = 0,
  val rateLimited: Boolean = false,
  val cooldownAppliedMs: Long = 0L,
  val remainingRequests: Int? = null,
  val remainingTokens: Int? = null,
  val error: String = "",
  val timestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AiProviderStatsDto(
  val provider: String = "",
  val displayName: String = "",
  val defaultModel: String = "",
  val configured: Boolean = false,
  val requestsTotal: Int = 0,
  val successTotal: Int = 0,
  val failureTotal: Int = 0,
  val promptTokens: Int = 0,
  val completionTokens: Int = 0,
  val totalTokens: Int = 0,
  val lastLatencyMs: Long = 0L,
  val lastHttpStatus: Int = 0,
  val lastResolvedModel: String = "",
  val cooldownUntilMs: Long = 0L,
  val remainingRequests: Int? = null,
  val remainingTokens: Int? = null,
  val lastError: String = "",
  val lastSuccessAtMs: Long = 0L,
  val lastAttemptAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AiTelemetryResponse(
  val userId: String = "",
  val providers: Map<String, AiProviderStatsDto> = emptyMap(),
  val recentAttempts: List<AiAttemptLogDto> = emptyList(),
  val updatedAtMs: Long = 0L,
  val aiGatewayOk: Boolean? = null,
  val aiGatewayStatus: String? = null,
  val aiActiveProvider: String? = null,
  val aiActiveModel: String? = null,
  val aiSwitchReason: String? = null,
  val aiProvidersConfiguredCount: Int? = null,
  val aiProvidersReachableCount: Int? = null,
  val aiProvidersHealthyCount: Int? = null
)

@JsonClass(generateAdapter = true)
data class AiProviderTestResultDto(
  val provider: String = "",
  val displayName: String = "",
  val configured: Boolean = false,
  val ok: Boolean = false,
  val status: String = "UNCONFIGURED",
  val modelRequested: String = "",
  val resolvedModel: String = "",
  val httpStatus: Int = 0,
  val latencyMs: Long = 0L,
  val tokenUsage: AiTokenUsageDto = AiTokenUsageDto(),
  val remainingRequests: Int? = null,
  val remainingTokens: Int? = null,
  val cooldownUntilMs: Long = 0L,
  val message: String = "",
  val error: String = ""
)

@JsonClass(generateAdapter = true)
data class TestAiProvidersRequest(
  val provider: String? = null,
  val modelId: String? = null,
  val models: Map<String, String>? = null
)

@JsonClass(generateAdapter = true)
data class AiProvidersTestResponse(
  val results: List<AiProviderTestResultDto> = emptyList(),
  val anyOk: Boolean = false,
  val passedCount: Int = 0,
  val configuredCount: Int = 0,
  val telemetry: AiTelemetryResponse? = null,
  val testedAtMs: Long = 0L,
  val aiGatewayOk: Boolean? = null,
  val aiGatewayStatus: String? = null,
  val aiActiveProvider: String? = null,
  val aiActiveModel: String? = null,
  val aiSwitchReason: String? = null,
  val aiProvidersConfiguredCount: Int? = null,
  val aiProvidersReachableCount: Int? = null,
  val aiProvidersHealthyCount: Int? = null
)

@JsonClass(generateAdapter = true)
data class BackendHealthDto(
  val status: String = "",
  val service: String = "",
  val market: String = "FUTURES",
  val runtime: String = "",
  val colo: String = "",
  val model: String = "",
  val defaultAiProvider: String = "AUTO",
  val aiProvidersConfigured: AiProvidersConfiguredDto? = null,
  val kvBound: Boolean = false,
  val binanceSecretsConfigured: Boolean = false,
  val geminiConfigured: Boolean = false,
  val workerTokenConfigured: Boolean = false,
  val appCheckEnforced: Boolean = false,
  val serverTimestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class BinanceDiagnosticHostDto(
  val host: String = "",
  val ok: Boolean = false,
  val httpStatus: Int = 0,
  val geoRestricted451: Boolean = false,
  val latencyMs: Long = 0L,
  val detail: String = ""
)

@JsonClass(generateAdapter = true)
data class DiagnosticCheckDto(
  val key: String = "",
  val label: String = "",
  val ok: Boolean = false,
  val status: String = "FAIL",
  val component: String = "",
  val httpStatus: Int = 0,
  val binanceCode: Int? = null,
  val message: String = "",
  val recommendedAction: String = ""
)

@JsonClass(generateAdapter = true)
data class BinanceDiagnosticsResponse(
  val environment: String = "",
  val market: String = "FUTURES",
  val cloudflareColo: String = "",
  val cloudflareCountry: String = "",
  val tradingReachable: Boolean = false,
  val geoRestrictedDetected: Boolean = false,
  val geminiLatencyMs: Long? = null,
  val geminiModel: String? = null,
  val aiProvidersConfigured: AiProvidersConfiguredDto? = null,
  val aiGatewayMode: String = "AUTO",
  val aiGatewayFailoverEnabled: Boolean = true,
  val aiGatewayOk: Boolean? = null,
  val aiGatewayStatus: String? = null,
  val aiActiveProvider: String? = null,
  val aiActiveModel: String? = null,
  val aiSwitchReason: String? = null,
  val aiProvidersConfiguredCount: Int? = null,
  val aiProvidersReachableCount: Int? = null,
  val aiProvidersHealthyCount: Int? = null,
  val aiTelemetry: AiTelemetryResponse? = null,
  val lastCycleSummary: String? = null,
  val overallReady: Boolean = false,
  val summary: String = "",
  val checks: List<DiagnosticCheckDto> = emptyList(),
  val hosts: List<BinanceDiagnosticHostDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BinanceStatusResponse(
  val connected: Boolean = false,
  val environment: String = "",
  val maskedApiKey: String = "",
  val spotPermissionVerified: Boolean = false,
  val futuresPermissionVerified: Boolean = false,
  val withdrawalsDisabledVerified: Boolean = true,
  val walletBalanceUsdt: Double = 0.0,
  val availableMarginUsdt: Double = 0.0,
  val storageBackend: String = "",
  val lastSyncMessage: String = ""
)

@JsonClass(generateAdapter = true)
data class BinanceSpotOrderRequest(
  val symbol: String,
  val side: String,
  val type: String,
  val notionalUsdt: Double? = null,
  val quantity: Double? = null,
  val price: Double? = null,
  val stopPrice: Double? = null,
  val stopLoss: Double? = null,
  val takeProfit: Double? = null,
  val marketCategory: String = "FUTURES",
  val leverage: Int? = 5,
  val noLeverageMode: Boolean = false,
  val marginType: String? = "ISOLATED",
  val reduceOnly: Boolean = false,
  val origin: String? = null,
  val emergencyCloseOnSlFailure: Boolean = false
)

@JsonClass(generateAdapter = true)
data class BinanceFuturesAssetDto(
  val asset: String = "",
  val walletBalance: Double = 0.0,
  val unrealizedProfit: Double = 0.0,
  val marginBalance: Double = 0.0,
  val availableBalance: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class BinanceFuturesPositionDto(
  val symbol: String = "",
  val positionSide: String = "LONG",
  val positionAmt: Double = 0.0,
  val entryPrice: Double = 0.0,
  val markPrice: Double = 0.0,
  val liquidationPrice: Double = 0.0,
  val unrealizedProfit: Double = 0.0,
  val roePct: Double = 0.0,
  val leverage: Int = 5,
  val marginType: String = "ISOLATED",
  val isolatedMargin: Double = 0.0,
  val maintMargin: Double = 0.0,
  val notional: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class BinanceFuturesAccountResponse(
  val environment: String = "",
  val canTrade: Boolean = false,
  val totalWalletBalance: Double = 0.0,
  val totalMarginBalance: Double = 0.0,
  val availableBalance: Double = 0.0,
  val totalUnrealizedProfit: Double = 0.0,
  val assets: List<BinanceFuturesAssetDto> = emptyList(),
  val positions: List<BinanceFuturesPositionDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class SetFuturesLeverageRequest(
  val symbol: String,
  val leverage: Int,
  val marginType: String = "ISOLATED",
  val noLeverageMode: Boolean = false
)

@JsonClass(generateAdapter = true)
data class SetFuturesLeverageResponse(
  val symbol: String = "",
  val leverage: Int = 5,
  val marginType: String = "ISOLATED"
)

@JsonClass(generateAdapter = true)
data class PlacedBinanceOrderDto(
  val symbol: String = "",
  val orderId: String = "",
  val status: String = "",
  val type: String = "",
  val side: String = "",
  val positionSide: String = "BOTH",
  val effectiveMarginType: String = "ISOLATED",
  val dualSidePosition: Boolean = false,
  val positionConfirmed: Boolean = false,
  val stopLossVerified: Boolean = false,
  val takeProfitVerified: Boolean = false,
  val price: Double = 0.0,
  val origQty: Double = 0.0,
  val executedQty: Double = 0.0,
  val cummulativeQuoteQty: Double = 0.0,
  val avgFillPrice: Double = 0.0,
  val commissionTotal: Double = 0.0,
  val stopLossOrderId: String? = null,
  val takeProfitOrderId: String? = null,
  val stopLossStatus: String? = null,
  val takeProfitStatus: String? = null,
  val emergencyClosed: Boolean = false,
  val emergencyCloseOrderId: String? = null,
  val emergencyClosePrice: Double? = null,
  val emergencyReason: String? = null,
  val bracketWarning: String? = null
)

@JsonClass(generateAdapter = true)
data class PlaceBinanceOrderResponse(
  val environment: String = "",
  val marketCategory: String = "FUTURES",
  val order: PlacedBinanceOrderDto = PlacedBinanceOrderDto()
)

@JsonClass(generateAdapter = true)
data class BinanceOpenOrderDto(
  val symbol: String = "",
  val orderId: String = "",
  val side: String = "",
  val positionSide: String? = null,
  val type: String = "",
  val status: String = "",
  val price: Double = 0.0,
  val stopPrice: Double = 0.0,
  val origQty: Double = 0.0,
  val executedQty: Double = 0.0,
  val avgPrice: Double = 0.0,
  val reduceOnly: Boolean = false,
  val closePosition: Boolean = false,
  val time: Long = 0L,
  val updateTime: Long = 0L
)

@JsonClass(generateAdapter = true)
data class BinanceOpenOrdersResponse(
  val environment: String = "",
  val market: String = "FUTURES",
  val orders: List<BinanceOpenOrderDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class CancelBinanceOrderResponse(
  val symbol: String = "",
  val orderId: String = "",
  val status: String = ""
)

@JsonClass(generateAdapter = true)
data class BinanceAccountTradeDto(
  val id: String = "",
  val orderId: String = "",
  val symbol: String = "",
  val price: Double = 0.0,
  val qty: Double = 0.0,
  val quoteQty: Double = 0.0,
  val commission: Double = 0.0,
  val commissionAsset: String = "USDT",
  val isBuyer: Boolean = true,
  val time: Long = 0L
)

@JsonClass(generateAdapter = true)
data class BinanceTradesResponse(
  val environment: String = "",
  val market: String = "FUTURES",
  val symbol: String = "",
  val trades: List<BinanceAccountTradeDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class EngineConfigSyncDto(
  val tradingMode: String = "PAPER",
  val liveModeUnlocked: Boolean = false,
  val allocatedCapitalUsdt: Double = 0.0,
  val futuresLeverage: Int = 5,
  val noLeverageMode: Boolean = false,
  val futuresMarginType: String = "ISOLATED",
  val maxRiskPerTradePct: Double = 1.5,
  val maxDailyLossPct: Double = 5.0,
  val maxOpenPositions: Int = 4,
  val maxExposurePct: Double = 80.0,
  val minRiskRewardRatio: Double = 1.5,
  val minConfidence: Double = 0.7,
  val allowNoTrade: Boolean = true,
  val keepTrackingEnabled: Boolean = true,
  val scanAllMarkets: Boolean = false,
  val scannerCategory: String = "FAV",
  val watchlistPairs: List<String> = emptyList(),
  val strategyRules: List<StrategyRulePromptDto> = emptyList(),
  val preferredProvider: String = "AUTO",
  val preferredModel: String = "",
  val allowProviderFailover: Boolean = true
)

@JsonClass(generateAdapter = true)
data class StartEngineRequest(
  val mode: String = "PAPER",
  val config: EngineConfigSyncDto? = null
)

@JsonClass(generateAdapter = true)
data class StrategyRulePromptDto(
  val name: String,
  val symbol: String,
  val timeframe: String,
  val fastEma: Int,
  val slowEma: Int,
  val rsiBuyMax: Double,
  val requireMacd: Boolean,
  val requireVwap: Boolean
)

@JsonClass(generateAdapter = true)
data class UpdateFuturesProtectionRequest(
  val symbol: String,
  val positionSide: String,
  val stopLoss: Double? = null,
  val takeProfit: Double? = null
)

@JsonClass(generateAdapter = true)
data class UpdatedProtectionDto(
  val symbol: String = "",
  val canceledOrderIds: List<String> = emptyList(),
  val stopLossOrderId: String? = null,
  val takeProfitOrderId: String? = null,
  val stopLoss: Double? = null,
  val takeProfit: Double? = null,
  val stopLossVerified: Boolean = false,
  val takeProfitVerified: Boolean = false,
  val warnings: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class UpdateFuturesProtectionResponse(
  val environment: String = "",
  val marketCategory: String = "FUTURES",
  val protection: UpdatedProtectionDto = UpdatedProtectionDto()
)

@JsonClass(generateAdapter = true)
data class BackendTechnicalSnapshotDto(
  val symbol: String,
  val lastPrice: Double,
  val change24hPct: Double = 0.0,
  val quoteVolume24h: Double = 0.0,
  val rsi14: Double = 50.0,
  val ema9: Double = 0.0,
  val ema21: Double = 0.0,
  val ema50: Double = 0.0,
  val macdLine: Double = 0.0,
  val macdSignal: Double = 0.0,
  val atr14: Double = 0.0,
  val atrPct: Double = 1.0,
  val adx14: Double = 20.0,
  val vwap: Double = 0.0,
  val vwapDistancePct: Double = 0.0,
  val bbPercentB: Double = 0.5,
  val emaAlignment: String = "MIXED",
  val recentSupport: Double = 0.0,
  val recentResistance: Double = 0.0,
  val priorSupport: Double = 0.0,
  val priorResistance: Double = 0.0,
  val breakoutSignal: String = "NONE",
  val breakoutStrength: Double = 0.0,
  val volumeSurgeRatio: Double = 1.0,
  val trendBias: String = "NEUTRAL",
  val htfTrendBias: String = "NEUTRAL",
  val fundingRatePct: Double = 0.0,
  val quantScore: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class SymbolFilterSyncDto(
  val symbol: String,
  val minNotional: Double = 5.0,
  val minQty: Double = 0.0,
  val stepSize: Double = 0.001
)

@JsonClass(generateAdapter = true)
data class SymbolEligibilityDto(
  val symbol: String = "",
  val eligible: Boolean = false,
  val lastPrice: Double = 0.0,
  val quantScore: Double = 0.0,
  val exchangeMinNotionalUsdt: Double = 5.0,
  val effectiveMinNotionalUsdt: Double = 5.0,
  val minQty: Double = 0.0,
  val effectiveLeverage: Int = 5,
  val estimatedStopPct: Double = 0.015,
  val maxSafeStopPct: Double = 0.15,
  val liquidationSafe: Boolean = true,
  val minMarginUsdt: Double = 0.0,
  val estimatedFeesUsdt: Double = 0.0,
  val minMarginPlusFeesUsdt: Double = 0.0,
  val minCapitalForRiskUsdt: Double = 0.0,
  val minCapitalForExposureUsdt: Double = 0.0,
  val minRequiredCapitalUsdt: Double = 0.0,
  val maxAffordableNotionalUsdt: Double = 0.0,
  val capitalShortfallUsdt: Double = 0.0,
  val affordableMinLeverage: Int? = null,
  val rejectionCode: String = "ELIGIBLE",
  val rejectionReason: String = ""
)

@JsonClass(generateAdapter = true)
data class EligibilityReportDto(
  val checkedAtMs: Long = 0L,
  val availableUsdt: Double = 0.0,
  val usedMarginUsdt: Double = 0.0,
  val configuredLeverage: Int = 5,
  val noLeverageMode: Boolean = false,
  val maxRiskPerTradePct: Double = 1.5,
  val maxExposurePct: Double = 80.0,
  val totalChecked: Int = 0,
  val eligibleCount: Int = 0,
  val rejectedCount: Int = 0,
  val lowestMinRequiredCapitalUsdt: Double = 0.0,
  val cheapestEligibleSymbol: String? = null,
  val cheapestOverallSymbol: String? = null,
  val summaryReason: String = "",
  val results: List<SymbolEligibilityDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class EligibilityCheckRequest(
  val symbols: List<String> = emptyList(),
  val openPositionSymbols: List<String> = emptyList(),
  val allocatedCapitalUsdt: Double = 0.0,
  val availableUsdt: Double? = null,
  val maxRiskPerTradePct: Double = 1.5,
  val maxExposurePct: Double = 80.0,
  val tradingMode: String = "PAPER",
  val futuresLeverage: Int = 5,
  val noLeverageMode: Boolean = false,
  val scanAllMarkets: Boolean = false,
  val scannerCategory: String = "FAV",
  val marketSnapshots: List<BackendTechnicalSnapshotDto>? = null,
  val symbolFilters: List<SymbolFilterSyncDto>? = null
)

@JsonClass(generateAdapter = true)
data class AnalyzeMarketsRequest(
  val symbols: List<String> = emptyList(),
  val scanAllMarkets: Boolean = false,
  val scannerCategory: String = "FAV",
  val openPositionSymbols: List<String> = emptyList(),
  val strategyRules: List<StrategyRulePromptDto> = emptyList(),
  val allocatedCapitalUsdt: Double = 0.0,
  val minConfidence: Double = 0.7,
  val maxRiskPerTradePct: Double = 1.5,
  val maxDailyLossPct: Double = 5.0,
  val maxOpenPositions: Long = 4L,
  val maxExposurePct: Double = 80.0,
  val minRiskRewardRatio: Double = 1.5,
  val allowNoTrade: Boolean = true,
  val tradingMode: String = "PAPER",
  val engineRunning: Boolean = false,
  val liveModeUnlocked: Boolean = false,
  val marketCategory: String = "FUTURES",
  val futuresLeverage: Int = 5,
  val noLeverageMode: Boolean = false,
  val marketSnapshots: List<BackendTechnicalSnapshotDto>? = null,
  val scannedMarketsCount: Int? = null,
  val availableUsdt: Double? = null,
  val symbolFilters: List<SymbolFilterSyncDto>? = null,
  val modelId: String = "",
  val preferredProvider: String = "AUTO",
  val allowProviderFailover: Boolean = true
)

@JsonClass(generateAdapter = true)
data class BackendTickerItemDto(
  val symbol: String = "",
  val lastPrice: Double = 0.0,
  val priceChangePercent: Double = 0.0,
  val quoteVolume: Double = 0.0,
  val highPrice: Double = 0.0,
  val lowPrice: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class BackendTickersResponse(
  val market: String = "FUTURES",
  val totalCount: Int = 0,
  val filteredCount: Int = 0,
  val serverTimestampMs: Long = 0L,
  val tickers: List<BackendTickerItemDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BackendCandleDto(
  val openTime: Long = 0L,
  val open: Double = 0.0,
  val high: Double = 0.0,
  val low: Double = 0.0,
  val close: Double = 0.0,
  val volume: Double = 0.0,
  val closeTime: Long = 0L
)

@JsonClass(generateAdapter = true)
data class BackendKlinesResponse(
  val market: String = "FUTURES",
  val symbol: String = "",
  val interval: String = "1h",
  val candles: List<BackendCandleDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BackendOrderBookLevelDto(
  val price: Double = 0.0,
  val qty: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class BackendOrderBookResponse(
  val symbol: String = "",
  val lastUpdateId: Long = 0L,
  val bids: List<BackendOrderBookLevelDto> = emptyList(),
  val asks: List<BackendOrderBookLevelDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BackendPublicTradeItemDto(
  val id: String = "",
  val price: Double = 0.0,
  val qty: Double = 0.0,
  val time: Long = 0L,
  val isBuyerMaker: Boolean = false
)

@JsonClass(generateAdapter = true)
data class BackendRecentTradesResponse(
  val symbol: String = "",
  val trades: List<BackendPublicTradeItemDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class BackendFundingRateItemDto(
  val symbol: String = "",
  val markPrice: Double = 0.0,
  val indexPrice: Double = 0.0,
  val lastFundingRate: Double = 0.0,
  val fundingRatePct: Double = 0.0,
  val nextFundingTime: Long = 0L
)

@JsonClass(generateAdapter = true)
data class BackendFundingRatesResponse(
  val market: String = "FUTURES",
  val rates: List<BackendFundingRateItemDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ConnectBinanceRequest(
  val apiKey: String,
  val apiSecret: String,
  val environment: String
)

@JsonClass(generateAdapter = true)
data class ConnectBinanceResponse(
  val connected: Boolean = false,
  val environment: String = "",
  val maskedApiKey: String = "",
  val balances: List<BinanceBalanceDto> = emptyList(),
  val futuresAccount: BinanceFuturesAccountResponse? = null,
  val restrictions: BinanceRestrictionsDto? = null
)

@JsonClass(generateAdapter = true)
data class BinanceBalancesResponse(
  val environment: String = "",
  val canTrade: Boolean = false,
  val balances: List<BinanceBalanceDto> = emptyList(),
  val futuresAccount: BinanceFuturesAccountResponse? = null,
  val restrictions: BinanceRestrictionsDto? = null
)

@JsonClass(generateAdapter = true)
data class StartEngineResponse(
  val started: Boolean = false,
  val message: String = ""
)

@JsonClass(generateAdapter = true)
data class StopEngineResponse(
  val status: String = "",
  val message: String = ""
)

@JsonClass(generateAdapter = true)
data class SelfDiagnosisDto(
  val source: String = "SYSTEM",
  val errorCode: String = "NONE",
  val symbol: String = "",
  val summary: String = "",
  val detail: String = "",
  val actionLabel: String = "",
  val isBlocking: Boolean = false
)

@JsonClass(generateAdapter = true)
data class RankedCandidateDto(
  val rank: Int = 0,
  val symbol: String = "",
  val direction: String = "NO_TRADE",
  val confidence: Double = 0.0,
  val signalScore: Double = 0.0,
  val qualityScore: Double = 0.0,
  val trendScore: Double = 0.0,
  val technicalScore: Double = 0.0,
  val breakoutSrScore: Double = 0.0,
  val riskScore: Double = 0.0,
  val entryPrice: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val riskRewardRatio: Double = 0.0,
  val positionFraction: Double = 0.0,
  val recommendedLeverage: Int = 5,
  val setupType: String = "NONE",
  val source: String = "QUANT",
  val technicalValid: Boolean = false,
  val technicalReason: String = "",
  val strategyPassed: Boolean = false,
  val strategyReason: String = "",
  val executionEligible: Boolean = false,
  val eligibilityReason: String = "",
  val minRequiredCapitalUsdt: Double = 0.0,
  val estimatedNotionalUsdt: Double = 0.0,
  val computedNotionalUsdt: Double = 0.0,
  val computedQuantity: Double = 0.0,
  val minNotional: Double = 5.0,
  val minQty: Double = 0.0,
  val stepSize: Double = 0.001,
  val atrPct: Double = 1.0,
  val adx14: Double = 20.0,
  val rsi14: Double = 50.0,
  val trendBias: String = "NEUTRAL",
  val htfTrendBias: String = "NEUTRAL",
  val fundingRatePct: Double = 0.0,
  val priorSupport: Double = 0.0,
  val priorResistance: Double = 0.0,
  val breakoutSignal: String = "NONE",
  val breakoutStrength: Double = 0.0,
  val riskApproved: Boolean = false,
  val riskReason: String = "",
  val status: String = "REJECTED_TECHNICAL",
  val rejectionReason: String = "",
  val technicalSummary: String = "",
  val reasoning: String = ""
)

@JsonClass(generateAdapter = true)
data class RankedSelectionReportDto(
  val totalMarketsAnalyzed: Int = 0,
  val deepAnalyzedCount: Int = 0,
  val validLongCount: Int = 0,
  val validShortCount: Int = 0,
  val rejectedCount: Int = 0,
  val executionStatus: String = "NO_VALID_CANDIDATE",
  val scannerCategory: String = "FAV",
  val selectedSymbol: String? = null,
  val selectedDirection: String? = null,
  val selectedReason: String = "",
  val diagnosis: SelfDiagnosisDto? = null,
  val candidates: List<RankedCandidateDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class WorkerRuntimeDto(
  val status: String = "STOPPED",
  val activeMode: String = "PAPER",
  val allocatedCapitalUsdt: Double = 0.0,
  val allocatedUsedUsdt: Double = 0.0,
  val dailyPnlUsdt: Double = 0.0,
  val openPositionsCount: Int = 0,
  val openSymbols: List<String> = emptyList(),
  val cycleCount: Long = 0L,
  val lastCycleTimestampMs: Long = 0L,
  val lastActionSummary: String = "",
  val lastEligibilityReport: EligibilityReportDto? = null,
  val lastRankedSelection: RankedSelectionReportDto? = null
)

@JsonClass(generateAdapter = true)
data class UnifiedTradeEventDto(
  val id: String = "",
  val positionKey: String = "",
  val symbol: String = "",
  val eventType: String = "",
  val title: String = "",
  val detail: String = "",
  val price: Double? = null,
  val quantity: Double? = null,
  val orderId: String? = null,
  val createdAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class WorkerTrackedPositionDto(
  val key: String = "",
  val symbol: String = "",
  val positionSide: String = "LONG",
  val leverage: Int = 1,
  val mode: String = "TESTNET",
  val environment: String? = null,
  val origin: String? = null,
  val marginType: String? = null,
  val openedAtMs: Long = 0L,
  val entryPrice: Double = 0.0,
  val lastMarkPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val origQty: Double? = null,
  val executedQty: Double? = null,
  val notionalUsdt: Double = 0.0,
  val initialMarginUsdt: Double = 0.0,
  val maintenanceMarginUsdt: Double? = null,
  val lastUnrealizedPnlUsdt: Double = 0.0,
  val realizedPnlUsdt: Double? = null,
  val entryFeeUsdt: Double? = null,
  val exitFeeUsdt: Double? = null,
  val fundingFeeUsdt: Double? = null,
  val liquidationPrice: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val entryOrderId: String? = null,
  val entryOrderStatus: String? = null,
  val stopLossOrderId: String? = null,
  val takeProfitOrderId: String? = null,
  val stopLossVerified: Boolean = false,
  val takeProfitVerified: Boolean = false,
  val stopLossStatus: String? = null,
  val takeProfitStatus: String? = null,
  val trailingStopEnabled: Boolean? = null,
  val lastAdjustmentAtMs: Long = 0L,
  val lastSyncAtMs: Long? = null,
  val events: List<UnifiedTradeEventDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class WorkerClosedTradeRecordDto(
  val id: String = "",
  val positionKey: String? = null,
  val symbol: String = "",
  val positionSide: String = "LONG",
  val mode: String = "TESTNET",
  val environment: String? = null,
  val origin: String? = null,
  val leverage: Int = 1,
  val quantity: Double = 0.0,
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val grossPnlUsdt: Double = 0.0,
  val feeUsdt: Double = 0.0,
  val entryFeeUsdt: Double? = null,
  val exitFeeUsdt: Double? = null,
  val fundingFeeUsdt: Double? = null,
  val netPnlUsdt: Double = 0.0,
  val roePct: Double = 0.0,
  val durationMs: Long = 0L,
  val closingReason: String = "",
  val closingReasonCode: String? = null,
  val entryOrderId: String? = null,
  val exitOrderId: String? = null,
  val stopLoss: Double? = null,
  val takeProfit: Double? = null,
  val openedAtMs: Long = 0L,
  val closedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class WorkerTradeCloseEventDto(
  val symbol: String = "",
  val positionSide: String = "LONG",
  val leverage: Int = 5,
  val mode: String = "TESTNET",
  val origin: String? = null,
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val grossPnlUsdt: Double? = null,
  val netPnlUsdt: Double = 0.0,
  val roePct: Double = 0.0,
  val totalFeesUsdt: Double = 0.0,
  val fundingFeeUsdt: Double? = null,
  val durationMs: Long = 0L,
  val closingReason: String = "",
  val closingReasonCode: String? = null
)

@JsonClass(generateAdapter = true)
data class WorkerNotificationDto(
  val id: String = "",
  val eventId: String? = null,
  val eventType: String? = null,
  val category: String = "SYSTEM",
  val title: String = "",
  val body: String = "",
  val symbol: String = "",
  val environment: String? = null,
  val positionKey: String? = null,
  val origin: String? = null,
  val positionSide: String? = null,
  val entryPrice: Double? = null,
  val quantity: Double? = null,
  val leverage: Int? = null,
  val stopLoss: Double? = null,
  val takeProfit: Double? = null,
  val currentPnlUsdt: Double? = null,
  val tradeStatus: String? = null,
  val urgent: Boolean? = null,
  val createdAtMs: Long = 0L,
  val tradeClose: WorkerTradeCloseEventDto? = null
)

@JsonClass(generateAdapter = true)
data class UnifiedPositionsResponse(
  val environment: String = "TESTNET",
  val trackedPositions: List<WorkerTrackedPositionDto> = emptyList(),
  val closedTrades: List<WorkerClosedTradeRecordDto> = emptyList(),
  val pendingNotifications: List<WorkerNotificationDto> = emptyList(),
  val serverTimestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class SetTrailingStopRequest(
  val symbol: String,
  val positionSide: String,
  val enabled: Boolean,
  val environment: String
)

@JsonClass(generateAdapter = true)
data class SetTrailingStopResponse(
  val ok: Boolean = false,
  val key: String = "",
  val trailingStopEnabled: Boolean = true
)

@JsonClass(generateAdapter = true)
data class BinanceIncomeRecordDto(
  val symbol: String = "",
  val incomeType: String = "",
  val income: Double = 0.0,
  val asset: String = "USDT",
  val time: Long = 0L,
  val tranId: String = ""
)

@JsonClass(generateAdapter = true)
data class BinanceIncomeResponse(
  val environment: String = "",
  val income: List<BinanceIncomeRecordDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class ListenKeyResponse(
  val environment: String = "",
  val listenKey: String = "",
  val wsUrl: String = ""
)

@JsonClass(generateAdapter = true)
data class KeepAliveListenKeyRequest(
  val listenKey: String? = null
)

@JsonClass(generateAdapter = true)
data class EngineConfigSyncResponse(
  val ok: Boolean = false
)

@JsonClass(generateAdapter = true)
data class EngineStatusResponse(
  val runtime: WorkerRuntimeDto = WorkerRuntimeDto(),
  val trackedPositions: List<WorkerTrackedPositionDto> = emptyList(),
  val pendingNotifications: List<WorkerNotificationDto> = emptyList(),
  val serverTimestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AckNotificationsRequest(
  val ids: List<String>,
  val environment: String? = null
)

@JsonClass(generateAdapter = true)
data class AckNotificationsResponse(
  val acknowledged: Int = 0,
  val remainingCount: Int = 0
)

@JsonClass(generateAdapter = true)
data class AiTestRequest(
  val preferredProvider: String = "AUTO",
  val modelId: String = "",
  val allowProviderFailover: Boolean = true
)

@JsonClass(generateAdapter = true)
data class AiTestResponse(
  val ok: Boolean = false,
  val requestedProvider: String = "AUTO",
  val requestedModel: String = "",
  val providerUsed: String = "",
  val resolvedModel: String = "",
  val failoverOccurred: Boolean = false,
  val latencyMs: Long = 0L,
  val modelUsed: String = "",
  val message: String = "",
  val httpStatus: Int? = null,
  val component: String? = null,
  val tokenUsage: AiTokenUsageDto? = null,
  val attempts: List<AiAttemptLogDto> = emptyList(),
  val aiGatewayOk: Boolean? = null,
  val aiGatewayStatus: String? = null,
  val aiActiveProvider: String? = null,
  val aiActiveModel: String? = null,
  val aiSwitchReason: String? = null,
  val aiProvidersConfiguredCount: Int? = null,
  val aiProvidersReachableCount: Int? = null,
  val aiProvidersHealthyCount: Int? = null
)

@JsonClass(generateAdapter = true)
data class AnalyzeMarketsDecisionDto(
  val action: String = "NO_TRADE",
  val symbol: String = "",
  val confidence: Double = 0.0,
  val entryPrice: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val positionFraction: Double = 0.0,
  val recommendedLeverage: Int = 5,
  val setupType: String = "",
  val technicalSummary: String = "",
  val reasoning: String = "",
  val rejectedPairs: List<String> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AnalyzeStageLogDto(
  val stage: String = "",
  val status: String = "",
  val summary: String = "",
  val durationMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AnalyzeMarketsResponse(
  val decision: AnalyzeMarketsDecisionDto = AnalyzeMarketsDecisionDto(),
  val approved: Boolean = false,
  val reason: String = "",
  val modelUsed: String = "",
  val providerUsed: String = "",
  val requestedProvider: String = "AUTO",
  val requestedModel: String = "",
  val resolvedModel: String = "",
  val failoverOccurred: Boolean = false,
  val tokenUsage: AiTokenUsageDto? = null,
  val aiAttempts: List<AiAttemptLogDto> = emptyList(),
  val aiGatewayOk: Boolean? = null,
  val aiGatewayStatus: String? = null,
  val aiActiveProvider: String? = null,
  val aiActiveModel: String? = null,
  val aiSwitchReason: String? = null,
  val aiProvidersConfiguredCount: Int? = null,
  val aiProvidersReachableCount: Int? = null,
  val aiProvidersHealthyCount: Int? = null,
  val computedNotionalUsdt: Double = 0.0,
  val effectiveLeverage: Int = 5,
  val noLeverageMode: Boolean = false,
  val scannerCategory: String = "FAV",
  val scannedMarketsCount: Int = 0,
  val deepAnalyzedCount: Int = 0,
  val eligibilityReport: EligibilityReportDto? = null,
  val rankedSelection: RankedSelectionReportDto? = null,
  val diagnosis: SelfDiagnosisDto? = null,
  val stageLogs: List<AnalyzeStageLogDto> = emptyList(),
  val cycleDurationMs: Long = 0L,
  val serverTimestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class AiChatHistoryItemDto(
  val isUser: Boolean,
  val text: String
)

@JsonClass(generateAdapter = true)
data class AiChatRequest(
  val question: String,
  val contextSummary: String = "",
  val history: List<AiChatHistoryItemDto> = emptyList(),
  val modelId: String = "",
  val preferredProvider: String = "AUTO",
  val allowProviderFailover: Boolean = true
)

@JsonClass(generateAdapter = true)
data class AiChatResponse(
  val text: String = "",
  val modelUsed: String = "",
  val resolvedModel: String = "",
  val providerUsed: String = "",
  val requestedProvider: String = "AUTO",
  val failoverOccurred: Boolean = false,
  val latencyMs: Long = 0L,
  val tokenUsage: AiTokenUsageDto? = null,
  val attempts: List<AiAttemptLogDto> = emptyList()
)

@JsonClass(generateAdapter = true)
data class AiVisionRequest(
  val imageBase64: String,
  val mimeType: String = "image/jpeg",
  val note: String = "",
  val liveTickerContext: String = "",
  val minConfidence: Double = 0.7,
  val minRiskRewardRatio: Double = 1.6,
  val modelId: String = "gemini-4-hydrogen",
  val preferredProvider: String = "GEMINI",
  val allowProviderFailover: Boolean = true
)

@JsonClass(generateAdapter = true)
data class AiVisionPayloadDto(
  val symbol: String = "UNKNOWN",
  val marketType: String = "PERP",
  val detectedPrice: Double = 0.0,
  val detectedMa60: Double = 0.0,
  val action: String = "NO_TRADE",
  val confidence: Double = 0.0,
  val entryPrice: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val supportLevel: Double = 0.0,
  val resistanceLevel: Double = 0.0,
  val patternDetected: String = "",
  val volumeAnalysis: String = "",
  val invalidationCondition: String = "",
  val reasoning: String = ""
)

@JsonClass(generateAdapter = true)
data class AiVisionResponse(
  val vision: AiVisionPayloadDto = AiVisionPayloadDto(),
  val modelUsed: String = "",
  val resolvedModel: String = "",
  val providerUsed: String = "GEMINI",
  val requestedProvider: String = "GEMINI",
  val failoverOccurred: Boolean = false,
  val latencyMs: Long = 0L,
  val tokenUsage: AiTokenUsageDto? = null
)

@JsonClass(generateAdapter = true)
data class WalkForwardRequest(
  val strategyName: String,
  val symbol: String,
  val timeframe: String,
  val fastEma: Int = 9,
  val slowEma: Int = 21,
  val rsiBuyMax: Double = 65.0,
  val stopLossPct: Double = 2.0,
  val takeProfitPct: Double = 4.5
)

@JsonClass(generateAdapter = true)
data class WorkerPerformanceTradeDto(
  val id: String = "",
  val symbol: String = "",
  val positionSide: String = "LONG",
  val leverage: Int = 1,
  val mode: String = "TESTNET",
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val grossPnlUsdt: Double = 0.0,
  val netPnlUsdt: Double = 0.0,
  val totalFeesUsdt: Double = 0.0,
  val roePct: Double = 0.0,
  val durationMs: Long = 0L,
  val closingReason: String = "",
  val openedAtMs: Long = 0L,
  val closedAtMs: Long = 0L,
  val source: String = "CRON"
)

@JsonClass(generateAdapter = true)
data class WorkerPerformanceSummaryDto(
  val totalTrades: Int = 0,
  val wins: Int = 0,
  val losses: Int = 0,
  val winRatePct: Double = 0.0,
  val netPnlUsdt: Double = 0.0,
  val grossPnlUsdt: Double = 0.0,
  val totalFeesUsdt: Double = 0.0,
  val profitFactor: Double = 0.0,
  val maxDrawdownUsdt: Double = 0.0,
  val maxDrawdownPct: Double = 0.0,
  val avgDurationMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class WorkerPerformanceResponse(
  val summary: WorkerPerformanceSummaryDto = WorkerPerformanceSummaryDto(),
  val closedTrades: List<WorkerPerformanceTradeDto> = emptyList(),
  val serverTimestampMs: Long = 0L
)

interface NemotradeBackendApi {
  @GET("health")
  suspend fun getHealth(): BackendHealthDto

  @GET("api/binance/status")
  suspend fun getBinanceStatus(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): BinanceStatusResponse

  @GET("api/binance/diagnostics")
  suspend fun runBinanceDiagnostics(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("env") env: String = "MAINNET"
  ): BinanceDiagnosticsResponse

  @GET("api/binance/orders")
  suspend fun getBinanceOpenOrders(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbol") symbol: String? = null,
    @Query("market") market: String? = "FUTURES"
  ): BinanceOpenOrdersResponse

  @GET("api/binance/futures/account")
  suspend fun getBinanceFuturesAccount(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): BinanceFuturesAccountResponse

  @POST("api/binance/futures/leverage")
  suspend fun setBinanceFuturesLeverage(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: SetFuturesLeverageRequest
  ): SetFuturesLeverageResponse

  @POST("api/binance/futures/update-protection")
  suspend fun updateFuturesProtection(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: UpdateFuturesProtectionRequest
  ): UpdateFuturesProtectionResponse

  @POST("api/binance/order")
  suspend fun placeBinanceOrder(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: BinanceSpotOrderRequest
  ): PlaceBinanceOrderResponse

  @DELETE("api/binance/order")
  suspend fun cancelBinanceOrder(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbol") symbol: String,
    @Query("orderId") orderId: String,
    @Query("market") market: String? = "FUTURES"
  ): CancelBinanceOrderResponse

  @GET("api/binance/trades")
  suspend fun getBinanceTrades(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbol") symbol: String,
    @Query("limit") limit: Int = 40,
    @Query("market") market: String? = "FUTURES"
  ): BinanceTradesResponse

  @GET("api/v1/markets/tickers")
  suspend fun getMarketTickers(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbols") symbolsCsv: String,
    @Query("env") env: String = "MAINNET",
    @Query("market") market: String? = "FUTURES"
  ): BackendTickersResponse

  @GET("api/v1/markets/explorer")
  suspend fun getExplorerMarkets(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("env") env: String = "MAINNET",
    @Query("limit") limit: Int? = null,
    @Query("offset") offset: Int? = null,
    @Query("search") search: String? = null
  ): BackendTickersResponse

  @GET("api/v1/markets/klines")
  suspend fun getMarketKlines(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbol") symbol: String,
    @Query("interval") interval: String = "1h",
    @Query("limit") limit: Int = 90,
    @Query("env") env: String = "MAINNET",
    @Query("market") market: String? = "FUTURES"
  ): BackendKlinesResponse

  @GET("api/v1/markets/depth")
  suspend fun getMarketDepth(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbol") symbol: String,
    @Query("limit") limit: Int = 16,
    @Query("env") env: String = "MAINNET"
  ): BackendOrderBookResponse

  @GET("api/v1/markets/trades")
  suspend fun getMarketRecentTrades(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbol") symbol: String,
    @Query("limit") limit: Int = 24,
    @Query("env") env: String = "MAINNET"
  ): BackendRecentTradesResponse

  @GET("api/v1/markets/funding")
  suspend fun getMarketFundingRates(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbols") symbolsCsv: String = "",
    @Query("env") env: String = "MAINNET"
  ): BackendFundingRatesResponse

  @POST("api/v1/binance/connect")
  suspend fun connectBinance(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: ConnectBinanceRequest
  ): ConnectBinanceResponse

  @GET("api/v1/binance/balances")
  suspend fun getBinanceBalances(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): BinanceBalancesResponse

  @DELETE("api/v1/binance/disconnect")
  suspend fun disconnectBinance(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  )

  @POST("api/v1/ai/test-connection")
  suspend fun testAiAgent(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: AiTestRequest = AiTestRequest()
  ): AiTestResponse

  @POST("api/v1/ai/providers/test")
  suspend fun testAiProviders(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: TestAiProvidersRequest = TestAiProvidersRequest()
  ): AiProvidersTestResponse

  @GET("api/v1/ai/telemetry")
  suspend fun getAiTelemetry(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): AiTelemetryResponse

  @POST("api/v1/ai/chat")
  suspend fun chatWithAi(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: AiChatRequest
  ): AiChatResponse

  @POST("api/v1/ai/vision")
  suspend fun analyzeChartVision(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: AiVisionRequest
  ): AiVisionResponse

  @POST("api/v1/ai/analyze-now")
  suspend fun analyzeMarketsNow(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: AnalyzeMarketsRequest = AnalyzeMarketsRequest()
  ): AnalyzeMarketsResponse

  @POST("api/v1/markets/eligibility")
  suspend fun checkMarketEligibility(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: EligibilityCheckRequest
  ): EligibilityReportDto

  @POST("api/v1/engine/start")
  suspend fun startEngine(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: StartEngineRequest = StartEngineRequest()
  ): StartEngineResponse

  @POST("api/v1/engine/config")
  suspend fun syncEngineConfig(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: EngineConfigSyncDto
  ): EngineConfigSyncResponse

  @GET("api/v1/engine/status")
  suspend fun getEngineStatus(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("env") env: String? = null
  ): EngineStatusResponse

  @GET("api/v1/positions/unified")
  suspend fun getUnifiedPositions(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("env") env: String? = null,
    @Query("sync") sync: Int = 1
  ): UnifiedPositionsResponse

  @POST("api/v1/positions/trailing")
  suspend fun setPositionTrailing(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: SetTrailingStopRequest
  ): SetTrailingStopResponse

  @GET("api/binance/futures/all-orders")
  suspend fun getFuturesAllOrders(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbol") symbol: String,
    @Query("limit") limit: Int = 40
  ): BinanceOpenOrdersResponse

  @GET("api/binance/futures/income")
  suspend fun getFuturesIncome(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("symbol") symbol: String? = null,
    @Query("incomeType") incomeType: String? = null,
    @Query("limit") limit: Int = 50
  ): BinanceIncomeResponse

  @POST("api/binance/futures/listen-key")
  suspend fun createFuturesListenKey(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): ListenKeyResponse

  @PUT("api/binance/futures/listen-key")
  suspend fun keepAliveFuturesListenKey(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: KeepAliveListenKeyRequest = KeepAliveListenKeyRequest()
  ): EngineConfigSyncResponse

  @DELETE("api/binance/futures/listen-key")
  suspend fun closeFuturesListenKey(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Query("listenKey") listenKey: String? = null
  ): EngineConfigSyncResponse

  @GET("api/v1/performance")
  suspend fun getPerformance(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): WorkerPerformanceResponse

  @POST("api/v1/notifications/ack")
  suspend fun ackNotifications(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: AckNotificationsRequest
  ): AckNotificationsResponse

  @POST("api/v1/engine/stop")
  suspend fun stopEngine(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): StopEngineResponse

  @POST("api/v1/engine/emergency-stop")
  suspend fun emergencyStop(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): StopEngineResponse

  @POST("api/v1/analytics/walk-forward")
  suspend fun runWalkForward(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: WalkForwardRequest
  )
}

object NetworkFactory {
  val FUTURES_PUBLIC_HOSTS = listOf(
    "https://fapi.binance.com/",
    "https://fapi.binance.me/"
  )

  val FUTURES_TESTNET_HOSTS = listOf(
    "https://testnet.binancefuture.com/"
  )

  const val STREAM_FUTURES_MAINNET = "wss://fstream.binance.com/stream"
  const val STREAM_FUTURES_TESTNET = "wss://stream.binancefuture.com/stream"

  private val moshi: Moshi = Moshi.Builder()
    .addLast(KotlinJsonAdapterFactory())
    .build()

  fun sortIpv4First(addresses: List<InetAddress>): List<InetAddress> {
    if (addresses.size <= 1) return addresses
    val (v4, other) = addresses.partition { it is Inet4Address }
    return if (v4.isEmpty()) addresses else v4 + other
  }

  val ipv4FirstDns: Dns = object : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
      return sortIpv4First(Dns.SYSTEM.lookup(hostname))
    }
  }

  @Volatile
  private var workerAccessToken: String = ""

  fun setWorkerAccessToken(token: String) {
    workerAccessToken = token.trim()
  }

  fun normalizeWorkerBaseUrl(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    if (trimmed.isBlank()) return null
    val withScheme = when {
      trimmed.startsWith("https://", ignoreCase = true) -> "https://" + trimmed.substring(8)
      trimmed.startsWith("http://10.0.2.2", ignoreCase = true) -> trimmed
      trimmed.startsWith("http://localhost", ignoreCase = true) -> trimmed
      trimmed.startsWith("http://127.0.0.1", ignoreCase = true) -> trimmed
      trimmed.startsWith("http://", ignoreCase = true) -> return null
      trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
      else -> return null
    }
    val parsed = runCatching { java.net.URI(withScheme) }.getOrNull() ?: return null
    val host = parsed.host?.takeIf { it.isNotBlank() } ?: return null
    val scheme = parsed.scheme?.lowercase() ?: return null
    if (scheme != "https" && host != "10.0.2.2" && host != "localhost" && host != "127.0.0.1") {
      return null
    }
    val portPart = if (parsed.port in 1..65535) ":${parsed.port}" else ""
    // Strip accidentally pasted trailing paths such as /health or /api/...
    val rawPath = (parsed.path ?: "").trim()
    val cleanedPath = when {
      rawPath.isBlank() || rawPath == "/" -> ""
      rawPath == "/health" || rawPath.startsWith("/api/") || rawPath == "/api" -> ""
      else -> rawPath.trimEnd('/')
    }
    return "$scheme://$host$portPart$cleanedPath/"
  }

  private val workerAuthInterceptor = Interceptor { chain ->
    val req = chain.request()
    val token = workerAccessToken
    if (token.isBlank()) {
      return@Interceptor chain.proceed(req)
    }
    val builder = req.newBuilder()
    if (req.header("X-Worker-Token").isNullOrBlank()) {
      builder.header("X-Worker-Token", token)
    }
    if (req.header("Authorization").isNullOrBlank() && !req.url.encodedPath.endsWith("/health")) {
      builder.header("Authorization", "Bearer $token")
    }
    chain.proceed(builder.build())
  }

  private val okHttp: OkHttpClient = OkHttpClient.Builder()
    .dns(ipv4FirstDns)
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .callTimeout(14, TimeUnit.SECONDS)
    .pingInterval(20, TimeUnit.SECONDS)
    .addInterceptor(
      HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
        redactHeader("Authorization")
        redactHeader("X-Worker-Token")
      }
    )
    .build()

  private val endpointTimeoutInterceptor = Interceptor { chain ->
    val req = chain.request()
    val path = req.url.encodedPath
    val isSlowAiEndpoint =
      path.endsWith("/api/v1/ai/analyze-now") ||
        path.endsWith("/api/v1/ai/vision") ||
        path.endsWith("/api/v1/ai/chat") ||
        path.endsWith("/api/v1/analytics/walk-forward")
    val isDiagnosticOrTestEndpoint =
      path.endsWith("/api/binance/diagnostics") ||
        path.endsWith("/api/v1/diagnostics") ||
        path.endsWith("/api/v1/ai/test-connection") ||
        path.endsWith("/api/v1/ai/test") ||
        path.endsWith("/api/v1/ai/providers/test") ||
        path.endsWith("/api/v1/binance/connect") ||
        path.endsWith("/api/v1/binance/balances") ||
        path.endsWith("/api/binance/balances") ||
        path.endsWith("/api/binance/account")
    val readMs = when {
      isSlowAiEndpoint -> 28_000
      isDiagnosticOrTestEndpoint -> 22_000
      else -> 12_000
    }
    val writeMs = if (isSlowAiEndpoint) 15_000 else 10_000
    val callSec = when {
      isSlowAiEndpoint -> 32L
      isDiagnosticOrTestEndpoint -> 26L
      else -> 16L
    }
    runCatching { chain.call().timeout().timeout(callSec, TimeUnit.SECONDS) }
    chain
      .withConnectTimeout(5_000, TimeUnit.MILLISECONDS)
      .withReadTimeout(readMs, TimeUnit.MILLISECONDS)
      .withWriteTimeout(writeMs, TimeUnit.MILLISECONDS)
      .proceed(req)
  }

  private val backendOkHttp: OkHttpClient = OkHttpClient.Builder()
    .dns(ipv4FirstDns)
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(12, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .addInterceptor(workerAuthInterceptor)
    .addInterceptor(endpointTimeoutInterceptor)
    .addInterceptor(
      HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
        redactHeader("Authorization")
        redactHeader("X-Worker-Token")
      }
    )
    .build()

  val okHttpClient: OkHttpClient
    get() = okHttp

  private val futuresApisByHost: Map<String, PublicBinanceFuturesApi> by lazy {
    (FUTURES_PUBLIC_HOSTS + FUTURES_TESTNET_HOSTS).distinct().associateWith { host ->
      Retrofit.Builder()
        .baseUrl(host)
        .client(okHttp)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(PublicBinanceFuturesApi::class.java)
    }
  }

  fun publicFuturesApis(testnet: Boolean = false): List<Pair<String, PublicBinanceFuturesApi>> {
    val hosts = if (testnet) FUTURES_TESTNET_HOSTS else FUTURES_PUBLIC_HOSTS
    return hosts.mapNotNull { host -> futuresApisByHost[host]?.let { host to it } }
  }

  fun createBackendApi(baseUrl: String): NemotradeBackendApi? {
    val clean = normalizeWorkerBaseUrl(baseUrl) ?: return null
    return Retrofit.Builder()
      .baseUrl(clean)
      .client(backendOkHttp)
      .addConverterFactory(MoshiConverterFactory.create(moshi))
      .build()
      .create(NemotradeBackendApi::class.java)
  }
}
