package com.trigco.nitrogen.core

/**
 * WireGuard failure stages (v0.8.73). Every connect failure is
 * named by the stage that actually failed — resolve /
 * handshake-timeout / probe / config / tun — instead of the old
 * generic "Connection failed. Locked profile details are
 * hidden.", which hid the one fact needed to act (Md's
 * screenshot: Connecting 00:20, 0 B/s = handshake never
 * completed, nothing said so).
 *
 * Stage names and messages are secret-free by construction:
 * they never embed endpoint, hostname, key or config text, so
 * they are shown verbatim for locked profiles too. Pure logic
 * (no Android, no Go AAR) so unit tests cover the mapping.
 */
enum class WgStage(val wire: String) {
    RESOLVE("resolve"),
    HANDSHAKE_TIMEOUT("handshake-timeout"),
    PROBE("probe"),
    CONFIG("config"),
    TUN("tun"),
    STOPPED("stopped"),
    UNKNOWN("unknown"),
}

/**
 * Stage-named WireGuard failure. [txBytes]/[rxBytes] are the
 * last byte-total snapshot taken while the Go device was still
 * alive (after it throws, the device is closed and totals are
 * gone); -1 = no snapshot. Counters only — never secrets.
 */
class WgStageException(
    val stage: WgStage,
    message: String,
    val txBytes: Long = -1L,
    val rxBytes: Long = -1L,
    cause: Throwable? = null,
) : Exception(message, cause)

object WireGuardStages {

    /** Max A-record attempts per connect (each is a full
     *  handshake wait; more would hang the UI for minutes). */
    const val MAX_ATTEMPTS = 8

    /** Handshake wait for one attempt: the historical 20 s for
     *  a single candidate; 10 s when several A records will be
     *  tried, so the whole retry set stays bounded. WireGuard
     *  retransmits the initiation every ~5 s, so 10 s still
     *  gives a live endpoint two chances. */
    fun attemptTimeoutSeconds(attempts: Int): Long =
        if (attempts <= 1) 20L else 10L

    /** Attempts for per-peer candidate counts: the widest peer
     *  drives the loop, clamped to [MAX_ATTEMPTS]. */
    fun attemptCount(candidateCounts: List<Int>): Int =
        (candidateCounts.maxOrNull() ?: 1).coerceIn(1, MAX_ATTEMPTS)

    /**
     * Map a Go engine error message to its stage. Go messages
     * are fixed strings (mobile/wireguard.go) and carry no
     * endpoint/key, so matching on them is safe; anything
     * unrecognised is UNKNOWN, never guessed into a stage.
     */
    fun fromGoMessage(message: String?): WgStage {
        val m = message.orEmpty().lowercase()
        return when {
            "handshake timeout" in m -> WgStage.HANDSHAKE_TIMEOUT
            "no data through tunnel" in m ||
                "data-probe" in m || "data probe" in m ->
                WgStage.PROBE
            "config rejected" in m -> WgStage.CONFIG
            "wireguard tun" in m || "wireguard up" in m ||
                "tun device" in m || "permission denied" in m ->
                WgStage.TUN
            "start stopped" in m -> WgStage.STOPPED
            "resolve" in m -> WgStage.RESOLVE
            else -> WgStage.UNKNOWN
        }
    }

    /**
     * User-facing Bangla + English message for a stage.
     * Secret-free: safe for locked profiles. The handshake
     * message names the honest carrier-UDP possibility and the
     * WiFi test that separates carrier blocking from a dead
     * server/key — it does not claim which one it is.
     */
    fun userMessage(stage: WgStage): String = when (stage) {
        WgStage.RESOLVE ->
            "সার্ভারের ঠিকানা পাওয়া যায়নি (stage=resolve: " +
                "DNS lookup failed) — নেটওয়ার্ক চেক করে আবার " +
                "চেষ্টা করুন।"
        WgStage.HANDSHAKE_TIMEOUT ->
            "WireGuard handshake হয়নি (stage=handshake-timeout) " +
                "— ক্যারিয়ার UDP ব্লক করতে পারে, সার্ভার বন্ধ " +
                "থাকতে পারে, বা কী মিলছে না। WiFi-তে একবার " +
                "টেস্ট করুন: WiFi-তে চললে সমস্যা ক্যারিয়ারের।"
        WgStage.PROBE ->
            "Handshake হয়েছে কিন্তু ডেটা যাচ্ছে না " +
                "(stage=probe: no data through tunnel) — " +
                "সার্ভারের forwarding / AllowedIPs সমস্যা " +
                "হতে পারে।"
        WgStage.CONFIG ->
            "WireGuard কনফিগে সমস্যা (stage=config) — " +
                "প্রোফাইলটি আবার ইমপোর্ট করে চেষ্টা করুন।"
        WgStage.TUN ->
            "VPN ইন্টারফেস তৈরি হয়নি (stage=tun) — VPN " +
                "permission চেক করে আবার চেষ্টা করুন।"
        WgStage.STOPPED ->
            "সংযোগ বন্ধ করা হয়েছে (stage=stopped)।"
        WgStage.UNKNOWN ->
            "WireGuard সংযোগ হয়নি (stage=unknown) — Logs " +
                "ট্যাবে stage লাইনটি দেখুন।"
    }

    /**
     * One-line tx/rx verdict for AppLog (counters only). This
     * is the split that tells the next debug step apart:
     * tx=0 nothing ever left the device; tx>0 rx=0 packets
     * left and nothing came back (UDP block / dead endpoint /
     * key mismatch — indistinguishable from here, said so);
     * rx>0 with no handshake means replies arrived but did
     * not authenticate; probe failure after a handshake is
     * forwarding/AllowedIPs on the server.
     */
    fun snapshotVerdict(stage: WgStage, tx: Long, rx: Long): String =
        when {
            tx < 0L || rx < 0L -> "no-snapshot"
            stage == WgStage.PROBE ->
                "handshake-ok-probe-fail: server forwarding/" +
                    "AllowedIPs"
            tx == 0L ->
                "tx=0: no packet left the device " +
                    "(bind/protect/engine)"
            rx == 0L ->
                "tx>0 rx=0: UDP blocked, endpoint down, or " +
                    "key mismatch"
            stage == WgStage.HANDSHAKE_TIMEOUT ->
                "rx>0 no-handshake: replies did not " +
                    "authenticate (key/PSK mismatch?)"
            else -> "tx/rx both moved"
        }

    /** AppLog line for a failed attempt; counters + stage only. */
    fun failureLogLine(
        stage: WgStage,
        attempt: Int,
        attempts: Int,
        tx: Long,
        rx: Long,
    ): String =
        "stage=${stage.wire} result=fail " +
            "attempt=$attempt/$attempts tx=$tx rx=$rx " +
            "verdict=${snapshotVerdict(stage, tx, rx)}"
}
