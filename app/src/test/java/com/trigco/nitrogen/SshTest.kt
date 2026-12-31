package com.trigco.nitrogen

import com.trigco.nitrogen.core.Ed25519
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.SshConfig
import com.trigco.nitrogen.core.SshDialer
import com.trigco.nitrogen.core.SshEngine
import com.trigco.nitrogen.core.SshHostKeyPin
import com.trigco.nitrogen.core.UdpgwClient
import com.trigco.nitrogen.core.WsInputStream
import com.trigco.nitrogen.core.WsOutputStream
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelProfile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Socket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SshConfigTest {
    private fun profile(
        mode: SshMode = SshMode.DIRECT,
    ) = TunnelProfile(
        name = "Test SSH",
        profileType = ProfileType.SSH,
        profileSet = true,
        sshMode = mode,
        sshHost = "ssh.example.com",
        sshPort = 443,
        sshUsername = "user1",
        sshPassword = "secret",
    )

    @Test
    fun anyPortDirectValidates() {
        assertNull(SshConfig.validate(profile()))
        assertNull(
            SshConfig.validate(profile().copy(sshPort = 22)),
        )
        assertNull(
            SshConfig.validate(profile().copy(sshPort = 8443)),
        )
        assertNotNull(
            SshConfig.validate(profile().copy(sshPort = 0)),
        )
        assertTrue(profile().hasUsableCredentials)
        assertTrue(profile().isConfigured)
    }

    @Test
    fun everyModeHasLabelAndFieldRules() {
        assertEquals(12, SshMode.entries.size)
        for (mode in SshMode.entries) {
            assertTrue(SshConfig.modeLabel(mode).isNotBlank())
        }
        // Proxy modes refuse without proxy host/port.
        for (mode in SshConfig.proxyModes) {
            assertNotNull(
                mode.name,
                SshConfig.validate(profile(mode)),
            )
            assertNull(
                mode.name,
                SshConfig.validate(
                    profile(mode).copy(
                        sshProxyHost = "10.0.0.1",
                        sshProxyPort = 8080,
                        sshPayload = "CONNECT [host_port] " +
                            "HTTP/1.1[crlf][crlf]",
                        sshSni = "example.com",
                    ),
                ),
            )
        }
        // Payload modes refuse empty payload.
        assertNotNull(
            SshConfig.validate(
                profile(SshMode.HTTP_PROXY_PAYLOAD).copy(
                    sshProxyHost = "10.0.0.1", sshProxyPort = 80,
                ),
            ),
        )
        assertNotNull(
            SshConfig.validate(profile(SshMode.DIRECT_PAYLOAD)),
        )
        // SSL needs SNI or proxy host.
        assertNotNull(
            SshConfig.validate(profile(SshMode.SSL_SNI)),
        )
        assertNull(
            SshConfig.validate(
                profile(SshMode.SSL_SNI).copy(
                    sshSni = "example.com",
                ),
            ),
        )
        // SlowDNS needs DNS credential.
        assertNotNull(
            SshConfig.validate(profile(SshMode.SLOWDNS)),
        )
        assertNull(
            SshConfig.validate(
                profile(SshMode.SLOWDNS).copy(
                    sshDnsDomain = "v.example.com",
                    sshDnsPublicKey = "a".repeat(64),
                ),
            ),
        )
        // WS modes need only host/user/credential.
        for (mode in SshConfig.wsModes) {
            if (mode == SshMode.WS_PROXY) continue
            assertNull(mode.name, SshConfig.validate(profile(mode)))
        }
    }

    @Test
    fun payloadExpansionAllPlaceholders() {
        val p = profile(SshMode.HTTP_PROXY_PAYLOAD).copy(
            sshProxyHost = "proxy.example.com",
            sshProxyPort = 8080,
            sshSni = "sni.example.com",
            sshPayload = "CONNECT [host_port] [protocol][crlf]" +
                "Host: [ssh_host][crlf]X-P: [proxy_host_port]" +
                "[crlf]X-S: [sni][lf][split]UA: [ua][cr]" +
                "[delay_split][instant_split]end",
        )
        val expanded = SshConfig.expandPayload(p)
        assertTrue(
            expanded.startsWith(
                "CONNECT ssh.example.com:443 HTTP/1.1\r\n" +
                    "Host: ssh.example.com\r\n" +
                    "X-P: proxy.example.com:8080\r\n" +
                    "X-S: sni.example.com\n",
            ),
        )
        assertTrue(expanded.contains(OpenVpnConfig.SPLIT_MARKER))
        assertTrue(
            expanded.contains(OpenVpnConfig.DELAY_SPLIT_MARKER),
        )
        assertFalse(expanded.contains("[crlf]"))
        assertFalse(expanded.contains("[host]"))
        assertTrue(SshConfig.payloadLooksHttp(expanded))
        assertFalse(SshConfig.payloadLooksHttp("SSH-2.0-banner"))
    }

    @Test
    fun payload101Preset() {
        val (label, payload) = SshConfig.payloadPresets.first()
        assertTrue(label.contains("101"))
        val expanded = SshConfig.expandPayload(
            profile().copy(sshPayload = payload),
        )
        assertTrue(expanded.startsWith("GET / HTTP/1.1\r\n"))
        assertTrue(expanded.contains("Upgrade: websocket"))
        assertTrue(expanded.contains("Host: ssh.example.com"))
    }

    @Test
    fun parseLinks() {
        val a = SshConfig.parseLink(
            "ssh://user1:pass@ssh.example.com:8443",
        )
        assertEquals("ssh.example.com", a?.host)
        assertEquals(8443, a?.port)
        assertEquals("user1", a?.username)
        assertEquals("pass", a?.password)
        val b = SshConfig.parseLink("user1@ssh.example.com")
        assertEquals(22, b?.port)
        val c = SshConfig.parseLink(
            "ssh.example.com:443@user1:pass",
        )
        assertEquals("ssh.example.com", c?.host)
        assertEquals(443, c?.port)
        assertEquals("user1", c?.username)
        val d = SshConfig.parseLink(
            "ssh://user1:pass@ssh.example.com:443" +
                "?sni=www.youtube.com&mode=ssl&name=BD",
        )
        assertEquals("www.youtube.com", d?.sni)
        assertEquals(
            com.trigco.nitrogen.model.SshMode.SSL_SNI, d?.mode,
        )
        assertEquals("BD", d?.name)
        assertNull(SshConfig.parseLink("not a link"))
        assertNull(SshConfig.parseLink(""))
    }

    @Test
    fun fingerprintPinning() {
        val blob = byteArrayOf(1, 2, 3, 4, 5)
        val sha = SshConfig.fingerprintSha256(blob)
        assertTrue(sha.startsWith("SHA256:"))
        assertTrue(SshConfig.fingerprintMatches(sha, blob))
        assertTrue(
            SshConfig.fingerprintMatches(
                sha.removePrefix("SHA256:"), blob,
            ),
        )
        assertTrue(
            SshConfig.fingerprintMatches(
                SshConfig.fingerprintMd5Hex(blob), blob,
            ),
        )
        assertFalse(
            SshConfig.fingerprintMatches(sha, byteArrayOf(9)),
        )
        assertFalse(SshConfig.fingerprintMatches("", blob))
    }

    @Test
    fun privateKeyDetection() {
        assertTrue(
            SshConfig.looksLikePrivateKey(
                "-----BEGIN OPENSSH PRIVATE KEY-----\nabc\n" +
                    "-----END OPENSSH PRIVATE KEY-----",
            ),
        )
        assertFalse(SshConfig.looksLikePrivateKey("password123"))
        assertEquals(
            "OpenSSH",
            SshConfig.privateKeyKind(
                "-----BEGIN OPENSSH PRIVATE KEY-----",
            ),
        )
    }

    @Test
    fun connectionsClamp() {
        assertEquals(
            1, SshConfig.connections(profile()),
        )
        assertEquals(
            2,
            SshConfig.connections(
                profile().copy(sshConnections = 2),
            ),
        )
        assertEquals(
            4,
            SshConfig.connections(
                profile().copy(sshConnections = 4),
            ),
        )
        assertEquals(
            1,
            SshConfig.connections(
                profile().copy(sshConnections = 3),
            ),
        )
    }
}

