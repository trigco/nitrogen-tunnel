package com.trigco.nitrogen

import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.core.XraySubscription
import com.trigco.nitrogen.core.XraySubscription.RefreshInterval
import com.trigco.nitrogen.core.XraySubscription.Server
import com.trigco.nitrogen.core.XraySubscription.Source
import com.trigco.nitrogen.core.XraySubscription.Subscription
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Subscription slice tests. Network tests run against a local
 * fake subscription server on 127.0.0.1 only — no real
 * subscription URL is ever fetched.
 */
class XraySubscriptionTest {

    private val vless =
        "vless://11111111-2222-3333-4444-555555555555" +
            "@sg.example.com:443?type=ws&security=tls" +
            "&sni=sg.example.com&path=%2Fws#SG%20One"
    private val trojan =
        "trojan://secretpw@de.example.com:443?sni=de.example.com#DE"
    private val ssUser = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(
            "aes-256-gcm:sspw".toByteArray(Charsets.UTF_8),
        )
    private val ss = "ss://$ssUser@jp.example.com:8388#JP"
    private val hy2 =
        "hysteria2://authpw@nl.example.com:443?sni=nl.example.com#NL"
    private val socks =
        "socks://user1:pass1@us.example.com:1080#US%20SOCKS"
    private val vmessJson =
        """{"v":"2","ps":"VM One","add":"vm.example.com",""" +
            """"port":"443","id":"11111111-2222-3333-4444-""" +
            """555555555555","scy":"auto","net":"ws",""" +
            """"host":"vm.example.com","path":"/vm","tls":"tls"}"""
    private val vmess = "vmess://" + Base64.getEncoder()
        .encodeToString(vmessJson.toByteArray(Charsets.UTF_8))

    @Test
    fun plainListParsesAllProtocols() {
        val body = listOf(
            vless, vmess, trojan, ss, hy2, socks,
            "tuic://unsupported@example.com:443#Nope",
            "not a link",
            "",
            "# comment",
            vless, // duplicate collapses
        ).joinToString("\n")
        val result = XraySubscription.parseBody(body)
        assertEquals(6, result.servers.size)
        assertEquals(2, result.skipped)
        assertEquals(
            setOf(
                "vless", "vmess", "trojan", "shadowsocks",
                "hysteria", "socks",
            ),
            result.servers.map { it.protocol }.toSet(),
        )
        assertEquals("SG One", result.servers[0].name)
        assertEquals("VM One", result.servers[1].name)
    }

    @Test
    fun renamedReorderedDuplicatesCollapse() {
        // Same server twice: different fragment name, param
        // order and host case (Md screenshot AE-01/AE-02 x2).
        val a = "vless://11111111-2222-3333-4444-555555555555" +
            "@ae.example.com:443?type=ws&security=tls" +
            "&sni=ae.example.com&path=%2Fws#AE-01"
        val b = "vless://11111111-2222-3333-4444-555555555555" +
            "@AE.example.com:443?path=%2Fws&sni=AE.example.com" +
            "&security=tls&type=ws#AE-01%20copy"
        // Same name/host, different credential: distinct.
        val c = "vless://99999999-2222-3333-4444-555555555555" +
            "@ae.example.com:443?type=ws&security=tls" +
            "&sni=ae.example.com&path=%2Fws#AE-01"
        val result = XraySubscription.parseBody(
            listOf(a, b, c).joinToString("\n"),
        )
        assertEquals(2, result.servers.size)
        assertEquals("AE-01", result.servers[0].name)
        // Stored pre-canonical duplicates dedupe on load path,
        // keeping favourite + best ping.
        val stored = result.servers[0].copy(
            id = "oldhash", favourite = true, pingMs = 219,
        )
        val storedDupe = result.servers[0].copy(
            id = "otherhash", pingMs = -1,
        )
        val deduped = XraySubscription.dedupeServers(
            listOf(storedDupe, stored),
        )
        assertEquals(1, deduped.size)
        assertTrue(deduped[0].favourite)
        assertEquals(219, deduped[0].pingMs)
        assertEquals(result.servers[0].id, deduped[0].id)
    }

