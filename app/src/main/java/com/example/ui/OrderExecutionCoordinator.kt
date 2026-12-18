package com.example.ui

import com.example.data.local.AppNotificationDao
import com.example.data.local.AppNotificationEntity
import com.example.data.local.CachedTickerEntity
import com.example.data.model.EngineState
import com.example.data.model.OpenOrder
import com.example.data.model.PriceAlert
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingFeaturesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.DeterministicRiskValidator
import com.example.domain.formatCryptoPrice
import com.example.ui.notifications.TradeCloseSummary
import com.example.ui.notifications.TradeOpenSummary
import kotlin.math.abs
import kotlin.math.max

class OrderExecutionCoordinator(
  private val tradingRepo: TradingRepository,
  private val featuresRepo: TradingFeaturesRepository,
  private val marketRepo: MarketDataRepository,
  private val notificationDao: AppNotificationDao,
  private val userId: String,
  private val onBanner: (String) -> Unit,
  private val onTradeClosed: (TradeCloseSummary) -> Unit = {},
  private val onOrderOpened: (TradeOpenSummary) -> Unit = {},
  private val onLiveEvent: (phase: String, title: String, detail: String, symbol: String, isPositive: Boolean) -> Unit = { _, _, _, _, _ -> }
) {
  suspend fun placeManualFuturesOrder(
    symbol: String,
    side: String,
    orderType: String,
    notionalUsdt: Double,
    limitPriceInput: Double,
    stopPriceInput: Double,
    stopLossInput: Double,
    takeProfitInput: Double,
    currentMarketPrice: Double,
    cfg: TradingConfig,
    engine: EngineState,
    openPositions: List<SpotPosition>,
    hasCloudBackend: Boolean,
    leverage: Int = 5,
    marginType: String = "ISOLATED",
    reduceOnly: Boolean = false,
    executeBackendFuturesOrder: (suspend (
      symbol: String,
      side: String,
      orderType: String,
      notionalUsdt: Double,
      limitPrice: Double,
      stopPrice: Double,
      stopLoss: Double,
      takeProfit: Double,
      leverage: Int,
      marginType: String,
      reduceOnly: Boolean
    ) -> Result<String>)? = null
  ) {
    if (engine.status == "EMERGENCY_HALT") {
      onBanner("Emergency stop is active. Reset engine before placing USD-M Futures orders.")
      return
    }

    val cleanLev = if (cfg.noLeverageMode) 1 else leverage.coerceIn(1, 20)
    val cleanMargin = if (marginType.equals("CROSSED", ignoreCase = true)) "CROSSED" else "ISOLATED"
    val minNotional = 5.0

    if (notionalUsdt < minNotional) {
      onBanner("Minimum Binance USD-M Futures notional is 5.00 USDT.")
      return
    }

    val cleanSide = if (side.equals("SELL", ignoreCase = true) || side.equals("SHORT", ignoreCase = true)) "SELL" else "BUY"
    val cleanType = when (orderType.uppercase()) {
      "LIMIT" -> "LIMIT"
      "STOP_LIMIT", "STOP-LIMIT", "STOP" -> "STOP_LIMIT"
      else -> "MARKET"
    }

    if (cfg.tradingMode != "PAPER") {
      if (!hasCloudBackend || executeBackendFuturesOrder == null) {
        onBanner("${cfg.tradingMode} USD-M Futures execution requires your Cloudflare Worker URL in Settings.")
        return
      }
      executeBackendFuturesOrder(
        symbol,
        cleanSide,
        cleanType,
        notionalUsdt,
        limitPriceInput,
        stopPriceInput,
        stopLossInput,
        takeProfitInput,
        cleanLev,
        cleanMargin,
        reduceOnly
      )
        .onSuccess { summary ->
          recordNotification("ORDER", "${cfg.tradingMode} FUTURES $cleanSide", summary, symbol)
          onBanner(summary)
        }
        .onFailure { err ->
          onBanner(err.localizedMessage ?: "Cloudflare Worker Futures order failed.")
        }
      return
    }

    // USD-M FUTURES PAPER SIMULATION EXECUTION (LONG / SHORT)
    val available = (cfg.allocatedCapitalUsdt - engine.allocatedUsedUsdt).coerceAtLeast(0.0)
    val positionSide = if (cleanSide == "BUY") "LONG" else "SHORT"
    val opposing = openPositions.firstOrNull {
      it.symbol == symbol && it.status == "OPEN" && it.mode == "PAPER" && it.positionSide != positionSide
    }
    if (reduceOnly || (opposing != null && cleanType == "MARKET")) {
      val targetPos = opposing ?: openPositions.firstOrNull {
        it.symbol == symbol && it.status == "OPEN" && it.mode == "PAPER"
      }
      if (targetPos == null) {
        onBanner("Reduce-Only: no open Paper Futures position found for $symbol.")
        return
      }
      val exitPrice = if (cleanType == "MARKET") {
        currentMarketPrice.takeIf { it > 0.0 } ?: targetPos.currentPrice
      } else {
        limitPriceInput
      }
      if (exitPrice <= 0.0) {
        onBanner("Enter a valid positive exit price.")
        return
      }
      if (cleanType == "MARKET") {
        tradingRepo.closePositionAndRecordTrade(userId, targetPos, exitPrice, "CLOSED")
          .onSuccess { pnl ->
            tradingRepo.updateEngineState(
              userId = userId,
              status = engine.status,
              activeMode = "PAPER",
              allocatedUsedUsdt = max(0.0, engine.allocatedUsedUsdt - targetPos.effectiveMarginUsdt()),
              dailyPnlUsdt = engine.dailyPnlUsdt + pnl,
              totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt + pnl,
              openPositionsCount = max(0L, engine.openPositionsCount - 1L),
              cycleCount = engine.cycleCount,
              lastActionSummary = "Closed Futures ${targetPos.positionSide} $symbol @ ${formatCryptoPrice(exitPrice)}"
            )
            notifyTradeClosed(
              position = targetPos,
              exitPrice = exitPrice,
              netPnlUsdt = pnl,
              closingReason = "Manual Futures Exit"
            )
            onBanner("Closed Futures ${targetPos.positionSide} $symbol (${if (pnl >= 0) "+" else ""}${"%.2f".format(pnl)} USDT)")
          }
      } else {
        featuresRepo.createOpenOrder(
          userId,
          OpenOrder(
            userId = userId,
            symbol = symbol,
            side = cleanSide,
            mode = "PAPER",
            marketCategory = "FUTURES",
            positionSide = targetPos.positionSide,
            leverage = targetPos.leverage,
            marginType = cleanMargin,
            reduceOnly = true,
            orderType = cleanType,
            limitPrice = exitPrice,
            stopPrice = if (cleanType == "STOP_LIMIT") stopPriceInput else 0.0,
            quantity = targetPos.quantity,
            notionalUsdt = targetPos.quantity * exitPrice,
            stopLoss = targetPos.stopLoss,
            takeProfit = targetPos.takeProfit,
            status = "OPEN"
          )
        )
        onBanner("$cleanType Futures Reduce-Only placed for $symbol @ ${formatCryptoPrice(exitPrice)}")
      }
      return
    }

    val marginRequired = notionalUsdt / cleanLev.toDouble()
    if (marginRequired > available) {
      onBanner("Insufficient free margin (${"%.2f".format(available)} USDT free; need ${"%.2f".format(marginRequired)} USDT for ${cleanLev}x).")
      return
    }
    val execPrice = if (cleanType == "MARKET") currentMarketPrice else limitPriceInput
    if (execPrice <= 0.0) {
      onBanner("Enter a valid positive price.")
      return
    }
    val isLong = positionSide == "LONG"
    val sl = if (stopLossInput > 0.0) stopLossInput else if (isLong) execPrice * (1.0 - cfg.stopLossDefaultPct / 100.0) else execPrice * (1.0 + cfg.stopLossDefaultPct / 100.0)
    val tp = if (takeProfitInput > 0.0) takeProfitInput else if (isLong) execPrice * (1.0 + cfg.takeProfitDefaultPct / 100.0) else execPrice * (1.0 - cfg.takeProfitDefaultPct / 100.0)
    val geo = DeterministicRiskValidator.validateDirectionalGeometry(positionSide, execPrice, sl, tp, 1.05)
    if (!geo.valid) {
      onBanner(geo.reason)
      return
    }

    val qty = notionalUsdt / execPrice
    if (cleanType == "MARKET") {
      val fee = notionalUsdt * 0.0004
      tradingRepo.openPositionAndTrade(
        userId,
        SpotPosition(
          userId = userId,
          symbol = symbol,
          mode = "PAPER",
          marketCategory = "FUTURES",
          positionSide = positionSide,
          leverage = cleanLev.toLong(),
          marginUsdt = marginRequired,
          entryPrice = execPrice,
          currentPrice = execPrice,
          quantity = qty,
          notionalUsdt = notionalUsdt,
          stopLoss = sl,
          takeProfit = tp,
          unrealizedPnlUsdt = -fee,
          status = "OPEN"
        ),
        TradeRecord(
          userId = userId,
          symbol = symbol,
          side = cleanSide,
          mode = "PAPER",
          marketCategory = "FUTURES",
          positionSide = positionSide,
          leverage = cleanLev.toLong(),
          orderType = "MARKET",
          quantity = qty,
          price = execPrice,
          notionalUsdt = notionalUsdt,
          feeUsdt = fee,
          realizedPnlUsdt = 0.0,
          binanceOrderId = "PAPER-FUT-${System.currentTimeMillis()}",
          decisionId = "manual_futures",
          status = "SIMULATED"
        )
      )
      tradingRepo.updateEngineState(
        userId = userId,
        status = engine.status,
        activeMode = "PAPER",
        allocatedUsedUsdt = engine.allocatedUsedUsdt + marginRequired,
        dailyPnlUsdt = engine.dailyPnlUsdt,
        totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt,
        openPositionsCount = engine.openPositionsCount + 1L,
        cycleCount = engine.cycleCount,
        lastActionSummary = "Paper Futures $positionSide ${cleanLev}x $symbol @ ${formatCryptoPrice(execPrice)}"
      )
      notifyOrderOpened(
        TradeOpenSummary(
          symbol = symbol,
          positionSide = positionSide,
          leverage = cleanLev,
          mode = "PAPER",
          source = "MANUAL",
          entryPrice = execPrice,
          quantity = qty,
          stopLoss = sl,
          takeProfit = tp
        )
      )
      onBanner("Paper Futures $positionSide (${cleanLev}x) filled: $symbol @ ${formatCryptoPrice(execPrice)}")
    } else {
      val triggerStop = if (cleanType == "STOP_LIMIT") stopPriceInput else 0.0
      if (cleanType == "STOP_LIMIT" && triggerStop <= 0.0) {
        onBanner("Enter a positive Stop trigger price for Stop-Limit orders.")
        return
      }
      featuresRepo.createOpenOrder(
        userId,
        OpenOrder(
          userId = userId,
          symbol = symbol,
          side = cleanSide,
          mode = "PAPER",
          marketCategory = "FUTURES",
          positionSide = positionSide,
          leverage = cleanLev.toLong(),
          marginType = cleanMargin,
          reduceOnly = false,
          orderType = cleanType,
          limitPrice = execPrice,
          stopPrice = triggerStop,
          quantity = qty,
          notionalUsdt = notionalUsdt,
          stopLoss = sl,
          takeProfit = tp,
          status = "OPEN"
        )
      )
      notifyOrderOpened(
        TradeOpenSummary(
          symbol = symbol,
          positionSide = positionSide,
          leverage = cleanLev,
          mode = "PAPER",
          source = "MANUAL_${cleanType}",
          entryPrice = execPrice,
          quantity = qty,
          stopLoss = sl,
          takeProfit = tp
        )
      )
      onBanner("Futures $cleanType $positionSide placed for $symbol @ ${formatCryptoPrice(execPrice)}")
    }
  }

  suspend fun evaluateLiveTicks(
    liveTickers: List<CachedTickerEntity>,
    positions: List<SpotPosition>,
    openOrders: List<OpenOrder>,
    alerts: List<PriceAlert>,
    engine: EngineState,
    cfg: TradingConfig,
    keepTrackingEnabled: Boolean = true
  ) {
    val priceMap = liveTickers.associate { it.symbol to it.lastPrice }

    // 1. Evaluate open Paper USD-M Futures positions: Mark-to-Market, Auto-Breakeven SL, Liquidation Guard, and SL/TP
    val openPos = positions.filter { it.status == "OPEN" && it.mode == "PAPER" }
    val mtmUpdates = mutableListOf<Triple<String, Double, Double>>()
    var realizedDelta = 0.0
    var releasedMargin = 0.0
    var closedCount = 0L
    val closedMessages = mutableListOf<String>()

    for (pos in openPos) {
      val livePrice = priceMap[pos.symbol] ?: continue
      val isShort = pos.positionSide.equals("SHORT", ignoreCase = true)
      val fee = (pos.notionalUsdt + pos.quantity * livePrice) * 0.0004
      val unrealized = if (isShort) {
        (pos.entryPrice - livePrice) * pos.quantity - fee
      } else {
        (livePrice - pos.entryPrice) * pos.quantity - fee
      }
      val effMargin = pos.effectiveMarginUsdt().coerceAtLeast(0.01)
      val hitLiq = unrealized <= -(effMargin * 0.90)
      val hitSl = if (isShort) pos.stopLoss > 0.0 && livePrice >= pos.stopLoss else pos.stopLoss > 0.0 && livePrice <= pos.stopLoss
      val hitTp = if (isShort) pos.takeProfit > 0.0 && livePrice <= pos.takeProfit else pos.takeProfit > 0.0 && livePrice >= pos.takeProfit

      if (hitLiq || (engine.status == "RUNNING" && (hitSl || hitTp))) {
        val label = when {
          hitLiq -> "LIQUIDATED"
          hitTp -> "TP"
          else -> "SL"
        }
        val reason = when {
          hitLiq -> "Margin Liquidation Guard Triggered"
          hitTp -> "Take-Profit Target Reached"
          else -> "Stop-Loss Protection Triggered"
        }
        val statusLabel = if (hitLiq) "EMERGENCY_CLOSED" else "CLOSED"
        tradingRepo.closePositionAndRecordTrade(userId, pos, livePrice, statusLabel).onSuccess { pnl ->
          realizedDelta += pnl
          releasedMargin += pos.effectiveMarginUsdt()
          closedCount += 1L
          closedMessages.add("$label ${pos.symbol} @ ${formatCryptoPrice(livePrice)}")
          notifyTradeClosed(
            position = pos,
            exitPrice = livePrice,
            netPnlUsdt = pnl,
            closingReason = reason
          )
        }
      } else {
        // Fast Auto-Breakeven SL Trailing once unrealized gain reaches >= 50% of distance to Take-Profit
        if (keepTrackingEnabled && engine.status == "RUNNING" && pos.takeProfit > 0.0 && pos.entryPrice > 0.0) {
          val tpDist = abs(pos.takeProfit - pos.entryPrice)
          val favMove = if (isShort) pos.entryPrice - livePrice else livePrice - pos.entryPrice
          if (tpDist > 0.0 && favMove >= tpDist * 0.50) {
            val beSl = if (isShort) pos.entryPrice * 0.9994 else pos.entryPrice * 1.0006
            val needsUpdate = if (isShort) pos.stopLoss > beSl || pos.stopLoss <= 0.0 else pos.stopLoss < beSl
            if (needsUpdate) {
              tradingRepo.updatePositionStopLoss(userId, pos.id, beSl).onSuccess {
                recordNotification("KEEP_TRACKING", "Breakeven Guard: ${pos.symbol}", "Moved SL to ${formatCryptoPrice(beSl)}", pos.symbol)
                onLiveEvent("KEEP_TRACKING", "Breakeven Guard: ${pos.symbol}", "SL locked at ${formatCryptoPrice(beSl)}", pos.symbol, true)
              }
            }
          }
        }
        if (abs(livePrice - pos.currentPrice) / max(pos.currentPrice, 1e-9) >= 0.0005) {
          mtmUpdates.add(Triple(pos.id, livePrice, unrealized))
        }
      }
    }
    if (mtmUpdates.isNotEmpty()) tradingRepo.updatePositionsMarkToMarket(userId, mtmUpdates)
    if (closedCount > 0L) {
      tradingRepo.updateEngineState(
        userId = userId,
        status = engine.status,
        activeMode = cfg.tradingMode,
        allocatedUsedUsdt = max(0.0, engine.allocatedUsedUsdt - releasedMargin),
        dailyPnlUsdt = engine.dailyPnlUsdt + realizedDelta,
        totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt + realizedDelta,
        openPositionsCount = max(0L, engine.openPositionsCount - closedCount),
        cycleCount = engine.cycleCount,
        lastActionSummary = "Auto-closed: ${closedMessages.joinToString("; ")}"
      )
      onBanner("Auto-executed ${closedMessages.joinToString(", ")}")
    }

    // 2. Evaluate Paper Limit / Stop-Limit Orders (100% USD-M Futures)
    for (ord in openOrders.filter { it.status == "OPEN" && it.mode == "PAPER" }) {
      val livePrice = priceMap[ord.symbol] ?: continue
      val triggered = when {
        ord.side == "BUY" && ord.orderType == "LIMIT" -> livePrice <= ord.limitPrice
        ord.side == "SELL" && ord.orderType == "LIMIT" -> livePrice >= ord.limitPrice
        ord.side == "BUY" && ord.orderType == "STOP_LIMIT" -> ord.stopPrice > 0.0 && livePrice >= ord.stopPrice && livePrice <= ord.limitPrice * 1.005
        ord.side == "SELL" && ord.orderType == "STOP_LIMIT" -> ord.stopPrice > 0.0 && livePrice <= ord.stopPrice
        else -> false
      }
      if (triggered) {
        featuresRepo.updateOrderStatus(userId, ord.id, "FILLED").onSuccess {
          if (!ord.reduceOnly) {
            val posSide = if (ord.side == "SELL") "SHORT" else "LONG"
            val isLong = posSide == "LONG"
            val lev = ord.leverage.coerceIn(1L, 20L)
            val fee = ord.notionalUsdt * 0.0004
            val sl = if (ord.stopLoss > 0.0) ord.stopLoss else if (isLong) livePrice * (1.0 - cfg.stopLossDefaultPct / 100.0) else livePrice * (1.0 + cfg.stopLossDefaultPct / 100.0)
            val tp = if (ord.takeProfit > 0.0) ord.takeProfit else if (isLong) livePrice * (1.0 + cfg.takeProfitDefaultPct / 100.0) else livePrice * (1.0 - cfg.takeProfitDefaultPct / 100.0)
            tradingRepo.openPositionAndTrade(
              userId,
              SpotPosition(
                userId = userId,
                symbol = ord.symbol,
                mode = "PAPER",
                marketCategory = "FUTURES",
                positionSide = posSide,
                leverage = lev,
                marginUsdt = ord.notionalUsdt / lev.toDouble(),
                entryPrice = livePrice,
                currentPrice = livePrice,
                quantity = ord.notionalUsdt / livePrice,
                notionalUsdt = ord.notionalUsdt,
                stopLoss = sl,
                takeProfit = tp,
                unrealizedPnlUsdt = -fee,
                status = "OPEN"
              ),
              TradeRecord(
                userId = userId,
                symbol = ord.symbol,
                side = ord.side,
                mode = "PAPER",
                marketCategory = "FUTURES",
                positionSide = posSide,
                leverage = lev,
                orderType = ord.orderType,
                quantity = ord.notionalUsdt / livePrice,
                price = livePrice,
                notionalUsdt = ord.notionalUsdt,
                feeUsdt = fee,
                realizedPnlUsdt = 0.0,
                binanceOrderId = "PAPER-FUT-LMT-${System.currentTimeMillis()}",
                decisionId = "limit_fill",
                status = "SIMULATED"
              )
            )
            notifyOrderOpened(
              TradeOpenSummary(
                symbol = ord.symbol,
                positionSide = posSide,
                leverage = lev.toInt(),
                mode = "PAPER",
                source = ord.orderType,
                entryPrice = livePrice,
                quantity = ord.notionalUsdt / livePrice,
                stopLoss = sl,
                takeProfit = tp
              )
            )
            onBanner("Futures ${ord.orderType} $posSide filled: ${ord.symbol} @ ${formatCryptoPrice(livePrice)}")
          } else {
            val pos = openPos.firstOrNull { it.symbol == ord.symbol }
            if (pos != null) {
              tradingRepo.closePositionAndRecordTrade(userId, pos, livePrice, "CLOSED").onSuccess { pnl ->
                notifyTradeClosed(
                  position = pos,
                  exitPrice = livePrice,
                  netPnlUsdt = pnl,
                  closingReason = "Futures ${ord.orderType} Reduce-Only Filled"
                )
              }
              onBanner("Futures ${ord.orderType} close filled: ${ord.symbol} @ ${formatCryptoPrice(livePrice)}")
            }
          }
        }
      }
    }

    // 3. Evaluate Live Price Alerts
    val now = System.currentTimeMillis()
    for (alert in alerts.filter { it.active }) {
      val livePrice = priceMap[alert.symbol] ?: continue
      val hit = if (alert.condition == "BELOW") livePrice <= alert.targetPrice else livePrice >= alert.targetPrice
      if (hit) {
        featuresRepo.markAlertTriggered(userId, alert.id, now).onSuccess {
          val msg = "${alert.symbol} crossed ${alert.condition} ${formatCryptoPrice(alert.targetPrice)} (now ${formatCryptoPrice(livePrice)})"
          recordNotification("ALERT", "Price Alert Triggered", msg, alert.symbol)
          onBanner("Alert: $msg")
        }
      }
    }
  }

  suspend fun notifyTradeClosed(
    position: SpotPosition,
    exitPrice: Double,
    netPnlUsdt: Double,
    closingReason: String,
    openedAtMsOverride: Long? = null,
    totalFeesOverride: Double? = null
  ) {
    val openedAt = openedAtMsOverride ?: position.createdAt?.toDate()?.time ?: System.currentTimeMillis()
    val durationMs = (System.currentTimeMillis() - openedAt).coerceAtLeast(1000L)
    val entryFee = position.notionalUsdt * 0.0004
    val exitFee = (position.quantity * exitPrice) * 0.0004
    val totalFees = totalFeesOverride ?: (entryFee + exitFee)
    val margin = position.effectiveMarginUsdt().coerceAtLeast(0.01)
    val roePct = (netPnlUsdt / margin) * 100.0

    val summary = TradeCloseSummary(
      symbol = position.symbol,
      positionSide = position.positionSide,
      leverage = position.leverage.toInt().coerceAtLeast(1),
      mode = position.mode,
      entryPrice = position.entryPrice,
      exitPrice = exitPrice,
      quantity = position.quantity,
      netPnlUsdt = netPnlUsdt,
      roePct = roePct,
      totalFeesUsdt = totalFees,
      durationMs = durationMs,
      closingReason = closingReason
    )
    notifyTradeCloseSummary(summary)
  }

  suspend fun notifyTradeCloseSummary(summary: TradeCloseSummary) {
    val title = TradeCloseSummary.buildTitle(summary)
    val body = TradeCloseSummary.buildDetailedBody(summary)
    recordNotification("TRADE_CLOSE", title, body, summary.symbol)
    onTradeClosed(summary)
    onLiveEvent(
      "TRADE_CLOSED",
      title,
      "${summary.closingReason} • Fees ${"%.4f".format(summary.totalFeesUsdt)} • ${TradeCloseSummary.formatDuration(summary.durationMs)}",
      summary.symbol,
      summary.netPnlUsdt >= 0.0
    )
  }

  suspend fun notifyOrderOpened(summary: TradeOpenSummary) {
    val category = if (summary.source.equals("AI", ignoreCase = true)) "AI" else "ORDER"
    val title = TradeOpenSummary.buildTitle(summary)
    val body = TradeOpenSummary.buildDetailedBody(summary)
    recordNotification(category, title, body, summary.symbol)
    onOrderOpened(summary)
  }

  suspend fun recordNotification(category: String, title: String, body: String, symbol: String) {
    notificationDao.insert(
      AppNotificationEntity(
        category = category,
        title = title,
        body = body,
        symbol = symbol,
        createdAtMs = System.currentTimeMillis()
      )
    )
  }
}
