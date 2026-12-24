package com.example.modules.microgrowth

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MicroGrowthScreen(
  viewModel: MicroGrowthViewModel,
  onOpenTradingCenter: () -> Unit = {},
  onOpenBinanceConnection: () -> Unit = {}
) {
  val ui by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedTab by remember { mutableStateOf("scanner") }
  val acc = ui.account
  val st = ui.state
  val cfg = st.config
  val stats = st.stats
  val isReady = acc.connected && acc.isMainnet && acc.spotEnabled && acc.withdrawalsDisabled && acc.blockerReason == null
  val eligibleCount = remember(ui.candidates) { ui.candidates.count { it.eligible } }
  val anyMinNotionalBlock = remember(ui.candidates, acc.connected, isReady) {
    isReady && ui.candidates.isNotEmpty() && eligibleCount == 0 &&
      ui.candidates.any { it.skipReason?.contains("MIN_NOTIONAL", true) == true }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // 1. Account Hero Card
    item {
      GlowHeroCard(
        borderColor = if (isReady) ProfitEmerald.copy(alpha = 0.65f) else WarningAmber.copy(alpha = 0.65f)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
              StatusPill("SPOT ONLY", CyanGlow)
              StatusPill(
                text = if (acc.viaDirectBypass) "DIRECT MAINNET" else "BINANCE MAINNET",
                color = if (isReady) (if (acc.viaDirectBypass) CyanGlow else ProfitEmerald) else WarningAmber
              )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "AI Micro Capital Growth",
              style = MaterialTheme.typography.titleLarge,
              color = TextPrimary,
              fontWeight = FontWeight.ExtraBold
            )
            Text(
              text = "Real Binance Spot • Target $0.10–$0.20/day (not guaranteed) • Zero leverage or simulation",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
          }
          IconButton(
            onClick = { viewModel.refreshAllNow() },
            modifier = Modifier.testTag("micro_refresh_btn")
          ) {
            if (ui.isLoadingAccount || ui.isScanning) {
              CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = CyanGlow)
            } else {
              Icon(Icons.Default.Refresh, contentDescription = "Sync balance and scan Spot pairs", tint = CyanGlow)
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = "Available USDT (Spot)",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = if (acc.connected) "$${"%.2f".format(acc.availableUsdt)}" else "—",
              style = MaterialTheme.typography.headlineMedium,
              color = if (acc.connected) TextPrimary else TextMuted,
              fontWeight = FontWeight.ExtraBold,
              maxLines = 1
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PremiumOutlinedButton(
              text = "Keys",
              onClick = onOpenBinanceConnection,
              accentColor = WarningAmber,
              modifier = Modifier.testTag("micro_keys_btn")
            )
            PremiumOutlinedButton(
              text = "Hub",
              onClick = onOpenTradingCenter,
              accentColor = ElectricPurple,
              modifier = Modifier.testTag("micro_hub_btn")
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          MiniStatTile("Total Equity", if (acc.connected) "$${"%.2f".format(acc.totalEquityUsdt)}" else "—", CyanGlow, Modifier.weight(1f))
          MiniStatTile("Invested", if (acc.connected) "$${"%.2f".format(acc.investedUsdt)}" else "—", ElectricPurple, Modifier.weight(1f))
          MiniStatTile("Reserve ≥10%", if (acc.connected) "$${"%.2f".format(acc.reserveUsdt)}" else "—", ProfitEmerald, Modifier.weight(1f))
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ObsidianSurface)
            .border(1.dp, CardBorderNavy, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = "Auto-Trade (Spot OCO)",
              style = MaterialTheme.typography.labelMedium,
              color = TextPrimary,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = if (cfg.autoTradeEnabled) "ON • Only enters when all filters pass" else "OFF (default) • Manual Spot execution",
              style = MaterialTheme.typography.labelSmall,
              color = if (cfg.autoTradeEnabled) ProfitEmerald else TextMuted
            )
          }
          Switch(
            checked = cfg.autoTradeEnabled,
            onCheckedChange = { viewModel.toggleAutoTrade(it) },
            modifier = Modifier.testTag("micro_auto_trade_switch")
          )
        }
      }
    }

    // 2. Banner message (orders, skips, toggles)
    ui.bannerMessage?.let { msg ->
      item {
        TerminalCard(
          containerColor = ObsidianSurface,
          borderColor = CyanGlow.copy(alpha = 0.55f),
          padding = 10.dp
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(msg, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
            IconButton(onClick = { viewModel.clearBanner() }, modifier = Modifier.testTag("micro_dismiss_banner")) {
              Icon(Icons.Default.Close, contentDescription = "Dismiss message", tint = TextMuted, modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    }

    // 3. Account blocker or honest MIN_NOTIONAL notice
    if (!isReady || acc.blockerReason != null) {
      item {
        val blockerText = acc.blockerReason ?: ui.accountError ?: "Connect a Binance MAINNET Spot trading-only API key (withdrawals disabled)."
        TerminalCard(
          containerColor = DarkNavySurface,
          borderColor = LossCrimson.copy(alpha = 0.65f),
          padding = 14.dp
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Warning, contentDescription = "Connection blocker", tint = LossCrimson, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(blockerText, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
              PremiumOutlinedButton(
                text = "Open Binance Connection",
                onClick = onOpenBinanceConnection,
                accentColor = WarningAmber,
                modifier = Modifier.fillMaxWidth().testTag("micro_blocker_open_binance")
              )
            }
          }
        }
      }
    } else if (anyMinNotionalBlock) {
      item {
        TerminalCard(
          containerColor = DarkNavySurface,
          borderColor = WarningAmber.copy(alpha = 0.6f),
          padding = 12.dp
        ) {
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.Shield, contentDescription = "Minimum notional protection", tint = WarningAmber, modifier = Modifier.size(20.dp))
            Text(
              text = "Capital Protection Active: Your 90% max allocation ($${"%.2f".format(acc.maxAllocationUsdt)}) or 2% risk limit falls below Binance Spot MIN_NOTIONAL on scanned pairs. Orders are honestly skipped — never faked or forced.",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary
            )
          }
        }
      }
    }

    // 4. Daily Target Progress & Realized Stats
    item {
      TerminalCard(
        containerColor = DarkNavySurface,
        borderColor = CardBorderNavy,
        padding = 14.dp
      ) {
        val targetMin = cfg.dailyProfitTargetMinUsdt.coerceAtLeast(0.05)
        val progress = (stats.todayRealizedNetPnlUsdt / targetMin).toFloat().coerceIn(0f, 1f)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Daily Progress (Target $${"%.2f".format(cfg.dailyProfitTargetMinUsdt)}–$${"%.2f".format(cfg.dailyProfitTargetMaxUsdt)})",
              style = MaterialTheme.typography.titleSmall,
              color = TextPrimary,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = "Target is NOT guaranteed. Auto-stops at +$${"%.2f".format(cfg.dailyProfitTargetMinUsdt)} or -$${"%.2f".format(cfg.dailyMaxLossUsdt)}.",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted
            )
          }
          StatusPill(
            text = "${stats.todayEntriesCount}/${cfg.maxEntriesPerDay} TODAY",
            color = if (stats.todayEntriesCount >= cfg.maxEntriesPerDay) WarningAmber else CyanGlow
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        LinearProgressIndicator(
          progress = { progress },
          modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp)),
          color = when {
            stats.dailyLossLimitReached -> LossCrimson
            stats.dailyTargetReached -> ProfitEmerald
            else -> CyanGlow
          },
          trackColor = ObsidianSurface
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          val todaySign = if (stats.todayRealizedNetPnlUsdt >= 0.0) "+" else ""
          MiniStatTile(
            "Today Net PnL",
            "$todaySign$${"%.4f".format(stats.todayRealizedNetPnlUsdt)}",
            if (stats.todayRealizedNetPnlUsdt >= 0.0) ProfitEmerald else LossCrimson,
            Modifier.weight(1f)
          )
          MiniStatTile(
            "Loss Guard",
            "-$${"%.2f".format(abs(cfg.dailyMaxLossUsdt))}",
            LossCrimson,
            Modifier.weight(1f)
          )
          MiniStatTile(
            "Win Rate",
            "${"%.1f".format(stats.winRatePct)}%",
            CyanGlow,
            Modifier.weight(1f)
          )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          val cumSign = if (stats.totalCumulativeProfitUsdt >= 0.0) "+" else ""
          MiniStatTile(
            "Total Profit",
            "$cumSign$${"%.4f".format(stats.totalCumulativeProfitUsdt)}",
            if (stats.totalCumulativeProfitUsdt >= 0.0) ProfitEmerald else LossCrimson,
            Modifier.weight(1f)
          )
          MiniStatTile(
            "Total Fees",
            "$${"%.4f".format(stats.totalFeesUsdt)}",
            WarningAmber,
            Modifier.weight(1f)
          )
          MiniStatTile(
            "Open Pos",
            "${if (st.activePosition != null) 1 else 0}/1",
            if (st.activePosition != null) ProfitEmerald else TextMuted,
            Modifier.weight(1f)
          )
        }
        stats.tradingHaltedReason?.let { halted ->
          Spacer(modifier = Modifier.height(6.dp))
          StatusPill(halted, if (stats.dailyLossLimitReached) LossCrimson else ProfitEmerald)
        }
      }
    }

    // 5. Active Open Spot Position Card
    st.activePosition?.let { pos ->
      item {
        ActiveMicroPositionCard(
          pos = pos,
          isClosing = ui.isClosingPosition,
          onClose = { viewModel.closeActivePosition("Manual Close") }
        )
      }
    }

    // 6. Segmented Tabs
    item {
      SegmentedTabRow(
        options = listOf(
          "scanner" to "Scanner (${ui.candidates.size})",
          "history" to "History (${st.closedTrades.size})",
          "audit" to "Audit",
          "rules" to "Rules"
        ),
        selectedKey = selectedTab,
        onSelect = { selectedTab = it },
        modifier = Modifier.testTag("micro_tabs")
      )
    }

    when (selectedTab) {
      "scanner" -> {
        if (ui.scannerError != null && ui.candidates.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "Spot Scanner Unavailable",
              subtitle = ui.scannerError ?: "Unable to fetch live Binance Spot pairs.",
              actionLabel = "Retry Scan",
              onAction = { viewModel.scanNow(false) },
              icon = Icons.Default.Warning
            )
          }
        } else if (ui.candidates.isEmpty()) {
          item {
            EmptyStatePanel(
              title = if (ui.isScanning) "Scanning Binance Spot Pairs..." else "No Pairs Scanned Yet",
              subtitle = "Ranks top liquid USDT Spot pairs using 1H trend + 15M EMA 9/21, RSI 14, MACD, ATR 14, Volume, S/R, fees, spread & slippage.",
              actionLabel = if (ui.isScanning) null else "Scan Now",
              onAction = { viewModel.scanNow(false) },
              icon = Icons.Default.Radar
            )
          }
        } else {
          items(ui.candidates, key = { it.symbol }) { cand ->
            MicroCandidateCard(
              cand = cand,
              isExecuting = ui.isExecutingOrder,
              canExecute = isReady && st.activePosition == null && cand.eligible,
              onBuy = { viewModel.executeCandidate(cand, "Manual Spot Entry") }
            )
          }
        }
      }

      "history" -> {
        if (st.closedTrades.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Completed Spot Trades",
              subtitle = "Every verified Binance Spot trade with exact commissions, entry/exit prices, and net realized PnL appears here.",
              icon = Icons.Default.History
            )
          }
        } else {
          items(st.closedTrades, key = { it.id }) { trade ->
            MicroClosedTradeCard(trade)
          }
        }
      }

      "audit" -> {
        if (st.auditLog.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "Audit Log Empty",
              subtitle = "All order submissions, OCO protection verifications, fills, closes, and API errors are recorded here.",
              icon = Icons.Default.Security
            )
          }
        } else {
          items(st.auditLog, key = { it.id }) { entry ->
            TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 12.dp) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                  StatusPill(entry.status, if (entry.status.contains("FAIL") || entry.status.contains("ALERT")) LossCrimson else CyanGlow)
                  Text(entry.symbol.ifBlank { "SYSTEM" }, style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                }
                Text(formatTime(entry.timestampMs), style = MaterialTheme.typography.labelSmall, color = TextMuted)
              }
              Text("${entry.action} • ${entry.detail}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              entry.orderId?.let {
                Text("Order #$it", style = MaterialTheme.typography.labelSmall, color = TextMuted)
              }
            }
          }
        }
      }

      "rules" -> {
        item {
          MicroRulesCard(
            config = cfg,
            onSave = { allocPct, targetRiskPct, maxRiskPct, maxDailyLoss, targetMin, targetMax, minRr, notifEnabled ->
              viewModel.updateSettings(
                maxAllocationPct = allocPct,
                targetRiskPct = targetRiskPct,
                maxRiskPct = maxRiskPct,
                dailyMaxLossUsdt = maxDailyLoss,
                dailyProfitTargetMinUsdt = targetMin,
                dailyProfitTargetMaxUsdt = targetMax,
                minNetRewardRisk = minRr,
                notificationsEnabled = notifEnabled
              )
            }
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

@Composable
private fun ActiveMicroPositionCard(
  pos: MicroGrowthPositionDto,
  isClosing: Boolean,
  onClose: () -> Unit
) {
  val pnlColor = if (pos.unrealizedPnlUsdt >= 0.0) ProfitEmerald else LossCrimson
  val pnlSign = if (pos.unrealizedPnlUsdt >= 0.0) "+" else ""
  val borderColor = when {
    pos.slVerified && pos.tpVerified -> ProfitEmerald.copy(alpha = 0.7f)
    pos.slVerified -> WarningAmber.copy(alpha = 0.7f)
    else -> LossCrimson.copy(alpha = 0.85f)
  }

  TerminalCard(containerColor = DarkNavySurface, borderColor = borderColor, padding = 14.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text("${pos.symbol} • OPEN SPOT", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.ExtraBold)
        Text("Buy #${pos.buyOrderId} • OCO ${if (pos.ocoOrderListId > 0) "#${pos.ocoOrderListId}" else "Pending"}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
      }
      Text(
        text = "$pnlSign$${"%.4f".format(pos.unrealizedPnlUsdt)}",
        style = MaterialTheme.typography.titleMedium,
        color = pnlColor,
        fontWeight = FontWeight.ExtraBold
      )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
      StatusPill(
        text = if (pos.slVerified) "SL ✓ VERIFIED" else "SL UNVERIFIED",
        color = if (pos.slVerified) ProfitEmerald else LossCrimson
      )
      StatusPill(
        text = if (pos.tpVerified) "TP ✓ VERIFIED" else "TP UNVERIFIED",
        color = if (pos.tpVerified) ProfitEmerald else WarningAmber
      )
      if (pos.slVerified && pos.tpVerified) {
        Icon(Icons.Default.Verified, contentDescription = "Protection verified on Binance", tint = ProfitEmerald, modifier = Modifier.size(16.dp))
      }
    }

    pos.protectionError?.let { err ->
      Text("Protection Alert: $err", style = MaterialTheme.typography.labelSmall, color = LossCrimson)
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
      MetricKeyValueRow("Qty / Invested", "${pos.quantity} • $${"%.2f".format(pos.investedUsdt)}", TextPrimary)
      MetricKeyValueRow("SL / TP", "${formatCryptoPrice(pos.stopLoss)} / ${formatCryptoPrice(pos.takeProfit)}", CyanGlow)
      MetricKeyValueRow("Exp Net / R:R", "+$${"%.4f".format(pos.expectedNetProfitUsdt)} • ${"%.2f".format(pos.netRewardRisk)}:1", ProfitEmerald)
    }

    PremiumOutlinedButton(
      text = if (isClosing) "Closing Spot Position..." else "Close Spot Position",
      onClick = onClose,
      enabled = !isClosing,
      isLoading = isClosing,
      accentColor = LossCrimson,
      modifier = Modifier.fillMaxWidth().testTag("micro_close_position_btn")
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MicroCandidateCard(
  cand: MicroGrowthCandidate,
  isExecuting: Boolean,
  canExecute: Boolean,
  onBuy: () -> Unit
) {
  val accent = if (cand.eligible) ProfitEmerald else CardBorderNavy
  TerminalCard(containerColor = DarkNavySurface, borderColor = accent, padding = 14.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(cand.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
          StatusPill(if (cand.eligible) "ELIGIBLE" else "SKIPPED", if (cand.eligible) ProfitEmerald else WarningAmber)
          StatusPill(if (cand.trend1hBullish) "1H BULL" else "1H FLAT/BEAR", if (cand.trend1hBullish) CyanGlow else TextMuted)
        }
        Text(
          "Ask ${formatCryptoPrice(cand.askPrice)} • Spread ${"%.3f".format(cand.spreadPct)}% • 24h Vol $${"%.1f".format(cand.quoteVolume24h / 1_000_000.0)}M",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
      }
      Text(
        text = "${"%.0f".format(cand.rankScore)} pt",
        style = MaterialTheme.typography.labelLarge,
        color = CyanGlow,
        fontWeight = FontWeight.Bold
      )
    }

    if (cand.confirmations.isNotEmpty()) {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cand.confirmations.forEach { tag -> StatusPill(tag, CyanGlow) }
      }
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ObsidianSurface)
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
      MetricKeyValueRow("15M RSI / MACD / Vol", "${"%.1f".format(cand.rsi14_15m)} • ${"%.5f".format(cand.macdHistogram15m)} • ${"%.2f".format(cand.volumeRatio15m)}x", TextPrimary)
      MetricKeyValueRow("SL / TP", "${formatCryptoPrice(cand.stopLoss)} / ${formatCryptoPrice(cand.takeProfit)}", CyanGlow)
      MetricKeyValueRow("Qty / Min Notional", "${cand.quantity} • Min $${"%.2f".format(cand.minNotionalUsdt)}", TextSecondary)
      MetricKeyValueRow("Gross / Fees (In+Out)", "+$${"%.4f".format(cand.expectedGrossProfitUsdt)} / -$${"%.4f".format(cand.entryFeeUsdt + cand.exitFeeUsdt)}", TextSecondary)
      MetricKeyValueRow("Spread + Slippage", "-$${"%.4f".format(cand.spreadCostUsdt + cand.slippageCostUsdt)}", WarningAmber)
      MetricKeyValueRow(
        "Exp NET Profit / R:R",
        "${if (cand.expectedNetProfitUsdt >= 0) "+" else ""}$${"%.4f".format(cand.expectedNetProfitUsdt)} • ${"%.2f".format(cand.netRewardRisk)}:1",
        if (cand.expectedNetProfitUsdt > 0.0 && cand.netRewardRisk >= 1.5) ProfitEmerald else LossCrimson
      )
    }

    cand.skipReason?.let { reason ->
      Text(
        text = "Skip reason: $reason",
        style = MaterialTheme.typography.labelSmall,
        color = WarningAmber
      )
    }

    if (cand.eligible) {
      PremiumButton(
        text = if (isExecuting) "Submitting Spot BUY..." else "Buy Spot (${cand.symbol})",
        onClick = onBuy,
        enabled = canExecute && !isExecuting,
        isLoading = isExecuting,
        accentColor = ProfitEmerald,
        modifier = Modifier.fillMaxWidth().testTag("micro_buy_${cand.symbol}")
      )
    }
  }
}

@Composable
private fun MicroClosedTradeCard(trade: MicroGrowthClosedTradeDto) {
  val sign = if (trade.netRealizedPnlUsdt >= 0.0) "+" else ""
  val color = when (trade.result) {
    "WIN" -> ProfitEmerald
    "LOSS" -> LossCrimson
    else -> TextSecondary
  }
  TerminalCard(containerColor = DarkNavySurface, borderColor = color.copy(alpha = 0.5f), padding = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusPill(trade.result, color)
        Text(trade.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
        StatusPill(trade.feeSource, TextMuted)
      }
      Text(
        text = "$sign$${"%.4f".format(trade.netRealizedPnlUsdt)} ($sign${"%.2f".format(trade.pnlPct)}%)",
        style = MaterialTheme.typography.titleSmall,
        color = color,
        fontWeight = FontWeight.ExtraBold
      )
    }
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ObsidianSurface)
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
      MetricKeyValueRow("Entry → Exit", "${formatCryptoPrice(trade.entryPrice)} → ${formatCryptoPrice(trade.exitPrice)}", TextPrimary)
      MetricKeyValueRow("Qty / Invested", "${trade.quantity} • $${"%.2f".format(trade.investedUsdt)}", TextSecondary)
      MetricKeyValueRow("Gross / Fees", "${if (trade.grossPnlUsdt >= 0) "+" else ""}$${"%.4f".format(trade.grossPnlUsdt)} / -$${"%.4f".format(trade.tradingFeesUsdt)}", TextSecondary)
      MetricKeyValueRow("Closed / Duration", "${formatTime(trade.closedAtMs)} • ${formatDuration(trade.durationMs)}", TextMuted)
      MetricKeyValueRow("Exit Reason", trade.exitReason, CyanGlow)
      MetricKeyValueRow("IDs (Buy/Sell)", "#${trade.buyOrderId} / #${trade.sellOrderId}", TextMuted)
    }
  }
}

