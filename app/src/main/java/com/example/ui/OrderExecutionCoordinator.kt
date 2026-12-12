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
    marketCategory: String = "SPOT",
    leverage: Int = 1,
    marginType: String = "ISOLATED",
    reduceOnly: Boolean = false,
    executeBackendSpotOrder: (suspend (
      symbol: String,
      side: String,
      orderType: String,
      notionalUsdt: Double,
      limitPrice: Double,
      stopPrice: Double,
      marketCategory: String,
      leverage: Int,
      marginType: String,
      reduceOnly: Boolean
    ) -> Result<String>)? = null
  ) {
    if (engine.status == "EMERGENCY_HALT") {
      onBanner("Emergency stop is active. Reset engine before placing new orders.")
      return
    }

    val isFutures = marketCategory.equals("FUTURES", ignoreCase = true)
    val cleanMarket = if (isFutures) "FUTURES" else "SPOT"
    val cleanLev = if (isFutures) leverage.coerceIn(1, 20) else 1
    val cleanMargin = if (marginType.equals("CROSSED", ignoreCase = true)) "CROSSED" else "ISOLATED"
    val minNotional = if (isFutures) 5.0 else 10.0

    if (notionalUsdt < minNotional) {
      onBanner("Minimum Binance $cleanMarket order notional is ${"%.2f".format(minNotional)} USDT.")
      return
    }

    val cleanSide = if (side.equals("SELL", ignoreCase = true) || side.equals("SHORT", ignoreCase = true)) "SELL" else "BUY"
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
      executeBackendSpotOrder(
        symbol,
        cleanSide,
        cleanType,
        notionalUsdt,
        limitPriceInput,
        stopPriceInput,
        cleanMarket,
        cleanLev,
        cleanMargin,
        reduceOnly
      )
        .onSuccess { summary ->
          recordNotification("ORDER", "${cfg.tradingMode} $cleanMarket $cleanSide", summary, symbol)
          onBanner(summary)
        }
        .onFailure { err ->
          onBanner(err.localizedMessage ?: "Cloudflare Worker order failed.")
        }
      return
    }

    // PAPER SIMULATION EXECUTION (Spot or USD-M Futures LONG/SHORT)
    val available = (cfg.allocatedCapitalUsdt - engine.allocatedUsedUsdt).coerceAtLeast(0.0)
    if (isFutures) {
      val positionSide = if (cleanSide == "BUY") "LONG" else "SHORT"
      val opposing = openPositions.firstOrNull {
        it.symbol == symbol && it.status == "OPEN" && it.mode == "PAPER" &&
          it.marketCategory == "FUTURES" && it.positionSide != positionSide
      }
      if (reduceOnly || (opposing != null && cleanType == "MARKET")) {
        val targetPos = opposing ?: openPositions.firstOrNull {
          it.symbol == symbol && it.status == "OPEN" && it.mode == "PAPER" && it.marketCategory == "FUTURES"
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
              recordNotification("ORDER", "Paper Futures Closed", "$symbol @ ${formatCryptoPrice(exitPrice)} (${if (pnl >= 0) "+" else ""}${"%.2f".format(pnl)} USDT)", symbol)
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
        recordNotification("ORDER", "Paper Futures $positionSide ${cleanLev}x", "$symbol ${"%.4f".format(qty)} @ ${formatCryptoPrice(execPrice)}", symbol)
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
        recordNotification("ORDER", "Futures $cleanType $positionSide", "$symbol @ ${formatCryptoPrice(execPrice)} (${cleanLev}x)", symbol)
        onBanner("Futures $cleanType $positionSide placed for $symbol @ ${formatCryptoPrice(execPrice)}")
      }
      return
    }

    // SPOT PAPER SIMULATION
    if (cleanSide == "BUY") {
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
            marketCategory = "SPOT",
            positionSide = "LONG",
            leverage = 1L,
            marginUsdt = notionalUsdt,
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
            marketCategory = "SPOT",
            positionSide = "LONG",
            leverage = 1L,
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
            marketCategory = "SPOT",
            positionSide = "LONG",
            leverage = 1L,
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
      val holding = openPositions.firstOrNull { it.symbol == symbol && it.status == "OPEN" && it.mode == "PAPER" && it.marketCategory != "FUTURES" }
      if (holding == null) {
        onBanner("Spot-only rule: open a $symbol Spot holding before selling (or switch to FUTURES for SHORT).")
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
              allocatedUsedUsdt = max(0.0, engine.allocatedUsedUsdt - holding.effectiveMarginUsdt()),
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
            marketCategory = "SPOT",
            positionSide = "LONG",
            leverage = 1L,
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

    // 1. Evaluate open Paper positions mark-to-market & SL/TP (Spot & Futures LONG/SHORT)
    val openPos = positions.filter { it.status == "OPEN" && it.mode == "PAPER" }
    val mtmUpdates = mutableListOf<Triple<String, Double, Double>>()
    var realizedDelta = 0.0
    var releasedMargin = 0.0
    var closedCount = 0L
    val closedMessages = mutableListOf<String>()

    for (pos in openPos) {
      val livePrice = priceMap[pos.symbol] ?: continue
      val isShort = pos.positionSide.equals("SHORT", ignoreCase = true)
      val hitSl = if (isShort) pos.stopLoss > 0.0 && livePrice >= pos.stopLoss else pos.stopLoss > 0.0 && livePrice <= pos.stopLoss
      val hitTp = if (isShort) pos.takeProfit > 0.0 && livePrice <= pos.takeProfit else pos.takeProfit > 0.0 && livePrice >= pos.takeProfit
      if (engine.status == "RUNNING" && (hitSl || hitTp)) {
        val label = if (hitTp) "TP" else "SL"
        tradingRepo.closePositionAndRecordTrade(userId, pos, livePrice, "CLOSED").onSuccess { pnl ->
          realizedDelta += pnl
          releasedMargin += pos.effectiveMarginUsdt()
          closedCount += 1L
          closedMessages.add("$label ${pos.symbol} @ ${formatCryptoPrice(livePrice)}")
          recordNotification("RISK", "$label Hit: ${pos.symbol}", "Closed @ ${formatCryptoPrice(livePrice)} (${"%.2f".format(pnl)} USDT)", pos.symbol)
        }
      } else if (abs(livePrice - pos.currentPrice) / max(pos.currentPrice, 1e-9) >= 0.0005) {
        val feeRate = if (pos.marketCategory == "FUTURES") 0.0004 else 0.001
        val fee = pos.notionalUsdt * feeRate
        val unrealized = if (isShort) {
          (pos.entryPrice - livePrice) * pos.quantity - fee
        } else {
          (livePrice - pos.entryPrice) * pos.quantity - fee
        }
        mtmUpdates.add(Triple(pos.id, livePrice, unrealized))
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
          val isFuturesOrd = ord.marketCategory == "FUTURES"
          if (isFuturesOrd && !ord.reduceOnly) {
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
            recordNotification("ORDER", "Futures ${ord.orderType} $posSide Filled", "${ord.symbol} @ ${formatCryptoPrice(livePrice)}", ord.symbol)
            onBanner("Futures ${ord.orderType} $posSide filled: ${ord.symbol} @ ${formatCryptoPrice(livePrice)}")
          } else if (ord.side == "BUY" && !ord.reduceOnly) {
            val fee = ord.notionalUsdt * 0.001
            val sl = if (ord.stopLoss > 0.0) ord.stopLoss else livePrice * (1.0 - cfg.stopLossDefaultPct / 100.0)
            val tp = if (ord.takeProfit > 0.0) ord.takeProfit else livePrice * (1.0 + cfg.takeProfitDefaultPct / 100.0)
            tradingRepo.openPositionAndTrade(
              userId,
              SpotPosition(
                userId = userId,
                symbol = ord.symbol,
                mode = "PAPER",
                marketCategory = "SPOT",
                positionSide = "LONG",
                leverage = 1L,
                marginUsdt = ord.notionalUsdt,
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
                marketCategory = "SPOT",
                positionSide = "LONG",
                leverage = 1L,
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
              recordNotification("ORDER", "${ord.orderType} Close Filled", "${ord.symbol} @ ${formatCryptoPrice(livePrice)}", ord.symbol)
              onBanner("${ord.orderType} close filled: ${ord.symbol} @ ${formatCryptoPrice(livePrice)}")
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