class Ed25519Test {
    private fun hex(s: String): ByteArray =
        s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun crossImplementationVector() {
        // Vector generated with Go stdlib crypto/ed25519
        // (independent implementation), seed 00..1f.
        val seed = hex(
            "000102030405060708090a0b0c0d0e0f" +
                "101112131415161718191a1b1c1d1e1f",
        )
        val public = Ed25519.publicKey(seed)
        assertEquals(
            "03a107bff3ce10be1d70dd18e74bc099" +
                "67e4d6309ba50d5f1ddc8664125531b8",
            public.joinToString("") { "%02x".format(it) },
        )
        val signature = Ed25519.sign(seed, ByteArray(0))
        assertEquals(
            "9ca53579530654d5c3df77089ef45eda" +
                "613e2fedf670e96bedac4639504e5845" +
                "ef4b95d5793077233dd16817b2532e9c" +
                "5525872a73a4ad74b759369a9e05c102",
            signature.joinToString("") { "%02x".format(it) },
        )
        assertTrue(
            Ed25519.verify(public, ByteArray(0), signature),
        )
        assertFalse(
            Ed25519.verify(public, byteArrayOf(1), signature),
        )
    }

    @Test
    fun signVerifyRoundTrip() {
        val seed = ByteArray(32) { (it * 7 + 1).toByte() }
        val public = Ed25519.publicKey(seed)
        val message = "SSH-2.0-test".toByteArray()
        val signature = Ed25519.sign(seed, message)
        assertTrue(Ed25519.verify(public, message, signature))
        val tampered = signature.copyOf()
        tampered[10] = (tampered[10].toInt() xor 1).toByte()
        assertFalse(Ed25519.verify(public, message, tampered))
    }
}

