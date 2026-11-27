package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.location.MotionState

internal fun nextFloorOffset(meters: Int): Int {
    val values = AppSettings.floorOffsetsMeters
    return values[(values.indexOf(meters) + 1) % values.size]
}

internal fun shouldCloseArCard(motion: MotionState, idleMillis: Long) =
    motion == MotionState.FAST || idleMillis >= if (motion == MotionState.WALKING) 10_000L else 30_000L

internal data class ArClusterList(val id: String, val members: List<ArPinPlacement>) {
    fun member(id: String): ArPinPlacement? = members.firstOrNull { it.id == id }
}
