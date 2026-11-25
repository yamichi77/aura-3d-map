package io.github.yamichi77.aura3dmaps.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TileMathTest {
    @Test
    fun usesXyzCoordinatesAndReturnsBoundsContainingThePoint() {
        val station = LatLng(35.6812, 139.7671)
        val tile = TileMath.tileOf(station, 16)
        assertEquals(TileKey(16, 58211, 25806), tile)
        val bounds = TileMath.bounds(tile)
        assertTrue(station.lat in bounds.south..bounds.north)
        assertTrue(station.lng in bounds.west..bounds.east)
        assertEquals(listOf(tile), TileMath.tilesCovering(station, 0.0, 16))
    }

    @Test
    fun coversBothSidesOfTheAntimeridianWithoutDuplicates() {
        val tiles = TileMath.tilesCovering(LatLng(0.0, 179.999), 600.0, 16)
        assertEquals(
            setOf(
                TileKey(16, 65534, 32767), TileKey(16, 65535, 32767), TileKey(16, 0, 32767),
                TileKey(16, 65534, 32768), TileKey(16, 65535, 32768), TileKey(16, 0, 32768),
            ),
            tiles.toSet(),
        )
        assertEquals(tiles.toSet().size, tiles.size)
        assertEquals(1, TileMath.tilesCovering(LatLng(0.0, 179.999), 600.0, 0).size)
    }

    @Test
    fun clampsPolarLatitudesToTheXyzGrid() {
        assertEquals(TileKey(2, 2, 0), TileMath.tileOf(LatLng(90.0, 0.0), 2))
        assertEquals(TileKey(2, 2, 3), TileMath.tileOf(LatLng(-90.0, 0.0), 2))
    }
}
