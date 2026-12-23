package com.example.modules.quicktrading

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.formatCryptoPrice
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlowHeroCard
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
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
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
import kotlin.math.abs

@Composable
fun QuickTradingScreen(
  viewModel: QuickTradingViewModel,
  onOpenTradingCenter: () -> Unit = {}
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedTab by remember { mutableStateOf("trade") }
  var showResetDialog by remember { mutableStateOf(false) }

  val symbol = state.config.selectedSymbol
  val livePrice = state.livePrices[symbol] ?: state.candles.lastOrNull()?.close ?: 0.0
  val changePct = state.liveChangePct[symbol] ?: 0.0

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .background(DeepBlack),
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    // 1. Simulation Mode Header & Balance Hero
    item {
      GlowHeroCard(borderColor = ElectricPurple.copy(alpha = 0.6f)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              StatusPill("SIMULATION MODE", WarningAmber)
              StatusPill("ISOLATED", CyanGlow)
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = "AI Quick Trading",
              style = MaterialTheme.typography.titleLarge,
              color = TextPrimary,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = "Virtual balance • Live Binance 1m market feed • No verified binary broker API connected",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary
            )
          }
          IconButton(
            onClick = { viewModel.refreshAnalysisNow() },
            modifier = Modifier.testTag("quick_refresh_btn")
          ) {
            Icon(Icons.Default.Refresh, contentDescription = "Refresh analysis", tint = CyanGlow)
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Bottom
        ) {
          Column {
            Text("Virtual Balance", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = "$${"%.2f".format(state.config.balanceUsdt)}",
              style = MaterialTheme.typography.headlineMedium,
              color = TextPrimary,
              fontWeight = FontWeight.ExtraBold
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PremiumOutlinedButton(
              text = "Top Up",
              onClick = { showResetDialog = true },
              accentColor = CyanGlow,
              modifier = Modifier.testTag("quick_topup_btn")
            )
            PremiumOutlinedButton(
              text = "Hub",
              onClick = onOpenTradingCenter,
              accentColor = ElectricPurple,
              modifier = Modifier.testTag("quick_open_hub_btn")
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          MiniStatChip(
            label = "Win Rate",
            value = "${"%.1f".format(state.stats.winRatePct)}%",
            color = if (state.stats.winRatePct >= 55.0) ProfitEmerald else TextPrimary,
            modifier = Modifier.weight(1f)
          )
          MiniStatChip(
            label = "Active",
            value = "${state.activeTrades.size}/${state.config.maxConcurrentTrades}",
            color = CyanGlow,
            modifier = Modifier.weight(1f)
          )
          MiniStatChip(
            label = "Net PnL",
            value = "${if (state.stats.netPnlUsdt >= 0) "+" else ""}$${"%.2f".format(state.stats.netPnlUsdt)}",
            color = if (state.stats.netPnlUsdt >= 0) ProfitEmerald else LossCrimson,
            modifier = Modifier.weight(1f)
          )
        }
      }
    }

    // 2. Module-local feedback banner
    if (!state.bannerMessage.isNullOrBlank()) {
      item {
        TerminalCard(
          containerColor = ObsidianSurface,
          borderColor = ElectricPurple.copy(alpha = 0.55f),
          padding = 12.dp,
          onClick = { viewModel.clearBanner() }
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = state.bannerMessage.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              color = TextPrimary,
              modifier = Modifier.weight(1f)
            )
            Text("Dismiss", style = MaterialTheme.typography.labelSmall, color = CyanGlow)
          }
        }
      }
    }

    // 3. Segmented Navigation Tabs
    item {
      SegmentedTabRow(
        options = listOf(
          "trade" to "Trade",
          "active" to "Active (${state.activeTrades.size})",
          "history" to "History",
          "settings" to "Settings"
        ),
        selectedKey = selectedTab,
        onSelect = { selectedTab = it },
        modifier = Modifier.testTag("quick_tabs")
      )
    }

    when (selectedTab) {
      "trade" -> {
        // Pair Selector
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
              val chgColor = if (chg >= 0.0) ProfitEmerald else LossCrimson
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) ElectricPurple.copy(alpha = 0.22f) else DarkNavySurface,
                border = BorderStroke(
                  1.dp,
                  if (selected) ElectricPurple else CardBorderNavy
                ),
                modifier = Modifier
                  .heightIn(min = 48.dp)
                  .clip(RoundedCornerShape(14.dp))
                  .clickable { viewModel.selectSymbol(pair) }
                  .testTag("quick_pair_$pair")
              ) {
                Column(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                  horizontalAlignment = Alignment.Start
                ) {
                  Text(
                    text = pair.removeSuffix("USDT") + "/USDT",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) TextPrimary else TextSecondary,
                    fontWeight = FontWeight.Bold
                  )
                  Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                      text = if (px > 0.0) formatCryptoPrice(px) else "--",
                      style = MaterialTheme.typography.labelSmall,
                      color = TextMuted
                    )
                    Text(
                      text = "${if (chg >= 0) "+" else ""}${"%.1f".format(chg)}%",
                      style = MaterialTheme.typography.labelSmall,
                      color = chgColor
                    )
                  }
                }
              }
            }
          }
        }

        // Live Candlestick Chart Card
        item {
          TerminalCard(
            containerColor = DarkNavySurface,
            borderColor = CardBorderNavy,
            padding = 12.dp
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column {
                Text(
                  text = "$symbol • 1m Live Chart",
                  style = MaterialTheme.typography.titleMedium,
                  color = TextPrimary,
                  fontWeight = FontWeight.Bold
                )
                Text(
                  text = "Payout ${(state.config.payoutRate * 100).toInt()}% • ${state.candles.size} bars",
                  style = MaterialTheme.typography.labelSmall,
                  color = TextMuted
                )
              }
              Column(horizontalAlignment = Alignment.End) {
                PriceFlashText(
                  price = livePrice,
                  formatted = if (livePrice > 0.0) formatCryptoPrice(livePrice) else "Loading...",
                  style = MaterialTheme.typography.titleLarge
                )
                Text(
                  text = "${if (changePct >= 0) "+" else ""}${"%.2f".format(changePct)}% (24h)",
                  style = MaterialTheme.typography.labelSmall,
                  color = if (changePct >= 0) ProfitEmerald else LossCrimson,
                  fontWeight = FontWeight.SemiBold
                )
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

            // Active positions on this chart pair with live countdown
            val pairActive = state.activeTrades.filter { it.symbol == symbol }
            if (pairActive.isNotEmpty()) {
              Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                pairActive.forEach { trade ->
                  ActiveQuickTradeRow(
                    trade = trade,
                    livePrice = state.livePrices[trade.symbol] ?: livePrice,
                    nowMs = state.nowMs
                  )
                }
              }
            }
          }
        }

        // AI Market Direction Analysis Card
        item {
          val sig = state.aiSignal
          val dirColor = when (sig?.direction) {
            QuickDirection.UP -> ProfitEmerald
            QuickDirection.DOWN -> LossCrimson
            else -> WarningAmber
          }
          TerminalCard(
            containerColor = ObsidianSurface,
            borderColor = dirColor.copy(alpha = 0.5f),
            padding = 14.dp
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = "AI Analysis", tint = CyanGlow, modifier = Modifier.size(20.dp))
                Text(
                  text = "AI Direction Analysis",
                  style = MaterialTheme.typography.titleMedium,
                  color = TextPrimary,
                  fontWeight = FontWeight.Bold
                )
              }
              StatusPill(
                text = sig?.let { "${it.direction.name} ${it.confidence}%" } ?: "ANALYZING",
                color = dirColor
              )
            }

            if (sig != null) {
              LinearProgressIndicator(
                progress = { (sig.confidence / 100f).coerceIn(0f, 1f) },
                color = dirColor,
                trackColor = ElevatedNavySurface,
                modifier = Modifier
                  .fillMaxWidth()
                  .height(7.dp)
                  .clip(RoundedCornerShape(999.dp))
              )
              Text(
                text = sig.rationale,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
              )
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
              ) {
                MiniStatChip("RSI 14", "%.1f".format(sig.rsi14), CyanGlow, Modifier.weight(1f))
                MiniStatChip("EMA", sig.emaTrend, ElectricPurple, Modifier.weight(1f))
                MiniStatChip("Vol", "${"%.1f".format(sig.volumeRatio)}x", TextPrimary, Modifier.weight(1f))
              }
            } else {
              Text(
                text = "Collecting live 1m candles to evaluate UP/DOWN momentum...",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
              )
            }
          }
        }

        // Trade Execution Ticket (Duration, Amount, UP/DOWN Buttons, Auto-Trade)
        item {
          TerminalCard(
            containerColor = DarkNavySurface,
            borderColor = ElectricPurple.copy(alpha = 0.45f),
            padding = 14.dp
          ) {
            Text(
              text = "Trade Duration",
              style = MaterialTheme.typography.labelMedium,
              color = TextSecondary,
              fontWeight = FontWeight.SemiBold
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              QuickTradeDuration.entries.forEach { dur ->
                val selected = state.config.defaultDuration == dur
                Surface(
                  shape = RoundedCornerShape(12.dp),
                  color = if (selected) CyanGlow.copy(alpha = 0.2f) else ObsidianSurface,
                  border = BorderStroke(1.dp, if (selected) CyanGlow else CardBorderNavy),
                  modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { viewModel.selectDuration(dur) }
                    .testTag("quick_duration_${dur.label}")
                ) {
                  Row(
                    modifier = Modifier.padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Icon(
                      Icons.Default.Schedule,
                      contentDescription = null,
                      tint = if (selected) CyanGlow else TextMuted,
                      modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                      text = "${dur.minutes} min",
                      color = if (selected) TextPrimary else TextSecondary,
                      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    )
                  }
                }
              }
            }

            Spacer(modifier = Modifier.height(4.dp))
            var stakeInput by remember(state.config.defaultStakeUsdt) {
              mutableStateOf(
                if (state.config.defaultStakeUsdt % 1.0 == 0.0) {
                  state.config.defaultStakeUsdt.toInt().toString()
                } else {
                  "%.2f".format(state.config.defaultStakeUsdt)
                }
              )
            }
            PremiumTextField(
              label = "Trade Amount (USDT • Virtual)",
              value = stakeInput,
              onValueChange = { txt ->
                stakeInput = txt
                txt.toDoubleOrNull()?.let { viewModel.updateStake(it) }
              },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              accentColor = CyanGlow,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_stake_input")
            )

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              listOf(10.0, 25.0, 50.0, 100.0).forEach { preset ->
                Surface(
                  shape = RoundedCornerShape(10.dp),
                  color = ObsidianSurface,
                  border = BorderStroke(1.dp, CardBorderNavy),
                  modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { viewModel.updateStake(preset) }
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Text(
                      text = "$${preset.toInt()}",
                      style = MaterialTheme.typography.labelMedium,
                      color = CyanGlow,
                      fontWeight = FontWeight.Bold
                    )
                  }
                }
              }
            }

            val estProfit = state.config.defaultStakeUsdt * state.config.payoutRate
            MetricKeyValueRow(
              label = "Potential Payout (${(state.config.payoutRate * 100).toInt()}%)",
              value = "+$${"%.2f".format(estProfit)} (Return $${"%.2f".format(state.config.defaultStakeUsdt + estProfit)})",
              valueColor = ProfitEmerald
            )

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
              Button(
                onClick = { viewModel.placeQuickTrade(QuickDirection.UP) },
                modifier = Modifier
                  .weight(1f)
                  .height(54.dp)
                  .testTag("quick_trade_up_btn"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                  containerColor = ProfitEmerald,
                  contentColor = DeepBlack
                )
              ) {
                Icon(Icons.Default.ArrowUpward, contentDescription = "UP", modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("UP", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
              }
              Button(
                onClick = { viewModel.placeQuickTrade(QuickDirection.DOWN) },
                modifier = Modifier
                  .weight(1f)
                  .height(54.dp)
                  .testTag("quick_trade_down_btn"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                  containerColor = LossCrimson,
                  contentColor = TextPrimary
                )
              ) {
                Icon(Icons.Default.ArrowDownward, contentDescription = "DOWN", modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("DOWN", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
              }
            }

            // AI Auto-Trading Toggle
            Surface(
              shape = RoundedCornerShape(14.dp),
              color = ObsidianSurface,
              border = BorderStroke(
                1.dp,
                if (state.config.autoTradeEnabled) ElectricPurple else CardBorderNavy
              ),
              modifier = Modifier.fillMaxWidth()
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = "AI Auto Trading (SIM)",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                  )
                  Text(
                    text = "Auto-enters when confidence ≥ ${state.config.minAutoConfidence}% • Cooldown ${state.config.cooldownSeconds}s",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                  )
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

      "active" -> {
        if (state.activeTrades.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Active Quick Trades",
              subtitle = "Open an UP or DOWN virtual position in the Trade tab or enable AI Auto Trading.",
              icon = Icons.Default.Schedule,
              actionLabel = "Go to Trade",
              onAction = { selectedTab = "trade" }
            )
          }
        } else {
          items(state.activeTrades, key = { it.id }) { trade ->
            ActiveQuickTradeRow(
              trade = trade,
              livePrice = state.livePrices[trade.symbol] ?: trade.entryPrice,
              nowMs = state.nowMs
            )
          }
        }
      }

      "history" -> {
        item {
          TerminalCard(
            containerColor = DarkNavySurface,
            borderColor = CardBorderNavy,
            padding = 14.dp
          ) {
            SectionHeaderRow(
              title = "Simulation Statistics",
              subtitle = "Isolated AI Quick Trading performance"
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              MiniStatChip("Total", "${state.stats.totalTrades}", TextPrimary, Modifier.weight(1f))
              MiniStatChip("W / L / T", "${state.stats.wins}/${state.stats.losses}/${state.stats.ties}", CyanGlow, Modifier.weight(1f))
              MiniStatChip("PF", "%.2f".format(state.stats.profitFactor), ElectricPurple, Modifier.weight(1f))
            }
            MetricKeyValueRow("Win Rate", "${"%.1f".format(state.stats.winRatePct)}%", ProfitEmerald)
            MetricKeyValueRow(
              "Today PnL",
              "${if (state.stats.todayPnlUsdt >= 0) "+" else ""}$${"%.2f".format(state.stats.todayPnlUsdt)}",
              if (state.stats.todayPnlUsdt >= 0) ProfitEmerald else LossCrimson
            )
            MetricKeyValueRow(
              "Best / Worst",
              "+$${"%.2f".format(state.stats.bestTradeUsdt)} / -$${"%.2f".format(abs(state.stats.worstTradeUsdt))}",
              TextPrimary
            )
            MetricKeyValueRow(
              "Win Streak (Current / Max)",
              "${state.stats.currentStreak} / ${state.stats.maxWinStreak}",
              CyanGlow
            )
            if (state.history.isNotEmpty()) {
              PremiumOutlinedButton(
                text = "Clear Quick History",
                onClick = { viewModel.clearHistory() },
                accentColor = LossCrimson,
                leadingIcon = Icons.Default.DeleteOutline,
                modifier = Modifier.fillMaxWidth()
              )
            }
          }
        }

        if (state.history.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Completed Trades Yet",
              subtitle = "Expired Simulation trades will appear here with exact entry/exit prices and payouts."
            )
          }
        } else {
          items(state.history, key = { it.id }) { trade ->
            QuickHistoryRow(trade = trade)
          }
        }
      }

      "settings" -> {
        item {
          QuickSettingsPanel(
            config = state.config,
            onSave = { stake, payout, minConf, maxConc, maxStake, maxDaily, cooldown, notif ->
              viewModel.updateSettings(stake, payout, minConf, maxConc, maxStake, maxDaily, cooldown, notif)
            },
            onResetBalance = { showResetDialog = true }
          )
        }
      }
    }

    item {
      Spacer(modifier = Modifier.height(16.dp))
    }
  }

  if (showResetDialog) {
    AlertDialog(
      onDismissRequest = { showResetDialog = false },
      containerColor = DarkNavySurface,
      title = { Text("Reset Virtual Balance", color = TextPrimary, fontWeight = FontWeight.Bold) },
      text = {
        Text(
          "Choose a starting virtual balance for AI Quick Trading (Simulation Mode). This never affects Main Trading or AI Signal Trading.",
          color = TextSecondary
        )
      },
      confirmButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TextButton(onClick = {
            viewModel.resetVirtualBalance(1000.0)
            showResetDialog = false
          }) {
            Text("$1,000", color = CyanGlow, fontWeight = FontWeight.Bold)
          }
          TextButton(onClick = {
            viewModel.resetVirtualBalance(5000.0)
            showResetDialog = false
          }) {
            Text("$5,000", color = ProfitEmerald, fontWeight = FontWeight.Bold)
          }
          TextButton(onClick = {
            viewModel.resetVirtualBalance(10000.0)
            showResetDialog = false
          }) {
            Text("$10,000", color = ElectricPurple, fontWeight = FontWeight.Bold)
          }
        }
      },
      dismissButton = {
        TextButton(onClick = { showResetDialog = false }) {
          Text("Cancel", color = TextMuted)
        }
      }
    )
  }
}

