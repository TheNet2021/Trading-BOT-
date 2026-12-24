package com.example.data.remote

import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Central, pure (network-free) safety policy for direct order execution.
 *
 * Covers the Android parts of review findings C2 (idempotency), C3 (SL/TP
 * bracket failure), C4 (local exposure cap) and C6 (Worker -> Direct fallback).
 * Keeping every decision here makes them unit-testable without Binance, a
 * Worker, or Android framework classes.
 *
 * Design choices (deliberately fail-closed):
 * - Every direct order carries a clientOrderId resolved ONCE per order intent
 *   and reused verbatim across host retries / endpoint retries, so a retry can
 *   never create a second order for the same intent.
 * - A POST whose outcome is ambiguous (timeout, 5xx, 429, I/O error) is never
 *   blindly re-sent to another host and never falls back Worker -> Direct.
 *   The only Worker failures that may fall back are definitive pre-execution
 *   edge rejections (Binance Edge WAF 403 / geo 451 as reported by the Worker),
 *   and only when the device key environment exactly matches the requested
 *   trading mode (TESTNET never becomes MAINNET).
 * - If a stop-loss bracket cannot be placed after bounded retries, the entry
 *   must be emergency-closed reduce-only; if even that fails, new entries on
 *   that environment are halted until the user reconciles manually.
 */
object OrderSafetyPolicy {

  /** Binance accepts at most 36 chars; 32 is safe for Spot and Futures alike. */
  const val MAX_CLIENT_ORDER_ID_LENGTH = 32

  private val CLIENT_ORDER_ID_ALLOWED = Regex("[^A-Za-z0-9_-]")

  /**
   * Sanitizes a caller-supplied clientOrderId. Returns null when nothing
   * usable remains. Truncation is avoided for over-long ids by hashing, so two
   * distinct long ids cannot collide into the same truncated id.
   */
  fun sanitizeClientOrderId(raw: String?): String? {
    val cleaned = raw?.trim()?.replace(CLIENT_ORDER_ID_ALLOWED, "-")?.trim('-', '_').orEmpty()
    if (cleaned.isBlank()) return null
    if (cleaned.length <= MAX_CLIENT_ORDER_ID_LENGTH) return cleaned
    val hash = sha256Hex(cleaned).take(12)
    return cleaned.take(MAX_CLIENT_ORDER_ID_LENGTH - hash.length - 1) + "-" + hash
  }

  /**
   * Resolves the clientOrderId for one order intent, exactly once:
   * 1. a valid caller-supplied id is reused as-is (same intent, same id);
   * 2. otherwise an [intentSeed] (stable per intent, e.g. a position id) is
   *    hashed deterministically, so retrying the same intent reuses the id
   *    while a different intent gets a different id;
   * 3. otherwise a fresh random id is generated for this intent.
   */
  fun resolveClientOrderId(supplied: String?, intentSeed: String?, prefix: String): String {
    sanitizeClientOrderId(supplied)?.let { return it }
    val cleanPrefix = sanitizeClientOrderId(prefix) ?: "NM"
    val seed = intentSeed?.trim().orEmpty()
    if (seed.isNotBlank()) {
      val hash = sha256Hex("$cleanPrefix|$seed").take(20)
      return (cleanPrefix.take(MAX_CLIENT_ORDER_ID_LENGTH - hash.length - 1) + "-" + hash)
        .take(MAX_CLIENT_ORDER_ID_LENGTH)
    }
    val random = UUID.randomUUID().toString().replace("-", "").take(20)
    return (cleanPrefix.take(MAX_CLIENT_ORDER_ID_LENGTH - random.length - 1) + "-" + random)
      .take(MAX_CLIENT_ORDER_ID_LENGTH)
  }

  /** Deterministic child id (e.g. entry id + "-SL") that stays within limits. */
  fun deriveChildClientOrderId(parentClientOrderId: String, suffix: String): String {
    val parent = sanitizeClientOrderId(parentClientOrderId) ?: "NM"
    val cleanSuffix = suffix.replace(CLIENT_ORDER_ID_ALLOWED, "-").trim('-', '_')
    val joined = if (cleanSuffix.isBlank()) parent else "$parent-$cleanSuffix"
    if (joined.length <= MAX_CLIENT_ORDER_ID_LENGTH) return joined
    val hash = sha256Hex(joined).take(10)
    val tail = if (cleanSuffix.isBlank()) hash else "$cleanSuffix-$hash"
    return parent.take(MAX_CLIENT_ORDER_ID_LENGTH - tail.length - 1) + "-" + tail
  }

