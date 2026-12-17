package com.example.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.TradingCalculators
import com.example.domain.formatCryptoPrice
import com.example.ui.components.MetricKeyValueRow
import com.example.ui.components.SegmentedTabRow
import com.example.ui.components.TerminalCard
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.LossCrimson
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.WarningAmber

@Composable
private fun DecimalField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier) {
  OutlinedTextField(
    value = value,
    onValueChange = { raw -> onChange(raw.filter { it.isDigit() || it == '.' || it == '-' }) },
    label = { Text(label) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    modifier = modifier.fillMaxWidth()
  )
}

@Composable
fun PositionSizeToolCard(defaultBalance: Double, livePrice: Double) {
  var balance by remember(defaultBalance) { mutableStateOf(if (defaultBalance > 0) "%.2f".format(defaultBalance) else "1000") }
  var riskPct by remember { mutableStateOf("1.5") }
  var entry by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice).trimEnd('0').trimEnd('.') else "100") }
  var stop by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice * 0.98).trimEnd('0').trimEnd('.') else "98") }

  val res = TradingCalculators.calculatePositionSize(
    balance.toDoubleOrNull() ?: 0.0,
    riskPct.toDoubleOrNull() ?: 0.0,
    entry.toDoubleOrNull() ?: 0.0,
    stop.toDoubleOrNull() ?: 0.0
  )

  TerminalCard {
    Text("1. Position Size Calculator", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    Text("Sizes exact Futures contract quantity so hitting Stop-Loss risks only your exact % budget.", style = MaterialTheme.typography.bodyMedium, color = TextMuted)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(balance, { balance = it }, "Account (USDT)", Modifier.weight(1f))
      DecimalField(riskPct, { riskPct = it }, "Risk (%)", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(entry, { entry = it }, "Entry Price", Modifier.weight(1f))
      DecimalField(stop, { stop = it }, "Stop-Loss Price", Modifier.weight(1f))
    }
    MetricKeyValueRow("Max Loss Budget", "$${"%.2f".format(res.riskAmountUsdt)} USDT", WarningAmber)
    MetricKeyValueRow("Stop Distance", "${"%.2f".format(res.stopDistancePct)}%", TextPrimary)
    MetricKeyValueRow("Recommended Notional", "$${"%,.2f".format(res.positionNotionalUsdt)} USDT", ElectricBlue)
    MetricKeyValueRow("Futures Contract Qty", "${"%.6f".format(res.assetQuantity)}", ProfitEmerald)
  }
}

@Composable
fun PnlCalculatorToolCard(livePrice: Double) {
  var isLong by remember { mutableStateOf(true) }
  var entry by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice).trimEnd('0').trimEnd('.') else "100") }
  var exit by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice * 1.05).trimEnd('0').trimEnd('.') else "105") }
  var qty by remember { mutableStateOf("1.0") }
  var feePct by remember { mutableStateOf("0.04") }

  val res = TradingCalculators.calculatePnl(
    isLong,
    entry.toDoubleOrNull() ?: 0.0,
    exit.toDoubleOrNull() ?: 0.0,
    qty.toDoubleOrNull() ?: 0.0,
    feePct.toDoubleOrNull() ?: 0.04
  )

  TerminalCard {
    Text("2. Profit & Loss (PnL) Calculator", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    SegmentedTabRow(
      options = listOf("LONG" to "Long Perp", "SHORT" to "Short Perp"),
      selectedKey = if (isLong) "LONG" else "SHORT",
      onSelect = { isLong = it == "LONG" }
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(entry, { entry = it }, "Entry Price", Modifier.weight(1f))
      DecimalField(exit, { exit = it }, "Exit Price", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(qty, { qty = it }, "Quantity", Modifier.weight(1f))
      DecimalField(feePct, { feePct = it }, "Fee % / side", Modifier.weight(1f))
    }
    MetricKeyValueRow("Gross PnL", "${"%.2f".format(res.grossPnlUsdt)} USDT", TextPrimary)
    MetricKeyValueRow("Estimated Round-Trip Fees", "$${"%.3f".format(res.totalFeesUsdt)} USDT", WarningAmber)
    MetricKeyValueRow(
      "Net PnL (ROE ${"%.2f".format(res.roePct)}%)",
      "${if (res.netPnlUsdt >= 0) "+" else ""}${"%.2f".format(res.netPnlUsdt)} USDT",
      if (res.netPnlUsdt >= 0) ProfitEmerald else LossCrimson
    )
  }
}

@Composable
fun RiskRewardToolCard(livePrice: Double) {
  var entry by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice).trimEnd('0').trimEnd('.') else "100") }
  var sl by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice * 0.98).trimEnd('0').trimEnd('.') else "98") }
  var tp by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice * 1.045).trimEnd('0').trimEnd('.') else "104.5") }

  val res = TradingCalculators.calculateRiskReward(
    entry.toDoubleOrNull() ?: 0.0,
    sl.toDoubleOrNull() ?: 0.0,
    tp.toDoubleOrNull() ?: 0.0
  )

  TerminalCard {
    Text("3. Risk / Reward Calculator", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    DecimalField(entry, { entry = it }, "Entry Price")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(sl, { sl = it }, "Stop-Loss", Modifier.weight(1f))
      DecimalField(tp, { tp = it }, "Take-Profit", Modifier.weight(1f))
    }
    MetricKeyValueRow("Risk : Reward Ratio", "1 : ${"%.2f".format(res.ratio)}", if (res.ratio >= 1.8) ProfitEmerald else WarningAmber)
    MetricKeyValueRow("Min Win Rate to Break Even", "${"%.1f".format(res.requiredWinRatePct)}%", ElectricBlue)
  }
}