@Composable
private fun ActiveQuickTradeRow(
  trade: QuickTradeRecord,
  livePrice: Double,
  nowMs: Long
) {
  val remainingSec = ((trade.expiresAtMs - nowMs).coerceAtLeast(0L) / 1000L)
  val totalSec = (trade.duration.durationMs / 1000L).coerceAtLeast(1L)
  val progress = (1f - (remainingSec.toFloat() / totalSec.toFloat())).coerceIn(0f, 1f)
  val isWinning = when (trade.direction) {
    QuickDirection.UP -> livePrice > trade.entryPrice
    QuickDirection.DOWN -> livePrice < trade.entryPrice
    QuickDirection.NEUTRAL -> false
  }
  val accent = if (isWinning) ProfitEmerald else LossCrimson

  TerminalCard(
    containerColor = ObsidianSurface,
    borderColor = accent.copy(alpha = 0.6f),
    padding = 12.dp
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        StatusPill(trade.direction.name, if (trade.direction == QuickDirection.UP) ProfitEmerald else LossCrimson)
        Column {
          Text(
            text = "${trade.symbol} • ${trade.duration.label} (${trade.source})",
            style = MaterialTheme.typography.labelLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold
          )
          Text(
            text = "Entry ${formatCryptoPrice(trade.entryPrice)} → Live ${formatCryptoPrice(livePrice)}",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
          )
        }
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = formatSeconds(remainingSec),
          style = MaterialTheme.typography.titleMedium,
          color = CyanGlow,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = if (isWinning) "IN MONEY" else "OUT",
          style = MaterialTheme.typography.labelSmall,
          color = accent,
          fontWeight = FontWeight.Bold
        )
      }
    }
    LinearProgressIndicator(
      progress = { progress },
      color = accent,
      trackColor = ElevatedNavySurface,
      modifier = Modifier
        .fillMaxWidth()
        .height(5.dp)
        .clip(RoundedCornerShape(999.dp))
    )
    MetricKeyValueRow(
      label = "Stake $${"%.2f".format(trade.stakeUsdt)} (SIM)",
      value = if (isWinning) "Est +$${"%.2f".format(trade.stakeUsdt * trade.payoutRate)}" else "At risk -$${"%.2f".format(trade.stakeUsdt)}",
      valueColor = accent
    )
  }
}

