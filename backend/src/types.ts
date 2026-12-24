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
  /** Firebase uid of the owner; only this uid (or ALLOWED_UIDS) may use global Worker-Secret Binance credentials. */
  OWNER_UID?: string;
  /** Comma-separated Firebase uids allowed to use the worker / global credentials. */
  ALLOWED_UIDS?: string;
  GLOBAL_MAX_SINGLE_ORDER_NOTIONAL_USDT?: string;
  GLOBAL_MAX_TOTAL_NOTIONAL_USDT?: string;
  GLOBAL_MAX_OPEN_POSITIONS?: string;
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
  /** Monotonic version bumped on every save; helps detect stale overwrites. */
  stateVersion?: number;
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
  tradeOpen?: {
    symbol: string;
    positionSide: string;
    leverage: number;
    mode: string;
    entryPrice: number;
    quantity: number;
    stopLoss: number;
    takeProfit: number;
    orderId: string;
    stopLossVerified: boolean;
    takeProfitVerified: boolean;
  };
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

// --- AI Micro Capital Growth Engine (Real Binance SPOT Only) ---

export type MicroGrowthOrderStatus =
  | "PENDING"
  | "OPEN"
  | "PARTIALLY_FILLED"
  | "PROTECTED"
  | "UNPROTECTED_ALERT"
  | "CLOSED"
  | "FAILED"
  | "REJECTED";

export interface MicroGrowthConfig {
  maxAllocationPct: number; // default 0.90 (keep >=10% reserve)
  targetRiskPct: number; // default 0.01 (1% of total capital)
  maxRiskPct: number; // default 0.02 (2% hard cap)
  dailyMaxLossUsdt: number; // default 0.09
  dailyProfitTargetMinUsdt: number; // default 0.10 (stop opening new entries)
  dailyProfitTargetMaxUsdt: number; // default 0.20 (informational target range)
  maxOpenPositions: number; // locked to 1
  maxEntriesPerDay: number; // locked to 2
  minNetRewardRisk: number; // default 1.5
  autoTradeEnabled: boolean;
  notificationsEnabled: boolean;
  updatedAtMs: number;
}

export interface MicroGrowthSymbolFilters {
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
}

export interface MicroGrowthAccountSummary {
  connected: boolean;
  environment: BinanceEnvironment | "NONE";
  isMainnet: boolean;
  spotEnabled: boolean;
  withdrawalsDisabled: boolean;
  canTrade: boolean;
  availableUsdt: number;
  lockedUsdt: number;
  investedUsdt: number;
  totalEquityUsdt: number;
  reserveUsdt: number;
  maxAllocationUsdt: number;
  makerFeeRate: number;
  takerFeeRate: number;
  blockerReason: string | null;
  syncedAtMs: number;
}

export interface MicroGrowthPosition {
  id: string;
  symbol: string;
  baseAsset: string;
  orderStatus: MicroGrowthOrderStatus;
  buyOrderId: string;
  clientOrderId: string;
  entryPrice: number;
  lastPrice: number;
  quantity: number;
  investedUsdt: number;
  entryFeeUsdt: number;
  entryFeeAsset: string;
  stopLoss: number;
  takeProfit: number;
  expectedGrossProfitUsdt: number;
  expectedFeesUsdt: number;
  expectedNetProfitUsdt: number;
  netRewardRisk: number;
  ocoOrderListId: number;
  slOrderId?: string;
  tpOrderId?: string;
  slVerified: boolean;
  tpVerified: boolean;
  protectionError?: string;
  unrealizedPnlUsdt: number;
  openedAtMs: number;
  entryReason: string;
  environment: BinanceEnvironment;
  lastSyncedAtMs: number;
}

export interface MicroGrowthClosedTrade {
  id: string;
  symbol: string;
  result: "WIN" | "LOSS" | "BREAK_EVEN";
  entryPrice: number;
  exitPrice: number;
  quantity: number;
  investedUsdt: number;
  exitNotionalUsdt: number;
  grossPnlUsdt: number;
  tradingFeesUsdt: number;
  feeSource: "BINANCE_EXACT" | "ESTIMATED_SPOT";
  netRealizedPnlUsdt: number;
  pnlPct: number;
  durationMs: number;
  openedAtMs: number;
  closedAtMs: number;
  entryReason: string;
  exitReason: string;
  buyOrderId: string;
  sellOrderId: string;
  ocoOrderListId: number;
  environment: BinanceEnvironment;
}

export interface MicroGrowthNotification {
  id: string;
  eventType:
    | "OPPORTUNITY_DETECTED"
    | "BUY_CONFIRMED"
    | "PROTECTION_PLACED"
    | "PROTECTION_FAILED"
    | "SL_TRIGGERED"
    | "TP_TRIGGERED"
    | "TRADE_CLOSED"
    | "DAILY_TARGET_REACHED"
    | "DAILY_LOSS_LIMIT_REACHED"
    | "API_ERROR";
  symbol: string;
  title: string;
  body: string;
  createdAtMs: number;
  acknowledged: boolean;
}

export interface MicroGrowthAuditEntry {
  id: string;
  action: string;
  symbol: string;
  status: string;
  orderId?: string;
  detail: string;
  timestampMs: number;
}

