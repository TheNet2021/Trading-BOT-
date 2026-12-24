package com.example.modules.marketintelligence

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
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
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
fun MarketIntelligenceScreen(
  viewModel: MarketIntelligenceViewModel,
  onOpenAutonomousEngine: () -> Unit = {}
) {
  val ui by viewModel.uiState.collectAsStateWithLifecycle()
  val scan = ui.state.lastScan
  var selectedTab by remember { mutableIntStateOf(0) }
  var expandedId by remember { mutableStateOf<String?>(null) }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // Hero Header
    item {
      GlowHeroCard(borderColor = CyanGlow.copy(alpha = 0.5f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill("SPOT INTELLIGENCE", CyanGlow)
            StatusPill("NO DIRECT ORDERS", ProfitEmerald)
          }
          IconButton(
            onClick = { viewModel.refreshState(silent = false) },
            modifier = Modifier.testTag("mi_refresh_button")
          ) {
            Icon(
              imageVector = Icons.Default.Refresh,
              contentDescription = "Refresh Market Intelligence",
              tint = CyanGlow,
              modifier = Modifier.size(20.dp)
            )
          }
        }
        Text(
          text = "AI Market Intelligence Engine",
          style = MaterialTheme.typography.headlineSmall,
          color = TextPrimary,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "Multi-timeframe (5m / 15m / 1H / 4H) closed-candle scanner. Detects trends, breakouts, pullbacks, false breakouts, volatility/volume anomalies, and net R:R — forwards candidates to the Risk Engine only.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          MiStatChip(
            label = "Universe",
            value = "${scan?.universeTotal ?: 0}",
            accent = TextPrimary,
            modifier = Modifier.weight(1f)
          )
          MiStatChip(
            label = "Analyzed",
            value = "${scan?.deepAnalyzedCount ?: 0}",
            accent = CyanGlow,
            modifier = Modifier.weight(1f)
          )
          MiStatChip(
            label = "Eligible",
            value = "${scan?.eligibleCount ?: 0}",
            accent = ProfitEmerald,
            modifier = Modifier.weight(1f)
          )
          MiStatChip(
            label = "Dedup",
            value = "${scan?.duplicateCount ?: 0}",
            accent = WarningAmber,
            modifier = Modifier.weight(1f)
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          PremiumButton(
            text = if (ui.isScanning) "Scanning..." else "Scan Spot Markets",
            onClick = { viewModel.runScan() },
            enabled = !ui.isScanning,
            accentColor = CyanGlow,
            leadingIcon = Icons.Default.Radar,
            modifier = Modifier
              .weight(1f)
              .testTag("mi_scan_button")
          )
          PremiumOutlinedButton(
            text = "Risk Engine",
            onClick = onOpenAutonomousEngine,
            accentColor = ElectricPurple,
            modifier = Modifier.testTag("mi_open_risk_engine_button")
          )
        }
        if (scan != null) {
          Text(
            text = scan.summary,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
        }
      }
    }

    // Banner / Error
    if (ui.bannerMessage != null || ui.errorMessage != null) {
      item {
        val isErr = ui.errorMessage != null
        val accent = if (isErr) LossCrimson else ProfitEmerald
        TerminalCard(
          containerColor = DarkNavySurface,
          borderColor = accent.copy(alpha = 0.6f),
          padding = 10.dp
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(
              imageVector = if (isErr) Icons.Default.Warning else Icons.Default.Shield,
              contentDescription = if (isErr) "Error" else "Status",
              tint = accent,
              modifier = Modifier.size(18.dp)
            )
            Text(
              text = ui.errorMessage ?: ui.bannerMessage.orEmpty(),
              style = MaterialTheme.typography.labelSmall,
              color = TextPrimary,
              modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { viewModel.clearBanner() }) {
              Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Dismiss message",
                tint = TextMuted,
                modifier = Modifier.size(18.dp)
              )
            }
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
        val tabs = listOf(
          "Candidates (${scan?.eligibleCount ?: 0})",
          "Rejected (${scan?.rejectedCount ?: 0})",
          "Calibration",
          "Risk Log (${ui.state.riskHandoffs.size})",
          "Config"
        )
        tabs.forEachIndexed { idx, label ->
          FilterChip(
            selected = selectedTab == idx,
            onClick = { selectedTab = idx },
            label = { Text(label) },
            modifier = Modifier.testTag("mi_tab_$idx")
          )
        }
      }
    }

    when (selectedTab) {
      0 -> {
        val list = scan?.candidates.orEmpty()
        if (list.isEmpty()) {
          item {
            EmptyStateCard(
              title = if (scan == null) "Ready to Scan" else "No Eligible Opportunities",
              body = if (scan == null) {
                "Tap 'Scan Spot Markets' to analyze liquid Binance USDT Spot pairs across 5m, 15m, 1H, and 4H closed candles."
              } else {
                "All scanned pairs failed HTF trend confirmation, freshness, anomaly, confidence, or net R:R checks. Review the Rejected tab for exact reasons."
              }
            )
          }
        } else {
          items(list, key = { it.id }) { opp ->
            CandidateCard(
              opp = opp,
              expanded = expandedId == opp.id,
              isSubmitting = ui.submittingCandidateId == opp.id,
              onToggleExpand = { expandedId = if (expandedId == opp.id) null else opp.id },
              onSubmitToRisk = { viewModel.submitCandidateToRiskEngine(opp.id) }
            )
          }
        }
      }

      1 -> {
        val list = scan?.rejected.orEmpty()
        if (list.isEmpty()) {
          item {
            EmptyStateCard(
              title = "No Rejected Pairs Yet",
              body = "Run a scan to inspect exact rejection reasons (stale candles, bull traps, HTF mismatch, wide spreads, or insufficient net R:R)."
            )
          }
        } else {
          items(list, key = { it.id }) { opp ->
            CandidateCard(
              opp = opp,
              expanded = expandedId == opp.id,
              isSubmitting = ui.submittingCandidateId == opp.id,
              onToggleExpand = { expandedId = if (expandedId == opp.id) null else opp.id },
              onSubmitToRisk = { viewModel.submitCandidateToRiskEngine(opp.id) }
            )
          }
        }
      }

      2 -> {
        item {
          CalibrationTab(
            report = ui.state.lastCalibration,
            isCalibrating = ui.isCalibrating,
            onRunCalibration = { sym, tf -> viewModel.runCalibration(sym, tf) }
          )
        }
      }

      3 -> {
        val logs = ui.state.riskHandoffs
        if (logs.isEmpty()) {
          item {
            EmptyStateCard(
              title = "No Risk Engine Handoffs Yet",
              body = "When you tap 'Send to Risk Engine' on a candidate, the independent approval decision is recorded here. Zero orders are executed by the scanner."
            )
          }
        } else {
          items(logs, key = { it.id }) { rec ->
            TerminalCard(
              containerColor = DarkNavySurface,
              borderColor = (if (rec.approved) ProfitEmerald else WarningAmber).copy(alpha = 0.5f),
              padding = 12.dp
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(rec.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                StatusPill(if (rec.approved) "APPROVED" else "REJECTED", if (rec.approved) ProfitEmerald else LossCrimson)
              }
              Text(rec.reason, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              MetricKeyValueRow("Notional / Qty", "$${"%.2f".format(rec.computedNotionalUsdt)} • ${"%.5f".format(rec.computedQuantity)}")
              MetricKeyValueRow("SL / TP / Net R:R", "${"%.4f".format(rec.stopLoss)} / ${"%.4f".format(rec.takeProfit)} • ${"%.2f".format(rec.netRewardRisk)}:1")
              Text(
                text = "Target: ${rec.forwardedTo}",
                style = MaterialTheme.typography.labelSmall,
                color = CyanGlow
              )
            }
          }
        }
      }

      4 -> {
        item {
          MiConfigEditor(
            config = ui.state.config,
            isLoading = ui.isLoading,
            onSave = { viewModel.updateConfig(it) }
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(20.dp)) }
  }
}

@Composable
private fun MiStatChip(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(10.dp))
      .padding(horizontal = 8.dp, vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
    Text(text = value, style = MaterialTheme.typography.titleSmall, color = accent, fontWeight = FontWeight.Bold)
  }
}

@Composable
private fun CandidateCard(
  opp: MiCandidateOpportunityDto,
  expanded: Boolean,
  isSubmitting: Boolean,
  onToggleExpand: () -> Unit,
  onSubmitToRisk: () -> Unit
) {
  val accent = when {
    opp.eligible -> ProfitEmerald
    opp.setupType == "FALSE_BREAKOUT" -> LossCrimson
    else -> WarningAmber
  }
  val tp = opp.tradePlan
  TerminalCard(
    containerColor = DarkNavySurface,
    borderColor = accent.copy(alpha = 0.55f),
    padding = 14.dp,
    onClick = onToggleExpand,
    modifier = Modifier.testTag("mi_candidate_card_${opp.symbol}")
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = "#${opp.rank} ${opp.symbol}",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            fontWeight = FontWeight.ExtraBold
          )
          StatusPill(opp.direction, if (opp.direction == "LONG") ProfitEmerald else WarningAmber)
        }
        Row(
          modifier = Modifier.padding(top = 4.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          StatusPill(opp.setupType.replace("_", " "), accent)
          StatusPill("4H ${opp.htf4hBias}", if (opp.htf4hBias == "BULLISH") ProfitEmerald else TextMuted)
          StatusPill("1H ${opp.htf1hBias}", if (opp.htf1hBias == "BULLISH") ProfitEmerald else TextMuted)
        }
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = "${"%.1f".format(opp.calibratedConfidencePct)}%",
          style = MaterialTheme.typography.titleLarge,
          color = accent,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "calibrated",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
      }
    }

    Spacer(modifier = Modifier.height(6.dp))
    LinearProgressIndicator(
      progress = { (opp.calibratedConfidencePct / 100.0).toFloat().coerceIn(0f, 1f) },
      color = accent,
      trackColor = ObsidianSurface,
      modifier = Modifier
        .fillMaxWidth()
        .height(6.dp)
        .clip(RoundedCornerShape(4.dp))
    )

    Spacer(modifier = Modifier.height(8.dp))
    MetricKeyValueRow("Entry Zone", "${fmtPx(tp.entryZoneLow)} – ${fmtPx(tp.entryZoneHigh)}")
    MetricKeyValueRow("Invalidation / SL", "${fmtPx(tp.invalidationLevel)} / ${fmtPx(tp.proposedStopLoss)}", valueColor = LossCrimson)
    MetricKeyValueRow("Proposed TP", fmtPx(tp.proposedTakeProfit), valueColor = ProfitEmerald)
    MetricKeyValueRow(
      "Net PnL / Net R:R",
      "${if (tp.expectedNetPnlUsdt >= 0) "+" else ""}$${"%.4f".format(tp.expectedNetPnlUsdt)} • ${"%.2f".format(tp.netRewardRiskRatio)}:1",
      valueColor = if (tp.expectedNetPnlUsdt > 0 && tp.netRewardRiskRatio >= 1.5) ProfitEmerald else LossCrimson
    )
    MetricKeyValueRow(
      "Est. Costs (Fee/Spread/Slip)",
      "$${"%.4f".format(tp.totalEstimatedCostUsdt)} (${"%.3f".format(opp.spreadPct)}% spread)"
    )

    if (opp.anomalies.isNotEmpty()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 6.dp)
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        opp.anomalies.forEach { flag ->
          StatusPill(flag.replace("_", " "), LossCrimson)
        }
      }
    }

    if (opp.rejectionReasons.isNotEmpty()) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 6.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(ObsidianSurface)
          .border(1.dp, LossCrimson.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
          .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
      ) {
        Text("Rejection Reasons:", style = MaterialTheme.typography.labelSmall, color = LossCrimson, fontWeight = FontWeight.Bold)
        opp.rejectionReasons.forEach { r ->
          Text("• $r", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
      }
    }

    if (expanded) {
      Spacer(modifier = Modifier.height(8.dp))
      Text("Timeframe Breakdown (Closed Candles Only)", style = MaterialTheme.typography.labelMedium, color = CyanGlow, fontWeight = FontWeight.Bold)
      opp.timeframes.forEach { tf ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text(
            text = "${tf.timeframe.uppercase()} (${tf.closedBarsCount} bars, -${tf.droppedIncompleteCount} live)",
            style = MaterialTheme.typography.labelSmall,
            color = if (tf.isStale) LossCrimson else TextSecondary
          )
          Text(
            text = "${tf.trendBias} • RSI ${"%.0f".format(tf.rsi14)} • Vol ${"%.1f".format(tf.volumeSurgeRatio)}x",
            style = MaterialTheme.typography.labelSmall,
            color = when (tf.trendBias) {
              "BULLISH" -> ProfitEmerald
              "BEARISH" -> LossCrimson
              else -> TextMuted
            }
          )
        }
      }

      Spacer(modifier = Modifier.height(6.dp))
      Text("Confidence Factor Evidence (${"%.1f".format(opp.rawEvidenceScore)} raw)", style = MaterialTheme.typography.labelMedium, color = ElectricPurple, fontWeight = FontWeight.Bold)
      opp.confidenceFactors.forEach { f ->
        MetricKeyValueRow(
          label = "${f.name} (${f.detail})",
          value = "${if (f.score >= 0) "+" else ""}${"%.0f".format(f.score)} / ${"%.0f".format(f.maxScore)}",
          valueColor = if (f.score > 0) ProfitEmerald else if (f.score < 0) LossCrimson else TextMuted
        )
      }
    }

    if (opp.riskHandoffStatus != "NOT_SUBMITTED") {
      Spacer(modifier = Modifier.height(6.dp))
      StatusPill(
        "RISK: ${opp.riskHandoffStatus}",
        if (opp.riskHandoffStatus == "APPROVED") ProfitEmerald else WarningAmber
      )
      opp.riskHandoffReason?.let {
        Text(it, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      }
    }

    Spacer(modifier = Modifier.height(8.dp))
    PremiumButton(
      text = if (isSubmitting) "Submitting..." else "Send to Risk Engine",
      onClick = onSubmitToRisk,
      enabled = !isSubmitting,
      accentColor = if (opp.eligible) ProfitEmerald else ElectricPurple,
      leadingIcon = Icons.Default.Security,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("mi_submit_risk_${opp.symbol}")
    )
  }
}

