package com.trigco.nitrogen

import com.trigco.nitrogen.core.ConnectLog
import com.trigco.nitrogen.core.SafeError
import com.trigco.nitrogen.core.UnderlayProbe
import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.mergeLockedEdit
import com.trigco.nitrogen.model.withoutStaleEngineFields
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectLogXraySlowDnsTest {

    private fun xray(
        engine: String = "dnstt",
        upstream: String = "raw",
        user: String = "",
        pass: String = "",
    ) = TunnelProfile(
        profileType = ProfileType.XRAY,
        xrayConfig = "vless://" +
            "11111111-2222-3333-4444-555555555555" +
            "@CDN.Example.COM.:443?type=ws&security=tls" +
            "&sni=cdn.example.com&host=cdn.example.com" +
            "&path=%2Fws",
        xrayCombo = "direct",
        xrayOverDns = true,
        xrayDnsEngine = engine,
        xrayDnsUpstream = upstream,
        xrayDnsSshUsername = user,
        xrayDnsSshPassword = pass,
        xrayDnsDomain = "ns.example.com",
        xrayDnsPublicKey = "a".repeat(64),
        xrayDnsTransport = "udp",
        xrayDnsRecord = "txt",
        profileSet = true,
    )

    @Test
    fun dnsLabelLockedSafe() {
        assertEquals("none", ConnectLog.dnsLabel(emptyList(), false, false))
        assertEquals(
            "8.8.8.8",
            ConnectLog.dnsLabel(listOf("8.8.8.8"), true, false),
        )
        assertEquals(
            "tunnel-DNS",
            ConnectLog.dnsLabel(listOf("10.0.0.2"), false, false),
        )
        assertEquals(
            "10.0.0.2",
            ConnectLog.dnsLabel(listOf("10.0.0.2"), false, true),
        )
        assertEquals(
            "tunnel-DNS",
            ConnectLog.dnsLabel(listOf("10.0.0.2"), true, true),
        )
        assertEquals(
            "tunnel-DNS",
            ConnectLog.dnsLabel(listOf("dns.example.com"), false, true),
        )
        assertTrue(ConnectLog.isPublicIp("1.1.1.1"))
        assertFalse(ConnectLog.isPublicIp("100.64.0.1"))
        assertFalse(ConnectLog.isPublicIp("fd00::1"))
    }

    @Test
    fun safeErrorRedactsIdentifiersKeepsStage() {
        val out = SafeError.redactIdentifiers(
            "stage=probe timeout=20s host=cdn.example.com:443 " +
                "ip=203.0.113.7:8443 dns=8.8.8.8 " +
                "id=11111111-2222-3333-4444-555555555555 " +
                "url=https://example.com/x",
        )
        assertTrue(out.contains("timeout=20s"))
        assertTrue(out.contains("server:443"))
        assertFalse(out.contains("example.com"))
        assertFalse(out.contains("203.0.113.7"))
        assertFalse(out.contains("8.8.8.8"))
        assertFalse(out.contains("11111111"))
        assertEquals(
            "server:443",
            SafeError.sanitize("cdn.example.com:443"),
        )
    }

    @Test
    fun underlayClassifyAndFakeSshBanner() {
        assertEquals(
            UnderlayProbe.Kind.SSH_BANNER,
            UnderlayProbe.classify("SSH-2.0-OpenSSH\r\n".toByteArray()),
        )
        assertEquals(
            UnderlayProbe.Kind.SILENT,
            UnderlayProbe.classify(ByteArray(0)),
        )
        assertEquals(
            UnderlayProbe.Kind.HTTP,
            UnderlayProbe.classify("HTTP/1.1 400".toByteArray()),
        )
        ServerSocket(0).use { server ->
            val worker = thread {
                server.accept().use { socket ->
                    socket.outputStream.write(
                        "SSH-2.0-test\r\n".toByteArray(),
                    )
                    socket.outputStream.flush()
                }
            }
            assertEquals(
                UnderlayProbe.Kind.SSH_BANNER,
                UnderlayProbe.peek(server.localPort, 2_000),
            )
            worker.join(2_000)
        }
    }

    @Test
    fun comboModesRawSocksSshNitrogen() {
        val raw = XrayConfig.comboObject(xray(upstream = "raw"))!!
        assertEquals("raw", raw.getString("mode"))
        assertEquals(1081, raw.getInt("proxyPort"))

        val socks = XrayConfig.comboObject(
            xray(upstream = "socks5"),
        )!!
        assertEquals("socks5", socks.getString("mode"))
        assertEquals(1081, socks.getInt("proxyPort"))

        val ssh = XrayConfig.comboObject(
            xray(upstream = "ssh", user = "u", pass = "p"),
        )!!
        assertEquals("socks5", ssh.getString("mode"))
        assertEquals(1082, ssh.getInt("proxyPort"))

        val nitrogen = XrayConfig.comboObject(
            xray(engine = "nitrogen", upstream = ""),
        )!!
        assertEquals("socks5", nitrogen.getString("mode"))
        assertEquals(1081, nitrogen.getInt("proxyPort"))
    }

    @Test
    fun validateUpstreamAndSshCreds() {
        assertNull(XrayConfig.validate(xray(upstream = "")))
        assertNull(XrayConfig.validate(xray(upstream = "raw")))
        assertTrue(
            XrayConfig.validate(xray(upstream = "bogus"))!!
                .contains("upstream"),
        )
        assertTrue(
            XrayConfig.validate(xray(upstream = "ssh"))!!
                .contains("username and password"),
        )
        assertNull(
            XrayConfig.validate(
                xray(upstream = "ssh", user = "u", pass = "p"),
            ),
        )
        assertTrue(
            XrayConfig.validate(
                xray(
                    engine = "nitrogen",
                    upstream = "ssh",
                    user = "u",
                    pass = "p",
                ),
            )!!.contains("DNSTT"),
        )
    }

    @Test
    fun canonicalHostAndForceAsIs() {
        assertEquals(
            "cdn.example.com",
            XrayConfig.canonicalDialHost("CDN.Example.COM."),
        )
        assertEquals(
            "::1",
            XrayConfig.canonicalDialHost("[0:0:0:0:0:0:0:1]"),
        )
        val json = XrayConfig.structuredProfileJson(xray())
        assertTrue(json.contains("\"address\":\"cdn.example.com\""))
        assertTrue(json.contains("\"domainStrategy\":\"AsIs\""))
    }

    @Test
    fun fieldIntegrityMergeAndStaleClear() {
        val current = xray(
            upstream = "ssh", user = "slow-user", pass = "slow-pass",
        ).copy(
            locked = true,
            xrayDnsSshHostKeyFingerprint = "SHA256:abc",
        )
        val merged = current.mergeLockedEdit(
            current.copy(
                xrayDnsUpstream = "",
                xrayDnsSshUsername = "",
                xrayDnsSshPassword = "",
                xrayDnsSshHostKeyFingerprint = "",
            ),
        )
        assertEquals("ssh", merged.xrayDnsUpstream)
        assertEquals("slow-user", merged.xrayDnsSshUsername)
        assertEquals("slow-pass", merged.xrayDnsSshPassword)
        assertEquals(
            "SHA256:abc",
            merged.xrayDnsSshHostKeyFingerprint,
        )

        val off = current.copy(xrayOverDns = false)
            .withoutStaleEngineFields()
        assertEquals("", off.xrayDnsUpstream)
        assertEquals("", off.xrayDnsSshUsername)
        assertEquals("", off.xrayDnsSshPassword)
        assertEquals("", off.xrayDnsSshHostKeyFingerprint)

        val dns = current.copy(profileType = ProfileType.DNS)
            .withoutStaleEngineFields()
        assertEquals("", dns.xrayDnsUpstream)
        assertEquals("", dns.xrayDnsSshPassword)
    }
}
