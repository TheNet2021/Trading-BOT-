package com.example.modules.common

import android.content.Context
import com.example.data.local.LocalBinanceCredentials
import com.example.data.local.SecureBinanceVault
import com.example.data.remote.BinanceAccountTradeDto
import com.example.data.remote.BinanceFuturesAccountResponse
import com.example.data.remote.BinanceSpotOrderRequest
import com.example.data.remote.DirectBinanceFuturesClient
import com.example.data.remote.OrderSafetyPolicy
import com.example.domain.formatCryptoPrice
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

/**
 * Pure, testable helper for real-money direct Binance math, ledger stats, and Edge-WAF bypass decisions.
 */
object RealModulesDirectMath {
  private const val ESTIMATED_TAKER_RATE = 0.0005

  /**
   * C6: direct fallback is allowed ONLY for a definitive pre-execution edge
   * block (WAF 403 / geo 451 reported by the Worker). Timeout, 5xx (incl.
   * bare 502/503), 429, I/O errors and cancellation are ambiguous — the
   * Worker may already have executed — and never fall back.
   */
  fun shouldFallbackToDirect(err: Throwable): Boolean =
    OrderSafetyPolicy.isDefinitiveEdgeBlock(err)

  fun isEdgeBlockedMessage(message: String?): Boolean {
    if (message.isNullOrBlank()) return false
    return message.contains("Edge WAF", ignoreCase = true) ||
      message.contains("wafBlocked", ignoreCase = true) ||
      message.contains("HTTP 403", ignoreCase = true) ||
      message.contains("(403)", ignoreCase = true) ||
      message.contains("(451)", ignoreCase = true) ||
      message.contains("HTTP 451", ignoreCase = true) ||
      message.contains("restricted location", ignoreCase = true)
    // NOTE: bare HTTP 502/503 are deliberately NOT edge-block proof (C6).
  }

  fun utcDayKey(timestampMs: Long): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    sdf.timeZone = TimeZone.getTimeZone("UTC")
    return sdf.format(Date(timestampMs))
  }

  fun computeGrossPnl(side: String, entryPrice: Double, exitPrice: Double, quantity: Double): Double {
    if (entryPrice <= 0.0 || exitPrice <= 0.0 || quantity <= 0.0) return 0.0
    val delta = if (side.equals("SHORT", ignoreCase = true)) entryPrice - exitPrice else exitPrice - entryPrice
    return delta * quantity
  }

  fun extractFeeUsdtForOrders(
    trades: List<BinanceAccountTradeDto>,
    orderIds: Set<String>,
    fallbackPrice: Double
  ): Double? {
    val cleanIds = orderIds.map { it.trim() }.filter { it.isNotBlank() }.toSet()
    if (cleanIds.isEmpty()) return null
    val matching = trades.filter { it.orderId.trim() in cleanIds }
    if (matching.isEmpty()) return null
    var total = 0.0
    for (t in matching) {
      if (t.commission <= 0.0) continue
      total += when {
        t.commissionAsset.equals("USDT", ignoreCase = true) ||
          t.commissionAsset.equals("USDC", ignoreCase = true) ||
          t.commissionAsset.equals("BUSD", ignoreCase = true) -> t.commission
        else -> {
          val refPrice = if (t.price > 0.0) t.price else fallbackPrice
          if (refPrice > 0.0) t.commission * refPrice else 0.0
        }
      }
    }
    return total
  }

  fun estimateTakerFeeUsdt(entryNotional: Double, exitNotional: Double): Double {
    val safeEntry = max(0.0, entryNotional)
    val safeExit = max(0.0, exitNotional)
    return (safeEntry + safeExit) * ESTIMATED_TAKER_RATE
  }

  fun computeStats(trades: List<ModuleClosedTradeDto>, nowMs: Long = System.currentTimeMillis()): ModuleRealizedStatsDto {
    if (trades.isEmpty()) return ModuleRealizedStatsDto()
    var wins = 0
    var losses = 0
    var breakEven = 0
    var totalProfit = 0.0
    var totalLoss = 0.0
    var totalFees = 0.0
    var netSum = 0.0
    var todayPnl = 0.0
    val todayKey = utcDayKey(nowMs)

    for (t in trades) {
      totalFees += max(0.0, t.tradingFeesUsdt)
      netSum += t.netRealizedPnlUsdt
      when {
        t.netRealizedPnlUsdt > 0.0001 -> {
          wins++
          totalProfit += t.netRealizedPnlUsdt
        }
        t.netRealizedPnlUsdt < -0.0001 -> {
          losses++
          totalLoss += abs(t.netRealizedPnlUsdt)
        }
        else -> breakEven++
      }
      if (utcDayKey(t.closedAtMs) == todayKey) {
        todayPnl += t.netRealizedPnlUsdt
      }
    }
    val total = trades.size
    val winRate = if (total > 0) (wins.toDouble() / total.toDouble()) * 100.0 else 0.0
    return ModuleRealizedStatsDto(
      totalTrades = total,
      winningTrades = wins,
      losingTrades = losses,
      breakEvenTrades = breakEven,
      winRatePct = winRate,
      totalRealizedProfitUsdt = totalProfit,
      totalRealizedLossUsdt = totalLoss,
      totalFeesUsdt = totalFees,
      netProfitAfterFeesUsdt = netSum,
      todayRealizedPnlUsdt = todayPnl
    )
  }

  fun buildAccountSummary(
    futuresAccount: BinanceFuturesAccountResponse,
    withdrawalsDisabled: Boolean,
    futuresEnabled: Boolean,
    nowMs: Long = System.currentTimeMillis(),
    viaDirectBypass: Boolean = true
  ): ModulesAccountSummaryDto {
    val usdtAsset = futuresAccount.assets.firstOrNull { it.asset.equals("USDT", ignoreCase = true) }
    val wallet = usdtAsset?.walletBalance ?: futuresAccount.totalWalletBalance
    val available = usdtAsset?.availableBalance ?: futuresAccount.availableBalance
    val unrealized = usdtAsset?.unrealizedProfit ?: futuresAccount.totalUnrealizedProfit
    val equity = usdtAsset?.marginBalance?.takeIf { it > 0.0 } ?: futuresAccount.totalMarginBalance.takeIf { it > 0.0 } ?: (wallet + unrealized)
    val openPositions = futuresAccount.positions.filter { abs(it.positionAmt) > 0.0 }
    val allocated = openPositions.sumOf { pos ->
      when {
        pos.isolatedMargin > 0.0 -> pos.isolatedMargin
        pos.leverage > 0 -> abs(pos.notional) / pos.leverage.toDouble()
        else -> abs(pos.notional)
      }
    }
    val locked = max(0.0, equity - available)
    val blocker = when {
      !withdrawalsDisabled -> "Security block: disable withdrawal permissions on your Binance API key."
      !futuresEnabled || !futuresAccount.canTrade -> "Binance API key does not have USD-M Futures trading enabled."
      else -> null
    }
    return ModulesAccountSummaryDto(
      connected = true,
      environment = "MAINNET",
      isMainnet = true,
      futuresEnabled = futuresEnabled && futuresAccount.canTrade,
      spotEnabled = false,
      withdrawalsDisabled = withdrawalsDisabled,
      availableUsdt = available,
      walletBalanceUsdt = wallet,
      equityUsdt = equity,
      allocatedMarginUsdt = allocated,
      lockedMarginUsdt = locked,
      unrealizedProfitUsdt = unrealized,
      spotUsdtAvailable = 0.0,
      openPositionsCount = openPositions.size,
      blockerReason = blocker,
      syncedAtMs = nowMs,
      viaDirectBypass = viaDirectBypass
    )
  }

  fun blockerForMissingDirectCreds(creds: LocalBinanceCredentials?, workerError: String): ModulesAccountSummaryDto {
    val reason = when {
      creds == null -> "Worker blocked by Binance WAF (HTTP 403). Save your Binance Mainnet trading-only API key in Binance Connection to enable encrypted direct device execution."
      !creds.environment.equals("MAINNET", ignoreCase = true) -> "AI Quick & Signal Trading require Binance MAINNET. Your Device Keystore currently holds a TESTNET key — update it to a Mainnet trading-only key in Binance Connection."
      else -> workerError.ifBlank { "Unable to reach Binance Mainnet." }
    }
    return ModulesAccountSummaryDto(
      connected = false,
      environment = creds?.environment ?: "NONE",
      isMainnet = creds?.environment.equals("MAINNET", ignoreCase = true),
      futuresEnabled = false,
      spotEnabled = false,
      withdrawalsDisabled = true,
      blockerReason = reason,
      syncedAtMs = System.currentTimeMillis(),
      viaDirectBypass = false
    )
  }
}

