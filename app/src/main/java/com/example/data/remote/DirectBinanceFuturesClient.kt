package com.example.data.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/** A reduce-only exit is resting on Binance; the position is NOT closed yet. */
class ClosePendingException(
  val symbol: String,
  val orderId: String,
  val limitPrice: Double,
  val executedQty: Double,
  message: String
) : IllegalStateException(message)

class DirectBinanceFuturesClient {

  data class PublicSymbolFilterSummary(
    val symbol: String,
    val stepSize: Double,
    val minQty: Double,
    val maxQty: Double,
    val tickSize: Double,
    val minNotional: Double,
    val contractType: String = "PERPETUAL",
    val status: String = "TRADING",
    val quoteAsset: String = "USDT"
  )

  private data class SymbolFilters(
    val symbol: String,
    val stepSize: Double,
    val minQty: Double,
    val maxQty: Double,
    val tickSize: Double,
    val minNotional: Double,
    val cachedAtMs: Long,
    val multiplierUp: Double = 0.0,
    val multiplierDown: Double = 0.0,
    val marketTakeBound: Double = 0.0
  )

  private data class CachedMode(val enabled: Boolean, val cachedAtMs: Long)
  private data class CachedMaxLeverage(val maxLeverage: Int, val cachedAtMs: Long)

  private val client = OkHttpClient.Builder()
    .dns(NetworkFactory.ipv4FirstDns)
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .callTimeout(14, TimeUnit.SECONDS)
    .build()

  private val serverOffsetMs = ConcurrentHashMap<String, Long>()
  private val lastTimeSyncMs = ConcurrentHashMap<String, Long>()
  private val symbolFilterCache = ConcurrentHashMap<String, SymbolFilters>()
  private val bulkExchangeInfoTimestampMs = ConcurrentHashMap<String, Long>()
  private val positionModeCache = ConcurrentHashMap<String, CachedMode>()
  private val maxLeverageCache = ConcurrentHashMap<String, CachedMaxLeverage>()
  private val algoOrderEndpointPreferred = ConcurrentHashMap<String, Boolean>()
  private val knownAlgoOrderIds = ConcurrentHashMap.newKeySet<String>()

  private fun hostsFor(env: String): List<String> =
    if (normalizeEnv(env) == "TESTNET") TESTNET_HOSTS else MAINNET_HOSTS

  private suspend fun executeHttp(
    url: String,
    method: String = "GET",
    apiKey: String? = null,
    formBody: String? = null
  ): Pair<Int, String> = withContext(Dispatchers.IO) {
    val builder = Request.Builder()
      .url(url)
      .header("Accept", "application/json")
    if (!apiKey.isNullOrBlank()) {
      builder.header("X-MBX-APIKEY", apiKey)
    }
    when (method.uppercase()) {
      "POST" -> {
        val body = (formBody ?: "").toRequestBody("application/x-www-form-urlencoded".toMediaType())
        builder.post(body)
      }
      "DELETE" -> builder.delete()
      else -> builder.get()
    }
    client.newCall(builder.build()).execute().use { resp ->
      resp.code to (resp.body?.string() ?: "")
    }
  }

  /**
   * Sends a request, failing over across hosts ONLY when [safeToRetry] is true
   * (C2): GET/DELETE, state-setting POSTs, or order POSTs carrying a
   * clientOrderId that Binance deduplicates. A non-idempotent POST is sent to
   * exactly one host; an ambiguous timeout/5xx then propagates to the caller
   * for reconciliation instead of risking a duplicate order on the next host.
   */
  private suspend fun requestAcrossHosts(
    hosts: List<String>,
    pathAndQuery: String,
    method: String = "GET",
    apiKey: String? = null,
    formBody: String? = null,
    safeToRetry: Boolean = true
  ): String {
    val effectiveHosts = if (safeToRetry) hosts else hosts.take(1)
    var lastError: Exception? = null
    for (host in effectiveHosts) {
      val url = "$host$pathAndQuery"
      for (attempt in 0..1) {
        try {
          val (code, body) = executeHttp(url, method, apiKey, formBody)
          if (code in 200..299) {
            if (OrderSafetyPolicy.isEmptyOrNonJsonBody(body)) {
              // Edge WAF can answer HTTP 202 with an empty body. That is NOT
              // a Binance JSON success: the outcome is ambiguous. Order
              // POSTs must not be re-sent to another host; the caller
              // reconciles by clientOrderId. Reads may try the next host.
              val emptyErr = java.io.IOException(
                "AMBIGUOUS_EMPTY_RESPONSE HTTP $code empty/non-JSON body from $host"
              )
              val isOrderPost = method.equals("POST", true) &&
                (pathAndQuery.contains("/order") || pathAndQuery.contains("algoOrder"))
              if (isOrderPost || !safeToRetry) throw emptyErr
              lastError = emptyErr
              break
            }
            return body
          }
          if ((code == 429 || code == 418) && safeToRetry) {
            if (attempt == 0) {
              delay(1100L)
              continue
            }
          }
          val parsedErr = parseBinanceErrorMessage(code, body)
          val err = IllegalStateException(parsedErr)
          lastError = err
          val retryableHostError = safeToRetry && (code == 401 || code == 403 || code == 451 || code >= 500 || code == 429)
          if (retryableHostError) break else throw err
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          if (!safeToRetry) throw e
          if (e is IllegalStateException && e.message?.contains("Binance Futures") == true &&
            !e.message.orEmpty().contains("(401)") &&
            !e.message.orEmpty().contains("(403)") &&
            !e.message.orEmpty().contains("(451)") &&
            !e.message.orEmpty().contains("(5")
          ) {
            throw e
          }
          lastError = e
          break
        }
      }
    }
    throw lastError ?: IllegalStateException("All Binance USD-M Futures endpoints failed.")
  }

  private suspend fun syncServerTime(
    env: String,
    force: Boolean = false,
    extraBiasMs: Long = 0L
  ): Long {
    val normEnv = normalizeEnv(env)
    val now = System.currentTimeMillis()
    val last = lastTimeSyncMs[normEnv] ?: 0L
    if (!force && extraBiasMs == 0L && now - last < 30_000L) {
      return serverOffsetMs[normEnv] ?: 0L
    }
    var updated = false
    try {
      var bestRtt = Long.MAX_VALUE
      var bestOffset: Long? = null
      var bestT1 = now
      val maxSamples = 2
      for (sample in 0 until maxSamples) {
        val t0 = System.currentTimeMillis()
        val raw = requestAcrossHosts(hostsFor(normEnv), "/fapi/v1/time")
        val t1 = System.currentTimeMillis()
        val serverTime = JSONObject(raw).optLong("serverTime", 0L)
        if (serverTime > 0L) {
          val rtt = max(0L, t1 - t0)
          val safeOffset = computeSafeServerOffsetMs(serverTime, t0, t1, SAFE_BEHIND_BUFFER_MS)
          if (rtt <= bestRtt) {
            bestRtt = rtt
            bestOffset = safeOffset
            bestT1 = t1
          }
          // On fast warm connections a single sample suffices; otherwise re-sample once now that TLS is warm.
          if (rtt <= 600L) break
        }
      }
      if (bestOffset != null) {
        serverOffsetMs[normEnv] = bestOffset + extraBiasMs
        lastTimeSyncMs[normEnv] = bestT1
        updated = true
      }
    } catch (_: Exception) {
      // Fall back to existing offset + extraBiasMs below if /fapi/v1/time fails
    }
    if (!updated && extraBiasMs != 0L) {
      serverOffsetMs[normEnv] = (serverOffsetMs[normEnv] ?: 0L) + extraBiasMs
      lastTimeSyncMs[normEnv] = 0L
    }
    return serverOffsetMs[normEnv] ?: 0L
  }

  private suspend fun buildSignedParams(
    params: LinkedHashMap<String, String>,
    apiSecret: String,
    env: String
  ): String {
    val offset = syncServerTime(env)
    val allParams = LinkedHashMap(params)
    allParams["recvWindow"] = DEFAULT_RECV_WINDOW_MS.toString()
    allParams["timestamp"] = (System.currentTimeMillis() + offset).toString()
    val qs = allParams.entries.joinToString("&") { (k, v) ->
      "$k=${URLEncoder.encode(v, StandardCharsets.UTF_8.name()).replace("+", "%20")}"
    }
    val sig = hmacSha256Hex(qs, apiSecret)
    return "$qs&signature=$sig"
  }

