package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.heading.ManualAlignment
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArUiPlacementTest {
    private val eye = Vec3(2.0, 1.7, -4.0)

    @Test
    fun consoleSitsInHorizontalForwardAndCalibrationSitsAboveIt() {
        val console = ArUiPlacement.console(eye, -90.0)
        assertEquals(eye.x + 0.75, console.position.x, 1e-9)
        assertEquals(eye.y - 0.55, console.position.y, 1e-9)
        assertEquals(eye.z, console.position.z, 1e-9)
        assertEquals(-90.0, console.yawDegrees, 1e-9)
        assertEquals(console.position.y + 0.25, console.above(0.25).position.y, 1e-9)
        val notice = ArUiPlacement.notice(eye, -90.0).position - eye
        assertEquals(1.5, notice.length(), 1e-9)
        assertEquals(90.0, bearing(notice), 1e-9)
        assertEquals(-10.0, elevation(notice), 1e-9)
    }

    @Test
    fun consoleRelocatesAtThreeHorizontalMetersAfterTwoSecondsBelowSpeedLimit() {
        val relocation = ArConsoleRelocation()
        val center = Vec3.ZERO
        fun sample(x: Double, millis: Long) = relocation.shouldRelocate(center, Vec3(x, 9.0, 0.0), millis)

        for (time in 0L..2_500L step 500) assertFalse(sample(2.99, time))
        assertFalse(sample(3.5, 3_000))
        assertFalse(sample(3.7, 3_500))
        assertFalse(sample(3.0, 4_000))
        for (time in 4_500L..5_500L step 500) assertFalse(sample(3.0, time))
        assertFalse(sample(3.0, 5_999))
        assertTrue(sample(3.0, 6_000))
    }

    @Test
    fun missingOrRepeatedPositionSamplesCannotTriggerRelocation() {
        val relocation = ArConsoleRelocation()
        val far = Vec3(4.0, 0.0, 0.0)
        val center = Vec3.ZERO
        assertFalse(relocation.shouldRelocate(center, far, 0))
        assertFalse(relocation.shouldRelocate(center, far, 500))
        assertFalse(relocation.shouldRelocate(center, far, 500))
        assertFalse(relocation.shouldRelocate(center, null, 1_000))
        assertFalse(relocation.shouldRelocate(center, far, 1_500))
        assertFalse(relocation.shouldRelocate(center, far, 3_500))
        // Rotation-only tracking keeps the reported position near the original eye.
        relocation.reset()
        for (time in 0L..3_000L step 500) {
            assertFalse(relocation.shouldRelocate(center, Vec3(0.75, 0.0, 0.0), time))
        }
    }

    @Test
    fun cardIsEightDegreesRightAtOnePointEightMetersAndClampsElevation() {
        for ((height, expectedElevation) in listOf(100.0 to 10.0, 1.0 to 4.0446912354, -100.0 to -10.0)) {
            val target = eye + Vec3(10.0, height, -10.0)
            val ui = checkNotNull(ArUiPlacement.card(eye, target))
            val delta = ui.position - eye
            assertEquals(1.8, delta.length(), 1e-9)
            assertEquals(53.0, bearing(delta), 1e-9)
            assertEquals(-53.0, ui.yawDegrees, 1e-9)
            assertEquals(expectedElevation, elevation(delta), 1e-9)
        }
        assertFalse(ArUiPlacement.cardOutOfReach(Vec3(0.0, 0.0, 2.99), Vec3.ZERO))
        assertTrue(ArUiPlacement.cardOutOfReach(Vec3(0.0, 0.0, 3.0), Vec3.ZERO))
    }

    @Test
    fun compassMarksRemainAtThirtyMetersAndRotateWithNorth() {
        val north = NorthEstimate(27.0, 3.0)
        val rotated = ManualAlignment().rotate(north, 10.0)
        assertEquals(listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW"), CompassMark.all.map(CompassMark::label))
        for ((index, mark) in CompassMark.all.withIndex()) {
            val pose = ArUiPlacement.compass(eye, mark, north.offsetDegrees)
            val delta = pose.position - eye
            assertEquals(30.0, delta.length(), 1e-9)
            assertEquals(2.0, elevation(delta), 1e-9)
            assertEquals(0.0, relativeBearing(bearing(delta), index * 45.0 - 27.0), 1e-9)
            val moved = ArUiPlacement.compass(eye, mark, rotated.offsetDegrees)
            assertEquals(10.0, relativeBearing(bearing(moved.position - eye), bearing(delta)), 1e-9)
        }
    }

    @Test
    fun landmarkProjectsIntoTheHandRayRegardlessOfYawSignConvention() {
        val landmark = testPoi("landmark", pointAt(850.0, 150.0))
        val elevation = PinElevation(0.0, 0.0, 20.0, false, ElevationSource.DEM)
        for (yawSign in listOf(-1, 1)) {
            val rayBearing = Math.toRadians(38.0 * yawSign)
            val ray = Vec3(sin(rayBearing), 0.7, -cos(rayBearing))
            val alignment = ManualAlignment()
            val north = checkNotNull(alignment.alignToLandmark(ray, tokyoStation, landmark.position))
            val projected = ArProjection.place(listOf(landmark),
                ArFix(tokyoStation, eye, north, mapOf(landmark.id to elevation))).single().position - eye
            assertTrue(kotlin.math.abs(relativeBearing(bearing(projected), bearing(ray))) <= 0.5)
            assertNull(alignment.alignToLandmark(Vec3(0.0, 1.0, 0.0), tokyoStation, landmark.position))
            assertEquals(north, alignment.estimate)
        }
    }

    private fun bearing(direction: Vec3) = Math.toDegrees(atan2(direction.x, -direction.z))
    private fun elevation(direction: Vec3) = Math.toDegrees(atan2(direction.y, hypot(direction.x, direction.z)))
}
