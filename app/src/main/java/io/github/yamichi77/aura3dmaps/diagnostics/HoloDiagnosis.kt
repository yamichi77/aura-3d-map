package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloAreaSource
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloBuildStats
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloTableScene
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloViewState
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last

internal const val PROBE_TAG = "Aura3dProbe"

internal suspend fun runHoloDiagnosis(scene: HoloTableScene, source: HoloAreaSource, options: DebugLaunchOptions) {
    var passed = 0
    var failed = 0
    var lastBuild: HoloBuildStats? = null
    val frames = FrameStats()
    var view = HoloViewState(DemoDataset.TOKYO_CENTER)

    suspend fun installView(next: HoloViewState) {
        scene.prepareView(next)
        scene.setLoading(true)
        try {
            val features = source.observe(next, demo = true).last().features
            lastBuild = scene.replaceContent(next, features, features.pois)
        } finally {
            scene.setLoading(false)
        }
    }

    suspend fun step(name: String, action: suspend () -> Unit): Boolean {
        try {
            val (_, frame) = frames.measure(action)
            val stats = checkNotNull(lastBuild)
            val updated = name != "disappear"
            val pass = stats.triangles <= 70_000 && stats.geometry.buildingTriangles <= 45_000 &&
                stats.geometry.mapTriangles <= 15_000 && stats.geometry.pinTriangles <= 5_000 &&
                stats.baseTriangles <= 5_000 && (!updated || stats.buildMillis <= 120 && stats.maxLayerMillis <= 8) &&
                frame.count > 0 && frame.p95 <= 14 && frame.max <= 50
            if (pass) passed++ else failed++
            Log.i(PROBE_TAG, String.format(Locale.ROOT,
                "holotest step=%s build=%.2f upload=%.2f layerMax=%.2f triangles=%d skippedBuildings=%d frameP95=%.2f frameMax=%.2f %s",
                name, if (updated) stats.buildMillis else 0.0, if (updated) stats.uploadMillis else 0.0,
                if (updated) stats.maxLayerMillis else 0.0, stats.triangles, stats.geometry.skippedBuildings,
                frame.p95, frame.max, if (pass) "PASS" else "FAIL"))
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
    for (shift in 1..4) {
        view = view.copy(center = GeoMath.fromEnu(DemoDataset.TOKYO_CENTER, 100.0 * shift, 0.0))
        step("shift-${shift * 100}m") { installView(view); delay(650) }
    }
    step("disappear") {
        scene.showHolo(false)
        delay(700)
    }
    Log.i(PROBE_TAG, "holotest done pass=$passed fail=$failed")
}
