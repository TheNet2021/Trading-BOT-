package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
  val userId: String = "",
  val displayName: String = "Trader",
  val email: String = "",
  val language: String = "en",
  val backendBaseUrl: String = "",
  val liveModeUnlocked: Boolean = false,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "displayName" to displayName.take(100).ifBlank { "Trader" },
    "email" to email.take(160),
    "language" to if (language == "ar") "ar" else "en",
    "backendBaseUrl" to backendBaseUrl.take(300),
    "liveModeUnlocked" to liveModeUnlocked,
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp()
  )
}

@Keep
@IgnoreExtraProperties
data class TradingConfig(
  val userId: String = "",
  val allocatedCapitalUsdt: Double = 0.0,
  val tradingMode: String = "PAPER",
  val maxRiskPerTradePct: Double = 1.5,
  val maxDailyLossPct: Double = 5.0,
  val maxOpenPositions: Long = 4L,
  val maxExposurePct: Double = 80.0,
  val minRiskRewardRatio: Double = 1.8,
  val stopLossDefaultPct: Double = 2.0,
  val takeProfitDefaultPct: Double = 4.5,
  val stopSafetyPolicy: String = "KEEP_SL_TP",
  val marketCategory: String = "FUTURES",
  val futuresLeverage: Long = 5L,
  val noLeverageMode: Boolean = false,
  val futuresMarginType: String = "ISOLATED",
  val watchlistPairs: List<String> = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT"),
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "allocatedCapitalUsdt" to allocatedCapitalUsdt.coerceIn(0.0, 10_000_000.0),
    "tradingMode" to tradingMode,
    "maxRiskPerTradePct" to maxRiskPerTradePct.coerceIn(0.1, 10.0),
    "maxDailyLossPct" to maxDailyLossPct.coerceIn(0.5, 25.0),
    "maxOpenPositions" to maxOpenPositions.coerceIn(1L, 20L),
    "maxExposurePct" to maxExposurePct.coerceIn(5.0, 100.0),
    "minRiskRewardRatio" to minRiskRewardRatio.coerceIn(1.0, 10.0),
    "stopLossDefaultPct" to stopLossDefaultPct.coerceIn(0.3, 15.0),
    "takeProfitDefaultPct" to takeProfitDefaultPct.coerceIn(0.5, 50.0),
    "stopSafetyPolicy" to stopSafetyPolicy,
    "marketCategory" to "FUTURES",
    "futuresLeverage" to if (noLeverageMode) 1L else futuresLeverage.coerceIn(1L, 20L),
    "noLeverageMode" to noLeverageMode,
    "futuresMarginType" to if (futuresMarginType == "CROSSED") "CROSSED" else "ISOLATED",
    "watchlistPairs" to watchlistPairs.ifEmpty { listOf("BTCUSDT") }.take(15),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp()
  )
}

@Keep
@IgnoreExtraProperties
data class AiConfig(
  val userId: String = "",
  val modelId: String = "gemini-4-hydrogen",
  val endpointHost: String = "firebase-ai-logic",
  val temperature: Double = 0.2,
  val analysisIntervalSec: Long = 60L,
  val minConfidence: Double = 0.72,
  val allowNoTrade: Boolean = true,
  val connectionStatus: String = "UNVERIFIED",
  val lastLatencyMs: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "modelId" to modelId.take(120),
    "endpointHost" to endpointHost.take(180),
    "temperature" to temperature.coerceIn(0.0, 1.0),
    "analysisIntervalSec" to analysisIntervalSec.coerceIn(15L, 3600L),
    "minConfidence" to minConfidence.coerceIn(0.5, 0.99),
    "allowNoTrade" to allowNoTrade,
    "connectionStatus" to connectionStatus,
    "lastLatencyMs" to lastLatencyMs.coerceIn(0L, 120_000L),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp()
  )
}

@Keep
@IgnoreExtraProperties
data class BinanceStatus(
  val userId: String = "",
  val connected: Boolean = false,
  val environment: String = "PAPER",
  val maskedApiKey: String = "",
  val spotPermissionVerified: Boolean = false,
  val futuresPermissionVerified: Boolean = false,
  val withdrawalsDisabledVerified: Boolean = false,
  val backendKeyStored: Boolean = false,
  val walletBalanceUsdt: Double = 0.0,
  val availableMarginUsdt: Double = 0.0,
  val lastSyncMessage: String = "USD-M Futures market feed active (Paper mode ready).",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "connected" to connected,
    "environment" to environment,
    "maskedApiKey" to maskedApiKey.take(32),
    "spotPermissionVerified" to spotPermissionVerified,
    "futuresPermissionVerified" to futuresPermissionVerified,
    "withdrawalsDisabledVerified" to withdrawalsDisabledVerified,
    "backendKeyStored" to backendKeyStored,
    "walletBalanceUsdt" to walletBalanceUsdt.coerceAtLeast(0.0),
    "availableMarginUsdt" to availableMarginUsdt.coerceAtLeast(0.0),
    "lastSyncMessage" to lastSyncMessage.take(240),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp()
  )
}