    @Test
    fun tuningOnlyDifferencesCollapse() {
        // AE-01/AE-02 duplicate root: same server differing
        // only in fp/ALPN/ECH/finalmask/mux/extra/tuning.
        val base = "vless://11111111-2222-3333-4444-555555555555" +
            "@ae.example.com:443?type=ws&security=tls" +
            "&sni=ae.example.com&host=ae.example.com" +
            "&path=%2Fws&fp=chrome&alpn=h2#AE-01"
        val retuned = "vless://11111111-2222-3333-4444-555555555555" +
            "@ae.example.com.:443?type=ws&security=tls" +
            "&host=AE.example.com&path=/ws&fp=firefox" +
            "&alpn=http%2F1.1&ech=xyz&mux=1" +
            "&extra=%7B%7D&unknown=1#AE-02"
        val result = XraySubscription.parseBody(
            listOf(base, retuned).joinToString("\n"),
        )
        assertEquals(1, result.servers.size)
        assertEquals("AE-01", result.servers[0].name)
    }

    @Test
    fun canonicalNormalisationEquivalences() {
        fun id(link: String) =
            XraySubscription.canonicalIdOfLink(link)
        val uuid = "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE"
        val a = id(
            "vless://$uuid@Host.Example.com.:443" +
                "?type=tcp&security=none#One",
        )
        // UUID case, host case/trailing dot, blank type/security.
        val b = id(
            "vless://${uuid.lowercase()}@host.example.com:443#Two",
        )
        assertEquals(a, b)
        // SNI-only vs Host-only vs both (WS+TLS unified).
        val sniOnly = id(
            "vless://$uuid@cdn.example.com:443?type=ws" +
                "&security=tls&sni=front.example.com" +
                "&path=%2Fws%3Fed%3D2048#A",
        )
        val hostOnly = id(
            "vless://$uuid@cdn.example.com:443?type=ws" +
                "&security=tls&host=front.example.com:443" +
                "&path=/ws?ed=2048#B",
        )
        assertEquals(sniOnly, hostOnly)
        // gRPC serviceName via path vs serviceName param.
        val grpcA = id(
            "vless://$uuid@g.example.com:443?type=grpc" +
                "&security=tls&sni=g.example.com" +
                "&serviceName=svc#A",
        )
        val grpcB = id(
            "vless://$uuid@g.example.com:443?type=grpc" +
                "&security=tls&sni=g.example.com&path=%2Fsvc#B",
        )
        assertEquals(grpcA, grpcB)
    }

    @Test
    fun distinctEssentialsStayDistinct() {
        fun count(vararg links: String) = XraySubscription
            .parseBody(links.joinToString("\n")).servers.size
        val uuid = "11111111-2222-3333-4444-555555555555"
        val ws = "vless://$uuid@ae.example.com:443?type=ws" +
            "&security=tls&sni=ae.example.com&path=%2Fws#AE-01"
        // Different path / SNI / transport / flow / credential.
        assertEquals(2, count(ws, ws.replace("%2Fws", "%2Fother")))
        assertEquals(
            2,
            count(ws, ws.replace("sni=ae", "sni=other")),
        )
        assertEquals(2, count(ws, ws.replace("type=ws", "type=tcp")))
        assertEquals(
            2,
            count(
                "vless://$uuid@ae.example.com:443" +
                    "?security=reality&sni=ae.example.com" +
                    "&pbk=KEYONE&sid=ab#AE-01",
                "vless://$uuid@ae.example.com:443" +
                    "?security=reality&sni=ae.example.com" +
                    "&pbk=KEYTWO&sid=ab#AE-01",
            ),
        )
        assertEquals(
            2,
            count(
                "vless://$uuid@ae.example.com:443" +
                    "?security=tls&flow=xtls-rprx-vision#AE-01",
                "vless://$uuid@ae.example.com:443" +
                    "?security=tls#AE-01",
            ),
        )
        // Header type / seed / obfs / alterId where relevant.
        assertEquals(
            2,
            count(
                "vless://$uuid@ae.example.com:443?type=kcp" +
                    "&headerType=srtp&seed=one#AE-01",
                "vless://$uuid@ae.example.com:443?type=kcp" +
                    "&headerType=srtp&seed=two#AE-01",
            ),
        )
        assertEquals(
            2,
            count(
                "hysteria2://pw@nl.example.com:443" +
                    "?sni=nl.example.com&obfs=salamander" +
                    "&obfs-password=one#NL",
                "hysteria2://pw@nl.example.com:443" +
                    "?sni=nl.example.com&obfs=salamander" +
                    "&obfs-password=two#NL",
            ),
        )
    }

