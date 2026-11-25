package io.github.yamichi77.aura3dmaps.heading

import kotlin.math.atan2

// Ported from aura-walk-info/heading/HeadingEstimator.kt. The clockwise sign was verified in T29.
internal object HeadingAxes {
    const val FORWARD_Z = -1
    const val RIGHT_X = 1
    const val YAW_TO_CLOCKWISE = -1

    fun travelBearing(dx: Double, dz: Double): Double =
        Math.toDegrees(atan2(RIGHT_X * dx, FORWARD_Z * dz))
}
