package com.example.modules.quicktrading

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.remote.BinanceEnvironment
import com.example.data.repository.QuickMarketOption
import com.example.domain.AppStrings
import com.example.domain.formatCryptoPrice
import com.example.domain.stringsFor
import com.example.modules.common.ModuleAuditEntryDto
import com.example.modules.common.ModuleClosedTradeDto
import com.example.modules.common.ModulePositionDto
import com.example.ui.components.AnimatedNumberText
import com.example.ui.components.ChipFlowRow
import com.example.ui.components.ConfidenceRing
import com.example.ui.components.EmeraldHeroCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GradientButton
import com.example.ui.components.LtrContent
import com.example.ui.components.RiskMeter
import com.example.ui.components.StatusChip
import com.example.ui.components.ltrIsolate
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PremiumTextField
import com.example.ui.components.PriceFlashText
import com.example.ui.components.ProCandlestickChart
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GoldGradient
import com.example.ui.theme.InkGreen
import com.example.ui.theme.OnGold
import com.example.ui.theme.OnHeroGold
import com.example.ui.theme.OnHeroMuted
import com.example.ui.theme.OnHeroText
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.OnAccent
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberBg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickTradingScreen(
  strings: AppStrings = stringsFor("ar"),
  viewModel: QuickTradingViewModel,
  onOpenTradingCenter: () -> Unit = {},
  onOpenBinanceConnection: () -> Unit = {},
  /** Comprehensive emergency sweep (same path as Home); null = Quick fallback. */
  onEmergencyStopAll: (() -> Unit)? = null
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  // Fresh analysis on entering/returning to this screen.
  LaunchedEffect(Unit) { viewModel.refreshAnalysisNow() }
  var selectedTab by remember { mutableStateOf("trade") }
  var showAllCoins by remember { mutableStateOf(false) }
  var showMainnetConfirm by remember { mutableStateOf(false) }

  val symbol = state.config.selectedSymbol
  val livePrice = state.livePrices[symbol] ?: state.candles.lastOrNull()?.close ?: 0.0
  val changePct = state.liveChangePct[symbol] ?: 0.0
  val acc = state.account
  val environment = state.executionMode.environment
  val isTestnet = environment == BinanceEnvironment.TESTNET
  val isReady = acc.connected &&
    acc.environment.equals(environment.name, ignoreCase = true) &&
    acc.futuresEnabled && acc.withdrawalsDisabled
  val selectedOption = state.markets.firstOrNull { it.symbol == symbol }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(CreamBackground),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // 1. Real Binance Mainnet Account Hero
    item {
      EmeraldHeroCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            ChipFlowRow {
              StatusChip(
                text = if (isTestnet) {
                  strings.quickTestnetLabel
                } else if (acc.viaDirectBypass) {
                  strings.directMainnetLabel
                } else {
                  strings.binanceMainnetLabel
                },
                color = if (isTestnet) {
                  androidx.compose.ui.graphics.Color(0xFFF2C14E)
                } else if (isReady) {
                  OnHeroGold
                } else {
                  androidx.compose.ui.graphics.Color(0xFFFFB3BC)
                }
              )
              if (isTestnet) {
                StatusChip(strings.quickTestnetVirtualLabel, androidx.compose.ui.graphics.Color(0xFFF2C14E))
              }
              StatusChip(strings.timedFuturesLabel, OnHeroText)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = strings.quickTradingLabel,
              style = MaterialTheme.typography.titleLarge,
              color = OnHeroText,
              fontWeight = FontWeight.Bold,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = if (isTestnet) {
                strings.quickTestnetDeviceOnlyNote
              } else if (acc.viaDirectBypass) {
                strings.quickHeroSubDirect
              } else {
                strings.quickHeroSub
              },
              style = MaterialTheme.typography.bodySmall,
              color = OnHeroMuted
            )
          }
          IconButton(
            onClick = { viewModel.refreshAllNow() },
            modifier = Modifier.testTag("quick_refresh_btn")
          ) {
            if (state.isLoadingAccount) {
              CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = OnHeroGold)
            } else {
              Icon(Icons.Default.Refresh, contentDescription = strings.refreshBalanceLabel, tint = OnHeroText)
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = if (isTestnet) strings.quickAvailableVirtualLabel else strings.availableUsdtRealLabel,
              style = MaterialTheme.typography.labelSmall,
              color = OnHeroMuted,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis
            )
            if (acc.connected) {
              AnimatedNumberText(
                value = acc.availableUsdt,
                format = { v -> "$" + "%.2f".format(v) },
                color = OnHeroText,
                style = MaterialTheme.typography.headlineMedium
              )
            } else {
              Text(
                text = "—",
                style = MaterialTheme.typography.headlineMedium,
                color = OnHeroMuted,
                fontWeight = FontWeight.ExtraBold
              )
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!isReady && !isTestnet) {
              GradientButton(
                text = strings.keysLabel,
                onClick = onOpenBinanceConnection,
                gradient = GoldGradient,
                contentColor = OnGold,
                modifier = Modifier.testTag("quick_connect_binance_btn")
              )
            }
            GradientButton(
              text = strings.hubLabel,
              onClick = onOpenTradingCenter,
              gradient = androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(
                  androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f),
                  androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f)
                )
              ),
              contentColor = OnHeroText,
              modifier = Modifier.testTag("quick_open_hub_btn")
            )
          }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          QuickStatChip(strings.equityLabel, if (acc.connected) "$${"%.2f".format(acc.equityUsdt)}" else "—", CyanGlow, Modifier.weight(1f), onHero = true)
          QuickStatChip(strings.allocatedLabel, if (acc.connected) "$${"%.2f".format(acc.allocatedMarginUsdt)}" else "—", ElectricPurple, Modifier.weight(1f), onHero = true)
          QuickStatChip(strings.lockedLabel, if (acc.connected) "$${"%.2f".format(acc.lockedMarginUsdt)}" else "—", WarningAmber, Modifier.weight(1f), onHero = true)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          QuickStatChip(strings.winRateLabel, "${"%.1f".format(state.stats.winRatePct)}%", if (state.stats.winRatePct >= 50.0) OnHeroGold else OnHeroText, Modifier.weight(1f), onHero = true)
          QuickStatChip(strings.activeWordLabel, if (state.activePosition != null) "1/1" else "0/1", if (state.activePosition != null) OnHeroGold else OnHeroText, Modifier.weight(1f), onHero = true)
          QuickStatChip(
            strings.netRealizedLabel,
            "${if (state.stats.netProfitAfterFeesUsdt >= 0) "+" else ""}$${"%.2f".format(state.stats.netProfitAfterFeesUsdt)}",
            if (state.stats.netProfitAfterFeesUsdt >= 0) OnHeroGold else androidx.compose.ui.graphics.Color(0xFFFFB3BC),
            Modifier.weight(1f),
            onHero = true
          )
        }
      }
    }

    // Environment switcher: MAINNET LIVE <-> TESTNET (virtual funds)
    item {
      QuickEnvironmentSwitcher(
        strings = strings,
        environment = environment,
        enabled = state.activePosition == null || (isTestnet && state.testnetKeyMasked == null),
        onSelect = { target ->
          when {
            target == environment -> Unit
            state.activePosition != null -> viewModel.switchEnvironment(target)
            target == BinanceEnvironment.MAINNET -> showMainnetConfirm = true
            else -> viewModel.switchEnvironment(target)
          }
        }
      )
      if (state.activePosition != null && !(isTestnet && state.testnetKeyMasked == null)) {
        Text(
          text = strings.quickEnvSwitchBlockedLabel,
          style = MaterialTheme.typography.labelSmall,
          color = WarningAmber,
          modifier = Modifier.padding(top = 6.dp)
        )
      }
    }

    item {
      PremiumOutlinedButton(
        text = strings.emergencyStop,
        onClick = {
          if (onEmergencyStopAll != null) {
            viewModel.emergencyStopAutoOnly()
            onEmergencyStopAll()
          } else {
            viewModel.emergencyStop()
          }
        },
        accentColor = LossCrimson,
        leadingIcon = Icons.Default.Warning,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("quick_emergency_stop_btn")
      )
    }

    if (isTestnet) {
      item {
        TestnetKeysCard(
          strings = strings,
          savedKeyMasked = state.testnetKeyMasked,
          isSaving = state.isSavingTestnetKeys,
          onSave = { key, secret -> viewModel.saveTestnetKeys(key, secret) },
          hasOpenPosition = state.activePosition != null,
          onDelete = { viewModel.deleteTestnetKeys() }
        )
      }
    }

    // Account blocker warning if not ready for execution
    if (!state.accountError.isNullOrBlank()) {
      item {
        TerminalCard(
          containerColor = ObsidianSurface,
          borderColor = LossCrimson.copy(alpha = 0.65f),
          padding = 12.dp
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Warning, contentDescription = "Live trading requirement", tint = LossCrimson, modifier = Modifier.size(20.dp))
            Text(
              text = state.accountError.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              color = TextPrimary,
              modifier = Modifier.weight(1f)
            )
          }
          if (!isTestnet) {
            PremiumOutlinedButton(
              text = strings.openBinanceConnectionLabel,
              onClick = onOpenBinanceConnection,
              accentColor = WarningAmber,
              modifier = Modifier.fillMaxWidth()
            )
          }
        }
      }
    }

    if (!state.bannerMessage.isNullOrBlank()) {
      item {
        TerminalCard(
          containerColor = ObsidianSurface,
          borderColor = CyanGlow.copy(alpha = 0.55f),
          padding = 12.dp,
          onClick = { viewModel.clearBanner() }
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(state.bannerMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
            Text(strings.dismissLabel, style = MaterialTheme.typography.labelMedium, color = CyanGlow, fontWeight = FontWeight.Bold, maxLines = 1)
          }
        }
      }
    }

    // Tabs
    item {
      SegmentedTabRow(
        options = listOf(
          "trade" to strings.tradeTabLabel,
          "history" to "${strings.historyLabel} (${state.history.size})",
          "audit" to strings.auditLogLabel,
          "settings" to strings.riskTabLabel
        ),
        selectedKey = selectedTab,
        onSelect = { selectedTab = it },
        modifier = Modifier.testTag("quick_tabs")
      )
    }

    when (selectedTab) {
      "trade" -> {
        // Pair selector
        item {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            (listOf(symbol) + state.config.favoritePairs).distinct().forEach { pair ->
              val selected = pair == symbol
              val px = state.livePrices[pair] ?: 0.0
              val chg = state.liveChangePct[pair] ?: 0.0
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) ElectricPurple else DarkNavySurface,
                border = BorderStroke(1.dp, if (selected) ElectricPurple else CardBorderNavy),
                modifier = Modifier
                  .heightIn(min = 48.dp)
                  .clip(RoundedCornerShape(14.dp))
                  .clickable { viewModel.selectSymbol(pair) }
                  .testTag("quick_pair_$pair")
              ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                  LtrContent {
                    Text(pair.removeSuffix("USDT") + "/USDT", style = MaterialTheme.typography.labelMedium, color = if (selected) OnHeroText else TextSecondary, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                  }
                  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LtrContent {
                      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (px > 0.0) formatCryptoPrice(px) else "--", style = MaterialTheme.typography.labelSmall, color = if (selected) OnHeroMuted else TextMuted, maxLines = 1, softWrap = false)
                        Text("${if (chg >= 0) "+" else ""}${"%.1f".format(chg)}%", style = MaterialTheme.typography.labelSmall, color = if (selected) OnHeroGold else if (chg >= 0) ProfitEmerald else LossCrimson, maxLines = 1, softWrap = false)
                      }
                    }
                  }
                }
              }
            }
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = WarningAmberBg,
              border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.65f)),
              modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable { showAllCoins = true }
                .testTag("quick_all_coins_btn")
            ) {
              Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  Icon(
                    Icons.Default.Search,
                    contentDescription = strings.quickAllCoinsLabel,
                    tint = WarningAmber,
                    modifier = Modifier.size(16.dp)
                  )
                  Text(
                    strings.quickAllCoinsLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                  )
                }
                Text(
                  text = if (state.isLoadingMarkets && state.markets.isEmpty()) {
                    strings.quickMarketsLoadingLabel
                  } else {
                    strings.quickCoinsCountLabel.replace("{count}", state.markets.size.toString())
                  },
                  style = MaterialTheme.typography.labelSmall,
                  color = TextSecondary,
                  maxLines = 1,
                  softWrap = false
                )
              }
            }
          }
        }

        // Active timed position (max 1)
        state.activePosition?.let { pos ->
          item(key = "active-quick-${pos.id}") {
            ActiveRealQuickPositionCard(
              strings = strings,
              isTestnet = isTestnet,
              position = pos,
              livePrice = state.livePrices[pos.symbol] ?: pos.lastMarkPrice,
              nowMs = state.nowMs,
              isClosing = state.isClosingPosition,
              onClose = { viewModel.closeActivePosition("Manual Close") }
            )
          }
        }

        // Live Candlestick Chart
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 12.dp) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Column {
                Text("${ltrIsolate(symbol)} • ${strings.liveChartSuffix}", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(strings.realFuturesIsolatedLabel.replace("{lev}", state.config.leverage.toString()), style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 2)
              }
              Column(horizontalAlignment = Alignment.End) {
                PriceFlashText(price = livePrice, formatted = if (livePrice > 0.0) formatCryptoPrice(livePrice) else strings.loadingLabel, style = MaterialTheme.typography.titleLarge)
                Text("${if (changePct >= 0) "+" else ""}${"%.2f".format(changePct)}% (24h)", style = MaterialTheme.typography.labelSmall, color = if (changePct >= 0) ProfitEmerald else LossCrimson, fontWeight = FontWeight.SemiBold)
              }
            }
            ProCandlestickChart(
              symbol = symbol,
              selectedInterval = "1m",
              candles = state.candles,
              snapshot = state.indicatorSnapshot,
              onSelectInterval = {},
              chartHeight = 250.dp,
              allowFullscreen = true
            )
          }
        }

        // AI Direction Analysis
        item {
          val sig = state.aiSignal
          val dirColor = when (sig?.direction) {
            QuickDirection.UP -> ProfitEmerald
            QuickDirection.DOWN -> LossCrimson
            else -> WarningAmber
          }
          val dirText = when (sig?.direction) {
            QuickDirection.UP -> strings.upLongLabel
            QuickDirection.DOWN -> strings.downShortLabel
            else -> strings.neutralLabel
          }
          TerminalCard(containerColor = ObsidianSurface, borderColor = dirColor.copy(alpha = 0.5f), padding = 14.dp) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.AutoAwesome, contentDescription = strings.aiDirectionTitle, tint = CyanGlow, modifier = Modifier.size(20.dp))
                Text(strings.aiDirectionTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.weight(1f))
              }
              StatusChip(sig?.let { "$dirText ${ltrIsolate(it.confidence.toString() + "%")}" } ?: strings.analyzingLabel, dirColor)
            }
            // Big direction arrow: green up / red down for the LEAN, amber
            // horizontal when abstaining with no lean. A lean while
            // abstaining still shows its arrow plus an explicit No-entry
            // label — never a profit promise. Gentle pulse per analysis.
            sig?.ensemble?.let { ens ->
              val leanUp = ens.score > 0
              val leanDown = ens.score < 0
              val arrowColor = when {
                leanUp -> ProfitEmerald
                leanDown -> LossCrimson
                else -> WarningAmber
              }
              val pulse = remember { Animatable(1f) }
              LaunchedEffect(state.lastAnalysisAtMs) {
                if (state.lastAnalysisAtMs > 0L) {
                  pulse.snapTo(1.18f)
                  pulse.animateTo(1f, animationSpec = tween(durationMillis = 450))
                }
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Icon(
                  imageVector = when {
                    leanUp -> Icons.Default.ArrowUpward
                    leanDown -> Icons.Default.ArrowDownward
                    else -> Icons.Default.Remove
                  },
                  contentDescription = when {
                    leanUp -> strings.quickLeanUpLabel
                    leanDown -> strings.quickLeanDownLabel
                    else -> strings.quickNoEntryLabel
                  },
                  tint = arrowColor,
                  modifier = Modifier
                    .size(56.dp)
                    .graphicsLayer(scaleX = pulse.value, scaleY = pulse.value)
                    .testTag("quick_direction_arrow")
                )
                Spacer(Modifier.width(10.dp))
                Column {
                  Text(
                    when {
                      leanUp -> strings.quickLeanUpLabel
                      leanDown -> strings.quickLeanDownLabel
                      else -> strings.quickNoEntryLabel
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = arrowColor,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2
                  )
                  if (ens.abstainReasons.isNotEmpty() || !ens.tradable) {
                    Text(
                      strings.quickNoEntryLabel,
                      style = MaterialTheme.typography.labelLarge,
                      color = WarningAmber,
                      fontWeight = FontWeight.ExtraBold,
                      maxLines = 1
                    )
                  }
                }
              }
            }
            if (sig != null) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                ConfidenceRing(
                  fraction = (sig.confidence / 100f).coerceIn(0f, 1f),
                  color = dirColor,
                  centerLabel = sig.confidence.toString() + "%",
                  caption = strings.confidenceLabel
                )
                Column(
                  modifier = Modifier.weight(1f),
                  verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                  RiskMeter(
                    fraction = (sig.confidence / 100f).coerceIn(0f, 1f),
                    label = strings.confidenceLabel,
                    valueLabel = sig.confidence.toString() + "%",
                    lowColor = dirColor,
                    highColor = dirColor
                  )
                  val ageSec = com.example.data.remote.OrderSafetyPolicy.analysisAgeSec(
                    state.lastAnalysisAtMs, state.nowMs
                  ).coerceAtLeast(0L)
                  val stale = com.example.data.remote.OrderSafetyPolicy.isAnalysisStale(
                    state.lastAnalysisAtMs, state.nowMs, state.analysisStale
                  )
                  Text(
                    (if (stale) strings.analysisStaleLabel else strings.analysisUpdatedAgoLabel)
                      .replace("{sec}", ageSec.toString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (stale) WarningAmber else TextSecondary,
                    fontWeight = if (stale) FontWeight.SemiBold else FontWeight.Normal
                  )
                }
              }
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickStatChip("RSI 14", "%.1f".format(sig.rsi14), CyanGlow, Modifier.weight(1f))
                QuickStatChip(
                  "EMA",
                  when (sig.emaTrend.uppercase()) {
                    "BULLISH" -> strings.emaBullishLabel
                    "BEARISH" -> strings.emaBearishLabel
                    "MILD_UP" -> strings.emaMildUpLabel
                    "MILD_DOWN" -> strings.emaMildDownLabel
                    else -> strings.emaNeutralLabel
                  },
                  ElectricPurple, Modifier.weight(1f)
                )
                QuickStatChip(
                  strings.volumeWordLabel,
                  if (sig.volumeRatio > 0.0) "${"%.1f".format(sig.volumeRatio)}x" else "—",
                  TextPrimary, Modifier.weight(1f)
                )
              }
              sig.ensemble?.let { ens ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(strings.quickEnsembleExplainTitle, style = MaterialTheme.typography.labelMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
                val regimeText = when (ens.regime) {
                  QuickMarketRegime.TREND_UP -> strings.quickRegimeTrendUp
                  QuickMarketRegime.TREND_DOWN -> strings.quickRegimeTrendDown
                  QuickMarketRegime.RANGE -> strings.quickRegimeRange
                  QuickMarketRegime.VOLATILE -> strings.quickRegimeVolatile
                  QuickMarketRegime.UNKNOWN -> strings.quickAbstainData
                }
                Text(
                  "${strings.quickRegimeLabel}: $regimeText • ${strings.quickAgreementLabel}: ${ltrIsolate(ens.agreementPct.toString() + "%")}",
                  style = MaterialTheme.typography.bodySmall, color = TextSecondary
                )
                Text(
                  "${strings.quickExpectedMoveLabel}: ${ltrIsolate("%.2f".format(ens.expectedMovePct) + "%")} • " +
                    "${strings.quickRoundTripCostLabel}: ${ltrIsolate("%.2f".format(ens.roundTripCostPct) + "%")} • " +
                    "${strings.quickTargetStopLabel}: ${ltrIsolate("+" + "%.2f".format(ens.targetPct) + "% / -" + "%.2f".format(ens.stopPct) + "%")}",
                  style = MaterialTheme.typography.bodySmall, color = TextSecondary
                )
                // Fee gate visual: direction != entry worthiness after fees.
                run {
                  val req = QuickHistoryPresentation.requiredMovePct(ens.roundTripCostPct)
                  val passed = QuickHistoryPresentation.gatePassed(ens.expectedMovePct, ens.roundTripCostPct)
                  Text(strings.quickGateTitle, style = MaterialTheme.typography.labelMedium,
                    color = if (passed) ProfitEmerald else WarningAmber, fontWeight = FontWeight.Bold)
                  Text(
                    strings.quickGateLine
                      .replace("{move}", "%.2f".format(ens.expectedMovePct))
                      .replace("{req}", "%.3f".format(req))
                      .replace("{cost}", "%.2f".format(ens.roundTripCostPct)),
                    style = MaterialTheme.typography.bodySmall, color = TextSecondary
                  )
                  LinearProgressIndicator(
                    progress = { QuickHistoryPresentation.gateProgress(ens.expectedMovePct, ens.roundTripCostPct) },
                    color = if (passed) ProfitEmerald else WarningAmber,
                    trackColor = ElevatedNavySurface,
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp))
                  )
                  Text(
                    if (passed) strings.quickGatePassed else strings.quickGateShortfall
                      .replace("{short}", "%.3f".format(req - ens.expectedMovePct)),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (passed) ProfitEmerald else WarningAmber, fontWeight = FontWeight.SemiBold
                  )
                  Text(strings.quickDirectionVsEntryNote, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                if (ens.factors.isNotEmpty()) {
                  Text(
                    strings.quickTopFactorsLabel + ": " + ens.factors.take(3).joinToString(" • ") {
                      "${it.code} ${if (it.contribution >= 0) "+" else ""}${"%.0f".format(it.contribution)}"
                    },
                    style = MaterialTheme.typography.bodySmall, color = TextSecondary
                  )
                }
                if (ens.abstainReasons.isNotEmpty()) {
                  val reasonsText = ens.abstainReasons.map { reason ->
                    when (reason) {
                      QuickAbstainReason.TIMEFRAME_CONFLICT, QuickAbstainReason.BTC_CONFLICT -> strings.quickAbstainConflict
                      QuickAbstainReason.COSTS_TOO_HIGH -> strings.quickAbstainCosts
                      QuickAbstainReason.WEAK_EDGE -> strings.quickAbstainWeak
                      QuickAbstainReason.EXTREME_VOLATILITY -> strings.quickAbstainVolatile
                      QuickAbstainReason.OVEREXTENDED -> strings.quickAbstainOverextended
                      QuickAbstainReason.INSUFFICIENT_DATA, QuickAbstainReason.STALE_DATA -> strings.quickAbstainData
                      QuickAbstainReason.SPREAD_UNKNOWN -> strings.quickAbstainSpreadUnknown
                    }
                  }.distinct().joinToString(" • ")
                  Text(
                    "${strings.quickAbstainLabel}: $reasonsText",
                    style = MaterialTheme.typography.bodySmall, color = WarningAmber, fontWeight = FontWeight.SemiBold
                  )
                }
                if (ens.abstainReasons.isNotEmpty() || !ens.tradable) {
                  Text(
                    when {
                      ens.score > 0 -> strings.quickLeanUpNoEntry
                      ens.score < 0 -> strings.quickLeanDownNoEntry
                      else -> strings.quickNoEntryAbstain
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = WarningAmber,
                    fontWeight = FontWeight.ExtraBold
                  )
                  Text(
                    strings.quickManualAgainstEngine,
                    style = MaterialTheme.typography.bodySmall,
                    color = LossCrimson,
                    fontWeight = FontWeight.SemiBold
                  )
                }
                Text(strings.quickCalibratedNote, style = MaterialTheme.typography.labelSmall, color = TextMuted)
              // Auto scan diagnostics: proves the scan runs and why it waits.
              Spacer(modifier = Modifier.height(6.dp))
              Text(strings.quickScanDiagTitle, style = MaterialTheme.typography.labelMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
              if (!isTestnet) {
                Text(strings.quickAutoMainnetRestricted, style = MaterialTheme.typography.bodySmall, color = WarningAmber, fontWeight = FontWeight.SemiBold)
              }
              if (state.lastScanAtMs > 0L) {
                val sinceSec = ((state.nowMs - state.lastScanAtMs) / 1000L).coerceAtLeast(0L)
                val nextSec = (60L - sinceSec).coerceAtLeast(0L)
                Text(
                  strings.quickScanLastLabel.replace("{sec}", sinceSec.toString()) + " • " +
                    strings.quickScanNextLabel.replace("{sec}", nextSec.toString()),
                  style = MaterialTheme.typography.bodySmall, color = TextSecondary
                )
                Text(
                  strings.quickScanCoinsLabel
                    .replace("{eligible}", state.scannedCoinsCount.toString())
                    .replace("{deep}", state.deepScannedCount.toString()),
                  style = MaterialTheme.typography.bodySmall, color = TextSecondary
                )
                if (!state.bestCandidateSymbol.isNullOrBlank()) {
                  Text(
                    strings.quickScanBestAnyLabel
                      .replace("{symbol}", state.bestCandidateSymbol.orEmpty())
                      .replace("{prob}", state.bestCandidateProbability.toString()),
                    style = MaterialTheme.typography.bodySmall, color = TextSecondary
                  )
                }
                val reasonText = when (state.autoBlockReason) {
                  "OFF" -> strings.quickScanBlockOff
                  "POSITION" -> strings.quickScanBlockPosition
                  "COOLDOWN" -> strings.quickScanBlockCooldown
                  "LOSS_GUARD" -> strings.quickScanBlockLossGuard
                  "DAILY_LOSS" -> strings.quickScanBlockDailyLoss
                  "THRESHOLD" -> strings.quickScanBlockThreshold.replace("{conf}", state.config.minAutoConfidence.toString())
                  "NO_DATA" -> strings.quickScanBlockNoData
                  "READY" -> strings.quickScanReadyLabel
                  else -> strings.quickScanBlockAbstain +
                    (state.bestCandidateAbstain?.let { " ($it)" } ?: "")
                }
                Text(
                  strings.quickScanMainReasonLabel.replace("{reason}", reasonText),
                  style = MaterialTheme.typography.bodySmall, color = WarningAmber, fontWeight = FontWeight.SemiBold
                )
                if (state.config.autoTradeEnabled) {
                  Text(strings.quickScanWaitingLabel, style = MaterialTheme.typography.labelSmall, color = ProfitEmerald)
                }
                if (state.config.minAutoConfidence >= 58) {
                  Text(strings.quickScanThresholdCapNote, style = MaterialTheme.typography.labelSmall, color = WarningAmber)
                }
              } else {
                Text(strings.quickScanBlockNoData, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
              }
              }
            }
          }
        }

        // Execution Ticket
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = ElectricPurple.copy(alpha = 0.5f), padding = 14.dp) {
            Text(strings.timedDurationLabel, style = MaterialTheme.typography.labelMedium, color = TextSecondary, fontWeight = FontWeight.SemiBold, maxLines = 2)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              QuickTradeDuration.entries.filter { isTestnet || it != QuickTradeDuration.ONE_MIN }.forEach { dur ->
                val selected = state.config.defaultDuration == dur
                Surface(
                  shape = RoundedCornerShape(12.dp),
                  color = if (selected) CyanGlow else ObsidianSurface,
                  border = BorderStroke(1.dp, if (selected) CyanGlow else CardBorderNavy),
                  modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { viewModel.selectDuration(dur) }
                    .testTag("quick_duration_${dur.label}")
                ) {
                  Row(modifier = Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = if (selected) OnHeroText else TextMuted, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("${dur.minutes} ${strings.minutesSuffix}", color = if (selected) OnHeroText else TextSecondary, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                  }
                }
              }
            }

            if (isTestnet && state.config.defaultDuration == QuickTradeDuration.ONE_MIN) {
              Text(
                strings.quickOneMinTestnetNote,
                style = MaterialTheme.typography.labelSmall,
                color = WarningAmber,
                fontWeight = FontWeight.SemiBold
              )
            }
            var amtInput by remember(state.config.defaultAmountUsdt) {
              mutableStateOf(if (state.config.defaultAmountUsdt % 1.0 == 0.0) state.config.defaultAmountUsdt.toInt().toString() else "%.2f".format(state.config.defaultAmountUsdt))
            }
            PremiumTextField(
              label = strings.orderNotionalRealLabel,
              value = amtInput,
              onValueChange = { txt ->
                amtInput = txt
                txt.toDoubleOrNull()?.let { viewModel.updateAmount(it) }
              },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              accentColor = CyanGlow,
              modifier = Modifier.fillMaxWidth().testTag("quick_amount_input")
            )
            val effectiveNotional = QuickTradingEngine.effectiveNotionalUsdt(state.config.defaultAmountUsdt, selectedOption)
            val estMargin = effectiveNotional / state.config.leverage.coerceAtLeast(1) + effectiveNotional * 0.001
            MetricKeyValueRow(
              label = strings.estMarginFeesLabel
                .replace("{lev}", state.config.leverage.toString())
                .replace("{notional}", "%.2f".format(effectiveNotional)),
              value = "$${"%.2f".format(estMargin)} USDT",
              valueColor = if (acc.connected && estMargin <= acc.availableUsdt) ProfitEmerald else WarningAmber
            )
            if (state.config.defaultAmountUsdt < effectiveNotional) {
              Text(
                text = strings.smallBalanceNote,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
              )
            }

            if (isTestnet) {
              Surface(
                shape = RoundedCornerShape(12.dp),
                color = WarningAmberBg,
                border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth()
              ) {
                Text(
                  text = "${strings.quickTestnetLabel} • ${strings.quickTestnetVirtualLabel}",
                  style = MaterialTheme.typography.labelMedium,
                  color = WarningAmber,
                  fontWeight = FontWeight.ExtraBold,
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                  maxLines = 2
                )
              }
            }
            var pendingMainnetDirection by remember { mutableStateOf<QuickDirection?>(null) }
            if (pendingMainnetDirection != null) {
              val dir = pendingMainnetDirection!!
              AlertDialog(
                onDismissRequest = { pendingMainnetDirection = null },
                title = { Text(strings.quickMainnetConfirmTitle) },
                text = {
                  Text(
                    strings.quickMainnetConfirmBody
                      .replace("{symbol}", state.config.selectedSymbol)
                      .replace("{side}", if (dir == QuickDirection.UP) "LONG" else "SHORT")
                      .replace("{lev}", state.config.leverage.toString())
                      .replace("{notional}", "%.2f".format(effectiveNotional))
                      .replace("{margin}", "%.2f".format(estMargin))
                      .replace("{duration}", state.config.defaultDuration.minutes.toString())
                  )
                },
                confirmButton = {
                  TextButton(onClick = {
                    pendingMainnetDirection = null
                    viewModel.placeQuickTrade(dir)
                  }) { Text(strings.quickMainnetConfirmAction) }
                },
                dismissButton = {
                  TextButton(onClick = { pendingMainnetDirection = null }) {
                    Text(strings.cancelLabel)
                  }
                }
              )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              Button(
                onClick = {
                  if (isTestnet) viewModel.placeQuickTrade(QuickDirection.UP)
                  else pendingMainnetDirection = QuickDirection.UP
                },
                enabled = !state.isSubmittingOrder, // tappable with active position: tap explains the block
                modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("quick_trade_up_btn"),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ProfitEmerald, contentColor = OnAccent)
              ) {
                Icon(Icons.Default.ArrowUpward, contentDescription = strings.upLongLabel, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (state.isSubmittingOrder) strings.sendingLabel else strings.upLongLabel, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
              }
              Button(
                onClick = {
                  if (isTestnet) viewModel.placeQuickTrade(QuickDirection.DOWN)
                  else pendingMainnetDirection = QuickDirection.DOWN
                },
                enabled = !state.isSubmittingOrder, // tappable with active position: tap explains the block
                modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("quick_trade_down_btn"),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LossCrimson, contentColor = OnAccent)
              ) {
                Icon(Icons.Default.ArrowDownward, contentDescription = strings.downShortLabel, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (state.isSubmittingOrder) strings.sendingLabel else strings.downShortLabel, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
              }
            }

            Surface(
              shape = RoundedCornerShape(14.dp),
              color = ObsidianSurface,
              border = BorderStroke(1.dp, if (state.config.autoTradeEnabled) ProfitEmerald else CardBorderNavy),
              modifier = Modifier.fillMaxWidth()
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(strings.aiAutoTradingTitle, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2)
                  Text(strings.autoEntryNote.replace("{conf}", state.config.minAutoConfidence.toString()), style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 2)
                  // Testnet-only warning is always visible next to the switch.
                  Text(strings.quickAutoMainnetRestricted, style = MaterialTheme.typography.labelSmall, color = WarningAmber, maxLines = 3)
                }
                Switch(
                  checked = state.config.autoTradeEnabled,
                  onCheckedChange = { viewModel.toggleAutoTrade(it) },
                  modifier = Modifier.testTag("quick_auto_trade_switch")
                )
              }
            }
          }
        }
      }

      "history" -> {
        item {
          val mainnetStats = QuickHistoryPresentation.statsFor(state.history, QuickHistoryPresentation.Env.MAINNET)
          val testnetStats = QuickHistoryPresentation.statsFor(state.history, QuickHistoryPresentation.Env.TESTNET)
          val unknown = QuickHistoryPresentation.unknownCount(state.history)
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickStatsCard(strings, strings.quickStatsMainnetSub, mainnetStats)
            QuickStatsCard(strings, strings.quickStatsTestnetSub, testnetStats)
            if (unknown > 0) {
              Text(strings.quickStatsUnknownNote.replace("{count}", unknown.toString()),
                style = MaterialTheme.typography.labelSmall, color = WarningAmber)
            }
            TerminalCard(containerColor = DarkNavySurface, borderColor = WarningAmber.copy(alpha = 0.6f), padding = 14.dp) {
              Text(strings.quickEvidenceTitle.replace("{count}",
                QuickHistoryPresentation.evidenceCount(state.history).toString()),
                style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
              Text(strings.quickEvidenceNote, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
          }
        }
        if (state.history.isEmpty()) {
          item {
            EmptyStatePanel(
              title = strings.noRealTradesTitle,
              subtitle = strings.noRealTradesSub,
              icon = Icons.Default.History
            )
          }
        } else {
          itemsIndexed(state.history, key = { index, trade ->
            QuickHistoryPresentation.listKey(index, trade)
          }) { _, trade ->
            QuickClosedTradeCard(strings, QuickHistoryPresentation.sanitize(trade))
          }
        }
      }

      "audit" -> {
        if (state.auditLog.isEmpty()) {
          item {
            EmptyStatePanel(
              title = strings.auditEmptyTitle,
              subtitle = strings.auditEmptySub
            )
          }
        } else {
          itemsIndexed(state.auditLog, key = { index, entry -> "${index}_${entry.id}" }) { _, entry ->
            QuickAuditRow(entry)
          }
        }
      }

      "settings" -> {
        item {
          QuickRiskSettingsCard(
            strings = strings,
            config = state.config,
            availableUsdt = state.account.availableUsdt,
            onSave = { amt, lev, minC, maxT, maxD, cool, notif ->
              viewModel.updateSettings(amt, lev, minC, maxT, maxD, cool, notif)
            }
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(16.dp)) }
  }

  if (showAllCoins) {
    AllCoinsSheet(
      strings = strings,
      markets = state.markets,
      isLoading = state.isLoadingMarkets,
      marketsError = state.marketsError,
      selectedSymbol = symbol,
      favoritePairs = state.config.favoritePairs,
      amountUsdt = state.config.defaultAmountUsdt,
      maxTradeAmountUsdt = state.config.maxTradeAmountUsdt,
      leverage = state.config.leverage,
      availableUsdt = acc.availableUsdt,
      accountConnected = acc.connected,
      onDismiss = { showAllCoins = false },
      onSelect = { picked ->
        viewModel.selectSymbol(picked)
        showAllCoins = false
      },
      onToggleFavorite = { viewModel.toggleFavorite(it) },
      onRetry = { viewModel.refreshMarketsNow() }
    )
  }

  if (showMainnetConfirm) {
    AlertDialog(
      onDismissRequest = { showMainnetConfirm = false },
      title = { Text(strings.quickSwitchToMainnetTitle) },
      text = { Text(strings.quickSwitchToMainnetBody) },
      confirmButton = {
        TextButton(
          onClick = {
            showMainnetConfirm = false
            viewModel.switchEnvironment(BinanceEnvironment.MAINNET)
          },
          modifier = Modifier.testTag("quick_confirm_mainnet_btn")
        ) { Text(strings.quickConfirmLabel) }
      },
      dismissButton = {
        TextButton(onClick = { showMainnetConfirm = false }) {
          Text(strings.cancelLabel)
        }
      }
    )
  }
}

@Composable
private fun ActiveRealQuickPositionCard(
  strings: AppStrings,
  isTestnet: Boolean = false,
  position: ModulePositionDto,
  livePrice: Double,
  nowMs: Long,
  isClosing: Boolean,
  onClose: () -> Unit
) {
  val remSec = (((position.expiresAtMs ?: nowMs) - nowMs).coerceAtLeast(0L) / 1000L)
  val totalSec = ((position.durationMinutes ?: 1) * 60L).coerceAtLeast(1L)
  val progress = (1f - remSec.toFloat() / totalSec.toFloat()).coerceIn(0f, 1f)
  val pnl = QuickTradingEngine.computeUnrealizedPnl(position, livePrice)
  val accent = if (pnl >= 0.0) ProfitEmerald else LossCrimson

  TerminalCard(containerColor = ObsidianSurface, borderColor = accent.copy(alpha = 0.65f), padding = 14.dp) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f)
      ) {
        if (isTestnet) {
          StatusPill(strings.quickTestnetLabel, WarningAmber)
        }
        StatusPill("${position.side} ${position.leverage}x", if (position.side == "LONG") ProfitEmerald else LossCrimson)
        StatusPill(position.orderStatus, CyanGlow)
        // Symbol never wraps mid-token (INITUS/DT): one line, shrink/ellipsize.
        LtrContent {
          Text(
            position.symbol,
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
          )
        }
      }
      Text(formatQuickTimer(remSec), style = MaterialTheme.typography.titleLarge, color = CyanGlow, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
    }
    LinearProgressIndicator(
      progress = { progress },
      color = accent,
      trackColor = ElevatedNavySurface,
      modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
    )
    MetricKeyValueRow(strings.entryToLiveMarkLabel, "${formatCryptoPrice(position.entryPrice)} → ${formatCryptoPrice(livePrice)}")
    MetricKeyValueRow(strings.unrealizedPnlEstLabel, "${if (pnl >= 0) "+" else ""}$${"%.2f".format(pnl)}", accent)
    MetricKeyValueRow(strings.binanceOrderIdLabel, "#${position.openOrderId}", TextSecondary)
    PremiumOutlinedButton(
      text = if (isClosing) strings.closingOnBinanceLabel else strings.closePositionNowLabel,
      onClick = onClose,
      isLoading = isClosing,
      accentColor = LossCrimson,
      leadingIcon = Icons.Default.Close,
      modifier = Modifier.fillMaxWidth().height(52.dp).testTag("quick_close_active_btn")
    )
  }
}


