package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OsmTileRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val tile = TileKey(14, 8000, 8000)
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

        assertEquals(TileSource.NETWORK, tiles.poiTile(tile).source)
        assertEquals(TileSource.CACHE, tiles.poiTile(tile).source)
        assertEquals(1, requests)
        clock.now += DAY * 31
        val refreshed = tiles.poiTile(tile)
        assertEquals(TileSource.NETWORK, refreshed.source)
        assertEquals(4, refreshed.features.pois.size)
        clock.now += DAY * 31
        online = false
        val offline = tiles.poiTile(tile)
        assertEquals(TileFailure.OFFLINE, offline.failure)
        assertEquals(TileSource.CACHE, offline.source)
        assertEquals(refreshed.features, offline.features)
        assertEquals(2, requests)
        online = true
        connected = false
        val stale = tiles.poiTile(tile)
        assertEquals(TileFailure.NETWORK, stale.failure)
        assertEquals(refreshed.features, stale.features)
        assertTrue(clock.sleeps.isEmpty())
        assertEquals(3, requests)
    }

    @Test
    fun legacyPoiCacheWorksOfflineButAConnectionRefreshesTheExpandedQuery() = runBlocking {
        val old = temporary.root.resolve(OsmTileKind.POI.path(tile))
        old.parentFile!!.mkdirs()
        old.outputStream().use { MapFeaturesCodec.writeGzip(OverpassParser.parsePois(empty), it) }
        var online = false
        val client = OverpassClient("test", transport = OverpassTransport { _, _, query ->
            assertEquals(OverpassQueries.poiTile(tile), query)
            fixture
        })
        val tiles = OsmTileRepository(temporary.root, client, isOnline = { online })
        assertEquals(TileSource.CACHE, tiles.poiTile(tile).source)
        online = true
        val refreshed = tiles.poiTile(tile)
        assertEquals(TileSource.NETWORK, refreshed.source)
        assertTrue(refreshed.features.pois.isNotEmpty())
        assertEquals(refreshed.features, tiles.poiTile(tile).features)
        assertTrue(old.inputStream().use(MapFeaturesCodec::readGzip).pois.isEmpty())
    }

    @Test
    fun retries429Then502ThenReadTimeoutAndStopsAfterThirdRetry() = runBlocking {
        val clock = FakeClock()
        val endpoint = URL("https://example.invalid/interpreter")
        var count = 0
        val client = OverpassClient("test", endpoint, clock, OverpassTransport { actual, agent, query ->
            assertEquals(endpoint, actual)
            assertEquals("aura-3d-maps/test (Android XR)", agent)
            assertEquals("test query", query)
            when (++count) {
                1 -> throw HttpStatusException(429)
                2 -> throw HttpStatusException(502)
                3 -> throw SocketTimeoutException("Read timed out")
                else -> throw HttpStatusException(504)
            }
        })
        val status = try {
            client.query("test query")
            null
        } catch (e: HttpStatusException) {
            e.status
        }
        assertEquals(504, status)
        assertEquals(listOf(10_000L, 30_000L, 60_000L), clock.sleeps)
        assertEquals(4, count)
    }

    @Test
    fun retries504AndReturnsSuccessfulResponseWithoutExtraWaits() = runBlocking {
        val clock = FakeClock()
        var count = 0
        val client = OverpassClient("test", clock = clock, transport = OverpassTransport { _, _, _ ->
            if (++count == 1) throw HttpStatusException(504)
            empty
        })
        assertEquals(empty, client.query("test query"))
        assertEquals(listOf(10_000L), clock.sleeps)
        assertEquals(2, count)
    }

    @Test
    fun overlappingRequestsShareTheSameAttempt() = runBlocking {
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
        val first = async { tiles.poiTile(tile) }
        started.await()
        val sameTile = async(start = CoroutineStart.UNDISPATCHED) { tiles.poiTile(tile) }
        release.complete(Unit)
        assertEquals(first.await(), sameTile.await())
        assertEquals(TileFailure.HTTP, first.await().failure)
        assertEquals(1, requests)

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
