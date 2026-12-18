import {
  AiDecision,
  AiPromptContext,
  DEFAULT_PRIMARY_GEMINI_MODEL,
  GeminiAgentClient,
  GeminiTimeoutError,
  GeminiUpstreamError,
} from "./geminiAgent";
import { linkAbortSignals } from "./rateLimit";
import {
  AiGatewayAttemptLog,
  AiGatewayMode,
  AiGatewayProviderReadinessItem,
  AiGatewayReadinessStatus,
  AiGatewayReadinessSummary,
  AiProviderId,
  AiProviderTestResult,
  AiTokenUsage,
  StoredAiGatewayTelemetry,
  WorkerEnv,
} from "./types";

export interface AiProviderDescriptor {
  id: AiProviderId;
  displayName: string;
  protocol: "OPENAI_COMPAT" | "GEMINI_NATIVE";
  defaultBaseUrl: string;
  defaultModel: string;
  secretName: keyof WorkerEnv;
  supportsJsonMode: boolean;
  supportsVision: boolean;
}

export const AI_PROVIDER_PRIORITY: readonly AiProviderId[] = [
  "GROQ",
  "OPENROUTER",
  "SAMBANOVA",
  "GEMINI",
] as const;

export const AI_PROVIDER_CATALOG: Record<AiProviderId, AiProviderDescriptor> = {
  GROQ: {
    id: "GROQ",
    displayName: "Groq — GPT-OSS-120B",
    protocol: "OPENAI_COMPAT",
    defaultBaseUrl: "https://api.groq.com/openai/v1",
    defaultModel: "openai/gpt-oss-120b",
    secretName: "GROQ_API_KEY",
    supportsJsonMode: true,
    supportsVision: false,
  },
  OPENROUTER: {
    id: "OPENROUTER",
    displayName: "OpenRouter — Free Models Router",
    protocol: "OPENAI_COMPAT",
    defaultBaseUrl: "https://openrouter.ai/api/v1",
    defaultModel: "openrouter/free",
    secretName: "OPENROUTER_API_KEY",
    supportsJsonMode: false,
    supportsVision: false,
  },
  SAMBANOVA: {
    id: "SAMBANOVA",
    displayName: "SambaNova — GPT-OSS-120B",
    protocol: "OPENAI_COMPAT",
    defaultBaseUrl: "https://api.sambanova.ai/v1",
    defaultModel: "gpt-oss-120b",
    secretName: "SAMBANOVA_API_KEY",
    supportsJsonMode: false,
    supportsVision: false,
  },
  GEMINI: {
    id: "GEMINI",
    displayName: "Google Gemini AI",
    protocol: "GEMINI_NATIVE",
    defaultBaseUrl: "https://generativelanguage.googleapis.com/v1beta",
    defaultModel: DEFAULT_PRIMARY_GEMINI_MODEL,
    secretName: "GEMINI_API_KEY",
    supportsJsonMode: true,
    supportsVision: true,
  },
};

export interface AiGatewayMeta {
  requestedProvider: AiGatewayMode;
  requestedModel: string;
  providerUsed: AiProviderId;
  modelUsed: string;
  resolvedModel: string;
  failoverOccurred: boolean;
  latencyMs: number;
  tokenUsage: AiTokenUsage;
  attempts: AiGatewayAttemptLog[];
}

export interface AiGatewayOptions {
  preferredProvider?: string;
  modelId?: string;
  allowProviderFailover?: boolean;
  deadlineMs?: number;
  signal?: AbortSignal;
}

export class AiGatewayFailureError extends Error {
  readonly httpStatus: number;
  readonly component: string;
  readonly requestedProvider: AiGatewayMode;
  readonly requestedModel: string;
  readonly attempts: AiGatewayAttemptLog[];
  readonly tokenUsage: AiTokenUsage;

  constructor(
    message: string,
    httpStatus: number,
    component: string,
    requestedProvider: AiGatewayMode,
    requestedModel: string,
    attempts: AiGatewayAttemptLog[],
    tokenUsage: AiTokenUsage
  ) {
    super(message);
    this.name = "AiGatewayFailureError";
    this.httpStatus = httpStatus;
    this.component = component;
    this.requestedProvider = requestedProvider;
    this.requestedModel = requestedModel;
    this.attempts = attempts;
    this.tokenUsage = tokenUsage;
  }
}

class OpenAiCompatibleUpstreamError extends Error {
  readonly httpStatus: number;
  readonly rateLimited: boolean;
  readonly transient: boolean;
  readonly cooldownAppliedMs: number;
  readonly remainingRequests: number | null;
  readonly remainingTokens: number | null;

  constructor(
    message: string,
    httpStatus: number,
    rateLimited: boolean,
    transient: boolean,
    cooldownAppliedMs: number,
    remainingRequests: number | null,
    remainingTokens: number | null
  ) {
    super(message);
    this.name = "OpenAiCompatibleUpstreamError";
    this.httpStatus = httpStatus;
    this.rateLimited = rateLimited;
    this.transient = transient;
    this.cooldownAppliedMs = cooldownAppliedMs;
    this.remainingRequests = remainingRequests;
    this.remainingTokens = remainingTokens;
  }
}

export function normalizeAiGatewayMode(raw?: string | null): AiGatewayMode {
  const clean = (raw || "").trim().toUpperCase();
  if (clean === "GROQ") return "GROQ";
  if (clean === "OPENROUTER") return "OPENROUTER";
  if (clean === "SAMBANOVA" || clean === "SAMBA_NOVA" || clean === "SAMBA-NOVA") return "SAMBANOVA";
  if (clean === "GEMINI" || clean === "GOOGLE") return "GEMINI";
  return "AUTO";
}

export function normalizeAiProviderId(raw?: string | null): AiProviderId | null {
  const mode = normalizeAiGatewayMode(raw);
  return mode === "AUTO" ? null : mode;
}

export function parseDurationHintMs(raw: string | null): number {
  if (!raw) return 0;
  const trimmed = raw.trim().toLowerCase();
  if (!trimmed) return 0;
  const numericSec = Number(trimmed);
  if (Number.isFinite(numericSec) && numericSec > 0) {
    return Math.min(120_000, Math.max(1_000, Math.round(numericSec * 1000)));
  }
  let totalMs = 0;
  const minMatch = trimmed.match(/(\d+(?:\.\d+)?)m(?!s)/);
  const secMatch = trimmed.match(/(\d+(?:\.\d+)?)s/);
  const msMatch = trimmed.match(/(\d+(?:\.\d+)?)ms/);
  if (minMatch) totalMs += Number(minMatch[1]) * 60_000;
  if (secMatch) totalMs += Number(secMatch[1]) * 1_000;
  if (msMatch) totalMs += Number(msMatch[1]);
  return Math.min(120_000, Math.max(0, Math.round(totalMs)));
}

function parseOptionalHeaderInt(headers: Headers, name: string): number | null {
  const raw = headers.get(name);
  if (raw === null || raw === "") return null;
  const n = Number(raw);
  return Number.isFinite(n) ? Math.max(0, Math.floor(n)) : null;
}

