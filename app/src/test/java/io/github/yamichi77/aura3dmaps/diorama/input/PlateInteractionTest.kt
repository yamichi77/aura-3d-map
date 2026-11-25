package io.github.yamichi77.aura3dmaps.diorama.input

import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaProjection
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaView
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlateInteractionTest {
    private val center = LatLng(35.6812, 139.7671)

    @Test
    fun pixelsMapToTableAxesAndUnprojectUsingScaleAndRotation() {
        val surface = PlatePitch.FLAT.surface(Vec2(610.0, 310.0), 820, 820)
        val ground = checkNotNull(PlatePitch.FLAT.ground(surface, null))
        assertEquals(0.2, ground.x, 1e-10)
        assertEquals(-0.1, ground.y, 1e-10)
        assertEquals(0.002, surface.y, 1e-10)
        for ((rotation, east, north) in listOf(Triple(0.0, 150.0, 75.0), Triple(90.0, 75.0, -150.0))) {
            val projection = DioramaProjection(DioramaView(center, 300.0, rotation))
            val enu = GeoMath.toEnu(center, projection.positionAt(ground))
            assertEquals(east, enu.east, 1e-6)
            assertEquals(north, enu.north, 1e-6)
        }
        val wide = DioramaProjection(DioramaView(center, 600.0, 90.0))
        assertEquals(150.0, GeoMath.toEnu(center, wide.positionAt(ground)).east, 1e-6)
    }

    @Test
    fun tiltedPointIsProjectedFromTheEyeOntoTheGround() {
        val point = PlatePitch.TILTED.surface(Vec2(450.0, 300.0), 820, 820)
        val eye = Vec3(0.0, 0.50, 0.95)
        val ground = checkNotNull(PlatePitch.TILTED.ground(point, eye)).atHeight(0.0)
        assertEquals(0.0, ((ground - eye).cross(point - eye)).length(), 1e-10)
        assertNull(PlatePitch.TILTED.ground(point, null))
    }

    @Test
    fun oldCenterMovesOneForOneWithTheHandEvenOnARotatedMap() {
        val delta = Vec2(0.012, -0.02)
        for (rotation in listOf(0.0, 90.0, -45.0)) {
            val view = DioramaView(center, 300.0, rotation)
            val shifted = DioramaProjection(view).centerAfterDrag(delta)
            val oldCenter = DioramaProjection(view.copy(center = shifted)).project(center)
            assertEquals(delta.x, oldCenter.x, 1e-9)
            assertEquals(delta.y, oldCenter.z, 1e-9)
        }
    }

    @Test
    fun holdRequiresEightHundredMillisAndLessThanFifteenMillimeters() {
        val held = PlateGestureState(100)
        assertEquals(PlateGesture.PRESS, held.update(899, 0.0149))
        assertEquals(PlateGesture.HOLD, held.update(900, 0.0149))
        assertEquals(PlateGesture.HOLD, held.update(1_000, 0.020))
        val dragged = PlateGestureState(100)
        assertEquals(PlateGesture.DRAG, dragged.update(101, 0.015))
        assertEquals(PlateGesture.DRAG, dragged.update(901, 0.001))
    }
}
