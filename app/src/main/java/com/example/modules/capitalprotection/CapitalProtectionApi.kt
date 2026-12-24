package com.example.modules.capitalprotection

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

interface CapitalProtectionRetrofitApi {
  @GET("api/v1/capital-protection/state")
  suspend fun getState(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): CpStateDto

  @POST("api/v1/capital-protection/config")
  suspend fun updateConfig(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: CpUpdateConfigRequest
  ): CpStateDto

  @POST("api/v1/capital-protection/evaluate")
  suspend fun evaluate(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: CpProposalRequest
  ): CpProposalResponse

  @POST("api/v1/capital-protection/execute")
  suspend fun execute(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: CpProposalRequest
  ): CpProposalResponse

  @POST("api/v1/capital-protection/reconcile")
  suspend fun reconcile(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): CpReconcileResponse

  @POST("api/v1/capital-protection/alerts/ack")
  suspend fun ackAlerts(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: Map<String, List<String>> = emptyMap()
  ): CpStateDto
}

/**
 * Backend-only Retrofit client for the Capital Protection & Risk Management Engine.
 * Zero Binance credentials are stored, loaded, or transmitted from Android.
 */
class CapitalProtectionBackendClient(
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
  private var cachedApi: CapitalProtectionRetrofitApi? = null

  private suspend fun resolveApiAndTokens(): Pair<CapitalProtectionRetrofitApi, Pair<String, String?>> {
    val rawUrl = prefsStore.backendUrlFlow.first().trim()
    val normUrl = NetworkFactory.normalizeWorkerBaseUrl(rawUrl)
      ?: throw IllegalStateException("Configure your Cloudflare Worker backend URL in Settings. All Binance keys remain strictly on the backend.")

    val api = if (cachedApi != null && cachedBaseUrl == normUrl) {
      cachedApi!!
    } else {
      val built = Retrofit.Builder()
        .baseUrl(normUrl)
        .client(httpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(CapitalProtectionRetrofitApi::class.java)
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
    return IllegalStateException(t.message ?: "Unable to reach Capital Protection backend.", t)
  }

  suspend fun fetchState(): Result<CpStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.getState(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun updateConfig(req: CpUpdateConfigRequest): Result<CpStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.updateConfig(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun evaluate(req: CpProposalRequest): Result<CpProposalResponse> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.evaluate(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun execute(req: CpProposalRequest): Result<CpProposalResponse> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.execute(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun reconcile(): Result<CpReconcileResponse> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.reconcile(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun ackAlerts(): Result<CpStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.ackAlerts(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }
}
