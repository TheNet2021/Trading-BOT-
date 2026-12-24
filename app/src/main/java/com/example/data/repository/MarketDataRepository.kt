package com.example.data.repository

import android.util.Log
import com.example.data.local.CachedTickerDao
import com.example.data.local.CachedTickerEntity
import com.example.data.remote.BinanceExchangeInfoDto
import com.example.data.remote.BinanceExchangeSymbolDto
import com.example.data.remote.BinanceTicker24hDto
import com.example.data.remote.NemotradeBackendApi
import com.example.data.remote.NetworkFactory
import com.example.domain.CandleBar
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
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
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import retrofit2.HttpException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class OrderBookLevel(
  val price: Double,
  val quantity: Double,
  val cumulativeQty: Double
)

data class OrderBookSnapshot(
  val symbol: String,
  val bids: List<OrderBookLevel>,
  val asks: List<OrderBookLevel>,
  val spreadPct: Double,
  val updatedAtMs: Long
)

data class PublicMarketTrade(
  val id: Long,
  val price: Double,
  val quantity: Double,
  val timeMs: Long,
  val isSellInitiated: Boolean
)

/**
 * One tradable USD-M perpetual as offered by AI Quick Trading, including the
 * exchange filters needed to judge order eligibility. In-memory only.
 */
data class QuickMarketOption(
  val symbol: String,
  val lastPrice: Double,
  val changePct: Double,
  val quoteVolume: Double,
  val minNotional: Double,
  val minQty: Double,
  val stepSize: Double,
  val status: String = "TRADING"
)

data class FundingRateItem(
  val symbol: String,
  val markPrice: Double,
  val fundingRatePct: Double,
  val nextFundingTimeMs: Long
)

object BinanceStreamParser {
  private val moshi = Moshi.Builder().build()
  private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
  private val mapAdapter = moshi.adapter<Map<String, Any?>>(mapType)