@Composable
private fun QuickStatsCard(
  strings: AppStrings,
  subtitle: String,
  stats: com.example.modules.common.ModuleRealizedStatsDto
) {
  TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
    SectionHeaderRow(strings.realizedStatsTitle, subtitle)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      QuickStatChip(strings.totalWordLabel, "${stats.totalTrades}", TextPrimary, Modifier.weight(1f))
      QuickStatChip("W / L", "${stats.winningTrades}/${stats.losingTrades}", CyanGlow, Modifier.weight(1f))
      QuickStatChip(strings.winRateLabel, "${"%.1f".format(stats.winRatePct)}%", ProfitEmerald, Modifier.weight(1f))
    }
    MetricKeyValueRow(strings.totalRealizedProfitLabel, "+$${"%.2f".format(stats.totalRealizedProfitUsdt)}", ProfitEmerald)
    MetricKeyValueRow(strings.totalRealizedLossLabel, "-$${"%.2f".format(stats.totalRealizedLossUsdt)}", LossCrimson)
    MetricKeyValueRow(strings.totalFeesLabel, "$${"%.4f".format(stats.totalFeesUsdt)}", WarningAmber)
    MetricKeyValueRow(
      strings.netProfitAfterFeesLabel,
      "${if (stats.netProfitAfterFeesUsdt >= 0) "+" else ""}$${"%.2f".format(stats.netProfitAfterFeesUsdt)}",
      if (stats.netProfitAfterFeesUsdt >= 0) ProfitEmerald else LossCrimson
    )
  }
}

