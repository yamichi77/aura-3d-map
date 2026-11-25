package io.github.yamichi77.aura3dmaps.diagnostics

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.location.LocationSample

internal data class DebugLaunchOptions(
    val mode: String? = null,
    val demoTokyo: Boolean = false,
    val startMode: AppMode? = null,
) {
    fun tokyoSample() = LocationSample(
        elapsedRealtimeMillis = SystemClock.elapsedRealtime(),
        latitude = 35.6812,
        longitude = 139.7671,
        accuracyMeters = 5f,
        speedMps = 0f,
    )

    companion object {
        fun from(intent: Intent): DebugLaunchOptions {
            if (!BuildConfig.DEBUG) return DebugLaunchOptions()
            val mode = intent.getStringExtra("mode")
            val demo = intent.getStringExtra("demo")
            val start = intent.getStringExtra("startMode")
            Log.i("Aura3d", "mode=$mode demo=$demo startMode=$start")
            return DebugLaunchOptions(
                mode,
                demo == "tokyo",
                when (start) {
                    "holo" -> AppMode.HOLO
                    "ar" -> AppMode.AR
                    else -> null
                },
            )
        }
    }
}
