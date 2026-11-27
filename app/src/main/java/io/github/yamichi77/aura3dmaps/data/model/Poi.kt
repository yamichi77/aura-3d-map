package io.github.yamichi77.aura3dmaps.data.model

import io.github.yamichi77.aura3dmaps.geo.LatLng

enum class PoiCategory { LANDMARK, TOWER, STATION, TEMPLE_SHRINE, MUSEUM, BUILDING, PARK, USER, IMPORTED, OTHER }

// The existing category is also the persisted and InfoCard category. The map uses the
// finer classification, recovered from the OSM tags that are already in the cache.
enum class NearbyPoiCategory(val importance: Double) {
    FOOD(0.25), SHOP(0.25), LODGING(0.3), PUBLIC(0.3), WIKI(0.5);

    fun importance(tags: Map<String, String>) =
        importance + if (this != WIKI && !tags["wikipedia"].isNullOrBlank()) 0.1 else 0.0

    companion object {
        internal val foodAmenities = setOf("cafe", "restaurant", "fast_food", "bar", "pub", "biergarten", "food_court", "ice_cream")
        internal val lodgingTourism = setOf("hotel", "hostel", "guest_house", "motel", "bed_and_breakfast", "chalet", "alpine_hut")
        internal val publicAmenities = setOf("townhall", "hospital", "clinic", "school", "university", "library",
            "post_office", "police", "fire_station", "community_centre", "college", "kindergarten", "public_building")

        internal fun fromOsm(tags: Map<String, String>): NearbyPoiCategory? = when {
            tags["amenity"] in foodAmenities || tags["shop"] == "ice_cream" -> FOOD
            tags["tourism"] in lodgingTourism -> LODGING
            tags["amenity"] in publicAmenities -> PUBLIC
            tags["shop"]?.let { it.isNotBlank() && it != "no" && it != "vacant" } == true -> SHOP
            else -> null
        }
    }
}
enum class PoiSource { OSM, USER, IMPORT, DEMO, WIKI }
enum class HeightSource { WIKIDATA, OSM_TAG, VECTOR_TILE, LEVELS, DEFAULT }

data class Poi(
    val id: String,
    val name: String,
    val position: LatLng,
    val category: PoiCategory,
    val heightMeters: Double?,
    val heightSource: HeightSource?,
    val groundElevationMeters: Double?,
    val importance: Double,
    val tags: Map<String, String> = emptyMap(),
    val source: PoiSource,
    val buildingId: Long? = null,
    val nearbyCategory: NearbyPoiCategory? = when {
        id.startsWith("wiki:") -> NearbyPoiCategory.WIKI
        source == PoiSource.OSM && category == PoiCategory.OTHER -> NearbyPoiCategory.fromOsm(tags)
        else -> null
    },
) {
    val heightIsEstimated: Boolean
        get() = heightSource == HeightSource.LEVELS || heightSource == HeightSource.DEFAULT
}
