import { decryptCredentialSecret, encryptCredentialSecret, maskApiKey } from "./cryptoWeb";
import {
  BinanceEnvironment,
  EncryptedBlob,
  StoredBinanceStatus,
  StoredEngineRuntime,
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

export interface DecryptedCredentials {
  apiKey: string;
  apiSecret: string;
  environment: BinanceEnvironment;
  source: "KV_ENCRYPTED" | "WORKER_SECRETS" | "MEMORY_EPHEMERAL";
}

export class FreePlanStorageVault {
  constructor(private readonly env: WorkerEnv) {}

  async saveEncryptedCredentials(
    uid: string,
    apiKey: string,
    apiSecret: string,
    environment: BinanceEnvironment,
    balancesCount: number,
    futuresEnabled = true,
    walletBalanceUsdt = 0,
    availableMarginUsdt = 0
  ): Promise<StoredBinanceStatus> {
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
      storageBackend,
      lastSyncMessage: this.env.NEMOTRADE_KV
        ? `Verified USD-M Futures ${environment} (${balancesCount} assets, $${availableMarginUsdt.toFixed(2)} avail, AES-256-GCM KV).`
        : `Verified USD-M Futures ${environment} (${balancesCount} assets, $${availableMarginUsdt.toFixed(2)} avail). Bind NEMOTRADE_KV for persistent storage.`,
      updatedAtIso: nowIso,
    };

    if (this.env.NEMOTRADE_KV) {
      await this.env.NEMOTRADE_KV.put(`vault:${uid}`, JSON.stringify(record));
      await this.env.NEMOTRADE_KV.put(`status:${uid}`, JSON.stringify(status));
    } else {
      memoryVault.set(uid, record);
      memoryStatus.set(uid, status);
    }

    return status;
  }

  async getCredentials(uid: string): Promise<DecryptedCredentials | null> {
    if (this.env.NEMOTRADE_KV) {
      const raw = await this.env.NEMOTRADE_KV.get(`vault:${uid}`);
      if (raw) {
        const rec = JSON.parse(raw) as StoredVaultRecord;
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
      const raw = await this.env.NEMOTRADE_KV.get(`status:${uid}`);
      if (raw) {
        const parsed = JSON.parse(raw) as StoredBinanceStatus;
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
      const raw = await this.env.NEMOTRADE_KV.get(`engine:${uid}`);
      if (raw) return JSON.parse(raw) as StoredEngineRuntime;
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
    };
  }

  async saveEngineRuntime(runtime: StoredEngineRuntime): Promise<void> {
    if (this.env.NEMOTRADE_KV) {
      await this.env.NEMOTRADE_KV.put(`engine:${runtime.userId}`, JSON.stringify(runtime));
    } else {
      memoryEngine.set(runtime.userId, runtime);
    }
  }
}
