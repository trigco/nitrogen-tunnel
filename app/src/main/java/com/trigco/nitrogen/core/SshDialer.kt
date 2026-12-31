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
            profile.sshHost.trim(), profile.sshProxyHost.trim(),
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
                plain(socket, ByteArray(0), "direct")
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
                        val request = wsRequest()
                        val stream = wrapTls(
                            raw, targetHost,
                            profile.sshSni.trim().ifEmpty { wsHost() },
                            request.toByteArray(
                                Charsets.ISO_8859_1,
                            ),
                            TlsOptions(ecdheAeadOnly = true),
                            wsCtx,
                        )
                        val dialed = wsUpgrade(
                            stream, "ws-tls",
                            alreadySent = true, ctx = wsCtx,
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
                    awaitBanner(
                        tls,
                        readHttpResponse(
                            tls, expectHttp = false,
                            waitMs = ATTEMPT_WAIT_MS, ctx = ctx,
                        ),
                        ctx,
                    ),
                    "$stage $name",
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
        variants += TlsVariant(
            "ws-tls",
            TlsOptions(
                firstWrite = wsRequest(
                    hostOverride = host, includeExtra = false,
                ).toByteArray(Charsets.ISO_8859_1),
                ecdheAeadOnly = true,
            ),
        ) { tls, ctx ->
            validateBannerDialed(
                wsUpgrade(
                    tls, "$stage ws-tls",
                    alreadySent = true, ctx = ctx,
                ),
                ctx,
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
            plain(
                tls, awaitBanner(tls, ByteArray(0), ctx),
                "$stage banner",
            )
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
     * A framed-WS winner must still prove a real SSH
     * banner: read through the (possibly framed) stream
     * until the banner shows, then prepend what was read.
     * Raw-splice winners pass the same check on their
     * pending bytes. Garbage/EOF/silence fails the variant
     * so the ladder keeps going instead of handing JSch
     * a dead stream.
     */
    private fun validateBannerDialed(
        dialed: Dialed,
        ctx: AttemptContext,
    ): Dialed {
        var data = ByteArray(0)
        try {
            dialed.socket.soTimeout =
                ctx.timeoutMs(ATTEMPT_WAIT_MS)
        } catch (_: Throwable) {
        }
        try {
            while (data.size < 8192 &&
                !BANNER_REGEX.containsMatchIn(
                    String(data, Charsets.ISO_8859_1),
                )
            ) {
                val buffer = ByteArray(8192)
                val read = try {
                    dialed.input.read(buffer)
                } catch (_: SocketTimeoutException) {
                    ctx.stats.noteTimeout(); -2
                }
                if (read < 0) {
                    if (read == -1) ctx.stats.noteEof()
                    throw IllegalStateException(
                        if (read == -1) {
                            "server closed without an SSH banner"
                        } else {
                            "no SSH banner in time"
                        },
                    )
                }
                ctx.stats.noteFirstBytes(buffer, 0, read)
                data += buffer.copyOfRange(0, read)
            }
        } finally {
            try {
                dialed.socket.soTimeout = 0
            } catch (_: Throwable) {
            }
        }
        val salvaged = salvageBanner(data)
            ?: throw IllegalStateException(
                "front answered without an SSH banner",
            )
        ctx.stats.bannerMs = ctx.stats.elapsedMs()
        val input = SequenceInputStream(
            ByteArrayInputStream(salvaged), dialed.input,
        )
        return Dialed(
            dialed.socket, input, dialed.output, dialed.stage,
        )
    }

    /**
     * Confirm the splice really reached sshd: pending bytes
     * with a real SSH banner (SSH-<ver>-), or read until it
     * shows (banner usually follows the 101 headers at
     * once). EOF/silence/garbage fails the attempt so the
     * next variant runs instead of handing JSch a dead
     * stream. RFC 4253 pre-banner lines are allowed.
     */
    private fun awaitBanner(
        tls: Socket,
        pending: ByteArray,
        ctx: AttemptContext? = null,
    ): ByteArray {
        var data = pending
        ctx?.stats?.noteFirstBytes(data, 0, data.size)
        try {
            tls.soTimeout =
                ctx?.timeoutMs(ATTEMPT_WAIT_MS)
                    ?: ATTEMPT_WAIT_MS
            while (data.size < 8192 &&
                !BANNER_REGEX.containsMatchIn(
                    String(data, Charsets.ISO_8859_1),
                )
            ) {
                val buffer = ByteArray(8192)
                val read = try {
                    tls.inputStream.read(buffer)
                } catch (_: SocketTimeoutException) {
                    ctx?.stats?.noteTimeout(); -2
                }
                if (read < 0) {
                    if (read == -1) ctx?.stats?.noteEof()
                    throw IllegalStateException(
                        if (read == -1) {
                            "server closed without an SSH banner"
                        } else {
                            "no SSH banner in time"
                        },
                    )
                }
                ctx?.stats?.noteFirstBytes(buffer, 0, read)
                data += buffer.copyOfRange(0, read)
            }
        } finally {
            try {
                tls.soTimeout = 0
            } catch (_: Throwable) {
            }
        }
        val salvaged = salvageBanner(data)
            ?: throw IllegalStateException(
                "front answered without an SSH banner",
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

    private fun wsHost(): String =
        profile.sshWsHost.trim().ifEmpty { profile.sshHost.trim() }

    private fun plain(
        socket: Socket,
        pending: ByteArray,
        stage: String,
    ): Dialed {
        val input = if (pending.isEmpty()) {
            socket.inputStream
        } else {
            SequenceInputStream(
                ByteArrayInputStream(pending), socket.inputStream,
            )
        }
        return Dialed(socket, input, socket.outputStream, stage)
    }

    private fun proxySocket(
        ctx: AttemptContext? = null,
    ): Socket {
        val host = profile.sshProxyHost.trim()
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
            resolved[host] ?: InetAddress.getAllByName(host)
                .toList().also { resolved[host] = it }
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
        resolved.remove(host)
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
     * Returns bytes read past the proxy response.
     */
    private fun httpProxyHandshake(
        socket: Socket,
        ctx: AttemptContext? = null,
    ): ByteArray {
        val out = socket.outputStream
        val host = profile.sshHost.trim()
        val port = profile.sshPort
        if (profile.sshPayload.isBlank()) {
            val auth = proxyAuthHeader()
            val request = "CONNECT $host:$port HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" + auth +
                "Proxy-Connection: Keep-Alive\r\n\r\n"
            out.write(request.toByteArray(Charsets.ISO_8859_1))
            out.flush()
            return readHttpResponse(
                socket, expectHttp = true, ctx = ctx,
            )
        }
        var expanded = SshConfig.expandPayload(profile)
        if (SshConfig.payloadLooksHttp(expanded)) {
            if (profile.sshProxyUsername.isNotEmpty() &&
                !expanded.contains("Proxy-Authorization", true)
            ) {
                expanded = expanded.replaceFirst(
                    "\r\n",
                    "\r\n" + proxyAuthHeader().trimEnd('\r', '\n'),
                )
            }
            if (!expanded.contains("\r\n\r\n") &&
                !expanded.contains("\n\n")
            ) {
                expanded += "\r\n\r\n"
            }
        }
        sendPayload(out, expanded)
        return if (SshConfig.payloadLooksHttp(expanded)) {
            readHttpResponse(
                socket, expectHttp = false, ctx = ctx,
            )
        } else {
            ByteArray(0)
        }
    }

    private fun proxyAuthHeader(): String {
        if (profile.sshProxyUsername.isEmpty()) return ""
        val token = Base64.getEncoder().encodeToString(
            ("${profile.sshProxyUsername}:" +
                profile.sshProxyPassword)
                .toByteArray(Charsets.UTF_8),
        )
        return "Proxy-Authorization: Basic $token\r\n"
    }

    /**
     * Read response headers to the blank line; accept 200 and
     * 101 (Switching Protocols). With [expectHttp] false, a
     * silent or non-HTTP peer splices: its bytes are returned
     * as pending SSH data instead of failing.
     */
    internal fun readHttpResponse(
        socket: Socket,
        expectHttp: Boolean,
        waitMs: Int = PAYLOAD_WAIT_MS,
        ctx: AttemptContext? = null,
    ): ByteArray {
        val capMs = if (expectHttp) CONNECT_TIMEOUT_MS else waitMs
        val input = socket.inputStream
        val buffer = ByteArray(8192)
        var total = 0
        var headerEnd = -1
        try {
            while (headerEnd < 0) {
                if (total >= buffer.size) {
                    throw IllegalStateException(
                        "Proxy response headers too large.",
                    )
                }
                socket.soTimeout =
                    ctx?.timeoutMs(capMs) ?: capMs
                val read = input.read(
                    buffer, total, buffer.size - total,
                )
                if (read < 0) {
                    ctx?.stats?.noteEof()
                    throw IllegalStateException(
                        "Proxy closed the connection " +
                            "without answering.",
                    )
                }
                ctx?.stats?.noteFirstBytes(buffer, total, read)
                total += read
                if (!expectHttp && total >= 5 &&
                    !String(
                        buffer, 0, 5, Charsets.ISO_8859_1,
                    ).startsWith("HTTP/")
                ) {
                    socket.soTimeout = 0
                    return buffer.copyOfRange(0, total)
                }
                headerEnd = indexOfHeaderEnd(buffer, total)
            }
        } catch (_: SocketTimeoutException) {
            ctx?.stats?.noteTimeout()
            socket.soTimeout = 0
            if (!expectHttp && total == 0) return ByteArray(0)
            throw IllegalStateException(
                "Proxy did not answer in time.",
            )
        }
        val headers = String(
            buffer, 0, headerEnd, Charsets.ISO_8859_1,
        )
        val statusLine = headers.lineSequence().firstOrNull().orEmpty()
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
        if (code != null && ctx != null &&
            !ctx.stats.firstClass.contains("banner")
        ) {
            ctx.stats.firstClass = code.toString()
        }
        if (code != 200 && code != 101) {
            throw IllegalStateException("Proxy refused: $statusLine")
        }
        socket.soTimeout = 0
        return buffer.copyOfRange(headerEnd, total)
    }

    private fun indexOfHeaderEnd(buffer: ByteArray, total: Int): Int {
        for (i in 0 until total - 3) {
            if (buffer[i] == '\r'.code.toByte() &&
                buffer[i + 1] == '\n'.code.toByte() &&
                buffer[i + 2] == '\r'.code.toByte() &&
                buffer[i + 3] == '\n'.code.toByte()
            ) {
                return i + 4
            }
        }
        for (i in 0 until total - 1) {
            if (buffer[i] == '\n'.code.toByte() &&
                buffer[i + 1] == '\n'.code.toByte()
            ) {
                return i + 2
            }
        }
        return -1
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
        val ipParts = host.split(".").map { it.toIntOrNull() }
        if (ipParts.size == 4 &&
            ipParts.all { it != null && it in 0..255 }
        ) {
            out.write(byteArrayOf(0x05, 0x01, 0x00, 0x01))
            ipParts.forEach { out.write(it!!) }
        } else {
            // Domain form: the proxy resolves, no local leak.
            val hostBytes = host.toByteArray(Charsets.UTF_8)
            if (hostBytes.size > 255) {
                throw IllegalStateException("SSH host name too long.")
            }
            out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03))
            out.write(hostBytes.size)
            out.write(hostBytes)
        }
        out.write((port ushr 8) and 0xFF)
        out.write(port and 0xFF)
        out.flush()
        val reply = readExact(input, 4)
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
        socket.soTimeout = CONNECT_TIMEOUT_MS
        val out = socket.outputStream
        val input = socket.inputStream
        val ipParts = host.split(".").map { it.toIntOrNull() }
        val isIp = ipParts.size == 4 &&
            ipParts.all { it != null && it in 0..255 }
        out.write(0x04)
        out.write(0x01) // CONNECT
        out.write((port ushr 8) and 0xFF)
        out.write(port and 0xFF)
        if (isIp) {
            ipParts.forEach { out.write(it!!) }
        } else {
            // SOCKS4a: 0.0.0.x + domain after the userid.
            out.write(byteArrayOf(0, 0, 0, 1))
        }
        out.write(
            profile.sshProxyUsername.toByteArray(Charsets.UTF_8),
        )
        out.write(0)
        if (!isIp) {
            out.write(host.toByteArray(Charsets.UTF_8))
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
        val tls = context.socketFactory.createSocket(
            plain, host, plain.port, true,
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
        if (sni.isNotEmpty()) {
            params.serverNames = listOf(SNIHostName(sni))
        }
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
     * frames. Accepts 101 (and 200 from payload-style fronts
     * that then speak raw SSH — detected by a missing
     * Sec-WebSocket-Accept, spliced plain).
     */
    private fun wsRequest(
        hostOverride: String? = null,
        includeExtra: Boolean = true,
    ): String {
        val path = profile.sshWsPath.trim().ifEmpty { "/" }
            .let { if (it.startsWith("/")) it else "/$it" }
        val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = Base64.getEncoder().encodeToString(keyBytes)
        val request = buildString {
            append("GET $path HTTP/1.1\r\n")
            append("Host: ${hostOverride ?: wsHost()}\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: $key\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            if (includeExtra &&
                profile.sshPayload.isNotBlank() &&
                profile.sshMode != SshMode.WS_PROXY
            ) {
                // Extra user headers ride in the payload field,
                // one "Name: value" per [crlf]/line.
                val extra = SshConfig.expandPayload(profile)
                    .replace("\r\n", "\n")
                for (line in extra.split("\n")) {
                    val trimmed = line.trim()
                    if (trimmed.contains(":") &&
                        !trimmed.startsWith("GET ") &&
                        !trimmed.startsWith("CONNECT ")
                    ) {
                        append(trimmed).append("\r\n")
                    }
                }
            }
            append("\r\n")
        }
        return request
    }

    private fun wsUpgrade(
        socket: Socket,
        stage: String,
        alreadySent: Boolean = false,
        ctx: AttemptContext? = null,
    ): Dialed {
        socket.soTimeout =
            ctx?.timeoutMs(CONNECT_TIMEOUT_MS)
                ?: CONNECT_TIMEOUT_MS
        if (!alreadySent) {
            socket.outputStream.write(
                wsRequest().toByteArray(Charsets.ISO_8859_1),
            )
            socket.outputStream.flush()
        }
        var pending = readHttpResponse(
            socket, expectHttp = true, ctx = ctx,
        )
        socket.soTimeout = 0
        // Many ssh-ws fronts answer 101 then splice RAW SSH
        // (no WS frames) — feeding that banner to the frame
        // parser kills the handshake. Detect it: pending or
        // the first peeked chunk starting with the SSH banner
        // splices plain; anything else is framed WS.
        if (pending.isEmpty()) {
            socket.soTimeout =
                ctx?.timeoutMs(BANNER_PEEK_MS)
                    ?: BANNER_PEEK_MS
            val buffer = ByteArray(8192)
            val read = try {
                socket.inputStream.read(buffer)
            } catch (_: SocketTimeoutException) {
                ctx?.stats?.noteTimeout(); 0
            }
            socket.soTimeout = 0
            if (read < 0) {
                ctx?.stats?.noteEof()
                throw IllegalStateException(
                    "WebSocket front closed after the " +
                        "101 answer without an SSH banner.",
                )
            }
            if (read > 0) {
            ctx?.stats?.noteFirstBytes(buffer, 0, read)
            pending = buffer.copyOfRange(0, read)
        }
        }
        if (pending.size >= 4 &&
            String(pending, 0, 4, Charsets.ISO_8859_1) == "SSH-"
        ) {
            return plain(socket, pending, "$stage (101 raw)")
        }
        val wsIn = WsInputStream(socket, pending)
        val wsOut = WsOutputStream(socket.outputStream)
        return Dialed(socket, wsIn, wsOut, stage)
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 20_000
        const val PAYLOAD_WAIT_MS = 8_000
        const val BANNER_PEEK_MS = 2_000
        const val ATTEMPT_WAIT_MS = 3_000

        // SSL/SNI ladder budgets: ~7 s per variant,
        // ~30 s worst case for the whole ladder (the old
        // sequential fallbacks could burn 20 s of TCP +
        // 20 s of TLS per variant).
        const val ATTEMPT_BUDGET_MS = 7_000
        const val TOTAL_BUDGET_MS = 30_000
        const val TCP_TIMEOUT_MS = 4_000
        const val MAX_CONCURRENT = 3
        const val STAGGER_MS = 150L

        /** Real SSH banner, RFC 4253 pre-banner allowed. */
        val BANNER_REGEX = Regex("SSH-[0-9]+\\.[0-9]+-")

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
        ): String =
            "CONNECT $host:$port HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" +
                "Proxy-Connection: Keep-Alive\r\n\r\n"

        /** Immediate 101 payload for ssh-ws TLS fronts. */
        fun auto101Payload(hostHeader: String): String =
            "GET / HTTP/1.1\r\n" +
                "Host: $hostHeader\r\n" +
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

/** Socket wrapper whose input starts with already-read bytes
 *  (proxy over-read) — needed before a TLS wrap can start. */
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
    override fun getPort(): Int = delegate.port
    override fun getInetAddress(): InetAddress? =
        delegate.inetAddress
    override fun setSoTimeout(timeout: Int) {
        delegate.soTimeout = timeout
    }

    override fun getSoTimeout(): Int = delegate.soTimeout
    override fun setTcpNoDelay(on: Boolean) {
        delegate.tcpNoDelay = on
    }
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

    /** Load the next data frame; false on close/EOF. */
    private fun nextFrame(): Boolean {
        while (true) {
            val header = readRaw(2) ?: return false
            val opcode = header[0].toInt() and 0x0F
            val masked = header[1].toInt() and 0x80 != 0
            var length = (header[1].toInt() and 0x7F).toLong()
            when (length) {
                126L -> {
                    val ext = readRaw(2) ?: return false
                    length = ((ext[0].toInt() and 0xFF) shl 8 or
                        (ext[1].toInt() and 0xFF)).toLong()
                }
                127L -> {
                    val ext = readRaw(8) ?: return false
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
            val mask = if (masked) readRaw(4) ?: return false else null
            val payload = readRaw(length.toInt()) ?: return false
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
                else -> Unit // pong and reserved: ignore
            }
        }
    }

    private fun readRaw(count: Int): ByteArray? {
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
            if (read < 0) return null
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
