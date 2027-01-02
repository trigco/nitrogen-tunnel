package com.trigco.nitrogen.core

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hotspot share (v0.8.16), honest best-effort.
 *
 * Android tethering deliberately bypasses the VPN: hotspot clients
 * get the carrier/Wi-Fi uplink directly, never the TUN. There is no
 * public API to change that. The two workable routes are:
 *
 *  1. Proxy mode (no root): a SOCKS5 + HTTP CONNECT proxy bound to
 *     the hotspot interface address. DNS profiles forward through
 *     the tunnel's own SOCKS endpoint (127.0.0.1:1080); OpenVPN
 *     profiles bind each proxy socket to the VPN network so it
 *     routes through the TUN (the app itself is disallowed from
 *     the VPN, so an unbound socket would bypass it). Clients must
 *     set the proxy themselves (Wi-Fi manual proxy for HTTP
 *     CONNECT, or a SOCKS5 setting inside apps like Telegram).
 *     If the tunnel is down the upstream simply refuses — traffic
 *     never falls back to a direct connection.
 *  2. Root mode (optional, explicit tap only): iptables NAT rules
 *     forwarding the tethered subnet into the TUN interface, fully
 *     reversible from the same screen.
 */

/** One detected hotspot/tethering interface. */
data class HotspotInterface(
    val name: String,
    val address: Inet4Address,
    val prefixLength: Int,
) {
    val subnetCidr: String get() = "${networkAddress()}/$prefixLength"

    fun networkAddress(): String {
        val ip = address.address
        val mask = if (prefixLength == 0) 0 else
            (-1 shl (32 - prefixLength))
        val value = ((ip[0].toInt() and 0xFF) shl 24) or
            ((ip[1].toInt() and 0xFF) shl 16) or
            ((ip[2].toInt() and 0xFF) shl 8) or
            (ip[3].toInt() and 0xFF)
        val network = value and mask
        return listOf(24, 16, 8, 0).joinToString(".") {
            ((network ushr it) and 0xFF).toString()
        }
    }

    fun contains(candidate: InetAddress): Boolean {
        if (candidate !is Inet4Address) return false
        val mask = if (prefixLength == 0) 0 else
            (-1 shl (32 - prefixLength))
        fun value(addr: Inet4Address): Int {
            val b = addr.address
            return ((b[0].toInt() and 0xFF) shl 24) or
                ((b[1].toInt() and 0xFF) shl 16) or
                ((b[2].toInt() and 0xFF) shl 8) or
                (b[3].toInt() and 0xFF)
        }
        return (value(address) and mask) == (value(candidate) and mask)
    }
}

object HotspotDetector {

    /**
     * Score a candidate interface/address as a hotspot gateway.
     * Name is the strongest signal (ap0/swlan0/wlan1/softap...),
     * then known tethering subnets (192.168.43.0/24 legacy Android,
     * 172.20.10.0/28 iPhone-style, 192.168.137.0/24 Windows-style),
     * then a gateway-like .1 address. A plain Wi-Fi client
     * interface (wlan0 on 192.168.1.x) scores below the threshold.
     * Pure function, host-unit-testable.
     */
    fun scoreInterface(name: String, ip: String): Int {
        val lower = name.lowercase()
        var score = 0
        when {
            lower.startsWith("ap") && lower.removePrefix("ap")
                .all { it.isDigit() } -> score += 60
            lower.startsWith("swlan") -> score += 60
            lower.contains("softap") -> score += 60
            lower.startsWith("wlan") && lower != "wlan0" -> score += 45
            lower.startsWith("rndis") || lower.startsWith("usb") ->
                score += 40
            lower.contains("tether") -> score += 45
            lower == "wlan0" -> score += 5
            else -> return 0
        }
        when {
            ip.startsWith("192.168.43.") -> score += 30
            ip.startsWith("172.20.10.") -> score += 25
            ip.startsWith("192.168.137.") -> score += 20
            ip.startsWith("192.168.49.") -> score += 20
        }
        if (ip.endsWith(".1")) score += 10
        return score
    }

    const val MIN_SCORE = 40

    /** Best hotspot interface, or null when no hotspot is up. */
    fun detect(): HotspotInterface? = detectAll().firstOrNull()

