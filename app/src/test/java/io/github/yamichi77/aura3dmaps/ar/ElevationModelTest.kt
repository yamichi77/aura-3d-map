package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElevationModelTest {
    private val tower = testPoi("Tokyo Tower", tokyoTower, PoiCategory.TOWER, height = 333.0, ground = 15.0)
    private val model = ElevationModel { point ->
        mapOf(tokyoStation to 4.0, tokyoTower to 20.0)[point]
    }

    @Test
    fun usesDemGroundFloorAndHeightAndAddsSixMetersToTheRoof() = runTest {
        val pin = model.resolve(tokyoStation, listOf(tower), floorOffsetMeters = 10, gpsMslAltitudeMeters = 900.0)
            .getValue(tower.id)
        assertEquals(ElevationSource.DEM, pin.source)
        assertEquals(15.6, checkNotNull(pin.eyeAltitudeMeters), 1e-9)
        assertEquals(20.0, pin.groundElevationMeters)
        assertEquals(353.0, pin.topAltitudeMeters)
        assertEquals(359.0, pin.headAltitudeMeters)
        assertEquals(343.4, pin.headAboveEyeMeters, 1e-9)
        assertFalse(pin.heightIsEstimated)
    }

    @Test
    fun prefersVpsThenDemThenGpsAndUsesTargetGroundAsLastResort() = runTest {
        val vps = model.resolve(tokyoStation, listOf(tower), 20, 50.0, 40.0).getValue(tower.id)
        assertEquals(ElevationSource.VPS, vps.source)
        assertEquals(50.0, vps.eyeAltitudeMeters)

        val noDem = ElevationModel { null }
        val gps = noDem.resolve(tokyoStation, listOf(tower), gpsMslAltitudeMeters = 36.0).getValue(tower.id)
        assertEquals(ElevationSource.GPS, gps.source)
        assertEquals(36.0, gps.eyeAltitudeMeters)
        assertEquals(15.0, gps.groundElevationMeters)
        assertEquals(318.0, gps.headAboveEyeMeters, 1e-9)
        val noEye = noDem.resolve(tokyoStation, listOf(tower)).getValue(tower.id)
        assertEquals(ElevationSource.NONE, noEye.source)
        assertEquals(15.0, noEye.eyeAltitudeMeters)
        assertEquals(339.0, noEye.headAboveEyeMeters, 1e-9)
    }

    @Test
    fun defaultsByCategoryAndFallsBackToOwnGroundWithoutInventingAnAbsoluteAltitude() = runTest {
        val heights = mapOf(
            PoiCategory.TOWER to 60.0, PoiCategory.STATION to 15.0,
            PoiCategory.TEMPLE_SHRINE to 10.0, PoiCategory.BUILDING to 12.0, PoiCategory.PARK to 5.0,
        )
        val pins = heights.keys.map { testPoi(it.name, skytree, it) }
        val resolved = model.resolve(tokyoStation, pins)
        for (poi in pins) {
            val elevation = resolved.getValue(poi.id)
            assertEquals(4.0, elevation.groundElevationMeters)
            assertEquals(checkNotNull(heights[poi.category]), elevation.heightMeters, 1e-9)
            assertTrue(elevation.heightIsEstimated)
        }
        val noGround = ElevationModel { null }.resolve(tokyoStation, pins).getValue(PoiCategory.TOWER.name)
        assertEquals(ElevationSource.NONE, noGround.source)
        assertNull(noGround.headAltitudeMeters)
        assertEquals(66.0, noGround.headAboveEyeMeters, 1e-9)
    }
}
