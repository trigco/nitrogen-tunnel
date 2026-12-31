package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.TunnelProfile
import mobile.Mobile
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Embedded Xray-core client (trimmed, same Go AAR/runtime as VayDNS).
 * Data path: TUN -> Go tun2socks -> SOCKS 127.0.0.1:1080 (generated
 * Xray inbound) -> outbound. StartXray takes the structured profile
 * only (generated-config only, raw JSON rejected by Go); combo rides
 * the Go pre-dialer, Xray-over-DNS is combo socks5 to the DNS engine
 * SOCKS 1081 (service starts that transport first). No combo relay
 * listener (1082) is started from Kotlin. Hotspot SOCKS unchanged.
 *
 * Connected is only reported after the SOCKS inbound accepts and a
 * real probe through the outbound succeeds — never fake.
 */
object XrayEngine {

    @Volatile var connectedSinceMs: Long = 0L
        private set

    fun version(): String = try { Mobile.xrayVersion() } catch (e: Throwable) { "" }

    /** Blocking start; call from a worker thread. Throws on failure. */
    fun start(profile: TunnelProfile) {
        XrayConfig.validate(profile)?.let { throw IllegalArgumentException(it) }
        // Structured profile only; Go generates the config and
        // installs the combo pre-dialer itself.
        Mobile.startXray(
            XrayConfig.structuredProfileJson(profile), null,
        )
        if (!probeSocks()) {
            stop()
            throw IllegalStateException(
                "Xray started but the outbound probe failed — check server, combo and payload.")
        }
        connectedSinceMs = System.currentTimeMillis()
    }

    fun stop() {
        // Go StopXray also stops any combo relay it started.
        try { Mobile.stopXray() } catch (_: Throwable) {}
        connectedSinceMs = 0L
    }

    fun isRunning(): Boolean = try { Mobile.isXrayRunning() } catch (e: Throwable) { false }

    /** (down, up) cumulative bytes, or null when not running. */
    fun byteTotals(): Pair<Long, Long>? {
        val s = try { Mobile.xrayByteTotals() } catch (e: Throwable) { "" }
        val parts = s.split(",")
        if (parts.size != 2) return null
        val down = parts[0].toLongOrNull() ?: return null
        val up = parts[1].toLongOrNull() ?: return null
        return down to up
    }

    /** SOCKS5 handshake + CONNECT to a well-known IP:53 (no DNS leak). */
    private fun probeSocks(): Boolean {
        repeat(20) {
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", 1080), 1500)
                    s.soTimeout = 4000
                    val out = s.getOutputStream(); val inp = s.getInputStream()
                    out.write(byteArrayOf(5, 1, 0)); out.flush()
                    val greet = ByteArray(2)
                    if (inp.read(greet) != 2 || greet[1].toInt() != 0) return@repeat
                    // CONNECT 1.1.1.1:53
                    out.write(byteArrayOf(5, 1, 0, 1, 1, 1, 1, 1, 0, 53)); out.flush()
                    val resp = ByteArray(10)
                    var read = 0
                    while (read < 10) {
                        val n = inp.read(resp, read, 10 - read)
                        if (n < 0) break
                        read += n
                    }
                    if (read >= 2 && resp[1].toInt() == 0) return true
                }
            } catch (_: Exception) {
                // inbound may not be listening yet; retry briefly
            }
            Thread.sleep(250)
        }
        return false
    }
}