    /** All plausible hotspot interfaces, best first. */
    fun detectAll(): List<HotspotInterface> {
        val found = mutableListOf<Pair<Int, HotspotInterface>>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
                ?: return emptyList()
            for (iface in Collections.list(interfaces)) {
                try {
                    if (!iface.isUp || iface.isLoopback) continue
                    for (addr in iface.interfaceAddresses) {
                        val ip = addr.address as? Inet4Address
                            ?: continue
                        if (ip.isLoopbackAddress || ip.isLinkLocalAddress) {
                            continue
                        }
                        val score = scoreInterface(
                            iface.name, ip.hostAddress ?: continue,
                        )
                        if (score >= MIN_SCORE) {
                            found += score to HotspotInterface(
                                name = iface.name,
                                address = ip,
                                prefixLength = addr.networkPrefixLength
                                    .toInt().coerceIn(0, 32),
                            )
                        }
                    }
                } catch (_: Exception) {
                    // One odd interface must not hide the rest.
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return found.sortedByDescending { it.first }.map { it.second }
    }

    /** TUN interface name while the VPN is up (root mode), or null. */
    fun detectTunInterface(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
                ?: return null
            for (iface in Collections.list(interfaces)) {
                try {
                    if (!iface.isUp) continue
                    if (!iface.name.lowercase().startsWith("tun")) continue
                    // Any profile's TUN: DNS uses 10.10.10.2,
                    // OpenVPN gets a server-assigned address.
                    val hasAddress =
                        iface.interfaceAddresses.isNotEmpty()
                    if (hasAddress) return iface.name
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        return null
    }
}

data class HotspotProxyState(
    val running: Boolean = false,
    val bindAddress: String = "",
    val port: Int = HotspotProxy.DEFAULT_PORT,
    val interfaceName: String = "",
    val activeClients: Int = 0,
    val totalClients: Long = 0,
    val bytesUp: Long = 0,
    val bytesDown: Long = 0,
    val lastError: String = "",
    /** True when forwarding via the OpenVPN TUN (VPN-network
     *  bound sockets) instead of the DNS engine SOCKS. */
    val viaVpn: Boolean = false,
) {
    val endpoint: String get() = "$bindAddress:$port"
}

/**
 * SOCKS5 (no-auth, CONNECT, IPv4/domain/IPv6) + HTTP CONNECT /
 * absolute-form proxy on one port, forwarding through an upstream
 * SOCKS5 endpoint (the tunnel). Concurrent clients on a cached
 * thread pool; every socket is tracked so stop() tears all of
 * them down. Only clients inside [allowedSubnet] are served.
 */
class Socks5ProxyServer(
    private val upstreamHost: String = "127.0.0.1",
    private val upstreamPort: Int = 1080,
    private val allowedSubnet: HotspotInterface? = null,
    private val onStateChanged: () -> Unit = {},
    /**
     * OpenVPN mode: when non-null, each upstream connection is a
     * direct socket bound to the current VPN network (routes
     * through the TUN) instead of the DNS engine's SOCKS. Null
     * network (tunnel down) fails closed — never direct.
     */
    private val vpnNetworkProvider: (() -> android.net.Network?)? =
        null,
) {
    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    var running: Boolean = false
        private set

    val activeClients = AtomicInteger(0)
    val totalClients = AtomicLong(0)
    val bytesUp = AtomicLong(0)
    val bytesDown = AtomicLong(0)

    private val clientSockets: MutableSet<Socket> =
        ConcurrentHashMap.newKeySet()
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "nitrogen-hotspot-proxy").apply {
            isDaemon = true
        }
    }

    /** Actual bound port (useful when started with port 0). */
    val boundPort: Int get() = serverSocket?.localPort ?: -1

    /** Bind and start accepting. Throws IOException on bind failure. */
    fun start(bindAddress: InetAddress, port: Int) {
        check(!running) { "Proxy already running" }
        val socket = ServerSocket()
        socket.reuseAddress = true
        socket.receiveBufferSize = 512 * 1024
        socket.bind(InetSocketAddress(bindAddress, port), 64)
        serverSocket = socket
        running = true
        executor.execute {
            while (running) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                executor.execute { handleClient(client) }
            }
        }
    }

    fun stop() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        for (socket in clientSockets) {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
        clientSockets.clear()
        onStateChanged()
    }

    private fun handleClient(client: Socket) {
        clientSockets += client
        activeClients.incrementAndGet()
        totalClients.incrementAndGet()
        onStateChanged()
        try {
            val remote = client.inetAddress
            if (allowedSubnet != null &&
                (remote == null || !allowedSubnet.contains(remote))
            ) {
                return
            }
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            client.tcpNoDelay = true
            client.receiveBufferSize = 512 * 1024
            client.sendBufferSize = 512 * 1024
            val input = PushbackInputStream(
                BufferedInputStream(client.getInputStream()), 1,
            )
            val first = input.read()
            if (first < 0) return
            input.unread(first)
            if (first == SOCKS_VERSION) {
                handleSocks(client, input)
            } else {
                handleHttp(client, input)
            }
        } catch (_: Exception) {
            // Client/upstream went away; nothing actionable.
        } finally {
            clientSockets -= client
            activeClients.decrementAndGet()
            try {
                client.close()
            } catch (_: Exception) {
            }
            onStateChanged()
        }
    }

    // ---- SOCKS5 ----------------------------------------------------

    private fun handleSocks(client: Socket, input: InputStream) {
        val output = client.getOutputStream()
        val greeting = readFully(input, 2)
        if (greeting[0].toInt() != SOCKS_VERSION) return
        val methods = readFully(input, greeting[1].toInt() and 0xFF)
        if (methods.none { it.toInt() == 0 }) {
            output.write(byteArrayOf(0x05, 0xFF.toByte()))
            output.flush()
            return
        }
        output.write(byteArrayOf(0x05, 0x00))
        output.flush()

        val header = readFully(input, 4)
        if (header[0].toInt() != SOCKS_VERSION) return
        val command = header[1].toInt() and 0xFF
        val addressType = header[3].toInt() and 0xFF
        val (host, rawAddress) = readAddress(input, addressType)
            ?: run {
                writeSocksReply(output, 0x08) // address type not supported
                return
            }
        val portBytes = readFully(input, 2)
        val port = ((portBytes[0].toInt() and 0xFF) shl 8) or
            (portBytes[1].toInt() and 0xFF)
        if (command != 0x01) { // CONNECT only; no BIND/UDP ASSOCIATE
            writeSocksReply(output, 0x07) // command not supported
            return
        }
        val upstream = try {
            connectUpstream(addressType, rawAddress, port)
        } catch (_: Exception) {
            writeSocksReply(output, 0x05) // connection refused
            return
        }
        writeSocksReply(output, 0x00)
        relay(client, input, upstream)
    }

    private fun writeSocksReply(output: OutputStream, reply: Int) {
        // VER REP RSV ATYP(IPv4) BND.ADDR(0.0.0.0) BND.PORT(0)
        output.write(
            byteArrayOf(
                0x05, reply.toByte(), 0x00, 0x01,
                0, 0, 0, 0, 0, 0,
            ),
        )
        output.flush()
    }

    /** Returns display host + raw address bytes for the upstream request. */
    private fun readAddress(
        input: InputStream,
        addressType: Int,
    ): Pair<String, ByteArray>? = when (addressType) {
        0x01 -> {
            val bytes = readFully(input, 4)
            InetAddress.getByAddress(bytes).hostAddress to bytes
        }
        0x03 -> {
            val length = readFully(input, 1)[0].toInt() and 0xFF
            val bytes = readFully(input, length)
            String(bytes, Charsets.UTF_8) to
                (byteArrayOf(length.toByte()) + bytes)
        }
        0x04 -> {
            val bytes = readFully(input, 16)
            InetAddress.getByAddress(bytes).hostAddress to bytes
        }
        else -> null
    }

    // ---- HTTP CONNECT / absolute-form ------------------------------

    private fun handleHttp(client: Socket, input: InputStream) {
        val output = client.getOutputStream()
        val headerBytes = readHttpHeader(input) ?: return
        val headerText = String(headerBytes, Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull() ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val method = parts[0].uppercase()
        val target = parts[1]

        if (method == "CONNECT") {
            val (host, port) = parseAuthority(target, 443) ?: run {
                writeHttpError(output, 400, "Bad Request")
                return
            }
            val upstream = try {
                connectUpstreamHost(host, port)
            } catch (_: Exception) {
                writeHttpError(output, 502, "Bad Gateway")
                return
            }
            output.write(
                "HTTP/1.1 200 Connection Established\r\n\r\n"
                    .toByteArray(Charsets.ISO_8859_1),
            )
            output.flush()
            relay(client, input, upstream)
            return
        }

        // Absolute-form plain HTTP: GET http://host[:port]/path ...
        val uri = try {
            java.net.URI(target)
        } catch (_: Exception) {
            null
        }
        if (uri == null || uri.host == null ||
            !(uri.scheme.equals("http", ignoreCase = true))
        ) {
            writeHttpError(output, 405, "Method Not Allowed")
            return
        }
        val port = if (uri.port > 0) uri.port else 80
        val upstream = try {
            connectUpstreamHost(uri.host, port)
        } catch (_: Exception) {
            writeHttpError(output, 502, "Bad Gateway")
            return
        }
        val path = buildString {
            append(uri.rawPath.ifEmpty { "/" })
            if (uri.rawQuery != null) append("?").append(uri.rawQuery)
        }
        val rewritten = buildString {
            append(method).append(' ').append(path).append(' ')
                .append(parts.getOrElse(2) { "HTTP/1.1" }).append("\r\n")
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                val lower = line.lowercase()
                if (lower.startsWith("proxy-connection:") ||
                    lower.startsWith("proxy-authorization:")
                ) {
                    continue
                }
                append(line).append("\r\n")
            }
            append("\r\n")
        }
        val upstreamOut = upstream.getOutputStream()
        val requestBytes = rewritten.toByteArray(Charsets.ISO_8859_1)
        upstreamOut.write(requestBytes)
        upstreamOut.flush()
        bytesUp.addAndGet(requestBytes.size.toLong())
        relay(client, input, upstream)
    }

    private fun readHttpHeader(input: InputStream): ByteArray? {
        val buffer = ByteArrayOutputStream()
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (buffer.size() < MAX_HTTP_HEADER_BYTES) {
            val byte = input.read()
            if (byte < 0) return null
            buffer.write(byte)
            matched = if (byte.toByte() == terminator[matched]) {
                matched + 1
            } else if (byte == 13) {
                1
            } else {
                0
            }
            if (matched == terminator.size) return buffer.toByteArray()
        }
        return null
    }

    private fun parseAuthority(
        authority: String,
        defaultPort: Int,
    ): Pair<String, Int>? {
        val trimmed = authority.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("[")) { // [IPv6]:port
            val end = trimmed.indexOf(']')
            if (end < 0) return null
            val host = trimmed.substring(1, end)
            val port = trimmed.substring(end + 1)
                .removePrefix(":").toIntOrNull() ?: defaultPort
            return host to port
        }
        val colon = trimmed.lastIndexOf(':')
        return if (colon > 0) {
            val port = trimmed.substring(colon + 1).toIntOrNull()
                ?: return null
            trimmed.substring(0, colon) to port
        } else {
            trimmed to defaultPort
        }
    }

