package matrix

import com.trigco.nitrogen.core.Ed25519
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.SshConfig
import com.trigco.nitrogen.core.SshDialer
import com.trigco.nitrogen.core.SshEngine
import com.trigco.nitrogen.core.UdpgwClient
import com.trigco.nitrogen.core.WsInputStream
import com.trigco.nitrogen.core.WsOutputStream
import com.trigco.nitrogen.core.X25519
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelProfile
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import kotlin.concurrent.thread

/**
 * Automated SSH interop matrix: runs the production
 * SshEngine/SshDialer (compiled from app sources) against
 * local Go test servers for every SSH mode, verifying real
 * bytes through engine SOCKS5 -> SSH direct-tcpip -> echo.
 * Args: ports.json workdir-with-keys
 */
object Matrix {
    private lateinit var ports: Map<String, Int>
    private lateinit var work: File
    private var pass = 0
    private var fail = 0
    private var skip = 0
    private val failures = mutableListOf<String>()

    private fun port(name: String): Int =
        ports[name] ?: error("no port $name")

    private fun obs(name: String): String = try {
        URL(
            "http://127.0.0.1:${port("control")}/obs?name=$name",
        ).readText()
    } catch (e: Exception) {
        "<obs error ${e.message}>"
    }

    private fun resetObs(name: String) {
        try {
            URL(
                "http://127.0.0.1:${port("control")}" +
                    "/reset?name=$name",
            ).readText()
        } catch (_: Exception) {
        }
    }

    private fun case(
        name: String,
        expectFail: Boolean = false,
        block: () -> String,
    ) {
        val only = System.getenv("MATRIX_ONLY")
        if (only != null && !Regex(only).containsMatchIn(name)) {
            skip++
            return
        }
        val started = System.currentTimeMillis()
        try {
            val detail = block()
            val ms = System.currentTimeMillis() - started
            if (expectFail) {
                fail++
                failures += "$name: expected failure but passed"
                println("FAIL $name (${ms}ms) expected failure, got: $detail")
            } else {
                pass++
                println("PASS $name (${ms}ms) $detail")
            }
        } catch (e: Throwable) {
            val ms = System.currentTimeMillis() - started
            val msg = generateSequence(e) { it.cause }
                .joinToString(" <- ") {
                    "${it.javaClass.simpleName}: ${it.message}"
                }
            if (expectFail) {
                pass++
                println("PASS $name (${ms}ms) failed as expected: $msg")
            } else {
                fail++
                failures += "$name: $msg"
                println("FAIL $name (${ms}ms) $msg")
            }
        }
    }

    private fun base(
        mode: SshMode = SshMode.DIRECT,
        host: String = "127.0.0.1",
        sshPort: Int = port("sshEd"),
        configure: TunnelProfile.() -> TunnelProfile = { this },
    ): TunnelProfile = TunnelProfile(
        profileType = ProfileType.SSH,
        sshMode = mode,
        sshHost = host,
        sshPort = sshPort,
        sshUsername = "nitro",
        sshPassword = "test-pass-123",
    ).configure()

    /** Start engine, push [bytes] through SOCKS->SSH->echo. */
    private fun engineEcho(
        profile: TunnelProfile,
        bytes: Int = 65_536,
        transportPort: Int = 0,
    ): String {
        val engine = SshEngine(profile, null, transportPort,
            onHostKeyPin = { _, _ -> true })
        try {
            engine.start()
            val pattern = ByteArray(bytes) { (it * 31 % 251).toByte() }
            val got = socksEcho(pattern)
            check(got.contentEquals(pattern)) {
                "echo mismatch ${got.size} vs ${pattern.size}"
            }
            return "echo ${bytes}B fp=${engine.seenFingerprint}"
        } finally {
            engine.stop()
            Thread.sleep(150)
        }
    }

