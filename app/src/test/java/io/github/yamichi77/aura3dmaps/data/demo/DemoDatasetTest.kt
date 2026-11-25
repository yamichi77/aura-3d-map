package io.github.yamichi77.aura3dmaps.data.demo

import io.github.yamichi77.aura3dmaps.data.osm.OsmTileKind
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileRepository
import io.github.yamichi77.aura3dmaps.data.osm.OverpassClient
import io.github.yamichi77.aura3dmaps.data.osm.OverpassTransport
import io.github.yamichi77.aura3dmaps.data.osm.TileSource
import io.github.yamichi77.aura3dmaps.geo.TileMath
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DemoDatasetTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun readsAtLeast500UniqueBuildingsFromAssetsWhileOffline() = runBlocking {
        val assets = File("src/main/assets")
        assertTrue(assets.resolve("demo/ATTRIBUTION.txt").isFile)
        val directory = assets.resolve(DemoDataset.TOKYO_DIRECTORY)
        assumeTrue("Tokyo demo assets were unavailable at fetch time", directory.isDirectory)
        val dataset = DemoDataset { path -> assets.resolve(path).takeIf(File::isFile)?.inputStream() }
        val overpass = OverpassClient("test", transport = OverpassTransport { _, _, _ ->
            error("Demo assets must load offline")
        })
        val tiles = OsmTileRepository(temporary.root, overpass, isOnline = { false }, demoDataset = dataset)
        val center = DemoDataset.TOKYO_CENTER
        val map = TileMath.tilesCovering(center, 700.0, OsmTileKind.MAP.zoom).map { tiles.mapTile(it, demo = true) }
        val pois = TileMath.tilesCovering(center, 2_000.0, OsmTileKind.POI.zoom).map { tiles.poiTile(it, demo = true) }
        val far = TileMath.tilesCovering(center, 10_000.0, OsmTileKind.FAR.zoom).map { tiles.farTile(it, demo = true) }
        for (tile in map + pois + far) assertEquals(TileSource.ASSET, tile.source)
        assertTrue(map.flatMap { it.features.buildings }.distinctBy { it.id }.size >= 500)
        assertTrue(pois.any { it.features.pois.isNotEmpty() })
        assertTrue(far.any { it.features.pois.isNotEmpty() })
        val demKeys = TileMath.tilesCovering(center, 2_000.0, 14)
        for (key in demKeys) {
            val image = dataset.open("dem/14/${key.x}_${key.y}.png")?.use { ImageIO.read(it) }
            assertNotNull(image)
            assertEquals(256, image!!.width)
            assertEquals(256, image.height)
        }
        assertTrue(directory.walkTopDown().filter(File::isFile).sumOf(File::length) <= 8_000_000L)
    }
}
