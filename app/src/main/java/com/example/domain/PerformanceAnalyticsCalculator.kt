package com.example.domain

import com.example.data.local.CachedTickerEntity
import com.example.data.model.BacktestReport
import com.example.data.model.SpotPosition
import com.example.data.model.TradeRecord
import com.example.data.model.TradingStrategy
import com.example.data.remote.EligibilityReportDto
import com.example.data.remote.RankedSelectionReportDto
import com.example.data.remote.SelfDiagnosisDto
import com.example.data.remote.WorkerPerformanceTradeDto
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

object ScannerCategory {
  const val FAV = "FAV"
  const val ALL = "ALL"
  const val GAINERS = "GAINERS"
  const val LOSERS = "LOSERS"
  const val HOT = "HOT"

  val ALL_CATEGORIES = listOf(FAV, ALL, GAINERS, LOSERS, HOT)

  fun normalize(raw: String?, scanAllFallback: Boolean = false): String {
    return when (raw?.trim()?.uppercase(Locale.US)) {
      ALL -> ALL
      FAV, "FAVORITES", "WATCHLIST" -> FAV
      GAINERS -> GAINERS
      LOSERS -> LOSERS
      HOT, "TRENDING" -> HOT
      else -> if (scanAllFallback) ALL else FAV
    }
  }

  fun label(category: String, isArabic: Boolean = false): String {
    return when (normalize(category)) {
      FAV -> if (isArabic) "المفضلة" else "Favorites"
      ALL -> if (isArabic) "كل الأسواق" else "All Markets"
      GAINERS -> if (isArabic) "الرابحون" else "Gainers"
      LOSERS -> if (isArabic) "الخاسرون" else "Losers"
      HOT -> if (isArabic) "الرائج" else "Hot"
      else -> if (isArabic) "المفضلة" else "Favorites"
    }
  }

  fun filterAndRankTickers(
    category: String,
    allTickers: List<CachedTickerEntity>,
    watchlist: List<String>,
    limit: Int = 24
  ): List<CachedTickerEntity> {
    val norm = normalize(category)
    val cleanWatchlist = watchlist.map { it.trim().uppercase(Locale.US) }.filter { it.isNotBlank() }.distinct()
    val bySymbol = allTickers.associateBy { it.symbol.trim().uppercase(Locale.US) }

    if (norm == FAV) {
      return cleanWatchlist.mapNotNull { bySymbol[it] }.take(limit)
    }

    val liquidPool = allTickers.filter {
      it.lastPrice > 0.0 &&
        (it.symbol.endsWith("USDT", ignoreCase = true) || it.symbol.endsWith("USDC", ignoreCase = true)) &&
        it.quoteVolume >= 1_000_000.0
    }

    return when (norm) {
      GAINERS -> liquidPool
        .filter { it.priceChangePercent > 0.0 }
        .sortedByDescending { it.priceChangePercent }
        .take(limit)
      LOSERS -> liquidPool
        .filter { it.priceChangePercent < 0.0 }
        .sortedBy { it.priceChangePercent }
        .take(limit)
      HOT -> liquidPool
        .sortedByDescending { abs(it.priceChangePercent) * log10(it.quoteVolume.coerceAtLeast(10.0) + 10.0) }
        .take(limit)
      else -> {
        val gainers = liquidPool.sortedByDescending { it.priceChangePercent }.take(8)
        val losers = liquidPool.sortedBy { it.priceChangePercent }.take(8)
        val topVol = liquidPool.sortedByDescending { it.quoteVolume }.take(8)
        val affordable = liquidPool.filter { it.lastPrice < 25.0 }.sortedByDescending { it.quoteVolume }.take(8)
        val watchTickers = cleanWatchlist.mapNotNull { bySymbol[it] }
        (gainers + losers + topVol + affordable + watchTickers)
          .distinctBy { it.symbol.uppercase(Locale.US) }
          .take(limit)
      }
    }
  }
}

data class ClosedTradeStatInput(
  val id: String,
  val symbol: String,
  val mode: String,
  val positionSide: String,
  val leverage: Int,
  val entryPrice: Double,
  val exitPrice: Double,
  val quantity: Double,
  val realizedPnlUsdt: Double,
  val feeUsdt: Double,
  val roePct: Double,
  val durationMs: Long,
  val closedAtMs: Long,
  val closingReason: String,
  val source: String
)

data class EquityPoint(
  val index: Int,
  val timestampMs: Long,
  val cumulativePnlUsdt: Double,
  val symbol: String
)

