import { EncryptedBlob } from "./types";

const encoder = new TextEncoder();
const decoder = new TextDecoder();

function bytesToBase64(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

function base64ToBytes(b64: string): Uint8Array {
  const binary = atob(b64);
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    out[i] = binary.charCodeAt(i);
  }
  return out;
}

function base64UrlToBytes(b64url: string): Uint8Array {
  const padded = b64url.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((b64url.length + 3) % 4);
  return base64ToBytes(padded);
}

function bytesToHex(bytes: Uint8Array): string {
  let hex = "";
  for (let i = 0; i < bytes.length; i++) {
    hex += bytes[i].toString(16).padStart(2, "0");
  }
  return hex;
}

function toArrayBuffer(view: Uint8Array): ArrayBuffer {
  const copy = new Uint8Array(view.byteLength);
  copy.set(view);
  return copy.buffer;
}

async function deriveAesKey(masterSecret: string): Promise<CryptoKey> {
  const digest = await crypto.subtle.digest("SHA-256", encoder.encode(masterSecret));
  return crypto.subtle.importKey("raw", digest, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]);
}

export async function encryptCredentialSecret(plaintext: string, masterSecret: string): Promise<EncryptedBlob> {
  if (!plaintext) throw new Error("Cannot encrypt empty credential.");
  if (!masterSecret || masterSecret.length < 16) {
    throw new Error("CREDENTIAL_ENCRYPTION_KEY Worker Secret is missing or shorter than 16 characters.");
  }
  const key = await deriveAesKey(masterSecret);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const encryptedBuffer = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv: toArrayBuffer(iv) },
    key,
    encoder.encode(plaintext)
  );
  return {
    iv: bytesToBase64(iv),
    ciphertext: bytesToBase64(new Uint8Array(encryptedBuffer)),
    keyVersion: 1,
  };
}

export async function decryptCredentialSecret(blob: EncryptedBlob, masterSecret: string): Promise<string> {
  if (!masterSecret || masterSecret.length < 16) {
    throw new Error("CREDENTIAL_ENCRYPTION_KEY Worker Secret is missing.");
  }
  const key = await deriveAesKey(masterSecret);
  const iv = base64ToBytes(blob.iv);
  const ciphertext = base64ToBytes(blob.ciphertext);
  const plainBuffer = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv: toArrayBuffer(iv) },
    key,
    toArrayBuffer(ciphertext)
  );
  return decoder.decode(plainBuffer);
}

