package com.example.modules.signaltrading

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.formatCryptoPrice
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SignalTradingScreen(
  viewModel: SignalTradingViewModel,
  onOpenTradingCenter: () -> Unit = {}
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedTab by remember { mutableStateOf("signals") }
  var pendingLiveModeConfirm by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    viewModel.refreshVaultStatus()
  }

  val mode = state.strategyConfig.executionMode
  val modeColor = when (mode) {
    SignalExecutionMode.SIMULATION -> WarningAmber
    SignalExecutionMode.BINANCE_TESTNET -> CyanGlow
    SignalExecutionMode.BINANCE_LIVE -> LossCrimson
  }
  val actionableCount = remember(state.signals) {
    state.signals.count { it.action != SignalAction.HOLD }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // 1. Hero Header Card
    item {
      GlowHeroCard(borderColor = CyanGlow.copy(alpha = 0.55f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
              StatusPill(mode.badge, modeColor)
              StatusPill(state.strategyConfig.timeframe.label.uppercase(), ElectricPurple)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "AI Signal Trading",
              style = MaterialTheme.typography.titleLarge,
              color = TextPrimary,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = "${state.strategyConfig.strategyName} • Independent scanner • Entry / SL / TP",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
          }
          IconButton(
            onClick = { viewModel.scanMarketsNow() },
            modifier = Modifier.testTag("signal_scan_now_btn")
          ) {
            if (state.isScanning) {
              CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = CyanGlow)
            } else {
              Icon(Icons.Default.Refresh, contentDescription = "Scan markets now", tint = CyanGlow)
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          SignalStatTile("Signals", "$actionableCount", CyanGlow, Modifier.weight(1f))
          SignalStatTile("Open Pos", "${state.openPositions.size}/${state.riskConfig.maxOpenPositions}", ElectricPurple, Modifier.weight(1f))
          SignalStatTile(
            "Sim Bal",
            "$${"%.0f".format(state.riskConfig.virtualBalanceUsdt)}",
            ProfitEmerald,
            Modifier.weight(1f)
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("AI Auto Trading (${mode.badge})", style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
              text = "Auto-executes top signal ≥ ${state.strategyConfig.minConfidence}% conf & R:R ≥ ${"%.1f".format(state.strategyConfig.minRiskReward)}",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
          }
          Switch(
            checked = state.strategyConfig.autoTradeEnabled,
            onCheckedChange = { viewModel.toggleAutoTrade(it) },
            modifier = Modifier.testTag("signal_auto_trade_switch")
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          PremiumButton(
            text = if (state.isScanning) "Scanning..." else "Scan Now",
            onClick = { viewModel.scanMarketsNow() },
            isLoading = state.isScanning,
            accentColor = CyanGlow,
            leadingIcon = Icons.Default.Radar,
            modifier = Modifier.weight(1f)
          )
          PremiumOutlinedButton(
            text = "Trading Center",
            onClick = onOpenTradingCenter,
            accentColor = ElectricPurple,
            modifier = Modifier.weight(1f)
          )
        }
      }
    }

    // Banner
    if (!state.bannerMessage.isNullOrBlank()) {
      item {
        TerminalCard(
          containerColor = ObsidianSurface,
          borderColor = CyanGlow.copy(alpha = 0.55f),
          padding = 12.dp,
          onClick = { viewModel.clearBanner() }
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(state.bannerMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
            Text("Dismiss", style = MaterialTheme.typography.labelSmall, color = CyanGlow)
          }
        }
      }
    }

    // Timeframe Bar
    item {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        SignalTimeframe.entries.forEach { tf ->
          val selected = state.strategyConfig.timeframe == tf
          Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (selected) CyanGlow.copy(alpha = 0.2f) else DarkNavySurface,
            border = BorderStroke(1.dp, if (selected) CyanGlow else CardBorderNavy),
            modifier = Modifier
              .heightIn(min = 48.dp)
              .clip(RoundedCornerShape(12.dp))
              .clickable { viewModel.selectTimeframe(tf) }
              .testTag("signal_tf_${tf.label}")
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(tf.label, color = if (selected) TextPrimary else TextSecondary, fontWeight = FontWeight.Bold)
            }
          }
        }
      }
    }

    // Segmented Tabs
    item {
      SegmentedTabRow(
        options = listOf(
          "signals" to "Signals",
          "positions" to "Positions (${state.openPositions.size})",
          "history" to "History",
          "settings" to "Settings"
        ),
        selectedKey = selectedTab,
        onSelect = { selectedTab = it },
        modifier = Modifier.testTag("signal_tabs")
      )
    }

    when (selectedTab) {
      "signals" -> {
        if (state.signals.isEmpty()) {
          item {
            EmptyStatePanel(
              title = if (state.isScanning) "Scanning Markets..." else "No Signals Yet",
              subtitle = "Tap Scan Now to analyze ${state.strategyConfig.watchlist.size} pairs on ${state.strategyConfig.timeframe.label}.",
              icon = Icons.Default.Radar,
              actionLabel = "Scan Markets",
              onAction = { viewModel.scanMarketsNow() }
            )
          }
        } else {
          items(state.signals, key = { it.symbol + "_" + it.timeframe.interval }) { sig ->
            SignalOpportunityCard(
              signal = sig,
              mode = mode,
              isExecuting = state.isExecuting,
              onExecute = { viewModel.executeSignal(sig, source = "MANUAL") }
            )
          }
        }
      }

      "positions" -> {
        if (state.openPositions.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Open Signal Positions",
              subtitle = "Execute any BUY/SELL signal or enable Auto-Trade to monitor live Entry, SL, TP, and unrealized PnL.",
              icon = Icons.Default.Bolt,
              actionLabel = "View Signals",
              onAction = { selectedTab = "signals" }
            )
          }
        } else {
          items(state.openPositions, key = { it.id }) { pos ->
            SignalOpenPositionCard(
              position = pos,
              livePrice = state.livePrices[pos.symbol] ?: pos.markPrice,
              onClose = { viewModel.closePosition(pos) }
            )
          }
        }
      }

      "history" -> {
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            SectionHeaderRow("Signal Performance", "Isolated from Main Trading & Quick Trading")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              SignalStatTile("Closed", "${state.stats.totalClosed}", TextPrimary, Modifier.weight(1f))
              SignalStatTile("Win Rate", "${"%.1f".format(state.stats.winRatePct)}%", ProfitEmerald, Modifier.weight(1f))
              SignalStatTile("PF", "%.2f".format(state.stats.profitFactor), CyanGlow, Modifier.weight(1f))
            }
            MetricKeyValueRow(
              "Net PnL",
              "${if (state.stats.netPnlUsdt >= 0) "+" else ""}$${"%.2f".format(state.stats.netPnlUsdt)}",
              if (state.stats.netPnlUsdt >= 0) ProfitEmerald else LossCrimson
            )
            MetricKeyValueRow(
              "Avg ROE",
              "${if (state.stats.avgRoePct >= 0) "+" else ""}${"%.1f".format(state.stats.avgRoePct)}%",
              TextPrimary
            )
            if (state.history.isNotEmpty()) {
              PremiumOutlinedButton(
                text = "Clear Signal History",
                onClick = { viewModel.clearHistory() },
                accentColor = LossCrimson,
                leadingIcon = Icons.Default.DeleteOutline,
                modifier = Modifier.fillMaxWidth()
              )
            }
          }
        }
        if (state.history.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Closed Signal Trades",
              subtitle = "Closed positions (TP hit, SL hit, or manual close) will be logged here."
            )
          }
        } else {
          items(state.history, key = { it.id }) { h ->
            SignalHistoryCard(h)
          }
        }
      }

      "settings" -> {
        item {
          SignalSettingsPanel(
            strategy = state.strategyConfig,
            risk = state.riskConfig,
            vaultConnected = state.binanceVaultConnected,
            vaultEnv = state.binanceVaultEnv,
            onSelectMode = { targetMode ->
              if (targetMode == SignalExecutionMode.BINANCE_LIVE) {
                pendingLiveModeConfirm = true
              } else {
                viewModel.selectExecutionMode(targetMode)
              }
            },
            onSave = { strat, minC, minRr, slM, tpM, scanSec, notional, lev, maxPos, maxLoss, cooldown, notif ->
              viewModel.updateSettings(strat, minC, minRr, slM, tpM, scanSec, notional, lev, maxPos, maxLoss, cooldown, notif)
            },
            onResetSimBalance = { viewModel.resetVirtualBalance(5000.0) }
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(16.dp)) }
  }

  if (pendingLiveModeConfirm) {
    AlertDialog(
      onDismissRequest = { pendingLiveModeConfirm = false },
      containerColor = DarkNavySurface,
      icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = LossCrimson) },
      title = { Text("Enable Real Binance LIVE?", color = TextPrimary, fontWeight = FontWeight.Bold) },
      text = {
        Text(
          "AI Signal Trading will route optional executions through the existing Binance Futures integration using real funds. Confirm only if you understand the risks.",
          color = TextSecondary
        )
      },
      confirmButton = {
        TextButton(onClick = {
          pendingLiveModeConfirm = false
          viewModel.selectExecutionMode(SignalExecutionMode.BINANCE_LIVE)
        }) {
          Text("Enable LIVE", color = LossCrimson, fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingLiveModeConfirm = false }) {
          Text("Keep Simulation", color = CyanGlow)
        }
      }
    )
  }
}

