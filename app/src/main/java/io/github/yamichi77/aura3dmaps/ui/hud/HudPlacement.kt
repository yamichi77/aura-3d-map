// Ported from aura-walk-info/ui/hud/HudPlacement.kt.
package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.ui.unit.dp
import androidx.xr.compose.subspace.layout.SubspaceModifier
import androidx.xr.compose.subspace.layout.offset
import androidx.xr.compose.subspace.layout.rotate
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import kotlin.math.cos
import kotlin.math.sin

internal object HudPlacement {
    private const val yawSign = 1f
    // Compose XR rc01 inserts its view-following origin 0.5 m forward.
    private const val viewOriginForwardMeters = 0.5f

    fun pose(yaw: Float, pitch: Float, distance: Float = 1.5f): Pose {
        val yawRadians = radians(yaw * yawSign)
        val pitchRadians = radians(pitch)
        val horizontal = distance * cos(pitchRadians)
        return Pose(
            Vector3(horizontal * sin(yawRadians), distance * sin(pitchRadians), -horizontal * cos(yawRadians)),
            rotation(yaw, pitch),
        )
    }

    fun rotation(yaw: Float, pitch: Float): Quaternion =
        Quaternion.fromAxisAngle(Vector3.Up, -yaw * yawSign) *
            Quaternion.fromAxisAngle(Vector3.Right, pitch)

    fun modifier(pose: Pose, dpPerMeter: Float, subspaceScale: Float): SubspaceModifier {
        val position = translationInDp(pose.translation, dpPerMeter, subspaceScale)
        return SubspaceModifier.offset(x = position.x.dp, y = position.y.dp, z = position.z.dp)
            .rotate(pose.rotation)
    }

    fun translationInDp(position: Vector3, dpPerMeter: Float, subspaceScale: Float): Vector3 {
        // The SDK scales both its origin offset and the child offsets.
        val sdkDpPerMeter = dpPerMeter / subspaceScale
        return Vector3(
            position.x * sdkDpPerMeter,
            position.y * sdkDpPerMeter,
            position.z * sdkDpPerMeter + viewOriginForwardMeters * dpPerMeter,
        )
    }

    private fun radians(degrees: Float) = Math.toRadians(degrees.toDouble()).toFloat()
}
