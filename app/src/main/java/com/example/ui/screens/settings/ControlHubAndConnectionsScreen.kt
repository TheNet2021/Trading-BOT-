package com.example.ui.screens.settings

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.model.AiConfig
import com.example.data.model.BinanceStatus
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.BinanceDiagnosticsResponse
import com.example.domain.AppStrings
import com.example.domain.AutonomousAiAgent
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.SecurityGuardBanner
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun ControlHubScreen(
  strings: AppStrings,
  onNavigate: (String) -> Unit
) {
  val items = listOf(
    Triple("performance", strings.screenAiPerformance, Icons.Default.Analytics),
    Triple("strategies", strings.screenStrategies, Icons.Default.TrendingUp),
    Triple("tools", strings.screenTools, Icons.Default.Build),
    Triple("notifications", strings.screenNotifications, Icons.Default.Notifications),
    Triple("history", strings.screenTradingHistory, Icons.Default.History),
    Triple("decisions", strings.screenAiDecisionLogs, Icons.Default.Psychology),
    Triple("binance", strings.screenBinanceConnection, Icons.Default.Hub),
    Triple("ai_config", strings.screenAiAgentConfig, Icons.Default.Bolt),
    Triple("capital", strings.screenCapitalManagement, Icons.Default.AccountBalanceWallet),
    Triple("risk", strings.screenRiskManagement, Icons.Default.Security),
    Triple("settings", strings.screenAppSettings, Icons.Default.Settings)
  )

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    item {
      Column {
        Text("Control & Trading Suite", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
        Text("Strategies, 15 Quant Tools, Binance USD-M Futures Security & AI Configuration.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
      }
    }
    items(items, key = { it.first }) { (route, title, icon) ->
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(60.dp)
          .clip(RoundedCornerShape(16.dp))
          .background(DarkNavySurface)
          .border(1.dp, CardBorderNavy, RoundedCornerShape(16.dp))
          .clickable { onNavigate(route) }
          .padding(horizontal = 16.dp)
          .testTag("hub_item_$route"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Icon(icon, contentDescription = title, tint = ElectricPurple, modifier = Modifier.size(22.dp))
          Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextSecondary)
      }
    }
  }
}

