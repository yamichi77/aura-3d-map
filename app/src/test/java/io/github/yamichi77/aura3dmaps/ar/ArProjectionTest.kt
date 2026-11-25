package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArProjectionTest {
    private val eye = Vec3(3.0, 1.5, -7.0)
    private val north = NorthEstimate(20.0, 8.0)

    @Test
    fun retainsTheTrueBearingAndElevationWhenAimingAtTokyoTowerAndSkytreeFromThirtyMeters() {
        val tower = testPoi("Tokyo Tower", tokyoTower, PoiCategory.TOWER, 333.0)
        val tree = testPoi("Skytree", skytree, PoiCategory.TOWER, 634.0)
        val pins = listOf(tower, tree)
        val (towerPin, treePin) = ArProjection.place(pins, fix(pins, headAboveEye = 340.0))
        assertEquals(218.0, towerPin.bearingDegrees, 1.0)
        assertEquals(3_190.0, towerPin.trueDistanceMeters, 30.0)
        assertEquals(51.0, treePin.bearingDegrees, 2.0)
        assertEquals(5_100.0, treePin.trueDistanceMeters, 150.0)
        for (pin in listOf(towerPin, treePin)) {
            val relative = pin.position - eye
            val renderedBearing = Math.toDegrees(atan2(relative.x, -relative.z))
            val renderedElevation = Math.toDegrees(atan2(relative.y, hypot(relative.x, relative.z)))
            val trueElevation = Math.toDegrees(atan2(340.0, pin.trueDistanceMeters))
            assertEquals(30.0, relative.length(), 1e-9)
            assertEquals(0.0, relativeBearing(renderedBearing + north.offsetDegrees, pin.bearingDegrees), 1e-9)
            assertEquals(trueElevation, renderedElevation, 1e-9)
            assertEquals(trueElevation, pin.elevationDegrees, 1e-9)
            assertEquals(60 * tan(Math.toRadians(1.1)), pin.headSizeMeters, 1e-9)
            assertEquals(8.0, pin.uncertaintyDegrees, 1e-9)
            assertEquals(ElevationSource.DEM, pin.elevationSource)
            assertFalse(pin.elevationClamped)
        }
    }

    @Test
    fun nearUserPinUsesTruePositionAndFarSteepPinIsClampedWithoutExceedingThirtyMeters() {
        val near = testPoi("near", pointAt(20.0, 20.0), PoiCategory.USER)
        val far = testPoi("far", pointAt(60.0, 110.0))
        val (nearPin) = ArProjection.place(listOf(near), fix(listOf(near), headAboveEye = 10.0))
        assertEquals(eye.x, nearPin.position.x, 1e-7)
        assertEquals(eye.y + 10, nearPin.position.y, 1e-9)
        assertEquals(eye.z - 20, nearPin.position.z, 1e-7)
        assertEquals(2 * hypot(20.0, 10.0) * tan(Math.toRadians(1.1)), nearPin.headSizeMeters, 1e-7)

        val (clamped) = ArProjection.place(listOf(far), fix(listOf(far), headAboveEye = 100.0))
        val relative = clamped.position - eye
        assertTrue(clamped.elevationClamped)
        assertEquals(35.0, clamped.elevationDegrees, 1e-9)
        assertEquals(35.0, Math.toDegrees(atan2(relative.y, hypot(relative.x, relative.z))), 1e-9)
        assertEquals(30.0, relative.length(), 1e-9)
    }

    @Test
    fun appliesNearAndFarLimitsWithTowerTallBuildingAndUserExceptions() {
        val pins = listOf(
            testPoi("near building", pointAt(49.0, 45.0)),
            testPoi("linked station", pointAt(49.0, 45.0), PoiCategory.STATION).copy(buildingId = 2),
            testPoi("building", pointAt(51.0, 45.0)),
            testPoi("local", pointAt(1_999.0, 45.0)),
            testPoi("too far", pointAt(2_001.0, 45.0)),
            testPoi("tower", pointAt(9_999.0, 45.0), PoiCategory.TOWER, 100.0),
            testPoi("tall", pointAt(9_999.0, 45.0), height = 150.0),
            testPoi("under 150m", pointAt(9_999.0, 45.0), height = 149.0),
            testPoi("outside 10km", pointAt(10_001.0, 45.0), PoiCategory.TOWER),
            testPoi("user", pointAt(10.0, 45.0), source = PoiSource.USER),
            testPoi("imported", pointAt(11_000.0, 45.0), source = PoiSource.IMPORT),
        )
        assertEquals(
            listOf("building", "local", "tower", "tall", "user", "imported"),
            ArProjection.place(pins, fix(pins, headAboveEye = 0.0)).map { it.id },
        )
    }

    private fun fix(pins: List<Poi>, headAboveEye: Double): ArFix {
        val heights = pins.associate { it.id to PinElevation(6.0 - headAboveEye, 0.0, 0.0, false, ElevationSource.DEM) }
        return ArFix(tokyoStation, eye, north, heights)
    }
}
