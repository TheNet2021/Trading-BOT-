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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.modules.common.ModuleAuditEntryDto
import com.example.modules.common.ModuleClosedTradeDto
import com.example.modules.common.ModulePositionDto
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
import com.example.ui.theme.OnAccent
import com.example.ui.theme.ElectricPurple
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
  onOpenTradingCenter: () -> Unit = {},
  onOpenBinanceConnection: () -> Unit = {}
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedTab by remember { mutableStateOf("signals") }
  val acc = state.account
  val isReady = acc.connected && acc.isMainnet && acc.futuresEnabled && acc.withdrawalsDisabled

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // 1. Real Binance Mainnet Account Hero
    item {
      GlowHeroCard(borderColor = if (isReady) CyanGlow.copy(alpha = 0.65f) else LossCrimson.copy(alpha = 0.65f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
              StatusPill(
                text = if (acc.viaDirectBypass) "DIRECT MAINNET" else "BINANCE MAINNET",
                color = if (isReady) (if (acc.viaDirectBypass) CyanGlow else ProfitEmerald) else LossCrimson
              )
              StatusPill(state.strategyConfig.timeframe.label.uppercase(), CyanGlow)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "AI Signal Trading",
              style = MaterialTheme.typography.titleLarge,
              color = TextPrimary,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = if (acc.viaDirectBypass) {
                "Encrypted Device Keystore Direct Mainnet • Live SL/TP execution • Zero simulation"
              } else {
                "Real-time BUY/SELL scanner • Live Binance SL/TP execution • Zero simulation"
              },
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
          }
          IconButton(
            onClick = { viewModel.refreshAllNow() },
            modifier = Modifier.testTag("signal_refresh_btn")
          ) {
            if (state.isScanning || state.isLoadingAccount) {
              CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = CyanGlow)
            } else {
              Icon(Icons.Default.Refresh, contentDescription = "Scan and refresh live balance", tint = CyanGlow)
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = "Available USDT (Real)",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = if (acc.connected) "$${"%.2f".format(acc.availableUsdt)}" else "—",
              style = MaterialTheme.typography.headlineMedium,
              color = if (acc.connected) TextPrimary else TextMuted,
              fontWeight = FontWeight.ExtraBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!isReady) {
              PremiumOutlinedButton(
                text = "Keys",
                onClick = onOpenBinanceConnection,
                accentColor = WarningAmber,
                modifier = Modifier.testTag("signal_connect_binance_btn")
              )
            }
            PremiumOutlinedButton(
              text = "Hub",
              onClick = onOpenTradingCenter,
              accentColor = ElectricPurple,
              modifier = Modifier.testTag("signal_open_hub_btn")
            )
          }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          SignalStatChip("Equity", if (acc.connected) "$${"%.2f".format(acc.equityUsdt)}" else "—", CyanGlow, Modifier.weight(1f))
          SignalStatChip("Allocated", if (acc.connected) "$${"%.2f".format(acc.allocatedMarginUsdt)}" else "—", ElectricPurple, Modifier.weight(1f))
          SignalStatChip("Locked", if (acc.connected) "$${"%.2f".format(acc.lockedMarginUsdt)}" else "—", WarningAmber, Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          SignalStatChip("Win Rate", "${"%.1f".format(state.stats.winRatePct)}%", if (state.stats.winRatePct >= 50.0) ProfitEmerald else TextPrimary, Modifier.weight(1f))
          SignalStatChip("Open Pos", "${state.openPositions.size}/${state.riskConfig.maxOpenPositions}", CyanGlow, Modifier.weight(1f))
          SignalStatChip(
            "Net Realized",
            "${if (state.stats.netProfitAfterFeesUsdt >= 0) "+" else ""}$${"%.2f".format(state.stats.netProfitAfterFeesUsdt)}",
            if (state.stats.netProfitAfterFeesUsdt >= 0) ProfitEmerald else LossCrimson,
            Modifier.weight(1f)
          )
        }
      }
    }

    // Blocker card if not connected / Mainnet / Futures ready
    if (!state.accountError.isNullOrBlank()) {
      item {
        TerminalCard(
          containerColor = ObsidianSurface,
          borderColor = LossCrimson.copy(alpha = 0.65f),
          padding = 12.dp
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Warning, contentDescription = "Live trading requirement", tint = LossCrimson, modifier = Modifier.size(20.dp))
            Text(
              text = state.accountError.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              color = TextPrimary,
              modifier = Modifier.weight(1f)
            )
          }
          PremiumOutlinedButton(
            text = "Open Binance Connection",
            onClick = onOpenBinanceConnection,
            accentColor = WarningAmber,
            modifier = Modifier.fillMaxWidth()
          )
        }
      }
    }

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

    // Auto-Trade bar + Timeframe chips
    item {
      TerminalCard(containerColor = DarkNavySurface, borderColor = ElectricPurple.copy(alpha = 0.45f), padding = 12.dp) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("AI Auto Trading (REAL MAINNET)", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
              "${state.strategyConfig.strategyName} • Min ${state.strategyConfig.minConfidence}% conf • $${"%.0f".format(state.riskConfig.orderNotionalUsdt)} notional",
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
          SignalTimeframe.entries.forEach { tf ->
            val selected = tf == state.strategyConfig.timeframe
            Surface(
              shape = RoundedCornerShape(10.dp),
              color = if (selected) CyanGlow.copy(alpha = 0.22f) else ObsidianSurface,
              border = BorderStroke(1.dp, if (selected) CyanGlow else CardBorderNavy),
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable { viewModel.selectTimeframe(tf) }
                .testTag("signal_tf_${tf.interval}")
            ) {
              Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Text(tf.label, color = if (selected) TextPrimary else TextSecondary, fontWeight = FontWeight.Bold)
              }
            }
          }
        }
      }
    }

    // Tabs
    item {
      SegmentedTabRow(
        options = listOf(
          "signals" to "Signals",
          "positions" to "Positions (${state.openPositions.size})",
          "history" to "History (${state.history.size})",
          "audit" to "Audit",
          "settings" to "Risk"
        ),
        selectedKey = selectedTab,
        onSelect = { selectedTab = it },
        modifier = Modifier.testTag("signal_tabs")
      )
    }

    when (selectedTab) {
      "signals" -> {
        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              Icon(Icons.Default.Radar, contentDescription = null, tint = CyanGlow, modifier = Modifier.size(18.dp))
              Text(
                text = "Scanned ${state.scannedPairsCount} pairs (${state.signals.count { it.action != SignalAction.HOLD }} actionable)",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
              )
            }
            PremiumOutlinedButton(
              text = if (state.isScanning) "Scanning..." else "Scan Now",
              onClick = { viewModel.scanNow() },
              enabled = !state.isScanning,
              accentColor = CyanGlow,
              modifier = Modifier.testTag("signal_scan_now_btn")
            )
          }
        }
        if (state.signals.isEmpty()) {
          item {
            EmptyStatePanel(
              title = if (state.isScanning) "Scanning Binance Mainnet Markets..." else "No Signals Scanned Yet",
              subtitle = "Live multi-pair candles are analyzed for BUY/SELL opportunities with Entry, Stop Loss, and Take Profit.",
              icon = Icons.Default.Radar
            )
          }
        } else {
          items(state.signals, key = { "${it.symbol}_${it.timeframe.interval}" }) { sig ->
            SignalOpportunityCard(
              signal = sig,
              isExecuting = state.isExecuting,
              orderNotional = state.riskConfig.orderNotionalUsdt,
              leverage = state.riskConfig.leverage,
              onExecute = { viewModel.executeSignal(sig, "MANUAL") }
            )
          }
        }
      }

      "positions" -> {
        if (state.openPositions.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Open Signal Positions",
              subtitle = "Real Binance Mainnet Futures positions opened from Signal Trading appear here with verified SL/TP status.",
              icon = Icons.Default.Bolt
            )
          }
        } else {
          items(state.openPositions, key = { it.id }) { pos ->
            SignalOpenPositionCard(
              position = pos,
              livePrice = state.livePrices[pos.symbol] ?: pos.lastMarkPrice,
              isClosing = state.closingPositionId == pos.id,
              onClose = { viewModel.closePosition(pos, "Manual Close") }
            )
          }
        }
      }

      "history" -> {
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            SectionHeaderRow("Realized Statistics", "Actual completed Binance Mainnet trades only")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              SignalStatChip("Total", "${state.stats.totalTrades}", TextPrimary, Modifier.weight(1f))
              SignalStatChip("W / L", "${state.stats.winningTrades}/${state.stats.losingTrades}", CyanGlow, Modifier.weight(1f))
              SignalStatChip("Win Rate", "${"%.1f".format(state.stats.winRatePct)}%", ProfitEmerald, Modifier.weight(1f))
            }
            MetricKeyValueRow("Total Realized Profit", "+$${"%.2f".format(state.stats.totalRealizedProfitUsdt)}", ProfitEmerald)
            MetricKeyValueRow("Total Realized Loss", "-$${"%.2f".format(state.stats.totalRealizedLossUsdt)}", LossCrimson)
            MetricKeyValueRow("Total Trading Fees", "$${"%.4f".format(state.stats.totalFeesUsdt)}", WarningAmber)
            MetricKeyValueRow(
              "Net Profit After Fees",
              "${if (state.stats.netProfitAfterFeesUsdt >= 0) "+" else ""}$${"%.2f".format(state.stats.netProfitAfterFeesUsdt)}",
              if (state.stats.netProfitAfterFeesUsdt >= 0) ProfitEmerald else LossCrimson
            )
          }
        }
        if (state.history.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Completed Real Trades Yet",
              subtitle = "Closed Binance Mainnet Signal trades appear here with exact entry/exit prices, fees, and order IDs.",
              icon = Icons.Default.History
            )
          }
        } else {
          items(state.history, key = { it.id }) { trade ->
            SignalClosedTradeCard(trade)
          }
        }
      }

      "audit" -> {
        if (state.auditLog.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "Audit Log Empty",
              subtitle = "Every signal execution, SL/TP bracket check, rejection, close, and config update is recorded on the backend."
            )
          }
        } else {
          items(state.auditLog, key = { it.id }) { entry ->
            SignalAuditRow(entry)
          }
        }
      }

      "settings" -> {
        item {
          SignalRiskSettingsCard(
            strategy = state.strategyConfig,
            risk = state.riskConfig,
            onSave = { stName, tf, minC, minRr, scanSec, amt, maxT, lev, maxOpen, maxD, cool, notif ->
              viewModel.updateSettings(stName, tf, minC, minRr, scanSec, amt, maxT, lev, maxOpen, maxD, cool, notif)
            }
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

@Composable
private fun SignalOpportunityCard(
  signal: MarketSignal,
  isExecuting: Boolean,
  orderNotional: Double,
  leverage: Int,
  onExecute: () -> Unit
) {
  val accent = when (signal.action) {
    SignalAction.BUY -> ProfitEmerald
    SignalAction.SELL -> LossCrimson
    SignalAction.HOLD -> TextMuted
  }
  val sideLabel = when (signal.action) {
    SignalAction.BUY -> "BUY • LONG"
    SignalAction.SELL -> "SELL • SHORT"
    SignalAction.HOLD -> "HOLD"
  }

  TerminalCard(containerColor = DarkNavySurface, borderColor = accent.copy(alpha = if (signal.action == SignalAction.HOLD) 0.3f else 0.55f), padding = 12.dp) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusPill(sideLabel, accent)
        Text(signal.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
      }
      StatusPill("${signal.confidence}% CONF", CyanGlow)
    }
    Text(signal.rationale, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    if (signal.action != SignalAction.HOLD) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SignalStatChip("Entry", formatCryptoPrice(signal.entryPrice), TextPrimary, Modifier.weight(1f))
        SignalStatChip("Stop Loss", formatCryptoPrice(signal.stopLoss), LossCrimson, Modifier.weight(1f))
        SignalStatChip("Take Profit", formatCryptoPrice(signal.takeProfit), ProfitEmerald, Modifier.weight(1f))
      }
      MetricKeyValueRow(
        "R:R / Plan",
        "1:${"%.2f".format(signal.riskRewardRatio)} • $${"%.0f".format(orderNotional)} @ ${leverage}x",
        CyanGlow
      )
      Button(
        onClick = onExecute,
        enabled = !isExecuting && !signal.executed,
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("signal_execute_${signal.symbol}"),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = accent,
          contentColor = if (signal.action == SignalAction.BUY) OnAccent else TextPrimary
        )
      ) {
        Icon(Icons.Default.Bolt, contentDescription = "Execute live signal", modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = when {
            signal.executed -> "EXECUTED ON BINANCE"
            isExecuting -> "Sending to Binance..."
            else -> "Execute $sideLabel (MAINNET)"
          },
          fontWeight = FontWeight.ExtraBold
        )
      }
    } else {
      MetricKeyValueRow("Live Price / RSI", "${formatCryptoPrice(signal.entryPrice)} • RSI ${"%.1f".format(signal.rsi14)}", TextMuted)
    }
  }
}

