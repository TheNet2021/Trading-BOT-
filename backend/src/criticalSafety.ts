import { WorkerEnv } from "./types";

/**
 * Central, dependency-free safety primitives for the critical fixes:
 *  - owner allowlist for global Worker-Secret Binance credentials (C1)
 *  - deterministic client order ids + ambiguous-retry policy (C2)
 *  - global exposure gate + in-flight reservations (C4/C5)
 *  - daily PnL computation from closed trades (C7)
 *
 * Everything here is fail-closed: missing/invalid configuration never
 * widens access or limits.
 */

export const WORKER_OWNER_UID = "worker_owner";

/** Uids explicitly allowed to use global credentials / the worker at all. */
export function parseAllowedUids(env: WorkerEnv): string[] {
  const raw = [env.OWNER_UID || "", env.ALLOWED_UIDS || ""].join(",");
  return Array.from(
    new Set(
      raw
        .split(",")
        .map((s) => s.trim())
        .filter((s) => s.length > 0)
    )
  );
}

/**
 * Global BINANCE_API_KEY/SECRET Worker Secrets belong to the owner only.
 * The worker-token identity ("worker_owner") is the owner by construction.
 * A Firebase uid may use them only when explicitly allowlisted via
 * OWNER_UID / ALLOWED_UIDS. With no allowlist configured, no Firebase uid
 * can reach the global credentials (fail-closed).
 */
export function canUseGlobalWorkerCredentials(uid: string, env: WorkerEnv): boolean {
  if (!uid) return false;
  if (uid === WORKER_OWNER_UID) return true;
  return parseAllowedUids(env).includes(uid);
}

/**
 * When an allowlist is configured, only allowlisted Firebase uids (and the
 * worker-token owner) may use the worker at all, so a stranger who signs up
 * through open Firebase registration cannot consume AI quota or join cron.
 * Without an allowlist, per-user encrypted credentials keep working, but
 * global credentials stay owner-only (see above).
 */
export function isUidAllowedWhenAllowlistConfigured(uid: string, env: WorkerEnv): boolean {
  if (uid === WORKER_OWNER_UID) return true;
  const allowed = parseAllowedUids(env);
  if (allowed.length === 0) return true;
  return allowed.includes(uid);
}

const CLIENT_ORDER_ID_RE = /^[A-Za-z0-9_-]{1,36}$/;

export function isValidClientOrderId(value: unknown): value is string {
  return typeof value === "string" && CLIENT_ORDER_ID_RE.test(value);
}

function fnv1a(input: string, seed: number): number {
  let hash = seed >>> 0;
  for (let i = 0; i < input.length; i++) {
    hash ^= input.charCodeAt(i);
    hash = Math.imul(hash, 0x01000193) >>> 0;
  }
  return hash >>> 0;
}

/**
 * Resolve the client order id for one order intent, exactly once.
 * A caller-supplied valid id is kept verbatim (so Android/Worker retries of
 * the same intent reuse it); a seed yields a deterministic id; otherwise a
 * fresh unique id is generated. The resolved id must be reused across every
 * host/retry of that intent so Binance can reject true duplicates.
 */
export function resolveClientOrderId(
  provided?: string | null,
  seed?: string | null,
  prefix = "NM"
): string {
  if (isValidClientOrderId(provided)) return provided;
  const cleanPrefix = (prefix || "NM").replace(/[^A-Za-z0-9_-]/g, "").slice(0, 8) || "NM";
  if (seed) {
    const h1 = fnv1a(seed, 0x811c9dc5).toString(36);
    const h2 = fnv1a(seed.split("").reverse().join(""), 0x9e3779b1).toString(36);
    return `${cleanPrefix}_${h1}${h2}`.slice(0, 36);
  }
  const rand = Math.floor(Math.random() * 0xffffffff).toString(36);
  return `${cleanPrefix}_${Date.now().toString(36)}${rand}`.slice(0, 36);
}

export function deriveChildClientOrderId(parentId: string, suffix: string): string {
  const cleanSuffix = suffix.replace(/[^A-Za-z0-9_-]/g, "").slice(0, 6) || "C";
  // Hyphen separator matches Android OrderSafetyPolicy (e.g. "-PP", "-SL").
  return `${parentId.slice(0, 36 - cleanSuffix.length - 1)}-${cleanSuffix}`;
}

/**
 * Resting PERCENT_PRICE exit detection. New ids end "-PP"; legacy backend
 * ids ended "_PP" — accept both so old resting exits are still found.
 */
export function isPercentPriceCloseClientOrderId(clientOrderId: string | null | undefined): boolean {
  const id = clientOrderId || "";
  return id.endsWith("-PP") || id.endsWith("_PP");
}

/**
 * Whether re-sending this request after an ambiguous failure (timeout,
 * connection drop, HTTP 5xx where Binance may already have executed) can
 * create a duplicate order. Safe only for reads, idempotent account
 * settings, and order submissions carrying a client order id that Binance
 * deduplicates. Everything else must NOT be blindly re-sent.
 */