@Composable
private fun QuickHistoryRow(trade: QuickTradeRecord) {
  val statusColor = when (trade.status) {
    QuickTradeStatus.WON -> ProfitEmerald
    QuickTradeStatus.LOST -> LossCrimson
    else -> WarningAmber
  }
  val timeFmt = remember { SimpleDateFormat("MMM dd HH:mm:ss", Locale.US) }
  val ts = timeFmt.format(Date(trade.closedAtMs ?: trade.openedAtMs))
  TerminalCard(
    containerColor = DarkNavySurface,
    borderColor = statusColor.copy(alpha = 0.45f),
    padding = 12.dp
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          StatusPill(trade.status.name, statusColor)
          StatusPill("SIM", WarningAmber)
          Text(
            text = "${trade.symbol} ${trade.direction.name}",
            style = MaterialTheme.typography.labelLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold
          )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "$ts • ${trade.duration.label} • ${trade.source}",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
        Text(
          text = "${formatCryptoPrice(trade.entryPrice)} → ${formatCryptoPrice(trade.exitPrice ?: trade.entryPrice)}",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = "${if (trade.pnlUsdt >= 0) "+" else ""}$${"%.2f".format(trade.pnlUsdt)}",
          style = MaterialTheme.typography.titleMedium,
          color = statusColor,
          fontWeight = FontWeight.ExtraBold
        )
        Text(
          text = "Stake $${"%.2f".format(trade.stakeUsdt)}",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted
        )
      }
    }
  }
}

