# Nitrogen Tunnel — Developer Handover Document

**Project owner:** Md (GitHub: `trigco`)
**Document date:** 15 December 2026
**Current app version:** v0.8.3 (versionCode 14), arm64 release APK ~6.1 MB
**Purpose of this document:** A new developer should be able to understand the whole project — idea, VPS, DNS, server, Android app, build/delivery, known problems, resolver + record-type plan, and future upgrade roadmap — from this one file.

> **Secrets policy:** This document intentionally contains **no private keys, passwords, tokens, or registrar credentials**. The owner will share access separately (VPS SSH, Cloudflare, GitHub, signing keystore). Never commit secrets to Git.

---

## 1. Project idea (what and why)

Nitrogen Tunnel is a **DNS tunneling** system: internet traffic is carried inside DNS queries/responses through public recursive resolvers (e.g. 8.8.8.8, 1.1.1.1) to the owner's VPS, which exits to the internet. Use case: networks where normal internet is restricted/slow but DNS queries to public resolvers still pass.

Design goals set by the owner:

1. **All 36 DNS record types** usable on the **same domain** (not one subdomain per type).
2. **Multiple resolvers × multiple record types simultaneously**, as separate pipes, with genuinely aggregated throughput (target: 5 resolvers × 10 records).
3. **Per-pipe adaptive MTU** (some pipes at 512, others at 1000/1232/1400), changeable in-app, applied consistently to engine and TUN.
4. **Modern premium Android UI** (Material 3, Plus Jakarta Sans), sheet-style bottom nav attached to the bottom edge with lightly rounded top corners (floating nav was explicitly rejected), flat geometric "N" logo (green pillars + white diagonal on deep teal `#01313C`).
5. **Small APK (~6 MB arm64)** and fast delivery via Cloudflare CDN, because the owner's connection is slow (GitHub binary downloads ~10 kbps, direct VPS ~50 kbps).
6. **In-app updater** that works end-to-end from the CDN.
7. Honest status reporting: a feature is only "working" after on-device test by the owner, not after a successful build or server-side test.

---

## 2. System architecture

```
Android phone (Nitrogen Tunnel app)
  │  VPN mode: VpnService TUN → tun2socks → local SOCKS5 balancer (127.0.0.1:1080)
  │  SOCKS mode: apps point at 127.0.0.1:1080 directly
  ▼
Go engine (gomobile AAR, from VayDNS fork)
  │  per pipe (resolver × record type): DNS queries (QNAME = base32 data)
  ▼
Public recursive resolvers (8.8.8.8, 1.1.1.1, 9.9.9.9, custom…)
  │  authoritative queries for *.nitrogen.bond
  ▼
VPS UDP 53 dispatcher (custom Go program)
  │  routes by domain + QTYPE
  ▼
vaydns-server instances (79 systemd units)
  │  KCP + Noise + SMUX session per pipe
  ▼
microsocks 127.0.0.1:1080 (SOCKS exit)  /  sshd 127.0.0.1:22 (SSH exit)
  ▼
Internet (exit IPv4 139.99.74.121, IPv6 2402:1f00:8002:100::b6b)
```

Second engine in development (Slipstream / multipath QUIC) — see §9.

---

## 3. Infrastructure

### 3.1 VPS

| Item | Value |
|---|---|
| Hostname | `shihab` (Tailscale name: `mominul-vps`) |
| OS | Ubuntu 26.04 LTS x86_64 |
| Public IPv4 | `139.99.74.121` |
| Public IPv6 | `2402:1f00:8002:100::b6b` |
| RAM / disk | ~3.8 GB / 48 GB |
| Access | Tailscale SSH as root (owner grants access) |
| UFW | allows 53/udp, 80/tcp (plus SSH/tailnet) |

Important VPS paths:

```
/opt/vaydns-dispatcher/main.go     dispatcher source
/usr/local/bin/vaydns-dispatcher   dispatcher binary (systemd: vaydns-dispatcher.service)
/usr/local/bin/vaydns-run          instance wrapper: PORT DOMAIN UPSTREAM RECORDTYPE [flags]
/usr/local/bin/vaydns-server       server binary (all instances)
/etc/vaydns/server.key / server.pub   Noise keypair (private key: owner only)
/opt/nitrogen-tunnel               app build copy
/opt/android-sdk, /opt/gradle-8.9  Android build environment
/opt/slipstream-rust               Slipstream clone + build
/usr/local/bin/slipstream-server   Slipstream server (systemd: slipstream.service, 127.0.0.1:6301)
/etc/slipstream/cert.pem / key.pem Slipstream TLS cert (self-signed, CN=s.nitrogen.bond)
/var/www/apk/                      APK CDN origin + latest.json (systemd: apk-download.service, port 80)
/root/nitrogen-release.jks         Android signing keystore copy (owner only)
/root/backup-before-vaydns-20261214/   old Xray/DNSTT backup
/root/backup-before-fork-20261214/     pre-36-record-types backup
```