    private fun writeHttpError(output: OutputStream, code: Int, text: String) {
        try {
            output.write(
                "HTTP/1.1 $code $text\r\nContent-Length: 0\r\n\r\n"
                    .toByteArray(Charsets.ISO_8859_1),
            )
            output.flush()
        } catch (_: Exception) {
        }
    }

    // ---- Upstream (tunnel SOCKS) + relay ---------------------------

    private fun connectUpstreamHost(host: String, port: Int): Socket {
        if (vpnNetworkProvider != null) {
            return connectViaVpn(host, port)
        }
        val ip = try {
            InetAddress.getByName(host)
        } catch (_: Exception) {
            null
        }
        return when {
            ip is Inet4Address -> connectUpstream(0x01, ip.address, port)
            ip is Inet6Address -> connectUpstream(0x04, ip.address, port)
            else -> {
                // Domain: let the tunnel resolve it (no local DNS leak).
                val bytes = host.toByteArray(Charsets.UTF_8)
                connectUpstream(
                    0x03, byteArrayOf(bytes.size.toByte()) + bytes, port,
                )
            }
        }
    }

    /** Direct socket bound to the VPN network (OpenVPN TUN). */
    private fun connectViaVpn(host: String, port: Int): Socket {
        val network = vpnNetworkProvider?.invoke()
            ?: throw IOException("VPN tunnel is not up")
        // Resolve through the VPN network's DNS (no carrier leak);
        // IP literals pass through unchanged.
        val address = network.getAllByName(host).firstOrNull()
            ?: throw IOException("Could not resolve $host")
        val socket = Socket()
        socket.receiveBufferSize = 512 * 1024
        socket.sendBufferSize = 512 * 1024
        clientSockets += socket
        try {
            network.bindSocket(socket)
            socket.connect(
                InetSocketAddress(address, port),
                HANDSHAKE_TIMEOUT_MS,
            )
            socket.tcpNoDelay = true
            return socket
        } catch (e: Exception) {
            clientSockets -= socket
            try {
                socket.close()
            } catch (_: Exception) {
            }
            throw e
        }
    }

