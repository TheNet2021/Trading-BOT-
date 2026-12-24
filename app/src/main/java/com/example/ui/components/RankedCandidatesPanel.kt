package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.unit.dp
import com.example.data.remote.RankedCandidateDto
import com.example.data.remote.RankedSelectionReportDto
import com.example.domain.AppStrings
import com.example.domain.ScannerCategory
import com.example.domain.stringsFor
import com.example.domain.SelfDiagnosisBuilder
import com.example.domain.SelfDiagnosisUiModel
import com.example.domain.formatCryptoPrice
import com.example.domain.formatScoreDisplay
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun RankedCandidatesPanel(
  strings: AppStrings = stringsFor("ar"),
  report: RankedSelectionReportDto?,
  isBusy: Boolean,
  onScanNow: () -> Unit,
  compact: Boolean = false,
  selfDiagnosis: SelfDiagnosisUiModel? = null,
  onFixDiagnosis: ((SelfDiagnosisUiModel) -> Unit)? = null,
  modifier: Modifier = Modifier
) {
  var expandedList by remember(compact) { mutableStateOf(!compact) }

  val execColor = when (report?.executionStatus) {
    "EXECUTED", "SELECTED_FOR_EXECUTION" -> ProfitEmerald
    "READY_AWAITING_START" -> ElectricBlue
    "NO_VALID_CANDIDATE" -> WarningAmber
    else -> CardBorderNavy
  }

  TerminalCard(
    modifier = modifier.testTag("ranked_candidates_panel"),
    borderColor = if (report == null) CardBorderNavy else execColor.copy(alpha = 0.5f)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = strings.rankedQueueTitle,
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary
        )
        Text(
          text = if (report != null) {
            "${ScannerCategory.label(report.scannerCategory, strings.isArabic)} • ${report.totalMarketsAnalyzed} ${strings.scannedWordLabel} • ${report.deepAnalyzedCount} ${strings.rankedWordLabel}"
          } else {
            strings.rankedSubtitleLabel
          },
          style = MaterialTheme.typography.labelSmall,
          color = ElectricBlue
        )
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        if (report != null) {
          StatusPill(
            text = executionStatusLabel(strings, report.executionStatus),
            color = execColor
          )
        }
        IconButton(
          onClick = onScanNow,
          enabled = !isBusy,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("ranked_candidates_scan_button")
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = strings.rescanLabel,
            tint = ElectricBlue
          )
        }
      }
    }

    if (report == null) {
      Text(
        text = strings.rankedQueueHint,
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted
      )
      return@TerminalCard
    }

    // 4-metric summary strip
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .background(ObsidianSurface)
        .padding(horizontal = 10.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      SummaryStatCell(
        label = strings.analyzedLabel,
        value = "${report.totalMarketsAnalyzed}",
        color = ElectricBlue,
        modifier = Modifier.weight(1f).testTag("ranked_stat_analyzed")
      )
      SummaryStatCell(
        label = strings.validLongLabel,
        value = "${report.validLongCount}",
        color = if (report.validLongCount > 0) ProfitEmerald else TextMuted,
        modifier = Modifier.weight(1f).testTag("ranked_stat_long")
      )
      SummaryStatCell(
        label = strings.validShortLabel,
        value = "${report.validShortCount}",
        color = if (report.validShortCount > 0) LossCrimson else TextMuted,
        modifier = Modifier.weight(1f).testTag("ranked_stat_short")
      )
      SummaryStatCell(
        label = strings.rejectedLabel,
        value = "${report.rejectedCount}",
        color = if (report.rejectedCount > 0) WarningAmber else ProfitEmerald,
        modifier = Modifier.weight(1f).testTag("ranked_stat_rejected")
      )
    }

    val effectiveDiagnosis = selfDiagnosis ?: SelfDiagnosisBuilder.fromWorkerDto(report.diagnosis)
    if (effectiveDiagnosis != null && !effectiveDiagnosis.isReady) {
      SelfDiagnosisCard(
        strings = strings,
        diagnosis = effectiveDiagnosis,
        onFixAction = onFixDiagnosis
      )
    }

    // Selected Candidate Callout or Rejection Banner
    val bannerTint = when {
      report.selectedSymbol != null -> ProfitEmerald
      else -> WarningAmber
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .background(bannerTint.copy(alpha = 0.12f))
        .border(1.dp, bannerTint.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
        .padding(10.dp)
        .testTag("ranked_selection_banner"),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.Top
    ) {
      Icon(
        imageVector = if (report.selectedSymbol != null) Icons.Default.CheckCircle else Icons.Default.Warning,
        contentDescription = null,
        tint = bannerTint,
        modifier = Modifier.size(18.dp).padding(top = 2.dp)
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = if (report.selectedSymbol != null) {
            "${strings.selectedCandidateLabel}: ${ltrIsolate(report.selectedSymbol)} (${ltrIsolate(report.selectedDirection ?: "--")})"
          } else {
            "${strings.noCandidateLabel} (${ltrIsolate(report.executionStatus)})"
          },
          style = MaterialTheme.typography.labelMedium,
          color = bannerTint,
          fontWeight = FontWeight.Bold
        )
        if (report.selectedReason.isNotBlank()) {
          Text(
            text = report.selectedReason,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary
          )
        }
      }
    }

    val sortedCandidates = remember(report.candidates) {
      report.candidates.sortedBy { it.rank }
    }
    val visibleCandidates = if (expandedList) sortedCandidates else sortedCandidates.take(4)

    visibleCandidates.forEach { item ->
      RankedCandidateRow(strings = strings, candidate = item)
    }

    if (sortedCandidates.size > 4) {
      TextButton(
        onClick = { expandedList = !expandedList },
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("ranked_candidates_expand_button")
      ) {
        Text(
          text = if (expandedList) {
            strings.showFewerCandidatesLabel
          } else {
            strings.showAllCandidatesLabel.replace("{count}", sortedCandidates.size.toString())
          },
          color = ElectricBlue
        )
      }
    }
  }
}

