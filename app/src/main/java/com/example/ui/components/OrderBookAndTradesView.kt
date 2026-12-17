package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.repository.OrderBookLevel
import com.example.data.repository.OrderBookSnapshot
import com.example.data.repository.PublicMarketTrade
import com.example.domain.formatCryptoPrice
import com.example.domain.formatLiveClock
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.LossCrimsonBg
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.ProfitEmeraldBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun OrderBookAndTradesPanel(
  orderBook: OrderBookSnapshot?,
  recentTrades: List<PublicMarketTrade>,
  onPickPrice: (Double) -> Unit
) {
  var selectedTab by remember { mutableStateOf("BOOK") }

  TerminalCard(padding = 12.dp) {
    SegmentedTabRow(
      options = listOf("BOOK" to "Order Book", "TRADES" to "Market Trades"),
      selectedKey = selectedTab,
      onSelect = { selectedTab = it }
    )

    if (selectedTab == "BOOK") {
      if (orderBook == null || (orderBook.bids.isEmpty() && orderBook.asks.isEmpty())) {
        Text("Loading real-time Binance USD-M Futures depth...", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
      } else {
        val topAsks = orderBook.asks.take(8).reversed()
        val topBids = orderBook.bids.take(8)
        val maxCum = maxOf(
          topAsks.maxOfOrNull { it.cumulativeQty } ?: 1.0,
          topBids.maxOfOrNull { it.cumulativeQty } ?: 1.0,
          1e-9
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text("Bid Qty", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Text("Spread ${"%.3f".format(orderBook.spreadPct)}%", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          Text("Ask Qty", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            topBids.forEach { lvl ->
              DepthBookRow(lvl, maxCum, isBid = true, onClick = { onPickPrice(lvl.price) })
            }
          }
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            orderBook.asks.take(8).forEach { lvl ->
              DepthBookRow(lvl, maxCum, isBid = false, onClick = { onPickPrice(lvl.price) })
            }
          }
        }
      }
    } else {
      if (recentTrades.isEmpty()) {
        Text("Loading recent Futures fills...", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
      } else {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text("Price", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Text("Amount", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Text("Time", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          recentTrades.take(14).forEach { tr ->
            val col = if (tr.isSellInitiated) LossCrimson else ProfitEmerald
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .clickable { onPickPrice(tr.price) }
                .padding(vertical = 2.dp),
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Text(formatCryptoPrice(tr.price), style = MaterialTheme.typography.labelSmall, color = col, fontWeight = FontWeight.SemiBold)
              Text("%.4f".format(tr.quantity), style = MaterialTheme.typography.labelSmall, color = TextPrimary)
              Text(formatLiveClock(tr.timeMs), style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun DepthBookRow(
  level: OrderBookLevel,
  maxCum: Double,
  isBid: Boolean,
  onClick: () -> Unit
) {
  val fillRatio = (level.cumulativeQty / maxCum).toFloat().coerceIn(0.06f, 1f)
  val bgColor = if (isBid) ProfitEmeraldBg else LossCrimsonBg
  val txtColor = if (isBid) ProfitEmerald else LossCrimson
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(24.dp)
      .clip(RoundedCornerShape(5.dp))
      .background(ObsidianSurface)
      .clickable(onClick = onClick)
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth(fillRatio)
        .height(24.dp)
        .align(if (isBid) Alignment.CenterEnd else Alignment.CenterStart)
        .background(bgColor.copy(alpha = 0.72f))
    )
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .align(Alignment.Center)
        .padding(horizontal = 6.dp),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      if (isBid) {
        Text("%.3f".format(level.quantity), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(formatCryptoPrice(level.price), style = MaterialTheme.typography.labelSmall, color = txtColor, fontWeight = FontWeight.SemiBold)
      } else {
        Text(formatCryptoPrice(level.price), style = MaterialTheme.typography.labelSmall, color = txtColor, fontWeight = FontWeight.SemiBold)
        Text("%.3f".format(level.quantity), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
      }
    }
  }
}
