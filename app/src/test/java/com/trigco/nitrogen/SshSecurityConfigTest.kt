package com.trigco.nitrogen

import com.trigco.nitrogen.core.Redact
import com.trigco.nitrogen.core.SshConfig
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.mergeLockedEdit
import com.trigco.nitrogen.model.unknownModeError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** SSH config/locked/security slice (v0.8.67 audit fixes). */
class SshSecurityConfigTest {

    private fun ssh(
        mode: SshMode = SshMode.DIRECT,
        locked: Boolean = false,
    ) = TunnelProfile(
        name = "Test SSH",
        profileType = ProfileType.SSH,
        profileSet = true,
        locked = locked,
        sshMode = mode,
        sshHost = "hidden-ssh.example.com",
        sshPort = 443,
        sshUsername = "hiddenuser",
        sshPassword = "hiddenpass",
        sshProxyHost = "hidden-proxy.example.com",
        sshProxyPort = 8080,
        sshProxyUsername = "proxyuser",
        sshProxyPassword = "proxypass",
        sshSocks4UserId = "socks4id",
        sshPayload = "CONNECT [host_port] HTTP/1.1[crlf]" +
            "Host: [host][crlf][crlf]",
        sshSni = "hidden-sni.example.com",
        sshDnsDomain = "ns.hidden.example.com",
        sshDnsPublicKey = "a".repeat(64),
    )

    // (1) Redact ------------------------------------------------
    @Test
    fun lockedErrorIsClassAndStageOnly() {
        val e = RuntimeException(
            "connect hidden-ssh.example.com:443 user " +
                "hiddenuser pass hiddenpass proxy " +
                "hidden-proxy.example.com:8080 sni " +
                "hidden-sni.example.com payload CONNECT",
        )
        val out = Redact.safeError(ssh(locked = true), e, "dial")
        assertTrue(out.contains("RuntimeException"))
        assertTrue(out.contains("dial"))
        for (secret in listOf(
            "hidden-ssh", "hiddenuser", "hiddenpass",
            "hidden-proxy", "hidden-sni", "443", "8080",
        )) {
            assertFalse(secret, out.contains(secret))
        }
        val msg = Redact.safeMessage(
            ssh(locked = true), e.message, "auth",
        )
        assertFalse(msg.contains("hidden-"))
        assertFalse(msg.contains("hiddenuser"))
    }

    @Test
    fun unlockedErrorStripsSecretsAndEndpoints() {
        val out = Redact.safeMessage(
            ssh(),
            "Proxy hidden-proxy.example.com:8080 refused " +
                "hidden-ssh.example.com:443 for hiddenuser:" +
                "hiddenpass via 203.0.113.7:443 sni " +
                "hidden-sni.example.com id socks4id " +
                "other.example.org:8443",
            "dial",
        )
        for (secret in listOf(
            "hidden-ssh", "hidden-proxy", "hidden-sni",
            "hiddenuser", "hiddenpass", "203.0.113.7",
            "socks4id", "other.example.org:8443",
        )) {
            assertFalse(secret, out.contains(secret))
        }
        assertTrue(out.contains("refused"))
    }

    // (2) unknown mode refuse ----------------------------------
    @Test
    fun unknownStoredModesMarkUnusable() {
        assertEquals(
            "unknown-ssh-mode",
            unknownModeError("SSH", "FUTURE_MODE", "", "", "", ""),
        )
        assertEquals(
            "unknown-ovpn-mode",
            unknownModeError("OPENVPN", "", "FUTURE", "", "", ""),
        )
        assertEquals(
            "unknown-transport",
            unknownModeError("DNS", "", "", "FUTURE", "VPN", ""),
        )
        assertEquals(
            "unknown-ssh-dns-transport",
            unknownModeError(
                "SSH", "SLOWDNS", "", "", "", "TCP",
            ),
        )
        assertEquals(
            "unknown-profile-type",
            unknownModeError("FUTURETYPE", "", "", "", "", ""),
        )
        // Xray/WireGuard are known types now and have no DNS
        // transport/tunnel mode: stale values must not brick them.
        assertEquals(
            "",
            unknownModeError("XRAY", "", "", "FUTURE", "FUTURE", ""),
        )
        assertEquals(
            "",
            unknownModeError(
                "WIREGUARD", "", "", "FUTURE", "FUTURE", "",
            ),
        )
        // Absent = pre-field defaults, known = fine, stale
        // irrelevant fields do not brick a profile.
        assertEquals(
            "", unknownModeError("SSH", "DIRECT", "", "", "", ""),
        )
        assertEquals("", unknownModeError("", "", "", "", "", ""))
        assertEquals(
            "",
            unknownModeError("DNS", "FUTURE", "", "UDP", "VPN", ""),
        )
        val broken = ssh().copy(configError = "unknown-ssh-mode")
        assertFalse(broken.hasUsableCredentials)
        assertFalse(broken.isConfigured)
        assertNotNull(SshConfig.validate(broken))
    }

