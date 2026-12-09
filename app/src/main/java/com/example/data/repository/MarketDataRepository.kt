package com.example.data.repository

import android.util.Log
import com.example.data.local.CachedTickerDao
import com.example.data.local.CachedTickerEntity
import com.example.data.remote.NemotradeBackendApi
import com.example.data.remote.NetworkFactory
import com.example.domain.CandleBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import retrofit2.HttpException

class MarketDataRepository(
  private val tickerDao: CachedTickerDao
) {
  val cachedTickers: Flow<List<CachedTickerEntity>> = tickerDao.observeTickers()

  private val _activeFeedHost = MutableStateFlow("data-api.binance.vision")
  val activeFeedHost = _activeFeedHost.asStateFlow()

  private val _lastFeedError = MutableStateFlow<String?>(null)
  val lastFeedError = _lastFeedError.asStateFlow()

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
        tickerDao.upsertAll(entities)
        _activeFeedHost.value = host.removePrefix("https://").trimEnd('/')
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

    // Optional fallback through user's deployed non-US Cloud Run backend proxy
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
        _activeFeedHost.value = host.removePrefix("https://").trimEnd('/')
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
