package com.example.ui.screens.trade

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.example.domain.TradingCalculators
import com.example.domain.formatCryptoPrice
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.OrderBookAndTradesPanel
import com.example.ui.components.PriceFlashText
import com.example.ui.components.ProCandlestickChart
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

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
  fundingRates: List<FundingRateItem> = emptyList(),
  tradingConfig: TradingConfig,
  engineState: EngineState,
  positions: List<SpotPosition>,
  openOrders: List<OpenOrder>,
  trades: List<TradeRecord>,
  isBusy: Boolean,
  onSelectSymbolAndInterval: (String, String) -> Unit,
  onPlaceOrder: (String, String, String, Double, Double, Double, Double, Double, Int, String, Boolean) -> Unit,
  onSetFuturesLeverage: (String, Int, String) -> Unit = { _, _, _ -> },
  onCancelOrder: (String) -> Unit,
  onCreatePriceAlert: (Double, String, String) -> Unit
) {
  val tickerMap = remember(tickers, explorerTickers) {
    val map = linkedMapOf<String, CachedTickerEntity>()
    tickers.forEach { map[it.symbol] = it }
    explorerTickers.forEach { existing ->
      if (!map.containsKey(existing.symbol)) map[existing.symbol] = existing
    }
    map
  }
  val allPairs = remember(tradingConfig.watchlistPairs, explorerTickers, tickers, selectedSymbol) {
    (listOf(selectedSymbol) + tradingConfig.watchlistPairs + explorerTickers.map { it.symbol } + tickers.map { it.symbol })
      .map { it.trim().uppercase() }
      .filter { it.isNotBlank() }
      .distinct()
  }
  val ticker = (tickers.find { it.symbol == selectedSymbol } ?: explorerTickers.find { it.symbol == selectedSymbol })
  val livePrice = ticker?.lastPrice ?: candles.lastOrNull()?.close ?: 0.0
  val chg24h = ticker?.priceChangePercent ?: 0.0

  val fundingItem = remember(fundingRates, selectedSymbol) {
    fundingRates.firstOrNull { it.symbol.equals(selectedSymbol, ignoreCase = true) }
  }

  var pairMenuOpen by remember { mutableStateOf(false) }
  var pairSearchQuery by remember { mutableStateOf("") }
  var leverage by remember(tradingConfig.futuresLeverage, tradingConfig.noLeverageMode) {
    mutableIntStateOf(if (tradingConfig.noLeverageMode) 1 else tradingConfig.futuresLeverage.toInt().coerceIn(1, 20))
  }
  var marginType by remember(tradingConfig.futuresMarginType) {
    mutableStateOf(if (tradingConfig.futuresMarginType == "CROSSED") "CROSSED" else "ISOLATED")
  }
  var reduceOnly by remember { mutableStateOf(false) }
  var side by remember { mutableStateOf("BUY") }
  var orderType by remember { mutableStateOf("MARKET") }
  var notionalInput by remember { mutableStateOf("25") }
  var limitPriceInput by remember(selectedSymbol) { mutableStateOf(if (livePrice > 0) livePrice.toString() else "") }
  var stopPriceInput by remember(selectedSymbol) { mutableStateOf("") }
  var slInput by remember(selectedSymbol, livePrice) {
    val isShort = side == "SELL"
    val defSl = if (livePrice > 0) {
      if (isShort) livePrice * (1.0 + tradingConfig.stopLossDefaultPct / 100.0)
      else livePrice * (1.0 - tradingConfig.stopLossDefaultPct / 100.0)
    } else 0.0
    mutableStateOf(if (defSl > 0) "%.4f".format(defSl) else "")
  }
  var tpInput by remember(selectedSymbol, livePrice) {
    val isShort = side == "SELL"
    val defTp = if (livePrice > 0) {
      if (isShort) livePrice * (1.0 - tradingConfig.takeProfitDefaultPct / 100.0)
      else livePrice * (1.0 + tradingConfig.takeProfitDefaultPct / 100.0)
    } else 0.0
    mutableStateOf(if (defTp > 0) "%.4f".format(defTp) else "")
  }
  var showConfirmDialog by remember { mutableStateOf(false) }

  fun applyDirectionalSlTp(targetSide: String, basePx: Double) {
    if (basePx <= 0.0) return
    val isShort = targetSide == "SELL"
    val sl = if (isShort) basePx * (1.0 + tradingConfig.stopLossDefaultPct / 100.0) else basePx * (1.0 - tradingConfig.stopLossDefaultPct / 100.0)
    val tp = if (isShort) basePx * (1.0 - tradingConfig.takeProfitDefaultPct / 100.0) else basePx * (1.0 + tradingConfig.takeProfitDefaultPct / 100.0)
    slInput = "%.4f".format(sl)
    tpInput = "%.4f".format(tp)
  }

  val effectiveLev = if (tradingConfig.noLeverageMode) 1 else leverage.coerceIn(1, 20)
  val availableUsdt = (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)
  val parsedNotional = notionalInput.toDoubleOrNull() ?: 0.0
  val effectivePrice = if (orderType == "MARKET") livePrice else (limitPriceInput.toDoubleOrNull() ?: livePrice)
  val parsedSl = slInput.toDoubleOrNull() ?: 0.0
  val parsedTp = tpInput.toDoubleOrNull() ?: 0.0
  val feeRate = 0.0004
  val feeEst = parsedNotional * feeRate
  val marginReq = parsedNotional / effectiveLev.toDouble()
  val qtyEst = if (effectivePrice > 0.0) parsedNotional / effectivePrice else 0.0
  val rrEst = if (effectivePrice > 0.0 && parsedSl > 0.0 && parsedTp > 0.0) {
    TradingCalculators.calculateRiskReward(effectivePrice, parsedSl, parsedTp).ratio
  } else 0.0
  val liqEst = if (effectivePrice > 0.0) {
    TradingCalculators.estimateLiquidationPrice(
      isLong = side == "BUY",
      entryPrice = effectivePrice,
      leverage = effectiveLev.toDouble()
    ).estimatedLiquidationPrice
  } else 0.0

  val pendingOrders = remember(openOrders) { openOrders.filter { it.status == "OPEN" } }
  val holdingForSymbol = remember(positions, selectedSymbol) {
    positions.firstOrNull { it.symbol == selectedSymbol && it.status == "OPEN" }
  }

  if (pairMenuOpen) {
    val q = pairSearchQuery.trim().uppercase()
    val filteredPairs = allPairs.filter { q.isBlank() || it.contains(q) }.take(120)
    AlertDialog(
      onDismissRequest = { pairMenuOpen = false },
      containerColor = DarkNavySurface,
      title = { Text("Select USD-M Perpetual (${allPairs.size})", color = TextPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedTextField(
            value = pairSearchQuery,
            onValueChange = { pairSearchQuery = it },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            placeholder = { Text("Search BTCUSDT, ETHUSDT, SOLUSDT...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("trade_pair_search_input")
          )
          LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            items(filteredPairs, key = { it }) { sym ->
              val t = tickerMap[sym]
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .background(ObsidianSurface)
                  .clickable {
                    pairMenuOpen = false
                    pairSearchQuery = ""
                    onSelectSymbolAndInterval(sym, selectedInterval)
                  }
                  .padding(horizontal = 12.dp, vertical = 10.dp)
                  .testTag("trade_pair_option_$sym"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(sym, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                if (t != null && t.lastPrice > 0.0) {
                  val pos = t.priceChangePercent >= 0
                  Column(horizontalAlignment = Alignment.End) {
                    Text(formatCryptoPrice(t.lastPrice), style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                    Text(
                      "${if (pos) "+" else ""}${"%.2f".format(t.priceChangePercent)}%",
                      style = MaterialTheme.typography.labelSmall,
                      color = if (pos) ProfitEmerald else LossCrimson
                    )
                  }
                }
              }
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { pairMenuOpen = false }) { Text("Close", color = ElectricBlue) }
      }
    )
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // Pair Header + Live Funding Pill
    item {
      TerminalCard(padding = 12.dp) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Row(
              modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable { pairMenuOpen = true }
                .padding(vertical = 4.dp)
                .testTag("trade_pair_selector_button"),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(selectedSymbol, style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
              Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Pair", tint = ElectricBlue)
            }
            Text(
              text = "USD-M Perpetual ${effectiveLev}x${if (tradingConfig.noLeverageMode) " (No Leverage)" else ""} $marginType • ${tradingConfig.tradingMode}",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted
            )
          }
          Column(horizontalAlignment = Alignment.End) {
            PriceFlashText(livePrice, formatCryptoPrice(livePrice), style = MaterialTheme.typography.titleLarge)
            StatusPill("${if (chg24h >= 0) "+" else ""}${"%.2f".format(chg24h)}%", if (chg24h >= 0) ProfitEmerald else LossCrimson)
          }
        }
        if (fundingItem != null) {
          val remainMs = (fundingItem.nextFundingTimeMs - System.currentTimeMillis()).coerceAtLeast(0L)
          val hrs = remainMs / 3600_000L
          val mins = (remainMs % 3600_000L) / 60_000L
          val fundingStr = "${if (fundingItem.fundingRatePct >= 0) "+" else ""}${"%.4f".format(fundingItem.fundingRatePct)}%"
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              "Mark ${formatCryptoPrice(fundingItem.markPrice)}",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
            Text(
              "Funding $fundingStr (${hrs}h ${mins}m)",
              style = MaterialTheme.typography.labelSmall,
              color = if (fundingItem.fundingRatePct >= 0) ProfitEmerald else LossCrimson,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }
    }

    // Pro TradingView Chart
    item {
      ProCandlestickChart(
        symbol = selectedSymbol,
        selectedInterval = selectedInterval,
        candles = candles,
        snapshot = indicatorSnapshot,
        onSelectInterval = { tf -> onSelectSymbolAndInterval(selectedSymbol, tf) },
        onCreateAlertAtPrice = { p -> onCreatePriceAlert(p, if (p >= livePrice) "ABOVE" else "BELOW", "Chart Quick Alert") },
        chartHeight = 230.dp
      )
    }

    // Order Entry Ticket (100% USD-M Perpetual Futures)
    item {
      TerminalCard {
        SegmentedTabRow(
          options = listOf("BUY" to "LONG (BUY)", "SELL" to "SHORT (SELL)"),
          selectedKey = side,
          onSelect = { nextSide ->
            side = nextSide
            applyDirectionalSlTp(nextSide, effectivePrice)
          }
        )

        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          listOf("ISOLATED" to "Isolated", "CROSSED" to "Cross").forEach { (k, label) ->
            FilterChip(
              selected = marginType == k,
              onClick = {
                marginType = k
                onSetFuturesLeverage(selectedSymbol, effectiveLev, k)
              },
              label = { Text(label) },
              modifier = Modifier.testTag("futures_margin_$k")
            )
          }
          listOf(1, 3, 5, 10, 20).forEach { lev ->
            val enabledLev = !tradingConfig.noLeverageMode || lev == 1
            FilterChip(
              selected = effectiveLev == lev,
              enabled = enabledLev,
              onClick = {
                if (enabledLev) {
                  leverage = lev
                  onSetFuturesLeverage(selectedSymbol, lev, marginType)
                }
              },
              label = { Text(if (tradingConfig.noLeverageMode && lev == 1) "1x (No Lev)" else "${lev}x") },
              modifier = Modifier.testTag("futures_lev_${lev}x")
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Reduce-Only (Close Existing Position)", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          Switch(
            checked = reduceOnly,
            onCheckedChange = { reduceOnly = it },
            modifier = Modifier.testTag("futures_reduce_only_switch")
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          listOf("MARKET" to "Market", "LIMIT" to "Limit", "STOP_LIMIT" to "Stop-Limit").forEach { (k, label) ->
            FilterChip(selected = orderType == k, onClick = { orderType = k }, label = { Text(label) })
          }
        }

        if (orderType == "STOP_LIMIT") {
          OutlinedTextField(
            value = stopPriceInput,
            onValueChange = { stopPriceInput = it },
            label = { Text("Trigger Stop Price (USDT)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
          )
        }
        if (orderType != "MARKET") {
          OutlinedTextField(
            value = limitPriceInput,
            onValueChange = { limitPriceInput = it },
            label = { Text("Limit Price (USDT)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
          )
        }

        OutlinedTextField(
          value = notionalInput,
          onValueChange = { notionalInput = it },
          label = { Text("Position Notional (USDT) • Margin Free: $${"%.2f".format(availableUsdt)}") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          modifier = Modifier.fillMaxWidth().testTag("trade_notional_input")
        )
        if (parsedNotional in 0.01..4.99 && !reduceOnly) {
          Text(
            "Binance USD-M Futures minimum notional is $5.00 USDT (e.g. $1.00 margin at 5x+ leverage).",
            style = MaterialTheme.typography.labelSmall,
            color = com.example.ui.theme.WarningAmber
          )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(0.25, 0.50, 0.75, 1.0).forEach { pct ->
            Surface(
              shape = RoundedCornerShape(8.dp),
              color = ObsidianSurface,
              border = BorderStroke(1.dp, CardBorderNavy),
              modifier = Modifier
                .weight(1f)
                .clickable {
                  val target = if (!reduceOnly) availableUsdt * effectiveLev * pct else (holdingForSymbol?.notionalUsdt ?: 0.0) * pct
                  notionalInput = "%.2f".format(target.coerceAtLeast(0.0))
                }
            ) {
              Text(
                text = "${(pct * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = ElectricBlue,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
              )
            }
          }
        }

        if (!reduceOnly) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = slInput,
              onValueChange = { slInput = it },
              label = { Text("Stop-Loss") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
              value = tpInput,
              onValueChange = { tpInput = it },
              label = { Text("Take-Profit") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              modifier = Modifier.weight(1f)
            )
          }
        }

        MetricKeyValueRow("Est. Contract Quantity", "${"%.5f".format(qtyEst)} ${selectedSymbol.removeSuffix("USDT")}")
        if (!reduceOnly) {
          MetricKeyValueRow("Initial Margin (${effectiveLev}x $marginType)", "$${"%.2f".format(marginReq)} USDT", ElectricBlue)
          if (liqEst > 0.0) {
            MetricKeyValueRow("Est. Liquidation Price", formatCryptoPrice(liqEst), LossCrimson)
          }
        }
        MetricKeyValueRow(
          label = "Est. Futures Fee (0.04%)",
          value = "$${"%.3f".format(feeEst)}"
        )
        if (!reduceOnly && rrEst > 0.0) {
          MetricKeyValueRow("Est. Risk / Reward", "1 : ${"%.2f".format(rrEst)}", if (rrEst >= 1.5) ProfitEmerald else LossCrimson)
        }

        val dir = if (side == "BUY") "LONG" else "SHORT"
        val actionLabel = if (reduceOnly) "CLOSE $dir $selectedSymbol ($orderType)" else "$dir ${effectiveLev}x $selectedSymbol ($orderType)"

        Button(
          onClick = { showConfirmDialog = true },
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("place_order_button"),
          colors = ButtonDefaults.buttonColors(containerColor = if (side == "BUY") ProfitEmerald else LossCrimson)
        ) {
          Text(text = actionLabel, fontWeight = FontWeight.Bold)
        }
      }
    }

    // Live Order Book + Recent Trades
    item {
      OrderBookAndTradesPanel(
        orderBook = orderBook,
        recentTrades = recentTrades,
        onPickPrice = { picked ->
          if (orderType == "MARKET") orderType = "LIMIT"
          limitPriceInput = picked.toString()
        }
      )
    }

    // Open Orders
    item {
      TerminalCard {
        Text("Open Orders (${pendingOrders.size})", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        if (pendingOrders.isEmpty()) {
          Text("No active Limit or Stop-Limit orders.", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
        } else {
          pendingOrders.forEach { ord ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(ObsidianSurface)
                .padding(10.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column {
                val mktLabel = "FUT ${ord.leverage}x "
                Text("$mktLabel${ord.orderType} ${ord.side} ${ord.symbol}", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                Text("Limit ${formatCryptoPrice(ord.limitPrice)} • $${"%.2f".format(ord.notionalUsdt)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
              }
              IconButton(onClick = { onCancelOrder(ord.id) }) {
                Icon(Icons.Default.Close, contentDescription = "Cancel Order", tint = LossCrimson)
              }
            }
          }
        }
      }
    }

    // Order History
    if (trades.isNotEmpty()) {
      item {
        Text("Recent Order Fills", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      }
      items(trades.take(6), key = { it.id }) { tr ->
        TerminalCard(padding = 12.dp) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val futBadge = " [${tr.positionSide} ${tr.leverage}x]"
            Text("${tr.side} ${tr.symbol}$futBadge (${tr.orderType})", style = MaterialTheme.typography.labelLarge, color = if (tr.side == "BUY") ProfitEmerald else LossCrimson)
            Text(formatCryptoPrice(tr.price), style = MaterialTheme.typography.labelMedium, color = TextPrimary)
          }
          MetricKeyValueRow("Notional / Fee", "$${"%.2f".format(tr.notionalUsdt)} / $${"%.3f".format(tr.feeUsdt)}")
        }
      }
    }
  }

  if (showConfirmDialog) {
    val sideTitle = if (side == "BUY") "LONG Futures" else "SHORT Futures"
    AlertDialog(
      onDismissRequest = { showConfirmDialog = false },
      containerColor = DarkNavySurface,
      title = { Text("Confirm $sideTitle Order", color = TextPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          MetricKeyValueRow(
            "Market / Mode",
            "$selectedSymbol USD-M ${effectiveLev}x $marginType (${tradingConfig.tradingMode})"
          )
          MetricKeyValueRow("Type / Price", "$orderType @ ${formatCryptoPrice(effectivePrice)}")
          MetricKeyValueRow("Notional", "$${"%.2f".format(parsedNotional)} USDT")
          if (!reduceOnly) {
            MetricKeyValueRow("Margin Required", "$${"%.2f".format(marginReq)} USDT", ElectricBlue)
          } else {
            MetricKeyValueRow("Reduce-Only", "YES (Closes open position)", ElectricBlue)
          }
          MetricKeyValueRow("Est. Fee", "$${"%.3f".format(feeEst)} USDT")
          if (!reduceOnly) {
            MetricKeyValueRow("Stop-Loss / Take-Profit", "${formatCryptoPrice(parsedSl)} / ${formatCryptoPrice(parsedTp)}")
          }
        }
      },
      confirmButton = {
        Button(
          onClick = {
            showConfirmDialog = false
            onPlaceOrder(
              selectedSymbol,
              side,
              orderType,
              parsedNotional,
              limitPriceInput.toDoubleOrNull() ?: livePrice,
              stopPriceInput.toDoubleOrNull() ?: 0.0,
              parsedSl,
              parsedTp,
              effectiveLev,
              marginType,
              reduceOnly
            )
          },
          colors = ButtonDefaults.buttonColors(containerColor = if (side == "BUY") ProfitEmerald else LossCrimson)
        ) { Text("Confirm $sideTitle") }
      },
      dismissButton = {
        TextButton(onClick = { showConfirmDialog = false }) { Text("Cancel") }
      }
    )
  }
}
