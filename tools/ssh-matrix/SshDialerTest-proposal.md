# SshDialerTest fake-server suite — proposal

The matrix in this folder already runs these scenarios
end-to-end (production `SshEngine` → SOCKS5 → SSH channel →
echo). To make them a permanent regression gate, port the
dialer-level subset into `app/src/test/.../SshDialerTest.kt`
as JUnit tests with in-process fake servers (`ServerSocket`
on 127.0.0.1, scripted byte replies, no Go, no JSch server
needed — assert on the `Dialed` stream's first bytes and on
the exact request bytes the fake server received).

Why dialer-level: `SshDialer`/`SshConfig` are pure JVM
except `android.os.Build.VERSION.SDK_INT` reads in
`wrapTls`. Unit tests run against the stubbed android.jar
where `SDK_INT` is 0, which exercises the pre-29 ALPN
reflection path (reflection fails harmlessly, `alpnSet`
false) — acceptable for splice tests, but TLS cases should
assert SNI/ALPN only via the fake server's handshake
observation, not client internals.

## Fake-server cases (each: scripted reply → expected splice)

| # | Mode | Fake server script | Assert |
|---|------|--------------------|--------|
| 1 | DIRECT_PAYLOAD | read headers, reply `101 …\r\n\r\n` + `SSH-2.0-x\r\n` glued | stream starts `SSH-` |
| 2 | DIRECT_PAYLOAD | reply `100 Continue\r\n\r\n` then `200 …\r\n\r\nSSH-…` | interim 1xx skipped |
| 3 | DIRECT_PAYLOAD | reply `101 …\r\nUpgrade: websocket\r\n` (no blank) + banner | banner salvaged, no hang |
| 4 | DIRECT_PAYLOAD | LF-only headers + banner | splice after `\n\n` |
| 5 | DIRECT_PAYLOAD | `101` + `Welcome\r\nSSH-…` pre-banner | stream reaches JSch intact |
| 6 | HTTP_PROXY_PAYLOAD + auth | strict header parse | `Proxy-Authorization` is its own exact line (CRLF-glue regression) |
| 7 | HTTP_PROXY_PAYLOAD | lowercase `get …` payload, reply 101 | response read (payloadLooksHttp gate) |
| 8 | HTTP_PROXY | target `::1` | request line `CONNECT [::1]:port` |
| 9 | SOCKS5 | target `::1` | ATYP=4, 16-byte address |
| 10 | SOCKS4 | domain target | 4a form `0.0.0.1` + domain after userid |
| 11 | WS | `200` + valid `Sec-WebSocket-Accept` + framed banner | framed stream |
| 12 | WS | `101` + valid Accept + raw banner | raw splice |
| 13 | WS | `101` + wrong Accept + framed banner | dial fails |
| 14 | WS | `101` no Accept + pre-banner + raw banner | raw splice past pre-banner |
| 15 | PROXY_SNI | proxy `101` over-read bytes then TLS | PendingSocket feeds pending before socket |
| 16 | SSL_SNI | SNI `127.0.0.1` / `bad_host.example.com` | validate() rejects or dial omits SNI — never throws raw `IllegalArgumentException` |
| 17 | payload unit | `[raw][netData][uri][version][referer][auth][lfcr][ssh][crlf*2][CRLF]` | exact expansion |
| 18 | payload unit | split/delay markers | chunk gaps ≈150 ms / ≈1000 ms at fake server |

Matrix equivalents: cases named `direct-payload-*`,
`proxy-payload-*`, `ipv6-*`, `ws-*`, `ssl-sni-*`,
`unit-placeholders-injector`, `unit-pending-socket-overread`
in `kotlin/Matrix.kt`, with results in the run log. The
JUnit port keeps the same scripts but drops the SSH layer,
so it runs in `./gradlew test` in seconds and can gate CI
before a build reaches Md's phone.
