package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaProjection
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.input.centerAfterDrag
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PinPlaced(val pinId: String, val tableHeadPosition: Vec3)

internal class HoloController(initial: HoloViewState, private var waitingForFirstFix: Boolean = false) {
    private var manuallyCentered = false
    private val mutableView = MutableStateFlow(initial)
    val view = mutableView.asStateFlow()
    private val mutableRealSpace = MutableStateFlow<Map<String, Poi>>(emptyMap())
    val realSpace = mutableRealSpace.asStateFlow()
    val realSpaceNorthMissing = MutableStateFlow(false)
    val pendingRealSpacePins = mutableMapOf<String, Long>()
    private val placements = MutableSharedFlow<PinPlaced>(extraBufferCapacity = 1)
    val pinPlaced = placements.asSharedFlow()

    fun changeRadius(zoomIn: Boolean) = update {
        val radii = HoloViewState.RADII
        val index = radii.indexOf(it.radiusMeters) + if (zoomIn) -1 else 1
        it.copy(radiusMeters = radii[index.coerceIn(radii.indices)], cluster = emptyList())
    }

    fun rotate(clockwise: Boolean) = update {
        // Positive T3 rotation moves north to the left on the physical table.
        it.copy(rotationDegrees = (it.rotationDegrees + if (clockwise) -15 else 15) % 360)
    }

    fun north() = update { it.copy(rotationDegrees = 0.0) }

    fun currentLocation(position: LatLng?) {
        if (position != null) manuallyCentered = true
        update { if (position == null) it.copy(noFix = true) else it.copy(center = position, noFix = false, cluster = emptyList()) }
    }

    fun positionAvailable(position: LatLng) {
        val firstFix = waitingForFirstFix
        waitingForFirstFix = false
        update {
            if (firstFix && !manuallyCentered && it.drag == null) it.copy(center = position, noFix = false)
            else it.copy(noFix = false)
        }
    }

    fun pick(poi: Poi) = select(poi.takeUnless { it.id == view.value.selectedPin?.id })

    fun select(poi: Poi?) = update { it.copy(selectedPin = poi, cluster = emptyList()) }

    fun openCluster(members: List<Poi>) = update { state ->
        require(members.size >= 3)
        val radii = HoloViewState.RADII
        val index = radii.indexOf(state.radiusMeters)
        if (index == 0) state.copy(selectedPin = null, cluster = members)
        else {
            manuallyCentered = true
            state.copy(center = members.first().position, radiusMeters = radii[index - 1],
                selectedPin = null, cluster = emptyList())
        }
    }

    fun centerOnSelection() = update { state ->
        state.selectedPin?.let {
            manuallyCentered = true
            state.copy(center = it.position, noFix = false)
        } ?: state
    }

    fun drag(displacement: Vec2, rotationDegrees: Double = view.value.rotationDegrees) =
        update { it.copy(drag = HoloDrag(displacement, rotationDegrees), pan = null, cluster = emptyList()) }

    fun endDrag(commit: Boolean) = update {
        if (commit && it.drag != null) manuallyCentered = true
        val center = if (commit) it.displayCenter() else it.center
        it.copy(center = center, drag = null, pan = if (center != it.center) HoloPanTiming() else null)
    }

    fun canToggle(poi: Poi): Boolean =
        !poi.countsTowardLimit() || poi.id in realSpace.value ||
            realSpace.value.values.count { it.countsTowardLimit() } < OSM_LIMIT

    fun toggleExtraPin(poi: Poi): Boolean {
        if (poi.source == PoiSource.USER || !canToggle(poi)) return false
        val active = realSpace.value
        mutableRealSpace.value = if (poi.id in active) active - poi.id else active + (poi.id to poi)
        return true
    }

    suspend fun deletePin(poi: Poi, delete: suspend (String) -> Boolean): Boolean {
        if (poi.source != PoiSource.USER || !delete(poi.id.removePrefix("user:"))) return false
        update { if (it.selectedPin?.id == poi.id) it.copy(selectedPin = null) else it }
        return true
    }

    fun placed(event: PinPlaced) {
        placements.tryEmit(event)
    }

    private fun Poi.countsTowardLimit() = source == PoiSource.OSM || source == PoiSource.DEMO || source == PoiSource.WIKI

    private inline fun update(transform: (HoloViewState) -> HoloViewState) {
        val previous = mutableView.value
        val next = transform(previous)
        mutableView.value = if (next.pan === previous.pan &&
            (next.center != previous.center || next.radiusMeters != previous.radiusMeters)) next.copy(pan = null) else next
    }

    companion object {
        const val OSM_LIMIT = 3
    }
}

internal fun HoloViewState.displayCenter(): LatLng =
    drag?.let { DioramaProjection(geometryView().copy(rotationDegrees = it.rotationDegrees))
        .centerAfterDrag(it.displacement) } ?: center