  // ---------------------------------------------------------------------------
  // PERCENT_PRICE close fallback + bounded auto-close retries
  // ---------------------------------------------------------------------------

  /**
   * Resting PERCENT_PRICE exit detection. New ids end "-PP" (Android and
   * backend); legacy backend ids ended "_PP" — accept both so old resting
   * exits are still found.
   */
  fun isPercentPriceCloseClientOrderId(clientOrderId: String?): Boolean {
    val id = clientOrderId.orEmpty()
    return id.endsWith("-PP") || id.endsWith("_PP")
  }

  /** Binance USD-M -4131 (COIN-M -4113): best counterparty price outside band. */
  fun isPercentPriceMarketReject(err: Throwable): Boolean {
    val text = combinedErrorText(err)
    return text.contains("-4131") || text.contains("-4113") ||
      text.contains("PERCENT_PRICE", ignoreCase = true)
  }

  fun isPercentPriceMarketRejectText(text: String?): Boolean {
    val t = text.orEmpty()
    return t.contains("-4131") || t.contains("-4113") ||
      t.contains("PERCENT_PRICE", ignoreCase = true) ||
      t.contains("CLOSE_PENDING_PERCENT_PRICE", ignoreCase = true)
  }

  /**
   * Most aggressive legal LIMIT close price inside PERCENT_PRICE.
   * SELL (close LONG): ceil(mark*multiplierDown) to tick, plus one tick inward
   * so a tiny mark move does not turn it into -4024. BUY mirrors with floor-1.
   * Returns null (fail-closed) when filter/mark/tick data is missing/invalid.
   */
  fun percentPriceLimitClosePrice(
    side: String,
    markPrice: Double,
    multiplierUp: Double,
    multiplierDown: Double,
    tickSize: Double
  ): Double? {
    if (!markPrice.isFinite() || markPrice <= 0.0 || !tickSize.isFinite() || tickSize <= 0.0) return null
    return when (side.uppercase()) {
      "SELL" -> {
        if (!multiplierDown.isFinite() || multiplierDown <= 0.0 || multiplierDown > 1.0) null
        else (ceil((markPrice * multiplierDown) / tickSize - 1e-9) + 1.0) * tickSize
      }
      "BUY" -> {
        if (!multiplierUp.isFinite() || multiplierUp < 1.0) null
        else ((floor((markPrice * multiplierUp) / tickSize + 1e-9) - 1.0) * tickSize).takeIf { it > 0.0 }
      }
      else -> null
    }
  }

  const val MAX_AUTO_CLOSE_ATTEMPTS = 3

  /** Delay before next automatic attempt; null means stop auto-retrying. */
  fun autoCloseRetryDelayMs(failedAttempts: Int): Long? = when (failedAttempts) {
    1 -> 15_000L
    2 -> 45_000L
    else -> null
  }

  fun shouldAutoRetryClose(failedAttempts: Int, nowMs: Long, nextRetryAtMs: Long): Boolean =
    failedAttempts < MAX_AUTO_CLOSE_ATTEMPTS && nowMs >= nextRetryAtMs

  /** Stable across retries/time: one failure alert per position+error class. */
  fun closeFailureNotificationKey(module: String, environment: String, positionId: String, errorText: String?): String {
    val cls = if (isPercentPriceMarketRejectText(errorText)) "percent_price" else "close_failed"
    return "${module.lowercase()}_close_err_${environment.uppercase()}_${positionId}_$cls"
  }

