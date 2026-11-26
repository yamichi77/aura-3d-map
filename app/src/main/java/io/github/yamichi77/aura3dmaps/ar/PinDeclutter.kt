package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import kotlin.math.abs

internal data class DeclutteredPins(val visible: List<ArPinPlacement>, val dots: List<ArPinPlacement>)

internal object PinDeclutter {
    const val MAX_VISIBLE = 16
    const val MAX_DOTS = 40
    private const val OVERLAP_BEARING_DEGREES = 5.0
    private const val OVERLAP_ELEVATION_DEGREES = 4.0

    fun select(
        pins: List<ArPinPlacement>,
        selectedPinId: String? = null,
        priorityPinIds: Set<String> = emptySet(),
    ): DeclutteredPins {
        val ordered = pins.sortedWith(compareByDescending<ArPinPlacement> {
            score(it.poi, it.trueDistanceMeters, selectedPinId, priorityPinIds)
        }
            .thenBy { it.id })
        val visible = mutableListOf<ArPinPlacement>()
        val dots = mutableListOf<ArPinPlacement>()
        for (pin in ordered) {
            if (visible.any { overlaps(pin, it) }) {
                if (dots.size < MAX_DOTS) dots += pin
            } else if (visible.size < MAX_VISIBLE) {
                visible += pin
            }
        }
        return DeclutteredPins(visible, dots)
    }

    fun score(poi: Poi, distanceMeters: Double, selectedPinId: String?, priorityPinIds: Set<String>): Double {
        val userBonus = if (poi.source == PoiSource.USER || poi.category == PoiCategory.USER) 1.0 else 0.0
        val selectedBonus = if (poi.id == selectedPinId) 2.0 else 0.0
        val priorityBonus = if (poi.id in priorityPinIds) 1.0 else 0.0
        return poi.importance / (1 + distanceMeters / 800.0) + userBonus + selectedBonus + priorityBonus
    }

    private fun overlaps(a: ArPinPlacement, b: ArPinPlacement): Boolean =
        abs(relativeBearing(a.bearingDegrees, b.bearingDegrees)) <= OVERLAP_BEARING_DEGREES &&
            abs(a.elevationDegrees - b.elevationDegrees) <= OVERLAP_ELEVATION_DEGREES
}
