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
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.heading.HeadPose
import io.github.yamichi77.aura3dmaps.heading.HeadTracking
import kotlin.math.abs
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

internal fun tablePoseInParent(activityPose: Pose, parentInActivity: Pose): Pose =
    parentInActivity.inverse.compose(activityPose)

internal class TablePlacement(
    private val session: Session,
    private val tableRoot: Entity,
    private val headPoses: StateFlow<HeadPose?>,
) {
    private val scene = session.scene
    private var activeAnchor: Pair<Anchor, AnchorSpace>? = null
    private var activityPose = Pose.Identity
    private var nextAnchorCheck = 0L

    suspend fun recenter() {
        val head = headPoses.awaitTrackedHead()
        val eye = head?.perceptionPosition
        val target = if (eye == null) tablePose() else tablePose(eye.toVec3(), checkNotNull(head.yawDegrees))
        val pose = yawPose(target.yawDegrees, target.position)
        activityPose = if (eye == null) pose else scene.perceptionSpace.transformPoseTo(pose, scene.activitySpace)
        useActivitySpace()

        // Use the table's origin so a missing anchor cannot masquerade as the eye at startup.
        val candidate = if (eye != null) createAnchor(pose.translation) else null
        if (candidate != null) {
            try {
                val origin = withTimeoutOrNull(250) {
                    var usable = anchorOrigin(candidate)
                    while (usable == null && candidate.second.state != AnchorSpace.State.ERROR) {
                        delay(16)
                        usable = anchorOrigin(candidate)
                    }
                    usable
                }
                if (origin != null) {
                    tableRoot.parent = candidate.second
                    tableRoot.setPose(tablePoseInParent(activityPose, origin))
                    activeAnchor = candidate
                    nextAnchorCheck = 0
                }
            } finally {
                if (activeAnchor !== candidate) {
                    tableRoot.parent = scene.activitySpace
                    tableRoot.setPose(activityPose)
                    disposeAnchor(candidate)
                    Log.d("Aura3d", "holo anchor fallback=originUnavailable")
                }
            }
        }
        Log.d("Aura3d", "holo placement=${if (activeAnchor != null) "AnchorSpace" else "ActivitySpace"} tracking=${eye != null}")
    }

    private fun anchorOrigin(candidate: Pair<Anchor, AnchorSpace>): Pose? {
        val (anchor, space) = candidate
        val tracked = anchor.state.value
        if (space.state != AnchorSpace.State.ANCHORED || tracked.trackingState != TrackingState.TRACKING) return null
        val expected = scene.perceptionSpace.transformPoseTo(tracked.pose, scene.activitySpace)
        val origin = space.getPose(Space.ACTIVITY)
        val difference = origin.inverse.compose(expected)
        // ANCHORED can arrive before SceneCore can resolve the native origin (S6 log at 00:09:37).
        return origin.takeIf { difference.translation.length <= 0.05f && abs(difference.rotation.w) >= 0.999f }
    }

    fun checkAnchor(nowNanos: Long) {
        val candidate = activeAnchor ?: return
        if (nowNanos < nextAnchorCheck) return
        nextAnchorCheck = nowNanos + 250_000_000L
        if (anchorOrigin(candidate) == null) {
            useActivitySpace()
            Log.d("Aura3d", "holo placement=ActivitySpace fallback=anchorLost")
        }
    }

    fun releaseAnchor() {
        if (activeAnchor != null) useActivitySpace()
    }

    private fun useActivitySpace() {
        tableRoot.parent = scene.activitySpace
        tableRoot.setPose(activityPose)
        activeAnchor?.let(::disposeAnchor)
        activeAnchor = null
    }

    private fun disposeAnchor(candidate: Pair<Anchor, AnchorSpace>) {
        candidate.second.dispose()
        candidate.first.detach()
    }

    private fun createAnchor(position: Vector3): Pair<Anchor, AnchorSpace>? {
        var created: Anchor? = null
        return try {
            val result = Anchor.create(session, Pose(position)) as? AnchorCreateSuccess ?: return null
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
        activeAnchor?.let(::disposeAnchor)
    }
}
