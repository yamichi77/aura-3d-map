package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Test

class HeightResolverTest {
    private val position = LatLng(0.0, 0.0)
    private val tower = Poi("osm:node:1", "試験塔", position, PoiCategory.TOWER, null, null,
        null, 0.9, tags = mapOf("wikidata" to "Q183536", "height" to "21", "building:levels" to "12"),
        source = PoiSource.OSM)

    @Test
    fun usesWikidataBeforeTheTokyoTowerOsmTag() {
        val buildings = { error("Should not look up vector tiles with a Wikidata or OSM height") }
        assertHeight(332.6, HeightSource.WIKIDATA, HeightResolver.resolve(tower, 332.6, buildings))
        assertHeight(21.0, HeightSource.OSM_TAG, HeightResolver.resolve(tower, loadedBuildings = buildings))
    }

    @Test
    fun usesTheTallestFootprintWithinFortyMetersBeforeLevelsAndDefaults() {
        val withoutTag = tower.copy(tags = tower.tags - "height")
        val buildings = listOf(
            building(1, -10.0, 10.0, 70.0),
            building(2, 39.0, 140.0, 120.0),
            building(3, 41.0, 140.0, 200.0),
        )
        assertHeight(120.0, HeightSource.VECTOR_TILE, HeightResolver.resolve(withoutTag) { buildings })
        assertHeight(38.4, HeightSource.LEVELS, HeightResolver.resolve(withoutTag))
        assertHeight(60.0, HeightSource.DEFAULT, HeightResolver.resolve(withoutTag.copy(tags = emptyMap())))
        assertHeight(38.4, HeightSource.LEVELS,
            HeightResolver.resolve(withoutTag.copy(category = PoiCategory.STATION)) { buildings })
    }

    private fun assertHeight(meters: Double, source: HeightSource, actual: Poi) {
        assertEquals(meters, actual.heightMeters!!, 1e-6)
        assertEquals(source, actual.heightSource)
        assertEquals(source in setOf(HeightSource.LEVELS, HeightSource.DEFAULT), actual.heightIsEstimated)
    }

    private fun building(id: Long, left: Double, right: Double, meters: Double): BuildingFeature {
        val outline = listOf(left to -10.0, left to 10.0, right to 10.0, right to -10.0)
            .map { (east, north) -> GeoMath.fromEnu(position, east, north) }
        return BuildingFeature(id, outline, meters, null, null, null, null)
    }
}
