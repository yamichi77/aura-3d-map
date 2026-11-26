package io.github.yamichi77.aura3dmaps.diorama.geometry

import kotlin.math.cos
import kotlin.math.sin

data class BaseGeometry(
    val rim: MeshData,
    val ticks: MeshData,
    val northMarker: MeshData,
    val distanceRings: MeshData,
    val outerDash: MeshData,
    val sweep: MeshData,
    val projector: MeshData,
    val loadingArc: MeshData,
    val currentLocation: MeshData,
    val ripple: MeshData,
)

object BaseMesher {
    internal const val RIM_SEGMENTS = 12

    internal fun rimSegments(radius: Double = 0.40): List<MeshData> = List(RIM_SEGMENTS) { index ->
        rimMesh(arc(radius, index * 30.0, 30.0, 12), closed = false)
    }

    private fun rimMesh(points: List<Vec2>, closed: Boolean) = mesh {
        groundStrip(points, 0.0, 0.0025, MeshPalette.core.withAlpha(0.90), closed)
        glowStrip(points, 0.0, 0.009, MeshPalette.core.withAlpha(0.25), closed)
    }

    internal fun locationRing() = mesh { drawLocationRing() }
    internal fun locationDirection() = mesh { drawLocationDirection() }
    internal fun landingRipple() = mesh {
        annulus(Vec3.ZERO, 0.025, 0.0235, 16, MeshPalette.cyan.withAlpha(0.50))
    }

    internal fun panScanRing(radius: Double) = mesh {
        annulus(Vec3(0.0, 0.002, 0.0), radius, radius - 0.006, 64, MeshPalette.cyan.withAlpha(0.30))
    }

    private fun MeshBuilder.drawLocationRing() {
        annulus(Vec3(0.0, 0.0015, 0.0), 0.008, 0.0065, 24, MeshPalette.green)
    }

    private fun MeshBuilder.drawLocationDirection() {
        triangle(Vec3(0.0, 0.0015, -0.016), Vec3(0.0035, 0.0015, -0.0095),
            Vec3(-0.0035, 0.0015, -0.0095), MeshPalette.green)
    }

    fun build(tableRadius: Double = 0.40): BaseGeometry {
        val radius = tableRadius
        val rim = arc(radius, 0.0, 360.0, 144, closed = true)
        val cyan = MeshPalette.cyan
        return BaseGeometry(
            rim = rimMesh(rim, closed = true),
            ticks = mesh {
                for (angle in 0 until 360 step 5) {
                    val start = radius + if (angle % 30 == 0) 0.012 else 0.016
                    groundStrip(
                        listOf(radial(start, angle.toDouble()), radial(radius + 0.020, angle.toDouble())),
                        0.0, 0.0016, cyan.withAlpha(0.60),
                    )
                }
            },
            northMarker = mesh {
                triangle(Vec3(0.0, 0.001, -radius - 0.028),
                    Vec3(0.008, 0.001, -radius - 0.043),
                    Vec3(-0.008, 0.001, -radius - 0.043), MeshPalette.magenta)
            },
            distanceRings = mesh {
                for (fraction in listOf(1.0 / 3, 2.0 / 3)) {
                    groundStrip(arc(radius * fraction, 0.0, 360.0, 96, closed = true),
                        0.0, 0.0013, cyan.withAlpha(0.25), closed = true)
                }
            },
            outerDash = mesh {
                for (segment in 0 until 24) {
                    groundStrip(arc(radius + 0.03, segment * 15.0, 8.5, 4),
                        0.0, 0.0017, cyan.withAlpha(0.35))
                }
            },
            sweep = sweep(radius),
            projector = mesh {
                for (angle in 0 until 360 step 10) {
                    val point = radial(radius, angle.toDouble())
                    crossStrip(point.atHeight(-0.12), point.atHeight(0.0), 0.0015,
                        cyan.withAlpha(0.0), cyan.withAlpha(0.20))
                }
            },
            loadingArc = mesh {
                groundStrip(arc(radius + 0.039, 15.0, 30.0, 16),
                    0.0, 0.002, MeshPalette.amber.withAlpha(0.60))
            },
            currentLocation = mesh {
                drawLocationRing()
                drawLocationDirection()
            },
            ripple = mesh {
                annulus(Vec3.ZERO, 0.025, 0.0235, 32, MeshPalette.green.withAlpha(0.35))
            },
        )
    }

    private fun sweep(radius: Double): MeshData = mesh {
        // The fan gets steeper near its leading edge, keeping most of the ground dark.
        val segments = 20
        val rim = arc(radius, -30.0, 30.0, segments).mapIndexed { index, point ->
            val progress = index.toDouble() / segments
            vertex(point.atHeight(0.001), MeshPalette.cyan.withAlpha(0.30 * progress * progress * progress))
        }
        for (index in 0 until segments) {
            val progress = (index + 0.5) / segments
            val center = vertex(Vec3(0.0, 0.001, 0.0),
                MeshPalette.cyan.withAlpha(0.30 * progress * progress * progress))
            face(center, rim[index + 1], rim[index])
        }
    }
}

internal fun mesh(draw: MeshBuilder.() -> Unit): MeshData = MeshBuilder().apply(draw).build()

internal fun radial(radius: Double, degrees: Double): Vec2 {
    val angle = Math.toRadians(degrees)
    return Vec2(radius * sin(angle), -radius * cos(angle))
}

internal fun arc(radius: Double, start: Double, span: Double, segments: Int, closed: Boolean = false) =
    List(if (closed) segments else segments + 1) { index ->
        radial(radius, start + span * index / segments)
    }

internal fun MeshBuilder.annulus(center: Vec3, outer: Double, inner: Double, segments: Int, color: Rgba) {
    val start = vertex(radial(outer, 0.0).atHeight(0.0) + center, color)
    vertex(radial(inner, 0.0).atHeight(0.0) + center, color)
    for (index in 1 until segments) {
        val angle = 360.0 * index / segments
        vertex(radial(outer, angle).atHeight(0.0) + center, color)
        vertex(radial(inner, angle).atHeight(0.0) + center, color)
    }
    for (index in 0 until segments) {
        val a = start + index * 2
        val b = start + (index + 1) % segments * 2
        quad(a, a + 1, b + 1, b)
    }
}
