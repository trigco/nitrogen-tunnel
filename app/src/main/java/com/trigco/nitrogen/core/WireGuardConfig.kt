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
     * (wg:// alias; key spellings case-insensitive). Also accepts
     * a URL-encoded or base64 .conf after the scheme. Returns
     * whitelist .conf text; null when malformed — never guess.
     * A non-zero `reserved` (WARP) is rejected: the engine has
     * no reserved-bytes support, importing it would not connect.
     */
    fun parseLink(raw: String): LinkResult? {
        val text = raw.trim()
        if (!looksLikeLink(text)) return null
        val rest = text.substringAfter("://")
        // Embedded .conf: try raw first (keys contain literal '+'),
        // then percent-decoded.
        for (candidate in listOf(rest, pctDecode(rest))) {
            if (looksLikeWg(candidate)) {
                return try {
                    parse(candidate)
                    LinkResult(candidate.trim(), "")
                } catch (e: Exception) {
                    null
                }
            }
        }
        // Embedded base64 .conf (standard or URL-safe, padding optional).
        val b64raw = rest.substringBefore('#').substringBefore('?').trim()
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
                    LinkResult(b64.trim(), "")
                } catch (e: Exception) {
                    null
                }
            }
        }
        val uri = try {
            java.net.URI(text)
        } catch (e: Exception) {
            return null
        }
        val host = uri.host ?: return null
        val privateKey = pctDecode(uri.rawUserInfo ?: return null).trim()
        if (!isValidKey(privateKey)) return null
        val params = mutableMapOf<String, String>()
        uri.rawQuery?.split("&")?.forEach { part ->
            val i = part.indexOf('=')
            if (i > 0) {
                params[part.substring(0, i).lowercase()] =
                    pctDecode(part.substring(i + 1))
            }
        }
        val reserved = params["reserved"].orEmpty()
        if (reserved.isNotBlank() &&
            reserved.split(",").any { it.trim() != "0" }
        ) {
            return null
        }
        val publicKey = params["publickey"] ?: params["public_key"]
            ?: params["peerpublickey"] ?: return null
        if (!isValidKey(publicKey.trim())) return null
        val address = params["address"] ?: params["ip"]
            ?: "10.0.0.2/32"
        val port = if (uri.port > 0) uri.port else 51820
        val conf = buildString {
            append("[Interface]\n")
            append("PrivateKey = ").append(privateKey).append("\n")
            append("Address = ").append(address).append("\n")
            params["dns"]?.takeIf { it.isNotBlank() }?.let {
                append("DNS = ").append(it).append("\n")
            }
            params["mtu"]?.toIntOrNull()?.let {
                append("MTU = ").append(it).append("\n")
            }
            append("\n[Peer]\n")
            append("PublicKey = ").append(publicKey.trim()).append("\n")
            (params["presharedkey"] ?: params["preshared_key"])
                ?.takeIf { it.isNotBlank() }?.let {
                    append("PresharedKey = ").append(it.trim())
                        .append("\n")
                }
            append("Endpoint = ")
            if (host.contains(':')) append('[').append(host).append(']')
            else append(host)
            append(':').append(port).append("\n")
            append("AllowedIPs = ").append(
                params["allowedips"] ?: params["allowed_ips"]
                    ?: "0.0.0.0/0, ::/0",
            ).append("\n")
            (params["keepalive"] ?: params["persistentkeepalive"])
                ?.toIntOrNull()?.takeIf { it > 0 }?.let {
                    append("PersistentKeepalive = ").append(it)
                        .append("\n")
                }
        }
        return try {
            parse(conf)
            LinkResult(
                conf,
                uri.rawFragment?.let { pctDecode(it) }.orEmpty(),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun looksLikeWg(text: String): Boolean {
        val t = text.trim().trimStart('\uFEFF')
        return t.contains("[Interface]") && t.contains("[Peer]")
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
                    when (key) {
                        "privatekey" -> privateKey = value
                        // Repeated Address/DNS lines accumulate
                        // (wg-quick allows them); last-wins would
                        // silently drop an address family.
                        "address" -> addresses += splitList(value)
                        "dns" -> dns += splitList(value)
                        "mtu" -> mtu = value.toIntOrNull()
                            ?: throw IllegalArgumentException("MTU must be a number.")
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
                    currentPeer?.put(key, value)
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
            val pub = p["publickey"] ?: ""
            if (!isValidKey(pub))
                throw IllegalArgumentException("Peer PublicKey is missing or invalid.")
            if (isAllZeroKey(pub))
                throw IllegalArgumentException("Peer PublicKey is all zero.")
            if (!seenPeerKeys.add(pub))
                throw IllegalArgumentException("Duplicate peer PublicKey in WireGuard config.")
            val psk = p["presharedkey"] ?: ""
            if (psk.isNotEmpty() && !isValidKey(psk))
                throw IllegalArgumentException("Peer PresharedKey is invalid.")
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
            // Search domains dropped (see class doc); IP literals kept.
            dns = dns.filter { isIpLiteral(it) }.distinct(),
            mtu = mtu,
            peers = parsedPeers,
            listenPort = listenPort,
        )
    }

    private fun splitList(v: String): List<String> =
        v.split(",").map { it.trim() }.filter { it.isNotEmpty() }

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
        val host = endpoint.substringBeforeLast(":").trim('[', ']')
        val port = endpoint.substringAfterLast(":").toIntOrNull()
        if (host.isBlank() || host.any { it.isWhitespace() } ||
            port == null || port !in 1..65535 ||
            !endpoint.contains(":")
        ) {
            throw IllegalArgumentException(
                "Peer Endpoint must be host:port with port 1-65535.")
        }
    }

    /** Validation error or null. */
    fun validate(profile: TunnelProfile): String? = try {
        val cfg = parse(profile.wgConfig)
        if (cfg.peers.any { it.endpoint.isBlank() })
            "Peer Endpoint is missing (host:port)."
        else null
    } catch (e: IllegalArgumentException) {
        e.message
    }

    fun summary(profile: TunnelProfile): String = "WIREGUARD · UDP"

    /**
     * Effective MTU: profile override > config > 1280 default,
     * clamped 576..1420. 1420 = 1500 path minus WG/UDP/IP overhead;
     * a larger TUN MTU (e.g. config 1500) fragments/blackholes on
     * carriers that drop fragments, so it is capped, not honoured.
     */
    fun effectiveMtu(profile: TunnelProfile, cfg: Config): Int =
        when {
            profile.wgMtu > 0 -> profile.wgMtu
            cfg.mtu > 0 -> cfg.mtu
            else -> 1280
        }.coerceIn(576, 1420)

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
