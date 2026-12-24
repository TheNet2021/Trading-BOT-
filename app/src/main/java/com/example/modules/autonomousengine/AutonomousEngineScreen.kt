package com.example.modules.autonomousengine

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.formatCryptoPrice
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.SegmentedTabRow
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AutonomousEngineScreen(
  viewModel: AutonomousEngineViewModel,
  onOpenBinanceConnection: () -> Unit = {}
) {
  val ui by viewModel.uiState.collectAsStateWithLifecycle()
  val acc = ui.account
  val st = ui.state
  var selectedTab by remember { mutableStateOf("lifecycle") }
  var showEmergencyDialog by remember { mutableStateOf(false) }

  val modeColor = when (st.controlMode) {
    "RUNNING" -> ProfitEmerald
    "EMERGENCY_STOP" -> LossCrimson
    else -> WarningAmber
  }

  if (showEmergencyDialog) {
    AlertDialog(
      onDismissRequest = { showEmergencyDialog = false },
      containerColor = DarkNavySurface,
      title = { Text("Confirm EMERGENCY STOP", color = LossCrimson, fontWeight = FontWeight.Bold) },
      text = {
        Text(
          "This immediately sets EMERGENCY_STOP on the backend, cancels any pending BUY order, cancels open OCO/SL/TP orders, and closes any open Spot exposure with verified Binance fills.",
          color = TextSecondary
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showEmergencyDialog = false
            viewModel.emergencyStop()
          },
          modifier = Modifier.testTag("auto_confirm_emergency_stop")
        ) {
          Text("EXECUTE EMERGENCY STOP", color = LossCrimson, fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { showEmergencyDialog = false }) {
          Text("Cancel", color = TextPrimary)
        }
      }
    )
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // 1. Hero & Controls Card
    item {
      GlowHeroCard(borderColor = modeColor.copy(alpha = 0.65f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
              StatusPill(st.controlMode, modeColor)
              StatusPill("SPOT ONLY • BACKEND", CyanGlow)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "Autonomous AI Trading Engine",
              style = MaterialTheme.typography.titleLarge,
              color = TextPrimary,
              fontWeight = FontWeight.ExtraBold
            )
            Text(
              text = "Real Binance Mainnet Spot • Persistent state machine • Secrets kept strictly on backend",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
          }
          IconButton(
            onClick = { viewModel.refreshAll(silent = false) },
            modifier = Modifier.testTag("auto_refresh_btn")
          ) {
            if (ui.isLoading || ui.isActionInFlight) {
              CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = CyanGlow)
            } else {
              Icon(Icons.Default.Refresh, contentDescription = "Refresh engine state", tint = CyanGlow)
            }
          }
        }

        // Real Balance Row
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Available USDT (Real Spot)", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = if (acc.connected) "$${"%.2f".format(acc.availableUsdt)}" else "—",
              style = MaterialTheme.typography.headlineMedium,
              color = if (acc.connected) TextPrimary else TextMuted,
              fontWeight = FontWeight.ExtraBold
            )
          }
          PremiumOutlinedButton(
            text = "Keys",
            onClick = onOpenBinanceConnection,
            accentColor = WarningAmber,
            modifier = Modifier.testTag("auto_keys_btn")
          )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          AutoStatTile("Equity", if (acc.connected) "$${"%.2f".format(acc.totalEquityUsdt)}" else "—", CyanGlow, Modifier.weight(1f))
          AutoStatTile("Invested", if (acc.connected) "$${"%.2f".format(acc.investedUsdt)}" else "—", ElectricPurple, Modifier.weight(1f))
          AutoStatTile("Reserve ≥10%", if (acc.connected) "$${"%.2f".format(acc.reserveUsdt)}" else "—", ProfitEmerald, Modifier.weight(1f))
        }

        // START / STOP / EMERGENCY STOP controls
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PremiumButton(
            text = "START",
            onClick = { viewModel.startEngine() },
            enabled = !ui.isActionInFlight && st.controlMode != "RUNNING",
            accentColor = ProfitEmerald,
            leadingIcon = Icons.Default.PlayArrow,
            modifier = Modifier.weight(1f).testTag("auto_start_btn")
          )
          PremiumOutlinedButton(
            text = "STOP",
            onClick = { viewModel.stopEngine() },
            enabled = !ui.isActionInFlight && st.controlMode != "STOPPED",
            accentColor = WarningAmber,
            leadingIcon = Icons.Default.Stop,
            modifier = Modifier.weight(1f).testTag("auto_stop_btn")
          )
        }
        PremiumButton(
          text = "EMERGENCY STOP (Cancel & Close Safely)",
          onClick = { showEmergencyDialog = true },
          enabled = !ui.isActionInFlight,
          accentColor = LossCrimson,
          leadingIcon = Icons.Default.Dangerous,
          modifier = Modifier.fillMaxWidth().testTag("auto_emergency_stop_btn")
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PremiumOutlinedButton(
            text = "Run Cycle",
            onClick = { viewModel.tickNow() },
            enabled = !ui.isActionInFlight,
            accentColor = CyanGlow,
            leadingIcon = Icons.Default.Sync,
            modifier = Modifier.weight(1f).testTag("auto_tick_btn")
          )
          PremiumOutlinedButton(
            text = "Recover / Verify",
            onClick = { viewModel.recoverNow() },
            enabled = !ui.isActionInFlight,
            accentColor = ElectricPurple,
            leadingIcon = Icons.Default.Security,
            modifier = Modifier.weight(1f).testTag("auto_recover_btn")
          )
        }
      }
    }

    // 2. Lifecycle Pipeline Card
    item {
      TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 12.dp) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Autonomous Lifecycle", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
          StatusPill(st.lifecycleState, CyanGlow)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          AutonomousLifecycleOrder.STAGES.forEach { stage ->
            val active = stage == st.lifecycleState
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (active) CyanGlow.copy(alpha = 0.22f) else ObsidianSurface)
                .border(1.dp, if (active) CyanGlow else CardBorderNavy, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
              Text(
                text = AutonomousLifecycleOrder.shortLabel(stage),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium,
                color = if (active) TextPrimary else TextMuted
              )
            }
          }
        }
        Spacer(modifier = Modifier.height(6.dp))
        st.lastScan?.let { scan ->
          Text(
            text = "Last Scan (${scan.pairsScanned} pairs): ${scan.topCandidateSymbol ?: "—"} • ${scan.decisionReason}",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
        }
        val backoffRemainingSec = ((st.backoffUntilMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
        if (backoffRemainingSec > 0L) {
          Text(
            text = "Rate-limit/error backoff active: ${backoffRemainingSec}s remaining (attempts=${st.consecutiveFailures})",
            style = MaterialTheme.typography.labelSmall,
            color = WarningAmber
          )
        }
      }
    }

    // 3. Banner / Error cards
    ui.bannerMessage?.let { msg ->
      item {
        TerminalCard(containerColor = ObsidianSurface, borderColor = CyanGlow.copy(alpha = 0.55f), padding = 10.dp) {
          Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(msg, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
            IconButton(onClick = { viewModel.clearBanner() }) {
              Icon(Icons.Default.Close, contentDescription = "Dismiss message", tint = TextMuted, modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    }

    val alertText = acc.blockerReason ?: ui.errorMessage ?: st.lastError
    if (!alertText.isNullOrBlank()) {
      item {
        TerminalCard(containerColor = DarkNavySurface, borderColor = LossCrimson.copy(alpha = 0.65f), padding = 12.dp) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Warning, contentDescription = "Engine alert", tint = LossCrimson, modifier = Modifier.size(20.dp))
            Text(alertText, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
          }
        }
      }
    }

    // 4. Pending Order Card (Crash/Restart Idempotency Visibility)
    st.pendingOrder?.let { pending ->
      item {
        TerminalCard(containerColor = DarkNavySurface, borderColor = WarningAmber.copy(alpha = 0.7f), padding = 12.dp) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Pending ${pending.side} • ${pending.symbol}", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
            StatusPill(pending.status, WarningAmber)
          }
          MetricKeyValueRow("Execution ID", pending.executionId, CyanGlow)
          MetricKeyValueRow("Client Order ID", pending.clientOrderId, TextPrimary)
          MetricKeyValueRow("Filled / Requested", "${pending.executedQty} / ${pending.requestedQty}", TextSecondary)
          pending.lastError?.let {
            Text("Last error: $it", style = MaterialTheme.typography.labelSmall, color = LossCrimson)
          }
        }
      }
    }

    // 5. Active Open Position Card
    st.activePosition?.let { pos ->
      item {
        val pnlColor = if (pos.unrealizedPnlUsdt >= 0.0) ProfitEmerald else LossCrimson
        val pnlSign = if (pos.unrealizedPnlUsdt >= 0.0) "+" else ""
        TerminalCard(
          containerColor = DarkNavySurface,
          borderColor = if (pos.slVerified && pos.tpVerified) ProfitEmerald.copy(alpha = 0.7f) else LossCrimson.copy(alpha = 0.8f),
          padding = 14.dp
        ) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text("${pos.symbol} • ACTIVE SPOT", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.ExtraBold)
              Text("Exec ${pos.executionId} • Buy #${pos.buyOrderId}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
            Text("$pnlSign$${"%.4f".format(pos.unrealizedPnlUsdt)}", style = MaterialTheme.typography.titleMedium, color = pnlColor, fontWeight = FontWeight.ExtraBold)
          }
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusPill(if (pos.slVerified) "SL ✓ VERIFIED" else "SL UNVERIFIED", if (pos.slVerified) ProfitEmerald else LossCrimson)
            StatusPill(if (pos.tpVerified) "TP ✓ VERIFIED" else "TP UNVERIFIED", if (pos.tpVerified) ProfitEmerald else WarningAmber)
            if (pos.slVerified && pos.tpVerified) {
              Icon(Icons.Default.Verified, contentDescription = "Verified on Binance", tint = ProfitEmerald, modifier = Modifier.size(16.dp))
            }
          }
          pos.protectionError?.let {
            Text("Protection Alert: $it", style = MaterialTheme.typography.labelSmall, color = LossCrimson)
          }
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(ObsidianSurface)
              .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            MetricKeyValueRow("Entry / Last", "${formatCryptoPrice(pos.entryPrice)} / ${formatCryptoPrice(pos.lastPrice)}", TextPrimary)
            MetricKeyValueRow("Sellable Qty / Invested", "${pos.quantity} • $${"%.2f".format(pos.investedUsdt)}", TextPrimary)
            MetricKeyValueRow("SL / TP", "${formatCryptoPrice(pos.stopLoss)} / ${formatCryptoPrice(pos.takeProfit)}", CyanGlow)
            MetricKeyValueRow("OCO List ID", if (pos.ocoOrderListId > 0) "#${pos.ocoOrderListId}" else "Pending", TextSecondary)
          }
        }
      }
    }

    // 6. Stats Row
    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val sign = if (st.stats.totalNetPnlUsdt >= 0.0) "+" else ""
        AutoStatTile("Win Rate", "${"%.1f".format(st.stats.winRatePct)}%", CyanGlow, Modifier.weight(1f))
        AutoStatTile("Total Net", "$sign$${"%.4f".format(st.stats.totalNetPnlUsdt)}", if (st.stats.totalNetPnlUsdt >= 0) ProfitEmerald else LossCrimson, Modifier.weight(1f))
        AutoStatTile("Today", "${st.stats.todayEntriesCount}/${st.config.maxTradesPerDay}", WarningAmber, Modifier.weight(1f))
      }
    }

    // 7. Segmented Tabs
    item {
      SegmentedTabRow(
        options = listOf(
          "lifecycle" to "Lifecycle",
          "trades" to "Trades (${st.closedTrades.size})",
          "audit" to "Audit",
          "config" to "Config"
        ),
        selectedKey = selectedTab,
        onSelect = { selectedTab = it },
        modifier = Modifier.testTag("auto_tabs")
      )
    }

    when (selectedTab) {
      "lifecycle" -> {
        if (st.stateHistory.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No State Transitions Yet",
              subtitle = "Every lifecycle transition (IDLE → SCANNING → ANALYZING → RISK_CHECK → BUY_PENDING → POSITION_OPEN → PROTECTION_VERIFICATION → POSITION_MONITORING → EXIT_PENDING → CLOSED) persists on the backend.",
              icon = Icons.Default.Sync
            )
          }
        } else {
          items(st.stateHistory, key = { it.id }) { t ->
            TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 12.dp) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                StatusPill("${t.from} → ${t.to}", CyanGlow)
                Text(formatAutoTime(t.timestampMs), style = MaterialTheme.typography.labelSmall, color = TextMuted)
              }
              Text(t.reason, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              if (!t.symbol.isNullOrBlank() || !t.executionId.isNullOrBlank()) {
                Text(
                  listOfNotNull(t.symbol, t.executionId?.let { "exec:$it" }).joinToString(" • "),
                  style = MaterialTheme.typography.labelSmall,
                  color = TextMuted
                )
              }
            }
          }
        }
      }

      "trades" -> {
        if (st.closedTrades.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Completed Trades",
              subtitle = "Verified Spot executions reconciled against Binance order and myTrades records appear here.",
              icon = Icons.Default.History
            )
          }
        } else {
          items(st.closedTrades, key = { it.executionId + it.closedAtMs }) { tr ->
            val color = when (tr.result) {
              "WIN" -> ProfitEmerald
              "LOSS" -> LossCrimson
              else -> TextSecondary
            }
            val sign = if (tr.netRealizedPnlUsdt >= 0) "+" else ""
            TerminalCard(containerColor = DarkNavySurface, borderColor = color.copy(alpha = 0.5f), padding = 12.dp) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                  StatusPill(tr.result, color)
                  Text(tr.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                }
                Text("$sign$${"%.4f".format(tr.netRealizedPnlUsdt)}", style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.ExtraBold)
              }
              MetricKeyValueRow("Entry → Exit", "${formatCryptoPrice(tr.entryPrice)} → ${formatCryptoPrice(tr.exitPrice)}", TextPrimary)
              MetricKeyValueRow("Qty / Fees", "${tr.quantity} • -$${"%.4f".format(tr.tradingFeesUsdt)} (${tr.feeSource})", TextSecondary)
              MetricKeyValueRow("Exit Reason", tr.exitReason, CyanGlow)
              MetricKeyValueRow("Order IDs", "B#${tr.buyOrderId} / S#${tr.sellOrderId}", TextMuted)
            }
          }
        }
      }

      "audit" -> {
        if (st.auditLog.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "Audit Log Empty",
              subtitle = "All order submissions, fill verifications, OCO protection checks, STOP/EMERGENCY STOP events, and rate-limit backoffs are recorded here.",
              icon = Icons.Default.Security
            )
          }
        } else {
          items(st.auditLog, key = { it.id }) { a ->
            val bad = a.status in setOf("ERROR", "BACKOFF", "UNPROTECTED", "REJECTED")
            TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 12.dp) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                  StatusPill(a.status, if (bad) LossCrimson else CyanGlow)
                  Text(a.symbol, style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                }
                Text(formatAutoTime(a.timestampMs), style = MaterialTheme.typography.labelSmall, color = TextMuted)
              }
              Text("${a.action} • ${a.detail}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
          }
        }
      }

      "config" -> {
        item {
          AutonomousConfigCard(
            config = st.config,
            enabled = !ui.isActionInFlight,
            onSave = { viewModel.updateConfig(it) }
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

@Composable
private fun AutonomousConfigCard(
  config: AutonomousSpotConfigDto,
  enabled: Boolean,
  onSave: (UpdateAutonomousConfigRequest) -> Unit
) {
  var alloc by remember(config.maxAllocationPct) { mutableStateOf("%.0f".format(config.maxAllocationPct * 100.0)) }
  var risk by remember(config.riskPerTradePct) { mutableStateOf("%.1f".format(config.riskPerTradePct * 100.0)) }
  var maxLoss by remember(config.dailyMaxLossUsdt) { mutableStateOf("%.2f".format(config.dailyMaxLossUsdt)) }
  var maxTrades by remember(config.maxTradesPerDay) { mutableStateOf(config.maxTradesPerDay.toString()) }
  var minRr by remember(config.minNetRewardRisk) { mutableStateOf("%.1f".format(config.minNetRewardRisk)) }
  var maxSpread by remember(config.maxSpreadPct) { mutableStateOf("%.2f".format(config.maxSpreadPct)) }
  var cooldown by remember(config.cooldownSeconds) { mutableStateOf(config.cooldownSeconds.toString()) }
  var allowlist by remember(config.symbolAllowlist) { mutableStateOf(config.symbolAllowlist.joinToString(",")) }

  TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Tune, contentDescription = "Backend engine configuration", tint = CyanGlow, modifier = Modifier.size(20.dp))
      Text("Backend Engine Risk Config", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
    Text(
      "Hard-clamped server-side: Spot only, max 1 global position, allocation ≤90%, risk ≤2%, min NET R:R ≥1.5:1.",
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Max Alloc % (≤90)", alloc, { alloc = it }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Risk % (≤2)", risk, { risk = it }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Daily Max Loss $", maxLoss, { maxLoss = it }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Max Trades/Day", maxTrades, { maxTrades = it }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Min NET R:R (≥1.5)", minRr, { minRr = it }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Max Spread %", maxSpread, { maxSpread = it }, Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    PremiumTextField("Cooldown (seconds)", cooldown, { cooldown = it }, Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    PremiumTextField("Symbol Allowlist (comma-sep, optional)", allowlist, { allowlist = it }, Modifier.fillMaxWidth())

    PremiumButton(
      text = "Save Config to Backend",
      enabled = enabled,
      accentColor = CyanGlow,
      onClick = {
        onSave(
          UpdateAutonomousConfigRequest(
            maxAllocationPct = alloc.toDoubleOrNull()?.div(100.0),
            riskPerTradePct = risk.toDoubleOrNull()?.div(100.0),
            dailyMaxLossUsdt = maxLoss.toDoubleOrNull(),
            maxTradesPerDay = maxTrades.toIntOrNull(),
            minNetRewardRisk = minRr.toDoubleOrNull(),
            maxSpreadPct = maxSpread.toDoubleOrNull(),
            cooldownSeconds = cooldown.toIntOrNull(),
            symbolAllowlist = allowlist.split(",").map { it.trim().uppercase() }.filter { it.isNotBlank() }
          )
        )
      },
      modifier = Modifier.fillMaxWidth().testTag("auto_save_config_btn")
    )
  }
}

@Composable
private fun AutoStatTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(10.dp))
      .padding(horizontal = 8.dp, vertical = 8.dp)
  ) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(value, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}

private fun formatAutoTime(tsMs: Long): String {
  if (tsMs <= 0L) return "—"
  return SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(tsMs))
}