@Composable
private fun SignalOpenPositionCard(
  position: ModulePositionDto,
  livePrice: Double,
  isClosing: Boolean,
  onClose: () -> Unit
) {
  val pnl = SignalScannerEngine.computeUnrealizedPnl(position, livePrice)
  val pnlColor = if (pnl >= 0.0) ProfitEmerald else LossCrimson
  val sideColor = if (position.side.equals("LONG", true)) ProfitEmerald else LossCrimson

  TerminalCard(containerColor = ObsidianSurface, borderColor = pnlColor.copy(alpha = 0.6f), padding = 14.dp) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusPill("${position.side} ${position.leverage}x", sideColor)
        StatusPill(position.orderStatus, CyanGlow)
        Text(position.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
      }
      Text(
        text = "${if (pnl >= 0) "+" else ""}$${"%.2f".format(pnl)}",
        style = MaterialTheme.typography.titleMedium,
        color = pnlColor,
        fontWeight = FontWeight.ExtraBold
      )
    }
    MetricKeyValueRow("Entry → Live Mark", "${formatCryptoPrice(position.entryPrice)} → ${formatCryptoPrice(livePrice)}")
    MetricKeyValueRow("Notional / Qty", "$${"%.2f".format(position.notionalUsdt)} / ${"%.4f".format(position.quantity)}")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
          imageVector = if (position.stopLossVerified) Icons.Default.Verified else Icons.Default.Warning,
          contentDescription = "SL verification",
          tint = if (position.stopLossVerified) ProfitEmerald else WarningAmber,
          modifier = Modifier.size(16.dp)
        )
        Text("SL ${formatCryptoPrice(position.stopLoss)}", style = MaterialTheme.typography.labelSmall, color = LossCrimson)
      }
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
          imageVector = if (position.takeProfitVerified) Icons.Default.Verified else Icons.Default.Warning,
          contentDescription = "TP verification",
          tint = if (position.takeProfitVerified) ProfitEmerald else WarningAmber,
          modifier = Modifier.size(16.dp)
        )
        Text("TP ${formatCryptoPrice(position.takeProfit)}", style = MaterialTheme.typography.labelSmall, color = ProfitEmerald)
      }
    }
    MetricKeyValueRow("Binance Order ID", "#${position.openOrderId}", CyanGlow)
    PremiumOutlinedButton(
      text = if (isClosing) "Closing on Binance..." else "Close on Binance",
      onClick = onClose,
      isLoading = isClosing,
      accentColor = LossCrimson,
      leadingIcon = Icons.Default.Close,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("signal_close_pos_${position.symbol}")
    )
  }
}

