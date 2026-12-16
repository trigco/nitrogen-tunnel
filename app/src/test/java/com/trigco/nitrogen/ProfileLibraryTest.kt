package com.trigco.nitrogen

import com.trigco.nitrogen.model.ProfileLibrary
import com.trigco.nitrogen.model.TunnelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileLibraryTest {
    private fun plain(name: String) = TunnelProfile(
        name = name,
        domain = "t.example.com",
        publicKey = "a".repeat(64),
        profileSet = true,
        profileCustomized = true,
    )

    @Test
    fun migrationSingleBecomesFirstActive() {
        val library = ProfileLibrary.fromSingle(plain("One"))
        assertEquals(1, library.profiles.size)
        assertEquals("One", library.active?.name)
        assertTrue(library.activeId.isNotBlank())
        assertEquals(0, ProfileLibrary.fromSingle(TunnelProfile()).profiles.size)
        assertNull(ProfileLibrary.fromSingle(null).active)
    }

    @Test
    fun importAddsInsteadOfReplacing() {
        var library = ProfileLibrary.fromSingle(plain("First"))
        library = library.add(plain("Second"))
        assertEquals(2, library.profiles.size)
        assertEquals("Second", library.active?.name)
        assertEquals("First", library.profiles[0].name)
    }

    @Test
    fun replaceActiveKeepsSlotAndOthers() {
        var library = ProfileLibrary.fromSingle(plain("First"))
            .add(plain("Second"))
        val secondId = library.activeId
        library = library.replaceActive(plain("Replacement"))
        assertEquals(2, library.profiles.size)
        assertEquals(secondId, library.activeId)
        assertEquals("Replacement", library.active?.name)
        assertEquals("First", library.profiles[0].name)
    }

    @Test
    fun switchRenameDeleteFallback() {
        var library = ProfileLibrary.fromSingle(plain("First"))
            .add(plain("Second"))
        val firstId = library.profiles[0].id
        library = library.switchTo(firstId).rename(firstId, "Renamed")
        assertEquals("Renamed", library.active?.name)
        library = library.delete(firstId)
        assertEquals(1, library.profiles.size)
        assertEquals("Second", library.active?.name)
        library = library.delete(library.activeId)
        assertEquals(0, library.profiles.size)
        assertNull(library.active)
    }

    @Test
    fun duplicatePlainOnly() {
        var library = ProfileLibrary.fromSingle(plain("First"))
        library = library.duplicate(library.activeId)
        assertEquals(2, library.profiles.size)
        assertEquals("First copy", library.profiles[1].name)
        assertNotEquals(library.profiles[0].id, library.profiles[1].id)

        val locked = ProfileLibrary.fromSingle(
            plain("Locked").copy(locked = true),
        )
        assertEquals(1, locked.duplicate(locked.activeId).profiles.size)
    }

    @Test
    fun suggestedFileNameUsedAndUniquified() {
        var library = ProfileLibrary.fromSingle(plain("Robi pack"))
        library = library.add(
            plain("My profile").copy(locked = true),
            suggestedName = "Robi_pack.nit",
        )
        assertEquals("Robi pack 2", library.active?.name)
    }
}
