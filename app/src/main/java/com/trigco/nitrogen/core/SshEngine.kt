package com.trigco.nitrogen.core

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.TunnelProfile
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * SSH tunnel engine (Kotlin + JSch mwiede fork, ~0.22 MB dex
 * compressed — see size note in the patch report).
 *
 * Data path reuses the proven one: TUN -> Go tun2socks ->
 * local SOCKS5 127.0.0.1:1080 (this engine) -> SSH
 * direct-tcpip channels. The Go DNS core is untouched; in
 * SlowDNS mode it additionally runs as the transport under
 * SSH (its SOCKS on 1081), started by the service.
 *
 * Speed: 8 MB channel window + 32 KB packets (JSch defaults
 * are far smaller and cap high-RTT links), TCP_NODELAY +
 * large socket buffers in the dialer, optional 2/4 parallel
 * SSH connections striping channels round-robin, keepalive
 * global requests every 15 s, reconnect with backoff while
 * the SOCKS/TUN stay up.
 *
 * UDP: udpgw channel when the profile sets a gateway port;
 * otherwise DNS (port 53) rides DNS-over-TCP through SSH
 * and other UDP is dropped inside the TUN — never leaked.
 *
 * OpenSSH + Dropbear: wide kex/host-key/cipher proposals
 * (curve25519, ecdh, DH group14/exchange; ed25519 via our
 * pure-Kotlin provider, ecdsa, rsa-sha2, legacy ssh-rsa for
 * old Dropbear), password + keyboard-interactive + key.
 * Secrets are never logged; stage names and byte counters
 * are.
 */