export function stripReasoningAndMarkdown(rawText: string): string {
  let cleaned = (rawText || "").trim();
  cleaned = cleaned.replace(/<think>[\s\S]*?<\/think>/gi, "").trim();
  const fencedMatch = cleaned.match(/```(?:json)?\s*([\s\S]*?)\s*```/i);
  if (fencedMatch && fencedMatch[1]) {
    const inner = fencedMatch[1].trim();
    if (inner.startsWith("{") || inner.startsWith("[")) {
      cleaned = inner;
    }
  }
  return cleaned.trim();
}

function summarizeProviderError(status: number, rawBody: string): string {
  const trimmed = (rawBody || "").trim();
  if (trimmed.startsWith("{")) {
    try {
      const parsed = JSON.parse(trimmed) as {
        error?: { message?: string; code?: string | number; type?: string };
        message?: string;
      };
      const msg = String(parsed?.error?.message || parsed?.message || "")
        .replace(/\s+/g, " ")
        .trim();
      const code = parsed?.error?.code ? String(parsed.error.code) : "";
      if (msg) {
        return (code ? `${code}: ${msg}` : msg).slice(0, 220);
      }
    } catch {
      // Fall back to sanitized text slice
    }
  }
  return trimmed.replace(/\s+/g, " ").slice(0, 220) || `HTTP ${status}`;
}

function isTransientStatus(status: number): boolean {
  return status === 408 || status === 429 || status === 500 || status === 502 || status === 503 || status === 504;
}

function extractChatTextFromChoiceContent(content: unknown): string {
  if (typeof content === "string") return content.trim();
  if (Array.isArray(content)) {
    return content
      .map((part) => {
        if (typeof part === "string") return part;
        if (typeof part === "object" && part !== null && "text" in part) {
          return String((part as { text?: unknown }).text || "");
        }
        return "";
      })
      .join("")
      .trim();
  }
  return "";
}

export class MultiProviderAiGateway {
  constructor(private readonly env: WorkerEnv) {}

  isProviderConfigured(provider: AiProviderId): boolean {
    const keyName = AI_PROVIDER_CATALOG[provider].secretName;
    const val = String(this.env[keyName] || "").trim();
    return val.length > 0;
  }

  getConfiguredProviders(): Record<AiProviderId, boolean> {
    return {
      GROQ: this.isProviderConfigured("GROQ"),
      OPENROUTER: this.isProviderConfigured("OPENROUTER"),
      SAMBANOVA: this.isProviderConfigured("SAMBANOVA"),
      GEMINI: this.isProviderConfigured("GEMINI"),
    };
  }

  hasAnyConfiguredProvider(): boolean {
    return AI_PROVIDER_PRIORITY.some((p) => this.isProviderConfigured(p));
  }

  defaultProviderMode(): AiGatewayMode {
    return normalizeAiGatewayMode(this.env.AI_DEFAULT_PROVIDER || "AUTO");
  }

  resolveDefaultModel(provider: AiProviderId, overrideModel?: string): string {
    const trimmedOverride = (overrideModel || "").trim();
    const looksLikeGeminiModel = /^gemini[-_]/i.test(trimmedOverride);
    const looksLikeOpenRouterModel = trimmedOverride.includes("/") || trimmedOverride.endsWith(":free");

    if (provider === "GROQ") {
      if (trimmedOverride && !looksLikeGeminiModel && !trimmedOverride.startsWith("openrouter/")) {
        return trimmedOverride;
      }
      return (this.env.GROQ_MODEL || AI_PROVIDER_CATALOG.GROQ.defaultModel).trim();
    }
    if (provider === "OPENROUTER") {
      if (trimmedOverride && !looksLikeGeminiModel && trimmedOverride !== "gpt-oss-120b") {
        return trimmedOverride;
      }
      return (this.env.OPENROUTER_MODEL || AI_PROVIDER_CATALOG.OPENROUTER.defaultModel).trim();
    }
    if (provider === "SAMBANOVA") {
      if (trimmedOverride && !looksLikeGeminiModel && !looksLikeOpenRouterModel) {
        return trimmedOverride;
      }
      return (this.env.SAMBANOVA_MODEL || AI_PROVIDER_CATALOG.SAMBANOVA.defaultModel).trim();
    }
    // GEMINI
    if (trimmedOverride && looksLikeGeminiModel) {
      return GeminiAgentClient.sanitizeSupportedModel(trimmedOverride);
    }
    return GeminiAgentClient.sanitizeSupportedModel(
      this.env.GEMINI_MODEL || AI_PROVIDER_CATALOG.GEMINI.defaultModel
    );
  }

  private resolveEndpointUrl(provider: AiProviderId): string {
    const desc = AI_PROVIDER_CATALOG[provider];
    const base =
      provider === "GROQ"
        ? this.env.GROQ_BASE_URL || desc.defaultBaseUrl
        : provider === "OPENROUTER"
        ? this.env.OPENROUTER_BASE_URL || desc.defaultBaseUrl
        : provider === "SAMBANOVA"
        ? this.env.SAMBANOVA_BASE_URL || desc.defaultBaseUrl
        : this.env.GEMINI_BASE_URL || desc.defaultBaseUrl;
    return `${base.replace(/\/+$/, "")}/chat/completions`;
  }

  private getApiKey(provider: AiProviderId): string {
    const keyName = AI_PROVIDER_CATALOG[provider].secretName;
    return String(this.env[keyName] || "").trim();
  }

  resolveExecutionChain(
    requestedProvider: AiGatewayMode,
    allowFailover: boolean
  ): AiProviderId[] {
    if (requestedProvider === "AUTO") {
      const configured = AI_PROVIDER_PRIORITY.filter((p) => this.isProviderConfigured(p));
      if (configured.length === 0) return [...AI_PROVIDER_PRIORITY];
      return allowFailover ? configured : [configured[0]];
    }
    if (!allowFailover) {
      // Manual selection without failover: strictly run ONLY the pinned provider (no silent fallback)
      return [requestedProvider];
    }
    const rest = AI_PROVIDER_PRIORITY.filter(
      (p) => p !== requestedProvider && this.isProviderConfigured(p)
    );
    return [requestedProvider, ...rest];
  }