    @Test
    fun jsonRowsDedupeNameFree() {
        fun config(remarks: String, fp: String) =
            """{"remarks":"$remarks","outbounds":[{"tag":"proxy",""" +
                """"protocol":"vless","settings":{"vnext":[""" +
                """{"address":"ae.example.com","port":443,""" +
                """"users":[{"id":"11111111-2222-3333-4444-""" +
                """555555555555","encryption":"none"}]}]},""" +
                """"streamSettings":{"network":"ws",""" +
                """"security":"tls","tlsSettings":{""" +
                """"serverName":"ae.example.com",""" +
                """"fingerprint":"$fp","alpn":["h2"]},""" +
                """"wsSettings":{"path":"/ws","headers":{""" +
                """"Host":"ae.example.com"}}}}]}"""
        val body = "[" + config("AE-01", "chrome") + "," +
            config("AE-02 renamed", "firefox") + "]"
        val result = XraySubscription.parseBody(body)
        assertEquals(1, result.servers.size)
        assertEquals("AE-01", result.servers[0].name)
        // Stored JSON rows dedupe via canonicalIdOfLink too.
        val stored = result.servers[0]
        val dupe = stored.copy(
            id = "rawhash", link = config("Other", "safari"),
            favourite = true, pingMs = 88,
        )
        val deduped = XraySubscription.dedupeServers(
            listOf(stored, dupe),
        )
        assertEquals(1, deduped.size)
        assertTrue(deduped[0].favourite)
        assertEquals(88, deduped[0].pingMs)
    }

    @Test
    fun displayLabelsSuffixSameNameOnly() {
        fun server(id: String, name: String) = Server(
            id = id, name = name, protocol = "vless",
            host = "secret.example.com", port = 443,
            link = "vless://x",
        )
        val labels = XraySubscription.displayLabels(
            listOf(
                server("1", "AE-01"),
                server("2", "AE-01"),
                server("3", "AE-02"),
                server("4", "ae-01"),
            ),
        )
        assertEquals("AE-01", labels["1"])
        assertEquals("AE-01 \u00b72", labels["2"])
        assertEquals("AE-02", labels["3"])
        assertEquals("ae-01 \u00b73", labels["4"])
        // No host leak in any label (locked rows).
        assertTrue(labels.values.none { it.contains("secret") })
    }

    @Test
    fun autoPingTriggerDecision() {
        assertTrue(
            XraySubscription.shouldAutoPing(
                hasServers = true,
                isPinging = false,
                alreadyAutoPinged = false,
            ),
        )
        assertFalse(
            XraySubscription.shouldAutoPing(true, true, false),
        )
        assertFalse(
            XraySubscription.shouldAutoPing(true, false, true),
        )
        assertFalse(
            XraySubscription.shouldAutoPing(false, false, false),
        )
        val parsed = XraySubscription.parseBody(vless).servers
        fun sub(id: String, servers: List<Server>) =
            Subscription(
                id = id, name = id, source = Source.USER,
                locked = false, url = "https://x.example.com/s",
                servers = servers,
            )
        assertEquals(
            listOf("a"),
            XraySubscription.autoPingIds(
                listOf(
                    sub("a", parsed),
                    sub("b", parsed),
                    sub("c", emptyList()),
                    sub("d", parsed),
                ),
                pingingIds = setOf("b"),
                autoPingedIds = setOf("d"),
            ),
        )
    }

