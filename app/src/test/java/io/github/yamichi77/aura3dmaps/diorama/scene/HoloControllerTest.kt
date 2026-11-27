package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HoloControllerTest {
    private val center = LatLng(35.6812, 139.7671)
    private val fix = LatLng(35.6800, 139.7650)
    private val controller = HoloController(HoloViewState(center))

    @Test
    fun clusterZoomsOneStepThenOpensTheListAndCanSelectAMember() {
        val members = List(3) { Poi("$it", "試験 $it", fix, PoiCategory.BUILDING, null, null,
            null, 0.9, source = PoiSource.DEMO) }
        controller.openCluster(members)
        assertEquals(fix, controller.view.value.center)
        assertEquals(150, controller.view.value.radiusMeters)
        assertTrue(controller.view.value.cluster.isEmpty())
        controller.openCluster(members)
        assertEquals(members, controller.view.value.cluster)
        controller.select(members.last())
        assertEquals(members.last(), controller.view.value.selectedPin)
        assertTrue(controller.view.value.cluster.isEmpty())
    }

    @Test
    fun cyclesAndClampsRadiusChangesAndRotatesInBothDirections() {
        controller.changeRadius(zoomIn = true)
        controller.changeRadius(zoomIn = true)
        assertEquals(150, controller.view.value.radiusMeters)
        controller.changeRadius(zoomIn = false)
        assertEquals(300, controller.view.value.radiusMeters)
        controller.changeRadius(zoomIn = false)
        controller.changeRadius(zoomIn = false)
        assertEquals(600, controller.view.value.radiusMeters)
        controller.rotate(clockwise = true)
        assertEquals(-15.0, controller.view.value.rotationDegrees, 0.0)
        controller.rotate(clockwise = false)
        controller.rotate(clockwise = false)
        assertEquals(15.0, controller.view.value.rotationDegrees, 0.0)
        controller.north()
        assertEquals(0.0, controller.view.value.rotationDegrees, 0.0)
    }

    @Test
    fun handlesLocationAndCommitsOrCancelsDrag() {
        controller.currentLocation(null)
        assertTrue(controller.view.value.noFix)
        assertEquals(center, controller.view.value.center)
        controller.currentLocation(fix)
        assertFalse(controller.view.value.noFix)
        assertEquals(fix, controller.view.value.center)
        controller.drag(Vec2(0.04, 0.01))
        assertEquals(fix, controller.view.value.center)
        controller.endDrag(commit = false)
        assertNull(controller.view.value.drag)
        assertEquals(fix, controller.view.value.center)
        controller.drag(Vec2(0.04, 0.01))
        val displayed = controller.view.value.displayCenter()
        controller.endDrag(commit = true)
        assertEquals(displayed, controller.view.value.center)
        assertNull(controller.view.value.drag)
    }

    @Test
    fun picksAgainToCloseAndCanCenterOnTheSelection() {
        val pin = pin("station")
        controller.pick(pin)
        assertEquals(pin, controller.view.value.selectedPin)
        controller.centerOnSelection()
        assertEquals(fix, controller.view.value.center)
        controller.pick(pin)
        assertNull(controller.view.value.selectedPin)
        controller.pick(pin)
        controller.select(null)
        assertNull(controller.view.value.selectedPin)
    }

    @Test
    fun threeOsmPinsCanBeOnAlongsideImportedPinsAndCanBeToggledOff() {
        repeat(3) { assertTrue(controller.toggleExtraPin(pin("osm:$it"))) }
        val fourth = pin("osm:3")
        assertFalse(controller.canToggle(fourth))
        assertFalse(controller.toggleExtraPin(fourth))
        assertTrue(controller.toggleExtraPin(pin("import:1", PoiSource.IMPORT)))
        assertTrue(controller.toggleExtraPin(pin("osm:1")))
        assertTrue(controller.toggleExtraPin(fourth))
        assertEquals(setOf("osm:0", "osm:2", "osm:3", "import:1"), controller.realSpace.value.keys)
    }

    @Test
    fun deletesOnlySavedUserPinsAndClosesAfterSuccess() = runTest {
        val user = pin("user:saved", PoiSource.USER)
        controller.select(user)
        assertFalse(controller.deletePin(pin("osm:1")) { error("Only the user repository is writable") })
        assertFalse(controller.deletePin(user) { false })
        assertEquals(user, controller.view.value.selectedPin)
        assertTrue(controller.deletePin(user) {
            assertEquals("saved", it)
            true
        })
        assertNull(controller.view.value.selectedPin)
    }

    private fun pin(id: String, source: PoiSource = PoiSource.OSM) =
        Poi(id, "Station", fix, PoiCategory.STATION, null, null, null, 0.7, source = source)
}
