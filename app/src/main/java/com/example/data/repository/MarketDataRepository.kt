package com.example.data.repository

import android.util.Log
import com.example.data.local.CachedTickerDao
import com.example.data.local.CachedTickerEntity
import com.example.data.remote.NemotradeBackendApi
import com.example.data.remote.NetworkFactory
import com.example.domain.CandleBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import retrofit2.HttpException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object BinanceStreamParser {

  fun buildCombinedStreamUrl(
    symbols: List<String>,
    activeSymbol: String,
    interval: String,
    testnet: Boolean = false
  ): String {
    val base = if (testnet) NetworkFactory.STREAM_TESTNET_BASE else NetworkFactory.STREAM_VISION_BASE
    val cleanSymbols = (symbols + activeSymbol)
      .map { it.trim().lowercase() }
      .filter { it.length >= 5 }
      .distinct()
      .take(16)
    val tickerStreams = cleanSymbols.map { "${it}@ticker" }
    val klineStream = "${activeSymbol.trim().lowercase()}@kline_${interval.trim()}"
    val allStreams = (tickerStreams + klineStream).distinct().joinToString("/")
    return "$base?streams=$allStreams"
  }

  fun parseTickerStreamMessage(rawJson: String): CachedTickerEntity? {
    return try {
      val root = JSONObject(rawJson)
      val data = root.optJSONObject("data") ?: root
      val eventType = data.optString("e")
      if (eventType != "24hrTicker" && eventType != "24hrMiniTicker") return null

      val symbol = data.optString("s").uppercase()
      if (symbol.isBlank()) return null

      val lastPrice = data.optString("c").toDoubleOrNull() ?: return null
      if (lastPrice <= 0.0) return null

      val openPrice = data.optString("o").toDoubleOrNull() ?: 0.0
      val pct = data.optString("P").toDoubleOrNull()
        ?: if (openPrice > 0.0) ((lastPrice - openPrice) / openPrice) * 100.0 else 0.0
      val highPrice = data.optString("h").toDoubleOrNull() ?: lastPrice
      val lowPrice = data.optString("l").toDoubleOrNull() ?: lastPrice
      val quoteVolume = data.optString("q").toDoubleOrNull() ?: 0.0
      val eventTime = data.optLong("E").takeIf { it > 0L } ?: System.currentTimeMillis()

      CachedTickerEntity(
        symbol = symbol,
        lastPrice = lastPrice,
        priceChangePercent = pct,
        quoteVolume = quoteVolume,
        highPrice = highPrice,
        lowPrice = lowPrice,
        updatedAtMs = eventTime
      )
    } catch (_: Exception) {
      null
    }
  }

  fun parseKlineStreamMessage(rawJson: String): Triple<String, String, CandleBar>? {
    return try {
      val root = JSONObject(rawJson)
      val data = root.optJSONObject("data") ?: root
      if (data.optString("e") != "kline") return null
      val k = data.optJSONObject("k") ?: return null
      val symbol = data.optString("s").ifBlank { k.optString("s") }.uppercase()
      val interval = k.optString("i")
      val openTime = k.optLong("t")
      val open = k.optString("o").toDoubleOrNull() ?: return null
      val high = k.optString("h").toDoubleOrNull() ?: return null
      val low = k.optString("l").toDoubleOrNull() ?: return null
      val close = k.optString("c").toDoubleOrNull() ?: return null
      val volume = k.optString("v").toDoubleOrNull() ?: 0.0
      if (symbol.isBlank() || interval.isBlank() || openTime <= 0L) return null
      Triple(symbol, interval, CandleBar(openTime, open, high, low, close, volume))
    } catch (_: Exception) {
      null
    }
  }

  fun mergeCandleBar(
    existing: List<CandleBar>,
    liveBar: CandleBar,
    maxBars: Int = 90
  ): List<CandleBar> {
    if (existing.isEmpty()) return listOf(liveBar)
    val last = existing.last()
    return when {
      liveBar.openTime == last.openTime -> existing.dropLast(1) + liveBar
      liveBar.openTime > last.openTime -> (existing + liveBar).takeLast(maxBars)
      else -> existing
    }
  }
}