  private async callOpenAiCompatibleChat(opts: {
    provider: Exclude<AiProviderId, "GEMINI">;
    model: string;
    messages: Array<{ role: "system" | "user" | "assistant"; content: string }>;
    temperature: number;
    maxTokens: number;
    jsonMode: boolean;
    timeoutMs: number;
    signal?: AbortSignal;
    disableResponseFormat?: boolean;
  }): Promise<{
    text: string;
    resolvedModel: string;
    httpStatus: number;
    tokenUsage: AiTokenUsage;
    remainingRequests: number | null;
    remainingTokens: number | null;
  }> {
    const apiKey = this.getApiKey(opts.provider);
    if (!apiKey) {
      throw new OpenAiCompatibleUpstreamError(
        `Worker secret ${AI_PROVIDER_CATALOG[opts.provider].secretName} is not configured.`,
        500,
        false,
        true,
        0,
        null,
        null
      );
    }

    const url = this.resolveEndpointUrl(opts.provider);
    const headers: Record<string, string> = {
      "Content-Type": "application/json",
      Authorization: `Bearer ${apiKey}`,
    };
    if (opts.provider === "OPENROUTER") {
      headers["HTTP-Referer"] = (this.env.OPENROUTER_SITE_URL || "https://nemotrade.ai").trim();
      headers["X-Title"] = (this.env.OPENROUTER_APP_NAME || "NEMOTRADE AI").trim();
    }

    const payload: Record<string, unknown> = {
      model: opts.model,
      messages: opts.messages,
      temperature: opts.temperature,
      max_tokens: opts.maxTokens,
      stream: false,
    };
    if (opts.jsonMode && !opts.disableResponseFormat && opts.provider === "GROQ") {
      payload.response_format = { type: "json_object" };
    }

    const linked = linkAbortSignals(opts.timeoutMs, opts.signal);
    try {
      const res = await fetch(url, {
        method: "POST",
        headers,
        signal: linked.signal,
        body: JSON.stringify(payload),
      });

      const remainingRequests = parseOptionalHeaderInt(res.headers, "x-ratelimit-remaining-requests");
      const remainingTokens = parseOptionalHeaderInt(res.headers, "x-ratelimit-remaining-tokens");
      const retryAfterMs = parseDurationHintMs(res.headers.get("retry-after"));
      const resetReqMs = parseDurationHintMs(res.headers.get("x-ratelimit-reset-requests"));
      const resetTokMs = parseDurationHintMs(res.headers.get("x-ratelimit-reset-tokens"));

      if (!res.ok) {
        const rawErr = await res.text();
        const summary = summarizeProviderError(res.status, rawErr);

        // Retry ONCE on the SAME provider+model only if upstream explicitly rejected response_format
        if (
          res.status === 400 &&
          payload.response_format &&
          !opts.disableResponseFormat &&
          (summary.toLowerCase().includes("response_format") ||
            summary.toLowerCase().includes("json_object")) &&
          !opts.signal?.aborted &&
          !linked.didTimeout()
        ) {
          linked.cleanup();
          return await this.callOpenAiCompatibleChat({
            ...opts,
            timeoutMs: Math.max(2_000, opts.timeoutMs),
            disableResponseFormat: true,
          });
        }

        const rateLimited = res.status === 429 || remainingRequests === 0;
        const transient = isTransientStatus(res.status) || res.status === 404 || res.status === 410;
        const cooldownMs = rateLimited
          ? Math.max(retryAfterMs, resetReqMs, resetTokMs, 15_000)
          : res.status === 503 || res.status === 502 || res.status === 504
          ? 8_000
          : 0;

        throw new OpenAiCompatibleUpstreamError(
          `${AI_PROVIDER_CATALOG[opts.provider].displayName} HTTP ${res.status} (${opts.model}): ${summary}`,
          res.status,
          rateLimited,
          transient,
          cooldownMs,
          remainingRequests,
          remainingTokens
        );
      }

      const data = (await res.json()) as {
        model?: string;
        choices?: Array<{
          message?: { content?: unknown; reasoning_content?: unknown };
          text?: string;
        }>;
        usage?: {
          prompt_tokens?: number;
          completion_tokens?: number;
          total_tokens?: number;
        };
      };

      const choice = data.choices?.[0];
      const rawText =
        extractChatTextFromChoiceContent(choice?.message?.content) ||
        String(choice?.text || "").trim();
      const text = stripReasoningAndMarkdown(rawText);
      if (!text) {
        throw new OpenAiCompatibleUpstreamError(
          `${AI_PROVIDER_CATALOG[opts.provider].displayName} returned an empty response.`,
          502,
          false,
          true,
          0,
          remainingRequests,
          remainingTokens
        );
      }

      const promptTokens = Math.max(0, Number(data.usage?.prompt_tokens || 0));
      const completionTokens = Math.max(0, Number(data.usage?.completion_tokens || 0));
      const totalTokens = Math.max(
        promptTokens + completionTokens,
        Number(data.usage?.total_tokens || 0)
      );

      return {
        text,
        resolvedModel: String(data.model || opts.model).trim() || opts.model,
        httpStatus: res.status,
        tokenUsage: { promptTokens, completionTokens, totalTokens },
        remainingRequests,
        remainingTokens,
      };
    } catch (err) {
      if (err instanceof OpenAiCompatibleUpstreamError) throw err;
      if (linked.didTimeout() || opts.signal?.aborted || (err instanceof Error && err.name === "AbortError")) {
        throw new OpenAiCompatibleUpstreamError(
          `${AI_PROVIDER_CATALOG[opts.provider].displayName} (${opts.model}) timed out after ${opts.timeoutMs}ms.`,
          504,
          false,
          true,
          5_000,
          null,
          null
        );
      }
      throw new OpenAiCompatibleUpstreamError(
        `${AI_PROVIDER_CATALOG[opts.provider].displayName} network error: ${
          err instanceof Error ? err.message : "Fetch failed"
        }`,
        502,
        false,
        true,
        5_000,
        null,
        null
      );
    } finally {
      linked.cleanup();
    }
  }

  private createGeminiClient(modelId: string): GeminiAgentClient {
    return new GeminiAgentClient(
      this.getApiKey("GEMINI"),
      this.env.GEMINI_BASE_URL || AI_PROVIDER_CATALOG.GEMINI.defaultBaseUrl,
      modelId
    );
  }

  private isCoolingDown(
    provider: AiProviderId,
    telemetry?: StoredAiGatewayTelemetry | null
  ): { cooling: boolean; cooldownUntilMs: number } {
    const until = telemetry?.providers?.[provider]?.cooldownUntilMs || 0;
    return {
      cooling: until > Date.now(),
      cooldownUntilMs: until,
    };
  }

