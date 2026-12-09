import cors from "cors";
import express from "express";
import helmet from "helmet";
import admin from "firebase-admin";
import { getFirestore, FieldValue } from "firebase-admin/firestore";
import { z } from "zod";
import { loadConfig } from "./config";
import { createAuthMiddleware, AuthenticatedRequest } from "./authMiddleware";
import { BinanceEnvironment, BinanceSpotClient } from "./binanceClient";
import { GeminiAgentClient } from "./geminiAgent";
import { AutonomousTradingEngine } from "./tradingEngine";
import { runWalkForwardBacktest } from "./analyticsEngine";

const config = loadConfig();

if (!admin.apps.length) {
  admin.initializeApp({
    projectId: config.firebaseProjectId,
  });
}

const db = getFirestore(admin.app(), config.firebaseDatabaseId);
const binanceClient = new BinanceSpotClient();
const tradingEngine = new AutonomousTradingEngine(db, config);

export const app = express();
app.use(helmet());
app.use(
  cors({
    origin: config.allowedOrigins.length > 0 ? config.allowedOrigins : false,
    methods: ["GET", "POST", "DELETE"],
  })
);
app.use(express.json({ limit: "256kb" }));

app.get("/health", (_req, res) => {
  res.json({
    status: "ok",
    service: "nemotrade-ai-backend",
    model: config.geminiModel,
    timestamp: new Date().toISOString(),
  });
});

const authGuard = createAuthMiddleware(config.enforceAppCheck);

// --- Public Binance Market Data Proxy (zero secrets) ---
app.get("/api/v1/markets/tickers", authGuard, async (req, res) => {
  try {
    const rawSymbols = String(req.query.symbols || "BTCUSDT,ETHUSDT,SOLUSDT,BNBUSDT");
    const symbols = rawSymbols
      .split(",")
      .map((s) => s.trim().toUpperCase())
      .filter((s) => /^[A-Z0-9]{4,16}$/.test(s))
      .slice(0, 15);
    const env = req.query.env === "TESTNET" ? "TESTNET" : "MAINNET";
    const tickers = await binanceClient.get24hTickers(symbols, env);
    res.json({ tickers });
  } catch (err) {
    res.status(502).json({ error: err instanceof Error ? err.message : "Market ticker error" });
  }
});

app.get("/api/v1/markets/klines", authGuard, async (req, res) => {
  try {
    const symbol = String(req.query.symbol || "BTCUSDT").toUpperCase();
    const interval = String(req.query.interval || "1h");
    const limit = Math.min(200, Math.max(20, Number(req.query.limit || 80)));
    const env = req.query.env === "TESTNET" ? "TESTNET" : "MAINNET";
    const candles = await binanceClient.getKlines(symbol, interval, limit, env);
    res.json({ symbol, interval, candles });
  } catch (err) {
    res.status(502).json({ error: err instanceof Error ? err.message : "Kline fetch error" });
  }
});

// --- Binance Spot Credential Vault (Encrypted server-side; never returned to client or AI) ---
const ConnectBinanceSchema = z.object({
  apiKey: z.string().min(16).max(128),
  apiSecret: z.string().min(16).max(128),
  environment: z.enum(["TESTNET", "MAINNET"]),
});

app.post("/api/v1/binance/connect", authGuard, async (req: AuthenticatedRequest, res) => {
  try {
    const body = ConnectBinanceSchema.parse(req.body);
    const result = await tradingEngine.connectBinanceCredentials(
      req.uid!,
      body.apiKey,
      body.apiSecret,
      body.environment as BinanceEnvironment
    );
    res.json({
      connected: true,
      environment: body.environment,
      maskedApiKey: result.maskedApiKey,
      balances: result.balances,
      restrictions: result.restrictions,
    });
  } catch (err) {
    res.status(400).json({ error: err instanceof Error ? err.message : "Binance connection failed" });
  }
});

app.get("/api/v1/binance/balances", authGuard, async (req: AuthenticatedRequest, res) => {
  try {
    const creds = await tradingEngine.getDecryptedBinanceCredentials(req.uid!);
    if (!creds) {
      res.status(404).json({ error: "No Binance Spot API credentials connected." });
      return;
    }
    const result = await binanceClient.verifySpotAccountAndPermissions(
      creds.apiKey,
      creds.apiSecret,
      creds.environment
    );
    res.json({
      environment: creds.environment,
      balances: result.balances,
      restrictions: result.restrictions,
    });
  } catch (err) {
    res.status(502).json({ error: err instanceof Error ? err.message : "Balance sync failed" });
  }
});

