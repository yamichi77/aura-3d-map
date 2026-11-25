package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OsmTileRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val tile = TileKey(16, 32000, 32000)
    private val empty = """{"elements":[]}"""
    private val fixture get() = checkNotNull(javaClass.getResource("/overpass-synthetic.json")).readText()

    @Test
    fun freshCacheSkipsNetworkAndStaleCacheRefreshesOrSurvivesFailure() = runBlocking {
        val clock = FakeClock()
        var requests = 0
        var online = true
        var connected = true
        val client = OverpassClient("test", clock = clock, transport = OverpassTransport { _, _, _ ->
            requests++
            if (!connected) throw IOException("test connection failure")
            if (requests == 1) empty else fixture
        })
        val tiles = OsmTileRepository(temporary.root, client, clock, { online })

        assertEquals(TileSource.NETWORK, tiles.mapTile(tile).source)
        assertEquals(TileSource.CACHE, tiles.mapTile(tile).source)
        assertEquals(1, requests)
        clock.now += DAY * 31
        val refreshed = tiles.mapTile(tile)
        assertEquals(TileSource.NETWORK, refreshed.source)
        assertEquals(2, refreshed.features.buildings.size)
        clock.now += DAY * 31
        online = false
        val offline = tiles.mapTile(tile)
        assertEquals(TileFailure.OFFLINE, offline.failure)
        assertEquals(TileSource.CACHE, offline.source)
        assertEquals(refreshed.features, offline.features)
        assertEquals(2, requests)
        online = true
        connected = false
        val stale = tiles.mapTile(tile)
        assertEquals(TileFailure.NETWORK, stale.failure)
        assertEquals(refreshed.features, stale.features)
        assertEquals(listOf(10_000L, 30_000L, 60_000L), clock.sleeps)
        assertEquals(6, requests)
    }

    @Test
    fun retries429And504OnInjectedEndpointButReturnsOtherHttpErrors() = runBlocking {
        val clock = FakeClock()
        val endpoint = URL("https://example.invalid/interpreter")
        var count = 0
        val client = OverpassClient("test", endpoint, clock, OverpassTransport { actual, agent, query ->
            assertEquals(endpoint, actual)
            assertEquals("aura-3d-maps/test (Android XR)", agent)
            assertEquals("test query", query)
            when (++count) {
                1 -> throw HttpStatusException(429)
                2 -> throw HttpStatusException(504)
                else -> throw HttpStatusException(403)
            }
        })
        val status = try {
            client.query("test query")
            null
        } catch (e: HttpStatusException) {
            e.status
        }
        assertEquals(403, status)
        assertEquals(listOf(10_000L, 30_000L), clock.sleeps)
        assertEquals(3, count)
    }

    @Test
    fun overlappingRequestsShareTheSameAttemptAndAreaEmitsProgress() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        val client = OverpassClient("test", transport = OverpassTransport { _, _, _ ->
            requests++
            started.complete(Unit)
            release.await()
            throw HttpStatusException(403)
        })
        val tiles = OsmTileRepository(temporary.root, client)
        val first = async { tiles.mapTile(tile) }
        started.await()
        val sameTile = async(start = CoroutineStart.UNDISPATCHED) { tiles.mapTile(tile) }
        release.complete(Unit)
        assertEquals(first.await(), sameTile.await())
        assertEquals(1, requests)

        val center = LatLng(0.0, 0.0)
        val onlineClient = OverpassClient("test", transport = OverpassTransport { _, _, _ -> fixture })
        val area = MapAreaRepository(OsmTileRepository(temporary.root, onlineClient))
        val snapshots = area.mapArea(center, 300.0).toList()
        val keys = TileMath.tilesCovering(center, 390.0, 16)
        assertEquals(keys.size + 1, snapshots.size)
        assertEquals(keys.size, snapshots.first().loadingTiles)
        assertEquals(0, snapshots.last().loadingTiles)
        assertEquals(2, snapshots.last().features.buildings.size)
        assertFalse(snapshots.last().offline)
        assertTrue(snapshots.drop(1).all { it.failedTiles == 0 })
        assertNull(first.await().features.pois.firstOrNull())
    }

    @Test
    fun demoModePrefersBundledTilesAndPoiAreaFiltersAndDeduplicatesById() = runBlocking {
        val center = LatLng(0.0, 0.0)
        val near = """{"elements":[
            {"type":"node","id":1,"lat":0,"lon":0,"tags":{"name":"試験塔","man_made":"tower"}},
            {"type":"node","id":2,"lat":0,"lon":0.025,"tags":{"name":"範囲外","railway":"station"}}
        ]}"""
        val far = """{"elements":[
            {"type":"node","id":1,"lat":0,"lon":0,"tags":{"name":"試験塔","man_made":"tower"}},
            {"type":"node","id":3,"lat":0,"lon":0.05,"tags":{"name":"遠くの塔","man_made":"tower"}},
            {"type":"node","id":4,"lat":0,"lon":0.1,"tags":{"name":"範囲外の塔","man_made":"tower"}}
        ]}"""
        fun gzip(json: String) = ByteArrayOutputStream().apply {
            MapFeaturesCodec.writeGzip(OverpassParser.parsePois(json), this)
        }.toByteArray()
        val nearBytes = gzip(near)
        val farBytes = gzip(far)
        val demo = DemoDataset { path ->
            when {
                path.startsWith("demo/tokyo_station/osm/poi/14/") -> nearBytes.inputStream()
                path.startsWith("demo/tokyo_station/osm/far/12/") -> farBytes.inputStream()
                else -> null
            }
        }
        val client = OverpassClient("test", transport = OverpassTransport { _, _, _ -> error("Unexpected network use") })
        val tiles = OsmTileRepository(temporary.root, client, isOnline = { false }, demoDataset = demo)
        val nearKey = TileMath.tileOf(center, 14)
        assertEquals(TileSource.NONE, tiles.poiTile(nearKey).source)
        assertEquals(TileSource.ASSET, tiles.poiTile(nearKey, demo = true).source)
        val snapshots = PoiAreaRepository(tiles).poisAround(center, demo = true).toList()
        assertEquals(listOf(emptyList(), listOf("osm:node:1"), listOf("osm:node:1", "osm:node:3")),
            snapshots.map { pois -> pois.map { it.id } })
    }

    private class FakeClock(var now: Long = 1_700_000_000_000L) : Clock {
        val sleeps = mutableListOf<Long>()
        override fun nowMillis() = now
        override suspend fun sleep(millis: Long) { sleeps += millis }
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1_000L
    }
}
