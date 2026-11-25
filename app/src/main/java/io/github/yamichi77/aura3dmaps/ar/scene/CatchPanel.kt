package io.github.yamichi77.aura3dmaps.ar.scene

import android.util.Log
import android.view.View
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.CalibrationState
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanel
import io.github.yamichi77.aura3dmaps.ui.hud.hudClick
import kotlin.math.tan

internal class CatchPanel(session: Session, owners: View, private val ar: ArSession) {
    private val scene = session.scene
    private val distance = ar.debug.catchDistance
    private val rotating = mutableStateOf(false)
    private val panel = TablePanel(session, scene.activitySpace, "AR catch", 1f, 1f, Pose.Identity,
        owners, IntSize2d(640, 400)) {
        val input = if (rotating.value) Modifier.pointerInput(Unit) {
            detectHorizontalDragGestures { change, dx ->
                change.consume()
                if (size.width > 0) ar.dragRotation(dx.toDouble() / size.width)
            }
        } else Modifier.hudClick("ar_catch") {
            ar.catchPinch()
        }
        Box(Modifier.fillMaxSize().then(input))
    }

    init {
        // Keep 640 × 400 pixels while scaling the physical hit plane to cover the field of view.
        val size = panel.entity.size
        panel.entity.setScale(Vector3(
            (2 * distance * tan(Math.toRadians(30.5))).toFloat() / size.width,
            (2 * distance * tan(Math.toRadians(20.5))).toFloat() / size.height,
            1f,
        ))
        if (ar.debug.mode == "artest") Log.i("Aura3dAr", "catch configured distance=$distance pixels=640x400")
    }

    fun update(head: Pose?, enabled: Boolean) {
        rotating.value = ar.hud.value.calibration is CalibrationState.Rotating
        if (head != null && enabled) {
            val pose = Pose(head.translation + head.transformVector(Vector3(0f, 0f, -distance)), head.rotation)
            panel.entity.setPose(scene.perceptionSpace.transformPoseTo(pose, scene.activitySpace))
        }
        val visible = head != null && enabled
        if (panel.entity.isEnabled(includeParents = false) != visible) panel.entity.setEnabled(visible)
    }

    fun dispose() = panel.dispose()
}