export function isSafeToRetryAmbiguousRequest(
  method: string,
  pathAndQuery: string,
  body?: unknown
): boolean {
  const m = (method || "GET").toUpperCase();
  if (m === "GET" || m === "DELETE" || m === "HEAD") return true;
  const path = pathAndQuery.split("?")[0];
  if (
    path.endsWith("/fapi/v1/leverage") ||
    path.endsWith("/fapi/v1/marginType") ||
    path.endsWith("/fapi/v1/positionSide/dual")
  ) {
    return true;
  }
  const haystacks = [pathAndQuery, typeof body === "string" ? body : ""];
  return haystacks.some(
    (h) =>
      h.includes("newClientOrderId=") ||
      h.includes("clientAlgoId=") ||
      h.includes("listClientOrderId=")
  );
}

export interface GlobalExposureLimits {
  maxSingleOrderNotionalUsdt: number;
  maxTotalNotionalUsdt: number;
  maxOpenPositions: number;
}

/**
 * Conservative defaults (mirroring the Android direct-entry guard). These
 * are runaway-protection ceilings, not a sizing model; the owner can raise
 * them explicitly via env. An explicitly set but invalid value yields NaN
 * so the gate rejects (fail-closed) instead of silently widening.
 */
export const DEFAULT_GLOBAL_EXPOSURE_LIMITS: GlobalExposureLimits = {
  maxSingleOrderNotionalUsdt: 10_000,
  maxTotalNotionalUsdt: 25_000,
  maxOpenPositions: 10,
};

function parseLimit(raw: string | undefined, fallback: number): number {
  if (raw === undefined || raw.trim() === "") return fallback;
  const value = Number(raw);
  return Number.isFinite(value) && value > 0 ? value : Number.NaN;
}

export function globalExposureLimitsFromEnv(env: WorkerEnv): GlobalExposureLimits {
  return {
    maxSingleOrderNotionalUsdt: parseLimit(
      env.GLOBAL_MAX_SINGLE_ORDER_NOTIONAL_USDT,
      DEFAULT_GLOBAL_EXPOSURE_LIMITS.maxSingleOrderNotionalUsdt
    ),
    maxTotalNotionalUsdt: parseLimit(
      env.GLOBAL_MAX_TOTAL_NOTIONAL_USDT,
      DEFAULT_GLOBAL_EXPOSURE_LIMITS.maxTotalNotionalUsdt
    ),
    maxOpenPositions: parseLimit(
      env.GLOBAL_MAX_OPEN_POSITIONS,
      DEFAULT_GLOBAL_EXPOSURE_LIMITS.maxOpenPositions
    ),
  };
}

export interface GlobalExposureInput {
  proposedNotionalUsdt: number;
  currentNotionalUsdt: number;
  reservedNotionalUsdt?: number;
  openPositionsCount: number;
  isNewPosition: boolean;
  dailyPnlUsdt?: number;
  maxDailyLossUsdt?: number;
  limits: GlobalExposureLimits;
}

export function evaluateGlobalExposure(input: GlobalExposureInput): {
  approved: boolean;
  reason: string;
} {
  const { limits } = input;
  const numeric = [
    input.proposedNotionalUsdt,
    input.currentNotionalUsdt,
    input.reservedNotionalUsdt ?? 0,
    input.openPositionsCount,
    limits.maxSingleOrderNotionalUsdt,
    limits.maxTotalNotionalUsdt,
    limits.maxOpenPositions,
  ];
  if (numeric.some((v) => !Number.isFinite(v))) {
    return { approved: false, reason: "Global exposure gate: non-finite input or limit (fail-closed)." };
  }
  if (input.proposedNotionalUsdt <= 0) {
    return { approved: false, reason: "Global exposure gate: proposed notional must be positive." };
  }
  if (input.proposedNotionalUsdt > limits.maxSingleOrderNotionalUsdt) {
    return {
      approved: false,
      reason: `Global exposure gate: single order $${input.proposedNotionalUsdt.toFixed(2)} exceeds cap $${limits.maxSingleOrderNotionalUsdt.toFixed(2)} (GLOBAL_MAX_SINGLE_ORDER_NOTIONAL_USDT).`,
    };
  }
  const totalAfter =
    Math.max(0, input.currentNotionalUsdt) +
    Math.max(0, input.reservedNotionalUsdt ?? 0) +
    input.proposedNotionalUsdt;
  if (totalAfter > limits.maxTotalNotionalUsdt) {
    return {
      approved: false,
      reason: `Global exposure gate: total notional $${totalAfter.toFixed(2)} would exceed cap $${limits.maxTotalNotionalUsdt.toFixed(2)} (GLOBAL_MAX_TOTAL_NOTIONAL_USDT).`,
    };
  }
  if (input.isNewPosition && input.openPositionsCount >= limits.maxOpenPositions) {
    return {
      approved: false,
      reason: `Global exposure gate: ${input.openPositionsCount} open positions at cap ${limits.maxOpenPositions} (GLOBAL_MAX_OPEN_POSITIONS).`,
    };
  }
  if (
    input.maxDailyLossUsdt !== undefined &&
    Number.isFinite(input.maxDailyLossUsdt) &&
    input.maxDailyLossUsdt > 0 &&
    input.dailyPnlUsdt !== undefined &&
    Number.isFinite(input.dailyPnlUsdt) &&
    input.dailyPnlUsdt <= -input.maxDailyLossUsdt
  ) {
    return {
      approved: false,
      reason: `Global exposure gate: daily loss limit reached (${input.dailyPnlUsdt.toFixed(2)} USDT).`,
    };
  }
  return { approved: true, reason: "Global exposure gate approved." };
}

