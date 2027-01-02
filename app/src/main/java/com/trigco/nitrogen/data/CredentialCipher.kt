package com.trigco.nitrogen.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * At-rest encryption for OpenVPN secrets in ProfileStore (v0.8.48):
 * the raw .ovpn config (it can contain a private key), payload and
 * passwords are AES-256-GCM encrypted with an Android Keystore key
 * that never leaves the device and is not backed up. Legacy plain
 * values pass through on read and are encrypted on next save.
 */
object CredentialCipher {
    const val PREFIX = "enc:v1:"
    private const val ALIAS = "nitrogen_profile_secrets"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Volatile
    private var cachedKey: SecretKey? = null

    fun encrypt(value: String): String {
        if (value.isEmpty()) return value
        // No PREFIX shortcut: a user secret that literally
        // starts with "enc:v1:" must still be encrypted, or it
        // would be stored plain and decrypt() would eat it.
        // Callers always pass plaintext profile fields.
        repeat(2) {
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key())
                val body = cipher.iv + cipher.doFinal(
                    value.toByteArray(Charsets.UTF_8),
                )
                return PREFIX + Base64.encodeToString(
                    body, Base64.NO_WRAP,
                )
            } catch (_: Exception) {
                // Transient Keystore failure / invalidated
                // cached key: drop cache, one retry.
                cachedKey = null
            }
        }
        // Fail closed: never store a secret in plaintext because
        // the Keystore hiccuped. Callers surface this; the old
        // encrypted value (if any) stays untouched.
        com.trigco.nitrogen.core.AppLog.add(
            "profile",
            "Secure storage unavailable: secret not saved.",
        )
        throw IllegalStateException(
            "Secure storage unavailable — secret not saved.",
        )
    }

    fun decrypt(value: String): String {
        if (!value.startsWith(PREFIX)) return value
        return try {
            val body = Base64.decode(
                value.removePrefix(PREFIX), Base64.NO_WRAP,
            )
            if (body.size <= 12) return ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(128, body.copyOfRange(0, 12)),
            )
            cipher.doFinal(body.copyOfRange(12, body.size))
                .toString(Charsets.UTF_8)
        } catch (_: Exception) {
            cachedKey = null
            // Key invalidated (lock-screen reset / restore on a new
            // device): the secret is gone, the profile shell remains
            // so the user can re-enter credentials.
            ""
        }
    }

    private fun key(): SecretKey {
        cachedKey?.let { return it }
        synchronized(this) {
            cachedKey?.let { return it }
            val loaded = loadOrGenerateKey()
            cachedKey = loaded
            return loaded
        }
    }

    private fun loadOrGenerateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply {
            load(null)
        }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)
            ?.secretKey?.let { return it }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or
                    KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(
                    KeyProperties.ENCRYPTION_PADDING_NONE,
                )
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
