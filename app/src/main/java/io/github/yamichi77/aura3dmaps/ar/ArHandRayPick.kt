package io.github.yamichi77.aura3dmaps.ar

internal data class ArHandRayPick(val pinId: String?, val angleToNearest: Double?)

internal fun pickFromHandRay(
    visible: List<ArPinPlacement>,
    origin: Vec3,
    direction: Vec3,
    lockedPinId: String?,
): ArHandRayPick {
    var nearest: ArPinPlacement? = null
    var nearestAngle = Double.POSITIVE_INFINITY
    for (pin in visible) {
        val angle = LockOn.angleToTarget(direction, pin.position - origin) ?: continue
        if (angle < nearestAngle) {
            nearest = pin
            nearestAngle = angle
        }
    }
    val locked = lockedPinId?.takeIf { id -> visible.any { it.id == id } }
    val direct = nearest?.takeIf { nearestAngle <= 4.0 + 1e-9 }?.id
    return ArHandRayPick(direct ?: locked, nearestAngle.takeIf(Double::isFinite))
}
