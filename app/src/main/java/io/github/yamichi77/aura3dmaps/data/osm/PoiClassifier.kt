package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.geo.LatLng

object PoiClassifier {
    private val heightPattern = Regex("""([+-]?(?:\d+(?:\.\d+)?|\.\d+))\s*(m|ft)?""", RegexOption.IGNORE_CASE)

    fun parseHeight(value: String?): Double? {
        val match = value?.trim()?.let(heightPattern::matchEntire) ?: return null
        val scale = if (match.groupValues[2].equals("ft", ignoreCase = true)) 0.3048 else 1.0
        return match.groupValues[1].toDoubleOrNull()?.times(scale)?.takeIf(Double::isFinite)
    }

    fun classify(id: String, position: LatLng, tags: Map<String, String>): Poi? =
        classify(id, position, tags, far = false)

    internal fun classify(id: String, position: LatLng, tags: Map<String, String>, far: Boolean): Poi? {
        val name = nameOf(tags) ?: return null
        val explicitHeight = HeightResolver.tagHeight(tags)
        val measuredOrLevels = explicitHeight ?: HeightResolver.levelsHeight(tags)
        if (excluded(id, tags)) return null
        val tower = tags["man_made"] in OverpassQueries.towers
        if (far && !tower && (explicitHeight ?: 0.0) < 150) return null
        val nearby = NearbyPoiCategory.fromOsm(tags)
        val category = when {
            tower || (isBuilding(tags) && (measuredOrLevels ?: 0.0) >= 100) -> PoiCategory.TOWER
            tags["railway"] == "station" || tags["public_transport"] == "station" -> PoiCategory.STATION
            tags["amenity"] == "place_of_worship" -> PoiCategory.TEMPLE_SHRINE
            tags["tourism"] in setOf("museum", "gallery") -> PoiCategory.MUSEUM
            nearby != null -> PoiCategory.OTHER
            tags["tourism"] == "attraction" || "historic" in tags ||
                "wikipedia" in tags || "wikidata" in tags -> PoiCategory.LANDMARK
            isBuilding(tags) -> PoiCategory.BUILDING
            tags["leisure"] == "park" -> PoiCategory.PARK
            far -> PoiCategory.OTHER
            else -> return null
        }
        val localCategory = nearby.takeIf { category == PoiCategory.OTHER }
        return HeightResolver.resolve(Poi(
            id, name, position, category, null, null,
            parseHeight(tags["ele"]), localCategory?.importance(tags) ?: importance(category, measuredOrLevels, tags),
            tags, PoiSource.OSM, nearbyCategory = localCategory,
        ))
    }

    internal fun isArCandidate(poi: Poi): Boolean {
        if (poi.source != PoiSource.OSM || poi.id.startsWith("mvt:")) return true
        val tags = poi.tags
        if (excluded(poi.id, tags)) return false
        if (poi.nearbyCategory != null) return true
        val notableBuilding = (poi.category == PoiCategory.BUILDING || poi.buildingId != null || isBuilding(tags)) &&
            ((poi.heightMeters ?: 0.0) >= 40.0 || hasWikipedia(tags))
        return when (poi.category) {
            PoiCategory.TOWER, PoiCategory.STATION, PoiCategory.TEMPLE_SHRINE, PoiCategory.MUSEUM -> true
            // Older caches and the bundled demo kept the broad category but dropped the source tags.
            PoiCategory.LANDMARK -> notableBuilding || tags["tourism"] == "attraction" || "historic" in tags ||
                (hasWikipedia(tags) && (poi.heightMeters ?: 0.0) >= 40.0)
            PoiCategory.BUILDING -> notableBuilding
            PoiCategory.OTHER -> (poi.heightMeters ?: 0.0) >= 150.0
            else -> false
        }
    }

    private fun excluded(id: String, tags: Map<String, String>): Boolean {
        val relation = id.startsWith("osm:relation:")
        val station = tags["railway"] == "station" || tags["public_transport"] == "station"
        return (relation && (tags["type"] == "route" || tags["type"] == "boundary" || "boundary" in tags)) ||
            "highway" in tags || ("railway" in tags && !station) || "waterway" in tags
    }

    private fun hasWikipedia(tags: Map<String, String>) = !tags["wikipedia"].isNullOrBlank()

    internal fun importance(category: PoiCategory, heightMeters: Double?, tags: Map<String, String>) =
        when (category) {
            PoiCategory.TOWER -> 0.9
            PoiCategory.STATION -> 0.7
            PoiCategory.TEMPLE_SHRINE -> 0.5
            PoiCategory.MUSEUM -> 0.6
            PoiCategory.LANDMARK -> if ("wikipedia" in tags || "wikidata" in tags) 1.0 else 0.8
            PoiCategory.BUILDING -> 0.2 + 0.4 * ((heightMeters ?: 0.0) / 100).coerceIn(0.0, 1.0)
            PoiCategory.PARK -> 0.3
            else -> 0.6 // Other tall structures in the far query.
        }

    internal fun nameOf(tags: Map<String, String>): String? =
        sequenceOf(tags["name:ja"], tags["name"]).filterNotNull().map(String::trim).firstOrNull(String::isNotEmpty)

    internal fun isBuilding(tags: Map<String, String>): Boolean =
        tags["building"]?.let { it.isNotBlank() && it != "no" } == true
}