class MarketDataRepository(
  private val tickerDao: CachedTickerDao
) {
  private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val memoryTickers = ConcurrentHashMap<String, CachedTickerEntity>()

  val cachedTickers: Flow<List<CachedTickerEntity>> = tickerDao.observeTickers()

  private val _liveTickers = MutableStateFlow<List<CachedTickerEntity>>(emptyList())
  val liveTickers = _liveTickers.asStateFlow()

  private val _liveKlineTicks = MutableSharedFlow<Triple<String, String, CandleBar>>(extraBufferCapacity = 64)
  val liveKlineTicks = _liveKlineTicks.asSharedFlow()

  private val _isWebSocketConnected = MutableStateFlow(false)
  val isWebSocketConnected = _isWebSocketConnected.asStateFlow()

  private val _liveStreamTickMs = MutableStateFlow(0L)
  val liveStreamTickMs = _liveStreamTickMs.asStateFlow()

  private val _activeFeedHost = MutableStateFlow("data-api.binance.vision")
  val activeFeedHost = _activeFeedHost.asStateFlow()

  private val _lastFeedError = MutableStateFlow<String?>(null)
  val lastFeedError = _lastFeedError.asStateFlow()

  @Volatile
  private var lastRoomFlushMs = 0L

  init {
    ioScope.launch {
      tickerDao.observeTickers().collect { persisted ->
        var changed = false
        for (item in persisted) {
          val cur = memoryTickers[item.symbol]
          if (cur == null || item.updatedAtMs > cur.updatedAtMs) {
            memoryTickers[item.symbol] = item
            changed = true
          }
        }
        if (changed && _liveTickers.value.isEmpty() && persisted.isNotEmpty()) {
          _liveTickers.value = persisted
        }
      }
    }
  }

  fun observeBinanceStream(
    symbols: List<String>,
    activeSymbol: String,
    interval: String,
    testnet: Boolean = false
  ): Flow<Boolean> = flow {
    val cleanSymbols = symbols.ifEmpty { listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT") }
    val url = BinanceStreamParser.buildCombinedStreamUrl(cleanSymbols, activeSymbol, interval, testnet)
    val streamHostLabel = if (testnet) "stream.testnet.binance.vision" else "data-stream.binance.vision"

    var retryDelayMs = 2000L
    while (true) {
      val socketClosedSignal = AtomicBoolean(false)
      val request = Request.Builder().url(url).build()
      val ws = NetworkFactory.okHttpClient.newWebSocket(
        request,
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            _isWebSocketConnected.value = true
            _activeFeedHost.value = streamHostLabel
            _lastFeedError.value = null
            retryDelayMs = 2000L
          }

          override fun onMessage(webSocket: WebSocket, text: String) {
            val now = System.currentTimeMillis()
            BinanceStreamParser.parseTickerStreamMessage(text)?.let { entity ->
              memoryTickers[entity.symbol] = entity
              _liveTickers.value = memoryTickers.values
                .sortedByDescending { it.quoteVolume }
              _liveStreamTickMs.value = now
              _lastFeedError.value = null
              if (now - lastRoomFlushMs >= 1500L) {
                lastRoomFlushMs = now
                val snapshot = _liveTickers.value
                ioScope.launch { tickerDao.upsertAll(snapshot) }
              }
            }
            BinanceStreamParser.parseKlineStreamMessage(text)?.let { kline ->
              _liveKlineTicks.tryEmit(kline)
              _liveStreamTickMs.value = now
            }
          }

          override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            _isWebSocketConnected.value = false
            Log.w("MarketDataRepo", "Binance WebSocket error (${response?.code}): ${t.message}")
            socketClosedSignal.set(true)
          }

          override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            _isWebSocketConnected.value = false
            socketClosedSignal.set(true)
          }
        }
      )

      try {
        emit(true)
        while (!socketClosedSignal.get()) {
          delay(1000L)
          emit(_isWebSocketConnected.value)
        }
      } finally {
        ws.cancel()
        _isWebSocketConnected.value = false
      }

      emit(false)
      delay(retryDelayMs)
      retryDelayMs = (retryDelayMs * 2).coerceAtMost(15_000L)
    }
  }

  suspend fun refreshTickers(
    symbols: List<String>,
    testnet: Boolean = false,
    backendFallback: (suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>)? = null
  ): Result<List<CachedTickerEntity>> {
    val clean = symbols.ifEmpty { listOf("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT") }
    val jsonParam = clean.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }

    var lastException: Exception? = null
    for ((host, api) in NetworkFactory.publicMarketApis(testnet = testnet)) {
      try {
        val dtos = api.getTickers24h(jsonParam)
        val now = System.currentTimeMillis()
        val entities = dtos.map { dto ->
          CachedTickerEntity(
            symbol = dto.symbol,
            lastPrice = dto.lastPrice.toDoubleOrNull() ?: 0.0,
            priceChangePercent = dto.priceChangePercent.toDoubleOrNull() ?: 0.0,
            quoteVolume = dto.quoteVolume.toDoubleOrNull() ?: 0.0,
            highPrice = dto.highPrice.toDoubleOrNull() ?: 0.0,
            lowPrice = dto.lowPrice.toDoubleOrNull() ?: 0.0,
            updatedAtMs = now
          )
        }
        entities.forEach { memoryTickers[it.symbol] = it }
        _liveTickers.value = memoryTickers.values.sortedByDescending { it.quoteVolume }
        _liveStreamTickMs.value = now
        tickerDao.upsertAll(entities)
        if (!_isWebSocketConnected.value) {
          _activeFeedHost.value = host.removePrefix("https://").trimEnd('/')
        }
        _lastFeedError.value = null
        return Result.success(entities)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
        if (shouldFailover(e)) {
          Log.w("MarketDataRepo", "Market ticker host $host failed (${e.message}); trying next host")
          continue
        }
        break
      }
    }

    if (backendFallback != null) {
      try {
        val (backendApi, tokens) = backendFallback()
        val res = backendApi.getMarketTickers(
          bearer = tokens.first,
          appCheck = tokens.second,
          symbolsCsv = clean.joinToString(","),
          env = if (testnet) "TESTNET" else "MAINNET"
        )
        val now = System.currentTimeMillis()
        val entities = res.tickers.map { dto ->
          CachedTickerEntity(
            symbol = dto.symbol,
            lastPrice = dto.lastPrice,
            priceChangePercent = dto.priceChangePercent,
            quoteVolume = dto.quoteVolume,
            highPrice = dto.highPrice,
            lowPrice = dto.lowPrice,
            updatedAtMs = now
          )
        }
        entities.forEach { memoryTickers[it.symbol] = it }
        _liveTickers.value = memoryTickers.values.sortedByDescending { it.quoteVolume }
        _liveStreamTickMs.value = now
        tickerDao.upsertAll(entities)
        _activeFeedHost.value = "cloud-backend-proxy"
        _lastFeedError.value = null
        return Result.success(entities)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }

    val readable = formatError(lastException)
    _lastFeedError.value = readable
    return Result.failure(IllegalStateException(readable, lastException))
  }

  suspend fun fetchKlines(
    symbol: String,
    interval: String = "1h",
    limit: Int = 90,
    testnet: Boolean = false,
    backendFallback: (suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>)? = null
  ): Result<List<CandleBar>> {
    var lastException: Exception? = null
    for ((host, api) in NetworkFactory.publicMarketApis(testnet = testnet)) {
      try {
        val raw = api.getKlines(symbol, interval, limit)
        val candles = raw.mapNotNull { row ->
          if (row.size < 6) return@mapNotNull null
          val openTime = (row[0] as? Number)?.toLong() ?: row[0].toString().toLongOrNull() ?: 0L
          val open = row[1].toString().toDoubleOrNull() ?: 0.0
          val high = row[2].toString().toDoubleOrNull() ?: 0.0
          val low = row[3].toString().toDoubleOrNull() ?: 0.0
          val close = row[4].toString().toDoubleOrNull() ?: 0.0
          val volume = row[5].toString().toDoubleOrNull() ?: 0.0
          CandleBar(openTime, open, high, low, close, volume)
        }
        if (!_isWebSocketConnected.value) {
          _activeFeedHost.value = host.removePrefix("https://").trimEnd('/')
        }
        _lastFeedError.value = null
        return Result.success(candles)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
        if (shouldFailover(e)) {
          Log.w("MarketDataRepo", "Kline host $host failed (${e.message}); trying next host")
          continue
        }
        break
      }
    }

    if (backendFallback != null) {
      try {
        val (backendApi, tokens) = backendFallback()
        val res = backendApi.getMarketKlines(
          bearer = tokens.first,
          appCheck = tokens.second,
          symbol = symbol,
          interval = interval,
          limit = limit,
          env = if (testnet) "TESTNET" else "MAINNET"
        )
        val candles = res.candles.map { c ->
          CandleBar(c.openTime, c.open, c.high, c.low, c.close, c.volume)
        }
        _activeFeedHost.value = "cloud-backend-proxy"
        _lastFeedError.value = null
        return Result.success(candles)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }

    val readable = formatError(lastException)
    _lastFeedError.value = readable
    return Result.failure(IllegalStateException(readable, lastException))
  }

  private fun shouldFailover(e: Exception): Boolean {
    return when (e) {
      is HttpException -> e.code() == 451 || e.code() >= 500
      else -> true
    }
  }

  private fun formatError(e: Exception?): String {
    if (e is HttpException && e.code() == 451) {
      return "Binance HTTP 451 (geo-restricted IP). Market feed requires data-api.binance.vision or non-US Cloud Run proxy."
    }
    return e?.localizedMessage ?: "Unable to reach Binance Spot market feed."
  }
}
