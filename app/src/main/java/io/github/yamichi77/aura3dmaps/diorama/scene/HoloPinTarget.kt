package io.github.yamichi77.aura3dmaps.diorama.scene

import android.util.Log
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.InputEvent
import androidx.xr.scenecore.InteractableComponent
import androidx.xr.scenecore.MeshEntity
import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.input.INPUT_TAG
import io.github.yamichi77.aura3dmaps.diorama.input.PinGesture

internal class HoloPinTarget(
    session: Session,
    private val poi: Poi,
    private val target: MeshEntity,
    private val highlight: MeshEntity,
    private val onPick: (Poi) -> Unit,
) {
    private val pointers = mutableMapOf<Pair<InputEvent.Source, InputEvent.Pointer>, PinGesture>()
    val hovered get() = pointers.values.any(PinGesture::hovered)

    init {
        highlight.setScale(PinGesture.HOVER_SCALE)
        highlight.setEnabled(false)
        target.setEnabled(false)
        val attached = target.addComponent(InteractableComponent.create(session, ::onEvent))
        if (!attached) Log.w(INPUT_TAG, "pin=${poi.id} action=ATTACH FAIL")
    }

    fun update(enabled: Boolean, head: Vec3, spin: Double) {
        if (target.isEnabled(includeParents = false) != enabled) {
            target.setEnabled(enabled)
            if (!enabled) pointers.clear()
        }
        if (enabled) target.setPose(Pose(head.toVector3()))
        val showHover = enabled && hovered
        if (highlight.isEnabled(includeParents = false) != showHover) highlight.setEnabled(showHover)
        if (showHover) highlight.setPose(yawPose(spin, head))
    }

    private fun onEvent(event: InputEvent) {
        if (BuildConfig.DEBUG) Log.i(INPUT_TAG, "pin=${poi.id} action=${event.action}")
        if (target.isDisposed || !target.isEnabled()) return
        val key = event.source to event.pointerType
        val gesture = pointers.getOrPut(key, ::PinGesture)
        // SceneCore orders the ray's hits by depth and retains the first target during a press.
        val hit = event.hitInfoList.firstOrNull()?.takeIf { it.inputEntity == target }?.hitPosition?.toVec3()
        when (event.action) {
            InputEvent.Action.HOVER_ENTER -> gesture.hover(hit != null)
            InputEvent.Action.HOVER_EXIT -> gesture.hover(false)
            InputEvent.Action.DOWN -> gesture.down(event.timestamp, hit)
            InputEvent.Action.MOVE -> gesture.move(hit)
            InputEvent.Action.UP -> if (gesture.up(event.timestamp, hit)) onPick(poi)
            InputEvent.Action.CANCEL -> gesture.cancel()
        }
    }
}
