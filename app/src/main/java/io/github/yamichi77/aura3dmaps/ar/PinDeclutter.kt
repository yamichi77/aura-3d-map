package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.pins.groupNearbyPins
import io.github.yamichi77.aura3dmaps.data.pins.isPersonalPin
import kotlin.math.cos
import kotlin.math.sin

internal data class DeclutteredPins(val visible: List<ArPinPlacement>)

internal object PinDeclutter {
    const val MAX_VISIBLE = 40
    private val minimumDot = cos(Math.toRadians(6.0)) - 1e-12

    fun select(
        pins: List<ArPinPlacement>,
        selectedPinId: String? = null,
        priorityPinIds: Set<String> = emptySet(),
        cluster: Boolean = true,
    ): DeclutteredPins {
        val ordered = pins.sortedWith(compareByDescending<ArPinPlacement> {
            score(it.poi, it.trueDistanceMeters, selectedPinId, priorityPinIds)
        }
            .thenBy { it.id })
        if (!cluster) return DeclutteredPins(ordered.take(MAX_VISIBLE))
        val directions = ordered.associate { it.id to it.direction() }
        val groups = groupNearbyPins(ordered, canGroup = {
            !it.poi.isPersonalPin && it.id != selectedPinId && it.id !in priorityPinIds
        }) { a, b ->
            directions.getValue(a.id).dot(directions.getValue(b.id)) >= minimumDot
        }
        return DeclutteredPins(groups.take(MAX_VISIBLE).map { members ->
            val seed = members.first()
            if (members.size == 1) seed else seed.copy(id = "cluster:${seed.id}", clusterMembers = members)
        })
    }

    fun score(poi: Poi, distanceMeters: Double, selectedPinId: String?, priorityPinIds: Set<String>): Double {
        val userBonus = if (poi.isPersonalPin) 1.0 else 0.0
        val selectedBonus = if (poi.id == selectedPinId) 2.0 else 0.0
        val priorityBonus = if (poi.id in priorityPinIds) 1.0 else 0.0
        return poi.importance / (1 + distanceMeters / 800.0) + userBonus + selectedBonus + priorityBonus
    }

    private fun ArPinPlacement.direction(): Vec3 {
        val elevation = Math.toRadians(elevationDegrees)
        return directionInPerception(bearingDegrees, 0.0) * cos(elevation) + Vec3(0.0, sin(elevation), 0.0)
    }
}
