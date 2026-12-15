package com.trigco.nitrogen

import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.Resolvers
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResolversTest {
    @Test
    fun robiResolversBuiltIn() {
        val robi = Resolvers.presetEntries.filter { it.group == "Robi" }
        assertEquals(
            listOf("Robi1", "Robi2", "Robi3"),
            robi.map { it.name },
        )
        assertEquals(
            listOf("58.145.191.174", "58.145.184.102", "103.25.250.54"),
            robi.map { it.address },
        )
        assertTrue(robi.none { it.custom })
    }

    @Test
    fun mergeAddsBuiltInsToOldSavedListKeepingCustomsAndSelection() {
        // Pre-Robi saved list: old built-ins + one custom.
        val saved = listOf(
            ResolverEntry("Google", "8.8.8.8"),
            ResolverEntry("Mine", "203.0.113.53", custom = true),
        )
        val merged = Resolvers.mergeBuiltIns(saved)
        assertTrue(merged.any { it.name == "Robi1" })
        assertTrue(merged.any { it.name == "Mine" && it.custom })
        assertEquals(
            merged.size,
            merged.distinctBy { it.address }.size,
        )
        // Existing selection by address still resolves, primary first.
        val profile = TunnelProfile(
            resolver = "203.0.113.53",
            resolvers = merged,
            selectedResolvers = setOf("8.8.8.8", "203.0.113.53"),
        )
        assertEquals(
            listOf("203.0.113.53", "8.8.8.8"),
            profile.activeResolvers().map { it.address },
        )
    }

    @Test
    fun mergeCollapsesCustomDuplicateOfBuiltIn() {
        val saved = listOf(
            ResolverEntry("My Robi", "58.145.191.174", custom = true),
        )
        val merged = Resolvers.mergeBuiltIns(saved)
        val matches = merged.filter { it.address == "58.145.191.174" }
        assertEquals(1, matches.size)
        assertEquals("Robi1", matches.single().name)
    }
}
