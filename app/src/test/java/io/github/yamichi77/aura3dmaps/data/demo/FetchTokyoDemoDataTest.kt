package io.github.yamichi77.aura3dmaps.data.demo

import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import io.github.yamichi77.aura3dmaps.data.elevation.GsiDemTileClient
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.data.osm.MapFeaturesCodec
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileKind
import io.github.yamichi77.aura3dmaps.data.osm.OverpassClient
import io.github.yamichi77.aura3dmaps.geo.TileMath
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.imageio.ImageIO
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
        check(!destination.exists()) { "Tokyo demo assets already exist: $destination" }
        val staging = project.resolve("build/demo-download")
        runBlocking {
            val overpass = OverpassClient(BuildConfig.VERSION_NAME)
            val center = DemoDataset.TOKYO_CENTER
            val radii = mapOf(OsmTileKind.MAP to 700.0, OsmTileKind.POI to 2_000.0, OsmTileKind.FAR to 10_000.0)
            val osm = radii.flatMap { (kind, radius) ->
                TileMath.tilesCovering(center, radius, kind.zoom).map { kind to it }
            }
            val demKeys = TileMath.tilesCovering(center, 2_000.0, 14)
            val files = mutableListOf<String>()
            for ((kind, key) in osm) {
                val path = kind.path(key)
                val file = staging.resolve(path)
                if (!file.isFile) {
                    println("Overpass $path")
                    val query = kind.query(key)
                    val response = try {
                        overpass.query(query)
                    } catch (e: HttpStatusException) {
                        if (e.status != 502) throw e
                        delay(10_000)
                        overpass.query(query)
                    }
                    val features = kind.parse(response)
                    file.writeAtomically { temporary ->
                        temporary.outputStream().use { MapFeaturesCodec.writeGzip(features, it) }
                    }
                    delay(2_000)
                }
                files += path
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
                files += path
            }
            val mapPaths = osm.filter { it.first == OsmTileKind.MAP }.map { (kind, key) -> kind.path(key) }
            val buildings = mapPaths.flatMap { path ->
                staging.resolve(path).inputStream().use(MapFeaturesCodec::readGzip).buildings
            }.distinctBy { it.id }
            assertTrue("Only ${buildings.size} unique buildings", buildings.size >= 500)
            if (files.sumOf { staging.resolve(it).length() } > MAX_BYTES) {
                for (path in mapPaths) {
                    val file = staging.resolve(path)
                    val features = file.inputStream().use(MapFeaturesCodec::readGzip)
                    val reduced = features.copy(roads = features.roads.filter { it.roadClass != RoadClass.PATH })
                    file.writeAtomically { temporary ->
                        temporary.outputStream().use { MapFeaturesCodec.writeGzip(reduced, it) }
                    }
                }
            }
            val bytes = files.sumOf { staging.resolve(it).length() }
            assertTrue("Demo is $bytes bytes", bytes <= MAX_BYTES)
            val ready = Files.createTempDirectory(staging.parentFile!!.toPath(), "demo-ready-")
            for (path in files) staging.resolve(path).copyTo(ready.resolve(path).toFile())
            Files.move(ready, destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            println("Tokyo demo: ${buildings.size} buildings, ${osm.size} OSM tiles, ${demKeys.size} DEM tiles, $bytes bytes")
        }
    }

    private companion object {
        const val MAX_BYTES = 8_000_000L
    }
}
