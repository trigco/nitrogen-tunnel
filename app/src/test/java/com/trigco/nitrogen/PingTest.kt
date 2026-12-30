package com.trigco.nitrogen

import com.trigco.nitrogen.data.DefaultServer
import com.trigco.nitrogen.data.DefaultServers
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ping probe regression tests (USA "… ms" forever): a UDP
 * OpenVPN server must answer the hard-reset probe on its own
 * port — the old probe TCP-connected to 443, which UDP-only
 * hosts refuse/drop, so no sample ever landed.
 */
class PingTest {
    private fun server(proto: String, port: Int) = DefaultServer(
        id = "t", country = "Test", city = "", proto = proto,
        host = "127.0.0.1", port = port, config = "client",
    )

    @Test
    fun udpServerAnswersHardResetProbe() {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val responder = Thread {
            val buf = ByteArray(256)
            repeat(3) {
                try {
                    val req = DatagramPacket(buf, buf.size)
                    socket.receive(req)
                    // P_CONTROL_HARD_RESET_SERVER_V2 (opcode 8).
                    val reply = ByteArray(14)
                    reply[0] = (8 shl 3).toByte()
                    socket.send(
                        DatagramPacket(
                            reply, reply.size,
                            req.address, req.port,
                        ),
                    )
                } catch (_: Exception) {
                    return@Thread
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val ms = DefaultServers.pingMs(
                server("udp", socket.localPort),
            )
            assertTrue("expected measured ping, got $ms", ms > 0)
        } finally {
            socket.close()
            responder.join(1_000)
        }
    }

    @Test
    fun tcpServerAnswersOnOwnPort() {
        val listener = ServerSocket(
            0, 50, InetAddress.getByName("127.0.0.1"),
        )
        val acceptor = Thread {
            repeat(3) {
                try {
                    listener.accept().close()
                } catch (_: Exception) {
                    return@Thread
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val ms = DefaultServers.pingMs(
                server("tcp", listener.localPort),
            )
            assertTrue("expected measured ping, got $ms", ms > 0)
        } finally {
            listener.close()
            acceptor.join(1_000)
        }
    }

    @Test
    fun tcpServerRefusedOnOwnPortReadsDead() {
        // Bind then release a port so connects are refused:
        // a TCP OpenVPN service that refuses is down, and the
        // row must settle on dead (-1), never hang on "… ms".
        val port = ServerSocket(
            0, 1, InetAddress.getByName("127.0.0.1"),
        ).use { it.localPort }
        val ms = DefaultServers.pingMs(server("tcp", port))
        assertTrue("expected -1, got $ms", ms == -1)
    }

    @Test
    fun unresolvableHostReadsDead() {
        val bad = server("udp", 1194).copy(
            host = "no-such-host.invalid",
        )
        val ms = DefaultServers.pingMs(bad)
        assertTrue("expected -1, got $ms", ms == -1)
    }
}
