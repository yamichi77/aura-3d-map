package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.heading.HeadingAxes
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal data class WorldUiPose(val position: Vec3, val yawDegrees: Double) {
    fun above(meters: Double) = copy(position = position + Vec3(0.0, meters, 0.0))
}

internal data class ArCardPlacement(val pose: WorldUiPose, val leaderStart: Vec3, val leaderEnd: Vec3)

internal data class CompassMark(val label: String, val bearing: Double) {
    companion object {
        val all = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
            .mapIndexed { index, label -> CompassMark(label, index * 45.0) }
    }
}

internal object ArUiPlacement {
    fun console(eye: Vec3, yawDegrees: Double) =
        WorldUiPose(eye + directionInPerception(0.0, yawDegrees) * 0.75 + Vec3(0.0, -0.55, 0.0), yawDegrees)

    const val CARD_HEIGHT_METERS = 0.36

    fun card(eye: Vec3, pin: Vec3): ArCardPlacement? {
        val delta = pin - eye
        if (hypot(delta.x, delta.z) < 1e-6) return null
        val bearing = HeadingAxes.travelBearing(delta.x, delta.z)
        val pose = spherical(eye, bearing, -15.0, 1.4)
        val start = pose.above(CARD_HEIGHT_METERS / 2).position
        val startElevation = elevation(start - eye)
        val pinOffset = elevation(delta) - startElevation
        // End near the diamond in the view at selection time, keeping the mesh within reach.
        val tipOffset = pinOffset - (pinOffset / 2).coerceIn(-2.0, 2.0)
        val leaderOffset = when {
            abs(tipOffset) >= 5.0 -> tipOffset
            pinOffset < 0.0 -> -ArLeaderLine.EXTENDED_LENGTH_DEGREES
            else -> ArLeaderLine.EXTENDED_LENGTH_DEGREES
        }
        val end = spherical(eye, bearing, startElevation + leaderOffset, minOf(1.6, delta.length() * 0.9)).position
        return ArCardPlacement(pose, start, end)
    }

    fun compass(eye: Vec3, mark: CompassMark, northOffset: Double) =
        spherical(eye, mark.bearing - northOffset, 2.0, 30.0)

    fun notice(eye: Vec3, yawDegrees: Double) = spherical(eye, -yawDegrees, -10.0, 1.5)

    fun cardOutOfReach(eye: Vec3, center: Vec3) = (eye - center).length() >= 3.0

    private fun spherical(eye: Vec3, bearing: Double, elevation: Double, distance: Double): WorldUiPose {
        val pitch = Math.toRadians(elevation)
        val offset = directionInPerception(bearing, 0.0) * (distance * cos(pitch)) +
            Vec3(0.0, distance * sin(pitch), 0.0)
        return WorldUiPose(eye + offset, -bearing)
    }

    private fun elevation(delta: Vec3) = Math.toDegrees(atan2(delta.y, hypot(delta.x, delta.z)))
}

internal class ArConsoleRelocation {
    private var previous: Sample? = null
    private var stillSince: Long? = null

    fun shouldRelocate(center: Vec3, eye: Vec3?, timeMillis: Long): Boolean {
        if (eye == null) {
            reset()
            return false
        }
        val last = previous
        if (last?.time == timeMillis) return false
        previous = Sample(eye, timeMillis)
        val elapsed = if (last == null) 0L else timeMillis - last.time
        val far = hypot(eye.x - center.x, eye.z - center.z) >= 3.0
        if (last == null || elapsed !in 1 until 1_000 || !far ||
            hypot(eye.x - last.eye.x, eye.z - last.eye.z) * 1_000 / elapsed >= 0.3
        ) {
            stillSince = null
            return false
        }
        val since = stillSince ?: last.time.also { stillSince = it }
        return timeMillis - since >= 2_000
    }

    fun reset() {
        previous = null
        stillSince = null
    }

    private data class Sample(val eye: Vec3, val time: Long)
}
