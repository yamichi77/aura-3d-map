package io.github.yamichi77.aura3dmaps.app

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import io.github.yamichi77.aura3dmaps.ar.nextFloorOffset
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.heading.HeadPose
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloController
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.location.LocationRepository
import io.github.yamichi77.aura3dmaps.location.LocationSample
import io.github.yamichi77.aura3dmaps.location.MotionClassifier
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.location.MotionThresholds
import io.github.yamichi77.aura3dmaps.location.androidDistanceCalculator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Changes are applied on the main thread. */
class ModeController(
    private val settings: AppSettings,
    startMode: AppMode? = null,
    private val persistMode: Boolean = true,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        AppState(mode = startMode ?: settings.lastMode, floorOffsetMeters = settings.floorOffsetMeters,
            visiblePinGroups = settings.visiblePinGroups),
    )
    val state: StateFlow<AppState> = mutableState.asStateFlow()

    internal var holoController: HoloController? = null

    private val mutableHeadPose = MutableStateFlow<HeadPose?>(null)
    internal val headPose = mutableHeadPose.asStateFlow()
    private val motionClassifier = MotionClassifier(androidDistanceCalculator)
    private var lastLocation: LocationSample? = null
    internal var lastKnownPosition: LatLng? = null
        private set

    fun setMode(mode: AppMode) {
        if (state.value.mode == mode) return
        if (persistMode) settings.lastMode = mode
        mutableState.update { it.copy(mode = mode) }
    }

    fun updateLocation(location: LocationSample?, motion: MotionState) {
        if (location != null) lastKnownPosition = LatLng(location.latitude, location.longitude)
        mutableState.update { it.copy(location = location, motion = motion) }
    }

    internal suspend fun observeLocation(repository: LocationRepository?) {
        if (repository == null) lastKnownPosition = null
        val ticks = flow {
            while (true) {
                emit(Unit)
                delay(1_000)
            }
        }
        val events = repository?.sessionEvents(ticks)?.catch {
            if (it !is SecurityException) throw it
            lastLocation = null
            lastKnownPosition = null
            emitAll(ticks.map { null })
        } ?: ticks.map { null }
        events.collect { sample ->
            val now = SystemClock.elapsedRealtime()
            if (sample != null && sample.elapsedRealtimeMillis > (lastLocation?.elapsedRealtimeMillis ?: -1)) {
                lastLocation = sample
            }
            val motion = if (sample == null) motionClassifier.onTick(now) else motionClassifier.onLocation(sample, now)
            val fix = lastLocation?.takeIf { repository != null && MotionThresholds.hasFix(it, now) }
            updateLocation(fix, motion)
        }
    }

    internal fun updateHeadPose(pose: HeadPose?) {
        mutableHeadPose.value = pose
    }

    fun updateNorth(north: NorthStatus) {
        mutableState.update { it.copy(north = north) }
    }

    internal fun cycleFloorOffset() {
        val offset = nextFloorOffset(state.value.floorOffsetMeters)
        settings.floorOffsetMeters = offset
        mutableState.update { it.copy(floorOffsetMeters = offset) }
    }

    internal fun togglePinGroup(group: PinDisplayGroup) {
        val visible = state.value.visiblePinGroups
        val next = if (group in visible) visible - group else visible + group
        settings.visiblePinGroups = next
        mutableState.update { it.copy(visiblePinGroups = next) }
    }

    internal fun updateElevationStatus(source: String?) {
        mutableState.update { it.copy(elevationStatus = source) }
    }

    fun updateDataStatus(data: DataStatus) {
        mutableState.update { it.copy(data = data) }
    }

    internal fun updateHoloNoFix(noFix: Boolean) {
        mutableState.update { it.copy(holoNoFix = noFix) }
    }

    fun selectPin(id: String?) {
        mutableState.update { it.copy(selectedPinId = id) }
    }
}
