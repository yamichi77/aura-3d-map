package io.github.yamichi77.aura3dmaps.data.demo

import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.osm.MapFeaturesCodec
import io.github.yamichi77.aura3dmaps.data.requestBytes
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataClient
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Invoked explicitly by scripts/fetch-demo-heights.ps1. */
class FetchTokyoWikidataHeightsTest {
    @Test
    fun fetch() {
        val project = System.getenv("AURA3D_FETCH_TOKYO_HEIGHTS")
        assumeTrue(!project.isNullOrBlank())
        val dataset = File(project, "app/src/main/assets/${DemoDataset.TOKYO_DIRECTORY}")
        val poiFiles = listOf("osm/poi/14", "osm/far/12").flatMap { path ->
            val files = dataset.resolve(path).listFiles { file -> file.name.endsWith(".json.gzip") }.orEmpty()
            check(files.size == 9) { "Expected 9 bundled POI tiles in $path, found ${files.size}" }
            files.toList()
        }
        val ids = poiFiles.flatMap { file ->
            file.inputStream().use(MapFeaturesCodec::readGzip).pois.mapNotNull { it.tags["wikidata"] }
        }.toSortedSet()
        val output = dataset.resolve(WikidataClient.HEIGHTS_PATH)
        check(!output.exists()) { "Tokyo demo heights are already bundled: $output" }
        val client = WikidataClient(File(project, "build/demo-download/t8"), BuildConfig.VERSION_NAME,
            fetch = { url, agent ->
                // Space requests for the anonymous API limit (10/minute).
                delay(6_500)
                println("Wikidata batch starting with ${url.query.substringAfter("&ids=").substringBefore("%7C")}")
                try {
                    requestBytes(url, agent, readTimeoutMillis = 45_000).decodeToString()
                } catch (error: HttpStatusException) {
                    if (error.status != 429) throw error
                    val seconds = error.retryAfterSeconds ?: 60L
                    println("Wikidata rate limited. Waiting $seconds seconds before retrying the batch.")
                    delay(seconds * 1_000L)
                    requestBytes(url, agent, readTimeoutMillis = 45_000).decodeToString()
                } catch (error: IOException) {
                    System.err.println("Wikidata request failed: ${error.message}")
                    throw error
                }
            })
        val heights = runBlocking { client.heights(ids) }
        check(heights.keys == ids) { "Wikidata returned ${heights.size}/${ids.size} results" }
        check(heights.values.any { it != null }) { "Wikidata returned no usable heights" }
        val json = JSONObject()
        for (id in ids) json.put(id, heights[id] ?: JSONObject.NULL)
        output.writeAtomically { it.writeText(json.toString(2) + "\n") }
        println("Tokyo Wikidata demo: ${ids.size} IDs, ${heights.values.count { it != null }} heights")
    }
}
