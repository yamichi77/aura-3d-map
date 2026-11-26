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
import io.github.yamichi77.aura3dmaps.data.model.UserPin
import io.github.yamichi77.aura3dmaps.data.osm.PoiClassifier
import io.github.yamichi77.aura3dmaps.diagnostics.DebugLaunchOptions
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.heading.HeadingAxes
import io.github.yamichi77.aura3dmaps.heading.HeadPose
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
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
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

internal data class ArUiState(
    val calibration: CalibrationState = CalibrationState.Closed,
    val candidates: List<CalibrationCandidate> = emptyList(),
    val hasNorth: Boolean = false,
    val selected: Poi? = null,
    val cardPose: WorldUiPose? = null,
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
    private var cardPose: WorldUiPose? = null
    private var lastCardAction = 0L
    private var details: PinDetails? = null
    private val mutableUi = MutableStateFlow(ArUiState())
    val ui = mutableUi.asStateFlow()
    private val mutablePresentation = MutableStateFlow(ArPresentation())
    val presentation = mutablePresentation.asStateFlow()
    private val mutableProjection = MutableStateFlow<ArProjectionFrame?>(null)
    val projection = mutableProjection.asStateFlow()
    private val mutableLatestAr = MutableStateFlow<ArProjectionFrame?>(null)
    val latestAr = mutableLatestAr.asStateFlow()
    val headSamples get() = app.headPose
    val currentMode get() = app.state.value.mode
    val fast get() = app.state.value.hiddenForSpeed
    private var request: ProjectionRequest? = null
    private var epoch = 0
    private val pinInputs = MutableStateFlow<PinInputs?>(null)
    private var pinFeed: PinFeed? = null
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
            launch { preparePinFeed() }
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
            pinInputs.value = null
            pinFeed = null
            mutablePresentation.value = ArPresentation()
            mutableUi.value = ArUiState()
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
                publishOsmPois(emptyList())
            } else {
                loading.value = true
                try {
                    val started = System.nanoTime()
                    val area = container.poiAreaRepository.poisAround(position, debug.demoTokyo)
                    if (debug.mode == "artest") {
                        // Publish the complete feed so the diagnostic doesn't sample a partial tile load.
                        val pois = area.last()
                        publishOsmPois(pois)
                        Log.i("Aura3dAr", "artest demo POIs=${pois.size} loadMs=${(System.nanoTime() - started) / 1_000_000.0}")
                    } else {
                        var latest = emptyList<Poi>()
                        area.collect { pois ->
                            latest = pois
                            if (pois.isNotEmpty()) publishOsmPois(pois)
                        }
                        publishOsmPois(latest)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w("Aura3dAr", "POI area unavailable type=${error.javaClass.simpleName}")
                    publishOsmPois(emptyList())
                } finally {
                    loading.value = false
                }
            }
        }
    }

    private suspend fun publishOsmPois(pois: List<Poi>) = withContext(Dispatchers.Default) {
        catalog.replaceOsmPois(pois)
    }

    private suspend fun preparePinFeed() {
        pinInputs.filterNotNull().map { inputs ->
            val started = System.nanoTime()
            val catalog = if (debug.mode == "artest") {
                inputs.catalog.filter { it.source != PoiSource.USER && it.source != PoiSource.IMPORT }
            } else inputs.catalog
            val pins = realSpacePins(inputs.mode, catalog, inputs.saved, inputs.enabled)
            val candidates = inputs.calibrationOrigin?.let { origin ->
                CalibrationCandidates.select(origin, pins.filter(PoiClassifier::isArCandidate))
            }.orEmpty()
            val feed = PinFeed(inputs, pins, pins.associateBy(Poi::id), candidates)
            if (debug.mode == "artest") logStage("receive", System.nanoTime() - started, " candidates=${pins.size}")
            feed
        }.flowOn(Dispatchers.Default).collect { feed ->
            if (feed.inputs === pinInputs.value) pinFeed = feed
        }
    }

    private suspend fun project() {
        var previous: ProjectionRequest? = null
        while (true) {
            val start = now()
            val next = request
            if (next != null) {
                val frame = withContext(Dispatchers.Default) {
                    if (previous?.epoch == next.epoch && !next.input.shouldProject(previous?.input)) return@withContext null
                    val altitude = next.vps?.let { container.vpsTracking.eyeMslAltitudeMeters(it) }
                    pipeline.project(next.input.copy(vpsMslAltitudeMeters = altitude),
                        if (debug.mode == "artest") { stage, nanos -> logStage(stage, nanos) } else null)
                }
                val current = request
                if (frame != null && next.epoch == current?.epoch && next.input.mode == current.input.mode &&
                    next.input.pins === current.input.pins) {
                    mutableProjection.value = frame
                    if (frame.input.mode == AppMode.AR) mutableLatestAr.value = frame
                    previous = next
                }
            }
            delay((500 - (now() - start)).coerceAtLeast(1))
        }
    }

    fun latestTrackedHead(): HeadPose? = headSamples.value?.takeIf {
        it.tracking == HeadTracking.TRACKING && now() - it.timeMillis in 0 until 1_000
    }

    private fun refresh() {
        val now = now()
        val state = app.state.value
        if (state.mode != AppMode.AR || state.hiddenForSpeed) calibration.cancel()
        if (state.mode != AppMode.AR || shouldCloseArCard(state.motion, now - lastCardAction)) close()
        calibration.tick(now)
        val head = latestTrackedHead()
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
        val calibrationOrigin = position.takeIf { calibration.state == CalibrationState.Choosing }
        val inputs = PinInputs(state.mode, all, saved, enabled, calibrationOrigin)
        if (!inputs.matches(pinInputs.value)) pinInputs.value = inputs
        val feed = pinFeed?.takeIf { it.inputs.mode == state.mode }
        val selected = selection.value?.let { pin -> feed?.byId?.get(pin.id) ?: pin }
        val selectedId = if (state.mode == AppMode.AR) selected?.id else app.holoController?.view?.value?.selectedPin?.id
        if (!state.hiddenForSpeed && position != null && eye != null && estimate != null) {
            request = feed?.let {
                ProjectionRequest(epoch, ArProjectionInput(
                    position, eye, estimate, if (rotating != null) NorthSource.MANUAL else north.source,
                    it.pins, state.mode, selectedId, state.floorOffsetMeters, state.location?.mslAltitudeMeters, null,
                ), vps?.takeIf { north.source == NorthSource.VPS })
            }
        } else clearProjection()

        val frame = mutableProjection.value?.takeIf { it.input.mode == state.mode }
        fun current(pins: List<ArPinPlacement>) = pins.mapNotNull {
            if (feed?.byId?.containsKey(it.id) != true || estimate == null) null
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
        val candidateList = feed?.takeIf { it.inputs.calibrationOrigin == calibrationOrigin }?.candidates.orEmpty()
        val candidates = if (estimate == null) candidateList.sortedWith(
            compareBy<CalibrationCandidate> { it.distanceMeters }.thenByDescending { it.poi.heightMeters ?: 0.0 },
        ) else candidateList
        mutableUi.value = ArUiState(calibration.state, candidates, estimate != null, selected, cardPose,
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

    fun catchPinch(pinId: String?, direction: Vec3): Boolean {
        if (!canUseAr()) return false
        return when (calibration.state) {
            is CalibrationState.Aiming -> {
                confirmAim(direction)
                false
            }
            CalibrationState.Closed, is CalibrationState.Complete -> pinId != null && choose(pinId)
            else -> false
        }
    }

    private fun confirmAim(direction: Vec3) {
        val aiming = calibration.state as? CalibrationState.Aiming ?: return
        if (!canUseAr()) return
        if (latestTrackedHead() == null) return
        val position = app.state.value.position ?: return
        container.manualAlignment.alignToLandmark(direction, position, aiming.target.poi.position) ?: return
        calibration.complete(now())
        refresh()
    }

    fun choose(id: String): Boolean {
        if (fast) return false
        val pin = presentation.value.visuals.visible.firstOrNull { it.placement.id == id }?.placement ?: return false
        if (currentMode == AppMode.HOLO) {
            app.holoController?.pick(pin.poi)
            return true
        }
        if (!canUseAr() || calibration.state is CalibrationState.Aiming || calibration.state is CalibrationState.Rotating) return false
        if (selection.value?.id == id) close() else return selectArPin(pin)
        refresh()
        return true
    }

    fun selectArPin(pin: ArPinPlacement): Boolean {
        val eye = latestTrackedHead()?.perceptionPosition?.toVec3() ?: return false
        if (!canUseAr()) return false
        cardPose = ArUiPlacement.card(eye, pin.position) ?: return false
        selection.value = pin.poi
        app.selectPin(pin.id)
        touchCard()
        refresh()
        return true
    }

    fun touchCard() { if (selection.value != null) lastCardAction = now() }

    fun close() {
        if (selection.value == null) return
        selection.value = null
        cardPose = null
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
        !ui.value.consentPending
    private fun now() = SystemClock.elapsedRealtime()

    private fun logStage(stage: String, nanos: Long, fields: String = "") {
        Log.i("Aura3dAr", "timing stage=$stage elapsedMs=${nanos / 1_000_000.0}$fields")
    }

    private class PinInputs(
        val mode: AppMode,
        val catalog: List<Poi>,
        val saved: List<UserPin>,
        val enabled: Map<String, Poi>,
        val calibrationOrigin: LatLng?,
    ) {
        fun matches(other: PinInputs?) = other != null && mode == other.mode && catalog === other.catalog &&
            saved === other.saved && enabled === other.enabled && calibrationOrigin == other.calibrationOrigin
    }

    private data class PinFeed(
        val inputs: PinInputs,
        val pins: List<Poi>,
        val byId: Map<String, Poi>,
        val candidates: List<CalibrationCandidate>,
    )

    private data class ProjectionRequest(val epoch: Int, val input: ArProjectionInput, val vps: VpsFix?)
}

internal fun placeholder(poi: Poi) = PinDetails(poi, null, null, null, poi.groundElevationMeters,
    poi.tags["opening_hours"], poi.tags["website"])
