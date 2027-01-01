package com.trigco.nitrogen.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.ZipInputStream

/**
 * External-file .ovpn import (slice D): configs that reference
 * ca.crt / client.crt / client.key / ta.key / client.p12 instead
 * of inlining them. The referenced files are inlined at import
 * time, so the stored profile is one self-contained config text
 * and the existing Keystore AES-GCM encryption of ovpnConfig in
 * ProfileStore covers the private key / p12 too — no loose files
 * are kept on disk, and export/panel delivery need no sidecars.
 *
 * Pure JVM (zip + base64 from java.*) so it is unit-testable.
 * Every failure names the exact file so the user knows what to
 * select next; nothing is silently dropped.
 */
object OvpnExternalFiles {

    /** One file directive found in a config. */
    data class Ref(
        val directive: String,
        val path: String,
        val line: Int,
        /** tls-auth key direction ("0"/"1"), when present. */
        val direction: String? = null,
    ) {
        val fileName: String get() = path.replace('\\', '/')
            .substringAfterLast('/')
        /** auth-user-pass file is optional: missing = type creds. */
        val optional: Boolean get() = directive == "auth-user-pass"
    }

    data class Resolved(
        val config: String,
        /** Display names inlined, in config order. */
        val inlinedFiles: List<String>,
    )

    data class ZipBundle(
        /** (entry name, config text) for every .ovpn in the zip. */
        val configs: List<Pair<String, String>>,
        /** Every non-config entry, keyed by entry path. */
        val files: Map<String, ByteArray>,
    )

    private val FILE_DIRECTIVES = setOf(
        "ca", "cert", "key", "tls-auth", "tls-crypt",
        "tls-crypt-v2", "pkcs12", "extra-certs", "crl-verify", "dh",
    )
    private val INLINE_TAGS = FILE_DIRECTIVES + "auth-user-pass"

    const val MAX_COMPANION_BYTES = 512 * 1024
    const val MAX_ZIP_ENTRIES = 128
    const val MAX_ZIP_TOTAL_BYTES = 8 * 1024 * 1024

    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() &&
            bytes[1] == 'K'.code.toByte() &&
            (bytes[2].toInt() == 3 || bytes[2].toInt() == 5 ||
                bytes[2].toInt() == 7)

    /**
     * All external file references, including inside
     * <connection> blocks. Inline blocks are skipped.
     */
    fun refs(text: String): List<Ref> {
        val out = mutableListOf<Ref>()
        var inBlock: String? = null
        for ((index, raw) in text.removePrefix("\uFEFF")
            .lines().withIndex()) {
            val line = raw.trim()
            if (inBlock != null) {
                if (line.equals("</$inBlock>", ignoreCase = true)) {
                    inBlock = null
                } else if (inBlock == "connection") {
                    refOf(line, index + 1)?.let { out += it }
                }
                continue
            }
            if (line.isEmpty() || line.startsWith("#") ||
                line.startsWith(";")) continue
            val tag = inlineTag(line)
            if (tag != null) {
                inBlock = tag
                continue
            }
            refOf(line, index + 1)?.let { out += it }
        }
        return out
    }

    private fun inlineTag(line: String): String? {
        if (!line.startsWith("<") || !line.endsWith(">") ||
            line.startsWith("</")) return null
        val tag = line.drop(1).dropLast(1).trim().lowercase()
        return tag.takeIf {
            it in INLINE_TAGS || it == "connection" ||
                it == "secret"
        }
    }

    private fun refOf(line: String, lineNo: Int): Ref? {
        val parts = splitDirective(line)
        val head = parts.firstOrNull()?.lowercase() ?: return null
        if (head !in FILE_DIRECTIVES && head != "auth-user-pass") {
            return null
        }
        val arg = parts.getOrNull(1) ?: return null
        if (arg.isEmpty() || arg == "[inline]") return null
        val direction = if (head == "tls-auth") {
            parts.getOrNull(2)?.takeIf { it == "0" || it == "1" }
        } else {
            null
        }
        return Ref(head, arg, lineNo, direction)
    }

    /** Required refs with no matching file in [files]. */
    fun missing(
        text: String,
        files: Map<String, ByteArray>,
    ): List<Ref> = refs(text).filter {
        !it.optional && match(it, files) == null
    }

