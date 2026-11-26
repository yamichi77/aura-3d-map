package io.github.yamichi77.aura3dmaps.diorama.geometry

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory

data class PinGeometry(
    val id: String,
    val base: Vec3,
    val head: Vec3,
    val color: Rgba,
    val stemMesh: MeshData,
    val headMesh: MeshData,
    val labelAnchor: Vec3,
)

object PinMesher {
    private const val PREFERRED_RING_SEGMENTS = 16
    private const val MIN_RING_SEGMENTS = 3
    private const val FIXED_TRIANGLES = 4 + 8 // Crossed stem and octahedron.
    private const val GROUND_OFFSET = 0.001
    private const val HEAD_HEIGHT = 0.05
    private const val HEAD_RADIUS = 0.009

    internal data class Result(val pins: List<PinGeometry>, val omittedCount: Int)

    internal fun build(
        pois: List<Poi>,
        projection: DioramaProjection,
        roofHeights: Map<Long, Double>,
        triangleBudget: Int,
        extraTrianglesPerPin: Int = 0,
    ): Result {
        val ordered = pois.asSequence()
            .map { it to projection.mapPoint(it.position) }
            .filter { (_, point) -> point.length() <= projection.view.radiusMeters + 1e-8 }
            .sortedWith(compareByDescending<Pair<Poi, Vec2>> { it.first.category == PoiCategory.USER }
                .thenByDescending { it.first.importance }
                .thenBy { it.first.id })
            .distinctBy { it.first.id }
            .toList()
        val (user, other) = ordered.partition { it.first.category == PoiCategory.USER }
        val candidates = user + other.take(24)
        val perPin = FIXED_TRIANGLES + extraTrianglesPerPin
        val visible = candidates.take(triangleBudget / (perPin + 2 * MIN_RING_SEGMENTS))
        if (visible.isEmpty()) return Result(emptyList(), candidates.size)
        val segments = ((triangleBudget / visible.size - perPin) / 2)
            .coerceAtMost(PREFERRED_RING_SEGMENTS)
        val pins = visible.map { (poi, point) ->
            val base = (point * projection.scale).atHeight(roofHeights[poi.buildingId] ?: GROUND_OFFSET)
            buildPin(poi, base, segments)
        }
        return Result(pins, candidates.size - pins.size)
    }

    private fun buildPin(poi: Poi, base: Vec3, ringSegments: Int): PinGeometry {
        val color = when (poi.category) {
            PoiCategory.STATION -> MeshPalette.teal
            PoiCategory.TEMPLE_SHRINE, PoiCategory.MUSEUM -> MeshPalette.blue
            PoiCategory.PARK -> MeshPalette.green
            PoiCategory.USER -> MeshPalette.amber
            PoiCategory.IMPORTED -> MeshPalette.violet
            else -> MeshPalette.cyan
        }
        return buildPin(poi.id, base, ringSegments, color)
    }

    internal fun selectionMarker() = buildPin("", Vec3.ZERO, PREFERRED_RING_SEGMENTS, MeshPalette.magenta)

    private fun buildPin(id: String, base: Vec3, ringSegments: Int, color: Rgba): PinGeometry {
        val head = base + Vec3(0.0, HEAD_HEIGHT, 0.0)
        val stem = mesh {
            annulus(base, 0.01, 0.0088, ringSegments, color.withAlpha(0.45))
            crossStrip(base, head, 0.0012, color.withAlpha(0.15), color.withAlpha(0.80))
        }
        return PinGeometry(id, base, head, color, stem, headMesh(color), head + Vec3(0.0, 0.015, 0.0))
    }

    internal fun headMesh(color: Rgba, opacity: Double = 0.45): MeshData = mesh {
        val top = Vec3(0.0, HEAD_RADIUS, 0.0)
        val bottom = Vec3(0.0, -HEAD_RADIUS, 0.0)
        val equator = listOf(Vec3(HEAD_RADIUS, 0.0, 0.0), Vec3(0.0, 0.0, -HEAD_RADIUS),
            Vec3(-HEAD_RADIUS, 0.0, 0.0), Vec3(0.0, 0.0, HEAD_RADIUS))
        for (index in equator.indices) {
            val a = equator[index]
            val b = equator[(index + 1) % equator.size]
            val upper = color.withAlpha(opacity)
            val shade = if (index % 2 == 0) 0.62f else 0.74f
            val lower = Rgba(color.red * shade, color.green * shade, color.blue * shade, opacity.toFloat())
            face(vertex(top, upper), vertex(a, upper), vertex(b, upper))
            triangle(bottom, b, a, lower)
        }
    }
}
