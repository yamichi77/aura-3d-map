package io.github.yamichi77.aura3dmaps.data.pins

import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource

enum class PinDisplayGroup(val label: String) {
    SIGHTS("名所"), STATIONS("駅"), FOOD("飲食"), SHOP("買物"), LODGING_PUBLIC("宿泊・公共");

    companion object {
        val all: Set<PinDisplayGroup> = entries.toSet()

        /** Shown at every launch (2026-11-27 user request: all groups at once were too many). */
        val startup: Set<PinDisplayGroup> = setOf(SIGHTS, STATIONS)
    }
}

internal val Poi.isPersonalPin: Boolean
    get() = source == PoiSource.USER || source == PoiSource.IMPORT ||
        category == PoiCategory.USER || category == PoiCategory.IMPORTED

internal fun Poi.isShownIn(groups: Set<PinDisplayGroup>): Boolean = isPersonalPin || when (nearbyCategory) {
    NearbyPoiCategory.FOOD -> PinDisplayGroup.FOOD
    NearbyPoiCategory.SHOP -> PinDisplayGroup.SHOP
    NearbyPoiCategory.LODGING, NearbyPoiCategory.PUBLIC -> PinDisplayGroup.LODGING_PUBLIC
    NearbyPoiCategory.WIKI -> PinDisplayGroup.SIGHTS
    null -> if (category == PoiCategory.STATION) PinDisplayGroup.STATIONS else PinDisplayGroup.SIGHTS
} in groups

/** Input order determines which pin becomes the representative of each group. */
internal fun <T> groupNearbyPins(ordered: List<T>, canGroup: (T) -> Boolean, near: (T, T) -> Boolean): List<List<T>> {
    val remaining = ordered.toMutableList()
    val groups = mutableListOf<List<T>>()
    while (remaining.isNotEmpty()) {
        val seed = remaining.removeAt(0)
        val neighbors = if (canGroup(seed)) remaining.filter { canGroup(it) && near(seed, it) } else emptyList()
        if (neighbors.size >= 2) {
            groups += listOf(seed) + neighbors
            remaining.removeAll(neighbors.toSet())
        } else {
            groups += listOf(seed)
        }
    }
    return groups
}
