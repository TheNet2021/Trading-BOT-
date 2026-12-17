package com.example.ui.screens.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.example.data.model.JournalEntry
import com.example.data.model.PriceAlert
import com.example.data.repository.FundingRateItem
import com.example.domain.IndicatorSnapshot
import com.example.domain.TradingCalculators
import com.example.domain.VolatilitySnapshot
import com.example.domain.formatCryptoPrice
import com.example.ui.CorrelationMatrixState
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun SupportResistanceToolCard(
  selectedSymbol: String,
  selectedInterval: String,
  watchlistPairs: List<String>,
  snapshot: IndicatorSnapshot?,
  onSelectSymbolAndInterval: (String, String) -> Unit
) {
  TerminalCard {
    Text("9. Live Support & Resistance Analyzer", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      val chips = (watchlistPairs + selectedSymbol).filter { it.isNotBlank() }.distinct()
      chips.forEach { sym ->
        FilterChip(selected = sym == selectedSymbol, onClick = { onSelectSymbolAndInterval(sym, selectedInterval) }, label = { Text(sym) })
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      listOf("15m", "1h", "4h", "1d").forEach { tf ->
        FilterChip(selected = tf == selectedInterval, onClick = { onSelectSymbolAndInterval(selectedSymbol, tf) }, label = { Text(tf) })
      }
    }
    if (snapshot == null) {
      Text("Loading live Binance candles for $selectedSymbol ($selectedInterval)...", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    } else {
      val pivot = (snapshot.recentResistance + snapshot.recentSupport + snapshot.lastPrice) / 3.0
      MetricKeyValueRow("Recent Resistance (24 bars)", formatCryptoPrice(snapshot.recentResistance), LossCrimson)
      MetricKeyValueRow("Bollinger Upper (20,2)", formatCryptoPrice(snapshot.bbUpper), WarningAmber)
      MetricKeyValueRow("Structural Pivot", formatCryptoPrice(pivot), ElectricBlue)
      MetricKeyValueRow("Anchored VWAP", formatCryptoPrice(snapshot.vwap), ElectricPurple)
      MetricKeyValueRow("Last Mark Price", formatCryptoPrice(snapshot.lastPrice), TextPrimary)
      MetricKeyValueRow("Bollinger Lower (20,2)", formatCryptoPrice(snapshot.bbLower), ElectricBlue)
      MetricKeyValueRow("Recent Support (24 bars)", formatCryptoPrice(snapshot.recentSupport), ProfitEmerald)
    }
  }
}

@Composable
fun VolatilityAnalyzerToolCard(
  selectedSymbol: String,
  selectedInterval: String,
  watchlistPairs: List<String>,
  vol: VolatilitySnapshot?,
  onSelectSymbolAndInterval: (String, String) -> Unit
) {
  TerminalCard {
    Text("10. Live Volatility Analyzer", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      val chips = (watchlistPairs + selectedSymbol).filter { it.isNotBlank() }.distinct()
      chips.forEach { sym ->
        FilterChip(selected = sym == selectedSymbol, onClick = { onSelectSymbolAndInterval(sym, selectedInterval) }, label = { Text(sym) })
      }
    }
    if (vol == null) {
      Text("Waiting for live candle series to calculate ATR & realized sigma...", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    } else {
      val regimeColor = when (vol.regime) {
        "LOW" -> ElectricBlue
        "NORMAL" -> ProfitEmerald
        "HIGH" -> WarningAmber
        else -> LossCrimson
      }
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("${vol.symbol} ($selectedInterval)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
        StatusPill("Regime: ${vol.regime}", regimeColor)
      }
      MetricKeyValueRow("ATR (14)", formatCryptoPrice(vol.atr14), TextPrimary)
      MetricKeyValueRow("ATR % of Price", "${"%.2f".format(vol.atrPct)}%", regimeColor)
      MetricKeyValueRow("Bollinger Band Width", "${"%.2f".format(vol.bbWidthPct)}%", ElectricBlue)
      MetricKeyValueRow("Annualized Volatility", "${"%.1f".format(vol.annualizedVolPct)}%", ElectricPurple)
    }
  }
}

@Composable
fun CorrelationMatrixToolCard(
  watchlistPairs: List<String>,
  selectedInterval: String,
  state: CorrelationMatrixState,
  onComputeCorrelation: (List<String>, String) -> Unit
) {
  val pairs = watchlistPairs.filter { it.isNotBlank() }.distinct().take(5)
  LaunchedEffect(pairs, selectedInterval) {
    if (pairs.isNotEmpty() && state.symbols.isEmpty() && !state.isLoading && state.error == null) {
      onComputeCorrelation(pairs, selectedInterval)
    }
  }
  TerminalCard {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text("11. Market Correlation Matrix", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
      IconButton(onClick = { onComputeCorrelation(pairs, selectedInterval) }) {
        Icon(Icons.Default.Refresh, contentDescription = "Recompute Correlation", tint = ElectricBlue)
      }
    }
    Text("Pearson correlation (-1.00 to +1.00) computed on real Binance log-returns ($selectedInterval).", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    when {
      state.isLoading -> Text("Computing live Pearson return matrix...", color = ElectricBlue)
      !state.error.isNullOrBlank() -> Text(state.error, color = LossCrimson)
      state.symbols.size >= 2 -> {
        Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              Box(modifier = Modifier.width(68.dp))
              state.symbols.forEach { col ->
                Text(col.removeSuffix("USDT"), style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.width(56.dp))
              }
            }
            state.symbols.forEach { rowSym ->
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(rowSym.removeSuffix("USDT"), style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.width(68.dp))
                state.symbols.forEach { colSym ->
                  val corr = state.matrix[rowSym to colSym] ?: 0.0
                  val bg = when {
                    corr >= 0.7 -> ProfitEmerald.copy(alpha = 0.25f)
                    corr <= -0.3 -> LossCrimson.copy(alpha = 0.25f)
                    else -> ElectricBlue.copy(alpha = 0.14f)
                  }
                  Box(
                    modifier = Modifier.width(56.dp).clip(RoundedCornerShape(6.dp)).background(bg).padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                  ) {
                    Text("${"%.2f".format(corr)}", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun FundingRateMonitorToolCard(
  fundingRates: List<FundingRateItem>,
  errorMsg: String?,
  onRefresh: () -> Unit
) {
  LaunchedEffect(Unit) {
    if (fundingRates.isEmpty() && errorMsg == null) onRefresh()
  }
  TerminalCard {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Text("12. Binance Funding Rate Monitor", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
      IconButton(onClick = onRefresh) {
        Icon(Icons.Default.Refresh, contentDescription = "Refresh Funding", tint = ElectricBlue)
      }
    }
    Text("Read-only Binance USD-M Futures 8h funding rates for macro sentiment gauge.", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    if (!errorMsg.isNullOrBlank()) {
      Text(errorMsg, style = MaterialTheme.typography.bodyMedium, color = WarningAmber)
      OutlinedButton(onClick = onRefresh, modifier = Modifier.fillMaxWidth()) { Text("Retry Feed") }
    } else if (fundingRates.isEmpty()) {
      Text("Fetching live Binance Futures premiumIndex...", style = MaterialTheme.typography.bodyMedium, color = ElectricBlue)
    } else {
      fundingRates.take(15).forEach { f ->
        Row(
          modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ObsidianSurface).padding(horizontal = 12.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text(f.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text("Mark ${formatCryptoPrice(f.markPrice)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          }
          StatusPill(
            text = "${if (f.fundingRatePct >= 0) "+" else ""}${"%.4f".format(f.fundingRatePct)}%",
            color = if (f.fundingRatePct >= 0) ProfitEmerald else LossCrimson
          )
        }
      }
    }
  }
}

@Composable
fun PriceAlertManagerToolCard(
  selectedSymbol: String,
  livePrice: Double,
  watchlistPairs: List<String>,
  alerts: List<PriceAlert>,
  onCreateAlert: (String, Double, String, String) -> Unit,
  onDeleteAlert: (String) -> Unit
) {
  var sym by remember(selectedSymbol) { mutableStateOf(selectedSymbol) }
  var cond by remember { mutableStateOf("ABOVE") }
  var target by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice * 1.02).trimEnd('0').trimEnd('.') else "") }
  var note by remember { mutableStateOf("") }

  TerminalCard {
    Text("13. Real-Time Price Alert Manager", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      (watchlistPairs + selectedSymbol).filter { it.isNotBlank() }.distinct().forEach { s ->
        FilterChip(selected = sym == s, onClick = { sym = s }, label = { Text(s) })
      }
    }
    SegmentedTabRow(options = listOf("ABOVE" to "Crosses Above", "BELOW" to "Drops Below"), selectedKey = cond, onSelect = { cond = it })
    OutlinedTextField(
      value = target,
      onValueChange = { raw -> target = raw.filter { it.isDigit() || it == '.' } },
      label = { Text("Target Trigger Price (USDT)") },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
      singleLine = true,
      modifier = Modifier.fillMaxWidth()
    )
    OutlinedTextField(
      value = note,
      onValueChange = { note = it },
      label = { Text("Alert Note (Optional)") },
      singleLine = true,
      modifier = Modifier.fillMaxWidth()
    )
    Button(
      onClick = {
        val px = target.toDoubleOrNull() ?: 0.0
        onCreateAlert(sym, px, cond, note)
        note = ""
      },
      modifier = Modifier.fillMaxWidth().height(48.dp).testTag("create_alert_btn"),
      colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
      shape = RoundedCornerShape(12.dp)
    ) {
      Icon(Icons.Default.AddAlert, contentDescription = null)
      Spacer(Modifier.width(6.dp))
      Text("Arm Cloud Price Alert", fontWeight = FontWeight.Bold)
    }
    alerts.forEach { a ->
      Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ObsidianSurface).padding(10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("${a.symbol} ${a.condition} ${formatCryptoPrice(a.targetPrice)}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          Text(if (a.active) "Armed • ${a.note.ifBlank { "Live WS monitor" }}" else "Triggered!", style = MaterialTheme.typography.labelSmall, color = if (a.active) ElectricBlue else ProfitEmerald)
        }
        IconButton(onClick = { onDeleteAlert(a.id) }) {
          Icon(Icons.Default.Delete, contentDescription = "Delete Alert", tint = LossCrimson)
        }
      }
    }
  }
}

@Composable
fun EconomicSessionCalendarToolCard() {
  val sessions = remember { TradingCalculators.computeLiveMarketSessions() }
  TerminalCard {
    Text("14. Live Market Sessions & Funding Clock", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    Text("Real-time UTC institutional equity & crypto liquidity windows.", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    sessions.forEach { s ->
      Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ObsidianSurface).padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(s.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          Text("${s.scheduleUtc} • ${s.note}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        StatusPill(if (s.isOpenNow) "OPEN" else "CLOSED", if (s.isOpenNow) ProfitEmerald else TextMuted)
      }
    }
  }
}

@Composable
fun TradingJournalToolCard(
  selectedSymbol: String,
  entries: List<JournalEntry>,
  onSaveJournal: (JournalEntry) -> Unit,
  onDeleteJournal: (String) -> Unit
) {
  var sym by remember(selectedSymbol) { mutableStateOf(selectedSymbol) }
  var side by remember { mutableStateOf("BUY") }
  var entryPx by remember { mutableStateOf("") }
  var exitPx by remember { mutableStateOf("") }
  var pnl by remember { mutableStateOf("") }
  var setup by remember { mutableStateOf("Breakout") }
  var emotion by remember { mutableStateOf("Disciplined") }
  var notes by remember { mutableStateOf("") }

  TerminalCard {
    Text("15. Trader Execution Journal", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    OutlinedTextField(value = sym, onValueChange = { sym = it.uppercase() }, label = { Text("Pair") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    SegmentedTabRow(options = listOf("BUY" to "LONG Perp", "SELL" to "SHORT Perp"), selectedKey = side, onSelect = { side = it })
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedTextField(value = entryPx, onValueChange = { entryPx = it }, label = { Text("Entry") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
      OutlinedTextField(value = exitPx, onValueChange = { exitPx = it }, label = { Text("Exit") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
      OutlinedTextField(value = pnl, onValueChange = { pnl = it }, label = { Text("PnL $") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
    }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      listOf("Breakout", "Pullback", "VWAP Bounce", "Scalp").forEach { tag ->
        FilterChip(selected = setup == tag, onClick = { setup = tag }, label = { Text(tag) })
      }
    }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      listOf("Disciplined", "Patient", "FOMO", "Hesitant").forEach { tag ->
        FilterChip(selected = emotion == tag, onClick = { emotion = tag }, label = { Text(tag) })
      }
    }
    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Trade Lesson / Post-Mortem") }, minLines = 2, modifier = Modifier.fillMaxWidth())
    Button(
      onClick = {
        onSaveJournal(
          JournalEntry(
            symbol = sym.ifBlank { selectedSymbol },
            side = side,
            entryPrice = entryPx.toDoubleOrNull() ?: 0.0,
            exitPrice = exitPx.toDoubleOrNull() ?: 0.0,
            pnlUsdt = pnl.toDoubleOrNull() ?: 0.0,
            setupTag = setup,
            emotionTag = emotion,
            notes = notes.trim()
          )
        )
        notes = ""
      },
      modifier = Modifier.fillMaxWidth().height(48.dp).testTag("save_journal_btn"),
      colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
      shape = RoundedCornerShape(12.dp)
    ) {
      Text("Save Journal Entry", fontWeight = FontWeight.Bold)
    }

    entries.forEach { j ->
      val pos = j.pnlUsdt >= 0
      Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(ObsidianSurface).padding(10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text("${j.symbol} (${j.side}) • ${j.setupTag} / ${j.emotionTag}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
          if (j.notes.isNotBlank()) Text(j.notes, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
        Column(horizontalAlignment = Alignment.End) {
          Text("${if (pos) "+" else ""}${"%.2f".format(j.pnlUsdt)} $", style = MaterialTheme.typography.labelMedium, color = if (pos) ProfitEmerald else LossCrimson)
          IconButton(onClick = { onDeleteJournal(j.id) }) {
            Icon(Icons.Default.Delete, contentDescription = "Delete Entry", tint = TextMuted)
          }
        }
      }
    }
  }
}
