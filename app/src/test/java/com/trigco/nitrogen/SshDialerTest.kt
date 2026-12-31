package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.PendingSocket
import com.trigco.nitrogen.core.SshConfig
import com.trigco.nitrogen.core.SshDialer
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.TunnelProfile
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Fake-server tests for the SSH dialer splice: payload
 * expansion, proxy auth glue, HTTP response parsing
 * (LF/mixed, 101-no-blank, 100, 407), IPv6 authorities and
 * SOCKS forms, WS framed/raw + accept verification, SNI
 * validation, banner validation, pre-TLS pending bytes.
 */
class SshDialerTest {

    private class FakeServer(
        private val handler: (Socket) -> Unit,
    ) : AutoCloseable {
        // ::1, not 127.0.0.1: this VM intercepts loopback
        // IPv4 Java connections (see compile gate notes).
        private val server = ServerSocket(
            0, 50, InetAddress.getByName("::1"),
        )
        val port: Int get() = server.localPort
        val errors = CopyOnWriteArrayList<Throwable>()
        private val thread = Thread {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    Thread {
                        try {
                            socket.soTimeout = 10_000
                            handler(socket)
                        } catch (e: Throwable) {
                            errors += e
                        }
                    }.apply { isDaemon = true }.start()
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            try {
                server.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun profile(
        mode: SshMode,
        port: Int,
        proxyPort: Int = 0,
    ) = TunnelProfile(
        name = "Dialer test",
        profileType = ProfileType.SSH,
        profileSet = true,
        sshMode = mode,
        sshHost = "::1",
        sshPort = port,
        sshUsername = "user1",
        sshPassword = "secret",
        sshProxyHost = if (proxyPort > 0) "::1" else "",
        sshProxyPort = proxyPort,
    )

    /** Read one HTTP request head (CRLF or LF terminated). */
    private fun readHead(socket: Socket): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val text = String(
                out.toByteArray(), Charsets.ISO_8859_1,
            )
            if (text.contains("\r\n\r\n") ||
                text.contains("\n\n") ||
                text.contains("\r\n\n") ||
                text.contains("\n\r\n")
            ) {
                return text
            }
            val read = socket.inputStream.read(buffer)
            if (read < 0) return text
            out.write(buffer, 0, read)
        }
    }

    private fun readExact(socket: Socket, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = socket.inputStream.read(
                out, offset, count - offset,
            )
            assertTrue("eof after $offset/$count", read > 0)
            offset += read
        }
        return out
    }

    private fun readBanner(dialed: SshDialer.Dialed): String {
        dialed.socket.soTimeout = 5_000
        val buffer = ByteArray(256)
        val read = dialed.input.read(buffer)
        assertTrue(read > 0)
        return String(buffer, 0, read, Charsets.ISO_8859_1)
    }

    private fun expectDialFailure(
        profile: TunnelProfile,
        messagePart: String,
    ) {
        try {
            SshDialer(profile).dial()
            fail("dial should have failed: $messagePart")
        } catch (e: Exception) {
            assertTrue(
                "expected '$messagePart' in '${e.message}'",
                e.message?.contains(messagePart, true) == true,
            )
        }
    }

    // ---- payload expansion -------------------------------------

    @Test
    fun payloadPlaceholdersAndCaseVariants() {
        val p = profile(SshMode.HTTP_PROXY_PAYLOAD, 443, 8080)
            .copy(
                sshHost = "ssh.example.com",
                sshProxyHost = "proxy.example.com",
                sshSni = "sni.example.com",
                sshProxyUsername = "puser",
                sshProxyPassword = "ppass",
                sshPayload = "[raw]|[netData]|[NETDATA]|[uri]|" +
                    "[version]|[referer]|[auth]|[lfcr]|[ssh]|" +
                    "[crlf*2]|[CRLF]|[Host]|[HOST_PORT]|" +
                    "[Proxy_Host]|[SNI]|[unknown_token]",
            )
        val expanded = SshConfig.expandPayload(p)
        val auth = "Basic " + Base64.getEncoder().encodeToString(
            "puser:ppass".toByteArray(Charsets.UTF_8),
        )
        assertEquals(
            "CONNECT ssh.example.com:443 HTTP/1.1\r\n\r\n|" +
                "CONNECT ssh.example.com:443 HTTP/1.1|" +
                "CONNECT ssh.example.com:443 HTTP/1.1|" +
                "http://ssh.example.com/|HTTP/1.1|" +
                "http://ssh.example.com/|$auth|\n\r|" +
                "ssh.example.com:443|\r\n\r\n|\r\n|" +
                "ssh.example.com|ssh.example.com:443|" +
                "proxy.example.com|sni.example.com|" +
                "[unknown_token]",
            expanded,
        )
    }

