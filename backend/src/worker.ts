import { runWalkForwardBacktest } from "./analyticsEngine";
import { BinanceApiError, BinanceFuturesClient, BinanceGeoRestrictedError } from "./binanceClient";
import { timingSafeEqual, verifyFirebaseAppCheckToken, verifyFirebaseIdToken } from "./cryptoWeb";
import {
  evaluateRankedCandidatesPipeline,
  filterTickersByScannerCategory,
  normalizeScannerCategory,
  RankedCandidateEvaluation,
  selectBroadScanPool,
} from "./candidatePipeline";
import {
  evaluateMarketEligibilityBatch,
  snapshotsToEligibilityInputs,
} from "./eligibilityChecker";
import {
  AiGatewayFailureError,
  MultiProviderAiGateway,
  normalizeAiGatewayMode,
  normalizeAiProviderId,
  summarizeGatewayReadiness,
} from "./aiGateway";
import {
  AiDecision,
  GeminiAgentClient,
  GeminiTimeoutError,
  GeminiUpstreamError,
  StrategyRulePromptDto,
} from "./geminiAgent";
import { isUidAllowedWhenAllowlistConfigured, resolveClientOrderId } from "./criticalSafety";
import { IsolateRateLimiter, linkAbortSignals, mapWithConcurrency } from "./rateLimit";
import { DeterministicRiskEngine } from "./riskEngine";
import { FreePlanStorageVault } from "./storageVault";
import {
  ackModuleNotifications,
  closeQuickLivePosition,
  closeSignalLivePosition,
  computeModuleStats,
  fetchRealModulesAccountSummary,
  monitorAllModulesForUser,
  openQuickLivePosition,
  openSignalLivePosition,
  syncModuleWithBinance,
  updateModuleRiskConfig,
} from "./modulesService";
import {
  ackMicroGrowthNotifications,
  closeMicroGrowthSpotPosition,
  computeMicroGrowthStats,
  fetchMicroGrowthAccount,
  monitorMicroGrowthForUser,
  openMicroGrowthSpotPosition,
  syncMicroGrowthWithBinance,
  updateMicroGrowthConfig,
} from "./microGrowthService";
import {
  emergencyStopAutonomousSpotEngine,
  fetchAutonomousSpotAccount,
  monitorAutonomousSpotForUser,
  recoverAutonomousSpotEngine,
  startAutonomousSpotEngine,
  stopAutonomousSpotEngine,
  tickAutonomousSpotEngine,
  updateAutonomousSpotConfig,
  withAutonomousStats,
} from "./autonomousSpotEngine";
import {
  runCalibrationCheck,
  runMarketIntelligenceScan,
  sendCandidateToRiskEngine,
  updateMarketIntelligenceConfig,
} from "./marketIntelligenceEngine";
import {
  ackCapitalProtectionAlerts,
  computeDailySnapshot,
  evaluateProposalLive,
  executeProtectedSpotOrder,
  reconcileCapitalProtectionWithBinance,
  updateCapitalProtectionConfig,
} from "./capitalProtectionEngine";
import {
  buildFullResponse as buildProfitOptimizationResponse,
  evaluateSymbolLive as evaluateProfitOptimizationLive,
  evaluateTrailingLive as evaluateProfitOptimizationTrailingLive,
  recordRealizedTrade as recordProfitOptimizationTrade,
  refreshOpportunityFollowUps,
  updateProfitOptimizationConfig,
} from "./profitOptimizationEngine";
import {
  buildLearningReport as buildSelfLearningReport,
  buildSelfLearningResponse,
  createCandidateStrategyVersion,
  evaluateCandidateVersionLive,
  logCompletedTradeToJournal,
  promoteStrategyVersion,
  rollbackStrategyVersion,
} from "./selfLearningEngine";
import {
  buildTechnicalSnapshot,
  evaluateKeepTrackingAdjustment,
  OHLCVCandle,
  TechnicalSnapshot,
} from "./technicalAnalysis";
import {
  BinanceEnvironment,
  DiagnosticCheckItem,
  ExecutionContextLike,
  ScannerCategory,
  ScheduledEventLike,
  SelfDiagnosisReport,
  StoredClosedTradeRecord,
  StoredDiagnosticExecutionState,
  StoredEngineConfig,
  StoredNotificationEvent,
  StoredStrategyRule,
  StoredTrackedPosition,
  WorkerEnv,
} from "./types";

const rateLimiter = new IsolateRateLimiter();
const binanceClient = new BinanceFuturesClient();
const riskEngine = new DeterministicRiskEngine();

function parseAllowedOrigins(env: WorkerEnv): string[] {
  return (env.ALLOWED_ORIGINS || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
}

function buildSecurityHeaders(request: Request, env: WorkerEnv): Record<string, string> {
  const origin = request.headers.get("Origin");
  const allowed = parseAllowedOrigins(env);
  const headers: Record<string, string> = {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
  };
  if (origin && (allowed.includes(origin) || allowed.includes("*"))) {
    headers["Access-Control-Allow-Origin"] = allowed.includes("*") ? "*" : origin;
    headers["Access-Control-Allow-Methods"] = "GET, POST, DELETE, OPTIONS";
    headers["Access-Control-Allow-Headers"] =
      "Authorization, Content-Type, Accept, X-Firebase-AppCheck, X-Worker-Token";
    headers["Access-Control-Max-Age"] = "86400";
    headers["Vary"] = "Origin";
  }
  return headers;
}

function jsonResponse(
  request: Request,
  env: WorkerEnv,
  status: number,
  body: unknown,
  extraHeaders: Record<string, string> = {}
): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...buildSecurityHeaders(request, env),
      ...extraHeaders,
    },
  });
}

function isOriginAllowed(request: Request, env: WorkerEnv): boolean {
  const origin = request.headers.get("Origin");
  if (!origin) return true;
  const allowed = parseAllowedOrigins(env);
  return allowed.includes("*") || allowed.includes(origin);
}

async function readJsonBody(request: Request, maxBytes = 128 * 1024): Promise<Record<string, unknown>> {
  const raw = await request.text();
  if (raw.length > maxBytes) throw new Error("Request payload too large.");
  if (!raw.trim()) return {};
  const parsed = JSON.parse(raw);
  if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
    throw new Error("Expected JSON object body.");
  }
  return parsed as Record<string, unknown>;
}

async function authenticateRequest(request: Request, env: WorkerEnv): Promise<{ uid: string }> {
  const workerTokenHeader = (request.headers.get("X-Worker-Token") || "").trim();
  const authHeader = (request.headers.get("Authorization") || "").trim();
  const bearerToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";

  const configuredAccessToken = (env.WORKER_ACCESS_TOKEN || "").trim();
  const candidateAccessToken = workerTokenHeader || bearerToken;
  if (configuredAccessToken && candidateAccessToken && timingSafeEqual(candidateAccessToken, configuredAccessToken)) {
    return { uid: "worker_owner" };
  }

  if (workerTokenHeader || (bearerToken && bearerToken.split(".").length !== 3)) {
    if (!configuredAccessToken) {
      throw new Error(
        "Cloudflare WORKER_ACCESS_TOKEN secret is not set. Add WORKER_ACCESS_TOKEN in Cloudflare Dashboard -> Settings -> Variables and Secrets."
      );
    }
    throw new Error("Worker Access Token mismatch. Verify Settings -> Worker Access Token matches Cloudflare WORKER_ACCESS_TOKEN.");
  }

  if (!bearerToken) {
    throw new Error("Missing Authorization Bearer token or X-Worker-Token.");
  }

  const projectId = (env.FIREBASE_PROJECT_ID || "gen-lang-client-0530048392").trim();
  const verified = await verifyFirebaseIdToken(bearerToken, projectId);
  if (!isUidAllowedWhenAllowlistConfigured(verified.uid, env)) {
    throw new Error("This Firebase account is not on the worker owner allowlist (OWNER_UID/ALLOWED_UIDS).");
  }

  if (env.ENFORCE_APP_CHECK === "true") {
    const appCheckToken = (request.headers.get("X-Firebase-AppCheck") || "").trim();
    if (!appCheckToken) {
      throw new Error("Missing X-Firebase-AppCheck token.");
    }
    const projectNumber = (env.FIREBASE_PROJECT_NUMBER || "20471000663").trim();
    await verifyFirebaseAppCheckToken(appCheckToken, projectNumber);
  }

  return { uid: verified.uid };
}

function validateSymbol(raw: unknown): string {
  const s = String(raw || "").trim().toUpperCase();
  if (!/^[A-Z0-9]{4,16}$/.test(s)) throw new Error("Invalid USD-M Futures symbol.");
  return s;
}

interface StructuredErrorInfo {
  responseStatus: number;
  message: string;
  component: string;
  httpStatus: number;
  binanceCode: number | null;
  wafBlocked: boolean;
  geoRestricted: boolean;
  recommendedAction: string;
}

function extractBinanceErrorDetails(err: unknown): StructuredErrorInfo {
  const message = err instanceof Error ? err.message : "Worker request failed";
  if (err instanceof AiGatewayFailureError) {
    return {
      responseStatus: err.httpStatus >= 400 && err.httpStatus < 600 ? err.httpStatus : 502,
      message,
      component: err.component,
      httpStatus: err.httpStatus,
      binanceCode: null,
      wafBlocked: false,
      geoRestricted: false,
      recommendedAction:
        err.httpStatus === 429 || err.httpStatus === 503
          ? "Selected AI provider hit rate limit or capacity. Enable Auto Failover or choose another provider in AI Agent Config."
          : "Verify Worker AI provider secrets (GROQ_API_KEY, OPENROUTER_API_KEY, SAMBANOVA_API_KEY, GEMINI_API_KEY) and test providers in AI Agent Config.",
    };
  }
  if (err instanceof GeminiTimeoutError) {
    return {
      responseStatus: 504,
      message,
      component: "GEMINI_AI_TIMEOUT",
      httpStatus: 504,
      binanceCode: null,
      wafBlocked: false,
      geoRestricted: false,
      recommendedAction: "Gemini AI took too long to respond. Retry Scan or check AI Agent Config.",
    };
  }
  if (err instanceof GeminiUpstreamError) {
    return {
      responseStatus: err.httpStatus,
      message,
      component: err.component,
      httpStatus: err.httpStatus,
      binanceCode: null,
      wafBlocked: false,
      geoRestricted: false,
      recommendedAction:
        err.upstreamStatus === 503 || err.upstreamStatus === 429
          ? "Gemini AI models are temporarily experiencing high demand. Retry in a few seconds or switch preferred model in AI Agent Config."
          : "Check GEMINI_API_KEY and GEMINI_MODEL in Cloudflare Worker Secrets.",
    };
  }
  if (err instanceof BinanceGeoRestrictedError) {
    return {
      responseStatus: 451,
      message,
      component: err.component,
      httpStatus: 451,
      binanceCode: err.binanceCode,
      wafBlocked: false,
      geoRestricted: true,
      recommendedAction: err.recommendedAction,
    };
  }
  if (err instanceof BinanceApiError) {
    const responseStatus =
      err.geoRestricted451
        ? 451
        : err.httpStatus === 504
        ? 504
        : err.wafBlocked || err.httpStatus >= 500
        ? 502
        : err.httpStatus === 403 && err.binanceCode === -2015
        ? 403
        : err.httpStatus === 400
        ? 400
        : 502;
    return {
      responseStatus,
      message,
      component: err.component,
      httpStatus: err.httpStatus,
      binanceCode: err.binanceCode,
      wafBlocked: err.wafBlocked,
      geoRestricted: err.geoRestricted451,
      recommendedAction: err.recommendedAction,
    };
  }
  const isTimeout =
    (err instanceof Error && (err.name === "TimeoutError" || err.name === "AbortError")) ||
    message.toLowerCase().includes("timed out") ||
    message.toLowerCase().includes("deadline exceeded");
  if (isTimeout) {
    return {
      responseStatus: 504,
      message,
      component: "WORKER_CYCLE_TIMEOUT",
      httpStatus: 504,
      binanceCode: null,
      wafBlocked: false,
      geoRestricted: false,
      recommendedAction: "Market scan cycle hit its deadline. Reduce watchlist size or retry.",
    };
  }
  const wafBlocked =
    message.includes("Edge WAF") ||
    message.includes("Binance Futures API error (403)") ||
    message.includes("Binance HTTP 403");
  const geoRestricted = message.includes("(451)") || message.includes("restricted location");
  const isValidation =
    message.includes("INSUFFICIENT BALANCE") ||
    message.includes("Invalid USD-M") ||
    message.includes("side must be") ||
    message.includes("Expected JSON") ||
    message.includes("Question is required");
  return {
    responseStatus: geoRestricted ? 451 : isValidation ? 400 : 502,
    message,
    component: wafBlocked ? "CLOUDFLARE_EDGE_WAF" : "WORKER_RUNTIME",
    httpStatus: geoRestricted ? 451 : wafBlocked ? 403 : isValidation ? 400 : 502,
    binanceCode: null,
    wafBlocked,
    geoRestricted,
    recommendedAction: wafBlocked
      ? "Cloudflare PoP blocked by Binance Edge WAF (HTTP 403). Save API Key & Secret in Android Binance Connection for direct device fallback."
      : "",
  };
}

function buildDiagnosisFromError(info: StructuredErrorInfo, nowMs = Date.now()): SelfDiagnosisReport {
  const comp = info.component.toUpperCase();
  const isGemini =
    comp.includes("GEMINI") ||
    comp.includes("GROQ") ||
    comp.includes("OPENROUTER") ||
    comp.includes("SAMBANOVA") ||
    comp.includes("AI_GATEWAY") ||
    comp.includes("VISION_UNSUPPORTED");
  const isTimeout = info.httpStatus === 504 || comp.includes("TIMEOUT");
  const isNetwork = isTimeout || comp.includes("WAF") || info.geoRestricted || info.httpStatus === 502 || info.httpStatus === 503;
  const isMarketData = comp.includes("MARKET_DATA");
  const isBinanceAuthOrOrder = comp.includes("BINANCE");

  const source: SelfDiagnosisReport["source"] = isGemini
    ? "AI_ENGINE"
    : isMarketData
    ? "MARKET_DATA"
    : isTimeout || info.wafBlocked || info.geoRestricted
    ? "NETWORK"
    : isBinanceAuthOrOrder
    ? "EXCHANGE"
    : isNetwork
    ? "NETWORK"
    : "EXECUTION";

  const code = isTimeout
    ? "NETWORK_TIMEOUT"
    : isGemini
    ? "GEMINI_AI_ERROR"
    : isBinanceAuthOrOrder
    ? "BINANCE_API_ERROR"
    : comp;

  return {
    source,
    code,
    title: `${source.replace("_", " ")} Issue (${comp})`,
    explanation: info.message,
    remediation: info.recommendedAction || "Inspect System Diagnostics and retry.",
    timestampMs: nowMs,
  };
}

function parseClientSnapshots(raw: unknown): TechnicalSnapshot[] {
  if (!Array.isArray(raw)) return [];
  const finiteOr = (v: unknown, fb: number): number => {
    const n = typeof v === "number" ? v : Number(v);
    return Number.isFinite(n) ? n : fb;
  };
  const out: TechnicalSnapshot[] = [];
  for (const item of raw.slice(0, 120)) {
    if (typeof item !== "object" || item === null) continue;
    const r = item as Record<string, unknown>;
    const symbol = String(r.symbol || "").trim().toUpperCase();
    const lastPrice = finiteOr(r.lastPrice, 0);
    if (!/^[A-Z0-9]{4,16}$/.test(symbol) || lastPrice <= 0) continue;
    const bias = String(r.trendBias || "NEUTRAL").toUpperCase();
    const htf = String(r.htfTrendBias || "NEUTRAL").toUpperCase();
    const align = String(r.emaAlignment || "MIXED").toUpperCase();
    const recentSupport = Math.max(0, finiteOr(r.recentSupport, lastPrice * 0.98)) || lastPrice * 0.98;
    const recentResistance = Math.max(recentSupport, finiteOr(r.recentResistance, lastPrice * 1.02)) || lastPrice * 1.02;
    const priorSupport = Math.max(0, finiteOr(r.priorSupport, recentSupport)) || recentSupport;
    const priorResistance = Math.max(priorSupport, finiteOr(r.priorResistance, recentResistance)) || recentResistance;
    const rawBreakout = String(r.breakoutSignal || "NONE").toUpperCase();
    const breakoutSignal: TechnicalSnapshot["breakoutSignal"] =
      rawBreakout === "BULL_BREAKOUT" || rawBreakout === "BEAR_BREAKOUT"
        ? rawBreakout
        : priorResistance > 0 && lastPrice > priorResistance * 1.0005 && align !== "BEAR_STACK"
        ? "BULL_BREAKOUT"
        : priorSupport > 0 && lastPrice < priorSupport * 0.9995 && align !== "BULL_STACK"
        ? "BEAR_BREAKOUT"
        : "NONE";
    out.push({
      symbol,
      lastPrice,
      change24hPct: finiteOr(r.change24hPct, 0),
      quoteVolume24h: Math.max(0, finiteOr(r.quoteVolume24h, 0)),
      rsi14: Math.max(0, Math.min(100, finiteOr(r.rsi14, 50))),
      ema9: finiteOr(r.ema9, lastPrice),
      ema21: finiteOr(r.ema21, lastPrice),
      ema50: finiteOr(r.ema50, lastPrice),
      macdLine: finiteOr(r.macdLine, 0),
      macdSignal: finiteOr(r.macdSignal, 0),
      atr14: Math.max(0, finiteOr(r.atr14, lastPrice * 0.01)),
      atrPct: Math.max(0, finiteOr(r.atrPct, 1)),
      adx14: Math.max(0, finiteOr(r.adx14, 20)),
      vwap: finiteOr(r.vwap, lastPrice),
      vwapDistancePct: finiteOr(r.vwapDistancePct, 0),
      bbPercentB: finiteOr(r.bbPercentB, 0.5),
      emaAlignment:
        align === "BULL_STACK" || align === "BEAR_STACK" ? align : "MIXED",
      recentSupport,
      recentResistance,
      priorSupport,
      priorResistance,
      breakoutSignal,
      breakoutStrength: Math.max(0, Math.min(100, finiteOr(r.breakoutStrength, breakoutSignal === "NONE" ? 0 : 65))),
      volumeSurgeRatio: Math.max(0, finiteOr(r.volumeSurgeRatio, 1)),
      trendBias: bias === "BULLISH" || bias === "BEARISH" ? bias : "NEUTRAL",
      htfTrendBias: htf === "BULLISH" || htf === "BEARISH" ? htf : "NEUTRAL",
      fundingRatePct: finiteOr(r.fundingRatePct, 0),
      quantScore: Math.max(-100, Math.min(100, finiteOr(r.quantScore, 0))),
    });
  }
  return out;
}

function parseClientSymbolFilters(
  raw: unknown
): Map<string, { minNotional: number; minQty: number; stepSize: number }> {
  const map = new Map<string, { minNotional: number; minQty: number; stepSize: number }>();
  if (!Array.isArray(raw)) return map;
  for (const item of raw.slice(0, 200)) {
    if (typeof item !== "object" || item === null) continue;
    const r = item as Record<string, unknown>;
    const sym = String(r.symbol || "").trim().toUpperCase();
    if (!/^[A-Z0-9]{4,16}$/.test(sym)) continue;
    const mn = Number(r.minNotional);
    const mq = Number(r.minQty);
    const ss = Number(r.stepSize);
    map.set(sym, {
      minNotional: Math.max(1, Number.isFinite(mn) && mn > 0 ? mn : 5),
      minQty: Math.max(0, Number.isFinite(mq) ? mq : 0),
      stepSize: Math.max(0, Number.isFinite(ss) && ss > 0 ? ss : 0.001),
    });
  }
  return map;
}

function parseStrategyRules(raw: unknown): StoredStrategyRule[] {
  if (!Array.isArray(raw)) return [];
  return raw
    .filter((r): r is Record<string, unknown> => typeof r === "object" && r !== null)
    .map((r) => ({
      name: String(r.name || "Custom Strategy").slice(0, 60),
      symbol: String(r.symbol || "ALL").toUpperCase(),
      timeframe: String(r.timeframe || "1h"),
      fastEma: Math.min(50, Math.max(2, Math.round(Number(r.fastEma || 9)))),
      slowEma: Math.min(200, Math.max(5, Math.round(Number(r.slowEma || 21)))),
      rsiBuyMax: Math.min(90, Math.max(20, Number(r.rsiBuyMax || 68))),
      requireMacd: r.requireMacd !== false,
      requireVwap: r.requireVwap === true,
    }));
}

function sanitizeEngineConfig(
  uid: string,
  raw: Record<string, unknown>,
  fallback: StoredEngineConfig
): StoredEngineConfig {
  const mode =
    raw.tradingMode === "TESTNET" || raw.tradingMode === "LIVE" || raw.tradingMode === "PAPER"
      ? raw.tradingMode
      : fallback.tradingMode;
  const watchlist = Array.isArray(raw.watchlistPairs)
    ? raw.watchlistPairs
        .map((s) => String(s).trim().toUpperCase())
        .filter((s) => /^[A-Z0-9]{4,16}$/.test(s))
        .slice(0, 15)
    : fallback.watchlistPairs;
  const noLeverageMode =
    raw.noLeverageMode !== undefined ? raw.noLeverageMode === true : Boolean(fallback.noLeverageMode);
  const rawLev =
    raw.futuresLeverage !== undefined
      ? Math.min(20, Math.max(1, Math.round(Number(raw.futuresLeverage ?? 5))))
      : fallback.futuresLeverage;
  return {
    userId: uid,
    tradingMode: mode,
    liveModeUnlocked: raw.liveModeUnlocked !== undefined ? raw.liveModeUnlocked === true : fallback.liveModeUnlocked,
    allocatedCapitalUsdt:
      raw.allocatedCapitalUsdt !== undefined
        ? Math.max(0, Number(raw.allocatedCapitalUsdt || 0))
        : fallback.allocatedCapitalUsdt,
    futuresLeverage: noLeverageMode ? 1 : rawLev,
    noLeverageMode,
    futuresMarginType:
      raw.futuresMarginType === "CROSSED"
        ? "CROSSED"
        : raw.futuresMarginType === "ISOLATED"
        ? "ISOLATED"
        : fallback.futuresMarginType,
    maxRiskPerTradePct:
      raw.maxRiskPerTradePct !== undefined
        ? Math.min(25, Math.max(0.25, Number(raw.maxRiskPerTradePct || 1.5)))
        : fallback.maxRiskPerTradePct,
    maxDailyLossPct:
      raw.maxDailyLossPct !== undefined
        ? Math.min(50, Math.max(1, Number(raw.maxDailyLossPct || 5.0)))
        : fallback.maxDailyLossPct,
    maxOpenPositions:
      raw.maxOpenPositions !== undefined
        ? Math.min(10, Math.max(1, Math.round(Number(raw.maxOpenPositions || 4))))
        : fallback.maxOpenPositions,
    maxExposurePct:
      raw.maxExposurePct !== undefined
        ? Math.min(100, Math.max(5, Number(raw.maxExposurePct || 80.0)))
        : fallback.maxExposurePct,
    minRiskRewardRatio:
      raw.minRiskRewardRatio !== undefined
        ? Math.max(1.0, Number(raw.minRiskRewardRatio || 1.5))
        : fallback.minRiskRewardRatio,
    minConfidence:
      raw.minConfidence !== undefined
        ? Math.min(0.99, Math.max(0.5, Number(raw.minConfidence || 0.7)))
        : fallback.minConfidence,
    allowNoTrade: raw.allowNoTrade !== undefined ? raw.allowNoTrade !== false : fallback.allowNoTrade,
    keepTrackingEnabled:
      raw.keepTrackingEnabled !== undefined ? raw.keepTrackingEnabled !== false : fallback.keepTrackingEnabled,
    ...(() => {
      const cat = normalizeScannerCategory(
        raw.scannerCategory,
        raw.scanAllMarkets !== undefined
          ? Boolean(raw.scanAllMarkets)
          : fallback.scannerCategory
          ? fallback.scannerCategory !== "FAV"
          : fallback.scanAllMarkets
      );
      return {
        scanAllMarkets: cat !== "FAV",
        scannerCategory: cat,
      };
    })(),
    watchlistPairs: Array.isArray(raw.watchlistPairs) ? watchlist : fallback.watchlistPairs,
    strategyRules: raw.strategyRules !== undefined ? parseStrategyRules(raw.strategyRules) : fallback.strategyRules,
    preferredProvider:
      raw.preferredProvider !== undefined
        ? normalizeAiGatewayMode(String(raw.preferredProvider))
        : fallback.preferredProvider ?? "AUTO",
    preferredModel:
      raw.preferredModel !== undefined
        ? String(raw.preferredModel || "").trim().slice(0, 120)
        : fallback.preferredModel ?? "",
    allowProviderFailover:
      raw.allowProviderFailover !== undefined
        ? raw.allowProviderFailover !== false
        : fallback.allowProviderFailover ?? true,
    updatedAtIso: new Date().toISOString(),
  };
}