class WsFramingTest {
    @Test
    fun auto101PayloadShape() {
        // ssh-ws TLS fronts close if first bytes are late;
        // the auto payload must be a complete 101 request.
        assertEquals(
            "GET / HTTP/1.1\r\nHost: www.youtube.com\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n\r\n",
            SshDialer.auto101Payload("www.youtube.com"),
        )
    }

    @Test
    fun wsAcceptRfc6455() {
        // RFC 6455 example.
        assertEquals(
            "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
            SshDialer.wsAccept("dGhlIHNhbXBsZSBub25jZQ=="),
        )
    }

    @Test
    fun maskedClientFrameRoundTrip() {
        val out = ByteArrayOutputStream()
        WsOutputStream(out).write("hello ssh".toByteArray())
        val frame = out.toByteArray()
        // FIN+binary, masked bit set.
        assertEquals(0x82, frame[0].toInt() and 0xFF)
        assertTrue(frame[1].toInt() and 0x80 != 0)
        // Feed it back through the reader (masked server
        // frames are unmasked too).
        val socket = Socket()
        val input = WsInputStream(socket, frame)
        val read = ByteArray(9)
        var offset = 0
        while (offset < read.size) {
            val n = input.read(read, offset, read.size - offset)
            assertTrue(n > 0)
            offset += n
        }
        assertEquals("hello ssh", String(read))
    }

    @Test
    fun serverFrameFragmentationAndPing() {
        // Two unmasked binary frames + ping frame between.
        fun frame(opcode: Int, payload: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(0x80 or opcode)
            out.write(payload.size)
            out.write(payload)
            return out.toByteArray()
        }
        val bytes = frame(0x2, "SSH-".toByteArray()) +
            frame(0x9, byteArrayOf(1)) +
            frame(0x0, "2.0".toByteArray()) +
            frame(0x8, ByteArray(0))
        // Ping reply writes to socket output; unconnected
        // socket throws there and is swallowed by design.
        val input = WsInputStream(Socket(), bytes)
        val all = ByteArrayOutputStream()
        val buffer = ByteArray(64)
        while (true) {
            val n = try {
                input.read(buffer)
            } catch (_: Exception) {
                -1
            }
            if (n < 0) break
            all.write(buffer, 0, n)
        }
        assertEquals("SSH-2.0", String(all.toByteArray()))
    }
}

