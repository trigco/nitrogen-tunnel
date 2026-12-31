package com.trigco.nitrogen.core

import java.util.Base64
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.TunnelProfile
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Dialer chain for every SSH mode: builds the raw byte stream
 * the SSH handshake then runs over. Handshake logic mirrors
 * the proven OpenVpnRelay (payload split markers, 200/101
 * proxy answers, SOCKS5, trust-all TLS wrap because the SSH
 * host key inside still authenticates the server), extended
 * with SOCKS4, proxy+TLS, and real WebSocket framing
 * (masked client binary frames, ping/pong, fragmentation).
 *
 * [protect] marks each socket to bypass our own TUN; the
 * service passes VpnService.protect, tests pass null.
 * Hostnames resolve once before the TUN exists and the cache
 * is reused on reconnects so DNS cannot leak to the carrier.
 */
class SshDialer(
    private val profile: TunnelProfile,
    private val protect: ((Socket) -> Boolean)? = null,
) {
    class Dialed(
        val socket: Socket,
        val input: InputStream,
        val output: OutputStream,
        /** Stage that produced the stream, for Logs. */
        val stage: String,
    )

    /** TLS knobs that differ per splice variant. */
    private class TlsOptions(
        val firstWrite: ByteArray? = null,
        val tls12Only: Boolean = false,
        // ECDHE+AEAD suites only: False Start eligible
        // and a smaller ClientHello. Banner/stunnel
        // variant stays unrestricted as escape hatch.
        val ecdheAeadOnly: Boolean = false,
    )

    private class TlsVariant(
        val name: String,
        val options: TlsOptions,
        val run: (SSLSocket, AttemptContext) -> Dialed,
    )

    /**
     * Per-attempt stage timings for Logs. Variant name and
     * numbers only — never host, SNI, payload or credential,
     * locked or manual, so a shared log cannot leak a
     * profile. -1 = stage not reached.
     */
    internal class AttemptStats(val variant: String) {
        private val startedNs = System.nanoTime()
        @Volatile var dnsMs = -1L
        @Volatile var tcpMs = -1L
        @Volatile var tlsMs = -1L
        @Volatile var writeGapMs = -1L
        @Volatile var firstByteMs = -1L
        @Volatile var bannerMs = -1L
        @Volatile var dnsAddrs = -1
        @Volatile var protectResult = "-"
        @Volatile var firstClass = "-"
        @Volatile var error = "-"

        fun elapsedMs(): Long =
            (System.nanoTime() - startedNs) / 1_000_000

        fun noteFirstBytes(bytes: ByteArray, off: Int, len: Int) {
            if (len <= 0) return
            val text = String(bytes, off, len, Charsets.ISO_8859_1)
            if (firstByteMs < 0) {
                firstByteMs = elapsedMs()
                firstClass = when {
                    text.startsWith("HTTP/") ->
                        text.split(' ').getOrNull(1)
                            ?.take(3)?.toIntOrNull()?.toString()
                            ?: "http"
                    text.contains("SSH-") -> "banner"
                    else -> "garbage"
                }
            }
            if (text.contains("SSH-") &&
                (firstClass == "101" || firstClass == "200")
            ) {
                firstClass = "$firstClass+banner"
            }
        }

        fun noteEof() {
            if (firstByteMs < 0) firstClass = "eof"
        }

        fun noteTimeout() {
            if (firstByteMs < 0) firstClass = "timeout"
        }

        fun line(outcome: String): String =
            "ssl attempt $variant $outcome " +
                "dns=${dnsMs}ms/${dnsAddrs}addr " +
                "tcp=${tcpMs}ms tls=${tlsMs}ms " +
                "writeGap=${writeGapMs}ms " +
                "firstByte=${firstByteMs}ms " +
                "banner=${bannerMs}ms class=$firstClass " +
                "protect=$protectResult err=$error " +
                "total=${elapsedMs()}ms"

        fun log(outcome: String) {
            val line = line(outcome)
            AppLog.add("ssh", line)
            // Persistent too: if the process dies mid-race
            // (v0.8.64) the stage trail survives for Logs.
            CrashLog.record(line)
        }
    }

    /**
     * One ladder attempt: deadline, stats, and every socket
     * it opens (registered before connect/handshake) so a
     * winner or the total budget can cancel losers at any
     * stage instead of leaving handshakes running.
     */
    internal class AttemptContext(
        val stats: AttemptStats,
        val deadlineMs: Long,
    ) {
        val cancelled = AtomicBoolean(false)
        private val sockets =
            java.util.concurrent.ConcurrentHashMap
                .newKeySet<Socket>()

        fun register(socket: Socket) {
            sockets += socket
            if (cancelled.get()) SshDialer.closeQuietly(socket)
        }

        fun cancel() {
            cancelled.set(true)
            sockets.forEach { SshDialer.closeQuietly(it) }
        }

        /** Read/connect timeout capped by the deadline. */
        fun timeoutMs(capMs: Int): Int {
            if (deadlineMs == Long.MAX_VALUE) return capMs
            val remaining = deadlineMs - System.currentTimeMillis()
            return remaining.coerceIn(1L, capMs.toLong()).toInt()
        }

        fun expired(): Boolean =
            deadlineMs != Long.MAX_VALUE &&
                System.currentTimeMillis() >= deadlineMs
    }

    private val resolved:
        MutableMap<String, List<InetAddress>> =
        java.util.concurrent.ConcurrentHashMap()

    /** Resolve mode hostnames pre-TUN (best effort). */
    fun preResolve() {
        for (host in listOf(
            OpenVpnConfig.bareHost(profile.sshHost),
            OpenVpnConfig.bareHost(profile.sshProxyHost),
        )) {
            if (host.isNotEmpty() && !resolved.containsKey(host)) {
                try {
                    resolved[host] =
                        InetAddress.getAllByName(host).toList()
                } catch (_: Exception) {
                }
            }
        }
    }

    /** Dial according to the profile mode. Blocking; IO thread.
     *  SLOWDNS is dialed by the engine through the Go DNS
     *  core's SOCKS endpoint, never here. */
    fun dial(): Dialed {
        val host = profile.sshHost.trim()
        val port = profile.sshPort
        return when (profile.sshMode) {
            SshMode.DIRECT -> {
                val socket = protectedSocket(host, port)
                try {
                    plain(socket, ByteArray(0), "direct")
                } catch (e: Exception) {
                    closeQuietly(socket); throw e
                }
            }
            SshMode.DIRECT_PAYLOAD -> {
                val socket = protectedSocket(host, port)
                try {
                    sendPayload(
                        socket.outputStream,
                        SshConfig.expandPayload(profile),
                    )
                    // Server may answer HTTP (101/200) or speak
                    // SSH directly; both splice.
                    val pending = readHttpResponse(
                        socket, expectHttp = false,
                    )
                    plain(socket, pending, "direct+payload")
                } catch (e: Exception) {
                    closeQuietly(socket); throw e
                }
            }
            SshMode.HTTP_PROXY, SshMode.HTTP_PROXY_PAYLOAD -> {
                val socket = proxySocket()
                try {
                    val pending = httpProxyHandshake(socket)
                    plain(socket, pending, "http-proxy")
                } catch (e: Exception) {
                    closeQuietly(socket); throw e
                }
            }
            SshMode.SOCKS5_PROXY -> {
                val socket = proxySocket()
                try {
                    socks5Handshake(socket, host, port)
                    plain(socket, ByteArray(0), "socks5")
                } catch (e: Exception) {
                    closeQuietly(socket); throw e
                }
            }
            SshMode.SOCKS4_PROXY -> {
                val socket = proxySocket()
                try {
                    socks4Handshake(socket, host, port)
                    plain(socket, ByteArray(0), "socks4")
                } catch (e: Exception) {
                    closeQuietly(socket); throw e
                }
            }
            SshMode.SSL_SNI -> {
                val proxyHost = profile.sshProxyHost.trim()
                val targetHost = proxyHost.ifEmpty { host }
                // A stale proxy port alone must not hijack the
                // destination (blank proxy host = direct TLS).
                val targetPort = when {
                    proxyHost.isNotEmpty() &&
                        profile.sshProxyPort > 0 ->
                        profile.sshProxyPort
                    proxyHost.isNotEmpty() -> 443
                    else -> port
                }
                // Fail before the variant race, not inside it:
                // invalid SNI, or empty SNI with only an IP
                // target to fall back to, can never connect.
                OpenVpnConfig.requireSni(
                    profile.sshSni, targetHost,
                )
                dialTlsSsh("ssl-sni") { variant, ctx ->
                    val raw = protectedSocket(
                        targetHost, targetPort, ctx,
                    )
                    try {
                        wrapTls(
                            raw, targetHost,
                            profile.sshSni.trim(),
                            variant.options.firstWrite,
                            variant.options, ctx,
                        )
                    } catch (e: Throwable) {
                        closeQuietly(raw); throw e
                    }
                }
            }
            SshMode.PROXY_SNI -> {
                OpenVpnConfig.requireSni(profile.sshSni, host)
                // Proxy/payload first, TLS+SNI inside the tunnel
                // the proxy opened, SSH inside the TLS. Each
                // fallback attempt re-dials through the proxy.
                dialTlsSsh("proxy+ssl-sni") { variant, ctx ->
                    val socket = proxySocket(ctx)
                    try {
                        val pending =
                            httpProxyHandshake(socket, ctx)
                        val base = if (pending.isEmpty()) {
                            socket
                        } else {
                            PendingSocket(socket, pending)
                        }
                        wrapTls(
                            base, host, profile.sshSni.trim(),
                            variant.options.firstWrite,
                            variant.options, ctx,
                        )
                    } catch (e: Throwable) {
                        closeQuietly(socket); throw e
                    }
                }
            }
            SshMode.WS, SshMode.WS_TLS -> {
                val tlsMode = profile.sshMode == SshMode.WS_TLS
                val proxyHost = profile.sshProxyHost.trim()
                val targetHost = proxyHost.ifEmpty { host }
                val targetPort = when {
                    proxyHost.isNotEmpty() &&
                        profile.sshProxyPort > 0 ->
                        profile.sshProxyPort
                    proxyHost.isNotEmpty() -> if (tlsMode) 443 else 80
                    else -> port
                }
                if (tlsMode) {
                    OpenVpnConfig.requireSni(
                        profile.sshSni, wsHost(),
                    )
                }
                val wsCtx = if (tlsMode) {
                    AttemptContext(
                        AttemptStats("ws-tls"), Long.MAX_VALUE,
                    )
                } else {
                    null
                }
                val raw = protectedSocket(
                    targetHost, targetPort, wsCtx,
                )
                try {
                    if (tlsMode) {
                        val (request, requestKey) = wsRequest()
                        val stream = wrapTls(
                            raw, targetHost,
                            profile.sshSni.trim()
                                .ifEmpty { wsHost() },
                            request.toByteArray(
                                Charsets.ISO_8859_1,
                            ),
                            TlsOptions(ecdheAeadOnly = true),
                            wsCtx,
                        )
                        val dialed = wsUpgrade(
                            stream, "ws-tls",
                            alreadySent = true, ctx = wsCtx,
                            requestKey = requestKey,
                        )
                        wsCtx?.stats?.log("ok")
                        dialed
                    } else {
                        wsUpgrade(raw, "ws")
                    }
                } catch (e: Throwable) {
                    wsCtx?.stats?.let {
                        it.error = e.javaClass.simpleName
                        it.log("fail")
                    }
                    closeQuietly(raw); throw e
                }
            }
            SshMode.WS_PROXY -> {
                if (profile.sshSni.isNotBlank()) {
                    OpenVpnConfig.requireSni(
                        profile.sshSni, host,
                    )
                }
                val socket = proxySocket()
                try {
                    val pending = httpProxyHandshake(socket)
                    val base: Socket = if (pending.isEmpty()) {
                        socket
                    } else {
                        PendingSocket(socket, pending)
                    }
                    val stream: Socket =
                        if (profile.sshSni.isNotBlank()) {
                            wrapTls(
                                base, host, profile.sshSni.trim(),
                            )
                        } else {
                            base
                        }
                    wsUpgrade(stream, "ws via proxy")
                } catch (e: Exception) {
                    closeQuietly(socket); throw e
                }
            }
            SshMode.SLOWDNS -> throw IllegalStateException(
                "SlowDNS is dialed through the DNS tunnel, " +
                    "not the direct dialer.",
            )
        }
    }


    /**
     * Inside-TLS splice for SSL/SNI fronts (2026-12-31
     * probe of Md's ssh-ws host): that front closes the TLS
     * session if the first bytes do not arrive almost
     * immediately (~200 ms server-side), so every variant
     * sends its first flight in the same thread the moment
     * the handshake returns — or sends nothing, for stunnel
     * fronts that speak the banner first and would choke
     * on a payload. v0.8.65 still closed on every variant
     * on the carrier, so the ladder now varies what the
     * carrier/front can fingerprint, not just the payload:
     * Host = SNI vs SSH host, WS upgrade,
     * CONNECT, TLS 1.2 only, banner-first. Distinct
     * variants race (max [MAX_CONCURRENT], staggered);
     * ALPN http/1.1 on every variant (False Start).
     * a variant only wins with a real SSH banner in hand.
     * Per-attempt budget [ATTEMPT_BUDGET_MS], total
     * [TOTAL_BUDGET_MS] worst case.
     */
    private fun dialTlsSsh(
        stage: String,
        openTls: (TlsVariant, AttemptContext) -> SSLSocket,
    ): Dialed {
        val sni = profile.sshSni.trim()
        val host = profile.sshHost.trim()
        val sniOrHost = sni.ifEmpty { host }

        fun payloadVariant(
            name: String,
            payload: String,
            tls12Only: Boolean = false,
        ): TlsVariant {
            val bytes = payload.toByteArray(Charsets.ISO_8859_1)
            return TlsVariant(
                name,
                TlsOptions(
                    firstWrite = bytes,
                    tls12Only = tls12Only,
                    ecdheAeadOnly = true,
                ),
            ) { tls, ctx ->
                plain(
                    tls,
                    readHttpResponse(
                        tls, expectHttp = false,
                        waitMs = ATTEMPT_WAIT_MS, ctx = ctx,
                    ),
                    "$stage $name", ctx,
                )
            }
        }

        val variants = mutableListOf<TlsVariant>()
        val userPayload = if (profile.sshPayload.isNotBlank()) {
            SshConfig.expandPayload(profile)
        } else {
            null
        }
        if (userPayload != null) {
            // [split]/[delay_split] timed writes cannot
            // survive an SSL front's ~100 ms first-byte
            // deadline; strip the markers, send one flight,
            // and say so in Logs instead of failing silently.
            val stripped = userPayload
                .replace(OpenVpnConfig.SPLIT_MARKER, "")
                .replace(OpenVpnConfig.DELAY_SPLIT_MARKER, "")
            if (stripped != userPayload) {
                AppLog.add(
                    "ssh",
                    "split/delay markers ignored in SSL " +
                        "mode (front first-byte deadline)",
                )
            }
            variants += payloadVariant("user-payload", stripped)
        }
        // (a) 101 payload, Host = SNI, ALPN http/1.1 — the
        // shape probed working against the front.
        variants += payloadVariant(
            "101-sni", auto101Payload(sniOrHost),
        )
        // (b) 101 payload, Host = SSH host (ALPN http/1.1
        // like every variant — False Start needs it).
        variants += payloadVariant(
            "101-host", auto101Payload(host),
        )
        // (c) Proper WS upgrade, Host = SSH host.
        val (wsReq, wsKey) = wsRequest(
            hostOverride = host, includeExtra = false,
        )
        variants += TlsVariant(
            "ws-tls",
            TlsOptions(
                firstWrite = wsReq.toByteArray(
                    Charsets.ISO_8859_1,
                ),
                ecdheAeadOnly = true,
            ),
        ) { tls, ctx ->
            wsUpgrade(
                tls, "$stage ws-tls",
                alreadySent = true, ctx = ctx,
                requestKey = wsKey,
            )
        }
        // (d) CONNECT inside TLS (proxy-style front).
        variants += payloadVariant(
            "connect",
            connectPayload(host, profile.sshPort),
        )
        // (e) TLS 1.2 only + 101: different ClientHello,
        // and some fronts/carrier boxes mishandle 1.3.
        variants += payloadVariant(
            "101-tls12", auto101Payload(sniOrHost),
            tls12Only = true,
        )
        // (f) Banner-first (stunnel): send nothing, the
        // server speaks SSH first. Ciphers unrestricted.
        variants += TlsVariant(
            "banner", TlsOptions(),
        ) { tls, ctx ->
            plain(tls, ByteArray(0), "$stage banner", ctx)
        }
        return raceVariants(stage, variants, openTls)
    }

    /**
     * Race distinct variants, at most [MAX_CONCURRENT] at
     * once, starts staggered so flights do not collide.
     * First validated SSH banner wins; loser sockets are
     * closed at once (registered before connect, so even
     * a loser mid-handshake is cancelled). Fresh
     * SSLContext per attempt (see wrapTls) — no shared
     * session state across concurrent handshakes.
     */
    private fun raceVariants(
        stage: String,
        variants: List<TlsVariant>,
        openTls: (TlsVariant, AttemptContext) -> SSLSocket,
    ): Dialed {
        CrashLog.stage(
            "ssh ssl ladder start variants=${variants.size}",
        )
        val totalDeadline =
            System.currentTimeMillis() + TOTAL_BUDGET_MS
        val results = LinkedBlockingQueue<Result<Dialed>>()
        val winner = AtomicReference<Dialed?>(null)
        val winnerCtx = AtomicReference<AttemptContext?>(null)
        val contexts =
            java.util.concurrent.CopyOnWriteArrayList<
                AttemptContext>()
        var nextIndex = 0
        var running = 0
        var failures = 0
        var lastError: Exception? = null
        var lastStartMs = 0L
        var deadlineCancelled = false
        var graceEndMs = 0L

        fun startNext() {
            val variant = variants[nextIndex++]
            val ctx = AttemptContext(
                AttemptStats(variant.name),
                minOf(
                    System.currentTimeMillis() +
                        ATTEMPT_BUDGET_MS,
                    totalDeadline,
                ),
            )
            contexts += ctx
            running++
            lastStartMs = System.currentTimeMillis()
            Thread {
                try {
                    if (ctx.cancelled.get()) {
                        throw IllegalStateException("cancelled")
                    }
                    val tls = openTls(variant, ctx)
                    ctx.register(tls)
                    if (ctx.cancelled.get()) {
                        closeQuietly(tls)
                        throw IllegalStateException("cancelled")
                    }
                    val dialed = try {
                        variant.run(tls, ctx)
                    } catch (e: Throwable) {
                        closeQuietly(tls); throw e
                    }
                    if (winner.compareAndSet(null, dialed)) {
                        winnerCtx.set(ctx)
                        ctx.stats.log("ok")
                        results.put(Result.success(dialed))
                    } else {
                        closeQuietly(dialed.socket)
                        ctx.stats.log("cancelled")
                    }
                } catch (e: Throwable) {
                    // Error (not just Exception) must become
                    // a failed attempt, never process death.
                    ctx.stats.error = e.javaClass.simpleName
                    ctx.stats.log(
                        when {
                            winner.get() != null -> "cancelled"
                            ctx.expired() -> "timeout"
                            ctx.cancelled.get() -> "cancelled"
                            else -> "fail"
                        },
                    )
                    results.put(
                        Result.failure(
                            e as? Exception
                                ?: IllegalStateException(
                                    e.message
                                        ?: e.javaClass.simpleName,
                                ),
                        ),
                    )
                }
            }.apply {
                isDaemon = true
                name = "ssh-dial-${variant.name}"
            }.start()
        }

        while (true) {
            if (failures >= variants.size) break
            val now = System.currentTimeMillis()
            if (now >= totalDeadline) {
                if (!deadlineCancelled) {
                    deadlineCancelled = true
                    graceEndMs = now + 1_500
                    contexts.forEach { it.cancel() }
                } else if (now >= graceEndMs) {
                    break
                }
            }
            while (!deadlineCancelled &&
                running < MAX_CONCURRENT &&
                nextIndex < variants.size &&
                (nextIndex == 0 ||
                    now - lastStartMs >= STAGGER_MS)
            ) {
                startNext()
            }
            val result = results.poll(50, TimeUnit.MILLISECONDS)
                ?: continue
            result.getOrNull()?.let { dialed ->
                // Cancel every loser still in flight —
                // never the winner's own context/socket.
                contexts.forEach {
                    if (it !== winnerCtx.get()) it.cancel()
                }
                return dialed
            }
            failures++
            running--
            lastError =
                result.exceptionOrNull() as? Exception
        }
        contexts.forEach { it.cancel() }
        val summary = contexts.joinToString(" ") {
            "${it.stats.variant}=${it.stats.firstClass}" +
                "/${it.stats.error}"
        }
        AppLog.add(
            "ssh", "ssl ladder failed: $summary",
        )
        CrashLog.record("ssl ladder failed: $summary")
        throw IllegalStateException(
            "SSL/SNI connect failed on every variant " +
                "($summary). Check the SNI hostname, port " +
                "and mode. Last error: " +
                (lastError?.message ?: "connection closed"),
        )
    }

    /**
     * A framed-WS stream must still prove a real SSH
     * banner: read through the frames until the banner
     * shows, then prepend what was read (salvaged from the
     * banner, so pre-banner lines are dropped). Garbage /
     * EOF / silence fails instead of handing JSch a dead
     * stream. One overall deadline: a slow drip of
     * pre-banner bytes cannot stretch the wait forever.
     */
    private fun validateBannerDialed(
        dialed: Dialed,
        ctx: AttemptContext?,
    ): Dialed {
        val salvaged = readUntilBanner(
            dialed.socket, dialed.input, ByteArray(0), ctx,
        )
        val input = SequenceInputStream(
            ByteArrayInputStream(salvaged), dialed.input,
        )
        return Dialed(
            dialed.socket, input, dialed.output, dialed.stage,
        )
    }

    /**
     * Confirm the splice really reached sshd, in every
     * mode: pending bytes with a real SSH banner, or read
     * until it shows. RFC 4253 pre-banner lines are allowed
     * (and dropped), the banner may arrive split across
     * chunks, and EOF/silence/garbage fails with a plain
     * message instead of a dead stream for JSch.
     */
    private fun awaitBanner(
        socket: Socket,
        pending: ByteArray,
        ctx: AttemptContext? = null,
    ): ByteArray = readUntilBanner(
        socket, socket.inputStream, pending, ctx,
    )

    private fun readUntilBanner(
        socket: Socket,
        input: InputStream,
        pending: ByteArray,
        ctx: AttemptContext?,
    ): ByteArray {
        var data = pending
        ctx?.stats?.noteFirstBytes(data, 0, data.size)
        val waitMs = ctx?.timeoutMs(ATTEMPT_WAIT_MS)
            ?: BANNER_WAIT_MS
        val deadline = System.currentTimeMillis() + waitMs
        try {
            // Require a complete, well-formed banner LINE
            // (SSH-<ver>-<software>), not just the prefix:
            // "SSH-2.0" / "SSH-2.0-" / binary garbage after
            // the prefix reached JSch and NPE'd there
            // instead of failing cleanly here.
            while (bannerLineState(data) != BannerState.VALID) {
                if (bannerLineState(data) ==
                    BannerState.MALFORMED
                ) {
                    throw IllegalStateException(
                        "Server sent a malformed SSH banner; " +
                            "check host, port and mode.",
                    )
                }
                if (data.size >= MAX_PRE_BANNER_BYTES) {
                    throw IllegalStateException(
                        "Server sent data without an SSH " +
                            "banner; check host, port and mode.",
                    )
                }
                val remaining =
                    deadline - System.currentTimeMillis()
                if (remaining <= 0) {
                    ctx?.stats?.noteTimeout()
                    throw IllegalStateException(
                        "No SSH banner in time; check host, " +
                            "port and mode.",
                    )
                }
                try {
                    socket.soTimeout =
                        remaining.coerceAtMost(
                            Int.MAX_VALUE.toLong(),
                        ).toInt()
                } catch (_: Throwable) {
                }
                val buffer = ByteArray(8192)
                val read = try {
                    input.read(buffer)
                } catch (_: SocketTimeoutException) {
                    ctx?.stats?.noteTimeout()
                    throw IllegalStateException(
                        "No SSH banner in time; check host, " +
                            "port and mode.",
                    )
                }
                if (read < 0) {
                    ctx?.stats?.noteEof()
                    throw IllegalStateException(
                        "Server closed without an SSH banner; " +
                            "check host, port and mode.",
                    )
                }
                ctx?.stats?.noteFirstBytes(buffer, 0, read)
                data += buffer.copyOfRange(0, read)
            }
        } finally {
            try {
                socket.soTimeout = 0
            } catch (_: Throwable) {
            }
        }
        val salvaged = salvageBanner(data)
            ?: throw IllegalStateException(
                "Server answered without an SSH banner; " +
                    "check host, port and mode.",
            )
        ctx?.let { it.stats.bannerMs = it.stats.elapsedMs() }
        return salvaged
    }

    /**
     * Slice [data] from the SSH banner: prefer a banner
     * at a line start (after 101 headers / pre-banner
     * lines), salvage one glued to garbage on the same
     * line, else null. JSch then starts on a clean
     * banner instead of HTTP header lines.
     */
    private fun salvageBanner(data: ByteArray): ByteArray? {
        val text = String(data, Charsets.ISO_8859_1)
        var fallback = -1
        for (match in BANNER_REGEX.findAll(text)) {
            val at = match.range.first
            if (at == 0 || text[at - 1] == '\n') {
                return data.copyOfRange(at, data.size)
            }
            if (fallback < 0) fallback = at
        }
        return if (fallback >= 0) {
            data.copyOfRange(fallback, data.size)
        } else {
            null
        }
    }

    private enum class BannerState { VALID, MALFORMED, WAITING }

    /**
     * VALID once a complete banner line is present,
     * MALFORMED when the banner line completed but is not
     * SSH-<ver>-<software>[ comments], WAITING while the
     * banner (or pre-banner lines before it) is still
     * arriving split across chunks.
     */
    private fun bannerLineState(data: ByteArray): BannerState {
        val salvaged = salvageBanner(data)
            ?: return BannerState.WAITING
        val newline = salvaged.indexOf('\n'.code.toByte())
        if (newline < 0) {
            // No line end yet. A long unterminated banner
            // is garbage, not a split chunk (RFC 4253 caps
            // the identification string at 255 bytes).
            return if (salvaged.size > 1024) {
                BannerState.MALFORMED
            } else {
                BannerState.WAITING
            }
        }
        val line = String(
            salvaged, 0, newline, Charsets.ISO_8859_1,
        ).trimEnd('\r')
        return if (BANNER_LINE_REGEX.matches(line)) {
            BannerState.VALID
        } else {
            BannerState.MALFORMED
        }
    }

    /** WS Host/SNI fallback host, brackets stripped. */
    private fun wsHost(): String = OpenVpnConfig.bareHost(
        profile.sshWsHost.ifBlank { profile.sshHost },
    )

    /**
     * Raw splice with banner validation: [pending] is the
     * over-read past any proxy/WS headers and is fed to
     * the SSH stream first, never dropped.
     */
    private fun plain(
        socket: Socket,
        pending: ByteArray,
        stage: String,
        ctx: AttemptContext? = null,
    ): Dialed {
        val salvaged = awaitBanner(socket, pending, ctx)
        val input = SequenceInputStream(
            ByteArrayInputStream(salvaged), socket.inputStream,
        )
        return Dialed(socket, input, socket.outputStream, stage)
    }

    private fun proxySocket(
        ctx: AttemptContext? = null,
    ): Socket {
        val host = OpenVpnConfig.bareHost(profile.sshProxyHost)
        val port = profile.sshProxyPort
        if (host.isEmpty() || port !in 1..65535) {
            throw IllegalStateException(
                "Proxy host/port is not set in the profile.",
            )
        }
        return protectedSocket(host, port, ctx)
    }

    private fun protectedSocket(
        host: String,
        port: Int,
        ctx: AttemptContext? = null,
    ): Socket {
        // "[::1]" is authority spelling; dialing needs bare.
        val bare = OpenVpnConfig.bareHost(host)
        val socket = Socket()
        // Registered before connect so a race winner (or
        // the total budget) can cancel a loser mid-connect.
        ctx?.register(socket)
        socket.tcpNoDelay = true
        try {
            socket.receiveBufferSize = 512 * 1024
            socket.sendBufferSize = 512 * 1024
        } catch (_: Exception) {
        }
        // protect() result is logged per attempt: a false
        // here means the socket rides our own TUN and every
        // variant would fail identically.
        ctx?.stats?.protectResult = try {
            protect?.invoke(socket)?.toString() ?: "none"
        } catch (e: Throwable) {
            "err:${e.javaClass.simpleName}"
        }
        val dnsStarted = System.nanoTime()
        val addresses = try {
            resolved[bare] ?: InetAddress.getAllByName(bare)
                .toList().also { resolved[bare] = it }
        } catch (e: Throwable) {
            closeQuietly(socket); throw e
        }
        ctx?.stats?.dnsMs =
            (System.nanoTime() - dnsStarted) / 1_000_000
        ctx?.stats?.dnsAddrs = addresses.size
        // Try every resolved address (a dead first A/AAAA
        // record must not kill every variant identically);
        // evict the cache entry if all fail so the next
        // attempt re-resolves instead of reusing a corpse.
        var lastError: Throwable? = null
        var current = socket
        for ((index, address) in
            addresses.take(4).withIndex()) {
            if (index > 0) {
                current = Socket()
                ctx?.register(current)
                current.tcpNoDelay = true
                try {
                    protect?.invoke(current)
                } catch (_: Throwable) {
                }
            }
            try {
                val tcpStarted = System.nanoTime()
                current.connect(
                    InetSocketAddress(address, port),
                    ctx?.timeoutMs(TCP_TIMEOUT_MS)
                        ?: CONNECT_TIMEOUT_MS,
                )
                ctx?.stats?.tcpMs =
                    (System.nanoTime() - tcpStarted) / 1_000_000
                return current
            } catch (e: Throwable) {
                lastError = e
                closeQuietly(current)
                if (ctx?.cancelled?.get() == true) break
            }
        }
        resolved.remove(bare)
        throw lastError
            ?: IllegalStateException("no address resolved")
    }

    /** Send payload honoring [split]/[delay_split] markers. */
    internal fun sendPayload(out: OutputStream, expanded: String) {
        var rest = expanded
        while (true) {
            val splitAt = rest.indexOf(OpenVpnConfig.SPLIT_MARKER)
            val delayAt =
                rest.indexOf(OpenVpnConfig.DELAY_SPLIT_MARKER)
            val at = when {
                splitAt < 0 -> delayAt
                delayAt < 0 -> splitAt
                else -> minOf(splitAt, delayAt)
            }
            if (at < 0) {
                out.write(rest.toByteArray(Charsets.ISO_8859_1))
                out.flush()
                return
            }
            val delay = at == delayAt && delayAt >= 0 &&
                (splitAt < 0 || delayAt < splitAt)
            out.write(
                rest.substring(0, at).toByteArray(Charsets.ISO_8859_1),
            )
            out.flush()
            Thread.sleep(if (delay) 1_000L else 150L)
            rest = rest.substring(at + 1)
        }
    }

    /**
     * HTTP proxy handshake: CONNECT when payload is empty,
     * else the expanded payload (101 Switching Protocols and
     * 200 both accepted; non-HTTP answers splice as SSH data).
     * Returns bytes read past the proxy response. The payload
     * itself is never logged.
     */
    private fun httpProxyHandshake(
        socket: Socket,
        ctx: AttemptContext? = null,
    ): ByteArray {
        val out = socket.outputStream
        val host = profile.sshHost.trim()
        val port = profile.sshPort
        if (profile.sshPayload.isBlank()) {
            val authority = OpenVpnConfig.hostPort(host, port)
            val auth = proxyAuthHeaderLine()
            val request = "CONNECT $authority HTTP/1.1\r\n" +
                "Host: $authority\r\n" +
                (if (auth.isEmpty()) "" else auth + "\r\n") +
                "Proxy-Connection: Keep-Alive\r\n\r\n"
            out.write(request.toByteArray(Charsets.ISO_8859_1))
            out.flush()
            return readHttpResponse(
                socket, expectHttp = true, ctx = ctx,
            )
        }
        var expanded = SshConfig.expandPayload(profile)
        val looksHttp = SshConfig.payloadLooksHttp(expanded)
        if (looksHttp) {
            // Auto-auth only when the payload does not place
            // it itself ([auth] or a literal header).
            if (profile.sshProxyUsername.isNotEmpty() &&
                !OpenVpnConfig.payloadHasAuthPlaceholder(
                    profile.sshPayload,
                )
            ) {
                expanded = OpenVpnConfig.insertProxyAuth(
                    expanded, proxyAuthHeaderLine(),
                )
            }
            expanded = OpenVpnConfig.ensureHttpTerminated(expanded)
        }
        sendPayload(out, expanded)
        return if (looksHttp) {
            readHttpResponse(
                socket, expectHttp = false, ctx = ctx,
            )
        } else {
            ByteArray(0)
        }
    }

    /** Proxy-Authorization line, no trailing CRLF ("" = none). */
    private fun proxyAuthHeaderLine(): String {
        if (profile.sshProxyUsername.isEmpty()) return ""
        val token = Base64.getEncoder().encodeToString(
            ("${profile.sshProxyUsername}:" +
                profile.sshProxyPassword)
                .toByteArray(Charsets.UTF_8),
        )
        return "Proxy-Authorization: Basic $token"
    }

    /**
     * Read a proxy/front HTTP response (see [HttpSplice]):
     * 200/101 accepted, 100 Continue consumed, 407 reported
     * plainly, LF/mixed headers and a 101 with no blank line
     * before the banner spliced. With [expectHttp] false, a
     * silent or non-HTTP peer splices: its bytes are returned
     * as pending SSH data instead of failing or being eaten.
     */
    internal fun readHttpResponse(
        socket: Socket,
        expectHttp: Boolean,
        waitMs: Int = PAYLOAD_WAIT_MS,
        ctx: AttemptContext? = null,
    ): ByteArray = readHttpResponseFull(
        socket, expectHttp, waitMs, ctx,
    ).pending

    internal fun readHttpResponseFull(
        socket: Socket,
        expectHttp: Boolean,
        waitMs: Int = PAYLOAD_WAIT_MS,
        ctx: AttemptContext? = null,
    ): HttpSplice.Response {
        val capMs = if (expectHttp) CONNECT_TIMEOUT_MS else waitMs
        val response = HttpSplice.read(
            socket,
            expectHttp = expectHttp,
            timeoutMs = ctx?.timeoutMs(capMs) ?: capMs,
            onBytes = { bytes, off, len ->
                ctx?.stats?.noteFirstBytes(bytes, off, len)
            },
            onEof = { ctx?.stats?.noteEof() },
            onTimeout = { ctx?.stats?.noteTimeout() },
        )
        if (response.code > 0 && ctx != null &&
            !ctx.stats.firstClass.contains("banner")
        ) {
            ctx.stats.firstClass = response.code.toString()
        }
        return response
    }

    private fun socks5Handshake(
        socket: Socket,
        host: String,
        port: Int,
    ) {
        socket.soTimeout = CONNECT_TIMEOUT_MS
        val input = socket.inputStream
        val out = socket.outputStream
        val user = profile.sshProxyUsername
        val pass = profile.sshProxyPassword
        if (user.isNotEmpty()) {
            out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
        } else {
            out.write(byteArrayOf(0x05, 0x01, 0x00))
        }
        out.flush()
        val greeting = readExact(input, 2)
        if (greeting[0] != 0x05.toByte()) {
            throw IllegalStateException("SOCKS5 proxy did not answer.")
        }
        when (greeting[1].toInt() and 0xFF) {
            0x00 -> Unit
            0x02 -> {
                val userBytes = user.toByteArray(Charsets.UTF_8)
                val passBytes = pass.toByteArray(Charsets.UTF_8)
                if (userBytes.size > 255 || passBytes.size > 255) {
                    throw IllegalStateException(
                        "SOCKS5 username/password is too long.",
                    )
                }
                out.write(0x01)
                out.write(userBytes.size)
                out.write(userBytes)
                out.write(passBytes.size)
                out.write(passBytes)
                out.flush()
                if (readExact(input, 2)[1] != 0x00.toByte()) {
                    throw IllegalStateException(
                        "SOCKS5 username/password rejected.",
                    )
                }
            }
            else -> throw IllegalStateException(
                "SOCKS5 proxy refused authentication method.",
            )
        }
        val bare = OpenVpnConfig.bareHost(host)
        val ipv4 = OpenVpnConfig.parseIpv4(bare)
        val ipv6 = OpenVpnConfig.parseIpv6(bare)
        when {
            ipv4 != null -> {
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x01))
                out.write(ipv4)
            }
            ipv6 != null -> {
                // ATYP 0x04: a domain-form "::1" is rejected
                // by most proxies, the literal form is not.
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x04))
                out.write(ipv6)
            }
            else -> {
                // Domain form: proxy resolves, no local leak.
                val hostBytes = bare.toByteArray(Charsets.UTF_8)
                if (hostBytes.isEmpty() || hostBytes.size > 255) {
                    throw IllegalStateException(
                        "SSH host name too long.",
                    )
                }
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03))
                out.write(hostBytes.size)
                out.write(hostBytes)
            }
        }
        out.write((port ushr 8) and 0xFF)
        out.write(port and 0xFF)
        out.flush()
        val reply = readExact(input, 4)
        if (reply[0] != 0x05.toByte()) {
            throw IllegalStateException(
                "SOCKS5 proxy did not answer.",
            )
        }
        if (reply[1] != 0x00.toByte()) {
            throw IllegalStateException(
                "SOCKS5 connect failed " +
                    "(code ${reply[1].toInt() and 0xFF}).",
            )
        }
        when (reply[3].toInt() and 0xFF) {
            0x01 -> readExact(input, 4 + 2)
            0x03 -> {
                val len = readExact(input, 1)[0].toInt() and 0xFF
                readExact(input, len + 2)
            }
            0x04 -> readExact(input, 16 + 2)
            else -> throw IllegalStateException(
                "SOCKS5 reply has unknown address type.",
            )
        }
        socket.soTimeout = 0
    }

    private fun socks4Handshake(
        socket: Socket,
        host: String,
        port: Int,
    ) {
        val bare = OpenVpnConfig.bareHost(host)
        if (OpenVpnConfig.parseIpv6(bare) != null) {
            throw IllegalStateException(
                "SOCKS4 cannot reach an IPv6 SSH host; " +
                    "use SOCKS5 or HTTP proxy mode.",
            )
        }
        socket.soTimeout = CONNECT_TIMEOUT_MS
        val out = socket.outputStream
        val input = socket.inputStream
        val ipv4 = OpenVpnConfig.parseIpv4(bare)
        out.write(0x04)
        out.write(0x01) // CONNECT
        out.write((port ushr 8) and 0xFF)
        out.write(port and 0xFF)
        if (ipv4 != null) {
            out.write(ipv4)
        } else {
            // SOCKS4a: 0.0.0.x + domain after the userid.
            out.write(byteArrayOf(0, 0, 0, 1))
        }
        val userid = profile.sshSocks4UserId
            .ifEmpty { profile.sshProxyUsername }
        if (userid.contains('\u0000') || bare.contains('\u0000')) {
            throw IllegalStateException(
                "SOCKS4 userid/host must not contain NUL.",
            )
        }
        out.write(userid.toByteArray(Charsets.UTF_8))
        out.write(0)
        if (ipv4 == null) {
            out.write(bare.toByteArray(Charsets.UTF_8))
            out.write(0)
        }
        out.flush()
        val reply = readExact(input, 8)
        if ((reply[1].toInt() and 0xFF) != 0x5A) {
            throw IllegalStateException(
                "SOCKS4 connect failed " +
                    "(code ${reply[1].toInt() and 0xFF}).",
            )
        }
        socket.soTimeout = 0
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read < 0) {
                throw IllegalStateException(
                    "Proxy closed the connection during handshake.",
                )
            }
            offset += read
        }
        return buffer
    }

    /**
     * First flight is single-thread immediate write after
     * the handshake (prebuilt bytes, tcpNoDelay re-asserted
     * above). SSLEngine manual wrap (Finished+payload in
     * one TCP write) is deferred: hand-rolled record loop
     * + Socket facade for JSch is a large crash surface
     * after v0.8.64, and ALPN/False Start is the lever
     * that removes the carrier-RTT gap. writeGap in the
     * attempt log measures what remains.
     */
    private fun wrapTls(
        plain: Socket,
        host: String,
        sni: String,
        firstWrite: ByteArray? = null,
        options: TlsOptions = TlsOptions(),
        ctx: AttemptContext? = null,
    ): SSLSocket {
        // Injector-style SSL fronts present arbitrary certs;
        // the SSH host key inside still authenticates the
        // server (pinned fingerprint), same as OpenVPN relay.
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
            ) = Unit

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
            ) = Unit

            override fun getAcceptedIssuers():
                Array<X509Certificate> = emptyArray()
        }
        // Fresh context per attempt: v0.8.64 shared one
        // context/session cache across 4 concurrent race
        // handshakes — concurrent session-ticket/PSK state
        // in Conscrypt/BoringSSL is a native-crash class,
        // and Md's process died with zero log lines.
        val context = SSLContext.getInstance("TLS")
        context.init(
            null, arrayOf<TrustManager>(trustAll), SecureRandom(),
        )
        // Validate before any handshake byte: invalid SNI,
        // or empty SNI with only an IP to fall back to,
        // fails plainly instead of as a TLS alert / silent
        // no-SNI ClientHello the front then drops.
        val effectiveSni = OpenVpnConfig.requireSni(sni, host)
        val tls = context.socketFactory.createSocket(
            plain, OpenVpnConfig.bareHost(host), plain.port, true,
        ) as SSLSocket
        ctx?.register(tls)
        try {
            tls.tcpNoDelay = true
        } catch (_: Throwable) {
        }
        try {
            tls.enabledProtocols = tls.supportedProtocols
                .filter {
                    if (options.tls12Only) {
                        it == "TLSv1.2"
                    } else {
                        it == "TLSv1.3" || it == "TLSv1.2"
                    }
                }
                .toTypedArray()
                .ifEmpty { tls.enabledProtocols }
        } catch (_: Throwable) {
        }
        if (options.ecdheAeadOnly) {
            // ECDHE+AEAD only (TLS 1.3 suites kept):
            // False Start eligible, smaller ClientHello.
            // Falls back to defaults if nothing matches,
            // so an odd provider cannot break the dial.
            try {
                val suites = tls.supportedCipherSuites
                    .filter { suite ->
                        suite.startsWith("TLS_AES_") ||
                            suite.startsWith("TLS_CHACHA20_") ||
                            (suite.contains("ECDHE") &&
                                (suite.contains("AES_128_GCM") ||
                                    suite.contains(
                                        "AES_256_GCM",
                                    ) ||
                                    suite.contains(
                                        "CHACHA20_POLY1305",
                                    )))
                    }
                    .toTypedArray()
                if (suites.isNotEmpty()) {
                    tls.enabledCipherSuites = suites
                }
            } catch (_: Throwable) {
            }
        }
        val params = tls.sslParameters
        params.serverNames = listOf(SNIHostName(effectiveSni))
        // Never offer h2: an h2-negotiated front answers
        // HTTP/2 SETTINGS frames and SSH bytes die there
        // (probed 2026-12-31). Offer http/1.1 only.
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            params.applicationProtocols = arrayOf("http/1.1")
        }
        tls.sslParameters = params
        var alpnSet = android.os.Build.VERSION.SDK_INT >= 29
        if (android.os.Build.VERSION.SDK_INT < 29) {
            // SSLParameters.applicationProtocols is API 29+.
            // Conscrypt's socket method is
            // setAlpnProtocols(byte[]) taking the ALPN wire
            // format: length-prefixed protocol names
            // (8 + "http/1.1"). v0.8.65 reflected for
            // byte[][] instead, which does not exist, so
            // on Md's API 27 phone reflection silently
            // failed, no ALPN was offered, TLS False Start
            // never engaged, and the 101 payload reached
            // the ssh-ws front about a carrier RTT after
            // the handshake — past its ~100ms deadline,
            // so every SSL/SNI variant closed. Newer
            // Conscrypt also has a String[] overload; try
            // wire format first, then String[].
            val wire = byteArrayOf(8) +
                "http/1.1".toByteArray(Charsets.UTF_8)
            alpnSet = try {
                tls.javaClass
                    .getMethod(
                        "setAlpnProtocols",
                        ByteArray::class.java,
                    )
                    .invoke(tls, wire)
                true
            } catch (_: Throwable) {
                try {
                    tls.javaClass
                        .getMethod(
                            "setAlpnProtocols",
                            Array<String>::class.java,
                        )
                        .invoke(tls, *arrayOf<Any>(arrayOf("http/1.1")))
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        }
        tls.soTimeout =
            ctx?.timeoutMs(CONNECT_TIMEOUT_MS)
                ?: CONNECT_TIMEOUT_MS
        val handshakeStart = System.nanoTime()
        tls.startHandshake()
        val handshakeMs =
            (System.nanoTime() - handshakeStart) / 1_000_000
        ctx?.stats?.tlsMs = handshakeMs
        // Stage log for the next device verdict: no host,
        // SNI, payload or credential — timings and the
        // negotiated TLS parameters only.
        val session = tls.session
        val negotiatedAlpn = try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                tls.applicationProtocol
            } else {
                val raw = tls.javaClass
                    .getMethod("getAlpnSelectedProtocol")
                    .invoke(tls) as? ByteArray
                raw?.let { String(it, Charsets.UTF_8) }
            }
        } catch (_: Throwable) {
            null
        }
        AppLog.add(
            "ssh",
            "TLS ${session.protocol} ${session.cipherSuite} " +
                "alpn=${negotiatedAlpn ?: "none"} " +
                "alpnSet=$alpnSet handshake=${handshakeMs}ms",
        )
        if (firstWrite != null) {
            // Same thread, immediately after the handshake,
            // one prebuilt write. v0.8.64's writer thread
            // could not actually send during the handshake
            // (Conscrypt write() serializes on the handshake
            // lock) — it only added a concurrent-write /
            // close-race native-crash surface.
            val writeStart = System.nanoTime()
            tls.outputStream.write(firstWrite)
            tls.outputStream.flush()
            ctx?.stats?.writeGapMs =
                (System.nanoTime() - writeStart) / 1_000_000
        }
        tls.soTimeout = 0
        return tls
    }

    // ---- WebSocket ---------------------------------------------------
    /**
     * HTTP Upgrade handshake, then SSH over masked binary
     * frames. A correct Sec-WebSocket-Accept (on 101 or
     * 200) means framed WS; a wrong accept is rejected
     * outright. Many ssh-ws fronts answer 101/200 with no
     * accept and then splice RAW SSH — those splice plain.
     * Every path ends with banner validation.
     */
    private fun wsRequest(
        hostOverride: String? = null,
        includeExtra: Boolean = true,
    ): Pair<String, String> {
        val path = profile.sshWsPath.trim()
            .filter { it != '\r' && it != '\n' }
            .replace(" ", "%20")
            .ifEmpty { "/" }
            .let { if (it.startsWith("/")) it else "/$it" }
        val keyBytes = ByteArray(16).also {
            SecureRandom().nextBytes(it)
        }
        val key = Base64.getEncoder().encodeToString(keyBytes)
        val hostHeader = OpenVpnConfig.authorityHost(
            hostOverride ?: wsHost(),
        ).filter { it != '\r' && it != '\n' && it != ' ' }
        val request = buildString {
            append("GET $path HTTP/1.1\r\n")
            append("Host: $hostHeader\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: $key\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            if (includeExtra &&
                profile.sshPayload.isNotBlank() &&
                profile.sshMode != SshMode.WS_PROXY
            ) {
                // Extra user headers ride in the payload field,
                // one "Name: value" per [crlf]/line. Reserved
                // handshake headers are not duplicated: a
                // second Host/Upgrade/Key breaks strict fronts.
                val reserved = setOf(
                    "host", "upgrade", "connection",
                    "sec-websocket-key", "sec-websocket-version",
                    "sec-websocket-accept",
                )
                val extra = SshConfig.expandPayload(profile)
                    .replace("\r\n", "\n")
                for (line in extra.split("\n")) {
                    val trimmed = line.trim()
                    val name = trimmed.substringBefore(':')
                        .trim().lowercase()
                    if (trimmed.contains(":") &&
                        name !in reserved &&
                        !trimmed.startsWith("GET ", true) &&
                        !trimmed.startsWith("CONNECT ", true)
                    ) {
                        append(trimmed).append("\r\n")
                    }
                }
            }
            append("\r\n")
        }
        return request to key
    }

    private enum class WsKind { RAW, FRAMED, UNDECIDED }

    /**
     * Classify bytes after a 101: SSH banner / pre-banner
     * text is raw splice, a valid frame header is framed
     * WS, a split banner prefix or partial pre-banner line
     * needs one more peek. A frame whose payload is the
     * banner must not be mistaken for raw just because the
     * length byte happens to be '\n'.
     */
    private fun classifyWsPending(pending: ByteArray): WsKind {
        if (pending.isEmpty()) return WsKind.UNDECIDED
        val text = String(pending, Charsets.ISO_8859_1)
        if (text.startsWith("SSH-")) return WsKind.RAW
        val first = pending[0].toInt() and 0xFF
        val rsv = first and 0x70
        val opcode = first and 0x0F
        val frameLike = rsv == 0 &&
            opcode in intArrayOf(0x0, 0x1, 0x2, 0x8, 0x9, 0xA)
        if (frameLike && pending.size >= 2) return WsKind.FRAMED
        if (text.length < 4 && "SSH-".startsWith(text)) {
            return WsKind.UNDECIDED
        }
        if (BANNER_REGEX.containsMatchIn(text) &&
            (text.contains("\nSSH-") || text.contains("\rSSH-"))
        ) {
            return WsKind.RAW
        }
        // Printable partial line: pre-banner still arriving.
        if (!text.contains('\n') &&
            pending.all {
                val b = it.toInt() and 0xFF
                b in 0x20..0x7E || b == 0x09
            }
        ) {
            return WsKind.UNDECIDED
        }
        if (frameLike) return WsKind.UNDECIDED
        return WsKind.RAW
    }

    private fun wsUpgrade(
        socket: Socket,
        stage: String,
        alreadySent: Boolean = false,
        ctx: AttemptContext? = null,
        requestKey: String? = null,
    ): Dialed {
        var key = requestKey
        if (!alreadySent) {
            val (request, generated) = wsRequest()
            key = generated
            socket.outputStream.write(
                request.toByteArray(Charsets.ISO_8859_1),
            )
            socket.outputStream.flush()
        }
        val response = readHttpResponseFull(
            socket, expectHttp = true, ctx = ctx,
        )
        var pending = response.pending
        // Framed-vs-raw is decided by a valid
        // Sec-WebSocket-Accept, not by 101-vs-200: some
        // fronts answer 200 + valid Accept + framed SSH
        // (treating that as raw fed frame bytes to JSch,
        // which NPE'd), others answer 200/101 with no
        // Accept and splice raw SSH. HttpSplice has
        // already rejected every code except 200/101.
        val accept = response.header("sec-websocket-accept")
            ?.trim()
        val framedExpected = when {
            accept == null -> false
            key != null && accept == wsAccept(key) -> true
            else -> throw IllegalStateException(
                "WebSocket front sent an invalid " +
                    "Sec-WebSocket-Accept; check WS host, " +
                    "path and mode.",
            )
        }
        if (response.code == 200 && !framedExpected) {
            // No valid Accept on a 200: raw splice, with
            // banner validation in plain().
            return plain(socket, pending, "$stage (200 raw)", ctx)
        }
        // Peek until raw-vs-framed is decidable: banner may
        // be split ("SS" + "H-2.0-..."), pre-banner lines
        // may precede it, frames may lag the 101 headers.
        var kind = classifyWsPending(pending)
        val peekDeadline = System.currentTimeMillis() +
            (ctx?.timeoutMs(BANNER_PEEK_MS) ?: BANNER_PEEK_MS)
        while (kind == WsKind.UNDECIDED &&
            pending.size < MAX_PRE_BANNER_BYTES
        ) {
            val remaining =
                peekDeadline - System.currentTimeMillis()
            if (remaining <= 0) break
            socket.soTimeout = remaining.toInt()
            val buffer = ByteArray(8192)
            val read = try {
                socket.inputStream.read(buffer)
            } catch (_: SocketTimeoutException) {
                ctx?.stats?.noteTimeout(); 0
            } finally {
                try {
                    socket.soTimeout = 0
                } catch (_: Throwable) {
                }
            }
            if (read < 0) {
                ctx?.stats?.noteEof()
                if (pending.isEmpty()) {
                    throw IllegalStateException(
                        "WebSocket front closed after the " +
                            "${response.code} answer without " +
                            "an SSH banner.",
                    )
                }
                break
            }
            if (read == 0) break
            ctx?.stats?.noteFirstBytes(buffer, 0, read)
            pending += buffer.copyOfRange(0, read)
            kind = classifyWsPending(pending)
        }
        return when {
            kind == WsKind.FRAMED ||
                (kind == WsKind.UNDECIDED && framedExpected) ->
                validateBannerDialed(
                    Dialed(
                        socket,
                        WsInputStream(socket, pending),
                        WsOutputStream(socket.outputStream),
                        stage,
                    ),
                    ctx,
                )
            else -> plain(
                socket, pending,
                "$stage (${response.code} raw)", ctx,
            )
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 20_000
        const val PAYLOAD_WAIT_MS = 8_000
        const val BANNER_PEEK_MS = 2_000
        const val ATTEMPT_WAIT_MS = 3_000
        const val BANNER_WAIT_MS = 10_000
        const val MAX_PRE_BANNER_BYTES = 16_384

        // SSL/SNI ladder budgets: ~7 s per variant,
        // ~30 s worst case for the whole ladder (the old
        // sequential fallbacks could burn 20 s of TCP +
        // 20 s of TLS per variant).
        const val ATTEMPT_BUDGET_MS = 7_000
        const val TOTAL_BUDGET_MS = 30_000
        const val TCP_TIMEOUT_MS = 4_000
        const val MAX_CONCURRENT = 3
        const val STAGGER_MS = 150L

        /** Real SSH banner, RFC 4253 pre-banner allowed.
         *  Trailing dash is usual; a bare "SSH-2.0" line is
         *  accepted too (rest of the line may still be in
         *  flight and simply stays in the stream). */
        val BANNER_REGEX =
            Regex("SSH-[0-9]+\\.[0-9]+(?:-|\\r|\\n| )")

        /** Complete identification line, RFC 4253 §4.2:
         *  SSH-protoversion-softwareversion[ comments]. */
        val BANNER_LINE_REGEX = Regex(
            "SSH-[0-9]+\\.[0-9]+-[!-~]+( [ -~]*)?",
        )

        internal fun closeQuietly(socket: Socket) {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }

        /** CONNECT request sent inside TLS (variant d). */
        internal fun connectPayload(
            host: String,
            port: Int,
        ): String {
            val authority = OpenVpnConfig.hostPort(host, port)
            return "CONNECT $authority HTTP/1.1\r\n" +
                "Host: $authority\r\n" +
                "Proxy-Connection: Keep-Alive\r\n\r\n"
        }

        /** Immediate 101 payload for ssh-ws TLS fronts. */
        fun auto101Payload(hostHeader: String): String =
            "GET / HTTP/1.1\r\n" +
                "Host: ${OpenVpnConfig.authorityHost(hostHeader)}\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n\r\n"

        /** Sec-WebSocket-Accept value for [key] (RFC 6455). */
        fun wsAccept(key: String): String {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest(
                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
                        .toByteArray(Charsets.ISO_8859_1),
                )
            return Base64.getEncoder().encodeToString(digest)
        }
    }
}

