package com.trigco.nitrogen.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.Resolvers
import com.trigco.nitrogen.model.ProfileMigration
import com.trigco.nitrogen.model.TunnelProfile
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.profileDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "nitrogen_profile",
)

/**
 * Persists the full [TunnelProfile] (domain, key, resolvers, transport,
 * mode, selected record types) in DataStore Preferences so manual
 * selections survive app restarts instead of reverting to defaults.
 */
class ProfileStore(context: Context) {
    private val dataStore = context.applicationContext.profileDataStore

    private object Keys {
        val name = stringPreferencesKey("name")
        val domain = stringPreferencesKey("domain")
        val publicKey = stringPreferencesKey("public_key")
        val resolver = stringPreferencesKey("resolver")
        val resolversJson = stringPreferencesKey("resolvers_json")
        val selectedResolvers = stringSetPreferencesKey("selected_resolvers")
        // Comma-joined (not a set) so the user's selection order is kept.
        val recordTypes = stringPreferencesKey("record_types")
        val favoriteRecordTypes = stringPreferencesKey("favorite_record_types")
        val transport = stringPreferencesKey("transport")
        val mode = stringPreferencesKey("mode")
        val mtu = intPreferencesKey("mtu")
        // Absent on pre-locked installs -> defaults false (migration-safe).
        val locked = booleanPreferencesKey("locked")
        val note = stringPreferencesKey("note")
        val expiresAt = longPreferencesKey("expires_at")
        val serverProfileId = stringPreferencesKey("server_profile_id")
        val boundHwid = stringPreferencesKey("bound_hwid")
        // v0.8.15 no-default-profile provenance. Absent on older
        // installs -> false, which is exactly what lets the factory
        // migration recognise an untouched prefilled profile.
        val profileSet = booleanPreferencesKey("profile_set")
        val profileCustomized = booleanPreferencesKey("profile_customized")
    }

    /** Returns the saved profile, or null when nothing was saved yet. */
    suspend fun load(): TunnelProfile? {
        val prefs = dataStore.data.first()
        if (prefs[Keys.domain] == null && prefs[Keys.recordTypes] == null) return null
        val defaults = TunnelProfile()
        // Migrate on load: untouched factory defaults become the
        // empty state; any real profile is preserved (see
        // ProfileMigration). The ViewModel re-persists the result,
        // so cleared factory values also leave storage.
        return ProfileMigration.migrate(TunnelProfile(
            name = prefs[Keys.name] ?: defaults.name,
            domain = prefs[Keys.domain] ?: defaults.domain,
            publicKey = prefs[Keys.publicKey] ?: defaults.publicKey,
            resolver = prefs[Keys.resolver] ?: defaults.resolver,
            resolvers = Resolvers.mergeBuiltIns(
                decodeResolvers(prefs[Keys.resolversJson])
                    ?: defaults.resolvers,
            ),
            selectedResolvers = prefs[Keys.selectedResolvers] ?: defaults.selectedResolvers,
            transport = enumOrDefault(prefs[Keys.transport], defaults.transport),
            mode = enumOrDefault(prefs[Keys.mode], defaults.mode),
            recordTypes = decodeTypeSet(prefs[Keys.recordTypes])
                ?: defaults.recordTypes,
            favoriteRecordTypes = decodeTypeSet(prefs[Keys.favoriteRecordTypes])
                ?: defaults.favoriteRecordTypes,
            mtu = prefs[Keys.mtu] ?: defaults.mtu,
            locked = prefs[Keys.locked] ?: false,
            note = prefs[Keys.note] ?: "",
            expiresAtEpochMs = prefs[Keys.expiresAt] ?: 0L,
            serverProfileId = prefs[Keys.serverProfileId] ?: "",
            boundHwid = prefs[Keys.boundHwid] ?: "",
            profileSet = prefs[Keys.profileSet] ?: false,
            profileCustomized = prefs[Keys.profileCustomized] ?: false,
        ))
    }

    suspend fun save(profile: TunnelProfile) {
        dataStore.edit { prefs ->
            prefs[Keys.name] = profile.name
            prefs[Keys.domain] = profile.domain
            prefs[Keys.publicKey] = profile.publicKey
            prefs[Keys.resolver] = profile.resolver
            prefs[Keys.resolversJson] = encodeResolvers(profile.resolvers)
            prefs[Keys.selectedResolvers] = profile.selectedResolvers
            prefs[Keys.recordTypes] = profile.recordTypes.joinToString(",")
            prefs[Keys.favoriteRecordTypes] = profile.favoriteRecordTypes.joinToString(",")
            prefs[Keys.transport] = profile.transport.name
            prefs[Keys.mode] = profile.mode.name
            prefs[Keys.mtu] = profile.mtu
            prefs[Keys.locked] = profile.locked
            prefs[Keys.note] = profile.note
            prefs[Keys.expiresAt] = profile.expiresAtEpochMs
            prefs[Keys.serverProfileId] = profile.serverProfileId
            prefs[Keys.boundHwid] = profile.boundHwid
            prefs[Keys.profileSet] = profile.profileSet
            prefs[Keys.profileCustomized] = profile.profileCustomized
        }
    }

    private fun decodeTypeSet(raw: String?): Set<String>? =
        raw?.split(",")
            ?.map { it.trim().uppercase() }
            ?.filter { it.isNotEmpty() }
            ?.toCollection(LinkedHashSet())

    private fun encodeResolvers(resolvers: List<ResolverEntry>): String {
        val array = JSONArray()
        for (entry in resolvers) {
            array.put(
                JSONObject()
                    .put("name", entry.name)
                    .put("address", entry.address)
                    .put("custom", entry.custom)
                    .put("group", entry.group),
            )
        }
        return array.toString()
    }

    private fun decodeResolvers(json: String?): List<ResolverEntry>? {
        if (json.isNullOrBlank()) return null
        return try {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        ResolverEntry(
                            name = obj.optString("name"),
                            address = obj.optString("address"),
                            custom = obj.optBoolean("custom", false),
                            group = obj.optString("group"),
                        ),
                    )
                }
            }.filter { it.address.isNotBlank() }.ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default
}
