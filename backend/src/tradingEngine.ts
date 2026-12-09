import { FieldValue, Firestore } from "firebase-admin/firestore";
import { BackendConfig } from "./config";
import { BinanceEnvironment, BinanceSpotClient } from "./binanceClient";
import { decryptCredentialSecret, encryptCredentialSecret, EncryptedBlob, maskApiKey } from "./cryptoVault";
import { GeminiAgentClient, AiDecision } from "./geminiAgent";
import { DeterministicRiskEngine, TradingMode } from "./riskEngine";
import { buildTechnicalSnapshot } from "./technicalAnalysis";

export interface StartVerificationResult {
  started: boolean;
  checks: {
    backendOk: boolean;
    binanceOk: boolean;
    aiOk: boolean;
    capitalOk: boolean;
  };
  message: string;
}

export class AutonomousTradingEngine {
  private readonly binance = new BinanceSpotClient();
  private readonly riskEngine = new DeterministicRiskEngine();
  private readonly activeLoops = new Map<string, NodeJS.Timeout>();
  private readonly recentOrderTimestamps = new Map<string, Record<string, number>>();

  constructor(
    private readonly db: Firestore,
    private readonly config: BackendConfig
  ) {}

  private userDoc(uid: string) {
    return this.db.collection("users").doc(uid);
  }

  private tradingConfigRef(uid: string) {
    return this.userDoc(uid).collection("configs").doc("trading");
  }

  private aiConfigRef(uid: string) {
    return this.userDoc(uid).collection("configs").doc("ai");
  }

  private binanceStatusRef(uid: string) {
    return this.userDoc(uid).collection("configs").doc("binance");
  }

  private engineStateRef(uid: string) {
    return this.userDoc(uid).collection("configs").doc("engine");
  }

  private vaultRef(uid: string) {
    return this.userDoc(uid).collection("vault").doc("binance");
  }

  async recoverRunningEnginesOnBoot(): Promise<void> {
    const snap = await this.db
      .collectionGroup("configs")
      .where("status", "==", "RUNNING")
      .get();

    for (const doc of snap.docs) {
      if (doc.id !== "engine") continue;
      const uid = doc.ref.parent.parent?.id;
      if (uid) {
        this.scheduleUserLoop(uid);
      }
    }
  }

  async connectBinanceCredentials(
    uid: string,
    apiKey: string,
    apiSecret: string,
    environment: BinanceEnvironment
  ) {
    const verification = await this.binance.verifySpotAccountAndPermissions(
      apiKey,
      apiSecret,
      environment
    );
    if (!verification.restrictions.spotEnabled) {
      throw new Error("Binance key does not have SPOT trading permission enabled.");
    }
    if (!verification.restrictions.withdrawalsDisabled) {
      throw new Error(
        "SECURITY REJECTION: Binance API key has withdrawal permissions enabled. Disable withdrawals on Binance before connecting."
      );
    }

    const encryptedKey = encryptCredentialSecret(apiKey, this.config.credentialEncryptionKey);
    const encryptedSecret = encryptCredentialSecret(apiSecret, this.config.credentialEncryptionKey);

    await this.vaultRef(uid).set({
      environment,
      encryptedKey,
      encryptedSecret,
      updatedAt: FieldValue.serverTimestamp(),
    });

    const masked = maskApiKey(apiKey);
    const statusPayload = {
      userId: uid,
      connected: true,
      environment,
      maskedApiKey: masked,
      spotPermissionVerified: true,
      withdrawalsDisabledVerified: true,
      backendKeyStored: true,
      lastSyncMessage: `Verified Spot-only ${environment} connection (${verification.balances.length} active assets).`,
      updatedAt: FieldValue.serverTimestamp(),
    };

    const existing = await this.binanceStatusRef(uid).get();
    if (existing.exists) {
      await this.binanceStatusRef(uid).update(statusPayload);
    } else {
      await this.binanceStatusRef(uid).set({
        ...statusPayload,
        createdAt: FieldValue.serverTimestamp(),
      });
    }

    return { maskedApiKey: masked, balances: verification.balances, restrictions: verification.restrictions };
  }

