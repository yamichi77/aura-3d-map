package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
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
    fun groupsAtSixDegreesAcrossNorthAndUsesTheHighestScoreAsTheSeed() {
        val seed = placement("seed", 359.0, distance = 100.0, importance = 0.8)
        val onEdge = placement("edge", 5.0, distance = 1_000.0, importance = 0.9)
        val inside = placement("inside", 0.0, elevation = 5.0, importance = 0.6)
        val outside = placement("outside", 5.01, importance = 0.2)

        val visible = PinDeclutter.select(listOf(outside, onEdge, inside, seed)).visible
        val grouped = visible.first()
        assertEquals(seed.poi, grouped.poi)
        assertEquals(setOf(seed, onEdge, inside), grouped.clusterMembers.toSet())
        assertEquals(outside, visible.last())
        assertEquals(listOf(seed, onEdge), PinDeclutter.select(listOf(onEdge, seed)).visible)
    }

    @Test
    fun selectedClusterMemberGetsAnIndividualHighlightedBillboard() {
        val pins = List(4) { placement("pin-$it", it.toDouble(), importance = 1.0 - 0.1 * it) }
        val cluster = PinDeclutter.select(pins).visible.single()
        val list = ArClusterList(cluster.id, cluster.clusterMembers)
        val member = checkNotNull(list.member("pin-3"))
        assertNull(list.member("missing"))
        val selection = PinDeclutter.select(pins, selectedPinId = member.id)
        val visual = ArSafety.filter(selection, MotionState.STOPPED, true, north, origin, 0.0,
            selectedPinId = member.id).visible.first()
        assertEquals(member, visual.placement)
        assertTrue(visual.placement.clusterMembers.isEmpty())
        assertTrue(visual.isSelected)
        assertEquals(ArPinColor.MAGENTA, visual.style.color)
    }

    @Test
    fun capsLabelsAtFortyAndKeepsPersonalPinsOutOfClusters() {
        val pins = List(42) { placement("pin-$it", it * 8.0, importance = (it + 1) / 42.0) }
        val personal = placement("user", 0.0, category = PoiCategory.USER, importance = 1.0)
        val result = PinDeclutter.select(pins + personal)
        assertEquals(listOf(personal) + pins.takeLast(39).reversed(), result.visible)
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
    fun safetyHidesLabelsForFastLostTrackingAndUnsetNorth() {
        val pin = placement("pin", 0.0)
        val pins = DeclutteredPins(listOf(pin))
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
        val cluster = placement("cluster", 88.0, 2.0).copy(clusterMembers = listOf(center, above, side))
        val pins = DeclutteredPins(listOf(center, above, side, cluster))

        val result = ArSafety.filter(pins, MotionState.WALKING, true, north, origin, -90.0, center.id, center.id)
        val (centerVisual, aboveVisual, sideVisual) = result.visible
        assertEquals(0.3f, centerVisual.opacity)
        assertFalse(centerVisual.showLabel)
        assertTrue(centerVisual.isLocked)
        assertTrue(centerVisual.isSelected)
        assertEquals(ArPinStyle(ArPinColor.MAGENTA, dashed = true), centerVisual.style)
        assertEquals(0.3f, result.visible.last().opacity)
        assertFalse(result.visible.last().showLabel)
        assertEquals(ArPinStyle(ArPinColor.TEAL, dashed = false), aboveVisual.style)
        for (visual in listOf(aboveVisual, sideVisual)) {
            assertEquals(1f, visual.opacity)
            assertTrue(visual.showLabel)
        }
        val stopped = ArSafety.filter(pins, MotionState.STOPPED, true, north, origin, -90.0)
        assertTrue(stopped.visible.all { it.showLabel && it.opacity == 1f })
    }

    @Test
    fun openCardDimsOnlyOtherPinsWithinFifteenDegreesAcrossNorth() {
        val selected = placement("selected", 355.0)
        val leftEdge = placement("left", 340.0)
        val rightEdge = placement("right", 10.0, elevation = 25.0)
        val outside = placement("outside", 10.01)
        val pins = DeclutteredPins(listOf(selected, leftEdge, rightEdge, outside))

        val open = ArSafety.filter(pins, MotionState.STOPPED, true, north, origin, 0.0,
            selectedPinId = selected.id, cardBearingDegrees = 355.0)
        assertEquals(listOf(1f, 0.3f, 0.3f, 1f), open.visible.map { it.opacity })
        assertEquals(listOf(true, false, false, true), open.visible.map { it.showLabel })
        val closed = ArSafety.filter(pins, MotionState.STOPPED, true, north, origin, 0.0)
        assertTrue(closed.visible.all { it.opacity == 1f && it.showLabel })
    }
}