export interface MicroGrowthStats {
  totalTrades: number;
  winningTrades: number;
  losingTrades: number;
  breakEvenTrades: number;
  winRatePct: number;
  totalCumulativeProfitUsdt: number;
  totalRealizedLossUsdt: number;
  totalFeesUsdt: number;
  todayRealizedNetPnlUsdt: number;
  todayEntriesCount: number;
  dailyTargetReached: boolean;
  dailyLossLimitReached: boolean;
  tradingHaltedReason: string | null;
}

export interface StoredMicroGrowthState {
  config: MicroGrowthConfig;
  activePosition: MicroGrowthPosition | null;
  closedTrades: MicroGrowthClosedTrade[];
  notifications: MicroGrowthNotification[];
  auditLog: MicroGrowthAuditEntry[];
  entryTimestampsMs: number[];
  lastSyncAtMs: number;
}

// --- AUTONOMOUS AI TRADING ENGINE (Real Binance SPOT Only — Persistent State Machine) ---

export type AutonomousLifecycleState =
  | "IDLE"
  | "SCANNING"
  | "ANALYZING"
  | "RISK_CHECK"
  | "BUY_PENDING"
  | "POSITION_OPEN"
  | "PROTECTION_VERIFICATION"
  | "POSITION_MONITORING"
  | "EXIT_PENDING"
  | "CLOSED";

export type AutonomousControlMode = "STOPPED" | "RUNNING" | "EMERGENCY_STOP";

export interface AutonomousSpotConfig {
  maxAllocationPct: number; // <= 0.90 (always keep >= 10% USDT reserve)
  riskPerTradePct: number; // <= 0.02
  dailyMaxLossUsdt: number; // hard stop for new entries
  maxTradesPerDay: number; // >= 1, <= 10
  minNetRewardRisk: number; // >= 1.5
  maxSpreadPct: number; // e.g. 0.25%
  minQuoteVolume24h: number; // liquidity floor
  cooldownSeconds: number; // delay between closed trade & next entry
  symbolAllowlist: string[]; // empty = auto-scan top liquid USDT Spot pairs
  updatedAtMs: number;
}

export interface AutonomousPendingOrder {
  executionId: string;
  clientOrderId: string;
  binanceOrderId?: string;
  symbol: string;
  baseAsset: string;
  side: "BUY" | "SELL";
  type: "MARKET" | "LIMIT";
  requestedQty: number;
  requestedQuoteUsdt: number;
  executedQty: number;
  cummulativeQuoteQty: number;
  stopLoss: number;
  takeProfit: number;
  minNotional: number;
  tickSize: number;
  stepSize: number;
  status: "SUBMITTING" | "NEW" | "PARTIALLY_FILLED" | "FILLED" | "CANCELED" | "REJECTED" | "EXPIRED" | "UNKNOWN";
  reason: string;
  attempts: number;
  createdAtMs: number;
  updatedAtMs: number;
  lastError?: string;
}

export interface AutonomousSpotPosition {
  executionId: string;
  symbol: string;
  baseAsset: string;
  buyOrderId: string;
  buyClientOrderId: string;
  entryPrice: number;
  lastPrice: number;
  quantity: number; // net sellable qty after any base-asset buy fee
  executedBuyQty: number; // gross filled buy qty
  investedUsdt: number;
  entryFeeUsdt: number;
  entryFeeAsset: string;
  stopLoss: number;
  takeProfit: number;
  tickSize: number;
  stepSize: number;
  ocoOrderListId: number;
  slOrderId?: string;
  tpOrderId?: string;
  slVerified: boolean;
  tpVerified: boolean;
  protectionRetries: number;
  protectionError?: string;
  unrealizedPnlUsdt: number;
  expectedNetProfitUsdt: number;
  netRewardRisk: number;
  entryReason: string;
  openedAtMs: number;
  lastVerifiedAtMs: number;
  environment: BinanceEnvironment;
}

export interface AutonomousClosedTrade {
  executionId: string;
  symbol: string;
  result: "WIN" | "LOSS" | "BREAK_EVEN";
  entryPrice: number;
  exitPrice: number;
  quantity: number;
  investedUsdt: number;
  exitNotionalUsdt: number;
  grossPnlUsdt: number;
  tradingFeesUsdt: number;
  feeSource: "BINANCE_EXACT" | "ESTIMATED_SPOT";
  netRealizedPnlUsdt: number;
  pnlPct: number;
  durationMs: number;
  openedAtMs: number;
  closedAtMs: number;
  entryReason: string;
  exitReason: string;
  buyOrderId: string;
  sellOrderId: string;
  ocoOrderListId: number;
  environment: BinanceEnvironment;
}

export interface AutonomousStateTransition {
  id: string;
  from: AutonomousLifecycleState;
  to: AutonomousLifecycleState;
  reason: string;
  executionId?: string;
  symbol?: string;
  timestampMs: number;
}

export interface AutonomousAuditEntry {
  id: string;
  action: string;
  symbol: string;
  status: string;
  executionId?: string;
  orderId?: string;
  detail: string;
  timestampMs: number;
}

export interface AutonomousScanSummary {
  scannedAtMs: number;
  pairsScanned: number;
  topCandidateSymbol?: string;
  topCandidateScore?: number;
  topCandidateNetRr?: number;
  topCandidateEligible: boolean;
  decisionReason: string;
}

export interface AutonomousSpotAccountSummary {
  connected: boolean;
  environment: BinanceEnvironment | "NONE";
  isMainnet: boolean;
  spotEnabled: boolean;
  withdrawalsDisabled: boolean;
  canTrade: boolean;
  availableUsdt: number;
  lockedUsdt: number;
  investedUsdt: number;
  totalEquityUsdt: number;
  reserveUsdt: number;
  maxAllocationUsdt: number;
  makerFeeRate: number;
  takerFeeRate: number;
  blockerReason: string | null;
  syncedAtMs: number;
}

