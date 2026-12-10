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
import kotlin.math.abs
import kotlin.math.max

class OrderExecutionCoordinator(
  private val tradingRepo: TradingRepository,
  private val featuresRepo: TradingFeaturesRepository,
  private val marketRepo: MarketDataRepository,
  private val notificationDao: AppNotificationDao,
  private val userId: String,
  private val onBanner: (String) -> Unit
) {
  suspend fun placeManualSpotOrder(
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
    executeBackendSpotOrder: (suspend (
      symbol: String,
      side: String,
      orderType: String,
      notionalUsdt: Double,
      limitPrice: Double,
      stopPrice: Double
    ) -> Result<String>)? = null
  ) {
    if (engine.status == "EMERGENCY_HALT") {
      onBanner("Emergency stop is active. Reset engine before placing new orders.")
      return
    }
    if (notionalUsdt < 10.0) {
      onBanner("Minimum Binance Spot order notional is 10.00 USDT.")
      return
    }

    val cleanSide = if (side.equals("SELL", ignoreCase = true)) "SELL" else "BUY"
    val cleanType = when (orderType.uppercase()) {
      "LIMIT" -> "LIMIT"
      "STOP_LIMIT", "STOP-LIMIT" -> "STOP_LIMIT"
      else -> "MARKET"
    }

    if (cfg.tradingMode != "PAPER") {
      if (!hasCloudBackend || executeBackendSpotOrder == null) {
        onBanner("${cfg.tradingMode} execution requires your Cloudflare Worker URL in Settings -> HTTPS Backend Endpoint.")
        return
      }
      executeBackendSpotOrder(symbol, cleanSide, cleanType, notionalUsdt, limitPriceInput, stopPriceInput)
        .onSuccess { summary ->
          recordNotification("ORDER", "${cfg.tradingMode} $cleanSide Submitted", summary, symbol)
          onBanner(summary)
        }
        .onFailure { err ->
          onBanner(err.localizedMessage ?: "Cloudflare Worker order failed.")
        }
      return
    }

    if (cleanSide == "BUY") {
      val available = (cfg.allocatedCapitalUsdt - engine.allocatedUsedUsdt).coerceAtLeast(0.0)
      if (notionalUsdt > available) {
        onBanner("Insufficient free capital (${"%.2f".format(available)} USDT available). Increase allocation in Capital Management.")
        return
      }
      val execPrice = if (cleanType == "MARKET") currentMarketPrice else limitPriceInput
      if (execPrice <= 0.0) {
        onBanner("Enter a valid positive price.")
        return
      }
      val sl = if (stopLossInput > 0.0) stopLossInput else execPrice * (1.0 - cfg.stopLossDefaultPct / 100.0)
      val tp = if (takeProfitInput > 0.0) takeProfitInput else execPrice * (1.0 + cfg.takeProfitDefaultPct / 100.0)
      val geo = DeterministicRiskValidator.validateDirectionalGeometry("BUY", execPrice, sl, tp, 1.05)
      if (!geo.valid) {
        onBanner(geo.reason)
        return
      }
      val qty = notionalUsdt / execPrice
      if (cleanType == "MARKET") {
        val fee = notionalUsdt * 0.001
        tradingRepo.openPositionAndTrade(
          userId,
          SpotPosition(
            userId = userId,
            symbol = symbol,
            mode = "PAPER",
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
            side = "BUY",
            mode = "PAPER",
            orderType = "MARKET",
            quantity = qty,
            price = execPrice,
            notionalUsdt = notionalUsdt,
            feeUsdt = fee,
            realizedPnlUsdt = 0.0,
            binanceOrderId = "PAPER-MKT-${System.currentTimeMillis()}",
            decisionId = "manual_terminal",
            status = "SIMULATED"
          )
        )
        tradingRepo.updateEngineState(
          userId = userId,
          status = engine.status,
          activeMode = "PAPER",
          allocatedUsedUsdt = engine.allocatedUsedUsdt + notionalUsdt,
          dailyPnlUsdt = engine.dailyPnlUsdt,
          totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt,
          openPositionsCount = engine.openPositionsCount + 1L,
          cycleCount = engine.cycleCount,
          lastActionSummary = "Manual Paper BUY $symbol @ ${formatCryptoPrice(execPrice)}"
        )
        recordNotification("ORDER", "Paper BUY Filled", "$symbol ${"%.4f".format(qty)} @ ${formatCryptoPrice(execPrice)}", symbol)
        onBanner("Paper BUY filled: $symbol @ ${formatCryptoPrice(execPrice)}")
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
            side = "BUY",
            mode = "PAPER",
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
        recordNotification("ORDER", "$cleanType Order Placed", "BUY $symbol @ ${formatCryptoPrice(execPrice)}", symbol)
        onBanner("$cleanType BUY order placed for $symbol @ ${formatCryptoPrice(execPrice)}")
      }
    } else {
      val holding = openPositions.firstOrNull { it.symbol == symbol && it.status == "OPEN" && it.mode == "PAPER" }
      if (holding == null) {
        onBanner("Spot-only rule: open a $symbol Spot holding before selling.")
        return
      }
      if (cleanType == "MARKET") {
        val exitPrice = currentMarketPrice.takeIf { it > 0.0 } ?: holding.currentPrice
        tradingRepo.closePositionAndRecordTrade(userId, holding, exitPrice, "CLOSED")
          .onSuccess { pnl ->
            tradingRepo.updateEngineState(
              userId = userId,
              status = engine.status,
              activeMode = "PAPER",
              allocatedUsedUsdt = max(0.0, engine.allocatedUsedUsdt - holding.notionalUsdt),
              dailyPnlUsdt = engine.dailyPnlUsdt + pnl,
              totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt + pnl,
              openPositionsCount = max(0L, engine.openPositionsCount - 1L),
              cycleCount = engine.cycleCount,
              lastActionSummary = "Manual Paper SELL $symbol @ ${formatCryptoPrice(exitPrice)}"
            )
            recordNotification("ORDER", "Paper SELL Filled", "$symbol @ ${formatCryptoPrice(exitPrice)} (${if (pnl >= 0) "+" else ""}${"%.2f".format(pnl)} USDT)", symbol)
            onBanner("Closed $symbol @ ${formatCryptoPrice(exitPrice)} (${if (pnl >= 0) "+" else ""}${"%.2f".format(pnl)} USDT)")
          }
      } else {
        if (limitPriceInput <= 0.0) {
          onBanner("Enter a positive Limit exit price.")
          return
        }
        featuresRepo.createOpenOrder(
          userId,
          OpenOrder(
            userId = userId,
            symbol = symbol,
            side = "SELL",
            mode = "PAPER",
            orderType = cleanType,
            limitPrice = limitPriceInput,
            stopPrice = if (cleanType == "STOP_LIMIT") stopPriceInput else 0.0,
            quantity = holding.quantity,
            notionalUsdt = holding.quantity * limitPriceInput,
            stopLoss = holding.stopLoss,
            takeProfit = holding.takeProfit,
            status = "OPEN"
          )
        )
        onBanner("$cleanType SELL order placed for $symbol @ ${formatCryptoPrice(limitPriceInput)}")
      }
    }
  }

  suspend fun evaluateLiveTicks(
    liveTickers: List<CachedTickerEntity>,
    positions: List<SpotPosition>,
    openOrders: List<OpenOrder>,
    alerts: List<PriceAlert>,
    engine: EngineState,
    cfg: TradingConfig
  ) {
    val priceMap = liveTickers.associate { it.symbol to it.lastPrice }

    // 1. Evaluate open Paper positions mark-to-market & SL/TP
    val openPos = positions.filter { it.status == "OPEN" && it.mode == "PAPER" }
    val mtmUpdates = mutableListOf<Triple<String, Double, Double>>()
    var realizedDelta = 0.0
    var closedNotional = 0.0
    var closedCount = 0L
    val closedMessages = mutableListOf<String>()

    for (pos in openPos) {
      val livePrice = priceMap[pos.symbol] ?: continue
      val hitSl = pos.stopLoss > 0.0 && livePrice <= pos.stopLoss
      val hitTp = pos.takeProfit > 0.0 && livePrice >= pos.takeProfit
      if (engine.status == "RUNNING" && (hitSl || hitTp)) {
        val label = if (hitTp) "TP" else "SL"
        tradingRepo.closePositionAndRecordTrade(userId, pos, livePrice, "CLOSED").onSuccess { pnl ->
          realizedDelta += pnl
          closedNotional += pos.notionalUsdt
          closedCount += 1L
          closedMessages.add("$label ${pos.symbol} @ ${formatCryptoPrice(livePrice)}")
          recordNotification("RISK", "$label Hit: ${pos.symbol}", "Closed @ ${formatCryptoPrice(livePrice)} (${"%.2f".format(pnl)} USDT)", pos.symbol)
        }
      } else if (abs(livePrice - pos.currentPrice) / max(pos.currentPrice, 1e-9) >= 0.0005) {
        val fee = pos.notionalUsdt * 0.001
        val unrealized = (livePrice - pos.entryPrice) * pos.quantity - fee
        mtmUpdates.add(Triple(pos.id, livePrice, unrealized))
      }
    }
    if (mtmUpdates.isNotEmpty()) tradingRepo.updatePositionsMarkToMarket(userId, mtmUpdates)
    if (closedCount > 0L) {
      tradingRepo.updateEngineState(
        userId = userId,
        status = engine.status,
        activeMode = cfg.tradingMode,
        allocatedUsedUsdt = max(0.0, engine.allocatedUsedUsdt - closedNotional),
        dailyPnlUsdt = engine.dailyPnlUsdt + realizedDelta,
        totalRealizedPnlUsdt = engine.totalRealizedPnlUsdt + realizedDelta,
        openPositionsCount = max(0L, engine.openPositionsCount - closedCount),
        cycleCount = engine.cycleCount,
        lastActionSummary = "Auto-closed: ${closedMessages.joinToString("; ")}"
      )
      onBanner("Auto-executed ${closedMessages.joinToString(", ")}")
    }

    // 2. Evaluate Paper Limit / Stop-Limit Orders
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
          if (ord.side == "BUY") {
            val fee = ord.notionalUsdt * 0.001
            val sl = if (ord.stopLoss > 0.0) ord.stopLoss else livePrice * (1.0 - cfg.stopLossDefaultPct / 100.0)
            val tp = if (ord.takeProfit > 0.0) ord.takeProfit else livePrice * (1.0 + cfg.takeProfitDefaultPct / 100.0)
            tradingRepo.openPositionAndTrade(
              userId,
              SpotPosition(
                userId = userId,
                symbol = ord.symbol,
                mode = "PAPER",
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
                side = "BUY",
                mode = "PAPER",
                orderType = ord.orderType,
                quantity = ord.notionalUsdt / livePrice,
                price = livePrice,
                notionalUsdt = ord.notionalUsdt,
                feeUsdt = fee,
                realizedPnlUsdt = 0.0,
                binanceOrderId = "PAPER-LMT-${System.currentTimeMillis()}",
                decisionId = "limit_fill",
                status = "SIMULATED"
              )
            )
            recordNotification("ORDER", "${ord.orderType} BUY Filled", "${ord.symbol} @ ${formatCryptoPrice(livePrice)}", ord.symbol)
            onBanner("${ord.orderType} BUY filled: ${ord.symbol} @ ${formatCryptoPrice(livePrice)}")
          } else {
            val pos = openPos.firstOrNull { it.symbol == ord.symbol }
            if (pos != null) {
              tradingRepo.closePositionAndRecordTrade(userId, pos, livePrice, "CLOSED")
              recordNotification("ORDER", "${ord.orderType} SELL Filled", "${ord.symbol} @ ${formatCryptoPrice(livePrice)}", ord.symbol)
              onBanner("${ord.orderType} SELL filled: ${ord.symbol} @ ${formatCryptoPrice(livePrice)}")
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
