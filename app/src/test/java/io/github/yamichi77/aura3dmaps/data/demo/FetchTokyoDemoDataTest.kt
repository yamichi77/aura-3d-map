package io.github.yamichi77.aura3dmaps.data.demo

import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.data.elevation.GsiDemTileClient
import io.github.yamichi77.aura3dmaps.data.mvt.OpenMapTilesMapper
import io.github.yamichi77.aura3dmaps.data.mvt.TILE_JSON_URL
import io.github.yamichi77.aura3dmaps.data.mvt.tileUrl
import io.github.yamichi77.aura3dmaps.data.mvt.vectorTilePath
import io.github.yamichi77.aura3dmaps.data.mvt.vectorTileTemplate
import io.github.yamichi77.aura3dmaps.data.osm.MapFeaturesCodec
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileKind
import io.github.yamichi77.aura3dmaps.data.requestBytes
import io.github.yamichi77.aura3dmaps.data.userAgent
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaGeoSearchClient
import io.github.yamichi77.aura3dmaps.data.wiki.fetchWikipediaGeoSearch
import io.github.yamichi77.aura3dmaps.data.wiki.parseWikipediaGeoSearch
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.imageio.ImageIO
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Invoked explicitly by scripts/fetch-demo-data.ps1. Ordinary unit tests stay offline. */
class FetchTokyoDemoDataTest {
    @Test
    fun fetch() {
        val projectPath = System.getenv("AURA3D_FETCH_TOKYO_DEMO")
        assumeTrue(!projectPath.isNullOrBlank())
        val project = File(projectPath!!)
        val destination = project.resolve("app/src/main/assets/${DemoDataset.TOKYO_DIRECTORY}")
        val staging = project.resolve("build/demo-download/t2b")
        val center = DemoDataset.TOKYO_CENTER
        val vectorKeys = TileMath.tilesCovering(center, 1_500.0, 14)
        val demKeys = TileMath.tilesCovering(center, 2_000.0, 14)
        val agent = userAgent(BuildConfig.VERSION_NAME)

        runBlocking {
            if (destination.isDirectory) {
                refreshPois(destination, center, agent)
                return@runBlocking
            }
            val paths = mutableListOf<String>()
            val metadata = staging.resolve("mvt/tilejson.json")
            if (!metadata.isFile) {
                val bytes = requestBytes(TILE_JSON_URL, agent)
                vectorTileTemplate(bytes)
                metadata.writeAtomically { it.writeBytes(bytes) }
            }
            val template = vectorTileTemplate(metadata.readBytes())
            for (key in vectorKeys) {
                val path = vectorTilePath(key)
                val file = staging.resolve(path)
                if (!file.isFile) {
                    println("OpenFreeMap $path")
                    val bytes = requestBytes(tileUrl(template, key), agent)
                    OpenMapTilesMapper.decode(key, bytes)
                    file.writeAtomically { it.writeBytes(bytes) }
                }
                paths += path
            }
            val gsi = GsiDemTileClient(BuildConfig.VERSION_NAME)
            for (key in demKeys) {
                val path = "dem/14/${key.x}_${key.y}.png"
                val file = staging.resolve(path)
                if (!file.isFile) {
                    println("GSI $path")
                    val png = checkNotNull(gsi.fetch(key)) { "Missing DEM tile $key" }
                    val image = checkNotNull(ImageIO.read(png.inputStream()))
                    assertEquals(256, image.width)
                    assertEquals(256, image.height)
                    file.writeAtomically { it.writeBytes(png) }
                }
                paths += path
            }
            val wikiPath = WikipediaGeoSearchClient.ASSET_PATH
            saveWikipedia(staging.resolve(wikiPath), center, agent)
            paths += wikiPath
            val attributionBytes = destination.resolveSibling("ATTRIBUTION.txt").length()
            val requiredBytes = paths.sumOf { staging.resolve(it).length() } + attributionBytes
            assertTrue("Required Tokyo demo tiles use $requiredBytes bytes", requiredBytes <= MAX_BYTES)
            val osm = listOf(OsmTileKind.POI to 2_000.0, OsmTileKind.FAR to 10_000.0)
                .flatMap { (kind, radius) -> TileMath.tilesCovering(center, radius, kind.zoom).map { kind to it } }
            paths += fetchOverpass(staging, osm, agent, MAX_BYTES - requiredBytes)
            val ready = Files.createTempDirectory(staging.parentFile!!.toPath(), "demo-ready-")
            for (path in paths) staging.resolve(path).copyTo(ready.resolve(path).toFile())
            Files.move(ready, destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            val bytes = paths.sumOf { destination.resolve(it).length() } + attributionBytes
            println("Tokyo demo: ${vectorKeys.size} MVT, ${demKeys.size} DEM, " +
                "${paths.count { it.startsWith("osm/") }} Overpass, $bytes bytes")
        }
    }

    private suspend fun refreshPois(destination: File, center: LatLng, agent: String) {
        val wiki = destination.resolve(WikipediaGeoSearchClient.ASSET_PATH)
        var bytes = destination.parentFile!!.walkTopDown().filter(File::isFile).sumOf(File::length)
        assertTrue("Tokyo demo uses $bytes bytes", bytes <= MAX_BYTES)
        try {
            bytes += saveWikipedia(wiki, center, agent, MAX_BYTES - bytes + wiki.length())
        } catch (e: IOException) {
            println("Wikipedia GeoSearch: kept previous asset (${e.message})")
        } catch (e: JSONException) {
            println("Wikipedia GeoSearch: kept previous asset (${e.message})")
        }
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
        val deadline = System.nanoTime() + Duration.ofMinutes(20).toNanos()
        val kind = OsmTileKind.POI
        val queue = ArrayDeque(TileMath.tilesCovering(center, 2_000.0, kind.zoom))
        var updated = 0
        while (queue.isNotEmpty() && remainingMillis(deadline) > 0) {
            val key = queue.removeFirst()
            val path = kind.assetPath(key)
            val file = destination.resolve(path)
            try {
                val response = requestOverpass(client, agent, kind.query(key), remainingMillis(deadline))
                val features = kind.parse(response)
                val output = java.io.ByteArrayOutputStream().also { MapFeaturesCodec.writeGzip(features, it) }.toByteArray()
                val nextBytes = bytes - file.length() + output.size
                if (nextBytes <= MAX_BYTES) {
                    file.writeAtomically { it.writeBytes(output) }
                    bytes = nextBytes
                    updated++
                    println("Overpass $path: ${features.pois.size} POIs")
                } else {
                    println("Overpass $path: kept previous tile (8 MB budget)")
                }
                if (queue.isNotEmpty()) delay(minOf(2_000, remainingMillis(deadline)))
            } catch (e: IOException) {
                println("Overpass $path: ${e.message}")
                queue.addLast(key)
                delay(minOf(60_000, remainingMillis(deadline)))
            } catch (e: JSONException) {
                println("Overpass $path: ${e.message}")
                queue.addLast(key)
                delay(minOf(60_000, remainingMillis(deadline)))
            }
        }
        println("Tokyo demo: refreshed $updated POI tiles, ${queue.size} timed out, $bytes bytes")
    }

    private suspend fun saveWikipedia(file: File, center: LatLng, agent: String, budget: Long = MAX_BYTES): Long {
        val bytes = fetchWikipediaGeoSearch(center, agent)
        val articles = parseWikipediaGeoSearch(bytes)
        if (bytes.size > budget) throw IOException("8 MB budget")
        val delta = bytes.size - file.length()
        file.writeAtomically { it.writeBytes(bytes) }
        println("Wikipedia GeoSearch: ${articles.size} articles")
        return delta
    }

    private suspend fun fetchOverpass(
        staging: File,
        keys: List<Pair<OsmTileKind, TileKey>>,
        agent: String,
        budget: Long,
    ): List<String> {
        val deadline = System.nanoTime() + Duration.ofMinutes(15).toNanos()
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
        val queue = ArrayDeque(keys)
        val included = mutableListOf<String>()
        var bytesLeft = budget
        while (queue.isNotEmpty() && remainingMillis(deadline) > 0 && bytesLeft > 0) {
            val (kind, key) = queue.removeFirst()
            val path = kind.assetPath(key)
            val file = staging.resolve(path)
            if (!file.isFile) {
                val failure = try {
                    println("Overpass $path")
                    val response = requestOverpass(client, agent, kind.query(key), remainingMillis(deadline))
                    val features = kind.parse(response)
                    file.writeAtomically { temporary ->
                        temporary.outputStream().use { MapFeaturesCodec.writeGzip(features, it) }
                    }
                    null
                } catch (e: IOException) {
                    e
                } catch (e: JSONException) {
                    e
                }
                if (failure != null) {
                    println("Overpass $path: ${failure.message}")
                    queue.addLast(kind to key)
                    delay(minOf(60_000, remainingMillis(deadline)))
                    continue
                }
                delay(minOf(2_000, remainingMillis(deadline)))
            }
            if (file.length() <= bytesLeft) {
                included += path
                bytesLeft -= file.length()
            }
        }
        if (queue.isNotEmpty()) println("Overpass: ${queue.size} tiles omitted")
        return included
    }

    private fun requestOverpass(client: HttpClient, agent: String, query: String, budgetMillis: Long): String {
        val form = "data=" + URLEncoder.encode(query, Charsets.UTF_8)
        val request = HttpRequest.newBuilder(URI("https://overpass-api.de/api/interpreter"))
            .header("User-Agent", agent)
            .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            .POST(HttpRequest.BodyPublishers.ofString(form)).build()
        val response = client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
        try {
            val result = response.get(budgetMillis.coerceIn(1, 90_000), TimeUnit.MILLISECONDS)
            if (result.statusCode() !in 200..299) throw IOException("HTTP ${result.statusCode()}")
            return result.body()
        } catch (e: TimeoutException) {
            throw IOException("Request timed out", e)
        } catch (e: ExecutionException) {
            throw IOException(e.cause?.message, e)
        } finally {
            response.cancel(true)
        }
    }

    private fun remainingMillis(deadline: Long) =
        TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()).coerceAtLeast(0)

    private companion object {
        const val MAX_BYTES = 8_000_000L
    }
}
