import assert from "node:assert/strict";
import test from "node:test";
import { BinanceFuturesClient } from "../binanceClient";
import {
  canUseGlobalWorkerCredentials,
  computeDailyPnlUsdt,
  deriveChildClientOrderId,
  evaluateGlobalExposure,
  DEFAULT_GLOBAL_EXPOSURE_LIMITS,
  isSafeToRetryAmbiguousRequest,
  isUidAllowedWhenAllowlistConfigured,
  resolveClientOrderId,
} from "../criticalSafety";
import { FreePlanStorageVault } from "../storageVault";
import { KVNamespaceLike, WorkerEnv } from "../types";

function memoryKv(): KVNamespaceLike {
  const store = new Map<string, string>();
  return {
    async get(key: string) {
      return store.get(key) ?? null;
    },
    async put(key: string, value: string) {
      store.set(key, value);
    },
    async delete(key: string) {
      store.delete(key);
    },
  };
}

function envWithGlobalSecrets(overrides: Partial<WorkerEnv> = {}): WorkerEnv {
  return {
    BINANCE_API_KEY: "owner-key",
    BINANCE_API_SECRET: "owner-secret",
    BINANCE_ENV: "TESTNET",
    CREDENTIAL_ENCRYPTION_KEY: "0123456789abcdef0123456789abcdef",
    NEMOTRADE_KV: memoryKv(),
    ...overrides,
  };
}

test("C1: global Worker-Secret credentials are owner-only, fail-closed", async () => {
  const noAllowlist = new FreePlanStorageVault(envWithGlobalSecrets());
  assert.equal(await noAllowlist.getCredentials("stranger-uid"), null);
  assert.equal((await noAllowlist.getStatus("stranger-uid")).connected, false);
  const owner = await noAllowlist.getCredentials("worker_owner");
  assert.equal(owner?.source, "WORKER_SECRETS");

  const withOwner = new FreePlanStorageVault(envWithGlobalSecrets({ OWNER_UID: "owner-uid" }));
  assert.equal((await withOwner.getCredentials("owner-uid"))?.source, "WORKER_SECRETS");
  assert.equal(await withOwner.getCredentials("stranger-uid"), null);

  assert.equal(canUseGlobalWorkerCredentials("x", envWithGlobalSecrets({ ALLOWED_UIDS: "a, x" })), true);
  assert.equal(isUidAllowedWhenAllowlistConfigured("stranger", envWithGlobalSecrets({ OWNER_UID: "o" })), false);
  assert.equal(isUidAllowedWhenAllowlistConfigured("stranger", envWithGlobalSecrets()), true);
});

test("C2: client order ids are deterministic per intent and child-derived", () => {
  assert.equal(resolveClientOrderId("given_id-1", "seed"), "given_id-1");
  const a = resolveClientOrderId(undefined, "cron:uid:BTCUSDT:LONG:123", "NMCR");
  const b = resolveClientOrderId(undefined, "cron:uid:BTCUSDT:LONG:123", "NMCR");
  assert.equal(a, b);
  assert.notEqual(a, resolveClientOrderId(undefined, "cron:uid:BTCUSDT:LONG:124", "NMCR"));
  assert.match(deriveChildClientOrderId(a, "SL"), /_SL$/);
  assert.ok(deriveChildClientOrderId(a, "EMG").length <= 36);
});

test("C2: ambiguous retry only for reads, settings, or client-id orders", () => {
  assert.equal(isSafeToRetryAmbiguousRequest("GET", "/fapi/v1/order?symbol=BTCUSDT"), true);
  assert.equal(isSafeToRetryAmbiguousRequest("DELETE", "/fapi/v1/order"), true);
  assert.equal(isSafeToRetryAmbiguousRequest("POST", "/fapi/v1/leverage", "symbol=BTCUSDT&leverage=2"), true);
  assert.equal(isSafeToRetryAmbiguousRequest("POST", "/fapi/v1/order", "symbol=BTCUSDT&side=BUY"), false);
  assert.equal(
    isSafeToRetryAmbiguousRequest("POST", "/fapi/v1/order", "symbol=BTCUSDT&newClientOrderId=NM_1"),
    true
  );
  assert.equal(
    isSafeToRetryAmbiguousRequest("POST", "/api/v3/orderList/oco", "listClientOrderId=NMOCO_1"),
    true
  );
});

