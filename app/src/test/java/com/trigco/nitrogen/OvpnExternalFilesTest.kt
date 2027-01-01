package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.OvpnExternalFiles
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OvpnExternalFilesTest {
    private val caPem = "-----BEGIN CERTIFICATE-----\n" +
        "MIIBszCCAVmgAwIBAgIUtest\n-----END CERTIFICATE-----"
    private val certPem = "-----BEGIN CERTIFICATE-----\n" +
        "MIIBszCCAVmgAwIBAgIUclient\n-----END CERTIFICATE-----"
    private val keyPem = "-----BEGIN PRIVATE KEY-----\n" +
        "MIIEvQIBADANBgkqhkiG9w0BAQEFAASC\n" +
        "-----END PRIVATE KEY-----"
    private val taPem = "-----BEGIN OpenVPN Static key V1-----\n" +
        "a".repeat(512).chunked(32).joinToString("\n") +
        "\n-----END OpenVPN Static key V1-----"

    private val extConfig = """
        client
        dev tun
        proto udp
        remote vpn.example.com 1194
        auth-user-pass
        ca ca.crt
        cert client.crt
        key client.key
        tls-auth ta.key 1
    """.trimIndent()

    private fun companions() = mapOf(
        "ca.crt" to caPem.toByteArray(),
        "client.crt" to certPem.toByteArray(),
        "client.key" to keyPem.toByteArray(),
        "ta.key" to taPem.toByteArray(),
    )

    @Test
    fun refsFoundWithDirection() {
        val refs = OvpnExternalFiles.refs(extConfig)
        assertEquals(
            listOf("ca", "cert", "key", "tls-auth"),
            refs.map { it.directive },
        )
        assertEquals("1", refs.last().direction)
        assertEquals("ca.crt", refs[0].fileName)
    }

    @Test
    fun resolveInlinesAllAndParses() {
        val resolved = OvpnExternalFiles.resolve(
            extConfig, companions(),
        )
        assertEquals(
            listOf("ca.crt", "client.crt", "client.key", "ta.key"),
            resolved.inlinedFiles,
        )
        assertTrue(resolved.config.contains("<ca>"))
        assertTrue(resolved.config.contains("<key>"))
        assertTrue(resolved.config.contains("<tls-auth>"))
        assertTrue(resolved.config.contains("key-direction 1"))
        assertFalse(resolved.config.contains("ca ca.crt"))
        val parsed = OpenVpnConfig.parse(resolved.config)
        assertTrue(parsed.hasInlineCa)
        assertTrue(OpenVpnConfig.hasClientCert(resolved.config))
        // Core-bound text keeps inline blocks, no file refs.
        val core = OpenVpnConfig.prepareForCore(
            TunnelProfile(ovpnConfig = resolved.config), null,
        )
        assertTrue(core.contains("<tls-auth>"))
        assertFalse(core.contains("CLIENT_CERT 0"))
    }

    @Test
    fun missingNamesEveryFile() {
        try {
            OvpnExternalFiles.resolve(
                extConfig,
                mapOf("ca.crt" to caPem.toByteArray()),
            )
            fail("missing files must throw")
        } catch (e: OpenVpnConfig.ConfigException) {
            val msg = e.message!!
            assertTrue(msg.contains("client.crt"))
            assertTrue(msg.contains("client.key"))
            assertTrue(msg.contains("ta.key"))
            assertTrue(msg.contains(".zip"))
        }
        val missing = OvpnExternalFiles.missing(
            extConfig, emptyMap(),
        )
        assertEquals(4, missing.size)
    }

    @Test
    fun parseErrorNamesMissingFile() {
        try {
            OpenVpnConfig.parse(extConfig)
            fail("external refs must not parse as-is")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("ca.crt"))
            assertTrue(e.message!!.contains("Missing file"))
        }
    }

    @Test
    fun subdirWindowsAndQuotedPathsMatch() {
        val cfg = extConfig
            .replace("ca ca.crt", "ca keys/ca.crt")
            .replace("cert client.crt", "cert \"my client.crt\"")
            .replace("key client.key", "key C:\\vpn\\client.key")
        val files = mapOf(
            "ca.crt" to caPem.toByteArray(),
            "my client.crt" to certPem.toByteArray(),
            "client.key" to keyPem.toByteArray(),
            "ta.key" to taPem.toByteArray(),
        )
        val resolved = OvpnExternalFiles.resolve(cfg, files)
        assertEquals(4, resolved.inlinedFiles.size)
    }

    @Test
    fun wrongContentNamed() {
        val files = companions().toMutableMap()
        files["ca.crt"] = keyPem.toByteArray()
        try {
            OvpnExternalFiles.resolve(extConfig, files)
            fail("key as ca must throw")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("ca.crt"))
            assertTrue(e.message!!.contains("private key"))
        }
    }

    @Test
    fun encryptedAndOpensshKeyNamed() {
        for ((body, hint) in listOf(
            "-----BEGIN ENCRYPTED PRIVATE KEY-----\nx\n" +
                "-----END ENCRYPTED PRIVATE KEY-----" to
                "passphrase",
            "-----BEGIN OPENSSH PRIVATE KEY-----\nx\n" +
                "-----END OPENSSH PRIVATE KEY-----" to "OpenSSH",
        )) {
            val files = companions().toMutableMap()
            files["client.key"] = body.toByteArray()
            try {
                OvpnExternalFiles.resolve(extConfig, files)
                fail("must throw for $hint")
            } catch (e: OpenVpnConfig.ConfigException) {
                assertTrue(e.message!!.contains("client.key"))
                assertTrue(e.message!!.contains(hint))
            }
        }
    }

    @Test
    fun pkcs12InlinedBase64() {
        val cfg = """
            client
            dev tun
            proto udp
            remote vpn.example.com 1194
            pkcs12 client.p12
        """.trimIndent()
        val p12 = byteArrayOf(0x30, 0x82.toByte(), 0x01, 0x02) +
            ByteArray(200) { it.toByte() }
        val resolved = OvpnExternalFiles.resolve(
            cfg, mapOf("client.p12" to p12),
        )
        assertTrue(resolved.config.contains("<pkcs12>"))
        val parsed = OpenVpnConfig.parse(resolved.config)
        assertTrue(parsed.hasInlineCa)
        assertTrue(OpenVpnConfig.hasClientCert(resolved.config))
        val core = OpenVpnConfig.prepareForCore(
            TunnelProfile(ovpnConfig = resolved.config), null,
        )
        assertFalse(core.contains("CLIENT_CERT 0"))
    }

    @Test
    fun tlsCryptRawHexWrapped() {
        val cfg = extConfig.replace(
            "tls-auth ta.key 1", "tls-crypt tc.key",
        )
        val files = companions() - "ta.key" +
            ("tc.key" to "ab".repeat(256).toByteArray())
        val resolved = OvpnExternalFiles.resolve(cfg, files)
        assertTrue(resolved.config.contains("<tls-crypt>"))
        assertTrue(
            resolved.config.contains("OpenVPN Static key V1"),
        )
        assertFalse(resolved.config.contains("key-direction"))
    }

    @Test
    fun authFileInlinedOrBareWhenMissing() {
        val cfg = extConfig.replace(
            "auth-user-pass", "auth-user-pass login.txt",
        )
        val withFile = OvpnExternalFiles.resolve(
            cfg,
            companions() +
                ("login.txt" to "alice\nsecret\n".toByteArray()),
        )
        val parsed = OpenVpnConfig.parse(withFile.config)
        assertEquals("alice", parsed.inlineUsername)
        val without = OvpnExternalFiles.resolve(cfg, companions())
        assertTrue(without.config.contains("auth-user-pass"))
        assertFalse(without.config.contains("login.txt"))
    }

    @Test
    fun ambiguousBasenameNamed() {
        val files = companions() + mapOf(
            "a/ca.crt" to caPem.toByteArray(),
            "b/ca.crt" to certPem.toByteArray(),
        ) - "ca.crt"
        try {
            OvpnExternalFiles.resolve(extConfig, files)
            fail("ambiguous ca.crt must throw")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("ca.crt"))
        }
    }

    @Test
    fun connectionBlockRefsResolved() {
        val cfg = """
            client
            dev tun
            <connection>
            remote vpn.example.com 1194 udp
            ca ca.crt
            </connection>
            auth-user-pass
        """.trimIndent()
        val resolved = OvpnExternalFiles.resolve(
            cfg, mapOf("ca.crt" to caPem.toByteArray()),
        )
        assertTrue(resolved.config.contains("<ca>"))
        OpenVpnConfig.parse(resolved.config)
    }

    @Test
    fun derCertWrapped() {
        val der = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05)
        val resolved = OvpnExternalFiles.resolve(
            extConfig,
            companions() + ("ca.crt" to der),
        )
        assertTrue(resolved.config.contains("BEGIN CERTIFICATE"))
    }

    private fun zipOf(
        entries: Map<String, ByteArray>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun zipBundleResolves() {
        val zip = zipOf(
            mapOf(
                "keys/ca.crt" to caPem.toByteArray(),
                "client.crt" to certPem.toByteArray(),
                "client.key" to keyPem.toByteArray(),
                "ta.key" to taPem.toByteArray(),
                "server.ovpn" to extConfig.toByteArray(),
                "__MACOSX/._server.ovpn" to byteArrayOf(1),
            ),
        )
        assertTrue(OvpnExternalFiles.isZip(zip))
        val bundle = OvpnExternalFiles.readZip(zip)
        assertEquals(1, bundle.configs.size)
        val resolved = OvpnExternalFiles.resolve(
            bundle.configs[0].second, bundle.files,
        )
        OpenVpnConfig.parse(resolved.config)
    }

    @Test
    fun zipMultipleConfigsAndNoConfig() {
        val multi = zipOf(
            mapOf(
                "a.ovpn" to extConfig.toByteArray(),
                "b.ovpn" to extConfig.toByteArray(),
                "ca.crt" to caPem.toByteArray(),
            ),
        )
        assertEquals(
            2, OvpnExternalFiles.readZip(multi).configs.size,
        )
        try {
            OvpnExternalFiles.readZip(
                zipOf(mapOf("ca.crt" to caPem.toByteArray())),
            )
            fail("zip without ovpn must throw")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("ca.crt"))
            assertTrue(e.message!!.contains("no .ovpn"))
        }
    }

    @Test
    fun zipTraversalNamesStayInMemoryKeys() {
        val zip = zipOf(
            mapOf(
                "../evil/ca.crt" to caPem.toByteArray(),
                "s.ovpn" to extConfig.toByteArray(),
            ),
        )
        val bundle = OvpnExternalFiles.readZip(zip)
        // Basename match still resolves; nothing hits disk.
        val resolved = OvpnExternalFiles.resolve(
            bundle.configs[0].second,
            bundle.files + companions() - "ca.crt",
        )
        assertTrue(resolved.config.contains("<ca>"))
    }

    @Test
    fun inlineConfigUntouched() {
        val cfg = extConfig
            .replace("ca ca.crt", "<ca>\n$caPem\n</ca>")
            .replace("cert client.crt", "")
            .replace("key client.key", "")
            .replace("tls-auth ta.key 1", "")
        assertTrue(OvpnExternalFiles.refs(cfg).isEmpty())
        assertEquals(
            cfg,
            OvpnExternalFiles.resolve(cfg, emptyMap()).config,
        )
    }
}
