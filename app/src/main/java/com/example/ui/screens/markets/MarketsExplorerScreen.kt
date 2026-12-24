package com.example.ui.screens.markets

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTickerEntity
import com.example.domain.AppStrings
import com.example.domain.ScannerCategory
import com.example.domain.formatCryptoPrice
import com.example.domain.formatSyncAgeLabel
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.LtrContent
import com.example.ui.components.StatusChip
import com.example.ui.components.ltrIsolate
import com.example.ui.components.GlassCard
import com.example.ui.components.LiveStreamPill
import com.example.ui.components.PriceFlashText
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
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
.background(CreamBackground)
  ) {
      // Premium hero header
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
            Column(modifier = Modifier.weight(1f)) {
              Text(strings.screenLiveMarkets, style = MaterialTheme.typography.headlineMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                "Binance USD-M • ${ltrIsolate(activeFeedHost)} (${combinedTickers.size} ${strings.tradingPerpetualsLabel})",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 2
              )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              LiveStreamPill(isWebSocketConnected, formatSyncAgeLabel(lastMarketSyncMs, nowMs))
              IconButton(
                onClick = onRefreshMarkets,
                modifier = Modifier.size(48.dp).testTag("refresh_markets_button")
              ) {
                Icon(Icons.Default.Refresh, contentDescription = strings.refreshMarketsLabel, tint = ElectricBlue)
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
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
          borderColor = LossCrimson.copy(alpha = 0.55f)
        ) {
          Text(
            text = lastFeedError,
            style = MaterialTheme.typography.bodyMedium,
            color = LossCrimson,
            modifier = Modifier.padding(16.dp)
          )
        }
      }

      // Premium search field
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.4f)
      ) {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          placeholder = { Text(strings.searchPairsHint.replace("{count}", combinedTickers.size.toString()), maxLines = 1) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("markets_search_input"),
          shape = RoundedCornerShape(18.dp)
        )
      }

      // Scanner category tabs
      Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = strings.scannerSyncLabel,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
          StatusChip(
            text = "${strings.activeLabel}: ${ScannerCategory.label(selectedTab, strings.isArabic)}",
            color = ProfitEmerald
          )
        }
        Spacer(modifier = Modifier.height(8.dp))
        SegmentedTabRow(
          options = listOf(
            ScannerCategory.ALL to ScannerCategory.label(ScannerCategory.ALL, strings.isArabic),
            ScannerCategory.FAV to ScannerCategory.label(ScannerCategory.FAV, strings.isArabic),
            ScannerCategory.GAINERS to ScannerCategory.label(ScannerCategory.GAINERS, strings.isArabic),
            ScannerCategory.LOSERS to ScannerCategory.label(ScannerCategory.LOSERS, strings.isArabic),
            ScannerCategory.HOT to ScannerCategory.label(ScannerCategory.HOT, strings.isArabic)
          ),
          selectedKey = selectedTab,
          onSelect = { onSelectScannerCategory(it) }
        )
      }

      // Sort chips
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.4f)
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(strings.sortLabel, style = MaterialTheme.typography.labelMedium, color = TextMuted, maxLines = 1)
          listOf("VOL" to strings.volume24Label, "CHG" to strings.change24Label, "PRICE" to strings.lastPriceLabel).forEach { (key, label) ->
            FilterChip(
              selected = sortBy == key,
              onClick = { sortBy = key },
              label = { Text(label, maxLines = 1) },
              modifier = Modifier.heightIn(min = 48.dp)
            )
          }
          Spacer(Modifier.width(4.dp))
          FilterChip(
            selected = showAllMode,
            onClick = { showAllMode = !showAllMode },
            label = { Text(if (showAllMode) "${strings.allPairsLabel} (${filtered.size})" else strings.perPageLabel, maxLines = 1) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("markets_pagination_mode_chip")
          )
        }
      }

      // Ticker list
      if (filtered.isEmpty()) {
        EmptyStatePanel(
          title = strings.noMatchingPairsTitle,
          subtitle = strings.noMatchingPairsSub,
          actionLabel = strings.refreshTickersLabel,
          onAction = onRefreshMarkets,
          modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
        )
      } else {
        val rangeEnd = (pageStartIndex + pagedItems.size).coerceAtMost(filtered.size)
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = strings.showingRangeLabel.replace("{from}", (pageStartIndex + 1).toString()).replace("{to}", rangeEnd.toString()).replace("{total}", filtered.size.toString()),
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
          )
          if (!showAllMode && totalPages > 1) {
            Text(
              text = strings.pageLabel.replace("{page}", safePage.toString()).replace("{pages}", totalPages.toString()),
              style = MaterialTheme.typography.labelSmall,
              color = ElectricBlue,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
          contentPadding = PaddingValues(bottom = 16.dp)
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
                  .heightIn(min = 64.dp)
                  .padding(horizontal = 12.dp, vertical = 10.dp)
                  .clickable { onOpenCoinDetail(ticker.symbol) }
                  .testTag("market_row_${ticker.symbol}"),
                contentAlignment = Alignment.Center
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  IconButton(
                    onClick = { onToggleFavorite(ticker.symbol) }
                  ) {
                    Icon(
                      imageVector = if (isFav) Icons.Filled.Star else Icons.Outlined.StarBorder,
                      contentDescription = "${strings.favoriteLabel} ${ticker.symbol}",
                      tint = if (isFav) GoldAccent else TextMuted,
                      modifier = Modifier.size(20.dp)
                    )
                  }
                  Column(modifier = Modifier.weight(1f)) {
                    LtrContent {
                      Text(
                        ticker.symbol,
                        style = MaterialTheme.typography.titleMedium.copy(
                          color = TextPrimary,
                          fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1,
                        softWrap = false
                      )
                    }
                    Text(
                      "${strings.volumeWordLabel} ${ltrIsolate(volText)} • H ${ltrIsolate(formatCryptoPrice(ticker.highPrice))}",
                      style = MaterialTheme.typography.labelSmall.copy(
                        color = TextMuted
                      ),
                      maxLines = 1
                    )
                  }
                  Column(horizontalAlignment = Alignment.End) {
                    val pxLabel = if (ticker.lastPrice > 0.0) formatCryptoPrice(ticker.lastPrice) else strings.listedLabel
                    PriceFlashText(ticker.lastPrice, pxLabel, style = MaterialTheme.typography.titleMedium)
                    StatusChip(
                      text = ltrIsolate("${if (isPos) "+" else ""}${"%.2f".format(ticker.priceChangePercent)}%"),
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
              .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            PremiumOutlinedButton(
              text = strings.prevPageLabel,
              onClick = { if (safePage > 1) currentPage = safePage - 1 },
              enabled = safePage > 1,
              modifier = Modifier.weight(1f)
            )
            PremiumOutlinedButton(
              text = "${strings.nextPageLabel} ($safePage/$totalPages)",
              onClick = { if (safePage < totalPages) currentPage = safePage + 1 },
              enabled = safePage < totalPages,
              modifier = Modifier.weight(1f)
            )
          }
        }
      }
  }
}

