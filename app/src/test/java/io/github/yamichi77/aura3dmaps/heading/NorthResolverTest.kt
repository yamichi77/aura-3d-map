package io.github.yamichi77.aura3dmaps.heading

import io.github.yamichi77.aura3dmaps.app.NorthStatus
import io.github.yamichi77.aura3dmaps.ar.ArFix
import io.github.yamichi77.aura3dmaps.ar.ArProjection
import io.github.yamichi77.aura3dmaps.ar.ElevationSource
import io.github.yamichi77.aura3dmaps.ar.LockOn
import io.github.yamichi77.aura3dmaps.ar.PinElevation
import io.github.yamichi77.aura3dmaps.ar.Vec3
import io.github.yamichi77.aura3dmaps.ar.testPoi
import io.github.yamichi77.aura3dmaps.ar.tokyoStation
import io.github.yamichi77.aura3dmaps.ar.tokyoTower
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NorthResolverTest {
    private val manual = ManualAlignment()
    private val resolver = NorthResolver(manual)

    @Test
    fun landmarkAlignsToForwardAtDifferentHeadYaws() {
        val poi = testPoi("Tokyo Tower", tokyoTower, PoiCategory.TOWER, height = 333.0)
        val heights = mapOf(poi.id to PinElevation(359.0, 20.0, 333.0, false, ElevationSource.DEM))
        val eye = Vec3(3.0, 1.5, -7.0)
        for (yaw in listOf(0.0, -90.0, 175.0)) {
            val north = manual.alignToLandmark(yaw, tokyoStation, tokyoTower)
            val pin = ArProjection.place(listOf(poi), ArFix(tokyoStation, eye, north, heights)).single()
            val radians = Math.toRadians(yaw)
            val forward = Vec3(-sin(radians), 0.0, -cos(radians))
            assertTrue(checkNotNull(LockOn.angleToTarget(forward, pin.position - eye)) <= 0.5)
            assertEquals(3.0, north.uncertaintyDegrees, 1e-9)
        }
    }

    @Test
    fun prioritizesVpsThenManualThenWalkingAndPublishesUncertainty() {
        val head = HeadPose(0, HeadTracking.TRACKING, yawDegrees = 12.0)
        val walking = NorthEstimate(42.0, 15.0)
        val vps = NorthEstimate(21.0, 10.0)
        val aligned = manual.alignToLandmark(12.0, tokyoStation, tokyoTower)

        assertEquals(ResolvedNorth(NorthSource.VPS, vps), resolver.update(0, head, vps, walking))
        assertEquals(NorthStatus.Vps(10.0), resolver.status.value)
        assertEquals(
            ResolvedNorth(NorthSource.MANUAL, aligned),
            resolver.update(0, head, vps.copy(uncertaintyDegrees = 10.01), walking),
        )
        assertEquals(NorthStatus.Manual, resolver.status.value)
        manual.invalidate()
        assertEquals(ResolvedNorth(NorthSource.WALKING, walking), resolver.update(0, head, walking = walking))
        assertEquals(NorthStatus.Walking(15.0), resolver.status.value)
        assertNull(resolver.update(0, head, walking = walking.copy(uncertaintyDegrees = 15.01)).estimate)
        assertEquals(NorthStatus.Unset, resolver.status.value)
    }

    @Test
    fun trackingLossHidesNorthImmediatelyAndInvalidatesManualAtOneSecond() {
        val tracked = HeadPose(0, HeadTracking.TRACKING, yawDegrees = 0.0)
        val aligned = manual.alignToLandmark(0.0, tokyoStation, tokyoTower)
        assertEquals(aligned, resolver.update(0, tracked).estimate)
        assertNull(resolver.update(10, tracked.copy(timeMillis = 10, tracking = HeadTracking.PAUSED)).estimate)
        assertEquals(NorthStatus.Unset, resolver.status.value)
        assertNull(resolver.update(999, null).estimate)
        assertEquals(aligned, manual.estimate)
        assertNull(resolver.update(1_000, tracked.copy(timeMillis = 1_000)).estimate)
        assertNull(manual.estimate)
    }

    @Test
    fun demoUsesTheFirstTrackedYawAsNorthAndKeepsItWhenTheHeadTurns() {
        val paused = HeadPose(0, HeadTracking.PAUSED, yawDegrees = 17.0)
        assertNull(resolver.update(0, paused, demoTokyo = true).estimate)
        val tracked = HeadPose(100, HeadTracking.TRACKING, yawDegrees = 30.0)
        val startup = resolver.update(100, tracked, vps = NorthEstimate(98.0, 1.0), demoTokyo = true)
        assertEquals(ResolvedNorth(NorthSource.DEMO, NorthEstimate(30.0, 0.0)), startup)
        assertEquals(NorthStatus.Demo, resolver.status.value)
        val turned = resolver.update(200, tracked.copy(timeMillis = 200, yawDegrees = -60.0), demoTokyo = true)
        assertEquals(startup, turned)
        assertEquals(90.0, checkNotNull(turned.estimate).bearingForYaw(-60.0), 1e-9)

        val aligned = manual.alignToLandmark(-60.0, tokyoStation, tokyoTower)
        val recalibrated = resolver.update(200, tracked.copy(timeMillis = 200, yawDegrees = -60.0), demoTokyo = true)
        assertEquals(ResolvedNorth(NorthSource.MANUAL, aligned), recalibrated)
        assertEquals(NorthStatus.Manual, resolver.status.value)
    }
}
