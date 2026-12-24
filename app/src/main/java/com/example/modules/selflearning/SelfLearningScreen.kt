package com.example.modules.selflearning

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
fun SelfLearningScreen(
  viewModel: SelfLearningViewModel
) {
  val ui by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedTab by remember { mutableIntStateOf(0) }
  val tabs = listOf("Report", "Mistakes", "Walk-Forward", "Versions", "Journal")

  var wfSymbol by remember { mutableStateOf("SOLUSDT") }
  var selectedCandidateId by remember { mutableStateOf("") }
  var newLabel by remember { mutableStateOf("") }
  var newRsiMax by remember { mutableStateOf("64") }
  var newAtrStop by remember { mutableStateOf("1.6") }
  var newAtrTarget by remember { mutableStateOf("3.5") }
  var newMinVol by remember { mutableStateOf("1.0") }

  var pendingPromoteId by remember { mutableStateOf<String?>(null) }
  var pendingRollbackId by remember { mutableStateOf<String?>(null) }

  val st = ui.state
  val report = st.lastLearningReport
  val prodVersion = st.versions.find { it.versionId == st.productionVersionId }

  if (pendingPromoteId != null) {
    AlertDialog(
      onDismissRequest = { pendingPromoteId = null },
      containerColor = DarkNavySurface,
      title = { Text("Promote Validated Strategy?", color = TextPrimary) },
      text = {
        Text(
          "Promote $pendingPromoteId to PRODUCTION? Only strategies that passed walk-forward OOS GENUINE_IMPROVEMENT validation are permitted.",
          color = TextSecondary
        )
      },
      confirmButton = {
        TextButton(onClick = {
          val id = pendingPromoteId!!
          pendingPromoteId = null
          viewModel.promoteVersion(id)
        }) { Text("Promote", color = ProfitEmerald) }
      },
      dismissButton = {
        TextButton(onClick = { pendingPromoteId = null }) { Text("Cancel", color = TextSecondary) }
      }
    )
  }

  if (pendingRollbackId != null) {
    AlertDialog(
      onDismissRequest = { pendingRollbackId = null },
      containerColor = DarkNavySurface,
      title = { Text("Rollback Production Strategy?", color = TextPrimary) },
      text = { Text("Restore $pendingRollbackId as the active PRODUCTION strategy version?", color = TextSecondary) },
      confirmButton = {
        TextButton(onClick = {
          val id = pendingRollbackId!!
          pendingRollbackId = null
          viewModel.rollbackVersion(id)
        }) { Text("Rollback", color = WarningAmber) }
      },
      dismissButton = {
        TextButton(onClick = { pendingRollbackId = null }) { Text("Cancel", color = TextSecondary) }
      }
    )
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // Hero Card
    item {
      GlowHeroCard(borderColor = ElectricPurple.copy(alpha = 0.55f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill("PROD ${st.productionVersionId}", ProfitEmerald)
            StatusPill("AI LOCKED", CyanGlow)
            StatusPill("NO AUTO-DEPLOY", WarningAmber)
          }
          if (ui.isLoading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = CyanGlow)
        }
        Text(
          text = "AI Self-Learning & Evaluation",
          style = MaterialTheme.typography.headlineMedium,
          color = TextPrimary,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "Learns from completed trades, flags recurring mistakes & weak market regimes, validates strategy candidates with walk-forward out-of-sample tests, and enforces rollback safety.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary
        )
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianSurface)
            .border(1.dp, CyanGlow.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Icon(Icons.Default.Lock, contentDescription = "Risk limits locked", tint = CyanGlow, modifier = Modifier.size(18.dp))
          Text(
            "Immutable safety: AI cannot modify risk limits (max 2%/trade, 2%/day, 1x Spot) or execute arbitrary code.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
        }
        MetricKeyValueRow("Logged Trades / Versions", "${st.tradeJournal.size} • ${st.versions.size} versions")
        MetricKeyValueRow("Active Production Config", prodVersion?.label ?: st.productionVersionId, valueColor = ProfitEmerald)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PremiumOutlinedButton(
            text = "Refresh",
            onClick = { viewModel.refreshState() },
            leadingIcon = Icons.Default.Refresh,
            modifier = Modifier.weight(1f).testTag("sl_refresh_btn")
          )
          PremiumButton(
            text = if (ui.isGeneratingReport) "Updating..." else "Update Report",
            onClick = { viewModel.regenerateReport() },
            enabled = !ui.isGeneratingReport,
            accentColor = ElectricPurple,
            leadingIcon = Icons.Default.AutoAwesome,
            modifier = Modifier.weight(1f).testTag("sl_update_report_btn")
          )
        }
      }
    }

    if (ui.bannerMessage != null || ui.errorMessage != null) {
      item {
        val isErr = ui.errorMessage != null
        val accent = if (isErr) LossCrimson else ProfitEmerald
        TerminalCard(containerColor = accent.copy(alpha = 0.12f), borderColor = accent.copy(alpha = 0.5f), padding = 12.dp) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (isErr) Icons.Default.Warning else Icons.Default.CheckCircle, null, tint = accent, modifier = Modifier.size(18.dp))
            Text(ui.errorMessage ?: ui.bannerMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = TextPrimary)
          }
        }
      }
    }

    // Tabs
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
            modifier = Modifier.testTag("sl_tab_$idx")
          )
        }
      }
    }

    when (selectedTab) {
      // TAB 0: Learning Report
      0 -> {
        if (report != null) {
          item {
            val ov = report.overall
            TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Performance Summary", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                StatusPill(if (report.sampleAdequate) "SAMPLE OK" else "LOW SAMPLE (${ov.totalTrades}/20)", if (report.sampleAdequate) ProfitEmerald else WarningAmber)
              }
              MetricKeyValueRow("Win Rate / Trades", "${"%.1f".format(ov.winRatePct)}% (${ov.winningTrades}W / ${ov.losingTrades}L)")
              MetricKeyValueRow("Profit Factor / Expectancy", "${"%.2f".format(ov.profitFactor)} • $${"%.4f".format(ov.expectancyNetUsdt)}")
              MetricKeyValueRow("Net PnL / Return", "${if (ov.netPnlUsdt >= 0) "+" else ""}$${"%.4f".format(ov.netPnlUsdt)} (${"%.2f".format(ov.netReturnPct)}%)", valueColor = if (ov.netPnlUsdt >= 0) ProfitEmerald else LossCrimson)
              MetricKeyValueRow("Max Drawdown", "$${"%.4f".format(ov.maxDrawdownUsdt)} (${"%.2f".format(ov.maxDrawdownPct)}%)")
              MetricKeyValueRow("Avg R / Total Costs", "${"%.2f".format(ov.avgRMultiple)}R • $${"%.4f".format(ov.totalCostsUsdt)}")
            }
          }
          item {
            TerminalCard(containerColor = ObsidianSurface, borderColor = ProfitEmerald.copy(alpha = 0.45f), padding = 14.dp) {
              Text("What Improved", style = MaterialTheme.typography.titleSmall, color = ProfitEmerald, fontWeight = FontWeight.Bold)
              report.whatImproved.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = TextSecondary) }
              Spacer(Modifier.height(6.dp))
              Text("What Deteriorated", style = MaterialTheme.typography.titleSmall, color = WarningAmber, fontWeight = FontWeight.Bold)
              report.whatDeteriorated.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = TextSecondary) }
              Spacer(Modifier.height(6.dp))
              Text("Why", style = MaterialTheme.typography.titleSmall, color = CyanGlow, fontWeight = FontWeight.Bold)
              Text(report.whyExplanation, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
            }
          }
          item {
            val wl = report.winLoss
            TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
              Text("Winners vs Losers Conditions", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
              MetricKeyValueRow("Avg RSI (W vs L)", "${wl.winnersAvgRsi} vs ${wl.losersAvgRsi}")
              MetricKeyValueRow("Avg ATR% (W vs L)", "${wl.winnersAvgAtrPct}% vs ${wl.losersAvgAtrPct}%")
              MetricKeyValueRow("Avg Spread (W vs L)", "${wl.winnersAvgSpreadPct}% vs ${wl.losersAvgSpreadPct}%")
              MetricKeyValueRow("Avg Vol Surge (W vs L)", "${wl.winnersAvgVolumeSurge}x vs ${wl.losersAvgVolumeSurge}x")
              MetricKeyValueRow("Avg Hold Time (W vs L)", "${wl.winnersAvgHoldMin}m vs ${wl.losersAvgHoldMin}m")
            }
          }
        }
      }

      // TAB 1: Recurring Mistakes & Underperforming Segments
      1 -> {
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            Text("Recurring Entry & Exit Mistakes", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            val mistakes = report?.recurringMistakes.orEmpty()
            if (mistakes.isEmpty()) {
              Text("No recurring mistakes detected yet.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            } else {
              mistakes.forEach { m ->
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianSurface)
                    .border(1.dp, LossCrimson.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                  verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(m.code, style = MaterialTheme.typography.labelMedium, color = WarningAmber, fontWeight = FontWeight.Bold)
                    Text("${m.count}x (${m.lossCount}L)", style = MaterialTheme.typography.labelSmall, color = LossCrimson)
                  }
                  Text("Net Drag: $${"%.4f".format(m.netPnlDragUsdt)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                  Text(m.guidance, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                }
              }
            }
          }
        }
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            Text("Underperforming Symbols & Regimes", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            val segs = report?.allSegments.orEmpty()
            if (segs.isEmpty()) {
              Text("Not enough segmented trades yet.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            } else {
              segs.forEach { s ->
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column(modifier = Modifier.weight(1f)) {
                    Text("${s.segmentType}: ${s.segmentKey}", style = MaterialTheme.typography.labelMedium, color = if (s.underperforming) LossCrimson else TextPrimary, fontWeight = FontWeight.Bold)
                    Text("${s.totalTrades} trades • WR ${"%.1f".format(s.winRatePct)}% • Exp $${"%.4f".format(s.expectancyNetUsdt)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                  }
                  StatusPill(if (s.underperforming) "WEAK" else "OK", if (s.underperforming) LossCrimson else ProfitEmerald)
                }
              }
            }
          }
        }
      }

      // TAB 2: Walk-Forward Out-Of-Sample Validation
      2 -> {
        item {
          val candidates = st.versions.filter { it.versionId != st.productionVersionId }
          val activeCand = selectedCandidateId.ifBlank { candidates.firstOrNull()?.versionId.orEmpty() }
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            Text("Walk-Forward Out-of-Sample Validator", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
              "Chronological multi-fold backtest including Binance Spot fees, bid/ask spread & slippage. Detects overfitting (IS→OOS gap) and statistical significance (p-value).",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
            PremiumTextField(value = wfSymbol, onValueChange = { wfSymbol = it.uppercase() }, label = "Historical Symbol (e.g. SOLUSDT)", modifier = Modifier.fillMaxWidth())
            if (candidates.isNotEmpty()) {
              Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                candidates.forEach { c ->
                  FilterChip(
                    selected = activeCand == c.versionId,
                    onClick = { selectedCandidateId = c.versionId },
                    label = { Text(c.versionId) }
                  )
                }
              }
            }
            PremiumButton(
              text = if (ui.isEvaluating) "Running Walk-Forward..." else "Run Walk-Forward OOS Test",
              onClick = { viewModel.runWalkForward(wfSymbol, activeCand, 3) },
              enabled = !ui.isEvaluating && activeCand.isNotBlank(),
              accentColor = CyanGlow,
              leadingIcon = Icons.Default.Science,
              modifier = Modifier.fillMaxWidth().testTag("sl_run_wf_btn")
            )
          }
        }
        items(st.evaluations.take(10), key = { it.id }) { ev ->
          val vColor = when (ev.verdict) {
            "GENUINE_IMPROVEMENT" -> ProfitEmerald
            "LIKELY_OVERFIT", "DETERIORATED" -> LossCrimson
            else -> WarningAmber
          }
          TerminalCard(containerColor = ObsidianSurface, borderColor = vColor.copy(alpha = 0.55f), padding = 14.dp) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text("${ev.candidateVersionId} vs ${ev.productionVersionId} (${ev.symbol})", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
              StatusPill(ev.verdict, vColor)
            }
            MetricKeyValueRow("Overfitting Risk / Gap", "${ev.overfittingRisk} (${"%.1f".format(ev.overfittingGapPct)}%)", valueColor = if (ev.overfittingRisk == "HIGH") LossCrimson else CyanGlow)
            MetricKeyValueRow("Statistical p-value", "${"%.3f".format(ev.estimatedPValue)} (min met: ${ev.minStatisticalEvidenceMet})")
            MetricKeyValueRow("OOS Cand vs Prod Net", "$${"%.4f".format(ev.candidateOutOfSample.netPnlUsdt)} vs $${"%.4f".format(ev.productionOutOfSample.netPnlUsdt)}")
            MetricKeyValueRow("OOS Cand PF / Trades", "${"%.2f".format(ev.candidateOutOfSample.profitFactor)} / ${ev.candidateOutOfSample.totalTrades}")
            MetricKeyValueRow("Costs Applied", "Fee ${"%.2f".format(ev.feeRatePerSide * 100)}% • Spread ${ev.spreadPctApplied}% • Slip ${"%.2f".format(ev.slippageRatePerSide * 100)}%")
            Text(ev.whySummary, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Text(ev.recommendedAction, style = MaterialTheme.typography.labelSmall, color = vColor, fontWeight = FontWeight.SemiBold)
          }
        }
      }

      // TAB 3: Versioned Strategies, Promotion & Rollback
      3 -> {
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            Text("Create Candidate Version (Sandboxed)", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text("Only numeric entry/exit filter parameters are allowed. Risk limits remain locked.", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            PremiumTextField(value = newLabel, onValueChange = { newLabel = it }, label = "Version Label (e.g. Pullback Tight v1.1)", modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              PremiumTextField(value = newRsiMax, onValueChange = { newRsiMax = it }, label = "RSI Max", modifier = Modifier.weight(1f))
              PremiumTextField(value = newMinVol, onValueChange = { newMinVol = it }, label = "Min Vol x", modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              PremiumTextField(value = newAtrStop, onValueChange = { newAtrStop = it }, label = "ATR Stop x", modifier = Modifier.weight(1f))
              PremiumTextField(value = newAtrTarget, onValueChange = { newAtrTarget = it }, label = "ATR Target x", modifier = Modifier.weight(1f))
            }
            PremiumButton(
              text = if (ui.isMutatingVersion) "Saving..." else "Create Candidate (Untested)",
              onClick = {
                viewModel.createCandidate(
                  label = newLabel,
                  description = "Candidate awaiting walk-forward OOS validation",
                  params = mapOf(
                    "rsiEntryMax" to (newRsiMax.toDoubleOrNull() ?: 64.0),
                    "minVolumeSurgeRatio" to (newMinVol.toDoubleOrNull() ?: 1.0),
                    "atrStopMult" to (newAtrStop.toDoubleOrNull() ?: 1.6),
                    "atrTargetMult" to (newAtrTarget.toDoubleOrNull() ?: 3.5)
                  )
                )
              },
              enabled = !ui.isMutatingVersion,
              accentColor = ElectricPurple,
              modifier = Modifier.fillMaxWidth().testTag("sl_create_version_btn")
            )
          }
        }
        items(st.versions, key = { it.versionId }) { v ->
          val col = when (v.status) {
            "PRODUCTION", "VALIDATED_READY" -> ProfitEmerald
            "REJECTED_OVERFIT" -> LossCrimson
            "ARCHIVED" -> CyanGlow
            else -> WarningAmber
          }
          TerminalCard(containerColor = ObsidianSurface, borderColor = col.copy(alpha = 0.5f), padding = 12.dp) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text("${v.versionId} • ${v.label}", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
              StatusPill(v.status, col)
            }
            Text("RSI ${v.params.rsiEntryMin.toInt()}-${v.params.rsiEntryMax.toInt()} • Stop ${v.params.atrStopMult}x • TP ${v.params.atrTargetMult}x • Min R:R ${v.params.minNetRewardRisk}:1", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            if (v.oosVerdict != null) {
              MetricKeyValueRow("OOS Result", "${v.oosVerdict} (PF=${v.oosProfitFactor ?: "-"}, n=${v.oosTradeCount ?: 0})", valueColor = col)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (v.status == "VALIDATED_READY") {
                PremiumButton(
                  text = "Promote",
                  onClick = { pendingPromoteId = v.versionId },
                  accentColor = ProfitEmerald,
                  modifier = Modifier.weight(1f)
                )
              }
              if (v.status == "ARCHIVED" || (v.versionId == "v1.0.0" && v.versionId != st.productionVersionId)) {
                PremiumOutlinedButton(
                  text = "Rollback Here",
                  onClick = { pendingRollbackId = v.versionId },
                  leadingIcon = Icons.Default.History,
                  modifier = Modifier.weight(1f)
                )
              }
            }
          }
        }
      }

      // TAB 4: Full Trade Journal Snapshots
      4 -> {
        if (st.tradeJournal.isEmpty()) {
          item {
            TerminalCard(containerColor = ObsidianSurface, borderColor = CardBorderNavy, padding = 14.dp) {
              Text("No completed trades logged yet in the Self-Learning journal.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
          }
        } else {
          items(st.tradeJournal.take(40), key = { it.id }) { t ->
            TerminalCard(containerColor = ObsidianSurface, borderColor = if (t.isWinner) ProfitEmerald.copy(alpha = 0.4f) else LossCrimson.copy(alpha = 0.4f), padding = 12.dp) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${t.symbol} • ${t.strategyVersionId}", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                Text("${if (t.realizedNetPnlUsdt >= 0) "+" else ""}$${"%.4f".format(t.realizedNetPnlUsdt)}", color = if (t.isWinner) ProfitEmerald else LossCrimson, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
              }
              MetricKeyValueRow("RSI / ATR% / Spread", "${t.snapshot.rsi14} • ${t.snapshot.atrPct}% • ${t.snapshot.spreadPct}%")
              MetricKeyValueRow("Regime / HTF / Vol", "${t.snapshot.volatilityRegime} • ${t.snapshot.htfBias} • ${t.snapshot.volumeSurgeRatio}x")
              if (t.mistakeFlags.isNotEmpty()) {
                Text("Mistakes: ${t.mistakeFlags.joinToString(", ")}", style = MaterialTheme.typography.labelSmall, color = WarningAmber)
              }
            }
          }
        }
      }
    }

    item { Spacer(Modifier.height(20.dp)) }
  }
}
