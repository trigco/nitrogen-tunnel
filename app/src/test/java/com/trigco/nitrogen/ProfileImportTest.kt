package com.trigco.nitrogen

import com.trigco.nitrogen.core.ProfileImport
import com.trigco.nitrogen.core.ProfileImport.Kind
import com.trigco.nitrogen.model.ProfileLibrary
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * External import: content detection (.conf/.ovpn/.nit/.zip/link
 * under any name/mime), zip + multi-link expansion, suggested
 * names, and the manifest filters that make Android offer
 * Nitrogen for those files in the first place.
 */
class ProfileImportTest {

    // 32 zero bytes, base64 — a syntactically valid WG key shape.
    private val key = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="

    private val wgConf = """
        [Interface]
        PrivateKey = $key
        Address = 10.0.0.2/32
        DNS = 1.1.1.1

        [Peer]
        PublicKey = $key
        Endpoint = wg.example.com:51820
        AllowedIPs = 0.0.0.0/0, ::/0
    """.trimIndent()

    private val ovpn = """
        client
        dev tun
        proto udp
        remote vpn.example.com 1194
        resolv-retry infinite
        nobind
        persist-key
        persist-tun
        auth-user-pass
        <ca>
        -----BEGIN CERTIFICATE-----
        MIIB
        -----END CERTIFICATE-----
        </ca>
    """.trimIndent()

