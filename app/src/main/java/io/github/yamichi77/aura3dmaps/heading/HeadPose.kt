package io.github.yamichi77.aura3dmaps.heading

import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3

// Ported from aura-walk-info/heading/HeadingEstimator.kt.
internal enum class HeadTracking { TRACKING, PAUSED, STOPPED }

internal data class HeadPose(
    val timeMillis: Long,
    val tracking: HeadTracking,
    val xMeters: Double? = null,
    val zMeters: Double? = null,
    val yawDegrees: Double? = null,
    val perceptionPosition: Vector3? = null,
    val perceptionRotation: Quaternion? = null,
)
