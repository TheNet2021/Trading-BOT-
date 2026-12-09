package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.CachedTickerEntity
import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.example.data.remote.BinanceBalanceDto
import com.example.domain.AppStrings
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.ui.AiStreamState
import com.example.ui.components.CandlestickChart
import com.example.ui.components.EngineCommandCard
import com.example.ui.components.EquitySparkline
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.MetricTile
import com.example.ui.components.ModeSelectorRow
import com.example.ui.components.StatusPill
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

// 1. DASHBOARD SCREEN
@Composable
fun DashboardScreen(
  profile: UserProfile,
  tradingConfig: TradingConfig,
  engineState: EngineState,
  binanceStatus: BinanceStatus,
  positions: List<SpotPosition>,
  trades: List<TradeRecord>,
  decisions: List<AiDecisionLog>,
  tickers: List<CachedTickerEntity>,
  isBusy: Boolean,
  strings: AppStrings,
  onStartAi: () -> Unit,
  onStopAi: () -> Unit,
  onEmergencyStop: () -> Unit,
  onSelectMode: (String) -> Unit,
  onAnalyzeNow: () -> Unit,
  onNavigateRoute: (String) -> Unit
) {
  val openPositions = positions.filter { it.status == "OPEN" }
  val equityCurve = buildList {
    var running = tradingConfig.allocatedCapitalUsdt
    add(running)
    trades.reversed().forEach { t ->
      running += t.realizedPnlUsdt
      add(running)
    }
    if (size == 1) add(running + engineState.dailyPnlUsdt)
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      GlassSurfaceCard(borderColor = ElectricPurple.copy(alpha = 0.5f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text(
              text = strings.allocatedCapital,
              style = MaterialTheme.typography.labelMedium,
              color = TextSecondary
            )
            Text(
              text = "$${"%,.2f".format(tradingConfig.allocatedCapitalUsdt)} USDT",
              style = MaterialTheme.typography.displaySmall,
              fontWeight = FontWeight.Bold
            )
          }
          StatusPill(
            text = if (binanceStatus.connected) binanceStatus.environment else "BINANCE PUBLIC",
            color = if (binanceStatus.connected) ProfitEmerald else ElectricBlue
          )
        }
        Spacer(Modifier.height(10.dp))
        EquitySparkline(points = equityCurve)
        Spacer(Modifier.height(10.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          MetricTile(
            label = strings.dailyPnl,
            value = "${if (engineState.dailyPnlUsdt >= 0) "+" else ""}${"%.2f".format(engineState.dailyPnlUsdt)}",
            valueColor = if (engineState.dailyPnlUsdt >= 0) ProfitEmerald else LossCrimson,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = strings.capitalUsed,
            value = "$${"%.2f".format(engineState.allocatedUsedUsdt)}",
            valueColor = ElectricBlue,
            subtitle = "${openPositions.size}/${tradingConfig.maxOpenPositions} ${strings.openPositions}",
            modifier = Modifier.weight(1f)
          )
        }
      }
    }

    item {
      ModeSelectorRow(
        selectedMode = tradingConfig.tradingMode,
        liveModeUnlocked = profile.liveModeUnlocked,
        strings = strings,
        onModeSelected = onSelectMode
      )
    }

    item {
      EngineCommandCard(
        engineStatus = engineState.status,
        activeMode = engineState.activeMode,
        lastActionSummary = engineState.lastActionSummary,
        isBusy = isBusy,
        strings = strings,
        onStartClick = onStartAi,
        onStopClick = onStopAi,
        onEmergencyStopClick = onEmergencyStop
      )
    }

    item {
      Button(
        onClick = onAnalyzeNow,
        enabled = !isBusy,
        modifier = Modifier
          .fillMaxWidth()
          .height(50.dp)
          .testTag("dashboard_analyze_now_button"),
        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
        shape = RoundedCornerShape(14.dp)
      ) {
        Icon(Icons.Default.AutoAwesome, contentDescription = strings.scanMarketsNow)
        Spacer(Modifier.width(8.dp))
        Text(strings.scanMarketsNow, fontWeight = FontWeight.Bold)
      }
    }

    item {
      Text(
        text = "Command Modules",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold
      )
      Spacer(Modifier.height(8.dp))
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          QuickRouteTile(Icons.Default.History, strings.screenTradingHistory, Modifier.weight(1f)) {
            onNavigateRoute("history")
          }
          QuickRouteTile(Icons.Default.Psychology, strings.screenAiDecisionLogs, Modifier.weight(1f)) {
            onNavigateRoute("decisions")
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          QuickRouteTile(Icons.Default.Hub, strings.screenBinanceConnection, Modifier.weight(1f)) {
            onNavigateRoute("binance")
          }
          QuickRouteTile(Icons.Default.Bolt, strings.screenAiAgentConfig, Modifier.weight(1f)) {
            onNavigateRoute("ai_config")
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          QuickRouteTile(Icons.Default.AccountBalanceWallet, strings.screenCapitalManagement, Modifier.weight(1f)) {
            onNavigateRoute("capital")
          }
          QuickRouteTile(Icons.Default.Security, strings.screenRiskManagement, Modifier.weight(1f)) {
            onNavigateRoute("risk")
          }
        }
      }
    }

    if (tickers.isNotEmpty()) {
      item {
        Text(
          text = strings.screenLiveMarkets,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold
        )
      }
      items(tickers.take(4), key = { it.symbol }) { t ->
        TickerCompactRow(t) { onNavigateRoute("markets") }
      }
    }

    if (decisions.isNotEmpty()) {
      item {
        val latest = decisions.first()
        GlassSurfaceCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Latest AI Agent Decision", style = MaterialTheme.typography.titleMedium)
            StatusPill(
              text = "${latest.action} • ${latest.symbol}",
              color = if (latest.riskApproved) ProfitEmerald else WarningAmber
            )
          }
          Spacer(Modifier.height(6.dp))
          Text(latest.reasoning, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
      }
    }
  }
}

