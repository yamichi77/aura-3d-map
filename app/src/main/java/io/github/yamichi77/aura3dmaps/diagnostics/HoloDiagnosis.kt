package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.osm.MapAreaSnapshot
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloAreaSource
import io.github.yamichi77.aura3dmaps.data.pins.PinCatalog
import io.github.yamichi77.aura3dmaps.data.pins.UserPinRepository
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaProjection
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloController
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloInteraction
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloPanTiming
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloBuildStats
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloTableScene
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloViewState
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.last

internal const val PROBE_TAG = "Aura3dProbe"

internal suspend fun runHoloDiagnosis(
    scene: HoloTableScene,
    source: HoloAreaSource,
    options: DebugLaunchOptions,
    holo: HoloController,
    interaction: HoloInteraction,
    userPins: UserPinRepository,
    catalog: PinCatalog,
) {
    var passed = 0
    var failed = 0
    var lastBuild: HoloBuildStats? = null
    val frames = FrameStats()
    var view = HoloViewState(DemoDataset.TOKYO_CENTER)

    suspend fun installView(next: HoloViewState, pan: HoloPanTiming? = null) {
        scene.setView(next)
        scene.prepareView(next)
        scene.setLoading(true)
        try {
            val snapshots = source.observe(next, demo = true)
            suspend fun install(snapshot: MapAreaSnapshot) {
                val shapesReady = snapshot.loadingTiles == 0
                if (shapesReady) pan?.tilesReady(snapshot.failedTiles)
                val built = scene.replaceContent(next.copy(rotationDegrees = 0.0, pan = null), snapshot.features,
                    snapshot.features.pois + catalog.all().value, pan, shapesReady)
                if (built != null) lastBuild = built
            }
            if (pan == null) install(snapshots.last())
            else snapshots.conflate().collect { install(it) }
        } finally {
            scene.setLoading(false)
        }
    }

    suspend fun step(name: String, pan: Boolean = false, action: suspend () -> Unit): Boolean {
        try {
            val (_, frame) = frames.measure(action)
            val stats = checkNotNull(lastBuild)
            val timing = holo.view.value.pan.takeIf { pan }
            val updated = name != "disappear"
            val pass = stats.triangles <= 70_000 && stats.geometry.buildingTriangles <= 45_000 &&
                stats.geometry.mapTriangles <= 15_000 && stats.geometry.pinTriangles <= 5_000 &&
                stats.baseTriangles <= 5_000 && (!updated || stats.buildMillis <= 120 && stats.maxLayerMillis <= 8) &&
                frame.count > 0 && frame.p95 <= 14 && frame.max <= 50
            val panPass = timing?.let { it.flatShownMs <= 200 && frame.count > 0 && frame.max <= 50 }
            val stepPassed = if (pan) panPass == true && stats.triangles <= 70_000 else pass
            if (stepPassed) passed++ else failed++
            val panFields = timing?.let {
                String.format(Locale.ROOT, " flatShownMs=%.2f riseStartMs=%.2f completeMs=%.2f",
                    it.flatShownMs, it.riseStartMs, it.completeMs)
            }.orEmpty()
            Log.i(PROBE_TAG, String.format(Locale.ROOT,
                "holotest step=%s build=%.2f upload=%.2f layerMax=%.2f triangles=%d skippedBuildings=%d pins=%d clusters=%d frameP95=%.2f frameMax=%.2f%s %s",
                name, if (updated) stats.buildMillis else 0.0, if (updated) stats.uploadMillis else 0.0,
                if (updated) stats.maxLayerMillis else 0.0, stats.triangles, stats.geometry.skippedBuildings,
                stats.inRangePins, stats.clusters, frame.p95, frame.max, panFields, if (stepPassed) "PASS" else "FAIL"))
            return true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failed++
            Log.w(PROBE_TAG, "holotest step=$name build=NaN upload=NaN triangles=0 skippedBuildings=0 " +
                "frameP95=NaN frameMax=NaN FAIL error=${error.javaClass.simpleName}", error)
            return false
        }
    }

    val initialized = step("appear") {
        scene.initialize()
        scene.recenter()
        scene.updateLocation(options.tokyoSample())
        scene.showHolo(true)
        installView(view)
        delay(2_000)
    }
    if (!initialized) {
        Log.i(PROBE_TAG, "holotest done pass=$passed fail=$failed")
        return
    }
    for (radius in listOf(300, 600, 150, 300)) {
        view = view.copy(radiusMeters = radius)
        step("radius-$radius") { installView(view); delay(650) }
    }
    view = view.copy(rotationDegrees = 90.0)
    step("rotation-90") { installView(view); delay(650) }
    repeat(6) { holo.rotate(clockwise = false) }
    for (shift in 1..4) {
        step("shift-${shift * 100}m", pan = true) {
            val target = GeoMath.fromEnu(DemoDataset.TOKYO_CENTER, 100.0 * shift, 0.0)
            val offset = DioramaProjection(holo.view.value.geometryView()).project(target)
            holo.drag(Vec2(-offset.x, -offset.z))
            delay(100)
            holo.endDrag(commit = true)
            view = holo.view.value
            val timing = checkNotNull(view.pan).also(HoloPanTiming::logRelease)
            installView(view, timing)
            delay(1_400)
        }
    }
    if (step("interaction-ready") {
            view = holo.view.value
            installView(view)
            delay(650)
        }) {
        try {
            val (cardMillis, measured) = frames.measure {
                val poi = checkNotNull(scene.renderedPins().firstOrNull()).poi
                val start = System.nanoTime()
                holo.pick(poi)
                withTimeout(2_000) {
                    while (interaction.drawnPinId != poi.id) delay(10)
                }
                val cardTime = (System.nanoTime() - start) / 1_000_000.0
                holo.pick(poi)
                check(holo.view.value.selectedPin == null)
                coroutineScope {
                    val landed = async(start = CoroutineStart.UNDISPATCHED) { holo.pinPlaced.first() }
                    interaction.placePin(Vec2(0.06, 0.05))
                    val saved = withTimeout(2_000) { userPins.pins.first { it.isNotEmpty() }.single() }
                    check(saved.showInRealSpace)
                    val id = "user:${saved.id}"
                    withTimeout(2_000) { catalog.all().first { pins -> pins.any { it.id == id } } }
                    installView(view)
                    check(withTimeout(2_000) { landed.await() }.pinId == id)
                    withTimeout(2_000) { while (interaction.drawnPinId != id) delay(10) }
                    interaction.requestDelete(checkNotNull(holo.view.value.selectedPin))
                    withTimeout(2_000) {
                        userPins.pins.first { it.isEmpty() }
                        catalog.all().first { pins -> pins.none { it.id == id } }
                        holo.view.first { it.selectedPin == null }
                    }
                    installView(view)
                    check(scene.renderedPins().none { it.poi.id == id })
                }
                cardTime
            }
            val pass = measured.count > 0 && measured.max <= 50
            if (pass) passed++ else failed++
            Log.i(PROBE_TAG, String.format(Locale.ROOT,
                "holotest step=interaction cardMillis=%.2f frameMax=%.2f %s",
                cardMillis, measured.max, if (pass) "PASS" else "FAIL"))
        } catch (error: CancellationException) {
            if (error !is kotlinx.coroutines.TimeoutCancellationException) throw error
            failed++
            Log.w(PROBE_TAG, "holotest step=interaction cardMillis=NaN frameMax=NaN FAIL timeout")
        } catch (error: Exception) {
            failed++
            Log.w(PROBE_TAG, "holotest step=interaction cardMillis=NaN frameMax=NaN FAIL", error)
        }
    }
    step("disappear") {
        scene.showHolo(false)
        delay(700)
    }
    Log.i(PROBE_TAG, "holotest done pass=$passed fail=$failed")
}
