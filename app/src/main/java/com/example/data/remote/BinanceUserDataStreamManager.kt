package com.example.data.remote

import com.example.domain.StreamConnectionState
import com.example.domain.UnifiedTradeMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import kotlin.math.abs

sealed interface UserDataStreamEvent {
  data class ConnectionStateChanged(
    val environment: String,
    val state: StreamConnectionState,
    val reason: String = ""
  ) : UserDataStreamEvent

  data class ReconnectedNeedRestSync(val environment: String) : UserDataStreamEvent

  data class OrderTradeUpdate(
    val environment: String,
    val symbol: String,
    val clientOrderId: String,
    val orderId: String,
    val side: String,
    val orderType: String,
    val originalOrderType: String,
    val executionType: String,
    val orderStatus: String,
    val positionSide: String,
    val price: Double,
    val avgPrice: Double,
    val stopPrice: Double,
    val origQty: Double,
    val lastFilledQty: Double,
    val cumulativeFilledQty: Double,
    val realizedProfitUsdt: Double,
    val commissionUsdt: Double,
    val reduceOnly: Boolean,
    val closePosition: Boolean,
    val eventTimeMs: Long
  ) : UserDataStreamEvent

  data class AccountPositionUpdate(
    val symbol: String,
    val positionSide: String,
    val positionAmt: Double,
    val entryPrice: Double,
    val unrealizedPnlUsdt: Double,
    val marginType: String,
    val isolatedWalletUsdt: Double
  )

  data class AccountUpdate(
    val environment: String,
    val reason: String,
    val walletBalanceUsdt: Double?,
    val positions: List<AccountPositionUpdate>,
    val eventTimeMs: Long
  ) : UserDataStreamEvent

  data class MarginCallWarning(
    val environment: String,
    val symbol: String,
    val positionSide: String,
    val markPrice: Double,
    val unrealizedPnlUsdt: Double,
    val maintenanceMarginUsdt: Double,
    val eventTimeMs: Long
  ) : UserDataStreamEvent

  data class LeverageConfigUpdate(
    val environment: String,
    val symbol: String,
    val leverage: Int,
    val eventTimeMs: Long
  ) : UserDataStreamEvent
}

