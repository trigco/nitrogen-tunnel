package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.TunnelProfile
import mobile.Mobile
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Embedded Xray-core client (trimmed, same Go AAR/runtime as VayDNS).
 * Data path: TUN -> Go tun2socks -> SOCKS 127.0.0.1:1080 (generated
 * Xray inbound) -> outbound. StartXray takes the structured profile
 * only (generated-config only, raw JSON rejected by Go); combo rides
 * the Go pre-dialer, Xray-over-DNS is combo socks5 to the DNS engine
 * SOCKS 1081 (service starts that transport first). No combo relay
 * listener (1082) is started from Kotlin. Hotspot SOCKS unchanged.
 *
 * CONNECTED IS NEVER FAKE. Xray's proxy outbounds (VLESS/VMess/
 * Trojan/Shadowsocks/Hysteria) dial lazily: the SOCKS inbound
 * answers CONNECT success as soon as the outbound object exists,
 * before a single byte reaches the server. The old probe only did
 * CONNECT 1.1.1.1:53 and sent nothing, so a dead server / wrong
 * UUID / broken combo "connected" in <1 s with DOWN 0. [start]
 * therefore only returns after a REAL data exchange through the
 * tunnel SOCKS proves bytes flow both ways:
 *   1. HTTP fetch via domain-form SOCKS CONNECT (ATYP=3), so DNS
 *      resolution happens remotely inside the outbound — no local
 *      DNS leak — requiring the exact expected status (204 for
 *      generate_204 endpoints, 200 + body marker for example.com,
 *      so a payload/combo proxy answering by itself cannot fake it);
 *   2. DNS-over-TCP query to a public resolver, validating txid,
 *      QR bit, rcode and answer count;
 *   3. TLS handshake + HTTPS fetch (covers servers that block
 *      ports 53/80 but allow 443).
 * Any one full exchange proves the outbound; all three failing
 * until the deadline throws, stops the core and clears state, so
 * the service reports ERROR instead of a hollow CONNECTED.
 *
 * TUN contract (service side, verified in NitrogenVpnService):
 * establishSocksTun runs AFTER [start] returns, routes
 * 0.0.0.0/0 + ::/0, DNS 8.8.8.8/2001:4860:4860::8888 (or the
 * profile override), MTU = profile xrayMtu in 1280..1500 else
 * 1500, own package disallowed (so this probe, a loopback socket
 * to the SOCKS inbound, can never loop into the TUN), and
 * prepareEngineSwitch installs Mobile.setProtectCallback before
 * start so Go's outbound sockets bypass the VPN. The probe proves
 * SOCKS->outbound; TUN->tun2socks->SOCKS is the proven DNS-engine
 * path and cannot be probed from inside the disallowed package.
 *
 * Logs: stage lines only (protocol/transport/security summary and
 * combo mode for unlocked profiles, stages alone for locked).
 * Never the link, host, UUID/password, SNI, payload or proxy.
 * Go exception text is redacted against every profile secret
 * before it can reach a log or the status message, and dropped
 * entirely for locked profiles.
 */
object XrayEngine {

    /** Generated Xray SOCKS inbound (Go side); tun2socks target. */
    const val SOCKS_PORT = 1080

    @Volatile var connectedSinceMs: Long = 0L
        private set

    /** Latency of the successful connect probe, 0 when not up. */
    @Volatile var lastProbeMs: Long = 0L
        private set

    /** Bumped by start/stop so a probe loop never outlives its
     *  session or probes a later session's core. */
    @Volatile private var generation = 0

    /** Set when the probe moved real bytes but Go counters still
     *  read 0,0 (stats not wired): byteTotals then reports null
     *  (unknown) instead of a fake DOWN 0, until real non-zero
     *  counters appear and it self-heals. */
    @Volatile private var countersUnproven = false

    fun version(): String = try { Mobile.xrayVersion() } catch (e: Throwable) { "" }