  private async runTextPipeline<T>(opts: {
    requestedProvider?: string;
    requestedModel?: string;
    allowProviderFailover?: boolean;
    telemetry?: StoredAiGatewayTelemetry | null;
    deadlineMs?: number;
    signal?: AbortSignal;
    systemPrompt: string;
    userPrompt: string;
    history?: Array<{ isUser: boolean; text: string }>;
    temperature: number;
    maxTokens: number;
    jsonMode: boolean;
    parseResult: (rawText: string, provider: AiProviderId, modelUsed: string) => T;
    geminiDirect?: (modelId: string, timeoutMs: number, signal?: AbortSignal) => Promise<{
      text: string;
      modelUsed: string;
      latencyMs: number;
    }>;
  }): Promise<{ value: T; meta: AiGatewayMeta }> {
    const requestedProvider = normalizeAiGatewayMode(
      opts.requestedProvider || this.defaultProviderMode()
    );
    const allowFailover = opts.allowProviderFailover ?? true;
    const requestedModel = (opts.requestedModel || "").trim();
    const chain = this.resolveExecutionChain(requestedProvider, allowFailover);
    const startMs = Date.now();
    const totalBudget = Math.max(2_000, opts.deadlineMs ?? 20_000);
    const attempts: AiGatewayAttemptLog[] = [];
    const aggregateUsage: AiTokenUsage = { promptTokens: 0, completionTokens: 0, totalTokens: 0 };

    if (!this.hasAnyConfiguredProvider() && requestedProvider === "AUTO") {
      throw new AiGatewayFailureError(
        "No AI provider secrets are configured on Cloudflare Worker. Set GROQ_API_KEY, OPENROUTER_API_KEY, SAMBANOVA_API_KEY, or GEMINI_API_KEY in Cloudflare Secrets.",
        500,
        "AI_GATEWAY_UNCONFIGURED",
        requestedProvider,
        requestedModel,
        attempts,
        aggregateUsage
      );
    }

    const openAiMessages: Array<{ role: "system" | "user" | "assistant"; content: string }> = [
      { role: "system", content: opts.systemPrompt },
      ...(opts.history || [])
        .filter((h) => h.text && h.text.trim().length > 0)
        .slice(-8)
        .map((h) => ({
          role: (h.isUser ? "user" : "assistant") as "user" | "assistant",
          content: h.text.slice(0, 2000),
        })),
      { role: "user", content: opts.userPrompt },
    ];

    let lastErrorMessage = "All selected AI providers failed.";
    let lastHttpStatus = 502;
    let lastComponent = "AI_GATEWAY_ERROR";

    for (let i = 0; i < chain.length; i++) {
      const provider = chain[i];
      const modelForProvider = this.resolveDefaultModel(
        provider,
        requestedProvider === provider || requestedProvider === "AUTO" ? requestedModel : undefined
      );
      const remainingBudget = totalBudget - (Date.now() - startMs);
      if (i > 0 && (remainingBudget < 2_000 || opts.signal?.aborted)) {
        break;
      }

      if (!this.isProviderConfigured(provider)) {
        const msg = `${AI_PROVIDER_CATALOG[provider].secretName} is not configured on Cloudflare Worker.`;
        attempts.push({
          provider,
          model: modelForProvider,
          resolvedModel: modelForProvider,
          ok: false,
          httpStatus: 0,
          latencyMs: 0,
          promptTokens: 0,
          completionTokens: 0,
          totalTokens: 0,
          rateLimited: false,
          cooldownAppliedMs: 0,
          error: msg,
          timestampMs: Date.now(),
        });
        lastErrorMessage = msg;
        lastHttpStatus = 500;
        lastComponent = `${provider}_KEY_MISSING`;
        if (!allowFailover) break;
        continue;
      }

      const cooldown = this.isCoolingDown(provider, opts.telemetry);
      if (cooldown.cooling && allowFailover && i < chain.length - 1) {
        const secLeft = Math.max(1, Math.ceil((cooldown.cooldownUntilMs - Date.now()) / 1000));
        const msg = `${AI_PROVIDER_CATALOG[provider].displayName} skipped during rate-limit cooldown (${secLeft}s remaining).`;
        attempts.push({
          provider,
          model: modelForProvider,
          resolvedModel: modelForProvider,
          ok: false,
          httpStatus: 429,
          latencyMs: 0,
          promptTokens: 0,
          completionTokens: 0,
          totalTokens: 0,
          rateLimited: true,
          cooldownAppliedMs: cooldown.cooldownUntilMs - Date.now(),
          error: msg,
          timestampMs: Date.now(),
        });
        lastErrorMessage = msg;
        lastHttpStatus = 429;
        lastComponent = `${provider}_COOLDOWN`;
        continue;
      }

      const remainingChainCount = Math.max(1, chain.length - i);
      const multiProviderCapMs =
        remainingChainCount > 1
          ? Math.min(totalBudget <= 12_000 ? 4_500 : 7_500, Math.max(3_200, Math.floor(remainingBudget * 0.45)))
          : remainingBudget;
      const attemptBudget = Math.min(11_000, multiProviderCapMs);
      const attemptStart = Date.now();

      try {
        if (provider === "GEMINI") {
          // Strict model transparency: when failover is disabled on Gemini, preserve exact requested Gemini model via tight deadline (no silent model hop)
          const geminiTimeout = allowFailover ? attemptBudget : Math.min(attemptBudget, 10_000);
          let rawText = "";
          let modelUsed = modelForProvider;

          if (opts.geminiDirect && allowFailover) {
            const gRes = await opts.geminiDirect(modelForProvider, geminiTimeout, opts.signal);
            rawText = gRes.text;
            modelUsed = gRes.modelUsed;
          } else {
            const client = this.createGeminiClient(modelForProvider);
            const gRes = await client.chatWithContextStrictOrFailover(
              opts.systemPrompt,
              opts.userPrompt,
              opts.temperature,
              opts.maxTokens,
              opts.jsonMode ? "application/json" : undefined,
              opts.history || [],
              {
                deadlineMs: geminiTimeout,
                signal: opts.signal,
                allowModelFailover: allowFailover,
              }
            );
            rawText = gRes.text;
            modelUsed = gRes.modelUsed;
          }

          const parsed = opts.parseResult(rawText, "GEMINI", modelUsed);
          const attemptLatency = Date.now() - attemptStart;
          const estUsage: AiTokenUsage = {
            promptTokens: Math.ceil((opts.systemPrompt.length + opts.userPrompt.length) / 4),
            completionTokens: Math.ceil(rawText.length / 4),
            totalTokens: Math.ceil((opts.systemPrompt.length + opts.userPrompt.length + rawText.length) / 4),
          };
          aggregateUsage.promptTokens += estUsage.promptTokens;
          aggregateUsage.completionTokens += estUsage.completionTokens;
          aggregateUsage.totalTokens += estUsage.totalTokens;

          attempts.push({
            provider: "GEMINI",
            model: modelForProvider,
            resolvedModel: modelUsed,
            ok: true,
            httpStatus: 200,
            latencyMs: attemptLatency,
            promptTokens: estUsage.promptTokens,
            completionTokens: estUsage.completionTokens,
            totalTokens: estUsage.totalTokens,
            rateLimited: false,
            cooldownAppliedMs: 0,
            error: "",
            timestampMs: Date.now(),
          });

          const failoverOccurred =
            i > 0 ||
            (requestedProvider !== "AUTO" && requestedProvider !== "GEMINI") ||
            modelUsed !== modelForProvider;

          return {
            value: parsed,
            meta: {
              requestedProvider,
              requestedModel: requestedModel || modelForProvider,
              providerUsed: "GEMINI",
              modelUsed,
              resolvedModel: modelUsed,
              failoverOccurred,
              latencyMs: Date.now() - startMs,
              tokenUsage: aggregateUsage,
              attempts,
            },
          };
        }

        // Unified OpenAI-compatible path: GROQ, OPENROUTER, SAMBANOVA
        const res = await this.callOpenAiCompatibleChat({
          provider,
          model: modelForProvider,
          messages: openAiMessages,
          temperature: opts.temperature,
          maxTokens: opts.maxTokens,
          jsonMode: opts.jsonMode,
          timeoutMs: attemptBudget,
          signal: opts.signal,
        });

        // Parse & validate BEFORE accepting provider output (never accept malformed JSON / unverified output)
        const parsed = opts.parseResult(res.text, provider, res.resolvedModel);
        const attemptLatency = Date.now() - attemptStart;
        aggregateUsage.promptTokens += res.tokenUsage.promptTokens;
        aggregateUsage.completionTokens += res.tokenUsage.completionTokens;
        aggregateUsage.totalTokens += res.tokenUsage.totalTokens;

        attempts.push({
          provider,
          model: modelForProvider,
          resolvedModel: res.resolvedModel,
          ok: true,
          httpStatus: res.httpStatus,
          latencyMs: attemptLatency,
          promptTokens: res.tokenUsage.promptTokens,
          completionTokens: res.tokenUsage.completionTokens,
          totalTokens: res.tokenUsage.totalTokens,
          rateLimited: false,
          cooldownAppliedMs: 0,
          remainingRequests: res.remainingRequests,
          remainingTokens: res.remainingTokens,
          error: "",
          timestampMs: Date.now(),
        });

        const failoverOccurred =
          i > 0 || (requestedProvider !== "AUTO" && requestedProvider !== provider);

        return {
          value: parsed,
          meta: {
            requestedProvider,
            requestedModel: requestedModel || modelForProvider,
            providerUsed: provider,
            modelUsed: modelForProvider,
            resolvedModel: res.resolvedModel,
            failoverOccurred,
            latencyMs: Date.now() - startMs,
            tokenUsage: aggregateUsage,
            attempts,
          },
        };
      } catch (err) {
        const attemptLatency = Date.now() - attemptStart;
        let httpStatus = 502;
        let rateLimited = false;
        let cooldownMs = 0;
        let transient = true;
        let remainingRequests: number | null = null;
        let remainingTokens: number | null = null;
        const message = err instanceof Error ? err.message : "AI request failed";

        if (err instanceof OpenAiCompatibleUpstreamError) {
          httpStatus = err.httpStatus;
          rateLimited = err.rateLimited;
          cooldownMs = err.cooldownAppliedMs;
          transient = err.transient;
          remainingRequests = err.remainingRequests;
          remainingTokens = err.remainingTokens;
        } else if (err instanceof GeminiTimeoutError) {
          httpStatus = 504;
          cooldownMs = 5_000;
          transient = true;
        } else if (err instanceof GeminiUpstreamError) {
          httpStatus = err.upstreamStatus;
          rateLimited = err.upstreamStatus === 429;
          cooldownMs = rateLimited ? 15_000 : err.upstreamStatus === 503 ? 8_000 : 0;
          transient = err.transient;
        } else {
          // Schema / JSON parse failure from parseResult -> non-200 conceptual error
          httpStatus = 422;
          transient = true;
        }

        attempts.push({
          provider,
          model: modelForProvider,
          resolvedModel: modelForProvider,
          ok: false,
          httpStatus,
          latencyMs: attemptLatency,
          promptTokens: 0,
          completionTokens: 0,
          totalTokens: 0,
          rateLimited,
          cooldownAppliedMs: cooldownMs,
          remainingRequests,
          remainingTokens,
          error: message.slice(0, 260),
          timestampMs: Date.now(),
        });

        lastErrorMessage = message;
        lastHttpStatus = httpStatus;
        lastComponent =
          provider === "GEMINI" && httpStatus === 504
            ? "GEMINI_AI_TIMEOUT"
            : provider === "GEMINI" && transient && (httpStatus === 503 || httpStatus === 429)
            ? "GEMINI_AI_UNAVAILABLE"
            : rateLimited
            ? `${provider}_RATE_LIMITED`
            : httpStatus === 504
            ? `${provider}_TIMEOUT`
            : `${provider}_ERROR`;

        if (!allowFailover || (!transient && httpStatus !== 401 && httpStatus !== 403 && i === chain.length - 1)) {
          break;
        }
        if (!allowFailover) {
          break;
        }
      }
    }

    throw new AiGatewayFailureError(
      lastErrorMessage,
      lastHttpStatus,
      lastComponent,
      requestedProvider,
      requestedModel || this.resolveDefaultModel(chain[0], requestedModel),
      attempts,
      aggregateUsage
    );
  }

