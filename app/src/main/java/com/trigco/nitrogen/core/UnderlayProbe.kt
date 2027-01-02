package com.trigco.nitrogen.core

import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * DNSTT raw-upstream classification (v0.8.92).
 *
 * A provider SlowDNS (dnstt) account forwards the raw stream
 * to a FIXED upstream chosen by the provider. Two shapes exist:
 * the Xray listener itself (server waits for the client hello,
 * sends nothing first) or an SSH daemon (sends its banner
 * immediately — the normal SlowDNS account). Speaking VLESS
 * into an SSH daemon can never work; the fix is the SSH
 * upstream phase (SSH auth, then direct-tcpip to the Xray
 * server). One throwaway stream through the raw forwarder
 * tells the two apart before Xray starts, so the failure is
 * named in seconds instead of an opaque probe timeout.
 */
object UnderlayProbe {

    enum class Kind {
        /** SSH banner first: upstream is an SSH daemon. */
        SSH_BANNER,

        /** Nothing sent first: upstream waits (Xray listener). */
        SILENT,

        /** HTTP-ish first bytes (proxy error page / plain WS). */
        HTTP,

        /** Some other protocol spoke first. */
        OTHER,

        /** Forwarder itself unreachable. */
        UNREACHABLE,
    }

    /** Pure classification of the first bytes (unit-tested). */
    fun classify(firstBytes: ByteArray): Kind {
        if (firstBytes.isEmpty()) return Kind.SILENT
        val text = String(
            firstBytes, Charsets.US_ASCII,
        ).trimStart()
        return when {
            text.startsWith("SSH-") -> Kind.SSH_BANNER
            text.startsWith("HTTP/") -> Kind.HTTP
            else -> Kind.OTHER
        }
    }

    /**
     * Open one stream to the local raw forwarder and read what
     * the upstream sends first, bounded by [timeoutMs]. The
     * stream is closed either way; dnstt multiplexes streams
     * over its session, so this costs one short stream.
     */
    fun peek(port: Int, timeoutMs: Int = 8_000): Kind {
        val socket = Socket()
        return try {
            socket.connect(
                InetSocketAddress("127.0.0.1", port), 3_000,
            )
            socket.soTimeout = timeoutMs
            val buf = ByteArray(64)
            val read = try {
                socket.inputStream.read(buf)
            } catch (_: SocketTimeoutException) {
                0
            }
            if (read <= 0) {
                Kind.SILENT
            } else {
                classify(buf.copyOf(read))
            }
        } catch (_: Exception) {
            Kind.UNREACHABLE
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }
}
