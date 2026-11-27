package io.github.yamichi77.aura3dmaps.data.wiki

import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Test

class WikipediaGeoSearchTest {
    @Test
    fun parsesOnlyValidCoordinatesAndPreservesTheSummaryTag() {
        val articles = parseWikipediaGeoSearch("""
            {"query":{"geosearch":[
              {"pageid":12,"title":"試験寺","lat":35.0,"lon":139.0},
              {"pageid":13,"title":"座標不正","lat":95.0,"lon":139.0},
              {"pageid":14,"title":"欠測","lat":35.0},
              {"pageid":15,"title":" ","lat":35.0,"lon":139.0}
            ]}}
        """.trimIndent().encodeToByteArray())
        val article = articles.single()
        assertEquals("wiki:12", article.id)
        assertEquals("試験寺", article.name)
        assertEquals(NearbyPoiCategory.WIKI, article.nearbyCategory)
        assertEquals(PoiSource.WIKI, article.source)
        assertEquals(mapOf("wikipedia" to "ja:試験寺"), article.tags)
        assertEquals(LatLng(35.0, 139.0), article.position)
    }

    @Test
    fun mergesSameNamesAndSubstringsWithinOneHundredFiftyMeters() {
        val center = LatLng(35.0, 139.0)
        fun poi(id: String, name: String, east: Double) = Poi(id, name, GeoMath.fromEnu(center, east, 0.0),
            PoiCategory.LANDMARK, null, null, null, 0.5, source = PoiSource.OSM)
        fun wiki(id: String, title: String, east: Double) =
            poi("wiki:$id", title, east).copy(tags = mapOf("wikipedia" to "ja:$title"), source = PoiSource.WIKI)
        val same = poi("osm:node:1", "試験寺", 0.0)
        val substring = poi("osm:node:2", "試験会館", 250.0)
        val distant = poi("osm:node:3", "資料館", 500.0)
        val unmatched = wiki("33", "資料館", 651.0)
        val merged = mergeWikipediaPois(listOf(same, substring, distant),
            listOf(wiki("31", "試験寺", 149.0), wiki("32", "旧試験会館", 100.001), unmatched))
        assertEquals(listOf(same.id, substring.id, distant.id, unmatched.id), merged.map { it.id })
        assertEquals("ja:試験寺", merged.first().tags["wikipedia"])
        assertEquals("ja:旧試験会館", merged[1].tags["wikipedia"])
        assertEquals(0.6, merged.first().importance, 1e-6)
        assertEquals(distant, merged[2])
    }
}
