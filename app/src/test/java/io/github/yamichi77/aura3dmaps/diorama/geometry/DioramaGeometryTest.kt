package io.github.yamichi77.aura3dmaps.diorama.geometry

import io.github.yamichi77.aura3dmaps.data.demo.SyntheticCity
import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.data.model.RoadFeature
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DioramaGeometryTest {
    private val center = LatLng(35.6812, 139.7671)
    private val defaultView = DioramaView(center, 300.0, 0.0)

    @Test
    fun assignsMatchingFaceAndEdgeRingsAndFadesTheOutside() {
        val distances = listOf(25.0, 75.0, 125.0, 175.0, 225.0, 293.0)
        val buildings = distances.mapIndexed { index, east -> square(index.toLong(), east, height = 30.0, width = 10.0) }
        val features = MapFeatures(buildings = buildings + square(90, 303.0, height = 120.0))
        val geometry = DioramaGeometryBuilder.build(features, emptyList(), defaultView.copy(rotationDegrees = 90.0))
        assertEquals(1, geometry.stats.skippedBuildings)
        for ((ring, distance) in distances.withIndex()) {
            assertEquals(10, geometry.buildingFaces[ring].triangleCount)
            assertEquals(40, geometry.buildingEdges[ring].triangleCount)
            assertEquals(-distance / 750, geometry.buildingFaces[ring].bounds().let { (it.min.z + it.max.z) / 2 }, 1e-7)
        }
        val fading = 1 - 0.8 * ((293.0 - 255.0) / 45.0)
        assertEquals(0.28 * fading, maxAlpha(geometry.buildingFaces.last()), 1e-7)
        assertEquals(0.90 * fading, maxAlpha(geometry.buildingEdges.last()), 1e-7)
        assertEquals(0.28, maxAlpha(geometry.buildingFaces.first()), 1e-7)
    }

    @Test
    fun usesTaggedHeightThenLevelsThenIdAndFitsPinsToRenderedRoofs() {
        val buildings = listOf(
            square(7, 12.0, height = 150.0).copy(minHeightMeters = 5.0, levels = 1),
            square(11, 65.0).copy(levels = 8),
            square(17, 110.0),
        )
        val pois = buildings.map { poi(it.id.toString(), it.outline.first(), buildingId = it.id) } +
            poi("ground", point(-70.0, 0.0), buildingId = 99)
        val features = MapFeatures(buildings)
        val geometry = DioramaGeometryBuilder.build(features, pois, defaultView)
        val projection = DioramaProjection(defaultView)
        val heightScale = 0.08 / projection.tableHeight(150.0)
        val highRoof = geometry.buildingEdges.first()
        assertEquals(0xF4 / 255f, highRoof.colors[0], 1e-6f)
        assertTrue(highRoof.colors.filterIndexed { index, _ -> index % 4 == 3 }.contains(0.25f))
        assertEquals(projection.tableHeight(5.0, heightScale), geometry.buildingFaces.first().bounds().min.y, 1e-8)
        val pins = geometry.pins.associateBy { it.id }
        assertEquals(0.08, pins.getValue("7").base.y, 1e-12)
        assertEquals(projection.tableHeight(8 * 3.2, heightScale), pins.getValue("11").base.y, 1e-12)
        assertEquals(projection.tableHeight(11.0, heightScale), pins.getValue("17").base.y, 1e-12)
        assertEquals(0.001, pins.getValue("ground").base.y, 1e-12)
        val pin = pins.getValue("7")
        assertEquals(0.05, pin.head.y - pin.base.y, 1e-12)
        assertEquals(0.015, pin.labelAnchor.y - pin.head.y, 1e-12)
        assertEquals(8, pin.headMesh.triangleCount)
        assertEquals(0.009, pin.headMesh.bounds().max.y, 1e-9)
        assertEquals(-0.009, pin.headMesh.bounds().min.y, 1e-9)

        val tight = DioramaGeometryBuilder.build(features, pois, defaultView, GeometryBudget(buildingTriangles = 50))
        assertEquals(2, tight.stats.skippedBuildings)
        assertEquals(3, tight.stats.buildingsInRange)
        assertEquals(1, tight.stats.drawnBuildings)
        assertEquals(0.08, tight.pins.first { it.id == "7" }.base.y, 1e-12)
        assertEquals(0.001, tight.pins.first { it.id == "11" }.base.y, 1e-12)
    }

    @Test
    fun adaptsToTheNinetiethPercentileAndCapsTheTallestRoof() {
        val buildings = (1L..9L).map { square(it, it * 20.0, height = it * 20.0) } +
            square(10, 220.0, height = 2000.0)
        val outside = square(11, 400.0, height = 5000.0)
        val pois = buildings.map { poi(it.id.toString(), it.outline.first(), buildingId = it.id) }
        val geometry = DioramaGeometryBuilder.build(MapFeatures(buildings + outside), pois, defaultView)
        val heights = geometry.pins.map { it.base.y }.sorted()
        assertEquals(10, heights.size)
        assertEquals(0.08 * 8 / 9, heights[7], 1e-12)
        assertEquals(0.08, heights[8], 1e-12)
        assertEquals(0.25, heights.last(), 1e-12)
    }

    @Test
    fun drawsAnOverlappingBuildingWithAnOutsideCenterWithoutWallsAlongTheCut() {
        val overlapping = square(1, 306.0, height = 60.0, width = 20.0)
        val outside = square(2, 320.0, height = 60.0, width = 20.0)
        val geometry = DioramaGeometryBuilder.build(MapFeatures(listOf(overlapping, outside)), emptyList(), defaultView)
        assertEquals(1, geometry.stats.buildingsInRange)
        assertEquals(1, geometry.stats.drawnBuildings)
        val faces = geometry.buildingFaces.last()
        val scale = DioramaProjection(defaultView).scale
        val walls = faces.indices.toList().chunked(3).filter { triangle ->
            triangle.map { faces.positions[it * 3 + 1] }.distinct().size > 1
        }
        assertEquals(6, walls.size)
        for (wall in walls) {
            assertTrue(wall.all { abs(faces.positions[it * 3] - 296 * scale) < 1e-7 } ||
                wall.all { abs(faces.positions[it * 3 + 2] - 10 * scale) < 1e-7 } ||
                wall.all { abs(faces.positions[it * 3 + 2] + 10 * scale) < 1e-7 })
        }
        assertTrue(faces.triangleCount > walls.size)
    }

    @Test
    fun simplifiesLongOutlinesAndDropsTinyBuildingsAndPathsAt600Meters() {
        val outline = buildList {
            for (east in 10..15) add(point(east.toDouble(), 10.0))
            for (north in 11..15) add(point(15.0, north.toDouble()))
            for (east in 14 downTo 10) add(point(east.toDouble(), 15.0))
            for (north in 14 downTo 11) add(point(10.0, north.toDouble()))
        }
        val longOutline = square(1, 13.0, height = 20.0).copy(outline = outline)
        val tiny = square(2, 25.0, height = 20.0, width = 4.0)
        val path = RoadFeature(3, RoadClass.PATH, listOf(point(-500.0, 0.0), point(500.0, 0.0)))
        val features = MapFeatures(listOf(longOutline, tiny), listOf(path))
        val close = DioramaGeometryBuilder.build(features, emptyList(), defaultView)
        assertEquals(20, close.stats.buildingFaceTriangles.sum())
        assertEquals(16, close.stats.buildingEdgeTriangles.sum()) // Four edges per small roof, no glow or corner strips.
        assertEquals(2, close.roads.triangleCount)
        val far = DioramaGeometryBuilder.build(features, emptyList(), defaultView.copy(radiusMeters = 600.0))
        assertEquals(10, far.stats.buildingFaceTriangles.sum())
        assertEquals(1, far.stats.skippedBuildings)
        assertEquals(2, far.stats.buildingsInRange)
        assertEquals(1, far.stats.drawnBuildings)
        assertEquals(0, far.roads.triangleCount)
    }

    @Test
    fun selectsEightyPinsAndKeepsUserPinsWithinTheTableAndPinBudget() {
        val others = (1..90).map { index ->
            poi("poi-$index", point((index % 10) * 20.0 - 90, (index / 10) * 20.0 - 90), importance = index.toDouble())
        }
        val users = listOf(
            poi("user-a", point(300.0, 0.0), PoiCategory.USER),
            poi("user-b", point(0.0, 20.0), PoiCategory.USER),
        )
        val outside = poi("outside", point(301.0, 0.0), PoiCategory.USER)
        val geometry = DioramaGeometryBuilder.build(MapFeatures(), others + users + outside, defaultView)
        assertEquals(80, geometry.pins.size)
        assertEquals(users.map(Poi::id), geometry.pins.take(2).map(PinGeometry::id))
        assertEquals((90 downTo 13).map { "poi-$it" }, geometry.pins.drop(2).map(PinGeometry::id))
        assertFalse(geometry.pins.any { it.id == outside.id })
        assertMeshBounds(geometry)

        val tight = DioramaGeometryBuilder.build(MapFeatures(), others + users, defaultView,
            GeometryBudget(pinTriangles = 39))
        assertEquals(users.map(Poi::id), tight.pins.map(PinGeometry::id))
        assertEquals(36, tight.stats.pinTriangles)
        assertEquals(78, tight.stats.budgetSkippedPins)
    }

    @Test
    fun putsThreePinsWithinTwoPointFiveCentimetersInOneCrystal() {
        val seed = poi("seed", center, importance = 1.0)
        val edge = poi("edge", point(18.75, 0.0))
        val near = poi("near", point(-10.0, 0.0))
        val outside = poi("outside", point(18.76, 0.0))
        val geometry = DioramaGeometryBuilder.build(MapFeatures(), listOf(outside, edge, seed, near), defaultView)
        assertEquals(listOf(seed.id, outside.id), geometry.pins.map { it.id })
        assertEquals(setOf(seed, edge, near), geometry.pins.first().clusterMembers.toSet())
        assertTrue(geometry.pins.last().clusterMembers.isEmpty())
        assertTrue(geometry.pins.first().headMesh.bounds().max.x > geometry.pins.last().headMesh.bounds().max.x)
    }

    @Test
    fun denseCityStaysInBoundsAndRendersDeterministically() {
        val (features, pois) = SyntheticCity.generate(center, 300.0, 77, SyntheticCity.Density.DENSE)
        assertTrue(features.buildings.size >= 5_000)
        assertEquals(features to pois, SyntheticCity.generate(center, 300.0, 77, SyntheticCity.Density.DENSE))
        DioramaGeometryBuilder.build(features, pois, defaultView) // Warm up the geometry path on the host JVM.
        val samples = List(3) { DioramaGeometryBuilder.build(features, pois, defaultView) }
        val result = samples.first()
        val stats = result.stats
        assertTrue(stats.buildingTriangles in 1..45_000)
        assertTrue(stats.mapTriangles in 1..15_000)
        assertTrue(stats.pinTriangles in 1..5_000)
        assertTrue(stats.skippedBuildings > 0)
        assertMeshBounds(result)
        assertSameGeometry(result, samples.last())

        val kept = stats.drawnBuildings
        assertTrue("keep more buildings than the original per-building detail allowed", kept > 872)

        val times = samples.map { it.stats.buildMillis }.sorted()
        println("DENSE input=${features.buildings.size} kept=$kept skipped=${stats.skippedBuildings} " +
            "building=${stats.buildingTriangles} map=${stats.mapTriangles} pins=${stats.pinTriangles} JVM ms=$times")
        assertTrue("DENSE target 400 ms, measured $times", times[1] <= 400.0)
    }

    @Test
    fun reservesMapLayersWithOneSharedBudgetAndKeepsBaseBelowItsBudget() {
        val (features, pois) = SyntheticCity.generate(center, 300.0, 77)
        val geometry = DioramaGeometryBuilder.build(features, pois, defaultView,
            GeometryBudget(buildingTriangles = 0, mapTriangles = 300, pinTriangles = 0))
        assertTrue(geometry.stats.mapTriangles in 1..300)
        assertTrue(geometry.grid.triangleCount > 0)
        assertTrue(geometry.water.triangleCount > 0)
        assertTrue(geometry.parks.triangleCount > 0)
        val base = BaseMesher.build()
        val layers = listOf(base.rim, base.ticks, base.northMarker, base.distanceRings, base.outerDash,
            base.sweep, base.projector, base.loadingArc, base.currentLocation, base.ripple)
        assertTrue(layers.all { it.triangleCount > 0 })
        assertTrue(layers.sumOf(MeshData::triangleCount) <= 5_000)
        assertEquals(36 * 4, base.projector.triangleCount)
        assertEquals(-0.12, base.projector.bounds().min.y, 1e-8)
    }

    private fun assertMeshBounds(geometry: DioramaGeometry) {
        for (mesh in mapMeshes(geometry)) assertBounds(mesh, Vec3.ZERO, 0.25)
        for (pin in geometry.pins) {
            assertBounds(pin.stemMesh, Vec3.ZERO, 0.30)
            assertBounds(pin.headMesh, pin.head, 0.309)
        }
    }

    private fun assertBounds(mesh: MeshData, translation: Vec3, maxHeight: Double) {
        assertEquals(mesh.vertexCount * 4, mesh.colors.size)
        assertTrue(mesh.indices.all { it in 0 until mesh.vertexCount })
        assertTrue(mesh.colors.all { it in 0f..1f })
        for (i in mesh.positions.indices step 3) {
            val x = mesh.positions[i] + translation.x
            val y = mesh.positions[i + 1] + translation.y
            val z = mesh.positions[i + 2] + translation.z
            assertTrue("Outside radius at ($x, $z)", kotlin.math.hypot(x, z) <= 0.410001)
            assertTrue("Outside height at $y", y in 0.0..(maxHeight + 1e-7))
        }
    }

    private fun assertSameGeometry(a: DioramaGeometry, b: DioramaGeometry) {
        mapMeshes(a).zip(mapMeshes(b)).forEach { (left, right) -> assertSameMesh(left, right) }
        assertEquals(a.pins.map(PinGeometry::id), b.pins.map(PinGeometry::id))
        a.pins.zip(b.pins).forEach { (left, right) ->
            assertEquals(left.base, right.base)
            assertEquals(left.head, right.head)
            assertSameMesh(left.stemMesh, right.stemMesh)
            assertSameMesh(left.headMesh, right.headMesh)
        }
    }

    private fun assertSameMesh(left: MeshData, right: MeshData) {
        assertArrayEquals(left.positions, right.positions, 0f)
        assertArrayEquals(left.colors, right.colors, 0f)
        assertArrayEquals(left.indices, right.indices)
    }

    private fun mapMeshes(geometry: DioramaGeometry): List<MeshData> = geometry.buildingFaces +
        geometry.buildingEdges + listOf(geometry.roads, geometry.rails, geometry.water, geometry.parks, geometry.grid)

    private fun square(id: Long, east: Double, height: Double? = null, width: Double = 6.0): BuildingFeature {
        val half = width / 2
        val outline = listOf(point(east - half, -half), point(east + half, -half),
            point(east + half, half), point(east - half, half))
        return BuildingFeature(id, outline, height, null, null, null, "yes")
    }

    private fun point(east: Double, north: Double) = GeoMath.fromEnu(center, east, north)

    private fun poi(
        id: String, location: LatLng, category: PoiCategory = PoiCategory.BUILDING,
        importance: Double = 0.5, buildingId: Long? = null,
    ) = Poi(id, id, location, category, null, null, null, importance,
        source = PoiSource.DEMO, buildingId = buildingId)

    private fun maxAlpha(mesh: MeshData) = mesh.colors.filterIndexed { index, _ -> index % 4 == 3 }.max().toDouble()
}
