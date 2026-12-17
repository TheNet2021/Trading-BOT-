package com.example.domain

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

data class PositionSizeResult(
  val riskAmountUsdt: Double,
  val stopDistancePct: Double,
  val positionNotionalUsdt: Double,
  val assetQuantity: Double
)

data class PnlCalcResult(
  val grossPnlUsdt: Double,
  val totalFeesUsdt: Double,
  val netPnlUsdt: Double,
  val roePct: Double
)

data class RiskRewardCalcResult(
  val riskPerUnit: Double,
  val rewardPerUnit: Double,
  val ratio: Double,
  val requiredWinRatePct: Double
)

data class CompoundCalcResult(
  val finalBalance: Double,
  val totalContributions: Double,
  val totalProfit: Double,
  val totalReturnPct: Double
)

data class FeeCalcResult(
  val grossNotional: Double,
  val feeUsdt: Double,
  val netProceedsUsdt: Double,
  val feeRatePct: Double
)

data class LiquidationCalcResult(
  val estimatedLiquidationPrice: Double,
  val distancePct: Double,
  val maintenanceBufferNote: String
)

data class BreakEvenCalcResult(
  val breakEvenPrice: Double,
  val requiredMovePct: Double
)

data class FibonacciLevels(
  val swingHigh: Double,
  val swingLow: Double,
  val isUptrend: Boolean,
  val levels: List<Pair<String, Double>>
)

data class MarketSessionStatus(
  val name: String,
  val scheduleUtc: String,
  val isOpenNow: Boolean,
  val note: String
)

object TradingCalculators {
  fun calculatePositionSize(
    accountBalanceUsdt: Double,
    riskPercent: Double,
    entryPrice: Double,
    stopLossPrice: Double
  ): PositionSizeResult {
    if (accountBalanceUsdt <= 0.0 || riskPercent <= 0.0 || entryPrice <= 0.0 || stopLossPrice <= 0.0) {
      return PositionSizeResult(0.0, 0.0, 0.0, 0.0)
    }
    val stopDist = abs(entryPrice - stopLossPrice)
    if (stopDist <= 1e-12) return PositionSizeResult(0.0, 0.0, 0.0, 0.0)
    val riskAmount = accountBalanceUsdt * (riskPercent / 100.0)
    val qty = riskAmount / stopDist
    val notional = qty * entryPrice
    val stopPct = (stopDist / entryPrice) * 100.0
    return PositionSizeResult(riskAmount, stopPct, notional, qty)
  }

  fun calculatePnl(
    isLong: Boolean,
    entryPrice: Double,
    exitPrice: Double,
    quantity: Double,
    feeRatePct: Double = 0.04
  ): PnlCalcResult {
    if (entryPrice <= 0.0 || exitPrice <= 0.0 || quantity <= 0.0) {
      return PnlCalcResult(0.0, 0.0, 0.0, 0.0)
    }
    val entryNotional = entryPrice * quantity
    val exitNotional = exitPrice * quantity
    val gross = if (isLong) exitNotional - entryNotional else entryNotional - exitNotional
    val feeRate = (feeRatePct / 100.0).coerceAtLeast(0.0)
    val fees = (entryNotional + exitNotional) * feeRate
    val net = gross - fees
    val roe = (net / entryNotional) * 100.0
    return PnlCalcResult(gross, fees, net, roe)
  }

  fun calculateRiskReward(
    entryPrice: Double,
    stopLossPrice: Double,
    takeProfitPrice: Double
  ): RiskRewardCalcResult {
    if (entryPrice <= 0.0 || stopLossPrice <= 0.0 || takeProfitPrice <= 0.0) {
      return RiskRewardCalcResult(0.0, 0.0, 0.0, 100.0)
    }
    val risk = abs(entryPrice - stopLossPrice)
    val reward = abs(takeProfitPrice - entryPrice)
    if (risk <= 1e-12) return RiskRewardCalcResult(0.0, reward, 0.0, 100.0)
    val ratio = reward / risk
    val requiredWinRate = (1.0 / (1.0 + ratio)) * 100.0
    return RiskRewardCalcResult(risk, reward, ratio, requiredWinRate)
  }

  fun calculateCompound(
    initialCapital: Double,
    monthlyRatePct: Double,
    months: Int,
    monthlyAddition: Double = 0.0
  ): CompoundCalcResult {
    if (initialCapital < 0.0 || months <= 0) {
      return CompoundCalcResult(initialCapital.coerceAtLeast(0.0), initialCapital.coerceAtLeast(0.0), 0.0, 0.0)
    }
    val r = monthlyRatePct / 100.0
    var balance = initialCapital
    var contributed = initialCapital
    for (m in 1..months) {
      balance = balance * (1.0 + r) + monthlyAddition
      contributed += monthlyAddition
    }
    val profit = balance - contributed
    val pct = if (contributed > 0.0) (profit / contributed) * 100.0 else 0.0
    return CompoundCalcResult(balance, contributed, profit, pct)
  }

