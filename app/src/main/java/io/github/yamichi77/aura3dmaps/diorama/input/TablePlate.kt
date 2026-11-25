package io.github.yamichi77.aura3dmaps.diorama.input

import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.scene.toVector3
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanel
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette

internal const val INPUT_TAG = "Aura3dInput"

internal interface TableGestures {
    fun begin(surface: Vec3, ground: Vec2?): Boolean
    fun tap(surface: Vec3)
    fun drag(displacement: Vec2)
    fun hold(ground: Vec2)
    fun end(commitDrag: Boolean)
}

internal class TablePlate(
    session: Session,
    parent: Entity,
    owners: View,
    initialPitch: PlatePitch,
    private val eye: () -> Vec3?,
    private val gestures: TableGestures,
    private val diagnostic: Boolean = false,
) {
    private val pitch = mutableStateOf(initialPitch)
    private val enabled = mutableStateOf(false)
    private val panel = TablePanel(session, parent, "TablePlate", PlatePitch.SIZE.toFloat(),
        PlatePitch.SIZE.toFloat(), initialPitch.pose(), owners) {
        val orientation = pitch.value
        val input = if (enabled.value) Modifier.pointerInput(orientation) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                fun surface(x: Float, y: Float) =
                    orientation.surface(Vec2(x.toDouble(), y.toDouble()), size.width, size.height)

                val gestureEye = eye()
                val start = surface(down.position.x, down.position.y)
                val startGround = orientation.ground(start, gestureEye)
                val mayMove = gestures.begin(start, startGround)
                val state = PlateGestureState(down.uptimeMillis)
                var committed = false
                var dragLogged = false
                var holdLogged = false
                fun hold(x: Float, y: Float) {
                    if (holdLogged) return
                    holdLogged = true
                    log(orientation, "LONG_PRESS", x, y)
                    if (mayMove && startGround != null) gestures.hold(startGround)
                }
                // Log delivered Compose events, as in aura-walk-info/ui/hud/HudClick.kt.
                log(orientation, "DOWN", down.position.x, down.position.y)
                try {
                    while (true) {
                        val event = if (state.gesture == PlateGesture.PRESS) {
                            val remaining = down.uptimeMillis + PlateGestureState.HOLD_MILLIS -
                                SystemClock.uptimeMillis()
                            if (remaining <= 0L) null else withTimeoutOrNull(remaining) { awaitPointerEvent() }
                        } else awaitPointerEvent()
                        if (event == null) {
                            state.update(down.uptimeMillis + PlateGestureState.HOLD_MILLIS, 0.0)
                            hold(down.position.x, down.position.y)
                            continue
                        }
                        val pointer = event.changes.singleOrNull { it.id == down.id } ?: break
                        if (pointer.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        val point = surface(pointer.position.x, pointer.position.y)
                        val ground = orientation.ground(point, gestureEye)
                        val kind = state.update(pointer.uptimeMillis, (point - start).length())
                        pointer.consume()
                        when (kind) {
                            PlateGesture.DRAG -> {
                                if (!dragLogged) {
                                    log(orientation, "DRAG_START", pointer.position.x, pointer.position.y)
                                    dragLogged = true
                                }
                                if (diagnostic) log(orientation, "DRAG_MOVE", pointer.position.x, pointer.position.y)
                                if (mayMove && startGround != null && ground != null) gestures.drag(ground - startGround)
                            }
                            PlateGesture.HOLD -> hold(pointer.position.x, pointer.position.y)
                            PlateGesture.PRESS -> if (!pointer.pressed) {
                                log(orientation, "TAP", pointer.position.x, pointer.position.y)
                                gestures.tap(point)
                            }
                        }
                        if (!pointer.pressed) {
                            if (dragLogged) log(orientation, "DRAG_END", pointer.position.x, pointer.position.y)
                            committed = true
                            break
                        }
                    }
                } finally {
                    gestures.end(committed)
                }
            }
        } else Modifier
        val outline = if (diagnostic) Modifier.border(1.dp, HoloPalette.cyan) else Modifier
        Box(Modifier.fillMaxSize().then(input).then(outline), contentAlignment = Alignment.Center) {
            if (diagnostic) Text(orientation.name, color = HoloPalette.core)
        }
    }

    fun show(show: Boolean) {
        if (enabled.value == show) return
        enabled.value = show
        panel.entity.setEnabled(show)
    }

    fun setPitch(orientation: PlatePitch) {
        pitch.value = orientation
        panel.entity.setPose(orientation.pose())
    }

    fun dispose() = panel.dispose()

    private fun PlatePitch.pose() = Pose(center.toVector3(),
        Quaternion.fromAxisAngle(Vector3.Right, (riseDegrees - 90.0).toFloat()))

    private fun log(orientation: PlatePitch, kind: String, x: Float, y: Float) {
        if (BuildConfig.DEBUG) Log.i(INPUT_TAG, "plate=$orientation event=$kind xPx=$x yPx=$y")
    }
}
