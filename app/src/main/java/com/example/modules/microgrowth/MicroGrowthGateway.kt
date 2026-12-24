package com.example.modules.microgrowth

import android.content.Context
import com.example.data.local.LocalBinanceCredentials
import com.example.data.local.SecureBinanceVault
import com.example.data.remote.DirectTradingHalt
import com.example.data.remote.OrderSafetyPolicy
import com.example.modules.common.RealModulesDirectMath
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Isolated persistent local ledger for the AI Micro Capital Growth Engine.
 * Stores ONLY non-secret Spot state, verified orders, closed trades, notifications, audit log, and config.
 * API credentials always stay strictly inside SecureBinanceVault (Android Keystore AES-256-GCM) or Worker secrets.
 */
private class MicroGrowthLedger(
  context: Context,
  userId: String
) {
  private val safeUid = userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
  private val prefs = context.applicationContext.getSharedPreferences(
    "nemotrade_micro_growth_ledger_$safeUid",
    Context.MODE_PRIVATE
  )
  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val adapter = moshi.adapter(MicroGrowthStateDto::class.java)

  fun load(): MicroGrowthStateDto {
    val raw = prefs.getString("state_json", null)?.trim().orEmpty()
    if (raw.isBlank()) return MicroGrowthStateDto()
    val parsed = runCatching { adapter.fromJson(raw) }.getOrNull() ?: MicroGrowthStateDto()
    return parsed.copy(
      stats = MicroGrowthAnalysisEngine.computeStats(parsed.closedTrades, parsed.entryTimestampsMs, parsed.config)
    )
  }

  fun save(state: MicroGrowthStateDto): MicroGrowthStateDto {
    val clampedConfig = state.config.copy(
      maxAllocationPct = state.config.maxAllocationPct.coerceIn(0.10, 0.90),
      targetRiskPct = state.config.targetRiskPct.coerceIn(0.002, 0.02),
      maxRiskPct = state.config.maxRiskPct.coerceIn(0.005, 0.02),
      dailyMaxLossUsdt = state.config.dailyMaxLossUsdt.coerceIn(0.01, 0.09),
      dailyProfitTargetMinUsdt = state.config.dailyProfitTargetMinUsdt.coerceAtLeast(0.05),
      dailyProfitTargetMaxUsdt = state.config.dailyProfitTargetMaxUsdt.coerceAtLeast(0.10),
      maxOpenPositions = 1,
      maxEntriesPerDay = 2,
      minNetRewardRisk = state.config.minNetRewardRisk.coerceAtLeast(1.5)
    )
    val trimmed = state.copy(
      config = clampedConfig,
      closedTrades = state.closedTrades.take(200),
      notifications = state.notifications.take(120),
      auditLog = state.auditLog.take(200),
      entryTimestampsMs = state.entryTimestampsMs.takeLast(60),
      stats = MicroGrowthAnalysisEngine.computeStats(state.closedTrades, state.entryTimestampsMs, clampedConfig)
    )
    runCatching {
      prefs.edit().putString("state_json", adapter.toJson(trimmed)).apply()
    }
    return trimmed
  }
}

/**
 * Worker-first gateway for the AI Micro Capital Growth Engine with encrypted Device Keystore
 * direct Binance Spot MAINNET fallback when Cloudflare Worker hits Edge WAF HTTP 403/451/502/503.
 *
 * Strictly REAL SPOT ONLY — zero Futures, leverage, borrowing, Testnet, or simulation.
 */
