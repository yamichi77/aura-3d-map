package io.github.yamichi77.aura3dmaps.diorama.geometry

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.ar.pinColor
import io.github.yamichi77.aura3dmaps.data.pins.groupNearbyPins
import io.github.yamichi77.aura3dmaps.data.pins.isPersonalPin

data class PinGeometry(
    val id: String,
    val base: Vec3,
    val head: Vec3,
    val color: Rgba,
    val stemMesh: MeshData,
    val headMesh: MeshData,
    val labelAnchor: Vec3,
    val clusterMembers: List<Poi> = emptyList(),
)

object PinMesher {
    private const val PREFERRED_RING_SEGMENTS = 16
    private const val MIN_RING_SEGMENTS = 3
    private const val FIXED_TRIANGLES = 4 + 8 // Crossed stem and octahedron.
    private const val GROUND_OFFSET = 0.001
    private const val HEAD_HEIGHT = 0.05
    private const val HEAD_RADIUS = 0.009
    private const val CLUSTER_HEAD_SCALE = 1.35
    private const val RING_RADIUS = 0.01
    internal const val MAX_CANDIDATES = 80
    private const val CLUSTER_DISTANCE_METERS = 0.025

    internal data class Result(val pins: List<PinGeometry>, val omittedCount: Int)

    internal fun build(
        pois: List<Poi>,
        projection: DioramaProjection,
        roofHeights: Map<Long, Double>,
        triangleBudget: Int,
        extraTrianglesPerPin: Int = 0,
    ): Result {
        val limit = (projection.view.tableRadius - HEAD_RADIUS * CLUSTER_HEAD_SCALE).coerceAtLeast(0.0)
        val ordered = pois.asSequence()
            .map { it to projection.mapPoint(it.position) }
            .filter { (_, point) -> point.length() <= projection.view.radiusMeters + 1e-8 }
            .map { (poi, point) ->
                val local = point * projection.scale
                val distance = local.length()
                // Leave room for the spinning crystal and ring at the rim.
                poi to if (distance > limit) local * (limit / distance) else local
            }
            .sortedWith(compareByDescending<Pair<Poi, Vec2>> { it.first.isPersonalPin }
                .thenByDescending { it.first.importance }
                .thenBy { it.first.id })
            .distinctBy { it.first.id }
            .take(MAX_CANDIDATES).toList()
        val candidates = groupNearbyPins(ordered, canGroup = { !it.first.isPersonalPin }) { a, b ->
            (a.second - b.second).length() <= CLUSTER_DISTANCE_METERS + 1e-9
        }
        val perPin = FIXED_TRIANGLES + extraTrianglesPerPin
        val visible = candidates.take(triangleBudget / (perPin + 2 * MIN_RING_SEGMENTS))
        if (visible.isEmpty()) return Result(emptyList(), candidates.size)
        val segments = ((triangleBudget / visible.size - perPin) / 2)
            .coerceAtMost(PREFERRED_RING_SEGMENTS)
        val pins = visible.map { group ->
            val (poi, point) = group.first()
            val base = point.atHeight(roofHeights[poi.buildingId] ?: GROUND_OFFSET)
            val members = if (group.size >= 3) group.map { it.first } else emptyList()
            buildPin(poi.id, base, segments, Rgba.rgb(pinColor(poi).rgb), members)
        }
        return Result(pins, candidates.size - pins.size)
    }

    internal fun selectionMarker() = buildPin("", Vec3.ZERO, PREFERRED_RING_SEGMENTS, MeshPalette.magenta)

    private fun buildPin(id: String, base: Vec3, ringSegments: Int, color: Rgba,
                         members: List<Poi> = emptyList()): PinGeometry {
        val head = base + Vec3(0.0, HEAD_HEIGHT, 0.0)
        val stem = mesh {
            annulus(base, RING_RADIUS, 0.0088, ringSegments, color.withAlpha(0.45))
            crossStrip(base, head, 0.0012, color.withAlpha(0.15), color.withAlpha(0.80))
        }
        val radius = HEAD_RADIUS * if (members.isEmpty()) 1.0 else CLUSTER_HEAD_SCALE
        return PinGeometry(id, base, head, color, stem, headMesh(color, radius = radius),
            head + Vec3(0.0, 0.015, 0.0), members)
    }

    internal fun headMesh(color: Rgba, opacity: Double = 0.45, radius: Double = HEAD_RADIUS): MeshData = mesh {
        val top = Vec3(0.0, radius, 0.0)
        val bottom = Vec3(0.0, -radius, 0.0)
        val equator = listOf(Vec3(radius, 0.0, 0.0), Vec3(0.0, 0.0, -radius),
            Vec3(-radius, 0.0, 0.0), Vec3(0.0, 0.0, radius))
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
