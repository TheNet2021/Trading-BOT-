package com.example.modules.quicktrading

import com.example.domain.AppStrings
import com.example.modules.common.ModuleClosedTradeDto
import com.example.modules.common.ModuleRealizedStatsDto
import com.example.modules.common.RealModulesDirectMath

/**
 * Human presentation of Quick history: environment separation, evidence-run
 * eligibility and translated entry/exit summaries. Raw engine factors stay in
 * [ModuleClosedTradeDto.aiEntryReason] for calibration; the UI shows only the
 * summary built here.
 */
object QuickHistoryPresentation {
  const val EVIDENCE_TARGET = 50

  enum class Env { MAINNET, TESTNET, UNKNOWN }

  fun environmentOf(trade: ModuleClosedTradeDto): Env {
    val raw = trade.environment.trim().uppercase()
    if (raw.contains("TESTNET") || raw.contains("DEMO")) return Env.TESTNET
    if (raw.contains("MAINNET") || raw == "LIVE") return Env.MAINNET
    val parsed = Regex("""env=([A-Za-z]+)""").find(trade.aiEntryReason)?.groupValues?.get(1)?.uppercase()
    return when (parsed) {
      "TESTNET" -> Env.TESTNET
      "MAINNET" -> Env.MAINNET
      else -> Env.UNKNOWN
    }
  }

  /** Stats for one environment only; unknown-environment trades enter neither. */
  fun statsFor(history: List<ModuleClosedTradeDto>, env: Env): ModuleRealizedStatsDto =
    runCatching {
      RealModulesDirectMath.computeStats(
        history.filter { environmentOf(it) == env }.map { sanitize(it) }
      )
    }.getOrElse { ModuleRealizedStatsDto() }

  /** Legacy/corrupt rows (NaN, Infinity, duplicate ids) must never crash History. */
  fun sanitize(t: ModuleClosedTradeDto): ModuleClosedTradeDto {
    fun d(v: Double) = if (v.isFinite()) v else 0.0
    return t.copy(
      entryPrice = d(t.entryPrice), exitPrice = d(t.exitPrice),
      investedAmountUsdt = d(t.investedAmountUsdt), notionalUsdt = d(t.notionalUsdt),
      quantity = d(t.quantity), grossPnlUsdt = d(t.grossPnlUsdt),
      tradingFeesUsdt = d(t.tradingFeesUsdt), netRealizedPnlUsdt = d(t.netRealizedPnlUsdt),
      pnlPct = d(t.pnlPct), durationMs = t.durationMs.coerceAtLeast(0L)
    )
  }

  /** Unique LazyColumn key even when legacy rows share/blank ids. */
  fun listKey(index: Int, trade: ModuleClosedTradeDto): String =
    "${index}_${trade.id}_${trade.openOrderId}_${trade.closedAtMs}"

  fun unknownCount(history: List<ModuleClosedTradeDto>): Int =
    history.count { environmentOf(it) == Env.UNKNOWN }

  private fun flag(reason: String, key: String): String? =
    Regex("""$key=([^\s]+)""").find(reason)?.groupValues?.get(1)

  fun isAuto(trade: ModuleClosedTradeDto): Boolean =
    trade.aiEntryReason.trimStart().startsWith("AI_AUTO", ignoreCase = true)

  fun isAgainstEngine(trade: ModuleClosedTradeDto): Boolean =
    flag(trade.aiEntryReason, "againstEngine")?.equals("true", true) == true

  fun isTradable(trade: ModuleClosedTradeDto): Boolean =
    flag(trade.aiEntryReason, "tradable")?.equals("true", true) == true

  /**
   * Evidence-run eligibility: only Auto Testnet trades the engine itself
   * approved count toward the 50. Manual entries and entries against an
   * abstention are excluded so the sample measures the engine alone.
   */
  fun evidenceEligible(trade: ModuleClosedTradeDto): Boolean =
    environmentOf(trade) == Env.TESTNET && isAuto(trade) && isTradable(trade) && !isAgainstEngine(trade)

  fun evidenceCount(history: List<ModuleClosedTradeDto>): Int = history.count { evidenceEligible(it) }

  fun evidenceExclusionKey(trade: ModuleClosedTradeDto): String? = when {
    evidenceEligible(trade) -> null
    environmentOf(trade) != Env.TESTNET -> "ENV"
    !isAuto(trade) -> "MANUAL"
    isAgainstEngine(trade) || !isTradable(trade) -> "AGAINST"
    else -> "OTHER"
  }

  fun entrySummary(strings: AppStrings, trade: ModuleClosedTradeDto): String =
    runCatching { entrySummaryUnsafe(strings, trade) }
      .getOrElse { if (isAuto(trade)) strings.quickEntryAutoLabel else strings.quickEntryManualLabel }

