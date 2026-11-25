package io.github.yamichi77.aura3dmaps.diorama.scene

import androidx.xr.runtime.Session
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.pins.PinCatalog
import io.github.yamichi77.aura3dmaps.diagnostics.DebugLaunchOptions
import io.github.yamichi77.aura3dmaps.diagnostics.runHoloDiagnosis
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Owns the table for one resumed Full Space session. */
internal class HoloSceneSession(
    private val session: Session,
    private val options: DebugLaunchOptions,
    private val controller: ModeController,
    private val source: HoloAreaSource,
    private val pinCatalog: PinCatalog,
    private val cachedPosition: suspend () -> LatLng?,
) {
    suspend fun run() {
        val scene = HoloTableScene(session, controller.headPose, options.useVertexColors)
        try {
            coroutineScope {
                val motion = launch(start = CoroutineStart.UNDISPATCHED) {
                    controller.state.map { it.motion }.distinctUntilChanged().collect(scene::updateMotion)
                }
                val animation = launch { scene.animate() }
                if (options.mode == "holotest") {
                    runHoloDiagnosis(scene, source, options)
                    motion.cancel()
                    animation.cancel()
                    return@coroutineScope
                }
                launch {
                    controller.state.map { it.location }.distinctUntilChanged().collect(scene::updateLocation)
                }
                launch {
                    controller.state.map { it.mode }.distinctUntilChanged().collectLatest {
                        if (it == AppMode.HOLO) {
                            scene.recenter()
                            scene.showHolo(true)
                        } else {
                            scene.showHolo(false)
                        }
                    }
                }
                scene.initialize()
                controller.state.map { it.mode }.distinctUntilChanged().collectLatest { mode ->
                    if (mode == AppMode.HOLO) loadArea(scene)
                }
            }
        } finally {
            scene.dispose()
        }
    }

    private suspend fun loadArea(scene: HoloTableScene) {
        val livePositions = controller.state.map { it.position }.filterNotNull()
        val live = if (options.demoTokyo) null else withTimeoutOrNull(5_000) { livePositions.first() }
        val last = if (!options.demoTokyo && live == null) {
            controller.lastKnownPosition ?: withTimeoutOrNull(500) { cachedPosition() }
        } else null
        val center = live ?: last ?: DemoDataset.TOKYO_CENTER
        val noFix = !options.demoTokyo && live == null && last == null
        controller.updateHoloNoFix(noFix)
        coroutineScope {
            // The first real fix can replace a provisional center. Later GPS changes move only the marker.
            val initial = launch { renderArea(scene, center, options.demoTokyo || noFix) }
            if (!options.demoTokyo && live == null) {
                val recovered = livePositions.first()
                initial.cancel()
                initial.join()
                controller.updateHoloNoFix(false)
                renderArea(scene, recovered, demo = false)
            }
        }
    }

    private suspend fun renderArea(scene: HoloTableScene, center: LatLng, demo: Boolean) {
        val view = HoloViewState(center, options.holoRadius, options.holoRotation)
        scene.prepareView(view)
        try {
            source.observe(view, demo)
                .onEach {
                    scene.setLoading(it.loadingTiles > 0)
                    controller.updateDataStatus(when {
                        it.loadingTiles > 0 -> DataStatus.LINK
                        it.offline || it.failedTiles > 0 -> DataStatus.OFFLINE
                        else -> DataStatus.OK
                    })
                }
                .filter { it.loadingTiles == 0 || it.features != MapFeatures() }
                .map { it.features }.distinctUntilChanged()
                .combine(pinCatalog.all()) { features, pins ->
                    features to (features.pois + pins.filter { it.source == PoiSource.USER || it.source == PoiSource.IMPORT })
                }
                .distinctUntilChanged().conflate()
                .collect { (features, pins) -> scene.replaceContent(view, features, pins) }
        } finally {
            scene.setLoading(false)
        }
    }
}
