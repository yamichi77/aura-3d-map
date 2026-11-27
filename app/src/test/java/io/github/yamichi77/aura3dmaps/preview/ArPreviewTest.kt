package io.github.yamichi77.aura3dmaps.preview

import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.ar.ArPipeline
import io.github.yamichi77.aura3dmaps.ar.ArProjectionInput
import io.github.yamichi77.aura3dmaps.ar.ArSafety
import io.github.yamichi77.aura3dmaps.ar.ElevationModel
import io.github.yamichi77.aura3dmaps.ar.GroundElevation
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.elevation.DemDecoder
import io.github.yamichi77.aura3dmaps.data.elevation.DemTileSource
import io.github.yamichi77.aura3dmaps.data.elevation.ElevationRepository
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaGeoSearchClient
import io.github.yamichi77.aura3dmaps.diagnostics.pinCountFields
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileRepository
import io.github.yamichi77.aura3dmaps.data.osm.OverpassClient
import io.github.yamichi77.aura3dmaps.data.osm.OverpassTransport
import io.github.yamichi77.aura3dmaps.data.osm.PoiAreaRepository
import io.github.yamichi77.aura3dmaps.data.osm.PoiClassifier
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataClient
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.heading.NorthSource
import io.github.yamichi77.aura3dmaps.location.MotionState
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArPreviewTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun writesTokyoPreviewsFacingSkytreeAndTokyoTower() = runTest {
        val directory = File(if (File("src/test").isDirectory) ".." else ".", "build/previews")
        val assets = File("src/main/assets")
        val dataset = DemoDataset { path -> assets.resolve(path).takeIf(File::isFile)?.inputStream() }
        val tiles = OsmTileRepository(temporary.root, OverpassClient("test", transport = OverpassTransport { _, _, _ ->
            error("Tokyo demo POIs must come from assets")
        }), demoDataset = dataset, wikidata = WikidataClient(temporary.root, "test", demoDataset = dataset,
            fetch = { _, _ -> error("Tokyo demo heights must come from assets") }))
        val elevation = ElevationRepository(
            temporary.root, DemTileSource { error("Tokyo demo DEM must come from assets") },
            decodePng = { bytes ->
                val image = ImageIO.read(bytes.inputStream())
                val size = DemDecoder.TILE_SIZE
                DemDecoder.decode(image.getRGB(0, 0, size, size, null, 0, size))
            },
            demoDataset = dataset,
        )
        val north = NorthEstimate(0.0, 0.0)
        val geoSearch = WikipediaGeoSearchClient(temporary.root, "test", { false }, dataset)
        val pois = PoiAreaRepository(tiles, geoSearch::nearby).poisAround(DemoDataset.TOKYO_CENTER, demo = true).last()
        val input = ArProjectionInput(DemoDataset.TOKYO_CENTER, Vec3.ZERO, north, NorthSource.DEMO,
            pois, AppMode.AR, null, 0, null, null)
        val frame = ArPipeline(
            ElevationModel(GroundElevation { elevation.groundElevation(it, demo = true) }), demoTokyo = true,
        ).project(input)
        val candidates = pois.filter(PoiClassifier::isArCandidate)
        val excludedNames = listOf("東京メトロ半蔵門線 : 渋谷→押上", "千代田区", "環状三号線", "外堀通り")
        for (name in excludedNames) {
            assertTrue("Admitted legacy POI $name", candidates.none { it.name == name })
        }
        assertTrue(frame.placements.any { it.poi.category == PoiCategory.STATION })
        assertTrue(frame.placements.any { it.poi.category == PoiCategory.TEMPLE_SHRINE })
        for (category in NearbyPoiCategory.entries) {
            assertTrue("Missing Tokyo demo category $category", pois.any { it.nearbyCategory == category })
        }
        println("Tokyo AR ${frame.pinCountFields()}")
        val labelled = frame.pins.visible.map { it.id }.toSet()
        for ((name, id) in mapOf("東京タワー" to "osm:relation:4247312", "東京スカイツリー" to "osm:way:288269147")) {
            val pin = frame.placements.single { it.id == id }
            assertEquals(name, pin.poi.name)
            assertTrue("$name has no label after decluttering", id in labelled)
        }
        val tower = frame.placements.single { it.id == DemoDataset.TOKYO_TOWER_ID }
        val skytree = frame.placements.single { it.id == DemoDataset.TOKYO_SKYTREE_ID }
        assertEquals(HeightSource.WIKIDATA, tower.poi.heightSource)
        assertEquals(332.6, frame.elevations.getValue(tower.id).heightMeters, 1e-6)
        assertTrue("Tokyo Tower elevation=${tower.elevationDegrees}°", tower.elevationDegrees in 5.0..7.0)
        val skytreeHeight = frame.elevations.getValue(skytree.id).heightMeters
        assertEquals(HeightSource.WIKIDATA, skytree.poi.heightSource)
        assertTrue("Tokyo Skytree height=${skytreeHeight}m", skytreeHeight >= 600.0)
        println("Tokyo Tower elevation=${tower.elevationDegrees}°, Tokyo Skytree height=${skytreeHeight}m " +
            "(${skytree.poi.heightSource})")
        for ((name, bearing) in listOf("north-east" to skytree.bearingDegrees, "south-west" to tower.bearingDegrees)) {
            val visuals = ArSafety.filter(frame.pins, MotionState.STOPPED, true, north, Vec3.ZERO, -bearing)
            val file = File(directory, "ar-demo-tokyo-$name.png")
            val visibleHeads = PreviewRenderer.writeArPng(file, visuals, bearing)
            assertTrue("$name visibleHeads=$visibleHeads", visibleHeads > 0)
        }
    }
}
