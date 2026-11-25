package io.github.yamichi77.aura3dmaps.diorama.input

import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PinPickerTest {
    private val eye = Vec3(0.0, 0.5, 0.0)

    @Test
    fun picksStraightDownAndEnforcesTheTwoAndAHalfCentimeterBoundary() {
        val atLimit = pin("limit", 0.025, 0.0)
        assertEquals(atLimit, PinPicker.pickThrough(eye, Vec3.ZERO, listOf(atLimit)))
        assertNull(PinPicker.pickThrough(eye, Vec3.ZERO, listOf(pin("outside", 0.0251, 0.0))))
        val direct = pin("direct", 0.0, 0.0)
        assertEquals(direct, PinPicker.pickThrough(eye, Vec3.ZERO, listOf(atLimit, direct)))
    }

    @Test
    fun angledRayCrossesATallPinsStemBeforeReachingTheGround() {
        val eye = Vec3(0.0, 0.5, 1.0)
        val tall = pin("roof", 0.0, 0.5, 0.23)
        val nearGround = pin("ground", 0.02, 0.0)
        assertEquals(tall, PinPicker.pickThrough(eye, Vec3.ZERO, listOf(nearGround, tall)))
        assertEquals(tall, PinPicker.pickRay(eye, Vec3(0.0, -1.0, -2.0), listOf(tall)))
    }

    @Test
    fun projectsOverlappingPinsInDepthOrderAndIgnoresPinsBehindTheEye() {
        val far = pin("far", 0.0, 0.0)
        val near = pin("near", 0.0, 0.0, 0.15)
        val behind = pin("behind", 0.0, 0.0, 0.60)
        assertEquals(near, PinPicker.pickThrough(eye, Vec3.ZERO, listOf(far, near)))
        assertNull(PinPicker.pickThrough(eye, Vec3.ZERO, listOf(behind)))
    }

    private fun pin(id: String, x: Double, z: Double, y: Double = 0.0) =
        PickablePin(id, Vec3(x, y, z), Vec3(x, y + 0.05, z))
}
