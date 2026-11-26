package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.osm.MapAreaRepository
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileRepository
import io.github.yamichi77.aura3dmaps.data.osm.OverpassClient
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaGeometryBuilder
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import java.io.File
import java.util.Locale
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TokyoPanTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun rebuildsTheTokyoDemoAtFourSuccessiveCenters() = runBlocking {
        val assets = File("src/main/assets")
        val demo = DemoDataset { path -> assets.resolve(path).takeIf(File::isFile)?.inputStream() }
        val tiles = OsmTileRepository(temporary.root, OverpassClient("test"), isOnline = { false }, demoDataset = demo)
        val source = HoloAreaSource(MapAreaRepository(tiles, isOnline = { false })) { true }
        val center = DemoDataset.TOKYO_CENTER

        suspend fun measure(offset: Int, radius: Int, run: Int) {
            val view = HoloViewState(GeoMath.fromEnu(center, offset.toDouble(), 0.0), radius)
            val before = System.nanoTime()
            val features = source.observe(view, demo = true).last().features
            val tilesReady = System.nanoTime()
            val geometry = DioramaGeometryBuilder.build(features, features.pois, view.geometryView())
            (geometry.buildingFaces + geometry.buildingEdges + listOf(geometry.roads, geometry.rails,
                geometry.water, geometry.parks, geometry.grid) + geometry.pins.flatMap { listOf(it.stemMesh, it.headMesh) })
                .forEach { it.pack(useVertexColors = true) }
            val complete = System.nanoTime()
            assertTrue(geometry.stats.drawnBuildings > 0)
            if (run > 0) println(String.format(Locale.ROOT,
                "tokyoPan run=%d shift=%d tilesMs=%.2f buildPackMs=%.2f triangles=%d",
                run, offset, (tilesReady - before) / 1_000_000.0, (complete - tilesReady) / 1_000_000.0,
                geometry.stats.triangleCount))
        }

        for (radius in listOf(300, 600, 150, 300)) measure(0, radius, 0)
        for (run in 1..3) for (shift in 1..4) measure(100 * shift, 300, run)
    }
}
