package io.github.yamichi77.aura3dmaps.data.wiki

import io.github.yamichi77.aura3dmaps.data.coordinates
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.isFresh
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.nonBlankString
import io.github.yamichi77.aura3dmaps.data.optionalData
import io.github.yamichi77.aura3dmaps.data.requestBytes
import io.github.yamichi77.aura3dmaps.data.userAgent
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.File
import java.net.URI
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class WikipediaGeoSearchClient(
    private val filesDir: File,
    versionName: String,
    private val isOnline: () -> Boolean,
    private val demoDataset: DemoDataset,
) {
    private val agent = userAgent(versionName)
    private val requests = Mutex()

    suspend fun nearby(center: LatLng, demo: Boolean): List<Poi> = withContext(Dispatchers.IO) {
        if (demo) return@withContext optionalData {
            demoDataset.open(ASSET_PATH)?.use { parseWikipediaGeoSearch(it.readBytes()) }
        }.orEmpty()
        val lat = (center.lat * 1000).roundToInt()
        val lon = (center.lng * 1000).roundToInt()
        val file = filesDir.resolve("wiki/geosearch/${lat}_${lon}.json")
        requests.withLock {
            val cached = if (file.isFile) optionalData { parseWikipediaGeoSearch(file.readBytes()) } else null
            if (!isOnline() || (cached != null && file.isFresh(System.currentTimeMillis(), SEVEN_DAYS))) {
                return@withLock cached.orEmpty()
            }
            optionalData {
                val bytes = fetchWikipediaGeoSearch(center, agent)
                val pois = parseWikipediaGeoSearch(bytes)
                optionalData { file.writeAtomically { it.writeBytes(bytes) } }
                pois
            } ?: cached.orEmpty()
        }
    }

    companion object {
        const val ASSET_PATH = "wiki/geosearch.json"
        private const val SEVEN_DAYS = 7 * 24 * 60 * 60 * 1_000L
    }
}

internal suspend fun fetchWikipediaGeoSearch(center: LatLng, agent: String): ByteArray =
    requestBytes(
        URI("https://ja.wikipedia.org/w/api.php?action=query&list=geosearch" +
            "&gscoord=${center.lat}%7C${center.lng}&gsradius=2000&gslimit=500&format=json").toURL(),
        agent,
    )

internal fun parseWikipediaGeoSearch(bytes: ByteArray): List<Poi> {
    val entries = JSONObject(bytes.toString(Charsets.UTF_8)).getJSONObject("query").getJSONArray("geosearch")
    return (0 until entries.length()).mapNotNull { index ->
        val entry = entries.optJSONObject(index) ?: return@mapNotNull null
        val id = entry.optLong("pageid").takeIf { it > 0 } ?: return@mapNotNull null
        val title = entry.nonBlankString("title") ?: return@mapNotNull null
        val position = coordinates(entry.optDouble("lat"), entry.optDouble("lon")) ?: return@mapNotNull null
        Poi("wiki:$id", title, position, PoiCategory.LANDMARK, null, null, null, 0.5,
            mapOf("wikipedia" to "ja:$title"), PoiSource.WIKI)
    }.distinctBy(Poi::id)
}

internal fun mergeWikipediaPois(osm: List<Poi>, wikipedia: List<Poi>): List<Poi> {
    if (wikipedia.isEmpty()) return osm
    val merged = osm.toMutableList()
    val names = osm.map { it.name.lowercase() }
    for (article in wikipedia) {
        val title = article.name.lowercase()
        val candidates = osm.indices.mapNotNull { index ->
            val name = names[index]
            if (name.isBlank() || (!name.contains(title) && !title.contains(name))) return@mapNotNull null
            val distance = GeoMath.distanceMeters(osm[index].position, article.position)
            index.takeIf { distance <= 150.0 }?.let { it to distance }
        }
        val match = candidates.minWithOrNull(compareBy<Pair<Int, Double>> { names[it.first] != title }
            .thenBy { it.second })?.first
        if (match == null) {
            merged += article
        } else {
            val poi = merged[match]
            if (poi.tags["wikipedia"].isNullOrBlank()) {
                merged[match] = poi.copy(tags = poi.tags + article.tags, importance = (poi.importance + 0.1).coerceAtMost(1.0))
            }
        }
    }
    return merged
}