/** Sum net PnL of trades closed on the same UTC day as `nowMs`. */
export function computeDailyPnlUsdt(
  records: Array<{ netPnlUsdt: number; closedAtMs: number }>,
  nowMs = Date.now()
): number {
  const dayStart = new Date(nowMs);
  dayStart.setUTCHours(0, 0, 0, 0);
  const startMs = dayStart.getTime();
  const endMs = startMs + 24 * 60 * 60 * 1000;
  let total = 0;
  for (const r of records || []) {
    if (r.closedAtMs >= startMs && r.closedAtMs < endMs && Number.isFinite(r.netPnlUsdt)) {
      total += r.netPnlUsdt;
    }
  }
  return Number(total.toFixed(4));
}

/**
 * In-isolate registry of in-flight order notionals, keyed by client order
 * id. Reserving before submission and releasing on definitive failure makes
 * parallel engines in the same isolate see each other's exposure. Cross-
 * isolate coordination additionally uses KV reservations in the vault and,
 * for Futures, live account positions as the source of truth.
 */
export class InFlightExposureRegistry {
  private readonly entries = new Map<string, { notionalUsdt: number; expiresAtMs: number }>();

  reserve(id: string, notionalUsdt: number, ttlMs = 10 * 60 * 1000, nowMs = Date.now()): void {
    if (!id || !Number.isFinite(notionalUsdt) || notionalUsdt <= 0) return;
    this.prune(nowMs);
    this.entries.set(id, { notionalUsdt, expiresAtMs: nowMs + ttlMs });
  }

  release(id: string): void {
    this.entries.delete(id);
  }

  totalReservedUsdt(excludeId?: string, nowMs = Date.now()): number {
    this.prune(nowMs);
    let total = 0;
    for (const [id, entry] of this.entries) {
      if (id !== excludeId) total += entry.notionalUsdt;
    }
    return total;
  }

  private prune(nowMs: number): void {
    for (const [id, entry] of this.entries) {
      if (entry.expiresAtMs <= nowMs) this.entries.delete(id);
    }
  }
}

export const globalInFlightExposure = new InFlightExposureRegistry();

const keyedLockChains = new Map<string, Promise<unknown>>();

/** Serialize async work per key within this isolate (cron vs HTTP races). */
export async function withKeyedLock<T>(key: string, fn: () => Promise<T>): Promise<T> {
  const previous = keyedLockChains.get(key) || Promise.resolve();
  let release!: () => void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  const chain = previous.then(() => gate);
  keyedLockChains.set(key, chain);
  await previous.catch(() => undefined);
  try {
    return await fn();
  } finally {
    release();
    if (keyedLockChains.get(key) === chain) keyedLockChains.delete(key);
  }
}

/** Binance USD-M -4131 (COIN-M -4113): best counterparty price outside band. */
export function isPercentPriceMarketReject(err: unknown): boolean {
  const text = err instanceof Error ? err.message : String(err ?? "");
  const code = (err as { binanceCode?: unknown } | null)?.binanceCode;
  return code === -4131 || code === -4113 || text.includes("-4131") || text.includes("-4113") ||
    /PERCENT_PRICE/i.test(text) || /CLOSE_PENDING_PERCENT_PRICE/i.test(text);
}

/**
 * Most aggressive legal LIMIT close price inside PERCENT_PRICE, one tick
 * inward from the band edge. Null = fail-closed on missing/invalid filters.
 */
export function percentPriceLimitClosePrice(
  side: "BUY" | "SELL",
  markPrice: number,
  multiplierUp: number,
  multiplierDown: number,
  tickSize: number
): number | null {
  if (!Number.isFinite(markPrice) || markPrice <= 0 || !Number.isFinite(tickSize) || tickSize <= 0) return null;
  if (side === "SELL") {
    if (!Number.isFinite(multiplierDown) || multiplierDown <= 0 || multiplierDown > 1) return null;
    return (Math.ceil((markPrice * multiplierDown) / tickSize - 1e-9) + 1) * tickSize;
  }
  if (!Number.isFinite(multiplierUp) || multiplierUp < 1) return null;
  const px = (Math.floor((markPrice * multiplierUp) / tickSize + 1e-9) - 1) * tickSize;
  return px > 0 ? px : null;
}

export const MAX_AUTO_CLOSE_ATTEMPTS = 3;
export function autoCloseRetryDelayMs(failedAttempts: number): number | null {
  if (failedAttempts === 1) return 15_000;
  if (failedAttempts === 2) return 45_000;
  return null;
}
