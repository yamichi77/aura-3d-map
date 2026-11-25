package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.heading.HeadingAxes
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.heading.normalizeDegrees
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

internal data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scale: Double) = Vec3(x * scale, y * scale, z * scale)
    fun length() = hypot(hypot(x, z), y)
}

internal data class ArFix(
    val location: LatLng,
    val eye: Vec3,
    val north: NorthEstimate,
    val elevations: Map<String, PinElevation>,
)

internal data class ArPinPlacement(
    val id: String,
    val poi: Poi,
    val trueDistanceMeters: Double,
    val bearingDegrees: Double,
    val elevationDegrees: Double,
    val elevationClamped: Boolean,
    val position: Vec3,
    val headSizeMeters: Double,
    val uncertaintyDegrees: Double,
    val elevationSource: ElevationSource,
)

internal object ArProjection {
    private const val NEAR_BUILDING_METERS = 50.0
    private const val LOCAL_RANGE_METERS = 2_000.0
    private const val TOWER_RANGE_METERS = 10_000.0
    private const val MAX_RENDER_METERS = 30.0
    private const val MAX_ELEVATION_DEGREES = 35.0
    private const val HEAD_HALF_ANGLE_DEGREES = 1.1

    fun place(pois: List<Poi>, fix: ArFix): List<ArPinPlacement> = pois.mapNotNull { poi ->
        val elevation = fix.elevations[poi.id] ?: return@mapNotNull null
        val enu = GeoMath.toEnu(fix.location, poi.position)
        val horizontalDistance = hypot(enu.east, enu.north)
        if (!inRange(poi, horizontalDistance)) return@mapNotNull null

        val bearing = normalizeDegrees(Math.toDegrees(atan2(enu.east, enu.north)))
        val rawElevation = Math.toDegrees(atan2(elevation.headAboveEyeMeters, horizontalDistance))
        val elevationDegrees = rawElevation.coerceAtMost(MAX_ELEVATION_DEGREES)
        val verticalAngle = Math.toRadians(elevationDegrees)
        val horizontal = directionInPerception(bearing, fix.north.offsetDegrees)
        val relative = if (horizontalDistance > MAX_RENDER_METERS) {
            val direction = horizontal * cos(verticalAngle) + Vec3(0.0, sin(verticalAngle), 0.0)
            direction * MAX_RENDER_METERS
        } else {
            val height = if (rawElevation > MAX_ELEVATION_DEGREES) {
                horizontalDistance * tan(verticalAngle)
            } else {
                elevation.headAboveEyeMeters
            }
            horizontal * horizontalDistance + Vec3(0.0, height, 0.0)
        }
        val headSize = 2 * relative.length() * tan(Math.toRadians(HEAD_HALF_ANGLE_DEGREES))
        ArPinPlacement(
            poi.id, poi, horizontalDistance, bearing, elevationDegrees, rawElevation > MAX_ELEVATION_DEGREES,
            fix.eye + relative, headSize, fix.north.uncertaintyDegrees, elevation.source,
        )
    }

    private fun inRange(poi: Poi, distance: Double): Boolean {
        if (poi.source == PoiSource.USER || poi.source == PoiSource.IMPORT ||
            poi.category == PoiCategory.USER || poi.category == PoiCategory.IMPORTED
        ) return true
        val building = poi.category == PoiCategory.BUILDING || poi.buildingId != null ||
            poi.tags["building"]?.let { it != "no" } == true
        if (building && distance < NEAR_BUILDING_METERS) return false
        val range = if (poi.category == PoiCategory.TOWER || (poi.heightMeters ?: 0.0) >= 150.0) {
            TOWER_RANGE_METERS
        } else {
            LOCAL_RANGE_METERS
        }
        return distance <= range
    }
}

// Ported from aura-walk-info/spatial/SpatialMarkModel.kt (GpsSpatialProjector).
internal fun directionInPerception(bearingDegrees: Double, northOffsetDegrees: Double): Vec3 {
    val angle = Math.toRadians(bearingDegrees - northOffsetDegrees)
    return Vec3(HeadingAxes.RIGHT_X * sin(angle), 0.0, HeadingAxes.FORWARD_Z * cos(angle))
}

// The shortest signed clockwise angle, with 180° assigned to the left.
internal fun relativeBearing(bearing: Double, reference: Double): Double =
    normalizeDegrees(bearing - reference + 180.0) - 180.0
