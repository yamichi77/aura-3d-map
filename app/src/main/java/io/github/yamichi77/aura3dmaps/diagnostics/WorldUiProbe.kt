package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.ar.ArLeaderLine
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.CompassMark
import io.github.yamichi77.aura3dmaps.ar.scene.ArWorldUi
import io.github.yamichi77.aura3dmaps.ar.scene.CompassMarkLayer
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal const val WORLD_UI_TAG = "Aura3dWorldUi"
internal const val WORLD_UI_TOLERANCE_METERS = 0.01f

internal suspend fun runWorldUiProbe(
    session: Session, ar: ArSession, ui: ArWorldUi, compass: CompassMarkLayer,
) {
    try {
        Log.i(WORLD_UI_TAG, "probe WAIT placement")
        val ready = withTimeoutOrNull(30_000) {
            var selected = false
            var entities = emptyMap<String, Entity>()
            while (!entities.keys.containsAll(expectedWorldUi)) {
                val landmark = ar.projection.value?.placements?.firstOrNull { it.id == DemoDataset.TOKYO_SKYTREE_ID }
                if (!selected && landmark != null && "console" in ui.visibleEntities && ar.selectArPin(landmark)) {
                    selected = true
                }
                if (selected) entities = ui.visibleEntities + compass.visibleEntities
                delay(33)
            }
            entities
        }
        if (ready == null) {
            val shown = ui.visibleEntities + compass.visibleEntities
            sampleWorldUi(session, ar, shown, ui.leaderEntity, 0)
            Log.w(WORLD_UI_TAG, "probe FAIL placement unavailable shown=${shown.keys}")
            return
        }

        Log.i(WORLD_UI_TAG, "probe BEGIN durationMillis=15000 t=0/10000 頭を少し動かしてください")
        val initial = sampleWorldUi(session, ar, ready, ui.leaderEntity, 0)
        delay(10_000)
        val later = sampleWorldUi(session, ar, ui.visibleEntities + compass.visibleEntities, ui.leaderEntity, 10_000)
        var passed = 0
        for (name in expectedWorldUi) {
            val first = initial[name]
            val second = later[name]
            val drift = if (first != null && second != null) (second - first).length else null
            val ok = drift != null && drift <= WORLD_UI_TOLERANCE_METERS
            if (ok) passed++
            Log.i(WORLD_UI_TAG, "item=$name driftMeters=$drift ${if (ok) "PASS" else "FAIL"}")
        }
        Log.i(WORLD_UI_TAG, "position ${if (passed == expectedWorldUi.size) "PASS" else "FAIL"} " +
            "pass=$passed total=${expectedWorldUi.size} toleranceMeters=$WORLD_UI_TOLERANCE_METERS")
        delay(5_000)
        Log.i(WORLD_UI_TAG, "probe END")
    } finally {
        ar.close()
    }
}

private val expectedWorldUi = listOf("console", "card", "leader") + CompassMark.all.map(CompassMark::label)

// Head-relative measurement follows aura-walk-info/diagnostics/HudPlacementCheck.kt.
private fun sampleWorldUi(
    session: Session, ar: ArSession, entities: Map<String, Entity>, leader: Entity?, millis: Int,
): Map<String, Vector3> {
    val head = ar.latestTrackedHead()
    val position = head?.perceptionPosition
    val rotation = head?.perceptionRotation
    val scene = session.scene
    val eye = if (position != null && rotation != null) {
        scene.perceptionSpace.transformPoseTo(Pose(position, rotation), scene.activitySpace)
    } else null
    Log.i(WORLD_UI_TAG, "sampleMillis=$millis headActivityPosition=${eye?.translation} headActivityRotation=${eye?.rotation}")
    val eyeInverse = eye?.inverse
    val positions = entities.filterKeys { it != "leader" }.mapValues { (name, entity) ->
        val pose = entity.getPose(Space.ACTIVITY)
        val angles = formatViewAngles(eyeInverse?.transformPoint(pose.translation))
        Log.i(WORLD_UI_TAG, "sampleMillis=$millis item=$name activityPosition=${pose.translation} $angles")
        pose.translation
    }
    val leaderStart = sampleLeader(leader, eyeInverse, millis)
    if (eye == null) return emptyMap()
    return if (leaderStart != null) positions + ("leader" to leaderStart) else positions
}

private fun sampleLeader(entity: Entity?, eyeInverse: Pose?, millis: Int): Vector3? {
    val enabled = entity?.isEnabled(includeParents = true) == true
    val alpha = entity?.getAlpha(Space.ACTIVITY)
    val status = "sampleMillis=$millis item=leader enabled=$enabled alpha=$alpha"
    if (entity == null || !enabled || eyeInverse == null) {
        Log.i(WORLD_UI_TAG, "$status start{${formatViewAngles(null)}} end{${formatViewAngles(null)}} " +
            "widthDegrees=unavailable lengthDegrees=unavailable SKIP")
        return null
    }
    val pose = entity.getPose(Space.ACTIVITY)
    val scale = entity.getNonUniformScale(Space.ACTIVITY)
    val viewPose = eyeInverse.compose(pose)
    val start = viewPose.translation
    val end = viewPose.transformPoint(Vector3(scale.x, 0f, 0f))
    val halfWidth = ArLeaderLine.CORE_HALF_WIDTH_METERS.toFloat()
    val view = ArLeaderLine.measure(start.toVec3(), end.toVec3(),
        viewPose.transformVector(Vector3(0f, halfWidth * scale.y, 0f)).toVec3(),
        viewPose.transformVector(Vector3(0f, 0f, halfWidth * scale.z)).toVec3())
    val angles = String.format(Locale.ROOT, "widthDegrees=%.3f lengthDegrees=%.3f", view.widthDegrees, view.lengthDegrees)
    val ok = alpha != null && alpha > 0f && view.widthDegrees >= ArLeaderLine.MIN_WIDTH_DEGREES &&
        view.lengthDegrees >= ArLeaderLine.EXTENDED_LENGTH_DEGREES
    Log.i(WORLD_UI_TAG, "$status start{${formatViewAngles(start)}} end{${formatViewAngles(end)}} " +
        "activityPosition=${pose.translation} $angles ${if (ok) "PASS" else "FAIL"}")
    return pose.translation
}

private fun formatViewAngles(point: Vector3?): String {
    if (point == null) return "yaw=unavailable pitch=unavailable distance=unavailable"
    val direction = modeViewAngles(point)
    return String.format(Locale.ROOT, "yaw=%.2f pitch=%.2f distance=%.3f", direction.yaw, direction.pitch, direction.distance)
}
