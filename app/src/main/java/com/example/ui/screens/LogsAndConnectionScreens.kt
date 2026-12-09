package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.BinanceStatus
import com.example.data.model.TradeRecord
import com.example.data.remote.BinanceBalanceDto
import com.example.domain.AppStrings
import com.example.domain.formatCryptoPrice
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.MetricTile
import com.example.ui.components.StatusPill
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

// 5. TRADING HISTORY SCREEN
@Composable
fun TradingHistoryScreen(
  trades: List<TradeRecord>,
  strings: AppStrings
) {
  var modeFilter by remember { mutableStateOf("ALL") }
  var symbolQuery by remember { mutableStateOf("") }
  val filtered = trades.filter { t ->
    (modeFilter == "ALL" || t.mode == modeFilter) &&
      (symbolQuery.isBlank() || t.symbol.contains(symbolQuery.trim(), ignoreCase = true))
  }
  val closedSells = filtered.filter { it.side == "SELL" }
  val wins = closedSells.count { it.realizedPnlUsdt > 0.0 }
  val winRate = if (closedSells.isNotEmpty()) (wins * 100.0 / closedSells.size) else 0.0
  val netPnl = filtered.sumOf { it.realizedPnlUsdt }
  val totalFees = filtered.sumOf { it.feeUsdt }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    item {
      Text(strings.screenTradingHistory, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
      Spacer(Modifier.height(8.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        MetricTile("Trades", "${filtered.size}", ElectricBlue, modifier = Modifier.weight(1f))
        MetricTile("Win Rate", "${"%.0f".format(winRate)}%", if (winRate >= 50) ProfitEmerald else WarningAmber, modifier = Modifier.weight(1f))
        MetricTile("Net PnL", "${if (netPnl >= 0) "+" else ""}${"%.2f".format(netPnl)}", if (netPnl >= 0) ProfitEmerald else LossCrimson, subtitle = "Fees $${"%.2f".format(totalFees)}", modifier = Modifier.weight(1f))
      }
      Spacer(Modifier.height(10.dp))
      OutlinedTextField(
        value = symbolQuery,
        onValueChange = { symbolQuery = it },
        label = { Text("Filter by Spot pair (e.g. BTCUSDT)") },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("history_symbol_filter")
      )
      Spacer(Modifier.height(8.dp))
      Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        listOf("ALL", "PAPER", "TESTNET", "LIVE").forEach { m ->
          FilterChip(selected = modeFilter == m, onClick = { modeFilter = m }, label = { Text(m) })
        }
      }
    }

    if (filtered.isEmpty()) {
      item {
        GlassSurfaceCard {
          Text(strings.noDataYet, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
      }
    } else {
      items(filtered, key = { it.id }) { trade ->
        GlassSurfaceCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column {
              Text("${trade.side} ${trade.symbol}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
              Text(
                text = "${trade.mode} • ${trade.orderType} • #${trade.binanceOrderId.takeLast(10)}",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
              )
            }
            StatusPill(
              text = trade.status,
              color = if (trade.side == "BUY") ElectricBlue else ProfitEmerald
            )
          }
          Spacer(Modifier.height(6.dp))
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
              text = "Qty ${"%.5f".format(trade.quantity)} @ ${formatCryptoPrice(trade.price)}",
              style = MaterialTheme.typography.bodyMedium,
              color = TextSecondary
            )
            Text(
              text = "Fee $${"%.3f".format(trade.feeUsdt)} | PnL ${"%.2f".format(trade.realizedPnlUsdt)}",
              style = MaterialTheme.typography.labelMedium,
              color = if (trade.realizedPnlUsdt >= 0) ProfitEmerald else LossCrimson
            )
          }
        }
      }
    }
  }
}

