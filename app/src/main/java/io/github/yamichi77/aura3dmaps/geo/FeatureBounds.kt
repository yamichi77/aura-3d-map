package io.github.yamichi77.aura3dmaps.geo

import kotlin.math.abs
import kotlin.math.cos

/** Tile features keep their bounds across pans; only possible intersections are projected. */
internal class FeatureBounds(points: List<LatLng>) {
    private var south = Double.POSITIVE_INFINITY
    private var north = Double.NEGATIVE_INFINITY
    private var west = Double.POSITIVE_INFINITY
    private var east = Double.NEGATIVE_INFINITY

    init {
        for ((lat, lng) in points) {
            south = minOf(south, lat)
            north = maxOf(north, lat)
            west = minOf(west, lng)
            east = maxOf(east, lng)
        }
    }

    fun mayContain(point: LatLng): Boolean = point.lat in south..north &&
        (point.lng in west..east || east - west >= 180 || west - point.lng <= -180 || east - point.lng >= 180)

    internal class Search(center: LatLng, radiusMeters: Double) {
        // Round outward so a footprint exactly on the clipping boundary is retained.
        private val latitudeSpan = Math.toDegrees(radiusMeters / GeoMath.EARTH_RADIUS_METERS) + 1e-9
        private val south = center.lat - latitudeSpan
        private val north = center.lat + latitudeSpan
        private val longitudeSpan = latitudeSpan /
            cos(Math.toRadians((abs(center.lat) + 2 * latitudeSpan).coerceAtMost(90.0)))
        private val west = center.lng - longitudeSpan
        private val east = center.lng + longitudeSpan

        fun includes(bounds: FeatureBounds): Boolean {
            if (bounds.south > north || bounds.north < south) return false
            // Leave antimeridian cases to the existing wrapped projection.
            return west <= -180 || east >= 180 || bounds.east - bounds.west >= 180 ||
                bounds.south < south - latitudeSpan || bounds.north > north + latitudeSpan ||
                (bounds.east >= west && bounds.west <= east)
        }
    }
}