@Composable
private fun CalibrationTab(
  report: MiCalibrationReportDto?,
  isCalibrating: Boolean,
  onRunCalibration: (String, String) -> Unit
) {
  var symbolInput by remember { mutableStateOf(report?.symbol ?: "BTCUSDT") }
  var tfInput by remember { mutableStateOf(report?.timeframe ?: "15m") }

  TerminalCard(containerColor = DarkNavySurface, borderColor = CyanGlow.copy(alpha = 0.45f), padding = 14.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Analytics, contentDescription = "Calibration", tint = CyanGlow, modifier = Modifier.size(20.dp))
      Text("Empirical Confidence Calibration", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
    Text(
      text = "Validates the Platt-calibrated confidence model against historical closed Binance Spot candles using Brier score, Expected Calibration Error (ECE), and profit factor per confidence bucket.",
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary
    )
    PremiumTextField(
      value = symbolInput,
      onValueChange = { symbolInput = it.uppercase() },
      label = "Spot Symbol (e.g. BTCUSDT)"
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      listOf("5m", "15m", "1h", "4h").forEach { tf ->
        FilterChip(
          selected = tfInput == tf,
          onClick = { tfInput = tf },
          label = { Text(tf) }
        )
      }
    }
    PremiumButton(
      text = if (isCalibrating) "Evaluating..." else "Run Calibration Check",
      onClick = { onRunCalibration(symbolInput.ifBlank { "BTCUSDT" }, tfInput) },
      enabled = !isCalibrating,
      accentColor = CyanGlow,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("mi_run_calibration_button")
    )

    if (isCalibrating) {
      Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = CyanGlow, modifier = Modifier.size(24.dp))
      }
    }

    if (report != null) {
      Spacer(modifier = Modifier.height(8.dp))
      StatusPill(
        if (report.isCalibrated) "CALIBRATED" else "NEEDS MORE DATA",
        if (report.isCalibrated) ProfitEmerald else WarningAmber
      )
      MetricKeyValueRow("Symbol / Timeframe", "${report.symbol} • ${report.timeframe}")
      MetricKeyValueRow("Bars / Signals", "${report.barsEvaluated} bars • ${report.totalSignals} resolved (${report.wins}W / ${report.losses}L)")
      MetricKeyValueRow("Hit Rate / Profit Factor", "${"%.1f".format(report.overallHitRatePct)}% • ${"%.2f".format(report.profitFactor)}")
      MetricKeyValueRow("Brier Score (lower=better)", "%.4f".format(report.brierScore))
      MetricKeyValueRow("ECE (Calibration Error)", "${"%.2f".format(report.expectedCalibrationErrorPct)}%")
      Text(report.note, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      Spacer(modifier = Modifier.height(6.dp))
      report.buckets.forEach { b ->
        MetricKeyValueRow(
          label = "${b.rangeLabel} (n=${b.sampleCount})",
          value = "Pred ${"%.1f".format(b.predictedMeanPct)}% vs Actual ${"%.1f".format(b.empiricalHitRatePct)}% • AvgR ${"%.2f".format(b.avgNetR)}"
        )
      }
    }
  }
}

