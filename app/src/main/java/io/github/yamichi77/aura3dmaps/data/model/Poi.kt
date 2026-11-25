package io.github.yamichi77.aura3dmaps.data.model

import io.github.yamichi77.aura3dmaps.geo.LatLng

enum class PoiCategory { LANDMARK, TOWER, STATION, TEMPLE_SHRINE, MUSEUM, BUILDING, PARK, USER, IMPORTED, OTHER }
enum class PoiSource { OSM, USER, IMPORT, DEMO }

data class Poi(
    val id: String,
    val name: String,
    val position: LatLng,
    val category: PoiCategory,
    val heightMeters: Double?,
    val heightIsEstimated: Boolean,
    val groundElevationMeters: Double?,
    val importance: Double,
    val tags: Map<String, String> = emptyMap(),
    val source: PoiSource,
    val buildingId: Long? = null,
)
