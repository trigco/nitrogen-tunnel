package com.trigco.nitrogen

import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile

/**
 * Synthetic real-world .ovpn corpus (slice G): provider-shaped
 * configs (Nord/Proton/Surfshark/PIA/Mullvad/AirVPN/Access
 * Server/pfSense/generic) with invented hosts and fake key
 * material — no real credentials, certs or keys. Each case pins
 * the parse result a user importing that shape should get, or
 * the plain-language error they should see instead.
 */
object OpenVpnCorpus {

    data class Case(
        val name: String,
        val config: String,
        val mode: OvpnMode = OvpnMode.DIRECT,
        val proto: String? = null,
        val host: String? = null,
        val port: Int? = null,
        val needsAuth: Boolean? = null,
        val remotes: Int? = null,
        val errorContains: String? = null,
        val looksLike: Boolean? = null,
    )

    data class PrepareCase(
        val name: String,
        val config: String,
        val relayPort: Int? = null,
        val username: String = "",
        val password: String = "",
        val mtu: Int = 0,
        val contains: List<String> = emptyList(),
        val notContains: List<String> = emptyList(),
        /** Exact count of prepared lines starting with the key. */
        val lineCounts: Map<String, Int> = emptyMap(),
    )

    private const val CA = "<ca>\n-----BEGIN CERTIFICATE-----\n" +
        "MIIBsynthetic\n-----END CERTIFICATE-----\n</ca>"
    private const val CERT = "<cert>\n-----BEGIN CERTIFICATE-----\n" +
        "MIIBsynthetic\n-----END CERTIFICATE-----\n</cert>"
    private const val KEY = "<key>\n-----BEGIN PRIVATE KEY-----\n" +
        "MIIBsynthetic\n-----END PRIVATE KEY-----\n</key>"
    private const val TLS_AUTH = "<tls-auth>\n#\n" +
        "# 2048 bit OpenVPN static key\n#\n" +
        "-----BEGIN OpenVPN Static key V1-----\n" +
        "0123456789abcdef0123456789abcdef\n" +
        "-----END OpenVPN Static key V1-----\n</tls-auth>"
    private const val TLS_CRYPT = "<tls-crypt>\n" +
        "-----BEGIN OpenVPN Static key V1-----\n" +
        "0123456789abcdef0123456789abcdef\n" +
        "-----END OpenVPN Static key V1-----\n</tls-crypt>"

    private fun cfg(vararg lines: String): String =
        lines.joinToString("\n")

    private val nordUdp = cfg(
        "client", "dev tun", "proto udp",
        "remote de1234.example-nord.test 1194",
        "resolv-retry infinite", "remote-random", "nobind",
        "tun-mtu 1500", "tun-mtu-extra 32", "mssfix 1450",
        "persist-key", "persist-tun", "ping 15", "ping-restart 0",
        "ping-timer-rem", "reneg-sec 0", "comp-lzo no",
        "verify-x509-name CN=de1234.example-nord.test",
        "remote-cert-tls server", "auth-user-pass", "verb 3",
        "pull", "fast-io", "cipher AES-256-CBC", "auth SHA512",
        CA, "key-direction 1", TLS_AUTH,
    )

    private val protonUdp = cfg(
        "client", "dev tun", "proto udp",
        "remote nl-free-01.example-proton.test 1194",
        "remote-random", "resolv-retry infinite", "nobind",
        "cipher AES-256-CBC", "auth SHA512", "comp-lzo no",
        "verb 3", "ping 10", "ping-restart 60", "ping-timer-rem",
        "reneg-sec 0", "remote-cert-tls server", "auth-user-pass",
        "pull", "fast-io", CA, "key-direction 1", TLS_AUTH,
    )

    private val surfsharkUdp = cfg(
        "client", "dev tun", "proto udp",
        "remote de-fra.prod.example-surf.test 1194",
        "resolv-retry infinite", "nobind", "persist-key",
        "persist-tun", "auth-user-pass", "cipher AES-256-GCM",
        "auth SHA512", "remote-cert-tls server", "verb 3",
        CA, "key-direction 1", TLS_AUTH,
    )

