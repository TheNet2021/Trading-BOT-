package com.example.ui.screens.settings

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Security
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.example.data.remote.EligibilityReportDto
import com.example.domain.AppStrings
import com.example.domain.ScannerCategory
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.OrderEligibilityPanel
import com.example.ui.components.TerminalCard
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.ThemeAccentPreset
import com.example.ui.theme.WarningAmber

@Composable
fun CapitalManagementScreen(
  profile: UserProfile,
  tradingConfig: TradingConfig,
  strings: AppStrings,
  onSaveConfig: (TradingConfig) -> Unit,
  onToggleLiveUnlock: (Boolean) -> Unit,
  binanceConnected: Boolean,
  realBinanceFreeUsdt: Double,
  realBinanceEquityUsdt: Double,
  onSyncFromBinance: () -> Unit,
  onResetToZero: () -> Unit,
  onOpenBinanceConnection: () -> Unit,
  onValidationError: (String) -> Unit,
  eligibilityReport: EligibilityReportDto? = null,
  isBusy: Boolean = false,
  onCheckEligibility: () -> Unit = {},
  onToggleNoLeverageMode: (Boolean) -> Unit = {}
) {
  var allocationText by remember(tradingConfig.allocatedCapitalUsdt) {
    mutableStateOf(if (tradingConfig.allocatedCapitalUsdt <= 0.0) "0" else "%.2f".format(tradingConfig.allocatedCapitalUsdt).trimEnd('0').trimEnd('.'))
  }
  var maxExposurePct by remember(tradingConfig.maxExposurePct) { mutableFloatStateOf(tradingConfig.maxExposurePct.toFloat()) }
  var noLeverageMode by remember(tradingConfig.noLeverageMode) { mutableStateOf(tradingConfig.noLeverageMode) }
  var futuresLeverage by remember(tradingConfig.futuresLeverage, tradingConfig.noLeverageMode) {
    mutableStateOf(if (tradingConfig.noLeverageMode) 1 else tradingConfig.futuresLeverage.toInt().coerceIn(1, 20))
  }
  var futuresMarginType by remember(tradingConfig.futuresMarginType) { mutableStateOf(if (tradingConfig.futuresMarginType == "CROSSED") "CROSSED" else "ISOLATED") }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenCapitalManagement, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
    }

    item {
      TerminalCard(borderColor = if (binanceConnected) ProfitEmerald.copy(alpha = 0.5f) else WarningAmber.copy(alpha = 0.45f)) {
        Text("Real Binance USD-M Futures Balance", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        if (binanceConnected) {
          MetricKeyValueRow("Free Margin USDT", "$${"%,.2f".format(realBinanceFreeUsdt)}", ElectricBlue)
          MetricKeyValueRow("Total Futures Equity", "$${"%,.2f".format(realBinanceEquityUsdt)}", ProfitEmerald)
          Button(
            onClick = onSyncFromBinance,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sync_real_binance_capital_button"),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
            shape = RoundedCornerShape(14.dp)
          ) {
            Text("Use Real Futures Margin ($${"%,.2f".format(realBinanceFreeUsdt)})", fontWeight = FontWeight.Bold)
          }
        } else {
          Text(
            "Binance USD-M Futures API is not linked yet. Default capital is $0.00 (no fake balances). Connect Binance or set Paper Futures margin below.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
          OutlinedButton(onClick = onOpenBinanceConnection, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text(strings.screenBinanceConnection)
          }
        }
      }
    }

    item {
      OrderEligibilityPanel(
        report = eligibilityReport,
        isBusy = isBusy,
        onRefreshEligibility = onCheckEligibility,
        compact = true
      )
    }

    item {
      TerminalCard {
        Text("Allocated Capital Limit (USDT)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        OutlinedTextField(
          value = allocationText,
          onValueChange = { v -> allocationText = v.filter { it.isDigit() || it == '.' } },
          label = { Text("Capital Limit (USDT, >= 0)") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("capital_allocation_input")
        )
        val capVal = allocationText.toDoubleOrNull() ?: 0.0
        Text("Max Portfolio Exposure: ${maxExposurePct.toInt()}% ($${"%,.2f".format(capVal * maxExposurePct / 100.0)} USDT)", style = MaterialTheme.typography.labelMedium)
        Slider(value = maxExposurePct, onValueChange = { maxExposurePct = it }, valueRange = 10f..100f)

        Button(
          onClick = {
            val parsed = allocationText.toDoubleOrNull()
            if (parsed == null || parsed < 0.0) {
              onValidationError("Enter a valid capital limit (>= 0 USDT).")
              return@Button
            }
            onSaveConfig(
              tradingConfig.copy(
                allocatedCapitalUsdt = parsed.coerceIn(0.0, 10_000_000.0),
                maxExposurePct = maxExposurePct.toDouble(),
                marketCategory = "FUTURES",
                noLeverageMode = noLeverageMode,
                futuresLeverage = if (noLeverageMode) 1L else futuresLeverage.toLong(),
                futuresMarginType = futuresMarginType
              )
            )
          },
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_capital_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
          shape = RoundedCornerShape(14.dp)
        ) {
          Text(strings.saveSettings, fontWeight = FontWeight.Bold)
        }
        OutlinedButton(onClick = onResetToZero, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("reset_capital_zero_button")) {
          Text("Reset Allocation to $0.00 USDT")
        }
      }
    }

    item {
      TerminalCard(borderColor = if (noLeverageMode) ProfitEmerald.copy(alpha = 0.5f) else ElectricBlue.copy(alpha = 0.25f)) {
        Text("USD-M Futures Margin & Leverage Defaults", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("No Leverage Mode (Strict 1x)", style = MaterialTheme.typography.titleSmall, color = if (noLeverageMode) ProfitEmerald else TextPrimary, fontWeight = FontWeight.Bold)
            Text(
              "Locks leverage strictly to 1x with zero automatic leverage increases across AI, eligibility, and Binance execution.",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
          }
          Switch(
            checked = noLeverageMode,
            onCheckedChange = { enabled ->
              noLeverageMode = enabled
              if (enabled) futuresLeverage = 1
              onToggleNoLeverageMode(enabled)
            },
            modifier = Modifier.testTag("capital_no_leverage_switch")
          )
        }
        Text("Default Margin Mode & Leverage (${if (noLeverageMode) "1x Locked" else "1x–20x"})", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(selected = futuresMarginType == "ISOLATED", onClick = { futuresMarginType = "ISOLATED" }, label = { Text("Isolated") })
          FilterChip(selected = futuresMarginType == "CROSSED", onClick = { futuresMarginType = "CROSSED" }, label = { Text("Cross") })
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(1, 3, 5, 10, 20).forEach { lev ->
            FilterChip(
              selected = (if (noLeverageMode) 1 else futuresLeverage) == lev,
              enabled = !noLeverageMode || lev == 1,
              onClick = { futuresLeverage = lev },
              label = { Text("${lev}x") },
              modifier = Modifier.testTag("capital_lev_chip_${lev}x")
            )
          }
        }
        OutlinedButton(
          onClick = {
            onSaveConfig(
              tradingConfig.copy(
                marketCategory = "FUTURES",
                noLeverageMode = noLeverageMode,
                futuresLeverage = if (noLeverageMode) 1L else futuresLeverage.toLong(),
                futuresMarginType = futuresMarginType
              )
            )
          },
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_futures_defaults_button")
        ) {
          Text("Apply Futures Leverage Defaults")
        }
      }
    }

    item {
      TerminalCard(borderColor = if (profile.liveModeUnlocked) LossCrimson.copy(alpha = 0.6f) else WarningAmber.copy(alpha = 0.5f)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              if (profile.liveModeUnlocked) strings.unlockLive else strings.lockLive,
              style = MaterialTheme.typography.titleMedium,
              color = if (profile.liveModeUnlocked) LossCrimson else WarningAmber
            )
            Text(strings.liveLockedNotice, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          }
          Switch(checked = profile.liveModeUnlocked, onCheckedChange = onToggleLiveUnlock, modifier = Modifier.testTag("live_unlock_switch"))
        }
      }
    }
  }
}

