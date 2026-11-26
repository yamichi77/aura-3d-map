package io.github.yamichi77.aura3dmaps.ar.scene

import android.util.Log
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.InputEvent
import androidx.xr.scenecore.InteractableComponent
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.ar.ArPinPlacement
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.CalibrationState
import io.github.yamichi77.aura3dmaps.ar.pickFromHandRay
import io.github.yamichi77.aura3dmaps.diorama.geometry.Rgba
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.geometry.mesh
import io.github.yamichi77.aura3dmaps.diorama.input.PinGesture
import io.github.yamichi77.aura3dmaps.diorama.scene.MeshLayerEntity
import io.github.yamichi77.aura3dmaps.diorama.scene.pack
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3

internal class CatchMesh(
    private val session: Session,
    private val ar: ArSession,
    private val selectablePins: () -> List<ArPinPlacement>,
) {
    private val scene = session.scene
    private val layer = MeshLayerEntity(session, scene.activitySpace)
    private val pointers = mutableMapOf<Pair<InputEvent.Source, InputEvent.Pointer>, Press>()
    private var rotating = false
    var pinchCount = 0
        private set
    var lastSelected: String? = null
        private set

    suspend fun initialize() {
        // 5 m × 3.5 m at 3 m gives margin around the 61° × 41° display.
        val halfWidth = WIDTH_METERS / 2
        val halfHeight = 1.75
        val clear = Rgba(0f, 0f, 0f, 0f)
        val geometry = mesh {
            val a = Vec3(-halfWidth, -halfHeight, 0.0)
            val b = Vec3(halfWidth, -halfHeight, 0.0)
            val c = Vec3(halfWidth, halfHeight, 0.0)
            val d = Vec3(-halfWidth, halfHeight, 0.0)
            quad(a, b, c, d, clear)
        }
        layer.replace(geometry.pack(false))
        val target = checkNotNull(layer.entity)
        target.setEnabled(false)
        val attached = target.addComponent(InteractableComponent.create(session, ::onEvent))
        if (!attached || ar.debug.mode == "artest") {
            Log.i("Aura3dAr", "catch configured distance=$DISTANCE_METERS mesh=true attached=$attached")
        }
    }

    fun update(head: Pose?, enabled: Boolean) {
        val target = layer.entity ?: return
        val rotate = ar.ui.value.calibration is CalibrationState.Rotating
        val active = head != null && enabled
        if (!active || rotate != rotating) pointers.clear()
        rotating = rotate
        if (head != null && active) {
            val pose = Pose(head.translation + head.transformVector(Vector3(0f, 0f, -DISTANCE_METERS)), head.rotation)
            target.setPose(scene.perceptionSpace.transformPoseTo(pose, scene.activitySpace))
        }
        if (target.isEnabled(includeParents = false) != active) target.setEnabled(active)
    }

    private fun onEvent(event: InputEvent) {
        val target = layer.entity ?: return
        if (!target.isEnabled() || ar.latestTrackedHead() == null) return
        val key = event.source to event.pointerType
        val hit = event.hitInfoList.firstOrNull()?.takeIf { it.inputEntity == target }?.hitPosition
        val localX = if (rotating && hit != null) {
            scene.activitySpace.transformPoseTo(Pose(hit), target).translation.x
        } else null
        var pinched = false
        when (event.action) {
            InputEvent.Action.DOWN -> pointers[key] = Press().apply {
                gesture.down(event.timestamp, hit?.toVec3())
                dragX = localX
            }
            InputEvent.Action.MOVE -> pointers[key]?.let { press ->
                if (rotating) {
                    val previous = press.dragX
                    if (previous != null && localX != null) ar.dragRotation((localX - previous) / WIDTH_METERS)
                    press.dragX = localX
                } else press.gesture.move(hit?.toVec3())
            }
            InputEvent.Action.UP -> {
                val press = pointers.remove(key)
                pinched = !rotating && press?.gesture?.up(event.timestamp, hit?.toVec3()) == true
            }
            InputEvent.Action.CANCEL -> pointers.remove(key)
            else -> Unit
        }
        if (pinched || BuildConfig.DEBUG) {
            // InputEvent rays are in ActivitySpace; pin positions are in perception space.
            val space = scene.activitySpace.transformPoseTo(Pose.Identity, scene.perceptionSpace)
            val origin = (space.translation + space.transformVector(event.origin)).toVec3()
            val direction = space.transformVector(event.direction).toVec3()
            val pick = pickFromHandRay(selectablePins(), origin, direction, ar.presentation.value.lockedPinId)
            if (pinched) {
                val id = pick.pinId
                lastSelected = if (ar.catchPinch(id, direction)) id else null
                pinchCount++
            }
            if (BuildConfig.DEBUG) {
                Log.i("Aura3dAr", "catch action=${event.action} angleToNearest=${pick.angleToNearest} " +
                    "selected=${lastSelected.takeIf { pinched }} pinch=$pinched")
            }
        }
    }

    fun dispose() = layer.dispose()

    private class Press(val gesture: PinGesture = PinGesture(), var dragX: Float? = null)

    companion object {
        const val DISTANCE_METERS = 3f
        private const val WIDTH_METERS = 5.0
    }
}