    @Test
    fun payloadAuthEmptyWithoutProxyCredentials() {
        val p = profile(SshMode.HTTP_PROXY_PAYLOAD, 443, 8080)
            .copy(sshPayload = "Proxy-Authorization: [auth][crlf]")
        assertEquals(
            "Proxy-Authorization: \r\n",
            SshConfig.expandPayload(p),
        )
    }

    @Test
    fun payloadLooksHttpGate() {
        assertTrue(
            SshConfig.payloadLooksHttp(
                "CONNECT host.example:443 HTTP/1.1\r\n\r\n",
            ),
        )
        assertTrue(
            SshConfig.payloadLooksHttp(
                "get http://host.example/ http/1.1\n\n",
            ),
        )
        assertTrue(
            SshConfig.payloadLooksHttp(
                "\u0001\r\nTRACE / HTTP/1.1\r\n\r\n",
            ),
        )
        assertTrue(
            SshConfig.payloadLooksHttp(
                "CONNECT [::1]:443\r\n\r\n",
            ),
        )
        assertTrue(
            SshConfig.payloadLooksHttp("GET\t/\tHTTP/1.1\r\n\r\n"),
        )
        assertFalse(SshConfig.payloadLooksHttp("SSH-2.0-banner"))
        assertFalse(SshConfig.payloadLooksHttp("GET ready\r\n"))
        assertFalse(SshConfig.payloadLooksHttp("hello world"))
        assertFalse(SshConfig.payloadLooksHttp(""))
    }

    @Test
    fun insertProxyAuthKeepsLineEndings() {
        val crlf = OpenVpnConfig.insertProxyAuth(
            "CONNECT h:443 HTTP/1.1\r\nHost: h\r\n\r\n",
            "Proxy-Authorization: Basic x",
        )
        assertEquals(
            "CONNECT h:443 HTTP/1.1\r\n" +
                "Proxy-Authorization: Basic x\r\n" +
                "Host: h\r\n\r\n",
            crlf,
        )
        val lf = OpenVpnConfig.insertProxyAuth(
            "CONNECT h:443 HTTP/1.1\nHost: h\n\n",
            "Proxy-Authorization: Basic x",
        )
        assertEquals(
            "CONNECT h:443 HTTP/1.1\n" +
                "Proxy-Authorization: Basic x\n" +
                "Host: h\n\n",
            lf,
        )
        // Already present: untouched, no duplicate.
        assertEquals(
            crlf,
            OpenVpnConfig.insertProxyAuth(
                crlf, "Proxy-Authorization: Basic y",
            ),
        )
    }

    // ---- banner validation --------------------------------------

