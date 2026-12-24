package com.example.modules.capitalprotection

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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import kotlin.math.abs

@Composable
fun CapitalProtectionScreen(
  viewModel: CapitalProtectionViewModel
) {
  val ui by viewModel.uiState.collectAsStateWithLifecycle()
  val st = ui.state
  val daily = st.daily
  val unackAlerts = st.alerts.count { !it.acknowledged }
  var selectedTab by remember { mutableIntStateOf(0) }
  var symbolInput by remember { mutableStateOf("SOLUSDT") }
  var slInput by remember { mutableStateOf("") }
  var tpInput by remember { mutableStateOf("") }
  var confirmExecute by remember { mutableStateOf(false) }

  if (confirmExecute) {
    val sl = slInput.toDoubleOrNull() ?: 0.0
    val tp = tpInput.toDoubleOrNull() ?: 0.0
    AlertDialog(
      onDismissRequest = { confirmExecute = false },
      title = { Text("Execute Protected REAL Spot Order?") },
      text = {
        Text(
          "This submits a REAL Binance Mainnet Spot MARKET BUY for $symbolInput ONLY if live exchange filters, 1%/2% risk caps, fee reserves, daily loss cap ($${"%.2f".format(daily.effectiveDailyLossLimitUsdt)}), and net R:R all pass. Verified OCO SL/TP will be checked immediately on Binance."
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            confirmExecute = false
            viewModel.executeApprovedProposal(symbolInput, sl, tp)
          }
        ) { Text("Confirm REAL Spot", color = ProfitEmerald) }
      },
      dismissButton = {
        TextButton(onClick = { confirmExecute = false }) { Text("Cancel") }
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
    // Hero Risk Preservation Overview
    item {
      val lossLimit = daily.effectiveDailyLossLimitUsdt.coerceAtLeast(0.01)
      val lossUsed = (-daily.todayRealizedNetPnlUsdt).coerceAtLeast(0.0)
      val lossPct = (lossUsed / lossLimit).toFloat().coerceIn(0f, 1f)
      val statusColor = if (daily.dailyLossLimitReached) LossCrimson else ProfitEmerald

      GlowHeroCard(borderColor = statusColor.copy(alpha = 0.55f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill("SPOT 1x ONLY", CyanGlow)
            StatusPill(
              if (daily.dailyLossLimitReached) "DAILY HALT" else "CAPITAL GUARD",
              statusColor
            )
          }
          IconButton(
            onClick = { viewModel.refreshState(silent = false) },
            modifier = Modifier.testTag("cp_refresh_button")
          ) {
            Icon(Icons.Default.Refresh, contentDescription = "Refresh Capital Protection", tint = CyanGlow, modifier = Modifier.size(20.dp))
          }
        }
        Text(
          text = "Capital Protection & Risk Engine",
          style = MaterialTheme.typography.headlineSmall,
          color = TextPrimary,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "REAL Binance Spot only • 1% target / 2% ceiling risk • Max 1 open position • Max 2 entries/day • Explicitly returns INSUFFICIENT_CAPITAL instead of bypassing minimums.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        MetricKeyValueRow("Starting Daily Equity", "$${"%.4f".format(daily.startingEquityUsdt)}")
        MetricKeyValueRow(
          "Today Realized Net / Cap",
          "${if (daily.todayRealizedNetPnlUsdt >= 0) "+" else ""}$${"%.4f".format(daily.todayRealizedNetPnlUsdt)} / -$${"%.4f".format(daily.effectiveDailyLossLimitUsdt)}",
          valueColor = if (daily.dailyLossLimitReached) LossCrimson else ProfitEmerald
        )
        LinearProgressIndicator(
          progress = { lossPct },
          color = if (lossPct >= 0.85f) LossCrimson else if (lossPct >= 0.5f) WarningAmber else ProfitEmerald,
          trackColor = ObsidianSurface,
          modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(4.dp))
        )
        MetricKeyValueRow("Daily Entries / Open Pos", "${daily.todayEntriesCount}/2 entries • ${if (st.activePosition != null) "1/1" else "0/1"} open")
        daily.newEntriesBlockedReason?.let { reason ->
          Text(reason, style = MaterialTheme.typography.labelSmall, color = LossCrimson, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(6.dp))
        PremiumOutlinedButton(
          text = if (ui.isActionInFlight) "Reconciling..." else "Reconcile with Binance",
          onClick = { viewModel.reconcileNow() },
          accentColor = CyanGlow,
          leadingIcon = Icons.Default.Sync,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("cp_reconcile_button")
        )
      }
    }

    // Banner / Error
    if (ui.bannerMessage != null || ui.errorMessage != null) {
      item {
        val isErr = ui.errorMessage != null
        val accent = if (isErr) LossCrimson else CyanGlow
        TerminalCard(containerColor = DarkNavySurface, borderColor = accent.copy(alpha = 0.55f), padding = 10.dp) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(
              imageVector = if (isErr) Icons.Default.Warning else Icons.Default.Shield,
              contentDescription = if (isErr) "Error" else "Info",
              tint = accent,
              modifier = Modifier.size(18.dp)
            )
            Text(ui.errorMessage ?: ui.bannerMessage.orEmpty(), style = MaterialTheme.typography.labelSmall, color = TextPrimary, modifier = Modifier.weight(1f))
            IconButton(onClick = { viewModel.clearBanner() }) {
              Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = TextMuted, modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    }

    // Active Protected Position Card
    st.activePosition?.let { pos ->
      item {
        val pColor = when (pos.protectionState) {
          "ACTIVE_VERIFIED" -> ProfitEmerald
          "DEGRADED" -> WarningAmber
          else -> LossCrimson
        }
        TerminalCard(containerColor = DarkNavySurface, borderColor = pColor.copy(alpha = 0.65f), padding = 14.dp) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${pos.symbol} Protected Spot", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            StatusPill(pos.protectionState, pColor)
          }
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusPill(if (pos.slVerified) "SL CONFIRMED ✓" else "SL UNVERIFIED", if (pos.slVerified) ProfitEmerald else LossCrimson)
            StatusPill(if (pos.tpVerified) "TP CONFIRMED ✓" else "TP UNVERIFIED", if (pos.tpVerified) ProfitEmerald else WarningAmber)
            if (pos.isPartialFill) StatusPill("PARTIAL FILL", WarningAmber)
          }
          MetricKeyValueRow("Requested / Filled / Protected", "${"%.4f".format(pos.requestedBuyQty)} / ${"%.4f".format(pos.filledBuyQty)} / ${"%.4f".format(pos.protectedQty)}")
          MetricKeyValueRow("Entry / SL / TP", "${"%.4f".format(pos.entryPrice)} / ${"%.4f".format(pos.stopLoss)} / ${"%.4f".format(pos.takeProfit)}")
          Text(pos.protectionNote, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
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
        listOf(
          "Sizing Gate",
          "Reconcile",
          "Alerts ($unackAlerts)",
          "Trades (${st.closedTrades.size})",
          "Policy"
        ).forEachIndexed { idx, label ->
          FilterChip(
            selected = selectedTab == idx,
            onClick = { selectedTab = idx },
            label = { Text(label) },
            modifier = Modifier.testTag("cp_tab_$idx")
          )
        }
      }
    }

    when (selectedTab) {
      0 -> {
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CyanGlow.copy(alpha = 0.45f), padding = 14.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Default.Security, contentDescription = "Sizing Gate", tint = CyanGlow, modifier = Modifier.size(20.dp))
              Text("Pre-Trade Sizing & Filter Gate", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            }
            PremiumTextField(value = symbolInput, onValueChange = { symbolInput = it.uppercase() }, label = "Spot Pair (e.g. SOLUSDT)")
            PremiumTextField(value = slInput, onValueChange = { slInput = it }, label = "Proposed Stop-Loss Price")
            PremiumTextField(value = tpInput, onValueChange = { tpInput = it }, label = "Proposed Take-Profit Price")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              PremiumOutlinedButton(
                text = "Evaluate Sizing",
                onClick = {
                  viewModel.evaluateProposal(
                    symbolInput,
                    slInput.toDoubleOrNull() ?: 0.0,
                    tpInput.toDoubleOrNull() ?: 0.0
                  )
                },
                accentColor = CyanGlow,
                modifier = Modifier
                  .weight(1f)
                  .testTag("cp_evaluate_button")
              )
              PremiumButton(
                text = "Execute Protected",
                onClick = { confirmExecute = true },
                enabled = !ui.isActionInFlight && !daily.dailyLossLimitReached,
                accentColor = ProfitEmerald,
                modifier = Modifier
                  .weight(1f)
                  .testTag("cp_execute_button")
              )
            }
          }
        }
        st.lastEvaluation?.let { ev ->
          item { EvaluationDetailCard(ev) }
        }
      }

      1 -> {
        val rec = st.lastReconciliation
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = ElectricPurple.copy(alpha = 0.45f), padding = 14.dp) {
            Text("Binance Reconciliation Report", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            if (rec == null) {
              Text("Tap 'Reconcile with Binance' to compare backend state against actual Spot balances and open orders.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            } else {
              StatusPill(rec.status, if (rec.status == "MATCHED" || rec.status == "NO_POSITION") ProfitEmerald else WarningAmber)
              MetricKeyValueRow("Symbol", rec.symbol ?: "None")
              MetricKeyValueRow("Backend / Exchange Qty", "${"%.5f".format(rec.backendQty)} / ${"%.5f".format(rec.exchangeTotalQty)}")
              MetricKeyValueRow("Free / Locked Qty", "${"%.5f".format(rec.exchangeFreeQty)} / ${"%.5f".format(rec.exchangeLockedQty)}")
              MetricKeyValueRow("Protected Qty / Open Orders", "${"%.5f".format(rec.verifiedProtectedQty)} • ${rec.openOrdersCount}")
              MetricKeyValueRow("SL / TP Active", "${if (rec.slOrderActive) "YES" else "NO"} / ${if (rec.tpOrderActive) "YES" else "NO"}")
              Text(rec.actionTaken, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              if (rec.orphanAssets.isNotEmpty()) {
                Text("Orphan Assets:", style = MaterialTheme.typography.labelSmall, color = WarningAmber, fontWeight = FontWeight.Bold)
                rec.orphanAssets.forEach { o ->
                  Text("• ${o.totalQty} ${o.asset}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
              }
            }
          }
        }
      }

      2 -> {
        if (st.alerts.isNotEmpty()) {
          item {
            PremiumOutlinedButton(
              text = "Acknowledge All Alerts",
              onClick = { viewModel.ackAllAlerts() },
              accentColor = CyanGlow,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("cp_ack_alerts_button")
            )
          }
        }
        items(st.alerts, key = { it.id }) { a ->
          val aColor = when (a.severity) {
            "CRITICAL" -> LossCrimson
            "WARNING" -> WarningAmber
            else -> CyanGlow
          }
          TerminalCard(
            containerColor = if (a.acknowledged) ObsidianSurface else DarkNavySurface,
            borderColor = aColor.copy(alpha = if (a.acknowledged) 0.25f else 0.65f),
            padding = 12.dp
          ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              StatusPill(a.severity, aColor)
              Text(a.code, style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
            Text(a.message, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
          }
        }
      }

      3 -> {
        if (st.closedTrades.isEmpty()) {
          item {
            TerminalCard(containerColor = ObsidianSurface, borderColor = CardBorderNavy, padding = 14.dp) {
              Text("No closed trades recorded yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
          }
        } else {
          items(st.closedTrades, key = { it.executionId }) { t ->
            TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 12.dp) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(t.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                Text(
                  text = "${if (t.netRealizedPnlUsdt >= 0) "+" else ""}$${"%.4f".format(t.netRealizedPnlUsdt)}",
                  color = if (t.netRealizedPnlUsdt >= 0) ProfitEmerald else LossCrimson,
                  fontWeight = FontWeight.Bold
                )
              }
              MetricKeyValueRow("Entry / Exit / Fees", "${"%.4f".format(t.entryPrice)} / ${"%.4f".format(t.exitPrice)} / $${"%.4f".format(t.tradingFeesUsdt)} (${t.feeSource})")
              Text(t.exitReason, style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
          }
        }
      }

      4 -> {
        item {
          CpPolicyEditor(
            config = st.config,
            isActionInFlight = ui.isActionInFlight,
            onSave = { viewModel.updateConfig(it) }
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(20.dp)) }
  }
}

@Composable
private fun EvaluationDetailCard(ev: CpSizingEvaluationDto) {
  val accent = when {
    ev.approved -> ProfitEmerald
    ev.decisionCode == "INSUFFICIENT_CAPITAL" -> WarningAmber
    else -> LossCrimson
  }
  TerminalCard(containerColor = DarkNavySurface, borderColor = accent.copy(alpha = 0.6f), padding = 14.dp) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text(ev.symbol.ifBlank { "Proposal" }, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
      StatusPill(ev.decisionCode, accent)
    }
    Text(ev.reason, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    Spacer(modifier = Modifier.height(4.dp))
    MetricKeyValueRow("Equity / Available", "$${"%.4f".format(ev.accountEquityUsdt)} / $${"%.4f".format(ev.availableUsdt)}")
    MetricKeyValueRow("Fee Reserve / Cash Reserve", "$${"%.4f".format(ev.reservedFeeUsdt)} / $${"%.4f".format(ev.reservedCashUsdt)}")
    MetricKeyValueRow("Target 1% / Ceiling 2% Risk", "$${"%.4f".format(ev.targetRiskUsdt)} / $${"%.4f".format(ev.maxRiskCeilingUsdt)}")
    MetricKeyValueRow("Computed Qty / Notional", "${"%.5f".format(ev.computedQuantity)} • $${"%.2f".format(ev.computedNotionalUsdt)}")
    if (ev.shortfallForMinNotionalUsdt > 0.0) {
      MetricKeyValueRow("Max Safe Notional / Shortfall", "$${"%.2f".format(ev.maxNotionalWithinRiskCeilingUsdt)} / -$${"%.2f".format(ev.shortfallForMinNotionalUsdt)}", valueColor = WarningAmber)
    }
    MetricKeyValueRow("Est. Total Costs", "$${"%.4f".format(ev.totalEstimatedCostUsdt)} (spread ${"%.3f".format(ev.spreadPct)}%)")
    MetricKeyValueRow(
      "Expected Net PnL / Net R:R",
      "${if (ev.expectedNetProfitUsdt >= 0) "+" else ""}$${"%.4f".format(ev.expectedNetProfitUsdt)} • ${"%.2f".format(ev.netRewardRiskRatio)}:1",
      valueColor = if (ev.expectedNetProfitUsdt > 0 && ev.netRewardRiskRatio >= 1.5) ProfitEmerald else LossCrimson
    )
    ev.filters?.let { f ->
      Spacer(modifier = Modifier.height(6.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusPill("LOT_SIZE", if (f.lotSizeValid) ProfitEmerald else LossCrimson)
        StatusPill("NOTIONAL", if (f.notionalValid) ProfitEmerald else LossCrimson)
        StatusPill("PRICE", if (f.pricePrecisionValid) ProfitEmerald else LossCrimson)
      }
      f.notes.forEach { n ->
        Text("• $n", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      }
    }
  }
}

@Composable
private fun CpPolicyEditor(
  config: CpConfigDto,
  isActionInFlight: Boolean,
  onSave: (CpUpdateConfigRequest) -> Unit
) {
  var targetRiskPct by remember(config.updatedAtMs) { mutableStateOf("%.2f".format(config.targetRiskPct * 100)) }
  var dailyCapUsdt by remember(config.updatedAtMs) { mutableStateOf("%.2f".format(config.dailyLossAbsoluteCapUsdt)) }
  var minRr by remember(config.updatedAtMs) { mutableStateOf("%.2f".format(config.minNetRewardRisk)) }
  var cashReservePct by remember(config.updatedAtMs) { mutableStateOf("%.1f".format(config.cashReservePct * 100)) }
  var absCapEnabled by remember(config.updatedAtMs) { mutableStateOf(config.absoluteDailyLossCapEnabled) }
  var autoReduce by remember(config.updatedAtMs) { mutableStateOf(config.autoReduceUnprotectedExposure) }

  TerminalCard(containerColor = DarkNavySurface, borderColor = ElectricPurple.copy(alpha = 0.5f), padding = 14.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Tune, contentDescription = "Policy", tint = ElectricPurple, modifier = Modifier.size(20.dp))
      Text("Risk Policy (Hard Caps Enforced)", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
    Text("Locked server-side: Max 1 open position • Max 2 entries/day • 2% absolute risk ceiling • Spot 1x cash-only.", style = MaterialTheme.typography.labelSmall, color = TextMuted)
    PremiumTextField(value = targetRiskPct, onValueChange = { targetRiskPct = it }, label = "Target Risk per Trade % (0.25–2.0)")
    PremiumTextField(value = dailyCapUsdt, onValueChange = { dailyCapUsdt = it }, label = "Absolute Daily Loss Cap (USDT, default 0.09)")
    PremiumTextField(value = minRr, onValueChange = { minRr = it }, label = "Min Net Reward/Risk (>=1.5)")
    PremiumTextField(value = cashReservePct, onValueChange = { cashReservePct = it }, label = "Cash Reserve Buffer % (0–30)")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text("Enforce Absolute Daily Loss Cap", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
      Switch(checked = absCapEnabled, onCheckedChange = { absCapEnabled = it })
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text("Auto-Reduce Unprotected Exposure", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
      Switch(checked = autoReduce, onCheckedChange = { autoReduce = it })
    }
    PremiumButton(
      text = if (isActionInFlight) "Saving..." else "Save Risk Policy",
      onClick = {
        onSave(
          CpUpdateConfigRequest(
            targetRiskPct = targetRiskPct.toDoubleOrNull()?.div(100.0),
            dailyLossAbsoluteCapUsdt = abs(dailyCapUsdt.toDoubleOrNull() ?: config.dailyLossAbsoluteCapUsdt),
            minNetRewardRisk = minRr.toDoubleOrNull(),
            cashReservePct = cashReservePct.toDoubleOrNull()?.div(100.0),
            absoluteDailyLossCapEnabled = absCapEnabled,
            autoReduceUnprotectedExposure = autoReduce
          )
        )
      },
      enabled = !isActionInFlight,
      accentColor = ElectricPurple,
      modifier = Modifier
        .fillMaxWidth()
        .testTag("cp_save_policy_button")
    )
  }
}