export interface AutonomousSpotStats {
  totalTrades: number;
  winningTrades: number;
  losingTrades: number;
  breakEvenTrades: number;
  winRatePct: number;
  totalNetPnlUsdt: number;
  totalFeesUsdt: number;
  todayNetPnlUsdt: number;
  todayEntriesCount: number;
  dailyLossLimitReached: boolean;
  dailyEntryCapReached: boolean;
  haltedReason: string | null;
}

export interface StoredAutonomousSpotState {
  controlMode: AutonomousControlMode;
  lifecycleState: AutonomousLifecycleState;
  config: AutonomousSpotConfig;
  pendingOrder: AutonomousPendingOrder | null;
  activePosition: AutonomousSpotPosition | null;
  closedTrades: AutonomousClosedTrade[];
  stateHistory: AutonomousStateTransition[];
  auditLog: AutonomousAuditEntry[];
  processedExecutionIds: string[];
  entryTimestampsMs: number[];
  lastScan: AutonomousScanSummary | null;
  lastError: string | null;
  lastRecoveryAtMs: number;
  lastClosedAtMs: number;
  lastTickAtMs: number;
  backoffUntilMs: number;
  consecutiveFailures: number;
  lockOwnerId: string | null;
  lockExpiresAtMs: number;
  version: number;
}

// ---------------------------------------------------------------------------
// AI Market Intelligence Engine (Spot Scanner -> Independent Risk Engine)
// ---------------------------------------------------------------------------

export type MiTimeframe = "5m" | "15m" | "1h" | "4h";
export type MiSetupType =
  | "BREAKOUT"
  | "PULLBACK"
  | "TREND_CONTINUATION"
  | "FALSE_BREAKOUT"
  | "RANGE_BOUND"
  | "COUNTER_TREND"
  | "INSUFFICIENT_DATA";
export type MiDirection = "LONG" | "AVOID";
export type MiAnomalyFlag =
  | "ABNORMAL_VOLATILITY"
  | "VOLUME_SPIKE"
  | "CLIMAX_VOLUME"
  | "FALSE_BREAKOUT_TRAP"
  | "WIDE_SPREAD"
  | "STALE_DATA"
  | "INCOMPLETE_CANDLES";

export interface MiConfig {
  maxPairsToScan: number;
  minQuoteVolume24h: number;
  maxSpreadPct: number;
  maxAbsChange24hPct: number;
  minNetRewardRisk: number;
  minConfidencePct: number;
  requireStrictBothHtf: boolean;
  referenceNotionalUsdt: number;
  makerFeeRate: number;
  takerFeeRate: number;
  slippageRatePerSide: number;
  dedupWindowMinutes: number;
  symbolAllowlist: string[];
  updatedAtMs: number;
}

export interface MiTimeframeMetrics {
  timeframe: MiTimeframe;
  closedBarsCount: number;
  droppedIncompleteCount: number;
  latestClosedOpenTimeMs: number;
  latestClosedCloseTimeMs: number;
  dataAgeMs: number;
  isStale: boolean;
  lastClose: number;
  ema9: number;
  ema21: number;
  ema50: number;
  emaAlignment: "BULL_STACK" | "BEAR_STACK" | "MIXED";
  rsi14: number;
  macdLine: number;
  macdSignal: number;
  macdHistogram: number;
  atr14: number;
  atrPct: number;
  atrSpikeRatio: number;
  adx14: number;
  volumeSurgeRatio: number;
  priorSupport: number;
  priorResistance: number;
  trendBias: "BULLISH" | "BEARISH" | "NEUTRAL";
  breakoutSignal: "BULL_BREAKOUT" | "BEAR_BREAKOUT" | "NONE";
}

export interface MiConfidenceFactor {
  name: string;
  score: number;
  maxScore: number;
  detail: string;
}

export interface MiTradeStructure {
  entryZoneLow: number;
  entryZoneHigh: number;
  referenceEntryPrice: number;
  invalidationLevel: number;
  proposedStopLoss: number;
  proposedTakeProfit: number;
  referenceNotionalUsdt: number;
  estimatedEntryFeeUsdt: number;
  estimatedExitFeeUsdt: number;
  estimatedSpreadCostUsdt: number;
  estimatedSlippageCostUsdt: number;
  totalEstimatedCostUsdt: number;
  expectedGrossPnlUsdt: number;
  expectedNetPnlUsdt: number;
  expectedMaxLossUsdt: number;
  grossRewardRiskRatio: number;
  netRewardRiskRatio: number;
}

export interface MiCandidateOpportunity {
  id: string;
  signalFingerprint: string;
  rank: number;
  symbol: string;
  baseAsset: string;
  direction: MiDirection;
  setupType: MiSetupType;
  eligible: boolean;
  isDuplicate: boolean;
  htfConfirmed: boolean;
  htf4hBias: "BULLISH" | "BEARISH" | "NEUTRAL";
  htf1hBias: "BULLISH" | "BEARISH" | "NEUTRAL";
  quoteVolume24h: number;
  change24hPct: number;
  bidPrice: number;
  askPrice: number;
  spreadPct: number;
  rawEvidenceScore: number;
  calibratedConfidencePct: number;
  compositeRankScore: number;
  confidenceFactors: MiConfidenceFactor[];
  anomalies: MiAnomalyFlag[];
  tradePlan: MiTradeStructure;
  timeframes: MiTimeframeMetrics[];
  rejectionReasons: string[];
  analyzedAtMs: number;
  dataFreshnessMs: number;
  riskHandoffStatus: "NOT_SUBMITTED" | "APPROVED" | "REJECTED";
  riskHandoffReason?: string;
}

