package io.github.yamichi77.aura3dmaps.data.mvt

import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenMapTilesMapperTest {
    private val key = TileKey(14, 14552, 6451)

    @Test
    fun mapsRoadRailAreaBuildingAndPoiAttributes() {
        fun line(roadClass: String, vararg tags: Pair<String, Any>) = MvtFixtureFeature(
            MvtType.LINE, listOf(listOf(MvtPoint(0, 0), MvtPoint(10, 7))), mapOf("class" to roadClass) + tags,
        )
        val ring = rectangle(10, 10, 80, 80)
        val polygon = MvtFixtureFeature(MvtType.POLYGON, listOf(ring))
        val fixture = mvtTile(
            mvtLayer("transportation",
                line("motorway"), line("trunk"), line("primary"), line("secondary"),
                line("tertiary"), line("minor"), line("service"), line("track"),
                line("path"), line("rail", "subclass" to "rail"),
                line("transit", "subclass" to "monorail"), line("rail", "subclass" to "narrow_gauge"),
                line("primary", "brunnel" to "tunnel"), line("transit", "subclass" to "subway", "brunnel" to "tunnel"),
                extent = 100,
            ),
            mvtLayer("water", polygon, extent = 100),
            mvtLayer("park", polygon, extent = 100),
            mvtLayer("landcover", polygon.copy(tags = mapOf("class" to "grass")),
                polygon.copy(tags = mapOf("class" to "wood")), polygon.copy(tags = mapOf("class" to "rock")),
                extent = 100),
            mvtLayer("building", polygon.copy(id = 401u, tags = mapOf("render_height" to 90.0, "render_min_height" to 8)),
                polygon.copy(tags = mapOf("hide_3d" to true)), extent = 100),
            mvtLayer("poi", mvtPoi("Station", 50, 50, mapOf("name:ja" to "試験駅", "rank" to 1), 7u),
                mvtPoi("Other station", 90, 90, mapOf("rank" to 5)), extent = 100),
        )
        val map = OpenMapTilesMapper.decode(key, fixture)
        assertEquals(List(4) { RoadClass.MAJOR } + List(4) { RoadClass.MINOR } + RoadClass.PATH,
            map.roads.map { it.roadClass })
        assertEquals(2, map.rails.size)
        assertEquals(listOf(AreaKind.WATER, AreaKind.PARK, AreaKind.PARK, AreaKind.PARK), map.areas.map { it.kind })
        val building = map.buildings.single()
        assertEquals(401L, building.id)
        assertEquals(ring.map { TileMath.tilePoint(key, it.x, it.y, 100) }, building.outline)
        assertEquals(90.0, building.heightMeters!!, 0.001)
        assertEquals(8.0, building.minHeightMeters!!, 0.001)
        val (station, otherStation) = map.pois
        assertEquals("mvt:14/14552/6451#7", station.id)
        assertEquals("mvt:14/14552/6451#1", otherStation.id)
        assertEquals("試験駅", station.name)
        assertEquals(PoiSource.OSM, station.source)
        assertEquals(PoiCategory.STATION, station.category)
        assertEquals(90.0, station.heightMeters!!, 0.001)
        assertEquals(building.id, station.buildingId)
        assertFalse(station.heightIsEstimated)
        assertNull(otherStation.heightMeters)
        assertTrue(station.importance > otherStation.importance && otherStation.importance > 0.7)
    }

    @Test
    fun mapsNamedVenueClassesAlongsideExistingSightsAndStations() {
        val keep = listOf("station", "place_of_worship", "museum", "gallery", "attraction", "memorial", "castle", "tower")
        val venues = mapOf("cafe" to NearbyPoiCategory.FOOD, "shop" to NearbyPoiCategory.SHOP,
            "lodging" to NearbyPoiCategory.LODGING, "hospital" to NearbyPoiCategory.PUBLIC)
        val drop = listOf("bus_stop", "tram_stop", "halt", "subway_entrance", "park", "building")
        val features = (keep + venues.keys + drop).map { kind ->
            mvtPoi(kind, 50, 50, mapOf("class" to kind, "subclass" to kind))
        }
        val fixture = mvtTile(mvtLayer("poi", *features.toTypedArray(), extent = 100))
        val pois = OpenMapTilesMapper.decode(key, fixture).pois
        assertEquals(keep + venues.keys, pois.map { it.name })
        assertEquals(venues, pois.drop(keep.size).associate { it.name to it.nearbyCategory })
    }

    @Test
    fun ownsBuildingAtCentroidAndAssignsStableFallbackIds() {
        fun tile(left: Int, right: Int) = mvtTile(mvtLayer("building",
            MvtFixtureFeature(MvtType.POLYGON, listOf(rectangle(left, 20, right, 40)), id = 123u),
            MvtFixtureFeature(MvtType.POLYGON, listOf(rectangle(12, 45, 23, 70))), extent = 100))
        val east = key.copy(x = key.x + 1)
        val westBytes = tile(95, 105)
        val eastBytes = tile(-5, 5)
        val westBuildings = OpenMapTilesMapper.decode(key, westBytes).buildings
        val eastBuildings = OpenMapTilesMapper.decode(east, eastBytes).buildings
        assertEquals(1, westBuildings.size)
        assertEquals(123L, eastBuildings.first().id)
        assertEquals(westBuildings, OpenMapTilesMapper.decode(key, westBytes).buildings)
        assertNotEquals(westBuildings.single().id, eastBuildings.last().id)
    }
}
