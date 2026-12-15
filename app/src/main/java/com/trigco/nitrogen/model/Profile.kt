package com.trigco.nitrogen.model

enum class Transport { UDP, TCP, DOH, DOT }
enum class TunnelMode { SOCKS, VPN }

/** One DNS resolver the user can pick for tunnel traffic. */
data class ResolverEntry(
    val name: String,
    val address: String,
    /** True for user-added resolvers (deletable); false for built-in presets. */
    val custom: Boolean = false,
)

data class TunnelProfile(
    val name: String = "Nitrogen (SOCKS)",
    val domain: String = "v.nitrogen.bond",
    val publicKey: String =
        "66202ea88608386a234708d20d3d265ac54598b4e1131d87131028036b54fe39",
    /**
     * Primary resolver address. Kept as a plain string for compatibility
     * with the engine config; always one of [selectedResolvers] when that
     * set is non-empty (the ViewModel keeps them in sync).
     */
    val resolver: String = "8.8.8.8",
    /** All known resolvers: built-in presets plus user-added customs. */
    val resolvers: List<ResolverEntry> = Resolvers.presetEntries,
    /**
     * Addresses of the resolvers selected for rotation / failover.
     * The engine should try [resolver] first, then the rest of these.
     */
    val selectedResolvers: Set<String> = setOf("8.8.8.8", "1.1.1.1"),
    val transport: Transport = Transport.UDP,
    val mode: TunnelMode = TunnelMode.VPN,
    /** Multi-select: the engine rotates / fails over across these types. */
    val recordTypes: Set<String> = RecordTypes.recommended,
    /**
     * User-starred record types. Favorites are shown first, tried
     * first when connecting, and are what the "Recommended" chip
     * selects once the user has starred anything.
     */
    val favoriteRecordTypes: Set<String> = emptySet(),
    /**
     * Tunnel MTU cap sent to the engine as "mtu" in the config JSON.
     * 0 = Auto: the engine adapts per session/resolver, trying
     * 1400 -> 1232 -> 1000 -> 512 until one works (some resolvers
     * only pass small answers, e.g. 512, others handle 1000/1400).
     * A fixed value (512/1000/1232/1400) caps every session at it;
     * the engine may still step below the cap when a session
     * connects but downstream data does not flow (local/ISP
     * resolvers that truncate or filter large answers). The status
     * line names the reason per resolver, e.g.
     * "192.168.1.1:53:0B/s(no-data q=340 empty=210 trunc=12 ...)".
     */
    val mtu: Int = MTU_AUTO,
    /**
     * True for a profile imported from a locked `.nit` file: every
     * field above stays hidden in the UI, nothing is editable, and
     * it can only be re-exported locked. Connecting still works.
     * Defaults false so profiles saved before this field existed
     * load unchanged.
     */
    val locked: Boolean = false,
) {
    /** MTU for the Android TUN interface: Auto uses the max, 1400. */
    fun effectiveTunMtu(): Int = if (mtu == MTU_AUTO) MTU_MAX else mtu

    /** Selected resolver entries, primary first. Falls back to [resolver]. */
    fun activeResolvers(): List<ResolverEntry> {
        val selected = resolvers.filter { it.address in selectedResolvers }
        if (selected.isEmpty()) {
            return listOf(ResolverEntry(name = "Primary", address = resolver))
        }
        return selected.sortedByDescending { it.address == resolver }
    }
}

/** MTU setting values: [MTU_AUTO] plus the fixed caps the UI offers. */
const val MTU_AUTO = 0
const val MTU_MAX = 1400
val MTU_OPTIONS = listOf(MTU_AUTO, 512, 1000, 1232, 1400)

object Resolvers {
    val presets = listOf(
        "8.8.8.8" to "Google",
        "8.8.4.4" to "Google secondary",
        "1.1.1.1" to "Cloudflare",
        "1.0.0.1" to "Cloudflare secondary",
        "9.9.9.9" to "Quad9",
        "208.67.222.222" to "OpenDNS",
        "94.140.14.14" to "AdGuard",
    )

    val presetEntries: List<ResolverEntry> =
        presets.map { (address, name) -> ResolverEntry(name = name, address = address) }
}
