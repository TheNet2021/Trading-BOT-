package com.example.domain

import com.example.data.remote.EligibilityReportDto
import com.example.data.remote.SymbolEligibilityDto
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

data class SymbolEligibilityInput(
  val symbol: String,
  val lastPrice: Double,
  val minNotional: Double = 5.0,
  val minQty: Double = 0.0,
  val stepSize: Double = 0.001,
  val symbolMaxLeverage: Int = 20,
  val atrPct: Double = 1.0,
  val explicitStopDistancePct: Double? = null,
  val quantScore: Double = 0.0
)

data class EligibilityAccountConfig(
  val availableUsdt: Double,
  val usedMarginUsdt: Double = 0.0,
  val configuredLeverage: Int = 5,
  val noLeverageMode: Boolean = false,
  val maxRiskPerTradePct: Double = 1.5,
  val maxExposurePct: Double = 80.0,
  val openSymbols: List<String> = emptyList()
)

/**
 * Intelligent Minimum Order Eligibility Checker for Binance USD-M Futures.
 * Verifies whether actual available USDT supports each symbol's exchange MIN_NOTIONAL / minQty
 * while strictly honoring configured risk %, max exposure %, leverage (never escalated),
 * round-trip taker fees (0.10%), and liquidation buffer safety.
 */
object MinimumOrderEligibilityChecker {
  const val ROUND_TRIP_TAKER_FEE_RATE = 0.001 // 0.05% entry + 0.05% exit USD-M Futures taker fee

  /**
   * Small-balance min-order policy: when risk-based sizing at the configured
   * risk % falls below the exchange minimum notional, the order may be raised
   * to exactly that minimum ONLY if the worst-case stop-loss loss plus
   * round-trip fees stays within this explicit cap of the available balance,
   * and only for genuinely small minimum orders. Margin+fees, max-exposure
   * and liquidation-buffer gates are unchanged, and sizing above the minimum
   * still obeys the configured risk %.
   */
  const val SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT = 5.0
  const val SMALL_ACCOUNT_MIN_ORDER_MAX_NOTIONAL_USDT = 25.0

  private fun round2(n: Double): Double =
    if (!n.isFinite()) 0.0 else round(n * 100.0) / 100.0

  private fun ceil2(n: Double): Double =
    if (!n.isFinite() || n <= 0.0) 0.0 else ceil((n - 1e-9) * 100.0) / 100.0

  private fun round4(n: Double): Double =
    if (!n.isFinite()) 0.0 else round(n * 10_000.0) / 10_000.0

  private fun ceilToStep(value: Double, step: Double): Double {
    if (!value.isFinite() || value <= 0.0) return 0.0
    if (!step.isFinite() || step <= 0.0) return value
    val units = ceil((value - 1e-12) / step)
    return round((units * step) * 100_000_000.0) / 100_000_000.0
  }

