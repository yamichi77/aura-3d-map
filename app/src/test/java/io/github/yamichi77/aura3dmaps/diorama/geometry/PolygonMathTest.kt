package io.github.yamichi77.aura3dmaps.diorama.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolygonMathTest {
    @Test
    fun triangulatesConcaveClockwiseOutlineWithoutFillingTheNotch() {
        val points = listOf(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(5.0, 2.0),
            Vec2(2.0, 2.0), Vec2(2.0, 4.0), Vec2(0.0, 4.0)).asReversed()
        val (indices, triangleArea) = triangulatedArea(points)
        assertEquals(4 * 3, indices.size)
        assertEquals(14.0, triangleArea, 1e-10)
        assertEquals(PolygonMath.area(points), triangleArea, 1e-10)
        assertEquals(29.0 / 14, PolygonMath.centroid(points).x, 1e-10)
        assertEquals(11.0 / 7, PolygonMath.centroid(points).y, 1e-10)
        for (triangle in indices.toList().chunked(3)) {
            val centroid = PolygonMath.centroid(triangle.map(points::get))
            assertTrue(PolygonMath.contains(points, centroid))
        }
        assertTrue(PolygonMath.contains(points, Vec2(2.0, 3.0)))
        assertFalse(PolygonMath.contains(points, Vec2(3.0, 3.0)))
    }

    @Test
    fun clipsLinesToTheCircleAndStitchesOnlyTheConnectedRuns() {
        assertEquals(Vec2(-1.0, 0.0) to Vec2(1.0, 0.0),
            PolygonMath.clipSegmentToCircle(Vec2(-2.0, 0.0), Vec2(2.0, 0.0), 1.0))
        assertNull(PolygonMath.clipSegmentToCircle(Vec2(-2.0, 1.0), Vec2(2.0, 1.0), 1.0))
        assertNull(PolygonMath.clipSegmentToCircle(Vec2(2.0, 0.0), Vec2(2.0, 1.0), 1.0))
        val runs = PolygonMath.clipPolylineToCircle(listOf(Vec2(-2.0, 0.0), Vec2(0.0, 0.0),
            Vec2(2.0, 0.0), Vec2(2.0, 0.5), Vec2(0.0, 0.5)), 1.0)
        assertEquals(listOf(3, 2), runs.map(List<Vec2>::size))
        assertEquals(Vec2(0.0, 0.0), runs.first()[1])
        assertEquals(1.0, runs.last().first().length(), 1e-10)
    }

    @Test
    fun clipsAreasToA64GonAndKeepsSeparatedLobesSeparate() {
        val enclosing = listOf(Vec2(-2.0, -2.0), Vec2(2.0, -2.0), Vec2(2.0, 2.0), Vec2(-2.0, 2.0))
        val disk = PolygonMath.clipPolygonToCircle(enclosing, 1.0).single()
        assertEquals(64, disk.size)
        assertEquals(32 * kotlin.math.sin(2 * Math.PI / 64), PolygonMath.area(disk), 1e-10)
        assertTrue(disk.all { it.length() <= 1.0 + 1e-9 })

        val connectedOutside = listOf(Vec2(-0.7, -0.6), Vec2(-0.3, -0.6), Vec2(-0.3, 1.3),
            Vec2(0.3, 1.3), Vec2(0.3, -0.6), Vec2(0.7, -0.6), Vec2(0.7, 1.5), Vec2(-0.7, 1.5))
        val lobes = PolygonMath.clipPolygonToCircle(connectedOutside, 1.0)
        assertEquals(2, lobes.size)
        assertTrue(lobes.none { PolygonMath.contains(it, Vec2(0.0, 0.8)) })
        for (lobe in lobes) assertEquals(PolygonMath.area(lobe), triangulatedArea(lobe).second, 1e-10)
    }

    @Test
    fun removesClosingDuplicatesAndSimplifiesBothArcsOfAnOutline() {
        val points = listOf(Vec2(0.0, 0.0), Vec2(0.0, 0.0), Vec2(1.0, 0.1), Vec2(2.0, 0.0),
            Vec2(2.0, 1.0), Vec2(1.0, 0.9), Vec2(0.0, 1.0), Vec2(0.0, 0.0))
        val cleaned = PolygonMath.removeDuplicates(points)
        assertEquals(6, cleaned.size)
        assertEquals(listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0), Vec2(2.0, 1.0), Vec2(0.0, 1.0)),
            PolygonMath.simplifyRing(cleaned, 0.2))
        assertEquals(listOf(Vec2(0.0, 0.0), Vec2(2.0, 0.0)),
            PolygonMath.simplify(cleaned.take(3), 0.2))
    }

    @Test
    fun sharesTheCornerAndLimitsMiterDisplacementForAReversal() {
        val points = listOf(Vec2(-0.1, 0.0), Vec2(0.0, 0.0), Vec2(-0.08, 0.001))
        val mesh = MeshBuilder().apply {
            glowStrip(points, 0.001, 0.006, MeshPalette.cyan.withAlpha(0.25))
        }.build()
        assertEquals(9, mesh.vertexCount)
        assertEquals(8, mesh.triangleCount)
        assertTrue(mesh.indices.take(12).toSet().intersect(mesh.indices.drop(12).toSet()).containsAll(listOf(3, 4, 5)))
        for (vertex in 3..5) {
            assertTrue(Vec2(mesh.positions[vertex * 3].toDouble(), mesh.positions[vertex * 3 + 2].toDouble())
                .length() <= 0.003 * 1.8 + 1e-9)
            assertEquals(if (vertex == 4) 0.25f else 0f, mesh.colors[vertex * 4 + 3])
        }
    }

    private fun triangulatedArea(points: List<Vec2>): Pair<IntArray, Double> {
        val triangles = PolygonMath.triangulate(points)
        val area = triangles.toList().chunked(3).sumOf { triangle -> PolygonMath.area(triangle.map(points::get)) }
        return triangles to area
    }
}