@Composable
private fun SignalOpportunityCard(
  signal: MarketSignal,
  mode: SignalExecutionMode,
  isExecuting: Boolean,
  onExecute: () -> Unit
) {
  val actionColor = when (signal.action) {
    SignalAction.BUY -> ProfitEmerald
    SignalAction.SELL -> LossCrimson
    SignalAction.HOLD -> TextMuted
  }
  TerminalCard(
    containerColor = DarkNavySurface,
    borderColor = if (signal.action != SignalAction.HOLD) actionColor.copy(alpha = 0.55f) else CardBorderNavy,
    padding = 14.dp
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusPill(signal.action.name, actionColor)
        Text(signal.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
        StatusPill(signal.timeframe.label, ElectricPurple)
      }
      Text(
        text = "${signal.confidence}% conf",
        style = MaterialTheme.typography.labelLarge,
        color = actionColor,
        fontWeight = FontWeight.ExtraBold
      )
    }

    LinearProgressIndicator(
      progress = { (signal.confidence / 100f).coerceIn(0f, 1f) },
      color = actionColor,
      trackColor = ElevatedNavySurface,
      modifier = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(RoundedCornerShape(999.dp))
    )

    if (signal.action != SignalAction.HOLD) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SignalStatTile("Entry", formatCryptoPrice(signal.entryPrice), TextPrimary, Modifier.weight(1f))
        SignalStatTile("Stop Loss", formatCryptoPrice(signal.stopLoss), LossCrimson, Modifier.weight(1f))
        SignalStatTile("Take Profit", formatCryptoPrice(signal.takeProfit), ProfitEmerald, Modifier.weight(1f))
      }
      MetricKeyValueRow(
        label = "R:R ${"%.2f".format(signal.riskRewardRatio)} • RSI ${"%.1f".format(signal.rsi14)} • ADX ${"%.1f".format(signal.adx14)}",
        value = mode.badge,
        valueColor = if (mode.isRealBinance) CyanGlow else WarningAmber
      )
    } else {
      MetricKeyValueRow(
        label = "Price ${formatCryptoPrice(signal.entryPrice)} • RSI ${"%.1f".format(signal.rsi14)}",
        value = signal.setupRegime,
        valueColor = TextSecondary
      )
    }

    Text(signal.rationale, style = MaterialTheme.typography.bodySmall, color = TextSecondary)

    if (signal.action != SignalAction.HOLD) {
      PremiumButton(
        text = if (signal.executed) "Executed (${mode.badge})" else "Execute ${signal.action.name} (${mode.badge})",
        onClick = onExecute,
        enabled = !signal.executed && !isExecuting,
        isLoading = isExecuting,
        accentColor = actionColor,
        modifier = Modifier.fillMaxWidth().testTag("signal_exec_${signal.symbol}")
      )
    }
  }
}