data class StrategyComparisonItem(
  val strategyName: String,
  val symbol: String,
  val timeframe: String,
  val active: Boolean,
  val tradesCount: Int,
  val winRatePct: Double,
  val returnPct: Double,
  val maxDrawdownPct: Double,
  val sharpeRatio: Double,
  val sourceLabel: String
)

data class PerformanceSummary(
  val isEmpty: Boolean = true,
  val totalTrades: Int = 0,
  val wins: Int = 0,
  val losses: Int = 0,
  val winRatePct: Double = 0.0,
  val netPnlUsdt: Double = 0.0,
  val grossPnlUsdt: Double = 0.0,
  val totalFeesUsdt: Double = 0.0,
  val profitFactor: Double = 0.0,
  val maxDrawdownUsdt: Double = 0.0,
  val maxDrawdownPct: Double = 0.0,
  val avgDurationMs: Long = 0L,
  val bestTradeUsdt: Double = 0.0,
  val worstTradeUsdt: Double = 0.0,
  val equityCurve: List<EquityPoint> = emptyList(),
  val strategyComparisons: List<StrategyComparisonItem> = emptyList(),
  val recentClosedTrades: List<ClosedTradeStatInput> = emptyList()
)

object PerformanceAnalyticsCalculator {
  fun isClosedTradeRecord(trade: TradeRecord): Boolean {
    return trade.decisionId.equals("risk_exit", ignoreCase = true) ||
      trade.binanceOrderId.contains("-EXIT-", ignoreCase = true) ||
      trade.binanceOrderId.startsWith("CLOSE-", ignoreCase = true) ||
      abs(trade.realizedPnlUsdt) > 1e-9
  }