export interface MiCalibrationBucket {
  rangeLabel: string;
  predictedMeanPct: number;
  empiricalHitRatePct: number;
  sampleCount: number;
  avgNetR: number;
}

export interface MiCalibrationReport {
  symbol: string;
  timeframe: MiTimeframe;
  barsEvaluated: number;
  totalSignals: number;
  wins: number;
  losses: number;
  unresolved: number;
  overallHitRatePct: number;
  brierScore: number;
  expectedCalibrationErrorPct: number;
  profitFactor: number;
  isCalibrated: boolean;
  buckets: MiCalibrationBucket[];
  evaluatedAtMs: number;
  note: string;
}

export interface MiRiskHandoffRecord {
  id: string;
  candidateId: string;
  signalFingerprint: string;
  symbol: string;
  approved: boolean;
  reason: string;
  computedQuantity: number;
  computedNotionalUsdt: number;
  stopLoss: number;
  takeProfit: number;
  netRewardRisk: number;
  forwardedTo: "RISK_ENGINE_ONLY_NO_ORDER_EXECUTED";
  submittedAtMs: number;
}

export interface MiScanReport {
  scanId: string;
  scannedAtMs: number;
  universeTotal: number;
  filteredByLiquidityOrStatus: number;
  deepAnalyzedCount: number;
  eligibleCount: number;
  duplicateCount: number;
  rejectedCount: number;
  bestCandidateId: string | null;
  bestCandidateSymbol: string | null;
  summary: string;
  candidates: MiCandidateOpportunity[];
  rejected: MiCandidateOpportunity[];
  scannerExecutesOrders: false;
}

export interface StoredMarketIntelligenceState {
  config: MiConfig;
  lastScan: MiScanReport | null;
  recentFingerprints: Array<{ fingerprint: string; symbol: string; emittedAtMs: number }>;
  riskHandoffs: MiRiskHandoffRecord[];
  lastCalibration: MiCalibrationReport | null;
  totalScans: number;
  lastUpdatedAtMs: number;
}

// ---------------------------------------------------------------------------
// Capital Protection & Risk Management Engine (REAL Binance Spot Only)
// ---------------------------------------------------------------------------

export type CpDecisionCode =
  | "APPROVED"
  | "INSUFFICIENT_CAPITAL"
  | "MIN_NOTIONAL_NOT_MET"
  | "LOT_SIZE_VIOLATION"
  | "PRICE_PRECISION_VIOLATION"
  | "DAILY_LOSS_LIMIT_REACHED"
  | "DAILY_ENTRY_CAP_REACHED"
  | "MAX_OPEN_POSITIONS_REACHED"
  | "INSUFFICIENT_REWARD_RISK"
  | "NON_POSITIVE_NET_REWARD"
  | "INVALID_PROTECTION_BOUNDS"
  | "SPREAD_TOO_WIDE"
  | "LEVERAGE_BLOCKED"
  | "WITHDRAWALS_ENABLED_BLOCK"
  | "SPOT_NOT_ENABLED"
  | "ENVIRONMENT_BLOCKED"
  | "ACCOUNT_DISCONNECTED"
  | "RISK_CEILING_EXCEEDED";

export type CpAlertSeverity = "INFO" | "WARNING" | "CRITICAL";

export type CpReconciliationStatus =
  | "NO_POSITION"
  | "MATCHED"
  | "PARTIAL_FILL_QTY_DRIFT"
  | "PROTECTION_MISSING"
  | "EXTERNALLY_CLOSED"
  | "ORPHAN_EXCHANGE_BALANCE"
  | "EXPOSURE_REDUCED"
  | "ERROR";

export interface CpConfig {
  targetRiskPct: number; // default 0.01 (1%)
  maxRiskCeilingPct: number; // hard ceiling 0.02 (2%)
  dailyLossLimitPct: number; // default 0.02 (2% of starting daily equity)
  dailyLossAbsoluteCapUsdt: number; // default 0.09 USDT for ~$4.50 balance
  absoluteDailyLossCapEnabled: boolean; // default true
  maxOpenPositions: 1; // hard-locked to 1
  maxEntriesPerDay: 2; // hard-locked to 2
  minNetRewardRisk: number; // default 1.5
  maxSpreadPct: number; // default 0.25%
  slippageRatePerSide: number; // default 0.0005 (5 bps)
  cashReservePct: number; // default 0.05 (5% reserve buffer)
  autoReduceUnprotectedExposure: boolean; // default true
  updatedAtMs: number;
}

export interface CpFilterValidation {
  symbol: string;
  baseAsset: string;
  status: string;
  stepSize: number;
  minQty: number;
  maxQty: number;
  tickSize: number;
  minPrice: number;
  maxPrice: number;
  minNotional: number;
  lotSizeValid: boolean;
  notionalValid: boolean;
  pricePrecisionValid: boolean;
  notes: string[];
}

