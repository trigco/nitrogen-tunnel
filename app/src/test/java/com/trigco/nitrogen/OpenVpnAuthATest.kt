package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.ui.OvpnForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * OpenVPN auth/config variant matrix: every auth shape a
 * provider ships, external-file resolution, legacy directive
 * conversion, and honest line-named errors. PEM bodies are
 * markers only — the parser validates structure, the core
 * validates cryptography.
 */
class OpenVpnAuthATest {

    private val caBlock = """
        <ca>
        -----BEGIN CERTIFICATE-----
        Q0E=
        -----END CERTIFICATE-----
        </ca>
    """.trimIndent()

    private val certBlock = """
        <cert>
        -----BEGIN CERTIFICATE-----
        Q0VSVA==
        -----END CERTIFICATE-----
        </cert>
    """.trimIndent()

    private val keyBlock = """
        <key>
        -----BEGIN PRIVATE KEY-----
        S0VZ
        -----END PRIVATE KEY-----
        </key>
    """.trimIndent()

    private fun config(vararg extra: String): String =
        (listOf(
            "client",
            "dev tun",
            "proto udp",
            "remote vpn.example.com 1194",
        ) + extra).joinToString("\n")

    private fun profile(cfg: String) = TunnelProfile(
        profileType = ProfileType.OPENVPN,
        ovpnConfig = cfg,
        ovpnUsername = "user",
        ovpnPassword = "pass",
    )

    private fun expectError(
        cfg: String,
        vararg needles: String,
    ): String {
        try {
            OpenVpnConfig.parse(cfg)
            fail("config must be refused: $cfg")
        } catch (e: OpenVpnConfig.ConfigException) {
            for (needle in needles) {
                assertTrue(
                    "error '${e.message}' must name '$needle'",
                    e.message!!.contains(needle),
                )
            }
            return e.message!!
        }
        error("unreachable")
    }

