import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import {
  AiActivityEntry,
  AiChatMessage,
  AiDecisionRecord,
  AppMode,
  AppRoute,
  AppSettingsState,
  BacktestReport,
  Candle,
  CapitalConfig,
  ChartVisionResult,
  DashboardWidgetConfig,
  DiagnosticCheck,
  EquityPoint,
  FuturesAssetBalance,
  JournalEntry,
  KeepTrackingConfig,
  LivePosition,
  MarketTicker,
  MarketTrade,
  NotificationItem,
  OpenOrderRecord,
  OrderBookLevel,
  OrderEligibilityResult,
  PaperPosition,
  PriceAlert,
  RankedCandidate,
  RiskConfig,
  StrategyDefinition,
  SymbolFilter,
  TradeRecord,
} from '../types/trading';
import { apiClient } from '../services/apiClient';
import { analyzeTechnicalSnapshot, runWalkForwardBacktest } from '../domain/technicalIndicators';
import { checkMinimumOrderEligibility } from '../domain/minimumOrderEligibilityChecker';
import { validateDeterministicRisk } from '../domain/deterministicRiskValidator';
import { evaluateKeepTrackingAdjustment, evaluateStrategyGate } from '../domain/strategyGateEvaluator';
import { calculateLiquidationPrice } from '../domain/tradingCalculators';

const STORAGE_KEY = 'nemotrade_ai_vault_v2';
const AUTH_SESSION_KEY = 'nemotrade_ai_unlocked';

const DEFAULT_STRATEGIES: StrategyDefinition[] = [
  {
    id: 'strat_ema_momentum',
    name: 'Institutional EMA Momentum',
    description: 'EMA 9/21 trend alignment with ADX trend filter and ATR-scaled stops.',
    timeframe: '15m',
    emaFast: 9,
    emaSlow: 21,
    rsiBuyMax: 68,
    rsiSellMin: 32,
    minAdx: 20,
    stopAtrMult: 1.5,
    tpRiskReward: 2.2,
    minConfidence: 65,
    isActive: true,
    isBuiltin: true,
  },
  {
    id: 'strat_breakout_vwap',
    name: 'VWAP Liquidity Breakout',
    description: 'Captures institutional expansion away from session VWAP with strict 2.5R targets.',
    timeframe: '1h',
    emaFast: 12,
    emaSlow: 34,
    rsiBuyMax: 72,
    rsiSellMin: 28,
    minAdx: 24,
    stopAtrMult: 1.8,
    tpRiskReward: 2.5,
    minConfidence: 70,
    isActive: false,
    isBuiltin: true,
  },
  {
    id: 'strat_mean_reversion',
    name: 'Bollinger Mean Reversion',
    description: 'Counter-extension scalps when RSI hits extreme zones near outer bands.',
    timeframe: '5m',
    emaFast: 7,
    emaSlow: 25,
    rsiBuyMax: 42,
    rsiSellMin: 58,
    minAdx: 14,
    stopAtrMult: 1.2,
    tpRiskReward: 1.8,
    minConfidence: 68,
    isActive: false,
    isBuiltin: true,
  },
];

const DEFAULT_WIDGETS: DashboardWidgetConfig[] = [
  { id: 'HERO_EQUITY', visible: true },
  { id: 'AUTONOMOUS_CONTROL', visible: true },
  { id: 'ACTIVE_POSITIONS', visible: true },
  { id: 'LIVE_MARKET_PULSE', visible: true },
  { id: 'RANKED_CANDIDATES', visible: true },
  { id: 'AI_SIGNAL_FEED', visible: true },
  { id: 'RISK_GUARDRAILS', visible: true },
];

const DEFAULT_RISK: RiskConfig = {
  maxRiskPerTradePct: 2.0,
  maxOpenPositions: 4,
  maxLeverage: 10,
  dailyLossLimitPct: 5.0,
  minRiskRewardRatio: 1.5,
  minAiConfidence: 65,
  allowMarginShort: true,
  autoAttachSlTp: true,
  noLeverageMode: false,
};

const DEFAULT_CAPITAL: CapitalConfig = {
  initialPaperCapital: 10000,
  paperBalanceUsdt: 10000,
  maxAllocationPerTradePct: 25,
  reserveBufferPct: 15,
  compoundProfits: true,
};

const DEFAULT_KEEP_TRACKING: KeepTrackingConfig = {
  enabled: true,
  trailingSlEnabled: true,
  breakEvenTriggerPct: 0.8,
  trailingLockRatio: 0.55,
  dynamicTpExtendEnabled: false,
  lastRunAt: 0,
};

const DEFAULT_SETTINGS: AppSettingsState = {
  themePreset: 'CYBER_VIOLET',
  language: 'en',
  currency: 'USDT',
  aiModel: 'gemini-4-hydrogen',
  autonomyMode: 'SEMI_AUTO',
  autoLoopIntervalSec: 45,
  notificationsEnabled: true,
  soundAlertsEnabled: false,
  workerUrl: '',
  workerToken: '',
};

interface PersistedState {
  mode: AppMode;
  selectedSymbol: string;
  selectedTimeframe: string;
  watchlist: string[];
  riskConfig: RiskConfig;
  capitalConfig: CapitalConfig;
  keepTracking: KeepTrackingConfig;
  settings: AppSettingsState;
  strategies: StrategyDefinition[];
  backtestReports: BacktestReport[];
  paperPositions: PaperPosition[];
  paperOrders: OpenOrderRecord[];
  tradeHistory: TradeRecord[];
  aiDecisions: AiDecisionRecord[];
  aiActivity: AiActivityEntry[];
  notifications: NotificationItem[];
  priceAlerts: PriceAlert[];
  journalEntries: JournalEntry[];
  equityHistory: EquityPoint[];
  widgets: DashboardWidgetConfig[];
  chatMessages: AiChatMessage[];
}

function loadPersistedState(): PersistedState {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const parsed = JSON.parse(raw);
      return {
        mode: parsed.mode || 'PAPER',
        selectedSymbol: parsed.selectedSymbol || 'BTCUSDT',
        selectedTimeframe: parsed.selectedTimeframe || '15m',
        watchlist: Array.isArray(parsed.watchlist) ? parsed.watchlist : ['BTCUSDT', 'ETHUSDT', 'SOLUSDT', 'BNBUSDT'],
        riskConfig: { ...DEFAULT_RISK, ...parsed.riskConfig },
        capitalConfig: { ...DEFAULT_CAPITAL, ...parsed.capitalConfig },
        keepTracking: { ...DEFAULT_KEEP_TRACKING, ...parsed.keepTracking },
        settings: { ...DEFAULT_SETTINGS, ...parsed.settings },
        strategies: Array.isArray(parsed.strategies) && parsed.strategies.length > 0 ? parsed.strategies : DEFAULT_STRATEGIES,
        backtestReports: Array.isArray(parsed.backtestReports) ? parsed.backtestReports : [],
        paperPositions: Array.isArray(parsed.paperPositions) ? parsed.paperPositions : [],
        paperOrders: Array.isArray(parsed.paperOrders) ? parsed.paperOrders : [],
        tradeHistory: Array.isArray(parsed.tradeHistory) ? parsed.tradeHistory : [],
        aiDecisions: Array.isArray(parsed.aiDecisions) ? parsed.aiDecisions : [],
        aiActivity: Array.isArray(parsed.aiActivity) ? parsed.aiActivity : [],
        notifications: Array.isArray(parsed.notifications) ? parsed.notifications : [],
        priceAlerts: Array.isArray(parsed.priceAlerts) ? parsed.priceAlerts : [],
        journalEntries: Array.isArray(parsed.journalEntries) ? parsed.journalEntries : [],
        equityHistory:
          Array.isArray(parsed.equityHistory) && parsed.equityHistory.length > 0
            ? parsed.equityHistory
            : [{ timestamp: Date.now() - 3600_000, equity: 10000 }, { timestamp: Date.now(), equity: 10000 }],
        widgets: Array.isArray(parsed.widgets) && parsed.widgets.length === 7 ? parsed.widgets : DEFAULT_WIDGETS,
        chatMessages: Array.isArray(parsed.chatMessages) ? parsed.chatMessages : [],
      };
    }
  } catch {
    // ignore corrupted storage
  }
  return {
    mode: 'PAPER',
    selectedSymbol: 'BTCUSDT',
    selectedTimeframe: '15m',
    watchlist: ['BTCUSDT', 'ETHUSDT', 'SOLUSDT', 'BNBUSDT'],
    riskConfig: DEFAULT_RISK,
    capitalConfig: DEFAULT_CAPITAL,
    keepTracking: DEFAULT_KEEP_TRACKING,
    settings: DEFAULT_SETTINGS,
    strategies: DEFAULT_STRATEGIES,
    backtestReports: [],
    paperPositions: [],
    paperOrders: [],
    tradeHistory: [],
    aiDecisions: [],
    aiActivity: [],
    notifications: [
      {
        id: 'notif_init',
        category: 'SYSTEM',
        title: 'NEMOTRADE AI Initialized',
        message: 'Institutional Paper Vault & Binance USD-M Futures market stream ready.',
        severity: 'INFO',
        timestamp: Date.now(),
        read: false,
      },
    ],
    priceAlerts: [],
    journalEntries: [],
    equityHistory: [
      { timestamp: Date.now() - 7200_000, equity: 10000 },
      { timestamp: Date.now(), equity: 10000 },
    ],
    widgets: DEFAULT_WIDGETS,
    chatMessages: [],
  };
}

