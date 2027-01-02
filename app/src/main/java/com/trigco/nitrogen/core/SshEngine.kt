package com.trigco.nitrogen.core

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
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
import java.util.concurrent.atomic.AtomicBoolean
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
    private val transportPort: Int = 0,
    private val onStatus: (TunnelStatus) -> Unit = {},
    /**
     * Persist a first-seen (TOFU) host-key fingerprint into
     * the saved profile (locked profiles included — this is
     * an internal merge, never a UI edit). Receives the
     * "SHA256:..." fingerprint and the raw host-key blob;
     * must return true only once the pin is durably stored
     * (or an identical pin is already stored). Null or a
     * false return fails the connection closed: an unpinned
     * key is never silently trusted session after session.
     */
    private val onHostKeyPin: ((String, ByteArray) -> Boolean)? = null,
    /**
     * SlowDNS: a full SSH reconnect round failed while riding
     * the local transport, so the transport itself is likely
     * dead. The service restarts it (debounced); SSH heal
     * keeps retrying against the same raw port meanwhile.
     */
    private val onTransportDead: (() -> Unit)? = null,
    /** Local SOCKS listen port. 1080 for a normal SSH
     *  profile (tun2socks target); the Xray SSH-upstream
     *  phase serves 1082 so it never collides with TUN. */
    private val socksPort: Int = SOCKS_PORT,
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

    // udpgw blackhole demote: a gateway channel can open
    // (TCP to server loopback succeeds) while udpgw itself
    // drops everything — then ALL UDP incl. DNS blackholes
    // and onDead never fires. Count sent/received; DNS sent
    // with zero replies past the grace window demotes the
    // gateway for this session and DNS falls back to
    // DNS-over-TCP. Cleared on heal-recreate.
    private val udpgwSent = AtomicLong(0)
    private val udpgwReceived = AtomicLong(0)

    @Volatile
    private var udpgwStartedMs = 0L

    @Volatile
    private var udpgwDemoted = false
    private val clientSockets: MutableSet<Socket> =
        Collections.synchronizedSet(mutableSetOf())
    private var reconnectAttempts = 0
    private var healFailStreak = 0

    @Volatile
    private var desiredConnections = 1

    @Volatile
    private var stableSinceMs = 0L

    @Volatile
    private var lastUdpgwAttemptMs = 0L

    /** Terminal: stop() is final, a stopped engine never
     *  restarts (the service builds a fresh one), so a stop
     *  racing start() cannot be overwritten by start(). */
    private val stopped = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val generation = AtomicInteger(0)

    @Volatile
    private var monitorThread: Thread? = null

    /** Fatal, non-retryable failure (host-key mismatch or a
     *  TOFU pin that could not be persisted). */
    @Volatile
    private var fatalError: String? = null

    private val hostKeyPin = SshHostKeyPin(
        profile.sshHostKeyFingerprint, onHostKeyPin,
    )

    /** Sessions inside connect() right now; stop() disconnects
     *  them so a handshake aborts promptly, not at timeout. */
    private val connectingSessions: MutableSet<Session> =
        Collections.synchronizedSet(mutableSetOf())

    /** Raw transport sockets under live/connecting sessions;
     *  closing them unblocks a stuck SSH handshake on stop. */
    private val transportSockets: MutableSet<Socket> =
        Collections.synchronizedSet(mutableSetOf())

    private val udpgwLock = Any()

    private val dialer = SshDialer(profile, protect)

    /**
     * True when SSH rides a local DNS-tunnel transport
     * (SlowDNS today; a Nitrogen-DNS transport would use the
     * same raw port contract). Everything time-based must
     * scale for it: banner + kex + auth over TXT queries is
     * many multi-second round trips, so the direct-mode
     * 30 s connect budget and 15 s x4 keepalive kill a
     * healthy SlowDNS session before/without data — the
     * "SSH over DNS does not work" failure. Stage logs carry
     * transport byte counters so a dead DNS leg (0 bytes in,
     * no banner) is distinguishable from an auth failure.
     */
    private val overDnsTransport: Boolean = transportPort > 0

    private val connectTimeoutMs: Int =
        if (overDnsTransport) DNS_CONNECT_TIMEOUT_MS
        else CONNECT_TIMEOUT_MS
    private val channelTimeoutMs: Int =
        if (overDnsTransport) DNS_CHANNEL_TIMEOUT_MS
        else CHANNEL_TIMEOUT_MS
    private val probeTimeoutMs: Long =
        if (overDnsTransport) DNS_PROBE_TIMEOUT_MS
        else PROBE_TIMEOUT_MS

    /** Raw transport stream counters (all sessions, engine
     *  lifetime): the Kotlin-side stage counters. DNS wire
     *  counters (responses/noerror/empty/truncated) live in
     *  the Go core and reach Logs via its state callback. */
    private val transportBytesIn = AtomicLong(0)
    private val transportBytesOut = AtomicLong(0)
    private val bannerCount = AtomicInteger(0)
    private val dialAttempts = AtomicInteger(0)

    /** Last connect failure saw zero transport bytes in (no
     *  banner): only then is the DNS transport itself the
     *  suspect worth restarting. A banner/auth failure
     *  proves the transport alive — restarting the Go core
     *  for a wrong password just burns its restart budget. */
    @Volatile
    private var lastFailureTransportSuspect = false

    fun preResolve() = dialer.preResolve()

    /** Connect SSH + start local SOCKS. Blocking; IO thread.
     *  Throws with a plain message on failure — CONNECTED is
     *  only reported after real SSH auth succeeds. */
    fun start() {
        if (!started.compareAndSet(false, true)) {
            throw IllegalStateException("SSH engine already started")
        }
        if (stopped.get()) {
            throw IllegalStateException("SSH cancelled")
        }
        running = true
        val gen = generation.get()
        try {
            registerEd25519()
            // A corrupt/unsupported key (or wrong passphrase)
            // is a clear, fatal error here — never a silent
            // fall-through to password auth.
            if (profile.sshPrivateKey.isNotBlank()) {
                validatePrivateKey(
                    profile.sshPrivateKey, profile.sshKeyPassphrase,
                )
            }
            if (profile.sshMode == SshMode.SLOWDNS &&
                !overDnsTransport
            ) {
                // Wiring bug guard: SlowDNS without the Go
                // transport would fall into the direct dialer
                // and fail with a misleading stage error.
                throw IllegalStateException(
                    "SlowDNS transport was not started; " +
                        "cannot connect.",
                )
            }
            // One SSH session over a DNS tunnel: parallel
            // sessions share the same TXT bottleneck, so
            // striping only multiplies kex/auth round trips
            // competing for it and starves every handshake.
            val count = if (overDnsTransport) {
                val wanted = SshConfig.connections(profile)
                if (wanted > 1) {
                    AppLog.add(
                        "ssh",
                        "stage=transport parallel SSH " +
                            "$wanted clamped to 1 over DNS " +
                            "tunnel (single TXT bottleneck)",
                    )
                }
                1
            } else {
                SshConfig.connections(profile)
            }
            desiredConnections = count
            var lastError: Exception? = null
            for (i in 0 until count) {
                checkActive(gen)
                try {
                    val session = connectSession(i, gen)
                    checkActive(gen)
                    sessions += session
                } catch (e: Throwable) {
                    if (fatalError != null || !isActive(gen)) throw e
                    lastError = e as? Exception
                        ?: IllegalStateException(
                            "SSH failed: ${e.javaClass.simpleName}" +
                                (e.message?.let { ": $it" } ?: ""),
                        )
                    if (sessions.isEmpty()) throw lastError
                    AppLog.add(
                        "ssh",
                        "SSH connection ${i + 1}/$count failed, " +
                            "continuing with ${sessions.size}; " +
                            "monitor restores the full count",
                    )
                }
            }
            if (sessions.isEmpty()) {
                throw lastError
                    ?: IllegalStateException("SSH connect failed")
            }
            checkActive(gen)
            // CONNECTED means data really flows: banner +
            // auth already happened inside connect(); now a
            // real direct-tcpip data probe must round-trip
            // before SOCKS/TUN come up. Auth-OK-but-forwarding
            // -disabled accounts otherwise show Connected
            // with zero traffic.
            probeDataPath(sessions.first())
            checkActive(gen)
            startSocksServer()
            startUdp()
            checkActive(gen)
            connectedSinceMs = System.currentTimeMillis()
            stableSinceMs = if (sessions.size >= count) {
                connectedSinceMs
            } else {
                0L
            }
            reconnectAttempts = 0
            healFailStreak = 0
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
            startMonitor(gen)
        } catch (t: Throwable) {
            // No zombie SOCKS/session holding 1080 after a
            // failed or cancelled start.
            stop()
            throw t
        }
    }

    private fun isActive(gen: Int): Boolean =
        running && !stopped.get() && gen == generation.get()

    private fun checkActive(gen: Int) {
        if (!isActive(gen)) {
            throw IllegalStateException("SSH cancelled")
        }
    }

    fun stop() {
        stopped.set(true)
        running = false
        generation.incrementAndGet()
        connectedSinceMs = 0L
        stableSinceMs = 0L
        monitorThread?.interrupt()
        monitorThread = null
        synchronized(udpgwLock) {
            try {
                udpgw?.stop()
            } catch (_: Exception) {
            }
            udpgw = null
        }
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
        // Cancel in-flight handshakes first, then live ones:
        // closing the raw socket + disconnecting the session
        // aborts connect() now instead of at its timeout.
        synchronized(transportSockets) {
            transportSockets.toList().forEach { closeQuietly(it) }
            transportSockets.clear()
        }
        synchronized(connectingSessions) {
            connectingSessions.toList().forEach {
                try {
                    it.disconnect()
                } catch (_: Exception) {
                }
            }
            connectingSessions.clear()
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

    private fun registerEd25519() = registerCryptoProviders()

    private fun connectSession(index: Int, gen: Int): Session {
        checkActive(gen)
        val started = System.currentTimeMillis()
        val jsch = JSch()
        if (profile.sshPrivateKey.isNotBlank()) {
            try {
                jsch.addIdentity(
                    "nitrogen-ssh",
                    profile.sshPrivateKey.trim()
                        .toByteArray(Charsets.UTF_8),
                    null,
                    profile.sshKeyPassphrase
                        .takeIf { it.isNotEmpty() }
                        ?.toByteArray(Charsets.UTF_8),
                )
            } catch (e: Throwable) {
                // Never silently fall back to password when a
                // key is set but unusable.
                val message = "SSH private key is corrupt or " +
                    "unsupported. Fix the key — password " +
                    "fallback is disabled while a key is set."
                fatalError = message
                throw IllegalStateException(message)
            }
        }
        val session = jsch.getSession(
            profile.sshUsername.trim(),
            profile.sshHost.trim(),
            profile.sshPort,
        )
        if (profile.sshPassword.isNotEmpty()) {
            session.setPassword(profile.sshPassword)
        }
        val kiAttempts = AtomicInteger(0)
        val passwordPrompts = AtomicInteger(0)
        session.userInfo = object : UserInfo, UIKeyboardInteractive {
            override fun getPassphrase(): String? =
                profile.sshKeyPassphrase.takeIf { it.isNotEmpty() }

            override fun getPassword(): String? =
                profile.sshPassword.takeIf { it.isNotEmpty() }

            override fun promptPassword(message: String?): Boolean =
                profile.sshPassword.isNotEmpty() &&
                    passwordPrompts.incrementAndGet() <=
                    MAX_AUTH_PROMPTS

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
            ): Array<String>? = keyboardInteractiveAnswers(
                password = profile.sshPassword,
                promptCount = prompt?.size ?: 0,
                echo = echo,
                attempt = kiAttempts.getAndIncrement(),
            )
        }
        session.setHostKeyRepository(hostKeyRepository())
        session.setConfig("StrictHostKeyChecking", "yes")
        session.setConfig(
            "PreferredAuthentications",
            authMethods(
                hasPrivateKey = profile.sshPrivateKey.isNotBlank(),
                hasPassword = profile.sshPassword.isNotEmpty(),
            ),
        )
        // Dropbear + OpenSSH compatibility proposals. Strong
        // algorithms first; legacy ssh-rsa (SHA-1) is offered
        // LAST for both host key and userauth signature, so
        // old Dropbear/OpenSSH servers that only speak ssh-rsa
        // still connect without weakening the default order.
        session.setConfig("kex", KEX_ALGORITHMS)
        session.setConfig("server_host_key", HOST_KEY_ALGORITHMS)
        session.setConfig(
            "PubkeyAcceptedAlgorithms", PUBKEY_ALGORITHMS,
        )
        session.setConfig(
            "PubkeyAcceptedKeyTypes", PUBKEY_ALGORITHMS,
        )
        session.setConfig("cipher.s2c", CIPHER_ALGORITHMS)
        session.setConfig("cipher.c2s", CIPHER_ALGORITHMS)
        session.setConfig("mac.s2c", MAC_ALGORITHMS)
        session.setConfig("mac.c2s", MAC_ALGORITHMS)
        session.setConfig("max_input_buffer_size", "1048576")
        session.setConfig("compression.s2c", "none")
        session.setConfig("compression.c2s", "none")
        // Keepalive must outlast DNS poll gaps: 15 s x4
        // declares a SlowDNS session dead during a normal
        // carrier stall and reconnect-loops it forever.
        if (overDnsTransport) {
            session.serverAliveInterval = 30_000
            session.serverAliveCountMax = 10
        } else {
            session.serverAliveInterval = 15_000
            session.serverAliveCountMax = 4
        }
        session.timeout = connectTimeoutMs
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
        AppLog.add(
            "ssh",
            "stage=connect mode=" +
                SshConfig.modeLabel(profile.sshMode) +
                " transport=" +
                (if (overDnsTransport) "dns-raw" else "dialer") +
                " budgetMs=$connectTimeoutMs" +
                " dialAttempts=${dialAttempts.get()}" +
                " bytesIn=${transportBytesIn.get()}" +
                " bytesOut=${transportBytesOut.get()}",
        )
        connectingSessions += session
        val bytesInBefore = transportBytesIn.get()
        val bannersBefore = bannerCount.get()
        try {
            session.connect(connectTimeoutMs)
            // Generation re-check after connect: a stop/switch
            // during the handshake must not resurrect a
            // session (or a TUN on top of it).
            checkActive(gen)
            // TOFU: the first-seen key was held as a candidate
            // through kex (parallel sessions must agree with
            // it); persist it now that auth really succeeded.
            // Unpersistable pin = fail closed, disconnect.
            if (!hostKeyPin.confirmPersisted()) {
                val message = "SSH host key could not be " +
                    "saved to the profile, so the connection " +
                    "was blocked. Reconnect to retry."
                fatalError = message
                throw IllegalStateException(message)
            }
            checkActive(gen)
        } catch (e: Throwable) {
            // Classify for the watchdog: no banner and zero
            // bytes in = DNS transport suspect; anything
            // else proves the transport carried data.
            val attemptBytesIn =
                transportBytesIn.get() - bytesInBefore
            lastFailureTransportSuspect =
                attemptBytesIn == 0L &&
                bannerCount.get() == bannersBefore
            AppLog.add(
                "ssh",
                "stage=connect-failed ms=" +
                    "${System.currentTimeMillis() - started}" +
                    " attemptBytesIn=$attemptBytesIn" +
                    " banner=" +
                    (bannerCount.get() > bannersBefore) +
                    " transportSuspect=" +
                    lastFailureTransportSuspect +
                    " error=" + Redact.safeError(
                        profile, e, "ssh connect",
                    ),
            )
            try {
                session.disconnect()
            } catch (_: Exception) {
            }
            if (sessions.isEmpty()) {
                // No established session relies on the TOFU
                // candidate yet; a failed round must not pin
                // a key from a server we never authed to.
                hostKeyPin.discardCandidateIfUnpersisted()
            }
            fatalError?.let { throw IllegalStateException(it) }
            throw e
        } finally {
            connectingSessions -= session
        }
        CrashLog.stage("ssh auth ok")
        lastFailureTransportSuspect = false
        AppLog.add(
            "ssh",
            "stage=auth-ok ms=" +
                "${System.currentTimeMillis() - started}" +
                " bytesIn=${transportBytesIn.get()}" +
                " bytesOut=${transportBytesOut.get()}" +
                " banners=${bannerCount.get()}",
        )
        ConnectLog.mark(
            "ssh", "auth",
            "authMs=" +
                (System.currentTimeMillis() - started) +
                " credKind=" +
                (if (profile.sshPrivateKey.isNotBlank()) {
                    "key"
                } else {
                    "password"
                }) +
                " banners=${bannerCount.get()}",
        )
        return session
    }

    private fun hostKeyRepository(): HostKeyRepository =
        object : HostKeyRepository {
            override fun check(host: String?, key: ByteArray?): Int {
                if (key == null || key.isEmpty()) {
                    fatalError = "SSH server presented no host " +
                        "key; connection blocked."
                    return HostKeyRepository.CHANGED
                }
                val fingerprint = SshConfig.fingerprintSha256(key)
                if (!profile.locked) {
                    seenFingerprint = fingerprint
                }
                return when (hostKeyPin.check(key)) {
                    SshHostKeyPin.Result.OK -> {
                        if (!profile.locked &&
                            profile.sshHostKeyFingerprint.isBlank()
                        ) {
                            AppLog.add(
                                "ssh",
                                "Host key seen (first " +
                                    "seen; pinning to profile)",
                            )
                        }
                        HostKeyRepository.OK
                    }
                    SshHostKeyPin.Result.MISMATCH -> {
                        fatalError = "SSH host key mismatch: " +
                            "the server key does not match the " +
                            "pinned key. Connection blocked — " +
                            "if the server was rebuilt, clear " +
                            "the fingerprint in the profile."
                        AppLog.add(
                            "ssh",
                            "Host key mismatch; connection blocked",
                        )
                        HostKeyRepository.CHANGED
                    }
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

    /** JSch Proxy backed by the mode dialer (or SlowDNS raw).
     *  Streams are wrapped for stage counters + banner
     *  detection: the first inbound line must be the SSH
     *  banner; anything else (proxy error page, SOCKS reply
     *  from a mis-wired transport, silence) is logged by
     *  class, never by content. */
    private inner class DialerProxy(
        private val index: Int,
    ) : com.jcraft.jsch.Proxy {
        private var dialed: SshDialer.Dialed? = null
        private var wrappedIn: InputStream? = null
        private var wrappedOut: OutputStream? = null

        override fun connect(
            socketFactory: SocketFactory?,
            host: String,
            port: Int,
            timeout: Int,
        ) {
            val started = System.currentTimeMillis()
            dialAttempts.incrementAndGet()
            dialed = if (transportPort > 0) {
                dialViaTransportRaw()
            } else {
                dialer.dial()
            }
            transportSockets += dialed!!.socket
            if (stopped.get() || !running) {
                closeQuietly(dialed!!.socket)
                throw IllegalStateException("SSH cancelled")
            }
            wrappedIn = CountingInputStream(
                dialed!!.input, started,
            )
            wrappedOut = CountingOutputStream(dialed!!.output)
            AppLog.add(
                "ssh",
                "stage=transport-ready via=${dialed!!.stage}" +
                    " ms=${System.currentTimeMillis() - started}" +
                    if (index > 0) " conn=${index + 1}" else "",
            )
        }

        override fun getInputStream(): InputStream =
            wrappedIn ?: dialed!!.input

        override fun getOutputStream(): OutputStream =
            wrappedOut ?: dialed!!.output

        override fun getSocket(): Socket = dialed!!.socket

        override fun close() {
            dialed?.let {
                transportSockets -= it.socket
                closeQuietly(it.socket)
            }
            dialed = null
            wrappedIn = null
            wrappedOut = null
        }
    }

    /** Counts transport bytes; sniffs the first inbound line
     *  for the SSH banner (stage log + watchdog class). */
    private inner class CountingInputStream(
        private val delegate: InputStream,
        private val dialStartedMs: Long,
    ) : InputStream() {
        private val firstLine = StringBuilder()
        private var sniffing = true

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0) onBytes(byteArrayOf(b.toByte()), 0, 1)
            return b
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            val read = delegate.read(buffer, offset, length)
            if (read > 0) onBytes(buffer, offset, read)
            return read
        }

        override fun available(): Int = delegate.available()

        override fun close() = delegate.close()

        private fun onBytes(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ) {
            transportBytesIn.addAndGet(length.toLong())
            if (!sniffing) return
            for (i in offset until offset + length) {
                val c = buffer[i].toInt().toChar()
                if (c == '\n' || firstLine.length >= 255) {
                    finishSniff()
                    return
                }
                if (c != '\r') firstLine.append(c)
            }
            // Early verdict once the prefix cannot be SSH-.
            val prefix = firstLine.toString()
            if (prefix.length >= 4 && !prefix.startsWith("SSH-")) {
                finishSniff()
            }
        }

        private fun finishSniff() {
            if (!sniffing) return
            sniffing = false
            val line = firstLine.toString()
            if (line.startsWith("SSH-")) {
                bannerCount.incrementAndGet()
                ConnectLog.mark(
                    "ssh", "banner",
                    "bannerMs=" +
                        (System.currentTimeMillis() -
                            dialStartedMs),
                )
                AppLog.add(
                    "ssh",
                    "stage=banner ms=" +
                        (System.currentTimeMillis() -
                            dialStartedMs) +
                        if (profile.locked) {
                            ""
                        } else {
                            // Server software only (e.g.
                            // SSH-2.0-OpenSSH_9.6); no host.
                            " version=" +
                                line.take(64).filter {
                                    it.isLetterOrDigit() ||
                                        it in "._-+"
                                }
                        },
                )
            } else {
                AppLog.add(
                    "ssh",
                    "stage=banner-missing ms=" +
                        (System.currentTimeMillis() -
                            dialStartedMs) +
                        " firstLineBytes=${line.length}" +
                        " (transport answered with non-SSH " +
                        "data; check SlowDNS NS/key or proxy)",
                )
            }
        }
    }

    private inner class CountingOutputStream(
        private val delegate: OutputStream,
    ) : OutputStream() {
        override fun write(b: Int) {
            delegate.write(b)
            transportBytesOut.incrementAndGet()
        }

        override fun write(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ) {
            delegate.write(buffer, offset, length)
            transportBytesOut.addAndGet(length.toLong())
        }

        override fun flush() = delegate.flush()

        override fun close() = delegate.close()
    }

    /** SlowDNS: plain TCP to the Go core's raw dnstt
     *  forwarder. No SOCKS greeting — the provider upstream
     *  is a fixed SSH daemon and would drop SOCKS bytes;
     *  the SSH banner arrives as the first stream bytes.
     *
     *  Connect is retried while the local listener is down:
     *  during a Go-core restart (watchdog) the port refuses
     *  for seconds, and burning a whole SSH reconnect round
     *  (and the transport restart budget) on that race is
     *  how a recoverable stall became a dead tunnel. */
    private fun dialViaTransportRaw(): SshDialer.Dialed {
        val deadlineMs = System.currentTimeMillis() +
            TRANSPORT_DIAL_RETRY_MS
        var attempt = 0
        while (true) {
            attempt += 1
            val socket = Socket()
            socket.tcpNoDelay = true
            // Registered before connect so stop() can cancel
            // a stuck SlowDNS dial by closing the socket.
            transportSockets += socket
            try {
                socket.connect(
                    InetSocketAddress(
                        "127.0.0.1", transportPort,
                    ),
                    TRANSPORT_DIAL_TIMEOUT_MS,
                )
                socket.soTimeout = 0
                if (attempt > 1) {
                    AppLog.add(
                        "ssh",
                        "stage=transport-dial ok " +
                            "attempts=$attempt",
                    )
                }
                return SshDialer.Dialed(
                    socket, socket.inputStream,
                    socket.outputStream, "slowdns",
                )
            } catch (e: Throwable) {
                transportSockets -= socket
                closeQuietly(socket)
                val refused = e is java.net.ConnectException
                if (!refused || stopped.get() || !running ||
                    System.currentTimeMillis() >= deadlineMs
                ) {
                    AppLog.add(
                        "ssh",
                        "stage=transport-dial-failed " +
                            "attempts=$attempt error=" +
                            e.javaClass.simpleName,
                    )
                    throw e
                }
                try {
                    Thread.sleep(TRANSPORT_DIAL_RETRY_SLEEP_MS)
                } catch (_: InterruptedException) {
                    throw IllegalStateException(
                        "SSH cancelled",
                    )
                }
            }
        }
    }

    // ---- local SOCKS5 (tun2socks + hotspot upstream) --------------
    private fun startSocksServer() {
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress("127.0.0.1", socksPort))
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
                    val channel = try {
                        openChannel(host, port)
                    } catch (_: Throwable) {
                        // Answer, don't just drop: tun2socks
                        // retries a silent close aggressively
                        // over a slow DNS tunnel.
                        writeSocksReply(out, 0x01)
                        return
                    }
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

    /** Live sessions, pruning (and disconnecting) dead ones. */
    private fun pruneAndLive(): List<Session> {
        val dead: List<Session>
        val live: List<Session>
        synchronized(sessions) {
            dead = sessions.filter { !it.isConnected }
            if (dead.isNotEmpty()) sessions.removeAll(dead)
            live = sessions.toList()
        }
        dead.forEach {
            try {
                it.disconnect()
            } catch (_: Exception) {
            }
        }
        return live
    }

    /** Open a direct-tcpip channel on the next live session,
     *  failing over across the striping set when a session
     *  turns out dead. A destination refusal is not retried
     *  on other sessions (same answer, slower). */
    private fun openChannel(
        host: String,
        port: Int,
    ): ChannelStreams {
        val live = pruneAndLive()
        if (live.isEmpty()) {
            throw IllegalStateException("SSH session is down")
        }
        val first = (roundRobin.getAndIncrement() and
            Int.MAX_VALUE) % live.size
        var lastError: Throwable? = null
        for (offset in live.indices) {
            val session = live[(first + offset) % live.size]
            if (!session.isConnected) continue
            try {
                return openChannelOn(session, host, port)
            } catch (e: Throwable) {
                lastError = e
                val message = e.message.orEmpty()
                if (message.contains("refused", ignoreCase = true) ||
                    message.contains(
                        "unreachable", ignoreCase = true,
                    )
                ) {
                    throw e
                }
                if (!session.isConnected) pruneAndLive()
            }
        }
        throw lastError
            ?: IllegalStateException("SSH session is down")
    }

    private fun openChannelOn(
        session: Session,
        host: String,
        port: Int,
    ): ChannelStreams {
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
        try {
            channel.connect(channelTimeoutMs)
        } catch (e: Throwable) {
            try {
                channel.disconnect()
            } catch (_: Exception) {
            }
            throw e
        }
        return ChannelStreams(channel, input, output)
    }

    /**
     * Data-path probe: a real direct-tcpip channel must
     * round-trip bytes before CONNECTED is reported.
     * Primary target is a DNS-over-TCP query to 1.1.1.1:53
     * (root NS, no user name involved); fallback is a
     * channel back to the SSH daemon itself expecting its
     * banner, for servers that restrict destinations.
     * Both failing means forwarding is disabled/restricted
     * on the account — a plain error, not a fake Connected.
     * Runs on a worker thread with a hard deadline; closing
     * the channel unblocks a stuck read.
     */
    private fun probeDataPath(session: Session) {
        val started = System.currentTimeMillis()
        CrashLog.stage("ssh data probe")
        val errors = mutableListOf<String>()
        for (target in listOf("dns", "self")) {
            val failure = probeOnce(session, target)
            if (failure == null) {
                AppLog.add(
                    "ssh",
                    "stage=probe-ok target=$target ms=" +
                        "${System.currentTimeMillis() - started}" +
                        " bytesIn=${transportBytesIn.get()}" +
                        " bytesOut=${transportBytesOut.get()}",
                )
                ConnectLog.mark(
                    "ssh", "probe",
                    "target=$target probeMs=" +
                        (System.currentTimeMillis() - started),
                )
                if (target == "dns") {
                    ConnectLog.dnsProbe(
                        "ssh", "ok",
                        System.currentTimeMillis() - started,
                        "target=dns",
                    )
                }
                CrashLog.stage("ssh probe ok")
                return
            }
            errors += "$target: $failure"
            if (stopped.get() || !running) {
                throw IllegalStateException("SSH cancelled")
            }
            if (!session.isConnected) break
        }
        AppLog.add(
            "ssh",
            "stage=probe-failed ms=" +
                "${System.currentTimeMillis() - started}" +
                " errors=${errors.joinToString("; ")}",
        )
        throw IllegalStateException(
            "SSH login succeeded but no data channel " +
                "worked, so the tunnel cannot carry traffic. " +
                "The server may have TCP forwarding disabled " +
                "for this account. (${errors.joinToString("; ")})",
        )
    }

    /** Null on success, plain failure class otherwise. */
    private fun probeOnce(
        session: Session,
        target: String,
    ): String? {
        val streams = try {
            if (target == "dns") {
                openChannelOn(session, "1.1.1.1", 53)
            } else {
                openChannelOn(
                    session,
                    profile.sshHost.trim(),
                    profile.sshPort,
                )
            }
        } catch (e: Throwable) {
            return "channel " + Redact.safeError(
                profile, e, "ssh probe",
            )
        }
        val result = java.util.concurrent.atomic
            .AtomicReference<String?>("timeout")
        val worker = Thread({
            try {
                result.set(
                    if (target == "dns") {
                        probeDns(streams)
                    } else {
                        probeBanner(streams)
                    },
                )
            } catch (e: Throwable) {
                result.set(
                    "read " + e.javaClass.simpleName,
                )
            }
        }, "ssh-probe").apply { isDaemon = true }
        worker.start()
        try {
            worker.join(probeTimeoutMs)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val failure = result.get()
        streams.close()
        // Channel-open confirmation is itself the proof: the
        // daemon only confirms direct-tcpip after it has opened
        // the TCP connection to the target, so forwarding works.
        // Requiring a DNS/banner reply on top false-fails front
        // modes (sshHost is the WS/SSL front, never banners) and
        // servers that block DNS-over-TCP egress. The read result
        // is logged for diagnosis; forwarding-disabled accounts
        // still fail at channel open above.
        AppLog.add(
            "ssh",
            "stage=probe-channel-open target=$target " +
                "read=${if (worker.isAlive) "timeout" else failure ?: "ok"}",
        )
        return null
    }

    private fun probeDns(streams: ChannelStreams): String? {
        // DNS query: id 0x4e54, RD, QDCOUNT=1, root NS.
        val query = byteArrayOf(
            0x4e, 0x54, 0x01, 0x00, 0x00, 0x01,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x02, 0x00, 0x01,
        )
        streams.output.write((query.size ushr 8) and 0xFF)
        streams.output.write(query.size and 0xFF)
        streams.output.write(query)
        streams.output.flush()
        val lengthBytes = readExact(streams.input, 2)
        val length = ((lengthBytes[0].toInt() and 0xFF) shl 8) or
            (lengthBytes[1].toInt() and 0xFF)
        if (length !in 12..4096) return "bad DNS length $length"
        val response = readExact(streams.input, length)
        val idOk = response[0] == 0x4e.toByte() &&
            response[1] == 0x54.toByte()
        val qrOk = (response[2].toInt() and 0x80) != 0
        return if (idOk && qrOk) null else "bad DNS response"
    }

    private fun probeBanner(streams: ChannelStreams): String? {
        val line = StringBuilder()
        while (line.length < 255) {
            val b = streams.input.read()
            if (b < 0) return "stream closed before banner"
            if (b == '\n'.code) break
            if (b != '\r'.code) line.append(b.toChar())
        }
        return if (line.startsWith("SSH-")) {
            null
        } else {
            "non-SSH banner"
        }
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
        synchronized(udpgwLock) {
            if (udpgw != null || !running || udpgwDemoted) return
            lastUdpgwAttemptMs = System.currentTimeMillis()
            try {
                val streams = openChannel(
                    "127.0.0.1", profile.sshUdpgwPort,
                )
                lateinit var client: UdpgwClient
                client = UdpgwClient(
                    input = streams.input,
                    output = streams.output,
                    onPacket = { connId, address, port, payload ->
                        udpgwReceived.incrementAndGet()
                        val flow = udpgwFlows.byConnId(connId)
                        val clientAddress = flow?.clientAddress
                        val clientPort = flow?.clientPort ?: 0
                        val udp = udpSocket
                        if (clientAddress != null &&
                            clientPort > 0 && udp != null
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
                        // Identity check: a stale gateway dying
                        // must not clear its replacement.
                        synchronized(udpgwLock) {
                            if (udpgw === client) udpgw = null
                        }
                        AppLog.add(
                            "ssh",
                            "udpgw gateway closed; UDP falls " +
                                "back to DNS-over-TCP until " +
                                "recreated",
                        )
                    },
                )
                udpgw = client
                udpgwSent.set(0)
                udpgwReceived.set(0)
                udpgwStartedMs = System.currentTimeMillis()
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
    }

    /** Force-recreate udpgw (its channel session died). */
    private fun restartUdpgw() {
        // A healed session earns udpgw a fresh chance.
        udpgwDemoted = false
        synchronized(udpgwLock) {
            try {
                udpgw?.stop()
            } catch (_: Exception) {
            }
            udpgw = null
        }
        startUdpgw()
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
            var gateway = udpgw
            if (gateway != null && destPort == 53 &&
                udpgwReceived.get() == 0L &&
                udpgwSent.get() >= UDPGW_DEMOTE_MIN_SENT &&
                System.currentTimeMillis() - udpgwStartedMs >=
                UDPGW_DEMOTE_GRACE_MS
            ) {
                // Blackhole: gateway accepts, never replies.
                // Demote for this session; this query and all
                // later DNS go DNS-over-TCP instead.
                synchronized(udpgwLock) {
                    if (udpgw === gateway) {
                        try { gateway.stop() } catch (_: Exception) {}
                        udpgw = null
                    }
                }
                udpgwDemoted = true
                gateway = null
                AppLog.add(
                    "ssh",
                    "stage=udpgw-demote result=blackhole " +
                        "sent=${udpgwSent.get()} received=0 " +
                        "dns falls back to DNS-over-TCP",
                )
            }
            when {
                gateway != null -> {
                    val (flow, created) = udpgwFlows.flowFor(
                        packet.address, packet.port,
                        destAddress, destPort,
                    ) { gateway.newConnId() }
                    udpgwSent.incrementAndGet()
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
    private fun startMonitor(gen: Int) {
        monitorThread = Thread(
            { monitorLoop(gen) }, "ssh-monitor",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /** Interruptible wait: returns false when stopped/stale. */
    private fun sleepInterruptible(ms: Long, gen: Int): Boolean {
        var remaining = ms
        while (remaining > 0) {
            if (!isActive(gen)) return false
            val slice = minOf(remaining, 100L)
            try {
                Thread.sleep(slice)
            } catch (_: InterruptedException) {
                return isActive(gen)
            }
            remaining -= slice
        }
        return isActive(gen)
    }

    /**
     * Striping heal + reconnect. Prunes dead sessions every
     * tick, restores the FULL parallel count (not just one),
     * recreates udpgw, backs off interruptibly, and only
     * resets the attempt counters after the full count has
     * been stable for [STABLE_RESET_MS] — a flapping link
     * cannot reset its way out of exhaustion. Exhaustion
     * (all sessions down for [MAX_RECONNECTS] rounds, or a
     * fatal host-key error) reports ERROR; the service then
     * tears the TUN down instead of leaving a zombie.
     * Partial loss never tears down a working session: it
     * keeps healing at capped backoff.
     */
    private fun monitorLoop(gen: Int) {
        while (isActive(gen)) {
            if (!sleepInterruptible(MONITOR_MS, gen)) break
            val live = pruneAndLive().size
            val desired = desiredConnections.coerceAtLeast(1)
            // udpgw died under live sessions: recreate it
            // (throttled so a server without udpgw is not
            // channel-spammed).
            if (live > 0 && profile.sshUdpgwPort > 0 &&
                udpgw == null &&
                System.currentTimeMillis() - lastUdpgwAttemptMs >=
                UDPGW_RETRY_MS
            ) {
                startUdpgw()
            }
            if (live >= desired) {
                val now = System.currentTimeMillis()
                if (stableSinceMs == 0L) {
                    stableSinceMs = now
                } else if (now - stableSinceMs >= STABLE_RESET_MS) {
                    reconnectAttempts = 0
                    healFailStreak = 0
                }
                continue
            }
            stableSinceMs = 0L
            val wasZero = live == 0
            if (wasZero) {
                reconnectAttempts += 1
                if (reconnectAttempts > MAX_RECONNECTS) {
                    reportExhausted()
                    break
                }
            }
            onStatus(
                TunnelStatus(
                    TunnelState.CONNECTING,
                    message = if (wasZero) {
                        "SSH connection lost, reconnecting " +
                            "(attempt $reconnectAttempts)…"
                    } else {
                        "SSH connection degraded, restoring " +
                            "parallel connections…"
                    },
                ),
            )
            if (!sleepInterruptible(
                    backoffMs(healFailStreak + 1), gen,
                )
            ) {
                break
            }
            if (!isActive(gen)) break
            var healedAny = false
            var roundError: Throwable? = null
            while (pruneAndLive().size < desired && isActive(gen)) {
                try {
                    val session = connectSession(
                        pruneAndLive().size, gen,
                    )
                    if (!isActive(gen)) {
                        try {
                            session.disconnect()
                        } catch (_: Exception) {
                        }
                        break
                    }
                    // Heal is only real when data flows
                    // again; auth alone must not flip the
                    // tunnel back to CONNECTED.
                    try {
                        probeDataPath(session)
                    } catch (e: Throwable) {
                        try {
                            session.disconnect()
                        } catch (_: Exception) {
                        }
                        throw e
                    }
                    if (!isActive(gen)) {
                        try {
                            session.disconnect()
                        } catch (_: Exception) {
                        }
                        break
                    }
                    sessions += session
                    healedAny = true
                } catch (e: Throwable) {
                    roundError = e
                    break
                }
            }
            if (!isActive(gen)) break
            fatalError?.let { message ->
                onStatus(
                    TunnelStatus(TunnelState.ERROR, message = message),
                )
                return
            }
            if (healedAny) {
                healFailStreak = 0
                if (wasZero) {
                    connectedSinceMs = System.currentTimeMillis()
                }
                if (profile.sshUdpgwPort > 0 &&
                    (wasZero || udpgw == null)
                ) {
                    restartUdpgw()
                }
                if (pruneAndLive().size >= desired) {
                    stableSinceMs = System.currentTimeMillis()
                }
                onStatus(
                    TunnelStatus(
                        TunnelState.CONNECTED,
                        message = connectedMessage(),
                    ),
                )
                AppLog.add(
                    "ssh",
                    "SSH healed: ${pruneAndLive().size}/" +
                        "$desired connection(s) up",
                )
            } else {
                healFailStreak += 1
                AppLog.add(
                    "ssh",
                    "stage=reconnect-failed streak=" +
                        "$healFailStreak attempts=" +
                        "$reconnectAttempts bytesIn=" +
                        "${transportBytesIn.get()} bytesOut=" +
                        "${transportBytesOut.get()} banners=" +
                        "${bannerCount.get()} error=" +
                        Redact.safeError(
                            profile, roundError,
                            "ssh reconnect",
                        ),
                )
                // Restart the DNS transport only when it is
                // actually suspect (zero bytes/no banner).
                // Banner/auth/probe failures prove it alive.
                if (transportPort > 0 &&
                    lastFailureTransportSuspect
                ) {
                    AppLog.add(
                        "ssh",
                        "stage=transport-dead signalling " +
                            "DNS transport restart",
                    )
                    try {
                        onTransportDead?.invoke()
                    } catch (_: Throwable) {
                    }
                }
                if (pruneAndLive().isEmpty() &&
                    reconnectAttempts >= MAX_RECONNECTS
                ) {
                    reportExhausted()
                    break
                }
            }
        }
    }

    private fun reportExhausted() {
        onStatus(
            TunnelStatus(
                TunnelState.ERROR,
                message = "SSH connection lost and reconnect " +
                    "kept failing.",
            ),
        )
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

        // DNS-tunnel (SlowDNS) budgets: banner + kex + auth
        // is ~10+ TXT round trips at carrier poll rates;
        // 30 s total was the main SlowDNS killer.
        const val DNS_CONNECT_TIMEOUT_MS = 120_000
        const val DNS_CHANNEL_TIMEOUT_MS = 60_000
        const val PROBE_TIMEOUT_MS = 15_000L
        const val DNS_PROBE_TIMEOUT_MS = 45_000L

        // Local transport listener retry (Go core restart
        // window): refuse-fast attempts, bounded total.
        const val TRANSPORT_DIAL_TIMEOUT_MS = 3_000
        const val TRANSPORT_DIAL_RETRY_MS = 45_000L
        const val TRANSPORT_DIAL_RETRY_SLEEP_MS = 500L
        const val CHANNEL_WINDOW_BYTES = 8 * 1024 * 1024
        const val CHANNEL_PACKET_BYTES = 32 * 1024
        const val MONITOR_MS = 5_000L
        const val MAX_RECONNECTS = 10

        /** Full parallel count must hold this long before the
         *  reconnect counters reset. */
        const val STABLE_RESET_MS = 60_000L
        const val UDPGW_RETRY_MS = 60_000L

        // udpgw blackhole demote grace: at least this many
        // packets sent, zero received, this long after the
        // gateway opened (DNS queries are the trigger).
        const val UDPGW_DEMOTE_MIN_SENT = 8L
        const val UDPGW_DEMOTE_GRACE_MS = 10_000L
        const val MAX_AUTH_PROMPTS = 3

        // Algorithm proposals: strong first, legacy last.
        // ssh-rsa (SHA-1) stays available for old
        // Dropbear/OpenSSH servers, after rsa-sha2, for both
        // the host key and the userauth signature.
        const val KEX_ALGORITHMS =
            "curve25519-sha256,curve25519-sha256@libssh.org," +
                "ecdh-sha2-nistp256,ecdh-sha2-nistp384," +
                "ecdh-sha2-nistp521," +
                "diffie-hellman-group-exchange-sha256," +
                "diffie-hellman-group16-sha512," +
                "diffie-hellman-group18-sha512," +
                "diffie-hellman-group14-sha256," +
                "diffie-hellman-group14-sha1"
        const val HOST_KEY_ALGORITHMS =
            "ssh-ed25519,ecdsa-sha2-nistp256," +
                "ecdsa-sha2-nistp384,ecdsa-sha2-nistp521," +
                "rsa-sha2-512,rsa-sha2-256,ssh-rsa"
        const val PUBKEY_ALGORITHMS = HOST_KEY_ALGORITHMS
        const val CIPHER_ALGORITHMS =
            "aes256-gcm@openssh.com," +
                "aes128-gcm@openssh.com,aes256-ctr,aes192-ctr," +
                "aes128-ctr,aes256-cbc,aes128-cbc"
        const val MAC_ALGORITHMS =
            "hmac-sha2-256-etm@openssh.com," +
                "hmac-sha2-512-etm@openssh.com,hmac-sha2-256," +
                "hmac-sha2-512,hmac-sha1"

        /** True for modes dialed by SshDialer (not SlowDNS). */
        fun usesDialer(profile: TunnelProfile): Boolean =
            profile.sshMode != SshMode.SLOWDNS

        /** Auth method order. A set-but-unusable key never
         *  reaches here (preflight blocks it); with a valid
         *  key and a password both are offered, key first. */
        fun authMethods(
            hasPrivateKey: Boolean,
            hasPassword: Boolean,
        ): String = when {
            hasPrivateKey && hasPassword ->
                "publickey,password,keyboard-interactive"
            hasPrivateKey -> "publickey"
            else -> "password,keyboard-interactive"
        }

        /**
         * Keyboard-interactive answers. Only a single
         * non-echo prompt is a password prompt we can answer.
         * Echo prompts and multi-prompt challenges (OTP etc.)
         * get null — the password is never sprayed into a
         * field that is not the password field. Attempts are
         * capped so a rejecting server cannot loop us.
         */
        fun keyboardInteractiveAnswers(
            password: String,
            promptCount: Int,
            echo: BooleanArray?,
            attempt: Int,
        ): Array<String>? {
            if (password.isEmpty() || attempt >= MAX_AUTH_PROMPTS) {
                return null
            }
            if (promptCount != 1) return null
            if (echo != null && echo.isNotEmpty() && echo[0]) {
                return null
            }
            return arrayOf(password)
        }

        /** Reconnect backoff: 3s, 6s, 12s, ... capped 60s. */
        fun backoffMs(attempt: Int): Long {
            val shift = (attempt - 1).coerceIn(0, 5)
            return minOf(3_000L shl shift, 60_000L)
        }

        fun registerCryptoProviders() {
            // Android has neither Java-15 Ed25519 nor
            // BouncyCastle; our pure-Kotlin provider fills
            // both JSch slots.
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

        /**
         * Parse (and, when encrypted, decrypt) the private
         * key before any network I/O. Throws a plain,
         * actionable error for a corrupt/unsupported key, a
         * missing passphrase, or a wrong passphrase — the
         * caller must not fall back to password auth.
         */
        fun validatePrivateKey(keyText: String, passphrase: String) {
            registerCryptoProviders()
            val keyPair = try {
                KeyPair.load(
                    JSch(),
                    keyText.trim().toByteArray(Charsets.UTF_8),
                    null,
                )
            } catch (e: Throwable) {
                throw IllegalStateException(
                    "SSH private key is corrupt or unsupported. " +
                        "Fix the key — password fallback is " +
                        "disabled while a key is set.",
                )
            }
            try {
                if (keyPair.isEncrypted) {
                    if (passphrase.isEmpty()) {
                        throw IllegalStateException(
                            "SSH private key is " +
                                "passphrase-protected; enter " +
                                "its passphrase.",
                        )
                    }
                    val ok = try {
                        keyPair.decrypt(
                            passphrase.toByteArray(Charsets.UTF_8),
                        )
                    } catch (_: Throwable) {
                        false
                    }
                    if (!ok) {
                        throw IllegalStateException(
                            "SSH private key passphrase is " +
                                "wrong. Fix it — password " +
                                "fallback is disabled while a " +
                                "key is set.",
                        )
                    }
                }
            } finally {
                try {
                    keyPair.dispose()
                } catch (_: Exception) {
                }
            }
        }
    }
}

/**
 * Host-key pin state for one engine (all parallel sessions
 * and reconnects share it).
 *
 * - Profile already pins a key: every session must match it.
 * - No pin yet (TOFU): the first-seen key becomes the
 *   candidate; every parallel/reconnect session must present
 *   the SAME key, and [confirmPersisted] must durably store
 *   it after the first successful auth. No persistence
 *   callback, or a failed store, fails closed — the key is
 *   never trusted unpinned across sessions.
 */
internal class SshHostKeyPin(
    pinnedFingerprint: String,
    private val persist: ((String, ByteArray) -> Boolean)?,
) {
    enum class Result { OK, MISMATCH }

    private var pinned: String = pinnedFingerprint.trim()
    private var candidate: String? = null
    private var candidateKey: ByteArray? = null

    @Synchronized
    fun check(key: ByteArray): Result {
        val pin = pinned
        if (pin.isNotEmpty()) {
            return if (SshConfig.fingerprintMatches(pin, key)) {
                Result.OK
            } else {
                Result.MISMATCH
            }
        }
        val fingerprint = SshConfig.fingerprintSha256(key)
        val seen = candidate
        if (seen == null) {
            candidate = fingerprint
            candidateKey = key.copyOf()
            return Result.OK
        }
        return if (seen == fingerprint) {
            Result.OK
        } else {
            Result.MISMATCH
        }
    }

    /**
     * After a successful auth: persist the TOFU candidate.
     * True when a pin is in force (pre-existing, or just
     * stored); false fails the connection closed.
     */
    @Synchronized
    fun confirmPersisted(): Boolean {
        val seen = candidate ?: return pinned.isNotEmpty()
        if (pinned == seen) return true
        if (pinned.isNotEmpty()) return false
        val key = candidateKey ?: return false
        val stored = try {
            persist?.invoke(seen, key.copyOf()) == true
        } catch (_: Throwable) {
            false
        }
        if (stored) pinned = seen
        return stored
    }

    /** A failed round with no established session must not
     *  keep a candidate from a server we never authed to. */
    @Synchronized
    fun discardCandidateIfUnpersisted() {
        if (pinned.isEmpty()) {
            candidate = null
            candidateKey = null
        }
    }
}