    @Test
    fun intervalShortLabelsWhole() {
        assertEquals(
            listOf("Manual", "1h", "3h", "6h", "12h", "1d", "3d"),
            RefreshInterval.entries.map { it.shortLabel },
        )
    }

    @Test
    fun pingEndpointKeySharesDuplicates() {
        val parsed = XraySubscription.parseBody(
            listOf(vless, hy2).joinToString("\n"),
        ).servers
        assertEquals(
            "sg.example.com:443",
            XraySubscription.pingEndpointKey(parsed[0]),
        )
        assertEquals(
            "nl.example.com:443/udp-host",
            XraySubscription.pingEndpointKey(parsed[1]),
        )
    }

    @Test
    fun base64BodyParses() {
        val plain = listOf(vless, trojan, socks).joinToString("\n")
        val encoded = Base64.getEncoder()
            .encodeToString(plain.toByteArray(Charsets.UTF_8))
        // Wrapped like panels emit.
        val wrapped = encoded.chunked(40).joinToString("\n")
        val result = XraySubscription.parseBody(wrapped)
        assertEquals(3, result.servers.size)
        assertEquals(0, result.skipped)
        val urlEncoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(plain.toByteArray(Charsets.UTF_8))
        assertEquals(
            3,
            XraySubscription.parseBody(urlEncoded).servers.size,
        )
    }

    @Test
    fun socksLinkParsesAndValidates() {
        val link = XrayConfig.parseLink(socks)
        assertNotNull(link)
        assertEquals("socks", link!!.protocol)
        assertEquals("user1", link.username)
        assertEquals("pass1", link.id)
        assertEquals("us.example.com", link.host)
        assertEquals(1080, link.port)
        assertTrue(XrayConfig.looksLikeLink(socks))
        val profile = TunnelProfile(
            profileType = ProfileType.XRAY,
            xrayConfig = socks,
            profileSet = true,
        )
        assertNull(XrayConfig.validate(profile))
        // Combo cannot chain on a SOCKS upstream.
        assertNotNull(
            XrayConfig.validate(
                profile.copy(
                    xrayCombo = "socks5",
                    xrayProxyHost = "127.0.0.1",
                    xrayProxyPort = 1080,
                ),
            ),
        )
        // Base64 userinfo form.
        val b64 = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("u2:p2".toByteArray(Charsets.UTF_8))
        val link2 = XrayConfig.parseLink(
            "socks5://$b64@h.example.com:1081#X",
        )
        assertEquals("u2", link2!!.username)
        assertEquals("p2", link2.id)
    }

    @Test
    fun userInfoHeadersParse() {
        val info = XraySubscription.parseUserInfo(
            mapOf(
                "Subscription-Userinfo" to
                    "upload=100; download=900; total=2000; " +
                    "expire=1893456000",
                "Profile-Title" to "base64:" + Base64.getEncoder()
                    .encodeToString(
                        "My Plan".toByteArray(Charsets.UTF_8),
                    ),
                "Profile-Update-Interval" to "12",
            ),
        )
        assertEquals(1000L, info.usedBytes)
        assertEquals(2000L, info.totalBytes)
        assertEquals(0.5f, info.usedFraction!!, 0.001f)
        assertEquals(1893456000L, info.expireEpochSec)
        assertEquals("My Plan", info.title)
        assertEquals(12L, info.updateIntervalHours)
        assertFalse(info.isExpired(1893455999L))
        assertTrue(info.isExpired(1893456000L))
    }