@Composable
private fun QuickClosedTradeCard(strings: AppStrings, t: ModuleClosedTradeDto) {
  val color = when (t.result) {
    "WIN" -> ProfitEmerald
    "LOSS" -> LossCrimson
    else -> WarningAmber
  }
  val fmt = remember { SimpleDateFormat("MMM dd HH:mm:ss", Locale.US) }
  TerminalCard(containerColor = DarkNavySurface, borderColor = color.copy(alpha = 0.5f), padding = 12.dp) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        StatusPill(t.result, color)
        StatusPill(
          when (QuickHistoryPresentation.environmentOf(t)) {
            QuickHistoryPresentation.Env.TESTNET -> strings.quickTestnetLabel
            QuickHistoryPresentation.Env.MAINNET -> strings.quickEnvMainnetLabel
            QuickHistoryPresentation.Env.UNKNOWN -> strings.quickEnvUnknownLabel
          },
          WarningAmber
        )
        StatusPill("${t.side} ${t.leverage}x", CyanGlow)
        Text(t.symbol, color = TextPrimary, fontWeight = FontWeight.Bold)
      }
      Text("${if (t.netRealizedPnlUsdt >= 0) "+" else ""}$${"%.2f".format(t.netRealizedPnlUsdt)}", color = color, fontWeight = FontWeight.ExtraBold)
    }
    MetricKeyValueRow(strings.entryToExitLabel, "${formatCryptoPrice(t.entryPrice)} → ${formatCryptoPrice(t.exitPrice)}")
    MetricKeyValueRow(strings.investedQtyLabel, "$${"%.2f".format(t.investedAmountUsdt)} / ${"%.4f".format(t.quantity)}")
    MetricKeyValueRow("${strings.grossPnlFeesLabel} (${ltrIsolate(t.feeSource)})", "${if (t.grossPnlUsdt >= 0) "+" else ""}$${"%.2f".format(t.grossPnlUsdt)} / -$${"%.4f".format(t.tradingFeesUsdt)}", TextSecondary)
    MetricKeyValueRow(strings.roeDurationLabel, "${if (t.pnlPct >= 0) "+" else ""}${"%.1f".format(t.pnlPct)}% • ${t.durationMs / 1000L}s")
    Text("${strings.openWordLabel}: ${ltrIsolate(fmt.format(Date(t.openedAtMs)))} • ${strings.closeWordLabel}: ${ltrIsolate(fmt.format(Date(t.closedAtMs)))}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
    Text("${strings.entryReasonLabel}: ${QuickHistoryPresentation.entrySummary(strings, t)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    Text(QuickHistoryPresentation.evidenceBadge(strings, t), style = MaterialTheme.typography.labelSmall,
      color = if (QuickHistoryPresentation.evidenceEligible(t)) ProfitEmerald else WarningAmber, fontWeight = FontWeight.Bold)
    Text("${strings.exitReasonLabel}: ${QuickHistoryPresentation.exitSummary(strings, t)} • ${strings.openWordLabel} #${t.openOrderId} • ${strings.closeWordLabel} #${t.closeOrderId}", style = MaterialTheme.typography.labelSmall, color = CyanGlow)
  }
}

