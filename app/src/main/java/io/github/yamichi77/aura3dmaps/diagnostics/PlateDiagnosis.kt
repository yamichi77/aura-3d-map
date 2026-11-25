package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import android.view.View
import androidx.xr.runtime.Session
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.input.INPUT_TAG
import io.github.yamichi77.aura3dmaps.diorama.input.PlatePitch
import io.github.yamichi77.aura3dmaps.diorama.input.TableGestures
import io.github.yamichi77.aura3dmaps.diorama.input.TablePlate
import io.github.yamichi77.aura3dmaps.diorama.scene.TablePlacement
import io.github.yamichi77.aura3dmaps.heading.HeadPose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

internal suspend fun runPlateDiagnosis(session: Session, owners: View, headPoses: StateFlow<HeadPose?>) {
    val root = Entity.create(session, "Plate diagnosis", parent = session.scene.activitySpace)
    val placement = TablePlacement(session, root, headPoses)
    var plate: TablePlate? = null
    try {
        placement.recenter()
        val counts = GestureCounts()
        plate = TablePlate(session, root, owners, PlatePitch.FLAT,
            eye = { Vec3(0.0, 0.50, 0.95) }, gestures = counts, diagnostic = true)
        for (pitch in PlatePitch.entries) {
            counts.reset()
            plate.setPitch(pitch)
            plate.show(true)
            Log.i(INPUT_TAG, "platetest plate=$pitch windowSeconds=15 BEGIN 今から15秒、面をタップ・ドラッグ・長押ししてください")
            delay(15_000)
            plate.show(false)
            Log.i(INPUT_TAG, "platetest plate=$pitch taps=${counts.taps} drags=${counts.drags} longPresses=${counts.holds} " +
                if (counts.taps > 0 && counts.drags > 0 && counts.holds > 0) "PASS" else "FAIL")
            // Let the first gesture scope cancel before re-enabling the surface.
            if (pitch == PlatePitch.FLAT) delay(100)
        }
        Log.i(INPUT_TAG, "platetest done pitches=${PlatePitch.entries.size}")
    } finally {
        plate?.dispose()
        placement.dispose()
    }
}

private class GestureCounts : TableGestures {
    var taps = 0
    var drags = 0
    var holds = 0
    private var moving = false

    fun reset() {
        taps = 0
        drags = 0
        holds = 0
        moving = false
    }

    override fun begin(surface: Vec3, ground: Vec2?) = true
    override fun tap(surface: Vec3) { taps++ }
    override fun drag(displacement: Vec2) { moving = true }
    override fun hold(ground: Vec2) { holds++ }
    override fun end(commitDrag: Boolean) {
        if (moving && commitDrag) drags++
        moving = false
    }
}