Operational notes:

- **Do not shut down `apk-download.service`** — it backs the CDN updater `latest.json`.
- Replacing a running binary fails with "Text file busy" — stop units first.
- `systemctl start "vaydns-*.service"` glob does **not** load stopped units. Use:
  `systemctl list-unit-files "vaydns-*.service" --no-legend | awk '{print $1}' | xargs systemctl start`
- `dl.google.com` returns 404 from the VPS. Android builds replace `google()` / `mavenCentral()` / `gradlePluginPortal()` in `settings.gradle.kts` with Aliyun mirrors (`maven.aliyun.com/repository/google|central|gradle-plugin`) at build time only; the committed project keeps standard repos.
- Old Xray (x-ui) and DNSTT were deleted 2026-12-14 after backup (above). Leftover SlowDNS menu files exist; do not assume they work.

### 3.2 Domain and DNS (`nitrogen.bond`, Cloudflare)

- Registrar: **NicNames**. DNS hosted on **Cloudflare** (nameservers `addilyn.ns.cloudflare.com`, `vicky.ns.cloudflare.com`). Zone ID `ed977ee207e1ea8dd9c18f0709a302f3`.
- **DNSSEC fully active** since 2026-12-14 (Cloudflare signing + DS at NicNames: key tag 2371, algorithm 13, digest type 2).
  - ⚠️ **Before disabling DNSSEC or changing nameservers, remove the DS record at NicNames first**, otherwise validating resolvers SERVFAIL the whole domain and the tunnel dies.
- NS delegations (all → `ns.nitrogen.bond`, DNS-only):
  `t`, `d`, `s`, `ds`, `n`, `z`, `v`, `vz` (all `.nitrogen.bond`)
- `ns.nitrogen.bond` A → `139.99.74.121`, AAAA → `2402:1f00:8002:100::b6b` (DNS-only, never proxied).
  - ⚠️ `18.220.64.44` (`vps.nitrogen.bond`) is a **different/old server** — never point `ns` there.
- `apk.nitrogen.bond` — proxied A record → VPS, Cloudflare CDN for APK downloads + updater manifest `https://apk.nitrogen.bond/latest.json`. APK files live under a token sub-path on the VPS (owner shares the exact URL pattern; do not publish it).

### 3.3 Tunnel domains

| Domain | Upstream | Purpose |
|---|---|---|
| `v.nitrogen.bond` | microsocks 127.0.0.1:1080 | **Main app domain, all 36 record types, SOCKS exit** |
| `vz.nitrogen.bond` | sshd 127.0.0.1:22 | All 36 record types, SSH exit |
| `s.nitrogen.bond` | slipstream-server 127.0.0.1:6301 | Slipstream QUIC engine (TXT) |
| `d` / `ds` `.nitrogen.bond` | SOCKS / SSH | dnstt-compat mode (TXT) |
| `t` / `n` / `z` `.nitrogen.bond` | SOCKS / SSH | Backup TXT endpoints |

Server public key (client config, safe to share):

```text
66202ea88608386a234708d20d3d265ac54598b4e1131d87131028036b54fe39
```

### 3.4 Server processes

- **Dispatcher**: custom Go UDP 53 listener (v4+v6), routes by longest domain suffix + QTYPE using a routes map in `/opt/vaydns-dispatcher/main.go`, drops non-matching queries.
- **79 vaydns units** (`vaydns-*.service`): all 36 record types on both `v` (ports 6201, 6211–6218, 6231–6257) and `vz` (6202, 6221–6228, 6271–6297), plus backup/compat endpoints. Same Noise keypair everywhere.
- **microsocks** `127.0.0.1:1080`, no auth, localhost only.
- **bond-server** `127.0.0.1:1081` (`bond-server.service`): experiment for bonded/mux flows (NBND1/NMUX1). Currently **unused by the app** after v0.8.1 rollback; kept for reference.
- **slipstream-server** `127.0.0.1:6301` → microsocks, domain `s.nitrogen.bond`.