@Composable
fun CompoundToolCard() {
  var capital by remember { mutableStateOf("1000") }
  var monthlyPct by remember { mutableStateOf("6.0") }
  var months by remember { mutableStateOf("12") }
  var monthlyAdd by remember { mutableStateOf("100") }

  val res = TradingCalculators.calculateCompound(
    capital.toDoubleOrNull() ?: 0.0,
    monthlyPct.toDoubleOrNull() ?: 0.0,
    (months.toIntOrNull() ?: 1).coerceIn(1, 240),
    monthlyAdd.toDoubleOrNull() ?: 0.0
  )

  TerminalCard {
    Text("4. Compound Interest Simulator", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(capital, { capital = it }, "Initial (USDT)", Modifier.weight(1f))
      DecimalField(monthlyPct, { monthlyPct = it }, "Monthly Yield %", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(months, { months = it }, "Months", Modifier.weight(1f))
      DecimalField(monthlyAdd, { monthlyAdd = it }, "Monthly Add", Modifier.weight(1f))
    }
    MetricKeyValueRow("Total Contributed", "$${"%,.2f".format(res.totalContributions)}", TextPrimary)
    MetricKeyValueRow("Compounded Profit", "+$${"%,.2f".format(res.totalProfit)}", ProfitEmerald)
    MetricKeyValueRow("Projected Final Equity", "$${"%,.2f".format(res.finalBalance)} (+${"%.1f".format(res.totalReturnPct)}%)", ElectricBlue)
  }
}

@Composable
fun TradingFeeToolCard() {
  var notional by remember { mutableStateOf("500") }
  var tier by remember { mutableStateOf(0.04) }

  val res = TradingCalculators.calculateTradingFee(notional.toDoubleOrNull() ?: 0.0, tier)
  TerminalCard {
    Text("5. Binance Futures Fee Estimator", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    DecimalField(notional, { notional = it }, "Order Notional (USDT)")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      listOf(0.04 to "Taker 0.04%", 0.02 to "Maker 0.02%", 0.036 to "BNB 10% Off 0.036%").forEach { (rate, label) ->
        FilterChip(selected = tier == rate, onClick = { tier = rate }, label = { Text(label) })
      }
    }
    MetricKeyValueRow("Single-Side Fee", "$${"%.4f".format(res.feeUsdt)} USDT", WarningAmber)
    MetricKeyValueRow("Round-Trip Cost (Buy + Sell)", "$${"%.4f".format(res.feeUsdt * 2.0)} USDT", ElectricPurple)
    MetricKeyValueRow("Net Remaining Value", "$${"%,.2f".format(res.netProceedsUsdt)} USDT", ProfitEmerald)
  }
}

@Composable
fun LiquidationEstimatorToolCard(livePrice: Double) {
  var isLong by remember { mutableStateOf(true) }
  var entry by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice).trimEnd('0').trimEnd('.') else "100") }
  var leverage by remember { mutableStateOf("5") }
  val res = TradingCalculators.estimateLiquidationPrice(isLong, entry.toDoubleOrNull() ?: 0.0, leverage.toDoubleOrNull() ?: 1.0)

  TerminalCard {
    Text("6. Liquidation Price Estimator", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    SegmentedTabRow(
      options = listOf("LONG" to "Long", "SHORT" to "Short"),
      selectedKey = if (isLong) "LONG" else "SHORT",
      onSelect = { isLong = it == "LONG" }
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(entry, { entry = it }, "Entry Price", Modifier.weight(1f))
      DecimalField(leverage, { leverage = it }, "Leverage (x)", Modifier.weight(1f))
    }
    MetricKeyValueRow("Est. Liquidation Price", formatCryptoPrice(res.estimatedLiquidationPrice), LossCrimson)
    MetricKeyValueRow("Distance to Liquidation", "${"%.2f".format(res.distancePct)}%", WarningAmber)
    Text(res.maintenanceBufferNote, style = MaterialTheme.typography.bodyMedium, color = ElectricBlue)
  }
}