class SshEngine(
    private val profile: TunnelProfile,
    private val protect: ((Socket) -> Boolean)? = null,
    /** SlowDNS: dial SSH through this local SOCKS port (the
     *  Go DNS core). 0 = dial per profile mode. */
    private val transportSocksPort: Int = 0,
    private val onStatus: (TunnelStatus) -> Unit = {},
) {
    @Volatile
    private var running = false

    @Volatile
    var connectedSinceMs: Long = 0L
        private set

    /** Host-key fingerprint seen this session (TOFU pin UI). */
    @Volatile
    var seenFingerprint: String = ""
        private set

    val bytesUp = AtomicLong(0)
    val bytesDown = AtomicLong(0)

    private val sessions =
        Collections.synchronizedList(mutableListOf<Session>())
    private val roundRobin = AtomicInteger(0)
    private var socksServer: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var udpgw: UdpgwClient? = null
    private val udpgwFlows = UdpgwFlows()
    private val clientSockets: MutableSet<Socket> =
        Collections.synchronizedSet(mutableSetOf())
    private var reconnectAttempts = 0

    private val dialer = SshDialer(profile, protect)

    fun preResolve() = dialer.preResolve()

    /** Connect SSH + start local SOCKS. Blocking; IO thread.
     *  Throws with a plain message on failure — CONNECTED is
     *  only reported after real SSH auth succeeds. */
    fun start() {
        running = true
        registerEd25519()
        val count = SshConfig.connections(profile)
        var lastError: Exception? = null
        for (i in 0 until count) {
            try {
                sessions += connectSession(i)
            } catch (e: Throwable) {
                lastError = e as? Exception
                    ?: IllegalStateException(
                        "SSH failed: ${e.javaClass.simpleName}" +
                            (e.message?.let { ": $it" } ?: ""),
                    )
                if (sessions.isEmpty()) throw lastError
                AppLog.add(
                    "ssh",
                    "SSH connection ${i + 1}/$count failed, " +
                        "continuing with ${sessions.size}",
                )
            }
        }
        if (sessions.isEmpty()) {
            throw lastError
                ?: IllegalStateException("SSH connect failed")
        }
        startSocksServer()
        startUdp()
        connectedSinceMs = System.currentTimeMillis()
        reconnectAttempts = 0
        onStatus(
            TunnelStatus(
                TunnelState.CONNECTED,
                message = connectedMessage(),
            ),
        )
        AppLog.add(
            "ssh",
            "SSH connected (${SshConfig.modeLabel(profile.sshMode)}" +
                ", ${sessions.size} connection(s)" +
                (if (profile.sshUdpgwPort > 0) ", udpgw" else "") +
                ")",
        )
        startMonitor()
    }

    fun stop() {
        running = false
        connectedSinceMs = 0L
        try {
            udpgw?.stop()
        } catch (_: Exception) {
        }
        udpgw = null
        try {
            udpSocket?.close()
        } catch (_: Exception) {
        }
        udpSocket = null
        try {
            socksServer?.close()
        } catch (_: Exception) {
        }
        socksServer = null
        synchronized(clientSockets) {
            clientSockets.toList().forEach { closeQuietly(it) }
            clientSockets.clear()
        }
        synchronized(sessions) {
            sessions.forEach {
                try {
                    it.disconnect()
                } catch (_: Exception) {
                }
            }
            sessions.clear()
        }
    }

    private fun connectedMessage(): String =
        if (profile.locked) {
            "Connected · SSH · details hidden"
        } else {
            "Connected · SSH ${SshConfig.modeLabel(profile.sshMode)}" +
                " · ${profile.sshHost.trim()}:${profile.sshPort}"
        }

    private fun registerEd25519() {
        // Android has neither Java-15 Ed25519 nor BouncyCastle;
        // our pure-Kotlin provider fills both JSch slots.
        JSch.setConfig(
            "ssh-ed25519",
            NitrogenSignatureEd25519::class.java.name,
        )
        JSch.setConfig(
            "keypairgen.eddsa",
            NitrogenKeyPairGenEd25519::class.java.name,
        )
        JSch.setConfig(
            "keypairgen_fromprivate.eddsa",
            NitrogenKeyPairGenEd25519::class.java.name,
        )
        // mwiede jce.XDH throws "requires Java11+" on
        // Android; without this curve25519 kex can never
        // run on-device.
        JSch.setConfig(
            "xdh",
            NitrogenXdh::class.java.name,
        )
    }

    private fun connectSession(index: Int): Session {
        val started = System.currentTimeMillis()
        val jsch = JSch()
        if (profile.sshPrivateKey.isNotBlank()) {
            jsch.addIdentity(
                "nitrogen-ssh",
                profile.sshPrivateKey.toByteArray(Charsets.UTF_8),
                null,
                profile.sshKeyPassphrase
                    .takeIf { it.isNotEmpty() }
                    ?.toByteArray(Charsets.UTF_8),
            )
        }
        val session = jsch.getSession(
            profile.sshUsername.trim(),
            profile.sshHost.trim(),
            profile.sshPort,
        )
        if (profile.sshPassword.isNotEmpty()) {
            session.setPassword(profile.sshPassword)
        }
        session.userInfo = object : UserInfo, UIKeyboardInteractive {
            override fun getPassphrase(): String? =
                profile.sshKeyPassphrase.takeIf { it.isNotEmpty() }

            override fun getPassword(): String? =
                profile.sshPassword.takeIf { it.isNotEmpty() }

            override fun promptPassword(message: String?): Boolean =
                profile.sshPassword.isNotEmpty()

            override fun promptPassphrase(
                message: String?,
            ): Boolean = profile.sshKeyPassphrase.isNotEmpty()

            override fun promptYesNo(message: String?): Boolean =
                false

            override fun showMessage(message: String?) = Unit

            override fun promptKeyboardInteractive(
                destination: String?,
                name: String?,
                instruction: String?,
                prompt: Array<out String>?,
                echo: BooleanArray?,
            ): Array<String>? =
                if (profile.sshPassword.isEmpty()) {
                    null
                } else {
                    Array(prompt?.size ?: 1) {
                        profile.sshPassword
                    }
                }
        }
        session.setHostKeyRepository(hostKeyRepository())
        session.setConfig("StrictHostKeyChecking", "yes")
        session.setConfig(
            "PreferredAuthentications",
            if (profile.sshPrivateKey.isNotBlank()) {
                "publickey,password,keyboard-interactive"
            } else {
                // publickey-first with no identity wastes a
                // round trip and some Dropbear builds then
                // refuse password auth entirely.
                "password,keyboard-interactive"
            },
        )
        // Dropbear + OpenSSH compatibility proposals.
        session.setConfig(
            "kex",
            "curve25519-sha256,curve25519-sha256@libssh.org," +
                "ecdh-sha2-nistp256,ecdh-sha2-nistp384," +
                "ecdh-sha2-nistp521," +
                "diffie-hellman-group-exchange-sha256," +
                "diffie-hellman-group16-sha512," +
                "diffie-hellman-group18-sha512," +
                "diffie-hellman-group14-sha256," +
                "diffie-hellman-group14-sha1",
        )
        session.setConfig(
            "server_host_key",
            "ssh-ed25519,ecdsa-sha2-nistp256," +
                "ecdsa-sha2-nistp384,ecdsa-sha2-nistp521," +
                "rsa-sha2-512,rsa-sha2-256,ssh-rsa",
        )
        session.setConfig(
            "cipher.s2c",
            "aes256-gcm@openssh.com," +
                "aes128-gcm@openssh.com,aes256-ctr,aes192-ctr," +
                "aes128-ctr,aes256-cbc,aes128-cbc",
        )
        session.setConfig(
            "cipher.c2s",
            "aes256-gcm@openssh.com," +
                "aes128-gcm@openssh.com,aes256-ctr,aes192-ctr," +
                "aes128-ctr,aes256-cbc,aes128-cbc",
        )
        session.setConfig(
            "mac.s2c",
            "hmac-sha2-256-etm@openssh.com," +
                "hmac-sha2-512-etm@openssh.com,hmac-sha2-256," +
                "hmac-sha2-512,hmac-sha1",
        )
        session.setConfig(
            "mac.c2s",
            "hmac-sha2-256-etm@openssh.com," +
                "hmac-sha2-512-etm@openssh.com,hmac-sha2-256," +
                "hmac-sha2-512,hmac-sha1",
        )
        session.setConfig("max_input_buffer_size", "1048576")
        session.setConfig("compression.s2c", "none")
        session.setConfig("compression.c2s", "none")
        session.serverAliveInterval = 15_000
        session.serverAliveCountMax = 4
        session.timeout = 30_000
        session.setProxy(DialerProxy(index))
        onStatus(
            TunnelStatus(
                TunnelState.CONNECTING,
                message = if (profile.locked) {
                    "Connecting locked profile…"
                } else {
                    "Connecting SSH " +
                        SshConfig.modeLabel(profile.sshMode) + "…"
                },
            ),
        )
        CrashLog.stage("ssh auth start")
        session.connect(CONNECT_TIMEOUT_MS)
        CrashLog.stage("ssh auth ok")
        AppLog.add(
            "ssh",
            "SSH auth OK in " +
                "${System.currentTimeMillis() - started} ms",
        )
        return session
    }

    private fun hostKeyRepository(): HostKeyRepository =
        object : HostKeyRepository {
            override fun check(host: String?, key: ByteArray?): Int {
                if (key == null) return HostKeyRepository.OK
                seenFingerprint =
                    SshConfig.fingerprintSha256(key)
                val pinned = profile.sshHostKeyFingerprint
                if (pinned.isBlank()) {
                    // Trust on first use: the fingerprint is
                    // surfaced in Logs/UI so it can be pinned;
                    // locked profiles should carry a pin.
                    AppLog.add(
                        "ssh",
                        "Host key $seenFingerprint " +
                            "(not pinned in profile)",
                    )
                    return HostKeyRepository.OK
                }
                return if (
                    SshConfig.fingerprintMatches(pinned, key)
                ) {
                    HostKeyRepository.OK
                } else {
                    AppLog.add(
                        "ssh",
                        "Host key mismatch: profile pins a " +
                            "different key than $seenFingerprint",
                    )
                    HostKeyRepository.CHANGED
                }
            }

            override fun add(
                hostKey: HostKey?,
                ui: UserInfo?,
            ) = Unit

            // JSch passes null type/host into these (e.g.
            // getHostKey(host, null) before kex); Kotlin
            // non-null params made that an intrinsic-check
            // crash ("parameter type is null", v0.8.63).
            override fun remove(
                host: String?, type: String?,
            ) = Unit

            override fun remove(
                host: String?, type: String?, key: ByteArray?,
            ) = Unit

            override fun getKnownHostsRepositoryID(): String =
                "nitrogen-ssh"

            override fun getHostKey(): Array<HostKey> = emptyArray()

            override fun getHostKey(
                host: String?, type: String?,
            ): Array<HostKey> = emptyArray()
        }

    /** JSch Proxy backed by the mode dialer (or SlowDNS SOCKS). */
    private inner class DialerProxy(
        private val index: Int,
    ) : com.jcraft.jsch.Proxy {
        private var dialed: SshDialer.Dialed? = null

        override fun connect(
            socketFactory: SocketFactory?,
            host: String,
            port: Int,
            timeout: Int,
        ) {
            val started = System.currentTimeMillis()
            dialed = if (transportSocksPort > 0) {
                dialViaTransportSocks(host, port)
            } else {
                dialer.dial()
            }
            AppLog.add(
                "ssh",
                "Transport ${dialed!!.stage} ready in " +
                    "${System.currentTimeMillis() - started} ms" +
                    if (index > 0) " (conn ${index + 1})" else "",
            )
        }

        override fun getInputStream(): InputStream =
            dialed!!.input

        override fun getOutputStream(): OutputStream =
            dialed!!.output

        override fun getSocket(): Socket = dialed!!.socket

        override fun close() {
            dialed?.let { closeQuietly(it.socket) }
            dialed = null
        }
    }

    /** SlowDNS: SSH stream through the Go DNS core's SOCKS. */
    private fun dialViaTransportSocks(
        host: String,
        port: Int,
    ): SshDialer.Dialed {
        val socket = Socket()
        socket.tcpNoDelay = true
        socket.connect(
            InetSocketAddress("127.0.0.1", transportSocksPort),
            CONNECT_TIMEOUT_MS,
        )
        socket.soTimeout = CONNECT_TIMEOUT_MS
        val out = socket.outputStream
        val input = socket.inputStream
        out.write(byteArrayOf(0x05, 0x01, 0x00))
        out.flush()
        val greeting = readExact(input, 2)
        if (greeting[1] != 0x00.toByte()) {
            throw IllegalStateException(
                "DNS tunnel SOCKS refused connection",
            )
        }
        val hostBytes = host.toByteArray(Charsets.UTF_8)
        out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03))
        out.write(hostBytes.size)
        out.write(hostBytes)
        out.write((port ushr 8) and 0xFF)
        out.write(port and 0xFF)
        out.flush()
        val reply = readExact(input, 4)
        if (reply[1] != 0x00.toByte()) {
            throw IllegalStateException(
                "DNS tunnel could not reach the SSH server " +
                    "(SlowDNS transport)",
            )
        }
        when (reply[3].toInt() and 0xFF) {
            0x01 -> readExact(input, 6)
            0x03 -> readExact(
                input, (readExact(input, 1)[0].toInt() and 0xFF) + 2,
            )
            0x04 -> readExact(input, 18)
            else -> throw IllegalStateException(
                "DNS tunnel SOCKS bad reply",
            )
        }
        socket.soTimeout = 0
        return SshDialer.Dialed(
            socket, input, out, "slowdns",
        )
    }

    // ---- local SOCKS5 (tun2socks + hotspot upstream) --------------
    private fun startSocksServer() {
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress("127.0.0.1", SOCKS_PORT))
        socksServer = server
        Thread({
            while (running) {
                val client = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                clientSockets += client
                Thread({ handleSocks(client) }, "ssh-socks").apply {
                    isDaemon = true
                    start()
                }
            }
        }, "ssh-socks-accept").apply {
            isDaemon = true
            start()
        }
    }

    private fun handleSocks(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.soTimeout = 30_000
            val input = client.inputStream
            val out = client.outputStream
            val greeting = readExact(input, 2)
            if (greeting[0] != 0x05.toByte()) return
            readExact(input, greeting[1].toInt() and 0xFF)
            out.write(byteArrayOf(0x05, 0x00))
            out.flush()
            val request = readExact(input, 4)
            val command = request[1].toInt() and 0xFF
            val addressType = request[3].toInt() and 0xFF
            val (host, address) = readSocksAddress(input, addressType)
            val portBytes = readExact(input, 2)
            val port = ((portBytes[0].toInt() and 0xFF) shl 8) or
                (portBytes[1].toInt() and 0xFF)
            when (command) {
                0x01 -> { // CONNECT
                    val channel = openChannel(host, port)
                    writeSocksReply(out, 0x00)
                    client.soTimeout = 0
                    splice(client, channel)
                }
                0x03 -> { // UDP ASSOCIATE
                    val udp = udpSocket
                    if (udp == null) {
                        writeSocksReply(out, 0x07)
                        return
                    }
                    writeSocksReply(
                        out, 0x00, udp.localPort,
                    )
                    // Hold the association until the client
                    // closes the TCP control connection.
                    client.soTimeout = 0
                    val sink = ByteArray(1024)
                    while (input.read(sink) >= 0) {
                        // discard; association lives on
                    }
                }
                else -> writeSocksReply(out, 0x07)
            }
            @Suppress("UNUSED_EXPRESSION")
            address
        } catch (_: Throwable) {
            // Per-connection failure; tunnel stays up.
        } finally {
            clientSockets -= client
            closeQuietly(client)
        }
    }

    private fun readSocksAddress(
        input: InputStream,
        type: Int,
    ): Pair<String, InetAddress?> = when (type) {
        0x01 -> {
            val bytes = readExact(input, 4)
            val address = InetAddress.getByAddress(bytes)
            address.hostAddress to address
        }
        0x03 -> {
            val len = readExact(input, 1)[0].toInt() and 0xFF
            String(readExact(input, len), Charsets.UTF_8) to null
        }
        0x04 -> {
            val bytes = readExact(input, 16)
            val address = InetAddress.getByAddress(bytes)
            address.hostAddress to address
        }
        else -> throw IllegalStateException("bad SOCKS address")
    }

    private fun writeSocksReply(
        out: OutputStream,
        code: Int,
        bindPort: Int = 0,
    ) {
        out.write(
            byteArrayOf(
                0x05, code.toByte(), 0x00, 0x01,
                127, 0, 0, 1,
                ((bindPort ushr 8) and 0xFF).toByte(),
                (bindPort and 0xFF).toByte(),
            ),
        )
        out.flush()
    }

    /** One open direct-tcpip channel with its byte streams:
     *  [input] reads downstream, [output] writes upstream.
     *  Both are obtained before connect() per JSch contract. */
    private class ChannelStreams(
        val channel: ChannelDirectTCPIP,
        val input: InputStream,
        val output: OutputStream,
    ) {
        fun close() {
            try {
                channel.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    /** Open a direct-tcpip channel on the next live session. */
    private fun openChannel(
        host: String,
        port: Int,
    ): ChannelStreams {
        val live = synchronized(sessions) {
            sessions.filter { it.isConnected }
        }
        if (live.isEmpty()) {
            throw IllegalStateException("SSH session is down")
        }
        val session = live[
            (roundRobin.getAndIncrement() and Int.MAX_VALUE) %
                live.size
            ]
        val channel = session.openChannel("direct-tcpip")
            as ChannelDirectTCPIP
        channel.setHost(host)
        channel.setPort(port)
        channel.setOrgIPAddress("127.0.0.1")
        channel.setOrgPort(0)
        // Window/packet tuning: JSch's small defaults cap a
        // single channel well below carrier speed on high-RTT
        // links; 8 MB window + 32 KB packets remove that cap.
        try {
            channel.setLocalWindowSizeMax(CHANNEL_WINDOW_BYTES)
            channel.setLocalPacketSize(CHANNEL_PACKET_BYTES)
        } catch (_: Exception) {
        }
        val input = channel.inputStream
        val output = channel.outputStream
        channel.connect(CHANNEL_TIMEOUT_MS)
        return ChannelStreams(channel, input, output)
    }

    private fun splice(client: Socket, streams: ChannelStreams) {
        val up = Thread({
            try {
                val buffer = ByteArray(32 * 1024)
                val input = client.inputStream
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    streams.output.write(buffer, 0, read)
                    streams.output.flush()
                    bytesUp.addAndGet(read.toLong())
                }
            } catch (_: Throwable) {
            } finally {
                streams.close()
                closeQuietly(client)
            }
        }, "ssh-chan-up").apply { isDaemon = true }
        up.start()
        try {
            val out = client.outputStream
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val read = streams.input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                out.flush()
                bytesDown.addAndGet(read.toLong())
            }
        } catch (_: Throwable) {
        } finally {
            streams.close()
            closeQuietly(client)
        }
    }

    // ---- UDP ---------------------------------------------------------
    private fun startUdp() {
        val udp = DatagramSocket(
            InetSocketAddress("127.0.0.1", 0),
        )
        udpSocket = udp
        if (profile.sshUdpgwPort > 0) {
            startUdpgw()
        }
        Thread({
            val buffer = ByteArray(65535)
            while (running) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    udp.receive(packet)
                } catch (_: Throwable) {
                    break
                }
                handleUdpDatagram(udp, packet)
            }
        }, "ssh-udp").apply {
            isDaemon = true
            start()
        }
    }

    private fun startUdpgw() {
        try {
            val streams = openChannel(
                "127.0.0.1", profile.sshUdpgwPort,
            )
            val client = UdpgwClient(
                input = streams.input,
                output = streams.output,
                onPacket = { connId, address, port, payload ->
                    val flow = udpgwFlows.byConnId(connId)
                    val clientAddress = flow?.clientAddress
                    val clientPort = flow?.clientPort ?: 0
                    val udp = udpSocket
                    if (clientAddress != null && clientPort > 0 &&
                        udp != null
                    ) {
                        val framed = socksUdpFrame(
                            address, port, payload,
                        )
                        try {
                            udp.send(
                                DatagramPacket(
                                    framed, framed.size,
                                    clientAddress, clientPort,
                                ),
                            )
                            bytesDown.addAndGet(
                                payload.size.toLong(),
                            )
                        } catch (_: Exception) {
                        }
                    }
                },
                onDead = {
                    AppLog.add(
                        "ssh",
                        "udpgw gateway closed; UDP falls back " +
                            "to DNS-over-TCP",
                    )
                    udpgw = null
                },
            )
            udpgw = client
            client.start()
            AppLog.add(
                "ssh",
                "udpgw gateway connected " +
                    "(server loopback:${profile.sshUdpgwPort})",
            )
        } catch (e: Exception) {
            AppLog.add(
                "ssh",
                "udpgw unavailable (${e.message}); UDP " +
                    "falls back to DNS-over-TCP",
            )
            udpgw = null
        }
    }

    private fun handleUdpDatagram(
        udp: DatagramSocket,
        packet: DatagramPacket,
    ) {
        try {
            val data = packet.data.copyOfRange(
                packet.offset, packet.offset + packet.length,
            )
            // SOCKS5 UDP header: RSV(2) FRAG(1) ATYP DST PORT
            if (data.size < 10 || data[2] != 0.toByte()) return
            val type = data[3].toInt() and 0xFF
            var offset = 4
            val destAddress: InetAddress
            val destHost: String
            when (type) {
                0x01 -> {
                    destAddress = InetAddress.getByAddress(
                        data.copyOfRange(offset, offset + 4),
                    )
                    destHost = destAddress.hostAddress
                    offset += 4
                }
                0x03 -> {
                    val len = data[offset].toInt() and 0xFF
                    offset += 1
                    destHost = String(
                        data.copyOfRange(offset, offset + len),
                        Charsets.UTF_8,
                    )
                    offset += len
                    destAddress = InetAddress.getByName(destHost)
                }
                0x04 -> {
                    destAddress = InetAddress.getByAddress(
                        data.copyOfRange(offset, offset + 16),
                    )
                    destHost = destAddress.hostAddress
                    offset += 16
                }
                else -> return
            }
            val destPort = ((data[offset].toInt() and 0xFF) shl 8) or
                (data[offset + 1].toInt() and 0xFF)
            offset += 2
            val payload = data.copyOfRange(offset, data.size)
            bytesUp.addAndGet(payload.size.toLong())
            val gateway = udpgw
            when {
                gateway != null -> {
                    val (flow, created) = udpgwFlows.flowFor(
                        packet.address, packet.port,
                        destAddress, destPort,
                    ) { gateway.newConnId() }
                    gateway.send(
                        flow.connId, destAddress, destPort,
                        payload, rebind = created,
                    )
                    udpgwFlows.prune()
                }
                destPort == 53 -> {
                    // DNS-over-TCP through SSH: no leak, real
                    // resolution even without udpgw.
                    Thread({
                        dnsOverTcp(
                            udp, packet.address, packet.port,
                            destHost, payload,
                        )
                    }, "ssh-dns-tcp").apply {
                        isDaemon = true
                        start()
                    }
                }
                else -> {
                    // Non-DNS UDP without udpgw: dropped inside
                    // the TUN, never sent outside the tunnel.
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun dnsOverTcp(
        udp: DatagramSocket,
        clientAddress: InetAddress,
        clientPort: Int,
        dnsHost: String,
        query: ByteArray,
    ) {
        try {
            val streams = openChannel(dnsHost, 53)
            streams.output.write((query.size ushr 8) and 0xFF)
            streams.output.write(query.size and 0xFF)
            streams.output.write(query)
            streams.output.flush()
            val input = streams.input
            val lengthBytes = readExact(input, 2)
            val length = ((lengthBytes[0].toInt() and 0xFF) shl 8) or
                (lengthBytes[1].toInt() and 0xFF)
            val response = readExact(input, length)
            streams.close()
            val framed = socksUdpFrame(
                InetAddress.getByName(dnsHost), 53, response,
            )
            udp.send(
                DatagramPacket(
                    framed, framed.size, clientAddress, clientPort,
                ),
            )
            bytesDown.addAndGet(response.size.toLong())
        } catch (_: Exception) {
        }
    }

    private fun socksUdpFrame(
        address: InetAddress,
        port: Int,
        payload: ByteArray,
    ): ByteArray {
        val ip = address.address
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0))
        out.write(if (ip.size == 16) 0x04 else 0x01)
        out.write(ip)
        out.write((port ushr 8) and 0xFF)
        out.write(port and 0xFF)
        out.write(payload)
        return out.toByteArray()
    }

    // ---- monitor / reconnect -----------------------------------------
    private fun startMonitor() {
        Thread({
            while (running) {
                try {
                    Thread.sleep(MONITOR_MS)
                } catch (_: InterruptedException) {
                    break
                }
                if (!running) break
                val live = synchronized(sessions) {
                    sessions.count { it.isConnected }
                }
                if (live > 0) {
                    reconnectAttempts = 0
                    continue
                }
                // All sessions dead: reconnect with backoff,
                // SOCKS/TUN stay up (apps stall, not leak).
                reconnectAttempts += 1
                if (reconnectAttempts > MAX_RECONNECTS) {
                    onStatus(
                        TunnelStatus(
                            TunnelState.ERROR,
                            message = "SSH connection lost and " +
                                "reconnect kept failing.",
                        ),
                    )
                    break
                }
                onStatus(
                    TunnelStatus(
                        TunnelState.CONNECTING,
                        message = "SSH connection lost, " +
                            "reconnecting " +
                            "(attempt $reconnectAttempts)…",
                    ),
                )
                try {
                    Thread.sleep(
                        minOf(
                            3_000L shl (reconnectAttempts - 1),
                            60_000L,
                        ),
                    )
                    if (!running) break
                    val session = connectSession(0)
                    synchronized(sessions) {
                        sessions.clear()
                        sessions += session
                    }
                    if (profile.sshUdpgwPort > 0 && udpgw == null) {
                        startUdpgw()
                    }
                    connectedSinceMs = System.currentTimeMillis()
                    onStatus(
                        TunnelStatus(
                            TunnelState.CONNECTED,
                            message = connectedMessage(),
                        ),
                    )
                } catch (e: Throwable) {
                    AppLog.add(
                        "ssh",
                        "SSH reconnect failed: ${e.message}",
                    )
                }
            }
        }, "ssh-monitor").apply {
            isDaemon = true
            start()
        }
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read < 0) {
                throw IllegalStateException("stream closed")
            }
            offset += read
        }
        return buffer
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val SOCKS_PORT = 1080
        const val CONNECT_TIMEOUT_MS = 30_000
        const val CHANNEL_TIMEOUT_MS = 20_000
        const val CHANNEL_WINDOW_BYTES = 8 * 1024 * 1024
        const val CHANNEL_PACKET_BYTES = 32 * 1024
        const val MONITOR_MS = 5_000L
        const val MAX_RECONNECTS = 10

        /** True for modes dialed by SshDialer (not SlowDNS). */
        fun usesDialer(profile: TunnelProfile): Boolean =
            profile.sshMode != SshMode.SLOWDNS

    }
}
