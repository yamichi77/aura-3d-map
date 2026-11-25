package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.UserPin

import io.github.yamichi77.aura3dmaps.diorama.scene.HoloController
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.heading.NorthSource
import kotlin.math.abs

internal data class ArProjectionInput(
    val position: LatLng,
    val eye: Vec3,
    val north: NorthEstimate,
    val northSource: NorthSource,
    val pins: List<Poi>,
    val mode: AppMode,
    val selectedPinId: String?,
    val floorOffsetMeters: Int,
    val gpsMslAltitudeMeters: Double?,
    val vpsMslAltitudeMeters: Double?,
) {
    fun shouldProject(previous: ArProjectionInput?): Boolean = previous == null ||
        GeoMath.distanceMeters(previous.position, position) >= 5.0 ||
        abs(relativeBearing(north.offsetDegrees, previous.north.offsetDegrees)) >= 1.0 ||
        pins != previous.pins || selectedPinId != previous.selectedPinId ||
        mode != previous.mode || floorOffsetMeters != previous.floorOffsetMeters ||
        northSource != previous.northSource ||
        (vpsMslAltitudeMeters == null) != (previous.vpsMslAltitudeMeters == null) ||
        (gpsMslAltitudeMeters == null) != (previous.gpsMslAltitudeMeters == null)
}

internal data class ArProjectionFrame(
    val input: ArProjectionInput,
    val pins: DeclutteredPins,
    val placements: List<ArPinPlacement>,
    val elevations: Map<String, PinElevation>,
)

internal class ArPipeline(private val elevations: ElevationModel, demoTokyo: Boolean = false) {
    // Keep both landmarks in the demo despite the dense POIs around Tokyo Station.
    private val priorityPinIds = if (demoTokyo) DemoDataset.TOKYO_AR_LANDMARK_IDS else emptySet()

    suspend fun project(input: ArProjectionInput): ArProjectionFrame {
        val heights = elevations.resolve(
            input.position, input.pins, input.floorOffsetMeters, input.vpsMslAltitudeMeters, input.gpsMslAltitudeMeters,
        )
        val placements = ArProjection.place(input.pins, ArFix(input.position, input.eye, input.north, heights))
        return ArProjectionFrame(input, PinDeclutter.select(placements, input.selectedPinId, priorityPinIds), placements, heights)
    }
}

internal fun realSpacePins(
    mode: AppMode,
    catalog: List<Poi>,
    saved: List<UserPin>,
    enabled: Map<String, Poi>,
): List<Poi> {
    if (mode == AppMode.AR) return (catalog + enabled.values).distinctBy(Poi::id)
    val userIds = saved.filter(UserPin::showInRealSpace).mapTo(mutableSetOf()) { "user:${it.id}" }
    val extraIds = enabled.values.filter { it.source == PoiSource.IMPORT }.mapTo(mutableSetOf(), Poi::id)
    enabled.values.filter { it.source == PoiSource.OSM || it.source == PoiSource.DEMO }
        .take(HoloController.OSM_LIMIT).mapTo(extraIds, Poi::id)
    return (catalog + enabled.values).distinctBy(Poi::id).filter { it.id in userIds || it.id in extraIds }
}