class BinanceUserDataStreamManager(
  private val okHttpClient: OkHttpClient = NetworkFactory.okHttpClient,
  private val directBinanceClient: DirectBinanceFuturesClient = DirectBinanceFuturesClient()
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val _connectionState = MutableStateFlow(StreamConnectionState.DISCONNECTED)
  val connectionState = _connectionState.asStateFlow()

  private val _activeEnvironment = MutableStateFlow("TESTNET")
  val activeEnvironment = _activeEnvironment.asStateFlow()

  private val _events = MutableSharedFlow<UserDataStreamEvent>(extraBufferCapacity = 64)
  val events = _events.asSharedFlow()

  @Volatile
  private var webSocket: WebSocket? = null
  @Volatile
  private var activeListenKey: String? = null
  @Volatile
  private var running: Boolean = false
  @Volatile
  private var hasConnectedOnce: Boolean = false

  private var sessionJob: Job? = null
  private var keepAliveJob: Job? = null

  private var apiFetcher: (suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>?)? = null
  private var localCredsProvider: (() -> Triple<String, String, String>?)? = null

  fun start(
    environment: String,
    workerPairProvider: suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>?,
    directCredsProvider: () -> Triple<String, String, String>?
  ) {
    val normEnv = UnifiedTradeMath.normalizeEnv(environment)
    if (normEnv == "PAPER") {
      stop("Paper mode does not use Binance WebSocket.")
      return
    }
    if (running && _activeEnvironment.value == normEnv && webSocket != null) {
      return
    }
    stop("Switching User Data Stream to $normEnv")
    _activeEnvironment.value = normEnv
    apiFetcher = workerPairProvider
    localCredsProvider = directCredsProvider
    running = true
    hasConnectedOnce = false

    sessionJob = scope.launch {
      var attempt = 0
      while (running && isActive) {
        try {
          updateState(normEnv, if (attempt == 0) StreamConnectionState.CONNECTING else StreamConnectionState.RECONNECTING)
          val lk = obtainListenKey(normEnv)
          activeListenKey = lk.listenKey
          openSocketAndAwait(normEnv, lk.wsUrl)
          attempt = 0
        } catch (e: Exception) {
          if (!running) break
          attempt++
          val backoffMs = (2_000L * (1L shl attempt.coerceAtMost(4))).coerceAtMost(60_000L)
          updateState(normEnv, StreamConnectionState.RECONNECTING, e.message ?: "User Data Stream disconnected")
          delay(backoffMs)
        }
      }
    }
  }

  fun stop(reason: String = "Stopped") {
    running = false
    keepAliveJob?.cancel()
    keepAliveJob = null
    sessionJob?.cancel()
    sessionJob = null
    val keyToClose = activeListenKey
    val env = _activeEnvironment.value
    activeListenKey = null
    webSocket?.close(1000, reason)
    webSocket = null
    _connectionState.value = StreamConnectionState.DISCONNECTED
    if (!keyToClose.isNullOrBlank()) {
      scope.launch {
        runCatching {
          val pair = apiFetcher?.invoke()
          if (pair != null) {
            pair.first.closeFuturesListenKey(pair.second.first, pair.second.second, keyToClose)
          } else {
            val creds = localCredsProvider?.invoke()
            if (creds != null && UnifiedTradeMath.normalizeEnv(creds.third) == env) {
              directBinanceClient.closeListenKey(creds.first, env, keyToClose)
            }
          }
        }
      }
    }
  }

  private suspend fun obtainListenKey(env: String): ListenKeyResponse {
    val pair = apiFetcher?.invoke()
    if (pair != null) {
      val workerRes = runCatching {
        pair.first.createFuturesListenKey(pair.second.first, pair.second.second)
      }
      if (workerRes.isSuccess) {
        val body = workerRes.getOrThrow()
        if (UnifiedTradeMath.normalizeEnv(body.environment) == env && body.listenKey.isNotBlank()) {
          return body
        }
      }
    }
    val creds = localCredsProvider?.invoke()
      ?: throw IllegalStateException("No Binance credentials available for User Data Stream ($env).")
    if (UnifiedTradeMath.normalizeEnv(creds.third) != env) {
      throw IllegalStateException("Credential environment ${creds.third} does not match $env.")
    }
    return directBinanceClient.createListenKey(creds.first, env)
  }

  private suspend fun keepAlive(env: String, listenKey: String) {
    val pair = apiFetcher?.invoke()
    if (pair != null) {
      val workerAttempt = runCatching {
        pair.first.keepAliveFuturesListenKey(pair.second.first, pair.second.second, KeepAliveListenKeyRequest(listenKey))
      }
      if (workerAttempt.isSuccess) return
    }
    val creds = localCredsProvider?.invoke() ?: return
    if (UnifiedTradeMath.normalizeEnv(creds.third) == env) {
      directBinanceClient.keepAliveListenKey(creds.first, env, listenKey)
    }
  }

  private suspend fun openSocketAndAwait(env: String, wsUrl: String) {
    val closedSignal = kotlinx.coroutines.CompletableDeferred<String>()
    val req = Request.Builder().url(wsUrl).build()
    val listener = object : WebSocketListener() {
      override fun onOpen(webSocket: WebSocket, response: Response) {
        val reconnected = hasConnectedOnce
        hasConnectedOnce = true
        updateState(env, StreamConnectionState.CONNECTED, "Live User Data Stream active ($env)")
        if (reconnected) {
          _events.tryEmit(UserDataStreamEvent.ReconnectedNeedRestSync(env))
        }
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
          while (running && isActive) {
            delay(25 * 60 * 1000L)
            activeListenKey?.let { lk ->
              runCatching { keepAlive(env, lk) }
            }
          }
        }
      }

      override fun onMessage(webSocket: WebSocket, text: String) {
        parseRawFrame(env, text)?.forEach { ev ->
          _events.tryEmit(ev)
          if (ev is UserDataStreamEvent.ReconnectedNeedRestSync) {
            // Also force a key refresh if listenKeyExpired arrived
            if (!closedSignal.isCompleted) closedSignal.complete("listenKeyExpired")
          }
        }
      }

      override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
        if (!closedSignal.isCompleted) closedSignal.complete(reason.ifBlank { "Closing ($code)" })
      }

      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        if (!closedSignal.isCompleted) closedSignal.complete(reason.ifBlank { "Closed ($code)" })
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        if (!closedSignal.isCompleted) closedSignal.complete(t.message ?: "WebSocket failure")
      }
    }
    webSocket = okHttpClient.newWebSocket(req, listener)
    val closeReason = closedSignal.await()
    keepAliveJob?.cancel()
    keepAliveJob = null
    this.webSocket = null
    if (running) {
      updateState(env, StreamConnectionState.RECONNECTING, closeReason)
    }
  }

  private fun updateState(env: String, state: StreamConnectionState, reason: String = "") {
    _connectionState.value = state
    _events.tryEmit(UserDataStreamEvent.ConnectionStateChanged(env, state, reason))
  }

  companion object {
    fun parseRawFrame(environment: String, rawJson: String): List<UserDataStreamEvent>? {
      val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
      val payload = if (root.has("data") && root.optJSONObject("data") != null) {
        root.optJSONObject("data")!!
      } else {
        root
      }
      val eventName = payload.optString("e", "")
      val eventTime = payload.optLong("E", System.currentTimeMillis())
      val normEnv = UnifiedTradeMath.normalizeEnv(environment)

      return when (eventName) {
        "ORDER_TRADE_UPDATE" -> {
          val o = payload.optJSONObject("o") ?: return emptyList()
          val rawSide = o.optString("S", "BUY").uppercase()
          val rawPosSide = o.optString("ps", "BOTH").uppercase()
          val posSide = when {
            rawPosSide == "LONG" || rawPosSide == "SHORT" -> rawPosSide
            o.optBoolean("R", false) -> if (rawSide == "BUY") "SHORT" else "LONG"
            rawSide == "SELL" -> "SHORT"
            else -> "LONG"
          }
          listOf(
            UserDataStreamEvent.OrderTradeUpdate(
              environment = normEnv,
              symbol = o.optString("s", "").uppercase(),
              clientOrderId = o.optString("c", ""),
              orderId = o.opt("i")?.toString().orEmpty(),
              side = rawSide,
              orderType = o.optString("o", "").uppercase(),
              originalOrderType = o.optString("ot", o.optString("o", "")).uppercase(),
              executionType = o.optString("x", "").uppercase(),
              orderStatus = o.optString("X", "").uppercase(),
              positionSide = posSide,
              price = o.optString("p", "0").toDoubleOrNull() ?: 0.0,
              avgPrice = o.optString("ap", "0").toDoubleOrNull() ?: 0.0,
              stopPrice = o.optString("sp", "0").toDoubleOrNull() ?: 0.0,
              origQty = o.optString("q", "0").toDoubleOrNull() ?: 0.0,
              lastFilledQty = o.optString("l", "0").toDoubleOrNull() ?: 0.0,
              cumulativeFilledQty = o.optString("z", "0").toDoubleOrNull() ?: 0.0,
              realizedProfitUsdt = o.optString("rp", "0").toDoubleOrNull() ?: 0.0,
              commissionUsdt = abs(o.optString("n", "0").toDoubleOrNull() ?: 0.0),
              reduceOnly = o.optBoolean("R", false),
              closePosition = o.optBoolean("cp", false),
              eventTimeMs = eventTime
            )
          )
        }
        "ACCOUNT_UPDATE" -> {
          val a = payload.optJSONObject("a") ?: return emptyList()
          val reason = a.optString("m", "")
          val balances = a.optJSONArray("B")
          var usdtWallet: Double? = null
          if (balances != null) {
            for (i in 0 until balances.length()) {
              val b = balances.optJSONObject(i) ?: continue
              if (b.optString("a").equals("USDT", ignoreCase = true)) {
                usdtWallet = b.optString("wb", "0").toDoubleOrNull()
              }
            }
          }
          val posArr = a.optJSONArray("P")
          val posList = mutableListOf<UserDataStreamEvent.AccountPositionUpdate>()
          if (posArr != null) {
            for (i in 0 until posArr.length()) {
              val p = posArr.optJSONObject(i) ?: continue
              val amt = p.optString("pa", "0").toDoubleOrNull() ?: 0.0
              val rawPs = p.optString("ps", "BOTH").uppercase()
              val side = when {
                rawPs == "LONG" || rawPs == "SHORT" -> rawPs
                amt < 0.0 -> "SHORT"
                else -> "LONG"
              }
              posList.add(
                UserDataStreamEvent.AccountPositionUpdate(
                  symbol = p.optString("s", "").uppercase(),
                  positionSide = side,
                  positionAmt = amt,
                  entryPrice = p.optString("ep", "0").toDoubleOrNull() ?: 0.0,
                  unrealizedPnlUsdt = p.optString("up", "0").toDoubleOrNull() ?: 0.0,
                  marginType = if (p.optString("mt", "").equals("isolated", true)) "ISOLATED" else "CROSSED",
                  isolatedWalletUsdt = p.optString("iw", "0").toDoubleOrNull() ?: 0.0
                )
              )
            }
          }
          listOf(UserDataStreamEvent.AccountUpdate(normEnv, reason, usdtWallet, posList, eventTime))
        }
        "MARGIN_CALL" -> {
          val pArr = payload.optJSONArray("p") ?: return emptyList()
          val out = mutableListOf<UserDataStreamEvent>()
          for (i in 0 until pArr.length()) {
            val p = pArr.optJSONObject(i) ?: continue
            val amt = p.optString("pa", "0").toDoubleOrNull() ?: 0.0
            val rawPs = p.optString("ps", "BOTH").uppercase()
            val side = if (rawPs == "LONG" || rawPs == "SHORT") rawPs else if (amt < 0.0) "SHORT" else "LONG"
            out.add(
              UserDataStreamEvent.MarginCallWarning(
                environment = normEnv,
                symbol = p.optString("s", "").uppercase(),
                positionSide = side,
                markPrice = p.optString("mp", "0").toDoubleOrNull() ?: 0.0,
                unrealizedPnlUsdt = p.optString("up", "0").toDoubleOrNull() ?: 0.0,
                maintenanceMarginUsdt = p.optString("mm", "0").toDoubleOrNull() ?: 0.0,
                eventTimeMs = eventTime
              )
            )
          }
          out
        }
        "ACCOUNT_CONFIG_UPDATE" -> {
          val ac = payload.optJSONObject("ac") ?: return emptyList()
          val sym = ac.optString("s", "").uppercase()
          val lev = ac.optInt("l", 0)
          if (sym.isBlank() || lev <= 0) emptyList()
          else listOf(UserDataStreamEvent.LeverageConfigUpdate(normEnv, sym, lev, eventTime))
        }
        "listenKeyExpired" -> listOf(UserDataStreamEvent.ReconnectedNeedRestSync(normEnv))
        else -> emptyList()
      }
    }
  }
}
