package com.trigco.nitrogen.core

import android.net.VpnService
import android.util.Base64
import android.util.Log
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.TunnelProfile
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Collections
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Loopback TCP relay for OpenVPN proxy modes (v0.8.48).
 *
 * The OpenVPN3 core is told to dial 127.0.0.1:<port> over TCP; for
 * every connection it makes (including reconnects) this relay dials
 * the real upstream on a VpnService-protected socket and performs
 * the selected handshake before splicing bytes:
 *
 *  - HTTP_PROXY: send the user payload (or a CONNECT request when
 *    the payload is empty), read the proxy response headers, accept
 *    200/101, forward any over-read bytes, then splice. Payload
 *    servers that never answer HTTP are spliced after a short wait
 *    or as soon as non-HTTP bytes arrive.
 *  - SOCKS5: greeting + optional user/pass + CONNECT (domain form,
 *    so the proxy resolves the OpenVPN server name).
 *  - SSL_SNI: TLS wrap to the proxy/server with the user's SNI,
 *    optional payload inside the TLS, then splice. The far end must
 *    be an SSL-terminating proxy in front of OpenVPN TCP.
 *
 * Proxy/remote hostnames are resolved once in [start], before the
 * TUN exists, and the cached addresses are reused on reconnects so
 * reconnect DNS cannot leak to the carrier resolver.
 */
