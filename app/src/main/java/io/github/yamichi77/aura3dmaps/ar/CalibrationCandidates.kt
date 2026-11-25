package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlin.math.abs

internal data class CalibrationCandidate(val poi: Poi, val bearingDegrees: Double, val distanceMeters: Double)

internal object CalibrationCandidates {
    fun select(origin: LatLng, pois: List<Poi>): List<CalibrationCandidate> {
        val ordered = pois.mapNotNull { poi ->
            if (poi.importance < 0.6 && (poi.heightMeters ?: 0.0) < 60.0) return@mapNotNull null
            val distance = GeoMath.distanceMeters(origin, poi.position)
            if (distance !in 100.0..1_500.0) return@mapNotNull null
            CalibrationCandidate(poi, GeoMath.bearingDegrees(origin, poi.position), distance)
        }.sortedWith(compareByDescending<CalibrationCandidate>(::score).thenBy { it.poi.id })
        return buildList {
            for (candidate in ordered) {
                if (none { abs(relativeBearing(candidate.bearingDegrees, it.bearingDegrees)) <= 20.0 }) {
                    add(candidate)
                    if (size == 5) break
                }
            }
        }
    }

    private fun score(candidate: CalibrationCandidate): Double {
        val height = candidate.poi.heightMeters ?: 0.0
        return (candidate.poi.importance + height / 60.0) / (1.0 + candidate.distanceMeters / 800.0)
    }
}
