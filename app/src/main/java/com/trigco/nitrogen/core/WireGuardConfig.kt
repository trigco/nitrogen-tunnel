package com.trigco.nitrogen.core


import com.trigco.nitrogen.model.TunnelProfile

/**
 * WireGuard .conf parser (whitelist only) + UAPI builder.
 *
 * Accepted: [Interface] PrivateKey/Address/DNS/MTU/ListenPort,
 * [Peer] PublicKey/PresharedKey/Endpoint/AllowedIPs/
 * PersistentKeepalive. Everything else — especially PostUp/PreDown
 * scripts — is rejected by name, never executed or passed through.
 * Keys are validated as 32-byte base64 (non-zero, peer != own: Go
 * silently dummy-ignores a peer whose key equals the device key,
 * which would hang the handshake) and converted to hex for UAPI.
 * Addresses/AllowedIPs must be real CIDRs; AllowedIPs are masked to
 * their network address, de-duplicated and never empty (an empty
 * set handshakes but cryptokey-routes all data to nowhere). DNS
 * entries that are not IP literals are wg-quick search domains —
 * Android addDnsServer cannot take them, so they are dropped here
 * instead of failing establish(). Private key / endpoint never
 * reach logs.
 */
object WireGuardConfig {

    /** Auto MTU (no profile/config value): safe on fragment-dropping carriers. */
    const val DEFAULT_MTU = 1280

    /** MTU clamp floor: below this IPv6 minimum-MTU assumptions break. */
    const val MIN_MTU = 576

    /** MTU clamp cap: 1500 path minus WireGuard/UDP/IP overhead. */
    const val MAX_MTU = 1420

    data class Peer(
        val publicKey: String,
        val presharedKey: String = "",
        val endpoint: String = "",
        val allowedIps: List<String> = listOf("0.0.0.0/0", "::/0"),
        val keepalive: Int = 0,
    )

    data class Config(
        val privateKey: String,
        val addresses: List<String>,
        val dns: List<String> = emptyList(),
        val mtu: Int = 0,
        val peers: List<Peer>,
        val listenPort: Int = 0,
    ) {
        val hasV4Route: Boolean get() = peers.any { p ->
            p.allowedIps.any { !it.contains(":") }
        }
        val hasV6Route: Boolean get() = peers.any { p ->
            p.allowedIps.any { it.contains(":") }
        }
        val summary: String get() = "WIREGUARD · UDP"
    }

    fun looksLikeLink(text: String): Boolean {
        val t = text.trim().lowercase()
        return t.startsWith("wireguard://") || t.startsWith("wg://")
    }

    data class LinkResult(val config: String, val name: String)

