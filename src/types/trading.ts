export type AppMode = 'PAPER' | 'TESTNET' | 'LIVE';
export type AutonomyMode = 'ADVISORY' | 'SEMI_AUTO' | 'FULL_AUTO';
export type ThemePreset = 'CYBER_VIOLET' | 'ELECTRIC_BLUE' | 'INSTITUTIONAL';
export type AppLanguage = 'en' | 'ar';
export type DisplayCurrency = 'USDT' | 'USD';

export type AppRoute =
  | 'home'
  | 'markets'
  | 'coin_detail'
  | 'trade'
  | 'ai'
  | 'portfolio'
  | 'strategies'
  | 'tools'
  | 'notifications'
  | 'hub'
  | 'binance_connection'
  | 'ai_agent_config'
  | 'capital_management'
  | 'risk_management'
  | 'app_settings'
  | 'trading_history'
  | 'ai_decision_logs';

export interface Candle {
  openTime: number;
  open: number;
  high: number;
  low: number;
  close: number;
  volume: number;
}

export interface MarketTicker {
  symbol: string;
  lastPrice: number;
  priceChangePercent: number;
  highPrice: number;
  lowPrice: number;
  quoteVolume: number;
  volume: number;
  fundingRate: number;
  markPrice: number;
  nextFundingTime: number;
}

export interface OrderBookLevel {
  price: number;
  quantity: number;
}

export interface MarketTrade {
  id: string;
  price: number;
  quantity: number;
  time: number;
  isBuyerMaker: boolean;
}

export interface SymbolFilter {
  symbol: string;
  tickSize: number;
  stepSize: number;
  minQty: number;
  minNotional: number;
  pricePrecision: number;
  quantityPrecision: number;
}

export interface FuturesAssetBalance {
  asset: string;
  walletBalance: number;
  availableBalance: number;
  unrealizedProfit: number;
  marginBalance: number;
}

export interface PaperPosition {
  id: string;
  symbol: string;
  side: 'LONG' | 'SHORT';
  quantity: number;
  entryPrice: number;
  markPrice: number;
  leverage: number;
  marginType: 'ISOLATED' | 'CROSSED';
  marginUsed: number;
  stopLoss: number;
  takeProfit: number;
  liquidationPrice: number;
  unrealizedPnl: number;
  unrealizedPnlPct: number;
  openedAt: number;
  source: 'MANUAL' | 'AI';
}

export interface LivePosition {
  symbol: string;
  side: 'LONG' | 'SHORT';
  quantity: number;
  entryPrice: number;
  markPrice: number;
  unrealizedPnl: number;
  leverage: number;
  liquidationPrice: number;
  isolatedMargin: number;
  marginType: string;
}

export interface OpenOrderRecord {
  id: string;
  symbol: string;
  side: 'BUY' | 'SELL';
  positionSide: 'LONG' | 'SHORT';
  type: 'LIMIT' | 'STOP_LIMIT' | 'MARKET' | 'STOP_MARKET' | 'TAKE_PROFIT_MARKET';
  quantity: number;
  price: number;
  stopPrice?: number;
  leverage: number;
  marginType: 'ISOLATED' | 'CROSSED';
  reduceOnly: boolean;
  stopLoss?: number;
  takeProfit?: number;
  status: 'NEW' | 'FILLED' | 'CANCELED';
  mode: AppMode;
  createdAt: number;
}

export interface TradeRecord {
  id: string;
  symbol: string;
  side: 'LONG' | 'SHORT';
  action: 'OPEN' | 'CLOSE' | 'LIQUIDATION' | 'SL_HIT' | 'TP_HIT';
  quantity: number;
  entryPrice: number;
  exitPrice?: number;
  realizedPnl: number;
  fee: number;
  leverage: number;
  mode: AppMode;
  source: 'MANUAL' | 'AI';
  timestamp: number;
  note?: string;
}

export interface TechnicalSnapshot {
  symbol: string;
  price: number;
  ema9: number;
  ema21: number;
  ema50: number;
  sma20: number;
  rsi14: number;
  macdLine: number;
  macdSignal: number;
  macdHist: number;
  bbUpper: number;
  bbMiddle: number;
  bbLower: number;
  atr14: number;
  adx14: number;
  vwap: number;
  support: number;
  resistance: number;
  quantScore: number; // -100 to +100
  volatilityAnnualizedPct: number;
  trendLabel: 'STRONG_BULL' | 'BULLISH' | 'NEUTRAL' | 'BEARISH' | 'STRONG_BEAR';
}

export interface RankedCandidate {
  symbol: string;
  lastPrice: number;
  priceChangePercent: number;
  quoteVolume: number;
  fundingRate: number;
  snapshot: TechnicalSnapshot;
  eligible: boolean;
  eligibilityReason: string;
  suggestedSide: 'LONG' | 'SHORT';
  compositeRank: number;
}

export interface OrderEligibilityResult {
  eligible: boolean;
  symbol: string;
  availableBalance: number;
  minNotionalRequired: number;
  minMarginRequired: number;
  suggestedQuantity: number;
  suggestedNotional: number;
  leverageUsed: number;
  reasons: string[];
}

