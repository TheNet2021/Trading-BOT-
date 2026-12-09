import crypto from "node:crypto";
import { OHLCVCandle } from "./technicalAnalysis";

export type BinanceEnvironment = "TESTNET" | "MAINNET";

export interface BinanceBalance {
  asset: string;
  free: number;
  locked: number;
}

export interface BinanceOrderResult {
  symbol: string;
  orderId: string;
  status: string;
  executedQty: number;
  cummulativeQuoteQty: number;
  avgFillPrice: number;
  commissionTotal: number;
}

export interface SymbolFilters {
  symbol: string;
  stepSize: number;
  minQty: number;
  tickSize: number;
  minNotional: number;
}

export interface ApiRestrictionCheck {
  spotEnabled: boolean;
  withdrawalsDisabled: boolean;
  permissions: string[];
}

export function signBinanceQuery(queryString: string, apiSecret: string): string {
  return crypto.createHmac("sha256", apiSecret).update(queryString).digest("hex");
}

// Official Binance Spot REST endpoints per https://developers.binance.com/docs/binance-spot-api-docs
export const MAINNET_TRADING_HOSTS = [
  "https://api-gcp.binance.com",
  "https://api.binance.com",
  "https://api1.binance.com",
  "https://api2.binance.com",
  "https://api3.binance.com",
  "https://api4.binance.com",
];

export const PUBLIC_MARKET_HOSTS = [
  "https://data-api.binance.vision",
  "https://api-gcp.binance.com",
  "https://api.binance.com",
  "https://api1.binance.com",
];

export const TESTNET_HOSTS = ["https://testnet.binance.vision"];

export class BinanceSpotClient {
  private usedWeight1m = 0;

  getTradingHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? TESTNET_HOSTS : MAINNET_TRADING_HOSTS;
  }

  getMarketHosts(env: BinanceEnvironment): string[] {
    return env === "TESTNET" ? TESTNET_HOSTS : PUBLIC_MARKET_HOSTS;
  }

  private async requestAcrossHosts(
    hosts: string[],
    pathAndQuery: string,
    init: RequestInit = {}
  ): Promise<unknown> {
    let lastError: Error | null = null;
    for (const base of hosts) {
      try {
        return await this.requestWithBackoff(`${base}${pathAndQuery}`, init);
      } catch (err) {
        const msg = err instanceof Error ? err.message : String(err);
        lastError = err instanceof Error ? err : new Error(msg);
        // On HTTP 451 (geo-restricted host) or 5xx/network failure, fail over to next official Binance endpoint
        if (msg.includes("(451)") || msg.includes("fetch failed") || msg.includes("(503)") || msg.includes("(502)")) {
          continue;
        }
        throw lastError;
      }
    }
    throw lastError || new Error("All Binance Spot endpoints failed (including HTTP 451 geo-restriction). Deploy backend in europe-west2/asia-southeast1.");
  }

  private async requestWithBackoff(
    url: string,
    init: RequestInit = {},
    attempt = 0
  ): Promise<unknown> {
    if (this.usedWeight1m > 1050) {
      await new Promise((r) => setTimeout(r, 1500));
    }

    const res = await fetch(url, init);
    const weightHeader = res.headers.get("x-mbx-used-weight-1m");
    if (weightHeader) {
      this.usedWeight1m = Number(weightHeader) || 0;
    }

    if ((res.status === 429 || res.status === 418) && attempt < 3) {
      const retryAfterSec = Number(res.headers.get("retry-after") || "2");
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

    if (!res.ok) {
      const errMsg =
        typeof json === "object" && json !== null && "msg" in json
          ? String((json as { msg: unknown }).msg)
          : `Binance HTTP ${res.status}`;
      throw new Error(`Binance Spot API error (${res.status}): ${errMsg}`);
    }
    return json;
  }

  private buildSignedParams(params: Record<string, string | number>, apiSecret: string): string {
    const entries = Object.entries({
      ...params,
      recvWindow: 5000,
      timestamp: Date.now(),
    });
    const qs = entries.map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`).join("&");
    const sig = signBinanceQuery(qs, apiSecret);
    return `${qs}&signature=${sig}`;
  }

  async get24hTickers(symbols: string[], env: BinanceEnvironment = "MAINNET"): Promise<Array<{
    symbol: string;
    lastPrice: number;
    priceChangePercent: number;
    quoteVolume: number;
    highPrice: number;
    lowPrice: number;
  }>> {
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
        isSpotTradingAllowed?: boolean;
        filters: Array<Record<string, string>>;
      }>;
    };
    const sym = info.symbols[0];
    if (!sym || sym.isSpotTradingAllowed === false) {
      throw new Error(`Symbol ${symbol} is not enabled for Spot trading`);
    }
    const lot = sym.filters.find((f) => f.filterType === "LOT_SIZE");
    const price = sym.filters.find((f) => f.filterType === "PRICE_FILTER");
    const notional =
      sym.filters.find((f) => f.filterType === "NOTIONAL") ||
      sym.filters.find((f) => f.filterType === "MIN_NOTIONAL");
    return {
      symbol,
      stepSize: Number(lot?.stepSize || "0.00001"),
      minQty: Number(lot?.minQty || "0.00001"),
      tickSize: Number(price?.tickSize || "0.01"),
      minNotional: Number(notional?.minNotional || "10"),
    };
  }

  async verifySpotAccountAndPermissions(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment
  ): Promise<{ balances: BinanceBalance[]; restrictions: ApiRestrictionCheck }> {
    const hosts = this.getTradingHosts(env);
    const signedAccount = this.buildSignedParams({}, apiSecret);
    const account = (await this.requestAcrossHosts(hosts, `/api/v3/account?${signedAccount}`, {
      headers: { "X-MBX-APIKEY": apiKey },
    })) as {
      canTrade: boolean;
      permissions?: string[];
      balances: Array<{ asset: string; free: string; locked: string }>;
    };

    const permissions = account.permissions || ["SPOT"];
    const spotEnabled = account.canTrade && permissions.includes("SPOT");
    let withdrawalsDisabled = true;

    if (env === "MAINNET") {
      try {
        const signedSapi = this.buildSignedParams({}, apiSecret);
        const restrictions = (await this.requestAcrossHosts(
          hosts,
          `/sapi/v1/account/apiRestrictions?${signedSapi}`,
          { headers: { "X-MBX-APIKEY": apiKey } }
        )) as { enableWithdrawals?: boolean; enableSpotAndMarginTrading?: boolean };
        if (restrictions.enableWithdrawals === true) {
          withdrawalsDisabled = false;
        }
      } catch {
        // Some restricted Spot keys omit SAPI restrictions permission; keep conservative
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
      balances,
      restrictions: {
        spotEnabled,
        withdrawalsDisabled,
        permissions,
      },
    };
  }

  async placeSpotMarketOrder(
    apiKey: string,
    apiSecret: string,
    env: BinanceEnvironment,
    symbol: string,
    side: "BUY" | "SELL",
    quantity: number
  ): Promise<BinanceOrderResult> {
    const hosts = this.getTradingHosts(env);
    const filters = await this.getSymbolFilters(symbol, env);
    const roundedQty = this.roundStep(quantity, filters.stepSize);
    if (roundedQty < filters.minQty) {
      throw new Error(`Quantity ${roundedQty} below Binance LOT_SIZE minQty ${filters.minQty}`);
    }

    const body = this.buildSignedParams(
      {
        symbol,
        side,
        type: "MARKET",
        quantity: roundedQty,
        newOrderRespType: "FULL",
      },
      apiSecret
    );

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
      executedQty: string;
      cummulativeQuoteQty: string;
      fills?: Array<{ price: string; qty: string; commission: string }>;
    };

    const executedQty = Number(res.executedQty);
    const cummulativeQuoteQty = Number(res.cummulativeQuoteQty);
    const avgFillPrice = executedQty > 0 ? cummulativeQuoteQty / executedQty : 0;
    const commissionTotal = (res.fills || []).reduce((acc, f) => acc + Number(f.commission), 0);

    return {
      symbol: res.symbol,
      orderId: String(res.orderId),
      status: res.status,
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
    const qs = this.buildSignedParams({ symbol, orderId }, apiSecret);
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
  ): Promise<void> {
    const hosts = this.getTradingHosts(env);
    const qs = this.buildSignedParams({ symbol, orderId }, apiSecret);
    await this.requestAcrossHosts(hosts, `/api/v3/order?${qs}`, {
      method: "DELETE",
      headers: { "X-MBX-APIKEY": apiKey },
    });
  }

  private roundStep(value: number, stepSize: number): number {
    if (stepSize <= 0) return value;
    const precision = Math.max(0, Math.round(-Math.log10(stepSize)));
    const stepped = Math.floor(value / stepSize) * stepSize;
    return Number(stepped.toFixed(precision));
  }
}
