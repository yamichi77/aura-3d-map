package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.UserPin
import io.github.yamichi77.aura3dmaps.data.osm.PoiClassifier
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
    val eligibleCounts: Map<String, Int>,
)

internal fun Poi.categoryName() = nearbyCategory?.name ?: category.name

internal class ArPipeline(private val elevations: ElevationModel, demoTokyo: Boolean = false) {
    // Keep both landmarks in the demo despite the dense POIs around Tokyo Station.
    private val priorityPinIds = if (demoTokyo) DemoDataset.TOKYO_AR_LANDMARK_IDS else emptySet()

    suspend fun project(input: ArProjectionInput, logStage: ((String, Long) -> Unit)? = null): ArProjectionFrame {
        var started = System.nanoTime()
        val eligible = if (input.mode == AppMode.AR) rankedCandidates(input) else input.pins
        val candidates = if (input.mode == AppMode.AR) eligible.take(MAX_CANDIDATES) else eligible
        logStage?.invoke("rank", System.nanoTime() - started)
        started = System.nanoTime()
        val heights = elevations.resolve(
            input.position, candidates, input.floorOffsetMeters, input.vpsMslAltitudeMeters, input.gpsMslAltitudeMeters,
        )
        logStage?.invoke("elevation", System.nanoTime() - started)
        started = System.nanoTime()
        val placements = ArProjection.place(candidates, ArFix(input.position, input.eye, input.north, heights))
        logStage?.invoke("projection", System.nanoTime() - started)
        started = System.nanoTime()
        val pins = PinDeclutter.select(placements, input.selectedPinId, priorityPinIds, cluster = input.mode == AppMode.AR)
        logStage?.invoke("declutter", System.nanoTime() - started)
        return ArProjectionFrame(input, pins, placements, heights, eligible.groupingBy { it.categoryName() }.eachCount())
    }

    private fun rankedCandidates(input: ArProjectionInput): List<Poi> = input.pins.asSequence()
        .filter(PoiClassifier::isArCandidate)
        .mapNotNull { poi ->
            val distance = ArProjection.distanceMeters(input.position, poi.position)
            if (!ArProjection.inRange(poi, distance)) return@mapNotNull null
            val score = PinDeclutter.score(poi, distance, input.selectedPinId, priorityPinIds)
            poi to score
        }
        .sortedWith(compareByDescending<Pair<Poi, Double>> { it.second }.thenBy { it.first.id })
        .map { it.first }.toList()

    companion object {
        const val MAX_CANDIDATES = 1_000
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
    enabled.values.filter { it.source == PoiSource.OSM || it.source == PoiSource.DEMO || it.source == PoiSource.WIKI }
        .take(HoloController.OSM_LIMIT).mapTo(extraIds, Poi::id)
    return (catalog + enabled.values).distinctBy(Poi::id).filter { it.id in userIds || it.id in extraIds }
}