    /** Blocking start; call from a worker thread. Throws on failure. */
    fun start(profile: TunnelProfile) {
        val gen = synchronized(this) { ++generation }
        connectedSinceMs = 0L
        lastProbeMs = 0L
        countersUnproven = false
        val locked = profile.locked
        XrayConfig.validate(profile)?.let {
            log(locked, "stage=validate result=failed")
            throw IllegalArgumentException(
                if (locked) "Invalid Xray profile. Locked profile details are hidden."
                else redact(profile, it).ifBlank { "Invalid Xray profile." },
            )
        }
        log(
            locked,
            "stage=start" + if (locked) "" else
                " ${XrayConfig.summary(profile)}" +
                    " combo=${profile.xrayCombo.trim().lowercase().ifBlank { "direct" }}" +
                    " overDns=${profile.xrayOverDns}",
        )
        try {
            // Structured profile only; Go generates the config and
            // installs the combo pre-dialer itself.
            Mobile.startXray(XrayConfig.structuredProfileJson(profile), null)
        } catch (e: Throwable) {
            // Only stop the core if this start still owns it; a
            // stop+reconnect may already have started a new one.
            if (gen == generation) stopInternal()
            log(locked, "stage=core-start result=failed class=${e.javaClass.simpleName}")
            throw IllegalStateException(
                "Xray core failed to start (${e.javaClass.simpleName})" +
                    if (locked) ". Locked profile details are hidden."
                    else redact(profile, e.message)
                        .takeIf { it.isNotBlank() }
                        ?.let { ": $it" } ?: ".",
            )
        }
        log(locked, "stage=core-start result=ok")
        val countersBefore = rawByteTotals()
        val probe = try {
            probeThroughTunnel(profile, gen)
        } catch (e: Throwable) {
            // Clear failure state: no zombie core holding 1080, no
            // stale connectedSinceMs for the UI to render CONNECTED.
            // Guarded by generation: never kill a newer session.
            if (gen == generation) stopInternal()
            connectedSinceMs = 0L
            lastProbeMs = 0L
            throw e
        }
        // Data probe proved the outbound; TUN DNS is a separate
        // leg (UDP :53 -> Go dns outbound -> DNS-over-TCP/DoH
        // through the outbound). HTTP-ok + DNS-dead is still a
        // hollow Connected for browsing, so probe the exact
        // TUN DNS path before CONNECTED.
        if (!probeTunDns(profile, gen)) {
            if (gen == generation) stopInternal()
            connectedSinceMs = 0L
            lastProbeMs = 0L
            throw IllegalStateException(
                "Xray data flows but DNS resolution failed " +
                    "through the tunnel. Check the profile " +
                    "DNS override / server DNS egress.",
            )
        }
        lastProbeMs = probe.latencyMs
        connectedSinceMs = System.currentTimeMillis()
        // Stats grace runs async: TUN + Connected must not
        // wait up to 1.5 s for counters to move.
        Thread({
            if (gen == generation) {
                checkCounters(profile, countersBefore)
            }
        }, "xray-counters").apply { isDaemon = true }.start()
        log(
            locked,
            "stage=connected probe=${probe.method} " +
                "latencyMs=${probe.latencyMs} attempts=${probe.attempts}",
        )
    }

    fun stop() {
        synchronized(this) { generation++ }
        stopInternal()
    }

    private fun stopInternal() {
        // Clear state first so nothing renders CONNECTED off a
        // stale timestamp while Go is still tearing down.
        connectedSinceMs = 0L
        lastProbeMs = 0L
        // Go StopXray also stops any combo relay it started.
        try { Mobile.stopXray() } catch (_: Throwable) {}
    }

    fun isRunning(): Boolean = try { Mobile.isXrayRunning() } catch (e: Throwable) { false }

    /**
     * (down, up) cumulative bytes, or null when unknown. Never
     * fabricates zeros: unparseable/negative Go output is null,
     * and while [countersUnproven] a 0,0 reading is null (the UI
     * shows "—", not DOWN 0) until real counters move.
     */
    fun byteTotals(): Pair<Long, Long>? {
        val totals = rawByteTotals() ?: return null
        if (countersUnproven) {
            if (totals.first == 0L && totals.second == 0L) return null
            countersUnproven = false
            AppLog.add("xray", "stage=counters result=moving down=${totals.first} up=${totals.second}")
        }
        return totals
    }

