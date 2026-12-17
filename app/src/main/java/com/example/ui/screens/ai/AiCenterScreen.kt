package com.example.ui.screens.ai

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.EngineState
import com.example.data.remote.AiTelemetryResponse
import com.example.data.remote.EligibilityReportDto
import com.example.data.remote.RankedSelectionReportDto
import com.example.data.repository.FundingRateItem
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import com.example.domain.AgentChatMessage
import com.example.domain.AiGatewayRuntimeUiState
import com.example.domain.AiProviderCatalog
import com.example.domain.AppStrings
import com.example.domain.IndicatorSnapshot
import com.example.domain.LiveEngineEvent
import com.example.domain.ScannerCategory
import com.example.domain.SelfDiagnosisUiModel
import com.example.domain.StrategyGateResult
import com.example.domain.VolatilitySnapshot
import com.example.domain.formatCryptoPrice
import com.example.ui.AiStreamState
import com.example.ui.ChartVisionUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.OrderEligibilityPanel
import com.example.ui.components.RankedCandidatesPanel
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.SelfDiagnosisCard
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun AiCenterScreen(
  aiConfig: AiConfig,
  engineState: EngineState,
  indicatorSnapshot: IndicatorSnapshot?,
  volatility: VolatilitySnapshot?,
  fundingRate: FundingRateItem? = null,
  decisions: List<AiDecisionLog>,
  aiStreamState: AiStreamState,
  chatHistory: List<AgentChatMessage>,
  chartVisionState: ChartVisionUiState,
  selectedChartBitmap: android.graphics.Bitmap?,
  isBusy: Boolean,
  strings: AppStrings,
  lastScannedMarketsCount: Int = 0,
  lastStrategyGate: StrategyGateResult? = null,
  liveActivityFeed: List<LiveEngineEvent> = emptyList(),
  keepTrackingEnabled: Boolean = true,
  scanAllMarkets: Boolean = false,
  scannerCategory: String = ScannerCategory.normalize(null, scanAllMarkets),
  selfDiagnosis: SelfDiagnosisUiModel? = null,
  eligibilityReport: EligibilityReportDto? = null,
  rankedSelection: RankedSelectionReportDto? = null,
  preferredProvider: String = AiProviderCatalog.MODE_AUTO,
  preferredModel: String = "",
  allowProviderFailover: Boolean = true,
  aiTelemetry: AiTelemetryResponse? = null,
  gatewayRuntime: AiGatewayRuntimeUiState = AiGatewayRuntimeUiState(),
  liveEnginePhase: String = "IDLE",
  onAnalyzeNow: () -> Unit,
  onCheckEligibility: () -> Unit = {},
  onFixDiagnosis: ((SelfDiagnosisUiModel) -> Unit)? = null,
  onOpenPerformance: () -> Unit = {},
  onAskAgent: (String) -> Unit,
  onClearChat: () -> Unit,
  onAnalyzeChartUri: (Uri, String) -> Unit,
  onClearChartVision: () -> Unit,
  onOpenConfig: () -> Unit
) {
  var activeSubTab by remember { mutableStateOf("ANALYSIS") }
  var chartNote by remember { mutableStateOf("") }
  var chatInput by remember { mutableStateOf("") }

  val photoPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia()
  ) { uri ->
    if (uri != null) onAnalyzeChartUri(uri, chartNote)
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      GlowHeroCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val reqOpt = AiProviderCatalog.findOption(gatewayRuntime.requestedMode.ifBlank { preferredProvider })
            val activeOpt = AiProviderCatalog.findOption(gatewayRuntime.activeProvider)
            val modelLabel = gatewayRuntime.activeModel.ifBlank {
              preferredModel.ifBlank { aiConfig.modelId }.ifBlank { activeOpt.defaultModel }
            }
            val failoverText = if (gatewayRuntime.allowFailover) "ON" else "Pinned"
            val gatewayBadgeColor = when (gatewayRuntime.gatewayStatus) {
              "HEALTHY" -> ProfitEmerald
              "FAILOVER_ACTIVE" -> ElectricBlue
              "ERROR", "UNCONFIGURED" -> LossCrimson
              else -> WarningAmber
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(strings.screenAiAgent, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
              StatusPill(text = gatewayRuntime.gatewayStatusLabel, color = gatewayBadgeColor)
            }
            Text(
              "AI Gateway: ${reqOpt.shortLabel} • Failover: $failoverText • Stage: $liveEnginePhase",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
            Text(
              "Active: ${activeOpt.shortLabel} ($modelLabel)",
              style = MaterialTheme.typography.labelMedium,
              color = ElectricBlue,
              fontWeight = FontWeight.SemiBold
            )
            Text(
              "Healthy: ${gatewayRuntime.healthyCount}/4 • Reachable: ${gatewayRuntime.reachableCount}/4 • Configured: ${gatewayRuntime.configuredCount}/4 • ${gatewayRuntime.totalTokensUsed} tok",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted
            )
            if (gatewayRuntime.switchReason.isNotBlank()) {
              Text(
                gatewayRuntime.switchReason,
                style = MaterialTheme.typography.labelSmall,
                color = when (gatewayRuntime.gatewayStatus) {
                  "HEALTHY" -> ProfitEmerald
                  "FAILOVER_ACTIVE" -> WarningAmber
                  "ERROR", "UNCONFIGURED" -> LossCrimson
                  else -> TextSecondary
                }
              )
            }
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = onOpenPerformance,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("ai_open_performance_button")
            ) {
              Icon(Icons.Default.Analytics, contentDescription = strings.screenAiPerformance, tint = ProfitEmerald)
            }
            IconButton(
              onClick = onOpenConfig,
              modifier = Modifier.minimumInteractiveComponentSize().testTag("ai_open_config_button")
            ) {
              Icon(Icons.Default.Settings, contentDescription = "AI Config", tint = ElectricBlue)
            }
          }
        }
        Text(
          "Zero-fabrication policy: AI decisions verify live Binance telemetry & R:R geometry. Forecasts are probabilistic, not guaranteed.",
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
            onClick = onAnalyzeNow,
            enabled = !isBusy,
            modifier = Modifier.weight(1f).height(48.dp).testTag("ai_scan_now_button"),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple)
          ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null)
            Text(strings.scanMarketsNow, fontWeight = FontWeight.Bold)
          }
          OutlinedButton(
            onClick = {
              photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            modifier = Modifier.height(48.dp).testTag("ai_chart_vision_button")
          ) {
            Icon(Icons.Default.ImageSearch, contentDescription = "Scan Chart Image", tint = ElectricBlue)
            Text("Vision")
          }
        }
      }
    }

    item {
      SegmentedTabRow(
        options = listOf("ANALYSIS" to "Quant Signals", "VISION" to "Chart Vision", "CHAT" to "AI Chat"),
        selectedKey = activeSubTab,
        onSelect = { activeSubTab = it }
      )
    }

    when (activeSubTab) {
      "ANALYSIS" -> {
        item {
          TerminalCard(borderColor = ElectricBlue.copy(alpha = 0.45f)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text("Strategy Gate & Market Scan", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              StatusPill(
                text = "${ScannerCategory.label(scannerCategory, strings.isArabic).uppercase(Locale.US)} ($lastScannedMarketsCount)",
                color = ElectricBlue
              )
            }
            MetricKeyValueRow(
              "KEEP TRACKING Guard",
              if (keepTrackingEnabled) "ACTIVE (Breakeven + ATR Trail)" else "PAUSED",
              if (keepTrackingEnabled) ProfitEmerald else WarningAmber
            )
            if (lastStrategyGate != null) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(lastStrategyGate.summaryReason, style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.weight(1f))
                StatusPill(if (lastStrategyGate.passed) "PASSED" else "BLOCKED", if (lastStrategyGate.passed) ProfitEmerald else WarningAmber)
              }
              lastStrategyGate.checks.forEach { chk ->
                Row(
                  modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                      imageVector = if (chk.passed) Icons.Default.CheckCircle else Icons.Default.Close,
                      contentDescription = null,
                      tint = if (chk.passed) ProfitEmerald else LossCrimson,
                      modifier = Modifier.size(16.dp)
                    )
                    Text(chk.label, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                  }
                  Text(chk.detail, style = MaterialTheme.typography.labelSmall, color = if (chk.passed) ProfitEmerald else WarningAmber)
                }
              }
            } else {
              Text("Run Scan or START AI to inspect multi-market scoring and Strategy Gate checks.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
          }
        }

        if (selfDiagnosis != null) {
          item {
            SelfDiagnosisCard(
              diagnosis = selfDiagnosis,
              onFixAction = onFixDiagnosis
            )
          }
        }

        item {
          RankedCandidatesPanel(
            report = rankedSelection,
            isBusy = isBusy,
            onScanNow = onAnalyzeNow,
            compact = false,
            selfDiagnosis = selfDiagnosis,
            onFixDiagnosis = onFixDiagnosis
          )
        }

        item {
          OrderEligibilityPanel(
            report = eligibilityReport,
            isBusy = isBusy,
            onRefreshEligibility = onCheckEligibility,
            compact = false
          )
        }

        if (liveActivityFeed.isNotEmpty()) {
          item {
            val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
            TerminalCard {
              Text(strings.liveFeedTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              liveActivityFeed.take(5).forEach { ev ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                  Text("[${ev.phase}] ${ev.title}", style = MaterialTheme.typography.labelMedium, color = if (ev.isPositive) ProfitEmerald else WarningAmber, modifier = Modifier.weight(1f))
                  Text(timeFmt.format(Date(ev.timestampMs)), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                if (ev.detail.isNotBlank()) {
                  Text(ev.detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
              }
            }
          }
        }

        if (indicatorSnapshot != null) {
          item {
            TerminalCard {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Quant Perp Matrix (${indicatorSnapshot.symbol})", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                StatusPill(
                  text = "${indicatorSnapshot.trendBias} (${com.example.domain.formatScoreDisplay(indicatorSnapshot.quantScore)})",
                  color = if (indicatorSnapshot.quantScore >= 0.0) ProfitEmerald else LossCrimson
                )
              }
              MetricKeyValueRow("RSI (14) / ADX (14)", "${"%.1f".format(indicatorSnapshot.rsi14)} • ADX ${"%.1f".format(indicatorSnapshot.adx14)}")
              MetricKeyValueRow("EMA Stack / Regime", "${indicatorSnapshot.emaAlignment} • ${indicatorSnapshot.setupRegime}", ElectricBlue)
              MetricKeyValueRow("VWAP / Dist %", "${formatCryptoPrice(indicatorSnapshot.vwap)} (${if (indicatorSnapshot.vwapDistancePct >= 0) "+" else ""}${"%.2f".format(indicatorSnapshot.vwapDistancePct)}%)")
              MetricKeyValueRow("Support / Resistance", "${formatCryptoPrice(indicatorSnapshot.recentSupport)} / ${formatCryptoPrice(indicatorSnapshot.recentResistance)}")
              if (fundingRate != null) {
                MetricKeyValueRow(
                  "8h Perp Funding Rate",
                  "${if (fundingRate.fundingRatePct >= 0) "+" else ""}${"%.4f".format(fundingRate.fundingRatePct)}%",
                  if (fundingRate.fundingRatePct >= 0) ProfitEmerald else LossCrimson
                )
              }
              if (volatility != null) {
                MetricKeyValueRow("Volatility Regime", "${volatility.regime} (ATR ${"%.2f".format(volatility.atrPct)}%)")
              }
            }
          }
        }

        if (decisions.isEmpty()) {
          item {
            TerminalCard {
              Text(
                text = "No structured signals generated yet. Tap Analyze Markets Now to scan ${ScannerCategory.label(scannerCategory, strings.isArabic)}.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
              )
            }
          }
        } else {
          items(decisions.take(15), key = { it.id }) { dec ->
            val actColor = when (dec.action) {
              "BUY", "LONG" -> ProfitEmerald
              "SELL", "SHORT" -> LossCrimson
              else -> WarningAmber
            }
            TerminalCard(borderColor = actColor.copy(alpha = 0.45f)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${dec.symbol} • ${dec.action}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  StatusPill("${(dec.confidence * 100).toInt()}%", ElectricBlue)
                  StatusPill(if (dec.riskApproved) "VALIDATED" else "BLOCKED", if (dec.riskApproved) ProfitEmerald else WarningAmber)
                }
              }
              MetricKeyValueRow("Entry Zone", formatCryptoPrice(dec.entryPrice))
              MetricKeyValueRow("Stop-Loss / Take-Profit", "${formatCryptoPrice(dec.stopLoss)} / ${formatCryptoPrice(dec.takeProfit)}")
              MetricKeyValueRow("Risk : Reward", "1 : ${"%.2f".format(dec.riskRewardRatio)}")
              Text(dec.technicalSummary, style = MaterialTheme.typography.labelSmall, color = ElectricBlue)
              Text(dec.reasoning, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
              if (dec.rejectionReason.isNotBlank()) {
                Text("Guard Note: ${dec.rejectionReason}", style = MaterialTheme.typography.labelSmall, color = WarningAmber)
              }
            }
          }
        }
      }

      "VISION" -> {
        item {
          TerminalCard {
            Text("Multimodal Chart Screenshot Reader", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            OutlinedTextField(
              value = chartNote,
              onValueChange = { chartNote = it },
              label = { Text("Optional context (timeframe, LONG/SHORT Perp setup)") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Button(
                onClick = {
                  photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier.weight(1f)
              ) { Text("Pick Chart Image") }
              if (selectedChartBitmap != null) {
                OutlinedButton(onClick = onClearChartVision) { Text("Clear") }
              }
            }
            if (selectedChartBitmap != null) {
              Image(
                bitmap = selectedChartBitmap.asImageBitmap(),
                contentDescription = "Selected Trading Chart",
                modifier = Modifier
                  .fillMaxWidth()
                  .height(190.dp)
                  .clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Fit
              )
            }
            when (chartVisionState) {
              ChartVisionUiState.Idle -> Text("Upload any Binance or TradingView chart to inspect MA slope, S/R, volume, and verified SL/TP geometry.", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
              ChartVisionUiState.Analyzing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Analyzing chart pattern & validating geometry...", color = ElectricBlue)
              }
              is ChartVisionUiState.Error -> Text(chartVisionState.message, color = LossCrimson)
              is ChartVisionUiState.Success -> {
                val res = chartVisionState.analysis
                MetricKeyValueRow("Pair / Market", "${res.symbol} (${res.marketType})")
                MetricKeyValueRow("Verdict / Confidence", "${res.action} (${(res.confidence * 100).toInt()}%)", if (res.geometryVerified) ProfitEmerald else WarningAmber)
                MetricKeyValueRow("Entry / SL / TP", "${formatCryptoPrice(res.entryPrice)} / ${formatCryptoPrice(res.stopLoss)} / ${formatCryptoPrice(res.takeProfit)}")
                MetricKeyValueRow("S/R & R:R", "${formatCryptoPrice(res.supportLevel)} - ${formatCryptoPrice(res.resistanceLevel)} (1:${"%.2f".format(res.riskRewardRatio)})")
                Text("Pattern: ${res.patternDetected}", style = MaterialTheme.typography.labelSmall, color = ElectricBlue)
                Text("Invalidation: ${res.invalidationCondition}", style = MaterialTheme.typography.labelSmall, color = WarningAmber)
                Text(res.reasoning, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
              }
            }
          }
        }
      }

      "CHAT" -> {
        item {
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            listOf(
              "Evaluate focus coin trend, S/R, and R:R",
              "Should I open LONG/SHORT Futures now or stay flat?",
              "Review portfolio risk & daily drawdown"
            ).forEach { prompt ->
              AssistChip(onClick = { onAskAgent(prompt) }, label = { Text(prompt) })
            }
          }
        }

        items(chatHistory, key = { it.id }) { msg ->
          TerminalCard(
            borderColor = if (msg.isUser) ElectricBlue.copy(alpha = 0.5f) else ElectricPurple.copy(alpha = 0.5f),
            padding = 12.dp
          ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(if (msg.isUser) "You" else "NEMOTRADE AI", style = MaterialTheme.typography.labelSmall, color = if (msg.isUser) ElectricBlue else ElectricPurple)
              if (msg.modelUsed.isNotBlank()) Text(msg.modelUsed, style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
            Text(msg.text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          }
        }

        if (aiStreamState is AiStreamState.Streaming) {
          item {
            TerminalCard(borderColor = ElectricPurple, padding = 12.dp) {
              Text("Streaming (${aiStreamState.modelUsed})...", style = MaterialTheme.typography.labelSmall, color = ElectricBlue)
              Text(aiStreamState.text, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            }
          }
        } else if (aiStreamState is AiStreamState.Loading) {
          item { CircularProgressIndicator(modifier = Modifier.size(24.dp)) }
        } else if (aiStreamState is AiStreamState.Error) {
          item { Text(aiStreamState.message, color = LossCrimson) }
        }

        item {
          Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = chatInput,
              onValueChange = { chatInput = it },
              placeholder = { Text("Ask Quant AI about setups, risk, levels...") },
              modifier = Modifier.weight(1f),
              singleLine = true
            )
            IconButton(
              onClick = {
                val q = chatInput
                chatInput = ""
                onAskAgent(q)
              },
              enabled = aiStreamState !is AiStreamState.Loading
            ) {
              Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Question", tint = ElectricPurple)
            }
          }
          if (chatHistory.isNotEmpty()) {
            TextButton(onClick = onClearChat) { Text("Clear Chat History", color = TextMuted) }
          }
        }
      }
    }
  }
}
