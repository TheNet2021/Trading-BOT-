package com.example.ui.screens.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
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
import com.example.ui.components.LanguageSwitcher
import com.example.ui.components.LtrContent
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.RiskMeter
import com.example.ui.components.ltrIsolate
import com.example.ui.components.OrderEligibilityPanel
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.TerminalCard
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.ThemeAccentPreset
import com.example.ui.notifications.NotifModule
import com.example.ui.notifications.NotifType
import com.example.ui.notifications.NotificationControlPolicy
import com.example.ui.notifications.NotificationControlSettings
import com.example.ui.notifications.NotificationControlStore
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.WarningAmber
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
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      Text(strings.screenCapitalManagement, style = MaterialTheme.typography.headlineMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
    }

    item {
      TerminalCard(borderColor = if (binanceConnected) ProfitEmerald.copy(alpha = 0.5f) else WarningAmber.copy(alpha = 0.45f)) {
        Text(strings.realBalanceTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        if (binanceConnected) {
          MetricKeyValueRow(strings.freeMarginUsdtLabel, "$${"%,.2f".format(realBinanceFreeUsdt)}", ElectricBlue)
          MetricKeyValueRow(strings.totalFuturesEquityLabel, "$${"%,.2f".format(realBinanceEquityUsdt)}", ProfitEmerald)
          PremiumButton(
            text = "${strings.useRealMarginLabel} (${ltrIsolate("$" + "%,.2f".format(realBinanceFreeUsdt))})",
            onClick = onSyncFromBinance,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("sync_real_binance_capital_button"),
            leadingIcon = Icons.Default.Sync,
            accentColor = ElectricBlue
          )
        } else {
          Text(
            strings.binanceNotLinkedNote,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
          PremiumOutlinedButton(
            text = strings.screenBinanceConnection,
            onClick = onOpenBinanceConnection,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            accentColor = ElectricBlue
          )
        }
      }
    }

    item {
      OrderEligibilityPanel(
        strings = strings,
        report = eligibilityReport,
        isBusy = isBusy,
        onRefreshEligibility = onCheckEligibility,
        compact = true
      )
    }

    item {
      TerminalCard {
        Text(strings.capitalLimitTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        PremiumTextField(
          label = strings.capitalLimitLabel,
          value = allocationText,
          onValueChange = { v -> allocationText = v.filter { it.isDigit() || it == '.' } },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          modifier = Modifier.fillMaxWidth().testTag("capital_allocation_input")
        )
        val capVal = allocationText.toDoubleOrNull() ?: 0.0
        Text("${strings.maxExposureLabel}: ${ltrIsolate(maxExposurePct.toInt().toString() + "%")} (${ltrIsolate("$" + "%,.2f".format(capVal * maxExposurePct / 100.0) + " USDT")})", style = MaterialTheme.typography.labelMedium, color = TextSecondary, fontWeight = FontWeight.SemiBold, maxLines = 2)
        Slider(
          value = maxExposurePct,
          onValueChange = { maxExposurePct = it },
          valueRange = 10f..100f,
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        )
        RiskMeter(
          fraction = maxExposurePct / 100f,
          label = strings.maxExposureLabel,
          valueLabel = maxExposurePct.toInt().toString() + "%"
        )

        PremiumButton(
          text = strings.saveSettings,
          onClick = {
            val parsed = allocationText.toDoubleOrNull()
            if (parsed == null || parsed < 0.0) {
              onValidationError(strings.validCapitalError)
              return@PremiumButton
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
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save_capital_button"),
          accentColor = ElectricPurple
        )
        PremiumOutlinedButton(
          text = strings.resetAllocationLabel,
          onClick = onResetToZero,
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("reset_capital_zero_button"),
          accentColor = LossCrimson
        )
      }
    }

    item {
      TerminalCard(borderColor = if (noLeverageMode) ProfitEmerald.copy(alpha = 0.5f) else ElectricBlue.copy(alpha = 0.25f)) {
        Text(strings.marginLeverageDefaultsTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(strings.noLeverageModeLabel, style = MaterialTheme.typography.titleSmall, color = if (noLeverageMode) ProfitEmerald else TextPrimary, fontWeight = FontWeight.Bold)
            Text(
              strings.noLeverageNote,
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
        Text("${strings.defaultMarginLeverageLabel} (${if (noLeverageMode) strings.locked1xLabel else ltrIsolate("1x–20x")})", style = MaterialTheme.typography.labelMedium, color = TextSecondary, maxLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(selected = futuresMarginType == "ISOLATED", onClick = { futuresMarginType = "ISOLATED" }, label = { Text(strings.isolatedLabel, maxLines = 1) }, modifier = Modifier.heightIn(min = 48.dp))
          FilterChip(selected = futuresMarginType == "CROSSED", onClick = { futuresMarginType = "CROSSED" }, label = { Text(strings.crossLabel, maxLines = 1) }, modifier = Modifier.heightIn(min = 48.dp))
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(1, 3, 5, 10, 20).forEach { lev ->
            FilterChip(
              selected = (if (noLeverageMode) 1 else futuresLeverage) == lev,
              enabled = !noLeverageMode || lev == 1,
              onClick = { futuresLeverage = lev },
              label = { LtrContent { Text("${lev}x", maxLines = 1, softWrap = false) } },
              modifier = Modifier.heightIn(min = 48.dp).testTag("capital_lev_chip_${lev}x")
            )
          }
        }
        PremiumOutlinedButton(
          text = strings.applyLeverageDefaultsLabel,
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
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save_futures_defaults_button"),
          accentColor = ElectricBlue
        )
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
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      Text(strings.screenRiskManagement, style = MaterialTheme.typography.headlineMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
    }
    item {
      TerminalCard {
        MetricKeyValueRow(strings.maxRiskTradeLabel, "$${"%.2f".format(riskDollar)} USDT (${"%.1f".format(maxRiskPerTrade)}%)", WarningAmber)
        MetricKeyValueRow(strings.dailyBreakerLabel, "-$${"%.2f".format(dailyBreakerDollar)} USDT (${"%.1f".format(maxDailyLoss)}%)", LossCrimson)
        if (tradingConfig.allocatedCapitalUsdt in 0.5..10.0 && estNotionalAtDefaultSl < 5.0) {
          Text(
            strings.smallCapitalRiskNote.replace("{capital}", "$" + "%.2f".format(tradingConfig.allocatedCapitalUsdt)),
            style = MaterialTheme.typography.labelSmall,
            color = WarningAmber
          )
        }
      }
    }
    item {
      TerminalCard {
        Text(strings.executionGuardTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(strings.keepTrackingLabel, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
            Text(strings.executionGuardSub, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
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
            text = strings.scannerSyncNote,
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
                label = { Text(ScannerCategory.label(cat, strings.isArabic), maxLines = 1) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("risk_scanner_cat_${cat.lowercase()}")
              )
            }
          }
        }
      }
    }
    item {
      TerminalCard {
        RiskSliderRow(
          label = strings.riskPerTradeLabel,
          valueLabel = "%.1f".format(maxRiskPerTrade) + "%",
          value = maxRiskPerTrade,
          valueRange = 0.5f..5.0f,
          onValueChange = { maxRiskPerTrade = it }
        )
        RiskMeter(
          fraction = (maxRiskPerTrade / 5.0f).coerceIn(0f, 1f),
          label = strings.riskLabel,
          valueLabel = "%.1f".format(maxRiskPerTrade) + "%"
        )
        RiskSliderRow(
          label = strings.maxDailyLossLabel,
          valueLabel = "%.1f".format(maxDailyLoss) + "%",
          value = maxDailyLoss,
          valueRange = 1.0f..15.0f,
          onValueChange = { maxDailyLoss = it }
        )
        RiskSliderRow(
          label = strings.maxOpenPositionsLabel,
          valueLabel = maxOpenPos.toInt().toString(),
          value = maxOpenPos,
          valueRange = 1f..10f,
          onValueChange = { maxOpenPos = it }
        )
        RiskSliderRow(
          label = strings.minRiskRewardLabel,
          valueLabel = "%.2f".format(minRR) + "x",
          value = minRR,
          valueRange = 1.2f..4.0f,
          onValueChange = { minRR = it }
        )
        RiskSliderRow(
          label = strings.defaultSlLabel,
          valueLabel = "%.1f".format(slPct) + "%",
          value = slPct,
          valueRange = 0.5f..10.0f,
          onValueChange = { slPct = it }
        )
        RiskSliderRow(
          label = strings.defaultTpLabel,
          valueLabel = "%.1f".format(tpPct) + "%",
          value = tpPct,
          valueRange = 1.0f..25.0f,
          onValueChange = { tpPct = it }
        )

        Text(strings.safetyPolicyTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf("KEEP_SL_TP", "HOLD_MANUAL", "CLOSE_ALL_MARKET").forEach { pol ->
            FilterChip(
              selected = safetyPolicy == pol,
              onClick = { safetyPolicy = pol },
              label = {
                Text(
                  when (pol) {
                    "KEEP_SL_TP" -> strings.keepSlTpLabel
                    "HOLD_MANUAL" -> strings.holdManualLabel
                    else -> strings.closeAllMarketLabel
                  },
                  maxLines = 1
                )
              },
              modifier = Modifier.heightIn(min = 48.dp)
            )
          }
        }
        PremiumButton(
          text = strings.saveSettings,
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
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save_risk_button"),
          accentColor = ElectricBlue
        )
      }
    }
  }
}

/**
 * Notification control center: master switch, per-module and per-type
 * switches, a clear "stop Signal notifications" button, temporary snooze,
 * and per-module rate limits for opportunity/error alerts. Settings are
 * persisted in NotificationControlStore and enforced inside
 * TradeNotificationDispatcher for every posting path.
 */
@Composable
private fun NotificationControlCenter(
  strings: AppStrings,
  notificationsEnabled: Boolean,
  onNotificationsChanged: (Boolean) -> Unit
) {
  val context = LocalContext.current
  var control by remember {
    mutableStateOf(
      NotificationControlStore.load(context).copy(masterEnabled = notificationsEnabled)
    )
  }
  fun update(next: NotificationControlSettings) {
    control = next
    NotificationControlStore.save(context, next)
  }
  val nowMs = System.currentTimeMillis()
  val snoozed = control.isSnoozed(nowMs)

  Text(strings.notifControlTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
  Text(strings.notifControlHint, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
  Row(modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
    Text(strings.notifMasterLabel, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 2, modifier = Modifier.weight(1f))
    Switch(
      checked = notificationsEnabled,
      onCheckedChange = { enabled ->
        onNotificationsChanged(enabled)
        update(control.copy(masterEnabled = enabled))
      },
      modifier = Modifier.testTag("notif_master_switch")
    )
  }
  val signalOn = control.isModuleEnabled(NotifModule.SIGNAL)
  PremiumOutlinedButton(
    text = if (signalOn) strings.stopSignalNotifsLabel else strings.resumeSignalNotifsLabel,
    onClick = {
      update(control.copy(moduleEnabled = control.moduleEnabled + (NotifModule.SIGNAL to !signalOn)))
    },
    leadingIcon = Icons.Default.Notifications,
    accentColor = if (signalOn) LossCrimson else ProfitEmerald,
    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("notif_stop_signal_button")
  )
  Text(strings.notifModulesTitle, style = MaterialTheme.typography.labelLarge, color = TextSecondary, fontWeight = FontWeight.SemiBold)
  listOf(
    NotifModule.SIGNAL to strings.notifModuleSignal,
    NotifModule.QUICK to strings.notifModuleQuick,
    NotifModule.MICRO to strings.notifModuleMicro,
    NotifModule.AUTONOMOUS to strings.notifModuleAutonomous,
    NotifModule.MANUAL to strings.notifModuleManual
  ).forEach { (module, label) ->
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 2, modifier = Modifier.weight(1f))
      Switch(
        checked = control.isModuleEnabled(module),
        onCheckedChange = { enabled ->
          update(control.copy(moduleEnabled = control.moduleEnabled + (module to enabled)))
        },
        modifier = Modifier.testTag("notif_module_${module.name}")
      )
    }
  }
  Text(strings.notifTypesTitle, style = MaterialTheme.typography.labelLarge, color = TextSecondary, fontWeight = FontWeight.SemiBold)
  listOf(
    NotifType.OPEN to strings.notifTypeOpen,
    NotifType.CLOSE to strings.notifTypeClose,
    NotifType.OPPORTUNITY to strings.notifTypeOpportunity,
    NotifType.ERROR to strings.notifTypeError,
    NotifType.PROTECTION to strings.notifTypeProtection
  ).forEach { (type, label) ->
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 2, modifier = Modifier.weight(1f))
      Switch(
        checked = control.isTypeEnabled(type),
        onCheckedChange = { enabled ->
          update(control.copy(typeEnabled = control.typeEnabled + (type to enabled)))
        },
        modifier = Modifier.testTag("notif_type_${type.name}")
      )
    }
  }
  Text(strings.notifSnoozeTitle, style = MaterialTheme.typography.labelLarge, color = TextSecondary, fontWeight = FontWeight.SemiBold)
  if (snoozed) {
    Text(strings.notifSnoozedLabel, style = MaterialTheme.typography.labelMedium, color = WarningAmber, fontWeight = FontWeight.SemiBold)
  }
  Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    FilterChip(
      selected = snoozed && control.snoozeUntilMs != Long.MAX_VALUE,
      onClick = { update(control.copy(snoozeUntilMs = System.currentTimeMillis() + 3_600_000L)) },
      label = { Text(strings.notifSnoozeHour, maxLines = 1) },
      modifier = Modifier.heightIn(min = 48.dp).testTag("notif_snooze_hour")
    )
    FilterChip(
      selected = false,
      onClick = {
        update(
          control.copy(
            snoozeUntilMs = NotificationControlPolicy.snoozeUntilTomorrowMs(
              System.currentTimeMillis(), java.util.TimeZone.getDefault()
            )
          )
        )
      },
      label = { Text(strings.notifSnoozeTomorrow, maxLines = 1) },
      modifier = Modifier.heightIn(min = 48.dp).testTag("notif_snooze_tomorrow")
    )
    FilterChip(
      selected = control.snoozeUntilMs == Long.MAX_VALUE,
      onClick = { update(control.copy(snoozeUntilMs = Long.MAX_VALUE)) },
      label = { Text(strings.notifSnoozeUntilOn, maxLines = 1) },
      modifier = Modifier.heightIn(min = 48.dp).testTag("notif_snooze_until_on")
    )
    if (snoozed) {
      FilterChip(
        selected = false,
        onClick = { update(control.copy(snoozeUntilMs = 0L)) },
        label = { Text(strings.notifSnoozeCancel, maxLines = 1) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("notif_snooze_cancel")
      )
    }
  }
  Text(strings.notifOppLimitLabel, style = MaterialTheme.typography.labelLarge, color = TextSecondary, fontWeight = FontWeight.SemiBold)
  Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    listOf(0, 15, 30, 60, 180).forEach { minutes ->
      FilterChip(
        selected = control.opportunityMinIntervalMin == minutes,
        onClick = { update(control.copy(opportunityMinIntervalMin = minutes)) },
        label = {
          Text(
            if (minutes == 0) strings.notifLimitOff
            else strings.notifEveryMinutes.replace("{min}", minutes.toString()),
            maxLines = 1
          )
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("notif_opp_limit_$minutes")
      )
    }
  }
  Text(strings.notifErrLimitLabel, style = MaterialTheme.typography.labelLarge, color = TextSecondary, fontWeight = FontWeight.SemiBold)
  Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    listOf(0, 5, 15, 30, 60).forEach { minutes ->
      FilterChip(
        selected = control.errorMinIntervalMin == minutes,
        onClick = { update(control.copy(errorMinIntervalMin = minutes)) },
        label = {
          Text(
            if (minutes == 0) strings.notifLimitOff
            else strings.notifEveryMinutes.replace("{min}", minutes.toString()),
            maxLines = 1
          )
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("notif_err_limit_$minutes")
      )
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
  themeMode: ThemeMode = ThemeMode.LIGHT,
  onThemeModeChanged: (ThemeMode) -> Unit = {},
  onAccentChanged: (String) -> Unit,
  onCurrencyChanged: (String) -> Unit,
  onNotificationsChanged: (Boolean) -> Unit,
  notificationPermissionGranted: Boolean = true,
  onSendTestNotification: () -> Boolean = { false },
  onOpenNotificationSettings: () -> Unit = {},
  onSaveBackendUrl: (String) -> Unit,
  onSaveWorkerToken: (String) -> Unit = {},
  onTestWorkerHealth: () -> Unit = {},
  onOpenBinance: () -> Unit,
  onSignOut: () -> Unit
) {
  var urlInput by remember(backendUrl) { mutableStateOf(backendUrl) }
  var tokenInput by remember(workerToken) { mutableStateOf(workerToken) }
  var testNotificationResult by remember { mutableStateOf<String?>(null) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      Text(strings.screenAppSettings, style = MaterialTheme.typography.headlineMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
    }

    item {
      TerminalCard {
        Text(strings.profileAccountTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        MetricKeyValueRow(strings.traderLabel, profile.displayName.ifBlank { strings.traderLabel }, TextPrimary)
        MetricKeyValueRow(strings.emailLabel, profile.email.ifBlank { strings.signedInLabel }, ElectricBlue)
        MetricKeyValueRow(strings.liveExecutionLabel, if (profile.liveModeUnlocked) strings.unlockedLabel else strings.safeLockedLabel, if (profile.liveModeUnlocked) LossCrimson else ProfitEmerald)
      }
    }

    item {
      TerminalCard {
        Text(strings.appearanceAccentTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        Text(strings.themeModeTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(
            ThemeMode.LIGHT to strings.themeLightLabel,
            ThemeMode.DARK to strings.themeDarkLabel,
            ThemeMode.SYSTEM to strings.themeSystemLabel
          ).forEach { (mode, label) ->
            FilterChip(
              selected = themeMode == mode,
              onClick = { onThemeModeChanged(mode) },
              label = { Text(label, maxLines = 1) },
              modifier = Modifier.heightIn(min = 48.dp).testTag("theme_mode_${mode.name}")
            )
          }
        }
        Text(strings.themeModeHint, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          ThemeAccentPreset.entries.forEach { preset ->
            FilterChip(
              selected = accentPreset == preset.id,
              onClick = { onAccentChanged(preset.id) },
              label = { Text(preset.label, maxLines = 1) },
              modifier = Modifier.heightIn(min = 48.dp).testTag("accent_${preset.id}")
            )
          }
        }
        Text(strings.languageLabel, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        Text(strings.languageHintLabel, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        LanguageSwitcher(
          language = language,
          onLanguageChanged = onLanguageChanged,
          modifier = Modifier.fillMaxWidth().testTag("settings_language_switcher")
        )
        Text(strings.quoteCurrencyTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("USDT", "USD").forEach { curr ->
            FilterChip(
              selected = currencyDisplay == curr,
              onClick = { onCurrencyChanged(curr) },
              label = { LtrContent { Text(curr, maxLines = 1, softWrap = false) } },
              modifier = Modifier.heightIn(min = 48.dp)
            )
          }
        }
        NotificationControlCenter(
          strings = strings,
          notificationsEnabled = notificationsEnabled,
          onNotificationsChanged = onNotificationsChanged
        )
        Text(
          text = if (notificationPermissionGranted) {
            strings.notificationPermissionGrantedLabel
          } else {
            strings.notificationPermissionDeniedLabel
          },
          style = MaterialTheme.typography.labelMedium,
          color = if (notificationPermissionGranted) ProfitEmerald else WarningAmber,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.testTag("notification_permission_status")
        )
        if (!notificationPermissionGranted) {
          Text(strings.notificationPermissionHintLabel, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        PremiumOutlinedButton(
          text = strings.sendTestNotificationLabel,
          onClick = {
            testNotificationResult = if (onSendTestNotification()) {
              strings.testNotificationSentLabel
            } else {
              strings.testNotificationBlockedLabel
            }
          },
          leadingIcon = Icons.Default.Notifications,
          accentColor = ElectricBlue,
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("send_test_notification_button")
        )
        if (!notificationPermissionGranted) {
          PremiumOutlinedButton(
            text = strings.openNotificationSettingsLabel,
            onClick = onOpenNotificationSettings,
            accentColor = WarningAmber,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("open_notification_settings_button")
          )
        }
        testNotificationResult?.let { result ->
          Text(
            result,
            style = MaterialTheme.typography.labelMedium,
            color = if (result == strings.testNotificationSentLabel) ProfitEmerald else WarningAmber,
            modifier = Modifier.testTag("test_notification_result")
          )
        }
      }
    }

    item {
      TerminalCard {
        Text(strings.backendUrlLabel, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
        PremiumTextField(
          label = strings.backendEndpointLabel,
          value = urlInput,
          onValueChange = { urlInput = it },
          placeholder = "https://nemotrade-ai-worker.<name>.workers.dev",
          modifier = Modifier.fillMaxWidth().testTag("backend_url_input")
        )
        PremiumTextField(
          label = strings.workerTokenLabel,
          value = tokenInput,
          onValueChange = { tokenInput = it },
          placeholder = strings.workerTokenPlaceholder,
          visualTransformation = PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth().testTag("worker_token_input")
        )
        Text(
          strings.workerTokenNote,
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
        PremiumButton(
          text = strings.saveSettings,
          onClick = {
            onSaveBackendUrl(urlInput)
            onSaveWorkerToken(tokenInput)
          },
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save_backend_url_button"),
          accentColor = ElectricPurple
        )
        PremiumOutlinedButton(
          text = strings.testWorkerHealthLabel,
          onClick = onTestWorkerHealth,
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("test_worker_health_button"),
          accentColor = ElectricBlue
        )
        PremiumOutlinedButton(
          text = strings.screenBinanceConnection,
          onClick = onOpenBinance,
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
          leadingIcon = Icons.Default.Security,
          accentColor = ElectricBlue
        )
      }
    }

    item {
      TerminalCard {
        MetricKeyValueRow(strings.architectureLabel, "Binance USD-M Futures • Firebase AI Logic", ElectricBlue)
        MetricKeyValueRow(strings.securityLabel, "App Check + Zero Keys in APK", ProfitEmerald)
        PremiumOutlinedButton(
          text = strings.signOut,
          onClick = onSignOut,
          modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("sign_out_button"),
          leadingIcon = Icons.AutoMirrored.Filled.ExitToApp,
          accentColor = LossCrimson
        )
      }
    }
  }
}

/** Label + LTR value + slider row; slider mirrors with layout direction. */
@Composable
private fun RiskSliderRow(
  label: String,
  valueLabel: String,
  value: Float,
  valueRange: ClosedFloatingPointRange<Float>,
  onValueChange: (Float) -> Unit
) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = TextSecondary,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        modifier = Modifier.weight(1f)
      )
      LtrContent {
        Text(
          valueLabel,
          style = MaterialTheme.typography.labelMedium,
          color = ElectricPurple,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          softWrap = false
        )
      }
    }
    Slider(
      value = value,
      onValueChange = onValueChange,
      valueRange = valueRange,
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    )
  }
}