  private suspend fun signedRequestAcrossHosts(
    hosts: List<String>,
    path: String,
    method: String = "GET",
    apiKey: String,
    apiSecret: String,
    env: String,
    params: LinkedHashMap<String, String> = LinkedHashMap()
  ): String {
    val normEnv = normalizeEnv(env)
    // C2: cross-host retry only when the request cannot duplicate an order.
    val safeToRetry = OrderSafetyPolicy.isSafeToRetryAcrossHosts(method, path, params)
    for (retry in 0..1) {
      val signedPayload = buildSignedParams(params, apiSecret, normEnv)
      try {
        return if (method.equals("POST", ignoreCase = true)) {
          requestAcrossHosts(hosts, path, method = "POST", apiKey = apiKey, formBody = signedPayload, safeToRetry = safeToRetry)
        } else {
          val sep = if (path.contains("?")) "&" else "?"
          requestAcrossHosts(hosts, "$path$sep$signedPayload", method = method, apiKey = apiKey, safeToRetry = safeToRetry)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // -1021 is a definitive pre-execution rejection (bad timestamp), so
        // re-signing and re-sending once cannot duplicate an order.
        if (retry == 0 && isTimestampError(e)) {
          val msg = e.message.orEmpty()
          val extraBiasMs = if (msg.contains("ahead", ignoreCase = true)) -800L else 0L
          syncServerTime(normEnv, force = true, extraBiasMs = extraBiasMs)
          continue
        }
        throw e
      }
    }
    throw IllegalStateException("Binance signed request failed after time synchronization.")
  }

  suspend fun getFuturesAccount(
    apiKey: String,
    apiSecret: String,
    env: String
  ): BinanceFuturesAccountResponse {
    val normEnv = normalizeEnv(env)
    val hosts = hostsFor(normEnv)
    val raw = try {
      JSONObject(
        signedRequestAcrossHosts(
          hosts = hosts,
          path = "/fapi/v2/account",
          method = "GET",
          apiKey = apiKey,
          apiSecret = apiSecret,
          env = normEnv
        )
      )
    } catch (e: Exception) {
      val msg = e.message.orEmpty()
      if (msg.contains("-2015")) {
        throw IllegalStateException(
          "Binance USD-M Futures rejected API key (-2015). Ensure 'Enable Futures' is checked on your Binance API key and IP access matches."
        )
      }
      throw e
    }

    val rawAssets = raw.optJSONArray("assets")
    var assets = mutableListOf<BinanceFuturesAssetDto>()
    if (rawAssets != null) {
      for (i in 0 until rawAssets.length()) {
        val a = rawAssets.optJSONObject(i) ?: continue
        assets.add(
          BinanceFuturesAssetDto(
            asset = a.optString("asset", ""),
            walletBalance = a.optString("walletBalance", "0").toDoubleOrNull() ?: 0.0,
            unrealizedProfit = a.optString("unrealizedProfit", "0").toDoubleOrNull() ?: 0.0,
            marginBalance = a.optString("marginBalance", a.optString("walletBalance", "0")).toDoubleOrNull() ?: 0.0,
            availableBalance = a.optString("availableBalance", "0").toDoubleOrNull() ?: 0.0
          )
        )
      }
    }

    if (assets.isEmpty()) {
      runCatching {
        val balArr = JSONArray(
          signedRequestAcrossHosts(
            hosts = hosts,
            path = "/fapi/v2/balance",
            method = "GET",
            apiKey = apiKey,
            apiSecret = apiSecret,
            env = normEnv
          )
        )
        for (i in 0 until balArr.length()) {
          val b = balArr.optJSONObject(i) ?: continue
          val wb = b.optString("balance", "0").toDoubleOrNull() ?: 0.0
          val upnl = b.optString("crossUnPnl", "0").toDoubleOrNull() ?: 0.0
          assets.add(
            BinanceFuturesAssetDto(
              asset = b.optString("asset", ""),
              walletBalance = wb,
              unrealizedProfit = upnl,
              marginBalance = wb + upnl,
              availableBalance = b.optString("availableBalance", wb.toString()).toDoubleOrNull() ?: wb
            )
          )
        }
      }
    }

    val totalWallet = raw.optString("totalWalletBalance", "0").toDoubleOrNull() ?: 0.0
    val totalUpnl = raw.optString("totalUnrealizedProfit", "0").toDoubleOrNull() ?: 0.0
    val totalMargin = raw.optString("totalMarginBalance", "").toDoubleOrNull() ?: (totalWallet + totalUpnl)
    val availBalance = raw.optString("availableBalance", "0").toDoubleOrNull() ?: 0.0

    if (assets.isEmpty() && (totalWallet > 0.0 || availBalance > 0.0)) {
      assets = mutableListOf(
        BinanceFuturesAssetDto(
          asset = "USDT",
          walletBalance = totalWallet,
          unrealizedProfit = totalUpnl,
          marginBalance = totalMargin,
          availableBalance = availBalance
        )
      )
    }

    val activeAssets = assets.filter {
      it.walletBalance > 0.0 ||
        it.marginBalance > 0.0 ||
        it.availableBalance > 0.0 ||
        abs(it.unrealizedProfit) > 0.0 ||
        it.asset == "USDT" ||
        it.asset == "BFUSD"
    }

    val rawPos = raw.optJSONArray("positions")
    val positions = mutableListOf<BinanceFuturesPositionDto>()
    if (rawPos != null) {
      for (i in 0 until rawPos.length()) {
        val p = rawPos.optJSONObject(i) ?: continue
        val amt = p.optString("positionAmt", "0").toDoubleOrNull() ?: 0.0
        if (abs(amt) <= 0.0) continue
        val entry = p.optString("entryPrice", "0").toDoubleOrNull() ?: 0.0
        // /fapi/v2/account positions have no markPrice: derive it from the
        // signed notional (amt * mark) instead of showing entry as mark.
        val rawNotional = p.optString("notional", "").toDoubleOrNull() ?: 0.0
        val mark = OrderSafetyPolicy.deriveMarkPrice(
          entry, p.optString("markPrice", "").toDoubleOrNull() ?: 0.0, rawNotional, amt
        )
        val lev = max(1, p.optString("leverage", "1").toDoubleOrNull()?.roundToInt() ?: 1)
        val upnl = p.optString("unrealizedProfit", "0").toDoubleOrNull() ?: 0.0
        val notional = abs(if (rawNotional != 0.0) rawNotional else amt * mark)
        val isoMargin = p.optString("isolatedMargin", "0").toDoubleOrNull() ?: 0.0
        val initMargin = p.optString("initialMargin", "0").toDoubleOrNull() ?: 0.0
        val usedMargin = when {
          isoMargin > 0.0 -> isoMargin
          initMargin > 0.0 -> initMargin
          else -> notional / lev
        }
        val roe = if (usedMargin > 0.0) ((upnl / usedMargin) * 100.0 * 100.0).roundToInt() / 100.0 else 0.0
        val rawSide = p.optString("positionSide", "BOTH")
        val side = if (rawSide.isNotBlank() && rawSide != "BOTH") rawSide else if (amt >= 0.0) "LONG" else "SHORT"
        positions.add(
          BinanceFuturesPositionDto(
            symbol = p.optString("symbol", ""),
            positionSide = side,
            positionAmt = amt,
            entryPrice = entry,
            markPrice = mark,
            liquidationPrice = p.optString("liquidationPrice", "0").toDoubleOrNull() ?: 0.0,
            unrealizedProfit = upnl,
            roePct = roe,
            leverage = lev,
            marginType = if (p.optBoolean("isolated", false)) "ISOLATED" else "CROSSED",
            isolatedMargin = usedMargin,
            notional = notional,
            environment = normEnv
          )
        )
      }
    }

    return BinanceFuturesAccountResponse(
      environment = normEnv,
      canTrade = raw.optBoolean("canTrade", true),
      totalWalletBalance = totalWallet,
      totalMarginBalance = totalMargin,
      availableBalance = availBalance,
      totalUnrealizedProfit = totalUpnl,
      assets = activeAssets,
      positions = positions
    )
  }

  suspend fun verifyAndGetAccount(
    apiKey: String,
    apiSecret: String,
    env: String
  ): ConnectBinanceResponse {
    val normEnv = normalizeEnv(env)
    val futuresAccount = getFuturesAccount(apiKey, apiSecret, normEnv)

    var withdrawalsDisabled = true
    var sapiFuturesEnabled: Boolean? = null

    if (normEnv == "MAINNET") {
      runCatching {
        val raw = signedRequestAcrossHosts(
          hosts = SAPI_HOSTS,
          path = "/sapi/v1/account/apiRestrictions",
          method = "GET",
          apiKey = apiKey,
          apiSecret = apiSecret,
          env = normEnv
        )
        val obj = JSONObject(raw)
        if (obj.optBoolean("enableWithdrawals", false)) {
          withdrawalsDisabled = false
        }
        if (obj.has("enableFutures")) {
          sapiFuturesEnabled = obj.optBoolean("enableFutures", true)
        }
      }
    }

    val canTrade = futuresAccount.canTrade
    val futuresEnabled = if (sapiFuturesEnabled != null) sapiFuturesEnabled == true && canTrade else canTrade

    if (!withdrawalsDisabled) {
      throw SecurityException("SECURITY REJECTION: Disable withdrawal permissions on your Binance API key before connecting.")
    }
    if (!futuresEnabled) {
      val reason = if (!canTrade) {
        "Binance USD-M Futures account reports canTrade=false (complete Futures quiz / KYC on Binance)."
      } else {
        "Binance API key does not have Futures trading enabled. Edit API restrictions in Binance and check 'Enable Futures'."
      }
      throw IllegalStateException(reason)
    }

    val balances = futuresAccount.assets.map { a ->
      BinanceBalanceDto(
        asset = a.asset,
        free = a.availableBalance,
        locked = max(0.0, a.marginBalance - a.availableBalance),
        walletBalance = a.walletBalance,
        marginBalance = a.marginBalance,
        unrealizedProfit = a.unrealizedProfit
      )
    }

    return ConnectBinanceResponse(
      connected = true,
      environment = normEnv,
      maskedApiKey = maskApiKey(apiKey),
      balances = balances,
      futuresAccount = futuresAccount,
      restrictions = BinanceRestrictionsDto(
        spotEnabled = false,
        futuresEnabled = true,
        withdrawalsDisabled = true,
        permissions = listOf("FUTURES_USD_M")
      )
    )
  }

  suspend fun getBalancesResponse(
    apiKey: String,
    apiSecret: String,
    env: String
  ): BinanceBalancesResponse {
    val verified = verifyAndGetAccount(apiKey, apiSecret, env)
    return BinanceBalancesResponse(
      environment = verified.environment,
      canTrade = verified.futuresAccount?.canTrade ?: true,
      balances = verified.balances,
      futuresAccount = verified.futuresAccount,
      restrictions = verified.restrictions
    )
  }

  suspend fun getOpenOrders(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String? = null
  ): List<BinanceOpenOrderDto> = coroutineScope {
    val normEnv = normalizeEnv(env)
    val hosts = hostsFor(normEnv)
    val params = LinkedHashMap<String, String>()
    if (!symbol.isNullOrBlank()) params["symbol"] = symbol.uppercase()

    val stdDeferred = async {
      JSONArray(
        signedRequestAcrossHosts(
          hosts = hosts,
          path = "/fapi/v1/openOrders",
          method = "GET",
          apiKey = apiKey,
          apiSecret = apiSecret,
          env = normEnv,
          params = params
        )
      )
    }
    val algoDeferred = async {
      runCatching {
        JSONArray(
          signedRequestAcrossHosts(
            hosts = hosts,
            path = "/fapi/v1/openAlgoOrders",
            method = "GET",
            apiKey = apiKey,
            apiSecret = apiSecret,
            env = normEnv,
            params = params
          )
        )
      }.getOrNull()
    }

    val arr = stdDeferred.await()
    val algoArr = algoDeferred.await()
    val out = mutableListOf<BinanceOpenOrderDto>()
    val seenIds = mutableSetOf<String>()

    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val dto = parseOpenOrderJson(o, isAlgo = false)
      if (dto.orderId.isNotBlank()) seenIds.add(dto.orderId)
      out.add(dto)
    }
    if (algoArr != null) {
      for (i in 0 until algoArr.length()) {
        val o = algoArr.optJSONObject(i) ?: continue
        val dto = parseOpenOrderJson(o, isAlgo = true)
        if (dto.orderId.isNotBlank()) {
          knownAlgoOrderIds.add(dto.orderId)
          if (!seenIds.add(dto.orderId)) continue
        }
        out.add(dto)
      }
    }
    out
  }