    @Test
    fun panelModeAliases() {
        assertEquals(SshMode.SSL_SNI, SshConfig.modeFromName("ssl"))
        assertEquals(
            SshMode.WS_TLS, SshConfig.modeFromName("wss"),
        )
        assertEquals(
            SshMode.SOCKS4_PROXY,
            SshConfig.modeFromName("socks4"),
        )
        assertEquals(
            SshMode.SLOWDNS, SshConfig.modeFromName("dnstt"),
        )
        assertEquals(
            SshMode.HTTP_PROXY_PAYLOAD,
            SshConfig.modeFromName("http-proxy-payload"),
        )
        assertNull(SshConfig.modeFromName("future-mode"))
        assertNull(SshConfig.modeFromName(""))
    }

    @Test
    fun nitUnknownModesRefuse() {
        fun plain(profileJson: String): ByteArray =
            ("""{"format":"nitrogen-profile","formatVersion":6,""" +
                """"kind":"plain","note":"","expiresAtEpochMs":0,""" +
                """"boundHwid":"","profile":$profileJson}""")
                .toByteArray()
        // Unknown SSH mode
        try {
            ProfileNit.decode(
                plain(
                    """{"profileType":"SSH","sshMode":"FUTURE",""" +
                        """"sshHost":"h.example.com",""" +
                        """"sshUsername":"u","sshPassword":"p"}""",
                ),
            )
            fail("unknown ssh mode accepted")
        } catch (_: ProfileNit.NitException) {
        }
        // Alias SSH mode accepted
        val alias = ProfileNit.decode(
            plain(
                """{"profileType":"SSH","sshMode":"ssl",""" +
                    """"sshHost":"h.example.com",""" +
                    """"sshUsername":"u","sshPassword":"p",""" +
                    """"sshSni":"s.example.com"}""",
            ),
        )
        assertEquals(SshMode.SSL_SNI, alias.sshMode)
        // Unknown OpenVPN mode refuses (not DIRECT)
        try {
            ProfileNit.decode(
                plain(
                    """{"profileType":"OPENVPN",""" +
                        """"ovpnMode":"FUTURE",""" +
                        """"ovpnConfig":"remote h 1194"}""",
                ),
            )
            fail("unknown ovpn mode accepted")
        } catch (_: ProfileNit.NitException) {
        }
        // Unknown profile type refuses (not DNS)
        try {
            ProfileNit.decode(
                plain(
                    """{"profileType":"WIREGUARD",""" +
                        """"domain":"v.example.com",""" +
                        """"publicKey":"${"a".repeat(64)}",""" +
                        """"resolver":"8.8.8.8",""" +
                        """"recordTypes":["TXT"],""" +
                        """"transport":"UDP","mode":"VPN"}""",
                ),
            )
            fail("unknown profile type accepted")
        } catch (_: ProfileNit.NitException) {
        }
        assertEquals(OvpnMode.DIRECT, OvpnMode.DIRECT)
    }

    // (3) locked edit blank/validate ---------------------------
    @Test
    fun lockedMergeBlankKeepsAndDnsTransportMerges() {
        val current = ssh(SshMode.SLOWDNS, locked = true)
            .copy(sshDnsTransport = Transport.UDP)
        // Blank locked form: hidden fields blank, only the
        // resolver transport changed.
        val edited = TunnelProfile(
            profileType = ProfileType.SSH,
            sshMode = SshMode.SLOWDNS,
            sshDnsTransport = Transport.DOH,
        )
        val merged = current.mergeLockedEdit(edited)
        assertEquals(Transport.DOH, merged.sshDnsTransport)
        assertEquals(current.sshHost, merged.sshHost)
        assertEquals(current.sshPassword, merged.sshPassword)
        assertEquals(current.sshProxyHost, merged.sshProxyHost)
        assertEquals(current.sshProxyPort, merged.sshProxyPort)
        assertEquals(
            current.sshProxyPassword, merged.sshProxyPassword,
        )
        assertEquals(current.sshPayload, merged.sshPayload)
        assertEquals(current.sshSni, merged.sshSni)
        assertEquals(
            current.sshSocks4UserId, merged.sshSocks4UserId,
        )
        assertTrue(merged.hasUsableCredentials)
        assertNull(SshConfig.validate(merged))
        // Non-blank replacement still applies.
        val replaced = current.mergeLockedEdit(
            edited.copy(sshProxyHost = "new-proxy.example.com"),
        )
        assertEquals(
            "new-proxy.example.com", replaced.sshProxyHost,
        )
    }

