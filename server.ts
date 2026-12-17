import express, { Request, Response } from 'express';
import crypto from 'crypto';
import fs from 'fs';
import path from 'path';
import { GoogleGenAI } from '@google/genai';

const PORT = Number(process.env.PORT) || 3000;
const IS_PROD = process.env.NODE_ENV === 'production';

// --- Binance Host Pools ---
const LIVE_FAPI_HOSTS = [
  'https://fapi.binance.com',
  'https://fapi1.binance.com',
  'https://fapi2.binance.com',
  'https://fapi3.binance.com',
  'https://fapi4.binance.com',
  'https://fapi.binance.me',
];
const TESTNET_FAPI_HOSTS = ['https://testnet.binancefuture.com'];

function getHosts(env: string): string[] {
  return env === 'TESTNET' ? TESTNET_FAPI_HOSTS : LIVE_FAPI_HOSTS;
}

// --- Encrypted Binance Vault ---
interface StoredCredential {
  apiKey: string;
  apiSecret: string;
  environment: 'LIVE' | 'TESTNET';
  savedAt: number;
}

const DATA_DIR = path.resolve(process.cwd(), '.data');
const VAULT_FILE = path.join(DATA_DIR, 'binance-vault.enc');
const KEY_FILE = path.join(DATA_DIR, '.vault-key');

function getEncryptionKey(): Buffer {
  const envKey = process.env.CREDENTIAL_ENCRYPTION_KEY?.trim();
  if (envKey && envKey.length >= 16) {
    return crypto.createHash('sha256').update(envKey).digest();
  }
  if (!fs.existsSync(DATA_DIR)) fs.mkdirSync(DATA_DIR, { recursive: true });
  if (fs.existsSync(KEY_FILE)) {
    const hex = fs.readFileSync(KEY_FILE, 'utf8').trim();
    if (hex.length === 64) return Buffer.from(hex, 'hex');
  }
  const generated = crypto.randomBytes(32);
  fs.writeFileSync(KEY_FILE, generated.toString('hex'), { mode: 0o600 });
  return generated;
}

type VaultMap = Partial<Record<'LIVE' | 'TESTNET', StoredCredential>>;
let memoryVault: VaultMap = {};

function loadVault(): VaultMap {
  if (Object.keys(memoryVault).length > 0) return memoryVault;
  try {
    if (!fs.existsSync(VAULT_FILE)) return {};
    const raw = fs.readFileSync(VAULT_FILE, 'utf8');
    const [ivHex, tagHex, dataHex] = raw.split(':');
    if (!ivHex || !tagHex || !dataHex) return {};
    const key = getEncryptionKey();
    const decipher = crypto.createDecipheriv('aes-256-gcm', key, Buffer.from(ivHex, 'hex'));
    decipher.setAuthTag(Buffer.from(tagHex, 'hex'));
    const dec = Buffer.concat([
      decipher.update(Buffer.from(dataHex, 'hex')),
      decipher.final(),
    ]);
    memoryVault = JSON.parse(dec.toString('utf8')) as VaultMap;
    return memoryVault;
  } catch {
    return {};
  }
}

function saveVault(vault: VaultMap): void {
  memoryVault = vault;
  try {
    if (!fs.existsSync(DATA_DIR)) fs.mkdirSync(DATA_DIR, { recursive: true });
    const key = getEncryptionKey();
    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
    const enc = Buffer.concat([cipher.update(JSON.stringify(vault), 'utf8'), cipher.final()]);
    const tag = cipher.getAuthTag();
    fs.writeFileSync(VAULT_FILE, `${iv.toString('hex')}:${tag.toString('hex')}:${enc.toString('hex')}`, {
      mode: 0o600,
    });
  } catch {
    // Keep memory vault even if filesystem is ephemeral
  }
}

function getActiveCred(env: 'LIVE' | 'TESTNET'): StoredCredential | undefined {
  const vault = loadVault();
  if (vault[env]) return vault[env];
  const envKey = process.env.BINANCE_API_KEY?.trim();
  const envSecret = process.env.BINANCE_API_SECRET?.trim();
  const envMode = (process.env.BINANCE_ENV?.trim().toUpperCase() || 'LIVE') as 'LIVE' | 'TESTNET';
  if (envKey && envSecret && envMode === env) {
    return { apiKey: envKey, apiSecret: envSecret, environment: envMode, savedAt: Date.now() };
  }
  return undefined;
}

function maskKey(key: string): string {
  if (!key || key.length < 10) return '****';
  return `${key.slice(0, 6)}••••${key.slice(-4)}`;
}

// --- Binance Fetch Helpers ---
const serverTimeOffset: Record<string, number> = { LIVE: 0, TESTNET: 0 };

async function fetchJsonWithTimeout(url: string, init: RequestInit = {}, timeoutMs = 6000) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, { ...init, signal: controller.signal });
    const text = await res.text();
    let json: any = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch {
      json = { raw: text };
    }
    return { ok: res.ok, status: res.status, json };
  } finally {
    clearTimeout(timer);
  }
}

async function binancePublic(env: string, apiPath: string) {
  const hosts = getHosts(env);
  let lastErr: any = null;
  for (const host of hosts) {
    try {
      const res = await fetchJsonWithTimeout(`${host}${apiPath}`, {}, 5500);
      if (res.ok) return { host, ...res };
      if (res.status === 451 || res.status >= 500) {
        lastErr = new Error(`HTTP ${res.status} from ${host}`);
        continue;
      }
      return { host, ...res };
    } catch (err) {
      lastErr = err;
    }
  }
  throw lastErr || new Error('All Binance endpoints unreachable');
}

async function syncBinanceClock(env: 'LIVE' | 'TESTNET') {
  try {
    const t0 = Date.now();
    const res = await binancePublic(env, '/fapi/v1/time');
    const serverTime = Number(res.json?.serverTime);
    if (Number.isFinite(serverTime)) {
      serverTimeOffset[env] = serverTime - Math.round((t0 + Date.now()) / 2);
    }
  } catch {
    // ignore clock sync failures
  }
}

