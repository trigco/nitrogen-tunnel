// Nitrogen Tunnel CI mirror: GitHub ci-latest -> R2, served on apk.nitrogen.bond
// Routes (zone nitrogen.bond): apk.nitrogen.bond/ci-update.json, apk.nitrogen.bond/nitrogen-tunnel-*.apk,
// apk.nitrogen.bond/ovpn-engine/libovpn3-*.so.gz (on-demand OpenVPN engine, v0.8.48)
// Everything else (latest.json production, /keyapi/) stays on VPS origin.
// Cron: */5 * * * *   Binding: R2 bucket as env.APK
const SRC = "https://github.com/trigco/nitrogen-tunnel/releases/download/ci-latest/update.json";
const BASE = "https://apk.nitrogen.bond/";
// WhatsNew override (v0.8.53): the CI workflow hard-codes old
// QUIC notes into update.json and every mirror sync restored
// them. The mirror now stamps the current notes on sync AND
// on serve, so the in-app What's New can never regress.
const WHATS_NEW = [
  { icon: "sparkles", title: "Settings that jump",
    body: "Device, Appearance and Tools chips now scroll straight to their section and open it, with premium icons and a smooth spring nav indicator." },
  { icon: "palette", title: "Palette fixed",
    body: "Color preset cards no longer clip — the selected card and its check badge sit fully inside the row." },
  { icon: "shield", title: "Access enforcement",
    body: "If your provider bans or disables this device, the tunnel disconnects, Access blocked shows, and default servers cannot connect." },
];

async function sha256hex(buf) {
  const d = await crypto.subtle.digest("SHA-256", buf);
  return [...new Uint8Array(d)].map(b => b.toString(16).padStart(2, "0")).join("");
}

async function sync(env) {
  const res = await fetch(SRC, { headers: { "user-agent": "nitrogen-mirror" } });
  if (!res.ok) throw new Error("update.json " + res.status);
  const manifest = await res.json();
  manifest.whatsNew = WHATS_NEW;
  const cur = await env.APK.get("ci-update.json");
  if (cur) {
    const curJson = JSON.parse(await cur.text());
    const sameAssets = JSON.stringify(curJson.assets || {}) ===
      JSON.stringify(Object.fromEntries(Object.entries(manifest.assets || {})
        .map(([k, a]) => [k, { ...a, url: BASE + (a.url || "").split("/").pop(),
          ...(a.downloadUrl ? { downloadUrl: BASE + a.downloadUrl.split("/").pop() } : {}) }])));
    if (curJson.version === manifest.version && sameAssets) {
      await syncEngine(env);
      return "up-to-date " + manifest.version;
    }
  }
  const assets = manifest.assets || {};
  for (const key of Object.keys(assets)) {
    const a = assets[key];
    const url = a.url || a.downloadUrl;
    if (!url) continue;
    const name = url.split("/").pop();
    const apk = await fetch(url, { headers: { "user-agent": "nitrogen-mirror" } });
    if (!apk.ok) throw new Error(name + " " + apk.status);
    const buf = await apk.arrayBuffer();
    if (a.sha256 && (await sha256hex(buf)) !== a.sha256.toLowerCase())
      throw new Error("sha mismatch " + name);
    await env.APK.put(name, buf, { httpMetadata: { contentType: "application/vnd.android.package-archive" } });
    a.url = BASE + name;
    if (a.downloadUrl) a.downloadUrl = BASE + name;
  }
  await env.APK.put("ci-update.json", JSON.stringify(manifest, null, 2),
    { httpMetadata: { contentType: "application/json" } });
  // delete old version APKs
  const listed = await env.APK.list();
  for (const o of listed.objects) {
    if (o.key.endsWith(".apk") && !o.key.includes(manifest.version))
      await env.APK.delete(o.key);
  }
  await syncEngine(env);
  return "synced " + manifest.version;
}