/**
 * Shared HTTP-response splice for SSH dialer + OpenVPN
 * relay. One parser, so both get: CRLF, LF-only and mixed
 * header endings; 100 Continue (and other 1xx) consumed
 * before the final answer; 407/401 reported plainly with
 * no status-line echo (it can carry a locked host); a
 * 101/200 whose blank line never comes spliced at the
 * first non-header line (SSH banner / WS frame / OpenVPN
 * bytes) instead of hanging; over-read past the headers
 * returned as pending, never swallowed; one overall
 * deadline so a header drip cannot hang the dial.
 * Non-HTTP answers splice when [expectHttp] is false.
 */
internal object HttpSplice {
    class Response(
        /** Final HTTP code, or -1 for a non-HTTP splice. */
        val code: Int,
        val headers: List<Pair<String, String>>,
        /** Bytes read past the headers (tunnel data). */
        val pending: ByteArray,
    ) {
        fun header(name: String): String? = headers
            .firstOrNull { it.first.equals(name, true) }?.second
    }

    private const val MAX_HEADER_BYTES = 65_536

    private class Parsed(
        val code: Int,
        val headers: List<Pair<String, String>>,
        val bodyStart: Int,
    )

    fun read(
        socket: Socket,
        expectHttp: Boolean,
        timeoutMs: Int,
        onBytes: ((ByteArray, Int, Int) -> Unit)? = null,
        onEof: (() -> Unit)? = null,
        onTimeout: (() -> Unit)? = null,
    ): Response {
        var buffer = ByteArray(8192)
        var total = 0
        var deadline = System.currentTimeMillis() + timeoutMs
        try {
            while (true) {
                when (val parsed = tryParse(buffer, total, false)) {
                    is ParseResult.Final -> {
                        return finish(parsed.parsed, buffer, total)
                    }
                    is ParseResult.Interim -> {
                        // 100 Continue etc: drop its headers,
                        // keep over-read as the next response,
                        // fresh deadline for the final answer.
                        val rest = total - parsed.bodyStart
                        System.arraycopy(
                            buffer, parsed.bodyStart, buffer, 0, rest,
                        )
                        total = rest
                        deadline =
                            System.currentTimeMillis() + timeoutMs
                        continue
                    }
                    ParseResult.NonHttp -> {
                        if (!expectHttp) {
                            return Response(
                                -1, emptyList(),
                                buffer.copyOfRange(0, total),
                            )
                        }
                        throw IllegalStateException(
                            "Proxy/front answered with non-HTTP " +
                                "data; check proxy host, port " +
                                "and mode.",
                        )
                    }
                    ParseResult.NeedMore -> Unit
                }
                if (total >= MAX_HEADER_BYTES) {
                    throw IllegalStateException(
                        "Proxy response headers too large.",
                    )
                }
                if (total == buffer.size) {
                    buffer = buffer.copyOf(
                        minOf(buffer.size * 2, MAX_HEADER_BYTES),
                    )
                }
                val remaining =
                    deadline - System.currentTimeMillis()
                if (remaining <= 0) {
                    onTimeout?.invoke()
                    return timeoutResult(
                        buffer, total, expectHttp,
                    )
                }
                socket.soTimeout =
                    remaining.coerceAtMost(
                        Int.MAX_VALUE.toLong(),
                    ).toInt()
                val read = try {
                    socket.inputStream.read(
                        buffer, total, buffer.size - total,
                    )
                } catch (_: SocketTimeoutException) {
                    onTimeout?.invoke()
                    return timeoutResult(
                        buffer, total, expectHttp,
                    )
                }
                if (read < 0) {
                    onEof?.invoke()
                    return eofResult(buffer, total, expectHttp)
                }
                onBytes?.invoke(buffer, total, read)
                total += read
            }
        } finally {
            try {
                socket.soTimeout = 0
            } catch (_: Throwable) {
            }
        }
    }