  async getDecryptedBinanceCredentials(uid: string): Promise<{
    apiKey: string;
    apiSecret: string;
    environment: BinanceEnvironment;
  } | null> {
    const snap = await this.vaultRef(uid).get();
    if (!snap.exists) return null;
    const data = snap.data() as {
      environment: BinanceEnvironment;
      encryptedKey: EncryptedBlob;
      encryptedSecret: EncryptedBlob;
    };
    return {
      apiKey: decryptCredentialSecret(data.encryptedKey, this.config.credentialEncryptionKey),
      apiSecret: decryptCredentialSecret(data.encryptedSecret, this.config.credentialEncryptionKey),
      environment: data.environment,
    };
  }

  async startEngine(uid: string): Promise<StartVerificationResult> {
    const [profileSnap, tradingSnap, aiSnap] = await Promise.all([
      this.userDoc(uid).get(),
      this.tradingConfigRef(uid).get(),
      this.aiConfigRef(uid).get(),
    ]);

    const tradingData = tradingSnap.data() || {};
    const aiData = aiSnap.data() || {};
    const profileData = profileSnap.data() || {};

    const mode = (tradingData.tradingMode as TradingMode) || "PAPER";
    const allocatedCapitalUsdt = Number(tradingData.allocatedCapitalUsdt || 0);
    const liveUnlocked = Boolean(profileData.liveModeUnlocked);

    const capitalOk = allocatedCapitalUsdt >= 10;
    if (!capitalOk) {
      return {
        started: false,
        checks: { backendOk: true, binanceOk: false, aiOk: false, capitalOk: false },
        message: "Capital allocation must be at least 10 USDT.",
      };
    }

    if (mode === "LIVE" && !liveUnlocked) {
      return {
        started: false,
        checks: { backendOk: true, binanceOk: false, aiOk: false, capitalOk: true },
        message: "Live Autonomous mode is locked. Explicitly unlock Live mode first.",
      };
    }

    // Verify Binance connectivity (public Spot tickers for PAPER, signed account for TESTNET/LIVE)
    let binanceOk = false;
    try {
      if (mode === "PAPER") {
        await this.binance.get24hTickers(["BTCUSDT"], "MAINNET");
        binanceOk = true;
      } else {
        const creds = await this.getDecryptedBinanceCredentials(uid);
        if (!creds) throw new Error("Binance Spot API credentials not stored in server vault.");
        const expectedEnv: BinanceEnvironment = mode === "TESTNET" ? "TESTNET" : "MAINNET";
        if (creds.environment !== expectedEnv) {
          throw new Error(`Stored credentials are for ${creds.environment}, expected ${expectedEnv}.`);
        }
        const check = await this.binance.verifySpotAccountAndPermissions(
          creds.apiKey,
          creds.apiSecret,
          expectedEnv
        );
        binanceOk = check.restrictions.spotEnabled && check.restrictions.withdrawalsDisabled;
      }
    } catch (err) {
      return {
        started: false,
        checks: { backendOk: true, binanceOk: false, aiOk: false, capitalOk: true },
        message: `Binance verification failed: ${err instanceof Error ? err.message : "Unknown error"}`,
      };
    }

    // Verify Gemini Autonomous AI Trading Agent connectivity
    const activeModel = GeminiAgentClient.sanitizeSupportedModel(
      String(aiData.modelId || this.config.geminiModel)
    );
    const aiAgent = new GeminiAgentClient(
      this.config.geminiApiKey,
      this.config.geminiBaseUrl,
      activeModel
    );
    const aiCheck = await aiAgent.testConnectivity();
    if (!aiCheck.ok) {
      return {
        started: false,
        checks: { backendOk: true, binanceOk, aiOk: false, capitalOk: true },
        message: `AI Agent verification failed: ${aiCheck.message}`,
      };
    }

    await this.engineStateRef(uid).set(
      {
        userId: uid,
        status: "RUNNING",
        activeMode: mode,
        allocatedUsedUsdt: 0,
        dailyPnlUsdt: 0,
        totalRealizedPnlUsdt: 0,
        openPositionsCount: 0,
        cycleCount: 0,
        lastActionSummary: `Engine started in ${mode} mode with ${allocatedCapitalUsdt} USDT allocation.`,
        lastCycleTimestampMs: Date.now(),
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    );

    this.scheduleUserLoop(uid);
    // Run first cycle immediately in background
    this.runAnalysisCycle(uid).catch((e) => console.error("Initial cycle error:", e));

    return {
      started: true,
      checks: { backendOk: true, binanceOk, aiOk: true, capitalOk: true },
      message: `Autonomous trading engine active in ${mode} mode.`,
    };
  }

  async stopEngine(uid: string, emergency = false): Promise<{ status: string; message: string }> {
    const loop = this.activeLoops.get(uid);
    if (loop) {
      clearInterval(loop);
      this.activeLoops.delete(uid);
    }

    const tradingSnap = await this.tradingConfigRef(uid).get();
    const policy = String(tradingSnap.data()?.stopSafetyPolicy || "KEEP_SL_TP");
    const newStatus = emergency ? "EMERGENCY_HALT" : "STOPPED";

    await this.engineStateRef(uid).set(
      {
        userId: uid,
        status: newStatus,
        lastActionSummary: emergency
          ? "EMERGENCY STOP activated: all automated orders halted immediately."
          : `STOP AI activated (policy: ${policy}). New orders blocked.`,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    );

    if (emergency || policy === "CLOSE_ALL_MARKET") {
      await this.closeAllOpenPositions(uid, emergency ? "EMERGENCY_CLOSED" : "CLOSED");
    }

    return {
      status: newStatus,
      message: emergency
        ? "Emergency stop executed independently of AI."
        : `Trading engine stopped. Existing positions handled via ${policy}.`,
    };
  }

  private async closeAllOpenPositions(uid: string, terminalStatus: "CLOSED" | "EMERGENCY_CLOSED") {
    const openSnap = await this.userDoc(uid)
      .collection("positions")
      .where("status", "==", "OPEN")
      .get();

    for (const doc of openSnap.docs) {
      const pos = doc.data();
      const symbol = String(pos.symbol);
      const qty = Number(pos.quantity || 0);
      const mode = String(pos.mode || "PAPER") as TradingMode;

      try {
        const tickers = await this.binance.get24hTickers([symbol], mode === "TESTNET" ? "TESTNET" : "MAINNET");
        const exitPrice = tickers[0]?.lastPrice || Number(pos.currentPrice);
        const notional = qty * exitPrice;
        const fee = notional * 0.001;
        const realizedPnl = (exitPrice - Number(pos.entryPrice)) * qty - fee;

        if (mode !== "PAPER") {
          const creds = await this.getDecryptedBinanceCredentials(uid);
          if (creds) {
            await this.binance.placeSpotMarketOrder(
              creds.apiKey,
              creds.apiSecret,
              mode === "TESTNET" ? "TESTNET" : "MAINNET",
              symbol,
              "SELL",
              qty
            );
          }
        }

        await doc.ref.update({
          currentPrice: exitPrice,
          unrealizedPnlUsdt: realizedPnl,
          status: terminalStatus,
          updatedAt: FieldValue.serverTimestamp(),
        });

        await this.userDoc(uid).collection("trades").add({
          userId: uid,
          symbol,
          side: "SELL",
          mode,
          orderType: "MARKET",
          quantity: qty,
          price: exitPrice,
          notionalUsdt: notional,
          feeUsdt: fee,
          realizedPnlUsdt: realizedPnl,
          binanceOrderId: `${mode}-STOP-${Date.now()}`,
          decisionId: "safety_stop",
          status: mode === "PAPER" ? "SIMULATED" : "FILLED",
          createdAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp(),
        });
      } catch (err) {
        console.error(`Failed closing position ${symbol} for user ${uid}:`, err);
      }
    }
  }

  private scheduleUserLoop(uid: string) {
    if (this.activeLoops.has(uid)) return;
    const timer = setInterval(() => {
      this.runAnalysisCycle(uid).catch((e) => console.error(`Cycle error [${uid}]:`, e));
    }, 60_000);
    this.activeLoops.set(uid, timer);
  }

  async runAnalysisCycle(uid: string): Promise<{ decision: AiDecision; approved: boolean; reason: string }> {
    const [profileSnap, tradingSnap, aiSnap, engineSnap, openPosSnap] = await Promise.all([
      this.userDoc(uid).get(),
      this.tradingConfigRef(uid).get(),
      this.aiConfigRef(uid).get(),
      this.engineStateRef(uid).get(),
      this.userDoc(uid).collection("positions").where("status", "==", "OPEN").get(),
    ]);

    const tradingData = tradingSnap.data() || {};
    const aiData = aiSnap.data() || {};
    const engineData = engineSnap.data() || {};
    const profileData = profileSnap.data() || {};

    const mode = (tradingData.tradingMode as TradingMode) || "PAPER";
    const env: BinanceEnvironment = mode === "TESTNET" ? "TESTNET" : "MAINNET";
    const pairs = (tradingData.watchlistPairs as string[]) || ["BTCUSDT", "ETHUSDT", "SOLUSDT"];

    const tickers = await this.binance.get24hTickers(pairs, env);
    const snapshots = await Promise.all(
      tickers.map(async (t) => {
        const klines = await this.binance.getKlines(t.symbol, "1h", 80, env);
        return buildTechnicalSnapshot(t.symbol, klines, t.priceChangePercent, t.quoteVolume);
      })
    );

    const openSymbols = openPosSnap.docs.map((d) => String(d.data().symbol));
    const allocatedUsedUsdt = openPosSnap.docs.reduce(
      (acc, d) => acc + Number(d.data().notionalUsdt || 0),
      0
    );

    const activeModel = GeminiAgentClient.sanitizeSupportedModel(
      String(aiData.modelId || this.config.geminiModel)
    );
    const aiAgent = new GeminiAgentClient(
      this.config.geminiApiKey,
      this.config.geminiBaseUrl,
      activeModel
    );

    const { decision } = await aiAgent.analyzeMarkets(
      {
        snapshots,
        allocatedCapitalUsdt: Number(tradingData.allocatedCapitalUsdt || 1000),
        usedCapitalUsdt: allocatedUsedUsdt,
        openPositionSymbols: openSymbols,
        recentPerformanceSummary: `Daily PnL: ${Number(engineData.dailyPnlUsdt || 0).toFixed(2)} USDT`,
        minConfidence: Number(aiData.minConfidence || 0.7),
        allowNoTrade: aiData.allowNoTrade !== false,
      },
      Number(aiData.temperature || 0.2)
    );

    const runtimeStatus =
      (engineData.status as "STOPPED" | "RUNNING" | "EMERGENCY_HALT") || "STOPPED";
    const validation = this.riskEngine.validateProposal(
      decision,
      {
        allocatedCapitalUsdt: Number(tradingData.allocatedCapitalUsdt || 1000),
        tradingMode: mode,
        liveModeUnlocked: Boolean(profileData.liveModeUnlocked),
        maxRiskPerTradePct: Number(tradingData.maxRiskPerTradePct || 1.5),
        maxDailyLossPct: Number(tradingData.maxDailyLossPct || 5.0),
        maxOpenPositions: Number(tradingData.maxOpenPositions || 4),
        maxExposurePct: Number(tradingData.maxExposurePct || 60.0),
        minRiskRewardRatio: Number(tradingData.minRiskRewardRatio || 1.5),
      },
      {
        status: runtimeStatus,
        allocatedUsedUsdt,
        dailyPnlUsdt: Number(engineData.dailyPnlUsdt || 0),
        openPositionsCount: openPosSnap.size,
        openSymbols,
        recentOrderTimestampsMs: this.recentOrderTimestamps.get(uid) || {},
      }
    );

    const decisionDoc = await this.userDoc(uid).collection("ai_decisions").add({
      userId: uid,
      symbol: decision.symbol,
      action: decision.action,
      mode,
      confidence: decision.confidence,
      entryPrice: decision.entryPrice,
      stopLoss: decision.stopLoss,
      takeProfit: decision.takeProfit,
      riskRewardRatio: validation.riskRewardRatio,
      positionFraction: decision.positionFraction,
      technicalSummary: decision.technicalSummary.slice(0, 600),
      reasoning: decision.reasoning.slice(0, 1200),
      riskApproved: validation.approved,
      rejectionReason: validation.approved ? "" : validation.reason.slice(0, 300),
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    if (validation.approved && decision.action === "BUY") {
      await this.executeApprovedBuy(
        uid,
        mode,
        decision,
        validation.computedQuantity,
        validation.computedOrderNotionalUsdt,
        decisionDoc.id
      );
    }

    await this.engineStateRef(uid).set(
      {
        userId: uid,
        cycleCount: FieldValue.increment(1),
        lastCycleTimestampMs: Date.now(),
        lastActionSummary: `${decision.action} ${decision.symbol} (${validation.approved ? "APPROVED" : "BLOCKED"})`,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true }
    );

    return { decision, approved: validation.approved, reason: validation.reason };
  }

  private async executeApprovedBuy(
    uid: string,
    mode: TradingMode,
    decision: AiDecision,
    qty: number,
    notionalUsdt: number,
    decisionId: string
  ) {
    let fillPrice = decision.entryPrice;
    let executedQty = qty;
    let feeUsdt = notionalUsdt * 0.001;
    let binanceOrderId = `PAPER-${Date.now()}`;
    let tradeStatus: "SIMULATED" | "FILLED" = "SIMULATED";

    if (mode !== "PAPER") {
      const creds = await this.getDecryptedBinanceCredentials(uid);
      if (!creds) throw new Error("Missing Binance Spot credentials in vault.");
      const env: BinanceEnvironment = mode === "TESTNET" ? "TESTNET" : "MAINNET";
      const order = await this.binance.placeSpotMarketOrder(
        creds.apiKey,
        creds.apiSecret,
        env,
        decision.symbol,
        "BUY",
        qty
      );
      await this.binance.verifyOrderExecution(
        creds.apiKey,
        creds.apiSecret,
        env,
        decision.symbol,
        order.orderId
      );
      fillPrice = order.avgFillPrice || decision.entryPrice;
      executedQty = order.executedQty || qty;
      feeUsdt = order.commissionTotal || notionalUsdt * 0.001;
      binanceOrderId = order.orderId;
      tradeStatus = "FILLED";
    }

    const userMap = this.recentOrderTimestamps.get(uid) || {};
    userMap[decision.symbol] = Date.now();
    this.recentOrderTimestamps.set(uid, userMap);

    await this.userDoc(uid).collection("positions").add({
      userId: uid,
      symbol: decision.symbol,
      mode,
      entryPrice: fillPrice,
      currentPrice: fillPrice,
      quantity: executedQty,
      notionalUsdt: executedQty * fillPrice,
      stopLoss: decision.stopLoss,
      takeProfit: decision.takeProfit,
      unrealizedPnlUsdt: -feeUsdt,
      status: "OPEN",
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    await this.userDoc(uid).collection("trades").add({
      userId: uid,
      symbol: decision.symbol,
      side: "BUY",
      mode,
      orderType: "MARKET",
      quantity: executedQty,
      price: fillPrice,
      notionalUsdt: executedQty * fillPrice,
      feeUsdt,
      realizedPnlUsdt: 0,
      binanceOrderId,
      decisionId,
      status: tradeStatus,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
  }
}
