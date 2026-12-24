package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.data.remote.BinanceEnvironment
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class LocalBinanceCredentials(
  val apiKey: String,
  val apiSecret: String,
  val environment: String
) {
  /** Masked form for display: first 4 + last 4, never the full key. */
  val maskedApiKey: String
    get() = if (apiKey.length <= 8) "****" else "${apiKey.take(4)}****${apiKey.takeLast(4)}"
}

/**
 * Encrypted on-device Binance credential vault (AES-256-GCM, Android Keystore).
 *
 * Credentials are stored PER ENVIRONMENT in separate slots
 * (`enc_creds_<uid>_MAINNET` / `enc_creds_<uid>_TESTNET`), each encrypted with
 * its own Keystore alias and bound to `uid + environment` via GCM AAD, so a
 * Testnet key can never overwrite, be read as, or be decrypted in place of a
 * Mainnet key. The legacy single slot (`enc_creds_<uid>`) is migrated into the
 * slot of the environment recorded inside it on first read.
 */
class SecureBinanceVault(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private fun aliasFor(env: BinanceEnvironment): String =
    if (env == BinanceEnvironment.TESTNET) KEY_ALIAS_TESTNET else KEY_ALIAS

  private fun getOrCreateSecretKey(env: BinanceEnvironment): SecretKey {
    val alias = aliasFor(env)
    val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = ks.getKey(alias, null) as? SecretKey
    if (existing != null) return existing

    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
      alias,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .setRandomizedEncryptionRequired(true)
      .build()
    generator.init(spec)
    return generator.generateKey()
  }

  private fun aadFor(userId: String, env: BinanceEnvironment): ByteArray =
    "nemotrade|${safeUid(userId)}|${env.name}".toByteArray(StandardCharsets.UTF_8)

  /**
   * Saves credentials into the slot of their own environment only.
   * Returns false for an unknown environment or implausibly short key/secret;
   * an unknown environment is never silently stored as TESTNET.
   */
  fun saveCredentials(
    userId: String,
    apiKey: String,
    apiSecret: String,
    environment: String
  ): Boolean {
    val env = BinanceEnvironment.parseStrict(environment) ?: return false
    return saveCredentials(userId, apiKey, apiSecret, env)
  }

  fun saveCredentials(
    userId: String,
    apiKey: String,
    apiSecret: String,
    env: BinanceEnvironment
  ): Boolean {
    val cleanKey = apiKey.trim()
    val cleanSecret = apiSecret.trim()
    if (cleanKey.length < 16 || cleanSecret.length < 16) return false

    return runCatching {
      val payload = JSONObject()
        .put("k", cleanKey)
        .put("s", cleanSecret)
        .put("e", env.name)
        .toString()

      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey(env))
      cipher.updateAAD(aadFor(userId, env))
      val iv = cipher.iv
      val ciphertext = cipher.doFinal(payload.toByteArray(StandardCharsets.UTF_8))
      val encoded = Base64.encodeToString(iv, Base64.NO_WRAP) +
        ":" +
        Base64.encodeToString(ciphertext, Base64.NO_WRAP)

      prefs.edit()
        .putString(entryKey(userId, env), encoded)
        .commit()
      true
    }.getOrDefault(false)
  }

  /** Credentials of exactly [env]'s slot, or null. Never falls back to the other environment. */
  fun getCredentials(userId: String, env: BinanceEnvironment): LocalBinanceCredentials? {
    migrateLegacySlotIfNeeded(userId)
    val stored = prefs.getString(entryKey(userId, env), null)?.trim().orEmpty()
    if (stored.isBlank() || ":" !in stored) return null
    val parts = stored.split(":", limit = 2)
    if (parts.size != 2) return null

    return runCatching {
      val iv = Base64.decode(parts[0], Base64.NO_WRAP)
      val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(env), GCMParameterSpec(128, iv))
      cipher.updateAAD(aadFor(userId, env))
      val plain = String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
      val obj = JSONObject(plain)
      val k = obj.optString("k", "").trim()
      val s = obj.optString("s", "").trim()
      // The environment recorded inside must match the slot it was read from;
      // anything else (including unknown values) is rejected, not guessed.
      val recorded = BinanceEnvironment.parseStrict(obj.optString("e", ""))
      if (k.length < 16 || s.length < 16 || recorded != env) {
        null
      } else {
        LocalBinanceCredentials(k, s, env.name)
      }
    }.getOrNull()
  }

  /**
   * Legacy single-slot read for the main (non-Quick) flows: prefers the
   * MAINNET slot, then TESTNET, preserving the old behaviour for installs
   * that only ever stored one key. Environment-specific callers (Quick
   * Trading) must use [getCredentials] with an explicit environment.
   */
  fun getCredentials(userId: String): LocalBinanceCredentials? =
    getCredentials(userId, BinanceEnvironment.MAINNET)
      ?: getCredentials(userId, BinanceEnvironment.TESTNET)

  fun hasCredentials(userId: String, env: BinanceEnvironment): Boolean =
    getCredentials(userId, env) != null

  fun hasCredentials(userId: String): Boolean = getCredentials(userId) != null

  /**
   * Deletes only [env]'s slot; the other environment's key is untouched.
   * Synchronous commit + verified absence, so Revoke can never report success
   * while the key is still stored. Legacy migration runs first and the legacy
   * slot is removed too, otherwise a pre-multi-slot copy could be migrated
   * back into the just-revoked slot on the next read (keys "coming back").
   */
  fun clearCredentials(userId: String, env: BinanceEnvironment): Boolean {
    migrateLegacySlotIfNeeded(userId)
    val editor = prefs.edit()
      .remove(entryKey(userId, env))
      .remove(legacyEntryKey(userId))
    if (env == BinanceEnvironment.MAINNET) {
      editor.remove(slVerifiedKey(userId)).remove(tpVerifiedKey(userId))
    }
    val committed = editor.commit()
    return committed && !prefs.contains(entryKey(userId, env)) &&
      getCredentials(userId, env) == null
  }

  /** Deletes every environment slot (explicit "revoke all keys"). */
  fun clearCredentials(userId: String) {
    prefs.edit()
      .remove(entryKey(userId, BinanceEnvironment.MAINNET))
      .remove(entryKey(userId, BinanceEnvironment.TESTNET))
      .remove(legacyEntryKey(userId))
      .remove(slVerifiedKey(userId))
      .remove(tpVerifiedKey(userId))
      .commit()
  }

  /**
   * Moves a pre-multi-slot credential (`enc_creds_<uid>`, encrypted with the
   * original alias and no AAD) into the slot of the environment recorded
   * inside it. If that slot already holds a key, the legacy copy is dropped
   * rather than overwriting the newer slot.
   */
  private fun migrateLegacySlotIfNeeded(userId: String) {
    val legacyKey = legacyEntryKey(userId)
    val stored = prefs.getString(legacyKey, null)?.trim().orEmpty()
    if (stored.isBlank() || ":" !in stored) return
    val parts = stored.split(":", limit = 2)
    if (parts.size != 2) {
      prefs.edit().remove(legacyKey).apply()
      return
    }
    val legacy = runCatching {
      val iv = Base64.decode(parts[0], Base64.NO_WRAP)
      val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(
        Cipher.DECRYPT_MODE,
        getOrCreateSecretKey(BinanceEnvironment.MAINNET),
        GCMParameterSpec(128, iv)
      )
      val plain = String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
      val obj = JSONObject(plain)
      val k = obj.optString("k", "").trim()
      val s = obj.optString("s", "").trim()
      val env = BinanceEnvironment.parseStrict(obj.optString("e", ""))
      if (k.length < 16 || s.length < 16 || env == null) null
      else LocalBinanceCredentials(k, s, env.name)
    }.getOrNull()

    if (legacy == null) {
      // Unreadable or unknown-environment legacy blob: remove it so it can
      // never be misread later. The user simply reconnects their key.
      prefs.edit().remove(legacyKey).apply()
      return
    }
    val env = BinanceEnvironment.requireStrict(legacy.environment)
    val slotOccupied = !prefs.getString(entryKey(userId, env), null).isNullOrBlank()
    if (!slotOccupied) {
      saveCredentials(userId, legacy.apiKey, legacy.apiSecret, env)
    }
    prefs.edit().remove(legacyKey).apply()
  }

  fun recordBracketVerification(userId: String, slVerified: Boolean, tpVerified: Boolean, nowMs: Long = System.currentTimeMillis()) {
    if (!slVerified && !tpVerified) return
    val editor = prefs.edit()
    if (slVerified) editor.putLong(slVerifiedKey(userId), nowMs)
    if (tpVerified) editor.putLong(tpVerifiedKey(userId), nowMs)
    editor.apply()
  }

  fun lastVerifiedSlAtMs(userId: String): Long = prefs.getLong(slVerifiedKey(userId), 0L)

  fun lastVerifiedTpAtMs(userId: String): Long = prefs.getLong(tpVerifiedKey(userId), 0L)

  private fun safeUid(userId: String): String =
    userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")

  private fun entryKey(userId: String, env: BinanceEnvironment): String =
    "enc_creds_${safeUid(userId)}_${env.name}"

  private fun legacyEntryKey(userId: String): String =
    "enc_creds_${safeUid(userId)}"

  private fun slVerifiedKey(userId: String): String =
    "diag_sl_verified_${safeUid(userId)}"

  private fun tpVerifiedKey(userId: String): String =
    "diag_tp_verified_${safeUid(userId)}"

  companion object {
    private const val PREFS_NAME = "nemotrade_secure_binance_vault"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "nemotrade_binance_aes_v1"
    private const val KEY_ALIAS_TESTNET = "nemotrade_binance_aes_testnet_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    /** Slot key shape, exposed for unit tests of slot separation. */
    fun slotKeyFor(userId: String, env: BinanceEnvironment): String =
      "enc_creds_${userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")}_${env.name}"
  }
}
