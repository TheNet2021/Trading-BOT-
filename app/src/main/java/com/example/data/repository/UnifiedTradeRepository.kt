package com.example.data.repository

import com.example.data.local.AppNotificationDao
import com.example.data.local.AppNotificationEntity
import com.example.data.local.ClosedTradeReportEntity
import com.example.data.local.TradeExecutionEventEntity
import com.example.data.local.UnifiedPositionEntity
import com.example.data.local.UnifiedTradeDao
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceOpenOrderDto
import com.example.data.remote.PlacedBinanceOrderDto
import com.example.data.remote.UnifiedPositionsResponse
import com.example.data.remote.WorkerClosedTradeRecordDto
import com.example.data.remote.WorkerNotificationDto
import com.example.data.remote.WorkerTrackedPositionDto
import com.example.domain.ClosingReasonCode
import com.example.domain.ProtectionStatus
import com.example.domain.TradeOrigin
import com.example.domain.UnifiedTradeMath
import com.example.domain.UnifiedTradeNotificationPayload
import kotlinx.coroutines.flow.Flow
import kotlin.math.abs

class UnifiedTradeRepository(
  private val dao: UnifiedTradeDao,
  private val notificationDao: AppNotificationDao
) {
  fun observeOpenPositions(env: String): Flow<List<UnifiedPositionEntity>> =
    dao.observeOpenPositionsByEnv(UnifiedTradeMath.normalizeEnv(env))

  fun observePosition(positionKey: String): Flow<UnifiedPositionEntity?> =
    dao.observePositionByKey(positionKey)

  fun observeClosedReports(env: String): Flow<List<ClosedTradeReportEntity>> =
    dao.observeClosedReportsByEnv(UnifiedTradeMath.normalizeEnv(env))

  fun observeLatestClosedReport(positionKey: String): Flow<ClosedTradeReportEntity?> =
    dao.observeLatestClosedReportForPosition(positionKey)

  fun observeEvents(positionKey: String): Flow<List<TradeExecutionEventEntity>> =
    dao.observeEventsForPosition(positionKey)

  suspend fun getPosition(positionKey: String): UnifiedPositionEntity? =
    dao.getPositionByKey(positionKey)

  suspend fun upsertPosition(pos: UnifiedPositionEntity) {
    dao.upsertPosition(pos)
  }

  suspend fun recordExecutionEvent(
    positionKey: String,
    env: String,
    symbol: String,
    eventType: String,
    title: String,
    detail: String,
    price: Double = 0.0,
    quantity: Double = 0.0,
    orderId: String = "",
    createdAtMs: Long = System.currentTimeMillis(),
    customId: String? = null
  ) {
    val normEnv = UnifiedTradeMath.normalizeEnv(env)
    val eventId = customId ?: "${eventType}_${positionKey}_${createdAtMs}"
    dao.insertEvent(
      TradeExecutionEventEntity(
        id = eventId,
        positionKey = positionKey,
        environment = normEnv,
        symbol = symbol.uppercase(),
        eventType = eventType,
        title = title,
        detail = detail,
        price = price,
        quantity = quantity,
        orderId = orderId,
        createdAtMs = createdAtMs
      )
    )
  }

  suspend fun saveDeduplicatedNotification(payload: UnifiedTradeNotificationPayload): Boolean {
    val entity = AppNotificationEntity(
      category = payload.category,
      title = payload.title,
      body = payload.body,
      symbol = payload.symbol,
      createdAtMs = payload.createdAtMs,
      isRead = false,
      eventId = payload.eventId,
      environment = payload.environment,
      positionKey = payload.positionKey,
      origin = payload.origin,
      positionSide = payload.positionSide,
      entryPrice = payload.entryPrice,
      quantity = payload.quantity,
      leverage = payload.leverage,
      stopLoss = payload.stopLoss,
      takeProfit = payload.takeProfit,
      currentPnlUsdt = payload.currentPnlUsdt,
      tradeStatus = payload.tradeStatus,
      urgent = payload.urgent
    )
    return notificationDao.insertIfNew(entity)
  }

  suspend fun recordPlacedOrderUnified(
    env: String,
    mode: String,
    origin: TradeOrigin,
    placed: PlacedBinanceOrderDto,
    requestedStopLoss: Double,
    requestedTakeProfit: Double,
    leverage: Int,
    marginType: String,
    trailingEnabled: Boolean = true
  ): UnifiedPositionEntity {
    val normEnv = UnifiedTradeMath.normalizeEnv(env)
    val posSide = when {
      placed.positionSide.equals("SHORT", true) -> "SHORT"
      placed.positionSide.equals("LONG", true) -> "LONG"
      placed.side.equals("SELL", true) -> "SHORT"
      else -> "LONG"
    }
    val key = UnifiedTradeMath.positionKey(normEnv, placed.symbol, posSide)
    val existing = dao.getPositionByKey(key)
    val now = System.currentTimeMillis()
    val fillPx = placed.avgFillPrice.takeIf { it > 0.0 } ?: placed.price
    val qty = placed.executedQty.takeIf { it > 0.0 } ?: placed.origQty
    val notional = (qty * fillPx).takeIf { it > 0.0 } ?: placed.cummulativeQuoteQty
    val initMargin = if (leverage > 0) notional / leverage.toDouble() else notional
    val slStatus = placed.stopLossStatus ?: when {
      placed.stopLossVerified -> ProtectionStatus.VERIFIED.name
      requestedStopLoss > 0.0 -> ProtectionStatus.PENDING.name
      else -> ProtectionStatus.NONE.name
    }
    val tpStatus = placed.takeProfitStatus ?: when {
      placed.takeProfitVerified -> ProtectionStatus.VERIFIED.name
      requestedTakeProfit > 0.0 -> ProtectionStatus.PENDING.name
      else -> ProtectionStatus.NONE.name
    }
    val status = if (placed.emergencyClosed) "EMERGENCY_CLOSED" else "OPEN"
    val entity = UnifiedPositionEntity(
      positionKey = key,
      environment = normEnv,
      mode = UnifiedTradeMath.normalizeMode(mode),
      origin = origin.name,
      symbol = placed.symbol.uppercase(),
      positionSide = posSide,
      leverage = leverage.coerceAtLeast(1),
      marginType = placed.effectiveMarginType.ifBlank { marginType },
      openedAtMs = existing?.openedAtMs ?: now,
      entryPrice = fillPx,
      markPrice = fillPx,
      quantity = qty,
      origQty = placed.origQty.takeIf { it > 0.0 } ?: qty,
      executedQty = qty,
      notionalUsdt = notional,
      initialMarginUsdt = initMargin,
      maintenanceMarginUsdt = existing?.maintenanceMarginUsdt ?: 0.0,
      unrealizedPnlUsdt = -placed.commissionTotal,
      realizedPnlUsdt = 0.0,
      entryFeeUsdt = placed.commissionTotal.takeIf { it > 0.0 } ?: (notional * 0.0004),
      exitFeeUsdt = 0.0,
      fundingFeeUsdt = 0.0,
      liquidationPrice = existing?.liquidationPrice ?: 0.0,
      stopLoss = requestedStopLoss,
      takeProfit = requestedTakeProfit,
      entryOrderId = placed.orderId,
      entryOrderStatus = placed.status.ifBlank { "FILLED" },
      stopLossOrderId = placed.stopLossOrderId.orEmpty(),
      takeProfitOrderId = placed.takeProfitOrderId.orEmpty(),
      stopLossVerified = placed.stopLossVerified,
      takeProfitVerified = placed.takeProfitVerified,
      stopLossStatus = slStatus,
      takeProfitStatus = tpStatus,
      trailingStopEnabled = trailingEnabled,
      status = status,
      lastSyncAtMs = now
    )
    if (!placed.emergencyClosed) {
      dao.upsertPosition(entity)
    } else {
      dao.deletePositionByKey(key)
      val emExitPx = placed.emergencyClosePrice?.takeIf { it > 0.0 } ?: fillPx
      val isShort = posSide == "SHORT"
      val gross = if (isShort) (fillPx - emExitPx) * qty else (emExitPx - fillPx) * qty
      val entryFee = entity.entryFeeUsdt
      val exitFee = (qty * emExitPx) * 0.0004
      val net = gross - entryFee - exitFee
      val roe = UnifiedTradeMath.computeRoePct(net, initMargin)
      dao.insertClosedReport(
        ClosedTradeReportEntity(
          id = "em_${key}_$now",
          positionKey = key,
          environment = normEnv,
          mode = entity.mode,
          origin = origin.name,
          symbol = entity.symbol,
          positionSide = posSide,
          leverage = entity.leverage,
          quantity = qty,
          entryPrice = fillPx,
          exitPrice = emExitPx,
          grossPnlUsdt = gross,
          entryFeeUsdt = entryFee,
          exitFeeUsdt = exitFee,
          fundingFeeUsdt = 0.0,
          totalFeesUsdt = entryFee + exitFee,
          netPnlUsdt = net,
          roePct = roe,
          durationMs = 1000L,
          closingReason = placed.emergencyReason ?: "Emergency Close on SL Rejection",
          closingReasonCode = ClosingReasonCode.EMERGENCY.name,
          entryOrderId = placed.orderId,
          exitOrderId = placed.emergencyCloseOrderId.orEmpty(),
          stopLoss = requestedStopLoss,
          takeProfit = requestedTakeProfit,
          openedAtMs = now,
          closedAtMs = now
        )
      )
    }
    recordExecutionEvent(
      positionKey = key,
      env = normEnv,
      symbol = entity.symbol,
      eventType = if (placed.emergencyClosed) "EMERGENCY_CLOSURE" else if (origin == TradeOrigin.AI) "AI_TRADE_OPENED" else "ENTRY_FULL_FILL",
      title = if (placed.emergencyClosed) "Emergency Closed (${entity.symbol})" else "${origin.name} ${posSide} ${entity.leverage}x Opened",
      detail = "Order ${placed.orderId} • Qty ${"%.4f".format(qty)} @ ${fillPx} • SL=${slStatus} TP=${tpStatus}",
      price = fillPx,
      quantity = qty,
      orderId = placed.orderId,
      createdAtMs = now
    )
    return entity
  }

  suspend fun reconcileFromExchangeSnapshot(
    env: String,
    mode: String,
    exchangePositions: List<BinanceFuturesPositionDto>,
    openOrders: List<BinanceOpenOrderDto>
  ): ReconcileResult {
    val normEnv = UnifiedTradeMath.normalizeEnv(env)
    val now = System.currentTimeMillis()
    val localOpen = dao.getOpenPositionsByEnv(normEnv).associateBy { it.positionKey }
    val activeKeys = mutableSetOf<String>()
    val newlyDetectedManual = mutableListOf<UnifiedPositionEntity>()
    val missingProtection = mutableListOf<UnifiedPositionEntity>()

    for (fp in exchangePositions.filter { abs(it.positionAmt) > 0.0 }) {
      val side = if (fp.positionSide.equals("SHORT", true) || fp.positionAmt < 0.0) "SHORT" else "LONG"
      val key = UnifiedTradeMath.positionKey(normEnv, fp.symbol, side)
      activeKeys += key
      val existing = localOpen[key]
      val closeSide = if (side == "SHORT") "BUY" else "SELL"
      val symOrders = openOrders.filter {
        it.symbol.equals(fp.symbol, true) && it.side.equals(closeSide, true)
      }
      val slOrder = symOrders.firstOrNull {
        it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true)
      }
      val tpOrder = symOrders.firstOrNull { it.type.contains("TAKE_PROFIT", true) }
      val slPrice = slOrder?.stopPrice?.takeIf { it > 0.0 } ?: existing?.stopLoss ?: 0.0
      val tpPrice = tpOrder?.stopPrice?.takeIf { it > 0.0 } ?: existing?.takeProfit ?: 0.0
      val slVerified = slOrder != null
      val tpVerified = tpOrder != null
      val slStatus = when {
        slVerified -> ProtectionStatus.VERIFIED.name
        existing != null && existing.stopLossVerified -> ProtectionStatus.CANCELED.name
        slPrice > 0.0 -> ProtectionStatus.PENDING.name
        else -> ProtectionStatus.NONE.name
      }
      val tpStatus = when {
        tpVerified -> ProtectionStatus.VERIFIED.name
        existing != null && existing.takeProfitVerified -> ProtectionStatus.CANCELED.name
        tpPrice > 0.0 -> ProtectionStatus.PENDING.name
        else -> ProtectionStatus.NONE.name
      }
      val qty = abs(fp.positionAmt)
      val notional = abs(fp.notional).takeIf { it > 0.0 } ?: (qty * (fp.markPrice.takeIf { it > 0.0 } ?: fp.entryPrice))
      val margin = fp.isolatedMargin.takeIf { it > 0.0 } ?: (notional / fp.leverage.coerceAtLeast(1))
      val entity = UnifiedPositionEntity(
        positionKey = key,
        environment = normEnv,
        mode = UnifiedTradeMath.normalizeMode(mode),
        origin = existing?.origin ?: TradeOrigin.MANUAL.name,
        symbol = fp.symbol.uppercase(),
        positionSide = side,
        leverage = fp.leverage.coerceAtLeast(1),
        marginType = fp.marginType.ifBlank { existing?.marginType ?: "ISOLATED" },
        openedAtMs = existing?.openedAtMs ?: now,
        entryPrice = fp.entryPrice.takeIf { it > 0.0 } ?: (existing?.entryPrice ?: 0.0),
        markPrice = fp.markPrice.takeIf { it > 0.0 } ?: (existing?.markPrice ?: fp.entryPrice),
        quantity = qty,
        origQty = existing?.origQty?.takeIf { it > 0.0 } ?: qty,
        executedQty = qty,
        notionalUsdt = notional,
        initialMarginUsdt = margin,
        maintenanceMarginUsdt = fp.maintMargin.takeIf { it > 0.0 } ?: (existing?.maintenanceMarginUsdt ?: 0.0),
        unrealizedPnlUsdt = fp.unrealizedProfit,
        realizedPnlUsdt = existing?.realizedPnlUsdt ?: 0.0,
        entryFeeUsdt = existing?.entryFeeUsdt ?: (qty * fp.entryPrice * 0.0004),
        exitFeeUsdt = existing?.exitFeeUsdt ?: 0.0,
        fundingFeeUsdt = existing?.fundingFeeUsdt ?: 0.0,
        liquidationPrice = fp.liquidationPrice,
        stopLoss = slPrice,
        takeProfit = tpPrice,
        entryOrderId = existing?.entryOrderId.orEmpty(),
        entryOrderStatus = existing?.entryOrderStatus?.ifBlank { "FILLED" } ?: "FILLED",
        stopLossOrderId = slOrder?.orderId ?: existing?.stopLossOrderId.orEmpty(),
        takeProfitOrderId = tpOrder?.orderId ?: existing?.takeProfitOrderId.orEmpty(),
        stopLossVerified = slVerified,
        takeProfitVerified = tpVerified,
        stopLossStatus = slStatus,
        takeProfitStatus = tpStatus,
        trailingStopEnabled = existing?.trailingStopEnabled ?: true,
        status = "OPEN",
        lastSyncAtMs = now
      )
      dao.upsertPosition(entity)
      if (existing == null) {
        newlyDetectedManual.add(entity)
        recordExecutionEvent(
          positionKey = key,
          env = normEnv,
          symbol = entity.symbol,
          eventType = "MANUAL_TRADE_DETECTED",
          title = "Manual Trade Detected",
          detail = "${entity.symbol} $side ${entity.leverage}x @ ${entity.entryPrice} Qty ${"%.4f".format(qty)}",
          price = entity.entryPrice,
          quantity = qty,
          createdAtMs = now,
          customId = "manual_detect_${key}_${entity.openedAtMs}"
        )
      } else if (!slVerified && existing.stopLoss > 0.0) {
        missingProtection.add(entity)
      }
    }

    val disappeared = localOpen.values.filter { it.positionKey !in activeKeys }
    return ReconcileResult(
      newlyDetected = newlyDetectedManual,
      missingProtection = missingProtection,
      closedPositions = disappeared
    )
  }

  suspend fun ingestWorkerUnifiedSnapshot(res: UnifiedPositionsResponse) {
    val normEnv = UnifiedTradeMath.normalizeEnv(res.environment)
    val now = System.currentTimeMillis()
    val localOpen = dao.getOpenPositionsByEnv(normEnv)
    val serverEntities = res.trackedPositions.map { it.toEntity(normEnv, now) }
    val serverKeys = serverEntities.map { it.positionKey }.toSet()
    localOpen.filter { it.positionKey !in serverKeys }.forEach { old ->
      dao.deletePositionByKey(old.positionKey)
    }
    if (serverEntities.isNotEmpty()) {
      dao.upsertPositions(serverEntities)
    }
    res.trackedPositions.forEach { wp ->
      val pk = UnifiedTradeMath.positionKey(normEnv, wp.symbol, wp.positionSide)
      val events = wp.events.map { ev ->
        TradeExecutionEventEntity(
          id = ev.id,
          positionKey = pk,
          environment = normEnv,
          symbol = ev.symbol.ifBlank { wp.symbol }.uppercase(),
          eventType = ev.eventType,
          title = ev.title,
          detail = ev.detail,
          price = ev.price ?: 0.0,
          quantity = ev.quantity ?: 0.0,
          orderId = ev.orderId.orEmpty(),
          createdAtMs = ev.createdAtMs
        )
      }
      if (events.isNotEmpty()) dao.insertEvents(events)
    }
    if (res.closedTrades.isNotEmpty()) {
      dao.insertClosedReports(res.closedTrades.map { it.toEntity(normEnv) })
    }
  }

  suspend fun finalizeClosedPosition(
    pos: UnifiedPositionEntity,
    exitPrice: Double,
    closingReason: String,
    closingReasonCode: ClosingReasonCode,
    exitOrderId: String = "",
    exitFeeOverride: Double? = null,
    fundingFeeOverride: Double? = null
  ): ClosedTradeReportEntity {
    val now = System.currentTimeMillis()
    val isShort = pos.positionSide.equals("SHORT", true)
    val qty = pos.quantity.coerceAtLeast(0.0)
    val gross = if (pos.entryPrice > 0.0 && exitPrice > 0.0) {
      if (isShort) (pos.entryPrice - exitPrice) * qty else (exitPrice - pos.entryPrice) * qty
    } else pos.unrealizedPnlUsdt
    val entryFee = pos.entryFeeUsdt.takeIf { it > 0.0 } ?: (qty * pos.entryPrice * 0.0004)
    val exitFee = exitFeeOverride ?: (qty * exitPrice * 0.0004)
    val fundingFee = fundingFeeOverride ?: pos.fundingFeeUsdt
    val totalFees = entryFee + exitFee
    val net = gross - totalFees + fundingFee
    val margin = pos.initialMarginUsdt.coerceAtLeast(0.01)
    val roe = UnifiedTradeMath.computeRoePct(net, margin)
    val durationMs = (now - pos.openedAtMs).coerceAtLeast(1000L)
    val report = ClosedTradeReportEntity(
      id = "close_${pos.positionKey}_$now",
      positionKey = pos.positionKey,
      environment = pos.environment,
      mode = pos.mode,
      origin = pos.origin,
      symbol = pos.symbol,
      positionSide = pos.positionSide,
      leverage = pos.leverage,
      quantity = qty,
      entryPrice = pos.entryPrice,
      exitPrice = exitPrice,
      grossPnlUsdt = gross,
      entryFeeUsdt = entryFee,
      exitFeeUsdt = exitFee,
      fundingFeeUsdt = fundingFee,
      totalFeesUsdt = totalFees,
      netPnlUsdt = net,
      roePct = roe,
      durationMs = durationMs,
      closingReason = closingReason,
      closingReasonCode = closingReasonCode.name,
      entryOrderId = pos.entryOrderId,
      exitOrderId = exitOrderId,
      stopLoss = pos.stopLoss,
      takeProfit = pos.takeProfit,
      openedAtMs = pos.openedAtMs,
      closedAtMs = now
    )
    dao.deletePositionByKey(pos.positionKey)
    dao.insertClosedReport(report)
    recordExecutionEvent(
      positionKey = pos.positionKey,
      env = pos.environment,
      symbol = pos.symbol,
      eventType = "POSITION_CLOSED",
      title = "Closed (${closingReasonCode.name})",
      detail = "Exit @ $exitPrice • Net ${if (net >= 0) "+" else ""}${"%.2f".format(net)} USDT (${"%.2f".format(roe)}% ROE)",
      price = exitPrice,
      quantity = qty,
      orderId = exitOrderId,
      createdAtMs = now
    )
    return report
  }

  data class ReconcileResult(
    val newlyDetected: List<UnifiedPositionEntity>,
    val missingProtection: List<UnifiedPositionEntity>,
    val closedPositions: List<UnifiedPositionEntity>
  )
}

