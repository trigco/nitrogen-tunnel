package com.trigco.nitrogen.data

import android.content.Context
import com.trigco.nitrogen.core.XraySubscription
import com.trigco.nitrogen.core.XraySubscription.RefreshInterval
import com.trigco.nitrogen.core.XraySubscription.Server
import com.trigco.nitrogen.core.XraySubscription.Source
import com.trigco.nitrogen.core.XraySubscription.Subscription
import com.trigco.nitrogen.core.XraySubscription.UserInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
     *
     * [authoritative] false = [panel] came from the on-device
     * cache, which may predate the latest publish: panel subs
     * missing from it are KEPT (previously opening Servers on
     * a pre-publish cache deleted the stored panel sub and its
     * fetched servers, then the fresh payload re-added it at
     * 0 until a full re-fetch — Md's "0, loads after a
     * while"). Only a fresh payload may remove panel subs.
     */
    fun syncPanel(
        panel: List<DefaultXraySubscription>,
        nowMs: Long = System.currentTimeMillis(),
        authoritative: Boolean = true,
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
                        val prev = (old?.servers
                            ?.associateBy { it.id }.orEmpty()) +
                            old?.servers.orEmpty().mapNotNull { o ->
                                XraySubscription
                                    .canonicalIdOfLink(o.link)
                                    ?.let { it to o }
                            }.toMap()
                        // Panel-inline rows dedupe on sync too
                        // (parseBody already does; stored-panel
                        // refresh must never resurrect dupes).
                        XraySubscription
                            .dedupeServers(inline.servers)
                            .map { fresh ->
                            fresh.copy(
                                favourite =
                                    prev[fresh.id]?.favourite
                                        ?: false,
                                pingMs = prev[fresh.id]?.pingMs,
                            )
                        }
                    }
                    // URL changed: keep the old servers visible
                    // until the new fetch lands (lastRefresh=0
                    // forces it due); never flash 0.
                    urlChanged -> old?.servers ?: emptyList()
                    else -> old?.servers ?: emptyList()
                },
                skippedCount = inline?.skipped
                    ?: old?.skippedCount ?: 0,
                icon = entry.icon,
                description = entry.description,
                etag = if (urlChanged) "" else old?.etag.orEmpty(),
                expectedCount = when {
                    inline != null -> XraySubscription
                        .dedupeServers(inline.servers).size
                    entry.linkCount >= 0 -> entry.linkCount
                    else -> old?.expectedCount ?: -1
                },
            )
        }
        val keptPanel = if (authoritative) {
            emptyList()
        } else {
            val freshIds = nextPanel.map { it.id }.toSet()
            current.filter {
                it.source == Source.PANEL && it.id !in freshIds
            }
        }
        val next = userSubs + nextPanel + keptPanel
        save(next)
        return next
    }

    /**
     * Fetch every due/new URL subscription IN PARALLEL (max 4
     * in flight) and persist each as it lands. Called on app
     * launch/foreground and Servers-open so a just-published
     * panel subscription is already populated when the user
     * reaches the Xray tab — previously the first fetch only
     * started after composing that tab. In-flight ids are
     * deduped against the section's own refresh.
     */
    suspend fun refreshDue(
        panel: List<DefaultXraySubscription>,
        authoritative: Boolean,
    ): List<Subscription> {
        val synced = syncPanel(panel, authoritative = authoritative)
        val now = System.currentTimeMillis()
        val due = synced.filter {
            it.url.isNotBlank() &&
                (it.isDue(now) ||
                    (it.servers.isEmpty() &&
                        it.lastRefreshMs == 0L))
        }
        if (due.isEmpty()) return synced
        coroutineScope {
            val gate = Semaphore(4)
            due.map { sub ->
                async(Dispatchers.IO) {
                    gate.withPermit { refreshOne(sub) }
                }
            }.awaitAll()
        }
        return load()
    }

    /** One fetch+merge+persist; no-op if already in flight. */
    fun refreshOne(sub: Subscription): Subscription? {
        synchronized(inFlight) {
            if (!inFlight.add(sub.id)) return null
        }
        try {
            val outcome = XraySubscription.fetch(
                url = sub.url,
                userAgent = sub.userAgent,
                customHeaders = sub.customHeaders,
                etag = sub.etag,
            )
            if (outcome !is XraySubscription.FetchOutcome.Ok) {
                return null
            }
            val result = outcome.result
            // Merge against the CURRENT stored copy, not the
            // snapshot we started from: parallel completions
            // must not overwrite each other.
            synchronized(saveLock) {
                val current = load()
                val base = current.firstOrNull { it.id == sub.id }
                    ?: return null
                val updated = if (result.notModified) {
                    base.copy(
                        lastRefreshMs = System.currentTimeMillis(),
                    )
                } else {
                    XraySubscription.merged(
                        base, result, System.currentTimeMillis(),
                    ).copy(
                        expectedCount = result.servers.size,
                    )
                }
                save(current.map {
                    if (it.id == sub.id) updated else it
                })
                return updated
            }
        } finally {
            synchronized(inFlight) { inFlight.remove(sub.id) }
        }
    }

    companion object {
        private val inFlight = mutableSetOf<String>()
        private val saveLock = Any()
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
                .put("expectedCount", sub.expectedCount)
                .put("icon", sub.icon)
                .put("description", sub.description)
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
                // Collapse duplicates stored before canonical
                // ids (same server, renamed/reordered link).
                servers = XraySubscription.dedupeServers(servers),
                skippedCount = o.optInt("skippedCount"),
                expectedCount = o.optInt("expectedCount", -1),
                icon = o.optString("icon"),
                description = o.optString("description"),
                etag = o.optString("etag"),
            )
        }
    }
}
