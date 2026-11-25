package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import androidx.compose.runtime.withFrameNanos
import java.util.Locale

private const val SECOND_NANOS = 1_000_000_000L
private const val TWO_AURA_FRAMES_NANOS = 2 * SECOND_NANOS / 72

/** Ported from aura-walk-info/diagnostics/HudFrameStats.kt. Run only for the debug HUD. */
internal class FrameStats {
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
