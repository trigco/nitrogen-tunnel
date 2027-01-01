package com.trigco.nitrogen.core

import com.trigco.nitrogen.data.ProfileNit
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/**
 * External profile import detection + expansion (pure JVM).
 *
 * One entry point for every way a profile can arrive from outside
 * the app — VIEW/EDIT open-with, SEND/SEND_MULTIPLE share, the
 * in-app file picker, a .zip bundle — so the type decision never
 * drifts between paths.
 *
 * Content wins over name and mime, always: senders disagree wildly
 * (Telegram/WhatsApp hand over opaque content:// URIs typed
 * octet-stream or text/plain, a ".conf" may really be OpenVPN, a
 * ".ovpn" may really be WireGuard, a custom-named .nit may have no
 * extension at all). Extension/mime are only a tie-break hint for
 * borderline text (e.g. a minimal OpenVPN config scoring under the
 * content threshold). Nothing here imports or connects anything;
 * callers park the result in the Home import sheet, preselected,
 * for the user to confirm.
 */
object ProfileImport {

    enum class Kind { NIT, OPENVPN, WIREGUARD, XRAY, ZIP, UNKNOWN }

    /** One importable unit after expansion (zip entry, link, file). */
    data class Item(
        val bytes: ByteArray,
        val fileName: String?,
        val kind: Kind,
    )

    /** A single profile file (same cap ProfileNit enforces). */
    const val MAX_PROFILE_BYTES = ProfileNit.MAX_FILE_BYTES

    /** Outer container cap: a .zip of many small profiles. */
    const val MAX_CONTAINER_BYTES = 16 * 1024 * 1024

    /** Queue guard: one share/zip never floods the import sheet. */
    const val MAX_ITEMS = 50

    private val LINK_SCHEMES = listOf(
        "vless://", "vmess://", "trojan://", "ss://",
        "hysteria2://", "hy2://", "wireguard://", "wg://",
        "socks5h://", "socks5://", "socks4a://", "socks4://",
        "socks://",
        // http(s):// deliberately absent: a URL in shared
        // prose is a web link, not a proxy. A lone http proxy
        // link still detects via XrayConfig.looksLikeLink.
    )

    private val KNOWN_EXTENSIONS = listOf(
        ".nit", ".ovpn", ".conf", ".zip", ".txt", ".json",
    )

    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 'P'.code.toByte() &&
            bytes[1] == 'K'.code.toByte() &&
            ((bytes[2] == 3.toByte() && bytes[3] == 4.toByte()) ||
                (bytes[2] == 5.toByte() && bytes[3] == 6.toByte()) ||
                (bytes[2] == 7.toByte() && bytes[3] == 8.toByte()))

    /**
     * Detect what [bytes] actually is. [fileName]/[mimeType] are
     * hints only and never override a clear content match.
     */
    fun detect(
        bytes: ByteArray,
        fileName: String? = null,
        mimeType: String? = null,
    ): Kind {
        if (bytes.isEmpty()) return Kind.UNKNOWN
        if (isZip(bytes)) return Kind.ZIP
        if (ProfileNit.isNitBytes(bytes)) return Kind.NIT
        val text = decodeText(bytes) ?: return Kind.UNKNOWN
        return detectText(text, fileName, mimeType)
    }

    /** Text-only detection (shared EXTRA_TEXT, zip entries). */
    fun detectText(
        text: String,
        fileName: String? = null,
        mimeType: String? = null,
    ): Kind {
        val t = text.trim().trimStart('\uFEFF').trim()
        if (t.isEmpty()) return Kind.UNKNOWN
        // WireGuard first: a .conf named .ovpn is still WireGuard,
        // and [Interface]/[Peer] never appears in the others.
        if (WireGuardConfig.looksLikeWg(t) ||
            WireGuardConfig.looksLikeLink(t)
        ) {
            return Kind.WIREGUARD
        }
        if (OpenVpnConfig.looksLikeOvpn(t)) return Kind.OPENVPN
        if (XrayConfig.looksLikeLink(t) ||
            XrayConfig.looksLikeJson(t)
        ) {
            return Kind.XRAY
        }
        // A link buried in shared prose / a multi-link list file.
        val links = extractLinks(t)
        if (links.isNotEmpty()) {
            return if (links.all {
                    it.lowercase().startsWith("wireguard://") ||
                        it.lowercase().startsWith("wg://")
                }
            ) {
                Kind.WIREGUARD
            } else {
                Kind.XRAY
            }
        }
        // Borderline content: let name/mime break the tie. A short
        // OpenVPN config ("remote host 1194" + one directive) can
        // score under the content threshold; a real .ovpn name or
        // the OpenVPN mime still identifies it. WireGuard without
        // both sections is invalid anyway, so no tie-break there.
        val ext = extensionOf(fileName)
        val mime = mimeType?.lowercase()?.substringBefore(';')?.trim()
        if ((ext == "ovpn" || ext == "conf" ||
                mime == "application/x-openvpn-profile") &&
            t.lineSequence().any {
                it.trim().lowercase().startsWith("remote ")
            }
        ) {
            return Kind.OPENVPN
        }
        return Kind.UNKNOWN
    }

    fun isImportable(
        bytes: ByteArray,
        fileName: String? = null,
        mimeType: String? = null,
    ): Boolean = when (detect(bytes, fileName, mimeType)) {
        Kind.UNKNOWN -> false
        // A zip only counts if a profile actually lives inside.
        Kind.ZIP -> expand(bytes, fileName, mimeType).isNotEmpty()
        else -> bytes.size <= MAX_PROFILE_BYTES
    }

