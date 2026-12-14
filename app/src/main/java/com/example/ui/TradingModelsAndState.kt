package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.domain.AutonomousAiAgent
import com.example.domain.ChartVisionAnalysis
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import retrofit2.HttpException

sealed interface UiState<out T> {
  data object Loading : UiState<Nothing>
  data class Success<T>(val data: T) : UiState<T>
  data class Error(val message: String) : UiState<Nothing>
}

sealed interface AiStreamState {
  data object Idle : AiStreamState
  data object Loading : AiStreamState
  data class Streaming(val modelUsed: String, val text: String) : AiStreamState
  data class Success(val modelUsed: String, val text: String) : AiStreamState
  data class Error(val message: String) : AiStreamState
}

sealed interface ChartVisionUiState {
  data object Idle : ChartVisionUiState
  data object Analyzing : ChartVisionUiState
  data class Success(val analysis: ChartVisionAnalysis) : ChartVisionUiState
  data class Error(val message: String) : ChartVisionUiState
}

data class CorrelationMatrixState(
  val isLoading: Boolean = false,
  val symbols: List<String> = emptyList(),
  val matrix: Map<Pair<String, String>, Double> = emptyMap(),
  val error: String? = null
)

fun <T> Flow<T>.toUiState(scope: CoroutineScope, tag: String): StateFlow<UiState<T>> {
  return this
    .map<T, UiState<T>> { UiState.Success(it) }
    .catch { error ->
      val firestoreError = generateSequence(error) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()
      if (firestoreError == null && error is CancellationException) throw error
      val rootError = firestoreError ?: error
      Log.w("TradingVM", "Error observing $tag", rootError)
      emit(UiState.Error(rootError.message ?: "Failed to load $tag"))
    }
    .stateIn(
      scope = scope,
      started = SharingStarted.WhileSubscribed(5000L),
      initialValue = UiState.Loading
    )
}

fun formatNetworkThrowable(t: Throwable): String {
  if (t is java.net.SocketTimeoutException || t is kotlinx.coroutines.TimeoutCancellationException) {
    val detail = t.message?.takeIf { it.isNotBlank() && !it.equals("timeout", ignoreCase = true) }
      ?: "deadline exceeded"
    return "Request timed out ($detail). Check connection or retry Scan."
  }
  if (t is java.net.UnknownHostException || t is java.net.ConnectException) {
    return "Network unreachable (${t.javaClass.simpleName}): check internet connection."
  }
  if (t is HttpException) {
    val code = t.code()
    var component = ""
    var binanceCode = ""
    var recommendedAction = ""
    val errText = try {
      val raw = t.response()?.errorBody()?.source()?.let { src ->
        val peek = src.peek()
        peek.readUtf8()
      }.orEmpty().trim()
      if (raw.startsWith("{")) {
        val extracted = mutableMapOf<String, String>()
        com.squareup.moshi.JsonReader.of(okio.Buffer().writeUtf8(raw)).use { reader ->
          reader.beginObject()
          while (reader.hasNext()) {
            val name = reader.nextName()
            when (reader.peek()) {
              com.squareup.moshi.JsonReader.Token.STRING -> {
                extracted[name] = reader.nextString().trim()
              }
              com.squareup.moshi.JsonReader.Token.NUMBER -> {
                extracted[name] = reader.nextString().trim()
              }
              else -> reader.skipValue()
            }
          }
          reader.endObject()
        }
        component = extracted["component"].orEmpty()
        binanceCode = extracted["binanceCode"].orEmpty()
        recommendedAction = extracted["recommendedAction"].orEmpty()
        listOfNotNull(extracted["error"], extracted["detail"], extracted["message"])
          .filter { it.isNotBlank() }
          .distinct()
          .joinToString(" — ")
          .ifBlank { raw }
      } else raw
    } catch (_: Exception) {
      ""
    }
    if (code == 504 || component.contains("TIMEOUT", ignoreCase = true)) {
      val timeoutDetail = errText.ifBlank { "Worker or Gemini AI scan exceeded deadline" }
      val actionNote = recommendedAction.takeIf { it.isNotBlank() && !timeoutDetail.contains(it, ignoreCase = true) }
        ?.let { " — $it" }
        .orEmpty()
      return "HTTP 504 Timeout: $timeoutDetail$actionNote"
    }
    if (component == "GEMINI_AI_UNAVAILABLE" ||
      code == 503 && errText.contains("Gemini", ignoreCase = true) ||
      errText.contains("Gemini API HTTP 503", ignoreCase = true) ||
      errText.contains("experiencing high demand", ignoreCase = true)
    ) {
      return "Gemini AI temporarily overloaded (HTTP 503 high demand). Retrying across backup models failed — please retry in a few seconds or switch preferred model in AI Agent Config."
    }
    if (component == "GEMINI_AI_RATE_LIMITED" ||
      (code == 429 && errText.contains("Gemini", ignoreCase = true))
    ) {
      return "Gemini AI rate limit reached (HTTP 429). Wait a few seconds before retrying."
    }
    if (code == 451 || errText.contains("451") || errText.contains("restricted location", ignoreCase = true)) {
      return "Binance HTTP 451: Your Cloudflare Worker edge PoP is in a geo-restricted location. Reconnect your Binance key in Binance Connection to enable direct device bypass."
    }
    if (errText.contains("Edge WAF", ignoreCase = true) || errText.contains("Binance Futures API error (403)", ignoreCase = true)) {
      return "Cloudflare Edge WAF (HTTP 403) blocked Binance. Open Binance Connection and reconnect your API key once to use direct device sync."
    }
    if (code == 401 && errText.isBlank()) {
      return "HTTP 401: Unauthorized — check Worker Access Token in Settings matches Cloudflare WORKER_ACCESS_TOKEN secret."
    }
    val metaSuffix = buildString {
      if (component.isNotBlank() || binanceCode.isNotBlank()) {
        append(" [")
        append(listOfNotNull(component.takeIf { it.isNotBlank() }, binanceCode.takeIf { it.isNotBlank() }?.let { "code=$it" }).joinToString(" / "))
        append("]")
      }
      if (recommendedAction.isNotBlank() && !errText.contains(recommendedAction, ignoreCase = true)) {
        append(" — $recommendedAction")
      }
    }
    return if (errText.isNotBlank()) "HTTP $code: $errText$metaSuffix" else "HTTP $code error from server$metaSuffix"
  }
  val msg = t.localizedMessage ?: t.message ?: "Unexpected error"
  if (msg.equals("timeout", ignoreCase = true)) {
    return "Request timed out waiting for server response. Retry Scan."
  }
  if (msg.contains("451")) {
    return "Binance HTTP 451: Geo-restricted edge region. Use Futures Testnet or inspect Binance Diagnostics in Settings."
  }
  return msg
}

fun decodeScaledBitmapFromUri(context: Context, uri: Uri, maxDim: Int): Bitmap? {
  val resolver = context.contentResolver
  val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  resolver.openInputStream(uri)?.use { stream ->
    BitmapFactory.decodeStream(stream, null, bounds)
  }
  if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

  var sampleSize = 1
  while (bounds.outWidth / sampleSize > maxDim * 2 || bounds.outHeight / sampleSize > maxDim * 2) {
    sampleSize *= 2
  }
  val decodeOpts = BitmapFactory.Options().apply {
    inSampleSize = sampleSize
    inPreferredConfig = Bitmap.Config.ARGB_8888
  }
  val raw = resolver.openInputStream(uri)?.use { stream ->
    BitmapFactory.decodeStream(stream, null, decodeOpts)
  } ?: return null
  return AutonomousAiAgent.downscaleForVision(raw)
}
