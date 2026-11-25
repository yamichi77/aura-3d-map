package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.geo.LatLng

internal fun interface GroundElevation {
    suspend fun at(p: LatLng): Double?
}

internal enum class ElevationSource { VPS, DEM, GPS, NONE }

internal data class PinElevation(
    val eyeAltitudeMeters: Double?,
    val groundElevationMeters: Double?,
    val heightMeters: Double,
    val heightIsEstimated: Boolean,
    val source: ElevationSource,
) {
    val topAltitudeMeters: Double? get() = groundElevationMeters?.plus(heightMeters)
    val headAltitudeMeters: Double? get() = topAltitudeMeters?.plus(PIN_ABOVE_TOP_METERS)
    val headAboveEyeMeters: Double
        get() {
            val ground = groundElevationMeters
            val eye = eyeAltitudeMeters
            val relativeGround = if (ground != null && eye != null) ground - eye else 0.0
            return relativeGround + heightMeters + PIN_ABOVE_TOP_METERS
        }
}

private const val PIN_ABOVE_TOP_METERS = 6.0
private const val EYE_ABOVE_GROUND_METERS = 1.6

internal class ElevationModel(private val ground: GroundElevation) {
    /** All absolute heights supplied here use a sea-level datum, including the VPS eye altitude. */
    suspend fun resolve(
        observer: LatLng,
        pois: List<Poi>,
        floorOffsetMeters: Int = 0,
        vpsEyeMslAltitudeMeters: Double? = null,
        gpsMslAltitudeMeters: Double? = null,
    ): Map<String, PinElevation> {
        if (pois.isEmpty()) return emptyMap()
        val ownGround = ground.at(observer).finite()
        val vpsEye = vpsEyeMslAltitudeMeters.finite()
        val gpsEye = gpsMslAltitudeMeters.finite()
        val eyeAltitude = vpsEye ?: ownGround?.plus(EYE_ABOVE_GROUND_METERS + floorOffsetMeters) ?: gpsEye
        val source = when {
            vpsEye != null -> ElevationSource.VPS
            ownGround != null -> ElevationSource.DEM
            gpsEye != null -> ElevationSource.GPS
            else -> ElevationSource.NONE
        }
        val elevationsByPosition = mutableMapOf(observer to ownGround)
        return pois.associate { poi ->
            if (!elevationsByPosition.containsKey(poi.position)) {
                elevationsByPosition[poi.position] = ground.at(poi.position).finite()
            }
            val targetGround = elevationsByPosition[poi.position] ?: poi.groundElevationMeters.finite() ?: ownGround
            val height = poi.heightMeters.finite()
            poi.id to PinElevation(
                eyeAltitude ?: targetGround,
                targetGround,
                height ?: defaultHeight(poi.category),
                height == null || poi.heightIsEstimated,
                source,
            )
        }
    }

    private fun Double?.finite() = this?.takeIf(Double::isFinite)

    private fun defaultHeight(category: PoiCategory): Double = when (category) {
        PoiCategory.TOWER -> 60.0
        PoiCategory.STATION -> 15.0
        PoiCategory.TEMPLE_SHRINE -> 10.0
        PoiCategory.BUILDING -> 12.0
        else -> 5.0
    }
}
