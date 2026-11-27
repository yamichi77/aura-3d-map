package io.github.yamichi77.aura3dmaps.data.wiki

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.SystemDataClock
import io.github.yamichi77.aura3dmaps.data.isFresh
import io.github.yamichi77.aura3dmaps.data.nonBlankString
import io.github.yamichi77.aura3dmaps.data.optionalData
import io.github.yamichi77.aura3dmaps.data.requestBytes
import io.github.yamichi77.aura3dmaps.data.userAgent
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

fun interface WikipediaSummarySource {
    suspend fun summary(wikipediaTag: String?): String?
}

class WikipediaSummaryClient(
    private val filesDir: File,
    versionName: String,
    private val clock: Clock = SystemDataClock,
    private val fetch: suspend (URL, String) -> String = { url, agent ->
        requestBytes(url, agent).toString(Charsets.UTF_8)
    },
) : WikipediaSummarySource {
    private data class Summary(val text: String, val savedAt: Long)

    private val userAgent = userAgent(versionName)
    private val memory = LinkedHashMap<String, Summary>(64, 0.75f, true)

    override suspend fun summary(wikipediaTag: String?): String? = withContext(Dispatchers.IO) {
        val title = japaneseTitle(wikipediaTag) ?: return@withContext null
        val now = clock.nowMillis()
        synchronized(memory) { memory[title] }
            ?.takeIf { now - it.savedAt in 0..MAX_AGE_MILLIS }
            ?.let { return@withContext it.text }

        // Arbitrary article titles can contain path separators and exceed a filename's length.
        val filename = MessageDigest.getInstance("SHA-256").digest(title.toByteArray())
            .joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
        val file = File(filesDir, "wiki/$filename.txt")
        if (file.isFile && file.isFresh(now, MAX_AGE_MILLIS)) {
            optionalData { file.readText() }?.takeIf(String::isNotBlank)?.let {
                remember(title, Summary(it, file.lastModified()))
                return@withContext it
            }
        }
        val url = URL("https://ja.wikipedia.org/api/rest_v1/page/summary/${encode(title)}")
        val text = optionalData { parseSummary(fetch(url, userAgent)) } ?: return@withContext null
        val savedAt = clock.nowMillis()
        optionalData {
            file.writeAtomically {
                it.writeText(text)
                it.setLastModified(savedAt)
            }
        }
        remember(title, Summary(text, savedAt))
        text
    }

    private fun remember(title: String, summary: Summary) = synchronized(memory) {
        memory[title] = summary
        if (memory.size > 64) memory.remove(memory.keys.first())
    }

    companion object {
        private const val MAX_AGE_MILLIS = 7 * 24 * 60 * 60 * 1_000L

        internal fun japaneseTitle(tag: String?): String? =
            tag?.takeIf { it.startsWith("ja:") }?.substringAfter(':')?.substringBefore('#')?.trim()
                ?.takeIf(String::isNotEmpty)

        internal fun articleUrl(tag: String?): String? =
            japaneseTitle(tag)?.let { "https://ja.wikipedia.org/wiki/${encode(it.replace(' ', '_'))}" }

        private fun encode(title: String) = URLEncoder.encode(title, Charsets.UTF_8.name()).replace("+", "%20")

        fun parseSummary(json: String): String? = JSONObject(json).nonBlankString("extract")
    }
}
