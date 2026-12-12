import { TechnicalSnapshot } from "./technicalAnalysis";

export interface AiDecision {
  action: "BUY" | "SELL" | "LONG" | "SHORT" | "HOLD" | "NO_TRADE";
  symbol: string;
  confidence: number;
  entryPrice: number;
  stopLoss: number;
  takeProfit: number;
  positionFraction: number;
  technicalSummary: string;
  reasoning: string;
  rejectedPairs: string[];
}

export interface AiPromptContext {
  snapshots: TechnicalSnapshot[];
  allocatedCapitalUsdt: number;
  usedCapitalUsdt: number;
  openPositionSymbols: string[];
  recentPerformanceSummary: string;
  minConfidence: number;
  allowNoTrade: boolean;
  marketCategory?: "SPOT" | "FUTURES";
  futuresLeverage?: number;
}

export const DEFAULT_PRIMARY_GEMINI_MODEL = "gemini-4-hydrogen";
export const FALLBACK_GEMINI_MODEL = "gemini-3.5-flash-lite";
const PRIMARY_TIMEOUT_MS = 22_000;
const FALLBACK_TIMEOUT_MS = 28_000;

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

  private static thinkingLevelFor(modelName: string): "MINIMAL" | "LOW" {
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
    historyContents: Array<{ role: "user" | "model"; parts: Array<{ text: string }> }> = []
  ): Promise<{ text: string; status: number }> {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const endpoint = `${this.baseUrl.replace(/\/+$/, "")}/models/${encodeURIComponent(
        modelName
      )}:generateContent?key=${encodeURIComponent(this.apiKey)}`;

      const generationConfig: Record<string, unknown> = {
        temperature,
        maxOutputTokens,
        thinkingConfig: {
          thinkingLevel: GeminiAgentClient.thinkingLevelFor(modelName),
        },
      };
      if (responseMimeType) {
        generationConfig.responseMimeType = responseMimeType;
      }

      const res = await fetch(endpoint, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        signal: controller.signal,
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
    } finally {
      clearTimeout(timer);
    }
  }

  private async runWithFailover(
    systemInstruction: string,
    userTextOrParts: string | Array<{ text: string } | { inlineData: { mimeType: string; data: string } }>,
    temperature: number,
    maxOutputTokens: number,
    responseMimeType: string | undefined = "application/json",
    historyContents: Array<{ role: "user" | "model"; parts: Array<{ text: string }> }> = []
  ): Promise<{ text: string; modelUsed: string; latencyMs: number }> {
    const parts = typeof userTextOrParts === "string" ? [{ text: userTextOrParts }] : userTextOrParts;
    const start = Date.now();
    try {
      const primary = await this.callGenerateContent(
        this.primaryModel,
        systemInstruction,
        parts,
        temperature,
        maxOutputTokens,
        PRIMARY_TIMEOUT_MS,
        responseMimeType,
        historyContents
      );
      return { text: primary.text, modelUsed: this.primaryModel, latencyMs: Date.now() - start };
    } catch (err) {
      const status = (err as { status?: number })?.status;
      const isAbort = err instanceof Error && err.name === "AbortError";
      const transient = isAbort || (typeof status === "number" && GeminiAgentClient.isTransientHttpStatus(status));
      if (!transient || this.primaryModel === FALLBACK_GEMINI_MODEL) {
        throw err;
      }
      const fallback = await this.callGenerateContent(
        FALLBACK_GEMINI_MODEL,
        systemInstruction,
        parts,
        temperature,
        maxOutputTokens,
        FALLBACK_TIMEOUT_MS,
        responseMimeType,
        historyContents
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
        message: "Server GEMINI_API_KEY secret is not configured. Configure GEMINI_API_KEY in Cloudflare Worker Secrets or bundle google-services.json.",
      };
    }
    const start = Date.now();
    try {
      const result = await this.runWithFailover(
        'Respond strictly with valid JSON: {"status":"ready"}',
        "Confirm autonomous quantitative agent readiness.",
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
      "You are the Autonomous AI Trading Agent for NEMOTRADE AI, an institutional cryptocurrency quantitative analyst with zero tolerance for fabrication.",
      "Rules:",
      "1. Automated execution uses Binance Spot ONLY (BUY/SELL/NO_TRADE).",
      "2. Reference exact prices, EMA/RSI/MACD/Bollinger/ATR values, support/resistance, and strict risk/reward geometry.",
      "3. Never fabricate prices or ask for/output API keys or secrets.",
    ].join("\n");

    const historyContents = history
      .filter((h) => h.text && h.text.trim().length > 0)
      .slice(-8)
      .map((h) => ({
        role: (h.isUser ? "user" : "model") as "user" | "model",
        parts: [{ text: h.text.slice(0, 2000) }],
      }));

    const turnMessage = `Live Portfolio & Binance Spot Telemetry:\n${contextSummary}\n\nTrader Question:\n${question}\n\nProvide a crisp, actionable, disciplined analysis.`;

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
      "You are the NEMOTRADE AI Vision Quant Engine — an institutional chart-reading trading specialist.",
      "Return strictly valid JSON with keys:",
      '{"symbol":"BTCUSDT","marketType":"SPOT|PERP","detectedPrice":0,"detectedMa60":0,"action":"BUY|SELL|LONG|SHORT|NO_TRADE","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"supportLevel":0,"resistanceLevel":0,"patternDetected":"...","volumeAnalysis":"...","invalidationCondition":"...","reasoning":"..."}',
      "Geometry MUST obey: BUY/LONG => StopLoss < EntryPrice < TakeProfit; SHORT/SELL => TakeProfit < EntryPrice < StopLoss.",
    ].join("\n");

    const instruction = [
      "Inspect this trading chart screenshot carefully and produce a zero-error directional verdict.",
      opts.note ? `Trader Context Note: ${opts.note}` : "",
      opts.liveTickerContext ? `Live Binance Spot Telemetry Match:\n${opts.liveTickerContext}` : "",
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
    temperature = 0.2
  ): Promise<{ decision: AiDecision; modelUsed: string; latencyMs: number }> {
    if (!this.apiKey) {
      throw new Error("Server GEMINI_API_KEY secret is not configured on Cloudflare Worker.");
    }

    const isFutures = ctx.marketCategory === "FUTURES";
    const systemPrompt = [
      isFutures
        ? `You are the Autonomous AI Trading Agent for NEMOTRADE AI acting as an institutional USD-M Perpetual Futures analyst (${ctx.futuresLeverage || 3}x max leverage).`
        : "You are the Autonomous AI Trading Agent for NEMOTRADE AI acting as an institutional Spot cryptocurrency quantitative analyst.",
      "Rules:",
      isFutures
        ? "- USD-M Perpetual Futures ONLY: LONG/BUY when bullish (StopLoss < Entry < TakeProfit), SHORT/SELL when bearish (TakeProfit < Entry < StopLoss)."
        : "- Spot market ONLY (no leverage, no futures, no margin, no shorting).",
      "- Compare all provided trading pairs across EMA trend alignment, RSI momentum, ATR volatility, and 24h liquidity.",
      "- You MUST return strictly valid JSON matching the exact schema:",
      isFutures
        ? '  {"action":"LONG|SHORT|HOLD|NO_TRADE","symbol":"BTCUSDT","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"positionFraction":0.0,"technicalSummary":"...","reasoning":"...","rejectedPairs":["..."]}'
        : '  {"action":"BUY|SELL|HOLD|NO_TRADE","symbol":"BTCUSDT","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"positionFraction":0.0,"technicalSummary":"...","reasoning":"...","rejectedPairs":["..."]}',
      "- Choose NO_TRADE whenever setup quality, liquidity, or risk/reward is unfavorable.",
      `- Minimum confidence required for entry: ${ctx.minConfidence}.`,
      "- Never invent prices; use exact lastPrice and ATR/EMA levels from provided telemetry.",
    ].join("\n");

    const userPayload = {
      marketCategory: isFutures ? "FUTURES" : "SPOT",
      futuresLeverage: isFutures ? ctx.futuresLeverage || 3 : 1,
      allocatedCapitalUsdt: ctx.allocatedCapitalUsdt,
      usedCapitalUsdt: ctx.usedCapitalUsdt,
      openPositionSymbols: ctx.openPositionSymbols,
      recentPerformanceSummary: ctx.recentPerformanceSummary,
      allowNoTrade: ctx.allowNoTrade,
      marketTelemetry: ctx.snapshots,
    };

    const { text, modelUsed, latencyMs } = await this.runWithFailover(
      systemPrompt,
      JSON.stringify(userPayload),
      temperature,
      2048
    );

    const parsed = this.extractAndValidateJson(text);
    return { decision: parsed, modelUsed, latencyMs };
  }

  extractAndValidateJson(rawContent: string): AiDecision {
    const startIdx = rawContent.indexOf("{");
    const endIdx = rawContent.lastIndexOf("}");
    if (startIdx === -1 || endIdx === -1 || endIdx <= startIdx) {
      throw new Error("AI Agent response did not contain a valid JSON object.");
    }
    const raw = JSON.parse(rawContent.slice(startIdx, endIdx + 1)) as Record<string, unknown>;
    const action = String(raw.action || "").toUpperCase();
    if (!["BUY", "SELL", "LONG", "SHORT", "HOLD", "NO_TRADE"].includes(action)) {
      throw new Error(`Invalid AI action: ${action}`);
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
    return {
      action: action as AiDecision["action"],
      symbol,
      confidence,
      entryPrice,
      stopLoss,
      takeProfit,
      positionFraction,
      technicalSummary: String(raw.technicalSummary || "Analyzed.").slice(0, 600),
      reasoning: String(raw.reasoning || "Quantitative evaluation.").slice(0, 1200),
      rejectedPairs: Array.isArray(raw.rejectedPairs)
        ? raw.rejectedPairs.map((x) => String(x)).slice(0, 15)
        : [],
    };
  }
}
