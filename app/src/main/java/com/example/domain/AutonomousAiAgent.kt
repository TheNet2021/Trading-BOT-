package com.example.domain

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

data class AiMarketCandidate(
  val symbol: String,
  val lastPrice: Double,
  val change24hPct: Double,
  val quoteVolumeUsdt: Double,
  val indicators: IndicatorSnapshot
)

data class AiTradeProposal(
  val action: String,
  val symbol: String,
  val confidence: Double,
  val entryPrice: Double,
  val stopLoss: Double,
  val takeProfit: Double,
  val positionFraction: Double,
  val technicalSummary: String,
  val reasoning: String,
  val rejectedPairs: List<String>,
  val modelUsed: String,
  val latencyMs: Long
)

data class AiConnectivityResult(
  val ok: Boolean,
  val latencyMs: Long,
  val modelUsed: String,
  val message: String
)

class AutonomousAiAgent {
  companion object {
    private const val TAG = "AutonomousAiAgent"
    const val DEFAULT_PRIMARY_MODEL = "gemini-4-hydrogen"
    const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
    private const val PRIMARY_TIMEOUT_MS = 25_000L
    private const val FALLBACK_TIMEOUT_MS = 35_000L

    private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
    private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
    private val TRANSIENT_PHRASES = listOf(
      "unavailable",
      "overloaded",
      "high demand",
      "resource exhausted",
      "resource_exhausted",
      "quota",
      "rate limit",
      "too many requests",
      "deadline exceeded"
    )

    fun sanitizeSupportedModel(raw: String): String {
      val clean = raw.trim().lowercase()
      return when {
        clean.contains("3.5-flash-lite") -> "gemini-3.5-flash-lite"
        clean.contains("3.8-flash") -> "gemini-3.8-flash"
        clean.contains("4-argon") -> "gemini-4-argon"
        clean.contains("4-hydrogen") -> "gemini-4-hydrogen"
        else -> DEFAULT_PRIMARY_MODEL
      }
    }

    private fun thinkingLevelFor(modelName: String): ThinkingLevel {
      return when (modelName) {
        "gemini-3.5-flash-lite" -> ThinkingLevel.MINIMAL
        else -> ThinkingLevel.LOW
      }
    }
  }

  private val tradeProposalSchema = Schema.obj(
    properties = mapOf(
      "action" to Schema.enumeration(
        values = listOf("BUY", "SELL", "HOLD", "NO_TRADE"),
        description = "Spot trading action. Choose NO_TRADE whenever setup quality or R:R is unfavorable."
      ),
      "symbol" to Schema.string(description = "Selected Binance Spot symbol such as BTCUSDT"),
      "confidence" to Schema.double(description = "Confidence score from 0.0 to 1.0"),
      "entryPrice" to Schema.double(description = "Exact Spot market entry price from telemetry"),
      "stopLoss" to Schema.double(description = "Deterministic stop-loss price"),
      "takeProfit" to Schema.double(description = "Deterministic take-profit target price"),
      "positionFraction" to Schema.double(description = "Fraction of allocated capital between 0.0 and 0.45"),
      "technicalSummary" to Schema.string(description = "Concise indicator telemetry breakdown"),
      "reasoning" to Schema.string(description = "Clear explanation of opportunity comparison, liquidity, and risk"),
      "rejectedPairs" to Schema.array(
        items = Schema.string(),
        description = "Other scanned symbols that were passed over and why"
      )
    )
  )

  private val healthPingSchema = Schema.obj(
    properties = mapOf(
      "status" to Schema.string(description = "READY"),
      "agent" to Schema.string(description = "Agent capability confirmation")
    )
  )

  private val primaryStructuredModel by lazy {
    createStructuredModel(DEFAULT_PRIMARY_MODEL)
  }

  private val fallbackStructuredModel by lazy {
    createStructuredModel(FALLBACK_MODEL)
  }

  private val primaryAnalystModel by lazy {
    createAnalystModel(DEFAULT_PRIMARY_MODEL)
  }

  private val fallbackAnalystModel by lazy {
    createAnalystModel(FALLBACK_MODEL)
  }

  private fun agentSystemInstruction(): Content = content {
    text(
      "You are the Autonomous AI Trading Agent for NEMOTRADE AI, an institutional cryptocurrency Spot quantitative analyst.\n" +
        "Strict rules:\n" +
        "1. Binance Spot market ONLY — never propose futures, margin, short selling, or leverage.\n" +
        "2. Compare all provided trading pairs across EMA trend alignment, RSI momentum, ATR volatility, 24h liquidity, and open positions.\n" +
        "3. Capital preservation comes first: choose NO_TRADE whenever risk/reward, trend clarity, or liquidity is weak.\n" +
        "4. Use exact prices from the live telemetry provided; never fabricate prices.\n" +
        "5. Never ask for or output API keys or secrets."
    )
  }