// 6. AI DECISION LOGS SCREEN
@Composable
fun AiDecisionLogsScreen(
  decisions: List<AiDecisionLog>,
  strings: AppStrings
) {
  var statusFilter by remember { mutableStateOf("ALL") }
  val filtered = decisions.filter { d ->
    when (statusFilter) {
      "APPROVED" -> d.riskApproved
      "NO_TRADE" -> d.action == "NO_TRADE" || d.action == "HOLD"
      "BLOCKED" -> !d.riskApproved && d.action != "NO_TRADE" && d.action != "HOLD"
      else -> true
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    item {
      Text(strings.screenAiDecisionLogs, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
      Text(
        text = "Persistent Firestore trading memory: approved trades, NO_TRADE pauses, and deterministic risk audits.",
        style = MaterialTheme.typography.bodyMedium,
        color = TextSecondary
      )
      Spacer(Modifier.height(8.dp))
      Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        listOf("ALL", "APPROVED", "NO_TRADE", "BLOCKED").forEach { f ->
          FilterChip(selected = statusFilter == f, onClick = { statusFilter = f }, label = { Text(f) })
        }
      }
    }

    if (filtered.isEmpty()) {
      item {
        GlassSurfaceCard {
          Text(strings.noDataYet, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
      }
    } else {
      items(filtered, key = { it.id }) { dec ->
        val badgeColor = when {
          dec.riskApproved -> ProfitEmerald
          dec.action == "NO_TRADE" || dec.action == "HOLD" -> ElectricBlue
          else -> WarningAmber
        }
        GlassSurfaceCard(borderColor = badgeColor.copy(alpha = 0.45f)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("${dec.action} • ${dec.symbol}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            StatusPill(
              text = "${(dec.confidence * 100).toInt()}% • R:R ${"%.2f".format(dec.riskRewardRatio)}",
              color = badgeColor
            )
          }
          Spacer(Modifier.height(6.dp))
          Text(
            text = "Entry ${formatCryptoPrice(dec.entryPrice)}  •  SL ${formatCryptoPrice(dec.stopLoss)}  •  TP ${formatCryptoPrice(dec.takeProfit)}",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
          )
          Spacer(Modifier.height(4.dp))
          Text(dec.technicalSummary, style = MaterialTheme.typography.labelMedium, color = ElectricBlue)
          Spacer(Modifier.height(4.dp))
          Text(dec.reasoning, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          if (dec.rejectionReason.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text("Risk Audit: ${dec.rejectionReason}", style = MaterialTheme.typography.labelSmall, color = WarningAmber)
          }
        }
      }
    }
  }
}

// 7. BINANCE CONNECTION SCREEN
@Composable
fun BinanceConnectionScreen(
  binanceStatus: BinanceStatus,
  backendUrl: String,
  binanceBalances: List<BinanceBalanceDto>,
  isBusy: Boolean,
  strings: AppStrings,
  onConnectBinance: (apiKey: String, apiSecret: String, env: String) -> Unit,
  onDisconnectBinance: () -> Unit,
  onSyncBalances: () -> Unit,
  onOpenSettings: () -> Unit
) {
  var apiKey by remember { mutableStateOf("") }
  var apiSecret by remember { mutableStateOf("") }
  var env by remember { mutableStateOf(if (binanceStatus.environment == "MAINNET") "MAINNET" else "TESTNET") }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenBinanceConnection, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }

    if (backendUrl.isBlank()) {
      item {
        GlassSurfaceCard(borderColor = WarningAmber.copy(alpha = 0.65f)) {
          Text("Cloud Trading Backend Required", style = MaterialTheme.typography.titleMedium, color = WarningAmber, fontWeight = FontWeight.Bold)
          Spacer(Modifier.height(6.dp))
          Text(
            text = "Binance API secrets are encrypted and signed strictly on your Cloud Run backend (deployed in europe-west2 or asia-southeast1 to prevent HTTP 451 geo-blocks). Configure your HTTPS backend URL in Settings first.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
          Spacer(Modifier.height(10.dp))
          OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_open_settings_button")
          ) {
            Text(strings.screenAppSettings)
          }
        }
      }
    }

    item {
      GlassSurfaceCard(borderColor = ElectricBlue.copy(alpha = 0.5f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          StatusPill(strings.spotOnlyBadge, ProfitEmerald)
          StatusPill(strings.withdrawalsDisabledBadge, ElectricBlue)
        }
        Spacer(Modifier.height(10.dp))
        Text(strings.binanceSpotOnlyNote, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Spacer(Modifier.height(6.dp))
        Text(
          text = "Checklist: 1) Enable Reading & Spot Trading only  2) Keep Withdrawals, Margin & Futures unchecked  3) Keys are AES-256-GCM encrypted in Firestore Vault.",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
        Spacer(Modifier.height(8.dp))
        Text(
          text = if (binanceStatus.connected) {
            "Connected (${binanceStatus.environment}) • Key: ${binanceStatus.maskedApiKey}"
          } else {
            binanceStatus.lastSyncMessage
          },
          style = MaterialTheme.typography.labelMedium,
          color = if (binanceStatus.connected) ProfitEmerald else WarningAmber
        )
      }
    }

    if (binanceStatus.connected) {
      item {
        GlassSurfaceCard(borderColor = ProfitEmerald.copy(alpha = 0.45f)) {
          Text("Live Synced Spot Balances", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          Spacer(Modifier.height(8.dp))
          if (binanceBalances.isEmpty()) {
            Text("Tap Sync to fetch current free & locked Binance Spot balances.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          } else {
            binanceBalances.forEach { bal ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                Text(bal.asset, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                  text = "Free ${"%.6f".format(bal.free)} | Locked ${"%.6f".format(bal.locked)}",
                  style = MaterialTheme.typography.labelMedium,
                  color = ElectricBlue
                )
              }
            }
          }
          Spacer(Modifier.height(10.dp))
          OutlinedButton(
            onClick = onSyncBalances,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_sync_balances_button")
          ) {
            Icon(Icons.Default.Sync, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Sync Spot Balances")
          }
        }
      }
    }

    item {
      GlassSurfaceCard {
        Text("Environment", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = env == "TESTNET",
            onClick = { env = "TESTNET" },
            label = { Text("Spot Testnet") }
          )
          FilterChip(
            selected = env == "MAINNET",
            onClick = { env = "MAINNET" },
            label = { Text("Spot Mainnet (Real)") }
          )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
          value = apiKey,
          onValueChange = { apiKey = it },
          label = { Text("Binance Spot API Key") },
          leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("binance_api_key_input")
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
          value = apiSecret,
          onValueChange = { apiSecret = it },
          label = { Text("Binance Spot API Secret (Encrypted Server-Side)") },
          leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("binance_api_secret_input")
        )
        Spacer(Modifier.height(14.dp))
        Button(
          onClick = {
            onConnectBinance(apiKey.trim(), apiSecret.trim(), env)
            apiSecret = ""
          },
          enabled = !isBusy && apiKey.length >= 16 && apiSecret.length >= 16,
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("connect_binance_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
          shape = RoundedCornerShape(14.dp)
        ) {
          Icon(Icons.Default.VerifiedUser, contentDescription = strings.connectBinance)
          Spacer(Modifier.width(8.dp))
          Text(strings.connectBinance, fontWeight = FontWeight.Bold)
        }
        if (binanceStatus.connected) {
          Spacer(Modifier.height(8.dp))
          OutlinedButton(
            onClick = onDisconnectBinance,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("disconnect_binance_button"),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = LossCrimson)
          ) {
            Text(strings.disconnectBinance)
          }
        }
      }
    }
  }
}

// 8. AI AGENT CONFIGURATION SCREEN
@Composable
fun AiAgentConfigScreen(
  aiConfig: AiConfig,
  isBusy: Boolean,
  strings: AppStrings,
  onSaveAiConfig: (AiConfig) -> Unit,
  onTestConnection: () -> Unit
) {
  var modelId by remember(aiConfig.modelId) {
    mutableStateOf(
      if (aiConfig.modelId.contains("nvidia", ignoreCase = true) || aiConfig.modelId.isBlank()) {
        "gemini-4-hydrogen"
      } else {
        aiConfig.modelId
      }
    )
  }
  var temperature by remember(aiConfig.temperature) { mutableFloatStateOf(aiConfig.temperature.toFloat()) }
  var minConfidence by remember(aiConfig.minConfidence) { mutableFloatStateOf(aiConfig.minConfidence.toFloat()) }
  var intervalSec by remember(aiConfig.analysisIntervalSec) { mutableFloatStateOf(aiConfig.analysisIntervalSec.toFloat()) }
  var allowNoTrade by remember(aiConfig.allowNoTrade) { mutableStateOf(aiConfig.allowNoTrade) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenAiAgentConfig, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }

    item {
      GlassSurfaceCard(borderColor = ElectricPurple.copy(alpha = 0.5f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          StatusPill(
            text = "${aiConfig.connectionStatus} (${aiConfig.lastLatencyMs} ms)",
            color = if (aiConfig.connectionStatus == "CONNECTED") ProfitEmerald else ElectricBlue,
            pulse = aiConfig.connectionStatus == "CONNECTED"
          )
          StatusPill("Auto-Failover Ready", ElectricBlue)
        }
        Spacer(Modifier.height(8.dp))
        Text(strings.aiAgentSecurityNote, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
          onClick = onTestConnection,
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("test_ai_agent_button")
        ) {
          Text(strings.testConnection)
        }
      }
    }

    item {
      GlassSurfaceCard {
        Text("AI Agent Reasoning Engine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          FilterChip(
            selected = modelId == "gemini-4-hydrogen",
            onClick = { modelId = "gemini-4-hydrogen" },
            label = { Text("Gemini 4 Hydrogen") }
          )
          FilterChip(
            selected = modelId == "gemini-3.8-flash",
            onClick = { modelId = "gemini-3.8-flash" },
            label = { Text("3.8 Flash") }
          )
          FilterChip(
            selected = modelId == "gemini-3.5-flash-lite",
            onClick = { modelId = "gemini-3.5-flash-lite" },
            label = { Text("3.5 Flash-Lite") }
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = "Primary model uses automatic 25s -> 35s transient failover to gemini-3.5-flash-lite so built APKs never hang on rate spikes.",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
          value = modelId,
          onValueChange = { modelId = it },
          label = { Text("Active AI Agent Model ID") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        Text("Temperature: ${"%.2f".format(temperature)}", style = MaterialTheme.typography.labelMedium)
        Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..0.8f)

        Text("Min Entry Confidence: ${(minConfidence * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = minConfidence, onValueChange = { minConfidence = it }, valueRange = 0.55f..0.95f)

        Text("Scan Cadence: ${intervalSec.toInt()}s", style = MaterialTheme.typography.labelMedium)
        Slider(value = intervalSec, onValueChange = { intervalSec = it }, valueRange = 20f..600f)

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Allow NO_TRADE Capital Preservation", style = MaterialTheme.typography.bodyMedium)
          Switch(checked = allowNoTrade, onCheckedChange = { allowNoTrade = it })
        }

        Spacer(Modifier.height(12.dp))
        Button(
          onClick = {
            onSaveAiConfig(
              aiConfig.copy(
                modelId = modelId.trim(),
                endpointHost = "firebase-ai-logic",
                temperature = temperature.toDouble(),
                minConfidence = minConfidence.toDouble(),
                analysisIntervalSec = intervalSec.toLong(),
                allowNoTrade = allowNoTrade
              )
            )
          },
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_ai_config_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
          shape = RoundedCornerShape(14.dp)
        ) {
          Text(strings.saveSettings, fontWeight = FontWeight.Bold)
        }
      }
    }
  }
}
