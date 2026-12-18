package com.example.ui.screens.portfolio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.OpenOrder
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.remote.BinanceFuturesPositionDto
import com.example.data.remote.BinanceOpenOrderDto
import com.example.domain.formatCryptoPrice
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.PremiumButton
import com.example.ui.components.PremiumOutlinedButton
import com.example.ui.components.PriceFlashText
import com.example.ui.components.SectionHeaderRow
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalCard
import com.example.ui.theme.CardBorderNavy
import com.example.ui.theme.DarkNavySurface
import com.example.ui.theme.DeepBlack
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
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

sealed interface PortfolioInspectionTarget {
  data class LivePosition(val position: BinanceFuturesPositionDto) : PortfolioInspectionTarget
  data class PaperPosition(val position: SpotPosition) : PortfolioInspectionTarget
  data class LiveOrder(val order: BinanceOpenOrderDto) : PortfolioInspectionTarget
  data class PaperOrder(val order: OpenOrder) : PortfolioInspectionTarget
}

object PortfolioOrderMatcher {
  fun findMatchingEntryTrade(
    symbol: String,
    positionSide: String,
    trades: List<TradeRecord>
  ): TradeRecord? {
    val cleanSym = symbol.trim().uppercase()
    val cleanSide = positionSide.trim().uppercase()
    val sameSymbol = trades.filter { it.symbol.equals(cleanSym, ignoreCase = true) }
    if (sameSymbol.isEmpty()) return null
    val sorted = sameSymbol.sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
    return sorted.firstOrNull {
      it.positionSide.equals(cleanSide, ignoreCase = true) && it.realizedPnlUsdt == 0.0
    } ?: sorted.firstOrNull {
      it.positionSide.equals(cleanSide, ignoreCase = true)
    } ?: sorted.firstOrNull()
  }

  fun resolveSourceLabel(trade: TradeRecord?): String {
    if (trade == null) return "EXCHANGE"
    val dec = trade.decisionId.trim().lowercase()
    return when {
      dec.isBlank() || dec == "manual_terminal" || dec == "manual_close" || dec == "risk_exit" -> "MANUAL"
      else -> "AI"
    }
  }

  fun findSlOrder(symbol: String, liveOpenOrders: List<BinanceOpenOrderDto>): BinanceOpenOrderDto? =
    liveOpenOrders.firstOrNull {
      it.symbol.equals(symbol, ignoreCase = true) &&
        it.type.contains("STOP", ignoreCase = true) &&
        !it.type.contains("TAKE_PROFIT", ignoreCase = true)
    }

  fun findTpOrder(symbol: String, liveOpenOrders: List<BinanceOpenOrderDto>): BinanceOpenOrderDto? =
    liveOpenOrders.firstOrNull {
      it.symbol.equals(symbol, ignoreCase = true) &&
        it.type.contains("TAKE_PROFIT", ignoreCase = true)
    }

  fun distancePctFromMark(markPrice: Double, targetPrice: Double): String {
    if (markPrice <= 0.0 || targetPrice <= 0.0) return "—"
    val pct = ((targetPrice - markPrice) / markPrice) * 100.0
    val sign = if (pct >= 0.0) "+" else ""
    return "$sign${"%.2f".format(pct)}%"
  }

