package io.github.yamichi77.aura3dmaps.diorama.scene

import android.util.Log
import java.util.Locale

/** Monotonic timeline from releasing the plate to submitting the replacement scene. */
internal class HoloPanTiming(val releaseNs: Long = System.nanoTime()) {
    private var tilesNs: Long? = null
    private var flatNs: Long? = null
    private var riseNs: Long? = null
    private var fullNs: Long? = null
    val flatShownMs get() = flatNs?.let(::sinceRelease) ?: Double.NaN
    val riseStartMs get() = riseNs?.let(::sinceRelease) ?: Double.NaN
    val completeMs get() = fullNs?.let(::sinceRelease) ?: Double.NaN

    fun logRelease() {
        Log.i(TAG, "pan=$releaseNs phase=release timeNs=$releaseNs")
    }

    fun tilesReady(failed: Int) {
        if (tilesNs != null) return
        val now = System.nanoTime()
        tilesNs = now
        log("tilesReady", now, "tilesMs=%.2f failedTiles=%d", sinceRelease(now), failed)
    }

    fun geometryReady(buildMs: Double, triangles: Int) =
        log("geometryReady", System.nanoTime(), "buildMs=%.2f triangles=%d", buildMs, triangles)

    fun flatShown(flatTriangles: Int, gridTriangles: Int, now: Long = System.nanoTime()) {
        if (flatNs != null) return
        flatNs = now
        log("flatShown", now, "flatShownMs=%.2f flatTriangles=%d gridTriangles=%d",
            sinceRelease(now), flatTriangles, gridTriangles)
    }

    fun riseStarted(now: Long) {
        if (riseNs != null) return
        riseNs = now
        log("riseStarted", now, "riseStartMs=%.2f", sinceRelease(now))
    }

    fun uploadReady(uploadMs: Double, maxLayerMs: Double) {
        if (fullNs != null) return
        val now = System.nanoTime()
        fullNs = now
        log("uploadReady", now, "uploadMs=%.2f layerMaxMs=%.2f completeMs=%.2f", uploadMs, maxLayerMs, sinceRelease(now))
    }

    private fun sinceRelease(timeNs: Long) = (timeNs - releaseNs) / 1_000_000.0

    private fun log(phase: String, timeNs: Long, format: String, vararg args: Any) {
        Log.i(TAG, "pan=$releaseNs phase=$phase timeNs=$timeNs " + String.format(Locale.ROOT, format, *args))
    }

    private companion object {
        const val TAG = "Aura3dHolo"
    }
}