  fun compute(
    trades: List<TradeRecord>,
    workerTrades: List<WorkerPerformanceTradeDto> = emptyList(),
    positions: List<SpotPosition> = emptyList(),
    strategies: List<TradingStrategy> = emptyList(),
    backtests: List<BacktestReport> = emptyList(),
    startingCapitalUsdt: Double = 0.0
  ): PerformanceSummary {
    val combined = mutableListOf<ClosedTradeStatInput>()
    val seenKeys = HashSet<String>()

    workerTrades
      .filter { it.closedAtMs > 0L }
      .sortedByDescending { it.closedAtMs }
      .forEach { wt ->
        val dedupBucket = wt.closedAtMs / 10_000L
        val key = "${wt.symbol.uppercase(Locale.US)}_${wt.mode.uppercase(Locale.US)}_$dedupBucket"
        if (seenKeys.add(key)) {
          combined += ClosedTradeStatInput(
            id = wt.id.ifBlank { "wk_${wt.symbol}_${wt.closedAtMs}" },
            symbol = wt.symbol.uppercase(Locale.US),
            mode = wt.mode.ifBlank { "TESTNET" }.uppercase(Locale.US),
            positionSide = wt.positionSide.ifBlank { "LONG" }.uppercase(Locale.US),
            leverage = wt.leverage.coerceAtLeast(1),
            entryPrice = wt.entryPrice,
            exitPrice = wt.exitPrice,
            quantity = wt.quantity,
            realizedPnlUsdt = wt.netPnlUsdt,
            feeUsdt = wt.totalFeesUsdt,
            roePct = wt.roePct,
            durationMs = wt.durationMs.coerceAtLeast(0L),
            closedAtMs = wt.closedAtMs,
            closingReason = wt.closingReason.ifBlank { "Verified Close" },
            source = "WORKER"
          )
        }
      }

    val positionsBySymbol = positions.groupBy { it.symbol.uppercase(Locale.US) }
    trades
      .filter { isClosedTradeRecord(it) }
      .forEach { tr ->
        val ts = tr.createdAt?.toDate()?.time ?: tr.updatedAt?.toDate()?.time ?: 0L
        val sym = tr.symbol.uppercase(Locale.US)
        val modeNorm = tr.mode.ifBlank { "PAPER" }.uppercase(Locale.US)
        val bucket = ts / 10_000L
        val orderKey = if (tr.binanceOrderId.isNotBlank()) "OID_${tr.binanceOrderId}" else "${sym}_${modeNorm}_$bucket"
        val symBucketKey = "${sym}_${modeNorm}_$bucket"
        if (symBucketKey in seenKeys || !seenKeys.add(orderKey)) {
          return@forEach
        }
        seenKeys.add(symBucketKey)

        val matchedPos = positionsBySymbol[sym]?.firstOrNull {
          it.status != "OPEN" && it.mode.equals(modeNorm, ignoreCase = true)
        }
        val openedMs = matchedPos?.createdAt?.toDate()?.time ?: 0L
        val closedMs = ts.takeIf { it > 0L } ?: matchedPos?.updatedAt?.toDate()?.time ?: 0L
        val duration = if (openedMs > 0L && closedMs > openedMs) closedMs - openedMs else 0L
        val entryPx = matchedPos?.entryPrice ?: 0.0
        val margin = if (tr.leverage > 0L && tr.notionalUsdt > 0.0) {
          tr.notionalUsdt / tr.leverage.toDouble()
        } else {
          matchedPos?.effectiveMarginUsdt() ?: 0.0
        }
        val roe = if (margin > 0.0) (tr.realizedPnlUsdt / margin) * 100.0 else 0.0

        combined += ClosedTradeStatInput(
          id = tr.id.ifBlank { orderKey },
          symbol = sym,
          mode = modeNorm,
          positionSide = tr.positionSide.ifBlank { "LONG" }.uppercase(Locale.US),
          leverage = tr.leverage.toInt().coerceAtLeast(1),
          entryPrice = entryPx,
          exitPrice = tr.price,
          quantity = tr.quantity,
          realizedPnlUsdt = tr.realizedPnlUsdt,
          feeUsdt = tr.feeUsdt,
          roePct = roe,
          durationMs = duration,
          closedAtMs = closedMs,
          closingReason = if (modeNorm == "PAPER") "Paper Position Close" else "Exchange Close",
          source = if (modeNorm == "PAPER") "PAPER" else "LEDGER"
        )
      }

    val comparisons = buildStrategyComparisons(strategies, backtests)
    if (combined.isEmpty()) {
      return PerformanceSummary(
        isEmpty = true,
        strategyComparisons = comparisons
      )
    }

    val chronological = combined.sortedBy { it.closedAtMs }
    var wins = 0
    var losses = 0
    var grossWin = 0.0
    var grossLossAbs = 0.0
    var netPnl = 0.0
    var totalFees = 0.0
    var cumPnl = 0.0
    var peakCumPnl = 0.0
    var maxDdUsdt = 0.0
    var maxDdPct = 0.0
    var bestTrade = Double.NEGATIVE_INFINITY
    var worstTrade = Double.POSITIVE_INFINITY
    val durations = mutableListOf<Long>()
    val curve = ArrayList<EquityPoint>(chronological.size)

    chronological.forEachIndexed { idx, trade ->
      if (trade.realizedPnlUsdt >= 0.0) {
        wins++
        grossWin += trade.realizedPnlUsdt
      } else {
        losses++
        grossLossAbs += abs(trade.realizedPnlUsdt)
      }
      netPnl += trade.realizedPnlUsdt
      totalFees += trade.feeUsdt
      if (trade.realizedPnlUsdt > bestTrade) bestTrade = trade.realizedPnlUsdt
      if (trade.realizedPnlUsdt < worstTrade) worstTrade = trade.realizedPnlUsdt
      if (trade.durationMs > 0L) durations += trade.durationMs

      cumPnl += trade.realizedPnlUsdt
      if (cumPnl > peakCumPnl) peakCumPnl = cumPnl
      val dd = peakCumPnl - cumPnl
      if (dd > maxDdUsdt) maxDdUsdt = dd
      val denom = if (startingCapitalUsdt > 0.0) {
        (startingCapitalUsdt + peakCumPnl).coerceAtLeast(1.0)
      } else {
        max(peakCumPnl, grossWin).coerceAtLeast(1.0)
      }
      val ddPct = ((dd / denom) * 100.0).coerceIn(0.0, 100.0)
      if (ddPct > maxDdPct) maxDdPct = ddPct

      curve += EquityPoint(
        index = idx + 1,
        timestampMs = trade.closedAtMs,
        cumulativePnlUsdt = cumPnl,
        symbol = trade.symbol
      )
    }

    val total = chronological.size
    val winRate = (wins.toDouble() / total.toDouble()) * 100.0
    val profitFactor = when {
      grossLossAbs > 1e-9 -> grossWin / grossLossAbs
      grossWin > 0.0 -> 99.99
      else -> 0.0
    }
    val avgDuration = if (durations.isNotEmpty()) durations.sum() / durations.size else 0L

    return PerformanceSummary(
      isEmpty = false,
      totalTrades = total,
      wins = wins,
      losses = losses,
      winRatePct = winRate,
      netPnlUsdt = netPnl,
      grossPnlUsdt = netPnl + totalFees,
      totalFeesUsdt = totalFees,
      profitFactor = profitFactor,
      maxDrawdownUsdt = maxDdUsdt,
      maxDrawdownPct = maxDdPct,
      avgDurationMs = avgDuration,
      bestTradeUsdt = if (bestTrade.isFinite()) bestTrade else 0.0,
      worstTradeUsdt = if (worstTrade.isFinite()) worstTrade else 0.0,
      equityCurve = curve,
      strategyComparisons = comparisons,
      recentClosedTrades = chronological.asReversed()
    )
  }

