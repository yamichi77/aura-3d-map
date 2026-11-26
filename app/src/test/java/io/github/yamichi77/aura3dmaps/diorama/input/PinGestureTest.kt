package io.github.yamichi77.aura3dmaps.diorama.input

import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinGestureTest {
    @Test
    fun hitBoxFollowsTheHeadAndExtendsThreeCentimetersEachWay() {
        val head = Vec3(0.12, 0.1, -0.2)
        val center = PinHitBox.center(head, 0.003)
        assertEquals(head.x, center.x, 0.0)
        assertEquals(head.y + 0.003, center.y, 1e-9)
        assertEquals(head.z, center.z, 0.0)
        val mesh = PinHitBox.meshData()
        val bounds = mesh.bounds()
        assertEquals(12, mesh.triangleCount)
        for ((corner, extent) in listOf(bounds.min to -0.03, bounds.max to 0.03)) {
            assertEquals(extent, corner.x, 1e-8)
            assertEquals(extent, corner.y, 1e-8)
            assertEquals(extent, corner.z, 1e-8)
        }
    }

    @Test
    fun hoverEntersAndLeavesWithoutStartingAPress() {
        val gesture = PinGesture()
        gesture.hover(true)
        assertTrue(gesture.hovered)
        assertFalse(gesture.up(200, Vec3.ZERO))
        gesture.hover(false)
        assertFalse(gesture.hovered)
        gesture.hover(true)
        gesture.cancel()
        assertFalse(gesture.hovered)
    }

    @Test
    fun selectsWithinSixHundredMillisAndTwoCentimeters() {
        val gesture = PinGesture()
        gesture.down(100, Vec3.ZERO)
        gesture.hover(false)
        assertTrue(gesture.up(700, Vec3(0.02, 0.0, 0.0)))
        assertFalse(gesture.up(701, Vec3.ZERO))
        gesture.down(900, Vec3.ZERO)
        assertFalse(gesture.up(1501, Vec3.ZERO))
        gesture.down(2000, Vec3.ZERO)
        assertFalse(gesture.up(2010, Vec3(0.021, 0.0, 0.0)))
        gesture.down(2100, Vec3.ZERO)
        gesture.move(Vec3(0.021, 0.0, 0.0))
        assertFalse(gesture.up(2140, Vec3.ZERO))
        gesture.down(2300, Vec3.ZERO)
        gesture.move(null)
        assertFalse(gesture.up(2350, Vec3.ZERO))
    }
}