  async testProviderIndependently(
    provider: AiProviderId,
    modelOverride?: string,
    deadlineMs = 9_000
  ): Promise<{ result: AiProviderTestResult; attempt: AiGatewayAttemptLog | null }> {
    const desc = AI_PROVIDER_CATALOG[provider];
    const configured = this.isProviderConfigured(provider);
    const modelRequested = this.resolveDefaultModel(provider, modelOverride);

    if (!configured) {
      return {
        result: {
          provider,
          displayName: desc.displayName,
          configured: false,
          ok: false,
          status: "UNCONFIGURED",
          modelRequested,
          resolvedModel: modelRequested,
          httpStatus: 0,
          latencyMs: 0,
          tokenUsage: { promptTokens: 0, completionTokens: 0, totalTokens: 0 },
          remainingRequests: null,
          remainingTokens: null,
          cooldownUntilMs: 0,
          message: `Configure ${desc.secretName} in Cloudflare Worker Secrets.`,
          error: `Missing secret ${desc.secretName}`,
        },
        attempt: null,
      };
    }

    const startMs = Date.now();
    try {
      const { value, meta } = await this.runTextPipeline<{ status: string }>({
        requestedProvider: provider,
        requestedModel: modelRequested,
        allowProviderFailover: false,
        deadlineMs,
        systemPrompt: 'Respond ONLY with valid JSON: {"status":"READY"}',
        userPrompt: `Health verification ping for NEMOTRADE AI provider ${provider}.`,
        temperature: 0.0,
        maxTokens: 128,
        jsonMode: true,
        parseResult: (raw) => {
          const cleaned = stripReasoningAndMarkdown(raw);
          const s = cleaned.indexOf("{");
          const e = cleaned.lastIndexOf("}");
          if (s !== -1 && e > s) {
            const parsed = JSON.parse(cleaned.slice(s, e + 1)) as { status?: string };
            return { status: String(parsed.status || "READY") };
          }
          if (cleaned.length > 0) {
            return { status: "READY" };
          }
          throw new Error("Empty probe response");
        },
      });

      const attempt = meta.attempts[0] || null;
      return {
        result: {
          provider,
          displayName: desc.displayName,
          configured: true,
          ok: true,
          status: "PASS",
          modelRequested,
          resolvedModel: meta.resolvedModel,
          httpStatus: attempt?.httpStatus || 200,
          latencyMs: meta.latencyMs,
          tokenUsage: meta.tokenUsage,
          remainingRequests: attempt?.remainingRequests ?? null,
          remainingTokens: attempt?.remainingTokens ?? null,
          cooldownUntilMs: 0,
          message: `PASS (${value.status}) • ${meta.resolvedModel} (${meta.latencyMs}ms)`,
          error: "",
        },
        attempt,
      };
    } catch (err) {
      const failure = err instanceof AiGatewayFailureError ? err : null;
      const attempt = failure?.attempts[0] || null;
      const httpStatus = failure?.httpStatus || 502;
      const errMsg = err instanceof Error ? err.message : "Probe failed";
      const cooldownUntilMs =
        attempt && attempt.cooldownAppliedMs > 0 ? Date.now() + attempt.cooldownAppliedMs : 0;

      return {
        result: {
          provider,
          displayName: desc.displayName,
          configured: true,
          ok: false,
          status: "FAIL",
          modelRequested,
          resolvedModel: modelRequested,
          httpStatus,
          latencyMs: Date.now() - startMs,
          tokenUsage: failure?.tokenUsage || { promptTokens: 0, completionTokens: 0, totalTokens: 0 },
          remainingRequests: attempt?.remainingRequests ?? null,
          remainingTokens: attempt?.remainingTokens ?? null,
          cooldownUntilMs,
          message: `FAIL (HTTP ${httpStatus}): ${errMsg.slice(0, 140)}`,
          error: errMsg,
        },
        attempt,
      };
    }
  }

