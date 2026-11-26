package io.github.yamichi77.aura3dmaps.data.wikidata

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.Html
import android.util.Base64
import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.SystemDataClock
import io.github.yamichi77.aura3dmaps.data.isFresh
import io.github.yamichi77.aura3dmaps.data.nonBlankString
import io.github.yamichi77.aura3dmaps.data.optionalData
import io.github.yamichi77.aura3dmaps.data.userAgent
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.roundToInt

data class CommonsPhoto(val luminanceMask: Bitmap, val artist: String, val license: String, val filePageUrl: String)

class CommonsPhotoClient(
    filesDir: File,
    versionName: String,
    private val clock: Clock = SystemDataClock,
    private val isOnline: () -> Boolean = { true },
    private val fetch: (URL, String) -> ByteArray = { url, agent ->
        requestWikimedia(url, agent, followRedirects = url.path == "/w/index.php")
    },
) {
    private val directory = filesDir.resolve("commons")
    private val agent = userAgent(versionName)
    private val lock = Mutex()

    suspend fun photo(fileName: String): CommonsPhoto? = withContext(Dispatchers.IO) {
        lock.withLock {
            val key = MessageDigest.getInstance("SHA-256").digest(fileName.toByteArray())
                .joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
            val file = directory.resolve("$key.json")
            val now = clock.nowMillis()
            if (file.isFresh(now, MAX_AGE_MILLIS)) {
                optionalData {
                    val entry = JSONObject(file.readText())
                    val credit = parseMetadata(entry.getString("metadata")) ?: return@optionalData null
                    readPhoto(Base64.decode(entry.getString("image"), Base64.DEFAULT), credit)
                }?.let { return@withLock it }
            }
            if (!isOnline()) return@withLock null

            optionalData {
                val metadataUrl = URL("$HOST/w/api.php?action=query&prop=imageinfo&iiprop=extmetadata" +
                    "&iiextmetadatafilter=Artist%7CLicenseShortName%7CAttribution&format=json&formatversion=2" +
                    "&redirects=1&titles=" + encode("File:$fileName"))
                val metadata = fetch(metadataUrl, agent).decodeToString()
                val credit = parseMetadata(metadata) ?: return@optionalData null
                val imageUrl = URL("$HOST/w/index.php?title=Special:FilePath&file=${encode(fileName)}&width=$WIDTH")
                val bytes = fetch(imageUrl, agent)
                val photo = readPhoto(bytes, credit) ?: return@optionalData null
                optionalData {
                    val savedAt = clock.nowMillis()
                    val entry = JSONObject().put("metadata", metadata).put("image", Base64.encodeToString(bytes, Base64.NO_WRAP))
                    file.writeAtomically {
                        it.writeText(entry.toString())
                        it.setLastModified(savedAt)
                    }
                }
                photo
            }
        }
    }

    private fun readPhoto(bytes: ByteArray, credit: PhotoCredit): CommonsPhoto? {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val scaled = if (bitmap.width <= WIDTH) bitmap else Bitmap.createScaledBitmap(bitmap, WIDTH,
            (bitmap.height.toDouble() * WIDTH / bitmap.width).roundToInt().coerceAtLeast(1), true)
        return CommonsPhoto(photoLuminanceMask(scaled), credit.artist, credit.license, credit.filePageUrl)
    }

    internal data class PhotoCredit(val artist: String, val license: String, val filePageUrl: String)

    companion object {
        private const val HOST = "https://commons.wikimedia.org"
        private const val WIDTH = 320
        private const val MAX_AGE_MILLIS = 30 * 24 * 60 * 60 * 1_000L
        private val whitespace = Regex("[\\s\\p{Z}]+")

        internal fun parseMetadata(json: String): PhotoCredit? {
            val page = JSONObject(json).optJSONObject("query")?.optJSONArray("pages")?.optJSONObject(0) ?: return null
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0)?.optJSONObject("extmetadata") ?: return null
            fun field(name: String) = info.optJSONObject(name)?.nonBlankString("value")?.let {
                Html.fromHtml(it, Html.FROM_HTML_MODE_COMPACT).toString().replace(whitespace, " ").trim()
                    .takeIf(String::isNotEmpty)
            }
            val artist = field("Attribution") ?: field("Artist") ?: return null
            val license = field("LicenseShortName") ?: return null
            val title = page.nonBlankString("title")?.takeIf { it.startsWith("File:") } ?: return null
            return PhotoCredit(artist, license, "$HOST/wiki/${encode(title.replace(' ', '_'))}")
        }

        internal fun photoLuminanceMask(bitmap: Bitmap): Bitmap {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            for ((index, pixel) in pixels.withIndex()) {
                val luminance = (0.2126 * Color.red(pixel) + 0.7152 * Color.green(pixel) + 0.0722 * Color.blue(pixel))
                val alpha = (luminance * Color.alpha(pixel) / 255).roundToInt()
                pixels[index] = Color.argb(alpha, 255, 255, 255)
            }
            return Bitmap.createBitmap(pixels, bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        }

        private fun encode(text: String) = URLEncoder.encode(text, Charsets.UTF_8.name()).replace("+", "%20")
    }
}