@Composable
fun BreakEvenToolCard(livePrice: Double) {
  var entry by remember(livePrice) { mutableStateOf(if (livePrice > 0) "%.4f".format(livePrice).trimEnd('0').trimEnd('.') else "100") }
  var buyFee by remember { mutableStateOf("0.04") }
  var sellFee by remember { mutableStateOf("0.04") }
  val res = TradingCalculators.calculateBreakEven(entry.toDoubleOrNull() ?: 0.0, buyFee.toDoubleOrNull() ?: 0.04, sellFee.toDoubleOrNull() ?: 0.04)

  TerminalCard {
    Text("7. Fee-Adjusted Break-Even Price", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    DecimalField(entry, { entry = it }, "Entry Price")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(buyFee, { buyFee = it }, "Open Fee %", Modifier.weight(1f))
      DecimalField(sellFee, { sellFee = it }, "Close Fee %", Modifier.weight(1f))
    }
    MetricKeyValueRow("Zero-Loss Exit Price", formatCryptoPrice(res.breakEvenPrice), ProfitEmerald)
    MetricKeyValueRow("Required Price Gain", "+${"%.3f".format(res.requiredMovePct)}%", ElectricBlue)
  }
}

@Composable
fun FibonacciToolCard(swingHighDefault: Double, swingLowDefault: Double) {
  var high by remember(swingHighDefault) { mutableStateOf(if (swingHighDefault > 0) "%.4f".format(swingHighDefault).trimEnd('0').trimEnd('.') else "110") }
  var low by remember(swingLowDefault) { mutableStateOf(if (swingLowDefault > 0) "%.4f".format(swingLowDefault).trimEnd('0').trimEnd('.') else "90") }
  var uptrend by remember { mutableStateOf(true) }

  val fib = TradingCalculators.calculateFibonacci(high.toDoubleOrNull() ?: 0.0, low.toDoubleOrNull() ?: 0.0, uptrend)

  TerminalCard {
    Text("8. Fibonacci Retracement & Extensions", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
    SegmentedTabRow(
      options = listOf("UP" to "Uptrend Retrace", "DOWN" to "Downtrend Bounce"),
      selectedKey = if (uptrend) "UP" else "DOWN",
      onSelect = { uptrend = it == "UP" }
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      DecimalField(high, { high = it }, "Swing High", Modifier.weight(1f))
      DecimalField(low, { low = it }, "Swing Low", Modifier.weight(1f))
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      fib.levels.forEach { (ratioLabel, price) ->
        MetricKeyValueRow("Fib $ratioLabel", formatCryptoPrice(price), if (ratioLabel.contains("61.8") || ratioLabel.contains("50.0")) ElectricPurple else ElectricBlue)
      }
    }
  }
}
