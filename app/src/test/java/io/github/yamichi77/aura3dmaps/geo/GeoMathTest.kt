package io.github.yamichi77.aura3dmaps.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoMathTest {
    private val tokyoStation = LatLng(35.6812, 139.7671)
    private val tokyoTower = LatLng(35.65858, 139.74543)

    @Test
    fun calculatesDistanceAndClockwiseBearingFromTheStationToTheTower() {
        assertEquals(3_187.0, GeoMath.distanceMeters(tokyoStation, tokyoTower), 5.0)
        assertEquals(218.0, GeoMath.bearingDegrees(tokyoStation, tokyoTower), 0.5)
        assertEquals(0.0, GeoMath.bearingDegrees(tokyoStation, tokyoStation.copy(lat = 35.69)), 0.001)
    }

    @Test
    fun convertsToEastNorthAndBackAcrossTheAntimeridian() {
        val origin = LatLng(35.0, 179.999)
        val target = LatLng(34.999, -179.999)
        val enu = GeoMath.toEnu(origin, target)
        assertTrue(enu.east in 180.0..190.0)
        assertTrue(enu.north in -112.0..-110.0)
        assertEquals(0.0, enu.up, 0.0)
        val restored = GeoMath.fromEnu(origin, enu.east, enu.north)
        assertEquals(target.lat, restored.lat, 1e-9)
        assertEquals(target.lng, restored.lng, 1e-9)
    }
}
