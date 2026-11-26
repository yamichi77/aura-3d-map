package io.github.yamichi77.aura3dmaps.heading

import io.github.yamichi77.aura3dmaps.app.NorthStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NorthResolverTest {
    private val resolver = NorthResolver()

    @Test
    fun prioritizesVpsThenWalkingAndPublishesUncertainty() {
        val head = HeadPose(0, HeadTracking.TRACKING, yawDegrees = 12.0)
        val walking = NorthEstimate(42.0, 15.0)
        val vps = NorthEstimate(21.0, 10.0)

        assertEquals(ResolvedNorth(NorthSource.VPS, vps), resolver.update(0, head, vps, walking))
        assertEquals(NorthStatus.Vps(10.0), resolver.status.value)
        assertEquals(
            ResolvedNorth(NorthSource.WALKING, walking),
            resolver.update(0, head, vps.copy(uncertaintyDegrees = 10.01), walking),
        )
        assertEquals(NorthStatus.Walking(15.0), resolver.status.value)
        assertNull(resolver.update(0, head, walking = walking.copy(uncertaintyDegrees = 15.01)).estimate)
        assertEquals(NorthStatus.Unset, resolver.status.value)
    }

    @Test
    fun pausedOrStaleTrackingHidesNorthEvenWithWalkingEstimate() {
        val tracked = HeadPose(0, HeadTracking.TRACKING, yawDegrees = 0.0)
        val walking = NorthEstimate(42.0, 8.0)
        assertEquals(walking, resolver.update(0, tracked, walking = walking).estimate)
        assertNull(resolver.update(10, tracked.copy(timeMillis = 10, tracking = HeadTracking.PAUSED), walking = walking).estimate)
        assertNull(resolver.update(1_000, tracked, walking = walking).estimate)
        assertEquals(NorthStatus.Unset, resolver.status.value)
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
    }
}
