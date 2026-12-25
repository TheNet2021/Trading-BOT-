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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import com.example.data.model.OpenOrder
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.BinanceFuturesAccountResponse
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceOpenOrderDto
import com.example.domain.AppStrings
import com.example.domain.formatCryptoPrice
import com.example.ui.components.AnimatedNumberText
import com.example.ui.components.EmeraldHeroCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GradientButton
import com.example.ui.components.LtrContent
import com.example.ui.components.Sparkline
import com.example.ui.components.StatusChip
import com.example.ui.components.ltrIsolate
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PriceFlashText
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.GoldGradient
import com.example.ui.theme.InkGreen
import com.example.ui.theme.OnGold
import com.example.ui.theme.OnHeroGold
import com.example.ui.theme.OnHeroMuted
import com.example.ui.theme.OnHeroText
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
  realBinanceEquityUsdt: Double,
  currencyDisplay: String,
  isBusy: Boolean,
  strings: AppStrings,
  futuresAccount: BinanceFuturesAccountResponse? = null,
  openOrders: List<OpenOrder> = emptyList(),
  liveOpenOrders: List<BinanceOpenOrderDto> = emptyList(),
  onSyncBalances: () -> Unit,
  onOpenBinanceSetup: () -> Unit,
  onOpenTradeTerminal: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenPerformance: () -> Unit = {},
  onClosePosition: (SpotPosition) -> Unit,
  onCloseLiveFuturesPosition: (BinanceFuturesPositionDto) -> Unit = {},
  onRefreshLiveOpenOrders: (String?) -> Unit = {},
  onUpdateProtection: (
    symbol: String,
    positionSide: String,
    isPaper: Boolean,
    positionId: String,
    stopLoss: Double?,
    takeProfit: Double?
  ) -> Unit = { _, _, _, _, _, _ -> },
  onCancelPaperOrder: (String) -> Unit = {},
  onCancelLiveOrder: (String, String) -> Unit = { _, _ -> },
  onOpenCoinChart: (String) -> Unit = {},
  onOpenTradeSymbol: (String) -> Unit = {}
) {
  var viewTab by remember { mutableStateOf("OVERVIEW") }
  var inspectTarget by remember { mutableStateOf<PortfolioInspectionTarget?>(null) }
  val openPos = remember(positions) { positions.filter { it.status == "OPEN" } }
  val pendingPaperOrders = remember(openOrders) { openOrders.filter { it.status == "OPEN" } }
  val liveFutPos = remember(futuresAccount) {
    futuresAccount?.positions?.filter { kotlin.math.abs(it.positionAmt) > 0.0 } ?: emptyList()
  }
  val tickerMap = remember(tickers) { tickers.associateBy { it.symbol.uppercase() } }
  val paperUnrealizedPnl = remember(openPos) { openPos.sumOf { it.unrealizedPnlUsdt } }
  val liveFuturesUnrealized = futuresAccount?.totalUnrealizedProfit ?: 0.0
  val unrealizedPnl = if (binanceStatus.connected && liveFutPos.isNotEmpty()) liveFuturesUnrealized else paperUnrealizedPnl
  val realizedPnl = engineState.totalRealizedPnlUsdt

  val totalValue = remember(binanceStatus.connected, realBinanceEquityUsdt, tradingConfig.allocatedCapitalUsdt, unrealizedPnl) {
    if (binanceStatus.connected && realBinanceEquityUsdt > 0.0) realBinanceEquityUsdt
    else tradingConfig.allocatedCapitalUsdt + unrealizedPnl
  }

  val palette = remember {
    listOf(ElectricPurple, ElectricBlue, ProfitEmerald, CyanGlow, WarningAmber, InstitutionalIndigo, SoftVioletGlow)
  }

  // Strictly real allocation slices derived from linked USD-M Futures balances or active Paper Futures positions + free margin
  val slices = remember(binanceStatus.connected, binanceBalances, futuresAccount, openPos, tradingConfig.allocatedCapitalUsdt, engineState.allocatedUsedUsdt, tickerMap) {
    val list = mutableListOf<AllocationSlice>()
    val futuresAssets = futuresAccount?.assets?.filter { it.walletBalance > 0.0 || it.marginBalance > 0.0 } ?: emptyList()
    if (binanceStatus.connected && (futuresAssets.isNotEmpty() || binanceBalances.isNotEmpty())) {
      if (futuresAssets.isNotEmpty()) {
        futuresAssets.forEachIndexed { idx, a ->
          val upper = a.asset.uppercase()
          val qty = a.marginBalance.takeIf { it > 0.0 } ?: a.walletBalance
          val px = if (upper in listOf("USDT", "USDC", "FDUSD", "BUSD", "BFUSD")) 1.0 else tickerMap["${upper}USDT"]?.lastPrice ?: 1.0
          val valUsdt = qty * px
          if (valUsdt >= 0.01 || qty > 0.0) {
            list.add(AllocationSlice(upper, valUsdt, qty, 0.0, px, a.unrealizedProfit, palette[idx % palette.size]))
          }
        }
      } else {
        binanceBalances.forEachIndexed { idx, b ->
          val qty = b.free + b.locked
          if (qty > 0.0) {
            val upper = b.asset.uppercase()
            val px = if (upper in listOf("USDT", "USDC", "FDUSD", "BUSD", "BFUSD")) 1.0 else tickerMap["${upper}USDT"]?.lastPrice ?: 0.0
            val valUsdt = qty * px
            if (valUsdt >= 0.01 || qty > 0.0) {
              list.add(AllocationSlice(upper, valUsdt, qty, 0.0, px, 0.0, palette[idx % palette.size]))
            }
          }
        }
      }
    } else {
      val freeUsdt = (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)
      if (freeUsdt > 0.0) {
        list.add(AllocationSlice("USDT (Free Margin)", freeUsdt, freeUsdt, 1.0, 1.0, 0.0, ElectricBlue))
      }
      openPos.forEachIndexed { idx, p ->
        val valUsdt = (p.effectiveMarginUsdt() + p.unrealizedPnlUsdt).coerceAtLeast(0.0)
        list.add(AllocationSlice("${p.symbol} (${p.positionSide} ${p.leverage}x)", valUsdt, p.quantity, p.entryPrice, p.currentPrice, p.unrealizedPnlUsdt, palette[(idx + 1) % palette.size]))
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
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(strings.screenPortfolio, style = MaterialTheme.typography.headlineMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
          Text(
            text = if (binanceStatus.connected) strings.syncedEquityLabel else strings.portfolioLedgerLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          TextButton(
            onClick = onOpenPerformance,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("portfolio_performance_btn")
          ) {
            Icon(Icons.Default.Analytics, contentDescription = strings.screenAiPerformance, tint = ProfitEmerald, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.statsLabel, color = ProfitEmerald, fontWeight = FontWeight.Bold, maxLines = 1)
          }
          TextButton(
            onClick = onOpenHistory,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("portfolio_history_btn")
          ) {
            Icon(Icons.Default.History, contentDescription = strings.historyLabel, tint = ElectricBlue, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.historyLabel, color = ElectricBlue, fontWeight = FontWeight.Bold, maxLines = 1)
          }
        }
      }
    }

    item {
      EmeraldHeroCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("${strings.totalPortfolioValueLabel} (${ltrIsolate(currencyDisplay)})", style = MaterialTheme.typography.bodyMedium, color = OnHeroMuted, maxLines = 2)
            AnimatedNumberText(
              value = totalValue,
              format = { v -> "$" + "%,.2f".format(v) },
              color = OnHeroText,
              style = MaterialTheme.typography.displaySmall
            )
          }
          StatusChip(
            text = ltrIsolate(if (binanceStatus.connected) binanceStatus.environment else tradingConfig.tradingMode),
            color = OnHeroGold
          )
        }
        if (realizedCurve.size >= 3) {
          Sparkline(points = realizedCurve, lineColor = OnHeroGold, height = 42.dp)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Column(modifier = Modifier.weight(1f)) {
            Text(strings.unrealizedPnlLabel, style = MaterialTheme.typography.labelSmall, color = OnHeroMuted, maxLines = 2)
            Text(
              text = "${if (unrealizedPnl >= 0) "+" else ""}${"%.2f".format(unrealizedPnl)} USDT",
              style = MaterialTheme.typography.titleMedium,
              color = if (unrealizedPnl >= 0) OnHeroGold else androidx.compose.ui.graphics.Color(0xFFFFB3BC),
              maxLines = 1
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(strings.realizedPnlLabel, style = MaterialTheme.typography.labelSmall, color = OnHeroMuted, maxLines = 2)
            Text(
              text = "${if (realizedPnl >= 0) "+" else ""}${"%.2f".format(realizedPnl)} USDT",
              style = MaterialTheme.typography.titleMedium,
              color = if (realizedPnl >= 0) OnHeroGold else androidx.compose.ui.graphics.Color(0xFFFFB3BC),
              maxLines = 1
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(strings.freeUsdtLabel, style = MaterialTheme.typography.labelSmall, color = OnHeroMuted, maxLines = 2)
            Text(
              text = "$${"%,.2f".format(if (binanceStatus.connected) realBinanceFreeUsdt else (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0))}",
              style = MaterialTheme.typography.titleMedium,
              color = OnHeroText,
              maxLines = 1
            )
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (binanceStatus.connected) {
            GradientButton(
              text = strings.syncBinanceLabel,
              onClick = onSyncBalances,
              enabled = !isBusy,
              modifier = Modifier.weight(1f).testTag("portfolio_sync_binance_btn"),
              leadingIcon = Icons.Default.Sync,
              gradient = GoldGradient,
              contentColor = OnGold
            )
          } else {
            GradientButton(
              text = strings.linkBinanceLabel,
              onClick = onOpenBinanceSetup,
              modifier = Modifier.weight(1f).testTag("portfolio_link_binance_btn"),
              leadingIcon = Icons.Default.Hub,
              gradient = GoldGradient,
              contentColor = OnGold
            )
          }
          GradientButton(
            text = strings.tradeFuturesLabel,
            onClick = onOpenTradeTerminal,
            modifier = Modifier.weight(1f).testTag("portfolio_trade_btn"),
            leadingIcon = Icons.Default.AccountBalanceWallet,
            gradient = androidx.compose.ui.graphics.Brush.linearGradient(
              listOf(
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f),
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f)
              )
            ),
            contentColor = OnHeroText
          )
        }
      }
    }

    item {
      SegmentedTabRow(
        options = listOf("OVERVIEW" to strings.allocationTab, "POSITIONS" to "${strings.positionsTab} (${openPos.size + liveFutPos.size})", "PNL" to strings.performanceTab),
        selectedKey = viewTab,
        onSelect = { viewTab = it }
      )
    }

    when (viewTab) {
      "OVERVIEW" -> {
        item {
          TerminalCard {
            SectionHeaderRow(strings.marginDistributionTitle, subtitle = if (slices.isEmpty()) strings.zeroMarginLabel else "${slices.size} ${strings.activeMarginAssetsLabel}")
            if (slices.isEmpty() || slices.sumOf { it.usdtValue } <= 0.0) {
              Text(
                strings.noMarginYetLabel,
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
                    Text(strings.assetsWord, style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1)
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
                        Text(s.asset, style = MaterialTheme.typography.labelMedium, color = TextPrimary, maxLines = 1, modifier = Modifier.weight(1f))
                      }
                      LtrContent { Text("${"%.1f".format(pct)}%", style = MaterialTheme.typography.labelMedium, color = TextSecondary, maxLines = 1, softWrap = false) }
                    }
                  }
                }
              }
              Spacer(Modifier.height(4.dp))
              slices.forEach { s ->
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(ObsidianSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text(s.asset, style = MaterialTheme.typography.titleMedium, color = TextPrimary, maxLines = 2)
                    Text("${strings.qtyLabel} ${ltrIsolate("%.5f".format(s.quantity))} • ${strings.pxLabel} ${ltrIsolate(formatCryptoPrice(s.currentPrice))}", style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1)
                  }
                  Column(horizontalAlignment = Alignment.End) {
                    LtrContent {
                      Text("$" + "%,.2f".format(s.usdtValue), style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    }
                    if (s.avgBuyPrice > 0.0) {
                      Text("${strings.avgLabel} ${ltrIsolate(formatCryptoPrice(s.avgBuyPrice))}", style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1)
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
              SectionHeaderRow(strings.futuresWalletTitle, subtitle = futuresAccount.environment.ifBlank { binanceStatus.environment })
              MetricKeyValueRow(strings.marginBalanceLabel, "$${"%,.4f".format(futuresAccount.totalMarginBalance)} USDT", ElectricPurple)
              MetricKeyValueRow(strings.walletBalanceLabel, "$${"%,.4f".format(futuresAccount.totalWalletBalance)} USDT", ElectricBlue)
              MetricKeyValueRow(strings.availableMarginLabel, "$${"%,.4f".format(futuresAccount.availableBalance)} USDT", ProfitEmerald)
              MetricKeyValueRow(
                strings.futuresUnrealizedLabel,
                "${if (futuresAccount.totalUnrealizedProfit >= 0) "+" else ""}${"%.4f".format(futuresAccount.totalUnrealizedProfit)} USDT",
                if (futuresAccount.totalUnrealizedProfit >= 0) ProfitEmerald else LossCrimson
              )
            }
          }
        }
      }

      "POSITIONS" -> {
        if (openPos.isEmpty() && liveFutPos.isEmpty() && liveOpenOrders.isEmpty() && pendingPaperOrders.isEmpty()) {
          item {
            EmptyStatePanel(
              title = strings.noOpenFuturesTitle,
              subtitle = strings.noOpenFuturesSub,
              actionLabel = strings.openFuturesTerminalLabel,
              onAction = onOpenTradeTerminal
            )
          }
        } else {
          items(liveFutPos, key = { "live_${it.symbol}_${it.positionSide}" }) { fp ->
            val pnlPos = fp.unrealizedProfit >= 0
            val slOrder = remember(liveOpenOrders, fp.symbol) { PortfolioOrderMatcher.findSlOrder(fp.symbol, liveOpenOrders) }
            val tpOrder = remember(liveOpenOrders, fp.symbol) { PortfolioOrderMatcher.findTpOrder(fp.symbol, liveOpenOrders) }
            val slTxt = slOrder?.stopPrice?.takeIf { it > 0.0 }?.let { formatCryptoPrice(it) } ?: strings.notSetLabel
            val tpTxt = tpOrder?.stopPrice?.takeIf { it > 0.0 }?.let { formatCryptoPrice(it) } ?: strings.notSetLabel
            val hasFullProtection = slOrder != null && tpOrder != null
            TerminalCard(
              borderColor = if (pnlPos) ProfitEmerald.copy(alpha = 0.45f) else LossCrimson.copy(alpha = 0.45f),
              modifier = Modifier.testTag("portfolio_live_pos_card_${fp.symbol}"),
              onClick = {
                onRefreshLiveOpenOrders(fp.symbol)
                inspectTarget = PortfolioInspectionTarget.LivePosition(fp)
              }
            ) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                  Text("${fp.symbol} (${fp.positionSide} ${fp.leverage}x)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  Text("${strings.amtLabel} ${ltrIsolate("%.4f".format(fp.positionAmt))} • ${ltrIsolate(fp.marginType)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  StatusPill(
                    text = "${if (pnlPos) "+" else ""}${"%.2f".format(fp.unrealizedProfit)} USDT",
                    color = if (pnlPos) ProfitEmerald else LossCrimson
                  )
                  Text(
                    "ROE ${if (fp.roePct >= 0) "+" else ""}${"%.2f".format(fp.roePct)}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (fp.roePct >= 0) ProfitEmerald else LossCrimson,
                    fontWeight = FontWeight.SemiBold
                  )
                }
              }
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${strings.entryLabel}: ${ltrIsolate(formatCryptoPrice(fp.entryPrice))}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary, maxLines = 1, modifier = Modifier.weight(1f))
                PriceFlashText(fp.markPrice, "${strings.markLabel}: ${formatCryptoPrice(fp.markPrice)}", style = MaterialTheme.typography.bodyMedium)
              }
              MetricKeyValueRow(
                strings.slTpProtectionLabel,
                "$slTxt / $tpTxt",
                if (hasFullProtection) ProfitEmerald else WarningAmber
              )
              if (fp.liquidationPrice > 0.0) {
                MetricKeyValueRow(strings.liquidationLabel, formatCryptoPrice(fp.liquidationPrice), LossCrimson)
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                StatusPill(
                  text = when {
                    hasFullProtection -> strings.slTpActiveLabel
                    slOrder == null && tpOrder == null -> strings.noProtectionWarningLabel
                    else -> strings.manageSlTpLabel
                  },
                  color = when {
                    hasFullProtection -> ProfitEmerald
                    slOrder == null && tpOrder == null -> LossCrimson
                    else -> ElectricBlue
                  }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Text(
                    text = strings.orderDetailsLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricBlue,
                    fontWeight = FontWeight.SemiBold
                  )
                  Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "${strings.inspectOrderLabel} ${fp.symbol}",
                    tint = ElectricBlue,
                    modifier = Modifier.size(18.dp)
                  )
                }
              }
              PremiumOutlinedButton(
                text = strings.closeFuturesMarketLabel,
                onClick = { onCloseLiveFuturesPosition(fp) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("close_live_futures_${fp.symbol}"),
                leadingIcon = Icons.Default.Close,
                accentColor = WarningAmber
              )
            }
          }
          items(openPos, key = { it.id }) { pos ->
            val pnlPos = pos.unrealizedPnlUsdt >= 0
            val margin = pos.effectiveMarginUsdt().coerceAtLeast(0.01)
            val roePct = (pos.unrealizedPnlUsdt / margin) * 100.0
            TerminalCard(
              borderColor = if (pnlPos) ProfitEmerald.copy(alpha = 0.45f) else LossCrimson.copy(alpha = 0.45f),
              modifier = Modifier.testTag("portfolio_paper_pos_card_${pos.symbol}"),
              onClick = { inspectTarget = PortfolioInspectionTarget.PaperPosition(pos) }
            ) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                  val badge = "FUT ${pos.positionSide} ${pos.leverage}x"
                  Text("${pos.symbol} ($badge • ${pos.mode})", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  Text(
                    "${strings.qtyLabel} ${ltrIsolate("%.5f".format(pos.quantity))} • ${strings.marginBalanceLabel} ${ltrIsolate("$" + "%.2f".format(pos.effectiveMarginUsdt()))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                  )
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  StatusPill(
                    text = "${if (pnlPos) "+" else ""}${"%.2f".format(pos.unrealizedPnlUsdt)} USDT",
                    color = if (pnlPos) ProfitEmerald else LossCrimson
                  )
                  Text(
                    "ROE ${if (roePct >= 0) "+" else ""}${"%.1f".format(roePct)}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (roePct >= 0) ProfitEmerald else LossCrimson,
                    fontWeight = FontWeight.SemiBold
                  )
                }
              }
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${strings.entryLabel}: ${ltrIsolate(formatCryptoPrice(pos.entryPrice))}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary, maxLines = 1, modifier = Modifier.weight(1f))
                PriceFlashText(pos.currentPrice, "${strings.markLabel}: ${formatCryptoPrice(pos.currentPrice)}", style = MaterialTheme.typography.bodyMedium)
              }
              MetricKeyValueRow(strings.slTpLabel, "${formatCryptoPrice(pos.stopLoss)} / ${formatCryptoPrice(pos.takeProfit)}", ElectricBlue)
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                StatusPill(
                  text = if (pos.stopLoss > 0.0 && pos.takeProfit > 0.0) strings.slTpActiveLabel else strings.editSlTpLabel,
                  color = if (pos.stopLoss > 0.0 && pos.takeProfit > 0.0) ProfitEmerald else ElectricBlue
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Text(
                    text = strings.orderDetailsLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricBlue,
                    fontWeight = FontWeight.SemiBold
                  )
                  Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "${strings.inspectOrderLabel} ${pos.symbol}",
                    tint = ElectricBlue,
                    modifier = Modifier.size(18.dp)
                  )
                }
              }
              if (pos.mode == "PAPER") {
                PremiumOutlinedButton(
                  text = strings.closePositionMarketLabel,
                  onClick = { onClosePosition(pos) },
                  enabled = !isBusy,
                  modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("close_pos_${pos.symbol}"),
                  leadingIcon = Icons.Default.Close,
                  accentColor = WarningAmber
                )
              }
            }
          }
          if (liveOpenOrders.isNotEmpty() || pendingPaperOrders.isNotEmpty()) {
            item(key = "open_orders_header") {
              SectionHeaderRow(
                title = "${strings.openProtectiveOrdersTitle} (${liveOpenOrders.size + pendingPaperOrders.size})",
                subtitle = strings.tapOrderHint
              )
            }
            items(liveOpenOrders, key = { "live_ord_${it.symbol}_${it.orderId}" }) { ord ->
              val triggerPx = ord.stopPrice.takeIf { it > 0.0 } ?: ord.price
              TerminalCard(
                borderColor = ElectricBlue.copy(alpha = 0.35f),
                modifier = Modifier.testTag("portfolio_live_ord_card_${ord.orderId}"),
                onClick = { inspectTarget = PortfolioInspectionTarget.LiveOrder(ord) }
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text("${ord.symbol} • ${ord.type}", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text(
                      "${ltrIsolate(ord.side)} • ${strings.pxLabel} ${if (triggerPx > 0.0) ltrIsolate(formatCryptoPrice(triggerPx)) else strings.marketWordLabel} • ID #${ord.orderId}",
                      style = MaterialTheme.typography.labelSmall,
                      color = TextMuted
                    )
                  }
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusChip(text = ord.status.ifBlank { strings.newWordLabel }, color = ElectricBlue)
                    Icon(
                      imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                      contentDescription = "${strings.inspectOrderLabel} #${ord.orderId}",
                      tint = ElectricBlue,
                      modifier = Modifier.size(18.dp)
                    )
                  }
                }
              }
            }
            items(pendingPaperOrders, key = { "paper_ord_${it.id}" }) { ord ->
              val px = ord.stopPrice.takeIf { it > 0.0 } ?: ord.limitPrice
              TerminalCard(
                borderColor = ElectricPurple.copy(alpha = 0.35f),
                modifier = Modifier.testTag("portfolio_paper_ord_card_${ord.id}"),
                onClick = { inspectTarget = PortfolioInspectionTarget.PaperOrder(ord) }
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text("${ord.symbol} • ${ord.orderType} (${ord.mode})", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text(
                      "${ltrIsolate(ord.side)} ${ltrIsolate(ord.positionSide)} • ${strings.pxLabel} ${ltrIsolate(formatCryptoPrice(px))} • ${strings.qtyLabel} ${ltrIsolate("%.4f".format(ord.quantity))}",
                      style = MaterialTheme.typography.labelSmall,
                      color = TextMuted
                    )
                  }
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(text = ord.status, color = ElectricPurple)
                    Icon(
                      imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                      contentDescription = strings.inspectOrderLabel,
                      tint = ElectricPurple,
                      modifier = Modifier.size(18.dp)
                    )
                  }
                }
              }
            }
          }
        }
      }

      else -> {
        item {
          TerminalCard {
            SectionHeaderRow(strings.equityCurveTitle, subtitle = strings.equityCurveSub)
            if (realizedCurve.size < 2) {
              Text(
                strings.needClosedTradeLabel,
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
              MetricKeyValueRow(strings.totalClosedExitsLabel, "${realizedCurve.size - 1}", ElectricBlue)
              MetricKeyValueRow(strings.netRealizedPnlLabel, "${if (latest >= 0) "+" else ""}${"%.2f".format(latest)} USDT", lineColor)
            }
            Spacer(Modifier.height(6.dp))
            PremiumOutlinedButton(
              text = strings.openPerformanceCenterLabel,
              onClick = onOpenPerformance,
              modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("portfolio_tab_open_performance_btn"),
              leadingIcon = Icons.Default.Analytics,
              accentColor = ProfitEmerald
            )
          }
        }
      }
    }
  }

  inspectTarget?.let { target ->
    PortfolioPositionDetailSheet(
      target = target,
      environmentLabel = if (binanceStatus.connected) binanceStatus.environment else tradingConfig.tradingMode,
      trades = trades,
      liveOpenOrders = liveOpenOrders,
      isBusy = isBusy,
      onDismiss = { inspectTarget = null },
      onRefreshLiveOpenOrders = onRefreshLiveOpenOrders,
      onUpdateProtection = onUpdateProtection,
      onCloseLiveFuturesPosition = onCloseLiveFuturesPosition,
      onClosePaperPosition = onClosePosition,
      onCancelLiveOrder = onCancelLiveOrder,
      onCancelPaperOrder = onCancelPaperOrder,
      onOpenCoinChart = onOpenCoinChart,
      onOpenTradeSymbol = onOpenTradeSymbol
    )
  }
}
