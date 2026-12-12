package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.data.local.LocalPinSession
import com.example.data.local.LocalPinTradingStore
import com.example.data.model.JournalEntry
import com.example.data.model.OpenOrder
import com.example.data.model.PriceAlert
import com.example.data.model.TradingStrategy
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

class TradingFeaturesRepository(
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

  private fun requireUserId(): String =
    auth?.currentUser?.uid ?: throw IllegalStateException("Google Sign-In required.")

  private fun userDoc(uid: String) = requireDb().collection("users").document(uid)

  fun observeOrders(userId: String): Flow<List<OpenOrder>> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.orders
    else userDoc(userId).collection("orders").orderBy("createdAt", Query.Direction.DESCENDING).snapshots()
      .map { snap -> snap.toObjects(OpenOrder::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

  fun observeAlerts(userId: String): Flow<List<PriceAlert>> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.alerts
    else userDoc(userId).collection("alerts").orderBy("createdAt", Query.Direction.DESCENDING).snapshots()
      .map { snap -> snap.toObjects(PriceAlert::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

  fun observeJournal(userId: String): Flow<List<JournalEntry>> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.journal
    else userDoc(userId).collection("journal").orderBy("createdAt", Query.Direction.DESCENDING).snapshots()
      .map { snap -> snap.toObjects(JournalEntry::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

  fun observeStrategies(userId: String): Flow<List<TradingStrategy>> =
    if (LocalPinSession.isLocalUser(userId) || db == null) LocalPinTradingStore.strategies
    else userDoc(userId).collection("strategies").orderBy("createdAt", Query.Direction.DESCENDING).snapshots()
      .map { snap -> snap.toObjects(TradingStrategy::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }

  suspend fun createOpenOrder(userId: String, order: OpenOrder): Result<String> {
    if (LocalPinSession.isLocalUser(userId)) {
      return Result.success(LocalPinTradingStore.createOpenOrder(order))
    }
    val path = "users/$userId/orders"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      val ref = userDoc(uid).collection("orders").document()
      ref.set(
        mapOf(
          "userId" to uid,
          "symbol" to order.symbol.take(20),
          "side" to order.side,
          "mode" to order.mode,
          "marketCategory" to order.marketCategory,
          "positionSide" to order.positionSide,
          "leverage" to order.leverage.coerceIn(1L, 20L),
          "marginType" to order.marginType,
          "reduceOnly" to order.reduceOnly,
          "orderType" to order.orderType,
          "limitPrice" to order.limitPrice,
          "stopPrice" to order.stopPrice.coerceAtLeast(0.0),
          "quantity" to order.quantity,
          "notionalUsdt" to order.notionalUsdt,
          "stopLoss" to order.stopLoss.coerceAtLeast(0.0),
          "takeProfit" to order.takeProfit.coerceAtLeast(0.0),
          "status" to "OPEN",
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

  suspend fun updateOrderStatus(userId: String, orderId: String, newStatus: String): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.updateOrderStatus(orderId, newStatus)
      return Result.success(Unit)
    }
    val path = "users/$userId/orders/$orderId"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("orders").document(orderId).update(
        mapOf("status" to newStatus, "updatedAt" to FieldValue.serverTimestamp())
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun createPriceAlert(userId: String, alert: PriceAlert): Result<String> {
    if (LocalPinSession.isLocalUser(userId)) {
      return Result.success(LocalPinTradingStore.createPriceAlert(alert))
    }
    val path = "users/$userId/alerts"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      val ref = userDoc(uid).collection("alerts").document()
      ref.set(
        mapOf(
          "userId" to uid,
          "symbol" to alert.symbol.take(20),
          "targetPrice" to alert.targetPrice,
          "condition" to if (alert.condition == "BELOW") "BELOW" else "ABOVE",
          "active" to true,
          "triggeredAtMs" to 0L,
          "note" to alert.note.take(160),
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

  suspend fun markAlertTriggered(userId: String, alertId: String, triggeredMs: Long): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.markAlertTriggered(alertId, triggeredMs)
      return Result.success(Unit)
    }
    val path = "users/$userId/alerts/$alertId"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("alerts").document(alertId).update(
        mapOf(
          "active" to false,
          "triggeredAtMs" to triggeredMs,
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

  suspend fun deleteAlert(userId: String, alertId: String): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.deleteAlert(alertId)
      return Result.success(Unit)
    }
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("alerts").document(alertId).delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun saveJournalEntry(userId: String, entry: JournalEntry): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.saveJournalEntry(entry)
      return Result.success(Unit)
    }
    val path = "users/$userId/journal"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("journal").document().set(
        mapOf(
          "userId" to uid,
          "symbol" to entry.symbol.take(20).ifBlank { "BTCUSDT" },
          "side" to if (entry.side == "SELL") "SELL" else "BUY",
          "entryPrice" to entry.entryPrice.coerceAtLeast(0.000001),
          "exitPrice" to entry.exitPrice.coerceAtLeast(0.0),
          "pnlUsdt" to entry.pnlUsdt,
          "setupTag" to entry.setupTag.take(60).ifBlank { "Setup" },
          "emotionTag" to entry.emotionTag.take(40).ifBlank { "Focused" },
          "notes" to entry.notes.take(800),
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

  suspend fun deleteJournalEntry(userId: String, entryId: String): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.deleteJournalEntry(entryId)
      return Result.success(Unit)
    }
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("journal").document(entryId).delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun saveStrategy(userId: String, strategy: TradingStrategy): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.saveStrategy(strategy)
      return Result.success(Unit)
    }
    val path = "users/$userId/strategies"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("strategies").document().set(
        mapOf(
          "userId" to uid,
          "name" to strategy.name.take(80).ifBlank { "Custom Spot Strategy" },
          "description" to strategy.description.take(240),
          "symbol" to strategy.symbol.take(20),
          "timeframe" to strategy.timeframe.take(10),
          "fastEma" to strategy.fastEma.coerceIn(2L, 50L),
          "slowEma" to strategy.slowEma.coerceIn(5L, 200L),
          "rsiBuyMax" to strategy.rsiBuyMax.coerceIn(20.0, 90.0),
          "requireMacd" to strategy.requireMacd,
          "requireVwap" to strategy.requireVwap,
          "stopLossPct" to strategy.stopLossPct.coerceIn(0.3, 15.0),
          "takeProfitPct" to strategy.takeProfitPct.coerceIn(0.5, 50.0),
          "active" to strategy.active,
          "lastReturnPct" to strategy.lastReturnPct,
          "winRatePct" to strategy.winRatePct.coerceIn(0.0, 100.0),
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

  suspend fun toggleStrategyActive(userId: String, strategyId: String, active: Boolean): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.toggleStrategyActive(strategyId, active)
      return Result.success(Unit)
    }
    val path = "users/$userId/strategies/$strategyId"
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("strategies").document(strategyId).update(
        mapOf("active" to active, "updatedAt" to FieldValue.serverTimestamp())
      ).await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      handleFirestoreError(e, OperationType.UPDATE, path)
      Result.failure(e)
    }
  }

  suspend fun deleteStrategy(userId: String, strategyId: String): Result<Unit> {
    if (LocalPinSession.isLocalUser(userId)) {
      LocalPinTradingStore.deleteStrategy(strategyId)
      return Result.success(Unit)
    }
    return try {
      val uid = requireUserId()
      check(uid == userId)
      userDoc(uid).collection("strategies").document(strategyId).delete().await()
      Result.success(Unit)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }
}
