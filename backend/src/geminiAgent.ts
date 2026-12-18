import { linkAbortSignals } from "./rateLimit";
import { TechnicalSnapshot } from "./technicalAnalysis";

export type AiSetupType =
  | "TREND_CONTINUATION"
  | "BREAKOUT"
  | "PULLBACK_RECLAIM"
  | "MEAN_REVERSION"
  | "NONE";

export interface AiDecision {
  action: "LONG" | "SHORT" | "HOLD" | "NO_TRADE" | "BUY" | "SELL";
  symbol: string;
  confidence: number;
  entryPrice: number;
  stopLoss: number;
  takeProfit: number;
  positionFraction: number;
  setupType?: AiSetupType;
  recommendedLeverage?: number;
  technicalSummary: string;
  reasoning: string;
  rejectedPairs: string[];
}

export interface StrategyRulePromptDto {
  name: string;
  symbol: string;
  timeframe: string;
  fastEma: number;
  slowEma: number;
  rsiBuyMax: number;
  requireMacd: boolean;
  requireVwap: boolean;
}

export interface AiPromptContext {
  snapshots: TechnicalSnapshot[];
  allocatedCapitalUsdt: number;
  usedCapitalUsdt: number;
  openPositionSymbols: string[];
  recentPerformanceSummary: string;
  minConfidence: number;
  minRiskRewardRatio?: number;
  allowNoTrade: boolean;
  futuresLeverage?: number;
  noLeverageMode?: boolean;
  scannedMarketsCount?: number;
  strategyRules?: StrategyRulePromptDto[];
  rejectedForEligibility?: string[];
  deadlineMs?: number;
  signal?: AbortSignal;
}

export class GeminiTimeoutError extends Error {
  readonly httpStatus = 504;
  readonly component = "GEMINI_AI_TIMEOUT";
  constructor(message: string) {
    super(message);
    this.name = "GeminiTimeoutError";
  }
}

export class GeminiUpstreamError extends Error {
  readonly httpStatus: number;
  readonly upstreamStatus: number;
  readonly component: string;
  readonly transient: boolean;
  readonly modelAttempted: string;

  constructor(
    message: string,
    upstreamStatus: number,
    modelAttempted: string,
    transient = true
  ) {
    super(message);
    this.name = "GeminiUpstreamError";
    this.upstreamStatus = upstreamStatus;
    this.httpStatus = upstreamStatus === 503 || upstreamStatus === 429 ? upstreamStatus : 502;
    this.component =
      upstreamStatus === 503
        ? "GEMINI_AI_UNAVAILABLE"
        : upstreamStatus === 429
        ? "GEMINI_AI_RATE_LIMITED"
        : "GEMINI_AI_ERROR";
    this.transient = transient;
    this.modelAttempted = modelAttempted;
  }
}

export const DEFAULT_PRIMARY_GEMINI_MODEL = "gemini-4-hydrogen";
export const FALLBACK_GEMINI_MODEL = "gemini-3.5-flash-lite";
export const SUPPORTED_GEMINI_MODELS = [
  "gemini-4-hydrogen",
  "gemini-3.8-flash",
  "gemini-3.5-flash-lite",
  "gemini-4-argon",
] as const;
const GA_EMERGENCY_FALLBACK_MODELS = ["gemini-2.5-flash", "gemini-2.5-flash-lite"] as const;
const PRIMARY_TIMEOUT_MS = 10_000;
const FALLBACK_TIMEOUT_MS = 8_000;

function sleepWithSignal(ms: number, signal?: AbortSignal): Promise<void> {
  if (ms <= 0) return Promise.resolve();
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      const e = new Error("Aborted");
      e.name = "AbortError";
      reject(e);
      return;
    }
    const timer = setTimeout(() => {
      signal?.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    const onAbort = () => {
      clearTimeout(timer);
      const e = new Error("Aborted");
      e.name = "AbortError";
      reject(e);
    };
    signal?.addEventListener("abort", onAbort, { once: true });
  });
}

function parseGeminiApiErrorSummary(status: number, rawBody: string): string {
  const trimmed = (rawBody || "").trim();
  if (trimmed.startsWith("{")) {
    try {
      const parsed = JSON.parse(trimmed) as { error?: { message?: string; status?: string } };
      const msg = String(parsed?.error?.message || "").replace(/\s+/g, " ").trim();
      const errStatus = String(parsed?.error?.status || "").trim();
      if (msg) {
        return errStatus ? `${errStatus}: ${msg.slice(0, 180)}` : msg.slice(0, 180);
      }
    } catch {
      // Fall back to sanitized raw slice
    }
  }
  return trimmed.replace(/\s+/g, " ").slice(0, 180) || `HTTP ${status}`;
}

export class GeminiAgentClient {
  private readonly primaryModel: string;

  constructor(
    private readonly apiKey: string,
    private readonly baseUrl: string,
    modelId: string
  ) {
    this.primaryModel = GeminiAgentClient.sanitizeSupportedModel(modelId);
  }

  static sanitizeSupportedModel(raw: string): string {
    const clean = (raw || "").trim().toLowerCase();
    if (clean.includes("3.5-flash-lite")) return "gemini-3.5-flash-lite";
    if (clean.includes("3.8-flash")) return "gemini-3.8-flash";
    if (clean.includes("4-argon")) return "gemini-4-argon";
    if (clean.includes("4-hydrogen")) return "gemini-4-hydrogen";
    return DEFAULT_PRIMARY_GEMINI_MODEL;
  }