class UdpgwTest {
    @Test
    fun encodeDecodeIpv4() {
        val address = InetAddress.getByName("8.8.8.8")
        val payload = byteArrayOf(0x12, 0x34, 1, 0)
        val frame = UdpgwClient.encodePacket(
            connId = 0x1234, address = address, port = 53,
            payload = payload, rebind = true,
        )
        // size LE = 3+4+2+4 = 13
        assertEquals(13, frame[0].toInt() and 0xFF)
        assertEquals(0, frame[1].toInt() and 0xFF)
        val flags = frame[2].toInt() and 0xFF
        assertTrue(flags and UdpgwClient.FLAG_REBIND != 0)
        assertTrue(flags and UdpgwClient.FLAG_DNS != 0)
        assertTrue(flags and UdpgwClient.FLAG_IPV6 == 0)
        val decoded = UdpgwClient.decodeBody(
            frame.copyOfRange(2, frame.size),
        )
        assertNotNull(decoded)
        assertEquals(0x1234, decoded!!.connId)
        assertEquals("8.8.8.8", decoded.address.hostAddress)
        assertEquals(53, decoded.port)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun encodeDecodeIpv6AndKeepalive() {
        val address = InetAddress.getByName("2001:4860:4860::8888")
        val frame = UdpgwClient.encodePacket(
            7, address, 443, byteArrayOf(9),
        )
        val decoded = UdpgwClient.decodeBody(
            frame.copyOfRange(2, frame.size),
        )
        assertNotNull(decoded)
        assertTrue(
            decoded!!.flags and UdpgwClient.FLAG_IPV6 != 0,
        )
        assertEquals(443, decoded.port)
        assertArrayEquals(byteArrayOf(9), decoded.payload)
        val keepalive = UdpgwClient.encodeKeepalive()
        assertEquals(3, keepalive[0].toInt() and 0xFF)
        assertTrue(
            keepalive[2].toInt() and
                UdpgwClient.FLAG_KEEPALIVE != 0,
        )
    }
}

class SshNitTest {
    private fun sshProfile() = TunnelProfile(
        name = "Locked SSH",
        profileType = ProfileType.SSH,
        profileSet = true,
        profileCustomized = true,
        sshMode = SshMode.WS_TLS,
        sshHost = "ssh.example.com",
        sshPort = 443,
        sshUsername = "user1",
        sshPassword = "secret",
        sshHostKeyFingerprint = "SHA256:abc",
        sshSni = "example.com",
        sshWsHost = "ws.example.com",
        sshWsPath = "/ssh",
        sshUdpgwPort = 7300,
        sshConnections = 2,
        note = "note",
    )

    @Test
    fun plainNitRoundTripV6() {
        val bytes = ProfileNit.encode(
            sshProfile(), locked = false, password = null,
        )
        val decoded = ProfileNit.decode(bytes, null)
        assertTrue(decoded.isSsh)
        assertEquals(SshMode.WS_TLS, decoded.sshMode)
        assertEquals("ssh.example.com", decoded.sshHost)
        assertEquals(443, decoded.sshPort)
        assertEquals("user1", decoded.sshUsername)
        assertEquals("secret", decoded.sshPassword)
        assertEquals("/ssh", decoded.sshWsPath)
        assertEquals(7300, decoded.sshUdpgwPort)
        assertEquals(2, decoded.sshConnections)
        assertTrue(decoded.hasUsableCredentials)
    }

    @Test
    fun lockedNitRoundTripHidesAndConnects() {
        val bytes = ProfileNit.encode(
            sshProfile(), locked = true, password = null,
        )
        val decoded = ProfileNit.decode(bytes, null)
        assertTrue(decoded.isSsh)
        assertTrue(decoded.locked)
        assertEquals("ssh.example.com", decoded.sshHost)
        assertEquals("Locked · SSH", decoded.kindLabel)
        assertTrue(decoded.isConfigured)
    }

