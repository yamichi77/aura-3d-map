package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.mvt.MvtFixtureFeature
import io.github.yamichi77.aura3dmaps.data.mvt.MvtType
import io.github.yamichi77.aura3dmaps.data.mvt.TILE_JSON_URL
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileRepository
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileTransport
import io.github.yamichi77.aura3dmaps.data.mvt.mvtLayer
import io.github.yamichi77.aura3dmaps.data.mvt.mvtPoi
import io.github.yamichi77.aura3dmaps.data.mvt.mvtTile
import io.github.yamichi77.aura3dmaps.data.mvt.rectangle
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataClient
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MapPoiAreaRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val key = TileKey(14, 8192, 8192)
    private val center = TileMath.tilePoint(key, 2048, 2048, 4096)

    @Test
    fun deliversVectorShapesBeforeOverpassAndMergesOnlySameNamesWithin40Meters() = runBlocking {
        withTimeout(5_000) {
            val allowOverpass = CompletableDeferred<Unit>()
            val vector = vectorTiles(mvtTile(
                mvtLayer("building", MvtFixtureFeature(MvtType.POLYGON,
                    listOf(rectangle(1970, 1970, 2200, 2200)), mapOf("render_height" to 68), id = 123u)),
                mvtLayer("poi", mvtPoi("Near", 2080, 2048), mvtPoi("Far", 2150, 2048), mvtPoi("Other", 2049, 2048)),
            ))
            val client = OverpassClient("test", transport = OverpassTransport { _, _, query ->
                assertEquals(OverpassQueries.poiTile(key), query)
                allowOverpass.await()
                """{"elements":[
                    {"type":"node","id":1,"lat":${center.lat},"lon":${center.lng},
                     "tags":{"name":"Near","railway":"station","wikipedia":"ja:試験駅","height":"80"}},
                    {"type":"node","id":2,"lat":${center.lat},"lon":${center.lng},
                     "tags":{"name":"Far","railway":"station"}}
                ]}"""
            })
            val repo = MapAreaRepository(OsmTileRepository(temporary.root, client, vectorTiles = vector))
            val snapshots = repo.mapArea(center, 300.0).onEach {
                if (it.features.buildings.isNotEmpty()) allowOverpass.complete(Unit)
            }.toList()

            assertEquals(1, snapshots.first().loadingTiles)
            assertEquals(0, snapshots[1].loadingTiles)
            assertEquals(listOf("Near", "Far", "Other"), snapshots[1].features.pois.map { it.name })
            val last = snapshots.last()
            assertEquals(123L, last.features.buildings.single().id)
            assertEquals(0, last.loadingTiles)
            assertEquals(0, last.failedTiles)
            assertFalse(last.offline)
            assertEquals(listOf("Far", "Other", "Near", "Far"), last.features.pois.map { it.name })
            val near = last.features.pois.single { it.name == "Near" }
            assertEquals("osm:node:1", near.id)
            assertEquals("ja:試験駅", near.tags["wikipedia"])
            assertEquals(80.0, near.heightMeters!!, 0.001)
            assertEquals(123L, near.buildingId)
            assertTrue(last.features.pois.first().id.startsWith("mvt:"))
        }
    }

    @Test
    fun supplementsAnOverpassTileWithVectorPoisAndPrefersOsmForTheSamePin() = runBlocking {
        val vector = vectorTiles(mvtTile(mvtLayer("poi", mvtPoi("Station", 2048, 2048),
            mvtPoi("Cafe", 2055, 2055, mapOf("class" to "cafe", "subclass" to "cafe")))))
        var overpassAvailable = false
        val client = OverpassClient("test", transport = OverpassTransport { _, _, query ->
            if (query != OverpassQueries.poiTile(key)) """{"elements":[]}"""
            else {
                if (!overpassAvailable) throw HttpStatusException(403)
                """{"elements":[{"type":"node","id":7,"lat":${center.lat},"lon":${center.lng},
                    "tags":{"name":"Station","railway":"station"}}]}"""
            }
        })
        val repo = PoiAreaRepository(OsmTileRepository(temporary.root, client, vectorTiles = vector))
        val fallback = repo.poisAround(center).toList().last().single { it.name == "Station" }
        assertEquals("mvt:14/8192/8192#0", fallback.id)
        overpassAvailable = true
        val merged = repo.poisAround(center).toList().last()
        assertEquals(listOf("Cafe", "Station"), merged.map { it.name })
        assertEquals("osm:node:7", merged.single { it.name == "Station" }.id)
    }

    @Test
    fun emitsTheOsmHeightThenPublishesWikidataWhileFarTilesAreStillLoading() = runBlocking {
        withTimeout(5_000) {
            val allowWikidata = CompletableDeferred<Unit>()
            val allowFarTiles = CompletableDeferred<Unit>()
            val localQueries = TileMath.tilesCovering(center, 2_000.0, 14).map(OverpassQueries::poiTile).toSet()
            val client = OverpassClient("test", transport = OverpassTransport { _, _, query ->
                if (query !in localQueries) allowFarTiles.await()
                if (query == OverpassQueries.poiTile(key)) towerTags(""","height":"21","wikidata":"Q183536"""")
                else """{"elements":[]}"""
            })
            val wikidata = WikidataClient(temporary.root, "test", fetch = { _, _ ->
                allowWikidata.await()
                """{"success":1,"entities":{"Q183536":{"claims":{"P2048":[{"rank":"normal","mainsnak":{
                    "datavalue":{"type":"quantity","value":{"amount":"+332.6","unit":"http://www.wikidata.org/entity/Q11573"}}
                }}]}}}}"""
            })
            val repo = PoiAreaRepository(OsmTileRepository(temporary.root, client, wikidata = wikidata,
                vectorTiles = VectorTileRepository(temporary.root, "test", isOnline = { false })))
            val snapshots = repo.poisAround(center).onEach { pois ->
                when (pois.singleOrNull()?.heightSource) {
                    HeightSource.OSM_TAG -> allowWikidata.complete(Unit)
                    HeightSource.WIKIDATA -> allowFarTiles.complete(Unit)
                    else -> Unit
                }
            }.toList()
            assertEquals(listOf(null, 21.0, 332.6), snapshots.map { it.singleOrNull()?.heightMeters })
            assertEquals(HeightSource.WIKIDATA, snapshots.last().single().heightSource)
        }
    }

    @Test
    fun towerUsesTheVectorHeightOnceTheTileIsAvailable() = runBlocking {
        val vector = vectorTiles(mvtTile(mvtLayer("building", MvtFixtureFeature(MvtType.POLYGON,
            listOf(rectangle(2060, 2030, 2100, 2060)), mapOf("render_height" to 68), id = 123u))))
        val client = OverpassClient("test", transport = OverpassTransport { _, _, query ->
            if (query == OverpassQueries.poiTile(key)) towerTags(""","building:levels":"12"""")
            else """{"elements":[]}"""
        })
        val repo = PoiAreaRepository(OsmTileRepository(temporary.root, client, vectorTiles = vector))
        val withTile = repo.poisAround(center).toList().last().single()
        assertEquals(HeightSource.VECTOR_TILE, withTile.heightSource)
        assertEquals(68.0, withTile.heightMeters!!, 1e-6)
    }

    private fun towerTags(extra: String) = """{"elements":[{"type":"node","id":1,"lat":${center.lat},"lon":${center.lng},
        "tags":{"name":"Test Tower","man_made":"tower"$extra}}]}"""

    private fun vectorTiles(bytes: ByteArray) = VectorTileRepository(
        temporary.root, "test", transport = VectorTileTransport { url, _ ->
            if (url == TILE_JSON_URL) {
                """{"tiles":["https://example.invalid/{z}/{x}/{y}.pbf"]}""".encodeToByteArray()
            } else {
                if (url.path != "/14/${key.x}/${key.y}.pbf") throw HttpStatusException(404)
                bytes
            }
        },
    )
}