export interface StrategyGateResult {
  passed: boolean;
  strategyName: string;
  checks: Array<{ label: string; passed: boolean; detail: string }>;
}

export interface AiDecisionRecord {
  id: string;
  symbol: string;
  action: 'OPEN_LONG' | 'OPEN_SHORT' | 'HOLD' | 'CLOSE_POSITION';
  confidence: number;
  entryPrice: number;
  stopLoss: number;
  takeProfit: number;
  riskRewardRatio: number;
  leverage: number;
  rationale: string;
  modelUsed: string;
  mode: AppMode;
  executed: boolean;
  gateStatus: string;
  timestamp: number;
}

export interface AiActivityEntry {
  id: string;
  timestamp: number;
  kind: 'SCAN' | 'DECISION' | 'EXECUTION' | 'KEEP_TRACKING' | 'GUARDRAIL' | 'ERROR';
  title: string;
  detail: string;
  symbol?: string;
}

export interface ChartVisionResult {
  symbol: string;
  timeframe: string;
  trendBias: string;
  patternDetected: string;
  action: 'OPEN_LONG' | 'OPEN_SHORT' | 'HOLD';
  confidence: number;
  entryPrice: number;
  stopLoss: number;
  takeProfit: number;
  riskRewardRatio: number;
  supportLevel?: number;
  resistanceLevel?: number;
  analysisSummary: string;
  modelUsed?: string;
  analyzedAt: number;
}

export interface AiChatMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  modelUsed?: string;
  timestamp: number;
}

export interface StrategyDefinition {
  id: string;
  name: string;
  description: string;
  timeframe: string;
  emaFast: number;
  emaSlow: number;
  rsiBuyMax: number;
  rsiSellMin: number;
  minAdx: number;
  stopAtrMult: number;
  tpRiskReward: number;
  minConfidence: number;
  isActive: boolean;
  isBuiltin?: boolean;
}

export interface BacktestReport {
  id: string;
  strategyId: string;
  strategyName: string;
  symbol: string;
  timeframe: string;
  totalTrades: number;
  winRatePct: number;
  profitFactor: number;
  totalReturnPct: number;
  maxDrawdownPct: number;
  sharpeRatio: number;
  inSampleReturnPct: number;
  outSampleReturnPct: number;
  equityCurve: number[];
  runAt: number;
}

export interface KeepTrackingConfig {
  enabled: boolean;
  trailingSlEnabled: boolean;
  breakEvenTriggerPct: number;
  trailingLockRatio: number;
  dynamicTpExtendEnabled: boolean;
  lastRunAt: number;
}

export interface RiskConfig {
  maxRiskPerTradePct: number;
  maxOpenPositions: number;
  maxLeverage: number;
  dailyLossLimitPct: number;
  minRiskRewardRatio: number;
  minAiConfidence: number;
  allowMarginShort: boolean;
  autoAttachSlTp: boolean;
  noLeverageMode: boolean;
}

export interface CapitalConfig {
  initialPaperCapital: number;
  paperBalanceUsdt: number;
  maxAllocationPerTradePct: number;
  reserveBufferPct: number;
  compoundProfits: boolean;
}

export interface NotificationItem {
  id: string;
  category: 'TRADE' | 'AI' | 'RISK' | 'ALERT' | 'SYSTEM';
  title: string;
  message: string;
  symbol?: string;
  severity: 'INFO' | 'SUCCESS' | 'WARNING' | 'CRITICAL';
  timestamp: number;
  read: boolean;
}

export interface PriceAlert {
  id: string;
  symbol: string;
  condition: 'ABOVE' | 'BELOW';
  targetPrice: number;
  active: boolean;
  triggeredAt?: number;
  createdAt: number;
}

export interface JournalEntry {
  id: string;
  symbol: string;
  side: 'LONG' | 'SHORT';
  setupTag: string;
  emotion: 'DISCIPLINED' | 'CAUTIOUS' | 'FOMO' | 'CONFIDENT';
  pnlUsdt: number;
  notes: string;
  createdAt: number;
}

export type DashboardWidgetId =
  | 'HERO_EQUITY'
  | 'AUTONOMOUS_CONTROL'
  | 'ACTIVE_POSITIONS'
  | 'LIVE_MARKET_PULSE'
  | 'RANKED_CANDIDATES'
  | 'AI_SIGNAL_FEED'
  | 'RISK_GUARDRAILS';

export interface DashboardWidgetConfig {
  id: DashboardWidgetId;
  visible: boolean;
}

export interface EquityPoint {
  timestamp: number;
  equity: number;
}

export interface DiagnosticCheck {
  name: string;
  status: 'PASS' | 'WARN' | 'FAIL';
  detail: string;
}

export interface AppSettingsState {
  themePreset: ThemePreset;
  language: AppLanguage;
  currency: DisplayCurrency;
  aiModel: string;
  autonomyMode: AutonomyMode;
  autoLoopIntervalSec: number;
  notificationsEnabled: boolean;
  soundAlertsEnabled: boolean;
  workerUrl: string;
  workerToken: string;
}
