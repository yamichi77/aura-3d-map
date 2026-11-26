package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArUiPlacementTest {
    private val eye = Vec3(2.0, 1.7, -4.0)

    @Test
    fun consoleSitsInHorizontalForwardAndConsentSitsAboveIt() {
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
    fun cardIsUnderThePinAtOnePointFourMetersWithTheLeaderFromTheTopEdge() {
        val target = eye + Vec3(10.0, 2.0, -10.0)
        val card = checkNotNull(ArUiPlacement.card(eye, target))
        val delta = card.pose.position - eye
        assertEquals(1.4, delta.length(), 1e-9)
        assertEquals(45.0, bearing(delta), 1e-9)
        assertEquals(-45.0, card.pose.yawDegrees, 1e-9)
        assertEquals(-15.0, elevation(delta), 1e-9)
        assertEquals(card.pose.position + Vec3(0.0, 0.18, 0.0), card.leaderStart)
        val tip = card.leaderEnd - eye
        assertEquals(45.0, bearing(tip), 1e-9)
        assertEquals(elevation(target - eye) - 2.0, elevation(tip), 1e-9)
        assertEquals(1.6, tip.length(), 1e-9)
    }

    @Test
    fun leaderEndsInFrontOfANearPinAndUndefinedBearingHasNoCard() {
        val relative = Vec3(0.0, 0.3, -1.0)
        val card = checkNotNull(ArUiPlacement.card(eye, eye + relative))
        assertEquals(0.9 * relative.length(), (card.leaderEnd - eye).length(), 1e-9)
        assertNull(ArUiPlacement.card(eye, eye + Vec3(0.0, 1.0, 0.0)))
        assertFalse(ArUiPlacement.cardOutOfReach(Vec3(0.0, 0.0, 2.99), Vec3.ZERO))
        assertTrue(ArUiPlacement.cardOutOfReach(Vec3(0.0, 0.0, 3.0), Vec3.ZERO))
    }

    @Test
    fun shortLeaderExtendsEightDegreesTowardPinsAboveAndBelowTheTopEdge() {
        for ((pinElevation, expectedOffset) in listOf(-3.0 to 8.0, -12.0 to -8.0, -0.5 to null)) {
            val target = eye + Vec3(0.0, 10.0 * tan(Math.toRadians(pinElevation)), -10.0)
            val card = checkNotNull(ArUiPlacement.card(eye, target))
            val start = card.leaderStart - eye
            val end = card.leaderEnd - eye
            assertEquals(0.0, bearing(end), 1e-9)
            assertEquals(1.6, end.length(), 1e-9)
            val expectedTip = expectedOffset?.let { elevation(start) + it } ?: (pinElevation - 2.0)
            assertEquals(expectedTip, elevation(end), 1e-9)
        }
    }

    @Test
    fun apparentCoreWidthMeetsMinimumBetweenTheTwoStripsAtMaximumDistance() {
        val start = Vec3(0.0, -1.6 * tan(Math.toRadians(8.0)), -1.6).let { it * (1.6 / it.length()) }
        val end = Vec3(0.0, 0.0, -1.6)
        val line = end - start
        val across = Vec3(1.0, 0.0, 0.0) * ArLeaderLine.CORE_HALF_WIDTH_METERS
        val other = line.cross(across) * (1.0 / line.length())
        val faceOn = ArLeaderLine.measure(start, end, across, other)
        assertEquals(8.0, faceOn.lengthDegrees, 1e-9)
        assertEquals(Math.toDegrees(2 * atan2(ArLeaderLine.CORE_HALF_WIDTH_METERS, 1.6)), faceOn.widthDegrees, 1e-9)

        val diagonal = ArLeaderLine.measure(start, end,
            (across + other) * sqrt(0.5), (across - other) * sqrt(0.5))
        assertEquals(faceOn.lengthDegrees, diagonal.lengthDegrees, 1e-9)
        assertTrue("diagonal width=${diagonal.widthDegrees}", diagonal.widthDegrees >= ArLeaderLine.MIN_WIDTH_DEGREES)
        assertTrue(diagonal.widthDegrees < faceOn.widthDegrees)
    }

    @Test
    fun compassMarksRemainAtThirtyMetersAndRotateWithNorth() {
        val north = NorthEstimate(27.0, 3.0)
        val rotated = north.copy(offsetDegrees = north.offsetDegrees - 10.0)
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

    private fun bearing(direction: Vec3) = Math.toDegrees(atan2(direction.x, -direction.z))
    private fun elevation(direction: Vec3) = Math.toDegrees(atan2(direction.y, hypot(direction.x, direction.z)))
}
