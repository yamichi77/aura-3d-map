package io.github.yamichi77.aura3dmaps.diorama.geometry

import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.geo.Enu
import kotlin.math.floor

data class GeometryBudget(
    val buildingTriangles: Int = 45_000,
    val mapTriangles: Int = 15_000,
    val pinTriangles: Int = 5_000,
) {
    init {
        require(buildingTriangles >= 0 && mapTriangles >= 0 && pinTriangles >= 0)
    }

    companion object {
        val DEFAULT = GeometryBudget()
    }
}

data class GeometryStats(
    val buildingFaceTriangles: List<Int>,
    val buildingEdgeTriangles: List<Int>,
    val roadTriangles: Int,
    val railTriangles: Int,
    val waterTriangles: Int,
    val parkTriangles: Int,
    val gridTriangles: Int,
    val pinTriangles: Int,
    val skippedBuildings: Int,
    val budgetSkippedPins: Int,
    val buildMillis: Double,
) {
    val buildingTriangles: Int get() = buildingFaceTriangles.sum() + buildingEdgeTriangles.sum()
    val mapTriangles: Int get() = roadTriangles + railTriangles + waterTriangles + parkTriangles + gridTriangles
    val triangleCount: Int get() = buildingTriangles + mapTriangles + pinTriangles
}

data class DioramaGeometry(
    val buildingFaces: List<MeshData>,
    val buildingEdges: List<MeshData>,
    val roads: MeshData,
    val rails: MeshData,
    val water: MeshData,
    val parks: MeshData,
    val grid: MeshData,
    val pins: List<PinGeometry>,
    val stats: GeometryStats,
)

object DioramaGeometryBuilder {
    fun build(
        features: MapFeatures,
        pois: List<Poi>,
        view: DioramaView,
        budget: GeometryBudget = GeometryBudget.DEFAULT,
    ): DioramaGeometry {
        val start = System.nanoTime()
        val projection = DioramaProjection(view)
        val faces = List(BUILDING_RING_COUNT) { MeshBuilder() }
        val edges = List(BUILDING_RING_COUNT) { MeshBuilder() }
        val roofHeights = mutableMapOf<Long, Double>()
        var buildingBudget = budget.buildingTriangles
        val buildings = features.buildings.mapNotNull { buildingCandidate(it, projection) }
            .sortedWith(compareByDescending<Building> { it.score }.thenBy { it.id })
        for (building in buildings) {
            if (building.triangles > buildingBudget) break
            buildingBudget -= building.triangles
            val ring = projection.ring(building.distance)
            building.addTo(faces[ring], edges[ring])
            roofHeights[building.id] = building.top
        }

        // Reserve the sparse reference grid first, then preserve land and water under dense street data.
        val grid = grid(projection, budget.mapTriangles)
        val water = areas(features, AreaKind.WATER, projection, budget.mapTriangles - grid.triangleCount)
        val parks = areas(features, AreaKind.PARK, projection,
            budget.mapTriangles - grid.triangleCount - water.triangleCount)
        val streetBudget = budget.mapTriangles - grid.triangleCount - water.triangleCount - parks.triangleCount
        val rails = rails(features, projection, streetBudget)
        val roads = roads(features, projection, streetBudget - rails.triangleCount)
        val pins = PinMesher.build(pois, projection, roofHeights, budget.pinTriangles)
        val buildingFaces = faces.map(MeshBuilder::build)
        val buildingEdges = edges.map(MeshBuilder::build)
        val stats = GeometryStats(
            buildingFaces.map(MeshData::triangleCount),
            buildingEdges.map(MeshData::triangleCount),
            roads.triangleCount, rails.triangleCount, water.triangleCount, parks.triangleCount,
            grid.triangleCount,
            pins.pins.sumOf { it.stemMesh.triangleCount + it.headMesh.triangleCount },
            features.buildings.size - roofHeights.size,
            pins.omittedCount,
            (System.nanoTime() - start) / 1_000_000.0,
        )
        return DioramaGeometry(buildingFaces, buildingEdges, roads, rails, water, parks, grid, pins.pins, stats)
    }

    private data class Building(
        val id: Long,
        val outlines: List<List<Vec2>>,
        val distance: Double,
        val score: Double,
        val bottom: Double,
        val top: Double,
        val fade: Double,
        val highRoof: Boolean,
        val detailed: Boolean,
    ) {
        private val verticalEdges = detailed && top - bottom >= 0.04
        private val trianglesPerCorner = 5 + (if (detailed) 4 else 0) + (if (verticalEdges) 4 else 0)
        val triangles = outlines.sumOf { it.size * trianglesPerCorner - 2 }

        fun addTo(faces: MeshBuilder, edges: MeshBuilder) {
            val cyan = MeshPalette.cyan
            val core = if (highRoof) MeshPalette.highRoof else MeshPalette.core
            for (outline in outlines) {
                faces.extrude(outline, bottom, top,
                    cyan.withAlpha(0.06 * fade), cyan.withAlpha(0.28 * fade), cyan.withAlpha(0.15 * fade))
                edges.groundStrip(outline, top, 0.002, core.withAlpha(0.90 * fade), closed = true)
                if (detailed) edges.glowStrip(outline, top, 0.005, core.withAlpha(0.25 * fade), closed = true)
                if (verticalEdges) {
                    val color = cyan.withAlpha(0.55 * fade)
                    for (point in outline) edges.crossStrip(point.atHeight(bottom), point.atHeight(top), 0.0015,
                        color, color)
                }
            }
        }
    }

