package com.trigco.nitrogen.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.trigco.nitrogen.core.GoTunnelEngine
import com.trigco.nitrogen.data.ProfileStore
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.TunnelEngine
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.MTU_OPTIONS
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.ProfileIcons
import com.trigco.nitrogen.model.ProfileLibrary
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.isValidPublicKey
import com.trigco.nitrogen.model.isValidTunnelDomain
import com.trigco.nitrogen.model.mergeLockedEdit
import com.trigco.nitrogen.model.withoutStaleEngineFields
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(
    application: Application,
    private val engine: TunnelEngine,
) : AndroidViewModel(application) {

    // Secondary constructor so the default AndroidViewModel factory works.
    constructor(application: Application) : this(application, GoTunnelEngine.shared)

    private val store = ProfileStore(application)

    private val _profile = MutableStateFlow(TunnelProfile())
    val profile: StateFlow<TunnelProfile> = _profile.asStateFlow()

    // Multiple profiles (v0.8.24): library + active id. _profile
    // always mirrors the active entry (empty profile when none).
    private val _library = MutableStateFlow(ProfileLibrary())
    val library: StateFlow<ProfileLibrary> = _library.asStateFlow()

    val status = engine.status

    /** True once the saved profile has been loaded (or found absent). */
    @Volatile
    private var loaded = false

    private val _profileLoaded = MutableStateFlow(false)

    /**
     * Observable [loaded]: shortcut/tile actions arriving on a cold
     * start wait for this before acting, so they never race the
     * DataStore load and wrongly see the empty default profile.
     */
    val profileLoaded: StateFlow<Boolean> = _profileLoaded.asStateFlow()

    /** True if the user edited before loading finished; keep their edit. */
    @Volatile
    private var editedBeforeLoad = false

    init {
        GoTunnelEngine.appContext = application.applicationContext
        viewModelScope.launch {
            val savedLibrary = try {
                store.loadLibrary()
            } catch (_: Exception) {
                ProfileLibrary()
            }
            val saved = savedLibrary.active ?: try {
                store.load()
            } catch (_: Exception) {
                null
            }
            if (!editedBeforeLoad) {
                _library.value = savedLibrary.cleanedDefaultServers()
                if (saved != null) _profile.value = saved
            }
            loaded = true
            _profileLoaded.value = true
            // Persist whatever we ended up with so first-run defaults and
            // any pre-load edit are stored too.
            persist(_profile.value)
        }
    }

    private fun persist(profile: TunnelProfile) {
        // Keep library in sync with active-profile edits.
        if (_library.value.profiles.isNotEmpty()) {
            _library.value = _library.value.updateActive(profile)
        }
        val snapshot = _library.value
        viewModelScope.launch {
            try {
                if (snapshot.profiles.isNotEmpty()) {
                    store.saveLibrary(snapshot)
                } else {
                    store.save(profile)
                }
            } catch (_: Exception) {
                // Persistence failure must never crash the UI.
            }
        }
    }

    private fun applyLibrary(next: ProfileLibrary) {
        _library.value = next
        _profile.value = next.active ?: TunnelProfile()
        if (loaded) {
            val snapshot = next
            viewModelScope.launch {
                try {
                    store.saveLibrary(snapshot)
                } catch (_: Exception) {
                }
            }
        } else {
            editedBeforeLoad = true
        }
    }

    /**
     * Fresh-profile whitelist: a NEW profile is built from
     * TunnelProfile() defaults plus only these explicitly
     * whitelisted carry-overs (the user's resolver library,
     * and for DNS profiles their DNS transport settings) —
     * never `base.copy(...)` with a blacklist of clears,
     * which kept inheriting stale secrets/fields (SSH
     * credentials on a DNS profile, a locked profile's
     * resolver/icon, expiry/HWID) whenever a field was
     * added. A locked base contributes nothing.
     */
    private fun resolverWhitelist(): TunnelProfile {
        val base = _profile.value
        return if (base.locked) {
            TunnelProfile()
        } else {
            TunnelProfile(
                resolver = base.resolver,
                resolvers = base.resolvers,
                selectedResolvers = base.selectedResolvers,
            )
        }
    }

    private fun dnsSettingsWhitelist(): TunnelProfile {
        val base = _profile.value
        val withResolvers = resolverWhitelist()
        return if (base.locked || base.profileType != ProfileType.DNS) {
            withResolvers
        } else {
            withResolvers.copy(
                transport = base.transport,
                mode = base.mode,
                recordTypes = base.recordTypes,
                favoriteRecordTypes = base.favoriteRecordTypes,
                mtu = base.mtu,
                bufferSizeKb = base.bufferSizeKb,
                dnsWorkers = base.dnsWorkers,
            )
        }
    }

    /** Clear other engines' fields after a type edit so no
     *  stale secret rides along into storage/export. */
    private fun clearStaleEngineFields(
        profile: TunnelProfile,
    ): TunnelProfile = profile.withoutStaleEngineFields()

    /** Switch active profile. Caller disconnects first if connected. */
    fun switchProfile(id: String) {
        if (id == _library.value.activeId) return
        applyLibrary(_library.value.switchTo(id))
    }

    fun renameProfile(id: String, name: String) {
        applyLibrary(_library.value.rename(id, name))
    }

    /** Delete a profile; caller disconnects if it was active+connected. */
    /**
     * Set the active profile's icon ("default-shield-flag",
     * "flag:XX", "operator:ID", "custom:https://…"). Sanitised;
     * locked profiles stay frozen via update()'s guard. Picker
     * UI is a later batch — import/.nit already carry the value.
     */
    fun setProfileIcon(icon: String) = update { profile ->
        profile.copy(icon = ProfileIcons.sanitize(icon))
    }

    fun deleteProfile(id: String) {
        applyLibrary(_library.value.delete(id))
    }

    fun duplicateProfile(id: String) {
        applyLibrary(_library.value.duplicate(id))
    }

    /**
     * Edit any library profile in place (all profile types),
     * no recreate: same id, same slot, active stays active.
     * Locked profiles keep secrets frozen — only non-secret
     * transport options merge (mode/proxy/payload/SNI/MTU/
     * DNS override/udpgw/connections) plus the name.
     * Returns false when the profile is gone or the edit
     * leaves it without usable credentials.
     */
    fun editProfile(id: String, edited: TunnelProfile): Boolean {
        val current = _library.value.profiles
            .firstOrNull { it.id == id } ?: return false
        // Locked: fingerprint is frozen, a blank/garbage form
        // value must not block the locked merge.
        if (!current.locked && edited.isSsh &&
            !com.trigco.nitrogen.core.SshConfig
                .isValidFingerprint(edited.sshHostKeyFingerprint)
        ) {
            return false
        }
        val next = if (current.locked) {
            // One locked-merge rule everywhere: blank form
            // fields never wipe stored secrets/options.
            current.mergeLockedEdit(edited)
        } else {
            clearStaleEngineFields(
                edited.copy(
                    id = current.id,
                    name = edited.name.trim()
                        .ifEmpty { current.name },
                    profileSet = true,
                    profileCustomized = true,
                    locked = false,
                    serverProfileId = current.serverProfileId,
                    note = current.note,
                    expiresAtEpochMs = current.expiresAtEpochMs,
                    boundHwid = current.boundHwid,
                    icon = current.icon,
                    // Explicit edit with a known mode repairs
                    // an unknown-mode profile.
                    configError = "",
                    sshHostKeyFingerprint =
                        com.trigco.nitrogen.core.SshConfig
                            .normalizeFingerprint(
                                edited.sshHostKeyFingerprint,
                            ),
                ),
            )
        }
        if (!next.hasUsableCredentials) return false
        applyLibrary(_library.value.update(id, next))
        return true
    }

    private fun update(transform: (TunnelProfile) -> TunnelProfile) {
        // Locked (.nit) profiles are not editable at all: every
        // mutator funnels through here, so this one guard freezes
        // records, resolvers, domain, key, transport, mode and MTU.
        // Connecting (toggleConnection) does not go through update().
        if (_profile.value.locked) return
        val next = transform(_profile.value)
        if (next == _profile.value) return
        _profile.value = next
        if (_library.value.profiles.isEmpty() && next.isConfigured) {
            applyLibrary(ProfileLibrary.fromSingle(next))
            return
        }
        if (loaded) {
            persist(next)
        } else {
            editedBeforeLoad = true
        }
    }

    // ---- Record types ---------------------------------------------------

    fun toggleRecordType(name: String) = update { profile ->
        val next =
            if (name in profile.recordTypes) profile.recordTypes - name
            else profile.recordTypes + name
        // Keep at least one type selected so Connect always has something
        // to try; use clearRecordTypes() for an explicit reset.
        if (next.isEmpty()) profile else profile.copy(recordTypes = next)
    }

    /** Stars/unstars a record type as a user favorite (persisted). */
    fun toggleFavoriteRecordType(name: String) = update { profile ->
        val next =
            if (name in profile.favoriteRecordTypes) {
                profile.favoriteRecordTypes - name
            } else {
                profile.favoriteRecordTypes + name
            }
        profile.copy(favoriteRecordTypes = next)
    }

    /**
     * "Recommended" chip: selects the user's favorites once they have
     * starred anything, otherwise the built-in recommended set.
     */
    fun selectRecommended() = update {
        it.copy(
            recordTypes = it.favoriteRecordTypes.ifEmpty {
                RecordTypes.recommended
            },
        )
    }

    fun selectAll() = update {
        it.copy(recordTypes = RecordTypes.all.map { type -> type.name }.toSet())
    }

    fun clearRecordTypes() = update {
        it.copy(recordTypes = emptySet())
    }

    // ---- Resolvers ------------------------------------------------------

    /**
     * Adds a custom resolver, selects it AND makes it primary, so the
     * very next connect actually uses it (previously it was only added
     * to the rotation and the old primary kept being tried first, so
     * custom resolvers appeared to never connect). Returns false when
     * the address is blank, contains spaces, or is already listed.
     */
    fun addResolver(name: String, address: String): Boolean {
        if (_profile.value.locked) return false
        val cleanAddress = address.trim()
        if (cleanAddress.isEmpty() || cleanAddress.any { it.isWhitespace() }) return false
        val profile = _profile.value
        val existing = profile.resolvers.firstOrNull {
            it.address.equals(cleanAddress, ignoreCase = true)
        }
        if (existing != null) {
            // Already listed: just make it primary + selected.
            setPrimaryResolver(existing.address)
            return true
        }
        val entry = ResolverEntry(
            name = name.trim().ifEmpty { cleanAddress },
            address = cleanAddress,
            custom = true,
        )
        val selected = profile.selectedResolvers + cleanAddress
        update {
            it.copy(
                resolvers = it.resolvers + entry,
                selectedResolvers = selected,
                // New custom resolver becomes primary immediately.
                resolver = cleanAddress,
            )
        }
        return true
    }

    /** Removes a custom resolver. Presets cannot be removed. */
    fun removeResolver(address: String) = update { profile ->
        val entry = profile.resolvers.firstOrNull { it.address == address }
        if (entry == null || !entry.custom) {
            profile
        } else {
            val selected = profile.selectedResolvers - address
            profile.copy(
                resolvers = profile.resolvers.filterNot { it.address == address },
                selectedResolvers = selected,
                resolver = when {
                    profile.resolver != address -> profile.resolver
                    selected.isNotEmpty() -> selected.first()
                    else -> profile.resolver
                },
            )
        }
    }

    /** Toggles a resolver in/out of the rotation set. */
    fun toggleResolver(address: String) = update { profile ->
        val selected =
            if (address in profile.selectedResolvers) profile.selectedResolvers - address
            else profile.selectedResolvers + address
        profile.copy(
            selectedResolvers = selected,
            resolver = when {
                selected.isEmpty() -> profile.resolver
                profile.resolver in selected -> profile.resolver
                else -> selected.first()
            },
        )
    }

    /** Makes [address] the primary resolver and ensures it is selected. */
    fun setPrimaryResolver(address: String) = update { profile ->
        profile.copy(
            resolver = address,
            selectedResolvers = profile.selectedResolvers + address,
        )
    }

    fun selectAllResolvers() = update { profile ->
        profile.copy(
            selectedResolvers = profile.resolvers.map { it.address }.toSet(),
        )
    }

    fun clearResolvers() = update { profile ->
        profile.copy(selectedResolvers = emptySet())
    }

    /**
     * Primary-resolver setter (Settings field). The typed address
     * becomes primary and selected; if it is not a known entry yet it
     * is added as a custom resolver so it shows in the Resolvers tab
     * and is genuinely used on the next connect. Blank input is
     * ignored so a half-typed field cannot wipe the primary.
     */
    fun setResolver(resolver: String) = update { profile ->
        val clean = resolver.trim()
        if (clean.isEmpty() || clean.any { it.isWhitespace() }) {
            profile
        } else {
            val known = profile.resolvers.any {
                it.address.equals(clean, ignoreCase = true)
            }
            profile.copy(
                resolver = clean,
                resolvers = if (known) {
                    profile.resolvers
                } else {
                    profile.resolvers + ResolverEntry(
                        name = clean,
                        address = clean,
                        custom = true,
                    )
                },
                selectedResolvers = profile.selectedResolvers + clean,
            )
        }
    }

    // ---- Profile fields ---------------------------------------------------

    fun setTransport(transport: Transport) = update { it.copy(transport = transport) }

    fun setMode(mode: TunnelMode) = update { it.copy(mode = mode) }

    /** MTU cap: 0 = Auto (engine adapts per resolver), else fixed. */
    fun setMtu(mtu: Int) = update {
        it.copy(mtu = if (mtu == 0 || mtu in 512..1500) mtu else 0)
    }

    fun setBufferSizeKb(kb: Int) = update {
        it.copy(bufferSizeKb = if (kb in listOf(0, 1024, 2048, 4096, 8192, 16384)) kb else 0)
    }

    /** DNS workers: 0 = Auto (proven), else total in-flight queries. */
    fun setDnsWorkers(workers: Int) = update {
        it.copy(dnsWorkers = if (workers in listOf(0, 100, 200, 300, 500)) workers else 0)
    }

    fun setSmartTransport(on: Boolean) =
        update { it.copy(smartTransport = on, quicTransport = if (on) false else it.quicTransport) }

    fun setQuicTransport(on: Boolean) =
        update { it.copy(quicTransport = on, smartTransport = if (on) false else it.smartTransport) }

    fun setSmartRecord(record: String) = update {
        it.copy(smartRecord = RecordTypes.normalizeSmartRecord(record))
    }

    fun setDomain(domain: String) = update {
        val next = it.copy(
            domain = domain.trim(),
            profileCustomized = true,
        )
        next.copy(profileSet = next.hasUsableCredentials)
    }

    fun setPublicKey(key: String) = update {
        val next = it.copy(
            publicKey = key.trim(),
            profileCustomized = true,
        )
        next.copy(profileSet = next.hasUsableCredentials)
    }

    /**
     * Add-Profile wizard manual path: creates/replaces the profile
     * with the owner's own domain/key plus quick-picked resolver and
     * record types, keeping other settings. Only valid input lands
     * (wizard validates too); returns false on invalid input.
     */
    fun createManualProfile(
        domain: String,
        publicKey: String,
        resolver: String?,
        recordTypes: Set<String>?,
        smartTransport: Boolean = false,
        quicTransport: Boolean = false,
        smartRecord: String = "TXT",
    ): Boolean {
        val cleanDomain = domain.trim().lowercase()
        val cleanKey = publicKey.trim().lowercase()
        if (!isValidTunnelDomain(cleanDomain) ||
            !isValidPublicKey(cleanKey)
        ) {
            return false
        }
        // Fresh whitelist construction: only resolver/DNS
        // settings carry over (never from a locked base);
        // every other field is a TunnelProfile() default.
        val base = dnsSettingsWhitelist()
        val withResolver = if (resolver.isNullOrBlank()) {
            base
        } else {
            base.copy(
                resolver = resolver,
                selectedResolvers = base.selectedResolvers + resolver,
                resolvers = if (base.resolvers.any {
                        it.address.equals(resolver, ignoreCase = true)
                    }
                ) {
                    base.resolvers
                } else {
                    base.resolvers + ResolverEntry(
                        name = resolver, address = resolver, custom = true,
                    )
                },
            )
        }
        val next = withResolver.copy(
            domain = cleanDomain,
            publicKey = cleanKey,
            profileSet = true,
            profileCustomized = true,
            recordTypes = recordTypes?.takeIf { it.isNotEmpty() }
                ?: base.recordTypes,
            smartTransport = smartTransport,
            quicTransport = quicTransport,
            smartRecord = RecordTypes.normalizeSmartRecord(smartRecord),
        )
        if (_library.value.profiles.isEmpty()) {
            applyLibrary(ProfileLibrary.fromSingle(next))
        } else {
            // Manual add never replaces an existing profile.
            applyLibrary(_library.value.add(next))
        }
        return true
    }

    // ---- OpenVPN fields (v0.8.48) -------------------------------------
    // Same locked guard as every mutator: locked OVPN profiles are
    // frozen; connecting does not go through update().

    fun setOvpnMode(mode: OvpnMode) = update { it.copy(ovpnMode = mode) }

    fun setOvpnProxyHost(host: String) =
        update { it.copy(ovpnProxyHost = host.trim()) }

    fun setOvpnProxyPort(port: Int) =
        update { it.copy(ovpnProxyPort = port.coerceIn(0, 65535)) }

    fun setOvpnProxyUsername(user: String) =
        update { it.copy(ovpnProxyUsername = user) }

    fun setOvpnProxyPassword(pass: String) =
        update { it.copy(ovpnProxyPassword = pass) }

    fun setOvpnPayload(payload: String) =
        update { it.copy(ovpnPayload = payload) }

    fun setOvpnSni(sni: String) = update { it.copy(ovpnSni = sni.trim()) }

    fun setOvpnUsername(user: String) =
        update { it.copy(ovpnUsername = user) }

    fun setOvpnPassword(pass: String) =
        update { it.copy(ovpnPassword = pass) }

    fun setOvpnKeyPassword(pass: String) =
        update { it.copy(ovpnKeyPassword = pass) }

    fun setOvpnDnsOverride(dns: String) =
        update { it.copy(ovpnDnsOverride = dns.trim()) }

    fun setOvpnMtu(mtu: Int) = update {
        it.copy(ovpnMtu = if (mtu == 0 || mtu in 576..1500) mtu else 0)
    }

    fun setOvpnConfig(config: String) = update {
        val next = it.copy(
            ovpnConfig = config,
            profileCustomized = true,
        )
        next.copy(profileSet = next.hasUsableCredentials)
    }

    /**
     * Unified Add/Import OpenVPN path: adds a new OpenVPN profile
     * (never replaces silently), DNS fields reset so no stale
     * domain/key rides along. Caller validated the config already.
     */
    fun createOpenVpnProfile(
        name: String,
        config: String,
        mode: OvpnMode,
        proxyHost: String,
        proxyPort: Int,
        proxyUsername: String,
        proxyPassword: String,
        payload: String,
        sni: String,
        username: String,
        password: String,
        dnsOverride: String,
        mtu: Int,
        keyPassword: String = "",
    ): Boolean {
        if (config.isBlank()) return false
        val next = resolverWhitelist().copy(
            name = name.trim().ifEmpty { "OpenVPN profile" },
            profileSet = true,
            profileCustomized = true,
            profileType = ProfileType.OPENVPN,
            ovpnConfig = config,
            ovpnMode = mode,
            ovpnProxyHost = proxyHost.trim(),
            ovpnProxyPort = proxyPort.coerceIn(0, 65535),
            ovpnProxyUsername = proxyUsername,
            ovpnProxyPassword = proxyPassword,
            ovpnPayload = payload,
            ovpnSni = sni.trim(),
            ovpnUsername = username,
            ovpnPassword = password,
            ovpnKeyPassword = keyPassword,
            ovpnDnsOverride = dnsOverride.trim(),
            ovpnMtu = if (mtu == 0 || mtu in 576..1500) mtu else 0,
            xrayConfig = "", xrayProxyPassword = "",
            xrayPayload = "", wgConfig = "",
        )
        if (!next.hasUsableCredentials) return false
        if (_library.value.profiles.isEmpty()) {
            applyLibrary(ProfileLibrary.fromSingle(next))
        } else {
            applyLibrary(_library.value.add(next))
        }
        return true
    }


    // ---- SSH ----------------------------------------------------------
    /**
     * Unified Add SSH path: adds a new SSH profile (never
     * replaces silently), other engines' secrets cleared.
     * Caller validated with SshConfig.validate already.
     */
    fun createSshProfile(template: TunnelProfile): Boolean {
        if (!com.trigco.nitrogen.core.SshConfig
                .isValidFingerprint(template.sshHostKeyFingerprint)
        ) {
            return false
        }
        // Fresh whitelist: template SSH fields + resolver
        // library only; no stale DNS/OpenVPN/locked fields.
        val next = resolverWhitelist().copy(
            name = template.name.trim().ifEmpty { "SSH profile" },
            profileSet = true, profileCustomized = true,
            profileType = ProfileType.SSH,
            sshMode = template.sshMode,
            sshHost = template.sshHost.trim(),
            sshPort = template.sshPort.coerceIn(1, 65535),
            sshUsername = template.sshUsername.trim(),
            sshPassword = template.sshPassword,
            sshPrivateKey = template.sshPrivateKey,
            sshKeyPassphrase = template.sshKeyPassphrase,
            sshHostKeyFingerprint =
                com.trigco.nitrogen.core.SshConfig
                    .normalizeFingerprint(
                        template.sshHostKeyFingerprint,
                    ),
            sshProxyHost = template.sshProxyHost.trim(),
            sshProxyPort = template.sshProxyPort.coerceIn(0, 65535),
            sshProxyUsername = template.sshProxyUsername,
            sshProxyPassword = template.sshProxyPassword,
            sshSocks4UserId = template.sshSocks4UserId,
            sshPayload = template.sshPayload,
            sshSni = template.sshSni.trim(),
            sshWsHost = template.sshWsHost.trim(),
            sshWsPath = template.sshWsPath.trim(),
            sshDnsDomain = template.sshDnsDomain.trim(),
            sshDnsPublicKey = template.sshDnsPublicKey.trim(),
            sshDnsResolver = template.sshDnsResolver.trim(),
            sshDnsTransport = template.sshDnsTransport,
            sshUdpgwPort = template.sshUdpgwPort.coerceIn(0, 65535),
            sshConnections = template.sshConnections,
            xrayConfig = "", xrayProxyPassword = "",
            xrayPayload = "", wgConfig = "",
        )
        if (!next.hasUsableCredentials ||
            com.trigco.nitrogen.core.SshConfig
                .validate(next) != null
        ) {
            return false
        }
        if (_library.value.profiles.isEmpty()) {
            applyLibrary(ProfileLibrary.fromSingle(next))
        } else {
            applyLibrary(_library.value.add(next))
        }
        return true
    }

    /** Edit the active SSH profile from the form. Locked
     *  profiles keep host/user/credential/key frozen; only
     *  non-secret transport options (mode, proxy, payload,
     *  SNI, WS, udpgw, connections) may change, same rule as
     *  locked OpenVPN. */
    fun updateSshProfile(template: TunnelProfile): Boolean {
        val current = _profile.value
        if (!current.isSsh) return false
        if (!current.locked &&
            !com.trigco.nitrogen.core.SshConfig
                .isValidFingerprint(template.sshHostKeyFingerprint)
        ) {
            return false
        }
        val next = if (current.locked) {
            // Same locked merge as library edit: blank hidden
            // fields keep stored values, sshDnsTransport
            // included, validation runs on the merged
            // profile (real secrets present), never on the
            // blank form.
            current.mergeLockedEdit(template)
        } else {
            clearStaleEngineFields(
                current.copy(
                    name = template.name.trim()
                        .ifEmpty { current.name },
                    sshMode = template.sshMode,
                    sshHost = template.sshHost.trim(),
                    sshPort = template.sshPort.coerceIn(1, 65535),
                    sshUsername = template.sshUsername.trim(),
                    sshPassword = template.sshPassword,
                    sshPrivateKey = template.sshPrivateKey,
                    sshKeyPassphrase = template.sshKeyPassphrase,
                    sshHostKeyFingerprint =
                        com.trigco.nitrogen.core.SshConfig
                            .normalizeFingerprint(
                                template.sshHostKeyFingerprint,
                            ),
                    sshProxyHost = template.sshProxyHost.trim(),
                    sshProxyPort =
                        template.sshProxyPort.coerceIn(0, 65535),
                    sshProxyUsername = template.sshProxyUsername,
                    sshProxyPassword = template.sshProxyPassword,
                    sshSocks4UserId = template.sshSocks4UserId,
                    sshPayload = template.sshPayload,
                    sshSni = template.sshSni.trim(),
                    sshWsHost = template.sshWsHost.trim(),
                    sshWsPath = template.sshWsPath.trim(),
                    sshDnsDomain = template.sshDnsDomain.trim(),
                    sshDnsPublicKey = template.sshDnsPublicKey.trim(),
                    sshDnsResolver = template.sshDnsResolver.trim(),
                    sshDnsTransport = template.sshDnsTransport,
                    sshUdpgwPort =
                        template.sshUdpgwPort.coerceIn(0, 65535),
                    sshConnections = template.sshConnections,
                    profileCustomized = true,
                    configError = "",
                ),
            )
        }
        val checked = next.copy(
            profileSet = next.hasUsableCredentials,
        )
        _profile.value = checked
        if (loaded) persist(checked) else editedBeforeLoad = true
        return checked.hasUsableCredentials
    }

    // ---- Xray + WireGuard -------------------------------------------
    /** Add Xray profile (never replaces); other secrets cleared.
     *  Caller validated with XrayConfig.validate already. */
    fun createXrayProfile(template: TunnelProfile): Boolean {
        val next = _profile.value.copy(
            id = "",
            name = template.name.trim().ifEmpty { "Xray profile" },
            // Legacy underlay identity rides only while
            // Xray-over-DNS is on (new fields below win).
            domain = if (template.xrayOverDns) {
                template.domain.trim()
            } else {
                ""
            },
            publicKey = if (template.xrayOverDns) {
                template.publicKey.trim()
            } else {
                ""
            },            profileSet = true, profileCustomized = true,
            locked = false, serverProfileId = "",
            note = "", expiresAtEpochMs = 0, boundHwid = "",
            smartTransport = false, quicTransport = false,
            profileType = ProfileType.XRAY,
            ovpnConfig = "", ovpnUsername = "", ovpnPassword = "",
            ovpnAltUsername = "", ovpnAltPassword = "",
            ovpnAlt2Username = "", ovpnAlt2Password = "",
            ovpnAlt3Username = "", ovpnAlt3Password = "", ovpnKeyPassword = "",
            ovpnKeyPassphrase = "",
            ovpnPayload = "",
            sshPassword = "", sshPrivateKey = "",
            sshKeyPassphrase = "", sshProxyPassword = "",
            sshPayload = "",
            xrayConfig = template.xrayConfig.trim(),
            xrayCombo = template.xrayCombo,
            xrayProxyHost = template.xrayProxyHost.trim(),
            xrayProxyPort = template.xrayProxyPort.coerceIn(0, 65535),
            xrayProxyUsername = template.xrayProxyUsername,
            xrayProxyPassword = template.xrayProxyPassword,
            xrayProxyTls = template.xrayProxyTls,
            xrayPayload = template.xrayPayload,
            xrayExpectStatus = template.xrayExpectStatus,
            xrayOverDns = template.xrayOverDns,
            xrayDnsEngine = template.xrayDnsEngine.trim()
                .lowercase().ifEmpty { "nitrogen" },
            // Explicit upstream/SSH creds from the template:
            // inheriting the previous profile's stale socks5
            // here resurrected the DNSTT greeting bug.
            xrayDnsUpstream = if (template.xrayOverDns) {
                template.xrayDnsUpstream.trim().lowercase()
            } else {
                ""
            },
            xrayDnsSshUsername = if (template.xrayOverDns) {
                template.xrayDnsSshUsername
            } else {
                ""
            },
            xrayDnsSshPassword = if (template.xrayOverDns) {
                template.xrayDnsSshPassword
            } else {
                ""
            },
            xrayDnsSshHostKeyFingerprint =
                if (template.xrayOverDns) {
                    template.xrayDnsSshHostKeyFingerprint
                } else {
                    ""
                },
            // Underlay secrets only while over-DNS is on
            // (same rule as withoutStaleEngineFields).
            xrayDnsDomain = if (template.xrayOverDns) {
                template.xrayDnsDomain.trim()
            } else {
                ""
            },
            xrayDnsPublicKey = if (template.xrayOverDns) {
                template.xrayDnsPublicKey.trim()
            } else {
                ""
            },
            xrayDnsResolver = if (template.xrayOverDns) {
                template.xrayDnsResolver.trim()
            } else {
                ""
            },
            xrayDnsTransport = template.xrayDnsTransport.trim()
                .lowercase().ifEmpty { "udp" },
            xrayDnsRecord = template.xrayDnsRecord.trim()
                .lowercase().ifEmpty { "auto" },
            xraySni = template.xraySni.trim(),
            xrayWsHost = template.xrayWsHost.trim(),
            xrayWsPath = template.xrayWsPath.trim(),
            xrayPinnedPeerCertSha256 =
                template.xrayPinnedPeerCertSha256.trim(),
            xrayVerifyPeerCertByName =
                template.xrayVerifyPeerCertByName.trim(),
            xrayDnsOverride = template.xrayDnsOverride.trim(),
            xrayMtu = template.xrayMtu,
            wgConfig = "",
        )
        if (!next.hasUsableCredentials) return false
        if (_library.value.profiles.isEmpty()) {
            applyLibrary(ProfileLibrary.fromSingle(next))
        } else {
            applyLibrary(_library.value.add(next))
        }
        return true
    }

    /** Add WireGuard profile (never replaces). Caller validated
     *  with WireGuardConfig.validate already. */
    fun createWireGuardProfile(template: TunnelProfile): Boolean {
        val next = _profile.value.copy(
            id = "",
            name = template.name.trim()
                .ifEmpty { "WireGuard profile" },
            domain = "", publicKey = "",
            profileSet = true, profileCustomized = true,
            locked = false, serverProfileId = "",
            note = "", expiresAtEpochMs = 0, boundHwid = "",
            smartTransport = false, quicTransport = false,
            profileType = ProfileType.WIREGUARD,
            ovpnConfig = "", ovpnUsername = "", ovpnPassword = "",
            ovpnAltUsername = "", ovpnAltPassword = "",
            ovpnAlt2Username = "", ovpnAlt2Password = "",
            ovpnAlt3Username = "", ovpnAlt3Password = "", ovpnKeyPassword = "",
            ovpnKeyPassphrase = "",
            ovpnPayload = "",
            sshPassword = "", sshPrivateKey = "",
            sshKeyPassphrase = "", sshProxyPassword = "",
            sshPayload = "",
            xrayConfig = "", xrayProxyPassword = "",
            xrayPayload = "",
            wgConfig = template.wgConfig.trim(),
            wgDnsOverride = template.wgDnsOverride.trim(),
            wgMtu = template.wgMtu,
        )
        if (!next.hasUsableCredentials) return false
        if (_library.value.profiles.isEmpty()) {
            applyLibrary(ProfileLibrary.fromSingle(next))
        } else {
            applyLibrary(_library.value.add(next))
        }
        return true
    }

    /** Edit active WireGuard profile. Locked: .conf/keys frozen,
     *  only DNS override + MTU merge. */
    fun updateWireGuardProfile(template: TunnelProfile): Boolean {
        val current = _profile.value
        if (!current.isWireGuard) return false
        val next = if (current.locked) {
            current.copy(
                wgDnsOverride = template.wgDnsOverride.trim(),
                wgMtu = template.wgMtu,
            )
        } else {
            current.copy(
                name = template.name.trim().ifEmpty { current.name },
                wgConfig = template.wgConfig.trim(),
                wgDnsOverride = template.wgDnsOverride.trim(),
                wgMtu = template.wgMtu,
                profileCustomized = true,
            )
        }
        val checked = next.copy(
            profileSet = next.hasUsableCredentials,
        )
        _profile.value = checked
        if (loaded) persist(checked) else editedBeforeLoad = true
        return checked.hasUsableCredentials
    }

    /** Panel Xray server: ONE ephemeral locked slot, link/JSON
     *  and proxy secrets never show or export. */
    fun createDefaultXrayProfile(
        xray: com.trigco.nitrogen.data.DefaultXrayProfile,
    ): Boolean {
        // Panel dnsEngine direct|nitrogen|dnstt wins over the
        // legacy overDns bool; blank/unknown falls back to the
        // bool with Nitrogen. TunnelProfile engine itself is
        // only ever nitrogen|dnstt.
        val panelEngine = xray.dnsEngine.trim().lowercase()
        val panelOverDns = when (panelEngine) {
            "direct" -> false
            "nitrogen", "dnstt" -> true
            else -> xray.overDns
        }
        val next = _profile.value.copy(
            id = "", name = xray.name,
            domain = "", publicKey = "",
            profileSet = true, profileCustomized = true,
            locked = true, serverProfileId = "default-xray",
            note = "", expiresAtEpochMs = 0, boundHwid = "",
            smartTransport = false, quicTransport = false,
            profileType = ProfileType.XRAY,
            ovpnConfig = "", ovpnUsername = "", ovpnPassword = "",
            ovpnAltUsername = "", ovpnAltPassword = "",
            ovpnAlt2Username = "", ovpnAlt2Password = "",
            ovpnAlt3Username = "", ovpnAlt3Password = "", ovpnKeyPassword = "",
            ovpnKeyPassphrase = "",
            ovpnPayload = "",
            sshPassword = "", sshPrivateKey = "",
            sshKeyPassphrase = "", sshProxyPassword = "",
            sshPayload = "",
            xrayConfig = xray.config.trim(),
            xrayCombo = xray.combo,
            xrayProxyHost = xray.proxyHost.trim(),
            xrayProxyPort = xray.proxyPort.coerceIn(0, 65535),
            xrayProxyUsername = xray.proxyUsername,
            xrayProxyPassword = xray.proxyPassword,
            xrayProxyTls = xray.proxyTls,
            xrayPayload = xray.payload,
            xrayExpectStatus = xray.expectStatus,
            xrayOverDns = panelOverDns,
            xrayDnsEngine = if (panelEngine == "dnstt") {
                "dnstt"
            } else {
                "nitrogen"
            },
            xrayDnsUpstream = if (panelOverDns) {
                xray.dnsUpstream.trim().lowercase()
            } else {
                ""
            },
            xrayDnsSshUsername = if (panelOverDns) {
                xray.dnsSshUsername
            } else {
                ""
            },
            xrayDnsSshPassword = if (panelOverDns) {
                xray.dnsSshPassword
            } else {
                ""
            },
            xrayDnsSshHostKeyFingerprint = if (panelOverDns) {
                xray.dnsSshHostKeyFingerprint
            } else {
                ""
            },
            xrayDnsDomain = if (panelOverDns) {
                xray.dnsDomain.trim()
            } else {
                ""
            },
            xrayDnsPublicKey = if (panelOverDns) {
                xray.dnsPublicKey.trim()
            } else {
                ""
            },
            xrayDnsResolver = if (panelOverDns) {
                xray.dnsResolver.trim()
            } else {
                ""
            },
            xrayDnsTransport = xray.dnsTransport.trim()
                .lowercase().ifEmpty { "udp" },
            xrayDnsRecord = xray.dnsRecord.trim()
                .lowercase().ifEmpty { "auto" },
            xraySni = xray.sni.trim(),
            xrayWsHost = xray.wsHost.trim(),
            xrayWsPath = xray.wsPath.trim(),
            xrayPinnedPeerCertSha256 =
                xray.pinnedPeerCertSha256.trim(),
            xrayVerifyPeerCertByName =
                xray.verifyPeerCertByName.trim(),
            wgConfig = "",
            // Explicit icon wins; shield-flag/blank/glyph
            // + resolved flag becomes flag:XX (v0.8.73,
            // same contract OpenVPN already had).
            icon = com.trigco.nitrogen.model.ProfileIcons
                .sanitize(xray.effectiveIcon),
        )
        if (!next.hasUsableCredentials) return false
        if (com.trigco.nitrogen.core.XrayConfig
                .validate(next) != null
        ) {
            return false
        }
        applyLibrary(_library.value.replaceEphemeral(next))
        return true
    }

    /** Panel WireGuard server: ONE ephemeral locked slot.
     *  The panel server's own client config (private key +
     *  address included) arrives in the encrypted payload and
     *  stays locked/hidden. A full .conf is used as delivered
     *  (multi-peer preserved); a fields-only payload assembles
     *  the canonical .conf. Returns null on success, else the
     *  plain reason to show — never a secret. */
    fun createDefaultWireGuardProfile(
        wg: com.trigco.nitrogen.data.DefaultWireGuardProfile,
    ): String? {
        val wgCfg = com.trigco.nitrogen.core.WireGuardConfig
        val fieldsComplete = wg.privateKey.isNotBlank() &&
            wg.address.isNotBlank() &&
            wg.serverPublicKey.isNotBlank() &&
            wg.endpoint.isNotBlank()
        val assembled = if (fieldsComplete) {
            wgCfg.assemblePanelConfig(
                privateKey = wg.privateKey,
                address = wg.address,
                dns = wg.dns,
                mtu = wg.mtu,
                serverPublicKey = wg.serverPublicKey,
                presharedKey = wg.presharedKey,
                endpoint = wg.endpoint,
                allowedIps = wg.allowedIps,
                keepalive = wg.keepalive,
            )
        } else {
            ""
        }
        // Prefer the delivered .conf when it validates (keeps
        // extra peers); fall back to the assembled fields when
        // the .conf is a template missing its client lines.
        fun valid(text: String): Boolean = text.isNotBlank() &&
            try {
                wgCfg.parse(text).peers.all {
                    it.endpoint.isNotBlank()
                }
            } catch (e: IllegalArgumentException) {
                false
            }
        val configText = when {
            valid(wg.config) -> wg.config.trim()
            valid(assembled) -> assembled
            wg.config.isNotBlank() -> wg.config.trim()
            assembled.isNotBlank() -> assembled
            else -> return "This WireGuard server is incomplete " +
                "in the panel — missing " + listOfNotNull(
                    "private key".takeIf {
                        wg.privateKey.isBlank()
                    },
                    "address".takeIf { wg.address.isBlank() },
                    "server public key".takeIf {
                        wg.serverPublicKey.isBlank()
                    },
                    "endpoint".takeIf { wg.endpoint.isBlank() },
                ).joinToString(", ") + "."
        }
        val next = _profile.value.copy(
            id = "", name = wg.name,
            domain = "", publicKey = "",
            profileSet = true, profileCustomized = true,
            locked = true, serverProfileId = "default-wireguard",
            note = "", expiresAtEpochMs = 0, boundHwid = "",
            smartTransport = false, quicTransport = false,
            profileType = ProfileType.WIREGUARD,
            ovpnConfig = "", ovpnUsername = "", ovpnPassword = "",
            ovpnAltUsername = "", ovpnAltPassword = "",
            ovpnAlt2Username = "", ovpnAlt2Password = "",
            ovpnAlt3Username = "", ovpnAlt3Password = "", ovpnKeyPassword = "",
            ovpnKeyPassphrase = "",
            ovpnPayload = "",
            sshPassword = "", sshPrivateKey = "",
            sshKeyPassphrase = "", sshProxyPassword = "",
            sshPayload = "",
            xrayConfig = "", xrayProxyPassword = "",
            xrayPayload = "",
            wgConfig = configText,
            // Search domains in a .conf DNS line are dropped by
            // the parser; keep the override IP-literals only or
            // validate() would refuse an otherwise good config.
            wgDnsOverride = wg.dns.split(",")
                .map { it.trim() }
                .filter {
                    it.isNotEmpty() && wgCfg.isIpLiteral(it)
                }
                .joinToString(", "),
            wgMtu = wg.mtu,
            // Explicit icon wins; shield-flag/blank/glyph
            // + resolved flag becomes flag:XX (v0.8.73,
            // same contract OpenVPN already had).
            icon = com.trigco.nitrogen.model.ProfileIcons
                .sanitize(wg.effectiveIcon),
        )
        if (!next.hasUsableCredentials) {
            return "This WireGuard server config is incomplete."
        }
        com.trigco.nitrogen.core.WireGuardConfig
            .validate(next)?.let { return it }
        applyLibrary(_library.value.replaceEphemeral(next))
        return null
    }

    /**
     * Panel SSH server selection: same ONE ephemeral slot as
     * OpenVPN/DNS defaults, locked so host/user/credential/
     * payload never show or export.
     */
    fun createDefaultSshProfile(
        ssh: com.trigco.nitrogen.data.DefaultSshProfile,
    ): Boolean {
        // Panel aliases (ssl, ws-tls, socks4, slowdns, …)
        // via modeFromName; unknown/blank refuses, never
        // downgrades to DIRECT.
        val mode = com.trigco.nitrogen.core.SshConfig
            .modeFromName(ssh.mode) ?: return false
        if (!com.trigco.nitrogen.core.SshConfig
                .isValidFingerprint(ssh.hostKeyFingerprint)
        ) {
            return false
        }
        val next = resolverWhitelist().copy(
            name = ssh.name,
            profileSet = true, profileCustomized = true,
            locked = true, serverProfileId = "default-ssh",
            profileType = ProfileType.SSH,
            sshMode = mode,
            sshHost = ssh.host.trim(),
            sshPort = ssh.port.coerceIn(1, 65535),
            sshUsername = ssh.username.trim(),
            sshPassword = ssh.password,
            sshPrivateKey = ssh.privateKey,
            sshKeyPassphrase = ssh.keyPassphrase,
            sshHostKeyFingerprint =
                com.trigco.nitrogen.core.SshConfig
                    .normalizeFingerprint(ssh.hostKeyFingerprint),
            sshProxyHost = ssh.proxyHost.trim(),
            sshProxyPort = ssh.proxyPort.coerceIn(0, 65535),
            sshProxyUsername = ssh.proxyUsername,
            sshProxyPassword = ssh.proxyPassword,
            sshSocks4UserId = ssh.socks4UserId,
            sshPayload = ssh.payload,
            sshSni = ssh.sni.trim(),
            sshWsHost = ssh.wsHost.trim(),
            sshWsPath = ssh.wsPath.trim(),
            sshDnsDomain = ssh.dnsDomain.trim(),
            sshDnsPublicKey = ssh.dnsPublicKey.trim(),
            sshDnsResolver = ssh.dnsResolver.trim(),
            sshDnsTransport = com.trigco.nitrogen.core.SshConfig
                .parseDnsTransport(ssh.dnsTransport)
                ?: return false,
            sshUdpgwPort = ssh.udpgwPort.coerceIn(0, 65535),
            sshConnections = ssh.connections,
            // Explicit icon wins; shield-flag/blank/glyph
            // + resolved flag becomes flag:XX (v0.8.73,
            // same contract OpenVPN already had).
            icon = com.trigco.nitrogen.model.ProfileIcons
                .sanitize(ssh.effectiveIcon),
        )
        if (!next.hasUsableCredentials ||
            com.trigco.nitrogen.core.SshConfig
                .validate(next) != null
        ) {
            return false
        }
        applyLibrary(_library.value.replaceEphemeral(next))
        return true
    }

    /** Default server selection (v0.8.52): ONE ephemeral slot,
     * replaced in place — never a profile per server, hidden
     * from Settings/My Profiles. Proxy/SNI/payload editable. */
    fun createDefaultServerProfile(
        name: String,
        config: String,
        mode: OvpnMode,
        username: String,
        password: String,
        proxyHost: String = "",
        proxyPort: Int = 0,
        proxyUsername: String = "",
        proxyPassword: String = "",
        payload: String = "",
        sni: String = "",
        altUsername: String = "",
        altPassword: String = "",
        icon: String = "",
        flagCode: String? = null,
        credSource: String = "",
        perServerUsername: String = "",
        perServerPassword: String = "",
    ): Boolean {
        if (config.isBlank()) return false
        // Credential PAIRS are atomic: never mix inline user
        // + shared password. Order follows the panel's cred
        // source when known: "shared" servers try the shared
        // pairs first (a stale inline block must not lead),
        // "inline" servers their own pair first; unknown
        // keeps the v0.8.52 inline-first behaviour. The next
        // distinct complete pair is the one-shot auth-
        // failure fallback.
        val inline = runCatching {
            OpenVpnConfig.parse(config, mode)
        }.getOrNull()
        val inlinePair = inline?.let {
            if (it.inlineUsername.isNotBlank() &&
                it.inlinePassword.isNotBlank()
            ) {
                it.inlineUsername to it.inlinePassword
            } else {
                null
            }
        }
        val sharedPair = if (username.isNotBlank() &&
            password.isNotBlank()
        ) {
            username to password
        } else {
            null
        }
        val secondShared = if (altUsername.isNotBlank() &&
            altPassword.isNotBlank()
        ) {
            altUsername to altPassword
        } else {
            null
        }
        // Cert-only config (cert+key, no auth-user-pass —
        // VPN Gate/OpenGW): NO credential pair at all,
        // whatever the panel cred label says. Injecting the
        // shared pair converted it to cert+user/pass and
        // the server rejected it (Md, v0.8.82); the client
        // chain then tries no-auth, then VPN Gate vpn/vpn.
        // A panel "none"/"cert" source likewise never
        // injects the shared pairs.
        // Auth config: the config's OWN inline pair (or the
        // panel per-server pair) is PRIMARY — cred=inline
        // or inline auth present — and the shared pairs are
        // fallback only, never overriding inline. The full
        // chain is kept (primary + alt + alt2 + alt3); no
        // pair is dropped as third/fourth any more.
        val certOnly = inline?.isCertOnly == true
        val noShared = credSource.lowercase().trim() in
            setOf("none", "cert", "cert-only", "certonly")
        val perServerPair = if (
            perServerUsername.isNotBlank() &&
            perServerPassword.isNotBlank()
        ) {
            perServerUsername to perServerPassword
        } else {
            null
        }
        val ordered = when {
            certOnly -> listOfNotNull(perServerPair)
            // A panel per-server pair is authoritative for
            // that row (template rows included): trying the
            // shared pairs after it only burns a full auth
            // round-trip per wrong pair on a late connect.
            // Rows without one keep the shared chain, so
            // default shared servers are unchanged.
            perServerPair != null -> listOf(perServerPair)
            noShared -> listOfNotNull(inlinePair)
            else -> listOfNotNull(
                inlinePair, sharedPair, secondShared,
            )
        }.distinct()
        val primaryPair = ordered.firstOrNull()
            ?: if (certOnly || noShared) {
                "" to ""
            } else {
                username to password
            }
        val altPair = ordered.getOrNull(1)
        val alt2Pair = ordered.getOrNull(2)
        val alt3Pair = ordered.getOrNull(3)
        // Fresh whitelist: no stale SSH/DNS fields, icon,
        // note, expiry or HWID from the previous profile.
        val next = resolverWhitelist().copy(
            name = name,
            profileSet = true, profileCustomized = true,
            locked = true, serverProfileId = "default-ovpn",
            profileType = ProfileType.OPENVPN,
            ovpnConfig = config, ovpnMode = mode,
            ovpnProxyHost = proxyHost.trim(),
            ovpnProxyPort = proxyPort.coerceIn(0, 65535),
            ovpnProxyUsername = proxyUsername,
            ovpnProxyPassword = proxyPassword,
            ovpnPayload = payload, ovpnSni = sni.trim(),
            ovpnUsername = primaryPair.first,
            ovpnPassword = primaryPair.second,
            ovpnAltUsername = altPair?.first ?: "",
            ovpnAltPassword = altPair?.second ?: "",
            ovpnAlt2Username = alt2Pair?.first ?: "",
            ovpnAlt2Password = alt2Pair?.second ?: "",
            ovpnAlt3Username = alt3Pair?.first ?: "",
            ovpnAlt3Password = alt3Pair?.second ?: "",
            // Panel flag/icon reach the profile disc: explicit
            // icon wins, shield-flag/blank/glyph + resolved
            // flag becomes flag:XX.
            icon = com.trigco.nitrogen.model.ProfileIcons
                .sanitize(
                    com.trigco.nitrogen.core.ServerIdentityParser
                        .effectiveIcon(icon, flagCode),
                ),
        )
        if (!next.hasUsableCredentials) return false
        applyLibrary(_library.value.replaceEphemeral(next))
        return true
    }

    /**
     * Default DNS selection: same ONE ephemeral slot as OpenVPN
     * servers, locked so domain/key never show or edit anywhere.
     */
    fun createDefaultDnsProfile(
        dns: com.trigco.nitrogen.data.DefaultDnsProfile,
    ): Boolean {
        val domain = dns.domain.trim().lowercase()
        val key = dns.publicKey.trim().lowercase()
        if (!isValidTunnelDomain(domain) ||
            !isValidPublicKey(key)
        ) {
            return false
        }
        val base = dnsSettingsWhitelist()
        val resolver = dns.resolver.trim()
        val knownRecords = RecordTypes.all.map { it.name }.toSet()
        val records = dns.recordTypes
            .map { it.trim().uppercase() }
            .filter { it in knownRecords }
            .toSet()
        // Fresh whitelist + panel icon (previously the
        // previous profile's icon/SSH/OpenVPN fields rode
        // along); records default to recommended, never to
        // a locked base's selection.
        val next = base.copy(
            name = dns.name,
            domain = domain, publicKey = key,
            profileSet = true, profileCustomized = true,
            locked = true, serverProfileId = "default-dns",
            profileType = ProfileType.DNS,
            // Explicit icon wins; shield-flag/blank/glyph
            // + resolved flag becomes flag:XX (v0.8.73,
            // same contract OpenVPN already had).
            icon = com.trigco.nitrogen.model.ProfileIcons
                .sanitize(dns.effectiveIcon),
            resolver = resolver.ifEmpty { base.resolver },
            selectedResolvers = if (resolver.isEmpty()) {
                base.selectedResolvers
            } else {
                base.selectedResolvers + resolver
            },
            resolvers = if (resolver.isEmpty() ||
                base.resolvers.any {
                    it.address.equals(resolver, ignoreCase = true)
                }
            ) {
                base.resolvers
            } else {
                base.resolvers + ResolverEntry(
                    name = resolver, address = resolver, custom = true,
                )
            },
            recordTypes = records.ifEmpty { base.recordTypes },
        )
        if (!next.hasUsableCredentials) return false
        applyLibrary(_library.value.replaceEphemeral(next))
        return true
    }

    /**
     * Replaces the current profile with an imported `.nit` profile.
     * Bypasses the locked guard on purpose: importing (plain or
     * locked) is the way out of / into a locked profile. Caller is
     * responsible for disconnecting first if connected.
     */
    fun importProfile(
        profile: TunnelProfile,
        replaceCurrent: Boolean = false,
        suggestedName: String? = null,
    ) {
        val imported = profile.copy(
            id = "",
            profileSet = true,
            profileCustomized = true,
        )
        applyLibrary(
            if (replaceCurrent && _library.value.profiles.isNotEmpty()) {
                _library.value.replaceActive(imported, suggestedName)
            } else {
                _library.value.add(imported, suggestedName)
            },
        )
    }

    /** Removes the active profile (library falls back to next). */
    fun resetToDefaultProfile() {
        val activeId = _library.value.activeId
        if (activeId.isNotEmpty()) deleteProfile(activeId)
    }

    /** Drag reorder resolvers; order persists and drives rotation. */
    fun reorderResolvers(fromAddress: String, toAddress: String) = update { profile ->
        val list = profile.resolvers.toMutableList()
        val from = list.indexOfFirst { it.address == fromAddress }
        val to = list.indexOfFirst { it.address == toAddress }
        if (from < 0 || to < 0 || from == to) profile else {
            val item = list.removeAt(from); list.add(to, item)
            profile.copy(resolvers = list)
        }
    }

    /**
     * SOCKS toggle kept for compatibility; the real path is
     * [com.trigco.nitrogen.core.TunnelController] (v0.8.16), shared
     * with the tile/shortcuts/notification so guards never drift.
     */
    fun toggleConnection() {
        viewModelScope.launch {
            com.trigco.nitrogen.core.TunnelController.toggle(
                getApplication(), profileOverride = _profile.value,
            )
        }
    }

    /**
     * Connect the active profile, waiting out any tunnel that is
     * still tearing down first. The old server-tap path fired
     * disconnect + toggle back-to-back: toggle saw the tunnel
     * still active and disconnected instead of connecting.
     */
    fun connectWhenInactive() {
        viewModelScope.launch {
            val controller =
                com.trigco.nitrogen.core.TunnelController
            if (controller.isAnyActive()) {
                controller.disconnect(getApplication())
                controller.awaitInactive()
            }
            controller.connect(
                getApplication(), profileOverride = _profile.value,
            )
        }
    }
}
