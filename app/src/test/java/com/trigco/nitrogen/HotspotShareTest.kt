package com.trigco.nitrogen

import com.trigco.nitrogen.core.HotspotDetector
import com.trigco.nitrogen.core.HotspotInterface
import com.trigco.nitrogen.core.RootNat
import com.trigco.nitrogen.core.Socks5ProxyServer
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * v0.8.16 hotspot share: detector scoring, subnet math, root
 * command shape, and the SOCKS5/HTTP-CONNECT proxy relaying
 * through a fake upstream SOCKS server into an echo server.
 */
class HotspotShareTest {

    @Test
    fun detectorScoresHotspotInterfaces() {
        assertTrue(
            HotspotDetector.scoreInterface("ap0", "192.168.43.1") >=
                HotspotDetector.MIN_SCORE,
        )
        assertTrue(
            HotspotDetector.scoreInterface("swlan0", "192.168.43.1") >=
                HotspotDetector.MIN_SCORE,
        )
        assertTrue(
            HotspotDetector.scoreInterface("wlan1", "192.168.100.1") >=
                HotspotDetector.MIN_SCORE,
        )
        // Plain Wi-Fi client interface must not look like a hotspot.
        assertTrue(
            HotspotDetector.scoreInterface("wlan0", "192.168.1.50") <
                HotspotDetector.MIN_SCORE,
        )
        assertEquals(
            0, HotspotDetector.scoreInterface("rmnet0", "10.0.0.2"),
        )
    }

    @Test
    fun subnetMath() {
        val hotspot = HotspotInterface(
            name = "ap0",
            address = InetAddress.getByName("192.168.43.1")
                as Inet4Address,
            prefixLength = 24,
        )
        assertEquals("192.168.43.0/24", hotspot.subnetCidr)
        assertTrue(
            hotspot.contains(InetAddress.getByName("192.168.43.77")),
        )
        assertFalse(
            hotspot.contains(InetAddress.getByName("192.168.44.77")),
        )
    }

    @Test
    fun rootCommandsAreTaggedAndReversible() {
        val hotspot = HotspotInterface(
            name = "ap0",
            address = InetAddress.getByName("192.168.43.1")
                as Inet4Address,
            prefixLength = 24,
        )
        val apply = RootNat.applyCommands(hotspot, "tun0")
        val remove = RootNat.removeCommands(hotspot, "tun0")
        assertTrue(apply.all { it.contains("nitrogen-hotspot") ||
            it.startsWith("sysctl") })
        assertTrue(apply.any { it.contains("MASQUERADE") })
        assertTrue(remove.all { it.contains(" -D ") })
        assertTrue(remove.any { it.contains("192.168.43.0/24") })
    }

    @Test
    fun rootCommandsRejectShellInjection() {
        val evil = HotspotInterface(
            name = "ap0; rm -rf /",
            address = InetAddress.getByName("192.168.43.1")
                as Inet4Address,
            prefixLength = 24,
        )
        try {
            RootNat.applyCommands(evil, "tun0")
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    // ---- Proxy relay through fake upstream SOCKS -------------------

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val bytes = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(bytes, offset, count - offset)
            if (read < 0) throw AssertionError("EOF")
            offset += read
        }
        return bytes
    }

