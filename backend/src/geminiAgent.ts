import { z } from "zod";
import { TechnicalSnapshot } from "./technicalAnalysis";

export const AiDecisionSchema = z.object({
  action: z.enum(["BUY", "SELL", "HOLD", "NO_TRADE"]),
  symbol: z.string().min(3).max(20),
  confidence: z.number().min(0).max(1),
  entryPrice: z.number().nonnegative(),
  stopLoss: z.number().nonnegative(),
  takeProfit: z.number().nonnegative(),
  positionFraction: z.number().min(0).max(1),
  technicalSummary: z.string().min(5).max(600),
  reasoning: z.string().min(5).max(1200),
  rejectedPairs: z.array(z.string()).max(15).default([]),
});

export type AiDecision = z.infer<typeof AiDecisionSchema>;

export interface AiPromptContext {
  snapshots: TechnicalSnapshot[];
  allocatedCapitalUsdt: number;
  usedCapitalUsdt: number;
  openPositionSymbols: string[];
  recentPerformanceSummary: string;
  minConfidence: number;
  allowNoTrade: boolean;
}

export const DEFAULT_PRIMARY_GEMINI_MODEL = "gemini-4-hydrogen";
export const FALLBACK_GEMINI_MODEL = "gemini-3.5-flash-lite";
const PRIMARY_TIMEOUT_MS = 25_000;
const FALLBACK_TIMEOUT_MS = 35_000;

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
    userText: string,
    temperature: number,
    maxOutputTokens: number,
    timeoutMs: number
  ): Promise<{ text: string; status: number }> {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const endpoint = `${this.baseUrl.replace(/\/+$/, "")}/models/${encodeURIComponent(
        modelName
      )}:generateContent?key=${encodeURIComponent(this.apiKey)}`;

      const res = await fetch(endpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
        },
        signal: controller.signal,
        body: JSON.stringify({
          systemInstruction: {
            parts: [{ text: systemInstruction }],
          },
          contents: [
            {
              role: "user",
              parts: [{ text: userText }],
            },
          ],
          generationConfig: {
            temperature,
            maxOutputTokens,
            responseMimeType: "application/json",
            thinkingConfig: {
              thinkingLevel: GeminiAgentClient.thinkingLevelFor(modelName),
            },
          },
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
        candidates?: Array<{
          content?: {
            parts?: Array<{ text?: string }>;
          };
        }>;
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
    userText: string,
    temperature: number,
    maxOutputTokens: number
  ): Promise<{ text: string; modelUsed: string; latencyMs: number }> {
    const start = Date.now();
    try {
      const primary = await this.callGenerateContent(
        this.primaryModel,
        systemInstruction,
        userText,
        temperature,
        maxOutputTokens,
        PRIMARY_TIMEOUT_MS
      );
      return {
        text: primary.text,
        modelUsed: this.primaryModel,
        latencyMs: Date.now() - start,
      };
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
        userText,
        temperature,
        maxOutputTokens,
        FALLBACK_TIMEOUT_MS
      );
      return {
        text: fallback.text,
        modelUsed: FALLBACK_GEMINI_MODEL,
        latencyMs: Date.now() - start,
      };
    }
  }

  async testConnectivity(): Promise<{ ok: boolean; latencyMs: number; message: string }> {
    if (!this.apiKey) {
      return {
        ok: false,
        latencyMs: 0,
        message: "GEMINI_API_KEY is not configured in server environment secrets.",
      };
    }
    const start = Date.now();
    try {
      const result = await this.runWithFailover(
        'Respond strictly with valid JSON: {"status":"ready"}',
        "Confirm autonomous quantitative agent readiness.",
        0.0,
        512
      );
      return {
        ok: true,
        latencyMs: result.latencyMs,
        message: `Connected to ${result.modelUsed}`,
      };
    } catch (err) {
      return {
        ok: false,
        latencyMs: Date.now() - start,
        message: err instanceof Error ? err.message : "Network error contacting Gemini AI Agent",
      };
    }
  }

  async analyzeMarkets(
    ctx: AiPromptContext,
    temperature = 0.2
  ): Promise<{ decision: AiDecision; modelUsed: string; latencyMs: number }> {
    if (!this.apiKey) {
      throw new Error("GEMINI_API_KEY is missing on server; cannot execute AI Trading Agent inference.");
    }

    const systemPrompt = [
      "You are the Autonomous AI Trading Agent for NEMOTRADE AI acting as an institutional Spot cryptocurrency quantitative analyst.",
      "Rules:",
      "- Spot market ONLY (no leverage, no futures, no margin, no shorting).",
      "- Compare all provided trading pairs across EMA trend alignment, RSI momentum, ATR volatility, and 24h liquidity.",
      "- You MUST return strictly valid JSON matching the exact schema:",
      '  {"action":"BUY|SELL|HOLD|NO_TRADE","symbol":"BTCUSDT","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"positionFraction":0.0,"technicalSummary":"...","reasoning":"...","rejectedPairs":["..."]}',
      "- Choose NO_TRADE whenever setup quality, liquidity, or risk/reward is unfavorable.",
      `- Minimum confidence required for entry: ${ctx.minConfidence}.`,
      "- Never invent prices; use the exact lastPrice and ATR/EMA levels from the provided market telemetry.",
    ].join("\n");

    const userPayload = {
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
      4096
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
    const candidate = rawContent.slice(startIdx, endIdx + 1);
    const obj = JSON.parse(candidate);
    return AiDecisionSchema.parse(obj);
  }
}
