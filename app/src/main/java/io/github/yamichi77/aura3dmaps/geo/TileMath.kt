package io.github.yamichi77.aura3dmaps.geo

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan

data class TileKey(val z: Int, val x: Int, val y: Int)
data class LatLngBounds(val south: Double, val west: Double, val north: Double, val east: Double)

object TileMath {
    private val maxLatitude = Math.toDegrees(atan(sinh(PI)))

    fun tileOf(p: LatLng, z: Int): TileKey {
        val size = gridSize(z)
        val x = column(wrapLongitude(p.lng), size).coerceIn(0, size - 1)
        return TileKey(z, x, row(p.lat, size))
    }

    /** Fractional XYZ pixel coordinates across the entire Mercator grid. */
    fun worldPixels(p: LatLng, z: Int, tileSize: Int): Pair<Double, Double> {
        require(tileSize > 0)
        val width = gridSize(z).toDouble() * tileSize
        val x = (wrapLongitude(p.lng) + 180) / 360 * width
        val radians = Math.toRadians(p.lat.coerceIn(-maxLatitude, maxLatitude))
        val y = ((1 - asinh(tan(radians)) / PI) / 2 * width).coerceIn(0.0, width - 1)
        return x to y
    }

    fun bounds(t: TileKey): LatLngBounds {
        val size = gridSize(t.z)
        require(t.x in 0 until size && t.y in 0 until size)
        return LatLngBounds(
            south = latitude(t.y + 1, size),
            west = longitude(t.x, size),
            north = latitude(t.y, size),
            east = longitude(t.x + 1, size),
        )
    }

    /** Inverse XYZ projection for fractional tile coordinates, including the tile buffer. */
    fun tilePoint(tile: TileKey, x: Int, y: Int, extent: Int): LatLng {
        require(extent > 0)
        val size = gridSize(tile.z)
        val longitude = (tile.x + x.toDouble() / extent) / size * 360 - 180
        val row = tile.y + y.toDouble() / extent
        return LatLng(Math.toDegrees(atan(sinh(PI * (1 - 2 * row / size)))), wrapLongitude(longitude))
    }

    /** Tiles intersecting the bounding box of the radius on the globe, in XYZ row order. */
    fun tilesCovering(center: LatLng, radiusMeters: Double, z: Int): List<TileKey> {
        require(radiusMeters.isFinite() && radiusMeters >= 0)
        if (radiusMeters == 0.0) return listOf(tileOf(center, z))

        val size = gridSize(z)
        val angularRadius = radiusMeters / GeoMath.EARTH_RADIUS_METERS
        val centerLatitude = Math.toRadians(center.lat.coerceIn(-90.0, 90.0))
        val south = centerLatitude - angularRadius
        val north = centerLatitude + angularRadius
        val top = row(Math.toDegrees(north), size)
        val bottom = row(Math.toDegrees(south), size)
        val columns = if (south <= -PI / 2 || north >= PI / 2) {
            0 until size
        } else {
            val halfWidth = Math.toDegrees(asin((sin(angularRadius) / cos(centerLatitude)).coerceIn(0.0, 1.0)))
            val centerLongitude = wrapLongitude(center.lng)
            val west = column(centerLongitude - halfWidth, size)
            val east = column(centerLongitude + halfWidth, size)
            west..minOf(east, west + size - 1)
        }
        return buildList {
            for (y in top..bottom) {
                for (x in columns) add(TileKey(z, Math.floorMod(x, size), y))
            }
        }
    }

    private fun gridSize(z: Int): Int {
        require(z in 0..30)
        return 1 shl z
    }

    private fun column(longitude: Double, size: Int): Int = floor((longitude + 180) / 360 * size).toInt()

    private fun row(latitude: Double, size: Int): Int {
        val radians = Math.toRadians(latitude.coerceIn(-maxLatitude, maxLatitude))
        val y = ((1 - asinh(tan(radians)) / PI) / 2 * size).toInt()
        return y.coerceIn(0, size - 1)
    }

    private fun longitude(x: Int, size: Int) = x.toDouble() / size * 360 - 180

    private fun latitude(y: Int, size: Int) = Math.toDegrees(atan(sinh(PI * (1 - 2.0 * y / size))))
}
