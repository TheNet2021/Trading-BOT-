package com.example.ui.screens.markets

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.fastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import com.example.domain.AppStrings
import com.example.domain.ScannerCategory
import com.example.domain.formatCryptoPrice
import com.example.domain.formatSyncAgeLabel
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.LiveStreamPill
import com.example.ui.components.PriceFlashText
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.PremiumOutlinedButton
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
import kotlinx.coroutines.delay

@Composable
fun MarketsExplorerScreen(
  tickers: List<CachedTickerEntity>,
  explorerTickers: List<CachedTickerEntity>,
  watchlistPairs: List<String>,
  activeFeedHost: String,
  lastFeedError: String?,
  lastMarketSyncMs: Long,
  isWebSocketConnected: Boolean,
  strings: AppStrings,
  scannerCategory: String = ScannerCategory.FAV,
  onSelectScannerCategory: (String) -> Unit = {},
  onToggleFavorite: (String) -> Unit,
  onOpenCoinDetail: (String) -> Unit,
  onRefreshMarkets: () -> Unit
) {
  var searchQuery by remember { mutableStateOf("") }
  val selectedTab = remember(scannerCategory) { ScannerCategory.normalize(scannerCategory) }
  var sortBy by remember { mutableStateOf("VOL") }
  var showAllMode by remember { mutableStateOf(false) }
  var currentPage by remember { mutableIntStateOf(1) }
  val pageSize = 50
  var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(Unit) {
    while (true) {
      nowMs = System.currentTimeMillis()
      delay(1000L)
    }
  }

  LaunchedEffect(searchQuery, selectedTab, sortBy, showAllMode) {
    currentPage = 1
  }

  val combinedTickers = remember(tickers, explorerTickers) {
    val map = linkedMapOf<String, CachedTickerEntity>()
    tickers.forEach { map[it.symbol] = it }
    explorerTickers.forEach { existing ->
      val cur = map[existing.symbol]
      if (cur == null || existing.updatedAtMs > cur.updatedAtMs) {
        map[existing.symbol] = existing
      }
    }
    map.values.toList()
  }

  val filtered = remember(combinedTickers, searchQuery, selectedTab, sortBy, watchlistPairs) {
    val q = searchQuery.trim().uppercase()
    val step1 = combinedTickers.filter { t ->
      q.isBlank() || t.symbol.contains(q)
    }
    val step2 = when (selectedTab) {
      ScannerCategory.FAV -> step1.filter { it.symbol in watchlistPairs }
      ScannerCategory.GAINERS -> step1.filter { it.priceChangePercent > 0 }.sortedByDescending { it.priceChangePercent }
      ScannerCategory.LOSERS -> step1.filter { it.priceChangePercent < 0 }.sortedBy { it.priceChangePercent }
      ScannerCategory.HOT -> step1.sortedByDescending { kotlin.math.abs(it.priceChangePercent) * kotlin.math.ln(it.quoteVolume.coerceAtLeast(10.0)) }
      else -> step1
    }
    when {
      selectedTab in listOf(ScannerCategory.GAINERS, ScannerCategory.LOSERS, ScannerCategory.HOT) -> step2
      sortBy == "CHG" -> step2.sortedByDescending { it.priceChangePercent }
      sortBy == "PRICE" -> step2.sortedByDescending { it.lastPrice }
      else -> step2.sortedByDescending { it.quoteVolume }
    }
  }

  val totalPages = if (showAllMode || filtered.isEmpty()) 1 else ((filtered.size + pageSize - 1) / pageSize).coerceAtLeast(1)
  val safePage = currentPage.coerceIn(1, totalPages)
  val pageStartIndex = if (showAllMode) 0 else (safePage - 1) * pageSize
  val pagedItems = remember(filtered, showAllMode, safePage) {
    if (showAllMode) filtered
    else filtered.drop(pageStartIndex).take(pageSize)
  }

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
  ) {
    Box(modifier = Modifier.fillMaxWidth()) {
      // Premium hero header
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, top = 24.dp, bottom = 12.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.5f),
        glowColor = ElectricPurple.copy(alpha = 0.15f)
      ) {
        Column(modifier = Modifier.padding(20.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column {
              Text(strings.screenLiveMarkets, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                "Binance USD-M Futures • $activeFeedHost (${combinedTickers.size} TRADING perpetuals)",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
              )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              LiveStreamPill(isWebSocketConnected, formatSyncAgeLabel(lastMarketSyncMs, nowMs))
              IconButton(
                onClick = onRefreshMarkets,
                modifier = Modifier.size(48.dp).testTag("refresh_markets_button")
              ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh Markets", tint = ElectricBlue)
              }
            }
          }
        }
      }

      // Feed error banner
      if (!lastFeedError.isNullOrBlank()) {
        GlassCard(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, bottom = 12.dp),
          borderColor = LossCrimson.copy(alpha = 0.55f)
        ) {
          Text(lastFeedError, style = MaterialTheme.typography.bodyMedium, color = LossCrimson)
            .padding(16.dp)
        }
      }

      // Premium search field
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, bottom = 12.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.4f)
      ) {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          placeholder = { Text("Search all ${combinedTickers.size} pairs (BTC, TRX, HOME, SOL...)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("markets_search_input"),
          shape = RoundedCornerShape(14.dp)
        )
      }

      // Scanner category tabs
      Column(modifier = Modifier.padding(horizontal = 16.dp, bottom = 12.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "AI Engine Scanner Sync:",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
          StatusPill(
            text = "ACTIVE: ${ScannerCategory.label(selectedTab, strings.isArabic).uppercase()}",
            color = ProfitEmerald
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        SegmentedTabRow(
          options = listOf(
            ScannerCategory.ALL to "All",
            ScannerCategory.FAV to "Favorites",
            ScannerCategory.GAINERS to "Gainers",
            ScannerCategory.LOSERS to "Losers",
            ScannerCategory.HOT to "Hot"
          ),
          selectedKey = selectedTab,
          onSelect = { onSelectScannerCategory(it) }
        )
      }

      // Sort chips
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, bottom = 16.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.4f)
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("Sort:", style = MaterialTheme.typography.labelMedium, color = TextMuted)
          listOf("VOL" to "24h Volume", "CHG" to "24h %", "PRICE" to "Last Price").forEach { (key, label) ->
            FilterChip(
              selected = sortBy == key,
              onClick = { sortBy = key },
              label = { Text(label) }
            )
          }
          Spacer(Modifier.width(4.dp))
          FilterChip(
            selected = showAllMode,
            onClick = { showAllMode = !showAllMode },
            label = { Text(if (showAllMode) "All (${filtered.size})" else "50 / Page") },
            modifier = Modifier.testTag("markets_pagination_mode_chip")
          )
        }
      }

      // Ticker list
      if (filtered.isEmpty()) {
        EmptyStatePanel(
          title = "No matching Binance USD-M Futures pairs",
          subtitle = "Adjust your search filter or refresh live market data.",
          actionLabel = "Refresh Live Tickers",
          onAction = onRefreshMarkets,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, bottom = 24.dp)
        )
      } else {
        val rangeEnd = (pageStartIndex + pagedItems.size).coerceAtMost(filtered.size)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "Showing ${pageStartIndex + 1}–$rangeEnd of ${filtered.size} perpetuals",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
          )
          if (!showAllMode && totalPages > 1) {
            Text(
              text = "Page $safePage / $totalPages",
              style = MaterialTheme.typography.labelSmall,
              color = ElectricBlue,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, bottom = 24.dp),
          contentPadding = PaddingValues(0)
        ) {
          items(pagedItems, key = { it.symbol }) { ticker ->
            val isFav = ticker.symbol in watchlistPairs
            val isPos = ticker.priceChangePercent >= 0
            val volText = when {
              ticker.quoteVolume >= 1_000_000.0 -> "$${"%.1f".format(ticker.quoteVolume / 1_000_000.0)}M"
              ticker.quoteVolume >= 1_000.0 -> "$${"%.0f".format(ticker.quoteVolume / 1_000.0)}K"
              else -> "$${"%.0f".format(ticker.quoteVolume)}"
            }
            GlassCard(
              modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
              borderColor = CardBorderNavy.copy(alpha = 0.4f)
            ) {
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 16.dp, vertical = 12.dp)
                  .clickable { onOpenCoinDetail(ticker.symbol) }
                  .testTag("market_row_${ticker.symbol}"),
                contentAlignment = Alignment.CenterVertically
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                  IconButton(
                    onClick = { onToggleFavorite(ticker.symbol) },
                    modifier = Modifier.size(44.dp)
                  ) {
                    Icon(
                      imageVector = if (isFav) Icons.Filled.Star else Icons.Outlined.StarBorder,
                      contentDescription = "Favorite ${ticker.symbol}",
                      tint = if (isFav) WarningAmber else TextMuted,
                      modifier = Modifier.size(20.dp)
                    )
                  }
                  Column {
                    Text(
                      ticker.symbol,
                      style = MaterialTheme.typography.titleMedium.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                      )
                    )
                    Text(
                      "Vol $volText • H ${formatCryptoPrice(ticker.highPrice)}",
                      style = MaterialTheme.typography.labelSmall.copy(
                        color = TextMuted
                      )
                    )
                  }
                  Spacer(modifier = Modifier.weight(1f))
                  Column(horizontalAlignment = Alignment.End) {
                    val pxLabel = if (ticker.lastPrice > 0.0) formatCryptoPrice(ticker.lastPrice) else "LISTED"
                    PriceFlashText(ticker.lastPrice, pxLabel, style = MaterialTheme.typography.titleMedium)
                    StatusPill(
                      text = "${if (isPos) "+" else ""}${"%.2f".format(ticker.priceChangePercent)}%",
                      color = if (isPos) ProfitEmerald else LossCrimson
                    )
                  }
                }
              }
            }
          }
        }

        if (!showAllMode && totalPages > 1) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            PremiumOutlinedButton(
              text = "Prev Page",
              onClick = { if (safePage > 1) currentPage = safePage - 1 },
              enabled = safePage > 1
            )
            PremiumOutlinedButton(
              text = "Next Page ($safePage/$totalPages)",
              onClick = { if (safePage < totalPages) currentPage = safePage + 1 },
              enabled = safePage < totalPages
            )
          }
        }
      }
    }
  }
}