export interface CpSizingEvaluation {
  approved: boolean;
  decisionCode: CpDecisionCode;
  reason: string;
  symbol: string;
  accountEquityUsdt: number;
  startingDailyEquityUsdt: number;
  availableUsdt: number;
  reservedFeeUsdt: number;
  reservedCashUsdt: number;
  spendableUsdt: number;
  effectiveDailyLossLimitUsdt: number;
  todayRealizedNetPnlUsdt: number;
  todayEntriesCount: number;
  targetRiskUsdt: number;
  maxRiskCeilingUsdt: number;
  entryPrice: number;
  bidPrice: number;
  askPrice: number;
  spreadPct: number;
  roundedStopLoss: number;
  roundedTakeProfit: number;
  computedQuantity: number;
  computedNotionalUsdt: number;
  maxNotionalWithinRiskCeilingUsdt: number;
  shortfallForMinNotionalUsdt: number;
  estimatedEntryFeeUsdt: number;
  estimatedExitFeeUsdt: number;
  estimatedSlExitFeeUsdt: number;
  estimatedSpreadCostUsdt: number;
  estimatedSlippageCostUsdt: number;
  totalEstimatedCostUsdt: number;
  expectedGrossProfitUsdt: number;
  expectedNetProfitUsdt: number;
  expectedMaxLossUsdt: number;
  actualRiskPctOfEquity: number;
  grossRewardRiskRatio: number;
  netRewardRiskRatio: number;
  filters: CpFilterValidation | null;
  evaluatedAtMs: number;
}

export interface CpProtectedPosition {
  executionId: string;
  symbol: string;
  baseAsset: string;
  buyOrderId: string;
  requestedBuyQty: number;
  filledBuyQty: number;
  sellableQty: number; // after base-asset fee deduction
  isPartialFill: boolean;
  entryPrice: number;
  lastPrice: number;
  investedUsdt: number;
  entryFeeUsdt: number;
  entryFeeAsset: string;
  stopLoss: number;
  takeProfit: number;
  ocoOrderListId: number;
  slOrderId: string | null;
  tpOrderId: string | null;
  slVerified: boolean;
  tpVerified: boolean;
  protectedQty: number;
  protectionState: "ACTIVE_VERIFIED" | "MISSING" | "DEGRADED" | "REDUCING_EXPOSURE";
  protectionNote: string;
  openedAtMs: number;
  lastVerifiedAtMs: number;
  tickSize: number;
  stepSize: number;
  minNotional: number;
  minQty: number;
}

export interface CpAlert {
  id: string;
  severity: CpAlertSeverity;
  code: string;
  symbol: string;
  message: string;
  acknowledged: boolean;
  timestampMs: number;
}

export interface CpClosedTrade {
  executionId: string;
  symbol: string;
  entryPrice: number;
  exitPrice: number;
  quantity: number;
  grossPnlUsdt: number;
  tradingFeesUsdt: number;
  feeSource: "BINANCE_EXACT" | "ESTIMATED_SPOT";
  netRealizedPnlUsdt: number;
  exitReason: string;
  openedAtMs: number;
  closedAtMs: number;
  buyOrderId: string;
  sellOrderId: string;
}

export interface CpReconciliationReport {
  status: CpReconciliationStatus;
  symbol: string | null;
  backendQty: number;
  exchangeFreeQty: number;
  exchangeLockedQty: number;
  exchangeTotalQty: number;
  verifiedProtectedQty: number;
  slOrderActive: boolean;
  tpOrderActive: boolean;
  openOrdersCount: number;
  orphanAssets: Array<{ asset: string; totalQty: number }>;
  actionTaken: string;
  checkedAtMs: number;
}

export interface CpDailySnapshot {
  utcDay: string;
  startingEquityUsdt: number;
  todayRealizedNetPnlUsdt: number;
  todayEntriesCount: number;
  effectiveDailyLossLimitUsdt: number;
  dailyLossLimitReached: boolean;
  dailyEntryCapReached: boolean;
  newEntriesBlockedReason: string | null;
}

export interface StoredCapitalProtectionState {
  config: CpConfig;
  dailyEquityUtcDay: string;
  dailyStartingEquityUsdt: number;
  activePosition: CpProtectedPosition | null;
  closedTrades: CpClosedTrade[];
  entryTimestampsMs: number[];
  alerts: CpAlert[];
  lastEvaluation: CpSizingEvaluation | null;
  lastReconciliation: CpReconciliationReport | null;
  lastUpdatedAtMs: number;
}

// ---------------------------------------------------------------------------
// Profit Optimization Engine (Risk-Adjusted NET Spot Performance)
// ---------------------------------------------------------------------------

export type PoDecisionStatus = "OPTIMIZED_READY" | "REJECTED" | "MISSED_SKIPPED";

export type PoRejectionCode =
  | "SPREAD_UNFAVORABLE"
  | "VOLATILITY_EXCESSIVE"
  | "NO_CONFIRMED_PULLBACK"
  | "STRUCTURE_UNFAVORABLE"
  | "HTF_TREND_NOT_BULLISH"
  | "INSUFFICIENT_NET_RR"
  | "NON_POSITIVE_NET_PROFIT"
  | "DAILY_SOFT_TARGET_REACHED"
  | "DAILY_ENTRY_CAP_REACHED"
  | "INSUFFICIENT_DEPLOYABLE_AFTER_RESERVE"
  | "LOSS_RECOVERY_GUARD_ACTIVE"
  | "INSUFFICIENT_CLOSED_CANDLES"
  | "STALE_DATA";

