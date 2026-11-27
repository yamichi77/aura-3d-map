package io.github.yamichi77.aura3dmaps.preview

import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.demo.SyntheticCity
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileRepository
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileTransport
import io.github.yamichi77.aura3dmaps.data.osm.MapAreaRepository
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileRepository
import io.github.yamichi77.aura3dmaps.data.osm.OverpassClient
import io.github.yamichi77.aura3dmaps.data.osm.OverpassTransport
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaGeoSearchClient
import kotlinx.coroutines.flow.last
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
import java.util.Locale
import kotlin.math.hypot
import org.junit.Assert.assertTrue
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
        render("holo-600m", 600.0, eye, verifySaturation = true)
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
        val osm = OsmTileRepository(temporary.root, OverpassClient("test", transport = OverpassTransport { _, _, _ ->
            error("Demo POIs must load offline")
        }), isOnline = { false }, demoDataset = dataset, vectorTiles = tiles)
        val wiki = WikipediaGeoSearchClient(temporary.root, "test", { false }, dataset)
        val areas = MapAreaRepository(osm, { false }, wiki::nearby)
        for (radius in listOf(150.0, 300.0, 600.0)) {
            val features = areas.mapArea(DemoDataset.TOKYO_CENTER, radius, demo = true).last().features
            render("holo-demo-tokyo-${radius.toInt()}m", radius, eye, data = features to features.pois,
                at = DemoDataset.TOKYO_CENTER, rotation = 0.0, verifySaturation = true)
        }
    }

    private fun render(
        name: String, radius: Double, camera: Camera, rise: Boolean = false,
        data: Pair<MapFeatures, List<Poi>>? = null, at: LatLng = center, rotation: Double = 16.0,
        verifySaturation: Boolean = false,
    ) {
        val view = DioramaView(at, radius, rotationDegrees = rotation)
        val (features, pois) = data ?: SyntheticCity.generate(center, radius, seed = 77)
        val geometry = DioramaGeometryBuilder.build(features, pois, view)
        val baseDraws = buildList {
            for (mesh in listOf(base.rim, base.ticks, base.distanceRings, base.projector, base.currentLocation,
                base.ripple)) {
                add(Draw(mesh))
            }
        }
        val mapDraws = listOf(geometry.grid, geometry.roads, geometry.rails, geometry.water, geometry.parks)
            .map { Draw(it) }
        val effects = buildList {
            add(Draw(base.northMarker, Transform.yaw(view.rotationDegrees)))
            add(Draw(base.outerDash, Transform.yaw(5.0)))
            add(Draw(base.sweep, Transform.yaw(if (rise) 224.0 else 301.0)))
            if (rise) add(Draw(base.loadingArc))
        }
        val cityDraws = buildList {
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
        val draws = baseDraws + mapDraws + effects + cityDraws
        val rendered = PreviewRenderer.writePng(File(directory, "$name.png"), draws, camera)
        val saturation = PreviewRenderer.saturatedPixelFraction(rendered)
        val stats = geometry.stats
        println(String.format(Locale.ROOT, "%s buildings=%d/%d (drawn/in range) buildingTriangles=%d saturated=%.6f%%",
            name, stats.drawnBuildings, stats.buildingsInRange, stats.buildingTriangles, 100 * saturation))
        if (verifySaturation) assertTrue("$name saturated pixel fraction: $saturation", saturation < 0.03)
        if (data != null) {
            for (draw in mapDraws + cityDraws) {
                val positions = draw.mesh.positions
                for (i in positions.indices step 3) {
                    val point = draw.transform.apply(positions[i].toDouble(), positions[i + 1].toDouble(),
                        positions[i + 2].toDouble())
                    assertTrue("$name vertex outside the table: $point",
                        hypot(point.x, point.z) <= view.tableRadius + 0.001)
                }
            }
            if (radius == 300.0) {
                assertTrue("$name buildings drawn: ${stats.drawnBuildings}/${stats.buildingsInRange}",
                    stats.buildingsInRange > 0 && stats.drawnBuildings >= 0.8 * stats.buildingsInRange)
            }
        }
    }
}
