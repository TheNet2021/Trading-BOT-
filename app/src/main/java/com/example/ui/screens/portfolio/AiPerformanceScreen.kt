package com.example.ui.screens.portfolio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.AppStrings
import com.example.domain.ClosedTradeStatInput
import com.example.domain.PerformanceSummary
import com.example.domain.StrategyComparisonItem
import com.example.domain.formatCryptoPrice
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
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
fun AiPerformanceScreen(
  summary: PerformanceSummary,
  isBusy: Boolean,
  strings: AppStrings,
  onRefresh: () -> Unit,
  onOpenAiCenter: () -> Unit,
  onOpenTradeHistory: () -> Unit
) {
  val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.US) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = strings.screenAiPerformance,
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary
          )
          Text(
            text = strings.performanceSubtitle,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
        }
        IconButton(
          onClick = onRefresh,
          enabled = !isBusy,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("refresh_performance_button")
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Refresh Performance Analytics",
            tint = ElectricBlue,
            modifier = Modifier.size(22.dp)
          )
        }
      }
    }

    if (summary.isEmpty) {
      item {
        Box(modifier = Modifier.fillMaxWidth().testTag("performance_empty_state")) {
          EmptyStatePanel(
            title = strings.performanceEmptyTitle,
            subtitle = strings.performanceEmptySubtitle,
            actionLabel = strings.scanMarketsNow,
            onAction = onOpenAiCenter
          )
        }
      }
    } else {
      val netColor = if (summary.netPnlUsdt >= 0.0) ProfitEmerald else LossCrimson

      item {
        GlowHeroCard {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column {
              Text("Net Realized PnL (After Fees)", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
              Text(
                text = "${if (summary.netPnlUsdt >= 0) "+" else ""}${"%.2f".format(summary.netPnlUsdt)} USDT",
                style = MaterialTheme.typography.displaySmall,
                color = netColor,
                fontWeight = FontWeight.Bold
              )
            }
            StatusPill(
              text = "${summary.wins}W / ${summary.losses}L",
              color = if (summary.winRatePct >= 50.0) ProfitEmerald else WarningAmber
            )
          }

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PerformanceMetricTile(
              label = "Total Trades",
              value = "${summary.totalTrades}",
              color = ElectricBlue,
              modifier = Modifier.weight(1f)
            )
            PerformanceMetricTile(
              label = "Win Rate",
              value = "${"%.1f".format(summary.winRatePct)}%",
              color = if (summary.winRatePct >= 50.0) ProfitEmerald else WarningAmber,
              modifier = Modifier.weight(1f)
            )
            PerformanceMetricTile(
              label = "Profit Factor",
              value = "%.2f".format(summary.profitFactor),
              color = if (summary.profitFactor >= 1.2) ProfitEmerald else WarningAmber,
              modifier = Modifier.weight(1f)
            )
          }

          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PerformanceMetricTile(
              label = "Max Drawdown",
              value = "-$${"%.2f".format(summary.maxDrawdownUsdt)} (${"%.1f".format(summary.maxDrawdownPct)}%)",
              color = LossCrimson,
              modifier = Modifier.weight(1f)
            )
            PerformanceMetricTile(
              label = "Avg Duration",
              value = formatDurationCompact(summary.avgDurationMs),
              color = ElectricPurple,
              modifier = Modifier.weight(1f)
            )
          }

          MetricKeyValueRow(
            label = "Total Trading Fees Paid",
            value = "$${"%.4f".format(summary.totalFeesUsdt)} USDT",
            valueColor = WarningAmber
          )
          MetricKeyValueRow(
            label = "Best / Worst Closed Trade",
            value = "${if (summary.bestTradeUsdt >= 0) "+" else ""}${"%.2f".format(summary.bestTradeUsdt)} / ${"%.2f".format(summary.worstTradeUsdt)} USDT",
            valueColor = TextPrimary
          )
        }
      }

      item {
        TerminalCard(borderColor = netColor.copy(alpha = 0.45f)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Icon(Icons.Default.Timeline, contentDescription = "Equity Curve", tint = netColor, modifier = Modifier.size(20.dp))
              Text("Verified Cumulative Equity Curve", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            }
            StatusPill("${summary.equityCurve.size} pts", ElectricBlue)
          }

          if (summary.equityCurve.isEmpty()) {
            Text(
              text = "Close at least one trade to plot the cumulative PnL curve.",
              style = MaterialTheme.typography.bodySmall,
              color = TextMuted
            )
          } else {
            val points = remember(summary.equityCurve) {
              listOf(0.0) + summary.equityCurve.map { it.cumulativePnlUsdt }
            }
            Canvas(
              modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .padding(vertical = 8.dp)
                .testTag("performance_equity_canvas")
            ) {
              val minV = minOf(0.0, points.minOrNull() ?: 0.0)
              val maxV = maxOf(0.0, points.maxOrNull() ?: 1.0)
              val span = (maxV - minV).takeIf { it > 1e-9 } ?: 1.0
              val stepX = if (points.size > 1) size.width / (points.size - 1) else size.width

              val zeroY = size.height - (((0.0 - minV) / span) * (size.height - 20f)).toFloat() - 10f
              drawLine(
                color = TextMuted.copy(alpha = 0.45f),
                start = Offset(0f, zeroY),
                end = Offset(size.width, zeroY),
                strokeWidth = 2f
              )

              val strokePath = Path()
              val fillPath = Path()
              points.forEachIndexed { idx, v ->
                val x = idx * stepX
                val y = size.height - (((v - minV) / span) * (size.height - 20f)).toFloat() - 10f
                if (idx == 0) {
                  strokePath.moveTo(x, y)
                  fillPath.moveTo(x, zeroY)
                  fillPath.lineTo(x, y)
                } else {
                  strokePath.lineTo(x, y)
                  fillPath.lineTo(x, y)
                }
              }
              fillPath.lineTo(size.width, zeroY)
              fillPath.close()
              drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(listOf(netColor.copy(alpha = 0.35f), Color.Transparent))
              )
              drawPath(
                path = strokePath,
                color = netColor,
                style = Stroke(width = 4.5f, cap = StrokeCap.Round)
              )
            }
          }
        }
      }
    }

    if (summary.strategyComparisons.isNotEmpty()) {
      item {
        TerminalCard {
          SectionHeaderRow(
            title = "Strategy Comparison",
            subtitle = "Walk-Forward & active automated strategies"
          )
          summary.strategyComparisons.forEach { strat ->
            StrategyComparisonRow(item = strat)
          }
        }
      }
    }

    if (summary.recentClosedTrades.isNotEmpty()) {
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Verified Closed Trades (${summary.recentClosedTrades.size})", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          Button(
            onClick = onOpenTradeHistory,
            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.height(48.dp).testTag("performance_open_history_button")
          ) {
            Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Full Ledger", fontWeight = FontWeight.Bold)
          }
        }
      }

      items(summary.recentClosedTrades.take(25), key = { "${it.id}_${it.closedAtMs}" }) { trade ->
        ClosedTradeAnalyticsCard(trade = trade, dateFmt = dateFmt)
      }
    }
  }
}