fun WorkerTrackedPositionDto.toEntity(defaultEnv: String, nowMs: Long = System.currentTimeMillis()): UnifiedPositionEntity {
  val normEnv = UnifiedTradeMath.normalizeEnv(environment ?: defaultEnv)
  val side = if (positionSide.equals("SHORT", true)) "SHORT" else "LONG"
  val key = UnifiedTradeMath.positionKey(normEnv, symbol, side)
  val qty = quantity.coerceAtLeast(0.0)
  return UnifiedPositionEntity(
    positionKey = key,
    environment = normEnv,
    mode = UnifiedTradeMath.normalizeMode(mode),
    origin = TradeOrigin.parse(origin).name,
    symbol = symbol.uppercase(),
    positionSide = side,
    leverage = leverage.coerceAtLeast(1),
    marginType = marginType?.ifBlank { "ISOLATED" } ?: "ISOLATED",
    openedAtMs = openedAtMs.takeIf { it > 0L } ?: nowMs,
    entryPrice = entryPrice,
    markPrice = lastMarkPrice.takeIf { it > 0.0 } ?: entryPrice,
    quantity = qty,
    origQty = origQty?.takeIf { it > 0.0 } ?: qty,
    executedQty = executedQty?.takeIf { it > 0.0 } ?: qty,
    notionalUsdt = notionalUsdt.takeIf { it > 0.0 } ?: (qty * entryPrice),
    initialMarginUsdt = initialMarginUsdt.coerceAtLeast(0.0),
    maintenanceMarginUsdt = maintenanceMarginUsdt ?: 0.0,
    unrealizedPnlUsdt = lastUnrealizedPnlUsdt,
    realizedPnlUsdt = realizedPnlUsdt ?: 0.0,
    entryFeeUsdt = entryFeeUsdt ?: (qty * entryPrice * 0.0004),
    exitFeeUsdt = exitFeeUsdt ?: 0.0,
    fundingFeeUsdt = fundingFeeUsdt ?: 0.0,
    liquidationPrice = liquidationPrice,
    stopLoss = stopLoss,
    takeProfit = takeProfit,
    entryOrderId = entryOrderId.orEmpty(),
    entryOrderStatus = entryOrderStatus.orEmpty().ifBlank { "FILLED" },
    stopLossOrderId = stopLossOrderId.orEmpty(),
    takeProfitOrderId = takeProfitOrderId.orEmpty(),
    stopLossVerified = stopLossVerified,
    takeProfitVerified = takeProfitVerified,
    stopLossStatus = stopLossStatus ?: if (stopLossVerified) "VERIFIED" else if (stopLoss > 0.0) "PENDING" else "NONE",
    takeProfitStatus = takeProfitStatus ?: if (takeProfitVerified) "VERIFIED" else if (takeProfit > 0.0) "PENDING" else "NONE",
    trailingStopEnabled = trailingStopEnabled ?: true,
    status = "OPEN",
    lastSyncAtMs = lastSyncAtMs ?: nowMs
  )
}

