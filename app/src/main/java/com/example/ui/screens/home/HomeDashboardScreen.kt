package com.example.ui.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTickerEntity
import com.example.data.local.DashboardWidgetIds
import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.OpenOrder
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.example.domain.AppStrings
import com.example.domain.formatCryptoPrice
import com.example.domain.formatSyncAgeLabel
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.LiveStreamPill
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PriceFlashText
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
import kotlinx.coroutines.delay

@Composable
fun HomeDashboardScreen(
  profile: UserProfile,
  tradingConfig: TradingConfig,
  aiConfig: AiConfig,
  engineState: EngineState,
  binanceStatus: BinanceStatus,
  positions: List<SpotPosition>,
  openOrders: List<OpenOrder>,
  trades: List<TradeRecord>,
  decisions: List<AiDecisionLog>,
  tickers: List<CachedTickerEntity>,
  realBinanceFreeUsdt: Double,
  realBinanceTotalSpotUsdt: Double,
  lastMarketSyncMs: Long,
  isWebSocketConnected: Boolean,
  currencyDisplay: String,
  widgetOrder: List<String>,
  hiddenWidgets: Set<String>,
  isBusy: Boolean,
  strings: AppStrings,
  onStartAi: () -> Unit,
  onStopAi: () -> Unit,
  onEmergencyStop: () -> Unit,
  onSelectMode: (String) -> Unit,
  onSelectMarketCategory: (String) -> Unit = {},
  onAnalyzeNow: () -> Unit,
  onSyncRealCapital: () -> Unit,
  onResetCapital: () -> Unit,
  onOpenCoinDetail: (String) -> Unit,
  onNavigateRoute: (String) -> Unit,
  onMoveWidget: (String, Boolean) -> Unit,
  onToggleWidget: (String) -> Unit
) {
  var perfPeriod by remember { mutableStateOf("DAILY") }
  var showCustomizeDialog by remember { mutableStateOf(false) }
  var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(Unit) {
    while (true) {
      nowMs = System.currentTimeMillis()
      delay(1000L)
    }
  }

  val openPos = remember(positions) { positions.filter { it.status == "OPEN" } }
  val pendingOrders = remember(openOrders) { openOrders.filter { it.status == "OPEN" } }
  val unrealizedPnl = remember(openPos) { openPos.sumOf { it.unrealizedPnlUsdt } }
  val totalBalanceUsdt = remember(binanceStatus.connected, realBinanceTotalSpotUsdt, tradingConfig.allocatedCapitalUsdt, unrealizedPnl) {
    if (binanceStatus.connected && realBinanceTotalSpotUsdt > 0.0) realBinanceTotalSpotUsdt
    else tradingConfig.allocatedCapitalUsdt + unrealizedPnl
  }
  val availableBalanceUsdt = remember(binanceStatus.connected, realBinanceFreeUsdt, tradingConfig.allocatedCapitalUsdt, engineState.allocatedUsedUsdt) {
    if (binanceStatus.connected) realBinanceFreeUsdt
    else (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)
  }

  val periodRealizedPnl = remember(trades, perfPeriod, nowMs) {
    val windowMs = when (perfPeriod) {
      "DAILY" -> 24L * 3600_000L
      "WEEKLY" -> 7L * 24L * 3600_000L
      else -> 30L * 24L * 3600_000L
    }
    trades.filter { tr ->
      val ts = tr.createdAt?.toDate()?.time ?: nowMs
      nowMs - ts <= windowMs
    }.sumOf { it.realizedPnlUsdt }
  }

  val visibleOrder = remember(widgetOrder, hiddenWidgets) {
    widgetOrder.filter { it !in hiddenWidgets }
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
          Text(
            text = "${profile.displayName.ifBlank { "Trader" }} • ${tradingConfig.tradingMode}",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary
          )
          Text(
            text = if (binanceStatus.connected) "Binance Spot & Futures Linked (${binanceStatus.environment})"
            else "Paper Simulation • Real Binance Market Feed",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
        }
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          LiveStreamPill(isWebSocketConnected, formatSyncAgeLabel(lastMarketSyncMs, nowMs))
          IconButton(
            onClick = { showCustomizeDialog = true },
            modifier = Modifier.testTag("customize_dashboard_button")
          ) {
            Icon(Icons.Default.DashboardCustomize, contentDescription = "Customize Dashboard", tint = ElectricBlue)
          }
        }
      }
    }

    items(visibleOrder, key = { it }) { widgetId ->
      when (widgetId) {
        DashboardWidgetIds.BALANCE -> {
          BalanceHeroWidget(
            totalBalance = totalBalanceUsdt,
            availableBalance = availableBalanceUsdt,
            unrealizedPnl = unrealizedPnl,
            periodKey = perfPeriod,
            periodRealizedPnl = periodRealizedPnl,
            currencyDisplay = currencyDisplay,
            binanceConnected = binanceStatus.connected,
            allocatedCapitalUsdt = tradingConfig.allocatedCapitalUsdt,
            onSelectPeriod = { perfPeriod = it },
            onSyncRealCapital = onSyncRealCapital,
            onResetCapital = onResetCapital,
            onOpenCapital = { onNavigateRoute("capital") }
          )
        }

        DashboardWidgetIds.ENGINE_STATUS -> {
          EngineControlWidget(
            engineState = engineState,
            tradingConfig = tradingConfig,
            aiConfig = aiConfig,
            profile = profile,
            isBusy = isBusy,
            strings = strings,
            onStartAi = onStartAi,
            onStopAi = onStopAi,
            onEmergencyStop = onEmergencyStop,
            onSelectMode = onSelectMode,
            onSelectMarketCategory = onSelectMarketCategory,
            onAnalyzeNow = onAnalyzeNow
          )
        }

        DashboardWidgetIds.QUICK_TOOLS -> {
          QuickToolsStrip(onNavigateRoute = onNavigateRoute)
        }

        DashboardWidgetIds.POSITIONS_ORDERS -> {
          PositionsAndOrdersWidget(
            openPositions = openPos,
            openOrders = pendingOrders,
            onOpenTrade = { onNavigateRoute("trade") },
            onOpenPortfolio = { onNavigateRoute("portfolio") }
          )
        }

        DashboardWidgetIds.MARKET_OVERVIEW -> {
          MarketOverviewWidget(
            tickers = tickers,
            watchlist = tradingConfig.watchlistPairs,
            onSelectCoin = onOpenCoinDetail,
            onViewAll = { onNavigateRoute("markets") }
          )
        }

        DashboardWidgetIds.AI_INSIGHTS -> {
          AiInsightsWidget(
            decisions = decisions,
            onOpenAiCenter = { onNavigateRoute("agent") }
          )
        }

        DashboardWidgetIds.RECENT_TRADES -> {
          RecentTransactionsWidget(
            trades = trades,
            onOpenHistory = { onNavigateRoute("history") }
          )
        }
      }
    }
  }

  if (showCustomizeDialog) {
    AlertDialog(
      onDismissRequest = { showCustomizeDialog = false },
      containerColor = DarkNavySurface,
      title = { Text("Customize Dashboard Widgets", color = TextPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Toggle visibility or reorder dashboard cards.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          widgetOrder.forEachIndexed { idx, id ->
            val visible = id !in hiddenWidgets
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(ObsidianSurface)
                .padding(horizontal = 10.dp, vertical = 6.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(widgetLabel(id), style = MaterialTheme.typography.bodyMedium, color = TextPrimary, modifier = Modifier.weight(1f))
              IconButton(onClick = { onMoveWidget(id, true) }, enabled = idx > 0, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.ArrowUpward, contentDescription = "Move Up", tint = if (idx > 0) ElectricBlue else TextMuted)
              }
              IconButton(onClick = { onMoveWidget(id, false) }, enabled = idx < widgetOrder.lastIndex, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.ArrowDownward, contentDescription = "Move Down", tint = if (idx < widgetOrder.lastIndex) ElectricBlue else TextMuted)
              }
              Switch(checked = visible, onCheckedChange = { onToggleWidget(id) })
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showCustomizeDialog = false }) {
          Text("Done", color = ElectricBlue)
        }
      }
    )
  }
}

