package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.wrapLongitude

object PoiBuildingLinker {
    fun link(pois: List<Poi>, buildings: List<BuildingFeature>): List<Poi> {
        if (pois.isEmpty() || buildings.isEmpty()) return pois
        val byId = buildings.associateBy(BuildingFeature::id)
        return pois.map { poi ->
            val osmId = when {
                poi.id.startsWith("osm:way:") -> poi.id.substringAfterLast(':').toLongOrNull()
                poi.id.startsWith("osm:relation:") -> poi.id.substringAfterLast(':').toLongOrNull()?.unaryMinus()
                else -> null
            }
            val buildingId = poi.buildingId ?: byId[osmId]?.id
                ?: buildingAt(poi.position, buildings)?.id
            if (buildingId == poi.buildingId) poi else poi.copy(buildingId = buildingId)
        }
    }

    internal fun linkByPosition(pois: List<Poi>, buildings: List<BuildingFeature>): List<Poi> =
        pois.map { poi ->
            val building = buildings.firstOrNull { it.bounds.mayContain(poi.position) && contains(it.outline, poi.position) }
            poi.copy(buildingId = building?.id)
        }

    private fun buildingAt(point: LatLng, buildings: List<BuildingFeature>): BuildingFeature? =
        buildings.firstOrNull { contains(it.outline, point) }

    internal fun contains(ring: List<LatLng>, point: LatLng): Boolean {
        if (ring.size < 3) return false
        var inside = false
        var previous = ring.last()
        for (vertex in ring) {
            if ((previous.lat > point.lat) != (vertex.lat > point.lat)) {
                val start = wrapLongitude(previous.lng - point.lng)
                val end = start + wrapLongitude(vertex.lng - previous.lng)
                val crossing = start + (end - start) * (point.lat - previous.lat) / (vertex.lat - previous.lat)
                if (crossing > 0.0) inside = !inside
            }
            previous = vertex
        }
        return inside
    }
}
