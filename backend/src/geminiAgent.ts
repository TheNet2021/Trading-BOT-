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

export const DEFAULT_PRIMARY_GEMINI_MODEL = "gemini-4-hydrogen";
export const FALLBACK_GEMINI_MODEL = "gemini-3.5-flash-lite";
const PRIMARY_TIMEOUT_MS = 11_000;
const FALLBACK_TIMEOUT_MS = 9_000;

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

  private static thinkingLevelFor(modelName: string, preferMinimal = false): "MINIMAL" | "LOW" {
    if (preferMinimal) return "MINIMAL";
    return modelName === "gemini-3.5-flash-lite" ? "MINIMAL" : "LOW";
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
    preferMinimalThinking = false
  ): Promise<{ text: string; status: number }> {
    const linked = linkAbortSignals(timeoutMs, externalSignal);
    try {
      const endpoint = `${this.baseUrl.replace(/\/+$/, "")}/models/${encodeURIComponent(
        modelName
      )}:generateContent?key=${encodeURIComponent(this.apiKey)}`;

      const generationConfig: Record<string, unknown> = {
        temperature,
        maxOutputTokens,
        thinkingConfig: {
          thinkingLevel: GeminiAgentClient.thinkingLevelFor(modelName, preferMinimalThinking),
        },
      };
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
        const err = new Error(`Gemini API HTTP ${res.status}: ${errText.slice(0, 200)}`) as Error & {
          status?: number;
        };
        err.status = res.status;
        throw err;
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
    budgetOpts: { deadlineMs?: number; signal?: AbortSignal; preferMinimalThinking?: boolean } = {}
  ): Promise<{ text: string; modelUsed: string; latencyMs: number }> {
    const parts = typeof userTextOrParts === "string" ? [{ text: userTextOrParts }] : userTextOrParts;
    const start = Date.now();
    const totalBudget = Math.max(20, budgetOpts.deadlineMs ?? PRIMARY_TIMEOUT_MS + FALLBACK_TIMEOUT_MS);
    const primaryBudget =
      totalBudget <= 3_500
        ? totalBudget
        : Math.max(2_500, Math.min(PRIMARY_TIMEOUT_MS, Math.round(totalBudget * 0.65)));

    try {
      const primary = await this.callGenerateContent(
        this.primaryModel,
        systemInstruction,
        parts,
        temperature,
        maxOutputTokens,
        primaryBudget,
        responseMimeType,
        historyContents,
        budgetOpts.signal,
        budgetOpts.preferMinimalThinking ?? false
      );
      return { text: primary.text, modelUsed: this.primaryModel, latencyMs: Date.now() - start };
    } catch (err) {
      if (budgetOpts.signal?.aborted) {
        throw err instanceof GeminiTimeoutError
          ? err
          : new GeminiTimeoutError("Gemini AI request aborted by cycle deadline.");
      }
      const status = (err as { status?: number })?.status;
      const isTimeout = err instanceof GeminiTimeoutError || (err instanceof Error && err.name === "AbortError");
      const transient = isTimeout || (typeof status === "number" && GeminiAgentClient.isTransientHttpStatus(status));
      const elapsed = Date.now() - start;
      const remaining = totalBudget - elapsed;
      if (!transient || this.primaryModel === FALLBACK_GEMINI_MODEL || remaining < 3_000) {
        throw err;
      }
      const fallbackBudget = Math.min(FALLBACK_TIMEOUT_MS, remaining);
      const fallback = await this.callGenerateContent(
        FALLBACK_GEMINI_MODEL,
        systemInstruction,
        parts,
        temperature,
        maxOutputTokens,
        fallbackBudget,
        responseMimeType,
        historyContents,
        budgetOpts.signal,
        true
      );
      return { text: fallback.text, modelUsed: FALLBACK_GEMINI_MODEL, latencyMs: Date.now() - start };
    }
  }

  async testConnectivity(): Promise<{ ok: boolean; latencyMs: number; modelUsed?: string; message: string }> {
    if (!this.apiKey) {
      return {
        ok: false,
        latencyMs: 0,
        modelUsed: this.primaryModel,
        message: "Server GEMINI_API_KEY secret is not configured. Configure GEMINI_API_KEY in Cloudflare Worker Secrets.",
      };
    }
    const start = Date.now();
    try {
      const result = await this.runWithFailover(
        'Respond strictly with valid JSON: {"status":"ready"}',
        "Confirm institutional USD-M Futures quantitative agent readiness.",
        0.0,
        256
      );
      return { ok: true, latencyMs: result.latencyMs, modelUsed: result.modelUsed, message: `Connected to ${result.modelUsed}` };
    } catch (err) {
      return {
        ok: false,
        latencyMs: Date.now() - start,
        modelUsed: this.primaryModel,
        message: err instanceof Error ? err.message : "Network error contacting Gemini AI Agent",
      };
    }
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
      '{"symbol":"BTCUSDT","marketType":"PERP","detectedPrice":0,"detectedMa60":0,"action":"LONG|SHORT|NO_TRADE","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"supportLevel":0,"resistanceLevel":0,"patternDetected":"...","volumeAnalysis":"...","invalidationCondition":"...","reasoning":"..."}',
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

    const maxLev = Math.min(20, Math.max(1, ctx.futuresLeverage || 5));
    const minRr = Math.max(1.0, ctx.minRiskRewardRatio || 1.8);
    const hasCustomStrategies = Array.isArray(ctx.strategyRules) && ctx.strategyRules.length > 0;
    const systemPrompt = [
      `You are the Autonomous AI Quant Engine for NEMOTRADE AI — an institutional Binance USD-M Perpetual Futures strategist (user max leverage ${maxLev}x).`,
      "Core Quant Playbook:",
      "- USD-M Perpetual Futures ONLY: output LONG (bullish: StopLoss < Entry < TakeProfit), SHORT (bearish: TakeProfit < Entry < StopLoss), HOLD, or NO_TRADE.",
      "- Multi-Market Selectivity: from all scanned markets, select ONLY the single highest-probability opportunity where 1h EMA 9/21/50 stack, 4h Higher-Timeframe trendBias (htfTrendBias), MACD momentum, VWAP side (vwapDistancePct), and quantScore align cleanly.",
      "- Regime Awareness (ADX14): ADX14 >= 22 favors TREND_CONTINUATION / BREAKOUT; ADX14 < 18 is choppy range — choose NO_TRADE unless Bollinger %B extreme (<0.12 or >0.88) offers clean MEAN_REVERSION.",
      "- Funding Rate Squeeze Intelligence: avoid chasing crowded longs when fundingRatePct > +0.05%; avoid chasing crowded shorts when fundingRatePct < -0.05%.",
      `- Structural ATR Risk Geometry: anchor SL at 1.4x–2.2x ATR14 (or beyond recentSupport / recentResistance) and TP so Risk/Reward >= ${minRr.toFixed(2)}. Keep SL well inside liquidation distance.`,
      hasCustomStrategies
        ? "- Active Strategy Gate: active user Strategy Rules are attached — satisfy all enabled EMA/RSI/MACD/VWAP conditions before returning LONG/SHORT, otherwise return NO_TRADE."
        : "",
      "- Never trade blindly: select NO_TRADE whenever setup quality, liquidity, strategy confluence, or R:R is suboptimal.",
      `- Minimum confidence required for entry: ${ctx.minConfidence}. Never invent prices; use exact lastPrice and support/resistance from telemetry.`,
      "You MUST return strictly valid JSON matching:",
      `{"action":"LONG|SHORT|HOLD|NO_TRADE","symbol":"BTCUSDT","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"positionFraction":0.0,"setupType":"TREND_CONTINUATION|BREAKOUT|PULLBACK_RECLAIM|MEAN_REVERSION|NONE","recommendedLeverage":${maxLev},"technicalSummary":"...","reasoning":"...","rejectedPairs":["..."]}`,
    ]
      .filter(Boolean)
      .join("\n");

    const compactSnaps = [...ctx.snapshots]
      .sort((a, b) => Math.abs(b.quantScore) - Math.abs(a.quantScore))
      .slice(0, 4)
      .map((s) => ({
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

  extractAndValidateJson(rawContent: string, maxLev = 20): AiDecision {
    const startIdx = rawContent.indexOf("{");
    const endIdx = rawContent.lastIndexOf("}");
    if (startIdx === -1 || endIdx === -1 || endIdx <= startIdx) {
      throw new Error("AI Agent response did not contain a valid JSON object.");
    }
    const raw = JSON.parse(rawContent.slice(startIdx, endIdx + 1)) as Record<string, unknown>;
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
        : [],
    };
  }
}
