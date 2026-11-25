package io.github.yamichi77.aura3dmaps.data

import io.github.yamichi77.aura3dmaps.data.address.AddressParts
import io.github.yamichi77.aura3dmaps.data.address.ReverseGeocoder
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaSummaryClient
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaSummarySource
import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinDetailsRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val poi = Poi(
        "osm:node:1", "試験施設", LatLng(0.0, 0.0), PoiCategory.LANDMARK,
        null, false, null, 0.8,
        mapOf(
            "wikipedia" to "ja:試験 / 地点", "addr:city" to "架空区", "addr:street" to "架空町",
            "description" to "𠮷".repeat(121), "ele" to "-2.5 m", "opening_hours" to "24/7",
            "website" to "https://example.invalid",
        ),
        PoiSource.OSM,
    )

    @Test
    fun readsJapaneseExtractEncodesPathAndCachesForSevenDays() = runBlocking {
        assertEquals("試験の説明", WikipediaSummaryClient.parseSummary("""{"extract":"試験の説明","title":"試験"}"""))
        assertNull(WikipediaSummaryClient.parseSummary("""{"extract":null}"""))
        val clock = object : Clock {
            var now = 1_700_000_000_000L
            override fun nowMillis() = now
            override suspend fun sleep(millis: Long) = Unit
        }
        var fetches = 0
        fun client() = WikipediaSummaryClient(temporary.root, "test", clock) { url, _ ->
            assertEquals("ja.wikipedia.org", url.host)
            assertTrue(url.path.endsWith("%20%2F%20%E5%9C%B0%E7%82%B9"))
            """{"extract":"説明 ${++fetches}"}"""
        }
        val wiki = client()
        assertNull(wiki.summary("en:Example"))
        assertEquals("説明 1", wiki.summary(poi.tags["wikipedia"]))
        assertEquals("説明 1", wiki.summary(poi.tags["wikipedia"]))
        assertEquals("説明 1", client().summary(poi.tags["wikipedia"]))
        clock.now += 8 * 24 * 60 * 60 * 1_000L
        assertEquals("説明 2", wiki.summary(poi.tags["wikipedia"]))
    }

    @Test
    fun keepsFallbackAddressDescriptionElevationAndOtherFieldsWhenLookupsFail() = runBlocking {
        val repository = PinDetailsRepository(
            ReverseGeocoder { _, _ -> throw IOException("Geocoder failure") },
            WikipediaSummarySource { throw IOException("Wikipedia failure") },
            { _, _ -> throw IOException("DEM failure") },
        )
        val local = repository.details(poi)
        assertEquals("架空区 架空町", local.address)
        assertEquals("𠮷".repeat(120) + "…", local.description)
        assertEquals("© OpenStreetMap contributors", local.descriptionSource)
        assertEquals(-2.5, local.groundElevationMeters!!, 0.0001)
        assertEquals("24/7", local.openingHours)
        assertEquals("https://example.invalid", local.website)

        val online = PinDetailsRepository(
            ReverseGeocoder { _, _ -> AddressParts("架空県", "実験市", "試験町", "２丁目") },
            WikipediaSummarySource { "別の説明" },
            { _, demo -> if (demo) 7.0 else null },
        ).details(poi, demo = true)
        assertEquals("架空県実験市試験町2丁目", online.address)
        assertEquals("別の説明", online.description)
        assertEquals("Wikipedia（CC BY-SA）", online.descriptionSource)
        assertEquals(7.0, online.groundElevationMeters!!, 0.0001)
    }
}
