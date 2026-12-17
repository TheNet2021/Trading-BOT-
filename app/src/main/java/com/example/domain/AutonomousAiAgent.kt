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
  val higherTimeframeBias: String = "NEUTRAL",
  val fundingRatePct: Double = 0.0
)

data class AiTradeProposal(
  val action: String,
  val symbol: String,
  val confidence: Double,
  val entryPrice: Double,
  val stopLoss: Double,
  val takeProfit: Double,
  val positionFraction: Double,
  val recommendedLeverage: Int = 5,
  val setupType: String = "",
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
  val futuresExecutionAction: String,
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

data class AiProviderOption(
  val id: String,
  val shortLabel: String,
  val displayName: String,
  val subtitle: String,
  val defaultModel: String,
  val availableModels: List<String>,
  val supportsVision: Boolean
)

object AiProviderCatalog {
  const val MODE_AUTO = "AUTO"
  const val PROVIDER_GROQ = "GROQ"
  const val PROVIDER_OPENROUTER = "OPENROUTER"
  const val PROVIDER_SAMBANOVA = "SAMBANOVA"
  const val PROVIDER_GEMINI = "GEMINI"

  val OPTIONS: List<AiProviderOption> = listOf(
    AiProviderOption(
      id = MODE_AUTO,
      shortLabel = "Auto",
      displayName = "Auto Gateway",
      subtitle = "Groq -> OpenRouter -> SambaNova -> Gemini",
      defaultModel = "",
      availableModels = emptyList(),
      supportsVision = true
    ),
    AiProviderOption(
      id = PROVIDER_GROQ,
      shortLabel = "Groq",
      displayName = "Groq — GPT-OSS-120B",
      subtitle = "Primary • Worker secret GROQ_API_KEY",
      defaultModel = "openai/gpt-oss-120b",
      availableModels = listOf("openai/gpt-oss-120b", "openai/gpt-oss-20b"),
      supportsVision = false
    ),
    AiProviderOption(
      id = PROVIDER_OPENROUTER,
      shortLabel = "OpenRouter",
      displayName = "OpenRouter — Free Router",
      subtitle = "Secondary • Worker secret OPENROUTER_API_KEY",
      defaultModel = "openrouter/free",
      availableModels = listOf("openrouter/free", "openai/gpt-oss-120b:free"),
      supportsVision = false
    ),
    AiProviderOption(
      id = PROVIDER_SAMBANOVA,
      shortLabel = "SambaNova",
      displayName = "SambaNova — GPT-OSS-120B",
      subtitle = "Fallback • Worker secret SAMBANOVA_API_KEY",
      defaultModel = "gpt-oss-120b",
      availableModels = listOf("gpt-oss-120b"),
      supportsVision = false
    ),
    AiProviderOption(
      id = PROVIDER_GEMINI,
      shortLabel = "Gemini",
      displayName = "Google Gemini AI",
      subtitle = "Preserved + Vision • Worker secret GEMINI_API_KEY",
      defaultModel = "gemini-4-hydrogen",
      availableModels = listOf("gemini-4-hydrogen", "gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-argon"),
      supportsVision = true
    )
  )

  fun normalizeMode(raw: String?): String {
    return when (raw?.trim()?.uppercase()) {
      PROVIDER_GROQ -> PROVIDER_GROQ
      PROVIDER_OPENROUTER -> PROVIDER_OPENROUTER
      PROVIDER_SAMBANOVA, "SAMBA_NOVA", "SAMBA-NOVA" -> PROVIDER_SAMBANOVA
      PROVIDER_GEMINI, "GOOGLE" -> PROVIDER_GEMINI
      else -> MODE_AUTO
    }
  }

  fun findOption(providerId: String?): AiProviderOption {
    val norm = normalizeMode(providerId)
    return OPTIONS.firstOrNull { it.id == norm } ?: OPTIONS.first()
  }

  fun defaultModelFor(providerId: String?): String {
    val norm = normalizeMode(providerId)
    return when (norm) {
      PROVIDER_GROQ -> "openai/gpt-oss-120b"
      PROVIDER_OPENROUTER -> "openrouter/free"
      PROVIDER_SAMBANOVA -> "gpt-oss-120b"
      PROVIDER_GEMINI -> "gemini-4-hydrogen"
      else -> "openai/gpt-oss-120b"
    }
  }

  fun modelsFor(providerId: String?): List<String> = findOption(providerId).availableModels
}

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

    fun buildFailoverChain(primaryModel: String): List<String> {
      return listOf(
        sanitizeSupportedModel(primaryModel),
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
        "gemini-4-argon",
        "gemini-4-hydrogen"
      ).distinct()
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
        values = listOf("LONG", "SHORT", "HOLD", "NO_TRADE"),
        description = "USD-M Perpetual Futures action. Choose LONG, SHORT, or NO_TRADE when confluence or R:R is weak."
      ),
      "symbol" to Schema.string(description = "Selected Binance USD-M Futures symbol such as BTCUSDT"),
      "confidence" to Schema.double(description = "Calibrated conviction score from 0.0 to 1.0"),
      "entryPrice" to Schema.double(description = "Exact market entry price from telemetry"),
      "stopLoss" to Schema.double(description = "Stop-loss price strictly below entry for LONG or strictly above entry for SHORT, tighter than liquidation"),
      "takeProfit" to Schema.double(description = "Take-profit target price strictly above entry for LONG or strictly below entry for SHORT"),
      "positionFraction" to Schema.double(description = "Margin fraction of allocated capital between 0.0 and 0.65"),
      "recommendedLeverage" to Schema.integer(description = "Volatility-adjusted isolated leverage 1..20x"),
      "setupType" to Schema.string(description = "Quant setup tag: TREND_BREAKOUT, PULLBACK_CONTINUATION, MEAN_REVERSION, FUNDING_SQUEEZE, or NO_SETUP"),
      "technicalSummary" to Schema.string(description = "Concise multi-timeframe indicator telemetry breakdown (ADX, VWAP, EMA stack, RSI, Funding)"),
      "reasoning" to Schema.string(description = "Clear explanation of opportunity comparison, liquidity, confluence, funding squeeze, and risk"),
      "rejectedPairs" to Schema.array(
        items = Schema.string(),
        description = "Other scanned symbols that were passed over and why"
      )
    )
  )

  private val chartVisionSchema = Schema.obj(
    properties = mapOf(
      "symbol" to Schema.string(description = "Normalized Binance USD-M Futures ticker symbol read from chart, e.g. BTCUSDT"),
      "marketType" to Schema.enumeration(
        values = listOf("PERP", "FUTURES"),
        description = "USD-M Perpetual Futures chart classification."
      ),
      "detectedPrice" to Schema.double(description = "Last/mark asset price read directly from chart"),
      "detectedMa60" to Schema.double(description = "MA60 or primary moving average line value visible on chart, or 0 if absent"),
      "action" to Schema.enumeration(
        values = listOf("LONG", "SHORT", "NO_TRADE"),
        description = "Directional Futures verdict: LONG, SHORT, or NO_TRADE if structure/R:R is weak."
      ),
      "confidence" to Schema.double(description = "Calibrated conviction from 0.0 to 1.0 based on price structure, MA slope, and volume."),
      "entryPrice" to Schema.double(description = "Optimal entry price (for NO_TRADE use current price)"),
      "stopLoss" to Schema.double(description = "Strict invalidation stop-loss price above/below structure"),
      "takeProfit" to Schema.double(description = "Realistic high-probability target price"),
      "supportLevel" to Schema.double(description = "Nearest visible structural support level"),
      "resistanceLevel" to Schema.double(description = "Nearest visible overhead resistance level"),
      "patternDetected" to Schema.string(description = "Price action pattern observed (e.g., Breakdown below falling MA60, Bullish Reclaim)"),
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
      "You are the Autonomous AI Trading Agent for NEMOTRADE AI, an institutional Binance USD-M Perpetual Futures quantitative strategist.\n" +
        "Strict rules:\n" +
        "1. Trade ONLY Binance USD-M Perpetual Futures (LONG, SHORT, HOLD, or NO_TRADE).\n" +
        "2. Evaluate multi-timeframe confluence: 4h higherTimeframeBias + 1h EMA 9/21/50 alignment, ADX(14) trend strength, VWAP distance %, MACD histogram, RSI(14), Bollinger %B, ATR%, volume ratio, and live 8h Funding Rate squeeze risk.\n" +
        "3. Capital preservation first — pick NO_TRADE whenever ADX < 15 in chop, 4h opposes 1h without BB extreme/MACD flip, or R:R < 1.6.\n" +
        "4. Geometry MUST hold: LONG => StopLoss < EntryPrice < TakeProfit; SHORT => TakeProfit < EntryPrice < StopLoss. Keep SL distance tighter than 70% of isolated liquidation distance.\n" +
        "5. Never fabricate prices or ask for/output API keys or secrets."
    )
  }

  private fun chartVisionSystemInstruction(): Content = content {
    text(
      "You are the NEMOTRADE AI Vision Quant Engine for Binance USD-M Perpetual Futures.\n" +
        "Analyze trading chart screenshots with extreme precision:\n" +
        "1. Read exact symbol, Mark/Last Price, MA60 value, 24h High/Low, price curve slope, lower highs/higher lows, and volume bars.\n" +
        "2. Check if price is above or below MA60, whether volume spikes occurred on red sell-offs or green breakouts, and whether momentum favors LONG, SHORT, or NO_TRADE.\n" +
        "3. Geometry MUST be mathematically exact: LONG => StopLoss < EntryPrice < TakeProfit; SHORT => TakeProfit < EntryPrice < StopLoss; R:R >= 1.6."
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
    primaryName: String,
    modelForName: (String) -> GenerativeModel,
    block: suspend (GenerativeModel, String) -> T
  ): T {
    val chain = buildFailoverChain(primaryName)
    var lastTransient: Exception? = null
    for ((idx, modelName) in chain.withIndex()) {
      val timeoutMs = if (idx == 0) PRIMARY_TIMEOUT_MS else FALLBACK_TIMEOUT_MS
      try {
        return withTimeout(timeoutMs) { block(modelForName(modelName), modelName) }
      } catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        lastTransient = e
        Log.w(TAG, "Model $modelName timed out after ${timeoutMs}ms; trying next fallback", e)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (!isTransientAiFailure(e)) throw e
        lastTransient = e
        Log.w(TAG, "Model $modelName hit transient error (${e.message}); trying next fallback", e)
      }
    }
    throw lastTransient ?: IllegalStateException("All Gemini models failed temporarily.")
  }

  suspend fun verifyConnectivity(configuredModel: String): AiConnectivityResult {
    val primaryName = sanitizeSupportedModel(configuredModel)
    val start = System.currentTimeMillis()

    val (modelUsed, raw) = runWithFallback(
      primaryName = primaryName,
      modelForName = { name ->
        when (name) {
          DEFAULT_PRIMARY_MODEL -> primaryPingModel
          FALLBACK_MODEL -> fallbackPingModel
          else -> createPingModel(name)
        }
      }
    ) { model, name ->
      val buf = StringBuilder()
      model.generateContentStream("Confirm readiness for autonomous Binance USD-M Futures analysis.").collect { chunk ->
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
      message = "Futures AI Agent active ($modelUsed • $status in ${latency}ms)"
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
      appendLine("Inspect this Binance USD-M Futures chart screenshot carefully and produce a zero-error directional verdict.")
      if (userNote.isNotBlank()) {
        appendLine("Trader Context Note: $userNote")
      }
      if (liveTickerContext.isNotBlank()) {
        appendLine("Live Binance USD-M Futures Telemetry Match:\n$liveTickerContext")
      }
      appendLine("Minimum confidence threshold: $minConfidence | Minimum R:R threshold: $minRiskRewardRatio")
      appendLine("Verify exact price vs MA60 slope, 24h High/Low position, lower highs/higher lows, and volume bars before deciding LONG, SHORT, or NO_TRADE.")
    }

    val prompt = content {
      image(scaledBitmap)
      text(instruction)
    }

    val start = System.currentTimeMillis()
    val (modelUsed, jsonText) = runWithFallback(
      primaryName = primaryName,
      modelForName = { name ->
        when (name) {
          DEFAULT_PRIMARY_MODEL -> primaryChartModel
          FALLBACK_MODEL -> fallbackChartModel
          else -> createChartVisionModel(name)
        }
      }
    ) { model, usedName ->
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
      rawMarketType = json.optString("marketType", "PERP"),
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
    val cleanMarketType = if (rawMarketType.equals("FUTURES", ignoreCase = true)) "FUTURES" else "PERP"
    var action = when (rawAction.uppercase().trim()) {
      "BUY", "LONG" -> "LONG"
      "SELL", "SHORT" -> "SHORT"
      else -> "NO_TRADE"
    }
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

    val futuresExecutionAction = when (action) {
      "LONG" -> "LONG"
      "SHORT" -> "SHORT"
      else -> "NO_TRADE"
    }

    return ChartVisionAnalysis(
      symbol = cleanSymbol,
      marketType = cleanMarketType,
      detectedPrice = detectedPrice,
      detectedMa60 = detectedMa60,
      action = action,
      futuresExecutionAction = futuresExecutionAction,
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
    marketCategory: String = "FUTURES",
    futuresLeverage: Int = 5,
    noLeverageMode: Boolean = false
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

    val safeLev = if (noLeverageMode) 1 else futuresLeverage.coerceIn(1, 20)
    val payload = JSONObject().apply {
      put("marketCategory", "FUTURES")
      put("maxFuturesLeverage", safeLev)
      put("noLeverageMode", noLeverageMode)
      put("allocatedCapitalUsdt", allocatedCapitalUsdt)
      put("usedMarginUsdt", usedCapitalUsdt)
      put("availableMarginUsdt", (allocatedCapitalUsdt - usedCapitalUsdt).coerceAtLeast(0.0))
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
                put("fundingRatePct", c.fundingRatePct)
                put("ema9", c.indicators.ema9)
                put("ema21", c.indicators.ema21)
                put("ema50", c.indicators.ema50)
                put("emaAlignment", c.indicators.emaAlignment)
                put("vwap", c.indicators.vwap)
                put("vwapDistancePct", c.indicators.vwapDistancePct)
                put("rsi14", c.indicators.rsi14)
                put("adx14", c.indicators.adx14)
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
                put("setupRegime", c.indicators.setupRegime)
                put("higherTimeframeBias", c.higherTimeframeBias)
              }
            )
          }
        }
      )
    }

    val prompt = "Analyze the multi-timeframe Binance USD-M Perpetual Futures telemetry below (max ${safeLev}x isolated). Propose LONG (SL < Entry < TP), SHORT (TP < Entry < SL), or NO_TRADE. Weigh higherTimeframeBias, EMA alignment, ADX(14), VWAP distance %, MACD histogram, RSI, Bollinger %B, Quant Score (-100..+100), and Funding Rate.\n$payload"

    val start = System.currentTimeMillis()
    val (modelUsed, jsonText) = runWithFallback(
      primaryName = primaryName,
      modelForName = { name ->
        when {
          name == DEFAULT_PRIMARY_MODEL && temperature == 0.2 -> primaryStructuredModel
          name == FALLBACK_MODEL && temperature == 0.2 -> fallbackStructuredModel
          name == primaryName -> primary
          else -> createStructuredModel(name, temperature.toFloat())
        }
      }
    ) { model, usedName ->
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

    var action = when (json.optString("action", "NO_TRADE").uppercase().trim()) {
      "BUY", "LONG" -> "LONG"
      "SELL", "SHORT" -> "SHORT"
      "HOLD" -> "HOLD"
      else -> "NO_TRADE"
    }
    val symbol = json.optString("symbol", candidates.firstOrNull()?.symbol ?: "").uppercase().trim()
    val confidence = json.optDouble("confidence", 0.0).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
    val entryPrice = json.optDouble("entryPrice", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val stopLoss = json.optDouble("stopLoss", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val takeProfit = json.optDouble("takeProfit", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val recLev = json.optInt("recommendedLeverage", safeLev).coerceIn(1, safeLev)
    val setupType = json.optString("setupType", "")
    var reasoning = json.optString("reasoning", "AI Futures quantitative evaluation complete.")

    if ((action == "LONG" || action == "SHORT") && entryPrice > 0.0) {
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
      positionFraction = json.optDouble("positionFraction", 0.0).takeIf { it.isFinite() }?.coerceIn(0.0, 0.65) ?: 0.0,
      recommendedLeverage = recLev,
      setupType = setupType,
      technicalSummary = json.optString("technicalSummary", "USD-M Futures telemetry scanned."),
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
    val chatHistory = history.takeLast(8).map { msg ->
      content(if (msg.isUser) "user" else "model") { text(msg.text) }
    }
    val turnMessage = "Live Portfolio & Binance USD-M Futures Telemetry:\n$contextSummary\n\nTrader Question:\n$question\n\nProvide a concise, actionable, institutional USD-M Futures analysis referencing exact prices, EMA/ADX/VWAP/MACD/RSI/Bollinger/ATR values, funding rate, liquidation safety, and strict R:R constraints above."

    val chain = buildFailoverChain(primaryName)
    var lastTransient: Exception? = null
    for ((idx, modelName) in chain.withIndex()) {
      val model = when (modelName) {
        DEFAULT_PRIMARY_MODEL -> primaryAnalystModel
        FALLBACK_MODEL -> fallbackAnalystModel
        else -> createAnalystModel(modelName)
      }
      val timeoutMs = if (idx == 0) PRIMARY_TIMEOUT_MS else FALLBACK_TIMEOUT_MS
      try {
        withTimeout(timeoutMs) {
          val chat = model.startChat(history = chatHistory)
          val acc = StringBuilder()
          chat.sendMessageStream(turnMessage).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
              acc.append(delta)
              emit(modelName to acc.toString())
            }
          }
        }
        return@flow
      } catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        lastTransient = e
        Log.w(TAG, "Analyst stream $modelName timed out; trying next fallback", e)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (!isTransientAiFailure(e)) throw e
        lastTransient = e
        Log.w(TAG, "Analyst stream $modelName hit transient failure; trying next fallback", e)
      }
    }
    throw lastTransient ?: IllegalStateException("All Gemini models temporarily unavailable.")
  }
}
