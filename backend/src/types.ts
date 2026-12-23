export type BinanceEnvironment = "TESTNET" | "MAINNET";

export interface KVNamespaceLike {
  get(key: string): Promise<string | null>;
  put(key: string, value: string, options?: { expirationTtl?: number }): Promise<void>;
  delete(key: string): Promise<void>;
}

export interface ScheduledEventLike {
  cron: string;
  scheduledTime: number;
}

export interface ExecutionContextLike {
  waitUntil(promise: Promise<unknown>): void;
  passThroughOnException(): void;
}

export interface WorkerEnv {
  FIREBASE_PROJECT_ID?: string;
  FIREBASE_PROJECT_NUMBER?: string;
  GEMINI_API_KEY?: string;
  GEMINI_BASE_URL?: string;
  GEMINI_MODEL?: string;
  GROQ_API_KEY?: string;
  GROQ_BASE_URL?: string;
  GROQ_MODEL?: string;
  OPENROUTER_API_KEY?: string;
  OPENROUTER_BASE_URL?: string;
  OPENROUTER_MODEL?: string;
  OPENROUTER_SITE_URL?: string;
  OPENROUTER_APP_NAME?: string;
  SAMBANOVA_API_KEY?: string;
  SAMBANOVA_BASE_URL?: string;
  SAMBANOVA_MODEL?: string;
  AI_DEFAULT_PROVIDER?: string;
  ENFORCE_APP_CHECK?: string;
  ALLOWED_ORIGINS?: string;
  CREDENTIAL_ENCRYPTION_KEY?: string;
  WORKER_ACCESS_TOKEN?: string;
  BINANCE_API_KEY?: string;
  BINANCE_API_SECRET?: string;
  BINANCE_ENV?: string;
  NEMOTRADE_KV?: KVNamespaceLike;
}

export type AiProviderId = "GROQ" | "OPENROUTER" | "SAMBANOVA" | "GEMINI";
export type AiGatewayMode = "AUTO" | AiProviderId;

export interface AiTokenUsage {
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
}

export interface AiGatewayAttemptLog {
  provider: AiProviderId;
  model: string;
  resolvedModel: string;
  ok: boolean;
  httpStatus: number;
  latencyMs: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  rateLimited: boolean;
  cooldownAppliedMs: number;
  remainingRequests?: number | null;
  remainingTokens?: number | null;
  error: string;
  timestampMs: number;
}

export interface AiProviderStatsRecord {
  provider: AiProviderId;
  displayName: string;
  defaultModel: string;
  configured: boolean;
  requestsTotal: number;
  successTotal: number;
  failureTotal: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  lastLatencyMs: number;
  lastHttpStatus: number;
  lastResolvedModel: string;
  cooldownUntilMs: number;
  remainingRequests: number | null;
  remainingTokens: number | null;
  lastError: string;
  lastSuccessAtMs: number;
  lastAttemptAtMs: number;
}

export interface StoredAiGatewayTelemetry {
  userId: string;
  providers: Record<AiProviderId, AiProviderStatsRecord>;
  recentAttempts: AiGatewayAttemptLog[];
  updatedAtMs: number;
}

export interface AiProviderTestResult {
  provider: AiProviderId;
  displayName: string;
  configured: boolean;
  ok: boolean;
  status: "PASS" | "FAIL" | "UNCONFIGURED" | "COOLDOWN";
  modelRequested: string;
  resolvedModel: string;
  httpStatus: number;
  latencyMs: number;
  tokenUsage: AiTokenUsage;
  remainingRequests: number | null;
  remainingTokens: number | null;
  cooldownUntilMs: number;
  message: string;
  error: string;
}

export type AiGatewayReadinessStatus =
  | "HEALTHY"
  | "FAILOVER_ACTIVE"
  | "ERROR"
  | "UNVERIFIED"
  | "UNCONFIGURED";