  private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)

  fun evaluateSymbol(
    sym: SymbolEligibilityInput,
    cfg: EligibilityAccountConfig
  ): SymbolEligibilityDto {
    val symbol = sym.symbol.trim().uppercase(Locale.US)
    val lastPrice = if (sym.lastPrice.isFinite()) sym.lastPrice else 0.0
    val exchangeMinNotional = max(1.0, if (sym.minNotional.isFinite()) sym.minNotional else 5.0)
    val minQty = max(0.0, if (sym.minQty.isFinite()) sym.minQty else 0.0)
    val stepSize = max(0.0, if (sym.stepSize.isFinite()) sym.stepSize else 0.001)
    val symbolMaxLev = sym.symbolMaxLeverage.coerceIn(1, 125)
    // Clamp DOWN only: never raise leverage above user's configured limit; lock strictly to 1x in No Leverage Mode
    val targetLev = if (cfg.noLeverageMode) 1 else cfg.configuredLeverage.coerceIn(1, 20)
    val effectiveLeverage = min(symbolMaxLev, targetLev)
    val maxRiskPct = cfg.maxRiskPerTradePct.coerceIn(0.1, 50.0)
    val maxExpPct = cfg.maxExposurePct.coerceIn(5.0, 100.0)
    val availableUsdt = max(0.0, if (cfg.availableUsdt.isFinite()) cfg.availableUsdt else 0.0)
    val usedMarginUsdt = max(0.0, if (cfg.usedMarginUsdt.isFinite()) cfg.usedMarginUsdt else 0.0)
    val quantScore = if (sym.quantScore.isFinite()) sym.quantScore else 0.0

    val maxSafeStopPct = if (effectiveLeverage > 1) min(0.15, 0.80 / effectiveLeverage) else 0.15
    val rawAtrStop = if (sym.atrPct > 0.0 && sym.atrPct.isFinite()) (sym.atrPct * 1.5) / 100.0 else 0.015
    val estimatedStopPct = if (sym.explicitStopDistancePct != null && sym.explicitStopDistancePct > 0.0 && sym.explicitStopDistancePct.isFinite()) {
      sym.explicitStopDistancePct
    } else {
      rawAtrStop.coerceIn(0.005, 0.12)
    }

    if (lastPrice <= 0.0) {
      val minMargin = ceil2(exchangeMinNotional / effectiveLeverage)
      val estFee = ceil2(exchangeMinNotional * ROUND_TRIP_TAKER_FEE_RATE)
      return SymbolEligibilityDto(
        symbol = symbol,
        eligible = false,
        lastPrice = 0.0,
        quantScore = quantScore,
        exchangeMinNotionalUsdt = round2(exchangeMinNotional),
        effectiveMinNotionalUsdt = round2(exchangeMinNotional),
        minQty = minQty,
        effectiveLeverage = effectiveLeverage,
        estimatedStopPct = round4(estimatedStopPct),
        maxSafeStopPct = round4(maxSafeStopPct),
        liquidationSafe = false,
        minMarginUsdt = minMargin,
        estimatedFeesUsdt = estFee,
        minMarginPlusFeesUsdt = ceil2(exchangeMinNotional / effectiveLeverage + exchangeMinNotional * ROUND_TRIP_TAKER_FEE_RATE),
        minCapitalForRiskUsdt = 0.0,
        minCapitalForExposureUsdt = 0.0,
        minRequiredCapitalUsdt = ceil2(exchangeMinNotional / effectiveLeverage + exchangeMinNotional * ROUND_TRIP_TAKER_FEE_RATE),
        maxAffordableNotionalUsdt = 0.0,
        capitalShortfallUsdt = minMargin,
        affordableMinLeverage = null,
        rejectionCode = "INVALID_MARKET_DATA",
        rejectionReason = "$symbol skipped: live Futures price unavailable from exchange."
      )
    }

    val requiredQtyByNotional = exchangeMinNotional / lastPrice
    val minRequiredQty = ceilToStep(max(minQty, requiredQtyByNotional), stepSize)
    val effectiveMinNotionalUsdt = max(exchangeMinNotional, minRequiredQty * lastPrice)

    val minMarginUsdt = effectiveMinNotionalUsdt / effectiveLeverage
    val estimatedFeesUsdt = effectiveMinNotionalUsdt * ROUND_TRIP_TAKER_FEE_RATE
    val minMarginPlusFeesUsdt = minMarginUsdt + estimatedFeesUsdt

    val expRatio = max(0.05, maxExpPct / 100.0)
    val minOrderLossUsdt = effectiveMinNotionalUsdt * (estimatedStopPct + ROUND_TRIP_TAKER_FEE_RATE)
    val standardMinCapitalForRiskUsdt = (effectiveMinNotionalUsdt * estimatedStopPct) / (maxRiskPct / 100.0)
    val smallAccountMinCapitalForRiskUsdt =
      if (effectiveMinNotionalUsdt <= SMALL_ACCOUNT_MIN_ORDER_MAX_NOTIONAL_USDT) {
        minOrderLossUsdt / (SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT / 100.0)
      } else {
        Double.POSITIVE_INFINITY
      }
    val minCapitalForRiskUsdt = min(standardMinCapitalForRiskUsdt, smallAccountMinCapitalForRiskUsdt)
    val usesSmallAccountCap = smallAccountMinCapitalForRiskUsdt < standardMinCapitalForRiskUsdt
    val actualMinOrderRiskPct =
      if (availableUsdt > 0.0) (minOrderLossUsdt / availableUsdt) * 100.0 else 0.0
    val minCapitalForExposureUsdt = (effectiveMinNotionalUsdt / effectiveLeverage + usedMarginUsdt) / expRatio
    val minRequiredCapitalUsdt = ceil2(
      max(minMarginPlusFeesUsdt + usedMarginUsdt, max(minCapitalForRiskUsdt, minCapitalForExposureUsdt))
    )

    val remainingWallet = max(0.0, availableUsdt - usedMarginUsdt)
    val capByMarginAndFees = remainingWallet / (1.0 / effectiveLeverage + ROUND_TRIP_TAKER_FEE_RATE)
    val standardCapByRisk = (availableUsdt * (maxRiskPct / 100.0)) / max(estimatedStopPct, 0.002)
    // Under the small-balance policy the minimum order itself is affordable
    // when its SL loss + fees fit the explicit cap, even if standard
    // risk sizing would size below the exchange minimum.
    val capByRisk = if (
      usesSmallAccountCap &&
      availableUsdt > 0.0 &&
      minOrderLossUsdt <= availableUsdt * (SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT / 100.0) + 1e-9
    ) {
      max(standardCapByRisk, effectiveMinNotionalUsdt)
    } else {
      standardCapByRisk
    }
    val capByExposure = max(0.0, availableUsdt * expRatio - usedMarginUsdt) * effectiveLeverage
    val maxAffordableNotionalUsdt = round2(max(0.0, min(capByMarginAndFees, min(capByRisk, capByExposure))))

    // Diagnostic-only minimum leverage where Margin+Fees & Exposure fit (never overrides user's configured leverage)
    var affordableMinLev: Int? = null
    val searchMaxLev = min(20, symbolMaxLev)
    for (lev in 1..searchMaxLev) {
      val reqMarginFeesAtLev = effectiveMinNotionalUsdt * (1.0 / lev + ROUND_TRIP_TAKER_FEE_RATE)
      val reqExpAtLev = (effectiveMinNotionalUsdt / lev + usedMarginUsdt) / expRatio
      if (remainingWallet + 1e-6 >= reqMarginFeesAtLev && availableUsdt + 1e-6 >= reqExpAtLev) {
        affordableMinLev = lev
        break
      }
    }

    val liquidationSafe = estimatedStopPct < maxSafeStopPct && estimatedStopPct >= 0.002
    val shortfall = ceil2(max(0.0, minRequiredCapitalUsdt - availableUsdt))
    val openUpper = cfg.openSymbols.map { it.trim().uppercase(Locale.US) }

    val levLabel = if (cfg.noLeverageMode) "1x (No Leverage)" else "${effectiveLeverage}x"
    val levHint = if (affordableMinLev != null && affordableMinLev > effectiveLeverage) {
      " (margin+exposure fits @ >=${affordableMinLev}x)"
    } else ""
    val riskLabel = if (usesSmallAccountCap) {
      "Risk(min-order cap ${fmt2(SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT)}%, actual ${fmt2(actualMinOrderRiskPct)}% = $${fmt2(minOrderLossUsdt)} SL+fees)"
    } else {
      "Risk(${String.format(Locale.US, "%.1f", maxRiskPct)}%)"
    }
    val breakdownSuffix =
      "Margin+Fee=$${fmt2(ceil2(minMarginPlusFeesUsdt))} | Exp(${maxExpPct.toInt()}%)=$${fmt2(ceil2(minCapitalForExposureUsdt))} | $riskLabel=$${fmt2(ceil2(minCapitalForRiskUsdt))} | ${effectiveLeverage}x leverage preserved$levHint"

    var rejectionCode = "ELIGIBLE"
    val smallAccountNote = if (
      usesSmallAccountCap && availableUsdt + 1e-6 < standardMinCapitalForRiskUsdt
    ) {
      " Small-balance min-order policy: SL loss + fees $${fmt2(minOrderLossUsdt)} (${fmt2(actualMinOrderRiskPct)}% of balance) within ${fmt2(SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT)}% cap."
    } else {
      ""
    }
    var rejectionReason =
      "Eligible: $${fmt2(availableUsdt)} >= min required $${fmt2(minRequiredCapitalUsdt)} USDT ($levLabel, min order $${fmt2(round2(effectiveMinNotionalUsdt))} | $breakdownSuffix).$smallAccountNote"

    if (symbol in openUpper) {
      rejectionCode = "ALREADY_OPEN"
      rejectionReason = "$symbol skipped: active position already open (duplicate position guard)."
    } else if (!liquidationSafe) {
      rejectionCode = "LIQUIDATION_SAFETY"
      rejectionReason =
        "$symbol skipped: est. stop ${fmt2(estimatedStopPct * 100.0)}% exceeds ${fmt2(maxSafeStopPct * 100.0)}% liquidation buffer at $levLabel leverage."
    } else if (availableUsdt <= 0.0) {
      rejectionCode = "ZERO_BALANCE"
      rejectionReason =
        "$symbol rejected: available balance is $0.00 USDT; requires min $${fmt2(minRequiredCapitalUsdt)} USDT ($breakdownSuffix)."
    } else if (remainingWallet + 1e-6 < minMarginPlusFeesUsdt) {
      rejectionCode = "MARGIN_AND_FEES"
      rejectionReason =
        "$symbol rejected: available $${fmt2(remainingWallet)} < $${fmt2(ceil2(minMarginPlusFeesUsdt))} margin+fees ($${fmt2(round2(effectiveMinNotionalUsdt))} min order @ $levLabel). Min required: $${fmt2(minRequiredCapitalUsdt)} ($breakdownSuffix)."
    } else if (availableUsdt + 1e-6 < minCapitalForExposureUsdt) {
      rejectionCode = "EXPOSURE_LIMIT"
      rejectionReason =
        "$symbol rejected: ${maxExpPct.toInt()}% max exposure caps notional at $${fmt2(capByExposure)} < $${fmt2(round2(effectiveMinNotionalUsdt))} exchange min. Min required: $${fmt2(minRequiredCapitalUsdt)} ($breakdownSuffix)."
    } else if (availableUsdt + 1e-6 < minCapitalForRiskUsdt) {
      rejectionCode = "RISK_LIMIT"
      rejectionReason =
        "$symbol rejected: min-order SL loss + fees $${fmt2(minOrderLossUsdt)} (${fmt2(actualMinOrderRiskPct)}% of balance) exceeds the ${fmt2(SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT)}% small-balance cap and ${fmt2(maxRiskPct)}% configured risk with ${fmt2(estimatedStopPct * 100.0)}% stop caps notional at $${fmt2(standardCapByRisk)} < $${fmt2(round2(effectiveMinNotionalUsdt))} exchange min. Min required: $${fmt2(minRequiredCapitalUsdt)} ($breakdownSuffix)."
    }

    return SymbolEligibilityDto(
      symbol = symbol,
      eligible = rejectionCode == "ELIGIBLE",
      lastPrice = lastPrice,
      quantScore = quantScore,
      exchangeMinNotionalUsdt = round2(exchangeMinNotional),
      effectiveMinNotionalUsdt = round2(effectiveMinNotionalUsdt),
      minQty = minQty,
      effectiveLeverage = effectiveLeverage,
      estimatedStopPct = round4(estimatedStopPct),
      maxSafeStopPct = round4(maxSafeStopPct),
      liquidationSafe = liquidationSafe,
      minMarginUsdt = round2(minMarginUsdt),
      estimatedFeesUsdt = round2(estimatedFeesUsdt),
      minMarginPlusFeesUsdt = ceil2(minMarginPlusFeesUsdt),
      minCapitalForRiskUsdt = ceil2(minCapitalForRiskUsdt),
      minCapitalForExposureUsdt = ceil2(minCapitalForExposureUsdt),
      minRequiredCapitalUsdt = minRequiredCapitalUsdt,
      maxAffordableNotionalUsdt = maxAffordableNotionalUsdt,
      capitalShortfallUsdt = shortfall,
      affordableMinLeverage = affordableMinLev,
      rejectionCode = rejectionCode,
      rejectionReason = rejectionReason
    )
  }

  fun evaluateBatch(
    candidates: List<SymbolEligibilityInput>,
    cfg: EligibilityAccountConfig,
    nowMs: Long = System.currentTimeMillis()
  ): EligibilityReportDto {
    // Cheapest-to-enter markets first so small balances surface affordable
    // candidates before expensive ones.
    val results = candidates.map { evaluateSymbol(it, cfg) }
      .sortedWith(compareByDescending<SymbolEligibilityDto> { it.eligible }.thenBy { it.minRequiredCapitalUsdt })
    val eligible = results.filter { it.eligible }
    val rejected = results.filter { !it.eligible }

    val sortedByCost = results.filter { it.minRequiredCapitalUsdt > 0.0 }.sortedBy { it.minRequiredCapitalUsdt }
    val cheapestOverall = sortedByCost.firstOrNull()
    val cheapestEligible = eligible.minByOrNull { it.minRequiredCapitalUsdt }

    val effReportLev = if (cfg.noLeverageMode) 1 else cfg.configuredLeverage.coerceIn(1, 20)
    val summaryLevLabel = if (cfg.noLeverageMode) "1x (No Leverage)" else "${effReportLev}x"
    val summaryReason = when {
      results.isEmpty() ->
        "No candidate markets provided for Minimum Order Eligibility Check."
      eligible.isEmpty() -> {
        val cheapestDesc = if (cheapestOverall != null) {
          "Lowest requirement is ${cheapestOverall.symbol} ($${fmt2(cheapestOverall.minRequiredCapitalUsdt)} USDT for $${fmt2(cheapestOverall.effectiveMinNotionalUsdt)} min notional at $summaryLevLabel / ${cfg.maxRiskPerTradePct}% risk, ${fmt2(SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT)}% small-balance min-order cap)."
        } else {
          "No market met exchange minimum notional and risk limits."
        }
        "INSUFFICIENT BALANCE — TRADE SKIPPED: 0/${results.size} markets eligible with $${fmt2(cfg.availableUsdt)} USDT. $cheapestDesc"
      }
      else -> {
        val minReqNote = cheapestEligible?.let {
          ", min req from $${fmt2(it.minRequiredCapitalUsdt)} USDT on ${it.symbol}"
        }.orEmpty()
        "${eligible.size}/${results.size} markets eligible at $summaryLevLabel • ${cfg.maxRiskPerTradePct}% risk (${fmt2(SMALL_ACCOUNT_MIN_ORDER_RISK_CAP_PCT)}% small-balance min-order cap; Avail $${fmt2(cfg.availableUsdt)} USDT$minReqNote)."
      }
    }

    return EligibilityReportDto(
      checkedAtMs = nowMs,
      availableUsdt = round2(cfg.availableUsdt),
      usedMarginUsdt = round2(cfg.usedMarginUsdt),
      configuredLeverage = effReportLev,
      noLeverageMode = cfg.noLeverageMode,
      maxRiskPerTradePct = cfg.maxRiskPerTradePct,
      maxExposurePct = cfg.maxExposurePct,
      totalChecked = results.size,
      eligibleCount = eligible.size,
      rejectedCount = rejected.size,
      lowestMinRequiredCapitalUsdt = cheapestOverall?.minRequiredCapitalUsdt ?: 0.0,
      cheapestEligibleSymbol = cheapestEligible?.symbol,
      cheapestOverallSymbol = cheapestOverall?.symbol,
      summaryReason = summaryReason,
      results = results
    )
  }
}
