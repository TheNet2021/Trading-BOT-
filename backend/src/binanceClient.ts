import { signBinanceQuery } from "./cryptoWeb";
import { fetchWithTimeout } from "./rateLimit";
import { OHLCVCandle } from "./technicalAnalysis";
import { BinanceEnvironment } from "./types";

export interface BinanceBalance {
  asset: string;
  free: number;
  locked: number;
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
  futuresEnabled?: boolean;
  withdrawalsDisabled: boolean;
  permissions: string[];
  spotRestrictionReason?: string;
}

export interface BinanceFuturesPositionDto {
  symbol: string;
  positionSide: string;
  positionAmt: number;
  entryPrice: number;
  markPrice: number;
  unrealizedProfit: number;
  leverage: number;
  marginType: string;
  isolatedMargin: number;
  notional: number;
}

export interface BinanceFuturesAccountSummary {
  environment: BinanceEnvironment;
  canTrade: boolean;
  totalWalletBalance: number;
  availableBalance: number;
  totalUnrealizedProfit: number;
  positions: BinanceFuturesPositionDto[];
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
  "https://api2.binance.com",
  "https://api3.binance.com",
  "https://api4.binance.com",
  "https://api-gcp.binance.com",
];

export const PUBLIC_MARKET_HOSTS = [
  "https://data-api.binance.vision",
  "https://api.binance.com",
  "https://api1.binance.com",
  "https://api-gcp.binance.com",
];

export const TESTNET_HOSTS = ["https://testnet.binance.vision"];

export const FUTURES_MAINNET_HOSTS = [
  "https://fapi.binance.com",
  "https://fapi.binance.me",
];

export const FUTURES_TESTNET_HOSTS = ["https://testnet.binancefuture.com"];

export class BinanceSpotClient {
  private usedWeight1m = 0;
  private serverOffsetMs: Record<BinanceEnvironment, number> = {
    MAINNET: 0,
    TESTNET: 0,
  };
  private lastTimeSyncMs: Record<BinanceEnvironment, number> = {
    MAINNET: 0,
    TESTNET: 0,
  };

  getTradingHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? TESTNET_HOSTS : MAINNET_TRADING_HOSTS;
  }

  getMarketHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? TESTNET_HOSTS : PUBLIC_MARKET_HOSTS;
  }

  getFuturesHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? FUTURES_TESTNET_HOSTS : FUTURES_MAINNET_HOSTS;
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
        "Binance returned HTTP 451 (geo-restricted location) from this Cloudflare edge region. " +
          "Public market data (data-api.binance.vision) and Spot Testnet remain available; Live Mainnet API access depends on the Cloudflare PoP region."
      );
    }
    throw lastError || new Error("All Binance Spot endpoints failed.");
  }

  private async requestWithBackoff(
    url: string,
    init: RequestInit = {},
    attempt = 0
  ): Promise<unknown> {
    if (this.usedWeight1m > 1050) {
      await new Promise((r) => setTimeout(r, 1200));
    }

    const res = await fetchWithTimeout(url, init, 12_000);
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
      throw new Error(`Binance Spot API error (${res.status}${errCode}): ${errMsg}`);
    }
    return json;
  }

  async syncServerTime(env: BinanceEnvironment): Promise<number> {
    const now = Date.now();
    if (now - this.lastTimeSyncMs[env] < 60_000) {
      return this.serverOffsetMs[env];
    }
    const hosts = env === "TESTNET" ? TESTNET_HOSTS : PUBLIC_MARKET_HOSTS;
    try {
      const t0 = Date.now();
      const res = (await this.requestAcrossHosts(hosts, "/api/v3/time")) as { serverTime?: number };
      const t1 = Date.now();
      if (typeof res.serverTime === "number" && Number.isFinite(res.serverTime)) {
        const midpoint = Math.round((t0 + t1) / 2);
        this.serverOffsetMs[env] = res.serverTime - midpoint;
        this.lastTimeSyncMs[env] = t1;
      }
    } catch {
      // Keep previous offset if /time probe fails
    }
    return this.serverOffsetMs[env];
  }

  private async buildSignedParams(
    params: Record<string, string | number>,
    apiSecret: string,
    env: BinanceEnvironment
  ): Promise<string> {
    const offset = await this.syncServerTime(env);
    const entries = Object.entries({
      ...params,
      recvWindow: 5000,
      timestamp: Date.now() + offset,
    });
    const qs = entries.map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`).join("&");
    const sig = await signBinanceQuery(qs, apiSecret);
    return `${qs}&signature=${sig}`;
  }

  async diagnoseConnectivity(env: BinanceEnvironment): Promise<BinanceDiagnosticHostResult[]> {
    const hosts = Array.from(new Set([...this.getMarketHosts(env), ...this.getTradingHosts(env)]));
    const results: BinanceDiagnosticHostResult[] = [];
    for (const host of hosts) {
      const start = Date.now();
      try {
        const res = await fetchWithTimeout(`${host}/api/v3/time`, {}, 6000);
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
              ? "HTTP 451: Binance geo-restricted this Cloudflare edge location."
              : res.ok
              ? "Reachable"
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

  async get24hTickers(
    symbols: string[],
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
    const encoded = encodeURIComponent(JSON.stringify(symbols));
    const data = (await this.requestAcrossHosts(
      this.getMarketHosts(env),
      `/api/v3/ticker/24hr?symbols=${encoded}`
    )) as Array<Record<string, string>>;
    return data.map((row) => ({
      symbol: row.symbol,
      lastPrice: Number(row.lastPrice),
      priceChangePercent: Number(row.priceChangePercent),
      quoteVolume: Number(row.quoteVolume),
      highPrice: Number(row.highPrice),
      lowPrice: Number(row.lowPrice),
    }));
  }

  async getKlines(
    symbol: string,
    interval = "1h",
    limit = 100,
    env: BinanceEnvironment = "MAINNET"
  ): Promise<OHLCVCandle[]> {
    const raw = (await this.requestAcrossHosts(
      this.getMarketHosts(env),
      `/api/v3/klines?symbol=${encodeURIComponent(symbol)}&interval=${encodeURIComponent(interval)}&limit=${limit}`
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

  async getSymbolFilters(symbol: string, env: BinanceEnvironment = "MAINNET"): Promise<SymbolFilters> {
    const info = (await this.requestAcrossHosts(
      this.getMarketHosts(env),
      `/api/v3/exchangeInfo?symbol=${encodeURIComponent(symbol)}`
    )) as {
      symbols: Array<{
        symbol: string;
        status?: string;
        baseAsset?: string;
        quoteAsset?: string;
        isSpotTradingAllowed?: boolean;
        filters: Array<Record<string, string>>;
      }>;
    };
    const sym = info.symbols?.[0];
    if (!sym || sym.isSpotTradingAllowed === false) {
      throw new Error(`Symbol ${symbol} is not enabled for Spot trading`);
    }
    const lot = sym.filters.find((f) => f.filterType === "LOT_SIZE");
    const price = sym.filters.find((f) => f.filterType === "PRICE_FILTER");
    const notional =
      sym.filters.find((f) => f.filterType === "NOTIONAL") ||
      sym.filters.find((f) => f.filterType === "MIN_NOTIONAL");
    return {
      symbol: sym.symbol,
      status: sym.status || "TRADING",
      baseAsset: sym.baseAsset || symbol.replace("USDT", ""),
      quoteAsset: sym.quoteAsset || "USDT",
      stepSize: Number(lot?.stepSize || "0.00001"),
      minQty: Number(lot?.minQty || "0.00001"),
      maxQty: Number(lot?.maxQty || "10000000"),
      tickSize: Number(price?.tickSize || "0.01"),
      minPrice: Number(price?.minPrice || "0.00000001"),
      minNotional: Number(notional?.minNotional || "10"),
    };
  }

  async verifySpotAccountAndPermissions(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment
  ): Promise<{ canTrade: boolean; balances: BinanceBalance[]; restrictions: ApiRestrictionCheck }> {
    const hosts = this.getTradingHosts(env);
    const signedAccount = await this.buildSignedParams({}, apiSecret, env);
    const account = (await this.requestAcrossHosts(hosts, `/api/v3/account?${signedAccount}`, {
      headers: { "X-MBX-APIKEY": apiKey },
    })) as {
      canTrade: boolean;
      permissions?: string[];
      balances: Array<{ asset: string; free: string; locked: string }>;
    };

    const permissions = Array.isArray(account.permissions) ? account.permissions : [];
    const hasAccountSpotPerm =
      permissions.length === 0 ||
      permissions.includes("SPOT") ||
      permissions.some((p) => p.startsWith("TRD_GRP_"));

    let withdrawalsDisabled = true;
    let sapiSpotEnabled: boolean | undefined;
    let sapiFuturesEnabled: boolean | undefined;
    let ipRestrict: boolean | undefined;
    let tradingAuthorityExpirationTime: number | undefined;

    if (env === "MAINNET") {
      try {
        const signedSapi = await this.buildSignedParams({}, apiSecret, env);
        const restrictions = (await this.requestAcrossHosts(
          hosts,
          `/sapi/v1/account/apiRestrictions?${signedSapi}`,
          { headers: { "X-MBX-APIKEY": apiKey } }
        )) as {
          enableWithdrawals?: boolean;
          enableSpotAndMarginTrading?: boolean;
          enableFutures?: boolean;
          ipRestrict?: boolean;
          tradingAuthorityExpirationTime?: number;
        };
        if (restrictions.enableWithdrawals === true) {
          withdrawalsDisabled = false;
        }
        if (typeof restrictions.enableSpotAndMarginTrading === "boolean") {
          sapiSpotEnabled = restrictions.enableSpotAndMarginTrading;
        }
        if (typeof restrictions.enableFutures === "boolean") {
          sapiFuturesEnabled = restrictions.enableFutures;
        }
        if (typeof restrictions.ipRestrict === "boolean") {
          ipRestrict = restrictions.ipRestrict;
        }
        if (typeof restrictions.tradingAuthorityExpirationTime === "number") {
          tradingAuthorityExpirationTime = restrictions.tradingAuthorityExpirationTime;
        }
      } catch {
        // Keys without SAPI restriction read access keep conservative default
      }
    }

    const canTrade = Boolean(account.canTrade);
    const spotEnabled =
      sapiSpotEnabled !== undefined
        ? sapiSpotEnabled && canTrade && hasAccountSpotPerm
        : canTrade && hasAccountSpotPerm;

    let spotRestrictionReason: string | undefined;
    if (!spotEnabled) {
      if (sapiSpotEnabled === false) {
        const expired =
          typeof tradingAuthorityExpirationTime === "number" &&
          tradingAuthorityExpirationTime > 0 &&
          tradingAuthorityExpirationTime < Date.now();
        if (ipRestrict === false || expired) {
          spotRestrictionReason =
            "Binance reports Spot Trading is inactive on this API key (Unrestricted IP Spot authority expired or disabled). Re-enable Spot or add Trusted IPs in Binance API Management.";
        } else {
          spotRestrictionReason =
            "Binance reports enableSpotAndMarginTrading=false on this API key. Open Edit Restrictions in Binance, check Spot & Margin Trading, and save.";
        }
      } else if (!canTrade) {
        spotRestrictionReason =
          "Binance account reports canTrade=false (trading is restricted or KYC verification is incomplete on this Binance account).";
      } else {
        spotRestrictionReason = `Binance account permissions (${permissions.join(", ") || "none"}) do not include SPOT trading.`;
      }
    }

    const balances = account.balances
      .map((b) => ({
        asset: b.asset,
        free: Number(b.free),
        locked: Number(b.locked),
      }))
      .filter((b) => b.free > 0 || b.locked > 0);

    return {
      canTrade,
      balances,
      restrictions: {
        spotEnabled,
        futuresEnabled: sapiFuturesEnabled === true,
        withdrawalsDisabled,
        permissions: permissions.length > 0 ? permissions : ["SPOT"],
        spotRestrictionReason,
      },
    };
  }

  async getOpenOrders(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol?: string
  ): Promise<BinanceOpenOrderDto[]> {
    const hosts = this.getTradingHosts(env);
    const params: Record<string, string | number> = symbol ? { symbol } : {};
    const qs = await this.buildSignedParams(params, apiSecret, env);
    const raw = (await this.requestAcrossHosts(hosts, `/api/v3/openOrders?${qs}`, {
      headers: { "X-MBX-APIKEY": apiKey },
    })) as Array<Record<string, string | number>>;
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

  async getMyTrades(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    limit = 40
  ): Promise<BinanceAccountTradeDto[]> {
    const hosts = this.getTradingHosts(env);
    const qs = await this.buildSignedParams({ symbol, limit }, apiSecret, env);
    const raw = (await this.requestAcrossHosts(hosts, `/api/v3/myTrades?${qs}`, {
      headers: { "X-MBX-APIKEY": apiKey },
    })) as Array<Record<string, string | number | boolean>>;
    return raw.map((t) => ({
      id: String(t.id),
      orderId: String(t.orderId),
      symbol: String(t.symbol),
      price: Number(t.price),
      qty: Number(t.qty),
      quoteQty: Number(t.quoteQty),
      commission: Number(t.commission),
      commissionAsset: String(t.commissionAsset || "USDT"),
      isBuyer: Boolean(t.isBuyer),
      time: Number(t.time),
    }));
  }

  async placeSpotOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    opts: {
      symbol: string;
      side: "BUY" | "SELL";
      type: "MARKET" | "LIMIT" | "STOP_LOSS_LIMIT";
      quantity: number;
      price?: number;
      stopPrice?: number;
    }
  ): Promise<BinanceOrderResult> {
    const hosts = this.getTradingHosts(env);
    const filters = await this.getSymbolFilters(opts.symbol, env);
    const roundedQty = this.roundStep(opts.quantity, filters.stepSize);
    if (roundedQty < filters.minQty) {
      throw new Error(`Quantity ${roundedQty} below Binance LOT_SIZE minQty ${filters.minQty}`);
    }

    const params: Record<string, string | number> = {
      symbol: opts.symbol,
      side: opts.side,
      type: opts.type,
      quantity: roundedQty,
      newOrderRespType: "FULL",
    };

    if (opts.type === "LIMIT" || opts.type === "STOP_LOSS_LIMIT") {
      if (!opts.price || opts.price <= 0) {
        throw new Error(`${opts.type} order requires a positive limit price.`);
      }
      const roundedPrice = this.roundStep(opts.price, filters.tickSize);
      if (roundedQty * roundedPrice < filters.minNotional) {
        throw new Error(
          `Order notional ${(roundedQty * roundedPrice).toFixed(2)} below Binance MIN_NOTIONAL ${filters.minNotional}`
        );
      }
      params.price = roundedPrice;
      params.timeInForce = "GTC";
    }
    if (opts.type === "STOP_LOSS_LIMIT") {
      if (!opts.stopPrice || opts.stopPrice <= 0) {
        throw new Error("STOP_LOSS_LIMIT order requires a positive stopPrice.");
      }
      params.stopPrice = this.roundStep(opts.stopPrice, filters.tickSize);
    }

    const body = await this.buildSignedParams(params, apiSecret, env);
    const res = (await this.requestAcrossHosts(hosts, `/api/v3/order`, {
      method: "POST",
      headers: {
        "X-MBX-APIKEY": apiKey,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body,
    })) as {
      symbol: string;
      orderId: number;
      status: string;
      type?: string;
      side?: string;
      price?: string;
      origQty?: string;
      executedQty: string;
      cummulativeQuoteQty: string;
      fills?: Array<{ price: string; qty: string; commission: string }>;
    };

    const executedQty = Number(res.executedQty || 0);
    const cummulativeQuoteQty = Number(res.cummulativeQuoteQty || 0);
    const avgFillPrice = executedQty > 0 ? cummulativeQuoteQty / executedQty : Number(res.price || 0);
    const commissionTotal = (res.fills || []).reduce((acc, f) => acc + Number(f.commission), 0);

    return {
      symbol: res.symbol,
      orderId: String(res.orderId),
      status: res.status,
      type: res.type || opts.type,
      side: res.side || opts.side,
      price: Number(res.price || avgFillPrice),
      origQty: Number(res.origQty || roundedQty),
      executedQty,
      cummulativeQuoteQty,
      avgFillPrice,
      commissionTotal,
    };
  }

  async verifyOrderExecution(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    orderId: string
  ): Promise<{ status: string; executedQty: number }> {
    const hosts = this.getTradingHosts(env);
    const qs = await this.buildSignedParams({ symbol, orderId }, apiSecret, env);
    const res = (await this.requestAcrossHosts(hosts, `/api/v3/order?${qs}`, {
      headers: { "X-MBX-APIKEY": apiKey },
    })) as { status: string; executedQty: string };
    return { status: res.status, executedQty: Number(res.executedQty) };
  }

  async cancelOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    orderId: string
  ): Promise<{ symbol: string; orderId: string; status: string }> {
    const hosts = this.getTradingHosts(env);
    const qs = await this.buildSignedParams({ symbol, orderId }, apiSecret, env);
    const res = (await this.requestAcrossHosts(hosts, `/api/v3/order?${qs}`, {
      method: "DELETE",
      headers: { "X-MBX-APIKEY": apiKey },
    })) as { symbol?: string; orderId?: number; status?: string };
    return {
      symbol: res.symbol || symbol,
      orderId: String(res.orderId || orderId),
      status: res.status || "CANCELED",
    };
  }

  // --- Binance USD-M Futures (fapi) Endpoints ---

  async getFutures24hTickers(
    symbols: string[],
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
    return raw
      .filter((row) => set.size === 0 || set.has(String(row.symbol || "").toUpperCase()))
      .map((row) => ({
        symbol: row.symbol,
        lastPrice: Number(row.lastPrice || 0),
        priceChangePercent: Number(row.priceChangePercent || 0),
        quoteVolume: Number(row.quoteVolume || 0),
        highPrice: Number(row.highPrice || 0),
        lowPrice: Number(row.lowPrice || 0),
      }));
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
      throw new Error(`Futures contract ${symbol} is not active for trading.`);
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
    const qs = await this.buildSignedParams({}, apiSecret, env);
    const raw = (await this.requestAcrossHosts(hosts, `/fapi/v2/account?${qs}`, {
      headers: { "X-MBX-APIKEY": apiKey },
    })) as {
      canTrade?: boolean;
      totalWalletBalance?: string;
      availableBalance?: string;
      totalUnrealizedProfit?: string;
      positions?: Array<{
        symbol: string;
        positionSide?: string;
        positionAmt: string;
        entryPrice: string;
        markPrice?: string;
        unrealizedProfit: string;
        leverage: string;
        isolated?: boolean;
        isolatedMargin?: string;
        notional?: string;
      }>;
    };

    const positions: BinanceFuturesPositionDto[] = (raw.positions || [])
      .filter((p) => Math.abs(Number(p.positionAmt || 0)) > 0)
      .map((p) => {
        const amt = Number(p.positionAmt || 0);
        const entry = Number(p.entryPrice || 0);
        const mark = Number(p.markPrice || entry);
        return {
          symbol: p.symbol,
          positionSide: p.positionSide && p.positionSide !== "BOTH" ? p.positionSide : amt >= 0 ? "LONG" : "SHORT",
          positionAmt: amt,
          entryPrice: entry,
          markPrice: mark,
          unrealizedProfit: Number(p.unrealizedProfit || 0),
          leverage: Number(p.leverage || 1),
          marginType: p.isolated ? "ISOLATED" : "CROSSED",
          isolatedMargin: Number(p.isolatedMargin || 0),
          notional: Math.abs(Number(p.notional || amt * mark)),
        };
      });

    return {
      environment: env,
      canTrade: raw.canTrade !== false,
      totalWalletBalance: Number(raw.totalWalletBalance || 0),
      availableBalance: Number(raw.availableBalance || 0),
      totalUnrealizedProfit: Number(raw.totalUnrealizedProfit || 0),
      positions,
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
      const marginBody = await this.buildSignedParams({ symbol, marginType }, apiSecret, env);
      await this.requestAcrossHosts(hosts, `/fapi/v1/marginType`, {
        method: "POST",
        headers: {
          "X-MBX-APIKEY": apiKey,
          "Content-Type": "application/x-www-form-urlencoded",
        },
        body: marginBody,
      });
    } catch (err) {
      const msg = err instanceof Error ? err.message : "";
      // -4046: "No need to change margin type" (already set to requested marginType)
      if (!msg.includes("-4046")) {
        throw err;
      }
    }

    const levBody = await this.buildSignedParams({ symbol, leverage: cleanLev }, apiSecret, env);
    const res = (await this.requestAcrossHosts(hosts, `/fapi/v1/leverage`, {
      method: "POST",
      headers: {
        "X-MBX-APIKEY": apiKey,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body: levBody,
    })) as { symbol?: string; leverage?: number };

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
    const qs = await this.buildSignedParams(params, apiSecret, env);
    const raw = (await this.requestAcrossHosts(hosts, `/fapi/v1/openOrders?${qs}`, {
      headers: { "X-MBX-APIKEY": apiKey },
    })) as Array<Record<string, string | number>>;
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
    const qs = await this.buildSignedParams({ symbol, limit }, apiSecret, env);
    const raw = (await this.requestAcrossHosts(hosts, `/fapi/v1/userTrades?${qs}`, {
      headers: { "X-MBX-APIKEY": apiKey },
    })) as Array<Record<string, string | number | boolean>>;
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

  async placeFuturesOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    opts: {
      symbol: string;
      side: "BUY" | "SELL";
      type: "MARKET" | "LIMIT" | "STOP_LOSS_LIMIT" | "STOP";
      quantity: number;
      price?: number;
      stopPrice?: number;
      leverage?: number;
      marginType?: "ISOLATED" | "CROSSED";
      reduceOnly?: boolean;
    }
  ): Promise<BinanceOrderResult> {
    const hosts = this.getFuturesHosts(env);
    if (opts.leverage && opts.leverage >= 1) {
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
      if (roundedQty * roundedPrice < filters.minNotional) {
        throw new Error(
          `Futures order notional ${(roundedQty * roundedPrice).toFixed(2)} below MIN_NOTIONAL ${filters.minNotional}`
        );
      }
      params.price = roundedPrice;
      params.timeInForce = "GTC";
    }
    if (mappedType === "STOP") {
      if (!opts.stopPrice || opts.stopPrice <= 0) {
        throw new Error("STOP Futures order requires a positive stopPrice.");
      }
      params.stopPrice = this.roundStep(opts.stopPrice, filters.tickSize);
    }

    const body = await this.buildSignedParams(params, apiSecret, env);
    const res = (await this.requestAcrossHosts(hosts, `/fapi/v1/order`, {
      method: "POST",
      headers: {
        "X-MBX-APIKEY": apiKey,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body,
    })) as {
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
    const qs = await this.buildSignedParams({ symbol, orderId }, apiSecret, env);
    const res = (await this.requestAcrossHosts(hosts, `/fapi/v1/order?${qs}`, {
      method: "DELETE",
      headers: { "X-MBX-APIKEY": apiKey },
    })) as { symbol?: string; orderId?: number; status?: string };
    return {
      symbol: res.symbol || symbol,
      orderId: String(res.orderId || orderId),
      status: res.status || "CANCELED",
    };
  }

  roundStep(value: number, stepSize: number): number {
    if (stepSize <= 0) return value;
    const precision = Math.max(0, Math.round(-Math.log10(stepSize)));
    const stepped = Math.floor(value / stepSize) * stepSize;
    return Number(stepped.toFixed(precision));
  }
}