  /**
   * Stable key for a Signal auto-execution failure: same symbol/side/cause
   * always maps to one notification, however often the scanner regenerates
   * the signal or a fresh clientOrderId. Volatile numbers/ids in the error
   * text are stripped; only a Binance code or a coarse cause class remains.
   */
  fun signalFailureNotificationKey(symbol: String, side: String, errorText: String?): String {
    val raw = errorText.orEmpty()
    val code = Regex("-\\d{3,4}").find(raw)?.value
    val cls = code ?: when {
      raw.contains("insufficient", true) || raw.contains("balance", true) -> "balance"
      raw.contains("HTTP 502") || raw.contains("HTTP 503") || raw.contains("Worker", true) -> "worker"
      raw.contains("environment", true) || raw.contains("TESTNET", true) -> "environment"
      raw.contains("duplicate", true) || raw.contains("already", true) -> "duplicate"
      else -> "rejected"
    }
    return "signal_rej_${symbol.uppercase()}_${side.uppercase()}_$cls"
  }

  /** Age of the last successful AI analysis; -1 when never computed. */
  fun analysisAgeSec(lastAnalysisAtMs: Long, nowMs: Long): Long =
    if (lastAnalysisAtMs <= 0L) -1L else ((nowMs - lastAnalysisAtMs) / 1000L).coerceAtLeast(0L)

  /** Analysis is stale when a fetch failed or nothing fresh for 30s. */
  fun isAnalysisStale(lastAnalysisAtMs: Long, nowMs: Long, fetchFailed: Boolean): Boolean =
    fetchFailed || lastAnalysisAtMs <= 0L || analysisAgeSec(lastAnalysisAtMs, nowMs) > 30L

  /**
   * A device market snapshot is valid only with enough candles, a real
   * last price, and a last candle that is not stale for its interval.
   */
  fun isValidSnapshotCandles(
    candleCount: Int,
    lastClose: Double,
    lastCandleOpenMs: Long,
    nowMs: Long,
    intervalMs: Long
  ): Boolean =
    candleCount >= 25 && lastClose > 0.0 && lastClose.isFinite() &&
      lastCandleOpenMs > 0L && nowMs - lastCandleOpenMs <= intervalMs * 3

  /** Auto-retry backoff after repeated Signal failures: 5m, 15m, then 45m. */
  fun signalFailureBackoffMs(consecutiveFailures: Int): Long = when {
    consecutiveFailures <= 1 -> 5 * 60_000L
    consecutiveFailures == 2 -> 15 * 60_000L
    else -> 45 * 60_000L
  }

  enum class RevokeDecision { DELETE, DELETE_WITH_OPEN_POSITION_WARNING }

  /**
   * Revoke is never silently blocked by an open position: the user may always
   * remove device keys after an explicit warning; Auto must stop and the
   * position remains on Binance unmanaged until keys are re-added/closed there.
   */
  fun revokeDecision(hasOpenPosition: Boolean): RevokeDecision =
    if (hasOpenPosition) RevokeDecision.DELETE_WITH_OPEN_POSITION_WARNING else RevokeDecision.DELETE


  // Emergency stop planning: every environment with device keys is swept,
  // regardless of the main engine's PAPER/TESTNET/LIVE mode selector. The
  // old behaviour keyed off that selector (and a Mainnet-preferring legacy
  // credential read), so a Testnet Quick position was silently skipped.
  fun emergencyEnvironmentsToSweep(hasMainnetKeys: Boolean, hasTestnetKeys: Boolean): List<String> =
    listOfNotNull(
      if (hasTestnetKeys) "TESTNET" else null,
      if (hasMainnetKeys) "MAINNET" else null
    )

  enum class EmergencyOutcome { ALL_CLOSED, PENDING_EXIT, STILL_OPEN, NO_KEYS }

  fun emergencyOutcome(closed: Int, pending: Int, failed: Int, sweptEnvironments: Int): EmergencyOutcome = when {
    sweptEnvironments == 0 -> EmergencyOutcome.NO_KEYS
    failed > 0 -> EmergencyOutcome.STILL_OPEN
    pending > 0 -> EmergencyOutcome.PENDING_EXIT
    else -> EmergencyOutcome.ALL_CLOSED
  }

  fun emergencyResultNotificationKey(outcome: EmergencyOutcome, symbols: List<String>): String =
    "emergency_stop_result_${outcome.name}_${symbols.map { it.uppercase() }.sorted().joinToString("-").ifBlank { "none" }}"

  private fun sha256Hex(value: String): String =
    MessageDigest.getInstance("SHA-256")
      .digest(value.toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }

