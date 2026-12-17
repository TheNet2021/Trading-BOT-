package com.example.ui.screens.tools

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTickerEntity
import com.example.data.model.JournalEntry
import com.example.data.model.PriceAlert
import com.example.data.repository.FundingRateItem
import com.example.domain.AppStrings
import com.example.domain.CandleBar
import com.example.domain.IndicatorSnapshot
import com.example.domain.VolatilitySnapshot
import com.example.ui.CorrelationMatrixState
import com.example.ui.components.StatusPill
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

private data class ProToolMeta(
  val id: Int,
  val title: String,
  val category: String,
  val description: String
)

private val ALL_15_TOOLS = listOf(
  ProToolMeta(1, "Position Size Calculator", "RISK", "Size USD-M Futures orders strictly by % risk & stop-loss distance."),
  ProToolMeta(2, "Profit & Loss Calculator", "PNL", "Gross, fee-adjusted net profit and ROE% simulation."),
  ProToolMeta(3, "Risk / Reward Calculator", "RISK", "Compute R:R multiple and minimum break-even win rate."),
  ProToolMeta(4, "Compound Interest Simulator", "GROWTH", "Project multi-month equity compounding with deposits."),
  ProToolMeta(5, "Trading Fee Estimator", "FEES", "Calculate Binance USD-M Futures regular, VIP, and BNB-discount fees."),
  ProToolMeta(6, "Liquidation Price Estimator", "RISK", "Calculate exact USD-M Futures liquidation price by leverage."),
  ProToolMeta(7, "Break-Even Price Calculator", "FEES", "Exact exit price needed to cover entry & exit Futures fees."),
  ProToolMeta(8, "Fibonacci Retracement Tool", "LEVELS", "Compute 0.236–1.618 swing retracement & extension targets."),
  ProToolMeta(9, "Support & Resistance Analyzer", "LIVE", "Live structural pivots, Bollinger bands & VWAP from klines."),
  ProToolMeta(10, "Volatility Analyzer", "LIVE", "ATR-14, ATR%, BB Width & annualized realized volatility."),
  ProToolMeta(11, "Market Correlation Analyzer", "LIVE", "Pearson correlation matrix across live Binance watchlist pairs."),
  ProToolMeta(12, "Funding Rate Monitor", "LIVE", "Real-time Binance Perp funding rates & mark prices."),
  ProToolMeta(13, "Price Alert Manager", "ALERTS", "Create cloud-synced ABOVE/BELOW real-time price triggers."),
  ProToolMeta(14, "Economic & Session Calendar", "MACRO", "Live UTC Asia / London / NY Equity & 8h funding clocks."),
  ProToolMeta(15, "Trading Journal", "JOURNAL", "Record setups, psychology tags, outcomes & lessons.")
)

@Composable
fun ToolsHubScreen(
  selectedSymbol: String,
  selectedInterval: String,
  tickers: List<CachedTickerEntity>,
  candles: List<CandleBar>,
  indicatorSnapshot: IndicatorSnapshot?,
  volatilitySnapshot: VolatilitySnapshot?,
  correlationState: CorrelationMatrixState,
  fundingRates: List<FundingRateItem>,
  fundingRatesError: String?,
  alerts: List<PriceAlert>,
  journalEntries: List<JournalEntry>,
  watchlistPairs: List<String>,
  allocatedCapitalUsdt: Double,
  strings: AppStrings,
  onSelectSymbolAndInterval: (String, String) -> Unit,
  onFetchFundingRates: () -> Unit,
  onComputeCorrelation: (List<String>, String) -> Unit,
  onCreateAlert: (String, Double, String, String) -> Unit,
  onDeleteAlert: (String) -> Unit,
  onSaveJournal: (JournalEntry) -> Unit,
  onDeleteJournal: (String) -> Unit
) {
  var activeToolId by remember { mutableStateOf<Int?>(null) }
  var search by remember { mutableStateOf("") }

  val activeTicker = remember(tickers, selectedSymbol) { tickers.find { it.symbol == selectedSymbol } }
  val livePrice = activeTicker?.lastPrice ?: indicatorSnapshot?.lastPrice ?: candles.lastOrNull()?.close ?: 0.0
  val swingHigh = remember(candles) { candles.takeLast(48).maxOfOrNull { it.high } ?: livePrice * 1.05 }
  val swingLow = remember(candles) { candles.takeLast(48).minOfOrNull { it.low } ?: livePrice * 0.95 }

  if (activeToolId != null) {
    BackHandler { activeToolId = null }
    val tool = ALL_15_TOOLS.first { it.id == activeToolId }
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      item {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = { activeToolId = null }, modifier = Modifier.testTag("tool_back_btn")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "All Tools", tint = ElectricBlue)
          }
          Spacer(Modifier.width(4.dp))
          Column {
            Text(tool.title, style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Text("${selectedSymbol} • Perp Reference ${if (livePrice > 0) "$${"%.4f".format(livePrice)}" else "--"}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
          }
        }
      }
      item {
        when (tool.id) {
          1 -> PositionSizeToolCard(allocatedCapitalUsdt, livePrice)
          2 -> PnlCalculatorToolCard(livePrice)
          3 -> RiskRewardToolCard(livePrice)
          4 -> CompoundToolCard()
          5 -> TradingFeeToolCard()
          6 -> LiquidationEstimatorToolCard(livePrice)
          7 -> BreakEvenToolCard(livePrice)
          8 -> FibonacciToolCard(swingHigh, swingLow)
          9 -> SupportResistanceToolCard(selectedSymbol, selectedInterval, watchlistPairs, indicatorSnapshot, onSelectSymbolAndInterval)
          10 -> VolatilityAnalyzerToolCard(selectedSymbol, selectedInterval, watchlistPairs, volatilitySnapshot, onSelectSymbolAndInterval)
          11 -> CorrelationMatrixToolCard(watchlistPairs, selectedInterval, correlationState, onComputeCorrelation)
          12 -> FundingRateMonitorToolCard(fundingRates, fundingRatesError, onFetchFundingRates)
          13 -> PriceAlertManagerToolCard(selectedSymbol, livePrice, watchlistPairs, alerts, onCreateAlert, onDeleteAlert)
          14 -> EconomicSessionCalendarToolCard()
          15 -> TradingJournalToolCard(selectedSymbol, journalEntries, onSaveJournal, onDeleteJournal)
        }
      }
    }
  } else {
    val filtered = remember(search) {
      val q = search.trim()
      if (q.isBlank()) ALL_15_TOOLS
      else ALL_15_TOOLS.filter { it.title.contains(q, ignoreCase = true) || it.category.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true) }
    }
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      item {
        Column {
          Text(strings.screenTools, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
          Text("15 functional quantitative calculators, live analyzers, alerts & trading journal.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        }
      }
      item {
        OutlinedTextField(
          value = search,
          onValueChange = { search = it },
          leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
          placeholder = { Text("Search 15 trading tools...") },
          singleLine = true,
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth().testTag("tools_search_input")
        )
      }
      items(filtered, key = { it.id }) { item ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DarkNavySurface)
            .border(1.dp, CardBorderNavy, RoundedCornerShape(16.dp))
            .clickable { activeToolId = item.id }
            .padding(14.dp)
            .testTag("open_tool_${item.id}"),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${item.id}. ${item.title}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = TextPrimary)
            Text(item.description, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
          }
          Spacer(Modifier.width(8.dp))
          StatusPill(item.category, if (item.category == "LIVE") ElectricBlue else ElectricPurple)
        }
      }
    }
  }
}