  private fun buildStrategyComparisons(
    strategies: List<TradingStrategy>,
    backtests: List<BacktestReport>
  ): List<StrategyComparisonItem> {
    val rows = mutableListOf<StrategyComparisonItem>()
    backtests.take(8).forEach { bt ->
      rows += StrategyComparisonItem(
        strategyName = bt.strategyName.ifBlank { "Walk-Forward Strategy" },
        symbol = bt.symbol,
        timeframe = bt.timeframe,
        active = bt.promotedToPaper,
        tradesCount = bt.tradesCount.toInt(),
        winRatePct = bt.winRatePct,
        returnPct = bt.outOfSampleReturnPct,
        maxDrawdownPct = bt.maxDrawdownPct,
        sharpeRatio = bt.sharpeRatio,
        sourceLabel = if (bt.walkForwardPassed) "WF PASS" else "WF BACKTEST"
      )
    }
    strategies.forEach { st ->
      val alreadyIn = rows.any { it.strategyName.equals(st.name, true) && it.symbol.equals(st.symbol, true) }
      if (!alreadyIn && (st.tradesCountAvailable() || st.active)) {
        rows += StrategyComparisonItem(
          strategyName = st.name.ifBlank { "Custom Strategy" },
          symbol = st.symbol.ifBlank { "ALL" },
          timeframe = st.timeframe,
          active = st.active,
          tradesCount = 0,
          winRatePct = st.winRatePct,
          returnPct = st.lastReturnPct,
          maxDrawdownPct = 0.0,
          sharpeRatio = 0.0,
          sourceLabel = if (st.active) "ACTIVE RULE" else "SAVED RULE"
        )
      }
    }
    return rows
  }

  private fun TradingStrategy.tradesCountAvailable(): Boolean =
    abs(lastReturnPct) > 1e-9 || winRatePct > 0.0
}

data class SelfDiagnosisUiModel(
  val source: String,
  val errorCode: String,
  val symbol: String = "",
  val summary: String,
  val detail: String,
  val actionLabel: String,
  val isBlocking: Boolean = true,
  val isReady: Boolean = false
)

object SelfDiagnosisBuilder {
  fun fromWorkerDto(dto: SelfDiagnosisDto?): SelfDiagnosisUiModel? {
    if (dto == null || dto.errorCode.isBlank()) return null
    val isReady = dto.errorCode in setOf("OPPORTUNITY_VALID", "READY_AWAITING_START")
    return SelfDiagnosisUiModel(
      source = dto.source.ifBlank { "SYSTEM" },
      errorCode = dto.errorCode,
      symbol = dto.symbol,
      summary = dto.summary,
      detail = dto.detail,
      actionLabel = dto.actionLabel,
      isBlocking = dto.isBlocking,
      isReady = isReady
    )
  }