  // ---------------------------------------------------------------------------
  // Error classification
  // ---------------------------------------------------------------------------

  private fun errorChain(err: Throwable): List<Throwable> {
    val out = mutableListOf<Throwable>()
    var cur: Throwable? = err
    while (cur != null && out.size < 8) {
      out += cur
      cur = cur.cause?.takeIf { it !== cur }
    }
    return out
  }

  /** Combined message + HTTP error-body text (peeked, never consumed). */
  fun combinedErrorText(err: Throwable): String {
    val sb = StringBuilder()
    for (t in errorChain(err)) {
      sb.append(t.message.orEmpty()).append('\n')
      if (t is retrofit2.HttpException) {
        sb.append("HTTP ").append(t.code()).append('\n')
        runCatching {
          t.response()?.errorBody()?.source()?.peek()?.readUtf8()
        }.getOrNull()?.let { sb.append(it).append('\n') }
      }
    }
    return sb.toString()
  }

  fun httpStatusCode(err: Throwable): Int? =
    errorChain(err).filterIsInstance<retrofit2.HttpException>().firstOrNull()?.code()

  fun isCancellation(err: Throwable): Boolean =
    errorChain(err).any { it is CancellationException }

  /**
   * True when the request may or may not have been executed: timeouts, 5xx
   * (incl. Worker 502/503/504), 429, and I/O failures after sending. Such an
   * outcome must be reconciled, never retried as a fresh order.
   */
  /**
   * Empty / non-JSON success body (e.g. Binance Edge WAF HTTP 202 with no
   * body, Moshi/org.json "End of input at character 0"). The request may or
   * may not have executed, so this is AMBIGUOUS: never re-send blindly,
   * reconcile by clientOrderId / positions first.
   */
  fun isAmbiguousEmptyResponse(err: Throwable): Boolean {
    val chain = errorChain(err)
    if (chain.any { it.javaClass.simpleName in setOf("EOFException", "JSONException", "JsonDataException", "JsonEncodingException") }) return true
    val text = combinedErrorText(err)
    return text.contains("AMBIGUOUS_EMPTY_RESPONSE") ||
      text.contains("End of input at character 0", ignoreCase = true) ||
      text.contains("HTTP 202")
  }

  /** True when a 2xx body cannot be a Binance JSON payload. */
  fun isEmptyOrNonJsonBody(body: String?): Boolean {
    val t = body?.trim().orEmpty()
    return t.isEmpty() || !(t.startsWith("{") || t.startsWith("["))
  }

  fun isAmbiguousOrderOutcome(err: Throwable): Boolean {
    if (isCancellation(err)) return true
    if (isAmbiguousEmptyResponse(err)) return true
    val chain = errorChain(err)
    if (chain.any { it is SocketTimeoutException || it is IOException }) return true
    val code = httpStatusCode(err)
    if (code != null && (code >= 500 || code == 429 || code == 418)) return true
    val text = combinedErrorText(err)
    return text.contains("timed out", ignoreCase = true) ||
      text.contains("timeout", ignoreCase = true) ||
      text.contains("deadline exceeded", ignoreCase = true) ||
      Regex("""\(5\d\d\)|HTTP 5\d\d""").containsMatchIn(text) ||
      text.contains("(429)") || text.contains("HTTP 429")
  }

  /**
   * True only for a definitive pre-execution edge rejection: Binance Edge WAF
   * (403) or geo restriction (451) as explicitly reported by the Worker
   * (`wafBlocked`/`geoRestricted`) or by Binance itself. A bare 403/502/503
   * without that marker is NOT definitive and must not trigger fallback.
   */
  fun isDefinitiveEdgeBlock(err: Throwable): Boolean {
    if (isCancellation(err)) return false
    if (DirectBinanceFuturesClient.isBinanceCredentialRejection(err)) return false
    if (DirectBinanceFuturesClient.isGeminiAiError(err)) return false
    if (DirectBinanceFuturesClient.isTimeoutError(err)) return false
    val text = combinedErrorText(err)
    if (text.contains("\"wafBlocked\":true") || text.contains("\"wafBlocked\": true") ||
      text.contains("\"geoRestricted\":true") || text.contains("\"geoRestricted\": true")
    ) {
      return true
    }
    return text.contains("Edge WAF", ignoreCase = true) ||
      text.contains("wafBlocked", ignoreCase = true) ||
      text.contains("Binance Futures API error (403)", ignoreCase = true) ||
      text.contains("Binance Spot error (0 / HTTP 403)", ignoreCase = true) ||
      text.contains("(451)") ||
      text.contains("restricted location", ignoreCase = true) ||
      text.contains("geoRestricted", ignoreCase = true)
  }

