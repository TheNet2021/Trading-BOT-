package com.example.ui.screens.strategies

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AiDecisionLog
import com.example.data.model.TradeRecord
import com.example.domain.AppStrings
import com.example.domain.SelfDiagnosisUiModel
import com.example.domain.formatCryptoPrice
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.SelfDiagnosisCard
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun TradingHistoryScreen(
  trades: List<TradeRecord>,
  strings: AppStrings
) {
  var modeFilter by remember { mutableStateOf("ALL") }
  var symbolQuery by remember { mutableStateOf("") }
  val filtered = remember(trades, modeFilter, symbolQuery) {
    trades.filter { t ->
      (modeFilter == "ALL" || t.mode == modeFilter) &&
        (symbolQuery.isBlank() || t.symbol.contains(symbolQuery.trim(), ignoreCase = true))
    }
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
      Text(strings.screenTradingHistory, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
    }

    item {
      TerminalCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Total Fills", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text("${filtered.size}", style = MaterialTheme.typography.titleMedium, color = ElectricBlue)
          }
          Column(modifier = Modifier.weight(1f)) {
            Text("Win Rate", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text("${"%.0f".format(winRate)}%", style = MaterialTheme.typography.titleMedium, color = if (winRate >= 50) ProfitEmerald else WarningAmber)
          }
          Column(modifier = Modifier.weight(1f)) {
            Text("Net PnL (Fees $${"%.2f".format(totalFees)})", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = "${if (netPnl >= 0) "+" else ""}${"%.2f".format(netPnl)} USDT",
              style = MaterialTheme.typography.titleMedium,
              color = if (netPnl >= 0) ProfitEmerald else LossCrimson
            )
          }
        }
        OutlinedTextField(
          value = symbolQuery,
          onValueChange = { symbolQuery = it },
          label = { Text("Filter by Futures pair (e.g. BTCUSDT)") },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("history_symbol_filter")
        )
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("ALL", "PAPER", "TESTNET", "LIVE").forEach { m ->
            FilterChip(selected = modeFilter == m, onClick = { modeFilter = m }, label = { Text(m) })
          }
        }
      }
    }

    if (filtered.isEmpty()) {
      item {
        EmptyStatePanel(title = "No matching trades", subtitle = strings.noDataYet)
      }
    } else {
      items(filtered, key = { it.id }) { trade ->
        TerminalCard {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
              Text("${trade.side} ${trade.symbol}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = TextPrimary)
              Text("${trade.mode} • ${trade.orderType} • #${trade.binanceOrderId.takeLast(10)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
            StatusPill(text = trade.status, color = if (trade.side == "BUY") ElectricBlue else ProfitEmerald)
          }
          MetricKeyValueRow("Quantity @ Price", "${"%.5f".format(trade.quantity)} @ ${formatCryptoPrice(trade.price)}", TextSecondary)
          MetricKeyValueRow(
            "Fee / Realized PnL",
            "$${"%.3f".format(trade.feeUsdt)}  |  ${if (trade.realizedPnlUsdt >= 0) "+" else ""}${"%.2f".format(trade.realizedPnlUsdt)} USDT",
            if (trade.realizedPnlUsdt >= 0) ProfitEmerald else LossCrimson
          )
        }
      }
    }
  }
}

@Composable
fun AiDecisionLogsScreen(
  decisions: List<AiDecisionLog>,
  strings: AppStrings,
  selfDiagnosis: SelfDiagnosisUiModel? = null,
  onFixDiagnosis: ((SelfDiagnosisUiModel) -> Unit)? = null
) {
  var statusFilter by remember { mutableStateOf("ALL") }
  val filtered = remember(decisions, statusFilter) {
    decisions.filter { d ->
      when (statusFilter) {
        "APPROVED" -> d.riskApproved
        "NO_TRADE" -> d.action == "NO_TRADE" || d.action == "HOLD"
        "BLOCKED" -> !d.riskApproved && d.action != "NO_TRADE" && d.action != "HOLD"
        else -> true
      }
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    item {
      Column {
        Text(strings.screenAiDecisionLogs, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
        Text("Persistent Firestore AI decisions, NO_TRADE audits, and deterministic guardrails.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
      }
      Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("ALL", "APPROVED", "NO_TRADE", "BLOCKED").forEach { f ->
          FilterChip(selected = statusFilter == f, onClick = { statusFilter = f }, label = { Text(f) })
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

    if (filtered.isEmpty()) {
      item {
        EmptyStatePanel(title = "No AI logs yet", subtitle = strings.noDataYet)
      }
    } else {
      items(filtered, key = { it.id }) { dec ->
        val badgeColor = when {
          dec.riskApproved -> ProfitEmerald
          dec.action == "NO_TRADE" || dec.action == "HOLD" -> ElectricBlue
          else -> WarningAmber
        }
        TerminalCard(borderColor = badgeColor.copy(alpha = 0.45f)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${dec.action} • ${dec.symbol}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = TextPrimary)
            StatusPill("${(dec.confidence * 100).toInt()}% • R:R ${"%.2f".format(dec.riskRewardRatio)}", badgeColor)
          }
          Text("Entry ${formatCryptoPrice(dec.entryPrice)}  •  SL ${formatCryptoPrice(dec.stopLoss)}  •  TP ${formatCryptoPrice(dec.takeProfit)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          if (dec.technicalSummary.isNotBlank()) Text(dec.technicalSummary, style = MaterialTheme.typography.labelMedium, color = ElectricBlue)
          Text(dec.reasoning, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          if (dec.rejectionReason.isNotBlank()) {
            Text("Risk Audit: ${dec.rejectionReason}", style = MaterialTheme.typography.labelSmall, color = WarningAmber)
          }
        }
      }
    }
  }
}
