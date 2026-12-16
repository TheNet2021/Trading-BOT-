package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.local.LocalPinSession
import com.example.data.local.LocalPinTradingStore
import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.BacktestReport
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class TradingRepository(
  private val db: FirebaseFirestore?,
  private val auth: FirebaseAuth? = null
) {
  constructor(context: Context) : this(
    db = if (FirebaseApp.getApps(context).isNotEmpty()) {
      FirebaseFirestore.getInstance(context.applicationContext.getString(R.string.firestore_database_id))
    } else null,
    auth = if (FirebaseApp.getApps(context).isNotEmpty()) Firebase.auth else null
  )

  private fun requireDb(): FirebaseFirestore =
    db ?: throw IllegalStateException("Firebase is not configured in this build.")

  private fun requireUserId(): String {
    return auth?.currentUser?.uid
      ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
  }

  private fun userDoc(uid: String) = requireDb().collection("users").document(uid)

  suspend fun ensureUserInitialized(userId: String, displayName: String, email: String): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.ensureInitialized(displayName, email)
      return Result.success(Unit)
    }
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Authenticated user mismatch." }

      val profileRef = userDoc(uid)
      if (!profileRef.get().await().exists()) {
        profileRef.set(
          UserProfile(
            userId = uid,
            displayName = displayName.ifBlank { "Trader" },
            email = email
          ).toCreateMap()
        ).await()
      }

      val tradingRef = profileRef.collection("configs").document("trading")
      if (!tradingRef.get().await().exists()) {
        tradingRef.set(TradingConfig(userId = uid).toCreateMap()).await()
      }

      val aiRef = profileRef.collection("configs").document("ai")
      if (!aiRef.get().await().exists()) {
        aiRef.set(AiConfig(userId = uid).toCreateMap()).await()
      }

      val binanceRef = profileRef.collection("configs").document("binance")
      if (!binanceRef.get().await().exists()) {
        binanceRef.set(BinanceStatus(userId = uid).toCreateMap()).await()
      }

      val engineRef = profileRef.collection("configs").document("engine")
      if (!engineRef.get().await().exists()) {
        engineRef.set(EngineState(userId = uid).toCreateMap()).await()
      }

      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, "users/$userId")
      Result.failure(e)
    }
  }

  fun observeProfile(userId: String): Flow<UserProfile> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.profile
    else userDoc(userId).snapshots().map { snap ->
      snap.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: UserProfile(userId = userId)
    }

  fun observeTradingConfig(userId: String): Flow<TradingConfig> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.tradingConfig
    else userDoc(userId).collection("configs").document("trading").snapshots().map { snap ->
      val raw = snap.toObject(TradingConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: TradingConfig(userId = userId)
      raw.copy(marketCategory = "FUTURES")
    }

  fun observeAiConfig(userId: String): Flow<AiConfig> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.aiConfig
    else userDoc(userId).collection("configs").document("ai").snapshots().map { snap ->
      snap.toObject(AiConfig::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: AiConfig(userId = userId)
    }

  fun observeBinanceStatus(userId: String): Flow<BinanceStatus> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.binanceStatus
    else userDoc(userId).collection("configs").document("binance").snapshots().map { snap ->
      snap.toObject(BinanceStatus::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: BinanceStatus(userId = userId)
    }

  fun observeEngineState(userId: String): Flow<EngineState> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.engineState
    else userDoc(userId).collection("configs").document("engine").snapshots().map { snap ->
      snap.toObject(EngineState::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) ?: EngineState(userId = userId)
    }

  fun observePositions(userId: String): Flow<List<SpotPosition>> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.positions
    else userDoc(userId).collection("positions").orderBy("createdAt", Query.Direction.DESCENDING).snapshots().map { snap ->
      snap.toObjects(SpotPosition::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
    }

  fun observeTrades(userId: String): Flow<List<TradeRecord>> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.trades
    else userDoc(userId).collection("trades").orderBy("createdAt", Query.Direction.DESCENDING).snapshots().map { snap ->
      snap.toObjects(TradeRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
    }

  fun observeAiDecisions(userId: String): Flow<List<AiDecisionLog>> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.decisions
    else userDoc(userId).collection("ai_decisions").orderBy("createdAt", Query.Direction.DESCENDING).snapshots().map { snap ->
      snap.toObjects(AiDecisionLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
    }

  fun observeBacktests(userId: String): Flow<List<BacktestReport>> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.backtests
    else userDoc(userId).collection("backtests").orderBy("createdAt", Query.Direction.DESCENDING).snapshots().map { snap ->
      snap.toObjects(BacktestReport::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
    }

  suspend fun updateUserSettings(userId: String, language: String? = null, backendBaseUrl: String? = null, liveModeUnlocked: Boolean? = null): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.updateUserSettings(language, backendBaseUrl, liveModeUnlocked)
      return Result.success(Unit)
    }
    val path = "users/$userId"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Cross-user write blocked." }
      val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
      if (language != null) updates["language"] = if (language == "ar") "ar" else "en"
      if (backendBaseUrl != null) updates["backendBaseUrl"] = backendBaseUrl.trim().take(300)
      if (liveModeUnlocked != null) updates["liveModeUnlocked"] = liveModeUnlocked
      userDoc(uid).update(updates).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun updateTradingConfig(userId: String, config: TradingConfig): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.updateTradingConfig(config)
      return Result.success(Unit)
    }
    val path = "users/$userId/configs/trading"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Cross-user write blocked." }
      val updates = mapOf(
        "allocatedCapitalUsdt" to config.allocatedCapitalUsdt.coerceIn(0.0, 10_000_000.0),
        "tradingMode" to config.tradingMode,
        "maxRiskPerTradePct" to config.maxRiskPerTradePct.coerceIn(0.1, 10.0),
        "maxDailyLossPct" to config.maxDailyLossPct.coerceIn(0.5, 25.0),
        "maxOpenPositions" to config.maxOpenPositions.coerceIn(1L, 20L),
        "maxExposurePct" to config.maxExposurePct.coerceIn(5.0, 100.0),
        "minRiskRewardRatio" to config.minRiskRewardRatio.coerceIn(1.0, 10.0),
        "stopLossDefaultPct" to config.stopLossDefaultPct.coerceIn(0.3, 15.0),
        "takeProfitDefaultPct" to config.takeProfitDefaultPct.coerceIn(0.5, 50.0),
        "stopSafetyPolicy" to config.stopSafetyPolicy,
        "marketCategory" to "FUTURES",
        "futuresLeverage" to if (config.noLeverageMode) 1L else config.futuresLeverage.coerceIn(1L, 20L),
        "noLeverageMode" to config.noLeverageMode,
        "futuresMarginType" to if (config.futuresMarginType == "CROSSED") "CROSSED" else "ISOLATED",
        "watchlistPairs" to config.watchlistPairs.map { it.trim().uppercase() }.filter { it.isNotBlank() }.distinct().take(15),
        "updatedAt" to FieldValue.serverTimestamp()
      )
      userDoc(uid).collection("configs").document("trading").update(updates).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun updateAiConfig(userId: String, aiConfig: AiConfig): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.updateAiConfig(aiConfig)
      return Result.success(Unit)
    }
    val path = "users/$userId/configs/ai"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Cross-user write blocked." }
      val updates = mapOf(
        "modelId" to aiConfig.modelId.take(120).ifBlank { "gemini-4-hydrogen" },
        "endpointHost" to aiConfig.endpointHost.take(180).ifBlank { "firebase-ai-logic" },
        "temperature" to aiConfig.temperature.coerceIn(0.0, 1.0),
        "analysisIntervalSec" to aiConfig.analysisIntervalSec.coerceIn(15L, 3600L),
        "minConfidence" to aiConfig.minConfidence.coerceIn(0.5, 0.99),
        "allowNoTrade" to aiConfig.allowNoTrade,
        "connectionStatus" to aiConfig.connectionStatus,
        "lastLatencyMs" to aiConfig.lastLatencyMs.coerceIn(0L, 120_000L),
        "updatedAt" to FieldValue.serverTimestamp()
      )
      userDoc(uid).collection("configs").document("ai").update(updates).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun updateEngineState(
    userId: String,
    status: String,
    activeMode: String,
    allocatedUsedUsdt: Double,
    dailyPnlUsdt: Double,
    totalRealizedPnlUsdt: Double,
    openPositionsCount: Long,
    cycleCount: Long,
    lastActionSummary: String
  ): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.updateEngineState(
        status,
        activeMode,
        allocatedUsedUsdt,
        dailyPnlUsdt,
        totalRealizedPnlUsdt,
        openPositionsCount,
        cycleCount,
        lastActionSummary
      )
      return Result.success(Unit)
    }
    val path = "users/$userId/configs/engine"
    return try {
      val uid = requireUserId()
      check(uid == userId) { "Cross-user write blocked." }
      userDoc(uid).collection("configs").document("engine").update(
        mapOf(
          "status" to status,
          "activeMode" to activeMode,
          "allocatedUsedUsdt" to allocatedUsedUsdt.coerceAtLeast(0.0),
          "dailyPnlUsdt" to dailyPnlUsdt,
          "totalRealizedPnlUsdt" to totalRealizedPnlUsdt,
          "openPositionsCount" to openPositionsCount.coerceIn(0L, 100L),
          "cycleCount" to cycleCount.coerceAtLeast(0L),
          "lastActionSummary" to lastActionSummary.take(300),
          "lastCycleTimestampMs" to System.currentTimeMillis(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun recordDecision(userId: String, log: AiDecisionLog): Result<String> {
    if (LocalPinSession.isLocalUser(userId)) {
      return Result.success(LocalPinTradingStore.recordDecision(log))
    }
    val path = "users/$userId/ai_decisions"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      val ref = userDoc(uid).collection("ai_decisions").document()
      ref.set(
        mapOf(
          "userId" to uid,
          "symbol" to log.symbol.take(20),
          "action" to log.action,
          "mode" to log.mode,
          "confidence" to log.confidence.coerceIn(0.0, 1.0),
          "entryPrice" to log.entryPrice.coerceAtLeast(0.0),
          "stopLoss" to log.stopLoss.coerceAtLeast(0.0),
          "takeProfit" to log.takeProfit.coerceAtLeast(0.0),
          "riskRewardRatio" to log.riskRewardRatio.coerceAtLeast(0.0),
          "positionFraction" to log.positionFraction.coerceIn(0.0, 1.0),
          "technicalSummary" to log.technicalSummary.take(600).ifBlank { "Market scanned." },
          "reasoning" to log.reasoning.take(1200).ifBlank { "Quantitative evaluation completed." },
          "riskApproved" to log.riskApproved,
          "rejectionReason" to log.rejectionReason.take(300),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(ref.id)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun openPositionAndTrade(userId: String, position: SpotPosition, trade: TradeRecord): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.openPositionAndTrade(position, trade)
      return Result.success(Unit)
    }
    val path = "users/$userId/positions"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      val posRef = userDoc(uid).collection("positions").document()
      val tradeRef = userDoc(uid).collection("trades").document()
      val batch = requireDb().batch()
      batch.set(
        posRef,
        mapOf(
          "userId" to uid,
          "symbol" to position.symbol.take(20),
          "mode" to position.mode,
          "marketCategory" to position.marketCategory,
          "positionSide" to position.positionSide,
          "leverage" to position.leverage.coerceIn(1L, 20L),
          "marginUsdt" to position.effectiveMarginUsdt(),
          "entryPrice" to position.entryPrice,
          "currentPrice" to position.currentPrice,
          "quantity" to position.quantity,
          "notionalUsdt" to position.notionalUsdt,
          "stopLoss" to position.stopLoss,
          "takeProfit" to position.takeProfit,
          "unrealizedPnlUsdt" to position.unrealizedPnlUsdt,
          "status" to "OPEN",
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      )
      batch.set(
        tradeRef,
        mapOf(
          "userId" to uid,
          "symbol" to trade.symbol.take(20),
          "side" to trade.side,
          "mode" to trade.mode,
          "marketCategory" to trade.marketCategory,
          "positionSide" to trade.positionSide,
          "leverage" to trade.leverage.coerceIn(1L, 20L),
          "orderType" to trade.orderType,
          "quantity" to trade.quantity,
          "price" to trade.price,
          "notionalUsdt" to trade.notionalUsdt,
          "feeUsdt" to trade.feeUsdt,
          "realizedPnlUsdt" to trade.realizedPnlUsdt,
          "binanceOrderId" to trade.binanceOrderId.take(80),
          "decisionId" to trade.decisionId.take(128),
          "status" to trade.status,
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      )
      batch.commit().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.WRITE, path)
      Result.failure(e)
    }
  }

  suspend fun closePositionAndRecordTrade(userId: String, position: SpotPosition, exitPrice: Double, terminalStatus: String): Result<Double> {
    if (LocalPinSession.isLocalUser(userId)) {
      return Result.success(LocalPinTradingStore.closePositionAndRecordTrade(position, exitPrice, terminalStatus))
    }
    val path = "users/$userId/positions/${position.id}"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      val isShort = position.positionSide.equals("SHORT", ignoreCase = true)
      val feeRate = 0.0004
      val fee = (position.quantity * exitPrice) * feeRate
      val grossPnl = if (isShort) {
        (position.entryPrice - exitPrice) * position.quantity
      } else {
        (exitPrice - position.entryPrice) * position.quantity
      }
      val realized = grossPnl - fee
      val batch = requireDb().batch()
      batch.update(
        userDoc(uid).collection("positions").document(position.id),
        mapOf(
          "currentPrice" to exitPrice,
          "unrealizedPnlUsdt" to realized,
          "status" to terminalStatus,
          "updatedAt" to FieldValue.serverTimestamp()
        )
      )
      val tradeRef = userDoc(uid).collection("trades").document()
      batch.set(
        tradeRef,
        mapOf(
          "userId" to uid,
          "symbol" to position.symbol,
          "side" to if (isShort) "BUY" else "SELL",
          "mode" to position.mode,
          "marketCategory" to position.marketCategory,
          "positionSide" to position.positionSide,
          "leverage" to position.leverage.coerceIn(1L, 20L),
          "orderType" to "MARKET",
          "quantity" to position.quantity,
          "price" to exitPrice,
          "notionalUsdt" to (position.quantity * exitPrice),
          "feeUsdt" to fee,
          "realizedPnlUsdt" to realized,
          "binanceOrderId" to "${position.mode}-EXIT-${System.currentTimeMillis()}",
          "decisionId" to "risk_exit",
          "status" to if (position.mode == "PAPER") "SIMULATED" else "FILLED",
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      )
      batch.commit().await()
      Result.success(realized)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun recordVerifiedClosedTrade(userId: String, trade: TradeRecord): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.recordVerifiedClosedTrade(trade)
      return Result.success(Unit)
    }
    val rawOrderId = trade.binanceOrderId.ifBlank { "CLOSE-${trade.symbol}-${System.currentTimeMillis()}" }.take(80)
    val safeDocId = rawOrderId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "trd_${System.currentTimeMillis()}" }.take(120)
    val path = "users/$userId/trades/$safeDocId"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      val ref = userDoc(uid).collection("trades").document(safeDocId)
      if (!ref.get().await().exists()) {
        val cleanMode = when (trade.mode.uppercase()) {
          "LIVE", "TESTNET", "PAPER" -> trade.mode.uppercase()
          else -> "TESTNET"
        }
        val cleanSide = if (trade.side.equals("BUY", ignoreCase = true)) "BUY" else "SELL"
        val cleanType = when (trade.orderType.uppercase()) {
          "LIMIT", "STOP_LOSS_LIMIT" -> trade.orderType.uppercase()
          else -> "MARKET"
        }
        val cleanStatus = when (trade.status.uppercase()) {
          "PARTIALLY_FILLED", "CANCELED", "SIMULATED" -> trade.status.uppercase()
          else -> "FILLED"
        }
        val safeQty = trade.quantity.takeIf { it > 0.0 } ?: 0.0001
        val safePrice = trade.price.takeIf { it > 0.0 } ?: 0.0001
        val safeNotional = trade.notionalUsdt.takeIf { it > 0.0 } ?: (safeQty * safePrice)
        // Strictly adhere to firestore.rules /trades allowlist
        ref.set(
          mapOf(
            "userId" to uid,
            "symbol" to trade.symbol.take(20).ifBlank { "UNKNOWN" },
            "side" to cleanSide,
            "mode" to cleanMode,
            "orderType" to cleanType,
            "quantity" to safeQty,
            "price" to safePrice,
            "notionalUsdt" to safeNotional,
            "feeUsdt" to trade.feeUsdt.coerceAtLeast(0.0),
            "realizedPnlUsdt" to trade.realizedPnlUsdt,
            "binanceOrderId" to rawOrderId,
            "decisionId" to trade.decisionId.ifBlank { "risk_exit" }.take(128),
            "status" to cleanStatus,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
          )
        ).await()
      }
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun updatePositionsMarkToMarket(userId: String, updates: List<Triple<String, Double, Double>>): Result<Unit> {
    if (updates.isEmpty()) return Result.success(Unit)
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.updatePositionsMarkToMarket(updates)
      return Result.success(Unit)
    }
    val path = "users/$userId/positions"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      val batch = requireDb().batch()
      updates.forEach { (positionId, currentPrice, unrealizedPnl) ->
        batch.update(
          userDoc(uid).collection("positions").document(positionId),
          mapOf(
            "currentPrice" to currentPrice,
            "unrealizedPnlUsdt" to unrealizedPnl,
            "updatedAt" to FieldValue.serverTimestamp()
          )
        )
      }
      batch.commit().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun updatePositionStopLoss(
    userId: String,
    positionId: String,
    newStopLoss: Double,
    newTakeProfit: Double? = null
  ): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.updatePositionStopLoss(positionId, newStopLoss, newTakeProfit)
      return Result.success(Unit)
    }
    val path = "users/$userId/positions/$positionId"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      val updates = mutableMapOf<String, Any>(
        "stopLoss" to newStopLoss,
        "updatedAt" to FieldValue.serverTimestamp()
      )
      if (newTakeProfit != null && newTakeProfit > 0.0) {
        updates["takeProfit"] = newTakeProfit
      }
      userDoc(uid).collection("positions").document(positionId).update(updates).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun saveBacktestReport(userId: String, report: BacktestReport): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.saveBacktestReport(report)
      return Result.success(Unit)
    }
    val path = "users/$userId/backtests"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("backtests").document().set(
        mapOf(
          "userId" to uid,
          "strategyName" to report.strategyName.take(100),
          "symbol" to report.symbol.take(20),
          "timeframe" to report.timeframe.take(10),
          "inSampleReturnPct" to report.inSampleReturnPct,
          "outOfSampleReturnPct" to report.outOfSampleReturnPct,
          "winRatePct" to report.winRatePct.coerceIn(0.0, 100.0),
          "maxDrawdownPct" to report.maxDrawdownPct.coerceIn(0.0, 100.0),
          "sharpeRatio" to report.sharpeRatio,
          "tradesCount" to report.tradesCount.coerceAtLeast(0L),
          "walkForwardPassed" to report.walkForwardPassed,
          "promotedToPaper" to report.promotedToPaper,
          "notes" to report.notes.take(500),
          "createdAt" to FieldValue.serverTimestamp(),
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.CREATE, path)
      Result.failure(e)
    }
  }

  suspend fun promoteBacktestToPaper(userId: String, backtestId: String): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.promoteBacktestToPaper(backtestId)
      return Result.success(Unit)
    }
    val path = "users/$userId/backtests/$backtestId"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("backtests").document(backtestId).update(
        mapOf(
          "promotedToPaper" to true,
          "notes" to "Promoted to Paper Trading validation queue (never auto-deployed to Live).",
          "updatedAt" to FieldValue.serverTimestamp()
        )
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }
}
