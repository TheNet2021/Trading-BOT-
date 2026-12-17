package com.example.workers

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.AppPreferencesStore
import com.example.data.local.NemotradeDatabase
import com.example.data.local.SecureBinanceVault
import com.example.data.remote.AckNotificationsRequest
import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.remote.NetworkFactory
import com.example.data.repository.UnifiedTradeRepository
import com.example.data.repository.toUnifiedPayload
import com.example.domain.ClosingReasonCode
import com.example.domain.TradeOrigin
import com.example.domain.UnifiedTradeMath
import com.example.domain.UnifiedTradeNotificationPayload
import com.example.domain.formatCryptoPrice
import com.example.ui.notifications.TradeNotificationDispatcher
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class TradeSyncWorker(
  appContext: Context,
  params: WorkerParameters
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val db = NemotradeDatabase.getInstance(applicationContext)
    val repo = UnifiedTradeRepository(db.unifiedTradeDao(), db.notificationDao())
    val prefs = AppPreferencesStore(applicationContext)
    val dispatcher = TradeNotificationDispatcher(applicationContext)
    val notificationsEnabled = prefs.notificationsEnabledFlow.first()

    val backendUrl = prefs.backendUrlFlow.first()
    val workerToken = prefs.workerTokenFlow.first()
    if (workerToken.isNotBlank()) NetworkFactory.setWorkerAccessToken(workerToken)
    val api = NetworkFactory.createBackendApi(backendUrl)

    val authPair = resolveAuthTokens(workerToken)
    val vault = SecureBinanceVault(applicationContext)
    val hasFb = runCatching { FirebaseApp.getApps(applicationContext).isNotEmpty() }.getOrDefault(false)
    val uid = if (hasFb) runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull() ?: "local_pin_user" else "local_pin_user"
    val localCreds = vault.getCredentials(uid) ?: vault.getCredentials("local_pin_user")
    val activeEnv = UnifiedTradeMath.normalizeEnv(localCreds?.environment ?: "TESTNET")

    if (api != null && authPair != null) {
      val synced = runCatching {
        val unified = api.getUnifiedPositions(authPair.first, authPair.second, env = activeEnv, sync = 1)
        repo.ingestWorkerUnifiedSnapshot(unified)
        val newAckIds = mutableListOf<String>()
        for (notif in unified.pendingNotifications) {
          val payload = notif.toUnifiedPayload(activeEnv)
          if (repo.saveDeduplicatedNotification(payload)) {
            dispatcher.postUnifiedTradeNotification(payload, notificationsEnabled)
          }
          if (notif.id.isNotBlank()) newAckIds.add(notif.id)
        }
        if (newAckIds.isNotEmpty()) {
          runCatching {
            api.ackNotifications(authPair.first, authPair.second, AckNotificationsRequest(newAckIds, activeEnv))
          }
        }
      }
      if (synced.isSuccess) return Result.success()
    }

    if (localCreds != null) {
      val directClient = DirectBinanceFuturesClient()
      val directResult = runCatching {
        val acc = directClient.getFuturesAccount(localCreds.apiKey, localCreds.apiSecret, localCreds.environment)
        val openOrders = directClient.getOpenOrders(localCreds.apiKey, localCreds.apiSecret, localCreds.environment)
        val mode = if (localCreds.environment.equals("MAINNET", true)) "LIVE" else "TESTNET"
        val rec = repo.reconcileFromExchangeSnapshot(
          env = localCreds.environment,
          mode = mode,
          exchangePositions = acc.positions,
          openOrders = openOrders
        )
        for (pos in rec.newlyDetected) {
          val eventId = "manual_detect_${pos.positionKey}_${pos.openedAtMs}"
          val payload = UnifiedTradeNotificationPayload(
            eventId = eventId,
            eventType = "MANUAL_TRADE_DETECTED",
            category = "ORDER",
            title = "Manual Trade Detected: ${pos.symbol} ${pos.positionSide} ${pos.leverage}x",
            body = UnifiedTradeMath.formatNotificationBody(
              symbol = pos.symbol,
              origin = TradeOrigin.parse(pos.origin),
              positionSide = pos.positionSide,
              entryPrice = pos.entryPrice,
              quantity = pos.quantity,
              leverage = pos.leverage,
              stopLoss = pos.stopLoss,
              takeProfit = pos.takeProfit,
              currentPnlUsdt = pos.unrealizedPnlUsdt,
              tradeStatus = "OPEN"
            ),
            symbol = pos.symbol,
            environment = pos.environment,
            positionKey = pos.positionKey,
            origin = pos.origin,
            positionSide = pos.positionSide,
            entryPrice = pos.entryPrice,
            quantity = pos.quantity,
            leverage = pos.leverage,
            stopLoss = pos.stopLoss,
            takeProfit = pos.takeProfit,
            currentPnlUsdt = pos.unrealizedPnlUsdt,
            tradeStatus = "OPEN",
            urgent = false
          )
          if (repo.saveDeduplicatedNotification(payload)) {
            dispatcher.postUnifiedTradeNotification(payload, notificationsEnabled)
          }
        }
        for (closedPos in rec.closedPositions) {
          val trades = runCatching {
            directClient.getAccountTrades(localCreds.apiKey, localCreds.apiSecret, localCreds.environment, closedPos.symbol, 15)
          }.getOrDefault(emptyList())
          val exitTrade = trades.lastOrNull { it.time >= closedPos.openedAtMs - 10_000L }
          val exitPx = exitTrade?.price?.takeIf { it > 0.0 } ?: closedPos.markPrice.takeIf { it > 0.0 } ?: closedPos.entryPrice
          val isShort = closedPos.positionSide.equals("SHORT", true)
          val code = when {
            closedPos.liquidationPrice > 0.0 && ((isShort && exitPx >= closedPos.liquidationPrice) || (!isShort && exitPx <= closedPos.liquidationPrice)) ->
              ClosingReasonCode.LIQUIDATION
            closedPos.stopLoss > 0.0 && ((isShort && exitPx >= closedPos.stopLoss * 0.999) || (!isShort && exitPx <= closedPos.stopLoss * 1.001)) ->
              ClosingReasonCode.STOP_LOSS
            closedPos.takeProfit > 0.0 && ((isShort && exitPx <= closedPos.takeProfit * 1.001) || (!isShort && exitPx >= closedPos.takeProfit * 0.999)) ->
              ClosingReasonCode.TAKE_PROFIT
            else -> ClosingReasonCode.MANUAL
          }
          val report = repo.finalizeClosedPosition(
            pos = closedPos,
            exitPrice = exitPx,
            closingReason = "Background Exchange Close (${code.name})",
            closingReasonCode = code,
            exitOrderId = exitTrade?.orderId.orEmpty()
          )
          val eventId = "bg_close_${closedPos.positionKey}_${report.closedAtMs / 10_000L}"
          val payload = UnifiedTradeNotificationPayload(
            eventId = eventId,
            eventType = when (code) {
              ClosingReasonCode.STOP_LOSS -> "SL_TRIGGERED"
              ClosingReasonCode.TAKE_PROFIT -> "TP_TRIGGERED"
              else -> "POSITION_CLOSED"
            },
            category = "TRADE_CLOSE",
            title = "${closedPos.symbol} ${closedPos.positionSide} Closed • ${if (report.netPnlUsdt >= 0) "+" else ""}${"%.2f".format(report.netPnlUsdt)} USDT",
            body = UnifiedTradeMath.formatNotificationBody(
              symbol = closedPos.symbol,
              origin = TradeOrigin.parse(closedPos.origin),
              positionSide = closedPos.positionSide,
              entryPrice = closedPos.entryPrice,
              quantity = closedPos.quantity,
              leverage = closedPos.leverage,
              stopLoss = closedPos.stopLoss,
              takeProfit = closedPos.takeProfit,
              currentPnlUsdt = report.netPnlUsdt,
              tradeStatus = "CLOSED (${code.name})",
              extraNote = "Exit ${formatCryptoPrice(exitPx)} • Net ROE ${"%.2f".format(report.roePct)}%"
            ),
            symbol = closedPos.symbol,
            environment = closedPos.environment,
            positionKey = closedPos.positionKey,
            origin = closedPos.origin,
            positionSide = closedPos.positionSide,
            entryPrice = closedPos.entryPrice,
            quantity = closedPos.quantity,
            leverage = closedPos.leverage,
            stopLoss = closedPos.stopLoss,
            takeProfit = closedPos.takeProfit,
            currentPnlUsdt = report.netPnlUsdt,
            tradeStatus = "CLOSED",
            urgent = code == ClosingReasonCode.LIQUIDATION
          )
          if (repo.saveDeduplicatedNotification(payload)) {
            dispatcher.postUnifiedTradeNotification(payload, notificationsEnabled)
          }
        }
        for (missing in rec.missingProtection) {
          val eventId = "bg_prot_lost_${missing.positionKey}_${System.currentTimeMillis() / 120_000L}"
          val payload = UnifiedTradeNotificationPayload(
            eventId = eventId,
            eventType = "PROTECTIVE_ORDER_CANCELED",
            category = "KEEP_TRACKING",
            title = "Protection Alert: ${missing.symbol} SL Missing",
            body = UnifiedTradeMath.formatNotificationBody(
              symbol = missing.symbol,
              origin = TradeOrigin.parse(missing.origin),
              positionSide = missing.positionSide,
              entryPrice = missing.entryPrice,
              quantity = missing.quantity,
              leverage = missing.leverage,
              stopLoss = missing.stopLoss,
              takeProfit = missing.takeProfit,
              currentPnlUsdt = missing.unrealizedPnlUsdt,
              tradeStatus = "PROTECTION_MISSING"
            ),
            symbol = missing.symbol,
            environment = missing.environment,
            positionKey = missing.positionKey,
            origin = missing.origin,
            positionSide = missing.positionSide,
            entryPrice = missing.entryPrice,
            quantity = missing.quantity,
            leverage = missing.leverage,
            stopLoss = missing.stopLoss,
            takeProfit = missing.takeProfit,
            currentPnlUsdt = missing.unrealizedPnlUsdt,
            tradeStatus = "PROTECTION_MISSING",
            urgent = true
          )
          if (repo.saveDeduplicatedNotification(payload)) {
            dispatcher.postUnifiedTradeNotification(payload, notificationsEnabled)
          }
        }
      }
      if (directResult.isSuccess) return Result.success()
    }

    return Result.retry()
  }

  private suspend fun resolveAuthTokens(workerToken: String): Pair<String, String?>? {
    val hasFb = runCatching { FirebaseApp.getApps(applicationContext).isNotEmpty() }.getOrDefault(false)
    val user = if (hasFb) runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull() else null
    if (user != null) {
      val idToken = runCatching { user.getIdToken(false).await()?.token }.getOrNull()
      if (!idToken.isNullOrBlank()) {
        val acToken = runCatching { FirebaseAppCheck.getInstance().getAppCheckToken(false).await()?.token }.getOrNull()
        return "Bearer $idToken" to acToken
      }
    }
    if (workerToken.isNotBlank()) {
      return "Bearer $workerToken" to null
    }
    return null
  }
}

object TradeSyncScheduler {
  private const val PERIODIC_WORK_NAME = "nemotrade_background_trade_sync"
  private const val IMMEDIATE_WORK_NAME = "nemotrade_immediate_trade_sync"

  fun schedulePeriodic(context: Context) {
    val constraints = Constraints.Builder()
      .setRequiredNetworkType(NetworkType.CONNECTED)
      .build()
    val request = PeriodicWorkRequestBuilder<TradeSyncWorker>(15, TimeUnit.MINUTES)
      .setConstraints(constraints)
      .build()
    WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
      PERIODIC_WORK_NAME,
      ExistingPeriodicWorkPolicy.KEEP,
      request
    )
  }

  fun triggerImmediate(context: Context) {
    val constraints = Constraints.Builder()
      .setRequiredNetworkType(NetworkType.CONNECTED)
      .build()
    val request = OneTimeWorkRequestBuilder<TradeSyncWorker>()
      .setConstraints(constraints)
      .build()
    WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
      IMMEDIATE_WORK_NAME,
      ExistingWorkPolicy.REPLACE,
      request
    )
  }
}