export interface PlaceOrderInput {
  symbol: string;
  side: 'LONG' | 'SHORT';
  orderType: 'MARKET' | 'LIMIT' | 'STOP_LIMIT';
  quantity: number;
  limitPrice?: number;
  stopPrice?: number;
  leverage: number;
  marginType: 'ISOLATED' | 'CROSSED';
  stopLoss: number;
  takeProfit: number;
  reduceOnly?: boolean;
  source?: 'MANUAL' | 'AI';
}

export interface TradeDraft {
  symbol: string;
  side?: 'LONG' | 'SHORT';
  entryPrice?: number;
  stopLoss?: number;
  takeProfit?: number;
}

interface TradingContextValue {
  isUnlocked: boolean;
  unlockWithPin: (pin: string) => boolean;
  lockTerminal: () => void;

  route: AppRoute;
  navigate: (r: AppRoute, symbol?: string) => void;
  tradeDraft: TradeDraft | null;
  openTradeWithDraft: (draft: TradeDraft) => void;
  clearTradeDraft: () => void;
  banner: { id: number; type: 'info' | 'success' | 'error'; text: string } | null;
  dismissBanner: () => void;
  showToast: (text: string, type?: 'info' | 'success' | 'error') => void;

  mode: AppMode;
  setMode: (m: AppMode) => void;
  selectedSymbol: string;
  setSelectedSymbol: (s: string) => void;
  selectedTimeframe: string;
  setSelectedTimeframe: (tf: string) => void;

  tickers: MarketTicker[];
  tickerSource: string;
  wsConnected: boolean;
  candles: Candle[];
  depth: { bids: OrderBookLevel[]; asks: OrderBookLevel[] };
  recentTrades: MarketTrade[];
  filters: Record<string, SymbolFilter>;
  watchlist: string[];
  toggleWatchlist: (symbol: string) => void;

  binanceStatus: {
    live: { connected: boolean; maskedKey?: string };
    testnet: { connected: boolean; maskedKey?: string };
  };
  liveBalanceUsdt: number;
  liveAvailableUsdt: number;
  liveUnrealizedPnl: number;
  liveAssets: FuturesAssetBalance[];
  livePositions: LivePosition[];
  liveOpenOrders: any[];
  diagnostics: DiagnosticCheck[];
  connectBinance: (apiKey: string, apiSecret: string, env: 'LIVE' | 'TESTNET') => Promise<boolean>;
  disconnectBinance: (env: 'LIVE' | 'TESTNET') => Promise<void>;
  refreshLiveAccount: () => Promise<void>;
  runDiagnostics: (env: 'LIVE' | 'TESTNET') => Promise<void>;

  riskConfig: RiskConfig;
  updateRiskConfig: (patch: Partial<RiskConfig>) => void;
  capitalConfig: CapitalConfig;
  updateCapitalConfig: (patch: Partial<CapitalConfig>) => void;
  resetPaperAccount: (startingBalance?: number) => void;
  keepTracking: KeepTrackingConfig;
  updateKeepTracking: (patch: Partial<KeepTrackingConfig>) => void;
  settings: AppSettingsState;
  updateSettings: (patch: Partial<AppSettingsState>) => void;

  paperPositions: PaperPosition[];
  paperOrders: OpenOrderRecord[];
  tradeHistory: TradeRecord[];
  equityHistory: EquityPoint[];
  totalEquity: number;
  availableMargin: number;
  totalUnrealizedPnl: number;
  dailyRealizedPnl: number;

  rankedCandidates: RankedCandidate[];
  selectedEligibility: OrderEligibilityResult;
  marketSentiment: string;
  aiAnalysisSummary: string;
  aiEngineRunning: boolean;
  isScanning: boolean;
  startAiEngine: () => void;
  stopAiEngine: () => void;
  emergencyStop: () => Promise<void>;
  scanMarketsNow: (triggerAi?: boolean) => Promise<void>;
  aiDecisions: AiDecisionRecord[];
  aiActivity: AiActivityEntry[];
  executeAiDecision: (decision: AiDecisionRecord) => Promise<boolean>;

  chartVisionResult: ChartVisionResult | null;
  isAnalyzingVision: boolean;
  analyzeChartImage: (base64: string, mimeType: string, symbol: string, tf: string) => Promise<void>;

  chatMessages: AiChatMessage[];
  isChatting: boolean;
  sendChatMessage: (msg: string) => Promise<void>;
  clearChat: () => void;

  placeOrder: (input: PlaceOrderInput) => Promise<boolean>;
  cancelOpenOrder: (idOrSymbol: string, orderId?: string) => Promise<void>;
  closePosition: (symbol: string, idOrQty?: string | number) => Promise<void>;
  closeAllPositions: () => Promise<void>;

  strategies: StrategyDefinition[];
  backtestReports: BacktestReport[];
  activateStrategy: (id: string) => void;
  saveCustomStrategy: (s: Omit<StrategyDefinition, 'id'>) => void;
  deleteStrategy: (id: string) => void;
  runStrategyBacktest: (strategyId: string, symbol: string) => Promise<BacktestReport | null>;

  notifications: NotificationItem[];
  unreadNotificationsCount: number;
  markAllNotificationsRead: () => void;
  clearNotifications: () => void;

  priceAlerts: PriceAlert[];
  addPriceAlert: (symbol: string, condition: 'ABOVE' | 'BELOW', targetPrice: number) => void;
  deletePriceAlert: (id: string) => void;

  journalEntries: JournalEntry[];
  addJournalEntry: (entry: Omit<JournalEntry, 'id' | 'createdAt'>) => void;
  deleteJournalEntry: (id: string) => void;

  widgets: DashboardWidgetConfig[];
  toggleWidget: (id: DashboardWidgetConfig['id']) => void;
  moveWidget: (id: DashboardWidgetConfig['id'], dir: 'UP' | 'DOWN') => void;
  resetWidgets: () => void;
}

const TradingContext = createContext<TradingContextValue | null>(null);

