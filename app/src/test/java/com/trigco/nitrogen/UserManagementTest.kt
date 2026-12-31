package com.trigco.nitrogen

import com.trigco.nitrogen.core.UsageDelta
import com.trigco.nitrogen.data.Hwid
import com.trigco.nitrogen.data.PanelSubscription
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserManagementTest {

    @Test
    fun deviceCodeIsSha256OfCompactHwid() {
        // Matches the panel worker: hex(sha256(hwid)) where the
        // hwid is the compact uppercase form the app sends.
        assertEquals(
            "cd6c1f7d1dc6717d6371d2647910ca71ba3bf0b611083d322466b8843b4285b6",
            Hwid.deviceCode("0123456789ABCDEF0123456789ABCDEF"),
        )
        assertEquals("", Hwid.deviceCode(""))
        assertEquals("", Hwid.deviceCode(null))
    }

    @Test
    fun usageDeltaNeverDoubleCounts() {
        // First observation: everything is new.
        assertEquals(100L, UsageDelta.delta(100, 0))
        // Normal growth: only the difference.
        assertEquals(50L, UsageDelta.delta(150, 100))
        // No growth: nothing.
        assertEquals(0L, UsageDelta.delta(100, 100))
        // Counter reset (new session): current is all new,
        // the already-reported 100 is not counted again.
        assertEquals(30L, UsageDelta.delta(30, 100))
        // Zero current never goes negative.
        assertEquals(0L, UsageDelta.delta(0, 100))
    }

    @Test
    fun subscriptionLimitAndExpiry() {
        val sub = PanelSubscription(
            plan = "Premium",
            expiry = "2027-01-12",
            bandwidthLimitGB = 10.0,
            usedBytes = 5L * 1_073_741_824L,
        )
        assertEquals(10L * 1_073_741_824L, sub.limitBytes)
        assertFalse(sub.limitReached)
        assertEquals(0.5f, sub.usedFraction()!!, 0.001f)
        // Date-only expiry runs to the end of that day (UTC).
        assertFalse(sub.isExpired(1_799_000_000_000L))
        assertTrue(sub.isExpired(1_800_000_000_000L))

        val full = sub.copy(usedBytes = sub.limitBytes)
        assertTrue(full.limitReached)
        assertEquals(1f, full.usedFraction()!!, 0.001f)

        val unlimited = PanelSubscription(plan = "Free")
        assertEquals(0L, unlimited.limitBytes)
        assertFalse(unlimited.limitReached)
        assertNull(unlimited.usedFraction())
        assertFalse(unlimited.isExpired(Long.MAX_VALUE / 2))
    }

    @Test
    fun freeCardPredicate() {
        assertFalse(PanelSubscription(plan = "Free", usedBytes = 2048).isMeaningful)
        assertFalse(PanelSubscription(plan = "free").isMeaningful)
        assertFalse(PanelSubscription().isMeaningful)
        assertTrue(PanelSubscription(plan = "Premium").isMeaningful)
        assertTrue(PanelSubscription(plan = "Free", expiry = "2027-01-01").isMeaningful)
        assertTrue(PanelSubscription(plan = "Free", bandwidthLimitGB = 5.0).isMeaningful)
        assertTrue(PanelSubscription(banned = true).isMeaningful)
    }

    @Test
    fun bannedSubscriptionCarriesReason() {
        val banned = PanelSubscription(
            banned = true,
            reason = "Abuse",
            banExpiry = "2027-02-01",
        )
        assertTrue(banned.banned)
        assertTrue(banned.accessBlocked)
        assertEquals("Abuse", banned.reason)
        assertEquals("2027-02-01", banned.banExpiry)
    }

    @Test
    fun disabledIsAccessBlocked() {
        val disabled = PanelSubscription(disabled = true)
        assertTrue(disabled.accessBlocked)
        assertTrue(disabled.isMeaningful)
        assertFalse(PanelSubscription(plan = "Free").accessBlocked)
    }
}
