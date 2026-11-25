package io.github.yamichi77.aura3dmaps.preview

import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.demo.SyntheticCity
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileRepository
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileTransport
import io.github.yamichi77.aura3dmaps.geo.TileMath
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import io.github.yamichi77.aura3dmaps.diorama.geometry.BaseMesher
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaGeometryBuilder
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaView
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.preview.PreviewRenderer.Camera
import io.github.yamichi77.aura3dmaps.preview.PreviewRenderer.Draw
import io.github.yamichi77.aura3dmaps.preview.PreviewRenderer.Transform
import java.io.File
import org.junit.Test

class DioramaPreviewTest {
    private val center = LatLng(35.6812, 139.7671) // Public coordinates at Tokyo Station; the city is synthetic.
    private val eye = Camera(Vec3(0.0, 0.50, 0.95))
    private val top = Camera(Vec3(0.0, 1.34, 0.0), up = Vec3(0.0, 0.0, -1.0))
    private val base = BaseMesher.build()
    private val directory = File(if (File("src/test").isDirectory) ".." else ".", "build/previews")

    @Test
    fun writesDioramaPreviews() {
        render("holo-300m", 300.0, eye)
        render("holo-600m", 600.0, eye)
        render("holo-150m", 150.0, eye)
        render("holo-top", 300.0, top)
        render("holo-rise", 300.0, eye, rise = true)
    }

    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun writesTokyoDemoPreviews() = runBlocking {
        // Real OSM data bundled by T2b (OpenFreeMap vector tiles around Tokyo Station, a public place).
        val assets = File("src/main/assets")
        val dataset = DemoDataset { path -> assets.resolve(path).takeIf(File::isFile)?.inputStream() }
        val tiles = VectorTileRepository(temporary.root, "test", isOnline = { false }, demoDataset = dataset,
            transport = VectorTileTransport { _, _ -> error("Demo tiles must load offline") })
        for (radius in listOf(300.0, 600.0)) {
            val features = TileMath.tilesCovering(DemoDataset.TOKYO_CENTER, radius * 1.3, 14)
                .fold(MapFeatures()) { all, key -> all + tiles.tile(key, demo = true).features }
            render("holo-demo-tokyo-${radius.toInt()}m", radius, eye, data = features to features.pois,
                at = DemoDataset.TOKYO_CENTER, rotation = 0.0)
        }
    }

    private fun render(
        name: String, radius: Double, camera: Camera, rise: Boolean = false,
        data: Pair<MapFeatures, List<Poi>>? = null, at: LatLng = center, rotation: Double = 16.0,
    ) {
        val view = DioramaView(at, radius, rotationDegrees = rotation)
        val (features, pois) = data ?: SyntheticCity.generate(center, radius, seed = 77)
        val geometry = DioramaGeometryBuilder.build(features, pois, view)
        println("$name buildings=${features.buildings.size - geometry.stats.skippedBuildings}/${features.buildings.size} " +
            "buildingTriangles=${geometry.stats.buildingTriangles}")
        val scene = buildList {
            for (mesh in listOf(base.rim, base.ticks, base.distanceRings, base.projector, base.currentLocation,
                base.ripple, geometry.grid, geometry.roads, geometry.rails, geometry.water, geometry.parks)) {
                add(Draw(mesh))
            }
            add(Draw(base.northMarker, Transform.yaw(view.rotationDegrees)))
            add(Draw(base.outerDash, Transform.yaw(5.0)))
            add(Draw(base.sweep, Transform.yaw(if (rise) 224.0 else 301.0)))
            if (rise) add(Draw(base.loadingArc))
            for (ring in geometry.buildingFaces.indices) {
                val scale = when {
                    !rise || ring <= 2 -> 1.0
                    ring == 3 -> 0.5
                    else -> 0.0
                }
                val transform = Transform.scaleY(scale)
                add(Draw(geometry.buildingFaces[ring], transform))
                add(Draw(geometry.buildingEdges[ring], transform))
            }
            // Pins land after the building rise phase.
            if (!rise) for ((index, pin) in geometry.pins.withIndex()) {
                add(Draw(pin.stemMesh))
                add(Draw(pin.headMesh, Transform.yaw(18.0 + 23 * index, pin.head)))
            }
        }
        PreviewRenderer.writePng(File(directory, "$name.png"), scene, camera)
    }
}
