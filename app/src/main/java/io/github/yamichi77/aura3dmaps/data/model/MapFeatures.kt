package io.github.yamichi77.aura3dmaps.data.model

import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.FeatureBounds

enum class RoadClass { MAJOR, MINOR, PATH }
enum class AreaKind { WATER, PARK }

data class BuildingFeature(
    val id: Long,
    // Exterior ring, without a repeated closing vertex.
    val outline: List<LatLng>,
    val heightMeters: Double?,
    val minHeightMeters: Double?,
    val levels: Int?,
    val name: String?,
    val type: String?,
) {
    internal val bounds by lazy(LazyThreadSafetyMode.PUBLICATION) { FeatureBounds(outline) }
}

data class RoadFeature(val id: Long, val roadClass: RoadClass, val points: List<LatLng>) {
    internal val bounds by lazy(LazyThreadSafetyMode.PUBLICATION) { FeatureBounds(points) }
}

data class RailFeature(val id: Long, val points: List<LatLng>) {
    internal val bounds by lazy(LazyThreadSafetyMode.PUBLICATION) { FeatureBounds(points) }
}

data class AreaFeature(val id: Long, val kind: AreaKind, val outline: List<LatLng>) {
    internal val bounds by lazy(LazyThreadSafetyMode.PUBLICATION) { FeatureBounds(outline) }
}

data class MapFeatures(
    val buildings: List<BuildingFeature> = emptyList(),
    val roads: List<RoadFeature> = emptyList(),
    val rails: List<RailFeature> = emptyList(),
    val areas: List<AreaFeature> = emptyList(),
    val pois: List<Poi> = emptyList(),
) {
    // Keep the first occurrence when a feature appears in more than one tile.
    operator fun plus(other: MapFeatures): MapFeatures = MapFeatures(
        buildings = (buildings + other.buildings).distinctBy(BuildingFeature::id),
        roads = (roads + other.roads).distinctBy(RoadFeature::id),
        rails = (rails + other.rails).distinctBy(RailFeature::id),
        areas = (areas + other.areas).distinctBy(AreaFeature::id),
        pois = (pois + other.pois).distinctBy(Poi::id),
    )
}