fun WorkerClosedTradeRecordDto.toEntity(defaultEnv: String): ClosedTradeReportEntity {
  val normEnv = UnifiedTradeMath.normalizeEnv(environment ?: defaultEnv)
  val side = if (positionSide.equals("SHORT", true)) "SHORT" else "LONG"
  val pk = positionKey?.takeIf { it.isNotBlank() } ?: UnifiedTradeMath.positionKey(normEnv, symbol, side)
  return ClosedTradeReportEntity(
    id = id,
    positionKey = pk,
    environment = normEnv,
    mode = UnifiedTradeMath.normalizeMode(mode),
    origin = TradeOrigin.parse(origin).name,
    symbol = symbol.uppercase(),
    positionSide = side,
    leverage = leverage.coerceAtLeast(1),
    quantity = quantity,
    entryPrice = entryPrice,
    exitPrice = exitPrice,
    grossPnlUsdt = grossPnlUsdt,
    entryFeeUsdt = entryFeeUsdt ?: (feeUsdt * 0.5),
    exitFeeUsdt = exitFeeUsdt ?: (feeUsdt * 0.5),
    fundingFeeUsdt = fundingFeeUsdt ?: 0.0,
    totalFeesUsdt = feeUsdt,
    netPnlUsdt = netPnlUsdt,
    roePct = roePct,
    durationMs = durationMs,
    closingReason = closingReason,
    closingReasonCode = closingReasonCode ?: ClosingReasonCode.classify(closingReason).name,
    entryOrderId = entryOrderId.orEmpty(),
    exitOrderId = exitOrderId.orEmpty(),
    stopLoss = stopLoss ?: 0.0,
    takeProfit = takeProfit ?: 0.0,
    openedAtMs = openedAtMs,
    closedAtMs = closedAtMs
  )
}

