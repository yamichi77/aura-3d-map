package io.github.yamichi77.aura3dmaps.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArCompassTurnTest {
    @Test
    fun recordsPeakClockwiseTurnAcrossYawWrapAndIgnoresTrackingGaps() {
        val turn = ArCompassTurn(null)
        turn.observe(null)
        assertNull(turn.after)
        listOf(-165.0, 170.0, null, 105.0, 120.0).forEach(turn::observe)
        assertEquals(-165.0, checkNotNull(turn.before), 1e-9)
        assertEquals(105.0, checkNotNull(turn.after), 1e-9)
        assertEquals(90.0, checkNotNull(turn.peakTurn), 1e-9)
    }

    @Test
    fun keepsMeasuredValuesWhenTurnIsTooSmallOrLeftward() {
        val turn = ArCompassTurn(15.0)
        turn.observe(53.0)
        turn.observe(null)
        assertEquals(53.0, checkNotNull(turn.after), 1e-9)
        assertEquals(-38.0, checkNotNull(turn.peakTurn), 1e-9)
    }
}