@Composable
fun RiskManagementScreen(
  tradingConfig: TradingConfig,
  strings: AppStrings,
  keepTrackingEnabled: Boolean = true,
  scanAllMarkets: Boolean = false,
  scannerCategory: String = ScannerCategory.normalize(null, scanAllMarkets),
  onToggleKeepTracking: (Boolean) -> Unit = {},
  onToggleScanAllMarkets: (Boolean) -> Unit = {},
  onSelectScannerCategory: (String) -> Unit = { cat -> onToggleScanAllMarkets(cat != ScannerCategory.FAV) },
  onSaveConfig: (TradingConfig) -> Unit
) {
  var maxRiskPerTrade by remember(tradingConfig.maxRiskPerTradePct) { mutableFloatStateOf(tradingConfig.maxRiskPerTradePct.toFloat()) }
  var maxDailyLoss by remember(tradingConfig.maxDailyLossPct) { mutableFloatStateOf(tradingConfig.maxDailyLossPct.toFloat()) }
  var maxOpenPos by remember(tradingConfig.maxOpenPositions) { mutableFloatStateOf(tradingConfig.maxOpenPositions.toFloat()) }
  var minRR by remember(tradingConfig.minRiskRewardRatio) { mutableFloatStateOf(tradingConfig.minRiskRewardRatio.toFloat()) }
  var slPct by remember(tradingConfig.stopLossDefaultPct) { mutableFloatStateOf(tradingConfig.stopLossDefaultPct.toFloat()) }
  var tpPct by remember(tradingConfig.takeProfitDefaultPct) { mutableFloatStateOf(tradingConfig.takeProfitDefaultPct.toFloat()) }
  var safetyPolicy by remember(tradingConfig.stopSafetyPolicy) { mutableStateOf(tradingConfig.stopSafetyPolicy) }

  val effLev = if (tradingConfig.noLeverageMode) 1L else tradingConfig.futuresLeverage.coerceIn(1L, 20L)
  val riskDollar = tradingConfig.allocatedCapitalUsdt * (maxRiskPerTrade / 100.0)
  val dailyBreakerDollar = tradingConfig.allocatedCapitalUsdt * (maxDailyLoss / 100.0)
  val estNotionalAtDefaultSl = if (tradingConfig.allocatedCapitalUsdt > 0.0) {
    (riskDollar / (slPct / 100.0).coerceAtLeast(0.005))
      .coerceAtMost(tradingConfig.allocatedCapitalUsdt * effLev * (tradingConfig.maxExposurePct / 100.0))
  } else 0.0

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenRiskManagement, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
    }
    item {
      TerminalCard {
        MetricKeyValueRow("Max Risk / Trade", "$${"%.2f".format(riskDollar)} USDT (${"%.1f".format(maxRiskPerTrade)}%)", WarningAmber)
        MetricKeyValueRow("Daily Circuit Breaker", "-$${"%.2f".format(dailyBreakerDollar)} USDT (${"%.1f".format(maxDailyLoss)}%)", LossCrimson)
        if (tradingConfig.allocatedCapitalUsdt in 0.5..10.0 && estNotionalAtDefaultSl < 5.0) {
          Text(
            "Binance USD-M Futures requires >= $5.00 order notional. At $${"%.2f".format(tradingConfig.allocatedCapitalUsdt)} capital, raise Risk Per Trade (e.g. 4.5%–5.0%) & Leverage (>= 5x) so orders meet $5.00.",
            style = MaterialTheme.typography.labelSmall,
            color = WarningAmber
          )
        }
      }
    }
    item {
      TerminalCard {
        Text("Autonomous Execution & Position Guard", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(strings.keepTrackingLabel, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text("Dynamically adjusts SL/TP with Breakeven Lock, ATR Trail & Momentum Guard.", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          }
          Switch(checked = keepTrackingEnabled, onCheckedChange = onToggleKeepTracking, modifier = Modifier.testTag("risk_keep_tracking_switch"))
        }
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = "${strings.scannerCategoryLabel}: ${ScannerCategory.label(scannerCategory, strings.isArabic)}",
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary
          )
          Text(
            text = "Synchronized across Markets Explorer, Home AI Engine, and Worker scanner.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
          val normCat = ScannerCategory.normalize(scannerCategory)
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            ScannerCategory.ALL_CATEGORIES.forEach { cat ->
              FilterChip(
                selected = normCat == cat,
                onClick = { onSelectScannerCategory(cat) },
                label = { Text(ScannerCategory.label(cat, strings.isArabic)) },
                modifier = Modifier.testTag("risk_scanner_cat_${cat.lowercase()}")
              )
            }
          }
        }
      }
    }
    item {
      TerminalCard {
        Text("Risk Per Trade: ${"%.1f".format(maxRiskPerTrade)}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = maxRiskPerTrade, onValueChange = { maxRiskPerTrade = it }, valueRange = 0.5f..5.0f)
        Text("Max Daily Loss Limit: ${"%.1f".format(maxDailyLoss)}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = maxDailyLoss, onValueChange = { maxDailyLoss = it }, valueRange = 1.0f..15.0f)
        Text("Max Open Positions: ${maxOpenPos.toInt()}", style = MaterialTheme.typography.labelMedium)
        Slider(value = maxOpenPos, onValueChange = { maxOpenPos = it }, valueRange = 1f..10f)
        Text("Min Risk/Reward Ratio: ${"%.2f".format(minRR)}x", style = MaterialTheme.typography.labelMedium)
        Slider(value = minRR, onValueChange = { minRR = it }, valueRange = 1.2f..4.0f)
        Text("Default SL ${"%.1f".format(slPct)}% | Default TP ${"%.1f".format(tpPct)}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = slPct, onValueChange = { slPct = it }, valueRange = 0.5f..10.0f)
        Slider(value = tpPct, onValueChange = { tpPct = it }, valueRange = 1.0f..25.0f)

        Text("STOP AI Position Safety Policy", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf("KEEP_SL_TP", "HOLD_MANUAL", "CLOSE_ALL_MARKET").forEach { pol ->
            FilterChip(selected = safetyPolicy == pol, onClick = { safetyPolicy = pol }, label = { Text(pol.replace("_", " ")) })
          }
        }
        Button(
          onClick = {
            onSaveConfig(
              tradingConfig.copy(
                maxRiskPerTradePct = maxRiskPerTrade.toDouble(),
                maxDailyLossPct = maxDailyLoss.toDouble(),
                maxOpenPositions = maxOpenPos.toLong(),
                minRiskRewardRatio = minRR.toDouble(),
                stopLossDefaultPct = slPct.toDouble(),
                takeProfitDefaultPct = tpPct.toDouble(),
                stopSafetyPolicy = safetyPolicy
              )
            )
          },
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_risk_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
          shape = RoundedCornerShape(14.dp)
        ) {
          Text(strings.saveSettings, fontWeight = FontWeight.Bold)
        }
      }
    }
  }
}

@Composable
fun SettingsScreen(
  profile: UserProfile,
  language: String,
  accentPreset: String,
  currencyDisplay: String,
  notificationsEnabled: Boolean,
  backendUrl: String,
  workerToken: String = "",
  workerHealthSummary: String? = null,
  strings: AppStrings,
  onLanguageChanged: (String) -> Unit,
  onAccentChanged: (String) -> Unit,
  onCurrencyChanged: (String) -> Unit,
  onNotificationsChanged: (Boolean) -> Unit,
  onSaveBackendUrl: (String) -> Unit,
  onSaveWorkerToken: (String) -> Unit = {},
  onTestWorkerHealth: () -> Unit = {},
  onOpenBinance: () -> Unit,
  onSignOut: () -> Unit
) {
  var urlInput by remember(backendUrl) { mutableStateOf(backendUrl) }
  var tokenInput by remember(workerToken) { mutableStateOf(workerToken) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenAppSettings, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
    }

    item {
      TerminalCard {
        Text("Profile & Account", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        MetricKeyValueRow("Trader", profile.displayName.ifBlank { "Trader" }, TextPrimary)
        MetricKeyValueRow("Email", profile.email.ifBlank { "Signed in" }, ElectricBlue)
        MetricKeyValueRow("Live Execution", if (profile.liveModeUnlocked) "UNLOCKED" else "SAFE LOCKED", if (profile.liveModeUnlocked) LossCrimson else ProfitEmerald)
      }
    }

    item {
      TerminalCard {
        Text("Appearance & Theme Accent", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          ThemeAccentPreset.entries.forEach { preset ->
            FilterChip(
              selected = accentPreset == preset.id,
              onClick = { onAccentChanged(preset.id) },
              label = { Text(preset.label) },
              modifier = Modifier.testTag("accent_${preset.id}")
            )
          }
        }
        Text(strings.languageLabel, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(selected = language == "en", onClick = { onLanguageChanged("en") }, label = { Text("English (LTR)") }, modifier = Modifier.testTag("lang_en_chip"))
          FilterChip(selected = language == "ar", onClick = { onLanguageChanged("ar") }, label = { Text("العربية (RTL)") }, modifier = Modifier.testTag("lang_ar_chip"))
        }
        Text("Quote Display Currency", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("USDT", "USD").forEach { curr ->
            FilterChip(selected = currencyDisplay == curr, onClick = { onCurrencyChanged(curr) }, label = { Text(curr) })
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Trade & Price Alert Notifications", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
          Switch(checked = notificationsEnabled, onCheckedChange = onNotificationsChanged)
        }
      }
    }

    item {
      TerminalCard {
        Text(strings.backendUrlLabel, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        OutlinedTextField(
          value = urlInput,
          onValueChange = { urlInput = it },
          label = { Text("HTTPS Backend Endpoint") },
          placeholder = { Text("https://nemotrade-ai-worker.<name>.workers.dev") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("backend_url_input")
        )
        OutlinedTextField(
          value = tokenInput,
          onValueChange = { tokenInput = it },
          label = { Text("Worker Access Token (Required for PIN 1995)") },
          placeholder = { Text("Must match Cloudflare WORKER_ACCESS_TOKEN secret") },
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("worker_token_input")
        )
        Text(
          "Required for Binance API linking/orders and Worker AI fallback (set WORKER_ACCESS_TOKEN, CREDENTIAL_ENCRYPTION_KEY & GEMINI_API_KEY secrets in Cloudflare Dashboard).",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
        if (!workerHealthSummary.isNullOrBlank()) {
          val summaryColor = when {
            workerHealthSummary.contains("failed", ignoreCase = true) ||
              workerHealthSummary.contains("FAIL", ignoreCase = false) -> LossCrimson
            workerHealthSummary.contains("Auth=OK", ignoreCase = false) &&
              workerHealthSummary.contains("Gemini=OK", ignoreCase = false) -> ProfitEmerald
            workerHealthSummary.startsWith("PASS:", ignoreCase = false) -> ProfitEmerald
            else -> WarningAmber
          }
          Text(workerHealthSummary, style = MaterialTheme.typography.labelMedium, color = summaryColor)
        }
        Button(
          onClick = {
            onSaveBackendUrl(urlInput)
            onSaveWorkerToken(tokenInput)
          },
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_backend_url_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple)
        ) {
          Text(strings.saveSettings)
        }
        OutlinedButton(
          onClick = onTestWorkerHealth,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("test_worker_health_button")
        ) {
          Text("Test Cloudflare Worker Health & Auth")
        }
        OutlinedButton(onClick = onOpenBinance, modifier = Modifier.fillMaxWidth().height(48.dp)) {
          Icon(Icons.Default.Security, contentDescription = null)
          Spacer(Modifier.width(6.dp))
          Text(strings.screenBinanceConnection)
        }
      }
    }

    item {
      TerminalCard {
        MetricKeyValueRow("Architecture", "Binance USD-M Futures • Firebase AI Logic", ElectricBlue)
        MetricKeyValueRow("Security", "App Check + Zero Keys in APK", ProfitEmerald)
        OutlinedButton(
          onClick = onSignOut,
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sign_out_button"),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = LossCrimson)
        ) {
          Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = strings.signOut)
          Spacer(Modifier.width(8.dp))
          Text(strings.signOut)
        }
      }
    }
  }
}
