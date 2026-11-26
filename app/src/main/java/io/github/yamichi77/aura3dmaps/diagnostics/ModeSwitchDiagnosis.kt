package io.github.yamichi77.aura3dmaps.diagnostics

import android.os.SystemClock
import android.util.Log
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.heading.HeadTracking
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlinx.coroutines.delay

private const val TAG = "Aura3dMode"
private const val STEP_MILLIS = 5_000L

internal suspend fun runModeSwitchDiagnosis(
    session: Session,
    app: ModeController,
    table: Entity,
    arConsole: () -> Entity?,
) {
    val scene = session.scene
    val sequence = listOf(AppMode.HOLO, AppMode.AR, AppMode.HOLO, AppMode.AR, AppMode.HOLO)
    Log.i(TAG, "BEGIN demo=tokyo stepMillis=$STEP_MILLIS")
    var passed = 0
    var failed = 0
    for ((index, mode) in sequence.withIndex()) {
        app.setMode(mode)
        delay(STEP_MILLIS)
        val head = app.headPose.value?.takeIf {
            it.tracking == HeadTracking.TRACKING && SystemClock.elapsedRealtime() - it.timeMillis in 0 until 1_000
        }
        val position = head?.perceptionPosition
        val rotation = head?.perceptionRotation
        val eyeInverse = if (position != null && rotation != null) {
            scene.perceptionSpace.transformPoseTo(Pose(position, rotation), scene.activitySpace).inverse
        } else null
        val tableSample = sample(table, eyeInverse)
        val consoleSample = sample(arConsole(), eyeInverse)
        val result = when {
            eyeInverse == null -> "SKIP trackingUnavailable"
            mode == AppMode.HOLO && tableSample.visible && tableSample.angles?.inHoloView == true &&
                !consoleSample.visible -> "PASS".also { passed++ }
            mode == AppMode.AR && !tableSample.visible && consoleSample.visible -> "PASS".also { passed++ }
            else -> "FAIL".also { failed++ }
        }
        Log.i(TAG, "step=${index + 1} mode=$mode tableParent=${table.parent?.javaClass?.simpleName} " +
            "tableRoot{$tableSample} arConsole{$consoleSample} $result")
    }
    val result = when {
        failed > 0 -> "FAIL"
        passed == sequence.size -> "PASS"
        else -> "SKIP trackingUnavailable"
    }
    Log.i(TAG, "END $result pass=$passed fail=$failed total=${sequence.size}")
}

private fun sample(entity: Entity?, eyeInverse: Pose?): PlacementSample {
    if (entity == null) return PlacementSample(false, 0f, null)
    val center = eyeInverse?.compose(entity.getPose(Space.ACTIVITY))?.translation
    return PlacementSample(entity.isEnabled(includeParents = true), entity.getAlpha(Space.ACTIVITY),
        center?.let(::modeViewAngles))
}

private data class PlacementSample(val enabled: Boolean, val alpha: Float, val angles: ModeViewAngles?) {
    val visible get() = enabled && alpha > 0f

    override fun toString(): String {
        val direction = if (angles == null) "yaw=unavailable pitch=unavailable distance=unavailable" else String.format(
            Locale.ROOT, "yaw=%.2f pitch=%.2f distance=%.3f", angles.yaw, angles.pitch, angles.distance,
        )
        return "$direction enabled=$enabled alpha=$alpha"
    }
}

internal data class ModeViewAngles(val yaw: Double, val pitch: Double, val distance: Float) {
    val inHoloView get() = abs(yaw) <= 10.0 && pitch in -35.0..-20.0 && distance in 0.9f..1.2f
}

internal fun modeViewAngles(center: Vector3) = ModeViewAngles(
    Math.toDegrees(atan2(center.x, -center.z).toDouble()),
    Math.toDegrees(atan2(center.y, hypot(center.x, center.z)).toDouble()),
    center.length,
)
