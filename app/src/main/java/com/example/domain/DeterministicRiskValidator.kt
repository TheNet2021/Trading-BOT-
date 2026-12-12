package com.example.domain

import kotlin.math.max
import kotlin.math.min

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
  val marketCategory: String = "SPOT",
  val futuresLeverage: Int = 1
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
      return reject("Emergency stop is active; new orders are blocked.")
    }
    if (input.engineStatus != "RUNNING") {
      return reject("Engine is stopped; tap START AI to enable execution.")
    }
    if (input.tradingMode == "LIVE" && !input.liveModeUnlocked) {
      return reject("Live Autonomous mode is locked until explicitly unlocked.")
    }
    val action = input.action.trim().uppercase()
    if (action == "NO_TRADE" || action == "HOLD") {
      return RiskEvaluationOutput(false, "AI selected $action; capital preserved.", 0.0, 0.0, 0.0)
    }

    val isFutures = input.marketCategory.equals("FUTURES", ignoreCase = true)
    val leverage = if (isFutures) input.futuresLeverage.coerceIn(1, 20) else 1
    val minNotional = if (isFutures) 5.0 else 10.0

    if (action == "SHORT" && !isFutures) {
      return reject("Spot-only rule: SHORT execution blocked on Binance Spot API (switch to FUTURES for SHORT).")
    }

    val maxDailyLossUsdt = input.allocatedCapitalUsdt * (input.maxDailyLossPct / 100.0)
    if (input.dailyPnlUsdt <= -maxDailyLossUsdt) {
      return reject("Daily loss limit reached (${"%.2f".format(input.dailyPnlUsdt)} USDT).")
    }

    val isLongEntry = action == "BUY" || action == "LONG"
    val isShortEntry = isFutures && (action == "SELL" || action == "SHORT")

    if (isLongEntry || isShortEntry) {
      if (input.confidence < input.minConfidence) {
        return reject("Confidence ${(input.confidence * 100).toInt()}% below minimum ${(input.minConfidence * 100).toInt()}%.")
      }
      if (input.openPositionsCount >= input.maxOpenPositions) {
        return reject("Maximum open positions (${input.maxOpenPositions}) reached.")
      }
      if (input.openSymbols.contains(input.symbol)) {
        return reject("Duplicate position guard: ${input.symbol} already open.")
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
          return reject("Stop-loss must be strictly below entry price for LONG/BUY.")
        }
        if (input.takeProfit <= input.entryPrice) {
          return reject("Take-profit must be strictly above entry price for LONG/BUY.")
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

      val rr = reward / risk
      if (rr < input.minRiskRewardRatio) {
        return reject("Risk/Reward ${"%.2f".format(rr)} below minimum ${"%.2f".format(input.minRiskRewardRatio)}.")
      }

      val maxRiskUsdt = input.allocatedCapitalUsdt * (input.maxRiskPerTradePct / 100.0)
      val riskSizedNotional = maxRiskUsdt / max(stopDistPct, 0.003)
      val maxExposureUsdt = input.allocatedCapitalUsdt * leverage * (input.maxExposurePct / 100.0)
      val remainingAlloc = max(0.0, input.allocatedCapitalUsdt - input.usedCapitalUsdt) * leverage
      val remainingExp = max(0.0, maxExposureUsdt - input.usedCapitalUsdt)
      val requested = input.allocatedCapitalUsdt * leverage * min(max(input.positionFraction, 0.02), 0.5)
      val cappedNotional = min(min(riskSizedNotional, requested), min(remainingAlloc, remainingExp))

      if (cappedNotional < minNotional) {
        return reject("Available allocation (${"%.2f".format(cappedNotional)} USDT) below ${minNotional.toInt()} USDT ${input.marketCategory} minimum.")
      }

      val qty = cappedNotional / input.entryPrice
      return RiskEvaluationOutput(
        approved = true,
        reason = "Approved by deterministic ${input.marketCategory} risk engine.",
        notionalUsdt = cappedNotional,
        quantity = qty,
        riskRewardRatio = rr
      )
    }

    if (action == "SELL") {
      if (!input.openSymbols.contains(input.symbol)) {
        return reject("Spot-only rule: cannot SELL ${input.symbol} without an open holding.")
      }
      return RiskEvaluationOutput(true, "Spot exit approved.", 0.0, 0.0, 1.0)
    }

    return reject("Unsupported action $action")
  }

  private fun reject(reason: String) = RiskEvaluationOutput(false, reason, 0.0, 0.0, 0.0)
}