  static buildFailoverChain(primaryModel: string): string[] {
    const ordered = [
      GeminiAgentClient.sanitizeSupportedModel(primaryModel),
      "gemini-3.8-flash",
      "gemini-3.5-flash-lite",
      "gemini-4-argon",
      "gemini-4-hydrogen",
      ...GA_EMERGENCY_FALLBACK_MODELS,
    ];
    return Array.from(new Set(ordered));
  }

  private static thinkingConfigFor(modelName: string): Record<string, unknown> {
    if (modelName.startsWith("gemini-2.5")) {
      return { thinkingBudget: 0 };
    }
    // Only gemini-3.5-flash-lite supports MINIMAL; gemini-3.8-flash, gemini-4-hydrogen, and gemini-4-argon require LOW+.
    const level = modelName === "gemini-3.5-flash-lite" ? "MINIMAL" : "LOW";
    return { thinkingLevel: level };
  }

  private static isTransientHttpStatus(status: number): boolean {
    return status === 408 || status === 429 || status === 500 || status === 502 || status === 503 || status === 504;
  }

  private async callGenerateContent(
    modelName: string,
    systemInstruction: string,
    parts: Array<{ text: string } | { inlineData: { mimeType: string; data: string } }>,
    temperature: number,
    maxOutputTokens: number,
    timeoutMs: number,
    responseMimeType?: string,
    historyContents: Array<{ role: "user" | "model"; parts: Array<{ text: string }> }> = [],
    externalSignal?: AbortSignal,
    omitThinkingConfig = false
  ): Promise<{ text: string; status: number }> {
    const linked = linkAbortSignals(timeoutMs, externalSignal);
    try {
      const endpoint = `${this.baseUrl.replace(/\/+$/, "")}/models/${encodeURIComponent(
        modelName
      )}:generateContent?key=${encodeURIComponent(this.apiKey)}`;

      const generationConfig: Record<string, unknown> = {
        temperature,
        maxOutputTokens,
      };
      if (!omitThinkingConfig) {
        generationConfig.thinkingConfig = GeminiAgentClient.thinkingConfigFor(modelName);
      }
      if (responseMimeType) {
        generationConfig.responseMimeType = responseMimeType;
      }

      const res = await fetch(endpoint, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        signal: linked.signal,
        body: JSON.stringify({
          systemInstruction: { parts: [{ text: systemInstruction }] },
          contents: [...historyContents, { role: "user", parts }],
          generationConfig,
        }),
      });

      if (!res.ok) {
        const errText = await res.text();
        const summary = parseGeminiApiErrorSummary(res.status, errText);
        if (
          res.status === 400 &&
          !omitThinkingConfig &&
          summary.toLowerCase().includes("thinking") &&
          !externalSignal?.aborted &&
          !linked.didTimeout()
        ) {
          linked.cleanup();
          return await this.callGenerateContent(
            modelName,
            systemInstruction,
            parts,
            temperature,
            maxOutputTokens,
            Math.max(1_500, timeoutMs),
            responseMimeType,
            historyContents,
            externalSignal,
            true
          );
        }
        const isRecoverableThinking400 = res.status === 400 && summary.toLowerCase().includes("thinking");
        const transient =
          GeminiAgentClient.isTransientHttpStatus(res.status) || res.status === 404 || isRecoverableThinking400;
        throw new GeminiUpstreamError(
          `Gemini API HTTP ${res.status} (${modelName}): ${summary}`,
          res.status,
          modelName,
          transient
        );
      }

      const json = (await res.json()) as {
        candidates?: Array<{ content?: { parts?: Array<{ text?: string }> } }>;
      };
      const text =
        json.candidates?.[0]?.content?.parts
          ?.map((p) => p.text || "")
          .join("")
          .trim() || "";
      return { text, status: res.status };
    } catch (err) {
      if (linked.didTimeout() || externalSignal?.aborted || (err instanceof Error && err.name === "AbortError")) {
        throw new GeminiTimeoutError(`Gemini model ${modelName} timed out after ${timeoutMs}ms.`);
      }
      throw err;
    } finally {
      linked.cleanup();
    }
  }

  private async runWithFailover(
    systemInstruction: string,
    userTextOrParts: string | Array<{ text: string } | { inlineData: { mimeType: string; data: string } }>,
    temperature: number,
    maxOutputTokens: number,
    responseMimeType: string | undefined = "application/json",
    historyContents: Array<{ role: "user" | "model"; parts: Array<{ text: string }> }> = [],
    budgetOpts: {
      deadlineMs?: number;
      signal?: AbortSignal;
      preferMinimalThinking?: boolean;
      probeMode?: boolean;
      preferFastModelOnTightDeadline?: boolean;
    } = {}
  ): Promise<{ text: string; modelUsed: string; latencyMs: number }> {
    const parts = typeof userTextOrParts === "string" ? [{ text: userTextOrParts }] : userTextOrParts;
    const start = Date.now();
    const totalBudget = Math.max(20, budgetOpts.deadlineMs ?? PRIMARY_TIMEOUT_MS + FALLBACK_TIMEOUT_MS);
    const tightDeadline = !budgetOpts.probeMode && totalBudget <= 3_500;
    const standardChain = GeminiAgentClient.buildFailoverChain(this.primaryModel);
    const candidates = budgetOpts.probeMode
      ? Array.from(
          new Set([
            this.primaryModel,
            "gemini-3.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-3.8-flash",
            "gemini-4-argon",
            ...GA_EMERGENCY_FALLBACK_MODELS,
          ])
        )
      : tightDeadline && budgetOpts.preferFastModelOnTightDeadline
      ? Array.from(new Set(["gemini-3.5-flash-lite", "gemini-2.5-flash", this.primaryModel]))
      : tightDeadline
      ? [this.primaryModel]
      : budgetOpts.preferFastModelOnTightDeadline && totalBudget <= 5_500
      ? Array.from(new Set(["gemini-3.5-flash-lite", "gemini-2.5-flash", ...standardChain]))
      : standardChain;

    const attemptedModels: string[] = [];
    let lastError: unknown = null;
    let lastUpstreamError: GeminiUpstreamError | null = null;
    let sawTransient503Or429 = false;
    const minAttemptFloorMs = budgetOpts.probeMode ? 1_800 : 2_500;

    for (let i = 0; i < candidates.length; i++) {
      const modelName = candidates[i];
      const elapsed = Date.now() - start;
      const remaining = totalBudget - elapsed;
      if (i > 0 && (remaining < minAttemptFloorMs || budgetOpts.signal?.aborted)) {
        break;
      }

      const attemptBudget = budgetOpts.probeMode
        ? i === candidates.length - 1
          ? remaining
          : Math.min(i === 0 ? 3_500 : 3_200, Math.max(minAttemptFloorMs, Math.round(remaining * 0.48)))
        : tightDeadline
        ? i === candidates.length - 1
          ? remaining
          : Math.max(1_500, Math.round(remaining * 0.52))
        : Math.min(
            i === 0 ? PRIMARY_TIMEOUT_MS : FALLBACK_TIMEOUT_MS,
            i === candidates.length - 1 ? remaining : Math.max(minAttemptFloorMs, Math.round(remaining * 0.55))
          );

      attemptedModels.push(modelName);
      try {
        const res = await this.callGenerateContent(
          modelName,
          systemInstruction,
          parts,
          temperature,
          maxOutputTokens,
          attemptBudget,
          responseMimeType,
          historyContents,
          budgetOpts.signal,
          false
        );
        return { text: res.text, modelUsed: modelName, latencyMs: Date.now() - start };
      } catch (err) {
        if (budgetOpts.signal?.aborted) {
          throw err instanceof GeminiTimeoutError
            ? err
            : new GeminiTimeoutError("Gemini AI request aborted by cycle deadline.");
        }
        lastError = err;
        if (err instanceof GeminiUpstreamError) {
          if (err.upstreamStatus === 503 || err.upstreamStatus === 429) {
            sawTransient503Or429 = true;
            lastUpstreamError = err;
          } else if (!lastUpstreamError) {
            lastUpstreamError = err;
          }
          if (!err.transient || err.upstreamStatus === 401 || err.upstreamStatus === 403) {
            throw err;
          }
        } else if (!(err instanceof GeminiTimeoutError) && !(err instanceof Error && err.name === "AbortError")) {
          // Non-timeout, non-HTTP error (e.g., network/TLS failure) - allow failover across remaining models
        }

        if (tightDeadline && i === candidates.length - 1) {
          throw err;
        }

        const postElapsed = Date.now() - start;
        const postRemaining = totalBudget - postElapsed;
        if (i < candidates.length - 1 && postRemaining >= 4_500 && sawTransient503Or429) {
          await sleepWithSignal(120 + Math.floor(Math.random() * 100), budgetOpts.signal);
        }
      }
    }

    // One quick jittered retry on the fastest flash model if all models hit 503/429 quickly and budget remains
    const remainingForRetry = totalBudget - (Date.now() - start);
    if (!tightDeadline && sawTransient503Or429 && remainingForRetry >= 4_500 && !budgetOpts.signal?.aborted) {
      const retryModel = candidates.includes("gemini-3.8-flash")
        ? "gemini-3.8-flash"
        : candidates.includes("gemini-3.5-flash-lite")
        ? "gemini-3.5-flash-lite"
        : this.primaryModel;
      await sleepWithSignal(350 + Math.floor(Math.random() * 150), budgetOpts.signal);
      const retryBudget = Math.max(2_500, totalBudget - (Date.now() - start));
      if (retryBudget >= 2_500) {
        try {
          const retryRes = await this.callGenerateContent(
            retryModel,
            systemInstruction,
            parts,
            temperature,
            maxOutputTokens,
            Math.min(FALLBACK_TIMEOUT_MS, retryBudget),
            responseMimeType,
            historyContents,
            budgetOpts.signal,
            false
          );
          return { text: retryRes.text, modelUsed: retryModel, latencyMs: Date.now() - start };
        } catch (retryErr) {
          lastError = retryErr;
          if (retryErr instanceof GeminiUpstreamError) {
            lastUpstreamError = retryErr;
          }
        }
      }
    }

    if (lastUpstreamError && (lastUpstreamError.upstreamStatus === 503 || lastUpstreamError.upstreamStatus === 429)) {
      throw new GeminiUpstreamError(
        `Gemini AI temporarily overloaded (HTTP ${lastUpstreamError.upstreamStatus} across ${attemptedModels.join(", ")}): ${lastUpstreamError.message.replace(/^Gemini API HTTP \d+ \([^)]+\):\s*/, "")}`,
        lastUpstreamError.upstreamStatus,
        attemptedModels.join(","),
        true
      );
    }

    throw lastError instanceof Error ? lastError : new Error("Gemini AI request failed across all fallback models.");
  }

  async testConnectivity(
    budgetOpts: { deadlineMs?: number; signal?: AbortSignal } = {}
  ): Promise<{
    ok: boolean;
    latencyMs: number;
    modelUsed?: string;
    message: string;
    httpStatus?: number;
    component?: string;
  }> {
    if (!this.apiKey) {
      return {
        ok: false,
        latencyMs: 0,
        modelUsed: this.primaryModel,
        httpStatus: 500,
        component: "GEMINI_API_KEY_MISSING",
        message: "Server GEMINI_API_KEY secret is not configured. Configure GEMINI_API_KEY in Cloudflare Worker Secrets.",
      };
    }
    const start = Date.now();
    try {
      const result = await this.runWithFailover(
        'Respond strictly with valid JSON: {"status":"ready"}',
        "Confirm institutional USD-M Futures quantitative agent readiness.",
        0.0,
        128,
        "application/json",
        [],
        {
          deadlineMs: budgetOpts.deadlineMs ?? 9_000,
          signal: budgetOpts.signal,
          probeMode: true,
        }
      );
      return {
        ok: true,
        latencyMs: result.latencyMs,
        modelUsed: result.modelUsed,
        httpStatus: 200,
        component: "GEMINI_AI_ENGINE",
        message: `Connected to ${result.modelUsed} (${result.latencyMs}ms)`,
      };
    } catch (err) {
      const httpStatus =
        err instanceof GeminiTimeoutError
          ? 504
          : err instanceof GeminiUpstreamError
          ? err.httpStatus
          : 502;
      const component =
        err instanceof GeminiTimeoutError
          ? err.component
          : err instanceof GeminiUpstreamError
          ? err.component
          : "GEMINI_AI_ERROR";
      const message = err instanceof Error ? err.message : "Network error contacting Gemini AI Agent";
      console.error("[NEMOTRADE][GEMINI] Connectivity test failed", {
        model: this.primaryModel,
        httpStatus,
        component,
        latencyMs: Date.now() - start,
        message,
      });
      return {
        ok: false,
        latencyMs: Date.now() - start,
        modelUsed: this.primaryModel,
        httpStatus,
        component,
        message,
      };
    }
  }

  async chatWithContextStrictOrFailover(
    systemPrompt: string,
    userPrompt: string,
    temperature: number,
    maxOutputTokens: number,
    responseMimeType: string | undefined,
    history: Array<{ isUser: boolean; text: string }> = [],
    opts: { deadlineMs?: number; signal?: AbortSignal; allowModelFailover?: boolean } = {}
  ): Promise<{ text: string; modelUsed: string; latencyMs: number }> {
    if (!this.apiKey) {
      throw new Error("Server GEMINI_API_KEY secret is not configured on Cloudflare Worker.");
    }
    const historyContents = history
      .filter((h) => h.text && h.text.trim().length > 0)
      .slice(-8)
      .map((h) => ({
        role: (h.isUser ? "user" : "model") as "user" | "model",
        parts: [{ text: h.text.slice(0, 2000) }],
      }));
    if (opts.allowModelFailover === false) {
      const start = Date.now();
      const res = await this.callGenerateContent(
        this.primaryModel,
        systemPrompt,
        [{ text: userPrompt }],
        temperature,
        maxOutputTokens,
        opts.deadlineMs ?? 9_500,
        responseMimeType,
        historyContents,
        opts.signal,
        false
      );
      return { text: res.text, modelUsed: this.primaryModel, latencyMs: Date.now() - start };
    }
    return this.runWithFailover(
      systemPrompt,
      userPrompt,
      temperature,
      maxOutputTokens,
      responseMimeType,
      historyContents,
      {
        deadlineMs: opts.deadlineMs,
        signal: opts.signal,
        preferFastModelOnTightDeadline: opts.allowModelFailover !== false,
      }
    );
  }

  async chatWithContext(
    question: string,
    contextSummary: string,
    history: Array<{ isUser: boolean; text: string }> = []
  ): Promise<{ text: string; modelUsed: string; latencyMs: number }> {
    if (!this.apiKey) {
      throw new Error("Server GEMINI_API_KEY secret is not configured on Cloudflare Worker.");
    }
    const systemPrompt = [
      "You are the Autonomous AI Quant Strategist for NEMOTRADE AI, an institutional Binance USD-M Perpetual Futures trading specialist with zero tolerance for fabrication.",
      "Rules:",
      "1. Automated and manual execution uses Binance USD-M Perpetual Futures ONLY (LONG / SHORT / NO_TRADE, Isolated/Cross leverage, funding rate & liquidation awareness).",
      "2. Reference exact Mark/Last prices, EMA 9/21/50 stack, ADX14 trend strength, VWAP distance, RSI14, MACD, Bollinger %B, Funding Rate, ATR volatility stops, and exact Risk/Reward.",
      "3. Never fabricate prices or ask for/output API keys or secrets.",
    ].join("\n");

    const historyContents = history
      .filter((h) => h.text && h.text.trim().length > 0)
      .slice(-8)
      .map((h) => ({
        role: (h.isUser ? "user" : "model") as "user" | "model",
        parts: [{ text: h.text.slice(0, 2000) }],
      }));

    const turnMessage = `Live Portfolio & Binance USD-M Futures Telemetry:\n${contextSummary}\n\nTrader Question:\n${question}\n\nProvide a crisp, actionable, institutional Futures analysis.`;

    return this.runWithFailover(systemPrompt, turnMessage, 0.2, 2048, undefined, historyContents);
  }

  async analyzeChartVision(opts: {
    imageBase64: string;
    mimeType: string;
    note: string;
    liveTickerContext: string;
    minConfidence: number;
    minRiskRewardRatio: number;
  }): Promise<{ vision: Record<string, unknown>; modelUsed: string; latencyMs: number }> {
    if (!this.apiKey) {
      throw new Error("Server GEMINI_API_KEY secret is not configured on Cloudflare Worker.");
    }
    const systemPrompt = [
      "You are the NEMOTRADE AI Vision Quant Engine — an institutional USD-M Perpetual Futures chart-reading specialist.",
      "Return strictly valid JSON with keys:",
      '{"symbol":"<DETECTED_SYMBOL>","marketType":"PERP","detectedPrice":0,"detectedMa60":0,"action":"LONG|SHORT|NO_TRADE","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"supportLevel":0,"resistanceLevel":0,"patternDetected":"...","volumeAnalysis":"...","invalidationCondition":"...","reasoning":"..."}',
      "Geometry MUST obey: LONG => StopLoss < EntryPrice < TakeProfit; SHORT => TakeProfit < EntryPrice < StopLoss.",
    ].join("\n");

    const instruction = [
      "Inspect this trading chart screenshot carefully and produce a zero-error USD-M Futures directional verdict.",
      opts.note ? `Trader Context Note: ${opts.note}` : "",
      opts.liveTickerContext ? `Live Binance USD-M Futures Telemetry Match:\n${opts.liveTickerContext}` : "",
      `Minimum confidence: ${opts.minConfidence} | Minimum R:R: ${opts.minRiskRewardRatio}`,
    ]
      .filter(Boolean)
      .join("\n");

    const { text, modelUsed, latencyMs } = await this.runWithFailover(
      systemPrompt,
      [
        { inlineData: { mimeType: opts.mimeType || "image/jpeg", data: opts.imageBase64 } },
        { text: instruction },
      ],
      0.1,
      2048,
      "application/json"
    );

    const startIdx = text.indexOf("{");
    const endIdx = text.lastIndexOf("}");
    if (startIdx === -1 || endIdx === -1 || endIdx <= startIdx) {
      throw new Error("Vision AI Agent did not return valid JSON.");
    }
    const vision = JSON.parse(text.slice(startIdx, endIdx + 1)) as Record<string, unknown>;
    return { vision, modelUsed, latencyMs };
  }

  async analyzeMarkets(
    ctx: AiPromptContext,
    temperature = 0.15
  ): Promise<{ decision: AiDecision; modelUsed: string; latencyMs: number }> {
    if (!this.apiKey) {
      throw new Error("Server GEMINI_API_KEY secret is not configured on Cloudflare Worker.");
    }

    const maxLev = ctx.noLeverageMode ? 1 : Math.min(20, Math.max(1, ctx.futuresLeverage ?? 5));
    const minRr = Math.max(1.0, ctx.minRiskRewardRatio || 1.8);
    const hasCustomStrategies = Array.isArray(ctx.strategyRules) && ctx.strategyRules.length > 0;
    const systemPrompt = [
      `You are the Autonomous AI Quant Engine for NEMOTRADE AI — an institutional Binance USD-M Perpetual Futures strategist (user max leverage ${maxLev}x${ctx.noLeverageMode || maxLev === 1 ? " — NO LEVERAGE MODE" : ""}).`,
      maxLev === 1
        ? "- NO LEVERAGE MODE (1x) IS ACTIVE: recommendedLeverage MUST be strictly 1. Never escalate leverage."
        : "",
      "Core Quant Playbook:",
      "- USD-M Perpetual Futures ONLY: output LONG (bullish: StopLoss < Entry < TakeProfit), SHORT (bearish: TakeProfit < Entry < StopLoss), HOLD, or NO_TRADE.",
      "- Multi-Market Selectivity: from all scanned markets, select ONLY the single highest-probability opportunity where 1h EMA 9/21/50 stack, 4h Higher-Timeframe trendBias (htfTrendBias), MACD momentum, VWAP side (vwapDistancePct), and quantScore align cleanly.",
      "- Regime Awareness (ADX14): ADX14 >= 22 favors TREND_CONTINUATION / BREAKOUT; ADX14 < 18 is choppy range — choose NO_TRADE unless Bollinger %B extreme (<0.12 or >0.88) offers clean MEAN_REVERSION.",
      "- Multi-Layer Confluence (Trend + Technical + S/R Breakout + Risk): weigh priorSupport/priorResistance, breakoutSignal & breakoutStrength with volume surge alongside 1h/4h bias.",
      "- Funding Rate Squeeze Intelligence: avoid chasing crowded longs when fundingRatePct > +0.05%; avoid chasing crowded shorts when fundingRatePct < -0.05%.",
      `- Structural ATR Risk Geometry: anchor SL at 1.4x–2.2x ATR14 (or beyond recentSupport / recentResistance) and TP so Risk/Reward >= ${minRr.toFixed(2)}. Keep SL well inside liquidation distance.`,
      hasCustomStrategies
        ? "- Active Strategy Gate: active user Strategy Rules are attached — satisfy all enabled EMA/RSI/MACD/VWAP conditions before returning LONG/SHORT, otherwise return NO_TRADE."
        : "",
      "- Never trade blindly: select NO_TRADE whenever setup quality, liquidity, strategy confluence, or R:R is suboptimal.",
      `- Minimum confidence required for entry: ${ctx.minConfidence}. Never invent prices; use exact lastPrice and support/resistance from telemetry.`,
      "You MUST return strictly valid JSON matching:",
      `{"action":"LONG|SHORT|HOLD|NO_TRADE","symbol":"<SYMBOL_FROM_TELEMETRY>","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"positionFraction":0.0,"setupType":"TREND_CONTINUATION|BREAKOUT|PULLBACK_RECLAIM|MEAN_REVERSION|NONE","recommendedLeverage":${maxLev},"technicalSummary":"...","reasoning":"...","rejectedPairs":["..."]}`,
    ]
      .filter(Boolean)
      .join("\n");

    const compactSnaps = this.selectBalancedTelemetry(ctx.snapshots, 10).map((s) => ({
      symbol: s.symbol,
      lastPrice: s.lastPrice,
      change24hPct: Number(s.change24hPct.toFixed(2)),
      quoteVol24hM: Number((s.quoteVolume24h / 1_000_000).toFixed(1)),
      rsi14: Number(s.rsi14.toFixed(1)),
      ema9: s.ema9,
      ema21: s.ema21,
      ema50: s.ema50,
      macdHist: Number((s.macdLine - s.macdSignal).toFixed(4)),
      atr14: s.atr14,
      atrPct: Number(s.atrPct.toFixed(2)),
      adx14: Number(s.adx14.toFixed(1)),
      vwapDistPct: Number(s.vwapDistancePct.toFixed(2)),
      bbPctB: Number(s.bbPercentB.toFixed(2)),
      emaAlign: s.emaAlignment,
      support: s.recentSupport,
      resistance: s.recentResistance,
      priorSupport: s.priorSupport,
      priorResistance: s.priorResistance,
      breakout: s.breakoutSignal,
      breakoutStr: s.breakoutStrength,
      volSurge: Number(s.volumeSurgeRatio.toFixed(2)),
      bias1h: s.trendBias,
      bias4h: s.htfTrendBias,
      fundingPct: Number(s.fundingRatePct.toFixed(4)),
      quantScore: s.quantScore,
    }));

    const userPayload = {
      marketCategory: "FUTURES",
      maxFuturesLeverage: maxLev,
      minRiskRewardRatio: minRr,
      scannedMarketsCount: ctx.scannedMarketsCount ?? ctx.snapshots.length,
      allocatedCapitalUsdt: ctx.allocatedCapitalUsdt,
      usedCapitalUsdt: ctx.usedCapitalUsdt,
      openPositionSymbols: ctx.openPositionSymbols,
      recentPerformanceSummary: ctx.recentPerformanceSummary,
      allowNoTrade: ctx.allowNoTrade,
      activeStrategyRules: ctx.strategyRules || [],
      skippedIneligibleMarkets: (ctx.rejectedForEligibility || []).slice(0, 6),
      marketTelemetry: compactSnaps,
    };

    const { text, modelUsed, latencyMs } = await this.runWithFailover(
      systemPrompt,
      JSON.stringify(userPayload),
      temperature,
      1024,
      "application/json",
      [],
      {
        deadlineMs: ctx.deadlineMs ?? 15_000,
        signal: ctx.signal,
        preferMinimalThinking: true,
      }
    );

    const parsed = this.extractAndValidateJson(text, maxLev);
    return { decision: parsed, modelUsed, latencyMs };
  }

  async analyzeMarketsRanked(
    ctx: AiPromptContext,
    temperature = 0.15
  ): Promise<{ decisions: AiDecision[]; decision: AiDecision; modelUsed: string; latencyMs: number }> {
    if (!this.apiKey) {
      throw new Error("Server GEMINI_API_KEY secret is not configured on Cloudflare Worker.");
    }

    const maxLev = ctx.noLeverageMode ? 1 : Math.min(20, Math.max(1, ctx.futuresLeverage ?? 5));
    const minRr = Math.max(1.0, ctx.minRiskRewardRatio || 1.8);
    const hasCustomStrategies = Array.isArray(ctx.strategyRules) && ctx.strategyRules.length > 0;
    const systemPrompt = [
      `You are the Autonomous Multi-Candidate AI Quant Engine for NEMOTRADE AI — an institutional Binance USD-M Perpetual Futures strategist (user max leverage ${maxLev}x${ctx.noLeverageMode || maxLev === 1 ? " — NO LEVERAGE MODE" : ""}).`,
      maxLev === 1
        ? "- NO LEVERAGE MODE (1x) IS ACTIVE: recommendedLeverage MUST be strictly 1 for all candidates. Never increase leverage."
        : "",
      "Core Quant Playbook:",
      "- Evaluate EVERY market in marketTelemetry independently — DO NOT stop after evaluating only one symbol.",
      "- Output a ranked `candidates` array (up to 12 entries) sorted in DESCENDING signal quality order (#1 best setup first), evaluating BOTH bullish LONG and bearish SHORT setups fairly.",
      "- Each candidate must specify `action`: LONG (StopLoss < Entry < TakeProfit), SHORT (TakeProfit < Entry < StopLoss), or NO_TRADE.",
      "- Multi-Market Selectivity: score 4 layers: Trend (1h EMA 9/21/50 + 4h htfTrendBias + ADX14), Technical (RSI/MACD/VWAP/volSurge), S/R & Breakout (priorSupport/priorResistance, breakoutSignal/breakoutStrength), and Risk (liquidity + Funding Rate crowding).",
      `- Structural ATR Risk Geometry: anchor SL at 1.4x–2.2x ATR14 (inside liquidation distance) and TP so Risk/Reward >= ${minRr.toFixed(2)}.`,
      hasCustomStrategies
        ? "- Active Strategy Gate: check all enabled user Strategy Rules per symbol; mark NO_TRADE if rules are not satisfied."
        : "",
      `- Minimum confidence required for entry: ${ctx.minConfidence}. Never fabricate prices or force weak chop into LONG/SHORT.`,
      "Return strictly valid JSON matching:",
      `{"candidates":[{"action":"LONG|SHORT|NO_TRADE","symbol":"<SYMBOL_FROM_TELEMETRY>","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"positionFraction":0.0,"setupType":"TREND_CONTINUATION|BREAKOUT|PULLBACK_RECLAIM|MEAN_REVERSION|NONE","recommendedLeverage":${maxLev},"technicalSummary":"...","reasoning":"...","rejectedPairs":[]}],"rejectedPairs":["..."]}`,
    ]
      .filter(Boolean)
      .join("\n");

    const compactSnaps = this.selectBalancedTelemetry(ctx.snapshots, 12).map((s) => ({
      symbol: s.symbol,
      lastPrice: s.lastPrice,
      change24hPct: Number(s.change24hPct.toFixed(2)),
      quoteVol24hM: Number((s.quoteVolume24h / 1_000_000).toFixed(1)),
      rsi14: Number(s.rsi14.toFixed(1)),
      ema9: s.ema9,
      ema21: s.ema21,
      ema50: s.ema50,
      macdHist: Number((s.macdLine - s.macdSignal).toFixed(4)),
      atr14: s.atr14,
      atrPct: Number(s.atrPct.toFixed(2)),
      adx14: Number(s.adx14.toFixed(1)),
      vwapDistPct: Number(s.vwapDistancePct.toFixed(2)),
      bbPctB: Number(s.bbPercentB.toFixed(2)),
      emaAlign: s.emaAlignment,
      support: s.recentSupport,
      resistance: s.recentResistance,
      priorSupport: s.priorSupport,
      priorResistance: s.priorResistance,
      breakout: s.breakoutSignal,
      breakoutStr: s.breakoutStrength,
      volSurge: Number(s.volumeSurgeRatio.toFixed(2)),
      bias1h: s.trendBias,
      bias4h: s.htfTrendBias,
      fundingPct: Number(s.fundingRatePct.toFixed(4)),
      quantScore: s.quantScore,
    }));

    const userPayload = {
      marketCategory: "FUTURES",
      maxFuturesLeverage: maxLev,
      minRiskRewardRatio: minRr,
      scannedMarketsCount: ctx.scannedMarketsCount ?? ctx.snapshots.length,
      allocatedCapitalUsdt: ctx.allocatedCapitalUsdt,
      usedCapitalUsdt: ctx.usedCapitalUsdt,
      openPositionSymbols: ctx.openPositionSymbols,
      recentPerformanceSummary: ctx.recentPerformanceSummary,
      allowNoTrade: ctx.allowNoTrade,
      activeStrategyRules: ctx.strategyRules || [],
      skippedIneligibleMarkets: (ctx.rejectedForEligibility || []).slice(0, 6),
      marketTelemetry: compactSnaps,
    };

    const { text, modelUsed, latencyMs } = await this.runWithFailover(
      systemPrompt,
      JSON.stringify(userPayload),
      temperature,
      1536,
      "application/json",
      [],
      {
        deadlineMs: ctx.deadlineMs ?? 15_000,
        signal: ctx.signal,
      }
    );

    const decisions = this.extractRankedCandidatesJson(text, maxLev);
    const primary = decisions[0];
    return { decisions, decision: primary, modelUsed, latencyMs };
  }

  private selectBalancedTelemetry(snapshots: TechnicalSnapshot[], limit: number): TechnicalSnapshot[] {
    if (snapshots.length <= limit) return snapshots;
    const bullish = [...snapshots]
      .filter((s) => s.quantScore > 0)
      .sort((a, b) => b.quantScore - a.quantScore);
    const bearish = [...snapshots]
      .filter((s) => s.quantScore < 0)
      .sort((a, b) => a.quantScore - b.quantScore);
    const ordered: TechnicalSnapshot[] = [];
    const seen = new Set<string>();
    const half = Math.floor(limit / 2);
    for (let i = 0; i < half; i++) {
      if (i < bullish.length && !seen.has(bullish[i].symbol)) {
        seen.add(bullish[i].symbol);
        ordered.push(bullish[i]);
      }
      if (i < bearish.length && !seen.has(bearish[i].symbol)) {
        seen.add(bearish[i].symbol);
        ordered.push(bearish[i]);
      }
    }
    const byStrength = [...snapshots].sort((a, b) => Math.abs(b.quantScore) - Math.abs(a.quantScore));
    for (const snap of byStrength) {
      if (ordered.length >= limit) break;
      if (!seen.has(snap.symbol)) {
        seen.add(snap.symbol);
        ordered.push(snap);
      }
    }
    return ordered.slice(0, limit);
  }

  private validateDecisionObject(raw: Record<string, unknown>, maxLev = 20, fallbackRejected: string[] = []): AiDecision {
    const rawAction = String(raw.action || "").toUpperCase();
    const action = rawAction === "BUY" ? "LONG" : rawAction === "SELL" ? "SHORT" : rawAction;
    if (!["LONG", "SHORT", "HOLD", "NO_TRADE"].includes(action)) {
      throw new Error(`Invalid AI action: ${rawAction}`);
    }
    const symbol = String(raw.symbol || "").toUpperCase();
    if (!/^[A-Z0-9]{3,20}$/.test(symbol)) {
      throw new Error(`Invalid AI symbol: ${symbol}`);
    }
    const confidence = Number(raw.confidence);
    const entryPrice = Number(raw.entryPrice);
    const stopLoss = Number(raw.stopLoss);
    const takeProfit = Number(raw.takeProfit);
    const positionFraction = Number(raw.positionFraction);
    if (
      !Number.isFinite(confidence) ||
      confidence < 0 ||
      confidence > 1 ||
      !Number.isFinite(entryPrice) ||
      entryPrice < 0 ||
      !Number.isFinite(stopLoss) ||
      stopLoss < 0 ||
      !Number.isFinite(takeProfit) ||
      takeProfit < 0 ||
      !Number.isFinite(positionFraction) ||
      positionFraction < 0 ||
      positionFraction > 1
    ) {
      throw new Error("Invalid numeric bounds in AI decision payload.");
    }
    const validSetups = ["TREND_CONTINUATION", "BREAKOUT", "PULLBACK_RECLAIM", "MEAN_REVERSION", "NONE"];
    const setupRaw = String(raw.setupType || "NONE").toUpperCase();
    const setupType = (validSetups.includes(setupRaw) ? setupRaw : "NONE") as AiSetupType;
    const recLevNum = Number(raw.recommendedLeverage);
    const recommendedLeverage = Number.isFinite(recLevNum) && recLevNum >= 1
      ? Math.min(maxLev, Math.max(1, Math.round(recLevNum)))
      : maxLev;

    return {
      action: action as AiDecision["action"],
      symbol,
      confidence,
      entryPrice,
      stopLoss,
      takeProfit,
      positionFraction,
      setupType,
      recommendedLeverage,
      technicalSummary: String(raw.technicalSummary || "Analyzed.").slice(0, 600),
      reasoning: String(raw.reasoning || "Institutional Futures evaluation.").slice(0, 1200),
      rejectedPairs: Array.isArray(raw.rejectedPairs)
        ? raw.rejectedPairs.map((x) => String(x)).slice(0, 15)
        : fallbackRejected,
    };
  }

  extractRankedCandidatesJson(rawContent: string, maxLev = 20): AiDecision[] {
    const startIdx = rawContent.indexOf("{");
    const endIdx = rawContent.lastIndexOf("}");
    if (startIdx === -1 || endIdx === -1 || endIdx <= startIdx) {
      throw new Error("AI Agent response did not contain a valid JSON object.");
    }
    const raw = JSON.parse(rawContent.slice(startIdx, endIdx + 1)) as Record<string, unknown>;
    const topRejected = Array.isArray(raw.rejectedPairs)
      ? raw.rejectedPairs.map((x) => String(x)).slice(0, 15)
      : [];
    if (Array.isArray(raw.candidates) && raw.candidates.length > 0) {
      const valid: AiDecision[] = [];
      const seen = new Set<string>();
      for (const item of raw.candidates) {
        if (typeof item !== "object" || item === null) continue;
        try {
          const parsed = this.validateDecisionObject(item as Record<string, unknown>, maxLev, topRejected);
          if (!seen.has(parsed.symbol)) {
            seen.add(parsed.symbol);
            valid.push(parsed);
          }
        } catch {
          // Skip malformed item cleanly
        }
      }
      if (valid.length > 0) return valid;
    }
    return [this.validateDecisionObject(raw, maxLev, topRejected)];
  }

  extractAndValidateJson(rawContent: string, maxLev = 20): AiDecision {
    const startIdx = rawContent.indexOf("{");
    const endIdx = rawContent.lastIndexOf("}");
    if (startIdx === -1 || endIdx === -1 || endIdx <= startIdx) {
      throw new Error("AI Agent response did not contain a valid JSON object.");
    }
    const raw = JSON.parse(rawContent.slice(startIdx, endIdx + 1)) as Record<string, unknown>;
    if (Array.isArray(raw.candidates) && raw.candidates.length > 0) {
      const ranked = this.extractRankedCandidatesJson(rawContent, maxLev);
      return ranked[0];
    }
    return this.validateDecisionObject(raw, maxLev);
  }
}