/**
 * Per-user, per-module persistent ledger for real verified Binance Mainnet positions/trades
 * executed via the encrypted Device Keystore direct bypass when Cloudflare Worker hits WAF HTTP 403.
 * Never stores API secrets and never creates simulated fills.
 */
private class DirectModuleLedger(
  context: Context,
  userId: String,
  private val module: String
) {
  private val safeUid = userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
  private val prefs = context.applicationContext.getSharedPreferences(
    "nemotrade_real_direct_ledger_${safeUid}_$module",
    Context.MODE_PRIVATE
  )
  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val adapter = moshi.adapter(ModuleStateDto::class.java)

  fun load(): ModuleStateDto {
    val raw = prefs.getString("state_json", null)?.trim().orEmpty()
    if (raw.isBlank()) {
      return ModuleStateDto(
        module = module,
        riskConfig = ModuleRiskConfigDto(
          maxTradeAmountUsdt = 100.0,
          maxDailyLossUsdt = 100.0,
          leverage = 5,
          marginType = "ISOLATED",
          maxOpenPositions = if (module == "QUICK") 1 else 3,
          cooldownSeconds = if (module == "QUICK") 20 else 300
        )
      )
    }
    return runCatching { adapter.fromJson(raw) }.getOrNull() ?: ModuleStateDto(module = module)
  }

  fun save(state: ModuleStateDto) {
    val trimmed = state.copy(
      module = module,
      closedTrades = state.closedTrades.take(200),
      notifications = state.notifications.take(100),
      auditLog = state.auditLog.take(250),
      stats = RealModulesDirectMath.computeStats(state.closedTrades)
    )
    runCatching {
      prefs.edit().putString("state_json", adapter.toJson(trimmed)).apply()
    }
  }
}

/**
 * Unified real-money gateway for AI Quick Trading and AI Signal Trading.
 * 1. Tries Cloudflare Worker backend first.
 * 2. When Worker egress IP is blocked by Binance Edge WAF (HTTP 403/451/502/503), transparently
 *    routes REAL Binance Mainnet requests directly from the device using encrypted Android Keystore
 *    credentials (AES-256-GCM) via [DirectBinanceFuturesClient].
 * 3. Caches Worker Edge-block state for 60s so timed closes and entries stay responsive.
 * 4. Strictly enforces MAINNET-only, withdrawals-disabled, max-1 Quick position, daily loss limits,
 *    duplicate/cooldown prevention, and exact Binance trade fee reconciliation. Zero simulation.
 */