export const TradingProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [persisted, setPersisted] = useState<PersistedState>(() => loadPersistedState());
  const [isUnlocked, setIsUnlocked] = useState<boolean>(() => sessionStorage.getItem(AUTH_SESSION_KEY) === '1');
  const [route, setRoute] = useState<AppRoute>('home');
  const [tradeDraft, setTradeDraft] = useState<TradeDraft | null>(null);
  const [banner, setBanner] = useState<{ id: number; type: 'info' | 'success' | 'error'; text: string } | null>(null);

  const [tickers, setTickers] = useState<MarketTicker[]>([]);
  const [tickerSource, setTickerSource] = useState<string>('connecting');
  const [wsConnected, setWsConnected] = useState<boolean>(false);
  const [candles, setCandles] = useState<Candle[]>([]);
  const [depth, setDepth] = useState<{ bids: OrderBookLevel[]; asks: OrderBookLevel[] }>({ bids: [], asks: [] });
  const [recentTrades, setRecentTrades] = useState<MarketTrade[]>([]);
  const [filters, setFilters] = useState<Record<string, SymbolFilter>>({});

  const [binanceStatus, setBinanceStatus] = useState<{
    live: { connected: boolean; maskedKey?: string };
    testnet: { connected: boolean; maskedKey?: string };
  }>({ live: { connected: false }, testnet: { connected: false } });
  const [liveBalanceUsdt, setLiveBalanceUsdt] = useState(0);
  const [liveAvailableUsdt, setLiveAvailableUsdt] = useState(0);
  const [liveUnrealizedPnl, setLiveUnrealizedPnl] = useState(0);
  const [liveAssets, setLiveAssets] = useState<FuturesAssetBalance[]>([]);
  const [livePositions, setLivePositions] = useState<LivePosition[]>([]);
  const [liveOpenOrders, setLiveOpenOrders] = useState<any[]>([]);
  const [diagnostics, setDiagnostics] = useState<DiagnosticCheck[]>([]);

  const [rankedCandidates, setRankedCandidates] = useState<RankedCandidate[]>([]);
  const [marketSentiment, setMarketSentiment] = useState('NEUTRAL');
  const [aiAnalysisSummary, setAiAnalysisSummary] = useState('Awaiting initial market scan or autonomous cycle.');
  const [aiEngineRunning, setAiEngineRunning] = useState(false);
  const [isScanning, setIsScanning] = useState(false);

  const [chartVisionResult, setChartVisionResult] = useState<ChartVisionResult | null>(null);
  const [isAnalyzingVision, setIsAnalyzingVision] = useState(false);
  const [isChatting, setIsChatting] = useState(false);

  const persistedRef = useRef(persisted);
  persistedRef.current = persisted;

  // Save to localStorage on change
  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(persisted));
    } catch {
      // ignore quota errors
    }
  }, [persisted]);

  // Apply theme preset & RTL direction to <html>
  useEffect(() => {
    document.documentElement.setAttribute('data-theme', persisted.settings.themePreset);
    document.documentElement.setAttribute('dir', persisted.settings.language === 'ar' ? 'rtl' : 'ltr');
    document.documentElement.setAttribute('lang', persisted.settings.language);
  }, [persisted.settings.themePreset, persisted.settings.language]);

  const showToast = useCallback((text: string, type: 'info' | 'success' | 'error' = 'info') => {
    setBanner({ id: Date.now(), type, text });
  }, []);

  const dismissBanner = useCallback(() => setBanner(null), []);

  useEffect(() => {
    if (!banner) return;
    const t = setTimeout(() => setBanner(null), 5000);
    return () => clearTimeout(t);
  }, [banner]);

  const addNotification = useCallback(
    (item: Omit<NotificationItem, 'id' | 'timestamp' | 'read'>) => {
      setPersisted((prev) => ({
        ...prev,
        notifications: [
          {
            ...item,
            id: `n_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
            timestamp: Date.now(),
            read: false,
          },
          ...prev.notifications,
        ].slice(0, 120),
      }));
    },
    []
  );

  const addAiActivity = useCallback((entry: Omit<AiActivityEntry, 'id' | 'timestamp'>) => {
    setPersisted((prev) => ({
      ...prev,
      aiActivity: [
        { ...entry, id: `act_${Date.now()}_${Math.random().toString(36).slice(2, 5)}`, timestamp: Date.now() },
        ...prev.aiActivity,
      ].slice(0, 100),
    }));
  }, []);

  const unlockWithPin = useCallback((pin: string) => {
    if (pin.trim() === '1995') {
      sessionStorage.setItem(AUTH_SESSION_KEY, '1');
      setIsUnlocked(true);
      return true;
    }
    return false;
  }, []);

  const lockTerminal = useCallback(() => {
    sessionStorage.removeItem(AUTH_SESSION_KEY);
    setAiEngineRunning(false);
    setIsUnlocked(false);
  }, []);

  const navigate = useCallback((r: AppRoute, symbol?: string) => {
    if (symbol) {
      setPersisted((prev) => ({ ...prev, selectedSymbol: symbol.toUpperCase() }));
    }
    setRoute(r);
  }, []);

  const openTradeWithDraft = useCallback((draft: TradeDraft) => {
    const sym = draft.symbol.toUpperCase();
    setPersisted((prev) => ({ ...prev, selectedSymbol: sym }));
    setTradeDraft({ ...draft, symbol: sym });
    setRoute('trade');
  }, []);

  const clearTradeDraft = useCallback(() => setTradeDraft(null), []);

  // --- Computed Equity & Balances ---
  const totalUnrealizedPnl = useMemo(() => {
    if (persisted.mode === 'PAPER') {
      return persisted.paperPositions.reduce((s, p) => s + p.unrealizedPnl, 0);
    }
    return liveUnrealizedPnl;
  }, [persisted.mode, persisted.paperPositions, liveUnrealizedPnl]);

  const usedPaperMargin = useMemo(
    () => persisted.paperPositions.reduce((s, p) => s + p.marginUsed, 0),
    [persisted.paperPositions]
  );

  const availableMargin = useMemo(() => {
    if (persisted.mode === 'PAPER') {
      return Math.max(0, persisted.capitalConfig.paperBalanceUsdt - usedPaperMargin);
    }
    return liveAvailableUsdt;
  }, [persisted.mode, persisted.capitalConfig.paperBalanceUsdt, usedPaperMargin, liveAvailableUsdt]);

  const totalEquity = useMemo(() => {
    if (persisted.mode === 'PAPER') {
      return Math.max(0, persisted.capitalConfig.paperBalanceUsdt + totalUnrealizedPnl);
    }
    return Math.max(0, liveBalanceUsdt + liveUnrealizedPnl);
  }, [persisted.mode, persisted.capitalConfig.paperBalanceUsdt, totalUnrealizedPnl, liveBalanceUsdt, liveUnrealizedPnl]);

  const dailyRealizedPnl = useMemo(() => {
    const startOfDay = new Date();
    startOfDay.setHours(0, 0, 0, 0);
    const cutoff = startOfDay.getTime();
    return persisted.tradeHistory
      .filter((t) => t.mode === persisted.mode && t.timestamp >= cutoff)
      .reduce((s, t) => s + t.realizedPnl, 0);
  }, [persisted.tradeHistory, persisted.mode]);

  const selectedEligibility = useMemo(() => {
    const sym = persisted.selectedSymbol;
    const ticker = tickers.find((t) => t.symbol === sym);
    const price = ticker?.lastPrice || candles.at(-1)?.close || 0;
    const lev = persisted.riskConfig.noLeverageMode ? 1 : Math.min(persisted.riskConfig.maxLeverage, 5);
    return checkMinimumOrderEligibility({
      symbol: sym,
      price,
      availableBalance: availableMargin,
      leverage: lev,
      filter: filters[sym],
      maxAllocationPct: persisted.capitalConfig.maxAllocationPerTradePct,
    });
  }, [persisted.selectedSymbol, tickers, candles, availableMargin, persisted.riskConfig, filters, persisted.capitalConfig]);

  // --- Refresh Binance Vault Status & Live Account ---
  const refreshBinanceStatus = useCallback(async () => {
    try {
      const status = await apiClient.getBinanceStatus();
      setBinanceStatus(status);
    } catch {
      // ignore
    }
  }, []);

  const refreshLiveAccount = useCallback(async () => {
    const m = persistedRef.current.mode;
    if (m === 'PAPER') return;
    const env: 'LIVE' | 'TESTNET' = m === 'TESTNET' ? 'TESTNET' : 'LIVE';
    try {
      const [acc, orders] = await Promise.all([
        apiClient.getBinanceAccount(env),
        apiClient.getBinanceOpenOrders(env).catch(() => ({ orders: [] })),
      ]);
      setLiveBalanceUsdt(acc.totalWalletBalance);
      setLiveAvailableUsdt(acc.availableBalance);
      setLiveUnrealizedPnl(acc.totalUnrealizedProfit);
      setLiveAssets(acc.assets);
      setLivePositions(acc.positions);
      setLiveOpenOrders(orders.orders || []);
    } catch {
      // ignore if disconnected
    }
  }, []);

  useEffect(() => {
    if (!isUnlocked) return;
    refreshBinanceStatus();
    apiClient.fetchExchangeFilters(persisted.mode).then(setFilters).catch(() => null);
  }, [isUnlocked, persisted.mode, refreshBinanceStatus]);

  useEffect(() => {
    if (!isUnlocked || persisted.mode === 'PAPER') return;
    refreshLiveAccount();
    const id = setInterval(refreshLiveAccount, 8000);
    return () => clearInterval(id);
  }, [isUnlocked, persisted.mode, refreshLiveAccount]);

  // --- Market Ticker Polling + Binance WebSocket Stream ---
  const applyTickPricesToState = useCallback((priceMap: Record<string, number>) => {
    setPersisted((prev) => {
      let changed = false;
      let nextBalance = prev.capitalConfig.paperBalanceUsdt;
      const nextTradeHistory = [...prev.tradeHistory];
      const nextNotifications = [...prev.notifications];
      const remainingPositions: PaperPosition[] = [];

      // 1. Update Paper Positions MTM & check SL/TP/Liquidation
      for (const pos of prev.paperPositions) {
        const mark = priceMap[pos.symbol] ?? pos.markPrice;
        if (!mark || mark <= 0) {
          remainingPositions.push(pos);
          continue;
        }

        let closeReason: 'SL_HIT' | 'TP_HIT' | 'LIQUIDATION' | null = null;
        if (pos.side === 'LONG') {
          if (pos.liquidationPrice > 0 && mark <= pos.liquidationPrice) closeReason = 'LIQUIDATION';
          else if (pos.stopLoss > 0 && mark <= pos.stopLoss) closeReason = 'SL_HIT';
          else if (pos.takeProfit > 0 && mark >= pos.takeProfit) closeReason = 'TP_HIT';
        } else {
          if (pos.liquidationPrice > 0 && mark >= pos.liquidationPrice) closeReason = 'LIQUIDATION';
          else if (pos.stopLoss > 0 && mark >= pos.stopLoss) closeReason = 'SL_HIT';
          else if (pos.takeProfit > 0 && mark <= pos.takeProfit) closeReason = 'TP_HIT';
        }

        if (closeReason) {
          changed = true;
          const exitPrice =
            closeReason === 'SL_HIT' ? pos.stopLoss : closeReason === 'TP_HIT' ? pos.takeProfit : mark;
          const rawPnl =
            pos.side === 'LONG' ? (exitPrice - pos.entryPrice) * pos.quantity : (pos.entryPrice - exitPrice) * pos.quantity;
          const fee = (pos.entryPrice + exitPrice) * pos.quantity * 0.0004;
          const netPnl = rawPnl - fee;
          nextBalance = Math.max(0, nextBalance + netPnl);
          nextTradeHistory.unshift({
            id: `tr_${Date.now()}_${Math.random().toString(36).slice(2, 5)}`,
            symbol: pos.symbol,
            side: pos.side,
            action: closeReason,
            quantity: pos.quantity,
            entryPrice: pos.entryPrice,
            exitPrice,
            realizedPnl: netPnl,
            fee,
            leverage: pos.leverage,
            mode: 'PAPER',
            source: pos.source,
            timestamp: Date.now(),
            note: `Auto-closed via ${closeReason}`,
          });
          nextNotifications.unshift({
            id: `n_${Date.now()}_${Math.random().toString(36).slice(2, 5)}`,
            category: 'TRADE',
            title: `${pos.symbol} ${closeReason.replace('_', ' ')}`,
            message: `${pos.side} closed @ $${exitPrice.toFixed(4)} (${netPnl >= 0 ? '+' : ''}$${netPnl.toFixed(2)})`,
            symbol: pos.symbol,
            severity: netPnl >= 0 ? 'SUCCESS' : 'WARNING',
            timestamp: Date.now(),
            read: false,
          });
        } else {
          const pnl =
            pos.side === 'LONG' ? (mark - pos.entryPrice) * pos.quantity : (pos.entryPrice - mark) * pos.quantity;
          const pnlPct = pos.marginUsed > 0 ? (pnl / pos.marginUsed) * 100 : 0;
          if (Math.abs(mark - pos.markPrice) > 1e-8) changed = true;
          remainingPositions.push({
            ...pos,
            markPrice: mark,
            unrealizedPnl: pnl,
            unrealizedPnlPct: pnlPct,
          });
        }
      }

      // 2. Check Paper Pending Limit/Stop-Limit Orders
      const remainingOrders: OpenOrderRecord[] = [];
      for (const ord of prev.paperOrders) {
        const mark = priceMap[ord.symbol];
        if (!mark) {
          remainingOrders.push(ord);
          continue;
        }
        const shouldFill =
          ord.type === 'LIMIT'
            ? ord.positionSide === 'LONG'
              ? mark <= ord.price
              : mark >= ord.price
            : ord.type === 'STOP_LIMIT' && ord.stopPrice
            ? ord.positionSide === 'LONG'
              ? mark >= ord.stopPrice
              : mark <= ord.stopPrice
            : false;

        if (shouldFill) {
          changed = true;
          const fillPrice = ord.price || mark;
          const marginUsed = (fillPrice * ord.quantity) / Math.max(1, ord.leverage);
          const liq = calculateLiquidationPrice(ord.positionSide, fillPrice, ord.leverage);
          remainingPositions.push({
            id: `pos_${Date.now()}_${Math.random().toString(36).slice(2, 5)}`,
            symbol: ord.symbol,
            side: ord.positionSide,
            quantity: ord.quantity,
            entryPrice: fillPrice,
            markPrice: mark,
            leverage: ord.leverage,
            marginType: ord.marginType,
            marginUsed,
            stopLoss: ord.stopLoss || 0,
            takeProfit: ord.takeProfit || 0,
            liquidationPrice: liq,
            unrealizedPnl: 0,
            unrealizedPnlPct: 0,
            openedAt: Date.now(),
            source: 'MANUAL',
          });
          nextNotifications.unshift({
            id: `n_${Date.now()}_ord`,
            category: 'TRADE',
            title: `${ord.symbol} ${ord.type} Filled`,
            message: `${ord.positionSide} ${ord.quantity} @ $${fillPrice.toFixed(4)}`,
            symbol: ord.symbol,
            severity: 'SUCCESS',
            timestamp: Date.now(),
            read: false,
          });
        } else {
          remainingOrders.push(ord);
        }
      }

      // 3. Check Price Alerts
      const nextAlerts = prev.priceAlerts.map((a) => {
        if (!a.active) return a;
        const p = priceMap[a.symbol];
        if (!p) return a;
        const hit = (a.condition === 'ABOVE' && p >= a.targetPrice) || (a.condition === 'BELOW' && p <= a.targetPrice);
        if (hit) {
          changed = true;
          nextNotifications.unshift({
            id: `n_${Date.now()}_al`,
            category: 'ALERT',
            title: `Price Alert: ${a.symbol}`,
            message: `${a.symbol} crossed ${a.condition} $${a.targetPrice} (Mark: $${p})`,
            symbol: a.symbol,
            severity: 'INFO',
            timestamp: Date.now(),
            read: false,
          });
          return { ...a, active: false, triggeredAt: Date.now() };
        }
        return a;
      });

      if (!changed) return prev;
      return {
        ...prev,
        capitalConfig: { ...prev.capitalConfig, paperBalanceUsdt: nextBalance },
        paperPositions: remainingPositions,
        paperOrders: remainingOrders,
        tradeHistory: nextTradeHistory.slice(0, 200),
        notifications: nextNotifications.slice(0, 120),
        priceAlerts: nextAlerts,
      };
    });
  }, []);

  useEffect(() => {
    if (!isUnlocked) return;
    let active = true;
    const poll = async () => {
      try {
        const res = await apiClient.fetchTickers(persistedRef.current.mode);
        if (!active) return;
        setTickers(res.tickers);
        setTickerSource(res.source);
        const priceMap: Record<string, number> = {};
        for (const t of res.tickers) priceMap[t.symbol] = t.lastPrice;
        applyTickPricesToState(priceMap);
      } catch {
        // ignore transient error
      }
    };
    poll();
    const id = setInterval(poll, 6000);
    return () => {
      active = false;
      clearInterval(id);
    };
  }, [isUnlocked, persisted.mode, applyTickPricesToState]);

  // Direct Binance WebSocket miniTicker stream for live tick updates (fallback to polling cleanly)
  useEffect(() => {
    if (!isUnlocked || persisted.mode === 'TESTNET') {
      setWsConnected(false);
      return;
    }
    let ws: WebSocket | null = null;
    let closedByUs = false;
    try {
      ws = new WebSocket('wss://fstream.binance.com/ws/!miniTicker@arr');
      ws.onopen = () => setWsConnected(true);
      ws.onclose = () => setWsConnected(false);
      ws.onerror = () => setWsConnected(false);
      ws.onmessage = (ev) => {
        if (closedByUs) return;
        try {
          const arr = JSON.parse(ev.data);
          if (!Array.isArray(arr)) return;
          const map: Record<string, number> = {};
          for (const item of arr) {
            if (item.s && item.c) map[item.s] = parseFloat(item.c);
          }
          setTickers((prev) =>
            prev.map((t) =>
              map[t.symbol]
                ? { ...t, lastPrice: map[t.symbol], markPrice: map[t.symbol] }
                : t
            )
          );
          applyTickPricesToState(map);
        } catch {
          // ignore
        }
      };
    } catch {
      setWsConnected(false);
    }
    return () => {
      closedByUs = true;
      try {
        ws?.close();
      } catch {
        // ignore
      }
    };
  }, [isUnlocked, persisted.mode, applyTickPricesToState]);

  // Equity curve recorder (every 60s when open or on balance change)
  useEffect(() => {
    if (!isUnlocked) return;
    setPersisted((prev) => {
      const last = prev.equityHistory.at(-1);
      if (last && Date.now() - last.timestamp < 30_000 && Math.abs(last.equity - totalEquity) < 0.5) {
        return prev;
      }
      return {
        ...prev,
        equityHistory: [...prev.equityHistory, { timestamp: Date.now(), equity: Number(totalEquity.toFixed(2)) }].slice(-120),
      };
    });
  }, [isUnlocked, totalEquity]);

  // Selected Symbol Klines, Depth, Recent Trades
  useEffect(() => {
    if (!isUnlocked) return;
    let active = true;
    const loadChart = async () => {
      try {
        const [k, d, tr] = await Promise.all([
          apiClient.fetchKlines(persisted.selectedSymbol, persisted.selectedTimeframe, 180, persisted.mode),
          apiClient.fetchDepth(persisted.selectedSymbol, persisted.mode),
          apiClient.fetchTrades(persisted.selectedSymbol, persisted.mode),
        ]);
        if (!active) return;
        setCandles(k);
        setDepth(d);
        setRecentTrades(tr);
      } catch {
        // ignore
      }
    };
    loadChart();
    const id = setInterval(loadChart, 7000);
    return () => {
      active = false;
      clearInterval(id);
    };
  }, [isUnlocked, persisted.selectedSymbol, persisted.selectedTimeframe, persisted.mode]);

  // --- Keep Tracking Trailing SL/TP Loop ---
  useEffect(() => {
    if (!isUnlocked || !persisted.keepTracking.enabled) return;
    const id = setInterval(async () => {
      const state = persistedRef.current;
      if (!state.keepTracking.enabled || !state.keepTracking.trailingSlEnabled) return;

      if (state.mode === 'PAPER') {
        let adjusted = false;
        const nextPositions = state.paperPositions.map((pos) => {
          const res = evaluateKeepTrackingAdjustment({
            side: pos.side,
            entryPrice: pos.entryPrice,
            markPrice: pos.markPrice,
            currentSl: pos.stopLoss,
            currentTp: pos.takeProfit,
            breakEvenTriggerPct: state.keepTracking.breakEvenTriggerPct,
            trailingLockRatio: state.keepTracking.trailingLockRatio,
            dynamicTpExtendEnabled: state.keepTracking.dynamicTpExtendEnabled,
          });
          if (res.shouldUpdate) {
            adjusted = true;
            addAiActivity({
              kind: 'KEEP_TRACKING',
              symbol: pos.symbol,
              title: `Keep Tracking Adjusted ${pos.symbol}`,
              detail: res.reason,
            });
            return { ...pos, stopLoss: res.newStopLoss, takeProfit: res.newTakeProfit };
          }
          return pos;
        });
        if (adjusted) {
          setPersisted((prev) => ({
            ...prev,
            paperPositions: nextPositions,
            keepTracking: { ...prev.keepTracking, lastRunAt: Date.now() },
          }));
        }
      } else if (livePositions.length > 0) {
        const env: 'LIVE' | 'TESTNET' = state.mode === 'TESTNET' ? 'TESTNET' : 'LIVE';
        for (const pos of livePositions) {
          const slOrder = liveOpenOrders.find((o: any) => o.symbol === pos.symbol && o.type === 'STOP_MARKET');
          const tpOrder = liveOpenOrders.find((o: any) => o.symbol === pos.symbol && o.type === 'TAKE_PROFIT_MARKET');
          const currentSl = slOrder ? parseFloat(slOrder.stopPrice || '0') : 0;
          const currentTp = tpOrder ? parseFloat(tpOrder.stopPrice || '0') : 0;
          const res = evaluateKeepTrackingAdjustment({
            side: pos.side,
            entryPrice: pos.entryPrice,
            markPrice: pos.markPrice,
            currentSl,
            currentTp,
            breakEvenTriggerPct: state.keepTracking.breakEvenTriggerPct,
            trailingLockRatio: state.keepTracking.trailingLockRatio,
            dynamicTpExtendEnabled: state.keepTracking.dynamicTpExtendEnabled,
          });
          if (res.shouldUpdate) {
            try {
              await apiClient.updateBinanceProtection(pos.symbol, pos.side, res.newStopLoss, res.newTakeProfit, env);
              addAiActivity({
                kind: 'KEEP_TRACKING',
                symbol: pos.symbol,
                title: `Keep Tracking Adjusted ${env} ${pos.symbol}`,
                detail: res.reason,
              });
              setPersisted((prev) => ({
                ...prev,
                keepTracking: { ...prev.keepTracking, lastRunAt: Date.now() },
              }));
            } catch {
              // ignore transient exchange update error
            }
          }
        }
      }
    }, 15_000);
    return () => clearInterval(id);
  }, [isUnlocked, persisted.keepTracking.enabled, addAiActivity, livePositions, liveOpenOrders]);

  // --- Order Execution ---
  const placeOrder = useCallback(
    async (input: PlaceOrderInput): Promise<boolean> => {
      const state = persistedRef.current;
      const ticker = tickers.find((t) => t.symbol === input.symbol);
      const refPrice =
        input.orderType === 'MARKET'
          ? ticker?.lastPrice || candles.at(-1)?.close || 0
          : input.limitPrice || input.stopPrice || ticker?.lastPrice || 0;

      const openCount = state.mode === 'PAPER' ? state.paperPositions.length : livePositions.length;
      const riskResult = validateDeterministicRisk({
        symbol: input.symbol,
        side: input.side,
        entryPrice: refPrice,
        stopLoss: input.stopLoss,
        takeProfit: input.takeProfit,
        quantity: input.quantity,
        leverage: input.leverage,
        availableBalanceUsdt: availableMargin,
        equityUsdt: totalEquity,
        openPositionsCount: openCount,
        dailyRealizedPnlUsdt: dailyRealizedPnl,
        isReduceOnly: input.reduceOnly,
        riskConfig: state.riskConfig,
      });

      if (!riskResult.approved) {
        const msg = riskResult.reasons[0] || 'Order blocked by Risk Guardrails.';
        showToast(msg, 'error');
        addNotification({
          category: 'RISK',
          title: `Risk Block: ${input.symbol}`,
          message: riskResult.reasons.join(' | '),
          symbol: input.symbol,
          severity: 'WARNING',
        });
        return false;
      }

      if (state.mode === 'PAPER') {
        const lev = state.riskConfig.noLeverageMode ? 1 : input.leverage;
        if (input.orderType === 'MARKET') {
          const marginUsed = (refPrice * input.quantity) / Math.max(1, lev);
          const fee = refPrice * input.quantity * 0.0004;
          const liq = calculateLiquidationPrice(input.side, refPrice, lev);
          const pos: PaperPosition = {
            id: `pos_${Date.now()}_${Math.random().toString(36).slice(2, 5)}`,
            symbol: input.symbol,
            side: input.side,
            quantity: input.quantity,
            entryPrice: refPrice,
            markPrice: refPrice,
            leverage: lev,
            marginType: input.marginType,
            marginUsed,
            stopLoss: input.stopLoss,
            takeProfit: input.takeProfit,
            liquidationPrice: liq,
            unrealizedPnl: -fee,
            unrealizedPnlPct: marginUsed > 0 ? (-fee / marginUsed) * 100 : 0,
            openedAt: Date.now(),
            source: input.source || 'MANUAL',
          };
          setPersisted((prev) => ({
            ...prev,
            capitalConfig: {
              ...prev.capitalConfig,
              paperBalanceUsdt: Math.max(0, prev.capitalConfig.paperBalanceUsdt - fee),
            },
            paperPositions: [pos, ...prev.paperPositions],
            tradeHistory: [
              {
                id: `tr_${Date.now()}`,
                symbol: input.symbol,
                side: input.side,
                action: 'OPEN' as const,
                quantity: input.quantity,
                entryPrice: refPrice,
                realizedPnl: -fee,
                fee,
                leverage: lev,
                mode: 'PAPER' as const,
                source: input.source || 'MANUAL',
                timestamp: Date.now(),
              },
              ...prev.tradeHistory,
            ].slice(0, 200),
          }));
          showToast(`Paper ${input.side} ${input.symbol} executed @ $${refPrice.toFixed(4)}`, 'success');
          addNotification({
            category: 'TRADE',
            title: `Opened ${input.symbol} ${input.side}`,
            message: `${input.quantity} @ $${refPrice.toFixed(4)} (${lev}x)`,
            symbol: input.symbol,
            severity: 'SUCCESS',
          });
          return true;
        } else {
          const ord: OpenOrderRecord = {
            id: `ord_${Date.now()}_${Math.random().toString(36).slice(2, 5)}`,
            symbol: input.symbol,
            side: input.side === 'LONG' ? 'BUY' : 'SELL',
            positionSide: input.side,
            type: input.orderType,
            quantity: input.quantity,
            price: input.limitPrice || refPrice,
            stopPrice: input.stopPrice,
            leverage: lev,
            marginType: input.marginType,
            reduceOnly: Boolean(input.reduceOnly),
            stopLoss: input.stopLoss,
            takeProfit: input.takeProfit,
            status: 'NEW',
            mode: 'PAPER',
            createdAt: Date.now(),
          };
          setPersisted((prev) => ({ ...prev, paperOrders: [ord, ...prev.paperOrders] }));
          showToast(`Paper ${input.orderType} order placed for ${input.symbol}`, 'success');
          return true;
        }
      } else {
        // LIVE / TESTNET Execution via Express HMAC Signed Client
        const env: 'LIVE' | 'TESTNET' = state.mode === 'TESTNET' ? 'TESTNET' : 'LIVE';
        try {
          await apiClient.placeBinanceOrder({
            symbol: input.symbol,
            side: input.side === 'LONG' ? 'BUY' : 'SELL',
            type: input.orderType === 'STOP_LIMIT' ? 'STOP' : input.orderType,
            quantity: input.quantity,
            price: input.limitPrice,
            stopPrice: input.stopPrice,
            reduceOnly: input.reduceOnly,
            stopLoss: input.stopLoss,
            takeProfit: input.takeProfit,
            leverage: input.leverage,
            marginType: input.marginType,
            environment: env,
          });
          showToast(`Binance ${env} ${input.side} order submitted for ${input.symbol}`, 'success');
          addNotification({
            category: 'TRADE',
            title: `${env} Order: ${input.symbol}`,
            message: `${input.side} ${input.quantity} (${input.leverage}x)`,
            symbol: input.symbol,
            severity: 'SUCCESS',
          });
          await refreshLiveAccount();
          return true;
        } catch (err) {
          showToast((err as Error).message, 'error');
          return false;
        }
      }
    },
    [tickers, candles, livePositions.length, availableMargin, totalEquity, dailyRealizedPnl, showToast, addNotification, refreshLiveAccount]
  );

  const closePosition = useCallback(
    async (symbol: string, idOrQty?: string | number) => {
      const state = persistedRef.current;
      if (state.mode === 'PAPER') {
        const pos = state.paperPositions.find((p) => (typeof idOrQty === 'string' ? p.id === idOrQty : p.symbol === symbol));
        if (!pos) return;
        const ticker = tickers.find((t) => t.symbol === pos.symbol);
        const exitPrice = ticker?.lastPrice || pos.markPrice;
        const rawPnl =
          pos.side === 'LONG' ? (exitPrice - pos.entryPrice) * pos.quantity : (pos.entryPrice - exitPrice) * pos.quantity;
        const fee = (pos.entryPrice + exitPrice) * pos.quantity * 0.0004;
        const netPnl = rawPnl - fee;
        setPersisted((prev) => ({
          ...prev,
          capitalConfig: {
            ...prev.capitalConfig,
            paperBalanceUsdt: Math.max(0, prev.capitalConfig.paperBalanceUsdt + netPnl),
          },
          paperPositions: prev.paperPositions.filter((p) => p.id !== pos.id),
          tradeHistory: [
            {
              id: `tr_${Date.now()}_${Math.random().toString(36).slice(2, 5)}`,
              symbol: pos.symbol,
              side: pos.side,
              action: 'CLOSE' as const,
              quantity: pos.quantity,
              entryPrice: pos.entryPrice,
              exitPrice,
              realizedPnl: netPnl,
              fee,
              leverage: pos.leverage,
              mode: 'PAPER' as const,
              source: pos.source,
              timestamp: Date.now(),
            },
            ...prev.tradeHistory,
          ].slice(0, 200),
        }));
        showToast(`Closed ${pos.symbol} (${netPnl >= 0 ? '+' : ''}$${netPnl.toFixed(2)})`, netPnl >= 0 ? 'success' : 'info');
      } else {
        const env: 'LIVE' | 'TESTNET' = state.mode === 'TESTNET' ? 'TESTNET' : 'LIVE';
        const pos = livePositions.find((p) => p.symbol === symbol);
        if (!pos) return;
        try {
          await apiClient.closeBinancePosition(pos.symbol, pos.side, pos.quantity, env);
          showToast(`Closed ${env} ${pos.symbol} position`, 'success');
          await refreshLiveAccount();
        } catch (err) {
          showToast((err as Error).message, 'error');
        }
      }
    },
    [tickers, livePositions, showToast, refreshLiveAccount]
  );

  const closeAllPositions = useCallback(async () => {
    const state = persistedRef.current;
    if (state.mode === 'PAPER') {
      for (const pos of [...state.paperPositions]) {
        await closePosition(pos.symbol, pos.id);
      }
    } else {
      for (const pos of [...livePositions]) {
        await closePosition(pos.symbol, pos.quantity);
      }
    }
  }, [closePosition, livePositions]);

  const cancelOpenOrder = useCallback(
    async (idOrSymbol: string, orderId?: string) => {
      const state = persistedRef.current;
      if (state.mode === 'PAPER') {
        setPersisted((prev) => ({
          ...prev,
          paperOrders: prev.paperOrders.filter((o) => o.id !== idOrSymbol),
        }));
        showToast('Paper order canceled', 'info');
      } else if (orderId) {
        const env: 'LIVE' | 'TESTNET' = state.mode === 'TESTNET' ? 'TESTNET' : 'LIVE';
        try {
          await apiClient.cancelBinanceOrder(idOrSymbol, orderId, env);
          showToast(`Canceled ${idOrSymbol} order #${orderId}`, 'info');
          await refreshLiveAccount();
        } catch (err) {
          showToast((err as Error).message, 'error');
        }
      }
    },
    [showToast, refreshLiveAccount]
  );

  // --- Autonomous AI Pipeline & Ranked Candidates ---
  const executeAiDecision = useCallback(
    async (decision: AiDecisionRecord): Promise<boolean> => {
      if (decision.action !== 'OPEN_LONG' && decision.action !== 'OPEN_SHORT') return false;
      const state = persistedRef.current;
      const side: 'LONG' | 'SHORT' = decision.action === 'OPEN_LONG' ? 'LONG' : 'SHORT';
      const lev = state.riskConfig.noLeverageMode ? 1 : Math.min(state.riskConfig.maxLeverage, decision.leverage || 3);
      const elig = checkMinimumOrderEligibility({
        symbol: decision.symbol,
        price: decision.entryPrice,
        availableBalance: availableMargin,
        leverage: lev,
        filter: filters[decision.symbol],
        maxAllocationPct: state.capitalConfig.maxAllocationPerTradePct,
      });
      if (!elig.eligible) {
        showToast(elig.reasons[0] || 'Ineligible for execution', 'error');
        return false;
      }
      const ok = await placeOrder({
        symbol: decision.symbol,
        side,
        orderType: 'MARKET',
        quantity: elig.suggestedQuantity,
        leverage: lev,
        marginType: 'ISOLATED',
        stopLoss: decision.stopLoss,
        takeProfit: decision.takeProfit,
        source: 'AI',
      });
      if (ok) {
        setPersisted((prev) => ({
          ...prev,
          aiDecisions: prev.aiDecisions.map((d) => (d.id === decision.id ? { ...d, executed: true } : d)),
        }));
        addAiActivity({
          kind: 'EXECUTION',
          symbol: decision.symbol,
          title: `AI Executed ${decision.action}`,
          detail: `${elig.suggestedQuantity} ${decision.symbol} @ $${decision.entryPrice.toFixed(4)} (${lev}x)`,
        });
      }
      return ok;
    },
    [availableMargin, filters, placeOrder, showToast, addAiActivity]
  );

  const scanMarketsNow = useCallback(
    async (triggerAi = true) => {
      if (isScanning) return;
      setIsScanning(true);
      try {
        const state = persistedRef.current;
        const pool = (tickers.length > 0 ? tickers : []).slice(0, 12);
        const topSymbols = pool.length > 0 ? pool : [{ symbol: state.selectedSymbol, lastPrice: candles.at(-1)?.close || 100, priceChangePercent: 0, quoteVolume: 1e8, volume: 1e5, highPrice: 0, lowPrice: 0, fundingRate: 0.0001, markPrice: 0, nextFundingTime: 0 }];

        // Fetch klines for top 6 liquid symbols in parallel
        const targetPool = topSymbols.slice(0, 6);
        const klineArrays = await Promise.all(
          targetPool.map((t) => apiClient.fetchKlines(t.symbol, state.selectedTimeframe, 100, state.mode).catch(() => []))
        );

        const activeStrat = state.strategies.find((s) => s.isActive) || state.strategies[0];
        const lev = state.riskConfig.noLeverageMode ? 1 : Math.min(state.riskConfig.maxLeverage, 5);

        const candidates: RankedCandidate[] = targetPool.map((t, idx) => {
          const ks = klineArrays[idx];
          const snap = analyzeTechnicalSnapshot(t.symbol, ks);
          const price = t.lastPrice || snap.price;
          const elig = checkMinimumOrderEligibility({
            symbol: t.symbol,
            price,
            availableBalance: availableMargin,
            leverage: lev,
            filter: filters[t.symbol],
            maxAllocationPct: state.capitalConfig.maxAllocationPerTradePct,
          });
          const suggestedSide: 'LONG' | 'SHORT' = snap.quantScore >= 0 ? 'LONG' : 'SHORT';
          const compositeRank = Math.abs(snap.quantScore) + (snap.adx14 > 25 ? 12 : 0) + (elig.eligible ? 10 : -20);
          return {
            symbol: t.symbol,
            lastPrice: price,
            priceChangePercent: t.priceChangePercent,
            quoteVolume: t.quoteVolume,
            fundingRate: t.fundingRate,
            snapshot: { ...snap, price },
            eligible: elig.eligible,
            eligibilityReason: elig.eligible ? `Eligible (${elig.suggestedQuantity})` : elig.reasons[0] || 'Insufficient margin',
            suggestedSide,
            compositeRank,
          };
        });

        candidates.sort((a, b) => b.compositeRank - a.compositeRank);
        setRankedCandidates(candidates);
        addAiActivity({
          kind: 'SCAN',
          title: `Quant Pipeline Ranked ${candidates.length} Contracts`,
          detail: `Top signal: ${candidates[0]?.symbol || 'N/A'} (Score ${candidates[0]?.snapshot.quantScore ?? 0})`,
        });

        if (triggerAi && candidates.length > 0) {
          const aiRes = await apiClient.analyzeMarketsWithAi(
            {
              candidates: candidates.map((c) => ({
                symbol: c.symbol,
                price: c.lastPrice,
                change24hPct: c.priceChangePercent,
                fundingRate: c.fundingRate,
                quantScore: c.snapshot.quantScore,
                rsi14: Number(c.snapshot.rsi14.toFixed(1)),
                ema9: Number(c.snapshot.ema9.toFixed(4)),
                ema21: Number(c.snapshot.ema21.toFixed(4)),
                ema50: Number(c.snapshot.ema50.toFixed(4)),
                macdHist: Number(c.snapshot.macdHist.toFixed(5)),
                atr14: Number(c.snapshot.atr14.toFixed(4)),
                adx14: Number(c.snapshot.adx14.toFixed(1)),
                vwap: Number(c.snapshot.vwap.toFixed(4)),
                support: Number(c.snapshot.support.toFixed(4)),
                resistance: Number(c.snapshot.resistance.toFixed(4)),
                eligible: c.eligible,
              })),
              accountState: {
                mode: state.mode,
                totalEquity,
                availableMargin,
                openPositions: state.mode === 'PAPER' ? state.paperPositions.length : livePositions.length,
              },
              riskConfig: state.riskConfig,
              autonomyMode: state.settings.autonomyMode,
              activeStrategy: activeStrat,
              model: state.settings.aiModel,
            },
            state.settings.workerUrl,
            state.settings.workerToken
          );

          setMarketSentiment(aiRes.marketSentiment || 'NEUTRAL');
          setAiAnalysisSummary(aiRes.analysisSummary || 'AI market evaluation complete.');

          const newDecisions: AiDecisionRecord[] = [];
          for (const d of aiRes.decisions || []) {
            const cand = candidates.find((c) => c.symbol === d.symbol) || candidates[0];
            const proposedSide: 'LONG' | 'SHORT' = d.action === 'OPEN_SHORT' ? 'SHORT' : 'LONG';
            const gate = evaluateStrategyGate(activeStrat, cand.snapshot, proposedSide, Number(d.confidence || 0));
            const rec: AiDecisionRecord = {
              id: `dec_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
              symbol: d.symbol,
              action: d.action || 'HOLD',
              confidence: Number(d.confidence || 0),
              entryPrice: Number(d.entryPrice || cand.lastPrice),
              stopLoss: Number(d.stopLoss || 0),
              takeProfit: Number(d.takeProfit || 0),
              riskRewardRatio: Number(d.riskRewardRatio || 0),
              leverage: Number(d.leverage || 3),
              rationale: d.rationale || '',
              modelUsed: aiRes.modelUsed || state.settings.aiModel,
              mode: state.mode,
              executed: false,
              gateStatus: gate.passed ? 'GATE_PASSED' : 'GATE_ADVISORY',
              timestamp: Date.now(),
            };
            newDecisions.push(rec);
            addAiActivity({
              kind: 'DECISION',
              symbol: rec.symbol,
              title: `${rec.symbol}: ${rec.action} (${rec.confidence}%)`,
              detail: rec.rationale,
            });
          }

          setPersisted((prev) => ({
            ...prev,
            aiDecisions: [...newDecisions, ...prev.aiDecisions].slice(0, 100),
          }));

          // Auto-execute in FULL_AUTO mode if gate & confidence pass
          if (state.settings.autonomyMode === 'FULL_AUTO' && aiEngineRunning) {
            const topPlay = newDecisions.find(
              (d) =>
                (d.action === 'OPEN_LONG' || d.action === 'OPEN_SHORT') &&
                d.confidence >= state.riskConfig.minAiConfidence &&
                d.gateStatus === 'GATE_PASSED'
            );
            if (topPlay) {
              await executeAiDecision(topPlay);
            }
          }
        }
      } catch (err) {
        const msg = (err as Error).message;
        addAiActivity({ kind: 'ERROR', title: 'AI Scan Issue', detail: msg });
        showToast(msg, 'error');
      } finally {
        setIsScanning(false);
      }
    },
    [
      isScanning,
      tickers,
      candles,
      availableMargin,
      filters,
      totalEquity,
      livePositions.length,
      aiEngineRunning,
      addAiActivity,
      showToast,
      executeAiDecision,
    ]
  );

  // Autonomous Engine Loop
  useEffect(() => {
    if (!isUnlocked || !aiEngineRunning) return;
    scanMarketsNow(true);
    const intervalMs = Math.max(15, persisted.settings.autoLoopIntervalSec) * 1000;
    const id = setInterval(() => {
      scanMarketsNow(true);
    }, intervalMs);
    return () => clearInterval(id);
  }, [isUnlocked, aiEngineRunning, persisted.settings.autoLoopIntervalSec]);

  const startAiEngine = useCallback(() => {
    setAiEngineRunning(true);
    addAiActivity({ kind: 'SCAN', title: 'Autonomous AI Engine Started', detail: `Mode: ${persisted.settings.autonomyMode}` });
    showToast(`Autonomous AI Engine started (${persisted.settings.autonomyMode})`, 'success');
  }, [persisted.settings.autonomyMode, addAiActivity, showToast]);

  const stopAiEngine = useCallback(() => {
    setAiEngineRunning(false);
    addAiActivity({ kind: 'GUARDRAIL', title: 'Autonomous AI Engine Paused', detail: 'Paused by operator' });
    showToast('Autonomous AI Engine stopped', 'info');
  }, [addAiActivity, showToast]);

  const emergencyStop = useCallback(async () => {
    setAiEngineRunning(false);
    await closeAllPositions();
    addNotification({
      category: 'RISK',
      title: 'EMERGENCY STOP TRIGGERED',
      message: 'AI Engine halted and all active positions closed at market.',
      severity: 'CRITICAL',
    });
    showToast('EMERGENCY STOP: Engine halted & positions closed.', 'error');
  }, [closeAllPositions, addNotification, showToast]);

  // --- Vision & Chat ---
  const analyzeChartImage = useCallback(
    async (imageBase64: string, mimeType: string, symbol: string, tf: string) => {
      setIsAnalyzingVision(true);
      try {
        const state = persistedRef.current;
        const res = await apiClient.analyzeChartVision(
          {
            imageBase64,
            mimeType,
            symbol,
            timeframe: tf,
            accountEquity: totalEquity,
            model: state.settings.aiModel,
          },
          state.settings.workerUrl,
          state.settings.workerToken
        );
        setChartVisionResult({
          ...res.analysis,
          modelUsed: res.modelUsed,
          analyzedAt: Date.now(),
        });
        showToast('Chart Vision breakdown ready', 'success');
      } catch (err) {
        showToast((err as Error).message, 'error');
      } finally {
        setIsAnalyzingVision(false);
      }
    },
    [totalEquity, showToast]
  );

  const sendChatMessage = useCallback(
    async (msg: string) => {
      const userMsg: AiChatMessage = {
        id: `m_${Date.now()}_u`,
        role: 'user',
        content: msg,
        timestamp: Date.now(),
      };
      setPersisted((prev) => ({ ...prev, chatMessages: [...prev.chatMessages, userMsg].slice(-40) }));
      setIsChatting(true);
      try {
        const state = persistedRef.current;
        const ticker = tickers.find((t) => t.symbol === state.selectedSymbol);
        const res = await apiClient.chatWithAi(
          {
            message: msg,
            history: state.chatMessages.slice(-8).map((m) => ({ role: m.role, content: m.content })),
            marketContext: {
              mode: state.mode,
              symbol: state.selectedSymbol,
              markPrice: ticker?.lastPrice,
              change24hPct: ticker?.priceChangePercent,
              totalEquity,
              availableMargin,
              openPositions: state.mode === 'PAPER' ? state.paperPositions.length : livePositions.length,
              topCandidate: rankedCandidates[0]
                ? {
                    symbol: rankedCandidates[0].symbol,
                    quantScore: rankedCandidates[0].snapshot.quantScore,
                    rsi14: rankedCandidates[0].snapshot.rsi14,
                  }
                : null,
            },
            model: state.settings.aiModel,
          },
          state.settings.workerUrl,
          state.settings.workerToken
        );
        const botMsg: AiChatMessage = {
          id: `m_${Date.now()}_a`,
          role: 'assistant',
          content: res.reply,
          modelUsed: res.modelUsed,
          timestamp: Date.now(),
        };
        setPersisted((prev) => ({ ...prev, chatMessages: [...prev.chatMessages, botMsg].slice(-40) }));
      } catch (err) {
        showToast((err as Error).message, 'error');
      } finally {
        setIsChatting(false);
      }
    },
    [tickers, totalEquity, availableMargin, livePositions.length, rankedCandidates, showToast]
  );

  const clearChat = useCallback(() => {
    setPersisted((prev) => ({ ...prev, chatMessages: [] }));
  }, []);

  // --- Binance Connect & Diagnostics ---
  const connectBinance = useCallback(
    async (apiKey: string, apiSecret: string, env: 'LIVE' | 'TESTNET') => {
      try {
        await apiClient.connectBinance(apiKey, apiSecret, env);
        await refreshBinanceStatus();
        await refreshLiveAccount();
        showToast(`Binance ${env} API verified & stored in encrypted server vault.`, 'success');
        return true;
      } catch (err) {
        showToast((err as Error).message, 'error');
        return false;
      }
    },
    [refreshBinanceStatus, refreshLiveAccount, showToast]
  );

  const disconnectBinance = useCallback(
    async (env: 'LIVE' | 'TESTNET') => {
      await apiClient.disconnectBinance(env);
      await refreshBinanceStatus();
      if (env === 'LIVE' || env === 'TESTNET') {
        setLiveAssets([]);
        setLivePositions([]);
        setLiveBalanceUsdt(0);
      }
      showToast(`Disconnected Binance ${env} credentials.`, 'info');
    },
    [refreshBinanceStatus, showToast]
  );

  const runDiagnostics = useCallback(
    async (env: 'LIVE' | 'TESTNET') => {
      try {
        const res = await apiClient.runBinanceDiagnostics(env);
        setDiagnostics(res.checks || []);
      } catch (err) {
        showToast((err as Error).message, 'error');
      }
    },
    [showToast]
  );

  // --- Strategies & Backtesting ---
  const activateStrategy = useCallback(
    (id: string) => {
      setPersisted((prev) => ({
        ...prev,
        strategies: prev.strategies.map((s) => ({ ...s, isActive: s.id === id })),
      }));
      showToast('Active trading strategy updated', 'success');
    },
    [showToast]
  );

  const saveCustomStrategy = useCallback(
    (s: Omit<StrategyDefinition, 'id'>) => {
      const created: StrategyDefinition = { ...s, id: `strat_${Date.now()}`, isBuiltin: false };
      setPersisted((prev) => ({
        ...prev,
        strategies: [
          created,
          ...prev.strategies.map((existing) => (created.isActive ? { ...existing, isActive: false } : existing)),
        ],
      }));
      showToast(`Strategy "${created.name}" saved`, 'success');
    },
    [showToast]
  );

  const deleteStrategy = useCallback((id: string) => {
    setPersisted((prev) => {
      const filtered = prev.strategies.filter((s) => s.id !== id || s.isBuiltin);
      if (!filtered.some((s) => s.isActive) && filtered.length > 0) {
        filtered[0] = { ...filtered[0], isActive: true };
      }
      return { ...prev, strategies: filtered };
    });
  }, []);

  const runStrategyBacktest = useCallback(
    async (strategyId: string, symbol: string): Promise<BacktestReport | null> => {
      const strat = persistedRef.current.strategies.find((s) => s.id === strategyId);
      if (!strat) return null;
      try {
        const ks = await apiClient.fetchKlines(symbol, strat.timeframe, 300, persistedRef.current.mode);
        const report = runWalkForwardBacktest(strat, symbol, ks);
        setPersisted((prev) => ({
          ...prev,
          backtestReports: [report, ...prev.backtestReports].slice(0, 20),
        }));
        showToast(`Backtest complete for ${strat.name} on ${symbol}`, 'success');
        return report;
      } catch (err) {
        showToast((err as Error).message, 'error');
        return null;
      }
    },
    [showToast]
  );

  // --- Mutators ---
  const setMode = useCallback((m: AppMode) => setPersisted((p) => ({ ...p, mode: m })), []);
  const setSelectedSymbol = useCallback((s: string) => setPersisted((p) => ({ ...p, selectedSymbol: s.toUpperCase() })), []);
  const setSelectedTimeframe = useCallback((tf: string) => setPersisted((p) => ({ ...p, selectedTimeframe: tf })), []);
  const toggleWatchlist = useCallback((symbol: string) => {
    setPersisted((p) => ({
      ...p,
      watchlist: p.watchlist.includes(symbol) ? p.watchlist.filter((x) => x !== symbol) : [...p.watchlist, symbol],
    }));
  }, []);

  const updateRiskConfig = useCallback(
    (patch: Partial<RiskConfig>) => setPersisted((p) => ({ ...p, riskConfig: { ...p.riskConfig, ...patch } })),
    []
  );
  const updateCapitalConfig = useCallback(
    (patch: Partial<CapitalConfig>) => setPersisted((p) => ({ ...p, capitalConfig: { ...p.capitalConfig, ...patch } })),
    []
  );
  const resetPaperAccount = useCallback(
    (startingBalance = 10000) => {
      const bal = Math.max(100, startingBalance);
      setPersisted((p) => ({
        ...p,
        capitalConfig: { ...p.capitalConfig, initialPaperCapital: bal, paperBalanceUsdt: bal },
        paperPositions: [],
        paperOrders: [],
        equityHistory: [{ timestamp: Date.now(), equity: bal }],
      }));
      showToast(`Paper vault reset to ${bal.toLocaleString()} USDT`, 'success');
    },
    [showToast]
  );
  const updateKeepTracking = useCallback(
    (patch: Partial<KeepTrackingConfig>) => setPersisted((p) => ({ ...p, keepTracking: { ...p.keepTracking, ...patch } })),
    []
  );
  const updateSettings = useCallback(
    (patch: Partial<AppSettingsState>) => setPersisted((p) => ({ ...p, settings: { ...p.settings, ...patch } })),
    []
  );

  const unreadNotificationsCount = useMemo(
    () => persisted.notifications.filter((n) => !n.read).length,
    [persisted.notifications]
  );
  const markAllNotificationsRead = useCallback(
    () => setPersisted((p) => ({ ...p, notifications: p.notifications.map((n) => ({ ...n, read: true })) })),
    []
  );
  const clearNotifications = useCallback(() => setPersisted((p) => ({ ...p, notifications: [] })), []);

  const addPriceAlert = useCallback(
    (symbol: string, condition: 'ABOVE' | 'BELOW', targetPrice: number) => {
      setPersisted((p) => ({
        ...p,
        priceAlerts: [
          { id: `al_${Date.now()}`, symbol, condition, targetPrice, active: true, createdAt: Date.now() },
          ...p.priceAlerts,
        ],
      }));
      showToast(`Alert created: ${symbol} ${condition} $${targetPrice}`, 'success');
    },
    [showToast]
  );
  const deletePriceAlert = useCallback(
    (id: string) => setPersisted((p) => ({ ...p, priceAlerts: p.priceAlerts.filter((a) => a.id !== id) })),
    []
  );

  const addJournalEntry = useCallback(
    (entry: Omit<JournalEntry, 'id' | 'createdAt'>) => {
      setPersisted((p) => ({
        ...p,
        journalEntries: [{ ...entry, id: `j_${Date.now()}`, createdAt: Date.now() }, ...p.journalEntries],
      }));
      showToast('Journal entry logged', 'success');
    },
    [showToast]
  );
  const deleteJournalEntry = useCallback(
    (id: string) => setPersisted((p) => ({ ...p, journalEntries: p.journalEntries.filter((j) => j.id !== id) })),
    []
  );

  const toggleWidget = useCallback((id: DashboardWidgetConfig['id']) => {
    setPersisted((p) => ({
      ...p,
      widgets: p.widgets.map((w) => (w.id === id ? { ...w, visible: !w.visible } : w)),
    }));
  }, []);

  const moveWidget = useCallback((id: DashboardWidgetConfig['id'], dir: 'UP' | 'DOWN') => {
    setPersisted((p) => {
      const idx = p.widgets.findIndex((w) => w.id === id);
      if (idx === -1) return p;
      const target = dir === 'UP' ? idx - 1 : idx + 1;
      if (target < 0 || target >= p.widgets.length) return p;
      const copy = [...p.widgets];
      const [item] = copy.splice(idx, 1);
      copy.splice(target, 0, item);
      return { ...p, widgets: copy };
    });
  }, []);

  const resetWidgets = useCallback(() => setPersisted((p) => ({ ...p, widgets: DEFAULT_WIDGETS })), []);

  const value: TradingContextValue = {
    isUnlocked,
    unlockWithPin,
    lockTerminal,
    route,
    navigate,
    tradeDraft,
    openTradeWithDraft,
    clearTradeDraft,
    banner,
    dismissBanner,
    showToast,
    mode: persisted.mode,
    setMode,
    selectedSymbol: persisted.selectedSymbol,
    setSelectedSymbol,
    selectedTimeframe: persisted.selectedTimeframe,
    setSelectedTimeframe,
    tickers,
    tickerSource,
    wsConnected,
    candles,
    depth,
    recentTrades,
    filters,
    watchlist: persisted.watchlist,
    toggleWatchlist,
    binanceStatus,
    liveBalanceUsdt,
    liveAvailableUsdt,
    liveUnrealizedPnl,
    liveAssets,
    livePositions,
    liveOpenOrders,
    diagnostics,
    connectBinance,
    disconnectBinance,
    refreshLiveAccount,
    runDiagnostics,
    riskConfig: persisted.riskConfig,
    updateRiskConfig,
    capitalConfig: persisted.capitalConfig,
    updateCapitalConfig,
    resetPaperAccount,
    keepTracking: persisted.keepTracking,
    updateKeepTracking,
    settings: persisted.settings,
    updateSettings,
    paperPositions: persisted.paperPositions,
    paperOrders: persisted.paperOrders,
    tradeHistory: persisted.tradeHistory,
    equityHistory: persisted.equityHistory,
    totalEquity,
    availableMargin,
    totalUnrealizedPnl,
    dailyRealizedPnl,
    rankedCandidates,
    selectedEligibility,
    marketSentiment,
    aiAnalysisSummary,
    aiEngineRunning,
    isScanning,
    startAiEngine,
    stopAiEngine,
    emergencyStop,
    scanMarketsNow,
    aiDecisions: persisted.aiDecisions,
    aiActivity: persisted.aiActivity,
    executeAiDecision,
    chartVisionResult,
    isAnalyzingVision,
    analyzeChartImage,
    chatMessages: persisted.chatMessages,
    isChatting,
    sendChatMessage,
    clearChat,
    placeOrder,
    cancelOpenOrder,
    closePosition,
    closeAllPositions,
    strategies: persisted.strategies,
    backtestReports: persisted.backtestReports,
    activateStrategy,
    saveCustomStrategy,
    deleteStrategy,
    runStrategyBacktest,
    notifications: persisted.notifications,
    unreadNotificationsCount,
    markAllNotificationsRead,
    clearNotifications,
    priceAlerts: persisted.priceAlerts,
    addPriceAlert,
    deletePriceAlert,
    journalEntries: persisted.journalEntries,
    addJournalEntry,
    deleteJournalEntry,
    widgets: persisted.widgets,
    toggleWidget,
    moveWidget,
    resetWidgets,
  };

  return <TradingContext.Provider value={value}>{children}</TradingContext.Provider>;
};

export function useTrading(): TradingContextValue {
  const ctx = useContext(TradingContext);
  if (!ctx) throw new Error('useTrading must be used inside TradingProvider');
  return ctx;
}
