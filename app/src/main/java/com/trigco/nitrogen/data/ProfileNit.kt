package com.trigco.nitrogen.data

import com.trigco.nitrogen.model.MTU_OPTIONS
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * `.nit` profile file format (version 1).
 *
 * A `.nit` file is UTF-8 JSON with a small header. Three kinds:
 *
 *  - `plain`: the profile object is readable JSON. Anyone with the
 *    file can read domain / resolvers / record types / key.
 *  - `locked-appkey`: profile JSON encrypted with AES-256-GCM under
 *    an app-derived key. Importing hides every field in the UI and
 *    the profile cannot be edited or re-exported unlocked. This is
 *    *info-hiding, not DRM*: the key ships inside the app, so a
 *    determined person with the APK can decrypt the file.
 *  - `locked-password`: same, but the AES key is derived from a
 *    user password with PBKDF2-HMAC-SHA256 (salt + iteration count
 *    in the header). Import asks for the password; a wrong password
 *    fails GCM authentication and is rejected. After import the
 *    profile stays locked/hidden exactly like `locked-appkey`.
 *
 * Header fields: `format` ("nitrogen-profile"), `formatVersion` (1),
 * `kind`, plus for locked files `cipher` ("AES-256-GCM"), `iv`
 * (base64, 12 bytes), `ciphertext` (base64) and for password files
 * `kdf`, `kdfIterations`, `salt` (base64, 16 bytes). The GCM
 * additional authenticated data binds format+version+kind, so
 * editing the header (e.g. flipping the kind) fails decryption.
 *
 * The profile object (plain, or the decrypted payload) is:
 * name, domain, publicKey, resolver, resolvers[{name,address,custom}],
 * selectedResolvers[], transport, mode, recordTypes[],
 * favoriteRecordTypes[], mtu.
 *
 * Pure JVM (no Android / org.json) so it is unit-testable on the
 * host. The tiny JSON reader/writer below only handles the shapes
 * this format produces, but parses general JSON values.
 */
object ProfileNit {
    const val FORMAT = "nitrogen-profile"
    const val FORMAT_VERSION = 3
    const val MIN_FORMAT_VERSION = 1
    const val MAX_FILE_BYTES = 1024 * 1024

    private const val KIND_PLAIN = "plain"
    private const val KIND_LOCKED_APPKEY = "locked-appkey"
    private const val KIND_LOCKED_PASSWORD = "locked-password"
    private const val KIND_LOCKED_SERVER = "locked-server"

    private const val PBKDF2_ITERATIONS = 600_000
    private const val SALT_BYTES = 32
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    class NitException(message: String) : Exception(message)

    /** Thrown when a locked-password file is decoded without a password. */
    class PasswordRequiredException :
        Exception("This locked profile needs a password to import.")

    /** Thrown when the supplied password does not decrypt the file. */
    class WrongPasswordException :
        Exception("Wrong password for this locked profile.")

