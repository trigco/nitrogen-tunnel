package com.trigco.nitrogen.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Debug
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.IntegrityTokenRequest
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject

/**
 * Client for the server-key service (apk.nitrogen.bond/keyapi).
 *
 * Export: a fresh random 256-bit key encrypts the profile; the key
 * is uploaded with the owner's admin token and never written into
 * the .nit file. Import: this device proves possession of its
 * Keystore EC private key by signing a fresh nonce; the server
 * binds the profile to the first device and returns the profile
 * key wrapped via ephemeral ECDH (different bytes every fetch, so
 * captured traffic cannot be replayed or reused elsewhere).
 *
 * Anti-abuse signals (root/emulator/debugger/hook) are included in
 * the signed fetch request, and a Play Integrity token is attached
 * when available. Sideloaded installs may get limited/no integrity
 * verdict — that is sent honestly as empty and the server policy
 * decides (warn by default, strict when configured).
 *
 * Honest limit: on a fully compromised (rooted) device the
 * authorized user can ultimately extract whatever the app can use.
 * This raises cost, enables detection and revocation; it is not
 * absolute protection.
 */
object ServerKeyClient {
    private const val BASE = "https://apk.nitrogen.bond/keyapi/v1"
    private const val DEVICE_ALIAS = "nitrogen-device-ec"
    private const val WRAP_ALIAS = "nitrogen-key-wrap"
    private const val PREFS = "server_key"
    private const val REVALIDATE_MS = 24L * 3600 * 1000

    class ServerKeyException(message: String) : Exception(message)

