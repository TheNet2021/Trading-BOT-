import { onRequest } from "firebase-functions/v2/https";
import { app } from "./index";

export const api = onRequest(
  {
    region: "europe-west2",
    timeoutSeconds: 120,
    memory: "512MiB",
    secrets: ["GEMINI_API_KEY", "CREDENTIAL_ENCRYPTION_KEY"],
  },
  app
);
