package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlin.math.hypot

object HeightResolver {
    internal const val TOWER_SEARCH_METERS = 40.0

    fun resolve(
        poi: Poi,
        wikidataMeters: Double? = null,
        loadedBuildings: () -> List<BuildingFeature> = { emptyList() },
    ): Poi {
        fun withHeight(meters: Double, source: HeightSource) = poi.copy(heightMeters = meters, heightSource = source)

        if ("wikidata" in poi.tags) {
            val height = wikidataMeters.positive() ?: poi.heightMeters.takeIf { poi.heightSource == HeightSource.WIKIDATA }
            if (height != null) return withHeight(height, HeightSource.WIKIDATA)
        }
        tagHeight(poi.tags)?.let { return withHeight(it, HeightSource.OSM_TAG) }
        val linkedHeight = poi.heightMeters.positive().takeIf { poi.heightSource == HeightSource.VECTOR_TILE }
        val nearbyHeight = if (poi.category == PoiCategory.TOWER) {
            loadedBuildings().asSequence().filter { it.heightMeters.positive() != null }
                .filter { isNearby(poi.position, it.outline) }.mapNotNull(BuildingFeature::heightMeters).maxOrNull()
        } else null
        maxOf(linkedHeight ?: 0.0, nearbyHeight ?: 0.0).positive()
            ?.let { return withHeight(it, HeightSource.VECTOR_TILE) }
        levelsHeight(poi.tags)?.let { return withHeight(it, HeightSource.LEVELS) }
        val fallback = poi.heightMeters.positive().takeIf { poi.heightSource == HeightSource.DEFAULT }
            ?: defaultHeight(poi.category, PoiClassifier.isBuilding(poi.tags))
        return withHeight(fallback, HeightSource.DEFAULT)
    }

    internal fun tagHeight(tags: Map<String, String>) = PoiClassifier.parseHeight(tags["height"]).positive()

    internal fun levelsHeight(tags: Map<String, String>) = tags["building:levels"]?.toDoubleOrNull()
        ?.times(3.2).positive()

    internal fun defaultHeight(category: PoiCategory, isBuilding: Boolean = false): Double = when (category) {
        PoiCategory.TOWER -> 60.0
        PoiCategory.STATION -> 15.0
        PoiCategory.TEMPLE_SHRINE -> 10.0
        PoiCategory.BUILDING -> 12.0
        else -> if (isBuilding) 12.0 else 5.0
    }

    private fun Double?.positive() = this?.takeIf { it.isFinite() && it > 0.0 }

    private fun isNearby(position: LatLng, outline: List<LatLng>): Boolean {
        if (outline.isEmpty()) return false
        if (PoiBuildingLinker.contains(outline, position)) return true
        var start = GeoMath.toEnu(position, outline.last())
        for (vertex in outline) {
            val end = GeoMath.toEnu(position, vertex)
            val east = end.east - start.east
            val north = end.north - start.north
            val lengthSquared = east * east + north * north
            val fraction = if (lengthSquared == 0.0) 0.0 else {
                (-(start.east * east + start.north * north) / lengthSquared).coerceIn(0.0, 1.0)
            }
            if (hypot(start.east + fraction * east, start.north + fraction * north) <= TOWER_SEARCH_METERS) return true
            start = end
        }
        return false
    }
}
