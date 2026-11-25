package io.github.yamichi77.aura3dmaps.data.osm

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
        val explicitHeight = parseHeight(tags["height"])?.takeIf { it > 0 }
        val levelsHeight = tags["building:levels"]?.toDoubleOrNull()?.times(3.2)
            ?.takeIf { it.isFinite() && it > 0 }
        val measuredOrLevels = explicitHeight ?: levelsHeight
        val tower = tags["man_made"] in OverpassQueries.towers
        if (far && !tower && (explicitHeight ?: 0.0) < 150) return null
        val category = when {
            tower || (isBuilding(tags) && (measuredOrLevels ?: 0.0) >= 100) -> PoiCategory.TOWER
            tags["railway"] == "station" || tags["public_transport"] == "station" -> PoiCategory.STATION
            tags["amenity"] == "place_of_worship" -> PoiCategory.TEMPLE_SHRINE
            tags["tourism"] in setOf("museum", "gallery") -> PoiCategory.MUSEUM
            tags["tourism"] == "attraction" || "historic" in tags ||
                "wikipedia" in tags || "wikidata" in tags -> PoiCategory.LANDMARK
            isBuilding(tags) -> PoiCategory.BUILDING
            tags["leisure"] == "park" -> PoiCategory.PARK
            far -> PoiCategory.OTHER
            else -> return null
        }
        val height = measuredOrLevels ?: when (category) {
            PoiCategory.TOWER -> 60.0
            PoiCategory.STATION -> 15.0
            PoiCategory.TEMPLE_SHRINE -> 10.0
            PoiCategory.BUILDING -> 12.0
            else -> if (isBuilding(tags)) 12.0 else 5.0
        }
        return Poi(
            id, name, position, category, height, explicitHeight == null,
            parseHeight(tags["ele"]), importance(category, measuredOrLevels, tags), tags, PoiSource.OSM,
        )
    }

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
