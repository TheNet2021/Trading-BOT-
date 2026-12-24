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
import androidx.compose.material.icons.filled.Psychology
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
import com.example.modules.autonomousengine.AutonomousEngineUiState
import com.example.modules.capitalprotection.CapitalProtectionUiState
import com.example.modules.marketintelligence.MarketIntelligenceUiState
import com.example.modules.profitoptimization.ProfitOptimizationUiState
import com.example.modules.selflearning.SelfLearningUiState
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
  autonomousState: AutonomousEngineUiState = AutonomousEngineUiState(),
  marketIntelState: MarketIntelligenceUiState = MarketIntelligenceUiState(),
  capitalProtectionState: CapitalProtectionUiState = CapitalProtectionUiState(),
  profitOptimizationState: ProfitOptimizationUiState = ProfitOptimizationUiState(),
  selfLearningState: SelfLearningUiState = SelfLearningUiState(),
  onOpenMainTrading: () -> Unit,
  onOpenQuickTrading: () -> Unit,
  onOpenSignalTrading: () -> Unit,
  onOpenMicroGrowth: () -> Unit = {},
  onOpenAutonomousEngine: () -> Unit = {},
  onOpenMarketIntelligence: () -> Unit = {},
  onOpenCapitalProtection: () -> Unit = {},
  onOpenProfitOptimization: () -> Unit = {},
  onOpenSelfLearning: () -> Unit = {}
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
          StatusPill("9 ISOLATED MODULES", CyanGlow)
          StatusPill("ZERO CROSS-MIXING", ProfitEmerald)
        }
        Text(
          text = "Trading Center",
          style = MaterialTheme.typography.headlineMedium,
          color = TextPrimary,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "Launch Main Trading, AI Quick Trading, AI Signal Trading, AI Micro Capital Growth, or the backend-driven Autonomous AI Trading Engine.",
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

    // 5. Autonomous AI Trading Engine (Backend-Only Persistent State Machine — Spot Only)
    item {
      val aAcc = autonomousState.account
      val aSt = autonomousState.state
      val modeColor = when (aSt.controlMode) {
        "RUNNING" -> ProfitEmerald
        "EMERGENCY_STOP" -> WarningAmber
        else -> CyanGlow
      }
      TradingModuleCard(
        title = "Autonomous AI Trading Engine",
        subtitle = "Fully autonomous REAL Binance Spot engine with persistent backend state machine, idempotent execution IDs, OCO verification, restart recovery, and START / STOP / EMERGENCY STOP controls.",
        icon = Icons.Default.Psychology,
        accentColor = modeColor,
        badges = listOf(
          aSt.controlMode to modeColor,
          "SPOT ONLY" to CyanGlow,
          aSt.lifecycleState to ElectricPurple
        ),
        metrics = listOf(
          "Available USDT (Spot)" to if (aAcc.connected) "$${"%.2f".format(aAcc.availableUsdt)}" else "Not Connected",
          "Lifecycle / Active" to "${aSt.lifecycleState} • ${if (aSt.activePosition != null) "1/1" else "0/1"}",
          "Closed / Win Rate" to "${aSt.stats.totalTrades} • ${"%.1f".format(aSt.stats.winRatePct)}%"
        ),
        actionLabel = "Open Autonomous Engine",
        testTag = "trading_center_open_autonomous",
        onClick = onOpenAutonomousEngine
      )
    }

    // 6. AI Market Intelligence Engine (Read-Only Spot Scanner -> Independent Risk Engine)
    item {
      val miScan = marketIntelState.state.lastScan
      TradingModuleCard(
        title = "AI Market Intelligence",
        subtitle = "Read-only 5m/15m/1H/4H closed-candle Spot scanner. Detects breakouts, pullbacks, bull traps, anomalies & calibrated confidence — sends candidates to the Risk Engine only.",
        icon = Icons.Default.Radar,
        accentColor = CyanGlow,
        badges = listOf(
          "READ-ONLY SCANNER" to CyanGlow,
          "SPOT ONLY" to ProfitEmerald,
          "${miScan?.eligibleCount ?: 0} ELIGIBLE" to if ((miScan?.eligibleCount ?: 0) > 0) ProfitEmerald else TextMuted
        ),
        metrics = listOf(
          "Universe / Analyzed" to "${miScan?.universeTotal ?: 0} / ${miScan?.deepAnalyzedCount ?: 0}",
          "Best Candidate" to (miScan?.bestCandidateSymbol ?: "Run scan"),
          "Risk Handoffs" to "${marketIntelState.state.riskHandoffs.size}"
        ),
        actionLabel = "Open Market Intelligence",
        testTag = "trading_center_open_market_intelligence",
        onClick = onOpenMarketIntelligence
      )
    }

    // 7. Capital Protection & Risk Management Engine (REAL Binance Spot Only)
    item {
      val cpDaily = capitalProtectionState.state.daily
      val cpColor = if (cpDaily.dailyLossLimitReached) WarningAmber else ProfitEmerald
      TradingModuleCard(
        title = "Capital Protection Engine",
        subtitle = "Strict Spot 1x risk guard for ~$4.50 capital: 1% target / 2% ceiling, $0.09 daily loss cap, live Binance filter checks, explicit INSUFFICIENT_CAPITAL, verified OCO protection & reconciliation.",
        icon = Icons.Default.Shield,
        accentColor = cpColor,
        badges = listOf(
          "SPOT 1x ONLY" to CyanGlow,
          (if (cpDaily.dailyLossLimitReached) "DAILY HALT" else "GUARD ACTIVE") to cpColor,
          "${cpDaily.todayEntriesCount}/2 TODAY" to ElectricPurple
        ),
        metrics = listOf(
          "Daily Loss Cap" to "$${"%.2f".format(cpDaily.effectiveDailyLossLimitUsdt)} (Today: ${if (cpDaily.todayRealizedNetPnlUsdt >= 0) "+" else ""}$${"%.4f".format(cpDaily.todayRealizedNetPnlUsdt)})",
          "Protected Pos" to (capitalProtectionState.state.activePosition?.symbol ?: "None (0/1)"),
          "Last Evaluation" to (capitalProtectionState.state.lastEvaluation?.decisionCode ?: "Ready")
        ),
        actionLabel = "Open Capital Protection",
        testTag = "trading_center_open_capital_protection",
        onClick = onOpenCapitalProtection
      )
    }

    // 8. Profit Optimization Engine (Risk-Adjusted NET Spot Performance)
    item {
      val poDaily = profitOptimizationState.state.daily
      val poBase = profitOptimizationState.state.baseline
      val poAccent = if (poBase.netAlphaUsdt >= 0) ProfitEmerald else WarningAmber
      TradingModuleCard(
        title = "Profit Optimization Engine",
        subtitle = "Net-after-fees optimization: confirmed pullbacks, dynamic ATR/S&R stops, ≥1.5:1 net R:R, justified trailing, $0.10–$0.20 optional soft target, realized-only reinvestment & no-trade baseline.",
        icon = Icons.AutoMirrored.Filled.TrendingUp,
        accentColor = poAccent,
        badges = listOf(
          "NET-FIRST" to ProfitEmerald,
          (if (poDaily.softTargetReached) "TARGET HALT" else "SOFT $0.10-$0.20") to if (poDaily.softTargetReached) WarningAmber else CyanGlow,
          "${(profitOptimizationState.state.config.capitalReservePct * 100).toInt()}% RESERVE" to ElectricPurple
        ),
        metrics = listOf(
          "Net Alpha vs Cash" to "${if (poBase.netAlphaUsdt >= 0) "+" else ""}$${"%.4f".format(poBase.netAlphaUsdt)} (${poBase.verdict.replace("_", " ")})",
          "Today Net / Entries" to "${if (poDaily.todayRealizedNetPnlUsdt >= 0) "+" else ""}$${"%.4f".format(poDaily.todayRealizedNetPnlUsdt)} • ${poDaily.todayEntriesCount}/${profitOptimizationState.state.config.maxEntriesPerDay}",
          "Missed / Rejected" to "${profitOptimizationState.state.missedOpportunities.size} / ${profitOptimizationState.state.rejectedOpportunities.size}"
        ),
        actionLabel = "Open Profit Optimization",
        testTag = "trading_center_open_profit_optimization",
        onClick = onOpenProfitOptimization
      )
    }

    // 9. AI Self-Learning & Strategy Evaluation Engine
    item {
      val slSt = selfLearningState.state
      val slRep = slSt.lastLearningReport
      TradingModuleCard(
        title = "AI Self-Learning Engine",
        subtitle = "Learns from completed trades, flags recurring mistakes & weak regimes, runs walk-forward OOS tests with fees/spread/slippage, locks risk limits from AI & supports rollback.",
        icon = Icons.Default.Psychology,
        accentColor = ElectricPurple,
        badges = listOf(
          "PROD ${slSt.productionVersionId}" to ProfitEmerald,
          "NO AUTO-DEPLOY" to WarningAmber,
          "AI LOCKED" to CyanGlow
        ),
        metrics = listOf(
          "Journal Trades / Versions" to "${slSt.tradeJournal.size} • ${slSt.versions.size} versions",
          "Profit Factor / Win Rate" to "${"%.2f".format(slRep?.overall?.profitFactor ?: 0.0)} • ${"%.1f".format(slRep?.overall?.winRatePct ?: 0.0)}%",
          "Mistakes / Weak Segments" to "${slRep?.recurringMistakes?.size ?: 0} / ${slRep?.underperformingSegments?.size ?: 0}"
        ),
        actionLabel = "Open Self-Learning Engine",
        testTag = "trading_center_open_self_learning",
        onClick = onOpenSelfLearning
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
