package com.trigco.nitrogen.core

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * badvpn-udpgw client: multiplexes UDP flows over one SSH
 * channel to the gateway on the server's loopback
 * (127.0.0.1:<sshUdpgwPort>, default injector port 7300).
 * Wire format (badvpn protocol/udpgw_proto.h): 2-byte
 * little-endian body size, flags byte (keepalive 0x01,
 * rebind 0x02, DNS 0x04, IPv6 0x08), 2-byte little-endian
 * connection id, destination IP (4/16 bytes) + big-endian
 * port, then the UDP payload. This is the same gateway
 * DarkTunnel/HTTP Injector use; without it SSH carries no
 * UDP and the engine falls back to DNS-over-TCP only.
 */
class UdpgwClient(
    private val input: InputStream,
    private val output: OutputStream,
    private val onPacket: (
        connId: Int, address: InetAddress, port: Int,
        payload: ByteArray,
    ) -> Unit,
    private val onDead: () -> Unit = {},
) {
    @Volatile
    private var running = false
    private val nextConnId = AtomicInteger(1)
    private val writeLock = Any()

    /** Allocate a connection id for one UDP flow. */
    fun newConnId(): Int =
        nextConnId.getAndUpdate { if (it >= 0xFFFE) 1 else it + 1 }

    fun start() {
        running = true
        Thread({ readLoop() }, "udpgw-read").apply {
            isDaemon = true
            start()
        }
        Thread({
            while (running) {
                try {
                    Thread.sleep(KEEPALIVE_MS)
                    if (running) sendKeepalive()
                } catch (_: Exception) {
                    break
                }
            }
        }, "udpgw-keepalive").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        try {
            input.close()
        } catch (_: Exception) {
        }
        try {
            output.close()
        } catch (_: Exception) {
        }
    }

    fun sendKeepalive() {
        writeFrame(encodeKeepalive())
    }

    /** Send one UDP datagram; [rebind] discards the gateway's
     *  existing forward for this connId (new flow). */
    fun send(
        connId: Int,
        address: InetAddress,
        port: Int,
        payload: ByteArray,
        rebind: Boolean = false,
    ) {
        writeFrame(
            encodePacket(connId, address, port, payload, rebind),
        )
    }

    private fun writeFrame(frame: ByteArray) {
        synchronized(writeLock) {
            output.write(frame)
            output.flush()
        }
    }

    private fun readLoop() {
        try {
            val sizeBytes = ByteArray(2)
            while (running) {
                if (!readFully(sizeBytes)) break
                val size = (sizeBytes[0].toInt() and 0xFF) or
                    ((sizeBytes[1].toInt() and 0xFF) shl 8)
                if (size < 3 || size > MAX_BODY_BYTES) break
                val body = ByteArray(size)
                if (!readFully(body)) break
                val packet = decodeBody(body) ?: continue
                if (packet.flags and FLAG_KEEPALIVE != 0) continue
                onPacket(
                    packet.connId, packet.address,
                    packet.port, packet.payload,
                )
            }
        } catch (_: Exception) {
        } finally {
            if (running) {
                running = false
                onDead()
            }
        }
    }

    private fun readFully(buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) return false
            offset += read
        }
        return true
    }

    data class Packet(
        val flags: Int,
        val connId: Int,
        val address: InetAddress,
        val port: Int,
        val payload: ByteArray,
    )

    companion object {
        const val FLAG_KEEPALIVE = 0x01
        const val FLAG_REBIND = 0x02
        const val FLAG_DNS = 0x04
        const val FLAG_IPV6 = 0x08
        const val KEEPALIVE_MS = 10_000L
        const val MAX_BODY_BYTES = 3 + 18 + 32768

        fun encodeKeepalive(): ByteArray {
            // size=3 (flags+connId), keepalive, connId 0.
            return byteArrayOf(3, 0, FLAG_KEEPALIVE.toByte(), 0, 0)
        }

        fun encodePacket(
            connId: Int,
            address: InetAddress,
            port: Int,
            payload: ByteArray,
            rebind: Boolean = false,
        ): ByteArray {
            val ip = address.address
            val ipv6 = ip.size == 16
            var flags = 0
            if (rebind) flags = flags or FLAG_REBIND
            if (ipv6) flags = flags or FLAG_IPV6
            if (port == 53) flags = flags or FLAG_DNS
            val bodySize = 3 + ip.size + 2 + payload.size
            val out = ByteArray(2 + bodySize)
            out[0] = (bodySize and 0xFF).toByte()
            out[1] = ((bodySize ushr 8) and 0xFF).toByte()
            out[2] = flags.toByte()
            out[3] = (connId and 0xFF).toByte()
            out[4] = ((connId ushr 8) and 0xFF).toByte()
            System.arraycopy(ip, 0, out, 5, ip.size)
            val portAt = 5 + ip.size
            out[portAt] = ((port ushr 8) and 0xFF).toByte()
            out[portAt + 1] = (port and 0xFF).toByte()
            System.arraycopy(
                payload, 0, out, portAt + 2, payload.size,
            )
            return out
        }

        /** Decode one message body (after the size prefix). */
        fun decodeBody(body: ByteArray): Packet? {
            if (body.size < 3) return null
            val flags = body[0].toInt() and 0xFF
            val connId = (body[1].toInt() and 0xFF) or
                ((body[2].toInt() and 0xFF) shl 8)
            val ipSize = if (flags and FLAG_IPV6 != 0) 16 else 4
            if (body.size < 3 + ipSize + 2) return null
            val address = InetAddress.getByAddress(
                body.copyOfRange(3, 3 + ipSize),
            )
            val portAt = 3 + ipSize
            val port = ((body[portAt].toInt() and 0xFF) shl 8) or
                (body[portAt + 1].toInt() and 0xFF)
            return Packet(
                flags, connId, address, port,
                body.copyOfRange(portAt + 2, body.size),
            )
        }
    }
}

/** Flow table for SOCKS UDP associations riding udpgw. */
internal class UdpgwFlows {
    data class Flow(
        val connId: Int,
        @Volatile var clientAddress: InetAddress? = null,
        @Volatile var clientPort: Int = 0,
        @Volatile var lastSeenMs: Long = System.currentTimeMillis(),
    )

    private val byKey = ConcurrentHashMap<String, Flow>()
    private val byConnId = ConcurrentHashMap<Int, Flow>()

    fun flowFor(
        client: InetAddress, clientPort: Int,
        dest: InetAddress, destPort: Int,
        allocate: () -> Int,
    ): Pair<Flow, Boolean> {
        val key = "${client.hostAddress}:$clientPort>" +
            "${dest.hostAddress}:$destPort"
        var created = false
        val flow = byKey.computeIfAbsent(key) {
            created = true
            Flow(allocate()).also { byConnId[it.connId] = it }
        }
        flow.clientAddress = client
        flow.clientPort = clientPort
        flow.lastSeenMs = System.currentTimeMillis()
        return flow to created
    }

    fun byConnId(connId: Int): Flow? = byConnId[connId]

    fun prune(maxAgeMs: Long = 120_000) {
        val now = System.currentTimeMillis()
        byKey.entries.removeIf { (_, flow) ->
            val stale = now - flow.lastSeenMs > maxAgeMs
            if (stale) byConnId.remove(flow.connId)
            stale
        }
    }
}