    // (4) preResolve hosts -------------------------------------
    @Test
    fun preResolveHostsModeAware() {
        assertEquals(
            emptyList<String>(),
            SshConfig.preResolveHosts(ssh(SshMode.SLOWDNS)),
        )
        for (mode in SshConfig.proxyModes) {
            assertEquals(
                mode.name,
                listOf("hidden-proxy.example.com"),
                SshConfig.preResolveHosts(ssh(mode)),
            )
        }
        for (mode in listOf(
            SshMode.DIRECT, SshMode.DIRECT_PAYLOAD,
        )) {
            assertEquals(
                mode.name,
                listOf("hidden-ssh.example.com"),
                SshConfig.preResolveHosts(ssh(mode)),
            )
        }
        // SSL/WS dial the front (proxy) host when set...
        for (mode in listOf(
            SshMode.SSL_SNI, SshMode.WS, SshMode.WS_TLS,
        )) {
            assertEquals(
                mode.name,
                listOf("hidden-proxy.example.com"),
                SshConfig.preResolveHosts(ssh(mode)),
            )
            // ...else the SSH host. Never both, never SNI.
            assertEquals(
                mode.name,
                listOf("hidden-ssh.example.com"),
                SshConfig.preResolveHosts(
                    ssh(mode).copy(sshProxyHost = ""),
                ),
            )
        }
    }

    // (5) export clamp -----------------------------------------
    @Test
    fun lockedReExportCannotExtendOrStrip() {
        val expiry = System.currentTimeMillis() + 86_400_000L
        val hwid = "0123456789ABCDEF0123456789ABCDEF"
        val locked = ssh(locked = true).copy(
            expiresAtEpochMs = expiry, boundHwid = hwid,
        )
        // Extend + strip attempt via encode()
        val bytes = ProfileNit.encode(
            locked, locked = true, password = null,
            expiresAtEpochMs = expiry + 86_400_000L,
            boundHwid = "",
        )
        val decoded = ProfileNit.decode(bytes, deviceHwid = hwid)
        assertEquals(expiry, decoded.expiresAtEpochMs)
        assertEquals(hwid, decoded.boundHwid)
        // Remove-expiry attempt (0 = never) also clamps.
        val bytes2 = ProfileNit.encode(
            locked, locked = true, password = null,
            expiresAtEpochMs = 0, boundHwid = "",
        )
        assertEquals(
            expiry,
            ProfileNit.decode(bytes2, deviceHwid = hwid)
                .expiresAtEpochMs,
        )
        // Shortening is allowed.
        val shorter = expiry - 3_600_000L
        val bytes3 = ProfileNit.encode(
            locked, locked = true, password = null,
            expiresAtEpochMs = shorter, boundHwid = hwid,
        )
        assertEquals(
            shorter,
            ProfileNit.decode(bytes3, deviceHwid = hwid)
                .expiresAtEpochMs,
        )
        // encodeServer path clamps identically.
        val key = ByteArray(32) { it.toByte() }
        val serverBytes = ProfileNit.encodeServer(
            locked, "pid", key,
            expiresAtEpochMs = 0, boundHwid = "",
        )
        val serverDecoded = ProfileNit.decodeServer(
            serverBytes, key, deviceHwid = hwid,
        )
        assertEquals(expiry, serverDecoded.expiresAtEpochMs)
        assertEquals(hwid, serverDecoded.boundHwid)
    }

    @Test
    fun ephemeralRefusedBothEncodePaths() {
        val ephemeral = ssh(locked = true)
            .copy(serverProfileId = "default-ssh")
        try {
            ProfileNit.encode(
                ephemeral, locked = true, password = null,
            )
            fail("ephemeral encode accepted")
        } catch (_: ProfileNit.NitException) {
        }
        try {
            ProfileNit.encodeServer(
                ephemeral, "pid", ByteArray(32),
            )
            fail("ephemeral encodeServer accepted")
        } catch (_: ProfileNit.NitException) {
        }
        // Unknown-mode profile cannot export as DIRECT either.
        try {
            ProfileNit.encode(
                ssh().copy(configError = "unknown-ssh-mode"),
                locked = false, password = null,
            )
            fail("configError encode accepted")
        } catch (_: ProfileNit.NitException) {
        }
    }