@Composable
private fun MiConfigEditor(
  config: MiConfigDto,
  isLoading: Boolean,
  onSave: (MiUpdateConfigRequest) -> Unit
) {
  var maxPairs by remember(config.updatedAtMs) { mutableStateOf(config.maxPairsToScan.toString()) }
  var minVol by remember(config.updatedAtMs) { mutableStateOf(config.minQuoteVolume24h.toLong().toString()) }
  var maxSpread by remember(config.updatedAtMs) { mutableStateOf(config.maxSpreadPct.toString()) }
  var minRr by remember(config.updatedAtMs) { mutableStateOf(config.minNetRewardRisk.toString()) }
  var minConf by remember(config.updatedAtMs) { mutableStateOf(config.minConfidencePct.toString()) }
  var refNotional by remember(config.updatedAtMs) { mutableStateOf(config.referenceNotionalUsdt.toString()) }
  var dedupMins by remember(config.updatedAtMs) { mutableStateOf(config.dedupWindowMinutes.toString()) }
  var strictHtf by remember(config.updatedAtMs) { mutableStateOf(config.requireStrictBothHtf) }

  TerminalCard(containerColor = DarkNavySurface, borderColor = ElectricPurple.copy(alpha = 0.45f), padding = 14.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Tune, contentDescription = "Scanner Config", tint = ElectricPurple, modifier = Modifier.size(20.dp))
      Text("Scanner Quality Gates", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
    PremiumTextField(value = maxPairs, onValueChange = { maxPairs = it }, label = "Max Pairs to Deep-Scan (3–25)")
    PremiumTextField(value = minVol, onValueChange = { minVol = it }, label = "Min 24h Quote Volume (USDT)")
    PremiumTextField(value = maxSpread, onValueChange = { maxSpread = it }, label = "Max Bid-Ask Spread (%)")
    PremiumTextField(value = minRr, onValueChange = { minRr = it }, label = "Min Net Reward/Risk (>=1.5)")
    PremiumTextField(value = minConf, onValueChange = { minConf = it }, label = "Min Calibrated Confidence (%)")
    PremiumTextField(value = refNotional, onValueChange = { refNotional = it }, label = "Cost Estimate Reference Notional (USDT)")
    PremiumTextField(value = dedupMins, onValueChange = { dedupMins = it }, label = "Duplicate Signal Window (minutes)")
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text("Require BOTH 4H & 1H Bullish", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
      Switch(checked = strictHtf, onCheckedChange = { strictHtf = it })
    }
    PremiumButton(
      text = if (isLoading) "Saving..." else "Save Scanner Config",
      onClick = {
        onSave(
          MiUpdateConfigRequest(
            maxPairsToScan = maxPairs.toIntOrNull(),
            minQuoteVolume24h = minVol.toDoubleOrNull(),
            maxSpreadPct = maxSpread.toDoubleOrNull(),
            minNetRewardRisk = minRr.toDoubleOrNull(),
            minConfidencePct = minConf.toDoubleOrNull(),
            referenceNotionalUsdt = refNotional.toDoubleOrNull(),
            dedupWindowMinutes = dedupMins.toIntOrNull(),
            requireStrictBothHtf = strictHtf
          )
        )
      },
      enabled = !isLoading,
      accentColor = ElectricPurple,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("mi_save_config_button")
    )
  }
}

@Composable
private fun EmptyStateCard(title: String, body: String) {
  TerminalCard(containerColor = ObsidianSurface, borderColor = CardBorderNavy, padding = 16.dp) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
    Text(body, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
  }
}

private fun fmtPx(value: Double): String {
  return when {
    value <= 0.0 -> "—"
    value >= 100.0 -> "%.2f".format(value)
    value >= 1.0 -> "%.4f".format(value)
    else -> "%.6f".format(value)
  }
}
