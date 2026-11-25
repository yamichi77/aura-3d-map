// Ported from aura-walk-info/geospatial/VpsTrackingTest.kt.
package io.github.yamichi77.aura3dmaps.heading

import androidx.xr.runtime.math.Vector3
import io.github.yamichi77.aura3dmaps.ar.pointAt
import io.github.yamichi77.aura3dmaps.ar.tokyoStation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpsTrackingTest {
    @Test
    fun requiresConsentDemandCoverageTrackingAndAccuracy() {
        assertEquals(VpsStatus.READY, status(horizontal = 5.0, yaw = 10.0))
        assertEquals(VpsStatus.LOW_ACCURACY, status(horizontal = 5.01))
        assertEquals(VpsStatus.LOW_ACCURACY, status(yaw = 10.01))
        assertEquals(VpsStatus.LOW_ACCURACY, status(yaw = Double.NaN))
        assertEquals(VpsStatus.NOT_RUNNING, status(running = false))
        assertEquals(VpsStatus.TRACKING_LOST, status(tracking = false))
        assertEquals(VpsStatus.NO_CONSENT, status(consent = false))
        assertEquals(VpsStatus.COVERAGE_PENDING, status(available = null))
        assertEquals(VpsStatus.COVERAGE_UNAVAILABLE, status(available = false))
        assertEquals(VpsStatus.IDLE, vpsStatus(true, false, true, true, true, 1.0, 1.0))
    }

    @Test
    fun checksCoverageForTheFirstFixAndAfterMovingFiveHundredMeters() {
        assertTrue(needsVpsCoverageCheck(null, tokyoStation))
        assertFalse(needsVpsCoverageCheck(tokyoStation, pointAt(499.0, 0.0)))
        assertTrue(needsVpsCoverageCheck(tokyoStation, pointAt(501.0, 0.0)))
    }

    @Test
    fun usesEastUpSouthAndFallsBackToWalkingWhenVpsLosesTracking() {
        val pose = HeadPose(0, HeadTracking.TRACKING, yawDegrees = -90.0)
        val walking = NorthEstimate(18.0, 12.0)
        val vps = vpsNorth(Vector3(1f, 0f, 0f), Vector3(0f, 0f, -1f), 3.0)
        val resolver = NorthResolver(ManualAlignment())
        val preferred = resolver.update(0, pose, vps, walking)
        assertEquals(NorthEstimate(270.0, 3.0), preferred.estimate)
        assertEquals(0.0, checkNotNull(preferred.estimate).bearingForYaw(-90.0), 1e-9)
        val lost = vps.takeIf { status(tracking = false) == VpsStatus.READY }
        val fallback = resolver.update(0, pose, lost, walking)
        assertEquals(ResolvedNorth(NorthSource.WALKING, walking), fallback)
        assertNull(vpsNorth(Vector3(0f, 1f, 0f), Vector3(0f, 0f, -1f), 3.0))
    }

    private fun status(
        consent: Boolean = true, available: Boolean? = true, running: Boolean = true, tracking: Boolean = true,
        horizontal: Double = 1.0, yaw: Double = 1.0,
    ) = vpsStatus(consent, true, available, running, tracking, horizontal, yaw)
}