    /**
     * Inline every referenced file. Throws [OpenVpnConfig
     * .ConfigException] naming ALL missing files at once, or the
     * one file whose content does not fit its directive.
     */
    fun resolve(
        text: String,
        files: Map<String, ByteArray>,
    ): Resolved {
        val allRefs = refs(text)
        if (allRefs.isEmpty()) return Resolved(text, emptyList())
        val missingRefs = allRefs.filter {
            !it.optional && match(it, files) == null
        }
        if (missingRefs.isNotEmpty()) {
            val names = missingRefs.joinToString(", ") {
                "\"${it.fileName}\" (${it.directive}, " +
                    "line ${it.line})"
            }
            throw OpenVpnConfig.ConfigException(
                "Missing file${if (missingRefs.size > 1) "s" else ""}: " +
                    "$names. Select " +
                    (if (missingRefs.size > 1) "them" else "it") +
                    " together with the .ovpn, or import a .zip " +
                    "containing everything.",
            )
        }
        // A file directive plus an inline block for the same tag
        // is ambiguous; refuse instead of guessing which wins.
        val inlinePresent = INLINE_TAGS.filter { tag ->
            text.contains("<$tag>", ignoreCase = true)
        }.toSet()
        for (ref in allRefs) {
            if (ref.directive in inlinePresent) {
                throw OpenVpnConfig.ConfigException(
                    "Config has both \"${ref.directive} " +
                        "${ref.path}\" and an inline " +
                        "<${ref.directive}> block — keep only one.",
                )
            }
        }
        val existingDirection = text.lineSequence()
            .map { splitDirective(it.trim()) }
            .firstOrNull {
                it.firstOrNull()?.lowercase() == "key-direction"
            }?.getOrNull(1)
        val inlined = mutableListOf<String>()
        var directionToAdd: String? = null
        val out = StringBuilder()
        var inBlock: String? = null
        for ((index, raw) in text.removePrefix("\uFEFF")
            .lines().withIndex()) {
            val line = raw.trim()
            if (inBlock != null && inBlock != "connection") {
                out.appendLine(raw)
                if (line.equals("</$inBlock>", ignoreCase = true)) {
                    inBlock = null
                }
                continue
            }
            val tag = if (inBlock == null) inlineTag(line) else null
            if (tag != null) {
                inBlock = tag
                out.appendLine(raw)
                continue
            }
            if (inBlock == "connection" &&
                line.equals("</connection>", ignoreCase = true)) {
                inBlock = null
                out.appendLine(raw)
                continue
            }
            val ref = refOf(line, index + 1)
            if (ref == null) {
                out.appendLine(raw)
                continue
            }
            val indent = raw.takeWhile { it == ' ' || it == '\t' }
            if (ref.optional) {
                val found = match(ref, files)
                if (found == null) {
                    // No creds file: bare directive, the form's
                    // username/password fields take over.
                    out.appendLine("${indent}auth-user-pass")
                } else {
                    val creds = found.second
                        .toString(Charsets.UTF_8)
                        .removePrefix("\uFEFF").lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    if (creds.size < 2) {
                        throw OpenVpnConfig.ConfigException(
                            "\"${ref.fileName}\" should contain " +
                                "username on line 1 and password " +
                                "on line 2.",
                        )
                    }
                    out.appendLine("$indent<auth-user-pass>")
                    out.appendLine(indent + creds[0])
                    out.appendLine(indent + creds[1])
                    out.appendLine("$indent</auth-user-pass>")
                    inlined += ref.fileName
                }
                continue
            }
            val (matchedName, bytes) = match(ref, files)!!
            if (bytes.size > MAX_COMPANION_BYTES) {
                throw OpenVpnConfig.ConfigException(
                    "\"${ref.fileName}\" is too large " +
                        "(over ${MAX_COMPANION_BYTES / 1024} KB).",
                )
            }
            val body = inlineBody(ref, bytes)
            out.appendLine("$indent<${ref.directive}>")
            body.lineSequence().forEach { out.appendLine(indent + it) }
            out.appendLine("$indent</${ref.directive}>")
            inlined += matchedName.substringAfterLast('/')
            if (ref.direction != null) {
                when {
                    existingDirection == null ->
                        directionToAdd = ref.direction
                    existingDirection != ref.direction ->
                        throw OpenVpnConfig.ConfigException(
                            "\"tls-auth ${ref.path} " +
                                "${ref.direction}\" conflicts with " +
                                "\"key-direction " +
                                "$existingDirection\" in the config.",
                        )
                }
            }
        }
        if (directionToAdd != null) {
            out.appendLine("key-direction $directionToAdd")
        }
        return Resolved(out.toString(), inlined)
    }

