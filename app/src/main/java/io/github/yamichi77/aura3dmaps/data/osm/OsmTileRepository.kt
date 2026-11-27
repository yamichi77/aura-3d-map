package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.SystemDataClock
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.isFresh
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileRepository
import io.github.yamichi77.aura3dmaps.data.optionalData
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataClient
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException

enum class TileSource { CACHE, NETWORK, ASSET, NONE }

enum class TileFailure { OFFLINE, NETWORK, HTTP, INVALID_RESPONSE }

data class TileResult(
    val features: MapFeatures,
    val source: TileSource,
    val failure: TileFailure? = null,
)

internal enum class OsmTileKind(
    val zoom: Int,
    private val directory: String,
    val query: (TileKey) -> String,
    val parse: (String) -> MapFeatures,
) {
    POI(14, "osm/poi/14", OverpassQueries::poiTile, { OverpassParser.parsePois(it) }),
    FAR(12, "osm/far/12", OverpassQueries::farTile, { OverpassParser.parsePois(it, far = true) });

    fun path(key: TileKey): String = "$directory/${key.x}_${key.y}.json.gz"

    // Android packaging expands assets ending in .gz and strips that suffix.
    fun assetPath(key: TileKey): String = path(key).removeSuffix(".gz") + ".gzip"
}

class OsmTileRepository(
    private val filesDir: File,
    private val client: OverpassClient,
    private val clock: Clock = SystemDataClock,
    private val isOnline: () -> Boolean = { true },
    private val demoDataset: DemoDataset? = null,
    internal val vectorTiles: VectorTileRepository = VectorTileRepository(
        filesDir, BuildConfig.VERSION_NAME, clock, isOnline, demoDataset,
    ),
    internal val wikidata: WikidataClient = WikidataClient(
        filesDir, BuildConfig.VERSION_NAME, clock, isOnline, demoDataset,
    ),
) {
    private data class Request(val kind: OsmTileKind, val key: TileKey, val demo: Boolean)

    private val inFlight = ConcurrentHashMap<Request, CompletableDeferred<TileResult?>>()

    suspend fun poiTile(key: TileKey, demo: Boolean = false): TileResult = tile(OsmTileKind.POI, key, demo)
    suspend fun farTile(key: TileKey, demo: Boolean = false): TileResult = tile(OsmTileKind.FAR, key, demo)

    internal fun resolveLocalHeight(poi: Poi, demo: Boolean): Poi = HeightResolver.resolve(poi) {
        val keys = TileMath.tilesCovering(poi.position, HeightResolver.TOWER_SEARCH_METERS, 14)
        vectorTiles.loadedBuildings(keys, demo)
    }

    private suspend fun tile(kind: OsmTileKind, key: TileKey, demo: Boolean): TileResult {
        require(key.z == kind.zoom && key.x in 0 until (1 shl key.z) && key.y in 0 until (1 shl key.z))
        val request = Request(kind, key, demo)
        while (true) {
            val pending = CompletableDeferred<TileResult?>()
            val existing = inFlight.putIfAbsent(request, pending)
            if (existing != null) {
                existing.await()?.let { return it }
                continue
            }
            var result: TileResult? = null
            try {
                return withContext(Dispatchers.IO) { loadTile(kind, key, demo) }.also { result = it }
            } finally {
                inFlight.remove(request, pending)
                pending.complete(result)
            }
        }
    }

    private suspend fun loadTile(kind: OsmTileKind, key: TileKey, demo: Boolean): TileResult {
        val path = kind.path(key)
        if (demo) {
            optionalData { demoDataset?.open(kind.assetPath(key))?.use(MapFeaturesCodec::readGzip) }?.let {
                return TileResult(it, TileSource.ASSET)
            }
            return TileResult(MapFeatures(), TileSource.NONE, TileFailure.OFFLINE)
        }
        // The expanded POI query needs to run even if an older, smaller result is still fresh.
        val file = File(filesDir, if (kind == OsmTileKind.POI) path.replace("osm/poi/", "osm/poi-v2/") else path)
        suspend fun readCache(cache: File) =
            if (cache.isFile) optionalData { cache.inputStream().use(MapFeaturesCodec::readGzip) } else null
        val current = readCache(file)
        if (current != null && file.isFresh(clock.nowMillis(), MAX_AGE_MILLIS)) {
            return TileResult(current, TileSource.CACHE)
        }
        val cached = current ?: if (kind == OsmTileKind.POI) readCache(File(filesDir, path)) else null
        fun fallback(failure: TileFailure) = TileResult(
            cached ?: MapFeatures(), if (cached == null) TileSource.NONE else TileSource.CACHE, failure,
        )
        if (!isOnline()) return fallback(TileFailure.OFFLINE)

        val features = try {
            kind.parse(client.query(kind.query(key)))
        } catch (_: HttpStatusException) {
            return fallback(TileFailure.HTTP)
        } catch (_: IOException) {
            return fallback(TileFailure.NETWORK)
        } catch (_: JSONException) {
            return fallback(TileFailure.INVALID_RESPONSE)
        }
        optionalData {
            file.writeAtomically { temporary ->
                temporary.outputStream().use { MapFeaturesCodec.writeGzip(features, it) }
                temporary.setLastModified(clock.nowMillis())
            }
        }
        return TileResult(features, TileSource.NETWORK)
    }

    private companion object {
        const val MAX_AGE_MILLIS = 30 * 24 * 60 * 60 * 1_000L
    }
}
