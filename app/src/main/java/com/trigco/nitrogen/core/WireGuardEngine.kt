package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.TunnelProfile
import mobile.Mobile
import java.net.InetAddress

/**
 * WireGuard userspace client (wireguard-go in the same Go AAR).
 * Unlike SOCKS engines it owns the TUN fd: the service builds the
 * Builder from AllowedIPs/DNS/MTU and hands the fd here. Connected is
 * reported by Go only after the first handshake completes.
 * Hotspot sharing uses the via-VPN path (like OpenVPN), not SOCKS.
 */
object WireGuardEngine {

    @Volatile var connectedSinceMs: Long = 0L
        private set

    /** Fresh per-device keypair "privateB64,publicB64" for panel
     *  default servers (private key never leaves the device). */
    fun generateKeypairBase64(): Pair<String, String> {
        val s = Mobile.generateWireGuardKeypair()
        val (privHex, pubHex) = s.split(",")
        return WireGuardConfig.hexToBase64(privHex) to WireGuardConfig.hexToBase64(pubHex)
    }

    /**
     * Blocking start on an already-established TUN fd (owned by Go
     * after this call). Throws on config/handshake failure.
     */
    fun start(profile: TunnelProfile, tunFd: Int) {
        WireGuardConfig.validate(profile)?.let { throw IllegalArgumentException(it) }
        val cfg = WireGuardConfig.parse(profile.wgConfig)
        val uapi = WireGuardConfig.toUapi(cfg) { endpoint -> resolveEndpoint(endpoint) }
        Mobile.startWireGuard(
            uapi,
            tunFd.toLong(),
            WireGuardConfig.effectiveMtu(profile, cfg).toLong(),
            20L,
            null,
        )
        connectedSinceMs = System.currentTimeMillis()
    }

    fun stop() {
        try { Mobile.stopWireGuard() } catch (_: Throwable) {}
        connectedSinceMs = 0L
    }

    fun isRunning(): Boolean = try { Mobile.isWireGuardRunning() } catch (e: Throwable) { false }

    fun byteTotals(): Pair<Long, Long>? {
        val s = try { Mobile.wireGuardByteTotals() } catch (e: Throwable) { "" }
        val parts = s.split(",")
        if (parts.size != 2) return null
        val down = parts[0].toLongOrNull() ?: return null
        val up = parts[1].toLongOrNull() ?: return null
        return down to up
    }

    /** Re-resolve peer endpoints after a network change. */
    fun reresolve(profile: TunnelProfile) {
        val cfg = try { WireGuardConfig.parse(profile.wgConfig) } catch (e: Exception) { return }
        for (peer in cfg.peers) {
            if (peer.endpoint.isBlank()) continue
            try {
                Mobile.updateWireGuardEndpoint(
                    WireGuardConfig.keyToHex(peer.publicKey),
                    resolveEndpoint(peer.endpoint),
                )
            } catch (_: Throwable) {}
        }
    }

    /** host:port -> ip:port using the system resolver (pre-TUN). */
    fun resolveEndpoint(endpoint: String): String {
        val host = endpoint.substringBeforeLast(":").trim('[', ']')
        val port = endpoint.substringAfterLast(":")
        if (host.isBlank() || port.toIntOrNull() == null) return endpoint
        return try {
            val ip = InetAddress.getByName(host).hostAddress ?: return endpoint
            if (ip.contains(":")) "[$ip]:$port" else "$ip:$port"
        } catch (e: Exception) {
            endpoint
        }
    }
}
