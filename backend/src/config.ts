import crypto from "node:crypto";

export interface BackendConfig {
  port: number;
  firebaseProjectId: string;
  firebaseDatabaseId: string;
  geminiApiKey: string;
  geminiBaseUrl: string;
  geminiModel: string;
  binanceSpotBaseUrl: string;
  binanceTestnetBaseUrl: string;
  credentialEncryptionKey: string;
  enforceAppCheck: boolean;
  allowedOrigins: string[];
}

// Ephemeral fallback only when running local unit tests without env var;
// production Cloud Run / Functions MUST supply CREDENTIAL_ENCRYPTION_KEY via Secret Manager.
const ephemeralDevSecret = crypto.randomBytes(32).toString("hex");

export function loadConfig(): BackendConfig {
  return {
    port: Number(process.env.PORT || 8080),
    firebaseProjectId: process.env.FIREBASE_PROJECT_ID || "gen-lang-client-0530048392",
    firebaseDatabaseId:
      process.env.FIREBASE_DATABASE_ID ||
      "ai-studio-android-nemotrad-64c0f589-4ae3-43b3-8bc6-46fe0fde8c85",
    geminiApiKey: process.env.GEMINI_API_KEY || "",
    geminiBaseUrl: process.env.GEMINI_BASE_URL || "https://generativelanguage.googleapis.com/v1beta",
    geminiModel: process.env.GEMINI_MODEL || "gemini-4-hydrogen",
    binanceSpotBaseUrl: "https://api.binance.com",
    binanceTestnetBaseUrl: "https://testnet.binance.vision",
    credentialEncryptionKey: process.env.CREDENTIAL_ENCRYPTION_KEY || ephemeralDevSecret,
    enforceAppCheck: process.env.ENFORCE_APP_CHECK === "true",
    allowedOrigins: (process.env.ALLOWED_ORIGINS || "")
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean),
  };
}