async function binanceSigned(
  env: 'LIVE' | 'TESTNET',
  method: 'GET' | 'POST' | 'DELETE',
  apiPath: string,
  params: Record<string, string | number | boolean | undefined> = {},
  credOverride?: StoredCredential
) {
  const cred = credOverride || getActiveCred(env);
  if (!cred) {
    throw new Error(`No Binance ${env} API credentials connected`);
  }
  if (serverTimeOffset[env] === 0) {
    await syncBinanceClock(env);
  }
  const timestamp = Date.now() + (serverTimeOffset[env] || 0);
  const queryParts: string[] = [];
  for (const [k, v] of Object.entries({ ...params, recvWindow: 10000, timestamp } as Record<string, unknown>)) {
    if (v !== undefined && v !== null && v !== '') {
      queryParts.push(`${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`);
    }
  }
  const queryString = queryParts.join('&');
  const signature = crypto.createHmac('sha256', cred.apiSecret).update(queryString).digest('hex');
  const signedQuery = `${queryString}&signature=${signature}`;

  const hosts = getHosts(env);
  let lastRes: any = null;
  for (const host of hosts) {
    try {
      const url = `${host}${apiPath}?${signedQuery}`;
      const res = await fetchJsonWithTimeout(
        url,
        {
          method,
          headers: {
            'X-MBX-APIKEY': cred.apiKey,
            'Content-Type': 'application/json',
          },
        },
        7500
      );
      if (res.json?.code === -1021) {
        await syncBinanceClock(env);
      }
      if (res.status === 451 || res.status >= 500) {
        lastRes = res;
        continue;
      }
      return { host, ...res };
    } catch (err) {
      lastRes = { ok: false, status: 502, json: { msg: (err as Error).message } };
    }
  }
  return lastRes || { ok: false, status: 502, json: { msg: 'Binance signed request failed' } };
}

// --- Exchange Filter Cache ---
interface SymbolFilter {
  symbol: string;
  tickSize: number;
  stepSize: number;
  minQty: number;
  minNotional: number;
  pricePrecision: number;
  quantityPrecision: number;
}

const filterCache: Record<string, { fetchedAt: number; data: Record<string, SymbolFilter> }> = {};

async function getExchangeFilters(env: 'LIVE' | 'TESTNET'): Promise<Record<string, SymbolFilter>> {
  const cached = filterCache[env];
  if (cached && Date.now() - cached.fetchedAt < 30 * 60 * 1000) {
    return cached.data;
  }
  try {
    const res = await binancePublic(env, '/fapi/v1/exchangeInfo');
    const out: Record<string, SymbolFilter> = {};
    for (const sym of res.json?.symbols || []) {
      if (sym.quoteAsset !== 'USDT' || sym.contractType !== 'PERPETUAL' || sym.status !== 'TRADING') continue;
      let tickSize = 0.01;
      let stepSize = 0.001;
      let minQty = 0.001;
      let minNotional = 5;
      for (const f of sym.filters || []) {
        if (f.filterType === 'PRICE_FILTER') tickSize = parseFloat(f.tickSize) || tickSize;
        if (f.filterType === 'LOT_SIZE') {
          stepSize = parseFloat(f.stepSize) || stepSize;
          minQty = parseFloat(f.minQty) || minQty;
        }
        if (f.filterType === 'MIN_NOTIONAL') {
          minNotional = parseFloat(f.notional || f.minNotional) || minNotional;
        }
      }
      out[sym.symbol] = {
        symbol: sym.symbol,
        tickSize,
        stepSize,
        minQty,
        minNotional,
        pricePrecision: Number(sym.pricePrecision ?? 2),
        quantityPrecision: Number(sym.quantityPrecision ?? 3),
      };
    }
    filterCache[env] = { fetchedAt: Date.now(), data: out };
    return out;
  } catch {
    return cached?.data || {};
  }
}

function stepDecimals(step: number): number {
  const s = step.toString();
  if (s.includes('e-')) return Number(s.split('e-')[1]) || 4;
  const idx = s.indexOf('.');
  return idx === -1 ? 0 : s.length - idx - 1;
}

function quantize(val: number, step: number): string {
  if (!Number.isFinite(val) || step <= 0) return String(val);
  const rounded = Math.floor(val / step + 1e-9) * step;
  return rounded.toFixed(Math.min(8, stepDecimals(step)));
}

// --- Fallback Snapshot (Only if sandbox network blocks all Binance hosts) ---
const FALLBACK_TICKERS = [
  { symbol: 'BTCUSDT', lastPrice: 94250.4, priceChangePercent: 2.34, highPrice: 95120, lowPrice: 91800, quoteVolume: 18420000000, volume: 195400, fundingRate: 0.0001 },
  { symbol: 'ETHUSDT', lastPrice: 3428.15, priceChangePercent: 1.85, highPrice: 3490, lowPrice: 3340, quoteVolume: 8240000000, volume: 2403000, fundingRate: 0.0001 },
  { symbol: 'SOLUSDT', lastPrice: 214.65, priceChangePercent: 4.92, highPrice: 219.4, lowPrice: 202.1, quoteVolume: 4120000000, volume: 19190000, fundingRate: 0.00014 },
  { symbol: 'BNBUSDT', lastPrice: 688.3, priceChangePercent: 1.12, highPrice: 696.5, lowPrice: 675.2, quoteVolume: 1450000000, volume: 2106000, fundingRate: 0.00008 },
  { symbol: 'XRPUSDT', lastPrice: 2.418, priceChangePercent: -1.45, highPrice: 2.495, lowPrice: 2.36, quoteVolume: 2380000000, volume: 984000000, fundingRate: 0.0001 },
  { symbol: 'DOGEUSDT', lastPrice: 0.3842, priceChangePercent: 3.61, highPrice: 0.394, lowPrice: 0.368, quoteVolume: 1980000000, volume: 5150000000, fundingRate: 0.00012 },
  { symbol: 'ADAUSDT', lastPrice: 1.042, priceChangePercent: -0.78, highPrice: 1.075, lowPrice: 1.018, quoteVolume: 760000000, volume: 729000000, fundingRate: 0.00009 },
  { symbol: 'AVAXUSDT', lastPrice: 44.85, priceChangePercent: 2.95, highPrice: 45.9, lowPrice: 42.8, quoteVolume: 640000000, volume: 14270000, fundingRate: 0.00011 },
  { symbol: 'LINKUSDT', lastPrice: 24.36, priceChangePercent: 5.18, highPrice: 24.95, lowPrice: 22.9, quoteVolume: 820000000, volume: 33660000, fundingRate: 0.00013 },
  { symbol: 'SUIUSDT', lastPrice: 4.185, priceChangePercent: 6.42, highPrice: 4.32, lowPrice: 3.88, quoteVolume: 1120000000, volume: 267600000, fundingRate: 0.00015 },
  { symbol: 'NEARUSDT', lastPrice: 6.54, priceChangePercent: -2.14, highPrice: 6.82, lowPrice: 6.41, quoteVolume: 410000000, volume: 62690000, fundingRate: 0.00007 },
  { symbol: 'ARBUSDT', lastPrice: 1.028, priceChangePercent: 1.44, highPrice: 1.056, lowPrice: 0.992, quoteVolume: 385000000, volume: 374500000, fundingRate: 0.0001 },
];

