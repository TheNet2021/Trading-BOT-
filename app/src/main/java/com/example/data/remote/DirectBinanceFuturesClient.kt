package com.example.data.remote

import kotlinx.coroutines.Dispatchers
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
    val cachedAtMs: Long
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

  private fun normalizeEnv(env: String): String =
    if (env.equals("MAINNET", ignoreCase = true)) "MAINNET" else "TESTNET"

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

  private suspend fun requestAcrossHosts(
    hosts: List<String>,
    pathAndQuery: String,
    method: String = "GET",
    apiKey: String? = null,
    formBody: String? = null
  ): String {
    var lastError: Exception? = null
    for (host in hosts) {
      val url = "$host$pathAndQuery"
      for (attempt in 0..1) {
        try {
          val (code, body) = executeHttp(url, method, apiKey, formBody)
          if (code in 200..299) {
            return body
          }
          if (code == 429 || code == 418) {
            if (attempt == 0) {
              delay(1100L)
              continue
            }
          }
          val parsedErr = parseBinanceErrorMessage(code, body)
          val err = IllegalStateException(parsedErr)
          lastError = err
          val retryableHostError = code == 403 || code == 451 || code >= 500 || code == 429
          if (retryableHostError) break else throw err
        } catch (e: Exception) {
          if (e is IllegalStateException && e.message?.contains("Binance Futures") == true &&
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
    for (retry in 0..1) {
      val signedPayload = buildSignedParams(params, apiSecret, normEnv)
      try {
        return if (method.equals("POST", ignoreCase = true)) {
          requestAcrossHosts(hosts, path, method = "POST", apiKey = apiKey, formBody = signedPayload)
        } else {
          val sep = if (path.contains("?")) "&" else "?"
          requestAcrossHosts(hosts, "$path$sep$signedPayload", method = method, apiKey = apiKey)
        }
      } catch (e: Exception) {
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
        val mark = p.optString("markPrice", "").toDoubleOrNull() ?: entry
        val lev = max(1, p.optString("leverage", "1").toDoubleOrNull()?.roundToInt() ?: 1)
        val upnl = p.optString("unrealizedProfit", "0").toDoubleOrNull() ?: 0.0
        val notional = abs(p.optString("notional", "").toDoubleOrNull() ?: (amt * mark))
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
            notional = notional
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
  ): List<BinanceOpenOrderDto> {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>()
    if (!symbol.isNullOrBlank()) params["symbol"] = symbol.uppercase()
    val arr = JSONArray(
      signedRequestAcrossHosts(
        hosts = hostsFor(normEnv),
        path = "/fapi/v1/openOrders",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
    val out = mutableListOf<BinanceOpenOrderDto>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      out.add(
        BinanceOpenOrderDto(
          symbol = o.optString("symbol", ""),
          orderId = o.opt("orderId")?.toString().orEmpty(),
          side = o.optString("side", ""),
          type = o.optString("type", ""),
          status = o.optString("status", ""),
          price = o.optString("price", "0").toDoubleOrNull() ?: 0.0,
          stopPrice = o.optString("stopPrice", "0").toDoubleOrNull() ?: 0.0,
          origQty = o.optString("origQty", "0").toDoubleOrNull() ?: 0.0,
          executedQty = o.optString("executedQty", "0").toDoubleOrNull() ?: 0.0,
          time = o.optLong("time", 0L)
        )
      )
    }
    return out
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
          notional = abs(amt * mark)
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
          "MIN_NOTIONAL", "NOTIONAL" -> {
            minNotional = f.optString("notional", f.optString("minNotional", "5")).toDoubleOrNull() ?: 5.0
          }
        }
      }
      val entry = SymbolFilters(sym, stepSize, minQty, maxQty, tickSize, minNotional, now)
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

  private suspend fun getSymbolFilters(symbol: String, env: String): SymbolFilters {
    val normEnv = normalizeEnv(env)
    val cleanSym = symbol.uppercase()
    val cacheKey = "${normEnv}_$cleanSym"
    val now = System.currentTimeMillis()
    val cached = symbolFilterCache[cacheKey]
    if (cached != null && now - cached.cachedAtMs < 600_000L) {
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
    positionSide: String
  ): String {
    val normEnv = normalizeEnv(env)
    var currentStop = stopPrice
    var lastErr: Exception? = null
    for (attempt in 0..1) {
      val params = LinkedHashMap<String, String>().apply {
        put("symbol", symbol.uppercase())
        put("side", side)
        put("type", type)
        put("stopPrice", formatStep(currentStop, tickSize))
        put("closePosition", "true")
        put("workingType", "MARK_PRICE")
        put("priceProtect", "TRUE")
        if (dualSidePosition) {
          put("positionSide", positionSide)
        }
      }
      try {
        val res = JSONObject(
          signedRequestAcrossHosts(
            hosts = hostsFor(normEnv),
            path = "/fapi/v1/order",
            method = "POST",
            apiKey = apiKey,
            apiSecret = apiSecret,
            env = normEnv,
            params = params
          )
        )
        return res.opt("orderId")?.toString().orEmpty()
      } catch (e: Exception) {
        lastErr = e
        val msg = e.message.orEmpty()
        if (attempt == 0 && msg.contains("-2021")) {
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

  suspend fun placeFuturesOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    req: BinanceSpotOrderRequest
  ): PlaceBinanceOrderResponse {
    val normEnv = normalizeEnv(env)
    val hosts = hostsFor(normEnv)
    val cleanSym = req.symbol.uppercase()
    val cleanSide = if (req.side.equals("SELL", ignoreCase = true) || req.side.equals("SHORT", ignoreCase = true)) "SELL" else "BUY"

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

    // Step 8: Submit signed order to Binance
    val rawOrder = JSONObject(
      signedRequestAcrossHosts(
        hosts = hosts,
        path = "/fapi/v1/order",
        method = "POST",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
    val orderId = rawOrder.opt("orderId")?.toString().orEmpty()
    if (orderId.isBlank()) {
      throw IllegalStateException("Binance did not return an orderId for $cleanSym $cleanSide $mappedType.")
    }

    // Step 9: Verify actual Binance order state via GET /fapi/v1/order (NEVER fabricate executedQty)
    var verifiedOrder = rawOrder
    var status = verifiedOrder.optString("status", "NEW").uppercase()
    var execQty = verifiedOrder.optString("executedQty", "0").toDoubleOrNull() ?: 0.0
    if (mappedType == "MARKET" && execQty <= 0.0) {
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
      val closeSide = if (cleanSide == "BUY") "SELL" else "BUY"
      val liveMarkPost = getFuturesMarkPrice(cleanSym, normEnv).takeIf { it > 0.0 } ?: avgPx.takeIf { it > 0.0 } ?: markPrice
      val sl = req.stopLoss
      if (sl != null && sl > 0.0) {
        val roundedSl = sanitizeBracketStopPrice(roundStep(sl, filters.tickSize), liveMarkPost, filters.tickSize, "STOP_MARKET", inferredPosSide)
        runCatching {
          placeBracketCloseOrder(apiKey, apiSecret, normEnv, cleanSym, closeSide, "STOP_MARKET", roundedSl, filters.tickSize, dualSidePosition, inferredPosSide)
        }.onSuccess { slId = it }.onFailure { warnings.add("SL bracket: ${it.message}") }
      }
      val tp = req.takeProfit
      if (tp != null && tp > 0.0) {
        val roundedTp = sanitizeBracketStopPrice(roundStep(tp, filters.tickSize), liveMarkPost, filters.tickSize, "TAKE_PROFIT_MARKET", inferredPosSide)
        runCatching {
          placeBracketCloseOrder(apiKey, apiSecret, normEnv, cleanSym, closeSide, "TAKE_PROFIT_MARKET", roundedTp, filters.tickSize, dualSidePosition, inferredPosSide)
        }.onSuccess { tpId = it }.onFailure { warnings.add("TP bracket: ${it.message}") }
      }

      if (!slId.isNullOrBlank() || !tpId.isNullOrBlank()) {
        var liveOpen = runCatching { getOpenOrders(apiKey, apiSecret, normEnv, cleanSym) }.getOrDefault(emptyList())
        slVerified = !slId.isNullOrBlank() && liveOpen.any { it.orderId == slId || (it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true)) }
        tpVerified = !tpId.isNullOrBlank() && liveOpen.any { it.orderId == tpId || it.type.contains("TAKE_PROFIT", true) }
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
    timeInForce: String? = "GTC"
  ): PlaceBinanceOrderResponse {
    val normEnv = normalizeEnv(env)
    val hosts = spotHostsFor(normEnv)
    val cleanSym = symbol.uppercase()
    val cleanSide = if (side.equals("SELL", ignoreCase = true) || side.equals("SHORT", ignoreCase = true)) "SELL" else "BUY"

    val params = LinkedHashMap<String, String>().apply {
      put("symbol", cleanSym)
      put("side", cleanSide)
      put("type", orderType.uppercase())
    }

    val mappedType = orderType.uppercase()
    if (mappedType == "LIMIT" || mappedType == "STOP_LOSS_LIMIT" || mappedType == "TAKE_PROFIT_LIMIT") {
      params["timeInForce"] = timeInForce.takeIf { it.isNotBlank() } ?: "GTC"
      price?.takeIf { it > 0.0 }?.let { params["price"] = formatStep(it, 0.01) }
      stopPrice?.takeIf { it > 0.0 }?.let { params["stopPrice"] = formatStep(it, 0.01) }
    }

    quantity?.takeIf { it > 0.0 }?.let { params["quantity"] = formatStep(it, 0.001) }
    quoteOrderQty?.takeIf { it > 0.0 }?.let { params["quoteOrderQty"] = formatStep(it, 0.01) }

    val rawOrder = JSONObject(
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

  suspend fun cancelOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    orderId: String
  ) {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>().apply {
      put("symbol", symbol.uppercase())
      put("orderId", orderId)
    }
    signedRequestAcrossHosts(
      hosts = hostsFor(normEnv),
      path = "/fapi/v1/order",
      method = "DELETE",
      apiKey = apiKey,
      apiSecret = apiSecret,
      env = normEnv,
      params = params
    )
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

    for (ord in existing) {
      if (!ord.side.equals(closeSide, ignoreCase = true)) continue
      val t = ord.type.uppercase()
      val isSl = t == "STOP_MARKET" || t == "STOP"
      val isTp = t == "TAKE_PROFIT_MARKET" || t == "TAKE_PROFIT"
      if ((roundedSl != null && isSl) || (roundedTp != null && isTp)) {
        runCatching {
          cancelOrder(apiKey, apiSecret, normEnv, cleanSym, ord.orderId)
          canceledIds.add(ord.orderId)
        }.onFailure { warnings.add("Cancel ${ord.orderId}: ${it.message}") }
      }
    }

    var slId: String? = null
    var tpId: String? = null

    if (roundedSl != null) {
      runCatching {
        placeBracketCloseOrder(apiKey, apiSecret, normEnv, cleanSym, closeSide, "STOP_MARKET", roundedSl, filters.tickSize, dualSidePosition, posSide)
      }.onSuccess { slId = it }.onFailure { warnings.add("SL replace: ${it.message}") }
    }
    if (roundedTp != null) {
      runCatching {
        placeBracketCloseOrder(apiKey, apiSecret, normEnv, cleanSym, closeSide, "TAKE_PROFIT_MARKET", roundedTp, filters.tickSize, dualSidePosition, posSide)
      }.onSuccess { tpId = it }.onFailure { warnings.add("TP replace: ${it.message}") }
    }

    val postOpen = runCatching { getOpenOrders(apiKey, apiSecret, normEnv, cleanSym) }.getOrDefault(emptyList())
    val slVerified = !slId.isNullOrBlank() && postOpen.any { it.orderId == slId || (it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true)) }
    val tpVerified = !tpId.isNullOrBlank() && postOpen.any { it.orderId == tpId || it.type.contains("TAKE_PROFIT", true) }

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

    val MAINNET_HOSTS = listOf(
      "https://fapi.binance.com",
      "https://fapi1.binance.com",
      "https://fapi2.binance.com",
      "https://fapi3.binance.com"
    )
    val TESTNET_HOSTS = listOf("https://testnet.binancefuture.com")
    val SPOT_MAINNET_HOSTS = listOf(
      "https://api.binance.com",
      "https://api1.binance.com",
      "https://api2.binance.com",
      "https://api3.binance.com"
    )
    val SPOT_TESTNET_HOSTS = listOf("https://testnet.binance.vision")
    val SAPI_HOSTS = listOf("https://api.binance.com", "https://api1.binance.com")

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

    fun isWorkerEdgeBlocked(t: Throwable): Boolean {
      if (isBinanceCredentialRejection(t) || isTimeoutError(t) || isGeminiAiError(t)) {
        return false
      }
      if (t is retrofit2.HttpException) {
        val code = t.code()
        if (code == 403 || code == 451 || code == 502 || code == 503) {
          return true
        }
      }
      val msg = t.message.orEmpty()
      return msg.contains("Edge WAF", ignoreCase = true) ||
        msg.contains("wafBlocked", ignoreCase = true) ||
        msg.contains("Binance Futures API error (403)", ignoreCase = true) ||
        msg.contains("Binance HTTP 403", ignoreCase = true) ||
        msg.contains("(451)") ||
        msg.contains("restricted location", ignoreCase = true) ||
        msg.contains("HTTP 502", ignoreCase = true)
    }
  }
}

=======
package com.example.data.remote

import kotlinx.coroutines.Dispatchers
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
    val cachedAtMs: Long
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

  private fun normalizeEnv(env: String): String =
    if (env.equals("MAINNET", ignoreCase = true)) "MAINNET" else "TESTNET"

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

  private suspend fun requestAcrossHosts(
    hosts: List<String>,
    pathAndQuery: String,
    method: String = "GET",
    apiKey: String? = null,
    formBody: String? = null
  ): String {
    var lastError: Exception? = null
    for (host in hosts) {
      val url = "$host$pathAndQuery"
      for (attempt in 0..1) {
        try {
          val (code, body) = executeHttp(url, method, apiKey, formBody)
          if (code in 200..299) {
            return body
          }
          if (code == 429 || code == 418) {
            if (attempt == 0) {
              delay(1100L)
              continue
            }
          }
          val parsedErr = parseBinanceErrorMessage(code, body)
          val err = IllegalStateException(parsedErr)
          lastError = err
          val retryableHostError = code == 403 || code == 451 || code >= 500 || code == 429
          if (retryableHostError) break else throw err
        } catch (e: Exception) {
          if (e is IllegalStateException && e.message?.contains("Binance Futures") == true &&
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
    for (retry in 0..1) {
      val signedPayload = buildSignedParams(params, apiSecret, normEnv)
      try {
        return if (method.equals("POST", ignoreCase = true)) {
          requestAcrossHosts(hosts, path, method = "POST", apiKey = apiKey, formBody = signedPayload)
        } else {
          val sep = if (path.contains("?")) "&" else "?"
          requestAcrossHosts(hosts, "$path$sep$signedPayload", method = method, apiKey = apiKey)
        }
      } catch (e: Exception) {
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
        val mark = p.optString("markPrice", "").toDoubleOrNull() ?: entry
        val lev = max(1, p.optString("leverage", "1").toDoubleOrNull()?.roundToInt() ?: 1)
        val upnl = p.optString("unrealizedProfit", "0").toDoubleOrNull() ?: 0.0
        val notional = abs(p.optString("notional", "").toDoubleOrNull() ?: (amt * mark))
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
            notional = notional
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
  ): List<BinanceOpenOrderDto> {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>()
    if (!symbol.isNullOrBlank()) params["symbol"] = symbol.uppercase()
    val arr = JSONArray(
      signedRequestAcrossHosts(
        hosts = hostsFor(normEnv),
        path = "/fapi/v1/openOrders",
        method = "GET",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
    val out = mutableListOf<BinanceOpenOrderDto>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      out.add(
        BinanceOpenOrderDto(
          symbol = o.optString("symbol", ""),
          orderId = o.opt("orderId")?.toString().orEmpty(),
          side = o.optString("side", ""),
          type = o.optString("type", ""),
          status = o.optString("status", ""),
          price = o.optString("price", "0").toDoubleOrNull() ?: 0.0,
          stopPrice = o.optString("stopPrice", "0").toDoubleOrNull() ?: 0.0,
          origQty = o.optString("origQty", "0").toDoubleOrNull() ?: 0.0,
          executedQty = o.optString("executedQty", "0").toDoubleOrNull() ?: 0.0,
          time = o.optLong("time", 0L)
        )
      )
    }
    return out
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
          notional = abs(amt * mark)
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
          "MIN_NOTIONAL", "NOTIONAL" -> {
            minNotional = f.optString("notional", f.optString("minNotional", "5")).toDoubleOrNull() ?: 5.0
          }
        }
      }
      val entry = SymbolFilters(sym, stepSize, minQty, maxQty, tickSize, minNotional, now)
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

  private suspend fun getSymbolFilters(symbol: String, env: String): SymbolFilters {
    val normEnv = normalizeEnv(env)
    val cleanSym = symbol.uppercase()
    val cacheKey = "${normEnv}_$cleanSym"
    val now = System.currentTimeMillis()
    val cached = symbolFilterCache[cacheKey]
    if (cached != null && now - cached.cachedAtMs < 600_000L) {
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
    positionSide: String
  ): String {
    val normEnv = normalizeEnv(env)
    var currentStop = stopPrice
    var lastErr: Exception? = null
    for (attempt in 0..1) {
      val params = LinkedHashMap<String, String>().apply {
        put("symbol", symbol.uppercase())
        put("side", side)
        put("type", type)
        put("stopPrice", formatStep(currentStop, tickSize))
        put("closePosition", "true")
        put("workingType", "MARK_PRICE")
        put("priceProtect", "TRUE")
        if (dualSidePosition) {
          put("positionSide", positionSide)
        }
      }
      try {
        val res = JSONObject(
          signedRequestAcrossHosts(
            hosts = hostsFor(normEnv),
            path = "/fapi/v1/order",
            method = "POST",
            apiKey = apiKey,
            apiSecret = apiSecret,
            env = normEnv,
            params = params
          )
        )
        return res.opt("orderId")?.toString().orEmpty()
      } catch (e: Exception) {
        lastErr = e
        val msg = e.message.orEmpty()
        if (attempt == 0 && msg.contains("-2021")) {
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

  suspend fun placeFuturesOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    req: BinanceSpotOrderRequest
  ): PlaceBinanceOrderResponse {
    val normEnv = normalizeEnv(env)
    val hosts = hostsFor(normEnv)
    val cleanSym = req.symbol.uppercase()
    val cleanSide = if (req.side.equals("SELL", ignoreCase = true) || req.side.equals("SHORT", ignoreCase = true)) "SELL" else "BUY"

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

    // Step 8: Submit signed order to Binance
    val rawOrder = JSONObject(
      signedRequestAcrossHosts(
        hosts = hosts,
        path = "/fapi/v1/order",
        method = "POST",
        apiKey = apiKey,
        apiSecret = apiSecret,
        env = normEnv,
        params = params
      )
    )
    val orderId = rawOrder.opt("orderId")?.toString().orEmpty()
    if (orderId.isBlank()) {
      throw IllegalStateException("Binance did not return an orderId for $cleanSym $cleanSide $mappedType.")
    }

    // Step 9: Verify actual Binance order state via GET /fapi/v1/order (NEVER fabricate executedQty)
    var verifiedOrder = rawOrder
    var status = verifiedOrder.optString("status", "NEW").uppercase()
    var execQty = verifiedOrder.optString("executedQty", "0").toDoubleOrNull() ?: 0.0
    if (mappedType == "MARKET" && execQty <= 0.0) {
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
      val closeSide = if (cleanSide == "BUY") "SELL" else "BUY"
      val liveMarkPost = getFuturesMarkPrice(cleanSym, normEnv).takeIf { it > 0.0 } ?: avgPx.takeIf { it > 0.0 } ?: markPrice
      val sl = req.stopLoss
      if (sl != null && sl > 0.0) {
        val roundedSl = sanitizeBracketStopPrice(roundStep(sl, filters.tickSize), liveMarkPost, filters.tickSize, "STOP_MARKET", inferredPosSide)
        runCatching {
          placeBracketCloseOrder(apiKey, apiSecret, normEnv, cleanSym, closeSide, "STOP_MARKET", roundedSl, filters.tickSize, dualSidePosition, inferredPosSide)
        }.onSuccess { slId = it }.onFailure { warnings.add("SL bracket: ${it.message}") }
      }
      val tp = req.takeProfit
      if (tp != null && tp > 0.0) {
        val roundedTp = sanitizeBracketStopPrice(roundStep(tp, filters.tickSize), liveMarkPost, filters.tickSize, "TAKE_PROFIT_MARKET", inferredPosSide)
        runCatching {
          placeBracketCloseOrder(apiKey, apiSecret, normEnv, cleanSym, closeSide, "TAKE_PROFIT_MARKET", roundedTp, filters.tickSize, dualSidePosition, inferredPosSide)
        }.onSuccess { tpId = it }.onFailure { warnings.add("TP bracket: ${it.message}") }
      }

      if (!slId.isNullOrBlank() || !tpId.isNullOrBlank()) {
        var liveOpen = runCatching { getOpenOrders(apiKey, apiSecret, normEnv, cleanSym) }.getOrDefault(emptyList())
        slVerified = !slId.isNullOrBlank() && liveOpen.any { it.orderId == slId || (it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true)) }
        tpVerified = !tpId.isNullOrBlank() && liveOpen.any { it.orderId == tpId || it.type.contains("TAKE_PROFIT", true) }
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

  suspend fun cancelOrder(
    apiKey: String,
    apiSecret: String,
    env: String,
    symbol: String,
    orderId: String
  ) {
    val normEnv = normalizeEnv(env)
    val params = LinkedHashMap<String, String>().apply {
      put("symbol", symbol.uppercase())
      put("orderId", orderId)
    }
    signedRequestAcrossHosts(
      hosts = hostsFor(normEnv),
      path = "/fapi/v1/order",
      method = "DELETE",
      apiKey = apiKey,
      apiSecret = apiSecret,
      env = normEnv,
      params = params
    )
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

    for (ord in existing) {
      if (!ord.side.equals(closeSide, ignoreCase = true)) continue
      val t = ord.type.uppercase()
      val isSl = t == "STOP_MARKET" || t == "STOP"
      val isTp = t == "TAKE_PROFIT_MARKET" || t == "TAKE_PROFIT"
      if ((roundedSl != null && isSl) || (roundedTp != null && isTp)) {
        runCatching {
          cancelOrder(apiKey, apiSecret, normEnv, cleanSym, ord.orderId)
          canceledIds.add(ord.orderId)
        }.onFailure { warnings.add("Cancel ${ord.orderId}: ${it.message}") }
      }
    }

    var slId: String? = null
    var tpId: String? = null

    if (roundedSl != null) {
      runCatching {
        placeBracketCloseOrder(apiKey, apiSecret, normEnv, cleanSym, closeSide, "STOP_MARKET", roundedSl, filters.tickSize, dualSidePosition, posSide)
      }.onSuccess { slId = it }.onFailure { warnings.add("SL replace: ${it.message}") }
    }
    if (roundedTp != null) {
      runCatching {
        placeBracketCloseOrder(apiKey, apiSecret, normEnv, cleanSym, closeSide, "TAKE_PROFIT_MARKET", roundedTp, filters.tickSize, dualSidePosition, posSide)
      }.onSuccess { tpId = it }.onFailure { warnings.add("TP replace: ${it.message}") }
    }

    val postOpen = runCatching { getOpenOrders(apiKey, apiSecret, normEnv, cleanSym) }.getOrDefault(emptyList())
    val slVerified = !slId.isNullOrBlank() && postOpen.any { it.orderId == slId || (it.type.contains("STOP", true) && !it.type.contains("TAKE_PROFIT", true)) }
    val tpVerified = !tpId.isNullOrBlank() && postOpen.any { it.orderId == tpId || it.type.contains("TAKE_PROFIT", true) }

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

    val MAINNET_HOSTS = listOf(
      "https://fapi.binance.com",
      "https://fapi1.binance.com",
      "https://fapi2.binance.com",
      "https://fapi3.binance.com"
    )
    val TESTNET_HOSTS = listOf("https://testnet.binancefuture.com")
    val SAPI_HOSTS = listOf("https://api.binance.com", "https://api1.binance.com")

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

    fun isWorkerEdgeBlocked(t: Throwable): Boolean {
      if (isBinanceCredentialRejection(t) || isTimeoutError(t) || isGeminiAiError(t)) {
        return false
      }
      if (t is retrofit2.HttpException) {
        val code = t.code()
        if (code == 403 || code == 451 || code == 502 || code == 503) {
          return true
        }
      }
      val msg = t.message.orEmpty()
      return msg.contains("Edge WAF", ignoreCase = true) ||
        msg.contains("wafBlocked", ignoreCase = true) ||
        msg.contains("Binance Futures API error (403)", ignoreCase = true) ||
        msg.contains("Binance HTTP 403", ignoreCase = true) ||
        msg.contains("(451)") ||
        msg.contains("restricted location", ignoreCase = true) ||
        msg.contains("HTTP 502", ignoreCase = true)
    }
  }
}