@Composable
private fun PerformanceMetricTile(
  label: String,
  value: String,
  color: Color,
  modifier: Modifier = Modifier
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(12.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp)
  ) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1)
    Text(value, style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.Bold, maxLines = 1)
  }
}

@Composable
private fun StrategyComparisonRow(item: StrategyComparisonItem) {
  val retColor = if (item.returnPct >= 0.0) ProfitEmerald else LossCrimson
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedNavySurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(10.dp))
      .padding(10.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text("${item.strategyName} • ${item.symbol}", style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.SemiBold)
      Text("${item.timeframe} • WR ${"%.1f".format(item.winRatePct)}% • DD ${"%.1f".format(item.maxDrawdownPct)}% • Sharpe ${"%.2f".format(item.sharpeRatio)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
    }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
      StatusPill(item.sourceLabel, if (item.active) ProfitEmerald else ElectricBlue)
      Text("${if (item.returnPct >= 0) "+" else ""}${"%.1f".format(item.returnPct)}%", style = MaterialTheme.typography.labelMedium, color = retColor, fontWeight = FontWeight.Bold)
    }
  }
}

@Composable
private fun ClosedTradeAnalyticsCard(
  trade: ClosedTradeStatInput,
  dateFmt: SimpleDateFormat
) {
  val pnlPos = trade.realizedPnlUsdt >= 0.0
  val tint = if (pnlPos) ProfitEmerald else LossCrimson
  TerminalCard(borderColor = tint.copy(alpha = 0.35f), padding = 12.dp) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column {
        Text("${trade.symbol} (${trade.positionSide} ${trade.leverage}x)", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
        Text("${trade.mode} • ${trade.source} • ${if (trade.closedAtMs > 0L) dateFmt.format(Date(trade.closedAtMs)) else "Recorded"}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
      }
      StatusPill(
        text = "${if (pnlPos) "+" else ""}${"%.2f".format(trade.realizedPnlUsdt)} USDT",
        color = tint
      )
    }
    MetricKeyValueRow(
      label = "Entry -> Exit",
      value = "${if (trade.entryPrice > 0.0) formatCryptoPrice(trade.entryPrice) else "--"} -> ${formatCryptoPrice(trade.exitPrice)}",
      valueColor = TextSecondary
    )
    MetricKeyValueRow(
      label = "Fees / ROE / Duration",
      value = "$${"%.4f".format(trade.feeUsdt)} • ${if (trade.roePct >= 0) "+" else ""}${"%.1f".format(trade.roePct)}% • ${formatDurationCompact(trade.durationMs)}",
      valueColor = ElectricBlue
    )
    if (trade.closingReason.isNotBlank()) {
      Text(trade.closingReason, style = MaterialTheme.typography.labelSmall, color = TextMuted)
    }
  }
}

private fun formatDurationCompact(durationMs: Long): String {
  if (durationMs <= 0L) return "--"
  val totalMin = durationMs / 60_000L
  if (totalMin < 1L) return "${(durationMs / 1000L).coerceAtLeast(1L)}s"
  val hrs = totalMin / 60L
  val mins = totalMin % 60L
  return if (hrs > 0L) "${hrs}h ${mins}m" else "${mins}m"
}