  async testAllProvidersIndependently(
    modelOverrides: Partial<Record<AiProviderId, string>> = {}
  ): Promise<{
    results: AiProviderTestResult[];
    attempts: AiGatewayAttemptLog[];
    anyOk: boolean;
    passedCount: number;
    configuredCount: number;
  }> {
    const settled = await Promise.all(
      AI_PROVIDER_PRIORITY.map((provider) =>
        this.testProviderIndependently(provider, modelOverrides[provider], 8_500)
      )
    );
    const results = settled.map((s) => s.result);
    const attempts = settled.map((s) => s.attempt).filter((a): a is AiGatewayAttemptLog => a !== null);
    const passedCount = results.filter((r) => r.ok).length;
    const configuredCount = results.filter((r) => r.configured).length;
    return {
      results,
      attempts,
      anyOk: passedCount > 0,
      passedCount,
      configuredCount,
    };
  }

  async testGatewayConnection(opts: AiGatewayOptions & { telemetry?: StoredAiGatewayTelemetry | null }): Promise<{
    ok: boolean;
    requestedProvider: AiGatewayMode;
    requestedModel: string;
    providerUsed: AiProviderId;
    modelUsed: string;
    resolvedModel: string;
    failoverOccurred: boolean;
    latencyMs: number;
    httpStatus: number;
    component: string;
    message: string;
    tokenUsage: AiTokenUsage;
    attempts: AiGatewayAttemptLog[];
  }> {
    const reqProvider = normalizeAiGatewayMode(opts.preferredProvider || this.defaultProviderMode());
    const allowFailover = opts.allowProviderFailover ?? true;
    const startMs = Date.now();
    try {
      const { meta } = await this.runTextPipeline<{ status: string }>({
        requestedProvider: reqProvider,
        requestedModel: opts.modelId,
        allowProviderFailover: allowFailover,
        telemetry: opts.telemetry,
        deadlineMs: opts.deadlineMs ?? 10_000,
        signal: opts.signal,
        systemPrompt: 'Respond strictly with valid JSON: {"status":"ready"}',
        userPrompt: "Confirm institutional USD-M Futures quantitative agent readiness.",
        temperature: 0.0,
        maxTokens: 128,
        jsonMode: true,
        parseResult: (raw) => {
          const cleaned = stripReasoningAndMarkdown(raw);
          const s = cleaned.indexOf("{");
          const e = cleaned.lastIndexOf("}");
          if (s !== -1 && e > s) {
            const obj = JSON.parse(cleaned.slice(s, e + 1)) as { status?: string };
            return { status: String(obj.status || "ready") };
          }
          if (cleaned.length > 0) return { status: "ready" };
          throw new Error("Empty readiness payload");
        },
      });
      return {
        ok: true,
        requestedProvider: meta.requestedProvider,
        requestedModel: meta.requestedModel,
        providerUsed: meta.providerUsed,
        modelUsed: meta.modelUsed,
        resolvedModel: meta.resolvedModel,
        failoverOccurred: meta.failoverOccurred,
        latencyMs: meta.latencyMs,
        httpStatus: 200,
        component: `${meta.providerUsed}_AI_ENGINE`,
        message: meta.failoverOccurred
          ? `Connected via failover to ${AI_PROVIDER_CATALOG[meta.providerUsed].displayName} (${meta.resolvedModel}, ${meta.latencyMs}ms)`
          : `Connected to ${AI_PROVIDER_CATALOG[meta.providerUsed].displayName} (${meta.resolvedModel}, ${meta.latencyMs}ms)`,
        tokenUsage: meta.tokenUsage,
        attempts: meta.attempts,
      };
    } catch (err) {
      const failure = err instanceof AiGatewayFailureError ? err : null;
      const primary = reqProvider === "AUTO" ? "GROQ" : reqProvider;
      return {
        ok: false,
        requestedProvider: reqProvider,
        requestedModel: failure?.requestedModel || this.resolveDefaultModel(primary, opts.modelId),
        providerUsed: primary,
        modelUsed: failure?.requestedModel || this.resolveDefaultModel(primary, opts.modelId),
        resolvedModel: failure?.requestedModel || this.resolveDefaultModel(primary, opts.modelId),
        failoverOccurred: false,
        latencyMs: Date.now() - startMs,
        httpStatus: failure?.httpStatus || 502,
        component: failure?.component || "AI_GATEWAY_ERROR",
        message: err instanceof Error ? err.message : "AI connectivity check failed.",
        tokenUsage: failure?.tokenUsage || { promptTokens: 0, completionTokens: 0, totalTokens: 0 },
        attempts: failure?.attempts || [],
      };
    }
  }

  async chatWithContext(
    question: string,
    contextSummary: string,
    history: Array<{ isUser: boolean; text: string }> = [],
    opts: AiGatewayOptions & { telemetry?: StoredAiGatewayTelemetry | null } = {}
  ): Promise<{ text: string; meta: AiGatewayMeta }> {
    const systemPrompt = [
      "You are the Autonomous AI Quant Strategist for NEMOTRADE AI, an institutional Binance USD-M Perpetual Futures trading specialist with zero tolerance for fabrication.",
      "Rules:",
      "1. Automated and manual execution uses Binance USD-M Perpetual Futures ONLY (LONG / SHORT / NO_TRADE, Isolated/Cross leverage, funding rate & liquidation awareness).",
      "2. Reference exact Mark/Last prices, EMA 9/21/50 stack, ADX14 trend strength, VWAP distance, RSI14, MACD, Bollinger %B, Funding Rate, ATR volatility stops, and exact Risk/Reward.",
      "3. Never fabricate prices or ask for/output API keys or secrets.",
    ].join("\n");

    const userPrompt = `Live Portfolio & Binance USD-M Futures Telemetry:\n${contextSummary}\n\nTrader Question:\n${question}\n\nProvide a crisp, actionable, institutional Futures analysis.`;

    const { value, meta } = await this.runTextPipeline<string>({
      requestedProvider: opts.preferredProvider,
      requestedModel: opts.modelId,
      allowProviderFailover: opts.allowProviderFailover,
      telemetry: opts.telemetry,
      deadlineMs: opts.deadlineMs ?? 18_000,
      signal: opts.signal,
      systemPrompt,
      userPrompt,
      history,
      temperature: 0.2,
      maxTokens: 2048,
      jsonMode: false,
      parseResult: (raw) => {
        const clean = raw.replace(/<think>[\s\S]*?<\/think>/gi, "").trim();
        if (!clean) throw new Error("Empty AI chat reply.");
        return clean;
      },
    });
    return { text: value, meta };
  }