test("C4: global exposure gate caps single/total/positions and fails closed on NaN", () => {
  const limits = DEFAULT_GLOBAL_EXPOSURE_LIMITS;
  assert.equal(
    evaluateGlobalExposure({ proposedNotionalUsdt: 100, currentNotionalUsdt: 0, openPositionsCount: 0, isNewPosition: true, limits }).approved,
    true
  );
  assert.equal(
    evaluateGlobalExposure({ proposedNotionalUsdt: 10_001, currentNotionalUsdt: 0, openPositionsCount: 0, isNewPosition: true, limits }).approved,
    false
  );
  assert.equal(
    evaluateGlobalExposure({ proposedNotionalUsdt: 100, currentNotionalUsdt: 24_950, openPositionsCount: 3, isNewPosition: true, limits }).approved,
    false
  );
  assert.equal(
    evaluateGlobalExposure({ proposedNotionalUsdt: 100, currentNotionalUsdt: 0, reservedNotionalUsdt: 24_950, openPositionsCount: 0, isNewPosition: true, limits }).approved,
    false
  );
  assert.equal(
    evaluateGlobalExposure({ proposedNotionalUsdt: Number.NaN, currentNotionalUsdt: 0, openPositionsCount: 0, isNewPosition: true, limits }).approved,
    false
  );
  assert.equal(
    evaluateGlobalExposure({ proposedNotionalUsdt: 100, currentNotionalUsdt: 0, openPositionsCount: 10, isNewPosition: true, limits }).approved,
    false
  );
});

test("C5/C7: daily PnL from closed trades and KV exposure reservations", async () => {
  const now = Date.UTC(2026, 11, 24, 12, 0, 0);
  const pnl = computeDailyPnlUsdt(
    [
      { netPnlUsdt: -30, closedAtMs: now - 1000 },
      { netPnlUsdt: 10, closedAtMs: now - 2000 },
      { netPnlUsdt: -999, closedAtMs: now - 24 * 3600 * 1000 },
    ],
    now
  );
  assert.equal(pnl, -20);

  const vault = new FreePlanStorageVault(envWithGlobalSecrets());
  const first = await vault.acquireExposureReservation("worker_owner", "res-1", 20_000);
  assert.equal(first.approved, true);
  const again = await vault.acquireExposureReservation("worker_owner", "res-1", 20_000);
  assert.equal(again.approved, true); // idempotent per intent
  const overflow = await vault.acquireExposureReservation("worker_owner", "res-2", 6_000);
  assert.equal(overflow.approved, false);
  await vault.releaseExposureReservation("worker_owner", "res-1");
  const afterRelease = await vault.acquireExposureReservation("worker_owner", "res-2", 6_000);
  assert.equal(afterRelease.approved, true);
});