fun WorkerNotificationDto.toUnifiedPayload(defaultEnv: String): UnifiedTradeNotificationPayload {
  val normEnv = UnifiedTradeMath.normalizeEnv(environment ?: defaultEnv)
  val side = positionSide?.ifBlank { tradeClose?.positionSide } ?: "LONG"
  val pk = positionKey?.takeIf { it.isNotBlank() }
    ?: symbol.takeIf { it.isNotBlank() }?.let { UnifiedTradeMath.positionKey(normEnv, it, side) }
    ?: ""
  return UnifiedTradeNotificationPayload(
    eventId = eventId?.takeIf { it.isNotBlank() } ?: id,
    eventType = eventType ?: category,
    category = category,
    title = title,
    body = body,
    symbol = symbol,
    environment = normEnv,
    positionKey = pk,
    origin = TradeOrigin.parse(origin ?: tradeClose?.origin).name,
    positionSide = side,
    entryPrice = entryPrice ?: tradeClose?.entryPrice ?: 0.0,
    quantity = quantity ?: tradeClose?.quantity ?: 0.0,
    leverage = leverage ?: tradeClose?.leverage ?: 1,
    stopLoss = stopLoss ?: 0.0,
    takeProfit = takeProfit ?: 0.0,
    currentPnlUsdt = currentPnlUsdt ?: tradeClose?.netPnlUsdt ?: 0.0,
    tradeStatus = tradeStatus ?: if (tradeClose != null) "CLOSED" else category,
    urgent = urgent ?: false,
    createdAtMs = createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
  )
}
