package io.github.yamichi77.aura3dmaps.data.demo

import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileRepository
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileTransport
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileKind
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileRepository
import io.github.yamichi77.aura3dmaps.data.osm.OverpassClient
import io.github.yamichi77.aura3dmaps.data.osm.OverpassTransport
import io.github.yamichi77.aura3dmaps.data.osm.TileSource
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataClient
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaGeoSearchClient
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.json.JSONObject

class DemoDatasetTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun decodesBundledTokyoStationAndElevationTilesOffline() = runBlocking {
        val assets = File("src/main/assets")
        val attribution = assets.resolve("demo/ATTRIBUTION.txt")
        assertTrue(attribution.readText().contains("OpenFreeMap © OpenMapTiles Data from OpenStreetMap (ODbL)"))
        assertTrue(attribution.readText().contains("高さ: Wikidata（CC0）"))
        val directory = assets.resolve(DemoDataset.TOKYO_DIRECTORY)
        val dataset = DemoDataset { path -> assets.resolve(path).takeIf(File::isFile)?.inputStream() }
        val tiles = VectorTileRepository(temporary.root, "test", isOnline = { false }, demoDataset = dataset,
            transport = VectorTileTransport { _, _ -> error("Demo tiles must load offline") })
        val center = DemoDataset.TOKYO_CENTER
        val vectorKeys = TileMath.tilesCovering(center, 1_500.0, 14)
        val map = vectorKeys.fold(MapFeatures()) { all, key ->
            val tile = tiles.tile(key, demo = true)
            assertEquals("Demo MVT $key", TileSource.ASSET, tile.source)
            all + tile.features
        }
        assertTrue("Only ${map.buildings.size} buildings", map.buildings.size >= 1_000)
        assertTrue(map.buildings.any { (it.heightMeters ?: 0.0) > 0 })
        assertTrue(map.roads.isNotEmpty())
        assertTrue(map.rails.isNotEmpty())
        assertTrue(map.areas.any { it.kind == AreaKind.WATER })
        assertTrue(map.pois.any { it.category == PoiCategory.STATION && it.name in setOf("東京", "東京駅") })
        val demKeys = TileMath.tilesCovering(center, 2_000.0, 14)
        for (key in demKeys) {
            val image = dataset.open("dem/14/${key.x}_${key.y}.png")?.use { ImageIO.read(it) }
            assertNotNull(image)
            assertEquals(256, image!!.width)
            assertEquals(256, image.height)
        }
        val osmFiles = directory.resolve("osm").walkTopDown().filter(File::isFile).toList()
        val osmTiles = OsmTileRepository(temporary.root, OverpassClient("test", transport = OverpassTransport { _, _, _ ->
            error("Demo POIs must load offline")
        }), isOnline = { false }, demoDataset = dataset, vectorTiles = tiles)
        val osmPois = osmFiles.flatMap { file ->
            val kind = when (file.parentFile?.name) {
                "14" -> OsmTileKind.POI
                "12" -> OsmTileKind.FAR
                else -> error("Unexpected Overpass asset path: $file")
            }
            val (x, y) = file.name.removeSuffix(".json.gzip").split('_').map(String::toInt)
            val key = TileKey(kind.zoom, x, y)
            val result = when (kind) {
                OsmTileKind.POI -> osmTiles.poiTile(key, demo = true)
                OsmTileKind.FAR -> osmTiles.farTile(key, demo = true)
            }
            assertEquals("Demo Overpass $key", TileSource.ASSET, result.source)
            result.features.pois
        }.distinctBy { it.id }
        val bundledHeights = dataset.open(WikidataClient.HEIGHTS_PATH)!!.bufferedReader().use { JSONObject(it.readText()) }
        // Additional OSM POIs can use their OSM or estimated heights until Wikidata heights are bundled.
        val landmarkIds = osmPois.filter { it.id in DemoDataset.TOKYO_AR_LANDMARK_IDS }.mapNotNull { it.tags["wikidata"] }
        assertEquals(2, landmarkIds.size)
        assertTrue(landmarkIds.all { bundledHeights.optDouble(it) > 0 })
        val articles = WikipediaGeoSearchClient(temporary.root, "test", { false }, dataset).nearby(center, demo = true)
        assertTrue(articles.size in 1..500)
        val bytes = directory.walkTopDown().filter(File::isFile).sumOf(File::length) + attribution.length()
        assertTrue(bytes <= 8_000_000L)
        println("Tokyo demo: ${vectorKeys.size} MVT, ${demKeys.size} DEM, ${osmFiles.size} Overpass, $bytes bytes")
        println("Tokyo MVT: ${map.buildings.size} buildings, ${map.roads.size} roads, ${map.rails.size} rails," +
            " ${map.areas.count { it.kind == AreaKind.WATER }} water areas, ${map.pois.size} POIs," +
            " ${map.pois.count { it.category == PoiCategory.STATION }} station POIs. Overpass: ${osmPois.size} POIs.")
    }
}
