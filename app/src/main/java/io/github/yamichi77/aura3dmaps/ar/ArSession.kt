package io.github.yamichi77.aura3dmaps.ar

import android.os.SystemClock
import android.util.Log
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import io.github.yamichi77.aura3dmaps.AppContainer
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.app.NorthStatus
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.diagnostics.DebugLaunchOptions

import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.heading.HeadingAxes
import io.github.yamichi77.aura3dmaps.heading.HeadTracking
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.heading.NorthSource
import io.github.yamichi77.aura3dmaps.heading.VpsFix
import io.github.yamichi77.aura3dmaps.heading.normalizeDegrees
import io.github.yamichi77.aura3dmaps.location.MotionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class ArPresentation(
    val visuals: ArSafetyResult = ArSafetyResult(ArHiddenReason.TRACKING_LOST),
    val eye: Vec3 = Vec3.ZERO,
    val headPose: Pose? = null,
    val lockedPinId: String? = null,
    val headYawDegrees: Double? = null,
)

internal data class ArHudState(
    val compass: CompassBand = CompassBand(),
    val compassColors: Map<String, ArPinColor> = emptyMap(),
    val calibration: CalibrationState = CalibrationState.Closed,
    val candidates: List<CalibrationCandidate> = emptyList(),
    val hasNorth: Boolean = false,
    val selected: Poi? = null,
    val details: PinDetails? = null,
    val realSpaceOn: Boolean = false,
    val consentPending: Boolean = false,
)

