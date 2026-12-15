package com.example.domain

import com.example.data.model.TradingStrategy
import kotlin.math.abs

data class LiveEngineEvent(
  val id: String,
  val timestampMs: Long,
  val phase: String,
  val title: String,
  val detail: String,
  val symbol: String = "",
  val isPositive: Boolean = true
)

data class StrategyCheckItem(
  val label: String,
  val passed: Boolean,
  val detail: String
)

data class StrategyGateResult(
  val passed: Boolean,
  val checks: List<StrategyCheckItem>,
  val summaryReason: String
)

enum class KeepTrackingAction {
  HOLD,
  ADJUST_SL,
  ADJUST_SL_AND_TP
}

data class KeepTrackingDecision(
  val action: KeepTrackingAction,
  val newStopLoss: Double? = null,
  val newTakeProfit: Double? = null,
  val ruleTag: String = "HOLD",
  val reason: String = "Position protection aligned with current market structure."
)

object StrategyGateEvaluator {

  fun evaluateStrategyAndMarketGate(
    action: String,
    symbol: String,
    confidence: Double,
    entryPrice: Double,
    stopLoss: Double,
    takeProfit: Double,
    snap: IndicatorSnapshot?,
    higherTimeframeBias: String,
    fundingRatePct: Double,
    activeStrategies: List<TradingStrategy>,
    candles: List<CandleBar>,
    minConfidence: Double,
    minRiskRewardRatio: Double
  ): StrategyGateResult {
    val cleanAction = action.trim().uppercase()
    if (cleanAction == "NO_TRADE" || cleanAction == "HOLD") {
      return StrategyGateResult(
        passed = false,
        checks = listOf(
          StrategyCheckItem("Signal Direction", false, "AI returned $cleanAction (waiting for higher-probability setup)")
        ),
        summaryReason = "No entry triggered ($cleanAction): conditions below threshold."
      )
    }

    val isShort = cleanAction == "SHORT" || cleanAction == "SELL"
    val checks = mutableListOf<StrategyCheckItem>()

    val geo = DeterministicRiskValidator.validateDirectionalGeometry(
      action = cleanAction,
      entryPrice = entryPrice,
      stopLoss = stopLoss,
      takeProfit = takeProfit,
      minRiskRewardRatio = minRiskRewardRatio
    )
    checks += StrategyCheckItem(
      label = "R:R & Geometry",
      passed = geo.valid,
      detail = if (geo.valid) "R:R 1:${"%.2f".format(geo.riskRewardRatio)}" else geo.reason
    )

    val confOk = confidence >= minConfidence
    checks += StrategyCheckItem(
      label = "Confidence",
      passed = confOk,
      detail = "${(confidence * 100).toInt()}% (min ${(minConfidence * 100).toInt()}%)"
    )

    if (snap != null) {
      val atrOk = snap.atrPct in 0.15..9.0
      checks += StrategyCheckItem(
        label = "Volatility Regime",
        passed = atrOk,
        detail = "ATR ${"%.2f".format(snap.atrPct)}% (${snap.setupRegime})"
      )

      val htfOpposing = (isShort && higherTimeframeBias == "BULLISH") || (!isShort && higherTimeframeBias == "BEARISH")
      val macdAligned = if (isShort) snap.macdLine <= snap.macdSignal else snap.macdLine >= snap.macdSignal
      val bbReversal = if (isShort) snap.bbPercentB >= 0.75 else snap.bbPercentB <= 0.25
      val strongScoreOrVol = (if (isShort) snap.quantScore <= -26 else snap.quantScore >= 26) || snap.volumeRatio >= 1.25
      val trendQualityOk = if (htfOpposing) {
        // Counter-trend mean reversion / early swing reversal allowed only on BB extreme or lower-ADX momentum flip
        (bbReversal && macdAligned) || (snap.adx14 < 22.0 && macdAligned)
      } else {
        snap.adx14 >= 18.0 || (snap.adx14 >= 15.0 && strongScoreOrVol)
      }
      checks += StrategyCheckItem(
        label = "Multi-TF Confluence",
        passed = trendQualityOk,
        detail = "ADX ${"%.1f".format(snap.adx14)}, 4h=$higherTimeframeBias, BB=${"%.2f".format(snap.bbPercentB)}, Score=${snap.quantScore}"
      )

      val fundingSafe = if (isShort) fundingRatePct >= -0.08 else fundingRatePct <= 0.08
      checks += StrategyCheckItem(
        label = "Funding Crowding",
        passed = fundingSafe,
        detail = "${if (fundingRatePct >= 0) "+" else ""}${"%.4f".format(fundingRatePct)}%"
      )

      val enabledRules = activeStrategies.filter { it.active }
      val matchingRules = enabledRules.filter {
        it.symbol.equals(symbol, ignoreCase = true) || it.symbol.equals("ALL", ignoreCase = true)
      }
      if (matchingRules.isNotEmpty()) {
        val closes = candles.map { it.close }
        var anyRulePassed = false
        val ruleFailures = mutableListOf<String>()

        for (rule in matchingRules) {
          val fastSeries = if (closes.size >= rule.fastEma) TechnicalIndicators.computeEma(closes, rule.fastEma.toInt()) else emptyList()
          val slowSeries = if (closes.size >= rule.slowEma) TechnicalIndicators.computeEma(closes, rule.slowEma.toInt()) else emptyList()
          val fastVal = fastSeries.lastOrNull() ?: snap.ema9
          val slowVal = slowSeries.lastOrNull() ?: snap.ema21

          val emaOk = if (isShort) fastVal < slowVal else fastVal > slowVal
          val rsiOk = if (isShort) {
            val shortMin = (100.0 - rule.rsiBuyMax).coerceAtMost(52.0)
            snap.rsi14 >= shortMin
          } else {
            snap.rsi14 <= rule.rsiBuyMax
          }
          val macdOk = !rule.requireMacd || (if (isShort) snap.macdLine <= snap.macdSignal else snap.macdLine >= snap.macdSignal)
          val vwapOk = !rule.requireVwap || (if (isShort) snap.lastPrice <= snap.vwap else snap.lastPrice >= snap.vwap)

          if (emaOk && rsiOk && macdOk && vwapOk) {
            anyRulePassed = true
            break
          } else {
            val missing = buildList {
              if (!emaOk) add("EMA ${rule.fastEma}/${rule.slowEma}")
              if (!rsiOk) add("RSI ${"%.1f".format(snap.rsi14)}")
              if (!macdOk) add("MACD")
              if (!vwapOk) add("VWAP")
            }.joinToString(", ")
            ruleFailures += "${rule.name}: failed $missing"
          }
        }

        checks += StrategyCheckItem(
          label = "Active Strategy Rules",
          passed = anyRulePassed,
          detail = if (anyRulePassed) "${matchingRules.first().name} satisfied" else ruleFailures.joinToString("; ")
        )
      }
    }

    val failed = checks.filterNot { it.passed }
    return StrategyGateResult(
      passed = failed.isEmpty(),
      checks = checks,
      summaryReason = if (failed.isEmpty()) {
        "All ${checks.size} strategy conditions satisfied ($cleanAction $symbol)."
      } else {
        "Blocked: ${failed.joinToString(" | ") { "${it.label}: ${it.detail}" }}"
      }
    )
  }

