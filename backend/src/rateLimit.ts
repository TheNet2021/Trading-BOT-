interface Bucket {
  count: number;
  resetAtMs: number;
}

export class IsolateRateLimiter {
  private readonly buckets = new Map<string, Bucket>();

  check(key: string, maxRequests: number, windowMs: number): { allowed: boolean; retryAfterSec: number } {
    const now = Date.now();
    if (this.buckets.size > 2000) {
      for (const [k, b] of this.buckets.entries()) {
        if (b.resetAtMs <= now) this.buckets.delete(k);
      }
    }
    const existing = this.buckets.get(key);
    if (!existing || existing.resetAtMs <= now) {
      this.buckets.set(key, { count: 1, resetAtMs: now + windowMs });
      return { allowed: true, retryAfterSec: 0 };
    }
    if (existing.count >= maxRequests) {
      return {
        allowed: false,
        retryAfterSec: Math.max(1, Math.ceil((existing.resetAtMs - now) / 1000)),
      };
    }
    existing.count += 1;
    return { allowed: true, retryAfterSec: 0 };
  }
}

export function linkAbortSignals(
  timeoutMs: number,
  externalSignal?: AbortSignal
): { signal: AbortSignal; cleanup: () => void; didTimeout: () => boolean } {
  const controller = new AbortController();
  let timedOut = false;

  const onExternalAbort = () => {
    controller.abort(externalSignal?.reason ?? new Error("Operation aborted by deadline."));
  };

  if (externalSignal) {
    if (externalSignal.aborted) {
      onExternalAbort();
    } else {
      externalSignal.addEventListener("abort", onExternalAbort, { once: true });
    }
  }

  const timer =
    timeoutMs > 0
      ? setTimeout(() => {
          timedOut = true;
          controller.abort(new Error(`Request timed out after ${timeoutMs}ms`));
        }, timeoutMs)
      : null;

  return {
    signal: controller.signal,
    didTimeout: () => timedOut,
    cleanup: () => {
      if (timer !== null) clearTimeout(timer);
      if (externalSignal) {
        externalSignal.removeEventListener("abort", onExternalAbort);
      }
    },
  };
}

export async function fetchWithTimeout(
  url: string,
  init: RequestInit = {},
  timeoutMs = 15_000,
  externalSignal?: AbortSignal
): Promise<Response> {
  const linked = linkAbortSignals(timeoutMs, externalSignal);
  try {
    return await fetch(url, { ...init, signal: linked.signal });
  } catch (err) {
    if (linked.didTimeout()) {
      const timeoutErr = new Error(`Upstream request timed out after ${timeoutMs}ms`);
      timeoutErr.name = "TimeoutError";
      throw timeoutErr;
    }
    throw err;
  } finally {
    linked.cleanup();
  }
}

export async function mapWithConcurrency<T, R>(
  items: readonly T[],
  concurrency: number,
  fn: (item: T, index: number) => Promise<R>,
  signal?: AbortSignal
): Promise<Array<{ status: "fulfilled"; value: R } | { status: "rejected"; reason: unknown }>> {
  const limit = Math.max(1, Math.min(concurrency, items.length || 1));
  const results: Array<{ status: "fulfilled"; value: R } | { status: "rejected"; reason: unknown }> = new Array(
    items.length
  );
  let cursor = 0;

  async function worker(): Promise<void> {
    while (cursor < items.length) {
      if (signal?.aborted) {
        const idx = cursor++;
        results[idx] = { status: "rejected", reason: new Error("Deadline exceeded") };
        continue;
      }
      const idx = cursor++;
      try {
        const val = await fn(items[idx], idx);
        results[idx] = { status: "fulfilled", value: val };
      } catch (err) {
        results[idx] = { status: "rejected", reason: err };
      }
    }
  }

  await Promise.all(Array.from({ length: limit }, () => worker()));
  return results;
}