@Composable
private fun SummaryStatCell(
  label: String,
  value: String,
  color: Color,
  modifier: Modifier = Modifier
) {
  Column(
    modifier = modifier,
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    Text(text = value, style = MaterialTheme.typography.titleMedium, color = color, fontWeight = FontWeight.Bold)
    Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1)
  }
}

@Composable
private fun RankedCandidateRow(strings: AppStrings, candidate: RankedCandidateDto) {
  var showDetails by remember(candidate.symbol, candidate.rank) {
    mutableStateOf(candidate.status == "SELECTED" || candidate.status == "EXECUTED")
  }

  val statusColor = when (candidate.status) {
    "EXECUTED", "SELECTED" -> ProfitEmerald
    "STANDBY_VALID" -> ElectricBlue
    "REJECTED_ELIGIBILITY" -> WarningAmber
    "REJECTED_STRATEGY", "REJECTED_RISK" -> LossCrimson
    else -> TextMuted
  }
  val dirColor = when (candidate.direction) {
    "LONG" -> ProfitEmerald
    "SHORT" -> LossCrimson
    else -> WarningAmber
  }
  val qScore = candidate.qualityScore.takeIf { it > 0.0 } ?: candidate.signalScore.coerceIn(0.0, 100.0)
  val qScoreText = formatScoreDisplay(qScore)
  val qColor = when {
    qScore >= 70.0 -> ProfitEmerald
    qScore >= 50.0 -> ElectricBlue
    else -> WarningAmber
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(ElevatedNavySurface)
      .border(1.dp, statusColor.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
      .clickable { showDetails = !showDetails }
      .padding(10.dp)
      .testTag("ranked_candidate_row_${candidate.symbol}"),
    verticalArrangement = Arrangement.spacedBy(5.dp)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f)
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(ElectricPurple.copy(alpha = 0.18f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
          Text(
            text = "#${candidate.rank}",
            style = MaterialTheme.typography.labelSmall,
            color = ElectricPurple,
            fontWeight = FontWeight.Bold
          )
        }
        Text(
          text = candidate.symbol,
          style = MaterialTheme.typography.titleSmall,
          color = TextPrimary,
          fontWeight = FontWeight.Bold
        )
        StatusPill(text = candidate.direction, color = dirColor)
        StatusPill(text = "Q$qScoreText", color = qColor)
        Text(
          text = "${(candidate.confidence * 100).toInt()}%",
          style = MaterialTheme.typography.labelSmall,
          color = ElectricBlue,
          fontWeight = FontWeight.SemiBold
        )
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        StatusChip(text = candidateStatusLabel(strings, candidate.status), color = statusColor)
        Icon(
          imageVector = if (showDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
          contentDescription = if (showDetails) strings.collapseLabel else strings.expandLabel,
          tint = TextMuted,
          modifier = Modifier.size(18.dp)
        )
      }
    }

    // 4-Layer Score & Breakout pills
    if (candidate.trendScore > 0.0 || candidate.technicalScore > 0.0 || candidate.breakoutSignal != "NONE") {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "T:${formatScoreDisplay(candidate.trendScore)} Tc:${formatScoreDisplay(candidate.technicalScore)} SR:${formatScoreDisplay(candidate.breakoutSrScore)} R:${formatScoreDisplay(candidate.riskScore)}",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
          modifier = Modifier.weight(1f)
        )
        if (candidate.breakoutSignal == "BULL_BREAKOUT" || candidate.breakoutSignal == "BEAR_BREAKOUT") {
          val bStr = formatScoreDisplay(candidate.breakoutStrength)
          StatusPill(
            text = (if (candidate.breakoutSignal == "BULL_BREAKOUT") strings.bullBreakoutLabel else strings.bearBreakoutLabel) + " " + ltrIsolate(bStr),
            color = if (candidate.breakoutSignal == "BULL_BREAKOUT") ProfitEmerald else LossCrimson
          )
        }
      }
    }

    // Separate Technical/Strategy vs Order Eligibility badges (never conflated!)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      val techOk = candidate.technicalValid && candidate.strategyPassed
      GateMiniBadge(
        label = if (techOk) "Tech+Strat: PASS" else "Tech+Strat: FAIL",
        passed = techOk,
        modifier = Modifier.weight(1f)
      )
      GateMiniBadge(
        label = if (candidate.executionEligible) {
          "Elig: PASS ($${"%.2f".format(candidate.minRequiredCapitalUsdt)})"
        } else {
          "Elig: FAIL ($${"%.2f".format(candidate.minRequiredCapitalUsdt)})"
        },
        passed = candidate.executionEligible,
        modifier = Modifier.weight(1f)
      )
    }

    if (candidate.rejectionReason.isNotBlank()) {
      Text(
        text = candidate.rejectionReason,
        style = MaterialTheme.typography.labelSmall,
        color = if (candidate.status == "STANDBY_VALID") ElectricBlue else WarningAmber,
        maxLines = if (showDetails) 4 else 2
      )
    } else if (candidate.status == "SELECTED" || candidate.status == "EXECUTED") {
      Text(
        text = "${strings.qualityLabel} ${ltrIsolate(qScoreText + "/100")} • R:R ${ltrIsolate("1:" + "%.2f".format(candidate.riskRewardRatio))} • ${ltrIsolate(candidate.recommendedLeverage.toString() + "x")} • ${ltrIsolate(candidate.source)}",
        style = MaterialTheme.typography.labelSmall,
        color = ProfitEmerald
      )
    }

    AnimatedVisibility(visible = showDetails) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(ObsidianSurface)
          .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
      ) {
        if (candidate.entryPrice > 0.0) {
          Text(
            text = "${strings.entryLabel} ${ltrIsolate(formatCryptoPrice(candidate.entryPrice))} • SL ${ltrIsolate(formatCryptoPrice(candidate.stopLoss))} • TP ${ltrIsolate(formatCryptoPrice(candidate.takeProfit))}",
            style = MaterialTheme.typography.labelSmall,
            color = TextPrimary
          )
        }
        if (candidate.priorSupport > 0.0 && candidate.priorResistance > 0.0) {
          Text(
            text = "${strings.priorSrLabel}: ${ltrIsolate(formatCryptoPrice(candidate.priorSupport))} / ${ltrIsolate(formatCryptoPrice(candidate.priorResistance))} • ${strings.breakoutLabel}: ${ltrIsolate(candidate.breakoutSignal)}",
            style = MaterialTheme.typography.labelSmall,
            color = ElectricBlue
          )
        }
        Text(
          text = "${strings.techLabel}: ${candidate.technicalReason.ifBlank { candidate.technicalSummary }}",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary
        )
        if (candidate.strategyReason.isNotBlank()) {
          Text(
            text = "${strings.strategyWordLabel}: ${candidate.strategyReason}",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
        }
        if (candidate.eligibilityReason.isNotBlank()) {
          Text(
            text = "${strings.eligibilityWordLabel}: ${candidate.eligibilityReason}",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
          )
        }
      }
    }
  }
}

