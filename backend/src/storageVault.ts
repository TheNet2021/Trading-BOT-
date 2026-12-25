import { AI_PROVIDER_CATALOG, AI_PROVIDER_PRIORITY, MultiProviderAiGateway } from "./aiGateway";
import {
  canUseGlobalWorkerCredentials,
  computeDailyPnlUsdt,
  globalExposureLimitsFromEnv,
  isUidAllowedWhenAllowlistConfigured,
  withKeyedLock,
} from "./criticalSafety";
import { decryptCredentialSecret, encryptCredentialSecret, maskApiKey } from "./cryptoWeb";
import {
  AiGatewayAttemptLog,
  AiProviderId,
  AiProviderStatsRecord,
  BinanceEnvironment,
  EncryptedBlob,
  StoredAiGatewayTelemetry,
  StoredBinanceStatus,
  StoredClosedTradeRecord,
  StoredDiagnosticExecutionState,
  StoredEngineConfig,
  StoredEngineRuntime,
  StoredNotificationEvent,
  StoredModuleState,
  StoredTrackedPosition,
  TradingModuleId,
  WorkerEnv,
} from "./types";

interface StoredVaultRecord {
  environment: BinanceEnvironment;
  encryptedKey: EncryptedBlob;
  encryptedSecret: EncryptedBlob;
  updatedAtIso: string;
}

const memoryVault = new Map<string, StoredVaultRecord>();
const memoryStatus = new Map<string, StoredBinanceStatus>();
const memoryEngine = new Map<string, StoredEngineRuntime>();
const memoryEngineConfig = new Map<string, StoredEngineConfig>();
const memoryTrackedPositions = new Map<string, StoredTrackedPosition[]>();
const memoryNotifications = new Map<string, StoredNotificationEvent[]>();
const memoryDiagState = new Map<string, StoredDiagnosticExecutionState>();
const memoryClosedTrades = new Map<string, StoredClosedTradeRecord[]>();
const memoryAiTelemetry = new Map<string, StoredAiGatewayTelemetry>();
const memoryModuleStates = new Map<string, StoredModuleState>();
const memoryRegisteredUids = new Set<string>(["worker_owner"]);
const memoryExposureReservations = new Map<
  string,
  Array<{ id: string; notionalUsdt: number; expiresAtMs: number }>
>();

export interface DecryptedCredentials {
  apiKey: string;
  apiSecret: string;
  environment: BinanceEnvironment;
  source: "KV_ENCRYPTED" | "WORKER_SECRETS" | "MEMORY_EPHEMERAL";
}

export class FreePlanStorageVault {
  constructor(private readonly env: WorkerEnv) {}

  private async putJson(key: string, value: unknown): Promise<void> {
    if (this.env.NEMOTRADE_KV) {
      await this.env.NEMOTRADE_KV.put(key, JSON.stringify(value));
    }
  }

  private async getJson<T>(key: string): Promise<T | null> {
    if (!this.env.NEMOTRADE_KV) return null;
    const raw = await this.env.NEMOTRADE_KV.get(key);
    if (!raw) return null;
    try {
      return JSON.parse(raw) as T;
    } catch {
      return null;
    }
  }

  async registerActiveUser(uid: string): Promise<void> {
    if (!uid) return;
    // With an owner allowlist configured, strangers never join the cron set.
    if (!isUidAllowedWhenAllowlistConfigured(uid, this.env)) return;
    memoryRegisteredUids.add(uid);
    if (this.env.NEMOTRADE_KV) {
      const existing = (await this.getJson<string[]>("engine_users")) || ["worker_owner"];
      if (!existing.includes(uid)) {
        const next = [...existing, uid].slice(-50);
        await this.putJson("engine_users", next);
      }
    }
  }

  async listRegisteredUsers(): Promise<string[]> {
    if (this.env.NEMOTRADE_KV) {
      const list = (await this.getJson<string[]>("engine_users")) || ["worker_owner"];
      return Array.from(new Set(["worker_owner", ...list]));
    }
    return Array.from(new Set(["worker_owner", ...memoryRegisteredUids]));
  }