    private fun timeoutResult(
        buffer: ByteArray,
        total: Int,
        expectHttp: Boolean,
    ): Response {
        if (!expectHttp) {
            // Silent payload server, or partial non-HTTP
            // bytes (split banner): splice what we have —
            // banner validation / the tunnel core decides.
            // Partial HTTP headers are not tunnel data.
            val parsed = tryParse(buffer, total, true)
            if (total == 0 || parsed is ParseResult.NonHttp) {
                return Response(
                    -1, emptyList(),
                    buffer.copyOfRange(0, total),
                )
            }
            if (parsed is ParseResult.Final) {
                return finish(parsed.parsed, buffer, total)
            }
        }
        throw IllegalStateException(
            "Proxy/front did not answer in time; check " +
                "proxy host, port and mode.",
        )
    }

    private fun eofResult(
        buffer: ByteArray,
        total: Int,
        expectHttp: Boolean,
    ): Response {
        when (val parsed = tryParse(buffer, total, true)) {
            is ParseResult.Final ->
                return finish(parsed.parsed, buffer, total)
            ParseResult.NonHttp -> {
                if (!expectHttp && total > 0) {
                    return Response(
                        -1, emptyList(),
                        buffer.copyOfRange(0, total),
                    )
                }
            }
            else -> Unit
        }
        val code = statusCode(buffer, total)
        throw IllegalStateException(
            if (code == 101 || code == 200) {
                "Proxy/front closed after HTTP $code " +
                    "without completing the splice; check " +
                    "host, port and mode."
            } else {
                "Proxy/front closed the connection without " +
                    "answering; check proxy host, port " +
                    "and mode."
            },
        )
    }

