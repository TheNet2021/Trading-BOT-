package com.example.ui.screens.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTickerEntity
import com.example.data.model.EngineState
import com.example.data.model.OpenOrder
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceOpenOrderDto
import com.example.data.repository.FundingRateItem
import com.example.data.repository.OrderBookSnapshot
import com.example.data.repository.PublicMarketTrade
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.domain.AppStrings
import com.example.domain.formatCryptoPrice
import com.example.domain.stringsFor
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GradientButton
import com.example.ui.components.LtrContent
import com.example.ui.components.RiskMeter
import com.example.ui.components.StatusChip
import com.example.ui.components.ltrIsolate
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.OrderBookAndTradesPanel
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.PriceFlashText
import com.example.ui.components.ProCandlestickChart
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.OnHeroText
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.screens.portfolio.PortfolioOrderMatcher
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun TradeTerminalScreen(
  strings: AppStrings = stringsFor("ar"),
  selectedSymbol: String,
  selectedInterval: String,
  candles: List<CandleBar>,
  indicatorSnapshot: IndicatorSnapshot?,
  tickers: List<CachedTickerEntity>,
  explorerTickers: List<CachedTickerEntity>,
  orderBook: OrderBookSnapshot?,
  recentTrades: List<PublicMarketTrade>,
  fundingRates: List<FundingRateItem>,
  tradingConfig: TradingConfig,
  engineState: EngineState,
  positions: List<SpotPosition>,
  livePositions: List<BinanceFuturesPositionDto> = emptyList(),
  liveOpenOrders: List<BinanceOpenOrderDto> = emptyList(),
  positionsSyncError: String? = null,
  lastPositionsSyncMs: Long = 0L,
  onCloseLivePosition: (BinanceFuturesPositionDto) -> Unit = {},
  onRefreshPositions: () -> Unit = {},
  openOrders: List<OpenOrder>,
  trades: List<TradeRecord>,
  isBusy: Boolean,
  onSelectSymbolAndInterval: (String, String) -> Unit,
  onPlaceOrder: (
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
  ) -> Unit,
  onSetFuturesLeverage: (String, Int, String) -> Unit,
  onCancelOrder: (String) -> Unit,
  onCreatePriceAlert: (Double, String, String) -> Unit
) {
  var side by remember { mutableStateOf("BUY") }
  var orderType by remember { mutableStateOf("MARKET") }
  var marginType by remember(tradingConfig.futuresMarginType) {
    mutableStateOf(if (tradingConfig.futuresMarginType == "CROSSED") "CROSSED" else "ISOLATED")
  }
  var leverage by remember(tradingConfig.futuresLeverage, tradingConfig.noLeverageMode) {
    mutableIntStateOf(if (tradingConfig.noLeverageMode) 1 else tradingConfig.futuresLeverage.toInt().coerceIn(1, 20))
  }
  var notionalInput by remember { mutableStateOf("6.0") }
  var limitPriceInput by remember { mutableStateOf("") }
  var stopPriceInput by remember { mutableStateOf("") }
  var slInput by remember { mutableStateOf("") }
  var tpInput by remember { mutableStateOf("") }
  var reduceOnly by remember { mutableStateOf(false) }
  var showSymbolPicker by remember { mutableStateOf(false) }
  var symbolSearch by remember { mutableStateOf("") }
  var showAlertDialog by remember { mutableStateOf(false) }
  var alertPriceInput by remember { mutableStateOf("") }

  val combinedTickers = remember(tickers, explorerTickers) {
    val map = linkedMapOf<String, CachedTickerEntity>()
    tickers.forEach { map[it.symbol] = it }
    explorerTickers.forEach { t ->
      val cur = map[t.symbol]
      if (cur == null || t.updatedAtMs > cur.updatedAtMs) map[t.symbol] = t
    }
    map.values.toList()
  }

  val activeTicker = remember(combinedTickers, selectedSymbol) {
    combinedTickers.find { it.symbol.equals(selectedSymbol, ignoreCase = true) }
  }
  val markPrice = activeTicker?.lastPrice ?: indicatorSnapshot?.lastPrice ?: candles.lastOrNull()?.close ?: 0.0
  val funding = remember(fundingRates, selectedSymbol) {
    fundingRates.firstOrNull { it.symbol.equals(selectedSymbol, ignoreCase = true) }
  }
  val effLeverage = if (tradingConfig.noLeverageMode) 1 else leverage.coerceIn(1, 20)
  // Live exchange positions (Testnet/Mainnet) merged with ledger rows;
  // the ledger alone hid every real open from this screen.
  val livePosForList = remember(livePositions) { TerminalPositionsPolicy.liveOpen(livePositions) }
  val openPosForList = remember(positions, livePositions) {
    TerminalPositionsPolicy.ledgerToShow(positions, livePositions)
  }
  val totalOpenPositions = livePosForList.size + openPosForList.size
  // Sync positions every time the terminal is entered/re-entered.
  LaunchedEffect(Unit) { onRefreshPositions() }
  val availableMarginUsdt = (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)

  LaunchedEffect(selectedSymbol, markPrice) {
    if (limitPriceInput.isBlank() && markPrice > 0.0) {
      limitPriceInput = "%.6f".format(markPrice).trimEnd('0').trimEnd('.')
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      TerminalCard(borderColor = ElectricPurple.copy(alpha = 0.45f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              LtrContent {
                Text(selectedSymbol, style = MaterialTheme.typography.headlineSmall, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
              }
              val chg = activeTicker?.priceChangePercent ?: 0.0
              StatusChip(
                text = ltrIsolate("${if (chg >= 0) "+" else ""}${"%.2f".format(chg)}%"),
                color = if (chg >= 0) ProfitEmerald else LossCrimson
              )
            }
            PriceFlashText(
              price = markPrice,
              formatted = if (markPrice > 0.0) formatCryptoPrice(markPrice) else strings.syncingLabel,
              style = MaterialTheme.typography.titleLarge
            )
            if (funding != null) {
              Text(
                text = "${strings.fundingLabel}: ${ltrIsolate((if (funding.fundingRatePct >= 0) "+" else "") + "%.4f".format(funding.fundingRatePct) + "%")} • ${strings.modeWordLabel}: ${ltrIsolate(tradingConfig.tradingMode)}",
                style = MaterialTheme.typography.labelSmall,
                color = ElectricBlue
              )
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = {
                alertPriceInput = if (markPrice > 0.0) markPrice.toString() else ""
                showAlertDialog = true
              },
              modifier = Modifier.minimumInteractiveComponentSize().testTag("trade_alert_button")
            ) {
              Icon(Icons.Default.AddAlert, contentDescription = strings.createPriceAlertLabel, tint = ElectricBlue)
            }
            PremiumOutlinedButton(
              text = strings.switchPairLabel,
              onClick = { showSymbolPicker = true },
              leadingIcon = Icons.Default.Search,
              accentColor = ElectricBlue,
              modifier = Modifier.testTag("trade_switch_symbol_btn")
            )
          }
        }

        if (tradingConfig.watchlistPairs.isNotEmpty()) {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            (tradingConfig.watchlistPairs + selectedSymbol).distinct().forEach { sym ->
              FilterChip(
                selected = sym == selectedSymbol,
                onClick = { onSelectSymbolAndInterval(sym, selectedInterval) },
                label = { LtrContent { Text(sym, maxLines = 1, softWrap = false) } },
                modifier = Modifier.heightIn(min = 48.dp)
              )
            }
          }
        }
      }
    }

    item {
      ProCandlestickChart(
        symbol = selectedSymbol,
        selectedInterval = selectedInterval,
        candles = candles,
        snapshot = indicatorSnapshot,
        onSelectInterval = { tf -> onSelectSymbolAndInterval(selectedSymbol, tf) },
        onCreateAlertAtPrice = { p ->
          alertPriceInput = p.toString()
          showAlertDialog = true
        },
        chartHeight = 250.dp
      )
    }

    item {
      OrderBookAndTradesPanel(
        orderBook = orderBook,
        recentTrades = recentTrades,
        onPickPrice = { picked ->
          limitPriceInput = "%.6f".format(picked).trimEnd('0').trimEnd('.')
          if (orderType == "MARKET") orderType = "LIMIT"
        }
      )
    }

    item {
      TerminalCard(borderColor = (if (side == "BUY") ProfitEmerald else LossCrimson).copy(alpha = 0.45f)) {
        SectionHeaderRow(
          title = strings.orderTicketTitle,
          subtitle = "${strings.availMarginLabel}: ${ltrIsolate("$" + "%.2f".format(availableMarginUsdt) + " USDT")} • ${ltrIsolate(effLeverage.toString() + "x")} ${if (marginType == "CROSSED") strings.crossLabel else strings.isolatedLabel}"
        )

        SegmentedTabRow(
          options = listOf("BUY" to strings.buyLongLabel, "SELL" to strings.sellShortLabel),
          selectedKey = side,
          onSelect = { side = it }
        )

        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          listOf("MARKET", "LIMIT", "STOP_LIMIT").forEach { ot ->
            FilterChip(
              selected = orderType == ot,
              onClick = { orderType = ot },
              label = {
                Text(
                  when (ot) {
                    "MARKET" -> strings.marketOrderLabel
                    "LIMIT" -> strings.limitOrderLabel
                    else -> strings.stopLimitLabel
                  },
                  maxLines = 1
                )
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("trade_order_type_${ot.lowercase()}")
            )
          }
          FilterChip(
            selected = marginType == "ISOLATED",
            onClick = { marginType = "ISOLATED" },
            label = { Text(strings.isolatedLabel, maxLines = 1) },
            modifier = Modifier.heightIn(min = 48.dp)
          )
          FilterChip(
            selected = marginType == "CROSSED",
            onClick = { marginType = "CROSSED" },
            label = { Text(strings.crossLabel, maxLines = 1) },
            modifier = Modifier.heightIn(min = 48.dp)
          )
        }

        // Leverage row synced with noLeverageMode
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            listOf(1, 3, 5, 10, 20).forEach { lev ->
              FilterChip(
                selected = effLeverage == lev,
                enabled = !tradingConfig.noLeverageMode || lev == 1,
                onClick = { leverage = lev },
                label = { LtrContent { Text("${lev}x", maxLines = 1, softWrap = false) } },
                modifier = Modifier.heightIn(min = 48.dp).testTag("trade_lev_chip_${lev}x")
              )
            }
          }
          PremiumOutlinedButton(
            text = strings.syncLeverageLabel.replace("{lev}", effLeverage.toString()),
            onClick = { onSetFuturesLeverage(selectedSymbol, effLeverage, marginType) },
            enabled = !isBusy,
            leadingIcon = Icons.Default.Tune,
            accentColor = ElectricBlue,
            modifier = Modifier.padding(start = 8.dp).testTag("trade_sync_lev_btn")
          )
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(strings.leverageLabel, style = MaterialTheme.typography.labelMedium, color = TextSecondary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            LtrContent {
              Text(effLeverage.toString() + "x", style = MaterialTheme.typography.labelMedium, color = ElectricPurple, fontWeight = FontWeight.Bold, maxLines = 1)
            }
          }
          Slider(
            value = effLeverage.toFloat(),
            onValueChange = { if (!tradingConfig.noLeverageMode) leverage = it.toInt().coerceIn(1, 20) },
            valueRange = 1f..20f,
            steps = 18,
            enabled = !tradingConfig.noLeverageMode,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("trade_leverage_slider")
          )
          RiskMeter(
            fraction = effLeverage / 20f,
            label = strings.riskLabel,
            valueLabel = effLeverage.toString() + "x / 20x"
          )
        }

        PremiumTextField(
          label = strings.orderNotionalLabel,
          value = notionalInput,
          onValueChange = { raw -> notionalInput = raw.filter { it.isDigit() || it == '.' } },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          modifier = Modifier.fillMaxWidth().testTag("trade_notional_input")
        )

        if (availableMarginUsdt > 0.0) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0.25, 0.50, 0.75, 1.0).forEach { frac ->
              FilterChip(
                selected = false,
                onClick = {
                  val target = (availableMarginUsdt * effLeverage * frac * 0.98).coerceAtLeast(0.0)
                  notionalInput = "%.2f".format(target)
                },
                label = { LtrContent { Text("${(frac * 100).toInt()}%", maxLines = 1, softWrap = false) } },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
              )
            }
          }
        }

        if (orderType == "LIMIT" || orderType == "STOP_LIMIT") {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (orderType == "STOP_LIMIT") {
              PremiumTextField(
                label = strings.stopTriggerLabel,
                value = stopPriceInput,
                onValueChange = { raw -> stopPriceInput = raw.filter { it.isDigit() || it == '.' } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
              )
            }
            PremiumTextField(
              label = strings.limitPriceLabel,
              value = limitPriceInput,
              onValueChange = { raw -> limitPriceInput = raw.filter { it.isDigit() || it == '.' } },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              modifier = Modifier.weight(1f)
            )
          }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PremiumTextField(
            label = strings.stopLossOptLabel,
            value = slInput,
            onValueChange = { raw -> slInput = raw.filter { it.isDigit() || it == '.' } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f)
          )
          PremiumTextField(
            label = strings.takeProfitOptLabel,
            value = tpInput,
            onValueChange = { raw -> tpInput = raw.filter { it.isDigit() || it == '.' } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f)
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(strings.reduceOnlyLabel, style = MaterialTheme.typography.bodyMedium, color = TextSecondary, maxLines = 2, modifier = Modifier.weight(1f))
          Switch(checked = reduceOnly, onCheckedChange = { reduceOnly = it })
        }

        val parsedNotional = notionalInput.toDoubleOrNull() ?: 0.0
        val refPx = limitPriceInput.toDoubleOrNull()?.takeIf { orderType != "MARKET" && it > 0.0 } ?: markPrice
        val estQty = if (refPx > 0.0) parsedNotional / refPx else 0.0
        val estMargin = parsedNotional / effLeverage.coerceAtLeast(1)

        MetricKeyValueRow(strings.estContractQtyLabel, "${"%.4f".format(estQty)} $selectedSymbol", TextPrimary)
        MetricKeyValueRow(strings.requiredMarginFeeLabel, "$${"%.2f".format(estMargin + parsedNotional * 0.0008)} USDT", ElectricBlue)

        GradientButton(
          text = (if (side == "BUY") strings.placeLongLabel else strings.placeShortLabel)
            .replace("{symbol}", selectedSymbol)
            .replace("{lev}", effLeverage.toString()),
          onClick = {
            onPlaceOrder(
              selectedSymbol,
              side,
              orderType,
              parsedNotional,
              limitPriceInput.toDoubleOrNull() ?: 0.0,
              stopPriceInput.toDoubleOrNull() ?: 0.0,
              slInput.toDoubleOrNull() ?: 0.0,
              tpInput.toDoubleOrNull() ?: 0.0,
              effLeverage,
              marginType,
              reduceOnly
            )
          },
          enabled = !isBusy && parsedNotional > 0.0,
          isLoading = isBusy,
          gradient = if (side == "BUY") {
            androidx.compose.ui.graphics.Brush.linearGradient(listOf(ProfitEmerald, ElectricPurple))
          } else {
            androidx.compose.ui.graphics.Brush.linearGradient(listOf(LossCrimson, LossCrimson.copy(alpha = 0.82f)))
          },
          contentColor = OnHeroText,
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("trade_place_order_button")
        )
      }
    }

    item {
      TerminalCard {
        SectionHeaderRow(
          strings.openOrdersPositionsTitle,
          subtitle = "${openOrders.size} ${strings.ordersWord} • $totalOpenPositions ${strings.positionsWord}"
        )
        if (lastPositionsSyncMs > 0L) {
          val ageSec = ((System.currentTimeMillis() - lastPositionsSyncMs) / 1000L).coerceAtLeast(0L)
          Text(
            strings.terminalLastSyncLabel.replace("{sec}", ageSec.toString()),
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
          )
        }
        if (positionsSyncError != null) {
          Text(
            strings.terminalPositionsSyncError,
            style = MaterialTheme.typography.labelMedium,
            color = WarningAmber,
            fontWeight = FontWeight.SemiBold
          )
          PremiumOutlinedButton(
            text = strings.terminalSyncNowLabel,
            onClick = onRefreshPositions,
            enabled = !isBusy,
            accentColor = WarningAmber,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("terminal_positions_retry")
          )
        }
        if (openOrders.isEmpty() && totalOpenPositions == 0 && positionsSyncError == null) {
          EmptyStatePanel(
            title = strings.noOpenOrdersTitle,
            subtitle = strings.noOpenOrdersSub
          )
        } else {
          openOrders.forEach { ord ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(ObsidianSurface)
                .border(1.dp, CardBorderNavy, RoundedCornerShape(16.dp))
                .padding(10.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("${ord.symbol} • ${ord.side} ${ord.orderType} (${ord.leverage}x)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text(
                  "${strings.qtyLabel} ${ltrIsolate("%.4f".format(ord.quantity))} @ ${ltrIsolate(formatCryptoPrice(ord.limitPrice.takeIf { it > 0.0 } ?: ord.stopPrice))}",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextMuted
                )
              }
              IconButton(
                onClick = { onCancelOrder(ord.id) },
                modifier = Modifier.minimumInteractiveComponentSize().testTag("cancel_order_${ord.id}")
              ) {
                Icon(Icons.Default.Close, contentDescription = strings.cancelOrderLabel, tint = LossCrimson)
              }
            }
          }
          livePosForList.forEach { fp ->
            val pnlPos = fp.unrealizedProfit >= 0.0
            val slOrder = PortfolioOrderMatcher.findSlOrder(fp.symbol, liveOpenOrders)
            val tpOrder = PortfolioOrderMatcher.findTpOrder(fp.symbol, liveOpenOrders)
            val slTxt = slOrder?.stopPrice?.takeIf { it > 0.0 }?.let { formatCryptoPrice(it) } ?: strings.notSetLabel
            val tpTxt = tpOrder?.stopPrice?.takeIf { it > 0.0 }?.let { formatCryptoPrice(it) } ?: strings.notSetLabel
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(ElevatedNavySurface)
                .padding(10.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    "${ltrIsolate(fp.symbol)} ${ltrIsolate(fp.positionSide)} ${ltrIsolate(fp.leverage.toString() + "x")}",
                    style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1
                  )
                  StatusChip(
                    text = TerminalPositionsPolicy.environmentBadge(fp.environment),
                    color = if (fp.environment.equals("TESTNET", true)) WarningAmber else LossCrimson
                  )
                }
                StatusChip(
                  text = "${if (pnlPos) "+" else ""}${"%.2f".format(fp.unrealizedProfit)} USDT",
                  color = if (pnlPos) ProfitEmerald else LossCrimson
                )
              }
              Text(
                "${strings.entryLabel} ${ltrIsolate(formatCryptoPrice(fp.entryPrice))} • ${strings.markLabel} ${ltrIsolate(formatCryptoPrice(fp.markPrice))}",
                style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 2
              )
              MetricKeyValueRow(
                strings.slTpProtectionLabel,
                "$slTxt / $tpTxt",
                if (slOrder != null && tpOrder != null) ProfitEmerald else WarningAmber
              )
              if (slOrder == null && tpOrder == null) {
                Text(
                  strings.noProtectionWarningLabel,
                  style = MaterialTheme.typography.labelMedium,
                  color = LossCrimson,
                  fontWeight = FontWeight.SemiBold
                )
              }
              PremiumOutlinedButton(
                text = strings.closeFuturesMarketLabel,
                onClick = { onCloseLivePosition(fp) },
                enabled = !isBusy,
                leadingIcon = Icons.Default.Close,
                accentColor = WarningAmber,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                  .testTag("terminal_close_live_${fp.symbol}")
              )
            }
          }
          openPosForList.forEach { pos ->
            val pnlPos = pos.unrealizedPnlUsdt >= 0.0
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(ElevatedNavySurface)
                .padding(10.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("${ltrIsolate(pos.symbol)} ${ltrIsolate(pos.positionSide)} ${ltrIsolate(pos.leverage.toString() + "x")}", style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1)
                StatusChip(
                  text = TerminalPositionsPolicy.environmentBadge(pos.mode),
                  color = ElectricBlue
                )
                Text("${strings.entryLabel} ${ltrIsolate(formatCryptoPrice(pos.entryPrice))} • SL ${ltrIsolate(formatCryptoPrice(pos.stopLoss))} • TP ${ltrIsolate(formatCryptoPrice(pos.takeProfit))}", style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 2)
              }
              StatusChip(
                text = "${if (pnlPos) "+" else ""}${"%.2f".format(pos.unrealizedPnlUsdt)} USDT",
                color = if (pnlPos) ProfitEmerald else LossCrimson
              )
            }
          }
        }
      }
    }

    if (trades.isNotEmpty()) {
      item {
        TerminalCard {
          SectionHeaderRow(strings.recentFillsTitle, subtitle = strings.lastTradesLabel.replace("{count}", trades.take(5).size.toString()))
          trades.take(5).forEach { tr ->
            MetricKeyValueRow(
              "${tr.side} ${tr.symbol} (${tr.orderType})",
              "${"%.4f".format(tr.quantity)} @ ${formatCryptoPrice(tr.price)}",
              if (tr.side == "BUY") ProfitEmerald else LossCrimson
            )
          }
        }
      }
    }
  }

  if (showSymbolPicker) {
    val matching = remember(combinedTickers, symbolSearch) {
      val q = symbolSearch.trim().uppercase()
      combinedTickers
        .filter { q.isBlank() || it.symbol.contains(q) }
        .sortedByDescending { it.quoteVolume }
        .take(60)
    }
    AlertDialog(
      onDismissRequest = { showSymbolPicker = false },
      containerColor = DarkNavySurface,
      title = { Text(strings.selectPairTitle, color = TextPrimary, fontWeight = FontWeight.Bold) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          PremiumTextField(
            label = strings.searchPairHint,
            value = symbolSearch,
            onValueChange = { symbolSearch = it },
            leadingIcon = Icons.Default.Search,
            modifier = Modifier.fillMaxWidth()
          )
          LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            items(matching, key = { it.symbol }) { item ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .background(ObsidianSurface)
                  .heightIn(min = 52.dp)
                  .clickable {
                    onSelectSymbolAndInterval(item.symbol, selectedInterval)
                    showSymbolPicker = false
                  }
                  .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(item.symbol, style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                Text(formatCryptoPrice(item.lastPrice), style = MaterialTheme.typography.labelMedium, color = ElectricBlue)
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showSymbolPicker = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.closeLabel, color = TextSecondary, fontWeight = FontWeight.Bold) }
      }
    )
  }

  if (showAlertDialog) {
    AlertDialog(
      onDismissRequest = { showAlertDialog = false },
      containerColor = DarkNavySurface,
      title = { Text(strings.armPriceAlertTitle.replace("{symbol}", selectedSymbol), color = TextPrimary, fontWeight = FontWeight.Bold) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(strings.currentMarkPriceLabel.replace("{price}", formatCryptoPrice(markPrice)), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          PremiumTextField(
            label = strings.targetPriceLabel,
            value = alertPriceInput,
            onValueChange = { raw -> alertPriceInput = raw.filter { it.isDigit() || it == '.' } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
          )
        }
      },
      confirmButton = {
        PremiumButton(
          text = strings.armAlertLabel,
          onClick = {
            val target = alertPriceInput.toDoubleOrNull() ?: 0.0
            if (target > 0.0) {
              val cond = if (target >= markPrice) "ABOVE" else "BELOW"
              onCreatePriceAlert(target, cond, "Created from Trade Terminal")
            }
            showAlertDialog = false
          },
          accentColor = ProfitEmerald
        )
      },
      dismissButton = {
        TextButton(onClick = { showAlertDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.cancelLabel, fontWeight = FontWeight.Bold) }
      }
    )
  }
}