export async function signBinanceQuery(queryString: string, apiSecret: string): Promise<string> {
  const key = await crypto.subtle.importKey(
    "raw",
    encoder.encode(apiSecret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const signature = await crypto.subtle.sign("HMAC", key, encoder.encode(queryString));
  return bytesToHex(new Uint8Array(signature));
}

export function maskApiKey(apiKey: string): string {
  if (apiKey.length <= 8) return "****";
  return `${apiKey.slice(0, 4)}****${apiKey.slice(-4)}`;
}

export function timingSafeEqual(a: string, b: string): boolean {
  const aBytes = encoder.encode(a);
  const bBytes = encoder.encode(b);
  const len = Math.max(aBytes.length, bBytes.length);
  let diff = aBytes.length ^ bBytes.length;
  for (let i = 0; i < len; i++) {
    diff |= (aBytes[i] ?? 0) ^ (bBytes[i] ?? 0);
  }
  return diff === 0;
}

interface CachedJwks {
  keys: JsonWebKeyWithKid[];
  expiresAtMs: number;
}

interface JsonWebKeyWithKid extends JsonWebKey {
  kid?: string;
}

const jwkCache = new Map<string, CachedJwks>();

async function fetchJwks(jwksUrl: string): Promise<JsonWebKeyWithKid[]> {
  const now = Date.now();
  const cached = jwkCache.get(jwksUrl);
  if (cached && cached.expiresAtMs > now) return cached.keys;

  const res = await fetch(jwksUrl);
  if (!res.ok) {
    throw new Error(`Failed fetching Google public JWKs (HTTP ${res.status})`);
  }
  const body = (await res.json()) as { keys?: JsonWebKeyWithKid[] };
  const keys = body.keys || [];
  const cc = res.headers.get("cache-control") || "";
  const match = /max-age=(\d+)/i.exec(cc);
  const ttlSec = match ? Math.min(3600, Math.max(60, Number(match[1]))) : 300;
  jwkCache.set(jwksUrl, { keys, expiresAtMs: now + ttlSec * 1000 });
  return keys;
}

interface JwtPayload {
  iss?: string;
  aud?: string | string[];
  sub?: string;
  exp?: number;
  iat?: number;
  email?: string;
}

async function verifyRs256Jwt(token: string, jwksUrl: string): Promise<JwtPayload> {
  const parts = token.split(".");
  if (parts.length !== 3) throw new Error("Malformed JWT token.");
  const [headerB64, payloadB64, sigB64] = parts;
  const header = JSON.parse(decoder.decode(base64UrlToBytes(headerB64))) as { alg?: string; kid?: string };
  if (header.alg !== "RS256" || !header.kid) {
    throw new Error("Unsupported JWT algorithm or missing kid.");
  }
  const payload = JSON.parse(decoder.decode(base64UrlToBytes(payloadB64))) as JwtPayload;
  const keys = await fetchJwks(jwksUrl);
  const jwk = keys.find((k) => k.kid === header.kid);
  if (!jwk) {
    jwkCache.delete(jwksUrl);
    throw new Error("Matching Google signing key not found.");
  }

  const key = await crypto.subtle.importKey(
    "jwk",
    jwk,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["verify"]
  );
  const signingInput = encoder.encode(`${headerB64}.${payloadB64}`);
  const signature = base64UrlToBytes(sigB64);
  const ok = await crypto.subtle.verify("RSASSA-PKCS1-v1_5", key, toArrayBuffer(signature), signingInput);
  if (!ok) throw new Error("JWT cryptographic signature check failed.");

  const nowSec = Math.floor(Date.now() / 1000);
  if (!payload.exp || payload.exp <= nowSec - 30) {
    throw new Error("Token expired.");
  }
  if (payload.iat && payload.iat > nowSec + 300) {
    throw new Error("Token issued-at timestamp is invalid.");
  }
  return payload;
}

const FIREBASE_AUTH_JWKS_URL =
  "https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com";
const FIREBASE_APPCHECK_JWKS_URL = "https://firebaseappcheck.googleapis.com/v1/jwks";

export async function verifyFirebaseIdToken(
  idToken: string,
  firebaseProjectId: string
): Promise<{ uid: string; email?: string }> {
  const payload = await verifyRs256Jwt(idToken, FIREBASE_AUTH_JWKS_URL);
  const expectedIss = `https://securetoken.google.com/${firebaseProjectId}`;
  if (payload.iss !== expectedIss) {
    throw new Error("Firebase ID token issuer mismatch.");
  }
  if (payload.aud !== firebaseProjectId) {
    throw new Error("Firebase ID token audience mismatch.");
  }
  if (!payload.sub || payload.sub.length > 128) {
    throw new Error("Firebase ID token missing subject UID.");
  }
  return { uid: payload.sub, email: payload.email };
}

export async function verifyFirebaseAppCheckToken(
  appCheckToken: string,
  firebaseProjectNumber: string
): Promise<void> {
  const payload = await verifyRs256Jwt(appCheckToken, FIREBASE_APPCHECK_JWKS_URL);
  const expectedAud = `projects/${firebaseProjectNumber}`;
  const audList = Array.isArray(payload.aud) ? payload.aud : [payload.aud || ""];
  if (!audList.includes(expectedAud)) {
    throw new Error("Firebase App Check audience mismatch.");
  }
}