    @Test
    fun userPassOnly() {
        val parsed = OpenVpnConfig.parse(
            config("auth-user-pass", caBlock),
        )
        assertEquals(
            OpenVpnConfig.AuthKind.USER_PASS, parsed.authKind,
        )
        assertTrue(parsed.needsAuthUserPass)
        assertFalse(parsed.hasClientCert)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(config("auth-user-pass", caBlock)), null,
        )
        assertTrue(prepared.contains("setenv CLIENT_CERT 0"))
    }

    @Test
    fun authUserPassFileAcceptedAndStrippedForCore() {
        val cfg = config("auth-user-pass login.txt", caBlock)
        val parsed = OpenVpnConfig.parse(cfg)
        assertTrue(parsed.needsAuthUserPass)
        assertEquals("login.txt", parsed.authUserPassFile)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg), null,
        )
        assertTrue(
            prepared.lines().any { it.trim() == "auth-user-pass" },
        )
        assertFalse(prepared.contains("login.txt"))
    }

    @Test
    fun inlineAuthPairVerbatimPassword() {
        val cfg = config(
            caBlock,
            "<auth-user-pass>\nalice\np@ss word\n</auth-user-pass>",
        )
        val parsed = OpenVpnConfig.parse(cfg)
        assertTrue(parsed.hasInlineAuth)
        assertEquals("alice", parsed.inlineUsername)
        assertEquals("p@ss word", parsed.inlinePassword)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg).copy(
                ovpnUsername = "", ovpnPassword = "",
            ),
            null,
        )
        // Creds travel via API; directive remains, block goes.
        assertTrue(prepared.contains("auth-user-pass"))
        assertFalse(prepared.contains("p@ss word"))
    }

    @Test
    fun certOnlyAndCertPlusPass() {
        val certOnly = OpenVpnConfig.parse(
            config(caBlock, certBlock, keyBlock),
        )
        assertEquals(
            OpenVpnConfig.AuthKind.CERT_ONLY, certOnly.authKind,
        )
        assertFalse(certOnly.needsAuthUserPass)
        assertTrue(certOnly.hasClientCert)

        val both = OpenVpnConfig.parse(
            config(
                "auth-user-pass", caBlock, certBlock, keyBlock,
            ),
        )
        assertEquals(
            OpenVpnConfig.AuthKind.CERT_AND_USER_PASS,
            both.authKind,
        )
        val prepared = OpenVpnConfig.prepareForCore(
            profile(
                config(
                    "auth-user-pass", caBlock,
                    certBlock, keyBlock,
                ),
            ),
            null,
        )
        assertFalse(prepared.contains("CLIENT_CERT 0"))
    }

    @Test
    fun certKeyMismatchNamed() {
        expectError(
            config(caBlock, certBlock), "certificate", "key",
        )
        expectError(
            config(caBlock, keyBlock), "private key", "cert",
        )
    }

    @Test
    fun externalFilesAggregatedWithLines() {
        val cfg = config(
            "ca ca.crt",
            "cert client.crt",
            "key client.key",
            "tls-auth ta.key 1",
            "auth-user-pass",
        )
        val message = expectError(
            cfg, "ca ca.crt", "cert client.crt",
            "key client.key", "tls-auth ta.key",
        )
        assertTrue(message.contains("line 5"))
        assertTrue(message.contains("line 8"))
        val parsed = OpenVpnConfig.parse(
            cfg, allowExternalFiles = true,
        )
        assertEquals(4, parsed.externalFiles.size)
        assertEquals(1, parsed.keyDirection)
    }

    @Test
    fun resolveExternalFilesInlinesEverything() {
        val cfg = config(
            "ca ca.crt",
            "cert client.crt",
            "key client.key",
            "tls-auth ta.key 1",
            "auth-user-pass",
        )
        val resolved = OpenVpnConfig.resolveExternalFiles(
            cfg,
            mapOf(
                "ca.crt" to caBlock
                    .substringAfter("\n")
                    .substringBeforeLast("\n")
                    .toByteArray(),
                "client.crt" to (
                    "-----BEGIN CERTIFICATE-----\nQ0VSVA==\n" +
                        "-----END CERTIFICATE-----"
                    ).toByteArray(),
                "client.key" to (
                    "-----BEGIN PRIVATE KEY-----\nS0VZ\n" +
                        "-----END PRIVATE KEY-----"
                    ).toByteArray(),
                "ta.key" to (
                    "-----BEGIN OpenVPN Static key V1-----\n" +
                        "abcd\n-----END OpenVPN Static key V1-----"
                    ).toByteArray(),
            ),
        )
        val parsed = OpenVpnConfig.parse(resolved.config)
        assertTrue(parsed.hasClientCert)
        assertTrue(parsed.hasInlineCa)
        assertTrue(resolved.config.contains("<tls-auth>"))
        assertTrue(resolved.config.contains("key-direction 1"))
        assertFalse(resolved.config.contains("ca.crt"))
    }

    @Test
    fun resolveMissingFilesAggregated() {
        try {
            OpenVpnConfig.resolveExternalFiles(
                config("ca ca.crt", "cert client.crt"),
                mapOf(
                    "ca.crt" to (
                        "-----BEGIN CERTIFICATE-----\nQQ==\n" +
                            "-----END CERTIFICATE-----"
                        ).toByteArray(),
                ),
            )
            fail("missing cert must be refused")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("cert client.crt"))
            assertTrue(e.message!!.contains("line 6"))
        }
    }

    @Test
    fun resolveAuthAndAskpassFiles() {
        val cfg = config(
            caBlock, certBlock,
            "<key>\n-----BEGIN ENCRYPTED PRIVATE KEY-----\n" +
                "S0VZ\n-----END ENCRYPTED PRIVATE KEY-----\n</key>",
            "askpass keypass.txt",
            "auth-user-pass login.txt",
        )
        val resolved = OpenVpnConfig.resolveExternalFiles(
            cfg,
            mapOf(
                "login.txt" to "bob\nhunter2\n".toByteArray(),
                "keypass.txt" to "keysecret\n".toByteArray(),
            ),
        )
        assertEquals("keysecret", resolved.keyPassword)
        // Passphrase never lands in config text.
        assertFalse(resolved.config.contains("keysecret"))
        assertFalse(resolved.config.contains("askpass"))
        val parsed = OpenVpnConfig.parse(resolved.config)
        assertEquals("bob", parsed.inlineUsername)
        assertTrue(parsed.needsKeyPassword)
    }

    @Test
    fun resolvePkcs12BinaryAndInlinePkcs12() {
        val der = byteArrayOf(0x30, 0x82.toByte(), 1, 2, 3, 4)
        val resolved = OpenVpnConfig.resolveExternalFiles(
            config("pkcs12 client.p12", "auth-user-pass"),
            mapOf("client.p12" to der),
        )
        val parsed = OpenVpnConfig.parse(resolved.config)
        assertTrue(parsed.hasPkcs12)
        assertEquals(
            OpenVpnConfig.AuthKind.PKCS12_AND_USER_PASS,
            parsed.authKind,
        )
        assertTrue(
            OpenVpnConfig.hasClientCert(resolved.config),
        )
        val prepared = OpenVpnConfig.prepareForCore(
            profile(resolved.config), null,
        )
        // A pkcs12 bundle IS a client cert: never disabled.
        assertFalse(prepared.contains("CLIENT_CERT 0"))
        assertTrue(prepared.contains("<pkcs12>"))
    }

    @Test
    fun encryptedKeyAndAskpassNeedKeyPassword() {
        val cfg = config(
            caBlock, certBlock,
            "<key>\n-----BEGIN RSA PRIVATE KEY-----\n" +
                "Proc-Type: 4,ENCRYPTED\nDEK-Info: AES-256-CBC,00\n" +
                "\nS0VZ\n-----END RSA PRIVATE KEY-----\n</key>",
            "askpass",
        )
        val parsed = OpenVpnConfig.parse(cfg)
        assertTrue(parsed.needsKeyPassword)
        assertTrue(parsed.hasAskpass)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg), null,
        )
        assertFalse(prepared.contains("askpass"))
    }

    @Test
    fun authNocacheAndRenegValidated() {
        val cfg = config(
            "auth-user-pass", "auth-nocache",
            "reneg-sec 3600", "reneg-bytes 1000000",
            caBlock,
        )
        val parsed = OpenVpnConfig.parse(cfg)
        assertTrue(parsed.authNoCache)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg), null,
        )
        assertTrue(prepared.contains("reneg-sec 3600"))
        expectError(
            config("reneg-sec soon", caBlock),
            "reneg-sec", "Line 5",
        )
        expectError(
            config("auth-retry maybe", caBlock), "auth-retry",
        )
        expectError(
            config("keepalive 10", caBlock), "keepalive",
        )
    }

    @Test
    fun remoteCertTlsAndNsCertTypeConversion() {
        val cfg = config(
            "auth-user-pass", "ns-cert-type server", caBlock,
        )
        val parsed = OpenVpnConfig.parse(cfg)
        assertTrue(
            parsed.warnings.any { it.contains("ns-cert-type") },
        )
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg), null,
        )
        assertTrue(prepared.contains("remote-cert-tls server"))
        assertFalse(prepared.contains("ns-cert-type"))

        // Modern directive already present: no duplicate.
        val both = config(
            "remote-cert-tls server", "ns-cert-type server",
            caBlock,
        )
        val preparedBoth = OpenVpnConfig.prepareForCore(
            profile(both), null,
        )
        assertEquals(
            1,
            preparedBoth.lines().count {
                it.trim().startsWith("remote-cert-tls")
            },
        )
        expectError(
            config("remote-cert-tls banana", caBlock),
            "remote-cert-tls", "Line 5",
        )
        expectError(
            config("ns-cert-type banana", caBlock),
            "ns-cert-type",
        )
    }

    @Test
    fun verifyX509NameAndTlsRemoteConversion() {
        for (type in listOf("subject", "name", "name-prefix")) {
            OpenVpnConfig.parse(
                config(
                    "verify-x509-name server.example.com $type",
                    caBlock,
                ),
            )
        }
        expectError(
            config(
                "verify-x509-name server.example.com bogus",
                caBlock,
            ),
            "verify-x509-name",
        )
        val prepared = OpenVpnConfig.prepareForCore(
            profile(
                config("tls-remote server.example.com", caBlock),
            ),
            null,
        )
        assertTrue(
            prepared.contains(
                "verify-x509-name \"server.example.com\" name",
            ),
        )
        assertFalse(prepared.contains("tls-remote"))
    }

    @Test
    fun legacyCipherHonestError() {
        expectError(
            config("cipher BF-CBC", "auth-user-pass", caBlock),
            "BF-CBC", "Line 5", "legacy",
        )
        expectError(
            config("cipher DES-CBC", caBlock), "DES-CBC",
        )
        expectError(
            config("cipher AES-999-GCM", caBlock), "cipher",
        )
        // BF cipher line + supported data-ciphers: warn + drop.
        val cfg = config(
            "cipher BF-CBC",
            "data-ciphers AES-256-GCM:AES-128-CBC",
            caBlock,
        )
        val parsed = OpenVpnConfig.parse(cfg)
        assertTrue(
            parsed.warnings.any { it.contains("BF-CBC") },
        )
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg), null,
        )
        assertFalse(prepared.contains("BF-CBC"))
        assertTrue(
            prepared.contains(
                "data-ciphers AES-256-GCM:AES-128-CBC",
            ),
        )
    }

    @Test
    fun dataCiphersSanitizedAndFallbackRules() {
        val mixed = config(
            "data-ciphers BF-CBC:AES-256-GCM",
            "data-ciphers-fallback BF-CBC",
            caBlock,
        )
        val parsed = OpenVpnConfig.parse(mixed)
        assertEquals(2, parsed.warnings.size)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(mixed), null,
        )
        assertTrue(
            prepared.contains("data-ciphers AES-256-GCM"),
        )
        assertFalse(prepared.contains("BF-CBC"))

        expectError(
            config("data-ciphers BF-CBC:DES-CBC", caBlock),
            "data-ciphers", "legacy",
        )
        // Fallback alone must still gain a data-ciphers list
        // (old prefix check mistook fallback for the list).
        val fallbackOnly = OpenVpnConfig.prepareForCore(
            profile(
                config(
                    "data-ciphers-fallback AES-128-CBC",
                    caBlock,
                ),
            ),
            null,
        )
        assertTrue(
            fallbackOnly.lines().any {
                it.startsWith("data-ciphers ")
            },
        )
    }

    @Test
    fun cipherNoneLeftAlone() {
        val prepared = OpenVpnConfig.prepareForCore(
            profile(
                config("cipher none", "auth none", caBlock),
            ),
            null,
        )
        assertTrue(prepared.contains("cipher none"))
        assertFalse(prepared.contains("data-ciphers AES"))
    }

    @Test
    fun compressAndCompLzoValidated() {
        for (line in listOf(
            "compress", "compress lzo", "compress lz4-v2",
            "compress stub-v2", "comp-lzo yes",
            "comp-lzo adaptive",
        )) {
            val cfg = config(line, caBlock)
            OpenVpnConfig.parse(cfg)
            assertTrue(
                line, OpenVpnConfig.hasCompression(cfg),
            )
        }
        val noComp = config("comp-lzo no", caBlock)
        OpenVpnConfig.parse(noComp)
        assertFalse(OpenVpnConfig.hasCompression(noComp))
        expectError(
            config("compress zip", caBlock), "compress",
        )
        expectError(
            config("comp-lzo maybe", caBlock), "comp-lzo",
        )
    }

    @Test
    fun authDigestValidated() {
        for (digest in listOf(
            "SHA1", "SHA256", "SHA512", "MD5", "none",
        )) {
            OpenVpnConfig.parse(
                config("auth $digest", caBlock),
            )
        }
        expectError(
            config("auth SHA999", caBlock), "auth", "Line 5",
        )
    }

    @Test
    fun tlsVersionCipherProfileValidated() {
        OpenVpnConfig.parse(
            config(
                "tls-version-min 1.2",
                "tls-version-max 1.3",
                "tls-cipher TLS-ECDHE-RSA-WITH-AES-256-GCM-SHA384",
                "tls-ciphersuites TLS_AES_256_GCM_SHA384",
                "tls-cert-profile preferred",
                caBlock,
            ),
        )
        expectError(
            config(
                "tls-version-min 1.3", "tls-version-max 1.2",
                caBlock,
            ),
            "tls-version-min", "tls-version-max",
        )
        expectError(
            config("tls-version-min 2.0", caBlock),
            "tls-version-min",
        )
        expectError(
            config("tls-cert-profile banana", caBlock),
            "tls-cert-profile",
        )
        expectError(
            config("tls-cipher", caBlock), "tls-cipher",
        )
    }

    @Test
    fun keyDirectionValidated() {
        val parsed = OpenVpnConfig.parse(
            config("key-direction 1", caBlock),
        )
        assertEquals(1, parsed.keyDirection)
        expectError(
            config("key-direction 2", caBlock),
            "key-direction",
        )
        expectError(
            config("tls-auth ta.key 7", caBlock),
            "tls-auth", "direction",
        )
    }

    @Test
    fun crlAndExtraCertsInline() {
        val cfg = config(
            caBlock, certBlock, keyBlock,
            "<extra-certs>\n-----BEGIN CERTIFICATE-----\n" +
                "QQ==\n-----END CERTIFICATE-----\n</extra-certs>",
            "<crl-verify>\n-----BEGIN X509 CRL-----\nQQ==\n" +
                "-----END X509 CRL-----\n</crl-verify>",
        )
        OpenVpnConfig.parse(cfg)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg), null,
        )
        assertTrue(prepared.contains("<crl-verify>"))
        expectError(
            config("<ca>\n</ca>"), "<ca>", "Line 5",
        )
        expectError(
            config("<cert>\nnot a cert\n</cert>", keyBlock),
            "<cert>",
        )
    }

    @Test
    fun remoteProtoDevServerValidation() {
        expectError(
            "client\nremote vpn.example.com https\n" + caBlock,
            "remote", "port",
        )
        expectError(
            "client\nremote vpn.example.com 99999\n" + caBlock,
            "remote", "range",
        )
        expectError(
            "client\nremote vpn.example.com 1194 sctp\n" +
                caBlock,
            "remote", "sctp",
        )
        expectError(
            config("proto sctp", caBlock), "proto",
        )
        expectError(
            config("dev tap", caBlock), "TAP",
        )
        expectError(
            config("server 10.8.0.0 255.255.255.0", caBlock),
            "server",
        )
        expectError(
            config("plugin evil.so", caBlock), "plugin",
        )
        // Bare remote defaults to 1194 like OpenVPN.
        val bare = OpenVpnConfig.parse(
            "client\nremote vpn.example.com\n" + caBlock,
        )
        assertEquals(1194, bare.primary?.port)
    }

    @Test
    fun bomDashesTrailingCommentAndWindowsPath() {
        val cfg = "\uFEFF--client\n--dev tun # tunnel\n" +
            "--proto udp ; comment\n" +
            "--remote vpn.example.com 1194 udp\n" +
            "--auth-user-pass\n" + caBlock
        val parsed = OpenVpnConfig.parse(cfg)
        assertEquals("vpn.example.com", parsed.primary?.host)
        assertTrue(parsed.needsAuthUserPass)
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg), null,
        )
        assertFalse(prepared.contains("--remote"))

        expectError(
            config("ca \"C:\\\\vpn files\\\\ca.crt\""),
            "ca.crt",
        )
    }

    @Test
    fun connectionBlockRules() {
        val cfg = config(
            caBlock,
            "<connection>\nproto tcp-client\n" +
                "remote other.example.com 443\n</connection>",
        )
        val parsed = OpenVpnConfig.parse(cfg)
        assertEquals(2, parsed.remotes.size)
        expectError(
            config(
                caBlock,
                "<connection>\nup evil.sh\n</connection>",
            ),
            "up",
        )
        val message = expectError(
            config(
                caBlock,
                "<connection>\nca ca.crt\n</connection>",
            ),
            "ca ca.crt",
        )
        assertTrue(message.contains("line"))
    }

    @Test
    fun staticChallengeParsed() {
        val cfg = config(
            "auth-user-pass",
            "static-challenge \"Enter OTP\" 1",
            caBlock,
        )
        val parsed = OpenVpnConfig.parse(cfg)
        assertEquals("Enter OTP", parsed.staticChallenge)
        assertTrue(parsed.needsAuthUserPass)
        expectError(
            config("static-challenge \"OTP\" 9", caBlock),
            "static-challenge",
        )
    }

    @Test
    fun platformDirectivesDroppedForCore() {
        val cfg = config(
            "auth-user-pass",
            "block-outside-dns",
            "register-dns",
            "log C:\\\\vpn.log",
            "user nobody",
            "explicit-exit-notify 1",
            caBlock,
        )
        val prepared = OpenVpnConfig.prepareForCore(
            profile(cfg), null,
        )
        assertFalse(prepared.contains("block-outside-dns"))
        assertFalse(prepared.contains("register-dns"))
        assertFalse(prepared.contains("vpn.log"))
        // UDP keeps explicit-exit-notify; TCP drops it.
        assertTrue(prepared.contains("explicit-exit-notify"))
        val tcpPrepared = OpenVpnConfig.prepareForCore(
            profile(
                cfg.replace("proto udp", "proto tcp-client"),
            ),
            null,
        )
        assertFalse(
            tcpPrepared.contains("explicit-exit-notify"),
        )
    }

    @Test
    fun prepareThrowsClearErrorBypassingUi() {
        try {
            OpenVpnConfig.prepareForCore(
                profile(config("ca ca.crt")), null,
            )
            fail("external ca must be refused in prepare")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("ca ca.crt"))
        }
        try {
            OpenVpnConfig.prepareForCore(
                profile(config("cipher BF-CBC", caBlock)),
                null,
            )
            fail("BF-CBC must be refused in prepare")
        } catch (e: OpenVpnConfig.ConfigException) {
            assertTrue(e.message!!.contains("BF-CBC"))
        }
    }

    @Test
    fun duplicateCipherLastWins() {
        val prepared = OpenVpnConfig.prepareForCore(
            profile(
                config(
                    "cipher AES-128-CBC",
                    "cipher AES-256-CBC",
                    caBlock,
                ),
            ),
            null,
        )
        assertTrue(
            prepared.contains(
                "data-ciphers-fallback AES-256-CBC",
            ),
        )
    }

    @Test
    fun unsupportedMaterialHonestErrors() {
        expectError(
            config("capath /etc/ssl/certs", caBlock), "capath",
        )
        expectError(
            config("cryptoapicert \"THUMB:abc\"", caBlock),
            "cryptoapicert",
        )
        expectError(
            config("pkcs11-id 'slot'", caBlock), "pkcs11-id",
        )
        expectError(
            config(
                caBlock,
                "<secret>\n-----BEGIN OpenVPN Static " +
                    "key V1-----\nabcd\n" +
                    "-----END OpenVPN Static key V1-----\n" +
                    "</secret>",
            ),
            "secret",
        )
        expectError(
            config("<banana>\nx\n</banana>", caBlock),
            "banana",
        )
        expectError(
            config("<ca>\n-----BEGIN CERTIFICATE-----"),
            "unclosed", "<ca>",
        )
    }

    @Test
    fun missingCaIsWarningNotError() {
        val parsed = OpenVpnConfig.parse(
            config("auth-user-pass"),
        )
        assertFalse(parsed.hasInlineCa)
        assertTrue(
            parsed.warnings.any { it.contains("No CA") },
        )
    }

    @Test
    fun resolveCaseInsensitiveBasename() {
        val resolved = OpenVpnConfig.resolveExternalFiles(
            config("ca ca.crt", "auth-user-pass"),
            mapOf(
                "CA.CRT" to (
                    "-----BEGIN CERTIFICATE-----\nQQ==\n" +
                        "-----END CERTIFICATE-----"
                    ).toByteArray(),
            ),
        )
        assertTrue(resolved.config.contains("<ca>"))
    }

    @Test
    fun keyPasswordNitRoundTripAndLockedHides() {
        val original = profile(
            config("auth-user-pass", caBlock),
        ).copy(
            name = "Keyed",
            profileSet = true,
            profileCustomized = true,
            ovpnKeyPassword = "keysecret",
        )
        val decoded = ProfileNit.decode(
            ProfileNit.encode(original, locked = false),
        )
        assertEquals("keysecret", decoded.ovpnKeyPassword)
        val lockedText = ProfileNit.encode(
            original, locked = true,
        ).toString(Charsets.UTF_8)
        assertFalse(lockedText.contains("keysecret"))
        assertEquals(
            "keysecret",
            ProfileNit.decode(
                ProfileNit.encode(original, locked = true),
            ).ovpnKeyPassword,
        )
    }

    @Test
    fun formInlineFallbackAndKeyPasswordGate() {
        val inlineCfg = config(
            caBlock,
            "<auth-user-pass>\nalice\ninlinepass\n" +
                "</auth-user-pass>",
        )
        val form = OvpnForm(
            name = "Inline", config = inlineCfg,
            username = "alice",
        )
        form.savePassword = true
        val built = form.build("Inline")
        assertTrue(built != null)
        assertEquals("alice", built!!.ovpnUsername)
        assertEquals("inlinepass", built.ovpnPassword)

        val encryptedCfg = config(
            caBlock, certBlock,
            "<key>\n-----BEGIN ENCRYPTED PRIVATE KEY-----\n" +
                "S0VZ\n-----END ENCRYPTED PRIVATE KEY-----\n</key>",
        )
        val keyForm = OvpnForm(
            name = "Keyed", config = encryptedCfg,
        )
        assertTrue(keyForm.needsKeyPasswordField())
        assertTrue(keyForm.build("Keyed") == null)
        assertTrue(
            keyForm.error!!.contains("key password"),
        )
        keyForm.keyPassword = "keysecret"
        val keyBuilt = keyForm.build("Keyed")
        assertTrue(keyBuilt != null)
        assertEquals("keysecret", keyBuilt!!.ovpnKeyPassword)
    }
}