export type PoTrailingAction = "HOLD_INITIAL_SL" | "ACTIVATE_TRAILING" | "RAISE_TRAILING_SL" | "NO_JUSTIFICATION";

export interface PoConfig {
  capitalReservePct: number; // default 0.15 (15% kept unallocated), clamped 0.05..0.50
  baseRiskPct: number; // default 0.01 (1% of deployable realized-only equity), clamped 0.0025..0.02
  minNetRewardRisk: number; // hard floor >= 1.5
  dailyTargetMinUsdt: number; // optional soft target low end (default 0.10)
  dailyTargetMaxUsdt: number; // optional soft target high end (default 0.20)
  stopAfterSoftTargetReached: boolean; // default true
  stopAtTargetBand: "MIN" | "MAX"; // default "MIN" (stop once 0.10 reached)
  maxEntriesPerDay: number; // default 2 (1..3, never raised to recover losses)
  maxSpreadPct: number; // default 0.20%
  maxAtrPct: number; // default 3.5% on 15m
  maxAtrSpikeRatio: number; // default 2.2x vs prior ATR median/mean
  makerFeeRate: number; // default 0.001 (10 bps)
  takerFeeRate: number; // default 0.001 (10 bps)
  slippageRatePerSide: number; // default 0.0005 (5 bps)
  trailingActivateAtR: number; // default 1.0 (only trail once >= +1.0R net!)
  trailingAtrMultiplier: number; // default 1.5
  trailingMinLockNetUsdt: number; // default 0.01 (must lock net profit after costs)
  cooldownAfterLossMinutes: number; // default 60 (never increase frequency to recover losses)
  updatedAtMs: number;
}

export interface PoCapitalSnapshot {
  startingCapitalBaseUsdt: number;
  liveAvailableUsdt: number;
  unrealizedPnlIgnoredUsdt: number;
  cumulativeRealizedNetPnlUsdt: number;
  realizedOnlyEquityUsdt: number; // starting + realizedPnL (NEVER unrealized)
  reinvestableRealizedProfitUsdt: number; // max(0, cumulativeRealizedNetPnlUsdt)
  reservedCapitalUsdt: number;
  deployableCapitalUsdt: number;
  currentRiskBudgetUsdt: number;
  consecutiveLosses: number;
  lossRecoverySizingBlocked: true;
  unrealizedReinvestmentBlocked: true;
}

export interface PoEntryStructureCheck {
  htf1hBias: "BULLISH" | "BEARISH" | "NEUTRAL";
  ema9: number;
  ema21: number;
  ema50: number;
  rsi14: number;
  macdHistogram: number;
  priorSupport: number;
  priorResistance: number;
  swingHigherLowConfirmed: boolean;
  pullbackToValueZone: boolean;
  rejectionBounceConfirmed: boolean;
  structureScore: number; // 0..100
  atr14: number;
  atrPct: number;
  atrSpikeRatio: number;
  spreadPct: number;
  summary: string;
}

export interface PoDynamicStops {
  entryPrice: number;
  stopLoss: number;
  takeProfit: number;
  slAnchor: string; // e.g. "SWING_SUPPORT_MINUS_ATR" | "ATR_STOP"
  tpAnchor: string; // e.g. "RESISTANCE_BUFFER" | "ATR_EXTENSION"
  stopDistancePct: number;
  targetDistancePct: number;
}

export interface PoCostAndRewardBreakdown {
  notionalUsdt: number;
  quantity: number;
  entryFeeUsdt: number;
  exitFeeTpUsdt: number;
  exitFeeSlUsdt: number;
  spreadCostUsdt: number;
  slippageCostUsdt: number;
  totalExpectedCostsUsdt: number;
  expectedGrossProfitUsdt: number;
  expectedNetProfitUsdt: number;
  expectedMaxGrossLossUsdt: number;
  expectedMaxNetLossUsdt: number;
  grossRewardRiskRatio: number;
  netRewardRiskRatio: number;
  feeDragPctOfGrossProfit: number;
}

export interface PoOptimizationEvaluation {
  id: string;
  symbol: string;
  status: PoDecisionStatus;
  approved: boolean;
  rejectionCodes: PoRejectionCode[];
  reasons: string[];
  structure: PoEntryStructureCheck | null;
  stops: PoDynamicStops | null;
  economics: PoCostAndRewardBreakdown | null;
  capital: PoCapitalSnapshot;
  dailySoftTargetLabel: string;
  evaluatedAtMs: number;
}

export interface PoTrailingEvaluation {
  symbol: string;
  action: PoTrailingAction;
  justified: boolean;
  reason: string;
  entryPrice: number;
  currentPrice: number;
  peakPrice: number;
  currentStopLoss: number;
  recommendedStopLoss: number;
  quantity: number;
  unrealizedGrossPnlUsdt: number;
  estimatedRoundTripCostsUsdt: number;
  unrealizedNetPnlUsdt: number;
  currentNetR: number;
  lockedNetProfitAtNewSlUsdt: number;
  evaluatedAtMs: number;
}

export interface PoTradeRecord {
  id: string;
  symbol: string;
  entryPrice: number;
  exitPrice: number;
  quantity: number;
  entryFeeUsdt: number;
  exitFeeUsdt: number;
  slippageUsdt: number;
  totalCostsUsdt: number;
  expectedNetProfitUsdt: number;
  realizedGrossPnlUsdt: number;
  realizedNetPnlUsdt: number;
  slippageVarianceUsdt: number; // realizedNet - expectedNet (or vs gross-fees)
  exitReason: string;
  trailingUsed: boolean;
  openedAtMs: number;
  closedAtMs: number;
}