    /** Echo server; returns its port. */
    private fun startEchoServer(): Int {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (true) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                Thread {
                    try {
                        val input = client.getInputStream()
                        val output = client.getOutputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            output.flush()
                        }
                    } catch (_: Exception) {
                    } finally {
                        try {
                            client.close()
                        } catch (_: Exception) {
                        }
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        return server.localPort
    }

    /**
     * Minimal upstream SOCKS5 server that always connects to the
     * echo server, whatever address the request named.
     */
    private fun startFakeUpstream(echoPort: Int): Int {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (true) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                Thread {
                    try {
                        val input = client.getInputStream()
                        val output = client.getOutputStream()
                        val greeting = readFully(input, 2)
                        readFully(input, greeting[1].toInt() and 0xFF)
                        output.write(byteArrayOf(0x05, 0x00))
                        output.flush()
                        val header = readFully(input, 4)
                        when (header[3].toInt() and 0xFF) {
                            0x01 -> readFully(input, 4)
                            0x03 -> {
                                val length = readFully(input, 1)[0]
                                    .toInt() and 0xFF
                                readFully(input, length)
                            }
                            0x04 -> readFully(input, 16)
                        }
                        readFully(input, 2) // port
                        val target = Socket("127.0.0.1", echoPort)
                        output.write(
                            byteArrayOf(
                                0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 0,
                            ),
                        )
                        output.flush()
                        val up = Thread {
                            try {
                                val buffer = ByteArray(4096)
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    target.getOutputStream()
                                        .write(buffer, 0, read)
                                    target.getOutputStream().flush()
                                }
                            } catch (_: Exception) {
                            }
                        }
                        up.isDaemon = true
                        up.start()
                        val targetInput = target.getInputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            val read = targetInput.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            output.flush()
                        }
                    } catch (_: Exception) {
                    } finally {
                        try {
                            client.close()
                        } catch (_: Exception) {
                        }
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        return server.localPort
    }

    private fun withProxy(block: (proxyPort: Int, echoPort: Int) -> Unit) {
        val echoPort = startEchoServer()
        val upstreamPort = startFakeUpstream(echoPort)
        val proxy = Socks5ProxyServer(
            upstreamHost = "127.0.0.1",
            upstreamPort = upstreamPort,
            allowedSubnet = null,
        )
        proxy.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            block(proxy.boundPort, echoPort)
        } finally {
            proxy.stop()
        }
    }

    @Test
    fun socks5ConnectIpv4Relays() = withProxy { proxyPort, echoPort ->
        Socket("127.0.0.1", proxyPort).use { socket ->
            socket.soTimeout = 5_000
            val output = socket.getOutputStream()
            val input = socket.getInputStream()
            output.write(byteArrayOf(0x05, 0x01, 0x00))
            output.flush()
            assertEquals(0x00, readFully(input, 2)[1].toInt())
            output.write(
                byteArrayOf(
                    0x05, 0x01, 0x00, 0x01, 127, 0, 0, 1,
                    (echoPort ushr 8).toByte(), echoPort.toByte(),
                ),
            )
            output.flush()
            val reply = readFully(input, 10)
            assertEquals(0x00, reply[1].toInt())
            output.write("hello".toByteArray())
            output.flush()
            assertEquals(
                "hello",
                String(readFully(input, 5), Charsets.UTF_8),
            )
        }
    }

    @Test
    fun socks5ConnectDomainRelays() = withProxy { proxyPort, echoPort ->
        Socket("127.0.0.1", proxyPort).use { socket ->
            socket.soTimeout = 5_000
            val output = socket.getOutputStream()
            val input = socket.getInputStream()
            output.write(byteArrayOf(0x05, 0x01, 0x00))
            output.flush()
            readFully(input, 2)
            val domain = "example.test".toByteArray()
            output.write(
                byteArrayOf(0x05, 0x01, 0x00, 0x03, domain.size.toByte()) +
                    domain +
                    byteArrayOf(
                        (echoPort ushr 8).toByte(), echoPort.toByte(),
                    ),
            )
            output.flush()
            val reply = readFully(input, 10)
            assertEquals(0x00, reply[1].toInt())
            output.write("domain-ok".toByteArray())
            output.flush()
            assertEquals(
                "domain-ok",
                String(readFully(input, 9), Charsets.UTF_8),
            )
        }
    }

    @Test
    fun httpConnectRelays() = withProxy { proxyPort, echoPort ->
        Socket("127.0.0.1", proxyPort).use { socket ->
            socket.soTimeout = 5_000
            val output = socket.getOutputStream()
            val input = socket.getInputStream()
            output.write(
                "CONNECT 127.0.0.1:$echoPort HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$echoPort\r\n\r\n"
                    .toByteArray(Charsets.ISO_8859_1),
            )
            output.flush()
            val header = StringBuilder()
            while (!header.endsWith("\r\n\r\n")) {
                val byte = input.read()
                if (byte < 0) fail("EOF in CONNECT reply")
                header.append(byte.toChar())
            }
            assertTrue(header.contains("200"))
            output.write("ping".toByteArray())
            output.flush()
            assertEquals(
                "ping",
                String(readFully(input, 4), Charsets.UTF_8),
            )
        }
    }
}
