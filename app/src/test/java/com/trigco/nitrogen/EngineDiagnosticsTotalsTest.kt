package com.trigco.nitrogen

import com.trigco.nitrogen.core.EngineDiagnostics
import com.trigco.nitrogen.core.SessionDiag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v0.8.16 notification speeds: totals aggregation behind the
 * down-rate label and the derived up-rate (bytesUp deltas).
 */
class EngineDiagnosticsTotalsTest {

    private fun session(
        bytesUp: Long,
        bytesDown: Long,
        throughputBps: Long,
    ) = SessionDiag(
        record = "TXT",
        resolvers = listOf("8.8.8.8"),
        mtu = 1232,
        latencyMs = 40,
        throughputBps = throughputBps,
        bytesUp = bytesUp,
        bytesDown = bytesDown,
        pipes = emptyList(),
    )

    @Test
    fun emptySessionsHaveNoTotals() {
        assertNull(EngineDiagnostics.totalsOf(emptyList()))
    }

    @Test
    fun totalsSumAcrossSessions() {
        val totals = EngineDiagnostics.totalsOf(
            listOf(
                session(bytesUp = 1_000, bytesDown = 5_000, throughputBps = 300),
                session(bytesUp = 2_500, bytesDown = 7_500, throughputBps = 700),
            ),
        )!!
        assertEquals(3_500L, totals.bytesUp)
        assertEquals(12_500L, totals.bytesDown)
        assertEquals(1_000L, totals.downBps)
    }

    @Test
    fun totalsParseFromDiagnosticsJson() {
        val json = """
            {"v":1,"sessions":[
              {"record":"TXT","resolvers":["8.8.8.8"],"mtu":1232,
               "latencyMs":40,"throughputBps":3000000,
               "bytesUp":12345,"bytesDown":67890,"pipes":[]}
            ]}
        """.trimIndent()
        val totals = EngineDiagnostics.totalsOf(
            EngineDiagnostics.parseSessions(json),
        )!!
        assertEquals(12_345L, totals.bytesUp)
        assertEquals(67_890L, totals.bytesDown)
        assertEquals(3_000_000L, totals.downBps)
    }
}
