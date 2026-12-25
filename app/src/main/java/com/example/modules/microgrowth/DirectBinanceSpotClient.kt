package com.example.modules.microgrowth

import com.example.data.remote.DirectTradingHalt
import com.example.data.remote.OrderSafetyPolicy
import com.example.domain.CandleBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

data class SpotBalanceEntry(val asset: String, val free: Double, val locked: Double)

data class SpotAccountData(
  val canTrade: Boolean,
  val canWithdraw: Boolean,
  val makerCommission: Int,
  val takerCommission: Int,
  val balances: List<SpotBalanceEntry>
)

data class SpotOrderResultData(
  val symbol: String,
  val orderId: String,
  val clientOrderId: String,
  val orderListId: Long,
  val status: String,
  val type: String,
  val side: String,
  val price: Double,
  val origQty: Double,
  val executedQty: Double,
  val cummulativeQuoteQty: Double
)

data class SpotOpenOrderData(
  val symbol: String,
  val orderId: String,
  val orderListId: Long,
  val side: String,
  val type: String,
  val status: String,
  val price: Double,
  val stopPrice: Double,
  val origQty: Double
)

data class SpotMyTradeData(
  val id: String,
  val orderId: String,
  val symbol: String,
  val price: Double,
  val qty: Double,
  val quoteQty: Double,
  val commission: Double,
  val commissionAsset: String,
  val isBuyer: Boolean,
  val time: Long
)

data class SpotOcoResultData(
  val orderListId: Long,
  val symbol: String,
  val listOrderStatus: String,
  val slOrderId: String?,
  val tpOrderId: String?
)

data class SpotApiRestrictionsData(
  val withdrawalsDisabled: Boolean,
  val spotTradingEnabled: Boolean?
)

/**
 * Dedicated Binance Spot MAINNET REST client for the AI Micro Capital Growth Engine.
 * Strictly Spot only (/api/v3/ endpoints) — zero Futures, leverage, margin, or borrowing endpoints.
 */
class DirectBinanceSpotClient {
  private val client = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(20, TimeUnit.SECONDS)
    .build()

  @Volatile
  private var timeOffsetMs: Long = 0L

  @Volatile
  private var lastTimeSyncAtMs: Long = 0L

  private fun hmacSha256Hex(secret: String, data: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
    val digest = mac.doFinal(data.toByteArray(StandardCharsets.UTF_8))
    val sb = StringBuilder(digest.size * 2)
    for (b in digest) sb.append(String.format("%02x", b))
    return sb.toString()
  }

  private fun encode(v: String): String = URLEncoder.encode(v, "UTF-8")

