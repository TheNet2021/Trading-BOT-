import { signBinanceQuery } from "./cryptoWeb";
import { fetchWithTimeout } from "./rateLimit";
import { OHLCVCandle } from "./technicalAnalysis";
import { BinanceEnvironment } from "./types";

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
  price: number;
  origQty: number;
  executedQty: number;
  cummulativeQuoteQty: number;
  avgFillPrice: number;
  commissionTotal: number;
  stopLossOrderId?: string;
  takeProfitOrderId?: string;
  bracketWarning?: string;
}

export interface BinanceOpenOrderDto {
  symbol: string;
  orderId: string;
  side: string;
  type: string;
  status: string;
  price: number;
  stopPrice: number;
  origQty: number;
  executedQty: number;
  time: number;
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
  isBuyer: boolean;
  time: number;
}

export interface SymbolFilters {
  symbol: string;
  status: string;
  baseAsset: string;
  quoteAsset: string;
  stepSize: number;
  minQty: number;
  maxQty: number;
  tickSize: number;
  minPrice: number;
  minNotional: number;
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
}

export interface BinanceFuturesAccountSummary {
  environment: BinanceEnvironment;
  canTrade: boolean;
  totalWalletBalance: number;
  totalMarginBalance: number;
  availableBalance: number;
  totalUnrealizedProfit: number;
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

export class BinanceGeoRestrictedError extends Error {
  readonly httpStatus = 451;
  constructor(message: string) {
    super(message);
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

export class BinanceFuturesClient {
  private usedWeight1m = 0;
  private serverOffsetMs: Record<BinanceEnvironment, number> = {
    MAINNET: 0,
    TESTNET: 0,
  };
  private lastTimeSyncMs: Record<BinanceEnvironment, number> = {
    MAINNET: 0,
    TESTNET: 0,
  };

  getFuturesHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? FUTURES_TESTNET_HOSTS : FUTURES_MAINNET_HOSTS;
  }

  getSapiHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? [] : MAINNET_TRADING_HOSTS;
  }

  private async requestAcrossHosts(
    hosts: string[],
    pathAndQuery: string,
    init: RequestInit = {}
  ): Promise<unknown> {
    let lastError: Error | null = null;
    let saw451 = false;
    for (const base of hosts) {
      try {
        return await this.requestWithBackoff(`${base}${pathAndQuery}`, init);
      } catch (err) {
        const msg = err instanceof Error ? err.message : String(err);
        lastError = err instanceof Error ? err : new Error(msg);
        if (err instanceof BinanceGeoRestrictedError || msg.includes("(451)")) {
          saw451 = true;
          continue;
        }
        if (
          msg.includes("Edge WAF HTTP 403") ||
          msg.includes("Binance HTTP 403") ||
          msg.includes("fetch failed") ||
          msg.includes("(503)") ||
          msg.includes("(502)") ||
          msg.includes("(500)") ||
          msg.includes("(429)") ||
          msg.includes("AbortError")
        ) {
          continue;
        }
        throw lastError;
      }
    }
    if (saw451) {
      throw new BinanceGeoRestrictedError(
        "Binance Futures returned HTTP 451 (geo-restricted location) from this Cloudflare edge region. " +
          "Testnet and non-restricted Cloudflare PoPs remain available."
      );
    }
    throw lastError || new Error("All Binance USD-M Futures endpoints failed.");
  }

