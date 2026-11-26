package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

internal const val HUD_PROBE_TAG = "Aura3dHud"

// Head-relative measurement ported from aura-walk-info/diagnostics/HudPlacementCheck.kt.
internal fun logHudPanel(session: Session, head: Pose, entity: PanelEntity, name: String, yaw: Float, pitch: Float) {
    val scene = session.scene
    val headInActivity = scene.perceptionSpace.transformPoseTo(head, scene.activitySpace)
    val pose = entity.getPose(Space.ACTIVITY)
    val relative = headInActivity.inverse.compose(pose)
    val center = relative.translation
    val actualYaw = Math.toDegrees(atan2(center.x, -center.z).toDouble())
    val actualPitch = Math.toDegrees(atan2(center.y, hypot(center.x, center.z)).toDouble())
    val distance = center.length
    val enabled = entity.isEnabled(includeParents = true)
    val localEnabled = entity.isEnabled(includeParents = false)
    val scale = entity.getScale(Space.ACTIVITY)
    val size = entity.size
    val normal = Vector3.angleBetween(relative.backward, -center)
    val alpha = entity.getAlpha(Space.ACTIVITY)
    val pass = enabled && alpha > 0f && abs(actualYaw - yaw) <= 2 && abs(actualPitch - pitch) <= 2 &&
        abs(distance - 1.5f) <= 0.05f
    val sample = String.format(
        Locale.ROOT,
        "panel=%s yaw=%.2f pitch=%.2f distance=%.3f enabled=%s localEnabled=%s alpha=%.2f " +
            "width=%.3f height=%.3f normalError=%.2f %s",
        name, actualYaw, actualPitch, distance, enabled, localEnabled, alpha,
        size.width * scale, size.height * scale, normal, if (pass) "PASS" else "FAIL",
    )
    Log.i(HUD_PROBE_TAG, "$sample activityPosition=${pose.translation} activityRotation=${pose.rotation}")
}
