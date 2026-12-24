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
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import com.example.data.model.AiConfig
import com.example.data.model.BinanceStatus
import com.example.data.remote.AiProvidersTestResponse
import com.example.data.remote.AiTelemetryResponse
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.BinanceDiagnosticsResponse
import com.example.domain.AiGatewayRuntimeUiState
import com.example.domain.AiProviderCatalog
import com.example.domain.AppStrings
import com.example.domain.AutonomousAiAgent
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.SecurityGuardBanner
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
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
    Triple("trading_center", strings.tradingCenterLabel, Icons.Default.CandlestickChart),
    Triple("quick_trading", strings.quickTradingLabel, Icons.Default.Bolt),
    Triple("signal_trading", strings.signalTradingLabel, Icons.Default.Radar),
    Triple("micro_growth", strings.microGrowthLabel, Icons.AutoMirrored.Filled.TrendingUp),
    Triple("autonomous_engine", strings.autonomousEngineLabel, Icons.Default.Psychology),
    Triple("market_intelligence", strings.marketIntelligenceLabel, Icons.Default.Radar),
    Triple("capital_protection", strings.capitalProtectionLabel, Icons.Default.Security),
    Triple("profit_optimization", strings.profitOptimizationLabel, Icons.AutoMirrored.Filled.TrendingUp),
    Triple("self_learning", strings.selfLearningLabel, Icons.Default.Psychology),
    Triple("performance", strings.screenAiPerformance, Icons.Default.Analytics),
    Triple("strategies", strings.screenStrategies, Icons.AutoMirrored.Filled.TrendingUp),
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
        Text(strings.controlSuiteTitle, style = MaterialTheme.typography.headlineMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        Text(strings.controlSuiteSub, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
      }
    }
    items(items, key = { it.first }) { (route, title, icon) ->
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 64.dp)
          .clip(RoundedCornerShape(20.dp))
          .background(DarkNavySurface)
          .border(1.dp, CardBorderNavy, RoundedCornerShape(20.dp))
          .clickable { onNavigate(route) }
          .padding(horizontal = 16.dp)
          .testTag("hub_item_$route"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
          Icon(icon, contentDescription = title, tint = ElectricPurple, modifier = Modifier.size(24.dp))
          Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 2, modifier = Modifier.weight(1f))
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
  savedKeyMasks: Map<String, String?> = emptyMap(),
  workerHealthSummary: String? = null,
  binanceBalances: List<BinanceBalanceDto>,
  diagnostics: BinanceDiagnosticsResponse? = null,
  isBusy: Boolean,
  strings: AppStrings,
  onConnectBinance: (apiKey: String, apiSecret: String, env: String) -> Unit,
  onDisconnectBinance: (String) -> Unit,
  onSyncBalances: () -> Unit,
  onRunDiagnostics: (env: String) -> Unit = {},
  onAutoVerifyDiagnostics: () -> Unit = {},
  onOpenSettings: () -> Unit
) {
  var apiKey by remember { mutableStateOf("") }
  var apiSecret by remember { mutableStateOf("") }
  var showRevokeConfirm by remember { mutableStateOf(false) }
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
          PremiumOutlinedButton(
            text = strings.screenAppSettings,
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_open_settings_button"),
            accentColor = ElectricBlue
          )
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
          PremiumOutlinedButton(
            text = "Set Worker Access Token in Settings",
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_missing_token_settings_button"),
            accentColor = WarningAmber
          )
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
          Text(
            strings.diagHostsViaWorker,
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary
          )
          if (!diagnostics.kvBound ||
            diagnostics.checks.any { it.message.contains("KV=Ephemeral") }
          ) {
            Text(
              strings.diagKvEphemeralWarning,
              style = MaterialTheme.typography.labelMedium,
              color = WarningAmber
            )
          }
          // One row per host (older Workers probed twice): prefer the
          // successful probe, otherwise the latest status.
          diagnostics.hosts
            .groupBy { it.host }
            .values
            .map { rows -> rows.firstOrNull { it.ok } ?: rows.last() }
            .forEach { host ->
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
                  .background(TextPrimary.copy(alpha = 0.40f))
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
        PremiumOutlinedButton(
          text = if (isBusy) "Testing $env..." else "Run Cloudflare + Device Diagnostics ($env)",
          onClick = { onRunDiagnostics(env) },
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_diagnostics_button"),
          leadingIcon = Icons.Default.Refresh,
          accentColor = ElectricBlue,
          isLoading = isBusy
        )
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
          PremiumOutlinedButton(
            text = if (isBusy) "Syncing..." else "Sync Futures Balances",
            onClick = onSyncBalances,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_sync_balances_button"),
            leadingIcon = Icons.Default.Sync,
            accentColor = ElectricBlue,
            isLoading = isBusy
          )
        }
      }
    }

    item {
      TerminalCard {
        Text("Link API Key (Device Keystore + Cloud Vault)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(
            selected = env == "MAINNET",
            onClick = { env = "MAINNET"; apiKey = ""; apiSecret = "" },
            label = { Text("Futures Mainnet") }
          )
          FilterChip(
            selected = env == "TESTNET",
            onClick = { env = "TESTNET"; apiKey = ""; apiSecret = "" },
            label = { Text("Futures Testnet/Demo") }
          )
        }
        val savedMasked = savedKeyMasks[env]
        if (savedMasked != null) {
          // Saved state for this environment: entry fields disappear; only
          // a masked status line and a single Revoke button remain.
          Text(
            text = strings.quickSavedKeyLabel.replace("{masked}", savedMasked),
            style = MaterialTheme.typography.labelMedium,
            color = ProfitEmerald,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag("binance_saved_key_status")
          )
          PremiumOutlinedButton(
            text = strings.revokeKeysLabel,
            onClick = { showRevokeConfirm = true },
            enabled = true,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("binance_revoke_keys_button"),
            accentColor = LossCrimson
          )
        } else {
          Text(
            if (env == "MAINNET") {
              "Use Futures Mainnet for your real Binance USD-M Futures wallet. Saved encrypted on your phone to bypass Cloudflare 403."
            } else {
              "Use Futures Testnet/Demo only with Demo keys created at demo.binance.com/en/futures under API Management (Mainnet keys will fail with -2015 on Demo)."
            },
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary
          )
          PremiumTextField(
            label = "Binance USD-M Futures API Key ($env)",
            value = apiKey,
            onValueChange = { apiKey = it },
            leadingIcon = Icons.Default.Key,
            modifier = Modifier.fillMaxWidth().testTag("binance_api_key_input")
          )
          PremiumTextField(
            label = "Binance API Secret (Encrypted Keystore)",
            value = apiSecret,
            onValueChange = { apiSecret = it },
            leadingIcon = Icons.Default.Lock,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().testTag("binance_api_secret_input")
          )
          PremiumButton(
            text = if (isBusy) "Connecting $env..." else "${strings.connectBinance} ($env)",
            onClick = {
              onConnectBinance(apiKey.trim(), apiSecret.trim(), env)
              apiKey = ""
              apiSecret = ""
            },
            enabled = !isBusy && apiKey.length >= 16 && apiSecret.length >= 16,
            modifier = Modifier.fillMaxWidth().height(50.dp).testTag("connect_binance_button"),
            leadingIcon = Icons.Default.VerifiedUser,
            accentColor = ElectricBlue,
            isLoading = isBusy
          )
        }
      }
    }
  }

  if (showRevokeConfirm) {
    AlertDialog(
      onDismissRequest = { showRevokeConfirm = false },
      title = {
        Text(
          if (env == "TESTNET") strings.quickDeleteTestnetConfirmTitle
          else strings.revokeMainnetKeysConfirmTitle
        )
      },
      text = {
        Text(
          (if (env == "TESTNET") strings.quickDeleteTestnetConfirmBody
          else strings.revokeMainnetKeysConfirmBody) +
            "\n\n" + strings.revokeOpenPositionWarning
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showRevokeConfirm = false
            onDisconnectBinance(env)
          },
          modifier = Modifier.heightIn(min = 52.dp).testTag("binance_revoke_confirm_button")
        ) { Text(strings.quickConfirmLabel) }
      },
      dismissButton = {
        TextButton(
          onClick = { showRevokeConfirm = false },
          modifier = Modifier.heightIn(min = 52.dp)
        ) {
          Text(strings.cancelLabel)
        }
      }
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAgentConfigScreen(
  aiConfig: AiConfig,
  preferredProvider: String = AiProviderCatalog.MODE_AUTO,
  preferredModel: String = "",
  allowProviderFailover: Boolean = true,
  providersTestResult: AiProvidersTestResponse? = null,
  aiTelemetry: AiTelemetryResponse? = null,
  gatewayRuntime: AiGatewayRuntimeUiState = AiGatewayRuntimeUiState(),
  isBusy: Boolean,
  strings: AppStrings,
  onSaveAiConfig: (AiConfig) -> Unit,
  onSaveAiGatewayConfig: (provider: String, model: String, allowFailover: Boolean, updated: AiConfig) -> Unit = { _, _, _, cfg -> onSaveAiConfig(cfg) },
  onTestConnection: () -> Unit,
  onTestAllProviders: () -> Unit = {},
  onTestSingleProvider: (provider: String, modelOverride: String?) -> Unit = { _, _ -> },
  onRefreshTelemetry: () -> Unit = {}
) {
  var selectedProvider by remember(preferredProvider) {
    mutableStateOf(AiProviderCatalog.normalizeMode(preferredProvider))
  }
  var modelId by remember(preferredProvider, preferredModel, aiConfig.modelId) {
    mutableStateOf(
      when {
        preferredModel.isNotBlank() -> preferredModel
        selectedProvider == AiProviderCatalog.MODE_AUTO -> ""
        selectedProvider == AiProviderCatalog.PROVIDER_GEMINI -> AutonomousAiAgent.sanitizeSupportedModel(aiConfig.modelId)
        else -> AiProviderCatalog.defaultModelFor(selectedProvider)
      }
    )
  }
  var allowFailover by remember(allowProviderFailover) { mutableStateOf(allowProviderFailover) }
  var temperature by remember(aiConfig.temperature) { mutableFloatStateOf(aiConfig.temperature.toFloat()) }
  var minConfidence by remember(aiConfig.minConfidence) { mutableFloatStateOf(aiConfig.minConfidence.toFloat()) }
  var intervalSec by remember(aiConfig.analysisIntervalSec) { mutableFloatStateOf(aiConfig.analysisIntervalSec.toFloat()) }
  var allowNoTrade by remember(aiConfig.allowNoTrade) { mutableStateOf(aiConfig.allowNoTrade) }

  LaunchedEffect(Unit) {
    onRefreshTelemetry()
  }

  val activeOption = AiProviderCatalog.findOption(selectedProvider)
  val providerModels = AiProviderCatalog.modelsFor(selectedProvider)

  fun buildUpdatedAiConfig(): AiConfig {
    val cleanModel = modelId.trim().ifBlank { AiProviderCatalog.defaultModelFor(selectedProvider) }
    val hostLabel = if (selectedProvider == AiProviderCatalog.PROVIDER_GEMINI && AutonomousAiAgent.isFirebaseAiAvailable()) {
      "firebase-ai-logic"
    } else {
      "worker:${selectedProvider.lowercase()}"
    }
    return aiConfig.copy(
      modelId = cleanModel,
      endpointHost = hostLabel,
      temperature = temperature.toDouble(),
      minConfidence = minConfidence.toDouble(),
      analysisIntervalSec = intervalSec.toLong(),
      allowNoTrade = allowNoTrade
    )
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenAiAgentConfig, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
    }

    item {
      val headerColor = when (gatewayRuntime.gatewayStatus) {
        "HEALTHY" -> ProfitEmerald
        "FAILOVER_ACTIVE" -> ElectricBlue
        "ERROR", "UNCONFIGURED" -> LossCrimson
        else -> WarningAmber
      }
      TerminalCard(borderColor = headerColor.copy(alpha = 0.55f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          StatusPill(
            "${gatewayRuntime.gatewayStatusLabel} (${gatewayRuntime.lastLatencyMs} ms)",
            headerColor
          )
          StatusPill(
            if (allowFailover) "Failover ON" else "Pinned Strict",
            if (allowFailover) ElectricBlue else WarningAmber
          )
        }
        MetricKeyValueRow(
          "Active Provider & Model",
          "${gatewayRuntime.activeProvider} (${gatewayRuntime.activeModel})",
          ElectricBlue
        )
        MetricKeyValueRow(
          "Readiness Breakdown",
          "Healthy ${gatewayRuntime.healthyCount}/4 • Reachable ${gatewayRuntime.reachableCount}/4 • Configured ${gatewayRuntime.configuredCount}/4",
          headerColor
        )
        if (gatewayRuntime.switchReason.isNotBlank()) {
          Text(
            gatewayRuntime.switchReason,
            style = MaterialTheme.typography.labelSmall,
            color = headerColor
          )
        }
        Text(
          "Zero Key Exposure: Groq, OpenRouter, SambaNova, and Gemini API keys remain isolated in Cloudflare Worker Secrets.",
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PremiumOutlinedButton(
            text = "Test Active",
            onClick = onTestConnection,
            enabled = !isBusy,
            modifier = Modifier.weight(1f).height(48.dp).testTag("test_ai_agent_button"),
            accentColor = ElectricBlue
          )
          PremiumButton(
            text = if (isBusy) "Testing..." else "Test All 4 Providers",
            onClick = { onTestAllProviders() },
            enabled = !isBusy,
            modifier = Modifier.weight(1.3f).height(48.dp).testTag("test_all_ai_providers_button"),
            leadingIcon = Icons.Default.Refresh,
            accentColor = ElectricBlue,
            isLoading = isBusy
          )
        }
      }
    }

    item {
      TerminalCard(borderColor = ElectricBlue.copy(alpha = 0.45f)) {
        Text("Multi-Provider AI Gateway Routing", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Text(
          "Priority chain: 1) Groq (GPT-OSS-120B) -> 2) OpenRouter (Free Router) -> 3) SambaNova (GPT-OSS-120B) -> 4) Gemini (Preserved + Vision).",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary
        )

        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          AiProviderCatalog.OPTIONS.forEach { opt ->
            FilterChip(
              selected = selectedProvider == opt.id,
              onClick = {
                selectedProvider = opt.id
                modelId = opt.defaultModel
              },
              label = { Text(opt.shortLabel) },
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("ai_provider_chip_${opt.id.lowercase()}")
            )
          }
        }

        Text(
          "${activeOption.displayName} • ${activeOption.subtitle}",
          style = MaterialTheme.typography.labelMedium,
          color = ElectricBlue
        )

        if (providerModels.isNotEmpty()) {
          Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            providerModels.forEach { candidateModel ->
              FilterChip(
                selected = modelId == candidateModel,
                onClick = { modelId = candidateModel },
                label = { Text(candidateModel) },
                modifier = Modifier.minimumInteractiveComponentSize()
              )
            }
          }
        }

        PremiumTextField(
          label = if (selectedProvider == AiProviderCatalog.MODE_AUTO) {
            "Optional Model Override (blank = Worker priority defaults)"
          } else {
            "Pinned Model ID for ${activeOption.shortLabel}"
          },
          value = modelId,
          onValueChange = { modelId = it },
          placeholder = activeOption.defaultModel.ifBlank { "openai/gpt-oss-120b (auto priority)" },
          modifier = Modifier.fillMaxWidth().testTag("ai_model_input")
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Auto Failover on Errors & Rate Limits", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(
              if (allowFailover) {
                "Fails over automatically on 429 rate limits, timeouts, or 5xx errors while respecting quota cooldowns."
              } else {
                "Strict pin mode: never silently switches providers or models on failure."
              },
              style = MaterialTheme.typography.labelSmall,
              color = if (allowFailover) TextSecondary else WarningAmber
            )
          }
          Switch(
            checked = allowFailover,
            onCheckedChange = { allowFailover = it },
            modifier = Modifier.minimumInteractiveComponentSize().testTag("ai_failover_switch")
          )
        }

        PremiumButton(
          text = "Save Gateway & Model",
          onClick = {
            onSaveAiGatewayConfig(selectedProvider, modelId.trim(), allowFailover, buildUpdatedAiConfig())
          },
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_ai_gateway_button"),
          accentColor = ElectricPurple
        )
      }
    }

    item {
      TerminalCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Provider Health & Quota Matrix", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          StatusPill(
            "${gatewayRuntime.healthyCount}/4 HEALTHY",
            if (gatewayRuntime.healthyCount > 0) ProfitEmerald else LossCrimson
          )
        }
        Text(
          "Configured: ${gatewayRuntime.configuredCount}/4 • Reachable: ${gatewayRuntime.reachableCount}/4 • Healthy: ${gatewayRuntime.healthyCount}/4. Each provider is probed independently (allowFailover = false) so 502/504/429 errors are never masked.",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary
        )
      }
    }

    val concreteProviders = AiProviderCatalog.OPTIONS.filter { it.id != AiProviderCatalog.MODE_AUTO }
    items(concreteProviders, key = { it.id }) { opt ->
      val pSnap = gatewayRuntime.providers.firstOrNull { it.provider == opt.id }
      val configured = pSnap?.configured ?: false
      val reachable = pSnap?.reachable ?: false
      val healthy = pSnap?.healthy ?: false
      val isSelected = pSnap?.selected ?: false
      val statusText = pSnap?.status ?: "UNVERIFIED"
      val statusColor = when (statusText) {
        "PASS" -> ProfitEmerald
        "FAIL" -> LossCrimson
        "COOLDOWN" -> WarningAmber
        "UNVERIFIED" -> ElectricBlue
        else -> TextMuted
      }
      val resolvedModelText = pSnap?.resolvedModel?.takeIf { it.isNotBlank() } ?: opt.defaultModel
      val httpStatusVal = pSnap?.httpStatus ?: 0
      val latencyText = (pSnap?.latencyMs ?: 0L).let { if (it > 0) "${it}ms" else "--" }
      val reqTokens = pSnap?.totalTokens ?: 0
      val remReqs = pSnap?.remainingRequests
      val remToks = pSnap?.remainingTokens
      val errorMsg = pSnap?.errorMessage ?: ""
      val cooldownSec = pSnap?.cooldownRemainingSec ?: 0L

      TerminalCard(borderColor = (if (isSelected && healthy) ElectricBlue else statusColor).copy(alpha = 0.55f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(opt.displayName, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(
              if (opt.supportsVision) "Multimodal + Quant JSON" else "Text / Quant JSON",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isSelected) {
              StatusPill("SELECTED", ElectricBlue)
            }
            StatusPill(statusText, statusColor)
          }
        }
        MetricKeyValueRow(
          "1. Secret",
          if (configured) "Configured" else "Missing (${opt.id}_API_KEY)",
          if (configured) ProfitEmerald else WarningAmber
        )
        MetricKeyValueRow(
          "2. Upstream Reachable",
          when {
            !configured -> "Unconfigured"
            reachable && httpStatusVal > 0 -> "Reachable (HTTP $httpStatusVal)"
            httpStatusVal > 0 -> "Unreachable (HTTP $httpStatusVal)"
            else -> "Unattempted"
          },
          if (reachable) ProfitEmerald else if (httpStatusVal > 0) LossCrimson else TextMuted
        )
        MetricKeyValueRow(
          "3. Health / Verification",
          when {
            !configured -> "Unconfigured"
            cooldownSec > 0L && !healthy -> "Cooldown (${cooldownSec}s)"
            healthy -> "Healthy (PASS)"
            httpStatusVal > 0 -> "Failing (HTTP $httpStatusVal)"
            else -> "Unverified"
          },
          statusColor
        )
        MetricKeyValueRow(
          "4. Selection",
          when {
            isSelected && healthy -> "ACTIVE PROVIDER ($resolvedModelText)"
            isSelected -> "TARGETED ($resolvedModelText)"
            healthy -> "Healthy Standby"
            else -> "Inactive"
          },
          if (isSelected) ElectricBlue else TextSecondary
        )
        MetricKeyValueRow("Latency / Tokens", "$latencyText • $reqTokens tok")
        if ((pSnap?.requestsTotal ?: 0) > 0) {
          MetricKeyValueRow(
            "History (OK / Fail)",
            "${pSnap?.successTotal ?: 0}/${pSnap?.requestsTotal ?: 0} ok (${pSnap?.failureTotal ?: 0} fail)",
            if (!healthy) WarningAmber else TextPrimary
          )
        }
        if (remReqs != null || remToks != null || cooldownSec > 0L) {
          MetricKeyValueRow(
            "Quota / Cooldown",
            buildString {
              if (remReqs != null) append("Req=$remReqs ")
              if (remToks != null) append("Tok=$remToks ")
              if (cooldownSec > 0L) append("Cooldown=${cooldownSec}s")
            }.trim(),
            if (cooldownSec > 0L) WarningAmber else ElectricBlue
          )
        }
        if (errorMsg.isNotBlank()) {
          Text(errorMsg, style = MaterialTheme.typography.labelSmall, color = LossCrimson)
        }
        PremiumOutlinedButton(
          text = "Test ${opt.shortLabel} Independently",
          onClick = {
            val overrideModel = if (selectedProvider == opt.id && modelId.isNotBlank()) modelId.trim() else null
            onTestSingleProvider(opt.id, overrideModel)
          },
          enabled = !isBusy,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("test_provider_${opt.id.lowercase()}"),
          accentColor = ElectricBlue
        )
      }
    }

    item {
      TerminalCard {
        Text("AI Reasoning Model & Sensitivity", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Text("Temperature: ${"%.2f".format(temperature)}", style = MaterialTheme.typography.labelMedium)
        Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..0.8f)
        Text("Min Entry Confidence: ${(minConfidence * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = minConfidence, onValueChange = { minConfidence = it }, valueRange = 0.55f..0.95f)
        Text("Autonomous Scan Interval: ${intervalSec.toInt()}s", style = MaterialTheme.typography.labelMedium)
        Slider(value = intervalSec, onValueChange = { intervalSec = it }, valueRange = 20f..600f)

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Allow NO_TRADE Preservation", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          Switch(
            checked = allowNoTrade,
            onCheckedChange = { allowNoTrade = it },
            modifier = Modifier.minimumInteractiveComponentSize()
          )
        }

        PremiumButton(
          text = strings.saveSettings,
          onClick = {
            onSaveAiGatewayConfig(selectedProvider, modelId.trim(), allowFailover, buildUpdatedAiConfig())
          },
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_ai_config_button"),
          accentColor = ElectricPurple
        )
      }
    }

    item {
      val attempts = aiTelemetry?.recentAttempts.orEmpty()
      val totalGatewayTokens = aiTelemetry?.providers?.values?.sumOf { it.totalTokens } ?: 0
      val totalGatewayRequests = aiTelemetry?.providers?.values?.sumOf { it.requestsTotal } ?: 0
      TerminalCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Gateway Telemetry & Audit", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          TextButton(
            onClick = onRefreshTelemetry,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("refresh_ai_telemetry_button")
          ) {
            Text("Refresh")
          }
        }
        MetricKeyValueRow("Total Calls / Tokens", "$totalGatewayRequests calls • $totalGatewayTokens tok", ElectricBlue)
        if (attempts.isEmpty()) {
          Text(
            "No AI gateway attempts logged yet. Run a provider test or market scan to record latency, tokens, and errors.",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
          )
        } else {
          attempts.take(8).forEach { log ->
            val okColor = if (log.ok) ProfitEmerald else LossCrimson
            val usedModel = log.resolvedModel.ifBlank { log.model }
            Text(
              "[${if (log.ok) "PASS" else "FAIL"}] ${log.provider} • $usedModel • HTTP ${log.httpStatus} • ${log.latencyMs}ms • ${log.totalTokens} tok",
              style = MaterialTheme.typography.labelSmall,
              color = okColor
            )
            if (log.error.isNotBlank()) {
              Text(log.error, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
          }
        }
      }
    }
  }
}
