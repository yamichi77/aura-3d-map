package io.github.yamichi77.aura3dmaps.diorama.input

import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3

internal data class PickablePin(val id: String, val base: Vec3, val head: Vec3)

internal object PinPicker {
    private const val MAX_DISTANCE = 0.025
    private const val EPSILON = 1e-12

    fun pickThrough(eye: Vec3, point: Vec3, pins: List<PickablePin>): PickablePin? =
        pickRay(eye, point - eye, pins)

    fun pickRay(origin: Vec3, direction: Vec3, pins: List<PickablePin>): PickablePin? {
        val length = direction.length()
        if (!length.isFinite() || length == 0.0) return null
        val ray = direction * (1.0 / length)
        var best: PickablePin? = null
        var bestDistance = MAX_DISTANCE * MAX_DISTANCE
        var bestDepth = Double.POSITIVE_INFINITY
        for (pin in pins) {
            val (distance, depth) = closest(origin, ray, pin)
            if (distance > MAX_DISTANCE * MAX_DISTANCE + EPSILON) continue
            if (best == null || distance < bestDistance - EPSILON ||
                (distance <= bestDistance + EPSILON && depth < bestDepth)
            ) {
                best = pin
                bestDistance = distance
                bestDepth = depth
            }
        }
        return best
    }

    private fun closest(origin: Vec3, ray: Vec3, pin: PickablePin): Pair<Double, Double> {
        val base = pin.base - origin
        val stem = pin.head - pin.base
        val stemLengthSquared = stem.dot(stem)
        val alongRay = stem.dot(ray)
        var distance = Double.POSITIVE_INFINITY
        var depth = Double.POSITIVE_INFINITY
        fun check(segmentT: Double) {
            val point = base + stem * segmentT
            val rayT = point.dot(ray).coerceAtLeast(0.0)
            val delta = point - ray * rayT
            val squared = delta.dot(delta)
            if (squared < distance || (squared == distance && rayT < depth)) {
                distance = squared
                depth = rayT
            }
        }
        check(0.0)
        check(1.0)
        if (stemLengthSquared > EPSILON) {
            // Boundary at the ray origin, and the interior solution for the two lines.
            check((-base.dot(stem) / stemLengthSquared).coerceIn(0.0, 1.0))
            val denominator = stemLengthSquared - alongRay * alongRay
            if (denominator > EPSILON) {
                val t = (base.dot(ray) * alongRay - base.dot(stem)) / denominator
                if (t in 0.0..1.0) check(t)
            }
        }
        return distance to depth
    }
}