function futuresMockFetch(handlers: {
  onOrderPost: (body: string) => Response;
  openOrders?: unknown[];
}): typeof fetch {
  return (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    if (url.includes("/fapi/v1/positionSide/dual"))
      return new Response(JSON.stringify({ dualSidePosition: false }), { status: 200 });
    if (url.includes("/fapi/v1/marginType")) return new Response(JSON.stringify({ code: 200 }), { status: 200 });
    if (url.includes("/fapi/v1/leverage"))
      return new Response(JSON.stringify({ symbol: "XRPUSDT", leverage: 1 }), { status: 200 });
    if (url.includes("/fapi/v1/exchangeInfo")) {
      return new Response(
        JSON.stringify({
          symbols: [
            {
              symbol: "XRPUSDT",
              status: "TRADING",
              contractType: "PERPETUAL",
              filters: [
                { filterType: "LOT_SIZE", stepSize: "0.1", minQty: "0.1", maxQty: "100000" },
                { filterType: "PRICE_FILTER", tickSize: "0.0001", minPrice: "0.0001" },
                { filterType: "MIN_NOTIONAL", notional: "5" },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v1/premiumIndex"))
      return new Response(JSON.stringify({ symbol: "XRPUSDT", markPrice: "2.0000" }), { status: 200 });
    if (url.includes("/fapi/v2/account")) {
      return new Response(
        JSON.stringify({ canTrade: true, totalWalletBalance: "1000", availableBalance: "1000", assets: [], positions: [] }),
        { status: 200 }
      );
    }
    if (url.includes("/fapi/v2/positionRisk")) return new Response(JSON.stringify([]), { status: 200 });
    if (url.includes("/fapi/v1/openOrders"))
      return new Response(JSON.stringify(handlers.openOrders || []), { status: 200 });
    if (url.includes("/fapi/v1/order") && init?.method === "POST") {
      return handlers.onOrderPost(String(init.body || ""));
    }
    if (url.includes("/fapi/v1/order")) {
      return new Response(
        JSON.stringify({ orderId: 9101, status: "FILLED", executedQty: "3.0", avgPrice: "2.0", cumQuote: "6.0" }),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;
}

test("C3: SL bracket failure after entry emergency-closes reduce-only", async () => {
  const originalFetch = globalThis.fetch;
  const client = new BinanceFuturesClient();
  const posts: string[] = [];
  globalThis.fetch = futuresMockFetch({
    onOrderPost: (body) => {
      posts.push(body);
      if (body.includes("STOP_MARKET")) {
        return new Response(JSON.stringify({ code: -4000, msg: "bracket rejected" }), { status: 400 });
      }
      if (body.includes("reduceOnly=true")) {
        return new Response(
          JSON.stringify({ orderId: 9200, status: "FILLED", executedQty: "3.0", avgPrice: "2.0", cumQuote: "6.0" }),
          { status: 200 }
        );
      }
      return new Response(
        JSON.stringify({ orderId: 9101, status: "FILLED", executedQty: "3.0", avgPrice: "2.0", cumQuote: "6.0" }),
        { status: 200 }
      );
    },
  });
  try {
    await assert.rejects(
      () =>
        client.placeFuturesOrder("k", "s", "TESTNET", {
          symbol: "XRPUSDT",
          side: "BUY",
          type: "MARKET",
          quantity: 3,
          stopLoss: 1.9,
          leverage: 1,
          noLeverageMode: true,
          requireStopLoss: true,
        }),
      /emergency-closed reduce-only/
    );
    assert.ok(posts.some((b) => b.includes("reduceOnly=true")), "emergency close must be sent");
    assert.ok(
      posts.every((b) => b.includes("newClientOrderId=")),
      "every order POST carries a client order id"
    );
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("C3: autonomous entry without stop-loss is refused before submission", async () => {
  const client = new BinanceFuturesClient();
  await assert.rejects(
    () =>
      client.placeFuturesOrder("k", "s", "TESTNET", {
        symbol: "XRPUSDT",
        side: "BUY",
        type: "MARKET",
        quantity: 3,
        leverage: 1,
        requireStopLoss: true,
      }),
    /valid stop-loss is required/
  );
});

test("C2: ambiguous Spot POST is re-sent only with the same client order id", async () => {
  const originalFetch = globalThis.fetch;
  const client = new BinanceFuturesClient();
  const bodies: string[] = [];
  let postCount = 0;
  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    if (url.includes("/fapi/v1/time")) return new Response(JSON.stringify({ serverTime: Date.now() }), { status: 200 });
    if (url.includes("/api/v3/order") && init?.method === "POST") {
      postCount++;
      bodies.push(String(init.body || ""));
      if (postCount === 1) return new Response(JSON.stringify({ code: -1000, msg: "internal" }), { status: 502 });
      return new Response(
        JSON.stringify({ orderId: 77, clientOrderId: "NM_TEST_ID", status: "FILLED", executedQty: "1", cummulativeQuoteQty: "10" }),
        { status: 200 }
      );
    }
    return new Response("Not Found", { status: 404 });
  }) as typeof fetch;
  try {
    const placed = await client.placeSpotOrder("k", "s", "TESTNET", {
      symbol: "XRPUSDT",
      side: "BUY",
      type: "MARKET",
      quoteOrderQty: 10,
      newClientOrderId: "NM_TEST_ID",
    });
    assert.equal(placed.orderId, "77");
    assert.equal(postCount, 2);
    assert.ok(bodies.every((b) => b.includes("newClientOrderId=NM_TEST_ID")));
  } finally {
    globalThis.fetch = originalFetch;
  }
});