@Composable
private fun QuickAuditRow(entry: ModuleAuditEntryDto) {
  val fmt = remember { SimpleDateFormat("MMM dd HH:mm:ss", Locale.US) }
  TerminalCard(containerColor = ObsidianSurface, borderColor = CardBorderNavy, padding = 10.dp) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text("${entry.action} • ${entry.symbol} (${entry.side})", style = MaterialTheme.typography.labelLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
      StatusPill(entry.status, if (entry.status.contains("FAIL") || entry.status.contains("REJ")) LossCrimson else CyanGlow)
    }
    Text(entry.detail, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    Text("${fmt.format(Date(entry.timestampMs))}${entry.orderId?.let { " • #$it" }.orEmpty()}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
  }
}

@Composable
private fun QuickRiskSettingsCard(
  strings: AppStrings,
  config: QuickTradingConfig,
  availableUsdt: Double = 0.0,
  onSave: (Double, Int, Int, Double, Double, Int, Boolean) -> Unit
) {
  var amt by remember(config.defaultAmountUsdt) {
    mutableStateOf(if (config.defaultAmountUsdt % 1.0 == 0.0) config.defaultAmountUsdt.toInt().toString() else "%.2f".format(config.defaultAmountUsdt))
  }
  var lev by remember(config.leverage) { mutableStateOf(config.leverage.toString()) }
  var minConf by remember(config.minAutoConfidence) { mutableStateOf(config.minAutoConfidence.toString()) }
  var maxTrade by remember(config.maxTradeAmountUsdt) { mutableStateOf("%.0f".format(config.maxTradeAmountUsdt)) }
  var maxDaily by remember(config.maxDailyLossUsdt) { mutableStateOf("%.0f".format(config.maxDailyLossUsdt)) }
  var cool by remember(config.cooldownSeconds) { mutableStateOf(config.cooldownSeconds.toString()) }
  var notif by remember(config.notificationsEnabled) { mutableStateOf(config.notificationsEnabled) }

  TerminalCard(containerColor = DarkNavySurface, borderColor = ElectricPurple.copy(alpha = 0.5f), padding = 14.dp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Icon(Icons.Default.Tune, contentDescription = null, tint = ElectricPurple)
      Text(strings.riskControlsTitle, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.weight(1f))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(strings.defaultAmountLabel, amt, { amt = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField(strings.leverageXLabel, lev, { lev = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Text(
      text = strings.riskControlsNote,
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted
    )
    // Leverage slider (mirrors correctly in RTL; value stays LTR)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(strings.leverageLabel, style = MaterialTheme.typography.labelMedium, color = TextSecondary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        LtrContent {
          Text((lev.toIntOrNull() ?: config.leverage).toString() + "x", style = MaterialTheme.typography.labelMedium, color = ElectricPurple, fontWeight = FontWeight.Bold, maxLines = 1)
        }
      }
      Slider(
        value = (lev.toFloatOrNull() ?: config.leverage.toFloat()).coerceIn(1f, 20f),
        onValueChange = { lev = it.toInt().coerceIn(1, 20).toString() },
        valueRange = 1f..20f,
        steps = 18,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_leverage_slider")
      )
      RiskMeter(
        fraction = ((lev.toFloatOrNull() ?: config.leverage.toFloat()) / 20f).coerceIn(0f, 1f),
        label = strings.riskLabel,
        valueLabel = (lev.toIntOrNull() ?: config.leverage).toString() + "x / 20x"
      )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(strings.maxTradeLabel, maxTrade, { maxTrade = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField(strings.maxDailyLossUsdLabel, maxDaily, { maxDaily = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField(
        strings.autoMinConfLabel, minConf,
        { input ->
          val digits = input.filter { it.isDigit() }.take(2)
          val parsed = digits.toIntOrNull()
          minConf = if (parsed != null && digits.length >= 2) {
            QuickTradingEngine.clampAutoConfidence(parsed).toString()
          } else digits
        },
        modifier = Modifier.weight(1f),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
      )
      PremiumTextField(strings.cooldownSecLabel, cool, { cool = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(strings.confidenceLabel, style = MaterialTheme.typography.labelMedium, color = TextSecondary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        LtrContent {
          Text((minConf.toIntOrNull() ?: config.minAutoConfidence).toString() + "%", style = MaterialTheme.typography.labelMedium, color = ElectricPurple, fontWeight = FontWeight.Bold, maxLines = 1)
        }
      }
      Slider(
        value = QuickTradingEngine.clampAutoConfidence(
          minConf.toIntOrNull() ?: config.minAutoConfidence
        ).toFloat(),
        onValueChange = {
          minConf = QuickTradingEngine.clampAutoConfidence(it.toInt()).toString()
        },
        valueRange = QuickTradingEngine.MIN_AUTO_CONFIDENCE.toFloat()..QuickTradingEngine.MAX_AUTO_CONFIDENCE.toFloat(),
        steps = QuickTradingEngine.MAX_AUTO_CONFIDENCE - QuickTradingEngine.MIN_AUTO_CONFIDENCE - 1,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_confidence_slider")
      )
      Text(
        text = strings.quickConfidenceCapNote,
        style = MaterialTheme.typography.labelSmall,
        color = WarningAmber
      )
    }
    val maxTradeVal = maxTrade.toDoubleOrNull() ?: config.maxTradeAmountUsdt
    val maxDailyVal = maxDaily.toDoubleOrNull() ?: config.maxDailyLossUsdt
    if (QuickTradingEngine.riskLimitsDwarfBalance(maxTradeVal, maxDailyVal, availableUsdt)) {
      Text(
        text = strings.quickRiskLimitsTooHigh
          .replace("{available}", "%.2f".format(availableUsdt))
          .replace("{maxTrade}", "%.2f".format(maxTradeVal))
          .replace("{maxDaily}", "%.2f".format(maxDailyVal))
          .replace("{suggestedTrade}", "%.2f".format(QuickTradingEngine.suggestedMaxTradeUsdt(availableUsdt)))
          .replace("{suggestedDaily}", "%.2f".format(QuickTradingEngine.suggestedMaxDailyLossUsdt(availableUsdt))),
        style = MaterialTheme.typography.labelSmall,
        color = WarningAmber
      )
      PremiumOutlinedButton(
        text = strings.quickApplySuggestedLimits,
        onClick = {
          maxTrade = "%.2f".format(QuickTradingEngine.suggestedMaxTradeUsdt(availableUsdt))
          maxDaily = "%.2f".format(QuickTradingEngine.suggestedMaxDailyLossUsdt(availableUsdt))
        },
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("quick_apply_suggested_limits"),
        accentColor = WarningAmber
      )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
        Icon(Icons.Default.Shield, contentDescription = null, tint = CyanGlow, modifier = Modifier.size(18.dp))
        Text(strings.instantNotificationsLabel, color = TextPrimary, maxLines = 2, modifier = Modifier.weight(1f))
      }
      Switch(checked = notif, onCheckedChange = { notif = it })
    }
    PremiumButton(
      text = strings.saveRiskControlsLabel,
      onClick = {
        onSave(
          amt.toDoubleOrNull() ?: config.defaultAmountUsdt,
          lev.toIntOrNull() ?: config.leverage,
          QuickTradingEngine.clampAutoConfidence(minConf.toIntOrNull() ?: config.minAutoConfidence),
          maxTrade.toDoubleOrNull() ?: config.maxTradeAmountUsdt,
          maxDaily.toDoubleOrNull() ?: config.maxDailyLossUsdt,
          cool.toIntOrNull() ?: config.cooldownSeconds,
          notif
        )
      },
      accentColor = ElectricPurple,
      modifier = Modifier.fillMaxWidth().testTag("quick_save_settings_btn")
    )
  }
}

@Composable
private fun QuickStatChip(
  label: String,
  value: String,
  color: Color,
  modifier: Modifier = Modifier,
  onHero: Boolean = false
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(16.dp))
      .background(
        if (onHero) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.14f) else ObsidianSurface
      )
      .border(
        1.dp,
        if (onHero) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f) else CardBorderNavy,
        RoundedCornerShape(16.dp)
      )
      .padding(horizontal = 10.dp, vertical = 9.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp)
  ) {
    Text(
      label,
      style = MaterialTheme.typography.labelSmall,
      color = if (onHero) OnHeroMuted else TextMuted,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis
    )
    LtrContent {
      Text(value, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

private fun formatQuickTimer(totalSec: Long): String {
  val m = totalSec / 60L
  val s = totalSec % 60L
  return "%02d:%02d".format(m, s)
}

@Composable
private fun QuickEnvironmentSwitcher(
  strings: AppStrings,
  environment: BinanceEnvironment,
  enabled: Boolean,
  onSelect: (BinanceEnvironment) -> Unit
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(20.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(20.dp))
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    listOf(
      BinanceEnvironment.MAINNET to strings.quickMainnetLiveLabel,
      BinanceEnvironment.TESTNET to strings.quickTestnetLabel
    ).forEach { (env, label) ->
      val selected = environment == env
      val selectedColor = if (env == BinanceEnvironment.TESTNET) WarningAmber else ElectricPurple
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) selectedColor else DarkNavySurface,
        border = BorderStroke(1.dp, if (selected) selectedColor else CardBorderNavy),
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 52.dp)
          .clip(RoundedCornerShape(16.dp))
          .clickable(enabled = enabled || selected) { onSelect(env) }
          .testTag("quick_env_${env.name}")
      ) {
        Column(
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
          LtrContent {
            Text(
              text = label,
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.ExtraBold,
              color = if (selected) OnAccent else TextSecondary,
              maxLines = 1,
              softWrap = false
            )
          }
          if (env == BinanceEnvironment.TESTNET) {
            Text(
              text = strings.quickTestnetVirtualLabel,
              style = MaterialTheme.typography.labelSmall,
              color = if (selected) OnAccent else WarningAmber,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
        }
      }
    }
  }
}

@Composable
private fun TestnetKeysCard(
  strings: AppStrings,
  savedKeyMasked: String?,
  isSaving: Boolean,
  hasOpenPosition: Boolean = false,
  onSave: (String, String) -> Unit,
  onDelete: () -> Unit
) {
  var apiKeyInput by remember { mutableStateOf("") }
  var apiSecretInput by remember { mutableStateOf("") }
  var showDeleteConfirm by remember { mutableStateOf(false) }

  if (savedKeyMasked != null) {
    // Saved state: the entry card disappears entirely. Only a small masked
    // status line and a single Revoke button remain, per user request.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
      ) {
        Icon(Icons.Default.Shield, contentDescription = null, tint = ProfitEmerald, modifier = Modifier.size(18.dp))
        LtrContent {
          Text(
            text = strings.quickSavedKeyLabel.replace("{masked}", savedKeyMasked),
            style = MaterialTheme.typography.labelMedium,
            color = ProfitEmerald,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
        StatusPill(strings.quickTestnetLabel, WarningAmber)
      }
      PremiumOutlinedButton(
        text = strings.revokeKeysLabel,
        onClick = { showDeleteConfirm = true },
        accentColor = LossCrimson,
        leadingIcon = Icons.Default.Close,
        modifier = Modifier.fillMaxWidth().testTag("quick_testnet_revoke_btn")
      )
    }
  } else {
    TerminalCard(
      containerColor = WarningAmberBg,
      borderColor = WarningAmber.copy(alpha = 0.7f),
      padding = 14.dp
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Shield, contentDescription = null, tint = WarningAmber, modifier = Modifier.size(20.dp))
        Text(
          strings.quickTestnetKeysTitle,
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
          maxLines = 2,
          modifier = Modifier.weight(1f)
        )
        StatusPill(strings.quickTestnetLabel, WarningAmber)
      }
      Text(strings.quickWhereGetKeysLabel, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
      Text(strings.quickTestnetKeysHint, style = MaterialTheme.typography.labelSmall, color = TextMuted)
      Text(
        text = strings.quickNoTestnetKeyLabel,
        style = MaterialTheme.typography.labelMedium,
        color = TextSecondary,
        fontWeight = FontWeight.SemiBold
      )
      PremiumTextField(
        label = strings.quickApiKeyLabel,
        value = apiKeyInput,
        onValueChange = { apiKeyInput = it },
        modifier = Modifier.fillMaxWidth().testTag("quick_testnet_api_key_input"),
        accentColor = WarningAmber
      )
      PremiumTextField(
        label = strings.quickApiSecretLabel,
        value = apiSecretInput,
        onValueChange = { apiSecretInput = it },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().testTag("quick_testnet_api_secret_input"),
        accentColor = WarningAmber
      )
      PremiumButton(
        text = strings.quickTestAndSaveLabel,
        onClick = {
          val key = apiKeyInput
          val secret = apiSecretInput
          // Clear the fields immediately; secrets never linger in UI state.
          apiKeyInput = ""
          apiSecretInput = ""
          onSave(key, secret)
        },
        isLoading = isSaving,
        accentColor = WarningAmber,
        modifier = Modifier.fillMaxWidth().testTag("quick_testnet_save_btn")
      )
    }
  }

  if (showDeleteConfirm) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      title = { Text(strings.quickDeleteTestnetConfirmTitle) },
      text = {
        Text(
          strings.quickDeleteTestnetConfirmBody +
            if (hasOpenPosition) "\n\n" + strings.revokeOpenPositionWarning else ""
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            showDeleteConfirm = false
            onDelete()
          },
          modifier = Modifier.heightIn(min = 52.dp).testTag("quick_testnet_delete_confirm_btn")
        ) { Text(strings.quickConfirmLabel) }
      },
      dismissButton = {
        TextButton(
          onClick = { showDeleteConfirm = false },
          modifier = Modifier.heightIn(min = 52.dp)
        ) {
          Text(strings.cancelLabel)
        }
      }
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AllCoinsSheet(
  strings: AppStrings,
  markets: List<QuickMarketOption>,
  isLoading: Boolean,
  marketsError: String?,
  selectedSymbol: String,
  favoritePairs: List<String>,
  amountUsdt: Double,
  maxTradeAmountUsdt: Double,
  leverage: Int,
  availableUsdt: Double,
  accountConnected: Boolean,
  onDismiss: () -> Unit,
  onSelect: (String) -> Unit,
  onToggleFavorite: (String) -> Unit,
  onRetry: () -> Unit
) {
  var query by remember { mutableStateOf("") }
  var debouncedQuery by remember { mutableStateOf("") }
  var displayLimit by remember { mutableStateOf(80) }
  var sorted by remember {
    mutableStateOf<List<Pair<QuickMarketOption, QuickEligibility>>>(emptyList())
  }

  LaunchedEffect(query) {
    delay(250L)
    debouncedQuery = query
    displayLimit = 80
  }
  LaunchedEffect(
    markets, debouncedQuery, amountUsdt, maxTradeAmountUsdt,
    leverage, availableUsdt, accountConnected
  ) {
    sorted = withContext(Dispatchers.Default) {
      QuickMarketCatalog.sortForPicker(
        QuickMarketCatalog.filterByQuery(markets, debouncedQuery)
      ) { option ->
        QuickMarketCatalog.eligibility(
          option = option,
          amountUsdt = amountUsdt,
          maxTradeAmountUsdt = maxTradeAmountUsdt,
          leverage = leverage,
          availableUsdt = availableUsdt,
          accountConnected = accountConnected
        )
      }
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = DarkNavySurface
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          strings.quickAllCoinsLabel,
          style = MaterialTheme.typography.titleLarge,
          color = TextPrimary,
          fontWeight = FontWeight.Bold,
          maxLines = 1
        )
        Text(
          strings.quickCoinsCountLabel.replace("{count}", markets.size.toString()),
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
          maxLines = 1
        )
      }
      PremiumTextField(
        label = strings.quickSearchCoinHint,
        value = query,
        onValueChange = { query = it },
        leadingIcon = Icons.Default.Search,
        modifier = Modifier.fillMaxWidth().testTag("quick_coin_search_input"),
        accentColor = CyanGlow
      )
      when {
        isLoading && markets.isEmpty() -> {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(vertical = 24.dp)
          ) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            Text(strings.quickMarketsLoadingLabel, color = TextSecondary)
          }
        }
        markets.isEmpty() -> {
          Text(
            text = marketsError ?: strings.quickMarketsErrorLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = LossCrimson
          )
          PremiumOutlinedButton(
            text = strings.refreshBalanceLabel,
            onClick = onRetry,
            accentColor = CyanGlow,
            modifier = Modifier.fillMaxWidth().testTag("quick_coins_retry_btn")
          )
        }
        sorted.isEmpty() -> {
          Text(
            strings.quickNoCoinsFoundLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            modifier = Modifier.padding(vertical = 24.dp)
          )
        }
        else -> {
          LazyColumn(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 520.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
          ) {
            items(sorted.take(displayLimit), key = { it.first.symbol }) { (option, eligibility) ->
              QuickCoinRow(
                strings = strings,
                option = option,
                eligibility = eligibility,
                selected = option.symbol == selectedSymbol,
                isFavorite = option.symbol in favoritePairs,
                onSelect = { onSelect(option.symbol) },
                onToggleFavorite = { onToggleFavorite(option.symbol) }
              )
            }
            if (sorted.size > displayLimit) {
              item {
                PremiumOutlinedButton(
                  text = "${strings.quickShowMoreCoinsLabel} (${sorted.size - displayLimit})",
                  onClick = { displayLimit += 80 },
                  accentColor = CyanGlow,
                  modifier = Modifier.fillMaxWidth().testTag("quick_coins_show_more_btn")
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun QuickCoinRow(
  strings: AppStrings,
  option: QuickMarketOption,
  eligibility: QuickEligibility,
  selected: Boolean,
  isFavorite: Boolean,
  onSelect: () -> Unit,
  onToggleFavorite: () -> Unit
) {
  val badgeColor = when (eligibility.kind) {
    QuickEligibilityKind.ELIGIBLE -> ProfitEmerald
    QuickEligibilityKind.UNKNOWN -> TextMuted
    else -> WarningAmber
  }
  val badgeText = when (eligibility.kind) {
    QuickEligibilityKind.ELIGIBLE -> strings.quickEligibleLabel
    QuickEligibilityKind.NEEDS_AMOUNT -> strings.quickNeedsAmountLabel
      .replace("{amount}", "%.2f".format(eligibility.requiredUsdt))
    QuickEligibilityKind.NEEDS_BALANCE -> strings.quickNeedsBalanceLabel
      .replace("{amount}", "%.2f".format(eligibility.requiredUsdt))
    QuickEligibilityKind.EXCEEDS_MAX_TRADE -> strings.quickExceedsMaxLabel
    QuickEligibilityKind.UNKNOWN -> strings.quickMinOrderLabel
      .replace("{amount}", "%.2f".format(eligibility.minNotionalUsdt))
  }
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = if (selected) ElectricPurple.copy(alpha = 0.14f) else ObsidianSurface,
    border = BorderStroke(
      1.dp,
      if (selected) ElectricPurple else CardBorderNavy
    ),
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 56.dp)
      .clip(RoundedCornerShape(16.dp))
      .clickable { onSelect() }
      .testTag("quick_coin_${option.symbol}")
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LtrContent {
          Text(
            option.symbol.removeSuffix("USDT") + "/USDT",
            style = MaterialTheme.typography.labelLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
          )
        }
        Text(
          text = strings.quickMinOrderLabel
            .replace("{amount}", "%.2f".format(eligibility.minNotionalUsdt)),
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
          maxLines = 1
        )
      }
      Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LtrContent {
          Text(
            if (option.lastPrice > 0.0) formatCryptoPrice(option.lastPrice) else "--",
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
          )
        }
        LtrContent {
          Text(
            "${if (option.changePct >= 0) "+" else ""}${"%.1f".format(option.changePct)}%",
            style = MaterialTheme.typography.labelSmall,
            color = if (option.changePct >= 0) ProfitEmerald else LossCrimson,
            maxLines = 1,
            softWrap = false
          )
        }
      }
      StatusPill(badgeText, badgeColor)
      IconButton(
        onClick = onToggleFavorite,
        modifier = Modifier.size(48.dp).testTag("quick_fav_${option.symbol}")
      ) {
        Icon(
          imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
          contentDescription = if (isFavorite) {
            strings.quickRemoveFavoriteLabel
          } else {
            strings.quickAddFavoriteLabel
          },
          tint = if (isFavorite) WarningAmber else TextMuted,
          modifier = Modifier.size(22.dp)
        )
      }
    }
  }
}