    /** PEM/base64 body for one directive, content-checked. */
    private fun inlineBody(ref: Ref, bytes: ByteArray): String {
        fun fail(want: String): Nothing =
            throw OpenVpnConfig.ConfigException(
                "\"${ref.fileName}\" does not look like $want " +
                    "for \"${ref.directive}\" — check the file " +
                    "you selected.",
            )
        val text = bytes.toString(Charsets.UTF_8)
            .removePrefix("\uFEFF").replace("\r\n", "\n")
            .replace('\r', '\n').trim()
        fun pemBlocks(label: String): List<String> =
            Regex(
                "-----BEGIN $label-----.*?-----END $label-----",
                RegexOption.DOT_MATCHES_ALL,
            ).findAll(text).map { it.value.trim() }.toList()
        fun derWrap(label: String): String {
            // Binary DER (cert/crl/dh exported without PEM armor).
            if (bytes.isEmpty() || bytes[0].toInt() != 0x30) {
                fail("a PEM or DER file")
            }
            val b64 = Base64.getMimeEncoder(64, "\n".toByteArray())
                .encodeToString(bytes)
            return "-----BEGIN $label-----\n$b64\n" +
                "-----END $label-----"
        }
        return when (ref.directive) {
            "ca", "cert", "extra-certs" -> {
                val blocks = pemBlocks("CERTIFICATE")
                when {
                    blocks.isNotEmpty() -> blocks.joinToString("\n")
                    text.contains("PRIVATE KEY") ->
                        fail("a certificate (it is a private key)")
                    else -> derWrap("CERTIFICATE")
                }
            }
            "key" -> when {
                text.contains("BEGIN ENCRYPTED PRIVATE KEY") ->
                    throw OpenVpnConfig.ConfigException(
                        "\"${ref.fileName}\" is passphrase-" +
                            "protected. Decrypt it first " +
                            "(openssl pkcs8 -topk8 -nocrypt) " +
                            "and import the decrypted key.",
                    )
                text.contains("BEGIN OPENSSH PRIVATE KEY") ->
                    throw OpenVpnConfig.ConfigException(
                        "\"${ref.fileName}\" is an OpenSSH-format " +
                            "key. Convert it to PEM first " +
                            "(ssh-keygen -p -m PEM).",
                    )
                else -> pemBlocks("PRIVATE KEY").firstOrNull()
                    ?: pemBlocks("RSA PRIVATE KEY").firstOrNull()
                    ?: pemBlocks("EC PRIVATE KEY").firstOrNull()
                    ?: fail("a private key")
            }
            "tls-auth", "tls-crypt", "tls-crypt-v2" -> {
                val block = pemBlocks("OpenVPN Static key V1")
                    .firstOrNull()
                when {
                    block != null -> block
                    // Raw hex static key (some providers ship it).
                    Regex("^[0-9a-fA-F\\s]+$").matches(text) &&
                        text.replace(Regex("\\s"), "").length == 512 -> {
                        val hex = text.replace(Regex("\\s"), "")
                            .lowercase()
                        val lines = hex.chunked(32)
                            .joinToString("\n")
                        "-----BEGIN OpenVPN Static key V1-----\n" +
                            lines +
                            "\n-----END OpenVPN Static key V1-----"
                    }
                    else -> fail("an OpenVPN static key")
                }
            }
            "pkcs12" -> {
                if (bytes.isEmpty() || bytes[0].toInt() != 0x30) {
                    fail("a PKCS#12 (.p12/.pfx) file")
                }
                Base64.getMimeEncoder(64, "\n".toByteArray())
                    .encodeToString(bytes)
            }
            "crl-verify" -> pemBlocks("X509 CRL").firstOrNull()
                ?: derWrap("X509 CRL")
            "dh" -> pemBlocks("DH PARAMETERS").firstOrNull()
                ?: derWrap("DH PARAMETERS")
            else -> fail("a supported file")
        }
    }