    @Test
    fun slowDnsNitRoundTrip() {
        val profile = sshProfile().copy(
            sshMode = SshMode.SLOWDNS,
            sshDnsDomain = "ns.example.com",
            sshDnsPublicKey = "b".repeat(64),
            sshDnsTransport = Transport.DOH,
        )
        val decoded = ProfileNit.decode(
            ProfileNit.encode(profile, locked = true, password = null),
            null,
        )
        assertEquals(SshMode.SLOWDNS, decoded.sshMode)
        assertEquals("ns.example.com", decoded.sshDnsDomain)
        assertEquals(Transport.DOH, decoded.sshDnsTransport)
        assertTrue(decoded.hasUsableCredentials)
    }
}

class SlowDnsTransportTest {
    private fun slowProfile() = TunnelProfile(
        name = "Slow", profileType = ProfileType.SSH,
        profileSet = true, sshMode = SshMode.SLOWDNS,
        sshHost = "ssh.example.com", sshPort = 22,
        sshUsername = "user1", sshPassword = "secret",
        sshDnsDomain = "ns.example.com",
        sshDnsPublicKey = "c".repeat(64),
        // Inherited Nitrogen DNS tuning must NOT leak in.
        mtu = 1400, bufferSizeKb = 4096, dnsWorkers = 300,
        recordTypes = setOf("NULL", "CAA"),
    )

    @Test
    fun compatJsonShape() {
        val cfg = SshConfig.slowDnsTransport(slowProfile())
        assertTrue(cfg.dnsttCompat)
        assertEquals(listOf("txt"), cfg.recordTypes)
        assertEquals(0, cfg.mtu)
        assertEquals(0, cfg.bufferSizeKB)
        assertEquals(0, cfg.dnsWorkers)
        assertEquals("8.8.8.8", cfg.resolver)
        assertEquals("udp", cfg.transport)
        assertEquals(20, cfg.connectTimeoutSeconds)
    }

    @Test
    fun resolverAndTransportPreserved() {
        val cfg = SshConfig.slowDnsTransport(
            slowProfile().copy(
                sshDnsResolver = "1.1.1.1",
                sshDnsTransport = Transport.DOT,
            ),
        )
        assertEquals("1.1.1.1", cfg.resolver)
        assertEquals("dot", cfg.transport)
    }

    @Test
    fun unknownTransportRejected() {
        assertNull(SshConfig.parseDnsTransport("carrier-pigeon"))
        assertNull(SshConfig.parseDnsTransport("tcp"))
        assertEquals(
            Transport.UDP, SshConfig.parseDnsTransport(""),
        )
        assertNotNull(
            SshConfig.validate(
                slowProfile().copy(
                    sshDnsTransport = Transport.TCP,
                ),
            ),
        )
    }
}

class X25519Test {
    @Test
    fun rfc7748AliceVector() {
        val priv = byteArrayOf(
            0x77, 0x07, 0x6d, 0x0a, 0x73, 0x18, 0xa5.toByte(),
            0x7d, 0x3c, 0x16, 0xc1.toByte(), 0x72, 0x51, 0xb2.toByte(),
            0x66, 0x45, 0xdf.toByte(), 0x4c, 0x2f, 0x87.toByte(),
            0xeb.toByte(), 0xc0.toByte(), 0x99.toByte(), 0x2a,
            0xb1.toByte(), 0x77, 0xfb.toByte(), 0xa5.toByte(),
            0x1d, 0xb9.toByte(), 0x2c, 0x2a,
        )
        val pub = com.trigco.nitrogen.core.X25519.publicKey(priv)
        val expected = byteArrayOf(
            0x85.toByte(), 0x20, 0xf0.toByte(), 0x09, 0x89.toByte(),
            0x30, 0xa7.toByte(), 0x54, 0x74, 0x8b.toByte(),
            0x7d, 0xdc.toByte(), 0xb4.toByte(), 0x3e, 0xf7.toByte(),
            0x5a, 0x0d, 0xbf.toByte(), 0x3a, 0x0d, 0x26, 0x38,
            0x1a, 0xf4.toByte(), 0xeb.toByte(), 0xa4.toByte(),
            0xa9.toByte(), 0x8e.toByte(), 0xaa.toByte(),
            0x9b.toByte(), 0x4e, 0x6a,
        )
        assertArrayEquals(expected, pub)
    }
}


class X25519VectorTest {
    private fun hex(s: String): ByteArray =
        s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ByteArray.hex(): String =
        joinToString("") { "%02x".format(it) }

