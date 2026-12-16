package com.example.ui.screens.strategies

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.BacktestReport
import com.example.data.model.TradingStrategy
import com.example.domain.AppStrings
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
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
fun StrategiesScreen(
  strategies: List<TradingStrategy>,
  backtests: List<BacktestReport>,
  watchlistPairs: List<String>,
  isBusy: Boolean,
  strings: AppStrings,
  onRunBacktest: (TradingStrategy) -> Unit,
  onToggleStrategy: (String, Boolean) -> Unit,
  onDeleteStrategy: (String) -> Unit,
  onPromoteBacktest: (String) -> Unit,
  onOpenTradeLogs: () -> Unit,
  onOpenAiLogs: () -> Unit
) {
  var selectedTab by remember { mutableStateOf("ACTIVE") }
  var stratName by remember { mutableStateOf("EMA Momentum Futures") }
  var stratSymbol by remember { mutableStateOf(watchlistPairs.firstOrNull().orEmpty()) }
  LaunchedEffect(watchlistPairs) {
    if (stratSymbol.isBlank() || (watchlistPairs.isNotEmpty() && stratSymbol !in watchlistPairs)) {
      stratSymbol = watchlistPairs.firstOrNull().orEmpty()
    }
  }
  var stratTimeframe by remember { mutableStateOf("1h") }
  var fastEma by remember { mutableFloatStateOf(9f) }
  var slowEma by remember { mutableFloatStateOf(21f) }
  var rsiMax by remember { mutableFloatStateOf(68f) }
  var requireMacd by remember { mutableStateOf(true) }
  var requireVwap by remember { mutableStateOf(false) }
  var slPct by remember { mutableFloatStateOf(2.0f) }
  var tpPct by remember { mutableFloatStateOf(4.5f) }

  val templates = remember(watchlistPairs) {
    val sym = watchlistPairs.firstOrNull().orEmpty()
    if (sym.isBlank()) emptyList() else listOf(
      TradingStrategy(
        id = "tpl-ema-rsi",
        name = "EMA 9/21 + RSI Momentum",
        description = "Institutional trend-following crossover with MACD positive momentum filter.",
        symbol = sym,
        timeframe = "1h",
        fastEma = 9,
        slowEma = 21,
        rsiBuyMax = 68.0,
        requireMacd = true,
        requireVwap = false,
        stopLossPct = 2.0,
        takeProfitPct = 4.5
      ),
      TradingStrategy(
        id = "tpl-vwap-pullback",
        name = "VWAP Trend Pullback",
        description = "Waits for price above VWAP with bullish fast/slow EMA alignment.",
        symbol = sym,
        timeframe = "15m",
        fastEma = 8,
        slowEma = 21,
        rsiBuyMax = 62.0,
        requireMacd = true,
        requireVwap = true,
        stopLossPct = 1.5,
        takeProfitPct = 3.8
      ),
      TradingStrategy(
        id = "tpl-scalp",
        name = "High-Frequency Perp Scalper",
        description = "Tight EMA 5/13 entry on 5m candles with strict 1.2% SL / 2.6% TP.",
        symbol = sym,
        timeframe = "5m",
        fastEma = 5,
        slowEma = 13,
        rsiBuyMax = 70.0,
        requireMacd = false,
        requireVwap = true,
        stopLossPct = 1.2,
        takeProfitPct = 2.6
      )
    )
  }

  val avgWinRate = remember(backtests) {
    if (backtests.isEmpty()) 0.0 else backtests.map { it.winRatePct }.average()
  }
  val avgSharpe = remember(backtests) {
    if (backtests.isEmpty()) 0.0 else backtests.map { it.sharpeRatio }.average()
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Column {
        Text(strings.screenStrategies, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
        Text(
          "Build rules, validate on 70/30 historical Binance klines, and inspect logs.",
          style = MaterialTheme.typography.bodyMedium,
          color = TextSecondary
        )
      }
    }

    item {
      TerminalCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Saved Strategies", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text("${strategies.size} (${strategies.count { it.active }} active)", style = MaterialTheme.typography.titleMedium, color = ElectricBlue)
          }
          Column(modifier = Modifier.weight(1f)) {
            Text("Avg Win Rate", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text("${"%.1f".format(avgWinRate)}%", style = MaterialTheme.typography.titleMedium, color = ProfitEmerald)
          }
          Column(modifier = Modifier.weight(1f)) {
            Text("Avg Sharpe", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text("${"%.2f".format(avgSharpe)}", style = MaterialTheme.typography.titleMedium, color = ElectricPurple)
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          OutlinedButton(
            onClick = onOpenTradeLogs,
            modifier = Modifier.weight(1f).height(48.dp).testTag("strategies_trade_logs_btn"),
            shape = RoundedCornerShape(12.dp)
          ) {
            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Trade Logs")
          }
          OutlinedButton(
            onClick = onOpenAiLogs,
            modifier = Modifier.weight(1f).height(48.dp).testTag("strategies_ai_logs_btn"),
            shape = RoundedCornerShape(12.dp)
          ) {
            Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("AI Decision Logs")
          }
        }
      }
    }

    item {
      SegmentedTabRow(
        options = listOf("ACTIVE" to "My Strategies", "BUILDER" to "Builder", "BACKTESTS" to "Backtests (${backtests.size})"),
        selectedKey = selectedTab,
        onSelect = { selectedTab = it }
      )
    }

    when (selectedTab) {
      "ACTIVE" -> {
        item {
          SectionHeaderRow("Templates (One-Tap Historical Validation)")
        }
        items(templates, key = { it.id }) { tpl ->
          TerminalCard(borderColor = ElectricBlue.copy(alpha = 0.35f)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text(tpl.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              StatusPill("${tpl.timeframe} • EMA ${tpl.fastEma}/${tpl.slowEma}", ElectricBlue)
            }
            Text(tpl.description, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            MetricKeyValueRow("Risk Template", "SL ${tpl.stopLossPct}% / TP ${tpl.takeProfitPct}% • RSI <= ${tpl.rsiBuyMax.toInt()}", TextPrimary)
            Button(
              onClick = { onRunBacktest(tpl.copy(id = "", symbol = stratSymbol)) },
              enabled = !isBusy,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("run_tpl_${tpl.id}"),
              colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
              shape = RoundedCornerShape(12.dp)
            ) {
              Icon(Icons.Default.Analytics, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Backtest & Save on $stratSymbol", fontWeight = FontWeight.Bold)
            }
          }
        }

        item {
          SectionHeaderRow("Saved Custom Strategies", subtitle = "Toggle to include in Paper strategy set")
        }
        if (strategies.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No saved strategies yet",
              subtitle = "Run a template above or create your own in the Strategy Builder tab.",
              actionLabel = "Open Builder",
              onAction = { selectedTab = "BUILDER" }
            )
          }
        } else {
          items(strategies, key = { it.id }) { st ->
            TerminalCard(borderColor = if (st.active) ProfitEmerald.copy(alpha = 0.45f) else ElectricPurple.copy(alpha = 0.3f)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(st.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  Text("${st.symbol} • ${st.timeframe} • EMA ${st.fastEma}/${st.slowEma}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Switch(
                    checked = st.active,
                    onCheckedChange = { onToggleStrategy(st.id, it) },
                    modifier = Modifier.testTag("toggle_strategy_${st.id}")
                  )
                  IconButton(onClick = { onDeleteStrategy(st.id) }) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete Strategy", tint = LossCrimson)
                  }
                }
              }
              MetricKeyValueRow(
                "Last OOS Return / Win Rate",
                "${"%.2f".format(st.lastReturnPct)}%  |  ${"%.1f".format(st.winRatePct)}%",
                if (st.lastReturnPct >= 0.0) ProfitEmerald else LossCrimson
              )
              OutlinedButton(
                onClick = { onRunBacktest(st) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth().height(48.dp)
              ) {
                Text("Re-run Historical Backtest")
              }
            }
          }
        }
      }

      "BUILDER" -> {
        item {
          TerminalCard {
            Text("Custom Futures Strategy Builder", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            OutlinedTextField(
              value = stratName,
              onValueChange = { stratName = it },
              label = { Text("Strategy Name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("strategy_name_input")
            )
            Text("Symbol & Timeframe", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            if (watchlistPairs.isEmpty()) {
              Text(
                "Star at least one USD-M Futures pair in Markets Favorites to select a strategy symbol.",
                style = MaterialTheme.typography.bodySmall,
                color = WarningAmber
              )
            } else {
              Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                watchlistPairs.forEach { sym ->
                  FilterChip(selected = stratSymbol == sym, onClick = { stratSymbol = sym }, label = { Text(sym) })
                }
              }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              listOf("5m", "15m", "1h", "4h", "1d").forEach { tf ->
                FilterChip(selected = stratTimeframe == tf, onClick = { stratTimeframe = tf }, label = { Text(tf) })
              }
            }
            Text("Fast EMA (${fastEma.toInt()}) / Slow EMA (${slowEma.toInt()})", style = MaterialTheme.typography.labelMedium)
            Slider(value = fastEma, onValueChange = { fastEma = it.coerceAtMost(slowEma - 2f) }, valueRange = 3f..30f)
            Slider(value = slowEma, onValueChange = { slowEma = it.coerceAtLeast(fastEma + 2f) }, valueRange = 10f..100f)

            Text("Max Entry RSI-14 Filter: ${rsiMax.toInt()}", style = MaterialTheme.typography.labelMedium)
            Slider(value = rsiMax, onValueChange = { rsiMax = it }, valueRange = 45f..85f)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text("Require MACD Histogram >= 0", style = MaterialTheme.typography.bodyMedium)
              Switch(checked = requireMacd, onCheckedChange = { requireMacd = it })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Text("Require Price >= VWAP", style = MaterialTheme.typography.bodyMedium)
              Switch(checked = requireVwap, onCheckedChange = { requireVwap = it })
            }
            Text("Stop-Loss ${"%.1f".format(slPct)}% | Take-Profit ${"%.1f".format(tpPct)}%", style = MaterialTheme.typography.labelMedium)
            Slider(value = slPct, onValueChange = { slPct = it }, valueRange = 0.5f..10f)
            Slider(value = tpPct, onValueChange = { tpPct = it }, valueRange = 1f..25f)

            Button(
              onClick = {
                onRunBacktest(
                  TradingStrategy(
                    name = stratName.ifBlank { "Custom Futures Strategy" },
                    description = "EMA ${fastEma.toInt()}/${slowEma.toInt()} • RSI <= ${rsiMax.toInt()}",
                    symbol = stratSymbol,
                    timeframe = stratTimeframe,
                    fastEma = fastEma.toLong(),
                    slowEma = slowEma.toLong(),
                    rsiBuyMax = rsiMax.toDouble(),
                    requireMacd = requireMacd,
                    requireVwap = requireVwap,
                    stopLossPct = slPct.toDouble(),
                    takeProfitPct = tpPct.toDouble()
                  )
                )
              },
              enabled = !isBusy && stratSymbol.isNotBlank(),
              modifier = Modifier.fillMaxWidth().height(50.dp).testTag("build_run_strategy_btn"),
              colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
              shape = RoundedCornerShape(14.dp)
            ) {
              Icon(Icons.Default.Add, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Save & Run Walk-Forward Backtest", fontWeight = FontWeight.Bold)
            }
          }
        }
      }

      else -> {
        if (backtests.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Walk-Forward Backtests Yet",
              subtitle = "Backtest any strategy template on live Binance USD-M historical candles with 0.04% Futures fee modeling."
            )
          }
        } else {
          items(backtests, key = { it.id }) { report ->
            TerminalCard(borderColor = if (report.walkForwardPassed) ProfitEmerald.copy(alpha = 0.45f) else WarningAmber.copy(alpha = 0.45f)) {
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                  Text("${report.strategyName}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                  Text("${report.symbol} • ${report.timeframe} • ${report.tradesCount} trades", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                StatusPill(
                  text = if (report.walkForwardPassed) "PASSED" else "REJECTED",
                  color = if (report.walkForwardPassed) ProfitEmerald else WarningAmber
                )
              }
              MetricKeyValueRow("In-Sample / Out-of-Sample", "${"%.2f".format(report.inSampleReturnPct)}% / ${"%.2f".format(report.outOfSampleReturnPct)}%", ElectricBlue)
              MetricKeyValueRow("Win Rate / Sharpe / MaxDD", "${"%.1f".format(report.winRatePct)}% / ${"%.2f".format(report.sharpeRatio)} / ${"%.1f".format(report.maxDrawdownPct)}%", TextPrimary)
              Text(report.notes, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
              if (report.walkForwardPassed && !report.promotedToPaper) {
                OutlinedButton(
                  onClick = { onPromoteBacktest(report.id) },
                  modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                  Text("Promote to Paper Strategy Queue")
                }
              }
            }
          }
        }
      }
    }
  }
}
