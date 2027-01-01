package com.trigco.nitrogen

import org.junit.Assert.assertTrue
import org.junit.Test

/** Provider-shaped .ovpn corpus matrix; see [OpenVpnCorpus]. */
class OpenVpnCorpusTest {
    @Test
    fun corpusMatrixPasses() {
        val failures = OpenVpnCorpus.runAll()
        assertTrue(
            "corpus failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
