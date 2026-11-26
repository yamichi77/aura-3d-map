package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.CalibrationCandidate
import io.github.yamichi77.aura3dmaps.ar.CalibrationState
import io.github.yamichi77.aura3dmaps.ar.CompassMark
import io.github.yamichi77.aura3dmaps.ar.scene.ArWorldUi
import io.github.yamichi77.aura3dmaps.ar.scene.CompassMarkLayer
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal const val WORLD_UI_TAG = "Aura3dWorldUi"
internal const val WORLD_UI_TOLERANCE_METERS = 0.01f

internal suspend fun runWorldUiProbe(
    session: Session, ar: ArSession, ui: ArWorldUi, compass: CompassMarkLayer,
) {
    try {
        val ready = withTimeoutOrNull(30_000) {
            var selected = false
            var entities = emptyMap<String, Entity>()
            while (!entities.keys.containsAll(expectedWorldUi)) {
                val landmark = ar.projection.value?.placements?.firstOrNull { it.id == DemoDataset.TOKYO_SKYTREE_ID }
                if (!selected && landmark != null && "console" in ui.visibleEntities && ar.selectArPin(landmark)) {
                    selected = true
                    ui.probeCalibration = CalibrationState.Aiming(
                        CalibrationCandidate(landmark.poi, landmark.bearingDegrees, landmark.trueDistanceMeters),
                    )
                }
                if (selected) entities = ui.visibleEntities + compass.visibleEntities
                delay(33)
            }
            entities
        }
        if (ready == null) {
            Log.w(WORLD_UI_TAG, "probe FAIL placement unavailable shown=${ui.visibleEntities.keys + compass.visibleEntities.keys}")
            return
        }

        Log.i(WORLD_UI_TAG, "probe BEGIN durationMillis=15000 t=0/10000 頭を少し動かしてください")
        val initial = sampleWorldUi(session, ar, ready, 0)
        delay(10_000)
        val later = sampleWorldUi(session, ar, ui.visibleEntities + compass.visibleEntities, 10_000)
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
        ui.probeCalibration = null
        ar.close()
    }
}

private val expectedWorldUi = listOf("console", "card", "calibration") + CompassMark.all.map(CompassMark::label)

// Head-relative measurement follows aura-walk-info/diagnostics/HudPlacementCheck.kt.
private fun sampleWorldUi(session: Session, ar: ArSession, entities: Map<String, Entity>, millis: Int)
    : Map<String, Vector3> {
    val head = ar.latestTrackedHead()
    val position = head?.perceptionPosition
    val rotation = head?.perceptionRotation
    val scene = session.scene
    val eye = if (position != null && rotation != null) {
        scene.perceptionSpace.transformPoseTo(Pose(position, rotation), scene.activitySpace)
    } else null
    Log.i(WORLD_UI_TAG, "sampleMillis=$millis headActivityPosition=${eye?.translation} headActivityRotation=${eye?.rotation}")
    val positions = entities.mapValues { (name, entity) ->
        val pose = entity.getPose(Space.ACTIVITY)
        val center = eye?.inverse?.compose(pose)?.translation
        val angles = if (center == null) "yaw=unavailable pitch=unavailable distance=unavailable" else String.format(
            Locale.ROOT, "yaw=%.2f pitch=%.2f distance=%.3f",
            Math.toDegrees(atan2(center.x, -center.z).toDouble()),
            Math.toDegrees(atan2(center.y, hypot(center.x, center.z)).toDouble()),
            center.length,
        )
        Log.i(WORLD_UI_TAG, "sampleMillis=$millis item=$name activityPosition=${pose.translation} $angles")
        pose.translation
    }
    return if (eye == null) emptyMap() else positions
}