    private fun connectUpstream(
        addressType: Int,
        rawAddress: ByteArray,
        port: Int,
    ): Socket {
        if (vpnNetworkProvider != null) {
            val host = when (addressType) {
                0x01, 0x04 ->
                    InetAddress.getByAddress(rawAddress).hostAddress
                0x03 -> String(
                    rawAddress.copyOfRange(1, rawAddress.size),
                    Charsets.UTF_8,
                )
                else -> throw IOException("Bad address type")
            }
            return connectViaVpn(host, port)
        }
        val upstream = Socket()
        upstream.receiveBufferSize = 512 * 1024
        upstream.sendBufferSize = 512 * 1024
        clientSockets += upstream
        try {
            upstream.connect(
                InetSocketAddress(upstreamHost, upstreamPort),
                HANDSHAKE_TIMEOUT_MS,
            )
            upstream.soTimeout = HANDSHAKE_TIMEOUT_MS
            upstream.tcpNoDelay = true
            val out = upstream.getOutputStream()
            val input = BufferedInputStream(upstream.getInputStream())
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()
            val greeting = readFully(input, 2)
            if (greeting[0].toInt() != 0x05 || greeting[1].toInt() != 0x00) {
                throw IOException("Upstream SOCKS refused no-auth")
            }
            val request = ByteArrayOutputStream().apply {
                write(byteArrayOf(0x05, 0x01, 0x00, addressType.toByte()))
                write(rawAddress)
                write((port ushr 8) and 0xFF)
                write(port and 0xFF)
            }
            out.write(request.toByteArray())
            out.flush()
            val reply = readFully(input, 4)
            if (reply[1].toInt() != 0x00) {
                throw IOException("Upstream SOCKS connect failed")
            }
            // Skip BND.ADDR + BND.PORT.
            when (reply[3].toInt() and 0xFF) {
                0x01 -> readFully(input, 4 + 2)
                0x03 -> {
                    val length = readFully(input, 1)[0].toInt() and 0xFF
                    readFully(input, length + 2)
                }
                0x04 -> readFully(input, 16 + 2)
                else -> throw IOException("Upstream SOCKS bad reply")
            }
            upstream.soTimeout = 0
            // Relay reads from this buffered stream so bytes already
            // buffered past the reply are not lost; stash it on the
            // socket via a wrapper map keyed by identity.
            upstreamInputs[upstream] = input
            return upstream
        } catch (e: Exception) {
            clientSockets -= upstream
            try {
                upstream.close()
            } catch (_: Exception) {
            }
            throw e
        }
    }

