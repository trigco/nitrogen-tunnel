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
import com.trigco.nitrogen.model.ProfileLibrary
import com.trigco.nitrogen.model.ProfileMigration
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.ProfileIcons
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.unknownModeError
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
        val bufferSizeKb = intPreferencesKey("buffer_size_kb")
        val dnsWorkers = intPreferencesKey("dns_workers")
        val smartTransport = booleanPreferencesKey("smart_transport")
        val quicTransport = booleanPreferencesKey("quic_transport")
        val smartRecord = stringPreferencesKey("smart_record")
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
        // v0.8.24 multiple profiles: JSON library + active id.
        // Legacy single keys stay mirrored for the active profile.
        val libraryJson = stringPreferencesKey("profiles_json")
        val activeProfileId = stringPreferencesKey("active_profile_id")
        val ovpnJson = stringPreferencesKey("ovpn_json")
    }

    /** Returns the saved profile, or null when nothing was saved yet. */
    suspend fun load(): TunnelProfile? {
        loadLibrary().active?.let { return it }
        val prefs = dataStore.data.first()
        if (prefs[Keys.domain] == null && prefs[Keys.recordTypes] == null) return null
        val defaults = TunnelProfile()
        // Migrate on load: untouched factory defaults become the
        // empty state; any real profile is preserved (see
        // ProfileMigration). The ViewModel re-persists the result,
        // so cleared factory values also leave storage.
        return ProfileMigration.migrate(TunnelProfile(
            name = prefs[Keys.name] ?: defaults.name,
            domain = CredentialCipher.decrypt(prefs[Keys.domain] ?: defaults.domain),
            publicKey = CredentialCipher.decrypt(prefs[Keys.publicKey] ?: defaults.publicKey),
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
            bufferSizeKb = prefs[Keys.bufferSizeKb] ?: 0,
            dnsWorkers = prefs[Keys.dnsWorkers] ?: 0,
            smartTransport = prefs[Keys.smartTransport] ?: false,
            quicTransport = prefs[Keys.quicTransport] ?: false,
            smartRecord = prefs[Keys.smartRecord] ?: "TXT",
            locked = prefs[Keys.locked] ?: false,
            note = prefs[Keys.note] ?: "",
            expiresAtEpochMs = prefs[Keys.expiresAt] ?: 0L,
            serverProfileId = prefs[Keys.serverProfileId] ?: "",
            boundHwid = CredentialCipher.decrypt(prefs[Keys.boundHwid] ?: ""),
            profileSet = prefs[Keys.profileSet] ?: false,
            profileCustomized = prefs[Keys.profileCustomized] ?: false,
            // Unknown legacy transport/mode: mark unusable,
            // never downgrade to UDP/VPN (see unknownModeError).
            configError = unknownModeError(
                "", "", "", prefs[Keys.transport] ?: "",
                prefs[Keys.mode] ?: "", "",
            ),
        ))?.let { base ->
            // Legacy mirror carries the full profile JSON (OVPN fields
            // included); prefer it when present.
            val raw = prefs[Keys.ovpnJson]
            if (raw.isNullOrBlank()) base else try {
                decodeProfile(JSONObject(raw))
            } catch (_: Exception) {
                base
            }
        }
    }

    suspend fun save(profile: TunnelProfile) {
        val library = loadLibrary()
        if (library.profiles.isNotEmpty()) {
            saveLibrary(library.updateActive(profile))
        } else {
            saveLegacy(profile)
        }
    }

    private suspend fun saveLegacy(profile: TunnelProfile) {
        dataStore.edit { prefs ->
            prefs[Keys.name] = profile.name
            prefs[Keys.domain] = CredentialCipher.encrypt(profile.domain)
            prefs[Keys.publicKey] = CredentialCipher.encrypt(profile.publicKey)
            prefs[Keys.resolver] = profile.resolver
            prefs[Keys.resolversJson] = encodeResolvers(profile.resolvers)
            prefs[Keys.selectedResolvers] = profile.selectedResolvers
            prefs[Keys.recordTypes] = profile.recordTypes.joinToString(",")
            prefs[Keys.favoriteRecordTypes] = profile.favoriteRecordTypes.joinToString(",")
            prefs[Keys.transport] = profile.transport.name
            prefs[Keys.mode] = profile.mode.name
            prefs[Keys.mtu] = profile.mtu
            prefs[Keys.bufferSizeKb] = profile.bufferSizeKb
            prefs[Keys.dnsWorkers] = profile.dnsWorkers
            prefs[Keys.smartTransport] = profile.smartTransport
            prefs[Keys.quicTransport] = profile.quicTransport
            prefs[Keys.smartRecord] = profile.smartRecord
            prefs[Keys.locked] = profile.locked
            prefs[Keys.note] = profile.note
            prefs[Keys.expiresAt] = profile.expiresAtEpochMs
            prefs[Keys.serverProfileId] = profile.serverProfileId
            prefs[Keys.boundHwid] = CredentialCipher.encrypt(profile.boundHwid)
            prefs[Keys.profileSet] = profile.profileSet
            prefs[Keys.profileCustomized] = profile.profileCustomized
            prefs[Keys.ovpnJson] = encodeProfile(profile).toString()
        }
    }


    /** Library, migrating the legacy single profile on first read. */
    suspend fun loadLibrary(): ProfileLibrary {
        val prefs = dataStore.data.first()
        val json = prefs[Keys.libraryJson]
        if (!json.isNullOrBlank()) {
            val parsed = decodeLibrary(json, prefs[Keys.activeProfileId] ?: "")
            if (parsed != null) return parsed.withIds()
        }
        // Migration: current single profile becomes first entry.
        val single = loadLegacy(prefs)
        return ProfileLibrary.fromSingle(single)
    }

    suspend fun saveLibrary(library: ProfileLibrary) {
        val fixed = library.withIds()
        dataStore.edit { prefs ->
            prefs[Keys.libraryJson] = encodeLibrary(fixed)
            prefs[Keys.activeProfileId] = fixed.activeId
        }
        // Mirror active into legacy keys (tile/controller fallback).
        fixed.active?.let { saveLegacy(it) }
    }

    private suspend fun loadLegacy(prefs: Preferences): TunnelProfile? {
        if (prefs[Keys.domain] == null && prefs[Keys.recordTypes] == null) return null
        val defaults = TunnelProfile()
        return ProfileMigration.migrate(TunnelProfile(
            name = prefs[Keys.name] ?: defaults.name,
            domain = CredentialCipher.decrypt(prefs[Keys.domain] ?: defaults.domain),
            publicKey = CredentialCipher.decrypt(prefs[Keys.publicKey] ?: defaults.publicKey),
            resolver = prefs[Keys.resolver] ?: defaults.resolver,
            resolvers = Resolvers.mergeBuiltIns(
                decodeResolvers(prefs[Keys.resolversJson]) ?: defaults.resolvers,
            ),
            selectedResolvers = prefs[Keys.selectedResolvers] ?: defaults.selectedResolvers,
            transport = enumOrDefault(prefs[Keys.transport], defaults.transport),
            mode = enumOrDefault(prefs[Keys.mode], defaults.mode),
            recordTypes = decodeTypeSet(prefs[Keys.recordTypes]) ?: defaults.recordTypes,
            favoriteRecordTypes = decodeTypeSet(prefs[Keys.favoriteRecordTypes])
                ?: defaults.favoriteRecordTypes,
            mtu = prefs[Keys.mtu] ?: defaults.mtu,
            bufferSizeKb = prefs[Keys.bufferSizeKb] ?: 0,
            dnsWorkers = prefs[Keys.dnsWorkers] ?: 0,
            smartTransport = prefs[Keys.smartTransport] ?: false,
            quicTransport = prefs[Keys.quicTransport] ?: false,
            smartRecord = prefs[Keys.smartRecord] ?: "TXT",
            locked = prefs[Keys.locked] ?: false,
            note = prefs[Keys.note] ?: "",
            expiresAtEpochMs = prefs[Keys.expiresAt] ?: 0L,
            serverProfileId = prefs[Keys.serverProfileId] ?: "",
            boundHwid = CredentialCipher.decrypt(prefs[Keys.boundHwid] ?: ""),
            profileSet = prefs[Keys.profileSet] ?: false,
            profileCustomized = prefs[Keys.profileCustomized] ?: false,
            // Unknown legacy transport/mode: mark unusable,
            // never downgrade to UDP/VPN (see unknownModeError).
            configError = unknownModeError(
                "", "", "", prefs[Keys.transport] ?: "",
                prefs[Keys.mode] ?: "", "",
            ),
        ))?.let { base ->
            // Legacy mirror carries the full profile JSON (OVPN fields
            // included); prefer it when present.
            val raw = prefs[Keys.ovpnJson]
            if (raw.isNullOrBlank()) base else try {
                decodeProfile(JSONObject(raw))
            } catch (_: Exception) {
                base
            }
        }
    }

    /** Full-profile JSON (secrets encrypted) for service handoff. */
    fun encodeProfileJson(profile: TunnelProfile): String =
        encodeProfile(profile).toString()

    fun decodeProfileJson(json: String): TunnelProfile? = try {
        decodeProfile(JSONObject(json))
    } catch (_: Exception) {
        null
    }

    private fun encodeLibrary(library: ProfileLibrary): String {
        val array = JSONArray()
        for (profile in library.profiles) array.put(encodeProfile(profile))
        return array.toString()
    }

    private fun encodeProfile(profile: TunnelProfile): JSONObject =
        JSONObject()
            .put("id", profile.id)
            .put("name", profile.name)
            .put("domain", CredentialCipher.encrypt(profile.domain))
            .put("publicKey", CredentialCipher.encrypt(profile.publicKey))
            .put("profileSet", profile.profileSet)
            .put("profileCustomized", profile.profileCustomized)
            .put("resolver", profile.resolver)
            .put("resolvers", JSONArray(encodeResolvers(profile.resolvers)))
            .put("selectedResolvers", JSONArray(profile.selectedResolvers.toList()))
            .put("transport", profile.transport.name)
            .put("mode", profile.mode.name)
            .put("recordTypes", JSONArray(profile.recordTypes.toList()))
            .put("favoriteRecordTypes", JSONArray(profile.favoriteRecordTypes.toList()))
            .put("mtu", profile.mtu)
            .put("bufferSizeKb", profile.bufferSizeKb)
            .put("dnsWorkers", profile.dnsWorkers)
            .put("smartTransport", profile.smartTransport)
            .put("quicTransport", profile.quicTransport)
            .put("smartRecord", profile.smartRecord)
            .put("locked", profile.locked)
            .put("note", profile.note)
            .put("expiresAt", profile.expiresAtEpochMs)
            .put("serverProfileId", profile.serverProfileId)
            .put("boundHwid", CredentialCipher.encrypt(profile.boundHwid))
            .put("icon", ProfileIcons.sanitize(profile.icon))
            .put("profileType", profile.profileType.name)
            .put("ovpnConfig", CredentialCipher.encrypt(profile.ovpnConfig))
            .put("ovpnMode", profile.ovpnMode.name)
            .put("ovpnProxyHost", CredentialCipher.encrypt(profile.ovpnProxyHost))
            .put("ovpnProxyPort", profile.ovpnProxyPort)
            .put("ovpnProxyUsername", CredentialCipher.encrypt(profile.ovpnProxyUsername))
            .put("ovpnProxyPassword", CredentialCipher.encrypt(profile.ovpnProxyPassword))
            .put("ovpnPayload", CredentialCipher.encrypt(profile.ovpnPayload))
            .put("ovpnSni", CredentialCipher.encrypt(profile.ovpnSni))
            .put("ovpnUsername", CredentialCipher.encrypt(profile.ovpnUsername))
            .put("ovpnPassword", CredentialCipher.encrypt(profile.ovpnPassword))
            .put("ovpnAltUsername", CredentialCipher.encrypt(profile.ovpnAltUsername))
            .put(
                "ovpnAltPassword",
                CredentialCipher.encrypt(profile.ovpnAltPassword),
            )
            .put("ovpnAlt2Username", CredentialCipher.encrypt(profile.ovpnAlt2Username))
            .put("ovpnAlt2Password", CredentialCipher.encrypt(profile.ovpnAlt2Password))
            .put("ovpnAlt3Username", CredentialCipher.encrypt(profile.ovpnAlt3Username))
            .put("ovpnAlt3Password", CredentialCipher.encrypt(profile.ovpnAlt3Password))
            .put(
                "ovpnKeyPassword",
                CredentialCipher.encrypt(profile.ovpnKeyPassword),
            )
            .put(
                "ovpnKeyPassphrase",
                CredentialCipher.encrypt(profile.ovpnKeyPassphrase),
            )
            .put("ovpnSaveCredentials", profile.ovpnSaveCredentials)
            .put("ovpnDnsOverride", profile.ovpnDnsOverride)
            .put("ovpnMtu", profile.ovpnMtu)
            .put("sshMode", profile.sshMode.name)
            .put("sshHost", CredentialCipher.encrypt(profile.sshHost))
            .put("sshPort", profile.sshPort)
            .put("sshUsername", CredentialCipher.encrypt(profile.sshUsername))
            .put("sshPassword", CredentialCipher.encrypt(profile.sshPassword))
            .put("sshPrivateKey", CredentialCipher.encrypt(profile.sshPrivateKey))
            .put("sshKeyPassphrase", CredentialCipher.encrypt(profile.sshKeyPassphrase))
            .put("sshHostKeyFingerprint", profile.sshHostKeyFingerprint)
            .put("sshProxyHost", CredentialCipher.encrypt(profile.sshProxyHost))
            .put("sshProxyPort", profile.sshProxyPort)
            .put("sshProxyUsername", CredentialCipher.encrypt(profile.sshProxyUsername))
            .put("sshProxyPassword", CredentialCipher.encrypt(profile.sshProxyPassword))
            .put(
                "sshSocks4UserId",
                CredentialCipher.encrypt(profile.sshSocks4UserId),
            )
            .put("configError", profile.configError)
            .put("sshPayload", CredentialCipher.encrypt(profile.sshPayload))
            .put("sshSni", CredentialCipher.encrypt(profile.sshSni))
            .put("sshWsHost", CredentialCipher.encrypt(profile.sshWsHost))
            .put("sshWsPath", profile.sshWsPath)
            .put("sshDnsDomain", CredentialCipher.encrypt(profile.sshDnsDomain))
            .put("sshDnsPublicKey", CredentialCipher.encrypt(profile.sshDnsPublicKey))
            .put("sshDnsResolver", profile.sshDnsResolver)
            .put("sshDnsTransport", profile.sshDnsTransport.name)
            .put("sshUdpgwPort", profile.sshUdpgwPort)
            .put("sshConnections", profile.sshConnections)
            .put("xrayConfig", CredentialCipher.encrypt(profile.xrayConfig))
            .put("xrayCombo", profile.xrayCombo)
            .put("xrayProxyHost", CredentialCipher.encrypt(profile.xrayProxyHost))
            .put("xrayProxyPort", profile.xrayProxyPort)
            .put("xrayProxyUsername", CredentialCipher.encrypt(profile.xrayProxyUsername))
            .put("xrayProxyPassword", CredentialCipher.encrypt(profile.xrayProxyPassword))
            .put("xrayProxyTls", profile.xrayProxyTls)
            .put("xrayPayload", CredentialCipher.encrypt(profile.xrayPayload))
            .put("xrayExpectStatus", profile.xrayExpectStatus)
            .put("xrayOverDns", profile.xrayOverDns)
            .put("xrayDnsEngine", profile.xrayDnsEngine)
            .put("xrayDnsUpstream", profile.xrayDnsUpstream)
            .put(
                "xrayDnsSshUsername",
                CredentialCipher.encrypt(profile.xrayDnsSshUsername),
            )
            .put(
                "xrayDnsSshPassword",
                CredentialCipher.encrypt(profile.xrayDnsSshPassword),
            )
            .put(
                "xrayDnsSshHostKeyFingerprint",
                profile.xrayDnsSshHostKeyFingerprint,
            )
            .put(
                "xrayDnsDomain",
                CredentialCipher.encrypt(profile.xrayDnsDomain),
            )
            .put(
                "xrayDnsPublicKey",
                CredentialCipher.encrypt(profile.xrayDnsPublicKey),
            )
            .put("xrayDnsResolver", profile.xrayDnsResolver)
            .put("xrayDnsTransport", profile.xrayDnsTransport)
            .put("xrayDnsRecord", profile.xrayDnsRecord)
            .put("xraySni", CredentialCipher.encrypt(profile.xraySni))
            .put("xrayWsHost", CredentialCipher.encrypt(profile.xrayWsHost))
            .put("xrayWsPath", profile.xrayWsPath)
            .put("xrayPinnedPeerCertSha256", profile.xrayPinnedPeerCertSha256)
            .put("xrayVerifyPeerCertByName", profile.xrayVerifyPeerCertByName)
            .put("xrayDnsOverride", profile.xrayDnsOverride)
            .put("xrayMtu", profile.xrayMtu)
            .put("wgConfig", CredentialCipher.encrypt(profile.wgConfig))
            .put("wgDnsOverride", profile.wgDnsOverride)
            .put("wgMtu", profile.wgMtu)

    private fun decodeLibrary(json: String, activeId: String): ProfileLibrary? =
        try {
            val array = JSONArray(json)
            val profiles = buildList {
                for (i in 0 until array.length()) {
                    add(decodeProfile(array.getJSONObject(i)))
                }
            }
            ProfileLibrary(profiles, activeId)
        } catch (_: Exception) {
            null
        }

    private fun decodeProfile(obj: JSONObject): TunnelProfile {
        fun stringSet(key: String): Set<String> {
            val array = obj.optJSONArray(key) ?: return emptySet()
            return buildSet {
                for (i in 0 until array.length()) add(array.optString(i))
            }.filter { it.isNotBlank() }.toCollection(LinkedHashSet())
        }
        val defaults = TunnelProfile()
        // Unknown stored mode/transport/type: keep the
        // profile but mark it unusable (configError) rather
        // than downgrading to DIRECT/UDP/DNS. A previously
        // recorded configError also persists until an edit
        // picks a known mode. Invalid fingerprint pin too.
        val storedError = obj.optString("configError")
        val modeError = unknownModeError(
            obj.optString("profileType"),
            obj.optString("sshMode"),
            obj.optString("ovpnMode"),
            obj.optString("transport"),
            obj.optString("mode"),
            obj.optString("sshDnsTransport"),
        )
        val fingerprintError =
            if (obj.optString("profileType")
                    .equals("SSH", ignoreCase = true) &&
                !com.trigco.nitrogen.core.SshConfig
                    .isValidFingerprint(
                        obj.optString("sshHostKeyFingerprint"),
                    )
            ) {
                "invalid-fingerprint"
            } else {
                ""
            }
        return TunnelProfile(
            id = obj.optString("id"),
            name = obj.optString("name", defaults.name),
            domain = CredentialCipher.decrypt(obj.optString("domain")),
            publicKey = CredentialCipher.decrypt(obj.optString("publicKey")),
            profileSet = obj.optBoolean("profileSet", true),
            profileCustomized = obj.optBoolean("profileCustomized", true),
            resolver = obj.optString("resolver", defaults.resolver),
            resolvers = Resolvers.mergeBuiltIns(
                decodeResolvers(obj.optJSONArray("resolvers")?.toString())
                    ?: defaults.resolvers,
            ),
            selectedResolvers = stringSet("selectedResolvers")
                .ifEmpty { defaults.selectedResolvers },
            transport = enumOrDefault(obj.optString("transport"), Transport.UDP),
            mode = enumOrDefault(obj.optString("mode"), TunnelMode.VPN),
            recordTypes = stringSet("recordTypes").ifEmpty { defaults.recordTypes },
            favoriteRecordTypes = stringSet("favoriteRecordTypes"),
            mtu = obj.optInt("mtu", defaults.mtu),
            bufferSizeKb = obj.optInt("bufferSizeKb", 0),
            dnsWorkers = obj.optInt("dnsWorkers", 0).let { if (it in listOf(0,100,200,300,500)) it else 0 },
            smartTransport = obj.optBoolean("smartTransport", false),
            quicTransport = obj.optBoolean("quicTransport", false),
            smartRecord = obj.optString("smartRecord", "TXT"),
            locked = obj.optBoolean("locked", false),
            note = obj.optString("note"),
            expiresAtEpochMs = obj.optLong("expiresAt", 0L),
            serverProfileId = obj.optString("serverProfileId"),
            boundHwid = CredentialCipher.decrypt(obj.optString("boundHwid")),
            icon = ProfileIcons.sanitize(obj.optString("icon")),
            profileType = enumOrDefault(
                obj.optString("profileType"), ProfileType.DNS,
            ),
            ovpnConfig = CredentialCipher.decrypt(obj.optString("ovpnConfig")),
            ovpnMode = enumOrDefault(
                obj.optString("ovpnMode"), OvpnMode.DIRECT,
            ),
            ovpnProxyHost = CredentialCipher.decrypt(obj.optString("ovpnProxyHost")),
            ovpnProxyPort = obj.optInt("ovpnProxyPort", 0),
            ovpnProxyUsername = CredentialCipher.decrypt(obj.optString("ovpnProxyUsername")),
            ovpnProxyPassword = CredentialCipher.decrypt(obj.optString("ovpnProxyPassword")),
            ovpnPayload = CredentialCipher.decrypt(obj.optString("ovpnPayload")),
            ovpnSni = CredentialCipher.decrypt(obj.optString("ovpnSni")),
            ovpnUsername = CredentialCipher.decrypt(obj.optString("ovpnUsername")),
            ovpnPassword = CredentialCipher.decrypt(obj.optString("ovpnPassword")),
            ovpnAltUsername = CredentialCipher.decrypt(obj.optString("ovpnAltUsername")),
            ovpnAltPassword = CredentialCipher.decrypt(
                obj.optString("ovpnAltPassword"),
            ),
            ovpnAlt2Username = CredentialCipher.decrypt(obj.optString("ovpnAlt2Username")),
            ovpnAlt2Password = CredentialCipher.decrypt(obj.optString("ovpnAlt2Password")),
            ovpnAlt3Username = CredentialCipher.decrypt(obj.optString("ovpnAlt3Username")),
            ovpnAlt3Password = CredentialCipher.decrypt(obj.optString("ovpnAlt3Password")),
            ovpnKeyPassword = CredentialCipher.decrypt(
                obj.optString("ovpnKeyPassword"),
            ).ifBlank {
                CredentialCipher.decrypt(
                    obj.optString("ovpnKeyPassphrase"),
                )
            },
            ovpnKeyPassphrase = CredentialCipher.decrypt(
                obj.optString("ovpnKeyPassphrase"),
            ).ifBlank {
                CredentialCipher.decrypt(
                    obj.optString("ovpnKeyPassword"),
                )
            },
            // Absent on old profiles: saving was the only choice.
            ovpnSaveCredentials = obj.optBoolean(
                "ovpnSaveCredentials", true,
            ),
            ovpnDnsOverride = obj.optString("ovpnDnsOverride"),
            ovpnMtu = obj.optInt("ovpnMtu", 0),
            sshMode = enumOrDefault(
                obj.optString("sshMode"), SshMode.DIRECT,
            ),
            sshHost = CredentialCipher.decrypt(obj.optString("sshHost")),
            sshPort = obj.optInt("sshPort", 22).coerceIn(1, 65535),
            sshUsername = CredentialCipher.decrypt(obj.optString("sshUsername")),
            sshPassword = CredentialCipher.decrypt(obj.optString("sshPassword")),
            sshPrivateKey = CredentialCipher.decrypt(obj.optString("sshPrivateKey")),
            sshKeyPassphrase = CredentialCipher.decrypt(obj.optString("sshKeyPassphrase")),
            sshHostKeyFingerprint = com.trigco.nitrogen.core
                .SshConfig.normalizeFingerprint(
                    obj.optString("sshHostKeyFingerprint"),
                ),
            sshProxyHost = CredentialCipher.decrypt(obj.optString("sshProxyHost")),
            sshProxyPort = obj.optInt("sshProxyPort", 0),
            sshProxyUsername = CredentialCipher.decrypt(obj.optString("sshProxyUsername")),
            sshProxyPassword = CredentialCipher.decrypt(obj.optString("sshProxyPassword")),
            sshPayload = CredentialCipher.decrypt(obj.optString("sshPayload")),
            sshSni = CredentialCipher.decrypt(obj.optString("sshSni")),
            sshWsHost = CredentialCipher.decrypt(obj.optString("sshWsHost")),
            sshWsPath = obj.optString("sshWsPath"),
            sshDnsDomain = CredentialCipher.decrypt(obj.optString("sshDnsDomain")),
            sshDnsPublicKey = CredentialCipher.decrypt(obj.optString("sshDnsPublicKey")),
            sshDnsResolver = obj.optString("sshDnsResolver"),
            sshDnsTransport = com.trigco.nitrogen.core.SshConfig
                .parseDnsTransport(obj.optString("sshDnsTransport"))
                ?: com.trigco.nitrogen.model.Transport.UDP,
            sshUdpgwPort = obj.optInt("sshUdpgwPort", 0),
            sshConnections = obj.optInt("sshConnections", 1),
            sshSocks4UserId = CredentialCipher.decrypt(
                obj.optString("sshSocks4UserId"),
            ),
            configError = modeError.ifEmpty {
                fingerprintError.ifEmpty { storedError }
            },
            xrayConfig = CredentialCipher.decrypt(obj.optString("xrayConfig")),
            xrayCombo = obj.optString("xrayCombo", "direct"),
            xrayProxyHost = CredentialCipher.decrypt(obj.optString("xrayProxyHost")),
            xrayProxyPort = obj.optInt("xrayProxyPort", 0),
            xrayProxyUsername = CredentialCipher.decrypt(obj.optString("xrayProxyUsername")),
            xrayProxyPassword = CredentialCipher.decrypt(obj.optString("xrayProxyPassword")),
            xrayProxyTls = obj.optBoolean("xrayProxyTls", false),
            xrayPayload = CredentialCipher.decrypt(obj.optString("xrayPayload")),
            xrayExpectStatus = obj.optInt("xrayExpectStatus", 0),
            xrayOverDns = obj.optBoolean("xrayOverDns", false),
            xrayDnsEngine = obj.optString("xrayDnsEngine"),
            xrayDnsUpstream = obj.optString("xrayDnsUpstream")
                .trim().lowercase(),
            xrayDnsSshUsername = CredentialCipher.decrypt(
                obj.optString("xrayDnsSshUsername"),
            ),
            xrayDnsSshPassword = CredentialCipher.decrypt(
                obj.optString("xrayDnsSshPassword"),
            ),
            xrayDnsSshHostKeyFingerprint =
                obj.optString("xrayDnsSshHostKeyFingerprint"),
            xrayDnsDomain = CredentialCipher.decrypt(
                obj.optString("xrayDnsDomain"),
            ),
            xrayDnsPublicKey = CredentialCipher.decrypt(
                obj.optString("xrayDnsPublicKey"),
            ),
            xrayDnsResolver = obj.optString("xrayDnsResolver"),
            // Legacy over-DNS profiles rode profile.transport;
            // keep that choice when the new field is absent.
            xrayDnsTransport = obj.optString("xrayDnsTransport")
                .trim().lowercase().ifEmpty {
                    if (obj.optBoolean("xrayOverDns", false)) {
                        obj.optString("transport").trim()
                            .lowercase()
                            .takeIf { it in setOf("udp", "doh", "dot") }
                            ?: "udp"
                    } else {
                        "udp"
                    }
                },
            xrayDnsRecord = obj.optString("xrayDnsRecord")
                .trim().lowercase().ifEmpty { "auto" },
            xraySni = CredentialCipher.decrypt(obj.optString("xraySni")),
            xrayWsHost = CredentialCipher.decrypt(obj.optString("xrayWsHost")),
            xrayWsPath = obj.optString("xrayWsPath"),
            // Legacy xrayAllowInsecure is dropped on purpose:
            // generated config always verifies certificates.
            xrayPinnedPeerCertSha256 = obj.optString("xrayPinnedPeerCertSha256"),
            xrayVerifyPeerCertByName = obj.optString("xrayVerifyPeerCertByName"),
            xrayDnsOverride = obj.optString("xrayDnsOverride"),
            xrayMtu = obj.optInt("xrayMtu", 0),
            wgConfig = CredentialCipher.decrypt(obj.optString("wgConfig")),
            wgDnsOverride = obj.optString("wgDnsOverride"),
            wgMtu = obj.optInt("wgMtu", 0),
        )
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
