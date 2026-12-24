package com.example.modules.microgrowth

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

interface MicroGrowthRetrofitApi {
  @GET("api/v1/micro-growth/account")
  suspend fun getAccount(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): MicroGrowthAccountSummaryDto

  @GET("api/v1/micro-growth/state")
  suspend fun getState(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): MicroGrowthStateDto

  @POST("api/v1/micro-growth/config")
  suspend fun updateConfig(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: UpdateMicroGrowthConfigRequest
  ): MicroGrowthStateDto

  @POST("api/v1/micro-growth/open")
  suspend fun open(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: OpenMicroGrowthRequest
  ): MicroGrowthOpenResponseDto

  @POST("api/v1/micro-growth/close")
  suspend fun close(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: CloseMicroGrowthRequest
  ): MicroGrowthCloseResponseDto

  @POST("api/v1/micro-growth/sync")
  suspend fun sync(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): MicroGrowthStateDto

  @POST("api/v1/micro-growth/notifications/ack")
  suspend fun ackNotifications(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: AckMicroGrowthNotificationsRequest
  ): MicroGrowthStateDto
}

class MicroGrowthBackendClient(
  private val prefsStore: AppPreferencesStore,
  private val currentUserId: String
) {
  private val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
  private val httpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .writeTimeout(25, TimeUnit.SECONDS)
    .build()

  @Volatile
  private var cachedBaseUrl: String = ""

  @Volatile
  private var cachedApi: MicroGrowthRetrofitApi? = null

  private suspend fun resolveApiAndTokens(): Pair<MicroGrowthRetrofitApi, Pair<String, String?>> {
    val rawUrl = prefsStore.backendUrlFlow.first().trim()
    val normUrl = NetworkFactory.normalizeWorkerBaseUrl(rawUrl)
      ?: throw IllegalStateException("Configure your Cloudflare Worker URL in Settings or save Binance Mainnet keys for direct Spot execution.")

    val api = if (cachedApi != null && cachedBaseUrl == normUrl) {
      cachedApi!!
    } else {
      val built = Retrofit.Builder()
        .baseUrl(normUrl)
        .client(httpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(MicroGrowthRetrofitApi::class.java)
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
      throw IllegalStateException("Set Worker Access Token in Settings or use encrypted Device Keystore.")
    }
    throw IllegalStateException("Sign in with Google or configure Worker Access Token in Settings.")
  }

  private fun parseError(t: Throwable): Exception {
    if (t is HttpException) {
      val rawBody = runCatching { t.response()?.errorBody()?.string() }.getOrNull().orEmpty()
      val parsed = runCatching { JSONObject(rawBody).optString("error") }.getOrNull().orEmpty()
      return IllegalStateException(parsed.ifBlank { "Backend HTTP ${t.code()}: ${t.message()}" }, t)
    }
    return IllegalStateException(t.message ?: "Unable to reach Micro Growth backend.", t)
  }

  suspend fun fetchAccount(): Result<MicroGrowthAccountSummaryDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.getAccount(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun fetchState(): Result<MicroGrowthStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.getState(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun updateConfig(req: UpdateMicroGrowthConfigRequest): Result<MicroGrowthStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.updateConfig(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun open(req: OpenMicroGrowthRequest): Result<MicroGrowthOpenResponseDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.open(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun close(reason: String): Result<MicroGrowthCloseResponseDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.close(tokens.first, tokens.second, CloseMicroGrowthRequest(reason))
  }.recoverCatching { throw parseError(it) }

  suspend fun sync(): Result<MicroGrowthStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.sync(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun ackNotifications(ids: List<String>): Result<MicroGrowthStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.ackNotifications(tokens.first, tokens.second, AckMicroGrowthNotificationsRequest(ids))
  }.recoverCatching { throw parseError(it) }
}
