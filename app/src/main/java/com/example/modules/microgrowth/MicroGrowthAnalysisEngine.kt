package com.example.modules.microgrowth

import com.example.domain.CandleBar
import com.example.domain.TechnicalIndicators
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure, deterministic, unit-testable engine for the AI Micro Capital Growth Engine.
 * Enforces:
 * - Real Binance Spot only (no leverage, no borrowing, no simulation)
 * - 1H trend confirmation + 15M entry (EMA 9/21, RSI 14, MACD, ATR 14, Volume, S/R)
 * - Profit optimization after entry/exit fees, live bid/ask spread, and estimated slippage
 * - Minimum 1.5:1 NET reward-to-risk ratio
 * - Max 90% capital allocation (>=10% reserve), 1% target / 2% absolute max risk per trade
 * - Daily max realized loss $0.09, daily profit stop $0.10, max 1 open position, max 2 entries/day
 * - Strict Binance symbol filters (minNotional, minQty, stepSize, tickSize)
 */
object MicroGrowthAnalysisEngine {
  const val ESTIMATED_SLIPPAGE_RATE = 0.0005 // 5 bps per side

  fun utcDayKey(tsMs: Long): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    sdf.timeZone = TimeZone.getTimeZone("UTC")
    return sdf.format(Date(tsMs))
  }

  fun computeStats(
    closedTrades: List<MicroGrowthClosedTradeDto>,
    entryTimestampsMs: List<Long>,
    config: MicroGrowthConfigDto,
    nowMs: Long = System.currentTimeMillis()
  ): MicroGrowthStatsDto {
    val today = utcDayKey(nowMs)
    var wins = 0
    var losses = 0
    var breakEven = 0
    var cumProfit = 0.0
    var totalLoss = 0.0
    var totalFees = 0.0
    var todayNet = 0.0

    for (t in closedTrades) {
      totalFees += max(0.0, t.tradingFeesUsdt)
      cumProfit += t.netRealizedPnlUsdt
      when {
        t.netRealizedPnlUsdt > 0.00001 -> wins++
        t.netRealizedPnlUsdt < -0.00001 -> {
          losses++
          totalLoss += abs(t.netRealizedPnlUsdt)
        }
        else -> breakEven++
      }
      if (utcDayKey(t.closedAtMs) == today) {
        todayNet += t.netRealizedPnlUsdt
      }
    }

    val todayEntries = entryTimestampsMs.count { utcDayKey(it) == today }
    val lossLimitHit = todayNet <= -abs(config.dailyMaxLossUsdt)
    val profitTargetHit = todayNet >= abs(config.dailyProfitTargetMinUsdt)
    val haltedReason = when {
      lossLimitHit -> "Daily max loss limit reached (-$${"%.2f".format(abs(config.dailyMaxLossUsdt))}). Trading paused until next UTC day."
      profitTargetHit -> "Daily profit target reached (+$${"%.2f".format(todayNet)} >= +$${"%.2f".format(config.dailyProfitTargetMinUsdt)}). Pausing new entries."
      todayEntries >= config.maxEntriesPerDay -> "Daily entry cap reached ($todayEntries/${config.maxEntriesPerDay})."
      else -> null
    }
    return MicroGrowthStatsDto(
      totalTrades = closedTrades.size,
      winningTrades = wins,
      losingTrades = losses,
      breakEvenTrades = breakEven,
      winRatePct = if (closedTrades.isNotEmpty()) (wins.toDouble() / closedTrades.size.toDouble()) * 100.0 else 0.0,
      totalCumulativeProfitUsdt = cumProfit,
      totalRealizedLossUsdt = totalLoss,
      totalFeesUsdt = totalFees,
      todayRealizedNetPnlUsdt = todayNet,
      todayEntriesCount = todayEntries,
      dailyTargetReached = profitTargetHit,
      dailyLossLimitReached = lossLimitHit,
      tradingHaltedReason = haltedReason
    )
  }

  fun evaluateCandidate(
    symbol: String,
    filters: SpotSymbolFilters,
    book: SpotBookTicker,
    quoteVolume24h: Double,
    candles1h: List<CandleBar>,
    candles15m: List<CandleBar>,
    account: MicroGrowthAccountSummaryDto,
    config: MicroGrowthConfigDto,
    stats: MicroGrowthStatsDto,
    hasActivePosition: Boolean,
    nowMs: Long = System.currentTimeMillis()
  ): MicroGrowthCandidate {
    val snap1h = TechnicalIndicators.analyze(symbol, candles1h)
    val snap15m = TechnicalIndicators.analyze(symbol, candles15m)
    val confirmations = mutableListOf<String>()

    val trend1hBullish = snap1h.ema9 > snap1h.ema21 && snap1h.lastPrice >= snap1h.ema21
    if (trend1hBullish) confirmations += "1H EMA9 > EMA21"
    if (snap15m.ema9 > snap15m.ema21) confirmations += "15M EMA9 > EMA21"
    if (snap15m.rsi14 in 45.0..68.0) confirmations += "RSI14 ${"%.1f".format(snap15m.rsi14)}"
    if (snap15m.macdHistogram > 0.0 || snap15m.macdLine > snap15m.macdSignal) confirmations += "MACD Bullish"
    if (snap15m.volumeRatio >= 1.05) confirmations += "Vol ${"%.2f".format(snap15m.volumeRatio)}x"

    val entryAsk = if (book.askPrice > 0.0) book.askPrice else snap15m.lastPrice
    val entryBid = if (book.bidPrice > 0.0) book.bidPrice else entryAsk
    val spreadPct = if (entryBid > 0.0 && entryAsk >= entryBid) ((entryAsk - entryBid) / entryBid) * 100.0 else 0.0
    val nearSupport = snap15m.recentSupport > 0.0 && entryAsk <= snap15m.recentSupport * 1.04
    if (nearSupport) confirmations += "Near Support"

    val atr = if (snap15m.atr14 > 0.0) snap15m.atr14 else entryAsk * 0.008
    val supportBound = if (snap15m.recentSupport in (entryAsk * 0.94)..entryAsk) snap15m.recentSupport * 0.998 else entryAsk - atr * 1.5
    val rawSl = max(entryAsk * 0.97, min(entryAsk - atr * 1.2, supportBound))
    val sl = DirectBinanceSpotClient.roundToStep(rawSl, filters.tickSize)

    val resistanceTarget = if (snap15m.recentResistance > entryAsk * 1.015) snap15m.recentResistance * 0.998 else entryAsk + atr * 3.0
    val rawTp = max(entryAsk + (entryAsk - sl) * 2.2, resistanceTarget)
    val tp = DirectBinanceSpotClient.roundToStep(rawTp, filters.tickSize)

    // Risk & allocation sizing
    val maxAllocPct = config.maxAllocationPct.coerceIn(0.10, 0.90)
    val effectiveAvailable = if (account.connected) account.availableUsdt else 0.0
    val effectiveEquity = if (account.connected) account.totalEquityUsdt else 0.0
    val maxAllocationUsdt = effectiveAvailable * maxAllocPct
    val targetRiskUsdt = effectiveEquity * config.targetRiskPct.coerceIn(0.002, 0.02)
    val maxRiskUsdt = effectiveEquity * config.maxRiskPct.coerceIn(0.005, 0.02)
    val entryFeeRate = max(0.0, account.takerFeeRate)
    val exitFeeRate = max(0.0, account.makerFeeRate)

    val stopCostPerUnit = max(1e-12, (entryAsk - sl) + entryAsk * (entryFeeRate + exitFeeRate + ESTIMATED_SLIPPAGE_RATE))
    val qtyByTarget = if (effectiveEquity > 0.0) targetRiskUsdt / stopCostPerUnit else 0.0
    val qtyByMax = if (effectiveEquity > 0.0) maxRiskUsdt / stopCostPerUnit else 0.0
    val qtyByAlloc = if (effectiveAvailable > 0.0 && entryAsk > 0.0) maxAllocationUsdt / (entryAsk * (1.0 + entryFeeRate)) else 0.0

    var qty = min(qtyByTarget, qtyByAlloc)
    if (qty * entryAsk < filters.minNotional) qty = min(qtyByMax, qtyByAlloc)
    qty = DirectBinanceSpotClient.roundToStep(qty, filters.stepSize)

    val investedUsdt = qty * entryAsk
    val grossProfit = max(0.0, (tp - entryAsk) * qty)
    val entryFee = investedUsdt * entryFeeRate
    val exitFee = tp * qty * exitFeeRate
    val spreadCost = max(0.0, entryAsk - entryBid) * qty
    val slippageCost = investedUsdt * ESTIMATED_SLIPPAGE_RATE * 2.0
    val netProfit = grossProfit - entryFee - exitFee - spreadCost - slippageCost
    val grossLossAtSl = max(0.0, entryAsk - sl) * qty
    val slExitFee = sl * qty * entryFeeRate
    val maxLoss = grossLossAtSl + entryFee + slExitFee + spreadCost + slippageCost
    val netRr = if (maxLoss > 0.0) netProfit / maxLoss else 0.0

    val skipReason: String? = when {
      !account.connected -> "Connect Binance Mainnet Spot key to verify balance & execute."
      account.blockerReason != null -> account.blockerReason
      hasActivePosition -> "Max 1 open position active."
      stats.dailyLossLimitReached -> stats.tradingHaltedReason
      stats.dailyTargetReached -> stats.tradingHaltedReason
      stats.todayEntriesCount >= config.maxEntriesPerDay -> "Daily entry limit reached (${stats.todayEntriesCount}/${config.maxEntriesPerDay})."
      !trend1hBullish -> "1H trend not confirmed bullish (EMA9 <= EMA21)."
      confirmations.size < 4 -> "Needs >=4 bullish confirmations (has ${confirmations.size})."
      spreadPct > 0.25 -> "Spread too wide (${"%.3f".format(spreadPct)}% > 0.25%)."
      qty <= 0.0 || qty < filters.minQty -> "Qty below Binance minQty (${filters.minQty}) within 2% risk & 90% cap."
      investedUsdt < filters.minNotional -> "90% alloc ($${"%.2f".format(maxAllocationUsdt)}) or 2% risk qty ($${"%.2f".format(investedUsdt)}) < Binance MIN_NOTIONAL $${"%.2f".format(filters.minNotional)}."
      maxLoss > maxRiskUsdt * 1.05 -> "Stop Loss risk ($${"%.4f".format(maxLoss)}) > 2% max risk ($${"%.4f".format(maxRiskUsdt)})."
      netProfit <= 0.0 -> "Expected NET profit negative ($${"%.4f".format(netProfit)}) after fees/spread/slippage."
      netRr < config.minNetRewardRisk.coerceAtLeast(1.5) -> "NET R:R ${"%.2f".format(netRr)}:1 < ${"%.1f".format(config.minNetRewardRisk.coerceAtLeast(1.5))}:1."
      else -> null
    }

    val liquidityScore = (kotlin.math.log10(max(1.0, quoteVolume24h)) * 4.0).coerceIn(0.0, 30.0)
    val spreadScore = ((0.30 - spreadPct).coerceAtLeast(0.0) * 60.0).coerceIn(0.0, 20.0)
    val confirmScore = confirmations.size * 7.0
    val netScore = if (netRr > 0.0) min(20.0, netRr * 6.0) else 0.0
    val rankScore = (liquidityScore + spreadScore + confirmScore + netScore + if (skipReason == null) 25.0 else 0.0)

    val rationale = if (confirmations.isEmpty()) "No bullish confluence" else confirmations.joinToString(" • ")

    return MicroGrowthCandidate(
      symbol = symbol,
      baseAsset = filters.baseAsset,
      rankScore = rankScore,
      eligible = skipReason == null,
      skipReason = skipReason,
      bidPrice = entryBid,
      askPrice = entryAsk,
      spreadPct = spreadPct,
      quoteVolume24h = quoteVolume24h,
      trend1hBullish = trend1hBullish,
      ema9_15m = snap15m.ema9,
      ema21_15m = snap15m.ema21,
      rsi14_15m = snap15m.rsi14,
      macdHistogram15m = snap15m.macdHistogram,
      atr14_15m = snap15m.atr14,
      volumeRatio15m = snap15m.volumeRatio,
      support15m = snap15m.recentSupport,
      resistance15m = snap15m.recentResistance,
      stopLoss = sl,
      takeProfit = tp,
      quantity = qty,
      investedUsdt = investedUsdt,
      minNotionalUsdt = filters.minNotional,
      expectedGrossProfitUsdt = grossProfit,
      entryFeeUsdt = entryFee,
      exitFeeUsdt = exitFee,
      spreadCostUsdt = spreadCost,
      slippageCostUsdt = slippageCost,
      expectedNetProfitUsdt = netProfit,
      expectedMaxLossUsdt = maxLoss,
      netRewardRisk = netRr,
      confirmations = confirmations,
      rationale = rationale,
      scannedAtMs = nowMs
    )
  }
}