  // ---------------------------------------------------------------------------
  // Environment matching + Worker -> Direct fallback (C6)
  // ---------------------------------------------------------------------------

  /** Device-key environment required for a requested trading mode, or null. */
  fun requiredDeviceEnvironment(requestedMode: String?): String? =
    when (requestedMode?.trim()?.uppercase()) {
      "TESTNET" -> "TESTNET"
      "LIVE", "MAINNET" -> "MAINNET"
      else -> null // PAPER / unknown: never execute directly (fail-closed)
    }

  fun environmentMatches(requestedMode: String?, deviceEnvironment: String?): Boolean {
    val required = requiredDeviceEnvironment(requestedMode) ?: return false
    return deviceEnvironment?.trim()?.uppercase() == required
  }

  /**
   * Trading mode for acting on an EXISTING exchange position, derived from
   * the position's own stamped environment (falling back to the account
   * environment that synced it) — never from the global PAPER/TESTNET/LIVE
   * selector. A real Demo position synced while the selector says PAPER is
   * still TESTNET. Unknown environment returns null (fail-closed).
   */
  fun resolvePositionMode(positionEnvironment: String?, accountEnvironment: String?): String? =
    when ((positionEnvironment?.takeIf { it.isNotBlank() } ?: accountEnvironment)?.trim()?.uppercase()) {
      "TESTNET" -> "TESTNET"
      "MAINNET", "LIVE" -> "LIVE"
      else -> null
    }

  /** Testnet/Demo orders execute on-device only; the Worker is never used. */
  fun isDeviceOnlyMode(mode: String?): Boolean =
    mode?.trim()?.uppercase() == "TESTNET"

  /**
   * Real mark price for display/PnL consistency. Binance /fapi/v2/account
   * positions carry no markPrice; falling back to entryPrice made Entry and
   * Mark look identical while exchange PnL was non-zero. notional is
   * signed positionAmt * markPrice, so the mark is recoverable exactly.
   */
  fun deriveMarkPrice(entryPrice: Double, markPrice: Double, notional: Double, positionAmt: Double): Double {
    if (markPrice > 0.0 && markPrice.isFinite()) return markPrice
    if (positionAmt != 0.0 && notional != 0.0 && notional.isFinite()) {
      val derived = kotlin.math.abs(notional / positionAmt)
      if (derived > 0.0 && derived.isFinite()) return derived
    }
    return entryPrice
  }

  /** Unrealized PnL implied by entry/mark/qty; must agree with exchange PnL. */
  fun impliedUnrealizedPnl(entryPrice: Double, markPrice: Double, positionAmt: Double): Double =
    if (entryPrice > 0.0 && markPrice > 0.0) (markPrice - entryPrice) * positionAmt else 0.0

  data class FallbackDecision(val allowed: Boolean, val reason: String)