---

## 4. Code repositories

| Repo | What | Notes |
|---|---|---|
| GitHub `trigco/vaydns` | Fork of `net2share/vaydns` (CC0), 36 record types merged to main (PR #1) | Engine + server + gomobile bridge |
| GitHub `trigco/nitrogen-tunnel` | Android app (Kotlin + Compose + M3) | Public |
| GitHub `trigco/slipstream-rust` | Fork of `Mygod/slipstream-rust` (upstream deprecated, Apache-2.0) | Our tuning commits pushed 2026-12-15 (`4151977`): asymmetric MTU patch + poll window tuning |

⚠️ **GitHub copies are incomplete.** Snapshot pushes are text-only: binaries (gomobile AAR, gradle-wrapper.jar, TTF fonts, logo WebP/PNG) are **not** on GitHub, and CI builds are debug builds without bundled assets. **CI is not the delivery route.** The owner's local checkouts + VPS build are the source of truth. A new developer needs the full local trees (including `app/libs/vaydns.aar`, fonts, logo assets) from the owner.

Local layout (owner's machine):

```
~/workspace/projects/vaydns-fork        Go fork (client, server, mobile bridge, bond-server)
~/workspace/projects/nitrogen-tunnel    Android app
~/workspace/projects/slipstream-rust    Slipstream fork (2 tuning commits on top of upstream)
~/workspace/keys/                       signing keystore + password file (owner only)
```

---

## 5. Engine: VayDNS fork (Go)

Upstream VayDNS = dnstt-style tunnel: QNAME base32 upstream, record-type-encoded downstream, KCP + Noise + SMUX session, SOCKS5 local listener.

### 5.1 What the fork adds

1. **27 new record types (36 total).**
   Stock 9: `txt, null, cname, a, aaaa, mx, ns, srv, caa`
   Added 27: `ptr, dname, kx, afsdb, rt, naptr, rp, minfo, soa, nsec, rrsig, tlsa, smimea, sshfp, cert, ds, dnskey, openpgpkey, dhcid, ipseckey, csync, zonemd, svcb, https, uri, hinfo, spf`
2. **TCP transport** (`ResolverTypeTCP`, plain DNS-over-TCP; 4 parallel connections because Google resets TCP frequently), plus existing UDP / DoH / DoT.
3. **Adaptive MTU**: client advertises EDNS size per pipe; server caps response size and per-session KCP MTU from the client's advertised EDNS.
4. **Gomobile bridge** (`mobile` package): `Start(configJSON, Callback)`, `Stop()`, `IsRunning()`, `RecordTypes()`, `Version()`, `StartTun(fd)`, `StopTun()`, `IsTunRunning()`. Callback states: connecting / connected / disconnected / error. "Connected" fires only on a real established session.
   Config JSON: `domain`, `publicKey`, `resolver`, `resolvers[]`, `transport` (udp/tcp/doh/dot), `recordTypes[]`, `socksAddr`, `connectTimeoutSeconds`, `mtu` (0 = adaptive, else 512–4096).
5. **Multi-session pool + SOCKS balancer** (`mobile/balancer.go`): each record×resolver combo is a separate pipe/session on an ephemeral SOCKS port; worker retries with backoff and rejoins the pool; balancer on `127.0.0.1:1080` distributes flows round-robin.
   - **DNS-over-TCP relay**: tun2socks forwards UDP via SOCKS5 UDP ASSOCIATE, but the tunnel SOCKS is TCP-only, so DNS (dst port 53) is relayed over TCP through a session; other UDP is dropped (QUIC falls back to TCP). This fixed "app works, browsing doesn't".
   - **DNS cache** (60 s TTL, question-keyed, transaction ID rewritten) — v0.8.2, for webpage loading.
   - **IPv6 DNS relay fix** — v0.8.2 (previously assumed IPv4 destination).
6. **Per-pipe adaptive MTU**: worker tries 1400 → 1232 → 1000 → 512 on failure (fixed app MTU = single level). Level sets client EDNS size + KCP MTU cap; server caps per client EDNS. Connected message lists live pipes, e.g. `Connected · UDP · 3 session(s): TXT via 8.8.8.8 MTU1400, NULL via 1.1.1.1 MTU512`.
7. **Combo selection**: diagonal interleave of the record×resolver matrix, so every resolver and every record gets a pipe before repeats. Pipe cap history: 4 → 6 → 12 → **back to 4 (current)** because more pipes caused query contention / resolver rate-limiting and slower speeds. Selections up to 5 resolvers × 10 records are supported in UI; only the capped subset runs simultaneously.
8. **Throughput tuning**: poll delay 500 ms → 25 ms; `PacketQueueSize=2048`, `KCPWindowSize=1024`; UDP workers 100 (300 was worse). MaxQnameLen default 101 (upstream payload ~48 B/segment). VPS benchmark: TXT single session ~690 KB/s via 8.8.8.8; QNAME 253 was slower (403 KB/s) and not adopted.
9. **KCP fast-resend** (v0.8.3): `SetNoDelay(1,10,2,1)` client+server. Note: the old `SetNoDelay(0,0,0,1)` already clamped interval to 10 ms in net2share kcp-go, so the real change is min-RTO 100→30 ms + fast-resend 2, **not** a 100→10 ms tick change.

### 5.2 Experiments that did not work (do not repeat blindly)

- **Bonded streams (v0.7.1–v0.7.2)**: one TCP flow split into framed 8 KB chunks across all session legs to bond-server, reordered both ends, MTU-weighted. Local tests passed; on device video still buffered / downloads slow.
- **Persistent mux super-pipe (v0.8.0)**: QUIC-like streams over persistent legs, OPEN frame, 8-byte frame header, per-stream reorder. On device it was **slower** ("slow hoye geche ulto") — diagnosed as layer stacking (DNS→KCP→SMUX→Noise→mux), slowest-pipe head-of-line blocking in reorder, and query contention (12 pipes × 300 workers).
- **v0.8.1 rollback (current behaviour)**: direct per-flow round-robin, max 4 pipes, 100 workers. Speed returned; webpage loading and ping still not better than normal.

Code for bond/mux remains in the tree (`mobile/bond.go`, `mobile/mux.go`, `bond-server/`) but is unused by the balancer.

---

## 6. Android app: Nitrogen Tunnel

- Package `com.trigco.nitrogen`, Kotlin + Jetpack Compose + Material 3, AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01, compile/target SDK 35, minSdk 26.
- `abiFilters` from `-Pabi` (default `arm64-v8a`); owner also asked for arm32 split builds. Release: R8 minify + shrinkResources + legacy JNI packaging. Signing via gradle props `nitrogen.keystore*`; **same keystore for every release** so builds install over the previous version.
- Default profile: domain `v.nitrogen.bond`, public key above, resolvers 8.8.8.8 + 1.1.1.1 selected, 7 recommended record types, **VPN mode default**, UDP transport.
- Screens: Home (connect, mode card SOCKS/VPN, live session/MTU status), Records (36-type multi-select, search + grid, star favorites persisted, favorites-first connect order), Resolvers (custom add — becomes primary when added — multi-select), Scanner, Settings (MTU Auto/512/1000/1232/1400, transport, sectioned), in-app updater (CDN `latest.json` primary, GitHub Releases fallback; 404 = "no updates published yet").
- VPN service: `VpnService`, own app disallowed (loop prevention), TUN `10.10.10.2/32` + route `0.0.0.0/0`, **IPv6 `fd00:10:10:10::2/128` + route `::/0`** (v0.8.2), DNS 8.8.8.8 + `2001:4860:4860::8888`, TUN MTU from setting (Auto → 1400). WakeLock/WifiLock + watchdog auto-restart, START_STICKY, battery-exemption prompt, premium notification with Disconnect.
- Persistence: DataStore (profile, favorites, MTU, resolvers).
- Design: Plus Jakarta Sans bundled, full M3 typography/shapes, dynamic color, sheet-style nav, flat N logo + splash. Owner's verdict on current nav/logo still pending.

### Version history (short)

| Version | Highlights | Owner verdict |
|---|---|---|
| v0.2.0 | Real Go engine, UI redesign | "SOCKS-only demo" — whole-phone traffic not routed |
| v0.3.0/0.3.1 | VPN mode, VPN default | VPN connects ✓ |
| v0.4.0 | Persistence, TCP transport, updater, hardening | TCP fake-connect, custom resolver not primary, looks Android 5 |
| v0.5.0 | Premium redesign, font, 34 MB → 6 MB, CDN | UI good, logo bad, 1 record/1 resolver only |
| v0.6.0 | Favorites, parallel probing, CDN updater | Floating nav + logo rejected, browsing broken, NULL broken |
| v0.7.0 | Sheet nav, flat N logo, multi-session pool, DNS relay, MTU setting | Multiplexing slow, video buffering |
| v0.7.1 | Bonded multiplexing, poll 50 ms | Asked per-pipe MTU, 5×10 scaling |
| v0.7.2 | Per-pipe adaptive MTU, weighted bonding, 12 pipes, 300 workers | Multiplexing still not effective |
| v0.8.0 | Persistent mux super-pipe | Slower than before |
| v0.8.1 | Rollback: direct flows, 4 pipes, 100 workers | Speed returned, webpage not faster, IPv6 not connecting |
| v0.8.2 | IPv6 TUN/route/DNS, DNS cache | Ping higher than normal |
| v0.8.3 | KCP fast-resend client+server | Awaiting ping numbers (normal vs tunnel, resolver) |

---

## 7. Build and delivery

1. **Go AAR** (owner's machine, gomobile + NDK r27c): `gomobile bind -target=android/arm64 -androidapi 26 -ldflags="-s -w" -o app/libs/vaydns.aar ./mobile`, then delete `vaydns-sources.jar`. AAR ~4.8 MB; `libgojni.so` ~13.6 MB raw, ~5 MB compressed in APK.
2. **APK on VPS** (local Gradle daemon is unreliable on the owner's VM): tar app tree → VPS `/opt/nitrogen-tunnel`, Aliyun mirror swap, `local.properties`, `./gradlew assembleRelease` with signing props.
3. **Deliver**: copy APK to `/var/www/apk/<token>/nitrogen-tunnel-v<version>-arm64.apk`, update `/var/www/apk/latest.json` (`version`, `url`, `notes`, `size`). Owner downloads from `apk.nitrogen.bond` CDN or via in-app updater. Never deliver large attachments or GitHub binary links (too slow for owner).
4. **Server binary**: build `vaydns-server` (linux/amd64, CGO off), stop units, replace `/usr/local/bin/vaydns-server`, start units, verify 79 running.

---

## 8. Resolver + record-type plan (core product plan)

### 8.1 Record types by downstream capacity

Upstream is identical for every record type (QNAME base32, only QTYPE changes). Downstream capacity differs:

| Category | Types (examples) | Downstream payload | Notes |
|---|---|---|---|
| Raw binary | TXT, NULL, CAA, DS, DNSKEY, TLSA, SMIMEA, SSHFP, CERT, OPENPGPKEY, DHCID, IPSECKEY, ZONEMD, URI, SPF, HINFO, CSYNC, NSEC, RRSIG, SOA, MINFO, RP, KX, AFSDB, RT, NAPTR, SVCB, HTTPS | Large (~MTU-sized, up to ~1000+ B at EDNS 1400) | Best speed; prefer these as favorites/defaults |
| Name-based | CNAME, MX, NS, SRV, PTR, DNAME | Base32 name, smaller | Works, lower throughput |
| Address | A (4 B/RR), AAAA (16 B/RR), multi-RR | Tiny | Slow; last resort. A/AAAA via Google UDP: session establishes but data timed out; works via Cloudflare DoH and direct |

Verified 2026-12-14: all 27 new types + TXT end-to-end via 8.8.8.8 and 1.1.1.1 UDP, exit IP correct. TXT/NULL/CNAME/MX/NS/SRV/CAA OK via Google UDP.
⚠️ **NULL does not work on the owner's device/network** despite server-side success — needs on-device diagnosis; do not assume NULL reliable for the owner.

### 8.2 Resolver plan

- Built-in resolvers: 8.8.8.8, 8.8.4.4, 1.1.1.1, 1.0.0.1, 9.9.9.9 (+ custom add, becomes primary).
- Transports per resolver: UDP (default), TCP (4 parallel conns), DoH, DoT.
- Selection: multi-select resolvers × multi-select records; favorites first; **diagonal interleave** so each resolver and record gets a pipe before repeats; **cap simultaneous pipes (currently 4)** — more pipes caused query contention and resolver rate-limiting, making total speed worse. 50 simultaneous pipes (5×10) would flood resolvers and battery; selections are supported, simultaneity is capped.
- Per-pipe adaptive MTU with live display (pipe, resolver, MTU) so the owner can see what is actually running.
- Future: measure per-resolver RTT/throughput and prefer best pipes; per-resolver query pacing to stay under rate limits; scanner to find working resolvers/record types on the owner's network before connecting.

### 8.3 The open multiplexing problem (most important)

Owner's measurement: **1 resolver × 1 record ≈ 3 Mbps; 4 resolvers × 4 records ≈ still 3 Mbps total**, expected ~12 Mbps.

Root cause identified: current design = separate KCP sessions per pipe + per-flow round-robin, so **one download/video flow is pinned to one session** and cannot aggregate. Bonded/mux layering on top was tried twice and made it slower (see §5.2). A future design must aggregate at a lower layer or use a multipath-native transport (see Slipstream, §9), and must be validated against two possible external caps before promising numbers:

1. Carrier/NAT total DNS query-rate cap (shared across all resolvers from one source IP).
2. Per-resolver rate limiting.

Benchmark discipline: compare 1 path vs N paths, same flow, same conditions, on VPS **and** on owner's device; report both; never claim aggregation from session count alone.

---

## 9. Second engine: Slipstream (QUIC) — status and plan

Owner approved (2026-12-15) adding **Slipstream** as a second selectable engine. Upstream/forks are unmaintained (deprecation notice in README), so **we own optimization and bug fixes**. License Apache-2.0 (do not copy SlipNet app code — restrictive license).

How Slipstream differs: **multipath QUIC is the transport itself** (picoquic), replacing KCP+SMUX+Noise. Each resolver = one QUIC path; header overhead ~59→24 bytes; built-in TLS instead of Noise; client congestion control (DCUBIC/BBR), server CC off; custom poll frames. **TXT only upstream** — our 36 record types must be ported into its DNS codec (`crates/slipstream-dns`), with per-path MTU by record capacity (raw binary first).

Current state:

- Cloned `Mygod/slipstream-rust`; built on VPS (client 2.2 MB, server 2.3 MB x86_64); server live on `s.nitrogen.bond` (dispatcher repointed from old VayDNS TXT backup), target microsocks.
- VPS benchmarks (curl via SOCKS, exit IP verified): baseline ~204 KB/s → **asymmetric-MTU fix ~270 KB/s** (client QNAME send MTU 140 B was also advertised as receive size, capping server TXT responses at 140 B; decoupled in picoquic patch, commit `a090392`) → **poll-window tuning ~293 KB/s** (recursive-mode in-flight poll window: +2 credit/response, cap 32, burst 40; commit `eceb6ec`). 4 resolvers was slower (~166 KB/s — reordering/CC, not resolver count). VayDNS TXT target ~690 KB/s. **Slipstream is not yet faster than VayDNS.**
- Server MTU 900 cap: QNAME echo + response ≈1188 B vs EDNS 1232, ~44 B headroom — cannot raise MTU alone.
- Agreed order: (1) tune TXT speed above VayDNS (poll/pacing, flow-control window), (2) port 36-record codec (raw binary first), (3) Android FFI lib (arm64, stripped/LTO, measure real size; estimate +1.5–3 MB compressed), (4) **on-demand engine module** (~2–3 MB CDN download) so base APK stays ~6.1 MB, engine selector UI (VayDNS / Slipstream), TLS cert pinning (client currently warns pinning disabled without `--cert`).

---

## 10. Known issues / open items

1. **Multiplexing does not aggregate** (§8.3) — top priority.
2. **Ping higher than normal** — awaiting owner's numbers (normal vs tunnel, which resolver). DNS tunnel path (phone → resolver → VPS → target) inherently adds RTT; remaining suspects: ACK delay, poll backoff.
3. **Webpage loading not faster** despite speed returning; IPv6 timeout stall fixed in v0.8.2, DNS cache added; verdict pending.
4. **NULL record** broken on owner's network, fine server-side.
5. **A/AAAA via Google UDP** unreliable (data timeout); TCP via Google resets (mitigated, unconfirmed).
6. **Nav/logo verdict** pending (sheet nav + flat N since v0.7.0).
7. **Stability**: 5–10 minute sessions, auto-disconnect history (v0.4–v0.6) — watchdog/WakeLock in place, long-session verdict pending.
8. GitHub repos lag local commits and lack binary assets (§4) — decide a real source-of-truth/backup strategy.
9. No GitHub Release exists; updater is CDN-first by design.

---

## 11. Future upgrade roadmap

**Phase 1 — Stabilize current engine**
- Collect ping/IPv6/webpage/stability verdicts on v0.8.3; fix NULL on owner's network; confirm TCP transport.
- Per-resolver RTT/throughput measurement + best-pipe preference; query pacing per resolver.
- Resolver/record scanner UX (find what works on this network, one-tap apply favorites).

**Phase 2 — Real aggregation**
- Solve §8.3 with a multipath-native design; benchmark 1 vs N paths honestly (VPS + device) before UI promises.
- Keep pipe cap adaptive (start 4, grow only while aggregate throughput actually rises).

**Phase 3 — Slipstream engine**
- Tune TXT past VayDNS (~690 KB/s VPS baseline), port 36-record codec with per-path MTU, Android FFI, on-demand module, engine selector, cert pinning.
- If Slipstream wins on device, consider dropping VayDNS engine later to control APK size.

**Phase 4 — Product polish**
- arm32 split build; profile import/export (domain/key/resolvers/records as one code/QR); per-app VPN split tunneling; speed/ping history graphs; auto best-resolver on connect.
- Source-of-truth repo cleanup (LFS or private repo for binaries/assets), reproducible builds, release notes in updater.

**Rules for whoever builds next**
- Small arm64 APK via CDN; same signing key; install-over-previous must keep working.
- Copyable items (domains, keys, configs, links) in code blocks for the owner.
- Brief progress updates during long builds; owner tests on device and reports bluntly — treat that as the verdict.
- Never claim fixed/connected/fast from build or server test alone; state what was verified where.
- DNSSEC caution (§3.2) and secrets policy (top) always apply.

---

## 12. Quick reference

```text
App domain:        v.nitrogen.bond (SOCKS, 36 records)
SSH domain:        vz.nitrogen.bond (36 records)
Slipstream domain: s.nitrogen.bond (TXT, QUIC)
Public key:        66202ea88608386a234708d20d3d265ac54598b4e1131d87131028036b54fe39
Exit IPv4:         139.99.74.121
Exit IPv6:         2402:1f00:8002:100::b6b
Updater manifest:  https://apk.nitrogen.bond/latest.json
GitHub:            trigco/vaydns , trigco/nitrogen-tunnel , trigco/slipstream-rust
Current version:   v0.8.3 (versionCode 14), ~6.1 MB arm64
VPS benchmarks:    VayDNS TXT ~690 KB/s · Slipstream TXT ~293 KB/s (tuning in progress)
Owner device:      1 pipe ≈ 3 Mbps · 4×4 pipes ≈ 3 Mbps total (aggregation = open problem)
```

---

## 13. Binary assets and workflow setup (what is NOT in Git, and how to recreate it)

GitHub snapshot pushes are text-only, so the following binaries are **not in either repo**. A fresh clone will not build a release APK until these are supplied or regenerated. Owner can hand over the files directly, or the developer can regenerate them as described.

### 13.1 Binary inventory

| File | Size | Location in tree | How to get it |
|---|---|---|---|
| `vaydns.aar` | 4.8 MB | `app/libs/vaydns.aar` | Regenerate from fork (13.2) — do not hand-edit |
| `plus_jakarta_sans_regular.ttf` | 62 KB | `app/src/main/res/font/` | Plus Jakarta Sans (OFL, license in `PLUS_JAKARTA_SANS_LICENSE.txt` in repo); download the family and copy the 5 weights with exactly these filenames |
| `plus_jakarta_sans_medium.ttf` | 62 KB | same | same |
| `plus_jakarta_sans_semibold.ttf` | 62 KB | same | same |
| `plus_jakarta_sans_bold.ttf` | 62 KB | same | same |
| `plus_jakarta_sans_extrabold.ttf` | 62 KB | same | same |
| `ic_launcher_foreground.webp` | 3.8 KB | `app/src/main/res/drawable-nodpi/` | Owner-supplied artwork (flat N logo); or recreate: green pillars + white diagonal on deep teal `#01313C`, export WebP |
| `logo_mark.webp` | 4.5 KB | same | same artwork, in-app logo |
| `logo_splash.webp` | 4.5 KB | same | same artwork, splash |
| `gradle-wrapper.jar` | 43 KB | `gradle/wrapper/` | Regenerate: `gradle wrapper --gradle-version 8.9` (properties file is in Git) |
| `nitrogen-release.jks` | — | **never in repo** | Signing keystore, owner only. Copy on VPS at `/root/nitrogen-release.jks`. Every release must use this same key or updates will not install over the previous version. Password shared by owner separately, never committed. |
| `vaydns-server`, `vaydns-dispatcher`, `bond-server` | — | VPS `/usr/local/bin/` | Build from fork: `GOOS=linux GOARCH=amd64 CGO_ENABLED=0 go build -ldflags="-s -w" ./vaydns-server` (dispatcher source: `/opt/vaydns-dispatcher/main.go` on VPS; bond-server: `bond-server/` in fork) |
| `slipstream-client`, `slipstream-server` | 2.2 / 2.3 MB | VPS `/opt/slipstream-rust/target/release/`, server also `/usr/local/bin/` | Build: `cargo build --release -p slipstream-server -p slipstream-client` (needs Rust + cmake + pkg-config + libssl-dev, picoquic submodule; see 13.4) |
| Android SDK / Gradle | — | VPS `/opt/android-sdk`, `/opt/gradle-8.9` | Standard install; platform 35, build-tools 35.0.0, JDK 17 |

### 13.2 Regenerating the Go AAR (engine)

Requirements: Go 1.24+, gomobile + gobind, Android NDK r27c, JDK 17.

```bash
go install golang.org/x/mobile/cmd/gomobile@latest
go install golang.org/x/mobile/cmd/gobind@latest
export ANDROID_HOME=<sdk> ANDROID_NDK_HOME=<ndk-r27c>
cd vaydns-fork
gomobile bind -target=android/arm64 -androidapi 26 -ldflags="-s -w" \
  -o ../nitrogen-tunnel/app/libs/vaydns.aar ./mobile
rm -f ../nitrogen-tunnel/app/libs/vaydns-sources.jar
```

For arm32 use `-target=android/arm`. Rebuild the AAR after **every** Go change; the app does not compile Go code itself.

### 13.3 GitHub Actions workflow (CI)

`.github/workflows/build.yml` already exists in `trigco/nitrogen-tunnel` (committed via browser; the GitHub App used for snapshot pushes has **no workflows permission**, so workflow edits must be made in the GitHub web UI or with a personal token).

What it does on push to `main` / manual dispatch, matrix arm64 + arm32:

1. Checkout app repo + `trigco/vaydns` into `vaydns/`
2. setup-go 1.24, install gomobile/gobind, build `app/libs/vaydns.aar` per ABI
3. setup-java 17 (temurin), setup-gradle 8.9
4. `gradle wrapper --gradle-version 8.9`, then `./gradlew assembleDebug -Pabi=<abi>`
5. Upload debug APK as artifact (`nitrogen-tunnel-arm64-apk` / `nitrogen-tunnel-arm32-apk`)

Known CI limitations (by design, fix if you want CI releases):

- **Debug build only**, not signed with the release keystore — cannot update over the owner's installed app.
- **Fonts and logo WebP are missing** in CI (binaries not in Git), so CI APKs lack bundled assets / may fail resource linking depending on references. Fix options: commit assets via web UI or Git LFS, or download them in a workflow step.
- No `latest.json` / CDN publishing step. Release delivery is manual via VPS + `apk.nitrogen.bond` (section 7).
- To make CI produce real releases: add keystore as GitHub Actions secrets (base64), `assembleRelease` with `-Pnitrogen.keystore*` props, asset restore step, and an upload step to the VPS/CDN. Owner approval required before putting the signing key in CI.

The fork repo `trigco/vaydns` also has upstream `ci.yml` / `release-please.yml` workflows; they are upstream leftovers, not part of our delivery.

### 13.4 Slipstream build setup

```bash
git clone <slipstream-rust fork>
git submodule update --init --recursive   # picoquic
# apply patches/0001-asymmetric-mtu.patch to vendor/picoquic if not already applied
cargo build --release -p slipstream-server -p slipstream-client
```

Note: picoquic is built via `scripts/build_picoquic.sh` into `.picoquic-build/`; after patching picoquic C code, rebuild it explicitly (`cmake --build .picoquic-build --target picoquic-core`) or cargo will reuse the cached static lib. Server cert: self-signed at `/etc/slipstream/cert.pem` (owner/VPS only).

### 13.5 Suggested permanent fix

Pick one so binaries stop being tribal knowledge: (a) Git LFS for fonts/logo/AAR, (b) a private assets repo, or (c) CI steps that regenerate/download everything (AAR and wrapper already regenerable; fonts downloadable; logo is the only truly owner-only artwork besides the keystore). Keystore and server private keys stay out of Git in all options.
