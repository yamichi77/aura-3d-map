package io.github.yamichi77.aura3dmaps.app

import android.content.Context
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup

class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("aura_3d_maps", Context.MODE_PRIVATE)

    var lastMode: AppMode
        get() = AppMode.entries.firstOrNull { it.name == prefs.getString("last_mode", null) } ?: AppMode.HOLO
        set(value) = prefs.edit().putString("last_mode", value.name).apply()

    var floorOffsetMeters: Int
        get() = prefs.getInt("floor_offset_meters", 0).takeIf { it in floorOffsetsMeters } ?: 0
        set(value) {
            require(value in floorOffsetsMeters)
            prefs.edit().putInt("floor_offset_meters", value).apply()
        }

    var visiblePinGroups: Set<PinDisplayGroup>
        get() {
            val saved = prefs.getStringSet("visible_pin_groups", null) ?: return PinDisplayGroup.all
            return PinDisplayGroup.entries.filterTo(mutableSetOf()) { it.name in saved }
        }
        set(value) = prefs.edit().putStringSet("visible_pin_groups", value.mapTo(mutableSetOf()) { it.name }).apply()

    // Persistence follows aura-walk-info/safety/SafetyNotice.kt.
    var noticeShown: Boolean
        get() = prefs.getBoolean("notice_shown", false)
        set(value) = prefs.edit().putBoolean("notice_shown", value).apply()

    val hasVpsConsentAnswer: Boolean
        get() = prefs.contains("vps_consent")

    var vpsConsent: Boolean
        get() = prefs.getBoolean("vps_consent", false)
        set(value) = prefs.edit().putBoolean("vps_consent", value).apply()

    companion object {
        val floorOffsetsMeters = listOf(0, 5, 10, 20, 50)
    }
}