@Composable
private fun SignalClosedTradeCard(t: ModuleClosedTradeDto) {
  val color = when (t.result) {
    "WIN" -> ProfitEmerald
    "LOSS" -> LossCrimson
    else -> WarningAmber
  }
  val fmt = remember { SimpleDateFormat("MMM dd HH:mm:ss", Locale.US) }
  TerminalCard(containerColor = DarkNavySurface, borderColor = color.copy(alpha = 0.5f), padding = 12.dp) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusPill(t.result, color)
        StatusPill("${t.side} ${t.leverage}x", CyanGlow)
        Text(t.symbol, color = TextPrimary, fontWeight = FontWeight.Bold)
      }
      Text(
        "${if (t.netRealizedPnlUsdt >= 0) "+" else ""}$${"%.2f".format(t.netRealizedPnlUsdt)}",
        color = color,
        fontWeight = FontWeight.ExtraBold
      )
    }
    MetricKeyValueRow("Entry → Exit", "${formatCryptoPrice(t.entryPrice)} → ${formatCryptoPrice(t.exitPrice)}")
    MetricKeyValueRow("Invested / Qty", "$${"%.2f".format(t.investedAmountUsdt)} / ${"%.4f".format(t.quantity)}")
    MetricKeyValueRow("Gross PnL / Fees (${t.feeSource})", "${if (t.grossPnlUsdt >= 0) "+" else ""}$${"%.2f".format(t.grossPnlUsdt)} / -$${"%.4f".format(t.tradingFeesUsdt)}", TextSecondary)
    MetricKeyValueRow("ROE / Duration", "${if (t.pnlPct >= 0) "+" else ""}${"%.1f".format(t.pnlPct)}% • ${t.durationMs / 1000L}s")
    Text("Open: ${fmt.format(Date(t.openedAtMs))} • Close: ${fmt.format(Date(t.closedAtMs))}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
    Text("Entry Reason: ${t.aiEntryReason}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    Text("Exit Reason: ${t.exitReason} • Open #${t.openOrderId} • Close #${t.closeOrderId}", style = MaterialTheme.typography.labelSmall, color = CyanGlow)
  }
}

