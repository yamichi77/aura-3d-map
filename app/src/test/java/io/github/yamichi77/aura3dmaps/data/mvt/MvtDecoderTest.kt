package io.github.yamichi77.aura3dmaps.data.mvt

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class MvtDecoderTest {
    @Test
    fun decodesPointLinePolygonExteriorTypedTagsAndGzip() {
        val points = listOf(listOf(MvtPoint(17, 19)), listOf(MvtPoint(-3, 21)))
        val lines = listOf(
            listOf(MvtPoint(6, 10), MvtPoint(16, 20), MvtPoint(29, 16)),
            listOf(MvtPoint(4, 2), MvtPoint(50, 70)),
        )
        val exterior = rectangle(0, 0, 50, 50)
        val hole = rectangle(10, 10, 20, 20).reversed()
        val anotherExterior = rectangle(60, 60, 80, 80)
        val tags = mapOf("name" to "東京駅", "float" to 1.25f, "double" to 150.5,
            "int" to -105L, "uint" to 300uL, "sint" to -5, "bool" to true)
        val bytes = mvtTile(mvtLayer("test",
            MvtFixtureFeature(MvtType.POINT, points, tags, 0xf123_4567_89ab_cdefuL),
            MvtFixtureFeature(MvtType.LINE, lines),
            MvtFixtureFeature(MvtType.POLYGON, listOf(exterior, hole, anotherExterior)),
            extent = 100,
        ))
        val gzip = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(bytes) } }.toByteArray()
        val raw = MvtDecoder.decode(bytes)
        assertEquals(raw, MvtDecoder.decode(gzip))
        val layer = raw.single()
        assertEquals("test", layer.name)
        assertEquals(100, layer.extent)
        assertEquals(0xf123_4567_89ab_cdefuL, layer.features.first().id)
        assertEquals(tags + ("sint" to -5L), layer.features.first().tags)
        assertEquals(listOf(MvtType.POINT, MvtType.LINE, MvtType.POLYGON), layer.features.map { it.type })
        assertEquals(listOf(points, lines, listOf(exterior, anotherExterior)), layer.features.map { it.paths })
    }
}
