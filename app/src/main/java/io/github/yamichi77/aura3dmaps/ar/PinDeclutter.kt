package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import kotlin.math.abs

internal data class DeclutteredPins(val visible: List<ArPinPlacement>, val dots: List<ArPinPlacement>)

internal object PinDeclutter {
    private const val MAX_VISIBLE = 16
    private const val OVERLAP_BEARING_DEGREES = 5.0
    private const val OVERLAP_ELEVATION_DEGREES = 4.0

    fun select(
        pins: List<ArPinPlacement>,
        selectedPinId: String? = null,
        priorityPinIds: Set<String> = emptySet(),
    ): DeclutteredPins {
        val ordered = pins.sortedWith(compareByDescending<ArPinPlacement> { score(it, selectedPinId, priorityPinIds) }
            .thenBy { it.id })
        val visible = mutableListOf<ArPinPlacement>()
        val dots = mutableListOf<ArPinPlacement>()
        for (pin in ordered) {
            if (visible.any { overlaps(pin, it) }) {
                dots += pin
            } else if (visible.size < MAX_VISIBLE) {
                visible += pin
            }
        }
        return DeclutteredPins(visible, dots)
    }

    private fun score(pin: ArPinPlacement, selectedPinId: String?, priorityPinIds: Set<String>): Double {
        val userBonus = if (pin.poi.source == PoiSource.USER || pin.poi.category == PoiCategory.USER) 1.0 else 0.0
        val selectedBonus = if (pin.id == selectedPinId) 2.0 else 0.0
        val priorityBonus = if (pin.id in priorityPinIds) 1.0 else 0.0
        return pin.poi.importance / (1 + pin.trueDistanceMeters / 800.0) + userBonus + selectedBonus + priorityBonus
    }

    private fun overlaps(a: ArPinPlacement, b: ArPinPlacement): Boolean =
        abs(relativeBearing(a.bearingDegrees, b.bearingDegrees)) <= OVERLAP_BEARING_DEGREES &&
            abs(a.elevationDegrees - b.elevationDegrees) <= OVERLAP_ELEVATION_DEGREES
}
