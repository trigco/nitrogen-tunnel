# SSH interop matrix

Automated local tests for **every** Nitrogen SSH mode, so a
mode is verified by a script instead of one-by-one on Md's
phone. Production sources (`SshEngine`, `SshDialer`,
`SshConfig`, `UdpgwClient`, `Ed25519`, `OpenVpnConfig`,
`Profile`) are compiled unchanged against tiny JVM stubs
(`kotlin/*Stub.kt`) and run against real local servers
(`servers/main.go`, Go `x/crypto/ssh`): ed25519/rsa/ecdsa
host keys, keyboard-interactive-only, legacy
group14-sha1/CBC/HMAC-SHA1, payload fronts (101/200/silent/
raw), HTTP CONNECT proxy (plain/auth/101), SOCKS5 (domain/
IPv4/user-pass), SOCKS4/4a, TLS fronts (stunnel banner-first,
101/CONNECT inside TLS, first-byte-deadline, WS-TLS), WS
fronts (framed/raw-101/200/ping-first), badvpn-udpgw, and
SlowDNS against the local vaydns fork with `-dnstt-compat`
on both ends (raw SSH stream, exactly the app's transport
contract). Each case pushes real bytes through
engine SOCKS5 → SSH direct-tcpip → echo and compares them;
negative cases (wrong password/auth/host-key pin) must fail.

## Run

```bash
tools/ssh-matrix/run.sh            # everything incl. SlowDNS
tools/ssh-matrix/run.sh --no-slowdns
tools/ssh-matrix/run.sh --sdk27    # stub SDK_INT=27 (ALPN reflection path)
```

Needs the workspace toolchain (`~/workspace/tools/{jdk17,
kotlinc,go}`), `gcc`, `ssh-keygen`, the JSch jar in the
Gradle cache, and the vaydns checkout
(`VAYDNS_DIR`, default `~/workspace/projects/vaydns`).
Keys/passwords are generated per run in a temp dir; nothing
real is used and nothing leaves localhost.

## VM network-policy quirks

This sandbox intercepts Java TCP connections to
`127.0.0.1` (answers `muse: Other TCP connections is
turned off...`) and returns `EPERM` for unconnected UDP
`sendto()`, while `::1` TCP and connected UDP `send()`
work. `udpshim.c` is an `LD_PRELOAD` shim for the JVM that
rewrites bind/connect to `127.0.0.0/8` (incl. the JDK's
v4-mapped form) to `[::1]` and `sendto/sendmsg(addr)` into
`connect+send`. Go test servers bypass libc, so they
listen on `[::1]` and rewrite `127.0.0.1` dial targets to
`[::1]` themselves. The vaydns server's UDP replies use
`WriteTo` from raw syscalls, so SlowDNS downstream is
blocked by the VM policy regardless of the shim — the
matrix reports that case as SKIP/FAIL with the server log
as evidence and runs the fork's dnstt-compat unit tests
instead. The shim is test-only, never shipped.

## API-27 guard

`api27_guard.py` scans `app/src/main/java` for platform
symbols newer than minSdk 26 (the `BigInteger.TWO` class of
bug) and fails on unguarded call sites. Tripwire, not a
replacement for Android lint `NewApi`.

## Not covered (still needs device/carrier)

- Real Dropbear/OpenSSH server quirks (Go ssh is the stand-in;
  legacy kex/cipher/MAC proposals are covered, banner
  pre-line tolerance may differ).
- Carrier DPI behaviour: payload/SNI acceptance, TLS False
  Start timing on Md's API 27 Conscrypt (the `--sdk27` run
  exercises the reflection path on JVM, where the Conscrypt
  method does not exist, so `alpnSet=false` there is expected).
- TUN/tun2socks path, `VpnService.protect()`, DNS-over-TCP
  fallback (needs a :53 listener), DoH/DoT SlowDNS resolver
  transports (UDP resolver path is covered).