    private val upstreamInputs =
        ConcurrentHashMap<Socket, BufferedInputStream>()

    private fun relay(client: Socket, clientInput: InputStream, upstream: Socket) {
        client.soTimeout = 0
        val upstreamInput = upstreamInputs.remove(upstream)
            ?: BufferedInputStream(upstream.getInputStream())
        val clientOutput = client.getOutputStream()
        val upstreamOutput = upstream.getOutputStream()

        val upThread = Thread {
            pump(clientInput, upstreamOutput, bytesUp)
            try {
                upstream.shutdownOutput()
            } catch (_: Exception) {
            }
        }
        upThread.isDaemon = true
        upThread.start()
        pump(upstreamInput, clientOutput, bytesDown)
        try {
            client.shutdownOutput()
        } catch (_: Exception) {
        }
        try {
            upstream.close()
        } catch (_: Exception) {
        }
        clientSockets -= upstream
        upThread.join(2_000)
    }

    private fun pump(input: InputStream, output: OutputStream, counter: AtomicLong) {
        val buffer = ByteArray(64 * 1024)
        try {
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                output.flush()
                counter.addAndGet(read.toLong())
                onStateChanged()
            }
        } catch (_: Exception) {
            // Either side closed; relay teardown handles the rest.
        }
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(bytes, offset, count - offset)
            if (read < 0) throw EOFException("Unexpected end of stream")
            offset += read
        }
        return bytes
    }

    companion object {
        const val SOCKS_VERSION = 0x05
        const val HANDSHAKE_TIMEOUT_MS = 10_000
        const val MAX_HTTP_HEADER_BYTES = 16 * 1024
    }
}

