package io.github.yamichi77.aura3dmaps.ar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArHandRayPickTest {
    private val hand = Vec3(0.42, -0.3, -0.57)
    private val direction = Vec3(0.0, 0.0, -1.0)
    private val locked = placement("locked", 14.0, eye = hand)

    @Test
    fun usesHandOriginAndSelectsClosestAngleAheadOfLockOn() {
        val boundary = placement("edge", 4.0, eye = hand)
        val near = placement("near", -1.25, eye = hand)
        assertEquals("near", pickFromHandRay(listOf(locked, boundary, near), hand, direction, locked.id).pinId)
        val edgePick = pickFromHandRay(listOf(locked, boundary), hand, direction, locked.id)
        assertEquals("edge", edgePick.pinId)
        assertEquals(4.0, checkNotNull(edgePick.angleToNearest), 1e-9)
    }

    @Test
    fun outsideFourDegreesFallsBackOnlyToAVisibleLock() {
        val outside = placement("outside", 4.01, eye = hand)
        val pins = listOf(outside, locked)
        assertEquals("locked", pickFromHandRay(pins, hand, direction, locked.id).pinId)
        assertNull(pickFromHandRay(pins, hand, direction, null).pinId)
        assertNull(pickFromHandRay(listOf(outside), hand, direction, locked.id).pinId)
    }
}