    private val vless =
        "vless://11111111-2222-3333-4444-555555555555" +
            "@example.com:443?type=tcp&security=tls#SG-One"
    private val trojan = "trojan://secret@example.com:443#SG-Two"

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, body) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun confContentWinsOverNameAndMime() {
        val bytes = wgConf.toByteArray()
        // The reported bug shape: Telegram-style opaque share,
        // text/plain, no useful name.
        assertEquals(Kind.WIREGUARD, ProfileImport.detect(bytes, null, "text/plain"))
        assertEquals(
            Kind.WIREGUARD,
            ProfileImport.detect(bytes, "photo.jpg", "image/jpeg"),
        )
        // A .conf that is really OpenVPN, and vice versa.
        assertEquals(
            Kind.OPENVPN,
            ProfileImport.detect(ovpn.toByteArray(), "home.conf", "text/plain"),
        )
        assertEquals(
            Kind.WIREGUARD,
            ProfileImport.detect(bytes, "home.ovpn", "application/x-openvpn-profile"),
        )
        // Lowercase section headers still detect (parser accepts).
        assertEquals(
            Kind.WIREGUARD,
            ProfileImport.detect(
                wgConf.lowercase().toByteArray(), "wg.conf", null,
            ),
        )
        // BOM + CRLF provider variant.
        assertEquals(
            Kind.WIREGUARD,
            ProfileImport.detect(
                ("\uFEFF" + wgConf.replace("\n", "\r\n")).toByteArray(),
                "wg.conf", null,
            ),
        )
    }

    @Test
    fun ovpnAndXrayDetection() {
        assertEquals(Kind.OPENVPN, ProfileImport.detect(ovpn.toByteArray(), null, "application/octet-stream"))
        assertEquals(Kind.XRAY, ProfileImport.detect(vless.toByteArray(), "links.txt", "text/plain"))
        assertEquals(
            Kind.XRAY,
            ProfileImport.detect(
                """{"outbounds":[{"protocol":"vless"}]}""".toByteArray(),
                "config.json", "application/json",
            ),
        )
        // Link inside shared prose.
        assertEquals(
            Kind.XRAY,
            ProfileImport.detect("try this one:\n$vless\nworks fast".toByteArray(), null, "text/plain"),
        )
        // Borderline minimal OpenVPN: name breaks the tie.
        val minimal = "client\nremote vpn.example.com 1194\n"
        assertEquals(Kind.OPENVPN, ProfileImport.detect(minimal.toByteArray(), "a.ovpn", null))
        assertEquals(Kind.OPENVPN, ProfileImport.detect(minimal.toByteArray(), "a.conf", null))
        assertEquals(Kind.UNKNOWN, ProfileImport.detect(minimal.toByteArray(), null, "text/plain"))
    }

    @Test
    fun junkIsUnknown() {
        assertEquals(Kind.UNKNOWN, ProfileImport.detect("hello world".toByteArray(), "x.conf", "text/plain"))
        assertEquals(Kind.UNKNOWN, ProfileImport.detect(ByteArray(0), "x.conf", null))
        assertEquals(
            Kind.UNKNOWN,
            ProfileImport.detect(
                byteArrayOf(0, 1, 2, 0, 3, 0, 4, 0, 5, 0),
                "x.conf", "application/octet-stream",
            ),
        )
        assertFalse(ProfileImport.isImportable("hello".toByteArray(), "x.zip", "application/zip"))
    }

    @Test
    fun zipExpandsEveryProfileAndSkipsTheRest() {
        val zip = zipOf(
            "home-wg.conf" to wgConf,
            "office.ovpn" to ovpn,
            "links.txt" to "$vless\n$trojan\n",
            "ca.crt" to "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----",
            "README.md" to "hello",
            "__MACOSX/._home-wg.conf" to "junk",
            "nested/inner.conf" to wgConf,
        )
        assertEquals(Kind.ZIP, ProfileImport.detect(zip, "bundle.zip", "application/zip"))
        // Even misnamed / mistyped, magic wins.
        assertEquals(Kind.ZIP, ProfileImport.detect(zip, "bundle.bin", "application/octet-stream"))
        assertTrue(ProfileImport.isImportable(zip, "bundle.zip", null))

        val items = ProfileImport.expand(zip, "bundle.zip", "application/zip")
        assertEquals(
            listOf(
                Kind.WIREGUARD, Kind.OPENVPN,
                Kind.XRAY, Kind.XRAY, Kind.WIREGUARD,
            ),
            items.map { it.kind },
        )
        assertEquals("home-wg.conf", items[0].fileName)
        assertEquals("office.ovpn", items[1].fileName)
        // Link items carry no file name: link fragment names them.
        assertNull(items[2].fileName)
        assertEquals("inner.conf", items[4].fileName)
    }

    @Test
    fun zipWithoutProfilesIsNotImportable() {
        val zip = zipOf("readme.txt" to "nothing here")
        assertEquals(Kind.ZIP, ProfileImport.detect(zip, "x.zip", null))
        assertTrue(ProfileImport.expand(zip, "x.zip", null).isEmpty())
        assertFalse(ProfileImport.isImportable(zip, "x.zip", null))
    }

    @Test
    fun multiLinkTextExpandsPerLink() {
        val items = ProfileImport.expand(
            "$vless\n$trojan\n".toByteArray(), "subs.txt", "text/plain",
        )
        assertEquals(2, items.size)
        assertTrue(items.all { it.kind == Kind.XRAY })
        assertEquals(vless, items[0].bytes.toString(Charsets.UTF_8))
        // Single link in prose expands to just the link.
        val one = ProfileImport.expand(
            "here: $vless enjoy".toByteArray(), null, "text/plain",
        )
        assertEquals(1, one.size)
        assertEquals(vless, one[0].bytes.toString(Charsets.UTF_8))
    }

    @Test
    fun suggestedNames() {
        assertEquals("home wg", ProfileImport.suggestedName("home_wg.conf"))
        assertEquals("Office", ProfileImport.suggestedName("Office.OVPN"))
        assertEquals("my profile", ProfileImport.suggestedName("my profile.nit"))
        assertEquals("bundle", ProfileImport.suggestedName("a/b/bundle.ZIP"))
        assertEquals("links", ProfileImport.suggestedName("links.txt"))
        // Telegram numeric renames suggest nothing.
        assertNull(ProfileImport.suggestedName("123456789.conf"))
        assertNull(ProfileImport.suggestedName(null))
        assertNull(ProfileImport.suggestedName(".conf"))
    }

    @Test
    fun libraryNamingStripsConfAndKeepsCustom() {
        val generic = TunnelProfile(
            name = "WireGuard profile",
            profileType = ProfileType.WIREGUARD,
            profileSet = true,
        )
        val named = ProfileLibrary().add(generic, "home_wg.conf")
        assertEquals("home wg", named.profiles[0].name)

        val custom = generic.copy(name = "My Home WG")
        val kept = ProfileLibrary().add(custom, "home_wg.conf")
        assertEquals("My Home WG", kept.profiles[0].name)

        // No file suggestion: generic label survives.
        val plain = ProfileLibrary().add(generic, null)
        assertEquals("WireGuard profile", plain.profiles[0].name)
    }

    @Test
    fun manifestOffersEveryExternalImportRoute() {
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).firstOrNull { it.exists() }
            ?: error("AndroidManifest.xml not found from ${File(".").absolutePath}")
        val xml = manifest.readText()

        // Actions: open-with + share single/multiple.
        for (action in listOf("VIEW", "EDIT", "SEND", "SEND_MULTIPLE")) {
            assertTrue(
                "missing action $action",
                xml.contains("android.intent.action.$action"),
            )
        }
        // Mime routes incl. text fallback + zip.
        for (mime in listOf(
            "application/vnd.nitrogen.profile",
            "application/x-openvpn-profile",
            "application/x-wireguard-profile",
            "application/zip",
            "application/x-zip-compressed",
            "application/json",
            "text/plain",
            "application/octet-stream",
        )) {
            assertTrue("missing mime $mime", xml.contains(mime))
        }
        // Extension pathPatterns for every profile extension,
        // with the escaped literal dot (double backslash in XML).
        for (ext in listOf(
            "[Nn][Ii][Tt]", "[Oo][Vv][Pp][Nn]", "[Cc][Oo][Nn][Ff]",
            "[Zz][Ii][Pp]", "[Tt][Xx][Tt]", "[Jj][Ss][Oo][Nn]",
        )) {
            assertTrue(
                "missing pathPattern for $ext",
                xml.contains(".*\\\\.$ext") || xml.contains(".*\\\\..*\\\\.$ext"),
            )
        }
        // No single-backslash pathPattern left (aapt would strip
        // it and the literal dot would become "any char").
        assertFalse(
            "single-backslash pathPattern remains",
            Regex("""pathPattern="\.\*\\\.""").containsMatchIn(xml),
        )
    }
}
