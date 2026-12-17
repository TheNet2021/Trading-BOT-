import {
  AppMode,
  Candle,
  DiagnosticCheck,
  FuturesAssetBalance,
  LivePosition,
  MarketTicker,
  MarketTrade,
  OrderBookLevel,
  SymbolFilter,
} from '../types/trading';

function getApiEnv(mode: AppMode): 'LIVE' | 'TESTNET' {
  return mode === 'TESTNET' ? 'TESTNET' : 'LIVE';
}

async function apiFetch<T = any>(
  url: string,
  options: RequestInit = {},
  workerConfig?: { workerUrl?: string; workerToken?: string }
): Promise<T> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...((options.headers as Record<string, string>) || {}),
  };
  if (workerConfig?.workerUrl?.trim()) {
    headers['x-worker-url'] = workerConfig.workerUrl.trim();
  }
  if (workerConfig?.workerToken?.trim()) {
    headers['x-worker-token'] = workerConfig.workerToken.trim();
  }
  const res = await fetch(url, { ...options, headers });
  const data = await res.json();
  if (!res.ok || data?.ok === false) {
    throw new Error(data?.error || data?.message || `Request failed (${res.status})`);
  }
  return data as T;
}

export const apiClient = {
  async checkHealth(workerUrl?: string, workerToken?: string) {
    return apiFetch('/api/health', { method: 'GET' }, { workerUrl, workerToken });
  },

  async fetchTickers(mode: AppMode): Promise<{ source: string; tickers: MarketTicker[] }> {
    const env = getApiEnv(mode);
    return apiFetch(`/api/markets/tickers?env=${env}`);
  },

  async fetchKlines(symbol: string, interval: string, limit = 180, mode: AppMode = 'PAPER'): Promise<Candle[]> {
    const env = getApiEnv(mode);
    const res = await apiFetch<{ candles: Candle[] }>(
      `/api/markets/klines?symbol=${encodeURIComponent(symbol)}&interval=${encodeURIComponent(interval)}&limit=${limit}&env=${env}`
    );
    return res.candles || [];
  },

  async fetchDepth(
    symbol: string,
    mode: AppMode = 'PAPER'
  ): Promise<{ bids: OrderBookLevel[]; asks: OrderBookLevel[] }> {
    const env = getApiEnv(mode);
    return apiFetch(`/api/markets/depth?symbol=${encodeURIComponent(symbol)}&limit=16&env=${env}`);
  },

  async fetchTrades(symbol: string, mode: AppMode = 'PAPER'): Promise<MarketTrade[]> {
    const env = getApiEnv(mode);
    const res = await apiFetch<{ trades: MarketTrade[] }>(
      `/api/markets/trades?symbol=${encodeURIComponent(symbol)}&limit=24&env=${env}`
    );
    return res.trades || [];
  },

  async fetchExchangeFilters(mode: AppMode = 'PAPER'): Promise<Record<string, SymbolFilter>> {
    const env = getApiEnv(mode);
    const res = await apiFetch<{ filters: Record<string, SymbolFilter> }>(`/api/markets/exchangeInfo?env=${env}`);
    return res.filters || {};
  },

  async getBinanceStatus(): Promise<{
    live: { connected: boolean; maskedKey?: string; savedAt?: number };
    testnet: { connected: boolean; maskedKey?: string; savedAt?: number };
  }> {
    return apiFetch('/api/binance/status');
  },

  async connectBinance(apiKey: string, apiSecret: string, environment: 'LIVE' | 'TESTNET') {
    return apiFetch('/api/binance/connect', {
      method: 'POST',
      body: JSON.stringify({ apiKey, apiSecret, environment }),
    });
  },

  async disconnectBinance(environment?: 'LIVE' | 'TESTNET') {
    return apiFetch('/api/binance/disconnect', {
      method: 'POST',
      body: JSON.stringify({ environment }),
    });
  },

  async getBinanceAccount(environment: 'LIVE' | 'TESTNET'): Promise<{
    totalWalletBalance: number;
    availableBalance: number;
    totalUnrealizedProfit: number;
    assets: FuturesAssetBalance[];
    positions: LivePosition[];
  }> {
    return apiFetch(`/api/binance/account?env=${environment}`);
  },

  async getBinanceOpenOrders(environment: 'LIVE' | 'TESTNET', symbol?: string) {
    const qs = symbol ? `&symbol=${encodeURIComponent(symbol)}` : '';
    return apiFetch<{ orders: any[] }>(`/api/binance/orders?env=${environment}${qs}`);
  },

  async placeBinanceOrder(payload: {
    symbol: string;
    side: 'BUY' | 'SELL';
    type: 'MARKET' | 'LIMIT' | 'STOP' | 'STOP_MARKET';
    quantity: number;
    price?: number;
    stopPrice?: number;
    reduceOnly?: boolean;
    stopLoss?: number;
    takeProfit?: number;
    leverage?: number;
    marginType?: 'ISOLATED' | 'CROSSED';
    environment: 'LIVE' | 'TESTNET';
  }) {
    return apiFetch('/api/binance/order', {
      method: 'POST',
      body: JSON.stringify(payload),
    });
  },

  async cancelBinanceOrder(symbol: string, orderId: string, environment: 'LIVE' | 'TESTNET') {
    return apiFetch('/api/binance/order', {
      method: 'DELETE',
      body: JSON.stringify({ symbol, orderId, environment }),
    });
  },

  async closeBinancePosition(symbol: string, side: 'LONG' | 'SHORT', quantity: number, environment: 'LIVE' | 'TESTNET') {
    return apiFetch('/api/binance/close-position', {
      method: 'POST',
      body: JSON.stringify({ symbol, side, quantity, environment }),
    });
  },

  async updateBinanceProtection(
    symbol: string,
    side: 'LONG' | 'SHORT',
    stopLoss: number,
    takeProfit: number,
    environment: 'LIVE' | 'TESTNET'
  ) {
    return apiFetch('/api/binance/update-protection', {
      method: 'POST',
      body: JSON.stringify({ symbol, side, stopLoss, takeProfit, environment }),
    });
  },

  async runBinanceDiagnostics(environment: 'LIVE' | 'TESTNET'): Promise<{ checks: DiagnosticCheck[] }> {
    return apiFetch('/api/binance/diagnostics', {
      method: 'POST',
      body: JSON.stringify({ environment }),
    });
  },

  async testGeminiConnection(model?: string, workerUrl?: string, workerToken?: string) {
    return apiFetch(
      '/api/ai/test-connection',
      {
        method: 'POST',
        body: JSON.stringify({ model }),
      },
      { workerUrl, workerToken }
    );
  },

  async analyzeMarketsWithAi(
    payload: {
      candidates: any[];
      accountState: any;
      riskConfig: any;
      autonomyMode: string;
      activeStrategy: any;
      model?: string;
    },
    workerUrl?: string,
    workerToken?: string
  ) {
    return apiFetch(
      '/api/ai/analyze-now',
      {
        method: 'POST',
        body: JSON.stringify(payload),
      },
      { workerUrl, workerToken }
    );
  },

  async analyzeChartVision(
    payload: {
      imageBase64: string;
      mimeType: string;
      symbol: string;
      timeframe: string;
      accountEquity: number;
      model?: string;
    },
    workerUrl?: string,
    workerToken?: string
  ) {
    return apiFetch(
      '/api/ai/vision',
      {
        method: 'POST',
        body: JSON.stringify(payload),
      },
      { workerUrl, workerToken }
    );
  },

  async chatWithAi(
    payload: {
      message: string;
      history: Array<{ role: string; content: string }>;
      marketContext: any;
      model?: string;
    },
    workerUrl?: string,
    workerToken?: string
  ) {
    return apiFetch<{ reply: string; modelUsed: string }>(
      '/api/ai/chat',
      {
        method: 'POST',
        body: JSON.stringify(payload),
      },
      { workerUrl, workerToken }
    );
  },
};
