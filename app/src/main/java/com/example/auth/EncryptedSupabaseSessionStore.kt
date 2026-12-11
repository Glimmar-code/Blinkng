package com.example.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the active Supabase JWT pair with an Android Keystore AES-GCM key.
 * Legacy plaintext preferences are migrated on initialization and removed only
 * after the encrypted replacement has been committed successfully.
 */
internal object EncryptedSupabaseSessionStore {
    private const val TAG = "EncryptedSupabaseSession"
    private const val PREFS = "blink_supabase_session"
    private const val LEGACY_ACCESS = "access_token"
    private const val LEGACY_REFRESH = "refresh_token"
    private const val ACCESS = "access_token_enc"
    private const val REFRESH = "refresh_token_enc"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "blink_supabase_session_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val VERSION_PREFIX = "v1:"

    @Synchronized
    fun migrate(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val legacyAccess = prefs.getString(LEGACY_ACCESS, null)
        val legacyRefresh = prefs.getString(LEGACY_REFRESH, null)
        if (legacyAccess.isNullOrBlank() && legacyRefresh.isNullOrBlank()) return
        try {
            val editor = prefs.edit()
            if (!legacyAccess.isNullOrBlank() && prefs.getString(ACCESS, null).isNullOrBlank()) {
                editor.putString(ACCESS, encrypt(legacyAccess))
            }
            if (!legacyRefresh.isNullOrBlank() && prefs.getString(REFRESH, null).isNullOrBlank()) {
                editor.putString(REFRESH, encrypt(legacyRefresh))
            }
            // commit() ensures ciphertext is durable before deleting the legacy values.
            if (editor.commit()) {
                prefs.edit().remove(LEGACY_ACCESS).remove(LEGACY_REFRESH).commit()
            } else {
                Log.e(TAG, "Unable to commit encrypted session migration; legacy values retained")
            }
        } catch (error: Exception) {
            // Keep legacy values if migration cannot complete, avoiding an accidental logout.
            Log.e(TAG, "Encrypted session migration failed; legacy values retained", error)
        }
    }

    @Synchronized
    fun save(context: Context, accessToken: String?, refreshToken: String?) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (!accessToken.isNullOrBlank()) editor.putString(ACCESS, encrypt(accessToken))
        if (!refreshToken.isNullOrBlank()) editor.putString(REFRESH, encrypt(refreshToken))
        check(editor.commit()) { "Unable to persist encrypted Supabase session" }
        prefs.edit().remove(LEGACY_ACCESS).remove(LEGACY_REFRESH).commit()
    }

    @Synchronized
    fun replace(context: Context, accessToken: String?, refreshToken: String?) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().clear()
        if (!accessToken.isNullOrBlank()) editor.putString(ACCESS, encrypt(accessToken))
        if (!refreshToken.isNullOrBlank()) editor.putString(REFRESH, encrypt(refreshToken))
        check(editor.commit()) { "Unable to replace encrypted Supabase session" }
    }

    @Synchronized
    fun accessToken(context: Context): String? = read(context, ACCESS, LEGACY_ACCESS)

    @Synchronized
    fun refreshToken(context: Context): String? = read(context, REFRESH, LEGACY_REFRESH)

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun read(context: Context, encryptedKey: String, legacyKey: String): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = prefs.getString(encryptedKey, null)
        if (!encrypted.isNullOrBlank()) {
            return try {
                decrypt(encrypted)
            } catch (error: Exception) {
                Log.e(TAG, "Unable to decrypt active Supabase session", error)
                null
            }
        }
        // Transitional fallback is needed only if migration was interrupted.
        return prefs.getString(legacyKey, null)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val payload = cipher.iv + cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        return VERSION_PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        require(value.startsWith(VERSION_PREFIX)) { "Unsupported encrypted token format" }
        val payload = Base64.decode(value.removePrefix(VERSION_PREFIX), Base64.NO_WRAP)
        require(payload.size > 12) { "Invalid encrypted token payload" }
        val iv = payload.copyOfRange(0, 12)
        val ciphertext = payload.copyOfRange(12, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }
}
