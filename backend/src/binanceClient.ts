import {
  DEFAULT_GLOBAL_EXPOSURE_LIMITS,
  deriveChildClientOrderId,
  isPercentPriceCloseClientOrderId,
  evaluateGlobalExposure,
  globalExposureLimitsFromEnv,
  globalInFlightExposure,
  GlobalExposureLimits,
  isPercentPriceMarketReject,
  isSafeToRetryAmbiguousRequest,
  percentPriceLimitClosePrice,
  resolveClientOrderId,
} from "./criticalSafety";
import { maskApiKey, signBinanceQuery } from "./cryptoWeb";
import { fetchWithTimeout } from "./rateLimit";
import { OHLCVCandle } from "./technicalAnalysis";
import { BinanceEnvironment, BinanceSpotAccount, BinanceSpotOrderResult, WorkerEnv } from "./types";

/** A reduce-only exit is resting on Binance; the position is NOT closed yet. */
export class ClosePendingError extends Error {
  readonly code = "CLOSE_PENDING_PERCENT_PRICE";
  constructor(
    readonly symbol: string,
    readonly orderId: string,
    readonly limitPrice: number,
    readonly executedQty: number,
    message: string
  ) {
    super(message);
    this.name = "ClosePendingError";
  }
}

export interface BinanceBalance {
  asset: string;
  free: number;
  locked: number;
  walletBalance?: number;
  marginBalance?: number;
  unrealizedProfit?: number;
}

export interface BinanceOrderResult {
  symbol: string;
  orderId: string;
  status: string;
  type: string;
  side: string;
  positionSide?: string;
  price: number;
  origQty: number;
  executedQty: number;
  cummulativeQuoteQty: number;
  avgFillPrice: number;
  commissionTotal: number;
  stopLossOrderId?: string;
  takeProfitOrderId?: string;
  stopLossVerified?: boolean;
  takeProfitVerified?: boolean;
  positionConfirmed?: boolean;
  confirmedPositionAmt?: number;
  dualSidePosition?: boolean;
  effectiveMarginType?: string;
  bracketWarning?: string;
  clientOrderId?: string;
}

export interface BinanceOpenOrderDto {
  symbol: string;
  orderId: string;
  side: string;
  positionSide?: string;
  type: string;
  status: string;
  price: number;
  stopPrice: number;
  origQty: number;
  executedQty: number;
  time: number;
  clientOrderId?: string;
  reduceOnly?: boolean;
}

export interface BinanceAccountTradeDto {
  id: string;
  orderId: string;
  symbol: string;
  price: number;
  qty: number;
  quoteQty: number;
  commission: number;
  commissionAsset: string;
  realizedPnl?: number;
  isBuyer: boolean;
  time: number;
}

export interface SymbolFilters {
  symbol: string;
  status: string;
  contractType: string;
  baseAsset: string;
  quoteAsset: string;
  stepSize: number;
  minQty: number;
  maxQty: number;
  tickSize: number;
  minPrice: number;
  maxPrice: number;
  minNotional: number;
  multiplierUp: number;
  multiplierDown: number;
  marketTakeBound: number;
}

export interface ApiRestrictionCheck {
  spotEnabled: boolean;
  futuresEnabled: boolean;
  withdrawalsDisabled: boolean;
  permissions: string[];
  futuresRestrictionReason?: string;
}

export interface BinanceFuturesAssetDto {
  asset: string;
  walletBalance: number;
  unrealizedProfit: number;
  marginBalance: number;
  availableBalance: number;
}

export interface BinanceFuturesPositionDto {
  symbol: string;
  positionSide: string;
  positionAmt: number;
  entryPrice: number;
  markPrice: number;
  liquidationPrice: number;
  unrealizedProfit: number;
  roePct: number;
  leverage: number;
  marginType: string;
  isolatedMargin: number;
  notional: number;
  environment?: string;
}

export interface BinanceFuturesAccountSummary {
  environment: BinanceEnvironment;
  canTrade: boolean;
  totalWalletBalance: number;
  totalMarginBalance: number;
  availableBalance: number;
  totalUnrealizedProfit: number;
  multiAssetsMargin?: boolean;
  assets: BinanceFuturesAssetDto[];
  positions: BinanceFuturesPositionDto[];
}

export interface BinanceFundingRateDto {
  symbol: string;
  markPrice: number;
  indexPrice: number;
  lastFundingRate: number;
  fundingRatePct: number;
  nextFundingTime: number;
}

export interface BinanceOrderBookDepthDto {
  symbol: string;
  lastUpdateId: number;
  bids: Array<{ price: number; qty: number }>;
  asks: Array<{ price: number; qty: number }>;
}

export interface BinancePublicTradeDto {
  id: string;
  price: number;
  qty: number;
  time: number;
  isBuyerMaker: boolean;
}

export interface BinanceDiagnosticHostResult {
  host: string;
  ok: boolean;
  httpStatus: number;
  geoRestricted451: boolean;
  latencyMs: number;
  serverTimeDiffMs: number | null;
  detail: string;
}

export class BinanceApiError extends Error {
  readonly component: string;
  readonly httpStatus: number;
  readonly binanceCode: number | null;
  readonly host: string;
  readonly wafBlocked: boolean;
  readonly geoRestricted451: boolean;
  readonly recommendedAction: string;

  constructor(opts: {
    message: string;
    component: string;
    httpStatus: number;
    binanceCode?: number | null;
    host?: string;
    wafBlocked?: boolean;
    geoRestricted451?: boolean;
    recommendedAction?: string;
  }) {
    super(opts.message);
    this.name = "BinanceApiError";
    this.component = opts.component;
    this.httpStatus = opts.httpStatus;
    this.binanceCode = opts.binanceCode ?? null;
    this.host = opts.host ?? "";
    this.wafBlocked = opts.wafBlocked ?? false;
    this.geoRestricted451 = opts.geoRestricted451 ?? false;
    this.recommendedAction = opts.recommendedAction ?? "";
  }
}

export class BinanceGeoRestrictedError extends BinanceApiError {
  constructor(message: string, host = "") {
    super({
      message,
      component: "BINANCE_EDGE_GEO",
      httpStatus: 451,
      binanceCode: 0,
      host,
      geoRestricted451: true,
      recommendedAction:
        "Cloudflare Worker PoP is in a Binance geo-restricted region (HTTP 451). Re-save your Binance key in Android Binance Connection for direct device sync.",
    });
    this.name = "BinanceGeoRestrictedError";
  }
}

export const MAINNET_TRADING_HOSTS = [
  "https://api.binance.com",
  "https://api1.binance.com",
];

export const FUTURES_MAINNET_HOSTS = [
  "https://fapi.binance.com",
  "https://fapi1.binance.com",
  "https://fapi2.binance.com",
  "https://fapi3.binance.com",
];

export const FUTURES_TESTNET_HOSTS = ["https://testnet.binancefuture.com"];

export const SPOT_MAINNET_HOSTS = [
  "https://api.binance.com",
  "https://api1.binance.com",
  "https://api2.binance.com",
  "https://api3.binance.com",
];

export const SPOT_TESTNET_HOSTS = ["https://testnet.binance.vision"];

function parseNumeric(val: unknown): number | null {
  const n = Number(val);
  return Number.isFinite(n) ? n : null;
}

export interface RequestBudgetOptions {
  timeoutMs?: number;
  maxRetries?: number;
  maxHosts?: number;
  signal?: AbortSignal;
}

export class BinanceFuturesClient {
  private usedWeight1m = 0;
  private exposureLimits: GlobalExposureLimits = { ...DEFAULT_GLOBAL_EXPOSURE_LIMITS };

  /** Apply owner-configured global exposure caps (env) to this client. */
  setGlobalExposureLimitsFromEnv(env: WorkerEnv): void {
    this.exposureLimits = globalExposureLimitsFromEnv(env);
  }
  private serverOffsetMs: Record<BinanceEnvironment, number> = {
    MAINNET: 0,
    TESTNET: 0,
  };
  private lastTimeSyncMs: Record<BinanceEnvironment, number> = {
    MAINNET: 0,
    TESTNET: 0,
  };
  private positionModeCache = new Map<string, { dualSidePosition: boolean; cachedAtMs: number }>();
  private bracketCache = new Map<string, { maxLeverage: number; cachedAtMs: number }>();
  private preferredHostByEnv = new Map<BinanceEnvironment, string>();
  private algoOrderEndpointPreferred = new Map<BinanceEnvironment, boolean>();
  private knownAlgoOrderIds = new Set<string>();
  private tickers24hCache = new Map<
    BinanceEnvironment,
    {
      data: Array<{
        symbol: string;
        lastPrice: number;
        priceChangePercent: number;
        quoteVolume: number;
        highPrice: number;
        lowPrice: number;
      }>;
      cachedAtMs: number;
    }
  >();
  private fundingCache = new Map<BinanceEnvironment, { data: BinanceFundingRateDto[]; cachedAtMs: number }>();
  private klinesCache = new Map<string, { data: OHLCVCandle[]; cachedAtMs: number }>();
  private inflightKlines = new Map<string, Promise<OHLCVCandle[]>>();

  clearPublicCaches(): void {
    this.tickers24hCache.clear();
    this.fundingCache.clear();
    this.klinesCache.clear();
    this.exchangeInfoCache.clear();
    this.preferredHostByEnv.clear();
  }

  private static isDuplicateClientOrderIdError(err: unknown): boolean {
    const msg = err instanceof Error ? err.message : String(err || "");
    return /duplicate|not unique|client order id/i.test(msg) || msg.includes("-2010");
  }

  private static isAlgoOrderEndpointRequired(err: unknown): boolean {
    const msg = err instanceof Error ? err.message : String(err || "");
    return (
      msg.includes("-4120") ||
      /Algo Order API/i.test(msg) ||
      /not supported for this endpoint/i.test(msg)
    );
  }

  getFuturesHosts(env: BinanceEnvironment): string[] {
    const base = env === "TESTNET" ? FUTURES_TESTNET_HOSTS : FUTURES_MAINNET_HOSTS;
    const preferred = this.preferredHostByEnv.get(env);
    if (!preferred || !base.includes(preferred) || base[0] === preferred) {
      return base;
    }
    return [preferred, ...base.filter((h) => h !== preferred)];
  }

  getSapiHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? [] : MAINNET_TRADING_HOSTS;
  }

  private classifyComponentFromPath(pathAndQuery: string): string {
    if (pathAndQuery.includes("/fapi/v1/order")) return "BINANCE_ORDER_ENGINE";
    if (pathAndQuery.includes("/fapi/v2/account") || pathAndQuery.includes("/fapi/v2/balance") || pathAndQuery.includes("/fapi/v2/positionRisk")) {
      return "BINANCE_FUTURES_ACCOUNT";
    }
    if (pathAndQuery.includes("/sapi/v1/account/apiRestrictions")) return "BINANCE_AUTH";
    if (pathAndQuery.includes("/fapi/v1/leverage") || pathAndQuery.includes("/fapi/v1/marginType") || pathAndQuery.includes("/fapi/v1/positionSide")) {
      return "BINANCE_FUTURES_ACCOUNT";
    }
    return "BINANCE_MARKET_DATA";
  }

  private async requestAcrossHosts(
    hosts: string[],
    pathAndQuery: string,
    init: RequestInit = {},
    budget: RequestBudgetOptions = {},
    envForPref?: BinanceEnvironment
  ): Promise<unknown> {
    let lastError: Error | null = null;
    let saw451 = false;
    let saw451Host = "";
    const hostLimit = budget.maxHosts ? Math.max(1, budget.maxHosts) : hosts.length;
    const candidateHosts = hosts.slice(0, hostLimit);

    for (const base of candidateHosts) {
      if (budget.signal?.aborted) {
        throw new BinanceApiError({
          message: `Cycle deadline exceeded while requesting ${pathAndQuery.split("?")[0]}.`,
          component: this.classifyComponentFromPath(pathAndQuery),
          httpStatus: 504,
          host: base,
          recommendedAction: "Reduce scan workload or retry market scan.",
        });
      }
      try {
        const result = await this.requestWithBackoff(
          `${base}${pathAndQuery}`,
          init,
          0,
          base,
          pathAndQuery,
          budget
        );
        if (envForPref) {
          this.preferredHostByEnv.set(envForPref, base);
        }
        return result;
      } catch (err) {
        const msg = err instanceof Error ? err.message : String(err);
        lastError = err instanceof Error ? err : new Error(msg);
        if (budget.signal?.aborted) {
          throw new BinanceApiError({
            message: `Cycle deadline exceeded during ${pathAndQuery.split("?")[0]}.`,
            component: this.classifyComponentFromPath(pathAndQuery),
            httpStatus: 504,
            host: base,
          });
        }
        if (err instanceof BinanceGeoRestrictedError || msg.includes("(451)")) {
          saw451 = true;
          saw451Host = base;
          if (envForPref && this.preferredHostByEnv.get(envForPref) === base) {
            this.preferredHostByEnv.delete(envForPref);
          }
          continue;
        }
        const isTimeoutErr =
          (err instanceof Error && err.name === "TimeoutError") ||
          msg.toLowerCase().includes("timed out");
        // Definite pre-execution rejections (edge WAF / rate limit) are safe
        // to retry on another host. Ambiguous failures (timeout, 5xx,
        // connection drop) may mean Binance already executed the order:
        // only re-send when the request is idempotent or carries a client
        // order id Binance deduplicates (C2). Otherwise fail explicitly
        // instead of risking a duplicate trade.
        const definiteRejection =
          (err instanceof BinanceApiError && (err.wafBlocked || err.httpStatus === 429 || err.httpStatus === 418)) ||
          msg.includes("Edge WAF HTTP 403") ||
          msg.includes("Binance HTTP 403") ||
          msg.includes("(429)");
        const ambiguousFailure =
          isTimeoutErr ||
          (err instanceof BinanceApiError && err.httpStatus >= 500) ||
          msg.includes("fetch failed") ||
          msg.includes("(503)") ||
          msg.includes("(502)") ||
          msg.includes("(500)") ||
          msg.includes("AbortError");
        if (definiteRejection || (ambiguousFailure && isSafeToRetryAmbiguousRequest(init.method || "GET", pathAndQuery, init.body))) {
          if (envForPref && this.preferredHostByEnv.get(envForPref) === base) {
            this.preferredHostByEnv.delete(envForPref);
          }
          continue;
        }
        if (ambiguousFailure) {
          throw new BinanceApiError({
            message: `AMBIGUOUS ORDER OUTCOME on ${pathAndQuery.split("?")[0]}: request may have executed; not re-sent to another host. Reconcile by client order id / open orders before retrying. (${msg})`,
            component: this.classifyComponentFromPath(pathAndQuery),
            httpStatus: 504,
            host: base,
            recommendedAction: "Query the order by clientOrderId and check positions before any new order.",
          });
        }
        throw lastError;
      }
    }
    if (saw451) {
      throw new BinanceGeoRestrictedError(
        "Binance Futures returned HTTP 451 (geo-restricted location) from this Cloudflare edge region. " +
          "Testnet and non-restricted Cloudflare PoPs remain available.",
        saw451Host
      );
    }
    if (lastError && (lastError.name === "TimeoutError" || lastError.message.toLowerCase().includes("timed out"))) {
      throw new BinanceApiError({
        message: `Binance USD-M Futures request timed out (${pathAndQuery.split("?")[0]}).`,
        component: this.classifyComponentFromPath(pathAndQuery),
        httpStatus: 504,
        recommendedAction: "Binance Futures upstream responded slowly; retrying or using partial scan results.",
      });
    }
    throw (
      lastError ||
      new BinanceApiError({
        message: "All Binance USD-M Futures endpoints failed.",
        component: this.classifyComponentFromPath(pathAndQuery),
        httpStatus: 502,
      })
    );
  }

  private async requestWithBackoff(
    url: string,
    init: RequestInit = {},
    attempt = 0,
    host = "",
    pathAndQuery = "",
    budget: RequestBudgetOptions = {}
  ): Promise<unknown> {
    if (this.usedWeight1m > 1050 && !budget.signal?.aborted) {
      await new Promise((r) => setTimeout(r, 800));
    }

    const mergedHeaders = new Headers(init.headers);
    if (!mergedHeaders.has("Accept")) {
      mergedHeaders.set("Accept", "application/json");
    }

    const timeoutMs = budget.timeoutMs ?? 6_500;
    const maxRetries = budget.maxRetries ?? 1;
    const res = await fetchWithTimeout(url, { ...init, headers: mergedHeaders }, timeoutMs, budget.signal);
    const weightHeader = res.headers.get("x-mbx-used-weight-1m");
    if (weightHeader) {
      this.usedWeight1m = Number(weightHeader) || 0;
    }

    // 429/418 are explicit rejections (safe to retry). 5xx is ambiguous for
    // order POSTs: retry only idempotent / client-order-id requests (C2).
    if (
      (res.status === 429 ||
        res.status === 418 ||
        (res.status >= 502 && isSafeToRetryAmbiguousRequest(init.method || "GET", pathAndQuery || url, init.body))) &&
      attempt < maxRetries &&
      !budget.signal?.aborted
    ) {
      const retryAfterSec = Math.min(2, Math.max(1, Number(res.headers.get("retry-after") || "1")));
      await new Promise((r) => setTimeout(r, retryAfterSec * 300 * (attempt + 1)));
      return this.requestWithBackoff(url, init, attempt + 1, host, pathAndQuery, budget);
    }

    const text = await res.text();
    let json: unknown;
    try {
      json = JSON.parse(text);
    } catch {
      json = { raw: text };
    }

    if (res.status === 451) {
      const msg =
        typeof json === "object" && json !== null && "msg" in json
          ? String((json as { msg: unknown }).msg)
          : "Service unavailable from a restricted location";
      throw new BinanceGeoRestrictedError(`Binance HTTP (451): ${msg}`, host);
    }

    if (!res.ok) {
      const hasJsonMsg = typeof json === "object" && json !== null && "msg" in json;
      const binanceCode =
        typeof json === "object" && json !== null && "code" in json
          ? parseNumeric((json as { code: unknown }).code)
          : null;
      const errCodeStr = binanceCode !== null ? `/${binanceCode}` : "";
      const isHtmlOrEmptyWaf = res.status === 403 && !hasJsonMsg;
      const errMsg = hasJsonMsg
        ? String((json as { msg: unknown }).msg)
        : isHtmlOrEmptyWaf
        ? "Edge WAF HTTP 403"
        : `Binance HTTP ${res.status}`;

      const recommendedAction =
        isHtmlOrEmptyWaf
          ? "Cloudflare PoP egress IP blocked by Binance Edge WAF (HTTP 403). Save API Key & Secret in Android Binance Connection for direct device fallback."
          : binanceCode === -2015
          ? "Enable 'Futures' permission on your Binance API key and verify IP whitelist / Testnet vs Mainnet match."
          : binanceCode === -4061
          ? "Order positionSide mismatch (Hedge Mode vs One-Way). NEMOTRADE auto-queries /fapi/v1/positionSide/dual."
          : binanceCode === -4168
          ? "Account is in Multi-Assets Margin mode; marginType must remain CROSSED."
          : binanceCode === -2021
          ? "Stop/TP trigger price would immediately execute against current Mark Price."
          : binanceCode === -1021
          ? "Clock drift beyond recvWindow; server time re-sync triggered."
          : "";

      throw new BinanceApiError({
        message: `Binance Futures API error (${res.status}${errCodeStr}): ${errMsg}`,
        component: this.classifyComponentFromPath(pathAndQuery || url),
        httpStatus: res.status,
        binanceCode,
        host,
        wafBlocked: isHtmlOrEmptyWaf || (res.status === 403 && binanceCode === null),
        geoRestricted451: false,
        recommendedAction,
      });
    }
    return json;
  }

  private isTimestampError(err: unknown): boolean {
    if (err instanceof BinanceApiError && err.binanceCode === -1021) return true;
    const msg = err instanceof Error ? err.message : String(err);
    return (
      msg.includes("-1021") ||
      msg.toLowerCase().includes("timestamp for this request") ||
      msg.toLowerCase().includes("outside of the recvwindow")
    );
  }

  async syncFuturesServerTime(
    env: BinanceEnvironment,
    force = false,
    extraBiasMs = 0,
    budget: RequestBudgetOptions = {}
  ): Promise<number> {
    const now = Date.now();
    if (!force && extraBiasMs === 0 && now - this.lastTimeSyncMs[env] < 30_000) {
      return this.serverOffsetMs[env];
    }
    let updated = false;
    try {
      let bestRtt = Number.MAX_SAFE_INTEGER;
      let bestOffset: number | null = null;
      let bestT1 = now;
      for (let sample = 0; sample < 2; sample++) {
        const t0 = Date.now();
        const res = (await this.requestAcrossHosts(
          this.getFuturesHosts(env),
          "/fapi/v1/time",
          {},
          { timeoutMs: 3_500, maxRetries: 0, maxHosts: 2, ...budget },
          env
        )) as {
          serverTime?: number;
        };
        const t1 = Date.now();
        if (typeof res.serverTime === "number" && Number.isFinite(res.serverTime)) {
          const rtt = Math.max(0, t1 - t0);
          // Conservative offset: anchor to t1 (arrival) minus 400ms safety buffer so timestamps stay behind serverTime.
          const safeOffset = res.serverTime - t1 - 400;
          if (rtt <= bestRtt) {
            bestRtt = rtt;
            bestOffset = safeOffset;
            bestT1 = t1;
          }
          if (rtt <= 600) break;
        }
      }
      if (bestOffset !== null) {
        this.serverOffsetMs[env] = bestOffset + extraBiasMs;
        this.lastTimeSyncMs[env] = bestT1;
        updated = true;
      }
    } catch {
      // Keep previous offset if /fapi/v1/time fails
    }
    if (!updated && extraBiasMs !== 0) {
      this.serverOffsetMs[env] += extraBiasMs;
      this.lastTimeSyncMs[env] = 0;
    }
    return this.serverOffsetMs[env];
  }

  private async buildSignedParams(
    params: Record<string, string | number>,
    apiSecret: string,
    env: BinanceEnvironment,
    budget: RequestBudgetOptions = {}
  ): Promise<string> {
    const offset = await this.syncFuturesServerTime(env, false, 0, budget);
    const entries = Object.entries({
      ...params,
      recvWindow: 15000,
      timestamp: Date.now() + offset,
    });
    const qs = entries.map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`).join("&");
    const sig = await signBinanceQuery(qs, apiSecret);
    return `${qs}&signature=${sig}`;
  }

  private async signedRequestAcrossHosts(
    hosts: string[],
    path: string,
    method: "GET" | "POST" | "DELETE",
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    params: Record<string, string | number> = {},
    budget: RequestBudgetOptions = {}
  ): Promise<unknown> {
    for (let retry = 0; retry < 2; retry++) {
      const signedPayload = await this.buildSignedParams(params, apiSecret, env, budget);
      try {
        if (method === "POST") {
          return await this.requestAcrossHosts(
            hosts,
            path,
            {
              method: "POST",
              headers: {
                "X-MBX-APIKEY": apiKey,
                "Content-Type": "application/x-www-form-urlencoded",
              },
              body: signedPayload,
            },
            budget,
            env
          );
        }
        const sep = path.includes("?") ? "&" : "?";
        return await this.requestAcrossHosts(
          hosts,
          `${path}${sep}${signedPayload}`,
          {
            method,
            headers: { "X-MBX-APIKEY": apiKey },
          },
          budget,
          env
        );
      } catch (err) {
        if (retry === 0 && !budget.signal?.aborted && this.isTimestampError(err)) {
          const msg = err instanceof Error ? err.message : String(err);
          const extraBiasMs = msg.toLowerCase().includes("ahead") ? -800 : 0;
          await this.syncFuturesServerTime(env, true, extraBiasMs, budget);
          continue;
        }
        throw err;
      }
    }
    throw new BinanceApiError({
      message: "Binance signed request failed after time synchronization.",
      component: this.classifyComponentFromPath(path),
      httpStatus: 400,
      binanceCode: -1021,
    });
  }

  async diagnoseConnectivity(
    env: BinanceEnvironment,
    budget: RequestBudgetOptions = {}
  ): Promise<BinanceDiagnosticHostResult[]> {
    const hosts = this.getFuturesHosts(env);
    const probeTimeoutMs = Math.min(4_000, budget.timeoutMs ?? 4_000);
    return Promise.all(
      hosts.map(async (host): Promise<BinanceDiagnosticHostResult> => {
        const start = Date.now();
        try {
          const res = await fetchWithTimeout(
            `${host}/fapi/v1/time`,
            {
              headers: {
                Accept: "application/json",
              },
            },
            probeTimeoutMs,
            budget.signal
          );
          const latencyMs = Date.now() - start;
          const bodyText = await res.text();
          let serverTimeDiffMs: number | null = null;
          try {
            const parsed = JSON.parse(bodyText) as { serverTime?: number };
            if (typeof parsed.serverTime === "number") {
              serverTimeDiffMs = parsed.serverTime - Date.now();
            }
          } catch {
            // ignore
          }
          return {
            host,
            // HTTP 202 with an empty body is an Edge WAF challenge, not a
            // Binance success: only a 200 carrying serverTime counts.
            ok: res.status === 200 && serverTimeDiffMs !== null,
            httpStatus: res.status,
            geoRestricted451: res.status === 451,
            latencyMs,
            serverTimeDiffMs,
            detail:
              res.status === 451
                ? "HTTP 451: Binance Futures geo-restricted this Cloudflare edge location."
                : res.status === 403
                ? "HTTP 403: Binance Edge WAF blocked Cloudflare PoP egress IP."
                : res.status === 202
                ? "HTTP 202 empty body: Edge WAF challenge, not a Binance success."
                : res.status === 200 && serverTimeDiffMs !== null
                ? "USD-M Futures reachable via Worker"
                : `HTTP ${res.status}`,
          };
        } catch (err) {
          return {
            host,
            ok: false,
            httpStatus: 0,
            geoRestricted451: false,
            latencyMs: Date.now() - start,
            serverTimeDiffMs: null,
            detail: err instanceof Error ? err.message : "Network probe error",
          };
        }
      })
    );
  }

  async getPositionMode(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    force = false
  ): Promise<boolean> {
    const cacheKey = `${env}:${maskApiKey(apiKey)}`;
    const cached = this.positionModeCache.get(cacheKey);
    const now = Date.now();
    if (!force && cached && now - cached.cachedAtMs < 60_000) {
      return cached.dualSidePosition;
    }
    try {
      const res = (await this.signedRequestAcrossHosts(
        this.getFuturesHosts(env),
        "/fapi/v1/positionSide/dual",
        "GET",
        apiKey,
        apiSecret,
        env
      )) as { dualSidePosition?: boolean };
      const dual = Boolean(res.dualSidePosition);
      this.positionModeCache.set(cacheKey, { dualSidePosition: dual, cachedAtMs: now });
      return dual;
    } catch {
      return cached?.dualSidePosition ?? false;
    }
  }

  async getMultiAssetsMode(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment
  ): Promise<boolean> {
    try {
      const res = (await this.signedRequestAcrossHosts(
        this.getFuturesHosts(env),
        "/fapi/v1/multiAssetsMargin",
        "GET",
        apiKey,
        apiSecret,
        env
      )) as { multiAssetsMargin?: boolean };
      return Boolean(res.multiAssetsMargin);
    } catch {
      return false;
    }
  }

  async getSymbolMaxLeverage(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string
  ): Promise<number> {
    const cleanSym = symbol.toUpperCase();
    const cacheKey = `${env}:${maskApiKey(apiKey)}:${cleanSym}`;
    const cached = this.bracketCache.get(cacheKey);
    const now = Date.now();
    if (cached && now - cached.cachedAtMs < 300_000) {
      return cached.maxLeverage;
    }
    try {
      const raw = (await this.signedRequestAcrossHosts(
        this.getFuturesHosts(env),
        "/fapi/v1/leverageBracket",
        "GET",
        apiKey,
        apiSecret,
        env,
        { symbol: cleanSym }
      )) as Array<{ symbol?: string; brackets?: Array<{ initialLeverage?: number }> }>;
      const list = Array.isArray(raw) ? raw : [];
      const row = list.find((r) => String(r.symbol || "").toUpperCase() === cleanSym) || list[0];
      const maxLev = Number(row?.brackets?.[0]?.initialLeverage || 20);
      const bounded = Number.isFinite(maxLev) && maxLev >= 1 ? Math.round(maxLev) : 20;
      this.bracketCache.set(cacheKey, { maxLeverage: bounded, cachedAtMs: now });
      return bounded;
    } catch {
      return 20;
    }
  }

  async getFuturesMarkPrice(symbol: string, env: BinanceEnvironment = "MAINNET"): Promise<number> {
    const cleanSym = symbol.toUpperCase();
    try {
      const raw = (await this.requestAcrossHosts(
        this.getFuturesHosts(env),
        `/fapi/v1/premiumIndex?symbol=${encodeURIComponent(cleanSym)}`
      )) as { markPrice?: string; indexPrice?: string };
      const px = Number(raw.markPrice || raw.indexPrice || 0);
      if (px > 0) return px;
    } catch {
      // fall through
    }
    const tick = (await this.requestAcrossHosts(
      this.getFuturesHosts(env),
      `/fapi/v1/ticker/price?symbol=${encodeURIComponent(cleanSym)}`
    )) as { price?: string };
    return Number(tick.price || 0);
  }

  async getFutures24hTickers(
    symbols: string[] = [],
    env: BinanceEnvironment = "MAINNET",
    budget: RequestBudgetOptions = {}
  ): Promise<
    Array<{
      symbol: string;
      lastPrice: number;
      priceChangePercent: number;
      quoteVolume: number;
      highPrice: number;
      lowPrice: number;
    }>
  > {
    const now = Date.now();
    const cached = this.tickers24hCache.get(env);
    let allUsdtTickers: Array<{
      symbol: string;
      lastPrice: number;
      priceChangePercent: number;
      quoteVolume: number;
      highPrice: number;
      lowPrice: number;
    }>;

    if (cached && now - cached.cachedAtMs < 10_000) {
      allUsdtTickers = cached.data;
    } else {
      const hosts = this.getFuturesHosts(env);
      const [raw, filtersMap] = await Promise.all([
        this.requestAcrossHosts(
          hosts,
          `/fapi/v1/ticker/24hr`,
          {},
          { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2, ...budget },
          env
        ) as Promise<Array<Record<string, string>>>,
        this.getAllFuturesSymbolFiltersMap(env, false, budget).catch(() => new Map<string, SymbolFilters>()),
      ]);
      const enforceExchangeInfo = filtersMap.size > 0;
      allUsdtTickers = raw
        .filter((row) => {
          const sym = String(row.symbol || "").toUpperCase();
          if (!sym.endsWith("USDT") || sym.includes("_")) return false;
          if (enforceExchangeInfo) {
            const f = filtersMap.get(sym);
            if (!f) return false;
            return f.status === "TRADING" && f.contractType === "PERPETUAL" && f.quoteAsset === "USDT";
          }
          return true;
        })
        .map((row) => ({
          symbol: String(row.symbol).toUpperCase(),
          lastPrice: Number(row.lastPrice || 0),
          priceChangePercent: Number(row.priceChangePercent || 0),
          quoteVolume: Number(row.quoteVolume || 0),
          highPrice: Number(row.highPrice || 0),
          lowPrice: Number(row.lowPrice || 0),
        }))
        .filter((t) => t.lastPrice > 0 || t.quoteVolume > 0)
        .sort((a, b) => b.quoteVolume - a.quoteVolume);
      if (allUsdtTickers.length >= 20) {
        this.tickers24hCache.set(env, { data: allUsdtTickers, cachedAtMs: now });
      }
    }

    const set = new Set(symbols.map((s) => s.toUpperCase()));
    if (set.size > 0) {
      return allUsdtTickers.filter((t) => set.has(t.symbol));
    }
    return allUsdtTickers;
  }

  async getTradableUsdtPerpetualSymbols(
    env: BinanceEnvironment = "MAINNET",
    budget: RequestBudgetOptions = {}
  ): Promise<string[]> {
    const map = await this.getAllFuturesSymbolFiltersMap(env, false, budget);
    return Array.from(map.values())
      .filter((f) => f.status === "TRADING" && f.contractType === "PERPETUAL" && f.quoteAsset === "USDT")
      .map((f) => f.symbol)
      .sort();
  }

  async getFuturesKlines(
    symbol: string,
    interval = "1h",
    limit = 100,
    env: BinanceEnvironment = "MAINNET",
    budget: RequestBudgetOptions = {}
  ): Promise<OHLCVCandle[]> {
    const cleanSym = symbol.toUpperCase();
    const cacheKey = `${env}:${cleanSym}:${interval}:${limit}`;
    const now = Date.now();
    const cached = this.klinesCache.get(cacheKey);
    if (cached && now - cached.cachedAtMs < 15_000) {
      return cached.data;
    }
    const existingInflight = this.inflightKlines.get(cacheKey);
    if (existingInflight && !budget.signal) {
      return existingInflight;
    }

    const loadPromise = (async () => {
      const raw = (await this.requestAcrossHosts(
        this.getFuturesHosts(env),
        `/fapi/v1/klines?symbol=${encodeURIComponent(cleanSym)}&interval=${encodeURIComponent(interval)}&limit=${limit}`,
        {},
        { timeoutMs: 4_500, maxRetries: 0, maxHosts: 2, ...budget },
        env
      )) as Array<Array<string | number>>;
      const parsed = raw.map((k) => ({
        openTime: Number(k[0]),
        open: Number(k[1]),
        high: Number(k[2]),
        low: Number(k[3]),
        close: Number(k[4]),
        volume: Number(k[5]),
        closeTime: Number(k[6]),
      }));
      const latestOpenTime = parsed.length > 0 ? parsed[parsed.length - 1].openTime : 0;
      const isLiveCandleWindow = latestOpenTime > 0 && Date.now() - latestOpenTime < 7 * 86_400_000;
      if (parsed.length > 0 && isLiveCandleWindow) {
        if (this.klinesCache.size > 120) {
          for (const [k, v] of this.klinesCache.entries()) {
            if (Date.now() - v.cachedAtMs >= 15_000) this.klinesCache.delete(k);
          }
        }
        this.klinesCache.set(cacheKey, { data: parsed, cachedAtMs: Date.now() });
      }
      return parsed;
    })();

    if (!budget.signal) {
      this.inflightKlines.set(cacheKey, loadPromise);
    }
    try {
      return await loadPromise;
    } finally {
      if (this.inflightKlines.get(cacheKey) === loadPromise) {
        this.inflightKlines.delete(cacheKey);
      }
    }
  }

  async getFuturesOrderBook(
    symbol: string,
    limit = 20,
    env: BinanceEnvironment = "MAINNET"
  ): Promise<BinanceOrderBookDepthDto> {
    const raw = (await this.requestAcrossHosts(
      this.getFuturesHosts(env),
      `/fapi/v1/depth?symbol=${encodeURIComponent(symbol)}&limit=${limit}`
    )) as {
      lastUpdateId?: number;
      bids?: Array<[string, string]>;
      asks?: Array<[string, string]>;
    };
    return {
      symbol,
      lastUpdateId: Number(raw.lastUpdateId || 0),
      bids: (raw.bids || []).map(([p, q]) => ({ price: Number(p), qty: Number(q) })),
      asks: (raw.asks || []).map(([p, q]) => ({ price: Number(p), qty: Number(q) })),
    };
  }

  async getFuturesRecentTrades(
    symbol: string,
    limit = 30,
    env: BinanceEnvironment = "MAINNET"
  ): Promise<BinancePublicTradeDto[]> {
    const raw = (await this.requestAcrossHosts(
      this.getFuturesHosts(env),
      `/fapi/v1/trades?symbol=${encodeURIComponent(symbol)}&limit=${limit}`
    )) as Array<{
      id: number | string;
      price: string;
      qty: string;
      time: number;
      isBuyerMaker: boolean;
    }>;
    return raw.map((t) => ({
      id: String(t.id),
      price: Number(t.price || 0),
      qty: Number(t.qty || 0),
      time: Number(t.time || 0),
      isBuyerMaker: Boolean(t.isBuyerMaker),
    }));
  }

  async getFuturesFundingRates(
    symbols: string[] = [],
    env: BinanceEnvironment = "MAINNET",
    budget: RequestBudgetOptions = {}
  ): Promise<BinanceFundingRateDto[]> {
    const now = Date.now();
    const cached = this.fundingCache.get(env);
    let allRates: BinanceFundingRateDto[];
    if (cached && now - cached.cachedAtMs < 30_000) {
      allRates = cached.data;
    } else {
      const raw = (await this.requestAcrossHosts(
        this.getFuturesHosts(env),
        `/fapi/v1/premiumIndex`,
        {},
        { timeoutMs: 4_500, maxRetries: 0, maxHosts: 2, ...budget },
        env
      )) as Array<{
        symbol: string;
        markPrice?: string;
        indexPrice?: string;
        lastFundingRate?: string;
        nextFundingTime?: number;
      }>;
      allRates = raw
        .filter((r) => String(r.symbol || "").toUpperCase().endsWith("USDT"))
        .map((r) => {
          const rate = Number(r.lastFundingRate || 0);
          return {
            symbol: String(r.symbol).toUpperCase(),
            markPrice: Number(r.markPrice || 0),
            indexPrice: Number(r.indexPrice || 0),
            lastFundingRate: rate,
            fundingRatePct: Number((rate * 100).toFixed(4)),
            nextFundingTime: Number(r.nextFundingTime || 0),
          };
        });
      if (allRates.length >= 20) {
        this.fundingCache.set(env, { data: allRates, cachedAtMs: now });
      }
    }
    const set = new Set(symbols.map((s) => s.toUpperCase()));
    return set.size === 0 ? allRates : allRates.filter((r) => set.has(r.symbol));
  }

  private exchangeInfoCache = new Map<BinanceEnvironment, { map: Map<string, SymbolFilters>; cachedAtMs: number }>();

  async getAllFuturesSymbolFiltersMap(
    env: BinanceEnvironment = "MAINNET",
    forceRefresh = false,
    budget: RequestBudgetOptions = {}
  ): Promise<Map<string, SymbolFilters>> {
    const now = Date.now();
    const cached = !forceRefresh ? this.exchangeInfoCache.get(env) : undefined;
    if (cached && now - cached.cachedAtMs < 300_000) {
      return cached.map;
    }
    const info = (await this.requestAcrossHosts(
      this.getFuturesHosts(env),
      `/fapi/v1/exchangeInfo`,
      {},
      { timeoutMs: 6_000, maxRetries: 0, maxHosts: 2, ...budget },
      env
    )) as {
      symbols?: Array<{
        symbol: string;
        status?: string;
        baseAsset?: string;
        quoteAsset?: string;
        contractType?: string;
        marketTakeBound?: string;
        filters: Array<Record<string, string>>;
      }>;
    };
    const result = new Map<string, SymbolFilters>();
    for (const sym of info.symbols || []) {
      if (sym.status && sym.status !== "TRADING") continue;
      const cleanSym = sym.symbol.toUpperCase();
      const lot = sym.filters.find((f) => f.filterType === "LOT_SIZE");
      const price = sym.filters.find((f) => f.filterType === "PRICE_FILTER");
      const notional =
        sym.filters.find((f) => f.filterType === "MIN_NOTIONAL") ||
        sym.filters.find((f) => f.filterType === "NOTIONAL");
      const percentPrice = sym.filters.find((f) => f.filterType === "PERCENT_PRICE");
      result.set(cleanSym, {
        symbol: cleanSym,
        status: sym.status || "TRADING",
        contractType: String(sym.contractType || "PERPETUAL").toUpperCase(),
        baseAsset: sym.baseAsset || cleanSym.replace("USDT", ""),
        quoteAsset: sym.quoteAsset || "USDT",
        stepSize: Number(lot?.stepSize || "0.001"),
        minQty: Number(lot?.minQty || "0.001"),
        maxQty: Number(lot?.maxQty || "1000000"),
        tickSize: Number(price?.tickSize || "0.01"),
        minPrice: Number(price?.minPrice || "0.0001"),
        maxPrice: Number(price?.maxPrice || "100000000"),
        minNotional: Number(notional?.notional || notional?.minNotional || "5"),
        multiplierUp: Number(percentPrice?.multiplierUp || 0),
        multiplierDown: Number(percentPrice?.multiplierDown || 0),
        marketTakeBound: Number(sym.marketTakeBound || 0),
      });
    }
    if (result.size >= 10) {
      this.exchangeInfoCache.set(env, { map: result, cachedAtMs: now });
    }
    return result;
  }

  async getFuturesSymbolFilters(symbol: string, env: BinanceEnvironment = "MAINNET"): Promise<SymbolFilters> {
    const cleanSym = symbol.toUpperCase();
    let map = await this.getAllFuturesSymbolFiltersMap(env);
    let sym = map.get(cleanSym);
    if (!sym) {
      map = await this.getAllFuturesSymbolFiltersMap(env, true);
      sym = map.get(cleanSym);
    }
    if (!sym) {
      throw new BinanceApiError({
        message: `USD-M Futures contract ${cleanSym} is not active for trading.`,
        component: "BINANCE_ORDER_ENGINE",
        httpStatus: 400,
      });
    }
    return sym;
  }

  async getFuturesAccount(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    budget: RequestBudgetOptions = {}
  ): Promise<BinanceFuturesAccountSummary> {
    const hosts = this.getFuturesHosts(env);
    let raw: {
      canTrade?: boolean;
      multiAssetsMargin?: boolean;
      totalWalletBalance?: string;
      totalMarginBalance?: string;
      availableBalance?: string;
      totalUnrealizedProfit?: string;
      assets?: Array<{
        asset: string;
        walletBalance?: string;
        unrealizedProfit?: string;
        marginBalance?: string;
        availableBalance?: string;
      }>;
      positions?: Array<{
        symbol: string;
        positionSide?: string;
        positionAmt: string;
        entryPrice: string;
        markPrice?: string;
        liquidationPrice?: string;
        unrealizedProfit: string;
        leverage: string;
        isolated?: boolean;
        isolatedMargin?: string;
        initialMargin?: string;
        notional?: string;
      }>;
    };
    try {
      raw = (await this.signedRequestAcrossHosts(
        hosts,
        "/fapi/v2/account",
        "GET",
        apiKey,
        apiSecret,
        env,
        {},
        { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2, ...budget }
      )) as typeof raw;
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      if (msg.includes("-2015")) {
        throw new BinanceApiError({
          message:
            "Binance USD-M Futures rejected API key (-2015). Ensure 'Enable Futures' is checked on your Binance API key and IP access matches.",
          component: "BINANCE_AUTH",
          httpStatus: 403,
          binanceCode: -2015,
          recommendedAction: "Enable Futures permissions on this Binance API key or check Testnet vs Mainnet selection.",
        });
      }
      throw err;
    }

    let assetList: BinanceFuturesAssetDto[] = (raw.assets || []).map((a) => ({
      asset: String(a.asset),
      walletBalance: Number(a.walletBalance || 0),
      unrealizedProfit: Number(a.unrealizedProfit || 0),
      marginBalance: Number(a.marginBalance || a.walletBalance || 0),
      availableBalance: Number(a.availableBalance || 0),
    }));

    if (assetList.length === 0) {
      try {
        const balRaw = (await this.signedRequestAcrossHosts(
          hosts,
          "/fapi/v2/balance",
          "GET",
          apiKey,
          apiSecret,
          env
        )) as Array<{
          asset: string;
          balance?: string;
          availableBalance?: string;
          crossUnPnl?: string;
        }>;
        assetList = balRaw.map((b) => {
          const wb = Number(b.balance || 0);
          const upnl = Number(b.crossUnPnl || 0);
          return {
            asset: String(b.asset),
            walletBalance: wb,
            unrealizedProfit: upnl,
            marginBalance: wb + upnl,
            availableBalance: Number(b.availableBalance || wb),
          };
        });
      } catch {
        // Non-fatal fallback
      }
    }

    const totalWalletBalance = Number(raw.totalWalletBalance || 0);
    const totalUnrealizedProfit = Number(raw.totalUnrealizedProfit || 0);
    const totalMarginBalance = Number(raw.totalMarginBalance || totalWalletBalance + totalUnrealizedProfit);
    const availableBalance = Number(raw.availableBalance || 0);

    if (assetList.length === 0 && (totalWalletBalance > 0 || availableBalance > 0)) {
      assetList = [
        {
          asset: "USDT",
          walletBalance: totalWalletBalance,
          unrealizedProfit: totalUnrealizedProfit,
          marginBalance: totalMarginBalance,
          availableBalance,
        },
      ];
    }

    const activeAssets = assetList.filter(
      (a) =>
        a.walletBalance > 0 ||
        a.marginBalance > 0 ||
        a.availableBalance > 0 ||
        Math.abs(a.unrealizedProfit) > 0 ||
        a.asset === "USDT" ||
        a.asset === "BFUSD"
    );

    const positions: BinanceFuturesPositionDto[] = (raw.positions || [])
      .filter((p) => Math.abs(Number(p.positionAmt || 0)) > 0)
      .map((p) => {
        const amt = Number(p.positionAmt || 0);
        const entry = Number(p.entryPrice || 0);
        // /fapi/v2/account positions carry no markPrice; notional is signed
        // amt * mark, so derive the real mark instead of echoing entry.
        const rawNotional = Number(p.notional || 0);
        const mark =
          Number(p.markPrice || 0) > 0
            ? Number(p.markPrice)
            : amt !== 0 && rawNotional !== 0
            ? Math.abs(rawNotional / amt)
            : entry;
        const lev = Math.max(1, Number(p.leverage || 1));
        const upnl = Number(p.unrealizedProfit || 0);
        const notional = Math.abs(rawNotional !== 0 ? rawNotional : amt * mark);
        const usedMargin =
          Number(p.isolatedMargin || 0) > 0
            ? Number(p.isolatedMargin || 0)
            : Number(p.initialMargin || 0) > 0
            ? Number(p.initialMargin || 0)
            : notional / lev;
        const roePct = usedMargin > 0 ? Number(((upnl / usedMargin) * 100).toFixed(2)) : 0;
        const liq = Number(p.liquidationPrice || 0);
        return {
          symbol: p.symbol,
          positionSide:
            p.positionSide && p.positionSide !== "BOTH"
              ? p.positionSide
              : amt >= 0
              ? "LONG"
              : "SHORT",
          positionAmt: amt,
          entryPrice: entry,
          markPrice: mark,
          liquidationPrice: liq,
          unrealizedProfit: upnl,
          roePct,
          leverage: lev,
          marginType: p.isolated ? "ISOLATED" : "CROSSED",
          isolatedMargin: usedMargin,
          notional,
          environment: env,
        };
      });

    return {
      environment: env,
      canTrade: raw.canTrade !== false,
      multiAssetsMargin: Boolean(raw.multiAssetsMargin),
      totalWalletBalance,
      totalMarginBalance,
      availableBalance,
      totalUnrealizedProfit,
      assets: activeAssets,
      positions,
    };
  }

  async verifyFuturesAccountAndPermissions(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    budget: RequestBudgetOptions = {}
  ): Promise<{
    canTrade: boolean;
    balances: BinanceBalance[];
    futuresAccount: BinanceFuturesAccountSummary;
    restrictions: ApiRestrictionCheck;
  }> {
    const futuresAccount = await this.getFuturesAccount(apiKey, apiSecret, env, budget);

    let withdrawalsDisabled = true;
    let sapiFuturesEnabled: boolean | undefined;
    let sapiSpotEnabled: boolean | undefined;

    if (env === "MAINNET") {
      try {
        const restrictions = (await this.signedRequestAcrossHosts(
          this.getSapiHosts(env),
          "/sapi/v1/account/apiRestrictions",
          "GET",
          apiKey,
          apiSecret,
          env,
          {},
          { timeoutMs: 3_500, maxRetries: 0, maxHosts: 1, ...budget }
        )) as {
          enableWithdrawals?: boolean;
          enableFutures?: boolean;
          enableSpot?: boolean;
        };
        if (restrictions.enableWithdrawals === true) {
          withdrawalsDisabled = false;
        }
        if (typeof restrictions.enableFutures === "boolean") {
          sapiFuturesEnabled = restrictions.enableFutures;
        }
        if (typeof restrictions.enableSpot === "boolean") {
          sapiSpotEnabled = restrictions.enableSpot;
        }
      } catch {
        // SAPI is frequently geo-blocked (403/451) from Cloudflare PoPs, so
        // an unreachable restrictions endpoint cannot hard-block connect;
        // a verified enableWithdrawals=true above still blocks. The app
        // instructs users to disable withdrawals on the key itself.
      }
    }

    const canTrade = futuresAccount.canTrade;
    const futuresEnabled = sapiFuturesEnabled !== undefined ? sapiFuturesEnabled && canTrade : canTrade;

    let futuresRestrictionReason: string | undefined;
    if (!futuresEnabled) {
      futuresRestrictionReason = !canTrade
        ? "Binance USD-M Futures account reports canTrade=false (complete Futures quiz / KYC on Binance)."
        : "Binance API key does not have Futures trading enabled. Edit API restrictions in Binance and check 'Enable Futures'.";
    }

    const balances: BinanceBalance[] = futuresAccount.assets.map((a) => ({
      asset: a.asset,
      free: a.availableBalance,
      locked: Math.max(0, Number((a.marginBalance - a.availableBalance).toFixed(8))),
      walletBalance: a.walletBalance,
      marginBalance: a.marginBalance,
      unrealizedProfit: a.unrealizedProfit,
    }));

    const spotEnabled = sapiSpotEnabled !== undefined ? sapiSpotEnabled : canTrade;
    const permissions: string[] = [];
    if (spotEnabled) permissions.push("SPOT");
    if (futuresEnabled) permissions.push("FUTURES_USD_M");

    return {
      canTrade,
      balances,
      futuresAccount,
      restrictions: {
        spotEnabled,
        futuresEnabled,
        withdrawalsDisabled,
        permissions,
        futuresRestrictionReason,
      },
    };
  }

  async setFuturesLeverageAndMargin(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    leverage: number,
    marginType: "ISOLATED" | "CROSSED" = "ISOLATED"
  ): Promise<{ symbol: string; leverage: number; marginType: string }> {
    const hosts = this.getFuturesHosts(env);
    const cleanSym = symbol.toUpperCase();
    const symbolMaxLev = await this.getSymbolMaxLeverage(apiKey, apiSecret, env, cleanSym);
    // Only ever clamp DOWN to exchange tier limit; never exceed user's requested leverage.
    const cleanLev = Math.min(symbolMaxLev, Math.min(20, Math.max(1, Math.round(leverage))));
    let effectiveMarginType: string = marginType;

    try {
      await this.signedRequestAcrossHosts(
        hosts,
        "/fapi/v1/marginType",
        "POST",
        apiKey,
        apiSecret,
        env,
        { symbol: cleanSym, marginType }
      );
    } catch (err) {
      const msg = err instanceof Error ? err.message : "";
      if (msg.includes("-4168")) {
        // Multi-Assets Mode active: marginType is locked to CROSSED on Binance
        effectiveMarginType = "CROSSED";
      } else if (msg.includes("-4046") || msg.includes("-4048") || msg.includes("-4067")) {
        // -4046: Already set; -4048/-4067: Open position/order prevents switching margin type
      } else {
        throw err;
      }
    }

    let appliedLev = cleanLev;
    try {
      const res = (await this.signedRequestAcrossHosts(
        hosts,
        "/fapi/v1/leverage",
        "POST",
        apiKey,
        apiSecret,
        env,
        { symbol: cleanSym, leverage: cleanLev }
      )) as { symbol?: string; leverage?: number };
      appliedLev = Number(res.leverage ?? cleanLev);
    } catch (err) {
      const msg = err instanceof Error ? err.message : "";
      if (msg.includes("-4028") && cleanLev > 1) {
        const lowerLev = Math.max(1, Math.min(5, cleanLev - 1));
        const res = (await this.signedRequestAcrossHosts(
          hosts,
          "/fapi/v1/leverage",
          "POST",
          apiKey,
          apiSecret,
          env,
          { symbol: cleanSym, leverage: lowerLev }
        )) as { symbol?: string; leverage?: number };
        appliedLev = Number(res.leverage ?? lowerLev);
      } else if (cleanLev === 1) {
        throw new BinanceApiError({
          message: `BINANCE LEVERAGE SYNC FAILED: Could not set ${cleanSym} to 1x (No Leverage Mode): ${msg}`,
          component: "BINANCE_LEVERAGE_SYNC",
          httpStatus: 409,
          binanceCode: msg.includes("-4028") ? -4028 : null,
        });
      } else {
        throw err;
      }
    }

    if (cleanLev === 1 && appliedLev !== 1) {
      throw new BinanceApiError({
        message: `BINANCE LEVERAGE SYNC FAILED: Requested 1x (No Leverage Mode) for ${cleanSym}, but Binance returned ${appliedLev}x.`,
        component: "BINANCE_LEVERAGE_SYNC",
        httpStatus: 409,
      });
    }

    return {
      symbol: cleanSym,
      leverage: appliedLev,
      marginType: effectiveMarginType,
    };
  }

  async getFuturesOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    orderId: string
  ): Promise<{
    symbol: string;
    orderId: string;
    status: string;
    type: string;
    side: string;
    positionSide?: string;
    price: number;
    avgPrice: number;
    origQty: number;
    executedQty: number;
    cumQuote: number;
  }> {
    const raw = (await this.signedRequestAcrossHosts(
      this.getFuturesHosts(env),
      "/fapi/v1/order",
      "GET",
      apiKey,
      apiSecret,
      env,
      { symbol: symbol.toUpperCase(), orderId }
    )) as Record<string, string | number>;
    return {
      symbol: String(raw.symbol || symbol),
      orderId: String(raw.orderId || orderId),
      status: String(raw.status || "NEW"),
      type: String(raw.type || ""),
      side: String(raw.side || ""),
      positionSide: raw.positionSide ? String(raw.positionSide) : undefined,
      price: Number(raw.price || 0),
      avgPrice: Number(raw.avgPrice || 0),
      origQty: Number(raw.origQty || 0),
      executedQty: Number(raw.executedQty || 0),
      cumQuote: Number(raw.cumQuote || 0),
    };
  }

  async getFuturesOrderByClientId(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    origClientOrderId: string
  ): Promise<{
    symbol: string;
    orderId: string;
    clientOrderId: string;
    status: string;
    type: string;
    side: string;
    positionSide?: string;
    price: number;
    avgPrice: number;
    origQty: number;
    executedQty: number;
    cumQuote: number;
  }> {
    const raw = (await this.signedRequestAcrossHosts(
      this.getFuturesHosts(env),
      "/fapi/v1/order",
      "GET",
      apiKey,
      apiSecret,
      env,
      { symbol: symbol.toUpperCase(), origClientOrderId }
    )) as Record<string, string | number>;
    return {
      symbol: String(raw.symbol || symbol),
      orderId: String(raw.orderId || ""),
      clientOrderId: String(raw.clientOrderId || origClientOrderId),
      status: String(raw.status || "NEW"),
      type: String(raw.type || ""),
      side: String(raw.side || ""),
      positionSide: raw.positionSide ? String(raw.positionSide) : undefined,
      price: Number(raw.price || 0),
      avgPrice: Number(raw.avgPrice || 0),
      origQty: Number(raw.origQty || 0),
      executedQty: Number(raw.executedQty || 0),
      cumQuote: Number(raw.cumQuote || 0),
    };
  }

  async getFuturesPositionRisk(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol?: string
  ): Promise<BinanceFuturesPositionDto[]> {
    const params: Record<string, string | number> = symbol ? { symbol: symbol.toUpperCase() } : {};
    const raw = (await this.signedRequestAcrossHosts(
      this.getFuturesHosts(env),
      "/fapi/v2/positionRisk",
      "GET",
      apiKey,
      apiSecret,
      env,
      params
    )) as Array<{
      symbol: string;
      positionSide?: string;
      positionAmt: string;
      entryPrice: string;
      markPrice?: string;
      liquidationPrice?: string;
      unRealizedProfit?: string;
      leverage?: string;
      marginType?: string;
      isolatedMargin?: string;
      notional?: string;
    }>;
    return raw
      .filter((p) => Math.abs(Number(p.positionAmt || 0)) > 0)
      .map((p) => {
        const amt = Number(p.positionAmt || 0);
        const entry = Number(p.entryPrice || 0);
        const mark = Number(p.markPrice || entry);
        const lev = Math.max(1, Number(p.leverage || 1));
        const upnl = Number(p.unRealizedProfit || 0);
        const notional = Math.abs(Number(p.notional || amt * mark));
        const margin =
          Number(p.isolatedMargin || 0) > 0 ? Number(p.isolatedMargin || 0) : notional / lev;
        const roePct = margin > 0 ? Number(((upnl / margin) * 100).toFixed(2)) : 0;
        return {
          symbol: p.symbol,
          positionSide:
            p.positionSide && p.positionSide !== "BOTH"
              ? p.positionSide
              : amt >= 0
              ? "LONG"
              : "SHORT",
          positionAmt: amt,
          entryPrice: entry,
          markPrice: mark,
          liquidationPrice: Number(p.liquidationPrice || 0),
          unrealizedProfit: upnl,
          roePct,
          leverage: lev,
          marginType: String(p.marginType || "isolated").toUpperCase() === "CROSS" ? "CROSSED" : "ISOLATED",
          isolatedMargin: margin,
          notional,
          environment: env,
        };
      });
  }

  async getFuturesOpenOrders(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol?: string
  ): Promise<BinanceOpenOrderDto[]> {
    const hosts = this.getFuturesHosts(env);
    const params: Record<string, string | number> = symbol ? { symbol: symbol.toUpperCase() } : {};
    const [rawStandard, rawAlgo] = await Promise.all([
      this.signedRequestAcrossHosts(
        hosts,
        "/fapi/v1/openOrders",
        "GET",
        apiKey,
        apiSecret,
        env,
        params
      ) as Promise<Array<Record<string, string | number>>>,
      (this.signedRequestAcrossHosts(
        hosts,
        "/fapi/v1/openAlgoOrders",
        "GET",
        apiKey,
        apiSecret,
        env,
        params
      ) as Promise<Array<Record<string, string | number>>>).catch(() => []),
    ]);

    const merged: BinanceOpenOrderDto[] = [];
    const seenIds = new Set<string>();

    for (const o of Array.isArray(rawStandard) ? rawStandard : []) {
      const id = String(o.orderId || "");
      if (id) seenIds.add(id);
      merged.push({
        symbol: String(o.symbol || ""),
        orderId: id,
        side: String(o.side || ""),
        positionSide: o.positionSide ? String(o.positionSide) : undefined,
        type: String(o.type || ""),
        status: String(o.status || ""),
        price: Number(o.price || 0),
        stopPrice: Number(o.stopPrice || 0),
        origQty: Number(o.origQty || 0),
        executedQty: Number(o.executedQty || 0),
        time: Number(o.time || 0),
        clientOrderId: String(o.clientOrderId || ""),
        reduceOnly: String(o.reduceOnly || "").toLowerCase() === "true",
      });
    }

    for (const o of Array.isArray(rawAlgo) ? rawAlgo : []) {
      const id = String(o.algoId ?? o.orderId ?? "");
      if (id) {
        this.knownAlgoOrderIds.add(id);
        if (seenIds.has(id)) continue;
        seenIds.add(id);
      }
      merged.push({
        symbol: String(o.symbol || ""),
        orderId: id,
        side: String(o.side || ""),
        positionSide: o.positionSide ? String(o.positionSide) : undefined,
        type: String(o.orderType || o.type || o.algoType || ""),
        status: String(o.algoStatus || o.status || "NEW"),
        price: Number(o.price || 0),
        stopPrice: Number(o.triggerPrice ?? o.stopPrice ?? 0),
        origQty: Number(o.quantity ?? o.origQty ?? 0),
        executedQty: Number(o.executedQty || 0),
        time: Number(o.createTime ?? o.updateTime ?? o.time ?? 0),
        clientOrderId: String(o.clientAlgoId || o.clientOrderId || ""),
        reduceOnly: String(o.reduceOnly || "").toLowerCase() === "true",
      });
    }

    return merged;
  }

  async getFuturesTrades(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    limit = 40
  ): Promise<BinanceAccountTradeDto[]> {
    const hosts = this.getFuturesHosts(env);
    const raw = (await this.signedRequestAcrossHosts(
      hosts,
      "/fapi/v1/userTrades",
      "GET",
      apiKey,
      apiSecret,
      env,
      { symbol: symbol.toUpperCase(), limit }
    )) as Array<Record<string, string | number | boolean>>;
    return raw.map((t) => ({
      id: String(t.id),
      orderId: String(t.orderId),
      symbol: String(t.symbol),
      price: Number(t.price),
      qty: Number(t.qty),
      quoteQty: Number(t.quoteQty),
      commission: Number(t.commission),
      commissionAsset: String(t.commissionAsset || "USDT"),
      realizedPnl: t.realizedPnl !== undefined ? Number(t.realizedPnl) : undefined,
      isBuyer: Boolean(t.buyer),
      time: Number(t.time),
    }));
  }

  private sanitizeBracketStopPrice(
    rawStopPrice: number,
    markPrice: number,
    tickSize: number,
    type: "STOP_MARKET" | "TAKE_PROFIT_MARKET",
    positionSide: "LONG" | "SHORT"
  ): number {
    if (!(markPrice > 0) || !(rawStopPrice > 0)) return rawStopPrice;
    const minBuffer = Math.max(tickSize * 4, markPrice * 0.002);
    const shouldBeBelowMark =
      (positionSide === "LONG" && type === "STOP_MARKET") ||
      (positionSide === "SHORT" && type === "TAKE_PROFIT_MARKET");
    if (shouldBeBelowMark) {
      const maxAllowed = markPrice - minBuffer;
      return rawStopPrice >= maxAllowed ? Math.max(tickSize, this.roundStep(maxAllowed, tickSize)) : rawStopPrice;
    } else {
      const minAllowed = markPrice + minBuffer;
      return rawStopPrice <= minAllowed ? this.ceilStep(minAllowed, tickSize) : rawStopPrice;
    }
  }

  private async placeBracketCloseOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    side: "BUY" | "SELL",
    type: "STOP_MARKET" | "TAKE_PROFIT_MARKET",
    stopPrice: number,
    tickSize: number,
    dualSidePosition: boolean,
    positionSide: "LONG" | "SHORT",
    bracketClientOrderId?: string
  ): Promise<string> {
    const hosts = this.getFuturesHosts(env);
    const clientOrderId = resolveClientOrderId(bracketClientOrderId, undefined, "NMBR");
    let currentStopPrice = stopPrice;
    let useAlgoEndpoint = this.algoOrderEndpointPreferred.get(env) === true;

    let lastErr: Error | null = null;
    for (let attempt = 0; attempt < 3; attempt++) {
      const formattedTrigger = this.formatStep(currentStopPrice, tickSize);
      const endpointPath = useAlgoEndpoint ? "/fapi/v1/algoOrder" : "/fapi/v1/order";
      const params: Record<string, string | number> = useAlgoEndpoint
        ? {
            algoType: "CONDITIONAL",
            symbol: symbol.toUpperCase(),
            side,
            type,
            triggerPrice: formattedTrigger,
            closePosition: "true",
            workingType: "MARK_PRICE",
            priceProtect: "TRUE",
          }
        : {
            symbol: symbol.toUpperCase(),
            side,
            type,
            stopPrice: formattedTrigger,
            closePosition: "true",
            workingType: "MARK_PRICE",
            priceProtect: "TRUE",
          };
      if (dualSidePosition) {
        params.positionSide = positionSide;
      }
      // Same id across every retry/host/endpoint switch of this bracket.
      if (useAlgoEndpoint) params.clientAlgoId = clientOrderId;
      else params.newClientOrderId = clientOrderId;
      try {
        const res = (await this.signedRequestAcrossHosts(
          hosts,
          endpointPath,
          "POST",
          apiKey,
          apiSecret,
          env,
          params
        )) as { orderId?: number | string; algoId?: number | string };
        const id = String(useAlgoEndpoint ? res.algoId ?? res.orderId ?? "" : res.orderId ?? res.algoId ?? "");
        if (!id) throw new Error(`${type} returned no orderId.`);
        if (useAlgoEndpoint || res.algoId !== undefined) {
          this.algoOrderEndpointPreferred.set(env, true);
          this.knownAlgoOrderIds.add(id);
        }
        return id;
      } catch (err) {
        lastErr = err instanceof Error ? err : new Error(String(err));
        const msg = lastErr.message;
        if (!useAlgoEndpoint && BinanceFuturesClient.isAlgoOrderEndpointRequired(err)) {
          useAlgoEndpoint = true;
          this.algoOrderEndpointPreferred.set(env, true);
          continue;
        }
        if (attempt < 2 && msg.includes("-2021")) {
          const liveMark = await this.getFuturesMarkPrice(symbol, env).catch(() => 0);
          if (liveMark > 0) {
            currentStopPrice = this.sanitizeBracketStopPrice(currentStopPrice, liveMark, tickSize, type, positionSide);
            continue;
          }
        }
        if (attempt === 0 && !msg.includes("-4061") && !msg.includes("-1111") && !msg.includes("-4120")) {
          await new Promise((r) => setTimeout(r, 250));
          continue;
        }
        throw lastErr;
      }
    }
    throw lastErr || new Error(`${type} bracket rejected.`);
  }


  private async percentPriceCloseFallback(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    opts: {
      symbol: string; side: "BUY" | "SELL"; quantity: number; leverage?: number;
      noLeverageMode?: boolean; marginType?: "ISOLATED" | "CROSSED";
      positionSide?: "LONG" | "SHORT"; verifyFlatAfterClose?: boolean;
    },
    cleanSym: string,
    roundedQty: number,
    resolvedPositionSide: "LONG" | "SHORT",
    parentClientOrderId: string,
    original: unknown
  ): Promise<BinanceOrderResult> {
    const ppClientId = deriveChildClientOrderId(parentClientOrderId, "PP");
    const existing = (await this.getFuturesOpenOrders(apiKey, apiSecret, env, cleanSym).catch(() => []))
      .find((o) =>
        o.clientOrderId === ppClientId ||
        (o.type === "LIMIT" && o.side === opts.side &&
          (o.reduceOnly || o.positionSide === resolvedPositionSide) &&
          isPercentPriceCloseClientOrderId(o.clientOrderId))
      );
    if (existing) {
      throw new ClosePendingError(cleanSym, existing.orderId, existing.price, existing.executedQty,
        `CLOSE_PENDING_PERCENT_PRICE (-4131): ${cleanSym} exit LIMIT ${existing.orderId} ` +
        `is already resting at ${existing.price}; position is not closed yet.`);
    }
    const freshMap = await this.getAllFuturesSymbolFiltersMap(env, true);
    const fresh = freshMap.get(cleanSym);
    const freshMark = await this.getFuturesMarkPrice(cleanSym, env).catch(() => 0);
    const limitPrice = fresh
      ? percentPriceLimitClosePrice(opts.side, freshMark, fresh.multiplierUp, fresh.multiplierDown, fresh.tickSize)
      : null;
    if (!fresh || limitPrice === null) {
      throw new BinanceApiError({
        message: `CLOSE_FAILED_PERCENT_PRICE (-4131): ${cleanSym} market close rejected and ` +
          `PERCENT_PRICE filters/mark unavailable (mark=${freshMark} up=${fresh?.multiplierUp} ` +
          `down=${fresh?.multiplierDown} marketTakeBound=${fresh?.marketTakeBound}). ` +
          `Position may still be open. Original: ${original instanceof Error ? original.message : String(original)}`,
        component: "BINANCE_ORDER_ENGINE", httpStatus: 400, binanceCode: -4131,
      });
    }
    let placed: BinanceOrderResult;
    try {
      placed = await this.placeFuturesOrder(apiKey, apiSecret, env, {
        symbol: cleanSym, side: opts.side, type: "LIMIT", quantity: roundedQty,
        price: limitPrice, leverage: opts.leverage, noLeverageMode: opts.noLeverageMode,
        marginType: opts.marginType, reduceOnly: true, positionSide: resolvedPositionSide,
        skipBalanceCheck: true, newClientOrderId: ppClientId,
        verifyFlatAfterClose: opts.verifyFlatAfterClose,
      });
    } catch (err) {
      if (BinanceFuturesClient.isDuplicateClientOrderIdError(err)) {
        const dup = (await this.getFuturesOpenOrders(apiKey, apiSecret, env, cleanSym).catch(() => []))
          .find((o) => o.clientOrderId === ppClientId);
        if (dup) {
          throw new ClosePendingError(cleanSym, dup.orderId, dup.price, dup.executedQty,
            `CLOSE_PENDING_PERCENT_PRICE (-4131): ${cleanSym} exit LIMIT ${dup.orderId} ` +
            `is resting at ${dup.price}; position is not closed yet.`);
        }
      }
      throw err;
    }
    if (placed.status === "FILLED" && placed.executedQty > 0) return placed;
    throw new ClosePendingError(cleanSym, placed.orderId, limitPrice, placed.executedQty,
      `CLOSE_PENDING_PERCENT_PRICE (-4131): ${cleanSym} market close was rejected because the ` +
      `available book price is too far from mark ${freshMark}; a reduce-only LIMIT exit ` +
      `${placed.orderId} is resting at ${limitPrice} (executed ${placed.executedQty}/${roundedQty}). ` +
      `Position is not closed yet.`);
  }

  async placeFuturesOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    opts: {
      symbol: string;
      side: "BUY" | "SELL";
      type: "MARKET" | "LIMIT" | "STOP_LOSS_LIMIT" | "STOP" | "STOP_MARKET" | "TAKE_PROFIT_MARKET";
      quantity: number;
      price?: number;
      stopPrice?: number;
      stopLoss?: number;
      takeProfit?: number;
      leverage?: number;
      noLeverageMode?: boolean;
      marginType?: "ISOLATED" | "CROSSED";
      reduceOnly?: boolean;
      positionSide?: "LONG" | "SHORT";
      skipBalanceCheck?: boolean;
      newClientOrderId?: string;
      /** Seed for a deterministic client order id for this order intent. */
      clientOrderSeed?: string;
      /** Autonomous entries: refuse to enter without a valid stop-loss. */
      requireStopLoss?: boolean;
      verifyFlatAfterClose?: boolean;
    }
  ): Promise<BinanceOrderResult> {
    const cleanSym = opts.symbol.toUpperCase();
    // One id per order intent, reused across hosts/retries/endpoints (C2).
    const entryClientOrderId = resolveClientOrderId(opts.newClientOrderId, opts.clientOrderSeed, "NMFO");
    if (opts.requireStopLoss && !opts.reduceOnly && !(opts.stopLoss !== undefined && Number.isFinite(opts.stopLoss) && opts.stopLoss > 0)) {
      throw new BinanceApiError({
        message: `Autonomous Futures entry for ${cleanSym} refused: a valid stop-loss is required before entry.`,
        component: "BINANCE_BRACKET_SL",
        httpStatus: 400,
      });
    }
    const hosts = this.getFuturesHosts(env);
    const dualSidePosition = await this.getPositionMode(apiKey, apiSecret, env);

    const resolvedPositionSide: "LONG" | "SHORT" =
      opts.positionSide ||
      (opts.reduceOnly
        ? opts.side === "SELL"
          ? "LONG"
          : "SHORT"
        : opts.side === "BUY"
        ? "LONG"
        : "SHORT");

    let effectiveLev = opts.noLeverageMode
      ? 1
      : Math.min(20, Math.max(1, Math.round(opts.leverage ?? 5)));
    let effectiveMarginType: string = opts.marginType || "ISOLATED";
    if (!opts.reduceOnly) {
      const levRes = await this.setFuturesLeverageAndMargin(
        apiKey,
        apiSecret,
        env,
        cleanSym,
        effectiveLev,
        opts.marginType || "ISOLATED"
      );
      effectiveLev = levRes.leverage;
      effectiveMarginType = levRes.marginType;
    }

    const filters = await this.getFuturesSymbolFilters(cleanSym, env);
    const mappedType = opts.type === "STOP_LOSS_LIMIT" ? "STOP" : opts.type;
    const refPrice =
      opts.price && opts.price > 0
        ? opts.price
        : await this.getFuturesMarkPrice(cleanSym, env).catch(() => 0);

    let roundedQty = this.roundStep(opts.quantity, filters.stepSize);
    if (!opts.reduceOnly && refPrice > 0 && (roundedQty < filters.minQty || roundedQty * refPrice < filters.minNotional)) {
      const ceilMinQty = this.ceilStep(
        Math.max(filters.minQty, (filters.minNotional * 1.005) / refPrice),
        filters.stepSize
      );
      if (ceilMinQty * refPrice <= Math.max(filters.minNotional * 1.2, opts.quantity * refPrice * 1.2)) {
        roundedQty = ceilMinQty;
      }
    }
    if (roundedQty < filters.minQty) {
      throw new BinanceApiError({
        message: `INSUFFICIENT BALANCE — TRADE SKIPPED (Quantity ${roundedQty} below Binance Futures minQty ${filters.minQty} for ${cleanSym}).`,
        component: "BINANCE_ORDER_ENGINE",
        httpStatus: 400,
      });
    }
    if (roundedQty > filters.maxQty) {
      throw new BinanceApiError({
        message: `Quantity ${roundedQty} exceeds Binance Futures maxQty ${filters.maxQty} for ${cleanSym}.`,
        component: "BINANCE_ORDER_ENGINE",
        httpStatus: 400,
      });
    }

    let gateAccount: BinanceFuturesAccountSummary | null = null;
    if (!opts.reduceOnly && refPrice > 0) {
      const notional = roundedQty * refPrice;
      if (notional < filters.minNotional) {
        throw new BinanceApiError({
          message: `INSUFFICIENT BALANCE — TRADE SKIPPED (Order notional $${notional.toFixed(2)} below Binance MIN_NOTIONAL $${filters.minNotional} for ${cleanSym}).`,
          component: "BINANCE_ORDER_ENGINE",
          httpStatus: 400,
          binanceCode: -4164,
        });
      }
      if (!opts.skipBalanceCheck) {
        const acct = await this.getFuturesAccount(apiKey, apiSecret, env);
        gateAccount = acct;
        const requiredMargin = notional / effectiveLev;
        if (acct.availableBalance + 1e-6 < requiredMargin) {
          throw new BinanceApiError({
            message: `INSUFFICIENT BALANCE — TRADE SKIPPED (Available margin $${acct.availableBalance.toFixed(2)} USDT < required $${requiredMargin.toFixed(2)} USDT @ ${effectiveLev}x).`,
            component: "BINANCE_FUTURES_ACCOUNT",
            httpStatus: 400,
            binanceCode: -2019,
          });
        }
      }
    }

    // Global exposure gate (C4): every Futures entry from any engine passes
    // here. Current exposure comes from live account positions (cross-engine
    // truth) plus in-flight reservations from parallel submissions.
    let reservedNotionalUsdt = 0;
    if (!opts.reduceOnly) {
      const gateRefPrice =
        refPrice > 0
          ? refPrice
          : Math.max(opts.price || 0, opts.stopLoss || 0, opts.takeProfit || 0) * 1.1;
      const proposedNotional = gateRefPrice > 0 ? roundedQty * gateRefPrice : Number.NaN;
      if (!gateAccount) {
        gateAccount = await this.getFuturesAccount(apiKey, apiSecret, env).catch((err) => {
          throw new BinanceApiError({
            message: `Global exposure gate: could not read live Futures positions, entry refused (fail-closed). (${err instanceof Error ? err.message : "error"})`,
            component: "BINANCE_FUTURES_ACCOUNT",
            httpStatus: 502,
          });
        });
      }
      const livePositions = gateAccount.positions.filter((pos) => Math.abs(pos.positionAmt) > 0);
      const currentNotional = livePositions.reduce((sum, pos) => sum + Math.abs(pos.notional || 0), 0);
      const gate = evaluateGlobalExposure({
        proposedNotionalUsdt: proposedNotional,
        currentNotionalUsdt: currentNotional,
        reservedNotionalUsdt: globalInFlightExposure.totalReservedUsdt(entryClientOrderId),
        openPositionsCount: livePositions.length,
        isNewPosition: !livePositions.some((pos) => pos.symbol.toUpperCase() === cleanSym),
        limits: this.exposureLimits,
      });
      if (!gate.approved) {
        throw new BinanceApiError({
          message: gate.reason,
          component: "GLOBAL_EXPOSURE_GATE",
          httpStatus: 403,
        });
      }
      reservedNotionalUsdt = proposedNotional;
      globalInFlightExposure.reserve(entryClientOrderId, reservedNotionalUsdt);
    }

    // Validate SL/TP orientation against live markPrice before submitting entry
    const isLongPosition = resolvedPositionSide === "LONG";
    if (!opts.reduceOnly && refPrice > 0) {
      if (opts.stopLoss && opts.stopLoss > 0) {
        if ((isLongPosition && opts.stopLoss >= refPrice) || (!isLongPosition && opts.stopLoss <= refPrice)) {
          throw new BinanceApiError({
            message: `Stop-Loss ${opts.stopLoss} is on wrong side of live ${cleanSym} Mark Price ${refPrice} for ${resolvedPositionSide}.`,
            component: "BINANCE_BRACKET_SL",
            httpStatus: 400,
            binanceCode: -2021,
          });
        }
      }
      if (opts.takeProfit && opts.takeProfit > 0) {
        if ((isLongPosition && opts.takeProfit <= refPrice) || (!isLongPosition && opts.takeProfit >= refPrice)) {
          throw new BinanceApiError({
            message: `Take-Profit ${opts.takeProfit} is on wrong side of live ${cleanSym} Mark Price ${refPrice} for ${resolvedPositionSide}.`,
            component: "BINANCE_BRACKET_TP",
            httpStatus: 400,
            binanceCode: -2021,
          });
        }
      }
    }

    const params: Record<string, string | number> = {
      symbol: cleanSym,
      side: opts.side,
      type: mappedType,
      quantity: this.formatStep(roundedQty, filters.stepSize),
      newOrderRespType: "RESULT",
    };

    if (dualSidePosition) {
      params.positionSide = resolvedPositionSide;
      // CRITICAL: reduceOnly MUST NOT be sent in Hedge Mode (-1106 error on Binance Futures).
    } else if (opts.reduceOnly) {
      params.reduceOnly = "true";
    }

    if (mappedType === "LIMIT" || mappedType === "STOP") {
      if (!opts.price || opts.price <= 0) {
        throw new BinanceApiError({
          message: `${mappedType} Futures order requires a positive limit price.`,
          component: "BINANCE_ORDER_ENGINE",
          httpStatus: 400,
        });
      }
      const roundedPrice = this.roundStep(opts.price, filters.tickSize);
      if (!opts.reduceOnly && roundedQty * roundedPrice < filters.minNotional) {
        throw new BinanceApiError({
          message: `INSUFFICIENT BALANCE — TRADE SKIPPED (Futures order notional ${(roundedQty * roundedPrice).toFixed(2)} below MIN_NOTIONAL ${filters.minNotional}).`,
          component: "BINANCE_ORDER_ENGINE",
          httpStatus: 400,
          binanceCode: -4164,
        });
      }
      params.price = this.formatStep(roundedPrice, filters.tickSize);
      params.timeInForce = "GTC";
    }
    if (mappedType === "STOP" || mappedType === "STOP_MARKET" || mappedType === "TAKE_PROFIT_MARKET") {
      if (!opts.stopPrice || opts.stopPrice <= 0) {
        throw new BinanceApiError({
          message: `${mappedType} Futures order requires a positive stopPrice.`,
          component: "BINANCE_ORDER_ENGINE",
          httpStatus: 400,
        });
      }
      params.stopPrice = this.formatStep(opts.stopPrice, filters.tickSize);
      params.workingType = "MARK_PRICE";
    }

    const isConditionalOrder =
      mappedType === "STOP" || mappedType === "STOP_MARKET" || mappedType === "TAKE_PROFIT_MARKET";

    // Step 8: Submit signed order (using Algo Order API when required for conditional orders)
    let submittedViaAlgo = isConditionalOrder && this.algoOrderEndpointPreferred.get(env) === true;
    const buildSubmissionParams = (asAlgo: boolean): Record<string, string | number> => {
      if (!asAlgo) return params;
      const algoParams: Record<string, string | number> = {
        algoType: "CONDITIONAL",
        symbol: cleanSym,
        side: opts.side,
        type: mappedType,
        quantity: params.quantity,
        workingType: "MARK_PRICE",
        priceProtect: "TRUE",
      };
      if (params.positionSide) algoParams.positionSide = params.positionSide;
      if (params.reduceOnly) algoParams.reduceOnly = params.reduceOnly;
      if (params.price) algoParams.price = params.price;
      if (params.timeInForce) algoParams.timeInForce = params.timeInForce;
      if (params.stopPrice) algoParams.triggerPrice = params.stopPrice;
      algoParams.clientAlgoId = entryClientOrderId;
      return algoParams;
    };
    params.newClientOrderId = entryClientOrderId;

    let res: {
      symbol?: string;
      orderId?: number | string;
      algoId?: number | string;
      status?: string;
      algoStatus?: string;
      type?: string;
      orderType?: string;
      side?: string;
      positionSide?: string;
      price?: string;
      avgPrice?: string;
      origQty?: string;
      quantity?: string;
      executedQty?: string;
      cumQuote?: string;
    };
    try {
      res = (await this.signedRequestAcrossHosts(
        hosts,
        submittedViaAlgo ? "/fapi/v1/algoOrder" : "/fapi/v1/order",
        "POST",
        apiKey,
        apiSecret,
        env,
        buildSubmissionParams(submittedViaAlgo)
      )) as typeof res;
    } catch (err) {
      if (opts.reduceOnly && mappedType === "MARKET" && isPercentPriceMarketReject(err)) {
        return this.percentPriceCloseFallback(
          apiKey, apiSecret, env, opts, cleanSym, roundedQty,
          resolvedPositionSide, entryClientOrderId, err
        );
      } else if (isConditionalOrder && !submittedViaAlgo && BinanceFuturesClient.isAlgoOrderEndpointRequired(err)) {
        submittedViaAlgo = true;
        this.algoOrderEndpointPreferred.set(env, true);
        res = (await this.signedRequestAcrossHosts(
          hosts,
          "/fapi/v1/algoOrder",
          "POST",
          apiKey,
          apiSecret,
          env,
          buildSubmissionParams(true)
        )) as typeof res;
      } else if (!submittedViaAlgo && BinanceFuturesClient.isDuplicateClientOrderIdError(err)) {
        // Same intent already reached Binance: adopt the existing order
        // instead of treating the duplicate rejection as a new failure.
        const existing = await this.getFuturesOrderByClientId(
          apiKey,
          apiSecret,
          env,
          cleanSym,
          entryClientOrderId
        );
        res = {
          symbol: existing.symbol,
          orderId: existing.orderId,
          status: existing.status,
          type: existing.type,
          side: existing.side,
          positionSide: existing.positionSide,
          price: String(existing.price),
          avgPrice: String(existing.avgPrice),
          origQty: String(existing.origQty),
          executedQty: String(existing.executedQty),
          cumQuote: String(existing.cumQuote),
        };
      } else {
        // Definitive 4xx rejection: release the reservation. Ambiguous
        // outcomes keep it until TTL so parallel engines stay conservative.
        if (err instanceof BinanceApiError && err.httpStatus >= 400 && err.httpStatus < 500) {
          globalInFlightExposure.release(entryClientOrderId);
        }
        throw err;
      }
    }
    // Position is now visible via live account gate; reservation no longer needed.
    globalInFlightExposure.release(entryClientOrderId);

    const orderIdStr = String(submittedViaAlgo ? res.algoId ?? res.orderId ?? "" : res.orderId ?? res.algoId ?? "");
    if (!orderIdStr) {
      throw new BinanceApiError({
        message: "Binance order response lacked orderId; execution unconfirmed.",
        component: "BINANCE_ORDER_ENGINE",
        httpStatus: 502,
      });
    }
    if (submittedViaAlgo || res.algoId !== undefined) {
      this.knownAlgoOrderIds.add(orderIdStr);
    }

    // Step 9: Verify actual Binance order status & fill quantity via GET /fapi/v1/order (NEVER fabricate executedQty)
    let verifiedStatus = res.status || res.algoStatus || "NEW";
    let executedQty = Number(res.executedQty || 0);
    let avgFillPrice = Number(res.avgPrice || res.price || 0);
    let cumQuote = Number(res.cumQuote || 0);
    let origQty = Number(res.origQty || res.quantity || roundedQty);

    if (!submittedViaAlgo) {
      for (let checkIdx = 0; checkIdx < 2; checkIdx++) {
        try {
          const queried = await this.getFuturesOrder(apiKey, apiSecret, env, cleanSym, orderIdStr);
          verifiedStatus = queried.status || verifiedStatus;
          if (queried.executedQty > 0) executedQty = queried.executedQty;
          if (queried.avgPrice > 0) avgFillPrice = queried.avgPrice;
          else if (queried.price > 0 && avgFillPrice <= 0) avgFillPrice = queried.price;
          if (queried.cumQuote > 0) cumQuote = queried.cumQuote;
          if (queried.origQty > 0) origQty = queried.origQty;
          if (verifiedStatus === "FILLED" || executedQty > 0 || mappedType !== "MARKET") {
            break;
          }
          await new Promise((r) => setTimeout(r, 200));
        } catch {
          break;
        }
      }
    }

    if (opts.reduceOnly && executedQty > 0 && executedQty < roundedQty - filters.stepSize / 2 &&
        (verifiedStatus === "CANCELED" || verifiedStatus === "EXPIRED" || verifiedStatus === "REJECTED")) {
      throw new ClosePendingError(cleanSym, orderIdStr, avgFillPrice, executedQty,
        `CLOSE_PENDING_PARTIAL: ${cleanSym} close order ${orderIdStr} was ${verifiedStatus} after ` +
        `executing ${executedQty}/${roundedQty}; the remainder may still be open.`);
    }
    if (mappedType === "MARKET" && (executedQty <= 0 || verifiedStatus === "CANCELED" || verifiedStatus === "EXPIRED" || verifiedStatus === "REJECTED")) {
      throw new BinanceApiError({
        message: `Binance MARKET order ${orderIdStr} was not filled (status=${verifiedStatus}, executedQty=${executedQty}).`,
        component: "BINANCE_ORDER_ENGINE",
        httpStatus: 502,
      });
    }

    if (cumQuote <= 0 && executedQty > 0 && avgFillPrice > 0) {
      cumQuote = executedQty * avgFillPrice;
    }

    if (opts.reduceOnly && opts.verifyFlatAfterClose && executedQty > 0 && verifiedStatus === "FILLED") {
      let risk: BinanceFuturesPositionDto[];
      try {
        risk = await this.getFuturesPositionRisk(apiKey, apiSecret, env, cleanSym);
      } catch (err) {
        throw new ClosePendingError(cleanSym, orderIdStr, avgFillPrice, executedQty,
          `CLOSE_PENDING_VERIFY: ${cleanSym} close order ${orderIdStr} filled but live position ` +
          `could not be verified flat (${err instanceof Error ? err.message : "error"}).`);
      }
      const remaining = risk
        .filter((pos) => Math.abs(pos.positionAmt) > filters.stepSize / 2 &&
          (!dualSidePosition || pos.positionSide.toUpperCase() === resolvedPositionSide) &&
          ((resolvedPositionSide === "LONG" && pos.positionAmt > 0) ||
            (resolvedPositionSide === "SHORT" && pos.positionAmt < 0) || dualSidePosition))
        .reduce((sum, pos) => sum + Math.abs(pos.positionAmt), 0);
      if (remaining > filters.stepSize / 2) {
        throw new ClosePendingError(cleanSym, orderIdStr, avgFillPrice, executedQty,
          `CLOSE_PENDING_PARTIAL: ${cleanSym} close order ${orderIdStr} filled ${executedQty} but ` +
          `${remaining} remains open on Binance; position is not fully closed.`);
      }
    }

    // Step 10: Confirm resulting position via GET /fapi/v2/positionRisk (for new entries)
    let positionConfirmed = false;
    let confirmedPositionAmt = 0;
    if (!opts.reduceOnly && executedQty > 0) {
      try {
        const posRisk = await this.getFuturesPositionRisk(apiKey, apiSecret, env, cleanSym);
        const matched = posRisk.find(
          (p) =>
            p.symbol.toUpperCase() === cleanSym &&
            (!dualSidePosition || p.positionSide.toUpperCase() === resolvedPositionSide) &&
            Math.abs(p.positionAmt) > 0
        );
        if (matched) {
          positionConfirmed = true;
          confirmedPositionAmt = matched.positionAmt;
          if (avgFillPrice <= 0 && matched.entryPrice > 0) {
            avgFillPrice = matched.entryPrice;
          }
        }
      } catch {
        // Fallback: if positionRisk isn't mocked or transiently fails, note unconfirmed
      }
    }

    // Step 11: Place & verify Stop Loss and Take Profit protection via GET /fapi/v1/openOrders
    let stopLossOrderId: string | undefined;
    let takeProfitOrderId: string | undefined;
    let stopLossVerified = false;
    let takeProfitVerified = false;
    const warnings: string[] = [];

    if (!opts.reduceOnly && executedQty > 0) {
      const closeSide: "BUY" | "SELL" = opts.side === "BUY" ? "SELL" : "BUY";
      const liveMarkPostFill = await this.getFuturesMarkPrice(cleanSym, env).catch(() => avgFillPrice || refPrice);
      const anchorMark = liveMarkPostFill > 0 ? liveMarkPostFill : avgFillPrice || refPrice;
      if (opts.stopLoss && opts.stopLoss > 0) {
        try {
          const safeSl = this.sanitizeBracketStopPrice(
            opts.stopLoss,
            anchorMark,
            filters.tickSize,
            "STOP_MARKET",
            resolvedPositionSide
          );
          stopLossOrderId = await this.placeBracketCloseOrder(
            apiKey,
            apiSecret,
            env,
            cleanSym,
            closeSide,
            "STOP_MARKET",
            safeSl,
            filters.tickSize,
            dualSidePosition,
            resolvedPositionSide,
            deriveChildClientOrderId(entryClientOrderId, "SL")
          );
        } catch (err) {
          warnings.push(`SL bracket: ${err instanceof Error ? err.message : "rejected"}`);
        }
      }
      if (opts.takeProfit && opts.takeProfit > 0) {
        try {
          const safeTp = this.sanitizeBracketStopPrice(
            opts.takeProfit,
            anchorMark,
            filters.tickSize,
            "TAKE_PROFIT_MARKET",
            resolvedPositionSide
          );
          takeProfitOrderId = await this.placeBracketCloseOrder(
            apiKey,
            apiSecret,
            env,
            cleanSym,
            closeSide,
            "TAKE_PROFIT_MARKET",
            safeTp,
            filters.tickSize,
            dualSidePosition,
            resolvedPositionSide,
            deriveChildClientOrderId(entryClientOrderId, "TP")
          );
        } catch (err) {
          warnings.push(`TP bracket: ${err instanceof Error ? err.message : "rejected"}`);
        }
      }

      if (stopLossOrderId || takeProfitOrderId) {
        for (let pollIdx = 0; pollIdx < 2; pollIdx++) {
          try {
            const openOrders = await this.getFuturesOpenOrders(apiKey, apiSecret, env, cleanSym);
            const matchesSide = (o: BinanceOpenOrderDto) =>
              !dualSidePosition || !o.positionSide || o.positionSide === "BOTH" || o.positionSide.toUpperCase() === resolvedPositionSide;
            if (stopLossOrderId) {
              stopLossVerified =
                openOrders.some((o) => o.orderId === stopLossOrderId) ||
                openOrders.some((o) => matchesSide(o) && o.type.includes("STOP") && !o.type.includes("TAKE_PROFIT"));
            }
            if (takeProfitOrderId) {
              takeProfitVerified =
                openOrders.some((o) => o.orderId === takeProfitOrderId) ||
                openOrders.some((o) => matchesSide(o) && o.type.includes("TAKE_PROFIT"));
            }
            const needSl = Boolean(stopLossOrderId) && !stopLossVerified;
            const needTp = Boolean(takeProfitOrderId) && !takeProfitVerified;
            if (!needSl && !needTp) break;
            if (pollIdx === 0) {
              await new Promise((r) => setTimeout(r, 200));
            } else if (needSl && openOrders.length > 0) {
              warnings.push(`SL order ${stopLossOrderId} not yet visible in openOrders.`);
            }
          } catch {
            // Non-fatal; stopLossVerified / takeProfitVerified remain false if openOrders could not verify
            break;
          }
        }
      }
    }

    // Fail-safe bracket policy (C3): if a stop-loss was supplied/required
    // but could not be placed, never leave the position unprotected with
    // only a warning — close it reduce-only immediately and surface a
    // hard error. TP-only failure with SL in place stays a warning.
    if (!opts.reduceOnly && executedQty > 0 && opts.stopLoss && opts.stopLoss > 0 && !stopLossOrderId) {
      const closeSide: "BUY" | "SELL" = opts.side === "BUY" ? "SELL" : "BUY";
      try {
        const emergency = await this.placeFuturesOrder(apiKey, apiSecret, env, {
          symbol: cleanSym,
          side: closeSide,
          type: "MARKET",
          quantity: executedQty,
          reduceOnly: true,
          positionSide: resolvedPositionSide,
          skipBalanceCheck: true,
          newClientOrderId: deriveChildClientOrderId(entryClientOrderId, "EMG"),
          verifyFlatAfterClose: true,
        });
        throw new BinanceApiError({
          message: `CRITICAL: stop-loss bracket failed after ${cleanSym} entry (${warnings.join("; ") || "SL not placed"}); position emergency-closed reduce-only (order ${emergency.orderId}).`,
          component: "BINANCE_BRACKET_SL",
          httpStatus: 502,
        });
      } catch (emergencyErr) {
        if (emergencyErr instanceof BinanceApiError && emergencyErr.message.startsWith("CRITICAL: stop-loss bracket failed")) {
          throw emergencyErr;
        }
        throw new BinanceApiError({
          message: `CRITICAL UNPROTECTED POSITION: stop-loss bracket failed after ${cleanSym} entry AND emergency reduce-only close failed (${emergencyErr instanceof Error ? emergencyErr.message : "error"}). Manual intervention required immediately; do not open new trades.`,
          component: "BINANCE_BRACKET_SL",
          httpStatus: 502,
        });
      }
    }

    return {
      symbol: res.symbol || cleanSym,
      orderId: orderIdStr,
      clientOrderId: entryClientOrderId,
      status: verifiedStatus,
      type: res.type || mappedType,
      side: res.side || opts.side,
      positionSide: dualSidePosition ? resolvedPositionSide : res.positionSide || "BOTH",
      price: Number(res.price || avgFillPrice),
      origQty,
      executedQty,
      cummulativeQuoteQty: cumQuote,
      avgFillPrice,
      commissionTotal: Number((cumQuote * 0.0004).toFixed(4)),
      stopLossOrderId,
      takeProfitOrderId,
      stopLossVerified,
      takeProfitVerified,
      positionConfirmed,
      confirmedPositionAmt,
      dualSidePosition,
      effectiveMarginType,
      bracketWarning: warnings.length > 0 ? warnings.join("; ") : undefined,
    };
  }

  async cancelFuturesOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    orderId: string
  ): Promise<{ symbol: string; orderId: string; status: string }> {
    const hosts = this.getFuturesHosts(env);
    const cleanSym = symbol.toUpperCase();
    const cancelViaAlgo = async () => {
      const res = (await this.signedRequestAcrossHosts(
        hosts,
        "/fapi/v1/algoOrder",
        "DELETE",
        apiKey,
        apiSecret,
        env,
        { symbol: cleanSym, algoId: orderId }
      )) as { symbol?: string; algoId?: number | string; orderId?: number | string; status?: string };
      return {
        symbol: res.symbol || cleanSym,
        orderId: String(res.algoId || res.orderId || orderId),
        status: res.status || "CANCELED",
      };
    };

    if (this.knownAlgoOrderIds.has(orderId)) {
      return await cancelViaAlgo();
    }

    try {
      const res = (await this.signedRequestAcrossHosts(
        hosts,
        "/fapi/v1/order",
        "DELETE",
        apiKey,
        apiSecret,
        env,
        { symbol: cleanSym, orderId }
      )) as { symbol?: string; orderId?: number | string; status?: string };
      return {
        symbol: res.symbol || cleanSym,
        orderId: String(res.orderId || orderId),
        status: res.status || "CANCELED",
      };
    } catch (err) {
      const msg = err instanceof Error ? err.message : "";
      if (msg.includes("-2011") || msg.includes("-4120") || /Algo Order/i.test(msg)) {
        return await cancelViaAlgo().catch(() => {
          throw err;
        });
      }
      throw err;
    }
  }

  async updateFuturesProtection(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    opts: {
      symbol: string;
      positionSide: "LONG" | "SHORT";
      stopLoss?: number;
      takeProfit?: number;
    }
  ): Promise<{
    symbol: string;
    canceledOrderIds: string[];
    stopLossOrderId?: string;
    takeProfitOrderId?: string;
    stopLossVerified: boolean;
    takeProfitVerified: boolean;
    stopLoss?: number;
    takeProfit?: number;
    warnings: string[];
  }> {
    const cleanSym = opts.symbol.toUpperCase();
    const filters = await this.getFuturesSymbolFilters(cleanSym, env);
    const dualSidePosition = await this.getPositionMode(apiKey, apiSecret, env);
    const markPrice = await this.getFuturesMarkPrice(cleanSym, env).catch(() => 0);

    const updateSl = typeof opts.stopLoss === "number" && Number.isFinite(opts.stopLoss) && opts.stopLoss > 0;
    const updateTp = typeof opts.takeProfit === "number" && Number.isFinite(opts.takeProfit) && opts.takeProfit > 0;
    const isLong = opts.positionSide === "LONG";

    // Validate new trigger prices BEFORE canceling existing orders so we never leave position unprotected!
    if (markPrice > 0) {
      if (updateSl && opts.stopLoss) {
        if ((isLong && opts.stopLoss >= markPrice) || (!isLong && opts.stopLoss <= markPrice)) {
          throw new BinanceApiError({
            message: `Invalid Stop-Loss ${opts.stopLoss} vs Mark Price ${markPrice} for ${opts.positionSide} ${cleanSym}.`,
            component: "BINANCE_BRACKET_SL",
            httpStatus: 400,
            binanceCode: -2021,
          });
        }
      }
      if (updateTp && opts.takeProfit) {
        if ((isLong && opts.takeProfit <= markPrice) || (!isLong && opts.takeProfit >= markPrice)) {
          throw new BinanceApiError({
            message: `Invalid Take-Profit ${opts.takeProfit} vs Mark Price ${markPrice} for ${opts.positionSide} ${cleanSym}.`,
            component: "BINANCE_BRACKET_TP",
            httpStatus: 400,
            binanceCode: -2021,
          });
        }
      }
    }

    const existingOrders = await this.getFuturesOpenOrders(apiKey, apiSecret, env, cleanSym);
    const closeSide: "BUY" | "SELL" = opts.positionSide === "SHORT" ? "BUY" : "SELL";
    const canceledOrderIds: string[] = [];
    const warnings: string[] = [];

    const oldProtectionIds = existingOrders
      .filter((ord) => {
        const t = ord.type.toUpperCase();
        const isSlOrder = t === "STOP_MARKET" || t === "STOP";
        const isTpOrder = t === "TAKE_PROFIT_MARKET" || t === "TAKE_PROFIT";
        const sameSide = dualSidePosition
          ? !ord.positionSide || ord.positionSide === "BOTH" || ord.positionSide.toUpperCase() === opts.positionSide
          : ord.side.toUpperCase() === closeSide;
        return sameSide && ((updateSl && isSlOrder) || (updateTp && isTpOrder));
      })
      .map((ord) => ord.orderId);

    // Place NEW protection first and verify it before canceling the old
    // (C3/H11): the position is never left unprotected by an update. If the
    // new bracket fails or cannot be verified, the old one stays in place.
    let stopLossOrderId: string | undefined;
    let takeProfitOrderId: string | undefined;
    let roundedSl: number | undefined;
    let roundedTp: number | undefined;

    if (updateSl && opts.stopLoss) {
      roundedSl = this.roundStep(opts.stopLoss, filters.tickSize);
      try {
        stopLossOrderId = await this.placeBracketCloseOrder(
          apiKey,
          apiSecret,
          env,
          cleanSym,
          closeSide,
          "STOP_MARKET",
          roundedSl,
          filters.tickSize,
          dualSidePosition,
          opts.positionSide
        );
      } catch (err) {
        warnings.push(`SL replace failed, previous protection retained: ${err instanceof Error ? err.message : "rejected"}`);
      }
    }

    if (updateTp && opts.takeProfit) {
      roundedTp = this.roundStep(opts.takeProfit, filters.tickSize);
      try {
        takeProfitOrderId = await this.placeBracketCloseOrder(
          apiKey,
          apiSecret,
          env,
          cleanSym,
          closeSide,
          "TAKE_PROFIT_MARKET",
          roundedTp,
          filters.tickSize,
          dualSidePosition,
          opts.positionSide
        );
      } catch (err) {
        warnings.push(`TP replace failed, previous protection retained: ${err instanceof Error ? err.message : "rejected"}`);
      }
    }

    let stopLossVerified = false;
    let takeProfitVerified = false;
    if (stopLossOrderId || takeProfitOrderId) {
      try {
        const refreshed = await this.getFuturesOpenOrders(apiKey, apiSecret, env, cleanSym);
        if (stopLossOrderId) {
          stopLossVerified = refreshed.some((o) => o.orderId === stopLossOrderId);
        }
        if (takeProfitOrderId) {
          takeProfitVerified = refreshed.some((o) => o.orderId === takeProfitOrderId);
        }
      } catch {
        // leave unverified; old protection is retained below
      }
    }

    // A returned orderId means Binance accepted the new bracket; openOrders
    // visibility can lag, so acceptance (not poll visibility) gates canceling
    // the old orders. A failed placement retains the old protection.
    const newProtectionConfirmed =
      (!updateSl || Boolean(stopLossOrderId)) && (!updateTp || Boolean(takeProfitOrderId));
    if (newProtectionConfirmed && ((updateSl && !stopLossVerified) || (updateTp && !takeProfitVerified))) {
      warnings.push("New protection accepted by Binance but not yet visible in openOrders.");
    }
    if (newProtectionConfirmed) {
      for (const oldId of oldProtectionIds) {
        if (oldId === stopLossOrderId || oldId === takeProfitOrderId) continue;
        try {
          await this.cancelFuturesOrder(apiKey, apiSecret, env, cleanSym, oldId);
          canceledOrderIds.push(oldId);
        } catch (err) {
          warnings.push(`Cancel superseded ${oldId}: ${err instanceof Error ? err.message : "failed"}`);
        }
      }
    } else if (oldProtectionIds.length > 0) {
      warnings.push("New protection placement failed; previous SL/TP orders retained (not canceled).");
    }

    return {
      symbol: cleanSym,
      canceledOrderIds,
      stopLossOrderId,
      takeProfitOrderId,
      stopLossVerified,
      takeProfitVerified,
      stopLoss: roundedSl,
      takeProfit: roundedTp,
      warnings,
    };
  }

  // ============================================================================
  // SPOT API SUPPORT (Binance Spot /api/v3/*)
  // ============================================================================

  getSpotHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? SPOT_TESTNET_HOSTS : SPOT_MAINNET_HOSTS;
  }

  private async spotSignedRequestAcrossHosts(
    hosts: string[],
    path: string,
    method: "GET" | "POST" | "DELETE",
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    params: Record<string, string | number> = {},
    budget: RequestBudgetOptions = {}
  ): Promise<unknown> {
    for (let retry = 0; retry < 2; retry++) {
      const signedPayload = await this.buildSignedParams(params, apiSecret, env, budget);
      try {
        if (method === "POST") {
          return await this.requestAcrossHosts(
            hosts,
            path,
            {
              method: "POST",
              headers: {
                "X-MBX-APIKEY": apiKey,
                "Content-Type": "application/x-www-form-urlencoded",
              },
              body: signedPayload,
            },
            budget,
            env
          );
        }
        const sep = path.includes("?") ? "&" : "?";
        return await this.requestAcrossHosts(
          hosts,
          `${path}${sep}${signedPayload}`,
          {
            method,
            headers: { "X-MBX-APIKEY": apiKey },
          },
          budget,
          env
        );
      } catch (err) {
        if (retry === 0 && !budget.signal?.aborted && this.isTimestampError(err)) {
          const msg = err instanceof Error ? err.message : String(err);
          const extraBiasMs = msg.toLowerCase().includes("ahead") ? -800 : 0;
          await this.syncFuturesServerTime(env, true, extraBiasMs, budget);
          continue;
        }
        throw err;
      }
    }
    throw new BinanceApiError({
      message: "Binance Spot signed request failed after time synchronization.",
      component: this.classifyComponentFromPath(path),
      httpStatus: 400,
      binanceCode: -1021,
    });
  }

  async getSpotTicker(symbol: string, env: BinanceEnvironment = "MAINNET"): Promise<{ symbol: string; price: number }> {
    const cleanSym = symbol.toUpperCase();
    const hosts = this.getSpotHosts(env);
    const raw = (await this.requestAcrossHosts(
      hosts,
      `/api/v3/ticker/price?symbol=${cleanSym}`,
      {},
      { timeoutMs: 5_000, maxRetries: 0, maxHosts: 2 },
      env
    )) as { symbol?: string; price?: string | number };
    return {
      symbol: String(raw.symbol || cleanSym),
      price: Number(raw.price || 0),
    };
  }

  async getSpotAccount(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    budget: RequestBudgetOptions = {}
  ): Promise<BinanceSpotAccount> {
    const hosts = this.getSpotHosts(env);
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/account",
      "GET",
      apiKey,
      apiSecret,
      env,
      {},
      { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2, ...budget }
    )) as {
      makerCommission?: number;
      takerCommission?: number;
      buyerCommission?: number;
      sellerCommission?: number;
      canTrade?: boolean;
      canWithdraw?: boolean;
      canDeposit?: boolean;
      updateTime?: number;
      accountType?: string;
      balances?: Array<{ asset: string; free: string | number; locked: string | number }>;
    };
    return {
      makerCommission: Number(raw.makerCommission || 0),
      takerCommission: Number(raw.takerCommission || 0),
      buyerCommission: Number(raw.buyerCommission || 0),
      sellerCommission: Number(raw.sellerCommission || 0),
      canTrade: raw.canTrade !== false,
      canWithdraw: raw.canWithdraw !== false,
      canDeposit: raw.canDeposit !== false,
      updateTime: Number(raw.updateTime || 0),
      accountType: String(raw.accountType || "SPOT"),
      balances: (raw.balances || []).map((b) => ({
        asset: String(b.asset),
        free: Number(b.free || 0),
        locked: Number(b.locked || 0),
      })),
    };
  }

  async placeSpotOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    opts: {
      symbol: string;
      side: "BUY" | "SELL";
      type: "MARKET" | "LIMIT" | "STOP_LOSS_LIMIT" | "TAKE_PROFIT_LIMIT";
      quantity?: number;
      quoteOrderQty?: number;
      price?: number;
      stopPrice?: number;
      timeInForce?: "GTC" | "IOC" | "FOK";
      newClientOrderId?: string;
      clientOrderSeed?: string;
    }
  ): Promise<BinanceSpotOrderResult> {
    const cleanSym = opts.symbol.toUpperCase();
    const hosts = this.getSpotHosts(env);
    const spotClientOrderId = resolveClientOrderId(opts.newClientOrderId, opts.clientOrderSeed, "NMSO");

    const params: Record<string, string | number> = {
      symbol: cleanSym,
      side: opts.side,
      type: opts.type,
    };

    if (opts.type === "LIMIT" || opts.type === "STOP_LOSS_LIMIT" || opts.type === "TAKE_PROFIT_LIMIT") {
      if (!opts.timeInForce) params.timeInForce = "GTC";
      else params.timeInForce = opts.timeInForce;
      if (opts.price !== undefined && opts.price > 0) params.price = opts.price;
      if (opts.stopPrice !== undefined && opts.stopPrice > 0) params.stopPrice = opts.stopPrice;
    }

    if (opts.quantity !== undefined && opts.quantity > 0) {
      params.quantity = opts.quantity;
    }
    if (opts.quoteOrderQty !== undefined && opts.quoteOrderQty > 0) {
      params.quoteOrderQty = opts.quoteOrderQty;
    }
    params.newClientOrderId = spotClientOrderId;

    // Global exposure gate for Spot BUY entries (C4). SELL/protective orders
    // reduce exposure and are never blocked by the gate.
    let spotReservedNotional = 0;
    if (opts.side === "BUY" && opts.type === "MARKET") {
      let proposedNotional = opts.quoteOrderQty && opts.quoteOrderQty > 0 ? opts.quoteOrderQty : Number.NaN;
      if (!Number.isFinite(proposedNotional) && opts.quantity && opts.quantity > 0) {
        const ticker = await this.getSpotTicker(cleanSym, env).catch(() => null);
        if (ticker && ticker.price > 0) proposedNotional = opts.quantity * ticker.price;
      }
      const gate = evaluateGlobalExposure({
        proposedNotionalUsdt: proposedNotional,
        currentNotionalUsdt: 0,
        reservedNotionalUsdt: globalInFlightExposure.totalReservedUsdt(spotClientOrderId),
        openPositionsCount: 0,
        isNewPosition: false,
        limits: this.exposureLimits,
      });
      if (!gate.approved) {
        throw new BinanceApiError({ message: gate.reason, component: "GLOBAL_EXPOSURE_GATE", httpStatus: 403 });
      }
      spotReservedNotional = proposedNotional;
      globalInFlightExposure.reserve(spotClientOrderId, spotReservedNotional);
    }

    let raw: {
      symbol?: string;
      orderId?: number | string;
      orderListId?: number;
      clientOrderId?: string;
      price?: string | number;
      origQty?: string | number;
      executedQty?: string | number;
      cummulativeQuoteQty?: string | number;
      status?: string;
      timeInForce?: string;
      type?: string;
      side?: string;
      stopPrice?: string | number;
      icebergQty?: string | number;
      time?: number;
      updateTime?: number;
      isWorking?: boolean;
      origQuoteOrderQty?: string | number;
    };
    try {
      raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/order",
      "POST",
      apiKey,
      apiSecret,
      env,
      params,
      { timeoutMs: 6_000, maxRetries: 1, maxHosts: 2 }
    )) as {
      symbol?: string;
      orderId?: number | string;
      orderListId?: number;
      clientOrderId?: string;
      price?: string | number;
      origQty?: string | number;
      executedQty?: string | number;
      cummulativeQuoteQty?: string | number;
      status?: string;
      timeInForce?: string;
      type?: string;
      side?: string;
      stopPrice?: string | number;
      icebergQty?: string | number;
      time?: number;
      updateTime?: number;
      isWorking?: boolean;
      origQuoteOrderQty?: string | number;
    };
    } catch (err) {
      if (BinanceFuturesClient.isDuplicateClientOrderIdError(err)) {
        globalInFlightExposure.release(spotClientOrderId);
        return this.getSpotOrderById(apiKey, apiSecret, env, cleanSym, {
          origClientOrderId: spotClientOrderId,
        });
      }
      if (err instanceof BinanceApiError && err.httpStatus >= 400 && err.httpStatus < 500) {
        globalInFlightExposure.release(spotClientOrderId);
      }
      throw err;
    }
    globalInFlightExposure.release(spotClientOrderId);

    return {
      symbol: String(raw.symbol || cleanSym),
      orderId: String(raw.orderId || ""),
      orderListId: Number(raw.orderListId || 0),
      clientOrderId: String(raw.clientOrderId || ""),
      price: Number(raw.price || 0),
      origQty: Number(raw.origQty || 0),
      executedQty: Number(raw.executedQty || 0),
      cummulativeQuoteQty: Number(raw.cummulativeQuoteQty || 0),
      status: String(raw.status || "NEW"),
      timeInForce: String(raw.timeInForce || ""),
      type: String(raw.type || opts.type),
      side: String(raw.side || opts.side),
      stopPrice: Number(raw.stopPrice || 0),
      icebergQty: Number(raw.icebergQty || 0),
      time: Number(raw.time || 0),
      updateTime: Number(raw.updateTime || 0),
      isWorking: Boolean(raw.isWorking),
      origQuoteOrderQty: Number(raw.origQuoteOrderQty || 0),
    };
  }

  async getSpotOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    orderId: string
  ): Promise<BinanceSpotOrderResult> {
    const cleanSym = symbol.toUpperCase();
    const hosts = this.getSpotHosts(env);
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/order",
      "GET",
      apiKey,
      apiSecret,
      env,
      { symbol: cleanSym, origClientOrderId: orderId },
      { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2 }
    )) as BinanceSpotOrderResult & Record<string, unknown>;
    return {
      symbol: String(raw.symbol || cleanSym),
      orderId: String(raw.orderId || orderId),
      orderListId: Number(raw.orderListId || 0),
      clientOrderId: String(raw.clientOrderId || ""),
      price: Number(raw.price || 0),
      origQty: Number(raw.origQty || 0),
      executedQty: Number(raw.executedQty || 0),
      cummulativeQuoteQty: Number(raw.cummulativeQuoteQty || 0),
      status: String(raw.status || "NEW"),
      timeInForce: String(raw.timeInForce || ""),
      type: String(raw.type || ""),
      side: String(raw.side || ""),
      stopPrice: Number(raw.stopPrice || 0),
      icebergQty: Number(raw.icebergQty || 0),
      time: Number(raw.time || 0),
      updateTime: Number(raw.updateTime || 0),
      isWorking: Boolean(raw.isWorking),
      origQuoteOrderQty: Number(raw.origQuoteOrderQty || 0),
    };
  }

  async cancelSpotOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    orderId: string
  ): Promise<{ symbol: string; orderId: string; status: string }> {
    const cleanSym = symbol.toUpperCase();
    const hosts = this.getSpotHosts(env);
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/order",
      "DELETE",
      apiKey,
      apiSecret,
      env,
      { symbol: cleanSym, orderId },
      { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2 }
    )) as { symbol?: string; orderId?: number | string; status?: string };
    return {
      symbol: String(raw.symbol || cleanSym),
      orderId: String(raw.orderId || orderId),
      status: String(raw.status || "CANCELED"),
    };
  }

  async getSpotExchangeInfo(
    symbols: string[] | undefined,
    env: BinanceEnvironment = "MAINNET"
  ): Promise<
    Array<{
      symbol: string;
      baseAsset: string;
      quoteAsset: string;
      status: string;
      minQty: number;
      maxQty: number;
      stepSize: number;
      minPrice: number;
      maxPrice: number;
      tickSize: number;
      minNotional: number;
    }>
  > {
    const hosts = this.getSpotHosts(env);
    const cleanSyms = (symbols || []).map((s) => s.trim().toUpperCase()).filter(Boolean);
    const qs =
      cleanSyms.length > 0 && cleanSyms.length <= 20
        ? `?symbols=${encodeURIComponent(JSON.stringify(cleanSyms))}`
        : "";
    const raw = (await this.requestAcrossHosts(
      hosts,
      `/api/v3/exchangeInfo${qs}`,
      {},
      { timeoutMs: 8_000, maxRetries: 0, maxHosts: 2 },
      env
    )) as {
      symbols?: Array<{
        symbol?: string;
        baseAsset?: string;
        quoteAsset?: string;
        status?: string;
        isSpotTradingAllowed?: boolean;
        filters?: Array<{
          filterType?: string;
          minQty?: string;
          maxQty?: string;
          stepSize?: string;
          minPrice?: string;
          maxPrice?: string;
          tickSize?: string;
          minNotional?: string;
          applyMinToMarket?: boolean;
        }>;
      }>;
    };
    const out = [];
    for (const s of raw.symbols || []) {
      if (s.status !== "TRADING" || s.quoteAsset !== "USDT" || s.isSpotTradingAllowed === false) continue;
      let minQty = 0;
      let maxQty = 0;
      let stepSize = 0;
      let minPrice = 0;
      let maxPrice = 0;
      let tickSize = 0;
      let minNotional = 5;
      for (const f of s.filters || []) {
        if (f.filterType === "LOT_SIZE") {
          minQty = Number(f.minQty || 0);
          maxQty = Number(f.maxQty || 0);
          stepSize = Number(f.stepSize || 0);
        } else if (f.filterType === "PRICE_FILTER") {
          minPrice = Number(f.minPrice || 0);
          maxPrice = Number(f.maxPrice || 0);
          tickSize = Number(f.tickSize || 0);
        } else if (f.filterType === "NOTIONAL" || f.filterType === "MIN_NOTIONAL") {
          minNotional = Number(f.minNotional || 5);
        }
      }
      out.push({
        symbol: String(s.symbol || "").toUpperCase(),
        baseAsset: String(s.baseAsset || "").toUpperCase(),
        quoteAsset: "USDT",
        status: String(s.status || "TRADING"),
        minQty,
        maxQty,
        stepSize,
        minPrice,
        maxPrice,
        tickSize,
        minNotional,
      });
    }
    return out;
  }

  async getSpotBookTicker(
    symbol: string,
    env: BinanceEnvironment = "MAINNET"
  ): Promise<{ symbol: string; bidPrice: number; askPrice: number; bidQty: number; askQty: number }> {
    const cleanSym = symbol.toUpperCase();
    const hosts = this.getSpotHosts(env);
    const raw = (await this.requestAcrossHosts(
      hosts,
      `/api/v3/ticker/bookTicker?symbol=${cleanSym}`,
      {},
      { timeoutMs: 5_000, maxRetries: 0, maxHosts: 2 },
      env
    )) as { symbol?: string; bidPrice?: string; askPrice?: string; bidQty?: string; askQty?: string };
    return {
      symbol: String(raw.symbol || cleanSym),
      bidPrice: Number(raw.bidPrice || 0),
      askPrice: Number(raw.askPrice || 0),
      bidQty: Number(raw.bidQty || 0),
      askQty: Number(raw.askQty || 0),
    };
  }

  async getSpot24hTickers(
    env: BinanceEnvironment = "MAINNET"
  ): Promise<Array<{ symbol: string; lastPrice: number; quoteVolume: number; priceChangePercent: number }>> {
    const hosts = this.getSpotHosts(env);
    const raw = (await this.requestAcrossHosts(
      hosts,
      "/api/v3/ticker/24hr",
      {},
      { timeoutMs: 8_000, maxRetries: 0, maxHosts: 2 },
      env
    )) as Array<{
      symbol?: string;
      lastPrice?: string;
      quoteVolume?: string;
      priceChangePercent?: string;
    }>;
    if (!Array.isArray(raw)) return [];
    return raw
      .filter((t) => String(t.symbol || "").toUpperCase().endsWith("USDT") && Number(t.lastPrice || 0) > 0)
      .map((t) => ({
        symbol: String(t.symbol || "").toUpperCase(),
        lastPrice: Number(t.lastPrice || 0),
        quoteVolume: Number(t.quoteVolume || 0),
        priceChangePercent: Number(t.priceChangePercent || 0),
      }));
  }

  async getSpotKlines(
    symbol: string,
    interval: string,
    limit: number = 90,
    env: BinanceEnvironment = "MAINNET"
  ): Promise<Array<{ openTime: number; open: number; high: number; low: number; close: number; volume: number; closeTime: number }>> {
    const cleanSym = symbol.toUpperCase();
    const hosts = this.getSpotHosts(env);
    const raw = (await this.requestAcrossHosts(
      hosts,
      `/api/v3/klines?symbol=${cleanSym}&interval=${encodeURIComponent(interval)}&limit=${Math.min(200, Math.max(20, limit))}`,
      {},
      { timeoutMs: 6_000, maxRetries: 0, maxHosts: 2 },
      env
    )) as unknown[][];
    if (!Array.isArray(raw)) return [];
    return raw
      .filter((r) => Array.isArray(r) && r.length >= 6)
      .map((r) => ({
        openTime: Number(r[0] || 0),
        open: Number(r[1] || 0),
        high: Number(r[2] || 0),
        low: Number(r[3] || 0),
        close: Number(r[4] || 0),
        volume: Number(r[5] || 0),
        closeTime: Number(r[6] || 0),
      }));
  }

  async getSpotOrderById(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    opts: { orderId?: string; origClientOrderId?: string }
  ): Promise<BinanceSpotOrderResult> {
    const cleanSym = symbol.toUpperCase();
    const hosts = this.getSpotHosts(env);
    const params: Record<string, string | number> = { symbol: cleanSym };
    if (opts.orderId) params.orderId = opts.orderId;
    if (opts.origClientOrderId) params.origClientOrderId = opts.origClientOrderId;
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/order",
      "GET",
      apiKey,
      apiSecret,
      env,
      params,
      { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2 }
    )) as BinanceSpotOrderResult & Record<string, unknown>;
    return {
      symbol: String(raw.symbol || cleanSym),
      orderId: String(raw.orderId || opts.orderId || ""),
      orderListId: Number(raw.orderListId || 0),
      clientOrderId: String(raw.clientOrderId || opts.origClientOrderId || ""),
      price: Number(raw.price || 0),
      origQty: Number(raw.origQty || 0),
      executedQty: Number(raw.executedQty || 0),
      cummulativeQuoteQty: Number(raw.cummulativeQuoteQty || 0),
      status: String(raw.status || "NEW"),
      timeInForce: String(raw.timeInForce || ""),
      type: String(raw.type || ""),
      side: String(raw.side || ""),
      stopPrice: Number(raw.stopPrice || 0),
      icebergQty: Number(raw.icebergQty || 0),
      time: Number(raw.time || 0),
      updateTime: Number(raw.updateTime || 0),
      isWorking: Boolean(raw.isWorking),
      origQuoteOrderQty: Number(raw.origQuoteOrderQty || 0),
    };
  }

  async getSpotOpenOrders(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol?: string
  ): Promise<Array<{ symbol: string; orderId: string; orderListId: number; side: string; type: string; status: string; price: number; stopPrice: number; origQty: number; executedQty: number }>> {
    const hosts = this.getSpotHosts(env);
    const params: Record<string, string | number> = {};
    if (symbol) params.symbol = symbol.toUpperCase();
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/openOrders",
      "GET",
      apiKey,
      apiSecret,
      env,
      params,
      { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2 }
    )) as Array<Record<string, unknown>>;
    if (!Array.isArray(raw)) return [];
    return raw.map((o) => ({
      symbol: String(o.symbol || ""),
      orderId: String(o.orderId || ""),
      orderListId: Number(o.orderListId || -1),
      side: String(o.side || ""),
      type: String(o.type || ""),
      status: String(o.status || ""),
      price: Number(o.price || 0),
      stopPrice: Number(o.stopPrice || 0),
      origQty: Number(o.origQty || 0),
      executedQty: Number(o.executedQty || 0),
    }));
  }

  async getSpotOpenOrderLists(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment
  ): Promise<Array<{ orderListId: number; symbol: string; listOrderStatus: string; orders: Array<{ symbol: string; orderId: string }> }>> {
    const hosts = this.getSpotHosts(env);
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/openOrderList",
      "GET",
      apiKey,
      apiSecret,
      env,
      {},
      { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2 }
    )) as Array<{
      orderListId?: number;
      symbol?: string;
      listOrderStatus?: string;
      orders?: Array<{ symbol?: string; orderId?: number | string }>;
    }>;
    if (!Array.isArray(raw)) return [];
    return raw.map((l) => ({
      orderListId: Number(l.orderListId || -1),
      symbol: String(l.symbol || ""),
      listOrderStatus: String(l.listOrderStatus || ""),
      orders: (l.orders || []).map((o) => ({
        symbol: String(o.symbol || l.symbol || ""),
        orderId: String(o.orderId || ""),
      })),
    }));
  }

  async getSpotMyTrades(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    limit: number = 40
  ): Promise<
    Array<{
      id: string;
      orderId: string;
      symbol: string;
      price: number;
      qty: number;
      quoteQty: number;
      commission: number;
      commissionAsset: string;
      isBuyer: boolean;
      time: number;
    }>
  > {
    const hosts = this.getSpotHosts(env);
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/myTrades",
      "GET",
      apiKey,
      apiSecret,
      env,
      { symbol: symbol.toUpperCase(), limit: Math.min(100, Math.max(1, limit)) },
      { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2 }
    )) as Array<Record<string, unknown>>;
    if (!Array.isArray(raw)) return [];
    return raw.map((t) => ({
      id: String(t.id || ""),
      orderId: String(t.orderId || ""),
      symbol: String(t.symbol || symbol),
      price: Number(t.price || 0),
      qty: Number(t.qty || 0),
      quoteQty: Number(t.quoteQty || 0),
      commission: Number(t.commission || 0),
      commissionAsset: String(t.commissionAsset || "USDT"),
      isBuyer: Boolean(t.isBuyer),
      time: Number(t.time || 0),
    }));
  }

  async placeSpotOcoSellOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    opts: {
      symbol: string;
      quantity: string;
      takeProfitPrice: string;
      stopPrice: string;
      stopLimitPrice: string;
      listClientOrderId?: string;
    }
  ): Promise<{
    orderListId: number;
    symbol: string;
    listOrderStatus: string;
    slOrderId?: string;
    tpOrderId?: string;
  }> {
    const hosts = this.getSpotHosts(env);
    const params: Record<string, string | number> = {
      symbol: opts.symbol.toUpperCase(),
      side: "SELL",
      quantity: opts.quantity,
      aboveType: "LIMIT_MAKER",
      abovePrice: opts.takeProfitPrice,
      belowType: "STOP_LOSS_LIMIT",
      belowStopPrice: opts.stopPrice,
      belowPrice: opts.stopLimitPrice,
      belowTimeInForce: "GTC",
    };
    params.listClientOrderId = resolveClientOrderId(opts.listClientOrderId, undefined, "NMOCO");
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/orderList/oco",
      "POST",
      apiKey,
      apiSecret,
      env,
      params,
      { timeoutMs: 6_500, maxRetries: 0, maxHosts: 2 }
    )) as {
      orderListId?: number;
      symbol?: string;
      listOrderStatus?: string;
      orderReports?: Array<{ orderId?: number | string; type?: string }>;
    };
    const reports = raw.orderReports || [];
    const tp = reports.find((r) => String(r.type || "").includes("LIMIT_MAKER"));
    const sl = reports.find((r) => String(r.type || "").includes("STOP_LOSS"));
    return {
      orderListId: Number(raw.orderListId || -1),
      symbol: String(raw.symbol || opts.symbol.toUpperCase()),
      listOrderStatus: String(raw.listOrderStatus || "EXECUTING"),
      slOrderId: sl?.orderId !== undefined ? String(sl.orderId) : undefined,
      tpOrderId: tp?.orderId !== undefined ? String(tp.orderId) : undefined,
    };
  }

  async cancelSpotOrderList(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    orderListId: number
  ): Promise<{ orderListId: number; listOrderStatus: string }> {
    const hosts = this.getSpotHosts(env);
    const raw = (await this.spotSignedRequestAcrossHosts(
      hosts,
      "/api/v3/orderList",
      "DELETE",
      apiKey,
      apiSecret,
      env,
      { symbol: symbol.toUpperCase(), orderListId },
      { timeoutMs: 5_500, maxRetries: 0, maxHosts: 2 }
    )) as { orderListId?: number; listOrderStatus?: string };
    return {
      orderListId: Number(raw.orderListId || orderListId),
      listOrderStatus: String(raw.listOrderStatus || "ALL_DONE"),
    };
  }

  async getSpotApiRestrictions(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment
  ): Promise<{ withdrawalsDisabled: boolean; spotTradingEnabled: boolean | null }> {
    if (env !== "MAINNET") {
      return { withdrawalsDisabled: true, spotTradingEnabled: true };
    }
    try {
      const raw = (await this.spotSignedRequestAcrossHosts(
        ["https://api.binance.com", "https://api1.binance.com"],
        "/sapi/v1/account/apiRestrictions",
        "GET",
        apiKey,
        apiSecret,
        env,
        {},
        { timeoutMs: 5_000, maxRetries: 0, maxHosts: 2 }
      )) as { enableWithdrawals?: boolean; enableSpotAndMarginTrading?: boolean };
      return {
        withdrawalsDisabled: raw.enableWithdrawals !== true,
        spotTradingEnabled:
          typeof raw.enableSpotAndMarginTrading === "boolean"
            ? raw.enableSpotAndMarginTrading
            : null,
      };
    } catch {
      return { withdrawalsDisabled: true, spotTradingEnabled: null }; // SAPI unreachable (geo-block); see above
    }
  }

  roundStep(value: number, stepSize: number): number {
    if (stepSize <= 0 || !Number.isFinite(value)) return value;
    const precision = Math.max(0, Math.round(-Math.log10(stepSize)));
    const stepped = Math.floor(value / stepSize + 1e-9) * stepSize;
    return Number(stepped.toFixed(precision));
  }

  ceilStep(value: number, stepSize: number): number {
    if (stepSize <= 0 || !Number.isFinite(value)) return value;
    const precision = Math.max(0, Math.round(-Math.log10(stepSize)));
    const stepped = Math.ceil(Math.max(0, value / stepSize - 1e-9)) * stepSize;
    return Number(stepped.toFixed(precision));
  }

  formatStep(value: number, stepSize: number): string {
    const rounded = this.roundStep(value, stepSize);
    if (stepSize <= 0 || !Number.isFinite(rounded)) return String(rounded);
    const precision = Math.max(0, Math.round(-Math.log10(stepSize)));
    return rounded.toFixed(precision);
  }
}

export { BinanceFuturesClient as BinanceSpotClient };
