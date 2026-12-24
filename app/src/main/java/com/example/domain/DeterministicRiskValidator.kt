package com.example.domain

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

data class RiskEvaluationInput(
  val action: String,
  val symbol: String,
  val confidence: Double,
  val entryPrice: Double,
  val stopLoss: Double,
  val takeProfit: Double,
  val positionFraction: Double,
  val allocatedCapitalUsdt: Double,
  val usedCapitalUsdt: Double,
  val dailyPnlUsdt: Double,
  val openPositionsCount: Int,
  val openSymbols: List<String>,
  val maxRiskPerTradePct: Double,
  val maxDailyLossPct: Double,
  val maxOpenPositions: Int,
  val maxExposurePct: Double,
  val minRiskRewardRatio: Double,
  val engineStatus: String,
  val tradingMode: String,
  val liveModeUnlocked: Boolean,
  val minConfidence: Double = 0.65,
  val marketCategory: String = "FUTURES",
  val futuresLeverage: Int = 5,
  val noLeverageMode: Boolean = false,
  val minNotionalUsdt: Double = 5.0,
  val minQty: Double = 0.0,
  val stepSize: Double = 0.0
)

data class RiskEvaluationOutput(
  val approved: Boolean,
  val reason: String,
  val notionalUsdt: Double,
  val quantity: Double,
  val riskRewardRatio: Double
)

data class ChartGeometryValidation(
  val valid: Boolean,
  val riskRewardRatio: Double,
  val reason: String
)

object DeterministicRiskValidator {
  fun validateDirectionalGeometry(
    action: String,
    entryPrice: Double,
    stopLoss: Double,
    takeProfit: Double,
    minRiskRewardRatio: Double = 1.5
  ): ChartGeometryValidation {
    val cleanAction = action.trim().uppercase()
    if (cleanAction == "NO_TRADE" || cleanAction == "HOLD") {
      return ChartGeometryValidation(true, 0.0, "Capital preserved ($cleanAction).")
    }
    if (!entryPrice.isFinite() || !stopLoss.isFinite() || !takeProfit.isFinite() ||
      entryPrice <= 0.0 || stopLoss <= 0.0 || takeProfit <= 0.0
    ) {
      return ChartGeometryValidation(false, 0.0, "Invalid non-positive or non-finite price levels.")
    }

    return when (cleanAction) {
      "BUY", "LONG" -> {
        if (stopLoss >= entryPrice) {
          return ChartGeometryValidation(false, 0.0, "Invalid $cleanAction geometry: Stop-Loss must be below Entry.")
        }
        if (takeProfit <= entryPrice) {
          return ChartGeometryValidation(false, 0.0, "Invalid $cleanAction geometry: Take-Profit must be above Entry.")
        }
        val risk = entryPrice - stopLoss
        val reward = takeProfit - entryPrice
        val rr = reward / risk
        if (rr < minRiskRewardRatio) {
          ChartGeometryValidation(false, rr, "R:R ${"%.2f".format(rr)} below minimum ${"%.2f".format(minRiskRewardRatio)}.")
        } else {
          ChartGeometryValidation(true, rr, "Verified $cleanAction geometry (R:R ${"%.2f".format(rr)}).")
        }
      }
      "SELL", "SHORT" -> {
        if (stopLoss <= entryPrice) {
          return ChartGeometryValidation(false, 0.0, "Invalid $cleanAction geometry: Stop-Loss must be above Entry.")
        }
        if (takeProfit >= entryPrice) {
          return ChartGeometryValidation(false, 0.0, "Invalid $cleanAction geometry: Take-Profit must be below Entry.")
        }
        val risk = stopLoss - entryPrice
        val reward = entryPrice - takeProfit
        val rr = reward / risk
        if (rr < minRiskRewardRatio) {
          ChartGeometryValidation(false, rr, "R:R ${"%.2f".format(rr)} below minimum ${"%.2f".format(minRiskRewardRatio)}.")
        } else {
          ChartGeometryValidation(true, rr, "Verified $cleanAction geometry (R:R ${"%.2f".format(rr)}).")
        }
      }
      else -> ChartGeometryValidation(false, 0.0, "Unsupported action $cleanAction.")
    }
  }

