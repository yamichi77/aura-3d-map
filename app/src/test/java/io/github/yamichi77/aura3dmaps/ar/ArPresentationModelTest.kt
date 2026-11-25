package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.heading.ManualAlignment
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.location.MotionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArPresentationModelTest {
    private val north = NorthEstimate(0.0, 8.0)

    @Test
    fun declutterUsesDistanceBonusesAndOverlapsAcrossNorth() {
        val near = placement("near", 359.0, elevation = 2.0, distance = 100.0, importance = 0.6)
        val far = placement("far", 4.0, elevation = 6.0, distance = 1_000.0, importance = 0.9)
        assertEquals(DeclutteredPins(listOf(near), listOf(far)), PinDeclutter.select(listOf(far, near)))

        val user = placement("user", 0.0, elevation = 2.0, distance = 10_000.0, category = PoiCategory.USER)
        val distinctElevation = placement("high", 0.0, elevation = 10.1)
        val result = PinDeclutter.select(listOf(user, near, far, distinctElevation), selectedPinId = far.id)
        assertEquals(listOf(far, distinctElevation), result.visible)
        assertEquals(listOf(user, near), result.dots)
        assertEquals(listOf(user, distinctElevation), PinDeclutter.select(listOf(near, user, distinctElevation)).visible)
    }

    @Test
    fun capsLabelsAtSixteen() {
        val pins = List(18) { placement("pin-$it", it * 20.0, importance = (it + 1) / 18.0) }
        val result = PinDeclutter.select(pins)
        assertEquals(pins.takeLast(16).reversed(), result.visible)
        assertTrue(result.dots.isEmpty())
    }

    @Test
    fun lockAcquiresAtFourDegreesAndKeepsCurrentUntilBeyondFiveAndAHalf() {
        val eye = Vec3(3.0, 2.0, -8.0)
        val ahead = Vec3(0.0, 0.0, -1.0)
        val atFour = placement("first", 4.0, eye = eye)
        val atFiveAndHalf = placement("first", 5.5, eye = eye)
        val beyond = placement("first", 5.51, eye = eye)
        val center = placement("center", 0.0, eye = eye)

        assertEquals(4.0, checkNotNull(LockOn.angleToTarget(ahead, atFour.position - eye)), 1e-12)
        assertEquals(atFour, LockOn.select(listOf(atFour), eye, ahead))
        assertNull(LockOn.select(listOf(atFiveAndHalf), eye, ahead))
        assertEquals(atFiveAndHalf, LockOn.select(listOf(center, atFiveAndHalf), eye, ahead, "first"))
        assertEquals(center, LockOn.select(listOf(beyond, center), eye, ahead, "first"))
        assertEquals(center, LockOn.select(listOf(atFour, center), eye, ahead))
        assertNull(LockOn.angleToTarget(ahead, origin))
    }

    @Test
    fun safetyHidesLabelsAndDotsForFastLostTrackingAndUnsetNorth() {
        val pin = placement("pin", 0.0)
        val pins = DeclutteredPins(listOf(pin), listOf(pin))
        assertEquals(
            ArSafetyResult(ArHiddenReason.FAST),
            ArSafety.filter(pins, MotionState.FAST, false, null, origin, 0.0),
        )
        assertEquals(
            ArSafetyResult(ArHiddenReason.TRACKING_LOST),
            ArSafety.filter(pins, MotionState.STOPPED, false, north, origin, 0.0),
        )
        assertEquals(
            ArSafetyResult(ArHiddenReason.NO_NORTH),
            ArSafety.filter(pins, MotionState.STOPPED, true, null, origin, 0.0),
        )
    }

    @Test
    fun safetyDimsTheLowerCenterInCurrentHeadDirectionWhileWalking() {
        val center = placement("center", 102.0, 2.99, uncertainty = 10.01)
        val above = placement("above", 90.0, 3.01, category = PoiCategory.STATION)
        val side = placement("side", 102.01, 0.0)
        val dot = placement("dot", 88.0, 2.0)
        val pins = DeclutteredPins(listOf(center, above, side), listOf(dot))

        val result = ArSafety.filter(pins, MotionState.WALKING, true, north, origin, -90.0, center.id, center.id)
        val (centerVisual, aboveVisual, sideVisual) = result.visible
        assertEquals(0.3f, centerVisual.opacity)
        assertFalse(centerVisual.showLabel)
        assertTrue(centerVisual.isLocked)
        assertTrue(centerVisual.isSelected)
        assertEquals(ArPinStyle(ArPinColor.MAGENTA, dashed = true), centerVisual.style)
        assertEquals(0.3f, result.dots.single().opacity)
        assertFalse(result.dots.single().showLabel)
        assertEquals(ArPinStyle(ArPinColor.TEAL, dashed = false), aboveVisual.style)
        for (visual in listOf(aboveVisual, sideVisual)) {
            assertEquals(1f, visual.opacity)
            assertTrue(visual.showLabel)
        }
        val stopped = ArSafety.filter(pins, MotionState.STOPPED, true, north, origin, -90.0)
        assertTrue(stopped.visible.all { it.showLabel && it.opacity == 1f })
    }

    @Test
    fun compassWrapsAtNorthCountsEdgesAndMovesWhenTheOffsetRotates() {
        val landmark = placement("landmark", 14.0)
        val left = placement("left", 331.0)
        val right = placement("right", 29.0)
        val edge = placement("edge", 28.0)
        val pins = listOf(landmark, left, right, edge)
        val band = CompassBandModel.layout(0.0, north, pins)
        assertEquals(listOf(345, 0, 15), band.ticks.map { it.bearingDegrees })
        assertEquals(CompassTick(0, 0.0, "N"), band.ticks[1])
        assertEquals(listOf(CompassPin(landmark, 0.5), CompassPin(edge, 1.0)), band.pins)
        assertEquals(1, band.offscreenLeft)
        assertEquals(1, band.offscreenRight)

        val rotated = ManualAlignment().rotate(north, 10.0)
        val shifted = CompassBandModel.layout(0.0, rotated, pins)
        assertEquals(24.0 / 28.0, shifted.pins.single { it.placement == landmark }.position, 1e-12)
        assertEquals(10.0 / 28.0, shifted.ticks.single { it.label == "N" }.position, 1e-12)
        assertEquals(0, shifted.offscreenLeft)
        assertEquals(2, shifted.offscreenRight)
        assertEquals("E", CompassBandModel.layout(-90.0, north, pins).ticks.single { it.position == 0.0 }.label)
        assertEquals(CompassBand(), CompassBandModel.layout(0.0, null, pins))
    }

    @Test
    fun calibrationSelectsFiveProminentDistinctDirections() {
        val tall = testPoi("tall", pointAt(1_000.0, 358.0), height = 200.0, importance = 0.1)
        val duplicate = testPoi("duplicate", pointAt(300.0, 10.0))
        val near = testPoi("near", pointAt(300.0, 50.0))
        val far = testPoi("far", pointAt(800.0, 90.0))
        val remaining = listOf(130.0, 170.0, 210.0).map { testPoi("pin-$it", pointAt(900.0, it)) }
        val rejected = listOf(
            testPoi("too near", pointAt(99.0, 250.0), height = 500.0),
            testPoi("too far", pointAt(1_501.0, 250.0), height = 500.0),
            testPoi("neither", pointAt(400.0, 250.0), height = 59.0, importance = 0.59),
        )
        val result = CalibrationCandidates.select(tokyoStation, listOf(tall, duplicate, near, far) + remaining + rejected)
        assertEquals(listOf(tall, near, far), result.take(3).map { it.poi })
        assertEquals(5, result.size)
        assertTrue(result.drop(3).all { it.poi in remaining })
        assertEquals(358.0, result.first().bearingDegrees, 0.01)
        assertEquals(1_000.0, result.first().distanceMeters, 0.01)
    }
}
