package com.trigco.nitrogen.data

import android.content.Context
import com.trigco.nitrogen.core.XraySubscription
import com.trigco.nitrogen.core.XraySubscription.RefreshInterval
import com.trigco.nitrogen.core.XraySubscription.Server
import com.trigco.nitrogen.core.XraySubscription.Source
import com.trigco.nitrogen.core.XraySubscription.Subscription
import com.trigco.nitrogen.core.XraySubscription.UserInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * At-rest store for Xray subscriptions. The whole JSON (URLs
 * with tokens, custom headers, server share links) is
 * AES-256-GCM encrypted with the Android Keystore key via
 * [CredentialCipher] before it touches SharedPreferences —
 * same protection as profile secrets. Nothing here logs; a
 * decrypt failure (key invalidated) yields an empty list so
 * the user re-adds rather than the app crashing.
 */
class XraySubscriptionStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): List<Subscription> {
        val raw = prefs.getString(KEY, "").orEmpty()
        // Fail closed: a non-encrypted blob (downgrade/tamper)
        // is never parsed as plaintext subscriptions.
        if (!raw.startsWith(CredentialCipher.PREFIX)) {
            return emptyList()
        }
        val plain = CredentialCipher.decrypt(raw)
        if (plain.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(plain)
            List(arr.length()) { i -> decode(arr.getJSONObject(i)) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(subscriptions: List<Subscription>) {
        val arr = JSONArray()
        subscriptions.forEach { arr.put(encode(it)) }
        prefs.edit()
            .putString(KEY, CredentialCipher.encrypt(arr.toString()))
            .apply()
    }

    fun upsert(subscription: Subscription): List<Subscription> {
        val next = load().toMutableList()
        val index = next.indexOfFirst { it.id == subscription.id }
        if (index >= 0) next[index] = subscription
        else next += subscription
        save(next)
        return next
    }

    fun remove(id: String): List<Subscription> {
        val next = load().filterNot { it.id == id }
        save(next)
        return next
    }

    /**
     * Reconcile panel-pushed subscriptions with the store:
     * panel entries are locked, removed when the panel stops
     * publishing them, and keep fetched servers/favourites/
     * pings while their URL is unchanged. Inline-link panel
     * entries re-parse on every sync (panel refresh = update).
     * User subscriptions are untouched.
     */
    fun syncPanel(
        panel: List<DefaultXraySubscription>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Subscription> {
        val current = load()
        val userSubs = current.filter { it.source == Source.USER }
        val oldPanel = current.filter { it.source == Source.PANEL }
            .associateBy { it.id }
        val nextPanel = panel.map { entry ->
            val id = "panel:${entry.id}"
            val old = oldPanel[id]
            val inline = if (entry.links.isNotEmpty()) {
                XraySubscription.parseBody(
                    entry.links.joinToString("\n"),
                )
            } else {
                null
            }
            val urlChanged = old != null && old.url != entry.url
            Subscription(
                id = id,
                name = entry.name,
                source = Source.PANEL,
                locked = true,
                url = entry.url,
                userAgent = entry.userAgent,
                customHeaders = entry.customHeaders,
                interval = RefreshInterval.fromHours(
                    entry.updateIntervalHours,
                ),
                lastRefreshMs = when {
                    inline != null -> nowMs
                    urlChanged -> 0L
                    else -> old?.lastRefreshMs ?: 0L
                },
                userInfo = old?.userInfo ?: UserInfo(),
                servers = when {
                    inline != null -> {
                        val prev = old?.servers
                            ?.associateBy { it.id }.orEmpty()
                        inline.servers.map { fresh ->
                            fresh.copy(
                                favourite =
                                    prev[fresh.id]?.favourite
                                        ?: false,
                                pingMs = prev[fresh.id]?.pingMs,
                            )
                        }
                    }
                    urlChanged -> emptyList()
                    else -> old?.servers ?: emptyList()
                },
                skippedCount = inline?.skipped
                    ?: old?.skippedCount ?: 0,
                icon = entry.icon,
                etag = if (urlChanged) "" else old?.etag.orEmpty(),
            )
        }
        val next = userSubs + nextPanel
        save(next)
        return next
    }

    companion object {
        private const val PREFS = "xray-subscriptions"
        private const val KEY = "subscriptions-v1"

        fun newUserId(): String = "user:${UUID.randomUUID()}"

        internal fun encode(sub: Subscription): JSONObject =
            JSONObject()
                .put("id", sub.id)
                .put("name", sub.name)
                .put("source", sub.source.name)
                .put("locked", sub.locked)
                .put("url", sub.url)
                .put("userAgent", sub.userAgent)
                .put("customHeaders", sub.customHeaders)
                .put("intervalHours", sub.interval.hours)
                .put("lastRefreshMs", sub.lastRefreshMs)
                .put("skippedCount", sub.skippedCount)
                .put("icon", sub.icon)
                .put("etag", sub.etag)
                .put(
                    "userInfo",
                    JSONObject()
                        .put("upload", sub.userInfo.uploadBytes)
                        .put("download", sub.userInfo.downloadBytes)
                        .put("total", sub.userInfo.totalBytes)
                        .put("expire", sub.userInfo.expireEpochSec)
                        .put("title", sub.userInfo.title)
                        .put(
                            "updateIntervalHours",
                            sub.userInfo.updateIntervalHours,
                        ),
                )
                .put(
                    "servers",
                    JSONArray().also { ja ->
                        sub.servers.forEach { server ->
                            ja.put(
                                JSONObject()
                                    .put("id", server.id)
                                    .put("name", server.name)
                                    .put("protocol", server.protocol)
                                    .put("host", server.host)
                                    .put("port", server.port)
                                    .put("link", server.link)
                                    .put("favourite", server.favourite)
                                    .put(
                                        "pingMs",
                                        server.pingMs
                                            ?: JSONObject.NULL,
                                    ),
                            )
                        }
                    },
                )

        internal fun decode(o: JSONObject): Subscription {
            val info = o.optJSONObject("userInfo")
            val serversArr = o.optJSONArray("servers")
            val servers = if (serversArr == null) {
                emptyList()
            } else {
                List(serversArr.length()) { i ->
                    val s = serversArr.getJSONObject(i)
                    Server(
                        id = s.optString("id"),
                        name = s.optString("name"),
                        protocol = s.optString("protocol"),
                        host = s.optString("host"),
                        port = s.optInt("port"),
                        link = s.optString("link"),
                        favourite = s.optBoolean("favourite"),
                        pingMs = if (s.isNull("pingMs")) {
                            null
                        } else {
                            s.optInt("pingMs")
                        },
                    )
                }
            }
            return Subscription(
                id = o.optString("id"),
                name = o.optString("name"),
                source = try {
                    Source.valueOf(o.optString("source"))
                } catch (_: Exception) {
                    Source.USER
                },
                locked = o.optBoolean("locked"),
                url = o.optString("url"),
                userAgent = o.optString("userAgent"),
                customHeaders = o.optString("customHeaders"),
                interval = RefreshInterval.fromHours(
                    o.optLong("intervalHours", 24),
                ),
                lastRefreshMs = o.optLong("lastRefreshMs"),
                userInfo = UserInfo(
                    uploadBytes = info?.optLong("upload") ?: 0,
                    downloadBytes = info?.optLong("download") ?: 0,
                    totalBytes = info?.optLong("total") ?: 0,
                    expireEpochSec = info?.optLong("expire") ?: 0,
                    title = info?.optString("title").orEmpty(),
                    updateIntervalHours =
                        info?.optLong("updateIntervalHours") ?: 0,
                ),
                servers = servers,
                skippedCount = o.optInt("skippedCount"),
                icon = o.optString("icon"),
                etag = o.optString("etag"),
            )
        }
    }
}
