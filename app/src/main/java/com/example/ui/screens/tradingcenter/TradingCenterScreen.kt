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
import androidx.compose.material.icons.automirrored.filled.TrendingUp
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
import com.example.modules.microgrowth.MicroGrowthUiState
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
  microGrowthState: MicroGrowthUiState = MicroGrowthUiState(),
  onOpenMainTrading: () -> Unit,
  onOpenQuickTrading: () -> Unit,
  onOpenSignalTrading: () -> Unit,
  onOpenMicroGrowth: () -> Unit = {}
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
          StatusPill("4 ISOLATED MODULES", CyanGlow)
          StatusPill("ZERO CROSS-MIXING", ProfitEmerald)
        }
        Text(
          text = "Trading Center",
          style = MaterialTheme.typography.headlineMedium,
          color = TextPrimary,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "Launch Main Trading (existing core), AI Quick Trading, AI Signal Trading, or AI Micro Capital Growth Engine. Each module keeps its own balances, positions, settings, and trade history.",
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

    // 2. AI Quick Trading (New — Real Binance Mainnet Timed Futures)
    item {
      val qAcc = quickState.account
      val qReady = qAcc.connected && qAcc.isMainnet && qAcc.futuresEnabled && qAcc.withdrawalsDisabled
      TradingModuleCard(
        title = "AI Quick Trading",
        subtitle = "Real timed 1m / 2m / 5m LONG & SHORT USD-M Futures positions on Binance Mainnet with live candles, AI direction analysis, and expiry auto-close.",
        icon = Icons.Default.Bolt,
        accentColor = if (qReady) ProfitEmerald else WarningAmber,
        badges = listOf(
          "BINANCE MAINNET" to if (qReady) ProfitEmerald else WarningAmber,
          "TIMED FUTURES" to CyanGlow,
          (if (quickState.config.autoTradeEnabled) "AUTO ON" else "MANUAL") to if (quickState.config.autoTradeEnabled) ProfitEmerald else TextMuted
        ),
        metrics = listOf(
          "Available USDT (Real)" to if (qAcc.connected) "$${"%.2f".format(qAcc.availableUsdt)}" else "Not Connected",
          "Active (Max 1) / Win Rate" to "${if (quickState.activePosition != null) "1/1" else "0/1"} • ${"%.1f".format(quickState.stats.winRatePct)}%",
          "Net Realized (After Fees)" to "${if (quickState.stats.netProfitAfterFeesUsdt >= 0) "+" else ""}$${"%.2f".format(quickState.stats.netProfitAfterFeesUsdt)}"
        ),
        actionLabel = "Open AI Quick Trading",
        testTag = "trading_center_open_quick",
        onClick = onOpenQuickTrading
      )
    }

    // 3. AI Signal Trading (New — Real Binance Mainnet Scanner & Execution)
    item {
      val sAcc = signalState.account
      val sReady = sAcc.connected && sAcc.isMainnet && sAcc.futuresEnabled && sAcc.withdrawalsDisabled
      TradingModuleCard(
        title = "AI Signal Trading",
        subtitle = "Independent multi-pair scanner with BUY/SELL alerts, verified Binance SL/TP orders, continuous monitoring & exact realized PnL.",
        icon = Icons.Default.Radar,
        accentColor = if (sReady) CyanGlow else WarningAmber,
        badges = listOf(
          "BINANCE MAINNET" to if (sReady) ProfitEmerald else WarningAmber,
          signalState.strategyConfig.timeframe.label.uppercase() to CyanGlow,
          (if (signalState.strategyConfig.autoTradeEnabled) "AUTO ON" else "MANUAL") to if (signalState.strategyConfig.autoTradeEnabled) ProfitEmerald else TextMuted
        ),
        metrics = listOf(
          "Available USDT (Real)" to if (sAcc.connected) "$${"%.2f".format(sAcc.availableUsdt)}" else "Not Connected",
          "Signals / Open Pos" to "$activeSignalsCount actionable • ${signalState.openPositions.size}/${signalState.riskConfig.maxOpenPositions}",
          "Net Realized / Win Rate" to "${if (signalState.stats.netProfitAfterFeesUsdt >= 0) "+" else ""}$${"%.2f".format(signalState.stats.netProfitAfterFeesUsdt)} • ${"%.1f".format(signalState.stats.winRatePct)}%"
        ),
        actionLabel = "Open AI Signal Trading",
        testTag = "trading_center_open_signal",
        onClick = onOpenSignalTrading
      )
    }

    // 4. AI Micro Capital Growth Engine (New — Real Binance Spot Only)
    item {
      val mAcc = microGrowthState.account
      val mSt = microGrowthState.state
      val mReady = mAcc.connected && mAcc.isMainnet && mAcc.spotEnabled && mAcc.withdrawalsDisabled && mAcc.blockerReason == null
      val mToday = mSt.stats.todayRealizedNetPnlUsdt
      val mSign = if (mToday >= 0.0) "+" else ""
      TradingModuleCard(
        title = "AI Micro Capital Growth",
        subtitle = "Real Binance Spot-only engine for micro USDT balances (no leverage/borrowing). Enforces 1H+15M confluence, net fees/spread/slippage, ≥1.5:1 NET R:R, native OCO SL/TP & strict daily limits.",
        icon = Icons.AutoMirrored.Filled.TrendingUp,
        accentColor = if (mReady) ProfitEmerald else WarningAmber,
        badges = listOf(
          "SPOT ONLY" to CyanGlow,
          "MAINNET" to if (mReady) ProfitEmerald else WarningAmber,
          (if (mSt.config.autoTradeEnabled) "AUTO ON" else "MANUAL") to if (mSt.config.autoTradeEnabled) ProfitEmerald else TextMuted
        ),
        metrics = listOf(
          "Available USDT (Spot)" to if (mAcc.connected) "$${"%.2f".format(mAcc.availableUsdt)}" else "Not Connected",
          "Today Net / Entries" to "$mSign$${"%.4f".format(mToday)} • ${mSt.stats.todayEntriesCount}/${mSt.config.maxEntriesPerDay}",
          "Open Pos / Win Rate" to "${if (mSt.activePosition != null) "1/1" else "0/1"} • ${"%.1f".format(mSt.stats.winRatePct)}%"
        ),
        actionLabel = "Open Micro Growth Engine",
        testTag = "trading_center_open_micro_growth",
        onClick = onOpenMicroGrowth
      )
    }

    // Real-money safety & isolation guarantee notice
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
          Icon(Icons.Default.Shield, contentDescription = "Security and isolation", tint = ProfitEmerald, modifier = Modifier.size(20.dp))
          Text(
            text = "All authenticated orders route through your secure backend with Binance Mainnet keys (withdrawals disabled). Quick Trading uses timed USD-M Futures LONG/SHORT positions (not binary options). Positions, trade histories, and risk limits are tracked separately per module.",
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
