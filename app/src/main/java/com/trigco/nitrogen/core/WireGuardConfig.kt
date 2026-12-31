package com.trigco.nitrogen.core


import com.trigco.nitrogen.model.TunnelProfile

/**
 * WireGuard .conf parser (whitelist only) + UAPI builder.
 *
 * Accepted: [Interface] PrivateKey/Address/DNS/MTU/ListenPort,
 * [Peer] PublicKey/PresharedKey/Endpoint/AllowedIPs/
 * PersistentKeepalive. Everything else — especially PostUp/PreDown
 * scripts — is rejected by name, never executed or passed through.
 * Keys are validated as 32-byte base64 and converted to hex for UAPI.
 * Private key / endpoint never reach logs.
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
        // Embedded .conf (plain URL-encoded or base64).
        val decoded = try {
            java.net.URLDecoder.decode(rest, "UTF-8")
        } catch (e: Exception) {
            rest
        }
        if (looksLikeWg(decoded)) {
            return try {
                parse(decoded)
                LinkResult(decoded.trim(), "")
            } catch (e: Exception) {
                null
            }
        }
        val b64 = try {
            String(
                java.util.Base64.getUrlDecoder().decode(
                    rest.substringBefore('#').substringBefore('?'),
                ),
                Charsets.UTF_8,
            )
        } catch (e: Exception) {
            ""
        }
        if (looksLikeWg(b64)) {
            return try {
                parse(b64)
                LinkResult(b64.trim(), "")
            } catch (e: Exception) {
                null
            }
        }
        val uri = try {
            java.net.URI(text)
        } catch (e: Exception) {
            return null
        }
        val host = uri.host ?: return null
        val privateKey = java.net.URLDecoder.decode(
            uri.rawUserInfo ?: return null, "UTF-8",
        ).trim()
        if (!isValidKey(privateKey)) return null
        val params = mutableMapOf<String, String>()
        uri.rawQuery?.split("&")?.forEach { part ->
            val i = part.indexOf('=')
            if (i > 0) {
                params[part.substring(0, i).lowercase()] =
                    java.net.URLDecoder.decode(
                        part.substring(i + 1), "UTF-8",
                    )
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
                uri.rawFragment?.let {
                    java.net.URLDecoder.decode(it, "UTF-8")
                }.orEmpty(),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun looksLikeWg(text: String): Boolean {
        val t = text.trim()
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
        var addresses = listOf<String>()
        var dns = listOf<String>()
        var mtu = 0
        val peers = mutableListOf<MutableMap<String, String>>()
        var currentPeer: MutableMap<String, String>? = null

        for (rawLine in text.lineSequence()) {
            val line = rawLine.substringBefore("#").trim()
            if (line.isEmpty()) continue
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
                        "address" -> addresses = splitList(value)
                        "dns" -> dns = splitList(value)
                        "mtu" -> mtu = value.toIntOrNull()
                            ?: throw IllegalArgumentException("MTU must be a number.")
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
        if (addresses.isEmpty())
            throw IllegalArgumentException("Interface Address is missing.")
        if (peers.isEmpty())
            throw IllegalArgumentException("At least one [Peer] is required.")
        val parsedPeers = peers.map { p ->
            val pub = p["publickey"] ?: ""
            if (!isValidKey(pub))
                throw IllegalArgumentException("Peer PublicKey is missing or invalid.")
            val psk = p["presharedkey"] ?: ""
            if (psk.isNotEmpty() && !isValidKey(psk))
                throw IllegalArgumentException("Peer PresharedKey is invalid.")
            Peer(
                publicKey = pub,
                presharedKey = psk,
                endpoint = p["endpoint"] ?: "",
                allowedIps = p["allowedips"]?.let { splitList(it) }
                    ?: listOf("0.0.0.0/0", "::/0"),
                keepalive = p["persistentkeepalive"]?.toIntOrNull() ?: 0,
            )
        }
        return Config(privateKey, addresses, dns, mtu, parsedPeers)
    }

    private fun splitList(v: String): List<String> =
        v.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    fun isValidKey(b64: String): Boolean = try {
        java.util.Base64.getDecoder().decode(b64.trim()).size == 32
    } catch (e: Exception) {
        false
    }

    fun keyToHex(b64: String): String =
        java.util.Base64.getDecoder().decode(b64.trim())
            .joinToString("") { "%02x".format(it) }

    fun hexToBase64(hex: String): String {
        val bytes = ByteArray(hex.length / 2) {
            hex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
        return java.util.Base64.getEncoder().encodeToString(bytes)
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

    /** Effective MTU: profile override > config > 1280 default. */
    fun effectiveMtu(profile: TunnelProfile, cfg: Config): Int =
        when {
            profile.wgMtu > 0 -> profile.wgMtu
            cfg.mtu > 0 -> cfg.mtu
            else -> 1280
        }.coerceIn(576, 1500)

    /**
     * UAPI text for Go StartWireGuard. Endpoint hostnames are resolved
     * by the app before TUN exists (endpointResolver returns ip:port);
     * wireguard-go also resolves, but pre-resolving avoids DNS-in-TUN
     * loops on network change.
     */
    fun toUapi(cfg: Config, endpointResolver: (String) -> String): String {
        val sb = StringBuilder()
        sb.append("private_key=").append(keyToHex(cfg.privateKey)).append("\n")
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