  fun evaluate(input: RiskEvaluationInput): RiskEvaluationOutput {
    if (input.engineStatus == "EMERGENCY_HALT") {
      return reject("Emergency stop is active; new USD-M Futures orders are blocked.")
    }
    if (input.engineStatus != "RUNNING") {
      return reject("Engine is stopped; tap START AI to enable USD-M Futures execution.")
    }
    if (input.tradingMode == "LIVE" && !input.liveModeUnlocked) {
      return reject("Live Autonomous mode is locked until explicitly unlocked.")
    }
    val action = input.action.trim().uppercase()
    if (action == "NO_TRADE" || action == "HOLD") {
      return RiskEvaluationOutput(false, "AI selected $action; margin preserved.", 0.0, 0.0, 0.0)
    }

    val leverage = if (input.noLeverageMode) 1 else input.futuresLeverage.coerceIn(1, 20)
    val levTag = if (input.noLeverageMode) "1x (No Leverage Mode)" else "${leverage}x"
    val minNotional = input.minNotionalUsdt.coerceAtLeast(1.0)

    if (input.allocatedCapitalUsdt <= 0.0) {
      return reject(
        "INSUFFICIENT BALANCE — TRADE SKIPPED (Available/allocated Futures capital is $${"%.2f".format(max(0.0, input.allocatedCapitalUsdt))} USDT)."
      )
    }

    val maxDailyLossUsdt = input.allocatedCapitalUsdt * (input.maxDailyLossPct / 100.0)
    if (input.allocatedCapitalUsdt > 0.0 && input.dailyPnlUsdt <= -maxDailyLossUsdt) {
      return reject("Daily loss limit reached (${"%.2f".format(input.dailyPnlUsdt)} USDT).")
    }

    val isLongEntry = action == "BUY" || action == "LONG"
    val isShortEntry = action == "SELL" || action == "SHORT"

    if (isLongEntry || isShortEntry) {
      if (input.confidence < input.minConfidence) {
        return reject("Confidence ${(input.confidence * 100).toInt()}% below minimum ${(input.minConfidence * 100).toInt()}%.")
      }
      if (input.openPositionsCount >= input.maxOpenPositions) {
        return reject("Maximum open Futures positions (${input.maxOpenPositions}) reached.")
      }
      if (input.openSymbols.contains(input.symbol)) {
        return reject("Duplicate position guard: ${input.symbol} already has an open Futures leg.")
      }
      if (!input.entryPrice.isFinite() || !input.stopLoss.isFinite() || !input.takeProfit.isFinite() ||
        input.entryPrice <= 0.0 || input.stopLoss <= 0.0 || input.takeProfit <= 0.0
      ) {
        return reject("Invalid price levels (entry, SL, and TP must be finite positive numbers).")
      }

      val risk: Double
      val reward: Double
      if (isLongEntry) {
        if (input.stopLoss >= input.entryPrice) {
          return reject("Stop-loss must be strictly below entry price for Futures LONG.")
        }
        if (input.takeProfit <= input.entryPrice) {
          return reject("Take-profit must be strictly above entry price for Futures LONG.")
        }
        risk = input.entryPrice - input.stopLoss
        reward = input.takeProfit - input.entryPrice
      } else {
        if (input.stopLoss <= input.entryPrice) {
          return reject("Stop-loss must be strictly above entry price for Futures SHORT.")
        }
        if (input.takeProfit >= input.entryPrice) {
          return reject("Take-profit must be strictly below entry price for Futures SHORT.")
        }
        risk = input.stopLoss - input.entryPrice
        reward = input.entryPrice - input.takeProfit
      }

      val stopDistPct = risk / input.entryPrice
      if (stopDistPct < 0.003) {
        return reject("Stop-loss distance (${"%.2f".format(stopDistPct * 100)}%) too tight (<0.30% noise floor).")
      }
      if (stopDistPct > 0.15) {
        return reject("Stop-loss distance (${"%.2f".format(stopDistPct * 100)}%) exceeds 15.0% safety ceiling.")
      }

      val maxSafeSlPct = if (leverage > 1) min(0.15, 0.80 / leverage.toDouble()) else 0.15
      if (leverage > 1 && stopDistPct >= maxSafeSlPct) {
        return reject(
          "Stop-loss (${"%.2f".format(stopDistPct * 100)}%) too wide for ${leverage}x leverage — hits before liquidation safety buffer (${"%.2f".format(maxSafeSlPct * 100)}%)."
        )
      }

      val rr = reward / risk
      if (rr < input.minRiskRewardRatio) {
        return reject("Risk/Reward ${"%.2f".format(rr)} below minimum ${"%.2f".format(input.minRiskRewardRatio)}.")
      }

      val maxRiskUsdt = input.allocatedCapitalUsdt * (input.maxRiskPerTradePct / 100.0)
      val riskSizedNotional = maxRiskUsdt / max(stopDistPct, 0.003)
      val expRatio = max(0.05, input.maxExposurePct / 100.0)
      val maxExposureUsdt = input.allocatedCapitalUsdt * leverage * expRatio
      val remainingMargin = max(0.0, input.allocatedCapitalUsdt - input.usedCapitalUsdt)
      val remainingAllocNotional = remainingMargin / (1.0 / leverage + MinimumOrderEligibilityChecker.ROUND_TRIP_TAKER_FEE_RATE)
      val remainingExp = max(0.0, maxExposureUsdt - input.usedCapitalUsdt * leverage)
      val maxSafeNotional = min(riskSizedNotional, min(remainingAllocNotional, remainingExp))

      val rawMinQty = max(input.minQty, minNotional / input.entryPrice)
      val stepAlignedMinQty = if (input.stepSize > 0.0) ceilToStep(rawMinQty, input.stepSize) else rawMinQty
      val effectiveMinNotionalUsdt = max(minNotional, stepAlignedMinQty * input.entryPrice)

      // Small-balance min-order policy (mirrors MinimumOrderEligibilityChecker):
      // raise sizing to exactly the exchange minimum only when worst-case SL
      // loss + round-trip fees fit the explicit 5%-of-balance cap, the minimum
      // order is genuinely small, and margin/exposure gates still pass.
      val minOrderLossUsdt = effectiveMinNotionalUsdt *
        (stopDistPct + MinimumOrderEligibilityChecker.ROUND_TRIP_TAKER_FEE_RATE)
      val minOrderMarginFeesUsdt = effectiveMinNotionalUsdt *
        (1.0 / leverage + MinimumOrderEligibilityChecker.ROUND_TRIP_TAKER_FEE_RATE)
      val smallAccountMinOrderAllowed =
        maxSafeNotional + 1e-6 < effectiveMinNotionalUsdt &&
          effectiveMinNotionalUsdt <= MinimumOrderEligibilityChecker.SMALL_ACCOUNT_MIN_ORDER_MAX_NOTIONAL_USDT &&
          minOrderLossUsdt <= input.allocatedCapitalUsdt *
            (MinimumOrderEligibilityChecker.SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT / 100.0) + 1e-9 &&
          remainingMargin + 1e-6 >= minOrderMarginFeesUsdt &&
          effectiveMinNotionalUsdt <= remainingExp + 1e-6

      if (maxSafeNotional + 1e-6 < effectiveMinNotionalUsdt && !smallAccountMinOrderAllowed) {
        val minMarginFees = effectiveMinNotionalUsdt * (1.0 / leverage + MinimumOrderEligibilityChecker.ROUND_TRIP_TAKER_FEE_RATE)
        val minCapExp = (effectiveMinNotionalUsdt / leverage + input.usedCapitalUsdt) / expRatio
        val minCapRisk = (effectiveMinNotionalUsdt * stopDistPct) / max(0.001, input.maxRiskPerTradePct / 100.0)
        val minSource = if (stepAlignedMinQty * input.entryPrice > minNotional + 1e-6 && input.minQty > 0.0) {
          " (minQty ${input.minQty})"
        } else {
          ""
        }
        return reject(
          "INSUFFICIENT BALANCE — TRADE SKIPPED (Max safe notional $${"%.2f".format(maxSafeNotional)} < min $${"%.2f".format(effectiveMinNotionalUsdt)}$minSource @ $levTag; ${leverage}x leverage preserved; Margin+Fee $${"%.2f".format(minMarginFees)}, Exp(${input.maxExposurePct.toInt()}%) $${"%.2f".format(minCapExp)}, Risk(${"%.1f".format(input.maxRiskPerTradePct)}%) $${"%.2f".format(minCapRisk)}; min-order SL+fees $${"%.2f".format(minOrderLossUsdt)} vs ${"%.2f".format(MinimumOrderEligibilityChecker.SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT)}% small-balance cap)"
        )
      }

      val requested = input.allocatedCapitalUsdt * leverage * min(max(input.positionFraction, 0.05), 0.85)
      // Resolve conservative AI positionFraction cleanly up to effectiveMinNotionalUsdt when safe risk/exposure bounds already support it.
      var finalNotional = if (smallAccountMinOrderAllowed) {
        effectiveMinNotionalUsdt
      } else {
        max(effectiveMinNotionalUsdt, min(maxSafeNotional, requested))
      }
      var qty = finalNotional / input.entryPrice
      if (input.stepSize > 0.0) {
        qty = max(stepAlignedMinQty, floorToStep(qty, input.stepSize))
        finalNotional = qty * input.entryPrice
      }

      val requiredMarginAndFees = finalNotional * (1.0 / leverage.toDouble() + MinimumOrderEligibilityChecker.ROUND_TRIP_TAKER_FEE_RATE)
      if (remainingMargin + 1e-6 < requiredMarginAndFees * 0.995) {
        return reject(
          "INSUFFICIENT BALANCE — TRADE SKIPPED (Need $${"%.2f".format(requiredMarginAndFees)} margin+fees at $levTag, available $${"%.2f".format(remainingMargin)} USDT; ${leverage}x leverage preserved)."
        )
      }

      if (input.minQty > 0.0 && qty + 1e-12 < input.minQty) {
        return reject(
          "INSUFFICIENT BALANCE — TRADE SKIPPED (Computed quantity ${"%.6f".format(qty)} is below Binance ${input.symbol} minQty ${input.minQty}; risk limits and $levTag leverage preserved)."
        )
      }

      return RiskEvaluationOutput(
        approved = true,
        reason = if (smallAccountMinOrderAllowed) {
          "Approved by deterministic USD-M Futures ($levTag) risk engine (small-balance min-order: " +
            "SL loss + fees $${"%.2f".format(minOrderLossUsdt)} = " +
            "${"%.2f".format(minOrderLossUsdt / input.allocatedCapitalUsdt * 100.0)}% of balance, within " +
            "${"%.2f".format(MinimumOrderEligibilityChecker.SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT)}% cap)."
        } else {
          "Approved by deterministic USD-M Futures ($levTag) risk engine."
        },
        notionalUsdt = finalNotional,
        quantity = qty,
        riskRewardRatio = rr
      )
    }

    return reject("Unsupported action $action")
  }

  private fun floorToStep(value: Double, step: Double): Double {
    if (!value.isFinite() || value <= 0.0) return 0.0
    if (!step.isFinite() || step <= 0.0) return value
    val units = floor((value + 1e-12) / step)
    return round((units * step) * 100_000_000.0) / 100_000_000.0
  }

  private fun ceilToStep(value: Double, step: Double): Double {
    if (!value.isFinite() || value <= 0.0) return 0.0
    if (!step.isFinite() || step <= 0.0) return value
    val units = ceil((value - 1e-12) / step)
    return round((units * step) * 100_000_000.0) / 100_000_000.0
  }

  private fun reject(reason: String) = RiskEvaluationOutput(false, reason, 0.0, 0.0, 0.0)
}