@Keep
@IgnoreExtraProperties
data class EngineState(
  val userId: String = "",
  val status: String = "STOPPED",
  val activeMode: String = "PAPER",
  val allocatedUsedUsdt: Double = 0.0,
  val dailyPnlUsdt: Double = 0.0,
  val totalRealizedPnlUsdt: Double = 0.0,
  val openPositionsCount: Long = 0L,
  val cycleCount: Long = 0L,
  val lastActionSummary: String = "Ready. Press START AI to verify connectivity and start trading.",
  val lastCycleTimestampMs: Long = 0L,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun toCreateMap(): Map<String, Any> = mapOf(
    "userId" to userId,
    "status" to status,
    "activeMode" to activeMode,
    "allocatedUsedUsdt" to allocatedUsedUsdt.coerceAtLeast(0.0),
    "dailyPnlUsdt" to dailyPnlUsdt,
    "totalRealizedPnlUsdt" to totalRealizedPnlUsdt,
    "openPositionsCount" to openPositionsCount.coerceIn(0L, 100L),
    "cycleCount" to cycleCount.coerceAtLeast(0L),
    "lastActionSummary" to lastActionSummary.take(300),
    "lastCycleTimestampMs" to lastCycleTimestampMs.coerceAtLeast(0L),
    "createdAt" to FieldValue.serverTimestamp(),
    "updatedAt" to FieldValue.serverTimestamp()
  )
}

@Keep
@IgnoreExtraProperties
data class SpotPosition(
  @DocumentId val id: String = "",
  val userId: String = "",
  val symbol: String = "",
  val mode: String = "PAPER",
  val marketCategory: String = "FUTURES",
  val positionSide: String = "LONG",
  val leverage: Long = 5L,
  val marginUsdt: Double = 0.0,
  val entryPrice: Double = 0.0,
  val currentPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val notionalUsdt: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val unrealizedPnlUsdt: Double = 0.0,
  val status: String = "OPEN",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
) {
  fun effectiveMarginUsdt(): Double = if (marginUsdt > 0.0) marginUsdt else notionalUsdt / leverage.coerceAtLeast(1L)
}

@Keep
@IgnoreExtraProperties
data class TradeRecord(
  @DocumentId val id: String = "",
  val userId: String = "",
  val symbol: String = "",
  val side: String = "BUY",
  val mode: String = "PAPER",
  val marketCategory: String = "FUTURES",
  val positionSide: String = "LONG",
  val leverage: Long = 5L,
  val orderType: String = "MARKET",
  val quantity: Double = 0.0,
  val price: Double = 0.0,
  val notionalUsdt: Double = 0.0,
  val feeUsdt: Double = 0.0,
  val realizedPnlUsdt: Double = 0.0,
  val binanceOrderId: String = "",
  val decisionId: String = "",
  val status: String = "SIMULATED",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class AiDecisionLog(
  @DocumentId val id: String = "",
  val userId: String = "",
  val symbol: String = "",
  val action: String = "NO_TRADE",
  val mode: String = "PAPER",
  val confidence: Double = 0.0,
  val entryPrice: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val riskRewardRatio: Double = 0.0,
  val positionFraction: Double = 0.0,
  val technicalSummary: String = "",
  val reasoning: String = "",
  val riskApproved: Boolean = false,
  val rejectionReason: String = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class BacktestReport(
  @DocumentId val id: String = "",
  val userId: String = "",
  val strategyName: String = "",
  val symbol: String = "",
  val timeframe: String = "1h",
  val inSampleReturnPct: Double = 0.0,
  val outOfSampleReturnPct: Double = 0.0,
  val winRatePct: Double = 0.0,
  val maxDrawdownPct: Double = 0.0,
  val sharpeRatio: Double = 0.0,
  val tradesCount: Long = 0L,
  val walkForwardPassed: Boolean = false,
  val promotedToPaper: Boolean = false,
  val notes: String = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class OpenOrder(
  @DocumentId val id: String = "",
  val userId: String = "",
  val symbol: String = "",
  val side: String = "BUY",
  val mode: String = "PAPER",
  val marketCategory: String = "FUTURES",
  val positionSide: String = "LONG",
  val leverage: Long = 5L,
  val marginType: String = "ISOLATED",
  val reduceOnly: Boolean = false,
  val orderType: String = "LIMIT",
  val limitPrice: Double = 0.0,
  val stopPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val notionalUsdt: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val status: String = "OPEN",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PriceAlert(
  @DocumentId val id: String = "",
  val userId: String = "",
  val symbol: String = "",
  val targetPrice: Double = 0.0,
  val condition: String = "ABOVE",
  val active: Boolean = true,
  val triggeredAtMs: Long = 0L,
  val note: String = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class JournalEntry(
  @DocumentId val id: String = "",
  val userId: String = "",
  val symbol: String = "",
  val side: String = "BUY",
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val pnlUsdt: Double = 0.0,
  val setupTag: String = "Breakout",
  val emotionTag: String = "Disciplined",
  val notes: String = "",
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TradingStrategy(
  @DocumentId val id: String = "",
  val userId: String = "",
  val name: String = "",
  val description: String = "",
  val symbol: String = "BTCUSDT",
  val timeframe: String = "1h",
  val fastEma: Long = 9L,
  val slowEma: Long = 21L,
  val rsiBuyMax: Double = 68.0,
  val requireMacd: Boolean = true,
  val requireVwap: Boolean = false,
  val stopLossPct: Double = 2.0,
  val takeProfitPct: Double = 4.5,
  val active: Boolean = false,
  val lastReturnPct: Double = 0.0,
  val winRatePct: Double = 0.0,
  @ServerTimestamp val createdAt: Timestamp? = null,
  @ServerTimestamp val updatedAt: Timestamp? = null
)