class OpenVpnRelay(
    private val vpnService: VpnService,
    private val profile: TunnelProfile,
    private val remote: OpenVpnConfig.Remote,
    /** Every TCP remote from the config, tried in turn when
     *  one fails (multiple remote lines). Defaults to just
     *  [remote] for older callers. */
    private val remotes: List<OpenVpnConfig.Remote> =
        listOf(remote),
    /** remote-random: shuffle the try order per connection. */
    private val remoteRandom: Boolean = false,
) {
    private val attemptCounter =
        java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var server: ServerSocket? = null

    @Volatile
    private var running = false

    val port: Int get() = server?.localPort ?: 0

    @Volatile
    var bytesUp: Long = 0
        private set

    @Volatile
    var bytesDown: Long = 0
        private set

    @Volatile
    var lastError: String? = null
        private set

    private val activeSockets: MutableSet<Socket> =
        Collections.synchronizedSet(mutableSetOf())

    /** Hostname -> address resolved before TUN establishment. */
    private val resolved = mutableMapOf<String, InetAddress>()

    private data class Upstream(
        val socket: Socket,
        val pendingDown: ByteArray = ByteArray(0),
    )

    fun start(): Int {
        // Resolve before the TUN exists (see class doc). Failures
        // are not fatal here; connect will surface the real error.
        for (host in listOf(
            OpenVpnConfig.bareHost(profile.ovpnProxyHost),
        ) + remotes.map { OpenVpnConfig.bareHost(it.host) }) {
            if (host.isNotEmpty()) {
                try {
                    resolved[host] = InetAddress.getByName(host)
                } catch (_: Exception) {
                }
            }
        }
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.receiveBufferSize = 512 * 1024
        socket.bind(InetSocketAddress("127.0.0.1", 0))
        server = socket
        running = true
        Thread({ acceptLoop(socket) }, "ovpn-relay-accept").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "relay listening on 127.0.0.1:${socket.localPort}")
        return socket.localPort
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (_: Exception) {
        }
        server = null
        synchronized(activeSockets) {
            activeSockets.toList().forEach { closeQuietly(it) }
            activeSockets.clear()
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (_: Exception) {
                break
            }
            activeSockets += client
            Thread({ handle(client) }, "ovpn-relay-conn").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handle(client: Socket) {
        var upstream: Socket? = null
        try {
            client.tcpNoDelay = true
            client.receiveBufferSize = 512 * 1024
            client.sendBufferSize = 512 * 1024
            val up = dialUpstream()
            lastError = null
            AppLog.add(
                "openvpn",
                "Proxy handshake OK (${profile.ovpnMode.name})",
            )
            upstream = up.socket
            activeSockets += up.socket
            splice(client, up.socket, up.pendingDown)
        } catch (e: Exception) {
            if (running) {
                Log.w(TAG, "relay connection failed: ${e.message}")
                // Always log (locked too): message carries mode +
                // proxy error only, never host/credential/config.
                lastError = SafeError.userMessage(
                e, "Relay connection failed.",
            )
                AppLog.add(
                    "openvpn",
                    "Proxy failed (${profile.ovpnMode.name}): " +
                        (e.message ?: e.javaClass.simpleName),
                )
            }
            closeQuietly(client)
            upstream?.let { closeQuietly(it) }
        } finally {
            activeSockets -= client
            upstream?.let { activeSockets -= it }
        }
    }

    /**
     * Try each remote in turn (rotating the start point per
     * connection so reconnects do not hammer a dead first
     * remote; shuffled when remote-random). Index-only logging:
     * hosts may belong to a locked profile.
     */
    private fun dialUpstream(): Upstream {
        val candidates = remotes.ifEmpty { listOf(remote) }
        val ordered = when {
            candidates.size == 1 -> candidates
            remoteRandom -> candidates.shuffled()
            else -> {
                val start = Math.floorMod(
                    attemptCounter.getAndIncrement(),
                    candidates.size,
                )
                candidates.drop(start) + candidates.take(start)
            }
        }
        var lastFailure: Exception? = null
        for ((index, candidate) in ordered.withIndex()) {
            try {
                return dialUpstream(candidate)
            } catch (e: Exception) {
                lastFailure = e
                if (ordered.size > 1) {
                    AppLog.add(
                        "openvpn",
                        "Remote ${index + 1}/${ordered.size} " +
                            "failed, trying next",
                    )
                }
            }
        }
        throw lastFailure
            ?: IllegalStateException("No OpenVPN remote to dial.")
    }

    /** Protected upstream socket with the mode handshake done. */
    private fun dialUpstream(
        remote: OpenVpnConfig.Remote,
    ): Upstream {
        val proxyHost = profile.ovpnProxyHost.trim()
        val proxyPort = profile.ovpnProxyPort
        return when (profile.ovpnMode) {
            OvpnMode.HTTP_PROXY -> {
                requireProxy(proxyHost, proxyPort)
                val socket = protectedSocket(proxyHost, proxyPort)
                try {
                    Upstream(
                        socket,
                        httpHandshake(socket, proxyHost, proxyPort, remote),
                    )
                } catch (e: Exception) {
                    closeQuietly(socket)
                    throw e
                }
            }
            OvpnMode.SOCKS5 -> {
                requireProxy(proxyHost, proxyPort)
                val socket = protectedSocket(proxyHost, proxyPort)
                try {
                    socksHandshake(socket, remote)
                    Upstream(socket)
                } catch (e: Exception) {
                    closeQuietly(socket)
                    throw e
                }
            }
            OvpnMode.SSL_SNI -> {
                // No proxy host = wrap straight to the OpenVPN server.
                val host = proxyHost.ifEmpty { remote.host }
                val port = when {
                    proxyPort > 0 -> proxyPort
                    proxyHost.isNotEmpty() -> 443
                    else -> remote.port
                }
                val plain = protectedSocket(host, port)
                try {
                    val tls = wrapTls(plain, host, profile.ovpnSni.trim())
                    if (profile.ovpnPayload.isNotBlank()) {
                        val payload = OpenVpnConfig.expandPayload(
                            profile.ovpnPayload, remote, host, port,
                            profile.ovpnSni.trim(),
                            profile.ovpnProxyUsername,
                            profile.ovpnProxyPassword,
                        )
                        sendPayload(tls.outputStream, payload)
                    }
                    Upstream(tls)
                } catch (e: Exception) {
                    closeQuietly(plain)
                    throw e
                }
            }
            OvpnMode.DIRECT -> throw IllegalStateException(
                "Relay is not used in Direct mode.",
            )
        }
    }

    private fun requireProxy(host: String, port: Int) {
        if (host.isEmpty() || port !in 1..65535) {
            throw IllegalStateException(
                "Proxy host/port is not set in the profile.",
            )
        }
    }

    private fun protectedSocket(host: String, port: Int): Socket {
        val bare = OpenVpnConfig.bareHost(host)
        val socket = Socket()
        socket.tcpNoDelay = true
        socket.receiveBufferSize = 512 * 1024
        socket.sendBufferSize = 512 * 1024
        // Protect BEFORE connect so the socket bypasses our own TUN.
        // No host in the log: it may be a locked profile's.
        if (!vpnService.protect(socket)) {
            Log.w(TAG, "protect() returned false")
        }
        val address = resolved[bare]
        val target = if (address != null) {
            InetSocketAddress(address, port)
        } else {
            InetSocketAddress(bare, port)
        }
        socket.connect(target, 20_000)
        return socket
    }

    /** Send payload honoring [split]/[delay_split] markers. */
    private fun sendPayload(out: OutputStream, expanded: String) {
        var rest = expanded
        while (true) {
            val splitAt = rest.indexOf(OpenVpnConfig.SPLIT_MARKER)
            val delayAt = rest.indexOf(OpenVpnConfig.DELAY_SPLIT_MARKER)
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

    /** Returns bytes read past the proxy response (OpenVPN
     *  data). Payload is never logged (it can carry [auth]). */
    private fun httpHandshake(
        socket: Socket,
        proxyHost: String,
        proxyPort: Int,
        remote: OpenVpnConfig.Remote,
    ): ByteArray {
        val out = socket.outputStream
        val payload = profile.ovpnPayload
        if (payload.isBlank()) {
            val authority = OpenVpnConfig.hostPort(
                remote.host, remote.port,
            )
            val auth = proxyAuthHeaderLine()
            val request = "CONNECT $authority HTTP/1.1\r\n" +
                "Host: $authority\r\n" +
                (if (auth.isEmpty()) "" else auth + "\r\n") +
                "Proxy-Connection: Keep-Alive\r\n\r\n"
            out.write(request.toByteArray(Charsets.ISO_8859_1))
            out.flush()
            return readHttpResponse(socket, expectHttp = true)
        }
        var expanded = OpenVpnConfig.expandPayload(
            payload, remote, proxyHost, proxyPort,
            profile.ovpnSni.trim(),
            profile.ovpnProxyUsername,
            profile.ovpnProxyPassword,
        )
        val looksHttp = OpenVpnConfig.payloadLooksHttp(expanded)
        if (looksHttp) {
            if (profile.ovpnProxyUsername.isNotEmpty() &&
                !OpenVpnConfig.payloadHasAuthPlaceholder(payload)
            ) {
                expanded = OpenVpnConfig.insertProxyAuth(
                    expanded, proxyAuthHeaderLine(),
                )
            }
            expanded = OpenVpnConfig.ensureHttpTerminated(expanded)
        }
        sendPayload(out, expanded)
        // Raw payload: splice immediately, server speaks
        // OpenVPN next. HTTP payload: read the splice answer
        // (200/101, 100 consumed, 407 plain, LF/mixed headers,
        // no-blank-line splice, over-read kept as pending).
        return if (looksHttp) {
            readHttpResponse(socket, expectHttp = false)
        } else {
            ByteArray(0)
        }
    }

    /** Proxy-Authorization line, no trailing CRLF ("" = none). */
    private fun proxyAuthHeaderLine(): String {
        if (profile.ovpnProxyUsername.isEmpty()) return ""
        val token = Base64.encodeToString(
            ("${profile.ovpnProxyUsername}:" +
                profile.ovpnProxyPassword)
                .toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP,
        )
        return "Proxy-Authorization: Basic $token"
    }

    private fun readHttpResponse(
        socket: Socket,
        expectHttp: Boolean,
    ): ByteArray = HttpSplice.read(
        socket,
        expectHttp = expectHttp,
        timeoutMs = if (expectHttp) 20_000 else 8_000,
    ).pending

    private fun socksHandshake(
        socket: Socket,
        remote: OpenVpnConfig.Remote,
    ) {
        socket.soTimeout = 20_000
        val input = socket.inputStream
        val out = socket.outputStream
        val user = profile.ovpnProxyUsername
        val pass = profile.ovpnProxyPassword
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
                val authReply = readExact(input, 2)
                if (authReply[1] != 0x00.toByte()) {
                    throw IllegalStateException(
                        "SOCKS5 username/password rejected.",
                    )
                }
            }
            else -> throw IllegalStateException(
                "SOCKS5 proxy refused authentication method.",
            )
        }
        val bare = OpenVpnConfig.bareHost(remote.host)
        val ipv4 = OpenVpnConfig.parseIpv4(bare)
        val ipv6 = OpenVpnConfig.parseIpv6(bare)
        when {
            ipv4 != null -> {
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x01))
                out.write(ipv4)
            }
            ipv6 != null -> {
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x04))
                out.write(ipv6)
            }
            else -> {
                val hostBytes = bare.toByteArray(Charsets.UTF_8)
                if (hostBytes.isEmpty() || hostBytes.size > 255) {
                    throw IllegalStateException(
                        "OpenVPN server name too long.",
                    )
                }
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03))
                out.write(hostBytes.size)
                out.write(hostBytes)
            }
        }
        out.write((remote.port ushr 8) and 0xFF)
        out.write(remote.port and 0xFF)
        out.flush()
        val reply = readExact(input, 4)
        if (reply[0] != 0x05.toByte()) {
            throw IllegalStateException(
                "SOCKS5 proxy did not answer.",
            )
        }
        if (reply[1] != 0x00.toByte()) {
            throw IllegalStateException(
                "SOCKS5 connect failed (code ${reply[1].toInt() and 0xFF}).",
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
    ): SSLSocket {
        // Injector-style SSL proxies present arbitrary certificates;
        // the OpenVPN layer inside still authenticates the server
        // by its CA, so the outer wrap accepts any cert (same as
        // HTTP Injector / DarkTunnel SSL mode).
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
            ) = Unit

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
            ) = Unit

            override fun getAcceptedIssuers(): Array<X509Certificate> =
                emptyArray()
        }
        // Invalid SNI, or empty SNI with only an IP target,
        // fails plainly before the handshake.
        val effectiveSni = OpenVpnConfig.requireSni(sni, host)
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        val tls = context.socketFactory.createSocket(
            plain, OpenVpnConfig.bareHost(host), plain.port, true,
        ) as SSLSocket
        val params = tls.sslParameters
        params.serverNames = listOf(SNIHostName(effectiveSni))
        tls.sslParameters = params
        tls.soTimeout = 20_000
        tls.startHandshake()
        tls.soTimeout = 0
        return tls
    }

    private fun splice(
        client: Socket,
        upstream: Socket,
        pendingDown: ByteArray,
    ) {
        val upThread = Thread({
            pump(client.inputStream, upstream.outputStream) { n ->
                bytesUp += n
            }
            closeQuietly(upstream)
        }, "ovpn-relay-up").apply { isDaemon = true }
        upThread.start()
        try {
            if (pendingDown.isNotEmpty()) {
                client.outputStream.write(pendingDown)
                client.outputStream.flush()
                bytesDown += pendingDown.size
            }
            pump(upstream.inputStream, client.outputStream) { n ->
                bytesDown += n
            }
        } finally {
            closeQuietly(client)
            closeQuietly(upstream)
        }
    }

    private fun pump(
        input: InputStream,
        output: OutputStream,
        onBytes: (Int) -> Unit,
    ) {
        val buffer = ByteArray(64 * 1024)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                output.flush()
                onBytes(read)
            }
        } catch (_: Exception) {
        }
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val TAG = "OpenVpnRelay"
    }
}