  private async requestWithBackoff(
    url: string,
    init: RequestInit = {},
    attempt = 0
  ): Promise<unknown> {
    if (this.usedWeight1m > 1050) {
      await new Promise((r) => setTimeout(r, 1200));
    }

    const mergedHeaders = new Headers(init.headers);
    if (!mergedHeaders.has("Accept")) {
      mergedHeaders.set("Accept", "application/json");
    }
    if (!mergedHeaders.has("User-Agent")) {
      mergedHeaders.set("User-Agent", "BinanceFuturesClient/1.0 (Nemotrade)");
    }

    const res = await fetchWithTimeout(url, { ...init, headers: mergedHeaders }, 12_000);
    const weightHeader = res.headers.get("x-mbx-used-weight-1m");
    if (weightHeader) {
      this.usedWeight1m = Number(weightHeader) || 0;
    }

    if ((res.status === 429 || res.status === 418) && attempt < 2) {
      const retryAfterSec = Math.min(5, Number(res.headers.get("retry-after") || "1"));
      await new Promise((r) => setTimeout(r, retryAfterSec * 1000 * (attempt + 1)));
      return this.requestWithBackoff(url, init, attempt + 1);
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
      throw new BinanceGeoRestrictedError(`Binance HTTP (451): ${msg}`);
    }

    if (!res.ok) {
      const hasJsonMsg = typeof json === "object" && json !== null && "msg" in json;
      const errCode =
        typeof json === "object" && json !== null && "code" in json
          ? `/${String((json as { code: unknown }).code)}`
          : "";
      const errMsg = hasJsonMsg
        ? String((json as { msg: unknown }).msg)
        : res.status === 403
        ? "Edge WAF HTTP 403"
        : `Binance HTTP ${res.status}`;
      throw new Error(`Binance Futures API error (${res.status}${errCode}): ${errMsg}`);
    }
    return json;
  }

