package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import java.io.ByteArrayOutputStream
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OverpassParserTest {
    private val sample get() = checkNotNull(javaClass.getResource("/overpass-synthetic.json")).readText()

    @Test
    fun parsesGeometryAndSkipsBrokenElements() {
        val map = OverpassParser.parse(sample)
        assertEquals(listOf(1L, -1L), map.buildings.map { it.id })
        val building = map.buildings.first()
        assertEquals("試験棟", building.name)
        assertEquals(45.0, building.heightMeters!!, 0.001)
        assertEquals(45.72, building.minHeightMeters!!, 0.001)
        assertEquals(12, building.levels)
        assertEquals(4, building.outline.size)
        assertEquals(listOf(LatLng(0.0, 0.004), LatLng(0.0, 0.006), LatLng(0.002, 0.006), LatLng(0.002, 0.004)),
            map.buildings.last().outline)
        assertEquals(listOf(RoadClass.MAJOR, RoadClass.MINOR, RoadClass.PATH), map.roads.map { it.roadClass })
        assertEquals(5L, map.rails.single().id)
        assertEquals(listOf(AreaKind.WATER, AreaKind.PARK), map.areas.map { it.kind })
        assertEquals(4, map.pois.size)
        assertEquals(1L, map.pois.single { it.id == "osm:way:1" }.buildingId)
        val museum = map.pois.single { it.id == "osm:node:1" }
        assertEquals(PoiCategory.MUSEUM, museum.category)
        assertEquals("試験館", museum.name)
        assertEquals(1L, museum.buildingId)
        assertEquals(-3.0, museum.groundElevationMeters!!, 0.001)
        assertNull(map.pois.single { it.id == "osm:node:2" }.buildingId)
    }

    @Test
    fun codecKeepsFeatureFieldsAndOnlyNeededPoiTags() {
        val map = OverpassParser.parse(sample)
        val withExtraTag = map.copy(pois = map.pois.map { it.copy(tags = it.tags + ("unused" to "value")) })
        val output = ByteArrayOutputStream()
        MapFeaturesCodec.writeGzip(withExtraTag, output)
        assertEquals(map, MapFeaturesCodec.readGzip(output.toByteArray().inputStream()))
        val museum = map.pois.single { it.category == PoiCategory.MUSEUM }
        assertEquals(mapOf("wikipedia" to "ja:試験館", "ele" to "-3 m", "addr:city" to "試験市",
            "tourism" to "museum"), museum.tags)
        assertThrows(JSONException::class.java) { OverpassParser.parse("""{"elements":[],"remark":"timeout"}""") }
    }

    @Test
    fun filtersLinearFeaturesEvenWhenTheyHaveWikipediaArticles() {
        fun classify(id: String, tags: Map<String, String>) =
            PoiClassifier.classify(id, LatLng(0.0, 0.0), mapOf("name" to "試験", "wikipedia" to "ja:試験") + tags)
        val excluded = listOf(
            "osm:relation:1" to mapOf("type" to "route", "route" to "subway"),
            "osm:relation:2" to mapOf("type" to "boundary"),
            "osm:relation:3" to mapOf("boundary" to "administrative"),
            "osm:way:4" to mapOf("highway" to "primary"),
            "osm:way:5" to mapOf("railway" to "subway"),
            "osm:way:6" to mapOf("waterway" to "river"),
        )
        excluded.forEach { (id, tags) -> assertNull(id, classify(id, tags)) }
        val kept = listOf(
            mapOf("railway" to "station") to PoiCategory.STATION,
            mapOf("man_made" to "tower") to PoiCategory.TOWER,
            mapOf("amenity" to "place_of_worship") to PoiCategory.TEMPLE_SHRINE,
        )
        kept.forEach { (tags, category) ->
            val poi = checkNotNull(classify("osm:way:10", tags))
            assertEquals(category, poi.category)
            assertTrue(PoiClassifier.isArCandidate(poi))
        }
    }

    @Test
    fun namedVenuesKeepTheirCategoriesInTheExistingCacheFormat() {
        val features = OverpassParser.parsePois("""
            {"elements":[
              {"type":"node","id":1,"lat":0,"lon":0,"tags":{"amenity":"cafe","name:ja":"喫茶店","wikipedia":"ja:喫茶店"}},
              {"type":"node","id":2,"lat":0,"lon":0,"tags":{"shop":"convenience","name":"コンビニ"}},
              {"type":"node","id":3,"lat":0,"lon":0,"tags":{"tourism":"hotel","name":"ホテル"}},
              {"type":"node","id":4,"lat":0,"lon":0,"tags":{"amenity":"hospital","name":"病院"}},
              {"type":"node","id":5,"lat":0,"lon":0,"tags":{"amenity":"bar"}}
            ]}
        """.trimIndent())
        val cached = MapFeaturesCodec.decode(MapFeaturesCodec.encode(features))
        assertEquals(features, cached)
        assertEquals(listOf(NearbyPoiCategory.FOOD, NearbyPoiCategory.SHOP, NearbyPoiCategory.LODGING, NearbyPoiCategory.PUBLIC),
            cached.pois.map { it.nearbyCategory })
        assertTrue(cached.pois.all(PoiClassifier::isArCandidate))
        assertEquals(0.35, cached.pois.first().importance, 0.001)
        assertEquals(0.25, cached.pois[1].importance, 0.001)
    }

    @Test
    fun classifiesHeightImportanceAndRemoteEligibility() {
        fun classify(vararg tags: Pair<String, String>) =
            checkNotNull(PoiClassifier.classify("osm:way:1", LatLng(0.0, 0.0), mapOf("name" to "試験") + tags))
        assertEquals(PoiCategory.TOWER, classify("building" to "yes", "height" to "100m").category)
        val smallBuilding = classify("building" to "yes", "building:levels" to "10")
        assertEquals(32.0, smallBuilding.heightMeters!!, 0.001)
        assertEquals(0.328, smallBuilding.importance, 0.001)
        assertTrue(smallBuilding.heightIsEstimated)
        assertEquals(12.0, classify("building" to "yes").heightMeters!!, 0.001)
        val station = classify("railway" to "station", "wikipedia" to "ja:試験", "height" to "45.5")
        assertEquals(PoiCategory.STATION, station.category)
        assertEquals(0.7, station.importance, 0.001)
        assertFalse(station.heightIsEstimated)
        assertEquals(45.5, station.heightMeters!!, 0.001)
        assertEquals(0.8, classify("historic" to "yes").importance, 0.001)
        assertEquals(10.0, classify("amenity" to "place_of_worship").heightMeters!!, 0.001)
        assertNull(PoiClassifier.parseHeight("lots"))
        assertEquals(45.0, PoiClassifier.parseHeight("45")!!, 0.001)

        val far = OverpassParser.parsePois("""
            {"elements":[
              {"type":"way","id":1,"center":{"lat":0,"lon":0},"tags":{"building":"yes","height":"149","name":"Low"}},
              {"type":"way","id":2,"center":{"lat":0,"lon":0},"tags":{"building":"yes","height":"150","name":"Tall"}},
              {"type":"node","id":1,"lat":0,"lon":0,"tags":{"man_made":"tower","name:ja":"試験塔"}}
            ]}
        """.trimIndent(), far = true).pois
        assertEquals(listOf("osm:way:2", "osm:node:1"), far.map { it.id })
        assertEquals(2L, far.first().buildingId)
        assertEquals(60.0, far.last().heightMeters!!, 0.001)
    }

    @Test
    fun requestsNodeCoordinatesAndWayCentersForPoiTiles() {
        val query = OverpassQueries.poiTile(TileKey(14, 14552, 6451))
        assertTrue(query.startsWith("[out:json][timeout:60];"))
        assertTrue(query.contains("node[railway=station][name]"))
        assertTrue(query.contains("[building][height][name]"))
        assertTrue(query.contains("""[building]["building:levels"][name]"""))
        assertTrue(query.contains("""[shop]["name:ja"]"""))
        for (kind in listOf("cafe", "hospital", "hotel")) assertTrue(query.contains(kind))
        assertFalse(query.contains("[building][name]("))
        assertFalse(query.contains("[~"))
        assertTrue(query.contains("out body;"))
        assertTrue(query.endsWith("out center tags;"))
        assertTrue(OverpassQueries.farTile(TileKey(12, 3638, 1612)).startsWith("[out:json][timeout:60];"))
    }
}