@Composable
private fun GateMiniBadge(
  label: String,
  passed: Boolean,
  modifier: Modifier = Modifier
) {
  val tint = if (passed) ProfitEmerald else LossCrimson
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(999.dp))
      .background(tint.copy(alpha = 0.11f))
      .border(1.dp, tint.copy(alpha = 0.25f), RoundedCornerShape(999.dp))
      .padding(horizontal = 6.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp)
  ) {
    Icon(
      imageVector = if (passed) Icons.Default.CheckCircle else Icons.Default.Close,
      contentDescription = null,
      tint = tint,
      modifier = Modifier.size(12.dp)
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = tint,
      maxLines = 1
    )
  }
}

private fun executionStatusLabel(strings: AppStrings, raw: String): String = when (raw) {
  "EXECUTED" -> strings.executedLabel
  "SELECTED_FOR_EXECUTION" -> strings.selectedWordLabel
  "READY_AWAITING_START" -> strings.readyWordLabel
  "NO_VALID_CANDIDATE" -> strings.noTradeLabel
  else -> raw
}

private fun candidateStatusLabel(strings: AppStrings, raw: String): String = when (raw) {
  "EXECUTED" -> strings.executedLabel
  "SELECTED" -> strings.selectedWordLabel
  "STANDBY_VALID" -> strings.backupValidLabel
  "REJECTED_TECHNICAL" -> strings.noSignalLabel
  "REJECTED_STRATEGY" -> strings.strategyFailLabel
  "REJECTED_ELIGIBILITY" -> strings.eligibilityFailLabel
  "REJECTED_RISK" -> strings.riskFailLabel
  else -> raw
}