/** Singleton hotspot proxy the UI starts/stops. */
object HotspotProxy {
    const val DEFAULT_PORT = 10808

    private val _state = MutableStateFlow(HotspotProxyState())
    val state: StateFlow<HotspotProxyState> = _state.asStateFlow()

    @Volatile
    private var server: Socks5ProxyServer? = null

    @Volatile
    private var boundInterface: HotspotInterface? = null

    @Volatile
    private var viaVpn: Boolean = false

    fun start(
        hotspot: HotspotInterface,
        port: Int = DEFAULT_PORT,
        vpnNetworkProvider: (() -> android.net.Network?)? = null,
    ): Result<Unit> {
        val wantVpn = vpnNetworkProvider != null
        if (server?.running == true && viaVpn == wantVpn) {
            return Result.success(Unit)
        }
        // Profile type switched while running: restart in the
        // right upstream mode instead of forwarding nowhere.
        if (server?.running == true) stop()
        viaVpn = wantVpn
        val created = Socks5ProxyServer(
            allowedSubnet = hotspot,
            onStateChanged = { publish() },
            vpnNetworkProvider = vpnNetworkProvider,
        )
        return try {
            created.start(hotspot.address, port)
            server = created
            boundInterface = hotspot
            publish(lastError = "")
            AppLog.add(
                "hotspot",
                "Proxy started on hotspot:$port " +
                    "(${hotspot.name})",
            )
            Result.success(Unit)
        } catch (e: Exception) {
            publish(lastError = e.message ?: "Could not start proxy")
            Result.failure(e)
        }
    }

    fun stop() {
        server?.stop()
        server = null
        boundInterface = null
        publish(lastError = "")
        AppLog.add("hotspot", "Proxy stopped")
    }

    @Volatile
    private var lastPublishMs: Long = 0L

    private fun publish(lastError: String? = null) {
        // Relay pumps report per chunk; cap UI state updates at 2/s
        // unless this is an explicit start/stop/error publish.
        val now = System.currentTimeMillis()
        if (lastError == null && now - lastPublishMs < 500) return
        lastPublishMs = now
        val current = server
        val hotspot = boundInterface
        _state.value = HotspotProxyState(
            running = current?.running == true,
            bindAddress = hotspot?.address?.hostAddress ?: "",
            port = DEFAULT_PORT,
            interfaceName = hotspot?.name ?: "",
            activeClients = current?.activeClients?.get() ?: 0,
            totalClients = current?.totalClients?.get() ?: 0,
            bytesUp = current?.bytesUp?.get() ?: 0,
            bytesDown = current?.bytesDown?.get() ?: 0,
            lastError = lastError ?: _state.value.lastError,
            viaVpn = viaVpn && current?.running == true,
        )
    }
}

/**
 * Optional root NAT routing. Detection is passive (su binary
 * presence only — never executes anything). Rules are applied and
 * removed ONLY from explicit UI taps, are tagged with an iptables
 * comment, checked with -C before -A, and deleted with the exact
 * inverse -D commands on cleanup.
 */
