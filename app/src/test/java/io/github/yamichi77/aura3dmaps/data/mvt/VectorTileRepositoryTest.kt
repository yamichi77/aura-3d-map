package io.github.yamichi77.aura3dmaps.data.mvt

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.osm.TileFailure
import io.github.yamichi77.aura3dmaps.data.osm.TileSource
import io.github.yamichi77.aura3dmaps.geo.TileKey
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VectorTileRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val clock = TestClock()
    private val key = TileKey(14, 14552, 6451)
    private val tile = mvtTile(mvtLayer("poi", mvtPoi("Station", 100, 100)))

    @Test
    fun persistsRawBytesUsesFreshCacheAndRefreshesOrFallsBackToStaleFiles() = runBlocking {
        val requests = mutableListOf<String>()
        var tileJsonOnline = true
        var tilesOnline = true
        var online = true
        var version = "v1"
        fun repository() = VectorTileRepository(temporary.root, "test", clock, { online },
            transport = VectorTileTransport { url, agent ->
                requests += url.toString()
                assertEquals("aura-3d-maps/test (Android XR)", agent)
                if (url == TILE_JSON_URL) {
                    if (!tileJsonOnline) throw IOException("TileJSON down")
                    tileJson(version)
                } else {
                    if (!tilesOnline) throw IOException("Tiles down")
                    tile
                }
            })
        val first = repository().tile(key)
        assertEquals(TileSource.NETWORK, first.source)
        val initialUrl = "https://tiles.example/v1/14/14552/6451.pbf"
        assertEquals(listOf(TILE_JSON_URL.toString(), initialUrl), requests)
        assertArrayEquals(tile, temporary.root.resolve(vectorTilePath(key)).readBytes())
        assertArrayEquals(tileJson("v1"), temporary.root.resolve("mvt/tilejson.json").readBytes())

        version = "v2"
        val repo = repository()
        assertEquals(TileSource.CACHE, repo.tile(key).source)
        val neighbor = key.copy(x = key.x + 1)
        assertEquals(TileSource.NETWORK, repo.tile(neighbor).source)
        assertEquals("https://tiles.example/v1/14/14553/6451.pbf", requests.last())
        assertEquals(3, requests.size)

        clock.now += DAY * 31
        tileJsonOnline = false
        assertEquals(TileSource.NETWORK, repo.tile(key).source)
        assertEquals(listOf(TILE_JSON_URL.toString(), initialUrl), requests.takeLast(2))
        tileJsonOnline = true
        val refreshed = repo.tile(neighbor)
        assertEquals(TileSource.NETWORK, refreshed.source)
        assertEquals("https://tiles.example/v2/14/14553/6451.pbf", requests.last())

        clock.now += DAY * 31
        tilesOnline = false
        val stale = repository().tile(neighbor)
        assertEquals(TileSource.CACHE, stale.source)
        assertEquals(TileFailure.NETWORK, stale.failure)
        assertEquals(refreshed.features, stale.features)
        online = false
        val calls = requests.size
        assertEquals(TileFailure.OFFLINE, repository().tile(neighbor).failure)
        assertEquals(calls, requests.size)
    }

    @Test
    fun missingTileJsonStopsTileDownload() = runBlocking {
        val repo = VectorTileRepository(temporary.root, "test", transport = VectorTileTransport { url, _ ->
            assertEquals(TILE_JSON_URL, url)
            """{"tiles":["https://example.invalid/missing-placeholders"]}""".encodeToByteArray()
        })
        assertEquals(TileSource.NONE, repo.tile(key).source)
    }

    @Test
    fun remembersSixDecodedTilesAndEvictsLeastRecentlyUsed() = runBlocking {
        val reads = mutableListOf<String>()
        val dataset = DemoDataset { path ->
            reads += path
            tile.inputStream()
        }
        val repo = VectorTileRepository(temporary.root, "test", demoDataset = dataset,
            transport = VectorTileTransport { _, _ -> error("Demo must not use HTTP") })
        val keys = List(7) { key.copy(x = key.x + it) }
        for (loaded in keys.take(6)) assertEquals(TileSource.ASSET, repo.tile(loaded, demo = true).source)
        repo.tile(keys[0], demo = true)
        repo.tile(keys[6], demo = true)
        repo.tile(keys[0], demo = true)
        assertEquals(7, reads.size)
        repo.tile(keys[1], demo = true)
        assertEquals(8, reads.size)
        assertTrue(reads.last().endsWith(vectorTilePath(keys[1])))
    }

    @Test
    fun reusesDecodedFeaturesForOverlappingAreasAndOnlyReadsNewTiles() = runBlocking {
        val reads = mutableListOf<String>()
        val repo = VectorTileRepository(temporary.root, "test", demoDataset = DemoDataset {
            reads += it
            tile.inputStream()
        })
        val shared = key.copy(x = key.x + 1)
        val entering = key.copy(x = key.x + 2)
        repo.tile(key, demo = true)
        val decoded = repo.tile(shared, demo = true).features
        val cached = repo.cachedTiles(listOf(shared, entering), demo = true)
        assertEquals(setOf(shared), cached.keys)
        assertSame(decoded, cached.getValue(shared).features)
        assertSame(decoded, repo.tile(shared, demo = true).features)
        repo.tile(entering, demo = true)
        assertEquals(listOf(key, shared, entering).map { "${DemoDataset.TOKYO_DIRECTORY}/${vectorTilePath(it)}" }, reads)
    }

    @Test
    fun concurrentLoadsShareTileRequestAndLimitNetworkConcurrencyToTwo() = runBlocking {
        withTimeout(5_000) {
            val started = Channel<String>(Channel.UNLIMITED)
            val release = CompletableDeferred<Unit>()
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val requests = ConcurrentLinkedQueue<String>()
            val repo = VectorTileRepository(temporary.root, "test", transport = VectorTileTransport { url, _ ->
                if (url == TILE_JSON_URL) tileJson("v1") else {
                    val count = active.incrementAndGet()
                    peak.accumulateAndGet(count, ::maxOf)
                    requests.add(url.path)
                    started.send(url.path)
                    release.await()
                    active.decrementAndGet()
                    tile
                }
            })
            val first = async { repo.tile(key) }
            assertTrue(started.receive().endsWith("/14552/6451.pbf"))
            val duplicate = async(start = CoroutineStart.UNDISPATCHED) { repo.tile(key) }
            val second = async { repo.tile(key.copy(x = key.x + 1)) }
            assertTrue(started.receive().endsWith("/14553/6451.pbf"))
            val third = async(start = CoroutineStart.UNDISPATCHED) { repo.tile(key.copy(x = key.x + 2)) }
            assertNull(withTimeoutOrNull(150) { started.receive() })
            release.complete(Unit)
            assertEquals(first.await().features, duplicate.await().features)
            assertEquals(TileSource.NETWORK, second.await().source)
            assertEquals(TileSource.NETWORK, third.await().source)
            assertEquals(3, requests.size)
            assertEquals(2, peak.get())
        }
    }

    private fun tileJson(version: String) =
        """{"tiles":["https://tiles.example/$version/{z}/{x}/{y}.pbf"]}""".encodeToByteArray()

    private class TestClock(var now: Long = 1_700_000_000_000L) : Clock {
        override fun nowMillis() = now
        override suspend fun sleep(millis: Long) { now += millis }
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1_000L
    }
}