app.delete("/api/v1/binance/disconnect", authGuard, async (req: AuthenticatedRequest, res) => {
  const uid = req.uid!;
  await db.collection("users").doc(uid).collection("vault").doc("binance").delete();
  await db.collection("users").doc(uid).collection("configs").doc("binance").set(
    {
      userId: uid,
      connected: false,
      environment: "PAPER",
      maskedApiKey: "",
      spotPermissionVerified: false,
      withdrawalsDisabledVerified: false,
      backendKeyStored: false,
      lastSyncMessage: "Binance credentials removed from encrypted vault.",
      updatedAt: FieldValue.serverTimestamp(),
    },
    { merge: true }
  );
  res.json({ disconnected: true });
});

// --- Autonomous Gemini AI Trading Agent Inference ---
app.post("/api/v1/ai/test-connection", authGuard, async (req: AuthenticatedRequest, res) => {
  const aiSnap = await db.collection("users").doc(req.uid!).collection("configs").doc("ai").get();
  const modelId = GeminiAgentClient.sanitizeSupportedModel(
    String(aiSnap.data()?.modelId || config.geminiModel)
  );
  const agent = new GeminiAgentClient(config.geminiApiKey, config.geminiBaseUrl, modelId);
  const status = await agent.testConnectivity();
  res.status(status.ok ? 200 : 502).json(status);
});

app.post("/api/v1/ai/analyze-now", authGuard, async (req: AuthenticatedRequest, res) => {
  try {
    const result = await tradingEngine.runAnalysisCycle(req.uid!);
    res.json(result);
  } catch (err) {
    res.status(500).json({ error: err instanceof Error ? err.message : "Analysis failed" });
  }
});

// --- Autonomous Trading Engine START / STOP / EMERGENCY STOP ---
app.post("/api/v1/engine/start", authGuard, async (req: AuthenticatedRequest, res) => {
  const result = await tradingEngine.startEngine(req.uid!);
  res.status(result.started ? 200 : 400).json(result);
});

app.post("/api/v1/engine/stop", authGuard, async (req: AuthenticatedRequest, res) => {
  const result = await tradingEngine.stopEngine(req.uid!, false);
  res.json(result);
});

app.post("/api/v1/engine/emergency-stop", authGuard, async (req: AuthenticatedRequest, res) => {
  const result = await tradingEngine.stopEngine(req.uid!, true);
  res.json(result);
});

// --- Walk-Forward Backtest & Analytics ---
const BacktestRequestSchema = z.object({
  strategyName: z.string().min(2).max(80),
  symbol: z.string().min(4).max(16),
  timeframe: z.enum(["15m", "1h", "4h", "1d"]).default("1h"),
  fastEma: z.number().int().min(3).max(30).default(9),
  slowEma: z.number().int().min(10).max(100).default(21),
  rsiBuyMax: z.number().min(40).max(80).default(65),
  stopLossPct: z.number().min(0.5).max(15).default(2.0),
  takeProfitPct: z.number().min(1.0).max(40).default(4.5),
});

app.post("/api/v1/analytics/walk-forward", authGuard, async (req: AuthenticatedRequest, res) => {
  try {
    const params = BacktestRequestSchema.parse(req.body);
    const candles = await binanceClient.getKlines(params.symbol, params.timeframe, 300, "MAINNET");
    const report = runWalkForwardBacktest(candles, params);
    await db.collection("users").doc(req.uid!).collection("backtests").add({
      userId: req.uid!,
      strategyName: report.strategyName,
      symbol: report.symbol,
      timeframe: report.timeframe,
      inSampleReturnPct: report.inSampleReturnPct,
      outOfSampleReturnPct: report.outOfSampleReturnPct,
      winRatePct: report.winRatePct,
      maxDrawdownPct: report.maxDrawdownPct,
      sharpeRatio: report.sharpeRatio,
      tradesCount: report.tradesCount,
      walkForwardPassed: report.walkForwardPassed,
      promotedToPaper: false,
      notes: report.notes,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    res.json(report);
  } catch (err) {
    res.status(400).json({ error: err instanceof Error ? err.message : "Backtest failed" });
  }
});

if (require.main === module) {
  app.listen(config.port, () => {
    console.log(`NEMOTRADE AI backend listening on port ${config.port}`);
    tradingEngine.recoverRunningEnginesOnBoot().catch((e) => {
      console.error("Failed to recover active engines on boot:", e);
    });
  });
}
