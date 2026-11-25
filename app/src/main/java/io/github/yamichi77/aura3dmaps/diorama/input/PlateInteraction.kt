package io.github.yamichi77.aura3dmaps.diorama.input

import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaProjection
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import kotlin.math.cos
import kotlin.math.sin

private const val HALF_SIZE = 0.41

internal enum class PlatePitch(val riseDegrees: Double) {
    FLAT(0.0), TILTED(30.0);

    private val angle = Math.toRadians(riseDegrees)
    private val up = Vec3(0.0, sin(angle), -cos(angle))
    // Keep the near edge 2 mm above the ground when raising the far edge.
    val center = Vec3(0.0, 0.002 + HALF_SIZE * up.y, HALF_SIZE * (1 + up.z))

    fun surface(pixel: Vec2, width: Int, height: Int): Vec3 =
        center + Vec3((pixel.x / width - 0.5) * SIZE, 0.0, 0.0) +
            up * ((0.5 - pixel.y / height) * SIZE)

    fun ground(surface: Vec3, eye: Vec3?): Vec2? {
        if (this == FLAT) return Vec2(surface.x, surface.z)
        if (eye == null || eye.y <= 0.0 || surface.y >= eye.y) return null
        val point = eye + (surface - eye) * (eye.y / (eye.y - surface.y))
        return Vec2(point.x, point.z)
    }

    companion object {
        const val SIZE = 0.82
    }
}

internal fun DioramaProjection.positionAt(point: Vec2) = unproject(point.x, point.y)

internal fun DioramaProjection.centerAfterDrag(displacement: Vec2) =
    unproject(-displacement.x, -displacement.y)

internal enum class PlateGesture { PRESS, DRAG, HOLD }

internal class PlateGestureState(private val downMillis: Long) {
    var gesture = PlateGesture.PRESS
        private set

    fun update(nowMillis: Long, travelMeters: Double): PlateGesture {
        if (gesture == PlateGesture.PRESS) {
            gesture = when {
                travelMeters >= MOVE_METERS -> PlateGesture.DRAG
                nowMillis - downMillis >= HOLD_MILLIS -> PlateGesture.HOLD
                else -> PlateGesture.PRESS
            }
        }
        return gesture
    }

    companion object {
        const val HOLD_MILLIS = 800L
        private const val MOVE_METERS = 0.015
    }
}