  fun calculateTradingFee(
    notionalUsdt: Double,
    feeRatePct: Double
  ): FeeCalcResult {
    val cleanNotional = max(0.0, notionalUsdt)
    val cleanRate = max(0.0, feeRatePct)
    val fee = cleanNotional * (cleanRate / 100.0)
    return FeeCalcResult(cleanNotional, fee, max(0.0, cleanNotional - fee), cleanRate)
  }

  fun estimateLiquidationPrice(
    isLong: Boolean,
    entryPrice: Double,
    leverage: Double,
    maintenanceMarginPct: Double = 0.5
  ): LiquidationCalcResult {
    if (entryPrice <= 0.0 || leverage < 1.0) {
      return LiquidationCalcResult(0.0, 0.0, "1x Isolated Futures has minimal liquidation risk.")
    }
    val mmr = (maintenanceMarginPct / 100.0).coerceIn(0.001, 0.2)
    val liq = if (isLong) {
      entryPrice * (1.0 - (1.0 / leverage) + mmr)
    } else {
      entryPrice * (1.0 + (1.0 / leverage) - mmr)
    }.coerceAtLeast(0.0)
    val distPct = abs(entryPrice - liq) / entryPrice * 100.0
    val note = "Isolated USD-M Futures estimate (${leverage.toInt()}x). Keep SL tighter than liquidation."
    return LiquidationCalcResult(liq, distPct, note)
  }

  fun calculateBreakEven(
    entryPrice: Double,
    buyFeePct: Double = 0.04,
    sellFeePct: Double = 0.04
  ): BreakEvenCalcResult {
    if (entryPrice <= 0.0) return BreakEvenCalcResult(0.0, 0.0)
    val b = (buyFeePct / 100.0).coerceIn(0.0, 0.2)
    val s = (sellFeePct / 100.0).coerceIn(0.0, 0.2)
    val be = entryPrice * (1.0 + b) / (1.0 - s).coerceAtLeast(0.01)
    val pct = ((be - entryPrice) / entryPrice) * 100.0
    return BreakEvenCalcResult(be, pct)
  }

  fun calculateFibonacci(
    swingHigh: Double,
    swingLow: Double,
    isUptrend: Boolean
  ): FibonacciLevels {
    val high = max(swingHigh, swingLow)
    val low = minOf(swingHigh, swingLow)
    val range = max(0.0, high - low)
    val ratios = listOf(0.0, 0.236, 0.382, 0.5, 0.618, 0.786, 1.0, 1.272, 1.618)
    val computed = ratios.map { r ->
      val price = if (isUptrend) {
        if (r <= 1.0) high - range * r else high + range * (r - 1.0)
      } else {
        if (r <= 1.0) low + range * r else low - range * (r - 1.0)
      }.coerceAtLeast(0.0)
      val label = "${"%.1f".format(r * 100)}%"
      label to price
    }
    return FibonacciLevels(high, low, isUptrend, computed)
  }

  fun computeLiveMarketSessions(nowMs: Long = System.currentTimeMillis()): List<MarketSessionStatus> {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = nowMs }
    val utcHour = cal.get(Calendar.HOUR_OF_DAY)
    val utcMin = cal.get(Calendar.MINUTE)
    val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
    val isWeekday = dayOfWeek in Calendar.MONDAY..Calendar.FRIDAY

    val minsNow = utcHour * 60 + utcMin
    val asiaOpen = isWeekday && utcHour in 0..8
    val londonOpen = isWeekday && utcHour in 8..16
    val nyOpen = isWeekday && (minsNow in (13 * 60 + 30)..(20 * 60))
    val nextFundingHour = when {
      utcHour < 8 -> 8
      utcHour < 16 -> 16
      else -> 24
    }
    val hoursLeft = nextFundingHour - utcHour - 1
    val minsLeft = 60 - utcMin

    return listOf(
      MarketSessionStatus(
        name = "Binance USD-M Perp 24/7",
        scheduleUtc = "Continuous 00:00–24:00 UTC",
        isOpenNow = true,
        note = "Binance USD-M Perpetual Futures order books active globally."
      ),
      MarketSessionStatus(
        name = "Binance Perp Funding Window",
        scheduleUtc = "00:00 / 08:00 / 16:00 UTC",
        isOpenNow = true,
        note = "Next 8h settlement in ${hoursLeft}h ${minsLeft}m."
      ),
      MarketSessionStatus(
        name = "Asia / Tokyo Equities",
        scheduleUtc = "00:00–09:00 UTC (Mon–Fri)",
        isOpenNow = asiaOpen,
        note = if (asiaOpen) "Active liquidity window." else "Closed — awaiting next UTC 00:00 open."
      ),
      MarketSessionStatus(
        name = "London / Europe Session",
        scheduleUtc = "08:00–16:30 UTC (Mon–Fri)",
        isOpenNow = londonOpen,
        note = if (londonOpen) "High institutional FX/BTC overlap." else "Closed — opens 08:00 UTC."
      ),
      MarketSessionStatus(
        name = "New York / US Equity Open",
        scheduleUtc = "13:30–20:00 UTC (Mon–Fri)",
        isOpenNow = nyOpen,
        note = if (nyOpen) "Peak US ETF & macro volatility window." else "Closed — opens 13:30 UTC."
      )
    )
  }
}