    // (6) fingerprint case-sensitive ---------------------------
    @Test
    fun fingerprintSha256CaseSensitive() {
        var blob = byteArrayOf(1, 2, 3)
        var sha = SshConfig.fingerprintSha256(blob)
        var i = 0
        while (sha.none { it in 'A'..'Z' } && i < 100) {
            blob = byteArrayOf(i.toByte(), 7, 9)
            sha = SshConfig.fingerprintSha256(blob)
            i++
        }
        assertTrue(sha.any { it in 'A'..'Z' })
        assertTrue(SshConfig.fingerprintMatches(sha, blob))
        assertTrue(
            SshConfig.fingerprintMatches(
                sha.removePrefix("SHA256:"), blob,
            ),
        )
        assertTrue(
            SshConfig.fingerprintMatches("$sha=", blob),
        )
        // Lowercased base64 is a DIFFERENT pin: must not match.
        assertFalse(
            SshConfig.fingerprintMatches(sha.lowercase(), blob),
        )
        assertFalse(
            SshConfig.normalizeFingerprint(sha) ==
                SshConfig.normalizeFingerprint(sha.lowercase()),
        )
        // MD5 hex stays case-insensitive.
        val md5 = SshConfig.fingerprintMd5Hex(blob)
        assertTrue(
            SshConfig.fingerprintMatches(md5.uppercase(), blob),
        )
        // Validation.
        assertTrue(SshConfig.isValidFingerprint(""))
        assertTrue(SshConfig.isValidFingerprint(sha))
        assertTrue(SshConfig.isValidFingerprint(md5))
        assertFalse(SshConfig.isValidFingerprint("SHA256:short"))
        assertFalse(SshConfig.isValidFingerprint("not-a-pin!!"))
        assertFalse(
            SshConfig.fingerprintMatches("SHA256:short", blob),
        )
        assertNotNull(
            SshConfig.validate(
                ssh().copy(sshHostKeyFingerprint = "SHA256:x"),
            ),
        )
    }

    // (8) SOCKS4 userid plumbing -------------------------------
    @Test
    fun socks4UserIdNitRoundTripAndValidate() {
        val profile = ssh(SshMode.SOCKS4_PROXY)
        assertNull(SshConfig.validate(profile))
        val decoded = ProfileNit.decode(
            ProfileNit.encode(
                profile, locked = false, password = null,
            ),
        )
        assertEquals("socks4id", decoded.sshSocks4UserId)
        assertNotNull(
            SshConfig.validate(
                profile.copy(sshSocks4UserId = "has space"),
            ),
        )
    }

    // (5b) header cannot rebind / invalid bind refuses ----
    @Test
    fun nitHeaderCannotRebindAndInvalidBindRefuses() {
        val hwidA = "0123456789ABCDEF0123456789ABCDEF"
        val hwidB = "FEDCBA9876543210FEDCBA9876543210"
        fun plain(headerBound: String, payloadBound: String) =
            ("""{"format":"nitrogen-profile","formatVersion":6,""" +
                """"kind":"plain","note":"","expiresAtEpochMs":0,""" +
                """"boundHwid":"$headerBound","profile":""" +
                """{"profileType":"SSH","sshMode":"DIRECT",""" +
                """"sshHost":"h.example.com","sshUsername":"u",""" +
                """"sshPassword":"p","boundHwid":"$payloadBound"}}""")
                .toByteArray()
        // Header naming another HWID never rebinds: the
        // import refuses on this device instead.
        try {
            ProfileNit.decode(
                plain(hwidB, hwidA), deviceHwid = hwidA,
            )
            fail("header rebind accepted")
        } catch (_: ProfileNit.HwidMismatchException) {
        }
        // Header stripping the bind does not strip it: the
        // payload bind survives the merge.
        val decoded = ProfileNit.decode(
            plain("", hwidA), deviceHwid = hwidA,
        )
        assertEquals(hwidA, decoded.boundHwid)
        // Present-but-invalid payload bind refuses, not strips.
        try {
            ProfileNit.decode(plain("", "not-a-hwid"))
            fail("invalid payload bind accepted")
        } catch (_: ProfileNit.NitException) {
        }
    }

    // (7b) stale other-engine fields never export ----------
    @Test
    fun nitExportClearsStaleEngineFields() {
        val dns = TunnelProfile(
            name = "DNS",
            profileType = ProfileType.DNS,
            profileSet = true,
            domain = "v.example.com",
            publicKey = "a".repeat(64),
            sshHost = "stale.example.com",
            sshPassword = "stale-ssh-secret",
            ovpnConfig = "remote stale 1194",
            ovpnPassword = "stale-ovpn-secret",
        )
        val bytes = ProfileNit.encode(
            dns, locked = false, password = null,
        )
        val text = bytes.toString(Charsets.UTF_8)
        assertFalse(text.contains("stale-ssh-secret"))
        assertFalse(text.contains("stale-ovpn-secret"))
        assertFalse(text.contains("stale.example.com"))
        val decoded = ProfileNit.decode(bytes)
        assertEquals("", decoded.sshPassword)
        assertEquals("", decoded.ovpnConfig)
    }
}
