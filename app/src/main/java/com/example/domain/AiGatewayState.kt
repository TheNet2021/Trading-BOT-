package com.example.domain

import com.example.data.remote.AiAttemptLogDto
import com.example.data.remote.AiProviderTestResultDto
import com.example.data.remote.AiProvidersTestResponse
import com.example.data.remote.AiTelemetryResponse

data class AiGatewayExecutionSnapshot(
  val requestedProvider: String = AiProviderCatalog.MODE_AUTO,
  val requestedModel: String = "",
  val providerUsed: String = "",
  val modelUsed: String = "",
  val ok: Boolean = false,
  val failoverOccurred: Boolean = false,
  val latencyMs: Long = 0L,
  val totalTokens: Int = 0,
  val errorMessage: String = "",
  val timestampMs: Long = 0L,
  val attempts: List<AiAttemptLogDto> = emptyList()
)

data class ProviderReadinessSnapshot(
  val provider: String,
  val displayName: String,
  val configured: Boolean,
  val reachable: Boolean,
  val healthy: Boolean,
  val selected: Boolean,
  val status: String,
  val httpStatus: Int,
  val resolvedModel: String,
  val latencyMs: Long,
  val totalTokens: Int,
  val requestsTotal: Int,
  val successTotal: Int,
  val failureTotal: Int,
  val remainingRequests: Int?,
  val remainingTokens: Int?,
  val cooldownRemainingSec: Long,
  val errorMessage: String
)

data class AiGatewayRuntimeUiState(
  val requestedMode: String = AiProviderCatalog.MODE_AUTO,
  val allowFailover: Boolean = true,
  val activeProvider: String = AiProviderCatalog.PROVIDER_GROQ,
  val activeModel: String = AiProviderCatalog.defaultModelFor(AiProviderCatalog.PROVIDER_GROQ),
  val gatewayOk: Boolean = false,
  val gatewayStatus: String = "UNVERIFIED",
  val gatewayStatusLabel: String = "UNVERIFIED",
  val switchReason: String = "",
  val configuredCount: Int = 0,
  val reachableCount: Int = 0,
  val healthyCount: Int = 0,
  val totalTokensUsed: Int = 0,
  val lastLatencyMs: Long = 0L,
  val providers: List<ProviderReadinessSnapshot> = emptyList()
)

object AiGatewayHealthResolver {
  val CONCRETE_PROVIDERS: List<String> = listOf(
    AiProviderCatalog.PROVIDER_GROQ,
    AiProviderCatalog.PROVIDER_OPENROUTER,
    AiProviderCatalog.PROVIDER_SAMBANOVA,
    AiProviderCatalog.PROVIDER_GEMINI
  )