  suspend fun getAccountTrades(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    limit: Int = 40
  ): List<BinanceAccountTradeDto> {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>()
    params["symbol"] = symbol.uppercase()
    params["limit"] = limit.coerceIn(1, 100).toString()
    val arr = JSONArray(
      signedRequestAcrossHosts(
        hosts = hostsFor(normEnv),
        path = "/fapi/v1/userTrades",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
    val out = mutableListOf<BinanceAccountTradeDto>()
    for (i in 0 until arr.length()) {
      val t = arr.optJSONObject(i) ?: continue
      out.add(
        BinanceAccountTradeDto(
          id = t.opt("id")?.toString().orEmpty(),
          orderId = t.opt("orderId")?.toString().orEmpty(),
          symbol = t.optString("symbol", symbol),
          price = t.optString("price", "0").toDoubleOrNull() ?: 0.0,
          qty = t.optString("qty", "0").toDoubleOrNull() ?: 0.0,
          quoteQty = t.optString("quoteQty", "0").toDoubleOrNull() ?: 0.0,
          commission = t.optString("commission", "0").toDoubleOrNull() ?: 0.0,
          commissionAsset = t.optString("commissionAsset", "USDT"),
          isBuyer = t.optBoolean("buyer", false),
          time = t.optLong("time", 0L)
        )
      )
    }
    return out
  }

  suspend fun getPositionMode(apiKey: String, apiSecret: String, env: String): Boolean {
    val normEnv = normalizeEnv(env)
    val now = System.currentTimeMillis()
    val cached = positionModeCache[normEnv]
    if (cached != null && now - cached.cachedAtMs < 60_000L) return cached.enabled
    val dual = runCatching {
      val obj = JSONObject(
        signedRequestAcrossHosts(
          hosts = hostsFor(normEnv),
          path = "/fapi/v1/positionSide/dual",
          method = "GET",
          apiKey = apiKey,
          apiSecret = apiSecret,
          env = normEnv
        )
      )
      obj.optBoolean("dualSidePosition", false)
    }.getOrDefault(false)
    positionModeCache[normEnv] = CachedMode(dual, now)
    return dual
  }

  private suspend fun getSymbolMaxLeverage(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String
  ): Int {
    val normEnv = normalizeEnv(env)
    val cleanSym = symbol.uppercase()
    val cacheKey = "${normEnv}_$cleanSym"
    val now = System.currentTimeMillis()
    val cached = maxLeverageCache[cacheKey]
    if (cached != null && now - cached.cachedAtMs < 300_000L) return cached.maxLeverage

    val maxLev = runCatching {
      val params = LinkedHashMap<String, String>().apply { put("symbol", cleanSym) }
      val raw = signedRequestAcrossHosts(
        hosts = hostsFor(normEnv),
        path = "/fapi/v1/leverageBracket",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
      val arr = if (raw.trim().startsWith("[")) JSONArray(raw) else JSONArray().apply { put(JSONObject(raw)) }
      var initial = 20
      for (i in 0 until arr.length()) {
        val entry = arr.optJSONObject(i) ?: continue
        if (!entry.optString("symbol").equals(cleanSym, ignoreCase = true)) continue
        val brackets = entry.optJSONArray("brackets") ?: continue
        var top = 0
        for (j in 0 until brackets.length()) {
          val b = brackets.optJSONObject(j) ?: continue
          top = max(top, b.optInt("initialLeverage", 0))
        }
        if (top > 0) initial = top
      }
      initial.coerceIn(1, 20)
    }.getOrDefault(20)
    maxLeverageCache[cacheKey] = CachedMaxLeverage(maxLev, now)
    return maxLev
  }

  private suspend fun getFuturesMarkPrice(symbol: String, env: String): Double {
    val normEnv = normalizeEnv(env)
    val cleanSym = symbol.uppercase()
    return runCatching {
      val raw = requestAcrossHosts(hostsFor(normEnv), "/fapi/v1/premiumIndex?symbol=$cleanSym")
      JSONObject(raw).optString("markPrice", "0").toDoubleOrNull() ?: 0.0
    }.recoverCatching {
      val raw = requestAcrossHosts(hostsFor(normEnv), "/fapi/v1/ticker/price?symbol=$cleanSym")
      JSONObject(raw).optString("price", "0").toDoubleOrNull() ?: 0.0
    }.getOrDefault(0.0)
  }

  private suspend fun getFuturesOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    orderId: String
  ): JSONObject {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>().apply {
      put("symbol", symbol.uppercase())
      put("orderId", orderId)
    }
    return JSONObject(
      signedRequestAcrossHosts(
        hosts = hostsFor(normEnv),
        path = "/fapi/v1/order",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
  }

  /** Reconciliation lookup by clientOrderId after an ambiguous submit (C2). */
  private suspend fun getFuturesOrderByClientId(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    clientOrderId: String
  ): JSONObject {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>().apply {
      put("symbol", symbol.uppercase())
      put("origClientOrderId", clientOrderId)
    }
    return JSONObject(
      signedRequestAcrossHosts(
        hosts = hostsFor(normEnv),
        path = "/fapi/v1/order",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
  }

  private suspend fun getFuturesPositionRisk(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String
  ): List<BinanceFuturesPositionDto> {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>().apply { put("symbol", symbol.uppercase()) }
    val arr = JSONArray(
      signedRequestAcrossHosts(
        hosts = hostsFor(normEnv),
        path = "/fapi/v2/positionRisk",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
    val out = mutableListOf<BinanceFuturesPositionDto>()
    for (i in 0 until arr.length()) {
      val p = arr.optJSONObject(i) ?: continue
      val amt = p.optString("positionAmt", "0").toDoubleOrNull() ?: 0.0
      if (abs(amt) <= 0.0) continue
      val entry = p.optString("entryPrice", "0").toDoubleOrNull() ?: 0.0
      val mark = p.optString("markPrice", "").toDoubleOrNull() ?: entry
      val lev = max(1, p.optString("leverage", "1").toDoubleOrNull()?.roundToInt() ?: 1)
      val upnl = p.optString("unRealizedProfit", p.optString("unrealizedProfit", "0")).toDoubleOrNull() ?: 0.0
      val rawSide = p.optString("positionSide", "BOTH")
      val side = if (rawSide.isNotBlank() && rawSide != "BOTH") rawSide else if (amt >= 0.0) "LONG" else "SHORT"
      out.add(
        BinanceFuturesPositionDto(
          symbol = p.optString("symbol", symbol.uppercase()),
          positionSide = side,
          positionAmt = amt,
          entryPrice = entry,
          markPrice = mark,
          liquidationPrice = p.optString("liquidationPrice", "0").toDoubleOrNull() ?: 0.0,
          unrealizedProfit = upnl,
          leverage = lev,
          marginType = if (p.optString("marginType", "").equals("isolated", true)) "ISOLATED" else "CROSSED",
          notional = abs(amt * mark),
          environment = normEnv
        )
      )
    }
    return out
  }

  suspend fun setLeverageAndMargin(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    leverage: Int,
    marginType: String = "ISOLATED"
  ): SetFuturesLeverageResponse {
    val normEnv = normalizeEnv(env)
    val hosts = hostsFor(normEnv)
    val cleanSym = symbol.uppercase()
    val maxAllowed = getSymbolMaxLeverage(apiKey, apiSecret, normEnv, cleanSym)
    // Clamp DOWN only (never increase user's configured leverage)
    var cleanLev = leverage.coerceIn(1, minOf(20, maxAllowed))
    var effectiveMargin = if (marginType.equals("CROSSED", ignoreCase = true)) "CROSSED" else "ISOLATED"

    try {
      val mParams = LinkedHashMap<String, String>().apply {
        put("symbol", cleanSym)
        put("marginType", effectiveMargin)
      }
      signedRequestAcrossHosts(
        hosts = hosts,
        path = "/fapi/v1/marginType",
        method = "POST",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = mParams
      )
    } catch (e: Exception) {
      val msg = e.message.orEmpty()
      when {
        msg.contains("-4046") -> {} // Already configured margin type
        msg.contains("-4168") -> {
          // Multi-Assets Mode requires CROSSED margin
          effectiveMargin = "CROSSED"
        }
        msg.contains("-4048") || msg.contains("-4067") -> {
          // Cannot switch margin type while open orders/positions exist on this symbol; proceed safely
        }
        else -> throw e
      }
    }

    var appliedLev = cleanLev
    try {
      val lParams = LinkedHashMap<String, String>().apply {
        put("symbol", cleanSym)
        put("leverage", cleanLev.toString())
      }
      val res = JSONObject(
        signedRequestAcrossHosts(
          hosts = hosts,
          path = "/fapi/v1/leverage",
          method = "POST",
          apiKey = apiKey,
          apiSecret = apiSecret,
          env = normEnv,
          params = lParams
        )
      )
      appliedLev = res.optInt("leverage", cleanLev)
    } catch (e: Exception) {
      if (e.message.orEmpty().contains("-4028") && cleanLev > 1) {
        val fallbackLev = maxOf(1, minOf(cleanLev - 1, 5))
        val lParams = LinkedHashMap<String, String>().apply {
          put("symbol", cleanSym)
          put("leverage", fallbackLev.toString())
        }
        val res = JSONObject(
          signedRequestAcrossHosts(
            hosts = hosts,
            path = "/fapi/v1/leverage",
            method = "POST",
            apiKey = apiKey,
            apiSecret = apiSecret,
            env = normEnv,
            params = lParams
          )
        )
        appliedLev = res.optInt("leverage", fallbackLev)
      } else if (cleanLev == 1) {
        throw IllegalStateException(
          "BINANCE LEVERAGE SYNC FAILED: Could not set $cleanSym to 1x (No Leverage Mode): ${e.message}"
        )
      } else {
        throw e
      }
    }

    if (cleanLev == 1 && appliedLev != 1) {
      throw IllegalStateException(
        "BINANCE LEVERAGE SYNC FAILED: Requested 1x (No Leverage Mode) for $cleanSym, but Binance returned ${appliedLev}x."
      )
    }

    return SetFuturesLeverageResponse(
      symbol = cleanSym,
      leverage = appliedLev,
      marginType = effectiveMargin
    )
  }

  suspend fun getAllSymbolFilters(env: String, forceRefresh: Boolean = false): Map<String, PublicSymbolFilterSummary> {
    val normEnv = normalizeEnv(env)
    val now = System.currentTimeMillis()
    val bulkTs = bulkExchangeInfoTimestampMs[normEnv] ?: 0L
    if (!forceRefresh && bulkTs > 0L && now - bulkTs < 300_000L) {
      val cachedPrefix = "${normEnv}_"
      val fromCache = symbolFilterCache.entries
        .filter { it.key.startsWith(cachedPrefix) && now - it.value.cachedAtMs < 600_000L }
        .associate {
          val v = it.value
          v.symbol to PublicSymbolFilterSummary(v.symbol, v.stepSize, v.minQty, v.maxQty, v.tickSize, v.minNotional)
        }
      if (fromCache.size >= 10) return fromCache
    }

    val raw = requestAcrossHosts(hostsFor(normEnv).take(2), "/fapi/v1/exchangeInfo")
    val obj = JSONObject(raw)
    val symbols = obj.optJSONArray("symbols") ?: JSONArray()
    val parsed = HashMap<String, PublicSymbolFilterSummary>(symbols.length())
    for (i in 0 until symbols.length()) {
      val s = symbols.optJSONObject(i) ?: continue
      val status = s.optString("status", "TRADING").uppercase()
      val contractType = s.optString("contractType", "").uppercase()
      val quoteAsset = s.optString("quoteAsset", "").uppercase()
      if (status != "TRADING") continue
      if (contractType.isNotBlank() && contractType != "PERPETUAL") continue
      if (quoteAsset.isNotBlank() && quoteAsset != "USDT") continue
      val sym = s.optString("symbol").uppercase()
      if (sym.isBlank() || !sym.endsWith("USDT") || sym.contains("_")) continue
      var stepSize = 0.001
      var minQty = 0.001
      var maxQty = 1_000_000.0
      var tickSize = 0.01
      var minNotional = 5.0
      var multiplierUp = 0.0
      var multiplierDown = 0.0
      val marketTakeBound = s.optString("marketTakeBound", "0").toDoubleOrNull() ?: 0.0
      val filters = s.optJSONArray("filters") ?: JSONArray()
      for (j in 0 until filters.length()) {
        val f = filters.optJSONObject(j) ?: continue
        when (f.optString("filterType")) {
          "LOT_SIZE" -> {
            stepSize = f.optString("stepSize", "0.001").toDoubleOrNull() ?: 0.001
            minQty = f.optString("minQty", "0.001").toDoubleOrNull() ?: 0.001
            maxQty = f.optString("maxQty", "1000000").toDoubleOrNull() ?: 1_000_000.0
          }
          "PRICE_FILTER" -> {
            tickSize = f.optString("tickSize", "0.01").toDoubleOrNull() ?: 0.01
          }
          "PERCENT_PRICE" -> {
            multiplierUp = f.optString("multiplierUp", "0").toDoubleOrNull() ?: 0.0
            multiplierDown = f.optString("multiplierDown", "0").toDoubleOrNull() ?: 0.0
          }
          "MIN_NOTIONAL", "NOTIONAL" -> {
            minNotional = f.optString("notional", f.optString("minNotional", "5")).toDoubleOrNull() ?: 5.0
          }
        }
      }
      val entry = SymbolFilters(sym, stepSize, minQty, maxQty, tickSize, minNotional, now, multiplierUp, multiplierDown, marketTakeBound)
      symbolFilterCache["${normEnv}_$sym"] = entry
      parsed[sym] = PublicSymbolFilterSummary(
        symbol = sym,
        stepSize = stepSize,
        minQty = minQty,
        maxQty = maxQty,
        tickSize = tickSize,
        minNotional = minNotional,
        contractType = contractType.ifBlank { "PERPETUAL" },
        status = status,
        quoteAsset = quoteAsset.ifBlank { "USDT" }
      )
    }
    if (parsed.size >= 10) {
      bulkExchangeInfoTimestampMs[normEnv] = now
    }
    return parsed
  }

  private suspend fun getSymbolFilters(symbol: String, env: String, forceRefresh: Boolean = false): SymbolFilters {
    val normEnv = normalizeEnv(env)
    val cleanSym = symbol.uppercase()
    val cacheKey = "${normEnv}_$cleanSym"
    val now = System.currentTimeMillis()
    val cached = symbolFilterCache[cacheKey]
    if (!forceRefresh && cached != null && now - cached.cachedAtMs < 600_000L) {
      return cached
    }
    getAllSymbolFilters(normEnv, forceRefresh = true)
    symbolFilterCache[cacheKey]?.let { return it }
    throw IllegalStateException("USD-M Futures contract $cleanSym not found or inactive on Binance.")
  }

  private fun sanitizeBracketStopPrice(
    rawStopPrice: Double,
    markPrice: Double,
    tickSize: Double,
    type: String,
    positionSide: String
  ): Double {
    if (markPrice <= 0.0 || rawStopPrice <= 0.0) return rawStopPrice
    val minBuffer = max(tickSize * 4.0, markPrice * 0.002)
    val isShortPos = positionSide.equals("SHORT", ignoreCase = true)
    val shouldBeBelowMark =
      (!isShortPos && type == "STOP_MARKET") || (isShortPos && type == "TAKE_PROFIT_MARKET")
    return if (shouldBeBelowMark) {
      val maxAllowed = markPrice - minBuffer
      if (rawStopPrice >= maxAllowed) max(tickSize, roundStep(maxAllowed, tickSize)) else rawStopPrice
    } else {
      val minAllowed = markPrice + minBuffer
      if (rawStopPrice <= minAllowed) ceilStep(minAllowed, tickSize) else rawStopPrice
    }
  }

  private suspend fun placeBracketCloseOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    side: String,
    type: String,
    stopPrice: Double,
    tickSize: Double,
    dualSidePosition: Boolean,
    positionSide: String,
    clientOrderId: String
  ): String {
    val normEnv = normalizeEnv(env)
    var currentStop = stopPrice
    var useAlgoEndpoint = algoOrderEndpointPreferred[normEnv] == true
    var lastErr: Exception? = null
    for (attempt in 0..2) {
      val formattedTrigger = formatStep(currentStop, tickSize)
      val path = if (useAlgoEndpoint) "/fapi/v1/algoOrder" else "/fapi/v1/order"
      val params = buildBracketOrderParams(
        symbol = symbol,
        side = side,
        type = type,
        formattedTrigger = formattedTrigger,
        dualSidePosition = dualSidePosition,
        positionSide = positionSide,
        useAlgoEndpoint = useAlgoEndpoint,
        clientOrderId = clientOrderId
      )
      try {
        val res = JSONObject(
          signedRequestAcrossHosts(
            hosts = hostsFor(normEnv),
            path = path,
            method = "POST",
            apiKey = apiKey,
            apiSecret = apiSecret,
            env = normEnv,
            params = params
          )
        )
        val id = if (useAlgoEndpoint) {
          res.opt("algoId")?.toString().orEmpty().ifBlank { res.opt("orderId")?.toString().orEmpty() }
        } else {
          res.opt("orderId")?.toString().orEmpty().ifBlank { res.opt("algoId")?.toString().orEmpty() }
        }
        if (id.isBlank()) {
          throw IllegalStateException("Binance returned no orderId/algoId for $symbol $type bracket.")
        }
        if (useAlgoEndpoint || res.has("algoId")) {
          algoOrderEndpointPreferred[normEnv] = true
          knownAlgoOrderIds.add(id)
        }
        return id
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastErr = e
        val msg = e.message.orEmpty()
        if (!useAlgoEndpoint && isAlgoOrderUnsupportedError(msg)) {
          useAlgoEndpoint = true
          algoOrderEndpointPreferred[normEnv] = true
          continue
        }
        if (attempt < 2 && msg.contains("-2021")) {
          val liveMark = getFuturesMarkPrice(symbol, normEnv)
          if (liveMark > 0.0) {
            currentStop = sanitizeBracketStopPrice(currentStop, liveMark, tickSize, type, positionSide)
            continue
          }
        }
        if (attempt == 0 && (msg.contains("429") || msg.contains("-1021"))) {
          delay(450L)
          continue
        }
        // Same clientOrderId on every attempt: an ambiguous failure may be
        // retried safely because Binance deduplicates by clientOrderId (C2).
        if (attempt < 2 && OrderSafetyPolicy.isAmbiguousOrderOutcome(e)) {
          delay(450L)
          continue
        }
        if (isDuplicateClientOrderIdError(msg)) {
          // A previous attempt did place this bracket; recover its id instead
          // of reporting the position as unprotected.
          val existing = runCatching { getOpenOrders(apiKey, apiSecret, normEnv, symbol) }
            .getOrDefault(emptyList())
            .firstOrNull { it.clientOrderId == clientOrderId }
          if (existing != null) return existing.orderId
        }
        break
      }
    }
    throw (lastErr ?: IllegalStateException("Failed placing $type bracket order"))
  }

  private fun validateBracketTriggerVsMark(
    type: String,
    stopPrice: Double,
    closeSide: String,
    markPrice: Double
  ) {
    if (markPrice <= 0.0 || !stopPrice.isFinite() || stopPrice <= 0.0) return
    val isClosingLong = closeSide == "SELL"
    val valid = if (type == "STOP_MARKET") {
      if (isClosingLong) stopPrice < markPrice else stopPrice > markPrice
    } else {
      if (isClosingLong) stopPrice > markPrice else stopPrice < markPrice
    }
    if (!valid) {
      val rel = if (stopPrice >= markPrice) "above" else "below"
      throw IllegalStateException(
        "Binance Futures (-2021): $type trigger $stopPrice would immediately trigger ($rel markPrice $markPrice)."
      )
    }
  }


  /**
   * -4131 fallback: MARKET was definitively rejected because the best
   * counterparty price is outside PERCENT_PRICE. Place ONE deterministic
   * reduce-only LIMIT GTC at the most aggressive legal band-edge price.
   * It fills immediately if the book is back inside the band; otherwise it
   * rests and ClosePendingException is thrown — never a false "closed".
   */
  private suspend fun percentPriceCloseFallback(
    apiKey: String,
    apiSecret: String,
    env: String,
    req: BinanceSpotOrderRequest,
    cleanSym: String,
    cleanSide: String,
    roundedQty: Double,
    inferredPosSide: String,
    parentClientOrderId: String,
    original: Exception
  ): PlaceBinanceOrderResponse {
    val ppClientId = OrderSafetyPolicy.deriveChildClientOrderId(parentClientOrderId, "PP")
    val existing = runCatching { getOpenOrders(apiKey, apiSecret, env, cleanSym) }
      .getOrDefault(emptyList())
      .firstOrNull { o ->
        o.clientOrderId == ppClientId ||
          (o.type.equals("LIMIT", true) && o.side.equals(cleanSide, true) &&
            (o.reduceOnly || o.positionSide.equals(inferredPosSide, true)) &&
            OrderSafetyPolicy.isPercentPriceCloseClientOrderId(o.clientOrderId))
      }
    if (existing != null) {
      throw ClosePendingException(
        cleanSym, existing.orderId, existing.price, existing.executedQty,
        "CLOSE_PENDING_PERCENT_PRICE (-4131): $cleanSym exit LIMIT ${existing.orderId} " +
          "is already resting at ${existing.price}; position is not closed yet."
      )
    }
    val freshFilters = getSymbolFilters(cleanSym, env, forceRefresh = true)
    val freshMark = getFuturesMarkPrice(cleanSym, env)
    val limitPrice = OrderSafetyPolicy.percentPriceLimitClosePrice(
      cleanSide, freshMark, freshFilters.multiplierUp, freshFilters.multiplierDown, freshFilters.tickSize
    ) ?: throw IllegalStateException(
      "CLOSE_FAILED_PERCENT_PRICE (-4131): $cleanSym market close rejected and PERCENT_PRICE " +
        "filters/mark are unavailable (mark=$freshMark up=${freshFilters.multiplierUp} " +
        "down=${freshFilters.multiplierDown} marketTakeBound=${freshFilters.marketTakeBound}). " +
        "Position may still be open. Original: ${original.message}",
      original
    )
    val placed = try {
      placeFuturesOrder(
        apiKey, apiSecret, env,
        req.copy(
          type = "LIMIT",
          quantity = roundedQty,
          price = limitPrice,
          reduceOnly = true,
          clientOrderId = ppClientId
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (isDuplicateClientOrderIdError(e.message.orEmpty())) {
        val dup = runCatching { getOpenOrders(apiKey, apiSecret, env, cleanSym) }
          .getOrDefault(emptyList()).firstOrNull { it.clientOrderId == ppClientId }
        if (dup != null) {
          throw ClosePendingException(
            cleanSym, dup.orderId, dup.price, dup.executedQty,
            "CLOSE_PENDING_PERCENT_PRICE (-4131): $cleanSym exit LIMIT ${dup.orderId} " +
              "is resting at ${dup.price}; position is not closed yet."
          )
        }
      }
      throw e
    }
    val ord = placed.order
    if (ord.status.equals("FILLED", true) && ord.executedQty > 0.0) return placed
    throw ClosePendingException(
      cleanSym, ord.orderId, limitPrice, ord.executedQty,
      "CLOSE_PENDING_PERCENT_PRICE (-4131): $cleanSym market close was rejected because the " +
        "available book price is too far from mark $freshMark; a reduce-only LIMIT exit " +
        "${ord.orderId} is resting at $limitPrice (executed ${ord.executedQty}/$roundedQty). " +
        "Position is not closed yet."
    )
  }

  /**
   * Places a direct Futures order. [requireStopLoss] must be true for
   * autonomous entries: the entry is then rejected up front without a valid
   * stop-loss, and a bracket failure after the fill emergency-closes the
   * position instead of leaving it unprotected (C3). The clientOrderId is
   * resolved once for this intent (caller-supplied via req.clientOrderId when
   * available) and reused across every retry/host (C2).
   */
  suspend fun placeFuturesOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    req: BinanceSpotOrderRequest,
    requireStopLoss: Boolean = false
  ): PlaceBinanceOrderResponse {
    val normEnv = normalizeEnv(env)
    val hosts = hostsFor(normEnv)
    val cleanSym = req.symbol.uppercase()
    val cleanSide = if (req.side.equals("SELL", ignoreCase = true) || req.side.equals("SHORT", ignoreCase = true)) "SELL" else "BUY"
    val clientOrderId = OrderSafetyPolicy.resolveClientOrderId(
      supplied = req.clientOrderId,
      intentSeed = null,
      prefix = if (req.reduceOnly) "NMFC" else "NMFO"
    )

    if (!req.reduceOnly) {
      DirectTradingHalt.checkEntryAllowed(normEnv)
      if (requireStopLoss) {
        val sl = req.stopLoss
        if (sl == null || !sl.isFinite() || sl <= 0.0) {
          throw IllegalStateException(
            "Autonomous entry refused: a valid Stop Loss is required before entry (got ${req.stopLoss})."
          )
        }
        if (!req.type.equals("MARKET", ignoreCase = true)) {
          throw IllegalStateException(
            "Autonomous entry refused: requireStopLoss is only supported for MARKET entries, " +
              "because a resting ${req.type} order could fill later without a bracket."
          )
        }
      }
    }

    // Step 1-3: Verify account + permissions + Hedge/One-Way mode
    val account = getFuturesAccount(apiKey, apiSecret, normEnv)
    if (!account.canTrade) {
      throw IllegalStateException("Binance USD-M Futures account reports canTrade=false.")
    }
    val dualSidePosition = getPositionMode(apiKey, apiSecret, normEnv)

    var effectiveMargin = req.marginType ?: "ISOLATED"
    var effectiveLev = if (req.noLeverageMode) 1 else (req.leverage ?: 5).coerceIn(1, 20)
    if (!req.reduceOnly) {
      val levRes = setLeverageAndMargin(apiKey, apiSecret, normEnv, cleanSym, effectiveLev, effectiveMargin)
      effectiveLev = levRes.leverage
      effectiveMargin = levRes.marginType
    }

    // Step 4-5: Exchange filters + Mark Price + MIN_NOTIONAL + Available Balance check
    val filters = getSymbolFilters(cleanSym, normEnv)
    val markPrice = getFuturesMarkPrice(cleanSym, normEnv)
    val refPrice = req.price?.takeIf { it > 0.0 } ?: markPrice
    var qty = req.quantity ?: 0.0
    if (qty <= 0.0 && (req.notionalUsdt ?: 0.0) > 0.0) {
      if (refPrice > 0.0) qty = (req.notionalUsdt ?: 0.0) / refPrice
    }
    var roundedQty = roundStep(qty, filters.stepSize)
    if (!req.reduceOnly && refPrice > 0.0) {
      val minNeededQty = max(filters.minQty, (filters.minNotional * 1.003) / refPrice)
      if (roundedQty < filters.minQty || roundedQty * refPrice < filters.minNotional) {
        val bumpedQty = ceilStep(minNeededQty, filters.stepSize)
        val bumpedNotional = bumpedQty * refPrice
        val bumpedMargin = bumpedNotional * (1.0 / effectiveLev.coerceAtLeast(1) + 0.001)
        if (bumpedQty <= filters.maxQty && account.availableBalance + 1e-6 >= bumpedMargin) {
          roundedQty = bumpedQty
        }
      }
    }
    if (roundedQty < filters.minQty) {
      throw IllegalStateException(
        "INSUFFICIENT BALANCE — TRADE SKIPPED (Rounded qty $roundedQty below $cleanSym minQty ${filters.minQty})."
      )
    }
    if (roundedQty > filters.maxQty) {
      throw IllegalStateException("Quantity $roundedQty exceeds Binance $cleanSym maxQty ${filters.maxQty}.")
    }
    val estNotional = if (refPrice > 0.0) roundedQty * refPrice else (req.notionalUsdt ?: 0.0)
    if (!req.reduceOnly && estNotional < filters.minNotional) {
      throw IllegalStateException(
        "INSUFFICIENT BALANCE — TRADE SKIPPED (Order notional $${"%.2f".format(estNotional)} below Binance $cleanSym MIN_NOTIONAL $${filters.minNotional})."
      )
    }
    if (!req.reduceOnly) {
      val requiredMargin = estNotional / effectiveLev.coerceAtLeast(1)
      if (account.availableBalance + 1e-6 < requiredMargin * 0.98) {
        throw IllegalStateException(
          "INSUFFICIENT BALANCE — TRADE SKIPPED (Need ~$${"%.2f".format(requiredMargin)} USDT margin at ${effectiveLev}x, available $${"%.2f".format(account.availableBalance)} USDT)."
        )
      }
      // C4 (Android part): one central exposure cap over the live account
      // state, shared by every direct entry path on this environment.
      OrderSafetyPolicy.exposureRejection(
        existingPositionNotionalsUsdt = account.positions.map { it.notional },
        newOrderNotionalUsdt = estNotional
      )?.let { throw IllegalStateException(it) }
      // C3: reject an invalid bracket direction before entry instead of
      // silently moving the stop after the fill.
      OrderSafetyPolicy.validateBracketDirection(cleanSide, refPrice, req.stopLoss, req.takeProfit)
        ?.let { throw IllegalStateException("Entry refused: $it") }
    }

    val mappedType = if (req.type.equals("STOP_LOSS_LIMIT", ignoreCase = true) || req.type.equals("STOP_LIMIT", ignoreCase = true)) {
      "STOP"
    } else {
      req.type.uppercase()
    }

    val inferredPosSide = when {
      req.reduceOnly -> if (cleanSide == "BUY") "SHORT" else "LONG"
      cleanSide == "SELL" -> "SHORT"
      else -> "LONG"
    }

    val params = LinkedHashMap<String, String>().apply {
      put("symbol", cleanSym)
      put("side", cleanSide)
      put("type", mappedType)
      put("quantity", formatStep(roundedQty, filters.stepSize))
      put("newOrderRespType", "RESULT")
      // C2: mandatory idempotency key, identical across hosts/retries.
      put("newClientOrderId", clientOrderId)
    }
    if (dualSidePosition) {
      params["positionSide"] = inferredPosSide
    } else if (req.reduceOnly) {
      params["reduceOnly"] = "true"
    }
    if (mappedType == "LIMIT" || mappedType == "STOP") {
      val limitPx = req.price?.takeIf { it > 0.0 } ?: throw IllegalStateException("$mappedType order requires positive price.")
      val roundedPx = roundStep(limitPx, filters.tickSize)
      if (!req.reduceOnly && roundedQty * roundedPx < filters.minNotional) {
        throw IllegalStateException(
          "INSUFFICIENT BALANCE — TRADE SKIPPED (Order notional ${"%.2f".format(roundedQty * roundedPx)} below MIN_NOTIONAL ${filters.minNotional})."
        )
      }
      params["price"] = formatStep(roundedPx, filters.tickSize)
      params["timeInForce"] = "GTC"
    }
    if (mappedType == "STOP" || mappedType == "STOP_MARKET" || mappedType == "TAKE_PROFIT_MARKET") {
      val stp = req.stopPrice?.takeIf { it > 0.0 } ?: throw IllegalStateException("$mappedType order requires positive stopPrice.")
      params["stopPrice"] = formatStep(stp, filters.tickSize)
      params["workingType"] = "MARK_PRICE"
    }

    val isConditionalOrder =
      mappedType == "STOP" || mappedType == "STOP_MARKET" || mappedType == "TAKE_PROFIT_MARKET"

    // Step 8: Submit signed order to Binance (using Algo Order API when required for conditional orders)
    var submittedViaAlgo = isConditionalOrder && algoOrderEndpointPreferred[normEnv] == true
    val rawOrder = try {
      val submitPath = if (submittedViaAlgo) "/fapi/v1/algoOrder" else "/fapi/v1/order"
      val submitParams = if (submittedViaAlgo) buildConditionalOrderAlgoParams(params) else params
      JSONObject(
        signedRequestAcrossHosts(
          hosts = hosts,
          path = submitPath,
          method = "POST",
          apiKey = apiKey,
          apiSecret = apiSecret,
          env = normEnv,
          params = submitParams
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (req.reduceOnly && mappedType == "MARKET" && OrderSafetyPolicy.isPercentPriceMarketReject(e)) {
        return percentPriceCloseFallback(
          apiKey, apiSecret, normEnv, req, cleanSym, cleanSide, roundedQty,
          inferredPosSide, clientOrderId, e
        )
      } else if (isConditionalOrder && !submittedViaAlgo && isAlgoOrderUnsupportedError(e.message.orEmpty())) {
        // -4120 is a definitive pre-execution rejection; resubmitting via the
        // Algo endpoint with the SAME clientOrderId cannot duplicate (C2).
        submittedViaAlgo = true
        algoOrderEndpointPreferred[normEnv] = true
        JSONObject(
          signedRequestAcrossHosts(
            hosts = hosts,
            path = "/fapi/v1/algoOrder",
            method = "POST",
            apiKey = apiKey,
            apiSecret = apiSecret,
            env = normEnv,
            params = buildConditionalOrderAlgoParams(params)
          )
        )
      } else if (!submittedViaAlgo &&
        (OrderSafetyPolicy.isAmbiguousOrderOutcome(e) || isDuplicateClientOrderIdError(e.message.orEmpty()))
      ) {
        // Ambiguous submit: query by clientOrderId before doing anything else.
        // Never re-POST blindly; if the order exists, adopt it, otherwise
        // surface the ambiguity for manual reconciliation.
        val recovered = runCatching {
          delay(400L)
          getFuturesOrderByClientId(apiKey, apiSecret, normEnv, cleanSym, clientOrderId)
        }.getOrNull()
        if (recovered != null && recovered.opt("orderId")?.toString().orEmpty().isNotBlank()) {
          recovered
        } else {
          throw IllegalStateException(
            "AMBIGUOUS ORDER OUTCOME for $cleanSym $cleanSide $mappedType " +
              "(clientOrderId=$clientOrderId): ${e.message}. The order was NOT re-sent; " +
              "reconcile Binance orders/positions before retrying this intent.",
            e
          )
        }
      } else {
        throw e
      }
    }
    val orderId = if (submittedViaAlgo) {
      rawOrder.opt("algoId")?.toString().orEmpty().ifBlank { rawOrder.opt("orderId")?.toString().orEmpty() }
    } else {
      rawOrder.opt("orderId")?.toString().orEmpty().ifBlank { rawOrder.opt("algoId")?.toString().orEmpty() }
    }
    if (orderId.isBlank()) {
      throw IllegalStateException("Binance did not return an orderId for $cleanSym $cleanSide $mappedType.")
    }
    if (submittedViaAlgo || rawOrder.has("algoId")) {
      knownAlgoOrderIds.add(orderId)
    }

    // Step 9: Verify actual Binance order state via GET /fapi/v1/order (NEVER fabricate executedQty)
    var verifiedOrder = rawOrder
    var status = verifiedOrder.optString("status", verifiedOrder.optString("algoStatus", "NEW")).uppercase()
    var execQty = verifiedOrder.optString("executedQty", "0").toDoubleOrNull() ?: 0.0
    if (!submittedViaAlgo && mappedType == "MARKET" && execQty <= 0.0) {
      for (attempt in 0..1) {
        delay(if (attempt == 0) 250L else 500L)
        runCatching { getFuturesOrder(apiKey, apiSecret, normEnv, cleanSym, orderId) }
          .onSuccess { fetched ->
            verifiedOrder = fetched
            status = fetched.optString("status", status).uppercase()
            execQty = fetched.optString("executedQty", "0").toDoubleOrNull() ?: 0.0
          }
        if (execQty > 0.0 || status in setOf("FILLED", "CANCELED", "REJECTED", "EXPIRED")) break
      }
    }
    if (status in setOf("CANCELED", "REJECTED", "EXPIRED")) {
      if (req.reduceOnly && execQty > 0.0 && execQty < roundedQty - filters.stepSize / 2.0) {
        throw ClosePendingException(
          cleanSym, orderId, verifiedOrder.optString("avgPrice", "0").toDoubleOrNull() ?: 0.0, execQty,
          "CLOSE_PENDING_PARTIAL: $cleanSym close order $orderId was $status after " +
            "executing $execQty/$roundedQty; the remainder may still be open."
        )
      }
      throw IllegalStateException("Binance Futures order $orderId was $status and did not fill.")
    }
    if (mappedType == "MARKET" && execQty <= 0.0) {
      throw IllegalStateException("Binance MARKET order $orderId returned status=$status with executedQty=0.")
    }

    val avgPx = verifiedOrder.optString("avgPrice", "").toDoubleOrNull()?.takeIf { it > 0.0 }
      ?: verifiedOrder.optString("price", "").toDoubleOrNull()?.takeIf { it > 0.0 }
      ?: refPrice
    val cumQuote = verifiedOrder.optString("cumQuote", "").toDoubleOrNull()?.takeIf { it > 0.0 }
      ?: (execQty * avgPx)

    // Step 10: Confirm open position on /fapi/v2/positionRisk
    var positionConfirmed = req.reduceOnly
    if (req.reduceOnly && req.verifyFlatAfterClose && execQty > 0.0 &&
      status != "FILLED" && execQty < roundedQty - filters.stepSize / 2.0) {
      throw ClosePendingException(
        cleanSym, orderId, avgPx, execQty,
        "CLOSE_PENDING_PARTIAL: $cleanSym close order $orderId is $status after " +
          "executing $execQty/$roundedQty; the remainder may still be open."
      )
    }
    if (req.reduceOnly && req.verifyFlatAfterClose && execQty > 0.0 && status == "FILLED") {
      val riskList = runCatching { getFuturesPositionRisk(apiKey, apiSecret, normEnv, cleanSym) }
        .getOrElse {
          throw ClosePendingException(
            cleanSym, orderId, avgPx, execQty,
            "CLOSE_PENDING_VERIFY: $cleanSym close order $orderId filled but live position " +
              "could not be verified flat (${it.message}); sync before declaring success."
          )
        }
      val remaining = riskList.filter {
        abs(it.positionAmt) > filters.stepSize / 2.0 &&
          (!dualSidePosition || it.positionSide.equals(inferredPosSide, true)) &&
          ((inferredPosSide == "LONG" && it.positionAmt > 0.0) ||
            (inferredPosSide == "SHORT" && it.positionAmt < 0.0) || dualSidePosition)
      }.sumOf { abs(it.positionAmt) }
      if (remaining > filters.stepSize / 2.0) {
        throw ClosePendingException(
          cleanSym, orderId, avgPx, execQty,
          "CLOSE_PENDING_PARTIAL: $cleanSym close order $orderId filled $execQty but " +
            "$remaining remains open on Binance; position is not fully closed."
        )
      }
      positionConfirmed = true
    }
    if (!req.reduceOnly && execQty > 0.0) {
      val riskList = runCatching { getFuturesPositionRisk(apiKey, apiSecret, normEnv, cleanSym) }.getOrDefault(emptyList())
      positionConfirmed = riskList.any { abs(it.positionAmt) > 0.0 && (!dualSidePosition || it.positionSide.equals(inferredPosSide, true)) }
    }

    // Step 11: Place & verify Stop Loss and Take Profit brackets
    var slId: String? = null
    var tpId: String? = null
    var slVerified = false
    var tpVerified = false
    val warnings = mutableListOf<String>()

    if (!req.reduceOnly && execQty > 0.0) {
      // Once the entry has filled, bracket placement / emergency close must
      // complete even if the calling coroutine is cancelled (C3).
      withContext(NonCancellable) {
      val closeSide = if (cleanSide == "BUY") "SELL" else "BUY"
      val liveMarkPost = getFuturesMarkPrice(cleanSym, normEnv).takeIf { it > 0.0 } ?: avgPx.takeIf { it > 0.0 } ?: markPrice
      val sl = req.stopLoss
      val slRequested = sl != null && sl > 0.0
      var slError: String? = null
      if (slRequested) {
        val roundedSlRaw = roundStep(sl!!, filters.tickSize)
        // Last-resort only: if the mark crossed the stop during the fill, a
        // stop just beyond the mark is still protection; the direction was
        // already validated before entry, so this never invents a new stop.
        val roundedSl = sanitizeBracketStopPrice(roundedSlRaw, liveMarkPost, filters.tickSize, "STOP_MARKET", inferredPosSide)
        if (roundedSl != roundedSlRaw) {
          warnings.add("SL trigger adjusted $roundedSlRaw -> $roundedSl because the mark crossed it during entry")
        }
        val slClientId = OrderSafetyPolicy.deriveChildClientOrderId(clientOrderId, "SL")
        // Bounded retry with the SAME bracket clientOrderId (C2/C3).
        for (attempt in 0..1) {
          try {
            slId = placeBracketCloseOrder(
              apiKey, apiSecret, normEnv, cleanSym, closeSide, "STOP_MARKET",
              roundedSl, filters.tickSize, dualSidePosition, inferredPosSide, slClientId
            )
            slError = null
            break
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            slError = e.message
            if (attempt == 0) delay(500L)
          }
        }
        if (slId.isNullOrBlank()) warnings.add("SL bracket: $slError")
      }
      val tp = req.takeProfit
      val tpRequested = tp != null && tp > 0.0
      if (tpRequested) {
        val roundedTp = sanitizeBracketStopPrice(roundStep(tp!!, filters.tickSize), liveMarkPost, filters.tickSize, "TAKE_PROFIT_MARKET", inferredPosSide)
        try {
          tpId = placeBracketCloseOrder(
            apiKey, apiSecret, normEnv, cleanSym, closeSide, "TAKE_PROFIT_MARKET",
            roundedTp, filters.tickSize, dualSidePosition, inferredPosSide,
            OrderSafetyPolicy.deriveChildClientOrderId(clientOrderId, "TP")
          )
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          warnings.add("TP bracket: ${e.message}")
        }
      }

      if (!slId.isNullOrBlank() || !tpId.isNullOrBlank()) {
        var liveOpen = runCatching { getOpenOrders(apiKey, apiSecret, normEnv, cleanSym) }.getOrDefault(emptyList())
        slVerified = !slId.isNullOrBlank() && liveOpen.any {
          it.orderId == slId || it.clientOrderId == OrderSafetyPolicy.deriveChildClientOrderId(clientOrderId, "SL") ||
            (it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true))
        }
        tpVerified = !tpId.isNullOrBlank() && liveOpen.any {
          it.orderId == tpId || it.clientOrderId == OrderSafetyPolicy.deriveChildClientOrderId(clientOrderId, "TP") ||
            it.type.contains("TAKE_PROFIT", true)
        }
        if ((!slId.isNullOrBlank() && !slVerified) || (!tpId.isNullOrBlank() && !tpVerified)) {
          delay(220L)
          liveOpen = runCatching { getOpenOrders(apiKey, apiSecret, normEnv, cleanSym) }.getOrDefault(emptyList())
          if (!slVerified && !slId.isNullOrBlank()) {
            slVerified = liveOpen.any { it.orderId == slId || (it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true)) }
          }
          if (!tpVerified && !tpId.isNullOrBlank()) {
            tpVerified = liveOpen.any { it.orderId == tpId || it.type.contains("TAKE_PROFIT", true) }
          }
        }
        // A bracket id returned by Binance is proof of acceptance even if the
        // open-orders listing lags; only a placement failure is unprotected.
        if (!slId.isNullOrBlank() && !slVerified) {
          warnings.add("SL bracket $slId accepted by Binance but not yet visible in open orders")
        }
      }

      // C3: a filled entry whose stop-loss could not be placed is never left
      // as a mere warning — emergency-close reduce-only immediately.
      val bracketAction = OrderSafetyPolicy.bracketAction(
        stopLossRequested = slRequested,
        stopLossPlaced = !slId.isNullOrBlank(),
        takeProfitRequested = tpRequested,
        takeProfitPlaced = !tpId.isNullOrBlank()
      )
      if (bracketAction == OrderSafetyPolicy.BracketAction.EMERGENCY_CLOSE) {
        tpId?.takeIf { it.isNotBlank() }?.let { placedTp ->
          runCatching { cancelOrder(apiKey, apiSecret, normEnv, cleanSym, placedTp) }
        }
        val emergencyCloseId = try {
          placeFuturesOrder(
            apiKey = apiKey,
            apiSecret = apiSecret,
            env = normEnv,
            req = BinanceSpotOrderRequest(
              symbol = cleanSym,
              side = closeSide,
              type = "MARKET",
              quantity = execQty,
              marketCategory = "FUTURES",
              leverage = effectiveLev,
              marginType = effectiveMargin,
              reduceOnly = true,
              verifyFlatAfterClose = true,
              clientOrderId = OrderSafetyPolicy.deriveChildClientOrderId(clientOrderId, "EMG")
            )
          ).order.orderId
        } catch (e: CancellationException) {
          DirectTradingHalt.trip(
            normEnv,
            "Entry $orderId on $cleanSym filled without a stop-loss ($slError) and the " +
              "emergency close was cancelled. The position may be UNPROTECTED."
          )
          throw e
        } catch (e: Exception) {
          DirectTradingHalt.trip(
            normEnv,
            "Entry $orderId on $cleanSym filled without a stop-loss ($slError) and the " +
              "emergency reduce-only close failed: ${e.message}. The position may be UNPROTECTED."
          )
          throw IllegalStateException(
            "EMERGENCY: $cleanSym entry $orderId filled but the stop-loss bracket failed " +
              "($slError) and the emergency reduce-only close also failed (${e.message}). " +
              "Position may be UNPROTECTED — close/protect it on Binance immediately. " +
              "New direct entries on $normEnv are halted.",
            e
          )
        }
        throw IllegalStateException(
          "Entry $orderId on $cleanSym filled but the stop-loss bracket failed ($slError); " +
            "the position was emergency-closed reduce-only (close order $emergencyCloseId) " +
            "instead of being left unprotected."
        )
      }
      }
    }

    return PlaceBinanceOrderResponse(
      environment = normEnv,
      marketCategory = "FUTURES",
      order = PlacedBinanceOrderDto(
        symbol = verifiedOrder.optString("symbol", cleanSym),
        orderId = orderId,
        status = status,
        type = verifiedOrder.optString("type", mappedType),
        side = verifiedOrder.optString("side", cleanSide),
        positionSide = if (dualSidePosition) inferredPosSide else "BOTH",
        effectiveMarginType = effectiveMargin,
        dualSidePosition = dualSidePosition,
        positionConfirmed = positionConfirmed,
        stopLossVerified = slVerified,
        takeProfitVerified = tpVerified,
        price = verifiedOrder.optString("price", "").toDoubleOrNull()?.takeIf { it > 0.0 } ?: avgPx,
        origQty = verifiedOrder.optString("origQty", "").toDoubleOrNull() ?: roundedQty,
        executedQty = execQty,
        cummulativeQuoteQty = cumQuote,
        avgFillPrice = avgPx,
        commissionTotal = cumQuote * 0.0004,
        stopLossOrderId = slId,
        takeProfitOrderId = tpId,
        bracketWarning = warnings.takeIf { it.isNotEmpty() }?.joinToString("; ")
      )
    )
  }

  suspend fun placeSpotOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    side: String,
    orderType: String,
    quantity: Double?,
    quoteOrderQty: Double?,
    price: Double?,
    stopPrice: Double?,
    timeInForce: String? = "GTC",
    clientOrderId: String? = null
  ): PlaceBinanceOrderResponse {
    val normEnv = normalizeEnv(env)
    val hosts = spotHostsFor(normEnv)
    val cleanSym = symbol.uppercase()
    val cleanSide = if (side.equals("SELL", ignoreCase = true) || side.equals("SHORT", ignoreCase = true)) "SELL" else "BUY"
    // C2: mandatory idempotency key for this intent, reused across hosts.
    val resolvedClientOrderId = OrderSafetyPolicy.resolveClientOrderId(clientOrderId, null, "NMSO")

    if (cleanSide == "BUY") {
      DirectTradingHalt.checkEntryAllowed(normEnv)
      // C4 (Android part): single-order cap when the notional is knowable.
      val estNotional = quoteOrderQty?.takeIf { it > 0.0 }
        ?: if ((quantity ?: 0.0) > 0.0 && (price ?: 0.0) > 0.0) quantity!! * price!! else null
      if (estNotional != null) {
        OrderSafetyPolicy.exposureRejection(emptyList(), estNotional)
          ?.let { throw IllegalStateException(it) }
      }
    }

    val params = LinkedHashMap<String, String>().apply {
      put("symbol", cleanSym)
      put("side", cleanSide)
      put("type", orderType.uppercase())
      put("newClientOrderId", resolvedClientOrderId)
    }

    val mappedType = orderType.uppercase()
    if (mappedType == "LIMIT" || mappedType == "STOP_LOSS_LIMIT" || mappedType == "TAKE_PROFIT_LIMIT") {
      params["timeInForce"] = timeInForce?.takeIf { it.isNotBlank() } ?: "GTC"
      price?.takeIf { it > 0.0 }?.let { params["price"] = formatStep(it, 0.01) }
      stopPrice?.takeIf { it > 0.0 }?.let { params["stopPrice"] = formatStep(it, 0.01) }
    }

    quantity?.takeIf { it > 0.0 }?.let { params["quantity"] = formatStep(it, 0.001) }
    quoteOrderQty?.takeIf { it > 0.0 }?.let { params["quoteOrderQty"] = formatStep(it, 0.01) }

    val rawOrder = try {
      JSONObject(
        signedRequestAcrossHosts(
          hosts = hosts,
          path = "/api/v3/order",
          method = "POST",
          apiKey = apiKey,
          apiSecret = apiSecret,
          env = normEnv,
          params = params
        )
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (OrderSafetyPolicy.isAmbiguousOrderOutcome(e) || isDuplicateClientOrderIdError(e.message.orEmpty())) {
        // Query by clientOrderId first; never re-POST blindly (C2).
        val recovered = runCatching {
          delay(400L)
          getSpotOrderByClientId(apiKey, apiSecret, normEnv, cleanSym, resolvedClientOrderId)
        }.getOrNull()
        if (recovered != null && recovered.opt("orderId")?.toString().orEmpty().isNotBlank()) {
          recovered
        } else {
          throw IllegalStateException(
            "AMBIGUOUS ORDER OUTCOME for Spot $cleanSym $cleanSide $mappedType " +
              "(clientOrderId=$resolvedClientOrderId): ${e.message}. The order was NOT re-sent; " +
              "reconcile Binance orders/balances before retrying this intent.",
            e
          )
        }
      } else {
        throw e
      }
    }

    val orderId = rawOrder.opt("orderId")?.toString().orEmpty()
    if (orderId.isBlank()) {
      throw IllegalStateException("Binance Spot did not return an orderId for $cleanSym $cleanSide $mappedType.")
    }

    // Verify actual Spot order state via GET /api/v3/order
    var verifiedOrder = rawOrder
    var status = verifiedOrder.optString("status", "NEW").uppercase()
    var execQty = verifiedOrder.optString("executedQty", "0").toDoubleOrNull() ?: 0.0
    if (mappedType == "MARKET" && execQty <= 0.0) {
      for (attempt in 0..1) {
        delay(if (attempt == 0) 250L else 500L)
        runCatching { getSpotOrder(apiKey, apiSecret, normEnv, cleanSym, orderId) }
          .onSuccess { fetched ->
            verifiedOrder = fetched
            status = fetched.optString("status", status).uppercase()
            execQty = fetched.optString("executedQty", "0").toDoubleOrNull() ?: 0.0
          }
        if (execQty > 0.0 || status in setOf("FILLED", "CANCELED", "REJECTED", "EXPIRED")) break
      }
    }

    if (status in setOf("CANCELED", "REJECTED", "EXPIRED")) {
      throw IllegalStateException("Binance Spot order $orderId was $status and did not fill.")
    }

    val avgPx = verifiedOrder.optString("avgPrice", "").toDoubleOrNull()?.takeIf { it > 0.0 }
      ?: verifiedOrder.optString("price", "").toDoubleOrNull()?.takeIf { it > 0.0 }
      ?: 0.0
    val cumQuote = verifiedOrder.optString("cummulativeQuoteQty", "").toDoubleOrNull()
      ?: (execQty * avgPx)

    return PlaceBinanceOrderResponse(
      environment = normEnv,
      marketCategory = "SPOT",
      order = PlacedBinanceOrderDto(
        symbol = verifiedOrder.optString("symbol", cleanSym),
        orderId = orderId,
        status = status,
        type = verifiedOrder.optString("type", mappedType),
        side = verifiedOrder.optString("side", cleanSide),
        positionSide = "BOTH",
        effectiveMarginType = "ISOLATED",
        dualSidePosition = false,
        positionConfirmed = execQty > 0.0,
        stopLossVerified = false,
        takeProfitVerified = false,
        price = avgPx,
        origQty = verifiedOrder.optString("origQty", "").toDoubleOrNull() ?: 0.0,
        executedQty = execQty,
        cummulativeQuoteQty = cumQuote,
        avgFillPrice = avgPx,
        commissionTotal = cumQuote * 0.0004,
        stopLossOrderId = null,
        takeProfitOrderId = null,
        bracketWarning = null
      )
    )
  }

  suspend fun getSpotOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    orderId: String
  ): org.json.JSONObject {
    val normEnv = normalizeEnv(env)
    val hosts = spotHostsFor(normEnv)
    val params = LinkedHashMap<String, String>().apply {
      put("symbol", symbol.uppercase())
      put("orderId", orderId)
    }
    return JSONObject(
      signedRequestAcrossHosts(
        hosts = hosts,
        path = "/api/v3/order",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
  }

  /** Reconciliation lookup by clientOrderId after an ambiguous Spot submit (C2). */
  suspend fun getSpotOrderByClientId(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    clientOrderId: String
  ): org.json.JSONObject {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>().apply {
      put("symbol", symbol.uppercase())
      put("origClientOrderId", clientOrderId)
    }
    return JSONObject(
      signedRequestAcrossHosts(
        hosts = spotHostsFor(normEnv),
        path = "/api/v3/order",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
  }

  suspend fun cancelOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    orderId: String
  ) {
    val normEnv = normalizeEnv(env)
    val cleanSym = symbol.uppercase()
    val hosts = hostsFor(normEnv)
    val cancelAlgo: suspend () -> Unit = {
      val algoParams = LinkedHashMap<String, String>().apply {
        put("symbol", cleanSym)
        put("algoId", orderId)
      }
      signedRequestAcrossHosts(
        hosts = hosts,
        path = "/fapi/v1/algoOrder",
        method = "DELETE",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = algoParams
      )
    }

    if (knownAlgoOrderIds.contains(orderId)) {
      cancelAlgo()
      return
    }

    val params = LinkedHashMap<String, String>().apply {
      put("symbol", cleanSym)
      put("orderId", orderId)
    }
    try {
      signedRequestAcrossHosts(
        hosts = hosts,
        path = "/fapi/v1/order",
        method = "DELETE",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (isAlgoCancellationFallbackError(e.message.orEmpty())) {
        runCatching { cancelAlgo() }.onFailure { throw e }
      } else {
        throw e
      }
    }
  }

  suspend fun updateFuturesProtection(
    apiKey: String,
    apiSecret: String,
    env: String,
    req: UpdateFuturesProtectionRequest
  ): UpdateFuturesProtectionResponse {
    val normEnv = normalizeEnv(env)
    val cleanSym = req.symbol.uppercase()
    val posSide = if (req.positionSide.equals("SHORT", ignoreCase = true)) "SHORT" else "LONG"
    val closeSide = if (posSide == "SHORT") "BUY" else "SELL"

    val filters = getSymbolFilters(cleanSym, normEnv)
    val dualSidePosition = getPositionMode(apiKey, apiSecret, normEnv)
    val markPrice = getFuturesMarkPrice(cleanSym, normEnv)

    val updSl = (req.stopLoss ?: 0.0) > 0.0
    val updTp = (req.takeProfit ?: 0.0) > 0.0
    val roundedSl = if (updSl && req.stopLoss != null) roundStep(req.stopLoss, filters.tickSize) else null
    val roundedTp = if (updTp && req.takeProfit != null) roundStep(req.takeProfit, filters.tickSize) else null

    // Validate against current markPrice BEFORE canceling existing protection!
    if (roundedSl != null) {
      validateBracketTriggerVsMark("STOP_MARKET", roundedSl, closeSide, markPrice)
    }
    if (roundedTp != null) {
      validateBracketTriggerVsMark("TAKE_PROFIT_MARKET", roundedTp, closeSide, markPrice)
    }

    val existing = getOpenOrders(apiKey, apiSecret, normEnv, cleanSym)
    val canceledIds = mutableListOf<String>()
    val warnings = mutableListOf<String>()

    fun existingOfType(isSl: Boolean) = existing.filter { ord ->
      if (!ord.side.equals(closeSide, ignoreCase = true)) return@filter false
      val t = ord.type.uppercase()
      if (isSl) t == "STOP_MARKET" || t == "STOP" else t == "TAKE_PROFIT_MARKET" || t == "TAKE_PROFIT"
    }
    val oldSlOrders = existingOfType(isSl = true)
    val oldTpOrders = existingOfType(isSl = false)

    var slId: String? = null
    var tpId: String? = null
    val slClientId = OrderSafetyPolicy.resolveClientOrderId(null, null, "NMUP-SL")
    val tpClientId = OrderSafetyPolicy.resolveClientOrderId(null, null, "NMUP-TP")

    // H11/C3: place and confirm the NEW protection first; the old bracket is
    // cancelled only afterwards, so a failed replacement never leaves the
    // position unprotected. If Binance rejects a second closePosition order
    // while the old one exists, the old protection simply stays in place.
    if (roundedSl != null) {
      try {
        slId = placeBracketCloseOrder(
          apiKey, apiSecret, normEnv, cleanSym, closeSide, "STOP_MARKET",
          roundedSl, filters.tickSize, dualSidePosition, posSide, slClientId
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        warnings.add(
          if (oldSlOrders.isNotEmpty()) {
            "SL replace failed (${e.message}); previous SL kept in place."
          } else {
            "SL placement failed (${e.message}); position has NO stop-loss."
          }
        )
        if (oldSlOrders.isEmpty()) {
          DirectTradingHalt.trip(
            normEnv,
            "Protection update for $cleanSym could not place a stop-loss (${e.message}) " +
              "and no previous SL exists. The position may be UNPROTECTED."
          )
        }
      }
    }
    if (roundedTp != null) {
      try {
        tpId = placeBracketCloseOrder(
          apiKey, apiSecret, normEnv, cleanSym, closeSide, "TAKE_PROFIT_MARKET",
          roundedTp, filters.tickSize, dualSidePosition, posSide, tpClientId
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        warnings.add(
          if (oldTpOrders.isNotEmpty()) {
            "TP replace failed (${e.message}); previous TP kept in place."
          } else {
            "TP placement failed (${e.message})."
          }
        )
      }
    }

    // Only now cancel the superseded brackets (never the newly placed ones).
    suspend fun cancelSuperseded(oldOrders: List<BinanceOpenOrderDto>, newId: String?) {
      if (newId.isNullOrBlank()) return
      for (ord in oldOrders) {
        if (ord.orderId == newId) continue
        try {
          cancelOrder(apiKey, apiSecret, normEnv, cleanSym, ord.orderId)
          canceledIds.add(ord.orderId)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          warnings.add(
            "Cancel superseded ${ord.orderId}: ${e.message} (both old and new protection may be active; the nearer trigger wins)"
          )
        }
      }
    }
    if (roundedSl != null) cancelSuperseded(oldSlOrders, slId)
    if (roundedTp != null) cancelSuperseded(oldTpOrders, tpId)

    val postOpen = runCatching { getOpenOrders(apiKey, apiSecret, normEnv, cleanSym) }.getOrDefault(emptyList())
    // Match the NEW orders exactly; an old bracket must not false-verify.
    val slVerified = !slId.isNullOrBlank() && postOpen.any { it.orderId == slId || it.clientOrderId == slClientId }
    val tpVerified = !tpId.isNullOrBlank() && postOpen.any { it.orderId == tpId || it.clientOrderId == tpClientId }

    return UpdateFuturesProtectionResponse(
      environment = normEnv,
      marketCategory = "FUTURES",
      protection = UpdatedProtectionDto(
        symbol = cleanSym,
        canceledOrderIds = canceledIds,
        stopLossOrderId = slId,
        takeProfitOrderId = tpId,
        stopLoss = roundedSl,
        takeProfit = roundedTp,
        stopLossVerified = slVerified,
        takeProfitVerified = tpVerified,
        warnings = warnings
      )
    )
  }

  suspend fun diagnoseConnectivity(env: String): BinanceDiagnosticsResponse {
    val normEnv = normalizeEnv(env)
    val results = coroutineScope {
      hostsFor(normEnv).map { host ->
        async {
          val start = System.currentTimeMillis()
          try {
            val (code, body) = executeHttp("$host/fapi/v1/time")
            val latency = System.currentTimeMillis() - start
            val ok = code in 200..299
            BinanceDiagnosticHostDto(
              host = host,
              ok = ok,
              httpStatus = code,
              geoRestricted451 = code == 451,
              latencyMs = latency,
              detail = when {
                ok -> "Direct device -> USD-M Futures OK"
                code == 451 -> "HTTP 451 geo-restricted on device IP"
                else -> parseBinanceErrorMessage(code, body)
              }
            )
          } catch (e: Exception) {
            BinanceDiagnosticHostDto(
              host = host,
              ok = false,
              httpStatus = 0,
              geoRestricted451 = false,
              latencyMs = System.currentTimeMillis() - start,
              detail = e.message ?: "Network error"
            )
          }
        }
      }.awaitAll()
    }
    return BinanceDiagnosticsResponse(
      environment = normEnv,
      market = "FUTURES",
      cloudflareColo = "DEVICE_DIRECT",
      cloudflareCountry = Locale.getDefault().country.ifBlank { "LOCAL" },
      tradingReachable = results.any { it.ok },
      geoRestrictedDetected = results.any { it.geoRestricted451 },
      hosts = results
    )
  }

  companion object {
    const val DEFAULT_RECV_WINDOW_MS = 15_000L
    const val SAFE_BEHIND_BUFFER_MS = 400L

    val MAINNET_HOSTS = BinanceEnvironment.MAINNET.futuresHosts
    // Allowlist only: classic testnet + Demo Trading host. Never production.
    val TESTNET_HOSTS = BinanceEnvironment.TESTNET.futuresHosts
    val SPOT_MAINNET_HOSTS = listOf(
      "https://api.binance.com",
      "https://api1.binance.com",
      "https://api2.binance.com",
      "https://api3.binance.com"
    )
    val SPOT_TESTNET_HOSTS = listOf("https://testnet.binance.vision")
    val SAPI_HOSTS = listOf("https://api.binance.com", "https://api1.binance.com")

    /**
     * Strict environment parsing: an unknown value is rejected outright
     * instead of silently becoming TESTNET, so a key can never be sent to
     * the wrong environment's hosts by accident.
     */
    fun normalizeEnv(env: String): String = BinanceEnvironment.requireStrict(env).name

    private fun spotHostsFor(env: String): List<String> =
      if (normalizeEnv(env) == "TESTNET") SPOT_TESTNET_HOSTS else SPOT_MAINNET_HOSTS

    /**
     * Computes a conservative local-to-Binance clock offset that guarantees signed timestamps stay
     * slightly BEHIND Binance's serverTime (avoiding -1021 "1000ms ahead" even when cold TLS
     * handshakes inflate t1 - t0 asymmetrically on mobile networks).
     */
    fun computeSafeServerOffsetMs(
      serverTimeMs: Long,
      @Suppress("UNUSED_PARAMETER") t0Ms: Long,
      t1Ms: Long,
      safetyBehindMs: Long = SAFE_BEHIND_BUFFER_MS
    ): Long {
      return (serverTimeMs - t1Ms) - safetyBehindMs
    }

    fun isTimestampError(t: Throwable): Boolean {
      val msg = t.message.orEmpty()
      return msg.contains("-1021") ||
        msg.contains("Timestamp for this request", ignoreCase = true) ||
        msg.contains("outside of the recvWindow", ignoreCase = true)
    }

    fun hmacSha256Hex(payload: String, secret: String): String {
      val mac = Mac.getInstance("HmacSHA256")
      mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
      val raw = mac.doFinal(payload.toByteArray(StandardCharsets.UTF_8))
      val sb = StringBuilder(raw.size * 2)
      for (b in raw) {
        sb.append(String.format(Locale.US, "%02x", b))
      }
      return sb.toString()
    }

    fun maskApiKey(apiKey: String): String {
      if (apiKey.length <= 8) return "****"
      return "${apiKey.take(4)}****${apiKey.takeLast(4)}"
    }

    fun roundStep(value: Double, stepSize: Double): Double {
      if (stepSize <= 0.0 || !value.isFinite()) return value
      val precision = max(0, (-log10(stepSize)).roundToInt())
      val stepped = floor(value / stepSize + 1e-9) * stepSize
      val factor = Math.pow(10.0, precision.toDouble())
      return kotlin.math.round(stepped * factor) / factor
    }

    fun ceilStep(value: Double, stepSize: Double): Double {
      if (stepSize <= 0.0 || !value.isFinite() || value <= 0.0) return value
      val precision = max(0, (-log10(stepSize)).roundToInt())
      val stepped = ceil((value - 1e-12) / stepSize) * stepSize
      val factor = Math.pow(10.0, precision.toDouble())
      return kotlin.math.round(stepped * factor) / factor
    }

    fun formatStep(value: Double, stepSize: Double): String {
      val rounded = roundStep(value, stepSize)
      if (stepSize <= 0.0) return rounded.toString()
      val precision = max(0, (-log10(stepSize)).roundToInt())
      return String.format(Locale.US, "%.${precision}f", rounded)
    }

    fun parseBinanceErrorMessage(code: Int, body: String): String {
      return try {
        val obj = JSONObject(body)
        val errCode = if (obj.has("code")) "/${obj.opt("code")}" else ""
        val errMsg = obj.optString("msg", "").ifBlank {
          if (code == 403) "Edge WAF HTTP 403" else "Binance HTTP $code"
        }
        "Binance Futures API error ($code$errCode): $errMsg"
      } catch (_: Exception) {
        val errMsg = if (code == 403) "Edge WAF HTTP 403" else "Binance HTTP $code"
        "Binance Futures API error ($code): $errMsg"
      }
    }

    fun isBinanceCredentialRejection(t: Throwable): Boolean {
      if (t is SecurityException) return true
      val rawBody = if (t is retrofit2.HttpException) {
        runCatching {
          t.response()?.errorBody()?.source()?.let { src ->
            src.peek().readUtf8()
          }.orEmpty()
        }.getOrDefault("")
      } else ""
      val combined = "${t.message.orEmpty()} $rawBody"
      return combined.contains("SECURITY REJECTION", ignoreCase = true) ||
        combined.contains("no-withdrawal", ignoreCase = true) ||
        combined.contains("Futures trading enabled", ignoreCase = true) ||
        combined.contains("canTrade=false", ignoreCase = true) ||
        combined.contains("-2015") ||
        combined.contains("-2014")
    }

    fun isTimeoutError(t: Throwable): Boolean {
      var cur: Throwable? = t
      while (cur != null) {
        if (cur is java.net.SocketTimeoutException || cur is kotlinx.coroutines.TimeoutCancellationException) {
          return true
        }
        if (cur is retrofit2.HttpException && cur.code() == 504) {
          return true
        }
        val rawBody = if (cur is retrofit2.HttpException) {
          runCatching {
            cur.response()?.errorBody()?.source()?.let { src ->
              src.peek().readUtf8()
            }.orEmpty()
          }.getOrDefault("")
        } else ""
        val combined = "${cur.message.orEmpty()} $rawBody"
        if (combined.contains("GEMINI_AI_TIMEOUT", ignoreCase = true) ||
          combined.contains("WORKER_CYCLE_TIMEOUT", ignoreCase = true) ||
          combined.contains("timed out", ignoreCase = true) ||
          combined.contains("deadline exceeded", ignoreCase = true) ||
          combined.trim().equals("timeout", ignoreCase = true)
        ) {
          return true
        }
        cur = cur.cause
      }
      return false
    }

    fun isGeminiAiError(t: Throwable): Boolean {
      var cur: Throwable? = t
      while (cur != null) {
        val rawBody = if (cur is retrofit2.HttpException) {
          runCatching {
            cur.response()?.errorBody()?.source()?.let { src ->
              src.peek().readUtf8()
            }.orEmpty()
          }.getOrDefault("")
        } else ""
        val combined = "${cur.message.orEmpty()} $rawBody"
        if (combined.contains("GEMINI_AI_", ignoreCase = true) ||
          combined.contains("GEMINI_API_KEY", ignoreCase = true) ||
          combined.contains("Gemini API HTTP", ignoreCase = true) ||
          combined.contains("Gemini AI", ignoreCase = true) ||
          combined.contains("experiencing high demand", ignoreCase = true) ||
          combined.contains("generativelanguage.googleapis.com", ignoreCase = true)
        ) {
          return true
        }
        cur = cur.cause
      }
      return false
    }

    /**
     * True only for a definitive pre-execution edge block (WAF 403 / geo 451
     * as reported by the Worker). A bare 502/503 is ambiguous (C6) and must
     * never be treated as proof the Worker did not execute.
     */
    fun isWorkerEdgeBlocked(t: Throwable): Boolean =
      OrderSafetyPolicy.isDefinitiveEdgeBlock(t)

    fun isAlgoOrderUnsupportedError(message: String): Boolean {
      return message.contains("-4120") ||
        message.contains("Algo Order API", ignoreCase = true) ||
        message.contains("not supported for this endpoint", ignoreCase = true)
    }

    fun isAlgoCancellationFallbackError(message: String): Boolean {
      return isAlgoOrderUnsupportedError(message) || message.contains("-2011")
    }

    fun isDuplicateClientOrderIdError(message: String): Boolean {
      val msg = message.lowercase()
      return msg.contains("duplicate") && msg.contains("client") ||
        msg.contains("clientorderid") && (msg.contains("exist") || msg.contains("already")) ||
        msg.contains("clientalgoid") && (msg.contains("exist") || msg.contains("already"))
    }

    fun buildBracketOrderParams(
      symbol: String,
      side: String,
      type: String,
      formattedTrigger: String,
      dualSidePosition: Boolean,
      positionSide: String,
      useAlgoEndpoint: Boolean,
      clientOrderId: String? = null
    ): LinkedHashMap<String, String> = LinkedHashMap<String, String>().apply {
      if (useAlgoEndpoint) {
        put("algoType", "CONDITIONAL")
      }
      put("symbol", symbol.uppercase())
      put("side", side)
      put("type", type)
      // C2: idempotency key on every bracket (clientAlgoId on the Algo API).
      OrderSafetyPolicy.sanitizeClientOrderId(clientOrderId)?.let { id ->
        put(if (useAlgoEndpoint) "clientAlgoId" else "newClientOrderId", id)
      }
      if (useAlgoEndpoint) {
        put("triggerPrice", formattedTrigger)
      } else {
        put("stopPrice", formattedTrigger)
      }
      put("closePosition", "true")
      put("workingType", "MARK_PRICE")
      put("priceProtect", "TRUE")
      if (dualSidePosition) {
        put("positionSide", positionSide)
      }
    }

    fun buildConditionalOrderAlgoParams(standardParams: Map<String, String>): LinkedHashMap<String, String> =
      LinkedHashMap<String, String>().apply {
        put("algoType", "CONDITIONAL")
        standardParams["symbol"]?.let { put("symbol", it) }
        standardParams["side"]?.let { put("side", it) }
        standardParams["type"]?.let { put("type", it) }
        standardParams["quantity"]?.let { put("quantity", it) }
        standardParams["positionSide"]?.let { put("positionSide", it) }
        standardParams["reduceOnly"]?.let { put("reduceOnly", it) }
        standardParams["price"]?.let { put("price", it) }
        standardParams["timeInForce"]?.let { put("timeInForce", it) }
        standardParams["stopPrice"]?.let { put("triggerPrice", it) }
        // C2: carry the same idempotency key onto the Algo endpoint.
        standardParams["newClientOrderId"]?.let { put("clientAlgoId", it) }
        put("workingType", "MARK_PRICE")
        put("priceProtect", "TRUE")
      }

    fun parseOpenOrderFields(
      symbol: String,
      orderId: String,
      algoId: String,
      side: String,
      type: String,
      orderType: String,
      algoType: String,
      status: String,
      algoStatus: String,
      price: String,
      stopPrice: String,
      triggerPrice: String,
      origQty: String,
      quantity: String,
      executedQty: String,
      time: Long,
      createTime: Long,
      updateTime: Long,
      isAlgo: Boolean,
      clientOrderId: String = "",
      positionSide: String = "",
      reduceOnly: Boolean = false
    ): BinanceOpenOrderDto {
      val id = if (isAlgo) algoId.ifBlank { orderId } else orderId.ifBlank { algoId }
      val resolvedType = if (isAlgo) {
        orderType.ifBlank { type.ifBlank { algoType } }
      } else {
        type
      }
      val resolvedStatus = if (isAlgo) {
        algoStatus.ifBlank { status.ifBlank { "NEW" } }
      } else {
        status
      }
      val resolvedTrigger = if (isAlgo) {
        triggerPrice.toDoubleOrNull() ?: stopPrice.toDoubleOrNull() ?: 0.0
      } else {
        stopPrice.toDoubleOrNull() ?: 0.0
      }
      val resolvedQty = if (isAlgo) {
        quantity.toDoubleOrNull() ?: origQty.toDoubleOrNull() ?: 0.0
      } else {
        origQty.toDoubleOrNull() ?: 0.0
      }
      val resolvedTime = if (isAlgo) {
        when {
          createTime > 0L -> createTime
          updateTime > 0L -> updateTime
          else -> time
        }
      } else {
        time
      }
      return BinanceOpenOrderDto(
        symbol = symbol,
        orderId = id,
        side = side,
        type = resolvedType,
        status = resolvedStatus,
        price = price.toDoubleOrNull() ?: 0.0,
        stopPrice = resolvedTrigger,
        origQty = resolvedQty,
        executedQty = executedQty.toDoubleOrNull() ?: 0.0,
        time = resolvedTime,
        clientOrderId = clientOrderId,
        positionSide = positionSide,
        reduceOnly = reduceOnly
      )
    }

    fun parseOpenOrderJson(o: JSONObject, isAlgo: Boolean): BinanceOpenOrderDto {
      return parseOpenOrderFields(
        symbol = o.optString("symbol", ""),
        orderId = o.opt("orderId")?.toString().orEmpty(),
        algoId = o.opt("algoId")?.toString().orEmpty(),
        side = o.optString("side", ""),
        type = o.optString("type", ""),
        orderType = o.optString("orderType", ""),
        algoType = o.optString("algoType", ""),
        status = o.optString("status", ""),
        algoStatus = o.optString("algoStatus", ""),
        price = o.optString("price", "0"),
        stopPrice = o.optString("stopPrice", "0"),
        triggerPrice = o.optString("triggerPrice", ""),
        origQty = o.optString("origQty", "0"),
        quantity = o.optString("quantity", ""),
        executedQty = o.optString("executedQty", "0"),
        time = o.optLong("time", 0L),
        createTime = o.optLong("createTime", 0L),
        updateTime = o.optLong("updateTime", 0L),
        isAlgo = isAlgo,
        clientOrderId = o.optString("clientOrderId", "").ifBlank { o.optString("clientAlgoId", "") },
        positionSide = o.optString("positionSide", ""),
        reduceOnly = o.optBoolean("reduceOnly", false) || o.optString("reduceOnly", "").equals("true", true)
      )
    }
  }
}

