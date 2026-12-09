import crypto from "node:crypto";

export interface EncryptedBlob {
  iv: string;
  tag: string;
  ciphertext: string;
  keyVersion: number;
}

function deriveAesKey(masterSecret: string): Buffer {
  return crypto.createHash("sha256").update(masterSecret, "utf8").digest();
}

export function encryptCredentialSecret(plaintext: string, masterSecret: string): EncryptedBlob {
  if (!plaintext) throw new Error("Cannot encrypt empty credential");
  if (!masterSecret || masterSecret.length < 16) {
    throw new Error("CREDENTIAL_ENCRYPTION_KEY is missing or too short");
  }
  const key = deriveAesKey(masterSecret);
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const encrypted = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
  const tag = cipher.getAuthTag();
  return {
    iv: iv.toString("base64"),
    tag: tag.toString("base64"),
    ciphertext: encrypted.toString("base64"),
    keyVersion: 1,
  };
}

export function decryptCredentialSecret(blob: EncryptedBlob, masterSecret: string): string {
  const key = deriveAesKey(masterSecret);
  const iv = Buffer.from(blob.iv, "base64");
  const tag = Buffer.from(blob.tag, "base64");
  const ciphertext = Buffer.from(blob.ciphertext, "base64");
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAuthTag(tag);
  const decrypted = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
  return decrypted.toString("utf8");
}

export function maskApiKey(apiKey: string): string {
  if (apiKey.length <= 8) return "****";
  return `${apiKey.slice(0, 4)}****${apiKey.slice(-4)}`;
}