  async saveEncryptedCredentials(
    uid: string,
    apiKey: string,
    apiSecret: string,
    environment: BinanceEnvironment,
    balancesCount: number,
    futuresEnabled = true,
    walletBalanceUsdt = 0,
    availableMarginUsdt = 0,
    dualSidePosition?: boolean,
    multiAssetsMargin?: boolean
  ): Promise<StoredBinanceStatus> {
    await this.registerActiveUser(uid);
    const masterSecret = this.env.CREDENTIAL_ENCRYPTION_KEY || "";
    const encryptedKey = await encryptCredentialSecret(apiKey, masterSecret);
    const encryptedSecret = await encryptCredentialSecret(apiSecret, masterSecret);
    const nowIso = new Date().toISOString();

    const record: StoredVaultRecord = {
      environment,
      encryptedKey,
      encryptedSecret,
      updatedAtIso: nowIso,
    };

    const storageBackend = this.env.NEMOTRADE_KV ? "KV_ENCRYPTED" : "MEMORY_EPHEMERAL";
    const status: StoredBinanceStatus = {
      userId: uid,
      connected: true,
      environment,
      maskedApiKey: maskApiKey(apiKey),
      spotPermissionVerified: false,
      futuresPermissionVerified: futuresEnabled,
      withdrawalsDisabledVerified: true,
      walletBalanceUsdt: Number(walletBalanceUsdt.toFixed(4)),
      availableMarginUsdt: Number(availableMarginUsdt.toFixed(4)),
      dualSidePosition,
      multiAssetsMargin,
      storageBackend,
      lastSyncMessage: this.env.NEMOTRADE_KV
        ? `Verified USD-M Futures ${environment} (${balancesCount} assets, $${availableMarginUsdt.toFixed(2)} avail, AES-256-GCM KV).`
        : `Verified USD-M Futures ${environment} (${balancesCount} assets, $${availableMarginUsdt.toFixed(2)} avail). Bind NEMOTRADE_KV for persistent storage.`,
      updatedAtIso: nowIso,
    };

    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`vault:${uid}`, record);
      await this.putJson(`status:${uid}`, status);
    } else {
      memoryVault.set(uid, record);
      memoryStatus.set(uid, status);
    }

    return status;
  }

  async getCredentials(uid: string): Promise<DecryptedCredentials | null> {
    if (this.env.NEMOTRADE_KV) {
      const rec = await this.getJson<StoredVaultRecord>(`vault:${uid}`);
      if (rec) {
        const master = this.env.CREDENTIAL_ENCRYPTION_KEY || "";
        return {
          apiKey: await decryptCredentialSecret(rec.encryptedKey, master),
          apiSecret: await decryptCredentialSecret(rec.encryptedSecret, master),
          environment: rec.environment,
          source: "KV_ENCRYPTED",
        };
      }
    } else {
      const mem = memoryVault.get(uid);
      if (mem) {
        const master = this.env.CREDENTIAL_ENCRYPTION_KEY || "";
        return {
          apiKey: await decryptCredentialSecret(mem.encryptedKey, master),
          apiSecret: await decryptCredentialSecret(mem.encryptedSecret, master),
          environment: mem.environment,
          source: "MEMORY_EPHEMERAL",
        };
      }
    }

    const secretKey = (this.env.BINANCE_API_KEY || "").trim();
    const secretVal = (this.env.BINANCE_API_SECRET || "").trim();
    // Global Worker-Secret credentials are owner-only (C1, fail-closed):
    // a Firebase uid needs OWNER_UID/ALLOWED_UIDS; worker_owner always may.
    if (secretKey && secretVal && canUseGlobalWorkerCredentials(uid, this.env)) {
      const binEnv: BinanceEnvironment =
        (this.env.BINANCE_ENV || "").toUpperCase() === "MAINNET" ? "MAINNET" : "TESTNET";
      return {
        apiKey: secretKey,
        apiSecret: secretVal,
        environment: binEnv,
        source: "WORKER_SECRETS",
      };
    }

    return null;
  }

  async getStatus(uid: string): Promise<StoredBinanceStatus> {
    if (this.env.NEMOTRADE_KV) {
      const parsed = await this.getJson<StoredBinanceStatus>(`status:${uid}`);
      if (parsed) {
        return {
          ...parsed,
          futuresPermissionVerified: parsed.futuresPermissionVerified ?? parsed.connected,
        };
      }
    } else {
      const mem = memoryStatus.get(uid);
      if (mem) return mem;
    }

    const secretKey = (this.env.BINANCE_API_KEY || "").trim();
    const secretVal = (this.env.BINANCE_API_SECRET || "").trim();
    // Global Worker-Secret credentials are owner-only (C1, fail-closed):
    // a Firebase uid needs OWNER_UID/ALLOWED_UIDS; worker_owner always may.
    if (secretKey && secretVal && canUseGlobalWorkerCredentials(uid, this.env)) {
      const binEnv: BinanceEnvironment =
        (this.env.BINANCE_ENV || "").toUpperCase() === "MAINNET" ? "MAINNET" : "TESTNET";
      return {
        userId: uid,
        connected: true,
        environment: binEnv,
        maskedApiKey: maskApiKey(secretKey),
        spotPermissionVerified: false,
        futuresPermissionVerified: true,
        withdrawalsDisabledVerified: true,
        storageBackend: "WORKER_SECRETS",
        lastSyncMessage: `USD-M Futures configured via Cloudflare Worker Secrets (${binEnv}).`,
        updatedAtIso: new Date().toISOString(),
      };
    }

    return {
      userId: uid,
      connected: false,
      environment: "PAPER",
      maskedApiKey: "",
      spotPermissionVerified: false,
      futuresPermissionVerified: false,
      withdrawalsDisabledVerified: false,
      storageBackend: this.env.NEMOTRADE_KV ? "KV_ENCRYPTED" : "NONE",
      lastSyncMessage: "No Binance USD-M Futures API credentials connected.",
      updatedAtIso: new Date().toISOString(),
    };
  }

  async updateStatusSnapshot(uid: string, patch: Partial<StoredBinanceStatus>): Promise<void> {
    const current = await this.getStatus(uid);
    const updated: StoredBinanceStatus = {
      ...current,
      ...patch,
      userId: uid,
      updatedAtIso: new Date().toISOString(),
    };
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`status:${uid}`, updated);
    } else {
      memoryStatus.set(uid, updated);
    }
  }

  async disconnect(uid: string): Promise<void> {
    if (this.env.NEMOTRADE_KV) {
      await this.env.NEMOTRADE_KV.delete(`vault:${uid}`);
      await this.env.NEMOTRADE_KV.delete(`status:${uid}`);
    }
    memoryVault.delete(uid);
    memoryStatus.delete(uid);
  }

  async getEngineRuntime(uid: string): Promise<StoredEngineRuntime> {
    if (this.env.NEMOTRADE_KV) {
      const stored = await this.getJson<StoredEngineRuntime>(`engine:${uid}`);
      if (stored) return stored;
    } else {
      const mem = memoryEngine.get(uid);
      if (mem) return mem;
    }
    return {
      userId: uid,
      status: "STOPPED",
      activeMode: "PAPER",
      allocatedCapitalUsdt: 0,
      allocatedUsedUsdt: 0,
      dailyPnlUsdt: 0,
      totalRealizedPnlUsdt: 0,
      openPositionsCount: 0,
      cycleCount: 0,
      lastActionSummary: "USD-M Futures AI Engine ready.",
      lastCycleTimestampMs: 0,
      recentOrderTimestampsMs: {},
    };
  }

  async saveEngineRuntime(runtime: StoredEngineRuntime): Promise<void> {
    await this.registerActiveUser(runtime.userId);
    // Serialize read-modify-write per uid within this isolate and bump a
    // monotonic version so stale overwrites are at least detectable. KV is
    // eventually consistent, so cross-isolate atomicity still needs a
    // Durable Object (documented residual risk).
    await withKeyedLock(`engine:${runtime.userId}`, async () => {
      const existing = this.env.NEMOTRADE_KV
        ? await this.getJson<StoredEngineRuntime>(`engine:${runtime.userId}`)
        : memoryEngine.get(runtime.userId) || null;
      const nextVersion = Math.max(existing?.stateVersion || 0, runtime.stateVersion || 0) + 1;
      runtime.stateVersion = nextVersion;
      if (this.env.NEMOTRADE_KV) {
        await this.putJson(`engine:${runtime.userId}`, runtime);
      } else {
        memoryEngine.set(runtime.userId, runtime);
      }
    });
  }

  /** Daily net PnL (UTC day) computed from actually closed trades (C7). */
  async getDailyPnlUsdt(uid: string, nowMs = Date.now()): Promise<number> {
    const trades = await this.getClosedTrades(uid);
    return computeDailyPnlUsdt(trades, nowMs);
  }

  /**
   * Cross-engine exposure reservation in KV (best effort: KV has no CAS,
   * so this narrows but cannot eliminate cross-isolate races; the Futures
   * client also gates on live account positions). Idempotent per id.
   */
  async acquireExposureReservation(
    uid: string,
    reservationId: string,
    notionalUsdt: number,
    ttlMs = 10 * 60 * 1000
  ): Promise<{ approved: boolean; reason: string }> {
    if (!reservationId || !Number.isFinite(notionalUsdt) || notionalUsdt <= 0) {
      return { approved: false, reason: "Exposure reservation: invalid id or notional (fail-closed)." };
    }
    const limits = globalExposureLimitsFromEnv(this.env);
    if (!Number.isFinite(limits.maxTotalNotionalUsdt)) {
      return { approved: false, reason: "Exposure reservation: invalid GLOBAL_MAX_TOTAL_NOTIONAL_USDT (fail-closed)." };
    }
    return withKeyedLock(`exposure:${uid}`, async () => {
      const now = Date.now();
      const key = `exposure_reservations:${uid}`;
      const stored =
        (this.env.NEMOTRADE_KV
          ? await this.getJson<Array<{ id: string; notionalUsdt: number; expiresAtMs: number }>>(key)
          : memoryExposureReservations.get(uid)) || [];
      const active = stored.filter((r) => r.expiresAtMs > now && Number.isFinite(r.notionalUsdt));
      if (active.some((r) => r.id === reservationId)) {
        return { approved: true, reason: "Exposure reservation already held for this order intent." };
      }
      const reserved = active.reduce((sum, r) => sum + Math.max(0, r.notionalUsdt), 0);
      if (reserved + notionalUsdt > limits.maxTotalNotionalUsdt) {
        return {
          approved: false,
          reason: `Exposure reservation: reserved $${reserved.toFixed(2)} + proposed $${notionalUsdt.toFixed(2)} exceeds global cap $${limits.maxTotalNotionalUsdt.toFixed(2)}.`,
        };
      }
      const next = [...active, { id: reservationId, notionalUsdt, expiresAtMs: now + ttlMs }];
      if (this.env.NEMOTRADE_KV) await this.putJson(key, next);
      else memoryExposureReservations.set(uid, next);
      return { approved: true, reason: "Exposure reservation acquired." };
    });
  }

  async releaseExposureReservation(uid: string, reservationId: string): Promise<void> {
    await withKeyedLock(`exposure:${uid}`, async () => {
      const key = `exposure_reservations:${uid}`;
      const stored =
        (this.env.NEMOTRADE_KV
          ? await this.getJson<Array<{ id: string; notionalUsdt: number; expiresAtMs: number }>>(key)
          : memoryExposureReservations.get(uid)) || [];
      const next = stored.filter((r) => r.id !== reservationId);
      if (this.env.NEMOTRADE_KV) await this.putJson(key, next);
      else memoryExposureReservations.set(uid, next);
    });
  }

  async getEngineConfig(uid: string): Promise<StoredEngineConfig> {
    if (this.env.NEMOTRADE_KV) {
      const stored = await this.getJson<StoredEngineConfig>(`engine_cfg:${uid}`);
      if (stored) {
        return {
          ...stored,
          scannerCategory: stored.scannerCategory ?? (stored.scanAllMarkets ? "ALL" : "FAV"),
          preferredProvider: stored.preferredProvider ?? "AUTO",
          preferredModel: stored.preferredModel ?? "",
          allowProviderFailover: stored.allowProviderFailover ?? true,
        };
      }
    } else {
      const mem = memoryEngineConfig.get(uid);
      if (mem) {
        return {
          ...mem,
          scannerCategory: mem.scannerCategory ?? (mem.scanAllMarkets ? "ALL" : "FAV"),
          preferredProvider: mem.preferredProvider ?? "AUTO",
          preferredModel: mem.preferredModel ?? "",
          allowProviderFailover: mem.allowProviderFailover ?? true,
        };
      }
    }
    return {
      userId: uid,
      tradingMode: "PAPER",
      liveModeUnlocked: false,
      allocatedCapitalUsdt: 0,
      futuresLeverage: 5,
      noLeverageMode: false,
      futuresMarginType: "ISOLATED",
      maxRiskPerTradePct: 1.5,
      maxDailyLossPct: 5.0,
      maxOpenPositions: 4,
      maxExposurePct: 80.0,
      minRiskRewardRatio: 1.5,
      minConfidence: 0.7,
      allowNoTrade: true,
      keepTrackingEnabled: true,
      scanAllMarkets: false,
      scannerCategory: "FAV",
      watchlistPairs: [],
      strategyRules: [],
      preferredProvider: "AUTO",
      preferredModel: "",
      allowProviderFailover: true,
      updatedAtIso: new Date().toISOString(),
    };
  }

  async saveEngineConfig(config: StoredEngineConfig): Promise<void> {
    await this.registerActiveUser(config.userId);
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`engine_cfg:${config.userId}`, config);
    } else {
      memoryEngineConfig.set(config.userId, config);
    }
  }

  async getTrackedPositions(uid: string): Promise<StoredTrackedPosition[]> {
    if (this.env.NEMOTRADE_KV) {
      return (await this.getJson<StoredTrackedPosition[]>(`tracked_pos:${uid}`)) || [];
    }
    return memoryTrackedPositions.get(uid) || [];
  }

  async saveTrackedPositions(uid: string, positions: StoredTrackedPosition[]): Promise<void> {
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`tracked_pos:${uid}`, positions.slice(0, 50));
    } else {
      memoryTrackedPositions.set(uid, positions.slice(0, 50));
    }
  }

  async getNotifications(uid: string): Promise<StoredNotificationEvent[]> {
    if (this.env.NEMOTRADE_KV) {
      return (await this.getJson<StoredNotificationEvent[]>(`notifications:${uid}`)) || [];
    }
    return memoryNotifications.get(uid) || [];
  }

  async pushNotification(uid: string, event: StoredNotificationEvent): Promise<void> {
    const existing = await this.getNotifications(uid);
    const next = [event, ...existing.filter((e) => e.id !== event.id)].slice(0, 50);
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`notifications:${uid}`, next);
    } else {
      memoryNotifications.set(uid, next);
    }
  }

  async acknowledgeNotifications(uid: string, ids: string[]): Promise<StoredNotificationEvent[]> {
    const idSet = new Set(ids);
    const existing = await this.getNotifications(uid);
    const remaining = ids.length === 0 ? [] : existing.filter((e) => !idSet.has(e.id));
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`notifications:${uid}`, remaining);
    } else {
      memoryNotifications.set(uid, remaining);
    }
    return remaining;
  }

  async getDiagnosticExecutionState(uid: string): Promise<StoredDiagnosticExecutionState> {
    if (this.env.NEMOTRADE_KV) {
      const stored = await this.getJson<StoredDiagnosticExecutionState>(`diag_exec:${uid}`);
      if (stored) return stored;
    } else {
      const mem = memoryDiagState.get(uid);
      if (mem) return mem;
    }
    return {
      userId: uid,
      orderExecutionReady: false,
      stopLossVerified: false,
      takeProfitVerified: false,
      lastOrderCheckAtMs: 0,
    };
  }

  async saveDiagnosticExecutionState(state: StoredDiagnosticExecutionState): Promise<void> {
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`diag_exec:${state.userId}`, state);
    } else {
      memoryDiagState.set(state.userId, state);
    }
  }

  async getClosedTrades(uid: string): Promise<StoredClosedTradeRecord[]> {
    if (this.env.NEMOTRADE_KV) {
      return (await this.getJson<StoredClosedTradeRecord[]>(`perf_trades:${uid}`)) || [];
    }
    return memoryClosedTrades.get(uid) || [];
  }

  async saveClosedTrade(uid: string, record: StoredClosedTradeRecord): Promise<void> {
    const existing = await this.getClosedTrades(uid);
    const deduped = [record, ...existing.filter((t) => t.id !== record.id)]
      .sort((a, b) => b.closedAtMs - a.closedAtMs)
      .slice(0, 200);
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`perf_trades:${uid}`, deduped);
    } else {
      memoryClosedTrades.set(uid, deduped);
    }
  }

  private buildEmptyAiTelemetry(uid: string): StoredAiGatewayTelemetry {
    const gateway = new MultiProviderAiGateway(this.env);
    const providers = {} as Record<AiProviderId, AiProviderStatsRecord>;
    for (const pid of AI_PROVIDER_PRIORITY) {
      const desc = AI_PROVIDER_CATALOG[pid];
      providers[pid] = {
        provider: pid,
        displayName: desc.displayName,
        defaultModel: gateway.resolveDefaultModel(pid),
        configured: gateway.isProviderConfigured(pid),
        requestsTotal: 0,
        successTotal: 0,
        failureTotal: 0,
        promptTokens: 0,
        completionTokens: 0,
        totalTokens: 0,
        lastLatencyMs: 0,
        lastHttpStatus: 0,
        lastResolvedModel: gateway.resolveDefaultModel(pid),
        cooldownUntilMs: 0,
        remainingRequests: null,
        remainingTokens: null,
        lastError: "",
        lastSuccessAtMs: 0,
        lastAttemptAtMs: 0,
      };
    }
    return {
      userId: uid,
      providers,
      recentAttempts: [],
      updatedAtMs: Date.now(),
    };
  }

  async getAiTelemetry(uid: string): Promise<StoredAiGatewayTelemetry> {
    const gateway = new MultiProviderAiGateway(this.env);
    const base = this.buildEmptyAiTelemetry(uid);
    const stored = this.env.NEMOTRADE_KV
      ? await this.getJson<StoredAiGatewayTelemetry>(`ai_telemetry:${uid}`)
      : memoryAiTelemetry.get(uid) || null;
    if (!stored) return base;

    const mergedProviders = { ...base.providers };
    for (const pid of AI_PROVIDER_PRIORITY) {
      const prev = stored.providers?.[pid];
      if (prev) {
        mergedProviders[pid] = {
          ...base.providers[pid],
          ...prev,
          displayName: AI_PROVIDER_CATALOG[pid].displayName,
          defaultModel: gateway.resolveDefaultModel(pid),
          configured: gateway.isProviderConfigured(pid),
        };
      }
    }
    return {
      userId: uid,
      providers: mergedProviders,
      recentAttempts: Array.isArray(stored.recentAttempts) ? stored.recentAttempts.slice(0, 25) : [],
      updatedAtMs: stored.updatedAtMs || Date.now(),
    };
  }

  async recordAiGatewayTelemetry(
    uid: string,
    attempts: AiGatewayAttemptLog[]
  ): Promise<StoredAiGatewayTelemetry> {
    const current = await this.getAiTelemetry(uid);
    if (!attempts || attempts.length === 0) return current;
    const now = Date.now();
    const providers = { ...current.providers };

    for (const attempt of attempts) {
      const prev = providers[attempt.provider];
      if (!prev) continue;
      const nextCooldown =
        attempt.cooldownAppliedMs > 0
          ? Math.max(prev.cooldownUntilMs || 0, attempt.timestampMs + attempt.cooldownAppliedMs)
          : attempt.ok
          ? 0
          : prev.cooldownUntilMs;

      providers[attempt.provider] = {
        ...prev,
        requestsTotal: prev.requestsTotal + 1,
        successTotal: prev.successTotal + (attempt.ok ? 1 : 0),
        failureTotal: prev.failureTotal + (attempt.ok ? 0 : 1),
        promptTokens: prev.promptTokens + (attempt.promptTokens || 0),
        completionTokens: prev.completionTokens + (attempt.completionTokens || 0),
        totalTokens: prev.totalTokens + (attempt.totalTokens || 0),
        lastLatencyMs: attempt.latencyMs || prev.lastLatencyMs,
        lastHttpStatus: attempt.httpStatus || prev.lastHttpStatus,
        lastResolvedModel: attempt.resolvedModel || prev.lastResolvedModel,
        cooldownUntilMs: nextCooldown,
        remainingRequests:
          attempt.remainingRequests !== undefined && attempt.remainingRequests !== null
            ? attempt.remainingRequests
            : prev.remainingRequests,
        remainingTokens:
          attempt.remainingTokens !== undefined && attempt.remainingTokens !== null
            ? attempt.remainingTokens
            : prev.remainingTokens,
        lastError: attempt.ok ? "" : attempt.error || prev.lastError,
        lastSuccessAtMs: attempt.ok ? attempt.timestampMs : prev.lastSuccessAtMs,
        lastAttemptAtMs: attempt.timestampMs,
      };
    }

    const recentAttempts = [...[...attempts].reverse(), ...current.recentAttempts].slice(0, 25);
    const updated: StoredAiGatewayTelemetry = {
      userId: uid,
      providers,
      recentAttempts,
      updatedAtMs: now,
    };

    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`ai_telemetry:${uid}`, updated);
    } else {
      memoryAiTelemetry.set(uid, updated);
    }
    return updated;
  }

  async getModuleState(uid: string, module: TradingModuleId): Promise<StoredModuleState> {
    const key = `module_state:${uid}:${module}`;
    const defaultRisk =
      module === "QUICK"
        ? {
            maxTradeAmountUsdt: 100,
            maxDailyLossUsdt: 100,
            leverage: 5,
            marginType: "ISOLATED" as const,
            maxOpenPositions: 1,
            cooldownSeconds: 20,
            updatedAtMs: 0,
          }
        : {
            maxTradeAmountUsdt: 250,
            maxDailyLossUsdt: 200,
            leverage: 5,
            marginType: "ISOLATED" as const,
            maxOpenPositions: 3,
            cooldownSeconds: 60,
            updatedAtMs: 0,
          };
    const empty: StoredModuleState = {
      module,
      riskConfig: defaultRisk,
      activePositions: [],
      closedTrades: [],
      notifications: [],
      auditLog: [],
      lastSyncAtMs: 0,
    };
    const stored = this.env.NEMOTRADE_KV
      ? await this.getJson<StoredModuleState>(key)
      : memoryModuleStates.get(key) || null;
    if (!stored) return empty;
    return {
      ...empty,
      ...stored,
      module,
      riskConfig: {
        ...defaultRisk,
        ...(stored.riskConfig || {}),
        maxOpenPositions: module === "QUICK" ? 1 : Math.min(10, Math.max(1, stored.riskConfig?.maxOpenPositions || 3)),
      },
      activePositions: Array.isArray(stored.activePositions) ? stored.activePositions : [],
      closedTrades: Array.isArray(stored.closedTrades) ? stored.closedTrades : [],
      notifications: Array.isArray(stored.notifications) ? stored.notifications : [],
      auditLog: Array.isArray(stored.auditLog) ? stored.auditLog : [],
    };
  }

  async saveModuleState(uid: string, module: TradingModuleId, state: StoredModuleState): Promise<StoredModuleState> {
    const key = `module_state:${uid}:${module}`;
    const trimmed: StoredModuleState = {
      ...state,
      module,
      riskConfig: {
        ...state.riskConfig,
        maxOpenPositions: module === "QUICK" ? 1 : Math.min(10, Math.max(1, state.riskConfig.maxOpenPositions || 3)),
      },
      closedTrades: state.closedTrades.slice(0, 200),
      notifications: state.notifications.slice(0, 120),
      auditLog: state.auditLog.slice(0, 200),
      lastSyncAtMs: Date.now(),
    };
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, trimmed);
    } else {
      memoryModuleStates.set(key, trimmed);
    }
    return trimmed;
  }

  async getMicroGrowthState(uid: string): Promise<import("./types").StoredMicroGrowthState> {
    const key = `micro_growth_state:${uid}`;
    const defaultConfig: import("./types").MicroGrowthConfig = {
      maxAllocationPct: 0.9,
      targetRiskPct: 0.01,
      maxRiskPct: 0.02,
      dailyMaxLossUsdt: 0.09,
      dailyProfitTargetMinUsdt: 0.1,
      dailyProfitTargetMaxUsdt: 0.2,
      maxOpenPositions: 1,
      maxEntriesPerDay: 2,
      minNetRewardRisk: 1.5,
      autoTradeEnabled: false,
      notificationsEnabled: true,
      updatedAtMs: 0,
    };
    const empty: import("./types").StoredMicroGrowthState = {
      config: defaultConfig,
      activePosition: null,
      closedTrades: [],
      notifications: [],
      auditLog: [],
      entryTimestampsMs: [],
      lastSyncAtMs: 0,
    };
    const stored = this.env.NEMOTRADE_KV
      ? await this.getJson<import("./types").StoredMicroGrowthState>(key)
      : (memoryMicroGrowthStates.get(key) || null);
    if (!stored) return empty;
    return {
      ...empty,
      ...stored,
      config: {
        ...defaultConfig,
        ...(stored.config || {}),
        maxAllocationPct: Math.min(0.9, Math.max(0.1, Number(stored.config?.maxAllocationPct ?? 0.9))),
        targetRiskPct: Math.min(0.02, Math.max(0.002, Number(stored.config?.targetRiskPct ?? 0.01))),
        maxRiskPct: Math.min(0.02, Math.max(0.005, Number(stored.config?.maxRiskPct ?? 0.02))),
        dailyMaxLossUsdt: Math.min(0.09, Math.max(0.01, Number(stored.config?.dailyMaxLossUsdt ?? 0.09))),
        maxOpenPositions: 1,
        maxEntriesPerDay: 2,
        minNetRewardRisk: Math.max(1.5, Number(stored.config?.minNetRewardRisk ?? 1.5)),
      },
      closedTrades: Array.isArray(stored.closedTrades) ? stored.closedTrades : [],
      notifications: Array.isArray(stored.notifications) ? stored.notifications : [],
      auditLog: Array.isArray(stored.auditLog) ? stored.auditLog : [],
      entryTimestampsMs: Array.isArray(stored.entryTimestampsMs) ? stored.entryTimestampsMs : [],
    };
  }

  async saveMicroGrowthState(
    uid: string,
    state: import("./types").StoredMicroGrowthState
  ): Promise<import("./types").StoredMicroGrowthState> {
    const key = `micro_growth_state:${uid}`;
    const trimmed: import("./types").StoredMicroGrowthState = {
      ...state,
      config: {
        ...state.config,
        maxAllocationPct: Math.min(0.9, Math.max(0.1, state.config.maxAllocationPct)),
        maxRiskPct: Math.min(0.02, Math.max(0.005, state.config.maxRiskPct)),
        dailyMaxLossUsdt: Math.min(0.09, Math.max(0.01, state.config.dailyMaxLossUsdt)),
        maxOpenPositions: 1,
        maxEntriesPerDay: 2,
        minNetRewardRisk: Math.max(1.5, state.config.minNetRewardRisk),
      },
      closedTrades: state.closedTrades.slice(0, 200),
      notifications: state.notifications.slice(0, 120),
      auditLog: state.auditLog.slice(0, 200),
      entryTimestampsMs: state.entryTimestampsMs.slice(-50),
      lastSyncAtMs: Date.now(),
    };
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, trimmed);
    } else {
      memoryMicroGrowthStates.set(key, trimmed);
    }
    return trimmed;
  }

  async getAutonomousSpotState(uid: string): Promise<import("./types").StoredAutonomousSpotState> {
    const key = `autonomous_spot_state:${uid}`;
    const defaultConfig: import("./types").AutonomousSpotConfig = {
      maxAllocationPct: 0.9,
      riskPerTradePct: 0.015,
      dailyMaxLossUsdt: 0.5,
      maxTradesPerDay: 3,
      minNetRewardRisk: 1.5,
      maxSpreadPct: 0.25,
      minQuoteVolume24h: 1_000_000,
      cooldownSeconds: 180,
      symbolAllowlist: [],
      updatedAtMs: 0,
    };
    const empty: import("./types").StoredAutonomousSpotState = {
      controlMode: "STOPPED",
      lifecycleState: "IDLE",
      config: defaultConfig,
      pendingOrder: null,
      activePosition: null,
      closedTrades: [],
      stateHistory: [],
      auditLog: [],
      processedExecutionIds: [],
      entryTimestampsMs: [],
      lastScan: null,
      lastError: null,
      lastRecoveryAtMs: 0,
      lastClosedAtMs: 0,
      lastTickAtMs: 0,
      backoffUntilMs: 0,
      consecutiveFailures: 0,
      lockOwnerId: null,
      lockExpiresAtMs: 0,
      version: 1,
    };
    const stored = this.env.NEMOTRADE_KV
      ? await this.getJson<import("./types").StoredAutonomousSpotState>(key)
      : (memoryAutonomousSpotStates.get(key) || null);
    if (!stored) return empty;
    return {
      ...empty,
      ...stored,
      config: {
        ...defaultConfig,
        ...(stored.config || {}),
        maxAllocationPct: Math.min(0.9, Math.max(0.1, Number(stored.config?.maxAllocationPct ?? 0.9))),
        riskPerTradePct: Math.min(0.02, Math.max(0.002, Number(stored.config?.riskPerTradePct ?? 0.015))),
        dailyMaxLossUsdt: Math.max(0.01, Number(stored.config?.dailyMaxLossUsdt ?? 0.5)),
        maxTradesPerDay: Math.min(10, Math.max(1, Math.round(Number(stored.config?.maxTradesPerDay ?? 3)))),
        minNetRewardRisk: Math.max(1.5, Number(stored.config?.minNetRewardRisk ?? 1.5)),
        maxSpreadPct: Math.min(1.0, Math.max(0.02, Number(stored.config?.maxSpreadPct ?? 0.25))),
        minQuoteVolume24h: Math.max(50_000, Number(stored.config?.minQuoteVolume24h ?? 1_000_000)),
        cooldownSeconds: Math.min(86_400, Math.max(0, Math.round(Number(stored.config?.cooldownSeconds ?? 180)))),
        symbolAllowlist: Array.isArray(stored.config?.symbolAllowlist)
          ? stored.config.symbolAllowlist.map((s) => String(s).trim().toUpperCase()).filter(Boolean)
          : [],
      },
      closedTrades: Array.isArray(stored.closedTrades) ? stored.closedTrades : [],
      stateHistory: Array.isArray(stored.stateHistory) ? stored.stateHistory : [],
      auditLog: Array.isArray(stored.auditLog) ? stored.auditLog : [],
      processedExecutionIds: Array.isArray(stored.processedExecutionIds) ? stored.processedExecutionIds : [],
      entryTimestampsMs: Array.isArray(stored.entryTimestampsMs) ? stored.entryTimestampsMs : [],
    };
  }

  async saveAutonomousSpotState(
    uid: string,
    state: import("./types").StoredAutonomousSpotState
  ): Promise<import("./types").StoredAutonomousSpotState> {
    const key = `autonomous_spot_state:${uid}`;
    const trimmed: import("./types").StoredAutonomousSpotState = {
      ...state,
      config: {
        ...state.config,
        maxAllocationPct: Math.min(0.9, Math.max(0.1, state.config.maxAllocationPct)),
        riskPerTradePct: Math.min(0.02, Math.max(0.002, state.config.riskPerTradePct)),
        dailyMaxLossUsdt: Math.max(0.01, state.config.dailyMaxLossUsdt),
        maxTradesPerDay: Math.min(10, Math.max(1, Math.round(state.config.maxTradesPerDay))),
        minNetRewardRisk: Math.max(1.5, state.config.minNetRewardRisk),
        maxSpreadPct: Math.min(1.0, Math.max(0.02, state.config.maxSpreadPct)),
        minQuoteVolume24h: Math.max(50_000, state.config.minQuoteVolume24h),
        cooldownSeconds: Math.min(86_400, Math.max(0, Math.round(state.config.cooldownSeconds))),
      },
      closedTrades: state.closedTrades.slice(0, 200),
      stateHistory: state.stateHistory.slice(0, 250),
      auditLog: state.auditLog.slice(0, 250),
      processedExecutionIds: state.processedExecutionIds.slice(-200),
      entryTimestampsMs: state.entryTimestampsMs.slice(-100),
      version: (state.version || 0) + 1,
    };
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, trimmed);
    } else {
      memoryAutonomousSpotStates.set(key, trimmed);
    }
    return trimmed;
  }

  async getMarketIntelligenceState(uid: string): Promise<import("./types").StoredMarketIntelligenceState> {
    const key = `market_intelligence_state:${uid}`;
    const defaultConfig: import("./types").MiConfig = {
      maxPairsToScan: 12,
      minQuoteVolume24h: 5_000_000,
      maxSpreadPct: 0.25,
      maxAbsChange24hPct: 35,
      minNetRewardRisk: 1.5,
      minConfidencePct: 58,
      requireStrictBothHtf: true,
      referenceNotionalUsdt: 25,
      makerFeeRate: 0.001,
      takerFeeRate: 0.001,
      slippageRatePerSide: 0.0005,
      dedupWindowMinutes: 60,
      symbolAllowlist: [],
      updatedAtMs: 0,
    };
    const empty: import("./types").StoredMarketIntelligenceState = {
      config: defaultConfig,
      lastScan: null,
      recentFingerprints: [],
      riskHandoffs: [],
      lastCalibration: null,
      totalScans: 0,
      lastUpdatedAtMs: 0,
    };
    const stored = this.env.NEMOTRADE_KV
      ? await this.getJson<import("./types").StoredMarketIntelligenceState>(key)
      : (memoryMarketIntelligenceStates.get(key) || null);
    if (!stored) return empty;
    return {
      ...empty,
      ...stored,
      config: {
        ...defaultConfig,
        ...(stored.config || {}),
        maxPairsToScan: Math.min(25, Math.max(3, Math.round(Number(stored.config?.maxPairsToScan ?? 12)))),
        minQuoteVolume24h: Math.max(100_000, Number(stored.config?.minQuoteVolume24h ?? 5_000_000)),
        maxSpreadPct: Math.min(1.0, Math.max(0.02, Number(stored.config?.maxSpreadPct ?? 0.25))),
        maxAbsChange24hPct: Math.min(100, Math.max(5, Number(stored.config?.maxAbsChange24hPct ?? 35))),
        minNetRewardRisk: Math.max(1.5, Number(stored.config?.minNetRewardRisk ?? 1.5)),
        minConfidencePct: Math.min(90, Math.max(40, Number(stored.config?.minConfidencePct ?? 58))),
        referenceNotionalUsdt: Math.max(5, Number(stored.config?.referenceNotionalUsdt ?? 25)),
        makerFeeRate: Math.min(0.005, Math.max(0, Number(stored.config?.makerFeeRate ?? 0.001))),
        takerFeeRate: Math.min(0.005, Math.max(0, Number(stored.config?.takerFeeRate ?? 0.001))),
        slippageRatePerSide: Math.min(0.01, Math.max(0, Number(stored.config?.slippageRatePerSide ?? 0.0005))),
        dedupWindowMinutes: Math.min(360, Math.max(5, Math.round(Number(stored.config?.dedupWindowMinutes ?? 60)))),
        symbolAllowlist: Array.isArray(stored.config?.symbolAllowlist)
          ? stored.config.symbolAllowlist.map((s) => String(s).trim().toUpperCase()).filter(Boolean)
          : [],
      },
      recentFingerprints: Array.isArray(stored.recentFingerprints) ? stored.recentFingerprints : [],
      riskHandoffs: Array.isArray(stored.riskHandoffs) ? stored.riskHandoffs : [],
    };
  }

  async saveMarketIntelligenceState(
    uid: string,
    state: import("./types").StoredMarketIntelligenceState
  ): Promise<import("./types").StoredMarketIntelligenceState> {
    const key = `market_intelligence_state:${uid}`;
    const trimmed: import("./types").StoredMarketIntelligenceState = {
      ...state,
      config: {
        ...state.config,
        maxPairsToScan: Math.min(25, Math.max(3, Math.round(state.config.maxPairsToScan))),
        minQuoteVolume24h: Math.max(100_000, state.config.minQuoteVolume24h),
        maxSpreadPct: Math.min(1.0, Math.max(0.02, state.config.maxSpreadPct)),
        minNetRewardRisk: Math.max(1.5, state.config.minNetRewardRisk),
        minConfidencePct: Math.min(90, Math.max(40, state.config.minConfidencePct)),
        dedupWindowMinutes: Math.min(360, Math.max(5, Math.round(state.config.dedupWindowMinutes))),
      },
      recentFingerprints: state.recentFingerprints.slice(-300),
      riskHandoffs: state.riskHandoffs.slice(0, 100),
      lastUpdatedAtMs: Date.now(),
    };
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, trimmed);
    } else {
      memoryMarketIntelligenceStates.set(key, trimmed);
    }
    return trimmed;
  }

  async getCapitalProtectionState(uid: string): Promise<import("./types").StoredCapitalProtectionState> {
    const key = `capital_protection_state:${uid}`;
    const defaultConfig: import("./types").CpConfig = {
      targetRiskPct: 0.01,
      maxRiskCeilingPct: 0.02,
      dailyLossLimitPct: 0.02,
      dailyLossAbsoluteCapUsdt: 0.09,
      absoluteDailyLossCapEnabled: true,
      maxOpenPositions: 1,
      maxEntriesPerDay: 2,
      minNetRewardRisk: 1.5,
      maxSpreadPct: 0.25,
      slippageRatePerSide: 0.0005,
      cashReservePct: 0.05,
      autoReduceUnprotectedExposure: true,
      updatedAtMs: 0,
    };
    const empty: import("./types").StoredCapitalProtectionState = {
      config: defaultConfig,
      dailyEquityUtcDay: "",
      dailyStartingEquityUsdt: 0,
      activePosition: null,
      closedTrades: [],
      entryTimestampsMs: [],
      alerts: [],
      lastEvaluation: null,
      lastReconciliation: null,
      lastUpdatedAtMs: 0,
    };
    const stored = this.env.NEMOTRADE_KV
      ? await this.getJson<import("./types").StoredCapitalProtectionState>(key)
      : (memoryCapitalProtectionStates.get(key) || null);
    if (!stored) return empty;
    return {
      ...empty,
      ...stored,
      config: {
        ...defaultConfig,
        ...(stored.config || {}),
        // Hard server-side risk preservation clamps
        targetRiskPct: Math.min(0.02, Math.max(0.0025, Number(stored.config?.targetRiskPct ?? 0.01))),
        maxRiskCeilingPct: Math.min(0.02, Math.max(0.005, Number(stored.config?.maxRiskCeilingPct ?? 0.02))),
        dailyLossLimitPct: Math.min(0.02, Math.max(0.005, Number(stored.config?.dailyLossLimitPct ?? 0.02))),
        dailyLossAbsoluteCapUsdt: Math.min(0.5, Math.max(0.01, Number(stored.config?.dailyLossAbsoluteCapUsdt ?? 0.09))),
        maxOpenPositions: 1,
        maxEntriesPerDay: 2,
        minNetRewardRisk: Math.max(1.5, Number(stored.config?.minNetRewardRisk ?? 1.5)),
        maxSpreadPct: Math.min(1.0, Math.max(0.02, Number(stored.config?.maxSpreadPct ?? 0.25))),
        slippageRatePerSide: Math.min(0.01, Math.max(0, Number(stored.config?.slippageRatePerSide ?? 0.0005))),
        cashReservePct: Math.min(0.3, Math.max(0, Number(stored.config?.cashReservePct ?? 0.05))),
      },
      closedTrades: Array.isArray(stored.closedTrades) ? stored.closedTrades : [],
      entryTimestampsMs: Array.isArray(stored.entryTimestampsMs) ? stored.entryTimestampsMs : [],
      alerts: Array.isArray(stored.alerts) ? stored.alerts : [],
    };
  }

  async saveCapitalProtectionState(
    uid: string,
    state: import("./types").StoredCapitalProtectionState
  ): Promise<import("./types").StoredCapitalProtectionState> {
    const key = `capital_protection_state:${uid}`;
    const trimmed: import("./types").StoredCapitalProtectionState = {
      ...state,
      config: {
        ...state.config,
        targetRiskPct: Math.min(0.02, Math.max(0.0025, state.config.targetRiskPct)),
        maxRiskCeilingPct: Math.min(0.02, Math.max(0.005, state.config.maxRiskCeilingPct)),
        dailyLossLimitPct: Math.min(0.02, Math.max(0.005, state.config.dailyLossLimitPct)),
        dailyLossAbsoluteCapUsdt: Math.min(0.5, Math.max(0.01, state.config.dailyLossAbsoluteCapUsdt)),
        maxOpenPositions: 1,
        maxEntriesPerDay: 2,
        minNetRewardRisk: Math.max(1.5, state.config.minNetRewardRisk),
      },
      closedTrades: state.closedTrades.slice(0, 200),
      entryTimestampsMs: state.entryTimestampsMs.slice(-100),
      alerts: state.alerts.slice(0, 150),
      lastUpdatedAtMs: Date.now(),
    };
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, trimmed);
    } else {
      memoryCapitalProtectionStates.set(key, trimmed);
    }
    return trimmed;
  }

  async getProfitOptimizationState(uid: string): Promise<import("./types").StoredProfitOptimizationState> {
    const key = `profit_optimization_state:${uid}`;
    const defaultConfig: import("./types").PoConfig = {
      capitalReservePct: 0.15,
      baseRiskPct: 0.01,
      minNetRewardRisk: 1.5,
      dailyTargetMinUsdt: 0.1,
      dailyTargetMaxUsdt: 0.2,
      stopAfterSoftTargetReached: true,
      stopAtTargetBand: "MIN",
      maxEntriesPerDay: 2,
      maxSpreadPct: 0.2,
      maxAtrPct: 3.5,
      maxAtrSpikeRatio: 2.2,
      makerFeeRate: 0.001,
      takerFeeRate: 0.001,
      slippageRatePerSide: 0.0005,
      trailingActivateAtR: 1.0,
      trailingAtrMultiplier: 1.5,
      trailingMinLockNetUsdt: 0.01,
      cooldownAfterLossMinutes: 60,
      updatedAtMs: 0,
    };
    const empty: import("./types").StoredProfitOptimizationState = {
      config: defaultConfig,
      startingCapitalBaseUsdt: 4.5,
      closedTrades: [],
      entryTimestampsMs: [],
      rejectedOpportunities: [],
      missedOpportunities: [],
      lastEvaluation: null,
      lastTrailingEvaluation: null,
      lastUpdatedAtMs: 0,
    };
    const stored = this.env.NEMOTRADE_KV
      ? await this.getJson<import("./types").StoredProfitOptimizationState>(key)
      : (memoryProfitOptimizationStates.get(key) || null);
    if (!stored) return empty;
    const rawMin = Math.max(0.01, Math.min(50, Number(stored.config?.dailyTargetMinUsdt ?? 0.1)));
    const rawMax = Math.max(rawMin, Math.min(100, Number(stored.config?.dailyTargetMaxUsdt ?? 0.2)));
    return {
      ...empty,
      ...stored,
      startingCapitalBaseUsdt: Math.max(1, Number(stored.startingCapitalBaseUsdt ?? 4.5)),
      config: {
        ...defaultConfig,
        ...(stored.config || {}),
        // Hard server-side risk-adjusted clamps
        capitalReservePct: Math.min(0.5, Math.max(0.05, Number(stored.config?.capitalReservePct ?? 0.15))),
        baseRiskPct: Math.min(0.02, Math.max(0.0025, Number(stored.config?.baseRiskPct ?? 0.01))),
        minNetRewardRisk: Math.max(1.5, Number(stored.config?.minNetRewardRisk ?? 1.5)),
        dailyTargetMinUsdt: rawMin,
        dailyTargetMaxUsdt: rawMax,
        stopAtTargetBand: stored.config?.stopAtTargetBand === "MAX" ? "MAX" : "MIN",
        maxEntriesPerDay: Math.min(3, Math.max(1, Math.round(Number(stored.config?.maxEntriesPerDay ?? 2)))),
        maxSpreadPct: Math.min(1.0, Math.max(0.02, Number(stored.config?.maxSpreadPct ?? 0.2))),
        maxAtrPct: Math.min(10, Math.max(0.5, Number(stored.config?.maxAtrPct ?? 3.5))),
        maxAtrSpikeRatio: Math.min(5.0, Math.max(1.2, Number(stored.config?.maxAtrSpikeRatio ?? 2.2))),
        makerFeeRate: Math.min(0.005, Math.max(0, Number(stored.config?.makerFeeRate ?? 0.001))),
        takerFeeRate: Math.min(0.005, Math.max(0, Number(stored.config?.takerFeeRate ?? 0.001))),
        slippageRatePerSide: Math.min(0.01, Math.max(0, Number(stored.config?.slippageRatePerSide ?? 0.0005))),
        trailingActivateAtR: Math.max(0.75, Math.min(4.0, Number(stored.config?.trailingActivateAtR ?? 1.0))),
        trailingAtrMultiplier: Math.max(0.8, Math.min(4.0, Number(stored.config?.trailingAtrMultiplier ?? 1.5))),
        trailingMinLockNetUsdt: Math.max(0, Math.min(10, Number(stored.config?.trailingMinLockNetUsdt ?? 0.01))),
        cooldownAfterLossMinutes: Math.max(15, Math.min(1440, Math.round(Number(stored.config?.cooldownAfterLossMinutes ?? 60)))),
      },
      closedTrades: Array.isArray(stored.closedTrades) ? stored.closedTrades : [],
      entryTimestampsMs: Array.isArray(stored.entryTimestampsMs) ? stored.entryTimestampsMs : [],
      rejectedOpportunities: Array.isArray(stored.rejectedOpportunities) ? stored.rejectedOpportunities : [],
      missedOpportunities: Array.isArray(stored.missedOpportunities) ? stored.missedOpportunities : [],
    };
  }

  async saveProfitOptimizationState(
    uid: string,
    state: import("./types").StoredProfitOptimizationState
  ): Promise<import("./types").StoredProfitOptimizationState> {
    const key = `profit_optimization_state:${uid}`;
    const rawMin = Math.max(0.01, Math.min(50, state.config.dailyTargetMinUsdt));
    const rawMax = Math.max(rawMin, Math.min(100, state.config.dailyTargetMaxUsdt));
    const trimmed: import("./types").StoredProfitOptimizationState = {
      ...state,
      startingCapitalBaseUsdt: Math.max(1, state.startingCapitalBaseUsdt),
      config: {
        ...state.config,
        capitalReservePct: Math.min(0.5, Math.max(0.05, state.config.capitalReservePct)),
        baseRiskPct: Math.min(0.02, Math.max(0.0025, state.config.baseRiskPct)),
        minNetRewardRisk: Math.max(1.5, state.config.minNetRewardRisk),
        dailyTargetMinUsdt: rawMin,
        dailyTargetMaxUsdt: rawMax,
        stopAtTargetBand: state.config.stopAtTargetBand === "MAX" ? "MAX" : "MIN",
        maxEntriesPerDay: Math.min(3, Math.max(1, Math.round(state.config.maxEntriesPerDay))),
      },
      closedTrades: state.closedTrades.slice(0, 250),
      entryTimestampsMs: state.entryTimestampsMs.slice(-100),
      rejectedOpportunities: state.rejectedOpportunities.slice(0, 150),
      missedOpportunities: state.missedOpportunities.slice(0, 150),
      lastUpdatedAtMs: Date.now(),
    };
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, trimmed);
    } else {
      memoryProfitOptimizationStates.set(key, trimmed);
    }
    return trimmed;
  }

  async getSelfLearningState(uid: string): Promise<import("./types").StoredSelfLearningState> {
    const key = `self_learning_state:${uid}`;
    const seedVersion: import("./types").SlStrategyVersion = {
      versionId: "v1.0.0",
      label: "Baseline Spot Pullback v1.0.0",
      description: "Conservative production baseline: 1H bullish + pullback, ≥1.5:1 net R:R, strict cost gates.",
      params: {
        rsiEntryMin: 36,
        rsiEntryMax: 66,
        maxSpreadPct: 0.2,
        maxAtrPct: 3.5,
        minVolumeSurgeRatio: 0.9,
        atrStopMult: 1.6,
        atrTargetMult: 3.2,
        minNetRewardRisk: 1.5,
        requireHtfBullish: true,
      },
      status: "PRODUCTION",
      createdBy: "SYSTEM_SEED",
      createdAtMs: 0,
      lastValidatedAtMs: null,
      oosVerdict: null,
      oosNetPnlUsdt: null,
      oosProfitFactor: null,
      oosTradeCount: null,
      promotedAtMs: 0,
    };
    const empty: import("./types").StoredSelfLearningState = {
      startingCapitalUsdt: 4.5,
      productionVersionId: "v1.0.0",
      versions: [seedVersion],
      tradeJournal: [],
      evaluations: [],
      promotionHistory: [],
      lastLearningReport: null,
      lastUpdatedAtMs: 0,
    };
    const stored = this.env.NEMOTRADE_KV
      ? await this.getJson<import("./types").StoredSelfLearningState>(key)
      : (memorySelfLearningStates.get(key) || null);
    if (!stored) return empty;
    const versions = Array.isArray(stored.versions) && stored.versions.length > 0 ? stored.versions : [seedVersion];
    return {
      ...empty,
      ...stored,
      startingCapitalUsdt: Math.max(1, Number(stored.startingCapitalUsdt ?? 4.5)),
      versions,
      productionVersionId: versions.some((v) => v.versionId === stored.productionVersionId)
        ? stored.productionVersionId
        : versions[0].versionId,
      tradeJournal: Array.isArray(stored.tradeJournal) ? stored.tradeJournal : [],
      evaluations: Array.isArray(stored.evaluations) ? stored.evaluations : [],
      promotionHistory: Array.isArray(stored.promotionHistory) ? stored.promotionHistory : [],
    };
  }

  async saveSelfLearningState(
    uid: string,
    state: import("./types").StoredSelfLearningState
  ): Promise<import("./types").StoredSelfLearningState> {
    const key = `self_learning_state:${uid}`;
    const trimmed: import("./types").StoredSelfLearningState = {
      ...state,
      startingCapitalUsdt: Math.max(1, state.startingCapitalUsdt),
      versions: state.versions.slice(0, 40),
      tradeJournal: state.tradeJournal.slice(0, 500),
      evaluations: state.evaluations.slice(0, 50),
      promotionHistory: state.promotionHistory.slice(0, 100),
      lastUpdatedAtMs: Date.now(),
    };
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, trimmed);
    } else {
      memorySelfLearningStates.set(key, trimmed);
    }
    return trimmed;
  }
}

const memoryMicroGrowthStates = new Map<string, import("./types").StoredMicroGrowthState>();
const memoryAutonomousSpotStates = new Map<string, import("./types").StoredAutonomousSpotState>();
const memoryMarketIntelligenceStates = new Map<string, import("./types").StoredMarketIntelligenceState>();
const memoryCapitalProtectionStates = new Map<string, import("./types").StoredCapitalProtectionState>();
const memoryProfitOptimizationStates = new Map<string, import("./types").StoredProfitOptimizationState>();
const memorySelfLearningStates = new Map<string, import("./types").StoredSelfLearningState>();
