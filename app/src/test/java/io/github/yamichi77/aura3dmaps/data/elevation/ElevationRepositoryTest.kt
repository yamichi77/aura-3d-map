package io.github.yamichi77.aura3dmaps.data.elevation

import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ElevationRepositoryTest {
    @get:Rule val directory = TemporaryFolder()

    @Test
    fun decodesCentimetersFromPngIncludingNegativeAndInvalidSamples() {
        val grid = decode(png { image ->
            image.setRGB(1, 0, 0x00013B)
            image.setRGB(2, 0, 0xFFFF9C)
            image.setRGB(3, 0, 0x800000)
        })
        assertEquals(3.15, grid.elevation(1, 0)!!, 0.0001)
        assertEquals(-1.0, grid.elevation(2, 0)!!, 0.0001)
        assertNull(grid.elevation(3, 0))
    }

    @Test
    fun interpolatesAcrossASeamAndReusesDiskCache() = runBlocking {
        var requests = 0
        val west = TileKey(14, 8192, 8192)
        val east = TileKey(14, 8193, 8192)
        val source = DemTileSource { key ->
            requests++
            when (key) {
                west -> png { image -> image.setRGB(255, 11, 1000) }
                east -> png { image ->
                    image.setRGB(0, 10, 2000)
                    image.setRGB(0, 11, 3000)
                }
                else -> error("Unexpected tile $key")
            }
        }
        val position = position(255.5, 10.25)
        val first = ElevationRepository(directory.root, source, ::decode)
        assertEquals(12.5, first.groundElevation(position)!!, 0.0001)
        assertEquals(12.5, first.groundElevation(position)!!, 0.0001)
        assertEquals(2, requests)
        val reopened = ElevationRepository(directory.root, source, ::decode, isOnline = { false })
        assertEquals(12.5, reopened.groundElevation(position)!!, 0.0001)
        assertEquals(2, requests)
    }

    @Test
    fun remembersConfirmedMissingTilesAcrossRestartsAndReturnsNullForInvalidSamples() = runBlocking {
        var requests = 0
        val source = DemTileSource {
            requests++
            null
        }
        val position = position(2.5, 5.5)
        assertNull(ElevationRepository(directory.root, source, ::decode).groundElevation(position))
        assertNull(ElevationRepository(directory.root, source, ::decode).groundElevation(position))
        assertEquals(1, requests)
        val invalid = ElevationRepository(directory.newFolder(), DemTileSource {
            png { it.setRGB(2, 5, 0x800000) }
        }, ::decode)
        assertNull(invalid.groundElevation(position))
    }

    private fun position(x: Double, y: Double): LatLng {
        val center = (1 shl 14) * 256 / 2
        return LatLng(
            Math.toDegrees(atan(sinh(-PI * y / center))),
            180 * x / center,
        )
    }

    private fun png(writePixels: (BufferedImage) -> Unit): ByteArray {
        val image = BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB)
        writePixels(image)
        return ByteArrayOutputStream().use {
            check(ImageIO.write(image, "png", it))
            it.toByteArray()
        }
    }

    private fun decode(bytes: ByteArray): DemGrid {
        val image = ImageIO.read(bytes.inputStream())
        return DemDecoder.decode(image.getRGB(0, 0, 256, 256, null, 0, 256))
    }
}