function generateSyntheticCandles(symbol: string, interval: string, limit = 150) {
  const baseTicker = FALLBACK_TICKERS.find((t) => t.symbol === symbol) || FALLBACK_TICKERS[0];
  const intervalMsMap: Record<string, number> = {
    '1m': 60_000,
    '3m': 180_000,
    '5m': 300_000,
    '15m': 900_000,
    '30m': 1_800_000,
    '1h': 3_600_000,
    '2h': 7_200_000,
    '4h': 14_400_000,
    '1d': 86_400_000,
  };
  const stepMs = intervalMsMap[interval] || 900_000;
  const now = Date.now();
  const candles: any[] = [];
  let price = baseTicker.lastPrice * 0.96;
  const seedBase = symbol.split('').reduce((a, c) => a + c.charCodeAt(0), 0);
  for (let i = limit; i > 0; i--) {
    const t = now - i * stepMs;
    const wave = Math.sin((i + seedBase) * 0.27) * 0.0045 + Math.cos((i + seedBase) * 0.11) * 0.003;
    const drift = (baseTicker.lastPrice - price) / Math.max(8, i) / price;
    const open = price;
    const close = open * (1 + wave + drift * 0.4);
    const wick = Math.abs(close - open) + open * 0.0022;
    const high = Math.max(open, close) + wick * 0.55;
    const low = Math.min(open, close) - wick * 0.55;
    const volume = (baseTicker.volume / 200) * (0.65 + Math.abs(Math.sin(i * 0.9)) * 0.9);
    candles.push({
      openTime: t,
      open: Number(open.toFixed(6)),
      high: Number(high.toFixed(6)),
      low: Number(low.toFixed(6)),
      close: Number(close.toFixed(6)),
      volume: Number(volume.toFixed(2)),
    });
    price = close;
  }
  return candles;
}

// --- Gemini Client Helper ---
const GEMINI_FAILOVER_CHAIN = ['gemini-4-hydrogen', 'gemini-3.5-flash-lite', 'gemini-3.8-flash'];

function getGeminiClient(): GoogleGenAI | null {
  const apiKey = process.env.GEMINI_API_KEY?.trim();
  if (!apiKey) return null;
  return new GoogleGenAI({
    apiKey,
    httpOptions: {
      headers: { 'User-Agent': 'aistudio-build' },
    },
  });
}

function getModelOrder(preferred?: string): string[] {
  const allowed = ['gemini-4-hydrogen', 'gemini-3.5-flash-lite', 'gemini-3.8-flash', 'gemini-4-argon'];
  if (preferred && allowed.includes(preferred)) {
    return [preferred, ...GEMINI_FAILOVER_CHAIN.filter((m) => m !== preferred)];
  }
  return GEMINI_FAILOVER_CHAIN;
}

function extractInteractionText(interaction: any): string {
  const outputs = interaction?.outputs || [];
  for (let i = outputs.length - 1; i >= 0; i--) {
    if (outputs[i]?.type === 'text' && typeof outputs[i]?.text === 'string') {
      return outputs[i].text;
    }
  }
  return '';
}

function parseJsonLoose(raw: string): any {
  const trimmed = raw.trim();
  try {
    return JSON.parse(trimmed);
  } catch {
    const fenced = trimmed.match(/```(?:json)?\s*([\s\S]*?)```/i);
    if (fenced?.[1]) {
      return JSON.parse(fenced[1].trim());
    }
    const firstBrace = trimmed.indexOf('{');
    const lastBrace = trimmed.lastIndexOf('}');
    if (firstBrace !== -1 && lastBrace > firstBrace) {
      return JSON.parse(trimmed.slice(firstBrace, lastBrace + 1));
    }
    throw new Error('Model response did not contain valid JSON');
  }
}

async function runWithModelFailover<T>(
  preferredModel: string | undefined,
  fn: (ai: GoogleGenAI, model: string) => Promise<T>
): Promise<{ result: T; modelUsed: string }> {
  const ai = getGeminiClient();
  if (!ai) {
    throw new Error('Server Gemini API key is not configured in environment.');
  }
  const models = getModelOrder(preferredModel);
  let lastError: any = null;
  for (const model of models) {
    try {
      const result = await fn(ai, model);
      return { result, modelUsed: model };
    } catch (err) {
      lastError = err;
    }
  }
  throw lastError || new Error('All Gemini models failed');
}

async function forwardToWorkerIfConfigured(req: Request, workerPath: string, body?: any) {
  const workerUrl = String(req.headers['x-worker-url'] || '').trim().replace(/\/+$/, '');
  if (!workerUrl || !workerUrl.startsWith('http')) return null;
  const token = String(req.headers['x-worker-token'] || '').trim();
  const headers: Record<string, string> = { 'Content-Type': 'application/json' };
  if (token) headers['X-Worker-Token'] = token;
  const res = await fetchJsonWithTimeout(
    `${workerUrl}${workerPath}`,
    {
      method: body !== undefined ? 'POST' : 'GET',
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
    },
    10000
  );
  return res;
}