@Composable
fun BinanceConnectionScreen(
  binanceStatus: BinanceStatus,
  backendUrl: String,
  hasWorkerAuth: Boolean = true,
  hasLocalFallback: Boolean = false,
  workerHealthSummary: String? = null,
  binanceBalances: List<BinanceBalanceDto>,
  diagnostics: BinanceDiagnosticsResponse? = null,
  isBusy: Boolean,
  strings: AppStrings,
  onConnectBinance: (apiKey: String, apiSecret: String, env: String) -> Unit,
  onDisconnectBinance: () -> Unit,
  onSyncBalances: () -> Unit,
  onRunDiagnostics: (env: String) -> Unit = {},
  onAutoVerifyDiagnostics: () -> Unit = {},
  onOpenSettings: () -> Unit
) {
  var apiKey by remember { mutableStateOf("") }
  var apiSecret by remember { mutableStateOf("") }
  var env by remember {
    mutableStateOf(
      if (binanceStatus.connected && binanceStatus.environment == "TESTNET" && hasLocalFallback) "TESTNET" else "MAINNET"
    )
  }

  LaunchedEffect(backendUrl, hasWorkerAuth) {
    onAutoVerifyDiagnostics()
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenBinanceConnection, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
    }

    if (backendUrl.isBlank()) {
      item {
        TerminalCard(borderColor = ElectricBlue.copy(alpha = 0.55f)) {
          Text("Direct Keystore Mode Active (Cloudflare Worker Optional)", style = MaterialTheme.typography.titleMedium, color = ElectricBlue)
          Text(
            "You can connect Binance USD-M Futures keys directly from your phone using hardware-backed Android Keystore (AES-256-GCM), which bypasses Cloudflare Edge WAF HTTP 403 blocks.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
          OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_open_settings_button")
          ) {
            Text(strings.screenAppSettings)
          }
        }
      }
    } else if (!hasWorkerAuth) {
      item {
        TerminalCard(borderColor = WarningAmber.copy(alpha = 0.7f)) {
          Text("Direct Keystore Active (Worker Token Not Set)", style = MaterialTheme.typography.titleMedium, color = WarningAmber)
          Text(
            "Connecting Binance below will verify directly from your phone and store your keys encrypted in Android Keystore. Optionally set Worker Access Token in Settings to also enable Cloudflare Worker sync.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
          OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_missing_token_settings_button")
          ) {
            Text("Set Worker Access Token in Settings")
          }
        }
      }
    }

    item {
      SecurityGuardBanner(futuresNote = strings.binanceFuturesOnlyNote, keyNote = strings.aiAgentSecurityNote)
    }

    item {
      TerminalCard(borderColor = ElectricBlue.copy(alpha = 0.45f)) {
        Text("Connection Diagnostics", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        MetricKeyValueRow(
          "Account Link",
          if (binanceStatus.connected) "CONNECTED (${binanceStatus.environment})" else "DISCONNECTED (Public Feed Active)",
          if (binanceStatus.connected) ProfitEmerald else WarningAmber
        )
        MetricKeyValueRow("API Key Mask", binanceStatus.maskedApiKey.ifBlank { "None" }, ElectricBlue)
        MetricKeyValueRow("USD-M Futures Trading", if (binanceStatus.futuresPermissionVerified) "VERIFIED" else "PENDING", if (binanceStatus.futuresPermissionVerified) ProfitEmerald else TextMuted)
        MetricKeyValueRow("Withdrawals Blocked", if (binanceStatus.withdrawalsDisabledVerified) "VERIFIED DISABLED" else "REQUIRED", ProfitEmerald)
        if (binanceStatus.connected) {
          MetricKeyValueRow("Futures Wallet Balance", "$${"%.4f".format(binanceStatus.walletBalanceUsdt)} USDT", ElectricBlue)
          MetricKeyValueRow("Available Margin", "$${"%.4f".format(binanceStatus.availableMarginUsdt)} USDT", ProfitEmerald)
        }
        MetricKeyValueRow(
          "Edge-WAF Direct Bypass",
          if (hasLocalFallback) "KEYSTORE READY (Device Direct)" else "NOT SAVED ON DEVICE",
          if (hasLocalFallback) ProfitEmerald else WarningAmber
        )
        val syncHasError = binanceStatus.lastSyncMessage.contains("failed", ignoreCase = true) ||
          binanceStatus.lastSyncMessage.contains("blocked", ignoreCase = true) ||
          binanceStatus.lastSyncMessage.contains("403", ignoreCase = true) ||
          binanceStatus.lastSyncMessage.contains("451", ignoreCase = true) ||
          binanceStatus.lastSyncMessage.contains("-2015", ignoreCase = true)
        Text(
          binanceStatus.lastSyncMessage,
          style = MaterialTheme.typography.bodyMedium,
          color = if (syncHasError) LossCrimson else TextSecondary
        )
        if (!hasLocalFallback && binanceStatus.connected) {
          Text(
            if (binanceStatus.environment == "TESTNET") {
              "Your Worker is linked to TESTNET ($0.0000) and Cloudflare is hitting Binance HTTP 403. For your real Binance Futures wallet ($1.80 etc.), choose Futures Mainnet below and enter your Mainnet API Key & Secret once to enable direct device sync."
            } else {
              "Tip: Cloudflare is hitting Binance Edge WAF (HTTP 403). Re-enter your API Key & Secret below once to store an encrypted Android Keystore copy for direct device sync."
            },
            style = MaterialTheme.typography.labelMedium,
            color = WarningAmber
          )
        }
        if (backendUrl.isNotBlank()) {
          MetricKeyValueRow(
            "Worker Endpoint",
            backendUrl.removePrefix("https://"),
            if (diagnostics?.checks?.any { it.key == "CLOUDFLARE_CONNECTED" && it.ok } == true) ProfitEmerald else ElectricBlue
          )
        }
        if (!workerHealthSummary.isNullOrBlank()) {
          Text(
            workerHealthSummary,
            style = MaterialTheme.typography.labelMedium,
            color = if (workerHealthSummary.contains("FAILED", true) || workerHealthSummary.contains("FAIL", true)) WarningAmber else ProfitEmerald
          )
        }
        if (diagnostics != null) {
          MetricKeyValueRow(
            "Cloudflare Edge PoP",
            "${diagnostics.cloudflareColo} (${diagnostics.cloudflareCountry})",
            ElectricBlue
          )
          MetricKeyValueRow(
            "Trading Reachable",
            if (diagnostics.tradingReachable) "YES (${diagnostics.environment})" else "BLOCKED",
            if (diagnostics.tradingReachable) ProfitEmerald else LossCrimson
          )
          if (diagnostics.summary.isNotBlank()) {
            MetricKeyValueRow(
              "10-Point Readiness",
              diagnostics.summary,
              if (diagnostics.overallReady) ProfitEmerald else WarningAmber
            )
          }
          if (diagnostics.geoRestrictedDetected) {
            Text(
              "HTTP 451 geo-restriction detected from this Cloudflare PoP. Public market data & direct device bypass remain available.",
              style = MaterialTheme.typography.labelMedium,
              color = WarningAmber
            )
          }
          diagnostics.hosts.forEach { host ->
            MetricKeyValueRow(
              host.host.removePrefix("https://"),
              "HTTP ${host.httpStatus} • ${host.latencyMs}ms",
              if (host.ok) ProfitEmerald else if (host.geoRestricted451) WarningAmber else LossCrimson
            )
          }
          if (diagnostics.checks.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("10-Point Execution & Safety Checklist", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            diagnostics.checks.forEach { chk ->
              val statusColor = when (chk.status.uppercase()) {
                "PASS" -> ProfitEmerald
                "WARN" -> WarningAmber
                else -> LossCrimson
              }
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(10.dp))
                  .background(DeepBlack.copy(alpha = 0.45f))
                  .border(1.dp, statusColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                  .padding(10.dp)
                  .testTag("diag_check_${chk.key}"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    chk.label.ifBlank { chk.key },
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                  )
                  Spacer(Modifier.width(8.dp))
                  StatusPill(chk.status, statusColor)
                }
                val codeInfo = buildString {
                  if (chk.component.isNotBlank()) append(chk.component)
                  if (chk.httpStatus > 0) append(" • HTTP ${chk.httpStatus}")
                  if (chk.binanceCode != null) append(" • Binance ${chk.binanceCode}")
                }
                if (codeInfo.isNotBlank()) {
                  Text(codeInfo, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                if (chk.message.isNotBlank()) {
                  Text(chk.message, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                if (chk.recommendedAction.isNotBlank() && chk.recommendedAction != "Ready") {
                  Text(
                    "Action: ${chk.recommendedAction}",
                    style = MaterialTheme.typography.labelSmall,
                    color = WarningAmber
                  )
                }
              }
            }
          }
        }
        OutlinedButton(
          onClick = { onRunDiagnostics(env) },
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_diagnostics_button")
        ) {
          if (isBusy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ElectricBlue)
            Spacer(Modifier.width(8.dp))
            Text("Testing $env...")
          } else {
            Text("Run Cloudflare + Device Diagnostics ($env)")
          }
        }
      }
    }

    if (binanceStatus.connected) {
      item {
        TerminalCard(borderColor = ProfitEmerald.copy(alpha = 0.45f)) {
          Text("Live Synced USD-M Futures Balances", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          if (binanceBalances.isEmpty()) {
            Text(
              if (!hasLocalFallback) "Cloudflare Worker cannot sync due to Edge WAF 403. Save your API Key & Secret below to sync directly from your device."
              else "Tap Sync to fetch current USD-M Futures wallet & margin balances.",
              style = MaterialTheme.typography.bodyMedium,
              color = if (!hasLocalFallback) WarningAmber else TextSecondary
            )
          } else {
            binanceBalances.forEach { bal ->
              MetricKeyValueRow(bal.asset, "Avail ${"%.6f".format(bal.free)} | Margin/Locked ${"%.6f".format(bal.locked)}", ElectricBlue)
            }
          }
          OutlinedButton(
            onClick = onSyncBalances,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_sync_balances_button")
          ) {
            if (isBusy) {
              CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = ElectricBlue)
              Spacer(Modifier.width(8.dp))
              Text("Syncing...")
            } else {
              Icon(Icons.Default.Sync, contentDescription = null)
              Spacer(Modifier.width(8.dp))
              Text("Sync Futures Balances")
            }
          }
        }
      }
    }

    item {
      TerminalCard {
        Text("Link API Key (Device Keystore + Cloud Vault)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(selected = env == "MAINNET", onClick = { env = "MAINNET" }, label = { Text("Futures Mainnet") })
          FilterChip(selected = env == "TESTNET", onClick = { env = "TESTNET" }, label = { Text("Futures Testnet") })
        }
        Text(
          if (env == "MAINNET") {
            "Use Futures Mainnet for your real Binance USD-M Futures wallet (e.g. $1.80 USDT). Saved encrypted on your phone to bypass Cloudflare 403."
          } else {
            "Use Futures Testnet only with demo keys generated at testnet.binancefuture.com (Mainnet keys will fail with -2015 on Testnet)."
          },
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary
        )
        OutlinedTextField(
          value = apiKey,
          onValueChange = { apiKey = it },
          label = { Text("Binance USD-M Futures API Key ($env)") },
          leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("binance_api_key_input")
        )
        OutlinedTextField(
          value = apiSecret,
          onValueChange = { apiSecret = it },
          label = { Text("Binance API Secret (Encrypted Keystore)") },
          leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("binance_api_secret_input")
        )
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
          if (isBusy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DeepBlack)
            Spacer(Modifier.width(8.dp))
            Text("Connecting $env...", fontWeight = FontWeight.Bold)
          } else {
            Icon(Icons.Default.VerifiedUser, contentDescription = strings.connectBinance)
            Spacer(Modifier.width(8.dp))
            Text("${strings.connectBinance} ($env)", fontWeight = FontWeight.Bold)
          }
        }
        if (binanceStatus.connected) {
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

@Composable
fun AiAgentConfigScreen(
  aiConfig: AiConfig,
  isBusy: Boolean,
  strings: AppStrings,
  onSaveAiConfig: (AiConfig) -> Unit,
  onTestConnection: () -> Unit
) {
  var modelId by remember(aiConfig.modelId) {
    mutableStateOf(AutonomousAiAgent.sanitizeSupportedModel(aiConfig.modelId))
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
      Text(strings.screenAiAgentConfig, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
    }

    item {
      TerminalCard(borderColor = ElectricPurple.copy(alpha = 0.5f)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          StatusPill("${aiConfig.connectionStatus} (${aiConfig.lastLatencyMs} ms)", if (aiConfig.connectionStatus == "CONNECTED") ProfitEmerald else ElectricBlue)
          StatusPill("Auto-Failover", ElectricBlue)
        }
        Text(strings.aiAgentSecurityNote, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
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
      TerminalCard {
        Text("AI Reasoning Model & Sensitivity", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(selected = modelId == "gemini-4-hydrogen", onClick = { modelId = "gemini-4-hydrogen" }, label = { Text("Gemini 4 Hydrogen") })
          FilterChip(selected = modelId == "gemini-3.8-flash", onClick = { modelId = "gemini-3.8-flash" }, label = { Text("3.8 Flash") })
          FilterChip(selected = modelId == "gemini-3.5-flash-lite", onClick = { modelId = "gemini-3.5-flash-lite" }, label = { Text("3.5 Flash-Lite") })
        }
        OutlinedTextField(value = modelId, onValueChange = { modelId = it }, label = { Text("Active Model ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Temperature: ${"%.2f".format(temperature)}", style = MaterialTheme.typography.labelMedium)
        Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..0.8f)
        Text("Min Entry Confidence: ${(minConfidence * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = minConfidence, onValueChange = { minConfidence = it }, valueRange = 0.55f..0.95f)
        Text("Autonomous Scan Interval: ${intervalSec.toInt()}s", style = MaterialTheme.typography.labelMedium)
        Slider(value = intervalSec, onValueChange = { intervalSec = it }, valueRange = 20f..600f)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Allow NO_TRADE Preservation", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          Switch(checked = allowNoTrade, onCheckedChange = { allowNoTrade = it })
        }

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
