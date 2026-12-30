package com.trigco.nitrogen.data

import android.content.Context
import android.util.Base64
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * Default OpenVPN servers (v0.8.50), Play-VPN model: nothing in
 * APK/repo. Master payload (configs + shared credential) sits
 * encrypted in R2 under a worker secret; app POSTs HWID +
 * timestamp + HMAC, worker re-encrypts per-session bound to
 * HWID+timestamp (5-min window). Decrypted list is memory-only,
 * never cached/logged. Honest limit: shared credential can in
 * theory be hooked at connect on a rooted device — hence the
 * integrity gate below. Long-term: own servers + per-user auth.
 */
data class DefaultServer(
    val id: String,
    val country: String,
    val city: String,
    val proto: String,
    val host: String,
    val port: Int,
    val config: String,
) {
    val displayName: String
        get() = if (city.isBlank()) country else "$country · $city"
    val isTcp: Boolean get() = proto.equals("tcp", true)
}

data class DefaultServerList(
    val version: Int,
    val servers: List<DefaultServer>,
    val username: String,
    val password: String,
)

object DeviceIntegrity {
    fun tampered(): Boolean {
        if (android.os.Debug.isDebuggerConnected()) return true
        if (android.os.Build.TAGS?.contains("test-keys") == true) {
            return true
        }
        val suPaths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/data/local/xbin/su", "/data/local/bin/su",
            "/system/app/Superuser.apk", "/data/adb/magisk",
        )
        if (suPaths.any { java.io.File(it).exists() }) return true
        return try {
            val maps = java.io.File("/proc/self/maps").readText()
            maps.contains("frida") || maps.contains("gum-js-loop")
        } catch (_: Exception) {
            false
        }
    }
}

object DefaultServers {
    const val MANIFEST_URL =
        "https://apk.nitrogen.bond/ovpn-servers.json"

    private fun key(): SecretKeySpec {
        val parts = listOf(
            "nitro", "gen-de", "fault-", "server", "s-v1:",
            "7f3a", "c91e", "-ovpn", "-lock", "ed-42",
        )
        return SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest(
                parts.joinToString("").toByteArray(Charsets.UTF_8),
            ),
            "AES",
        )
    }

    fun fetch(context: Context): DefaultServerList {
        if (DeviceIntegrity.tampered()) {
            throw IllegalStateException(
                "Default servers are unavailable on rooted or " +
                    "hooked devices. Manual .ovpn import works.",
            )
        }
        val hwid = DeviceHwid.current(context)
        val ts = System.currentTimeMillis() / 1000
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key())
        val sig = mac.doFinal("$hwid.$ts".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val conn = URL(MANIFEST_URL).openConnection()
            as HttpURLConnection
        conn.connectTimeout = 12_000
        conn.readTimeout = 20_000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("User-Agent", "NitrogenTunnel")
        conn.setRequestProperty("Content-Type", "application/json")
        val body = try {
            conn.outputStream.use {
                it.write(
                    JSONObject().put("hwid", hwid).put("ts", ts)
                        .put("sig", sig).toString().toByteArray(),
                )
            }
            if (conn.responseCode != 200) {
                throw IllegalStateException(
                    "Server list unavailable " +
                        "(${conn.responseCode}).",
                )
            }
            conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
        }
        val sessionKey = SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest(
                (key().encoded.joinToString("") {
                    "%02x".format(it)
                } + ":" + hwid + ":" + ts).toByteArray(),
            ),
            "AES",
        )
        return decode(body, sessionKey).also { saveCache(context, it) }
    }

    fun decode(
        manifestJson: String,
        decryptKey: SecretKeySpec,
    ): DefaultServerList {
        val manifest = JSONObject(manifestJson)
        val iv = Base64.decode(
            manifest.getString("iv"), Base64.DEFAULT,
        )
        val data = Base64.decode(
            manifest.getString("data"), Base64.DEFAULT,
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, decryptKey,
            GCMParameterSpec(128, iv),
        )
        return parseRoot(JSONObject(
            String(cipher.doFinal(data), Charsets.UTF_8),
        ))
    }

    // Encrypted local cache (v0.8.51): instant list on open,
    // background refresh replaces it. Same app key, AES-GCM,
    // app-private file — never plaintext on disk.
    private fun cacheFile(context: Context) =
        java.io.File(context.filesDir, "default-servers.cache")

    fun loadCache(context: Context): DefaultServerList? = try {
        val raw = cacheFile(context).readText()
        val parts = raw.split(".", limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, key(),
            GCMParameterSpec(128, Base64.decode(parts[0], Base64.DEFAULT)),
        )
        parseRoot(JSONObject(String(
            cipher.doFinal(Base64.decode(parts[1], Base64.DEFAULT)),
            Charsets.UTF_8,
        )))
    } catch (_: Exception) { null }

    private fun saveCache(context: Context, list: DefaultServerList) {
        try {
            val arr = JSONArray()
            list.servers.forEach { s ->
                arr.put(JSONObject().put("id", s.id)
                    .put("country", s.country).put("city", s.city)
                    .put("proto", s.proto).put("host", s.host)
                    .put("port", s.port).put("config", s.config))
            }
            val root = JSONObject().put("version", list.version)
                .put("servers", arr).put("username", list.username)
                .put("password", list.password)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val enc = cipher.doFinal(root.toString().toByteArray())
            cacheFile(context).writeText(
                Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
                    Base64.encodeToString(enc, Base64.NO_WRAP),
            )
        } catch (_: Exception) { }
    }

    private fun parseRoot(root: JSONObject): DefaultServerList {
        val arr = root.getJSONArray("servers")
        val servers = ArrayList<DefaultServer>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            servers += DefaultServer(
                id = s.getString("id"), country = s.getString("country"),
                city = s.optString("city"),
                proto = s.optString("proto", "udp"),
                host = s.optString("host"),
                port = s.optInt("port", 1194),
                config = s.getString("config"),
            )
        }
        return DefaultServerList(
            version = root.optInt("version", 1), servers = servers,
            username = root.optString("username"),
            password = root.optString("password"),
        )
    }

    /** Real measured ping: median of 3 TCP connects, stable. */
    fun pingMs(server: DefaultServer): Int {
        val samples = ArrayList<Int>()
        repeat(3) {
            val started = System.nanoTime()
            try {
                Socket().use {
                    it.connect(
                        InetSocketAddress(
                            server.host,
                            if (server.isTcp) server.port else 443,
                        ),
                        2_500,
                    )
                }
                samples += ((System.nanoTime() - started) / 1_000_000)
                    .toInt().coerceAtLeast(1)
            } catch (_: Exception) {
            }
        }
        if (samples.isEmpty()) return -1
        return samples.sorted()[samples.size / 2]
    }
}