export interface AiGatewayProviderReadinessItem {
  provider: AiProviderId;
  displayName: string;
  configured: boolean;
  reachable: boolean;
  healthy: boolean;
  selected: boolean;
  status: "PASS" | "FAIL" | "COOLDOWN" | "UNVERIFIED" | "UNCONFIGURED";
  httpStatus: number;
  resolvedModel: string;
  latencyMs: number;
  cooldownRemainingSec: number;
  error: string;
}

export interface AiGatewayReadinessSummary {
  gatewayOk: boolean;
  gatewayStatus: AiGatewayReadinessStatus;
  requestedMode: AiGatewayMode;
  allowFailover: boolean;
  activeProvider: AiProviderId;
  activeModel: string;
  switchReason: string;
  configuredCount: number;
  reachableCount: number;
  healthyCount: number;
  providers: Record<AiProviderId, AiGatewayProviderReadinessItem>;
}

export interface EncryptedBlob {
  iv: string;
  ciphertext: string;
  keyVersion: number;
}

export interface StoredBinanceStatus {
  userId: string;
  connected: boolean;
  environment: BinanceEnvironment | "PAPER";
  maskedApiKey: string;
  spotPermissionVerified: boolean;
  futuresPermissionVerified: boolean;
  withdrawalsDisabledVerified: boolean;
  walletBalanceUsdt?: number;
  availableMarginUsdt?: number;
  dualSidePosition?: boolean;
  multiAssetsMargin?: boolean;
  storageBackend: "KV_ENCRYPTED" | "WORKER_SECRETS" | "MEMORY_EPHEMERAL" | "NONE";
  lastSyncMessage: string;
  updatedAtIso: string;
}

export interface StoredEngineRuntime {
  userId: string;
  status: "STOPPED" | "RUNNING" | "EMERGENCY_HALT";
  activeMode: "PAPER" | "TESTNET" | "LIVE";
  allocatedCapitalUsdt: number;
  allocatedUsedUsdt: number;
  dailyPnlUsdt: number;
  totalRealizedPnlUsdt: number;
  openPositionsCount: number;
  cycleCount: number;
  lastActionSummary: string;
  lastCycleTimestampMs: number;
  recentOrderTimestampsMs?: Record<string, number>;
  lastEligibilityReport?: Record<string, unknown>;
  lastRankedSelection?: Record<string, unknown>;
}

export interface StoredStrategyRule {
  name: string;
  symbol: string;
  timeframe: string;
  fastEma: number;
  slowEma: number;
  rsiBuyMax: number;
  requireMacd: boolean;
  requireVwap: boolean;
}

export type ScannerCategory = "ALL" | "FAV" | "GAINERS" | "LOSERS" | "HOT";

export type SelfDiagnosisSource =
  | "CAPITAL"
  | "STRATEGY"
  | "EXECUTION"
  | "EXCHANGE"
  | "NETWORK"
  | "MARKET_DATA"
  | "AI_ENGINE";

export interface SelfDiagnosisReport {
  source: SelfDiagnosisSource;
  code: string;
  title: string;
  explanation: string;
  remediation: string;
  timestampMs: number;
}

export interface StoredClosedTradeRecord {
  id: string;
  symbol: string;
  positionSide: "LONG" | "SHORT";
  mode: "PAPER" | "TESTNET" | "LIVE";
  leverage: number;
  quantity: number;
  entryPrice: number;
  exitPrice: number;
  grossPnlUsdt: number;
  feeUsdt: number;
  netPnlUsdt: number;
  roePct: number;
  durationMs: number;
  closingReason: string;
  openedAtMs: number;
  closedAtMs: number;
}

export interface StoredEngineConfig {
  userId: string;
  tradingMode: "PAPER" | "TESTNET" | "LIVE";
  liveModeUnlocked: boolean;
  allocatedCapitalUsdt: number;
  futuresLeverage: number;
  noLeverageMode?: boolean;
  futuresMarginType: "ISOLATED" | "CROSSED";
  maxRiskPerTradePct: number;
  maxDailyLossPct: number;
  maxOpenPositions: number;
  maxExposurePct: number;
  minRiskRewardRatio: number;
  minConfidence: number;
  allowNoTrade: boolean;
  keepTrackingEnabled: boolean;
  scanAllMarkets: boolean;
  scannerCategory?: ScannerCategory;
  watchlistPairs: string[];
  strategyRules: StoredStrategyRule[];
  preferredProvider?: AiGatewayMode;
  preferredModel?: string;
  allowProviderFailover?: boolean;
  updatedAtIso: string;
}