  /**
   * Decides whether a failed Worker ORDER may be executed directly on device.
   * Allowed only for a definitive edge block (order provably not executed by
   * the Worker) with an exact environment match. Timeout/5xx/502/503/429/I/O
   * and coroutine cancellation are ambiguous and never fall back; the caller
   * must reconcile instead. Callers must additionally reconcile live positions
   * before opening directly (a Worker flow can fail on a later step, e.g. the
   * bracket, after its entry succeeded).
   */
  fun canFallbackOrderToDirect(
    err: Throwable,
    requestedMode: String?,
    deviceEnvironment: String?
  ): FallbackDecision {
    if (isCancellation(err)) {
      return FallbackDecision(false, "Request was cancelled; direct fallback is forbidden.")
    }
    if (!environmentMatches(requestedMode, deviceEnvironment)) {
      return FallbackDecision(
        false,
        "Environment mismatch: requested mode ${requestedMode ?: "unknown"} requires " +
          "${requiredDeviceEnvironment(requestedMode) ?: "no direct execution"} but the device key is " +
          "${deviceEnvironment ?: "missing"}. Direct execution refused (fail-closed)."
      )
    }
    if (DirectBinanceFuturesClient.isBinanceCredentialRejection(err)) {
      return FallbackDecision(false, "Binance credential rejection; direct fallback is forbidden.")
    }
    if (isDefinitiveEdgeBlock(err)) {
      return FallbackDecision(true, "Worker definitively blocked by Binance edge (WAF/geo) before execution.")
    }
    if (isAmbiguousOrderOutcome(err)) {
      return FallbackDecision(
        false,
        "Worker order outcome is ambiguous (timeout/5xx/network). Direct fallback refused; " +
          "reconcile Binance positions/orders before retrying to avoid a duplicate order."
      )
    }
    return FallbackDecision(false, "Worker rejected the order; direct fallback is not permitted for this error.")
  }

  // ---------------------------------------------------------------------------
  // Cross-host retry safety (C2)
  // ---------------------------------------------------------------------------

  private val STATE_SETTING_POST_PATHS = setOf(
    "/fapi/v1/leverage",
    "/fapi/v1/marginType",
    "/fapi/v1/positionSide/dual"
  )

  /**
   * Whether re-sending this request to another host can duplicate an order.
   * GET/DELETE and state-setting POSTs (leverage/margin) are idempotent.
   * Order POSTs are only safe to retry when they carry a client order id
   * (newClientOrderId / clientAlgoId / listClientOrderId) that Binance
   * deduplicates; without one, the request is sent to a single host only.
   */
  fun isSafeToRetryAcrossHosts(method: String, path: String, params: Map<String, String>): Boolean {
    return when (method.uppercase()) {
      "GET", "DELETE", "PUT" -> true
      "POST" -> {
        val cleanPath = path.substringBefore('?')
        if (cleanPath in STATE_SETTING_POST_PATHS) return true
        val hasClientId = listOf("newClientOrderId", "clientAlgoId", "listClientOrderId")
          .any { !params[it].isNullOrBlank() }
        hasClientId
      }
      else -> false
    }
  }

  // ---------------------------------------------------------------------------
  // SL/TP bracket policy (C3)
  // ---------------------------------------------------------------------------

  enum class BracketAction { OK, WARN_TAKE_PROFIT_MISSING, EMERGENCY_CLOSE }

  /**
   * After an entry fill: a requested stop-loss that could not be placed means
   * the position is unprotected and must be emergency-closed. A missing
   * take-profit with a placed stop-loss is a warning only (downside is capped).
   */
  fun bracketAction(
    stopLossRequested: Boolean,
    stopLossPlaced: Boolean,
    takeProfitRequested: Boolean,
    takeProfitPlaced: Boolean
  ): BracketAction = when {
    stopLossRequested && !stopLossPlaced -> BracketAction.EMERGENCY_CLOSE
    takeProfitRequested && !takeProfitPlaced -> BracketAction.WARN_TAKE_PROFIT_MISSING
    else -> BracketAction.OK
  }

  /**
   * Validates SL/TP direction against the reference price BEFORE entry, so an
   * invalid stop is rejected instead of being silently moved after the fill.
   * Returns an error message, or null when valid / not checkable.
   */
  fun validateBracketDirection(
    side: String,
    referencePrice: Double,
    stopLoss: Double?,
    takeProfit: Double?
  ): String? {
    if (!referencePrice.isFinite() || referencePrice <= 0.0) return null
    val isLong = !side.equals("SELL", ignoreCase = true) && !side.equals("SHORT", ignoreCase = true)
    if (stopLoss != null) {
      if (!stopLoss.isFinite() || stopLoss <= 0.0) return "Stop Loss must be a positive price."
      if (isLong && stopLoss >= referencePrice) {
        return "Stop Loss $stopLoss must be below the entry reference price $referencePrice for a LONG."
      }
      if (!isLong && stopLoss <= referencePrice) {
        return "Stop Loss $stopLoss must be above the entry reference price $referencePrice for a SHORT."
      }
    }
    if (takeProfit != null) {
      if (!takeProfit.isFinite() || takeProfit <= 0.0) return "Take Profit must be a positive price."
      if (isLong && takeProfit <= referencePrice) {
        return "Take Profit $takeProfit must be above the entry reference price $referencePrice for a LONG."
      }
      if (!isLong && takeProfit >= referencePrice) {
        return "Take Profit $takeProfit must be below the entry reference price $referencePrice for a SHORT."
      }
    }
    return null
  }

