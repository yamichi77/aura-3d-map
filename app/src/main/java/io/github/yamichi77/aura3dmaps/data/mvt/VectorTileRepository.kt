package io.github.yamichi77.aura3dmaps.data.mvt

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.SystemDataClock
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.isFresh
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.optionalData
import io.github.yamichi77.aura3dmaps.data.osm.TileFailure
import io.github.yamichi77.aura3dmaps.data.osm.TileResult
import io.github.yamichi77.aura3dmaps.data.osm.TileSource
import io.github.yamichi77.aura3dmaps.data.requestBytes
import io.github.yamichi77.aura3dmaps.data.userAgent
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import io.github.yamichi77.aura3dmaps.geo.TileKey
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

fun interface VectorTileTransport {
    suspend fun get(url: URL, userAgent: String): ByteArray
}

class VectorTileRepository(
    filesDir: File,
    versionName: String,
    private val clock: Clock = SystemDataClock,
    private val isOnline: () -> Boolean = { true },
    private val demoDataset: DemoDataset? = null,
    private val transport: VectorTileTransport = VectorTileTransport { url, agent -> requestBytes(url, agent) },
) {
    private data class Request(val key: TileKey, val demo: Boolean)
    private data class CachedTile(val features: MapFeatures, val timestamp: Long)

    private val userAgent = userAgent(versionName)
    private val cacheDir = filesDir
    private val tileJson = filesDir.resolve("mvt/tilejson.json")
    private val tileJsonLock = Mutex()
    private val concurrentLoads = Semaphore(2)
    private val inFlight = ConcurrentHashMap<Request, CompletableDeferred<TileResult?>>()
    private val memory = LinkedHashMap<Request, CachedTile>(6, 0.75f, true)

    internal fun loadedBuildings(keys: List<TileKey>, demo: Boolean) = synchronized(memory) {
        keys.flatMap { memory[Request(it, demo)]?.features?.buildings.orEmpty() }
    }

    internal fun cachedTiles(keys: List<TileKey>, demo: Boolean): Map<TileKey, TileResult> = synchronized(memory) {
        keys.mapNotNull { key -> cachedTile(Request(key, demo))?.let { key to it } }.toMap()
    }

    private fun cachedTile(request: Request): TileResult? {
        val tile = memory[request] ?: return null
        return when {
            request.demo -> TileResult(tile.features, TileSource.ASSET)
            clock.nowMillis() - tile.timestamp in 0..TILE_AGE_MILLIS -> TileResult(tile.features, TileSource.CACHE)
            else -> null
        }
    }

    suspend fun tile(key: TileKey, demo: Boolean = false): TileResult {
        require(key.z == 14 && key.x in 0 until (1 shl key.z) && key.y in 0 until (1 shl key.z))
        val request = Request(key, demo)
        synchronized(memory) { cachedTile(request) }?.let { return it }
        while (true) {
            val pending = CompletableDeferred<TileResult?>()
            val existing = inFlight.putIfAbsent(request, pending)
            if (existing != null) {
                existing.await()?.let { return it }
                continue
            }
            var result: TileResult? = null
            try {
                return withContext(Dispatchers.IO) {
                    concurrentLoads.withPermit { load(request) }
                }.also { result = it }
            } finally {
                inFlight.remove(request, pending)
                pending.complete(result)
            }
        }
    }

    private suspend fun load(request: Request): TileResult {
        val key = request.key
        val path = vectorTilePath(key)
        val inMemory = synchronized(memory) { memory[request] }
        if (request.demo) {
            val features = inMemory?.features ?: optionalData {
                demoDataset?.open(path)?.use { OpenMapTilesMapper.decode(key, it.readBytes()) }
            }?.also { remember(request, CachedTile(it, clock.nowMillis())) }
            return if (features != null) TileResult(features, TileSource.ASSET) else missing(TileFailure.OFFLINE)
        }
        val file = cacheDir.resolve(path)
        val cached = inMemory ?: optionalData {
            if (!file.isFile) null else CachedTile(OpenMapTilesMapper.decode(key, file.readBytes()), file.lastModified())
        }?.also { remember(request, it) }
        if (cached != null && clock.nowMillis() - cached.timestamp in 0..TILE_AGE_MILLIS) {
            return TileResult(cached.features, TileSource.CACHE)
        }
        fun fallback(failure: TileFailure) =
            cached?.let { TileResult(it.features, TileSource.CACHE, failure) } ?: missing(failure)
        if (!isOnline()) return fallback(TileFailure.OFFLINE)

        val template = template() ?: return fallback(TileFailure.NETWORK)
        val bytes = try {
            transport.get(tileUrl(template, key), userAgent)
        } catch (_: HttpStatusException) {
            return fallback(TileFailure.HTTP)
        } catch (_: IOException) {
            return fallback(TileFailure.NETWORK)
        }
        val features = optionalData { OpenMapTilesMapper.decode(key, bytes) }
            ?: return fallback(TileFailure.INVALID_RESPONSE)
        val now = clock.nowMillis()
        optionalData { save(file, bytes, now) }
        remember(request, CachedTile(features, now))
        return TileResult(features, TileSource.NETWORK)
    }

    private fun remember(request: Request, tile: CachedTile) = synchronized(memory) {
        memory[request] = tile
        if (memory.size > 6) memory.remove(memory.keys.first())
    }

    private suspend fun template(): String? = tileJsonLock.withLock {
        val cached = optionalData { vectorTileTemplate(tileJson.readBytes()) }
        if (cached != null && tileJson.isFresh(clock.nowMillis(), DAY_MILLIS)) return@withLock cached
        val bytes = optionalData { transport.get(TILE_JSON_URL, userAgent) } ?: return@withLock cached
        val template = optionalData { vectorTileTemplate(bytes) } ?: return@withLock cached
        optionalData { save(tileJson, bytes, clock.nowMillis()) }
        template
    }

    private fun save(file: File, bytes: ByteArray, timestamp: Long) {
        file.writeAtomically {
            it.writeBytes(bytes)
            it.setLastModified(timestamp)
        }
    }

    private fun missing(failure: TileFailure) = TileResult(MapFeatures(), TileSource.NONE, failure)

    private companion object {
        const val DAY_MILLIS = 24 * 60 * 60 * 1_000L
        const val TILE_AGE_MILLIS = 30 * DAY_MILLIS
    }
}

internal val TILE_JSON_URL = URL("https://tiles.openfreemap.org/planet")

internal fun vectorTilePath(key: TileKey) = "mvt/${key.z}/${key.x}_${key.y}.pbf"

internal fun vectorTileTemplate(bytes: ByteArray): String {
    val urls = JSONObject(bytes.decodeToString()).getJSONArray("tiles")
    for (index in 0 until urls.length()) {
        val template = urls.getString(index)
        if (!listOf("{z}", "{x}", "{y}").all(template::contains)) continue
        val url = tileUrl(template, TileKey(14, 0, 0))
        if (url.protocol in setOf("https", "http") && url.host.isNotBlank()) return template
    }
    error("No XYZ tile URL in TileJSON")
}

internal fun tileUrl(template: String, key: TileKey): URL = URL(
    template.replace("{z}", key.z.toString()).replace("{x}", key.x.toString()).replace("{y}", key.y.toString()),
)
