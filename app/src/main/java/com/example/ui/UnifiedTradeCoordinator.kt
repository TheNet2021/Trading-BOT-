package com.example.ui

import android.content.Context
import com.example.data.local.ClosedTradeReportEntity
import com.example.data.local.TradeExecutionEventEntity
import com.example.data.local.UnifiedPositionEntity
import com.example.data.model.SpotPosition
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceOpenOrderDto
import com.example.data.remote.BinanceUserDataStreamManager
import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.remote.NemotradeBackendApi
import com.example.data.remote.PlacedBinanceOrderDto
import com.example.data.remote.SetTrailingStopRequest
import com.example.data.remote.UserDataStreamEvent
import com.example.data.repository.UnifiedTradeRepository
import com.example.data.repository.toUnifiedPayload
import com.example.domain.ClosingReasonCode
import com.example.domain.ProtectionStatus
import com.example.domain.StreamConnectionState
import com.example.domain.TradeOrigin
import com.example.domain.UnifiedTradeMath
import com.example.domain.UnifiedTradeNotificationPayload
import com.example.domain.formatCryptoPrice
import com.example.ui.notifications.TradeNotificationDispatcher
import com.example.workers.TradeSyncScheduler
import kotlinx.coroutines.flow.Flow
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class UnifiedTradeCoordinator(
  private val repo: UnifiedTradeRepository,
  private val streamManager: BinanceUserDataStreamManager,
  private val dispatcher: TradeNotificationDispatcher?,
  private val directClient: DirectBinanceFuturesClient,
  private val notificationsEnabled: () -> Boolean,
  private val onRestGapSyncNeeded: suspend (String) -> Unit,
  private val onLiveActivity: (phase: String, title: String, detail: String, symbol: String, isPositive: Boolean) -> Unit
) {
  val streamConnectionState = streamManager.connectionState
  val streamEvents = streamManager.events

  private val lastLiqWarnMs = ConcurrentHashMap<String, Long>()
  private val lastConnectionLostAlertMs = ConcurrentHashMap<String, Long>()

  fun observeOpenPositions(env: String): Flow<List<UnifiedPositionEntity>> =
    repo.observeOpenPositions(env)

  fun observeClosedReports(env: String): Flow<List<ClosedTradeReportEntity>> =
    repo.observeClosedReports(env)

  fun observePosition(positionKey: String): Flow<UnifiedPositionEntity?> =
    repo.observePosition(positionKey)

  fun observeLatestClosedReport(positionKey: String): Flow<ClosedTradeReportEntity?> =
    repo.observeLatestClosedReport(positionKey)

  fun observeEvents(positionKey: String): Flow<List<TradeExecutionEventEntity>> =
    repo.observeEvents(positionKey)

  fun startStreamIfNeeded(
    tradingMode: String,
    binanceConnected: Boolean,
    binanceEnv: String,
    workerPairProvider: suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>?,
    directCredsProvider: () -> Triple<String, String, String>?
  ) {
    val normMode = UnifiedTradeMath.normalizeMode(tradingMode)
    if (normMode == "PAPER" || !binanceConnected) {
      streamManager.stop("Not in live/testnet Binance mode")
      return
    }
    val targetEnv = UnifiedTradeMath.normalizeEnv(binanceEnv)
    streamManager.start(targetEnv, workerPairProvider, directCredsProvider)
  }

  fun stopStream(reason: String = "Disconnected") {
    streamManager.stop(reason)
  }

  fun triggerBackgroundSync(context: Context?) {
    context?.let { TradeSyncScheduler.triggerImmediate(it) }
  }

  suspend fun emitAndPersistNotification(payload: UnifiedTradeNotificationPayload) {
    val inserted = repo.saveDeduplicatedNotification(payload)
    if (inserted) {
      dispatcher?.postUnifiedTradeNotification(payload, notificationsEnabled())
    }
  }

  suspend fun recordPlacedOrder(
    env: String,
    mode: String,
    origin: TradeOrigin,
    placed: PlacedBinanceOrderDto,
    requestedSl: Double,
    requestedTp: Double,
    leverage: Int,
    marginType: String,
    trailingEnabled: Boolean
  ): UnifiedPositionEntity {
    val entity = repo.recordPlacedOrderUnified(
      env = env,
      mode = mode,
      origin = origin,
      placed = placed,
      requestedStopLoss = requestedSl,
      requestedTakeProfit = requestedTp,
      leverage = leverage,
      marginType = marginType,
      trailingEnabled = trailingEnabled
    )

    val fillPx = entity.entryPrice
    if (placed.emergencyClosed) {
      emitNotificationForPosition(
        pos = entity,
        eventType = "EMERGENCY_CLOSURE",
        category = "ORDER",
        title = "EMERGENCY CLOSE: ${entity.symbol} (SL Rejected)",
        tradeStatus = "EMERGENCY_CLOSED",
        extraNote = placed.emergencyReason ?: "Stop Loss failed verification; position emergency-closed.",
        urgent = true,
        eventId = "em_close_${entity.positionKey}_${placed.orderId}"
      )
      onLiveActivity("EMERGENCY", "Emergency Closed ${entity.symbol}", placed.emergencyReason.orEmpty(), entity.symbol, false)
    } else {
      val openType = if (origin == TradeOrigin.AI) "AI_TRADE_OPENED" else "ENTRY_FULL_FILL"
      val openTitle = if (origin == TradeOrigin.AI) {
        "AI Trade Opened: ${entity.symbol} ${entity.positionSide} ${entity.leverage}x"
      } else {
        "Trade Filled: ${entity.symbol} ${entity.positionSide} ${entity.leverage}x"
      }
      emitNotificationForPosition(
        pos = entity,
        eventType = openType,
        category = if (origin == TradeOrigin.AI) "AI" else "ORDER",
        title = openTitle,
        tradeStatus = "OPEN",
        extraNote = "Order ${placed.orderId} filled @ ${formatCryptoPrice(fillPx)}",
        urgent = false,
        eventId = "${openType.lowercase(Locale.US)}_${entity.positionKey}_${placed.orderId}"
      )

      if (placed.stopLossVerified && requestedSl > 0.0) {
        emitNotificationForPosition(
          pos = entity,
          eventType = "SL_PLACED",
          category = "KEEP_TRACKING",
          title = "Stop Loss Verified: ${entity.symbol}",
          tradeStatus = "SL_ACTIVE",
          extraNote = "SL Order ${placed.stopLossOrderId.orEmpty()} @ ${formatCryptoPrice(requestedSl)}",
          urgent = false,
          eventId = "sl_placed_${entity.positionKey}_${placed.stopLossOrderId ?: placed.orderId}"
        )
      } else if (requestedSl > 0.0 && !placed.stopLossVerified) {
        emitNotificationForPosition(
          pos = entity,
          eventType = "PROTECTIVE_ORDER_REJECTED",
          category = "KEEP_TRACKING",
          title = "Stop Loss Alert: ${entity.symbol}",
          tradeStatus = "SL_UNVERIFIED",
          extraNote = placed.bracketWarning ?: "Stop Loss requires immediate verification",
          urgent = true,
          eventId = "sl_rej_${entity.positionKey}_${placed.orderId}"
        )
      }

      if (placed.takeProfitVerified && requestedTp > 0.0) {
        emitNotificationForPosition(
          pos = entity,
          eventType = "TP_PLACED",
          category = "KEEP_TRACKING",
          title = "Take Profit Verified: ${entity.symbol}",
          tradeStatus = "TP_ACTIVE",
          extraNote = "TP Order ${placed.takeProfitOrderId.orEmpty()} @ ${formatCryptoPrice(requestedTp)}",
          urgent = false,
          eventId = "tp_placed_${entity.positionKey}_${placed.takeProfitOrderId ?: placed.orderId}"
        )
      }
    }
    return entity
  }

  suspend fun upsertPaperPosition(
    pos: SpotPosition,
    origin: TradeOrigin,
    entryOrderId: String,
    trailingEnabled: Boolean = true
  ) {
    val key = UnifiedTradeMath.positionKey("PAPER", pos.symbol, pos.positionSide)
    val now = System.currentTimeMillis()
    val openedAt = pos.createdAt?.toDate()?.time ?: now
    val entity = UnifiedPositionEntity(
      positionKey = key,
      environment = "PAPER",
      mode = "PAPER",
      origin = origin.name,
      symbol = pos.symbol.uppercase(),
      positionSide = if (pos.positionSide.equals("SHORT", true)) "SHORT" else "LONG",
      leverage = pos.leverage.toInt().coerceAtLeast(1),
      marginType = "ISOLATED",
      openedAtMs = openedAt,
      entryPrice = pos.entryPrice,
      markPrice = pos.currentPrice.takeIf { it > 0.0 } ?: pos.entryPrice,
      quantity = pos.quantity,
      origQty = pos.quantity,
      executedQty = pos.quantity,
      notionalUsdt = pos.notionalUsdt,
      initialMarginUsdt = pos.effectiveMarginUsdt(),
      maintenanceMarginUsdt = pos.notionalUsdt * 0.005,
      unrealizedPnlUsdt = pos.unrealizedPnlUsdt,
      realizedPnlUsdt = 0.0,
      entryFeeUsdt = pos.notionalUsdt * 0.0004,
      exitFeeUsdt = 0.0,
      fundingFeeUsdt = 0.0,
      liquidationPrice = 0.0,
      stopLoss = pos.stopLoss,
      takeProfit = pos.takeProfit,
      entryOrderId = entryOrderId,
      entryOrderStatus = "FILLED",
      stopLossOrderId = if (pos.stopLoss > 0.0) "PAPER-SL-${pos.symbol}" else "",
      takeProfitOrderId = if (pos.takeProfit > 0.0) "PAPER-TP-${pos.symbol}" else "",
      stopLossVerified = pos.stopLoss > 0.0,
      takeProfitVerified = pos.takeProfit > 0.0,
      stopLossStatus = if (pos.stopLoss > 0.0) ProtectionStatus.VERIFIED.name else ProtectionStatus.NONE.name,
      takeProfitStatus = if (pos.takeProfit > 0.0) ProtectionStatus.VERIFIED.name else ProtectionStatus.NONE.name,
      trailingStopEnabled = trailingEnabled,
      status = "OPEN",
      lastSyncAtMs = now
    )
    repo.upsertPosition(entity)
    repo.recordExecutionEvent(
      positionKey = key,
      env = "PAPER",
      symbol = entity.symbol,
      eventType = if (origin == TradeOrigin.AI) "AI_TRADE_OPENED" else "ENTRY_FULL_FILL",
      title = "${origin.name} Paper ${entity.positionSide} ${entity.leverage}x",
      detail = "Entry ${formatCryptoPrice(entity.entryPrice)} • SL ${formatCryptoPrice(entity.stopLoss)} • TP ${formatCryptoPrice(entity.takeProfit)}",
      price = entity.entryPrice,
      quantity = entity.quantity,
      orderId = entryOrderId,
      createdAtMs = now,
      customId = "paper_open_${key}_$openedAt"
    )
    emitNotificationForPosition(
      pos = entity,
      eventType = if (origin == TradeOrigin.AI) "AI_TRADE_OPENED" else "ENTRY_FULL_FILL",
      category = if (origin == TradeOrigin.AI) "AI" else "ORDER",
      title = "${if (origin == TradeOrigin.AI) "AI Paper" else "Paper"} Trade Opened: ${entity.symbol} ${entity.positionSide}",
      tradeStatus = "OPEN (PAPER)",
      urgent = false,
      eventId = "paper_open_${key}_$openedAt"
    )
  }

  suspend fun closePaperPositionUnified(
    pos: SpotPosition,
    exitPrice: Double,
    closingReason: String,
    closingReasonCode: ClosingReasonCode
  ): ClosedTradeReportEntity? {
    val key = UnifiedTradeMath.positionKey("PAPER", pos.symbol, pos.positionSide)
    val existing = repo.getPosition(key) ?: UnifiedPositionEntity(
      positionKey = key,
      environment = "PAPER",
      mode = "PAPER",
      origin = TradeOrigin.MANUAL.name,
      symbol = pos.symbol.uppercase(),
      positionSide = if (pos.positionSide.equals("SHORT", true)) "SHORT" else "LONG",
      leverage = pos.leverage.toInt().coerceAtLeast(1),
      marginType = "ISOLATED",
      openedAtMs = pos.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
      entryPrice = pos.entryPrice,
      markPrice = exitPrice,
      quantity = pos.quantity,
      origQty = pos.quantity,
      executedQty = pos.quantity,
      notionalUsdt = pos.notionalUsdt,
      initialMarginUsdt = pos.effectiveMarginUsdt(),
      maintenanceMarginUsdt = 0.0,
      unrealizedPnlUsdt = pos.unrealizedPnlUsdt,
      realizedPnlUsdt = 0.0,
      entryFeeUsdt = pos.notionalUsdt * 0.0004,
      exitFeeUsdt = 0.0,
      fundingFeeUsdt = 0.0,
      liquidationPrice = 0.0,
      stopLoss = pos.stopLoss,
      takeProfit = pos.takeProfit,
      entryOrderId = pos.id,
      entryOrderStatus = "FILLED",
      stopLossOrderId = "",
      takeProfitOrderId = "",
      stopLossVerified = pos.stopLoss > 0.0,
      takeProfitVerified = pos.takeProfit > 0.0,
      stopLossStatus = ProtectionStatus.TRIGGERED.name,
      takeProfitStatus = ProtectionStatus.TRIGGERED.name,
      trailingStopEnabled = true,
      status = "OPEN",
      lastSyncAtMs = System.currentTimeMillis()
    )
    return repo.finalizeClosedPosition(
      pos = existing,
      exitPrice = exitPrice,
      closingReason = closingReason,
      closingReasonCode = closingReasonCode
    )
  }

  suspend fun syncPaperMarks(positions: List<SpotPosition>) {
    val now = System.currentTimeMillis()
    for (p in positions.filter { it.status == "OPEN" && it.mode == "PAPER" }) {
      val key = UnifiedTradeMath.positionKey("PAPER", p.symbol, p.positionSide)
      val existing = repo.getPosition(key)
      if (existing != null) {
        repo.upsertPosition(
          existing.copy(
            markPrice = p.currentPrice,
            unrealizedPnlUsdt = p.unrealizedPnlUsdt,
            stopLoss = p.stopLoss,
            takeProfit = p.takeProfit,
            stopLossVerified = p.stopLoss > 0.0,
            takeProfitVerified = p.takeProfit > 0.0,
            lastSyncAtMs = now
          )
        )
      }
    }
  }

  suspend fun syncExchangeSnapshot(
    env: String,
    mode: String,
    api: NemotradeBackendApi?,
    bearer: String?,
    appCheck: String?,
    exchangePositions: List<BinanceFuturesPositionDto>,
    openOrders: List<BinanceOpenOrderDto>,
    fundingBySymbol: Map<String, Double> = emptyMap(),
    exitOrderLookup: suspend (UnifiedPositionEntity) -> Pair<Double, String>?
  ) {
    val normEnv = UnifiedTradeMath.normalizeEnv(env)
    val now = System.currentTimeMillis()
    // Pull worker unified positions if worker is reachable
    if (api != null && bearer != null) {
      val workerRes = runCatching {
        api.getUnifiedPositions(bearer, appCheck, env = normEnv, sync = 1)
      }.getOrNull()
      if (workerRes != null) {
        repo.ingestWorkerUnifiedSnapshot(workerRes)
        val ackIds = mutableListOf<String>()
        for (n in workerRes.pendingNotifications) {
          emitAndPersistNotification(n.toUnifiedPayload(normEnv))
          if (n.id.isNotBlank()) ackIds.add(n.id)
        }
        if (ackIds.isNotEmpty()) {
          runCatching { api.ackNotifications(bearer, appCheck, com.example.data.remote.AckNotificationsRequest(ackIds, normEnv)) }
        }
      }
    }

    val rec = repo.reconcileFromExchangeSnapshot(normEnv, mode, exchangePositions, openOrders)
    for (detected in rec.newlyDetected) {
      val withFunding = fundingBySymbol[detected.symbol]?.let { f ->
        detected.copy(fundingFeeUsdt = f).also { repo.upsertPosition(it) }
      } ?: detected
      emitNotificationForPosition(
        pos = withFunding,
        eventType = "MANUAL_TRADE_DETECTED",
        category = "ORDER",
        title = "Manual Trade Detected: ${withFunding.symbol} ${withFunding.positionSide} ${withFunding.leverage}x",
        tradeStatus = "OPEN",
        urgent = false,
        eventId = "manual_detect_${withFunding.positionKey}_${withFunding.openedAtMs}"
      )
      onLiveActivity("MANUAL_DETECTED", "Manual Position: ${withFunding.symbol}", "${withFunding.positionSide} ${withFunding.leverage}x @ ${formatCryptoPrice(withFunding.entryPrice)}", withFunding.symbol, true)
    }

    for (missing in rec.missingProtection) {
      emitNotificationForPosition(
        pos = missing,
        eventType = "PROTECTIVE_ORDER_CANCELED",
        category = "KEEP_TRACKING",
        title = "Protection Alert: ${missing.symbol} SL Missing",
        tradeStatus = "PROTECTION_MISSING",
        extraNote = "Exchange Stop Loss order disappeared.",
        urgent = true,
        eventId = "prot_missing_${missing.positionKey}_${now / 120_000L}"
      )
    }

    // Liquidation proximity alert (< 12% away)
    for (fp in exchangePositions.filter { abs(it.positionAmt) > 0.0 && it.liquidationPrice > 0.0 && it.markPrice > 0.0 }) {
      val side = if (fp.positionSide.equals("SHORT", true) || fp.positionAmt < 0.0) "SHORT" else "LONG"
      val pk = UnifiedTradeMath.positionKey(normEnv, fp.symbol, side)
      val distPct = UnifiedTradeMath.computeLiquidationDistancePct(fp.markPrice, fp.liquidationPrice)
      val lastWarn = lastLiqWarnMs[pk] ?: 0L
      if (distPct < 12.0 && now - lastWarn > 5 * 60_000L) {
        lastLiqWarnMs[pk] = now
        val entity = repo.getPosition(pk) ?: continue
        emitNotificationForPosition(
          pos = entity,
          eventType = "LIQUIDATION_WARNING",
          category = "KEEP_TRACKING",
          title = "Liquidation Warning: ${entity.symbol} (${"%.1f".format(distPct)}% away)",
          tradeStatus = "LIQUIDATION_RISK",
          extraNote = "Mark ${formatCryptoPrice(fp.markPrice)} vs Liq ${formatCryptoPrice(fp.liquidationPrice)}",
          urgent = true,
          eventId = "liq_warn_${pk}_${now / 300_000L}"
        )
      }
    }

    for (closedPos in rec.closedPositions) {
      val lookup = exitOrderLookup(closedPos)
      val exitPx = lookup?.first?.takeIf { it > 0.0 } ?: closedPos.markPrice.takeIf { it > 0.0 } ?: closedPos.entryPrice
      val exitOrderId = lookup?.second.orEmpty()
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
        closingReason = "Exchange Position Closed (${code.name})",
        closingReasonCode = code,
        exitOrderId = exitOrderId
      )
      emitNotificationForPosition(
        pos = closedPos.copy(unrealizedPnlUsdt = report.netPnlUsdt),
        eventType = when (code) {
          ClosingReasonCode.STOP_LOSS -> "SL_TRIGGERED"
          ClosingReasonCode.TAKE_PROFIT -> "TP_TRIGGERED"
          else -> "POSITION_CLOSED"
        },
        category = "TRADE_CLOSE",
        title = "${closedPos.symbol} ${closedPos.positionSide} Closed • ${if (report.netPnlUsdt >= 0) "+" else ""}${"%.2f".format(report.netPnlUsdt)} USDT",
        tradeStatus = "CLOSED (${code.name})",
        extraNote = "Exit ${formatCryptoPrice(exitPx)} • Net ROE ${"%.2f".format(report.roePct)}%",
        urgent = code == ClosingReasonCode.LIQUIDATION,
        eventId = "close_${closedPos.positionKey}_${report.closedAtMs / 5000L}"
      )
    }
  }

  suspend fun handleUserDataStreamEvent(ev: UserDataStreamEvent) {
    when (ev) {
      is UserDataStreamEvent.ConnectionStateChanged -> {
        if (ev.state == StreamConnectionState.RECONNECTING || ev.state == StreamConnectionState.ERROR) {
          val now = System.currentTimeMillis()
          val last = lastConnectionLostAlertMs[ev.environment] ?: 0L
          if (now - last > 120_000L && ev.reason.isNotBlank()) {
            lastConnectionLostAlertMs[ev.environment] = now
            val open = repo.getPosition(UnifiedTradeMath.positionKey(ev.environment, "", "LONG")) // optional lookup
            emitAndPersistNotification(
              UnifiedTradeNotificationPayload(
                eventId = "conn_lost_${ev.environment}_${now / 120_000L}",
                eventType = "TRACKING_CONNECTION_LOST",
                category = "SYSTEM",
                title = "Tracking Connection Lost (${ev.environment})",
                body = "Pair: ALL | Side: STREAM 1x (AI)\nEntry: 0 | Qty: 0\nSL: NONE | TP: NONE\nPnL: 0.00 USDT | Status: RECONNECTING (${ev.reason})",
                symbol = "",
                environment = ev.environment,
                positionKey = open?.positionKey.orEmpty(),
                origin = "AI",
                positionSide = "STREAM",
                entryPrice = 0.0,
                quantity = 0.0,
                leverage = 1,
                stopLoss = 0.0,
                takeProfit = 0.0,
                currentPnlUsdt = 0.0,
                tradeStatus = "RECONNECTING",
                urgent = true
              )
            )
          }
        }
      }

      is UserDataStreamEvent.ReconnectedNeedRestSync -> {
        onRestGapSyncNeeded(ev.environment)
      }

      is UserDataStreamEvent.OrderTradeUpdate -> {
        val pk = UnifiedTradeMath.positionKey(ev.environment, ev.symbol, ev.positionSide)
        val existing = repo.getPosition(pk)
        val now = ev.eventTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val isStopOrder = ev.orderType.contains("STOP", true) && !ev.orderType.contains("TAKE_PROFIT", true)
        val isTpOrder = ev.orderType.contains("TAKE_PROFIT", true)

        if (!isStopOrder && !isTpOrder && !ev.reduceOnly && !ev.closePosition) {
          when (ev.orderStatus) {
            "PARTIALLY_FILLED" -> {
              existing?.let {
                repo.upsertPosition(
                  it.copy(
                    entryOrderId = ev.orderId,
                    entryOrderStatus = "PARTIALLY_FILLED",
                    origQty = ev.origQty.takeIf { q -> q > 0.0 } ?: it.origQty,
                    executedQty = ev.cumulativeFilledQty.takeIf { q -> q > 0.0 } ?: it.executedQty,
                    entryFeeUsdt = it.entryFeeUsdt + ev.commissionUsdt,
                    lastSyncAtMs = now
                  )
                )
                emitNotificationForPosition(
                  pos = it,
                  eventType = "ENTRY_PARTIAL_FILL",
                  category = "ORDER",
                  title = "Entry Partially Filled: ${ev.symbol}",
                  tradeStatus = "PARTIALLY_FILLED",
                  extraNote = "Filled ${"%.4f".format(ev.cumulativeFilledQty)} / ${"%.4f".format(ev.origQty)}",
                  urgent = false,
                  eventId = "partial_${pk}_${ev.orderId}_${ev.cumulativeFilledQty}"
                )
              }
            }
            "FILLED" -> {
              existing?.let {
                repo.upsertPosition(
                  it.copy(
                    entryOrderId = ev.orderId,
                    entryOrderStatus = "FILLED",
                    origQty = ev.origQty.takeIf { q -> q > 0.0 } ?: it.origQty,
                    executedQty = ev.cumulativeFilledQty.takeIf { q -> q > 0.0 } ?: it.executedQty,
                    lastSyncAtMs = now
                  )
                )
              }
            }
          }
        } else if (isStopOrder || isTpOrder) {
          when (ev.orderStatus) {
            "CANCELED", "EXPIRED", "REJECTED" -> {
              val eventType = if (ev.orderStatus == "REJECTED") "PROTECTIVE_ORDER_REJECTED" else "PROTECTIVE_ORDER_CANCELED"
              existing?.let {
                val updated = if (isStopOrder) {
                  it.copy(stopLossVerified = false, stopLossStatus = ev.orderStatus, lastSyncAtMs = now)
                } else {
                  it.copy(takeProfitVerified = false, takeProfitStatus = ev.orderStatus, lastSyncAtMs = now)
                }
                repo.upsertPosition(updated)
                emitNotificationForPosition(
                  pos = updated,
                  eventType = eventType,
                  category = "KEEP_TRACKING",
                  title = "${if (isStopOrder) "Stop Loss" else "Take Profit"} ${ev.orderStatus}: ${ev.symbol}",
                  tradeStatus = "PROTECTION_${ev.orderStatus}",
                  extraNote = "Order ${ev.orderId} trigger ${formatCryptoPrice(ev.stopPrice)}",
                  urgent = isStopOrder,
                  eventId = "prot_${eventType}_${pk}_${ev.orderId}"
                )
              }
            }
            "FILLED" -> {
              val eventType = if (isStopOrder) "SL_TRIGGERED" else "TP_TRIGGERED"
              repo.recordExecutionEvent(
                positionKey = pk,
                env = ev.environment,
                symbol = ev.symbol,
                eventType = eventType,
                title = "${if (isStopOrder) "Stop Loss" else "Take Profit"} Triggered",
                detail = "Order ${ev.orderId} filled @ ${formatCryptoPrice(ev.avgPrice.takeIf { p -> p > 0.0 } ?: ev.stopPrice)} • PnL ${"%.2f".format(ev.realizedProfitUsdt)}",
                price = ev.avgPrice.takeIf { p -> p > 0.0 } ?: ev.stopPrice,
                quantity = ev.cumulativeFilledQty,
                orderId = ev.orderId,
                createdAtMs = now,
                customId = "trigger_${pk}_${ev.orderId}"
              )
              onRestGapSyncNeeded(ev.environment)
            }
          }
        }
      }

      is UserDataStreamEvent.AccountUpdate -> {
        for (p in ev.positions) {
          if (abs(p.positionAmt) <= 0.0) {
            onRestGapSyncNeeded(ev.environment)
            continue
          }
          val pk = UnifiedTradeMath.positionKey(ev.environment, p.symbol, p.positionSide)
          val existing = repo.getPosition(pk)
          if (existing != null) {
            repo.upsertPosition(
              existing.copy(
                quantity = abs(p.positionAmt),
                entryPrice = p.entryPrice.takeIf { it > 0.0 } ?: existing.entryPrice,
                unrealizedPnlUsdt = p.unrealizedPnlUsdt,
                marginType = p.marginType,
                initialMarginUsdt = p.isolatedWalletUsdt.takeIf { it > 0.0 } ?: existing.initialMarginUsdt,
                lastSyncAtMs = ev.eventTimeMs
              )
            )
          } else {
            onRestGapSyncNeeded(ev.environment)
          }
        }
      }

      is UserDataStreamEvent.MarginCallWarning -> {
        val pk = UnifiedTradeMath.positionKey(ev.environment, ev.symbol, ev.positionSide)
        val existing = repo.getPosition(pk)
        val pos = existing ?: UnifiedPositionEntity(
          positionKey = pk,
          environment = ev.environment,
          mode = if (ev.environment == "MAINNET") "LIVE" else "TESTNET",
          origin = TradeOrigin.MANUAL.name,
          symbol = ev.symbol,
          positionSide = ev.positionSide,
          leverage = 1,
          marginType = "ISOLATED",
          openedAtMs = ev.eventTimeMs,
          entryPrice = ev.markPrice,
          markPrice = ev.markPrice,
          quantity = 0.0,
          origQty = 0.0,
          executedQty = 0.0,
          notionalUsdt = 0.0,
          initialMarginUsdt = ev.maintenanceMarginUsdt,
          maintenanceMarginUsdt = ev.maintenanceMarginUsdt,
          unrealizedPnlUsdt = ev.unrealizedPnlUsdt,
          realizedPnlUsdt = 0.0,
          entryFeeUsdt = 0.0,
          exitFeeUsdt = 0.0,
          fundingFeeUsdt = 0.0,
          liquidationPrice = 0.0,
          stopLoss = 0.0,
          takeProfit = 0.0,
          entryOrderId = "",
          entryOrderStatus = "OPEN",
          stopLossOrderId = "",
          takeProfitOrderId = "",
          stopLossVerified = false,
          takeProfitVerified = false,
          stopLossStatus = "NONE",
          takeProfitStatus = "NONE",
          trailingStopEnabled = true,
          status = "OPEN",
          lastSyncAtMs = ev.eventTimeMs
        )
        emitNotificationForPosition(
          pos = pos,
          eventType = "LIQUIDATION_WARNING",
          category = "KEEP_TRACKING",
          title = "MARGIN CALL WARNING: ${ev.symbol} ${ev.positionSide}",
          tradeStatus = "MARGIN_CALL",
          extraNote = "Mark ${formatCryptoPrice(ev.markPrice)} • Maint Margin $${"%.2f".format(ev.maintenanceMarginUsdt)}",
          urgent = true,
          eventId = "margin_call_${pk}_${ev.eventTimeMs / 60_000L}"
        )
      }

      is UserDataStreamEvent.LeverageConfigUpdate -> {
        onRestGapSyncNeeded(ev.environment)
      }
    }
  }

  suspend fun toggleTrailingStop(
    position: UnifiedPositionEntity,
    enabled: Boolean,
    api: NemotradeBackendApi?,
    bearer: String?,
    appCheck: String?
  ) {
    val updated = position.copy(trailingStopEnabled = enabled, lastSyncAtMs = System.currentTimeMillis())
    repo.upsertPosition(updated)
    if (api != null && bearer != null && position.environment != "PAPER") {
      runCatching {
        api.setPositionTrailing(
          bearer,
          appCheck,
          SetTrailingStopRequest(
            symbol = position.symbol,
            positionSide = position.positionSide,
            enabled = enabled,
            environment = position.environment
          )
        )
      }
    }
    repo.recordExecutionEvent(
      positionKey = position.positionKey,
      env = position.environment,
      symbol = position.symbol,
      eventType = "KEEP_TRACKING_UPDATE",
      title = if (enabled) "Trailing Protection Enabled" else "Trailing Protection Paused",
      detail = "User set trailing protection = ${if (enabled) "ON" else "OFF"}"
    )
  }

  suspend fun persistProtectionUpdate(
    updated: UnifiedPositionEntity,
    detail: String
  ) {
    repo.upsertPosition(updated)
    repo.recordExecutionEvent(
      positionKey = updated.positionKey,
      env = updated.environment,
      symbol = updated.symbol,
      eventType = "PROTECTION_UPDATED",
      title = "SL/TP Brackets Updated",
      detail = detail,
      price = updated.stopLoss,
      quantity = updated.quantity,
      orderId = updated.stopLossOrderId.ifBlank { updated.takeProfitOrderId }
    )
  }

  suspend fun fetchBinanceOrderHistory(
    env: String,
    symbol: String,
    api: NemotradeBackendApi?,
    bearer: String?,
    appCheck: String?,
    localCreds: Triple<String, String, String>?
  ): List<BinanceOpenOrderDto> {
    if (env == "PAPER") return emptyList()
    return runCatching {
      if (api != null && bearer != null) {
        api.getFuturesAllOrders(bearer, appCheck, symbol = symbol, limit = 40).orders
      } else {
        throw IllegalStateException("No Worker")
      }
    }.recoverCatching {
      if (localCreds != null) {
        directClient.getAllOrders(localCreds.first, localCreds.second, localCreds.third, symbol, 40)
      } else emptyList()
    }.getOrElse { emptyList() }
  }

  private suspend fun emitNotificationForPosition(
    pos: UnifiedPositionEntity,
    eventType: String,
    category: String,
    title: String,
    tradeStatus: String,
    extraNote: String = "",
    urgent: Boolean,
    eventId: String
  ) {
    val origin = TradeOrigin.parse(pos.origin)
    val body = UnifiedTradeMath.formatNotificationBody(
      symbol = pos.symbol,
      origin = origin,
      positionSide = pos.positionSide,
      entryPrice = pos.entryPrice,
      quantity = pos.quantity,
      leverage = pos.leverage,
      stopLoss = pos.stopLoss,
      takeProfit = pos.takeProfit,
      currentPnlUsdt = pos.unrealizedPnlUsdt,
      tradeStatus = tradeStatus,
      extraNote = extraNote
    )
    emitAndPersistNotification(
      UnifiedTradeNotificationPayload(
        eventId = eventId,
        eventType = eventType,
        category = category,
        title = title,
        body = body,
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
        tradeStatus = tradeStatus,
        urgent = urgent
      )
    )
  }
}
