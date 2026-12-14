# Nitrogen Tunnel

Optimized Android client for our VayDNS fork
([trigco/vaydns](https://github.com/trigco/vaydns)) — Kotlin +
Jetpack Compose + Material 3.

## Features (skeleton)

- **36 DNS record types**, multi-select with rotation / failover:
  TXT, NULL, CNAME, A, AAAA, MX, NS, SRV, CAA, PTR, DNAME, KX, AFSDB,
  RT, NAPTR, RP, MINFO, SOA, NSEC, RRSIG, TLSA, SMIMEA, SSHFP, CERT,
  DS, DNSKEY, OPENPGPKEY, DHCID, IPSECKEY, CSYNC, ZONEMD, SVCB, HTTPS,
  URI, HINFO, SPF — all on one tunnel domain.
- Resolver scanner (UI ready, engine pending).
- UDP / DoH / DoT transport, SOCKS / VPN (TUN) modes.
- Default profile: `v.nitrogen.bond` (DNSSEC-signed parent zone).

## Build

Open in Android Studio, or:

```bash
./gradlew assembleDebug
```

## Roadmap

1. Go core → gomobile AAR (`mobile` package in the fork) and wire
   `TunnelEngine` to it (replace `StubTunnelEngine`).
2. Multi-type engine: parallel sessions per record type, health
   checks, automatic failover.
3. Resolver × record-type scanner with speed ranking.
4. TUN mode via tun2socks, per-app proxy, QR/profile import.
5. Bangla + English UI.