    private fun rawByteTotals(): Pair<Long, Long>? {
        val s = try { Mobile.xrayByteTotals() } catch (e: Throwable) { "" }
        val parts = s.trim().split(",")
        if (parts.size != 2) return null
        val down = parts[0].trim().toLongOrNull() ?: return null
        val up = parts[1].trim().toLongOrNull() ?: return null
        if (down < 0 || up < 0) return null
        return down to up
    }

    /** After a proven probe the counters must have moved; if Go
     *  stats are not wired they stay 0,0 — say so in the log
     *  (diagnosable) instead of silently showing DOWN 0 forever. */
    private fun checkCounters(profile: TunnelProfile, before: Pair<Long, Long>?) {
        // Stats may update asynchronously; give them a short grace.
        var after = rawByteTotals()
        var waited = 0
        while (waited < 1500 && !countersMoved(before, after)) {
            try {
                Thread.sleep(250)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            waited += 250
            after = rawByteTotals()
        }
        if (countersMoved(before, after)) {
            countersUnproven = false
            log(
                profile.locked,
                "stage=counters result=ok down=${after!!.first} up=${after.second}",
            )
        } else {
            countersUnproven = true
            log(
                profile.locked,
                "stage=counters result=not-moving " +
                    "down=${after?.first} up=${after?.second} " +
                    "(probe moved real bytes; Go stats may be unwired)",
            )
        }
    }

    private fun countersMoved(
        before: Pair<Long, Long>?,
        after: Pair<Long, Long>?,
    ): Boolean {
        if (after == null) return false
        if (before == null) return after.first > 0 || after.second > 0
        return after.first > before.first || after.second > before.second
    }

    // ---- real data probe -------------------------------------------

    private class ProbeOk(val method: String, val latencyMs: Long, val attempts: Int)

    private class ProbeFail(val kind: String) : Exception(kind)

    private data class HttpTarget(
        val host: String, val port: Int, val path: String,
        val expectStatus: Int, val marker: String?,
    )

    private val httpTargets = listOf(
        HttpTarget("connectivitycheck.gstatic.com", 80, "/generate_204", 204, null),
        HttpTarget("cp.cloudflare.com", 80, "/generate_204", 204, null),
        HttpTarget("example.com", 80, "/", 200, "Example Domain"),
    )
    private val tlsTargets = listOf(
        HttpTarget("connectivitycheck.gstatic.com", 443, "/generate_204", 204, null),
        HttpTarget("example.com", 443, "/", 200, "Example Domain"),
    )
    private val dnsResolvers = listOf("1.1.1.1", "8.8.8.8")

    /**
     * Retry rounds of (HTTP, DNS-TCP, TLS) until one exchange
     * succeeds or the deadline passes. Dead outbound = clear
     * failure with the last stage kinds, never CONNECTED.
     */
    private fun probeThroughTunnel(profile: TunnelProfile, gen: Int): ProbeOk {
        val locked = profile.locked
        // Xray-over-DNS rides the SlowDNS transport: each exchange
        // costs tunnel RTTs, so it gets a longer budget. A combo
        // payload/proxy hop is slower than direct too.
        val slow = profile.xrayOverDns
        // DNSTT legs are multi-second TXT round trips: 15 s
        // legs inside a 60 s deadline false-failed healthy
        // SlowDNS connects (one round burned 45 s).
        val deadlineMs = System.currentTimeMillis() +
            if (slow) 120_000 else 30_000
        val attemptTimeoutMs = if (slow) 25_000 else 7_000
        var attempts = 0
        var round = 0
        var lastKinds = listOf<String>()
        var lastLoggedKinds = listOf<String>()
        var inboundSeen = false
        while (System.currentTimeMillis() < deadlineMs) {
            if (gen != generation || Thread.currentThread().isInterrupted) {
                log(locked, "stage=probe result=cancelled attempts=$attempts")
                throw IllegalStateException("Xray connect cancelled.")
            }
            if (!isRunning()) {
                log(locked, "stage=probe result=core-stopped attempts=$attempts")
                throw IllegalStateException(
                    "Xray core stopped during connect — check server, combo and payload.")
            }
            val kinds = mutableListOf<String>()
            fun budget(): Int = minOf(
                attemptTimeoutMs,
                (deadlineMs - System.currentTimeMillis()).toInt(),
            )
            // 1) HTTP fetch, domain-form CONNECT = remote DNS.
            val http = httpTargets[round % httpTargets.size]
            attempts++
            try {
                val t0 = System.currentTimeMillis()
                httpProbe(http, budget(), tls = false)
                inboundSeen = true
                log(locked, "stage=probe-http result=ok attempt=$attempts")
                return ProbeOk("http", System.currentTimeMillis() - t0, attempts)
            } catch (e: ProbeFail) {
                kinds += "http:${e.kind}"
                if (e.kind != "inbound-refused") inboundSeen = true
                logFail(locked, "probe-http", e.kind, attempts, round, lastLoggedKinds)
            }
            // 2) DNS-over-TCP with a validated answer.
            attempts++
            try {
                val t0 = System.currentTimeMillis()
                dnsProbe(dnsResolvers[round % dnsResolvers.size], budget())
                inboundSeen = true
                log(locked, "stage=probe-dns result=ok attempt=$attempts")
                return ProbeOk("dns", System.currentTimeMillis() - t0, attempts)
            } catch (e: ProbeFail) {
                kinds += "dns:${e.kind}"
                if (e.kind != "inbound-refused") inboundSeen = true
                logFail(locked, "probe-dns", e.kind, attempts, round, lastLoggedKinds)
            }
            // 3) TLS + HTTPS (53/80 blocked, 443 open).
            val tls = tlsTargets[round % tlsTargets.size]
            attempts++
            try {
                val t0 = System.currentTimeMillis()
                httpProbe(tls, budget(), tls = true)
                inboundSeen = true
                log(locked, "stage=probe-tls result=ok attempt=$attempts")
                return ProbeOk("tls", System.currentTimeMillis() - t0, attempts)
            } catch (e: ProbeFail) {
                kinds += "tls:${e.kind}"
                if (e.kind != "inbound-refused") inboundSeen = true
                logFail(locked, "probe-tls", e.kind, attempts, round, lastLoggedKinds)
            }
            if (kinds != lastLoggedKinds) lastLoggedKinds = kinds
            lastKinds = kinds
            round++
            // Inbound not listening yet is a startup race: retry
            // fast. A listening inbound with a dead outbound gets
            // a short backoff so a slow server can still come up.
            val backoff = if (!inboundSeen) {
                250L
            } else if (slow) {
                3_000L
            } else {
                1500L
            }
            val remaining = deadlineMs - System.currentTimeMillis()
            if (remaining <= 0) break
            try {
                Thread.sleep(minOf(backoff, remaining))
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException("Xray connect cancelled.")
            }
        }
        log(
            locked,
            "stage=probe result=failed attempts=$attempts " +
                "last=${lastKinds.joinToString(",")}",
        )
        throw IllegalStateException(
            if (!inboundSeen) {
                "Xray core did not open its local SOCKS inbound — " +
                    "the core failed to start properly."
            } else if (profile.xrayOverDns) {
                // Classified underlay hint, secret-free so it
                // can show even locked (service allowlist).
                "SlowDNS upstream check: no data through " +
                    "the DNS underlay " +
                    "(${lastKinds.joinToString(", ")}). " +
                    "If the provider upstream is SSH, set " +
                    "DNSTT upstream = SSH with the " +
                    "SlowDNS account. A WS+TLS link needs " +
                    "a TLS upstream port; plain WS needs " +
                    "the plain WS port — link address/port " +
                    "must match the upstream."
            } else {
                "Xray connected to the server but no data came " +
                    "through the tunnel (${lastKinds.joinToString(", ")}). " +
                    "Check server, UUID/password, combo and payload."
            },
        )
    }

    private fun logFail(
        locked: Boolean, stage: String, kind: String,
        attempt: Int, round: Int, lastLoggedKinds: List<String>,
    ) {
        val tag = when (stage) {
            "probe-http" -> "http"
            "probe-dns" -> "dns"
            else -> "tls"
        }
        if (round == 0 || "$tag:$kind" !in lastLoggedKinds) {
            log(locked, "stage=$stage result=failed kind=$kind attempt=$attempt")
        }
    }

    /** Open a SOCKS5 CONNECT through the tunnel. Domain form
     *  (ATYP=3) forces remote resolution; IP form only for the
     *  DNS-resolver probe. Parses the reply bound address by
     *  ATYP — a fixed 10-byte read corrupts domain/IPv6 replies. */
    private fun socksConnect(host: String, port: Int, timeoutMs: Int): Socket {
        val socket = Socket()
        try {
            try {
                socket.connect(InetSocketAddress("127.0.0.1", SOCKS_PORT), 1500)
            } catch (e: ConnectException) {
                throw ProbeFail("inbound-refused")
            } catch (e: SocketTimeoutException) {
                throw ProbeFail("inbound-timeout")
            }
            socket.soTimeout = timeoutMs
            socket.tcpNoDelay = true
            val out = socket.getOutputStream()
            val inp = socket.getInputStream()
            out.write(byteArrayOf(5, 1, 0))
            out.flush()
            val greet = readExactly(inp, 2, "greeting")
            if (greet[0].toInt() != 5 || greet[1].toInt() != 0) {
                throw ProbeFail("greeting-rejected")
            }
            val isIpv4 = host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))
            val request = if (isIpv4) {
                val octets = host.split(".").map { it.toInt() }
                byteArrayOf(5, 1, 0, 1) +
                    octets.map { it.toByte() }.toByteArray() +
                    byteArrayOf((port shr 8).toByte(), port.toByte())
            } else {
                val name = host.toByteArray(Charsets.US_ASCII)
                byteArrayOf(5, 1, 0, 3, name.size.toByte()) + name +
                    byteArrayOf((port shr 8).toByte(), port.toByte())
            }
            out.write(request)
            out.flush()
            val head = readExactly(inp, 4, "connect-reply")
            if (head[0].toInt() != 5) throw ProbeFail("connect-reply-invalid")
            val rep = head[1].toInt() and 0xFF
            if (rep != 0) throw ProbeFail("socks-rep-$rep")
            val boundLen = when (head[3].toInt() and 0xFF) {
                1 -> 4
                3 -> readExactly(inp, 1, "connect-reply")[0].toInt() and 0xFF
                4 -> 16
                else -> throw ProbeFail("connect-reply-invalid")
            }
            readExactly(inp, boundLen + 2, "connect-reply")
            return socket
        } catch (e: ProbeFail) {
            try { socket.close() } catch (_: Exception) {}
            throw e
        } catch (e: SocketTimeoutException) {
            try { socket.close() } catch (_: Exception) {}
            throw ProbeFail("timeout")
        } catch (e: EOFException) {
            try { socket.close() } catch (_: Exception) {}
            throw ProbeFail("eof")
        } catch (e: Exception) {
            try { socket.close() } catch (_: Exception) {}
            throw ProbeFail("io-${e.javaClass.simpleName}")
        }
    }

    private fun readExactly(inp: InputStream, count: Int, stage: String): ByteArray {
        val buf = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = inp.read(buf, read, count - read)
            if (n < 0) throw ProbeFail("eof-$stage")
            read += n
        }
        return buf
    }

    /** HTTP(S) GET through the tunnel; success only on the exact
     *  expected status (and body marker when set) — real bytes
     *  from the real target, not a proxy's own answer. */
    private fun httpProbe(target: HttpTarget, timeoutMs: Int, tls: Boolean) {
        val raw = socksConnect(target.host, target.port, timeoutMs)
        var socket: Socket = raw
        try {
            if (tls) {
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = factory.createSocket(
                    raw, target.host, target.port, true,
                ) as SSLSocket
                ssl.soTimeout = timeoutMs
                ssl.sslParameters = ssl.sslParameters.apply {
                    serverNames = listOf(SNIHostName(target.host))
                    endpointIdentificationAlgorithm = "HTTPS"
                }
                try {
                    ssl.startHandshake()
                } catch (e: SocketTimeoutException) {
                    throw ProbeFail("timeout")
                } catch (e: Exception) {
                    throw ProbeFail("tls-${e.javaClass.simpleName}")
                }
                socket = ssl
            }
            val out: OutputStream = socket.getOutputStream()
            val inp: InputStream = socket.getInputStream()
            out.write(
                ("GET ${target.path} HTTP/1.1\r\n" +
                    "Host: ${target.host}\r\n" +
                    "User-Agent: NitrogenTunnel-probe\r\n" +
                    "Connection: close\r\n\r\n")
                    .toByteArray(Charsets.US_ASCII),
            )
            out.flush()
            val deadline = System.currentTimeMillis() + timeoutMs
            val received = StringBuilder()
            val chunk = ByteArray(2048)
            while (received.length < 8192) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) break
                socket.soTimeout = remaining.toInt().coerceAtLeast(1)
                val n = try {
                    inp.read(chunk)
                } catch (e: SocketTimeoutException) {
                    break
                }
                if (n < 0) break
                received.append(String(chunk, 0, n, Charsets.ISO_8859_1))
                if (httpSatisfied(received.toString(), target)) return
                // Headers complete but status already wrong: fail
                // fast instead of waiting out the timeout.
                val status = httpStatus(received.toString())
                if (status != null && status != target.expectStatus) {
                    throw ProbeFail("http-status-$status")
                }
            }
            val text = received.toString()
            val status = httpStatus(text)
                ?: throw ProbeFail(
                    if (text.isEmpty()) "no-response" else "http-invalid",
                )
            if (status != target.expectStatus) {
                throw ProbeFail("http-status-$status")
            }
            if (target.marker != null && !text.contains(target.marker)) {
                throw ProbeFail("http-marker-missing")
            }
        } catch (e: ProbeFail) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw ProbeFail("timeout")
        } catch (e: Exception) {
            throw ProbeFail("io-${e.javaClass.simpleName}")
        } finally {
            try { socket.close() } catch (_: Exception) {}
            if (socket !== raw) try { raw.close() } catch (_: Exception) {}
        }
    }

    private fun httpStatus(text: String): Int? {
        if (!text.startsWith("HTTP/")) return null
        val lineEnd = text.indexOf("\r\n").takeIf { it > 0 } ?: return null
        return text.substring(0, lineEnd)
            .split(" ").getOrNull(1)?.toIntOrNull()
    }

    private fun httpSatisfied(text: String, target: HttpTarget): Boolean {
        if (httpStatus(text) != target.expectStatus) return false
        // 204 has no body; headers alone prove the round trip.
        if (target.marker == null) return text.contains("\r\n\r\n")
        return text.contains(target.marker)
    }

    /** DNS A query over TCP through the tunnel; the answer must
     *  echo our txid, be a response, rcode 0, with >=1 answer. */
    private fun dnsProbe(resolver: String, timeoutMs: Int) {
        val socket = socksConnect(resolver, 53, timeoutMs)
        try {
            val txid = (System.nanoTime() and 0xFFFF).toInt()
            val query = buildDnsQuery(txid, "example.com")
            val out = socket.getOutputStream()
            val inp = socket.getInputStream()
            out.write(
                byteArrayOf(
                    (query.size shr 8).toByte(), query.size.toByte(),
                ) + query,
            )
            out.flush()
            val lenBytes = readExactly(inp, 2, "dns-length")
            val length = ((lenBytes[0].toInt() and 0xFF) shl 8) or
                (lenBytes[1].toInt() and 0xFF)
            if (length < 12 || length > 4096) throw ProbeFail("dns-invalid")
            val resp = readExactly(inp, length, "dns-answer")
            val respTxid = ((resp[0].toInt() and 0xFF) shl 8) or
                (resp[1].toInt() and 0xFF)
            val flags = ((resp[2].toInt() and 0xFF) shl 8) or
                (resp[3].toInt() and 0xFF)
            val answers = ((resp[6].toInt() and 0xFF) shl 8) or
                (resp[7].toInt() and 0xFF)
            val isResponse = flags and 0x8000 != 0
            val rcode = flags and 0x000F
            if (respTxid != txid || !isResponse || rcode != 0 || answers < 1) {
                throw ProbeFail("dns-invalid")
            }
        } catch (e: ProbeFail) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw ProbeFail("timeout")
        } catch (e: Exception) {
            throw ProbeFail("io-${e.javaClass.simpleName}")
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    /**
     * TUN DNS leg: SOCKS UDP ASSOCIATE + A query to the TUN
     * resolver (8.8.8.8:53, or the profile override first IP) —
     * exactly what apps' DNS does through tun2socks. Retries a
     * few times; false only after all fail. Stage-logged.
     */
    private fun probeTunDns(profile: TunnelProfile, gen: Int): Boolean {
        val locked = profile.locked
        val resolver = profile.xrayDnsOverride.split(",")
            .map { it.trim() }
            .firstOrNull {
                it.matches(Regex("""^(\d{1,3}\.){3}\d{1,3}$"""))
            } ?: "8.8.8.8"
        val timeoutMs = if (profile.xrayOverDns) 25_000 else 6_000
        repeat(3) { attempt ->
            if (gen != generation) return false
            val t0 = System.currentTimeMillis()
            try {
                tunDnsOnce(resolver, timeoutMs)
                log(
                    locked,
                    "stage=probe-tun-dns result=ok " +
                        "attempt=${attempt + 1} " +
                        "ms=${System.currentTimeMillis() - t0}",
                )
                ConnectLog.dnsProbe(
                    "xray", "ok",
                    System.currentTimeMillis() - t0,
                    "attempt=${attempt + 1}",
                )
                return true
            } catch (e: ProbeFail) {
                log(
                    locked,
                    "stage=probe-tun-dns result=failed " +
                        "kind=${e.kind} attempt=${attempt + 1}",
                )
                ConnectLog.dnsProbe(
                    "xray", "failed",
                    System.currentTimeMillis() - t0,
                    "kind=${e.kind} attempt=${attempt + 1}",
                )
            }
        }
        return false
    }

    private fun tunDnsOnce(resolver: String, timeoutMs: Int) {
        val ctrl = Socket()
        var udp: DatagramSocket? = null
        try {
            try {
                ctrl.connect(
                    InetSocketAddress("127.0.0.1", SOCKS_PORT), 1500,
                )
            } catch (e: ConnectException) {
                throw ProbeFail("inbound-refused")
            }
            ctrl.soTimeout = timeoutMs
            val out = ctrl.getOutputStream()
            val inp = ctrl.getInputStream()
            out.write(byteArrayOf(5, 1, 0)); out.flush()
            val greet = readExactly(inp, 2, "greeting")
            if (greet[0].toInt() != 5 || greet[1].toInt() != 0) {
                throw ProbeFail("greeting-rejected")
            }
            out.write(byteArrayOf(5, 3, 0, 1, 0, 0, 0, 0, 0, 0))
            out.flush()
            val head = readExactly(inp, 4, "udp-associate")
            if (head[1].toInt() != 0) {
                throw ProbeFail("udp-associate-rep-${head[1].toInt() and 0xFF}")
            }
            val boundLen = when (head[3].toInt() and 0xFF) {
                1 -> 4
                3 -> readExactly(inp, 1, "udp-associate")[0]
                    .toInt() and 0xFF
                4 -> 16
                else -> throw ProbeFail("udp-associate-invalid")
            }
            val bound = readExactly(inp, boundLen + 2, "udp-associate")
            val relayPort = ((bound[boundLen].toInt() and 0xFF) shl 8) or
                (bound[boundLen + 1].toInt() and 0xFF)
            val txid = (System.nanoTime() and 0xFFFF).toInt()
            val query = buildDnsQuery(txid, "example.com")
            val octets = resolver.split(".").map { it.toInt() }
            val pkt = byteArrayOf(0, 0, 0, 1) +
                octets.map { it.toByte() }.toByteArray() +
                byteArrayOf(0, 53) + query
            udp = DatagramSocket()
            udp.soTimeout = timeoutMs
            udp.connect(InetSocketAddress("127.0.0.1", relayPort))
            udp.send(DatagramPacket(pkt, pkt.size))
            val buf = ByteArray(2048)
            val respPkt = DatagramPacket(buf, buf.size)
            try {
                udp.receive(respPkt)
            } catch (e: SocketTimeoutException) {
                throw ProbeFail("timeout")
            }
            // Strip SOCKS UDP header by ATYP.
            val data = buf.copyOf(respPkt.length)
            if (data.size < 4) throw ProbeFail("dns-invalid")
            val headerLen = when (data[3].toInt() and 0xFF) {
                1 -> 10
                3 -> if (data.size > 4) {
                    7 + (data[4].toInt() and 0xFF)
                } else {
                    throw ProbeFail("dns-invalid")
                }
                4 -> 22
                else -> throw ProbeFail("dns-invalid")
            }
            if (data.size < headerLen + 12) {
                throw ProbeFail("dns-invalid")
            }
            val resp = data.copyOfRange(headerLen, data.size)
            val respTxid = ((resp[0].toInt() and 0xFF) shl 8) or
                (resp[1].toInt() and 0xFF)
            val flags = ((resp[2].toInt() and 0xFF) shl 8) or
                (resp[3].toInt() and 0xFF)
            val answers = ((resp[6].toInt() and 0xFF) shl 8) or
                (resp[7].toInt() and 0xFF)
            if (respTxid != txid || flags and 0x8000 == 0 ||
                flags and 0x000F != 0 || answers < 1
            ) {
                throw ProbeFail("dns-invalid")
            }
        } catch (e: ProbeFail) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw ProbeFail("timeout")
        } catch (e: Exception) {
            throw ProbeFail("io-${e.javaClass.simpleName}")
        } finally {
            try { udp?.close() } catch (_: Exception) {}
            try { ctrl.close() } catch (_: Exception) {}
        }
    }

    private fun buildDnsQuery(txid: Int, name: String): ByteArray {
        val out = mutableListOf<Byte>()
        fun u16(v: Int) {
            out += (v shr 8).toByte(); out += v.toByte()
        }
        u16(txid); u16(0x0100) // RD
        u16(1); u16(0); u16(0); u16(0)
        for (label in name.split(".")) {
            out += label.length.toByte()
            label.forEach { out += it.code.toByte() }
        }
        out += 0; u16(1); u16(1) // A, IN
        return out.toByteArray()
    }

    // ---- redaction / logging ---------------------------------------

    private fun log(locked: Boolean, message: String) {
        // Callers build messages from stage names, counters and
        // (unlocked only) protocol summary / combo mode. No host,
        // link, UUID, SNI or payload ever reaches this point.
        // `locked` is part of the contract: locked lines are
        // stage-only, enforced at the call sites above.
        AppLog.add("xray", message)
    }

    /** Strip every profile secret (and link-shaped text) from a
     *  message before it can reach logs or the status UI. */
    private fun redact(profile: TunnelProfile, message: String?): String {
        var out = message?.trim().orEmpty()
        if (out.isEmpty()) return ""
        if (profile.locked) return ""
        val link = try {
            val cfg = profile.xrayConfig.trim()
            if (XrayConfig.looksLikeJson(cfg)) XrayConfig.parseJsonLink(cfg)
            else XrayConfig.parseLink(cfg)
        } catch (e: Exception) {
            null
        }
        val secrets = buildList {
            add(profile.xrayConfig)
            add(profile.xrayProxyHost)
            add(profile.xrayProxyUsername)
            add(profile.xrayProxyPassword)
            add(profile.xrayPayload)
            add(profile.xraySni)
            add(profile.xrayWsHost)
            add(profile.xrayWsPath)
            add(profile.xrayPinnedPeerCertSha256)
            add(profile.xrayVerifyPeerCertByName)
            add(profile.domain)
            add(profile.publicKey)
            link?.let {
                add(it.host); add(it.id); add(it.sni)
                add(it.hostHeader); add(it.path); add(it.serviceName)
                add(it.publicKey); add(it.shortId); add(it.spiderX)
                add(it.obfsPassword); add(it.name)
            }
        }.map { it.trim() }
            .filter { it.length >= 3 }
            .distinct()
            .sortedByDescending { it.length }
        for (secret in secrets) {
            out = out.replace(secret, "***", ignoreCase = true)
        }
        out = out.replace(
            Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://\S+"""), "***",
        )
        out = out.replace(
            Regex(
                """[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-""" +
                    """[0-9a-fA-F]{4}-[0-9a-fA-F]{12}""",
            ),
            "***",
        )
        return out.take(300)
    }
}
