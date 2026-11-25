package io.github.yamichi77.aura3dmaps.diorama.geometry

import io.github.yamichi77.aura3dmaps.geo.Enu
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlin.math.cos
import kotlin.math.sin

data class DioramaView(
    val center: LatLng,
    val radiusMeters: Double,
    val rotationDegrees: Double,
    val tableRadius: Double = 0.40,
) {
    init {
        require(radiusMeters.isFinite() && radiusMeters > 0)
        require(tableRadius.isFinite() && tableRadius > 0)
        require(rotationDegrees.isFinite())
    }
}

class DioramaProjection(val view: DioramaView) {
    private val angle = Math.toRadians(view.rotationDegrees)
    private val cosAngle = cos(angle)
    private val sinAngle = sin(angle)
    val scale = view.tableRadius / view.radiusMeters
    val verticalExaggeration = 1.0 + 0.4 * ((view.radiusMeters - 300) / 300).coerceIn(0.0, 1.0)

    fun project(position: LatLng, heightMeters: Double = 0.0): Vec3 {
        val point = mapPoint(position) * scale
        return point.atHeight(tableHeight(heightMeters))
    }

    fun project(enu: Enu): Vec3 =
        (mapPoint(enu) * scale).atHeight(tableHeight(enu.up))

    fun unproject(x: Double, z: Double): LatLng {
        val eastRotated = x / scale
        val northRotated = -z / scale
        val east = eastRotated * cosAngle + northRotated * sinAngle
        val north = -eastRotated * sinAngle + northRotated * cosAngle
        return GeoMath.fromEnu(view.center, east, north)
    }

    fun tableHeight(heightMeters: Double): Double =
        tableHeight(heightMeters, 1.0)

    internal fun tableHeight(heightMeters: Double, heightScale: Double): Double =
        (heightMeters * scale * verticalExaggeration * heightScale).coerceIn(0.0, 0.25)

    // Keep map precision in meters for clipping, area and simplification.
    internal fun mapPoint(position: LatLng): Vec2 = mapPoint(GeoMath.toEnu(view.center, position))

    private fun mapPoint(enu: Enu) = Vec2(
        enu.east * cosAngle - enu.north * sinAngle,
        -(enu.east * sinAngle + enu.north * cosAngle),
    )

    internal fun ring(distanceMeters: Double): Int =
        (distanceMeters / view.radiusMeters * BUILDING_RING_COUNT).toInt()
            .coerceIn(0, BUILDING_RING_COUNT - 1)
}

internal const val BUILDING_RING_COUNT = 6
