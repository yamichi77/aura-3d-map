package io.github.yamichi77.aura3dmaps.ar

import kotlin.math.atan2

internal object LockOn {
    private const val ACQUIRE_DEGREES = 4.0
    private const val RELEASE_DEGREES = 5.5

    fun select(
        visible: List<ArPinPlacement>,
        eye: Vec3,
        headForward: Vec3,
        previousPinId: String? = null,
    ): ArPinPlacement? {
        var best: ArPinPlacement? = null
        var bestAngle = ACQUIRE_DEGREES
        for (pin in visible) {
            val angle = angleToTarget(headForward, pin.position - eye) ?: continue
            if (pin.id == previousPinId && angle <= RELEASE_DEGREES) return pin
            if (angle <= ACQUIRE_DEGREES && (best == null || angle < bestAngle)) {
                best = pin
                bestAngle = angle
            }
        }
        return best
    }

    /** The target direction is a vector from the eye, e.g. for the calibration reticle. */
    fun angleToTarget(headForward: Vec3, targetDirection: Vec3): Double? {
        val forwardLength = headForward.length()
        val targetLength = targetDirection.length()
        if (!forwardLength.isFinite() || !targetLength.isFinite() || forwardLength == 0.0 || targetLength == 0.0) {
            return null
        }
        val (x, y, z) = headForward
        val (tx, ty, tz) = targetDirection
        val crossLength = Vec3(y * tz - z * ty, z * tx - x * tz, x * ty - y * tx).length()
        val dot = x * tx + y * ty + z * tz
        return Math.toDegrees(atan2(crossLength, dot))
    }
}