    @Test
    fun directPreBannerAndSplitBanner() {
        FakeServer { socket ->
            socket.outputStream.write(
                "Welcome to the front\r\nSS".toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(50)
            socket.outputStream.write(
                "H-2.0-test\r\n".toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            val dialed = SshDialer(
                profile(SshMode.DIRECT, server.port),
            ).dial()
            // Pre-banner dropped, split banner reassembled.
            assertEquals("SSH-2.0-test\r\n", readBanner(dialed))
            dialed.socket.close()
        }
    }

    @Test
    fun directGarbageThenCloseFails() {
        FakeServer { socket ->
            socket.outputStream.write("hello\r\n".toByteArray())
            socket.outputStream.flush()
            socket.close()
        }.use { server ->
            expectDialFailure(
                profile(SshMode.DIRECT, server.port),
                "without an SSH banner",
            )
        }
    }

    // ---- HTTP splice --------------------------------------------

    @Test
    fun directPayload101NoBlankLineLfHeaders() {
        FakeServer { socket ->
            readHead(socket)
            // LF-only headers, no blank line, banner glued on.
            socket.outputStream.write(
                ("HTTP/1.1 101 Switching Protocols\n" +
                    "Upgrade: websocket\n" +
                    "SSH-2.0-front\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            val p = profile(SshMode.DIRECT_PAYLOAD, server.port)
                .copy(
                    sshPayload = "GET / HTTP/1.1[crlf]" +
                        "Host: [host][crlf][crlf]",
                )
            val dialed = SshDialer(p).dial()
            assertEquals("SSH-2.0-front\r\n", readBanner(dialed))
            dialed.socket.close()
        }
    }

    @Test
    fun proxyPayloadAuthNotGluedLfPayload() {
        var request = ""
        FakeServer { socket ->
            request = readHead(socket)
            socket.outputStream.write(
                ("HTTP/1.1 200 OK\r\n\r\n" +
                    "SSH-2.0-proxied\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            val p = profile(
                SshMode.HTTP_PROXY_PAYLOAD, 443, server.port,
            ).copy(
                sshHost = "ssh.example.com",
                sshProxyUsername = "puser",
                sshProxyPassword = "ppass",
                sshPayload = "CONNECT [host_port] [protocol][lf]" +
                    "Host: [host][lf][lf]",
            )
            val dialed = SshDialer(p).dial()
            assertEquals("SSH-2.0-proxied\r\n", readBanner(dialed))
            dialed.socket.close()
        }
        val lines = request.split("\n").map { it.trimEnd('\r') }
        assertEquals(
            "CONNECT ssh.example.com:443 HTTP/1.1", lines[0],
        )
        assertTrue(
            lines[1].startsWith("Proxy-Authorization: Basic "),
        )
        assertEquals("Host: ssh.example.com", lines[2])
    }

    @Test
    fun proxy100ContinueThen200() {
        FakeServer { socket ->
            readHead(socket)
            socket.outputStream.write(
                ("HTTP/1.1 100 Continue\r\n\r\n" +
                    "HTTP/1.1 200 Connection established\r\n" +
                    "Proxy-Agent: test\r\n\r\n" +
                    "SSH-2.0-after100\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            val dialed = SshDialer(
                profile(SshMode.HTTP_PROXY, 443, server.port),
            ).dial()
            assertEquals(
                "SSH-2.0-after100\r\n", readBanner(dialed),
            )
            dialed.socket.close()
        }
    }

    @Test
    fun proxy407PlainErrorNoStatusEcho() {
        FakeServer { socket ->
            readHead(socket)
            socket.outputStream.write(
                ("HTTP/1.1 407 Proxy Authentication Required\r\n" +
                    "Proxy-Authenticate: Basic realm=\"x\"\r\n" +
                    "\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            socket.close()
        }.use { server ->
            expectDialFailure(
                profile(SshMode.HTTP_PROXY, 443, server.port),
                "407",
            )
        }
    }

    @Test
    fun proxyConnectIpv6AuthorityBracketed() {
        var request = ""
        FakeServer { socket ->
            request = readHead(socket)
            socket.outputStream.write(
                ("HTTP/1.1 200 OK\n\n" +
                    "SSH-2.0-v6\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            val p = profile(SshMode.HTTP_PROXY, 8443, server.port)
                .copy(sshHost = "::1")
            val dialed = SshDialer(p).dial()
            assertEquals("SSH-2.0-v6\r\n", readBanner(dialed))
            dialed.socket.close()
        }
        assertTrue(request.startsWith("CONNECT [::1]:8443 "))
        assertTrue(request.contains("Host: [::1]:8443"))
    }

    // ---- SOCKS ----------------------------------------------------

    @Test
    fun socks5Ipv6LiteralForm() {
        var request = ByteArray(0)
        FakeServer { socket ->
            val greeting = readExact(socket, 3)
            assertEquals(0x05, greeting[0].toInt())
            socket.outputStream.write(byteArrayOf(0x05, 0x00))
            socket.outputStream.flush()
            request = readExact(socket, 4 + 16 + 2)
            socket.outputStream.write(
                byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 22),
            )
            socket.outputStream.write("SSH-2.0-socks5\r\n".toByteArray())
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            val p = profile(SshMode.SOCKS5_PROXY, 2222, server.port)
                .copy(sshHost = "[::1]")
            val dialed = SshDialer(p).dial()
            assertEquals("SSH-2.0-socks5\r\n", readBanner(dialed))
            dialed.socket.close()
        }
        assertEquals(0x04, request[3].toInt()) // ATYP IPv6
        assertArrayEquals(
            OpenVpnConfig.parseIpv6("::1"),
            request.copyOfRange(4, 20),
        )
        assertEquals(2222, (request[20].toInt() and 0xFF) shl 8 or
            (request[21].toInt() and 0xFF))
    }

    @Test
    fun socks4Ipv6RejectedClearly() {
        val p = profile(SshMode.SOCKS4_PROXY, 22, 1080)
            .copy(sshHost = "::1", sshProxyHost = "::1")
        // No server needed: rejection happens before connect
        // would matter — proxy port points nowhere, so the
        // IPv6 message proves the check ran first. (Dial
        // connects to the proxy first, so use a live port.)
        FakeServer { socket ->
            Thread.sleep(500)
            socket.close()
        }.use { server ->
            expectDialFailure(
                p.copy(sshProxyPort = server.port),
                "SOCKS4 cannot reach an IPv6",
            )
        }
    }

    // ---- WebSocket ------------------------------------------------

    private fun wsFrame(opcode: Int, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x80 or opcode)
        out.write(payload.size)
        out.write(payload)
        return out.toByteArray()
    }

    @Test
    fun wsFramedCorrectAcceptBannerValidated() {
        FakeServer { socket ->
            val head = readHead(socket)
            val key = head.lineSequence()
                .first { it.startsWith("Sec-WebSocket-Key:") }
                .substringAfter(':').trim()
            socket.outputStream.write(
                ("HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: " +
                    SshDialer.wsAccept(key) + "\r\n\r\n")
                    .toByteArray(),
            )
            socket.outputStream.write(
                wsFrame(0x2, "SSH-2.0-framed\r\n".toByteArray()),
            )
            socket.outputStream.flush()
            Thread.sleep(300)
            socket.close()
        }.use { server ->
            val dialed = SshDialer(
                profile(SshMode.WS, server.port),
            ).dial()
            assertEquals("SSH-2.0-framed\r\n", readBanner(dialed))
            dialed.socket.close()
        }
    }

    @Test
    fun wsWrongAcceptRejected() {
        FakeServer { socket ->
            readHead(socket)
            socket.outputStream.write(
                ("HTTP/1.1 101 Switching Protocols\r\n" +
                    "Sec-WebSocket-Accept: bogus==\r\n\r\n" +
                    "SSH-2.0-raw\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            expectDialFailure(
                profile(SshMode.WS, server.port),
                "Sec-WebSocket-Accept",
            )
        }
    }

    @Test
    fun ws200RawSplice() {
        FakeServer { socket ->
            readHead(socket)
            socket.outputStream.write(
                ("HTTP/1.1 200 OK\r\n\r\n" +
                    "SSH-2.0-ws200\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            val dialed = SshDialer(
                profile(SshMode.WS, server.port),
            ).dial()
            assertTrue(dialed.stage.contains("200 raw"))
            assertEquals("SSH-2.0-ws200\r\n", readBanner(dialed))
            dialed.socket.close()
        }
    }

    @Test
    fun ws200FramedValidAccept() {
        // Matrix ws-200-framed: 200 + valid Accept + framed
        // SSH must frame-parse, not raw-splice into JSch.
        FakeServer { socket ->
            val head = readHead(socket)
            val key = head.lineSequence()
                .first { it.startsWith("Sec-WebSocket-Key:") }
                .substringAfter(':').trim()
            socket.outputStream.write(
                ("HTTP/1.1 200 OK\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: " +
                    SshDialer.wsAccept(key) + "\r\n\r\n")
                    .toByteArray(),
            )
            socket.outputStream.write(
                wsFrame(0x2, "SSH-2.0-ws200framed\r\n".toByteArray()),
            )
            socket.outputStream.flush()
            Thread.sleep(300)
            socket.close()
        }.use { server ->
            val dialed = SshDialer(
                profile(SshMode.WS, server.port),
            ).dial()
            assertFalse(dialed.stage.contains("raw"))
            assertEquals(
                "SSH-2.0-ws200framed\r\n", readBanner(dialed),
            )
            dialed.socket.close()
        }
    }

    @Test
    fun ws200WrongAcceptRejected() {
        FakeServer { socket ->
            readHead(socket)
            socket.outputStream.write(
                ("HTTP/1.1 200 OK\r\n" +
                    "Sec-WebSocket-Accept: bogus==\r\n\r\n" +
                    "SSH-2.0-raw\r\n").toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            expectDialFailure(
                profile(SshMode.WS, server.port),
                "Sec-WebSocket-Accept",
            )
        }
    }

    @Test
    fun malformedBannerCleanError() {
        // Prefix-only banners reached JSch and NPE'd; the
        // dialer must reject them with a plain message.
        for (banner in listOf(
            "SSH-2.0\r\n", "SSH-2.0-\r\n", "SSH-2.0- \r\n",
        )) {
            FakeServer { socket ->
                socket.outputStream.write(banner.toByteArray())
                socket.outputStream.flush()
                Thread.sleep(200)
                socket.close()
            }.use { server ->
                expectDialFailure(
                    profile(SshMode.DIRECT, server.port),
                    "malformed SSH banner",
                )
            }
        }
    }

    @Test
    fun sniValidatedInProfileValidate() {
        val wsTls = profile(SshMode.WS_TLS, 443)
        assertTrue(
            SshConfig.validate(
                wsTls.copy(sshSni = "bad_host!"),
            )?.contains("SNI") == true,
        )
        assertTrue(
            SshConfig.validate(
                wsTls.copy(sshSni = "127.0.0.1"),
            )?.contains("SNI") == true,
        )
        // Empty SNI + IP host fallback: invalid at save time.
        assertTrue(
            SshConfig.validate(wsTls)?.contains("SNI") == true,
        )
        // Valid SNI, and empty SNI with hostname fallback, pass.
        assertEquals(
            null,
            SshConfig.validate(
                wsTls.copy(sshSni = "example.com"),
            ),
        )
        assertEquals(
            null,
            SshConfig.validate(
                wsTls.copy(sshHost = "ssh.example.com"),
            ),
        )
        assertTrue(
            SshConfig.validate(
                profile(SshMode.PROXY_SNI, 443, 8080)
                    .copy(sshSni = "bad host"),
            )?.contains("SNI") == true,
        )
    }

    @Test
    fun openVpnRelayAuthGlueSharedHelper() {
        // Relay httpHandshake uses this exact shared path:
        // expandPayload (with ovpn proxy creds) ->
        // insertProxyAuth -> ensureHttpTerminated. LF-only
        // payload must not glue the next header onto auth.
        val expanded = OpenVpnConfig.expandPayload(
            "CONNECT [host_port] [protocol][lf]" +
                "Host: [host][lf][lf]",
            OpenVpnConfig.Remote("vpn.example.com", 1194, "tcp"),
            "proxy.example.com", 8080, "",
            "puser", "ppass",
        )
        val auth = "Proxy-Authorization: Basic " +
            Base64.getEncoder().encodeToString(
                "puser:ppass".toByteArray(Charsets.UTF_8),
            )
        val glued = OpenVpnConfig.ensureHttpTerminated(
            OpenVpnConfig.insertProxyAuth(expanded, auth),
        )
        val lines = glued.split("\n").map { it.trimEnd('\r') }
        assertEquals(
            "CONNECT vpn.example.com:1194 HTTP/1.1", lines[0],
        )
        assertEquals(auth, lines[1])
        assertEquals("Host: vpn.example.com", lines[2])
        assertEquals("", lines[3])
    }

    @Test
    fun ws101RawSplitBanner() {
        FakeServer { socket ->
            readHead(socket)
            socket.outputStream.write(
                ("HTTP/1.1 101 Switching Protocols\r\n\r\n" +
                    "SS").toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(80)
            socket.outputStream.write(
                "H-2.0-split\r\n".toByteArray(),
            )
            socket.outputStream.flush()
            Thread.sleep(200)
            socket.close()
        }.use { server ->
            val dialed = SshDialer(
                profile(SshMode.WS, server.port),
            ).dial()
            assertEquals("SSH-2.0-split\r\n", readBanner(dialed))
            dialed.socket.close()
        }
    }

    @Test
    fun wsFramedGarbageNoBannerFails() {
        FakeServer { socket ->
            val head = readHead(socket)
            val key = head.lineSequence()
                .first { it.startsWith("Sec-WebSocket-Key:") }
                .substringAfter(':').trim()
            socket.outputStream.write(
                ("HTTP/1.1 101 Switching Protocols\r\n" +
                    "Sec-WebSocket-Accept: " +
                    SshDialer.wsAccept(key) + "\r\n\r\n")
                    .toByteArray(),
            )
            socket.outputStream.write(
                wsFrame(0x2, "not ssh at all\r\n".toByteArray()),
            )
            socket.outputStream.flush()
            socket.close()
        }.use { server ->
            expectDialFailure(
                profile(SshMode.WS, server.port),
                "banner",
            )
        }
    }

    // ---- SNI -------------------------------------------------------

    @Test
    fun sniInvalidAndIpAndEmptyRejected() {
        val base = profile(SshMode.WS_TLS, 443)
        expectDialFailure(
            base.copy(sshSni = "bad_host!"),
            "SNI hostname is not valid",
        )
        expectDialFailure(
            base.copy(sshSni = "127.0.0.1"),
            "SNI must be a hostname",
        )
        // Empty SNI + IP target: nothing valid to fall back to.
        expectDialFailure(base, "SNI")
        // Valid SNI passes validation (then fails to connect
        // to a closed loopback port, a different error).
        try {
            SshDialer(
                base.copy(sshSni = "example.com", sshPort = 1),
            ).dial()
            fail("connect should fail")
        } catch (e: Exception) {
            assertFalse(
                e.message?.contains("SNI") == true,
            )
        }
    }

    // ---- PendingSocket ---------------------------------------------

    @Test
    fun pendingSocketFeedsOverReadFirst() {
        FakeServer { socket ->
            socket.outputStream.write("DING".toByteArray())
            socket.outputStream.flush()
            Thread.sleep(300)
            socket.close()
        }.use { server ->
            val raw = Socket("::1", server.port)
            val pending = PendingSocket(
                raw, "PEN".toByteArray(),
            )
            assertTrue(pending.isConnected)
            assertEquals(server.port, pending.port)
            val buffer = ByteArray(7)
            var offset = 0
            pending.soTimeout = 5_000
            while (offset < buffer.size) {
                val read = pending.inputStream.read(
                    buffer, offset, buffer.size - offset,
                )
                assertTrue(read > 0)
                offset += read
            }
            assertEquals("PENDING", String(buffer))
            pending.close()
            assertTrue(raw.isClosed)
        }
    }

    // ---- IPv6 helpers ------------------------------------------------

    @Test
    fun ipv6ParsingAndAuthority() {
        assertArrayEquals(
            ByteArray(16).also { it[15] = 1 },
            OpenVpnConfig.parseIpv6("::1"),
        )
        assertEquals(
            "[2001:db8::1]:443",
            OpenVpnConfig.hostPort("2001:db8::1", 443),
        )
        assertEquals(
            "[::ffff:127.0.0.1]:22",
            OpenVpnConfig.hostPort("[::ffff:127.0.0.1]", 22),
        )
        assertTrue(OpenVpnConfig.parseIpv6("::ffff:127.0.0.1") != null)
        assertTrue(OpenVpnConfig.parseIpv6("1:2:3:4:5:6:7:8") != null)
        assertEquals(null, OpenVpnConfig.parseIpv6("1::2::3"))
        assertEquals(null, OpenVpnConfig.parseIpv6("example.com"))
        assertEquals(null, OpenVpnConfig.parseIpv4("999.1.1.1"))
        assertEquals(null, OpenVpnConfig.parseIpv4("010.0.0.1"))
    }
}