class RealModulesDirectGateway(
  context: Context,
  private val userId: String,
  private val backendClient: RealModulesBackendClient,
  private val secureBinanceVault: SecureBinanceVault,
  private val directBinanceClient: DirectBinanceFuturesClient = DirectBinanceFuturesClient()
) {
  private val quickLedger = DirectModuleLedger(context, userId, "QUICK")
  private val signalLedger = DirectModuleLedger(context, userId, "SIGNAL")
  private val stateMutex = Mutex()

  @Volatile
  private var workerBlockedUntilMs: Long = 0L

  @Volatile
  private var lastDirectVerifyAtMs: Long = 0L

  @Volatile
  private var lastDirectVerifiedWithdrawalsDisabled: Boolean = true

  @Volatile
  private var lastDirectVerifiedFuturesEnabled: Boolean = true

  private fun isWorkerTemporarilySkipped(): Boolean = System.currentTimeMillis() < workerBlockedUntilMs

  private fun markWorkerEdgeBlocked() {
    workerBlockedUntilMs = System.currentTimeMillis() + 60_000L
  }

  private fun markWorkerHealthy() {
    workerBlockedUntilMs = 0L
  }

  /** Cancellation is never converted into a fallback or a Result failure. */
  private fun throwIfCancellation(err: Throwable) {
    if (OrderSafetyPolicy.isCancellation(err)) throw err
  }

  private fun <T> Result<T>.rethrowCancellation(): Result<T> {
    exceptionOrNull()?.let { throwIfCancellation(it) }
    return this
  }

  /**
   * C6 gate for Worker ORDER failures (open/close): returns a failure Result
   * when direct execution is forbidden, or null when fallback may proceed
   * (definitive edge block + MAINNET device key for these LIVE modules).
   */
  private fun <T> orderFallbackGate(err: Throwable): Result<T>? {
    throwIfCancellation(err)
    val deviceEnv = secureBinanceVault.getCredentials(userId)?.environment
    val decision = OrderSafetyPolicy.canFallbackOrderToDirect(err, "LIVE", deviceEnv)
    if (decision.allowed) {
      markWorkerEdgeBlocked()
      return null
    }
    return Result.failure(
      IllegalStateException("${decision.reason} Worker error: ${err.message}", err)
    )
  }

  /**
   * Reconciliation before a direct OPEN (C6): if Binance already shows a
   * position on this symbol, the Worker (or another module) may have opened
   * it; refusing prevents a duplicate/stacked entry.
   */
  private suspend fun assertNoExistingDirectPosition(creds: LocalBinanceCredentials, symbol: String) {
    val account = directBinanceClient.getFuturesAccount(creds.apiKey, creds.apiSecret, "MAINNET")
    val existing = account.positions.firstOrNull {
      it.symbol.equals(symbol, ignoreCase = true) && kotlin.math.abs(it.positionAmt) > 0.0
    }
    if (existing != null) {
      throw IllegalStateException(
        "Direct entry refused: Binance already shows an open ${existing.symbol} ${existing.positionSide} " +
          "position (qty=${existing.positionAmt}). Reconcile it before opening another; " +
          "this prevents duplicating an order the Worker may already have executed."
      )
    }
  }

  private fun requireMainnetDirectCreds(workerReason: String): LocalBinanceCredentials {
    val creds = secureBinanceVault.getCredentials(userId)
      ?: throw IllegalStateException(
        "Worker blocked by Binance WAF (HTTP 403). Save your Binance Mainnet trading-only API key in Binance Connection to execute directly from your device."
      )
    if (!creds.environment.equals("MAINNET", ignoreCase = true)) {
      throw IllegalStateException(
        "Real-money modules require Binance MAINNET. Your Device Keystore currently holds a ${creds.environment} key — update it in Binance Connection."
      )
    }
    return creds
  }

  private suspend fun fetchDirectAccountSummary(creds: LocalBinanceCredentials): ModulesAccountSummaryDto {
    val now = System.currentTimeMillis()
    val shouldFullVerify = (now - lastDirectVerifyAtMs) > 120_000L
    val account = if (shouldFullVerify) {
      val verified = directBinanceClient.verifyAndGetAccount(creds.apiKey, creds.apiSecret, "MAINNET")
      lastDirectVerifyAtMs = now
      val futAcc = verified.futuresAccount ?: directBinanceClient.getFuturesAccount(creds.apiKey, creds.apiSecret, "MAINNET")
      lastDirectVerifiedWithdrawalsDisabled = verified.restrictions?.withdrawalsDisabled ?: true
      lastDirectVerifiedFuturesEnabled = verified.restrictions?.futuresEnabled ?: futAcc.canTrade
      futAcc
    } else {
      directBinanceClient.getFuturesAccount(creds.apiKey, creds.apiSecret, "MAINNET")
    }
    return RealModulesDirectMath.buildAccountSummary(
      futuresAccount = account,
      withdrawalsDisabled = lastDirectVerifiedWithdrawalsDisabled,
      futuresEnabled = lastDirectVerifiedFuturesEnabled,
      nowMs = now,
      viaDirectBypass = true
    )
  }

  private fun ledgerFor(module: String): DirectModuleLedger =
    if (module.equals("SIGNAL", ignoreCase = true)) signalLedger else quickLedger

  private fun moduleDisplayName(module: String): String =
    if (module.equals("SIGNAL", ignoreCase = true)) "AI Signal Trading" else "AI Quick Trading"

  private fun appendAudit(
    state: ModuleStateDto,
    action: String,
    symbol: String,
    side: String,
    status: String,
    orderId: String? = null,
    clientOrderId: String? = null,
    detail: String
  ): ModuleStateDto {
    val entry = ModuleAuditEntryDto(
      id = UUID.randomUUID().toString(),
      module = state.module,
      action = action,
      symbol = symbol,
      side = side,
      status = status,
      orderId = orderId,
      clientOrderId = clientOrderId,
      detail = detail,
      timestampMs = System.currentTimeMillis()
    )
    return state.copy(auditLog = (listOf(entry) + state.auditLog).take(250))
  }

  private fun appendNotification(
    state: ModuleStateDto,
    eventType: String,
    symbol: String,
    direction: String,
    entryPrice: Double,
    tradeAmountUsdt: Double,
    orderStatus: String,
    title: String,
    body: String
  ): ModuleStateDto {
    val notif = ModuleNotificationDto(
      id = UUID.randomUUID().toString(),
      module = state.module,
      eventType = eventType,
      symbol = symbol,
      direction = direction,
      entryPrice = entryPrice,
      tradeAmountUsdt = tradeAmountUsdt,
      orderStatus = orderStatus,
      title = title,
      body = body,
      createdAtMs = System.currentTimeMillis(),
      acknowledged = false
    )
    return state.copy(notifications = (listOf(notif) + state.notifications).take(100))
  }

  suspend fun fetchAccount(): Result<ModulesAccountSummaryDto> {
    var workerErrMsg = ""
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = backendClient.fetchAccount()
      if (workerRes.isSuccess) {
        val acc = workerRes.getOrThrow()
        if (!RealModulesDirectMath.isEdgeBlockedMessage(acc.blockerReason)) {
          markWorkerHealthy()
          return Result.success(acc)
        }
        workerErrMsg = acc.blockerReason.orEmpty()
        markWorkerEdgeBlocked()
      } else {
        val err = workerRes.exceptionOrNull()!!
        throwIfCancellation(err)
        workerErrMsg = err.message.orEmpty()
        if (!RealModulesDirectMath.shouldFallbackToDirect(err)) {
          return Result.failure(err)
        }
        markWorkerEdgeBlocked()
      }
    }

    val creds = secureBinanceVault.getCredentials(userId)
    if (creds == null || !creds.environment.equals("MAINNET", ignoreCase = true)) {
      return Result.success(RealModulesDirectMath.blockerForMissingDirectCreds(creds, workerErrMsg))
    }
    return runCatching { fetchDirectAccountSummary(creds) }
  }

  suspend fun fetchState(): Result<ModulesStateResponseDto> {
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = backendClient.fetchState()
      if (workerRes.isSuccess) {
        return workerRes
      }
      val err = workerRes.exceptionOrNull()
      if (err != null) throwIfCancellation(err)
      if (err != null && RealModulesDirectMath.shouldFallbackToDirect(err)) {
        markWorkerEdgeBlocked()
      }
    }
    return stateMutex.withLock {
      Result.success(
        ModulesStateResponseDto(
          quick = quickLedger.load(),
          signal = signalLedger.load(),
          syncedAtMs = System.currentTimeMillis()
        )
      )
    }
  }

  suspend fun syncQuick(): Result<ModuleStateDto> = syncModuleInternal("QUICK")

  suspend fun syncSignal(): Result<ModuleStateDto> = syncModuleInternal("SIGNAL")

  private suspend fun syncModuleInternal(module: String): Result<ModuleStateDto> {
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = if (module == "SIGNAL") backendClient.syncSignal() else backendClient.syncQuick()
      if (workerRes.isSuccess) {
        markWorkerHealthy()
        return workerRes
      }
      val err = workerRes.exceptionOrNull()!!
      throwIfCancellation(err)
      if (!RealModulesDirectMath.shouldFallbackToDirect(err)) {
        return Result.failure(err)
      }
      markWorkerEdgeBlocked()
    }

    val creds = secureBinanceVault.getCredentials(userId)
    val ledger = ledgerFor(module)
    if (creds == null || !creds.environment.equals("MAINNET", ignoreCase = true)) {
      return stateMutex.withLock { Result.success(ledger.load()) }
    }

    return runCatching {
      val account = directBinanceClient.getFuturesAccount(creds.apiKey, creds.apiSecret, "MAINNET")
      val now = System.currentTimeMillis()
      val openOrdersAll = runCatching {
        directBinanceClient.getOpenOrders(creds.apiKey, creds.apiSecret, "MAINNET")
      }.getOrDefault(emptyList())

      val expiredToClose = mutableListOf<ModulePositionDto>()
      val reconciledState = stateMutex.withLock {
        var st = ledger.load()
        val livePositions = account.positions.filter { abs(it.positionAmt) > 0.0 }
        val kept = mutableListOf<ModulePositionDto>()
        val closedTrades = st.closedTrades.toMutableList()

        for (pos in st.activePositions) {
          val live = livePositions.firstOrNull {
            it.symbol.equals(pos.symbol, ignoreCase = true) &&
              ((pos.side == "LONG" && it.positionAmt > 0.0) || (pos.side == "SHORT" && it.positionAmt < 0.0) || it.positionSide.equals(pos.side, ignoreCase = true))
          }
          if (live == null) {
            val recentTrades = runCatching {
              directBinanceClient.getAccountTrades(creds.apiKey, creds.apiSecret, "MAINNET", pos.symbol, 40)
            }.getOrDefault(emptyList())
            val closingTrades = recentTrades.filter {
              it.time >= pos.openedAtMs && it.orderId != pos.openOrderId &&
                ((pos.side == "LONG" && !it.isBuyer) || (pos.side == "SHORT" && it.isBuyer))
            }
            val totalQty = closingTrades.sumOf { it.qty }
            val exitPrice = if (totalQty > 0.0) {
              closingTrades.sumOf { it.price * it.qty } / totalQty
            } else {
              pos.lastMarkPrice.takeIf { it > 0.0 } ?: pos.entryPrice
            }
            val closeOrderId = closingTrades.lastOrNull()?.orderId ?: "EXCHANGE_CLOSED"
            val exitReason = inferExitReason(pos, exitPrice)
            val entryNotional = pos.entryPrice * pos.quantity
            val exitNotional = exitPrice * pos.quantity
            val gross = RealModulesDirectMath.computeGrossPnl(pos.side, pos.entryPrice, exitPrice, pos.quantity)
            val exactFee = RealModulesDirectMath.extractFeeUsdtForOrders(
              recentTrades,
              closingTrades.map { it.orderId }.toSet() + pos.openOrderId,
              exitPrice
            )
            val feeUsdt = exactFee ?: RealModulesDirectMath.estimateTakerFeeUsdt(entryNotional, exitNotional)
            val feeSource = if (exactFee != null) "BINANCE_EXACT" else "ESTIMATED_TAKER"
            val netPnl = gross - feeUsdt
            val invested = pos.initialMarginUsdt.takeIf { it > 0.0 } ?: (entryNotional / max(1, pos.leverage))
            val pnlPct = if (invested > 0.0) (netPnl / invested) * 100.0 else 0.0
            val resultLabel = when {
              netPnl > 0.0001 -> "WIN"
              netPnl < -0.0001 -> "LOSS"
              else -> "BREAK_EVEN"
            }
            val trade = ModuleClosedTradeDto(
              id = pos.id,
              module = module,
              symbol = pos.symbol,
              side = pos.side,
              result = resultLabel,
              leverage = pos.leverage,
              entryPrice = pos.entryPrice,
              exitPrice = exitPrice,
              investedAmountUsdt = invested,
              notionalUsdt = entryNotional,
              quantity = pos.quantity,
              grossPnlUsdt = gross,
              tradingFeesUsdt = feeUsdt,
              feeSource = feeSource,
              netRealizedPnlUsdt = netPnl,
              pnlPct = pnlPct,
              durationMs = max(0L, now - pos.openedAtMs),
              openedAtMs = pos.openedAtMs,
              closedAtMs = now,
              aiEntryReason = pos.entryReason,
              exitReason = exitReason,
              openOrderId = pos.openOrderId,
              closeOrderId = closeOrderId,
              environment = "MAINNET"
            )
            closedTrades.add(0, trade)
            val sign = if (netPnl >= 0.0) "+" else ""
            val eventType = when {
              exitReason.contains("Stop Loss", true) -> "STOP_LOSS_TRIGGERED"
              exitReason.contains("Take Profit", true) -> "TAKE_PROFIT_TRIGGERED"
              else -> "POSITION_CLOSED"
            }
            st = appendNotification(
              state = st,
              eventType = eventType,
              symbol = pos.symbol,
              direction = pos.side,
              entryPrice = pos.entryPrice,
              tradeAmountUsdt = invested,
              orderStatus = "CLOSED",
              title = "${moduleDisplayName(module)} • $resultLabel ${pos.symbol} ($exitReason)",
              body = "${pos.side} • Entry ${formatCryptoPrice(pos.entryPrice)} → Exit ${formatCryptoPrice(exitPrice)} • Net $sign$${"%.2f".format(netPnl)} (${"%.2f".format(pnlPct)}%) • Fees $${"%.4f".format(feeUsdt)} • Status CLOSED"
            )
            st = appendAudit(
              state = st,
              action = "EXCHANGE_CLOSE_SYNC",
              symbol = pos.symbol,
              side = pos.side,
              status = resultLabel,
              orderId = closeOrderId,
              detail = "$exitReason | net=$sign${"%.4f".format(netPnl)} fees=${"%.4f".format(feeUsdt)} ($feeSource)"
            )
          } else {
            val mark = live.markPrice.takeIf { it > 0.0 } ?: pos.lastMarkPrice
            val symOrders = openOrdersAll.filter { it.symbol.equals(pos.symbol, ignoreCase = true) }
            val slVerified = pos.stopLossVerified || symOrders.any { it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true) }
            val tpVerified = pos.takeProfitVerified || symOrders.any { it.type.contains("TAKE_PROFIT", true) }
            if (slVerified || tpVerified) {
              secureBinanceVault.recordBracketVerification(userId, slVerified, tpVerified, now)
            }
            val updated = pos.copy(
              lastMarkPrice = mark,
              lastUnrealizedPnlUsdt = live.unrealizedProfit,
              stopLossVerified = slVerified,
              takeProfitVerified = tpVerified,
              lastSyncedAtMs = now
            )
            kept.add(updated)
            if (module == "QUICK" && updated.expiresAtMs != null && now >= updated.expiresAtMs) {
              expiredToClose.add(updated)
            }
          }
        }

        val updatedState = st.copy(
          activePositions = kept,
          closedTrades = closedTrades.take(200),
          stats = RealModulesDirectMath.computeStats(closedTrades, now),
          lastSyncAtMs = now
        )
        ledger.save(updatedState)
        updatedState
      }

      var finalState = reconciledState
      for (exp in expiredToClose) {
        val closedRes = closeDirectPosition(creds, module, exp.id, "Timer Expired (${exp.durationMinutes ?: 1}m)")
        closedRes.onSuccess { finalState = it.state }
      }
      finalState
    }
  }

  private fun inferExitReason(pos: ModulePositionDto, exitPrice: Double): String {
    if (pos.stopLoss > 0.0 && exitPrice > 0.0) {
      val hitSl = if (pos.side == "LONG") exitPrice <= pos.stopLoss * 1.003 else exitPrice >= pos.stopLoss * 0.997
      if (hitSl) return "Stop Loss Triggered"
    }
    if (pos.takeProfit > 0.0 && exitPrice > 0.0) {
      val hitTp = if (pos.side == "LONG") exitPrice >= pos.takeProfit * 0.997 else exitPrice <= pos.takeProfit * 1.003
      if (hitTp) return "Take Profit Triggered"
    }
    return "Closed on Binance"
  }

  suspend fun openQuick(req: OpenQuickModuleRequest): Result<ModuleOpenResponseDto> {
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = backendClient.openQuick(req)
      if (workerRes.isSuccess) {
        markWorkerHealthy()
        return workerRes
      }
      val err = workerRes.exceptionOrNull()!!
      orderFallbackGate<ModuleOpenResponseDto>(err)?.let { return it }
    }

    return runCatching {
      val creds = requireMainnetDirectCreds("Worker Edge WAF HTTP 403")
      assertNoExistingDirectPosition(creds, req.symbol.uppercase())
      val account = fetchDirectAccountSummary(creds)
      account.blockerReason?.let { throw IllegalStateException(it) }

      val preState = stateMutex.withLock { quickLedger.load() }
      if (preState.activePositions.isNotEmpty()) {
        throw IllegalStateException("Only ONE active AI Quick Trading position is allowed at a time. Close the current position first.")
      }
      val maxTrade = max(1.0, preState.riskConfig.maxTradeAmountUsdt)
      if (req.amountUsdt < 1.0 || req.amountUsdt > maxTrade) {
        throw IllegalStateException("Trade amount must be between $1.00 and $${"%.2f".format(maxTrade)}.")
      }
      // Small-balance support: a configured amount below the Binance minimum
      // notional (e.g. $4.50) executes at the minimum (~$5) instead of being
      // rejected, provided margin+fees fit the available balance. The direct
      // client still enforces the exact symbol filters before sending.
      val effectiveNotionalUsdt = max(req.amountUsdt, 5.0)
      if (effectiveNotionalUsdt > maxTrade) {
        throw IllegalStateException(
          "Effective order notional $${"%.2f".format(effectiveNotionalUsdt)} (Binance minimum) exceeds max trade $${"%.2f".format(maxTrade)}."
        )
      }
      if (preState.stats.todayRealizedPnlUsdt <= -preState.riskConfig.maxDailyLossUsdt) {
        throw IllegalStateException("Daily loss limit reached ($${"%.2f".format(preState.riskConfig.maxDailyLossUsdt)}). Trading paused for today.")
      }
      val lev = req.leverage.coerceIn(1, 20)
      val requiredMargin = effectiveNotionalUsdt / lev.toDouble() + effectiveNotionalUsdt * 0.001
      if (requiredMargin > account.availableUsdt) {
        throw IllegalStateException("Insufficient Binance Mainnet margin+fees. Required $${"%.2f".format(requiredMargin)}, available $${"%.2f".format(account.availableUsdt)}.")
      }

      val posSide = if (req.direction.equals("DOWN", ignoreCase = true) || req.direction.equals("SHORT", ignoreCase = true)) "SHORT" else "LONG"
      val binanceSide = if (posSide == "SHORT") "SELL" else "BUY"
      val placed = directBinanceClient.placeFuturesOrder(
        apiKey = creds.apiKey,
        apiSecret = creds.apiSecret,
        env = "MAINNET",
        req = BinanceSpotOrderRequest(
          symbol = req.symbol.uppercase(),
          side = binanceSide,
          type = "MARKET",
          notionalUsdt = effectiveNotionalUsdt,
          marketCategory = "FUTURES",
          leverage = lev,
          noLeverageMode = lev == 1,
          marginType = "ISOLATED",
          reduceOnly = false,
          clientOrderId = req.clientOrderId
        )
      )
      val ord = placed.order
      val now = System.currentTimeMillis()
      val fillPrice = ord.avgFillPrice.takeIf { it > 0.0 } ?: ord.price
      val qty = ord.executedQty.takeIf { it > 0.0 } ?: ord.origQty
      val notional = ord.cummulativeQuoteQty.takeIf { it > 0.0 } ?: (fillPrice * qty)
      val marginUsed = (notional / lev.toDouble()).coerceAtLeast(0.01)
      val durationMin = req.durationMinutes.coerceIn(1, 60)

      val position = ModulePositionDto(
        id = UUID.randomUUID().toString(),
        module = "QUICK",
        symbol = req.symbol.uppercase(),
        side = posSide,
        leverage = lev,
        marginType = ord.effectiveMarginType.ifBlank { "ISOLATED" },
        orderStatus = ord.status.ifBlank { "OPEN" },
        openOrderId = ord.orderId,
        clientOrderId = req.clientOrderId,
        entryPrice = fillPrice,
        lastMarkPrice = fillPrice,
        quantity = qty,
        notionalUsdt = notional,
        initialMarginUsdt = marginUsed,
        entryFeeUsdt = ord.commissionTotal,
        lastUnrealizedPnlUsdt = 0.0,
        durationMinutes = durationMin,
        openedAtMs = now,
        expiresAtMs = now + durationMin * 60_000L,
        entryReason = req.entryReason,
        aiConfidence = req.aiConfidence,
        environment = "MAINNET",
        lastSyncedAtMs = now
      )

      val nextState = stateMutex.withLock {
        var st = quickLedger.load()
        st = st.copy(activePositions = listOf(position), lastSyncAtMs = now)
        st = appendNotification(
          state = st,
          eventType = "ORDER_OPENED",
          symbol = position.symbol,
          direction = position.side,
          entryPrice = position.entryPrice,
          tradeAmountUsdt = position.notionalUsdt,
          orderStatus = position.orderStatus,
          title = "AI Quick Trading • ${position.side} ${position.symbol} Opened",
          body = "Direct Mainnet • Amount $${"%.2f".format(position.notionalUsdt)} • Entry ${formatCryptoPrice(position.entryPrice)} • ${durationMin}m expiry • Order #${position.openOrderId}"
        )
        st = appendAudit(
          state = st,
          action = "OPEN_DIRECT_MAINNET",
          symbol = position.symbol,
          side = position.side,
          status = position.orderStatus,
          orderId = position.openOrderId,
          clientOrderId = req.clientOrderId,
          detail = "Qty=$qty @ ${formatCryptoPrice(fillPrice)} lev=${lev}x dur=${durationMin}m (Direct Keystore bypass)"
        )
        quickLedger.save(st)
        st
      }
      ModuleOpenResponseDto(position = position, state = nextState)
    }.rethrowCancellation()
  }

  suspend fun closeQuick(positionId: String?, reason: String): Result<ModuleCloseResponseDto> {
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = backendClient.closeQuick(positionId, reason)
      if (workerRes.isSuccess) {
        markWorkerHealthy()
        return workerRes
      }
      val err = workerRes.exceptionOrNull()!!
      orderFallbackGate<ModuleCloseResponseDto>(err)?.let { return it }
    }
    return runCatching {
      val creds = requireMainnetDirectCreds("Worker Edge WAF HTTP 403")
      closeDirectPosition(creds, "QUICK", positionId, reason).getOrThrow()
    }.rethrowCancellation()
  }

  suspend fun openSignal(req: OpenSignalModuleRequest): Result<ModuleOpenResponseDto> {
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = backendClient.openSignal(req)
      if (workerRes.isSuccess) {
        markWorkerHealthy()
        return workerRes
      }
      val err = workerRes.exceptionOrNull()!!
      orderFallbackGate<ModuleOpenResponseDto>(err)?.let { return it }
    }

    return runCatching {
      // C3: autonomous Signal entries require a valid stop-loss up front.
      if (!req.stopLoss.isFinite() || req.stopLoss <= 0.0) {
        throw IllegalStateException("Signal entry refused: a valid Stop Loss is required (got ${req.stopLoss}).")
      }
      val creds = requireMainnetDirectCreds("Worker Edge WAF HTTP 403")
      assertNoExistingDirectPosition(creds, req.symbol.uppercase())
      val account = fetchDirectAccountSummary(creds)
      account.blockerReason?.let { throw IllegalStateException(it) }

      val cleanSym = req.symbol.uppercase()
      val preState = stateMutex.withLock { signalLedger.load() }
      if (preState.activePositions.any { it.symbol.equals(cleanSym, ignoreCase = true) }) {
        throw IllegalStateException("Duplicate blocked: $cleanSym already has an active Signal Trading position.")
      }
      if (preState.activePositions.size >= preState.riskConfig.maxOpenPositions.coerceIn(1, 10)) {
        throw IllegalStateException("Max open Signal Trading positions (${preState.riskConfig.maxOpenPositions}) reached.")
      }
      val maxTrade = max(5.0, preState.riskConfig.maxTradeAmountUsdt)
      if (req.amountUsdt < 5.0 || req.amountUsdt > maxTrade) {
        throw IllegalStateException("Trade amount must be between $5.00 and $${"%.2f".format(maxTrade)}.")
      }
      if (preState.stats.todayRealizedPnlUsdt <= -preState.riskConfig.maxDailyLossUsdt) {
        throw IllegalStateException("Daily loss limit reached ($${"%.2f".format(preState.riskConfig.maxDailyLossUsdt)}). Trading paused for today.")
      }
      val lev = req.leverage.coerceIn(1, 20)
      val requiredMargin = req.amountUsdt / lev.toDouble()
      if (requiredMargin > account.availableUsdt) {
        throw IllegalStateException("Insufficient Binance Mainnet margin. Required $${"%.2f".format(requiredMargin)}, available $${"%.2f".format(account.availableUsdt)}.")
      }

      val posSide = if (req.side.equals("SHORT", ignoreCase = true) || req.side.equals("SELL", ignoreCase = true)) "SHORT" else "LONG"
      val binanceSide = if (posSide == "SHORT") "SELL" else "BUY"
      val placed = directBinanceClient.placeFuturesOrder(
        apiKey = creds.apiKey,
        apiSecret = creds.apiSecret,
        env = "MAINNET",
        req = BinanceSpotOrderRequest(
          symbol = cleanSym,
          side = binanceSide,
          type = "MARKET",
          notionalUsdt = req.amountUsdt,
          stopLoss = req.stopLoss.takeIf { it > 0.0 },
          takeProfit = req.takeProfit.takeIf { it > 0.0 },
          marketCategory = "FUTURES",
          leverage = lev,
          noLeverageMode = lev == 1,
          marginType = "ISOLATED",
          reduceOnly = false,
          clientOrderId = req.clientOrderId
        ),
        requireStopLoss = true
      )
      val ord = placed.order
      val now = System.currentTimeMillis()
      secureBinanceVault.recordBracketVerification(userId, ord.stopLossVerified, ord.takeProfitVerified, now)

      val fillPrice = ord.avgFillPrice.takeIf { it > 0.0 } ?: ord.price
      val qty = ord.executedQty.takeIf { it > 0.0 } ?: ord.origQty
      val notional = ord.cummulativeQuoteQty.takeIf { it > 0.0 } ?: (fillPrice * qty)
      val marginUsed = (notional / lev.toDouble()).coerceAtLeast(0.01)

      val position = ModulePositionDto(
        id = UUID.randomUUID().toString(),
        module = "SIGNAL",
        symbol = cleanSym,
        side = posSide,
        leverage = lev,
        marginType = ord.effectiveMarginType.ifBlank { "ISOLATED" },
        orderStatus = ord.status.ifBlank { "OPEN" },
        openOrderId = ord.orderId,
        clientOrderId = req.clientOrderId,
        entryPrice = fillPrice,
        lastMarkPrice = fillPrice,
        quantity = qty,
        notionalUsdt = notional,
        initialMarginUsdt = marginUsed,
        entryFeeUsdt = ord.commissionTotal,
        lastUnrealizedPnlUsdt = 0.0,
        stopLoss = req.stopLoss,
        takeProfit = req.takeProfit,
        stopLossOrderId = ord.stopLossOrderId,
        takeProfitOrderId = ord.takeProfitOrderId,
        stopLossVerified = ord.stopLossVerified,
        takeProfitVerified = ord.takeProfitVerified,
        openedAtMs = now,
        entryReason = req.entryReason,
        aiConfidence = req.aiConfidence,
        environment = "MAINNET",
        lastSyncedAtMs = now
      )

      val nextState = stateMutex.withLock {
        var st = signalLedger.load()
        st = st.copy(activePositions = listOf(position) + st.activePositions, lastSyncAtMs = now)
        val slLabel = if (ord.stopLossVerified) "SL ✓" else "SL PENDING"
        val tpLabel = if (ord.takeProfitVerified) "TP ✓" else "TP PENDING"
        st = appendNotification(
          state = st,
          eventType = "ORDER_OPENED",
          symbol = position.symbol,
          direction = position.side,
          entryPrice = position.entryPrice,
          tradeAmountUsdt = position.notionalUsdt,
          orderStatus = position.orderStatus,
          title = "AI Signal Trading • ${position.side} ${position.symbol} Opened",
          body = "Direct Mainnet • Amount $${"%.2f".format(position.notionalUsdt)} • Entry ${formatCryptoPrice(position.entryPrice)} • $slLabel • $tpLabel • Order #${position.openOrderId}"
        )
        st = appendAudit(
          state = st,
          action = "OPEN_DIRECT_MAINNET",
          symbol = position.symbol,
          side = position.side,
          status = position.orderStatus,
          orderId = position.openOrderId,
          clientOrderId = req.clientOrderId,
          detail = "Qty=$qty @ ${formatCryptoPrice(fillPrice)} lev=${lev}x $slLabel $tpLabel${ord.bracketWarning?.let { " [$it]" } ?: ""}"
        )
        signalLedger.save(st)
        st
      }
      ModuleOpenResponseDto(position = position, state = nextState)
    }.rethrowCancellation()
  }

  suspend fun closeSignal(positionId: String, reason: String): Result<ModuleCloseResponseDto> {
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = backendClient.closeSignal(positionId, reason)
      if (workerRes.isSuccess) {
        markWorkerHealthy()
        return workerRes
      }
      val err = workerRes.exceptionOrNull()!!
      orderFallbackGate<ModuleCloseResponseDto>(err)?.let { return it }
    }
    return runCatching {
      val creds = requireMainnetDirectCreds("Worker Edge WAF HTTP 403")
      closeDirectPosition(creds, "SIGNAL", positionId, reason).getOrThrow()
    }.rethrowCancellation()
  }

  private suspend fun closeDirectPosition(
    creds: LocalBinanceCredentials,
    module: String,
    positionId: String?,
    reason: String
  ): Result<ModuleCloseResponseDto> = runCatching {
    val ledger = ledgerFor(module)
    val target = stateMutex.withLock {
      val st = ledger.load()
      if (!positionId.isNullOrBlank()) st.activePositions.firstOrNull { it.id == positionId }
      else st.activePositions.firstOrNull()
    } ?: throw IllegalStateException("Active $module position not found locally.")

    // Cancel any open SL/TP brackets for this position before closing
    target.stopLossOrderId?.takeIf { it.isNotBlank() }?.let { slId ->
      runCatching { directBinanceClient.cancelOrder(creds.apiKey, creds.apiSecret, "MAINNET", target.symbol, slId) }
    }
    target.takeProfitOrderId?.takeIf { it.isNotBlank() }?.let { tpId ->
      runCatching { directBinanceClient.cancelOrder(creds.apiKey, creds.apiSecret, "MAINNET", target.symbol, tpId) }
    }

    val closeSide = if (target.side == "SHORT") "BUY" else "SELL"
    val closeResp = directBinanceClient.placeFuturesOrder(
      apiKey = creds.apiKey,
      apiSecret = creds.apiSecret,
      env = "MAINNET",
      req = BinanceSpotOrderRequest(
        symbol = target.symbol,
        side = closeSide,
        type = "MARKET",
        quantity = target.quantity,
        marketCategory = "FUTURES",
        leverage = target.leverage,
        noLeverageMode = target.leverage == 1,
        marginType = target.marginType,
        reduceOnly = true,
        clientOrderId = OrderSafetyPolicy.resolveClientOrderId(null, "close-${target.id}", "NMCLS")
      )
    )
    val ord = closeResp.order
    val now = System.currentTimeMillis()
    val exitPrice = ord.avgFillPrice.takeIf { it > 0.0 } ?: ord.price.takeIf { it > 0.0 } ?: target.lastMarkPrice
    val qty = ord.executedQty.takeIf { it > 0.0 } ?: target.quantity
    val entryNotional = target.entryPrice * qty
    val exitNotional = exitPrice * qty
    val grossPnl = RealModulesDirectMath.computeGrossPnl(target.side, target.entryPrice, exitPrice, qty)

    val recentTrades = runCatching {
      directBinanceClient.getAccountTrades(creds.apiKey, creds.apiSecret, "MAINNET", target.symbol, 40)
    }.getOrDefault(emptyList())
    val exactFee = RealModulesDirectMath.extractFeeUsdtForOrders(
      recentTrades,
      setOf(target.openOrderId, ord.orderId),
      exitPrice
    )
    val feeUsdt = exactFee ?: (
      if (target.entryFeeUsdt > 0.0 || ord.commissionTotal > 0.0) target.entryFeeUsdt + ord.commissionTotal
      else RealModulesDirectMath.estimateTakerFeeUsdt(entryNotional, exitNotional)
    )
    val feeSource = when {
      exactFee != null -> "BINANCE_EXACT"
      target.entryFeeUsdt > 0.0 && ord.commissionTotal > 0.0 -> "BINANCE_EXACT"
      else -> "ESTIMATED_TAKER"
    }
    val netPnl = grossPnl - feeUsdt
    val invested = target.initialMarginUsdt.takeIf { it > 0.0 } ?: (entryNotional / max(1, target.leverage))
    val pnlPct = if (invested > 0.0) (netPnl / invested) * 100.0 else 0.0
    val resultLabel = when {
      netPnl > 0.0001 -> "WIN"
      netPnl < -0.0001 -> "LOSS"
      else -> "BREAK_EVEN"
    }

    val closedTrade = ModuleClosedTradeDto(
      id = target.id,
      module = module,
      symbol = target.symbol,
      side = target.side,
      result = resultLabel,
      leverage = target.leverage,
      entryPrice = target.entryPrice,
      exitPrice = exitPrice,
      investedAmountUsdt = invested,
      notionalUsdt = entryNotional,
      quantity = qty,
      grossPnlUsdt = grossPnl,
      tradingFeesUsdt = feeUsdt,
      feeSource = feeSource,
      netRealizedPnlUsdt = netPnl,
      pnlPct = pnlPct,
      durationMs = max(0L, now - target.openedAtMs),
      openedAtMs = target.openedAtMs,
      closedAtMs = now,
      aiEntryReason = target.entryReason,
      exitReason = reason,
      openOrderId = target.openOrderId,
      closeOrderId = ord.orderId,
      environment = "MAINNET"
    )

    val nextState = stateMutex.withLock {
      var st = ledger.load()
      val remaining = st.activePositions.filterNot { it.id == target.id }
      val history = (listOf(closedTrade) + st.closedTrades).take(200)
      val sign = if (netPnl >= 0.0) "+" else ""
      val eventType = if (reason.contains("Expired", true)) "POSITION_EXPIRED" else "POSITION_CLOSED"
      st = st.copy(
        activePositions = remaining,
        closedTrades = history,
        stats = RealModulesDirectMath.computeStats(history, now),
        lastSyncAtMs = now
      )
      st = appendNotification(
        state = st,
        eventType = eventType,
        symbol = closedTrade.symbol,
        direction = closedTrade.side,
        entryPrice = closedTrade.entryPrice,
        tradeAmountUsdt = closedTrade.investedAmountUsdt,
        orderStatus = "CLOSED",
        title = "${moduleDisplayName(module)} • $resultLabel ${closedTrade.symbol}",
        body = "${closedTrade.side} • Entry ${formatCryptoPrice(closedTrade.entryPrice)} → Exit ${formatCryptoPrice(exitPrice)} • Net $sign$${"%.2f".format(netPnl)} (${"%.2f".format(pnlPct)}%) • Fees $${"%.4f".format(feeUsdt)} • $reason"
      )
      st = appendAudit(
        state = st,
        action = "CLOSE_DIRECT_MAINNET",
        symbol = closedTrade.symbol,
        side = closedTrade.side,
        status = resultLabel,
        orderId = ord.orderId,
        detail = "$reason | net=$sign${"%.4f".format(netPnl)} fees=${"%.4f".format(feeUsdt)} ($feeSource)"
      )
      ledger.save(st)
      st
    }
    ModuleCloseResponseDto(closedTrade = closedTrade, state = nextState)
  }.rethrowCancellation()

  suspend fun updateQuickConfig(req: UpdateModuleConfigRequest): Result<ModuleStateDto> =
    updateConfigInternal("QUICK", req)

  suspend fun updateSignalConfig(req: UpdateModuleConfigRequest): Result<ModuleStateDto> =
    updateConfigInternal("SIGNAL", req)

  private suspend fun updateConfigInternal(module: String, req: UpdateModuleConfigRequest): Result<ModuleStateDto> {
    val updatedRisk = ModuleRiskConfigDto(
      maxTradeAmountUsdt = req.maxTradeAmountUsdt.coerceAtLeast(1.0),
      maxDailyLossUsdt = req.maxDailyLossUsdt.coerceAtLeast(1.0),
      leverage = req.leverage.coerceIn(1, 20),
      marginType = req.marginType.ifBlank { "ISOLATED" },
      maxOpenPositions = if (module == "QUICK") 1 else req.maxOpenPositions.coerceIn(1, 10),
      cooldownSeconds = req.cooldownSeconds.coerceIn(10, 7200),
      updatedAtMs = System.currentTimeMillis()
    )
    val localState = stateMutex.withLock {
      val ledger = ledgerFor(module)
      val next = ledger.load().copy(riskConfig = updatedRisk)
      ledger.save(next)
      next
    }
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = if (module == "SIGNAL") backendClient.updateSignalConfig(req) else backendClient.updateQuickConfig(req)
      if (workerRes.isSuccess) return workerRes
      val err = workerRes.exceptionOrNull()
      if (err != null) throwIfCancellation(err)
      if (err != null && RealModulesDirectMath.shouldFallbackToDirect(err)) {
        markWorkerEdgeBlocked()
      }
    }
    return Result.success(localState)
  }

  suspend fun ackNotifications(module: String, ids: List<String>): Result<ModuleStateDto> {
    val idSet = ids.toSet()
    val localState = stateMutex.withLock {
      val ledger = ledgerFor(module)
      val st = ledger.load()
      val next = st.copy(
        notifications = st.notifications.map { n -> if (n.id in idSet) n.copy(acknowledged = true) else n }
      )
      ledger.save(next)
      next
    }
    if (!isWorkerTemporarilySkipped()) {
      val workerRes = backendClient.ackNotifications(module, ids)
      if (workerRes.isSuccess) return workerRes
    }
    return Result.success(localState)
  }
}