    class ServerKeyRequiredException(val profileId: String, val note: String, val expiresAtEpochMs: Long) :
        Exception("This profile is server-locked. Internet is needed to fetch its key.")
    class ExpiredException(val note: String, val expiresAtEpochMs: Long) :
        Exception("This profile expired on " +
            java.time.Instant.ofEpochMilli(expiresAtEpochMs).toString() + ".")
    data class Meta(val kind: Kind, val note: String, val expiresAtEpochMs: Long, val profileId: String = "")
    fun peekMeta(bytes: ByteArray): Meta {
        val h = parseHeader(bytes)
        return Meta(peekKind(bytes), h.str("note").orEmpty(),
            (h["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L,
            h.str("profileId").orEmpty())
    }

    enum class Kind { PLAIN, LOCKED_APPKEY, LOCKED_PASSWORD, LOCKED_SERVER }

    /** Header info readable without decrypting (for import prompts). */
    fun peekKind(bytes: ByteArray): Kind {
        val header = parseHeader(bytes)
        return when (header.str("kind")) {
            KIND_PLAIN -> Kind.PLAIN
            KIND_LOCKED_APPKEY -> Kind.LOCKED_APPKEY
            KIND_LOCKED_PASSWORD -> Kind.LOCKED_PASSWORD
            KIND_LOCKED_SERVER -> Kind.LOCKED_SERVER
            else -> throw NitException("Unknown .nit profile kind.")
        }
    }

    /**
     * Encodes [profile]. [locked]=false writes a plain readable file
     * and is refused for an already-locked profile (a locked profile
     * can never be re-exported unlocked). [locked]=true with a null /
     * blank [password] uses the app key; with a password it derives
     * the key from the password.
     */
    fun encode(
        profile: TunnelProfile,
        locked: Boolean,
        password: String? = null,
        note: String = profile.note,
        expiresAtEpochMs: Long = profile.expiresAtEpochMs,
    ): ByteArray {
        val effective = profile.copy(note = note, expiresAtEpochMs = expiresAtEpochMs)
        if (!locked && profile.locked) {
            throw NitException(
                "A locked profile cannot be exported unlocked.",
            )
        }
        val payload = profileToJson(effective)
        if (!locked) {
            return NitJson.write(
                linkedMapOf(
                    "format" to FORMAT,
                    "formatVersion" to FORMAT_VERSION,
                    "kind" to KIND_PLAIN,
                    "note" to note,
                    "expiresAtEpochMs" to expiresAtEpochMs,
                    "profile" to payload,
                ),
                pretty = true,
            ).toByteArray(Charsets.UTF_8)
        }
        val plainBytes = NitJson.write(payload).toByteArray(Charsets.UTF_8)
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        return if (password.isNullOrEmpty()) {
            val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
            val ciphertext = aesGcmEncrypt(
                appKey(salt, PBKDF2_ITERATIONS), iv,
                aad(KIND_LOCKED_APPKEY, note, expiresAtEpochMs), plainBytes,
            )
            NitJson.write(
                linkedMapOf(
                    "format" to FORMAT,
                    "formatVersion" to FORMAT_VERSION,
                    "kind" to KIND_LOCKED_APPKEY,
                    "cipher" to "AES-256-GCM",
                    "kdf" to "PBKDF2WithHmacSHA256",
                    "kdfIterations" to PBKDF2_ITERATIONS,
                    "salt" to b64(salt),
                    "note" to note,
                    "expiresAtEpochMs" to expiresAtEpochMs,
                    "iv" to b64(iv),
                    "ciphertext" to b64(ciphertext),
                ),
                pretty = true,
            ).toByteArray(Charsets.UTF_8)
        } else {
            val salt = ByteArray(SALT_BYTES).also {
                SecureRandom().nextBytes(it)
            }
            val key = passwordKey(password, salt, PBKDF2_ITERATIONS)
            val ciphertext = aesGcmEncrypt(
                key, iv, aad(KIND_LOCKED_PASSWORD, note, expiresAtEpochMs), plainBytes,
            )
            NitJson.write(
                linkedMapOf(
                    "format" to FORMAT,
                    "formatVersion" to FORMAT_VERSION,
                    "kind" to KIND_LOCKED_PASSWORD,
                    "cipher" to "AES-256-GCM",
                    "kdf" to "PBKDF2WithHmacSHA256",
                    "kdfIterations" to PBKDF2_ITERATIONS,
                    "salt" to b64(salt),
                    "note" to note,
                    "expiresAtEpochMs" to expiresAtEpochMs,
                    "iv" to b64(iv),
                    "ciphertext" to b64(ciphertext),
                ),
                pretty = true,
            ).toByteArray(Charsets.UTF_8)
        }
    }

    /**
     * Decodes a `.nit` file. Locked files return a profile with
     * [TunnelProfile.locked] = true and a generic display name, so
     * nothing about the original profile leaks into the UI.
     * @throws PasswordRequiredException if a password is needed
     * @throws WrongPasswordException if the password is wrong
     * @throws NitException on malformed / tampered / invalid files
     */
    fun decode(bytes: ByteArray, password: String? = null): TunnelProfile {
        val header = parseHeader(bytes)
        val version = (header["formatVersion"] as? Number)?.toInt() ?: 1
        val note = header.str("note").orEmpty()
        val expiry = (header["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L
        val decoded = when (val kind = header.str("kind")) {
            KIND_PLAIN -> {
                val profileObj = header["profile"] as? Map<*, *>
                    ?: throw NitException("Plain .nit file has no profile.")
                profileFromJson(profileObj).copy(locked = false)
            }
            KIND_LOCKED_APPKEY -> {
                val key = if (version >= 2) {
                    val salt = header.b64Field("salt")
                    val iter = (header["kdfIterations"] as? Number)?.toInt()
                        ?.takeIf { it in 10_000..2_000_000 }
                        ?: throw NitException("Invalid KDF parameters in .nit file.")
                    appKey(salt, iter)
                } else appKeyV1()
                val plain = decryptLocked(header, kind, key, version, note, expiry)
                lockedProfile(plain)
            }
            KIND_LOCKED_PASSWORD -> {
                if (password.isNullOrEmpty()) throw PasswordRequiredException()
                val salt = header.b64Field("salt")
                val iterations = (header["kdfIterations"] as? Number)
                    ?.toInt()?.takeIf { it in 10_000..2_000_000 }
                    ?: throw NitException("Invalid KDF parameters in .nit file.")
                val key = passwordKey(password, salt, iterations)
                val plain = try {
                    decryptLocked(header, kind, key, version, note, expiry)
                } catch (_: AEADBadTagException) {
                    throw WrongPasswordException()
                }
                lockedProfile(plain)
            }
            KIND_LOCKED_SERVER -> throw ServerKeyRequiredException(
                header.str("profileId").orEmpty(), note, expiry)
            else -> throw NitException("Unknown .nit profile kind.")
        }
        val result = decoded.copy(
            note = note.ifEmpty { decoded.note },
            expiresAtEpochMs = if (expiry > 0) expiry else decoded.expiresAtEpochMs,
        )
        if (result.isExpired()) throw ExpiredException(result.note, result.expiresAtEpochMs)
        return result
    }

    /**
     * Server-locked export: [key] is a fresh random 256-bit key that
     * the caller uploads to the key service; the file itself holds
     * only [profileId] + ciphertext + note/expiry, no key material.
     */
    fun encodeServer(
        profile: TunnelProfile, profileId: String, key: ByteArray,
        note: String = profile.note,
        expiresAtEpochMs: Long = profile.expiresAtEpochMs,
    ): ByteArray {
        require(key.size == 32) { "server key must be 32 bytes" }
        val effective = profile.copy(note = note, expiresAtEpochMs = expiresAtEpochMs)
        val plainBytes = NitJson.write(profileToJson(effective)).toByteArray(Charsets.UTF_8)
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val ciphertext = aesGcmEncrypt(
            SecretKeySpec(key, "AES"), iv,
            aad(KIND_LOCKED_SERVER, note, expiresAtEpochMs) +
                "|$profileId".toByteArray(Charsets.UTF_8), plainBytes)
        return NitJson.write(linkedMapOf(
            "format" to FORMAT, "formatVersion" to FORMAT_VERSION,
            "kind" to KIND_LOCKED_SERVER, "cipher" to "AES-256-GCM",
            "profileId" to profileId, "salt" to b64(salt),
            "note" to note, "expiresAtEpochMs" to expiresAtEpochMs,
            "iv" to b64(iv), "ciphertext" to b64(ciphertext),
        ), pretty = true).toByteArray(Charsets.UTF_8)
    }

    /** Decrypt a server-locked file with the key fetched from the server. */
    fun decodeServer(bytes: ByteArray, key: ByteArray): TunnelProfile {
        val header = parseHeader(bytes)
        if (header.str("kind") != KIND_LOCKED_SERVER)
            throw NitException("Not a server-locked profile.")
        val note = header.str("note").orEmpty()
        val expiry = (header["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L
        val profileId = header.str("profileId").orEmpty()
        val iv = header.b64Field("iv"); val ct = header.b64Field("ciphertext")
        val plain = try {
            aesGcmDecrypt(SecretKeySpec(key, "AES"), iv,
                aad(KIND_LOCKED_SERVER, note, expiry) +
                    "|$profileId".toByteArray(Charsets.UTF_8), ct)
        } catch (_: AEADBadTagException) {
            throw NitException("Server key does not match this profile file.")
        }
        val result = lockedProfile(plain).copy(
            note = note, expiresAtEpochMs = expiry, serverProfileId = profileId)
        if (result.isExpired()) throw ExpiredException(result.note, result.expiresAtEpochMs)
        return result
    }

    // ---- internals ---------------------------------------------------

    private fun lockedProfile(payloadBytes: ByteArray): TunnelProfile {
        val obj = try {
            NitJson.parse(payloadBytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw NitException("Locked profile payload is damaged.")
        } as? Map<*, *> ?: throw NitException("Locked profile payload is damaged.")
        // Generic name: the original name stays inside the payload
        // and is never shown for a locked profile.
        return profileFromJson(obj).copy(name = "Locked profile", locked = true)
    }

    private fun decryptLocked(
        header: Map<String, Any?>,
        kind: String,
        key: SecretKeySpec,
        version: Int = FORMAT_VERSION,
        note: String = "",
        expiry: Long = 0,
    ): ByteArray {
        val iv = header.b64Field("iv")
        val ciphertext = header.b64Field("ciphertext")
        if (iv.size != IV_BYTES) throw NitException("Invalid IV in .nit file.")
        return try {
            aesGcmDecrypt(key, iv, aad(kind, note, expiry, version), ciphertext)
        } catch (e: AEADBadTagException) {
            // Re-thrown raw for the password path (wrong password);
            // the app-key path converts it in decode's caller below.
            if (kind == KIND_LOCKED_PASSWORD) throw e
            throw NitException(
                "Locked profile is damaged or was tampered with.",
            )
        }
    }

    private fun parseHeader(bytes: ByteArray): Map<String, Any?> {
        if (bytes.size > MAX_FILE_BYTES) {
            throw NitException("File is too large to be a .nit profile.")
        }
        val text = bytes.toString(Charsets.UTF_8).trim().trimStart('\uFEFF')
        val parsed = try {
            NitJson.parse(text)
        } catch (e: Exception) {
            throw NitException("Not a valid .nit profile file.")
        }
        @Suppress("UNCHECKED_CAST")
        val header = parsed as? Map<String, Any?>
            ?: throw NitException("Not a valid .nit profile file.")
        if (header.str("format") != FORMAT) {
            throw NitException("Not a Nitrogen profile (.nit) file.")
        }
        val version = (header["formatVersion"] as? Number)?.toInt()
        if (version == null || version !in MIN_FORMAT_VERSION..FORMAT_VERSION) {
            throw NitException(
                "Unsupported .nit format version: ${version ?: "?"}. " +
                    "Update Nitrogen Tunnel and try again.",
            )
        }
        return header
    }

    private fun aad(kind: String, note: String = "", expiry: Long = 0, version: Int = FORMAT_VERSION): ByteArray =
        if (version >= 2) "$FORMAT|$version|$kind|$expiry|${note.length}|$note".toByteArray(Charsets.UTF_8)
        else "$FORMAT|$version|$kind".toByteArray(Charsets.UTF_8)

    /**
     * App-derived key for locked-appkey files. Info-hiding only —
     * anyone with the APK can derive the same key. Split into parts
     * so the literal does not sit in the binary as one string.
     */
    private fun appKeyV1(): SecretKeySpec {
        val material = listOf(
            "com.trigco.nitrogen", "nit", "locked", "profile", "v1",
            "7f3a9c51", "e2b84d06", "a91f5c73", "3d6e08b2",
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest, "AES")
    }
    // v2: split fragments, each XOR-obfuscated with different mask,
    // combined then PBKDF2-HMAC-SHA256 600k with per-file salt.
    // Still app-derived: raises extraction cost, not unbreakable.
    private fun appKey(salt: ByteArray, iterations: Int): SecretKeySpec {
        val frags = listOf(
            intArrayOf(0x2e,0x41,0x19,0x77,0x03,0x5c,0x68,0x2a),
            intArrayOf(0x51,0x0d,0x6e,0x22,0x49,0x1f,0x34,0x60),
            intArrayOf(0x08,0x73,0x2b,0x55,0x16,0x4d,0x09,0x3e),
            intArrayOf(0x64,0x1a,0x47,0x0c,0x7d,0x28,0x53,0x11),
        )
        val masks = intArrayOf(0x5a,0xa5,0x3c,0xc3)
        val material = StringBuilder("nitrogen|locked|v2|")
        frags.forEachIndexed { i, f ->
            f.forEach { material.append((it xor masks[i]).toChar()) }
            material.append('|')
        }
        return passwordKey(material.toString(), salt, iterations)
    }

    private fun passwordKey(
        password: String,
        salt: ByteArray,
        iterations: Int,
    ): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val encoded = SecretKeyFactory
            .getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        return SecretKeySpec(encoded, "AES")
    }

    private fun aesGcmEncrypt(
        key: SecretKeySpec,
        iv: ByteArray,
        aad: ByteArray,
        plain: ByteArray,
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(plain)
    }

    private fun aesGcmDecrypt(
        key: SecretKeySpec,
        iv: ByteArray,
        aad: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    private fun b64(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    private fun Map<String, Any?>.str(key: String): String? =
        this[key] as? String

    private fun Map<String, Any?>.b64Field(key: String): ByteArray {
        val value = str(key)
            ?: throw NitException("Missing \"$key\" in .nit file.")
        return try {
            Base64.getDecoder().decode(value)
        } catch (_: IllegalArgumentException) {
            throw NitException("Corrupt \"$key\" in .nit file.")
        }
    }

    // ---- profile <-> JSON ---------------------------------------------

    private fun profileToJson(profile: TunnelProfile): Map<String, Any?> =
        linkedMapOf(
            "name" to profile.name,
            "domain" to profile.domain,
            "publicKey" to profile.publicKey,
            "resolver" to profile.resolver,
            "resolvers" to profile.resolvers.map { entry ->
                linkedMapOf<String, Any?>(
                    "name" to entry.name,
                    "address" to entry.address,
                    "custom" to entry.custom,
                    "group" to entry.group,
                )
            },
            "selectedResolvers" to profile.selectedResolvers.toList(),
            "transport" to profile.transport.name,
            "mode" to profile.mode.name,
            "recordTypes" to profile.recordTypes.toList(),
            "favoriteRecordTypes" to profile.favoriteRecordTypes.toList(),
            "mtu" to profile.mtu,
            "note" to profile.note,
            "expiresAtEpochMs" to profile.expiresAtEpochMs,
        )

    private fun profileFromJson(obj: Map<*, *>): TunnelProfile {
        fun str(key: String): String = (obj[key] as? String)?.trim().orEmpty()
        fun strList(key: String): List<String> =
            (obj[key] as? List<*>)?.mapNotNull {
                (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() }
            } ?: emptyList()

        val domain = str("domain")
        if (domain.isEmpty() || domain.any { it.isWhitespace() }) {
            throw NitException("Profile has no valid tunnel domain.")
        }
        val publicKey = str("publicKey")
        if (publicKey.length != 64 ||
            publicKey.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }
        ) {
            throw NitException("Profile has an invalid server public key.")
        }
        val resolvers = (obj["resolvers"] as? List<*>)
            ?.mapNotNull { item ->
                val entry = item as? Map<*, *> ?: return@mapNotNull null
                val address = (entry["address"] as? String)?.trim().orEmpty()
                if (address.isEmpty() || address.any { it.isWhitespace() }) {
                    return@mapNotNull null
                }
                ResolverEntry(
                    name = (entry["name"] as? String)?.trim()
                        ?.takeIf { it.isNotEmpty() } ?: address,
                    address = address,
                    custom = entry["custom"] as? Boolean ?: false,
                    group = (entry["group"] as? String)?.trim().orEmpty(),
                )
            }
            ?.distinctBy { it.address.lowercase() }
            .orEmpty()
        val resolver = str("resolver").takeIf {
            it.isNotEmpty() && it.none { c -> c.isWhitespace() }
        } ?: resolvers.firstOrNull()?.address
            ?: throw NitException("Profile has no resolver.")
        val knownTypes = RecordTypes.all.map { it.name }.toSet()
        val recordTypes = strList("recordTypes")
            .map { it.uppercase() }
            .filter { it in knownTypes }
            .toCollection(LinkedHashSet())
        if (recordTypes.isEmpty()) {
            throw NitException("Profile selects no known record types.")
        }
        val transport = Transport.entries.firstOrNull {
            it.name.equals(str("transport"), ignoreCase = true)
        } ?: throw NitException("Profile has an unknown transport.")
        val mode = TunnelMode.entries.firstOrNull {
            it.name.equals(str("mode"), ignoreCase = true)
        } ?: TunnelMode.VPN
        val mtu = (obj["mtu"] as? Number)?.toInt() ?: 0
        return TunnelProfile(
            name = str("name").ifEmpty { "Imported profile" },
            domain = domain,
            publicKey = publicKey.lowercase(),
            resolver = resolver,
            // Keep the imported list exactly as authored (locked
            // profiles included); built-ins merge in on next load
            // via ProfileStore.
            resolvers = resolvers.ifEmpty {
                listOf(ResolverEntry(name = resolver, address = resolver, custom = true))
            },
            selectedResolvers = strList("selectedResolvers")
                .toCollection(LinkedHashSet())
                .ifEmpty { linkedSetOf(resolver) },
            transport = transport,
            mode = mode,
            recordTypes = recordTypes,
            favoriteRecordTypes = strList("favoriteRecordTypes")
                .map { it.uppercase() }
                .filter { it in knownTypes }
                .toCollection(LinkedHashSet()),
            mtu = if (mtu in MTU_OPTIONS) mtu else 0,
            note = str("note"),
            expiresAtEpochMs = (obj["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L,
        )
    }
}

/**
 * Minimal JSON reader/writer for the .nit format (objects, arrays,
 * strings, numbers, booleans, null). Exists so the codec needs no
 * Android org.json and stays host-unit-testable without new deps.
 */
internal object NitJson {
    fun write(value: Any?, pretty: Boolean = false): String {
        val out = StringBuilder()
        writeValue(out, value, if (pretty) 0 else -1)
        return out.toString()
    }

    private fun writeValue(out: StringBuilder, value: Any?, indent: Int) {
        when (value) {
            null -> out.append("null")
            is String -> writeString(out, value)
            is Boolean, is Number -> out.append(value.toString())
            is Map<*, *> -> {
                out.append('{')
                val entries = value.entries.toList()
                entries.forEachIndexed { index, (k, v) ->
                    if (index > 0) out.append(',')
                    if (indent >= 0) {
                        out.append('\n').append("  ".repeat(indent + 1))
                    }
                    writeString(out, k.toString())
                    out.append(if (indent >= 0) ": " else ":")
                    writeValue(out, v, if (indent >= 0) indent + 1 else -1)
                }
                if (indent >= 0 && entries.isNotEmpty()) {
                    out.append('\n').append("  ".repeat(indent))
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    if (indent >= 0 && item is Map<*, *>) {
                        out.append('\n').append("  ".repeat(indent + 1))
                    } else if (indent >= 0 && index > 0) {
                        out.append(' ')
                    }
                    writeValue(out, item, if (indent >= 0) indent + 1 else -1)
                }
                if (indent >= 0 && value.any { it is Map<*, *> }) {
                    out.append('\n').append("  ".repeat(indent))
                }
                out.append(']')
            }
            else -> writeString(out, value.toString())
        }
    }

    private fun writeString(out: StringBuilder, value: String) {
        out.append('"')
        for (c in value) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c.code < 0x20) {
                    out.append("\\u%04x".format(c.code))
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
    }

    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.atEnd()) throw IllegalArgumentException("Trailing data")
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0
        fun atEnd(): Boolean = pos >= text.length
        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (atEnd()) throw IllegalArgumentException("Unexpected end")
            return when (text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> expect("true", true)
                'f' -> expect("false", false)
                'n' -> expect("null", null)
                else -> parseNumber()
            }
        }

        private fun expect(literal: String, value: Any?): Any? {
            if (!text.startsWith(literal, pos)) {
                throw IllegalArgumentException("Bad literal")
            }
            pos += literal.length
            return value
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (!atEnd() && text[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                if (atEnd() || text[pos] != ':') {
                    throw IllegalArgumentException("Expected :")
                }
                pos++
                map[key] = parseValue()
                skipWhitespace()
                if (atEnd()) throw IllegalArgumentException("Unclosed object")
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected , or }")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // [
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (!atEnd() && text[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                if (atEnd()) throw IllegalArgumentException("Unclosed array")
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected , or ]")
                }
            }
        }

        private fun parseString(): String {
            if (atEnd() || text[pos] != '"') {
                throw IllegalArgumentException("Expected string")
            }
            pos++
            val out = StringBuilder()
            while (true) {
                if (atEnd()) throw IllegalArgumentException("Unclosed string")
                val c = text[pos++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (atEnd()) throw IllegalArgumentException("Bad escape")
                        when (val e = text[pos++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) {
                                    throw IllegalArgumentException("Bad \\u")
                                }
                                out.append(
                                    text.substring(pos, pos + 4)
                                        .toInt(16).toChar(),
                                )
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Bad escape $e")
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun parseNumber(): Number {
            val start = pos
            if (!atEnd() && text[pos] == '-') pos++
            while (!atEnd() && (text[pos].isDigit() || text[pos] in ".eE+-")) {
                pos++
            }
            val raw = text.substring(start, pos)
            if (raw.isEmpty() || raw == "-") {
                throw IllegalArgumentException("Bad number")
            }
            return raw.toLongOrNull() ?: raw.toDoubleOrNull()
                ?: throw IllegalArgumentException("Bad number")
        }
    }
}