private fun widgetLabel(id: String): String = when (id) {
  DashboardWidgetIds.BALANCE -> "Portfolio & PnL Summary"
  DashboardWidgetIds.ENGINE_STATUS -> "Autonomous AI Engine"
  DashboardWidgetIds.POSITIONS_ORDERS -> "Positions & Open Orders"
  DashboardWidgetIds.MARKET_OVERVIEW -> "Favorites & Market Overview"
  DashboardWidgetIds.AI_INSIGHTS -> "AI Market Insights"
  DashboardWidgetIds.QUICK_TOOLS -> "Quick Trading Shortcuts"
  DashboardWidgetIds.RECENT_TRADES -> "Recent Transactions"
  else -> id
}

@Composable
private fun BalanceHeroWidget(
  totalBalance: Double,
  availableBalance: Double,
  unrealizedPnl: Double,
  periodKey: String,
  periodRealizedPnl: Double,
  currencyDisplay: String,
  binanceConnected: Boolean,
  allocatedCapitalUsdt: Double,
  onSelectPeriod: (String) -> Unit,
  onSyncRealCapital: () -> Unit,
  onResetCapital: () -> Unit,
  onOpenCapital: () -> Unit
) {
  GlowHeroCard {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column {
        Text("Total Portfolio Balance ($currencyDisplay)", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Text(
          text = "$${"%,.2f".format(totalBalance)}",
          style = MaterialTheme.typography.displaySmall,
          color = TextPrimary
        )
      }
      StatusPill(
        text = if (binanceConnected) "REAL SPOT" else "PAPER CAP",
        color = if (binanceConnected) ProfitEmerald else ElectricBlue
      )
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(modifier = Modifier.weight(1f)) {
        Text("Available Balance", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text("$${"%,.2f".format(availableBalance)}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      }
      Column(modifier = Modifier.weight(1f)) {
        Text("Unrealized PnL", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
          text = "${if (unrealizedPnl >= 0) "+" else ""}$${"%.2f".format(unrealizedPnl)}",
          style = MaterialTheme.typography.titleMedium,
          color = if (unrealizedPnl >= 0) ProfitEmerald else LossCrimson
        )
      }
      Column(modifier = Modifier.weight(1f)) {
        Text("Realized ($periodKey)", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
          text = "${if (periodRealizedPnl >= 0) "+" else ""}$${"%.2f".format(periodRealizedPnl)}",
          style = MaterialTheme.typography.titleMedium,
          color = if (periodRealizedPnl >= 0) ProfitEmerald else LossCrimson
        )
      }
    }

    SegmentedTabRow(
      options = listOf("DAILY" to "Daily", "WEEKLY" to "Weekly", "MONTHLY" to "Monthly"),
      selectedKey = periodKey,
      onSelect = onSelectPeriod
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      OutlinedButton(onClick = onOpenCapital, modifier = Modifier.weight(1f)) {
        Text("Set Capital", maxLines = 1)
      }
      if (binanceConnected) {
        OutlinedButton(onClick = onSyncRealCapital, modifier = Modifier.weight(1f)) {
          Text("Sync Binance", maxLines = 1)
        }
      }
      if (allocatedCapitalUsdt > 0.0 || (!binanceConnected && totalBalance > 0.0)) {
        OutlinedButton(onClick = onResetCapital, modifier = Modifier.weight(1f)) {
          Text("Reset $0", maxLines = 1)
        }
      }
    }
  }
}

@Composable
private fun EngineControlWidget(
  engineState: EngineState,
  tradingConfig: TradingConfig,
  aiConfig: AiConfig,
  profile: UserProfile,
  isBusy: Boolean,
  strings: AppStrings,
  onStartAi: () -> Unit,
  onStopAi: () -> Unit,
  onEmergencyStop: () -> Unit,
  onSelectMode: (String) -> Unit,
  onSelectMarketCategory: (String) -> Unit,
  onAnalyzeNow: () -> Unit
) {
  val running = engineState.status == "RUNNING"
  val statusColor = when (engineState.status) {
    "RUNNING" -> ProfitEmerald
    "EMERGENCY_HALT" -> LossCrimson
    else -> WarningAmber
  }

  TerminalCard(borderColor = statusColor.copy(alpha = 0.5f)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column {
        Text("Autonomous AI Engine", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Text("${aiConfig.modelId} • ${tradingConfig.marketCategory} • Cycle #${engineState.cycleCount}", style = MaterialTheme.typography.labelSmall, color = ElectricBlue)
      }
      StatusPill(engineState.status, statusColor)
    }

    Text(engineState.lastActionSummary, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      listOf("PAPER" to strings.modePaper, "TESTNET" to strings.modeTestnet, "LIVE" to strings.modeLive).forEach { (mode, label) ->
        val enabled = mode != "LIVE" || profile.liveModeUnlocked
        FilterChip(
          selected = tradingConfig.tradingMode == mode,
          enabled = enabled,
          onClick = { onSelectMode(mode) },
          label = { Text(label) }
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      FilterChip(
        selected = tradingConfig.marketCategory != "FUTURES",
        onClick = { onSelectMarketCategory("SPOT") },
        label = { Text("Spot") },
        modifier = Modifier.testTag("market_chip_SPOT")
      )
      FilterChip(
        selected = tradingConfig.marketCategory == "FUTURES",
        onClick = { onSelectMarketCategory("FUTURES") },
        label = { Text("Futures (${tradingConfig.futuresLeverage}x)") },
        modifier = Modifier.testTag("market_chip_FUTURES")
      )
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(
        onClick = { if (running) onStopAi() else onStartAi() },
        enabled = !isBusy,
        modifier = Modifier.weight(1f).height(48.dp).testTag("engine_toggle_button"),
        colors = ButtonDefaults.buttonColors(containerColor = if (running) WarningAmber else ProfitEmerald)
      ) {
        if (isBusy) {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = TextPrimary
          )
        } else {
          Icon(if (running) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = null)
        }
        Spacer(Modifier.width(6.dp))
        Text(
          text = if (isBusy) "Working..." else if (running) strings.stopAi else strings.startAi,
          fontWeight = FontWeight.Bold
        )
      }
      OutlinedButton(
        onClick = onAnalyzeNow,
        enabled = !isBusy,
        modifier = Modifier.height(48.dp)
      ) {
        Icon(Icons.Default.AutoAwesome, contentDescription = "Scan")
        Text("Scan")
      }
      IconButton(
        onClick = onEmergencyStop,
        enabled = !isBusy,
        modifier = Modifier
          .size(48.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(LossCrimson.copy(alpha = 0.2f))
      ) {
        Icon(Icons.Default.Warning, contentDescription = strings.emergencyStop, tint = LossCrimson)
      }
    }
  }
}

@Composable
private fun QuickToolsStrip(onNavigateRoute: (String) -> Unit) {
  val items = listOf(
    Triple("trade", "Spot Terminal", Icons.AutoMirrored.Filled.ShowChart),
    Triple("agent", "AI Center", Icons.Default.Psychology),
    Triple("strategies", "Strategies", Icons.Default.TrendingUp),
    Triple("tools", "15 Pro Tools", Icons.Default.Build),
    Triple("history", "History", Icons.Default.History)
  )
  Row(
    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    items.forEach { (route, label, icon) ->
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = ElevatedNavySurface,
        border = BorderStroke(1.dp, CardBorderNavy),
        modifier = Modifier.clickable { onNavigateRoute(route) }
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(icon, contentDescription = label, tint = ElectricBlue, modifier = Modifier.size(18.dp))
          Text(label, style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        }
      }
    }
  }
}

@Composable
private fun PositionsAndOrdersWidget(
  openPositions: List<SpotPosition>,
  openOrders: List<OpenOrder>,
  onOpenTrade: () -> Unit,
  onOpenPortfolio: () -> Unit
) {
  TerminalCard {
    SectionHeaderRow(
      title = "Active Positions & Open Orders",
      subtitle = "${openPositions.size} open • ${openOrders.size} pending orders",
      trailing = {
        TextButton(onClick = onOpenTrade) { Text("Trade", color = ElectricBlue) }
      }
    )
    if (openPositions.isEmpty() && openOrders.isEmpty()) {
      Text(
        "No open positions or pending orders. Use Trade Terminal or START AI to execute Spot strategies.",
        style = MaterialTheme.typography.bodyMedium,
        color = TextMuted
      )
    } else {
      openPositions.take(3).forEach { pos ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianSurface)
            .clickable(onClick = onOpenPortfolio)
            .padding(10.dp),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Column {
            val marketBadge = if (pos.marketCategory == "FUTURES") "FUT ${pos.positionSide} ${pos.leverage}x" else pos.mode
            Text("${pos.symbol} ($marketBadge)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text("Entry ${formatCryptoPrice(pos.entryPrice)} • SL ${formatCryptoPrice(pos.stopLoss)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          }
          Text(
            text = "${if (pos.unrealizedPnlUsdt >= 0) "+" else ""}${"%.2f".format(pos.unrealizedPnlUsdt)} USDT",
            style = MaterialTheme.typography.labelMedium,
            color = if (pos.unrealizedPnlUsdt >= 0) ProfitEmerald else LossCrimson,
            fontWeight = FontWeight.Bold
          )
        }
      }
      openOrders.take(2).forEach { ord ->
        MetricKeyValueRow(
          label = "${ord.orderType} ${ord.side} ${ord.symbol}",
          value = "@ ${formatCryptoPrice(ord.limitPrice)}",
          valueColor = ElectricBlue
        )
      }
    }
  }
}

@Composable
private fun MarketOverviewWidget(
  tickers: List<CachedTickerEntity>,
  watchlist: List<String>,
  onSelectCoin: (String) -> Unit,
  onViewAll: () -> Unit
) {
  TerminalCard {
    SectionHeaderRow(
      title = "Favorite Pairs & Live Market",
      trailing = { TextButton(onClick = onViewAll) { Text("Explorer", color = ElectricBlue) } }
    )
    val ordered = tickers.sortedByDescending { it.symbol in watchlist }.take(5)
    if (ordered.isEmpty()) {
      Text("Connecting to Binance Spot WebSocket feed...", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    } else {
      ordered.forEach { t ->
        val pos = t.priceChangePercent >= 0
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianSurface)
            .clickable { onSelectCoin(t.symbol) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text(t.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text("Vol $${"%.1f".format(t.quoteVolume / 1_000_000.0)}M", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          }
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PriceFlashText(t.lastPrice, formatCryptoPrice(t.lastPrice))
            StatusPill("${if (pos) "+" else ""}${"%.2f".format(t.priceChangePercent)}%", if (pos) ProfitEmerald else LossCrimson)
          }
        }
      }
    }
  }
}

@Composable
private fun AiInsightsWidget(
  decisions: List<AiDecisionLog>,
  onOpenAiCenter: () -> Unit
) {
  TerminalCard {
    SectionHeaderRow(
      title = "Latest AI Market Insight",
      trailing = { TextButton(onClick = onOpenAiCenter) { Text("AI Center", color = ElectricPurple) } }
    )
    val latest = decisions.firstOrNull()
    if (latest == null) {
      Text("Run an AI market scan or upload a chart in AI Center to receive structured reasoning.", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    } else {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("${latest.symbol} • ${latest.action}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        StatusPill("${(latest.confidence * 100).toInt()}% Conf", ElectricPurple)
      }
      Text(latest.reasoning, style = MaterialTheme.typography.bodyMedium, color = TextSecondary, maxLines = 3)
    }
  }
}

@Composable
private fun RecentTransactionsWidget(
  trades: List<TradeRecord>,
  onOpenHistory: () -> Unit
) {
  TerminalCard {
    SectionHeaderRow(
      title = "Recent Transactions",
      trailing = { TextButton(onClick = onOpenHistory) { Text("All Trades", color = ElectricBlue) } }
    )
    if (trades.isEmpty()) {
      Text("No executed trades yet.", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    } else {
      trades.take(4).forEach { tr ->
        MetricKeyValueRow(
          label = "${tr.side} ${tr.symbol} (${tr.orderType})",
          value = formatCryptoPrice(tr.price),
          valueColor = if (tr.side == "BUY") ProfitEmerald else LossCrimson
        )
      }
    }
  }
}
