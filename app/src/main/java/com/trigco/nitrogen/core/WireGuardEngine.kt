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
     * Resolve every peer endpoint to ALL its A records (IPv4
     * first, resolver order preserved, de-duplicated), BEFORE
     * any TUN exists. This ordering is the v0.8.73 fix: the
     * service used to establish() the TUN first, so the
     * endpoint lookup ran through the dead tunnel's DNS and
     * the handshake then timed out against nothing; and only
     * the first A record was ever tried, so one dead address
     * behind a multi-A hostname burned the whole connect.
     *
     * Fail-fast: an unresolvable peer throws stage=resolve
     * here, before establish(), never after a 20 s wait.
     * Returns one candidate list per peer, same order as
     * [WireGuardConfig.Config.peers]. Literal IPs are their
     * own single candidate. AAAA-only hostnames keep their
     * IPv6 candidates (after any A records).
     */
    fun resolveCandidates(
        cfg: WireGuardConfig.Config,
    ): List<List<String>> = cfg.peers.map { peer ->
        val candidates = resolveEndpointCandidates(peer.endpoint)
        if (candidates.isEmpty()) {
            AppLog.add(
                "wireguard",
                "stage=resolve result=fail " +
                    "peers=${cfg.peers.size}",
            )
            throw WgStageException(
                WgStage.RESOLVE,
                WireGuardStages.userMessage(WgStage.RESOLVE),
            )
        }
        candidates
    }

    /**
     * Blocking single attempt on an already-established TUN fd
     * (owned by Go after this call; on failure Go closes the
     * device and the fd with it, so a retry needs a FRESH
     * establish() — the service loop does that per attempt).
     * [resolvedEndpoints] are pre-resolved ip:port strings, one
     * per peer, from [resolveCandidates]; no DNS happens here,
     * after the TUN is up.
     *
     * Throws [WgStageException] naming the failed stage, with
     * the last tx/rx snapshot taken while the device was alive
     * (a poller thread: after Go throws, byte totals are gone).
     * [mtu] MUST be the exact Builder.setMtu() value (see
     * WireGuardConfig.effectiveMtu; Go never ioctls it).
     */
    fun startAttempt(
        profile: TunnelProfile,
        cfg: WireGuardConfig.Config,
        resolvedEndpoints: List<String>,
        tunFd: Int,
        mtu: Int,
        timeoutSeconds: Long,
        attempt: Int,
        attempts: Int,
    ) {
        require(resolvedEndpoints.size == cfg.peers.size) {
            "resolved endpoint per peer required"
        }
        val effectiveMtu = if (mtu > 0) {
            mtu.coerceIn(WireGuardConfig.MIN_MTU, WireGuardConfig.MAX_MTU)
        } else {
            WireGuardConfig.effectiveMtu(profile, cfg)
        }
        var peerIndex = 0
        val uapi = WireGuardConfig.toUapi(cfg) {
            resolvedEndpoints[peerIndex++]
        }
        val probe = WireGuardConfig.probeTarget(profile, cfg)
        AppLog.add(
            "wireguard",
            "stage=go-start attempt=$attempt/$attempts " +
                "mtu=$effectiveMtu timeout=${timeoutSeconds}s " +
                "source=${WireGuardConfig.mtuSource(profile, cfg)}",
        )
        // Snapshot poller: byteTotals() only answers while the
        // Go device exists, i.e. during the blocking call below.
        val snapshot = java.util.concurrent.atomic
            .AtomicReference<Pair<Long, Long>?>(null)
        val polling = java.util.concurrent.atomic.AtomicBoolean(true)
        val poller = Thread({
            while (polling.get()) {
                byteTotals()?.let { snapshot.set(it) }
                try {
                    Thread.sleep(400)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "wireguard-snapshot").apply { isDaemon = true }
        poller.start()
        try {
            Mobile.startWireGuardWithProbe(
                uapi,
                tunFd.toLong(),
                effectiveMtu.toLong(),
                timeoutSeconds,
                probe?.first ?: "",
                probe?.second ?: "",
                null,
            )
        } catch (e: Throwable) {
            // One last read in case the device is still up
            // (e.g. stopped concurrently), then the poller's.
            val totals = byteTotals() ?: snapshot.get()
            val rx = totals?.first ?: -1L
            val tx = totals?.second ?: -1L
            val stage = WireGuardStages.fromGoMessage(e.message)
            AppLog.add(
                "wireguard",
                WireGuardStages.failureLogLine(
                    stage, attempt, attempts, tx, rx,
                ),
            )
            throw WgStageException(
                stage,
                WireGuardStages.userMessage(stage),
                txBytes = tx,
                rxBytes = rx,
                cause = e,
            )
        } finally {
            polling.set(false)
            poller.interrupt()
        }
        val totals = byteTotals()
        AppLog.add(
            "wireguard",
            "stage=connected attempt=$attempt/$attempts " +
                "tx=${totals?.second ?: -1} rx=${totals?.first ?: -1}",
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
     * host:port -> every ip:port candidate, A records first
     * (resolver order), then AAAA, de-duplicated; empty when
     * unresolvable. IPv4 first because carriers here often
     * have no working IPv6 route and an AAAA-first answer
     * burned the whole handshake timeout despite a usable A
     * record (same lesson as DefaultServers.pingMs) — but the
     * AAAA records stay as later retry candidates instead of
     * being dropped. Literal IPs pass through untouched.
     * Never logs the host or the addresses.
     */
    fun resolveEndpointCandidates(endpoint: String): List<String> {
        val host = endpoint.substringBeforeLast(":").trim('[', ']')
        val port = endpoint.substringAfterLast(":").toIntOrNull()
        if (host.isBlank() || port == null || port !in 1..65535) {
            return emptyList()
        }
        if (WireGuardConfig.isIpLiteral(host)) {
            return listOf(
                if (host.contains(":")) "[$host]:$port"
                else "$host:$port",
            )
        }
        val all = try {
            InetAddress.getAllByName(host).toList()
        } catch (e: Exception) {
            return emptyList()
        }
        // AAAA dropped when any A exists (v0.8.91): on
        // carriers without a working IPv6 route each AAAA
        // candidate burned a full handshake timeout after
        // the A records. AAAA-only hosts keep theirs.
        val v4 = all.filter { it is Inet4Address }
        val ordered = v4.ifEmpty { all }
        return ordered.mapNotNull { addr ->
            val ip = addr.hostAddress ?: return@mapNotNull null
            if (ip.contains(":")) "[$ip]:$port" else "$ip:$port"
        }.distinct()
    }

    /** First candidate only (reresolve path); null if none. */
    fun resolveEndpoint(endpoint: String): String? =
        resolveEndpointCandidates(endpoint).firstOrNull()
}