  private fun entrySummaryUnsafe(strings: AppStrings, trade: ModuleClosedTradeDto): String {
    val reason = trade.aiEntryReason
    val parts = mutableListOf<String>()
    parts += if (isAuto(trade)) strings.quickEntryAutoLabel else strings.quickEntryManualLabel
    parts += if (isAgainstEngine(trade)) strings.quickEntryAgainstEngineLabel else strings.quickEntryWithEngineLabel
    val abstain = flag(reason, "abstain")?.takeIf { it.isNotBlank() && !it.equals("NONE", true) }
    if (abstain != null) {
      val human = abstain.split(",").joinToString("، ") { code ->
        when (code.trim().uppercase()) {
          "COSTS_TOO_HIGH" -> strings.quickAbstainCostsLabel
          "TIMEFRAME_CONFLICT" -> strings.quickAbstainTimeframeLabel
          "BTC_CONFLICT" -> strings.quickAbstainBtcLabel
          "WEAK_EDGE" -> strings.quickAbstainWeakLabel
          "SPREAD_TOO_WIDE" -> strings.quickAbstainSpreadLabel
          "SPREAD_UNKNOWN" -> strings.quickAbstainSpreadUnknownLabel
          else -> code.trim().lowercase().replace('_', ' ')
        }
      }
      parts += "${strings.quickEngineAbstainedLabel}: $human"
    }
    val regime = flag(reason, "regime")
    if (regime != null) {
      parts += when (regime.uppercase()) {
        "TREND_UP" -> strings.quickRegimeTrendUpLabel
        "TREND_DOWN" -> strings.quickRegimeTrendDownLabel
        "RANGE" -> strings.quickRegimeRangeLabel
        "VIOLENT" -> strings.quickRegimeViolentLabel
        else -> regime.lowercase().replace('_', ' ')
      }
    }
    val dir = flag(reason, "dir")
    if (dir != null) {
      parts += when (dir.uppercase()) {
        "UP" -> strings.quickHistLeanUpLabel
        "DOWN" -> strings.quickHistLeanDownLabel
        else -> strings.quickHistLeanNeutralLabel
      }
    }
    return parts.joinToString(" • ")
  }

  /** Duration is a maximum: protective target/stop may close earlier. */
  fun exitSummary(strings: AppStrings, trade: ModuleClosedTradeDto): String =
    runCatching { exitSummaryUnsafe(strings, trade) }.getOrElse { strings.quickExitUnknownLabel }

  private fun exitSummaryUnsafe(strings: AppStrings, trade: ModuleClosedTradeDto): String {
    val raw = trade.exitReason
    val base = when {
      raw.contains("Protective target", true) || raw.contains("Take Profit", true) ->
        strings.quickExitTargetLabel
      raw.contains("Protective stop", true) || raw.contains("Stop Loss", true) ->
        strings.quickExitStopLabel
      raw.contains("Timer", true) -> strings.quickExitTimerLabel
      raw.contains("Manual", true) -> strings.quickExitManualLabel
      raw.contains("Emergency", true) -> strings.quickExitEmergencyLabel
      raw.contains("Liquidat", true) -> strings.quickExitLiquidationLabel
      raw.isBlank() -> strings.quickExitUnknownLabel
      else -> raw
    }
    return if (base == strings.quickExitTargetLabel || base == strings.quickExitStopLabel) {
      "$base — ${strings.quickDurationIsMaxLabel}"
    } else base
  }

  /** Entry gate: expected move must cover round-trip costs 2.5x. */
  fun requiredMovePct(costPct: Double): Double = costPct * QuickEnsembleEngine.MIN_COST_COVERAGE
  fun gateProgress(expectedMovePct: Double, costPct: Double): Float {
    val req = requiredMovePct(costPct)
    return if (req <= 0.0) 1f else (expectedMovePct / req).toFloat().coerceIn(0f, 1f)
  }
  fun gatePassed(expectedMovePct: Double, costPct: Double): Boolean =
    expectedMovePct >= requiredMovePct(costPct)

  fun evidenceBadge(strings: AppStrings, trade: ModuleClosedTradeDto): String =
    when (evidenceExclusionKey(trade)) {
      null -> strings.quickEvidenceCountedLabel
      "MANUAL" -> strings.quickEvidenceExcludedManualLabel
      "AGAINST" -> strings.quickEvidenceExcludedAgainstLabel
      "ENV" -> strings.quickEvidenceExcludedEnvLabel
      else -> strings.quickEvidenceExcludedLabel
    }
}