@Composable
private fun QuickSettingsPanel(
  config: QuickTradingConfig,
  onSave: (Double, Double, Int, Int, Double, Double, Int, Boolean) -> Unit,
  onResetBalance: () -> Unit
) {
  var stake by remember(config.defaultStakeUsdt) { mutableStateOf("%.0f".format(config.defaultStakeUsdt)) }
  var payout by remember(config.payoutRate) { mutableStateOf("%.0f".format(config.payoutRate * 100.0)) }
  var minConf by remember(config.minAutoConfidence) { mutableStateOf(config.minAutoConfidence.toString()) }
  var maxConc by remember(config.maxConcurrentTrades) { mutableStateOf(config.maxConcurrentTrades.toString()) }
  var maxStake by remember(config.maxStakePerTradeUsdt) { mutableStateOf("%.0f".format(config.maxStakePerTradeUsdt)) }
  var maxDailyLoss by remember(config.maxDailyLossUsdt) { mutableStateOf("%.0f".format(config.maxDailyLossUsdt)) }
  var cooldown by remember(config.cooldownSeconds) { mutableStateOf(config.cooldownSeconds.toString()) }
  var notifications by remember(config.notificationsEnabled) { mutableStateOf(config.notificationsEnabled) }

  TerminalCard(
    containerColor = DarkNavySurface,
    borderColor = ElectricPurple.copy(alpha = 0.45f),
    padding = 14.dp
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Icon(Icons.Default.Tune, contentDescription = null, tint = ElectricPurple)
      Text("Quick Trading Settings", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
    }
    Text(
      text = "All parameters below are stored independently and never touch Main Trading or Binance balances.",
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Default Stake ($)", stake, { stake = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Sim Payout (%)", payout, { payout = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Auto Min Conf (%)", minConf, { minConf = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
      PremiumTextField("Max Concurrent", maxConc, { maxConc = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      PremiumTextField("Max Stake ($)", maxStake, { maxStake = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
      PremiumTextField("Max Daily Loss ($)", maxDailyLoss, { maxDailyLoss = it }, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    PremiumTextField("Duplicate Cooldown (sec)", cooldown, { cooldown = it }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Shield, contentDescription = null, tint = CyanGlow, modifier = Modifier.size(18.dp))
        Text("Push Notifications", color = TextPrimary, style = MaterialTheme.typography.bodyMedium)
      }
      Switch(checked = notifications, onCheckedChange = { notifications = it })
    }
    PremiumButton(
      text = "Save Quick Settings",
      onClick = {
        onSave(
          stake.toDoubleOrNull() ?: config.defaultStakeUsdt,
          ((payout.toDoubleOrNull() ?: (config.payoutRate * 100.0)) / 100.0),
          minConf.toIntOrNull() ?: config.minAutoConfidence,
          maxConc.toIntOrNull() ?: config.maxConcurrentTrades,
          maxStake.toDoubleOrNull() ?: config.maxStakePerTradeUsdt,
          maxDailyLoss.toDoubleOrNull() ?: config.maxDailyLossUsdt,
          cooldown.toIntOrNull() ?: config.cooldownSeconds,
          notifications
        )
      },
      accentColor = ElectricPurple,
      modifier = Modifier.fillMaxWidth().testTag("quick_save_settings_btn")
    )
    PremiumOutlinedButton(
      text = "Reset Virtual Balance",
      onClick = onResetBalance,
      accentColor = CyanGlow,
      modifier = Modifier.fillMaxWidth()
    )
  }
}

@Composable
private fun MiniStatChip(
  label: String,
  value: String,
  color: Color,
  modifier: Modifier = Modifier
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(ObsidianSurface)
      .border(1.dp, CardBorderNavy, RoundedCornerShape(12.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp),
    horizontalAlignment = Alignment.Start
  ) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(value, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
  }
}

private fun formatSeconds(totalSec: Long): String {
  val m = totalSec / 60L
  val s = totalSec % 60L
  return "%02d:%02d".format(m, s)
}
