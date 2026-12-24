package com.example.modules.selflearning

import com.example.data.local.AppPreferencesStore
import com.example.data.local.LocalPinSession
import com.example.data.remote.NetworkFactory
import com.example.domain.AutonomousAiAgent
import com.google.firebase.Firebase
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.auth
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import okhttp3.OkHttpClient
import org.json.JSONObject
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

interface SelfLearningRetrofitApi {
  @GET("api/v1/self-learning/state")
  suspend fun getState(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): SlStateDto

  @POST("api/v1/self-learning/report")
  suspend fun refreshReport(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): SlStateDto

  @POST("api/v1/self-learning/versions")
  suspend fun createVersion(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: SlCreateVersionRequest
  ): SlStateDto

  @POST("api/v1/self-learning/evaluate")
  suspend fun evaluate(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: SlEvaluateRequest
  ): SlStateDto

  @POST("api/v1/self-learning/versions/promote")
  suspend fun promote(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: SlVersionActionRequest
  ): SlStateDto

  @POST("api/v1/self-learning/versions/rollback")
  suspend fun rollback(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: SlVersionActionRequest
  ): SlStateDto
}

/**
 * Backend-only Retrofit client for the AI Self-Learning & Strategy Evaluation Engine.
 * Zero Binance credentials or dynamic strategy code ever run on Android.
 */
class SelfLearningBackendClient(
  private val prefsStore: AppPreferencesStore,
  private val currentUserId: String
) {
  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val httpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(40, TimeUnit.SECONDS)
    .writeTimeout(25, TimeUnit.SECONDS)
    .build()

  @Volatile
  private var cachedBaseUrl: String = ""

  @Volatile
  private var cachedApi: SelfLearningRetrofitApi? = null

  private suspend fun resolveApiAndTokens(): Pair<SelfLearningRetrofitApi, Pair<String, String?>> {
    val rawUrl = prefsStore.backendUrlFlow.first().trim()
    val normUrl = NetworkFactory.normalizeWorkerBaseUrl(rawUrl)
      ?: throw IllegalStateException("Configure your Cloudflare Worker backend URL in Settings.")

    val api = if (cachedApi != null && cachedBaseUrl == normUrl) {
      cachedApi!!
    } else {
      val built = Retrofit.Builder()
        .baseUrl(normUrl)
        .client(httpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(SelfLearningRetrofitApi::class.java)
      cachedBaseUrl = normUrl
      cachedApi = built
      built
    }

    val workerToken = prefsStore.workerTokenFlow.first().trim()
    if (workerToken.isNotBlank()) NetworkFactory.setWorkerAccessToken(workerToken)

    val user = if (AutonomousAiAgent.isFirebaseAiAvailable()) {
      runCatching { Firebase.auth.currentUser }.getOrNull()
    } else null
    if (user != null) {
      val idToken = runCatching { user.getIdToken(false).await()?.token }.getOrNull()
      if (!idToken.isNullOrBlank()) {
        val appCheck = runCatching { FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token }.getOrNull()
        return api to ("Bearer $idToken" to appCheck)
      }
    }
    if (workerToken.isNotBlank()) return api to ("Bearer $workerToken" to null)
    if (LocalPinSession.isLocalUser(currentUserId)) {
      throw IllegalStateException("Configure Worker Access Token in Settings to authenticate.")
    }
    throw IllegalStateException("Sign in with Google or configure Worker Access Token in Settings.")
  }

  private fun parseError(t: Throwable): Exception {
    if (t is HttpException) {
      val rawBody = runCatching { t.response()?.errorBody()?.string() }.getOrNull().orEmpty()
      val parsed = runCatching { JSONObject(rawBody).optString("error") }.getOrNull().orEmpty()
      return IllegalStateException(parsed.ifBlank { "Backend HTTP ${t.code()}: ${t.message()}" }, t)
    }
    return IllegalStateException(t.message ?: "Unable to reach Self-Learning backend.", t)
  }

  suspend fun fetchState(): Result<SlStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.getState(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun refreshReport(): Result<SlStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.refreshReport(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun createVersion(req: SlCreateVersionRequest): Result<SlStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.createVersion(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun evaluate(req: SlEvaluateRequest): Result<SlStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.evaluate(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun promote(versionId: String): Result<SlStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.promote(tokens.first, tokens.second, SlVersionActionRequest(versionId))
  }.recoverCatching { throw parseError(it) }

  suspend fun rollback(versionId: String): Result<SlStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.rollback(tokens.first, tokens.second, SlVersionActionRequest(versionId))
  }.recoverCatching { throw parseError(it) }
}
