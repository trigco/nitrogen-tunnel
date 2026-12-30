// Nitrogen Tunnel CI mirror: GitHub ci-latest -> R2, served on apk.nitrogen.bond
// Routes (zone nitrogen.bond): apk.nitrogen.bond/ci-update.json, apk.nitrogen.bond/nitrogen-tunnel-*.apk,
// apk.nitrogen.bond/ovpn-engine/libovpn3-*.so.gz (on-demand OpenVPN engine, v0.8.48)
// Everything else (latest.json production, /keyapi/) stays on VPS origin.
// Cron: */5 * * * *   Binding: R2 bucket as env.APK
const SRC = "https://github.com/trigco/nitrogen-tunnel/releases/download/ci-latest/update.json";
const BASE = "https://apk.nitrogen.bond/";

async function sha256hex(buf) {
  const d = await crypto.subtle.digest("SHA-256", buf);
  return [...new Uint8Array(d)].map(b => b.toString(16).padStart(2, "0")).join("");
}

async function sync(env) {
  const res = await fetch(SRC, { headers: { "user-agent": "nitrogen-mirror" } });
  if (!res.ok) throw new Error("update.json " + res.status);
  const manifest = await res.json();
  const cur = await env.APK.get("ci-update.json");
  if (cur) {
    const curJson = JSON.parse(await cur.text());
    if (curJson.version === manifest.version) {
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
async function syncEngine(env) {
  for (const name of ["libovpn3-arm64-v8a.so.gz", "libovpn3-armeabi-v7a.so.gz"]) {
    const key = "ovpn-engine/" + name;
    const existing = await env.APK.head(key);
    const res = await fetch(
      "https://github.com/trigco/nitrogen-tunnel/releases/download/ci-latest/" + name,
      { headers: { "user-agent": "nitrogen-mirror" } },
    );
    if (!res.ok) continue;
    const buf = await res.arrayBuffer();
    if (existing && existing.size === buf.byteLength) continue;
    await env.APK.put(key, buf, {
      httpMetadata: { contentType: "application/gzip" },
    });
  }
}

export default {
  async scheduled(event, env, ctx) { ctx.waitUntil(sync(env)); },
  async fetch(request, env) {
    const url = new URL(request.url);
    const key = url.pathname.slice(1);
    if (key !== "ci-update.json" &&
        !/^nitrogen-tunnel-.*\.apk$/.test(key) &&
        !/^ovpn-engine\/libovpn3-(arm64-v8a|armeabi-v7a)\.so\.gz$/.test(key))
      return fetch(request); // origin (VPS): latest.json, keyapi, etc.
    let obj = await env.APK.get(key);
    if (!obj) { await sync(env); obj = await env.APK.get(key); }
    if (!obj) return new Response("not found", { status: 404 });
    const headers = new Headers();
    obj.writeHttpMetadata(headers);
    headers.set("etag", obj.httpEtag);
    headers.set("content-length", String(obj.size));
    headers.set("access-control-allow-origin", "*");
    headers.set("cache-control", key.endsWith(".json") ? "public, max-age=60" : "public, max-age=31536000, immutable");
    return new Response(request.method === "HEAD" ? null : obj.body, { headers });
  }
};
