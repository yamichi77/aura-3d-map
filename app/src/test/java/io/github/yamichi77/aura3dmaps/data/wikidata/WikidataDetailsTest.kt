package io.github.yamichi77.aura3dmaps.data.wikidata

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import java.math.BigDecimal
import java.net.URLDecoder
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WikidataDetailsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun readsClaimsAndDatesAndResolvesJapaneseThenEnglishLabels() = runBlocking {
        val item = JSONObject().put("descriptions", labels("日本語の説明", "English description"))
            .put("sitelinks", JSONObject().put("jawiki", JSONObject().put("title", "試験施設")))
            .put("claims", JSONObject()
                .put("P31", JSONArray(listOf(reference("Q2", "preferred"), reference("Q9"))))
                .put("P571", JSONArray(listOf(claim("time", date("+1958-00-00T00:00:00Z", 9)))))
                .put("P1619", JSONArray(listOf(claim("time", date("+1958-12-23T00:00:00Z", 11)))))
                .put("P1101", JSONArray(listOf(claim("quantity", quantity("+900", "Q11573"), "preferred"),
                    claim("quantity", quantity("+9")))))
                .put("P84", JSONArray(listOf(reference("Q3"), reference("Q99"))))
                .put("P137", JSONArray(listOf(reference("Q4"))))
                .put("P127", JSONArray(listOf(reference("Q5"))))
                .put("P1435", JSONArray(listOf(reference("Q6"))))
                .put("P3872", JSONArray(listOf(
                    count("+220000", "+2019-00-00T00:00:00Z", "preferred"),
                    count("+123456", "+2024-00-00T00:00:00Z").put("qualifiers", JSONObject().put("P582",
                        JSONArray(listOf(snak("time", date("+2024-00-00T00:00:00Z", 9)))))),
                    count("+500000", "+2025-00-00T00:00:00Z", "deprecated"),
                )))
                .put("P1174", JSONArray(listOf(
                    count("+500", "+2023-00-00T00:00:00Z").put("qualifiers", JSONObject().put("P585",
                        JSONArray(listOf(snak("time", date("+2023-05-00T00:00:00Z", 10)))))),
                )))
                .put("P81", JSONArray(listOf(reference("Q7"), reference("Q8"))))
                .put("P856", JSONArray(listOf(claim("string", "https://example.invalid/"))))
                .put("P18", JSONArray(listOf(claim("string", "Tower #1.jpg")))))
        val requests = mutableListOf<Pair<String, List<String>>>()
        val client = WikidataClient(temporary.root, "test", fetch = { url, _ ->
            val query = url.query.split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            val ids = query.getValue("ids").split('|')
            requests += query.getValue("props") to ids
            assertEquals("ja|en", query["languages"])
            if (requests.size == 1) {
                json("Q1" to item, "Q10" to JSONObject().put("missing", ""), "Q11" to JSONObject().put("id", "Q11"))
            } else {
                json("Q2" to entity("塔", "tower"), "Q3" to entity(null, "Architect"),
                    "Q4" to entity("運営会社"), "Q5" to entity("所有会社"), "Q6" to entity("重要文化財"),
                    "Q7" to entity("環状線"), "Q8" to entity(null, "Express Line"))
            }
        })
        val results = client.details(listOf("Q1", "Q10", "Q11", "Q1", "Q9|Q1"))
        val details = results.getValue("Q1")
        assertEquals("日本語の説明", details.description)
        assertEquals(listOf("塔"), details.types)
        assertEquals(WikidataDate(1958, null, null), details.inception)
        assertEquals(WikidataDate(1958, 12, 23), details.opening)
        assertEquals(BigDecimal("9"), details.levels)
        assertEquals(listOf("Architect"), details.architects)
        assertEquals(listOf("運営会社"), details.operators)
        assertEquals(listOf("所有会社"), details.owners)
        assertEquals(listOf("重要文化財"), details.designations)
        assertEquals(WikidataCount(BigDecimal("123456"), WikidataDate(2024, null, null)), details.ridership)
        assertEquals(WikidataCount(BigDecimal("500"), WikidataDate(2023, 5, null)), details.visitors)
        assertEquals(listOf("環状線", "Express Line"), details.lines)
        assertEquals("https://example.invalid/", details.website)
        assertEquals("Tower #1.jpg", details.image)
        assertEquals("試験施設", details.japaneseArticle)
        assertFalse("Q10" in results)
        assertEquals(WikidataDetails(), results.getValue("Q11"))
        assertEquals(listOf(
            "labels|descriptions|claims|sitelinks" to listOf("Q1", "Q10", "Q11"),
            "labels" to listOf("Q2", "Q3", "Q99", "Q4", "Q5", "Q6", "Q7", "Q8"),
        ), requests)
    }

    @Test
    fun persistsDetailAndLabelBatchesAndRetriesLabelsAfterRateLimit() = runBlocking {
        val clock = object : Clock {
            var now = 1_700_000_000_000L
            override fun nowMillis() = now
            override suspend fun sleep(millis: Long) = Unit
        }
        val ids = (1..51).map { "Q$it" }
        val refs = (101..151).map { "Q$it" }
        val requests = mutableListOf<List<String>>()
        var blocked = false
        fun client() = WikidataClient(temporary.root, "test", clock, fetch = { url, _ ->
            val batch = URLDecoder.decode(url.query.substringAfter("&ids="), "UTF-8").split('|')
            requests += batch
            if (batch.first() == "Q101" && !blocked) {
                blocked = true
                throw HttpStatusException(429, retryAfterSeconds = 30)
            }
            val rows = batch.map { id ->
                val index = ids.indexOf(id)
                if (index < 0) id to entity(null, "label $id")
                else id to JSONObject().put("claims", JSONObject().put("P31", JSONArray(listOf(reference(refs[index])))))
                    .put("sitelinks", JSONObject().put("jawiki", JSONObject().put("title", "別の記事")))
            }.toTypedArray()
            json(*rows)
        })
        val first = client()
        val partial = first.details(ids).getValue("Q1")
        assertEquals("別の記事", partial.japaneseArticle)
        assertEquals(emptyList<String>(), partial.types)
        clock.now += 29_999
        first.details(ids)
        assertEquals(listOf(50, 1, 50), requests.map(List<String>::size))
        clock.now++
        assertEquals(listOf("label Q101"), first.details(ids).getValue("Q1").types)
        assertEquals(listOf(50, 1, 50, 50, 1), requests.map(List<String>::size))
        assertEquals(listOf("label Q151"), client().details(ids).getValue("Q51").types)
        assertEquals(5, requests.size)
        clock.now += 30 * 24 * 60 * 60 * 1_000L + 1
        first.details(ids)
        assertEquals(listOf(50, 1, 50, 50, 1, 50, 1, 50, 1), requests.map(List<String>::size))
    }

    @Test
    fun ignoresUnknownAndTooImpreciseValues() {
        val item = JSONObject().put("claims", JSONObject()
            .put("P571", JSONArray(listOf(claim("time", date("+1900-00-00T00:00:00Z", 8)))))
            .put("P1101", JSONArray(listOf(JSONObject().put("rank", "normal")
                .put("mainsnak", JSONObject().put("snaktype", "novalue")))))
            .put("P1174", JSONArray(listOf(claim("quantity", quantity("+500", "Q11573"))))))
        val parsed = WikidataDetailsParser.parse(item, emptyMap())
        assertNull(parsed.inception)
        assertNull(parsed.levels)
        assertNull(parsed.visitors)
    }

    private fun json(vararg entities: Pair<String, JSONObject>) =
        JSONObject().put("success", 1).put("entities", JSONObject(mapOf(*entities))).toString()

    private fun entity(ja: String?, en: String? = null) = JSONObject().put("labels", labels(ja, en))

    private fun labels(ja: String?, en: String?): JSONObject = JSONObject().apply {
        if (ja != null) put("ja", JSONObject().put("value", ja))
        if (en != null) put("en", JSONObject().put("value", en))
    }

    private fun claim(type: String, value: Any, rank: String = "normal") =
        JSONObject().put("rank", rank).put("mainsnak", snak(type, value))

    private fun snak(type: String, value: Any) = JSONObject().put("snaktype", "value")
        .put("datavalue", JSONObject().put("type", type).put("value", value))

    private fun reference(id: String, rank: String = "normal") =
        claim("wikibase-entityid", JSONObject().put("id", id), rank)

    private fun date(time: String, precision: Int) = JSONObject().put("time", time).put("precision", precision)

    private fun quantity(amount: String, unit: String = "1") = JSONObject().put("amount", amount).put("unit", unit)

    private fun count(amount: String, time: String, rank: String = "normal") =
        claim("quantity", quantity(amount), rank).put("qualifiers",
            JSONObject().put("P585", JSONArray(listOf(snak("time", date(time, 9))))))
}
