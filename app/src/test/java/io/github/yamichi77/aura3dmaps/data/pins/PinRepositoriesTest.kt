package io.github.yamichi77.aura3dmaps.data.pins

import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinRepositoriesTest {
    @get:Rule val directory = TemporaryFolder()
    private val points = """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","geometry":{"type":"Point","coordinates":[0.001,0.002]},"properties":{"name":"試験点","description":"説明","height":"150 ft"}},
          {"type":"Feature","geometry":{"type":"LineString","coordinates":[[0,0],[1,1]]},"properties":{"name":"試験線"}},
          null,
          {"type":"Feature","geometry":{"type":"Point","coordinates":[0,91]},"properties":{"name":"壊れた位置"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[1,2]},"properties":{"name":"試験点2","height":25}}
        ]}
    """.trimIndent()

    @Test
    fun addsFillsNumberGapsRenamesChangesVisibilityDeletesAndReloads() = runBlocking {
        val pins = UserPinRepository(directory.root)
        val first = pins.add(LatLng(0.0, 0.0))
        val second = pins.add(LatLng(0.001, 0.0))
        assertEquals("PIN 01", first.name)
        assertEquals("PIN 02", second.name)
        assertTrue(first.showInRealSpace)
        assertTrue(pins.rename(first.id, "試験地点"))
        val third = pins.add(LatLng(0.002, 0.0))
        assertEquals("PIN 01", third.name)
        assertTrue(pins.setShowInRealSpace(first.id, false))
        assertTrue(pins.delete(second.id))
        assertFalse(pins.delete(second.id))
        val reopened = UserPinRepository(directory.root)
        assertEquals(pins.pins.value, reopened.pins.value)
        assertEquals("試験地点", reopened.pins.value.first().name)
        assertFalse(reopened.pins.value.first().showInRealSpace)
        assertEquals("PIN 02", reopened.add(LatLng(0.003, 0.0)).name)
    }

    @Test
    fun unreadablePinFileIsPreservedOnEdit() = runBlocking {
        val file = directory.root.resolve("pins.json").apply { writeText("[{\"id\":") }
        val repository = UserPinRepository(directory.root)
        val failure = runCatching { repository.add(LatLng(0.0, 0.0)) }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertEquals("[{\"id\":", file.readText())
    }

    @Test
    fun importsPointsSkipsMalformedFeaturesAndCombinesSources() = runBlocking {
        val pins = UserPinRepository(directory.root)
        val user = pins.add(LatLng(0.0, 0.0))
        val files = directory.newFolder("external")
        val importDir = files.resolve("pins").apply { mkdir() }
        importDir.resolve("test.geojson").writeText(points)
        importDir.resolve("ignored.txt").writeText(points)
        val warnings = mutableListOf<String>()
        val importer = PinImport(files) { warnings += it }
        val imported = importer.load()
        assertEquals(2, imported.size)
        assertEquals(3, warnings.size)
        assertEquals(PoiSource.IMPORT, imported.first().source)
        assertEquals(PoiCategory.IMPORTED, imported.first().category)
        assertEquals(0.9, imported.first().importance, 0.0001)
        assertEquals(LatLng(0.002, 0.001), imported.first().position)
        assertEquals(45.72, imported.first().heightMeters!!, 0.0001)
        assertEquals("説明", imported.first().tags["description"])

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            val catalog = PinCatalog(pins, MutableStateFlow(imported), scope)
            val osm = imported.first().copy(id = "osm:node:1", source = PoiSource.OSM)
            catalog.replaceOsmPois(listOf(osm, osm))
            val snapshot = withTimeout(5_000) { catalog.all().first { it.size == 4 } }
            assertEquals(4, snapshot.map { it.id }.distinct().size)
            val userPoi = catalog.find("user:${user.id}")
            assertNotNull(userPoi)
            assertEquals(PoiCategory.USER, userPoi!!.category)
            assertEquals(1.0, userPoi.importance, 0.0001)
            assertEquals(listOf(userPoi), catalog.near(user.position, 10.0))
        } finally {
            scope.cancel()
        }
    }
}