// Engine packs ride ci-latest as release assets; mirror them to
// R2 keys ovpn-engine/<file>. App SHA-256-pins the raw .so, so a
// wrong/corrupt pack can never load. Missing asset (old release)
// is not fatal to APK mirroring.
// Fallback until CI workflow ships engine assets on ci-latest:
// build packs from the pinned tim06 AAR on Maven Central, verify
// raw SHA-256 against the same pins the app uses, gzip, store R2.
const ENGINE_PINS = {
  "arm64-v8a": "a9e3c9a2cba91e5bf632fabee796558ecd61abc15594cd9e828c60f401d04e33",
  "armeabi-v7a": "7c0d4d0630a0a0c6e5c0f4e8891c70980c4cf395278d93ba47a8db5bbf44f25e",
};
async function syncEngineFromMaven(env, missing) {
  const res = await fetch(
    "https://maven-central.storage-download.googleapis.com/maven2/io/github/tim06/openvpn/1.1.3/openvpn-1.1.3.aar",
    { headers: { "user-agent": "Mozilla/5.0 nitrogen-mirror" } },
  );
  if (!res.ok) throw new Error("aar " + res.status);
  const buf = new Uint8Array(await res.arrayBuffer());
  const dv = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
  let eocd = -1;
  for (let i = buf.length - 22; i >= 0; i--) {
    if (dv.getUint32(i, true) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error("aar: no eocd");
  const count = dv.getUint16(eocd + 10, true);
  let off = dv.getUint32(eocd + 16, true);
  const entries = {};
  for (let n = 0; n < count; n++) {
    const method = dv.getUint16(off + 10, true);
    const csize = dv.getUint32(off + 20, true);
    const nlen = dv.getUint16(off + 28, true);
    const elen = dv.getUint16(off + 30, true);
    const clen = dv.getUint16(off + 32, true);
    const lho = dv.getUint32(off + 42, true);
    const name = new TextDecoder().decode(buf.subarray(off + 46, off + 46 + nlen));
    entries[name] = { method, csize, lho };
    off += 46 + nlen + elen + clen;
  }
  for (const abi of missing) {
    const e = entries[`jni/${abi}/libovpn3.so`];
    if (!e) throw new Error("aar missing " + abi);
    const nlen = dv.getUint16(e.lho + 26, true);
    const elen = dv.getUint16(e.lho + 28, true);
    const start = e.lho + 30 + nlen + elen;
    const comp = buf.subarray(start, start + e.csize);
    let raw;
    if (e.method === 0) {
      raw = comp;
    } else {
      const stream = new Blob([comp]).stream()
        .pipeThrough(new DecompressionStream("deflate-raw"));
      raw = new Uint8Array(await new Response(stream).arrayBuffer());
    }
    if ((await sha256hex(raw)) !== ENGINE_PINS[abi])
      throw new Error("engine sha mismatch " + abi);
    const gzStream = new Blob([raw]).stream()
      .pipeThrough(new CompressionStream("gzip"));
    const gz = await new Response(gzStream).arrayBuffer();
    await env.APK.put(`ovpn-engine/libovpn3-${abi}.so.gz`, gz, {
      httpMetadata: { contentType: "application/gzip" },
    });
  }
}

async function syncEngine(env) {
  const missing = [];
  for (const abi of ["arm64-v8a", "armeabi-v7a"]) {
    const name = `libovpn3-${abi}.so.gz`;
    const key = "ovpn-engine/" + name;
    const existing = await env.APK.head(key);
    const res = await fetch(
      "https://github.com/trigco/nitrogen-tunnel/releases/download/ci-latest/" + name,
      { headers: { "user-agent": "nitrogen-mirror" } },
    );
    if (!res.ok) {
      if (!existing) missing.push(abi);
      continue;
    }
    const buf = await res.arrayBuffer();
    if (existing && existing.size === buf.byteLength) continue;
    await env.APK.put(key, buf, {
      httpMetadata: { contentType: "application/gzip" },
    });
  }
  if (missing.length) await syncEngineFromMaven(env, missing).catch(() => null);
  // Clean temp chunks from an earlier manual upload attempt.
  for (const k of ["ovpn-engine/tmp-arm64-v8a-0.part",
                   "ovpn-engine/tmp-arm64-v8a-1.part"]) {
    await env.APK.delete(k).catch(() => null);
  }
}

// Default OVPN servers (v0.8.50): master payload in R2 chunks,
// AES-256-GCM under env.OVPN_MASTER_KEY (worker secret). App
// POSTs HWID+ts+HMAC(app key); 5-min window; re-encrypt per
// session bound to HWID+ts. GET refused, nothing logged.
const APP_KEY_PARTS = ["nitro","gen-de","fault-","server","s-v1:",
  "7f3a","c91e","-ovpn","-lock","ed-42"];
function b64(buf){const u=new Uint8Array(buf);let out="";
  for(let i=0;i<u.length;i+=32768)
    out+=String.fromCharCode(...u.subarray(i,i+32768));
  return btoa(out);}
function unb64(str){return Uint8Array.from(atob(str),c=>c.charCodeAt(0));}
function hex(buf){return [...new Uint8Array(buf)]
  .map(b=>b.toString(16).padStart(2,"0")).join("");}
async function ovpnServers(request, env){
  if (request.method !== "POST")
    return new Response("method not allowed",{status:405});
  let body;
  try { body = await request.json(); }
  catch { return new Response("bad request",{status:400}); }
  const {hwid, ts, sig} = body || {};
  const now = Math.floor(Date.now()/1000);
  if (!hwid || !/^[0-9a-fA-F-]{8,64}$/.test(hwid) ||
      !ts || Math.abs(now - ts) > 300 || !sig)
    return new Response("forbidden",{status:403});
  const keyRaw = await crypto.subtle.digest("SHA-256",
    new TextEncoder().encode(APP_KEY_PARTS.join("")));
  const hmacKey = await crypto.subtle.importKey(
    "raw", keyRaw, {name:"HMAC",hash:"SHA-256"}, false, ["sign"]);
  const expected = hex(await crypto.subtle.sign(
    "HMAC", hmacKey, new TextEncoder().encode(hwid+"."+ts)));
  if (expected !== sig)
    return new Response("forbidden",{status:403});
  if (!env.OVPN_MASTER_KEY)
    return new Response("unavailable",{status:503});
  let masterText = "";
  for (let i = 0; ; i++) {
    const part = await env.APK.get("ovpn-master-part-" + i);
    if (!part) break;
    masterText += await part.text();
  }
  if (!masterText)
    return new Response("unavailable",{status:503});
  const master = JSON.parse(masterText);
  const masterKey = await crypto.subtle.importKey(
    "raw", unb64(env.OVPN_MASTER_KEY), "AES-GCM", false,
    ["decrypt"]);
  const plain = await crypto.subtle.decrypt(
    {name:"AES-GCM", iv:unb64(master.iv)}, masterKey,
    unb64(master.data));
  const sessionRaw = await crypto.subtle.digest("SHA-256",
    new TextEncoder().encode(hex(keyRaw)+":"+hwid+":"+ts));
  const sessionKey = await crypto.subtle.importKey(
    "raw", sessionRaw, "AES-GCM", false, ["encrypt"]);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = await crypto.subtle.encrypt(
    {name:"AES-GCM", iv}, sessionKey, plain);
  return new Response(JSON.stringify(
    {v:1, iv:b64(iv), data:b64(data)}), {
    headers:{"content-type":"application/json",
      "cache-control":"no-store"}});
}

export default {
  async scheduled(event, env, ctx) { ctx.waitUntil(sync(env)); },
  async fetch(request, env) {
    const url = new URL(request.url);
    const key = url.pathname.slice(1);
    if (key === "ovpn-servers.json")
      return ovpnServers(request, env);
    if (key !== "ci-update.json" &&
        !/^nitrogen-tunnel-.*\.apk$/.test(key) &&
        !/^ovpn-engine\/libovpn3-(arm64-v8a|armeabi-v7a)\.so\.gz$/.test(key))
      return fetch(request); // origin (VPS): latest.json, keyapi, etc.
    let obj = await env.APK.get(key);
    if (!obj) { await sync(env); obj = await env.APK.get(key); }
    if (!obj) return new Response("not found", { status: 404 });
    if (key === "ci-update.json" && request.method !== "HEAD") {
      try {
        const manifest = JSON.parse(await obj.text());
        manifest.whatsNew = WHATS_NEW;
        return new Response(JSON.stringify(manifest, null, 2), {
          headers: {
            "content-type": "application/json",
            "access-control-allow-origin": "*",
            "cache-control": "public, max-age=60",
          },
        });
      } catch { /* fall through to stored object */ }
    }
    const headers = new Headers();
    obj.writeHttpMetadata(headers);
    headers.set("etag", obj.httpEtag);
    headers.set("content-length", String(obj.size));
    headers.set("access-control-allow-origin", "*");
    headers.set("cache-control", key.endsWith(".json") ? "public, max-age=60" : "public, max-age=31536000, immutable");
    return new Response(request.method === "HEAD" ? null : obj.body, { headers });
  }
};