  private isTimestampError(err: unknown): boolean {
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
    extraBiasMs = 0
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
        const res = (await this.requestAcrossHosts(this.getFuturesHosts(env), "/fapi/v1/time")) as {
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
    env: BinanceEnvironment
  ): Promise<string> {
    const offset = await this.syncFuturesServerTime(env);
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
    params: Record<string, string | number> = {}
  ): Promise<unknown> {
    for (let retry = 0; retry < 2; retry++) {
      const signedPayload = await this.buildSignedParams(params, apiSecret, env);
      try {
        if (method === "POST") {
          return await this.requestAcrossHosts(hosts, path, {
            method: "POST",
            headers: {
              "X-MBX-APIKEY": apiKey,
              "Content-Type": "application/x-www-form-urlencoded",
            },
            body: signedPayload,
          });
        }
        const sep = path.includes("?") ? "&" : "?";
        return await this.requestAcrossHosts(hosts, `${path}${sep}${signedPayload}`, {
          method,
          headers: { "X-MBX-APIKEY": apiKey },
        });
      } catch (err) {
        if (retry === 0 && this.isTimestampError(err)) {
          const msg = err instanceof Error ? err.message : String(err);
          const extraBiasMs = msg.toLowerCase().includes("ahead") ? -800 : 0;
          await this.syncFuturesServerTime(env, true, extraBiasMs);
          continue;
        }
        throw err;
      }
    }
    throw new Error("Binance signed request failed after time synchronization.");
  }

  async diagnoseConnectivity(env: BinanceEnvironment): Promise<BinanceDiagnosticHostResult[]> {
    const hosts = this.getFuturesHosts(env);
    const results: BinanceDiagnosticHostResult[] = [];
    for (const host of hosts) {
      const start = Date.now();
      try {
        const res = await fetchWithTimeout(
          `${host}/fapi/v1/time`,
          {
            headers: {
              Accept: "application/json",
              "User-Agent": "BinanceFuturesClient/1.0 (Nemotrade)",
            },
          },
          6000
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
        results.push({
          host,
          ok: res.ok,
          httpStatus: res.status,
          geoRestricted451: res.status === 451,
          latencyMs,
          serverTimeDiffMs,
          detail:
            res.status === 451
              ? "HTTP 451: Binance Futures geo-restricted this Cloudflare edge location."
              : res.ok
              ? "USD-M Futures reachable"
              : `HTTP ${res.status}`,
        });
      } catch (err) {
        results.push({
          host,
          ok: false,
          httpStatus: 0,
          geoRestricted451: false,
          latencyMs: Date.now() - start,
          serverTimeDiffMs: null,
          detail: err instanceof Error ? err.message : "Network probe error",
        });
      }
    }
    return results;
  }

  async getFutures24hTickers(
    symbols: string[] = [],
    env: BinanceEnvironment = "MAINNET"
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
    const hosts = this.getFuturesHosts(env);
    const raw = (await this.requestAcrossHosts(hosts, `/fapi/v1/ticker/24hr`)) as Array<Record<string, string>>;
    const set = new Set(symbols.map((s) => s.toUpperCase()));
    const mapped = raw
      .filter((row) => {
        const sym = String(row.symbol || "").toUpperCase();
        if (set.size > 0) return set.has(sym);
        return sym.endsWith("USDT") && Number(row.quoteVolume || 0) > 100_000;
      })
      .map((row) => ({
        symbol: String(row.symbol),
        lastPrice: Number(row.lastPrice || 0),
        priceChangePercent: Number(row.priceChangePercent || 0),
        quoteVolume: Number(row.quoteVolume || 0),
        highPrice: Number(row.highPrice || 0),
        lowPrice: Number(row.lowPrice || 0),
      }));

    if (set.size === 0) {
      mapped.sort((a, b) => b.quoteVolume - a.quoteVolume);
      return mapped.slice(0, 60);
    }
    return mapped;
  }

  async getFuturesKlines(
    symbol: string,
    interval = "1h",
    limit = 100,
    env: BinanceEnvironment = "MAINNET"
  ): Promise<OHLCVCandle[]> {
    const raw = (await this.requestAcrossHosts(
      this.getFuturesHosts(env),
      `/fapi/v1/klines?symbol=${encodeURIComponent(symbol)}&interval=${encodeURIComponent(interval)}&limit=${limit}`
    )) as Array<Array<string | number>>;
    return raw.map((k) => ({
      openTime: Number(k[0]),
      open: Number(k[1]),
      high: Number(k[2]),
      low: Number(k[3]),
      close: Number(k[4]),
      volume: Number(k[5]),
      closeTime: Number(k[6]),
    }));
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
    env: BinanceEnvironment = "MAINNET"
  ): Promise<BinanceFundingRateDto[]> {
    const raw = (await this.requestAcrossHosts(
      this.getFuturesHosts(env),
      `/fapi/v1/premiumIndex`
    )) as Array<{
      symbol: string;
      markPrice?: string;
      indexPrice?: string;
      lastFundingRate?: string;
      nextFundingTime?: number;
    }>;
    const set = new Set(symbols.map((s) => s.toUpperCase()));
    return raw
      .filter((r) => {
        const sym = String(r.symbol || "").toUpperCase();
        return set.size === 0 ? sym.endsWith("USDT") : set.has(sym);
      })
      .map((r) => {
        const rate = Number(r.lastFundingRate || 0);
        return {
          symbol: r.symbol,
          markPrice: Number(r.markPrice || 0),
          indexPrice: Number(r.indexPrice || 0),
          lastFundingRate: rate,
          fundingRatePct: Number((rate * 100).toFixed(4)),
          nextFundingTime: Number(r.nextFundingTime || 0),
        };
      });
  }

  async getFuturesSymbolFilters(symbol: string, env: BinanceEnvironment = "MAINNET"): Promise<SymbolFilters> {
    const info = (await this.requestAcrossHosts(
      this.getFuturesHosts(env),
      `/fapi/v1/exchangeInfo`
    )) as {
      symbols: Array<{
        symbol: string;
        status?: string;
        baseAsset?: string;
        quoteAsset?: string;
        contractType?: string;
        filters: Array<Record<string, string>>;
      }>;
    };
    const sym = info.symbols?.find((s) => s.symbol === symbol);
    if (!sym || (sym.status && sym.status !== "TRADING")) {
      throw new Error(`USD-M Futures contract ${symbol} is not active for trading.`);
    }
    const lot = sym.filters.find((f) => f.filterType === "LOT_SIZE");
    const price = sym.filters.find((f) => f.filterType === "PRICE_FILTER");
    const notional =
      sym.filters.find((f) => f.filterType === "MIN_NOTIONAL") ||
      sym.filters.find((f) => f.filterType === "NOTIONAL");
    return {
      symbol: sym.symbol,
      status: sym.status || "TRADING",
      baseAsset: sym.baseAsset || symbol.replace("USDT", ""),
      quoteAsset: sym.quoteAsset || "USDT",
      stepSize: Number(lot?.stepSize || "0.001"),
      minQty: Number(lot?.minQty || "0.001"),
      maxQty: Number(lot?.maxQty || "1000000"),
      tickSize: Number(price?.tickSize || "0.01"),
      minPrice: Number(price?.minPrice || "0.0001"),
      minNotional: Number(notional?.notional || notional?.minNotional || "5"),
    };
  }

  async getFuturesAccount(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment
  ): Promise<BinanceFuturesAccountSummary> {
    const hosts = this.getFuturesHosts(env);
    let raw: {
      canTrade?: boolean;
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
        env
      )) as typeof raw;
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      if (msg.includes("-2015")) {
        throw new Error(
          "Binance USD-M Futures rejected API key (-2015). Ensure 'Enable Futures' is checked on your Binance API key and IP access matches."
        );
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

    // Fallback/supplement via /fapi/v2/balance if assets array was omitted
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

    // Ensure USDT is always represented cleanly if top-level summary > 0 and assets lacked it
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
        const mark = Number(p.markPrice || entry);
        const lev = Math.max(1, Number(p.leverage || 1));
        const upnl = Number(p.unrealizedProfit || 0);
        const notional = Math.abs(Number(p.notional || amt * mark));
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
        };
      });