  async analyzeMarketsRanked(
    ctx: AiPromptContext,
    opts: AiGatewayOptions & { telemetry?: StoredAiGatewayTelemetry | null } = {},
    temperature = 0.15
  ): Promise<{
    decisions: AiDecision[];
    decision: AiDecision;
    meta: AiGatewayMeta;
  }> {
    const validator = new GeminiAgentClient("", "", DEFAULT_PRIMARY_GEMINI_MODEL);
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
      "Return ONLY strictly valid JSON matching:",
      `{"candidates":[{"action":"LONG|SHORT|NO_TRADE","symbol":"<SYMBOL_FROM_TELEMETRY>","confidence":0.0,"entryPrice":0,"stopLoss":0,"takeProfit":0,"positionFraction":0.0,"setupType":"TREND_CONTINUATION|BREAKOUT|PULLBACK_RECLAIM|MEAN_REVERSION|NONE","recommendedLeverage":${maxLev},"technicalSummary":"...","reasoning":"...","rejectedPairs":[]}],"rejectedPairs":["..."]}`,
    ]
      .filter(Boolean)
      .join("\n");

    const orderedSnaps = selectBalancedSnapshots(ctx.snapshots, 12).map((s) => ({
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
      marketTelemetry: orderedSnaps,
    };

    const { value: decisions, meta } = await this.runTextPipeline<AiDecision[]>({
      requestedProvider: opts.preferredProvider,
      requestedModel: opts.modelId,
      allowProviderFailover: opts.allowProviderFailover,
      telemetry: opts.telemetry,
      deadlineMs: ctx.deadlineMs ?? opts.deadlineMs ?? 15_000,
      signal: ctx.signal ?? opts.signal,
      systemPrompt,
      userPrompt: JSON.stringify(userPayload),
      temperature,
      maxTokens: 1536,
      jsonMode: true,
      parseResult: (raw) => validator.extractRankedCandidatesJson(raw, maxLev),
    });

    return {
      decisions,
      decision: decisions[0],
      meta,
    };
  }

  async analyzeChartVision(opts: {
    imageBase64: string;
    mimeType: string;
    note: string;
    liveTickerContext: string;
    minConfidence: number;
    minRiskRewardRatio: number;
    requestedProvider?: string;
    modelId?: string;
    allowProviderFailover?: boolean;
  }): Promise<{ vision: Record<string, unknown>; meta: AiGatewayMeta }> {
    const requestedProvider = normalizeAiGatewayMode(opts.requestedProvider || "GEMINI");
    if (
      requestedProvider !== "AUTO" &&
      requestedProvider !== "GEMINI" &&
      opts.allowProviderFailover === false
    ) {
      throw new AiGatewayFailureError(
        `${AI_PROVIDER_CATALOG[requestedProvider].displayName} is text-only and does not support chart image vision. Switch to Gemini or enable Auto Failover for chart vision.`,
        400,
        "VISION_UNSUPPORTED_BY_PROVIDER",
        requestedProvider,
        this.resolveDefaultModel(requestedProvider, opts.modelId),
        [],
        { promptTokens: 0, completionTokens: 0, totalTokens: 0 }
      );
    }

    const geminiModel = this.resolveDefaultModel("GEMINI", opts.modelId);
    const client = this.createGeminiClient(geminiModel);
    const res = await client.analyzeChartVision({
      imageBase64: opts.imageBase64,
      mimeType: opts.mimeType,
      note: opts.note,
      liveTickerContext: opts.liveTickerContext,
      minConfidence: opts.minConfidence,
      minRiskRewardRatio: opts.minRiskRewardRatio,
    });

    const estUsage: AiTokenUsage = {
      promptTokens: 600,
      completionTokens: 280,
      totalTokens: 880,
    };
    const attempt: AiGatewayAttemptLog = {
      provider: "GEMINI",
      model: geminiModel,
      resolvedModel: res.modelUsed,
      ok: true,
      httpStatus: 200,
      latencyMs: res.latencyMs,
      promptTokens: estUsage.promptTokens,
      completionTokens: estUsage.completionTokens,
      totalTokens: estUsage.totalTokens,
      rateLimited: false,
      cooldownAppliedMs: 0,
      error: "",
      timestampMs: Date.now(),
    };

    return {
      vision: res.vision,
      meta: {
        requestedProvider,
        requestedModel: opts.modelId?.trim() || geminiModel,
        providerUsed: "GEMINI",
        modelUsed: res.modelUsed,
        resolvedModel: res.modelUsed,
        failoverOccurred: requestedProvider !== "AUTO" && requestedProvider !== "GEMINI",
        latencyMs: res.latencyMs,
        tokenUsage: estUsage,
        attempts: [attempt],
      },
    };
  }
}

function selectBalancedSnapshots<T extends { symbol: string; quantScore: number }>(
  snapshots: T[],
  limit: number
): T[] {
  if (snapshots.length <= limit) return snapshots;
  const bullish = [...snapshots].filter((s) => s.quantScore > 0).sort((a, b) => b.quantScore - a.quantScore);
  const bearish = [...snapshots].filter((s) => s.quantScore < 0).sort((a, b) => a.quantScore - b.quantScore);
  const ordered: T[] = [];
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

export function summarizeGatewayReadiness(
  gateway: MultiProviderAiGateway,
  telemetry: StoredAiGatewayTelemetry | null | undefined,
  preferredProvider?: string | null,
  preferredModel?: string | null,
  allowFailover = true,
  latestMeta?: Pick<
    AiGatewayMeta,
    "requestedProvider" | "requestedModel" | "providerUsed" | "modelUsed" | "resolvedModel" | "failoverOccurred" | "attempts"
  > | null,
  nowMs = Date.now()
): AiGatewayReadinessSummary {
  const requestedMode = normalizeAiGatewayMode(
    latestMeta?.requestedProvider || preferredProvider || gateway.defaultProviderMode()
  );
  const reqModel = (latestMeta?.requestedModel || preferredModel || "").trim();
  const latestAttemptByProvider = new Map<AiProviderId, AiGatewayAttemptLog>();
  for (const att of latestMeta?.attempts || []) {
    latestAttemptByProvider.set(att.provider, att);
  }

  const rawItems = {} as Record<AiProviderId, AiGatewayProviderReadinessItem>;
  for (const pid of AI_PROVIDER_PRIORITY) {
    const desc = AI_PROVIDER_CATALOG[pid];
    const configured = gateway.isProviderConfigured(pid);
    const stat = telemetry?.providers?.[pid];
    const latestAtt = latestAttemptByProvider.get(pid);

    const lastAttemptAtMs = Math.max(stat?.lastAttemptAtMs || 0, latestAtt?.timestampMs || 0);
    const lastSuccessAtMs = latestAtt
      ? latestAtt.ok
        ? latestAtt.timestampMs
        : stat?.lastSuccessAtMs || 0
      : stat?.lastSuccessAtMs || 0;
    const httpStatus = latestAtt ? latestAtt.httpStatus : stat?.lastHttpStatus || 0;
    const lastError = latestAtt ? latestAtt.error : stat?.lastError || "";
    const cooldownUntilMs = latestAtt
      ? latestAtt.cooldownAppliedMs > 0
        ? Math.max(stat?.cooldownUntilMs || 0, latestAtt.timestampMs + latestAtt.cooldownAppliedMs)
        : latestAtt.ok
        ? 0
        : stat?.cooldownUntilMs || 0
      : stat?.cooldownUntilMs || 0;
    const cooldownRemainingSec =
      cooldownUntilMs > nowMs ? Math.max(1, Math.ceil((cooldownUntilMs - nowMs) / 1000)) : 0;
    const resolvedModel =
      (latestAtt?.resolvedModel || stat?.lastResolvedModel || "").trim() ||
      gateway.resolveDefaultModel(pid, requestedMode === pid || requestedMode === "AUTO" ? reqModel : undefined);
    const latencyMs = latestAtt ? latestAtt.latencyMs : stat?.lastLatencyMs || 0;

    const attemptedUpstream = configured && lastAttemptAtMs > 0 && httpStatus > 0 && !lastError.includes("not configured");
    const errLower = lastError.toLowerCase();
    const reachable =
      attemptedUpstream &&
      httpStatus !== 504 &&
      httpStatus !== 502 &&
      !errLower.includes("timed out") &&
      !errLower.includes("network error");

    const latestSucceeded =
      latestAtt != null
        ? latestAtt.ok
        : lastAttemptAtMs > 0 && lastSuccessAtMs > 0 && lastSuccessAtMs >= lastAttemptAtMs && lastError === "";
    const healthy =
      configured &&
      latestSucceeded &&
      httpStatus >= 200 &&
      httpStatus < 300 &&
      cooldownRemainingSec === 0;

    const status: AiGatewayProviderReadinessItem["status"] = !configured
      ? "UNCONFIGURED"
      : cooldownRemainingSec > 0 && !healthy
      ? "COOLDOWN"
      : healthy
      ? "PASS"
      : lastAttemptAtMs > 0
      ? "FAIL"
      : "UNVERIFIED";

    rawItems[pid] = {
      provider: pid,
      displayName: desc.displayName,
      configured,
      reachable,
      healthy,
      selected: false,
      status,
      httpStatus,
      resolvedModel,
      latencyMs,
      cooldownRemainingSec,
      error: configured ? lastError : `Missing secret ${desc.secretName}`,
    };
  }

  let activeProvider: AiProviderId;
  let activeModel: string;
  let failoverActive = false;

  if (latestMeta && rawItems[latestMeta.providerUsed]?.healthy) {
    activeProvider = latestMeta.providerUsed;
    activeModel = (latestMeta.resolvedModel || latestMeta.modelUsed || rawItems[activeProvider].resolvedModel).trim();
    failoverActive =
      Boolean(latestMeta.failoverOccurred) ||
      (requestedMode !== "AUTO" && requestedMode !== activeProvider);
  } else if (requestedMode !== "AUTO" && !allowFailover) {
    activeProvider = requestedMode;
    activeModel = reqModel || rawItems[activeProvider].resolvedModel;
  } else if (requestedMode !== "AUTO" && allowFailover) {
    if (rawItems[requestedMode].healthy) {
      activeProvider = requestedMode;
      activeModel = reqModel || rawItems[activeProvider].resolvedModel;
    } else if (rawItems[requestedMode].status === "UNVERIFIED" && !AI_PROVIDER_PRIORITY.some((p) => rawItems[p].healthy)) {
      activeProvider = requestedMode;
      activeModel = reqModel || rawItems[activeProvider].resolvedModel;
    } else {
      const firstHealthy = AI_PROVIDER_PRIORITY.find((p) => rawItems[p].healthy);
      if (firstHealthy) {
        activeProvider = firstHealthy;
        activeModel = rawItems[firstHealthy].resolvedModel;
        failoverActive = firstHealthy !== requestedMode;
      } else {
        activeProvider = requestedMode;
        activeModel = reqModel || rawItems[activeProvider].resolvedModel;
      }
    }
  } else {
    const firstHealthy = AI_PROVIDER_PRIORITY.find((p) => rawItems[p].healthy);
    const firstConfigured = AI_PROVIDER_PRIORITY.find((p) => rawItems[p].configured);
    activeProvider = firstHealthy || firstConfigured || "GROQ";
    activeModel =
      reqModel && activeProvider === AI_PROVIDER_PRIORITY[0]
        ? reqModel
        : rawItems[activeProvider].resolvedModel;
  }

  const providers = {} as Record<AiProviderId, AiGatewayProviderReadinessItem>;
  for (const pid of AI_PROVIDER_PRIORITY) {
    providers[pid] = {
      ...rawItems[pid],
      selected: pid === activeProvider,
    };
  }

  const configuredCount = AI_PROVIDER_PRIORITY.filter((p) => providers[p].configured).length;
  const reachableCount = AI_PROVIDER_PRIORITY.filter((p) => providers[p].reachable).length;
  const healthyCount = AI_PROVIDER_PRIORITY.filter((p) => providers[p].healthy).length;
  const activeItem = providers[activeProvider];
  const anyAttempted = AI_PROVIDER_PRIORITY.some((p) => providers[p].status === "FAIL" || providers[p].status === "PASS" || providers[p].status === "COOLDOWN");

  const gatewayOk =
    configuredCount > 0 &&
    (requestedMode !== "AUTO" && !allowFailover ? activeItem.healthy : activeItem.healthy);

  let gatewayStatus: AiGatewayReadinessStatus;
  if (configuredCount === 0) {
    gatewayStatus = "UNCONFIGURED";
  } else if (gatewayOk && failoverActive) {
    gatewayStatus = "FAILOVER_ACTIVE";
  } else if (gatewayOk) {
    gatewayStatus = "HEALTHY";
  } else if (anyAttempted) {
    gatewayStatus = "ERROR";
  } else {
    gatewayStatus = "UNVERIFIED";
  }

  const failedNotes = AI_PROVIDER_PRIORITY
    .filter((p) => p !== activeProvider && providers[p].configured && (providers[p].status === "FAIL" || providers[p].status === "COOLDOWN"))
    .map((p) => {
      const it = providers[p];
      const code = it.httpStatus > 0 ? `HTTP ${it.httpStatus}` : it.status;
      return `${p} (${code})`;
    });

  let switchReason = "";
  if (gatewayOk && (failoverActive || failedNotes.length > 0)) {
    switchReason =
      failedNotes.length > 0
        ? `Selected ${activeProvider} (${activeModel}) — bypassed failing ${failedNotes.join(", ")}`
        : `Selected ${activeProvider} (${activeModel}) via Auto Gateway`;
  } else if (!gatewayOk && activeItem.status === "FAIL") {
    switchReason = `${activeProvider} failed (${activeItem.httpStatus > 0 ? `HTTP ${activeItem.httpStatus}` : activeItem.status}): ${activeItem.error || "Check provider secret or quota"}`;
  } else if (!gatewayOk && configuredCount === 0) {
    switchReason = "No AI provider secrets configured in Cloudflare Worker Secrets.";
  } else if (gatewayOk) {
    switchReason = `${activeProvider} (${activeModel}) verified healthy (HTTP ${activeItem.httpStatus || 200}).`;
  } else {
    switchReason = `Pending live verification for ${activeProvider} (${activeModel}).`;
  }

  return {
    gatewayOk,
    gatewayStatus,
    requestedMode,
    allowFailover,
    activeProvider,
    activeModel,
    switchReason,
    configuredCount,
    reachableCount,
    healthyCount,
    providers,
  };
}
