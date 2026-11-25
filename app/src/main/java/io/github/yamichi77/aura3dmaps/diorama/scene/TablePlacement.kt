package io.github.yamichi77.aura3dmaps.diorama.scene

import android.util.Log
import androidx.xr.arcore.Anchor
import androidx.xr.arcore.AnchorCreateSuccess
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.AnchorSpace
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.heading.HeadPose
import io.github.yamichi77.aura3dmaps.heading.HeadTracking
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal data class TablePose(val position: Vec3, val yawDegrees: Double)

// Same -Z forward and positive-Y yaw convention as HeadPoseSource.kt.
internal fun tablePose(eye: Vec3 = Vec3.ZERO, yawDegrees: Double = 0.0): TablePose {
    val angle = Math.toRadians(yawDegrees)
    return TablePose(eye + Vec3(-0.95 * sin(angle), -0.50, -0.95 * cos(angle)), yawDegrees)
}

internal fun yawPose(degrees: Double, position: Vec3 = Vec3.ZERO): Pose {
    val halfAngle = Math.toRadians(degrees) / 2
    return Pose(position.toVector3(), Quaternion(0f, sin(halfAngle).toFloat(), 0f, cos(halfAngle).toFloat()))
}

internal suspend fun StateFlow<HeadPose?>.awaitTrackedHead(): HeadPose? = withTimeoutOrNull(2_000) {
    first { it?.tracking == HeadTracking.TRACKING && it.perceptionPosition != null && it.yawDegrees != null }
}

internal class TablePlacement(
    private val session: Session,
    private val tableRoot: Entity,
    private val headPoses: StateFlow<HeadPose?>,
) {
    private var anchor: Anchor? = null
    private var anchorSpace: AnchorSpace? = null

    suspend fun recenter() {
        val head = headPoses.awaitTrackedHead()
        val scene = session.scene
        val eye = head?.perceptionPosition
        val target = if (eye == null) tablePose() else tablePose(eye.toVec3(), checkNotNull(head.yawDegrees))
        val pose = yawPose(target.yawDegrees, target.position)
        // Anchor at the eye, as in aura-walk-info/spatial/SpatialMarks.kt.
        val candidate = eye?.let(::createAnchor)
        val previousAnchor = anchor
        val previousSpace = anchorSpace
        try {
            val useAnchor = candidate != null && withTimeoutOrNull(250) {
                while (candidate.second.state == AnchorSpace.State.UNANCHORED) delay(16)
                candidate.second.state == AnchorSpace.State.ANCHORED &&
                    candidate.first.state.value.trackingState == TrackingState.TRACKING
            } == true
            val parent = if (useAnchor) checkNotNull(candidate).second else scene.activitySpace
            tableRoot.parent = parent
            tableRoot.setPose(if (eye == null) pose else scene.perceptionSpace.transformPoseTo(pose, parent))
            anchor = if (useAnchor) candidate?.first else null
            anchorSpace = if (useAnchor) candidate?.second else null
            previousSpace?.dispose()
            previousAnchor?.detach()
            Log.d("Aura3d", "holo placement=${if (useAnchor) "AnchorSpace" else "ActivitySpace"} tracking=${eye != null}")
        } finally {
            if (candidate != null && anchorSpace != candidate.second) {
                candidate.second.dispose()
                candidate.first.detach()
            }
        }
    }

    private fun createAnchor(eye: Vector3): Pair<Anchor, AnchorSpace>? {
        var created: Anchor? = null
        return try {
            val result = Anchor.create(session, Pose(eye)) as? AnchorCreateSuccess ?: return null
            created = result.anchor
            result.anchor to AnchorSpace.create(session, result.anchor)
        } catch (error: RuntimeException) {
            created?.detach()
            Log.w("Aura3d", "holo anchor fallback=${error.javaClass.simpleName}")
            null
        }
    }

    fun dispose() {
        tableRoot.dispose()
        anchorSpace?.dispose()
        anchor?.detach()
    }
}