    private fun socksEcho(pattern: ByteArray): ByteArray {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", 1080), 10_000)
            s.soTimeout = 30_000
            val out = s.outputStream
            val inp = s.inputStream
            out.write(byteArrayOf(5, 1, 0)); out.flush()
            check(readExact(inp, 2).contentEquals(byteArrayOf(5, 0))) {
                "socks greeting refused"
            }
            val echoPort = port("echo")
            out.write(
                byteArrayOf(
                    5, 1, 0, 1, 127, 0, 0, 1,
                    (echoPort ushr 8).toByte(), echoPort.toByte(),
                ),
            )
            out.flush()
            val reply = readExact(inp, 10)
            check(reply[1].toInt() == 0) {
                "socks connect code ${reply[1]}"
            }
            val writer = thread {
                out.write(pattern); out.flush()
            }
            val got = readExact(inp, pattern.size)
            writer.join(10_000)
            return got
        }
    }

    private fun readExact(
        inp: java.io.InputStream,
        n: Int,
    ): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = inp.read(buf, off, n - off)
            check(r >= 0) { "EOF at $off/$n" }
            off += r
        }
        return buf
    }

    private fun key(name: String): String =
        File(work, name).readText()

    @JvmStatic
    fun main(args: Array<String>) {
        val json = File(args[0]).readText()
        ports = Regex("\"(\\w+)\":(\\d+)").findAll(json)
            .associate { it.groupValues[1] to it.groupValues[2].toInt() }
        work = File(args[1])
        println("ports=$ports sdk=${android.os.Build.VERSION.SDK_INT}")

        // ---------- unit: payload / config ----------
        case("unit-placeholders") {
            val p = base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshPayload = "[method] [host_port] [protocol][crlf]" +
                        "Host: [host][crlf]P: [proxy_host_port] " +
                        "[proxy_host] [proxy_port] [sni] [ua] " +
                        "[ssh_host] [ssh_port] [ssh_host_port][lf][cr]" +
                        "[split]A[instant_split]B[delay_split]C",
                    sshProxyHost = "proxy.local", sshProxyPort = 8080,
                    sshSni = "sni.local",
                )
            }
            val expanded = SshConfig.expandPayload(p)
            val want = "CONNECT 127.0.0.1:${port("sshEd")} HTTP/1.1\r\n" +
                "Host: 127.0.0.1\r\nP: proxy.local:8080 " +
                "proxy.local 8080 sni.local Mozilla/5.0 " +
                "127.0.0.1 ${port("sshEd")} 127.0.0.1:${port("sshEd")}\n\r" +
                "\u0001A\u0001B\u0002C"
            check(expanded == want) {
                "expanded=${expanded.replace("\u0001", "<S>").replace("\u0002", "<D>")}"
            }
            "all placeholders exact"
        }
        case("unit-presets-expand") {
            for ((name, tpl) in SshConfig.payloadPresets) {
                val p = base(SshMode.HTTP_PROXY_PAYLOAD) {
                    copy(sshPayload = tpl)
                }
                val e = SshConfig.expandPayload(p)
                check(!e.contains("[host") && !e.contains("[crlf]")) {
                    "$name left placeholder: $e"
                }
                check(SshConfig.payloadLooksHttp(e)) {
                    "$name not http-looking"
                }
            }
            "${SshConfig.payloadPresets.size} presets"
        }
        case("unit-validate") {
            check(SshConfig.validate(base()) == null)
            check(SshConfig.validate(base { copy(sshHost = "") }) != null)
            check(
                SshConfig.validate(
                    base(SshMode.SOCKS5_PROXY),
                ) != null,
            ) { "socks5 without proxy must fail" }
            check(
                SshConfig.validate(
                    base(SshMode.SLOWDNS) {
                        copy(
                            sshDnsDomain = "t.example.com",
                            sshDnsPublicKey = "a".repeat(64),
                            sshDnsTransport = Transport.TCP,
                        )
                    },
                ) != null,
            ) { "slowdns TCP must fail" }
            check(
                SshConfig.validate(
                    base(SshMode.SLOWDNS) {
                        copy(
                            sshDnsDomain = "t.example.com",
                            sshDnsPublicKey = "a".repeat(64),
                        )
                    },
                ) == null,
            )
            "validate matrix ok"
        }
        case("unit-slowdns-contract") {
            val t = SshConfig.slowDnsTransport(
                base(SshMode.SLOWDNS) {
                    copy(
                        sshDnsDomain = " t.example.com ",
                        sshDnsPublicKey = "b".repeat(64),
                    )
                },
            )
            check(t.dnsttCompat && t.recordTypes == listOf("txt"))
            check(t.resolver == "8.8.8.8" && t.transport == "udp")
            check(t.domain == "t.example.com" && t.mtu == 0)
            "dnsttCompat+TXT+default resolver"
        }
        case("unit-parse-link") {
            val a = SshConfig.parseLink(
                "ssh://nitro:p%40ss@ssh.example.com:2222?sni=x.com&mode=ssl",
            )!!
            check(a.host == "ssh.example.com" && a.port == 2222)
            check(a.username == "nitro" && a.password == "p@ss")
            check(a.sni == "x.com" && a.mode == SshMode.SSL_SNI)
            val b = SshConfig.parseLink(
                "ssh.example.com:443@nitro:secret",
            )!!
            check(b.host == "ssh.example.com" && b.port == 443)
            check(b.username == "nitro" && b.password == "secret")
            check(SshConfig.modeFromName("ws-tls") == SshMode.WS_TLS)
            check(SshConfig.modeFromName("slowdns") == SshMode.SLOWDNS)
            "ssh:// + injector order + modes"
        }
        case("unit-ed25519-x25519") {
            val seed = ByteArray(32) { it.toByte() }
            val pub = Ed25519.publicKey(seed)
            val msg = "matrix".toByteArray()
            val sig = Ed25519.sign(seed, msg)
            check(Ed25519.verify(pub, msg, sig))
            check(!Ed25519.verify(pub, "tamper".toByteArray(), sig))
            // RFC 7748 test vector.
            fun hex(s: String) = s.chunked(2)
                .map { it.toInt(16).toByte() }.toByteArray()
            val out = X25519.compute(
                hex("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"),
                hex("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c"),
            )
            check(
                out.joinToString("") { "%02x".format(it) } ==
                    "c3da55379de9c6908e94ea4df28d084f" +
                    "32eccf03491c71f754b4075577a28552",
            ) { "x25519 vector mismatch" }
            "ed25519 sign/verify + x25519 RFC7748"
        }
        case("unit-ws-frames") {
            // Crafted server frames: fragmented, masked,
            // 127-length, ping (must pong), text+binary.
            val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val client = Socket("127.0.0.1", server.localPort)
            val peer = server.accept()
            val big = ByteArray(70_000) { (it % 253).toByte() }
            val frames = ByteArrayOutputStream()
            fun frame(op: Int, payload: ByteArray, fin: Boolean = true, mask: Boolean = false) {
                frames.write((if (fin) 0x80 else 0) or op)
                val m = if (mask) 0x80 else 0
                when {
                    payload.size < 126 -> frames.write(m or payload.size)
                    payload.size <= 0xFFFF -> {
                        frames.write(m or 126)
                        frames.write(payload.size ushr 8)
                        frames.write(payload.size)
                    }
                    else -> {
                        frames.write(m or 127)
                        for (s in 56 downTo 0 step 8) {
                            frames.write((payload.size.toLong() ushr s).toInt())
                        }
                    }
                }
                if (mask) {
                    val k = byteArrayOf(1, 2, 3, 4)
                    frames.write(k)
                    frames.write(
                        ByteArray(payload.size) {
                            (payload[it].toInt() xor k[it % 4].toInt()).toByte()
                        },
                    )
                } else {
                    frames.write(payload)
                }
            }
            frame(0x9, "pingdata".toByteArray())
            frame(0x2, "SSH-".toByteArray(), fin = false)
            frame(0x0, "2.0-test\r\n".toByteArray())
            frame(0x2, "masked".toByteArray(), mask = true)
            frame(0x2, big)
            thread {
                peer.outputStream.write(frames.toByteArray())
                peer.outputStream.flush()
            }
            val wsIn = WsInputStream(client, ByteArray(0))
            val want = "SSH-2.0-test\r\n".toByteArray() +
                "masked".toByteArray() + big
            val got = readExact(wsIn, want.size)
            check(got.contentEquals(want)) { "ws stream mismatch" }
            // Pong must have been written back, masked.
            peer.soTimeout = 5_000
            val pongHead = readExact(peer.inputStream, 2)
            check(pongHead[0].toInt() and 0x0F == 0xA) { "no pong" }
            check(pongHead[1].toInt() and 0x80 != 0) { "pong unmasked" }
            val pongLen = pongHead[1].toInt() and 0x7F
            val pongMask = readExact(peer.inputStream, 4)
            val pongPayload = readExact(peer.inputStream, pongLen)
            val unmasked = ByteArray(pongLen) {
                (pongPayload[it].toInt() xor pongMask[it % 4].toInt()).toByte()
            }
            check(String(unmasked) == "pingdata") { "pong payload" }
            // Writer: masked binary, 16K chunking.
            val wsOut = WsOutputStream(client.outputStream)
            wsOut.write(ByteArray(40_000) { 7 })
            wsOut.flush()
            var total = 0
            var frameCount = 0
            while (total < 40_000) {
                val h = readExact(peer.inputStream, 2)
                check(h[1].toInt() and 0x80 != 0) { "client frame unmasked" }
                var len = h[1].toInt() and 0x7F
                if (len == 126) {
                    val e = readExact(peer.inputStream, 2)
                    len = ((e[0].toInt() and 0xFF) shl 8) or (e[1].toInt() and 0xFF)
                }
                val mask = readExact(peer.inputStream, 4)
                val payload = readExact(peer.inputStream, len)
                check(
                    payload.indices.all {
                        (payload[it].toInt() xor mask[it % 4].toInt()) == 7
                    },
                ) { "client frame payload corrupt" }
                total += len
                frameCount++
            }
            client.close(); peer.close(); server.close()
            "fragmented+masked+127len+ping/pong, writer $frameCount frames"
        }
        case("unit-udpgw-codec") {
            val addr = InetAddress.getByName("8.8.8.8")
            val frame = UdpgwClient.encodePacket(
                0x1234, addr, 53, "dnsquery".toByteArray(), rebind = true,
            )
            val size = (frame[0].toInt() and 0xFF) or
                ((frame[1].toInt() and 0xFF) shl 8)
            check(size == frame.size - 2)
            val pkt = UdpgwClient.decodeBody(
                frame.copyOfRange(2, frame.size),
            )!!
            check(pkt.connId == 0x1234 && pkt.port == 53)
            check(pkt.address == addr)
            check(String(pkt.payload) == "dnsquery")
            check(pkt.flags and UdpgwClient.FLAG_REBIND != 0)
            check(pkt.flags and UdpgwClient.FLAG_DNS != 0)
            check(
                UdpgwClient.encodeKeepalive()
                    .contentEquals(byteArrayOf(3, 0, 1, 0, 0)),
            )
            "encode/decode/keepalive exact"
        }
        case("unit-fingerprint") {
            val blob = ByteArray(64) { it.toByte() }
            val fp = SshConfig.fingerprintSha256(blob)
            check(SshConfig.fingerprintMatches(fp, blob))
            check(
                SshConfig.fingerprintMatches(
                    fp.removePrefix("SHA256:") + "=", blob,
                ),
            )
            check(
                SshConfig.fingerprintMatches(
                    SshConfig.fingerprintMd5Hex(blob), blob,
                ),
            )
            check(!SshConfig.fingerprintMatches("SHA256:AAAA", blob))
            "sha256/md5 spellings"
        }
        case("unit-ws-accept") {
            // RFC 6455 example.
            check(
                SshDialer.wsAccept("dGhlIHNhbXBsZSBub25jZQ==") ==
                    "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
            )
            "RFC6455 accept vector"
        }

        // ---------- direct / auth ----------
        case("direct-password-ed25519-host-1MB") {
            engineEcho(base(), bytes = 1_048_576)
        }
        case("direct-rsa-host") {
            engineEcho(base(sshPort = port("sshRsa")))
        }
        case("direct-ecdsa-host") {
            engineEcho(base(sshPort = port("sshEcdsa")))
        }
        case("direct-legacy-kex-cbc-sha1") {
            engineEcho(base(sshPort = port("sshLegacy")))
        }
        case("auth-keyboard-interactive-only") {
            engineEcho(base(sshPort = port("sshKb")))
        }
        case("auth-pubkey-ed25519") {
            engineEcho(base {
                copy(sshPassword = "", sshPrivateKey = key("id_ed25519"))
            })
        }
        case("auth-pubkey-rsa") {
            engineEcho(base {
                copy(sshPassword = "", sshPrivateKey = key("id_rsa"))
            })
        }
        case("auth-pubkey-ecdsa") {
            engineEcho(base {
                copy(sshPassword = "", sshPrivateKey = key("id_ecdsa"))
            })
        }
        case("auth-pubkey-encrypted-passphrase") {
            engineEcho(base {
                copy(
                    sshPassword = "",
                    sshPrivateKey = key("id_ed25519_enc"),
                    sshKeyPassphrase = "keypass123",
                )
            })
        }
        case("auth-wrong-password", expectFail = true) {
            engineEcho(base { copy(sshPassword = "wrong-pass") })
        }
        var seenFp = ""
        case("hostkey-tofu-seen") {
            val engine = SshEngine(base(), onHostKeyPin = { _, _ -> true })
            try {
                engine.start()
                seenFp = engine.seenFingerprint
                check(seenFp.startsWith("SHA256:")) { seenFp }
                seenFp
            } finally {
                engine.stop(); Thread.sleep(150)
            }
        }
        case("hostkey-pin-correct") {
            engineEcho(base { copy(sshHostKeyFingerprint = seenFp) })
        }
        case("hostkey-pin-wrong", expectFail = true) {
            engineEcho(base {
                copy(
                    sshHostKeyFingerprint =
                        "SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                )
            })
        }
        case("direct-parallel-2-connections") {
            engineEcho(base { copy(sshConnections = 2) })
        }

        // ---------- direct + payload ----------
        val preset101 = SshConfig.payloadPresets[0].second
        case("direct-payload-101") {
            resetObs("payload101")
            val r = engineEcho(
                base(SshMode.DIRECT_PAYLOAD, sshPort = port("payload101")) {
                    copy(sshPayload = preset101)
                },
            )
            "$r obs=${obs("payload101").take(120)}"
        }
        case("direct-payload-connect-200") {
            engineEcho(
                base(
                    SshMode.DIRECT_PAYLOAD,
                    sshPort = port("connectProxy"),
                ) {
                    copy(
                        sshPayload = "CONNECT 127.0.0.1:${port("sshEd")} " +
                            "[protocol][crlf]Host: [host_port][crlf][crlf]",
                    )
                },
            )
        }
        case("direct-payload-silent-banner-splice") {
            engineEcho(
                base(
                    SshMode.DIRECT_PAYLOAD,
                    sshPort = port("payloadSilent"),
                ) {
                    copy(sshPayload = preset101)
                },
            )
        }
        case("direct-payload-raw-nonhttp") {
            engineEcho(
                base(
                    SshMode.DIRECT_PAYLOAD,
                    sshPort = port("payloadRaw"),
                ) {
                    copy(sshPayload = "RAW-INJECT-BYTES[crlf][crlf]")
                },
            ) + " obs=" + obs("payloadRaw")
        }
        case("direct-payload-split-timing") {
            resetObs("payload101")
            engineEcho(
                base(SshMode.DIRECT_PAYLOAD, sshPort = port("payload101")) {
                    copy(
                        sshPayload = "GET / HTTP/1.1[crlf]Host: [host]" +
                            "[crlf][split]Connection: Upgrade[crlf][crlf]",
                    )
                },
            )
            val o = obs("payload101")
            val gaps = Regex("gaps=([0-9,]*)").find(o)
                ?.groupValues?.get(1)?.split(",")
                ?.mapNotNull { it.toLongOrNull() } ?: emptyList()
            check(gaps.any { it in 100..600 }) {
                "no ~150ms split gap in $o"
            }
            "gaps=$gaps"
        }
        case("direct-payload-delay-split-timing") {
            resetObs("payload101")
            engineEcho(
                base(SshMode.DIRECT_PAYLOAD, sshPort = port("payload101")) {
                    copy(
                        sshPayload = "HEAD / HTTP/1.1[crlf]Host: [host]" +
                            "[crlf][delay_split]Connection: Keep-Alive" +
                            "[crlf][crlf]",
                    )
                },
            )
            val o = obs("payload101")
            val gaps = Regex("gaps=([0-9,]*)").find(o)
                ?.groupValues?.get(1)?.split(",")
                ?.mapNotNull { it.toLongOrNull() } ?: emptyList()
            check(gaps.any { it in 800..2000 }) {
                "no ~1000ms delay gap in $o"
            }
            "gaps=$gaps"
        }

        // ---------- HTTP proxy ----------
        case("http-proxy-connect") {
            engineEcho(base(SshMode.HTTP_PROXY) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("connectProxy"),
                )
            })
        }
        case("http-proxy-connect-101-answer") {
            engineEcho(base(SshMode.HTTP_PROXY) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("connectProxy101"),
                )
            })
        }
        case("http-proxy-connect-auth") {
            engineEcho(base(SshMode.HTTP_PROXY) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("connectProxyAuth"),
                    sshProxyUsername = "nitroproxy",
                    sshProxyPassword = "proxypass",
                )
            })
        }
        case("http-proxy-wrong-auth", expectFail = true) {
            engineEcho(base(SshMode.HTTP_PROXY) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("connectProxyAuth"),
                    sshProxyUsername = "nitroproxy",
                    sshProxyPassword = "wrong",
                )
            })
        }
        case("proxy-payload-101") {
            engineEcho(base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("proxy101"),
                    sshPayload = preset101,
                )
            })
        }
        case("proxy-payload-connect-split") {
            engineEcho(base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("connectProxy"),
                    sshPayload = SshConfig.payloadPresets[2].second,
                )
            })
        }
        case("proxy-payload-auth-injected") {
            engineEcho(base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("proxy101Auth"),
                    sshProxyUsername = "nitroproxy",
                    sshProxyPassword = "proxypass",
                    sshPayload = preset101,
                )
            })
        }

        // ---------- SOCKS ----------
        case("socks5-domain-form") {
            resetObs("socks5")
            val r = engineEcho(
                base(SshMode.SOCKS5_PROXY, host = "localhost") {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("socks5"),
                    )
                },
            )
            val o = obs("socks5")
            check(o.contains("atyp=3")) { "not domain form: $o" }
            "$r obs=$o"
        }
        case("socks5-ipv4-form") {
            resetObs("socks5")
            engineEcho(base(SshMode.SOCKS5_PROXY) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("socks5"),
                )
            })
            val o = obs("socks5")
            check(o.contains("atyp=1")) { "not ipv4 form: $o" }
            "obs=$o"
        }
        case("socks5-userpass") {
            engineEcho(base(SshMode.SOCKS5_PROXY) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("socks5Auth"),
                    sshProxyUsername = "nitroproxy",
                    sshProxyPassword = "proxypass",
                )
            })
        }
        case("socks5-wrong-pass", expectFail = true) {
            engineEcho(base(SshMode.SOCKS5_PROXY) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("socks5Auth"),
                    sshProxyUsername = "nitroproxy",
                    sshProxyPassword = "wrong",
                )
            })
        }
        case("socks4-ipv4") {
            engineEcho(base(SshMode.SOCKS4_PROXY) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("socks4"),
                )
            }) + " obs=" + obs("socks4")
        }
        case("socks4a-domain") {
            resetObs("socks4")
            engineEcho(
                base(SshMode.SOCKS4_PROXY, host = "localhost") {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("socks4"),
                        sshProxyUsername = "nitroproxy",
                    )
                },
            )
            val o = obs("socks4")
            check(o.contains("target=localhost")) { o }
            "obs=$o"
        }

        // ---------- SSL / SNI ----------
        case("ssl-sni-stunnel-banner-first") {
            resetObs("tlsStunnel")
            val r = engineEcho(
                base(SshMode.SSL_SNI, sshPort = port("tlsStunnel")) {
                    copy(sshSni = "example.com")
                },
            )
            val o = obs("tlsStunnel")
            check(o.contains("sni=example.com")) { o }
            check(o.contains("alpn=http/1.1")) { "alpn: $o" }
            "$r obs=$o"
        }
        case("ssl-sni-101-front") {
            resetObs("tls101")
            val r = engineEcho(
                base(SshMode.SSL_SNI, sshPort = port("tls101")) {
                    copy(sshSni = "example.com")
                },
            )
            "$r obs=${obs("tls101")} req=${obs("tls101req").take(140)}"
        }
        case("ssl-sni-user-payload") {
            engineEcho(
                base(SshMode.SSL_SNI, sshPort = port("tls101")) {
                    copy(
                        sshSni = "example.com",
                        sshPayload = "GET / HTTP/1.1[crlf]Host: [sni]" +
                            "[crlf]Upgrade: websocket[crlf]" +
                            "Connection: Upgrade[crlf][crlf]",
                    )
                },
            )
        }
        case("ssl-sni-via-proxy-host-field") {
            engineEcho(base(SshMode.SSL_SNI) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("tls101"),
                    sshSni = "example.com",
                )
            })
        }
        case("ssl-sni-first-byte-deadline-front") {
            resetObs("tlsDeadline")
            val r = engineEcho(
                base(SshMode.SSL_SNI, sshPort = port("tlsDeadline")) {
                    copy(sshSni = "example.com")
                },
            )
            "$r obs=${obs("tlsDeadline")}"
        }
        case("ssl-sni-connect-inside-tls-front") {
            engineEcho(
                base(SshMode.SSL_SNI, sshPort = port("tlsConnect")) {
                    copy(sshSni = "example.com")
                },
            )
        }

        // ---------- proxy + SSL ----------
        case("proxy-ssl-connect-then-tls") {
            engineEcho(
                base(SshMode.PROXY_SNI, sshPort = port("tls101")) {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("connectProxy"),
                        sshSni = "example.com",
                    )
                },
            )
        }
        case("proxy-ssl-payload-then-tls") {
            engineEcho(
                base(SshMode.PROXY_SNI, sshPort = port("tls101")) {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("proxy101Tls"),
                        sshSni = "example.com",
                        sshPayload = preset101,
                    )
                },
            )
        }

        // ---------- WebSocket ----------
        case("ws-framed-1MB") {
            resetObs("wsFramedReq")
            val r = engineEcho(
                base(SshMode.WS, sshPort = port("wsFramed")) {
                    copy(sshWsPath = "/ssh-ws", sshWsHost = "ws.local")
                },
                bytes = 1_048_576,
            )
            val o = obs("wsFramedReq")
            check(o.contains("GET /ssh-ws")) { o }
            check(o.contains("Host: ws.local")) { o }
            "$r obs=${o.take(160)}"
        }
        case("ws-raw-101") {
            engineEcho(base(SshMode.WS, sshPort = port("wsRaw101")))
        }
        case("ws-200-raw") {
            engineEcho(base(SshMode.WS, sshPort = port("ws200")))
        }
        case("ws-ping-first-framed") {
            resetObs("wsPingReq")
            val r = engineEcho(
                base(SshMode.WS, sshPort = port("wsPing")),
            )
            Thread.sleep(300)
            val o = obs("wsPingReq")
            check(o.contains("pong=matrix-ping")) {
                "server saw no pong: $o"
            }
            "$r obs=${o.take(160)}"
        }
        case("ws-extra-headers-from-payload") {
            resetObs("wsFramedReq")
            engineEcho(base(SshMode.WS, sshPort = port("wsFramed")) {
                copy(
                    sshPayload = "X-Test: matrix[crlf]" +
                        "User-Agent: NitrogenTest",
                )
            })
            val o = obs("wsFramedReq")
            check(o.contains("X-Test: matrix")) { o }
            check(o.contains("User-Agent: NitrogenTest")) { o }
            "obs=${o.take(200)}"
        }
        case("ws-tls-framed") {
            resetObs("tlsWs")
            val r = engineEcho(
                base(SshMode.WS_TLS, sshPort = port("tlsWs")) {
                    copy(sshSni = "example.com")
                },
            )
            val o = obs("tlsWs")
            check(o.contains("sni=example.com")) { o }
            "$r obs=$o"
        }
        case("ws-tls-raw-101") {
            engineEcho(
                base(SshMode.WS_TLS, sshPort = port("tls101")) {
                    copy(sshSni = "example.com")
                },
            )
        }
        case("ws-via-proxy") {
            engineEcho(
                base(SshMode.WS_PROXY, sshPort = port("wsFramed")) {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("connectProxy"),
                    )
                },
            )
        }
        case("ws-via-proxy-plus-sni-tls") {
            engineEcho(
                base(SshMode.WS_PROXY, sshPort = port("tlsWs")) {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("connectProxy"),
                        sshSni = "example.com",
                    )
                },
            )
        }
        case("ws-via-proxy-payload") {
            // Payload goes to the proxy (101 front splices to
            // plain sshd), then WS upgrade runs over that
            // stream: front must be wsFramed behind CONNECT.
            // Here payload is a CONNECT request itself.
            engineEcho(
                base(SshMode.WS_PROXY, sshPort = port("wsFramed")) {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("connectProxy"),
                        sshPayload = "CONNECT [host_port] [protocol]" +
                            "[crlf]Host: [host_port][crlf][crlf]",
                    )
                },
            )
        }


        // ---------- parent-matrix findings ----------
        case("unit-placeholders-injector") {
            val p = base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshPayload = "[raw]|[netData]|[NETDATA]|[uri]|" +
                        "[version]|[referer]|[auth]|[lfcr]|[ssh]|" +
                        "[crlf*2]|[CRLF]|[Host]|[unknown_token]",
                    sshProxyHost = "proxy.local", sshProxyPort = 8080,
                    sshProxyUsername = "nitroproxy",
                    sshProxyPassword = "proxypass",
                )
            }
            val e = SshConfig.expandPayload(p)
            val hp = "127.0.0.1:${port("sshEd")}"
            val auth = "Basic " + java.util.Base64.getEncoder()
                .encodeToString("nitroproxy:proxypass".toByteArray())
            val want = "CONNECT $hp HTTP/1.1\r\n\r\n|" +
                "CONNECT $hp HTTP/1.1|CONNECT $hp HTTP/1.1|" +
                "http://127.0.0.1/|HTTP/1.1|http://127.0.0.1/|" +
                "$auth|\n\r|$hp|\r\n\r\n|\r\n|127.0.0.1|" +
                "[unknown_token]"
            check(e == want) {
                "expanded=" + e.replace("\r", "<CR>")
                    .replace("\n", "<LF>")
            }
            "raw/netData/uri/version/referer/auth/lfcr/ssh/crlf*2/case"
        }
        case("unit-payload-looks-http") {
            check(SshConfig.payloadLooksHttp("GET / HTTP/1.1\r\n\r\n"))
            check(SshConfig.payloadLooksHttp("get / http/1.1\r\n\r\n")) {
                "lowercase verb must count as HTTP"
            }
            check(
                SshConfig.payloadLooksHttp(
                    "\r\nCONNECT h:22 HTTP/1.1\r\n\r\n",
                ),
            ) { "leading blank line must count as HTTP" }
            check(
                SshConfig.payloadLooksHttp(
                    "CONNECT\th:22 HTTP/1.1\r\n\r\n",
                ),
            ) { "tab separator must count as HTTP" }
            check(!SshConfig.payloadLooksHttp("SSH-2.0-raw"))
            check(!SshConfig.payloadLooksHttp("GETTING / HTTP/1.1"))
            "verb case/blank/tab gate"
        }
        case("proxy-payload-auth-strict-line") {
            // Strict front 407s unless Proxy-Authorization is
            // its own exact header line (CRLF-glue detector).
            resetObs("proxy101StrictAuth")
            val r = engineEcho(base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("proxy101StrictAuth"),
                    sshProxyUsername = "nitroproxy",
                    sshProxyPassword = "proxypass",
                    sshPayload = preset101,
                )
            })
            "$r obs=${obs("proxy101StrictAuth").take(220)}"
        }
        case("proxy-payload-auth-placeholder") {
            engineEcho(base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("proxy101StrictAuth"),
                    sshProxyUsername = "nitroproxy",
                    sshProxyPassword = "proxypass",
                    sshPayload = "GET / HTTP/1.1[crlf]Host: [host]" +
                        "[crlf]Proxy-Authorization: [auth][crlf][crlf]",
                )
            })
        }
        case("proxy-payload-lowercase-get") {
            engineEcho(base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("proxy101"),
                    sshPayload = "get / http/1.1[crlf]host: [host]" +
                        "[crlf][crlf]",
                )
            })
        }
        case("direct-payload-100-continue") {
            engineEcho(
                base(
                    SshMode.DIRECT_PAYLOAD,
                    sshPort = port("payload100"),
                ) { copy(sshPayload = preset101) },
            )
        }
        case("proxy-payload-100-continue") {
            engineEcho(base(SshMode.HTTP_PROXY_PAYLOAD) {
                copy(
                    sshProxyHost = "127.0.0.1",
                    sshProxyPort = port("payload100"),
                    sshPayload = preset101,
                )
            })
        }
        case("direct-payload-101-no-blank-line") {
            engineEcho(
                base(
                    SshMode.DIRECT_PAYLOAD,
                    sshPort = port("payload101NoBlank"),
                ) { copy(sshPayload = preset101) },
            )
        }
        case("direct-payload-lf-headers") {
            engineEcho(
                base(
                    SshMode.DIRECT_PAYLOAD,
                    sshPort = port("payloadLf"),
                ) { copy(sshPayload = preset101) },
            )
        }
        case("direct-payload-prebanner-line") {
            engineEcho(
                base(
                    SshMode.DIRECT_PAYLOAD,
                    sshPort = port("payloadPreBanner"),
                ) { copy(sshPayload = preset101) },
            )
        }
        case("ipv6-direct") {
            engineEcho(base(host = "::1", sshPort = port("sshEd6")))
        }
        case("ipv6-http-proxy-target") {
            resetObs("connectProxy")
            val r = engineEcho(
                base(
                    SshMode.HTTP_PROXY, host = "::1",
                    sshPort = port("sshEd6"),
                ) {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("connectProxy"),
                    )
                },
            )
            "$r obs=${obs("connectProxy").take(140)}"
        }
        case("ipv6-socks5-target") {
            engineEcho(
                base(
                    SshMode.SOCKS5_PROXY, host = "::1",
                    sshPort = port("sshEd6"),
                ) {
                    copy(
                        sshProxyHost = "127.0.0.1",
                        sshProxyPort = port("socks5"),
                    )
                },
            )
        }
        case("ipv6-proxy-host-connect") {
            engineEcho(base(SshMode.HTTP_PROXY) {
                copy(
                    sshProxyHost = "::1",
                    sshProxyPort = port("connectProxy6"),
                )
            })
        }
        case("ipv6-socks5-proxy-host") {
            engineEcho(base(SshMode.SOCKS5_PROXY) {
                copy(
                    sshProxyHost = "::1",
                    sshProxyPort = port("socks56"),
                )
            })
        }
        case("ws-200-framed") {
            engineEcho(base(SshMode.WS, sshPort = port("ws200Framed")))
        }
        case("ws-101-accept-raw") {
            engineEcho(base(SshMode.WS, sshPort = port("wsAcceptRaw")))
        }
        case("ws-bad-accept-rejected", expectFail = true) {
            engineEcho(base(SshMode.WS, sshPort = port("wsBadAccept")))
        }
        case("ws-raw-prebanner-line") {
            engineEcho(
                base(SshMode.WS, sshPort = port("wsRawPreBanner")),
            )
        }
        case("ssl-sni-ip-literal") {
            val p = base(SshMode.SSL_SNI, sshPort = port("tls101")) {
                copy(sshSni = "127.0.0.1")
            }
            val v = SshConfig.validate(p)
            if (v != null) {
                "rejected at validate: $v"
            } else {
                try {
                    engineEcho(p)
                } catch (e: IllegalStateException) {
                    check(e.message?.contains("SNI") == true) {
                        "unclean SNI failure: ${e.message}"
                    }
                    "clean dial-time SNI rejection: ${e.message}"
                }
            }
        }
        case("ssl-sni-underscore-host") {
            val p = base(SshMode.SSL_SNI, sshPort = port("tls101")) {
                copy(sshSni = "bad_host.example.com")
            }
            val v = SshConfig.validate(p)
            if (v != null) {
                "rejected at validate: $v"
            } else {
                try {
                    engineEcho(p)
                } catch (e: IllegalStateException) {
                    check(e.message?.contains("SNI") == true) {
                        "unclean SNI failure: ${e.message}"
                    }
                    "clean dial-time SNI rejection: ${e.message}"
                }
            }
        }
        case("unit-pending-socket-overread") {
            val server = ServerSocket(
                0, 1, InetAddress.getByName("127.0.0.1"),
            )
            val client = Socket("127.0.0.1", server.localPort)
            val peer = server.accept()
            peer.outputStream.write("SOCKET".toByteArray())
            peer.outputStream.flush()
            val pending = com.trigco.nitrogen.core.PendingSocket(
                client, "PENDING-".toByteArray(),
            )
            val got = readExact(pending.inputStream, 14)
            check(String(got) == "PENDING-SOCKET") {
                "over-read order: ${String(got)}"
            }
            pending.soTimeout = 1234
            check(pending.soTimeout == 1234) { "soTimeout delegate" }
            client.close(); peer.close(); server.close()
            "pending bytes precede socket bytes"
        }

        // ---------- udpgw ----------
        case("udpgw-udp-echo-through-ssh") {
            val engine = SshEngine(
                base { copy(sshUdpgwPort = port("udpgw")) },
                onHostKeyPin = { _, _ -> true },
            )
            try {
                engine.start()
                Thread.sleep(500) // udpgw channel opens async-ish
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", 1080), 10_000)
                    s.soTimeout = 10_000
                    val out = s.outputStream
                    val inp = s.inputStream
                    out.write(byteArrayOf(5, 1, 0)); out.flush()
                    readExact(inp, 2)
                    out.write(
                        byteArrayOf(5, 3, 0, 1, 0, 0, 0, 0, 0, 0),
                    )
                    out.flush()
                    val reply = readExact(inp, 10)
                    check(reply[1].toInt() == 0) {
                        "udp associate code ${reply[1]}"
                    }
                    val bindPort =
                        ((reply[8].toInt() and 0xFF) shl 8) or
                            (reply[9].toInt() and 0xFF)
                    check(bindPort > 0) { "no udp bind port" }
                    val udp = DatagramSocket()
                    udp.soTimeout = 10_000
                    val payload = "udpgw-matrix-payload".toByteArray()
                    val echoPort = port("udpEcho")
                    val framed = byteArrayOf(
                        0, 0, 0, 1, 127, 0, 0, 1,
                        (echoPort ushr 8).toByte(), echoPort.toByte(),
                    ) + payload
                    udp.send(
                        DatagramPacket(
                            framed, framed.size,
                            InetAddress.getByName("127.0.0.1"),
                            bindPort,
                        ),
                    )
                    Thread.sleep(500)
                    println("    udpgw obs after send: " + obs("udpgw"))
                    val buf = ByteArray(2048)
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        udp.receive(pkt)
                    } catch (e: Exception) {
                        println(
                            "    udpgw obs at timeout: " +
                                obs("udpgw"),
                        )
                        throw e
                    }
                    val data = buf.copyOfRange(0, pkt.length)
                    check(data.size == 10 + payload.size) {
                        "reply size ${data.size}"
                    }
                    check(
                        data.copyOfRange(10, data.size)
                            .contentEquals(payload),
                    ) { "udp payload mismatch" }
                    udp.close()
                }
                "obs=" + obs("udpgw")
            } finally {
                engine.stop(); Thread.sleep(150)
            }
        }

        // ---------- SlowDNS (external vaydns client) ----------
        val slowPort = System.getenv("SLOWDNS_PORT")?.toIntOrNull()
        if (slowPort == null) {
            skip++
            println("SKIP slowdns-dnstt-compat (SLOWDNS_PORT unset)")
        } else {
            case("slowdns-dnstt-compat-raw-ssh") {
                engineEcho(
                    base(SshMode.SLOWDNS) {
                        copy(
                            sshDnsDomain = "t.matrix.local",
                            sshDnsPublicKey = "a".repeat(64),
                        )
                    },
                    bytes = 16_384,
                    transportPort = slowPort,
                )
            }
        }

        println(
            "MATRIX RESULT pass=$pass fail=$fail skip=$skip",
        )
        failures.forEach { println("  FAILED: $it") }
        if (fail > 0) kotlin.system.exitProcess(1)
    }
}
