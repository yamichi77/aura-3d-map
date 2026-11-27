package io.github.yamichi77.aura3dmaps.ar.scene

import android.util.Log
import android.view.View
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.xr.arcore.Anchor
import androidx.xr.arcore.AnchorCreateSuccess
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.AnchorSpace
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.ar.ArHiddenReason
import io.github.yamichi77.aura3dmaps.ar.ArPinPlacement
import io.github.yamichi77.aura3dmaps.ar.ArSafety
import io.github.yamichi77.aura3dmaps.ar.ArPinVisual
import io.github.yamichi77.aura3dmaps.ar.ArPresentation
import io.github.yamichi77.aura3dmaps.ar.PinDeclutter
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.data.pins.isShownIn
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.scene.yawPose
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanel
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanelDensity
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumTransitionMillis
import kotlin.math.atan2
import kotlin.math.min

internal class ArPinLayer(
    private val session: Session,
    private val owners: View,
    private val diagnose: Boolean,
    private val onSelect: (String) -> Unit,
) {
    private val scene = session.scene
    private val root = Entity.create(session, "AR world pins", parent = scene.activitySpace).apply { setEnabled(false) }
    private val slots = mutableListOf<Slot>()
    private var anchor: Anchor? = null
    private var anchorSpace: AnchorSpace? = null
    private var anchorStarted = 0L
    private var nextAnchorAttempt = 0L
    private var anchorLogged = false
    private var enabled = false
    val hasAnchoredPanels get() = enabled && slots.any { it.visual.value != null }
    private var lastBillboardMillis = Long.MIN_VALUE

    fun selectablePlacements(): List<ArPinPlacement> =
        if (enabled) slots.mapNotNull(Slot::selectablePlacement) else emptyList()

    private fun warmSlot(): Slot? {
        if (slots.size >= PinDeclutter.MAX_VISIBLE) return null
        val started = System.nanoTime()
        return Slot(slots.size).also {
            slots += it
            logTiming("panelCreate", started, "slot=${slots.size}")
        }
    }

    private fun logTiming(stage: String, started: Long, fields: String) {
        if (diagnose) Log.i("Aura3dAr", "timing stage=$stage elapsedMs=${(System.nanoTime() - started) / 1_000_000.0} $fields")
    }

    // Ported from aura-walk-info/spatial/SpatialMarks.kt. A single eye-position anchor owns the pool.
    private fun prepareAnchor(head: Pose?, now: Long): Boolean {
        val existing = anchorSpace
        if (existing != null) {
            val poised = existing.state == AnchorSpace.State.ANCHORED &&
                anchor?.state?.value?.trackingState == TrackingState.TRACKING
            if (poised) {
                if (!anchorLogged) {
                    Log.i("Aura3dAr", "anchor PASS tracked=1")
                    anchorLogged = true
                }
                return true
            }
            if (existing.state == AnchorSpace.State.ERROR || now - anchorStarted >= 1_000L) {
                resetAnchor()
                Log.w("Aura3dAr", "anchor FAIL tracked=0")
            }
        }
        if (anchor == null && head != null && now >= nextAnchorAttempt) {
            nextAnchorAttempt = now + 1_000L
            var created: Anchor? = null
            try {
                created = (Anchor.create(session, Pose(head.translation)) as? AnchorCreateSuccess)?.anchor
                if (created != null) {
                    val space = AnchorSpace.create(session, created)
                    anchor = created
                    anchorSpace = space
                    root.parent = space
                    root.setPose(Pose.Identity)
                    anchorStarted = now
                } else Log.w("Aura3dAr", "anchor FAIL create=0")
            } catch (error: RuntimeException) {
                if (anchor != null) resetAnchor() else created?.detach()
                Log.w("Aura3dAr", "anchor FAIL type=${error.javaClass.simpleName}")
            }
        }
        return false
    }

    private fun resetAnchor() {
        root.parent = scene.activitySpace
        anchorSpace?.dispose()
        anchor?.detach()
        anchor = null
        anchorSpace = null
        anchorLogged = false
    }

    fun frame(
        presentation: ArPresentation,
        suppressed: Set<String>,
        quantumArrivals: Map<String, Long>,
        directInput: Boolean,
        motion: MotionState,
        groups: Set<PinDisplayGroup>,
        now: Long,
        deltaMillis: Long,
    ) {
        val visible = motion != MotionState.FAST && presentation.visuals.hiddenReason != ArHiddenReason.TRACKING_LOST &&
            prepareAnchor(presentation.headPose.takeIf { presentation.visuals.hiddenReason == null }, now)
        if (enabled != visible) {
            enabled = visible
            root.setEnabled(visible)
        }
        if (!visible) {
            slots.forEach(Slot::hide)
            warmSlot()
            return
        }
        val parent = checkNotNull(anchorSpace)

        val updatePose = lastBillboardMillis == Long.MIN_VALUE || now - lastBillboardMillis >= 33
        if (updatePose) lastBillboardMillis = now
        fun shouldShow(pin: ArPinPlacement) = pin.id !in suppressed && pin.poi.isShownIn(groups) &&
            pin.clusterMembers.all { it.poi.isShownIn(groups) }
        val wanted = presentation.visuals.visible.filter { shouldShow(it.placement) }
        val byId = wanted.associateBy { it.placement.id }
        val reserved = slots.mapNotNullTo(mutableSetOf()) { it.visual.value?.placement?.id }
        for (slot in slots) {
            val current = slot.visual.value ?: continue
            val id = current.placement.id
            val target = byId[id]
            if (!shouldShow(current.placement)) slot.hide()
            else if (target != null) slot.update(target, presentation.eye, parent, directInput, quantumArrivals[id], updatePose, now, deltaMillis)
            else {
                val relative = current.placement.position - presentation.eye
                val dimmed = (motion == MotionState.WALKING && ArSafety.inWalkingCenter(relative, presentation.headYawDegrees)) ||
                    (id != presentation.cardPinId && ArSafety.nearCardPin(relative, presentation.cardBearingDegrees))
                slot.fadeOut(deltaMillis, dimmed)
            }
        }
        // Reuse the other slots as-is. Creating a panel or binding a new label touches XR on main.
        val next = wanted.firstOrNull { it.placement.id !in reserved }
        if (next == null) {
            warmSlot()
        } else {
            val slot = slots.firstOrNull { it.visual.value == null } ?: warmSlot()
            if (slot != null) {
                val started = System.nanoTime()
                val id = next.placement.id
                slot.update(next, presentation.eye, parent, directInput, quantumArrivals[id], true, now, deltaMillis)
                logTiming("panelAssign", started, "id=$id")
            }
        }

    }

    fun dispose() {
        slots.forEach { it.panel.dispose() }
        root.dispose()
        anchorSpace?.dispose()
        anchor?.detach()
    }

    private inner class Slot(index: Int) {
        val visual = mutableStateOf<ArPinVisual?>(null)
        var selectablePlacement: ArPinPlacement? = null
            private set
        private val clickable = mutableStateOf(false)
        private val reveal = mutableFloatStateOf(1f)
        val panel = TablePanel(session, root, "AR pin $index", 1f, 1f, Pose.Identity, owners, IntSize2d(384, 240)) {
            val value = visual.value
            if (value != null) TablePanelDensity(250) {
                PinBillboardPanel(value, clickable.value, { onSelect(value.placement.id) }, reveal)
            }
        }
        private var fade = 0f
        private val nominalWidth = panel.entity.size.width
        private var scale = 0f

        fun update(pin: ArPinVisual, eye: Vec3, parent: AnchorSpace, directInput: Boolean, arrival: Long?,
                   updatePose: Boolean, now: Long, delta: Long) {
            val first = visual.value == null
            visual.value = pin
            selectablePlacement = pin.placement
            clickable.value = directInput
            reveal.floatValue = arrival?.let { ((now - it) / QuantumTransitionMillis.toFloat()).coerceIn(0f, 1f) } ?: 1f
            if (updatePose || first) {
                val point = pin.placement.position
                val yaw = Math.toDegrees(atan2(eye.x - point.x, eye.z - point.z))
                val size = pin.placement.headSizeMeters.coerceAtLeast(0.001)
                val pose = yawPose(yaw, point)
                val centerShift = Vector3(
                    ((BILLBOARD_WIDTH_HEADS / 2 - BILLBOARD_HEAD_X) * size).toFloat(),
                    ((BILLBOARD_HEAD_Y - BILLBOARD_HEIGHT_HEADS / 2) * size).toFloat(), 0f,
                )
                val centered = Pose(pose.translation + pose.transformVector(centerShift), pose.rotation)
                val value = (size * BILLBOARD_WIDTH_HEADS / nominalWidth).toFloat()
                if (scale != value) {
                    scale = value
                    panel.entity.setScale(scale)
                }
                panel.entity.setPose(scene.perceptionSpace.transformPoseTo(centered, parent))
            }
            fade = if (arrival != null) 1f else min(1f, fade + delta / 300f)
            panel.entity.setAlpha(fade * pin.opacity)
            if (first) panel.entity.setEnabled(true)
        }

        fun fadeOut(delta: Long, dimmed: Boolean) {
            selectablePlacement = null
            clickable.value = false
            val pin = visual.value ?: return
            if (dimmed && pin.showLabel) visual.value = pin.copy(showLabel = false)
            fade = (fade - delta / 300f).coerceAtLeast(0f)
            val opacity = if (dimmed) 0.30f else pin.opacity
            panel.entity.setAlpha(fade * opacity)
            if (fade <= 0) hide()
        }

        fun hide() {
            if (visual.value != null) panel.entity.setEnabled(false)
            visual.value = null
            selectablePlacement = null
            fade = 0f
            clickable.value = false
        }
    }
}