    /** Map a parsed final response to splice or plain error. */
    private fun finish(
        parsed: Parsed,
        buffer: ByteArray,
        total: Int,
    ): Response {
        when (parsed.code) {
            200, 101 -> return Response(
                parsed.code, parsed.headers,
                buffer.copyOfRange(parsed.bodyStart, total),
            )
            407 -> {
                val scheme = parsed.headers.firstOrNull {
                    it.first.equals("proxy-authenticate", true)
                }?.second?.trim()?.substringBefore(' ')
                    ?.lowercase()
                throw IllegalStateException(
                    if (scheme != null && scheme != "basic") {
                        "Proxy requires $scheme proxy " +
                            "authentication, which is not " +
                            "supported; use Basic proxy " +
                            "credentials or another proxy."
                    } else {
                        "Proxy authentication required or " +
                            "rejected (407): check the proxy " +
                            "username and password."
                    },
                )
            }
            401 -> throw IllegalStateException(
                "Front requires authentication (401): check " +
                    "the profile credentials and mode.",
            )
            else -> throw IllegalStateException(
                "Proxy/front refused the connection " +
                    "(HTTP ${parsed.code}); check host, " +
                    "port, payload and mode.",
            )
        }
    }

    private sealed class ParseResult {
        class Final(val parsed: Parsed) : ParseResult()
        class Interim(val bodyStart: Int) : ParseResult()
        object NonHttp : ParseResult()
        object NeedMore : ParseResult()
    }

