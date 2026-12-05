package com.example.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Strictly on-device hardware-backed secret vault using Android Keystore (AES-256-GCM).
 * Stores encrypted API keys, GitHub PATs, Slack tokens, MCP auth headers, Google Workspace tokens,
 * and salted SHA-256 local Vault Lock PIN hashes.
 */
class SecretVault(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val secretCache = LinkedHashMap<String, String>()

    @Synchronized
    fun putSecret(ref: String, plaintext: String) {
        val trimmed = plaintext.trim()
        if (trimmed.isEmpty()) {
            deleteSecret(ref)
            return
        }
        val encrypted = encrypt(trimmed)
        prefs.edit().putString(SECRET_PREFIX + ref, encrypted).apply()
        secretCache[ref] = trimmed
    }

    @Synchronized
    fun getSecret(ref: String): String {
        if (ref.isBlank()) return ""
        secretCache[ref]?.let { return it }
        val stored = prefs.getString(SECRET_PREFIX + ref, null) ?: return ""
        val decrypted = runCatching { decrypt(stored) }.getOrDefault("")
        if (decrypted.isNotEmpty()) {
            secretCache[ref] = decrypted
        }
        return decrypted
    }

    @Synchronized
    fun hasSecret(ref: String): Boolean {
        if (ref.isBlank()) return false
        return prefs.contains(SECRET_PREFIX + ref) && getSecret(ref).isNotBlank()
    }

    @Synchronized
    fun deleteSecret(ref: String) {
        prefs.edit().remove(SECRET_PREFIX + ref).apply()
        secretCache.remove(ref)
    }

    @Synchronized
    fun clearAllSecrets() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(SECRET_PREFIX) }.forEach { editor.remove(it) }
        editor.apply()
        secretCache.clear()
    }

    /**
     * Masks any currently cached or stored secrets so they never leak into audit logs or exports.
     */
    @Synchronized
    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var safe = text
        val allRefs = prefs.all.keys
            .filter { it.startsWith(SECRET_PREFIX) }
            .map { it.removePrefix(SECRET_PREFIX) }
        for (ref in allRefs) {
            val secret = getSecret(ref)
            if (secret.length >= 6 && safe.contains(secret)) {
                safe = safe.replace(secret, "[REDACTED_SECRET]")
            }
        }
        return safe
    }

    // --- Local Vault Lock (Salted SHA-256 PIN + Biometric Preference) ---

    fun isLockEnabled(): Boolean = prefs.getBoolean(KEY_LOCK_ENABLED, false)

    fun setLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOCK_ENABLED, enabled).apply()
    }

    fun isBiometricEnabled(): Boolean = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false)

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
    }

    fun hasPin(): Boolean = !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = hashPin(pin, salt)
        prefs.edit()
            .putString(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putBoolean(KEY_LOCK_ENABLED, true)
            .apply()
    }

    fun verifyPin(pin: String): Boolean {
        val saltB64 = prefs.getString(KEY_PIN_SALT, null) ?: return false
        val hashB64 = prefs.getString(KEY_PIN_HASH, null) ?: return false
        val salt = Base64.decode(saltB64, Base64.NO_WRAP)
        val expected = Base64.decode(hashB64, Base64.NO_WRAP)
        val candidate = hashPin(pin, salt)
        return MessageDigest.isEqual(expected, candidate)
    }

    fun clearPin() {
        prefs.edit()
            .remove(KEY_PIN_SALT)
            .remove(KEY_PIN_HASH)
            .putBoolean(KEY_LOCK_ENABLED, false)
            .putBoolean(KEY_BIOMETRIC_ENABLED, false)
            .apply()
    }

    private fun hashPin(pin: String, salt: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.update(pin.toByteArray(Charsets.UTF_8))
        var result = digest.digest()
        // Key stretching iterations for local PIN hardening
        repeat(1000) {
            digest.reset()
            digest.update(salt)
            digest.update(result)
            result = digest.digest()
        }
        return result
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size <= GCM_IV_LENGTH) return ""
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        val plaintext = cipher.doFinal(ciphertext)
        return String(plaintext, Charsets.UTF_8)
    }

    companion object {
        private const val PREFS_NAME = "devpilot_vault_cipher"
        private const val SECRET_PREFIX = "sec_"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "devpilot_master_vault_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128

        private const val KEY_LOCK_ENABLED = "vault_lock_enabled"
        private const val KEY_BIOMETRIC_ENABLED = "vault_biometric_enabled"
        private const val KEY_PIN_SALT = "vault_pin_salt"
        private const val KEY_PIN_HASH = "vault_pin_hash"

        const val REF_GITHUB_PAT = "integration_github_pat"
        const val REF_SLACK_TOKEN = "integration_slack_token"
        const val REF_SLACK_WEBHOOK = "integration_slack_webhook"
        const val REF_GOOGLE_TOKEN = "integration_google_workspace_token"
    }
}
