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
  ENFORCE_APP_CHECK?: string;
  ALLOWED_ORIGINS?: string;
  CREDENTIAL_ENCRYPTION_KEY?: string;
  WORKER_ACCESS_TOKEN?: string;
  BINANCE_API_KEY?: string;
  BINANCE_API_SECRET?: string;
  BINANCE_ENV?: string;
  NEMOTRADE_KV?: KVNamespaceLike;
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
}
