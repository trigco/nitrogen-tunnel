# Nitrogen Tunnel

A fast, premium multi-protocol VPN client for Android — Kotlin, Jetpack Compose and Material 3 Expressive.

**Download:** https://app.nitrogen.bond

## Protocols

- **OpenVPN** — own `.ovpn` import, Direct UDP/TCP, HTTP proxy + payload, SOCKS5, SSL/SNI, certificate/password/OTP auth, built-in OpenVPN3 core
- **WireGuard** — `.conf` import/paste, built-in wireguard-go
- **Xray** — VLESS, VMess, Trojan, Shadowsocks, SOCKS, HTTP, WireGuard and Hysteria2 outbounds; RAW/WS/gRPC/XHTTP/mKCP transports; TLS/uTLS/Reality; subscriptions (links, JSON, SIP008, Clash); DNS underlay (Direct / Nitrogen engine / DNSTT-SlowDNS)
- **SSH** — Direct, payload, HTTP/SOCKS proxy, SSL/SNI, WebSocket, SlowDNS, UDP gateway
- **DNS tunnel** — multi-record DNS transport with UDP/DoH/DoT resolvers

## Features

- One-tap default servers with country/city search, live ping, favourites and auto-best
- Profile library: import by file, link or paste; `.nit` profile files
- Real data probe before "Connected" — no false-connected state
- Detailed per-protocol logs (connect stages, route, DNS, forwarding)
- Hotspot sharing, Quick Settings tile, premium notification
- In-app updater with resume and reinstall from verified cache
- Bangla + English UI, dark-first brand theme, optional Material You dynamic colour
- Admin panel for server catalogue, users, bandwidth, announcements and device messages

## Build

```bash
./gradlew assembleRelease
```

Release builds are split per ABI (arm64/arm32), R8-minified, with native engines
(OpenVPN3, Go Xray/WireGuard/DNS) bundled in the APK — nothing is downloaded
and executed after install.

## Privacy

Nitrogen Tunnel requests only the permissions a VPN client needs
(internet, network state, foreground service, notifications, wake lock,
battery-optimization exemption for the user-started tunnel, and install
permission for its own signed self-update). No accessibility service, no
device admin, no overlay, and no access to SMS, contacts, call logs or
location. Verify any download against the SHA-256 published on the
download page.

## Developer

Md Mominul — Mominul Tech
