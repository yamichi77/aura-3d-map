package io.github.yamichi77.aura3dmaps.data

import io.github.yamichi77.aura3dmaps.data.address.AddressParts
import io.github.yamichi77.aura3dmaps.data.address.ReverseGeocoder
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.osm.MapFeaturesCodec
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaSummaryClient
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaSummarySource
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataDate
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataDetails
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataCount
import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PinDetailsRepositoryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val poi = Poi(
        "osm:node:1", "試験施設", LatLng(0.0, 0.0), PoiCategory.LANDMARK,
        null, null, null, 0.8,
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
        assertFalse(local.elevationFromGsi)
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
        assertTrue(online.elevationFromGsi)
    }

    @Test
    fun usesSitelinkWithoutJapaneseTagAndKeepsSummaryWhenPhotoFails() = runBlocking {
        val summaryTags = mutableListOf<String?>()
        val item = WikidataDetails(description = "資料の説明", japaneseArticle = "試験 / 地点", image = "Sample.jpg")
        val repository = PinDetailsRepository(
            ReverseGeocoder { _, _ -> null },
            WikipediaSummarySource {
                summaryTags += it
                "要約"
            },
            { _, _ -> null },
            wikidata = {
                assertEquals("Q123", it)
                item
            },
            commonsPhoto = {
                assertEquals("Sample.jpg", it)
                throw IOException("Commons failure")
            },
        )
        val local = repository.details(poi.copy(tags = poi.tags - "wikipedia" + ("wikidata" to "Q123")))
        assertEquals("要約", local.description)
        assertEquals("Wikipedia（CC BY-SA）", local.descriptionSource)
        assertTrue(local.wikipediaArticleUrl!!.endsWith("_%2F_%E5%9C%B0%E7%82%B9"))
        assertNull(local.photo)
        assertEquals(item, local.wikidata)

        val wikiPin = poi.copy(id = "wiki:999", tags = mapOf("wikipedia" to "ja:既存の記事"))
        assertEquals("要約", repository.details(wikiPin).description)
        assertEquals(listOf("ja:試験 / 地点", "ja:既存の記事"), summaryTags)
    }

    @Test
    fun usesWikidataDescriptionAndOsmFactsWhenSummaryIsUnavailable() = runBlocking {
        val tags = mapOf(
            "wikidata" to "Q123", "wikipedia" to "ja:記事", "start_date" to "1995-04-30",
            "building:levels" to "4", "operator" to "OSM 運営元", "architect" to "OSM 設計者",
            "heritage" to "2", "heritage:operator" to "OSM 指定元", "phone" to "050-0000-0000",
            "cuisine" to "soba;udon",
        )
        assertEquals(tags, MapFeaturesCodec.retainedPoiTags(tags + ("unrelated" to "discard")))
        val repository = PinDetailsRepository(
            ReverseGeocoder { _, _ -> null },
            WikipediaSummarySource { throw IOException("Wikipedia failure") },
            { _, _ -> null },
            wikidata = {
                WikidataDetails(
                    description = "項".repeat(121), opening = WikidataDate(1996, null, null),
                    architects = listOf("Wikidata 設計者"),
                )
            },
        )
        val details = repository.details(poi.copy(tags = tags))
        assertEquals("項".repeat(120) + "…", details.description)
        assertTrue(details.descriptionShortened)
        assertEquals("Wikidata", details.descriptionSource)
        assertNull(details.wikipediaArticleUrl)
        assertEquals("soba・udon", details.osmCuisine)
        assertEquals(listOf("開業 1996年", "地上階数 4 階", "設計者 Wikidata 設計者", "運営者 OSM 運営元",
            "指定 2・OSM 指定元", "電話 050-0000-0000"), details.facts().map { it.text })
    }

    @Test
    fun fillsUnusedFactSlotsWithTrafficAndContactDataInOrder() = runBlocking {
        val item = WikidataDetails(
            owners = listOf("所有元"),
            ridership = WikidataCount(12_345.toBigDecimal(), WikidataDate(2023, null, null)),
            visitors = WikidataCount(500.toBigDecimal(), WikidataDate(2024, null, null)),
            lines = listOf("試験線"),
        )
        val repository = PinDetailsRepository(
            ReverseGeocoder { _, _ -> null }, WikipediaSummarySource { null }, { _, _ -> 10.0 }, wikidata = { item },
        )
        val details = repository.details(poi.copy(tags = poi.tags + mapOf("wikidata" to "Q123", "phone" to "000")))
        assertEquals(listOf("所有者 所有元", "利用者数 12,345 人（2023年）", "来場者数 500 人（2024年）", "接続路線 試験線",
            "営業時間 24/7", "電話 000"), details.facts().map { it.text })
    }
}
