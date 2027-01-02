package com.trigco.nitrogen.data

import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.ProfileIcons
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.withoutStaleEngineFields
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
 * `.nit` profile file format (version 4).
 *
 * Plain files are UTF-8 JSON. Locked files (app-key, password and
 * server) are BINARY and opaque since v4: magic + version/kind
 * bytes, randomized padding, salt+IV, an obfuscated header segment
 * (note/expiry/HWID-binding/profile-id, XOR-keystream, no readable
 * field names or cipher/KDF labels anywhere) and one AES-256-GCM
 * ciphertext blob. The whole prefix is GCM additional authenticated
 * data, so flipping any header/padding byte fails decryption.
 * Old JSON locked files (v1-v3) still import unchanged.
 *
 * Honest limit: binary opacity is not extra cryptography. A basic
 * locked (app-key) file is still reversible by anyone who extracts
 * the app key from the APK; password and server locks are the
 * strong options. Kinds:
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
    const val FORMAT_VERSION = 4
    /** v5 = OpenVPN payloads; DNS exports stay v4 for old apps. */
    const val FORMAT_VERSION_OVPN = 5
    /** v6 = SSH payloads; old apps reject with update message. */
    const val FORMAT_VERSION_SSH = 6
    /** v7 = Xray + WireGuard payloads; old apps reject with update. */
    const val FORMAT_VERSION_XRAY_WG = 7
    const val MIN_FORMAT_VERSION = 1
    const val MAX_FILE_BYTES = 1024 * 1024

    /**
     * Custom export file name (v0.8.19): strip path separators and
     * characters filesystems/providers reject, enforce the .nit
     * extension, fall back to [fallback] when nothing usable is
     * left. Bangla/other Unicode letters are kept.
     */
    fun sanitizeExportFileName(input: String, fallback: String): String {
        var name = input.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F<>:|?*\"\\\\]"), "-")
            .trim()
        if (name.endsWith(".nit", ignoreCase = true)) {
            name = name.dropLast(4)
        }
        name = name.trim('.', ' ', '-')
        if (name.isEmpty()) return fallback
        return name.take(80).trim('.', ' ', '-') + ".nit"
    }

    private const val KIND_PLAIN = "plain"
    private const val KIND_LOCKED_APPKEY = "locked-appkey"
    private const val KIND_LOCKED_PASSWORD = "locked-password"
    private const val KIND_LOCKED_SERVER = "locked-server"

    private const val PBKDF2_ITERATIONS = 600_000
    // Binary v4 layout (locked kinds only):
    //   magic(4) version(1)=4 kind(1) padLen(1) padding(padLen)
    //   salt(32) iv(12) headerLen(2 BE) headerObf(headerLen)
    //   ciphertext(rest, GCM tag included)
    // headerObf = XOR-keystream(salt) over:
    //   expiry(8 BE) noteLen(2 BE) note hwidLen(1) hwid
    //   profileIdLen(1) profileId
    // AAD = every byte before the ciphertext.
    private val BINARY_MAGIC = byteArrayOf(0x89.toByte(), 0x4E, 0x54, 0x0A)
    private const val BINARY_VERSION = 4
    private const val BIN_KIND_APPKEY = 2
    private const val BIN_KIND_PASSWORD = 3
    private const val BIN_KIND_SERVER = 4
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

    class ServerKeyRequiredException(
        val profileId: String, val note: String,
        val expiresAtEpochMs: Long, val boundHwid: String = "",
    ) : Exception("This profile is server-locked. Internet is needed to fetch its key.")
    /** Thrown when a HWID-bound profile is used on another device. */
    class HwidMismatchException :
        Exception(
            "This profile is bound to a different device (HWID mismatch) " +
                "and cannot be imported or used here. Ask the sender to " +
                "export it for this device's HWID (Settings).",
        )
    class ExpiredException(val note: String, val expiresAtEpochMs: Long) :
        Exception("This profile expired on " +
            java.time.Instant.ofEpochMilli(expiresAtEpochMs).toString() + ".")
    data class Meta(
        val kind: Kind, val note: String, val expiresAtEpochMs: Long,
        val profileId: String = "", val boundHwid: String = "",
    )
    fun peekMeta(rawBytes: ByteArray): Meta {
        val bytes = normalize(rawBytes)
        if (isBinary(bytes)) {
            val b = parseBinary(bytes)
            return Meta(b.kind, b.note, b.expiresAtEpochMs, b.profileId, b.boundHwid)
        }
        val h = parseHeader(bytes)
        return Meta(peekKind(bytes), h.str("note").orEmpty(),
            (h["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L,
            h.str("profileId").orEmpty(),
            Hwid.normalize(h.str("boundHwid")).orEmpty())
    }

    enum class Kind { PLAIN, LOCKED_APPKEY, LOCKED_PASSWORD, LOCKED_SERVER }

    /** Header info readable without decrypting (for import prompts). */
    fun peekKind(rawBytes: ByteArray): Kind {
        val bytes = normalize(rawBytes)
        if (isBinary(bytes)) return parseBinary(bytes).kind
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
     * Export clamp shared by BOTH encode paths: an
     * ephemeral default-server profile is never exportable,
     * a profile with an unknown mode (configError) cannot
     * be exported as its fallback mode, and re-exporting a
     * locked profile can only shorten (never extend or
     * remove) its expiry and can never strip or rebind its
     * HWID. Returns (effectiveExpiry, effectiveBoundHwid).
     */
    private fun exportClamp(
        profile: TunnelProfile,
        requestedExpiry: Long,
        requestedBound: String,
    ): Pair<Long, String> {
        if (profile.isDefaultEphemeral) {
            throw NitException(
                "Default server profiles cannot be exported.",
            )
        }
        if (profile.configError.isNotEmpty()) {
            throw NitException(
                "This profile uses a mode or transport " +
                    "this version does not know and cannot " +
                    "be exported.",
            )
        }
        val lockedLike = profile.locked ||
            profile.serverProfileId.isNotEmpty()
        val expiry = if (lockedLike &&
            profile.expiresAtEpochMs > 0
        ) {
            if (requestedExpiry > 0) {
                minOf(requestedExpiry, profile.expiresAtEpochMs)
            } else {
                profile.expiresAtEpochMs
            }
        } else {
            requestedExpiry
        }
        val bound = if (lockedLike &&
            profile.boundHwid.isNotEmpty()
        ) {
            // Invalid stored bind refuses export; normalizing
            // it to "" would silently strip the binding.
            Hwid.normalize(profile.boundHwid)
                ?.takeIf { it.isNotEmpty() }
                ?: throw NitException(
                    "This profile's HWID binding is invalid " +
                        "and it cannot be exported.",
                )
        } else {
            requestedBound
        }
        return expiry to bound
    }


    /**
     * Header/payload merge on decode, clamped the same way
     * as export: a header that omits expiry/HWID (or names
     * a later expiry) must not strip or extend the payload
     * profile's own expiry/HWID. Earliest positive expiry
     * and any bound HWID win.
     */
    private fun clampedMerge(
        decoded: TunnelProfile,
        note: String,
        headerExpiry: Long,
        headerBound: String,
    ): TunnelProfile {
        val expiry = when {
            headerExpiry > 0 && decoded.expiresAtEpochMs > 0 ->
                minOf(headerExpiry, decoded.expiresAtEpochMs)
            headerExpiry > 0 -> headerExpiry
            else -> decoded.expiresAtEpochMs
        }
        return decoded.copy(
            note = note.ifEmpty { decoded.note },
            expiresAtEpochMs = expiry,
            // Payload bind wins: the header is readable/
            // tamperable, so a header naming a different
            // HWID must never rebind the profile; it only
            // fills a bind the payload does not carry.
            boundHwid = decoded.boundHwid.ifEmpty { headerBound },
        )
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
        boundHwid: String = profile.boundHwid,
    ): ByteArray {
        val requestedBound = Hwid.normalize(boundHwid)
            ?: throw NitException("That HWID is not valid. Paste the full HWID from Settings.")
        val (clampedExpiry, bound) = exportClamp(
            profile, expiresAtEpochMs, requestedBound,
        )
        val effective = profile.copy(
            note = note, expiresAtEpochMs = clampedExpiry,
            boundHwid = bound,
        )
        // Server-locked counts as locked even if a restored/
        // tampered store lost the locked flag: plain export
        // must never be the way its secrets come out.
        if (!locked &&
            (profile.locked ||
                profile.serverProfileId.isNotEmpty())
        ) {
            throw NitException(
                "A locked profile cannot be exported unlocked.",
            )
        }
        val payload = profileToJson(effective)
        if (!locked) {
            return NitJson.write(
                linkedMapOf(
                    "format" to FORMAT,
                    "formatVersion" to when {
                        (effective.isXray || effective.isWireGuard) -> FORMAT_VERSION_XRAY_WG
                effective.isSsh -> FORMAT_VERSION_SSH
                        effective.isOpenVpn -> FORMAT_VERSION_OVPN
                        else -> FORMAT_VERSION
                    },
                    "kind" to KIND_PLAIN,
                    "note" to note,
                    "expiresAtEpochMs" to clampedExpiry,
                    "boundHwid" to bound,
                    "profile" to payload,
                ),
                pretty = true,
            ).toByteArray(Charsets.UTF_8)
        }
        val plainBytes = NitJson.write(payload).toByteArray(Charsets.UTF_8)
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        return if (password.isNullOrEmpty()) {
            writeBinary(
                BIN_KIND_APPKEY, appKey(salt, PBKDF2_ITERATIONS), salt,
                note, clampedExpiry, bound, "", plainBytes,
                version = when {
                    (effective.isXray || effective.isWireGuard) -> FORMAT_VERSION_XRAY_WG
                effective.isSsh -> FORMAT_VERSION_SSH
                    effective.isOpenVpn -> FORMAT_VERSION_OVPN
                    else -> BINARY_VERSION
                },
            )
        } else {
            writeBinary(
                BIN_KIND_PASSWORD,
                passwordKey(password, salt, PBKDF2_ITERATIONS), salt,
                note, clampedExpiry, bound, "", plainBytes,
                version = when {
                    (effective.isXray || effective.isWireGuard) -> FORMAT_VERSION_XRAY_WG
                effective.isSsh -> FORMAT_VERSION_SSH
                    effective.isOpenVpn -> FORMAT_VERSION_OVPN
                    else -> BINARY_VERSION
                },
            )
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
    fun decode(
        bytes: ByteArray,
        password: String? = null,
        deviceHwid: String = "",
    ): TunnelProfile {
        val bytes = normalize(bytes)
        if (isBinary(bytes)) return decodeBinary(bytes, password, deviceHwid)
        val header = parseHeader(bytes)
        val version = (header["formatVersion"] as? Number)?.toInt() ?: 1
        val note = header.str("note").orEmpty()
        val expiry = (header["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L
        val bound = Hwid.normalize(header.str("boundHwid")).orEmpty()
        if (!Hwid.matches(bound, deviceHwid)) throw HwidMismatchException()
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
                header.str("profileId").orEmpty(), note, expiry, bound)
            else -> throw NitException("Unknown .nit profile kind.")
        }
        val result = clampedMerge(decoded, note, expiry, bound)
        if (!Hwid.matches(result.boundHwid, deviceHwid)) {
            throw HwidMismatchException()
        }
        if (result.isExpired()) throw ExpiredException(result.note, result.expiresAtEpochMs)
        return result
    }

    private fun decodeBinary(
        bytes: ByteArray,
        password: String?,
        deviceHwid: String,
    ): TunnelProfile {
        val b = parseBinary(bytes)
        if (!Hwid.matches(b.boundHwid, deviceHwid)) {
            throw HwidMismatchException()
        }
        val key = when (b.kind) {
            Kind.LOCKED_APPKEY -> appKey(b.salt, PBKDF2_ITERATIONS)
            Kind.LOCKED_PASSWORD -> {
                if (password.isNullOrEmpty()) throw PasswordRequiredException()
                passwordKey(password, b.salt, PBKDF2_ITERATIONS)
            }
            Kind.LOCKED_SERVER -> throw ServerKeyRequiredException(
                b.profileId, b.note, b.expiresAtEpochMs, b.boundHwid)
            Kind.PLAIN -> throw NitException("Unknown .nit profile kind.")
        }
        val plain = try {
            aesGcmDecrypt(key, b.iv, b.prefix, b.ciphertext)
        } catch (_: AEADBadTagException) {
            if (b.kind == Kind.LOCKED_PASSWORD) throw WrongPasswordException()
            throw NitException("Locked profile is damaged or was tampered with.")
        }
        val result = clampedMerge(
            lockedProfile(plain), b.note,
            b.expiresAtEpochMs, b.boundHwid,
        )
        if (!Hwid.matches(result.boundHwid, deviceHwid)) {
            throw HwidMismatchException()
        }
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
        boundHwid: String = profile.boundHwid,
    ): ByteArray {
        require(key.size == 32) { "server key must be 32 bytes" }
        val requestedBound = Hwid.normalize(boundHwid)
            ?: throw NitException("That HWID is not valid. Paste the full HWID from Settings.")
        val (clampedExpiry, bound) = exportClamp(
            profile, expiresAtEpochMs, requestedBound,
        )
        val effective = profile.copy(
            note = note, expiresAtEpochMs = clampedExpiry,
            boundHwid = bound,
        )
        val plainBytes = NitJson.write(profileToJson(effective)).toByteArray(Charsets.UTF_8)
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        return writeBinary(
            BIN_KIND_SERVER, SecretKeySpec(key, "AES"), salt,
            note, clampedExpiry, bound, profileId, plainBytes,
            version = when {
                (effective.isXray || effective.isWireGuard) -> FORMAT_VERSION_XRAY_WG
                effective.isSsh -> FORMAT_VERSION_SSH
                effective.isOpenVpn -> FORMAT_VERSION_OVPN
                else -> BINARY_VERSION
            },
        )
    }

    /** Decrypt a server-locked file with the key fetched from the server. */
    fun decodeServer(
        rawBytes: ByteArray, key: ByteArray, deviceHwid: String = "",
    ): TunnelProfile {
        val bytes = normalize(rawBytes)
        if (isBinary(bytes)) {
            val b = parseBinary(bytes)
            if (b.kind != Kind.LOCKED_SERVER) {
                throw NitException("Not a server-locked profile.")
            }
            if (!Hwid.matches(b.boundHwid, deviceHwid)) {
                throw HwidMismatchException()
            }
            val plain = try {
                aesGcmDecrypt(SecretKeySpec(key, "AES"), b.iv, b.prefix, b.ciphertext)
            } catch (_: AEADBadTagException) {
                throw NitException("Server key does not match this profile file.")
            }
            val result = clampedMerge(
                lockedProfile(plain), b.note,
                b.expiresAtEpochMs, b.boundHwid,
            ).copy(serverProfileId = b.profileId)
            if (!Hwid.matches(result.boundHwid, deviceHwid)) {
                throw HwidMismatchException()
            }
            if (result.isExpired()) throw ExpiredException(result.note, result.expiresAtEpochMs)
            return result
        }
        // Legacy JSON server file (v3).
        val header = parseHeader(bytes)
        if (header.str("kind") != KIND_LOCKED_SERVER)
            throw NitException("Not a server-locked profile.")
        val note = header.str("note").orEmpty()
        val expiry = (header["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L
        val profileId = header.str("profileId").orEmpty()
        val bound = Hwid.normalize(header.str("boundHwid")).orEmpty()
        if (!Hwid.matches(bound, deviceHwid)) throw HwidMismatchException()
        val iv = header.b64Field("iv"); val ct = header.b64Field("ciphertext")
        val plain = try {
            aesGcmDecrypt(SecretKeySpec(key, "AES"), iv,
                aad(KIND_LOCKED_SERVER, note, expiry,
                    (header["formatVersion"] as? Number)?.toInt() ?: 3) +
                    "|$profileId".toByteArray(Charsets.UTF_8), ct)
        } catch (_: AEADBadTagException) {
            throw NitException("Server key does not match this profile file.")
        }
        val result = clampedMerge(
            lockedProfile(plain), note, expiry, bound,
        ).copy(serverProfileId = profileId)
        if (!Hwid.matches(result.boundHwid, deviceHwid)) {
            throw HwidMismatchException()
        }
        if (result.isExpired()) throw ExpiredException(result.note, result.expiresAtEpochMs)
        return result
    }


    // ---- binary v4 ---------------------------------------------------

    private class BinaryFile(
        val kind: Kind, val note: String, val expiresAtEpochMs: Long,
        val boundHwid: String, val profileId: String,
        val salt: ByteArray, val iv: ByteArray,
        val prefix: ByteArray, val ciphertext: ByteArray,
    )

    /** True if bytes look like a .nit profile (binary v4 magic or
     *  legacy JSON). Used to ignore generic octet-stream files
     *  that arrive through the broad Open-With intent filter. */
    fun isNitBytes(bytes: ByteArray): Boolean {
        // Validity is content-only (v0.8.20): the file name and
        // extension never matter — a custom-named export, a
        // Telegram-renamed file, or no extension at all imports
        // exactly like the default name.
        val b = normalize(bytes)
        if (isBinary(b)) return true
        val text = try {
            b.decodeToString()
        } catch (_: Exception) {
            return false
        }
        return text.trimStart().startsWith("{") &&
            text.contains("\"nitrogen-profile\"")
    }

    /**
     * Tolerate transfer mangling (v0.8.17 owner bug: exported file
     * rejected as invalid): BOM/whitespace/null padding around the
     * file, or junk bytes prepended before the binary magic by a
     * content provider, are stripped before parsing.
     */
    internal fun normalize(bytes: ByteArray): ByteArray {
        // Binary at offset 0 is already clean: never scan its
        // padding/salt for a JSON brace (a '{' byte there used
        // to slice the magic off and break locked imports).
        if (isBinary(bytes)) return bytes
        var start = 0
        // Find binary magic within the first 64 bytes.
        val limit = minOf(bytes.size - BINARY_MAGIC.size, 64)
        for (i in 0..maxOf(limit, 0)) {
            if (BINARY_MAGIC.indices.all { bytes[i + it] == BINARY_MAGIC[it] }) {
                start = i
                break
            }
        }
        if (start == 0) {
            while (start < bytes.size &&
                (bytes[start] == 0.toByte() ||
                    bytes[start].toInt().toChar().isWhitespace() ||
                    bytes[start] == 0xEF.toByte() ||
                    bytes[start] == 0xBB.toByte() ||
                    bytes[start] == 0xBF.toByte())
            ) start++
            // JSON with junk before the opening brace.
            if (start < bytes.size && bytes[start] != '{'.code.toByte()) {
                val brace = bytes.indexOf('{'.code.toByte())
                if (brace in 1..64) start = brace
            }
        }
        // Binary: never trim the tail (ciphertext may end in a
        // whitespace/null byte). Only JSON gets trailing trim.
        if (isBinary(bytes.copyOfRange(start, bytes.size))) {
            return bytes.copyOfRange(start, bytes.size)
        }
        var end = bytes.size
        while (end > start &&
            (bytes[end - 1] == 0.toByte() ||
                bytes[end - 1].toInt().toChar().isWhitespace())
        ) end--
        return if (start == 0 && end == bytes.size) bytes
        else bytes.copyOfRange(start, end)
    }

    private fun isBinary(bytes: ByteArray): Boolean =
        bytes.size > BINARY_MAGIC.size &&
            BINARY_MAGIC.indices.all { bytes[it] == BINARY_MAGIC[it] }

    private fun writeBinary(
        kindByte: Int, key: SecretKeySpec, salt: ByteArray,
        note: String, expiresAtEpochMs: Long, boundHwid: String,
        profileId: String, plainBytes: ByteArray,
        version: Int = BINARY_VERSION,
    ): ByteArray {
        val random = SecureRandom()
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        // Randomized padding (16..80 bytes): file size and offsets
        // differ every export, nothing sits at a fixed position.
        val padding = ByteArray(16 + random.nextInt(65))
            .also { random.nextBytes(it) }
        val noteBytes = note.toByteArray(Charsets.UTF_8)
        require(noteBytes.size <= 0xFFFF) { "note too long" }
        val hwidBytes = boundHwid.toByteArray(Charsets.US_ASCII)
        val idBytes = profileId.toByteArray(Charsets.US_ASCII)
        val headerPlain = java.io.ByteArrayOutputStream().apply {
            for (shift in 56 downTo 0 step 8) {
                write(((expiresAtEpochMs ushr shift) and 0xFF).toInt())
            }
            write((noteBytes.size ushr 8) and 0xFF)
            write(noteBytes.size and 0xFF)
            write(noteBytes)
            write(hwidBytes.size); write(hwidBytes)
            write(idBytes.size); write(idBytes)
        }.toByteArray()
        val headerObf = xorKeystream(headerPlain, salt)
        val prefix = java.io.ByteArrayOutputStream().apply {
            write(BINARY_MAGIC)
            write(version)
            write(kindByte)
            write(padding.size)
            write(padding)
            write(salt)
            write(iv)
            write((headerObf.size ushr 8) and 0xFF)
            write(headerObf.size and 0xFF)
            write(headerObf)
        }.toByteArray()
        // AAD = whole prefix: magic, kind, padding, salt, IV and the
        // obfuscated header are all authenticated.
        val ciphertext = aesGcmEncrypt(key, iv, prefix, plainBytes)
        return prefix + ciphertext
    }

    private fun parseBinary(bytes: ByteArray): BinaryFile {
        fun damaged(): Nothing =
            throw NitException("Locked profile is damaged or was tampered with.")
        if (bytes.size > MAX_FILE_BYTES) {
            throw NitException("File is too large to be a .nit profile.")
        }
        if (!isBinary(bytes) || bytes.size < 7) damaged()
        if ((bytes[4].toInt() and 0xFF) !in BINARY_VERSION..FORMAT_VERSION_XRAY_WG) {
            throw NitException(
                "Unsupported .nit format version. " +
                    "Update Nitrogen Tunnel and try again.",
            )
        }
        val kind = when (bytes[5].toInt() and 0xFF) {
            BIN_KIND_APPKEY -> Kind.LOCKED_APPKEY
            BIN_KIND_PASSWORD -> Kind.LOCKED_PASSWORD
            BIN_KIND_SERVER -> Kind.LOCKED_SERVER
            else -> damaged()
        }
        val padLen = bytes[6].toInt() and 0xFF
        var pos = 7 + padLen
        if (bytes.size < pos + SALT_BYTES + IV_BYTES + 2 + 17) damaged()
        val salt = bytes.copyOfRange(pos, pos + SALT_BYTES); pos += SALT_BYTES
        val iv = bytes.copyOfRange(pos, pos + IV_BYTES); pos += IV_BYTES
        val headerLen = ((bytes[pos].toInt() and 0xFF) shl 8) or
            (bytes[pos + 1].toInt() and 0xFF); pos += 2
        if (headerLen < 12 || bytes.size < pos + headerLen + 17) damaged()
        val headerObf = bytes.copyOfRange(pos, pos + headerLen); pos += headerLen
        val prefix = bytes.copyOfRange(0, pos)
        val ciphertext = bytes.copyOfRange(pos, bytes.size)
        val header = xorKeystream(headerObf, salt)
        var hp = 0
        var expiry = 0L
        repeat(8) { expiry = (expiry shl 8) or (header[hp++].toLong() and 0xFF) }
        val noteLen = ((header[hp].toInt() and 0xFF) shl 8) or
            (header[hp + 1].toInt() and 0xFF); hp += 2
        if (hp + noteLen + 2 > header.size) damaged()
        val note = header.copyOfRange(hp, hp + noteLen)
            .toString(Charsets.UTF_8); hp += noteLen
        val hwidLen = header[hp++].toInt() and 0xFF
        if (hp + hwidLen + 1 > header.size) damaged()
        val bound = Hwid.normalize(
            header.copyOfRange(hp, hp + hwidLen).toString(Charsets.US_ASCII),
        ) ?: damaged(); hp += hwidLen
        val idLen = header[hp++].toInt() and 0xFF
        if (hp + idLen != header.size) damaged()
        val profileId = header.copyOfRange(hp, hp + idLen)
            .toString(Charsets.US_ASCII)
        return BinaryFile(
            kind, note, expiry, bound, profileId, salt, iv, prefix, ciphertext,
        )
    }

    /**
     * Header obfuscation only (note/expiry must be readable before
     * import prompts): XOR with a SHA-256 keystream seeded by the
     * per-file salt. No readable strings, but not encryption — the
     * GCM AAD is what makes the header tamper-proof.
     */
    private fun xorKeystream(data: ByteArray, salt: ByteArray): ByteArray {
        val out = ByteArray(data.size)
        var offset = 0
        var counter = 0
        while (offset < data.size) {
            val block = MessageDigest.getInstance("SHA-256").digest(
                salt + byteArrayOf(0x48, counter.toByte()),
            )
            val take = minOf(block.size, data.size - offset)
            for (i in 0 until take) {
                out[offset + i] = (data[offset + i].toInt() xor
                    block[i].toInt()).toByte()
            }
            offset += take
            counter++
        }
        return out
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
        if (version == null || version !in MIN_FORMAT_VERSION..FORMAT_VERSION_XRAY_WG) {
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

    private fun profileToJson(raw: TunnelProfile): Map<String, Any?> {
        // Never export another engine's stale fields/secrets
        // that an old stored profile may still carry.
        val profile = raw.withoutStaleEngineFields()
        return linkedMapOf(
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
            "smartTransport" to profile.smartTransport,
            "quicTransport" to profile.quicTransport,
            "smartRecord" to profile.smartRecord,
            "mtu" to profile.mtu,
            "bufferSizeKb" to profile.bufferSizeKb,
            "dnsWorkers" to profile.dnsWorkers,
            "note" to profile.note,
            "expiresAtEpochMs" to profile.expiresAtEpochMs,
            "boundHwid" to profile.boundHwid,
            "icon" to ProfileIcons.sanitize(profile.icon),
            "profileType" to profile.profileType.name,
            "ovpnConfig" to profile.ovpnConfig,
            "ovpnMode" to profile.ovpnMode.name,
            "ovpnProxyHost" to profile.ovpnProxyHost,
            "ovpnProxyPort" to profile.ovpnProxyPort,
            "ovpnProxyUsername" to profile.ovpnProxyUsername,
            "ovpnProxyPassword" to profile.ovpnProxyPassword,
            "ovpnPayload" to profile.ovpnPayload,
            "ovpnSni" to profile.ovpnSni,
            "ovpnUsername" to profile.ovpnUsername,
            "ovpnPassword" to profile.ovpnPassword,
            "ovpnKeyPassword" to profile.ovpnKeyPassword,
            "ovpnKeyPassphrase" to profile.ovpnKeyPassphrase,
            "ovpnSaveCredentials" to profile.ovpnSaveCredentials,
            "ovpnDnsOverride" to profile.ovpnDnsOverride,
            "ovpnMtu" to profile.ovpnMtu,
            "sshMode" to profile.sshMode.name,
            "sshHost" to profile.sshHost,
            "sshPort" to profile.sshPort,
            "sshUsername" to profile.sshUsername,
            "sshPassword" to profile.sshPassword,
            "sshPrivateKey" to profile.sshPrivateKey,
            "sshKeyPassphrase" to profile.sshKeyPassphrase,
            "sshHostKeyFingerprint" to profile.sshHostKeyFingerprint,
            "sshProxyHost" to profile.sshProxyHost,
            "sshProxyPort" to profile.sshProxyPort,
            "sshProxyUsername" to profile.sshProxyUsername,
            "sshProxyPassword" to profile.sshProxyPassword,
            "sshSocks4UserId" to profile.sshSocks4UserId,
            "sshPayload" to profile.sshPayload,
            "sshSni" to profile.sshSni,
            "sshWsHost" to profile.sshWsHost,
            "sshWsPath" to profile.sshWsPath,
            "sshDnsDomain" to profile.sshDnsDomain,
            "sshDnsPublicKey" to profile.sshDnsPublicKey,
            "sshDnsResolver" to profile.sshDnsResolver,
            "sshDnsTransport" to profile.sshDnsTransport.name,
            "sshUdpgwPort" to profile.sshUdpgwPort,
            "sshConnections" to profile.sshConnections,
            "xrayConfig" to profile.xrayConfig,
            "xrayCombo" to profile.xrayCombo,
            "xrayProxyHost" to profile.xrayProxyHost,
            "xrayProxyPort" to profile.xrayProxyPort,
            "xrayProxyUsername" to profile.xrayProxyUsername,
            "xrayProxyPassword" to profile.xrayProxyPassword,
            "xrayProxyTls" to profile.xrayProxyTls,
            "xrayPayload" to profile.xrayPayload,
            "xrayExpectStatus" to profile.xrayExpectStatus,
            "xrayOverDns" to profile.xrayOverDns,
            "xrayDnsEngine" to profile.xrayDnsEngine,
            "xrayDnsUpstream" to profile.xrayDnsUpstream,
            "xrayDnsSshUsername" to profile.xrayDnsSshUsername,
            "xrayDnsSshPassword" to profile.xrayDnsSshPassword,
            "xrayDnsSshHostKeyFingerprint" to
                profile.xrayDnsSshHostKeyFingerprint,
            "xrayDnsDomain" to profile.xrayDnsDomain,
            "xrayDnsPublicKey" to profile.xrayDnsPublicKey,
            "xrayDnsResolver" to profile.xrayDnsResolver,
            "xrayDnsTransport" to profile.xrayDnsTransport,
            "xrayDnsRecord" to profile.xrayDnsRecord,
            "xraySni" to profile.xraySni,
            "xrayWsHost" to profile.xrayWsHost,
            "xrayWsPath" to profile.xrayWsPath,
            "xrayPinnedPeerCertSha256" to profile.xrayPinnedPeerCertSha256,
            "xrayVerifyPeerCertByName" to profile.xrayVerifyPeerCertByName,
            "xrayDnsOverride" to profile.xrayDnsOverride,
            "xrayMtu" to profile.xrayMtu,
            "wgConfig" to profile.wgConfig,
            "wgDnsOverride" to profile.wgDnsOverride,
            "wgMtu" to profile.wgMtu,
        )
    }

    /** Payload HWID bind: "" = unbound; a present but
     *  invalid value refuses the file instead of silently
     *  stripping the binding via normalize().orEmpty(). */
    private fun strictBound(raw: String): String =
        if (raw.isBlank()) {
            ""
        } else {
            Hwid.normalize(raw)?.takeIf { it.isNotEmpty() }
                ?: throw NitException(
                    "Profile file has an invalid HWID binding.",
                )
        }

    private fun profileFromJson(obj: Map<*, *>): TunnelProfile {
        fun str(key: String): String = (obj[key] as? String)?.trim().orEmpty()
        fun strList(key: String): List<String> =
            (obj[key] as? List<*>)?.mapNotNull {
                (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() }
            } ?: emptyList()

        // OpenVPN payload (v5): raw strings, never trimmed — the
        // config/payload/password bytes are significant.
        fun raw(key: String): String = obj[key] as? String ?: ""
        if (str("profileType").equals("XRAY", ignoreCase = true)) {
            val config = raw("xrayConfig")
            if (config.isBlank()) throw NitException("Xray profile has no config.")
            val combo = str("xrayCombo").ifEmpty { "direct" }
            if (combo !in setOf("direct","ws-payload","payload","proxy-connect",
                    "ws-proxy","proxy-payload","ws-proxy-payload","socks5",
                    "ws-socks5","socks4")) {
                throw NitException("Unknown Xray combo mode in profile file.")
            }
            val overDns = obj["xrayOverDns"] as? Boolean ?: false
            // Unknown engine/transport/record refuses the file,
            // never a silent downgrade to Nitrogen/UDP/auto.
            val dnsEngine = str("xrayDnsEngine").lowercase()
                .ifEmpty { "nitrogen" }
            if (dnsEngine !in setOf("nitrogen", "dnstt")) {
                throw NitException(
                    "Unknown Xray DNS engine in profile file.",
                )
            }
            val dnsTransport = str("xrayDnsTransport").lowercase()
                .ifEmpty {
                    // Legacy over-DNS rode profile transport.
                    if (overDns) {
                        str("transport").lowercase()
                            .takeIf {
                                it in setOf("udp", "doh", "dot")
                            } ?: "udp"
                    } else {
                        "udp"
                    }
                }
            if (dnsTransport !in setOf("udp", "doh", "dot")) {
                throw NitException(
                    "Unknown Xray DNS transport in profile file.",
                )
            }
            val dnsRecord = str("xrayDnsRecord").lowercase()
                .ifEmpty { "auto" }
            if (dnsRecord != "auto" &&
                dnsRecord.uppercase() !in
                RecordTypes.all.map { it.name }
            ) {
                throw NitException(
                    "Unknown Xray DNS record type in profile file.",
                )
            }
            val dnsUpstream = str("xrayDnsUpstream")
                .lowercase()
            if (dnsUpstream !in
                setOf("", "raw", "socks5", "ssh")
            ) {
                throw NitException(
                    "Unknown DNSTT upstream in profile file.",
                )
            }
            val legacyResolver = str("resolver").takeIf {
                it.isNotEmpty() && it.none { c -> c.isWhitespace() }
            }
            val legacyRecords = strList("recordTypes")
                .map { it.uppercase() }
                .filter {
                    it in RecordTypes.all.map { t -> t.name }
                }
                .toCollection(LinkedHashSet())
            return TunnelProfile(
                name = str("name").ifEmpty { "Xray profile" },
                profileType = ProfileType.XRAY,
                // Legacy underlay identity (pre-xrayDns* files
                // exported domain/key but import dropped them);
                // only while over-DNS is on.
                domain = if (overDns) str("domain") else "",
                publicKey = if (overDns) str("publicKey") else "",
                resolver = if (overDns && legacyResolver != null) {
                    legacyResolver
                } else {
                    TunnelProfile().resolver
                },
                selectedResolvers = if (overDns) {
                    strList("selectedResolvers")
                        .toCollection(LinkedHashSet())
                        .ifEmpty {
                            linkedSetOf(
                                legacyResolver
                                    ?: TunnelProfile().resolver,
                            )
                        }
                } else {
                    TunnelProfile().selectedResolvers
                },
                recordTypes = if (overDns &&
                    legacyRecords.isNotEmpty()
                ) {
                    legacyRecords
                } else {
                    TunnelProfile().recordTypes
                },
                xrayConfig = config,
                xrayCombo = combo,
                xrayProxyHost = str("xrayProxyHost"),
                xrayProxyPort = ((obj["xrayProxyPort"] as? Number)?.toInt() ?: 0).coerceIn(0, 65535),
                xrayProxyUsername = raw("xrayProxyUsername"),
                xrayProxyPassword = raw("xrayProxyPassword"),
                xrayProxyTls = obj["xrayProxyTls"] as? Boolean ?: false,
                xrayPayload = raw("xrayPayload"),
                xrayExpectStatus = (obj["xrayExpectStatus"] as? Number)?.toInt() ?: 0,
                xrayOverDns = overDns,
                xrayDnsEngine = dnsEngine,
                xrayDnsUpstream = dnsUpstream,
                xrayDnsSshUsername = str("xrayDnsSshUsername"),
                xrayDnsSshPassword = raw("xrayDnsSshPassword"),
                xrayDnsSshHostKeyFingerprint =
                    str("xrayDnsSshHostKeyFingerprint"),
                xrayDnsDomain = str("xrayDnsDomain"),
                xrayDnsPublicKey = str("xrayDnsPublicKey"),
                xrayDnsResolver = str("xrayDnsResolver"),
                xrayDnsTransport = dnsTransport,
                xrayDnsRecord = dnsRecord,
                xraySni = str("xraySni"),
                xrayWsHost = str("xrayWsHost"),
                xrayWsPath = str("xrayWsPath"),
                // Legacy xrayAllowInsecure ignored: verify always.
                xrayPinnedPeerCertSha256 = str("xrayPinnedPeerCertSha256"),
                xrayVerifyPeerCertByName = str("xrayVerifyPeerCertByName"),
                xrayDnsOverride = str("xrayDnsOverride"),
                xrayMtu = (obj["xrayMtu"] as? Number)?.toInt() ?: 0,
                note = str("note"),
                expiresAtEpochMs = (obj["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L,
                boundHwid = Hwid.normalize(str("boundHwid")).orEmpty(),
                icon = ProfileIcons.sanitize(str("icon")),
                profileSet = true,
                profileCustomized = true,
            )
        }
        if (str("profileType").equals("WIREGUARD", ignoreCase = true)) {
            val config = raw("wgConfig")
            if (!config.contains("[Interface]") || !config.contains("[Peer]")) {
                throw NitException("WireGuard profile has no valid config.")
            }
            return TunnelProfile(
                name = str("name").ifEmpty { "WireGuard profile" },
                profileType = ProfileType.WIREGUARD,
                wgConfig = config,
                wgDnsOverride = str("wgDnsOverride"),
                wgMtu = ((obj["wgMtu"] as? Number)?.toInt() ?: 0)
                    .takeIf { it == 0 || it in 576..1500 } ?: 0,
                note = str("note"),
                expiresAtEpochMs = (obj["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L,
                boundHwid = Hwid.normalize(str("boundHwid")).orEmpty(),
                icon = ProfileIcons.sanitize(str("icon")),
                profileSet = true,
                profileCustomized = true,
            )
        }
        if (str("profileType").equals("SSH", ignoreCase = true)) {
            val host = str("sshHost")
            if (host.isEmpty() || host.any { it.isWhitespace() }) {
                throw NitException("SSH profile has no host.")
            }
            return TunnelProfile(
                name = str("name").ifEmpty { "SSH profile" },
                profileType = ProfileType.SSH,
                // Enum name or panel alias (ssl, ws-tls, …);
                // unknown/blank refuses, never DIRECT.
                sshMode = com.trigco.nitrogen.core.SshConfig
                    .modeFromName(str("sshMode"))
                    ?: throw NitException(
                        "Unknown SSH mode in profile file.",
                    ),
                sshHost = host,
                sshPort = ((obj["sshPort"] as? Number)?.toInt() ?: 22)
                    .coerceIn(1, 65535),
                sshUsername = raw("sshUsername"),
                sshPassword = raw("sshPassword"),
                sshPrivateKey = raw("sshPrivateKey"),
                sshKeyPassphrase = raw("sshKeyPassphrase"),
                sshHostKeyFingerprint =
                    com.trigco.nitrogen.core.SshConfig
                        .normalizeFingerprint(
                            str("sshHostKeyFingerprint"),
                        ).also {
                            if (!com.trigco.nitrogen.core
                                    .SshConfig
                                    .isValidFingerprint(it)
                            ) {
                                throw NitException(
                                    "Invalid host key " +
                                        "fingerprint in " +
                                        "profile file.",
                                )
                            }
                        },
                sshProxyHost = str("sshProxyHost"),
                sshProxyPort = ((obj["sshProxyPort"] as? Number)
                    ?.toInt() ?: 0).coerceIn(0, 65535),
                sshProxyUsername = raw("sshProxyUsername"),
                sshProxyPassword = raw("sshProxyPassword"),
                sshSocks4UserId = raw("sshSocks4UserId"),
                sshPayload = raw("sshPayload"),
                sshSni = str("sshSni"),
                sshWsHost = str("sshWsHost"),
                sshWsPath = str("sshWsPath"),
                sshDnsDomain = str("sshDnsDomain"),
                sshDnsPublicKey = str("sshDnsPublicKey"),
                sshDnsResolver = str("sshDnsResolver"),
                sshDnsTransport = com.trigco.nitrogen.core.SshConfig
                    .parseDnsTransport(str("sshDnsTransport"))
                    ?: throw NitException(
                        "Unknown SlowDNS resolver transport.",
                    ),
                sshUdpgwPort = ((obj["sshUdpgwPort"] as? Number)
                    ?.toInt() ?: 0).coerceIn(0, 65535),
                sshConnections = ((obj["sshConnections"] as? Number)
                    ?.toInt() ?: 1),
                note = str("note"),
                expiresAtEpochMs = (obj["expiresAtEpochMs"] as? Number)
                    ?.toLong() ?: 0L,
                boundHwid = strictBound(str("boundHwid")),
                icon = ProfileIcons.sanitize(str("icon")),
                profileSet = true,
                profileCustomized = true,
            )
        }
        if (str("profileType").equals("OPENVPN", ignoreCase = true)) {
            val config = raw("ovpnConfig")
            if (config.isBlank()) {
                throw NitException("OpenVPN profile has no config.")
            }
            return TunnelProfile(
                name = str("name").ifEmpty { "OpenVPN profile" },
                profileType = ProfileType.OPENVPN,
                ovpnConfig = config,
                ovpnMode = if (str("ovpnMode").isEmpty()) {
                    OvpnMode.DIRECT
                } else {
                    OvpnMode.entries.firstOrNull {
                        it.name.equals(
                            str("ovpnMode"), ignoreCase = true,
                        )
                    } ?: throw NitException(
                        "Unknown OpenVPN mode in profile file.",
                    )
                },
                ovpnProxyHost = str("ovpnProxyHost"),
                ovpnProxyPort = ((obj["ovpnProxyPort"] as? Number)
                    ?.toInt() ?: 0).coerceIn(0, 65535),
                ovpnProxyUsername = raw("ovpnProxyUsername"),
                ovpnProxyPassword = raw("ovpnProxyPassword"),
                ovpnPayload = raw("ovpnPayload"),
                ovpnSni = str("ovpnSni"),
                ovpnUsername = raw("ovpnUsername"),
                ovpnPassword = raw("ovpnPassword"),
                ovpnKeyPassword = raw("ovpnKeyPassword"),
                ovpnKeyPassphrase = raw("ovpnKeyPassphrase"),
                ovpnSaveCredentials =
                    (obj["ovpnSaveCredentials"] as? Boolean) ?: true,
                ovpnDnsOverride = str("ovpnDnsOverride"),
                ovpnMtu = ((obj["ovpnMtu"] as? Number)?.toInt() ?: 0)
                    .takeIf { it == 0 || it in 576..1500 } ?: 0,
                note = str("note"),
                expiresAtEpochMs = (obj["expiresAtEpochMs"] as? Number)
                    ?.toLong() ?: 0L,
                boundHwid = strictBound(str("boundHwid")),
                icon = ProfileIcons.sanitize(str("icon")),
                profileSet = true,
                profileCustomized = true,
            )
        }
        if (str("profileType").isNotEmpty() &&
            !str("profileType").equals("DNS", ignoreCase = true)
        ) {
            throw NitException(
                "Unknown profile type in profile file.",
            )
        }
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
        val mode = if (str("mode").isEmpty()) {
            TunnelMode.VPN
        } else {
            TunnelMode.entries.firstOrNull {
                it.name.equals(str("mode"), ignoreCase = true)
            } ?: throw NitException(
                "Profile has an unknown tunnel mode.",
            )
        }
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
            smartTransport = obj["smartTransport"] as? Boolean ?: false,
            quicTransport = obj["quicTransport"] as? Boolean ?: false,
            smartRecord = RecordTypes.normalizeSmartRecord(str("smartRecord")),
            mtu = if (mtu == 0 || mtu in 512..1500) mtu else 0,
            bufferSizeKb = ((obj["bufferSizeKb"] as? Number)?.toInt() ?: 0)
                .takeIf { it in listOf(0, 1024, 2048, 4096, 8192, 16384) } ?: 0,
            dnsWorkers = ((obj["dnsWorkers"] as? Number)?.toInt() ?: 0)
                .takeIf { it in listOf(0, 100, 200, 300, 500) } ?: 0,
            note = str("note"),
            expiresAtEpochMs = (obj["expiresAtEpochMs"] as? Number)?.toLong() ?: 0L,
            boundHwid = strictBound(str("boundHwid")),
            icon = ProfileIcons.sanitize(str("icon")),
            // Imported profiles are real profiles by definition.
            profileSet = true,
            profileCustomized = true,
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
