package com.example.modules.profitoptimization

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun ProfitOptimizationScreen(
  viewModel: ProfitOptimizationViewModel
) {
  val ui by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedTab by remember { mutableIntStateOf(0) }
  val tabs = listOf("Evaluate", "Trailing", "Baseline", "Missed/Rej", "Policy")

  var symbolInput by remember { mutableStateOf("SOLUSDT") }
  var unrealizedInput by remember { mutableStateOf("0.00") }

  var trSymbol by remember { mutableStateOf("SOLUSDT") }
  var trEntry by remember { mutableStateOf("100.0") }
  var trPeak by remember { mutableStateOf("105.0") }
  var trCurrentSl by remember { mutableStateOf("97.0") }
  var trInitSl by remember { mutableStateOf("97.0") }
  var trQty by remember { mutableStateOf("0.10") }

  val st = ui.state
  val daily = st.daily
  val cap = st.capital
  val base = st.baseline

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // Hero Header
    item {
      GlowHeroCard(borderColor = ProfitEmerald.copy(alpha = 0.55f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill("NET-FIRST", ProfitEmerald)
            StatusPill("SOFT TARGET", CyanGlow)
            if (daily.softTargetReached) StatusPill("TARGET HALT", WarningAmber)
          }
          if (ui.isLoading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = CyanGlow)
          }
        }
        Text(
          text = "Profit Optimization Engine",
          style = MaterialTheme.typography.headlineMedium,
          color = TextPrimary,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "Optimizes realized NET returns after fees & slippage using pullback structure, ATR/S&R stops, ≥1.5:1 net R:R, justified trailing, realized-only reinvestment & cash-baseline comparison.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          val sign = if (daily.todayRealizedNetPnlUsdt >= 0) "+" else ""
          MetricKeyValueRow(
            label = "Today Net vs Soft Target ($${"%.2f".format(daily.softTargetMinUsdt)}–$${"%.2f".format(daily.softTargetMaxUsdt)})",
            value = "$sign$${"%.4f".format(daily.todayRealizedNetPnlUsdt)} (${if (daily.softTargetReached) "STOPPED" else "OPTIONAL"})",
            valueColor = if (daily.softTargetReached) ProfitEmerald else if (daily.todayRealizedNetPnlUsdt >= 0) TextPrimary else LossCrimson
          )
          LinearProgressIndicator(
            progress = { (daily.progressPctToSoftTarget / 100.0).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier
              .fillMaxWidth()
              .height(6.dp)
              .clip(RoundedCornerShape(3.dp)),
            color = if (daily.softTargetReached) ProfitEmerald else CyanGlow,
            trackColor = ObsidianSurface
          )
          MetricKeyValueRow(
            label = "Realized-Only Equity / Reserve",
            value = "$${"%.2f".format(cap.realizedOnlyEquityUsdt)} • Res $${"%.2f".format(cap.reservedCapitalUsdt)} (${(st.config.capitalReservePct * 100).toInt()}%)",
            valueColor = CyanGlow
          )
          MetricKeyValueRow(
            label = "Deployable / Entries Today",
            value = "$${"%.2f".format(cap.deployableCapitalUsdt)} • ${daily.todayEntriesCount}/${st.config.maxEntriesPerDay}",
            valueColor = TextPrimary
          )
        }

        if (daily.blockedReason != null) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(WarningAmber.copy(alpha = 0.14f))
              .border(1.dp, WarningAmber.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
              .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(Icons.Default.Shield, contentDescription = "Entry paused", tint = WarningAmber, modifier = Modifier.size(18.dp))
            Text(daily.blockedReason, style = MaterialTheme.typography.labelSmall, color = WarningAmber)
          }
        }

        PremiumOutlinedButton(
          text = "Refresh State",
          onClick = { viewModel.refreshState() },
          leadingIcon = Icons.Default.Refresh,
          modifier = Modifier.fillMaxWidth().testTag("po_refresh_btn")
        )
      }
    }

    // Banner / Error
    if (ui.bannerMessage != null || ui.errorMessage != null) {
      item {
        val isErr = ui.errorMessage != null
        val accent = if (isErr) LossCrimson else ProfitEmerald
        TerminalCard(
          containerColor = accent.copy(alpha = 0.12f),
          borderColor = accent.copy(alpha = 0.5f),
          padding = 12.dp
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(
              if (isErr) Icons.Default.Warning else Icons.Default.CheckCircle,
              contentDescription = null,
              tint = accent,
              modifier = Modifier.size(18.dp)
            )
            Text(
              text = ui.errorMessage ?: ui.bannerMessage.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              color = TextPrimary,
              modifier = Modifier.weight(1f)
            )
          }
        }
      }
    }

    // Tab Row
    item {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        tabs.forEachIndexed { idx, label ->
          FilterChip(
            selected = selectedTab == idx,
            onClick = { selectedTab = idx },
            label = { Text(label, maxLines = 1) },
            modifier = Modifier.testTag("po_tab_$idx")
          )
        }
      }
    }

    when (selectedTab) {
      // TAB 0: Pullback / Structure / Cost Evaluation
      0 -> {
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            Text("Evaluate Pullback & Net Economics", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
              "Analyzes closed 15m + 1H candles, spread, ATR volatility spikes, higher-low structure, dynamic ATR/S&R stops, and fees + slippage.",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
            PremiumTextField(
              value = symbolInput,
              onValueChange = { symbolInput = it.uppercase() },
              label = "Spot Symbol (e.g. SOLUSDT)",
              modifier = Modifier.fillMaxWidth().testTag("po_eval_symbol")
            )
            PremiumTextField(
              value = unrealizedInput,
              onValueChange = { unrealizedInput = it },
              label = "Unrealized PnL (strictly ignored for sizing)",
              modifier = Modifier.fillMaxWidth()
            )
            PremiumButton(
              text = if (ui.isEvaluating) "Analyzing..." else "Run Net Optimization Check",
              onClick = { viewModel.evaluateSymbol(symbolInput, unrealizedInput.toDoubleOrNull() ?: 0.0) },
              enabled = !ui.isEvaluating,
              accentColor = ProfitEmerald,
              leadingIcon = Icons.AutoMirrored.Filled.TrendingUp,
              modifier = Modifier.fillMaxWidth().testTag("po_run_eval_btn")
            )
          }
        }

        val ev = st.lastEvaluation
        if (ev != null) {
          item {
            val statusColor = when (ev.status) {
              "OPTIMIZED_READY" -> ProfitEmerald
              "MISSED_SKIPPED" -> WarningAmber
              else -> LossCrimson
            }
            TerminalCard(containerColor = ObsidianSurface, borderColor = statusColor.copy(alpha = 0.6f), padding = 14.dp) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text("${ev.symbol} • Evaluation", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                StatusPill(ev.status, statusColor)
              }
              ev.reasons.forEach { reason ->
                Text("• $reason", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              }
              ev.stops?.let { stops ->
                Spacer(Modifier.height(4.dp))
                Text("Dynamic ATR / S&R Stops", style = MaterialTheme.typography.labelMedium, color = CyanGlow, fontWeight = FontWeight.Bold)
                MetricKeyValueRow("Entry / SL", "$${"%.4f".format(stops.entryPrice)} / $${"%.4f".format(stops.stopLoss)} (-${"%.2f".format(stops.stopDistancePct)}%)")
                MetricKeyValueRow("TP / Anchor", "$${"%.4f".format(stops.takeProfit)} (+${"%.2f".format(stops.targetDistancePct)}%)")
                MetricKeyValueRow("SL Anchor", stops.slAnchor)
                MetricKeyValueRow("TP Anchor", stops.tpAnchor)
              }
              ev.economics?.let { ec ->
                Spacer(Modifier.height(4.dp))
                Text("Expected Profit After Fees & Slippage", style = MaterialTheme.typography.labelMedium, color = ElectricPurple, fontWeight = FontWeight.Bold)
                MetricKeyValueRow("Notional / Qty", "$${"%.2f".format(ec.notionalUsdt)} / ${"%.5f".format(ec.quantity)}")
                MetricKeyValueRow("Entry + Exit Fees", "$${"%.5f".format(ec.entryFeeUsdt + ec.exitFeeTpUsdt)}")
                MetricKeyValueRow("Spread + Slippage", "$${"%.5f".format(ec.spreadCostUsdt + ec.slippageCostUsdt)}")
                MetricKeyValueRow("Gross vs NET Profit", "$${"%.4f".format(ec.expectedGrossProfitUsdt)} vs $${"%.4f".format(ec.expectedNetProfitUsdt)}", valueColor = if (ec.expectedNetProfitUsdt > 0) ProfitEmerald else LossCrimson)
                MetricKeyValueRow("Gross vs NET R:R", "${"%.2f".format(ec.grossRewardRiskRatio)}:1 vs ${"%.2f".format(ec.netRewardRiskRatio)}:1", valueColor = if (ec.netRewardRiskRatio >= st.config.minNetRewardRisk) ProfitEmerald else WarningAmber)
                MetricKeyValueRow("Fee Drag (% of Gross)", "${"%.1f".format(ec.feeDragPctOfGrossProfit)}%")
              }
              ev.structure?.let { str ->
                Spacer(Modifier.height(4.dp))
                Text("Pullback & Market Structure (${str.structureScore}/100)", style = MaterialTheme.typography.labelMedium, color = CyanGlow, fontWeight = FontWeight.Bold)
                MetricKeyValueRow("1H Bias / Higher Low", "${str.htf1hBias} • ${if (str.swingHigherLowConfirmed) "YES" else "NO"}")
                MetricKeyValueRow("Value Zone / Bounce", "${if (str.pullbackToValueZone) "YES" else "NO"} • ${if (str.rejectionBounceConfirmed) "YES" else "NO"}")
                MetricKeyValueRow("Spread / ATR%", "${"%.3f".format(str.spreadPct)}% • ${"%.2f".format(str.atrPct)}% (${"%.2f".format(str.atrSpikeRatio)}x)")
              }
            }
          }
        }
      }

      // TAB 1: Intelligent Trailing Stop Justification
      1 -> {
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            Text("Intelligent Trailing Protection", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
              "Holds initial SL inside noise. Activates only once unrealized NET gain ≥ ${"%.2f".format(st.config.trailingActivateAtR)}R and raised SL locks ≥ $${"%.2f".format(st.config.trailingMinLockNetUsdt)} after fees & slippage.",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
            PremiumTextField(value = trSymbol, onValueChange = { trSymbol = it.uppercase() }, label = "Symbol", modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              PremiumTextField(value = trEntry, onValueChange = { trEntry = it }, label = "Entry", modifier = Modifier.weight(1f))
              PremiumTextField(value = trPeak, onValueChange = { trPeak = it }, label = "Peak Price", modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              PremiumTextField(value = trCurrentSl, onValueChange = { trCurrentSl = it }, label = "Current SL", modifier = Modifier.weight(1f))
              PremiumTextField(value = trInitSl, onValueChange = { trInitSl = it }, label = "Initial SL", modifier = Modifier.weight(1f))
            }
            PremiumTextField(value = trQty, onValueChange = { trQty = it }, label = "Position Qty", modifier = Modifier.fillMaxWidth())
            PremiumButton(
              text = if (ui.isCheckingTrailing) "Checking..." else "Evaluate Trailing Stop",
              onClick = {
                viewModel.checkTrailing(
                  PoTrailingRequest(
                    symbol = trSymbol,
                    entryPrice = trEntry.toDoubleOrNull() ?: 0.0,
                    peakPrice = trPeak.toDoubleOrNull() ?: 0.0,
                    currentStopLoss = trCurrentSl.toDoubleOrNull() ?: 0.0,
                    initialStopLoss = trInitSl.toDoubleOrNull() ?: 0.0,
                    quantity = trQty.toDoubleOrNull() ?: 0.0
                  )
                )
              },
              enabled = !ui.isCheckingTrailing,
              accentColor = CyanGlow,
              leadingIcon = Icons.Default.Speed,
              modifier = Modifier.fillMaxWidth().testTag("po_trailing_btn")
            )
          }
        }

        val tr = st.lastTrailingEvaluation
        if (tr != null) {
          item {
            val col = if (tr.justified) ProfitEmerald else WarningAmber
            TerminalCard(containerColor = ObsidianSurface, borderColor = col.copy(alpha = 0.55f), padding = 14.dp) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text("${tr.symbol} • Trailing Decision", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                StatusPill(tr.action, col)
              }
              Text(tr.reason, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              MetricKeyValueRow("Current NET R / Costs", "${"%.2f".format(tr.currentNetR)}R • $${"%.4f".format(tr.estimatedRoundTripCostsUsdt)}")
              MetricKeyValueRow("Current SL → Rec SL", "$${"%.4f".format(tr.currentStopLoss)} → $${"%.4f".format(tr.recommendedStopLoss)}", valueColor = col)
              MetricKeyValueRow("Locked NET at New SL", "+$${"%.4f".format(tr.lockedNetProfitAtNewSlUsdt)}", valueColor = if (tr.lockedNetProfitAtNewSlUsdt > 0) ProfitEmerald else TextMuted)
            }
          }
        }
      }

      // TAB 2: No-Trade Baseline Comparison
      2 -> {
        item {
          val vColor = when (base.verdict) {
            "OUTPERFORMING_NO_TRADE" -> ProfitEmerald
            "UNDERPERFORMING_NO_TRADE" -> LossCrimson
            else -> CyanGlow
          }
          GlowHeroCard(borderColor = vColor.copy(alpha = 0.55f)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text("Strategy vs No-Trade Baseline", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
              StatusPill(base.verdict.replace("_", " "), vColor)
            }
            Text(base.summary, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            MetricKeyValueRow("No-Trade Cash Baseline", "$${"%.2f".format(base.noTradeBaselineEquityUsdt)} ($0.00 PnL)")
            MetricKeyValueRow("Strategy Realized Equity", "$${"%.4f".format(base.strategyEndingEquityUsdt)}", valueColor = vColor)
            MetricKeyValueRow("Net Alpha vs Cash", "${if (base.netAlphaUsdt >= 0) "+" else ""}$${"%.4f".format(base.netAlphaUsdt)} (${"%.2f".format(base.netAlphaPct)}%)", valueColor = vColor)
            MetricKeyValueRow("Trades / Win Rate", "${base.totalTrades} (${base.winningTrades}W / ${base.losingTrades}L) • ${"%.1f".format(base.winRatePct)}%")
            MetricKeyValueRow("Profit Factor / Expectancy", "${"%.2f".format(base.profitFactor)} • $${"%.4f".format(base.expectancyNetUsdt)}")
            MetricKeyValueRow("Max Drawdown / Risk-Adj Ratio", "$${"%.4f".format(base.maxDrawdownUsdt)} • ${"%.2f".format(base.riskAdjustedRatio)}x")
            MetricKeyValueRow("Total Fees / Slippage Paid", "$${"%.4f".format(base.totalFeesPaidUsdt)} / $${"%.4f".format(base.totalSlippagePaidUsdt)}")
            MetricKeyValueRow("Fee Drag (% of Gross Wins)", "${"%.1f".format(base.feeDragPctOfGrossWins)}%")
          }
        }

        if (st.closedTrades.isNotEmpty()) {
          items(st.closedTrades.take(25), key = { it.id }) { trade ->
            TerminalCard(containerColor = ObsidianSurface, borderColor = CardBorderNavy, padding = 12.dp) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(trade.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                Text(
                  "${if (trade.realizedNetPnlUsdt >= 0) "+" else ""}$${"%.4f".format(trade.realizedNetPnlUsdt)} NET",
                  style = MaterialTheme.typography.labelMedium,
                  color = if (trade.realizedNetPnlUsdt >= 0) ProfitEmerald else LossCrimson,
                  fontWeight = FontWeight.Bold
                )
              }
              MetricKeyValueRow("Gross / Costs", "$${"%.4f".format(trade.realizedGrossPnlUsdt)} / $${"%.4f".format(trade.totalCostsUsdt)}")
              MetricKeyValueRow("Expected vs Realized Var", "$${"%.4f".format(trade.expectedNetProfitUsdt)} (Δ $${"%.4f".format(trade.slippageVarianceUsdt)})")
            }
          }
        }
      }

      // TAB 3: Missed Opportunities & Rejected Trades
      3 -> {
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            Text("Missed & Rejected Opportunity Report", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
              "Tracks both rejected setups (wide spread, high volatility, weak pullback, low net R:R) and valid setups intentionally skipped due to soft daily target or cooldown.",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
            MetricKeyValueRow("Missed (Intentional Skips)", "${st.missedOpportunities.size}", valueColor = WarningAmber)
            MetricKeyValueRow("Rejected (Quality/Risk Gates)", "${st.rejectedOpportunities.size}", valueColor = LossCrimson)
            PremiumOutlinedButton(
              text = if (ui.isUpdatingFollowUps) "Refreshing..." else "Refresh Counterfactual Prices ($10 ref)",
              onClick = { viewModel.refreshFollowUps() },
              enabled = !ui.isUpdatingFollowUps,
              leadingIcon = Icons.Default.Refresh,
              modifier = Modifier.fillMaxWidth().testTag("po_followup_btn")
            )
          }
        }

        val combined = (st.missedOpportunities + st.rejectedOpportunities).sortedByDescending { it.recordedAtMs }.take(40)
        if (combined.isEmpty()) {
          item {
            TerminalCard(containerColor = ObsidianSurface, borderColor = CardBorderNavy, padding = 14.dp) {
              Text("No missed or rejected opportunities logged yet. Run an evaluation to populate.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
          }
        } else {
          items(combined, key = { it.id }) { opp ->
            val col = if (opp.category == "MISSED") WarningAmber else LossCrimson
            TerminalCard(containerColor = ObsidianSurface, borderColor = col.copy(alpha = 0.45f), padding = 12.dp) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(opp.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                StatusPill(opp.category, col)
              }
              Text(opp.codes.joinToString(" • "), style = MaterialTheme.typography.labelSmall, color = col)
              opp.reasons.take(2).forEach { r ->
                Text("• $r", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
              }
              MetricKeyValueRow("Ref Price", "$${"%.4f".format(opp.referencePrice)}")
              opp.hypotheticalNetOutcomeUsdt?.let { hyp ->
                MetricKeyValueRow(
                  "Counterfactual Net ($10 ref)",
                  "${if (hyp >= 0) "+" else ""}$${"%.4f".format(hyp)} (now $${"%.4f".format(opp.followUpPrice ?: 0.0)})",
                  valueColor = if (hyp >= 0) ProfitEmerald else TextMuted
                )
              }
            }
          }
        }
      }

      // TAB 4: Configurable Reserve & Policy Rules
      4 -> {
        item {
          PoPolicyEditorCard(
            config = st.config,
            startingBase = st.startingCapitalBaseUsdt,
            isSaving = ui.isSavingConfig,
            onSave = { viewModel.updateConfig(it) }
          )
        }
      }
    }

    item { Spacer(Modifier.height(20.dp)) }
  }
}

