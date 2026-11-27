package io.github.yamichi77.aura3dmaps.data.wikidata

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.SystemDataClock
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.isFresh
import io.github.yamichi77.aura3dmaps.data.optionalData
import io.github.yamichi77.aura3dmaps.data.userAgent
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import java.io.File
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

class WikidataClient(
    filesDir: File,
    versionName: String,
    private val clock: Clock = SystemDataClock,
    private val isOnline: () -> Boolean = { true },
    private val demoDataset: DemoDataset? = null,
    private val fetch: suspend (URL, String) -> String = { url, agent ->
        requestWikimedia(url, agent).decodeToString()
    },
) {
    private data class Entry(val meters: Double?, val savedAt: Long)

    private val file = filesDir.resolve(HEIGHTS_PATH)
    private val entitiesDir = filesDir.resolve("wikidata/entities")
    private val labelsDir = filesDir.resolve("wikidata/labels")
    private val agent = userAgent(versionName)
    private val lock = Mutex()
    private var retryAt = 0L
    private val cache by lazy {
        runCatching { JSONObject(file.readText()) }.getOrNull()?.let { json ->
            json.keys().asSequence().mapNotNull { id ->
                val entry = json.optJSONObject(id) ?: return@mapNotNull null
                val savedAt = entry.optLong("savedAt", -1)
                if (savedAt < 0 || !entry.has("meters")) null else id to Entry(entry.height("meters"), savedAt)
            }.toMap().toMutableMap()
        } ?: mutableMapOf()
    }
    private val demoHeights by lazy {
        runCatching {
            demoDataset?.open(HEIGHTS_PATH)?.bufferedReader()?.use { JSONObject(it.readText()) }
        }.getOrNull()
    }

    /** A null value is a confirmed miss. An absent key has no cached or fetched answer. */
    suspend fun heights(ids: Collection<String>, demo: Boolean = false): Map<String, Double?> =
        withContext(Dispatchers.IO) {
            val validIds = ids.filter(ITEM_ID::matches).distinct()
            if (validIds.isEmpty()) return@withContext emptyMap()
            if (demo) {
                val bundled = demoHeights ?: return@withContext emptyMap()
                return@withContext validIds.filter(bundled::has).associateWith { bundled.height(it) }
            }
            lock.withLock {
                val now = clock.nowMillis()
                val missing = validIds.filter { id ->
                    cache[id]?.let { now - it.savedAt in 0..MAX_AGE_MILLIS } != true
                }
                for (batch in missing.chunked(BATCH_SIZE)) {
                    val response = fetchEntities(batch, "claims") ?: break
                    val heights = batch.associateWith { entityHeight(response.optJSONObject(it)) }
                    val savedAt = clock.nowMillis()
                    heights.forEach { (id, meters) -> cache[id] = Entry(meters, savedAt) }
                    optionalData { save() }
                }
                validIds.filter(cache::containsKey).associateWith { cache[it]?.meters }
            }
        }

    suspend fun details(ids: Collection<String>): Map<String, WikidataDetails> = withContext(Dispatchers.IO) {
        val validIds = ids.filter(ITEM_ID::matches).distinct()
        lock.withLock {
            val entities = cachedEntities(validIds, entitiesDir,
                "labels%7Cdescriptions%7Cclaims%7Csitelinks&sitefilter=jawiki&languages=ja%7Cen")
                .filterValues { it.length() > 0 && !it.has("missing") }
            val references = entities.values.flatMap(WikidataDetailsParser::references)
                .filter(ITEM_ID::matches).distinct()
            val labels = cachedEntities(references, labelsDir, "labels&languages=ja%7Cen")
                .mapNotNull { (id, entity) -> WikidataDetailsParser.label(entity)?.let { id to it } }.toMap()
            entities.mapValues { (_, entity) -> WikidataDetailsParser.parse(entity, labels) }
        }
    }

    private suspend fun cachedEntities(ids: List<String>, directory: File, props: String): Map<String, JSONObject> {
        val cached = mutableMapOf<String, JSONObject>()
        val missing = ids.filter { id ->
            val entry = directory.resolve("$id.json")
            val json = optionalData { if (entry.isFile) JSONObject(entry.readText()) else null }
            if (json != null) cached[id] = json
            json == null || !entry.isFresh(clock.nowMillis(), MAX_AGE_MILLIS)
        }
        for (batch in missing.chunked(BATCH_SIZE)) {
            val fetched = fetchEntities(batch, props) ?: break
            val savedAt = clock.nowMillis()
            for (id in batch) {
                val entity = fetched.optJSONObject(id) ?: JSONObject()
                cached[id] = entity
                optionalData {
                    directory.resolve("$id.json").writeAtomically {
                        it.writeText(entity.toString())
                        it.setLastModified(savedAt)
                    }
                }
            }
        }
        return cached
    }

    private suspend fun fetchEntities(ids: List<String>, props: String): JSONObject? {
        if (!isOnline() || clock.nowMillis() < retryAt) return null
        val url = URL("https://www.wikidata.org/w/api.php?action=wbgetentities&format=json&props=$props" +
            "&ids=" + ids.joinToString("%7C"))
        return optionalData {
            try {
                responseEntities(fetch(url, agent))
            } catch (error: HttpStatusException) {
                if (error.status == 429) {
                    retryAt = clock.nowMillis() + (error.retryAfterSeconds ?: 60L) * 1_000L
                }
                throw error
            }
        }
    }

    private fun save() {
        val json = JSONObject()
        cache.forEach { (id, entry) ->
            json.put(id, JSONObject().put("savedAt", entry.savedAt).put("meters", entry.meters ?: JSONObject.NULL))
        }
        file.writeAtomically { it.writeText(json.toString()) }
    }

    companion object {
        internal const val HEIGHTS_PATH = "wikidata/heights.json"
        private const val BATCH_SIZE = 50
        private const val MAX_AGE_MILLIS = 30 * 24 * 60 * 60 * 1_000L
        private val ITEM_ID = Regex("Q[1-9][0-9]*")

        internal fun parseResponse(json: String, ids: Collection<String>): Map<String, Double?> {
            val entities = responseEntities(json)
            return ids.associateWith { id -> entityHeight(entities.optJSONObject(id)) }
        }

        private fun responseEntities(json: String): JSONObject {
            val response = JSONObject(json)
            require(!response.has("error") && response.optInt("success") == 1) { "Wikidata request failed" }
            return response.getJSONObject("entities")
        }

        private fun entityHeight(entity: JSONObject?): Double? {
            val claims = entity?.optJSONObject("claims")?.optJSONArray("P2048") ?: return null
            var preferred: Double? = null
            var normal: Double? = null
            for (index in 0 until claims.length()) {
                val claim = claims.optJSONObject(index) ?: continue
                val dataValue = claim.optJSONObject("mainsnak")?.optJSONObject("datavalue") ?: continue
                if (dataValue.optString("type") != "quantity") continue
                val quantity = dataValue.optJSONObject("value") ?: continue
                val scale = when (quantity.optString("unit").substringAfterLast('/')) {
                    "Q11573" -> 1.0
                    "Q174728" -> 0.01
                    "Q3710" -> 0.3048
                    else -> continue
                }
                val meters = quantity.height("amount")?.times(scale) ?: continue
                when (claim.optString("rank")) {
                    "preferred" -> preferred = maxOf(preferred ?: meters, meters)
                    "normal" -> normal = maxOf(normal ?: meters, meters)
                }
            }
            return preferred ?: normal
        }

        private fun JSONObject.height(key: String): Double? =
            opt(key)?.toString()?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
    }
}
