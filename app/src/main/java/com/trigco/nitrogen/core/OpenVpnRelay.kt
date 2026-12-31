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
import java.net.SocketTimeoutException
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
) {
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
            profile.ovpnProxyHost.trim(), remote.host,
        )) {
            if (host.isNotEmpty()) {
                try {
                    resolved[host] = InetAddress.getByName(host)
                } catch (_: Exception) {
                }
            }
        }
        val socket = ServerSocket()
        socket.reuseAddress = true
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
                lastError = e.message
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

    /** Protected upstream socket with the mode handshake done. */
    private fun dialUpstream(): Upstream {
        val proxyHost = profile.ovpnProxyHost.trim()
        val proxyPort = profile.ovpnProxyPort
        return when (profile.ovpnMode) {
            OvpnMode.HTTP_PROXY -> {
                requireProxy(proxyHost, proxyPort)
                val socket = protectedSocket(proxyHost, proxyPort)
                try {
                    Upstream(
                        socket,
                        httpHandshake(socket, proxyHost, proxyPort),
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
                    socksHandshake(socket)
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
        val socket = Socket()
        socket.tcpNoDelay = true
        // Protect BEFORE connect so the socket bypasses our own TUN.
        if (!vpnService.protect(socket)) {
            Log.w(TAG, "protect() returned false for $host:$port")
        }
        val address = resolved[host]
        val target = if (address != null) {
            InetSocketAddress(address, port)
        } else {
            InetSocketAddress(host, port)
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

    /** Returns bytes read past the proxy response (OpenVPN data). */
    private fun httpHandshake(
        socket: Socket,
        proxyHost: String,
        proxyPort: Int,
    ): ByteArray {
        val out = socket.outputStream
        val payload = profile.ovpnPayload
        if (payload.isBlank()) {
            val auth = if (profile.ovpnProxyUsername.isNotEmpty()) {
                val token = Base64.encodeToString(
                    ("${profile.ovpnProxyUsername}:" +
                        profile.ovpnProxyPassword)
                        .toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP,
                )
                "Proxy-Authorization: Basic $token\r\n"
            } else {
                ""
            }
            val request = "CONNECT ${remote.host}:${remote.port} " +
                "HTTP/1.1\r\nHost: ${remote.host}:${remote.port}\r\n" +
                auth + "Proxy-Connection: Keep-Alive\r\n\r\n"
            out.write(request.toByteArray(Charsets.ISO_8859_1))
            out.flush()
            return readHttpResponse(socket, expectHttp = true)
        }
        var expanded = OpenVpnConfig.expandPayload(
            payload, remote, proxyHost, proxyPort,
            profile.ovpnSni.trim(),
        )
        val looksHttpEarly = expanded.trimStart().let {
            it.startsWith("CONNECT ") || it.startsWith("GET ") ||
                it.startsWith("POST ") || it.startsWith("HEAD ")
        }
        if (looksHttpEarly) {
            if (profile.ovpnProxyUsername.isNotEmpty() &&
                !expanded.contains("Proxy-Authorization", true)
            ) {
                val token = Base64.encodeToString(
                    ("${profile.ovpnProxyUsername}:" +
                        profile.ovpnProxyPassword)
                        .toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP,
                )
                expanded = expanded.replaceFirst(
                    "\r\n", "\r\nProxy-Authorization: Basic $token",
                )
            }
            if (!expanded.contains("\r\n\r\n") &&
                !expanded.contains("\n\n")
            ) {
                expanded += "\r\n\r\n"
            }
        }
        sendPayload(out, expanded)
        val looksHttp = expanded.trimStart().let {
            it.startsWith("CONNECT ") || it.startsWith("GET ") ||
                it.startsWith("POST ") || it.startsWith("HEAD ") ||
                it.startsWith("PUT ") || it.startsWith("OPTIONS ")
        }
        // Raw payload: splice immediately, server speaks OpenVPN next.
        return if (looksHttp) {
            readHttpResponse(socket, expectHttp = false)
        } else {
            ByteArray(0)
        }
    }

    /**
     * Read response headers to the blank line. Accepts 200/101;
     * anything else is surfaced with the status line. When
     * [expectHttp] is false (custom payload), a server that sends
     * no HTTP response — or sends OpenVPN bytes directly — is
     * spliced instead of failing: those bytes are returned as
     * pending downstream data.
     */
    private fun readHttpResponse(
        socket: Socket,
        expectHttp: Boolean,
    ): ByteArray {
        socket.soTimeout = if (expectHttp) 20_000 else 8_000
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
                        "Proxy closed the connection without answering.",
                    )
                }
                total += read
                if (!expectHttp && total >= 5 &&
                    !String(
                        buffer, 0, 5, Charsets.ISO_8859_1,
                    ).startsWith("HTTP/")
                ) {
                    // Not an HTTP response: OpenVPN data already.
                    socket.soTimeout = 0
                    return buffer.copyOfRange(0, total)
                }
                headerEnd = indexOfHeaderEnd(buffer, total)
            }
        } catch (_: SocketTimeoutException) {
            socket.soTimeout = 0
            if (!expectHttp && total == 0) {
                // Payload-only server: splice and let OpenVPN speak.
                return ByteArray(0)
            }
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
            throw IllegalStateException(
                "Proxy refused: $statusLine",
            )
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

    private fun socksHandshake(socket: Socket) {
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
        val ipParts = remote.host.split(".")
            .map { it.toIntOrNull() }
        if (ipParts.size == 4 && ipParts.all { it != null && it in 0..255 }) {
            out.write(byteArrayOf(0x05, 0x01, 0x00, 0x01))
            ipParts.forEach { out.write(it!!) }
        } else {
            val hostBytes = remote.host.toByteArray(Charsets.UTF_8)
            if (hostBytes.size > 255) {
                throw IllegalStateException("OpenVPN server name too long.")
            }
            out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03))
            out.write(hostBytes.size)
            out.write(hostBytes)
        }
        out.write((remote.port ushr 8) and 0xFF)
        out.write(remote.port and 0xFF)
        out.flush()
        val reply = readExact(input, 4)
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
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        val tls = context.socketFactory.createSocket(
            plain, host, plain.port, true,
        ) as SSLSocket
        val params = tls.sslParameters
        if (sni.isNotEmpty()) {
            params.serverNames = listOf(SNIHostName(sni))
        }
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
        val buffer = ByteArray(32 * 1024)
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