  fun fromPipelineState(
    ranked: RankedSelectionReportDto?,
    eligibility: EligibilityReportDto?,
    gate: StrategyGateResult?
  ): SelfDiagnosisUiModel? {
    fromWorkerDto(ranked?.diagnosis)?.let { return it }

    if (ranked != null) {
      if (ranked.executionStatus == "EXECUTED") {
        return SelfDiagnosisUiModel(
          source = "EXECUTION",
          errorCode = "OPPORTUNITY_VALID",
          symbol = ranked.selectedSymbol.orEmpty(),
          summary = ranked.selectedReason.ifBlank { "Valid candidate executed." },
          detail = "All technical, AI, eligibility, and risk checks passed.",
          actionLabel = "Monitor active position in Portfolio.",
          isBlocking = false,
          isReady = true
        )
      }
      if (ranked.executionStatus == "READY_AWAITING_START") {
        return SelfDiagnosisUiModel(
          source = "EXECUTION",
          errorCode = "READY_AWAITING_START",
          symbol = ranked.selectedSymbol.orEmpty(),
          summary = ranked.selectedReason.ifBlank { "Valid candidate ready for START AI." },
          detail = "Press START AI on Home to arm autonomous execution.",
          actionLabel = "Press START AI when ready.",
          isBlocking = false,
          isReady = true
        )
      }
      val top = ranked.candidates.firstOrNull()
      if (top != null) {
        val code = when {
          top.status == "REJECTED_ELIGIBILITY" && (eligibility?.availableUsdt ?: 0.0) <= 0.0 -> "INSUFFICIENT_BALANCE"
          top.status == "REJECTED_ELIGIBILITY" -> "MIN_NOTIONAL_AND_BALANCE"
          top.status == "REJECTED_RISK" -> "RISK_LIMIT"
          top.status == "REJECTED_STRATEGY" -> "STRATEGY_GATE"
          else -> "STRATEGY_GATE"
        }
        val src = when (top.status) {
          "REJECTED_ELIGIBILITY", "REJECTED_RISK" -> "RISK_CAPITAL"
          else -> "STRATEGY_AI"
        }
        return SelfDiagnosisUiModel(
          source = src,
          errorCode = code,
          symbol = top.symbol,
          summary = top.rejectionReason.ifBlank { ranked.selectedReason },
          detail = ranked.selectedReason,
          actionLabel = recommendedActionForCode(code, eligibility),
          isBlocking = true,
          isReady = false
        )
      }
    }

    if (eligibility != null && eligibility.totalChecked > 0 && eligibility.eligibleCount == 0) {
      val code = if (eligibility.availableUsdt <= 0.0) "INSUFFICIENT_BALANCE" else "MIN_NOTIONAL_AND_BALANCE"
      return SelfDiagnosisUiModel(
        source = "RISK_CAPITAL",
        errorCode = code,
        symbol = eligibility.cheapestOverallSymbol.orEmpty(),
        summary = eligibility.summaryReason,
        detail = eligibility.results.firstOrNull()?.rejectionReason ?: eligibility.summaryReason,
        actionLabel = recommendedActionForCode(code, eligibility),
        isBlocking = true,
        isReady = false
      )
    }

    if (gate != null && !gate.passed) {
      return SelfDiagnosisUiModel(
        source = "STRATEGY_AI",
        errorCode = "STRATEGY_GATE",
        summary = gate.summaryReason,
        detail = gate.checks.filterNot { it.passed }.joinToString(" | ") { "${it.label}: ${it.detail}" },
        actionLabel = "Wait for multi-timeframe trend/MACD/R:R alignment or review Risk & Strategy settings.",
        isBlocking = true,
        isReady = false
      )
    }

    return null
  }

  fun fromThrowable(err: Throwable, formattedMsg: String): SelfDiagnosisUiModel {
    val lower = formattedMsg.lowercase(Locale.US)
    val (source, code, action) = when {
      "watchlist" in lower -> Triple("SCANNER", "WATCHLIST_EMPTY", "Star at least one USD-M pair in Markets Favorites or switch scanner filter to All/Gainers/Hot.")
      "timeout" in lower || "timed out" in lower || "504" in lower -> Triple("NETWORK", "NETWORK_TIMEOUT", "Check internet/VPN stability and retry Scan.")
      "gemini" in lower || "firebase ai" in lower -> Triple("GEMINI_AI", "GEMINI_AI", "Test Gemini AI in AI Config or check Cloudflare GEMINI_API_KEY.")
      "binance" in lower || "401" in lower || "451" in lower || "waf" in lower -> Triple("BINANCE_API", "BINANCE_API", "Open Settings -> Binance Connection & Diagnostics to verify API keys and Worker status.")
      else -> Triple("EXECUTION", "EXECUTION", "Review diagnostics and retry scan.")
    }
    return SelfDiagnosisUiModel(
      source = source,
      errorCode = code,
      summary = formattedMsg,
      detail = err.message ?: formattedMsg,
      actionLabel = action,
      isBlocking = true,
      isReady = false
    )
  }

  private fun recommendedActionForCode(code: String, eligibility: EligibilityReportDto?): String {
    return when (code) {
      "INSUFFICIENT_BALANCE" -> "Sync Binance Futures margin or allocate Paper USDT in Capital Management."
      "MIN_NOTIONAL_AND_BALANCE" -> {
        val cheapest = eligibility?.cheapestOverallSymbol
        val minReq = eligibility?.lowestMinRequiredCapitalUsdt ?: 0.0
        if (cheapest != null && minReq > 0.0) {
          "Lowest min required is $${"%.2f".format(minReq)} USDT on $cheapest; add USDT or switch scanner to All/Hot for smaller pairs."
        } else {
          "Increase available USDT margin, widen Max Exposure/Risk %, or scan lower-notional pairs."
        }
      }
      "RISK_LIMIT" -> "Adjust Risk % / Stop-Loss distance or switch to lower-minimum USD-M pairs."
      else -> "Waiting for stronger multi-timeframe confluence, breakout, and R:R confirmation."
    }
  }
}