  fun evaluateKeepTrackingAdjustment(
    positionSide: String,
    entryPrice: Double,
    currentPrice: Double,
    currentStopLoss: Double,
    currentTakeProfit: Double,
    snap: IndicatorSnapshot
  ): KeepTrackingDecision {
    if (entryPrice <= 0.0 || currentPrice <= 0.0) {
      return KeepTrackingDecision(KeepTrackingAction.HOLD)
    }
    val isShort = positionSide.equals("SHORT", ignoreCase = true)
    val atr = snap.atr14.takeIf { it > 0.0 } ?: (currentPrice * 0.012)
    val favMove = if (isShort) entryPrice - currentPrice else currentPrice - entryPrice
    if (favMove <= 0.0) {
      // Never widen Stop-Loss on losing trades
      return KeepTrackingDecision(KeepTrackingAction.HOLD, reason = "Protecting initial invalidation level.")
    }

    val tpDist = if (currentTakeProfit > 0.0) abs(currentTakeProfit - entryPrice) else atr * 2.5
    val feeBufferPct = 0.0008
    val breakEvenPrice = if (isShort) entryPrice * (1.0 - feeBufferPct) else entryPrice * (1.0 + feeBufferPct)

    // 1. Check for strong trend continuation near TP -> Trail SL tight & extend TP
    if (currentTakeProfit > 0.0 && snap.adx14 >= 28.0) {
      val distToTp = if (isShort) currentPrice - currentTakeProfit else currentTakeProfit - currentPrice
      val momentumAligned = if (isShort) snap.ema9 < snap.ema21 && snap.macdHistogram < 0.0 else snap.ema9 > snap.ema21 && snap.macdHistogram > 0.0
      if (distToTp in 0.0..(atr * 0.45) && momentumAligned) {
        val tightSl = if (isShort) currentPrice + atr * 0.90 else currentPrice - atr * 0.90
        val slImproved = isTighterStop(isShort, currentStopLoss, tightSl)
        val extendedTp = if (isShort) currentTakeProfit - atr * 0.85 else currentTakeProfit + atr * 0.85
        if (slImproved && extendedTp > 0.0) {
          return KeepTrackingDecision(
            action = KeepTrackingAction.ADJUST_SL_AND_TP,
            newStopLoss = tightSl,
            newTakeProfit = extendedTp,
            ruleTag = "TP_RUNNER_EXTEND",
            reason = "Strong ADX ${"%.1f".format(snap.adx14)} runner: locked SL to ${formatCryptoPrice(tightSl)} and extended TP to ${formatCryptoPrice(extendedTp)}."
          )
        }
      }
    }

    // 2. Check for momentum reversal while in solid profit (>= 0.6 ATR) -> tighten SL closely
    val momentumOpposing = if (isShort) {
      snap.ema9 > snap.ema21 && snap.macdHistogram > 0.0 && snap.rsi14 > 58.0
    } else {
      snap.ema9 < snap.ema21 && snap.macdHistogram < 0.0 && snap.rsi14 < 42.0
    }
    if (favMove >= atr * 0.60 && momentumOpposing) {
      val guardSl = if (isShort) currentPrice + atr * 0.70 else currentPrice - atr * 0.70
      val safeGuardSl = if (isShort) minOf(guardSl, breakEvenPrice) else maxOf(guardSl, breakEvenPrice)
      if (isTighterStop(isShort, currentStopLoss, safeGuardSl) && hasSafeSlRoom(isShort, currentPrice, safeGuardSl, atr * 0.15)) {
        return KeepTrackingDecision(
          action = KeepTrackingAction.ADJUST_SL,
          newStopLoss = safeGuardSl,
          ruleTag = "MOMENTUM_LOCK",
          reason = "Reversal signal detected (EMA9/MACD flip): locked profit SL at ${formatCryptoPrice(safeGuardSl)}."
        )
      }
    }

    // 3. ATR Trailing Stop once move >= 1.5x ATR
    if (favMove >= atr * 1.50) {
      val atrTrail = if (isShort) currentPrice + atr * 1.35 else currentPrice - atr * 1.35
      val candidateSl = if (isShort) minOf(atrTrail, breakEvenPrice) else maxOf(atrTrail, breakEvenPrice)
      if (isTighterStop(isShort, currentStopLoss, candidateSl) && hasSafeSlRoom(isShort, currentPrice, candidateSl, atr * 0.20)) {
        return KeepTrackingDecision(
          action = KeepTrackingAction.ADJUST_SL,
          newStopLoss = candidateSl,
          ruleTag = "ATR_TRAIL",
          reason = "Trailing SL with 1.35x ATR to ${formatCryptoPrice(candidateSl)} as price moved +${"%.2f".format(favMove / atr)} ATR."
        )
      }
    }

    // 4. Breakeven Lock once move >= 45% toward TP or >= 1.1x ATR
    if ((tpDist > 0.0 && favMove >= tpDist * 0.45) || favMove >= atr * 1.10) {
      if (isTighterStop(isShort, currentStopLoss, breakEvenPrice) && hasSafeSlRoom(isShort, currentPrice, breakEvenPrice, atr * 0.12)) {
        return KeepTrackingDecision(
          action = KeepTrackingAction.ADJUST_SL,
          newStopLoss = breakEvenPrice,
          ruleTag = "BREAKEVEN_LOCK",
          reason = "Moved SL to breakeven (${formatCryptoPrice(breakEvenPrice)}) after reaching ${"%.0f".format((favMove / tpDist.coerceAtLeast(1e-9)) * 100)}% of target."
        )
      }
    }

    return KeepTrackingDecision(KeepTrackingAction.HOLD)
  }

  private fun isTighterStop(isShort: Boolean, currentSl: Double, candidateSl: Double): Boolean {
    if (candidateSl <= 0.0) return false
    if (currentSl <= 0.0) return true
    return if (isShort) candidateSl < currentSl * 0.999 else candidateSl > currentSl * 1.001
  }

  private fun hasSafeSlRoom(isShort: Boolean, currentPrice: Double, candidateSl: Double, minBuffer: Double): Boolean {
    return if (isShort) candidateSl > currentPrice + minBuffer else candidateSl < currentPrice - minBuffer
  }
}
