package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshPalette
import io.github.yamichi77.aura3dmaps.diorama.geometry.Rgba
import io.github.yamichi77.aura3dmaps.diorama.geometry.mesh
import kotlin.math.abs
import kotlin.math.atan2

internal object ArLeaderLine {
    const val MIN_WIDTH_DEGREES = 0.4
    const val EXTENDED_LENGTH_DEGREES = 8.0
    // At 1.6m, even the 45° projection between the two strips is wider than 0.4°.
    const val CORE_HALF_WIDTH_METERS = 0.008
    private const val GLOW_OUTER_METERS = 0.016

    /** Unit length along X, with perpendicular strips in XY and XZ. */
    fun buildMesh() = mesh {
        val color = MeshPalette.magenta
        val glow = color.withAlpha(0.25)
        val clear = color.withAlpha(0.0)
        val end = Vec3(1.0, 0.0, 0.0)
        for (across in listOf(Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0))) {
            fun band(low: Double, high: Double, lowColor: Rgba, highColor: Rgba) {
                val a = across * low
                val b = across * high
                val nearLow = vertex(a, lowColor)
                val nearHigh = vertex(b, highColor)
                val farHigh = vertex(end + b, highColor)
                val farLow = vertex(end + a, lowColor)
                quad(nearLow, nearHigh, farHigh, farLow)
                // The viewer can walk around either side of the world-locked line.
                quad(farLow, farHigh, nearHigh, nearLow)
            }
            band(-GLOW_OUTER_METERS, -CORE_HALF_WIDTH_METERS, clear, glow)
            band(-CORE_HALF_WIDTH_METERS, CORE_HALF_WIDTH_METERS, color, color)
            band(CORE_HALF_WIDTH_METERS, GLOW_OUTER_METERS, glow, clear)
        }
    }

    data class View(val widthDegrees: Double, val lengthDegrees: Double)

    /** All vectors are in eye space. The offsets are the half widths of the two core strips. */
    fun measure(start: Vec3, end: Vec3, acrossY: Vec3, acrossZ: Vec3): View {
        val plane = start.cross(end)
        val planeLength = plane.length()
        val length = Math.toDegrees(atan2(planeLength, start.dot(end)))
        if (planeLength == 0.0) return View(0.0, length)
        val normal = plane * (1.0 / planeLength)

        // Signed angle away from the sight plane through the endpoints.
        fun offsetAngle(ray: Vec3) = atan2(ray.dot(normal), normal.cross(ray).length())
        fun width(point: Vec3, across: Vec3) =
            abs(offsetAngle(point + across) - offsetAngle(point - across))
        fun widthAt(point: Vec3) = maxOf(width(point, acrossY), width(point, acrossZ))
        return View(Math.toDegrees(minOf(widthAt(start), widthAt(end))), length)
    }
}