  fun formatTimestamp(ms: Long): String {
    if (ms <= 0L) return "Live Sync"
    return SimpleDateFormat("MMM dd HH:mm:ss", Locale.US).format(Date(ms))
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PortfolioPositionDetailSheet(
  target: PortfolioInspectionTarget,
  environmentLabel: String,
  trades: List<TradeRecord>,
  liveOpenOrders: List<BinanceOpenOrderDto>,
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onRefreshLiveOpenOrders: (String?) -> Unit,
  onUpdateProtection: (
    symbol: String,
    positionSide: String,
    isPaper: Boolean,
    positionId: String,
    stopLoss: Double?,
    takeProfit: Double?
  ) -> Unit,
  onCloseLiveFuturesPosition: (BinanceFuturesPositionDto) -> Unit,
  onClosePaperPosition: (SpotPosition) -> Unit,
  onCancelLiveOrder: (String, String) -> Unit,
  onCancelPaperOrder: (String) -> Unit,
  onOpenCoinChart: (String) -> Unit,
  onOpenTradeSymbol: (String) -> Unit
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = DarkNavySurface,
    contentColor = TextPrimary
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp)
        .padding(bottom = 24.dp)
        .navigationBarsPadding()
        .testTag("portfolio_detail_sheet"),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      when (target) {
        is PortfolioInspectionTarget.LivePosition -> {
          val fp = target.position
          val symOrders = remember(liveOpenOrders, fp.symbol) {
            liveOpenOrders.filter { it.symbol.equals(fp.symbol, ignoreCase = true) }
          }
          val slOrder = remember(symOrders) { PortfolioOrderMatcher.findSlOrder(fp.symbol, symOrders) }
          val tpOrder = remember(symOrders) { PortfolioOrderMatcher.findTpOrder(fp.symbol, symOrders) }
          val entryTrade = remember(trades, fp.symbol, fp.positionSide) {
            PortfolioOrderMatcher.findMatchingEntryTrade(fp.symbol, fp.positionSide, trades)
          }
          val sourceLabel = remember(entryTrade) { PortfolioOrderMatcher.resolveSourceLabel(entryTrade) }
          val qty = abs(fp.positionAmt)
          val lev = fp.leverage.coerceAtLeast(1)
          val notional = abs(fp.notional).takeIf { it > 0.0 } ?: (qty * (fp.markPrice.takeIf { it > 0.0 } ?: fp.entryPrice))
          val marginUsed = fp.isolatedMargin.takeIf { it > 0.0 } ?: (notional / lev)
          val estFee = entryTrade?.feeUsdt?.takeIf { it > 0.0 } ?: (notional * 0.0004)
          val pnlPos = fp.unrealizedProfit >= 0.0
          val initialSl = slOrder?.stopPrice?.takeIf { it > 0.0 }?.toString().orEmpty()
          val initialTp = tpOrder?.stopPrice?.takeIf { it > 0.0 }?.toString().orEmpty()

          var slInput by remember(fp.symbol, initialSl) { mutableStateOf(initialSl) }
          var tpInput by remember(fp.symbol, initialTp) { mutableStateOf(initialTp) }

          PositionDetailSheetBody(
            symbol = fp.symbol,
            positionSide = fp.positionSide,
            leverage = lev,
            marginType = fp.marginType,
            modeLabel = environmentLabel.ifBlank { "TESTNET" },
            sourceLabel = sourceLabel,
            entryPrice = fp.entryPrice,
            markPrice = fp.markPrice,
            quantity = qty,
            notionalUsdt = notional,
            marginUsedUsdt = marginUsed,
            liquidationPrice = fp.liquidationPrice,
            unrealizedPnlUsdt = fp.unrealizedProfit,
            roePct = fp.roePct,
            entryOrderId = entryTrade?.binanceOrderId.orEmpty(),
            feeUsdt = estFee,
            openedAtText = entryTrade?.createdAt?.toDate()?.time?.let { PortfolioOrderMatcher.formatTimestamp(it) } ?: "Live Sync",
            activeSlPrice = slOrder?.stopPrice ?: 0.0,
            activeSlOrderId = slOrder?.orderId.orEmpty(),
            activeTpPrice = tpOrder?.stopPrice ?: 0.0,
            activeTpOrderId = tpOrder?.orderId.orEmpty(),
            linkedOrders = symOrders,
            slInput = slInput,
            tpInput = tpInput,
            onSlInputChange = { slInput = it },
            onTpInputChange = { tpInput = it },
            isPaper = false,
            isBusy = isBusy,
            onRefreshOrders = { onRefreshLiveOpenOrders(fp.symbol) },
            onSaveProtection = {
              onUpdateProtection(
                fp.symbol,
                fp.positionSide,
                false,
                "",
                slInput.trim().toDoubleOrNull(),
                tpInput.trim().toDoubleOrNull()
              )
            },
            onCancelLiveOrder = { orderId -> onCancelLiveOrder(fp.symbol, orderId) },
            onCloseMarket = {
              onCloseLiveFuturesPosition(fp)
              onDismiss()
            },
            onOpenCoinChart = {
              onDismiss()
              onOpenCoinChart(fp.symbol)
            },
            onOpenTradeSymbol = {
              onDismiss()
              onOpenTradeSymbol(fp.symbol)
            }
          )
        }

        is PortfolioInspectionTarget.PaperPosition -> {
          val pos = target.position
          val entryTrade = remember(trades, pos.symbol, pos.positionSide) {
            PortfolioOrderMatcher.findMatchingEntryTrade(pos.symbol, pos.positionSide, trades)
          }
          val sourceLabel = remember(entryTrade) { PortfolioOrderMatcher.resolveSourceLabel(entryTrade) }
          val margin = pos.effectiveMarginUsdt().coerceAtLeast(0.01)
          val roePct = (pos.unrealizedPnlUsdt / margin) * 100.0
          val estFee = entryTrade?.feeUsdt?.takeIf { it > 0.0 } ?: (pos.notionalUsdt * 0.0004)
          val initialSl = pos.stopLoss.takeIf { it > 0.0 }?.toString().orEmpty()
          val initialTp = pos.takeProfit.takeIf { it > 0.0 }?.toString().orEmpty()

          var slInput by remember(pos.id, initialSl) { mutableStateOf(initialSl) }
          var tpInput by remember(pos.id, initialTp) { mutableStateOf(initialTp) }

          PositionDetailSheetBody(
            symbol = pos.symbol,
            positionSide = pos.positionSide,
            leverage = pos.leverage.toInt().coerceAtLeast(1),
            marginType = "ISOLATED",
            modeLabel = pos.mode,
            sourceLabel = sourceLabel,
            entryPrice = pos.entryPrice,
            markPrice = pos.currentPrice,
            quantity = pos.quantity,
            notionalUsdt = pos.notionalUsdt,
            marginUsedUsdt = margin,
            liquidationPrice = 0.0,
            unrealizedPnlUsdt = pos.unrealizedPnlUsdt,
            roePct = roePct,
            entryOrderId = entryTrade?.binanceOrderId?.takeIf { it.isNotBlank() } ?: pos.id.take(12),
            feeUsdt = estFee,
            openedAtText = pos.createdAt?.toDate()?.time?.let { PortfolioOrderMatcher.formatTimestamp(it) } ?: "Paper Session",
            activeSlPrice = pos.stopLoss,
            activeSlOrderId = if (pos.stopLoss > 0.0) "PAPER-SL" else "",
            activeTpPrice = pos.takeProfit,
            activeTpOrderId = if (pos.takeProfit > 0.0) "PAPER-TP" else "",
            linkedOrders = emptyList(),
            slInput = slInput,
            tpInput = tpInput,
            onSlInputChange = { slInput = it },
            onTpInputChange = { tpInput = it },
            isPaper = true,
            isBusy = isBusy,
            onRefreshOrders = {},
            onSaveProtection = {
              onUpdateProtection(
                pos.symbol,
                pos.positionSide,
                true,
                pos.id,
                slInput.trim().toDoubleOrNull(),
                tpInput.trim().toDoubleOrNull()
              )
            },
            onCancelLiveOrder = {},
            onCloseMarket = {
              onClosePaperPosition(pos)
              onDismiss()
            },
            onOpenCoinChart = {
              onDismiss()
              onOpenCoinChart(pos.symbol)
            },
            onOpenTradeSymbol = {
              onDismiss()
              onOpenTradeSymbol(pos.symbol)
            }
          )
        }

        is PortfolioInspectionTarget.LiveOrder -> {
          val ord = target.order
          OrderDetailSheetBody(
            symbol = ord.symbol,
            orderId = ord.orderId,
            side = ord.side,
            orderType = ord.type,
            status = ord.status,
            modeLabel = environmentLabel.ifBlank { "TESTNET" },
            limitPrice = ord.price,
            triggerPrice = ord.stopPrice,
            quantity = ord.origQty,
            executedQty = ord.executedQty,
            stopLoss = 0.0,
            takeProfit = 0.0,
            timestampText = PortfolioOrderMatcher.formatTimestamp(ord.time),
            isBusy = isBusy,
            onCancelOrder = {
              onCancelLiveOrder(ord.symbol, ord.orderId)
              onDismiss()
            },
            onOpenCoinChart = {
              onDismiss()
              onOpenCoinChart(ord.symbol)
            },
            onOpenTradeSymbol = {
              onDismiss()
              onOpenTradeSymbol(ord.symbol)
            }
          )
        }

        is PortfolioInspectionTarget.PaperOrder -> {
          val ord = target.order
          OrderDetailSheetBody(
            symbol = ord.symbol,
            orderId = ord.id.take(16),
            side = ord.side,
            orderType = ord.orderType,
            status = ord.status,
            modeLabel = ord.mode,
            limitPrice = ord.limitPrice,
            triggerPrice = ord.stopPrice,
            quantity = ord.quantity,
            executedQty = 0.0,
            stopLoss = ord.stopLoss,
            takeProfit = ord.takeProfit,
            timestampText = ord.createdAt?.toDate()?.time?.let { PortfolioOrderMatcher.formatTimestamp(it) } ?: "Open",
            isBusy = isBusy,
            onCancelOrder = {
              onCancelPaperOrder(ord.id)
              onDismiss()
            },
            onOpenCoinChart = {
              onDismiss()
              onOpenCoinChart(ord.symbol)
            },
            onOpenTradeSymbol = {
              onDismiss()
              onOpenTradeSymbol(ord.symbol)
            }
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PositionDetailSheetBody(
  symbol: String,
  positionSide: String,
  leverage: Int,
  marginType: String,
  modeLabel: String,
  sourceLabel: String,
  entryPrice: Double,
  markPrice: Double,
  quantity: Double,
  notionalUsdt: Double,
  marginUsedUsdt: Double,
  liquidationPrice: Double,
  unrealizedPnlUsdt: Double,
  roePct: Double,
  entryOrderId: String,
  feeUsdt: Double,
  openedAtText: String,
  activeSlPrice: Double,
  activeSlOrderId: String,
  activeTpPrice: Double,
  activeTpOrderId: String,
  linkedOrders: List<BinanceOpenOrderDto>,
  slInput: String,
  tpInput: String,
  onSlInputChange: (String) -> Unit,
  onTpInputChange: (String) -> Unit,
  isPaper: Boolean,
  isBusy: Boolean,
  onRefreshOrders: () -> Unit,
  onSaveProtection: () -> Unit,
  onCancelLiveOrder: (String) -> Unit,
  onCloseMarket: () -> Unit,
  onOpenCoinChart: () -> Unit,
  onOpenTradeSymbol: () -> Unit
) {
  val pnlPos = unrealizedPnlUsdt >= 0.0
  val isShort = positionSide.equals("SHORT", ignoreCase = true)

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Top
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        text = "$symbol USD-M PERP",
        style = MaterialTheme.typography.headlineSmall,
        color = TextPrimary,
        fontWeight = FontWeight.Bold
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        StatusPill(
          text = "$positionSide ${leverage}x",
          color = if (isShort) LossCrimson else ProfitEmerald
        )
        StatusPill(text = marginType.ifBlank { "ISOLATED" }, color = ElectricBlue)
        StatusPill(text = modeLabel, color = ElectricPurple)
        StatusPill(
          text = sourceLabel,
          color = if (sourceLabel == "AI") ElectricPurple else WarningAmber
        )
      }
    }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
      StatusPill(
        text = "${if (pnlPos) "+" else ""}${"%.2f".format(unrealizedPnlUsdt)} USDT",
        color = if (pnlPos) ProfitEmerald else LossCrimson
      )
      Text(
        text = "ROE ${if (roePct >= 0) "+" else ""}${"%.2f".format(roePct)}%",
        style = MaterialTheme.typography.labelMedium,
        color = if (roePct >= 0) ProfitEmerald else LossCrimson,
        fontWeight = FontWeight.SemiBold
      )
    }
  }

  TerminalCard(containerColor = ObsidianSurface) {
    SectionHeaderRow("Position & Order Breakdown", subtitle = "Live exchange state")
    MetricKeyValueRow("Entry Price", formatCryptoPrice(entryPrice), TextPrimary)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text("Live Mark Price", style = MaterialTheme.typography.bodySmall, color = TextMuted)
      PriceFlashText(markPrice, formatCryptoPrice(markPrice), style = MaterialTheme.typography.labelMedium)
    }
    MetricKeyValueRow("Quantity", "${"%.4f".format(quantity)} ${symbol.removeSuffix("USDT")}", TextPrimary)
    MetricKeyValueRow("Position Notional", "$${"%,.2f".format(notionalUsdt)} USDT", ElectricBlue)
    MetricKeyValueRow("Initial Margin", "$${"%,.2f".format(marginUsedUsdt)} USDT", ElectricPurple)
    MetricKeyValueRow(
      "Est. Liquidation Price",
      if (liquidationPrice > 0.0) formatCryptoPrice(liquidationPrice) else "Protected / N/A",
      if (liquidationPrice > 0.0) LossCrimson else TextSecondary
    )
    MetricKeyValueRow("Entry Order ID", entryOrderId.ifBlank { "Synced from Exchange" }, TextSecondary)
    MetricKeyValueRow("Commission / Est. Fee", "$${"%.4f".format(abs(feeUsdt))} USDT", WarningAmber)
    MetricKeyValueRow("Opened", openedAtText, TextSecondary)
  }

