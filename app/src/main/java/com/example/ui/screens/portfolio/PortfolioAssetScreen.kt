package com.example.ui.screens.portfolio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.CachedTickerEntity
import com.example.data.local.ClosedTradeReportEntity
import com.example.data.local.UnifiedPositionEntity
import com.example.data.model.BinanceStatus
import com.example.data.model.EngineState
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingConfig
import com.example.data.remote.BinanceBalanceDto
import com.example.data.remote.BinanceFuturesAccountResponse
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.domain.AppStrings
import com.example.domain.ProtectionStatus
import com.example.domain.StreamConnectionState
import com.example.domain.TradeOrigin
import com.example.domain.UnifiedTradeMath
import com.example.domain.formatCryptoPrice
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlowHeroCard
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PriceFlashText
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.InstitutionalIndigo
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftVioletGlow
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber

private data class AllocationSlice(
  val asset: String,
  val usdtValue: Double,
  val quantity: Double,
  val avgBuyPrice: Double,
  val currentPrice: Double,
  val unrealizedPnlUsdt: Double,
  val color: Color
)

@Composable
fun PortfolioAssetScreen(
  tradingConfig: TradingConfig,
  engineState: EngineState,
  binanceStatus: BinanceStatus,
  binanceBalances: List<BinanceBalanceDto>,
  positions: List<SpotPosition>,
  trades: List<TradeRecord>,
  tickers: List<CachedTickerEntity>,
  realBinanceFreeUsdt: Double,
  realBinanceEquityUsdt: Double,
  currencyDisplay: String,
  isBusy: Boolean,
  strings: AppStrings,
  futuresAccount: BinanceFuturesAccountResponse? = null,
  unifiedPositions: List<UnifiedPositionEntity> = emptyList(),
  closedReports: List<ClosedTradeReportEntity> = emptyList(),
  userDataStreamState: StreamConnectionState = StreamConnectionState.DISCONNECTED,
  onSyncBalances: () -> Unit,
  onOpenBinanceSetup: () -> Unit,
  onOpenTradeTerminal: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenPerformance: () -> Unit = {},
  onClosePosition: (SpotPosition) -> Unit,
  onCloseLiveFuturesPosition: (BinanceFuturesPositionDto) -> Unit = {},
  onOpenTradeDetail: (positionKey: String) -> Unit = {},
  onCloseUnifiedPosition: ((UnifiedPositionEntity) -> Unit)? = null
) {
  var viewTab by remember { mutableStateOf("OVERVIEW") }
  var pendingClosePos by remember { mutableStateOf<UnifiedPositionEntity?>(null) }
  val openPos = remember(positions) { positions.filter { it.status == "OPEN" } }
  val liveFutPos = remember(futuresAccount) {
    futuresAccount?.positions?.filter { kotlin.math.abs(it.positionAmt) > 0.0 } ?: emptyList()
  }
  val activeEnv = remember(tradingConfig.tradingMode, binanceStatus.connected, binanceStatus.environment) {
    when {
      tradingConfig.tradingMode.equals("PAPER", true) -> "PAPER"
      binanceStatus.connected -> UnifiedTradeMath.normalizeEnv(binanceStatus.environment)
      else -> UnifiedTradeMath.normalizeEnv(tradingConfig.tradingMode)
    }
  }
  val displayUnifiedPositions = remember(unifiedPositions, liveFutPos, openPos, activeEnv, tradingConfig.tradingMode) {
    if (unifiedPositions.isNotEmpty()) {
      unifiedPositions
    } else if (activeEnv == "PAPER") {
      openPos.map { p ->
        UnifiedPositionEntity(
          positionKey = UnifiedTradeMath.positionKey("PAPER", p.symbol, p.positionSide),
          environment = "PAPER",
          mode = "PAPER",
          origin = TradeOrigin.MANUAL.name,
          symbol = p.symbol,
          positionSide = p.positionSide,
          leverage = p.leverage.toInt().coerceAtLeast(1),
          marginType = "ISOLATED",
          openedAtMs = p.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
          entryPrice = p.entryPrice,
          markPrice = p.currentPrice.takeIf { it > 0.0 } ?: p.entryPrice,
          quantity = p.quantity,
          origQty = p.quantity,
          executedQty = p.quantity,
          notionalUsdt = p.notionalUsdt,
          initialMarginUsdt = p.effectiveMarginUsdt(),
          maintenanceMarginUsdt = 0.0,
          unrealizedPnlUsdt = p.unrealizedPnlUsdt,
          realizedPnlUsdt = 0.0,
          entryFeeUsdt = p.notionalUsdt * 0.0004,
          exitFeeUsdt = 0.0,
          fundingFeeUsdt = 0.0,
          liquidationPrice = 0.0,
          stopLoss = p.stopLoss,
          takeProfit = p.takeProfit,
          entryOrderId = p.id,
          entryOrderStatus = "FILLED",
          stopLossOrderId = "",
          takeProfitOrderId = "",
          stopLossVerified = p.stopLoss > 0.0,
          takeProfitVerified = p.takeProfit > 0.0,
          stopLossStatus = if (p.stopLoss > 0.0) ProtectionStatus.VERIFIED.name else ProtectionStatus.NONE.name,
          takeProfitStatus = if (p.takeProfit > 0.0) ProtectionStatus.VERIFIED.name else ProtectionStatus.NONE.name,
          trailingStopEnabled = true,
          status = "OPEN",
          lastSyncAtMs = System.currentTimeMillis()
        )
      }
    } else {
      liveFutPos.map { fp ->
        val side = if (fp.positionSide.equals("SHORT", true) || fp.positionAmt < 0.0) "SHORT" else "LONG"
        val qty = kotlin.math.abs(fp.positionAmt)
        val notional = kotlin.math.abs(fp.notional).takeIf { it > 0.0 } ?: (qty * fp.markPrice)
        val lev = fp.leverage.coerceAtLeast(1)
        val margin = fp.isolatedMargin.takeIf { it > 0.0 } ?: (notional / lev.toDouble())
        UnifiedPositionEntity(
          positionKey = UnifiedTradeMath.positionKey(activeEnv, fp.symbol, side),
          environment = activeEnv,
          mode = UnifiedTradeMath.normalizeMode(activeEnv),
          origin = TradeOrigin.MANUAL.name,
          symbol = fp.symbol,
          positionSide = side,
          leverage = lev,
          marginType = fp.marginType.ifBlank { "ISOLATED" },
          openedAtMs = System.currentTimeMillis(),
          entryPrice = fp.entryPrice,
          markPrice = fp.markPrice,
          quantity = qty,
          origQty = qty,
          executedQty = qty,
          notionalUsdt = notional,
          initialMarginUsdt = margin,
          maintenanceMarginUsdt = fp.maintMargin,
          unrealizedPnlUsdt = fp.unrealizedProfit,
          realizedPnlUsdt = 0.0,
          entryFeeUsdt = notional * 0.0004,
          exitFeeUsdt = 0.0,
          fundingFeeUsdt = 0.0,
          liquidationPrice = fp.liquidationPrice,
          stopLoss = 0.0,
          takeProfit = 0.0,
          entryOrderId = "",
          entryOrderStatus = "OPEN",
          stopLossOrderId = "",
          takeProfitOrderId = "",
          stopLossVerified = false,
          takeProfitVerified = false,
          stopLossStatus = ProtectionStatus.NONE.name,
          takeProfitStatus = ProtectionStatus.NONE.name,
          trailingStopEnabled = true,
          status = "OPEN",
          lastSyncAtMs = System.currentTimeMillis()
        )
      }
    }
  }
  val tickerMap = remember(tickers) { tickers.associateBy { it.symbol.uppercase() } }
  val paperUnrealizedPnl = remember(openPos) { openPos.sumOf { it.unrealizedPnlUsdt } }
  val liveFuturesUnrealized = futuresAccount?.totalUnrealizedProfit ?: 0.0
  val unrealizedPnl = when {
    displayUnifiedPositions.isNotEmpty() -> displayUnifiedPositions.sumOf { it.unrealizedPnlUsdt }
    binanceStatus.connected && liveFutPos.isNotEmpty() -> liveFuturesUnrealized
    else -> paperUnrealizedPnl
  }
  val realizedPnl = engineState.totalRealizedPnlUsdt

  val totalValue = remember(binanceStatus.connected, realBinanceEquityUsdt, tradingConfig.allocatedCapitalUsdt, unrealizedPnl) {
    if (binanceStatus.connected && realBinanceEquityUsdt > 0.0) realBinanceEquityUsdt
    else tradingConfig.allocatedCapitalUsdt + unrealizedPnl
  }

  pendingClosePos?.let { target ->
    AlertDialog(
      onDismissRequest = { pendingClosePos = null },
      title = { Text("Close ${target.symbol} ${target.positionSide}?", fontWeight = FontWeight.Bold) },
      text = {
        Text(
          "Submit reduce-only MARKET close for ${"%.4f".format(target.quantity)} ${target.symbol} (${target.environment}) and record a Closed Trade Report."
        )
      },
      confirmButton = {
        Button(
          onClick = {
            pendingClosePos = null
            if (onCloseUnifiedPosition != null) {
              onCloseUnifiedPosition(target)
            } else if (target.mode == "PAPER") {
              openPos.firstOrNull { it.symbol == target.symbol && it.positionSide == target.positionSide }?.let(onClosePosition)
            } else {
              liveFutPos.firstOrNull { it.symbol == target.symbol }?.let(onCloseLiveFuturesPosition)
            }
          },
          colors = ButtonDefaults.buttonColors(containerColor = LossCrimson)
        ) {
          Text("Confirm Close")
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingClosePos = null }) { Text("Cancel") }
      }
    )
  }

  val palette = remember {
    listOf(ElectricPurple, ElectricBlue, ProfitEmerald, CyanGlow, WarningAmber, InstitutionalIndigo, SoftVioletGlow)
  }

  // Strictly real allocation slices derived from linked USD-M Futures balances or active Paper Futures positions + free margin
  val slices = remember(binanceStatus.connected, binanceBalances, futuresAccount, openPos, tradingConfig.allocatedCapitalUsdt, engineState.allocatedUsedUsdt, tickerMap) {
    val list = mutableListOf<AllocationSlice>()
    val futuresAssets = futuresAccount?.assets?.filter { it.walletBalance > 0.0 || it.marginBalance > 0.0 } ?: emptyList()
    if (binanceStatus.connected && (futuresAssets.isNotEmpty() || binanceBalances.isNotEmpty())) {
      if (futuresAssets.isNotEmpty()) {
        futuresAssets.forEachIndexed { idx, a ->
          val upper = a.asset.uppercase()
          val qty = a.marginBalance.takeIf { it > 0.0 } ?: a.walletBalance
          val px = if (upper in listOf("USDT", "USDC", "FDUSD", "BUSD", "BFUSD")) 1.0 else tickerMap["${upper}USDT"]?.lastPrice ?: 1.0
          val valUsdt = qty * px
          if (valUsdt >= 0.01 || qty > 0.0) {
            list.add(AllocationSlice(upper, valUsdt, qty, 0.0, px, a.unrealizedProfit, palette[idx % palette.size]))
          }
        }
      } else {
        binanceBalances.forEachIndexed { idx, b ->
          val qty = b.free + b.locked
          if (qty > 0.0) {
            val upper = b.asset.uppercase()
            val px = if (upper in listOf("USDT", "USDC", "FDUSD", "BUSD", "BFUSD")) 1.0 else tickerMap["${upper}USDT"]?.lastPrice ?: 0.0
            val valUsdt = qty * px
            if (valUsdt >= 0.01 || qty > 0.0) {
              list.add(AllocationSlice(upper, valUsdt, qty, 0.0, px, 0.0, palette[idx % palette.size]))
            }
          }
        }
      }
    } else {
      val freeUsdt = (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0)
      if (freeUsdt > 0.0) {
        list.add(AllocationSlice("USDT (Free Margin)", freeUsdt, freeUsdt, 1.0, 1.0, 0.0, ElectricBlue))
      }
      openPos.forEachIndexed { idx, p ->
        val valUsdt = (p.effectiveMarginUsdt() + p.unrealizedPnlUsdt).coerceAtLeast(0.0)
        list.add(AllocationSlice("${p.symbol} (${p.positionSide} ${p.leverage}x)", valUsdt, p.quantity, p.entryPrice, p.currentPrice, p.unrealizedPnlUsdt, palette[(idx + 1) % palette.size]))
      }
    }
    list.sortedByDescending { it.usdtValue }
  }

  // Strictly real cumulative realized equity curve from closed trades
  val realizedCurve = remember(trades) {
    val sorted = trades
      .filter { it.side.equals("SELL", ignoreCase = true) || it.realizedPnlUsdt != 0.0 }
      .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
    if (sorted.isEmpty()) emptyList()
    else {
      var acc = 0.0
      buildList {
        add(0.0)
        sorted.forEach { t ->
          acc += t.realizedPnlUsdt
          add(acc)
        }
      }
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(strings.screenPortfolio, style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
          Text(
            text = if (binanceStatus.connected) "Synced Binance USD-M Futures Equity" else "USD-M Futures Portfolio & Realized Ledger",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          TextButton(
            onClick = onOpenPerformance,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("portfolio_performance_btn")
          ) {
            Icon(Icons.Default.Analytics, contentDescription = strings.screenAiPerformance, tint = ProfitEmerald, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Stats", color = ProfitEmerald)
          }
          TextButton(
            onClick = onOpenHistory,
            modifier = Modifier.minimumInteractiveComponentSize().testTag("portfolio_history_btn")
          ) {
            Icon(Icons.Default.History, contentDescription = "History", tint = ElectricBlue, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("History", color = ElectricBlue)
          }
        }
      }
    }

    item {
      GlowHeroCard {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text("Total Portfolio Value ($currencyDisplay)", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Text("$${"%,.2f".format(totalValue)}", style = MaterialTheme.typography.displaySmall, color = TextPrimary)
          }
          StatusPill(
            text = if (binanceStatus.connected) binanceStatus.environment else tradingConfig.tradingMode,
            color = if (binanceStatus.connected) ProfitEmerald else ElectricBlue
          )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Unrealized PnL", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = "${if (unrealizedPnl >= 0) "+" else ""}${"%.2f".format(unrealizedPnl)} USDT",
              style = MaterialTheme.typography.titleMedium,
              color = if (unrealizedPnl >= 0) ProfitEmerald else LossCrimson
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text("Realized PnL", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = "${if (realizedPnl >= 0) "+" else ""}${"%.2f".format(realizedPnl)} USDT",
              style = MaterialTheme.typography.titleMedium,
              color = if (realizedPnl >= 0) ProfitEmerald else LossCrimson
            )
          }
          Column(modifier = Modifier.weight(1f)) {
            Text("Free USDT", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Text(
              text = "$${"%,.2f".format(if (binanceStatus.connected) realBinanceFreeUsdt else (tradingConfig.allocatedCapitalUsdt - engineState.allocatedUsedUsdt).coerceAtLeast(0.0))}",
              style = MaterialTheme.typography.titleMedium,
              color = ElectricBlue
            )
          }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (binanceStatus.connected) {
            Button(
              onClick = onSyncBalances,
              enabled = !isBusy,
              modifier = Modifier.weight(1f).height(48.dp).testTag("portfolio_sync_binance_btn"),
              colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue, contentColor = DeepBlack),
              shape = RoundedCornerShape(12.dp)
            ) {
              Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Sync Binance", fontWeight = FontWeight.Bold)
            }
          } else {
            OutlinedButton(
              onClick = onOpenBinanceSetup,
              modifier = Modifier.weight(1f).height(48.dp).testTag("portfolio_link_binance_btn"),
              shape = RoundedCornerShape(12.dp)
            ) {
              Icon(Icons.Default.Hub, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Link Binance")
            }
          }
          Button(
            onClick = onOpenTradeTerminal,
            modifier = Modifier.weight(1f).height(48.dp).testTag("portfolio_trade_btn"),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
            shape = RoundedCornerShape(12.dp)
          ) {
            Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Trade Futures", fontWeight = FontWeight.Bold)
          }
        }
      }
    }

    item {
      SegmentedTabRow(
        options = listOf(
          "OVERVIEW" to "Margin Allocation",
          "POSITIONS" to "Positions (${displayUnifiedPositions.size})",
          "PNL" to "Performance"
        ),
        selectedKey = viewTab,
        onSelect = { viewTab = it }
      )
    }

    when (viewTab) {
      "OVERVIEW" -> {
        item {
          TerminalCard {
            SectionHeaderRow("Futures Margin Distribution", subtitle = if (slices.isEmpty()) "Zero margin" else "${slices.size} active margin assets")
            if (slices.isEmpty() || slices.sumOf { it.usdtValue } <= 0.0) {
              Text(
                "No allocated margin or Futures positions yet ($0.00). Link Binance USD-M Futures or allocate Paper margin in Capital Management to visualize distribution.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
              )
            } else {
              val sumVal = slices.sumOf { it.usdtValue }.coerceAtLeast(1e-9)
              Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
              ) {
                Box(modifier = Modifier.size(136.dp), contentAlignment = Alignment.Center) {
                  Canvas(modifier = Modifier.fillMaxSize()) {
                    var startAngle = -90f
                    val stroke = 26f
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    val topLeft = Offset(stroke / 2f, stroke / 2f)
                    slices.forEach { slice ->
                      val sweep = ((slice.usdtValue / sumVal) * 360.0).toFloat().coerceAtLeast(2f)
                      drawArc(
                        color = slice.color,
                        startAngle = startAngle,
                        sweepAngle = sweep - 1.5f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Butt)
                      )
                      startAngle += sweep
                    }
                  }
                  Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${slices.size}", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                    Text("Assets", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                  }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  slices.take(6).forEach { s ->
                    val pct = (s.usdtValue / sumVal) * 100.0
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween,
                      verticalAlignment = Alignment.CenterVertically
                    ) {
                      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(s.color))
                        Text(s.asset, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                      }
                      Text("${"%.1f".format(pct)}%", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    }
                  }
                }
              }
              Spacer(Modifier.height(4.dp))
              slices.forEach { s ->
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column {
                    Text(s.asset, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    Text("Qty ${"%.5f".format(s.quantity)} • Px ${formatCryptoPrice(s.currentPrice)}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                  }
                  Column(horizontalAlignment = Alignment.End) {
                    Text("$${"%,.2f".format(s.usdtValue)}", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    if (s.avgBuyPrice > 0.0 && s.asset != "USDT (Free)") {
                      Text("Avg ${formatCryptoPrice(s.avgBuyPrice)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                  }
                }
              }
            }
          }
        }
        if (binanceStatus.connected && futuresAccount != null) {
          item {
            TerminalCard(borderColor = ElectricPurple.copy(alpha = 0.45f)) {
              SectionHeaderRow("Binance USD-M Futures Wallet", subtitle = futuresAccount.environment.ifBlank { binanceStatus.environment })
              MetricKeyValueRow("Margin Balance", "$${"%,.4f".format(futuresAccount.totalMarginBalance)} USDT", ElectricPurple)
              MetricKeyValueRow("Wallet Balance", "$${"%,.4f".format(futuresAccount.totalWalletBalance)} USDT", ElectricBlue)
              MetricKeyValueRow("Available Margin", "$${"%,.4f".format(futuresAccount.availableBalance)} USDT", ProfitEmerald)
              MetricKeyValueRow(
                "Futures Unrealized PnL",
                "${if (futuresAccount.totalUnrealizedProfit >= 0) "+" else ""}${"%.4f".format(futuresAccount.totalUnrealizedProfit)} USDT",
                if (futuresAccount.totalUnrealizedProfit >= 0) ProfitEmerald else LossCrimson
              )
            }
          }
        }
      }

      "POSITIONS" -> {
        if (displayUnifiedPositions.isEmpty()) {
          item {
            EmptyStatePanel(
              title = "No Open Futures Positions",
              subtitle = "AI and Manual trades appear here under one unified live monitor as soon as opened.",
              actionLabel = "Open Futures Terminal",
              onAction = onOpenTradeTerminal
            )
          }
        } else {
          items(displayUnifiedPositions, key = { it.positionKey }) { upos ->
            UnifiedPositionCard(
              pos = upos,
              streamState = userDataStreamState,
              isBusy = isBusy,
              onOpenDetail = { onOpenTradeDetail(upos.positionKey) },
              onQuickClose = { pendingClosePos = upos }
            )
          }
        }
        if (closedReports.isNotEmpty()) {
          item {
            SectionHeaderRow(
              title = "Closed Trade Reports",
              subtitle = "${closedReports.size} reconciled closures in $activeEnv"
            )
          }
          items(closedReports.take(20), key = { it.id }) { report ->
            ClosedReportSummaryCard(
              report = report,
              onOpenDetail = { onOpenTradeDetail(report.positionKey) }
            )
          }
        }
      }

      else -> {
        item {
          TerminalCard {
            SectionHeaderRow("Cumulative Realized Equity Curve", subtitle = "Strictly computed from closed Futures ledger")
            if (realizedCurve.size < 2) {
              Text(
                "Need at least 1 closed Futures exit trade to plot realized performance history.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted
              )
            } else {
              val latest = realizedCurve.last()
              val lineColor = if (latest >= 0.0) ProfitEmerald else LossCrimson
              Canvas(modifier = Modifier.fillMaxWidth().height(170.dp).padding(vertical = 8.dp)) {
                val minV = realizedCurve.minOrNull() ?: 0.0
                val maxV = realizedCurve.maxOrNull() ?: 1.0
                val span = (maxV - minV).takeIf { it > 1e-9 } ?: 1.0
                val stepX = size.width / (realizedCurve.size - 1).coerceAtLeast(1)
                val path = Path()
                val fillPath = Path()
                realizedCurve.forEachIndexed { idx, v ->
                  val x = idx * stepX
                  val y = size.height - (((v - minV) / span) * (size.height - 20f)).toFloat() - 10f
                  if (idx == 0) {
                    path.moveTo(x, y)
                    fillPath.moveTo(x, size.height)
                    fillPath.lineTo(x, y)
                  } else {
                    path.lineTo(x, y)
                    fillPath.lineTo(x, y)
                  }
                }
                fillPath.lineTo(size.width, size.height)
                fillPath.close()
                drawPath(
                  path = fillPath,
                  brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.35f), Color.Transparent))
                )
                drawPath(path = path, color = lineColor, style = Stroke(width = 4f))
              }
              MetricKeyValueRow("Total Closed Exits", "${realizedCurve.size - 1}", ElectricBlue)
              MetricKeyValueRow("Net Realized PnL", "${if (latest >= 0) "+" else ""}${"%.2f".format(latest)} USDT", lineColor)
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
              onClick = onOpenPerformance,
              modifier = Modifier.fillMaxWidth().height(48.dp).testTag("portfolio_tab_open_performance_btn"),
              shape = RoundedCornerShape(12.dp)
            ) {
              Icon(Icons.Default.Analytics, contentDescription = null, tint = ProfitEmerald, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Open Full AI Performance Center", color = ProfitEmerald, fontWeight = FontWeight.Bold)
            }
          }
        }
      }
    }
  }
}
