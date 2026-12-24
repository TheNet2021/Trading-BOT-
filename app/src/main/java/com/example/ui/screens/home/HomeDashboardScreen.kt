package com.example.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import com.example.data.local.DashboardWidgetIds
import com.example.data.model.AiConfig
import com.example.data.model.AiDecisionLog
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.OpenOrder
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.model.UserProfile
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.EligibilityReportDto
import com.example.data.remote.RankedSelectionReportDto
import com.example.domain.AppStrings
import com.example.domain.LiveEngineEvent
import com.example.domain.ScannerCategory
import com.example.domain.SelfDiagnosisUiModel
import com.example.domain.formatCryptoPrice
import com.example.domain.formatSyncAgeLabel
import com.example.ui.components.AnimatedNumberText
import com.example.ui.components.EmeraldHeroCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GradientButton
import com.example.ui.components.LtrContent
import com.example.ui.components.RiskMeter
import com.example.ui.components.Sparkline
import com.example.ui.components.StatusChip
import com.example.ui.components.ltrIsolate
import com.example.ui.components.LiveStreamPill
import com.example.ui.components.OrderEligibilityPanel
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PriceFlashText
import com.example.ui.components.RankedCandidatesPanel
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SelfDiagnosisCard
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.GoldGradient
import com.example.ui.theme.InkGreen
import com.example.ui.theme.OnGold
import com.example.ui.theme.OnHeroGold
import com.example.ui.theme.OnHeroMuted
import com.example.ui.theme.OnHeroText
import com.example.ui.theme.DarkNavySurface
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
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
fun HomeDashboardScreen(
  profile: UserProfile,
  tradingConfig: TradingConfig,
  aiConfig: AiConfig,
  engineState: EngineState,
  binanceStatus: BinanceStatus,
  positions: List<SpotPosition>,
  openOrders: List<OpenOrder>,
  trades: List<TradeRecord>,
  decisions: List<AiDecisionLog>,
  tickers: List<CachedTickerEntity>,
  realBinanceFreeUsdt: Double,
  realBinanceEquityUsdt: Double,
  lastMarketSyncMs: Long,
  isWebSocketConnected: Boolean,
  workerLatencyMs: Long,
  liveFuturesPositions: List<BinanceFuturesPositionDto>,
  currencyDisplay: String,
  widgetOrder: List<String>,
  hiddenWidgets: Set<String>,
  isBusy: Boolean,
  strings: AppStrings,
  keepTrackingEnabled: Boolean,
  scanAllMarkets: Boolean,
  scannerCategory: String,
  selfDiagnosis: SelfDiagnosisUiModel?,
  liveEnginePhase: String,
  liveActivityFeed: List<LiveEngineEvent>,
  lastScannedMarketsCount: Int,
  eligibilityReport: EligibilityReportDto?,
  rankedSelection: RankedSelectionReportDto?,
  onStartAi: () -> Unit,
  onStopAi: () -> Unit,
  onEmergencyStop: () -> Unit,
  onSelectMode: (String) -> Unit,
  onSelectLeverage: (Int) -> Unit,
  onToggleNoLeverageMode: (Boolean) -> Unit,
  onToggleKeepTracking: (Boolean) -> Unit,
  onToggleScanAllMarkets: (Boolean) -> Unit,
  onSelectScannerCategory: (String) -> Unit,
  onFixDiagnosis: (SelfDiagnosisUiModel) -> Unit,
  onAnalyzeNow: () -> Unit,
  onCheckEligibility: () -> Unit,
  onSyncRealCapital: () -> Unit,
  onResetCapital: () -> Unit,
  onOpenCoinDetail: (String) -> Unit,
  onNavigateRoute: (String) -> Unit,
  onMoveWidget: (String, Boolean) -> Unit,
  onToggleWidget: (String) -> Unit
) {
  var showCustomizeDialog by remember { mutableStateOf(false) }
  var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(Unit) {
    while (true) {
      nowMs = System.currentTimeMillis()
      delay(1000L)
    }
  }

  val openPositions = remember(positions) { positions.filter { it.status == "OPEN" } }
  val activeLivePositions = remember(liveFuturesPositions) {
    liveFuturesPositions.filter { abs(it.positionAmt) > 0.0 }
  }
  val isRunning = engineState.status == "RUNNING"
  val isHalted = engineState.status == "EMERGENCY_HALT"
  val effectiveLev = if (tradingConfig.noLeverageMode) 1 else tradingConfig.futuresLeverage.toInt().coerceIn(1, 20)
  val unrealizedPnl = remember(binanceStatus.connected, activeLivePositions, openPositions) {
    if (binanceStatus.connected && activeLivePositions.isNotEmpty()) {
      activeLivePositions.sumOf { it.unrealizedProfit }
    } else {
      openPositions.sumOf { it.unrealizedPnlUsdt }
    }
  }
  val displayBalance = if (binanceStatus.connected && realBinanceEquityUsdt > 0.0) {
    realBinanceEquityUsdt
  } else {
    tradingConfig.allocatedCapitalUsdt + unrealizedPnl
  }
  val displayFreeUsdt = if (binanceStatus.connected) {
    realBinanceFreeUsdt
  } else {
    (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)
  }

  val realizedCurve = remember(trades) {
    val closed = trades
      .filter { it.realizedPnlUsdt != 0.0 }
      .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
    var running = 0.0
    listOf(0.0) + closed.map { running += it.realizedPnlUsdt; running }
  }

  val orderedWidgets = remember(widgetOrder) {
    if (widgetOrder.isEmpty()) DashboardWidgetIds.DEFAULT_ORDER
    else (widgetOrder + DashboardWidgetIds.DEFAULT_ORDER).distinct()
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = strings.screenDashboard,
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            LiveStreamPill(isWebSocketConnected, formatSyncAgeLabel(lastMarketSyncMs, nowMs))
            if (workerLatencyMs > 0L) {
              Text("${workerLatencyMs}ms", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            }
          }
        }
        IconButton(
          onClick = { showCustomizeDialog = true },
          modifier = Modifier.minimumInteractiveComponentSize().testTag("home_customize_widgets_button")
        ) {
          Icon(
            imageVector = Icons.Default.DashboardCustomize,
            contentDescription = strings.customizeWidgetsLabel,
            tint = ElectricBlue
          )
        }
      }
    }

    if (selfDiagnosis != null) {
      item {
        SelfDiagnosisCard(
          strings = strings,
          diagnosis = selfDiagnosis,
          onFixAction = onFixDiagnosis
        )
      }
    }

    orderedWidgets.forEach { widgetId ->
      if (widgetId in hiddenWidgets) return@forEach
      when (widgetId) {
        DashboardWidgetIds.BALANCE -> {
          item(key = "widget_$widgetId") {
            EmeraldHeroCard {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = if (binanceStatus.connected) {
                      "${strings.futuresEquityLabel} (${ltrIsolate(binanceStatus.environment)} • ${ltrIsolate(currencyDisplay)})"
                    } else {
                      "${strings.allocatedCapital} (${ltrIsolate(currencyDisplay)})"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = OnHeroMuted,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                  )
                  AnimatedNumberText(
                    value = displayBalance,
                    format = { v -> "$" + "%,.2f".format(v) },
                    color = OnHeroText,
                    style = MaterialTheme.typography.displaySmall
                  )
                  Text(
                    text = strings.balanceHeroHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = OnHeroMuted,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                  )
                }
                StatusChip(
                  text = ltrIsolate("${effectiveLev}x") + " • " + when (tradingConfig.tradingMode) {
                    "LIVE" -> strings.modeLive
                    "TESTNET" -> strings.modeTestnet
                    else -> strings.modePaper
                  },
                  color = OnHeroGold
                )
              }

              if (realizedCurve.size >= 3) {
                Sparkline(
                  points = realizedCurve,
                  lineColor = OnHeroGold,
                  height = 46.dp
                )
              }

              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HeroMiniMetric(
                  label = strings.availableMarginLabel,
                  value = "$" + "%,.2f".format(displayFreeUsdt),
                  modifier = Modifier.weight(1f)
                )
                HeroMiniMetric(
                  label = strings.dailyPnl,
                  value = (if (engineState.dailyPnlUsdt >= 0) "+" else "") + "%.2f".format(engineState.dailyPnlUsdt),
                  valueColor = if (engineState.dailyPnlUsdt >= 0) OnHeroGold else androidx.compose.ui.graphics.Color(0xFFFFB3BC),
                  modifier = Modifier.weight(1f)
                )
                HeroMiniMetric(
                  label = strings.totalPnl,
                  value = (if (engineState.totalRealizedPnlUsdt >= 0) "+" else "") + "%.2f".format(engineState.totalRealizedPnlUsdt),
                  valueColor = if (engineState.totalRealizedPnlUsdt >= 0) OnHeroGold else androidx.compose.ui.graphics.Color(0xFFFFB3BC),
                  modifier = Modifier.weight(1f)
                )
              }

              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (binanceStatus.connected) {
                  GradientButton(
                    text = strings.syncRealCapitalLabel,
                    onClick = onSyncRealCapital,
                    enabled = !isBusy,
                    gradient = GoldGradient,
                    contentColor = OnGold,
                    leadingIcon = Icons.Default.Sync,
                    modifier = Modifier.weight(1f).testTag("home_sync_capital_btn")
                  )
                } else {
                  GradientButton(
                    text = strings.linkBinanceLabel,
                    onClick = { onNavigateRoute("binance") },
                    gradient = GoldGradient,
                    contentColor = OnGold,
                    modifier = Modifier.weight(1f).testTag("home_link_binance_btn")
                  )
                }
                GradientButton(
                  text = strings.capitalConfigLabel,
                  onClick = { onNavigateRoute("capital") },
                  gradient = androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(
                      androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f),
                      androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f)
                    )
                  ),
                  contentColor = OnHeroText,
                  modifier = Modifier.weight(1f).testTag("home_capital_config_btn")
                )
              }
            }
          }
        }

        DashboardWidgetIds.ENGINE_STATUS -> {
          item(key = "widget_$widgetId") {
            val statusColor = when {
              isHalted -> LossCrimson
              isRunning -> ProfitEmerald
              else -> WarningAmber
            }
            TerminalCard(borderColor = statusColor.copy(alpha = 0.5f)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(strings.aiEngineTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
                  Text(
                    text = "${strings.stageLabel}: ${ltrIsolate(liveEnginePhase)} • ${strings.modelLabel}: ${ltrIsolate(aiConfig.modelId)} • ${strings.scannedLabel}: ${ltrIsolate(lastScannedMarketsCount.toString())}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectricBlue
                  )
                }
                StatusPill(
                  text = when {
                    isHalted -> strings.engineHalted
                    isRunning -> strings.engineRunning
                    else -> strings.engineStopped
                  },
                  color = statusColor
                )
              }

              Text(
                text = engineState.lastActionSummary,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
              )

              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PremiumButton(
                  text = if (isRunning) strings.stopAi else strings.startAi,
                  onClick = { if (isRunning) onStopAi() else onStartAi() },
                  enabled = !isBusy || isRunning,
                  leadingIcon = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                  accentColor = if (isRunning) WarningAmber else ProfitEmerald,
                  modifier = Modifier.weight(1f).testTag("home_start_stop_ai_btn")
                )
                PremiumOutlinedButton(
                  text = strings.emergencyStop,
                  onClick = onEmergencyStop,
                  leadingIcon = Icons.Default.Warning,
                  accentColor = LossCrimson,
                  modifier = Modifier.weight(1f).testTag("home_emergency_stop_btn")
                )
              }

              // Execution mode selector
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                listOf("PAPER" to strings.modePaper, "TESTNET" to strings.modeTestnet, "LIVE" to strings.modeLive).forEach { (modeKey, modeLabel) ->
                  val locked = modeKey == "LIVE" && !profile.liveModeUnlocked
                  FilterChip(
                    selected = tradingConfig.tradingMode == modeKey,
                    onClick = {
                      if (locked) onNavigateRoute("capital") else onSelectMode(modeKey)
                    },
                    label = { Text(if (locked) "$modeLabel (${strings.lockedSuffix})" else modeLabel, maxLines = 1) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("home_mode_chip_${modeKey.lowercase()}")
                  )
                }
              }

              // Leverage & No-Leverage sync
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = if (tradingConfig.noLeverageMode) strings.noLeverageModeLabel else "${strings.leverageLabel} (${ltrIsolate(effectiveLev.toString() + "x")})",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                  )
                  Text(
                    text = strings.leverageSyncedNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                  )
                }
                Switch(
                  checked = tradingConfig.noLeverageMode,
                  onCheckedChange = onToggleNoLeverageMode,
                  modifier = Modifier.testTag("home_no_leverage_switch")
                )
              }

              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                listOf(1, 3, 5, 10, 20).forEach { lev ->
                  FilterChip(
                    selected = effectiveLev == lev,
                    enabled = !tradingConfig.noLeverageMode || lev == 1,
                    onClick = { onSelectLeverage(lev) },
                    label = { LtrContent { Text("${lev}x", maxLines = 1, softWrap = false) } },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("home_lev_chip_${lev}x")
                  )
                }
              }

              RiskMeter(
                fraction = effectiveLev / 20f,
                label = strings.riskLabel + " • " + strings.leverageLabel,
                valueLabel = effectiveLev.toString() + "x / 20x"
              )

              // Scanner category & Keep Tracking sync
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(strings.keepTrackingLabel, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                  Text(
                    text = if (keepTrackingEnabled) strings.breakevenActiveLabel else strings.pausedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (keepTrackingEnabled) ProfitEmerald else TextMuted
                  )
                }
                Switch(
                  checked = keepTrackingEnabled,
                  onCheckedChange = onToggleKeepTracking,
                  modifier = Modifier.testTag("home_keep_tracking_switch")
                )
              }

              val normCat = ScannerCategory.normalize(scannerCategory, scanAllMarkets)
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                ScannerCategory.ALL_CATEGORIES.forEach { cat ->
                  FilterChip(
                    selected = normCat == cat,
                    onClick = {
                      onSelectScannerCategory(cat)
                      onToggleScanAllMarkets(cat != ScannerCategory.FAV)
                    },
                    label = { Text(ScannerCategory.label(cat, strings.isArabic)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("home_scanner_cat_${cat.lowercase()}")
                  )
                }
              }
            }
          }
        }

        DashboardWidgetIds.POSITIONS_ORDERS -> {
          item(key = "widget_$widgetId") {
            TerminalCard {
              SectionHeaderRow(
                title = strings.positionsAndOrdersLabel,
                subtitle = "${activeLivePositions.size + openPositions.size} ${strings.positionsWord} • ${openOrders.size} ${strings.ordersWord}",
                actionLabel = strings.navPortfolio,
                onAction = { onNavigateRoute("portfolio") }
              )
              if (activeLivePositions.isEmpty() && openPositions.isEmpty() && openOrders.isEmpty()) {
                EmptyStatePanel(
                  title = strings.noPositionsTitle,
                  subtitle = strings.noPositionsSub,
                  actionLabel = strings.openTradeTerminalLabel,
                  onAction = { onNavigateRoute("trade") }
                )
              } else {
                activeLivePositions.forEach { fp ->
                  val pnlPos = fp.unrealizedProfit >= 0.0
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .clip(RoundedCornerShape(16.dp))
                      .background(ObsidianSurface)
                      .border(1.dp, (if (pnlPos) ProfitEmerald else LossCrimson).copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                      .clickable { onOpenCoinDetail(fp.symbol) }
                      .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Column {
                      Text("${fp.symbol} (${fp.positionSide} ${fp.leverage}x LIVE)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                      Text("${strings.qtyLabel} ${ltrIsolate("%.4f".format(fp.positionAmt))} • ${strings.entryLabel} ${ltrIsolate(formatCryptoPrice(fp.entryPrice))}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    }
                    StatusPill(
                      text = "${if (pnlPos) "+" else ""}${"%.2f".format(fp.unrealizedProfit)} USDT",
                      color = if (pnlPos) ProfitEmerald else LossCrimson
                    )
                  }
                }
                openPositions.forEach { pos ->
                  val pnlPos = pos.unrealizedPnlUsdt >= 0.0
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .clip(RoundedCornerShape(16.dp))
                      .background(ObsidianSurface)
                      .border(1.dp, (if (pnlPos) ProfitEmerald else LossCrimson).copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                      .clickable { onOpenCoinDetail(pos.symbol) }
                      .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Column {
                      Text("${pos.symbol} (${pos.positionSide} ${pos.leverage}x • ${pos.mode})", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                      Text("SL ${ltrIsolate(formatCryptoPrice(pos.stopLoss))} • TP ${ltrIsolate(formatCryptoPrice(pos.takeProfit))}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    }
                    StatusPill(
                      text = "${if (pnlPos) "+" else ""}${"%.2f".format(pos.unrealizedPnlUsdt)} USDT",
                      color = if (pnlPos) ProfitEmerald else LossCrimson
                    )
                  }
                }
                openOrders.take(4).forEach { ord ->
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .clip(RoundedCornerShape(16.dp))
                      .background(ElevatedNavySurface)
                      .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Column {
                      Text("${ord.symbol} • ${ord.side} ${ord.orderType}", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                      Text("${strings.qtyLabel} ${ltrIsolate("%.4f".format(ord.quantity))} • ${ltrIsolate(formatCryptoPrice(ord.limitPrice.takeIf { it > 0.0 } ?: ord.stopPrice))}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    }
                    StatusPill(ord.status, ElectricBlue)
                  }
                }
              }
            }
          }
        }

        DashboardWidgetIds.MARKET_OVERVIEW -> {
          item(key = "widget_$widgetId") {
            val watchlistTickers = remember(tickers, tradingConfig.watchlistPairs) {
              val favs = tickers.filter { it.symbol in tradingConfig.watchlistPairs }
              (favs.ifEmpty { tickers.sortedByDescending { it.quoteVolume } }).take(6)
            }
            TerminalCard {
              SectionHeaderRow(
                title = strings.screenLiveMarkets,
                subtitle = if (tradingConfig.watchlistPairs.isNotEmpty()) {
                  "${tradingConfig.watchlistPairs.size} ${strings.watchlistPairsLabel} • ${tickers.size} ${strings.syncedPairsLabel}"
                } else {
                  "${tickers.size} ${strings.syncedPairsLabel}"
                },
                actionLabel = strings.exploreLabel,
                onAction = { onNavigateRoute("markets") }
              )
              if (watchlistTickers.isEmpty()) {
                Text(strings.syncingMarketsLabel, style = MaterialTheme.typography.bodySmall, color = TextMuted)
              } else {
                watchlistTickers.forEach { t ->
                  val pos = t.priceChangePercent >= 0.0
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .clip(RoundedCornerShape(16.dp))
                      .background(ObsidianSurface)
                      .clickable { onOpenCoinDetail(t.symbol) }
                      .padding(horizontal = 12.dp, vertical = 10.dp)
                      .testTag("home_ticker_${t.symbol}"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Column {
                      Text(t.symbol, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
                      Text("H ${ltrIsolate(formatCryptoPrice(t.highPrice))} • L ${ltrIsolate(formatCryptoPrice(t.lowPrice))}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                      PriceFlashText(t.lastPrice, formatCryptoPrice(t.lastPrice), style = MaterialTheme.typography.titleSmall)
                      StatusPill("${if (pos) "+" else ""}${"%.2f".format(t.priceChangePercent)}%", if (pos) ProfitEmerald else LossCrimson)
                    }
                  }
                }
              }
            }
          }
        }

        DashboardWidgetIds.AI_INSIGHTS -> {
          item(key = "widget_$widgetId") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
              RankedCandidatesPanel(
                strings = strings,
                report = rankedSelection,
                isBusy = isBusy,
                onScanNow = onAnalyzeNow,
                compact = true,
                selfDiagnosis = selfDiagnosis,
                onFixDiagnosis = onFixDiagnosis
              )
              OrderEligibilityPanel(
                strings = strings,
                report = eligibilityReport,
                isBusy = isBusy,
                onRefreshEligibility = onCheckEligibility,
                compact = true
              )
              if (liveActivityFeed.isNotEmpty() || decisions.isNotEmpty()) {
                val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
                TerminalCard {
                  SectionHeaderRow(
                    title = strings.liveFeedTitle,
                    subtitle = "${decisions.size} ${strings.loggedDecisionsLabel}",
                    actionLabel = strings.navAiCenter,
                    onAction = { onNavigateRoute("agent") }
                  )
                  liveActivityFeed.take(4).forEach { ev ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                      Text(
                        "[${ev.phase}] ${ev.title}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ev.isPositive) ProfitEmerald else WarningAmber,
                        modifier = Modifier.weight(1f)
                      )
                      Text(timeFmt.format(Date(ev.timestampMs)), style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    }
                  }
                }
              }
            }
          }
        }

        DashboardWidgetIds.QUICK_TOOLS -> {
          item(key = "widget_$widgetId") {
            TerminalCard {
              SectionHeaderRow(strings.quickNavTitle, subtitle = strings.quickNavSub)
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PremiumButton(
                  text = strings.navTrade,
                  onClick = { onNavigateRoute("trade") },
                  leadingIcon = Icons.Default.CandlestickChart,
                  accentColor = ElectricPurple,
                  modifier = Modifier.weight(1f).testTag("home_quick_trade_btn")
                )
                PremiumOutlinedButton(
                  text = strings.navAiCenter,
                  onClick = { onNavigateRoute("agent") },
                  leadingIcon = Icons.Default.Psychology,
                  accentColor = ElectricBlue,
                  modifier = Modifier.weight(1f).testTag("home_quick_ai_btn")
                )
              }
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PremiumOutlinedButton(
                  text = strings.screenTools,
                  onClick = { onNavigateRoute("tools") },
                  leadingIcon = Icons.Default.Build,
                  accentColor = ElectricBlue,
                  modifier = Modifier.weight(1f)
                )
                PremiumOutlinedButton(
                  text = strings.statsLabel,
                  onClick = { onNavigateRoute("performance") },
                  leadingIcon = Icons.Default.Analytics,
                  accentColor = ProfitEmerald,
                  modifier = Modifier.weight(1f)
                )
              }
            }
          }
        }

        DashboardWidgetIds.RECENT_TRADES -> {
          item(key = "widget_$widgetId") {
            TerminalCard {
              SectionHeaderRow(
                title = strings.screenTradingHistory,
                subtitle = "${trades.size} ${strings.recentFillsLabel}",
                actionLabel = strings.allTradesLabel,
                onAction = { onNavigateRoute("history") }
              )
              if (trades.isEmpty()) {
                Text(strings.noTradesYetLabel, style = MaterialTheme.typography.bodySmall, color = TextMuted)
              } else {
                trades.take(4).forEach { tr ->
                  val pnlPos = tr.realizedPnlUsdt >= 0.0
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .clip(RoundedCornerShape(10.dp))
                      .background(ObsidianSurface)
                      .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Column {
                      Text("${tr.side} ${tr.symbol} (${tr.mode})", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                      Text("${strings.markLabel} ${ltrIsolate(formatCryptoPrice(tr.price))} • ${strings.qtyLabel} ${ltrIsolate("%.4f".format(tr.quantity))}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                    }
                    StatusPill(
                      text = "${if (pnlPos) "+" else ""}${"%.2f".format(tr.realizedPnlUsdt)} USDT",
                      color = if (pnlPos) ProfitEmerald else LossCrimson
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (showCustomizeDialog) {
    AlertDialog(
      onDismissRequest = { showCustomizeDialog = false },
      containerColor = DarkNavySurface,
      title = { Text(strings.customizeWidgetsLabel, color = TextPrimary, fontWeight = FontWeight.Bold) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          orderedWidgets.forEach { wId ->
            val visible = wId !in hiddenWidgets
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                when (wId) {
                  DashboardWidgetIds.BALANCE -> strings.totalBalanceLabel
                  DashboardWidgetIds.ENGINE_STATUS -> strings.aiEngineTitle
                  DashboardWidgetIds.POSITIONS_ORDERS -> strings.positionsAndOrdersLabel
                  DashboardWidgetIds.MARKET_OVERVIEW -> strings.screenLiveMarkets
                  DashboardWidgetIds.AI_INSIGHTS -> strings.navAiCenter
                  DashboardWidgetIds.QUICK_TOOLS -> strings.quickNavTitle
                  DashboardWidgetIds.RECENT_TRADES -> strings.screenTradingHistory
                  else -> wId.replace("_", " ")
                },
                style = MaterialTheme.typography.labelMedium, color = TextPrimary,
                maxLines = 2, modifier = Modifier.weight(1f)
              )
              IconButton(onClick = { onMoveWidget(wId, true) }) {
                Icon(Icons.Default.ArrowUpward, contentDescription = "Move $wId Up", tint = ElectricBlue)
              }
              IconButton(onClick = { onMoveWidget(wId, false) }) {
                Icon(Icons.Default.ArrowDownward, contentDescription = "Move $wId Down", tint = ElectricBlue)
              }
              Switch(checked = visible, onCheckedChange = { onToggleWidget(wId) })
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showCustomizeDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(strings.doneLabel, color = ProfitEmerald, fontWeight = FontWeight.Bold) }
      }
    )
  }
}

@Composable
private fun HeroMiniMetric(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  valueColor: androidx.compose.ui.graphics.Color = OnHeroText
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(16.dp))
      .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f))
      .border(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
      .padding(horizontal = 10.dp, vertical = 9.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp)
  ) {
    Text(
      label,
      style = MaterialTheme.typography.labelSmall,
      color = OnHeroMuted,
      maxLines = 2,
      overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
    )
    LtrContent {
      Text(
        value,
        style = MaterialTheme.typography.titleSmall,
        color = valueColor,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
      )
    }
  }
}

