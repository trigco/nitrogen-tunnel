package com.trigco.nitrogen

import com.trigco.nitrogen.model.ProfileMigration
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.isValidPublicKey
import com.trigco.nitrogen.model.isValidTunnelDomain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.8.15 no-default-profile migration (owner rule). */
class ProfileMigrationTest {

    private val factory = TunnelProfile(
        domain = ProfileMigration.FACTORY_DOMAIN,
        publicKey = ProfileMigration.FACTORY_PUBLIC_KEY,
    )

    @Test
    fun freshInstallIsEmpty() {
        val fresh = TunnelProfile()
        assertEquals("", fresh.domain)
        assertEquals("", fresh.publicKey)
        assertFalse(fresh.profileSet)
        assertFalse(fresh.isConfigured)
        assertNull(ProfileMigration.migrate(null))
    }

    @Test
    fun untouchedFactoryBecomesUnset() {
        val migrated = ProfileMigration.migrate(factory)!!
        assertEquals("", migrated.domain)
        assertEquals("", migrated.publicKey)
        assertFalse(migrated.profileSet)
        assertFalse(migrated.isConfigured)
    }

    @Test
    fun untouchedFactoryKeepsOtherSettings() {
        val stored = factory.copy(
            resolver = "1.1.1.1",
            selectedResolvers = setOf("1.1.1.1"),
            recordTypes = setOf("TXT"),
        )
        val migrated = ProfileMigration.migrate(stored)!!
        assertEquals("1.1.1.1", migrated.resolver)
        assertEquals(setOf("TXT"), migrated.recordTypes)
        assertFalse(migrated.isConfigured)
    }

    @Test
    fun factoryCaseAndWhitespaceStillUntouched() {
        val stored = factory.copy(
            domain = " V.Nitrogen.Bond ",
            publicKey = ProfileMigration.FACTORY_PUBLIC_KEY.uppercase(),
        )
        assertFalse(ProfileMigration.migrate(stored)!!.isConfigured)
    }

    @Test
    fun ownDomainPreserved() {
        val stored = factory.copy(domain = "tunnel.example.com")
        val migrated = ProfileMigration.migrate(stored)!!
        assertEquals("tunnel.example.com", migrated.domain)
        assertTrue(migrated.profileSet)
        assertTrue(migrated.isConfigured)
    }

    @Test
    fun ownKeyPreserved() {
        val stored = factory.copy(publicKey = "a".repeat(64))
        val migrated = ProfileMigration.migrate(stored)!!
        assertEquals("a".repeat(64), migrated.publicKey)
        assertTrue(migrated.isConfigured)
    }

    @Test
    fun manuallyReenteredFactoryPreserved() {
        // Same values, but provenance says the owner entered them.
        val stored = factory.copy(profileCustomized = true)
        val migrated = ProfileMigration.migrate(stored)!!
        assertEquals(ProfileMigration.FACTORY_DOMAIN, migrated.domain)
        assertTrue(migrated.isConfigured)
    }

    @Test
    fun importedFactoryPreserved() {
        val stored = factory.copy(
            profileSet = true,
            profileCustomized = true,
        )
        assertTrue(ProfileMigration.migrate(stored)!!.isConfigured)
    }

    @Test
    fun lockedImportedPreserved() {
        val stored = factory.copy(locked = true)
        val migrated = ProfileMigration.migrate(stored)!!
        assertTrue(migrated.locked)
        assertTrue(migrated.isConfigured)
    }

    @Test
    fun serverLockedPreserved() {
        val stored = factory.copy(serverProfileId = "abc123")
        assertTrue(ProfileMigration.migrate(stored)!!.isConfigured)
    }

    @Test
    fun partialEntryKeptButNotConnectable() {
        val stored = TunnelProfile(domain = "tunnel.example.com")
        val migrated = ProfileMigration.migrate(stored)!!
        assertEquals("tunnel.example.com", migrated.domain)
        assertFalse(migrated.profileSet)
        assertFalse(migrated.isConfigured)
    }

    @Test
    fun validationHelpers() {
        assertTrue(isValidTunnelDomain("tunnel.example.com"))
        assertTrue(isValidTunnelDomain("a.b.co"))
        assertFalse(isValidTunnelDomain("https://tunnel.example.com"))
        assertFalse(isValidTunnelDomain("no-dot"))
        assertFalse(isValidTunnelDomain("has space.example.com"))
        assertFalse(isValidTunnelDomain(""))
        assertTrue(isValidPublicKey("a".repeat(64)))
        assertTrue(isValidPublicKey("0123456789abcdef".repeat(4)))
        assertFalse(isValidPublicKey("a".repeat(63)))
        assertFalse(isValidPublicKey("g".repeat(64)))
        assertFalse(isValidPublicKey(""))
    }
}
