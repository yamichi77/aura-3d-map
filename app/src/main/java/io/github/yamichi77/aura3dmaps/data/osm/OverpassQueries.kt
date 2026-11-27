package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath

object OverpassQueries {
    internal val roads = mapOf(
        RoadClass.MAJOR to "motorway|trunk|primary|secondary",
        RoadClass.MINOR to "tertiary|unclassified|residential|living_street|service|pedestrian",
        RoadClass.PATH to "footway|path|cycleway|steps",
    ).flatMap { (kind, values) -> values.split('|').map { it to kind } }.toMap()
    internal val rails = setOf("rail", "subway", "light_rail", "monorail", "tram")
    internal val towers = setOf("tower", "communications_tower")

    private const val named = "[name]"
    private const val japaneseName = """["name:ja"]"""
    private val poiFilters = listOf(
        """[tourism~"^(attraction|museum|gallery)$"]""", "[historic]", "[wikipedia]", "[wikidata]",
        regexFilter("man_made", towers), "[railway=station]", "[public_transport=station]",
        "[amenity=place_of_worship]", "[leisure=park]",
        regexFilter("amenity", NearbyPoiCategory.foodAmenities + NearbyPoiCategory.publicAmenities),
        regexFilter("tourism", NearbyPoiCategory.lodgingTourism), "[shop]",
        "[building][height]", """[building]["building:levels"]""",
    ).flatMap { listOf("$it$named", "$it$japaneseName") }

    fun poiTile(key: TileKey): String {
        require(key.z == 14)
        // The tags output mode omits node coordinates. Use body for nodes.
        return poiQuery(key, poiFilters)
    }

    fun farTile(key: TileKey): String {
        require(key.z == 12)
        val tower = regexFilter("man_made", towers)
        return poiQuery(key, listOf("$tower$named", "[building][name][height]", "[man_made][name][height]"))
    }

    private fun regexFilter(key: String, values: Collection<String>) =
        """[$key~"^(${values.joinToString("|")})$"]"""

    private fun poiQuery(key: TileKey, filters: List<String>): String =
        "[out:json][timeout:60];" + union(key, filters.map { "node$it" }) + "out body;" +
            union(key, filters.map { "wr$it" }) + "out center tags;"

    private fun union(key: TileKey, filters: List<String>): String {
        val bounds = TileMath.bounds(key)
        val bbox = "(${bounds.south},${bounds.west},${bounds.north},${bounds.east})"
        return filters.joinToString(separator = "", prefix = "(", postfix = ");") { "$it$bbox;" }
    }
}
