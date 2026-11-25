package io.github.yamichi77.aura3dmaps.data.osm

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

    private const val named = """[~"^name(:ja)?$"~"."]"""
    private val poiFilters = listOf(
        """[tourism~"^(attraction|museum|gallery)$"]""", "[historic]", "[wikipedia]", "[wikidata]",
        regexFilter("man_made", towers), "[railway=station]", "[public_transport=station]",
        "[amenity=place_of_worship]", "[building]", "[leisure=park]",
    )

    fun mapTile(key: TileKey): String {
        require(key.z == 16)
        val geometry = listOf(
            "wr[building]", "way" + regexFilter("highway", roads.keys), "way" + regexFilter("railway", rails),
            "wr[natural=water]", "wr[waterway=riverbank]", "wr[leisure=park]",
        )
        val pins = poiFilters.map { "nwr$it$named" }
        return query(key, geometry + pins, "geom")
    }

    fun poiTile(key: TileKey): String {
        require(key.z == 14)
        // The tags output mode omits node coordinates. Use body for nodes.
        return query(key, poiFilters.map { "node$it$named" }, "body") +
            union(key, poiFilters.map { "wr$it$named" }) + "out center tags;"
    }

    fun farTile(key: TileKey): String {
        require(key.z == 12)
        val tower = regexFilter("man_made", towers)
        val filters = listOf(tower, "[building][height]", "[man_made][height]")
        return query(key, filters.map { "node$it$named" }, "body") +
            union(key, filters.map { "wr$it$named" }) + "out center tags;"
    }

    private fun regexFilter(key: String, values: Collection<String>) =
        """[$key~"^(${values.joinToString("|")})$"]"""

    private fun query(key: TileKey, filters: List<String>, output: String): String =
        "[out:json][timeout:25];" + union(key, filters) + "out $output;"

    private fun union(key: TileKey, filters: List<String>): String {
        val bounds = TileMath.bounds(key)
        val bbox = "(${bounds.south},${bounds.west},${bounds.north},${bounds.east})"
        return filters.joinToString(separator = "", prefix = "(", postfix = ");") { "$it$bbox;" }
    }
}