export interface StoredTrackedPosition {
  key: string;
  symbol: string;
  positionSide: "LONG" | "SHORT";
  leverage: number;
  mode: "PAPER" | "TESTNET" | "LIVE";
  openedAtMs: number;
  entryPrice: number;
  lastMarkPrice: number;
  quantity: number;
  notionalUsdt: number;
  initialMarginUsdt: number;
  lastUnrealizedPnlUsdt: number;
  liquidationPrice: number;
  stopLoss: number;
  takeProfit: number;
  stopLossOrderId?: string;
  takeProfitOrderId?: string;
  stopLossVerified: boolean;
  takeProfitVerified: boolean;
  lastAdjustmentAtMs: number;
}

export interface StoredNotificationEvent {
  id: string;
  category: "AI" | "ORDER" | "KEEP_TRACKING" | "TRADE_CLOSE" | "SYSTEM";
  title: string;
  body: string;
  symbol: string;
  createdAtMs: number;
  tradeClose?: {
    symbol: string;
    positionSide: string;
    leverage: number;
    mode: string;
    entryPrice: number;
    exitPrice: number;
    quantity: number;
    netPnlUsdt: number;
    roePct: number;
    totalFeesUsdt: number;
    durationMs: number;
    closingReason: string;
  };
}

export interface StoredDiagnosticExecutionState {
  userId: string;
  orderExecutionReady: boolean;
  stopLossVerified: boolean;
  takeProfitVerified: boolean;
  lastOrderId?: string;
  lastOrderSymbol?: string;
  lastOrderCheckAtMs: number;
  lastFailureComponent?: string;
  lastHttpStatus?: number;
  lastBinanceCode?: number | null;
  lastErrorMessage?: string;
}

export type DiagnosticCheckKey =
  | "GEMINI_CONNECTED"
  | "CLOUDFLARE_CONNECTED"
  | "BINANCE_AUTHENTICATED"
  | "FUTURES_PERMISSION_ENABLED"
  | "ACCOUNT_BALANCE_SYNCED"
  | "MARKET_DATA_CONNECTED"
  | "ORDER_EXECUTION_READY"
  | "STOP_LOSS_VERIFIED"
  | "TAKE_PROFIT_VERIFIED"
  | "KEEP_TRACKING_ACTIVE";

export interface DiagnosticCheckItem {
  key: DiagnosticCheckKey;
  label: string;
  ok: boolean;
  status: "PASS" | "WARN" | "FAIL";
  component: string;
  httpStatus: number;
  binanceCode: number | null;
  message: string;
  recommendedAction: string;
}

export type MarketCategory = "SPOT" | "FUTURES";

export interface BinanceSpotBalance {
  asset: string;
  free: number;
  locked: number;
}

export interface BinanceSpotAccount {
  makerCommission: number;
  takerCommission: number;
  buyerCommission: number;
  sellerCommission: number;
  canTrade: boolean;
  canWithdraw: boolean;
  canDeposit: boolean;
  updateTime: number;
  accountType: string;
  balances: BinanceSpotBalance[];
}

export interface BinanceSpotOrderResult {
  symbol: string;
  orderId: string;
  orderListId: number;
  clientOrderId: string;
  price: number;
  origQty: number;
  executedQty: number;
  cummulativeQuoteQty: number;
  status: string;
  timeInForce: string;
  type: string;
  side: string;
  stopPrice: number;
  icebergQty: number;
  time: number;
  updateTime: number;
  isWorking: boolean;
  origQuoteOrderQty: number;
}

