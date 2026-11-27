package io.github.yamichi77.aura3dmaps.app

import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.location.LocationSample
import io.github.yamichi77.aura3dmaps.location.MotionState

sealed interface NorthStatus {
    data object Unset : NorthStatus
    data class Vps(val uncertaintyDegrees: Double) : NorthStatus
    data object Demo : NorthStatus
    data class Walking(val uncertaintyDegrees: Double) : NorthStatus
}

enum class DataStatus { OK, LINK, OFFLINE }

data class AppState(
    val mode: AppMode = AppMode.HOLO,
    val location: LocationSample? = null,
    val motion: MotionState = MotionState.NO_FIX,
    val north: NorthStatus = NorthStatus.Unset,
    val data: DataStatus = DataStatus.OFFLINE,
    val selectedPinId: String? = null,
    val holoNoFix: Boolean = false,
    val floorOffsetMeters: Int = 0,
    val elevationStatus: String? = null,
    val visiblePinGroups: Set<PinDisplayGroup> = PinDisplayGroup.startup,
) {
    val position: LatLng? get() = location?.let { LatLng(it.latitude, it.longitude) }
    val accuracyMeters: Float? get() = location?.accuracyMeters
    val hiddenForSpeed: Boolean get() = motion == MotionState.FAST
}