@Composable
private fun SignalAuditRow(entry: ModuleAuditEntryDto) {
  val fmt = remember { SimpleDateFormat("MMM dd HH:mm:ss", Locale.US) }
  TerminalCard(containerColor = ObsidianSurface, borderColor = CardBorderNavy, padding = 10.dp) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text("${entry.action} • ${entry.symbol} (${entry.side})", style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
      StatusPill(entry.status, if (entry.status.contains("FAIL") || entry.status.contains("REJ")) LossCrimson else CyanGlow)
    }
    Text(entry.detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    Text("${fmt.format(Date(entry.timestampMs))}${entry.orderId?.let { " • #$it" }.orEmpty()}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
  }
}

@Composable
private fun SignalRiskSettingsCard(
  strategy: SignalStrategyConfig,
  risk: SignalRiskConfig,
  onSave: (String, SignalTimeframe, Int, Double, Int, Double, Double, Int, Int, Double, Int, Boolean) -> Unit
) {
  var stName by remember(strategy.strategyName) { mutableStateOf(strategy.strategyName) }
  var tf by remember(strategy.timeframe) { mutableStateOf(strategy.timeframe) }
  var minConf by remember(strategy.minConfidence) { mutableStateOf(strategy.minConfidence.toString()) }
  var minRr by remember(strategy.minRiskReward) { mutableStateOf("%.1f".format(strategy.minRiskReward)) }
  var scanSec by remember(strategy.scanIntervalSeconds) { mutableStateOf(strategy.scanIntervalSeconds.toString()) }
  var notional by remember(risk.orderNotionalUsdt) { mutableStateOf("%.0f".format(risk.orderNotionalUsdt)) }
  var maxTrade by remember(risk.maxTradeAmountUsdt) { mutableStateOf("%.0f".format(risk.maxTradeAmountUsdt)) }
  var lev by remember(risk.leverage) { mutableStateOf(risk.leverage.toString()) }
  var maxOpen by remember(risk.maxOpenPositions) { mutableStateOf(risk.maxOpenPositions.toString()) }
  var maxDaily by remember(risk.maxDailyLossUsdt) { mutableStateOf("%.0f".format(risk.maxDailyLossUsdt)) }
  var cool by remember(risk.duplicateCooldownSeconds) { mutableStateOf(risk.duplicateCooldownSeconds.toString()) }
  var notif by remember(risk.notificationsEnabled) { mutableStateOf(risk.notificationsEnabled) }

  TerminalCard(containerColor = DarkNavySurface, borderColor = ElectricPurple.copy(alpha = 0.5f), padding = 14.dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Icon(Icons.Default.Tune, contentDescription = null, tint = ElectricPurple)
      Text("Signal Strategy & Risk Controls", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      SIGNAL_STRATEGIES.forEach { name ->
        val selected = stName == name
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = if (selected) ElectricPurple.copy(alpha = 0.25f) else ObsidianSurface,
          border = BorderStroke(1.dp, if (selected) ElectricPurple else CardBorderNavy),
          modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { stName = name }
            .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
          Text(name, color = if (selected) TextPrimary else TextSecondary, fontWeight = FontWeight.Bold)
        }
      }
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Order Notional ($)", notional, { notional = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Max Trade ($)", maxTrade, { maxTrade = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Leverage (x)", lev, { lev = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
      PremiumTextField("Max Open Pos", maxOpen, { maxOpen = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Min Conf (%)", minConf, { minConf = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
      PremiumTextField("Min R:R", minRr, { minRr = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Max Daily Loss ($)", maxDaily, { maxDaily = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Cooldown (sec)", cool, { cool = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    PremiumTextField("Scan Interval (sec)", scanSec, { scanSec = it }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Shield, contentDescription = null, tint = CyanGlow, modifier = Modifier.size(18.dp))
        Text("Instant Push Notifications", color = TextPrimary)
      }
      Switch(checked = notif, onCheckedChange = { notif = it })
    }
    PremiumButton(
      text = "Save & Sync Risk Controls",
      onClick = {
        onSave(
          stName,
          tf,
          minConf.toIntOrNull() ?: strategy.minConfidence,
          minRr.toDoubleOrNull() ?: strategy.minRiskReward,
          scanSec.toIntOrNull() ?: strategy.scanIntervalSeconds,
          notional.toDoubleOrNull() ?: risk.orderNotionalUsdt,
          maxTrade.toDoubleOrNull() ?: risk.maxTradeAmountUsdt,
          lev.toIntOrNull() ?: risk.leverage,
          maxOpen.toIntOrNull() ?: risk.maxOpenPositions,
          maxDaily.toDoubleOrNull() ?: risk.maxDailyLossUsdt,
          cool.toIntOrNull() ?: risk.duplicateCooldownSeconds,
          notif
        )
      },
      accentColor = ElectricPurple,
      modifier = Modifier.fillMaxWidth().testTag("signal_save_settings_btn")
    )
  }
}

@Composable
private fun SignalStatChip(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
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
