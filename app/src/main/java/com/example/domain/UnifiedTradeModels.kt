package com.example.domain

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

enum class TradeOrigin {
  AI,
  MANUAL;

  companion object {
    fun parse(raw: String?): TradeOrigin =
      if (raw.equals("AI", ignoreCase = true)) AI else MANUAL
  }
}

enum class ProtectionStatus {
  VERIFIED,
  PENDING,
  PARTIAL,
  REJECTED,
  CANCELED,
  TRIGGERED,
  NONE,
  EMERGENCY_CLOSED;

  companion object {
    fun parse(raw: String?): ProtectionStatus {
      return values().firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: NONE
    }
  }
}

enum class ClosingReasonCode {
  STOP_LOSS,
  TAKE_PROFIT,
  MANUAL,
  AI_EXIT,
  EMERGENCY,
  LIQUIDATION;

  companion object {
    fun parse(raw: String?): ClosingReasonCode {
      return values().firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: MANUAL
    }

    fun classify(reasonText: String): ClosingReasonCode {
      val upper = reasonText.uppercase(Locale.US)
      return when {
        upper.contains("LIQUIDAT") -> LIQUIDATION
        upper.contains("EMERGENCY") -> EMERGENCY
        upper.contains("STOP_LOSS") || upper.contains("STOP-LOSS") || upper.contains("SL TRIGGER") -> STOP_LOSS
        upper.contains("TAKE_PROFIT") || upper.contains("TAKE-PROFIT") || upper.contains("TP TRIGGER") || upper.contains("TP TARGET") -> TAKE_PROFIT
        upper.contains("AI") -> AI_EXIT
        else -> MANUAL
      }
    }
  }
}

enum class StreamConnectionState {
  DISCONNECTED,
  CONNECTING,
  CONNECTED,
  RECONNECTING,
  ERROR
}

object UnifiedTradeMath {
  fun normalizeEnv(raw: String?): String = when (raw?.trim()?.uppercase(Locale.US)) {
    "MAINNET", "LIVE" -> "MAINNET"
    "PAPER" -> "PAPER"
    else -> "TESTNET"
  }

  fun normalizeMode(raw: String?): String = when (raw?.trim()?.uppercase(Locale.US)) {
    "LIVE", "MAINNET" -> "LIVE"
    "PAPER" -> "PAPER"
    else -> "TESTNET"
  }

  fun positionKey(env: String, symbol: String, positionSide: String): String {
    val normEnv = normalizeEnv(env)
    val sym = symbol.trim().uppercase(Locale.US)
    val side = if (positionSide.equals("SHORT", ignoreCase = true)) "SHORT" else "LONG"
    return "${normEnv}_${sym}_${side}"
  }

  fun computeRoePct(pnlUsdt: Double, initialMarginUsdt: Double): Double {
    val m = initialMarginUsdt.coerceAtLeast(0.0)
    if (m <= 1e-9) return 0.0
    return (pnlUsdt / m) * 100.0
  }

  fun computeRiskRewardRatio(
    entryPrice: Double,
    stopLoss: Double,
    takeProfit: Double,
    positionSide: String
  ): Double {
    if (entryPrice <= 0.0 || stopLoss <= 0.0 || takeProfit <= 0.0) return 0.0
    val isShort = positionSide.equals("SHORT", ignoreCase = true)
    val risk = if (isShort) stopLoss - entryPrice else entryPrice - stopLoss
    val reward = if (isShort) entryPrice - takeProfit else takeProfit - entryPrice
    if (risk <= 1e-9 || reward <= 0.0) return 0.0
    return reward / risk
  }

  fun computeStopLossDistancePct(entryPrice: Double, stopLoss: Double): Double {
    if (entryPrice <= 0.0 || stopLoss <= 0.0) return 0.0
    return (abs(entryPrice - stopLoss) / entryPrice) * 100.0
  }

  fun computeTakeProfitDistancePct(entryPrice: Double, takeProfit: Double): Double {
    if (entryPrice <= 0.0 || takeProfit <= 0.0) return 0.0
    return (abs(takeProfit - entryPrice) / entryPrice) * 100.0
  }

  fun estimateLossAtSlUsdt(entryPrice: Double, stopLoss: Double, quantity: Double, positionSide: String): Double {
    if (entryPrice <= 0.0 || stopLoss <= 0.0 || quantity <= 0.0) return 0.0
    val isShort = positionSide.equals("SHORT", ignoreCase = true)
    val delta = if (isShort) entryPrice - stopLoss else stopLoss - entryPrice
    val gross = delta * quantity
    val fees = (entryPrice + stopLoss) * quantity * 0.0004
    return gross - fees
  }

  fun estimateProfitAtTpUsdt(entryPrice: Double, takeProfit: Double, quantity: Double, positionSide: String): Double {
    if (entryPrice <= 0.0 || takeProfit <= 0.0 || quantity <= 0.0) return 0.0
    val isShort = positionSide.equals("SHORT", ignoreCase = true)
    val delta = if (isShort) entryPrice - takeProfit else takeProfit - entryPrice
    val gross = delta * quantity
    val fees = (entryPrice + takeProfit) * quantity * 0.0004
    return gross - fees
  }

  fun computeLiquidationDistancePct(markPrice: Double, liquidationPrice: Double): Double {
    if (markPrice <= 0.0 || liquidationPrice <= 0.0) return 100.0
    return (abs(markPrice - liquidationPrice) / markPrice) * 100.0
  }

  fun computeFillRatioPct(origQty: Double, executedQty: Double, fallbackQty: Double): Double {
    val denom = max(origQty, max(executedQty, fallbackQty))
    if (denom <= 1e-9) return 100.0
    val num = if (executedQty > 0.0) executedQty else fallbackQty
    return ((num / denom) * 100.0).coerceIn(0.0, 100.0)
  }

  fun formatNotificationBody(
    symbol: String,
    origin: TradeOrigin,
    positionSide: String,
    entryPrice: Double,
    quantity: Double,
    leverage: Int,
    stopLoss: Double,
    takeProfit: Double,
    currentPnlUsdt: Double,
    tradeStatus: String,
    extraNote: String = ""
  ): String {
    val pnlSign = if (currentPnlUsdt >= 0.0) "+" else ""
    val slText = if (stopLoss > 0.0) formatCryptoPrice(stopLoss) else "NONE"
    val tpText = if (takeProfit > 0.0) formatCryptoPrice(takeProfit) else "NONE"
    return buildString {
      appendLine("Pair: $symbol | Side: $positionSide ${leverage}x ($origin)")
      appendLine("Entry: ${formatCryptoPrice(entryPrice)} | Qty: ${"%.4f".format(Locale.US, quantity)}")
      appendLine("SL: $slText | TP: $tpText")
      append("PnL: $pnlSign${"%.2f".format(Locale.US, currentPnlUsdt)} USDT | Status: $tradeStatus")
      if (extraNote.isNotBlank()) {
        append("\n$extraNote")
      }
    }
  }
}

data class UnifiedTradeNotificationPayload(
  val eventId: String,
  val eventType: String,
  val category: String,
  val title: String,
  val body: String,
  val symbol: String,
  val environment: String,
  val positionKey: String,
  val origin: String,
  val positionSide: String,
  val entryPrice: Double,
  val quantity: Double,
  val leverage: Int,
  val stopLoss: Double,
  val takeProfit: Double,
  val currentPnlUsdt: Double,
  val tradeStatus: String,
  val urgent: Boolean,
  val createdAtMs: Long = System.currentTimeMillis()
)