@Composable
private fun PoPolicyEditorCard(
  config: PoConfigDto,
  startingBase: Double,
  isSaving: Boolean,
  onSave: (PoUpdateConfigRequest) -> Unit
) {
  var reservePct by remember(config.capitalReservePct) { mutableStateOf("${"%.0f".format(config.capitalReservePct * 100)}") }
  var softMin by remember(config.dailyTargetMinUsdt) { mutableStateOf("${"%.2f".format(config.dailyTargetMinUsdt)}") }
  var softMax by remember(config.dailyTargetMaxUsdt) { mutableStateOf("${"%.2f".format(config.dailyTargetMaxUsdt)}") }
  var stopOnTarget by remember(config.stopAfterSoftTargetReached) { mutableStateOf(config.stopAfterSoftTargetReached) }
  var maxSpread by remember(config.maxSpreadPct) { mutableStateOf("${"%.2f".format(config.maxSpreadPct)}") }
  var maxAtr by remember(config.maxAtrPct) { mutableStateOf("${"%.2f".format(config.maxAtrPct)}") }
  var trailR by remember(config.trailingActivateAtR) { mutableStateOf("${"%.2f".format(config.trailingActivateAtR)}") }
  var cooldownMin by remember(config.cooldownAfterLossMinutes) { mutableStateOf("${config.cooldownAfterLossMinutes}") }
  var baseCap by remember(startingBase) { mutableStateOf("${"%.2f".format(startingBase)}") }

  TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
    Text("Optimization Policy (Hard-Clamped)", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    Text(
      "Server enforces min NET R:R ≥ 1.5:1, reserve 5%–50%, realized-only reinvestment, and zero loss-recovery sizing.",
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(value = baseCap, onValueChange = { baseCap = it }, label = "Base Capital ($)", modifier = Modifier.weight(1f))
      PremiumTextField(value = reservePct, onValueChange = { reservePct = it }, label = "Reserve (%)", modifier = Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(value = softMin, onValueChange = { softMin = it }, label = "Soft Target Min ($)", modifier = Modifier.weight(1f))
      PremiumTextField(value = softMax, onValueChange = { softMax = it }, label = "Soft Target Max ($)", modifier = Modifier.weight(1f))
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text("Stop New Entries at Soft Target", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
        Text("Never chase target after reaching it", style = MaterialTheme.typography.labelSmall, color = TextMuted)
      }
      Switch(checked = stopOnTarget, onCheckedChange = { stopOnTarget = it })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(value = maxSpread, onValueChange = { maxSpread = it }, label = "Max Spread (%)", modifier = Modifier.weight(1f))
      PremiumTextField(value = maxAtr, onValueChange = { maxAtr = it }, label = "Max ATR (%)", modifier = Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(value = trailR, onValueChange = { trailR = it }, label = "Trail Start (R net)", modifier = Modifier.weight(1f))
      PremiumTextField(value = cooldownMin, onValueChange = { cooldownMin = it }, label = "Loss Cooldown (m)", modifier = Modifier.weight(1f))
    }
    PremiumButton(
      text = if (isSaving) "Saving..." else "Save Optimization Policy",
      onClick = {
        onSave(
          PoUpdateConfigRequest(
            startingCapitalBaseUsdt = baseCap.toDoubleOrNull(),
            capitalReservePct = reservePct.toDoubleOrNull()?.div(100.0),
            dailyTargetMinUsdt = softMin.toDoubleOrNull(),
            dailyTargetMaxUsdt = softMax.toDoubleOrNull(),
            stopAfterSoftTargetReached = stopOnTarget,
            maxSpreadPct = maxSpread.toDoubleOrNull(),
            maxAtrPct = maxAtr.toDoubleOrNull(),
            trailingActivateAtR = trailR.toDoubleOrNull(),
            cooldownAfterLossMinutes = cooldownMin.toIntOrNull()
          )
        )
      },
      enabled = !isSaving,
      accentColor = ElectricPurple,
      modifier = Modifier.fillMaxWidth().testTag("po_save_policy_btn")
    )
  }
}
