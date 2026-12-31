#!/bin/bash
# Nitrogen SSH interop matrix: builds local Go test servers,
# compiles the PRODUCTION SSH Kotlin sources against JVM
# stubs, and runs every SSH mode end-to-end (engine SOCKS5
# -> SSH direct-tcpip -> echo) plus SlowDNS/dnstt-compat
# against the local vaydns fork and the API-27 guard.
#
# Usage: tools/ssh-matrix/run.sh [--no-slowdns] [--sdk27]
# Env:   VAYDNS_DIR (default ~/workspace/projects/vaydns)
#        JSCH_JAR   (default: found in gradle cache)
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
TOOLS="${NITROGEN_TOOLS:-$HOME/workspace/tools}"
export JAVA_HOME="${JAVA_HOME:-$TOOLS/jdk17}"
export PATH="$JAVA_HOME/bin:$TOOLS/go/bin:$TOOLS/kotlinc/bin:$PATH"
export GOPATH="${GOPATH:-$TOOLS/gopath}"
export GOCACHE="${GOCACHE:-$TOOLS/gocache}"
export GOPROXY=off GOSUMDB=off GOFLAGS=-mod=mod
VAYDNS_DIR="${VAYDNS_DIR:-$HOME/workspace/projects/vaydns}"

SLOWDNS=1
SDK=29
for arg in "$@"; do
  case "$arg" in
    --no-slowdns) SLOWDNS=0 ;;
    --sdk27) SDK=27 ;;
  esac
done

# /tmp is a small tmpfs in this VM; keep build output on disk.
WORK="$(mktemp -d "$HERE/.work.XXXXXX")"
# Go build temp also lands on the small /tmp tmpfs by default.
export GOTMPDIR="$WORK/gotmp"
mkdir -p "$GOTMPDIR"
CACHE="$HERE/.cache"
mkdir -p "$CACHE"
PIDS=()
cleanup() {
  for pid in "${PIDS[@]:-}"; do kill "$pid" 2>/dev/null || true; done
  echo "workdir kept: $WORK"
}
trap cleanup EXIT
echo "== workdir $WORK"

echo "== generating local test keys"
ssh-keygen -q -t ed25519 -N "" -f "$WORK/id_ed25519"
ssh-keygen -q -t rsa -b 2048 -N "" -f "$WORK/id_rsa"
ssh-keygen -q -t ecdsa -N "" -f "$WORK/id_ecdsa"
ssh-keygen -q -t ed25519 -N "keypass123" -f "$WORK/id_ed25519_enc"
cat "$WORK"/id_ed25519.pub "$WORK"/id_rsa.pub \
    "$WORK"/id_ecdsa.pub "$WORK"/id_ed25519_enc.pub \
    > "$WORK/authorized_keys"

echo "== building UDP sendto shim (VM blocks unconnected sendto)"
gcc -shared -fPIC -o "$WORK/udpshim.so" "$HERE/udpshim.c" -ldl
export LD_PRELOAD="$WORK/udpshim.so"

echo "== building Go test servers"
SRV_HASH="$(sha256sum "$HERE/servers/main.go" | cut -c1-16)"
if [ -x "$CACHE/servers-$SRV_HASH" ]; then
  cp "$CACHE/servers-$SRV_HASH" "$WORK/servers"
else
  (cd "$HERE/servers" && go build -o "$WORK/servers" .)
  cp "$WORK/servers" "$CACHE/servers-$SRV_HASH"
fi

echo "== compiling production SSH sources + matrix"
JSCH_JAR="${JSCH_JAR:-$(find "$TOOLS/gradle-home/caches" \
  -name 'jsch-2.28.10.jar' 2>/dev/null | head -1)}"
[ -n "$JSCH_JAR" ] || { echo "jsch jar not found"; exit 1; }
SRC="$REPO/app/src/main/java/com/trigco/nitrogen"
KT_HASH="$(cat "$SRC/model/Profile.kt" "$SRC/model/RecordType.kt" \
  "$SRC/core/OpenVpnConfig.kt" "$SRC/core/SshConfig.kt" \
  "$SRC/core/SshDialer.kt" "$SRC/core/SshEngine.kt" \
  "$SRC/core/UdpgwClient.kt" "$SRC/core/Ed25519.kt" \
  "$HERE"/kotlin/*.kt | sha256sum | cut -c1-16)"
if [ -f "$CACHE/matrix-$KT_HASH.jar" ]; then
  cp "$CACHE/matrix-$KT_HASH.jar" "$WORK/matrix.jar"
  echo "matrix.jar from cache ($KT_HASH)"
