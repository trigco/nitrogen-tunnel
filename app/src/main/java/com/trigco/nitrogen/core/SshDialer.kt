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
    private val protect: ((Socket) -> Unit)? = null,
) {
    class Dialed(
        val socket: Socket,
        val input: InputStream,
        val output: OutputStream,
        /** Stage that produced the stream, for Logs. */
        val stage: String,
    )

    private class TlsAttempt(
        val firstWrite: ByteArray?,
        val run: (SSLSocket) -> Dialed,
    )

    private val resolved =
        java.util.concurrent.ConcurrentHashMap<String, InetAddress>()

    /** Resolve mode hostnames pre-TUN (best effort). */
    fun preResolve() {
        for (host in listOf(
            profile.sshHost.trim(), profile.sshProxyHost.trim(),
        )) {
            if (host.isNotEmpty() && !resolved.containsKey(host)) {
                try {
                    resolved[host] = InetAddress.getByName(host)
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
                dialTlsSsh("ssl-sni") { firstWrite ->
                    val raw = protectedSocket(targetHost, targetPort)
                    try {
                        wrapTls(
                            raw, targetHost,
                            profile.sshSni.trim(), firstWrite,
                        )
                    } catch (e: Exception) {
                        closeQuietly(raw); throw e
                    }
                }
            }
            SshMode.PROXY_SNI -> {
                // Proxy/payload first, TLS+SNI inside the tunnel
                // the proxy opened, SSH inside the TLS. Each
                // fallback attempt re-dials through the proxy.
                dialTlsSsh("proxy+ssl-sni") { firstWrite ->
                    val socket = proxySocket()
                    try {
                        val pending = httpProxyHandshake(socket)
                        val base = if (pending.isEmpty()) {
                            socket
                        } else {
                            PendingSocket(socket, pending)
                        }
                        wrapTls(
                            base, host, profile.sshSni.trim(),
                            firstWrite,
                        )
                    } catch (e: Exception) {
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
                val raw = protectedSocket(targetHost, targetPort)
                try {
                    if (tlsMode) {
                        val request = wsRequest()
                        val stream = wrapTls(
                            raw, targetHost,
                            profile.sshSni.trim().ifEmpty { wsHost() },
                            request.toByteArray(
                                Charsets.ISO_8859_1,
                            ),
                        )
                        wsUpgrade(stream, "ws-tls", alreadySent = true)
                    } else {
                        wsUpgrade(raw, "ws")
                    }
                } catch (e: Exception) {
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
     * Inside-TLS splice for SSL/SNI fronts, with fallback
     * attempts on fresh connections (2026-12-31 probe of
     * Md's ssh-ws host): that front closes the TLS session
     * if the first bytes do not arrive almost immediately
     * (<0.5 s), so the old 2 s banner-peek killed it before
     * any payload was sent ("SSL server closed ... without
     * an SSH banner"). Sending a 101 GET payload at once
     * answers 101 then splices the raw SSH banner; a proper
     * WS upgrade (Sec-WebSocket-Key, Host = SSH host) does
     * the same; stunnel fronts instead speak the banner
     * first and would choke on a payload. Try, in order:
     * user payload, auto-101 (Host = SNI), WS-TLS upgrade,
     * auto-101 (Host = SSH host), banner-first. An attempt
     * only counts once SSH banner bytes are in hand.
     */
    private fun dialTlsSsh(
        stage: String,
        openTls: (ByteArray?) -> SSLSocket,
    ): Dialed {
        val sni = profile.sshSni.trim()
        val host = profile.sshHost.trim()
        val autoHosts = listOf(sni.ifEmpty { host }, host).distinct()

        // One splice attempt: firstWrite rides inside the TLS
        // handshake (see wrapTls) so it reaches the front in
        // the same flight as the client Finished — on a
        // carrier the post-handshake write alone arrived
        // after the front's <0.5 s silence deadline and
        // every variant closed (Md, v0.8.63, ~6 s of logs).
        fun payloadTlsAttempt(
            payload: String,
            label: String,
            firstWrite: Boolean = true,
        ): TlsAttempt {
            val bytes = payload.toByteArray(Charsets.ISO_8859_1)
            return TlsAttempt(if (firstWrite) bytes else null) { tls ->
                if (!firstWrite) {
                    sendPayload(tls.outputStream, payload)
                }
                plain(
                    tls,
                    awaitBanner(
                        tls,
                        readHttpResponse(
                            tls, expectHttp = false,
                            waitMs = ATTEMPT_WAIT_MS,
                        ),
                    ),
                    "$stage $label",
                )
            }
        }

        val userPayload = if (profile.sshPayload.isNotBlank()) {
            SshConfig.expandPayload(profile)
        } else {
            null
        }
        // Split markers need timed writes; plain payloads
        // first-write. Primary attempt races in parallel:
        // carrier uplink jitter means one of several
        // staggered handshakes lands inside the deadline.
        val primary = if (userPayload != null) {
            payloadTlsAttempt(
                userPayload, "payload",
                firstWrite = !userPayload.contains(
                    OpenVpnConfig.SPLIT_MARKER,
                ) && !userPayload.contains(
                    OpenVpnConfig.DELAY_SPLIT_MARKER,
                ),
            )
        } else {
            payloadTlsAttempt(auto101Payload(autoHosts.first()), "101")
        }
        var lastError: Exception? = null
        try {
            return raceAttempts(openTls, primary, copies = 4)
        } catch (e: Throwable) {
            lastError = e as? Exception
                ?: IllegalStateException(
                    e.message ?: e.javaClass.simpleName,
                )
        }
        val fallbacks = mutableListOf<TlsAttempt>()
        if (userPayload != null) {
            fallbacks += payloadTlsAttempt(
                auto101Payload(autoHosts.first()), "101",
            )
        }
        fallbacks += TlsAttempt(
            wsRequest().toByteArray(Charsets.ISO_8859_1),
        ) { tls -> wsUpgrade(tls, "$stage ws-tls", alreadySent = true) }
        if (autoHosts.size > 1) {
            fallbacks += payloadTlsAttempt(
                auto101Payload(autoHosts[1]), "101-host",
            )
        }
        fallbacks += TlsAttempt(null) { tls ->
            plain(tls, awaitBanner(tls, ByteArray(0)), "$stage banner")
        }
        for (attempt in fallbacks) {
            val tls = try {
                openTls(attempt.firstWrite)
            } catch (e: Throwable) {
                lastError = e as? Exception
                    ?: IllegalStateException(
                        e.message ?: e.javaClass.simpleName,
                    )
                continue
            }
            try {
                return attempt.run(tls)
            } catch (e: Throwable) {
                lastError = e as? Exception
                    ?: IllegalStateException(
                        e.message ?: e.javaClass.simpleName,
                    )
                closeQuietly(tls)
            }
        }
        throw IllegalStateException(
            "SSL/SNI connect failed on every variant " +
                "(101 payload, WS-TLS, banner). Check the " +
                "SNI hostname, port and mode. Last error: " +
                (lastError?.message ?: "connection closed"),
        )
    }

    /**
     * Race [copies] staggered copies of one TLS splice
     * attempt; first SSH banner wins, losers close
     * themselves. Throws the last error if all fail.
     */
    private fun raceAttempts(
        openTls: (ByteArray?) -> SSLSocket,
        attempt: TlsAttempt,
        copies: Int,
    ): Dialed {
        val results = LinkedBlockingQueue<Result<Dialed>>()
        val winner = AtomicReference<Dialed?>(null)
        // Every socket a copy opens, so losers can be
        // cancelled the moment a winner lands instead of
        // handshaking on through JSch auth / TUN setup
        // (v0.8.64 left them running — concurrent TLS on a
        // shared context is a native-crash class).
        val openSockets =
            java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()
        repeat(copies) { index ->
            Thread {
                try {
                    if (index > 0) Thread.sleep(index * 250L)
                    if (winner.get() != null) return@Thread
                    val tls = openTls(attempt.firstWrite)
                    openSockets += tls
                    if (winner.get() != null) {
                        closeQuietly(tls)
                        return@Thread
                    }
                    val dialed = try {
                        attempt.run(tls)
                    } catch (e: Throwable) {
                        closeQuietly(tls); throw e
                    }
                    if (winner.compareAndSet(null, dialed)) {
                        // Cancel every loser still in flight.
                        openSockets.forEach { socket ->
                            if (socket !== dialed.socket) {
                                closeQuietly(socket)
                            }
                        }
                        results.put(Result.success(dialed))
                    } else {
                        closeQuietly(dialed.socket)
                    }
                } catch (e: Throwable) {
                    // Error (not just Exception) must become a
                    // failed attempt, never process death.
                    if (winner.get() == null) {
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
                }
            }.apply { isDaemon = true }.start()
        }
        var failures = 0
        var lastError: Exception? = null
        while (failures < copies) {
            val result = results.take()
            result.getOrNull()?.let { return it }
            failures++
            lastError = result.exceptionOrNull() as? Exception
        }
        throw lastError ?: IllegalStateException("connection closed")
    }

    /**
     * Confirm the splice really reached sshd: pending bytes
     * starting with the SSH banner, or read the first chunk
     * (banner usually follows the 101 headers at once).
     * EOF/silence fails the attempt so the next variant runs
     * instead of handing JSch a dead stream.
     */
    private fun awaitBanner(
        tls: Socket,
        pending: ByteArray,
    ): ByteArray {
        // An attempt only counts once real banner bytes are
        // in hand: garbage / an HTTP error page returned as
        // "pending" would otherwise be handed to JSch and
        // the remaining fallback variants would never run.
        var data = pending
        tls.soTimeout = ATTEMPT_WAIT_MS
        try {
            while (data.size < 8192 &&
                !String(data, Charsets.ISO_8859_1)
                    .contains("SSH-")
            ) {
                val buffer = ByteArray(8192)
                val read = try {
                    tls.inputStream.read(buffer)
                } catch (_: SocketTimeoutException) {
                    -2
                }
                if (read < 0) {
                    throw IllegalStateException(
                        if (read == -1) {
                            "server closed without an SSH banner"
                        } else {
                            "no SSH banner in time"
                        },
                    )
                }
                data += buffer.copyOfRange(0, read)
            }
        } finally {
            tls.soTimeout = 0
        }
        // RFC 4253 allows pre-banner lines before "SSH-",
        // so search the first chunk instead of demanding
        // the banner at offset 0.
        val head = String(
            data, 0, data.size,
            Charsets.ISO_8859_1,
        )
        if (!head.contains("SSH-")) {
            throw IllegalStateException(
                "front answered without an SSH banner",
            )
        }
        return data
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

    private fun proxySocket(): Socket {
        val host = profile.sshProxyHost.trim()
        val port = profile.sshProxyPort
        if (host.isEmpty() || port !in 1..65535) {
            throw IllegalStateException(
                "Proxy host/port is not set in the profile.",
            )
        }
        return protectedSocket(host, port)
    }

    private fun protectedSocket(host: String, port: Int): Socket {
        val socket = Socket()
        socket.tcpNoDelay = true
        try {
            socket.receiveBufferSize = 512 * 1024
            socket.sendBufferSize = 512 * 1024
        } catch (_: Exception) {
        }
        protect?.invoke(socket)
        val address = resolved[host]
        val target = if (address != null) {
            InetSocketAddress(address, port)
        } else {
            InetSocketAddress(host, port)
        }
        socket.connect(target, CONNECT_TIMEOUT_MS)
        return socket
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
    private fun httpProxyHandshake(socket: Socket): ByteArray {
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
            return readHttpResponse(socket, expectHttp = true)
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
            readHttpResponse(socket, expectHttp = false)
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
    ): ByteArray {
        socket.soTimeout = if (expectHttp) {
            CONNECT_TIMEOUT_MS
        } else {
            waitMs
        }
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
                val read = input.read(
                    buffer, total, buffer.size - total,
                )
                if (read < 0) {
                    throw IllegalStateException(
                        "Proxy closed the connection " +
                            "without answering.",
                    )
                }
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

    private fun wrapTls(
        plain: Socket,
        host: String,
        sni: String,
        firstWrite: ByteArray? = null,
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
        try {
            tls.enabledProtocols = tls.supportedProtocols
                .filter { it == "TLSv1.3" || it == "TLSv1.2" }
                .toTypedArray()
                .ifEmpty { tls.enabledProtocols }
        } catch (_: Throwable) {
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
        if (android.os.Build.VERSION.SDK_INT < 29) {
            // SSLParameters.applicationProtocols is API 29+;
            // older Android (Md: 8.1) otherwise negotiates
            // Conscrypt's default ALPN incl. h2. Conscrypt's
            // socket has setAlpnProtocols(byte[][]) — call
            // it reflectively, ignore failure.
            try {
                val method = tls.javaClass.getMethod(
                    "setAlpnProtocols",
                    Array<ByteArray>::class.java,
                )
                method.invoke(
                    tls,
                    arrayOf(
                        "http/1.1".toByteArray(Charsets.UTF_8),
                    ),
                )
            } catch (_: Throwable) {
            }
        }
        tls.soTimeout = CONNECT_TIMEOUT_MS
        tls.startHandshake()
        if (firstWrite != null) {
            // Same thread, immediately after the handshake,
            // one prebuilt write. v0.8.64's writer thread
            // could not actually send during the handshake
            // (Conscrypt write() serializes on the handshake
            // lock) — it only added a concurrent-write /
            // close-race native-crash surface.
            tls.outputStream.write(firstWrite)
            tls.outputStream.flush()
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
    private fun wsRequest(): String {
        val path = profile.sshWsPath.trim().ifEmpty { "/" }
            .let { if (it.startsWith("/")) it else "/$it" }
        val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = Base64.getEncoder().encodeToString(keyBytes)
        val request = buildString {
            append("GET $path HTTP/1.1\r\n")
            append("Host: ${wsHost()}\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: $key\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            if (profile.sshPayload.isNotBlank() &&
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
    ): Dialed {
        socket.soTimeout = CONNECT_TIMEOUT_MS
        if (!alreadySent) {
            socket.outputStream.write(
                wsRequest().toByteArray(Charsets.ISO_8859_1),
            )
            socket.outputStream.flush()
        }
        var pending = readHttpResponse(socket, expectHttp = true)
        socket.soTimeout = 0
        // Many ssh-ws fronts answer 101 then splice RAW SSH
        // (no WS frames) — feeding that banner to the frame
        // parser kills the handshake. Detect it: pending or
        // the first peeked chunk starting with the SSH banner
        // splices plain; anything else is framed WS.
        if (pending.isEmpty()) {
            socket.soTimeout = BANNER_PEEK_MS
            val buffer = ByteArray(8192)
            val read = try {
                socket.inputStream.read(buffer)
            } catch (_: SocketTimeoutException) {
                0
            }
            socket.soTimeout = 0
            if (read < 0) {
                throw IllegalStateException(
                    "WebSocket front closed after the " +
                        "101 answer without an SSH banner.",
                )
            }
            if (read > 0) pending = buffer.copyOfRange(0, read)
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

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 20_000
        const val PAYLOAD_WAIT_MS = 8_000
        const val BANNER_PEEK_MS = 2_000
        const val ATTEMPT_WAIT_MS = 3_000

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