export type TradingModuleId = "QUICK" | "SIGNAL";

export type ModuleOrderStatus =
  | "PENDING"
  | "OPEN"
  | "PARTIALLY_FILLED"
  | "CLOSED"
  | "FAILED"
  | "REJECTED";

export interface ModuleRiskConfig {
  maxTradeAmountUsdt: number;
  maxDailyLossUsdt: number;
  leverage: number;
  marginType: "ISOLATED" | "CROSSED";
  maxOpenPositions: number;
  cooldownSeconds: number;
  updatedAtMs: number;
}

export interface StoredModulePosition {
  id: string;
  module: TradingModuleId;
  symbol: string;
  side: "LONG" | "SHORT";
  leverage: number;
  marginType: "ISOLATED" | "CROSSED";
  orderStatus: ModuleOrderStatus;
  openOrderId: string;
  clientOrderId: string;
  entryPrice: number;
  lastMarkPrice: number;
  quantity: number;
  notionalUsdt: number;
  initialMarginUsdt: number;
  entryFeeUsdt: number;
  lastUnrealizedPnlUsdt: number;
  stopLoss: number;
  takeProfit: number;
  stopLossOrderId?: string;
  takeProfitOrderId?: string;
  stopLossVerified: boolean;
  takeProfitVerified: boolean;
  durationMinutes?: number;
  openedAtMs: number;
  expiresAtMs?: number;
  entryReason: string;
  aiConfidence: number;
  environment: BinanceEnvironment;
  lastSyncedAtMs: number;
}

export interface StoredModuleClosedTrade {
  id: string;
  module: TradingModuleId;
  symbol: string;
  side: "LONG" | "SHORT";
  result: "WIN" | "LOSS" | "BREAK_EVEN";
  leverage: number;
  entryPrice: number;
  exitPrice: number;
  investedAmountUsdt: number;
  notionalUsdt: number;
  quantity: number;
  grossPnlUsdt: number;
  tradingFeesUsdt: number;
  feeSource: "BINANCE_EXACT" | "ESTIMATED_TAKER";
  netRealizedPnlUsdt: number;
  pnlPct: number;
  durationMs: number;
  openedAtMs: number;
  closedAtMs: number;
  aiEntryReason: string;
  exitReason: string;
  openOrderId: string;
  closeOrderId: string;
  environment: BinanceEnvironment;
}

export interface StoredModuleNotification {
  id: string;
  module: TradingModuleId;
  eventType:
    | "OPPORTUNITY"
    | "ORDER_OPENED"
    | "ORDER_FAILED"
    | "STOP_LOSS"
    | "TAKE_PROFIT"
    | "EXPIRED_CLOSED"
    | "MANUAL_CLOSED"
    | "POSITION_CLOSED";
  symbol: string;
  direction: "LONG" | "SHORT";
  entryPrice: number;
  tradeAmountUsdt: number;
  orderStatus: string;
  title: string;
  body: string;
  createdAtMs: number;
  acknowledged: boolean;
}

export interface StoredModuleAuditEntry {
  id: string;
  module: TradingModuleId;
  action: string;
  symbol: string;
  side: "LONG" | "SHORT" | "NONE";
  status: string;
  orderId?: string;
  clientOrderId?: string;
  detail: string;
  timestampMs: number;
}

export interface ModuleRealizedStats {
  totalTrades: number;
  winningTrades: number;
  losingTrades: number;
  breakEvenTrades: number;
  winRatePct: number;
  totalRealizedProfitUsdt: number;
  totalRealizedLossUsdt: number;
  totalFeesUsdt: number;
  netProfitAfterFeesUsdt: number;
  todayRealizedPnlUsdt: number;
}

export interface StoredModuleState {
  module: TradingModuleId;
  riskConfig: ModuleRiskConfig;
  activePositions: StoredModulePosition[];
  closedTrades: StoredModuleClosedTrade[];
  notifications: StoredModuleNotification[];
  auditLog: StoredModuleAuditEntry[];
  lastSyncAtMs: number;
}

