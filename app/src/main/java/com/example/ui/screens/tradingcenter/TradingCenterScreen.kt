package com.example.ui.screens.tradingcenter

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.modules.quicktrading.QuickTradingUiState
import com.example.modules.signaltrading.SignalAction
import com.example.modules.signaltrading.SignalTradingUiState
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumButton
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun TradingCenterScreen(
  mainTradingMode: String,
  mainEngineRunning: Boolean,
  mainPositionsCount: Int,
  quickState: QuickTradingUiState,
  signalState: SignalTradingUiState,
  onOpenMainTrading: () -> Unit,
  onOpenQuickTrading: () -> Unit,
  onOpenSignalTrading: () -> Unit
) {
  val activeSignalsCount = signalState.signals.count { it.action != SignalAction.HOLD }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      GlowHeroCard(borderColor = ElectricPurple.copy(alpha = 0.55f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          StatusPill("3 ISOLATED MODULES", CyanGlow)
          StatusPill("ZERO CROSS-MIXING", ProfitEmerald)
        }
        Text(
          text = "Trading Center",
          style = MaterialTheme.typography.headlineMedium,
          color = TextPrimary,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "Launch Main Trading (existing core), AI Quick Trading, or AI Signal Trading. Each module keeps its own balances, positions, settings, and trade history.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary
        )
      }
    }

    // 1. Main Trading (Existing — 100% untouched)
    item {
      TradingModuleCard(
        title = "Main Trading",
        subtitle = "Existing USD-M Futures terminal, orderbook, Binance execution & AI engine (unchanged core).",
        icon = Icons.Default.CandlestickChart,
        accentColor = ElectricPurple,
        badges = listOf(
          "EXISTING CORE" to ElectricPurple,
          mainTradingMode.uppercase() to if (mainTradingMode.equals("LIVE", true)) WarningAmber else ProfitEmerald,
          (if (mainEngineRunning) "AI ACTIVE" else "READY") to if (mainEngineRunning) ProfitEmerald else TextMuted
        ),
        metrics = listOf(
          "Open Positions" to "$mainPositionsCount",
          "Isolation" to "Separate Binance & Room state"
        ),
        actionLabel = "Open Main Trading",
        testTag = "trading_center_open_main",
        onClick = onOpenMainTrading
      )
    }

    // 2. AI Quick Trading (New — Simulation Mode)
    item {
      TradingModuleCard(
        title = "AI Quick Trading",
        subtitle = "Quotex-inspired 1m / 2m / 5m UP & DOWN module with live candles, AI direction gauge, and countdown settlement.",
        icon = Icons.Default.Bolt,
        accentColor = WarningAmber,
        badges = listOf(
          "NEW" to CyanGlow,
          "SIMULATION MODE" to WarningAmber,
          (if (quickState.config.autoTradeEnabled) "AUTO ON" else "MANUAL") to if (quickState.config.autoTradeEnabled) ProfitEmerald else TextMuted
        ),
        metrics = listOf(
          "Virtual Balance" to "$${"%.2f".format(quickState.config.balanceUsdt)}",
          "Active / Win Rate" to "${quickState.activeTrades.size} active • ${"%.1f".format(quickState.stats.winRatePct)}%",
          "Net Sim PnL" to "${if (quickState.stats.netPnlUsdt >= 0) "+" else ""}$${"%.2f".format(quickState.stats.netPnlUsdt)}"
        ),
        actionLabel = "Open AI Quick Trading",
        testTag = "trading_center_open_quick",
        onClick = onOpenQuickTrading
      )
    }

    // 3. AI Signal Trading (New — Fast Scanner + Optional Binance Read-Only Execution)
    item {
      val sigMode = signalState.strategyConfig.executionMode
      val sigModeColor = if (sigMode.isRealBinance) CyanGlow else WarningAmber
      TradingModuleCard(
        title = "AI Signal Trading",
        subtitle = "Independent multi-pair scanner with BUY/SELL alerts, Entry/SL/TP targets, live position tracking & optional Binance execution.",
        icon = Icons.Default.Radar,
        accentColor = CyanGlow,
        badges = listOf(
          "NEW" to ElectricPurple,
          sigMode.badge to sigModeColor,
          signalState.strategyConfig.timeframe.label.uppercase() to CyanGlow
        ),
        metrics = listOf(
          "Active Signals" to "$activeSignalsCount actionable (${signalState.scannedPairsCount} scanned)",
          "Open Positions" to "${signalState.openPositions.size}/${signalState.riskConfig.maxOpenPositions}",
          "Sim Balance / Win Rate" to "$${"%.0f".format(signalState.riskConfig.virtualBalanceUsdt)} • ${"%.1f".format(signalState.stats.winRatePct)}%"
        ),
        actionLabel = "Open AI Signal Trading",
        testTag = "trading_center_open_signal",
        onClick = onOpenSignalTrading
      )
    }

    // Isolation guarantee notice
    item {
      TerminalCard(
        containerColor = ObsidianSurface,
        borderColor = CardBorderNavy,
        padding = 12.dp
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          Icon(Icons.Default.Shield, contentDescription = null, tint = ProfitEmerald, modifier = Modifier.size(20.dp))
          Text(
            text = "Simulation trades are always labeled SIMULATION and never represented as real exchange fills. Balances, settings, and histories are stored separately for each module.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

@Composable
private fun TradingModuleCard(
  title: String,
  subtitle: String,
  icon: ImageVector,
  accentColor: Color,
  badges: List<Pair<String, Color>>,
  metrics: List<Pair<String, String>>,
  actionLabel: String,
  testTag: String,
  onClick: () -> Unit
) {
  TerminalCard(
    containerColor = DarkNavySurface,
    borderColor = accentColor.copy(alpha = 0.5f),
    padding = 16.dp,
    onClick = onClick,
    modifier = Modifier.testTag(testTag)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Box(
        modifier = Modifier
          .size(48.dp)
          .clip(CircleShape)
          .background(accentColor.copy(alpha = 0.16f))
          .border(1.dp, accentColor.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center
      ) {
        Icon(icon, contentDescription = title, tint = accentColor, modifier = Modifier.size(24.dp))
      }
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleLarge,
          color = TextPrimary,
          fontWeight = FontWeight.Bold
        )
        Row(
          modifier = Modifier.padding(top = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          badges.forEach { (label, color) ->
            StatusPill(label, color)
          }
        }
      }
    }

    Text(
      text = subtitle,
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary
    )

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ObsidianSurface)
        .border(1.dp, CardBorderNavy, RoundedCornerShape(12.dp))
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      metrics.forEach { (k, v) ->
        MetricKeyValueRow(label = k, value = v, valueColor = TextPrimary)
      }
    }

    PremiumButton(
      text = actionLabel,
      onClick = onClick,
      accentColor = accentColor,
      leadingIcon = Icons.AutoMirrored.Filled.ArrowForward,
      modifier = Modifier.fillMaxWidth()
    )
  }
}
