package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.TunnelProfile
import mobile.Mobile
import java.net.Inet4Address
import java.net.InetAddress

/**
 * WireGuard userspace client (wireguard-go in the same Go AAR).
 * Unlike SOCKS engines it owns the TUN fd: the service builds the
 * Builder from AllowedIPs/DNS/MTU and hands the fd here.
 *
 * Connected is reported only after Go sees the handshake timestamp
 * advance on every default-route peer AND a real data packet return
 * through the tunnel (DNS probe injected into the TUN read stream in
 * Go — an app socket here would bypass the TUN because our own
 * package is disallowed from it, and would fake-pass). Handshake
 * alone is not data: a server whose AllowedIPs lacks this client's
 * Address answers handshakes and drops all data.
 * Hotspot sharing uses the via-VPN path (like OpenVPN), not SOCKS.
 */
object WireGuardEngine {

    @Volatile var connectedSinceMs: Long = 0L
        private set

    /** Fresh per-device keypair "privateB64,publicB64" for panel
     *  default servers (private key never leaves the device). */
    fun generateKeypairBase64(): Pair<String, String> {
        val s = Mobile.generateWireGuardKeypair()
        val parts = s.split(",")
        require(parts.size == 2) { "WireGuard keypair generation failed" }
        val priv = WireGuardConfig.hexToBase64(parts[0].trim())
        val pub = WireGuardConfig.hexToBase64(parts[1].trim())
        require(WireGuardConfig.isValidKey(priv) &&
            WireGuardConfig.isValidKey(pub)) {
            "WireGuard keypair generation failed"
        }
        return priv to pub
    }

    /**
     * Blocking start on an already-established TUN fd (owned by Go
     * after this call). Throws on config/resolve/handshake/data-probe
     * failure. Endpoint hostnames are resolved HERE, before Go sees
     * them: wireguard-go's ParseEndpoint accepts only IP:port, so an
     * unresolved hostname used to fail IpcSet opaquely.
     *
     * [mtu] MUST be the exact value the service gave
     * Builder.setMtu() before establish() — one source of truth, so
     * the Go device MTU can never disagree with the kernel TUN MTU.
     * Go pins it in memory and never ioctls it (SIOCSIFMTU is EPERM
     * for apps). mtu <= 0 falls back to effectiveMtu (Auto 1280).
     */
    fun start(profile: TunnelProfile, tunFd: Int, mtu: Int) {
        WireGuardConfig.validate(profile)?.let { throw IllegalArgumentException(it) }
        val cfg = WireGuardConfig.parse(profile.wgConfig)
        val effectiveMtu = if (mtu > 0) {
            mtu.coerceIn(WireGuardConfig.MIN_MTU, WireGuardConfig.MAX_MTU)
        } else {
            WireGuardConfig.effectiveMtu(profile, cfg)
        }
        val uapi = WireGuardConfig.toUapi(cfg) { endpoint ->
            resolveEndpoint(endpoint)
                ?: throw IllegalStateException(
                    "Could not resolve WireGuard endpoint — check the server address or network.")
        }
        val probe = WireGuardConfig.probeTarget(profile, cfg)
        AppLog.add(
            "wireguard",
            "stage=go-start mtu=$effectiveMtu " +
                "source=${WireGuardConfig.mtuSource(profile, cfg)}",
        )
        Mobile.startWireGuardWithProbe(
            uapi,
            tunFd.toLong(),
            effectiveMtu.toLong(),
            20L,
            probe?.first ?: "",
            probe?.second ?: "",
            null,
        )
        connectedSinceMs = System.currentTimeMillis()
    }

    fun stop() {
        try { Mobile.stopWireGuard() } catch (_: Throwable) {}
        connectedSinceMs = 0L
    }

    fun isRunning(): Boolean = try { Mobile.isWireGuardRunning() } catch (e: Throwable) { false }

    /** (down, up) cumulative bytes, or null when not running. */
    fun byteTotals(): Pair<Long, Long>? {
        val s = try { Mobile.wireGuardByteTotals() } catch (e: Throwable) { "" }
        val parts = s.split(",")
        if (parts.size != 2) return null
        val down = parts[0].toLongOrNull() ?: return null
        val up = parts[1].toLongOrNull() ?: return null
        return down to up
    }

    /**
     * Re-resolve peer endpoints after a network change and repoint
     * the live device (Go then forces a keepalive/handshake on the
     * new endpoint). Unresolvable endpoints are skipped — the old
     * endpoint stays — never passed to Go as a hostname.
     * NOTE: nothing calls this yet; the service's network-change
     * callback must invoke it (flagged to the parent slice).
     */
    fun reresolve(profile: TunnelProfile) {
        val cfg = try { WireGuardConfig.parse(profile.wgConfig) } catch (e: Exception) { return }
        for (peer in cfg.peers) {
            if (peer.endpoint.isBlank()) continue
            val resolved = resolveEndpoint(peer.endpoint) ?: continue
            try {
                Mobile.updateWireGuardEndpoint(
                    WireGuardConfig.keyToHex(peer.publicKey),
                    resolved,
                )
            } catch (_: Throwable) {}
        }
    }

    /**
     * host:port -> ip:port using the system resolver, or null when
     * the host cannot be resolved. IPv4 is preferred when the
     * hostname has both families: carriers here often have no
     * working IPv6 route, and an AAAA-first answer burned the whole
     * handshake timeout despite a usable A record (same lesson as
     * DefaultServers.pingMs). Literal IPs pass through untouched.
     */
    fun resolveEndpoint(endpoint: String): String? {
        val host = endpoint.substringBeforeLast(":").trim('[', ']')
        val port = endpoint.substringAfterLast(":").toIntOrNull()
        if (host.isBlank() || port == null || port !in 1..65535) return null
        if (WireGuardConfig.isIpLiteral(host)) {
            return if (host.contains(":")) "[$host]:$port" else "$host:$port"
        }
        return try {
            val all = InetAddress.getAllByName(host)
            val pick = all.firstOrNull { it is Inet4Address }
                ?: all.firstOrNull()
                ?: return null
            val ip = pick.hostAddress ?: return null
            if (ip.contains(":")) "[$ip]:$port" else "$ip:$port"
        } catch (e: Exception) {
            null
        }
    }
}