export interface PoOpportunityLogItem {
  id: string;
  symbol: string;
  category: "REJECTED" | "MISSED";
  codes: PoRejectionCode[];
  reasons: string[];
  referencePrice: number;
  proposedStopLoss: number | null;
  proposedTakeProfit: number | null;
  netRewardRiskRatio: number | null;
  expectedNetProfitUsdt: number | null;
  spreadPct: number | null;
  atrPct: number | null;
  followUpPrice: number | null;
  hypotheticalNetOutcomeUsdt: number | null;
  recordedAtMs: number;
  followedUpAtMs: number | null;
}

export interface PoBaselineComparison {
  startingCapitalBaseUsdt: number;
  strategyEndingEquityUsdt: number;
  noTradeBaselineEquityUsdt: number;
  strategyRealizedNetPnlUsdt: number;
  noTradeBaselinePnlUsdt: 0;
  netAlphaUsdt: number;
  netAlphaPct: number;
  totalTrades: number;
  winningTrades: number;
  losingTrades: number;
  winRatePct: number;
  totalFeesPaidUsdt: number;
  totalSlippagePaidUsdt: number;
  feeDragPctOfGrossWins: number;
  profitFactor: number;
  expectancyNetUsdt: number;
  maxDrawdownUsdt: number;
  riskAdjustedRatio: number; // netPnL / max(maxDrawdown, 0.01)
  verdict: "OUTPERFORMING_NO_TRADE" | "CAPITAL_PRESERVED_FLAT" | "UNDERPERFORMING_NO_TRADE";
  summary: string;
}

export interface PoDailyStatus {
  utcDay: string;
  todayRealizedNetPnlUsdt: number;
  todayEntriesCount: number;
  softTargetMinUsdt: number;
  softTargetMaxUsdt: number;
  activeStopThresholdUsdt: number;
  softTargetReached: boolean;
  mustTradeToHitTarget: false;
  newEntriesAllowed: boolean;
  blockedReason: string | null;
  remainingCooldownSeconds: number;
  progressPctToSoftTarget: number;
}

export interface StoredProfitOptimizationState {
  config: PoConfig;
  startingCapitalBaseUsdt: number;
  closedTrades: PoTradeRecord[];
  entryTimestampsMs: number[];
  rejectedOpportunities: PoOpportunityLogItem[];
  missedOpportunities: PoOpportunityLogItem[];
  lastEvaluation: PoOptimizationEvaluation | null;
  lastTrailingEvaluation: PoTrailingEvaluation | null;
  lastUpdatedAtMs: number;
}

// ---------------------------------------------------------------------------
// AI Self-Learning & Strategy Evaluation Engine
// ---------------------------------------------------------------------------

export type SlVolatilityRegime = "LOW" | "NORMAL" | "HIGH";
export type SlHtfBias = "BULLISH" | "NEUTRAL" | "BEARISH";
export type SlMistakeCode =
  | "OVEREXTENDED_RSI_ENTRY"
  | "WIDE_SPREAD_ENTRY"
  | "EXCESSIVE_VOLATILITY_ENTRY"
  | "COUNTER_TREND_HTF_ENTRY"
  | "LOW_VOLUME_ENTRY"
  | "WEAK_PULLBACK_ENTRY"
  | "STOP_TOO_TIGHT_PREMATURE_EXIT"
  | "PROFIT_GIVEBACK_NO_TRAIL"
  | "HIGH_SLIPPAGE_EXIT";

export type SlVersionStatus =
  | "PRODUCTION"
  | "CANDIDATE_UNTESTED"
  | "VALIDATED_READY"
  | "REJECTED_OVERFIT"
  | "ARCHIVED";

export type SlEvaluationVerdict =
  | "GENUINE_IMPROVEMENT"
  | "INSUFFICIENT_EVIDENCE"
  | "LIKELY_OVERFIT"
  | "DETERIORATED"
  | "NO_EDGE";

export interface SlImmutableRiskLimits {
  readonly riskLimitsLockedFromAi: true;
  readonly arbitraryCodeExecutionAllowed: false;
  readonly autoDeployUntestedAllowed: false;
  readonly maxRiskPerTradePct: 0.02;
  readonly maxDailyLossPct: 0.02;
  readonly maxOpenPositions: 1;
  readonly noLeverageOnly: true;
}

export interface SlStrategyParams {
  rsiEntryMin: number; // clamped 25..55
  rsiEntryMax: number; // clamped 55..78
  maxSpreadPct: number; // clamped 0.05..0.50
  maxAtrPct: number; // clamped 1.0..6.0
  minVolumeSurgeRatio: number; // clamped 0.5..3.0
  atrStopMult: number; // clamped 1.0..3.5
  atrTargetMult: number; // clamped 1.8..6.0
  minNetRewardRisk: number; // hard floor >= 1.5
  requireHtfBullish: boolean;
}

export interface SlStrategyVersion {
  versionId: string;
  label: string;
  description: string;
  params: SlStrategyParams;
  status: SlVersionStatus;
  createdBy: "SYSTEM_SEED" | "USER_MANUAL" | "AI_CANDIDATE_SANDBOXED";
  createdAtMs: number;
  lastValidatedAtMs: number | null;
  oosVerdict: SlEvaluationVerdict | null;
  oosNetPnlUsdt: number | null;
  oosProfitFactor: number | null;
  oosTradeCount: number | null;
  promotedAtMs: number | null;
}

