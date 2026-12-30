package com.trigco.nitrogen.data

import java.security.MessageDigest

/**
 * Stable per-device HWID (v0.8.14).
 *
 * Derived as SHA-256(app salt | Android ID), first 16 bytes shown as
 * 32 uppercase hex chars in 4-char groups: `XXXX-XXXX-XXXX-XXXX-
 * XXXX-XXXX-XXXX-XXXX`. The raw Android ID never leaves the device;
 * only this hash is shown/copied/bound into profiles.
 *
 * Honest limits: Android ID is scoped to (device, user, signing key)
 * and changes on factory reset (and if the app signing key changes),
 * so a HWID-bound profile stops working after a reset and must be
 * re-exported. It is a binding identifier, not a secret and not
 * proof of hardware identity against a rooted device.
 *
 * Pure JVM so it is host-unit-testable.
 */
object Hwid {
    const val HEX_LENGTH = 32

    // App salt: domain separation so the HWID cannot be correlated
    // with the same Android ID hashed by another app.
    private const val SALT = "com.trigco.nitrogen|hwid|v1"

    /** Derive the compact (ungrouped) HWID from an Android ID string. */
    fun derive(androidId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$SALT|${androidId.trim().lowercase()}".toByteArray(Charsets.UTF_8))
        return digest.take(HEX_LENGTH / 2)
            .joinToString("") { "%02X".format(it) }
    }

    /**
     * Normalize user-pasted HWID text (any grouping/case/spacing) to
     * the compact 32-char hex form, or null when it is not a valid
     * HWID. Empty input returns "" (meaning: no binding).
     */
    fun normalize(raw: String?): String? {
        if (raw.isNullOrBlank()) return ""
        val compact = raw.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
        // Reject if the paste contained other letters/digits noise:
        // after removing separators (-, space) only hex may remain.
        val stripped = raw.uppercase().filter { it != '-' && !it.isWhitespace() }
        if (stripped != compact) return null
        return compact.takeIf { it.length == HEX_LENGTH }
    }

    fun isValid(raw: String?): Boolean = !normalize(raw).isNullOrEmpty()

    /**
     * Device code for the admin panel (v0.8.55): lowercase hex
     * SHA-256 of the compact HWID exactly as sent to the panel
     * endpoints, matching the worker's `deviceHash`. Shown in
     * Settings so the owner can paste it into panel → Users.
     * Blank HWID gives "" (unavailable).
     */
    fun deviceCode(hwid: String?): String {
        val compact = hwid?.trim().orEmpty()
        if (compact.isEmpty()) return ""
        return MessageDigest.getInstance("SHA-256")
            .digest(compact.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** `XXXX-XXXX-...` grouped display form of a compact HWID. */
    fun format(compact: String): String =
        (normalize(compact) ?: compact.uppercase())
            .chunked(4).joinToString("-")

    /**
     * True when [boundHwid] is empty (unbound) or equals this
     * device's HWID. Comparison is on normalized forms.
     */
    fun matches(boundHwid: String?, deviceHwid: String?): Boolean {
        val bound = normalize(boundHwid) ?: return false
        if (bound.isEmpty()) return true
        val device = normalize(deviceHwid) ?: return false
        return bound == device
    }
}
