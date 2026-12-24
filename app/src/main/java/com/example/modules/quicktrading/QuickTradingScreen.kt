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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.example.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun QuickTradingScreen(
  strings: AppStrings = stringsFor("ar"),
  viewModel: QuickTradingViewModel,
  onOpenTradingCenter: () -> Unit = {},
  onOpenBinanceConnection: () -> Unit = {}
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedTab by remember { mutableStateOf("trade") }

  val symbol = state.config.selectedSymbol
  val livePrice = state.livePrices[symbol] ?: state.candles.lastOrNull()?.close ?: 0.0
  val changePct = state.liveChangePct[symbol] ?: 0.0
  val acc = state.account
  val isReady = acc.connected && acc.isMainnet && acc.futuresEnabled && acc.withdrawalsDisabled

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
                text = if (acc.viaDirectBypass) strings.directMainnetLabel else strings.binanceMainnetLabel,
                color = if (isReady) OnHeroGold else androidx.compose.ui.graphics.Color(0xFFFFB3BC)
              )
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
              text = if (acc.viaDirectBypass) strings.quickHeroSubDirect else strings.quickHeroSub,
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
              text = strings.availableUsdtRealLabel,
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
            if (!isReady) {
              GradientButton(
                text = strings.keysLabel,
                onClick = onOpenBinanceConnection,
                gradient = GoldGradient,
                contentColor = InkGreen,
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

    // Account blocker warning if not ready for real Mainnet execution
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
          PremiumOutlinedButton(
            text = strings.openBinanceConnectionLabel,
            onClick = onOpenBinanceConnection,
            accentColor = WarningAmber,
            modifier = Modifier.fillMaxWidth()
          )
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
            state.config.favoritePairs.forEach { pair ->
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
          }
        }

        // Active real timed position (max 1)
        state.activePosition?.let { pos ->
          item {
            ActiveRealQuickPositionCard(
              strings = strings,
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
            if (sig != null) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                ConfidenceRing(
                  fraction = (sig.confidence / 100f).coerceIn(0f, 1f),
                  color = dirColor,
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
                  Text(sig.rationale, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
              }
              Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickStatChip("RSI 14", "%.1f".format(sig.rsi14), CyanGlow, Modifier.weight(1f))
                QuickStatChip("EMA", sig.emaTrend, ElectricPurple, Modifier.weight(1f))
                QuickStatChip(strings.volumeWordLabel, "${"%.1f".format(sig.volumeRatio)}x", TextPrimary, Modifier.weight(1f))
              }
            }
          }
        }

        // Execution Ticket
        item {
          TerminalCard(containerColor = DarkNavySurface, borderColor = ElectricPurple.copy(alpha = 0.5f), padding = 14.dp) {
            Text(strings.timedDurationLabel, style = MaterialTheme.typography.labelMedium, color = TextSecondary, fontWeight = FontWeight.SemiBold, maxLines = 2)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              QuickTradeDuration.entries.forEach { dur ->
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
            val effectiveNotional = QuickTradingEngine.effectiveNotionalUsdt(state.config.defaultAmountUsdt)
            val estMargin = effectiveNotional / state.config.leverage.coerceAtLeast(1) + effectiveNotional * 0.001
            MetricKeyValueRow(
              label = strings.estMarginFeesLabel
                .replace("{lev}", state.config.leverage.toString())
                .replace("{notional}", "%.2f".format(effectiveNotional)),
              value = "$${"%.2f".format(estMargin)} USDT",
              valueColor = if (acc.connected && estMargin <= acc.availableUsdt) ProfitEmerald else WarningAmber
            )
            if (state.config.defaultAmountUsdt < QuickTradingEngine.TYPICAL_MIN_NOTIONAL_USDT) {
              Text(
                text = strings.smallBalanceNote,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
              )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              Button(
                onClick = { viewModel.placeQuickTrade(QuickDirection.UP) },
                enabled = !state.isSubmittingOrder && state.activePosition == null,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("quick_trade_up_btn"),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ProfitEmerald, contentColor = OnHeroText)
              ) {
                Icon(Icons.Default.ArrowUpward, contentDescription = strings.upLongLabel, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (state.isSubmittingOrder) strings.sendingLabel else strings.upLongLabel, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
              }
              Button(
                onClick = { viewModel.placeQuickTrade(QuickDirection.DOWN) },
                enabled = !state.isSubmittingOrder && state.activePosition == null,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("quick_trade_down_btn"),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LossCrimson, contentColor = OnHeroText)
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
          TerminalCard(containerColor = DarkNavySurface, borderColor = CardBorderNavy, padding = 14.dp) {
            SectionHeaderRow(strings.realizedStatsTitle, strings.realizedStatsSub)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              QuickStatChip(strings.totalWordLabel, "${state.stats.totalTrades}", TextPrimary, Modifier.weight(1f))
              QuickStatChip("W / L", "${state.stats.winningTrades}/${state.stats.losingTrades}", CyanGlow, Modifier.weight(1f))
              QuickStatChip(strings.winRateLabel, "${"%.1f".format(state.stats.winRatePct)}%", ProfitEmerald, Modifier.weight(1f))
            }
            MetricKeyValueRow(strings.totalRealizedProfitLabel, "+$${"%.2f".format(state.stats.totalRealizedProfitUsdt)}", ProfitEmerald)
            MetricKeyValueRow(strings.totalRealizedLossLabel, "-$${"%.2f".format(state.stats.totalRealizedLossUsdt)}", LossCrimson)
            MetricKeyValueRow(strings.totalFeesLabel, "$${"%.4f".format(state.stats.totalFeesUsdt)}", WarningAmber)
            MetricKeyValueRow(
              strings.netProfitAfterFeesLabel,
              "${if (state.stats.netProfitAfterFeesUsdt >= 0) "+" else ""}$${"%.2f".format(state.stats.netProfitAfterFeesUsdt)}",
              if (state.stats.netProfitAfterFeesUsdt >= 0) ProfitEmerald else LossCrimson
            )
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
          items(state.history, key = { it.id }) { trade ->
            QuickClosedTradeCard(strings, trade)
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
          items(state.auditLog, key = { it.id }) { entry ->
            QuickAuditRow(entry)
          }
        }
      }

      "settings" -> {
        item {
          QuickRiskSettingsCard(
            strings = strings,
            config = state.config,
            onSave = { amt, lev, minC, maxT, maxD, cool, notif ->
              viewModel.updateSettings(amt, lev, minC, maxT, maxD, cool, notif)
            }
          )
        }
      }
    }

    item { Spacer(modifier = Modifier.height(16.dp)) }
  }
}

@Composable
private fun ActiveRealQuickPositionCard(
  strings: AppStrings,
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
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusPill("${position.side} ${position.leverage}x", if (position.side == "LONG") ProfitEmerald else LossCrimson)
        StatusPill(position.orderStatus, CyanGlow)
        Text(position.symbol, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
      }
      Text(formatQuickTimer(remSec), style = MaterialTheme.typography.titleLarge, color = CyanGlow, fontWeight = FontWeight.ExtraBold)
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
      modifier = Modifier.fillMaxWidth().testTag("quick_close_active_btn")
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
    Text("${strings.entryReasonLabel}: ${t.aiEntryReason}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    Text("${strings.exitReasonLabel}: ${t.exitReason} • ${strings.openWordLabel} #${t.openOrderId} • ${strings.closeWordLabel} #${t.closeOrderId}", style = MaterialTheme.typography.labelSmall, color = CyanGlow)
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
      PremiumTextField(strings.autoMinConfLabel, minConf, { minConf = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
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
        value = (minConf.toFloatOrNull() ?: config.minAutoConfidence.toFloat()).coerceIn(0f, 100f),
        onValueChange = { minConf = it.toInt().coerceIn(0, 100).toString() },
        valueRange = 0f..100f,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_confidence_slider")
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
          minConf.toIntOrNull() ?: config.minAutoConfidence,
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