  private fun createStructuredModel(modelName: String, temperature: Float = 0.2f): GenerativeModel {
    val safeName = sanitizeSupportedModel(modelName)
    return Firebase.ai.generativeModel(
      modelName = safeName,
      generationConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = tradeProposalSchema
        maxOutputTokens = 4096
        this.temperature = temperature.coerceIn(0f, 1f)
        thinkingConfig = thinkingConfig {
          thinkingLevel = thinkingLevelFor(safeName)
        }
      },
      systemInstruction = agentSystemInstruction()
    )
  }

  private fun createAnalystModel(modelName: String): GenerativeModel {
    val safeName = sanitizeSupportedModel(modelName)
    return Firebase.ai.generativeModel(
      modelName = safeName,
      generationConfig = generationConfig {
        maxOutputTokens = 4096
        temperature = 0.25f
        thinkingConfig = thinkingConfig {
          thinkingLevel = thinkingLevelFor(safeName)
        }
      },
      systemInstruction = agentSystemInstruction()
    )
  }

  private fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) return true
    if (e is ServerException) {
      val msg = e.message.orEmpty().lowercase()
      if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
      return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
    }
    return false
  }

  private suspend fun <T> runWithFallback(
    primary: GenerativeModel,
    fallback: GenerativeModel,
    primaryName: String,
    block: suspend (GenerativeModel, String) -> T
  ): T {
    try {
      return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary, primaryName) }
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(TAG, "Primary model $primaryName timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over to $FALLBACK_MODEL", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) throw e
      Log.w(TAG, "Primary model $primaryName hit transient error; failing over to $FALLBACK_MODEL", e)
    }
    return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback, FALLBACK_MODEL) }
  }

  suspend fun verifyConnectivity(configuredModel: String): AiConnectivityResult {
    val primaryName = sanitizeSupportedModel(configuredModel)
    val start = System.currentTimeMillis()
    val pingPrimary = Firebase.ai.generativeModel(
      modelName = primaryName,
      generationConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = healthPingSchema
        maxOutputTokens = 1024
        thinkingConfig = thinkingConfig {
          thinkingLevel = thinkingLevelFor(primaryName)
        }
      }
    )
    val pingFallback = Firebase.ai.generativeModel(
      modelName = FALLBACK_MODEL,
      generationConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = healthPingSchema
        maxOutputTokens = 1024
        thinkingConfig = thinkingConfig {
          thinkingLevel = ThinkingLevel.MINIMAL
        }
      }
    )

    val (modelUsed, raw) = runWithFallback(pingPrimary, pingFallback, primaryName) { model, name ->
      val buf = StringBuilder()
      model.generateContentStream("Confirm readiness for autonomous Spot market analysis.").collect { chunk ->
        buf.append(chunk.text.orEmpty())
      }
      name to buf.toString()
    }
    val latency = System.currentTimeMillis() - start
    if (raw.isBlank()) {
      return AiConnectivityResult(false, latency, modelUsed, "AI Agent returned an empty health check.")
    }
    val obj = JSONObject(raw)
    val status = obj.optString("status", "READY")
    return AiConnectivityResult(
      ok = true,
      latencyMs = latency,
      modelUsed = modelUsed,
      message = "AI Agent active ($modelUsed • $status in ${latency}ms)"
    )
  }

  suspend fun analyzeMarkets(
    candidates: List<AiMarketCandidate>,
    allocatedCapitalUsdt: Double,
    usedCapitalUsdt: Double,
    openSymbols: List<String>,
    recentPerformanceSummary: String,
    configuredModel: String,
    temperature: Double,
    minConfidence: Double,
    allowNoTrade: Boolean,
    defaultSlPct: Double,
    defaultTpPct: Double
  ): AiTradeProposal {
    val primaryName = sanitizeSupportedModel(configuredModel)
    val primary = if (primaryName == DEFAULT_PRIMARY_MODEL && temperature == 0.2) {
      primaryStructuredModel
    } else {
      createStructuredModel(primaryName, temperature.toFloat())
    }
    val fallback = if (temperature == 0.2) {
      fallbackStructuredModel
    } else {
      createStructuredModel(FALLBACK_MODEL, temperature.toFloat())
    }

    val payload = JSONObject().apply {
      put("allocatedCapitalUsdt", allocatedCapitalUsdt)
      put("usedCapitalUsdt", usedCapitalUsdt)
      put("availableCapitalUsdt", (allocatedCapitalUsdt - usedCapitalUsdt).coerceAtLeast(0.0))
      put("openPositionSymbols", JSONArray(openSymbols))
      put("recentPerformance", recentPerformanceSummary)
      put("minConfidenceRequired", minConfidence)
      put("allowNoTrade", allowNoTrade)
      put("defaultStopLossPct", defaultSlPct)
      put("defaultTakeProfitPct", defaultTpPct)
      put(
        "marketTelemetry",
        JSONArray().apply {
          candidates.forEach { c ->
            put(
              JSONObject().apply {
                put("symbol", c.symbol)
                put("lastPrice", c.lastPrice)
                put("change24hPct", c.change24hPct)
                put("quoteVolumeUsdt", c.quoteVolumeUsdt)
                put("ema9", c.indicators.ema9)
                put("ema21", c.indicators.ema21)
                put("rsi14", c.indicators.rsi14)
                put("atr14", c.indicators.atr14)
                put("volumeRatio", c.indicators.volumeRatio)
                put("trendBias", c.indicators.trendBias)
              }
            )
          }
        }
      )
    }

    val prompt = "Analyze the live Binance Spot market telemetry below. Compare every pair, determine whether a high-conviction Spot entry or exit exists (or NO_TRADE if unfavorable), and return structured JSON matching the schema.\n$payload"

    val start = System.currentTimeMillis()
    val (modelUsed, jsonText) = runWithFallback(primary, fallback, primaryName) { model, usedName ->
      val buffer = StringBuilder()
      model.generateContentStream(prompt).collect { chunk ->
        buffer.append(chunk.text.orEmpty())
      }
      usedName to buffer.toString()
    }
    val latencyMs = System.currentTimeMillis() - start

    if (jsonText.isBlank()) {
      throw IllegalStateException("AI Agent returned an empty response.")
    }

    val json = JSONObject(jsonText)
    val rejectedArray = json.optJSONArray("rejectedPairs")
    val rejected = if (rejectedArray != null) {
      (0 until rejectedArray.length()).mapNotNull { idx -> rejectedArray.optString(idx).takeIf { it.isNotBlank() } }
    } else {
      emptyList()
    }

    return AiTradeProposal(
      action = json.optString("action", "NO_TRADE"),
      symbol = json.optString("symbol", candidates.firstOrNull()?.symbol ?: "BTCUSDT"),
      confidence = json.optDouble("confidence", 0.0).coerceIn(0.0, 1.0),
      entryPrice = json.optDouble("entryPrice", 0.0).coerceAtLeast(0.0),
      stopLoss = json.optDouble("stopLoss", 0.0).coerceAtLeast(0.0),
      takeProfit = json.optDouble("takeProfit", 0.0).coerceAtLeast(0.0),
      positionFraction = json.optDouble("positionFraction", 0.0).coerceIn(0.0, 0.5),
      technicalSummary = json.optString("technicalSummary", "Market telemetry scanned."),
      reasoning = json.optString("reasoning", "AI quantitative evaluation complete."),
      rejectedPairs = rejected,
      modelUsed = modelUsed,
      latencyMs = latencyMs
    )
  }

  fun streamAnalystQuery(
    question: String,
    contextSummary: String,
    configuredModel: String
  ): Flow<Pair<String, String>> = flow {
    val primaryName = sanitizeSupportedModel(configuredModel)
    val primary = if (primaryName == DEFAULT_PRIMARY_MODEL) primaryAnalystModel else createAnalystModel(primaryName)
    val prompt = "Live Portfolio & Binance Spot Telemetry:\n$contextSummary\n\nTrader Question:\n$question\n\nProvide an actionable, disciplined Spot trading analysis referencing the real prices, RSI/EMA/ATR values, and risk constraints above."

    try {
      withTimeout(PRIMARY_TIMEOUT_MS) {
        val acc = StringBuilder()
        primary.generateContentStream(prompt).collect { chunk ->
          val delta = chunk.text
          if (!delta.isNullOrEmpty()) {
            acc.append(delta)
            emit(primaryName to acc.toString())
          }
        }
      }
      return@flow
    } catch (e: TimeoutCancellationException) {
      currentCoroutineContext().ensureActive()
      Log.w(TAG, "Analyst stream primary timed out; falling back to $FALLBACK_MODEL", e)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (!isTransientAiFailure(e)) throw e
      Log.w(TAG, "Analyst stream hit transient failure; falling back to $FALLBACK_MODEL", e)
    }

    withTimeout(FALLBACK_TIMEOUT_MS) {
      val acc = StringBuilder()
      fallbackAnalystModel.generateContentStream(prompt).collect { chunk ->
        val delta = chunk.text
        if (!delta.isNullOrEmpty()) {
          acc.append(delta)
          emit(FALLBACK_MODEL to acc.toString())
        }
      }
    }
  }
}