  @Suppress("UNCHECKED_CAST")
  private fun asStringMap(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

  fun buildCombinedStreamUrl(
    symbols: List<String>,
    activeSymbol: String,
    interval: String,
    testnet: Boolean = false
  ): String {
    val base = if (testnet) NetworkFactory.STREAM_FUTURES_TESTNET else NetworkFactory.STREAM_FUTURES_MAINNET
    val cleanSymbols = (symbols + activeSymbol)
      .map { it.trim().lowercase() }
      .filter { it.length >= 5 }
      .distinct()
      .take(16)
    val tickerStreams = cleanSymbols.map { "${it}@ticker" }
    val cleanActive = activeSymbol.trim().lowercase()
    val klineStream = if (cleanActive.length >= 5) listOf("${cleanActive}@kline_${interval.trim()}") else emptyList()
    val allStreams = (tickerStreams + klineStream).distinct().joinToString("/")
    if (allStreams.isBlank()) return ""
    return "$base?streams=$allStreams"
  }

  fun parseTickerStreamMessage(rawJson: String): CachedTickerEntity? {
    return try {
      val root = mapAdapter.fromJson(rawJson) ?: return null
      val data = asStringMap(root["data"]) ?: root
      val eventType = data["e"]?.toString().orEmpty()
      if (eventType != "24hrTicker" && eventType != "24hrMiniTicker") return null

      val symbol = data["s"]?.toString()?.uppercase().orEmpty()
      if (symbol.isBlank()) return null

      val lastPrice = data["c"]?.toString()?.toDoubleOrNull() ?: return null
      if (lastPrice <= 0.0) return null

      val openPrice = data["o"]?.toString()?.toDoubleOrNull() ?: 0.0
      val pct = data["P"]?.toString()?.toDoubleOrNull()
        ?: if (openPrice > 0.0) ((lastPrice - openPrice) / openPrice) * 100.0 else 0.0
      val highPrice = data["h"]?.toString()?.toDoubleOrNull() ?: lastPrice
      val lowPrice = data["l"]?.toString()?.toDoubleOrNull() ?: lastPrice
      val quoteVolume = data["q"]?.toString()?.toDoubleOrNull() ?: 0.0
      val eventTime = (data["E"] as? Number)?.toLong()?.takeIf { it > 0L } ?: System.currentTimeMillis()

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
      val root = mapAdapter.fromJson(rawJson) ?: return null
      val data = asStringMap(root["data"]) ?: root
      if (data["e"]?.toString() != "kline") return null
      val k = asStringMap(data["k"]) ?: return null
      val symbol = (data["s"]?.toString()?.takeIf { it.isNotBlank() } ?: k["s"]?.toString().orEmpty()).uppercase()
      val interval = k["i"]?.toString().orEmpty()
      val openTime = (k["t"] as? Number)?.toLong() ?: k["t"]?.toString()?.toLongOrNull() ?: 0L
      val open = k["o"]?.toString()?.toDoubleOrNull() ?: return null
      val high = k["h"]?.toString()?.toDoubleOrNull() ?: return null
      val low = k["l"]?.toString()?.toDoubleOrNull() ?: return null
      val close = k["c"]?.toString()?.toDoubleOrNull() ?: return null
      val volume = k["v"]?.toString()?.toDoubleOrNull() ?: 0.0
      if (symbol.isBlank() || interval.isBlank() || openTime <= 0L) return null
      Triple(symbol, interval, CandleBar(openTime, open, high, low, close, volume))
    } catch (_: Exception) {
      null
    }
  }

  fun mergeCandleBar(
    existing: List<CandleBar>,
    liveBar: CandleBar,
    maxBars: Int = 180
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

  private val mainnetMemoryTickers = ConcurrentHashMap<String, CachedTickerEntity>()
  private val _mainnetTickers = MutableStateFlow<List<CachedTickerEntity>>(emptyList())
  val mainnetTickers = _mainnetTickers.asStateFlow()

  private val _explorerTickers = MutableStateFlow<List<CachedTickerEntity>>(emptyList())
  val explorerTickers = _explorerTickers.asStateFlow()

  private val _orderBook = MutableStateFlow<OrderBookSnapshot?>(null)
  val orderBook = _orderBook.asStateFlow()

  private val _recentTrades = MutableStateFlow<List<PublicMarketTrade>>(emptyList())
  val recentTrades = _recentTrades.asStateFlow()

  private val _fundingRates = MutableStateFlow<List<FundingRateItem>>(emptyList())
  val fundingRates = _fundingRates.asStateFlow()

  private val _fundingRatesError = MutableStateFlow<String?>(null)
  val fundingRatesError = _fundingRatesError.asStateFlow()

  private val _liveKlineTicks = MutableSharedFlow<Triple<String, String, CandleBar>>(extraBufferCapacity = 64)
  val liveKlineTicks = _liveKlineTicks.asSharedFlow()

  private val _isWebSocketConnected = MutableStateFlow(false)
  val isWebSocketConnected = _isWebSocketConnected.asStateFlow()

  private val _liveStreamTickMs = MutableStateFlow(0L)
  val liveStreamTickMs = _liveStreamTickMs.asStateFlow()

  private val _activeFeedHost = MutableStateFlow("fapi.binance.com")
  val activeFeedHost = _activeFeedHost.asStateFlow()

  private val _lastFeedError = MutableStateFlow<String?>(null)
  val lastFeedError = _lastFeedError.asStateFlow()

  private data class CachedKlinesEntry(
    val candles: List<CandleBar>,
    val cachedAtMs: Long
  )

  private val klinesCache = ConcurrentHashMap<String, CachedKlinesEntry>()
  @Volatile
  private var cachedExchangeSymbols: List<BinanceExchangeSymbolDto> = emptyList()
  @Volatile
  private var cachedExchangeSymbolsAtMs: Long = 0L
  @Volatile
  private var cachedTestnetExchangeSymbols: List<BinanceExchangeSymbolDto> = emptyList()
  @Volatile
  private var cachedTestnetExchangeSymbolsAtMs: Long = 0L

  /** Last time a WebSocket tick was published to the heavy ticker lists. */
  @Volatile
  private var lastWsListPublishMs = 0L

  @Volatile
  private var lastRoomFlushMs = 0L

  companion object {
    /**
     * All TRADING USDT perpetuals with their order filters, for the Quick
     * Trading coin picker. Pure and unit-tested; no artificial cap.
     */
    fun buildQuickMarketOptions(
      exchangeSymbols: List<BinanceExchangeSymbolDto>,
      tickers: List<BinanceTicker24hDto>
    ): List<QuickMarketOption> {
      val tickerMap = tickers.associateBy { it.symbol.trim().uppercase() }
      return exchangeSymbols
        .filter { s ->
          val sym = s.symbol.trim().uppercase()
          s.status.equals("TRADING", ignoreCase = true) &&
            s.contractType.equals("PERPETUAL", ignoreCase = true) &&
            s.quoteAsset.equals("USDT", ignoreCase = true) &&
            sym.endsWith("USDT") && !sym.contains("_")
        }
        .map { symInfo ->
          val sym = symInfo.symbol.trim().uppercase()
          val dto = tickerMap[sym]
          val minNotionalFilter = symInfo.filters.firstOrNull {
            it.filterType.equals("MIN_NOTIONAL", ignoreCase = true)
          }
          val lotFilter = symInfo.filters.firstOrNull {
            it.filterType.equals("LOT_SIZE", ignoreCase = true)
          } ?: symInfo.filters.firstOrNull {
            it.filterType.equals("MARKET_LOT_SIZE", ignoreCase = true)
          }
          QuickMarketOption(
            symbol = sym,
            lastPrice = dto?.lastPrice?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0,
            changePct = dto?.priceChangePercent?.toDoubleOrNull() ?: 0.0,
            quoteVolume = dto?.quoteVolume?.toDoubleOrNull()
              ?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            minNotional = (minNotionalFilter?.notional ?: minNotionalFilter?.minNotional)
              ?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0,
            minQty = lotFilter?.minQty?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0,
            stepSize = lotFilter?.stepSize?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0,
            status = symInfo.status.uppercase()
          )
        }
        .distinctBy { it.symbol }
        .sortedWith(
          compareByDescending<QuickMarketOption> { it.lastPrice > 0.0 }
            .thenByDescending { it.quoteVolume }
            .thenBy { it.symbol }
        )
    }

    fun filterAndMergePerpetualMarkets(
      exchangeSymbols: List<BinanceExchangeSymbolDto>,
      tickers: List<BinanceTicker24hDto>,
      nowMs: Long = System.currentTimeMillis()
    ): List<CachedTickerEntity> {
      val tickerMap = tickers.associateBy { it.symbol.trim().uppercase() }
      val validPerpetuals = exchangeSymbols.filter { s ->
        val sym = s.symbol.trim().uppercase()
        s.status.equals("TRADING", ignoreCase = true) &&
          s.contractType.equals("PERPETUAL", ignoreCase = true) &&
          s.quoteAsset.equals("USDT", ignoreCase = true) &&
          sym.endsWith("USDT") &&
          !sym.contains("_")
      }
      if (validPerpetuals.isNotEmpty()) {
        return validPerpetuals
          .map { symInfo ->
            val sym = symInfo.symbol.trim().uppercase()
            val dto = tickerMap[sym]
            val last = dto?.lastPrice?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
            val vol = dto?.quoteVolume?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            CachedTickerEntity(
              symbol = sym,
              lastPrice = last,
              priceChangePercent = dto?.priceChangePercent?.toDoubleOrNull() ?: 0.0,
              quoteVolume = vol,
              highPrice = dto?.highPrice?.toDoubleOrNull() ?: last,
              lowPrice = dto?.lowPrice?.toDoubleOrNull() ?: last,
              updatedAtMs = nowMs
            )
          }
          .distinctBy { it.symbol }
          .sortedWith(
            compareByDescending<CachedTickerEntity> { it.lastPrice > 0.0 }
              .thenByDescending { it.quoteVolume }
              .thenBy { it.symbol }
          )
      }
      // Fallback if exchangeInfo is unavailable: keep all non-delivery USDT tickers without artificial volume/60 cap
      return tickers
        .asSequence()
        .mapNotNull { dto ->
          val sym = dto.symbol.trim().uppercase()
          if (!sym.endsWith("USDT") || sym.contains("_")) return@mapNotNull null
          val last = dto.lastPrice.toDoubleOrNull() ?: return@mapNotNull null
          if (last <= 0.0) return@mapNotNull null
          val vol = dto.quoteVolume.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
          CachedTickerEntity(
            symbol = sym,
            lastPrice = last,
            priceChangePercent = dto.priceChangePercent.toDoubleOrNull() ?: 0.0,
            quoteVolume = vol,
            highPrice = dto.highPrice.toDoubleOrNull() ?: last,
            lowPrice = dto.lowPrice.toDoubleOrNull() ?: last,
            updatedAtMs = nowMs
          )
        }
        .distinctBy { it.symbol }
        .sortedByDescending { it.quoteVolume }
        .toList()
    }
  }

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
    val cleanSymbols = symbols.map { it.trim().uppercase() }.filter { it.length >= 5 }.distinct()
    val url = BinanceStreamParser.buildCombinedStreamUrl(cleanSymbols, activeSymbol, interval, testnet)
    if (url.isBlank()) {
      _isWebSocketConnected.value = false
      emit(false)
      return@flow
    }
    val streamHostLabel = if (testnet) "demo-fstream.binance.com" else "fstream.binance.com"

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
              if (!testnet) {
                mainnetMemoryTickers[entity.symbol] = entity
              }
              // Throttle heavy list publication to at most once per second:
              // every tick used to rebuild + fully sort several lists and
              // recompose the whole shell, which froze navigation back to
              // the Main tab on modest phones. Prices stay live (memory maps
              // update per tick; lists publish the latest snapshot ≤1/s).
              if (now - lastWsListPublishMs >= 1_000L) {
                lastWsListPublishMs = now
                _liveTickers.value = memoryTickers.values.sortedByDescending { it.quoteVolume }
                if (!testnet) {
                  _mainnetTickers.value = mainnetMemoryTickers.values.sortedByDescending { it.quoteVolume }
                }
                if (_explorerTickers.value.isNotEmpty()) {
                  val bySymbol = memoryTickers
                  _explorerTickers.value = _explorerTickers.value.map { cur ->
                    bySymbol[cur.symbol] ?: cur
                  }
                }
                _liveStreamTickMs.value = now
              }
              _lastFeedError.value = null
              if (now - lastRoomFlushMs >= 1500L) {
                lastRoomFlushMs = now
                val snapshot = memoryTickers.values.toList()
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
            Log.w("MarketDataRepo", "Futures WebSocket error (${response?.code}): ${t.message}")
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
    val clean = symbols.map { it.trim().uppercase() }.filter { it.length >= 5 }.distinct()
    if (clean.isEmpty()) {
      return Result.success(emptyList())
    }
    val wantedSet = clean.toSet()

    var lastException: Exception? = null
    for ((host, api) in NetworkFactory.publicFuturesApis(testnet = testnet)) {
      try {
        val dtos = withTimeoutOrNull(4_500L) { api.getAllTickers24h() }
          ?: throw java.net.SocketTimeoutException("Binance ticker request timed out on $host")
        val now = System.currentTimeMillis()
        val entities = dtos
          .filter { wantedSet.contains(it.symbol.uppercase()) }
          .map { dto ->
            CachedTickerEntity(
              symbol = dto.symbol.uppercase(),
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
        if (!testnet) {
          entities.forEach { mainnetMemoryTickers[it.symbol] = it }
          _mainnetTickers.value = mainnetMemoryTickers.values.sortedByDescending { it.quoteVolume }
        }
        val explorerAll = if (cachedExchangeSymbols.isNotEmpty()) {
          filterAndMergePerpetualMarkets(cachedExchangeSymbols, dtos, now)
        } else emptyList()
        if (explorerAll.isNotEmpty()) {
          _explorerTickers.value = explorerAll
        } else if (_explorerTickers.value.isNotEmpty()) {
          val updatedMap = entities.associateBy { it.symbol }
          _explorerTickers.value = _explorerTickers.value.map { cur -> updatedMap[cur.symbol] ?: cur }
        }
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
        if (shouldFailover(e)) continue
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
          env = if (testnet) "TESTNET" else "MAINNET",
          market = "FUTURES"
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
        if (!testnet) {
          entities.forEach { mainnetMemoryTickers[it.symbol] = it }
          _mainnetTickers.value = mainnetMemoryTickers.values.sortedByDescending { it.quoteVolume }
        }
        if (_explorerTickers.value.isNotEmpty()) {
          val updatedMap = entities.associateBy { it.symbol }
          _explorerTickers.value = _explorerTickers.value.map { cur -> updatedMap[cur.symbol] ?: cur }
        }
        _liveStreamTickMs.value = now
        tickerDao.upsertAll(entities)
        _activeFeedHost.value = "cloud-futures-proxy"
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

  suspend fun fetchExplorerMarkets(
    backendFallback: (suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>)? = null
  ): Result<List<CachedTickerEntity>> {
    var lastException: Exception? = null
    for ((host, api) in NetworkFactory.publicFuturesApis(testnet = false)) {
      try {
        val now = System.currentTimeMillis()
        val exchangeSymbols = if (cachedExchangeSymbols.isNotEmpty() && now - cachedExchangeSymbolsAtMs < 300_000L) {
          cachedExchangeSymbols
        } else {
          withTimeoutOrNull(6_000L) { api.getExchangeInfo().symbols }?.also { fetched ->
            if (fetched.isNotEmpty()) {
              cachedExchangeSymbols = fetched
              cachedExchangeSymbolsAtMs = now
            }
          } ?: cachedExchangeSymbols
        }
        val rawTickers = withTimeoutOrNull(6_000L) { api.getAllTickers24h() }
          ?: throw java.net.SocketTimeoutException("Binance explorer request timed out on $host")

        val allPerpetuals = filterAndMergePerpetualMarkets(
          exchangeSymbols = exchangeSymbols,
          tickers = rawTickers,
          nowMs = now
        )
        if (allPerpetuals.isNotEmpty()) {
          _explorerTickers.value = allPerpetuals
          _liveStreamTickMs.value = now
          if (!_isWebSocketConnected.value) {
            _activeFeedHost.value = host.removePrefix("https://").trimEnd('/')
          }
          _lastFeedError.value = null
          return Result.success(allPerpetuals)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }

    if (backendFallback != null) {
      try {
        val (backendApi, tokens) = backendFallback()
        val res = backendApi.getExplorerMarkets(
          bearer = tokens.first,
          appCheck = tokens.second,
          env = "MAINNET",
          limit = 1000,
          offset = 0
        )
        val now = System.currentTimeMillis()
        val list = res.tickers.map { dto ->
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
        if (list.isNotEmpty()) {
          _explorerTickers.value = list
          _liveStreamTickMs.value = now
          return Result.success(list)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }
    return Result.failure(IllegalStateException(formatError(lastException), lastException))
  }

  /**
   * Full Quick Trading catalogue for one environment: exchangeInfo (with
   * filters) + 24h tickers from that environment's public hosts only.
   * Testnet therefore lists/prices Testnet markets, never Mainnet ones.
   */
  suspend fun fetchQuickMarkets(testnet: Boolean): Result<List<QuickMarketOption>> {
    var lastException: Exception? = null
    for ((host, api) in NetworkFactory.publicFuturesApis(testnet = testnet)) {
      try {
        val now = System.currentTimeMillis()
        val cachedSymbols = if (testnet) cachedTestnetExchangeSymbols else cachedExchangeSymbols
        val cachedAt = if (testnet) cachedTestnetExchangeSymbolsAtMs else cachedExchangeSymbolsAtMs
        val exchangeSymbols = if (cachedSymbols.isNotEmpty() && now - cachedAt < 300_000L) {
          cachedSymbols
        } else {
          withTimeoutOrNull(6_000L) { api.getExchangeInfo().symbols }?.also { fetched ->
            if (fetched.isNotEmpty()) {
              if (testnet) {
                cachedTestnetExchangeSymbols = fetched
                cachedTestnetExchangeSymbolsAtMs = now
              } else {
                cachedExchangeSymbols = fetched
                cachedExchangeSymbolsAtMs = now
              }
            }
          } ?: cachedSymbols
        }
        if (exchangeSymbols.isEmpty()) {
          throw java.net.SocketTimeoutException("Binance exchangeInfo timed out on $host")
        }
        val rawTickers = withTimeoutOrNull(6_000L) { api.getAllTickers24h() }
          ?: throw java.net.SocketTimeoutException("Binance ticker request timed out on $host")
        val options = buildQuickMarketOptions(exchangeSymbols, rawTickers)
        if (options.isNotEmpty()) {
          if (!testnet) {
            _explorerTickers.value = filterAndMergePerpetualMarkets(exchangeSymbols, rawTickers, now)
          }
          _lastFeedError.value = null
          return Result.success(options)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }
    return Result.failure(IllegalStateException(formatError(lastException), lastException))
  }

  /**
   * Real best bid/ask spread (%) for [symbol] in the given environment,
   * from the public depth endpoint (limit 5). Returns null when the book
   * cannot be read or is invalid — callers in the Auto path must abstain
   * on null instead of silently assuming a 0 spread.
   */
  suspend fun fetchSpreadPct(symbol: String, testnet: Boolean): Double? {
    for ((_, api) in NetworkFactory.publicFuturesApis(testnet = testnet)) {
      try {
        val depth = withTimeoutOrNull(4_000L) { api.getOrderBook(symbol, limit = 5) } ?: continue
        val bestBid = depth.bids.firstOrNull()?.getOrNull(0)?.toDoubleOrNull() ?: continue
        val bestAsk = depth.asks.firstOrNull()?.getOrNull(0)?.toDoubleOrNull() ?: continue
        if (bestBid > 0.0 && bestAsk >= bestBid) {
          return ((bestAsk - bestBid) / bestBid) * 100.0
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Try the next public host; null (unknown) if all fail.
      }
    }
    return null
  }

  suspend fun fetchOrderBookAndTrades(
    symbol: String,
    backendFallback: (suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>)? = null
  ): Result<Unit> {
    var lastException: Exception? = null
    for ((_, api) in NetworkFactory.publicFuturesApis(testnet = false)) {
      try {
        val depth = api.getOrderBook(symbol, limit = 20)
        val tradesDto = api.getRecentTrades(symbol, limit = 24)
        var bidAcc = 0.0
        val bids = depth.bids.mapNotNull { row ->
          if (row.size < 2) return@mapNotNull null
          val p = row[0].toDoubleOrNull() ?: return@mapNotNull null
          val q = row[1].toDoubleOrNull() ?: return@mapNotNull null
          bidAcc += q
          OrderBookLevel(p, q, bidAcc)
        }
        var askAcc = 0.0
        val asks = depth.asks.mapNotNull { row ->
          if (row.size < 2) return@mapNotNull null
          val p = row[0].toDoubleOrNull() ?: return@mapNotNull null
          val q = row[1].toDoubleOrNull() ?: return@mapNotNull null
          askAcc += q
          OrderBookLevel(p, q, askAcc)
        }
        val bestBid = bids.firstOrNull()?.price ?: 0.0
        val bestAsk = asks.firstOrNull()?.price ?: 0.0
        val spreadPct = if (bestBid > 0.0 && bestAsk > bestBid) ((bestAsk - bestBid) / bestBid) * 100.0 else 0.0
        _orderBook.value = OrderBookSnapshot(symbol, bids, asks, spreadPct, System.currentTimeMillis())

        _recentTrades.value = tradesDto.reversed().mapNotNull { t ->
          val p = t.price.toDoubleOrNull() ?: return@mapNotNull null
          val q = t.qty.toDoubleOrNull() ?: return@mapNotNull null
          PublicMarketTrade(t.id, p, q, t.time, t.isBuyerMaker)
        }
        return Result.success(Unit)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }

    if (backendFallback != null) {
      try {
        val (backendApi, tokens) = backendFallback()
        val depth = backendApi.getMarketDepth(tokens.first, tokens.second, symbol, limit = 20)
        val tradesRes = backendApi.getMarketRecentTrades(tokens.first, tokens.second, symbol, limit = 24)
        var bidAcc = 0.0
        val bids = depth.bids.map { lvl ->
          bidAcc += lvl.qty
          OrderBookLevel(lvl.price, lvl.qty, bidAcc)
        }
        var askAcc = 0.0
        val asks = depth.asks.map { lvl ->
          askAcc += lvl.qty
          OrderBookLevel(lvl.price, lvl.qty, askAcc)
        }
        val bestBid = bids.firstOrNull()?.price ?: 0.0
        val bestAsk = asks.firstOrNull()?.price ?: 0.0
        val spreadPct = if (bestBid > 0.0 && bestAsk > bestBid) ((bestAsk - bestBid) / bestBid) * 100.0 else 0.0
        _orderBook.value = OrderBookSnapshot(symbol, bids, asks, spreadPct, System.currentTimeMillis())
        _recentTrades.value = tradesRes.trades.map { t ->
          PublicMarketTrade(t.id.toLongOrNull() ?: 0L, t.price, t.qty, t.time, t.isBuyerMaker)
        }
        return Result.success(Unit)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }

    return Result.failure(IllegalStateException(formatError(lastException), lastException))
  }

  suspend fun fetchFundingRates(
    backendFallback: (suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>)? = null
  ): Result<List<FundingRateItem>> {
    var lastException: Exception? = null
    for ((_, api) in NetworkFactory.publicFuturesApis(testnet = false)) {
      try {
        val list = api.getPremiumIndex()
          .filter { it.symbol.endsWith("USDT") }
          .mapNotNull { dto ->
            val mark = dto.markPrice.toDoubleOrNull() ?: return@mapNotNull null
            val rate = (dto.lastFundingRate.toDoubleOrNull() ?: return@mapNotNull null) * 100.0
            FundingRateItem(dto.symbol, mark, rate, dto.nextFundingTime)
          }
          .sortedByDescending { kotlin.math.abs(it.fundingRatePct) }
          .take(30)
        _fundingRates.value = list
        _fundingRatesError.value = null
        return Result.success(list)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }

    if (backendFallback != null) {
      try {
        val (backendApi, tokens) = backendFallback()
        val res = backendApi.getMarketFundingRates(tokens.first, tokens.second)
        val list = res.rates.map { dto ->
          FundingRateItem(dto.symbol, dto.markPrice, dto.fundingRatePct, dto.nextFundingTime)
        }
        _fundingRates.value = list
        _fundingRatesError.value = null
        return Result.success(list)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastException = e
      }
    }

    val errMsg = formatError(lastException)
    _fundingRatesError.value = errMsg
    return Result.failure(IllegalStateException(errMsg, lastException))
  }

  suspend fun fetchKlines(
    symbol: String,
    interval: String = "1h",
    limit: Int = 120,
    testnet: Boolean = false,
    backendFallback: (suspend () -> Pair<NemotradeBackendApi, Pair<String, String?>>)? = null
  ): Result<List<CandleBar>> {
    val cleanSymbol = symbol.trim().uppercase()
    val cacheKey = "$cleanSymbol:$interval:$limit:$testnet"
    val cached = klinesCache[cacheKey]
    if (cached != null && System.currentTimeMillis() - cached.cachedAtMs < 15_000L && cached.candles.isNotEmpty()) {
      return Result.success(cached.candles)
    }
    var lastException: Exception? = null
    for ((host, api) in NetworkFactory.publicFuturesApis(testnet = testnet)) {
      try {
        val raw = withTimeoutOrNull(4_000L) { api.getKlines(cleanSymbol, interval, limit) }
          ?: throw java.net.SocketTimeoutException("Klines timed out for $cleanSymbol on $host")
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
        if (candles.isNotEmpty()) {
          klinesCache[cacheKey] = CachedKlinesEntry(candles, System.currentTimeMillis())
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
        if (shouldFailover(e)) continue
        break
      }
    }

    if (backendFallback != null) {
      try {
        val (backendApi, tokens) = backendFallback()
        val res = withTimeoutOrNull(5_000L) {
          backendApi.getMarketKlines(
            bearer = tokens.first,
            appCheck = tokens.second,
            symbol = cleanSymbol,
            interval = interval,
            limit = limit,
            env = if (testnet) "TESTNET" else "MAINNET",
            market = "FUTURES"
          )
        } ?: throw java.net.SocketTimeoutException("Worker proxy klines timed out for $cleanSymbol")
        val candles = res.candles.map { c ->
          CandleBar(c.openTime, c.open, c.high, c.low, c.close, c.volume)
        }
        if (candles.isNotEmpty()) {
          klinesCache[cacheKey] = CachedKlinesEntry(candles, System.currentTimeMillis())
        }
        _activeFeedHost.value = "cloud-futures-proxy"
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
      return "Binance Futures HTTP 451 (geo-restricted IP). Connect your Cloudflare Worker proxy URL in Settings."
    }
    return e?.localizedMessage ?: "Unable to reach Binance USD-M Futures market feed."
  }
}