    @Test
    fun rfc7748Section52Vectors() {
        val x25519 = com.trigco.nitrogen.core.X25519
        assertEquals(
            "c3da55379de9c6908e94ea4df28d084f" +
                "32eccf03491c71f754b4075577a28552",
            x25519.compute(
                hex(
                    "a546e36bf0527c9d3b16154b82465edd" +
                        "62144c0ac1fc5a18506a2244ba449ac4",
                ),
                hex(
                    "e6db6867583030db3594c1a424b15f7c" +
                        "726624ec26b3353b10a903a6d0ab1c4c",
                ),
            ).hex(),
        )
        assertEquals(
            "901d967415bf420ea2ceb83e1a256b2d" +
                "d6ce6bacdfe1cf5d1ef9517061435324",
            x25519.compute(
                hex(
                    "4b66e9d4d1b4673c5ad22691957d6af5" +
                        "c11b6421e0ea01d42ca1413e36315f2b",
                ),
                hex(
                    "e5210f12786811d3f4b7959d0538ae2c" +
                        "31dbe7106fc03c3efc4cd549c715a493",
                ),
            ).hex(),
        )
    }

    @Test
    fun sharedSecretIsSymmetric() {
        val x25519 = com.trigco.nitrogen.core.X25519
        val alicePriv = hex(
            "77076d0a7318a57d3c16c17251b26645" +
                "df4c2f87ebc0992ab177fba51db92c2a",
        )
        val bobPriv = hex(
            "a546e36bf0527c9d3b16154b82465edd" +
                "62144c0ac1fc5a18506a2244ba449ac4",
        )
        val alicePub = x25519.publicKey(alicePriv)
        val bobPub = x25519.publicKey(bobPriv)
        assertArrayEquals(
            x25519.compute(alicePriv, bobPub),
            x25519.compute(bobPriv, alicePub),
        )
    }
}

/**
 * minSdk is 26 but compileSdk is 35 with no core-library
 * desugaring, so a Java 9+/API 33+ reference compiles fine
 * and only crashes on old devices (the BigInteger TWO
 * field did exactly that during SSH kex on Android 8.1).
 * Lint NewApi is not part of the compile gate, so guard
 * the known crash-class tokens in main sources here.
 * Kotlin-stdlib extensions with the same names as Java 11
 * String methods (isBlank/lines/repeat) are safe and are
 * deliberately not listed.
 */
class Api26CompatGuardTest {
    @Test
    fun noNewerThanApi26JavaApisInMainSources() {
        val roots = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
        )
        val root = roots.firstOrNull { it.isDirectory }
        assertNotNull(
            "main source root not found from " +
                File(".").absolutePath,
            root,
        )
        val banned = listOf(
            "BigInteger." + "TWO",
            "List.of(", "Set.of(", "Map.of(",
            "List.copyOf(", "Set.copyOf(", "Map.copyOf(",
            "HexFormat", "readAllBytes", ".transferTo(",
            "requireNonNullElse", "orElseThrow()",
            "java.nio.file",
        )
        val blockComment = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
        val hits = mutableListOf<String>()
        root!!.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java") }
            .forEach { file ->
                val code = file.readText()
                    .replace(blockComment, "")
                    .lines()
                    .joinToString("\n") { it.substringBefore("//") }
                for (token in banned) {
                    if (token in code) {
                        hits += "${file.path}: $token"
                    }
                }
            }
        assertTrue(
            "API>26 crash-class tokens in main sources: $hits",
            hits.isEmpty(),
        )
    }
}

/**
 * Engine auth/host-key/reconnect policy: TOFU pin state,
 * private-key preflight (no silent password fallback),
 * keyboard-interactive answers, algorithm order, backoff.
 * Keys below are throwaway unit-test-only keys.
 */
class SshEngineTest {

    private val edKey = """
        -----BEGIN OPENSSH PRIVATE KEY-----
        b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW
        QyNTUxOQAAACAyATUKj1qBKJGR3HR+d4c+IGgV6qgg0FhMPskJFTGdmQAAAKDzX6Ng81+j
        YAAAAAtzc2gtZWQyNTUxOQAAACAyATUKj1qBKJGR3HR+d4c+IGgV6qgg0FhMPskJFTGdmQ
        AAAEBPhh7evZ3G6LY5KEZo+4G0i83OA0miiDKoeULHr/Ui4zIBNQqPWoEokZHcdH53hz4g
        aBXqqCDQWEw+yQkVMZ2ZAAAAF25pdHJvZ2VuLXVuaXQtdGVzdC1vbmx5AQIDBAUG
        -----END OPENSSH PRIVATE KEY-----
    """.trimIndent()

