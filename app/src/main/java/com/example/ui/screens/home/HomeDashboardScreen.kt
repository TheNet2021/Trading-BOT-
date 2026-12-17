package com.example.ui.screens.home

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.fastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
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
import kotlin.math.abs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.LiveStreamPill
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.OrderEligibilityPanel
import com.example.ui.components.PriceFlashText
import com.example.ui.components.RankedCandidatesPanel
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.SelfDiagnosisCard
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.ElevatedNavySurface
import com.example.ui.theme.GlassBorder
import com.example.ui.theme.GlassGradient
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
fun HomeDashboardScreen(
  aiConfig: AiConfig?,
  aiDecisionLog: AiDecisionLog?,
  binanceStatus: BinanceStatus?,
  engineState: EngineState?,
  openOrders: List<OpenOrder>,
  positions: List<SpotPosition>,
  trades: List<TradeRecord>,
  config: TradingConfig?,
  userProfile: UserProfile?,
  onStartEngine: () -> Unit,
  onStopEngine: () -> Unit,
  onOpenTrade: (symbol: String) -> Unit,
  onOpenAiCenter: () -> Unit,
  onOpenPortfolio: () -> Unit,
  onOpenNotifications: () -> Unit,
  onOpenTools: () -> Unit,
  onOpenStrategies: () -> Unit,
  onOpenSettings: () -> Unit,
  onEngineStatusChanged: (Boolean) -> Unit,
  onToggleAutoTrade: (Boolean) -> Unit,
  onOpenScanner: (ScannerCategory) -> Unit,
  onOpenCoinDetail: (String) -> Unit,
  onOpenTradeTerminal: () -> Unit,
  onOpenAiPerformance: () -> Unit,
  onOpenLogs: () -> Unit,
  onOpenOrderDetails: (OpenOrder) -> Unit,
  onOpenPositionDetails: (SpotPosition) -> Unit,
  onOpenTradeHistory: () -> Unit,
  onOpenEditConfig: () -> Unit,
  onOpenAuth: () -> Unit,
  onSignedOut: () -> Unit,
) {
  val accents = LocalNemotradeAccents.current
  val scrollState = rememberScrollState()
  val isEngineRunning = engineState?.status == "RUNNING" || engineState?.status == "CONNECTED"
  val balance = userProfile?.usdtBalance ?: 0.0
  val equity = userProfile?.equity ?: balance
  val pnl = equity - balance
  val pnlColor = if (pnl >= 0) ProfitEmerald else LossCrimson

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
      .verticalScroll(scrollState)
  ) {
    Box(modifier = Modifier.fillMaxWidth()) {
      // Premium hero balance card
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, top = 24.dp, bottom = 12.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.5f),
        glowColor = ElectricPurple.copy(alpha = 0.15f)
      ) {
        Column(modifier = Modifier.padding(20.dp)) {
          Text("Account Balance", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
          Spacer(modifier = Modifier.height(8.dp))
          Text(
            text = formatCryptoPrice(balance),
            style = MaterialTheme.typography.displaySmall.copy(
              fontWeight = FontWeight.Bold,
              color = TextPrimary,
              letterSpacing = -0.5.dp.toFloat()
            )
          )
          Spacer(modifier = Modifier.height(4.dp))
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              imageVector = Icons.Default.TrendingUp,
              contentDescription = null,
              tint = pnlColor,
              modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = "${if (pnl >= 0) "+" else ""}${formatCryptoPrice(pnl)}",
              style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Medium,
                color = pnlColor
              )
            )
          }
          Spacer(modifier = Modifier.height(12.dp))
          Row(horizontalArrangement = Arrangement.spaceBetween) {
            MetricKeyValueRow(
              label = "EQUITY",
              value = formatCryptoPrice(equity),
              color = ElectricBlue
            )
            MetricKeyValueRow(
              label = "24H VOLUME",
              value = formatCryptoPrice(userProfile?.volume24h ?: 0.0),
              color = ElectricPurple
            )
            MetricKeyValueRow(
              label = "WIN RATE",
              value = "${userProfile?.winRate ?: 0}%",
              color = ProfitEmerald
            )
          }
        }
      }

      // Engine status bar
      GlassCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, bottom = 12.dp),
        borderColor = CardBorderNavy.copy(alpha = 0.5f),
        glowColor = if (isEngineRunning) ProfitEmerald.copy(alpha = 0.15f) else LossCrimson.copy(alpha = 0.15f)
      ) {
        Row(
          modifier = Modifier.padding(16.dp),
          horizontalArrangement = Arrangement.spaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text("Trading Engine", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
              text = engineState?.status?.uppercase(Locale.ROOT) ?: "DISCONNECTED",
              style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Medium,
                color = if (isEngineRunning) ProfitEmerald else TextMuted
              )
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PremiumButton(
              text = if (isEngineRunning) "STOP" else "START",
              onClick = { if (isEngineRunning) onStopEngine() else onStartEngine() },
              modifier = Modifier.width(80.dp),
              enabled = true,
              loading = false,
              color = if (isEngineRunning) LossCrimson else ProfitEmerald
            )
            PremiumOutlinedButton(
              text = "CONFIG",
              onClick = onOpenEditConfig,
              modifier = Modifier.width(80.dp)
            )
          }
        }
      }

      // Quick action chips
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        PremiumButton(
          text = "NEW TRADE",
          onClick = onOpenTradeTerminal,
          color = ElectricPurple
        )
        PremiumOutlinedButton(
          text = "MARKETS",
          onClick = { onOpenScanner(ScannerCategory.ALL) }
        )
        PremiumOutlinedButton(
          text = "POSITIONS",
          onClick = onOpenPortfolio
        )
        PremiumOutlinedButton(
          text = "NOTIFICATIONS",
          onClick = onOpenNotifications
        )
      }

      // Live ticker stream
      LiveStreamPill(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, bottom = 16.dp),
        tickers = openOrders.map { it.symbol }
      )

      // Scanner section
      SectionHeaderRow(
        title = "Market Scanner",
        subtitle = "AI-ranked opportunities",
        onSeeAll = { onOpenScanner(ScannerCategory.ALL) },
        modifier = Modifier.padding(horizontal = 16.dp, bottom = 12.dp)
      )

      RankedCandidatesPanel(
        modifier = Modifier.fillMaxWidth(),
        onCandidateClick = onOpenCoinDetail,
        onScannerClick = onOpenScanner
      )

      // Order eligibility panel
      OrderEligibilityPanel(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, bottom = 16.dp),
        onOpenTradeTerminal = onOpenTradeTerminal
      )

      // Open orders section
      SectionHeaderRow(
        title = "Open Orders",
        subtitle = "${openOrders.size} active positions",
        onSeeAll = onOpenTradeHistory,
        modifier = Modifier.padding(horizontal = 16.dp, bottom = 12.dp)
      )

      if (openOrders.isEmpty()) {
        EmptyStatePanel(
          icon = Icons.Default.AssignmentTurnedIn,
          title = "No open orders",
          subtitle = "Start trading to see your active positions here.",
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, bottom = 24.dp)
        )
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, bottom = 24.dp),
          contentPadding = PaddingValues(0)
        ) {
          items(openOrders, key = { it.orderId }) { order ->
            GlassCard(
              modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
              borderColor = CardBorderNavy.copy(alpha = 0.4f)
            ) {
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(16.dp)
                  .clickable { onOpenOrderDetails(order) }
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column {
                    Text(order.symbol, style = MaterialTheme.typography.titleMedium.copy(
                      fontWeight = FontWeight.Bold,
                      color = TextPrimary
                    ))
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                      text = order.side.uppercase(Locale.ROOT),
                      style = MaterialTheme.typography.labelSmall.copy(
                        color = if (order.side == "BUY") ProfitEmerald else LossCrimson,
                        fontWeight = FontWeight.Medium
                      )
                    )
                  }
                  Spacer(modifier = Modifier.weight(1f))
                  Column(horizontalAlignment = Alignment.End) {
                    Text(
                      text = formatCryptoPrice(order.price),
                      style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                      )
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                      text = formatCryptoPrice(order.quantity),
                      style = MaterialTheme.typography.bodySmall.copy(
                        color = TextMuted
                      )
                    )
                  }
                }
              }
            }
          }
        }
      }

      // Self diagnosis card
      SelfDiagnosisCard(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, bottom = 24.dp),
        onOpenDiagnostics = { /* handled by nav */ }
      )
    }
  }
}