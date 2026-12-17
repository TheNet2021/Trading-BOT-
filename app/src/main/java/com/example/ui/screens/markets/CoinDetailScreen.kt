package com.example.ui.screens.markets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTickerEntity
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.domain.VolatilitySnapshot
import com.example.domain.formatCryptoPrice
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PriceFlashText
import com.example.ui.components.ProCandlestickChart
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

@Composable
fun CoinDetailScreen(
  symbol: String,
  ticker: CachedTickerEntity?,
  isFavorite: Boolean,
  selectedInterval: String,
  candles: List<CandleBar>,
  indicatorSnapshot: IndicatorSnapshot?,
  volatility: VolatilitySnapshot?,
  onSelectInterval: (String) -> Unit,
  onToggleFavorite: () -> Unit,
  onCreateAlert: (Double, String, String) -> Unit,
  onOpenTradeTerminal: () -> Unit,
  onAskAiAboutCoin: () -> Unit
) {
  var showAlertDialog by remember { mutableStateOf(false) }
  var alertPriceInput by remember(ticker?.lastPrice) { mutableStateOf(ticker?.lastPrice?.toString() ?: "") }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      TerminalCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text(symbol, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
            val chg = ticker?.priceChangePercent ?: 0.0
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
              PriceFlashText(
                price = ticker?.lastPrice ?: indicatorSnapshot?.lastPrice ?: 0.0,
                formatted = formatCryptoPrice(ticker?.lastPrice ?: indicatorSnapshot?.lastPrice ?: 0.0),
                style = MaterialTheme.typography.titleLarge
              )
              StatusPill("${if (chg >= 0) "+" else ""}${"%.2f".format(chg)}%", if (chg >= 0) ProfitEmerald else LossCrimson)
            }
          }
          Row {
            IconButton(onClick = { showAlertDialog = true }) {
              Icon(Icons.Default.AddAlert, contentDescription = "Price Alert", tint = ElectricBlue)
            }
            IconButton(onClick = onToggleFavorite) {
              Icon(
                imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                contentDescription = "Favorite",
                tint = if (isFavorite) WarningAmber else TextMuted
              )
            }
          }
        }

        if (ticker != null) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
              Text("24h High", style = MaterialTheme.typography.labelSmall, color = TextMuted)
              Text(formatCryptoPrice(ticker.highPrice), style = MaterialTheme.typography.labelMedium, color = TextPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
              Text("24h Low", style = MaterialTheme.typography.labelSmall, color = TextMuted)
              Text(formatCryptoPrice(ticker.lowPrice), style = MaterialTheme.typography.labelMedium, color = TextPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
              Text("24h Vol", style = MaterialTheme.typography.labelSmall, color = TextMuted)
              Text("$${"%.1f".format(ticker.quoteVolume / 1_000_000.0)}M", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
            }
          }
        }
      }
    }

    item {
      ProCandlestickChart(
        symbol = symbol,
        selectedInterval = selectedInterval,
        candles = candles,
        snapshot = indicatorSnapshot,
        onSelectInterval = onSelectInterval,
        onCreateAlertAtPrice = { p ->
          alertPriceInput = p.toString()
          showAlertDialog = true
        },
        chartHeight = 270.dp
      )
    }

    if (indicatorSnapshot != null) {
      item {
        TerminalCard {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Quantitative Telemetry", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            StatusPill("${indicatorSnapshot.trendBias} (${com.example.domain.formatScoreDisplay(indicatorSnapshot.quantScore)})", if (indicatorSnapshot.quantScore >= 0.0) ProfitEmerald else LossCrimson)
          }
          MetricKeyValueRow("RSI (14)", "%.1f".format(indicatorSnapshot.rsi14))
          MetricKeyValueRow("EMA 9 / 21 / 50", "${formatCryptoPrice(indicatorSnapshot.ema9)} / ${formatCryptoPrice(indicatorSnapshot.ema21)} / ${formatCryptoPrice(indicatorSnapshot.ema50)}")
          MetricKeyValueRow("MACD Histogram", "%.5f".format(indicatorSnapshot.macdHistogram), if (indicatorSnapshot.macdHistogram >= 0) ProfitEmerald else LossCrimson)
          MetricKeyValueRow("Support / Resistance", "${formatCryptoPrice(indicatorSnapshot.recentSupport)} / ${formatCryptoPrice(indicatorSnapshot.recentResistance)}")
          if (volatility != null) {
            MetricKeyValueRow("Volatility Regime (${volatility.regime})", "ATR ${"%.2f".format(volatility.atrPct)}% • Ann ${"%.1f".format(volatility.annualizedVolPct)}%")
          }
        }
      }
    }

    item {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
          onClick = onOpenTradeTerminal,
          modifier = Modifier.weight(1f).height(50.dp),
          colors = ButtonDefaults.buttonColors(containerColor = ProfitEmerald)
        ) {
          Text("Trade $symbol Futures", fontWeight = FontWeight.Bold)
        }
        OutlinedButton(
          onClick = onAskAiAboutCoin,
          modifier = Modifier.weight(1f).height(50.dp)
        ) {
          Icon(Icons.Default.Psychology, contentDescription = null, tint = ElectricPurple)
          Text("AI Breakdown")
        }
      }
    }
  }

  if (showAlertDialog) {
    val cur = ticker?.lastPrice ?: 0.0
    AlertDialog(
      onDismissRequest = { showAlertDialog = false },
      containerColor = DarkNavySurface,
      title = { Text("Create Price Alert ($symbol)", color = TextPrimary) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Current Perp mark price: ${formatCryptoPrice(cur)}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
          OutlinedTextField(
            value = alertPriceInput,
            onValueChange = { alertPriceInput = it },
            label = { Text("Target Price (USDT)") },
            singleLine = true
          )
        }
      },
      confirmButton = {
        Button(onClick = {
          val target = alertPriceInput.toDoubleOrNull() ?: 0.0
          val cond = if (target >= cur) "ABOVE" else "BELOW"
          onCreateAlert(target, cond, "Created from $symbol Coin Detail")
          showAlertDialog = false
        }) { Text("Arm Alert") }
      },
      dismissButton = {
        TextButton(onClick = { showAlertDialog = false }) { Text("Cancel") }
      }
    )
  }
}
