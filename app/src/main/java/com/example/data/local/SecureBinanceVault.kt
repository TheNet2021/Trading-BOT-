package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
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
)

class SecureBinanceVault(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private fun getOrCreateSecretKey(): SecretKey {
    val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
    if (existing != null) return existing

    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
      KEY_ALIAS,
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

  fun saveCredentials(
    userId: String,
    apiKey: String,
    apiSecret: String,
    environment: String
  ): Boolean {
    val cleanKey = apiKey.trim()
    val cleanSecret = apiSecret.trim()
    val cleanEnv = if (environment.equals("MAINNET", ignoreCase = true)) "MAINNET" else "TESTNET"
    if (cleanKey.length < 16 || cleanSecret.length < 16) return false

    return runCatching {
      val payload = JSONObject()
        .put("k", cleanKey)
        .put("s", cleanSecret)
        .put("e", cleanEnv)
        .toString()

      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
      val iv = cipher.iv
      val ciphertext = cipher.doFinal(payload.toByteArray(StandardCharsets.UTF_8))
      val encoded = Base64.encodeToString(iv, Base64.NO_WRAP) +
        ":" +
        Base64.encodeToString(ciphertext, Base64.NO_WRAP)

      prefs.edit()
        .putString(entryKey(userId), encoded)
        .apply()
      true
    }.getOrDefault(false)
  }

  fun getCredentials(userId: String): LocalBinanceCredentials? {
    val stored = prefs.getString(entryKey(userId), null)?.trim().orEmpty()
    if (stored.isBlank() || ":" !in stored) return null
    val parts = stored.split(":", limit = 2)
    if (parts.size != 2) return null

    return runCatching {
      val iv = Base64.decode(parts[0], Base64.NO_WRAP)
      val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
      val plain = String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
      val obj = JSONObject(plain)
      val k = obj.optString("k", "").trim()
      val s = obj.optString("s", "").trim()
      val e = if (obj.optString("e", "TESTNET").equals("MAINNET", ignoreCase = true)) "MAINNET" else "TESTNET"
      if (k.length < 16 || s.length < 16) null else LocalBinanceCredentials(k, s, e)
    }.getOrNull()
  }

  fun hasCredentials(userId: String): Boolean = getCredentials(userId) != null

  fun clearCredentials(userId: String) {
    prefs.edit()
      .remove(entryKey(userId))
      .remove(slVerifiedKey(userId))
      .remove(tpVerifiedKey(userId))
      .apply()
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

  private fun entryKey(userId: String): String =
    "enc_creds_${userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")}"

  private fun slVerifiedKey(userId: String): String =
    "diag_sl_verified_${userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")}"

  private fun tpVerifiedKey(userId: String): String =
    "diag_tp_verified_${userId.ifBlank { "default" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")}"

  companion object {
    private const val PREFS_NAME = "nemotrade_secure_binance_vault"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "nemotrade_binance_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
  }
}