    /**
     * Expand one arrival into the importable units inside it:
     * a .zip yields one item per profile entry (nested zips one
     * level deep, non-profile entries like ca.crt/README skipped),
     * a multi-link text file yields one item per link, anything
     * else yields itself. Empty = nothing importable inside.
     * Caps entries, per-entry size and total size so a hostile or
     * accidental archive cannot OOM/freeze the app. Entries are
     * never written to disk, so zip path traversal is moot.
     */
    fun expand(
        bytes: ByteArray,
        fileName: String? = null,
        mimeType: String? = null,
        depth: Int = 0,
    ): List<Item> {
        if (bytes.size > MAX_CONTAINER_BYTES) return emptyList()
        val kind = detect(bytes, fileName, mimeType)
        return when (kind) {
            Kind.UNKNOWN -> emptyList()
            Kind.ZIP -> {
                if (depth >= 1) return emptyList()
                expandZip(bytes, depth)
            }
            else -> {
                if (bytes.size > MAX_PROFILE_BYTES) {
                    return emptyList()
                }
                val text = if (kind == Kind.NIT) {
                    null
                } else {
                    decodeText(bytes)
                }
                val links = text?.let { extractLinks(it) }.orEmpty()
                if (links.size > 1) {
                    // Name comes from each link's own fragment.
                    links.take(MAX_ITEMS).map { link ->
                        Item(
                            link.toByteArray(Charsets.UTF_8),
                            null,
                            detectText(link),
                        )
                    }
                } else if (links.size == 1 &&
                    text != null &&
                    text.trim() != links[0]
                ) {
                    // One link inside shared prose: import the
                    // link, not the prose around it.
                    listOf(
                        Item(
                            links[0].toByteArray(Charsets.UTF_8),
                            null,
                            detectText(links[0]),
                        ),
                    )
                } else {
                    listOf(Item(bytes, fileName, kind))
                }
            }
        }
    }

    private fun expandZip(bytes: ByteArray, depth: Int): List<Item> {
        val out = mutableListOf<Item>()
        var total = 0L
        try {
            ZipInputStream(bytes.inputStream()).use { zip ->
                while (out.size < MAX_ITEMS) {
                    val entry = zip.nextEntry ?: break
                    try {
                        if (entry.isDirectory) continue
                        val base = entry.name
                            .substringAfterLast('/')
                            .substringAfterLast('\\')
                        if (base.isBlank() ||
                            base.startsWith(".") ||
                            entry.name.contains("__MACOSX")
                        ) {
                            continue
                        }
                        val data = readCapped(
                            zip, MAX_CONTAINER_BYTES + 1,
                        ) ?: continue
                        total += data.size
                        if (total > MAX_CONTAINER_BYTES) break
                        out += expand(data, base, null, depth + 1)
                    } finally {
                        zip.closeEntry()
                    }
                }
            }
        } catch (_: Exception) {
            // Corrupt/truncated archive: keep whatever parsed.
        }
        return out.take(MAX_ITEMS)
    }

    private fun readCapped(
        input: java.io.InputStream,
        limit: Int,
    ): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() <= limit) {
            val read = input.read(
                buffer, 0,
                minOf(buffer.size, limit - out.size()),
            )
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return if (out.size() > limit) null else out.toByteArray()
    }

    /**
     * Every profile link on its own line (share text, .txt lists).
     * A link inside a sentence still counts when it starts a
     * whitespace-delimited token.
     */
    fun extractLinks(text: String): List<String> {
        val out = mutableListOf<String>()
        for (raw in text.lineSequence()) {
            for (token in raw.trim().split(Regex("\\s+"))) {
                val lower = token.lowercase()
                if (LINK_SCHEMES.any { lower.startsWith(it) }) {
                    out += token.trimEnd('.', ',', ')', ']', '"', '\'')
                }
            }
        }
        return out
    }

    /**
     * Human profile name suggested by a file/entry name: known
     * extension stripped (any case), underscores become spaces,
     * pure-number/dash names (Telegram renames) rejected so the
     * caller can fall back to a type label. Null = no suggestion.
     * The import sheet shows it in an editable name field; this
     * never overrides a name the user typed.
     */
    fun suggestedName(fileName: String?): String? {
        var name = fileName?.trim()
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?: return null
        for (ext in KNOWN_EXTENSIONS) {
            if (name.endsWith(ext, ignoreCase = true)) {
                name = name.dropLast(ext.length)
                break
            }
        }
        name = name.replace('_', ' ').trim()
            .trim('.', ' ', '-')
        if (name.isBlank() ||
            name.all { it.isDigit() || it == '-' || it == ' ' }
        ) {
            return null
        }
        return name.take(60).trim()
    }

    private fun extensionOf(fileName: String?): String? =
        fileName?.substringAfterLast('.', "")
            ?.lowercase()
            ?.takeIf { it.isNotBlank() && it.length <= 8 }

    /**
     * UTF-8 text or null when the bytes are really binary (NUL /
     * control heavy) — binary junk must not "detect" as a config
     * just because replacement chars happen to contain a keyword.
     */
    fun decodeText(bytes: ByteArray): String? {
        val text = bytes.toString(Charsets.UTF_8)
        var controls = 0
        for (c in text) {
            if (c == '\u0000' || (c < ' ' && c != '\n' &&
                    c != '\r' && c != '\t')
            ) {
                controls++
            }
        }
        if (controls > 0 && controls * 20 > text.length) return null
        if (text.contains('\u0000')) return null
        return text.trimStart('\uFEFF')
    }
}
