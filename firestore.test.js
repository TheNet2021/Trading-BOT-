const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_trader_01";
const BOB_UID = "bob_trader_02";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users are denied all access", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("positions").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("configs").doc("trading").set({
      userId: ALICE_UID,
      allocatedCapitalUsdt: 1000,
    })
  );
});

test("Server-only vault is never accessible from client SDKs", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("vault").doc("binance").set({
      encryptedKey: "abc",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("vault").doc("binance").get()
  );
});

test("Authenticated owner: valid Kotlin-mirrored UserProfile & TradingConfig succeed and reject ghost fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Quant",
      email: "alice@example.com",
      language: "en",
      backendBaseUrl: "https://nemotrade-backend.run.app",
      liveModeUnlocked: false,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("configs").doc("trading").set({
      userId: ALICE_UID,
      allocatedCapitalUsdt: 2500.0,
      tradingMode: "PAPER",
      maxRiskPerTradePct: 1.5,
      maxDailyLossPct: 5.0,
      maxOpenPositions: 4,
      maxExposurePct: 60.0,
      minRiskRewardRatio: 1.8,
      stopLossDefaultPct: 2.0,
      takeProfitDefaultPct: 4.5,
      stopSafetyPolicy: "KEEP_SL_TP",
      watchlistPairs: ["BTCUSDT", "ETHUSDT", "SOLUSDT"],
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject ghost field / shadow update
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Allow 0 USDT reset (no fake default balance), reject negative capital
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("configs").doc("trading").update({
      allocatedCapitalUsdt: 0.0,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("configs").doc("trading").update({
      allocatedCapitalUsdt: -1.0,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Cross-user isolation: Bob cannot read or mutate Alice's positions, trades, or AI decisions", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 4000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("positions").doc("pos_1").set({
      userId: ALICE_UID,
      symbol: "BTCUSDT",
      mode: "PAPER",
      entryPrice: 95000.0,
      currentPrice: 95500.0,
      quantity: 0.01,
      notionalUsdt: 950.0,
      stopLoss: 93000.0,
      takeProfit: 99000.0,
      unrealizedPnlUsdt: 5.0,
      status: "OPEN",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("positions").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("positions").doc("pos_1").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("positions").doc("pos_1").update({
      status: "CLOSED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice can close her open position, then terminal state locks further updates
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("positions").doc("pos_1").update({
      status: "CLOSED",
      unrealizedPnlUsdt: 15.0,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("positions").doc("pos_1").update({
      status: "OPEN",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("AI Decisions, Trades, and Backtests enforce strict schema & immutability", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 3000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("ai_decisions").doc("dec_1").set({
      userId: ALICE_UID,
      symbol: "ETHUSDT",
      action: "NO_TRADE",
      mode: "PAPER",
      confidence: 0.42,
      entryPrice: 3200.0,
      stopLoss: 3120.0,
      takeProfit: 3360.0,
      riskRewardRatio: 2.0,
      positionFraction: 0.0,
      technicalSummary: "RSI 51, flat EMA21/50, weak volume delta.",
      reasoning: "No high-conviction edge; staying flat preserves capital.",
      riskApproved: false,
      rejectionReason: "Confidence below threshold",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("ai_decisions").doc("dec_vision_1").set({
      userId: ALICE_UID,
      symbol: "HOMEUSDT",
      action: "SHORT",
      mode: "VISION_PERP",
      confidence: 0.84,
      entryPrice: 0.003807,
      stopLoss: 0.003880,
      takeProfit: 0.003650,
      riskRewardRatio: 2.15,
      positionFraction: 0.0,
      technicalSummary: "Falling MA60 rejection and lower-high breakdown.",
      reasoning: "Price rejected MA60 on Perp chart.",
      riskApproved: true,
      rejectionReason: "",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Trades are immutable ledger records (no updates)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("trades").doc("tr_1").set({
      userId: ALICE_UID,
      symbol: "BTCUSDT",
      side: "BUY",
      mode: "PAPER",
      orderType: "MARKET",
      quantity: 0.01,
      price: 95000.0,
      notionalUsdt: 950.0,
      feeUsdt: 0.95,
      realizedPnlUsdt: 0.0,
      binanceOrderId: "PAPER-1001",
      decisionId: "dec_1",
      status: "SIMULATED",
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("trades").doc("tr_1").update({
      realizedPnlUsdt: 9999.0,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Backtest report requires walkForwardPassed check and rejects @DocumentId `id` field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("backtests").doc("bt_1").set({
      id: "bt_1",
      userId: ALICE_UID,
      strategyName: "EMA Momentum",
      symbol: "BTCUSDT",
      timeframe: "1h",
      inSampleReturnPct: 8.2,
      outOfSampleReturnPct: 4.5,
      winRatePct: 56.0,
      maxDrawdownPct: 4.1,
      sharpeRatio: 1.65,
      tradesCount: 42,
      walkForwardPassed: true,
      promotedToPaper: false,
      notes: "Validated 70/30 split",
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Orders, Price Alerts, Journal, and Custom Strategies enforce strict owner scoping and schema", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 3000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("orders").doc("ord_1").set({
      userId: ALICE_UID,
      symbol: "BTCUSDT",
      side: "BUY",
      mode: "PAPER",
      orderType: "LIMIT",
      limitPrice: 92000.0,
      stopPrice: 0.0,
      quantity: 0.01,
      notionalUsdt: 920.0,
      stopLoss: 89500.0,
      takeProfit: 97000.0,
      status: "OPEN",
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("orders").doc("ord_1").update({
      status: "CANCELED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("orders").doc("ord_1").get()
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("alerts").doc("al_1").set({
      userId: ALICE_UID,
      symbol: "SOLUSDT",
      targetPrice: 225.0,
      condition: "ABOVE",
      active: true,
      triggeredAtMs: 0,
      note: "Breakout level",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("journal").doc("jr_1").set({
      userId: ALICE_UID,
      symbol: "ETHUSDT",
      side: "BUY",
      entryPrice: 3100.0,
      exitPrice: 3250.0,
      pnlUsdt: 45.0,
      setupTag: "EMA9 Reclaim",
      emotionTag: "Disciplined",
      notes: "Waited for 1h close above EMA21.",
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("strategies").doc("st_1").set({
      userId: ALICE_UID,
      name: "Momentum Spot",
      description: "EMA 9/21 + MACD + RSI <= 65",
      symbol: "BTCUSDT",
      timeframe: "1h",
      fastEma: 9,
      slowEma: 21,
      rsiBuyMax: 65.0,
      requireMacd: true,
      requireVwap: false,
      stopLossPct: 2.0,
      takeProfitPct: 4.5,
      active: true,
      lastReturnPct: 6.4,
      winRatePct: 58.5,
      createdAt: past,
      updatedAt: past,
    })
  );
});

