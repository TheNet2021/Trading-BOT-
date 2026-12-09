package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.example.domain.AgentChatMessage
import com.example.domain.AppStrings
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.domain.formatCryptoPrice
import com.example.domain.formatLiveClock
import com.example.domain.formatSyncAgeLabel
import com.example.ui.AiStreamState
import com.example.ui.ChartVisionUiState
import com.example.ui.components.AllocationProgressBar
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
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
private fun rememberLiveClockMs(): Long {
  var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(1000L)
      nowMs = System.currentTimeMillis()
    }
  }
  return nowMs
}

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
  onNavigateRoute: (String) -> Unit,
  aiConfig: AiConfig = AiConfig(),
  realBinanceFreeUsdt: Double = 0.0,
  realBinanceTotalSpotUsdt: Double = 0.0,
  lastMarketSyncMs: Long = 0L,
  isWebSocketConnected: Boolean = false,
  onSyncRealCapital: () -> Unit = {},
  onResetCapital: () -> Unit = {}
) {
  val liveNowMs = rememberLiveClockMs()
  val openPositions = positions.filter { it.status == "OPEN" }
  val totalUnrealized = openPositions.sumOf { it.unrealizedPnlUsdt }
  val effectiveBaseCapital = when {
    binanceStatus.connected -> realBinanceTotalSpotUsdt
    tradingConfig.tradingMode == "PAPER" -> tradingConfig.allocatedCapitalUsdt
    else -> 0.0
  }
  val equityCurve = buildList {
    var running = effectiveBaseCapital
    add(running)
    trades.reversed().forEach { t ->
      running += t.realizedPnlUsdt
      add(running)
    }
    if (totalUnrealized != 0.0 || size == 1) {
      add(running + engineState.dailyPnlUsdt + totalUnrealized)
    }
  }

  val aiReady = aiConfig.connectionStatus == "CONNECTED"
  val feedLive = tickers.isNotEmpty() && lastMarketSyncMs > 0L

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
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = when {
                binanceStatus.connected -> "Real Binance Spot Equity"
                tradingConfig.tradingMode != "PAPER" -> "Real Binance Spot Equity"
                else -> "Paper Bot Allocation Limit"
              },
              style = MaterialTheme.typography.labelMedium,
              color = TextSecondary
            )
            Text(
              text = "$${"%,.2f".format(effectiveBaseCapital)} USDT",
              style = MaterialTheme.typography.displaySmall,
              fontWeight = FontWeight.Bold
            )
            when {
              binanceStatus.connected -> {
                Text(
                  text = "Real Free USDT: $${"%,.2f".format(realBinanceFreeUsdt)} • Bot Cap: $${"%,.2f".format(tradingConfig.allocatedCapitalUsdt)}",
                  style = MaterialTheme.typography.labelSmall,
                  color = ElectricBlue
                )
              }
              tradingConfig.tradingMode != "PAPER" -> {
                Text(
                  text = "Binance Spot not linked — $0.00 real wallet balance",
                  style = MaterialTheme.typography.labelSmall,
                  color = WarningAmber
                )
              }
              tradingConfig.allocatedCapitalUsdt <= 0.0 -> {
                Text(
                  text = "No fake balance • Link Binance Spot API or set Paper limit",
                  style = MaterialTheme.typography.labelSmall,
                  color = WarningAmber
                )
              }
              else -> {
                Text(
                  text = "Manual Paper Limit (Not connected to real Binance wallet)",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextMuted
                )
              }
            }
          }
          StatusPill(
            text = if (binanceStatus.connected) binanceStatus.environment else if (isWebSocketConnected) "WS LIVE" else "BINANCE PUBLIC",
            color = if (binanceStatus.connected) ProfitEmerald else ElectricBlue,
            pulse = feedLive
          )
        }
        if ((binanceStatus.connected && tradingConfig.allocatedCapitalUsdt <= 0.0) ||
          (!binanceStatus.connected && tradingConfig.allocatedCapitalUsdt > 0.0)
        ) {
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (binanceStatus.connected) {
              FilterChip(
                selected = false,
                onClick = onSyncRealCapital,
                label = { Text("Sync Cap to Free USDT ($${"%,.2f".format(realBinanceFreeUsdt)})") }
              )
            } else {
              FilterChip(
                selected = false,
                onClick = { onNavigateRoute("binance") },
                label = { Text("Link Real Binance Wallet") }
              )
              FilterChip(
                selected = false,
                onClick = onResetCapital,
                label = { Text("Reset Cap to $0") }
              )
            }
          }
        }
        Spacer(Modifier.height(10.dp))
        EquitySparkline(points = equityCurve)
        Spacer(Modifier.height(10.dp))
        AllocationProgressBar(
          usedUsdt = engineState.allocatedUsedUsdt,
          allocatedUsdt = if (binanceStatus.connected || tradingConfig.tradingMode == "PAPER") tradingConfig.allocatedCapitalUsdt else 0.0
        )
        Spacer(Modifier.height(10.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          MetricTile(
            label = strings.dailyPnl,
            value = "${if (engineState.dailyPnlUsdt >= 0) "+" else ""}${"%.2f".format(engineState.dailyPnlUsdt)}",
            valueColor = if (engineState.dailyPnlUsdt >= 0) ProfitEmerald else LossCrimson,
            subtitle = "Live Unrealized: ${if (totalUnrealized >= 0) "+" else ""}${"%.2f".format(totalUnrealized)}",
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

    // System Readiness & Real-Time Diagnostic Strip
    item {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        StatusPill(
          text = if (aiReady) "AI Agent: ${aiConfig.modelId}" else "AI Agent: Ready to Verify",
          color = if (aiReady) ProfitEmerald else ElectricPurple,
          pulse = aiReady,
          modifier = Modifier.clickable { onNavigateRoute("ai_config") }
        )
        StatusPill(
          text = if (feedLive) {
            val modeLabel = if (isWebSocketConnected) "WS LIVE" else "LIVE"
            "$modeLabel • ${formatLiveClock(lastMarketSyncMs)} • ${formatSyncAgeLabel(lastMarketSyncMs, liveNowMs)}"
          } else {
            "Binance Stream: Connecting..."
          },
          color = if (feedLive) ProfitEmerald else WarningAmber,
          pulse = feedLive,
          modifier = Modifier.clickable { onNavigateRoute("markets") }
        )
        StatusPill(
          text = "Risk Cap: ${"%.1f".format(tradingConfig.maxRiskPerTradePct)}% / ${"%.1f".format(tradingConfig.minRiskRewardRatio)}R",
          color = ElectricBlue,
          modifier = Modifier.clickable { onNavigateRoute("risk") }
        )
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
        onEmergencyStopClick = onEmergencyStop,
        cycleCount = engineState.cycleCount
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
        if (isBusy) {
          CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DeepBlack)
          Spacer(Modifier.width(8.dp))
          Text("Scanning Live Markets...", fontWeight = FontWeight.Bold)
        } else {
          Icon(Icons.Default.AutoAwesome, contentDescription = strings.scanMarketsNow)
          Spacer(Modifier.width(8.dp))
          Text(strings.scanMarketsNow, fontWeight = FontWeight.Bold)
        }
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
        GlassSurfaceCard(borderColor = if (latest.riskApproved) ProfitEmerald.copy(0.45f) else CardBorderNavy) {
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
    Column(modifier = Modifier.weight(1f)) {
      Text(t.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      Text(
        text = "Vol $${"%.1f".format(t.quoteVolume / 1_000_000.0)}M • 24h ${formatCryptoPrice(t.lowPrice)}–${formatCryptoPrice(t.highPrice)}",
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
    Column(horizontalAlignment = Alignment.End) {
      Text(
        text = formatCryptoPrice(t.lastPrice),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold
      )
      Text(
        text = "${if (up) "+" else ""}${"%.2f".format(t.priceChangePercent)}% • ${formatLiveClock(t.updatedAtMs)}",
        style = MaterialTheme.typography.labelSmall,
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
  onOpenConfig: () -> Unit,
  chatHistory: List<AgentChatMessage> = emptyList(),
  onClearChat: () -> Unit = {},
  chartVisionState: ChartVisionUiState = ChartVisionUiState.Idle,
  selectedChartBitmap: Bitmap? = null,
  onAnalyzeChartUri: (Uri, String) -> Unit = { _, _ -> },
  onClearChartVision: () -> Unit = {}
) {
  val context = LocalContext.current
  val latest = decisions.firstOrNull()
  var promptInput by remember { mutableStateOf("") }
  var lastSubmittedPrompt by remember { mutableStateOf("") }
  var chartNoteInput by remember { mutableStateOf("") }
  var lastChartUri by remember { mutableStateOf<Uri?>(null) }

  val photoPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia()
  ) { uri ->
    if (uri != null) {
      lastChartUri = uri
      onAnalyzeChartUri(uri, chartNoteInput)
    }
  }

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
            color = if (aiConfig.connectionStatus == "CONNECTED") ProfitEmerald else ElectricBlue,
            pulse = aiConfig.connectionStatus == "CONNECTED"
          )
          Spacer(Modifier.height(6.dp))
          Text("$displayModel • Quant & Vision Engine (${engineState.activeMode})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
          if (isBusy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TextPrimary)
            Spacer(Modifier.width(8.dp))
            Text("Scanning...", maxLines = 1)
          } else {
            Icon(Icons.Default.AutoAwesome, contentDescription = strings.scanMarketsNow)
            Spacer(Modifier.width(6.dp))
            Text(strings.scanMarketsNow, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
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

    // CHART SCREENSHOT VISION ANALYZER (BUY / SELL / LONG / SHORT)
    item {
      GlassSurfaceCard(borderColor = ElectricPurple.copy(alpha = 0.55f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.ImageSearch, contentDescription = "Chart Screenshot AI Vision", tint = ElectricPurple)
            Text("Chart Vision Signal Reader", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          }
          if (chartVisionState !is ChartVisionUiState.Idle) {
            IconButton(
              onClick = {
                lastChartUri = null
                onClearChartVision()
              },
              modifier = Modifier.size(40.dp).testTag("clear_chart_vision_button")
            ) {
              Icon(Icons.Default.Close, contentDescription = "Clear chart analysis", tint = TextMuted)
            }
          }
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = "Upload any Binance Spot or Perp chart screenshot. The Vision Quant AI inspects MA60, 24h High/Low, volume spikes, and geometry before issuing BUY, SELL, LONG, SHORT, or NO_TRADE.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
          value = chartNoteInput,
          onValueChange = { chartNoteInput = it },
          label = { Text("Optional strategy note (e.g. 15m scalp or swing)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("chart_vision_note_input")
        )
        Spacer(Modifier.height(10.dp))
        Button(
          onClick = {
            photoPickerLauncher.launch(
              PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
          },
          enabled = chartVisionState !is ChartVisionUiState.Analyzing,
          modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .testTag("pick_chart_screenshot_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
          shape = RoundedCornerShape(14.dp)
        ) {
          if (chartVisionState is ChartVisionUiState.Analyzing) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DeepBlack)
            Spacer(Modifier.width(8.dp))
            Text("Inspecting Chart Structure...", fontWeight = FontWeight.Bold)
          } else {
            Icon(Icons.Default.ImageSearch, contentDescription = "Upload Chart Screenshot")
            Spacer(Modifier.width(8.dp))
            Text("Analyze Chart Screenshot (Long / Short / Spot)", fontWeight = FontWeight.Bold)
          }
        }

        if (selectedChartBitmap != null) {
          Spacer(Modifier.height(10.dp))
          Image(
            bitmap = selectedChartBitmap.asImageBitmap(),
            contentDescription = "Selected Trading Chart Screenshot",
            modifier = Modifier
              .fillMaxWidth()
              .height(170.dp)
              .clip(RoundedCornerShape(12.dp))
              .border(1.dp, CardBorderNavy, RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop
          )
        }

        when (chartVisionState) {
          is ChartVisionUiState.Idle -> Unit
          is ChartVisionUiState.Analyzing -> {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ElectricPurple)
          }
          is ChartVisionUiState.Error -> {
            Spacer(Modifier.height(10.dp))
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(LossCrimson.copy(alpha = 0.1f))
                .border(1.dp, LossCrimson.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .padding(12.dp)
            ) {
              Text(chartVisionState.message, style = MaterialTheme.typography.bodyMedium, color = LossCrimson)
              val retryUri = lastChartUri
              if (retryUri != null) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                  onClick = { onAnalyzeChartUri(retryUri, chartNoteInput) },
                  modifier = Modifier.height(42.dp)
                ) {
                  Text("Retry Chart Vision")
                }
              }
            }
          }
          is ChartVisionUiState.Success -> {
            val res = chartVisionState.analysis
            val verdictColor = when (res.action) {
              "BUY", "LONG" -> ProfitEmerald
              "SELL", "SHORT" -> LossCrimson
              else -> WarningAmber
            }
            Spacer(Modifier.height(12.dp))
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(DeepBlack)
                .border(1.dp, verdictColor.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                .padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column {
                  Text("${res.symbol} • ${res.marketType}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                  Text(
                    text = "Last ${formatCryptoPrice(res.detectedPrice)}${if (res.detectedMa60 > 0) " • MA60 ${formatCryptoPrice(res.detectedMa60)}" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                  )
                }
                StatusPill(
                  text = "${res.action} • ${(res.confidence * 100).toInt()}%",
                  color = verdictColor,
                  pulse = res.geometryVerified && res.action != "NO_TRADE"
                )
              }

              Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                StatusPill(
                  text = if (res.geometryVerified) "Geometry Verified" else "Risk Override",
                  color = if (res.geometryVerified) ProfitEmerald else WarningAmber
                )
                StatusPill(
                  text = "R:R ${"%.2f".format(res.riskRewardRatio)}",
                  color = ElectricBlue
                )
                StatusPill(
                  text = "Spot Engine: ${res.spotExecutionAction}",
                  color = if (res.spotExecutionAction == "NO_TRADE") WarningAmber else ProfitEmerald
                )
                if (res.liveBinanceMatched) {
                  StatusPill("Live Feed Synced", ElectricPurple)
                }
              }

              Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                MetricTile("Entry", formatCryptoPrice(res.entryPrice), ElectricBlue, modifier = Modifier.weight(1f))
                MetricTile("Stop-Loss", formatCryptoPrice(res.stopLoss), LossCrimson, modifier = Modifier.weight(1f))
                MetricTile("Take-Profit", formatCryptoPrice(res.takeProfit), ProfitEmerald, modifier = Modifier.weight(1f))
              }

              if (res.supportLevel > 0 || res.resistanceLevel > 0) {
                Text(
                  text = "Support: ${formatCryptoPrice(res.supportLevel)}  •  Resistance: ${formatCryptoPrice(res.resistanceLevel)}",
                  style = MaterialTheme.typography.labelMedium,
                  color = ElectricBlue
                )
              }

              Text("Pattern: ${res.patternDetected}", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
              Text("Volume: ${res.volumeAnalysis}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              Text("Invalidation: ${res.invalidationCondition}", style = MaterialTheme.typography.bodySmall, color = WarningAmber)
              Text(res.reasoning, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                  Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = ProfitEmerald, modifier = Modifier.size(14.dp))
                  Text(res.validationNote, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
              }

              OutlinedButton(
                onClick = {
                  val followUp = "Explain the ${res.symbol} (${res.marketType}) ${res.action} setup you just read at ${formatCryptoPrice(res.entryPrice)} with SL ${formatCryptoPrice(res.stopLoss)} and TP ${formatCryptoPrice(res.takeProfit)}. What confirmation should I wait for before entering?"
                  lastSubmittedPrompt = followUp
                  onAskAgent(followUp)
                },
                modifier = Modifier.fillMaxWidth().height(46.dp)
              ) {
                Text("Discuss This Setup in AI Quant Chat")
              }
            }
          }
        }
      }
    }

    item {
      GlassSurfaceCard(borderColor = ElectricBlue.copy(alpha = 0.45f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Interactive AI Quant Analyst", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          if (chatHistory.isNotEmpty()) {
            IconButton(
              onClick = onClearChat,
              modifier = Modifier.size(40.dp).testTag("clear_ai_chat_button")
            ) {
              Icon(Icons.Default.DeleteSweep, contentDescription = "Clear chat", tint = TextMuted)
            }
          }
        }
        Spacer(Modifier.height(6.dp))
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          listOf(
            "Compare top Spot setups right now",
            "Audit my open risk & capital usage",
            "Explain current trend & RSI momentum",
            "Recommend optimal SL/TP levels"
          ).forEach { quickPrompt ->
            FilterChip(
              selected = false,
              enabled = aiStreamState !is AiStreamState.Loading && aiStreamState !is AiStreamState.Streaming,
              onClick = {
                lastSubmittedPrompt = quickPrompt
                onAskAgent(quickPrompt)
              },
              label = { Text(quickPrompt, maxLines = 1) }
            )
          }
        }

        if (chatHistory.isNotEmpty()) {
          Spacer(Modifier.height(10.dp))
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            chatHistory.takeLast(6).forEach { msg ->
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(14.dp))
                  .background(if (msg.isUser) ElectricPurple.copy(alpha = 0.16f) else DeepBlack)
                  .border(
                    1.dp,
                    if (msg.isUser) ElectricPurple.copy(alpha = 0.4f) else CardBorderNavy,
                    RoundedCornerShape(14.dp)
                  )
                  .padding(12.dp)
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween
                ) {
                  Text(
                    text = if (msg.isUser) "Trader" else "AI Quant Agent",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (msg.isUser) ElectricPurple else ElectricBlue,
                    fontWeight = FontWeight.Bold
                  )
                  if (!msg.isUser && msg.modelUsed.isNotBlank()) {
                    Text(msg.modelUsed, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                  }
                }
                Spacer(Modifier.height(4.dp))
                Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
              }
            }
          }
        }

        when (aiStreamState) {
          is AiStreamState.Idle, is AiStreamState.Success -> Unit
          is AiStreamState.Loading -> {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ElectricBlue)
              Text("Analyzing live Binance Spot telemetry...", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
          }
          is AiStreamState.Streaming -> {
            Spacer(Modifier.height(10.dp))
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(DeepBlack)
                .border(1.dp, ElectricBlue.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                .padding(12.dp)
            ) {
              StatusPill("Streaming • ${aiStreamState.modelUsed}", ElectricBlue, pulse = true)
              Spacer(Modifier.height(6.dp))
              Text(aiStreamState.text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            }
          }
          is AiStreamState.Error -> {
            Spacer(Modifier.height(10.dp))
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(LossCrimson.copy(alpha = 0.1f))
                .border(1.dp, LossCrimson.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                .padding(12.dp)
            ) {
              Text("AI Agent Error: ${aiStreamState.message}", style = MaterialTheme.typography.bodyMedium, color = LossCrimson)
              if (lastSubmittedPrompt.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                  onClick = { onAskAgent(lastSubmittedPrompt) },
                  modifier = Modifier.height(40.dp)
                ) {
                  Text("Retry Analysis")
                }
              }
            }
          }
        }

        Spacer(Modifier.height(10.dp))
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
                lastSubmittedPrompt = promptInput
                onAskAgent(promptInput)
                promptInput = ""
              }
            },
            enabled = aiStreamState !is AiStreamState.Loading && aiStreamState !is AiStreamState.Streaming && promptInput.isNotBlank(),
            modifier = Modifier
              .size(48.dp)
              .clip(RoundedCornerShape(12.dp))
              .background(ElectricBlue)
              .testTag("ai_agent_send_button")
          ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to AI Agent", tint = DeepBlack)
          }
        }
      }
    }

    if (indicatorSnapshot != null) {
      item {
        GlassSurfaceCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Live Quantitative Telemetry (${indicatorSnapshot.symbol})", style = MaterialTheme.typography.titleMedium)
            StatusPill(
              text = "Quant Score ${if (indicatorSnapshot.quantScore >= 0) "+" else ""}${indicatorSnapshot.quantScore}",
              color = if (indicatorSnapshot.quantScore >= 25) ProfitEmerald else if (indicatorSnapshot.quantScore <= -25) LossCrimson else WarningAmber
            )
          }
          Spacer(Modifier.height(10.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MetricTile("RSI (14)", "${"%.1f".format(indicatorSnapshot.rsi14)}", ElectricBlue, modifier = Modifier.weight(1f))
            MetricTile("Bias", indicatorSnapshot.trendBias, if (indicatorSnapshot.trendBias == "BULLISH") ProfitEmerald else WarningAmber, modifier = Modifier.weight(1f))
            MetricTile("Vol Ratio", "${"%.2f".format(indicatorSnapshot.volumeRatio)}x", ElectricPurple, modifier = Modifier.weight(1f))
          }
          Spacer(Modifier.height(8.dp))
          Text(
            text = "EMA9 ${formatCryptoPrice(indicatorSnapshot.ema9)} • EMA21 ${formatCryptoPrice(indicatorSnapshot.ema21)} • EMA50 ${formatCryptoPrice(indicatorSnapshot.ema50)} • ATR ${formatCryptoPrice(indicatorSnapshot.atr14)} (${"%.2f".format(indicatorSnapshot.atrPct)}%)",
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
              text = "${latest.action} • R:R ${"%.2f".format(latest.riskRewardRatio)}",
              color = when (latest.action) {
                "BUY", "LONG" -> ProfitEmerald
                "SELL", "SHORT" -> LossCrimson
                else -> WarningAmber
              }
            )
          }
          Spacer(Modifier.height(8.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            MetricTile("Entry", formatCryptoPrice(latest.entryPrice), ElectricBlue, modifier = Modifier.weight(1f))
            MetricTile("Stop-Loss", formatCryptoPrice(latest.stopLoss), LossCrimson, modifier = Modifier.weight(1f))
            MetricTile("Take-Profit", formatCryptoPrice(latest.takeProfit), ProfitEmerald, modifier = Modifier.weight(1f))
          }
          Spacer(Modifier.height(10.dp))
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
@OptIn(ExperimentalLayoutApi::class)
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
  onRefreshMarkets: () -> Unit,
  watchlistPairs: List<String> = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT"),
  onUpdateWatchlistPairs: (List<String>) -> Unit = {},
  lastMarketSyncMs: Long = 0L,
  isWebSocketConnected: Boolean = false
) {
  val liveNowMs = rememberLiveClockMs()
  val intervals = listOf("15m", "1h", "4h", "1d")
  val activePairs = watchlistPairs.ifEmpty { listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT") }
  var showManageDialog by remember { mutableStateOf(false) }

  if (showManageDialog) {
    var customPair by remember { mutableStateOf("") }
    val popular = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT", "AVAXUSDT", "LINKUSDT", "ADAUSDT", "DOGEUSDT", "SUIUSDT", "NEARUSDT", "DOTUSDT")
    AlertDialog(
      onDismissRequest = { showManageDialog = false },
      containerColor = ElevatedNavySurface,
      title = { Text("Manage Binance Spot Watchlist", fontWeight = FontWeight.Bold) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Tap pairs to include in live scanning & AI analysis:", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            popular.forEach { sym ->
              val included = activePairs.contains(sym)
              FilterChip(
                selected = included,
                onClick = {
                  val next = if (included && activePairs.size > 1) activePairs - sym else activePairs + sym
                  onUpdateWatchlistPairs(next.distinct())
                },
                label = { Text(sym) }
              )
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
              value = customPair,
              onValueChange = { customPair = it.uppercase() },
              label = { Text("Custom Pair (e.g. ARBUSDT)") },
              singleLine = true,
              modifier = Modifier.weight(1f)
            )
            Button(
              onClick = {
                val cleaned = customPair.trim().uppercase()
                if (cleaned.length >= 5) {
                  onUpdateWatchlistPairs((activePairs + cleaned).distinct())
                  customPair = ""
                }
              },
              modifier = Modifier.height(48.dp)
            ) {
              Text("Add")
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showManageDialog = false }) { Text("Done") }
      }
    )
  }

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
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        activePairs.forEach { sym ->
          FilterChip(
            selected = selectedSymbol == sym,
            onClick = { onSelectSymbolAndInterval(sym, selectedInterval) },
            label = { Text(sym) },
            modifier = Modifier.testTag("pair_chip_$sym")
          )
        }
        FilterChip(
          selected = false,
          onClick = { showManageDialog = true },
          leadingIcon = { Icon(Icons.Default.Add, contentDescription = "Manage watchlist pairs", modifier = Modifier.size(16.dp)) },
          label = { Text("Pairs") },
          modifier = Modifier.testTag("manage_watchlist_button")
        )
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
              text = "${formatCryptoPrice(indicatorSnapshot.lastPrice)} • RSI ${"%.1f".format(indicatorSnapshot.rsi14)} • ${indicatorSnapshot.trendBias}",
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
        StatusPill(
          text = if (isWebSocketConnected) {
            "WS STREAM • ${formatLiveClock(lastMarketSyncMs)} (${formatSyncAgeLabel(lastMarketSyncMs, liveNowMs)})"
          } else {
            "LIVE POLL • ${formatSyncAgeLabel(lastMarketSyncMs, liveNowMs)}"
          },
          color = if (lastFeedError == null) ProfitEmerald else WarningAmber,
          pulse = lastFeedError == null
        )
        StatusPill("EMA 9", ElectricBlue)
        StatusPill("EMA 21", ElectricPurple)
        StatusPill("Binance • $activeFeedHost", if (lastFeedError == null) ProfitEmerald else WarningAmber, pulse = lastFeedError == null)
      }
    }

    if (indicatorSnapshot != null) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
          MetricTile("EMA 9", formatCryptoPrice(indicatorSnapshot.ema9), ElectricBlue, modifier = Modifier.weight(1f))
          MetricTile("EMA 21", formatCryptoPrice(indicatorSnapshot.ema21), ElectricPurple, modifier = Modifier.weight(1f))
          MetricTile("ATR (14)", formatCryptoPrice(indicatorSnapshot.atr14), WarningAmber, modifier = Modifier.weight(1f))
        }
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
  onOpenBinanceSetup: () -> Unit,
  onClosePosition: (SpotPosition) -> Unit = {},
  realBinanceFreeUsdt: Double = 0.0,
  realBinanceTotalSpotUsdt: Double = 0.0,
  lastMarketSyncMs: Long = 0L,
  isWebSocketConnected: Boolean = false
) {
  val liveNowMs = rememberLiveClockMs()
  val open = positions.filter { it.status == "OPEN" }
  val totalUnrealized = open.sumOf { it.unrealizedPnlUsdt }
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
          StatusPill(strings.spotOnlyBadge, ProfitEmerald, pulse = binanceStatus.connected)
        }
        if (binanceStatus.connected) {
          Spacer(Modifier.height(10.dp))
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            MetricTile("Real Spot Equity", "$${"%,.2f".format(realBinanceTotalSpotUsdt)}", ProfitEmerald, modifier = Modifier.weight(1f))
            MetricTile("Real Free USDT", "$${"%,.2f".format(realBinanceFreeUsdt)}", ElectricBlue, modifier = Modifier.weight(1f))
          }
        }
        Spacer(Modifier.height(10.dp))
        AllocationProgressBar(
          usedUsdt = engineState.allocatedUsedUsdt,
          allocatedUsdt = tradingConfig.allocatedCapitalUsdt
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
          MetricTile(strings.allocatedCapital, "$${"%,.2f".format(tradingConfig.allocatedCapitalUsdt)}", modifier = Modifier.weight(1f))
          MetricTile("Available Cap", "$${"%,.2f".format(availableUsdt)}", ElectricBlue, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
          MetricTile(
            "Live Unrealized PnL",
            "${if (totalUnrealized >= 0) "+" else ""}${"%.2f".format(totalUnrealized)}",
            if (totalUnrealized >= 0) ProfitEmerald else LossCrimson,
            modifier = Modifier.weight(1f)
          )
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
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("${strings.openPositions} (${open.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        StatusPill(
          text = if (isWebSocketConnected) "MTM LIVE • ${formatLiveClock(lastMarketSyncMs)}" else "MTM • ${formatSyncAgeLabel(lastMarketSyncMs, liveNowMs)}",
          color = if (lastMarketSyncMs > 0L) ProfitEmerald else ElectricBlue,
          pulse = isWebSocketConnected
        )
      }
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
        GlassSurfaceCard(borderColor = if (pos.unrealizedPnlUsdt >= 0) ProfitEmerald.copy(0.45f) else LossCrimson.copy(0.45f)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("${pos.symbol} (${pos.mode})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
              Text(
                text = "Qty: ${"%.5f".format(pos.quantity)} • Entry ${formatCryptoPrice(pos.entryPrice)} → Live ${formatCryptoPrice(pos.currentPrice)}",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
              )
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
            text = "SL ${formatCryptoPrice(pos.stopLoss)}  •  TP ${formatCryptoPrice(pos.takeProfit)}  •  Notional $${"%.2f".format(pos.notionalUsdt)}",
            style = MaterialTheme.typography.labelSmall,
            color = ElectricBlue
          )
          if (pos.mode == "PAPER") {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
              onClick = { onClosePosition(pos) },
              enabled = !isBusy,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("close_position_${pos.symbol}"),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = WarningAmber)
            ) {
              Icon(Icons.Default.Close, contentDescription = "Close ${pos.symbol}")
              Spacer(Modifier.width(6.dp))
              Text("Close ${pos.symbol} at Market")
            }
          }
        }
      }
    }
  }
}