  private suspend fun syncServerTimeIfNeeded() = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    if (lastTimeSyncAtMs > 0L && now - lastTimeSyncAtMs < 300_000L) return@withContext
    for (host in SPOT_HOSTS) {
      runCatching {
        val req = Request.Builder().url("$host/api/v3/time").get().build()
        client.newCall(req).execute().use { resp ->
          if (resp.isSuccessful) {
            val serverTime = JSONObject(resp.body?.string().orEmpty()).optLong("serverTime", 0L)
            if (serverTime > 0L) {
              timeOffsetMs = serverTime - System.currentTimeMillis()
              lastTimeSyncAtMs = System.currentTimeMillis()
              return@withContext
            }
          }
        }
      }
    }
  }

  private suspend fun publicGet(pathAndQuery: String): String = withContext(Dispatchers.IO) {
    var lastErr: Exception? = null
    for (host in SPOT_HOSTS) {
      try {
        val req = Request.Builder().url("$host$pathAndQuery").get().build()
        client.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty()
          if (resp.isSuccessful) return@withContext body
          lastErr = IllegalStateException("Binance Spot HTTP ${resp.code}: ${extractBinanceMsg(body)}")
          if (resp.code == 451 || resp.code == 403 || resp.code >= 500) continue
          throw lastErr!!
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastErr = e
      }
    }
    throw lastErr ?: IllegalStateException("Unable to reach Binance Spot API.")
  }

  private suspend fun signedRequest(
    path: String,
    method: String,
    apiKey: String,
    apiSecret: String,
    params: LinkedHashMap<String, String> = linkedMapOf()
  ): String = withContext(Dispatchers.IO) {
    syncServerTimeIfNeeded()
    // C2: cross-host retry only when the request cannot duplicate an order
    // (GET/DELETE, or an order POST carrying a client order id).
    val safeToRetry = OrderSafetyPolicy.isSafeToRetryAcrossHosts(method, path, params)
    val effectiveHosts = if (safeToRetry) SPOT_HOSTS else SPOT_HOSTS.take(1)
    var lastErr: Exception? = null
    for (attempt in 0..1) {
      val qs = buildString {
        params.forEach { (k, v) ->
          if (isNotEmpty()) append('&')
          append(encode(k)).append('=').append(encode(v))
        }
        if (isNotEmpty()) append('&')
        append("recvWindow=5000&timestamp=").append(System.currentTimeMillis() + timeOffsetMs)
      }
      val signature = hmacSha256Hex(apiSecret, qs)
      val signedQuery = "$qs&signature=$signature"
      var retryTimeSync = false
      for (host in effectiveHosts) {
        try {
          val url = "$host$path?$signedQuery"
          val builder = Request.Builder().url(url).header("X-MBX-APIKEY", apiKey)
          when (method.uppercase()) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            "POST" -> builder.post("".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
          }
          client.newCall(builder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (resp.isSuccessful) return@withContext body
            val msg = extractBinanceMsg(body)
            val code = runCatching { JSONObject(body).optInt("code", 0) }.getOrDefault(0)
            if (code == -1021 && attempt == 0) {
              lastTimeSyncAtMs = 0L
              syncServerTimeIfNeeded()
              retryTimeSync = true
            } else {
              lastErr = IllegalStateException("Binance Spot error ($code / HTTP ${resp.code}): $msg")
              if (safeToRetry && (resp.code == 451 || resp.code == 403 || resp.code >= 500)) {
                // failover host (same clientOrderId, deduplicated by Binance)
              } else {
                throw lastErr!!
              }
            }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          lastErr = e
          if (!safeToRetry) throw e
          if (e.message?.contains("Binance Spot error (-") == true && !e.message.orEmpty().contains("HTTP 451") && !e.message.orEmpty().contains("HTTP 403")) {
            throw e
          }
        }
        if (retryTimeSync) break
      }
      if (!retryTimeSync) break
    }
    throw lastErr ?: IllegalStateException("Binance Spot signed request failed.")
  }

  private fun extractBinanceMsg(raw: String): String {
    return runCatching {
      val obj = JSONObject(raw)
      obj.optString("msg").ifBlank { raw.take(180) }
    }.getOrDefault(raw.take(180))
  }

  suspend fun getSpotExchangeInfo(symbols: List<String>? = null): List<SpotSymbolFilters> {
    val clean = symbols?.map { it.trim().uppercase() }?.filter { it.isNotBlank() }.orEmpty()
    val qs = if (clean.isNotEmpty() && clean.size <= 25) {
      val arr = JSONArray(clean).toString()
      "?symbols=${encode(arr)}"
    } else ""
    val root = JSONObject(publicGet("/api/v3/exchangeInfo$qs"))
    val arr = root.optJSONArray("symbols") ?: return emptyList()
    val out = mutableListOf<SpotSymbolFilters>()
    for (i in 0 until arr.length()) {
      val s = arr.optJSONObject(i) ?: continue
      if (s.optString("status") != "TRADING") continue
      if (s.optString("quoteAsset") != "USDT") continue
      if (!s.optBoolean("isSpotTradingAllowed", true)) continue
      val sym = s.optString("symbol").uppercase()
      // Skip leveraged tokens and stablecoin pairs
      if (sym.endsWith("UPUSDT") || sym.endsWith("DOWNUSDT") || sym.endsWith("BEARUSDT") || sym.endsWith("BULLUSDT")) continue
      val base = s.optString("baseAsset").uppercase()
      if (base in STABLE_BASES) continue

      var minQty = 0.0
      var maxQty = 0.0
      var stepSize = 0.0
      var minPrice = 0.0
      var maxPrice = 0.0
      var tickSize = 0.0
      var minNotional = 5.0
      val filters = s.optJSONArray("filters") ?: JSONArray()
      for (j in 0 until filters.length()) {
        val f = filters.optJSONObject(j) ?: continue
        when (f.optString("filterType")) {
          "LOT_SIZE" -> {
            minQty = f.optString("minQty", "0").toDoubleOrNull() ?: 0.0
            maxQty = f.optString("maxQty", "0").toDoubleOrNull() ?: 0.0
            stepSize = f.optString("stepSize", "0").toDoubleOrNull() ?: 0.0
          }
          "PRICE_FILTER" -> {
            minPrice = f.optString("minPrice", "0").toDoubleOrNull() ?: 0.0
            maxPrice = f.optString("maxPrice", "0").toDoubleOrNull() ?: 0.0
            tickSize = f.optString("tickSize", "0").toDoubleOrNull() ?: 0.0
          }
          "NOTIONAL", "MIN_NOTIONAL" -> {
            minNotional = f.optString("minNotional", "5").toDoubleOrNull() ?: 5.0
          }
        }
      }
      out += SpotSymbolFilters(sym, base, minQty, maxQty, stepSize, minPrice, maxPrice, tickSize, minNotional)
    }
    return out
  }

  suspend fun getSpotTickers24h(): List<SpotTicker24h> {
    val arr = JSONArray(publicGet("/api/v3/ticker/24hr"))
    val out = mutableListOf<SpotTicker24h>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val sym = o.optString("symbol").uppercase()
      if (!sym.endsWith("USDT")) continue
      val last = o.optString("lastPrice", "0").toDoubleOrNull() ?: 0.0
      if (last <= 0.0) continue
      out += SpotTicker24h(
        symbol = sym,
        lastPrice = last,
        quoteVolume = o.optString("quoteVolume", "0").toDoubleOrNull() ?: 0.0,
        priceChangePercent = o.optString("priceChangePercent", "0").toDoubleOrNull() ?: 0.0
      )
    }
    return out
  }

  suspend fun getSpotBookTicker(symbol: String): SpotBookTicker {
    val obj = JSONObject(publicGet("/api/v3/ticker/bookTicker?symbol=${symbol.uppercase()}"))
    return SpotBookTicker(
      symbol = obj.optString("symbol", symbol.uppercase()),
      bidPrice = obj.optString("bidPrice", "0").toDoubleOrNull() ?: 0.0,
      askPrice = obj.optString("askPrice", "0").toDoubleOrNull() ?: 0.0,
      bidQty = obj.optString("bidQty", "0").toDoubleOrNull() ?: 0.0,
      askQty = obj.optString("askQty", "0").toDoubleOrNull() ?: 0.0
    )
  }

  suspend fun getSpotKlines(symbol: String, interval: String, limit: Int = 90): List<CandleBar> {
    val arr = JSONArray(publicGet("/api/v3/klines?symbol=${symbol.uppercase()}&interval=${encode(interval)}&limit=${limit.coerceIn(20, 200)}"))
    val out = mutableListOf<CandleBar>()
    for (i in 0 until arr.length()) {
      val row = arr.optJSONArray(i) ?: continue
      if (row.length() < 6) continue
      out += CandleBar(
        openTime = row.optLong(0, 0L),
        open = row.optString(1, "0").toDoubleOrNull() ?: 0.0,
        high = row.optString(2, "0").toDoubleOrNull() ?: 0.0,
        low = row.optString(3, "0").toDoubleOrNull() ?: 0.0,
        close = row.optString(4, "0").toDoubleOrNull() ?: 0.0,
        volume = row.optString(5, "0").toDoubleOrNull() ?: 0.0
      )
    }
    return out
  }

  suspend fun getSpotAccount(apiKey: String, apiSecret: String): SpotAccountData {
    val obj = JSONObject(signedRequest("/api/v3/account", "GET", apiKey, apiSecret))
    val arr = obj.optJSONArray("balances") ?: JSONArray()
    val balances = mutableListOf<SpotBalanceEntry>()
    for (i in 0 until arr.length()) {
      val b = arr.optJSONObject(i) ?: continue
      val free = b.optString("free", "0").toDoubleOrNull() ?: 0.0
      val locked = b.optString("locked", "0").toDoubleOrNull() ?: 0.0
      if (free > 0.0 || locked > 0.0 || b.optString("asset").equals("USDT", true)) {
        balances += SpotBalanceEntry(b.optString("asset").uppercase(), free, locked)
      }
    }
    return SpotAccountData(
      canTrade = obj.optBoolean("canTrade", true),
      canWithdraw = obj.optBoolean("canWithdraw", false),
      makerCommission = obj.optInt("makerCommission", 10),
      takerCommission = obj.optInt("takerCommission", 10),
      balances = balances
    )
  }

  suspend fun getApiRestrictions(apiKey: String, apiSecret: String): SpotApiRestrictionsData {
    return runCatching {
      val obj = JSONObject(signedRequest("/sapi/v1/account/apiRestrictions", "GET", apiKey, apiSecret))
      SpotApiRestrictionsData(
        withdrawalsDisabled = !obj.optBoolean("enableWithdrawals", false),
        spotTradingEnabled = if (obj.has("enableSpotAndMarginTrading")) obj.optBoolean("enableSpotAndMarginTrading", true) else null
      )
    }.getOrDefault(SpotApiRestrictionsData(withdrawalsDisabled = true, spotTradingEnabled = null))
  }

  suspend fun placeSpotMarketOrder(
    apiKey: String,
    apiSecret: String,
    symbol: String,
    side: String,
    quantity: String,
    clientOrderId: String
  ): SpotOrderResultData {
    if (side.equals("BUY", ignoreCase = true)) {
      DirectTradingHalt.checkEntryAllowed("MAINNET")
    }
    val params = linkedMapOf(
      "symbol" to symbol.uppercase(),
      "side" to side.uppercase(),
      "type" to "MARKET",
      "quantity" to quantity,
      // C2: mandatory idempotency key, identical across hosts/retries.
      "newClientOrderId" to OrderSafetyPolicy.resolveClientOrderId(clientOrderId, null, "NMMG")
    )
    return parseOrderResult(JSONObject(signedRequest("/api/v3/order", "POST", apiKey, apiSecret, params)))
  }

  suspend fun placeSpotStopLossLimitOrder(
    apiKey: String,
    apiSecret: String,
    symbol: String,
    quantity: String,
    stopPrice: String,
    limitPrice: String,
    clientOrderId: String? = null
  ): SpotOrderResultData {
    val params = linkedMapOf(
      "symbol" to symbol.uppercase(),
      "side" to "SELL",
      "type" to "STOP_LOSS_LIMIT",
      "timeInForce" to "GTC",
      "quantity" to quantity,
      "stopPrice" to stopPrice,
      "price" to limitPrice,
      // C2: protective orders carry an idempotency key too.
      "newClientOrderId" to OrderSafetyPolicy.resolveClientOrderId(clientOrderId, null, "NMMG-SL")
    )
    return parseOrderResult(JSONObject(signedRequest("/api/v3/order", "POST", apiKey, apiSecret, params)))
  }

  suspend fun getSpotOrderByClientId(
    apiKey: String,
    apiSecret: String,
    symbol: String,
    clientOrderId: String
  ): SpotOrderResultData {
    val params = linkedMapOf(
      "symbol" to symbol.uppercase(),
      "origClientOrderId" to clientOrderId
    )
    return parseOrderResult(JSONObject(signedRequest("/api/v3/order", "GET", apiKey, apiSecret, params)))
  }

  suspend fun getSpotOpenOrders(apiKey: String, apiSecret: String, symbol: String? = null): List<SpotOpenOrderData> {
    val params = linkedMapOf<String, String>()
    if (!symbol.isNullOrBlank()) params["symbol"] = symbol.uppercase()
    val arr = JSONArray(signedRequest("/api/v3/openOrders", "GET", apiKey, apiSecret, params))
    val out = mutableListOf<SpotOpenOrderData>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      out += SpotOpenOrderData(
        symbol = o.optString("symbol"),
        orderId = o.opt("orderId")?.toString().orEmpty(),
        orderListId = o.optLong("orderListId", -1L),
        side = o.optString("side"),
        type = o.optString("type"),
        status = o.optString("status"),
        price = o.optString("price", "0").toDoubleOrNull() ?: 0.0,
        stopPrice = o.optString("stopPrice", "0").toDoubleOrNull() ?: 0.0,
        origQty = o.optString("origQty", "0").toDoubleOrNull() ?: 0.0
      )
    }
    return out
  }

  suspend fun getSpotMyTrades(apiKey: String, apiSecret: String, symbol: String, limit: Int = 40): List<SpotMyTradeData> {
    val params = linkedMapOf("symbol" to symbol.uppercase(), "limit" to limit.coerceIn(1, 100).toString())
    val arr = JSONArray(signedRequest("/api/v3/myTrades", "GET", apiKey, apiSecret, params))
    val out = mutableListOf<SpotMyTradeData>()
    for (i in 0 until arr.length()) {
      val t = arr.optJSONObject(i) ?: continue
      out += SpotMyTradeData(
        id = t.opt("id")?.toString().orEmpty(),
        orderId = t.opt("orderId")?.toString().orEmpty(),
        symbol = t.optString("symbol", symbol),
        price = t.optString("price", "0").toDoubleOrNull() ?: 0.0,
        qty = t.optString("qty", "0").toDoubleOrNull() ?: 0.0,
        quoteQty = t.optString("quoteQty", "0").toDoubleOrNull() ?: 0.0,
        commission = t.optString("commission", "0").toDoubleOrNull() ?: 0.0,
        commissionAsset = t.optString("commissionAsset", "USDT"),
        isBuyer = t.optBoolean("isBuyer", false),
        time = t.optLong("time", 0L)
      )
    }
    return out
  }

  suspend fun placeSpotOcoSellOrder(
    apiKey: String,
    apiSecret: String,
    symbol: String,
    quantity: String,
    takeProfitPrice: String,
    stopPrice: String,
    stopLimitPrice: String,
    listClientOrderId: String
  ): SpotOcoResultData {
    val params = linkedMapOf(
      "symbol" to symbol.uppercase(),
      "side" to "SELL",
      "quantity" to quantity,
      "aboveType" to "LIMIT_MAKER",
      "abovePrice" to takeProfitPrice,
      "belowType" to "STOP_LOSS_LIMIT",
      "belowStopPrice" to stopPrice,
      "belowPrice" to stopLimitPrice,
      "belowTimeInForce" to "GTC",
      "listClientOrderId" to OrderSafetyPolicy.resolveClientOrderId(listClientOrderId, null, "NMMG-OCO")
    )
    val obj = JSONObject(signedRequest("/api/v3/orderList/oco", "POST", apiKey, apiSecret, params))
    val reports = obj.optJSONArray("orderReports") ?: JSONArray()
    var slId: String? = null
    var tpId: String? = null
    for (i in 0 until reports.length()) {
      val r = reports.optJSONObject(i) ?: continue
      val type = r.optString("type")
      val id = r.opt("orderId")?.toString()
      if (type.contains("LIMIT_MAKER")) tpId = id
      else if (type.contains("STOP_LOSS")) slId = id
    }
    return SpotOcoResultData(
      orderListId = obj.optLong("orderListId", -1L),
      symbol = obj.optString("symbol", symbol.uppercase()),
      listOrderStatus = obj.optString("listOrderStatus", "EXECUTING"),
      slOrderId = slId,
      tpOrderId = tpId
    )
  }

  suspend fun cancelSpotOrderList(apiKey: String, apiSecret: String, symbol: String, orderListId: Long) {
    val params = linkedMapOf("symbol" to symbol.uppercase(), "orderListId" to orderListId.toString())
    signedRequest("/api/v3/orderList", "DELETE", apiKey, apiSecret, params)
  }

  suspend fun cancelSpotOrder(apiKey: String, apiSecret: String, symbol: String, orderId: String) {
    val params = linkedMapOf("symbol" to symbol.uppercase(), "orderId" to orderId)
    signedRequest("/api/v3/order", "DELETE", apiKey, apiSecret, params)
  }

  private fun parseOrderResult(o: JSONObject): SpotOrderResultData = SpotOrderResultData(
    symbol = o.optString("symbol"),
    orderId = o.opt("orderId")?.toString().orEmpty(),
    clientOrderId = o.optString("clientOrderId"),
    orderListId = o.optLong("orderListId", -1L),
    status = o.optString("status", "NEW"),
    type = o.optString("type"),
    side = o.optString("side"),
    price = o.optString("price", "0").toDoubleOrNull() ?: 0.0,
    origQty = o.optString("origQty", "0").toDoubleOrNull() ?: 0.0,
    executedQty = o.optString("executedQty", "0").toDoubleOrNull() ?: 0.0,
    cummulativeQuoteQty = o.optString("cummulativeQuoteQty", "0").toDoubleOrNull() ?: 0.0
  )

  companion object {
    private val SPOT_HOSTS = listOf(
      "https://api.binance.com",
      "https://api1.binance.com",
      "https://api2.binance.com",
      "https://api3.binance.com",
      "https://api4.binance.com"
    )
    private val STABLE_BASES = setOf("USDC", "FDUSD", "TUSD", "BUSD", "DAI", "USDP", "EUR", "AEUR", "EURI", "XUSD")

    fun roundToStep(value: Double, stepSize: Double): Double {
      if (!value.isFinite() || value <= 0.0) return 0.0
      if (!stepSize.isFinite() || stepSize <= 0.0) return value
      val precision = max(0, (-log10(stepSize)).roundToInt())
      val stepped = floor(value / stepSize + 1e-9) * stepSize
      return "%.${precision}f".format(java.util.Locale.US, stepped).toDoubleOrNull() ?: stepped
    }

    fun formatToStep(value: Double, stepSize: Double): String {
      val rounded = roundToStep(value, stepSize)
      if (!stepSize.isFinite() || stepSize <= 0.0) return rounded.toString()
      val precision = max(0, (-log10(stepSize)).roundToInt())
      return "%.${precision}f".format(java.util.Locale.US, rounded)
    }

    fun computeEquityUsdt(usdtFree: Double, usdtLocked: Double, heldBaseQty: Double, baseBidPrice: Double): Double {
      return usdtFree + usdtLocked + max(0.0, heldBaseQty * max(0.0, baseBidPrice))
    }

    fun isSpotCredentialRejection(err: Throwable): Boolean {
      val msg = err.message.orEmpty()
      return msg.contains("-2014") || msg.contains("-2015") || msg.contains("Invalid API-key", true) || msg.contains("Signature for this request", true)
    }
  }
}