    @Test
    fun tofuFirstSeenPersistsAndParallelMustAgree() {
        val keyA = byteArrayOf(1, 2, 3, 4)
        val keyB = byteArrayOf(9, 9, 9, 9)
        var persisted: String? = null
        val pin = SshHostKeyPin("") { fingerprint, _ ->
            persisted = fingerprint
            true
        }
        assertEquals(SshHostKeyPin.Result.OK, pin.check(keyA))
        // Parallel session presenting a different key blocks.
        assertEquals(
            SshHostKeyPin.Result.MISMATCH, pin.check(keyB),
        )
        assertEquals(SshHostKeyPin.Result.OK, pin.check(keyA))
        assertTrue(pin.confirmPersisted())
        assertEquals(SshConfig.fingerprintSha256(keyA), persisted)
        // After persisting, the pin is in force.
        assertEquals(
            SshHostKeyPin.Result.MISMATCH, pin.check(keyB),
        )
        assertEquals(SshHostKeyPin.Result.OK, pin.check(keyA))
        assertTrue(pin.confirmPersisted())
    }

    @Test
    fun tofuWithoutPersistenceFailsClosed() {
        val key = byteArrayOf(1, 2, 3)
        // No callback at all.
        val noCallback = SshHostKeyPin("", null)
        assertEquals(
            SshHostKeyPin.Result.OK, noCallback.check(key),
        )
        assertFalse(noCallback.confirmPersisted())
        // Callback reports failure / throws.
        assertFalse(
            SshHostKeyPin("") { _, _ -> false }.apply {
                check(key)
            }.confirmPersisted(),
        )
        assertFalse(
            SshHostKeyPin("") { _, _ -> error("disk") }.apply {
                check(key)
            }.confirmPersisted(),
        )
    }

    @Test
    fun existingPinMustMatchAndNeedsNoPersist() {
        val key = byteArrayOf(5, 6, 7, 8)
        val pin = SshHostKeyPin(
            SshConfig.fingerprintSha256(key), null,
        )
        assertEquals(SshHostKeyPin.Result.OK, pin.check(key))
        assertTrue(pin.confirmPersisted())
        assertEquals(
            SshHostKeyPin.Result.MISMATCH,
            pin.check(byteArrayOf(1)),
        )
        // MD5-form pin also matches.
        val md5Pin = SshHostKeyPin(
            SshConfig.fingerprintMd5Hex(key), null,
        )
        assertEquals(SshHostKeyPin.Result.OK, md5Pin.check(key))
        assertTrue(md5Pin.confirmPersisted())
    }

    @Test
    fun failedRoundDiscardsUnpersistedCandidate() {
        val pin = SshHostKeyPin("") { _, _ -> true }
        assertEquals(
            SshHostKeyPin.Result.OK, pin.check(byteArrayOf(1)),
        )
        pin.discardCandidateIfUnpersisted()
        // A later round may TOFU a different key; within a
        // round agreement is still enforced above.
        assertEquals(
            SshHostKeyPin.Result.OK, pin.check(byteArrayOf(2)),
        )
        assertTrue(pin.confirmPersisted())
        pin.discardCandidateIfUnpersisted()
        assertEquals(
            SshHostKeyPin.Result.MISMATCH,
            pin.check(byteArrayOf(1)),
        )
    }