@Composable
private fun QuickRouteTile(
  icon: ImageVector,
  label: String,
  modifier: Modifier = Modifier,
  onClick: () -> Unit
) {
  Row(
    modifier = modifier
      .height(54.dp)
      .clip(RoundedCornerShape(14.dp))
      .background(DarkNavySurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    Icon(icon, contentDescription = label, tint = ElectricPurple, modifier = Modifier.size(20.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = TextPrimary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis
    )
  }
}

@Composable
private fun TickerCompactRow(
  t: CachedTickerEntity,
  onClick: () -> Unit
) {
  val up = t.priceChangePercent >= 0
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(DarkNavySurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(14.dp))
      .clickable(onClick = onClick)
      .padding(14.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column {
      Text(t.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      Text(
        text = "Vol $${"%.1f".format(t.quoteVolume / 1_000_000.0)}M",
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted
      )
    }
    Column(horizontalAlignment = Alignment.End) {
      Text(
        text = "$${"%,.2f".format(t.lastPrice)}",
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold
      )
      Text(
        text = "${if (up) "+" else ""}${"%.2f".format(t.priceChangePercent)}%",
        style = MaterialTheme.typography.labelMedium,
        color = if (up) ProfitEmerald else LossCrimson
      )
    }
  }
}

// 2. AI TRADING AGENT SCREEN
@Composable
fun AiAgentScreen(
  aiConfig: AiConfig,
  engineState: EngineState,
  indicatorSnapshot: IndicatorSnapshot?,
  decisions: List<AiDecisionLog>,
  aiStreamState: AiStreamState,
  isBusy: Boolean,
  strings: AppStrings,
  onAnalyzeNow: () -> Unit,
  onAskAgent: (String) -> Unit,
  onOpenConfig: () -> Unit
) {
  val latest = decisions.firstOrNull()
  var promptInput by remember { mutableStateOf("") }
  val displayModel = if (aiConfig.modelId.contains("nvidia", ignoreCase = true) || aiConfig.modelId.isBlank()) {
    "gemini-4-hydrogen"
  } else {
    aiConfig.modelId
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(150.dp)
          .clip(RoundedCornerShape(20.dp))
          .border(1.dp, ElectricPurple.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
      ) {
        Image(
          painter = painterResource(id = R.drawable.img_nemotron_hero),
          contentDescription = "Autonomous AI Trading Agent Core",
          modifier = Modifier.fillMaxSize(),
          contentScale = ContentScale.Crop
        )
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(DeepBlack.copy(alpha = 0.2f), DeepBlack.copy(alpha = 0.9f))))
        )
        Column(
          modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(16.dp)
        ) {
          StatusPill(
            text = "Autonomous AI Agent • ${aiConfig.connectionStatus}",
            color = if (aiConfig.connectionStatus == "CONNECTED") ProfitEmerald else ElectricBlue
          )
          Spacer(Modifier.height(6.dp))
          Text("$displayModel • Spot Quant Engine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
      }
    }

    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
          onClick = onAnalyzeNow,
          enabled = !isBusy,
          modifier = Modifier
            .weight(1f)
            .height(50.dp)
            .testTag("agent_scan_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple)
        ) {
          Icon(Icons.Default.AutoAwesome, contentDescription = strings.scanMarketsNow)
          Spacer(Modifier.width(6.dp))
          Text(strings.scanMarketsNow, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Button(
          onClick = onOpenConfig,
          modifier = Modifier
            .height(50.dp)
            .testTag("agent_open_config_button"),
          colors = ButtonDefaults.buttonColors(containerColor = DarkNavySurface)
        ) {
          Icon(Icons.Default.Tune, contentDescription = strings.screenAiAgentConfig)
        }
      }
    }

    item {
      GlassSurfaceCard(borderColor = ElectricBlue.copy(alpha = 0.45f)) {
        Text("Interactive AI Quant Analyst", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          listOf(
            "Compare top Spot setups right now",
            "Audit my open risk & capital usage",
            "Explain current trend & RSI momentum"
          ).forEach { quickPrompt ->
            FilterChip(
              selected = false,
              onClick = { onAskAgent(quickPrompt) },
              label = { Text(quickPrompt, maxLines = 1) }
            )
          }
        }
        Spacer(Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          OutlinedTextField(
            value = promptInput,
            onValueChange = { promptInput = it },
            label = { Text("Ask AI Agent about markets or positions") },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("ai_agent_prompt_input")
          )
          IconButton(
            onClick = {
              if (promptInput.isNotBlank()) {
                onAskAgent(promptInput)
                promptInput = ""
              }
            },
            enabled = aiStreamState !is AiStreamState.Loading && promptInput.isNotBlank(),
            modifier = Modifier
              .size(48.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(ElectricBlue)
              .testTag("ai_agent_send_button")
          ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to AI Agent", tint = DeepBlack)
          }
        }

        when (aiStreamState) {
          is AiStreamState.Idle -> Unit
          is AiStreamState.Loading -> {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ElectricBlue)
              Text("Analyzing live Binance Spot telemetry...", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
          }
          is AiStreamState.Streaming -> {
            Spacer(Modifier.height(10.dp))
            StatusPill("Live • ${aiStreamState.modelUsed}", ElectricBlue)
            Spacer(Modifier.height(6.dp))
            Text(aiStreamState.text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          }
          is AiStreamState.Success -> {
            Spacer(Modifier.height(10.dp))
            StatusPill("Completed • ${aiStreamState.modelUsed}", ProfitEmerald)
            Spacer(Modifier.height(6.dp))
            Text(aiStreamState.text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          }
          is AiStreamState.Error -> {
            Spacer(Modifier.height(10.dp))
            Text("AI Agent Error: ${aiStreamState.message}", style = MaterialTheme.typography.bodyMedium, color = LossCrimson)
          }
        }
      }
    }

    if (indicatorSnapshot != null) {
      item {
        GlassSurfaceCard {
          Text("Live Quantitative Telemetry (${indicatorSnapshot.symbol})", style = MaterialTheme.typography.titleMedium)
          Spacer(Modifier.height(10.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MetricTile("RSI (14)", "${"%.1f".format(indicatorSnapshot.rsi14)}", ElectricBlue, modifier = Modifier.weight(1f))
            MetricTile("Bias", indicatorSnapshot.trendBias, if (indicatorSnapshot.trendBias == "BULLISH") ProfitEmerald else WarningAmber, modifier = Modifier.weight(1f))
            MetricTile("Vol Ratio", "${"%.2f".format(indicatorSnapshot.volumeRatio)}x", ElectricPurple, modifier = Modifier.weight(1f))
          }
          Spacer(Modifier.height(8.dp))
          Text(
            text = "EMA9 ${"%.2f".format(indicatorSnapshot.ema9)} • EMA21 ${"%.2f".format(indicatorSnapshot.ema21)} • ATR14 ${"%.2f".format(indicatorSnapshot.atr14)}",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary
          )
        }
      }
    }

    if (latest != null) {
      item {
        GlassSurfaceCard(borderColor = if (latest.riskApproved) ProfitEmerald.copy(0.5f) else WarningAmber.copy(0.5f)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Structured Proposal • ${latest.symbol}", style = MaterialTheme.typography.titleMedium)
            StatusPill(
              text = latest.action,
              color = if (latest.action == "BUY") ProfitEmerald else WarningAmber
            )
          }
          Spacer(Modifier.height(8.dp))
          Text("Confidence: ${(latest.confidence * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
          LinearProgressIndicator(
            progress = { latest.confidence.toFloat().coerceIn(0f, 1f) },
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 6.dp),
            color = ElectricPurple
          )
          Text(latest.technicalSummary, style = MaterialTheme.typography.bodyMedium, color = ElectricBlue)
          Spacer(Modifier.height(6.dp))
          Text(latest.reasoning, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          if (latest.rejectionReason.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text("Deterministic Engine: ${latest.rejectionReason}", style = MaterialTheme.typography.labelMedium, color = WarningAmber)
          }
        }
      }
    } else {
      item {
        GlassSurfaceCard {
          Text(strings.noDataYet, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
      }
    }
  }
}

// 3. LIVE MARKETS SCREEN
@Composable
fun LiveMarketsScreen(
  selectedSymbol: String,
  selectedInterval: String,
  candles: List<CandleBar>,
  indicatorSnapshot: IndicatorSnapshot?,
  tickers: List<CachedTickerEntity>,
  activeFeedHost: String,
  lastFeedError: String?,
  strings: AppStrings,
  onSelectSymbolAndInterval: (String, String) -> Unit,
  onRefreshMarkets: () -> Unit
) {
  val intervals = listOf("15m", "1h", "4h", "1d")
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT").forEach { sym ->
          FilterChip(
            selected = selectedSymbol == sym,
            onClick = { onSelectSymbolAndInterval(sym, selectedInterval) },
            label = { Text(sym) },
            modifier = Modifier.testTag("pair_chip_$sym")
          )
        }
      }
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column {
          Text(selectedSymbol, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
          if (indicatorSnapshot != null) {
            Text(
              text = "$${"%,.2f".format(indicatorSnapshot.lastPrice)} • RSI ${"%.1f".format(indicatorSnapshot.rsi14)}",
              style = MaterialTheme.typography.labelMedium,
              color = ElectricBlue
            )
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          intervals.forEach { tf ->
            FilterChip(
              selected = selectedInterval == tf,
              onClick = { onSelectSymbolAndInterval(selectedSymbol, tf) },
              label = { Text(tf) }
            )
          }
          IconButton(
            onClick = onRefreshMarkets,
            modifier = Modifier.testTag("refresh_markets_button")
          ) {
            Icon(Icons.Default.Refresh, contentDescription = "Refresh Live Binance Feed", tint = ElectricBlue)
          }
        }
      }
    }

    item {
      CandlestickChart(candles = candles)
      Spacer(Modifier.height(6.dp))
      Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        StatusPill("EMA 9", ElectricBlue)
        StatusPill("EMA 21", ElectricPurple)
        StatusPill("Binance • $activeFeedHost", if (lastFeedError == null) ProfitEmerald else WarningAmber)
      }
    }

    if (lastFeedError != null) {
      item {
        GlassSurfaceCard(borderColor = LossCrimson.copy(alpha = 0.6f)) {
          Text("Market Feed Diagnostic", style = MaterialTheme.typography.titleMedium, color = LossCrimson)
          Spacer(Modifier.height(4.dp))
          Text(lastFeedError, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
      }
    }

    item {
      Text("Live 24h Spot Tickers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }

    if (tickers.isEmpty()) {
      item {
        GlassSurfaceCard {
          Text(
            text = lastFeedError ?: "Fetching real-time Binance Spot market data from $activeFeedHost...",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
        }
      }
    } else {
      items(tickers, key = { it.symbol }) { ticker ->
        TickerCompactRow(ticker) {
          onSelectSymbolAndInterval(ticker.symbol, selectedInterval)
        }
      }
    }
  }
}

// 4. PORTFOLIO SCREEN
@Composable
fun PortfolioScreen(
  tradingConfig: TradingConfig,
  engineState: EngineState,
  binanceStatus: BinanceStatus,
  binanceBalances: List<BinanceBalanceDto>,
  positions: List<SpotPosition>,
  isBusy: Boolean,
  strings: AppStrings,
  onSyncBalances: () -> Unit,
  onOpenBinanceSetup: () -> Unit
) {
  val open = positions.filter { it.status == "OPEN" }
  val availableUsdt = (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      GlassSurfaceCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(strings.screenPortfolio, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
          StatusPill(strings.spotOnlyBadge, ProfitEmerald)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
          MetricTile(strings.allocatedCapital, "$${"%.2f".format(tradingConfig.allocatedCapitalUsdt)}", modifier = Modifier.weight(1f))
          MetricTile("Available Cap", "$${"%.2f".format(availableUsdt)}", ElectricBlue, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
          MetricTile(strings.capitalUsed, "$${"%.2f".format(engineState.allocatedUsedUsdt)}", ElectricPurple, modifier = Modifier.weight(1f))
          MetricTile(
            strings.totalPnl,
            "${if (engineState.totalRealizedPnlUsdt >= 0) "+" else ""}${"%.2f".format(engineState.totalRealizedPnlUsdt)}",
            if (engineState.totalRealizedPnlUsdt >= 0) ProfitEmerald else LossCrimson,
            modifier = Modifier.weight(1f)
          )
        }
      }
    }

    item {
      GlassSurfaceCard(borderColor = if (binanceStatus.connected) ProfitEmerald.copy(alpha = 0.5f) else ElectricBlue.copy(alpha = 0.4f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Binance Spot Wallet", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          StatusPill(
            text = if (binanceStatus.connected) binanceStatus.environment else "NOT LINKED",
            color = if (binanceStatus.connected) ProfitEmerald else WarningAmber
          )
        }
        Spacer(Modifier.height(8.dp))
        if (!binanceStatus.connected) {
          Text(
            text = "Connect your Binance Spot API key via your Cloud Run backend to sync real Spot asset balances and execute live orders.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
          Spacer(Modifier.height(10.dp))
          OutlinedButton(
            onClick = onOpenBinanceSetup,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("portfolio_connect_binance_button")
          ) {
            Text(strings.screenBinanceConnection)
          }
        } else {
          if (binanceBalances.isEmpty()) {
            Text(
              text = "Connected (${binanceStatus.maskedApiKey}). Tap Sync to load live Binance Spot balances.",
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary
            )
          } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              binanceBalances.forEach { bal ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Text(bal.asset, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                  Text(
                    text = "Free ${"%.6f".format(bal.free)}${if (bal.locked > 0) " • Locked ${"%.6f".format(bal.locked)}" else ""}",
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricBlue
                  )
                }
              }
            }
          }
          Spacer(Modifier.height(10.dp))
          OutlinedButton(
            onClick = onSyncBalances,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sync_binance_balances_button")
          ) {
            Icon(Icons.Default.Sync, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Sync Live Binance Balances")
          }
        }
      }
    }

    item {
      Text("${strings.openPositions} (${open.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }

    if (open.isEmpty()) {
      item {
        GlassSurfaceCard {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.AutoMirrored.Filled.ShowChart, contentDescription = null, tint = TextMuted)
            Text(strings.noDataYet, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          }
        }
      }
    } else {
      items(open, key = { it.id }) { pos ->
        GlassSurfaceCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column {
              Text("${pos.symbol} (${pos.mode})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
              Text("Qty: ${"%.5f".format(pos.quantity)} • Entry $${"%.2f".format(pos.entryPrice)}", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            }
            Text(
              text = "${if (pos.unrealizedPnlUsdt >= 0) "+" else ""}${"%.2f".format(pos.unrealizedPnlUsdt)} USDT",
              style = MaterialTheme.typography.titleMedium,
              color = if (pos.unrealizedPnlUsdt >= 0) ProfitEmerald else LossCrimson,
              fontWeight = FontWeight.Bold
            )
          }
          Spacer(Modifier.height(6.dp))
          Text(
            text = "SL $${"%.2f".format(pos.stopLoss)}  •  TP $${"%.2f".format(pos.takeProfit)}  •  Notional $${"%.2f".format(pos.notionalUsdt)}",
            style = MaterialTheme.typography.labelSmall,
            color = ElectricBlue
          )
        }
      }
    }
  }
}