    private fun statusCode(buffer: ByteArray, total: Int): Int? {
        val text = String(buffer, 0, total, Charsets.ISO_8859_1)
            .trimStart('\r', '\n')
        return Regex("^HTTP/[0-9]+\\.[0-9]+[ \\t]+([0-9]{3})\\b")
            .find(text)?.groupValues?.get(1)?.toIntOrNull()
    }

    /**
     * Parse what has arrived. [eof] treats a trailing
     * partial line as complete for body detection.
     */
    private fun tryParse(
        buffer: ByteArray,
        total: Int,
        eof: Boolean,
    ): ParseResult {
        if (total == 0) return ParseResult.NeedMore
        var start = 0
        while (start < total &&
            (buffer[start] == '\r'.code.toByte() ||
                buffer[start] == '\n'.code.toByte())
        ) {
            start++
        }
        if (start == total) {
            // Only blank lines so far: could still precede
            // a status line, or be raw splice padding.
            return if (eof) {
                ParseResult.NonHttp
            } else {
                ParseResult.NeedMore
            }
        }
        val head = String(
            buffer, start, minOf(total - start, 5),
            Charsets.ISO_8859_1,
        )
        if (!"HTTP/".startsWith(head) &&
            !head.startsWith("HTTP/")
        ) {
            return ParseResult.NonHttp
        }
        if (total - start < 5) return ParseResult.NeedMore
        // First line must complete before judging it, unless
        // EOF (then a partial status line is just closed).
        val (firstEnd, afterFirst) =
            lineEnd(buffer, start, total)
        if (firstEnd < 0) return ParseResult.NeedMore
        val statusLine = String(
            buffer, start, firstEnd - start, Charsets.ISO_8859_1,
        )
        val code = Regex(
            "^HTTP/[0-9]+\\.[0-9]+[ \\t]+([0-9]{3})\\b",
        ).find(statusLine)?.groupValues?.get(1)?.toIntOrNull()
            ?: return ParseResult.NonHttp
        val headers = mutableListOf<Pair<String, String>>()
        var lineStart = afterFirst
        while (true) {
            if (lineStart >= total) {
                // Headers may still be arriving; at EOF a
                // 101/200 with no body is a closed splice,
                // decided by the caller via NeedMore.
                return ParseResult.NeedMore
            }
            val (lineEnd, afterLine) =
                lineEnd(buffer, lineStart, total)
            if (lineEnd < 0) {
                // Partial last line: tunnel data glued after
                // headers with no blank line (banner, frame,
                // OpenVPN bytes) starts here; a partial
                // header line keeps waiting.
                return if (eof || isBodyStart(
                        buffer, lineStart, total,
                    )
                ) {
                    finalOrInterim(code, headers, lineStart, eof, buffer, total)
                } else {
                    ParseResult.NeedMore
                }
            }
            val line = String(
                buffer, lineStart, lineEnd - lineStart,
                Charsets.ISO_8859_1,
            )
            if (line.isEmpty()) {
                return finalOrInterim(
                    code, headers, afterLine, eof, buffer, total,
                )
            }
            val colon = line.indexOf(':')
            val name = if (colon > 0) {
                line.substring(0, colon).trim()
            } else {
                ""
            }
            val headerLike = colon > 0 &&
                name.isNotEmpty() &&
                name.all {
                    it.isLetterOrDigit() || it in "!#$%&'*+-.^_`|~"
                }
            when {
                headerLike -> headers +=
                    name to line.substring(colon + 1).trim()
                (line[0] == ' ' || line[0] == '\t') &&
                    headers.isNotEmpty() -> {
                    val last = headers.removeAt(headers.lastIndex)
                    headers += last.first to
                        (last.second + " " + line.trim())
                }
                else -> return finalOrInterim(
                    code, headers, lineStart, eof, buffer, total,
                )
            }
            lineStart = afterLine
        }
    }