    @Test
    fun urlPolicyAndRedaction() {
        assertNull(
            XraySubscription.validateUrl(
                "https://panel.example.com/sub?token=abc",
            ),
        )
        assertNotNull(
            XraySubscription.validateUrl(
                "http://panel.example.com/sub?token=abc",
            ),
        )
        assertNull(
            XraySubscription.validateUrl(
                "http://127.0.0.1:8080/sub?token=abc",
            ),
        )
        assertNotNull(XraySubscription.validateUrl("ftp://x/y"))
        val redacted = XraySubscription.redactUrl(
            "https://panel.example.com:8443/sub/SECRET?token=abc",
        )
        assertEquals("https://panel.example.com:8443", redacted)
        assertFalse(redacted.contains("SECRET"))
    }

    @Test
    fun customHeadersValidated() {
        val (headers, error) = XraySubscription.parseCustomHeaders(
            "X-Token: abc\nAuthorization: Bearer xyz",
        )
        assertNull(error)
        assertEquals(2, headers.size)
        assertNotNull(
            XraySubscription.parseCustomHeaders("Host: evil").second,
        )
        assertNotNull(
            XraySubscription.parseCustomHeaders("no colon").second,
        )
    }

    @Test
    fun refreshDueAndMergeKeepsFavourites() {
        val sub = Subscription(
            id = "user:1", name = "", source = Source.USER,
            locked = false, url = "https://x.example.com/sub",
            interval = RefreshInterval.H12,
            lastRefreshMs = 1_000_000L,
        )
        assertFalse(sub.isDue(1_000_000L + 11 * 3_600_000L))
        assertTrue(sub.isDue(1_000_000L + 12 * 3_600_000L))
        assertFalse(
            sub.copy(interval = RefreshInterval.MANUAL)
                .isDue(Long.MAX_VALUE / 2),
        )

        val parsed = XraySubscription.parseBody(vless)
        val withFav = sub.copy(
            servers = parsed.servers.map {
                it.copy(favourite = true, pingMs = 42)
            },
        )
        val merged = XraySubscription.merged(
            withFav,
            XraySubscription.FetchResult(
                servers = parsed.servers,
                skipped = 1,
                userInfo = XraySubscription.UserInfo(
                    title = "Panel Title",
                ),
            ),
            nowMs = 2_000_000L,
        )
        assertTrue(merged.servers[0].favourite)
        assertEquals(42, merged.servers[0].pingMs)
        assertEquals("Panel Title", merged.name)
        assertEquals(2_000_000L, merged.lastRefreshMs)
    }

    @Test
    fun sortAndAutoFastestUseRealPingsOnly() {
        fun server(name: String, ping: Int?, fav: Boolean = false) =
            Server(
                id = name, name = name, protocol = "vless",
                host = "h", port = 443, link = "vless://x",
                favourite = fav, pingMs = ping,
            )
        val servers = listOf(
            server("slow", 300),
            server("dead", -1),
            server("fast", 40),
            server("unknown", null),
            server("fav-slow", 500, fav = true),
        )
        assertEquals(
            listOf("fav-slow", "fast", "slow", "unknown", "dead"),
            XraySubscription.sorted(servers).map { it.name },
        )
        assertEquals(
            "fast",
            XraySubscription.autoFastest(servers)!!.name,
        )
        assertNull(
            XraySubscription.autoFastest(
                listOf(server("dead", -1), server("u", null)),
            ),
        )
    }

    @Test
    fun lockedSubtitleHidesHost() {
        val server = XraySubscription.parseBody(vless).servers[0]
        assertFalse(server.subtitle(locked = true).contains("sg."))
        assertTrue(server.subtitle(locked = false).contains("sg."))
    }

