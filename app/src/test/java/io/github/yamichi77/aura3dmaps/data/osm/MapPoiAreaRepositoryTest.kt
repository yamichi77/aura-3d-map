package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.mvt.MvtFixtureFeature
import io.github.yamichi77.aura3dmaps.data.mvt.MvtType
import io.github.yamichi77.aura3dmaps.data.mvt.TILE_JSON_URL
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileRepository
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileTransport
import io.github.yamichi77.aura3dmaps.data.mvt.mvtLayer
import io.github.yamichi77.aura3dmaps.data.mvt.mvtPoi
import io.github.yamichi77.aura3dmaps.data.mvt.mvtTile
import io.github.yamichi77.aura3dmaps.data.mvt.rectangle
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
    fun fallsBackToVectorPoisIfOverpassTileFailsAndOtherwisePrefersOverpassFeed() = runBlocking {
        val vector = vectorTiles(mvtTile(mvtLayer("poi", mvtPoi("Vector Station", 2048, 2048))))
        var overpassAvailable = false
        val client = OverpassClient("test", transport = OverpassTransport { _, _, query ->
            if (query != OverpassQueries.poiTile(key)) """{"elements":[]}"""
            else {
                if (!overpassAvailable) throw HttpStatusException(403)
                """{"elements":[{"type":"node","id":7,"lat":${center.lat},"lon":${center.lng},
                    "tags":{"name":"Overpass Station","railway":"station"}}]}"""
            }
        })
        val repo = PoiAreaRepository(OsmTileRepository(temporary.root, client, vectorTiles = vector))
        val fallback = repo.poisAround(center).toList().last().single()
        assertEquals("mvt:14/8192/8192#0", fallback.id)
        assertEquals("Vector Station", fallback.name)
        overpassAvailable = true
        val original = repo.poisAround(center).toList().last().single()
        assertEquals("osm:node:7", original.id)
    }

    private fun vectorTiles(bytes: ByteArray) = VectorTileRepository(
        temporary.root, "test", transport = VectorTileTransport { url, _ ->
            if (url == TILE_JSON_URL) {
                """{"tiles":["https://example.invalid/{z}/{x}/{y}.pbf"]}""".encodeToByteArray()
            } else {
                assertEquals("/14/${key.x}/${key.y}.pbf", url.path)
                bytes
            }
        },
    )
}