@Composable
private fun MicroRulesCard(
  config: MicroGrowthConfigDto,
  onSave: (Double?, Double?, Double?, Double?, Double?, Double?, Double?, Boolean) -> Unit
) {
  var maxAllocText by remember(config.maxAllocationPct) { mutableStateOf("%.0f".format(config.maxAllocationPct * 100.0)) }
  var targetRiskText by remember(config.targetRiskPct) { mutableStateOf("%.1f".format(config.targetRiskPct * 100.0)) }
  var maxRiskText by remember(config.maxRiskPct) { mutableStateOf("%.1f".format(config.maxRiskPct * 100.0)) }
  var maxDailyLossText by remember(config.dailyMaxLossUsdt) { mutableStateOf("%.2f".format(config.dailyMaxLossUsdt)) }
  var targetMinText by remember(config.dailyProfitTargetMinUsdt) { mutableStateOf("%.2f".format(config.dailyProfitTargetMinUsdt)) }
  var targetMaxText by remember(config.dailyProfitTargetMaxUsdt) { mutableStateOf("%.2f".format(config.dailyProfitTargetMaxUsdt)) }
  var minRrText by remember(config.minNetRewardRisk) { mutableStateOf("%.1f".format(config.minNetRewardRisk)) }
  var notifEnabled by remember(config.notificationsEnabled) { mutableStateOf(config.notificationsEnabled) }

  TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Tune, contentDescription = "Rules and limits", tint = CyanGlow, modifier = Modifier.size(20.dp))
      Text("Hard-Capped Spot Risk Rules", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
    Text(
      text = "Locked safety limits: Spot only (no leverage/borrowing), max 1 open position, max 2 entries/day, max 90% allocation (≥10% reserve), max 2% risk/trade, max $0.09 daily loss, min 1.5:1 NET R:R.",
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted
    )

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(
        label = "Max Alloc % (≤90)",
        value = maxAllocText,
        onValueChange = { maxAllocText = it },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.weight(1f)
      )
      PremiumTextField(
        label = "Min NET R:R (≥1.5)",
        value = minRrText,
        onValueChange = { minRrText = it },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.weight(1f)
      )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(
        label = "Target Risk %",
        value = targetRiskText,
        onValueChange = { targetRiskText = it },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.weight(1f)
      )
      PremiumTextField(
        label = "Max Risk % (≤2)",
        value = maxRiskText,
        onValueChange = { maxRiskText = it },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.weight(1f)
      )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(
        label = "Daily Max Loss $ (≤0.09)",
        value = maxDailyLossText,
        onValueChange = { maxDailyLossText = it },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.weight(1f)
      )
      PremiumTextField(
        label = "Target Min $",
        value = targetMinText,
        onValueChange = { targetMinText = it },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.weight(1f)
      )
    }
    PremiumTextField(
      label = "Target Max $ (not guaranteed)",
      value = targetMaxText,
      onValueChange = { targetMaxText = it },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
      modifier = Modifier.fillMaxWidth()
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text("Instant Android Notifications", style = MaterialTheme.typography.bodySmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
        Text("Alerts for detections, fills, OCO SL/TP, targets, loss stops & errors", style = MaterialTheme.typography.labelSmall, color = TextMuted)
      }
      Switch(checked = notifEnabled, onCheckedChange = { notifEnabled = it }, modifier = Modifier.testTag("micro_notif_switch"))
    }

    PremiumButton(
      text = "Save Rules (Clamped to Hard Caps)",
      onClick = {
        onSave(
          maxAllocText.toDoubleOrNull()?.div(100.0),
          targetRiskText.toDoubleOrNull()?.div(100.0),
          maxRiskText.toDoubleOrNull()?.div(100.0),
          maxDailyLossText.toDoubleOrNull(),
          targetMinText.toDoubleOrNull(),
          targetMaxText.toDoubleOrNull(),
          minRrText.toDoubleOrNull(),
          notifEnabled
        )
      },
      accentColor = CyanGlow,
      modifier = Modifier.fillMaxWidth().testTag("micro_save_rules_btn")
    )
  }
}

@Composable
private fun MiniStatTile(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(10.dp))
      .padding(horizontal = 8.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp)
  ) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(value, style = MaterialTheme.typography.labelLarge, color = valueColor, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}

private fun formatTime(tsMs: Long): String {
  if (tsMs <= 0L) return "—"
  val sdf = SimpleDateFormat("MM-dd HH:mm", Locale.US)
  return sdf.format(Date(tsMs))
}

private fun formatDuration(ms: Long): String {
  val totalSec = (ms / 1000L).coerceAtLeast(0L)
  val h = totalSec / 3600L
  val m = (totalSec % 3600L) / 60L
  val s = totalSec % 60L
  return if (h > 0L) "${h}h ${m}m" else if (m > 0L) "${m}m ${s}s" else "${s}s"
}
