package com.example.modules.common

import com.example.data.local.AppPreferencesStore
import com.example.data.local.LocalPinSession
import com.example.data.remote.NetworkFactory
import com.example.domain.AutonomousAiAgent
import com.google.firebase.Firebase
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.auth
import com.squareup.moshi.JsonClass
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

@JsonClass(generateAdapter = true)
data class ModulesAccountSummaryDto(
  val connected: Boolean = false,
  val environment: String = "NONE",
  val isMainnet: Boolean = false,
  val futuresEnabled: Boolean = false,
  val spotEnabled: Boolean = false,
  val withdrawalsDisabled: Boolean = true,
  val availableUsdt: Double = 0.0,
  val walletBalanceUsdt: Double = 0.0,
  val equityUsdt: Double = 0.0,
  val allocatedMarginUsdt: Double = 0.0,
  val lockedMarginUsdt: Double = 0.0,
  val unrealizedProfitUsdt: Double = 0.0,
  val spotUsdtAvailable: Double = 0.0,
  val openPositionsCount: Int = 0,
  val blockerReason: String? = null,
  val syncedAtMs: Long = 0L,
  val viaDirectBypass: Boolean = false
)

@JsonClass(generateAdapter = true)
data class ModuleRiskConfigDto(
  val maxTradeAmountUsdt: Double = 100.0,
  val maxDailyLossUsdt: Double = 100.0,
  val leverage: Int = 5,
  val marginType: String = "ISOLATED",
  val maxOpenPositions: Int = 1,
  val cooldownSeconds: Int = 20,
  val updatedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class ModulePositionDto(
  val id: String = "",
  val module: String = "QUICK",
  val symbol: String = "",
  val side: String = "LONG",
  val leverage: Int = 1,
  val marginType: String = "ISOLATED",
  val orderStatus: String = "OPEN",
  val openOrderId: String = "",
  val clientOrderId: String = "",
  val entryPrice: Double = 0.0,
  val lastMarkPrice: Double = 0.0,
  val quantity: Double = 0.0,
  val notionalUsdt: Double = 0.0,
  val initialMarginUsdt: Double = 0.0,
  val entryFeeUsdt: Double = 0.0,
  val lastUnrealizedPnlUsdt: Double = 0.0,
  val stopLoss: Double = 0.0,
  val takeProfit: Double = 0.0,
  val stopLossOrderId: String? = null,
  val takeProfitOrderId: String? = null,
  val stopLossVerified: Boolean = false,
  val takeProfitVerified: Boolean = false,
  val durationMinutes: Int? = null,
  val openedAtMs: Long = 0L,
  val expiresAtMs: Long? = null,
  val entryReason: String = "",
  val aiConfidence: Int = 0,
  val environment: String = "",
  val lastSyncedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class ModuleClosedTradeDto(
  val id: String = "",
  val module: String = "QUICK",
  val symbol: String = "",
  val side: String = "LONG",
  val result: String = "BREAK_EVEN",
  val leverage: Int = 1,
  val entryPrice: Double = 0.0,
  val exitPrice: Double = 0.0,
  val investedAmountUsdt: Double = 0.0,
  val notionalUsdt: Double = 0.0,
  val quantity: Double = 0.0,
  val grossPnlUsdt: Double = 0.0,
  val tradingFeesUsdt: Double = 0.0,
  val feeSource: String = "BINANCE_EXACT",
  val netRealizedPnlUsdt: Double = 0.0,
  val pnlPct: Double = 0.0,
  val durationMs: Long = 0L,
  val openedAtMs: Long = 0L,
  val closedAtMs: Long = 0L,
  val aiEntryReason: String = "",
  val exitReason: String = "",
  val openOrderId: String = "",
  val closeOrderId: String = "",
  val environment: String = ""
)

@JsonClass(generateAdapter = true)
data class ModuleNotificationDto(
  val id: String = "",
  val module: String = "QUICK",
  val eventType: String = "ORDER_OPENED",
  val symbol: String = "",
  val direction: String = "LONG",
  val entryPrice: Double = 0.0,
  val tradeAmountUsdt: Double = 0.0,
  val orderStatus: String = "",
  val title: String = "",
  val body: String = "",
  val environment: String = "",
  val createdAtMs: Long = 0L,
  val acknowledged: Boolean = false
)

@JsonClass(generateAdapter = true)
data class ModuleAuditEntryDto(
  val id: String = "",
  val module: String = "QUICK",
  val action: String = "",
  val symbol: String = "",
  val side: String = "NONE",
  val status: String = "",
  val orderId: String? = null,
  val clientOrderId: String? = null,
  val detail: String = "",
  val timestampMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class ModuleRealizedStatsDto(
  val totalTrades: Int = 0,
  val winningTrades: Int = 0,
  val losingTrades: Int = 0,
  val breakEvenTrades: Int = 0,
  val winRatePct: Double = 0.0,
  val totalRealizedProfitUsdt: Double = 0.0,
  val totalRealizedLossUsdt: Double = 0.0,
  val totalFeesUsdt: Double = 0.0,
  val netProfitAfterFeesUsdt: Double = 0.0,
  val todayRealizedPnlUsdt: Double = 0.0
)

@JsonClass(generateAdapter = true)
data class ModuleStateDto(
  val module: String = "QUICK",
  val riskConfig: ModuleRiskConfigDto = ModuleRiskConfigDto(),
  val activePositions: List<ModulePositionDto> = emptyList(),
  val closedTrades: List<ModuleClosedTradeDto> = emptyList(),
  val notifications: List<ModuleNotificationDto> = emptyList(),
  val auditLog: List<ModuleAuditEntryDto> = emptyList(),
  val stats: ModuleRealizedStatsDto = ModuleRealizedStatsDto(),
  val lastSyncAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class ModulesStateResponseDto(
  val quick: ModuleStateDto = ModuleStateDto(module = "QUICK"),
  val signal: ModuleStateDto = ModuleStateDto(module = "SIGNAL"),
  val syncedAtMs: Long = 0L
)

@JsonClass(generateAdapter = true)
data class OpenQuickModuleRequest(
  val symbol: String,
  val direction: String,
  val amountUsdt: Double,
  val durationMinutes: Int,
  val leverage: Int,
  val entryReason: String,
  val aiConfidence: Int,
  val clientOrderId: String
)

@JsonClass(generateAdapter = true)
data class CloseModulePositionRequest(
  val positionId: String? = null,
  val reason: String = "Manual Close"
)

@JsonClass(generateAdapter = true)
data class OpenSignalModuleRequest(
  val symbol: String,
  val side: String,
  val amountUsdt: Double,
  val leverage: Int,
  val stopLoss: Double,
  val takeProfit: Double,
  val entryReason: String,
  val aiConfidence: Int,
  val clientOrderId: String
)

@JsonClass(generateAdapter = true)
data class UpdateModuleConfigRequest(
  val maxTradeAmountUsdt: Double,
  val maxDailyLossUsdt: Double,
  val leverage: Int,
  val marginType: String = "ISOLATED",
  val maxOpenPositions: Int = 1,
  val cooldownSeconds: Int = 20
)

@JsonClass(generateAdapter = true)
data class AckModuleNotificationsRequest(
  val module: String,
  val ids: List<String>
)

@JsonClass(generateAdapter = true)
data class ModuleOpenResponseDto(
  val position: ModulePositionDto = ModulePositionDto(),
  val state: ModuleStateDto = ModuleStateDto()
)

@JsonClass(generateAdapter = true)
data class ModuleCloseResponseDto(
  val closedTrade: ModuleClosedTradeDto = ModuleClosedTradeDto(),
  val state: ModuleStateDto = ModuleStateDto()
)

interface RealModulesRetrofitApi {
  @GET("api/v1/modules/account")
  suspend fun getAccount(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): ModulesAccountSummaryDto

  @GET("api/v1/modules/state")
  suspend fun getState(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): ModulesStateResponseDto

  @POST("api/v1/modules/notifications/ack")
  suspend fun ackNotifications(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: AckModuleNotificationsRequest
  ): ModuleStateDto

  @POST("api/v1/modules/quick/config")
  suspend fun updateQuickConfig(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: UpdateModuleConfigRequest
  ): ModuleStateDto

  @POST("api/v1/modules/quick/open")
  suspend fun openQuick(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: OpenQuickModuleRequest
  ): ModuleOpenResponseDto

  @POST("api/v1/modules/quick/close")
  suspend fun closeQuick(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: CloseModulePositionRequest
  ): ModuleCloseResponseDto

  @POST("api/v1/modules/quick/sync")
  suspend fun syncQuick(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): ModuleStateDto

  @POST("api/v1/modules/signal/config")
  suspend fun updateSignalConfig(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: UpdateModuleConfigRequest
  ): ModuleStateDto

  @POST("api/v1/modules/signal/open")
  suspend fun openSignal(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: OpenSignalModuleRequest
  ): ModuleOpenResponseDto

  @POST("api/v1/modules/signal/close")
  suspend fun closeSignal(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?,
    @Body body: CloseModulePositionRequest
  ): ModuleCloseResponseDto

  @POST("api/v1/modules/signal/sync")
  suspend fun syncSignal(
    @Header("Authorization") bearer: String,
    @Header("X-Firebase-AppCheck") appCheck: String?
  ): ModuleStateDto
}

class RealModulesBackendClient(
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
  private var cachedApi: RealModulesRetrofitApi? = null

  private suspend fun resolveApiAndTokens(): Pair<RealModulesRetrofitApi, Pair<String, String?>> {
    val rawUrl = prefsStore.backendUrlFlow.first().trim()
    val normUrl = NetworkFactory.normalizeWorkerBaseUrl(rawUrl)
      ?: throw IllegalStateException("Configure your Cloudflare Worker Backend URL in Settings before using real-money trading.")

    val api = if (cachedApi != null && cachedBaseUrl == normUrl) {
      cachedApi!!
    } else {
      val built = Retrofit.Builder()
        .baseUrl(normUrl)
        .client(httpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(RealModulesRetrofitApi::class.java)
      cachedBaseUrl = normUrl
      cachedApi = built
      built
    }

    val workerToken = prefsStore.workerTokenFlow.first().trim()
    if (workerToken.isNotBlank()) {
      NetworkFactory.setWorkerAccessToken(workerToken)
    }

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
    if (workerToken.isNotBlank()) {
      return api to ("Bearer $workerToken" to null)
    }
    if (LocalPinSession.isLocalUser(currentUserId)) {
      throw IllegalStateException("Set your Worker Access Token in Settings (matching Cloudflare WORKER_ACCESS_TOKEN) for real-money trading.")
    }
    throw IllegalStateException("Sign in with Google or configure Worker Access Token in Settings.")
  }

  private fun parseError(t: Throwable): Exception {
    if (t is HttpException) {
      val rawBody = runCatching { t.response()?.errorBody()?.string() }.getOrNull().orEmpty()
      val parsed = runCatching { JSONObject(rawBody).optString("error") }.getOrNull().orEmpty()
      val msg = parsed.ifBlank { "Backend HTTP ${t.code()}: ${t.message()}" }
      return IllegalStateException(msg, t)
    }
    return IllegalStateException(t.message ?: "Unable to reach trading backend.", t)
  }

  suspend fun fetchAccount(): Result<ModulesAccountSummaryDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.getAccount(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun fetchState(): Result<ModulesStateResponseDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.getState(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun openQuick(req: OpenQuickModuleRequest): Result<ModuleOpenResponseDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.openQuick(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun closeQuick(positionId: String?, reason: String): Result<ModuleCloseResponseDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.closeQuick(tokens.first, tokens.second, CloseModulePositionRequest(positionId, reason))
  }.recoverCatching { throw parseError(it) }

  suspend fun syncQuick(): Result<ModuleStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.syncQuick(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun updateQuickConfig(req: UpdateModuleConfigRequest): Result<ModuleStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.updateQuickConfig(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun openSignal(req: OpenSignalModuleRequest): Result<ModuleOpenResponseDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.openSignal(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun closeSignal(positionId: String, reason: String): Result<ModuleCloseResponseDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.closeSignal(tokens.first, tokens.second, CloseModulePositionRequest(positionId, reason))
  }.recoverCatching { throw parseError(it) }

  suspend fun syncSignal(): Result<ModuleStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.syncSignal(tokens.first, tokens.second)
  }.recoverCatching { throw parseError(it) }

  suspend fun updateSignalConfig(req: UpdateModuleConfigRequest): Result<ModuleStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.updateSignalConfig(tokens.first, tokens.second, req)
  }.recoverCatching { throw parseError(it) }

  suspend fun ackNotifications(module: String, ids: List<String>): Result<ModuleStateDto> = runCatching {
    val (api, tokens) = resolveApiAndTokens()
    api.ackNotifications(tokens.first, tokens.second, AckModuleNotificationsRequest(module, ids))
  }.recoverCatching { throw parseError(it) }
}