export async function runScheduledUserCycle(
  uid: string,
  env: WorkerEnv,
  vault: FreePlanStorageVault
): Promise<void> {
  const runtime = await vault.getEngineRuntime(uid);
  const config = await vault.getEngineConfig(uid);
  const creds = await vault.getCredentials(uid);
  const now = Date.now();
  const mode = config.tradingMode || runtime.activeMode || "PAPER";
  // Daily loss gate must use actually-closed trades, not a stale counter (C7).
  runtime.dailyPnlUsdt = await vault.getDailyPnlUsdt(uid, now);
  // Autonomous LIVE requires durable state; ephemeral memory can lose
  // position/engine state on isolate recycle while real positions are open.
  if (mode === "LIVE" && runtime.status === "RUNNING" && !env.NEMOTRADE_KV) {
    runtime.lastActionSummary =
      "Autonomous LIVE refused: bind NEMOTRADE_KV for durable engine state before live trading.";
    runtime.lastCycleTimestampMs = now;
    await vault.saveEngineRuntime(runtime);
    return;
  }

  // --- PASS 1: KEEP TRACKING (Real TESTNET/LIVE positions + closure detection + SL/TP guard) ---
  if (config.keepTrackingEnabled && creds && mode !== "PAPER" && creds.environment === (mode === "LIVE" ? "MAINNET" : "TESTNET")) {
    const ktDeadline = linkAbortSignals(8_000);
    try {
      const acct = await binanceClient.getFuturesAccount(creds.apiKey, creds.apiSecret, creds.environment, {
        timeoutMs: 4_500,
        maxRetries: 0,
        maxHosts: 2,
        signal: ktDeadline.signal,
      });
      await vault.updateStatusSnapshot(uid, {
        connected: true,
        environment: creds.environment,
        futuresPermissionVerified: acct.canTrade,
        walletBalanceUsdt: Number(acct.totalWalletBalance.toFixed(4)),
        availableMarginUsdt: Number(acct.availableBalance.toFixed(4)),
      });

      const prevTracked = await vault.getTrackedPositions(uid);
      const prevByKey = new Map(prevTracked.map((p) => [p.key, p]));
      const activeKeys = new Set<string>(acct.positions.map((p) => `${p.symbol}_${p.positionSide}`));

      const trackedResults = await mapWithConcurrency(
        acct.positions.slice(0, 6),
        3,
        async (pos): Promise<StoredTrackedPosition> => {
          const key = `${pos.symbol}_${pos.positionSide}`;
          const existing = prevByKey.get(key);
          let sl = existing?.stopLoss || 0;
          let tp = existing?.takeProfit || 0;
          let slId = existing?.stopLossOrderId;
          let tpId = existing?.takeProfitOrderId;
          let slVerified = false;
          let tpVerified = false;
          let lastAdjAt = existing?.lastAdjustmentAtMs || 0;

          try {
            const openOrders = await binanceClient.getFuturesOpenOrders(
              creds.apiKey,
              creds.apiSecret,
              creds.environment,
              pos.symbol
            );
            const slOrder = openOrders.find((o) => {
              const t = o.type.toUpperCase();
              return (
                t.includes("STOP") &&
                !t.includes("TAKE_PROFIT") &&
                (!o.positionSide || o.positionSide === "BOTH" || o.positionSide.toUpperCase() === pos.positionSide.toUpperCase())
              );
            });
            const tpOrder = openOrders.find((o) => {
              const t = o.type.toUpperCase();
              return (
                t.includes("TAKE_PROFIT") &&
                (!o.positionSide || o.positionSide === "BOTH" || o.positionSide.toUpperCase() === pos.positionSide.toUpperCase())
              );
            });
            if (slOrder) {
              slVerified = true;
              slId = slOrder.orderId;
              if (slOrder.stopPrice > 0) sl = slOrder.stopPrice;
            }
            if (tpOrder) {
              tpVerified = true;
              tpId = tpOrder.orderId;
              if (tpOrder.stopPrice > 0) tp = tpOrder.stopPrice;
            }

            const repairSl = !slVerified && sl > 0 ? sl : undefined;
            const repairTp = !tpVerified && tp > 0 ? tp : undefined;
            if (repairSl || repairTp) {
              const repaired = await binanceClient.updateFuturesProtection(creds.apiKey, creds.apiSecret, creds.environment, {
                symbol: pos.symbol,
                positionSide: pos.positionSide === "SHORT" ? "SHORT" : "LONG",
                stopLoss: repairSl,
                takeProfit: repairTp,
              });
              slVerified = slVerified || repaired.stopLossVerified;
              tpVerified = tpVerified || repaired.takeProfitVerified;
              if (repaired.stopLossOrderId) slId = repaired.stopLossOrderId;
              if (repaired.takeProfitOrderId) tpId = repaired.takeProfitOrderId;
            }

            if (now - lastAdjAt >= 90_000 && !ktDeadline.signal.aborted) {
              const bars = await binanceClient
                .getFuturesKlines(pos.symbol, "1h", 75, creds.environment, {
                  timeoutMs: 3_500,
                  maxRetries: 0,
                  signal: ktDeadline.signal,
                })
                .catch(() => []);
              if (bars.length >= 25) {
                const snap = buildTechnicalSnapshot(pos.symbol, bars, 0, pos.notional);
                const adj = evaluateKeepTrackingAdjustment({
                  positionSide: pos.positionSide === "SHORT" ? "SHORT" : "LONG",
                  entryPrice: pos.entryPrice,
                  currentPrice: pos.markPrice || snap.lastPrice,
                  currentStopLoss: sl,
                  currentTakeProfit: tp,
                  snap,
                });
                if (adj.action !== "HOLD" && adj.newStopLoss) {
                  const updated = await binanceClient.updateFuturesProtection(creds.apiKey, creds.apiSecret, creds.environment, {
                    symbol: pos.symbol,
                    positionSide: pos.positionSide === "SHORT" ? "SHORT" : "LONG",
                    stopLoss: adj.newStopLoss,
                    takeProfit: adj.action === "ADJUST_SL_AND_TP" ? adj.newTakeProfit : undefined,
                  });
                  lastAdjAt = now;
                  if (updated.stopLoss) sl = updated.stopLoss;
                  if (updated.stopLossOrderId) slId = updated.stopLossOrderId;
                  slVerified = updated.stopLossVerified || slVerified;
                  await vault.pushNotification(uid, {
                    id: `kt-${pos.symbol}-${now}`,
                    category: "KEEP_TRACKING",
                    title: `KEEP TRACKING ${pos.symbol} (${pos.positionSide})`,
                    body: `${adj.ruleTag}: ${adj.reason}`,
                    symbol: pos.symbol,
                    createdAtMs: now,
                  });
                }
              }
            }
          } catch {
            // Continue monitoring remaining positions on transient error
          }

          const absQty = Math.abs(pos.positionAmt);
          const margin = pos.isolatedMargin > 0 ? pos.isolatedMargin : pos.notional / Math.max(1, pos.leverage);
          return {
            key,
            symbol: pos.symbol,
            positionSide: pos.positionSide === "SHORT" ? "SHORT" : "LONG",
            leverage: pos.leverage,
            mode,
            openedAtMs: existing?.openedAtMs || now,
            entryPrice: pos.entryPrice || existing?.entryPrice || 0,
            lastMarkPrice: pos.markPrice || pos.entryPrice,
            quantity: absQty,
            notionalUsdt: pos.notional,
            initialMarginUsdt: margin,
            lastUnrealizedPnlUsdt: pos.unrealizedProfit,
            liquidationPrice: pos.liquidationPrice,
            stopLoss: sl,
            takeProfit: tp,
            stopLossOrderId: slId,
            takeProfitOrderId: tpId,
            stopLossVerified: slVerified,
            takeProfitVerified: tpVerified,
            lastAdjustmentAtMs: lastAdjAt,
          };
        },
        ktDeadline.signal
      );

      const nextTracked: StoredTrackedPosition[] = [];
      for (const r of trackedResults) {
        if (r.status === "fulfilled") nextTracked.push(r.value);
      }

      for (const prev of prevTracked) {
        if (activeKeys.has(prev.key)) continue;
        const trades = await binanceClient
          .getFuturesTrades(creds.apiKey, creds.apiSecret, creds.environment, prev.symbol, 15)
          .catch(() => []);
        const recent = trades.filter((t) => t.time >= prev.openedAtMs - 10_000);
        const latest = recent[recent.length - 1];
        const exitPx = latest?.price || prev.lastMarkPrice || prev.entryPrice;
        const isShort = prev.positionSide === "SHORT";
        const gross =
          prev.entryPrice > 0 && exitPx > 0
            ? isShort
              ? (prev.entryPrice - exitPx) * prev.quantity
              : (exitPx - prev.entryPrice) * prev.quantity
            : prev.lastUnrealizedPnlUsdt;
        const fees =
          recent.reduce((sum, t) => sum + (t.commission || 0), 0) ||
          (prev.entryPrice + exitPx) * prev.quantity * 0.0004;
        const netPnl = gross - fees;
        const roePct = (netPnl / Math.max(0.01, prev.initialMarginUsdt)) * 100;
        const closingReason =
          prev.liquidationPrice > 0 &&
          ((isShort && exitPx >= prev.liquidationPrice) || (!isShort && exitPx <= prev.liquidationPrice))
            ? "Exchange Liquidation Triggered"
            : prev.stopLoss > 0 &&
              ((isShort && exitPx >= prev.stopLoss * 0.999) || (!isShort && exitPx <= prev.stopLoss * 1.001))
            ? "Exchange Stop-Loss Triggered"
            : prev.takeProfit > 0 &&
              ((isShort && exitPx <= prev.takeProfit * 1.001) || (!isShort && exitPx >= prev.takeProfit * 0.999))
            ? "Exchange Take-Profit Reached"
            : "Exchange Position Closed";

        const sign = netPnl >= 0 ? "+" : "";
        const durationMs = Math.max(1000, now - prev.openedAtMs);
        const totalSecs = Math.floor(durationMs / 1000);
        const durMins = Math.floor(totalSecs / 60);
        const durSecs = totalSecs % 60;
        const durationLabel = durMins >= 60
          ? `${Math.floor(durMins / 60)}h ${durMins % 60}m`
          : durMins > 0
          ? `${durMins}m ${durSecs}s`
          : `${durSecs}s`;
        const notif: StoredNotificationEvent = {
          id: `close-${prev.key}-${now}`,
          category: "TRADE_CLOSE",
          title: `Closed ${prev.symbol} ${prev.positionSide} (${sign}${netPnl.toFixed(2)} USDT)`,
          body: `${closingReason} | Entry ${prev.entryPrice.toFixed(4)} -> Exit ${exitPx.toFixed(4)} | Fees ${fees.toFixed(4)} USDT | Net ${sign}${netPnl.toFixed(4)} (${sign}${roePct.toFixed(2)}%) | Duration ${durationLabel}`,
          symbol: prev.symbol,
          createdAtMs: now,
          tradeClose: {
            symbol: prev.symbol,
            positionSide: prev.positionSide,
            leverage: prev.leverage,
            mode: prev.mode,
            entryPrice: prev.entryPrice,
            exitPrice: exitPx,
            quantity: prev.quantity,
            netPnlUsdt: Number(netPnl.toFixed(4)),
            roePct: Number(roePct.toFixed(2)),
            totalFeesUsdt: Number(fees.toFixed(4)),
            durationMs,
            closingReason,
          },
        };
        await vault.pushNotification(uid, notif);
        await vault.saveClosedTrade(uid, {
          id: notif.id,
          symbol: prev.symbol,
          positionSide: prev.positionSide,
          mode: prev.mode,
          leverage: prev.leverage,
          quantity: prev.quantity,
          entryPrice: prev.entryPrice,
          exitPrice: exitPx,
          grossPnlUsdt: Number(gross.toFixed(4)),
          feeUsdt: Number(fees.toFixed(4)),
          netPnlUsdt: Number(netPnl.toFixed(4)),
          roePct: Number(roePct.toFixed(2)),
          durationMs,
          closingReason,
          openedAtMs: prev.openedAtMs,
          closedAtMs: now,
        });
      }

      await vault.saveTrackedPositions(uid, nextTracked);
      runtime.openPositionsCount = nextTracked.length;
    } catch {
      // Non-fatal in cron Keep Tracking
    } finally {
      ktDeadline.cleanup();
    }
  }

  // --- PASS 2: AUTONOMOUS AI MARKET SCAN & ORDER EXECUTION (only when engine RUNNING) ---
  if (runtime.status !== "RUNNING") {
    return;
  }
  const cronGateway = new MultiProviderAiGateway(env);
  if (!cronGateway.hasAnyConfiguredProvider()) {
    return;
  }

  const envMode: BinanceEnvironment = mode === "TESTNET" ? "TESTNET" : "MAINNET";
  if (mode !== "PAPER" && (!creds || creds.environment !== envMode)) {
    return;
  }

  const cronStartMs = Date.now();
  const cronDeadline = linkAbortSignals(20_000);
  try {
    const requestedSymbols = config.watchlistPairs
      .map((s) => validateSymbol(s))
      .filter((v, i, a) => a.indexOf(v) === i)
      .slice(0, 15);
    const cronScannerCategory = normalizeScannerCategory(config.scannerCategory, config.scanAllMarkets);
    const cronScanBroad = cronScannerCategory !== "FAV";
    if (!cronScanBroad && requestedSymbols.length === 0) {
      const emptyMsg = "NO_WATCHLIST_MARKETS: Watchlist is empty. Star at least one USD-M Futures pair in Favorites.";
      runtime.lastActionSummary = emptyMsg.slice(0, 260);
      runtime.lastRankedSelection = {
        totalMarketsAnalyzed: 0,
        deepAnalyzedCount: 0,
        validLongCount: 0,
        validShortCount: 0,
        rejectedCount: 0,
        executionStatus: "NO_WATCHLIST_MARKETS",
        selectedSymbol: null,
        selectedDirection: null,
        selectedReason: emptyMsg,
        scannerCategory: cronScannerCategory,
        diagnosis: {
          source: "MARKET_DATA",
          code: "WATCHLIST_EMPTY",
          title: "Watchlist Favorites Empty",
          explanation: emptyMsg,
          remediation: "Star at least one USD-M Futures symbol in Markets or switch scanner filter to ALL / HOT.",
          timestampMs: now,
        },
        candidates: [],
      };
      runtime.cycleCount += 1;
      runtime.lastCycleTimestampMs = now;
      await vault.saveEngineRuntime(runtime);
      return;
    }

    const [tickersRes, fundingRes, filtersRes, acctRes, tracked] = await Promise.all([
      binanceClient.getFutures24hTickers(cronScanBroad ? [] : requestedSymbols, envMode, {
        timeoutMs: 5_000,
        maxRetries: 0,
        maxHosts: 2,
        signal: cronDeadline.signal,
      }),
      binanceClient
        .getFuturesFundingRates([], envMode, { timeoutMs: 4_000, maxRetries: 0, signal: cronDeadline.signal })
        .catch(() => []),
      binanceClient
        .getAllFuturesSymbolFiltersMap(envMode, false, { timeoutMs: 5_000, maxRetries: 0, signal: cronDeadline.signal })
        .catch(() => new Map()),
      creds && mode !== "PAPER"
        ? binanceClient
            .getFuturesAccount(creds.apiKey, creds.apiSecret, creds.environment, {
              timeoutMs: 4_500,
              maxRetries: 0,
              signal: cronDeadline.signal,
            })
            .catch(() => null)
        : Promise.resolve(null),
      vault.getTrackedPositions(uid),
    ]);

    const reqSet = new Set(requestedSymbols);
    const allTickers = cronScanBroad
      ? tickersRes
      : tickersRes.filter((t) => reqSet.has(t.symbol.toUpperCase()));
    const fundingMap = new Map(fundingRes.map((f) => [f.symbol, f.fundingRatePct]));
    const tickerBySym = new Map(allTickers.map((t) => [t.symbol, t]));
    const rankedLiquid = filterTickersByScannerCategory(
      allTickers,
      cronScannerCategory,
      requestedSymbols,
      10_000_000,
      envMode === "TESTNET"
    );

    const openSymbols = tracked.map((p) => p.symbol);
    let liveAvailBalance: number | undefined;
    if (acctRes) {
      liveAvailBalance = acctRes.availableBalance;
      for (const p of acctRes.positions) {
        if (!openSymbols.includes(p.symbol)) openSymbols.push(p.symbol);
      }
    }
    const effectiveAvailForCheck =
      liveAvailBalance !== undefined && liveAvailBalance >= 0
        ? config.allocatedCapitalUsdt > 0
          ? Math.min(config.allocatedCapitalUsdt, liveAvailBalance)
          : liveAvailBalance
        : config.allocatedCapitalUsdt;
    const effectiveUsedMargin = mode !== "PAPER" && liveAvailBalance !== undefined ? 0 : runtime.allocatedUsedUsdt;

    const cronNoLeverage = Boolean(config.noLeverageMode);
    const cronEffectiveLev = cronNoLeverage ? 1 : Math.min(20, Math.max(1, Math.round(config.futuresLeverage || 5)));

    const pool = cronScanBroad
      ? selectBroadScanPool(
          rankedLiquid.length > 0 ? rankedLiquid : allTickers,
          filtersRes,
          {
            availableUsdt: effectiveAvailForCheck,
            usedMarginUsdt: effectiveUsedMargin,
            configuredLeverage: cronEffectiveLev,
            noLeverageMode: cronNoLeverage,
            maxRiskPerTradePct: config.maxRiskPerTradePct,
            maxExposurePct: config.maxExposurePct,
            openSymbols,
          },
          24,
          cronScannerCategory
        )
      : rankedLiquid.slice(0, 15);

    const klines1hMap = new Map<string, OHLCVCandle[]>();
    const kline1hResults = await mapWithConcurrency(
      pool,
      4,
      async (t) => {
        const bars = await binanceClient.getFuturesKlines(t.symbol, "1h", 80, envMode, {
          timeoutMs: 3_500,
          maxRetries: 0,
          maxHosts: 2,
          signal: cronDeadline.signal,
        });
        if (bars.length < 20) return null;
        klines1hMap.set(t.symbol, bars);
        return buildTechnicalSnapshot(
          t.symbol,
          bars,
          t.priceChangePercent,
          t.quoteVolume,
          "NEUTRAL",
          fundingMap.get(t.symbol) ?? 0
        );
      },
      cronDeadline.signal
    );
    const prelimSnapshots = kline1hResults
      .filter((r): r is { status: "fulfilled"; value: TechnicalSnapshot } => r.status === "fulfilled" && r.value !== null)
      .map((r) => r.value);

    if (prelimSnapshots.length === 0) return;

    const eligCfg = {
      availableUsdt: effectiveAvailForCheck,
      usedMarginUsdt: effectiveUsedMargin,
      configuredLeverage: cronEffectiveLev,
      noLeverageMode: cronNoLeverage,
      maxRiskPerTradePct: config.maxRiskPerTradePct,
      maxExposurePct: config.maxExposurePct,
      openSymbols,
    };
    const filtersMap = filtersRes;
    const prelimEligibility = evaluateMarketEligibilityBatch(
      snapshotsToEligibilityInputs(prelimSnapshots, filtersMap),
      eligCfg,
      now
    );
    const prelimEligibleSet = new Set(prelimEligibility.results.filter((r) => r.eligible).map((r) => r.symbol));
    const sortedByTech = [...prelimSnapshots].sort((a, b) => Math.abs(b.quantScore) - Math.abs(a.quantScore));
    const topBullHtf = sortedByTech.filter((s) => s.quantScore > 0).slice(0, 3);
    const topBearHtf = sortedByTech.filter((s) => s.quantScore < 0).slice(0, 3);
    const htfTargets: TechnicalSnapshot[] = [];
    const htfSeen = new Set<string>();
    for (const s of [...topBullHtf, ...topBearHtf, ...sortedByTech]) {
      if (htfTargets.length >= 8) break;
      const symKey = s.symbol.toUpperCase();
      if (!htfSeen.has(symKey) && (htfTargets.length < 6 || prelimEligibleSet.has(symKey))) {
        htfSeen.add(symKey);
        htfTargets.push(s);
      }
    }

    const htfBiasBySym = new Map<string, "BULLISH" | "BEARISH" | "NEUTRAL">();
    const htfEnrichedMap = new Map<string, TechnicalSnapshot>();
    if (20_000 - (Date.now() - cronStartMs) >= 4_500 && !cronDeadline.signal.aborted && htfTargets.length > 0) {
      const htfResults = await mapWithConcurrency(
        htfTargets,
        4,
        async (s) => {
          const t = tickerBySym.get(s.symbol);
          const k1 = klines1hMap.get(s.symbol) || [];
          const k4 = await binanceClient
            .getFuturesKlines(s.symbol, "4h", 60, envMode, {
              timeoutMs: 3_000,
              maxRetries: 0,
              maxHosts: 2,
              signal: cronDeadline.signal,
            })
            .catch(() => []);
          const htfBias = k4.length >= 25 ? buildTechnicalSnapshot(s.symbol, k4, s.change24hPct, s.quoteVolume24h).trendBias : "NEUTRAL";
          htfBiasBySym.set(s.symbol.toUpperCase(), htfBias);
          return buildTechnicalSnapshot(
            s.symbol,
            k1,
            t?.priceChangePercent ?? s.change24hPct,
            t?.quoteVolume ?? s.quoteVolume24h,
            htfBias,
            fundingMap.get(s.symbol) ?? 0
          );
        },
        cronDeadline.signal
      );
      for (const r of htfResults) {
        if (r.status === "fulfilled" && r.value) {
          htfEnrichedMap.set(r.value.symbol.toUpperCase(), r.value);
        }
      }
    }

    const allEnrichedPrelim = prelimSnapshots.map(
      (s) => htfEnrichedMap.get(s.symbol.toUpperCase()) ?? {
        ...s,
        htfTrendBias: htfBiasBySym.get(s.symbol.toUpperCase()) ?? s.htfTrendBias,
      }
    );
    const eligibilityReport = evaluateMarketEligibilityBatch(
      snapshotsToEligibilityInputs(allEnrichedPrelim, filtersMap),
      eligCfg,
      now
    );
    runtime.lastEligibilityReport = eligibilityReport as unknown as Record<string, unknown>;
    const eligibleSet = new Set(eligibilityReport.results.filter((r) => r.eligible).map((r) => r.symbol));
    const eligibleSnaps = allEnrichedPrelim
      .filter((s) => eligibleSet.has(s.symbol.toUpperCase()))
      .sort((a, b) => Math.abs(b.quantScore) - Math.abs(a.quantScore));

    const rejectedForEligibility = eligibilityReport.results
      .filter((r) => !r.eligible)
      .map((r) => r.rejectionReason);

    let aiDecisions: AiDecision[] = [];
    let modelUsed = "eligibility-guard";
    let providerUsed = "NONE";
    if (eligibleSnaps.length > 0) {
      const remainingForAi = Math.max(4_000, 20_000 - (Date.now() - cronStartMs) - 1_000);
      const telemetryBefore = await vault.getAiTelemetry(uid);
      try {
        const aiRes = await cronGateway.analyzeMarketsRanked(
          {
            snapshots: eligibleSnaps,
            allocatedCapitalUsdt: effectiveAvailForCheck,
            usedCapitalUsdt: effectiveUsedMargin,
            openPositionSymbols: openSymbols,
            recentPerformanceSummary: `USD-M Futures Daily PnL: ${runtime.dailyPnlUsdt.toFixed(2)} USDT`,
            minConfidence: config.minConfidence,
            minRiskRewardRatio: config.minRiskRewardRatio,
            allowNoTrade: config.allowNoTrade,
            futuresLeverage: cronEffectiveLev,
            noLeverageMode: cronNoLeverage,
            scannedMarketsCount: allTickers.length,
            strategyRules: config.strategyRules,
            rejectedForEligibility,
            deadlineMs: remainingForAi,
            signal: cronDeadline.signal,
          },
          {
            preferredProvider: config.preferredProvider,
            modelId: config.preferredModel,
            allowProviderFailover: config.allowProviderFailover,
            telemetry: telemetryBefore,
          }
        );
        await vault.recordAiGatewayTelemetry(uid, aiRes.meta.attempts);
        aiDecisions = cronScanBroad
          ? aiRes.decisions
          : aiRes.decisions.filter((d) => reqSet.has(d.symbol.toUpperCase()));
        providerUsed = aiRes.meta.providerUsed;
        modelUsed = `${aiRes.meta.providerUsed}:${aiRes.meta.resolvedModel}`;
      } catch (aiErr) {
        if (aiErr instanceof AiGatewayFailureError) {
          await vault.recordAiGatewayTelemetry(uid, aiErr.attempts);
        }
        throw aiErr;
      }
    }

    const ranked = evaluateRankedCandidatesPipeline({
      totalMarketsAnalyzed: allTickers.length,
      allSnapshots: allEnrichedPrelim,
      aiDecisions,
      filtersMap,
      eligibilityReport,
      eligibilityCfg: eligCfg,
      strategyRules: config.strategyRules,
      klines1hMap,
      riskEngine,
      riskConfigBase: {
        allocatedCapitalUsdt: config.allocatedCapitalUsdt,
        tradingMode: mode,
        liveModeUnlocked: config.liveModeUnlocked,
        marketCategory: "FUTURES",
        futuresLeverage: cronEffectiveLev,
        noLeverageMode: cronNoLeverage,
        maxRiskPerTradePct: config.maxRiskPerTradePct,
        maxDailyLossPct: config.maxDailyLossPct,
        maxOpenPositions: config.maxOpenPositions,
        maxExposurePct: config.maxExposurePct,
        minRiskRewardRatio: config.minRiskRewardRatio,
        liveAvailableBalanceUsdt: liveAvailBalance,
      },
      runtimeSnapshot: {
        status: runtime.status,
        allocatedUsedUsdt: effectiveUsedMargin,
        dailyPnlUsdt: runtime.dailyPnlUsdt,
        openPositionsCount: openSymbols.length,
        openSymbols,
        recentOrderTimestampsMs: runtime.recentOrderTimestampsMs || {},
      },
      minConfidence: config.minConfidence,
      minRiskRewardRatio: config.minRiskRewardRatio,
      futuresLeverage: cronEffectiveLev,
      noLeverageMode: cronNoLeverage,
      scannerCategory: cronScannerCategory,
      watchlistPairs: requestedSymbols,
      nowMs: now,
    });

    runtime.lastRankedSelection = ranked.report as unknown as Record<string, unknown>;
    runtime.cycleCount += 1;
    runtime.lastCycleTimestampMs = now;

    if (!ranked.selectedCandidate || !ranked.selectedValidation.approved) {
      const summary =
        eligibleSnaps.length === 0
          ? eligibilityReport.summaryReason
          : `Evaluated ${ranked.report.deepAnalyzedCount} candidates (${ranked.report.validLongCount}L/${ranked.report.validShortCount}S, ${ranked.report.rejectedCount} rejected): ${ranked.selectedValidation.reason}`;
      runtime.lastActionSummary = summary.slice(0, 260);
      if (eligibleSnaps.length === 0 || ranked.selectedValidation.reason.includes("INSUFFICIENT BALANCE")) {
        await vault.pushNotification(uid, {
          id: `elig-skip-${now}`,
          category: "ORDER",
          title: "INSUFFICIENT BALANCE — TRADE SKIPPED",
          body: summary.slice(0, 400),
          symbol: eligibilityReport.cheapestOverallSymbol || prelimSnapshots[0]?.symbol || "USDT",
          createdAtMs: now,
        });
      }
      await vault.saveEngineRuntime(runtime);
      return;
    }

    const executionQueue: RankedCandidateEvaluation[] = [
      ranked.selectedCandidate,
      ...ranked.report.candidates.filter(
        (c) => c.status === "STANDBY_VALID" && c.symbol !== ranked.selectedCandidate?.symbol
      ),
    ];

    let executedCandidate: RankedCandidateEvaluation | null = null;
    for (const cand of executionQueue) {
      const f = filtersMap.get(cand.symbol.toUpperCase());
      const symMinNotional = f?.minNotional ?? 5.0;
      const symMinQty = f?.minQty ?? 0.0;
      const symStepSize = f?.stepSize ?? 0.0;
      const candDecision: AiDecision = {
        action: cand.direction,
        symbol: cand.symbol,
        confidence: cand.confidence,
        entryPrice: cand.entryPrice,
        stopLoss: cand.stopLoss,
        takeProfit: cand.takeProfit,
        positionFraction: cand.positionFraction,
        setupType: cand.setupType,
        recommendedLeverage: cronNoLeverage ? 1 : cand.recommendedLeverage,
        technicalSummary: cand.technicalSummary,
        reasoning: cand.reasoning,
        rejectedPairs: [],
      };
      const candValidation = riskEngine.validateProposal(
        candDecision,
        {
          allocatedCapitalUsdt: config.allocatedCapitalUsdt,
          tradingMode: mode,
          liveModeUnlocked: config.liveModeUnlocked,
          marketCategory: "FUTURES",
          futuresLeverage: cronEffectiveLev,
          noLeverageMode: cronNoLeverage,
          maxRiskPerTradePct: config.maxRiskPerTradePct,
          maxDailyLossPct: config.maxDailyLossPct,
          maxOpenPositions: config.maxOpenPositions,
          maxExposurePct: config.maxExposurePct,
          minRiskRewardRatio: config.minRiskRewardRatio,
          minNotionalUsdt: symMinNotional,
          minQty: symMinQty,
          stepSize: symStepSize,
          liveAvailableBalanceUsdt: liveAvailBalance,
        },
        {
          status: runtime.status,
          allocatedUsedUsdt: effectiveUsedMargin,
          dailyPnlUsdt: runtime.dailyPnlUsdt,
          openPositionsCount: openSymbols.length,
          openSymbols,
          recentOrderTimestampsMs: runtime.recentOrderTimestampsMs || {},
        },
        now
      );
      if (!candValidation.approved) {
        cand.status = "REJECTED_RISK";
        cand.rejectionReason = candValidation.reason;
        continue;
      }

      const posSide: "LONG" | "SHORT" = cand.direction === "SHORT" ? "SHORT" : "LONG";
      const orderSide: "BUY" | "SELL" = posSide === "SHORT" ? "SELL" : "BUY";

      if (mode !== "PAPER" && creds) {
        const cronClientOrderId = resolveClientOrderId(
          undefined,
          `cron:${uid}:${cand.symbol}:${posSide}:${Math.floor(now / 60_000)}`,
          "NMCR"
        );
        const reservation = await vault.acquireExposureReservation(
          uid,
          cronClientOrderId,
          candValidation.computedOrderNotionalUsdt
        );
        if (!reservation.approved) {
          cand.status = "REJECTED_RISK";
          cand.rejectionReason = reservation.reason;
          continue;
        }
        try {
          const placed = await binanceClient.placeFuturesOrder(creds.apiKey, creds.apiSecret, creds.environment, {
            symbol: cand.symbol,
            side: orderSide,
            type: "MARKET",
            quantity: candValidation.computedQuantity,
            stopLoss: cand.stopLoss,
            takeProfit: cand.takeProfit,
            leverage: candValidation.effectiveLeverage,
            noLeverageMode: cronNoLeverage,
            marginType: config.futuresMarginType,
            positionSide: posSide,
            newClientOrderId: cronClientOrderId,
            requireStopLoss: true,
          });
          await vault.releaseExposureReservation(uid, cronClientOrderId);
          await vault.saveDiagnosticExecutionState({
            userId: uid,
            orderExecutionReady: placed.executedQty > 0,
            stopLossVerified: Boolean(placed.stopLossVerified || placed.stopLossOrderId),
            takeProfitVerified: Boolean(placed.takeProfitVerified || placed.takeProfitOrderId),
            lastOrderId: placed.orderId,
            lastOrderSymbol: cand.symbol,
            lastOrderCheckAtMs: now,
            lastFailureComponent: placed.bracketWarning ? "BINANCE_BRACKET_SL_TP" : undefined,
            lastErrorMessage: placed.bracketWarning,
          });

          const trackedPos: StoredTrackedPosition = {
            key: `${cand.symbol}_${posSide}`,
            symbol: cand.symbol,
            positionSide: posSide,
            leverage: candValidation.effectiveLeverage,
            mode,
            openedAtMs: now,
            entryPrice: placed.avgFillPrice || cand.entryPrice,
            lastMarkPrice: placed.avgFillPrice || cand.entryPrice,
            quantity: placed.executedQty,
            notionalUsdt: placed.cummulativeQuoteQty || candValidation.computedOrderNotionalUsdt,
            initialMarginUsdt:
              (placed.cummulativeQuoteQty || candValidation.computedOrderNotionalUsdt) /
              candValidation.effectiveLeverage,
            lastUnrealizedPnlUsdt: 0,
            liquidationPrice: 0,
            stopLoss: cand.stopLoss,
            takeProfit: cand.takeProfit,
            stopLossOrderId: placed.stopLossOrderId,
            takeProfitOrderId: placed.takeProfitOrderId,
            stopLossVerified: Boolean(placed.stopLossVerified),
            takeProfitVerified: Boolean(placed.takeProfitVerified),
            lastAdjustmentAtMs: now,
          };
          await vault.saveTrackedPositions(uid, [trackedPos, ...tracked.filter((t) => t.key !== trackedPos.key)]);
          runtime.recentOrderTimestampsMs = {
            ...(runtime.recentOrderTimestampsMs || {}),
            [cand.symbol]: now,
          };
          runtime.openPositionsCount = openSymbols.length + 1;
          runtime.lastActionSummary = `Cron ${mode} #${cand.rank} ${posSide} ${candValidation.effectiveLeverage}x ${cand.symbol} (ID ${placed.orderId}) via ${modelUsed}`;
          await vault.pushNotification(uid, {
            id: `cron-ord-${placed.orderId}-${now}`,
            category: "ORDER",
            title: `Autonomous ${mode} ${posSide} ${candValidation.effectiveLeverage}x: ${cand.symbol}`,
            body: `Rank #${cand.rank} | Fill ${(placed.avgFillPrice || cand.entryPrice).toFixed(4)} | Qty ${placed.executedQty} | SL=${placed.stopLossVerified ? "YES" : "NO"} TP=${placed.takeProfitVerified ? "YES" : "NO"}`,
            symbol: cand.symbol,
            createdAtMs: now,
            tradeOpen: {
              symbol: cand.symbol,
              positionSide: posSide,
              leverage: candValidation.effectiveLeverage,
              mode,
              entryPrice: placed.avgFillPrice || cand.entryPrice,
              quantity: placed.executedQty,
              stopLoss: cand.stopLoss,
              takeProfit: cand.takeProfit,
              orderId: placed.orderId,
              stopLossVerified: Boolean(placed.stopLossVerified),
              takeProfitVerified: Boolean(placed.takeProfitVerified),
            },
          });
          cand.status = "EXECUTED";
          executedCandidate = cand;
          break;
        } catch (execErr) {
          await vault.releaseExposureReservation(uid, cronClientOrderId).catch(() => undefined);
          const info = extractBinanceErrorDetails(execErr);
          if (info.wafBlocked || info.geoRestricted || info.binanceCode === -2015 || info.responseStatus === 401 || info.responseStatus === 403) {
            throw execErr;
          }
          cand.status = "REJECTED_RISK";
          cand.rejectionReason = `Order failed on ${cand.symbol}: ${info.message}`;
          continue;
        }
      } else {
        runtime.recentOrderTimestampsMs = {
          ...(runtime.recentOrderTimestampsMs || {}),
          [cand.symbol]: now,
        };
        runtime.lastActionSummary = `Cron PAPER #${cand.rank} ${posSide} ${candValidation.effectiveLeverage}x ${cand.symbol} @ ${cand.entryPrice} via ${modelUsed}`;
        cand.status = "EXECUTED";
        executedCandidate = cand;
        break;
      }
    }

    if (executedCandidate) {
      ranked.report.executionStatus = "EXECUTED";
      ranked.report.selectedSymbol = executedCandidate.symbol;
      ranked.report.selectedDirection = executedCandidate.direction;
      ranked.report.selectedReason = `Executed #${executedCandidate.rank} ${executedCandidate.symbol} ${executedCandidate.direction}`;
      ranked.report.rejectedCount = ranked.report.candidates.filter(
        (c) => c.status !== "SELECTED" && c.status !== "EXECUTED"
      ).length;
    } else {
      ranked.report.executionStatus = "ALL_CANDIDATES_REJECTED";
      ranked.report.selectedSymbol = null;
      ranked.report.selectedDirection = null;
      ranked.report.selectedReason = "All valid candidates failed order execution.";
      runtime.lastActionSummary = ranked.report.candidates
        .slice(0, 3)
        .map((c) => `${c.symbol}: ${c.rejectionReason}`)
        .join(" | ")
        .slice(0, 260);
    }
    runtime.lastRankedSelection = ranked.report as unknown as Record<string, unknown>;
    await vault.saveEngineRuntime(runtime);
  } catch (err) {
    const info = extractBinanceErrorDetails(err);
    await vault.saveDiagnosticExecutionState({
      userId: uid,
      orderExecutionReady: false,
      stopLossVerified: false,
      takeProfitVerified: false,
      lastOrderCheckAtMs: Date.now(),
      lastFailureComponent: info.component,
      lastHttpStatus: info.httpStatus,
      lastBinanceCode: info.binanceCode,
      lastErrorMessage: info.message,
    });
    runtime.lastActionSummary = `Cron warning (${info.component}): ${info.message}`.slice(0, 260);
    await vault.saveEngineRuntime(runtime);
  } finally {
    cronDeadline.cleanup();
  }
}