class MicroGrowthGateway(
  context: Context,
  private val userId: String,
  private val backendClient: MicroGrowthBackendClient,
  private val secureBinanceVault: SecureBinanceVault,
  private val spotClient: DirectBinanceSpotClient = DirectBinanceSpotClient()
) {
  private val ledger = MicroGrowthLedger(context, userId)
  private val mutex = Mutex()

  @Volatile
  private var workerBlockedUntilMs: Long = 0L

  private fun shouldSkipWorker(): Boolean = System.currentTimeMillis() < workerBlockedUntilMs

  private fun markWorkerBlocked(err: Throwable) {
    if (RealModulesDirectMath.shouldFallbackToDirect(err)) {
      workerBlockedUntilMs = System.currentTimeMillis() + 60_000L
    }
  }

  private fun makeId(prefix: String): String =
    "${prefix}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"

  private fun appendAudit(
    state: MicroGrowthStateDto,
    action: String,
    symbol: String,
    status: String,
    detail: String,
    orderId: String? = null
  ): MicroGrowthStateDto {
    val entry = MicroGrowthAuditEntryDto(
      id = makeId("mga"),
      action = action,
      symbol = symbol,
      status = status,
      orderId = orderId,
      detail = detail,
      timestampMs = System.currentTimeMillis()
    )
    return state.copy(auditLog = listOf(entry) + state.auditLog.take(199))
  }

  private fun appendNotif(
    state: MicroGrowthStateDto,
    eventType: String,
    symbol: String,
    title: String,
    body: String
  ): MicroGrowthStateDto {
    val notif = MicroGrowthNotificationDto(
      id = makeId("mgn"),
      eventType = eventType,
      symbol = symbol,
      title = title,
      body = body,
      createdAtMs = System.currentTimeMillis(),
      acknowledged = false
    )
    return state.copy(notifications = listOf(notif) + state.notifications.take(119))
  }

  private fun loadMainnetDirectCreds(): Pair<LocalBinanceCredentials?, String?> {
    val creds = secureBinanceVault.getCredentials(userId, com.example.data.remote.BinanceEnvironment.MAINNET)
    if (creds == null) {
      return null to "Worker blocked by Binance WAF (HTTP 403). Save your Binance MAINNET Spot trading-only API key in Binance Connection to enable encrypted direct execution."
    }
    if (!creds.environment.equals("MAINNET", ignoreCase = true)) {
      return creds to "AI Micro Capital Growth Engine requires Binance MAINNET Spot only. Device Keystore currently holds a TESTNET key."
    }
    return creds to null
  }

  private fun blockerAccount(creds: LocalBinanceCredentials?, message: String): MicroGrowthAccountSummaryDto {
    return MicroGrowthAccountSummaryDto(
      connected = false,
      environment = creds?.environment ?: "NONE",
      isMainnet = creds?.environment.equals("MAINNET", ignoreCase = true),
      spotEnabled = false,
      withdrawalsDisabled = true,
      canTrade = false,
      blockerReason = message,
      syncedAtMs = System.currentTimeMillis(),
      viaDirectBypass = false
    )
  }

  private fun isWorkerAuthOrConfigMissing(err: Throwable): Boolean {
    val msg = err.message.orEmpty()
    return msg.contains("Configure your Cloudflare Worker URL", ignoreCase = true) ||
      msg.contains("Set Worker Access Token", ignoreCase = true) ||
      msg.contains("Sign in with Google", ignoreCase = true)
  }

  private fun canTryDirectFallback(err: Throwable): Boolean {
    if (OrderSafetyPolicy.isCancellation(err)) return false
    return RealModulesDirectMath.shouldFallbackToDirect(err) || isWorkerAuthOrConfigMissing(err)
  }

  private fun throwIfCancellation(err: Throwable) {
    if (OrderSafetyPolicy.isCancellation(err)) throw err
  }

  private fun <T> Result<T>.rethrowCancellation(): Result<T> {
    exceptionOrNull()?.let { throwIfCancellation(it) }
    return this
  }

  /**
   * C6 gate for Worker ORDER failures (open/close): direct execution only
   * after a definitive edge block (or when the Worker was never configured,
   * so it provably did not execute), with a MAINNET device key. Ambiguous
   * timeout/5xx/502/503 outcomes never fall back.
   */
  private fun <T> orderFallbackGate(err: Throwable): Result<T>? {
    throwIfCancellation(err)
    if (isWorkerAuthOrConfigMissing(err)) return null
    val deviceEnv = secureBinanceVault.getCredentials(userId, com.example.data.remote.BinanceEnvironment.MAINNET)?.environment
    val decision = OrderSafetyPolicy.canFallbackOrderToDirect(err, "LIVE", deviceEnv)
    if (decision.allowed) {
      markWorkerBlocked(err)
      return null
    }
    return Result.failure(
      IllegalStateException("${decision.reason} Worker error: ${err.message}", err)
    )
  }

  suspend fun fetchAccount(): Result<MicroGrowthAccountSummaryDto> {
    if (!shouldSkipWorker()) {
      val workerRes = backendClient.fetchAccount()
      if (workerRes.isSuccess) {
        val acc = workerRes.getOrThrow()
        if (!RealModulesDirectMath.isEdgeBlockedMessage(acc.blockerReason)) {
          return Result.success(acc)
        }
        workerBlockedUntilMs = System.currentTimeMillis() + 60_000L
      } else {
        val err = workerRes.exceptionOrNull()!!
        throwIfCancellation(err)
        markWorkerBlocked(err)
        if (!canTryDirectFallback(err)) return Result.failure(err)
      }
    }
    return fetchAccountDirect()
  }

  private suspend fun fetchAccountDirect(): Result<MicroGrowthAccountSummaryDto> = runCatching {
    val (creds, errMsg) = loadMainnetDirectCreds()
    if (creds == null || errMsg != null) {
      return@runCatching blockerAccount(creds, errMsg ?: "Connect your Binance MAINNET Spot key.")
    }
    val spotAcc = spotClient.getSpotAccount(creds.apiKey, creds.apiSecret)
    val restrictions = spotClient.getApiRestrictions(creds.apiKey, creds.apiSecret)
    val state = mutex.withLock { ledger.load() }

    val usdt = spotAcc.balances.firstOrNull { it.asset.equals("USDT", true) }
    val availableUsdt = usdt?.free ?: 0.0
    val lockedUsdt = usdt?.locked ?: 0.0

    var investedUsdt = 0.0
    val active = state.activePosition
    if (active != null) {
      val posBal = spotAcc.balances.firstOrNull { it.asset.equals(active.baseAsset, true) }
      val heldQty = posBal?.let { it.free + it.locked } ?: active.quantity
      val bidPrice = runCatching { spotClient.getSpotBookTicker(active.symbol).bidPrice }.getOrDefault(active.lastPrice)
      investedUsdt = heldQty * (if (bidPrice > 0.0) bidPrice else active.lastPrice)
    }

    val totalEquity = availableUsdt + lockedUsdt + investedUsdt
    val maxAllocPct = state.config.maxAllocationPct.coerceIn(0.10, 0.90)
    val maxAllocUsdt = availableUsdt * maxAllocPct
    val reserveUsdt = max(0.0, availableUsdt - maxAllocUsdt)
    val spotEnabled = (restrictions.spotTradingEnabled != false) && spotAcc.canTrade
    val withdrawalsDisabled = restrictions.withdrawalsDisabled
    val blocker = when {
      !withdrawalsDisabled -> "Security block: disable withdrawal permissions on your Binance API key."
      !spotEnabled -> "Binance Spot trading permission is disabled on this API key."
      else -> null
    }
    MicroGrowthAccountSummaryDto(
      connected = true,
      environment = "MAINNET",
      isMainnet = true,
      spotEnabled = spotEnabled,
      withdrawalsDisabled = withdrawalsDisabled,
      canTrade = spotAcc.canTrade,
      availableUsdt = availableUsdt,
      lockedUsdt = lockedUsdt,
      investedUsdt = investedUsdt,
      totalEquityUsdt = totalEquity,
      reserveUsdt = reserveUsdt,
      maxAllocationUsdt = maxAllocUsdt,
      makerFeeRate = if (spotAcc.makerCommission > 0) spotAcc.makerCommission / 10_000.0 else 0.001,
      takerFeeRate = if (spotAcc.takerCommission > 0) spotAcc.takerCommission / 10_000.0 else 0.001,
      blockerReason = blocker,
      syncedAtMs = System.currentTimeMillis(),
      viaDirectBypass = true
    )
  }

  suspend fun fetchState(): Result<MicroGrowthStateDto> {
    if (!shouldSkipWorker()) {
      val workerRes = backendClient.fetchState()
      if (workerRes.isSuccess) {
        val st = workerRes.getOrThrow()
        mutex.withLock { ledger.save(st) }
        return Result.success(st)
      } else {
        val err = workerRes.exceptionOrNull()!!
        throwIfCancellation(err)
        markWorkerBlocked(err)
        if (!canTryDirectFallback(err)) return Result.failure(err)
      }
    }
    return Result.success(mutex.withLock { ledger.load() })
  }

  suspend fun updateConfig(req: UpdateMicroGrowthConfigRequest): Result<MicroGrowthStateDto> {
    if (!shouldSkipWorker()) {
      val workerRes = backendClient.updateConfig(req)
      if (workerRes.isSuccess) {
        val st = workerRes.getOrThrow()
        mutex.withLock { ledger.save(st) }
        return Result.success(st)
      } else {
        val err = workerRes.exceptionOrNull()!!
        throwIfCancellation(err)
        markWorkerBlocked(err)
        if (!canTryDirectFallback(err)) return Result.failure(err)
      }
    }
    return mutex.withLock {
      val st = ledger.load()
      val c = st.config
      val nextCfg = c.copy(
        maxAllocationPct = req.maxAllocationPct?.coerceIn(0.10, 0.90) ?: c.maxAllocationPct,
        targetRiskPct = req.targetRiskPct?.coerceIn(0.002, 0.02) ?: c.targetRiskPct,
        maxRiskPct = req.maxRiskPct?.coerceIn(0.005, 0.02) ?: c.maxRiskPct,
        dailyMaxLossUsdt = req.dailyMaxLossUsdt?.coerceIn(0.01, 0.09) ?: c.dailyMaxLossUsdt,
        dailyProfitTargetMinUsdt = req.dailyProfitTargetMinUsdt?.coerceAtLeast(0.05) ?: c.dailyProfitTargetMinUsdt,
        dailyProfitTargetMaxUsdt = req.dailyProfitTargetMaxUsdt?.coerceAtLeast(0.10) ?: c.dailyProfitTargetMaxUsdt,
        maxOpenPositions = 1,
        maxEntriesPerDay = 2,
        minNetRewardRisk = req.minNetRewardRisk?.coerceAtLeast(1.5) ?: c.minNetRewardRisk,
        autoTradeEnabled = req.autoTradeEnabled ?: c.autoTradeEnabled,
        notificationsEnabled = req.notificationsEnabled ?: c.notificationsEnabled,
        updatedAtMs = System.currentTimeMillis()
      )
      Result.success(ledger.save(st.copy(config = nextCfg)))
    }
  }

  suspend fun ackNotifications(ids: List<String>): Result<MicroGrowthStateDto> {
    if (!shouldSkipWorker()) {
      val workerRes = backendClient.ackNotifications(ids)
      if (workerRes.isSuccess) {
        val st = workerRes.getOrThrow()
        mutex.withLock { ledger.save(st) }
        return Result.success(st)
      } else {
        val err = workerRes.exceptionOrNull()!!
        throwIfCancellation(err)
        markWorkerBlocked(err)
        if (!canTryDirectFallback(err)) return Result.failure(err)
      }
    }
    return mutex.withLock {
      val st = ledger.load()
      val idSet = ids.toSet()
      val updated = st.copy(
        notifications = st.notifications.map { n -> if (idSet.isEmpty() || n.id in idSet) n.copy(acknowledged = true) else n }
      )
      Result.success(ledger.save(updated))
    }
  }

  suspend fun open(req: OpenMicroGrowthRequest): Result<MicroGrowthOpenResponseDto> {
    if (!shouldSkipWorker()) {
      val workerRes = backendClient.open(req)
      if (workerRes.isSuccess) {
        val resp = workerRes.getOrThrow()
        mutex.withLock { ledger.save(resp.state) }
        return Result.success(resp)
      } else {
        val err = workerRes.exceptionOrNull()!!
        orderFallbackGate<MicroGrowthOpenResponseDto>(err)?.let { return it }
      }
    }
    return openDirect(req)
  }

  private suspend fun openDirect(req: OpenMicroGrowthRequest): Result<MicroGrowthOpenResponseDto> = runCatching {
    val symbol = req.symbol.trim().uppercase()
    require(symbol.endsWith("USDT")) { "Only Binance Spot USDT pairs are supported." }
    val (creds, credErr) = loadMainnetDirectCreds()
    if (creds == null || credErr != null) throw IllegalStateException(credErr ?: "Binance MAINNET Spot key required.")

    var state = mutex.withLock { ledger.load() }
    if (state.activePosition != null) {
      throw IllegalStateException("Max 1 open position active. Close it before opening another.")
    }
    val account = fetchAccountDirect().getOrThrow()
    if (account.blockerReason != null) throw IllegalStateException(account.blockerReason)

    val filters = spotClient.getSpotExchangeInfo(listOf(symbol)).firstOrNull { it.symbol == symbol }
      ?: throw IllegalStateException("Spot symbol $symbol is not actively trading on Binance.")
    val book = spotClient.getSpotBookTicker(symbol)

    // C6 reconciliation: if Binance already shows open orders or a material
    // base-asset holding for this symbol, the Worker (or a manual trade) may
    // already have bought it; refusing prevents a duplicate buy.
    DirectTradingHalt.checkEntryAllowed("MAINNET")
    val preOpenOrders = spotClient.getSpotOpenOrders(creds.apiKey, creds.apiSecret, symbol)
    if (preOpenOrders.isNotEmpty()) {
      throw IllegalStateException(
        "Direct entry refused: Binance already shows ${preOpenOrders.size} open order(s) on $symbol. " +
          "Reconcile them before opening; this prevents duplicating an order the Worker may already have executed."
      )
    }
    val preSpotAcc = spotClient.getSpotAccount(creds.apiKey, creds.apiSecret)
    val preBase = preSpotAcc.balances.firstOrNull { it.asset.equals(filters.baseAsset, true) }
    val preBaseQty = preBase?.let { it.free + it.locked } ?: 0.0
    if (book.askPrice > 0.0 && preBaseQty * book.askPrice > filters.minNotional) {
      throw IllegalStateException(
        "Direct entry refused: Binance already holds ${filters.baseAsset} worth about " +
          "$${"%.2f".format(preBaseQty * book.askPrice)} while MicroGrowth has no active position. " +
          "Reconcile the holding before opening; this prevents duplicating a Worker buy."
      )
    }
    val stats = MicroGrowthAnalysisEngine.computeStats(state.closedTrades, state.entryTimestampsMs, state.config)

    // Re-validate strict risk, allocation, net profitability & Binance filter rules right before sending order
    val entryAsk = book.askPrice
    val entryBid = book.bidPrice
    if (entryAsk <= 0.0 || entryBid <= 0.0 || entryAsk < entryBid) {
      throw IllegalStateException("Invalid live Spot bid/ask quote for $symbol.")
    }
    if (stats.dailyLossLimitReached || stats.dailyTargetReached || stats.todayEntriesCount >= state.config.maxEntriesPerDay) {
      throw IllegalStateException(stats.tradingHaltedReason ?: "Daily trading cap reached.")
    }
    val maxAllocPct = state.config.maxAllocationPct.coerceIn(0.10, 0.90)
    val maxAllocationUsdt = account.availableUsdt * maxAllocPct
    val targetRiskUsdt = account.totalEquityUsdt * state.config.targetRiskPct.coerceIn(0.002, 0.02)
    val maxRiskUsdt = account.totalEquityUsdt * state.config.maxRiskPct.coerceIn(0.005, 0.02)
    val entryFeeRate = max(0.0, account.takerFeeRate)
    val exitFeeRate = max(0.0, account.makerFeeRate)

    val sl = DirectBinanceSpotClient.roundToStep(req.stopLoss, filters.tickSize)
    val tp = DirectBinanceSpotClient.roundToStep(req.takeProfit, filters.tickSize)
    if (sl <= 0.0 || sl >= entryAsk) throw IllegalStateException("Invalid Stop Loss price (must be below ask).")
    if (tp <= entryAsk) throw IllegalStateException("Invalid Take Profit price (must be above ask).")

    val stopCostPerUnit = max(1e-12, (entryAsk - sl) + entryAsk * (entryFeeRate + exitFeeRate + MicroGrowthAnalysisEngine.ESTIMATED_SLIPPAGE_RATE))
    var qty = min(targetRiskUsdt / stopCostPerUnit, maxAllocationUsdt / (entryAsk * (1.0 + entryFeeRate)))
    if (qty * entryAsk < filters.minNotional) {
      qty = min(maxRiskUsdt / stopCostPerUnit, maxAllocationUsdt / (entryAsk * (1.0 + entryFeeRate)))
    }
    qty = DirectBinanceSpotClient.roundToStep(qty, filters.stepSize)
    if (qty <= 0.0 || qty < filters.minQty) {
      throw IllegalStateException("Calculated qty below Binance minQty (${filters.minQty}) within 2% risk & 90% cap.")
    }
    val plannedNotional = qty * entryAsk
    // C4 (Android part): central single-order cap for direct execution.
    OrderSafetyPolicy.exposureRejection(emptyList(), plannedNotional)
      ?.let { throw IllegalStateException(it) }
    if (plannedNotional < filters.minNotional) {
      throw IllegalStateException("90% alloc ($${"%.2f".format(maxAllocationUsdt)}) or 2% risk qty ($${"%.2f".format(plannedNotional)}) < Binance MIN_NOTIONAL $${"%.2f".format(filters.minNotional)} on $symbol.")
    }
    val grossProfit = max(0.0, (tp - entryAsk) * qty)
    val estEntryFee = plannedNotional * entryFeeRate
    val estExitFee = tp * qty * exitFeeRate
    val spreadCost = max(0.0, entryAsk - entryBid) * qty
    val slippageCost = plannedNotional * MicroGrowthAnalysisEngine.ESTIMATED_SLIPPAGE_RATE * 2.0
    val expectedNetProfit = grossProfit - estEntryFee - estExitFee - spreadCost - slippageCost
    val maxLoss = max(0.0, entryAsk - sl) * qty + estEntryFee + sl * qty * entryFeeRate + spreadCost + slippageCost
    if (maxLoss > maxRiskUsdt * 1.05) {
      throw IllegalStateException("Stop Loss risk ($${"%.4f".format(maxLoss)}) exceeds 2% max risk ($${"%.4f".format(maxRiskUsdt)}).")
    }
    val netRr = if (maxLoss > 0.0) expectedNetProfit / maxLoss else 0.0
    val minRr = state.config.minNetRewardRisk.coerceAtLeast(1.5)
    if (expectedNetProfit <= 0.0 || netRr < minRr) {
      throw IllegalStateException("Trade skipped: expected NET profit $${"%.4f".format(expectedNetProfit)} / NET R:R ${"%.2f".format(netRr)}:1 < ${"%.1f".format(minRr)}:1.")
    }

    val cid = OrderSafetyPolicy.resolveClientOrderId(req.clientOrderId, null, "NMMG")
    val qtyStr = DirectBinanceSpotClient.formatToStep(qty, filters.stepSize)

    val buyResult = try {
      spotClient.placeSpotMarketOrder(creds.apiKey, creds.apiSecret, symbol, "BUY", qtyStr, cid)
    } catch (buyErr: Throwable) {
      // Idempotency safety: inspect origClientOrderId before reporting failure or retrying.
      // This also covers cancellation: if the buy did execute, it is adopted
      // and protected below instead of being abandoned unprotected.
      val recovered = runCatching { spotClient.getSpotOrderByClientId(creds.apiKey, creds.apiSecret, symbol, cid) }.getOrNull()
      if (recovered == null || recovered.executedQty <= 0.0) {
        mutex.withLock {
          state = ledger.load()
          state = appendNotif(state, "API_ERROR", symbol, "Micro Growth • Buy Failed ($symbol)", buyErr.message ?: "Order rejected")
          state = appendAudit(state, "BUY_FAILED", symbol, "FAILED", buyErr.message ?: "Order rejected")
          ledger.save(state)
        }
        if (buyErr is CancellationException) throw buyErr
        throw buyErr
      }
      recovered
    }

    if (buyResult.executedQty <= 0.0) {
      throw IllegalStateException("Spot BUY $symbol did not fill (status=${buyResult.status}).")
    }

    val fillPrice = if (buyResult.cummulativeQuoteQty > 0.0) buyResult.cummulativeQuoteQty / buyResult.executedQty else entryAsk
    val investedUsdt = if (buyResult.cummulativeQuoteQty > 0.0) buyResult.cummulativeQuoteQty else fillPrice * buyResult.executedQty

    // Inspect exact myTrades fill commissions (subtract base-asset fee before placing OCO sell!)
    val buyTrades = runCatching { spotClient.getSpotMyTrades(creds.apiKey, creds.apiSecret, symbol, 20) }
      .getOrDefault(emptyList())
      .filter { it.orderId == buyResult.orderId }
    var baseFeeDeducted = 0.0
    var entryFeeUsdt = 0.0
    var entryFeeAsset = "USDT"
    for (t in buyTrades) {
      entryFeeAsset = t.commissionAsset.ifBlank { entryFeeAsset }
      when {
        t.commissionAsset.equals(filters.baseAsset, true) -> {
          baseFeeDeducted += t.commission
          entryFeeUsdt += t.commission * (if (t.price > 0.0) t.price else fillPrice)
        }
        t.commissionAsset.equals("USDT", true) -> entryFeeUsdt += t.commission
        else -> entryFeeUsdt += t.quoteQty * entryFeeRate
      }
    }
    if (buyTrades.isEmpty()) entryFeeUsdt = estEntryFee
    val sellableQty = DirectBinanceSpotClient.roundToStep(max(0.0, buyResult.executedQty - baseFeeDeducted), filters.stepSize)
    val now = System.currentTimeMillis()

    var ocoOrderListId = -1L
    var slOrderId: String? = null
    var tpOrderId: String? = null
    var slVerified = false
    var tpVerified = false
    var protectionError: String? = null

    // Once the buy has filled, protection / emergency sell must complete
    // even if the calling coroutine is cancelled (C3).
    withContext(NonCancellable) {
    try {
      val oco = spotClient.placeSpotOcoSellOrder(
        apiKey = creds.apiKey,
        apiSecret = creds.apiSecret,
        symbol = symbol,
        quantity = DirectBinanceSpotClient.formatToStep(sellableQty, filters.stepSize),
        takeProfitPrice = DirectBinanceSpotClient.formatToStep(tp, filters.tickSize),
        stopPrice = DirectBinanceSpotClient.formatToStep(sl, filters.tickSize),
        stopLimitPrice = DirectBinanceSpotClient.formatToStep(sl * 0.997, filters.tickSize),
        listClientOrderId = OrderSafetyPolicy.deriveChildClientOrderId(cid, "OCO")
      )
      ocoOrderListId = oco.orderListId
      slOrderId = oco.slOrderId
      tpOrderId = oco.tpOrderId
      val openOrders = runCatching { spotClient.getSpotOpenOrders(creds.apiKey, creds.apiSecret, symbol) }.getOrDefault(emptyList())
      slVerified = openOrders.any { it.type.contains("STOP_LOSS", true) }
      tpVerified = openOrders.any { it.type.contains("LIMIT_MAKER", true) || it.type.equals("LIMIT", true) }
    } catch (ocoErr: Throwable) {
      if (ocoErr is CancellationException) {
        DirectTradingHalt.trip(
          "MAINNET",
          "MicroGrowth buy ${buyResult.orderId} on $symbol filled but protection placement was " +
            "cancelled. The holding may be UNPROTECTED."
        )
        throw ocoErr
      }
      protectionError = ocoErr.message ?: "OCO protective order failed."
      // Fallback single STOP_LOSS_LIMIT so the position is not left exposed
      try {
        val slOnly = spotClient.placeSpotStopLossLimitOrder(
          apiKey = creds.apiKey,
          apiSecret = creds.apiSecret,
          symbol = symbol,
          quantity = DirectBinanceSpotClient.formatToStep(sellableQty, filters.stepSize),
          stopPrice = DirectBinanceSpotClient.formatToStep(sl, filters.tickSize),
          limitPrice = DirectBinanceSpotClient.formatToStep(sl * 0.997, filters.tickSize),
          clientOrderId = OrderSafetyPolicy.deriveChildClientOrderId(cid, "SL")
        )
        slOrderId = slOnly.orderId
        val openOrders = runCatching { spotClient.getSpotOpenOrders(creds.apiKey, creds.apiSecret, symbol) }.getOrDefault(emptyList())
        slVerified = openOrders.any { it.orderId == slOnly.orderId || it.type.contains("STOP_LOSS", true) }
      } catch (slErr: CancellationException) {
        DirectTradingHalt.trip(
          "MAINNET",
          "MicroGrowth buy ${buyResult.orderId} on $symbol filled but stop-loss placement was " +
            "cancelled. The holding may be UNPROTECTED."
        )
        throw slErr
      } catch (slErr: Exception) {
        protectionError = "${protectionError}; SL-only fallback failed: ${slErr.message}"
      }
    }

    // C3: no stop-loss placed at all -> emergency market sell instead of
    // holding an unprotected position with only an alert. If the sell also
    // fails, halt new entries and keep the UNPROTECTED_ALERT position record.
    if (slOrderId.isNullOrBlank() && !slVerified) {
      val emergencySellId = try {
        if (sellableQty <= 0.0) throw IllegalStateException("sellable quantity is zero")
        spotClient.placeSpotMarketOrder(
          creds.apiKey, creds.apiSecret, symbol, "SELL",
          DirectBinanceSpotClient.formatToStep(sellableQty, filters.stepSize),
          OrderSafetyPolicy.deriveChildClientOrderId(cid, "EMG")
        ).orderId
      } catch (emgErr: CancellationException) {
        DirectTradingHalt.trip(
          "MAINNET",
          "MicroGrowth buy ${buyResult.orderId} on $symbol filled without a stop-loss " +
            "($protectionError) and the emergency sell was cancelled. The holding may be UNPROTECTED."
        )
        throw emgErr
      } catch (emgErr: Exception) {
        DirectTradingHalt.trip(
          "MAINNET",
          "MicroGrowth buy ${buyResult.orderId} on $symbol filled without a stop-loss " +
            "($protectionError) and the emergency sell failed: ${emgErr.message}. " +
            "The holding may be UNPROTECTED."
        )
        protectionError = "$protectionError; EMERGENCY SELL FAILED: ${emgErr.message}"
        null
      }
      if (emergencySellId != null) {
        mutex.withLock {
          state = ledger.load()
          state = appendNotif(state, "PROTECTION_FAILED", symbol, "Micro Growth • Emergency Exit ($symbol)",
            "Buy ${buyResult.orderId} filled but no stop-loss could be placed ($protectionError); " +
              "the holding was emergency-sold (order $emergencySellId) instead of being left unprotected.")
          state = appendAudit(state, "EMERGENCY_EXIT", symbol, "CLOSED",
            "SL placement failed ($protectionError); emergency sell order $emergencySellId", buyResult.orderId)
          ledger.save(state)
        }
        throw IllegalStateException(
          "MicroGrowth buy ${buyResult.orderId} on $symbol filled but no stop-loss could be placed " +
            "($protectionError); the holding was emergency-sold (order $emergencySellId) " +
            "instead of being left unprotected."
        )
      }
    }

    }
    val status = when {
      slVerified && tpVerified -> "PROTECTED"
      slVerified -> "OPEN"
      else -> "UNPROTECTED_ALERT"
    }
    val position = MicroGrowthPositionDto(
      id = makeId("mgp"),
      symbol = symbol,
      baseAsset = filters.baseAsset,
      orderStatus = status,
      buyOrderId = buyResult.orderId,
      clientOrderId = cid,
      entryPrice = fillPrice,
      lastPrice = fillPrice,
      quantity = sellableQty,
      investedUsdt = investedUsdt,
      entryFeeUsdt = entryFeeUsdt,
      entryFeeAsset = entryFeeAsset,
      stopLoss = sl,
      takeProfit = tp,
      expectedGrossProfitUsdt = grossProfit,
      expectedFeesUsdt = estEntryFee + estExitFee,
      expectedNetProfitUsdt = expectedNetProfit,
      netRewardRisk = netRr,
      ocoOrderListId = ocoOrderListId,
      slOrderId = slOrderId,
      tpOrderId = tpOrderId,
      slVerified = slVerified,
      tpVerified = tpVerified,
      protectionError = protectionError,
      unrealizedPnlUsdt = 0.0,
      openedAtMs = now,
      entryReason = req.entryReason.ifBlank { "1H bullish + 15M EMA/RSI/MACD/ATR/Volume confirmation" },
      environment = "MAINNET",
      lastSyncedAtMs = now
    )

    val saved = mutex.withLock {
      var st = ledger.load()
      st = st.copy(activePosition = position, entryTimestampsMs = (st.entryTimestampsMs + now).takeLast(60), lastSyncAtMs = now)
      st = appendNotif(st, "BUY_CONFIRMED", symbol, "Micro Growth • Spot BUY Confirmed ($symbol)", "Qty $sellableQty @ $${"%.6f".format(fillPrice)} • Invested $${"%.2f".format(investedUsdt)} • Order #${buyResult.orderId}")
      st = if (slVerified && tpVerified) {
        appendNotif(st, "PROTECTION_PLACED", symbol, "Micro Growth • OCO SL/TP Verified ($symbol)", "SL $$sl • TP $$tp • List #$ocoOrderListId")
      } else {
        appendNotif(st, "PROTECTION_FAILED", symbol, "Micro Growth • Protection Alert ($symbol)", "SL=${if (slVerified) "VERIFIED" else "MISSING"} TP=${if (tpVerified) "VERIFIED" else "MISSING"} • ${protectionError ?: "Verify on Binance immediately."}")
      }
      st = appendAudit(st, "SPOT_BUY_OPENED", symbol, status, "Qty=$sellableQty @ $fillPrice | SL=$sl ($slVerified) TP=$tp ($tpVerified) | expNet=$${"%.4f".format(expectedNetProfit)}", buyResult.orderId)
      ledger.save(st)
    }
    MicroGrowthOpenResponseDto(position = position, state = saved)
  }.rethrowCancellation()

  suspend fun close(reason: String = "Manual Close"): Result<MicroGrowthCloseResponseDto> {
    if (!shouldSkipWorker()) {
      val workerRes = backendClient.close(reason)
      if (workerRes.isSuccess) {
        val resp = workerRes.getOrThrow()
        mutex.withLock { ledger.save(resp.state) }
        return Result.success(resp)
      } else {
        val err = workerRes.exceptionOrNull()!!
        orderFallbackGate<MicroGrowthCloseResponseDto>(err)?.let { return it }
      }
    }
    return closeDirect(reason)
  }

  private suspend fun closeDirect(reason: String): Result<MicroGrowthCloseResponseDto> = runCatching {
    val (creds, credErr) = loadMainnetDirectCreds()
    if (creds == null || credErr != null) throw IllegalStateException(credErr ?: "Binance MAINNET Spot key required.")
    val stateSnapshot = mutex.withLock { ledger.load() }
    val pos = stateSnapshot.activePosition ?: throw IllegalStateException("No active Micro Growth Spot position.")

    // Cancel existing OCO or standalone SL/TP orders first to free locked base balance
    if (pos.ocoOrderListId > 0L) {
      runCatching { spotClient.cancelSpotOrderList(creds.apiKey, creds.apiSecret, pos.symbol, pos.ocoOrderListId) }
    } else {
      pos.slOrderId?.let { runCatching { spotClient.cancelSpotOrder(creds.apiKey, creds.apiSecret, pos.symbol, it) } }
      pos.tpOrderId?.let { runCatching { spotClient.cancelSpotOrder(creds.apiKey, creds.apiSecret, pos.symbol, it) } }
    }

    val spotAcc = spotClient.getSpotAccount(creds.apiKey, creds.apiSecret)
    val filters = spotClient.getSpotExchangeInfo(listOf(pos.symbol)).firstOrNull { it.symbol == pos.symbol }
    val book = runCatching { spotClient.getSpotBookTicker(pos.symbol) }.getOrNull()
    val freeQty = spotAcc.balances.firstOrNull { it.asset.equals(pos.baseAsset, true) }?.free ?: pos.quantity
    val targetQty = min(freeQty, if (pos.quantity > 0.0) pos.quantity else freeQty)
    val sellQty = filters?.let { DirectBinanceSpotClient.roundToStep(targetQty, it.stepSize) } ?: targetQty
    if (sellQty <= 0.0) throw IllegalStateException("No free ${pos.baseAsset} balance available to sell.")
    val qtyStr = filters?.let { DirectBinanceSpotClient.formatToStep(sellQty, it.stepSize) } ?: sellQty.toString()

    val sellRes = spotClient.placeSpotMarketOrder(
      apiKey = creds.apiKey,
      apiSecret = creds.apiSecret,
      symbol = pos.symbol,
      side = "SELL",
      quantity = qtyStr,
      clientOrderId = OrderSafetyPolicy.resolveClientOrderId(null, "close-${pos.id}", "NMMG-CLS")
    )
    val closedTrade = finalizeClosedTradeDirect(
      creds = creds,
      pos = pos,
      sellOrderId = sellRes.orderId,
      executedQty = if (sellRes.executedQty > 0.0) sellRes.executedQty else sellQty,
      exitNotional = if (sellRes.cummulativeQuoteQty > 0.0) sellRes.cummulativeQuoteQty else sellQty * (book?.bidPrice ?: pos.lastPrice),
      exitReason = reason
    )
    val saved = mutex.withLock {
      val st = ledger.load()
      ledger.save(applyClosedTrade(st, closedTrade, "TRADE_CLOSED"))
    }
    MicroGrowthCloseResponseDto(closedTrade = closedTrade, state = saved)
  }.rethrowCancellation()

  private suspend fun finalizeClosedTradeDirect(
    creds: LocalBinanceCredentials,
    pos: MicroGrowthPositionDto,
    sellOrderId: String,
    executedQty: Double,
    exitNotional: Double,
    exitReason: String
  ): MicroGrowthClosedTradeDto {
    val now = System.currentTimeMillis()
    val exitPrice = if (executedQty > 0.0) exitNotional / executedQty else pos.lastPrice
    val sellTrades = runCatching { spotClient.getSpotMyTrades(creds.apiKey, creds.apiSecret, pos.symbol, 40) }
      .getOrDefault(emptyList())
      .filter { it.orderId == sellOrderId }

    var exitFeeUsdt = 0.0
    var feeExact = sellTrades.isNotEmpty()
    for (t in sellTrades) {
      when {
        t.commissionAsset.equals("USDT", true) -> exitFeeUsdt += t.commission
        t.commissionAsset.equals(pos.baseAsset, true) -> exitFeeUsdt += t.commission * (if (t.price > 0.0) t.price else exitPrice)
        else -> {
          feeExact = false
          exitFeeUsdt += t.quoteQty * 0.001
        }
      }
    }
    if (sellTrades.isEmpty()) exitFeeUsdt = exitNotional * 0.001

    val totalFees = pos.entryFeeUsdt + exitFeeUsdt
    val grossPnl = exitNotional - pos.investedUsdt
    val entryFeeInBase = pos.entryFeeAsset.equals(pos.baseAsset, true)
    val netPnl = grossPnl - exitFeeUsdt - (if (entryFeeInBase) 0.0 else pos.entryFeeUsdt)
    val pnlPct = if (pos.investedUsdt > 0.0) (netPnl / pos.investedUsdt) * 100.0 else 0.0
    val result = when {
      netPnl > 0.00001 -> "WIN"
      netPnl < -0.00001 -> "LOSS"
      else -> "BREAK_EVEN"
    }
    return MicroGrowthClosedTradeDto(
      id = pos.id,
      symbol = pos.symbol,
      result = result,
      entryPrice = pos.entryPrice,
      exitPrice = exitPrice,
      quantity = executedQty,
      investedUsdt = pos.investedUsdt,
      exitNotionalUsdt = exitNotional,
      grossPnlUsdt = grossPnl,
      tradingFeesUsdt = totalFees,
      feeSource = if (feeExact) "BINANCE_EXACT" else "ESTIMATED_SPOT",
      netRealizedPnlUsdt = netPnl,
      pnlPct = pnlPct,
      durationMs = max(0L, now - pos.openedAtMs),
      openedAtMs = pos.openedAtMs,
      closedAtMs = now,
      entryReason = pos.entryReason,
      exitReason = exitReason,
      buyOrderId = pos.buyOrderId,
      sellOrderId = sellOrderId,
      ocoOrderListId = pos.ocoOrderListId,
      environment = "MAINNET"
    )
  }

  private fun applyClosedTrade(
    state: MicroGrowthStateDto,
    trade: MicroGrowthClosedTradeDto,
    eventType: String
  ): MicroGrowthStateDto {
    val closedTrades = listOf(trade) + state.closedTrades.take(199)
    val sign = if (trade.netRealizedPnlUsdt >= 0.0) "+" else ""
    var next = state.copy(activePosition = null, closedTrades = closedTrades, lastSyncAtMs = System.currentTimeMillis())
    next = appendNotif(
      next,
      eventType,
      trade.symbol,
      "Micro Growth • ${trade.result} ${trade.symbol} ($sign$${"%.4f".format(trade.netRealizedPnlUsdt)})",
      "${trade.exitReason} • Entry $${"%.6f".format(trade.entryPrice)} → Exit $${"%.6f".format(trade.exitPrice)} • Fees $${"%.4f".format(trade.tradingFeesUsdt)}"
    )
    next = appendAudit(
      next,
      "SPOT_TRADE_CLOSED",
      trade.symbol,
      trade.result,
      "${trade.exitReason} | net=$sign${"%.4f".format(trade.netRealizedPnlUsdt)} fees=${"%.4f".format(trade.tradingFeesUsdt)}",
      trade.sellOrderId
    )
    val stats = MicroGrowthAnalysisEngine.computeStats(closedTrades, next.entryTimestampsMs, next.config)
    if (stats.dailyTargetReached) {
      next = appendNotif(
        next,
        "DAILY_TARGET_REACHED",
        trade.symbol,
        "Micro Growth • Daily Profit Target Reached",
        "Today's net realized PnL is +$${"%.4f".format(stats.todayRealizedNetPnlUsdt)} (target $${"%.2f".format(next.config.dailyProfitTargetMinUsdt)}). Pausing new entries."
      )
    } else if (stats.dailyLossLimitReached) {
      next = appendNotif(
        next,
        "DAILY_LOSS_LIMIT_REACHED",
        trade.symbol,
        "Micro Growth • Daily Loss Limit Reached",
        "Today's net realized PnL is $${"%.4f".format(stats.todayRealizedNetPnlUsdt)} (limit -$${"%.2f".format(abs(next.config.dailyMaxLossUsdt))}). Trading halted until next UTC day."
      )
    }
    return next
  }

  suspend fun sync(): Result<MicroGrowthStateDto> {
    if (!shouldSkipWorker()) {
      val workerRes = backendClient.sync()
      if (workerRes.isSuccess) {
        val st = workerRes.getOrThrow()
        mutex.withLock { ledger.save(st) }
        return Result.success(st)
      } else {
        val err = workerRes.exceptionOrNull()!!
        throwIfCancellation(err)
        markWorkerBlocked(err)
        if (!canTryDirectFallback(err)) return Result.failure(err)
      }
    }
    return syncDirect()
  }

  private suspend fun syncDirect(): Result<MicroGrowthStateDto> = runCatching {
    val stSnapshot = mutex.withLock { ledger.load() }
    val pos = stSnapshot.activePosition ?: return@runCatching stSnapshot
    val (creds, credErr) = loadMainnetDirectCreds()
    if (creds == null || credErr != null) return@runCatching stSnapshot

    val spotAcc = spotClient.getSpotAccount(creds.apiKey, creds.apiSecret)
    val openOrders = runCatching { spotClient.getSpotOpenOrders(creds.apiKey, creds.apiSecret, pos.symbol) }.getOrDefault(emptyList())
    val book = runCatching { spotClient.getSpotBookTicker(pos.symbol) }.getOrNull()
    val bal = spotAcc.balances.firstOrNull { it.asset.equals(pos.baseAsset, true) }
    val heldQty = bal?.let { it.free + it.locked } ?: 0.0
    val markPrice = if (book != null && book.bidPrice > 0.0) book.bidPrice else pos.lastPrice

    // Position closed on Binance (OCO TP/SL triggered or manual Spot sell)
    if (heldQty <= pos.quantity * 0.05 || (heldQty * markPrice < 0.50 && openOrders.isEmpty())) {
      val sellTrades = runCatching { spotClient.getSpotMyTrades(creds.apiKey, creds.apiSecret, pos.symbol, 40) }
        .getOrDefault(emptyList())
        .filter { !it.isBuyer && it.time >= pos.openedAtMs }
      val totalSellQty = sellTrades.sumOf { it.qty }
      val totalSellQuote = sellTrades.sumOf { it.quoteQty }
      val sellOrderId = sellTrades.lastOrNull()?.orderId ?: "OCO_FILLED"
      val avgExit = if (totalSellQty > 0.0) totalSellQuote / totalSellQty else markPrice
      val hitTp = avgExit >= pos.takeProfit * 0.995
      val hitSl = avgExit <= pos.stopLoss * 1.005
      val reason = when {
        hitTp -> "Take Profit (OCO) Triggered"
        hitSl -> "Stop Loss (OCO) Triggered"
        else -> "Closed on Binance Spot"
      }
      val eventType = when {
        hitTp -> "TP_TRIGGERED"
        hitSl -> "SL_TRIGGERED"
        else -> "TRADE_CLOSED"
      }
      val trade = finalizeClosedTradeDirect(
        creds = creds,
        pos = pos,
        sellOrderId = sellOrderId,
        executedQty = if (totalSellQty > 0.0) totalSellQty else pos.quantity,
        exitNotional = if (totalSellQuote > 0.0) totalSellQuote else pos.quantity * avgExit,
        exitReason = reason
      )
      return@runCatching mutex.withLock { ledger.save(applyClosedTrade(ledger.load(), trade, eventType)) }
    }

    val slVerified = openOrders.any { it.type.contains("STOP_LOSS", true) }
    val tpVerified = openOrders.any { it.type.contains("LIMIT_MAKER", true) || it.type.equals("LIMIT", true) }
    val updatedPos = pos.copy(
      lastPrice = markPrice,
      slVerified = slVerified,
      tpVerified = tpVerified,
      orderStatus = when {
        slVerified && tpVerified -> "PROTECTED"
        slVerified -> "OPEN"
        else -> "UNPROTECTED_ALERT"
      },
      unrealizedPnlUsdt = heldQty * markPrice - pos.investedUsdt,
      lastSyncedAtMs = System.currentTimeMillis()
    )
    mutex.withLock {
      val st = ledger.load()
      ledger.save(st.copy(activePosition = updatedPos, lastSyncAtMs = System.currentTimeMillis()))
    }
  }
}