    private fun finalOrInterim(
        code: Int,
        headers: List<Pair<String, String>>,
        bodyStart: Int,
        eof: Boolean,
        buffer: ByteArray,
        total: Int,
    ): ParseResult {
        // A partial line at EOF that is still a plausible
        // header must not be spliced as tunnel data.
        if (eof && bodyStart < total &&
            !isBodyStart(buffer, bodyStart, total) &&
            lineEnd(buffer, bodyStart, total).first < 0 &&
            (code == 200 || code == 101)
        ) {
            val line = String(
                buffer, bodyStart, total - bodyStart,
                Charsets.ISO_8859_1,
            )
            if (line.contains(':') &&
                line.all { it.code in 0x20..0x7E || it == '\t' }
            ) {
                return ParseResult.NeedMore
            }
        }
        return if (code in 100..199 && code != 101) {
            ParseResult.Interim(bodyStart)
        } else {
            ParseResult.Final(Parsed(code, headers, bodyStart))
        }
    }

    /** Partial line that cannot become a header: banner,
     *  binary frame/OpenVPN bytes, or printable text with
     *  no colon once it is clearly not a header name. */
    private fun isBodyStart(
        buffer: ByteArray,
        from: Int,
        total: Int,
    ): Boolean {
        if (from >= total) return false
        val text = String(
            buffer, from, total - from, Charsets.ISO_8859_1,
        )
        if (text.startsWith("SSH-")) return true
        for (i in from until total) {
            val b = buffer[i].toInt() and 0xFF
            if (b < 0x09 || b in 0x0B..0x1F || b >= 0x7F) {
                return true
            }
        }
        // "SSH" split across chunks after headers.
        if ("SSH-".startsWith(text)) return true
        val colon = text.indexOf(':')
        if (colon < 0 && text.contains(' ')) {
            // Header names carry no space; "SSH-2.0-x y" and
            // prose lines are body, "Sec-WebSocket-Acc" is not.
            return true
        }
        return false
    }