else
kotlinc -cp "$JSCH_JAR" -include-runtime -d "$WORK/matrix.jar" \
  "$SRC/model/Profile.kt" "$SRC/model/RecordType.kt" \
  "$SRC/core/OpenVpnConfig.kt" "$SRC/core/SshConfig.kt" \
  "$SRC/core/SshDialer.kt" "$SRC/core/SshEngine.kt" \
  "$SRC/core/UdpgwClient.kt" "$SRC/core/Ed25519.kt" \
  "$HERE/kotlin/AndroidStub.kt" "$HERE/kotlin/CoreStubs.kt" \
  "$HERE/kotlin/ModelStub.kt" "$HERE/kotlin/Matrix.kt" \
  2>&1 | grep -v '^warning:' || true
[ -f "$WORK/matrix.jar" ] || { echo "kotlinc failed"; exit 1; }
cp "$WORK/matrix.jar" "$CACHE/matrix-$KT_HASH.jar"
fi

echo "== starting test servers"
"$WORK/servers" -authkeys "$WORK/authorized_keys" \
  > "$WORK/ports.json" 2> "$WORK/servers.log" &
PIDS+=($!)
for _ in $(seq 1 50); do
  [ -s "$WORK/ports.json" ] && break; sleep 0.2
done
cat "$WORK/ports.json"
SSH_PORT="$(python3 -c \
  "import json;print(json.load(open('$WORK/ports.json'))['sshEd'])")"

if [ "$SLOWDNS" = 1 ] && [ -d "$VAYDNS_DIR" ]; then
  echo "== building vaydns fork (dnstt-compat pair)"
  VAY_HASH="$(git -C "$VAYDNS_DIR" rev-parse --short HEAD 2>/dev/null || echo unknown)"
  if [ -x "$CACHE/vaydns-server-$VAY_HASH" ]; then
    cp "$CACHE/vaydns-server-$VAY_HASH" "$WORK/vaydns-server"
    cp "$CACHE/vaydns-client-$VAY_HASH" "$WORK/vaydns-client"
  else
    (cd "$VAYDNS_DIR" && go build -o "$WORK/vaydns-server" \
       ./vaydns-server && go build -o "$WORK/vaydns-client" \
       ./vaydns-client)
    cp "$WORK/vaydns-server" "$CACHE/vaydns-server-$VAY_HASH"
    cp "$WORK/vaydns-client" "$CACHE/vaydns-client-$VAY_HASH"
  fi
  "$WORK/vaydns-server" -gen-key \
    -privkey-file "$WORK/dnstt.key" \
    -pubkey-file "$WORK/dnstt.pub" > /dev/null
  DNS_PORT="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1])')"
  CLIENT_PORT="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1])')"
  "$WORK/vaydns-server" -dnstt-compat \
    -udp "127.0.0.1:$DNS_PORT" -domain t.matrix.local \
    -upstream "[::1]:$SSH_PORT" \
    -privkey-file "$WORK/dnstt.key" \
    > "$WORK/dnstt-server.log" 2>&1 &
  PIDS+=($!)
  sleep 1
  "$WORK/vaydns-client" -dnstt-compat \
    -udp "127.0.0.1:$DNS_PORT" -domain t.matrix.local \
    -pubkey-file "$WORK/dnstt.pub" \
    -listen "[::1]:$CLIENT_PORT" \
    > "$WORK/dnstt-client.log" 2>&1 &
  PIDS+=($!)
  sleep 1
  export SLOWDNS_PORT="$CLIENT_PORT"
  echo "slowdns client raw forwarder on [::1]:$CLIENT_PORT"
  echo "== vaydns dnstt-compat unit tests"
  (cd "$VAYDNS_DIR" && go test -run 'Compat' ./mobile/ ./client/ 2>&1 | tail -5) || true
fi

echo "== API-27 guard"
python3 "$HERE/api27_guard.py" "$REPO/app/src/main/java" || true

echo "== running matrix (sdk stub=$SDK)"
set +e
timeout 900 java -Dnitrogen.sdk="$SDK" \
  -cp "$WORK/matrix.jar:$JSCH_JAR" matrix.Matrix \
  "$WORK/ports.json" "$WORK" 2>&1 | tee "$WORK/matrix.log"
STATUS=${PIPESTATUS[0]}
set -e
echo "== matrix exit $STATUS (log: $WORK/matrix.log)"
exit "$STATUS"
