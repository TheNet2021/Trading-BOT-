package com.example.ui.screens.markets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlert
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTickerEntity
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.domain.VolatilitySnapshot
import com.example.domain.formatCryptoPrice
import com.example.ui.components.GlassCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.PriceFlashText
import com.example.ui.components.ProCandlestickChart
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.GlassSurfaceStrong
import com.example.ui.theme.LocalNemotradeAccents
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.ObsidianSurface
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

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          colors = listOf(
            ObsidianSurface,
            DarkNavySurface,
            MidnightNavy
          )
        )
      )
      .verticalScroll(rememberScrollState())
  ) {
      // Premium header
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 12.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.5f),
        glowColor = ElectricPurple.copy(alpha = 0.15f)
      ) {
        Column(modifier = Modifier.padding(20.dp)) {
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
            Spacer(modifier = Modifier.height(16.dp))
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

      // Premium chart container
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.5f),
        glowColor = ElectricBlue.copy(alpha = 0.1f)
      ) {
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
          chartHeight = 300.dp
        )
      }

      // Premium telemetry panel
      if (indicatorSnapshot != null) {
        GlassCard(
          modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
          borderColor = CardBorderNavy.copy(alpha = 0.5f)
        ) {
          Column(modifier = Modifier.padding(20.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text("Quantitative Telemetry", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
              StatusPill("${indicatorSnapshot.trendBias} (${com.example.domain.formatScoreDisplay(indicatorSnapshot.quantScore)})", if (indicatorSnapshot.quantScore >= 0.0) ProfitEmerald else LossCrimson)
            }
            Spacer(modifier = Modifier.height(16.dp))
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

      // Premium action buttons
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        PremiumButton(
          text = "Trade $symbol Futures",
          onClick = onOpenTradeTerminal,
          modifier = Modifier.weight(1f).height(52.dp),
          accentColor = ProfitEmerald
        )
        PremiumOutlinedButton(
          text = "AI Breakdown",
          onClick = onAskAiAboutCoin,
          modifier = Modifier.weight(1f).height(52.dp),
          leadingIcon = Icons.Default.Psychology,
          accentColor = ElectricPurple
        )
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
          PremiumTextField(
            label = "Target Price (USDT)",
            value = alertPriceInput,
            onValueChange = { alertPriceInput = it }
          )
        }
      },
      confirmButton = {
        PremiumButton(
          text = "Arm Alert",
          onClick = {
            val target = alertPriceInput.toDoubleOrNull() ?: 0.0
            val cond = if (target >= cur) "ABOVE" else "BELOW"
            onCreateAlert(target, cond, "Created from $symbol Coin Detail")
            showAlertDialog = false
          },
          accentColor = ProfitEmerald
        )
      },
      dismissButton = {
        TextButton(onClick = { showAlertDialog = false }) { Text("Cancel") }
      }
    )
  }
}