    return {
      environment: env,
      canTrade: raw.canTrade !== false,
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
    env: BinanceEnvironment
  ): Promise<{
    canTrade: boolean;
    balances: BinanceBalance[];
    futuresAccount: BinanceFuturesAccountSummary;
    restrictions: ApiRestrictionCheck;
  }> {
    const futuresAccount = await this.getFuturesAccount(apiKey, apiSecret, env);

    let withdrawalsDisabled = true;
    let sapiFuturesEnabled: boolean | undefined;

    if (env === "MAINNET") {
      try {
        const restrictions = (await this.signedRequestAcrossHosts(
          this.getSapiHosts(env),
          "/sapi/v1/account/apiRestrictions",
          "GET",
          apiKey,
          apiSecret,
          env
        )) as {
          enableWithdrawals?: boolean;
          enableFutures?: boolean;
        };
        if (restrictions.enableWithdrawals === true) {
          withdrawalsDisabled = false;
        }
        if (typeof restrictions.enableFutures === "boolean") {
          sapiFuturesEnabled = restrictions.enableFutures;
        }
      } catch {
        // Non-blocking: SAPI /apiRestrictions may return 403/404 if Spot/SAPI read is disabled or geo-blocked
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

    return {
      canTrade,
      balances,
      futuresAccount,
      restrictions: {
        spotEnabled: false,
        futuresEnabled,
        withdrawalsDisabled,
        permissions: ["FUTURES_USD_M"],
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
    const cleanLev = Math.min(20, Math.max(1, Math.round(leverage)));
    try {
      await this.signedRequestAcrossHosts(
        hosts,
        "/fapi/v1/marginType",
        "POST",
        apiKey,
        apiSecret,
        env,
        { symbol, marginType }
      );
    } catch (err) {
      const msg = err instanceof Error ? err.message : "";
      if (!msg.includes("-4046")) {
        throw err;
      }
    }

    const res = (await this.signedRequestAcrossHosts(
      hosts,
      "/fapi/v1/leverage",
      "POST",
      apiKey,
      apiSecret,
      env,
      { symbol, leverage: cleanLev }
    )) as { symbol?: string; leverage?: number };

    return {
      symbol: res.symbol || symbol,
      leverage: Number(res.leverage || cleanLev),
      marginType,
    };
  }

  async getFuturesOpenOrders(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol?: string
  ): Promise<BinanceOpenOrderDto[]> {
    const hosts = this.getFuturesHosts(env);
    const params: Record<string, string | number> = symbol ? { symbol } : {};
    const raw = (await this.signedRequestAcrossHosts(
      hosts,
      "/fapi/v1/openOrders",
      "GET",
      apiKey,
      apiSecret,
      env,
      params
    )) as Array<Record<string, string | number>>;
    return raw.map((o) => ({
      symbol: String(o.symbol),
      orderId: String(o.orderId),
      side: String(o.side),
      type: String(o.type),
      status: String(o.status),
      price: Number(o.price || 0),
      stopPrice: Number(o.stopPrice || 0),
      origQty: Number(o.origQty || 0),
      executedQty: Number(o.executedQty || 0),
      time: Number(o.time || 0),
    }));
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
      { symbol, limit }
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
      isBuyer: Boolean(t.buyer),
      time: Number(t.time),
    }));
  }

  private async placeBracketCloseOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    side: "BUY" | "SELL",
    type: "STOP_MARKET" | "TAKE_PROFIT_MARKET",
    stopPrice: number,
    tickSize: number
  ): Promise<string> {
    const hosts = this.getFuturesHosts(env);
    const res = (await this.signedRequestAcrossHosts(
      hosts,
      "/fapi/v1/order",
      "POST",
      apiKey,
      apiSecret,
      env,
      {
        symbol,
        side,
        type,
        stopPrice: this.roundStep(stopPrice, tickSize),
        closePosition: "true",
        workingType: "MARK_PRICE",
        priceProtect: "TRUE",
      }
    )) as { orderId?: number | string };
    return String(res.orderId || "");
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
      marginType?: "ISOLATED" | "CROSSED";
      reduceOnly?: boolean;
    }
  ): Promise<BinanceOrderResult> {
    const hosts = this.getFuturesHosts(env);
    if (opts.leverage && opts.leverage >= 1 && !opts.reduceOnly) {
      await this.setFuturesLeverageAndMargin(
        apiKey,
        apiSecret,
        env,
        opts.symbol,
        opts.leverage,
        opts.marginType || "ISOLATED"
      );
    }
    const filters = await this.getFuturesSymbolFilters(opts.symbol, env);
    const roundedQty = this.roundStep(opts.quantity, filters.stepSize);
    if (roundedQty < filters.minQty) {
      throw new Error(`Quantity ${roundedQty} below Binance Futures minQty ${filters.minQty}`);
    }

    const mappedType = opts.type === "STOP_LOSS_LIMIT" ? "STOP" : opts.type;
    const params: Record<string, string | number> = {
      symbol: opts.symbol,
      side: opts.side,
      type: mappedType,
      quantity: roundedQty,
      newOrderRespType: "RESULT",
    };
    if (opts.reduceOnly) {
      params.reduceOnly = "true";
    }
    if (mappedType === "LIMIT" || mappedType === "STOP") {
      if (!opts.price || opts.price <= 0) {
        throw new Error(`${mappedType} Futures order requires a positive limit price.`);
      }
      const roundedPrice = this.roundStep(opts.price, filters.tickSize);
      if (!opts.reduceOnly && roundedQty * roundedPrice < filters.minNotional) {
        throw new Error(
          `Futures order notional ${(roundedQty * roundedPrice).toFixed(2)} below MIN_NOTIONAL ${filters.minNotional}`
        );
      }
      params.price = roundedPrice;
      params.timeInForce = "GTC";
    }
    if (mappedType === "STOP" || mappedType === "STOP_MARKET" || mappedType === "TAKE_PROFIT_MARKET") {
      if (!opts.stopPrice || opts.stopPrice <= 0) {
        throw new Error(`${mappedType} Futures order requires a positive stopPrice.`);
      }
      params.stopPrice = this.roundStep(opts.stopPrice, filters.tickSize);
      params.workingType = "MARK_PRICE";
    }

    const res = (await this.signedRequestAcrossHosts(
      hosts,
      "/fapi/v1/order",
      "POST",
      apiKey,
      apiSecret,
      env,
      params
    )) as {
      symbol: string;
      orderId: number;
      status: string;
      type?: string;
      side?: string;
      price?: string;
      avgPrice?: string;
      origQty?: string;
      executedQty?: string;
      cumQuote?: string;
    };

    const executedQty = Number(res.executedQty || roundedQty);
    const avgFillPrice = Number(res.avgPrice || res.price || 0);
    const cumQuote = Number(res.cumQuote || executedQty * avgFillPrice);

    let stopLossOrderId: string | undefined;
    let takeProfitOrderId: string | undefined;
    const warnings: string[] = [];

    if (!opts.reduceOnly && executedQty > 0) {
      const closeSide: "BUY" | "SELL" = opts.side === "BUY" ? "SELL" : "BUY";
      if (opts.stopLoss && opts.stopLoss > 0) {
        try {
          stopLossOrderId = await this.placeBracketCloseOrder(
            apiKey,
            apiSecret,
            env,
            opts.symbol,
            closeSide,
            "STOP_MARKET",
            opts.stopLoss,
            filters.tickSize
          );
        } catch (err) {
          warnings.push(`SL bracket: ${err instanceof Error ? err.message : "rejected"}`);
        }
      }
      if (opts.takeProfit && opts.takeProfit > 0) {
        try {
          takeProfitOrderId = await this.placeBracketCloseOrder(
            apiKey,
            apiSecret,
            env,
            opts.symbol,
            closeSide,
            "TAKE_PROFIT_MARKET",
            opts.takeProfit,
            filters.tickSize
          );
        } catch (err) {
          warnings.push(`TP bracket: ${err instanceof Error ? err.message : "rejected"}`);
        }
      }
    }

    return {
      symbol: res.symbol,
      orderId: String(res.orderId),
      status: res.status || "NEW",
      type: res.type || mappedType,
      side: res.side || opts.side,
      price: Number(res.price || avgFillPrice),
      origQty: Number(res.origQty || roundedQty),
      executedQty,
      cummulativeQuoteQty: cumQuote,
      avgFillPrice,
      commissionTotal: Number((cumQuote * 0.0004).toFixed(4)),
      stopLossOrderId,
      takeProfitOrderId,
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
    const res = (await this.signedRequestAcrossHosts(
      hosts,
      "/fapi/v1/order",
      "DELETE",
      apiKey,
      apiSecret,
      env,
      { symbol, orderId }
    )) as { symbol?: string; orderId?: number; status?: string };
    return {
      symbol: res.symbol || symbol,
      orderId: String(res.orderId || orderId),
      status: res.status || "CANCELED",
    };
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
    stopLoss?: number;
    takeProfit?: number;
    warnings: string[];
  }> {
    const filters = await this.getFuturesSymbolFilters(opts.symbol, env);
    const existingOrders = await this.getFuturesOpenOrders(apiKey, apiSecret, env, opts.symbol);
    const closeSide: "BUY" | "SELL" = opts.positionSide === "SHORT" ? "BUY" : "SELL";
    const canceledOrderIds: string[] = [];
    const warnings: string[] = [];

    const updateSl = typeof opts.stopLoss === "number" && Number.isFinite(opts.stopLoss) && opts.stopLoss > 0;
    const updateTp = typeof opts.takeProfit === "number" && Number.isFinite(opts.takeProfit) && opts.takeProfit > 0;

    for (const ord of existingOrders) {
      const t = ord.type.toUpperCase();
      const isSlOrder = t === "STOP_MARKET" || t === "STOP";
      const isTpOrder = t === "TAKE_PROFIT_MARKET" || t === "TAKE_PROFIT";
      if ((updateSl && isSlOrder) || (updateTp && isTpOrder)) {
        try {
          await this.cancelFuturesOrder(apiKey, apiSecret, env, opts.symbol, ord.orderId);
          canceledOrderIds.push(ord.orderId);
        } catch (err) {
          warnings.push(`Cancel ${ord.orderId}: ${err instanceof Error ? err.message : "failed"}`);
        }
      }
    }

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
          opts.symbol,
          closeSide,
          "STOP_MARKET",
          roundedSl,
          filters.tickSize
        );
      } catch (err) {
        warnings.push(`SL replace: ${err instanceof Error ? err.message : "rejected"}`);
      }
    }

    if (updateTp && opts.takeProfit) {
      roundedTp = this.roundStep(opts.takeProfit, filters.tickSize);
      try {
        takeProfitOrderId = await this.placeBracketCloseOrder(
          apiKey,
          apiSecret,
          env,
          opts.symbol,
          closeSide,
          "TAKE_PROFIT_MARKET",
          roundedTp,
          filters.tickSize
        );
      } catch (err) {
        warnings.push(`TP replace: ${err instanceof Error ? err.message : "rejected"}`);
      }
    }

    return {
      symbol: opts.symbol,
      canceledOrderIds,
      stopLossOrderId,
      takeProfitOrderId,
      stopLoss: roundedSl,
      takeProfit: roundedTp,
      warnings,
    };
  }

  roundStep(value: number, stepSize: number): number {
    if (stepSize <= 0) return value;
    const precision = Math.max(0, Math.round(-Math.log10(stepSize)));
    const stepped = Math.floor(value / stepSize) * stepSize;
    return Number(stepped.toFixed(precision));
  }
}

export { BinanceFuturesClient as BinanceSpotClient };