/** Per Full Space owner. Scene and Compose callbacks use the main dispatcher. */
internal class ArSession(
    private val session: Session,
    private val app: ModeController,
    private val container: AppContainer,
    val debug: DebugLaunchOptions,
) {
    private val catalog = container.pinCatalog
    private val saved get() = container.userPinRepository.pins.value
    private val enabled get() = app.holoController?.realSpace?.value.orEmpty()
    private val pipeline = container.arPipeline(debug.demoTokyo)
    private val calibration = CalibrationFlow()
    private val selection = MutableStateFlow<Poi?>(null)
    private var lastCardAction = 0L
    private var details: PinDetails? = null
    private val mutableHud = MutableStateFlow(ArHudState())
    val hud = mutableHud.asStateFlow()
    private val mutablePresentation = MutableStateFlow(ArPresentation())
    val presentation = mutablePresentation.asStateFlow()
    private val mutableProjection = MutableStateFlow<ArProjectionFrame?>(null)
    val projection = mutableProjection.asStateFlow()
    private val mutableLatestAr = MutableStateFlow<ArProjectionFrame?>(null)
    val latestAr = mutableLatestAr.asStateFlow()
    var catchPressCount = 0
        private set
    val currentMode get() = app.state.value.mode
    val fast get() = app.state.value.hiddenForSpeed
    private var request: ProjectionRequest? = null
    private var epoch = 0
    private var candidateKey: Pair<LatLng, List<Poi>>? = null
    private var candidateList = emptyList<CalibrationCandidate>()
    private var scope: CoroutineScope? = null

    suspend fun run() = coroutineScope {
        scope = this
        try {
            val position = app.state.map { it.position }.distinctUntilChanged().stateIn(this)
            val demand = app.state.map { it.mode == AppMode.AR && !it.hiddenForSpeed && it.position != null &&
                !debug.demoTokyo }.distinctUntilChanged().stateIn(this)
            launch { container.vpsTracking.run(session, position, demand) }
            launch {
                app.headPose.collect {
                    if (it == null) container.headingEstimator.reset() else container.headingEstimator.onPose(it)
                    if (it?.tracking != HeadTracking.TRACKING) refresh()
                }
            }
            launch {
                app.state.map { it.location to it.motion }.distinctUntilChanged().collect { (fix, motion) ->
                    fix?.let { container.headingEstimator.onLocation(it, motion == MotionState.WALKING) }
                    if (motion == MotionState.FAST) refresh()
                }
            }
            launch {
                app.state.map { it.mode }.distinctUntilChanged().collect { refresh() }
            }
            launch { loadAreas() }
            launch { project() }
            launch {
                selection.collectLatest { selected ->
                    details = null
                    if (selected != null && debug.mode != "artest") {
                        details = try {
                            container.pinDetailsRepository.details(selected, debug.demoTokyo)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Log.w("Aura3dAr", "details unavailable type=${error.javaClass.simpleName}")
                            placeholder(selected)
                        }
                    } else if (selected != null) details = placeholder(selected)
                }
            }
            while (true) {
                refresh()
                delay(33)
            }
        } finally {
            scope = null
            clearProjection()
            mutablePresentation.value = ArPresentation()
            mutableHud.value = ArHudState()
            close()
            calibration.cancel()
            container.headingEstimator.reset()
            container.manualAlignment.invalidate()
            app.updateNorth(NorthStatus.Unset)
        }
    }

    private suspend fun loadAreas() = coroutineScope {
        var center: LatLng? = null
        val centerFlow = MutableStateFlow<LatLng?>(null)
        val loading = MutableStateFlow(false)
        launch {
            app.state.map { it.position }.distinctUntilChanged().collect { position ->
                if (position == null || center == null || GeoMath.distanceMeters(checkNotNull(center), position) >= 250.0) {
                    center = position
                    centerFlow.value = position
                }
            }
        }
        launch {
            combine(loading, container.dataStatus, app.state.map { it.mode }.distinctUntilChanged()) {
                pending, data, mode -> mode to if (pending) DataStatus.LINK else data
            }.collect { (mode, status) ->
                if (mode == AppMode.AR) app.updateDataStatus(status)
            }
        }
        centerFlow.collectLatest { position ->
            if (position == null) {
                catalog.replaceOsmPois(emptyList())
            } else {
                loading.value = true
                try {
                    val area = container.poiAreaRepository.poisAround(position, debug.demoTokyo)
                    if (debug.mode == "artest") {
                        // Publish the complete feed so the diagnostic doesn't sample a partial tile load.
                        val pois = area.last()
                        catalog.replaceOsmPois(pois)
                        Log.i("Aura3dAr", "artest demo POIs=${pois.size}")
                    } else {
                        var latest = emptyList<Poi>()
                        area.collect { pois ->
                            latest = pois
                            if (pois.isNotEmpty()) catalog.replaceOsmPois(pois)
                        }
                        catalog.replaceOsmPois(latest)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("Aura3dAr", "POI area unavailable type=${error.javaClass.simpleName}")
                    catalog.replaceOsmPois(emptyList())
                } finally {
                    loading.value = false
                }
            }
        }
    }

    private suspend fun project() {
        var previous: ProjectionRequest? = null
        while (true) {
            val start = now()
            val next = request
            if (next != null && (previous?.epoch != next.epoch || next.input.shouldProject(previous?.input))) {
                val frame = withContext(Dispatchers.Default) {
                    val altitude = next.vps?.let { container.vpsTracking.eyeMslAltitudeMeters(it) }
                    pipeline.project(next.input.copy(vpsMslAltitudeMeters = altitude))
                }
                if (next.epoch == request?.epoch) {
                    mutableProjection.value = frame
                    if (frame.input.mode == AppMode.AR) mutableLatestAr.value = frame
                    previous = next
                }
            }
            delay((500 - (now() - start)).coerceAtLeast(1))
        }
    }

    private fun refresh() {
        val now = now()
        val state = app.state.value
        if (state.mode != AppMode.AR || state.hiddenForSpeed) calibration.cancel()
        if (state.mode != AppMode.AR || shouldCloseArCard(state.motion, now - lastCardAction)) close()
        calibration.tick(now)
        val head = app.headPose.value?.takeIf {
            it.tracking == HeadTracking.TRACKING && now - it.timeMillis in 0 until 1_000
        }
        if (head == null && (calibration.state is CalibrationState.Aiming || calibration.state is CalibrationState.Rotating)) {
            calibration.cancel()
        }
        val vps = if (state.mode == AppMode.AR && !debug.demoTokyo && !state.hiddenForSpeed) container.vpsTracking.fix(now) else null
        val north = container.northResolver.update(now, head, vps?.north, container.headingEstimator.estimate(now), debug.demoTokyo)
        app.updateNorth(when (val status = container.northResolver.status.value) {
            is NorthStatus.Vps -> status.copy(uncertaintyDegrees = status.uncertaintyDegrees.roundToInt().toDouble())
            is NorthStatus.Walking -> status.copy(uncertaintyDegrees = status.uncertaintyDegrees.roundToInt().toDouble())
            else -> status
        })
        val rotating = calibration.state as? CalibrationState.Rotating
        val estimate = (rotating?.preview ?: north.estimate).takeIf { head != null }
        val position = state.position
        val eye = head?.perceptionPosition?.toVec3()
        val rotation = head?.perceptionRotation
        val all = catalog.all().value
        val debugPois = if (debug.mode == "artest") all.filter { it.source != PoiSource.USER && it.source != PoiSource.IMPORT } else all
        val pins = realSpacePins(state.mode, debugPois, saved, enabled)
        val selected = selection.value?.let { pin -> pins.firstOrNull { it.id == pin.id } ?: pin }
        val selectedId = if (state.mode == AppMode.AR) selected?.id else app.holoController?.view?.value?.selectedPin?.id
        if (!state.hiddenForSpeed && position != null && eye != null && estimate != null) {
            request = ProjectionRequest(epoch, ArProjectionInput(
                position, eye, estimate, if (rotating != null) NorthSource.MANUAL else north.source,
                pins, state.mode, selectedId, state.floorOffsetMeters, state.location?.mslAltitudeMeters, null,
            ), vps?.takeIf { north.source == NorthSource.VPS })
        } else clearProjection()

        val frame = mutableProjection.value
        val ids = pins.mapTo(hashSetOf(), Poi::id)
        fun current(pins: List<ArPinPlacement>) = pins.mapNotNull {
            if (it.id !in ids || estimate == null) null
            else if (it.uncertaintyDegrees.roundToInt() == estimate.uncertaintyDegrees.roundToInt() &&
                (it.uncertaintyDegrees > 10) == (estimate.uncertaintyDegrees > 10)) it
            else it.copy(uncertaintyDegrees = estimate.uncertaintyDegrees)
        }
        val placements = DeclutteredPins(current(frame?.pins?.visible.orEmpty()), current(frame?.pins?.dots.orEmpty()))
        val forward = rotation?.let { Pose(rotation = it).transformVector(Vector3(0f, 0f, -1f)).toVec3() }
        val locked = if (forward != null && eye != null && !state.hiddenForSpeed && state.mode == AppMode.AR &&
            calibration.state !is CalibrationState.Aiming && rotating == null) {
            LockOn.select(placements.visible, eye, forward, presentation.value.lockedPinId)?.id
        } else null
        val visuals = ArSafety.filter(placements, state.motion, eye != null && rotation != null,
            estimate, eye ?: Vec3.ZERO, head?.yawDegrees, locked, selectedId)
        mutablePresentation.value = ArPresentation(visuals, eye ?: Vec3.ZERO,
            if (rotation != null) head.perceptionPosition?.let { Pose(it, rotation) } else null, locked, head?.yawDegrees)

        val elevation = frame?.elevations?.values?.firstOrNull()?.source
        app.updateElevationStatus(if (elevation == null || elevation == ElevationSource.NONE) null else elevation.name)
        val choosing = calibration.state == CalibrationState.Choosing
        val key = if (choosing && position != null) position to all else null
        if (key != candidateKey) {
            candidateKey = key
            candidateList = key?.let { CalibrationCandidates.select(it.first, it.second) }.orEmpty()
        }
        val candidates = if (estimate == null) candidateList.sortedWith(
            compareBy<CalibrationCandidate> { it.distanceMeters }.thenByDescending { it.poi.heightMeters ?: 0.0 },
        ) else candidateList
        val compass = CompassBandModel.layout(head?.yawDegrees, estimate, visuals.visible.map(ArPinVisual::placement))
        mutableHud.value = ArHudState(compass, visuals.visible.associate { it.placement.id to it.style.color },
            calibration.state, candidates, estimate != null, selected,
            selected?.let { pin -> details?.takeIf { it.poi.id == pin.id }?.copy(poi = pin) },
            when (selected?.source) {
                PoiSource.USER -> saved.any { "user:${it.id}" == selected.id && it.showInRealSpace }
                PoiSource.IMPORT -> selected.id in enabled
                else -> false
            },
            consentPending = state.mode == AppMode.AR && !debug.demoTokyo && !container.settings.hasVpsConsentAnswer,
        )
    }

    private fun clearProjection() {
        if (request != null || mutableProjection.value != null) epoch++
        request = null
        mutableProjection.value = null
        mutableLatestAr.value = null
    }

    fun openCalibration() { if (canUseAr()) { close(); calibration.open(); refresh() } }
    fun aim(target: CalibrationCandidate) { if (canUseAr()) { calibration.aim(target); refresh() } }
    fun cancelCalibration() { calibration.cancel(); refresh() }

    fun startRotation() {
        if (!canUseAr()) return
        val yaw = app.headPose.value?.yawDegrees ?: return
        val base = container.northResolver.resolved.estimate
            ?: NorthEstimate(normalizeDegrees(-HeadingAxes.YAW_TO_CLOCKWISE * yaw), 3.0)
        calibration.rotate(base)
        refresh()
    }

    fun dragRotation(fraction: Double) {
        if (!canUseAr() || !fraction.isFinite()) return
        calibration.drag(fraction)
        refresh()
    }

    fun confirmRotation() {
        val rotating = calibration.state as? CalibrationState.Rotating ?: return
        if (!canUseAr() || presentation.value.headPose == null) return
        container.manualAlignment.rotate(rotating.start, rotating.delta)
        calibration.complete(now())
        refresh()
    }

    fun catchPinch() {
        if (debug.mode == "artest") {
            catchPressCount++
            Log.i("Aura3dAr", "catch input distance=${debug.catchDistance} locked=${presentation.value.lockedPinId}")
        }
        if (!canUseAr()) return
        when (val step = calibration.state) {
            is CalibrationState.Aiming -> {
                if (presentation.value.headPose == null) return
                val yaw = app.headPose.value?.yawDegrees ?: return
                val position = app.state.value.position ?: return
                container.manualAlignment.alignToLandmark(yaw, position, step.target.poi.position)
                calibration.complete(now())
                refresh()
            }
            CalibrationState.Closed, is CalibrationState.Complete -> presentation.value.lockedPinId?.let(::choose)
            else -> Unit
        }
    }

    fun choose(id: String) {
        if (fast) return
        val poi = presentation.value.visuals.visible.firstOrNull { it.placement.id == id }?.placement?.poi ?: return
        if (currentMode == AppMode.HOLO) {
            app.holoController?.pick(poi)
            return
        }
        if (!canUseAr() || calibration.state is CalibrationState.Aiming || calibration.state is CalibrationState.Rotating) return
        if (selection.value?.id == id) close() else {
            selection.value = poi
            app.selectPin(id)
            touchCard()
        }
        refresh()
    }

    fun touchCard() { if (selection.value != null) lastCardAction = now() }

    fun close() {
        if (selection.value == null) return
        selection.value = null
        details = null
        if (app.state.value.mode == AppMode.AR) app.selectPin(null)
    }

    fun showInHolo() {
        val poi = selection.value ?: return
        val holo = app.holoController ?: return
        if (!canUseAr()) return
        holo.select(poi)
        holo.centerOnSelection()
        app.setMode(AppMode.HOLO)
    }

    fun toggleRealSpace() {
        val poi = selection.value ?: return
        if (!canUseAr()) return
        touchCard()
        when (poi.source) {
            PoiSource.USER -> scope?.launch {
                val pin = saved.firstOrNull { "user:${it.id}" == poi.id } ?: return@launch
                container.userPinRepository.setShowInRealSpace(pin.id, !pin.showInRealSpace)
            }
            PoiSource.IMPORT -> app.holoController?.toggleExtraPin(poi)
            else -> Unit
        }
    }

    fun deleteSelected() {
        val poi = selection.value?.takeIf { it.source == PoiSource.USER } ?: return
        if (!canUseAr()) return
        scope?.launch {
            if (container.userPinRepository.delete(poi.id.removePrefix("user:")) && selection.value?.id == poi.id) close()
        }
    }

    fun answerConsent(allowed: Boolean) {
        if (app.state.value.mode != AppMode.AR || app.state.value.hiddenForSpeed || debug.demoTokyo) return
        container.vpsTracking.setConsent(allowed)
        refresh()
    }

    private fun canUseAr(): Boolean = app.state.value.let { it.mode == AppMode.AR && !it.hiddenForSpeed } &&
        !hud.value.consentPending
    private fun now() = SystemClock.elapsedRealtime()

    private data class ProjectionRequest(val epoch: Int, val input: ArProjectionInput, val vps: VpsFix?)
}

internal fun placeholder(poi: Poi) = PinDetails(poi, null, null, null, poi.groundElevationMeters,
    poi.tags["opening_hours"], poi.tags["website"])
