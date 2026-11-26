package io.github.yamichi77.aura3dmaps.diagnostics

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import io.github.yamichi77.aura3dmaps.BuildConfig
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.diorama.input.PlatePitch
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloViewState
import io.github.yamichi77.aura3dmaps.location.LocationSample

internal data class DebugLaunchOptions(
    val mode: String? = null,
    val demoTokyo: Boolean = false,
    val startMode: AppMode? = null,
    val holoRadius: Int = 300,
    val holoRotation: Double = 0.0,
    val useVertexColors: Boolean = true,
    val platePitch: PlatePitch = PlatePitch.FLAT,
    val worldUiProbe: Boolean = false,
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
            val worldUiProbe = intent.getBooleanExtra("worldUiProbe", false)
            val probe = if (worldUiProbe) " worldUiProbe=true" else ""
            Log.i("Aura3d", "mode=$mode demo=$demo startMode=$start$probe")
            return DebugLaunchOptions(
                mode,
                demo == "tokyo" || mode == "artest" || mode == "modeswitch" || worldUiProbe,
                when {
                    mode == "modeswitch" -> AppMode.HOLO
                    mode == "artest" || start == "ar" || worldUiProbe -> AppMode.AR
                    start == "holo" -> AppMode.HOLO
                    else -> null
                },
                intent.getIntExtra("holoRadius", 300).takeIf { it in HoloViewState.RADII } ?: 300,
                intent.getFloatExtra("holoRotation", 0f).takeIf(Float::isFinite)?.toDouble() ?: 0.0,
                intent.getBooleanExtra("vertexColors", true),
                if (intent.getStringExtra("platePitch") == "tilted") PlatePitch.TILTED else PlatePitch.FLAT,
                worldUiProbe,
            )
        }
    }
}