    /** (line end, next line start) for CRLF, LF or CR
     *  endings; (-1, -1) when the line is still arriving.
     *  A trailing CR waits: it may be half of a CRLF. */
    private fun lineEnd(
        buffer: ByteArray,
        from: Int,
        total: Int,
    ): Pair<Int, Int> {
        for (i in from until total) {
            when (buffer[i]) {
                '\n'.code.toByte() -> return i to i + 1
                '\r'.code.toByte() -> {
                    if (i + 1 >= total) return -1 to -1
                    return if (
                        buffer[i + 1] == '\n'.code.toByte()
                    ) {
                        i to i + 2
                    } else {
                        i to i + 1
                    }
                }
            }
        }
        return -1 to -1
    }
}

/**
 * Socket wrapper whose input starts with already-read bytes
 * (proxy over-read) — bytes past the proxy headers feed the
 * TLS handshake / SSH stream first, never dropped. Every
 * state query delegates: a bare Socket() reports
 * unconnected, and SSLSocketFactory layering over it can
 * then try to connect again or fail the handshake.
 */
internal class PendingSocket(
    private val delegate: Socket,
    private val pending: ByteArray,
) : Socket() {
    private var pendingStream: InputStream? = null

    override fun getInputStream(): InputStream {
        if (pendingStream == null) {
            pendingStream = SequenceInputStream(
                ByteArrayInputStream(pending),
                delegate.inputStream,
            )
        }
        return pendingStream!!
    }

    override fun getOutputStream(): OutputStream =
        delegate.outputStream

    override fun close() = delegate.close()
    override fun bind(bindpoint: java.net.SocketAddress?) =
        delegate.bind(bindpoint)

    override fun connect(
        endpoint: java.net.SocketAddress?,
        timeout: Int,
    ) = delegate.connect(endpoint, timeout)

    override fun getInetAddress(): InetAddress? =
        delegate.inetAddress

    override fun getLocalAddress(): InetAddress? =
        delegate.localAddress

    override fun getPort(): Int = delegate.port
    override fun getLocalPort(): Int = delegate.localPort
    override fun getRemoteSocketAddress():
        java.net.SocketAddress? = delegate.remoteSocketAddress

    override fun getLocalSocketAddress():
        java.net.SocketAddress? = delegate.localSocketAddress

    override fun getChannel():
        java.nio.channels.SocketChannel? = delegate.channel

    override fun setSoTimeout(timeout: Int) {
        delegate.soTimeout = timeout
    }

    override fun getSoTimeout(): Int = delegate.soTimeout
    override fun setTcpNoDelay(on: Boolean) {
        delegate.tcpNoDelay = on
    }

    override fun getTcpNoDelay(): Boolean = delegate.tcpNoDelay
    override fun setSoLinger(on: Boolean, linger: Int) {
        delegate.setSoLinger(on, linger)
    }

    override fun getSoLinger(): Int = delegate.soLinger
    override fun sendUrgentData(data: Int) =
        delegate.sendUrgentData(data)

    override fun setOOBInline(on: Boolean) {
        delegate.oobInline = on
    }

    override fun getOOBInline(): Boolean = delegate.oobInline
    override fun setSendBufferSize(size: Int) {
        delegate.sendBufferSize = size
    }

    override fun getSendBufferSize(): Int =
        delegate.sendBufferSize

    override fun setReceiveBufferSize(size: Int) {
        delegate.receiveBufferSize = size
    }

    override fun getReceiveBufferSize(): Int =
        delegate.receiveBufferSize

    override fun setKeepAlive(on: Boolean) {
        delegate.keepAlive = on
    }

    override fun getKeepAlive(): Boolean = delegate.keepAlive
    override fun setTrafficClass(tc: Int) {
        delegate.trafficClass = tc
    }

    override fun getTrafficClass(): Int = delegate.trafficClass
    override fun setReuseAddress(on: Boolean) {
        delegate.reuseAddress = on
    }

    override fun getReuseAddress(): Boolean =
        delegate.reuseAddress

    override fun shutdownInput() = delegate.shutdownInput()
    override fun shutdownOutput() = delegate.shutdownOutput()
    override fun isConnected(): Boolean = delegate.isConnected
    override fun isBound(): Boolean = delegate.isBound
    override fun isClosed(): Boolean = delegate.isClosed
    override fun isInputShutdown(): Boolean =
        delegate.isInputShutdown

    override fun isOutputShutdown(): Boolean =
        delegate.isOutputShutdown

    override fun setPerformancePreferences(
        connectionTime: Int,
        latency: Int,
        bandwidth: Int,
    ) = delegate.setPerformancePreferences(
        connectionTime, latency, bandwidth,
    )

    override fun toString(): String = delegate.toString()
}