    val cases: List<Case> = listOf(
        // ---- provider shapes ------------------------------------
        Case(
            "nord-udp", nordUdp, proto = "udp",
            host = "de1234.example-nord.test", port = 1194,
            needsAuth = true, remotes = 1, looksLike = true,
        ),
        Case(
            "nord-tcp443",
            nordUdp.replace("proto udp", "proto tcp")
                .replace(" 1194", " 443"),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp", port = 443,
            needsAuth = true,
        ),
        Case(
            "nord-router-auth-file",
            nordUdp.replace(
                "auth-user-pass",
                "auth-user-pass /config/openvpn-credentials.txt",
            ),
            errorContains = "auth-user-pass",
        ),
        Case(
            "proton-udp", protonUdp, proto = "udp",
            host = "nl-free-01.example-proton.test", port = 1194,
            needsAuth = true, looksLike = true,
        ),
        Case(
            "proton-tcp443",
            protonUdp.replace("proto udp", "proto tcp")
                .replace(" 1194", " 443"),
            mode = OvpnMode.SSL_SNI, proto = "tcp", port = 443,
        ),
        Case(
            "proton-setenv-client-cert-0",
            protonUdp + "\nsetenv CLIENT_CERT 0",
            proto = "udp", needsAuth = true,
        ),
        Case(
            "surfshark-udp", surfsharkUdp, proto = "udp",
            host = "de-fra.prod.example-surf.test", port = 1194,
            needsAuth = true, looksLike = true,
        ),
        Case(
            "surfshark-tcp443",
            surfsharkUdp.replace("proto udp", "proto tcp")
                .replace(" 1194", " 443"),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp", port = 443,
        ),
        Case(
            "mullvad-cert-auth",
            cfg(
                "client", "dev tun", "proto udp",
                "remote 192.0.2.10 1194", "resolv-retry infinite",
                "nobind", "persist-key", "persist-tun",
                "remote-cert-tls server", "cipher AES-256-GCM",
                "auth SHA512", "tls-client",
                "verify-x509-name server.example-mullvad.test name",
                CA, CERT, KEY,
            ),
            proto = "udp", host = "192.0.2.10", needsAuth = false,
        ),
        Case(
            "pia-lowercase-cipher-crl",
            cfg(
                "client", "dev tun", "proto udp",
                "remote us-east.example-pia.test 1198",
                "resolv-retry infinite", "nobind", "persist-key",
                "persist-tun", "cipher aes-256-cbc", "auth sha256",
                "tls-client", "remote-cert-tls server",
                "auth-user-pass", "comp-lzo", "verb 1",
                "reneg-sec 0", "disable-occ", "auth-nocache",
                "<crl-verify>\n-----BEGIN X509 CRL-----\n" +
                    "MIIBsynthetic\n-----END X509 CRL-----\n" +
                    "</crl-verify>",
                CA,
            ),
            proto = "udp", port = 1198, needsAuth = true,
        ),
        Case(
            "airvpn-tls-crypt-data-ciphers",
            cfg(
                "client", "dev tun", "proto udp",
                "remote 198.51.100.20 443", "resolv-retry infinite",
                "nobind", "persist-key", "persist-tun",
                "auth-user-pass", "auth-nocache",
                "data-ciphers AES-256-GCM:AES-128-GCM:" +
                    "CHACHA20-POLY1305",
                "auth SHA512", "remote-cert-tls server",
                "explicit-exit-notify", "connect-retry 5 300",
                "mute-replay-warnings", CA, CERT, KEY, TLS_CRYPT,
            ),
            proto = "udp", port = 443, needsAuth = true,
        ),
        Case(
            "access-server-uv-static-challenge",
            cfg(
                "setenv FORWARD_COMPATIBLE 1",
                "setenv UV_ID synthetic0001",
                "setenv UV_NAME \"Synthetic User\"",
                "setenv UV_ASCLI_VER 1.0",
                "client", "dev tun", "proto udp",
                "remote as.example-access.test 1194",
                "resolv-retry infinite", "nobind", "persist-key",
                "persist-tun", "remote-cert-tls server",
                "auth-user-pass", "auth-retry interact",
                "static-challenge \"Enter Authenticator Code\" 1",
                "socket-flags TCP_NODELAY", "compress",
                "cipher AES-256-GCM", "auth SHA256",
                "key-direction 1", CA, TLS_AUTH,
            ),
            proto = "udp", needsAuth = true, looksLike = true,
        ),
        Case(
            "pfsense-udp4-cert-tls-cipher",
            cfg(
                "dev tun", "persist-tun", "persist-key",
                "data-ciphers AES-256-GCM:AES-128-GCM",
                "data-ciphers-fallback AES-256-CBC",
                "auth SHA256", "tls-client", "client",
                "resolv-retry infinite", "remote pf.example.test 1194",
                "nobind", "proto udp4", "auth-user-pass",
                "remote-cert-tls server", "tls-version-min 1.2",
                "tls-cipher TLS-ECDHE-RSA-WITH-AES-256-GCM-SHA384",
                "explicit-exit-notify 1", "verb 3",
                CA, CERT, KEY, "key-direction 1", TLS_AUTH,
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "generic-windows-block-outside-dns",
            cfg(
                "client", "dev tun", "proto udp",
                "remote win.example.test 1194",
                "resolv-retry infinite", "nobind", "persist-key",
                "persist-tun", "remote-cert-tls server",
                "auth-user-pass", "cipher AES-256-GCM",
                "auth SHA256", "redirect-gateway def1 ipv6",
                "dhcp-option DNS 10.8.0.1", "block-outside-dns",
                "register-dns", "verb 3", CA,
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "vpngate-tcp-http-proxy-inline",
            cfg(
                "client", "dev tun", "proto tcp",
                "remote 203.0.113.30 443", "resolv-retry infinite",
                "nobind", "persist-key", "persist-tun",
                "http-proxy 198.51.100.99 8080",
                "http-proxy-option VERSION 1.1",
                "remote-cert-tls server", "auth-user-pass",
                "cipher AES-128-CBC", "auth SHA1", "comp-lzo yes",
                "verb 3", "mute 20", CA, CERT, KEY,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp",
            host = "203.0.113.30", port = 443,
        ),
        Case(
            "old-provider-deprecated-directives",
            cfg(
                "client", "dev tun", "proto udp",
                "remote old.example.test 1194", "nobind",
                "ns-cert-type server", "tls-remote old.example.test",
                "key-method 2", "cipher BF-CBC", "auth SHA1",
                "auth-user-pass", CA,
            ),
            proto = "udp", needsAuth = true,
        ),
        // ---- remotes / proto shapes -----------------------------
        Case(
            "connection-blocks-multi",
            cfg(
                "client", "dev tun", "resolv-retry infinite",
                "nobind", "auth-user-pass",
                "<connection>", "remote a.example.test 1194",
                "proto udp", "</connection>",
                "<connection>", "remote b.example.test 443",
                "proto tcp-client", "</connection>",
                "remote-cert-tls server", CA,
            ),
            proto = "udp", host = "a.example.test", remotes = 2,
            looksLike = true,
        ),
        Case(
            "connection-block-tcp-only",
            cfg(
                "client", "dev tun", "nobind", "auth-user-pass",
                "<connection>", "remote b.example.test 443",
                "proto tcp-client", "</connection>",
                "remote-cert-tls server", CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp",
            host = "b.example.test", port = 443,
        ),
        Case(
            "connection-block-proxy-inside",
            cfg(
                "client", "dev tun", "nobind", "auth-user-pass",
                "<connection>", "remote b.example.test 443",
                "proto tcp-client",
                "http-proxy 198.51.100.99 8080", "</connection>",
                CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp", port = 443,
        ),
        Case(
            "connection-block-blocked-inside",
            cfg(
                "client", "dev tun",
                "<connection>", "remote b.example.test 443",
                "up /tmp/evil.sh", "</connection>", CA,
            ),
            errorContains = "up",
        ),
        Case(
            "ipv6-remote-bracket-udp6",
            cfg(
                "client", "dev tun", "proto udp6",
                "remote [2001:db8::1] 1194", "nobind",
                "auth-user-pass", CA,
            ),
            proto = "udp", host = "[2001:db8::1]", port = 1194,
        ),
        Case(
            "ipv6-remote-bare",
            cfg(
                "client", "dev tun",
                "remote 2001:db8::2 1194 udp6", "nobind",
                "auth-user-pass", CA,
            ),
            proto = "udp", host = "2001:db8::2", port = 1194,
        ),
        Case(
            "proto-udp4",
            cfg(
                "client", "dev tun", "proto udp4",
                "remote a.example.test 1194", "auth-user-pass", CA,
            ),
            proto = "udp",
        ),
        Case(
            "proto-tcp4-client",
            cfg(
                "client", "dev tun", "proto tcp4-client",
                "remote a.example.test 443", "auth-user-pass", CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp",
        ),
        Case(
            "proto-tcp6-client",
            cfg(
                "client", "dev tun", "proto tcp6-client",
                "remote [2001:db8::3] 443", "auth-user-pass", CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp",
        ),
        Case(
            "remote-no-port",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test", "auth-user-pass", CA,
            ),
            proto = "udp", port = 1194,
        ),
        Case(
            "remote-proto-suffix-only",
            cfg(
                "client", "dev tun",
                "remote a.example.test 443 tcp", "auth-user-pass", CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp", port = 443,
        ),
        Case(
            "remote-proto-in-port-slot",
            cfg(
                "client", "dev tun",
                "remote a.example.test tcp", "auth-user-pass", CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp", port = 1194,
        ),
        Case(
            "remote-multiple-mixed-proto",
            cfg(
                "client", "dev tun", "remote-random",
                "remote a.example.test 1194 udp",
                "remote b.example.test 443 tcp",
                "auth-user-pass", CA,
            ),
            proto = "udp", remotes = 2,
        ),
        Case(
            "remote-suffix-beats-proto-line",
            cfg(
                "client", "dev tun", "proto tcp-client",
                "remote a.example.test 1194 udp",
                "auth-user-pass", CA,
            ),
            proto = "udp",
        ),
        Case(
            "remote-trailing-comment-tcp",
            cfg(
                "client", "dev tun", "proto tcp-client",
                "remote a.example.test 443 # primary server",
                "auth-user-pass", CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp", port = 443,
        ),
        Case(
            "remote-random-hostname",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "remote-random-hostname",
                "auth-user-pass", CA,
            ),
            proto = "udp",
        ),
        Case(
            "remote-quoted-host",
            cfg(
                "client", "dev tun", "proto udp",
                "remote \"a.example.test\" 1194",
                "auth-user-pass", CA,
            ),
            proto = "udp", host = "a.example.test",
        ),
        Case(
            "remote-hostname-trailing-dot",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test. 1194", "auth-user-pass", CA,
            ),
            proto = "udp", host = "a.example.test.",
        ),
        Case(
            "remote-underscore-hostname",
            cfg(
                "client", "dev tun", "proto udp",
                "remote _vpn.example.test 1194", "auth-user-pass", CA,
            ),
            proto = "udp", host = "_vpn.example.test",
        ),
        Case(
            "remote-port-zero",
            cfg(
                "client", "dev tun", "remote a.example.test 0", CA,
            ),
            errorContains = "remote",
        ),
        Case(
            "remote-port-too-large",
            cfg(
                "client", "dev tun", "remote a.example.test 99999", CA,
            ),
            errorContains = "remote",
        ),
        Case(
            "remote-port-not-numeric",
            cfg(
                "client", "dev tun", "remote a.example.test abc", CA,
            ),
            errorContains = "remote",
        ),
        // ---- file-encoding / formatting shapes ------------------
        Case(
            "bom-before-remote",
            "\uFEFFremote a.example.test 1194\nclient\ndev tun\n" +
                "proto udp\nauth-user-pass\n" + CA,
            proto = "udp", host = "a.example.test",
            looksLike = true,
        ),
        Case(
            "bom-crlf-nord",
            "\uFEFF" + nordUdp.replace("\n", "\r\n"),
            proto = "udp", needsAuth = true, looksLike = true,
        ),
        Case(
            "crlf-all",
            protonUdp.replace("\n", "\r\n"),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "cr-only",
            surfsharkUdp.replace("\n", "\r"),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "tabs-and-indent",
            "\tclient\n  dev\ttun\n\tproto\tudp\n" +
                "  remote\ta.example.test\t1194\n" +
                "\tauth-user-pass\n" + CA,
            proto = "udp", host = "a.example.test",
        ),
        Case(
            "uppercase-directives",
            cfg(
                "CLIENT", "DEV TUN", "PROTO UDP",
                "REMOTE a.example.test 1194", "AUTH-USER-PASS",
                CA.replace("<ca>", "<CA>").replace("</ca>", "</CA>"),
            ),
            proto = "udp", needsAuth = true, looksLike = true,
        ),
        Case(
            "double-dash-directives",
            cfg(
                "--client", "--dev tun", "--proto tcp-client",
                "--remote a.example.test 443", "--nobind",
                "--auth-user-pass", "--remote-cert-tls server", CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp",
            host = "a.example.test", port = 443,
            needsAuth = true, looksLike = true,
        ),
        Case(
            "comments-semicolon-and-hash",
            cfg(
                "# provider config", "; generated 2026-01-01",
                "client", "dev tun", "proto udp",
                "# primary", "remote a.example.test 1194",
                "; auth below", "auth-user-pass", CA,
            ),
            proto = "udp", looksLike = true,
        ),
        Case(
            "inline-block-spaced-tags",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "<ca >", "-----BEGIN CERTIFICATE-----",
                "MIIBsynthetic", "-----END CERTIFICATE-----",
                "</ca >",
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "long-ca-chain-before-remote",
            "<ca>\n" + "MIIBsynthetic\n".repeat(600) + "</ca>\n" +
                cfg(
                    "client", "dev tun", "proto udp",
                    "remote a.example.test 1194", "auth-user-pass",
                ),
            proto = "udp", looksLike = true,
        ),
        Case(
            "no-final-newline",
            surfsharkUdp.trimEnd(),
            proto = "udp",
        ),
        // ---- auth / cert shapes ---------------------------------
        Case(
            "inline-auth-block",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194",
                "<auth-user-pass>", "synthetic-user",
                "synthetic-pass", "</auth-user-pass>", CA,
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "pkcs12-inline",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "nobind",
                "<pkcs12>", "MIIBsyntheticbase64", "</pkcs12>", CA,
            ),
            proto = "udp", needsAuth = false,
        ),
        Case(
            "extra-certs-inline",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                CA,
                "<extra-certs>", "-----BEGIN CERTIFICATE-----",
                "MIIBsynthetic", "-----END CERTIFICATE-----",
                "</extra-certs>",
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "tls-auth-inline-directive",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "tls-auth [inline] 1", CA, TLS_AUTH,
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "tls-crypt-inline-directive",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "tls-crypt [inline]", CA, TLS_CRYPT,
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "tls-crypt-v2-inline",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                CA,
                "<tls-crypt-v2>", "-----BEGIN OpenVPN tls-crypt-v2",
                "MIIBsynthetic", "</tls-crypt-v2>",
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "http-proxy-user-pass-block",
            cfg(
                "client", "dev tun", "proto tcp",
                "remote a.example.test 443", "auth-user-pass",
                "http-proxy 198.51.100.99 8080",
                "<http-proxy-user-pass>", "proxy-user",
                "up down plugin", "</http-proxy-user-pass>", CA,
            ),
            mode = OvpnMode.HTTP_PROXY, proto = "tcp",
            needsAuth = true,
        ),
        Case(
            "secret-inline-block",
            cfg(
                "dev tun", "proto udp",
                "remote a.example.test 1194",
                "ifconfig 10.8.0.2 10.8.0.1",
                "<secret>", "-----BEGIN OpenVPN Static key V1-----",
                "0123456789abcdef", "</secret>",
            ),
            errorContains = "static-key",
        ),
        Case(
            "external-ca-file",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "ca ca.crt",
            ),
            errorContains = "ca.crt",
        ),
        Case(
            "external-ca-windows-path",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "ca \"C:\\\\OpenVPN\\\\config\\\\ca.crt\"",
            ),
            errorContains = "ca.crt",
        ),
        Case(
            "script-up-blocked",
            nordUdp + "\nscript-security 2\nup /tmp/evil.sh",
            errorContains = "script-security",
        ),
        Case(
            "management-blocked",
            protonUdp + "\nmanagement 127.0.0.1 7505",
            errorContains = "management",
        ),
        // ---- dev / minimal / odd shapes -------------------------
        Case(
            "dev-tun0",
            cfg(
                "client", "dev tun0", "proto udp",
                "remote a.example.test 1194", "auth-user-pass", CA,
            ),
            proto = "udp",
        ),
        Case(
            "dev-type-only",
            cfg(
                "client", "dev-type tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass", CA,
            ),
            proto = "udp",
        ),
        Case(
            "tap-rejected",
            cfg(
                "client", "dev tap", "proto udp",
                "remote a.example.test 1194", "auth-user-pass", CA,
            ),
            errorContains = "TAP",
        ),
        Case(
            "no-client-tls-client-pull",
            cfg(
                "tls-client", "pull", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass", CA,
            ),
            proto = "udp", looksLike = true,
        ),
        Case(
            "minimal-remote-ca",
            cfg("remote a.example.test 1194", CA),
            proto = "udp", needsAuth = false, looksLike = true,
        ),
        Case(
            "remote-only-not-detected",
            "remote a.example.test 1194",
            proto = "udp", looksLike = false,
        ),
        Case(
            "server-config-no-remote",
            cfg(
                "port 1194", "proto udp", "dev tun",
                "server 10.8.0.0 255.255.255.0",
                "ifconfig-pool-persist ipp.txt", CA,
                "<dh>", "-----BEGIN DH PARAMETERS-----",
                "MIIBsynthetic", "-----END DH PARAMETERS-----", "</dh>",
            ),
            errorContains = "remote",
        ),
        Case(
            "empty-config", "  \n\n",
            errorContains = "empty",
        ),
        Case(
            "unclosed-ca-block",
            cfg(
                "client", "dev tun", "remote a.example.test 1194",
                "<ca>", "MIIBsynthetic",
            ),
            errorContains = "Unclosed",
        ),
        Case(
            "pull-filter-quoted",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "pull-filter ignore \"route \"",
                "pull-filter accept \"dhcp-option DNS\"",
                "route-nopull", CA,
            ),
            proto = "udp",
        ),
        Case(
            "openvpn3-directives",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "server-poll-timeout 10", "connect-timeout 30",
                "tls-timeout 30", "hand-window 60",
                "allow-pull-fqdn", "inactive 3600", CA,
            ),
            proto = "udp",
        ),
        Case(
            "single-quoted-verify-name",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "verify-x509-name 'a.example.test' name", CA,
            ),
            proto = "udp",
        ),
        Case(
            "escaped-quote-static-challenge",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "static-challenge \"Enter \\\"code\\\" now\" 1",
                CA,
            ),
            proto = "udp",
        ),
        Case(
            "cipher-none-auth-none",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "cipher none", "auth none", CA,
            ),
            proto = "udp", needsAuth = true,
        ),
        Case(
            "double-dash-up-blocked",
            nordUdp + "\n--up /tmp/evil.sh",
            errorContains = "up",
        ),
        Case(
            "double-dash-external-ca",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "--ca ca.crt",
            ),
            errorContains = "ca.crt",
        ),
        Case(
            "proto-invalid",
            cfg(
                "client", "dev tun", "proto banana",
                "remote a.example.test 1194", "auth-user-pass", CA,
            ),
            errorContains = "proto",
        ),
        Case(
            "data-ciphers-fallback-only",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "data-ciphers-fallback AES-128-CBC", CA,
            ),
            proto = "udp",
        ),
    )

    val prepareCases: List<PrepareCase> = listOf(
        PrepareCase(
            "nord-direct-keeps-shape", nordUdp,
            username = "synthetic-user", password = "synthetic-pass",
            contains = listOf(
                "remote de1234.example-nord.test 1194",
                "verify-x509-name CN=de1234.example-nord.test",
                "comp-lzo no", "key-direction 1", "<tls-auth>",
                "auth-user-pass",
                "data-ciphers AES-256-CBC:AES-256-GCM",
                "data-ciphers-fallback AES-256-CBC",
            ),
            notContains = listOf("fast-io", "persist-key"),
        ),
        PrepareCase(
            "pkcs12-no-client-cert-0",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "nobind",
                "<pkcs12>", "MIIBsyntheticbase64", "</pkcs12>", CA,
            ),
            contains = listOf("<pkcs12>"),
            notContains = listOf("CLIENT_CERT 0"),
        ),
        PrepareCase(
            "auth-only-gets-client-cert-0", protonUdp,
            username = "synthetic-user", password = "synthetic-pass",
            contains = listOf("setenv CLIENT_CERT 0"),
        ),
        PrepareCase(
            "cipher-none-not-overridden",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "cipher none", "auth none", CA,
            ),
            username = "u", password = "p",
            contains = listOf("cipher none"),
            notContains = listOf("data-ciphers"),
        ),
        PrepareCase(
            "data-ciphers-fallback-only-completed",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "data-ciphers-fallback AES-128-CBC", CA,
            ),
            username = "u", password = "p",
            contains = listOf("data-ciphers AES-256-GCM"),
            lineCounts = mapOf("data-ciphers-fallback" to 1),
        ),
        PrepareCase(
            "double-dash-canonicalised",
            cfg(
                "--client", "--dev tun", "--proto tcp-client",
                "--remote a.example.test 443", "--auth-user-pass",
                "--http-proxy 198.51.100.99 8080", CA,
            ),
            relayPort = 54321, username = "u", password = "p",
            contains = listOf(
                "remote 127.0.0.1 54321", "proto tcp-client",
                "auth-user-pass",
            ),
            notContains = listOf(
                "--remote", "--http-proxy", "a.example.test 443",
            ),
        ),
        PrepareCase(
            "bom-stripped",
            "\uFEFFclient\ndev tun\nproto udp\n" +
                "remote a.example.test 1194\nauth-user-pass\n" + CA,
            username = "u", password = "p",
            contains = listOf("client", "remote a.example.test 1194"),
            notContains = listOf("\uFEFF"),
        ),
        PrepareCase(
            "spaced-uppercase-tags-canonicalised",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "<CA >", "-----BEGIN CERTIFICATE-----",
                "MIIBsynthetic", "-----END CERTIFICATE-----",
                "</CA >",
            ),
            username = "u", password = "p",
            contains = listOf("<ca>", "</ca>"),
            notContains = listOf("<CA", "</CA"),
        ),
        PrepareCase(
            "dev-tab-no-duplicate",
            "client\ndev\ttun\nproto udp\n" +
                "remote a.example.test 1194\nauth-user-pass\n" + CA,
            username = "u", password = "p",
            lineCounts = mapOf("dev" to 1),
        ),
        PrepareCase(
            "connection-tcp-relay-strips-block",
            cfg(
                "client", "dev tun", "nobind", "auth-user-pass",
                "<connection>", "remote b.example.test 443",
                "proto tcp-client", "</connection>", CA,
            ),
            relayPort = 54321, username = "u", password = "p",
            contains = listOf("remote 127.0.0.1 54321"),
            notContains = listOf("b.example.test", "<connection>"),
        ),
        PrepareCase(
            "inline-auth-block-becomes-directive",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194",
                "<auth-user-pass>", "synthetic-user",
                "synthetic-pass", "</auth-user-pass>", CA,
            ),
            contains = listOf("auth-user-pass"),
            notContains = listOf("synthetic-pass"),
        ),
        PrepareCase(
            "socks-and-http-proxy-stripped",
            cfg(
                "client", "dev tun", "proto tcp",
                "remote a.example.test 443", "auth-user-pass",
                "socks-proxy 198.51.100.98 1080",
                "http-proxy 198.51.100.99 8080",
                "http-proxy-option AGENT Synthetic", CA,
            ),
            relayPort = 54321, username = "u", password = "p",
            notContains = listOf(
                "socks-proxy", "http-proxy",
            ),
        ),
        PrepareCase(
            "explicit-exit-notify-relay-stripped",
            cfg(
                "client", "dev tun", "proto tcp",
                "remote a.example.test 443", "auth-user-pass",
                "explicit-exit-notify 1", CA,
            ),
            relayPort = 54321, username = "u", password = "p",
            notContains = listOf("explicit-exit-notify"),
        ),
        PrepareCase(
            "profile-mtu-appended-last",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1194", "auth-user-pass",
                "tun-mtu 1500", CA,
            ),
            username = "u", password = "p", mtu = 1400,
            contains = listOf("tun-mtu 1400"),
        ),
        PrepareCase(
            "lowercase-legacy-cipher-leads",
            cfg(
                "client", "dev tun", "proto udp",
                "remote a.example.test 1198", "auth-user-pass",
                "cipher aes-256-cbc", "auth sha256", CA,
            ),
            username = "u", password = "p",
            contains = listOf(
                "data-ciphers AES-256-CBC:AES-256-GCM",
                "data-ciphers-fallback AES-256-CBC",
            ),
        ),
    )

    /** Failure descriptions; empty means the whole matrix passes. */
    fun runAll(): List<String> {
        val failures = mutableListOf<String>()
        for (case in cases) {
            try {
                val parsed = OpenVpnConfig.parse(case.config, case.mode)
                if (case.errorContains != null) {
                    failures += "${case.name}: expected error " +
                        "containing '${case.errorContains}', " +
                        "parsed ok (proto=${parsed.proto})"
                    continue
                }
                if (case.proto != null && parsed.proto != case.proto) {
                    failures += "${case.name}: proto " +
                        "${parsed.proto} != ${case.proto}"
                }
                if (case.host != null &&
                    parsed.primary?.host != case.host
                ) {
                    failures += "${case.name}: host " +
                        "${parsed.primary?.host} != ${case.host}"
                }
                if (case.port != null &&
                    parsed.primary?.port != case.port
                ) {
                    failures += "${case.name}: port " +
                        "${parsed.primary?.port} != ${case.port}"
                }
                if (case.needsAuth != null &&
                    parsed.needsAuthUserPass != case.needsAuth
                ) {
                    failures += "${case.name}: needsAuth " +
                        "${parsed.needsAuthUserPass} != " +
                        "${case.needsAuth}"
                }
                if (case.remotes != null &&
                    parsed.remotes.size != case.remotes
                ) {
                    failures += "${case.name}: remotes " +
                        "${parsed.remotes.size} != ${case.remotes}"
                }
            } catch (e: OpenVpnConfig.ConfigException) {
                if (case.errorContains == null) {
                    failures += "${case.name}: unexpected error: " +
                        e.message
                } else if (!e.message.orEmpty().contains(
                        case.errorContains, ignoreCase = true,
                    )
                ) {
                    failures += "${case.name}: error '${e.message}' " +
                        "does not contain '${case.errorContains}'"
                }
            }
            if (case.looksLike != null &&
                OpenVpnConfig.looksLikeOvpn(case.config) !=
                case.looksLike
            ) {
                failures += "${case.name}: looksLikeOvpn=" +
                    "${OpenVpnConfig.looksLikeOvpn(case.config)} " +
                    "!= ${case.looksLike}"
            }
        }
        for (case in prepareCases) {
            val profile = TunnelProfile(
                profileType = ProfileType.OPENVPN,
                ovpnConfig = case.config,
                ovpnUsername = case.username,
                ovpnPassword = case.password,
                ovpnMtu = case.mtu,
            )
            val prepared = OpenVpnConfig.prepareForCore(
                profile, case.relayPort,
            )
            for (want in case.contains) {
                if (!prepared.contains(want)) {
                    failures += "prepare/${case.name}: missing " +
                        "'$want'"
                }
            }
            for (unwanted in case.notContains) {
                if (prepared.contains(unwanted)) {
                    failures += "prepare/${case.name}: must not " +
                        "contain '$unwanted'"
                }
            }
            for ((prefix, count) in case.lineCounts) {
                val actual = prepared.lines().count {
                    it.trim().lowercase()
                        .let { line ->
                            line == prefix ||
                                line.startsWith("$prefix ") ||
                                line.startsWith("$prefix\t")
                        }
                }
                if (actual != count) {
                    failures += "prepare/${case.name}: lines " +
                        "starting '$prefix' = $actual != $count"
                }
            }
        }
        return failures
    }
}
