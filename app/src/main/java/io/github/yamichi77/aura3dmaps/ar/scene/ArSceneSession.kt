package io.github.yamichi77.aura3dmaps.ar.scene

import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.withFrameNanos
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.ArPinPlacement
import io.github.yamichi77.aura3dmaps.ar.CalibrationState
import io.github.yamichi77.aura3dmaps.ar.ArHiddenReason
import io.github.yamichi77.aura3dmaps.diagnostics.runArDiagnosis
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumTransitionMillis
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class ArSceneSession(
    session: Session,
    owners: View,
    private val app: ModeController,
    private val ar: ArSession,
) {
    private val pins = ArPinLayer(session, owners, ar.debug.useVertexColors, ar.debug.mode == "artest") { ar.choose(it) }
    private val catch = CatchMesh(session, ar, pins::selectablePlacements)
    private val flights = PinFlight(session, ar.debug.useVertexColors)
    private val suppressed = mutableMapOf<String, Any>()
    private val arrivals = mutableMapOf<String, Long>()
    private var previousMode = app.state.value.mode

    suspend fun run() = coroutineScope {
        try {
            launch { ar.run() }
            launch { catch.initialize() }
            launch { pins.animateDotMesh() }
            if (ar.debug.mode == "artest") launch { runArDiagnosis(ar, catch) { pins.hasAnchoredPanels } }
            var last = SystemClock.elapsedRealtime()
            while (true) {
                withFrameNanos {
                    val now = SystemClock.elapsedRealtime()
                    val state = app.state.value
                    val arMode = state.mode == AppMode.AR
                    val show = ar.presentation.value
                    val hud = ar.hud.value
                    if (state.hiddenForSpeed) {
                        arrivals.clear()
                        suppressed.clear()
                    }
                    arrivals.values.removeAll { now - it >= QuantumTransitionMillis }
                    val head = ar.latestTrackedHead()?.let { sample ->
                        val position = sample.perceptionPosition
                        val rotation = sample.perceptionRotation
                        if (position != null && rotation != null) Pose(position, rotation) else null
                    }
                    catch.update(head, arMode && !state.hiddenForSpeed && !hud.consentPending)
                    val direct = !arMode || (!hud.consentPending &&
                        hud.calibration !is CalibrationState.Aiming && hud.calibration !is CalibrationState.Rotating)
                    val pending = app.holoController?.pendingRealSpacePins
                    pending?.values?.removeAll { now - it >= 3_000 || state.hiddenForSpeed }
                    val hidden = if (arMode || pending.isNullOrEmpty()) suppressed.keys else suppressed.keys + pending.keys
                    pins.frame(show, hidden, arrivals, direct, state.motion, now, now - last)
                    last = now
                }
            }
        } finally {
            pins.dispose()
            catch.dispose()
            flights.dispose()
        }
    }

    /** Called at the beginning of the table's hide, or after placing the destination table. */
    suspend fun modeChanged(mode: AppMode, tableHeads: Map<String, Vec3>, beginTableHide: () -> Unit) {
        val changed = previousMode != mode
        previousMode = mode
        if (!changed || tableHeads.isEmpty() || !canFly(mode)) {
            beginTableHide()
            return
        }
        var started = false
        fun begin() {
            if (!started && mode == ar.currentMode) {
                started = true
                beginTableHide()
            }
        }
        val token = Any()
        val ids = if (mode == AppMode.AR) tableHeads.keys else
            ar.latestAr.value?.pins?.visible.orEmpty().map(ArPinPlacement::id).filter { it in tableHeads }
        ids.forEach { suppressed[it] = token }
        try {
            val frame = if (mode == AppMode.HOLO) ar.latestAr.value else withTimeoutOrNull(1_000) {
                ar.projection.filterNotNull().first { it.input.mode == AppMode.AR }
            }
            val paths = frame?.pins?.visible.orEmpty().mapNotNull { pin ->
                val table = tableHeads[pin.id] ?: return@mapNotNull null
                val scale = (pin.headSizeMeters / 0.018).coerceAtLeast(1.0)
                val path = if (mode == AppMode.AR) FlightPath(table, pin.position, PinFlightKind.MODE, 1.0, scale)
                    else FlightPath(pin.position, table, PinFlightKind.MODE, scale, 1.0)
                pin.id to path
            }
            val flying = paths.mapTo(hashSetOf()) { it.first }
            suppressed.entries.removeAll { (id, owner) -> owner === token && id !in flying }
            fly(mode, paths.map { it.second }, ::begin)
        } finally {
            begin()
            suppressed.entries.removeAll { it.value === token }
        }
    }

    suspend fun placed(id: String, tableHead: Vec3) {
        val mode = AppMode.HOLO
        if (!canFly(mode)) return
        val token = Any()
        suppressed[id] = token
        try {
            val landing = combine(ar.projection, app.state, ar.hud) { frame, state, hud ->
                val cancelled = state.mode != mode || state.hiddenForSpeed || !hud.hasNorth
                val pin = frame?.takeIf { it.input.mode == mode }?.pins?.visible?.firstOrNull { it.id == id }
                cancelled to pin
            }.first { (cancelled, pin) -> cancelled || pin != null }
            if (landing.first) return
            val target = landing.second ?: return
            val scale = (target.headSizeMeters * (0.35 / 2.2) / 0.022).coerceAtLeast(0.35)
            if (fly(mode, listOf(FlightPath(tableHead, target.position, PinFlightKind.PLACED, 0.35, scale)))) {
                arrivals[id] = SystemClock.elapsedRealtime()
            }
        } finally {
            if (suppressed[id] === token) suppressed.remove(id)
        }
    }

    private fun canFly(mode: AppMode) = !ar.fast && mode == ar.currentMode && ar.hud.value.hasNorth &&
        ar.presentation.value.visuals.hiddenReason != ArHiddenReason.TRACKING_LOST

    private suspend fun fly(mode: AppMode, paths: List<FlightPath>, begin: () -> Unit = {}): Boolean {
        if (paths.isEmpty()) return false
        val layers = mutableListOf<io.github.yamichi77.aura3dmaps.diorama.scene.MeshLayerEntity>()
        try {
            for (path in paths) {
                if (!canFly(mode)) return false
                layers += flights.prepare(path)
                if (paths.size > 1) withFrameNanos { }
            }
            var start = 0L
            while (canFly(mode)) {
                var done = false
                withFrameNanos { now ->
                    if (!canFly(mode)) return@withFrameNanos
                    if (start == 0L) {
                        start = now
                        begin()
                    }
                    val elapsed = (now - start) / 1_000_000L
                    for ((index, path) in paths.withIndex()) {
                        val sample = path.sample(elapsed)
                        flights.update(layers[index], path, sample, app.state.value.motion == MotionState.WALKING)
                        done = sample.done
                    }
                }
                if (done) return true
            }
            return false
        } finally {
            layers.forEach { it.dispose() }
        }
    }
}