export interface SlTradeMarketSnapshot {
  htfBias: SlHtfBias;
  ema9: number;
  ema21: number;
  ema50: number;
  rsi14: number;
  macdHistogram: number;
  atrPct: number;
  spreadPct: number;
  volumeSurgeRatio: number;
  volatilityRegime: SlVolatilityRegime;
  setupType: string;
  pullbackConfirmed: boolean;
  peakUnrealizedPct: number;
  trailingActivated: boolean;
}

export interface SlTradeJournalRecord {
  id: string;
  symbol: string;
  strategyVersionId: string;
  entryPrice: number;
  exitPrice: number;
  quantity: number;
  entryFeeUsdt: number;
  exitFeeUsdt: number;
  slippageUsdt: number;
  totalCostsUsdt: number;
  realizedGrossPnlUsdt: number;
  realizedNetPnlUsdt: number;
  rMultipleNet: number;
  isWinner: boolean;
  exitReason: string;
  holdMinutes: number;
  snapshot: SlTradeMarketSnapshot;
  mistakeFlags: SlMistakeCode[];
  openedAtMs: number;
  closedAtMs: number;
}

export interface SlPerformanceMetrics {
  totalTrades: number;
  winningTrades: number;
  losingTrades: number;
  winRatePct: number;
  grossProfitUsdt: number;
  grossLossUsdt: number;
  totalCostsUsdt: number;
  netPnlUsdt: number;
  netReturnPct: number;
  profitFactor: number;
  expectancyNetUsdt: number;
  avgWinNetUsdt: number;
  avgLossNetUsdt: number;
  avgRMultiple: number;
  maxDrawdownUsdt: number;
  maxDrawdownPct: number;
  returnToDrawdownRatio: number;
}

export interface SlMistakeSummaryItem {
  code: SlMistakeCode;
  count: number;
  lossCount: number;
  netPnlDragUsdt: number;
  guidance: string;
}

export interface SlSegmentPerformance {
  segmentKey: string;
  segmentType: "SYMBOL" | "VOLATILITY" | "HTF_BIAS" | "SETUP";
  totalTrades: number;
  winRatePct: number;
  expectancyNetUsdt: number;
  netPnlUsdt: number;
  underperforming: boolean;
}

export interface SlWinLossComparison {
  winnersAvgRsi: number;
  losersAvgRsi: number;
  winnersAvgAtrPct: number;
  losersAvgAtrPct: number;
  winnersAvgSpreadPct: number;
  losersAvgSpreadPct: number;
  winnersAvgVolumeSurge: number;
  losersAvgVolumeSurge: number;
  winnersAvgHoldMin: number;
  losersAvgHoldMin: number;
}

export interface SlWalkForwardFoldResult {
  foldIndex: number;
  inSampleBars: number;
  outOfSampleBars: number;
  candidateIs: SlPerformanceMetrics;
  candidateOos: SlPerformanceMetrics;
  productionOos: SlPerformanceMetrics;
}

export interface SlStrategyEvaluationReport {
  id: string;
  symbol: string;
  candidateVersionId: string;
  productionVersionId: string;
  barsAnalyzed: number;
  folds: number;
  feeRatePerSide: number;
  spreadPctApplied: number;
  slippageRatePerSide: number;
  candidateInSample: SlPerformanceMetrics;
  candidateOutOfSample: SlPerformanceMetrics;
  productionOutOfSample: SlPerformanceMetrics;
  deltaOosNetPnlUsdt: number;
  deltaOosProfitFactor: number;
  deltaOosExpectancyUsdt: number;
  deltaOosMaxDrawdownUsdt: number;
  overfittingGapPct: number; // IS win/expectancy drop into OOS
  overfittingRisk: "LOW" | "MODERATE" | "HIGH";
  estimatedPValue: number; // one-sided binomial/t approximation
  minStatisticalEvidenceMet: boolean;
  statisticalEvidenceReasons: string[];
  verdict: SlEvaluationVerdict;
  foldDetails: SlWalkForwardFoldResult[];
  evaluatedAtMs: number;
  whatImproved: string[];
  whatDeteriorated: string[];
  whySummary: string;
  recommendedAction: string;
}

export interface SlPromotionEvent {
  id: string;
  action: "PROMOTE" | "ROLLBACK" | "BLOCKED_UNTESTED";
  fromVersionId: string;
  toVersionId: string;
  reason: string;
  timestampMs: number;
}

export interface SlLearningReport {
  generatedAtMs: number;
  overall: SlPerformanceMetrics;
  winLoss: SlWinLossComparison;
  recurringMistakes: SlMistakeSummaryItem[];
  underperformingSegments: SlSegmentPerformance[];
  allSegments: SlSegmentPerformance[];
  whatImproved: string[];
  whatDeteriorated: string[];
  whyExplanation: string;
  sampleAdequate: boolean;
  riskLimitsLocked: SlImmutableRiskLimits;
}

export interface StoredSelfLearningState {
  startingCapitalUsdt: number;
  productionVersionId: string;
  versions: SlStrategyVersion[];
  tradeJournal: SlTradeJournalRecord[];
  evaluations: SlStrategyEvaluationReport[];
  promotionHistory: SlPromotionEvent[];
  lastLearningReport: SlLearningReport | null;
  lastUpdatedAtMs: number;
}