    @Test
    fun corruptPrivateKeyIsFatalNotPasswordFallback() {
        val corrupt = "-----BEGIN OPENSSH PRIVATE KEY-----\n" +
            "aGVsbG8gd29ybGQ=\n" +
            "-----END OPENSSH PRIVATE KEY-----"
        try {
            SshEngine.validatePrivateKey(corrupt, "")
            fail("corrupt key must throw")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("private key"))
            assertTrue(
                e.message!!.contains("password fallback"),
            )
        }
        // Valid key parses.
        SshEngine.validatePrivateKey(edKey, "")
    }

    @Test
    fun encryptedKeyPassphraseChecked() {
        // Throwaway unit-test-only encrypted EC key,
        // passphrase "test-pass-123".
        val encrypted = """
            -----BEGIN OPENSSH PRIVATE KEY-----
            b3BlbnNzaC1rZXktdjEAAAAACmFlczI1Ni1jdHIAAAAGYmNyeXB0AAAAGAAAABAKZsaI1u
            unpwHgw1LQkBubAAAAGAAAAAEAAABoAAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlz
            dHAyNTYAAABBBLlEiGZGGqJ14mFdljJjMOXCkBtuMdKk9UHJN2bVdfOMbIVL2uzh/tm/LJ
            BCPmWdTG3ilK84R6M2mzb9wyvB4ocAAACwuMp6qK00ZFMWyXvA8bw71ri5AWEtxxP4D5lY
            amtnK3QcxF05ypXCRynBHGYxzNS4KreWv6bug2E+EKcVH+PE7cSxT5r8nSBAM3SLXd3Bz9
            1ziw4VeH1fL8XER1oTOHd6gw3qn36c1yP82+AceyUyA5jfLjDNxoLD892NxujONRqLmQKi
            47omZVMcdmaL6gYqgZq9ylSCtger0HIe0b8i1g86O0+sM5DzT9T2YKlwEG0=
            -----END OPENSSH PRIVATE KEY-----
        """.trimIndent()
        SshEngine.validatePrivateKey(encrypted, "test-pass-123")
        for (bad in listOf("", "wrong-pass")) {
            try {
                SshEngine.validatePrivateKey(encrypted, bad)
                fail("bad passphrase must throw")
            } catch (e: IllegalStateException) {
                assertTrue(e.message!!.contains("passphrase"))
            }
        }
    }

    @Test
    fun authMethodOrder() {
        assertEquals(
            "publickey,password,keyboard-interactive",
            SshEngine.authMethods(true, true),
        )
        assertEquals(
            "publickey", SshEngine.authMethods(true, false),
        )
        assertEquals(
            "password,keyboard-interactive",
            SshEngine.authMethods(false, true),
        )
    }

    @Test
    fun keyboardInteractiveOnlyAnswersPasswordPrompt() {
        assertArrayEquals(
            arrayOf("secret"),
            SshEngine.keyboardInteractiveAnswers(
                "secret", 1, booleanArrayOf(false), 0,
            ),
        )
        // Echo prompt is not a password field.
        assertNull(
            SshEngine.keyboardInteractiveAnswers(
                "secret", 1, booleanArrayOf(true), 0,
            ),
        )
        // Multi-prompt (OTP etc.) never gets the password.
        assertNull(
            SshEngine.keyboardInteractiveAnswers(
                "secret", 2, booleanArrayOf(false, false), 0,
            ),
        )
        assertNull(
            SshEngine.keyboardInteractiveAnswers(
                "", 1, booleanArrayOf(false), 0,
            ),
        )
        // Attempt cap.
        assertNull(
            SshEngine.keyboardInteractiveAnswers(
                "secret", 1, booleanArrayOf(false),
                SshEngine.MAX_AUTH_PROMPTS,
            ),
        )
    }

    @Test
    fun legacySshRsaOfferedLastNotFirst() {
        for (algorithms in listOf(
            SshEngine.HOST_KEY_ALGORITHMS,
            SshEngine.PUBKEY_ALGORITHMS,
        )) {
            val parts = algorithms.split(",")
            assertEquals("ssh-rsa", parts.last())
            assertTrue(
                parts.indexOf("rsa-sha2-256") <
                    parts.indexOf("ssh-rsa"),
            )
            assertEquals("ssh-ed25519", parts.first())
        }
        assertTrue(
            SshEngine.KEX_ALGORITHMS
                .endsWith("diffie-hellman-group14-sha1"),
        )
    }

    @Test
    fun reconnectBackoffCapsAtSixtySeconds() {
        assertEquals(3_000L, SshEngine.backoffMs(1))
        assertEquals(6_000L, SshEngine.backoffMs(2))
        assertEquals(12_000L, SshEngine.backoffMs(3))
        assertEquals(60_000L, SshEngine.backoffMs(10))
        assertEquals(60_000L, SshEngine.backoffMs(100))
    }
}