  // ---------------------------------------------------------------------------
  // Local exposure cap (Android part of C4)
  // ---------------------------------------------------------------------------

  /**
   * Conservative runaway guard for direct execution, NOT a risk-sizing model:
   * it bounds what any single direct path (manual, Quick, Signal, MicroGrowth)
   * can add on top of the live account state, fail-closed. Defaults are
   * documented constants; changing them is a deliberate product decision.
   */
  data class ExposureLimits(
    val maxSingleOrderNotionalUsdt: Double = 10_000.0,
    val maxTotalNotionalUsdt: Double = 25_000.0,
    val maxOpenPositions: Int = 10
  )

  val DEFAULT_EXPOSURE_LIMITS = ExposureLimits()

  /**
   * Returns a rejection reason, or null when the new entry is within limits.
   * [existingPositionNotionalsUsdt] is the live account state (all modules and
   * manual positions on that environment), so parallel direct paths share one
   * cap. Non-finite inputs fail closed.
   */
  fun exposureRejection(
    existingPositionNotionalsUsdt: List<Double>,
    newOrderNotionalUsdt: Double,
    limits: ExposureLimits = DEFAULT_EXPOSURE_LIMITS
  ): String? {
    if (!newOrderNotionalUsdt.isFinite() || newOrderNotionalUsdt <= 0.0) {
      return "Order notional must be a positive finite value (got $newOrderNotionalUsdt)."
    }
    if (existingPositionNotionalsUsdt.any { !it.isFinite() }) {
      return "Existing position exposure is not finite; refusing new entry (fail-closed)."
    }
    if (newOrderNotionalUsdt > limits.maxSingleOrderNotionalUsdt) {
      return "Order notional $${"%.2f".format(newOrderNotionalUsdt)} exceeds the local direct-execution " +
        "single-order cap of $${"%.2f".format(limits.maxSingleOrderNotionalUsdt)}."
    }
    if (existingPositionNotionalsUsdt.size >= limits.maxOpenPositions) {
      return "Open positions (${existingPositionNotionalsUsdt.size}) reached the local direct-execution " +
        "cap of ${limits.maxOpenPositions}; refusing new entry."
    }
    val total = existingPositionNotionalsUsdt.sumOf { abs(it) } + newOrderNotionalUsdt
    if (total > limits.maxTotalNotionalUsdt) {
      return "Total exposure $${"%.2f".format(total)} would exceed the local direct-execution cap of " +
        "$${"%.2f".format(limits.maxTotalNotionalUsdt)}; refusing new entry."
    }
    return null
  }
}

/**
 * Process-wide emergency halt for direct entries, tripped when a position is
 * left unprotected (SL bracket failed and the emergency close also failed).
 * Scoped per environment; reduce-only closes are never blocked. There is no
 * automatic clearing: the user must reconcile on Binance and restart the app
 * (or a future UI can call [clear] after explicit confirmation).
 */
object DirectTradingHalt {
  private val haltedEnvironments = mutableSetOf<String>()

  @Volatile
  private var haltReason: String? = null

  @Synchronized
  fun trip(environment: String, reason: String) {
    haltedEnvironments.add(environment.trim().uppercase())
    haltReason = reason
  }

  @Synchronized
  fun reasonFor(environment: String): String? =
    if (environment.trim().uppercase() in haltedEnvironments) haltReason else null

  /** Throws when new direct entries on [environment] are halted. */
  fun checkEntryAllowed(environment: String) {
    reasonFor(environment)?.let { reason ->
      throw IllegalStateException(
        "EMERGENCY HALT ($environment): new direct entries are blocked. $reason " +
          "Reconcile the position on Binance, then restart the app to clear this halt."
      )
    }
  }

  @Synchronized
  fun clear() {
    haltedEnvironments.clear()
    haltReason = null
  }
}
