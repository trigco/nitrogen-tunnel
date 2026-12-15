package com.trigco.nitrogen

import com.trigco.nitrogen.core.AppLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppLogTest {
    @Before
    fun setUp() {
        AppLog.clear()
    }

    @Test
    fun clearThenRestoreBringsLinesBack() {
        AppLog.add("tunnel", "one")
        AppLog.add("tunnel", "two")
        val snapshot = AppLog.lines.value
        AppLog.clear()
        assertTrue(AppLog.lines.value.isEmpty())
        AppLog.restore(snapshot)
        assertEquals(snapshot, AppLog.lines.value)
    }

    @Test
    fun restoreKeepsLinesLoggedAfterClear() {
        AppLog.add("tunnel", "before")
        val snapshot = AppLog.lines.value
        AppLog.clear()
        AppLog.add("tunnel", "after")
        AppLog.restore(snapshot)
        assertEquals(2, AppLog.lines.value.size)
        assertTrue(AppLog.lines.value[0].contains("before"))
        assertTrue(AppLog.lines.value[1].contains("after"))
    }

    @Test
    fun restoreEmptySnapshotIsNoOp() {
        AppLog.add("tunnel", "still here")
        AppLog.restore(emptyList())
        assertEquals(1, AppLog.lines.value.size)
    }
}