  TerminalCard(
    containerColor = ObsidianSurface,
    borderColor = if (activeSlPrice > 0.0 && activeTpPrice > 0.0) {
      ProfitEmerald.copy(alpha = 0.45f)
    } else {
      WarningAmber.copy(alpha = 0.45f)
    }
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Default.Security, contentDescription = "Protection", tint = ElectricBlue, modifier = Modifier.size(18.dp))
        Text("Stop-Loss & Take-Profit Brackets", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
      }
      if (!isPaper) {
        TextButton(
          onClick = onRefreshOrders,
          enabled = !isBusy,
          modifier = Modifier.minimumInteractiveComponentSize().testTag("detail_refresh_orders_btn")
        ) {
          Icon(Icons.Default.Refresh, contentDescription = "Refresh Orders", tint = ElectricBlue, modifier = Modifier.size(16.dp))
          Spacer(Modifier.size(4.dp))
          Text("Refresh", color = ElectricBlue)
        }
      }
    }

    MetricKeyValueRow(
      "Stop Loss (SL)",
      if (activeSlPrice > 0.0) {
        "${formatCryptoPrice(activeSlPrice)} (${PortfolioOrderMatcher.distancePctFromMark(markPrice, activeSlPrice)})"
      } else {
        "NOT SET"
      },
      if (activeSlPrice > 0.0) ProfitEmerald else WarningAmber
    )
    if (activeSlOrderId.isNotBlank()) {
      MetricKeyValueRow("SL Order ID", activeSlOrderId, TextMuted)
    }

    MetricKeyValueRow(
      "Take Profit (TP)",
      if (activeTpPrice > 0.0) {
        "${formatCryptoPrice(activeTpPrice)} (${PortfolioOrderMatcher.distancePctFromMark(markPrice, activeTpPrice)})"
      } else {
        "NOT SET"
      },
      if (activeTpPrice > 0.0) ProfitEmerald else WarningAmber
    )
    if (activeTpOrderId.isNotBlank()) {
      MetricKeyValueRow("TP Order ID", activeTpOrderId, TextMuted)
    }

    if (linkedOrders.isNotEmpty()) {
      Spacer(Modifier.height(4.dp))
      Text("Active Exchange / Algo Orders (${linkedOrders.size})", style = MaterialTheme.typography.labelMedium, color = ElectricBlue)
      linkedOrders.forEach { ord ->
        val triggerPx = ord.stopPrice.takeIf { it > 0.0 } ?: ord.price
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DeepBlack.copy(alpha = 0.55f))
            .border(1.dp, CardBorderNavy, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "${ord.type} • ${ord.side} (${ord.status.ifBlank { "NEW" }})",
              style = MaterialTheme.typography.labelMedium,
              color = TextPrimary,
              fontWeight = FontWeight.SemiBold
            )
            Text(
              text = "Trigger/Px ${if (triggerPx > 0.0) formatCryptoPrice(triggerPx) else "Market"} • ID #${ord.orderId}",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted
            )
          }
          IconButton(
            onClick = { onCancelLiveOrder(ord.orderId) },
            enabled = !isBusy,
            modifier = Modifier.testTag("detail_cancel_order_${ord.orderId}")
          ) {
            Icon(Icons.Default.Close, contentDescription = "Cancel ${ord.type}", tint = LossCrimson, modifier = Modifier.size(18.dp))
          }
        }
      }
    }

    Spacer(Modifier.height(4.dp))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedTextField(
        value = slInput,
        onValueChange = onSlInputChange,
        label = { Text("Stop Loss") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.weight(1f).testTag("detail_sl_input"),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = LossCrimson,
          unfocusedBorderColor = CardBorderNavy,
          focusedTextColor = TextPrimary,
          unfocusedTextColor = TextPrimary
        )
      )
      OutlinedTextField(
        value = tpInput,
        onValueChange = onTpInputChange,
        label = { Text("Take Profit") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.weight(1f).testTag("detail_tp_input"),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = ProfitEmerald,
          unfocusedBorderColor = CardBorderNavy,
          focusedTextColor = TextPrimary,
          unfocusedTextColor = TextPrimary
        )
      )
    }

    PremiumButton(
      text = "Save SL / TP Protection",
      onClick = onSaveProtection,
      enabled = !isBusy && ((slInput.trim().toDoubleOrNull() ?: 0.0) > 0.0 || (tpInput.trim().toDoubleOrNull() ?: 0.0) > 0.0),
      modifier = Modifier.fillMaxWidth().height(48.dp).testTag("detail_save_protection_btn"),
      leadingIcon = Icons.Default.Security,
      accentColor = ElectricBlue
    )
  }

  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    PremiumOutlinedButton(
      text = "View Chart",
      onClick = onOpenCoinChart,
      modifier = Modifier.weight(1f).height(48.dp).testTag("detail_open_chart_btn"),
      leadingIcon = Icons.AutoMirrored.Filled.ShowChart,
      accentColor = ElectricBlue
    )
    PremiumOutlinedButton(
      text = "Trade Terminal",
      onClick = onOpenTradeSymbol,
      modifier = Modifier.weight(1f).height(48.dp).testTag("detail_open_trade_btn"),
      leadingIcon = Icons.Default.AccountBalanceWallet,
      accentColor = ElectricPurple
    )
  }

  PremiumOutlinedButton(
    text = "Close Position @ Market",
    onClick = onCloseMarket,
    enabled = !isBusy,
    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("detail_close_market_btn"),
    leadingIcon = Icons.Default.Close,
    accentColor = WarningAmber
  )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrderDetailSheetBody(
  symbol: String,
  orderId: String,
  side: String,
  orderType: String,
  status: String,
  modeLabel: String,
  limitPrice: Double,
  triggerPrice: Double,
  quantity: Double,
  executedQty: Double,
  stopLoss: Double,
  takeProfit: Double,
  timestampText: String,
  isBusy: Boolean,
  onCancelOrder: () -> Unit,
  onOpenCoinChart: () -> Unit,
  onOpenTradeSymbol: () -> Unit
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Top
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        text = "$symbol Order #$orderId",
        style = MaterialTheme.typography.titleLarge,
        color = TextPrimary,
        fontWeight = FontWeight.Bold
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        StatusPill(text = side, color = if (side.equals("BUY", true)) ProfitEmerald else LossCrimson)
        StatusPill(text = orderType, color = ElectricBlue)
        StatusPill(text = status.ifBlank { "OPEN" }, color = ElectricPurple)
        StatusPill(text = modeLabel, color = WarningAmber)
      }
    }
  }

  TerminalCard(containerColor = ObsidianSurface) {
    SectionHeaderRow("Open Order Details", subtitle = "Exchange & bracket parameters")
    MetricKeyValueRow("Order ID", orderId, TextPrimary)
    MetricKeyValueRow("Order Type", orderType, ElectricBlue)
    if (limitPrice > 0.0) {
      MetricKeyValueRow("Limit Price", formatCryptoPrice(limitPrice), TextPrimary)
    }
    if (triggerPrice > 0.0) {
      MetricKeyValueRow("Trigger / Stop Price", formatCryptoPrice(triggerPrice), WarningAmber)
    }
    MetricKeyValueRow("Quantity", if (quantity > 0.0) "${"%.4f".format(quantity)}" else "Close Position", TextPrimary)
    if (executedQty > 0.0) {
      MetricKeyValueRow("Executed Qty", "${"%.4f".format(executedQty)}", ProfitEmerald)
    }
    if (stopLoss > 0.0) {
      MetricKeyValueRow("Attached Stop Loss", formatCryptoPrice(stopLoss), LossCrimson)
    }
    if (takeProfit > 0.0) {
      MetricKeyValueRow("Attached Take Profit", formatCryptoPrice(takeProfit), ProfitEmerald)
    }
    MetricKeyValueRow("Timestamp", timestampText, TextSecondary)
  }

  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    PremiumOutlinedButton(
      text = "View Chart",
      onClick = onOpenCoinChart,
      modifier = Modifier.weight(1f).height(48.dp).testTag("order_detail_chart_btn"),
      leadingIcon = Icons.AutoMirrored.Filled.ShowChart,
      accentColor = ElectricBlue
    )
    PremiumOutlinedButton(
      text = "Trade Terminal",
      onClick = onOpenTradeSymbol,
      modifier = Modifier.weight(1f).height(48.dp).testTag("order_detail_trade_btn"),
      leadingIcon = Icons.Default.AccountBalanceWallet,
      accentColor = ElectricPurple
    )
  }

  PremiumOutlinedButton(
    text = "Cancel Open Order",
    onClick = onCancelOrder,
    enabled = !isBusy,
    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("order_detail_cancel_btn"),
    leadingIcon = Icons.Default.Close,
    accentColor = LossCrimson
  )
}
