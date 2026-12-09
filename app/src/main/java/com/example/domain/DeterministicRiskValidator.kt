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
  val liveModeUnlocked: Boolean
)

data class RiskEvaluationOutput(
  val approved: Boolean,
  val reason: String,
  val notionalUsdt: Double,
  val quantity: Double,
  val riskRewardRatio: Double
)

object DeterministicRiskValidator {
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
    if (input.action == "NO_TRADE" || input.action == "HOLD") {
      return RiskEvaluationOutput(false, "AI selected ${input.action}; capital preserved.", 0.0, 0.0, 0.0)
    }

    val maxDailyLossUsdt = input.allocatedCapitalUsdt * (input.maxDailyLossPct / 100.0)
    if (input.dailyPnlUsdt <= -maxDailyLossUsdt) {
      return reject("Daily loss limit reached (${"%.2f".format(input.dailyPnlUsdt)} USDT).")
    }

    if (input.action == "BUY") {
      if (input.openPositionsCount >= input.maxOpenPositions) {
        return reject("Maximum open positions (${input.maxOpenPositions}) reached.")
      }
      if (input.openSymbols.contains(input.symbol)) {
        return reject("Duplicate position guard: ${input.symbol} already open.")
      }
      if (input.entryPrice <= 0.0 || input.stopLoss <= 0.0 || input.takeProfit <= 0.0) {
        return reject("Invalid price levels (entry, SL, and TP must be positive).")
      }
      if (input.stopLoss >= input.entryPrice) {
        return reject("Stop-loss must be strictly below entry price for Spot BUY.")
      }
      if (input.takeProfit <= input.entryPrice) {
        return reject("Take-profit must be strictly above entry price for Spot BUY.")
      }

      val risk = input.entryPrice - input.stopLoss
      val reward = input.takeProfit - input.entryPrice
      val rr = reward / risk
      if (rr < input.minRiskRewardRatio) {
        return reject("Risk/Reward ${"%.2f".format(rr)} below minimum ${"%.2f".format(input.minRiskRewardRatio)}.")
      }

      val maxRiskUsdt = input.allocatedCapitalUsdt * (input.maxRiskPerTradePct / 100.0)
      val stopDistPct = risk / input.entryPrice
      val riskSizedNotional = maxRiskUsdt / max(stopDistPct, 0.002)
      val maxExposureUsdt = input.allocatedCapitalUsdt * (input.maxExposurePct / 100.0)
      val remainingAlloc = max(0.0, input.allocatedCapitalUsdt - input.usedCapitalUsdt)
      val remainingExp = max(0.0, maxExposureUsdt - input.usedCapitalUsdt)
      val requested = input.allocatedCapitalUsdt * min(max(input.positionFraction, 0.02), 0.5)
      val cappedNotional = min(min(riskSizedNotional, requested), min(remainingAlloc, remainingExp))

      if (cappedNotional < 10.0) {
        return reject("Available allocation (${"%.2f".format(cappedNotional)} USDT) below 10 USDT Spot minimum.")
      }

      val qty = cappedNotional / input.entryPrice
      return RiskEvaluationOutput(
        approved = true,
        reason = "Approved by deterministic risk engine.",
        notionalUsdt = cappedNotional,
        quantity = qty,
        riskRewardRatio = rr
      )
    }

    if (input.action == "SELL") {
      if (!input.openSymbols.contains(input.symbol)) {
        return reject("Spot-only rule: cannot SELL ${input.symbol} without an open holding.")
      }
      return RiskEvaluationOutput(true, "Spot exit approved.", 0.0, 0.0, 1.0)
    }

    return reject("Unsupported action ${input.action}")
  }

  private fun reject(reason: String) = RiskEvaluationOutput(false, reason, 0.0, 0.0, 0.0)
}
