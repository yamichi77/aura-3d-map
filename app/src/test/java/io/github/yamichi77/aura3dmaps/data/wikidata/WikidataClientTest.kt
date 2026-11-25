package io.github.yamichi77.aura3dmaps.data.wikidata

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import java.net.URLDecoder
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WikidataClientTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun selectsLargestUsableHeightFromTheBestRank() {
        val json = response(mapOf(
            "Q1" to listOf(
                claim("normal", "+800", "Q11573"),
                claim("deprecated", "+900", "Q11573"),
                claim("preferred", "+33260", "Q174728"),
                claim("preferred", "+1000", "Q3710"),
            ),
            "Q2" to listOf(
                claim("preferred", "+999", "Q1"),
                claim("normal", "+3", "Q11573"),
                claim("normal", "+10", "Q3710"),
            ),
            "Q3" to listOf(
                claim("normal", "not a number", "Q11573"),
                claim("normal", "+0", "Q11573"),
                claim("deprecated", "+1", "Q11573"),
                """{"rank":"normal","mainsnak":{"snaktype":"novalue"}}""",
            ),
            "Q4" to emptyList(),
        ))
        val heights = WikidataClient.parseResponse(json, listOf("Q1", "Q2", "Q3", "Q4", "Q5"))
        assertEquals(332.6, heights.getValue("Q1")!!, 1e-6)
        assertEquals(3.048, heights.getValue("Q2")!!, 1e-6)
        assertEquals(mapOf("Q3" to null, "Q4" to null, "Q5" to null), heights.filterValues { it == null })
    }

    @Test
    fun batchesFiftyDistinctItemIdsAndSendsTheAppUserAgent() = runBlocking {
        val requests = mutableListOf<List<String>>()
        val client = WikidataClient(temporary.root, "test", fetch = { url, agent ->
            assertEquals("www.wikidata.org", url.host)
            assertEquals("aura-3d-maps/test (Android XR)", agent)
            val params = url.query.split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            assertEquals("wbgetentities", params["action"])
            assertEquals("claims", params["props"])
            requests += params.getValue("ids").split('|')
            response(emptyMap())
        })
        val ids = (1..101).map { "Q$it" }
        assertEquals(ids.toSet(), client.heights(ids + listOf("Q1", "Q2|Q3", "invalid")).keys)
        assertEquals(listOf(50, 50, 1), requests.map(List<String>::size))
        assertEquals(ids, requests.flatten())
    }

    @Test
    fun cachesHitsAndMissesAcrossInstancesAndRefreshesExpiredEntries() = runBlocking {
        val clock = TestClock()
        var online = true
        var requests = 0
        val ids = listOf("Q1", "Q2")
        fun client() = WikidataClient(temporary.root, "test", clock, isOnline = { online }, fetch = { _, _ ->
            requests++
            when (requests) {
                1 -> response(mapOf("Q1" to listOf(claim("normal", "+332.6", "Q11573"))))
                2 -> throw HttpStatusException(503)
                else -> response(mapOf("Q2" to listOf(claim("normal", "+634", "Q11573"))))
            }
        })
        val firstResults = mapOf("Q1" to 332.6, "Q2" to null)
        assertEquals(firstResults, client().heights(ids))
        val cached = client()
        assertEquals(firstResults, cached.heights(ids))
        clock.now += 30 * 24 * 60 * 60 * 1_000L + 1
        online = false
        assertEquals(firstResults, cached.heights(ids))
        assertEquals(1, requests)
        online = true
        assertEquals(firstResults, cached.heights(ids))
        assertEquals(mapOf("Q1" to null, "Q2" to 634.0), cached.heights(ids))
        assertEquals(3, requests)
    }

    @Test
    fun waitsForRetryAfterWithoutCachingAFalseMiss() = runBlocking {
        val clock = TestClock()
        var requests = 0
        val client = WikidataClient(temporary.root, "test", clock, fetch = { _, _ ->
            if (++requests == 1) throw HttpStatusException(429, retryAfterSeconds = 30)
            response(mapOf("Q1" to listOf(claim("normal", "+10", "Q11573"))))
        })
        assertEquals(emptyMap<String, Double?>(), client.heights(listOf("Q1")))
        clock.now += 29_999
        assertEquals(emptyMap<String, Double?>(), client.heights(listOf("Q1")))
        assertEquals(1, requests)
        clock.now++
        assertEquals(mapOf("Q1" to 10.0), client.heights(listOf("Q1")))
    }

    private class TestClock(var now: Long = 1_700_000_000_000L) : Clock {
        override fun nowMillis() = now
        override suspend fun sleep(millis: Long) = Unit
    }

    private fun response(heights: Map<String, List<String>>): String {
        val entities = JSONObject()
        for ((id, claims) in heights) {
            entities.put(id, JSONObject().put("claims",
                JSONObject().put("P2048", JSONArray(claims.map { JSONObject(it) }))))
        }
        return JSONObject().put("success", 1).put("entities", entities).toString()
    }

    private fun claim(rank: String, amount: String, unit: String) =
        """{"rank":"$rank","mainsnak":{"datavalue":{"type":"quantity",
            "value":{"amount":"$amount","unit":"http://www.wikidata.org/entity/$unit"}}}}"""
}