/**
 * WebSocket frame reader as a byte stream: binary/text/
 * continuation payloads concatenate, ping answers pong,
 * close is EOF. Server frames are unmasked per RFC 6455;
 * masked ones are unmasked anyway (some fronts mask).
 */
class WsInputStream(
    private val socket: Socket,
    initial: ByteArray,
) : InputStream() {
    // Lazy: handshake over-read bytes are consumed before
    // the socket stream is touched.
    private var initialBytes: ByteArray? =
        initial.takeIf { it.isNotEmpty() }
    private var initialPos = 0
    private var socketInput: InputStream? = null
    private var buffer = ByteArray(0)
    private var pos = 0
    private var eof = false

    @Synchronized
    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n < 0) -1 else one[0].toInt() and 0xFF
    }

    @Synchronized
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (pos >= buffer.size) {
            if (eof) return -1
            if (!nextFrame()) {
                eof = true
                return -1
            }
        }
        val n = minOf(len, buffer.size - pos)
        System.arraycopy(buffer, pos, b, off, n)
        pos += n
        return n
    }

    override fun available(): Int = buffer.size - pos

    /** Load the next data frame; false on close/EOF at a
     *  frame boundary. Invalid frames and EOF mid-frame
     *  throw instead of silently desyncing the SSH stream. */
    private fun nextFrame(): Boolean {
        while (true) {
            val header = readRaw(2, eofAtStartOk = true)
                ?: return false
            val fin = header[0].toInt() and 0x80 != 0
            val rsv = header[0].toInt() and 0x70
            val opcode = header[0].toInt() and 0x0F
            if (rsv != 0 ||
                opcode !in intArrayOf(0x0, 0x1, 0x2, 0x8, 0x9, 0xA)
            ) {
                throw IOException(
                    "WebSocket front sent an invalid frame",
                )
            }
            val masked = header[1].toInt() and 0x80 != 0
            var length = (header[1].toInt() and 0x7F).toLong()
            when (length) {
                126L -> {
                    val ext = readRaw(2)!!
                    length = ((ext[0].toInt() and 0xFF) shl 8 or
                        (ext[1].toInt() and 0xFF)).toLong()
                }
                127L -> {
                    val ext = readRaw(8)!!
                    if (ext[0].toInt() and 0x80 != 0) {
                        throw IOException(
                            "WebSocket frame too large",
                        )
                    }
                    length = 0
                    for (byte in ext) {
                        length = (length shl 8) or
                            (byte.toInt() and 0xFF).toLong()
                    }
                }
            }
            if (length < 0 || length > MAX_FRAME_BYTES) {
                throw IOException("WebSocket frame too large")
            }
            if (opcode >= 0x8 && (!fin || length > 125)) {
                throw IOException(
                    "WebSocket front sent an invalid " +
                        "control frame",
                )
            }
            val mask = if (masked) readRaw(4)!! else null
            val payload = readRaw(length.toInt())!!
            if (mask != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor
                        mask[i % 4].toInt()).toByte()
                }
            }
            when (opcode) {
                0x0, 0x1, 0x2 -> { // continuation / text / binary
                    if (payload.isEmpty()) continue
                    buffer = payload
                    pos = 0
                    return true
                }
                0x8 -> return false // close
                0x9 -> { // ping -> pong
                    try {
                        WsOutputStream.writeFrame(
                            socket.outputStream, 0xA, payload,
                        )
                    } catch (_: Exception) {
                    }
                }
                else -> Unit // pong: ignore
            }
        }
    }

    /**
     * Exact read over initial over-read bytes then the
     * socket. Null only for clean EOF before the first
     * byte when [eofAtStartOk]; EOF mid-frame throws so a
     * truncated banner/packet is not read as clean close.
     */
    private fun readRaw(
        count: Int,
        eofAtStartOk: Boolean = false,
    ): ByteArray? {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val pending = initialBytes
            if (pending != null) {
                val n = minOf(
                    count - offset, pending.size - initialPos,
                )
                System.arraycopy(
                    pending, initialPos, out, offset, n,
                )
                initialPos += n
                offset += n
                if (initialPos >= pending.size) {
                    initialBytes = null
                }
                continue
            }
            val input = socketInput ?: socket.inputStream.also {
                socketInput = it
            }
            val read = input.read(out, offset, count - offset)
            if (read < 0) {
                if (offset == 0 && eofAtStartOk) return null
                throw IOException(
                    "WebSocket front closed mid-frame",
                )
            }
            offset += read
        }
        return out
    }

    companion object {
        const val MAX_FRAME_BYTES = 16 * 1024 * 1024
    }
}

/** WebSocket frame writer: masked binary frames (client
 *  frames must be masked, RFC 6455 §5.3). */
class WsOutputStream(
    private val raw: OutputStream,
) : OutputStream() {
    @Synchronized
    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        var offset = off
        var remaining = len
        while (remaining > 0) {
            val chunk = minOf(remaining, CHUNK_BYTES)
            writeFrame(raw, 0x2, b.copyOfRange(offset, offset + chunk))
            offset += chunk
            remaining -= chunk
        }
    }

    @Synchronized
    override fun flush() = raw.flush()

    companion object {
        const val CHUNK_BYTES = 16 * 1024
        private val random = SecureRandom()

        @Synchronized
        fun writeFrame(
            out: OutputStream,
            opcode: Int,
            payload: ByteArray,
        ) {
            val mask = ByteArray(4).also { random.nextBytes(it) }
            val header = mutableListOf<Byte>()
            header += (0x80 or opcode).toByte()
            when {
                payload.size < 126 ->
                    header += (0x80 or payload.size).toByte()
                payload.size <= 0xFFFF -> {
                    header += (0x80 or 126).toByte()
                    header += (payload.size ushr 8).toByte()
                    header += payload.size.toByte()
                }
                else -> {
                    header += (0x80 or 127).toByte()
                    for (shift in 56 downTo 0 step 8) {
                        header += (payload.size.toLong() ushr shift)
                            .toByte()
                    }
                }
            }
            header.forEach { out.write(it.toInt()) }
            out.write(mask)
            val masked = ByteArray(payload.size)
            for (i in payload.indices) {
                masked[i] = (payload[i].toInt() xor
                    mask[i % 4].toInt()).toByte()
            }
            out.write(masked)
            out.flush()
        }
    }
}