    /**
     * Find [ref] in [files]: exact path, then path suffix, then
     * unique basename — all case-insensitive, \ and / equal.
     * Ambiguous basename with different contents is an error
     * naming the file, never a coin flip.
     */
    private fun match(
        ref: Ref,
        files: Map<String, ByteArray>,
    ): Pair<String, ByteArray>? {
        if (files.isEmpty()) return null
        val wanted = normalize(ref.path)
        val entries = files.entries.map {
            normalize(it.key) to it
        }
        entries.firstOrNull { it.first == wanted }
            ?.let { return it.second.key to it.second.value }
        val suffix = entries.filter {
            it.first.endsWith("/$wanted") ||
                wanted.endsWith("/" + it.first)
        }
        if (suffix.size == 1) {
            return suffix[0].second.key to suffix[0].second.value
        }
        val base = wanted.substringAfterLast('/')
        val byBase = entries.filter {
            it.first.substringAfterLast('/') == base
        }
        if (byBase.isEmpty()) return null
        val distinct = byBase.distinctBy {
            it.second.value.contentHashCode()
        }
        if (distinct.size > 1) {
            throw OpenVpnConfig.ConfigException(
                "Several different files are named " +
                    "\"${ref.fileName}\" — import a .zip that " +
                    "keeps the folder structure so " +
                    "\"${ref.path}\" matches exactly.",
            )
        }
        return byBase[0].second.key to byBase[0].second.value
    }

    private fun normalize(path: String): String = path
        .replace('\\', '/').trim().trim('"', '\'')
        .removePrefix("./").lowercase()

    /**
     * Read a .zip in memory (never extracted to disk, so zip
     * path traversal is a non-issue). Caps guard zip bombs.
     */
    fun readZip(bytes: ByteArray): ZipBundle {
        val configs = mutableListOf<Pair<String, String>>()
        val files = linkedMapOf<String, ByteArray>()
        var total = 0L
        var count = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    count++
                    if (count > MAX_ZIP_ENTRIES) {
                        throw OpenVpnConfig.ConfigException(
                            "Zip has too many files " +
                                "(over $MAX_ZIP_ENTRIES).",
                        )
                    }
                    val name = entry.name.replace('\\', '/')
                    if (entry.isDirectory ||
                        name.startsWith("__MACOSX/") ||
                        name.substringAfterLast('/')
                            .startsWith("._")) {
                        zip.closeEntry()
                        continue
                    }
                    val data = readCapped(zip, MAX_COMPANION_BYTES)
                    total += data.size
                    if (total > MAX_ZIP_TOTAL_BYTES) {
                        throw OpenVpnConfig.ConfigException(
                            "Zip contents are too large " +
                                "(over ${MAX_ZIP_TOTAL_BYTES / 1024 / 1024} MB).",
                        )
                    }
                    if (name.lowercase().endsWith(".ovpn")) {
                        configs += name to data
                            .toString(Charsets.UTF_8)
                            .removePrefix("\uFEFF")
                    } else {
                        files[name] = data
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: OpenVpnConfig.ConfigException) {
            throw e
        } catch (e: Exception) {
            throw OpenVpnConfig.ConfigException(
                "That .zip could not be read: ${e.message}",
            )
        }
        if (configs.isEmpty()) {
            val found = files.keys.take(6)
                .joinToString(", ") { it.substringAfterLast('/') }
            throw OpenVpnConfig.ConfigException(
                "Zip contains no .ovpn config" +
                    if (found.isEmpty()) "." else " (found: $found).",
            )
        }
        return ZipBundle(configs, files)
    }

    private fun readCapped(
        zip: ZipInputStream,
        cap: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = zip.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > cap) {
                throw OpenVpnConfig.ConfigException(
                    "A file in the zip is too large " +
                        "(over ${cap / 1024} KB).",
                )
            }
        }
        return out.toByteArray()
    }

    /** Quote-aware directive split (same rules as OpenVpnConfig). */
    private fun splitDirective(line: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        for (c in line) {
            when {
                quote != null -> {
                    if (c == quote) quote = null
                    else current.append(c)
                }
                c == '"' || c == '\'' -> quote = c
                c == ' ' || c == '\t' -> {
                    if (current.isNotEmpty()) {
                        out += current.toString()
                        current.clear()
                    }
                }
                else -> current.append(c)
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }
}
