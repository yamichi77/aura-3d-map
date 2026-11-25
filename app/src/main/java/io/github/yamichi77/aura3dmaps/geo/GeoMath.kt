package io.github.yamichi77.aura3dmaps.geo

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class Enu(val east: Double, val north: Double, val up: Double = 0.0)

object GeoMath {
    const val EARTH_RADIUS_METERS = 6_371_000.0

    // Equirectangular approximation from aura-walk-info/spatial/SpatialMarkModel.kt
    // (GpsSpatialProjector). Both directions use the mean latitude.
    fun toEnu(origin: LatLng, target: LatLng): Enu {
        val longitudeDelta = wrapLongitude(target.lng - origin.lng)
        val east = EARTH_RADIUS_METERS * Math.toRadians(longitudeDelta) *
            cos(Math.toRadians((target.lat + origin.lat) / 2))
        val north = EARTH_RADIUS_METERS * Math.toRadians(target.lat - origin.lat)
        return Enu(east, north)
    }

    fun fromEnu(origin: LatLng, east: Double, north: Double): LatLng {
        val latitude = origin.lat + Math.toDegrees(north / EARTH_RADIUS_METERS)
        val longitudeDelta = Math.toDegrees(
            east / (EARTH_RADIUS_METERS * cos(Math.toRadians((latitude + origin.lat) / 2))),
        )
        return LatLng(latitude, wrapLongitude(origin.lng + longitudeDelta))
    }

    fun distanceMeters(a: LatLng, b: LatLng): Double {
        val halfLatitudeDelta = Math.toRadians(b.lat - a.lat) / 2
        val halfLongitudeDelta = Math.toRadians(wrapLongitude(b.lng - a.lng)) / 2
        val haversine = sin(halfLatitudeDelta).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) *
            sin(halfLongitudeDelta).let { it * it }
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(haversine.coerceIn(0.0, 1.0)))
    }

    fun bearingDegrees(from: LatLng, to: LatLng): Double {
        val fromLat = Math.toRadians(from.lat)
        val toLat = Math.toRadians(to.lat)
        val longitudeDelta = Math.toRadians(wrapLongitude(to.lng - from.lng))
        val y = sin(longitudeDelta) * cos(toLat)
        val x = cos(fromLat) * sin(toLat) - sin(fromLat) * cos(toLat) * cos(longitudeDelta)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }
}

internal fun wrapLongitude(longitude: Double): Double =
    ((longitude % 360 + 540) % 360) - 180
