package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import androidx.compose.runtime.withFrameNanos
import java.util.Locale
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.ceil

private const val SECOND_NANOS = 1_000_000_000L
private const val TWO_AURA_FRAMES_NANOS = 2 * SECOND_NANOS / 72

/** Ported from aura-walk-info/diagnostics/HudFrameStats.kt. Run only for the debug HUD. */
internal class FrameStats {
    data class Summary(val count: Int, val p50: Double, val p95: Double, val max: Double) {
        fun logFields() = String.format(Locale.ROOT, "frames=%d p50=%.2f p95=%.2f max=%.2f", count, p50, p95, max)
    }

    /** Capture frame intervals while the caller exercises a diagnostic step. */
    suspend fun <T> measure(block: suspend () -> T): Pair<T, Summary> = coroutineScope {
        val intervals = mutableListOf<Long>()
        var previous: Long? = null
        val recorder = async(start = CoroutineStart.UNDISPATCHED) {
            while (true) withFrameNanos { now ->
                previous?.let { if (now > it) intervals += now - it }
                previous = now
            }
        }
        val result = try {
            block()
        } finally {
            recorder.cancel()
        }
        val sorted = intervals.sorted()
        fun percentile(value: Double): Double = if (sorted.isEmpty()) Double.NaN
            else sorted[(ceil(sorted.size * value).toInt() - 1)] / 1_000_000.0
        result to Summary(sorted.size, percentile(0.5), percentile(0.95), percentile(1.0))
    }

    suspend fun observeFrames() {
        var previous = withFrameNanos { it }
        var windowStart = previous
        var over28 = 0
        var longest = 0L
        while (true) {
            withFrameNanos { now ->
                val interval = now - previous
                previous = now
                if (interval > TWO_AURA_FRAMES_NANOS) {
                    over28++
                    longest = maxOf(longest, interval)
                }
                if (now - windowStart >= SECOND_NANOS) {
                    if (over28 > 0) {
                        val millis = "%.2f".format(Locale.ROOT, longest / 1_000_000.0)
                        Log.i("AuraFrame", "longestMillis=$millis over28=$over28")
                    }
                    windowStart = now
                    over28 = 0
                    longest = 0L
                }
            }
        }
    }
}
