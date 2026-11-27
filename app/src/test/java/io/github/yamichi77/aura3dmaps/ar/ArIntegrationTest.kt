package io.github.yamichi77.aura3dmaps.ar

import androidx.xr.runtime.math.Vector3
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.ar.scene.FlightPath
import io.github.yamichi77.aura3dmaps.ar.scene.PinFlightKind
import io.github.yamichi77.aura3dmaps.ar.scene.tableToPerception
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.UserPin
import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.data.pins.isShownIn
import io.github.yamichi77.aura3dmaps.diorama.scene.yawPose
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.heading.NorthSource
import io.github.yamichi77.aura3dmaps.location.MotionState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArIntegrationTest {
    private val north = NorthEstimate(359.5, 3.0)
    private val tower = testPoi("tower", pointAt(500.0, 0.0), PoiCategory.TOWER, ground = 20.0)
    private val input = ArProjectionInput(tokyoStation, origin, north, NorthSource.WALKING, listOf(tower),
        AppMode.AR, null, 0, 12.0, null)

    @Test
    fun projectsOnlyAfterAccumulatedMovementHeadingOrInputChanges() {
        assertTrue(input.shouldProject(null))
        assertFalse(input.copy(position = pointAt(4.95, 0.0), eye = Vec3(1.0, 2.0, 3.0),
            north = NorthEstimate(0.49, 7.0)).shouldProject(input))
        assertTrue(input.copy(position = pointAt(5.01, 0.0)).shouldProject(input))
        assertTrue(input.copy(north = NorthEstimate(0.5, 3.0)).shouldProject(input))
        assertTrue(input.copy(pins = listOf(tower.copy(name = "renamed"))).shouldProject(input))
        assertTrue(input.copy(selectedPinId = tower.id).shouldProject(input))
        assertTrue(input.copy(mode = AppMode.HOLO).shouldProject(input))
        assertTrue(input.copy(floorOffsetMeters = 5).shouldProject(input))
        assertTrue(input.copy(northSource = NorthSource.VPS).shouldProject(input))
    }

    @Test
    fun pipelineUsesMslAndSelectedPinInDecluttering() = runTest {
        val overlap = tower.copy(id = "other", importance = 1.0)
        val pipeline = ArPipeline(ElevationModel(GroundElevation { null }))
        val result = pipeline.project(input.copy(pins = listOf(tower, overlap), selectedPinId = tower.id))
        assertEquals(listOf(tower.id, overlap.id), result.pins.visible.map { it.id })
        assertEquals(ElevationSource.GPS, result.elevations.getValue(tower.id).source)
        assertEquals(12.0, result.elevations.getValue(tower.id).eyeAltitudeMeters)
    }

    @Test
    fun capsRankedCandidatesBeforeResolvingElevationAndGroupsTheOverlap() = runTest {
        val low = (1..1_000).map { index ->
            tower.copy(id = "low-$index", position = pointAt(500.0 + index / 10.0, 0.0), importance = 0.2)
        }
        val top = tower.copy(id = "top", position = pointAt(800.0, 0.0), importance = 1.0)
        val outOfRange = top.copy(id = "too-far", position = pointAt(11_000.0, 0.0))
        val lookedUp = mutableSetOf<LatLng>()
        val pipeline = ArPipeline(ElevationModel(GroundElevation {
            lookedUp += it
            null
        }))
        val frame = pipeline.project(input.copy(pins = low + top + outOfRange))
        assertEquals(1_000, frame.placements.size)
        val cluster = frame.pins.visible.single()
        assertEquals(top.id, cluster.poi.id)
        assertEquals((listOf(top) + low.dropLast(1)).map { it.id }, cluster.clusterMembers.map { it.id })
        assertEquals(1_001, lookedUp.size) // Eye plus the 1,000 admitted candidates.
        assertFalse(low.last().position in lookedUp)
        assertFalse(outOfRange.position in lookedUp)
    }

    @Test
    fun holoFiltersByEnabledFlagAndLimitsOsmWhileArRetainsEveryPin() {
        val osm = (1..5).map { testPoi("osm:$it", source = PoiSource.OSM) }
        val imported = (1..2).map { testPoi("import:$it", source = PoiSource.IMPORT) }
        val users = listOf(UserPin("on", "on", tokyoStation, 0), UserPin("off", "off", tokyoStation, 0,
            showInRealSpace = false))
        val catalog = osm + imported + users.map { testPoi("user:${it.id}", source = PoiSource.USER) }
        val enabled = (osm.take(4) + imported.first()).associateBy { it.id }
        assertEquals(catalog, realSpacePins(AppMode.AR, catalog, users, enabled))
        assertEquals(listOf("osm:1", "osm:2", "osm:3", "import:1", "user:on"),
            realSpacePins(AppMode.HOLO, catalog, users, enabled).map { it.id })
    }

    @Test
    fun groupFiltersApplyToEveryCategoryAndAlwaysIncludePersonalPins() {
        val cafesAndFacilities = NearbyPoiCategory.entries.map { kind ->
            testPoi(kind.name, category = PoiCategory.OTHER).copy(nearbyCategory = kind)
        }
        val station = testPoi("station", category = PoiCategory.STATION)
        val sight = testPoi("sight", category = PoiCategory.TOWER)
        val personal = listOf(testPoi("user", source = PoiSource.USER), testPoi("import", source = PoiSource.IMPORT))
        val all = cafesAndFacilities + station + sight + personal
        val groups = mapOf(
            PinDisplayGroup.SIGHTS to listOf("WIKI", "sight"),
            PinDisplayGroup.STATIONS to listOf("station"),
            PinDisplayGroup.FOOD to listOf("FOOD"),
            PinDisplayGroup.SHOP to listOf("SHOP"),
            PinDisplayGroup.LODGING_PUBLIC to listOf("LODGING", "PUBLIC"),
        )
        for ((group, ids) in groups) {
            assertEquals(ids + listOf("user", "import"), all.filter { it.isShownIn(setOf(group)) }.map { it.id })
        }
        assertEquals(personal, all.filter { it.isShownIn(emptySet()) })
    }

    @Test
    fun flightStartsAtTransformedTableHeadAndFinishesOnTime() {
        val table = yawPose(90.0, Vec3(4.0, 2.0, -3.0))
        val point = tableToPerception(table, Vector3(0.25f, 0.05f, -0.5f))
        assertEquals(3.5, point.x.toDouble(), 1e-6)
        assertEquals(2.05, point.y.toDouble(), 1e-6)
        assertEquals(-3.25, point.z.toDouble(), 1e-6)
        val start = Vec3(point.x.toDouble(), point.y.toDouble(), point.z.toDouble())
        val finish = Vec3(0.0, 0.0, -30.0)
        val beam = FlightPath(start, finish, PinFlightKind.PLACED)
        assertEquals(start, beam.sample(-10).position)
        assertEquals(start + (finish - start) * 0.5, beam.sample(300).position)
        assertFalse(beam.sample(599).done)
        assertTrue(beam.sample(600).done)
        val mode = FlightPath(finish, start, PinFlightKind.MODE, 9.0, 1.0)
        assertEquals(7.75, mode.sample(225).scale, 1e-9)
        assertEquals(5.0, mode.sample(450).scale, 1e-9)
        assertFalse(mode.sample(899).done)
        assertTrue(mode.sample(900).done)
        assertEquals(start.z, mode.sample(900).position.z, 1e-9)
    }

    @Test
    fun cardTimeoutsAndFloorCycleMatchTheUiContract() {
        assertFalse(shouldCloseArCard(MotionState.STOPPED, 29_999))
        assertTrue(shouldCloseArCard(MotionState.STOPPED, 30_000))
        assertFalse(shouldCloseArCard(MotionState.WALKING, 9_999))
        assertTrue(shouldCloseArCard(MotionState.WALKING, 10_000))
        assertTrue(shouldCloseArCard(MotionState.FAST, 0))
        assertEquals(listOf(0, 5, 10, 20, 50, 0), generateSequence(0, ::nextFloorOffset).take(6).toList())
    }

}