export default {
  async fetch(request: Request, env: WorkerEnv, _ctx: ExecutionContextLike): Promise<Response> {
    binanceClient.setGlobalExposureLimitsFromEnv(env);
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";
    const method = request.method.toUpperCase();

    if (!isOriginAllowed(request, env)) {
      console.warn("[NEMOTRADE][CORS] Rejected disallowed Origin", {
        path,
        origin: request.headers.get("Origin"),
      });
      return jsonResponse(request, env, 403, {
        error: "Origin not allowed by CORS policy.",
        component: "CLOUDFLARE_CORS",
      });
    }

    if (method === "OPTIONS") {
      return new Response(null, { status: 204, headers: buildSecurityHeaders(request, env) });
    }

    // Public Health Check
    if (method === "GET" && path === "/health") {
      const colo = (request as Request & { cf?: { colo?: string } }).cf?.colo || "EDGE";
      const healthGateway = new MultiProviderAiGateway(env);
      const providersConfigured = healthGateway.getConfiguredProviders();
      return jsonResponse(request, env, 200, {
        status: "ok",
        service: "nemotrade-ai-usd-m-futures-worker",
        market: "FUTURES",
        runtime: "cloudflare-workers-free",
        colo,
        model: GeminiAgentClient.sanitizeSupportedModel(env.GEMINI_MODEL || "gemini-4-hydrogen"),
        defaultAiProvider: healthGateway.defaultProviderMode(),
        aiProvidersConfigured: {
          groq: providersConfigured.GROQ,
          openrouter: providersConfigured.OPENROUTER,
          sambaNova: providersConfigured.SAMBANOVA,
          gemini: providersConfigured.GEMINI,
        },
        kvBound: Boolean(env.NEMOTRADE_KV),
        binanceSecretsConfigured: Boolean(env.BINANCE_API_KEY && env.BINANCE_API_SECRET),
        geminiConfigured: Boolean(env.GEMINI_API_KEY),
        workerTokenConfigured: Boolean((env.WORKER_ACCESS_TOKEN || "").trim()),
        appCheckEnforced: env.ENFORCE_APP_CHECK === "true",
        timestamp: new Date().toISOString(),
        serverTimestampMs: Date.now(),
      });
    }

    // Rate limiting by IP + bucket
    const clientIp = request.headers.get("CF-Connecting-IP") || "local";
    const isSensitiveMutation = method === "POST" || method === "DELETE";
    const limitResult = rateLimiter.check(
      `${clientIp}:${isSensitiveMutation ? "write" : "read"}`,
      isSensitiveMutation ? 30 : 120,
      60_000
    );
    if (!limitResult.allowed) {
      return jsonResponse(
        request,
        env,
        429,
        { error: "Rate limit exceeded. Slow down requests." },
        { "Retry-After": String(limitResult.retryAfterSec) }
      );
    }

    // Authenticate all /api/* routes
    let uid: string;
    try {
      const auth = await authenticateRequest(request, env);
      uid = auth.uid;
    } catch (err) {
      const detail = err instanceof Error ? err.message : "Authentication failed";
      console.warn("[NEMOTRADE][AUTH] Request rejected", {
        method,
        path,
        hasAuthorization: Boolean(request.headers.get("Authorization")),
        hasWorkerTokenHeader: Boolean(request.headers.get("X-Worker-Token")),
        hasAppCheckHeader: Boolean(request.headers.get("X-Firebase-AppCheck")),
        detail,
      });
      return jsonResponse(request, env, 401, {
        error: "Unauthorized",
        detail,
        component: "WORKER_AUTH",
        recommendedAction:
          "Verify Settings -> Worker Access Token matches Cloudflare WORKER_ACCESS_TOKEN secret (or re-sign in with Google).",
      });
    }

    const vault = new FreePlanStorageVault(env);
    await vault.registerActiveUser(uid);

    try {
      // --- Public Binance USD-M Futures Market Data Proxy ---
      if (method === "GET" && (path === "/api/v1/markets/tickers" || path === "/api/v1/markets/explorer")) {
        const rawSymbols = url.searchParams.get("symbols") || "";
        const symbols = rawSymbols
          ? rawSymbols
              .split(",")
              .map((s) => s.trim().toUpperCase())
              .filter((s) => /^[A-Z0-9]{4,16}$/.test(s))
              .slice(0, 100)
          : [];
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const allTickers = await binanceClient.getFutures24hTickers(symbols, binEnv);
        const search = (url.searchParams.get("search") || "").trim().toUpperCase();
        const filtered = search
          ? allTickers.filter((t) => t.symbol.includes(search))
          : allTickers;
        const offsetParam = Math.max(0, Number(url.searchParams.get("offset") || 0));
        const rawLimit = Number(url.searchParams.get("limit") || 0);
        const tickers =
          rawLimit > 0
            ? filtered.slice(offsetParam, offsetParam + Math.min(1000, Math.round(rawLimit)))
            : filtered;
        return jsonResponse(request, env, 200, {
          market: "FUTURES",
          contractType: "PERPETUAL",
          totalCount: allTickers.length,
          filteredCount: filtered.length,
          offset: offsetParam,
          limit: rawLimit > 0 ? rawLimit : filtered.length,
          serverTimestampMs: Date.now(),
          tickers,
        });
      }

      if (method === "GET" && path === "/api/v1/markets/symbols") {
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const symbols = await binanceClient.getTradableUsdtPerpetualSymbols(binEnv);
        return jsonResponse(request, env, 200, {
          market: "FUTURES",
          contractType: "PERPETUAL",
          status: "TRADING",
          quoteAsset: "USDT",
          totalCount: symbols.length,
          serverTimestampMs: Date.now(),
          symbols,
        });
      }

      if (method === "GET" && path === "/api/v1/markets/klines") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const interval = url.searchParams.get("interval") || "1h";
        const limit = Math.min(250, Math.max(20, Number(url.searchParams.get("limit") || 80)));
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const candles = await binanceClient.getFuturesKlines(symbol, interval, limit, binEnv);
        return jsonResponse(request, env, 200, { market: "FUTURES", symbol, interval, candles });
      }

      if (method === "GET" && path === "/api/v1/markets/depth") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const limit = Math.min(50, Math.max(5, Number(url.searchParams.get("limit") || 20)));
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const depth = await binanceClient.getFuturesOrderBook(symbol, limit, binEnv);
        return jsonResponse(request, env, 200, depth);
      }

      if (method === "GET" && path === "/api/v1/markets/trades") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const limit = Math.min(50, Math.max(5, Number(url.searchParams.get("limit") || 25)));
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const trades = await binanceClient.getFuturesRecentTrades(symbol, limit, binEnv);
        return jsonResponse(request, env, 200, { symbol, trades });
      }

      if (method === "GET" && path === "/api/v1/markets/funding") {
        const rawSymbols = url.searchParams.get("symbols") || "";
        const symbols = rawSymbols
          ? rawSymbols
              .split(",")
              .map((s) => s.trim().toUpperCase())
              .filter((s) => /^[A-Z0-9]{4,16}$/.test(s))
              .slice(0, 40)
          : [];
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const rates = await binanceClient.getFuturesFundingRates(symbols, binEnv);
        return jsonResponse(request, env, 200, { market: "FUTURES", rates });
      }

      // --- 10-Point Structured Diagnostics ---
      if (method === "GET" && (path === "/api/binance/diagnostics" || path === "/api/v1/diagnostics")) {
        const diagStartMs = Date.now();
        const diagDeadline = linkAbortSignals(14_500);
        try {
          const creds = await vault.getCredentials(uid);
          const requestedEnv = url.searchParams.get("env");
          const binEnv: BinanceEnvironment =
            requestedEnv === "TESTNET"
              ? "TESTNET"
              : requestedEnv === "MAINNET"
              ? "MAINNET"
              : creds?.environment || "MAINNET";

          const credCheckPromise = creds
            ? (async () => {
                try {
                  const ver = await binanceClient.verifyFuturesAccountAndPermissions(
                    creds.apiKey,
                    creds.apiSecret,
                    creds.environment,
                    { timeoutMs: 3_500, maxRetries: 0, maxHosts: 2, signal: diagDeadline.signal }
                  );
                  let hasLivePositions = false;
                  let liveHasSl = false;
                  let liveHasTp = false;
                  if (ver.futuresAccount.positions.length > 0) {
                    hasLivePositions = true;
                    const orders = await binanceClient
                      .getFuturesOpenOrders(creds.apiKey, creds.apiSecret, creds.environment)
                      .catch(() => []);
                    liveHasSl = orders.some(
                      (o) =>
                        o.type.toUpperCase().includes("STOP") &&
                        !o.type.toUpperCase().includes("TAKE_PROFIT")
                    );
                    liveHasTp = orders.some((o) => o.type.toUpperCase().includes("TAKE_PROFIT"));
                  }
                  return { ok: true as const, ver, hasLivePositions, liveHasSl, liveHasTp };
                } catch (err) {
                  return { ok: false as const, info: extractBinanceErrorDetails(err) };
                }
              })()
            : Promise.resolve(null);

          const diagGateway = new MultiProviderAiGateway(env);
          const aiProvidersConfigured = diagGateway.getConfiguredProviders();
          const hasNonGeminiProvider =
            aiProvidersConfigured.GROQ ||
            aiProvidersConfigured.OPENROUTER ||
            aiProvidersConfigured.SAMBANOVA;
          const [diagExec, engineCfg, engineRuntime, tracked, aiTelemetryBefore] = await Promise.all([
            vault.getDiagnosticExecutionState(uid),
            vault.getEngineConfig(uid),
            vault.getEngineRuntime(uid),
            vault.getTrackedPositions(uid),
            vault.getAiTelemetry(uid),
          ]);
          const effectiveGatewayMode = normalizeAiGatewayMode(
            engineCfg.preferredProvider || diagGateway.defaultProviderMode()
          );
          const effectiveFailover = engineCfg.allowProviderFailover ?? true;
          const parallelGatewayPromise =
            hasNonGeminiProvider && effectiveGatewayMode !== "GEMINI"
              ? diagGateway.testGatewayConnection({
                  preferredProvider: effectiveGatewayMode,
                  modelId: engineCfg.preferredModel || "",
                  allowProviderFailover: effectiveFailover,
                  telemetry: aiTelemetryBefore,
                  deadlineMs: 7_500,
                  signal: diagDeadline.signal,
                })
              : Promise.resolve(null);

          const [hosts, geminiCheck, credOutcome, initialGatewayTestRes] = await Promise.all([
            binanceClient.diagnoseConnectivity(binEnv, {
              timeoutMs: 4_000,
              signal: diagDeadline.signal,
            }),
            (async () => {
              const model = GeminiAgentClient.sanitizeSupportedModel(
                env.GEMINI_MODEL || "gemini-4-hydrogen"
              );
              const agent = new GeminiAgentClient(
                (env.GEMINI_API_KEY || "").trim(),
                (env.GEMINI_BASE_URL || "https://generativelanguage.googleapis.com/v1beta").trim(),
                model
              );
              return agent.testConnectivity({
                deadlineMs: 9_000,
                signal: diagDeadline.signal,
              });
            })(),
            credCheckPromise,
            parallelGatewayPromise,
          ]);

          let gatewayTestRes = initialGatewayTestRes;
          if (!gatewayTestRes && hasNonGeminiProvider && effectiveGatewayMode === "GEMINI" && !geminiCheck.ok && effectiveFailover) {
            gatewayTestRes = await diagGateway.testGatewayConnection({
              preferredProvider: "AUTO",
              allowProviderFailover: true,
              telemetry: aiTelemetryBefore,
              deadlineMs: 4_500,
              signal: diagDeadline.signal,
            });
          }

          const attemptsToRecord = [...(gatewayTestRes?.attempts || [])];
          if (aiProvidersConfigured.GEMINI && !attemptsToRecord.some((a) => a.provider === "GEMINI")) {
            attemptsToRecord.push({
              provider: "GEMINI",
              model: geminiCheck.modelUsed || GeminiAgentClient.sanitizeSupportedModel(env.GEMINI_MODEL || "gemini-4-hydrogen"),
              resolvedModel: geminiCheck.modelUsed || GeminiAgentClient.sanitizeSupportedModel(env.GEMINI_MODEL || "gemini-4-hydrogen"),
              ok: geminiCheck.ok,
              httpStatus: geminiCheck.ok ? 200 : geminiCheck.httpStatus || 502,
              latencyMs: geminiCheck.latencyMs || 0,
              promptTokens: 0,
              completionTokens: 0,
              totalTokens: 0,
              rateLimited: geminiCheck.httpStatus === 429,
              cooldownAppliedMs: geminiCheck.httpStatus === 429 ? 15_000 : 0,
              error: geminiCheck.ok ? "" : geminiCheck.message,
              timestampMs: Date.now(),
            });
          }
          const aiTelemetry =
            attemptsToRecord.length > 0
              ? await vault.recordAiGatewayTelemetry(uid, attemptsToRecord)
              : aiTelemetryBefore;
          const gatewayReadiness = summarizeGatewayReadiness(
            diagGateway,
            aiTelemetry,
            effectiveGatewayMode,
            engineCfg.preferredModel,
            effectiveFailover,
            gatewayTestRes && gatewayTestRes.ok
              ? {
                  requestedProvider: effectiveGatewayMode,
                  requestedModel: engineCfg.preferredModel || "",
                  providerUsed: gatewayTestRes.providerUsed,
                  modelUsed: gatewayTestRes.modelUsed,
                  resolvedModel: gatewayTestRes.resolvedModel,
                  failoverOccurred:
                    gatewayTestRes.failoverOccurred ||
                    (effectiveGatewayMode !== "AUTO" && effectiveGatewayMode !== gatewayTestRes.providerUsed),
                  attempts: attemptsToRecord,
                }
              : null
          );

          const anyGeo451 = hosts.some((h) => h.geoRestricted451);
          const anyWaf403 = hosts.some((h) => h.httpStatus === 403);
          const tradingReachable = hosts.some((h) => h.ok);

          let authOk = false;
          let futuresEnabled = false;
          let balanceOk = false;
          let authHttp = 0;
          let authCode: number | null = null;
          let authMessage = "No Binance USD-M Futures API credentials configured.";
          let authAction = "Link your Binance USD-M Futures API Key & Secret in Binance Connection.";
          let availBalance = 0;
          let hasLivePositions = false;
          let liveHasSl = false;
          let liveHasTp = false;

          if (credOutcome && credOutcome.ok) {
            const ver = credOutcome.ver;
            authOk = ver.restrictions.withdrawalsDisabled;
            futuresEnabled = ver.restrictions.futuresEnabled && ver.restrictions.withdrawalsDisabled;
            balanceOk = ver.canTrade;
            availBalance = ver.futuresAccount.availableBalance;
            authHttp = 200;
            authMessage = `Authenticated ${creds?.environment} • Futures=${futuresEnabled ? "ENABLED" : "DISABLED"} • Avail $${availBalance.toFixed(2)} USDT`;
            authAction = futuresEnabled
              ? "Ready"
              : ver.restrictions.futuresRestrictionReason ||
                "Enable Futures permission in Binance API settings.";
            hasLivePositions = credOutcome.hasLivePositions;
            liveHasSl = credOutcome.liveHasSl;
            liveHasTp = credOutcome.liveHasTp;
          } else if (credOutcome && !credOutcome.ok) {
            const info = credOutcome.info;
            authHttp = info.httpStatus;
            authCode = info.binanceCode;
            authMessage = info.message;
            authAction =
              info.recommendedAction ||
              "Check API key, permissions, and Cloudflare Edge WAF status.";
          }

          const slOk = hasLivePositions ? liveHasSl : diagExec.stopLossVerified;
          const tpOk = hasLivePositions ? liveHasTp : diagExec.takeProfitVerified;
          const colo = (request as Request & { cf?: { colo?: string; country?: string } }).cf?.colo || "EDGE";
          const country = (request as Request & { cf?: { colo?: string; country?: string } }).cf?.country || "CLOUDFLARE";
          const diagLatencyMs = Date.now() - diagStartMs;

          const geminiAction = geminiCheck.ok
            ? "Ready"
            : gatewayReadiness.gatewayOk
            ? `Gemini HTTP ${geminiCheck.httpStatus || 504}. Active AI Gateway automatically switched to ${gatewayReadiness.activeProvider} (${gatewayReadiness.activeModel}).`
            : geminiCheck.component === "GEMINI_API_KEY_MISSING"
            ? "Add GEMINI_API_KEY secret in Cloudflare Worker Dashboard -> Variables & Secrets."
            : geminiCheck.httpStatus === 503 || geminiCheck.httpStatus === 429
            ? "Gemini upstream high demand / rate limit — retry diagnostics or use Multi-Provider AI Gateway."
            : "Verify GEMINI_API_KEY and GEMINI_MODEL in Cloudflare Worker Secrets.";

          const checks: DiagnosticCheckItem[] = [
            {
              key: "GEMINI_CONNECTED",
              label: "GEMINI_CONNECTED",
              ok: geminiCheck.ok,
              status: geminiCheck.ok ? "PASS" : "FAIL",
              component: geminiCheck.component || "GEMINI_AI_ENGINE",
              httpStatus: geminiCheck.ok ? 200 : geminiCheck.httpStatus || 502,
              binanceCode: null,
              message: geminiCheck.ok
                ? geminiCheck.message
                : gatewayReadiness.gatewayOk
                ? `${geminiCheck.message} • Failover Active: ${gatewayReadiness.activeProvider} (${gatewayReadiness.activeModel})`
                : geminiCheck.message,
              recommendedAction: geminiAction,
            },
            {
              key: "CLOUDFLARE_CONNECTED",
              label: "CLOUDFLARE_CONNECTED",
              ok: Boolean(env.NEMOTRADE_KV),
              status: env.NEMOTRADE_KV ? "PASS" : "WARN",
              component: "CLOUDFLARE_WORKER",
              httpStatus: 200,
              binanceCode: null,
              message: `Worker OK • PoP ${colo} • Auth=${uid === "worker_owner" ? "WORKER_TOKEN" : "FIREBASE"} • KV=${env.NEMOTRADE_KV ? "Bound" : "Ephemeral"} • ${diagLatencyMs}ms`,
              recommendedAction: env.NEMOTRADE_KV
                ? "Ready"
                : "NEMOTRADE_KV is NOT bound (KV=Ephemeral): Worker state is temporary and Autonomous LIVE trading is refused. Bind a KV namespace named NEMOTRADE_KV in Cloudflare Dashboard > Workers & Pages > trading-bot > Settings > Bindings. This does not mean Workers Builds succeeded.",
            },
            {
              key: "BINANCE_AUTHENTICATED",
              label: "BINANCE_AUTHENTICATED",
              ok: authOk,
              status: authOk ? "PASS" : anyWaf403 && creds ? "WARN" : "FAIL",
              component: "BINANCE_AUTH",
              httpStatus: authHttp || (anyWaf403 ? 403 : 0),
              binanceCode: authCode,
              message: authMessage,
              recommendedAction: authAction,
            },
            {
              key: "FUTURES_PERMISSION_ENABLED",
              label: "FUTURES_PERMISSION_ENABLED",
              ok: futuresEnabled,
              status: futuresEnabled ? "PASS" : anyWaf403 && creds ? "WARN" : "FAIL",
              component: "BINANCE_FUTURES_PERMISSIONS",
              httpStatus: futuresEnabled ? 200 : authHttp,
              binanceCode: authCode,
              message: futuresEnabled
                ? `USD-M Futures trading verified (${creds?.environment}); withdrawals disabled.`
                : authMessage,
              recommendedAction: futuresEnabled
                ? "Ready"
                : "Enable 'Futures' and disable 'Withdrawals' on your Binance API key.",
            },
            {
              key: "ACCOUNT_BALANCE_SYNCED",
              label: "ACCOUNT_BALANCE_SYNCED",
              ok: balanceOk,
              status: balanceOk ? "PASS" : anyWaf403 && creds ? "WARN" : "FAIL",
              component: "BINANCE_FUTURES_ACCOUNT",
              httpStatus: balanceOk ? 200 : authHttp,
              binanceCode: authCode,
              message: balanceOk
                ? `Available Futures balance: $${availBalance.toFixed(4)} USDT`
                : "Could not sync Futures USDT balance from Worker.",
              recommendedAction: balanceOk
                ? availBalance < 1.0
                  ? "Deposit USDT or switch to PAPER / TESTNET."
                  : "Ready"
                : "Re-save Binance API Key in Android Binance Connection for direct device sync fallback.",
            },
            {
              key: "MARKET_DATA_CONNECTED",
              label: "MARKET_DATA_CONNECTED",
              ok: tradingReachable,
              status: tradingReachable ? "PASS" : "WARN",
              component: "BINANCE_MARKET_DATA",
              httpStatus: hosts[0]?.httpStatus || 0,
              binanceCode: null,
              message: tradingReachable
                ? `Worker reached ${binEnv} USD-M Futures market endpoints.`
                : `Worker PoP hit HTTP ${anyGeo451 ? 451 : anyWaf403 ? 403 : 502}; device-direct market telemetry available.`,
              recommendedAction: tradingReachable
                ? "Ready"
                : "Android device automatically supplies market snapshots directly to Worker AI Gateway.",
            },
            {
              key: "ORDER_EXECUTION_READY",
              label: "ORDER_EXECUTION_READY",
              ok: futuresEnabled && (tradingReachable || diagExec.orderExecutionReady),
              status:
                futuresEnabled && availBalance > 0
                  ? "PASS"
                  : anyWaf403 && creds
                  ? "WARN"
                  : "FAIL",
              component: diagExec.lastFailureComponent || "BINANCE_ORDER_ENGINE",
              httpStatus: diagExec.lastHttpStatus ?? (futuresEnabled ? 200 : authHttp),
              binanceCode: diagExec.lastBinanceCode ?? authCode,
              message: diagExec.lastErrorMessage
                ? diagExec.lastErrorMessage
                : futuresEnabled
                ? `12-step Futures order verifier active (${creds?.environment}; Hedge/One-Way + Multi-Assets auto-detected).`
                : "Order execution blocked until Binance USD-M Futures auth succeeds.",
              recommendedAction: futuresEnabled
                ? "Ready"
                : "Save API key on device for direct Edge-WAF bypass execution if Worker hits HTTP 403.",
            },
            {
              key: "STOP_LOSS_VERIFIED",
              label: "STOP_LOSS_VERIFIED",
              ok: slOk,
              status: slOk ? "PASS" : "WARN",
              component: "BINANCE_BRACKET_SL",
              httpStatus: slOk ? 200 : diagExec.lastHttpStatus || 0,
              binanceCode: diagExec.lastBinanceCode ?? null,
              message: slOk
                ? "STOP_MARKET closePosition=true order verified in Binance openOrders/openAlgoOrders."
                : "No active/verified STOP_MARKET bracket recorded yet (verified automatically on next live/testnet order).",
              recommendedAction: slOk ? "Ready" : "Place a Futures order with SL or keep an open SL bracket.",
            },
            {
              key: "TAKE_PROFIT_VERIFIED",
              label: "TAKE_PROFIT_VERIFIED",
              ok: tpOk,
              status: tpOk ? "PASS" : "WARN",
              component: "BINANCE_BRACKET_TP",
              httpStatus: tpOk ? 200 : diagExec.lastHttpStatus || 0,
              binanceCode: diagExec.lastBinanceCode ?? null,
              message: tpOk
                ? "TAKE_PROFIT_MARKET closePosition=true order verified in Binance openOrders."
                : "No active/verified TAKE_PROFIT_MARKET bracket recorded yet (verified automatically on next live/testnet order).",
              recommendedAction: tpOk ? "Ready" : "Place a Futures order with TP or keep an open TP bracket.",
            },
            {
              key: "KEEP_TRACKING_ACTIVE",
              label: "KEEP_TRACKING_ACTIVE",
              ok: engineCfg.keepTrackingEnabled,
              status: engineCfg.keepTrackingEnabled ? "PASS" : "WARN",
              component: "KEEP_TRACKING_ENGINE",
              httpStatus: 200,
              binanceCode: null,
              message: engineCfg.keepTrackingEnabled
                ? `Keep Tracking ENABLED (Engine=${engineRuntime.status}, Tracked=${tracked.length}, Cron=*/5m).`
                : "Keep Tracking is currently paused in user config.",
              recommendedAction: engineCfg.keepTrackingEnabled
                ? "Ready"
                : "Enable KEEP TRACKING on Home or Risk Management.",
            },
          ];

          const nonAiCriticalFail = checks.some(
            (c) =>
              c.status === "FAIL" &&
              (c.key === "CLOUDFLARE_CONNECTED" ||
                c.key === "BINANCE_AUTHENTICATED")
          );
          const aiGatewayReady =
            gatewayReadiness.gatewayStatus === "UNVERIFIED"
              ? geminiCheck.ok
              : gatewayReadiness.gatewayOk;

          return jsonResponse(request, env, 200, {
            environment: binEnv,
            market: "FUTURES",
            cloudflareColo: colo,
            cloudflareCountry: country,
            tradingReachable,
            geoRestrictedDetected: anyGeo451,
            geminiLatencyMs: geminiCheck.latencyMs,
            geminiModel: geminiCheck.modelUsed,
            aiProvidersConfigured: {
              groq: aiProvidersConfigured.GROQ,
              openrouter: aiProvidersConfigured.OPENROUTER,
              sambaNova: aiProvidersConfigured.SAMBANOVA,
              gemini: aiProvidersConfigured.GEMINI,
            },
            aiGatewayMode: engineCfg.preferredProvider || "AUTO",
            aiGatewayFailoverEnabled: effectiveFailover,
            aiGatewayOk: aiGatewayReady,
            aiGatewayStatus: gatewayReadiness.gatewayStatus,
            aiActiveProvider: gatewayReadiness.activeProvider,
            aiActiveModel: gatewayReadiness.activeModel,
            aiSwitchReason: gatewayReadiness.switchReason,
            aiProvidersConfiguredCount: gatewayReadiness.configuredCount,
            aiProvidersReachableCount: gatewayReadiness.reachableCount,
            aiProvidersHealthyCount: gatewayReadiness.healthyCount,
            aiTelemetry,
            lastCycleSummary: engineRuntime.lastActionSummary,
            kvBound: Boolean(env.NEMOTRADE_KV),
            overallReady: !nonAiCriticalFail && aiGatewayReady,
            summary: `${checks.filter((c) => c.status === "PASS").length}/10 checks passed`,
            checks,
            hosts,
          });
        } finally {
          diagDeadline.cleanup();
        }
      }

      if (method === "GET" && path === "/api/binance/exchange-info") {
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const binEnv: BinanceEnvironment =
          url.searchParams.get("env") === "TESTNET" ? "TESTNET" : "MAINNET";
        const filters = await binanceClient.getFuturesSymbolFilters(symbol, binEnv);
        return jsonResponse(request, env, 200, filters);
      }

      // --- Binance USD-M Futures Account, Status, Connect, Balances, Orders, Trades ---
      if (method === "GET" && path === "/api/binance/status") {
        const st = await vault.getStatus(uid);
        return jsonResponse(request, env, 200, st);
      }

      if (method === "POST" && path === "/api/v1/binance/connect") {
        const body = await readJsonBody(request);
        const apiKey = String(body.apiKey || "").trim();
        const apiSecret = String(body.apiSecret || "").trim();
        const environment: BinanceEnvironment = body.environment === "MAINNET" ? "MAINNET" : "TESTNET";

        if (apiKey.length < 16 || apiKey.length > 128 || apiSecret.length < 16 || apiSecret.length > 128) {
          return jsonResponse(request, env, 400, { error: "API Key and Secret must be 16-128 characters." });
        }

        const verification = await binanceClient.verifyFuturesAccountAndPermissions(apiKey, apiSecret, environment);
        if (!verification.restrictions.withdrawalsDisabled) {
          return jsonResponse(request, env, 403, {
            error: "SECURITY REJECTION: Disable withdrawal permissions on your Binance API key before connecting.",
          });
        }
        if (!verification.restrictions.futuresEnabled) {
          return jsonResponse(request, env, 403, {
            error:
              verification.restrictions.futuresRestrictionReason ||
              "Binance key does not have USD-M Futures trading enabled.",
          });
        }

        const dualSidePosition = await binanceClient.getPositionMode(apiKey, apiSecret, environment).catch(() => false);
        const status = await vault.saveEncryptedCredentials(
          uid,
          apiKey,
          apiSecret,
          environment,
          verification.balances.length,
          true,
          verification.futuresAccount.totalWalletBalance,
          verification.futuresAccount.availableBalance,
          dualSidePosition,
          verification.futuresAccount.multiAssetsMargin
        );
        return jsonResponse(request, env, 200, {
          connected: true,
          environment,
          maskedApiKey: status.maskedApiKey,
          balances: verification.balances,
          futuresAccount: verification.futuresAccount,
          restrictions: verification.restrictions,
          dualSidePosition,
          storageBackend: status.storageBackend,
        });
      }

      if (method === "DELETE" && path === "/api/v1/binance/disconnect") {
        await vault.disconnect(uid);
        return jsonResponse(request, env, 200, { disconnected: true });
      }

      if (
        method === "GET" &&
        (path === "/api/v1/binance/balances" || path === "/api/binance/balances" || path === "/api/binance/account")
      ) {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, {
            error:
              "No Binance USD-M Futures API credentials configured. Connect keys or set BINANCE_API_KEY/BINANCE_API_SECRET Worker Secrets.",
          });
        }
        const verification = await binanceClient.verifyFuturesAccountAndPermissions(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        await vault.updateStatusSnapshot(uid, {
          connected: true,
          environment: creds.environment,
          futuresPermissionVerified: verification.restrictions.futuresEnabled,
          withdrawalsDisabledVerified: verification.restrictions.withdrawalsDisabled,
          walletBalanceUsdt: Number(verification.futuresAccount.totalWalletBalance.toFixed(4)),
          availableMarginUsdt: Number(verification.futuresAccount.availableBalance.toFixed(4)),
          multiAssetsMargin: verification.futuresAccount.multiAssetsMargin,
        });
        return jsonResponse(request, env, 200, {
          environment: creds.environment,
          canTrade: verification.canTrade,
          balances: verification.balances,
          futuresAccount: verification.futuresAccount,
          restrictions: verification.restrictions,
        });
      }

      if (method === "GET" && path === "/api/binance/futures/account") {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, { error: "No Binance USD-M Futures API credentials configured." });
        }
        const futuresAccount = await binanceClient.getFuturesAccount(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        return jsonResponse(request, env, 200, futuresAccount);
      }

      if (method === "POST" && path === "/api/binance/futures/leverage") {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, { error: "No Binance API credentials configured." });
        }
        const body = await readJsonBody(request);
        const symbol = validateSymbol(body.symbol);
        const noLevMode = body.noLeverageMode === true;
        const leverage = noLevMode ? 1 : Math.min(20, Math.max(1, Math.round(Number(body.leverage || 5))));
        const marginType = body.marginType === "CROSSED" ? "CROSSED" : "ISOLATED";
        const updated = await binanceClient.setFuturesLeverageAndMargin(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol,
          leverage,
          marginType
        );
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/binance/futures/update-protection") {
        const creds = await vault.getCredentials(uid);
        if (!creds) {
          return jsonResponse(request, env, 404, { error: "No Binance API credentials configured." });
        }
        const body = await readJsonBody(request);
        const symbol = validateSymbol(body.symbol);
        const positionSide: "LONG" | "SHORT" =
          String(body.positionSide || "").toUpperCase() === "SHORT" ? "SHORT" : "LONG";
        const stopLoss = body.stopLoss !== undefined && Number(body.stopLoss) > 0 ? Number(body.stopLoss) : undefined;
        const takeProfit =
          body.takeProfit !== undefined && Number(body.takeProfit) > 0 ? Number(body.takeProfit) : undefined;
        if (!stopLoss && !takeProfit) {
          return jsonResponse(request, env, 400, { error: "Provide positive stopLoss or takeProfit to update." });
        }
        const check = await binanceClient.verifyFuturesAccountAndPermissions(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        if (!check.restrictions.withdrawalsDisabled) {
          return jsonResponse(request, env, 403, { error: "Binance key failed no-withdrawal safety check." });
        }
        if (!check.restrictions.futuresEnabled) {
          return jsonResponse(request, env, 403, { error: "Binance key does not have USD-M Futures enabled." });
        }
        const protection = await binanceClient.updateFuturesProtection(creds.apiKey, creds.apiSecret, creds.environment, {
          symbol,
          positionSide,
          stopLoss,
          takeProfit,
        });

        const tracked = await vault.getTrackedPositions(uid);
        const key = `${symbol}_${positionSide}`;
        const nextTracked = tracked.map((p) =>
          p.key === key
            ? {
                ...p,
                stopLoss: protection.stopLoss ?? p.stopLoss,
                takeProfit: protection.takeProfit ?? p.takeProfit,
                stopLossOrderId: protection.stopLossOrderId ?? p.stopLossOrderId,
                takeProfitOrderId: protection.takeProfitOrderId ?? p.takeProfitOrderId,
                stopLossVerified: protection.stopLossVerified || p.stopLossVerified,
                takeProfitVerified: protection.takeProfitVerified || p.takeProfitVerified,
                lastAdjustmentAtMs: Date.now(),
              }
            : p
        );
        await vault.saveTrackedPositions(uid, nextTracked);
        const diag = await vault.getDiagnosticExecutionState(uid);
        await vault.saveDiagnosticExecutionState({
          ...diag,
          stopLossVerified: protection.stopLossVerified || diag.stopLossVerified,
          takeProfitVerified: protection.takeProfitVerified || diag.takeProfitVerified,
          lastOrderCheckAtMs: Date.now(),
        });

        return jsonResponse(request, env, 200, {
          environment: creds.environment,
          marketCategory: "FUTURES",
          protection,
        });
      }

      if (method === "GET" && path === "/api/binance/orders") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symParam = url.searchParams.get("symbol");
        const symbol = symParam ? validateSymbol(symParam) : undefined;
        const orders = await binanceClient.getFuturesOpenOrders(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol
        );
        return jsonResponse(request, env, 200, { environment: creds.environment, market: "FUTURES", orders });
      }

      if (method === "POST" && path === "/api/binance/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const body = await readJsonBody(request);
        const symbol = validateSymbol(body.symbol);
        const side =
          body.side === "SELL" || body.side === "SHORT"
            ? "SELL"
            : body.side === "BUY" || body.side === "LONG"
            ? "BUY"
            : null;
        if (!side) return jsonResponse(request, env, 400, { error: "side must be BUY/LONG or SELL/SHORT." });

        const rawType = String(body.type || "MARKET").toUpperCase();
        const type =
          rawType === "LIMIT" ||
          rawType === "STOP_LOSS_LIMIT" ||
          rawType === "STOP" ||
          rawType === "STOP_MARKET" ||
          rawType === "TAKE_PROFIT_MARKET"
            ? rawType
            : "MARKET";

        let quantity = Number(body.quantity || 0);
        const notionalUsdt = Number(body.notionalUsdt || 0);
        const filters = await binanceClient.getFuturesSymbolFilters(symbol, creds.environment).catch(() => null);
        const minNotional = filters?.minNotional ?? 5;
        const price = body.price !== undefined && Number(body.price) > 0 ? Number(body.price) : undefined;
        const stopPrice = body.stopPrice !== undefined && Number(body.stopPrice) > 0 ? Number(body.stopPrice) : undefined;
        const stopLoss = body.stopLoss !== undefined && Number(body.stopLoss) > 0 ? Number(body.stopLoss) : undefined;
        const takeProfit = body.takeProfit !== undefined && Number(body.takeProfit) > 0 ? Number(body.takeProfit) : undefined;
        const storedOrderCfg = await vault.getEngineConfig(uid);
        const noLevMode =
          body.noLeverageMode === true || (body.noLeverageMode === undefined && storedOrderCfg.noLeverageMode === true);
        const leverage = noLevMode
          ? 1
          : Math.min(20, Math.max(1, Math.round(Number(body.leverage ?? storedOrderCfg.futuresLeverage ?? 5))));
        const marginType = body.marginType === "CROSSED" ? "CROSSED" : "ISOLATED";
        const reduceOnly = body.reduceOnly === true;
        const positionSide =
          String(body.positionSide || "").toUpperCase() === "SHORT"
            ? "SHORT"
            : String(body.positionSide || "").toUpperCase() === "LONG"
            ? "LONG"
            : undefined;

        if ((!Number.isFinite(quantity) || quantity <= 0) && Number.isFinite(notionalUsdt) && notionalUsdt > 0) {
          if (!reduceOnly && notionalUsdt < minNotional) {
            return jsonResponse(request, env, 400, {
              error: `INSUFFICIENT BALANCE — TRADE SKIPPED (Order notional $${notionalUsdt.toFixed(2)} below Binance MIN_NOTIONAL $${minNotional} for ${symbol}).`,
              component: "BINANCE_ORDER_ENGINE",
              binanceCode: -4164,
            });
          }
          const refPrice =
            price || (await binanceClient.getFutures24hTickers([symbol], creds.environment))[0]?.lastPrice || 0;
          if (refPrice > 0) quantity = notionalUsdt / refPrice;
        }
        if (!Number.isFinite(quantity) || quantity <= 0) {
          return jsonResponse(request, env, 400, {
            error: `INSUFFICIENT BALANCE — TRADE SKIPPED (Provide positive quantity or Futures notionalUsdt >= ${minNotional}).`,
            component: "BINANCE_ORDER_ENGINE",
          });
        }

        const check = await binanceClient.verifyFuturesAccountAndPermissions(
          creds.apiKey,
          creds.apiSecret,
          creds.environment
        );
        if (!check.restrictions.withdrawalsDisabled) {
          return jsonResponse(request, env, 403, { error: "Binance key failed no-withdrawal safety check." });
        }
        if (!check.restrictions.futuresEnabled) {
          return jsonResponse(request, env, 403, { error: "Binance key does not have USD-M Futures enabled." });
        }

        try {
          const result = await binanceClient.placeFuturesOrder(creds.apiKey, creds.apiSecret, creds.environment, {
            symbol,
            side,
            type: type as "MARKET" | "LIMIT" | "STOP_LOSS_LIMIT" | "STOP" | "STOP_MARKET" | "TAKE_PROFIT_MARKET",
            quantity,
            price,
            stopPrice,
            stopLoss,
            takeProfit,
            leverage,
            noLeverageMode: noLevMode,
            marginType,
            reduceOnly,
            positionSide,
            // Only a caller-declared full-close intent verifies flat;
            // partial reduce-only closes must not trip this check.
            verifyFlatAfterClose: reduceOnly && body.verifyFlatAfterClose === true,
            newClientOrderId: typeof body.clientOrderId === "string" ? body.clientOrderId : undefined,
          });

          const resolvedPosSide: "LONG" | "SHORT" =
            result.positionSide === "SHORT" || (!reduceOnly && side === "SELL") || (reduceOnly && side === "BUY")
              ? "SHORT"
              : "LONG";
          await vault.saveDiagnosticExecutionState({
            userId: uid,
            orderExecutionReady: true,
            stopLossVerified: Boolean(result.stopLossVerified || result.stopLossOrderId),
            takeProfitVerified: Boolean(result.takeProfitVerified || result.takeProfitOrderId),
            lastOrderId: result.orderId,
            lastOrderSymbol: symbol,
            lastOrderCheckAtMs: Date.now(),
            lastFailureComponent: result.bracketWarning ? "BINANCE_BRACKET_SL_TP" : undefined,
            lastErrorMessage: result.bracketWarning,
          });

          const existingTracked = await vault.getTrackedPositions(uid);
          const posKey = `${symbol}_${resolvedPosSide}`;
          if (reduceOnly) {
            const closingPos = existingTracked.find((t) => t.key === posKey || t.symbol === symbol);
            if (closingPos && result.executedQty > 0) {
              const exitPx = result.avgFillPrice || result.price || closingPos.lastMarkPrice || closingPos.entryPrice;
              const qty = Math.min(closingPos.quantity, result.executedQty);
              const isShortClose = closingPos.positionSide === "SHORT";
              const gross = closingPos.entryPrice > 0 && exitPx > 0
                ? isShortClose
                  ? (closingPos.entryPrice - exitPx) * qty
                  : (exitPx - closingPos.entryPrice) * qty
                : closingPos.lastUnrealizedPnlUsdt;
              const fee = (closingPos.entryPrice + exitPx) * qty * 0.0004;
              const netPnl = gross - fee;
              const marginUsed = Math.max(0.01, closingPos.initialMarginUsdt);
              const roePct = (netPnl / marginUsed) * 100;
              const closedAt = Date.now();
              await vault.saveClosedTrade(uid, {
                id: `close-${result.orderId || symbol}-${closedAt}`,
                symbol: closingPos.symbol,
                positionSide: closingPos.positionSide,
                mode: closingPos.mode,
                leverage: closingPos.leverage,
                quantity: qty,
                entryPrice: closingPos.entryPrice,
                exitPrice: exitPx,
                grossPnlUsdt: Number(gross.toFixed(4)),
                feeUsdt: Number(fee.toFixed(4)),
                netPnlUsdt: Number(netPnl.toFixed(4)),
                roePct: Number(roePct.toFixed(2)),
                durationMs: Math.max(1000, closedAt - closingPos.openedAtMs),
                closingReason: "Manual Futures Close",
                openedAtMs: closingPos.openedAtMs,
                closedAtMs: closedAt,
              });
            }
            await vault.saveTrackedPositions(uid, existingTracked.filter((t) => t.key !== posKey));
          } else if (result.executedQty > 0) {
            const newTracked: StoredTrackedPosition = {
              key: posKey,
              symbol,
              positionSide: resolvedPosSide,
              leverage,
              mode: creds.environment === "MAINNET" ? "LIVE" : "TESTNET",
              openedAtMs: Date.now(),
              entryPrice: result.avgFillPrice || result.price || price || 0,
              lastMarkPrice: result.avgFillPrice || result.price || price || 0,
              quantity: result.executedQty,
              notionalUsdt: result.cummulativeQuoteQty || notionalUsdt,
              initialMarginUsdt: (result.cummulativeQuoteQty || notionalUsdt) / leverage,
              lastUnrealizedPnlUsdt: 0,
              liquidationPrice: 0,
              stopLoss: stopLoss || 0,
              takeProfit: takeProfit || 0,
              stopLossOrderId: result.stopLossOrderId,
              takeProfitOrderId: result.takeProfitOrderId,
              stopLossVerified: Boolean(result.stopLossVerified),
              takeProfitVerified: Boolean(result.takeProfitVerified),
              lastAdjustmentAtMs: Date.now(),
            };
            await vault.saveTrackedPositions(uid, [newTracked, ...existingTracked.filter((t) => t.key !== posKey)]);
          }

          return jsonResponse(request, env, 200, {
            environment: creds.environment,
            marketCategory: "FUTURES",
            order: result,
          });
        } catch (orderErr) {
          const info = extractBinanceErrorDetails(orderErr);
          await vault.saveDiagnosticExecutionState({
            userId: uid,
            orderExecutionReady: false,
            stopLossVerified: false,
            takeProfitVerified: false,
            lastOrderSymbol: symbol,
            lastOrderCheckAtMs: Date.now(),
            lastFailureComponent: info.component,
            lastHttpStatus: info.httpStatus,
            lastBinanceCode: info.binanceCode,
            lastErrorMessage: info.message,
          });
          throw orderErr;
        }
      }

      if (method === "DELETE" && path === "/api/binance/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symbol = validateSymbol(url.searchParams.get("symbol"));
        const orderId = String(url.searchParams.get("orderId") || "").trim();
        if (!/^[0-9]{1,30}$/.test(orderId)) {
          return jsonResponse(request, env, 400, { error: "Valid numeric orderId query param required." });
        }
        const canceled = await binanceClient.cancelFuturesOrder(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol,
          orderId
        );
        return jsonResponse(request, env, 200, canceled);
      }

      // --- Binance Spot Order Routes ---
      if (method === "POST" && path === "/api/binance/spot/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const body = await readJsonBody(request);
        const symbol = validateSymbol(body.symbol);
        const side = body.side === "SELL" ? "SELL" : body.side === "BUY" ? "BUY" : null;
        if (!side) return jsonResponse(request, env, 400, { error: "side must be BUY or SELL." });

        const rawType = String(body.type || "MARKET").toUpperCase();
        const type =
          rawType === "MARKET" || rawType === "LIMIT" || rawType === "STOP_LOSS_LIMIT" || rawType === "TAKE_PROFIT_LIMIT"
            ? rawType
            : "MARKET";

        const quantity = body.quantity !== undefined && Number(body.quantity) > 0 ? Number(body.quantity) : undefined;
        const quoteOrderQty =
          body.quoteOrderQty !== undefined && Number(body.quoteOrderQty) > 0 ? Number(body.quoteOrderQty) : undefined;
        const price = body.price !== undefined && Number(body.price) > 0 ? Number(body.price) : undefined;
        const stopPrice = body.stopPrice !== undefined && Number(body.stopPrice) > 0 ? Number(body.stopPrice) : undefined;
        const timeInForce = body.timeInForce === "IOC" || body.timeInForce === "FOK" ? body.timeInForce : "GTC";

        if (!quantity && !quoteOrderQty) {
          return jsonResponse(request, env, 400, {
            error: "Spot order requires quantity or quoteOrderQty.",
            component: "BINANCE_SPOT_ORDER_ENGINE",
          });
        }

        try {
          const result = await binanceClient.placeSpotOrder(creds.apiKey, creds.apiSecret, creds.environment, {
            symbol,
            side,
            type,
            quantity,
            quoteOrderQty,
            price,
            stopPrice,
            timeInForce,
            newClientOrderId: typeof body.clientOrderId === "string" ? body.clientOrderId : undefined,
          });
          await vault.saveDiagnosticExecutionState({
            userId: uid,
            orderExecutionReady: true,
            stopLossVerified: false,
            takeProfitVerified: false,
            lastOrderId: result.orderId,
            lastOrderSymbol: symbol,
            lastOrderCheckAtMs: Date.now(),
          });
          return jsonResponse(request, env, 200, {
            environment: creds.environment,
            marketCategory: "SPOT",
            order: result,
          });
        } catch (orderErr) {
          const info = extractBinanceErrorDetails(orderErr);
          await vault.saveDiagnosticExecutionState({
            userId: uid,
            orderExecutionReady: false,
            stopLossVerified: false,
            takeProfitVerified: false,
            lastOrderSymbol: symbol,
            lastOrderCheckAtMs: Date.now(),
            lastFailureComponent: info.component,
            lastHttpStatus: info.httpStatus,
            lastBinanceCode: info.binanceCode,
            lastErrorMessage: info.message,
          });
          throw orderErr;
        }
      }

      if (method === "GET" && path === "/api/binance/spot/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symbol = validateSymbol(url.searchParams.get("symbol"));
        const orderId = String(url.searchParams.get("orderId") || "").trim();
        if (!orderId) {
          return jsonResponse(request, env, 400, { error: "orderId query param required." });
        }
        const order = await binanceClient.getSpotOrder(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol,
          orderId
        );
        return jsonResponse(request, env, 200, { environment: creds.environment, marketCategory: "SPOT", order });
      }

      if (method === "DELETE" && path === "/api/binance/spot/order") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symbol = validateSymbol(url.searchParams.get("symbol"));
        const orderId = String(url.searchParams.get("orderId") || "").trim();
        if (!orderId) {
          return jsonResponse(request, env, 400, { error: "orderId query param required." });
        }
        const canceled = await binanceClient.cancelSpotOrder(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol,
          orderId
        );
        return jsonResponse(request, env, 200, { environment: creds.environment, marketCategory: "SPOT", ...canceled });
      }

      if (method === "GET" && path === "/api/binance/trades") {
        const creds = await vault.getCredentials(uid);
        if (!creds) return jsonResponse(request, env, 404, { error: "No Binance credentials configured." });
        const symbol = validateSymbol(url.searchParams.get("symbol") || "BTCUSDT");
        const limit = Math.min(100, Math.max(1, Number(url.searchParams.get("limit") || 40)));
        const trades = await binanceClient.getFuturesTrades(
          creds.apiKey,
          creds.apiSecret,
          creds.environment,
          symbol,
          limit
        );
        return jsonResponse(request, env, 200, { environment: creds.environment, market: "FUTURES", symbol, trades });
      }

      // --- Autonomous AI & Multi-Provider Gateway Endpoints ---
      if (
        (method === "POST" || method === "GET") &&
        (path === "/api/v1/ai/test-connection" || path === "/api/v1/ai/test")
      ) {
        const body = method === "POST"
          ? await readJsonBody(request).catch(() => ({} as Record<string, unknown>))
          : ({} as Record<string, unknown>);
        const [storedCfg, telemetry] = await Promise.all([
          vault.getEngineConfig(uid),
          vault.getAiTelemetry(uid),
        ]);
        const gateway = new MultiProviderAiGateway(env);
        const preferredProvider =
          body.preferredProvider !== undefined || body.provider !== undefined
            ? String(body.preferredProvider || body.provider || "")
            : url.searchParams.get("provider") || storedCfg.preferredProvider || gateway.defaultProviderMode();
        const modelId = String(
          body.modelId || url.searchParams.get("modelId") || storedCfg.preferredModel || ""
        ).trim();
        const allowProviderFailover =
          body.allowProviderFailover !== undefined
            ? body.allowProviderFailover !== false
            : body.allowFailover !== undefined
            ? body.allowFailover !== false
            : storedCfg.allowProviderFailover ?? true;

        const status = await gateway.testGatewayConnection({
          preferredProvider,
          modelId,
          allowProviderFailover,
          telemetry,
          deadlineMs: 11_000,
        });
        const updatedTel = await vault.recordAiGatewayTelemetry(uid, status.attempts);
        const testReadiness = summarizeGatewayReadiness(
          gateway,
          updatedTel,
          preferredProvider,
          modelId,
          allowProviderFailover,
          status.ok
            ? {
                requestedProvider: status.requestedProvider,
                requestedModel: status.requestedModel,
                providerUsed: status.providerUsed,
                modelUsed: status.modelUsed,
                resolvedModel: status.resolvedModel,
                failoverOccurred: status.failoverOccurred,
                attempts: status.attempts,
              }
            : null
        );
        return jsonResponse(request, env, status.ok ? 200 : status.httpStatus || 503, {
          ...status,
          aiGatewayOk: testReadiness.gatewayOk,
          aiGatewayStatus: testReadiness.gatewayStatus,
          aiActiveProvider: testReadiness.activeProvider,
          aiActiveModel: testReadiness.activeModel,
          aiSwitchReason: testReadiness.switchReason,
          aiProvidersConfiguredCount: testReadiness.configuredCount,
          aiProvidersReachableCount: testReadiness.reachableCount,
          aiProvidersHealthyCount: testReadiness.healthyCount,
        });
      }

      if ((method === "POST" || method === "GET") && path === "/api/v1/ai/providers/test") {
        const body = method === "POST"
          ? await readJsonBody(request).catch(() => ({} as Record<string, unknown>))
          : ({} as Record<string, unknown>);
        const gateway = new MultiProviderAiGateway(env);
        const storedCfg = await vault.getEngineConfig(uid);
        const singleProviderRaw = String(
          body.provider || url.searchParams.get("provider") || ""
        ).trim();
        const singleProvider = normalizeAiProviderId(singleProviderRaw);
        const modelOverride = String(
          body.modelId || url.searchParams.get("modelId") || ""
        ).trim();

        if (singleProvider) {
          const single = await gateway.testProviderIndependently(singleProvider, modelOverride, 9_000);
          const telemetry = single.attempt
            ? await vault.recordAiGatewayTelemetry(uid, [single.attempt])
            : await vault.getAiTelemetry(uid);
          const summary = summarizeGatewayReadiness(
            gateway,
            telemetry,
            storedCfg.preferredProvider || gateway.defaultProviderMode(),
            storedCfg.preferredModel || "",
            storedCfg.allowProviderFailover ?? true
          );
          return jsonResponse(request, env, 200, {
            results: [single.result],
            anyOk: single.result.ok,
            passedCount: single.result.ok ? 1 : 0,
            configuredCount: single.result.configured ? 1 : 0,
            aiGatewayOk: summary.gatewayOk,
            aiGatewayStatus: summary.gatewayStatus,
            aiActiveProvider: summary.activeProvider,
            aiActiveModel: summary.activeModel,
            aiSwitchReason: summary.switchReason,
            aiProvidersConfiguredCount: summary.configuredCount,
            aiProvidersReachableCount: summary.reachableCount,
            aiProvidersHealthyCount: summary.healthyCount,
            telemetry,
            testedAtMs: Date.now(),
          });
        }

        const overrides: Partial<Record<"GROQ" | "OPENROUTER" | "SAMBANOVA" | "GEMINI", string>> = {};
        if (body.models && typeof body.models === "object" && !Array.isArray(body.models)) {
          const mObj = body.models as Record<string, unknown>;
          for (const key of ["GROQ", "OPENROUTER", "SAMBANOVA", "GEMINI"] as const) {
            if (typeof mObj[key] === "string" && mObj[key].trim()) {
              overrides[key] = mObj[key].trim();
            }
          }
        }
        const batch = await gateway.testAllProvidersIndependently(overrides);
        const telemetry = await vault.recordAiGatewayTelemetry(uid, batch.attempts);
        const summary = summarizeGatewayReadiness(
          gateway,
          telemetry,
          storedCfg.preferredProvider || gateway.defaultProviderMode(),
          storedCfg.preferredModel || "",
          storedCfg.allowProviderFailover ?? true
        );
        return jsonResponse(request, env, 200, {
          results: batch.results,
          anyOk: batch.anyOk,
          passedCount: batch.passedCount,
          configuredCount: batch.configuredCount,
          aiGatewayOk: summary.gatewayOk,
          aiGatewayStatus: summary.gatewayStatus,
          aiActiveProvider: summary.activeProvider,
          aiActiveModel: summary.activeModel,
          aiSwitchReason: summary.switchReason,
          aiProvidersConfiguredCount: summary.configuredCount,
          aiProvidersReachableCount: summary.reachableCount,
          aiProvidersHealthyCount: summary.healthyCount,
          telemetry,
          testedAtMs: Date.now(),
        });
      }

      if (method === "GET" && path === "/api/v1/ai/telemetry") {
        const gateway = new MultiProviderAiGateway(env);
        const [telemetry, storedCfg] = await Promise.all([
          vault.getAiTelemetry(uid),
          vault.getEngineConfig(uid),
        ]);
        const summary = summarizeGatewayReadiness(
          gateway,
          telemetry,
          storedCfg.preferredProvider || gateway.defaultProviderMode(),
          storedCfg.preferredModel || "",
          storedCfg.allowProviderFailover ?? true
        );
        return jsonResponse(request, env, 200, {
          ...telemetry,
          aiGatewayOk: summary.gatewayOk,
          aiGatewayStatus: summary.gatewayStatus,
          aiActiveProvider: summary.activeProvider,
          aiActiveModel: summary.activeModel,
          aiSwitchReason: summary.switchReason,
          aiProvidersConfiguredCount: summary.configuredCount,
          aiProvidersReachableCount: summary.reachableCount,
          aiProvidersHealthyCount: summary.healthyCount,
        });
      }

      if (method === "POST" && path === "/api/v1/ai/chat") {
        const body = await readJsonBody(request, 128 * 1024);
        const question = String(body.question || "").trim();
        if (!question) {
          return jsonResponse(request, env, 400, { error: "Question is required." });
        }
        const contextSummary = String(body.contextSummary || "");
        const rawHistory = Array.isArray(body.history) ? body.history : [];
        const history = rawHistory
          .filter((h): h is Record<string, unknown> => typeof h === "object" && h !== null)
          .map((h) => ({ isUser: Boolean(h.isUser), text: String(h.text || "") }));

        const [storedCfg, telemetry] = await Promise.all([
          vault.getEngineConfig(uid),
          vault.getAiTelemetry(uid),
        ]);
        const gateway = new MultiProviderAiGateway(env);
        const preferredProvider =
          body.preferredProvider !== undefined || body.provider !== undefined
            ? String(body.preferredProvider || body.provider || "")
            : storedCfg.preferredProvider || gateway.defaultProviderMode();
        const modelId = String(body.modelId || storedCfg.preferredModel || "").trim();
        const allowProviderFailover =
          body.allowProviderFailover !== undefined
            ? body.allowProviderFailover !== false
            : storedCfg.allowProviderFailover ?? true;

        try {
          const { text, meta } = await gateway.chatWithContext(question, contextSummary, history, {
            preferredProvider,
            modelId,
            allowProviderFailover,
            telemetry,
          });
          await vault.recordAiGatewayTelemetry(uid, meta.attempts);
          return jsonResponse(request, env, 200, {
            text,
            modelUsed: meta.modelUsed,
            resolvedModel: meta.resolvedModel,
            providerUsed: meta.providerUsed,
            requestedProvider: meta.requestedProvider,
            requestedModel: meta.requestedModel,
            failoverOccurred: meta.failoverOccurred,
            latencyMs: meta.latencyMs,
            tokenUsage: meta.tokenUsage,
            attempts: meta.attempts,
          });
        } catch (chatErr) {
          if (chatErr instanceof AiGatewayFailureError) {
            await vault.recordAiGatewayTelemetry(uid, chatErr.attempts);
          }
          throw chatErr;
        }
      }

      if (method === "POST" && path === "/api/v1/ai/vision") {
        const body = await readJsonBody(request, 2 * 1024 * 1024);
        const imageBase64 = String(body.imageBase64 || "").trim();
        if (imageBase64.length < 32) {
          return jsonResponse(request, env, 400, { error: "Base64 chart image is required." });
        }
        const storedCfg = await vault.getEngineConfig(uid);
        const gateway = new MultiProviderAiGateway(env);
        const requestedProvider =
          body.preferredProvider !== undefined
            ? String(body.preferredProvider || "")
            : storedCfg.preferredProvider || "GEMINI";
        const allowProviderFailover =
          body.allowProviderFailover !== undefined
            ? body.allowProviderFailover !== false
            : storedCfg.allowProviderFailover ?? true;
        const { vision, meta } = await gateway.analyzeChartVision({
          imageBase64,
          mimeType: String(body.mimeType || "image/jpeg"),
          note: String(body.note || ""),
          liveTickerContext: String(body.liveTickerContext || ""),
          minConfidence: Number(body.minConfidence || 0.7),
          minRiskRewardRatio: Number(body.minRiskRewardRatio || 1.6),
          requestedProvider,
          modelId: String(body.modelId || "").trim(),
          allowProviderFailover,
        });
        await vault.recordAiGatewayTelemetry(uid, meta.attempts);
        return jsonResponse(request, env, 200, {
          vision,
          modelUsed: meta.modelUsed,
          resolvedModel: meta.resolvedModel,
          providerUsed: meta.providerUsed,
          requestedProvider: meta.requestedProvider,
          failoverOccurred: meta.failoverOccurred,
          latencyMs: meta.latencyMs,
          tokenUsage: meta.tokenUsage,
          attempts: meta.attempts,
        });
      }

      if (method === "POST" && path === "/api/v1/ai/analyze-now") {
        const cycleStartMs = Date.now();
        const CYCLE_DEADLINE_MS = 23_000;
        const cycleDeadline = linkAbortSignals(CYCLE_DEADLINE_MS);
        const stageTimingsMs: Record<string, number> = {};
        try {
          const body = await readJsonBody(request, 256 * 1024);
          const [runtime, storedCfg] = await Promise.all([
            vault.getEngineRuntime(uid),
            vault.getEngineConfig(uid),
          ]);
          const hasExplicitSymbols = Array.isArray(body.symbols);
          const requestedSymbols: string[] = (
            hasExplicitSymbols
              ? (body.symbols as unknown[]).map((s: unknown) => validateSymbol(s))
              : storedCfg.watchlistPairs.map((s) => validateSymbol(s))
          )
            .filter((v: string, i: number, a: string[]) => a.indexOf(v) === i)
            .slice(0, 15);
          const clientSnapshots = parseClientSnapshots(body.marketSnapshots);
          const scannerCategory: ScannerCategory = normalizeScannerCategory(
            body.scannerCategory,
            body.scanAllMarkets !== undefined
              ? body.scanAllMarkets === true
              : !hasExplicitSymbols && clientSnapshots.length > 0
              ? true
              : storedCfg.scannerCategory
              ? storedCfg.scannerCategory !== "FAV"
              : Boolean(storedCfg.scanAllMarkets)
          );
          const scanAllMarkets = scannerCategory !== "FAV";
          if (!scanAllMarkets && requestedSymbols.length === 0) {
            const emptyMsg =
              "NO_WATCHLIST_MARKETS: No valid Watchlist markets selected. Star at least one USD-M Futures pair in Favorites.";
            return jsonResponse(request, env, 400, {
              error: emptyMsg,
              component: "WATCHLIST_EMPTY",
              diagnosis: {
                source: "MARKET_DATA",
                code: "WATCHLIST_EMPTY",
                title: "Watchlist Favorites Empty",
                explanation: emptyMsg,
                remediation: "Open Markets and star at least one USD-M Futures pair, or switch scanner filter to ALL / HOT.",
                timestampMs: Date.now(),
              },
            });
          }
          const reqSet = new Set(requestedSymbols);
          const allocatedCapitalUsdt = Math.max(0, Number(body.allocatedCapitalUsdt || 0));
          const noLeverageMode = body.noLeverageMode === true;
          const futuresLeverage = noLeverageMode
            ? 1
            : Math.min(20, Math.max(1, Math.round(Number(body.futuresLeverage ?? 5))));
          const minRiskRewardRatio = Math.max(1.0, Number(body.minRiskRewardRatio || 1.5));
          const minConfidence = Math.min(0.99, Math.max(0.5, Number(body.minConfidence || 0.7)));
          const maxRiskPerTradePct = Number(body.maxRiskPerTradePct || 1.5);
          const maxExposurePct = Number(body.maxExposurePct || 80.0);
          const openPositionSymbols = Array.isArray(body.openPositionSymbols)
            ? body.openPositionSymbols.map((s) => String(s).toUpperCase())
            : [];
          const strategyRules: StrategyRulePromptDto[] = parseStrategyRules(body.strategyRules);

          const requestedMode =
            body.tradingMode === "TESTNET" || body.tradingMode === "LIVE" || body.tradingMode === "PAPER"
              ? body.tradingMode
              : runtime.activeMode;
          const effectiveStatus: "STOPPED" | "RUNNING" | "EMERGENCY_HALT" =
            runtime.status === "EMERGENCY_HALT"
              ? "EMERGENCY_HALT"
              : body.engineRunning === true || runtime.status === "RUNNING"
              ? "RUNNING"
              : "STOPPED";
          const envMode: BinanceEnvironment = requestedMode === "TESTNET" ? "TESTNET" : "MAINNET";

          let filteredClientSnapshots = clientSnapshots;
          if (!scanAllMarkets) {
            filteredClientSnapshots = clientSnapshots.filter((s) => reqSet.has(s.symbol.toUpperCase()));
          } else if (scannerCategory === "GAINERS") {
            const gainersOnly = clientSnapshots.filter((s) => s.change24hPct > 0);
            if (gainersOnly.length > 0) filteredClientSnapshots = gainersOnly;
          } else if (scannerCategory === "LOSERS") {
            const losersOnly = clientSnapshots.filter((s) => s.change24hPct < 0);
            if (losersOnly.length > 0) filteredClientSnapshots = losersOnly;
          }
          if (!scanAllMarkets && clientSnapshots.length > 0 && filteredClientSnapshots.length === 0) {
            const mismatchMsg = `NO_WATCHLIST_MARKETS: None of the submitted market snapshots matched your Watchlist (${requestedSymbols.join(", ")}).`;
            return jsonResponse(request, env, 400, {
              error: mismatchMsg,
              component: "WATCHLIST_EMPTY",
              diagnosis: {
                source: "MARKET_DATA",
                code: "WATCHLIST_EMPTY",
                title: "Watchlist Snapshot Mismatch",
                explanation: mismatchMsg,
                remediation: "Refresh Markets or check your Watchlist selection.",
                timestampMs: Date.now(),
              },
            });
          }
          const clientFiltersMap = parseClientSymbolFilters(body.symbolFilters);
          let liveAvailBalance: number | undefined =
            body.availableUsdt !== undefined && Number(body.availableUsdt) >= 0
              ? Number(body.availableUsdt)
              : undefined;

          let finalSnapshots: TechnicalSnapshot[] = [];
          let prelimSnapshots: TechnicalSnapshot[] = [];
          let scannedCount = Number(body.scannedMarketsCount || 0);
          let deepCount = 0;
          const klines1hMap = new Map<string, OHLCVCandle[]>();
          let filtersMap = clientFiltersMap;

          const stage1Start = Date.now();
          if (filteredClientSnapshots.length > 0) {
            finalSnapshots = filteredClientSnapshots;
            prelimSnapshots = filteredClientSnapshots;
            scannedCount = Math.max(scannedCount, filteredClientSnapshots.length);
            deepCount = filteredClientSnapshots.length;
            if (requestedMode !== "PAPER" && liveAvailBalance === undefined) {
              const creds = await vault.getCredentials(uid);
              if (creds && creds.environment === envMode) {
                const acct = await binanceClient
                  .getFuturesAccount(creds.apiKey, creds.apiSecret, creds.environment, {
                    timeoutMs: 4_500,
                    maxRetries: 0,
                    signal: cycleDeadline.signal,
                  })
                  .catch(() => null);
                if (acct) {
                  liveAvailBalance = acct.availableBalance;
                  for (const p of acct.positions) {
                    if (!openPositionSymbols.includes(p.symbol)) openPositionSymbols.push(p.symbol);
                  }
                }
              }
            }
            stageTimingsMs.marketDataMs = Date.now() - stage1Start;
          } else {
            const stage1Budget = linkAbortSignals(6_500, cycleDeadline.signal);
            const needAccount = requestedMode !== "PAPER" && liveAvailBalance === undefined;
            const needFilters = clientFiltersMap.size === 0;
            const creds = needAccount ? await vault.getCredentials(uid) : null;

            const [tickersSettled, fundingSettled, filtersSettled, acctSettled] = await Promise.all([
              binanceClient
                .getFutures24hTickers(scanAllMarkets ? [] : requestedSymbols, envMode, {
                  timeoutMs: 5_500,
                  maxRetries: 0,
                  maxHosts: 2,
                  signal: stage1Budget.signal,
                })
                .then(
                  (v) => ({ status: "fulfilled" as const, value: v }),
                  (e) => ({ status: "rejected" as const, reason: e })
                ),
              binanceClient
                .getFuturesFundingRates([], envMode, {
                  timeoutMs: 4_500,
                  maxRetries: 0,
                  maxHosts: 2,
                  signal: stage1Budget.signal,
                })
                .then(
                  (v) => ({ status: "fulfilled" as const, value: v }),
                  () => ({ status: "fulfilled" as const, value: [] })
                ),
              needFilters
                ? binanceClient
                    .getAllFuturesSymbolFiltersMap(envMode, false, {
                      timeoutMs: 5_500,
                      maxRetries: 0,
                      maxHosts: 2,
                      signal: stage1Budget.signal,
                    })
                    .catch(() => new Map())
                : Promise.resolve(clientFiltersMap),
              creds && creds.environment === envMode
                ? binanceClient
                    .getFuturesAccount(creds.apiKey, creds.apiSecret, creds.environment, {
                      timeoutMs: 4_500,
                      maxRetries: 0,
                      maxHosts: 2,
                      signal: stage1Budget.signal,
                    })
                    .catch(() => null)
                : Promise.resolve(null),
            ]);
            stage1Budget.cleanup();
            stageTimingsMs.marketDataMs = Date.now() - stage1Start;

            if (tickersSettled.status === "rejected") {
              throw tickersSettled.reason;
            }
            const allTickers = scanAllMarkets
              ? tickersSettled.value
              : tickersSettled.value.filter((t) => reqSet.has(t.symbol.toUpperCase()));
            const fundingList = fundingSettled.value;
            if (filtersMap.size === 0) filtersMap = filtersSettled;
            if (acctSettled) {
              liveAvailBalance = acctSettled.availableBalance;
              for (const p of acctSettled.positions) {
                if (!openPositionSymbols.includes(p.symbol)) openPositionSymbols.push(p.symbol);
              }
            }

            const fundingMap = new Map(fundingList.map((f) => [f.symbol, f.fundingRatePct]));
            const tickerBySym = new Map(allTickers.map((t) => [t.symbol, t]));
            const rankedLiquid = filterTickersByScannerCategory(
              allTickers,
              scannerCategory,
              requestedSymbols,
              10_000_000,
              envMode === "TESTNET"
            );

            const preCheckAvail =
              liveAvailBalance !== undefined && liveAvailBalance >= 0
                ? allocatedCapitalUsdt > 0
                  ? Math.min(allocatedCapitalUsdt, liveAvailBalance)
                  : liveAvailBalance
                : allocatedCapitalUsdt;
            const effectiveUsedMarginStage1 =
              requestedMode !== "PAPER" && liveAvailBalance !== undefined ? 0 : runtime.allocatedUsedUsdt;

            const preFilterStart = Date.now();
            const finalPool = scanAllMarkets
              ? selectBroadScanPool(
                  rankedLiquid.length > 0 ? rankedLiquid : allTickers,
                  filtersMap,
                  {
                    availableUsdt: preCheckAvail,
                    usedMarginUsdt: effectiveUsedMarginStage1,
                    configuredLeverage: futuresLeverage,
                    noLeverageMode,
                    maxRiskPerTradePct,
                    maxExposurePct,
                    openSymbols: openPositionSymbols,
                  },
                  24,
                  scannerCategory
                )
              : rankedLiquid.slice(0, 15);
            stageTimingsMs.preFilterMs = Date.now() - preFilterStart;
            scannedCount = scanAllMarkets ? allTickers.length : Math.max(requestedSymbols.length, allTickers.length);
            deepCount = finalPool.length;

            const klineStart = Date.now();
            const klineStageBudget = linkAbortSignals(7_000, cycleDeadline.signal);
            const prelimResults = await mapWithConcurrency(
              finalPool,
              4,
              async (t) => {
                const klines1h = await binanceClient.getFuturesKlines(t.symbol, "1h", 80, envMode, {
                  timeoutMs: 3_800,
                  maxRetries: 0,
                  maxHosts: 2,
                  signal: klineStageBudget.signal,
                });
                if (klines1h.length < 20) return null;
                klines1hMap.set(t.symbol, klines1h);
                return buildTechnicalSnapshot(
                  t.symbol,
                  klines1h,
                  t.priceChangePercent,
                  t.quoteVolume,
                  "NEUTRAL",
                  fundingMap.get(t.symbol) ?? 0
                );
              },
              klineStageBudget.signal
            );
            klineStageBudget.cleanup();

            prelimSnapshots = prelimResults
              .filter(
                (r): r is { status: "fulfilled"; value: TechnicalSnapshot } =>
                  r.status === "fulfilled" && r.value !== null
              )
              .map((r) => r.value);

            if (prelimSnapshots.length === 0) {
              throw new BinanceApiError({
                message: "No liquid Binance USD-M Futures candles completed before scan deadline.",
                component: "BINANCE_MARKET_DATA",
                httpStatus: 504,
                recommendedAction: "Retry scan or verify Binance connectivity in Diagnostics.",
              });
            }

            const prelimAvail =
              liveAvailBalance !== undefined && liveAvailBalance >= 0
                ? allocatedCapitalUsdt > 0
                  ? Math.min(allocatedCapitalUsdt, liveAvailBalance)
                  : liveAvailBalance
                : allocatedCapitalUsdt;
            const effectiveUsedMarginPrelim =
              requestedMode !== "PAPER" && liveAvailBalance !== undefined ? 0 : runtime.allocatedUsedUsdt;
            const prelimEligibilityCheck = evaluateMarketEligibilityBatch(
              snapshotsToEligibilityInputs(prelimSnapshots, filtersMap),
              {
                availableUsdt: prelimAvail,
                usedMarginUsdt: effectiveUsedMarginPrelim,
                configuredLeverage: futuresLeverage,
                noLeverageMode,
                maxRiskPerTradePct,
                maxExposurePct,
                openSymbols: openPositionSymbols,
              }
            );
            const prelimEligSet = new Set(
              prelimEligibilityCheck.results.filter((r) => r.eligible).map((r) => r.symbol)
            );
            const sortedByTech = [...prelimSnapshots].sort(
              (a, b) => Math.abs(b.quantScore) - Math.abs(a.quantScore)
            );
            const topBullHtf = sortedByTech.filter((s) => s.quantScore > 0).slice(0, 3);
            const topBearHtf = sortedByTech.filter((s) => s.quantScore < 0).slice(0, 3);
            const htfTargets: TechnicalSnapshot[] = [];
            const htfSeen = new Set<string>();
            for (const s of [...topBullHtf, ...topBearHtf, ...sortedByTech]) {
              if (htfTargets.length >= 8) break;
              const symKey = s.symbol.toUpperCase();
              if (!htfSeen.has(symKey) && (htfTargets.length < 6 || prelimEligSet.has(symKey))) {
                htfSeen.add(symKey);
                htfTargets.push(s);
              }
            }

            const remainingFor4h = CYCLE_DEADLINE_MS - (Date.now() - cycleStartMs);
            if (remainingFor4h >= 4_500 && !cycleDeadline.signal.aborted && htfTargets.length > 0) {
              const htfStageBudget = linkAbortSignals(3_500, cycleDeadline.signal);
              const htfResults = await mapWithConcurrency(
                htfTargets,
                4,
                async (s) => {
                  const t = tickerBySym.get(s.symbol);
                  const klines1h = klines1hMap.get(s.symbol) || [];
                  const klines4h = await binanceClient
                    .getFuturesKlines(s.symbol, "4h", 60, envMode, {
                      timeoutMs: 3_000,
                      maxRetries: 0,
                      maxHosts: 2,
                      signal: htfStageBudget.signal,
                    })
                    .catch(() => []);
                  const htfBias =
                    klines4h.length >= 25
                      ? buildTechnicalSnapshot(s.symbol, klines4h, s.change24hPct, s.quoteVolume24h).trendBias
                      : "NEUTRAL";
                  return buildTechnicalSnapshot(
                    s.symbol,
                    klines1h,
                    t?.priceChangePercent ?? s.change24hPct,
                    t?.quoteVolume ?? s.quoteVolume24h,
                    htfBias,
                    fundingMap.get(s.symbol) ?? 0
                  );
                },
                htfStageBudget.signal
              );
              htfStageBudget.cleanup();
              const htfEnriched = htfResults
                .filter((r): r is { status: "fulfilled"; value: TechnicalSnapshot } => r.status === "fulfilled")
                .map((r) => r.value);
              const htfMap = new Map(htfEnriched.map((s) => [s.symbol.toUpperCase(), s]));
              finalSnapshots = prelimSnapshots.map((s) => htfMap.get(s.symbol.toUpperCase()) ?? s);
            } else {
              finalSnapshots = prelimSnapshots;
            }
            stageTimingsMs.klineScanMs = Date.now() - klineStart;
          }

          const finalBySym = new Map(finalSnapshots.map((s) => [s.symbol.toUpperCase(), s]));
          const allEvaluatedSnaps =
            prelimSnapshots.length > 0
              ? prelimSnapshots.map((s) => finalBySym.get(s.symbol.toUpperCase()) ?? s)
              : finalSnapshots;
          deepCount = Math.max(deepCount, allEvaluatedSnaps.length);
          const effectiveAvailForCheck =
            liveAvailBalance !== undefined && liveAvailBalance >= 0
              ? allocatedCapitalUsdt > 0
                ? Math.min(allocatedCapitalUsdt, liveAvailBalance)
                : liveAvailBalance
              : allocatedCapitalUsdt;

          const effectiveUsedMargin =
            requestedMode !== "PAPER" && liveAvailBalance !== undefined ? 0 : runtime.allocatedUsedUsdt;

          const eligibilityCfg = {
            availableUsdt: effectiveAvailForCheck,
            usedMarginUsdt: effectiveUsedMargin,
            configuredLeverage: futuresLeverage,
            noLeverageMode,
            maxRiskPerTradePct,
            maxExposurePct,
            openSymbols: openPositionSymbols,
          };

          const eligStart = Date.now();
          const eligibilityReport = evaluateMarketEligibilityBatch(
            snapshotsToEligibilityInputs(allEvaluatedSnaps, filtersMap),
            eligibilityCfg
          );
          stageTimingsMs.eligibilityMs = Date.now() - eligStart;
          runtime.lastEligibilityReport = eligibilityReport as unknown as Record<string, unknown>;

          const eligibleSet = new Set(eligibilityReport.results.filter((r) => r.eligible).map((r) => r.symbol));
          const eligibleSnaps = allEvaluatedSnaps
            .filter((s) => eligibleSet.has(s.symbol.toUpperCase()))
            .sort((a, b) => Math.abs(b.quantScore) - Math.abs(a.quantScore));

          const riskConfigBase = {
            allocatedCapitalUsdt,
            tradingMode: requestedMode,
            liveModeUnlocked: body.liveModeUnlocked === true,
            marketCategory: "FUTURES" as const,
            futuresLeverage,
            noLeverageMode,
            maxRiskPerTradePct,
            maxDailyLossPct: Number(body.maxDailyLossPct || 5.0),
            maxOpenPositions: Number(body.maxOpenPositions || 4),
            maxExposurePct,
            minRiskRewardRatio,
            liveAvailableBalanceUsdt: liveAvailBalance,
          };
          const runtimeSnapshot = {
            status: effectiveStatus,
            allocatedUsedUsdt: effectiveUsedMargin,
            dailyPnlUsdt: runtime.dailyPnlUsdt,
            openPositionsCount: runtime.openPositionsCount,
            openSymbols: openPositionSymbols,
            recentOrderTimestampsMs: {},
          };

          if (eligibleSnaps.length === 0) {
            const rankedZero = evaluateRankedCandidatesPipeline({
              totalMarketsAnalyzed: Math.max(scannedCount, allEvaluatedSnaps.length),
              allSnapshots: allEvaluatedSnaps,
              aiDecisions: [],
              filtersMap,
              eligibilityReport,
              eligibilityCfg,
              strategyRules,
              klines1hMap,
              riskEngine,
              riskConfigBase,
              runtimeSnapshot,
              minConfidence,
              minRiskRewardRatio,
              futuresLeverage,
              noLeverageMode,
              scannerCategory,
              watchlistPairs: requestedSymbols,
            });
            const fallbackSymbol =
              eligibilityReport.cheapestOverallSymbol || allEvaluatedSnaps[0]?.symbol || requestedSymbols[0] || "NONE";
            runtime.status = effectiveStatus;
            runtime.activeMode = requestedMode;
            runtime.cycleCount += 1;
            runtime.lastCycleTimestampMs = Date.now();
            runtime.lastActionSummary = eligibilityReport.summaryReason.slice(0, 260);
            runtime.lastRankedSelection = rankedZero.report as unknown as Record<string, unknown>;
            await vault.saveEngineRuntime(runtime);

            stageTimingsMs.totalMs = Date.now() - cycleStartMs;
            const zeroStageLogs = [
              {
                stage: "1_AUTH_AND_BALANCE",
                status: effectiveAvailForCheck > 0 ? "PASS" : "WARN",
                summary: `Mode=${requestedMode} | Scanner=${scannerCategory} | Leverage=${futuresLeverage}x${noLeverageMode ? " (NO_LEVERAGE)" : ""} | EffectiveAvail=$${effectiveAvailForCheck.toFixed(2)}`,
                durationMs: stageTimingsMs.marketDataMs ?? 0,
              },
              {
                stage: "2_MARKET_UNIVERSE_SCAN",
                status: "PASS",
                summary: `Scanned ${scannedCount} USD-M perpetual markets (${scannerCategory}); pool=${deepCount}`,
                durationMs: stageTimingsMs.preFilterMs ?? 0,
              },
              {
                stage: "3_MTF_TECHNICAL_ANALYSIS",
                status: allEvaluatedSnaps.length > 0 ? "PASS" : "FAIL",
                summary: `Analyzed ${allEvaluatedSnaps.length} contracts (1h+4h)`,
                durationMs: stageTimingsMs.klineScanMs ?? 0,
              },
              {
                stage: "4_CAPITAL_ELIGIBILITY_GATE",
                status: "FAIL",
                summary: eligibilityReport.summaryReason,
                durationMs: stageTimingsMs.eligibilityMs ?? 0,
              },
              {
                stage: "5_AI_STRATEGY_GATE",
                status: "SKIP",
                summary: "Skipped Gemini invocation because 0 markets met capital/exposure/risk requirements.",
                durationMs: 0,
              },
              {
                stage: "6_RISK_VALIDATION",
                status: "FAIL",
                summary: eligibilityReport.summaryReason,
                durationMs: 0,
              },
            ];
            return jsonResponse(request, env, 200, {
              decision: {
                action: "NO_TRADE",
                symbol: fallbackSymbol,
                confidence: 0,
                entryPrice: 0,
                stopLoss: 0,
                takeProfit: 0,
                positionFraction: 0,
                setupType: "NONE",
                recommendedLeverage: futuresLeverage,
                technicalSummary: "Minimum Order Eligibility Checker blocked all markets.",
                reasoning: eligibilityReport.summaryReason,
                rejectedPairs: eligibilityReport.results.map((r) => r.rejectionReason),
              },
              approved: false,
              reason: eligibilityReport.summaryReason,
              modelUsed: "eligibility-guard",
              computedNotionalUsdt: 0,
              effectiveLeverage: futuresLeverage,
              noLeverageMode,
              scannerCategory,
              scannedMarketsCount: scannedCount,
              deepAnalyzedCount: deepCount,
              eligibilityReport,
              rankedSelection: rankedZero.report,
              diagnosis: rankedZero.report.diagnosis,
              stageLogs: zeroStageLogs,
              cycleDurationMs: stageTimingsMs.totalMs,
              stageTimingsMs,
              serverTimestampMs: Date.now(),
            });
          }

          const remainingMs = CYCLE_DEADLINE_MS - (Date.now() - cycleStartMs);
          if (remainingMs < 3_500 || cycleDeadline.signal.aborted) {
            throw new GeminiTimeoutError(
              `Market scan consumed ${Date.now() - cycleStartMs}ms leaving insufficient budget for Gemini AI (${remainingMs}ms).`
            );
          }

          const rejectedReasons = eligibilityReport.results
            .filter((r) => !r.eligible)
            .map((r) => r.rejectionReason);

          const aiStart = Date.now();
          const gateway = new MultiProviderAiGateway(env);
          const aiTelemetryBefore = await vault.getAiTelemetry(uid);
          const preferredProvider =
            body.preferredProvider !== undefined || body.provider !== undefined
              ? String(body.preferredProvider || body.provider || "")
              : storedCfg.preferredProvider || gateway.defaultProviderMode();
          const preferredModel = String(body.modelId || storedCfg.preferredModel || "").trim();
          const allowProviderFailover =
            body.allowProviderFailover !== undefined
              ? body.allowProviderFailover !== false
              : storedCfg.allowProviderFailover ?? true;

          let rawAiDecisions: AiDecision[] = [];
          let aiMeta;
          try {
            const rankedAiRes = await gateway.analyzeMarketsRanked(
              {
                snapshots: eligibleSnaps,
                allocatedCapitalUsdt: effectiveAvailForCheck,
                usedCapitalUsdt: effectiveUsedMargin,
                openPositionSymbols,
                recentPerformanceSummary: `USD-M Futures Daily PnL: ${runtime.dailyPnlUsdt.toFixed(2)} USDT`,
                minConfidence,
                minRiskRewardRatio,
                allowNoTrade: body.allowNoTrade !== false,
                futuresLeverage,
                noLeverageMode,
                scannedMarketsCount: scannedCount,
                strategyRules,
                rejectedForEligibility: rejectedReasons,
                deadlineMs: remainingMs - 500,
                signal: cycleDeadline.signal,
              },
              {
                preferredProvider,
                modelId: preferredModel,
                allowProviderFailover,
                telemetry: aiTelemetryBefore,
              }
            );
            rawAiDecisions = rankedAiRes.decisions;
            aiMeta = rankedAiRes.meta;
            await vault.recordAiGatewayTelemetry(uid, aiMeta.attempts);
          } catch (aiErr) {
            if (aiErr instanceof AiGatewayFailureError) {
              await vault.recordAiGatewayTelemetry(uid, aiErr.attempts);
            }
            throw aiErr;
          }
          const modelUsed = `${aiMeta.providerUsed}:${aiMeta.resolvedModel}`;
          stageTimingsMs.geminiMs = Date.now() - aiStart;
          const aiDecisions = scanAllMarkets
            ? rawAiDecisions
            : rawAiDecisions.filter((d) => reqSet.has(d.symbol.toUpperCase()));

          // Fetch missing symbol filters for AI directional candidates if needed
          for (const aiDec of aiDecisions) {
            if (aiDec.action === "LONG" || aiDec.action === "SHORT") {
              const sym = aiDec.symbol.toUpperCase();
              if (!filtersMap.has(sym) && clientSnapshots.length === 0) {
                const fetchedF = await binanceClient.getFuturesSymbolFilters(sym, envMode).catch(() => null);
                if (fetchedF) {
                  filtersMap.set(sym, {
                    minNotional: fetchedF.minNotional,
                    minQty: fetchedF.minQty,
                    stepSize: fetchedF.stepSize,
                  });
                }
              }
            }
          }

          const ranked = evaluateRankedCandidatesPipeline({
            totalMarketsAnalyzed: Math.max(scannedCount, allEvaluatedSnaps.length),
            allSnapshots: allEvaluatedSnaps,
            aiDecisions,
            filtersMap,
            eligibilityReport,
            eligibilityCfg,
            strategyRules,
            klines1hMap,
            riskEngine,
            riskConfigBase,
            runtimeSnapshot,
            minConfidence,
            minRiskRewardRatio,
            futuresLeverage,
            noLeverageMode,
            scannerCategory,
            watchlistPairs: requestedSymbols,
          });

          const decision = ranked.selectedDecision;
          const validation = ranked.selectedValidation;

          runtime.status = effectiveStatus;
          runtime.activeMode = requestedMode;
          runtime.cycleCount += 1;
          runtime.lastCycleTimestampMs = Date.now();
          runtime.lastRankedSelection = ranked.report as unknown as Record<string, unknown>;
          runtime.lastActionSummary = `${decision.action} ${decision.symbol} (${scannerCategory}, ${validation.effectiveLeverage}x, scanned ${scannedCount}, ${ranked.report.validLongCount}L/${ranked.report.validShortCount}S/${ranked.report.rejectedCount}R) via ${modelUsed} (${validation.approved ? "APPROVED" : "BLOCKED"})`;
          await vault.saveEngineRuntime(runtime);

          stageTimingsMs.totalMs = Date.now() - cycleStartMs;
          const bullCount = allEvaluatedSnaps.filter((s) => s.quantScore > 0).length;
          const bearCount = allEvaluatedSnaps.filter((s) => s.quantScore < 0).length;
          const htfCount = allEvaluatedSnaps.filter((s) => s.htfTrendBias !== "NEUTRAL").length;
          const stageLogs = [
            {
              stage: "1_AUTH_AND_BALANCE",
              status: effectiveAvailForCheck > 0 ? "PASS" : "WARN",
              summary: `Mode=${requestedMode} | Scanner=${scannerCategory} | Leverage=${validation.effectiveLeverage}x${noLeverageMode ? " (NO_LEVERAGE)" : ""} | EffectiveAvail=$${effectiveAvailForCheck.toFixed(2)}`,
              durationMs: stageTimingsMs.marketDataMs ?? 0,
            },
            {
              stage: "2_MARKET_UNIVERSE_SCAN",
              status: "PASS",
              summary: `Scanned ${scannedCount} USD-M perpetual markets (${scannerCategory}); pool=${deepCount}`,
              durationMs: stageTimingsMs.preFilterMs ?? 0,
            },
            {
              stage: "3_MTF_TECHNICAL_ANALYSIS",
              status: "PASS",
              summary: `1h/4h+S/R telemetry on ${allEvaluatedSnaps.length} contracts (${bullCount} bullish, ${bearCount} bearish, ${htfCount} non-neutral 4h)`,
              durationMs: stageTimingsMs.klineScanMs ?? 0,
            },
            {
              stage: "4_CAPITAL_ELIGIBILITY_GATE",
              status: eligibleSnaps.length > 0 ? "PASS" : "FAIL",
              summary: `${eligibilityReport.eligibleCount}/${eligibilityReport.totalChecked} eligible | Cheapest=${eligibilityReport.cheapestEligibleSymbol ?? eligibilityReport.cheapestOverallSymbol ?? "N/A"}`,
              durationMs: stageTimingsMs.eligibilityMs ?? 0,
            },
            {
              stage: "5_AI_STRATEGY_GATE",
              status: ranked.report.validLongCount + ranked.report.validShortCount > 0 ? "PASS" : "WARN",
              summary: `Gateway=${aiMeta.providerUsed} (${aiMeta.resolvedModel}${aiMeta.failoverOccurred ? ", FAILOVER" : ""}) | Tokens=${aiMeta.tokenUsage.totalTokens} | ${ranked.report.validLongCount}L/${ranked.report.validShortCount}S valid, ${ranked.report.rejectedCount} rejected`,
              durationMs: stageTimingsMs.geminiMs ?? 0,
            },
            {
              stage: "6_RISK_VALIDATION",
              status: validation.approved ? "PASS" : "WARN",
              summary: `${decision.action} ${decision.symbol} @ ${validation.effectiveLeverage}x ($${validation.computedOrderNotionalUsdt.toFixed(2)}): ${validation.reason}`,
              durationMs: 0,
            },
          ];

          const telemetryAfterAnalyze = await vault.getAiTelemetry(uid);
          const analyzeReadiness = summarizeGatewayReadiness(
            gateway,
            telemetryAfterAnalyze,
            preferredProvider,
            preferredModel,
            allowProviderFailover,
            aiMeta
          );

          return jsonResponse(request, env, 200, {
            decision,
            approved: validation.approved,
            reason: validation.reason,
            modelUsed: aiMeta.resolvedModel,
            providerUsed: aiMeta.providerUsed,
            requestedProvider: aiMeta.requestedProvider,
            requestedModel: aiMeta.requestedModel,
            resolvedModel: aiMeta.resolvedModel,
            failoverOccurred: aiMeta.failoverOccurred,
            tokenUsage: aiMeta.tokenUsage,
            aiAttempts: aiMeta.attempts,
            aiGatewayOk: analyzeReadiness.gatewayOk,
            aiGatewayStatus: analyzeReadiness.gatewayStatus,
            aiActiveProvider: analyzeReadiness.activeProvider,
            aiActiveModel: analyzeReadiness.activeModel,
            aiSwitchReason: analyzeReadiness.switchReason,
            aiProvidersConfiguredCount: analyzeReadiness.configuredCount,
            aiProvidersReachableCount: analyzeReadiness.reachableCount,
            aiProvidersHealthyCount: analyzeReadiness.healthyCount,
            computedNotionalUsdt: validation.computedOrderNotionalUsdt,
            effectiveLeverage: validation.effectiveLeverage,
            noLeverageMode,
            scannerCategory,
            scannedMarketsCount: scannedCount,
            deepAnalyzedCount: deepCount,
            eligibilityReport,
            rankedSelection: ranked.report,
            diagnosis: ranked.report.diagnosis,
            stageLogs,
            cycleDurationMs: stageTimingsMs.totalMs,
            stageTimingsMs,
            serverTimestampMs: Date.now(),
          });
        } finally {
          cycleDeadline.cleanup();
        }
      }

      if (method === "POST" && path === "/api/v1/markets/eligibility") {
        const body = await readJsonBody(request, 256 * 1024);
        const runtime = await vault.getEngineRuntime(uid);
        const cfg = await vault.getEngineConfig(uid);
        const requestedSymbols: string[] = Array.isArray(body.symbols)
          ? body.symbols.map((s) => validateSymbol(s)).slice(0, 15)
          : cfg.watchlistPairs;
        const requestedMode =
          body.tradingMode === "TESTNET" || body.tradingMode === "LIVE" || body.tradingMode === "PAPER"
            ? body.tradingMode
            : cfg.tradingMode;
        const envMode: BinanceEnvironment = requestedMode === "TESTNET" ? "TESTNET" : "MAINNET";
        const noLeverageMode =
          body.noLeverageMode !== undefined ? body.noLeverageMode === true : Boolean(cfg.noLeverageMode);
        const futuresLeverage = noLeverageMode
          ? 1
          : Math.min(20, Math.max(1, Math.round(Number(body.futuresLeverage ?? cfg.futuresLeverage ?? 5))));
        const maxRiskPerTradePct = Math.max(0.1, Number(body.maxRiskPerTradePct || cfg.maxRiskPerTradePct || 1.5));
        const maxExposurePct = Math.max(5, Number(body.maxExposurePct || cfg.maxExposurePct || 80.0));
        const allocatedCapitalUsdt = Math.max(0, Number(body.allocatedCapitalUsdt ?? cfg.allocatedCapitalUsdt ?? 0));
        const openSymbols = Array.isArray(body.openPositionSymbols)
          ? body.openPositionSymbols.map((s) => String(s).toUpperCase())
          : (await vault.getTrackedPositions(uid)).map((p) => p.symbol);

        let liveAvailBalance: number | undefined =
          body.availableUsdt !== undefined && Number(body.availableUsdt) >= 0
            ? Number(body.availableUsdt)
            : undefined;
        if (requestedMode !== "PAPER" && liveAvailBalance === undefined) {
          const creds = await vault.getCredentials(uid);
          if (creds && creds.environment === envMode) {
            const acct = await binanceClient
              .getFuturesAccount(creds.apiKey, creds.apiSecret, creds.environment)
              .catch(() => null);
            if (acct) liveAvailBalance = acct.availableBalance;
          }
        }

        const effectiveAvail =
          liveAvailBalance !== undefined && liveAvailBalance >= 0
            ? allocatedCapitalUsdt > 0
              ? Math.min(allocatedCapitalUsdt, liveAvailBalance)
              : liveAvailBalance
            : allocatedCapitalUsdt;
        const effectiveUsedMargin =
          requestedMode !== "PAPER" && liveAvailBalance !== undefined ? 0 : runtime.allocatedUsedUsdt;

        const clientSnaps = parseClientSnapshots(body.marketSnapshots);
        const eligScannerCategory = normalizeScannerCategory(
          body.scannerCategory,
          body.scanAllMarkets !== undefined
            ? body.scanAllMarkets === true
            : cfg.scannerCategory
            ? cfg.scannerCategory !== "FAV"
            : cfg.scanAllMarkets
        );
        const eligScanBroad = eligScannerCategory !== "FAV";
        if (!eligScanBroad && requestedSymbols.length === 0 && clientSnaps.length === 0) {
          return jsonResponse(request, env, 200, {
            eligibleCount: 0,
            totalChecked: 0,
            availableUsdt: Number(Math.max(0, effectiveAvail - effectiveUsedMargin).toFixed(4)),
            effectiveLeverage: futuresLeverage,
            noLeverageMode,
            maxRiskPerTradePct,
            maxExposurePct,
            lowestMinRequiredCapitalUsdt: 0,
            summaryReason:
              "NO_WATCHLIST_MARKETS: No valid Watchlist markets selected. Star at least one pair in Favorites.",
            results: [],
            checkedAtMs: Date.now(),
          });
        }
        const clientFiltersMap = parseClientSymbolFilters(body.symbolFilters);
        const filtersMap =
          clientFiltersMap.size > 0
            ? clientFiltersMap
            : await binanceClient.getAllFuturesSymbolFiltersMap(envMode).catch(() => new Map());

        let snapshots = clientSnaps;
        if (snapshots.length === 0) {
          const rawTickers = await binanceClient
            .getFutures24hTickers(eligScanBroad ? [] : requestedSymbols, envMode)
            .catch(() => []);
          const tickers = eligScanBroad
            ? filterTickersByScannerCategory(
                rawTickers,
                eligScannerCategory,
                requestedSymbols,
                10_000_000,
                envMode === "TESTNET"
              ).slice(0, 24)
            : rawTickers;
          snapshots = tickers.map((t) => ({
            symbol: t.symbol,
            lastPrice: t.lastPrice,
            change24hPct: t.priceChangePercent,
            quoteVolume24h: t.quoteVolume,
            rsi14: 50,
            ema9: t.lastPrice,
            ema21: t.lastPrice,
            ema50: t.lastPrice,
            macdLine: 0,
            macdSignal: 0,
            atr14: t.lastPrice * 0.012,
            atrPct: 1.2,
            adx14: 20,
            vwap: t.lastPrice,
            vwapDistancePct: 0,
            bbPercentB: 0.5,
            emaAlignment: "MIXED" as const,
            recentSupport: t.lastPrice * 0.98,
            recentResistance: t.lastPrice * 1.02,
            priorSupport: t.lastPrice * 0.98,
            priorResistance: t.lastPrice * 1.02,
            breakoutSignal: "NONE" as const,
            breakoutStrength: 0,
            volumeSurgeRatio: 1,
            trendBias: "NEUTRAL" as const,
            htfTrendBias: "NEUTRAL" as const,
            fundingRatePct: 0,
            quantScore: 0,
          }));
        }

        const report = evaluateMarketEligibilityBatch(
          snapshotsToEligibilityInputs(snapshots, filtersMap),
          {
            availableUsdt: effectiveAvail,
            usedMarginUsdt: effectiveUsedMargin,
            configuredLeverage: futuresLeverage,
            noLeverageMode,
            maxRiskPerTradePct,
            maxExposurePct,
            openSymbols,
          }
        );
        return jsonResponse(request, env, 200, report);
      }

      if (method === "GET" && path === "/api/v1/performance") {
        const closedTrades = await vault.getClosedTrades(uid);
        const totalTrades = closedTrades.length;
        const wins = closedTrades.filter((t) => t.netPnlUsdt > 0).length;
        const losses = closedTrades.filter((t) => t.netPnlUsdt <= 0).length;
        const winRatePct = totalTrades > 0 ? Number(((wins / totalTrades) * 100).toFixed(2)) : 0;
        const grossProfit = closedTrades
          .filter((t) => t.netPnlUsdt > 0)
          .reduce((acc, t) => acc + t.netPnlUsdt, 0);
        const grossLossAbs = closedTrades
          .filter((t) => t.netPnlUsdt < 0)
          .reduce((acc, t) => acc + Math.abs(t.netPnlUsdt), 0);
        const netPnlUsdt = Number(closedTrades.reduce((acc, t) => acc + t.netPnlUsdt, 0).toFixed(4));
        const grossPnlUsdt = Number(closedTrades.reduce((acc, t) => acc + t.grossPnlUsdt, 0).toFixed(4));
        const totalFeesUsdt = Number(closedTrades.reduce((acc, t) => acc + t.feeUsdt, 0).toFixed(4));
        const profitFactor =
          grossLossAbs > 1e-9
            ? Number((grossProfit / grossLossAbs).toFixed(2))
            : grossProfit > 0
            ? 99.9
            : 0;
        const chronological = [...closedTrades].sort((a, b) => a.closedAtMs - b.closedAtMs);
        let equity = 0;
        let peak = 0;
        let maxDrawdownUsdt = 0;
        for (const t of chronological) {
          equity += t.netPnlUsdt;
          if (equity > peak) peak = equity;
          const dd = peak - equity;
          if (dd > maxDrawdownUsdt) maxDrawdownUsdt = dd;
        }
        const ddBase = Math.max(peak, 1);
        const maxDrawdownPct = totalTrades > 0 ? Number(Math.min(100, (maxDrawdownUsdt / ddBase) * 100).toFixed(2)) : 0;
        const avgDurationMs =
          totalTrades > 0
            ? Math.round(closedTrades.reduce((acc, t) => acc + Math.max(0, t.durationMs), 0) / totalTrades)
            : 0;
        return jsonResponse(request, env, 200, {
          trades: closedTrades,
          summary: {
            totalTrades,
            wins,
            losses,
            winRatePct,
            netPnlUsdt,
            grossPnlUsdt,
            totalFeesUsdt,
            profitFactor,
            maxDrawdownUsdt: Number(maxDrawdownUsdt.toFixed(4)),
            maxDrawdownPct,
            avgDurationMs,
          },
          serverTimestampMs: Date.now(),
        });
      }

      if (method === "POST" && path === "/api/v1/engine/config") {
        const body = await readJsonBody(request);
        const existingCfg = await vault.getEngineConfig(uid);
        const savedCfg = sanitizeEngineConfig(uid, body, existingCfg);
        await vault.saveEngineConfig(savedCfg);
        const runtime = await vault.getEngineRuntime(uid);
        runtime.allocatedCapitalUsdt = savedCfg.allocatedCapitalUsdt;
        runtime.activeMode = savedCfg.tradingMode;
        await vault.saveEngineRuntime(runtime);
        return jsonResponse(request, env, 200, { ok: true, config: savedCfg, serverTimestampMs: Date.now() });
      }

      if (method === "GET" && path === "/api/v1/engine/status") {
        const [runtime, config, trackedPositions, pendingNotifications, lastDiagnosticState] = await Promise.all([
          vault.getEngineRuntime(uid),
          vault.getEngineConfig(uid),
          vault.getTrackedPositions(uid),
          vault.getNotifications(uid),
          vault.getDiagnosticExecutionState(uid),
        ]);
        return jsonResponse(request, env, 200, {
          runtime,
          config,
          trackedPositions,
          pendingNotifications,
          lastDiagnosticState,
          serverTimestampMs: Date.now(),
        });
      }

      if (method === "POST" && path === "/api/v1/notifications/ack") {
        const body = await readJsonBody(request);
        const ids = Array.isArray(body.ids) ? body.ids.map((i) => String(i)) : [];
        const remaining = await vault.acknowledgeNotifications(uid, ids);
        return jsonResponse(request, env, 200, { acknowledged: ids.length, remainingCount: remaining.length });
      }

      if (method === "POST" && path === "/api/v1/engine/start") {
        const body = await readJsonBody(request);
        const mode = body.mode === "TESTNET" || body.mode === "LIVE" ? body.mode : "PAPER";

        let savedCfg = await vault.getEngineConfig(uid);
        if (body.config && typeof body.config === "object" && !Array.isArray(body.config)) {
          savedCfg = sanitizeEngineConfig(uid, { ...(body.config as Record<string, unknown>), tradingMode: mode }, savedCfg);
          await vault.saveEngineConfig(savedCfg);
        }

        const startScannerCat = normalizeScannerCategory(savedCfg.scannerCategory, savedCfg.scanAllMarkets);
        if (startScannerCat === "FAV" && savedCfg.watchlistPairs.length === 0 && mode !== "PAPER") {
          return jsonResponse(request, env, 400, {
            started: false,
            message: "No valid Watchlist markets selected. Star at least one USD-M Futures pair in Favorites before starting AI.",
          });
        }

        if (mode !== "PAPER") {
          const creds = await vault.getCredentials(uid);
          if (!creds) {
            return jsonResponse(request, env, 400, {
              started: false,
              message: "Connect Binance USD-M Futures credentials before starting Testnet/Live engine.",
            });
          }
          const check = await binanceClient.verifyFuturesAccountAndPermissions(
            creds.apiKey,
            creds.apiSecret,
            creds.environment,
            { timeoutMs: 5_000, maxRetries: 0, maxHosts: 2 }
          );
          if (!check.restrictions.futuresEnabled) {
            return jsonResponse(request, env, 403, {
              started: false,
              message: check.restrictions.futuresRestrictionReason || "Binance USD-M Futures trading is disabled.",
            });
          }
        } else {
          await binanceClient.getFutures24hTickers(savedCfg.watchlistPairs.slice(0, 1), "MAINNET", {
            timeoutMs: 4_500,
            maxRetries: 0,
            maxHosts: 2,
          });
        }
        const runtime = await vault.getEngineRuntime(uid);
        runtime.status = "RUNNING";
        runtime.activeMode = mode;
        runtime.lastCycleTimestampMs = Date.now();
        runtime.lastActionSummary = `Worker USD-M Futures engine verified and set to RUNNING (${mode}).`;
        await vault.saveEngineRuntime(runtime);
        return jsonResponse(request, env, 200, {
          started: true,
          message: `Cloudflare Worker USD-M Futures engine active in ${mode} mode.`,
        });
      }

      if (method === "POST" && (path === "/api/v1/engine/stop" || path === "/api/v1/engine/emergency-stop")) {
        const emergency = path.endsWith("emergency-stop");
        const runtime = await vault.getEngineRuntime(uid);
        runtime.status = emergency ? "EMERGENCY_HALT" : "STOPPED";
        runtime.lastActionSummary = emergency
          ? "EMERGENCY STOP activated: automated Futures execution halted."
          : "STOP AI activated.";
        await vault.saveEngineRuntime(runtime);
        return jsonResponse(request, env, 200, {
          status: runtime.status,
          message: emergency ? "Emergency stop activated on Cloudflare Worker." : "Engine stopped cleanly.",
        });
      }

      if (method === "POST" && path === "/api/v1/analytics/walk-forward") {
        const body = await readJsonBody(request);
        const rawWfSymbol = String(body.symbol || "").trim().toUpperCase();
        if (!rawWfSymbol) {
          return jsonResponse(request, env, 400, { error: "Select a USD-M Futures symbol before running walk-forward backtest." });
        }
        const symbol = validateSymbol(rawWfSymbol);
        const timeframe = ["15m", "1h", "4h", "1d"].includes(String(body.timeframe))
          ? String(body.timeframe)
          : "1h";
        const fastEma = Math.min(30, Math.max(3, Math.round(Number(body.fastEma || 9))));
        const slowEma = Math.min(100, Math.max(10, Math.round(Number(body.slowEma || 21))));
        const rsiBuyMax = Math.min(80, Math.max(40, Number(body.rsiBuyMax || 65)));
        const stopLossPct = Math.min(15, Math.max(0.5, Number(body.stopLossPct || 2.0)));
        const takeProfitPct = Math.min(40, Math.max(1.0, Number(body.takeProfitPct || 4.5)));
        const strategyName = String(body.strategyName || "EMA 9/21").slice(0, 80);

        const candles = await binanceClient.getFuturesKlines(symbol, timeframe, 300, "MAINNET");
        const report = runWalkForwardBacktest(candles, {
          strategyName,
          symbol,
          timeframe,
          fastEma,
          slowEma,
          rsiBuyMax,
          stopLossPct,
          takeProfitPct,
        });
        return jsonResponse(request, env, 200, report);
      }

      // --- Real-Money Independent Modules (AI Quick Trading & AI Signal Trading) ---
      if (method === "GET" && path === "/api/v1/modules/account") {
        const summary = await fetchRealModulesAccountSummary(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, summary);
      }

      if (method === "GET" && path === "/api/v1/modules/state") {
        const quickState = await vault.getModuleState(uid, "QUICK");
        const signalState = await vault.getModuleState(uid, "SIGNAL");
        return jsonResponse(request, env, 200, {
          quick: { ...quickState, stats: computeModuleStats(quickState.closedTrades) },
          signal: { ...signalState, stats: computeModuleStats(signalState.closedTrades) },
          syncedAtMs: Date.now(),
        });
      }

      if (method === "POST" && path === "/api/v1/modules/notifications/ack") {
        const body = await readJsonBody(request);
        const mod = String(body.module || "QUICK").toUpperCase() === "SIGNAL" ? "SIGNAL" : "QUICK";
        const ids = Array.isArray(body.ids) ? body.ids.map((x: unknown) => String(x)) : undefined;
        const updated = await ackModuleNotifications(uid, mod, vault, ids);
        return jsonResponse(request, env, 200, { ...updated, stats: computeModuleStats(updated.closedTrades) });
      }

      if (method === "POST" && path === "/api/v1/modules/quick/config") {
        const body = await readJsonBody(request);
        const updated = await updateModuleRiskConfig(uid, "QUICK", vault, {
          maxTradeAmountUsdt: body.maxTradeAmountUsdt !== undefined ? Number(body.maxTradeAmountUsdt) : undefined,
          maxDailyLossUsdt: body.maxDailyLossUsdt !== undefined ? Number(body.maxDailyLossUsdt) : undefined,
          leverage: body.leverage !== undefined ? Number(body.leverage) : undefined,
          marginType: body.marginType === "CROSSED" ? "CROSSED" : "ISOLATED",
          cooldownSeconds: body.cooldownSeconds !== undefined ? Number(body.cooldownSeconds) : undefined,
        });
        return jsonResponse(request, env, 200, { ...updated, stats: computeModuleStats(updated.closedTrades) });
      }

      if (method === "POST" && path === "/api/v1/modules/quick/open") {
        const body = await readJsonBody(request);
        const res = await openQuickLivePosition(uid, vault, binanceClient, {
          symbol: String(body.symbol || ""),
          direction: String(body.direction || "UP").toUpperCase() === "DOWN" ? "DOWN" : "UP",
          amountUsdt: Number(body.amountUsdt || 0),
          durationMinutes: Number(body.durationMinutes || 1),
          leverage: body.leverage !== undefined ? Number(body.leverage) : undefined,
          entryReason: typeof body.entryReason === "string" ? body.entryReason : undefined,
          aiConfidence: body.aiConfidence !== undefined ? Number(body.aiConfidence) : undefined,
          clientOrderId: typeof body.clientOrderId === "string" ? body.clientOrderId : undefined,
        });
        return jsonResponse(request, env, 200, {
          position: res.position,
          state: { ...res.state, stats: computeModuleStats(res.state.closedTrades) },
        });
      }

      if (method === "POST" && path === "/api/v1/modules/quick/close") {
        const body = await readJsonBody(request);
        const res = await closeQuickLivePosition(
          uid,
          vault,
          binanceClient,
          typeof body.positionId === "string" ? body.positionId : undefined,
          typeof body.reason === "string" ? body.reason : "Manual Close"
        );
        return jsonResponse(request, env, 200, {
          closedTrade: res.closedTrade,
          state: { ...res.state, stats: computeModuleStats(res.state.closedTrades) },
        });
      }

      if (method === "POST" && path === "/api/v1/modules/quick/sync") {
        const state = await syncModuleWithBinance(uid, "QUICK", vault, binanceClient);
        return jsonResponse(request, env, 200, { ...state, stats: computeModuleStats(state.closedTrades) });
      }

      if (method === "POST" && path === "/api/v1/modules/signal/config") {
        const body = await readJsonBody(request);
        const updated = await updateModuleRiskConfig(uid, "SIGNAL", vault, {
          maxTradeAmountUsdt: body.maxTradeAmountUsdt !== undefined ? Number(body.maxTradeAmountUsdt) : undefined,
          maxDailyLossUsdt: body.maxDailyLossUsdt !== undefined ? Number(body.maxDailyLossUsdt) : undefined,
          leverage: body.leverage !== undefined ? Number(body.leverage) : undefined,
          marginType: body.marginType === "CROSSED" ? "CROSSED" : "ISOLATED",
          maxOpenPositions: body.maxOpenPositions !== undefined ? Number(body.maxOpenPositions) : undefined,
          cooldownSeconds: body.cooldownSeconds !== undefined ? Number(body.cooldownSeconds) : undefined,
        });
        return jsonResponse(request, env, 200, { ...updated, stats: computeModuleStats(updated.closedTrades) });
      }

      if (method === "POST" && path === "/api/v1/modules/signal/open") {
        const body = await readJsonBody(request);
        const res = await openSignalLivePosition(uid, vault, binanceClient, {
          symbol: String(body.symbol || ""),
          side: String(body.side || "LONG").toUpperCase() === "SHORT" ? "SHORT" : "LONG",
          amountUsdt: Number(body.amountUsdt || 0),
          leverage: body.leverage !== undefined ? Number(body.leverage) : undefined,
          stopLoss: Number(body.stopLoss || 0),
          takeProfit: Number(body.takeProfit || 0),
          entryReason: typeof body.entryReason === "string" ? body.entryReason : undefined,
          aiConfidence: body.aiConfidence !== undefined ? Number(body.aiConfidence) : undefined,
          clientOrderId: typeof body.clientOrderId === "string" ? body.clientOrderId : undefined,
        });
        return jsonResponse(request, env, 200, {
          position: res.position,
          state: { ...res.state, stats: computeModuleStats(res.state.closedTrades) },
        });
      }

      if (method === "POST" && path === "/api/v1/modules/signal/close") {
        const body = await readJsonBody(request);
        const posId = String(body.positionId || "").trim();
        if (!posId) return jsonResponse(request, env, 400, { error: "positionId is required." });
        const res = await closeSignalLivePosition(
          uid,
          vault,
          binanceClient,
          posId,
          typeof body.reason === "string" ? body.reason : "Manual Close"
        );
        return jsonResponse(request, env, 200, {
          closedTrade: res.closedTrade,
          state: { ...res.state, stats: computeModuleStats(res.state.closedTrades) },
        });
      }

      if (method === "POST" && path === "/api/v1/modules/signal/sync") {
        const state = await syncModuleWithBinance(uid, "SIGNAL", vault, binanceClient);
        return jsonResponse(request, env, 200, { ...state, stats: computeModuleStats(state.closedTrades) });
      }

      // --- AI Micro Capital Growth Engine (Real Binance SPOT Only — Completely Independent) ---
      if (method === "GET" && path === "/api/v1/micro-growth/account") {
        const summary = await fetchMicroGrowthAccount(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, summary);
      }

      if (method === "GET" && path === "/api/v1/micro-growth/state") {
        const state = await vault.getMicroGrowthState(uid);
        return jsonResponse(request, env, 200, {
          ...state,
          stats: computeMicroGrowthStats(state.closedTrades, state.entryTimestampsMs, state.config),
        });
      }

      if (method === "POST" && path === "/api/v1/micro-growth/config") {
        const body = await readJsonBody(request);
        const updated = await updateMicroGrowthConfig(uid, vault, {
          maxAllocationPct: body.maxAllocationPct !== undefined ? Number(body.maxAllocationPct) : undefined,
          targetRiskPct: body.targetRiskPct !== undefined ? Number(body.targetRiskPct) : undefined,
          maxRiskPct: body.maxRiskPct !== undefined ? Number(body.maxRiskPct) : undefined,
          dailyMaxLossUsdt: body.dailyMaxLossUsdt !== undefined ? Number(body.dailyMaxLossUsdt) : undefined,
          dailyProfitTargetMinUsdt: body.dailyProfitTargetMinUsdt !== undefined ? Number(body.dailyProfitTargetMinUsdt) : undefined,
          dailyProfitTargetMaxUsdt: body.dailyProfitTargetMaxUsdt !== undefined ? Number(body.dailyProfitTargetMaxUsdt) : undefined,
          minNetRewardRisk: body.minNetRewardRisk !== undefined ? Number(body.minNetRewardRisk) : undefined,
          autoTradeEnabled: body.autoTradeEnabled !== undefined ? Boolean(body.autoTradeEnabled) : undefined,
          notificationsEnabled: body.notificationsEnabled !== undefined ? Boolean(body.notificationsEnabled) : undefined,
        });
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/v1/micro-growth/open") {
        const body = await readJsonBody(request);
        const res = await openMicroGrowthSpotPosition(uid, vault, binanceClient, {
          symbol: String(body.symbol || ""),
          stopLoss: Number(body.stopLoss || 0),
          takeProfit: Number(body.takeProfit || 0),
          entryReason: typeof body.entryReason === "string" ? body.entryReason : undefined,
          clientOrderId: typeof body.clientOrderId === "string" ? body.clientOrderId : undefined,
        });
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/micro-growth/close") {
        const body = await readJsonBody(request);
        const res = await closeMicroGrowthSpotPosition(
          uid,
          vault,
          binanceClient,
          typeof body.reason === "string" ? body.reason : "Manual Close"
        );
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/micro-growth/sync") {
        const state = await syncMicroGrowthWithBinance(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, state);
      }

      if (method === "POST" && path === "/api/v1/micro-growth/notifications/ack") {
        const body = await readJsonBody(request);
        const ids = Array.isArray(body.ids) ? body.ids.map((x: unknown) => String(x)) : undefined;
        const updated = await ackMicroGrowthNotifications(uid, vault, ids);
        return jsonResponse(request, env, 200, updated);
      }

      // --- AUTONOMOUS AI TRADING ENGINE (Real Binance SPOT Only — Backend State Machine) ---
      if (method === "GET" && path === "/api/v1/autonomous-spot/account") {
        const summary = await fetchAutonomousSpotAccount(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, summary);
      }

      if (method === "GET" && path === "/api/v1/autonomous-spot/state") {
        const state = await vault.getAutonomousSpotState(uid);
        return jsonResponse(request, env, 200, withAutonomousStats(state));
      }

      if (method === "POST" && path === "/api/v1/autonomous-spot/config") {
        const body = await readJsonBody(request);
        const updated = await updateAutonomousSpotConfig(uid, vault, {
          maxAllocationPct: body.maxAllocationPct !== undefined ? Number(body.maxAllocationPct) : undefined,
          riskPerTradePct: body.riskPerTradePct !== undefined ? Number(body.riskPerTradePct) : undefined,
          dailyMaxLossUsdt: body.dailyMaxLossUsdt !== undefined ? Number(body.dailyMaxLossUsdt) : undefined,
          maxTradesPerDay: body.maxTradesPerDay !== undefined ? Number(body.maxTradesPerDay) : undefined,
          minNetRewardRisk: body.minNetRewardRisk !== undefined ? Number(body.minNetRewardRisk) : undefined,
          maxSpreadPct: body.maxSpreadPct !== undefined ? Number(body.maxSpreadPct) : undefined,
          minQuoteVolume24h: body.minQuoteVolume24h !== undefined ? Number(body.minQuoteVolume24h) : undefined,
          cooldownSeconds: body.cooldownSeconds !== undefined ? Number(body.cooldownSeconds) : undefined,
          symbolAllowlist: Array.isArray(body.symbolAllowlist)
            ? body.symbolAllowlist.map((x: unknown) => String(x))
            : undefined,
        });
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/v1/autonomous-spot/start") {
        const updated = await startAutonomousSpotEngine(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/v1/autonomous-spot/stop") {
        const updated = await stopAutonomousSpotEngine(uid, vault);
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/v1/autonomous-spot/emergency-stop") {
        const updated = await emergencyStopAutonomousSpotEngine(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/v1/autonomous-spot/tick") {
        const updated = await tickAutonomousSpotEngine(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/v1/autonomous-spot/recover") {
        const updated = await recoverAutonomousSpotEngine(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, updated);
      }

      // --- AI MARKET INTELLIGENCE ENGINE (Read-Only Spot Scanner -> Independent Risk Engine) ---
      if (method === "GET" && path === "/api/v1/market-intelligence/state") {
        const state = await vault.getMarketIntelligenceState(uid);
        return jsonResponse(request, env, 200, state);
      }

      if (method === "POST" && path === "/api/v1/market-intelligence/config") {
        const body = await readJsonBody(request);
        const updated = await updateMarketIntelligenceConfig(uid, vault, {
          maxPairsToScan: body.maxPairsToScan !== undefined ? Number(body.maxPairsToScan) : undefined,
          minQuoteVolume24h: body.minQuoteVolume24h !== undefined ? Number(body.minQuoteVolume24h) : undefined,
          maxSpreadPct: body.maxSpreadPct !== undefined ? Number(body.maxSpreadPct) : undefined,
          maxAbsChange24hPct: body.maxAbsChange24hPct !== undefined ? Number(body.maxAbsChange24hPct) : undefined,
          minNetRewardRisk: body.minNetRewardRisk !== undefined ? Number(body.minNetRewardRisk) : undefined,
          minConfidencePct: body.minConfidencePct !== undefined ? Number(body.minConfidencePct) : undefined,
          requireStrictBothHtf:
            body.requireStrictBothHtf !== undefined ? Boolean(body.requireStrictBothHtf) : undefined,
          referenceNotionalUsdt:
            body.referenceNotionalUsdt !== undefined ? Number(body.referenceNotionalUsdt) : undefined,
          makerFeeRate: body.makerFeeRate !== undefined ? Number(body.makerFeeRate) : undefined,
          takerFeeRate: body.takerFeeRate !== undefined ? Number(body.takerFeeRate) : undefined,
          slippageRatePerSide:
            body.slippageRatePerSide !== undefined ? Number(body.slippageRatePerSide) : undefined,
          dedupWindowMinutes:
            body.dedupWindowMinutes !== undefined ? Number(body.dedupWindowMinutes) : undefined,
          symbolAllowlist: Array.isArray(body.symbolAllowlist)
            ? body.symbolAllowlist.map((x: unknown) => String(x))
            : undefined,
        });
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/v1/market-intelligence/scan") {
        const updated = await runMarketIntelligenceScan(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, updated);
      }

      if (method === "POST" && path === "/api/v1/market-intelligence/submit-to-risk") {
        const body = await readJsonBody(request);
        const candidateId = String(body.candidateId || "").trim();
        if (!candidateId) {
          return jsonResponse(request, env, 400, { error: "candidateId is required." });
        }
        const result = await sendCandidateToRiskEngine(uid, vault, binanceClient, candidateId);
        return jsonResponse(request, env, 200, result);
      }

      if (method === "POST" && path === "/api/v1/market-intelligence/calibration") {
        const body = await readJsonBody(request);
        const symbol = String(body.symbol || "BTCUSDT").trim().toUpperCase();
        const tfRaw = String(body.timeframe || "15m");
        const timeframe = tfRaw === "5m" || tfRaw === "1h" || tfRaw === "4h" ? tfRaw : "15m";
        const report = await runCalibrationCheck(uid, vault, binanceClient, symbol, timeframe);
        return jsonResponse(request, env, 200, report);
      }

      // --- CAPITAL PROTECTION & RISK MANAGEMENT ENGINE (REAL Binance Spot Only) ---
      if (method === "GET" && path === "/api/v1/capital-protection/state") {
        const state = await vault.getCapitalProtectionState(uid);
        const equity = state.dailyStartingEquityUsdt > 0 ? state.dailyStartingEquityUsdt : 4.5;
        return jsonResponse(request, env, 200, {
          ...state,
          daily: computeDailySnapshot(state, equity),
        });
      }

      if (method === "POST" && path === "/api/v1/capital-protection/config") {
        const body = await readJsonBody(request);
        const updated = await updateCapitalProtectionConfig(uid, vault, {
          targetRiskPct: body.targetRiskPct !== undefined ? Number(body.targetRiskPct) : undefined,
          maxRiskCeilingPct: body.maxRiskCeilingPct !== undefined ? Number(body.maxRiskCeilingPct) : undefined,
          dailyLossLimitPct: body.dailyLossLimitPct !== undefined ? Number(body.dailyLossLimitPct) : undefined,
          dailyLossAbsoluteCapUsdt:
            body.dailyLossAbsoluteCapUsdt !== undefined ? Number(body.dailyLossAbsoluteCapUsdt) : undefined,
          absoluteDailyLossCapEnabled:
            body.absoluteDailyLossCapEnabled !== undefined ? Boolean(body.absoluteDailyLossCapEnabled) : undefined,
          minNetRewardRisk: body.minNetRewardRisk !== undefined ? Number(body.minNetRewardRisk) : undefined,
          maxSpreadPct: body.maxSpreadPct !== undefined ? Number(body.maxSpreadPct) : undefined,
          slippageRatePerSide: body.slippageRatePerSide !== undefined ? Number(body.slippageRatePerSide) : undefined,
          cashReservePct: body.cashReservePct !== undefined ? Number(body.cashReservePct) : undefined,
          autoReduceUnprotectedExposure:
            body.autoReduceUnprotectedExposure !== undefined
              ? Boolean(body.autoReduceUnprotectedExposure)
              : undefined,
        });
        const equity = updated.dailyStartingEquityUsdt > 0 ? updated.dailyStartingEquityUsdt : 4.5;
        return jsonResponse(request, env, 200, {
          ...updated,
          daily: computeDailySnapshot(updated, equity),
        });
      }

      if (method === "POST" && path === "/api/v1/capital-protection/evaluate") {
        const body = await readJsonBody(request);
        const res = await evaluateProposalLive(uid, vault, binanceClient, {
          symbol: String(body.symbol || ""),
          stopLoss: Number(body.stopLoss || 0),
          takeProfit: Number(body.takeProfit || 0),
          requestedLeverage: body.requestedLeverage !== undefined ? Number(body.requestedLeverage) : undefined,
        });
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/capital-protection/execute") {
        const body = await readJsonBody(request);
        const res = await executeProtectedSpotOrder(uid, vault, binanceClient, {
          symbol: String(body.symbol || ""),
          stopLoss: Number(body.stopLoss || 0),
          takeProfit: Number(body.takeProfit || 0),
          requestedLeverage: body.requestedLeverage !== undefined ? Number(body.requestedLeverage) : undefined,
        });
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/capital-protection/reconcile") {
        const res = await reconcileCapitalProtectionWithBinance(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/capital-protection/alerts/ack") {
        const body = await readJsonBody(request);
        const ids = Array.isArray(body.ids) ? body.ids.map((x: unknown) => String(x)) : undefined;
        const updated = await ackCapitalProtectionAlerts(uid, vault, ids);
        return jsonResponse(request, env, 200, updated);
      }

      // --- PROFIT OPTIMIZATION ENGINE (Risk-Adjusted NET Spot Performance) ---
      if (method === "GET" && path === "/api/v1/profit-optimization/state") {
        const state = await vault.getProfitOptimizationState(uid);
        return jsonResponse(request, env, 200, buildProfitOptimizationResponse(state));
      }

      if (method === "POST" && path === "/api/v1/profit-optimization/config") {
        const body = await readJsonBody(request);
        const updated = await updateProfitOptimizationConfig(uid, vault, {
          startingCapitalBaseUsdt:
            body.startingCapitalBaseUsdt !== undefined ? Number(body.startingCapitalBaseUsdt) : undefined,
          capitalReservePct: body.capitalReservePct !== undefined ? Number(body.capitalReservePct) : undefined,
          baseRiskPct: body.baseRiskPct !== undefined ? Number(body.baseRiskPct) : undefined,
          minNetRewardRisk: body.minNetRewardRisk !== undefined ? Number(body.minNetRewardRisk) : undefined,
          dailyTargetMinUsdt: body.dailyTargetMinUsdt !== undefined ? Number(body.dailyTargetMinUsdt) : undefined,
          dailyTargetMaxUsdt: body.dailyTargetMaxUsdt !== undefined ? Number(body.dailyTargetMaxUsdt) : undefined,
          stopAfterSoftTargetReached:
            body.stopAfterSoftTargetReached !== undefined ? Boolean(body.stopAfterSoftTargetReached) : undefined,
          stopAtTargetBand:
            body.stopAtTargetBand === "MAX" ? "MAX" : body.stopAtTargetBand === "MIN" ? "MIN" : undefined,
          maxEntriesPerDay: body.maxEntriesPerDay !== undefined ? Number(body.maxEntriesPerDay) : undefined,
          maxSpreadPct: body.maxSpreadPct !== undefined ? Number(body.maxSpreadPct) : undefined,
          maxAtrPct: body.maxAtrPct !== undefined ? Number(body.maxAtrPct) : undefined,
          maxAtrSpikeRatio: body.maxAtrSpikeRatio !== undefined ? Number(body.maxAtrSpikeRatio) : undefined,
          makerFeeRate: body.makerFeeRate !== undefined ? Number(body.makerFeeRate) : undefined,
          takerFeeRate: body.takerFeeRate !== undefined ? Number(body.takerFeeRate) : undefined,
          slippageRatePerSide: body.slippageRatePerSide !== undefined ? Number(body.slippageRatePerSide) : undefined,
          trailingActivateAtR: body.trailingActivateAtR !== undefined ? Number(body.trailingActivateAtR) : undefined,
          trailingAtrMultiplier:
            body.trailingAtrMultiplier !== undefined ? Number(body.trailingAtrMultiplier) : undefined,
          trailingMinLockNetUsdt:
            body.trailingMinLockNetUsdt !== undefined ? Number(body.trailingMinLockNetUsdt) : undefined,
          cooldownAfterLossMinutes:
            body.cooldownAfterLossMinutes !== undefined ? Number(body.cooldownAfterLossMinutes) : undefined,
        });
        return jsonResponse(request, env, 200, buildProfitOptimizationResponse(updated));
      }

      if (method === "POST" && path === "/api/v1/profit-optimization/evaluate") {
        const body = await readJsonBody(request);
        const res = await evaluateProfitOptimizationLive(
          uid,
          vault,
          binanceClient,
          String(body.symbol || "SOLUSDT"),
          body.unrealizedPnlIgnoredUsdt !== undefined ? Number(body.unrealizedPnlIgnoredUsdt) : 0
        );
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/profit-optimization/trailing") {
        const body = await readJsonBody(request);
        const res = await evaluateProfitOptimizationTrailingLive(uid, vault, binanceClient, {
          symbol: String(body.symbol || "SOLUSDT"),
          entryPrice: Number(body.entryPrice || 0),
          peakPrice: Number(body.peakPrice || 0),
          currentStopLoss: Number(body.currentStopLoss || 0),
          initialStopLoss: Number(body.initialStopLoss || 0),
          quantity: Number(body.quantity || 0),
          currentPrice: body.currentPrice !== undefined ? Number(body.currentPrice) : undefined,
          atr14: body.atr14 !== undefined ? Number(body.atr14) : undefined,
        });
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/profit-optimization/record-trade") {
        const body = await readJsonBody(request);
        const res = await recordProfitOptimizationTrade(uid, vault, {
          symbol: String(body.symbol || "SOLUSDT"),
          entryPrice: Number(body.entryPrice || 0),
          exitPrice: Number(body.exitPrice || 0),
          quantity: Number(body.quantity || 0),
          entryFeeUsdt: body.entryFeeUsdt !== undefined ? Number(body.entryFeeUsdt) : undefined,
          exitFeeUsdt: body.exitFeeUsdt !== undefined ? Number(body.exitFeeUsdt) : undefined,
          slippageUsdt: body.slippageUsdt !== undefined ? Number(body.slippageUsdt) : undefined,
          expectedNetProfitUsdt:
            body.expectedNetProfitUsdt !== undefined ? Number(body.expectedNetProfitUsdt) : undefined,
          exitReason: body.exitReason !== undefined ? String(body.exitReason) : undefined,
          trailingUsed: body.trailingUsed !== undefined ? Boolean(body.trailingUsed) : undefined,
          openedAtMs: body.openedAtMs !== undefined ? Number(body.openedAtMs) : undefined,
          closedAtMs: body.closedAtMs !== undefined ? Number(body.closedAtMs) : undefined,
        });
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/profit-optimization/opportunities/followup") {
        const res = await refreshOpportunityFollowUps(uid, vault, binanceClient);
        return jsonResponse(request, env, 200, res);
      }

      // --- AI SELF-LEARNING & STRATEGY EVALUATION ENGINE ---
      if (method === "GET" && path === "/api/v1/self-learning/state") {
        const state = await vault.getSelfLearningState(uid);
        return jsonResponse(request, env, 200, buildSelfLearningResponse(state));
      }

      if (method === "POST" && path === "/api/v1/self-learning/journal") {
        const body = await readJsonBody(request);
        const snap = (body.snapshot && typeof body.snapshot === "object" ? body.snapshot : {}) as Record<string, unknown>;
        const res = await logCompletedTradeToJournal(uid, vault, {
          symbol: String(body.symbol || "SOLUSDT"),
          entryPrice: Number(body.entryPrice || 0),
          exitPrice: Number(body.exitPrice || 0),
          quantity: Number(body.quantity || 0),
          entryFeeUsdt: body.entryFeeUsdt !== undefined ? Number(body.entryFeeUsdt) : undefined,
          exitFeeUsdt: body.exitFeeUsdt !== undefined ? Number(body.exitFeeUsdt) : undefined,
          slippageUsdt: body.slippageUsdt !== undefined ? Number(body.slippageUsdt) : undefined,
          rMultipleNet: body.rMultipleNet !== undefined ? Number(body.rMultipleNet) : undefined,
          exitReason: body.exitReason !== undefined ? String(body.exitReason) : undefined,
          openedAtMs: body.openedAtMs !== undefined ? Number(body.openedAtMs) : undefined,
          closedAtMs: body.closedAtMs !== undefined ? Number(body.closedAtMs) : undefined,
          strategyVersionId: body.strategyVersionId !== undefined ? String(body.strategyVersionId) : undefined,
          snapshot: {
            htfBias: snap.htfBias === "BULLISH" || snap.htfBias === "BEARISH" ? snap.htfBias : "NEUTRAL",
            ema9: snap.ema9 !== undefined ? Number(snap.ema9) : undefined,
            ema21: snap.ema21 !== undefined ? Number(snap.ema21) : undefined,
            ema50: snap.ema50 !== undefined ? Number(snap.ema50) : undefined,
            rsi14: snap.rsi14 !== undefined ? Number(snap.rsi14) : undefined,
            macdHistogram: snap.macdHistogram !== undefined ? Number(snap.macdHistogram) : undefined,
            atrPct: snap.atrPct !== undefined ? Number(snap.atrPct) : undefined,
            spreadPct: snap.spreadPct !== undefined ? Number(snap.spreadPct) : undefined,
            volumeSurgeRatio: snap.volumeSurgeRatio !== undefined ? Number(snap.volumeSurgeRatio) : undefined,
            volatilityRegime:
              snap.volatilityRegime === "LOW" || snap.volatilityRegime === "HIGH" ? snap.volatilityRegime : "NORMAL",
            setupType: snap.setupType !== undefined ? String(snap.setupType) : undefined,
            pullbackConfirmed: snap.pullbackConfirmed !== undefined ? Boolean(snap.pullbackConfirmed) : undefined,
            peakUnrealizedPct: snap.peakUnrealizedPct !== undefined ? Number(snap.peakUnrealizedPct) : undefined,
            trailingActivated: snap.trailingActivated !== undefined ? Boolean(snap.trailingActivated) : undefined,
          },
        });
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/self-learning/report") {
        const state = await vault.getSelfLearningState(uid);
        const report = buildSelfLearningReport(state);
        const saved = await vault.saveSelfLearningState(uid, { ...state, lastLearningReport: report });
        return jsonResponse(request, env, 200, buildSelfLearningResponse(saved));
      }

      if (method === "POST" && path === "/api/v1/self-learning/versions") {
        const body = await readJsonBody(request);
        const params = (body.params && typeof body.params === "object" ? body.params : {}) as Record<string, unknown>;
        const res = await createCandidateStrategyVersion(uid, vault, {
          label: String(body.label || ""),
          description: body.description !== undefined ? String(body.description) : undefined,
          params,
          createdBy: body.createdBy === "AI_CANDIDATE_SANDBOXED" ? "AI_CANDIDATE_SANDBOXED" : "USER_MANUAL",
        });
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/self-learning/evaluate") {
        const body = await readJsonBody(request);
        const res = await evaluateCandidateVersionLive(uid, vault, binanceClient, {
          symbol: String(body.symbol || "SOLUSDT"),
          candidateVersionId: String(body.candidateVersionId || ""),
          folds: body.folds !== undefined ? Number(body.folds) : undefined,
          spreadPctApplied: body.spreadPctApplied !== undefined ? Number(body.spreadPctApplied) : undefined,
          feeRatePerSide: body.feeRatePerSide !== undefined ? Number(body.feeRatePerSide) : undefined,
          slippageRatePerSide: body.slippageRatePerSide !== undefined ? Number(body.slippageRatePerSide) : undefined,
        });
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/self-learning/versions/promote") {
        const body = await readJsonBody(request);
        const res = await promoteStrategyVersion(uid, vault, String(body.versionId || ""));
        return jsonResponse(request, env, 200, res);
      }

      if (method === "POST" && path === "/api/v1/self-learning/versions/rollback") {
        const body = await readJsonBody(request);
        const res = await rollbackStrategyVersion(uid, vault, String(body.versionId || ""));
        return jsonResponse(request, env, 200, res);
      }

      return jsonResponse(request, env, 404, { error: `Route not found: ${method} ${path}` });
    } catch (err) {
      const info = extractBinanceErrorDetails(err);
      console.error("[NEMOTRADE][WORKER] Request failed", {
        method,
        path,
        component: info.component,
        httpStatus: info.httpStatus,
        responseStatus: info.responseStatus,
        binanceCode: info.binanceCode,
        message: info.message,
      });
      const gatewayExtras =
        err instanceof AiGatewayFailureError
          ? {
              requestedProvider: err.requestedProvider,
              requestedModel: err.requestedModel,
              failoverOccurred: false,
              tokenUsage: err.tokenUsage,
              attempts: err.attempts,
            }
          : {};
      return jsonResponse(request, env, info.responseStatus, {
        error: info.message,
        component: info.component,
        httpStatus: info.httpStatus,
        binanceCode: info.binanceCode,
        geoRestricted: info.geoRestricted,
        wafBlocked: info.wafBlocked,
        recommendedAction: info.recommendedAction,
        diagnosis: buildDiagnosisFromError(info),
        ...gatewayExtras,
      });
    }
  },

  async scheduled(_event: ScheduledEventLike, env: WorkerEnv, ctx: ExecutionContextLike): Promise<void> {
    const vault = new FreePlanStorageVault(env);
    const binanceClient = new BinanceFuturesClient();
    binanceClient.setGlobalExposureLimitsFromEnv(env);
    ctx.waitUntil(
      (async () => {
        const users = await vault.listRegisteredUsers();
        for (const uid of users.slice(0, 10)) {
          await runScheduledUserCycle(uid, env, vault).catch(() => {
            // Isolate per-user cron failures
          });
          await monitorAllModulesForUser(uid, vault, binanceClient).catch(() => {
            // Isolate independent Quick/Signal module monitoring failures
          });
          await monitorMicroGrowthForUser(uid, vault, binanceClient).catch(() => {
            // Isolate independent Micro Capital Growth Engine monitoring failures
          });
          await monitorAutonomousSpotForUser(uid, vault, binanceClient).catch(() => {
            // Isolate independent Autonomous AI Trading Engine tick/recovery failures
          });
        }
      })()
    );
  },
};
