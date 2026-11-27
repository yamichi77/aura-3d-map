package io.github.yamichi77.aura3dmaps.diorama.scene

import android.view.View
import androidx.xr.runtime.Session
import androidx.xr.scenecore.Entity
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.data.PinDetailsRepository
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.pins.PinCatalog
import io.github.yamichi77.aura3dmaps.data.pins.isShownIn
import io.github.yamichi77.aura3dmaps.data.pins.isPersonalPin
import io.github.yamichi77.aura3dmaps.data.pins.UserPinRepository
import io.github.yamichi77.aura3dmaps.diagnostics.DebugLaunchOptions
import io.github.yamichi77.aura3dmaps.diagnostics.runHoloDiagnosis
import io.github.yamichi77.aura3dmaps.diagnostics.runModeSwitchDiagnosis
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Owns the table for one resumed Full Space session. */
internal class HoloSceneSession(
    private val session: Session,
    private val owners: View,
    private val options: DebugLaunchOptions,
    private val app: ModeController,
    private val source: HoloAreaSource,
    private val userPins: UserPinRepository,
    private val pinCatalog: PinCatalog,
    private val details: PinDetailsRepository,
    private val cachedPosition: suspend () -> LatLng?,
    private val arConsole: () -> Entity? = { null },
    private val onTableMode: suspend (AppMode, Map<String, Vec3>, () -> Unit) -> Unit = { _, _, begin -> begin() },
    private val onPinPlaced: suspend (HoloController, String, Vec3) -> Unit = { _, _, _ -> },
) {
    private var lastBuildStart = 0L

    suspend fun run() {
        val scene = HoloTableScene(session, app.headPose, options.useVertexColors)
        try {
            coroutineScope {
                launch(start = CoroutineStart.UNDISPATCHED) {
                    app.state.map { it.motion }.distinctUntilChanged().collect(scene::updateMotion)
                }
                launch { scene.animate() }
                val diagnostic = options.mode == "holotest"
                val holo = if (diagnostic) HoloController(HoloViewState(DemoDataset.TOKYO_CENTER))
                    else app.holoController ?: initializeView()
                scene.setView(holo.view.value)
                val interaction = HoloInteraction(this, session, owners, options.platePitch, scene, app, holo,
                    userPins, details, { options.demoTokyo || app.state.value.holoNoFix }, diagnostic)
                scene.interaction = interaction
                interaction.initialize()

                if (diagnostic) {
                    runHoloDiagnosis(scene, source, options, holo, interaction, userPins, pinCatalog)
                    coroutineContext.cancelChildren()
                    return@coroutineScope
                }

                scene.initialize()
                launch(start = CoroutineStart.UNDISPATCHED) {
                    holo.pinPlaced.collect { event ->
                        val point = scene.perceptionPoint(event.tableHeadPosition) ?: return@collect
                        launch {
                            try {
                                onPinPlaced(holo, event.pinId, point)
                            } finally {
                                holo.pendingRealSpacePins.remove(event.pinId)
                            }
                        }
                    }
                }
                launch {
                    app.state.map { it.location }.distinctUntilChanged().collect { sample ->
                        scene.updateLocation(sample)
                        if (sample != null) {
                            holo.positionAvailable(LatLng(sample.latitude, sample.longitude))
                            app.updateHoloNoFix(false)
                        }
                    }
                }
                launch {
                    app.state.map { it.mode }.distinctUntilChanged().collectLatest {
                        if (it == AppMode.HOLO) {
                            scene.recenter()
                            app.selectPin(holo.view.value.selectedPin?.id)
                        } else {
                            holo.pendingRealSpacePins.clear()
                        }
                        val heads = scene.renderedPins().filter { it.clusterMembers.isEmpty() }.mapNotNull { pin ->
                            scene.perceptionPoint(pin.head)?.let { position -> pin.poi.id to position }
                        }.toMap()
                        onTableMode(it, heads) { if (it == AppMode.AR) scene.showHolo(false) }
                        if (it == AppMode.HOLO) scene.showHolo(true)
                    }
                }
                if (options.mode == "modeswitch") launch {
                    runModeSwitchDiagnosis(session, app, scene.tableRoot, arConsole)
                }
                app.state.map { it.mode to it.hiddenForSpeed }.distinctUntilChanged().collectLatest { (mode, fast) ->
                    if (mode == AppMode.HOLO && !fast) renderArea(scene, holo)
                }
            }
        } finally {
            scene.dispose()
        }
    }

    private suspend fun initializeView(): HoloController {
        val live = if (options.demoTokyo) null else withTimeoutOrNull(5_000) {
            app.state.map { it.position }.filterNotNull().first()
        }
        val last = if (!options.demoTokyo && live == null) {
            app.lastKnownPosition ?: withTimeoutOrNull(500) { cachedPosition() }
        } else null
        val missing = !options.demoTokyo && live == null && last == null
        val center = live ?: last ?: DemoDataset.TOKYO_CENTER
        app.updateHoloNoFix(missing)
        return HoloController(HoloViewState(center, options.holoRadius, options.holoRotation, noFix = missing),
            waitingForFirstFix = !options.demoTokyo && live == null)
            .also { app.holoController = it }
    }

    private suspend fun renderArea(scene: HoloTableScene, holo: HoloController) = coroutineScope {
        val initial = holo.view.value
        val target = MutableStateFlow<Area?>(Area(initial.center, initial.radiusMeters, initial.pan))
        launch {
            var previousPan = initial.pan
            holo.view.map { Area(it.center, it.radiusMeters, it.pan) to (it.drag != null) }.distinctUntilChanged()
                .collect { (area, dragging) ->
                    if (!dragging) target.value = area
                    else if (previousPan != null) target.value = null
                    previousPan = area.pan
                }
        }
        launch {
            // The root follows every input. Only request a new center on this cadence while dragging.
            while (true) {
                delay(UPDATE_MILLIS)
                val view = holo.view.value
                if (view.drag != null) target.value = Area(view.displayCenter(), view.radiusMeters)
            }
        }
        val demo = app.state.map { options.demoTokyo || it.holoNoFix }.distinctUntilChanged()
        val displayPins = combine(pinCatalog.all(), app.state.map { it.visiblePinGroups }.distinctUntilChanged()) { pins, groups ->
            pins.filter { it.isPersonalPin } to groups
        }.distinctUntilChanged()
        val installation = Mutex()
        var areaJob: Job? = null
        try {
            combine(target, demo) { area, offlineDemo -> area to offlineDemo }.collect { (area, offlineDemo) ->
                // A canceled tile request can still be waiting on network I/O. Start the new area immediately.
                areaJob?.cancel()
                areaJob = area?.let { next ->
                    launch {
                        val view = next.view()
                        fun isRelevant(): Boolean {
                            val latest = holo.view.value
                            return target.value == next && next.radius == latest.radiusMeters &&
                                next.pan === latest.pan && (latest.drag != null || next.center == latest.center)
                        }
                        source.observe(view, offlineDemo).map { snapshot ->
                            val loading = snapshot.loadingTiles > 0
                            if (isRelevant()) {
                                if (!loading) next.pan?.tilesReady(snapshot.failedTiles)
                                scene.setLoading(loading)
                                app.updateDataStatus(when {
                                    loading -> DataStatus.LINK
                                    snapshot.offline || snapshot.failedTiles > 0 -> DataStatus.OFFLINE
                                    else -> DataStatus.OK
                                })
                            }
                            snapshot.features to !loading
                        }.distinctUntilChanged().combine(displayPins) { (features, ready), (pins, groups) ->
                            val candidates = features.pois + pins
                            Triple(features, candidates.filter { it.isShownIn(groups) }, ready) to groups
                        }.distinctUntilChanged().conflate().collect { (content, groups) ->
                            val (features, pins, ready) = content
                            if (!ready && next.pan == null && features == MapFeatures()) return@collect
                            val remaining = UPDATE_MILLIS - (System.nanoTime() - lastBuildStart) / 1_000_000
                            if (remaining > 0 && holo.view.value.drag != null) delay(remaining)
                            installation.withLock {
                                fun canInstall() = isRelevant() && groups == app.state.value.visiblePinGroups
                                if (!canInstall()) return@withLock
                                scene.setView(holo.view.value)
                                scene.prepareView(view)
                                if (!canInstall()) return@withLock
                                lastBuildStart = System.nanoTime()
                                scene.replaceContent(view, features, pins, next.pan, ready, ::canInstall)
                            }
                        }
                    }
                }
            }
        } finally {
            scene.setLoading(false)
        }
    }

    private data class Area(val center: LatLng, val radius: Int, val pan: HoloPanTiming? = null) {
        // Rotating a circular map is a pose change. Geometry stays north-up in its own coordinates.
        fun view() = HoloViewState(center, radius)
    }

    private companion object {
        const val UPDATE_MILLIS = 250L
    }
}