  fun resolve(
    requestedModeRaw: String,
    preferredModel: String,
    allowFailover: Boolean,
    telemetry: AiTelemetryResponse?,
    providersTest: AiProvidersTestResponse?,
    lastExecution: AiGatewayExecutionSnapshot?,
    configuredFallbackMap: Map<String, Boolean> = emptyMap(),
    nowMs: Long = System.currentTimeMillis()
  ): AiGatewayRuntimeUiState {
    val requestedMode = AiProviderCatalog.normalizeMode(requestedModeRaw)
    val reqModelClean = preferredModel.trim()
    val testTimestampMs = providersTest?.testedAtMs ?: 0L
    val execTimestampMs = lastExecution?.timestampMs ?: 0L

    val rawProviders = CONCRETE_PROVIDERS.map { pid ->
      val opt = AiProviderCatalog.findOption(pid)
      val stat = telemetry?.providers?.get(pid)
      val testRes: AiProviderTestResultDto? = providersTest?.results?.firstOrNull { it.provider == pid }
      val execAttempt: AiAttemptLogDto? = lastExecution?.attempts?.lastOrNull { it.provider == pid }
      val statAttemptAt = stat?.lastAttemptAtMs ?: 0L

      val useTestRes = testRes != null && testTimestampMs >= statAttemptAt && testTimestampMs >= execTimestampMs
      val useExecAttempt = !useTestRes && execAttempt != null && execAttempt.timestampMs >= statAttemptAt

      val configured = testRes?.configured
        ?: stat?.configured
        ?: configuredFallbackMap[pid]
        ?: false

      val cooldownUntilMs = when {
        useTestRes -> testRes!!.cooldownUntilMs
        useExecAttempt && execAttempt!!.cooldownAppliedMs > 0L ->
          maxOf(stat?.cooldownUntilMs ?: 0L, execAttempt.timestampMs + execAttempt.cooldownAppliedMs)
        useExecAttempt && execAttempt!!.ok -> 0L
        else -> stat?.cooldownUntilMs ?: 0L
      }
      val cooldownRemainingSec = if (cooldownUntilMs > nowMs) {
        ((cooldownUntilMs - nowMs + 999L) / 1000L).coerceAtLeast(1L)
      } else {
        0L
      }

      val lastAttemptAtMs = maxOf(
        statAttemptAt,
        if (testRes != null) testTimestampMs else 0L,
        execAttempt?.timestampMs ?: 0L
      )
      val httpStatus = when {
        useTestRes -> testRes!!.httpStatus
        useExecAttempt -> execAttempt!!.httpStatus
        else -> stat?.lastHttpStatus ?: 0
      }
      val errorMsg = when {
        !configured -> "Missing secret ${pid}_API_KEY"
        useTestRes -> testRes!!.error.ifBlank { if (!testRes.ok) testRes.message else "" }
        useExecAttempt -> execAttempt!!.error
        else -> stat?.lastError ?: ""
      }
      val latencyMs = when {
        useTestRes -> testRes!!.latencyMs
        useExecAttempt -> execAttempt!!.latencyMs
        else -> stat?.lastLatencyMs ?: 0L
      }
      val resolvedModel = when {
        useTestRes && testRes!!.resolvedModel.isNotBlank() -> testRes.resolvedModel
        useExecAttempt && execAttempt!!.resolvedModel.isNotBlank() -> execAttempt.resolvedModel
        !stat?.lastResolvedModel.isNullOrBlank() -> stat!!.lastResolvedModel
        !stat?.defaultModel.isNullOrBlank() -> stat!!.defaultModel
        requestedMode == pid && reqModelClean.isNotBlank() -> reqModelClean
        else -> opt.defaultModel
      }

      val latestSucceeded = when {
        !configured -> false
        useTestRes -> testRes!!.ok
        useExecAttempt -> execAttempt!!.ok
        else ->
          stat != null &&
            stat.lastAttemptAtMs > 0L &&
            stat.lastSuccessAtMs > 0L &&
            stat.lastSuccessAtMs >= stat.lastAttemptAtMs &&
            stat.lastError.isBlank()
      }
      val healthy = configured &&
        latestSucceeded &&
        httpStatus in 200..299 &&
        cooldownRemainingSec == 0L

      val errLower = errorMsg.lowercase()
      val reachable = configured &&
        lastAttemptAtMs > 0L &&
        httpStatus > 0 &&
        httpStatus != 504 &&
        httpStatus != 502 &&
        !errLower.contains("timed out") &&
        !errLower.contains("network error") &&
        !errLower.contains("not configured")

      val status = when {
        !configured -> "UNCONFIGURED"
        cooldownRemainingSec > 0L && !healthy -> "COOLDOWN"
        healthy -> "PASS"
        lastAttemptAtMs > 0L -> "FAIL"
        else -> "UNVERIFIED"
      }

      ProviderReadinessSnapshot(
        provider = pid,
        displayName = opt.displayName,
        configured = configured,
        reachable = reachable,
        healthy = healthy,
        selected = false,
        status = status,
        httpStatus = httpStatus,
        resolvedModel = resolvedModel,
        latencyMs = latencyMs,
        totalTokens = maxOf(testRes?.tokenUsage?.totalTokens ?: 0, stat?.totalTokens ?: 0),
        requestsTotal = stat?.requestsTotal ?: if (lastAttemptAtMs > 0L) 1 else 0,
        successTotal = stat?.successTotal ?: if (healthy) 1 else 0,
        failureTotal = stat?.failureTotal ?: if (status == "FAIL") 1 else 0,
        remainingRequests = testRes?.remainingRequests ?: stat?.remainingRequests,
        remainingTokens = testRes?.remainingTokens ?: stat?.remainingTokens,
        cooldownRemainingSec = cooldownRemainingSec,
        errorMessage = errorMsg
      )
    }

    val byId = rawProviders.associateBy { it.provider }
    val compatibleLastExec = lastExecution?.takeIf { exec ->
      exec.ok &&
        exec.providerUsed.isNotBlank() &&
        (requestedMode == AiProviderCatalog.MODE_AUTO ||
          exec.providerUsed == requestedMode ||
          allowFailover)
    }

    var failoverActive = false
    val activeProvider: String
    val activeModel: String

    when {
      compatibleLastExec != null && byId[compatibleLastExec.providerUsed]?.healthy == true -> {
        activeProvider = compatibleLastExec.providerUsed
        activeModel = compatibleLastExec.modelUsed.ifBlank {
          byId[activeProvider]?.resolvedModel ?: AiProviderCatalog.defaultModelFor(activeProvider)
        }
        failoverActive = compatibleLastExec.failoverOccurred ||
          (requestedMode != AiProviderCatalog.MODE_AUTO && requestedMode != activeProvider)
      }
      requestedMode != AiProviderCatalog.MODE_AUTO && !allowFailover -> {
        activeProvider = requestedMode
        activeModel = reqModelClean.ifBlank {
          byId[activeProvider]?.resolvedModel ?: AiProviderCatalog.defaultModelFor(activeProvider)
        }
      }
      requestedMode != AiProviderCatalog.MODE_AUTO && allowFailover -> {
        val reqSnap = byId[requestedMode]
        val firstHealthy = rawProviders.firstOrNull { it.healthy }
        when {
          reqSnap?.healthy == true -> {
            activeProvider = requestedMode
            activeModel = reqModelClean.ifBlank { reqSnap.resolvedModel }
          }
          firstHealthy != null -> {
            activeProvider = firstHealthy.provider
            activeModel = firstHealthy.resolvedModel
            failoverActive = activeProvider != requestedMode
          }
          else -> {
            activeProvider = requestedMode
            activeModel = reqModelClean.ifBlank { reqSnap?.resolvedModel ?: AiProviderCatalog.defaultModelFor(requestedMode) }
          }
        }
      }
      else -> {
        val firstHealthy = rawProviders.firstOrNull { it.healthy }
        val firstConfigured = rawProviders.firstOrNull { it.configured }
        val picked = firstHealthy ?: firstConfigured ?: rawProviders.first()
        activeProvider = picked.provider
        activeModel = if (reqModelClean.isNotBlank() && activeProvider == CONCRETE_PROVIDERS.first()) {
          reqModelClean
        } else {
          picked.resolvedModel
        }
      }
    }

    val providers = rawProviders.map { snap ->
      snap.copy(selected = snap.provider == activeProvider)
    }
    val activeSnap = providers.firstOrNull { it.provider == activeProvider }
    val configuredCount = providers.count { it.configured }
    val reachableCount = providers.count { it.reachable }
    val healthyCount = providers.count { it.healthy }
    val anyAttempted = providers.any { it.status == "PASS" || it.status == "FAIL" || it.status == "COOLDOWN" }

    val gatewayOk = configuredCount > 0 && (activeSnap?.healthy == true)
    val gatewayStatus = when {
      configuredCount == 0 && lastExecution == null && providersTest == null && telemetry == null -> "UNVERIFIED"
      configuredCount == 0 -> "UNCONFIGURED"
      gatewayOk && failoverActive -> "FAILOVER_ACTIVE"
      gatewayOk -> "HEALTHY"
      anyAttempted || (lastExecution != null && !lastExecution.ok) -> "ERROR"
      else -> "UNVERIFIED"
    }
    val gatewayStatusLabel = when (gatewayStatus) {
      "HEALTHY" -> "HEALTHY"
      "FAILOVER_ACTIVE" -> "FAILOVER ACTIVE"
      "ERROR" -> "ERROR"
      "UNCONFIGURED" -> "UNCONFIGURED"
      else -> "UNVERIFIED"
    }

    val failedPeers = providers
      .filter { it.provider != activeProvider && it.configured && (it.status == "FAIL" || it.status == "COOLDOWN") }
      .joinToString(", ") { peer ->
        val code = if (peer.httpStatus > 0) "HTTP ${peer.httpStatus}" else peer.status
        "${peer.provider} ($code)"
      }

    val switchReason = when {
      gatewayOk && (failoverActive || failedPeers.isNotBlank()) ->
        if (failedPeers.isNotBlank()) {
          "Switched to $activeProvider ($activeModel) — bypassed failing $failedPeers"
        } else {
          "Active $activeProvider ($activeModel) via Auto Gateway"
        }
      gatewayOk ->
        "$activeProvider ($activeModel) verified healthy (HTTP ${activeSnap?.httpStatus ?: 200})"
      gatewayStatus == "UNCONFIGURED" ->
        "No AI provider secrets configured on Cloudflare Worker."
      gatewayStatus == "ERROR" ->
        lastExecution?.errorMessage?.takeIf { it.isNotBlank() }
          ?: activeSnap?.let {
            val code = if (it.httpStatus > 0) "HTTP ${it.httpStatus}" else it.status
            "${it.provider} $code: ${it.errorMessage.ifBlank { "Check provider secret or quota" }}"
          }
          ?: "All configured AI providers failed."
      else ->
        "Awaiting live verification for $activeProvider ($activeModel)."
    }

    val totalTokensUsed = telemetry?.providers?.values?.sumOf { it.totalTokens }
      ?: providersTest?.results?.sumOf { it.tokenUsage.totalTokens }
      ?: lastExecution?.totalTokens
      ?: 0

    return AiGatewayRuntimeUiState(
      requestedMode = requestedMode,
      allowFailover = allowFailover,
      activeProvider = activeProvider,
      activeModel = activeModel,
      gatewayOk = gatewayOk,
      gatewayStatus = gatewayStatus,
      gatewayStatusLabel = gatewayStatusLabel,
      switchReason = switchReason,
      configuredCount = configuredCount,
      reachableCount = reachableCount,
      healthyCount = healthyCount,
      totalTokensUsed = totalTokensUsed,
      lastLatencyMs = activeSnap?.latencyMs?.takeIf { it > 0L } ?: lastExecution?.latencyMs ?: 0L,
      providers = providers
    )
  }
}
