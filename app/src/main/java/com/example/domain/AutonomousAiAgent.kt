package com.example.domain

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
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
import kotlin.math.max
import kotlin.math.roundToInt

data class AiMarketCandidate(
  val symbol: String,
  val lastPrice: Double,
  val change24hPct: Double,
  val quoteVolumeUsdt: Double,
  val indicators: IndicatorSnapshot,
  val higherTimeframeBias: String = "NEUTRAL"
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

data class ChartVisionAnalysis(
  val symbol: String,
  val marketType: String,
  val detectedPrice: Double,
  val detectedMa60: Double,
  val action: String,
  val spotExecutionAction: String,
  val confidence: Double,
  val entryPrice: Double,
  val stopLoss: Double,
  val takeProfit: Double,
  val riskRewardRatio: Double,
  val supportLevel: Double,
  val resistanceLevel: Double,
  val patternDetected: String,
  val volumeAnalysis: String,
  val invalidationCondition: String,
  val reasoning: String,
  val geometryVerified: Boolean,
  val validationNote: String,
  val modelUsed: String,
  val latencyMs: Long,
  val liveBinanceMatched: Boolean = false
)

data class AiConnectivityResult(
  val ok: Boolean,
  val latencyMs: Long,
  val modelUsed: String,
  val message: String
)

data class AgentChatMessage(
  val id: String,
  val isUser: Boolean,
  val text: String,
  val modelUsed: String = "",
  val timestampMs: Long = System.currentTimeMillis()
)

class AutonomousAiAgent {
  companion object {
    private const val TAG = "AutonomousAiAgent"
    const val DEFAULT_PRIMARY_MODEL = "gemini-4-hydrogen"
    const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
    private const val PRIMARY_TIMEOUT_MS = 25_000L
    private const val FALLBACK_TIMEOUT_MS = 35_000L
    private const val MAX_IMAGE_DIMENSION = 1600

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
      "deadline exceeded",
      "timed out",
      "timeout"
    )

    fun isFirebaseAiAvailable(): Boolean = try {
      FirebaseApp.getInstance()
      true
    } catch (_: Exception) {
      false
    }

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

    fun downscaleForVision(bitmap: Bitmap): Bitmap {
      val maxDim = max(bitmap.width, bitmap.height)
      if (maxDim <= MAX_IMAGE_DIMENSION) return bitmap
      val scale = MAX_IMAGE_DIMENSION.toFloat() / maxDim.toFloat()
      val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
      val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
      return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }
  }

  private val tradeProposalSchema = Schema.obj(
    properties = mapOf(
      "action" to Schema.enumeration(
        values = listOf("BUY", "SELL", "LONG", "SHORT", "HOLD", "NO_TRADE"),
        description = "Trading action. Use BUY/SELL/NO_TRADE for SPOT, or LONG/SHORT/NO_TRADE for FUTURES. Choose NO_TRADE whenever setup quality or R:R is unfavorable."
      ),
      "symbol" to Schema.string(description = "Selected Binance symbol such as BTCUSDT"),
      "confidence" to Schema.double(description = "Confidence score from 0.0 to 1.0"),
      "entryPrice" to Schema.double(description = "Exact market entry price from telemetry"),
      "stopLoss" to Schema.double(description = "Stop-loss price strictly below entry for BUY/LONG or strictly above entry for SHORT"),
      "takeProfit" to Schema.double(description = "Take-profit target price strictly above entry for BUY/LONG or strictly below entry for SHORT"),
      "positionFraction" to Schema.double(description = "Fraction of allocated capital between 0.0 and 0.45"),
      "technicalSummary" to Schema.string(description = "Concise multi-timeframe indicator telemetry breakdown"),
      "reasoning" to Schema.string(description = "Clear explanation of opportunity comparison, liquidity, confluence, and risk"),
      "rejectedPairs" to Schema.array(
        items = Schema.string(),
        description = "Other scanned symbols that were passed over and why"
      )
    )
  )

  private val chartVisionSchema = Schema.obj(
    properties = mapOf(
      "symbol" to Schema.string(description = "Normalized ticker symbol read from chart, e.g. BNBUSDT or HOMEUSDT"),
      "marketType" to Schema.enumeration(
        values = listOf("SPOT", "PERP"),
        description = "SPOT if Spot/Convert UI is visible; PERP if Perp/Long/Short/Mark Price is visible."
      ),
      "detectedPrice" to Schema.double(description = "Last/current asset price read directly from chart"),
      "detectedMa60" to Schema.double(description = "MA60 or primary moving average line value visible on chart, or 0 if absent"),
      "action" to Schema.enumeration(
        values = listOf("BUY", "SELL", "LONG", "SHORT", "NO_TRADE"),
        description = "Directional verdict: use BUY/SELL for SPOT setups, LONG/SHORT for PERP setups, or NO_TRADE if trend/R:R is weak or unclear."
      ),
      "confidence" to Schema.double(description = "Calibrated conviction from 0.0 to 1.0 based on price structure, MA slope, and volume."),
      "entryPrice" to Schema.double(description = "Optimal entry price (for NO_TRADE use current price)"),
      "stopLoss" to Schema.double(description = "Strict invalidation stop-loss price above/below structure"),
      "takeProfit" to Schema.double(description = "Realistic high-probability target price"),
      "supportLevel" to Schema.double(description = "Nearest visible structural support level"),
      "resistanceLevel" to Schema.double(description = "Nearest visible overhead resistance level"),
      "patternDetected" to Schema.string(description = "Price action pattern observed (e.g., Breakdown below falling MA60, Lower Highs, Bullish Reclaim)"),
      "volumeAnalysis" to Schema.string(description = "Volume spike/fade and MA(5)/MA(10) volume behavior visible in the histogram"),
      "invalidationCondition" to Schema.string(description = "Exact price close/reclaim condition that invalidates this thesis"),
      "reasoning" to Schema.string(description = "Detailed, disciplined quantitative explanation referencing exact chart prices, MA60, 24h High/Low, and volume.")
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

  private val primaryChartModel by lazy {
    createChartVisionModel(DEFAULT_PRIMARY_MODEL)
  }

  private val fallbackChartModel by lazy {
    createChartVisionModel(FALLBACK_MODEL)
  }

  private val primaryAnalystModel by lazy {
    createAnalystModel(DEFAULT_PRIMARY_MODEL)
  }

  private val fallbackAnalystModel by lazy {
    createAnalystModel(FALLBACK_MODEL)
  }

  private val primaryPingModel by lazy {
    createPingModel(DEFAULT_PRIMARY_MODEL)
  }

  private val fallbackPingModel by lazy {
    createPingModel(FALLBACK_MODEL)
  }

  private fun agentSystemInstruction(): Content = content {
    text(
      "You are the Autonomous AI Trading Agent for NEMOTRADE AI, an institutional cryptocurrency quantitative analyst with zero tolerance for errors or guesswork.\n" +
        "Strict rules:\n" +
        "1. Respect the active marketCategory: in SPOT mode propose only BUY/SELL/NO_TRADE (no shorting); in FUTURES mode (USD-M Perpetual) propose LONG, SHORT, or NO_TRADE with leverage awareness.\n" +
        "2. Compare all pairs across EMA 9/21/50 trend stack, Higher-Timeframe bias, MACD histogram, RSI momentum, Bollinger Bands, ATR volatility, Quant Score, and 24h liquidity.\n" +
        "3. Capital preservation comes first — select NO_TRADE whenever setup quality or R:R < 1.8.\n" +
        "4. Every BUY/LONG must strictly obey StopLoss < EntryPrice < TakeProfit; every SHORT setup must strictly obey TakeProfit < EntryPrice < StopLoss.\n" +
        "5. Never fabricate prices or ask for/output API keys or secrets."
    )
  }

  private fun chartVisionSystemInstruction(): Content = content {
    text(
      "You are the NEMOTRADE AI Vision Quant Engine — an institutional chart-reading trading specialist.\n" +
        "Analyze trading chart screenshots with extreme precision:\n" +
        "1. Read the exact symbol, whether it is SPOT or PERP (check Perp badge, Mark Price, Long/Short vs Spot/Convert buttons), Last Price, MA60 value, 24h High/Low, price curve slope, lower highs/higher lows, and volume bars.\n" +
        "2. Check if price is above or below MA60, whether volume spikes occurred on red sell-offs or green breakouts, and whether a bounce is weak or strong.\n" +
        "3. On SPOT charts, valid active trades are BUY (only if reclaiming MA60 / bullish structure with clean R:R) or SELL/NO_TRADE (never invent SHORT execution for Spot). On PERP charts, decide LONG, SHORT, or NO_TRADE with surgical SL/TP levels anchored above/below MA60 and swing extremes.\n" +
        "4. Geometry MUST be mathematically exact: BUY/LONG => StopLoss < EntryPrice < TakeProfit; SHORT/SELL => TakeProfit < EntryPrice < StopLoss; R:R >= 1.6."
    )
  }

  private fun createPingModel(modelName: String): GenerativeModel {
    val safeName = sanitizeSupportedModel(modelName)
    return Firebase.ai.generativeModel(
      modelName = safeName,
      generationConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = healthPingSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
          thinkingLevel = thinkingLevelFor(safeName)
        }
      }
    )
  }

  private fun createStructuredModel(modelName: String, temperature: Float = 0.15f): GenerativeModel {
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

  private fun createChartVisionModel(modelName: String): GenerativeModel {
    val safeName = sanitizeSupportedModel(modelName)
    return Firebase.ai.generativeModel(
      modelName = safeName,
      generationConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = chartVisionSchema
        maxOutputTokens = 4096
        temperature = 0.1f
        thinkingConfig = thinkingConfig {
          thinkingLevel = thinkingLevelFor(safeName)
        }
      },
      systemInstruction = chartVisionSystemInstruction()
    )
  }

  private fun createAnalystModel(modelName: String): GenerativeModel {
    val safeName = sanitizeSupportedModel(modelName)
    return Firebase.ai.generativeModel(
      modelName = safeName,
      generationConfig = generationConfig {
        maxOutputTokens = 4096
        temperature = 0.2f
        thinkingConfig = thinkingConfig {
          thinkingLevel = thinkingLevelFor(safeName)
        }
      },
      systemInstruction = agentSystemInstruction()
    )
  }

  private fun isTransientAiFailure(e: Exception): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) return true
    val msg = e.message.orEmpty().lowercase()
    if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
    if (e is ServerException) {
      return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
    }
    return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
  }

  private suspend fun <T> runWithFallback(
    primary: GenerativeModel,
    fallback: GenerativeModel,
    primaryName: String,
    block: suspend (GenerativeModel, String) -> T
  ): T {
    if (primaryName == FALLBACK_MODEL) {
      return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback, FALLBACK_MODEL) }
    }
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
    val pingPrimary = if (primaryName == DEFAULT_PRIMARY_MODEL) primaryPingModel else createPingModel(primaryName)
    val pingFallback = fallbackPingModel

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

  suspend fun analyzeChartScreenshot(
    bitmap: Bitmap,
    userNote: String,
    liveTickerContext: String,
    minConfidence: Double,
    minRiskRewardRatio: Double,
    configuredModel: String
  ): ChartVisionAnalysis {
    val primaryName = sanitizeSupportedModel(configuredModel)
    val primary = if (primaryName == DEFAULT_PRIMARY_MODEL) primaryChartModel else createChartVisionModel(primaryName)
    val scaledBitmap = downscaleForVision(bitmap)

    val instruction = buildString {
      appendLine("Inspect this Binance/trading chart screenshot carefully and produce a zero-error directional verdict.")
      if (userNote.isNotBlank()) {
        appendLine("Trader Context Note: $userNote")
      }
      if (liveTickerContext.isNotBlank()) {
        appendLine("Live Binance Spot Telemetry Match:\n$liveTickerContext")
      }
      appendLine("Minimum confidence threshold: $minConfidence | Minimum R:R threshold: $minRiskRewardRatio")
      appendLine("Verify exact price vs MA60 slope, 24h High/Low position, lower highs/higher lows, and volume bars before deciding BUY, SELL, LONG, SHORT, or NO_TRADE.")
    }

    val prompt = content {
      image(scaledBitmap)
      text(instruction)
    }

    val start = System.currentTimeMillis()
    val (modelUsed, jsonText) = runWithFallback(primary, fallbackChartModel, primaryName) { model, usedName ->
      val buf = StringBuilder()
      model.generateContentStream(prompt).collect { chunk ->
        buf.append(chunk.text.orEmpty())
      }
      usedName to buf.toString()
    }
    val latencyMs = System.currentTimeMillis() - start

    if (jsonText.isBlank()) {
      throw IllegalStateException("Vision AI Agent returned an empty response.")
    }

    val json = JSONObject(jsonText)
    return validateChartVisionFields(
      rawSymbol = json.optString("symbol", "UNKNOWN"),
      rawMarketType = json.optString("marketType", "SPOT"),
      detectedPrice = json.optDouble("detectedPrice", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
      detectedMa60 = json.optDouble("detectedMa60", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
      rawAction = json.optString("action", "NO_TRADE"),
      rawConfidence = json.optDouble("confidence", 0.0),
      rawEntryPrice = json.optDouble("entryPrice", 0.0),
      rawStopLoss = json.optDouble("stopLoss", 0.0),
      rawTakeProfit = json.optDouble("takeProfit", 0.0),
      supportLevel = json.optDouble("supportLevel", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
      resistanceLevel = json.optDouble("resistanceLevel", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
      patternDetected = json.optString("patternDetected", "Price action structure evaluated"),
      volumeAnalysis = json.optString("volumeAnalysis", "Volume histogram evaluated"),
      invalidationCondition = json.optString("invalidationCondition", "Close past Stop-Loss invalidates thesis."),
      reasoning = json.optString("reasoning", "Chart vision evaluation completed."),
      minConfidence = minConfidence,
      minRiskRewardRatio = minRiskRewardRatio,
      modelUsed = modelUsed,
      latencyMs = latencyMs,
      liveBinanceMatched = liveTickerContext.isNotBlank()
    )
  }

  fun validateChartVisionFields(
    rawSymbol: String,
    rawMarketType: String,
    detectedPrice: Double,
    detectedMa60: Double,
    rawAction: String,
    rawConfidence: Double,
    rawEntryPrice: Double,
    rawStopLoss: Double,
    rawTakeProfit: Double,
    supportLevel: Double,
    resistanceLevel: Double,
    patternDetected: String,
    volumeAnalysis: String,
    invalidationCondition: String,
    reasoning: String,
    minConfidence: Double,
    minRiskRewardRatio: Double,
    modelUsed: String,
    latencyMs: Long,
    liveBinanceMatched: Boolean
  ): ChartVisionAnalysis {
    val cleanSymbol = rawSymbol.uppercase().replace("/", "").trim().ifBlank { "UNKNOWN" }
    val cleanMarketType = rawMarketType.uppercase().let { if (it == "PERP") "PERP" else "SPOT" }
    var action = rawAction.uppercase().trim().ifBlank { "NO_TRADE" }
    val confidence = rawConfidence.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
    val entryPrice = rawEntryPrice.takeIf { it.isFinite() && it > 0.0 } ?: detectedPrice
    val stopLoss = rawStopLoss.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val takeProfit = rawTakeProfit.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

    val effectiveMinRr = minRiskRewardRatio.coerceAtLeast(1.5)
    val geo = DeterministicRiskValidator.validateDirectionalGeometry(
      action = action,
      entryPrice = entryPrice,
      stopLoss = stopLoss,
      takeProfit = takeProfit,
      minRiskRewardRatio = effectiveMinRr
    )

    var geometryVerified = geo.valid
    var validationNote = geo.reason

    if (action != "NO_TRADE") {
      if (!geo.valid) {
        action = "NO_TRADE"
        geometryVerified = false
        validationNote = "Safety Override -> NO_TRADE: ${geo.reason}"
      } else if (confidence < minConfidence) {
        action = "NO_TRADE"
        geometryVerified = false
        validationNote = "Confidence Gate -> NO_TRADE: ${(confidence * 100).toInt()}% < ${(minConfidence * 100).toInt()}% threshold."
      }
    }

    val spotExecutionAction = when {
      cleanMarketType == "PERP" -> "NO_TRADE"
      action == "LONG" -> "BUY"
      action == "SHORT" -> "NO_TRADE"
      action in listOf("BUY", "SELL") -> action
      else -> "NO_TRADE"
    }

    if (cleanMarketType == "PERP" && (action == "LONG" || action == "SHORT")) {
      validationNote = "$validationNote | Perp signal (Spot execution disabled for safety)."
    }

    return ChartVisionAnalysis(
      symbol = cleanSymbol,
      marketType = cleanMarketType,
      detectedPrice = detectedPrice,
      detectedMa60 = detectedMa60,
      action = action,
      spotExecutionAction = spotExecutionAction,
      confidence = confidence,
      entryPrice = entryPrice,
      stopLoss = stopLoss,
      takeProfit = takeProfit,
      riskRewardRatio = geo.riskRewardRatio,
      supportLevel = supportLevel,
      resistanceLevel = resistanceLevel,
      patternDetected = patternDetected.ifBlank { "Price action structure evaluated" },
      volumeAnalysis = volumeAnalysis.ifBlank { "Volume histogram evaluated" },
      invalidationCondition = invalidationCondition.ifBlank { "Close past Stop-Loss invalidates thesis." },
      reasoning = reasoning.ifBlank { "Chart vision evaluation completed." },
      geometryVerified = geometryVerified,
      validationNote = validationNote,
      modelUsed = modelUsed,
      latencyMs = latencyMs,
      liveBinanceMatched = liveBinanceMatched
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
    defaultTpPct: Double,
    marketCategory: String = "SPOT",
    futuresLeverage: Int = 1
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
      put("marketCategory", marketCategory)
      put("futuresLeverage", futuresLeverage)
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
                put("ema50", c.indicators.ema50)
                put("rsi14", c.indicators.rsi14)
                put("macdLine", c.indicators.macdLine)
                put("macdSignal", c.indicators.macdSignal)
                put("macdHistogram", c.indicators.macdHistogram)
                put("bbUpper", c.indicators.bbUpper)
                put("bbLower", c.indicators.bbLower)
                put("bbPercentB", c.indicators.bbPercentB)
                put("atr14", c.indicators.atr14)
                put("atrPct", c.indicators.atrPct)
                put("recentSupport", c.indicators.recentSupport)
                put("recentResistance", c.indicators.recentResistance)
                put("volumeRatio", c.indicators.volumeRatio)
                put("quantScore", c.indicators.quantScore)
                put("trendBias", c.indicators.trendBias)
                put("higherTimeframeBias", c.higherTimeframeBias)
              }
            )
          }
        }
      )
    }

    val modeDirectionHint = if (marketCategory.equals("FUTURES", ignoreCase = true)) {
      "USD-M Futures (${futuresLeverage}x): propose LONG (SL < Entry < TP), SHORT (TP < Entry < SL), or NO_TRADE."
    } else {
      "Spot ONLY: propose BUY (SL < Entry < TP), SELL (existing position only), or NO_TRADE."
    }
    val prompt = "Analyze the multi-timeframe Binance quantitative telemetry below ($modeDirectionHint). Compare every pair across EMA alignment, higherTimeframeBias, MACD histogram, RSI, Bollinger Bands, Quant Score (-100..+100), and volume liquidity.\n$payload"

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

    var action = json.optString("action", "NO_TRADE").uppercase().trim()
    val symbol = json.optString("symbol", candidates.firstOrNull()?.symbol ?: "BTCUSDT").uppercase().trim()
    val confidence = json.optDouble("confidence", 0.0).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
    val entryPrice = json.optDouble("entryPrice", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val stopLoss = json.optDouble("stopLoss", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val takeProfit = json.optDouble("takeProfit", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    var reasoning = json.optString("reasoning", "AI quantitative evaluation complete.")

    if ((action == "BUY" || action == "LONG" || action == "SHORT") && entryPrice > 0.0) {
      val geo = DeterministicRiskValidator.validateDirectionalGeometry(action, entryPrice, stopLoss, takeProfit, 1.2)
      if (!geo.valid && allowNoTrade) {
        action = "NO_TRADE"
        reasoning = "Self-check halted $action (${geo.reason}). $reasoning"
      }
    }

    return AiTradeProposal(
      action = action,
      symbol = symbol,
      confidence = confidence,
      entryPrice = entryPrice,
      stopLoss = stopLoss,
      takeProfit = takeProfit,
      positionFraction = json.optDouble("positionFraction", 0.0).takeIf { it.isFinite() }?.coerceIn(0.0, 0.5) ?: 0.0,
      technicalSummary = json.optString("technicalSummary", "Market telemetry scanned."),
      reasoning = reasoning,
      rejectedPairs = rejected,
      modelUsed = modelUsed,
      latencyMs = latencyMs
    )
  }

  fun streamAnalystQuery(
    question: String,
    contextSummary: String,
    history: List<AgentChatMessage>,
    configuredModel: String
  ): Flow<Pair<String, String>> = flow {
    val primaryName = sanitizeSupportedModel(configuredModel)
    val primary = if (primaryName == DEFAULT_PRIMARY_MODEL) primaryAnalystModel else createAnalystModel(primaryName)
    val chatHistory = history.takeLast(8).map { msg ->
      content(if (msg.isUser) "user" else "model") { text(msg.text) }
    }
    val turnMessage = "Live Portfolio & Binance Spot Telemetry:\n$contextSummary\n\nTrader Question:\n$question\n\nProvide a concise, actionable, disciplined analysis referencing exact prices, EMA/MACD/RSI/Bollinger/ATR values, support/resistance, and strict R:R constraints above."

    if (primaryName != FALLBACK_MODEL) {
      try {
        withTimeout(PRIMARY_TIMEOUT_MS) {
          val chat = primary.startChat(history = chatHistory)
          val acc = StringBuilder()
          chat.sendMessageStream(turnMessage).collect { chunk ->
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
    }

    withTimeout(FALLBACK_TIMEOUT_MS) {
      val chat = fallbackAnalystModel.startChat(history = chatHistory)
      val acc = StringBuilder()
      chat.sendMessageStream(turnMessage).collect { chunk ->
        val delta = chunk.text
        if (!delta.isNullOrEmpty()) {
          acc.append(delta)
          emit(FALLBACK_MODEL to acc.toString())
        }
      }
    }
  }
}