    fun newProfileId(): String {
        val raw = ByteArray(18).also { SecureRandom().nextBytes(it) }
        return "np_" + Base64.encodeToString(
            raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun newKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }

    /** Register a fresh profile key with the server (owner admin token). */
    fun register(
        adminToken: String, profileId: String, key: ByteArray,
        expiresAtEpochMs: Long, boundHwid: String = "",
    ) {
        val body = JSONObject()
            .put("profileId", profileId)
            .put("key", b64(key))
            .put("expiresAtEpochMs", expiresAtEpochMs)
            .put("boundHwid", Hwid.normalize(boundHwid).orEmpty())
        val (code, resp) = post("$BASE/profiles", body, adminToken)
        if (code != 200) throw ServerKeyException(
            resp.optString("error", "Server registration failed ($code)."))
    }

    /**
     * Fetch (or revalidate) the profile key. Returns the raw key;
     * caller must wipe it after decrypting. Throws with a
     * user-readable message on revoked/expired/other-device.
     */
    suspend fun fetchKey(context: Context, profileId: String): ByteArray {
        val nonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val nonceB64 = b64(nonce)
        val timestamp = System.currentTimeMillis()
        val signals = collectSignals(context)
        // HWID inside the signed message (v0.8.14): server enforces
        // HWID binding and it cannot be swapped in transit.
        val hwid = DeviceHwid.current(context)
        val message = "nitrogen-fetch|$profileId|$nonceB64|$timestamp|$signals|$hwid"
        val signature = sign(message.toByteArray(Charsets.UTF_8))
        val integrity = integrityToken(context, profileId, nonce)
        val body = JSONObject()
            .put("profileId", profileId)
            .put("devicePub", b64(devicePublicKey().encoded))
            .put("nonce", nonceB64)
            .put("timestamp", timestamp)
            .put("signature", b64(signature))
            .put("signals", signals)
            .put("integrityToken", integrity)
            .put("hwid", hwid)
        val (code, resp) = post("$BASE/fetch", body, null)
        if (code != 200) throw ServerKeyException(
            when (resp.optString("error")) {
                "profile revoked" -> "This profile was revoked by its owner."
                "profile expired" -> "This profile expired (server time)."
                "profile is bound to another device" ->
                    "This profile is bound to another device and cannot be used here."
                "hwid mismatch" ->
                    "This profile is bound to a different device (HWID mismatch) " +
                        "and cannot be used here."
                "unknown profile" -> "Server does not know this profile."
                else -> resp.optString("error", "Key fetch failed ($code).")
            })
        val serverPub = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(Base64.decode(resp.getString("serverPub"), Base64.DEFAULT)))
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(devicePrivateKey())
        agreement.doPhase(serverPub, true)
        val shared = agreement.generateSecret()
        val wrapKey = hkdf(shared, nonce, "nitrogen-wrap|$profileId".toByteArray(), 32)
        shared.fill(0)
        val wrapped = Base64.decode(resp.getString("wrappedKey"), Base64.DEFAULT)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(wrapKey, "AES"),
            GCMParameterSpec(128, wrapped.copyOfRange(0, 12)))
        cipher.updateAAD(profileId.toByteArray(Charsets.UTF_8))
        val key = cipher.doFinal(wrapped.copyOfRange(12, wrapped.size))
        wrapKey.fill(0)
        cacheKey(context, profileId, key)
        return key
    }

    /** Cached key for offline use, or null. Keystore-wrapped at rest. */
    fun cachedKey(context: Context, profileId: String): ByteArray? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString("key_$profileId", null) ?: return null
        return try {
            val bytes = Base64.decode(raw, Base64.DEFAULT)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrapKey(),
                GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.doFinal(bytes.copyOfRange(12, bytes.size))
        } catch (_: Exception) {
            null
        }
    }

    fun needsRevalidation(context: Context, profileId: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong("validated_$profileId", 0L)
        return System.currentTimeMillis() - last > REVALIDATE_MS
    }

    fun clearCached(context: Context, profileId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("key_$profileId").remove("validated_$profileId").apply()
    }

    // Admin token storage (Keystore-wrapped, never in repo/profile).
    fun saveAdminToken(context: Context, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val ct = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("admin_token", b64(cipher.iv + ct)).apply()
    }

    fun adminToken(context: Context): String {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("admin_token", null) ?: return ""
        return try {
            val bytes = Base64.decode(raw, Base64.DEFAULT)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrapKey(),
                GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }

    private fun cacheKey(context: Context, profileId: String, key: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val ct = cipher.doFinal(key)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("key_$profileId", b64(cipher.iv + ct))
            .putLong("validated_$profileId", System.currentTimeMillis())
            .apply()
    }

    private fun wrapKey(): javax.crypto.SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(WRAP_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = javax.crypto.KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(
            WRAP_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return gen.generateKey()
    }

    private fun deviceKeyPair(): Pair<PrivateKey, PublicKey> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(DEVICE_ALIAS, null) as? KeyStore.PrivateKeyEntry)?.let {
            return it.privateKey to it.certificate.publicKey
        }
        val gen = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        val purposes = if (Build.VERSION.SDK_INT >= 31) {
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_AGREE_KEY
        } else {
            KeyProperties.PURPOSE_SIGN
        }
        gen.initialize(KeyGenParameterSpec.Builder(DEVICE_ALIAS, purposes)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build())
        val pair = gen.generateKeyPair()
        return pair.private to pair.public
    }

    private fun devicePrivateKey(): PrivateKey = deviceKeyPair().first
    private fun devicePublicKey(): PublicKey = deviceKeyPair().second

    private fun sign(data: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(devicePrivateKey())
        sig.update(data)
        return sig.sign()
    }

    /** Root / emulator / debugger / hook signals, sent signed. */
    fun collectSignals(context: Context): String {
        val flags = mutableListOf<String>()
        val suPaths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/data/adb/magisk", "/data/adb/ksu", "/data/adb/ap")
        if (suPaths.any { File(it).exists() } ||
            Build.TAGS?.contains("test-keys") == true) flags += "root"
        val fp = (Build.FINGERPRINT + Build.MODEL + Build.HARDWARE).lowercase()
        if (listOf("emulator", "generic", "sdk_gphone", "goldfish", "ranchu")
                .any { fp.contains(it) }) flags += "emulator"
        if (Debug.isDebuggerConnected() ||
            context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
            flags += "debug"
        if (File("/data/local/tmp/frida-server").exists() ||
            File("/proc/self/maps").let {
                it.exists() && it.readText().contains("frida", ignoreCase = true)
            }) flags += "hook"
        return if (flags.isEmpty()) "clean" else flags.joinToString(",")
    }

    private suspend fun integrityToken(
        context: Context, profileId: String, nonce: ByteArray,
    ): String = suspendCancellableCoroutine { cont ->
        try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$profileId|".toByteArray() + nonce)
            val nonceB64 = Base64.encodeToString(
                digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            IntegrityManagerFactory.create(context)
                .requestIntegrityToken(
                    IntegrityTokenRequest.builder().setNonce(nonceB64).build())
                .addOnSuccessListener { if (cont.isActive) cont.resume(it.token()) }
                .addOnFailureListener { if (cont.isActive) cont.resume("") }
        } catch (_: Exception) {
            if (cont.isActive) cont.resume("")
        }
    }

    private fun post(url: String, body: JSONObject, bearer: String?): Pair<Int, JSONObject> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15_000
        conn.readTimeout = 15_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        if (!bearer.isNullOrEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer $bearer")
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText().orEmpty()
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            JSONObject().put("error", "Server unreachable or bad response.")
        }
        return code to json
    }

    private fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        fun hmac(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data)
        }
        val prk = hmac(salt, secret)
        var out = ByteArray(0)
        var t = ByteArray(0)
        var i = 1
        while (out.size < length) {
            t = hmac(prk, t + info + byteArrayOf(i.toByte()))
            out += t
            i++
        }
        return out.copyOf(length)
    }

    private fun b64(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP)
}
