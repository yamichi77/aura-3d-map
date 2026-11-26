package io.github.yamichi77.aura3dmaps.data.wikidata

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.yamichi77.aura3dmaps.data.Clock
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommonsPhotoClientTest {
    @get:Rule val temporary = TemporaryFolder()

    private val metadata = """{"query":{"pages":[{"title":"File:Sample #1.jpg","imageinfo":[{"extmetadata":{
        "Artist":{"value":"<div><a href='https://example.invalid'>A &amp; B</a></div>"},
        "LicenseShortName":{"value":"<span>CC BY-SA 4.0</span>"}
    }}]}]}}"""

    @Test
    fun stripsMarkupAndRequiresAnAttributableFile() {
        val credit = CommonsPhotoClient.parseMetadata(metadata)!!
        assertEquals("A & B", credit.artist)
        assertEquals("CC BY-SA 4.0", credit.license)
        assertEquals("https://commons.wikimedia.org/wiki/File%3ASample_%231.jpg", credit.filePageUrl)
        assertNull(CommonsPhotoClient.parseMetadata(metadata.replace("LicenseShortName", "unknown")))
        assertNull(CommonsPhotoClient.parseMetadata("""{"query":{"pages":[{"missing":true}]}}"""))
    }

    @Test
    fun masksDarkPixelsAndCachesImageAndCreditTogetherForThirtyDays() = runBlocking {
        val samples = Bitmap.createBitmap(intArrayOf(Color.BLACK, Color.GRAY, Color.WHITE, 0x80ffffff.toInt()),
            4, 1, Bitmap.Config.ARGB_8888)
        val mask = CommonsPhotoClient.photoLuminanceMask(samples)
        assertEquals(listOf(0, 136, 255, 128), (0..3).map { Color.alpha(mask.getPixel(it, 0)) })

        val bitmap = Bitmap.createBitmap(330, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val bytes = ByteArrayOutputStream().also { buffer -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer) }
            .toByteArray()
        val clock = object : Clock {
            var now = 1_700_000_000_000L
            override fun nowMillis() = now
            override suspend fun sleep(millis: Long) = Unit
        }
        var calls = 0
        fun client() = CommonsPhotoClient(temporary.root, "test", clock, fetch = { url, _ ->
            calls++
            if (calls > 2) throw IOException("Network unavailable")
            assertEquals("commons.wikimedia.org", url.host)
            if (url.path == "/w/api.php") {
                assertTrue(url.query.contains("prop=imageinfo&iiprop=extmetadata"))
                metadata.encodeToByteArray()
            } else {
                assertEquals("title=Special:FilePath&file=Sample%20%231.jpg&width=320", url.query)
                bytes
            }
        })
        val image = client().photo("Sample #1.jpg")!!
        assertEquals(320, image.luminanceMask.width)
        assertEquals("A & B", client().photo("Sample #1.jpg")?.artist)
        assertEquals(2, calls)
        clock.now += 30 * 24 * 60 * 60 * 1_000L + 1
        assertNull(client().photo("Sample #1.jpg"))
        assertEquals(3, calls)
    }
}
