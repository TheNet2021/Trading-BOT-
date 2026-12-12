package com.example.ui.screens.portfolio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTickerEntity
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.BinanceFuturesAccountResponse
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.domain.AppStrings
import com.example.domain.formatCryptoPrice
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PriceFlashText
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.InstitutionalIndigo
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftVioletGlow
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

private data class AllocationSlice(
  val asset: String,
  val usdtValue: Double,
  val quantity: Double,
  val avgBuyPrice: Double,
  val currentPrice: Double,
  val unrealizedPnlUsdt: Double,
  val color: Color
)

@Composable
fun PortfolioAssetScreen(
  tradingConfig: TradingConfig,
  engineState: EngineState,
  binanceStatus: BinanceStatus,
  binanceBalances: List<BinanceBalanceDto>,
  positions: List<SpotPosition>,
  trades: List<TradeRecord>,
  tickers: List<CachedTickerEntity>,
  realBinanceFreeUsdt: Double,
  realBinanceTotalSpotUsdt: Double,
  currencyDisplay: String,
  isBusy: Boolean,
  strings: AppStrings,
  futuresAccount: BinanceFuturesAccountResponse? = null,
  onSyncBalances: () -> Unit,
  onOpenBinanceSetup: () -> Unit,
  onOpenTradeTerminal: () -> Unit,
  onOpenHistory: () -> Unit,
  onClosePosition: (SpotPosition) -> Unit,
  onCloseLiveFuturesPosition: (BinanceFuturesPositionDto) -> Unit = {}
) {
  var viewTab by remember { mutableStateOf("OVERVIEW") }
  val openPos = remember(positions) { positions.filter { it.status == "OPEN" } }
  val tickerMap = remember(tickers) { tickers.associateBy { it.symbol.uppercase() } }
  val unrealizedPnl = remember(openPos) { openPos.sumOf { it.unrealizedPnlUsdt } }
  val realizedPnl = engineState.totalRealizedPnlUsdt

  val totalValue = remember(binanceStatus.connected, realBinanceTotalSpotUsdt, tradingConfig.allocatedCapitalUsdt, unrealizedPnl) {
    if (binanceStatus.connected && realBinanceTotalSpotUsdt > 0.0) realBinanceTotalSpotUsdt
    else tradingConfig.allocatedCapitalUsdt + unrealizedPnl
  }

  val palette = remember {
    listOf(ElectricPurple, ElectricBlue, ProfitEmerald, CyanGlow, WarningAmber, InstitutionalIndigo, SoftVioletGlow)
  }

  // Strictly real allocation slices derived from Binance linked Spot balances or active Paper positions + free USDT
  val slices = remember(binanceStatus.connected, binanceBalances, openPos, tradingConfig.allocatedCapitalUsdt, engineState.allocatedUsedUsdt, tickerMap) {
    val list = mutableListOf<AllocationSlice>()
    if (binanceStatus.connected && binanceBalances.isNotEmpty()) {
      binanceBalances.forEachIndexed { idx, b ->
        val qty = b.free + b.locked
        if (qty > 0.0) {
          val upper = b.asset.uppercase()
          val px = if (upper in listOf("USDT", "USDC", "FDUSD", "BUSD")) 1.0 else tickerMap["${upper}USDT"]?.lastPrice ?: 0.0
          val valUsdt = qty * px
          if (valUsdt >= 0.01 || qty > 0.0) {
            list.add(AllocationSlice(upper, valUsdt, qty, 0.0, px, 0.0, palette[idx % palette.size]))
          }
        }
      }
    } else {
      val freeUsdt = (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)
      if (freeUsdt > 0.0) {
        list.add(AllocationSlice("USDT (Free)", freeUsdt, freeUsdt, 1.0, 1.0, 0.0, ElectricBlue))
      }
      openPos.forEachIndexed { idx, p ->
        val valUsdt = (p.quantity * p.currentPrice).coerceAtLeast(p.notionalUsdt)
        list.add(AllocationSlice(p.symbol, valUsdt, p.quantity, p.entryPrice, p.currentPrice, p.unrealizedPnlUsdt, palette[(idx + 1) % palette.size]))
      }
    }
    list.sortedByDescending { it.usdtValue }
  }

  // Strictly real cumulative realized equity curve from closed trades
  val realizedCurve = remember(trades) {
    val sorted = trades
      .filter { it.side.equals("SELL", ignoreCase = true) || it.realizedPnlUsdt != 0.0 }
      .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
    if (sorted.isEmpty()) emptyList()
    else {
      var acc = 0.0
      buildList {
        add(0.0)
        sorted.forEach { t ->
          acc += t.realizedPnlUsdt
          add(acc)
        }
      }
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column {
          Text(strings.screenPortfolio, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
          Text(
            text = if (binanceStatus.connected) "Synced Binance Spot & Futures Equity" else "Spot & Futures Portfolio & Realized Ledger",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
        }
        TextButton(onClick = onOpenHistory, modifier = Modifier.testTag("portfolio_history_btn")) {
          Icon(Icons.Default.History, contentDescription = "History", tint = ElectricBlue, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text("History", color = ElectricBlue)
        }
      }
    }

    item {
      GlowHeroCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text("Total Portfolio Value ($currencyDisplay)", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Text("$${"%,.2f".format(totalValue)}", style = MaterialTheme.typography.displaySmall, color = TextPrimary)
          }
          StatusPill(
            text = if (binanceStatus.connected) binanceStatus.environment else tradingConfig.tradingMode,
            color = if (binanceStatus.connected) ProfitEmerald else ElectricBlue
          )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Unrealized PnL", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = "${if (unrealizedPnl >= 0) "+" else ""}${"%.2f".format(unrealizedPnl)} USDT",
              style = MaterialTheme.typography.titleMedium,
              color = if (unrealizedPnl >= 0) ProfitEmerald else LossCrimson
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text("Realized PnL", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = "${if (realizedPnl >= 0) "+" else ""}${"%.2f".format(realizedPnl)} USDT",
              style = MaterialTheme.typography.titleMedium,
              color = if (realizedPnl >= 0) ProfitEmerald else LossCrimson
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text("Free USDT", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = "$${"%,.2f".format(if (binanceStatus.connected) realBinanceFreeUsdt else (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0))}",
              style = MaterialTheme.typography.titleMedium,
              color = ElectricBlue
            )
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (binanceStatus.connected) {
            Button(
              onClick = onSyncBalances,
              enabled = !isBusy,
              modifier = Modifier.weight(1f).height(48.dp).testTag("portfolio_sync_binance_btn"),
              colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
              shape = RoundedCornerShape(12.dp)
            ) {
              Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Sync Binance", fontWeight = FontWeight.Bold)
            }
          } else {
            OutlinedButton(
              onClick = onOpenBinanceSetup,
              modifier = Modifier.weight(1f).height(48.dp).testTag("portfolio_link_binance_btn"),
              shape = RoundedCornerShape(12.dp)
            ) {
              Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Link Binance")
            }
          }
          Button(
            onClick = onOpenTradeTerminal,
            modifier = Modifier.weight(1f).height(48.dp).testTag("portfolio_trade_btn"),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
            shape = RoundedCornerShape(12.dp)
          ) {
            Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Trade Spot", fontWeight = FontWeight.Bold)
          }
        }
      }
    }

    item {
      SegmentedTabRow(
        options = listOf("OVERVIEW" to "Allocation", "POSITIONS" to "Holdings (${openPos.size})", "PNL" to "Performance"),
        selectedKey = viewTab,
        onSelect = { viewTab = it }
      )
    }

    when (viewTab) {
      "OVERVIEW" -> {
        item {
          TerminalCard {
            SectionHeaderRow("Asset Distribution", subtitle = if (slices.isEmpty()) "Zero balance" else "${slices.size} active holdings")
            if (slices.isEmpty() || slices.sumOf { it.usdtValue } <= 0.0) {
              Text(
                "No allocated capital or Spot holdings yet ($0.00). Link Binance Spot or allocate Paper USDT in Capital Management to visualize distribution.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
              )
            } else {
              val sumVal = slices.sumOf { it.usdtValue }.coerceAtLeast(1e-9)
              Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
              ) {
                Box(modifier = Modifier.size(136.dp), contentAlignment = Alignment.Center) {
                  Canvas(modifier = Modifier.fillMaxSize()) {
                    var startAngle = -90f
                    val stroke = 26f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val topLeft = Offset(stroke / 2f, stroke / 2f)
                    slices.forEach { slice ->
                      val sweep = ((slice.usdtValue / sumVal) * 360.0).toFloat().coerceAtLeast(2f)
                      drawArc(
                        color = slice.color,
                        startAngle = startAngle,
                        sweepAngle = sweep - 1.5f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Butt)
                      )
                      startAngle += sweep
                    }
                  }
                  Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${slices.size}", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                    Text("Assets", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                  }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  slices.take(6).forEach { s ->
                    val pct = (s.usdtValue / sumVal) * 100.0
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween,
                      verticalAlignment = Alignment.CenterVertically
                    ) {
                      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(s.color))
                        Text(s.asset, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                      }
                      Text("${"%.1f".format(pct)}%", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    }
                  }
                }
              }
              Spacer(Modifier.height(4.dp))
              slices.forEach { s ->
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column {
                    Text(s.asset, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Text("Qty ${"%.5f".format(s.quantity)} • Px ${formatCryptoPrice(s.currentPrice)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                  }
                  Column(horizontalAlignment = Alignment.End) {
                    Text("$${"%,.2f".format(s.usdtValue)}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    if (s.avgBuyPrice > 0.0 && s.asset != "USDT (Free)") {
                      Text("Avg ${formatCryptoPrice(s.avgBuyPrice)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                  }
                }
              }
            }
          }
        }
        if (binanceStatus.connected && futuresAccount != null) {
          item {
            TerminalCard(borderColor = ElectricPurple.copy(alpha = 0.45f)) {
              SectionHeaderRow("Binance USD-M Futures Wallet", subtitle = futuresAccount.environment.ifBlank { binanceStatus.environment })
              MetricKeyValueRow("Wallet Balance", "$${"%,.2f".format(futuresAccount.totalWalletBalance)} USDT", ElectricBlue)
              MetricKeyValueRow("Available Margin", "$${"%,.2f".format(futuresAccount.availableBalance)} USDT", ProfitEmerald)
              MetricKeyValueRow(
                "Futures Unrealized PnL",
                "${if (futuresAccount.totalUnrealizedProfit >= 0) "+" else ""}${"%.2f".format(futuresAccount.totalUnrealizedProfit)} USDT",
                if (futuresAccount.totalUnrealizedProfit >= 0) ProfitEmerald else LossCrimson
              )
            }
          }
        }
      }

      "POSITIONS" -> {
        val liveFutPos = futuresAccount?.positions?.filter { kotlin.math.abs(it.positionAmt) > 0.0 } ?: emptyList()
        if (openPos.isEmpty() && liveFutPos.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Open Holdings",
              subtitle = "Execute a Spot or Futures order in Trade Terminal or start the Autonomous AI Agent.",
              actionLabel = "Open Trade Terminal",
              onAction = onOpenTradeTerminal
            )
          }
        } else {
          items(liveFutPos, key = { "live_${it.symbol}_${it.positionSide}" }) { fp ->
            val pnlPos = fp.unrealizedProfit >= 0
            TerminalCard(borderColor = if (pnlPos) ProfitEmerald.copy(alpha = 0.45f) else LossCrimson.copy(alpha = 0.45f)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                  Text("${fp.symbol} (FUT ${fp.positionSide} ${fp.leverage}x)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  Text("Amt ${"%.4f".format(fp.positionAmt)} • ${fp.marginType}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                StatusPill(
                  text = "${if (pnlPos) "+" else ""}${"%.2f".format(fp.unrealizedProfit)} USDT",
                  color = if (pnlPos) ProfitEmerald else LossCrimson
                )
              }
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Entry: ${formatCryptoPrice(fp.entryPrice)}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                PriceFlashText(fp.markPrice, "Mark: ${formatCryptoPrice(fp.markPrice)}", style = MaterialTheme.typography.bodyMedium)
              }
              OutlinedButton(
                onClick = { onCloseLiveFuturesPosition(fp) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("close_live_futures_${fp.symbol}"),
                shape = RoundedCornerShape(12.dp)
              ) {
                Icon(Icons.Default.Close, contentDescription = "Close Futures Position", tint = WarningAmber)
                Spacer(Modifier.width(6.dp))
                Text("Close Futures @ Market", color = WarningAmber, fontWeight = FontWeight.Bold)
              }
            }
          }
          items(openPos, key = { it.id }) { pos ->
            val pnlPos = pos.unrealizedPnlUsdt >= 0
            TerminalCard(borderColor = if (pnlPos) ProfitEmerald.copy(alpha = 0.45f) else LossCrimson.copy(alpha = 0.45f)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                  val badge = if (pos.marketCategory == "FUTURES") "FUT ${pos.positionSide} ${pos.leverage}x" else pos.mode
                  Text("${pos.symbol} ($badge)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  val sub = if (pos.marketCategory == "FUTURES") {
                    "Qty ${"%.5f".format(pos.quantity)} • Margin $${"%.2f".format(pos.effectiveMarginUsdt())}"
                  } else {
                    "Qty ${"%.5f".format(pos.quantity)} • Value $${"%.2f".format(pos.quantity * pos.currentPrice)}"
                  }
                  Text(sub, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                StatusPill(
                  text = "${if (pnlPos) "+" else ""}${"%.2f".format(pos.unrealizedPnlUsdt)} USDT",
                  color = if (pnlPos) ProfitEmerald else LossCrimson
                )
              }
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Entry: ${formatCryptoPrice(pos.entryPrice)}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                PriceFlashText(pos.currentPrice, "Mark: ${formatCryptoPrice(pos.currentPrice)}", style = MaterialTheme.typography.bodyMedium)
              }
              MetricKeyValueRow("Stop-Loss / Take-Profit", "${formatCryptoPrice(pos.stopLoss)} / ${formatCryptoPrice(pos.takeProfit)}", ElectricBlue)
              if (pos.mode == "PAPER") {
                OutlinedButton(
                  onClick = { onClosePosition(pos) },
                  enabled = !isBusy,
                  modifier = Modifier.fillMaxWidth().height(48.dp).testTag("close_pos_${pos.symbol}"),
                  shape = RoundedCornerShape(12.dp)
                ) {
                  Icon(Icons.Default.Close, contentDescription = "Close", tint = WarningAmber)
                  Spacer(Modifier.width(6.dp))
                  Text("Close Position @ Market", color = WarningAmber, fontWeight = FontWeight.Bold)
                }
              }
            }
          }
        }
      }

      else -> {
        item {
          TerminalCard {
            SectionHeaderRow("Cumulative Realized Equity Curve", subtitle = "Strictly computed from closed execution ledger")
            if (realizedCurve.size < 2) {
              Text(
                "Need at least 1 closed Spot exit trade to plot realized performance history.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
              )
            } else {
              val latest = realizedCurve.last()
              val lineColor = if (latest >= 0.0) ProfitEmerald else LossCrimson
              Canvas(modifier = Modifier.fillMaxWidth().height(170.dp).padding(vertical = 8.dp)) {
                val minV = realizedCurve.minOrNull() ?: 0.0
                val maxV = realizedCurve.maxOrNull() ?: 1.0
                val span = (maxV - minV).takeIf { it > 1e-9 } ?: 1.0
                val stepX = size.width / (realizedCurve.size - 1).coerceAtLeast(1)
                val path = Path()
                val fillPath = Path()
                realizedCurve.forEachIndexed { idx, v ->
                  val x = idx * stepX
                  val y = size.height - (((v - minV) / span) * (size.height - 20f)).toFloat() - 10f
                  if (idx == 0) {
                    path.moveTo(x, y)
                    fillPath.moveTo(x, size.height)
                    fillPath.lineTo(x, y)
                  } else {
                    path.lineTo(x, y)
                    fillPath.lineTo(x, y)
                  }
                }
                fillPath.lineTo(size.width, size.height)
                fillPath.close()
                drawPath(
                  path = fillPath,
                  brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.35f), Color.Transparent))
                )
                drawPath(path = path, color = lineColor, style = Stroke(width = 4f))
              }
              MetricKeyValueRow("Total Closed Exits", "${realizedCurve.size - 1}", ElectricBlue)
              MetricKeyValueRow("Net Realized PnL", "${if (latest >= 0) "+" else ""}${"%.2f".format(latest)} USDT", lineColor)
            }
          }
        }
      }
    }
  }
}
