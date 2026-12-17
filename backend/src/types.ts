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

export type TradeOrigin = "AI" | "MANUAL";
export type TradeExecutionMode = "PAPER" | "TESTNET" | "LIVE";
export type ProtectionStatus =
  | "VERIFIED"
  | "PENDING"
  | "PARTIAL"
  | "REJECTED"
  | "CANCELED"
  | "TRIGGERED"
  | "NONE"
  | "EMERGENCY_CLOSED";

export type ClosingReasonCode =
  | "STOP_LOSS"
  | "TAKE_PROFIT"
  | "MANUAL"
  | "AI_EXIT"
  | "EMERGENCY"
  | "LIQUIDATION";

export type NotificationEventType =
  | "AI_TRADE_OPENED"
  | "MANUAL_TRADE_DETECTED"
  | "ENTRY_PARTIAL_FILL"
  | "ENTRY_FULL_FILL"
  | "SL_PLACED"
  | "TP_PLACED"
  | "SL_TRIGGERED"
  | "TP_TRIGGERED"
  | "POSITION_CLOSED"
  | "POSITION_CLOSED_MANUAL"
  | "EMERGENCY_CLOSURE"
  | "PROTECTIVE_ORDER_REJECTED"
  | "PROTECTIVE_ORDER_CANCELED"
  | "TRACKING_CONNECTION_LOST"
  | "LIQUIDATION_WARNING"
  | "KEEP_TRACKING_UPDATE"
  | "SYSTEM_ALERT";

export interface UnifiedTradeEvent {
  id: string;
  positionKey: string;
  symbol: string;
  eventType: string;
  title: string;
  detail: string;
  price?: number;
  quantity?: number;
  orderId?: string;
  createdAtMs: number;
}

export interface StoredClosedTradeRecord {
  id: string;
  positionKey?: string;
  symbol: string;
  positionSide: "LONG" | "SHORT";
  mode: TradeExecutionMode;
  environment?: BinanceEnvironment | "PAPER";
  origin?: TradeOrigin;
  leverage: number;
  quantity: number;
  entryPrice: number;
  exitPrice: number;
  grossPnlUsdt: number;
  feeUsdt: number;
  entryFeeUsdt?: number;
  exitFeeUsdt?: number;
  fundingFeeUsdt?: number;
  netPnlUsdt: number;
  roePct: number;
  durationMs: number;
  closingReason: string;
  closingReasonCode?: ClosingReasonCode;
  entryOrderId?: string;
  exitOrderId?: string;
  stopLoss?: number;
  takeProfit?: number;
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
  mode: TradeExecutionMode;
  environment?: BinanceEnvironment | "PAPER";
  origin?: TradeOrigin;
  marginType?: "ISOLATED" | "CROSSED";
  openedAtMs: number;
  entryPrice: number;
  lastMarkPrice: number;
  quantity: number;
  origQty?: number;
  executedQty?: number;
  notionalUsdt: number;
  initialMarginUsdt: number;
  maintenanceMarginUsdt?: number;
  lastUnrealizedPnlUsdt: number;
  realizedPnlUsdt?: number;
  entryFeeUsdt?: number;
  exitFeeUsdt?: number;
  fundingFeeUsdt?: number;
  liquidationPrice: number;
  stopLoss: number;
  takeProfit: number;
  entryOrderId?: string;
  entryOrderStatus?: string;
  stopLossOrderId?: string;
  takeProfitOrderId?: string;
  stopLossVerified: boolean;
  takeProfitVerified: boolean;
  stopLossStatus?: ProtectionStatus;
  takeProfitStatus?: ProtectionStatus;
  trailingStopEnabled?: boolean;
  lastAdjustmentAtMs: number;
  lastSyncAtMs?: number;
  liquidationWarnedAtMs?: number;
  protectionAlertedAtMs?: number;
  events?: UnifiedTradeEvent[];
}

export interface StoredNotificationEvent {
  id: string;
  eventId?: string;
  eventType?: NotificationEventType;
  category: "AI" | "ORDER" | "KEEP_TRACKING" | "TRADE_CLOSE" | "SYSTEM";
  title: string;
  body: string;
  symbol: string;
  environment?: BinanceEnvironment | "PAPER";
  positionKey?: string;
  origin?: TradeOrigin;
  positionSide?: "LONG" | "SHORT";
  entryPrice?: number;
  quantity?: number;
  leverage?: number;
  stopLoss?: number;
  takeProfit?: number;
  currentPnlUsdt?: number;
  tradeStatus?: string;
  urgent?: boolean;
  createdAtMs: number;
  tradeClose?: {
    symbol: string;
    positionSide: string;
    leverage: number;
    mode: string;
    origin?: TradeOrigin;
    entryPrice: number;
    exitPrice: number;
    quantity: number;
    grossPnlUsdt?: number;
    netPnlUsdt: number;
    roePct: number;
    totalFeesUsdt: number;
    fundingFeeUsdt?: number;
    durationMs: number;
    closingReason: string;
    closingReasonCode?: ClosingReasonCode;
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