    private fun buildingCandidate(feature: BuildingFeature, projection: DioramaProjection): Building? {
        val radius = projection.view.radiusMeters
        val original = PolygonMath.removeDuplicates(feature.outline.map(projection::mapPoint))
        if (original.size < 3) return null
        val area = PolygonMath.area(original)
        if (area <= PolygonMath.EPSILON || (radius >= 600 && area < 20)) return null
        val distance = PolygonMath.centroid(original).length()
        if (distance > radius + 1e-8) return null
        val simplified = if (original.size > 12) PolygonMath.simplifyRing(original, 0.6) else original
        val outlines = tableOutlines(simplified, projection)
        if (outlines.isEmpty()) return null
        val height = feature.heightMeters ?: feature.levels?.times(3.2)
            ?: (8 + Math.floorMod(feature.id, 7L)).toDouble()
        val top = projection.tableHeight(height)
        val bottom = projection.tableHeight(feature.minHeightMeters ?: 0.0).coerceAtMost(top)
        val fade = 1 - 0.8 * ((distance / radius - 0.85) / 0.15).coerceIn(0.0, 1.0)
        // Leave walls, roof fill and the bright outline on tiny footprints. The glow
        // and crossed corners are most legible on station-sized footprints and towers.
        val detailArea = if (height >= 100.0) 30.0 else 80.0
        val detailed = !feature.name.isNullOrBlank() || area >= detailArea
        return Building(feature.id, outlines, distance, area * height, bottom, top,
            fade, height >= 100, detailed)
    }

    private fun tableOutlines(outline: List<Vec2>, projection: DioramaProjection): List<List<Vec2>> {
        if (outline.size < 3) return emptyList()
        val radius = projection.view.radiusMeters
        // The 64-gon is inscribed, so these points are inside all its edges.
        val inradius = radius * kotlin.math.cos(Math.PI / 64)
        val outlines = if (outline.any { it.dot(it) > inradius * inradius }) {
            PolygonMath.clipPolygonToCircle(outline, radius)
        } else listOf(outline)
        return outlines.map { PolygonMath.counterClockwise(it).map { point -> point * projection.scale } }
    }

    private fun areas(
        features: MapFeatures, kind: AreaKind, projection: DioramaProjection, limit: Int,
    ): MeshData {
        val builder = MeshBuilder(limit)
        val water = kind == AreaKind.WATER
        val color = if (water) MeshPalette.water else MeshPalette.green
        for (area in features.areas) {
            if (area.kind != kind) continue
            val outline = PolygonMath.removeDuplicates(area.outline.map(projection::mapPoint))
            val polygons = tableOutlines(outline, projection)
            if (!builder.fits(polygons.sumOf { it.size * 3 - 2 })) continue
            for (polygon in polygons) {
                builder.fillPolygon(polygon, 0.0, color.withAlpha(if (water) 0.18 else 0.07))
                builder.groundStrip(polygon, 0.0, 0.001, color.withAlpha(if (water) 0.50 else 0.25), closed = true)
            }
        }
        return builder.build()
    }

    private fun roads(features: MapFeatures, projection: DioramaProjection, limit: Int): MeshData {
        val builder = MeshBuilder(limit)
        for (kind in RoadClass.entries) {
            if (kind == RoadClass.PATH && projection.view.radiusMeters >= 600) continue
            val (width, alpha) = when (kind) {
                RoadClass.MAJOR -> 0.003 to 0.45
                RoadClass.MINOR -> 0.0016 to 0.30
                RoadClass.PATH -> 0.0008 to 0.18
            }
            val color = MeshPalette.cyan.withAlpha(alpha)
            for (road in features.roads) {
                if (!builder.fits(2)) break
                if (road.roadClass != kind) continue
                val points = road.points.map(projection::mapPoint)
                for (run in PolygonMath.clipPolylineToCircle(points, projection.view.radiusMeters)) {
                    builder.groundStrip(run.map { it * projection.scale }, 0.0005, width, color)
                }
            }
        }
        return builder.build()
    }

    private fun rails(features: MapFeatures, projection: DioramaProjection, limit: Int): MeshData {
        val builder = MeshBuilder(limit)
        val color = MeshPalette.amber.withAlpha(0.45)
        for (rail in features.rails) {
            if (!builder.fits(2)) break
            val points = rail.points.map(projection::mapPoint)
            for (run in PolygonMath.clipPolylineToCircle(points, projection.view.radiusMeters)) {
                builder.dashedStrip(run.map { it * projection.scale }, 0.00075, 0.0016, color, 0.006, 0.004)
            }
        }
        return builder.build()
    }

    private fun grid(projection: DioramaProjection, limit: Int): MeshData {
        val builder = MeshBuilder(limit)
        val size = projection.view.radiusMeters
        val steps = floor(size / 50).toInt()
        val color = MeshPalette.cyan.withAlpha(0.08)
        for (step in -steps..steps) {
            if (!builder.fits(2)) break
            val coordinate = step * 50.0
            val northLine = listOf(Enu(coordinate, -size), Enu(coordinate, size))
            val eastLine = listOf(Enu(-size, coordinate), Enu(size, coordinate))
            for (line in listOf(northLine, eastLine)) {
                val (a, b) = line.map { projection.project(it) }
                val clipped = PolygonMath.clipSegmentToCircle(Vec2(a.x, a.z), Vec2(b.x, b.z),
                    projection.view.tableRadius) ?: continue
                builder.groundStrip(listOf(clipped.first, clipped.second), 0.00015, 0.001, color)
            }
        }
        return builder.build()
    }
}
