package io.github.yamichi77.aura3dmaps.diorama.geometry

import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.geo.Enu
import io.github.yamichi77.aura3dmaps.geo.FeatureBounds
import kotlin.math.ceil
import kotlin.math.cos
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
    val flat: FlatGeometryStats,
    val pinTriangles: Int,
    val skippedBuildings: Int,
    val buildingsInRange: Int,
    val drawnBuildings: Int,
    val budgetSkippedPins: Int,
    val buildMillis: Double,
) {
    val buildingTriangles: Int get() = buildingFaceTriangles.sum() + buildingEdgeTriangles.sum()
    val roadTriangles get() = flat.roadTriangles
    val railTriangles get() = flat.railTriangles
    val waterTriangles get() = flat.waterTriangles
    val parkTriangles get() = flat.parkTriangles
    val gridTriangles get() = flat.gridTriangles
    val mapTriangles get() = flat.triangleCount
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

data class FlatGeometryStats(
    val roadTriangles: Int,
    val railTriangles: Int,
    val waterTriangles: Int,
    val parkTriangles: Int,
    val gridTriangles: Int,
) {
    val triangleCount get() = roadTriangles + railTriangles + waterTriangles + parkTriangles + gridTriangles
}

internal data class FlatGeometry(
    val roads: MeshData,
    val rails: MeshData,
    val water: MeshData,
    val parks: MeshData,
    val grid: MeshData,
) {
    val stats get() = FlatGeometryStats(roads.triangleCount, rails.triangleCount, water.triangleCount,
        parks.triangleCount, grid.triangleCount)
}

internal data class RaisedGeometry(
    val faces: List<MeshData>,
    val edges: List<MeshData>,
    val pins: List<PinGeometry>,
    val pinTriangles: Int,
    val skippedBuildings: Int,
    val buildingsInRange: Int,
    val drawnBuildings: Int,
    val budgetSkippedPins: Int,
) {
    fun stats(flat: FlatGeometryStats, millis: Double) = GeometryStats(
        faces.map(MeshData::triangleCount), edges.map(MeshData::triangleCount), flat, pinTriangles,
        skippedBuildings, buildingsInRange, drawnBuildings, budgetSkippedPins, millis,
    )
}

object DioramaGeometryBuilder {
    fun build(
        features: MapFeatures,
        pois: List<Poi>,
        view: DioramaView,
        budget: GeometryBudget = GeometryBudget.DEFAULT,
        pinExtraTriangles: Int = 0,
    ): DioramaGeometry {
        val start = System.nanoTime()
        val flat = buildFlat(features, view, budget)
        val raised = buildRaised(features, pois, view, budget, pinExtraTriangles)
        return DioramaGeometry(raised.faces, raised.edges, flat.roads, flat.rails, flat.water,
            flat.parks, flat.grid, raised.pins, raised.stats(flat.stats, (System.nanoTime() - start) / 1_000_000.0))
    }

    internal fun buildFlat(
        features: MapFeatures,
        view: DioramaView,
        budget: GeometryBudget = GeometryBudget.DEFAULT,
    ): FlatGeometry {
        val projection = DioramaProjection(view)
        val search = FeatureBounds.Search(view.center, view.radiusMeters)
        // Reserve the sparse reference grid first, then preserve land and water under dense street data.
        val grid = grid(projection, budget.mapTriangles)
        val water = areas(features, AreaKind.WATER, projection, search, budget.mapTriangles - grid.triangleCount)
        val parks = areas(features, AreaKind.PARK, projection, search,
            budget.mapTriangles - grid.triangleCount - water.triangleCount)
        val streetBudget = budget.mapTriangles - grid.triangleCount - water.triangleCount - parks.triangleCount
        val rails = rails(features, projection, search, streetBudget)
        val roads = roads(features, projection, search, streetBudget - rails.triangleCount)
        return FlatGeometry(roads, rails, water, parks, grid)
    }

    internal fun buildRaised(
        features: MapFeatures,
        pois: List<Poi>,
        view: DioramaView,
        budget: GeometryBudget = GeometryBudget.DEFAULT,
        pinExtraTriangles: Int = 0,
        checkActive: () -> Unit = {},
    ): RaisedGeometry {
        val projection = DioramaProjection(view)
        val faces = List(BUILDING_RING_COUNT) { MeshBuilder() }
        val edges = List(BUILDING_RING_COUNT) { MeshBuilder(maxGroundRadius = view.tableRadius) }
        val roofHeights = mutableMapOf<Long, Double>()
        var buildingBudget = budget.buildingTriangles
        val search = FeatureBounds.Search(view.center, view.radiusMeters)
        val inRange = features.buildings.mapNotNull {
            checkActive()
            if (search.includes(it.bounds)) buildingInRange(it, projection) else null
        }
        val heightScale = heightScale(inRange, projection)
        val buildings = inRange.filter { view.radiusMeters < 600 || it.originalArea >= 20 }
            .sortedWith(compareByDescending<Building> { it.score }.thenBy { it.id })
        val faceOpacity = faceOpacity(buildings, projection, heightScale)
        var drawnBuildings = 0
        for (building in buildings) {
            checkActive()
            val top = projection.tableHeight(building.height, heightScale)
            val bottom = projection.tableHeight(building.minHeight, heightScale).coerceAtMost(top)
            val verticalEdges = building.detailed && top - bottom >= 0.04
            val triangles = building.triangleCount(verticalEdges)
            if (triangles > buildingBudget) break
            buildingBudget -= triangles
            val ring = projection.ring(building.distance)
            building.addTo(faces[ring], edges[ring], bottom, top, verticalEdges, faceOpacity)
            roofHeights[building.id] = top
            drawnBuildings++
        }

        val pins = PinMesher.build(pois, projection, roofHeights, budget.pinTriangles, pinExtraTriangles)
        return RaisedGeometry(
            faces.map(MeshBuilder::build), edges.map(MeshBuilder::build), pins.pins,
            pins.pins.sumOf { it.stemMesh.triangleCount + it.headMesh.triangleCount + pinExtraTriangles },
            features.buildings.size - drawnBuildings, inRange.size, drawnBuildings, pins.omittedCount,
        )
    }

    private class BuildingOutline(val points: List<Vec2>, val edgeMask: BooleanArray? = null) {
        val edgeCount = edgeMask?.count { it } ?: points.size
        fun hasCorner(index: Int) = edgeMask == null ||
            (edgeMask[index] && edgeMask[(index + points.lastIndex) % points.size])

        val perimeter = points.indices.sumOf { index ->
            if (edgeMask?.get(index) == false) 0.0
            else (points[index] - points[(index + 1) % points.size]).length()
        }
    }

    private class Building(
        val id: Long,
        val outlines: List<BuildingOutline>,
        val distance: Double,
        val originalArea: Double,
        val height: Double,
        val minHeight: Double,
        val fade: Double,
        val detailed: Boolean,
    ) {
        val score = originalArea * height

        fun triangleCount(verticalEdges: Boolean) = outlines.sumOf { outline ->
            val roofFill = outline.points.size - 2
            val wallsAndRoofLines = outline.edgeCount * (if (detailed) 8 else 4)
            val corners = if (verticalEdges) outline.points.indices.count(outline::hasCorner) * 4 else 0
            roofFill + wallsAndRoofLines + corners
        }

        fun addTo(
            faces: MeshBuilder, edges: MeshBuilder, bottom: Double, top: Double,
            verticalEdges: Boolean, faceOpacity: Double,
        ) {
            val cyan = MeshPalette.cyan
            val core = if (height >= 100) MeshPalette.highRoof else MeshPalette.core
            val fill = fade * faceOpacity
            // Keep the roof silhouette above the fill and turn down overlapping corner lines first.
            val roofLine = fade * (0.70 + 0.30 * faceOpacity)
            val detail = fade * (0.28 + 0.72 * faceOpacity)
            for (outline in outlines) {
                val points = outline.points
                faces.extrude(points, bottom, top,
                    cyan.withAlpha(0.06 * fill), cyan.withAlpha(0.28 * fill), cyan.withAlpha(0.15 * fill),
                    wallEdges = outline.edgeMask)
                edges.groundStrip(points, top, 0.002, core.withAlpha(0.90 * roofLine),
                    closed = true, edgeMask = outline.edgeMask)
                if (detailed) edges.glowStrip(points, top, 0.005, core.withAlpha(0.25 * detail),
                    closed = true, edgeMask = outline.edgeMask)
                if (verticalEdges) {
                    val color = cyan.withAlpha(0.55 * detail)
                    for ((index, point) in points.withIndex()) {
                        if (outline.hasCorner(index)) {
                            edges.crossStrip(point.atHeight(bottom), point.atHeight(top), 0.0015, color, color)
                        }
                    }
                }
            }
        }
    }

    private fun heightScale(buildings: List<Building>, projection: DioramaProjection): Double {
        if (buildings.isEmpty()) return 1.0
        val heights = buildings.map(Building::height).sorted()
        val p90 = heights[ceil(0.9 * heights.size).toInt() - 1]
        val unscaledHeight = p90 * projection.scale * projection.verticalExaggeration
        return if (unscaledHeight > 0.08) 0.08 / unscaledHeight else 1.0
    }

    private fun faceOpacity(
        buildings: List<Building>, projection: DioramaProjection, heightScale: Double,
    ): Double {
        // Roof area and exposed wall area estimate how much translucent geometry can overlap.
        val faceArea = buildings.sumOf { building ->
            val height = projection.tableHeight(building.height, heightScale) -
                projection.tableHeight(building.minHeight, heightScale)
            building.outlines.sumOf { outline ->
                PolygonMath.area(outline.points) + outline.perimeter * height.coerceAtLeast(0.0)
            }
        }
        val density = faceArea / (Math.PI * projection.view.tableRadius * projection.view.tableRadius)
        return 1 / (1 + (density - 0.30).coerceAtLeast(0.0))
    }

    private fun buildingInRange(feature: BuildingFeature, projection: DioramaProjection): Building? {
        val radius = projection.view.radiusMeters
        val original = PolygonMath.removeDuplicates(feature.outline.map(projection::mapPoint))
        if (original.size < 3) return null
        if (original.all { it.x > radius } || original.all { it.x < -radius } ||
            original.all { it.y > radius } || original.all { it.y < -radius }) return null
        val area = PolygonMath.area(original)
        if (area <= PolygonMath.EPSILON) return null
        val inradius = radius * cos(Math.PI / 64)
        val outlines = if (original.all { it.dot(it) <= inradius * inradius }) {
            val simplified = if (original.size > 12) PolygonMath.simplifyRing(original, 0.6) else original
            listOf(BuildingOutline(toTable(simplified, projection)))
        } else {
            PolygonMath.clipPolygonToCircle(original, radius).map { polygon ->
                val outline = PolygonMath.counterClockwise(polygon)
                val edgeMask = BooleanArray(outline.size) { index ->
                    PolygonMath.followsOutline(outline[index], outline[(index + 1) % outline.size], original)
                }
                BuildingOutline(toTable(outline, projection), edgeMask)
            }
        }
        if (outlines.isEmpty()) return null
        val distance = PolygonMath.centroid(original).length()
        val height = feature.heightMeters ?: feature.levels?.times(3.2)
            ?: (8 + Math.floorMod(feature.id, 7L)).toDouble()
        val fade = 1 - 0.8 * ((distance / radius - 0.85) / 0.15).coerceIn(0.0, 1.0)
        // Leave walls, roof fill and the bright outline on tiny footprints. The glow
        // and crossed corners are most legible on station-sized footprints and towers.
        val detailArea = if (height >= 100.0) 30.0 else 80.0
        val detailed = !feature.name.isNullOrBlank() || area >= detailArea
        return Building(feature.id, outlines, distance, area, height, feature.minHeightMeters ?: 0.0,
            fade, detailed)
    }

    private fun toTable(outline: List<Vec2>, projection: DioramaProjection): List<Vec2> =
        PolygonMath.counterClockwise(outline).map { it * projection.scale }

    private fun tableOutlines(outline: List<Vec2>, projection: DioramaProjection): List<List<Vec2>> {
        if (outline.size < 3) return emptyList()
        val radius = projection.view.radiusMeters
        // The 64-gon is inscribed, so these points are inside all its edges.
        val inradius = radius * cos(Math.PI / 64)
        val outlines = if (outline.any { it.dot(it) > inradius * inradius }) {
            PolygonMath.clipPolygonToCircle(outline, radius)
        } else listOf(outline)
        return outlines.map { toTable(it, projection) }
    }

    private fun areas(
        features: MapFeatures, kind: AreaKind, projection: DioramaProjection, search: FeatureBounds.Search, limit: Int,
    ): MeshData {
        val builder = MeshBuilder(limit, projection.view.tableRadius)
        val water = kind == AreaKind.WATER
        val color = if (water) MeshPalette.water else MeshPalette.green
        for (area in features.areas) {
            if (area.kind != kind || !search.includes(area.bounds)) continue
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

    private fun roads(
        features: MapFeatures, projection: DioramaProjection, search: FeatureBounds.Search, limit: Int,
    ): MeshData {
        val builder = MeshBuilder(limit, projection.view.tableRadius)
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
                if (road.roadClass != kind || !search.includes(road.bounds)) continue
                val points = road.points.map(projection::mapPoint)
                for (run in PolygonMath.clipPolylineToCircle(points, projection.view.radiusMeters)) {
                    builder.groundStrip(run.map { it * projection.scale }, 0.0005, width, color)
                }
            }
        }
        return builder.build()
    }

    private fun rails(
        features: MapFeatures, projection: DioramaProjection, search: FeatureBounds.Search, limit: Int,
    ): MeshData {
        val builder = MeshBuilder(limit, projection.view.tableRadius)
        val color = MeshPalette.amber.withAlpha(0.45)
        for (rail in features.rails) {
            if (!builder.fits(2)) break
            if (!search.includes(rail.bounds)) continue
            val points = rail.points.map(projection::mapPoint)
            for (run in PolygonMath.clipPolylineToCircle(points, projection.view.radiusMeters)) {
                builder.dashedStrip(run.map { it * projection.scale }, 0.00075, 0.0016, color, 0.006, 0.004)
            }
        }
        return builder.build()
    }

    private fun grid(projection: DioramaProjection, limit: Int): MeshData {
        val builder = MeshBuilder(limit, projection.view.tableRadius)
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
