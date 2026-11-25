package io.github.yamichi77.aura3dmaps.diorama.geometry

import io.github.yamichi77.aura3dmaps.geo.Enu
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Test

class DioramaProjectionTest {
    private val center = LatLng(35.6812, 139.7671)

    @Test
    fun rotatesNorthAndEastAtTheDocumentedHeadings() {
        fun project(degrees: Double, east: Double, north: Double) =
            DioramaProjection(DioramaView(center, 300.0, degrees)).project(Enu(east, north))

        assertPoint(Vec3(0.4, 0.0, 0.0), project(0.0, 300.0, 0.0))
        assertPoint(Vec3(0.0, 0.0, -0.4), project(0.0, 0.0, 300.0))
        assertPoint(Vec3(0.0, 0.0, -0.4), project(90.0, 300.0, 0.0))
        assertPoint(Vec3(-0.4, 0.0, 0.0), project(90.0, 0.0, 300.0))
        assertPoint(Vec3(-0.4, 0.0, 0.0), project(180.0, 300.0, 0.0))
        assertPoint(Vec3(0.0, 0.0, 0.4), project(180.0, 0.0, 300.0))
    }

    @Test
    fun interpolatesVerticalScaleAndCapsHeight() {
        for ((radius, exaggeration) in listOf(150.0 to 1.0, 225.0 to 1.3, 300.0 to 1.6,
            450.0 to 2.0, 600.0 to 2.4)) {
            val projection = DioramaProjection(DioramaView(center, radius, 0.0))
            assertEquals(exaggeration, projection.verticalExaggeration, 1e-12)
            assertEquals(10 * 0.4 / radius * exaggeration, projection.tableHeight(10.0), 1e-12)
            assertEquals(0.30, projection.tableHeight(10_000.0), 0.0)
            assertEquals(0.0, projection.tableHeight(-10.0), 0.0)
        }
    }

    @Test
    fun unprojectsTableCoordinatesAcrossTheAntimeridian() {
        val origin = LatLng(35.0, 179.9998)
        val target = GeoMath.fromEnu(origin, 112.0, -42.0)
        val projection = DioramaProjection(DioramaView(origin, 180.0, 127.0, tableRadius = 0.33))
        val point = projection.project(target)
        val restored = projection.unproject(point.x, point.z)
        assertEquals(target.lat, restored.lat, 1e-10)
        assertEquals(target.lng, restored.lng, 1e-10)
    }

    private fun assertPoint(expected: Vec3, actual: Vec3) {
        assertEquals(expected.x, actual.x, 1e-10)
        assertEquals(expected.y, actual.y, 1e-10)
        assertEquals(expected.z, actual.z, 1e-10)
    }
}