    /** One-shot fake HTTP server; returns captured request. */
    private fun fakeServer(
        response: String,
    ): Pair<Int, AtomicReference<String>> {
        val socket = ServerSocket(0)
        val captured = AtomicReference("")
        thread(isDaemon = true) {
            socket.use { server ->
                server.accept().use { client ->
                    val reader = BufferedReader(
                        InputStreamReader(client.getInputStream()),
                    )
                    val request = StringBuilder()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        request.append(line).append("\n")
                    }
                    captured.set(request.toString())
                    client.getOutputStream().write(
                        response.toByteArray(Charsets.UTF_8),
                    )
                    client.getOutputStream().flush()
                }
            }
        }
        return socket.localPort to captured
    }

    @Test
    fun fetchFromLocalFakeServer() {
        val plain = listOf(vless, trojan, socks).joinToString("\n")
        val body = Base64.getEncoder()
            .encodeToString(plain.toByteArray(Charsets.UTF_8))
        val response = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/plain\r\n" +
            "Subscription-Userinfo: upload=10; download=90; " +
            "total=1000; expire=1893456000\r\n" +
            "Profile-Title: Fake Plan\r\n" +
            "Profile-Update-Interval: 6\r\n" +
            "ETag: \"v1\"\r\n" +
            "Content-Length: ${body.length}\r\n" +
            "Connection: close\r\n\r\n" + body
        val (port, captured) = fakeServer(response)
        val outcome = XraySubscription.fetch(
            url = "http://127.0.0.1:$port/sub?token=SECRETTOKEN",
            userAgent = "FakeAgent/1.0",
            customHeaders = "X-Custom: yes",
        )
        val ok = outcome as XraySubscription.FetchOutcome.Ok
        assertEquals(3, ok.result.servers.size)
        assertEquals(100L, ok.result.userInfo.usedBytes)
        assertEquals("Fake Plan", ok.result.userInfo.title)
        assertEquals(6L, ok.result.userInfo.updateIntervalHours)
        assertEquals("\"v1\"", ok.result.etag)
        val request = captured.get()
        assertTrue(request.contains("User-Agent: FakeAgent/1.0"))
        assertTrue(request.contains("X-Custom: yes"))
    }

    @Test
    fun fetchErrorNeverLeaksToken() {
        val response = "HTTP/1.1 403 Forbidden\r\n" +
            "Content-Length: 0\r\nConnection: close\r\n\r\n"
        val (port, _) = fakeServer(response)
        val outcome = XraySubscription.fetch(
            url = "http://127.0.0.1:$port/sub?token=SECRETTOKEN",
        )
        val failed = outcome as XraySubscription.FetchOutcome.Failed
        assertTrue(failed.message.contains("403"))
        assertFalse(failed.message.contains("SECRETTOKEN"))
        assertFalse(failed.message.contains("/sub"))
    }

    @Test
    fun pingLocalServerRealAndDead() {
        val socket = ServerSocket(0)
        val alive = Server(
            id = "a", name = "local", protocol = "socks",
            host = "127.0.0.1", port = socket.localPort,
            link = socks,
        )
        thread(isDaemon = true) {
            try {
                repeat(2) { socket.accept().close() }
            } catch (_: Exception) {
            }
        }
        assertTrue(XraySubscription.pingMs(alive) > 0)
        socket.close()
        assertEquals(-1, XraySubscription.pingMs(alive))
    }

    @Test
    fun expectedCountDefaultsUnknownAndSurvivesMerge() {
        // Instant delivery: a just-published panel subscription
        // shows loading/metadata count, never a fake 0.
        val sub = Subscription(
            id = "panel:x", name = "Panel", source = Source.PANEL,
            locked = true, url = "https://example.com/sub",
        )
        assertEquals(-1, sub.expectedCount)
        val withCount = sub.copy(expectedCount = 12)
        val merged = XraySubscription.merged(
            withCount,
            XraySubscription.FetchResult(
                servers = XraySubscription.parseBody(vless).servers,
                skipped = 0,
                userInfo = XraySubscription.UserInfo(),
            ),
            nowMs = 1_000L,
        )
        assertEquals(12, merged.expectedCount)
        assertEquals(1, merged.servers.size)
        // Never-fetched subscription is always due (first fetch
        // must not wait for its interval).
        assertTrue(sub.isDue(1_000L))
    }
}