@Composable
private fun SignalOpenPositionCard(
  position: SignalPosition,
  livePrice: Double,
  onClose: () -> Unit
) {
  val sideColor = if (position.side == "LONG") ProfitEmerald else LossCrimson
  val pnl = SignalScannerEngine.computeUnrealizedPnl(position, livePrice)
  val pnlColor = if (pnl >= 0.0) ProfitEmerald else LossCrimson
  val margin = (position.notionalUsdt / position.leverage.coerceAtLeast(1)).coerceAtLeast(1.0)
  val roe = (pnl / margin) * 100.0

  TerminalCard(
    containerColor = ObsidianSurface,
    borderColor = sideColor.copy(alpha = 0.55f),
    padding = 14.dp
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusPill("${position.side} ${position.leverage}x", sideColor)
        StatusPill(position.mode.badge, if (position.mode.isRealBinance) CyanGlow else WarningAmber)
        Text(position.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
      }
      IconButton(onClick = onClose, modifier = Modifier.testTag("signal_close_${position.symbol}")) {
        Icon(Icons.Default.Close, contentDescription = "Close position", tint = LossCrimson)
      }
    }
    MetricKeyValueRow("Entry → Live", "${formatCryptoPrice(position.entryPrice)} → ${formatCryptoPrice(livePrice)}")
    MetricKeyValueRow("SL / TP", "${formatCryptoPrice(position.stopLoss)} / ${formatCryptoPrice(position.takeProfit)}", CyanGlow)
    MetricKeyValueRow(
      "Unrealized PnL",
      "${if (pnl >= 0) "+" else ""}$${"%.2f".format(pnl)} (${if (roe >= 0) "+" else ""}${"%.1f".format(roe)}%)",
      pnlColor
    )
  }
}

