package io.github.yamichi77.aura3dmaps.preview

import androidx.xr.runtime.math.Vector3
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.ar.ArLeaderLine
import io.github.yamichi77.aura3dmaps.ar.ArPipeline
import io.github.yamichi77.aura3dmaps.ar.ArProjectionInput
import io.github.yamichi77.aura3dmaps.ar.ArSafety
import io.github.yamichi77.aura3dmaps.ar.ArUiPlacement
import io.github.yamichi77.aura3dmaps.ar.ElevationModel
import io.github.yamichi77.aura3dmaps.ar.GroundElevation
import io.github.yamichi77.aura3dmaps.ar.scene.leaderPose
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.elevation.DemDecoder
import io.github.yamichi77.aura3dmaps.data.elevation.DemTileSource
import io.github.yamichi77.aura3dmaps.data.elevation.ElevationRepository
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileRepository
import io.github.yamichi77.aura3dmaps.data.osm.OverpassClient
import io.github.yamichi77.aura3dmaps.data.osm.OverpassTransport
import io.github.yamichi77.aura3dmaps.data.osm.PoiAreaRepository
import io.github.yamichi77.aura3dmaps.data.osm.PoiClassifier
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataClient
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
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
    fun writesLeaderMeshPreviewAtTheSelectedCardPose() {
        val placement = checkNotNull(ArUiPlacement.card(Vec3.ZERO, Vec3(0.0, 3.0, -13.0)))
        val direction = placement.leaderEnd - placement.leaderStart
        val pose = leaderPose(placement.leaderStart, direction)
        val scale = direction.length().toFloat()
        val end = pose.transformPoint(Vector3(scale, 0f, 0f)).toVec3()
        assertTrue((end - placement.leaderEnd).length() < 1e-6)

        val mesh = ArLeaderLine.buildMesh()
        val positions = mesh.positions
        for (index in positions.indices step 3) {
            val point = pose.transformPoint(Vector3(positions[index] * scale, positions[index + 1], positions[index + 2]))
            positions[index] = point.x
            positions[index + 1] = point.y
            positions[index + 2] = point.z
        }
        val directory = File(if (File("src/test").isDirectory) ".." else ".", "build/previews")
        PreviewRenderer.writePng(File(directory, "ar-leader.png"),
            listOf(PreviewRenderer.Draw(mesh)),
            PreviewRenderer.Camera(Vec3.ZERO, Vec3(0.0, 0.0, -1.0), verticalFovDegrees = 41.0),
            width = 1100, height = 740)
    }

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
        val pois = PoiAreaRepository(tiles).poisAround(DemoDataset.TOKYO_CENTER, demo = true).last()
        val input = ArProjectionInput(DemoDataset.TOKYO_CENTER, Vec3.ZERO, north, NorthSource.DEMO,
            pois, AppMode.AR, null, 0, null, null)
        val frame = ArPipeline(
            ElevationModel(GroundElevation { elevation.groundElevation(it, demo = true) }), demoTokyo = true,
        ).project(input)
        val candidates = pois.filter(PoiClassifier::isArCandidate)
        val excludedNames = listOf("東京メトロ半蔵門線 : 渋谷→押上", "千代田区", "環状三号線", "外堀通り", "タリーズコーヒー", "お茶の水 大勝軒")
        for (name in excludedNames) {
            assertTrue("Expected legacy POI $name", pois.any { it.name == name })
            assertTrue("Admitted legacy POI $name", candidates.none { it.name == name })
        }
        assertTrue(frame.placements.any { it.poi.category == PoiCategory.STATION })
        assertTrue(frame.placements.any { it.poi.category == PoiCategory.TEMPLE_SHRINE })
        println("Tokyo AR: feed=${pois.size} classified=${candidates.size} projected=${frame.placements.size} " +
            "labels=${frame.pins.visible.size} dots=${frame.pins.dots.size}")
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