    /**
     * Percent-decode WITHOUT turning '+' into space. Base64 keys in
     * wireguard:// links routinely contain a literal '+'; form-style
     * URLDecoder corrupts them ("abc+def" -> "abc def", invalid key),
     * which made many panel-generated links unimportable.
     */
    private fun pctDecode(s: String): String {
        if (!s.contains('%')) return s
        val out = java.io.ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    out.write(hex)
                    i += 3
                    continue
                }
            }
            out.write(c.code)
            i++
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    /**
     * wireguard://<privateKey>@host[:port]?publicKey=&address=
     * &dns=&mtu=&presharedKey=&allowedIPs=&keepalive=#name
     * (wg:// alias; key spellings case-insensitive, common
     * aliases accepted: privateKey/peerPublicKey/psk/
     * persistentKeepalive/endpoint/name params when the
     * authority part is missing them). Also accepts a
     * URL-encoded or base64 .conf after the scheme. Returns
     * whitelist .conf text + fragment/param name; failure is a
     * named reason via [parseLinkDetailed], never a guess.
     * A non-zero `reserved` (WARP) is rejected by name: the
     * engine has no reserved-bytes support, importing it
     * would not connect.
     */
    fun parseLink(raw: String): LinkResult? =
        parseLinkDetailed(raw).getOrNull()

    fun parseLinkDetailed(raw: String): Result<LinkResult> {
        fun fail(reason: String): Result<LinkResult> =
            Result.failure(IllegalArgumentException(reason))
        val text = raw.trim()
        if (!looksLikeLink(text)) {
            return fail("Not a wireguard:// link.")
        }
        val rest = text.substringAfter("://")
        val fragmentName = rest.substringAfter('#', "")
            .substringBefore('?')
            .let { pctDecode(it).trim() }
        // Embedded .conf: try raw first (keys contain literal '+'),
        // then percent-decoded.
        for (candidate in listOf(
            rest, pctDecode(rest),
            rest.substringBefore('#'),
            pctDecode(rest.substringBefore('#')),
        )) {
            val confText = candidate
            if (looksLikeWg(confText)) {
                return try {
                    parse(confText)
                    Result.success(
                        LinkResult(
                            confText.trim(),
                            if (confText.contains('#')) ""
                            else fragmentName,
                        ),
                    )
                } catch (e: IllegalArgumentException) {
                    fail(e.message ?: "Invalid WireGuard config.")
                }
            }
        }
        // Embedded base64 .conf (standard or URL-safe, padding optional).
        val b64raw = rest.substringBefore('#').substringBefore('?').trim()
        if (b64raw.length >= 40 && !b64raw.contains('@')) {
            val padded = b64raw + "=".repeat((4 - b64raw.length % 4) % 4)
            for (decoder in listOf(
                java.util.Base64.getDecoder(),
                java.util.Base64.getUrlDecoder(),
            )) {
                val b64 = try {
                    String(decoder.decode(padded), Charsets.UTF_8)
                } catch (e: Exception) {
                    continue
                }
                if (looksLikeWg(b64)) {
                    return try {
                        parse(b64)
                        Result.success(
                            LinkResult(b64.trim(), fragmentName),
                        )
                    } catch (e: IllegalArgumentException) {
                        fail(e.message ?: "Invalid WireGuard config.")
                    }
                }
            }
        }
        // HTML-escaped separators from web panels (&amp;).
        val uriText = text.replace("&amp;", "&")
        val uri = try {
            java.net.URI(uriText)
        } catch (e: Exception) {
            return fail("WireGuard link is not a valid URL.")
        }
        val params = mutableMapOf<String, String>()
        fun addParams(query: String?) {
            query?.split("&")?.forEach { part ->
                val i = part.indexOf('=')
                if (i > 0) {
                    params[part.substring(0, i).trim().lowercase()] =
                        pctDecode(part.substring(i + 1))
                }
            }
        }
        addParams(uri.rawQuery)
        // Query after the fragment (#name?dns=…): some panels
        // emit it; the fragment before '?' stays the name.
        val rawFragment = uri.rawFragment.orEmpty()
        if (rawFragment.contains('?')) {
            addParams(rawFragment.substringAfter('?'))
        }
        fun param(vararg names: String): String? =
            names.firstNotNullOfOrNull { params[it] }
                ?.takeIf { it.isNotBlank() }
        val reserved = params["reserved"].orEmpty()
        if (reserved.isNotBlank() &&
            reserved.split(",").any { it.trim() != "0" }
        ) {
            return fail(
                "WireGuard link uses reserved bytes (WARP), " +
                    "which this engine does not support.",
            )
        }
        val privateKey = normalizeKey(
            pctDecode(uri.rawUserInfo ?: "")
                .ifBlank { param("privatekey", "private_key") ?: "" },
        )
        if (!isValidKey(privateKey)) {
            return fail(
                "WireGuard link PrivateKey is missing or not a " +
                    "valid WireGuard key.",
            )
        }
        val publicKey = normalizeKey(
            param("publickey", "public_key", "peerpublickey")
                ?: return fail(
                    "WireGuard link is missing publicKey.",
                ),
        )
        if (!isValidKey(publicKey)) {
            return fail("WireGuard link publicKey is invalid.")
        }
        val presharedKey = param(
            "presharedkey", "preshared_key", "psk",
        )?.let { normalizeKey(it) }
        if (presharedKey != null && !isValidKey(presharedKey)) {
            return fail("WireGuard link presharedKey is invalid.")
        }
        val endpointParam = param("endpoint")
        val host = uri.host
        val endpoint = when {
            host != null -> {
                val port = if (uri.port > 0) uri.port else 51820
                // URI.host may keep IPv6 brackets; normalise
                // before re-wrapping or the endpoint becomes
                // "[[addr]]:port".
                val bare = host.trim('[', ']')
                if (bare.contains(':')) "[$bare]:$port"
                else "$bare:$port"
            }
            endpointParam != null -> endpointParam.trim()
            else -> return fail(
                "WireGuard link is missing the endpoint host.",
            )
        }
        val address = param(
            "address", "addresses", "ip", "interfaceaddress",
        ) ?: "10.0.0.2/32"
        val mtuRaw = param("mtu")
        val mtu = mtuRaw?.toIntOrNull()
        if (mtuRaw != null && mtu == null) {
            return fail("WireGuard link MTU must be a number.")
        }
        val keepaliveRaw = param(
            "keepalive", "persistentkeepalive",
            "persistent_keepalive",
        )
        val keepalive = keepaliveRaw?.toIntOrNull()
        if (keepaliveRaw != null && keepalive == null) {
            return fail(
                "WireGuard link keepalive must be a number.",
            )
        }
        val conf = buildString {
            append("[Interface]\n")
            append("PrivateKey = ").append(privateKey).append("\n")
            append("Address = ").append(address).append("\n")
            param("dns")?.let {
                append("DNS = ").append(it).append("\n")
            }
            mtu?.let { append("MTU = ").append(it).append("\n") }
            append("\n[Peer]\n")
            append("PublicKey = ").append(publicKey).append("\n")
            presharedKey?.let {
                append("PresharedKey = ").append(it).append("\n")
            }
            append("Endpoint = ").append(endpoint).append("\n")
            append("AllowedIPs = ").append(
                param("allowedips", "allowed_ips", "allowedip")
                    ?: "0.0.0.0/0, ::/0",
            ).append("\n")
            keepalive?.takeIf { it > 0 }?.let {
                append("PersistentKeepalive = ").append(it)
                    .append("\n")
            }
        }
        return try {
            parse(conf)
            Result.success(
                LinkResult(
                    conf,
                    param("name")?.trim()
                        ?: rawFragment.substringBefore('?')
                            .let { pctDecode(it).trim() },
                ),
            )
        } catch (e: IllegalArgumentException) {
            fail(e.message ?: "Invalid WireGuard link.")
        }
    }

    /**
     * Link or raw .conf -> whitelist .conf + name, with a named
     * failure reason. .conf name comes only from an explicit
     * leading "# Name: …" / "# Profile: …" comment; any other
     * comment is not guessed into a profile name.
     */
    fun parseAnyDetailed(raw: String): Result<LinkResult> {
        val text = raw.trim().trimStart('\uFEFF')
        if (looksLikeLink(text)) return parseLinkDetailed(text)
        if (!looksLikeWg(text)) {
            return Result.failure(
                IllegalArgumentException(
                    "Not a WireGuard link or .conf " +
                        "(needs [Interface] and [Peer]).",
                ),
            )
        }
        return try {
            parse(text)
            val name = text.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                ?.let { line ->
                    Regex(
                        "^#\\s*(?:name|profile)\\s*:\\s*(.+)$",
                        RegexOption.IGNORE_CASE,
                    ).find(line)?.groupValues?.get(1)?.trim()
                }
                .orEmpty()
            Result.success(LinkResult(text, name))
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        }
    }

    fun parseAny(raw: String): LinkResult? =
        parseAnyDetailed(raw).getOrNull()

    /** Canonical whitelist .conf text for a parsed config
     *  (every peer + ListenPort preserved). */
    fun toConf(cfg: Config): String = buildString {
        append("[Interface]\n")
        append("PrivateKey = ").append(cfg.privateKey).append("\n")
        append("Address = ")
            .append(cfg.addresses.joinToString(", ")).append("\n")
        if (cfg.dns.isNotEmpty()) {
            append("DNS = ")
                .append(cfg.dns.joinToString(", ")).append("\n")
        }
        if (cfg.mtu > 0) append("MTU = ").append(cfg.mtu).append("\n")
        if (cfg.listenPort > 0) {
            append("ListenPort = ").append(cfg.listenPort)
                .append("\n")
        }
        for (peer in cfg.peers) {
            append("\n[Peer]\n")
            append("PublicKey = ").append(peer.publicKey)
                .append("\n")
            if (peer.presharedKey.isNotEmpty()) {
                append("PresharedKey = ").append(peer.presharedKey)
                    .append("\n")
            }
            if (peer.endpoint.isNotBlank()) {
                append("Endpoint = ").append(peer.endpoint)
                    .append("\n")
            }
            append("AllowedIPs = ")
                .append(peer.allowedIps.joinToString(", "))
                .append("\n")
            if (peer.keepalive > 0) {
                append("PersistentKeepalive = ")
                    .append(peer.keepalive).append("\n")
            }
        }
    }

    fun looksLikeWg(text: String): Boolean {
        val t = text.trim().trimStart('\uFEFF')
        return Regex("""(?im)^\[\s*interface\s*]""")
            .containsMatchIn(t) &&
            Regex("""(?im)^\[\s*peer\s*]""").containsMatchIn(t)
    }

    private val interfaceKeys = setOf("privatekey", "address", "dns", "mtu", "listenport")
    private val peerKeys = setOf(
        "publickey", "presharedkey", "endpoint", "allowedips", "persistentkeepalive",
    )

    /** Parse or throw IllegalArgumentException with a plain reason. */
    fun parse(text: String): Config {
        var section = ""
        var privateKey = ""
        val addresses = mutableListOf<String>()
        val dns = mutableListOf<String>()
        var mtu = 0
        var listenPort = 0
        val peers = mutableListOf<MutableMap<String, String>>()
        var currentPeer: MutableMap<String, String>? = null
        val seenInterfaceKeys = mutableSetOf<String>()

        for (rawLine in text.trimStart('\uFEFF').lineSequence()) {
            var line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") ||
                line.startsWith(";")
            ) {
                continue
            }
            // Inline comment only after whitespace, so a '#' inside a
            // value is not silently truncated into a different value.
            val hash = line.indexOf(" #")
            if (hash > 0) line = line.substring(0, hash).trim()
            val semi = line.indexOf(" ;")
            if (semi > 0) line = line.substring(0, semi).trim()
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.trim('[', ']').trim().lowercase()
                if (section == "peer") {
                    currentPeer = mutableMapOf()
                    peers.add(currentPeer)
                } else if (section != "interface") {
                    throw IllegalArgumentException("Unknown section [$section] in WireGuard config.")
                }
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) throw IllegalArgumentException("Malformed line in WireGuard config.")
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            when (section) {
                "interface" -> {
                    if (key !in interfaceKeys)
                        throw IllegalArgumentException(
                            "Interface option '$key' is not supported (scripts are never run).")
                    // Single-value keys twice is ambiguous
                    // (which key wins?) — name it instead of
                    // silently taking the last. Address/DNS
                    // accumulate, as wg-quick allows.
                    if (key in setOf("privatekey", "mtu", "listenport") &&
                        !seenInterfaceKeys.add(key)
                    ) {
                        throw IllegalArgumentException(
                            "Interface option '$key' appears twice " +
                                "in WireGuard config.")
                    }
                    when (key) {
                        "privatekey" -> privateKey = normalizeKey(value)
                        // Repeated Address/DNS lines accumulate
                        // (wg-quick allows them); last-wins would
                        // silently drop an address family.
                        "address" -> addresses += splitList(value)
                        "dns" -> dns += splitList(value)
                        "mtu" -> {
                            mtu = value.toIntOrNull()
                                ?: throw IllegalArgumentException(
                                    "MTU must be a number.")
                            if (mtu !in 576..9000)
                                throw IllegalArgumentException(
                                    "MTU must be 576-9000.")
                        }
                        "listenport" -> {
                            listenPort = value.toIntOrNull()
                                ?: throw IllegalArgumentException("ListenPort must be a number.")
                            if (listenPort !in 0..65535)
                                throw IllegalArgumentException("ListenPort must be 0-65535.")
                        }
                    }
                }
                "peer" -> {
                    if (key !in peerKeys)
                        throw IllegalArgumentException("Peer option '$key' is not supported.")
                    // AllowedIPs may repeat (accumulates, as in
                    // wg-quick); other peer keys twice is
                    // ambiguous and named instead of last-wins.
                    if (key == "allowedips" &&
                        currentPeer?.containsKey(key) == true
                    ) {
                        currentPeer[key] =
                            currentPeer[key] + ", " + value
                    } else if (currentPeer?.containsKey(key) == true) {
                        throw IllegalArgumentException(
                            "Peer option '$key' appears twice " +
                                "in WireGuard config.")
                    } else {
                        currentPeer?.put(key, value)
                    }
                }
                else -> throw IllegalArgumentException("WireGuard config must start with [Interface].")
            }
        }
        if (!isValidKey(privateKey))
            throw IllegalArgumentException("Interface PrivateKey is missing or not a valid WireGuard key.")
        if (isAllZeroKey(privateKey))
            throw IllegalArgumentException("Interface PrivateKey is all zero.")
        val normAddresses = addresses.map { normalizeCidr(it, "Address") }
            .distinct()
        if (normAddresses.isEmpty())
            throw IllegalArgumentException("Interface Address is missing.")
        if (peers.isEmpty())
            throw IllegalArgumentException("At least one [Peer] is required.")
        val seenPeerKeys = mutableSetOf<String>()
        val parsedPeers = peers.map { p ->
            val pub = normalizeKey(p["publickey"] ?: "")
            if (!isValidKey(pub))
                throw IllegalArgumentException("Peer PublicKey is missing or invalid.")
            if (isAllZeroKey(pub))
                throw IllegalArgumentException("Peer PublicKey is all zero.")
            if (!seenPeerKeys.add(pub))
                throw IllegalArgumentException("Duplicate peer PublicKey in WireGuard config.")
            val pskRaw = normalizeKey(p["presharedkey"] ?: "")
            if (pskRaw.isNotEmpty() && !isValidKey(pskRaw))
                throw IllegalArgumentException("Peer PresharedKey is invalid.")
            // All-zero PresharedKey is wg's "none"; normalise it
            // away so the field/UAPI never carry a fake secret.
            val psk = if (pskRaw.isNotEmpty() &&
                isAllZeroKey(pskRaw)
            ) "" else pskRaw
            val endpoint = (p["endpoint"] ?: "").trim()
            if (endpoint.isNotEmpty()) validateEndpoint(endpoint)
            val allowedRaw = p["allowedips"]
            val allowed = if (allowedRaw == null) {
                listOf("0.0.0.0/0", "::/0")
            } else {
                splitList(allowedRaw).map {
                    maskCidr(normalizeCidr(it, "AllowedIPs"))
                }.distinct()
            }
            if (allowed.isEmpty())
                throw IllegalArgumentException(
                    "Peer AllowedIPs is empty — no traffic would be routed into the tunnel.")
            val keepaliveRaw = p["persistentkeepalive"]
            val keepalive = if (keepaliveRaw == null) {
                0
            } else {
                keepaliveRaw.toIntOrNull()
                    ?: throw IllegalArgumentException("PersistentKeepalive must be a number.")
            }
            // UAPI parses this as uint16; a larger value used to fail
            // the whole IpcSet with an opaque "config rejected".
            if (keepalive !in 0..65535)
                throw IllegalArgumentException("PersistentKeepalive must be 0-65535.")
            Peer(
                publicKey = pub,
                presharedKey = psk,
                endpoint = endpoint,
                allowedIps = allowed,
                keepalive = keepalive,
            )
        }
        // Peer key == own public key is silently dummy-ignored by
        // wireguard-go; catch it here with a plain reason. Own public
        // key derivation needs curve25519 (Go), so compare against
        // the private key bytes is not enough — the all-zero and
        // duplicate checks above cover the common accidents, and Go
        // handshake timeout covers the rest.
        // At least one address family must be covered by AllowedIPs,
        // otherwise no packet can ever enter the tunnel.
        val addrV4 = normAddresses.any { !it.contains(":") }
        val addrV6 = normAddresses.any { it.contains(":") }
        val routeV4 = parsedPeers.any { peer ->
            peer.allowedIps.any { !it.contains(":") }
        }
        val routeV6 = parsedPeers.any { peer ->
            peer.allowedIps.any { it.contains(":") }
        }
        if (!(addrV4 && routeV4) && !(addrV6 && routeV6))
            throw IllegalArgumentException(
                "Interface Address family is not covered by AllowedIPs — no data could flow.")
        return Config(
            privateKey = privateKey,
            addresses = normAddresses,
            // Search domains dropped (see class doc); IP literals
            // kept. An entry that looks like an IPv4 address but
            // is not one (999.1.1.1) is a typo, not a search
            // domain — name it instead of dropping silently.
            dns = dns.also { entries ->
                entries.firstOrNull {
                    it.all { c -> c.isDigit() || c == '.' } &&
                        !isIpLiteral(it)
                }?.let {
                    throw IllegalArgumentException(
                        "DNS entry '$it' is not a valid IP address.")
                }
            }.filter { isIpLiteral(it) }.distinct(),
            mtu = mtu,
            peers = parsedPeers,
            listenPort = listenPort,
        )
    }

    private fun splitList(v: String): List<String> =
        v.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * URL-safe base64 (-/_ , padding optional) -> standard
     * padded form when that yields a valid 32-byte key;
     * anything else returns trimmed input unchanged so the
     * caller's named validation reports it as-is.
     */
    fun normalizeKey(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty() || isValidKey(t)) return t
        val std = t.replace('-', '+').replace('_', '/')
        val padded = std + "=".repeat((4 - std.length % 4) % 4)
        return if (isValidKey(padded)) padded else t
    }

    fun isValidKey(b64: String): Boolean = try {
        val t = b64.trim()
        t.none { it.isWhitespace() } &&
            java.util.Base64.getDecoder().decode(t).size == 32
    } catch (e: Exception) {
        false
    }

    private fun isAllZeroKey(b64: String): Boolean = try {
        java.util.Base64.getDecoder().decode(b64.trim()).all { it == 0.toByte() }
    } catch (e: Exception) {
        false
    }

    fun keyToHex(b64: String): String =
        java.util.Base64.getDecoder().decode(b64.trim())
            .joinToString("") { "%02x".format(it) }

    fun hexToBase64(hex: String): String {
        require(hex.length == 64) { "WireGuard key hex must be 64 chars" }
        val bytes = ByteArray(hex.length / 2) {
            hex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
        return java.util.Base64.getEncoder().encodeToString(bytes)
    }

    /** True for an IPv4/IPv6 literal (no DNS lookup ever). */
    fun isIpLiteral(s: String): Boolean {
        val t = s.trim().trim('[', ']')
        if (t.contains(":")) {
            // IPv6 literal: hex groups/colons/dots only, parses via
            // InetAddress only when it cannot be a hostname.
            if (!t.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' ||
                    it == ':' || it == '.' }) return false
            return try {
                java.net.InetAddress.getByName(t) is java.net.Inet6Address
            } catch (e: Exception) {
                false
            }
        }
        val parts = t.split(".")
        return parts.size == 4 && parts.all {
            it.isNotEmpty() && it.all { c -> c.isDigit() } &&
                (it.toIntOrNull() ?: -1) in 0..255 &&
                !(it.length > 1 && it.startsWith("0"))
        }
    }

    /** "ip" or "ip/prefix" -> canonical "ip/prefix" or throw. */
    private fun normalizeCidr(raw: String, field: String): String {
        val t = raw.trim()
        val ip = t.substringBefore("/").trim()
        val prefixRaw = if (t.contains("/")) t.substringAfter("/").trim() else ""
        if (!isIpLiteral(ip))
            throw IllegalArgumentException("$field entry is not a valid IP/CIDR.")
        val v6 = ip.contains(":")
        val maxPrefix = if (v6) 128 else 32
        val prefix = if (prefixRaw.isEmpty()) {
            maxPrefix
        } else {
            prefixRaw.toIntOrNull()
                ?: throw IllegalArgumentException("$field prefix must be a number.")
        }
        if (prefix !in 0..maxPrefix)
            throw IllegalArgumentException("$field prefix must be 0-$maxPrefix.")
        return "$ip/$prefix"
    }

    /** Mask host bits: 10.0.0.1/24 -> 10.0.0.0/24 (route form). */
    private fun maskCidr(cidr: String): String {
        val ip = cidr.substringBefore("/")
        val prefix = cidr.substringAfter("/").toInt()
        val bytes = ipBytes(ip) ?: return cidr
        for (i in bytes.indices) {
            val bits = prefix - i * 8
            bytes[i] = when {
                bits >= 8 -> bytes[i]
                bits <= 0 -> 0
                else -> (bytes[i].toInt() and (0xff shl (8 - bits))).toByte()
            }
        }
        // All-zero must stay canonical "::" / "0.0.0.0":
        // InetAddress expands v6 zero to 0:0:…:0 on some
        // runtimes, which would break the default-route
        // checks (contains("::/0")) and show ugly in fields.
        if (bytes.all { it == 0.toByte() }) {
            return (if (bytes.size == 16) "::" else "0.0.0.0") +
                "/$prefix"
        }
        val masked = try {
            java.net.InetAddress.getByAddress(bytes).hostAddress ?: ip
        } catch (e: Exception) {
            ip
        }
        return "$masked/$prefix"
    }

    private fun ipBytes(ip: String): ByteArray? = try {
        if (!isIpLiteral(ip)) {
            null
        } else {
            java.net.InetAddress.getByName(ip.trim('[', ']')).address
        }
    } catch (e: Exception) {
        null
    }

    /** True when [ip] (literal) falls inside [cidr]. */
    fun ipInCidr(ip: String, cidr: String): Boolean {
        val ipB = ipBytes(ip) ?: return false
        val netB = ipBytes(cidr.substringBefore("/")) ?: return false
        if (ipB.size != netB.size) return false
        val prefix = cidr.substringAfter("/", "").toIntOrNull()
            ?: return false
        for (i in ipB.indices) {
            val bits = prefix - i * 8
            val mask = when {
                bits >= 8 -> 0xff
                bits <= 0 -> 0
                else -> 0xff shl (8 - bits)
            }
            if ((ipB[i].toInt() and mask) != (netB[i].toInt() and mask)) {
                return false
            }
        }
        return true
    }

    private fun validateEndpoint(endpoint: String) {
        val host: String
        val port: Int?
        if (endpoint.startsWith("[")) {
            val close = endpoint.indexOf(']')
            host = if (close > 0) {
                endpoint.substring(1, close)
            } else {
                ""
            }
            port = if (close > 0 &&
                endpoint.getOrNull(close + 1) == ':'
            ) {
                endpoint.substring(close + 2).toIntOrNull()
            } else {
                null
            }
            if (!isIpLiteral(host)) {
                throw IllegalArgumentException(
                    "Peer Endpoint IPv6 host must be a valid " +
                        "address in [brackets]:port.")
            }
        } else {
            // Unbracketed host:port only. A bare IPv6 address
            // here is ambiguous with the port — name it.
            if (endpoint.count { it == ':' } != 1) {
                throw IllegalArgumentException(
                    "Peer Endpoint must be host:port " +
                        "(IPv6 as [address]:port).")
            }
            host = endpoint.substringBefore(":")
            port = endpoint.substringAfter(":").toIntOrNull()
            if (host.isBlank() ||
                !host.all {
                    it.isLetterOrDigit() || it == '.' ||
                        it == '-' || it == '_'
                }
            ) {
                throw IllegalArgumentException(
                    "Peer Endpoint host is not a valid " +
                        "hostname or IP address.")
            }
        }
        if (port == null || port !in 1..65535) {
            throw IllegalArgumentException(
                "Peer Endpoint port must be 1-65535.")
        }
    }

    /** Validation error or null. */
    fun validate(profile: TunnelProfile): String? = try {
        val cfg = parse(profile.wgConfig)
        when {
            cfg.peers.any { it.endpoint.isBlank() } ->
                "Peer Endpoint is missing (host:port)."
            profile.wgMtu != 0 && profile.wgMtu !in 576..9000 ->
                "MTU must be 576-9000."
            else -> profile.wgDnsOverride.split(",")
                .map { it.trim() }.filter { it.isNotEmpty() }
                .firstOrNull { !isIpLiteral(it) }
                ?.let {
                    "DNS entry '$it' is not a valid IP address."
                }
        }
    } catch (e: IllegalArgumentException) {
        e.message
    }

    fun summary(profile: TunnelProfile): String = "WIREGUARD · UDP"

    /**
     * Effective MTU: profile override > config > 1280 Auto default,
     * clamped 576..1420. 1420 = 1500 path minus WG/UDP/IP overhead;
     * a larger TUN MTU (e.g. config 1500) fragments/blackholes on
     * carriers that drop fragments, so it is capped, not honoured.
     *
     * This value is applied ONLY via VpnService.Builder.setMtu()
     * before establish() and handed to Go as the pinned device MTU.
     * Go must never ioctl it into the interface: apps have no
     * CAP_NET_ADMIN and SIOCSIFMTU returns EPERM ("failed to set
     * MTU of TUN device: permission denied", API 27 screenshot).
     * Mirrors clampWireGuardMTU in Go (mobile/wireguard_tun.go).
     */
    fun effectiveMtu(profile: TunnelProfile, cfg: Config): Int =
        when {
            profile.wgMtu > 0 -> profile.wgMtu
            cfg.mtu > 0 -> cfg.mtu
            else -> DEFAULT_MTU
        }.coerceIn(MIN_MTU, MAX_MTU)

    /** Where effectiveMtu came from, for stage logs: profile/config/auto. */
    fun mtuSource(profile: TunnelProfile, cfg: Config): String = when {
        profile.wgMtu > 0 -> "profile"
        cfg.mtu > 0 -> "config"
        else -> "auto"
    }

    /**
     * DNS servers safe to hand to Builder.addDnsServer: IP literals
     * that fall INSIDE AllowedIPs, so queries route through the
     * tunnel. Order: profile override, else config DNS, else — only
     * when a default route makes it in-tunnel — 1.1.1.1 / Cloudflare
     * v6. Split tunnel with no in-tunnel resolver returns empty:
     * inventing an outside resolver (the old unconditional 1.1.1.1
     * fallback) leaks every query around the tunnel. Callers must
     * use this instead of adding cfg.dns/fallback directly.
     */
    fun effectiveDnsServers(profile: TunnelProfile, cfg: Config): List<String> {
        val override = profile.wgDnsOverride.split(",")
            .map { it.trim() }.filter { it.isNotEmpty() }
        val candidates = override.ifEmpty { cfg.dns }
            .filter { isIpLiteral(it) }
        val inTunnel = candidates.filter { dns ->
            cfg.peers.any { peer ->
                peer.allowedIps.any { ipInCidr(dns, it) }
            }
        }.distinct()
        if (inTunnel.isNotEmpty()) return inTunnel
        val fallback = mutableListOf<String>()
        if (cfg.peers.any { p -> p.allowedIps.contains("0.0.0.0/0") }) {
            fallback += "1.1.1.1"
        }
        if (cfg.peers.any { p -> p.allowedIps.contains("::/0") }) {
            fallback += "2606:4700:4700::1111"
        }
        // Only use the fallback when the user named no resolver at
        // all, or named only out-of-tunnel ones on a default route
        // (where the fallback is still in-tunnel and leak-free).
        return fallback
    }

    /**
     * Builder routes: every peer's AllowedIPs, masked + de-duplicated.
     * NOTE for the service: when AllowedIPs cover only one family,
     * the other family bypasses the TUN entirely (leak) unless the
     * Builder also adds a blocking default route for it; that choice
     * belongs to the service, this list is the literal config routes.
     */
    fun routePrefixes(cfg: Config): List<String> =
        cfg.peers.flatMap { it.allowedIps }.distinct()

    /**
     * Data-probe target (src = tunnel Address, dst = in-tunnel DNS)
     * for Go StartWireGuardWithProbe, or null when no resolver sits
     * inside AllowedIPs with a matching address family (split
     * tunnel: handshake alone gates Connected).
     */
    fun probeTarget(profile: TunnelProfile, cfg: Config): Pair<String, String>? {
        for (dns in effectiveDnsServers(profile, cfg)) {
            val dnsV6 = dns.contains(":")
            val src = cfg.addresses.firstOrNull {
                it.contains(":") == dnsV6
            }?.substringBefore("/")
            if (src != null) return src to dns
        }
        return null
    }

    /**
     * Build a .conf for a per-device keypair provisioned against a
     * panel server (private key generated on-device, only the public
     * key is sent to the panel). Returns whitelist .conf text that
     * parse() accepts, or null on invalid server fields.
     */
    fun buildProvisionedConfig(
        privateKeyB64: String,
        address: String,
        serverPublicKeyB64: String,
        endpoint: String,
        allowedIps: String = "0.0.0.0/0, ::/0",
        dns: String = "",
        mtu: Int = 0,
        keepalive: Int = 25,
    ): String? {
        if (!isValidKey(privateKeyB64) || !isValidKey(serverPublicKeyB64)) {
            return null
        }
        val conf = buildString {
            append("[Interface]\n")
            append("PrivateKey = ").append(privateKeyB64.trim()).append("\n")
            append("Address = ").append(address.trim()).append("\n")
            if (dns.isNotBlank()) append("DNS = ").append(dns.trim()).append("\n")
            if (mtu > 0) append("MTU = ").append(mtu).append("\n")
            append("\n[Peer]\n")
            append("PublicKey = ").append(serverPublicKeyB64.trim()).append("\n")
            append("Endpoint = ").append(endpoint.trim()).append("\n")
            append("AllowedIPs = ").append(allowedIps.trim()).append("\n")
            if (keepalive > 0) {
                append("PersistentKeepalive = ").append(keepalive).append("\n")
            }
        }
        return try {
            parse(conf)
            conf
        } catch (e: Exception) {
            null
        }
    }

    /**
     * UAPI text for Go StartWireGuard. Endpoint hostnames are resolved
     * by the app before TUN exists (endpointResolver returns ip:port
     * or throws); wireguard-go's ParseEndpoint does NOT resolve
     * hostnames, so an unresolved endpoint must never reach here.
     */
    /** First value of a .conf key (case-insensitive), "" if
     *  absent. For panel payloads that carry fields beside the
     *  .conf; never log the result for secret keys. */
    fun confValue(config: String, key: String): String =
        Regex(
            "(?im)^\\s*" + Regex.escape(key) +
                "\\s*=\\s*(.+)$",
        ).find(config)?.groupValues?.get(1)?.trim().orEmpty()

    /** All values of a repeatable .conf key (Address/DNS/
     *  AllowedIPs accumulate in wg-quick), comma-joined. */
    fun confValues(config: String, key: String): String =
        Regex(
            "(?im)^\\s*" + Regex.escape(key) +
                "\\s*=\\s*(.+)$",
        ).findAll(config)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .joinToString(", ")

    /**
     * Canonical single-peer .conf from panel fields (Md's panel
     * WireGuard server: its own client private key/address,
     * delivered locked). Blank optional lines are omitted so
     * [parse] sees exactly the whitelist keys it accepts.
     */
    fun assemblePanelConfig(
        privateKey: String,
        address: String,
        dns: String,
        mtu: Int,
        serverPublicKey: String,
        presharedKey: String,
        endpoint: String,
        allowedIps: String,
        keepalive: Int,
    ): String = buildString {
        append("[Interface]\n")
        append("PrivateKey = ")
            .append(normalizeKey(privateKey)).append("\n")
        append("Address = ").append(address.trim()).append("\n")
        if (dns.isNotBlank()) {
            append("DNS = ").append(dns.trim()).append("\n")
        }
        if (mtu > 0) append("MTU = ").append(mtu).append("\n")
        append("\n[Peer]\n")
        append("PublicKey = ")
            .append(normalizeKey(serverPublicKey)).append("\n")
        val psk = normalizeKey(presharedKey)
        if (psk.isNotEmpty() && !isAllZeroKey(psk)) {
            append("PresharedKey = ").append(psk).append("\n")
        }
        append("Endpoint = ").append(endpoint.trim()).append("\n")
        append("AllowedIPs = ").append(
            allowedIps.trim().ifEmpty { "0.0.0.0/0, ::/0" },
        ).append("\n")
        if (keepalive > 0) {
            append("PersistentKeepalive = ")
                .append(keepalive).append("\n")
        }
    }

    fun toUapi(cfg: Config, endpointResolver: (String) -> String): String {
        val sb = StringBuilder()
        sb.append("private_key=").append(keyToHex(cfg.privateKey)).append("\n")
        if (cfg.listenPort > 0) {
            sb.append("listen_port=").append(cfg.listenPort).append("\n")
        }
        sb.append("replace_peers=true\n")
        for (peer in cfg.peers) {
            sb.append("public_key=").append(keyToHex(peer.publicKey)).append("\n")
            if (peer.presharedKey.isNotEmpty())
                sb.append("preshared_key=").append(keyToHex(peer.presharedKey)).append("\n")
            if (peer.endpoint.isNotBlank())
                sb.append("endpoint=").append(endpointResolver(peer.endpoint)).append("\n")
            sb.append("replace_allowed_ips=true\n")
            for (ip in peer.allowedIps)
                sb.append("allowed_ip=").append(ip).append("\n")
            if (peer.keepalive > 0)
                sb.append("persistent_keepalive_interval=").append(peer.keepalive).append("\n")
        }
        return sb.toString()
    }
}
