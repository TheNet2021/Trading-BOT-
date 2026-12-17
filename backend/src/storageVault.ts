import { AI_PROVIDER_CATALOG, AI_PROVIDER_PRIORITY, MultiProviderAiGateway } from "./aiGateway";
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
  StoredTrackedPosition,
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
const memoryRegisteredUids = new Set<string>(["worker_owner"]);

export interface DecryptedCredentials {
  apiKey: string;
  apiSecret: string;
  environment: BinanceEnvironment;
  source: "KV_ENCRYPTED" | "WORKER_SECRETS" | "MEMORY_EPHEMERAL";
}

export type VaultEnvPartition = BinanceEnvironment | "PAPER";

export function normalizeVaultEnv(raw?: string | null): VaultEnvPartition | undefined {
  const upper = (raw || "").trim().toUpperCase();
  if (upper === "LIVE" || upper === "MAINNET") return "MAINNET";
  if (upper === "TESTNET") return "TESTNET";
  if (upper === "PAPER") return "PAPER";
  return undefined;
}

const memoryTrackedPositionsEnv = new Map<string, StoredTrackedPosition[]>();
const memoryNotificationsEnv = new Map<string, StoredNotificationEvent[]>();
const memoryNotifSeenIds = new Map<string, string[]>();
const memoryClosedTradesEnv = new Map<string, StoredClosedTradeRecord[]>();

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
    if (secretKey && secretVal) {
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
    if (secretKey && secretVal) {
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
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(`engine:${runtime.userId}`, runtime);
    } else {
      memoryEngine.set(runtime.userId, runtime);
    }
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

  private async readTrackedRaw(key: string): Promise<StoredTrackedPosition[]> {
    if (this.env.NEMOTRADE_KV) {
      return (await this.getJson<StoredTrackedPosition[]>(key)) || [];
    }
    return memoryTrackedPositionsEnv.get(key) || memoryTrackedPositions.get(key) || [];
  }

  private async writeTrackedRaw(key: string, positions: StoredTrackedPosition[]): Promise<void> {
    const sliced = positions.slice(0, 50);
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, sliced);
    } else {
      memoryTrackedPositionsEnv.set(key, sliced);
      if (!key.includes(":TESTNET") && !key.includes(":MAINNET") && !key.includes(":PAPER")) {
        memoryTrackedPositions.set(key, sliced);
      }
    }
  }

  async getTrackedPositions(uid: string, envFilter?: string): Promise<StoredTrackedPosition[]> {
    const targetEnv = normalizeVaultEnv(envFilter);
    const legacy = await this.readTrackedRaw(`tracked_pos:${uid}`);

    if (targetEnv) {
      const part = await this.readTrackedRaw(`tracked_pos:${uid}:${targetEnv}`);
      const partNormalized = part.map((p) => ({
        ...p,
        environment: normalizeVaultEnv(p.environment || p.mode) || targetEnv,
        origin: p.origin || "AI",
      }));
      const legacyMatching = legacy
        .filter((p) => (normalizeVaultEnv(p.environment || p.mode) || "TESTNET") === targetEnv)
        .map((p) => ({
          ...p,
          environment: normalizeVaultEnv(p.environment || p.mode) || targetEnv,
          origin: p.origin || "AI",
        }));
      const byKey = new Map<string, StoredTrackedPosition>();
      for (const item of legacyMatching) byKey.set(item.key, item);
      for (const item of partNormalized) byKey.set(item.key, item);
      return Array.from(byKey.values());
    }

    const [testnet, mainnet, paper] = await Promise.all([
      this.readTrackedRaw(`tracked_pos:${uid}:TESTNET`),
      this.readTrackedRaw(`tracked_pos:${uid}:MAINNET`),
      this.readTrackedRaw(`tracked_pos:${uid}:PAPER`),
    ]);
    const combined = [...testnet, ...mainnet, ...paper, ...legacy];
    const dedup = new Map<string, StoredTrackedPosition>();
    for (const p of combined) {
      const pEnv = normalizeVaultEnv(p.environment || p.mode) || "TESTNET";
      dedup.set(`${pEnv}:${p.key}`, { ...p, environment: pEnv, origin: p.origin || "AI" });
    }
    return Array.from(dedup.values());
  }

  async saveTrackedPositions(
    uid: string,
    positions: StoredTrackedPosition[],
    envFilter?: string
  ): Promise<void> {
    const targetEnv = normalizeVaultEnv(envFilter);
    if (targetEnv) {
      const normalized = positions.map((p) => ({
        ...p,
        environment: targetEnv,
      }));
      await this.writeTrackedRaw(`tracked_pos:${uid}:${targetEnv}`, normalized);
      // Prune entries belonging to targetEnv from legacy bucket so cleared positions do not resurrect
      const legacy = await this.readTrackedRaw(`tracked_pos:${uid}`);
      const remainingLegacy = legacy.filter(
        (p) => (normalizeVaultEnv(p.environment || p.mode) || "TESTNET") !== targetEnv
      );
      if (remainingLegacy.length !== legacy.length) {
        await this.writeTrackedRaw(`tracked_pos:${uid}`, remainingLegacy);
      }
      return;
    }

    // Legacy caller without envFilter: partition by item env/mode cleanly
    const byEnv: Record<VaultEnvPartition, StoredTrackedPosition[]> = {
      TESTNET: [],
      MAINNET: [],
      PAPER: [],
    };
    for (const p of positions) {
      const pEnv = normalizeVaultEnv(p.environment || p.mode) || "TESTNET";
      byEnv[pEnv].push({ ...p, environment: pEnv });
    }
    if (positions.length === 0) {
      await this.writeTrackedRaw(`tracked_pos:${uid}`, []);
      await this.writeTrackedRaw(`tracked_pos:${uid}:TESTNET`, []);
      await this.writeTrackedRaw(`tracked_pos:${uid}:MAINNET`, []);
      await this.writeTrackedRaw(`tracked_pos:${uid}:PAPER`, []);
      return;
    }
    await this.writeTrackedRaw(`tracked_pos:${uid}`, positions.slice(0, 50));
    for (const envName of ["TESTNET", "MAINNET", "PAPER"] as VaultEnvPartition[]) {
      if (byEnv[envName].length > 0) {
        await this.writeTrackedRaw(`tracked_pos:${uid}:${envName}`, byEnv[envName]);
      }
    }
  }

  private async readNotificationsRaw(key: string): Promise<StoredNotificationEvent[]> {
    if (this.env.NEMOTRADE_KV) {
      return (await this.getJson<StoredNotificationEvent[]>(key)) || [];
    }
    return memoryNotificationsEnv.get(key) || memoryNotifications.get(key) || [];
  }

  private async writeNotificationsRaw(key: string, items: StoredNotificationEvent[]): Promise<void> {
    const sliced = items.slice(0, 80);
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, sliced);
    } else {
      memoryNotificationsEnv.set(key, sliced);
      if (!key.includes(":TESTNET") && !key.includes(":MAINNET") && !key.includes(":PAPER")) {
        memoryNotifications.set(key, sliced);
      }
    }
  }

  async getNotifications(uid: string, envFilter?: string): Promise<StoredNotificationEvent[]> {
    const targetEnv = normalizeVaultEnv(envFilter);
    const legacy = await this.readNotificationsRaw(`notifications:${uid}`);
    if (targetEnv) {
      const part = await this.readNotificationsRaw(`notifications:${uid}:${targetEnv}`);
      const merged = [...part, ...legacy.filter((e) => !e.environment || normalizeVaultEnv(e.environment) === targetEnv)];
      const seen = new Set<string>();
      const out: StoredNotificationEvent[] = [];
      for (const n of merged.sort((a, b) => b.createdAtMs - a.createdAtMs)) {
        const key = n.eventId || n.id;
        if (!seen.has(key)) {
          seen.add(key);
          out.push(n);
        }
      }
      return out.slice(0, 80);
    }
    const [t, m, p] = await Promise.all([
      this.readNotificationsRaw(`notifications:${uid}:TESTNET`),
      this.readNotificationsRaw(`notifications:${uid}:MAINNET`),
      this.readNotificationsRaw(`notifications:${uid}:PAPER`),
    ]);
    const all = [...t, ...m, ...p, ...legacy].sort((a, b) => b.createdAtMs - a.createdAtMs);
    const seen = new Set<string>();
    const out: StoredNotificationEvent[] = [];
    for (const n of all) {
      const key = n.eventId || n.id;
      if (!seen.has(key)) {
        seen.add(key);
        out.push(n);
      }
    }
    return out.slice(0, 80);
  }

  async pushNotification(uid: string, event: StoredNotificationEvent): Promise<boolean> {
    const targetEnv =
      normalizeVaultEnv(event.environment || event.tradeClose?.mode) || "TESTNET";
    const dedupKey = event.eventId || event.id;
    const seenStoreKey = `notif_seen:${uid}:${targetEnv}`;
    const seenIds = this.env.NEMOTRADE_KV
      ? (await this.getJson<string[]>(seenStoreKey)) || []
      : memoryNotifSeenIds.get(seenStoreKey) || [];
    if (seenIds.includes(dedupKey)) {
      return false;
    }

    const enriched: StoredNotificationEvent = {
      ...event,
      eventId: dedupKey,
      environment: event.environment || targetEnv,
    };
    const partKey = `notifications:${uid}:${targetEnv}`;
    const existing = await this.readNotificationsRaw(partKey);
    const next = [enriched, ...existing.filter((e) => (e.eventId || e.id) !== dedupKey)].slice(0, 80);
    await this.writeNotificationsRaw(partKey, next);

    // Keep legacy key synced for compatibility with single-bucket queries
    const legacy = await this.readNotificationsRaw(`notifications:${uid}`);
    await this.writeNotificationsRaw(
      `notifications:${uid}`,
      [enriched, ...legacy.filter((e) => (e.eventId || e.id) !== dedupKey)].slice(0, 80)
    );

    const nextSeen = [dedupKey, ...seenIds].slice(0, 250);
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(seenStoreKey, nextSeen);
    } else {
      memoryNotifSeenIds.set(seenStoreKey, nextSeen);
    }
    return true;
  }

  async acknowledgeNotifications(
    uid: string,
    ids: string[],
    envFilter?: string
  ): Promise<StoredNotificationEvent[]> {
    const idSet = new Set(ids);
    const targetEnv = normalizeVaultEnv(envFilter);
    const envsToClean: VaultEnvPartition[] = targetEnv ? [targetEnv] : ["TESTNET", "MAINNET", "PAPER"];
    for (const envName of envsToClean) {
      const partKey = `notifications:${uid}:${envName}`;
      const existing = await this.readNotificationsRaw(partKey);
      const remaining = ids.length === 0 ? [] : existing.filter((e) => !idSet.has(e.id) && !idSet.has(e.eventId || ""));
      await this.writeNotificationsRaw(partKey, remaining);
    }
    const legacy = await this.readNotificationsRaw(`notifications:${uid}`);
    const remainingLegacy =
      ids.length === 0
        ? targetEnv
          ? legacy.filter((e) => e.environment && normalizeVaultEnv(e.environment) !== targetEnv)
          : []
        : legacy.filter((e) => !idSet.has(e.id) && !idSet.has(e.eventId || ""));
    await this.writeNotificationsRaw(`notifications:${uid}`, remainingLegacy);
    return this.getNotifications(uid, targetEnv);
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

  private async readClosedTradesRaw(key: string): Promise<StoredClosedTradeRecord[]> {
    if (this.env.NEMOTRADE_KV) {
      return (await this.getJson<StoredClosedTradeRecord[]>(key)) || [];
    }
    return memoryClosedTradesEnv.get(key) || memoryClosedTrades.get(key) || [];
  }

  private async writeClosedTradesRaw(key: string, records: StoredClosedTradeRecord[]): Promise<void> {
    const sliced = records.slice(0, 200);
    if (this.env.NEMOTRADE_KV) {
      await this.putJson(key, sliced);
    } else {
      memoryClosedTradesEnv.set(key, sliced);
      if (!key.includes(":TESTNET") && !key.includes(":MAINNET") && !key.includes(":PAPER")) {
        memoryClosedTrades.set(key, sliced);
      }
    }
  }

  async getClosedTrades(uid: string, envFilter?: string): Promise<StoredClosedTradeRecord[]> {
    const targetEnv = normalizeVaultEnv(envFilter);
    const legacy = await this.readClosedTradesRaw(`perf_trades:${uid}`);
    if (targetEnv) {
      const part = await this.readClosedTradesRaw(`perf_trades:${uid}:${targetEnv}`);
      const legacyMatching = legacy.filter(
        (t) => (normalizeVaultEnv(t.environment || t.mode) || "TESTNET") === targetEnv
      );
      const byId = new Map<string, StoredClosedTradeRecord>();
      for (const t of [...legacyMatching, ...part]) {
        byId.set(t.id, { ...t, environment: normalizeVaultEnv(t.environment || t.mode) || targetEnv });
      }
      return Array.from(byId.values()).sort((a, b) => b.closedAtMs - a.closedAtMs).slice(0, 200);
    }
    const [t, m, p] = await Promise.all([
      this.readClosedTradesRaw(`perf_trades:${uid}:TESTNET`),
      this.readClosedTradesRaw(`perf_trades:${uid}:MAINNET`),
      this.readClosedTradesRaw(`perf_trades:${uid}:PAPER`),
    ]);
    const byId = new Map<string, StoredClosedTradeRecord>();
    for (const rec of [...legacy, ...t, ...m, ...p]) {
      byId.set(rec.id, rec);
    }
    return Array.from(byId.values()).sort((a, b) => b.closedAtMs - a.closedAtMs).slice(0, 200);
  }

  async saveClosedTrade(uid: string, record: StoredClosedTradeRecord): Promise<void> {
    const targetEnv = normalizeVaultEnv(record.environment || record.mode) || "TESTNET";
    const enriched: StoredClosedTradeRecord = {
      ...record,
      environment: targetEnv,
      origin: record.origin || "AI",
    };
    const partKey = `perf_trades:${uid}:${targetEnv}`;
    const existingPart = await this.readClosedTradesRaw(partKey);
    const dedupedPart = [enriched, ...existingPart.filter((t) => t.id !== enriched.id)]
      .sort((a, b) => b.closedAtMs - a.closedAtMs)
      .slice(0, 200);
    await this.writeClosedTradesRaw(partKey, dedupedPart);

    const existingLegacy = await this.readClosedTradesRaw(`perf_trades:${uid}`);
    const dedupedLegacy = [enriched, ...existingLegacy.filter((t) => t.id !== enriched.id)]
      .sort((a, b) => b.closedAtMs - a.closedAtMs)
      .slice(0, 200);
    await this.writeClosedTradesRaw(`perf_trades:${uid}`, dedupedLegacy);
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
}