object RootNat {
    private val SU_PATHS = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su",
        "/su/bin/su", "/data/adb/magisk/magisk", "/system/bin/magisk",
    )

    /** Passive su detection; does not execute su (no prompt). */
    fun suDetected(): Boolean = SU_PATHS.any { path ->
        try {
            val file = java.io.File(path)
            file.exists() && file.canExecute()
        } catch (_: Exception) {
            false
        }
    }

    data class RootResult(val success: Boolean, val output: String)

    private fun validInterface(name: String): Boolean =
        name.matches(Regex("[A-Za-z0-9_.-]{1,16}"))

    private fun validCidr(cidr: String): Boolean {
        val parts = cidr.split("/")
        if (parts.size != 2) return false
        val prefix = parts[1].toIntOrNull() ?: return false
        if (prefix !in 0..32) return false
        val octets = parts[0].split(".")
        return octets.size == 4 && octets.all {
            (it.toIntOrNull() ?: -1) in 0..255
        }
    }

    /** iptables commands that route [hotspot] subnet into [tun]. */
    fun applyCommands(hotspot: HotspotInterface, tun: String): List<String> {
        require(validInterface(hotspot.name) && validInterface(tun))
        require(validCidr(hotspot.subnetCidr))
        val subnet = hotspot.subnetCidr
        val ap = hotspot.name
        val tag = "-m comment --comment nitrogen-hotspot"
        return listOf(
            "sysctl -w net.ipv4.ip_forward=1 || true",
            "iptables -w -t nat -C POSTROUTING -s $subnet -o $tun $tag " +
                "-j MASQUERADE 2>/dev/null || " +
                "iptables -w -t nat -A POSTROUTING -s $subnet -o $tun $tag " +
                "-j MASQUERADE",
            "iptables -w -C FORWARD -i $ap -o $tun $tag -j ACCEPT " +
                "2>/dev/null || " +
                "iptables -w -A FORWARD -i $ap -o $tun $tag -j ACCEPT",
            "iptables -w -C FORWARD -i $tun -o $ap " +
                "-m state --state RELATED,ESTABLISHED $tag -j ACCEPT " +
                "2>/dev/null || " +
                "iptables -w -A FORWARD -i $tun -o $ap " +
                "-m state --state RELATED,ESTABLISHED $tag -j ACCEPT",
        )
    }

    /** Exact inverse of [applyCommands] (ip_forward left as-is). */
    fun removeCommands(hotspot: HotspotInterface, tun: String): List<String> {
        require(validInterface(hotspot.name) && validInterface(tun))
        require(validCidr(hotspot.subnetCidr))
        val subnet = hotspot.subnetCidr
        val ap = hotspot.name
        val tag = "-m comment --comment nitrogen-hotspot"
        return listOf(
            "iptables -w -t nat -D POSTROUTING -s $subnet -o $tun $tag " +
                "-j MASQUERADE 2>/dev/null; true",
            "iptables -w -D FORWARD -i $ap -o $tun $tag -j ACCEPT " +
                "2>/dev/null; true",
            "iptables -w -D FORWARD -i $tun -o $ap " +
                "-m state --state RELATED,ESTABLISHED $tag -j ACCEPT " +
                "2>/dev/null; true",
        )
    }

    /**
     * Run [commands] via su. Call ONLY from an explicit user tap;
     * the system root prompt is the consent gate.
     */
    fun runAsRoot(commands: List<String>): RootResult {
        val script = commands.joinToString(" && ") + "; echo NITROGEN_DONE_$?"
        return try {
            val process = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(true)
                .start()
            val output = StringBuilder()
            val reader = Thread {
                try {
                    process.inputStream.bufferedReader().forEachLine {
                        synchronized(output) { output.appendLine(it) }
                    }
                } catch (_: Exception) {
                }
            }
            reader.isDaemon = true
            reader.start()
            val finished = process.waitFor(
                30, java.util.concurrent.TimeUnit.SECONDS,
            )
            if (!finished) {
                process.destroyForcibly()
                return RootResult(false, "Root command timed out")
            }
            reader.join(1_000)
            val text = synchronized(output) { output.toString() }.trim()
            RootResult(
                success = process.exitValue() == 0 &&
                    text.contains("NITROGEN_DONE_0"),
                output = text,
            )
        } catch (e: Exception) {
            RootResult(false, e.message ?: "su failed")
        }
    }
}
