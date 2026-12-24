package com.example.modules.quicktrading

import com.example.data.repository.QuickMarketOption
import kotlin.math.ceil

/** Why a coin can or cannot be traded with the current Quick settings. */
enum class QuickEligibilityKind {
  ELIGIBLE,
  NEEDS_AMOUNT,
  NEEDS_BALANCE,
  EXCEEDS_MAX_TRADE,
  UNKNOWN
}

data class QuickEligibility(
  val kind: QuickEligibilityKind,
  /** Effective (possibly bumped) order notional when eligible. */
  val effectiveNotionalUsdt: Double,
  /** Step-aligned minimum notional for this symbol. */
  val minNotionalUsdt: Double,
  /** Amount/balance the user would need, for NEEDS_* badges. */
  val requiredUsdt: Double = 0.0
) {
  val isEligible: Boolean get() = kind == QuickEligibilityKind.ELIGIBLE
}

/**
 * Pure Quick Trading catalogue logic: eligibility, search and ordering.
 *
 * Eligibility mirrors the real execution rules, not a generic percentage:
 *  - backend `resolveQuickEffectiveNotionalUsdt`: a configured amount below
 *    the symbol's step-aligned minimum is raised to that minimum only when
 *    the minimum is ≤ $10; above that the order is rejected;
 *  - direct/device path: same bump, then margin + ~0.1% round-trip fees must
 *    fit the available balance, and the effective notional must fit the
 *    configured max-trade limit.
 */
object QuickMarketCatalog {

  /** Mirrors backend SMALL_ACCOUNT_QUICK_BUMP_MAX_NOTIONAL_USDT. */
  const val SMALL_ACCOUNT_BUMP_MAX_NOTIONAL_USDT = 10.0

  /**
   * Step-aligned minimum notional: the smallest order Binance accepts for
   * this symbol at [price], honouring minQty and stepSize. Falls back to the
   * typical $5 when filters/price are unknown.
   */
  fun effectiveMinNotionalUsdt(option: QuickMarketOption): Double {
    val price = option.lastPrice
    val minNotional = if (option.minNotional > 0.0) option.minNotional
    else QuickTradingEngine.TYPICAL_MIN_NOTIONAL_USDT
    if (price <= 0.0 || !price.isFinite()) return minNotional
    val rawMinQty = maxOf(option.minQty, minNotional / price)
    val alignedQty = if (option.stepSize > 0.0) {
      ceil((rawMinQty - 1e-12) / option.stepSize) * option.stepSize
    } else {
      rawMinQty
    }
    return maxOf(minNotional, alignedQty * price)
  }

  fun eligibility(
    option: QuickMarketOption,
    amountUsdt: Double,
    maxTradeAmountUsdt: Double,
    leverage: Int,
    availableUsdt: Double,
    accountConnected: Boolean
  ): QuickEligibility {
    val minNotional = effectiveMinNotionalUsdt(option)
    if (option.lastPrice <= 0.0 || !option.lastPrice.isFinite()) {
      return QuickEligibility(QuickEligibilityKind.UNKNOWN, 0.0, minNotional)
    }
    if (amountUsdt < QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT || !amountUsdt.isFinite()) {
      return QuickEligibility(
        QuickEligibilityKind.NEEDS_AMOUNT,
        effectiveNotionalUsdt = minNotional,
        minNotionalUsdt = minNotional,
        requiredUsdt = QuickTradingEngine.MIN_CONFIGURABLE_AMOUNT_USDT
      )
    }
    if (amountUsdt < minNotional && minNotional > SMALL_ACCOUNT_BUMP_MAX_NOTIONAL_USDT) {
      return QuickEligibility(
        QuickEligibilityKind.NEEDS_AMOUNT,
        effectiveNotionalUsdt = minNotional,
        minNotionalUsdt = minNotional,
        requiredUsdt = minNotional
      )
    }
    val effective = maxOf(amountUsdt, minNotional)
    if (effective > maxTradeAmountUsdt) {
      return QuickEligibility(
        QuickEligibilityKind.EXCEEDS_MAX_TRADE,
        effectiveNotionalUsdt = effective,
        minNotionalUsdt = minNotional,
        requiredUsdt = effective
      )
    }
    val marginAndFees = effective / leverage.coerceAtLeast(1) + effective * 0.001
    if (accountConnected && marginAndFees > availableUsdt) {
      return QuickEligibility(
        QuickEligibilityKind.NEEDS_BALANCE,
        effectiveNotionalUsdt = effective,
        minNotionalUsdt = minNotional,
        requiredUsdt = marginAndFees
      )
    }
    return QuickEligibility(QuickEligibilityKind.ELIGIBLE, effective, minNotional)
  }

  /** Case-insensitive symbol/base search ("btc", "BTCUSDT", "eth/usdt"). */
  fun filterByQuery(options: List<QuickMarketOption>, query: String): List<QuickMarketOption> {
    val q = query.trim().uppercase().replace("/", "").replace(" ", "")
    if (q.isBlank()) return options
    return options.filter { it.symbol.contains(q) }
  }

  /**
   * Eligible coins first, then cheapest minimum first, then most liquid.
   * [eligibilityOf] is injected so callers can compute it off the main thread.
   */
  fun sortForPicker(
    options: List<QuickMarketOption>,
    eligibilityOf: (QuickMarketOption) -> QuickEligibility
  ): List<Pair<QuickMarketOption, QuickEligibility>> =
    options
      .map { it to eligibilityOf(it) }
      .sortedWith(
        compareByDescending<Pair<QuickMarketOption, QuickEligibility>> { it.second.isEligible }
          .thenBy { it.second.minNotionalUsdt }
          .thenByDescending { it.first.quoteVolume }
          .thenBy { it.first.symbol }
      )
}