@Composable
private fun SignalHistoryCard(h: SignalHistoryRecord) {
  val color = if (h.netPnlUsdt >= 0.0) ProfitEmerald else LossCrimson
  val fmt = remember { SimpleDateFormat("MMM dd HH:mm", Locale.US) }
  TerminalCard(containerColor = DarkNavySurface, borderColor = color.copy(alpha = 0.45f), padding = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          StatusPill(h.closeReason, color)
          StatusPill(h.mode.badge, if (h.mode.isRealBinance) CyanGlow else WarningAmber)
          Text("${h.symbol} ${h.side}", color = TextPrimary, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text("${fmt.format(Date(h.closedAtMs))} • ${formatCryptoPrice(h.entryPrice)} → ${formatCryptoPrice(h.exitPrice)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      }
      Column(horizontalAlignment = Alignment.End) {
        Text("${if (h.netPnlUsdt >= 0) "+" else ""}$${"%.2f".format(h.netPnlUsdt)}", color = color, fontWeight = FontWeight.ExtraBold)
        Text("${if (h.roePct >= 0) "+" else ""}${"%.1f".format(h.roePct)}% ROE", style = MaterialTheme.typography.labelSmall, color = TextMuted)
      }
    }
  }
}

@Composable
private fun SignalSettingsPanel(
  strategy: SignalStrategyConfig,
  risk: SignalRiskConfig,
  vaultConnected: Boolean,
  vaultEnv: String,
  onSelectMode: (SignalExecutionMode) -> Unit,
  onSave: (String, Int, Double, Double, Double, Int, Double, Int, Int, Double, Int, Boolean) -> Unit,
  onResetSimBalance: () -> Unit
) {
  var selectedStrat by remember(strategy.strategyName) { mutableStateOf(strategy.strategyName) }
  var minConf by remember(strategy.minConfidence) { mutableStateOf(strategy.minConfidence.toString()) }
  var minRr by remember(strategy.minRiskReward) { mutableStateOf("%.1f".format(strategy.minRiskReward)) }
  var slMult by remember(strategy.atrSlMultiplier) { mutableStateOf("%.1f".format(strategy.atrSlMultiplier)) }
  var tpMult by remember(strategy.atrTpMultiplier) { mutableStateOf("%.1f".format(strategy.atrTpMultiplier)) }
  var scanSec by remember(strategy.scanIntervalSeconds) { mutableStateOf(strategy.scanIntervalSeconds.toString()) }
  var notional by remember(risk.orderNotionalUsdt) { mutableStateOf("%.0f".format(risk.orderNotionalUsdt)) }
  var lev by remember(risk.leverage) { mutableStateOf(risk.leverage.toString()) }
  var maxPos by remember(risk.maxOpenPositions) { mutableStateOf(risk.maxOpenPositions.toString()) }
  var maxLoss by remember(risk.maxDailyLossUsdt) { mutableStateOf("%.0f".format(risk.maxDailyLossUsdt)) }
  var cooldown by remember(risk.duplicateCooldownMinutes) { mutableStateOf(risk.duplicateCooldownMinutes.toString()) }
  var notif by remember(risk.notificationsEnabled) { mutableStateOf(risk.notificationsEnabled) }

  TerminalCard(containerColor = DarkNavySurface, borderColor = CyanGlow.copy(alpha = 0.45f), padding = 14.dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Icon(Icons.Default.Tune, contentDescription = null, tint = CyanGlow)
      Text("Execution Mode", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
    Text(
      text = if (vaultConnected) "Binance vault detected ($vaultEnv). Real execution calls existing Binance integration read-only." else "No Binance keys detected. Only SIMULATION mode is available.",
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      SignalExecutionMode.entries.forEach { m ->
        val selected = strategy.executionMode == m
        val color = when (m) {
          SignalExecutionMode.SIMULATION -> WarningAmber
          SignalExecutionMode.BINANCE_TESTNET -> CyanGlow
          SignalExecutionMode.BINANCE_LIVE -> LossCrimson
        }
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = if (selected) color.copy(alpha = 0.22f) else ObsidianSurface,
          border = BorderStroke(1.dp, if (selected) color else CardBorderNavy),
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onSelectMode(m) }
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(m.badge, style = MaterialTheme.typography.labelSmall, color = if (selected) TextPrimary else TextSecondary, fontWeight = FontWeight.Bold, maxLines = 1)
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(6.dp))
    Text("Strategy Preset", style = MaterialTheme.typography.labelMedium, color = TextSecondary, fontWeight = FontWeight.SemiBold)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      SIGNAL_STRATEGIES.forEach { name ->
        val selected = selectedStrat == name
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = if (selected) ElectricPurple.copy(alpha = 0.24f) else ObsidianSurface,
          border = BorderStroke(1.dp, if (selected) ElectricPurple else CardBorderNavy),
          modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { selectedStrat = name }
        ) {
          Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.labelSmall, color = if (selected) TextPrimary else TextSecondary, fontWeight = FontWeight.Bold)
          }
        }
      }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Min Conf (%)", minConf, { minConf = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
      PremiumTextField("Min R:R", minRr, { minRr = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("ATR SL Mult", slMult, { slMult = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("ATR TP Mult", tpMult, { tpMult = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Notional ($)", notional, { notional = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Leverage (x)", lev, { lev = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Max Open Pos", maxPos, { maxPos = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
      PremiumTextField("Scan Sec", scanSec, { scanSec = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Max Daily Loss ($)", maxLoss, { maxLoss = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Cooldown (min)", cooldown, { cooldown = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Shield, contentDescription = null, tint = CyanGlow, modifier = Modifier.size(18.dp))
        Text("Signal & Fill Notifications", color = TextPrimary)
      }
      Switch(checked = notif, onCheckedChange = { notif = it })
    }

    PremiumButton(
      text = "Save Signal Settings",
      onClick = {
        onSave(
          selectedStrat,
          minConf.toIntOrNull() ?: strategy.minConfidence,
          minRr.toDoubleOrNull() ?: strategy.minRiskReward,
          slMult.toDoubleOrNull() ?: strategy.atrSlMultiplier,
          tpMult.toDoubleOrNull() ?: strategy.atrTpMultiplier,
          scanSec.toIntOrNull() ?: strategy.scanIntervalSeconds,
          notional.toDoubleOrNull() ?: risk.orderNotionalUsdt,
          lev.toIntOrNull() ?: risk.leverage,
          maxPos.toIntOrNull() ?: risk.maxOpenPositions,
          maxLoss.toDoubleOrNull() ?: risk.maxDailyLossUsdt,
          cooldown.toIntOrNull() ?: risk.duplicateCooldownMinutes,
          notif
        )
      },
      accentColor = CyanGlow,
      modifier = Modifier.fillMaxWidth().testTag("signal_save_settings_btn")
    )
    PremiumOutlinedButton(
      text = "Reset Simulation Balance ($5,000)",
      onClick = onResetSimBalance,
      accentColor = ElectricPurple,
      modifier = Modifier.fillMaxWidth()
    )
  }
}

@Composable
private fun SignalStatTile(
  label: String,
  value: String,
  color: Color,
  modifier: Modifier = Modifier
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(12.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp)
  ) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(value, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}
