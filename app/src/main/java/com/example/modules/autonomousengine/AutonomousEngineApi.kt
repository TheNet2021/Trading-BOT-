package com.example.modules.autonomousengine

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

interface AutonomousSpotRetrofitApi {
  @GET("api/v1/autonomous-spot/account")
  suspend fun getAccount(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): AutonomousSpotAccountSummaryDto

  @GET("api/v1/autonomous-spot/state")
  suspend fun getState(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): AutonomousSpotStateDto

  @POST("api/v1/autonomous-spot/config")
  suspend fun updateConfig(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: UpdateAutonomousConfigRequest
  ): AutonomousSpotStateDto

  @POST("api/v1/autonomous-spot/start")
  suspend fun start(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): AutonomousSpotStateDto

  @POST("api/v1/autonomous-spot/stop")
  suspend fun stop(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): AutonomousSpotStateDto

  @POST("api/v1/autonomous-spot/emergency-stop")
  suspend fun emergencyStop(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): AutonomousSpotStateDto

  @POST("api/v1/autonomous-spot/tick")
  suspend fun tick(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): AutonomousSpotStateDto

  @POST("api/v1/autonomous-spot/recover")
  suspend fun recover(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): AutonomousSpotStateDto
}

/**
 * Backend-only API client for the Autonomous AI Trading Engine.
 * Zero Binance API credentials are ever stored, loaded, or transmitted from Android.
 */
class AutonomousEngineBackendClient(
  private val prefsStore: AppPreferencesStore,
  private val currentUserId: String
) {
  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val httpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(35, TimeUnit.SECONDS)
    .writeTimeout(25, TimeUnit.SECONDS)
    .build()

  @Volatile
  private var cachedBaseUrl: String = ""

  @Volatile
  private var cachedApi: AutonomousSpotRetrofitApi? = null

  private suspend fun resolveApiAndTokens(): Pair<AutonomousSpotRetrofitApi, Pair<String, String?>> {
    val rawUrl = prefsStore.backendUrlFlow.first().trim()
    val normUrl = NetworkFactory.normalizeWorkerBaseUrl(rawUrl)
      ?: throw IllegalStateException("Configure your Cloudflare Worker backend URL in Settings. All Binance credentials remain strictly on the backend.")

    val api = if (cachedApi != null && cachedBaseUrl == normUrl) {
      cachedApi!!
    } else {
      val built = Retrofit.Builder()
        .baseUrl(normUrl)
        .client(httpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(AutonomousSpotRetrofitApi::class.java)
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
      throw IllegalStateException("Configure Worker Access Token in Settings to authenticate with the secure backend.")
    }
    throw IllegalStateException("Sign in with Google or configure Worker Access Token in Settings.")
  }

  private fun parseError(t: Throwable): Exception {
    if (t is HttpException) {
      val rawBody = runCatching { t.response()?.errorBody()?.string() }.getOrNull().orEmpty()
      val parsed = runCatching { JSONObject(rawBody).optString("error") }.getOrNull().orEmpty()
      return IllegalStateException(parsed.ifBlank { "Backend HTTP ${t.code()}: ${t.message()}" }, t)
    }
    return IllegalStateException(t.message ?: "Unable to reach Autonomous Spot backend.", t)
  }

  suspend fun fetchAccount(): Result<AutonomousSpotAccountSummaryDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.getAccount(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun fetchState(): Result<AutonomousSpotStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.getState(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun updateConfig(req: UpdateAutonomousConfigRequest): Result<AutonomousSpotStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.updateConfig(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun start(): Result<AutonomousSpotStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.start(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun stop(): Result<AutonomousSpotStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.stop(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun emergencyStop(): Result<AutonomousSpotStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.emergencyStop(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun tick(): Result<AutonomousSpotStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.tick(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun recover(): Result<AutonomousSpotStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.recover(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }
}