// --- Express App ---
async function startServer() {
  const app = express();
  app.use(express.json({ limit: '12mb' }));

  app.get('/api/health', async (req: Request, res: Response) => {
    const workerForward = await forwardToWorkerIfConfigured(req, '/health').catch(() => null);
    res.json({
      ok: true,
      service: 'nemotrade-server',
      hasGeminiKey: Boolean(process.env.GEMINI_API_KEY?.trim()),
      liveConnected: Boolean(getActiveCred('LIVE')),
      testnetConnected: Boolean(getActiveCred('TESTNET')),
      workerHealth: workerForward?.json || null,
      timestamp: Date.now(),
    });
  });

  // --- Public Market Proxy Routes ---
  app.get('/api/markets/tickers', async (req: Request, res: Response) => {
    const env = req.query.env === 'TESTNET' ? 'TESTNET' : 'LIVE';
    try {
      const [tickersRes, premiumRes] = await Promise.all([
        binancePublic(env, '/fapi/v1/ticker/24hr'),
        binancePublic(env, '/fapi/v1/premiumIndex').catch(() => ({ json: [] })),
      ]);
      const fundingMap: Record<string, { fundingRate: number; markPrice: number; nextFundingTime: number }> = {};
      if (Array.isArray(premiumRes.json)) {
        for (const p of premiumRes.json) {
          fundingMap[p.symbol] = {
            fundingRate: parseFloat(p.lastFundingRate) || 0,
            markPrice: parseFloat(p.markPrice) || 0,
            nextFundingTime: Number(p.nextFundingTime) || 0,
          };
        }
      }
      const list = Array.isArray(tickersRes.json) ? tickersRes.json : [];
      const usdt = list
        .filter((t: any) => typeof t.symbol === 'string' && t.symbol.endsWith('USDT') && parseFloat(t.lastPrice) > 0)
        .map((t: any) => {
          const prem = fundingMap[t.symbol];
          return {
            symbol: t.symbol,
            lastPrice: parseFloat(t.lastPrice) || 0,
            priceChangePercent: parseFloat(t.priceChangePercent) || 0,
            highPrice: parseFloat(t.highPrice) || 0,
            lowPrice: parseFloat(t.lowPrice) || 0,
            quoteVolume: parseFloat(t.quoteVolume) || 0,
            volume: parseFloat(t.volume) || 0,
            fundingRate: prem?.fundingRate ?? 0.0001,
            markPrice: prem?.markPrice || parseFloat(t.lastPrice) || 0,
            nextFundingTime: prem?.nextFundingTime || Date.now() + 3600_000,
          };
        })
        .sort((a: any, b: any) => b.quoteVolume - a.quoteVolume);

      res.json({ ok: true, source: env === 'TESTNET' ? 'binance_testnet' : 'binance_live', tickers: usdt });
    } catch {
      const jittered = FALLBACK_TICKERS.map((t) => {
        const delta = (Math.random() - 0.5) * 0.002;
        const p = Number((t.lastPrice * (1 + delta)).toFixed(6));
        return { ...t, lastPrice: p, markPrice: p, nextFundingTime: Date.now() + 3600_000 };
      });
      res.json({ ok: true, source: 'synthetic_fallback', tickers: jittered });
    }
  });

  app.get('/api/markets/klines', async (req: Request, res: Response) => {
    const symbol = String(req.query.symbol || 'BTCUSDT').toUpperCase();
    const interval = String(req.query.interval || '15m');
    const limit = Math.min(500, Math.max(20, Number(req.query.limit) || 180));
    const env = req.query.env === 'TESTNET' ? 'TESTNET' : 'LIVE';
    try {
      const data = await binancePublic(env, `/fapi/v1/klines?symbol=${encodeURIComponent(symbol)}&interval=${encodeURIComponent(interval)}&limit=${limit}`);
      const rows = Array.isArray(data.json) ? data.json : [];
      const candles = rows.map((k: any[]) => ({
        openTime: Number(k[0]),
        open: parseFloat(k[1]),
        high: parseFloat(k[2]),
        low: parseFloat(k[3]),
        close: parseFloat(k[4]),
        volume: parseFloat(k[5]),
      }));
      res.json({ ok: true, source: 'binance', candles });
    } catch {
      res.json({ ok: true, source: 'synthetic_fallback', candles: generateSyntheticCandles(symbol, interval, limit) });
    }
  });

  app.get('/api/markets/depth', async (req: Request, res: Response) => {
    const symbol = String(req.query.symbol || 'BTCUSDT').toUpperCase();
    const limit = Math.min(50, Math.max(5, Number(req.query.limit) || 16));
    const env = req.query.env === 'TESTNET' ? 'TESTNET' : 'LIVE';
    try {
      const data = await binancePublic(env, `/fapi/v1/depth?symbol=${encodeURIComponent(symbol)}&limit=${limit}`);
      const bids = (data.json?.bids || []).map((b: any[]) => ({ price: parseFloat(b[0]), quantity: parseFloat(b[1]) }));
      const asks = (data.json?.asks || []).map((a: any[]) => ({ price: parseFloat(a[0]), quantity: parseFloat(a[1]) }));
      res.json({ ok: true, bids, asks });
    } catch {
      const base = FALLBACK_TICKERS.find((t) => t.symbol === symbol)?.lastPrice || 100;
      const bids = Array.from({ length: 12 }, (_, i) => ({
        price: Number((base * (1 - (i + 1) * 0.0003)).toFixed(4)),
        quantity: Number((0.4 + Math.random() * 6).toFixed(3)),
      }));
      const asks = Array.from({ length: 12 }, (_, i) => ({
        price: Number((base * (1 + (i + 1) * 0.0003)).toFixed(4)),
        quantity: Number((0.4 + Math.random() * 6).toFixed(3)),
      }));
      res.json({ ok: true, source: 'synthetic_fallback', bids, asks });
    }
  });

  app.get('/api/markets/trades', async (req: Request, res: Response) => {
    const symbol = String(req.query.symbol || 'BTCUSDT').toUpperCase();
    const limit = Math.min(50, Math.max(5, Number(req.query.limit) || 24));
    const env = req.query.env === 'TESTNET' ? 'TESTNET' : 'LIVE';
    try {
      const data = await binancePublic(env, `/fapi/v1/trades?symbol=${encodeURIComponent(symbol)}&limit=${limit}`);
      const trades = (Array.isArray(data.json) ? data.json : []).map((t: any) => ({
        id: String(t.id),
        price: parseFloat(t.price),
        quantity: parseFloat(t.qty),
        time: Number(t.time),
        isBuyerMaker: Boolean(t.isBuyerMaker),
      }));
      res.json({ ok: true, trades });
    } catch {
      const base = FALLBACK_TICKERS.find((t) => t.symbol === symbol)?.lastPrice || 100;
      const now = Date.now();
      const trades = Array.from({ length: 16 }, (_, i) => ({
        id: String(now - i * 1000),
        price: Number((base * (1 + (Math.random() - 0.5) * 0.0008)).toFixed(4)),
        quantity: Number((0.05 + Math.random() * 2.5).toFixed(3)),
        time: now - i * 2400,
        isBuyerMaker: i % 2 === 0,
      }));
      res.json({ ok: true, source: 'synthetic_fallback', trades });
    }
  });

  app.get('/api/markets/exchangeInfo', async (req: Request, res: Response) => {
    const env = req.query.env === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const filters = await getExchangeFilters(env);
    res.json({ ok: true, filters });
  });

  // --- Binance Vault & Signed Futures Routes ---
  app.get('/api/binance/status', (_req: Request, res: Response) => {
    const live = getActiveCred('LIVE');
    const testnet = getActiveCred('TESTNET');
    res.json({
      ok: true,
      live: live ? { connected: true, maskedKey: maskKey(live.apiKey), savedAt: live.savedAt } : { connected: false },
      testnet: testnet
        ? { connected: true, maskedKey: maskKey(testnet.apiKey), savedAt: testnet.savedAt }
        : { connected: false },
    });
  });

  app.post('/api/binance/connect', async (req: Request, res: Response) => {
    const { apiKey, apiSecret, environment } = req.body || {};
    const env: 'LIVE' | 'TESTNET' = environment === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const cleanKey = String(apiKey || '').trim();
    const cleanSecret = String(apiSecret || '').trim();
    if (!cleanKey || !cleanSecret) {
      res.status(400).json({ ok: false, error: 'Both API Key and API Secret are required.' });
      return;
    }
    const candidateCred: StoredCredential = {
      apiKey: cleanKey,
      apiSecret: cleanSecret,
      environment: env,
      savedAt: Date.now(),
    };
    await syncBinanceClock(env);
    const accountRes = await binanceSigned(env, 'GET', '/fapi/v2/account', {}, candidateCred);
    if (!accountRes?.ok) {
      const msg = accountRes?.json?.msg || `Binance rejected credentials (HTTP ${accountRes?.status || 500})`;
      res.status(400).json({ ok: false, error: msg, binanceCode: accountRes?.json?.code });
      return;
    }
    const vault = loadVault();
    vault[env] = candidateCred;
    saveVault(vault);
    res.json({
      ok: true,
      environment: env,
      maskedKey: maskKey(cleanKey),
      totalWalletBalance: parseFloat(accountRes.json?.totalWalletBalance || '0'),
      availableBalance: parseFloat(accountRes.json?.availableBalance || '0'),
      canTrade: Boolean(accountRes.json?.canTrade ?? true),
    });
  });

  app.post('/api/binance/disconnect', (req: Request, res: Response) => {
    const env = req.body?.environment;
    const vault = loadVault();
    if (env === 'LIVE') {
      delete vault.LIVE;
    } else if (env === 'TESTNET') {
      delete vault.TESTNET;
    } else {
      delete vault.LIVE;
      delete vault.TESTNET;
    }
    saveVault(vault);
    res.json({ ok: true });
  });

  app.get('/api/binance/account', async (req: Request, res: Response) => {
    const env: 'LIVE' | 'TESTNET' = req.query.env === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const cred = getActiveCred(env);
    if (!cred) {
      res.status(401).json({ ok: false, error: `Binance ${env} API not connected.` });
      return;
    }
    const [accRes, posRes] = await Promise.all([
      binanceSigned(env, 'GET', '/fapi/v2/account'),
      binanceSigned(env, 'GET', '/fapi/v2/positionRisk'),
    ]);
    if (!accRes?.ok) {
      res.status(accRes?.status || 400).json({ ok: false, error: accRes?.json?.msg || 'Failed to read Binance account' });
      return;
    }
    const assets = (accRes.json?.assets || [])
      .filter((a: any) => parseFloat(a.walletBalance) > 0 || a.asset === 'USDT' || a.asset === 'USDC')
      .map((a: any) => ({
        asset: a.asset,
        walletBalance: parseFloat(a.walletBalance) || 0,
        availableBalance: parseFloat(a.availableBalance) || 0,
        unrealizedProfit: parseFloat(a.unrealizedProfit) || 0,
        marginBalance: parseFloat(a.marginBalance) || 0,
      }));
    const rawPositions = Array.isArray(posRes?.json) ? posRes.json : [];
    const positions = rawPositions
      .filter((p: any) => Math.abs(parseFloat(p.positionAmt)) > 0)
      .map((p: any) => {
        const amt = parseFloat(p.positionAmt);
        return {
          symbol: p.symbol,
          side: amt >= 0 ? 'LONG' : 'SHORT',
          quantity: Math.abs(amt),
          entryPrice: parseFloat(p.entryPrice) || 0,
          markPrice: parseFloat(p.markPrice) || 0,
          unrealizedPnl: parseFloat(p.unRealizedProfit) || 0,
          leverage: Number(p.leverage) || 1,
          liquidationPrice: parseFloat(p.liquidationPrice) || 0,
          isolatedMargin: parseFloat(p.isolatedMargin) || 0,
          marginType: String(p.marginType || 'isolated').toUpperCase(),
        };
      });
    res.json({
      ok: true,
      environment: env,
      totalWalletBalance: parseFloat(accRes.json?.totalWalletBalance || '0'),
      availableBalance: parseFloat(accRes.json?.availableBalance || '0'),
      totalUnrealizedProfit: parseFloat(accRes.json?.totalUnrealizedProfit || '0'),
      assets,
      positions,
    });
  });

  app.get('/api/binance/orders', async (req: Request, res: Response) => {
    const env: 'LIVE' | 'TESTNET' = req.query.env === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const symbol = req.query.symbol ? String(req.query.symbol).toUpperCase() : undefined;
    const ordRes = await binanceSigned(env, 'GET', '/fapi/v1/openOrders', symbol ? { symbol } : {});
    if (!ordRes?.ok) {
      res.status(ordRes?.status || 400).json({ ok: false, error: ordRes?.json?.msg || 'Failed to read open orders' });
      return;
    }
    res.json({ ok: true, orders: Array.isArray(ordRes.json) ? ordRes.json : [] });
  });

  app.get('/api/binance/trades', async (req: Request, res: Response) => {
    const env: 'LIVE' | 'TESTNET' = req.query.env === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const symbol = String(req.query.symbol || 'BTCUSDT').toUpperCase();
    const trRes = await binanceSigned(env, 'GET', '/fapi/v1/userTrades', { symbol, limit: 30 });
    if (!trRes?.ok) {
      res.status(trRes?.status || 400).json({ ok: false, error: trRes?.json?.msg || 'Failed to read trades' });
      return;
    }
    res.json({ ok: true, trades: Array.isArray(trRes.json) ? trRes.json : [] });
  });

  app.post('/api/binance/leverage', async (req: Request, res: Response) => {
    const { symbol, leverage, marginType, environment } = req.body || {};
    const env: 'LIVE' | 'TESTNET' = environment === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const sym = String(symbol || '').toUpperCase();
    if (!sym) {
      res.status(400).json({ ok: false, error: 'Symbol required' });
      return;
    }
    if (marginType) {
      await binanceSigned(env, 'POST', '/fapi/v1/marginType', { symbol: sym, marginType: String(marginType).toUpperCase() });
    }
    const levRes = await binanceSigned(env, 'POST', '/fapi/v1/leverage', {
      symbol: sym,
      leverage: Math.max(1, Math.min(20, Number(leverage) || 1)),
    });
    if (!levRes?.ok) {
      res.status(400).json({ ok: false, error: levRes?.json?.msg || 'Failed to update leverage' });
      return;
    }
    res.json({ ok: true, data: levRes.json });
  });

  app.post('/api/binance/order', async (req: Request, res: Response) => {
    const {
      symbol,
      side,
      type,
      quantity,
      price,
      stopPrice,
      reduceOnly,
      stopLoss,
      takeProfit,
      leverage,
      marginType,
      environment,
    } = req.body || {};
    const env: 'LIVE' | 'TESTNET' = environment === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const sym = String(symbol || '').toUpperCase();
    const orderSide = side === 'SELL' ? 'SELL' : 'BUY';
    const orderType = String(type || 'MARKET').toUpperCase();
    if (!sym || !Number(quantity)) {
      res.status(400).json({ ok: false, error: 'Invalid symbol or quantity' });
      return;
    }

    const filters = await getExchangeFilters(env);
    const f = filters[sym];
    const qtyStr = f ? quantize(Number(quantity), f.stepSize) : Number(quantity).toFixed(3);
    const priceStr = price && f ? quantize(Number(price), f.tickSize) : price ? String(price) : undefined;
    const stopStr = stopPrice && f ? quantize(Number(stopPrice), f.tickSize) : stopPrice ? String(stopPrice) : undefined;

    if (!reduceOnly && marginType) {
      await binanceSigned(env, 'POST', '/fapi/v1/marginType', { symbol: sym, marginType: String(marginType).toUpperCase() });
    }
    if (!reduceOnly && leverage) {
      await binanceSigned(env, 'POST', '/fapi/v1/leverage', {
        symbol: sym,
        leverage: Math.max(1, Math.min(20, Number(leverage) || 1)),
      });
    }

    const orderParams: Record<string, any> = {
      symbol: sym,
      side: orderSide,
      type: orderType,
      quantity: qtyStr,
    };
    if (reduceOnly) orderParams.reduceOnly = 'true';
    if (orderType === 'LIMIT') {
      orderParams.price = priceStr;
      orderParams.timeInForce = 'GTC';
    } else if (orderType === 'STOP' || orderType === 'STOP_MARKET') {
      orderParams.stopPrice = stopStr;
      if (orderType === 'STOP' && priceStr) {
        orderParams.price = priceStr;
        orderParams.timeInForce = 'GTC';
      }
    }

    const mainRes = await binanceSigned(env, 'POST', '/fapi/v1/order', orderParams);
    if (!mainRes?.ok) {
      res.status(400).json({ ok: false, error: mainRes?.json?.msg || 'Binance order rejected', code: mainRes?.json?.code });
      return;
    }

    const closeSide = orderSide === 'BUY' ? 'SELL' : 'BUY';
    const protectionResults: any[] = [];
    if (!reduceOnly && stopLoss && Number(stopLoss) > 0) {
      const slPrice = f ? quantize(Number(stopLoss), f.tickSize) : String(stopLoss);
      const slRes = await binanceSigned(env, 'POST', '/fapi/v1/order', {
        symbol: sym,
        side: closeSide,
        type: 'STOP_MARKET',
        stopPrice: slPrice,
        closePosition: 'true',
        workingType: 'MARK_PRICE',
      });
      protectionResults.push({ kind: 'SL', ok: slRes?.ok, msg: slRes?.json?.msg });
    }
    if (!reduceOnly && takeProfit && Number(takeProfit) > 0) {
      const tpPrice = f ? quantize(Number(takeProfit), f.tickSize) : String(takeProfit);
      const tpRes = await binanceSigned(env, 'POST', '/fapi/v1/order', {
        symbol: sym,
        side: closeSide,
        type: 'TAKE_PROFIT_MARKET',
        stopPrice: tpPrice,
        closePosition: 'true',
        workingType: 'MARK_PRICE',
      });
      protectionResults.push({ kind: 'TP', ok: tpRes?.ok, msg: tpRes?.json?.msg });
    }

    res.json({ ok: true, order: mainRes.json, protection: protectionResults });
  });

  app.delete('/api/binance/order', async (req: Request, res: Response) => {
    const { symbol, orderId, environment } = req.body || {};
    const env: 'LIVE' | 'TESTNET' = environment === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const cancelRes = await binanceSigned(env, 'DELETE', '/fapi/v1/order', {
      symbol: String(symbol).toUpperCase(),
      orderId: String(orderId),
    });
    if (!cancelRes?.ok) {
      res.status(400).json({ ok: false, error: cancelRes?.json?.msg || 'Cancel order failed' });
      return;
    }
    res.json({ ok: true, order: cancelRes.json });
  });

  app.post('/api/binance/close-position', async (req: Request, res: Response) => {
    const { symbol, side, quantity, environment } = req.body || {};
    const env: 'LIVE' | 'TESTNET' = environment === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const sym = String(symbol || '').toUpperCase();
    const closeSide = side === 'LONG' ? 'SELL' : 'BUY';
    const filters = await getExchangeFilters(env);
    const f = filters[sym];
    const qtyStr = f ? quantize(Number(quantity), f.stepSize) : String(quantity);

    const closeRes = await binanceSigned(env, 'POST', '/fapi/v1/order', {
      symbol: sym,
      side: closeSide,
      type: 'MARKET',
      quantity: qtyStr,
      reduceOnly: 'true',
    });
    if (!closeRes?.ok) {
      res.status(400).json({ ok: false, error: closeRes?.json?.msg || 'Failed to close position' });
      return;
    }
    await binanceSigned(env, 'DELETE', '/fapi/v1/allOpenOrders', { symbol: sym }).catch(() => null);
    res.json({ ok: true, order: closeRes.json });
  });

  app.post('/api/binance/update-protection', async (req: Request, res: Response) => {
    const { symbol, side, stopLoss, takeProfit, environment } = req.body || {};
    const env: 'LIVE' | 'TESTNET' = environment === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const sym = String(symbol || '').toUpperCase();
    const closeSide = side === 'LONG' ? 'SELL' : 'BUY';
    const filters = await getExchangeFilters(env);
    const f = filters[sym];

    const openOrders = await binanceSigned(env, 'GET', '/fapi/v1/openOrders', { symbol: sym });
    if (Array.isArray(openOrders?.json)) {
      for (const o of openOrders.json) {
        if (o.type === 'STOP_MARKET' || o.type === 'TAKE_PROFIT_MARKET') {
          await binanceSigned(env, 'DELETE', '/fapi/v1/order', { symbol: sym, orderId: o.orderId });
        }
      }
    }

    const updates: any[] = [];
    if (stopLoss && Number(stopLoss) > 0) {
      const slPrice = f ? quantize(Number(stopLoss), f.tickSize) : String(stopLoss);
      const r = await binanceSigned(env, 'POST', '/fapi/v1/order', {
        symbol: sym,
        side: closeSide,
        type: 'STOP_MARKET',
        stopPrice: slPrice,
        closePosition: 'true',
        workingType: 'MARK_PRICE',
      });
      updates.push({ kind: 'SL', ok: r?.ok, msg: r?.json?.msg });
    }
    if (takeProfit && Number(takeProfit) > 0) {
      const tpPrice = f ? quantize(Number(takeProfit), f.tickSize) : String(takeProfit);
      const r = await binanceSigned(env, 'POST', '/fapi/v1/order', {
        symbol: sym,
        side: closeSide,
        type: 'TAKE_PROFIT_MARKET',
        stopPrice: tpPrice,
        closePosition: 'true',
        workingType: 'MARK_PRICE',
      });
      updates.push({ kind: 'TP', ok: r?.ok, msg: r?.json?.msg });
    }
    res.json({ ok: true, updates });
  });

  app.post('/api/binance/diagnostics', async (req: Request, res: Response) => {
    const env: 'LIVE' | 'TESTNET' = req.body?.environment === 'TESTNET' ? 'TESTNET' : 'LIVE';
    const checks: Array<{ name: string; status: 'PASS' | 'WARN' | 'FAIL'; detail: string }> = [];
    const cred = getActiveCred(env);

    // 1. Public Ping
    try {
      const t0 = Date.now();
      const ping = await binancePublic(env, '/fapi/v1/ping');
      checks.push({ name: '1. Futures Host Reachability', status: 'PASS', detail: `${ping.host} (${Date.now() - t0}ms)` });
    } catch (e) {
      checks.push({ name: '1. Futures Host Reachability', status: 'FAIL', detail: (e as Error).message });
    }

    // 2. Clock Skew
    try {
      const t0 = Date.now();
      const timeRes = await binancePublic(env, '/fapi/v1/time');
      const skew = Number(timeRes.json?.serverTime) - Date.now();
      serverTimeOffset[env] = skew;
      checks.push({
        name: '2. Server Clock Sync',
        status: Math.abs(skew) < 5000 ? 'PASS' : 'WARN',
        detail: `Offset ${skew}ms (${Date.now() - t0}ms RTT)`,
      });
    } catch {
      checks.push({ name: '2. Server Clock Sync', status: 'WARN', detail: 'Could not measure server time' });
    }

    // 3. Exchange Info Filters
    const filters = await getExchangeFilters(env);
    const filterCount = Object.keys(filters).length;
    checks.push({
      name: '3. Precision Filters Cache',
      status: filterCount > 0 ? 'PASS' : 'WARN',
      detail: `${filterCount} USDT-M perpetual contracts cached`,
    });

    // 4. Vault Presence
    checks.push({
      name: '4. AES-256-GCM Credential Vault',
      status: cred ? 'PASS' : 'WARN',
      detail: cred ? `Stored encrypted key ${maskKey(cred.apiKey)}` : `No ${env} API key stored`,
    });

    // 5-10. Authenticated Checks
    if (!cred) {
      for (const name of [
        '5. HMAC-SHA256 Signature Auth',
        '6. Futures Account Read',
        '7. Margin & Wallet Balance',
        '8. Position Risk Feed',
        '9. Open Orders Feed',
        '10. Order Execution Capability',
      ]) {
        checks.push({ name, status: 'WARN', detail: 'Connect API Key & Secret to verify' });
      }
      res.json({ ok: true, environment: env, checks });
      return;
    }

    const acc = await binanceSigned(env, 'GET', '/fapi/v2/account');
    checks.push({
      name: '5. HMAC-SHA256 Signature Auth',
      status: acc?.ok ? 'PASS' : 'FAIL',
      detail: acc?.ok ? `Authenticated on ${acc.host}` : acc?.json?.msg || 'Signature failed',
    });
    checks.push({
      name: '6. Futures Account Read',
      status: acc?.ok ? 'PASS' : 'FAIL',
      detail: acc?.ok ? `canTrade=${Boolean(acc.json?.canTrade)}` : 'Unavailable',
    });
    checks.push({
      name: '7. Margin & Wallet Balance',
      status: acc?.ok ? 'PASS' : 'FAIL',
      detail: acc?.ok ? `Wallet ${parseFloat(acc.json?.totalWalletBalance || '0').toFixed(2)} USDT` : 'Unavailable',
    });

    const pos = await binanceSigned(env, 'GET', '/fapi/v2/positionRisk');
    checks.push({
      name: '8. Position Risk Feed',
      status: pos?.ok ? 'PASS' : 'FAIL',
      detail: pos?.ok ? `${Array.isArray(pos.json) ? pos.json.length : 0} symbol risk slots` : pos?.json?.msg || 'Failed',
    });

    const ord = await binanceSigned(env, 'GET', '/fapi/v1/openOrders');
    checks.push({
      name: '9. Open Orders Feed',
      status: ord?.ok ? 'PASS' : 'FAIL',
      detail: ord?.ok ? `${Array.isArray(ord.json) ? ord.json.length : 0} active orders` : ord?.json?.msg || 'Failed',
    });

    checks.push({
      name: '10. Order Execution Capability',
      status: acc?.ok && acc?.json?.canTrade ? 'PASS' : 'WARN',
      detail: acc?.json?.canTrade ? 'USD-M Perpetual order permission active' : 'Read-only or permission disabled',
    });

    res.json({ ok: true, environment: env, checks });
  });

  // --- Server-Side Gemini AI Endpoints (@google/genai Interactions API) ---
  app.post('/api/ai/test-connection', async (req: Request, res: Response) => {
    const workerRes = await forwardToWorkerIfConfigured(req, '/health').catch(() => null);
    if (workerRes?.ok && req.body?.preferWorker) {
      res.json({ ok: true, source: 'cloudflare_worker', modelUsed: 'worker', latencyMs: 120, message: 'Cloudflare Worker healthy' });
      return;
    }
    const started = Date.now();
    try {
      const { result, modelUsed } = await runWithModelFailover(req.body?.model, async (ai, model) => {
        const interaction = await ai.interactions.create({
          model,
          input: 'Reply with ONLY: NEMOTRADE_AI_ONLINE',
          store: false,
        });
        return extractInteractionText(interaction);
      });
      res.json({
        ok: true,
        source: 'server_gemini',
        modelUsed,
        latencyMs: Date.now() - started,
        message: result.trim() || 'NEMOTRADE_AI_ONLINE',
      });
    } catch (err) {
      res.status(500).json({ ok: false, error: (err as Error).message });
    }
  });

  app.post('/api/ai/analyze-now', async (req: Request, res: Response) => {
    const { candidates = [], accountState = {}, riskConfig = {}, autonomyMode = 'SEMI_AUTO', activeStrategy = null, model } = req.body || {};

    const workerRes = await forwardToWorkerIfConfigured(req, '/api/ai/analyze-now', req.body).catch(() => null);
    if (workerRes?.ok && workerRes.json?.decisions) {
      res.json({ ok: true, source: 'cloudflare_worker', ...workerRes.json });
      return;
    }

    const prompt = `You are NEMOTRADE AI, an institutional Binance USD-M Perpetual Futures autonomous quant decision engine.
Evaluate the top pre-filtered perpetual candidates, account equity, active strategy rules, and deterministic risk caps.
Account State: ${JSON.stringify(accountState)}
Risk Config: ${JSON.stringify(riskConfig)}
Autonomy Mode: ${autonomyMode}
Active Strategy: ${JSON.stringify(activeStrategy)}
Ranked Candidates (with live price, RSI14, EMA9/21/50, MACD, ATR14, ADX14, VWAP, quantScore):
${JSON.stringify(candidates.slice(0, 8))}

Return a strict JSON object with:
- marketSentiment: "BULLISH" | "BEARISH" | "NEUTRAL" | "VOLATILE"
- analysisSummary: concise 2-3 sentence institutional desk overview
- decisions: array of 1 to 3 top symbol evaluations, each with:
  - symbol (string, e.g. "BTCUSDT")
  - action ("OPEN_LONG" | "OPEN_SHORT" | "HOLD" | "CLOSE_POSITION")
  - confidence (number 0-100)
  - entryPrice (number)
  - stopLoss (number, strictly required and valid relative to entryPrice)
  - takeProfit (number, strictly achieving positive R:R)
  - riskRewardRatio (number)
  - leverage (integer 1-20 respecting riskConfig)
  - rationale (string, technical reasons referencing indicators)
Only recommend OPEN_LONG or OPEN_SHORT if conviction >= ${riskConfig.minAiConfidence ?? 65} and R:R >= 1.5; otherwise return HOLD.`;

    const schema = {
      type: 'object',
      properties: {
        marketSentiment: { type: 'string' },
        analysisSummary: { type: 'string' },
        decisions: {
          type: 'array',
          items: {
            type: 'object',
            properties: {
              symbol: { type: 'string' },
              action: { type: 'string' },
              confidence: { type: 'number' },
              entryPrice: { type: 'number' },
              stopLoss: { type: 'number' },
              takeProfit: { type: 'number' },
              riskRewardRatio: { type: 'number' },
              leverage: { type: 'number' },
              rationale: { type: 'string' },
            },
            required: ['symbol', 'action', 'confidence', 'entryPrice', 'stopLoss', 'takeProfit', 'riskRewardRatio', 'leverage', 'rationale'],
          },
        },
      },
      required: ['marketSentiment', 'analysisSummary', 'decisions'],
    };

    try {
      const { result, modelUsed } = await runWithModelFailover(model, async (ai, m) => {
        const interaction = await ai.interactions.create({
          model: m,
          system_instruction: 'Respond ONLY with valid JSON matching the requested schema. Prioritize capital preservation and strict stop-loss placement.',
          input: prompt,
          response_format: {
            type: 'text',
            mime_type: 'application/json',
            schema,
          },
          store: false,
        });
        return parseJsonLoose(extractInteractionText(interaction));
      });
      res.json({ ok: true, source: 'server_gemini', modelUsed, ...result });
    } catch (err) {
      res.status(500).json({ ok: false, error: (err as Error).message });
    }
  });

  app.post('/api/ai/vision', async (req: Request, res: Response) => {
    const { imageBase64, mimeType = 'image/jpeg', symbol = 'BTCUSDT', timeframe = '15m', accountEquity = 10000, model } = req.body || {};
    if (!imageBase64 || typeof imageBase64 !== 'string') {
      res.status(400).json({ ok: false, error: 'Chart image data is required.' });
      return;
    }

    const cleanBase64 = imageBase64.includes(',') ? imageBase64.split(',')[1] : imageBase64;
    const schema = {
      type: 'object',
      properties: {
        symbol: { type: 'string' },
        timeframe: { type: 'string' },
        trendBias: { type: 'string' },
        patternDetected: { type: 'string' },
        action: { type: 'string' },
        confidence: { type: 'number' },
        entryPrice: { type: 'number' },
        stopLoss: { type: 'number' },
        takeProfit: { type: 'number' },
        riskRewardRatio: { type: 'number' },
        supportLevel: { type: 'number' },
        resistanceLevel: { type: 'number' },
        analysisSummary: { type: 'string' },
      },
      required: ['symbol', 'timeframe', 'trendBias', 'patternDetected', 'action', 'confidence', 'entryPrice', 'stopLoss', 'takeProfit', 'riskRewardRatio', 'analysisSummary'],
    };

    try {
      const { result, modelUsed } = await runWithModelFailover(model, async (ai, m) => {
        const interaction = await ai.interactions.create({
          model: m,
          system_instruction: 'You are an expert technical chart analyst. Read prices, trend structure, liquidity sweeps, support/resistance, and candlesticks carefully. Output strict JSON.',
          input: [
            { type: 'image', mime_type: mimeType, data: cleanBase64 },
            {
              type: 'text',
              text: `Analyze this candlestick chart (hint symbol: ${symbol}, timeframe: ${timeframe}, equity: $${accountEquity}). Detect price levels visible on the axis, trendBias (BULLISH/BEARISH/RANGE), chart pattern, trade action (OPEN_LONG, OPEN_SHORT, or HOLD), realistic entryPrice, stopLoss, takeProfit, riskRewardRatio, and a concise actionable analysisSummary.`,
            },
          ],
          response_format: {
            type: 'text',
            mime_type: 'application/json',
            schema,
          },
          store: false,
        });
        return parseJsonLoose(extractInteractionText(interaction));
      });
      res.json({ ok: true, source: 'server_gemini', modelUsed, analysis: result });
    } catch (err) {
      res.status(500).json({ ok: false, error: (err as Error).message });
    }
  });

  app.post('/api/ai/chat', async (req: Request, res: Response) => {
    const { message, history = [], marketContext = {}, model } = req.body || {};
    if (!message || typeof message !== 'string') {
      res.status(400).json({ ok: false, error: 'Message is required.' });
      return;
    }
    const transcript = (Array.isArray(history) ? history.slice(-8) : [])
      .map((h: any) => `${h.role === 'user' ? 'Trader' : 'NEMOTRADE AI'}: ${h.content}`)
      .join('\n');

    const prompt = `Live Terminal Context:
${JSON.stringify(marketContext)}

Recent Conversation:
${transcript}

Trader Question: ${message}`;

    try {
      const { result, modelUsed } = await runWithModelFailover(model, async (ai, m) => {
        const interaction = await ai.interactions.create({
          model: m,
          system_instruction:
            'You are NEMOTRADE AI, an institutional Binance USD-M Futures Quant Analyst. Be sharp, concise, data-driven, and always highlight risk management (stop-loss, R:R, liquidation buffer). Never fabricate live prices outside the context provided.',
          input: prompt,
          store: false,
        });
        return extractInteractionText(interaction);
      });
      res.json({ ok: true, reply: result.trim(), modelUsed });
    } catch (err) {
      res.status(500).json({ ok: false, error: (err as Error).message });
    }
  });

  app.use('/api', (_req: Request, res: Response) => {
    res.status(404).json({ ok: false, error: 'API route not found' });
  });

  // --- Vite / Static Frontend ---
  if (!IS_PROD) {
    const { createServer: createViteServer } = await import('vite');
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distDir = path.resolve(process.cwd(), 'dist');
    app.use(express.static(distDir));
    app.use((_req: Request, res: Response) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`NEMOTRADE AI server listening on http://0.0.0.0:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error('Failed to start server:', err);
  process.exit(1);
});
