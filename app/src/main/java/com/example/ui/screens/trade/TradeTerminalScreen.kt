package com.example.ui.screens.trade

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import com.example.data.repository.FundingRateItem
import com.example.data.repository.OrderBookSnapshot
import com.example.data.repository.PublicMarketTrade
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.domain.formatCryptoPrice
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.OrderBookAndTradesPanel
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.PriceFlashText
import com.example.ui.components.ProCandlestickChart
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun TradeTerminalScreen(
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
  val openPosForList = remember(positions) { positions.filter { it.status == "OPEN" } }
  val availableMarginUsdt = (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)

  LaunchedEffect(selectedSymbol, markPrice) {
    if (limitPriceInput.isBlank() && markPrice > 0.0) {
      limitPriceInput = "%.6f".format(markPrice).trimEnd('0').trimEnd('.')
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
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
              Text(selectedSymbol, style = MaterialTheme.typography.headlineSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
              val chg = activeTicker?.priceChangePercent ?: 0.0
              StatusPill(
                text = "${if (chg >= 0) "+" else ""}${"%.2f".format(chg)}%",
                color = if (chg >= 0) ProfitEmerald else LossCrimson
              )
            }
            PriceFlashText(
              price = markPrice,
              formatted = if (markPrice > 0.0) formatCryptoPrice(markPrice) else "Syncing...",
              style = MaterialTheme.typography.titleLarge
            )
            if (funding != null) {
              Text(
                text = "8h Funding: ${if (funding.fundingRatePct >= 0) "+" else ""}${"%.4f".format(funding.fundingRatePct)}% • Mode: ${tradingConfig.tradingMode}",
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
              Icon(Icons.Default.AddAlert, contentDescription = "Create Price Alert", tint = ElectricBlue)
            }
            PremiumOutlinedButton(
              text = "Switch Pair",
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
                label = { Text(sym) }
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
          title = "USD-M Perpetual Order Ticket",
          subtitle = "Avail Margin: $${"%.2f".format(availableMarginUsdt)} USDT • ${effLeverage}x $marginType"
        )

        SegmentedTabRow(
          options = listOf("BUY" to "BUY / LONG", "SELL" to "SELL / SHORT"),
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
              label = { Text(ot.replace("_", " ")) },
              modifier = Modifier.testTag("trade_order_type_${ot.lowercase()}")
            )
          }
          FilterChip(
            selected = marginType == "ISOLATED",
            onClick = { marginType = "ISOLATED" },
            label = { Text("Isolated") }
          )
          FilterChip(
            selected = marginType == "CROSSED",
            onClick = { marginType = "CROSSED" },
            label = { Text("Cross") }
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
                label = { Text("${lev}x") },
                modifier = Modifier.testTag("trade_lev_chip_${lev}x")
              )
            }
          }
          PremiumOutlinedButton(
            text = "Sync ${effLeverage}x",
            onClick = { onSetFuturesLeverage(selectedSymbol, effLeverage, marginType) },
            enabled = !isBusy,
            leadingIcon = Icons.Default.Tune,
            accentColor = ElectricBlue,
            modifier = Modifier.padding(start = 8.dp).testTag("trade_sync_lev_btn")
          )
        }

        PremiumTextField(
          label = "Order Notional (USDT)",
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
                label = { Text("${(frac * 100).toInt()}%") },
                modifier = Modifier.weight(1f)
              )
            }
          }
        }

        if (orderType == "LIMIT" || orderType == "STOP_LIMIT") {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (orderType == "STOP_LIMIT") {
              PremiumTextField(
                label = "Stop Trigger",
                value = stopPriceInput,
                onValueChange = { raw -> stopPriceInput = raw.filter { it.isDigit() || it == '.' } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
              )
            }
            PremiumTextField(
              label = "Limit Price",
              value = limitPriceInput,
              onValueChange = { raw -> limitPriceInput = raw.filter { it.isDigit() || it == '.' } },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              modifier = Modifier.weight(1f)
            )
          }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PremiumTextField(
            label = "Stop Loss (Opt)",
            value = slInput,
            onValueChange = { raw -> slInput = raw.filter { it.isDigit() || it == '.' } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f)
          )
          PremiumTextField(
            label = "Take Profit (Opt)",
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
          Text("Reduce-Only Order", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          Switch(checked = reduceOnly, onCheckedChange = { reduceOnly = it })
        }

        val parsedNotional = notionalInput.toDoubleOrNull() ?: 0.0
        val refPx = limitPriceInput.toDoubleOrNull()?.takeIf { orderType != "MARKET" && it > 0.0 } ?: markPrice
        val estQty = if (refPx > 0.0) parsedNotional / refPx else 0.0
        val estMargin = parsedNotional / effLeverage.coerceAtLeast(1)

        MetricKeyValueRow("Est. Contract Qty", "${"%.4f".format(estQty)} $selectedSymbol", TextPrimary)
        MetricKeyValueRow("Required Margin + Fee", "$${"%.2f".format(estMargin + parsedNotional * 0.0008)} USDT", ElectricBlue)

        PremiumButton(
          text = if (side == "BUY") "Place LONG $selectedSymbol (${effLeverage}x)" else "Place SHORT $selectedSymbol (${effLeverage}x)",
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
          accentColor = if (side == "BUY") ProfitEmerald else LossCrimson,
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("trade_place_order_button")
        )
      }
    }

    item {
      TerminalCard {
        SectionHeaderRow("Open Orders & Active Positions", subtitle = "${openOrders.size} orders • ${openPosForList.size} positions")
        if (openOrders.isEmpty() && openPosForList.isEmpty()) {
          EmptyStatePanel(
            title = "No open orders",
            subtitle = "Submitted LIMIT, STOP, and active Futures positions appear here in real time."
          )
        } else {
          openOrders.forEach { ord ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianSurface)
                .border(1.dp, CardBorderNavy, RoundedCornerShape(12.dp))
                .padding(10.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text("${ord.symbol} • ${ord.side} ${ord.orderType} (${ord.leverage}x)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text(
                  "Qty ${"%.4f".format(ord.quantity)} @ ${formatCryptoPrice(ord.limitPrice.takeIf { it > 0.0 } ?: ord.stopPrice)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextMuted
                )
              }
              IconButton(
                onClick = { onCancelOrder(ord.id) },
                modifier = Modifier.minimumInteractiveComponentSize().testTag("cancel_order_${ord.id}")
              ) {
                Icon(Icons.Default.Close, contentDescription = "Cancel Order", tint = LossCrimson)
              }
            }
          }
          openPosForList.forEach { pos ->
            val pnlPos = pos.unrealizedPnlUsdt >= 0.0
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ElevatedNavySurface)
                .padding(10.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column {
                Text("${pos.symbol} ${pos.positionSide} ${pos.leverage}x", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text("Entry ${formatCryptoPrice(pos.entryPrice)} • SL ${formatCryptoPrice(pos.stopLoss)} • TP ${formatCryptoPrice(pos.takeProfit)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
              }
              StatusPill(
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
          SectionHeaderRow("Recent Execution Fills", subtitle = "Last ${trades.take(5).size} trades")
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
      title = { Text("Select USD-M Perpetual", color = TextPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          PremiumTextField(
            label = "Search Pair (e.g. TRXUSDT, HOMEUSDT)",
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
        TextButton(onClick = { showSymbolPicker = false }) { Text("Close", color = TextSecondary) }
      }
    )
  }

  if (showAlertDialog) {
    AlertDialog(
      onDismissRequest = { showAlertDialog = false },
      containerColor = DarkNavySurface,
      title = { Text("Arm Price Alert ($selectedSymbol)", color = TextPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Current Mark Price: ${formatCryptoPrice(markPrice)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          PremiumTextField(
            label = "Target Price (USDT)",
            value = alertPriceInput,
            onValueChange = { raw -> alertPriceInput = raw.filter { it.isDigit() || it == '.' } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
          )
        }
      },
      confirmButton = {
        PremiumButton(
          text = "Arm Alert",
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
        TextButton(onClick = { showAlertDialog = false }) { Text("Cancel") }
      }
    )
  }
}