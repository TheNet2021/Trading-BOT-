package com.example.ui.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.BacktestReport
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.example.domain.AppStrings
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.MetricTile
import com.example.ui.components.StatusPill
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

// CONTROL HUB (Links cleanly to Screens 5-11)
@Composable
fun ControlHubScreen(
  strings: AppStrings,
  onNavigate: (String) -> Unit
) {
  val items = listOf(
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
      Text("Control & Security Center", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
      Text("Configure Binance Spot, Autonomous AI Agent, Capital, Risk & Analytics.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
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
          Text(title, style = MaterialTheme.typography.titleMedium)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextSecondary)
      }
    }
  }
}

// 9. CAPITAL MANAGEMENT SCREEN
@Composable
fun CapitalManagementScreen(
  profile: UserProfile,
  tradingConfig: TradingConfig,
  strings: AppStrings,
  onSaveConfig: (TradingConfig) -> Unit,
  onToggleLiveUnlock: (Boolean) -> Unit,
  binanceConnected: Boolean = false,
  realBinanceFreeUsdt: Double = 0.0,
  realBinanceTotalSpotUsdt: Double = 0.0,
  onSyncFromBinance: () -> Unit = {},
  onResetToZero: () -> Unit = {},
  onOpenBinanceConnection: () -> Unit = {},
  onValidationError: (String) -> Unit = {}
) {
  var allocationText by remember(tradingConfig.allocatedCapitalUsdt) {
    mutableStateOf(
      if (tradingConfig.allocatedCapitalUsdt <= 0.0) {
        "0"
      } else {
        "%.2f".format(tradingConfig.allocatedCapitalUsdt).trimEnd('0').trimEnd('.')
      }
    )
  }
  var maxExposurePct by remember(tradingConfig.maxExposurePct) {
    mutableFloatStateOf(tradingConfig.maxExposurePct.toFloat())
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenCapitalManagement, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }

    item {
      GlassSurfaceCard(borderColor = if (binanceConnected) ProfitEmerald.copy(alpha = 0.5f) else WarningAmber.copy(alpha = 0.45f)) {
        Text("Real Binance Spot Balance", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        if (binanceConnected) {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            MetricTile("Free USDT", "$${"%,.2f".format(realBinanceFreeUsdt)}", ElectricBlue, modifier = Modifier.weight(1f))
            MetricTile("Total Spot Equity", "$${"%,.2f".format(realBinanceTotalSpotUsdt)}", ProfitEmerald, modifier = Modifier.weight(1f))
          }
          Spacer(Modifier.height(10.dp))
          Button(
            onClick = onSyncFromBinance,
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("sync_real_binance_capital_button"),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
            shape = RoundedCornerShape(14.dp)
          ) {
            Text("Use Real Binance Free USDT ($${"%,.2f".format(realBinanceFreeUsdt)})", fontWeight = FontWeight.Bold)
          }
        } else {
          Text(
            text = "Binance Spot API is not linked yet. Connect your read/trade Spot API key on your Cloud Run backend to sync your real USDT wallet balance automatically (zero fake defaults).",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
          Spacer(Modifier.height(10.dp))
          OutlinedButton(
            onClick = onOpenBinanceConnection,
            modifier = Modifier.fillMaxWidth().height(48.dp)
          ) {
            Text(strings.screenBinanceConnection)
          }
        }
      }
    }

    item {
      GlassSurfaceCard {
        Text("Allocated Bot Capital (USDT)", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text("Exact maximum USDT capital the autonomous engine may deploy. Never exceeds this limit.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
          value = allocationText,
          onValueChange = { v -> allocationText = v.filter { it.isDigit() || it == '.' } },
          label = { Text("Exact Capital Limit (USDT, min 10 to trade or 0 to clear)") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("capital_allocation_input")
        )
        Spacer(Modifier.height(12.dp))
        val capVal = allocationText.toDoubleOrNull() ?: 0.0
        Text(
          text = "Max Portfolio Exposure: ${maxExposurePct.toInt()}% ($${"%,.2f".format(capVal * maxExposurePct / 100.0)} USDT)",
          style = MaterialTheme.typography.labelMedium
        )
        Slider(value = maxExposurePct, onValueChange = { maxExposurePct = it }, valueRange = 10f..100f)

        Spacer(Modifier.height(12.dp))
        Button(
          onClick = {
            val parsed = allocationText.toDoubleOrNull()
            if (parsed == null || (parsed > 0.0 && parsed < 10.0)) {
              onValidationError("Enter 0 to clear capital or at least 10 USDT (Binance Spot minimum).")
              return@Button
            }
            onSaveConfig(
              tradingConfig.copy(
                allocatedCapitalUsdt = parsed.coerceIn(0.0, 10_000_000.0),
                maxExposurePct = maxExposurePct.toDouble()
              )
            )
          },
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("save_capital_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
          shape = RoundedCornerShape(14.dp)
        ) {
          Text(strings.saveSettings, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
          onClick = onResetToZero,
          modifier = Modifier.fillMaxWidth().height(46.dp).testTag("reset_capital_zero_button")
        ) {
          Text("Reset Allocation to $0.00 USDT")
        }
      }
    }

    item {
      GlassSurfaceCard(borderColor = if (profile.liveModeUnlocked) LossCrimson.copy(0.6f) else WarningAmber.copy(0.5f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (profile.liveModeUnlocked) strings.unlockLive else strings.lockLive,
              style = MaterialTheme.typography.titleMedium,
              color = if (profile.liveModeUnlocked) LossCrimson else WarningAmber
            )
            Text(strings.liveLockedNotice, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          }
          Switch(
            checked = profile.liveModeUnlocked,
            onCheckedChange = onToggleLiveUnlock,
            modifier = Modifier.testTag("live_unlock_switch")
          )
        }
      }
    }
  }
}

// 10. RISK MANAGEMENT SCREEN
@Composable
fun RiskManagementScreen(
  tradingConfig: TradingConfig,
  strings: AppStrings,
  onSaveConfig: (TradingConfig) -> Unit
) {
  var maxRiskPerTrade by remember(tradingConfig.maxRiskPerTradePct) {
    mutableFloatStateOf(tradingConfig.maxRiskPerTradePct.toFloat())
  }
  var maxDailyLoss by remember(tradingConfig.maxDailyLossPct) {
    mutableFloatStateOf(tradingConfig.maxDailyLossPct.toFloat())
  }
  var maxOpenPos by remember(tradingConfig.maxOpenPositions) {
    mutableFloatStateOf(tradingConfig.maxOpenPositions.toFloat())
  }
  var minRR by remember(tradingConfig.minRiskRewardRatio) {
    mutableFloatStateOf(tradingConfig.minRiskRewardRatio.toFloat())
  }
  var slPct by remember(tradingConfig.stopLossDefaultPct) {
    mutableFloatStateOf(tradingConfig.stopLossDefaultPct.toFloat())
  }
  var tpPct by remember(tradingConfig.takeProfitDefaultPct) {
    mutableFloatStateOf(tradingConfig.takeProfitDefaultPct.toFloat())
  }
  var safetyPolicy by remember(tradingConfig.stopSafetyPolicy) {
    mutableStateOf(tradingConfig.stopSafetyPolicy)
  }

  val riskDollar = tradingConfig.allocatedCapitalUsdt * (maxRiskPerTrade / 100.0)
  val dailyBreakerDollar = tradingConfig.allocatedCapitalUsdt * (maxDailyLoss / 100.0)

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenRiskManagement, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }

    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        MetricTile("Max Risk / Trade", "$${"%.2f".format(riskDollar)}", WarningAmber, modifier = Modifier.weight(1f))
        MetricTile("Daily Circuit Breaker", "-$${"%.2f".format(dailyBreakerDollar)}", LossCrimson, modifier = Modifier.weight(1f))
      }
    }

    item {
      GlassSurfaceCard {
        Text("Risk Per Trade: ${"%.1f".format(maxRiskPerTrade)}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = maxRiskPerTrade, onValueChange = { maxRiskPerTrade = it }, valueRange = 0.5f..5.0f)

        Text("Max Daily Loss Limit: ${"%.1f".format(maxDailyLoss)}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = maxDailyLoss, onValueChange = { maxDailyLoss = it }, valueRange = 1.0f..15.0f)

        Text("Max Open Positions: ${maxOpenPos.toInt()}", style = MaterialTheme.typography.labelMedium)
        Slider(value = maxOpenPos, onValueChange = { maxOpenPos = it }, valueRange = 1f..10f)

        Text("Min Risk/Reward Ratio: ${"%.2f".format(minRR)}x", style = MaterialTheme.typography.labelMedium)
        Slider(value = minRR, onValueChange = { minRR = it }, valueRange = 1.2f..4.0f)

        Text("Default Stop-Loss: ${"%.1f".format(slPct)}% | Take-Profit: ${"%.1f".format(tpPct)}%", style = MaterialTheme.typography.labelMedium)
        Slider(value = slPct, onValueChange = { slPct = it }, valueRange = 0.5f..10.0f)
        Slider(value = tpPct, onValueChange = { tpPct = it }, valueRange = 1.0f..25.0f)

        Spacer(Modifier.height(8.dp))
        Text("STOP AI Position Safety Policy", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          listOf("KEEP_SL_TP", "HOLD_MANUAL", "CLOSE_ALL_MARKET").forEach { pol ->
            FilterChip(
              selected = safetyPolicy == pol,
              onClick = { safetyPolicy = pol },
              label = { Text(pol.replace("_", " "), style = MaterialTheme.typography.labelSmall) }
            )
          }
        }

        Spacer(Modifier.height(14.dp))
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

// 11. APPLICATION SETTINGS & WALK-FORWARD ANALYTICS LAB
@Composable
fun SettingsScreen(
  profile: UserProfile,
  language: String,
  backendUrl: String,
  backtests: List<BacktestReport>,
  isBusy: Boolean,
  strings: AppStrings,
  onLanguageChanged: (String) -> Unit,
  onSaveBackendUrl: (String) -> Unit,
  onRunWalkForward: (String, String) -> Unit,
  onPromoteBacktest: (String) -> Unit,
  onSignOut: () -> Unit,
  watchlistPairs: List<String> = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT")
) {
  var urlInput by remember(backendUrl) { mutableStateOf(backendUrl) }
  var btSymbol by remember { mutableStateOf("BTCUSDT") }
  var btTimeframe by remember { mutableStateOf("1h") }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Text(strings.screenAppSettings, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    }

    item {
      GlassSurfaceCard {
        Text(strings.languageLabel, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          FilterChip(
            selected = language == "en",
            onClick = { onLanguageChanged("en") },
            label = { Text("English (LTR)") },
            modifier = Modifier.testTag("lang_en_chip")
          )
          FilterChip(
            selected = language == "ar",
            onClick = { onLanguageChanged("ar") },
            label = { Text("العربية (RTL)") },
            modifier = Modifier.testTag("lang_ar_chip")
          )
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
          value = urlInput,
          onValueChange = { urlInput = it },
          label = { Text(strings.backendUrlLabel) },
          placeholder = { Text("https://nemotrade-backend-xyz.run.app") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("backend_url_input")
        )
        Spacer(Modifier.height(4.dp))
        Text(
          text = "Optional for Paper Trading; required for Binance Testnet & Live Spot execution.",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
        Spacer(Modifier.height(10.dp))
        Button(
          onClick = { onSaveBackendUrl(urlInput) },
          modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_backend_url_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple)
        ) {
          Text(strings.saveSettings)
        }
      }
    }

    item {
      GlassSurfaceCard(borderColor = ElectricBlue.copy(alpha = 0.5f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Icon(Icons.Default.Analytics, contentDescription = null, tint = ElectricBlue)
          Text("Walk-Forward Validation Lab", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = "Historical 70/30 out-of-sample simulation with 0.10% Binance Spot fees. Strategies never auto-deploy to Live and require explicit user approval.",
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary
        )
        Spacer(Modifier.height(10.dp))
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          watchlistPairs.ifEmpty { listOf("BTCUSDT", "ETHUSDT", "SOLUSDT") }.forEach { sym ->
            FilterChip(selected = btSymbol == sym, onClick = { btSymbol = sym }, label = { Text(sym) })
          }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("15m", "1h", "4h", "1d").forEach { tf ->
            FilterChip(selected = btTimeframe == tf, onClick = { btTimeframe = tf }, label = { Text(tf) })
          }
        }
        Spacer(Modifier.height(10.dp))
        Button(
          onClick = { onRunWalkForward(btSymbol, btTimeframe) },
          enabled = !isBusy,
          modifier = Modifier.fillMaxWidth().height(50.dp).testTag("run_walk_forward_button"),
          colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack)
        ) {
          Text(strings.runWalkForward, fontWeight = FontWeight.Bold)
        }
      }
    }

    items(backtests, key = { it.id }) { report ->
      GlassSurfaceCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("${report.symbol} (${report.timeframe})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
          StatusPill(
            text = if (report.walkForwardPassed) "PASSED" else "REJECTED",
            color = if (report.walkForwardPassed) ProfitEmerald else WarningAmber
          )
        }
        Spacer(Modifier.height(6.dp))
        Text(
          text = "In-Sample: ${"%.2f".format(report.inSampleReturnPct)}% | OOS: ${"%.2f".format(report.outOfSampleReturnPct)}% | Sharpe: ${"%.2f".format(report.sharpeRatio)} | MaxDD: ${"%.1f".format(report.maxDrawdownPct)}%",
          style = MaterialTheme.typography.labelMedium,
          color = ElectricBlue
        )
        Spacer(Modifier.height(4.dp))
        Text(report.notes, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        if (report.walkForwardPassed && !report.promotedToPaper) {
          Spacer(Modifier.height(8.dp))
          OutlinedButton(
            onClick = { onPromoteBacktest(report.id) },
            modifier = Modifier.fillMaxWidth()
          ) {
            Text("Promote to Paper Queue")
          }
        }
      }
    }

    item {
      GlassSurfaceCard {
        Text("Signed in: ${profile.displayName} (${profile.email})", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Spacer(Modifier.height(10.dp))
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
