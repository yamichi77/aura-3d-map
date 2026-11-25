package io.github.yamichi77.aura3dmaps.diorama.geometry

import kotlin.math.min
import kotlin.math.sqrt

class MeshBuilder(
    private val limit: Int = Int.MAX_VALUE,
    private val maxGroundRadius: Double = Double.POSITIVE_INFINITY,
) {
    private val maxGroundRadiusSquared = maxGroundRadius * maxGroundRadius
    private var positions = FloatArray(96)
    private var colors = FloatArray(128)
    private var indices = IntArray(96)
    private var vertices = 0
    private var indexCount = 0
    val triangleCount: Int get() = indexCount / 3
    internal fun fits(triangles: Int): Boolean = triangles <= limit - triangleCount

    fun build() = MeshData(
        positions.copyOf(vertices * 3),
        colors.copyOf(vertices * 4),
        indices.copyOf(indexCount),
    )

    internal fun vertex(point: Vec3, color: Rgba): Int {
        val id = vertices++
        if (vertices * 3 > positions.size) {
            positions = positions.copyOf(positions.size * 2)
            colors = colors.copyOf(colors.size * 2)
        }
        val p = id * 3
        val radiusSquared = point.x * point.x + point.z * point.z
        val radialScale = if (radiusSquared > maxGroundRadiusSquared) maxGroundRadius / sqrt(radiusSquared) else 1.0
        positions[p] = (point.x * radialScale).toFloat()
        positions[p + 1] = point.y.toFloat()
        positions[p + 2] = (point.z * radialScale).toFloat()
        val c = id * 4
        colors[c] = color.red
        colors[c + 1] = color.green
        colors[c + 2] = color.blue
        colors[c + 3] = color.alpha
        return id
    }

    internal fun face(a: Int, b: Int, c: Int) {
        if (indexCount + 3 > indices.size) indices = indices.copyOf(indices.size * 2)
        indices[indexCount++] = a
        indices[indexCount++] = b
        indices[indexCount++] = c
    }

    internal fun quad(a: Int, b: Int, c: Int, d: Int) {
        face(a, b, c)
        face(a, c, d)
    }

    fun triangle(a: Vec3, b: Vec3, c: Vec3, color: Rgba) {
        if (fits(1)) face(vertex(a, color), vertex(b, color), vertex(c, color))
    }

    fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, color: Rgba) {
        if (fits(2)) quad(vertex(a, color), vertex(b, color), vertex(c, color), vertex(d, color))
    }

    fun fillPolygon(points: List<Vec2>, height: Double, color: Rgba) {
        if (points.size < 3 || !fits(points.size - 2)) return
        val triangles = PolygonMath.triangulate(points)
        val offset = vertices
        for (point in points) vertex(point.atHeight(height), color)
        for (index in triangles.indices step 3) {
            // Counterclockwise in the XZ plane has a downward normal.
            face(offset + triangles[index], offset + triangles[index + 2], offset + triangles[index + 1])
        }
    }

    /** [points] is a counterclockwise footprint in the XZ plane with an open closing edge. */
    fun extrude(
        points: List<Vec2>,
        bottom: Double,
        top: Double,
        wallBottom: Rgba,
        wallTop: Rgba,
        roof: Rgba,
        wallEdges: BooleanArray? = null,
    ) {
        val wallCount = wallEdges?.count { it } ?: points.size
        if (points.size < 3 || !fits(2 * wallCount + points.size - 2)) return
        val offset = vertices
        for (point in points) {
            vertex(point.atHeight(bottom), wallBottom)
            vertex(point.atHeight(top), wallTop)
        }
        for (index in points.indices) {
            if (wallEdges?.get(index) == false) continue
            val a = offset + index * 2
            val b = offset + ((index + 1) % points.size) * 2
            quad(a, a + 1, b + 1, b)
        }
        fillPolygon(points, top, roof)
    }

    fun groundStrip(
        points: List<Vec2>, height: Double, width: Double, color: Rgba, closed: Boolean = false,
        edgeMask: BooleanArray? = null,
    ) = ribbon(points, height, width, listOf(color, color), closed, edgeMask)

    fun glowStrip(
        points: List<Vec2>, height: Double, width: Double, color: Rgba, closed: Boolean = false,
        edgeMask: BooleanArray? = null,
    ) {
        val clear = color.withAlpha(0.0)
        ribbon(points, height, width, listOf(clear, color, clear), closed, edgeMask)
    }

    private fun ribbon(
        points: List<Vec2>, height: Double, width: Double, rows: List<Rgba>, closed: Boolean,
        edgeMask: BooleanArray?,
    ) {
        if (points.size < if (closed) 3 else 2) return
        val segments = if (closed) points.size else points.lastIndex
        val lanes = rows.size - 1
        if (!fits((edgeMask?.count { it } ?: segments) * lanes * 2)) return
        val offset = vertices
        for (index in points.indices) {
            val point = points[index]
            val previousIndex = (index + points.lastIndex) % points.size
            val previous = points[previousIndex]
            val next = points[(index + 1) % points.size]
            val miter = when {
                (!closed && index == 0) || edgeMask?.get(previousIndex) == false -> normal(next - point)
                (!closed && index == points.lastIndex) || edgeMask?.get(index) == false -> normal(point - previous)
                else -> join(normal(point - previous), normal(next - point))
            }
            for ((row, color) in rows.withIndex()) {
                val displacement = width * (row.toDouble() / lanes - 0.5)
                vertex((point + miter * displacement).atHeight(height), color)
            }
        }
        for (index in 0 until segments) {
            if (edgeMask?.get(index) == false) continue
            val a = offset + index * rows.size
            val b = offset + ((index + 1) % points.size) * rows.size
            for (lane in 0 until lanes) quad(a + lane, a + lane + 1, b + lane + 1, b + lane)
        }
    }

    private fun normal(direction: Vec2): Vec2 {
        val length = direction.length()
        return if (length <= PolygonMath.EPSILON) Vec2(0.0, 0.0)
        else Vec2(-direction.y / length, direction.x / length)
    }

    private fun join(incoming: Vec2, outgoing: Vec2): Vec2 {
        val bisector = incoming + outgoing
        val length = bisector.length()
        if (length <= PolygonMath.EPSILON) return outgoing
        val direction = bisector * (1.0 / length)
        // A shared cross section closes the corner. Cap the offset at sharp bends.
        return direction * min(1.8, 2 / length)
    }

    fun crossStrip(start: Vec3, end: Vec3, width: Double, bottom: Rgba, top: Rgba) {
        val direction = end - start
        if (!fits(4) || direction.length() <= PolygonMath.EPSILON) return
        val horizontal = Vec3(-direction.z, 0.0, direction.x)
        val horizontalLength = horizontal.length()
        val across = if (horizontalLength > 0.0) {
            horizontal * (1.0 / horizontalLength)
        } else Vec3(1.0, 0.0, 0.0)
        val other = direction.cross(across)
        addCrossPlane(start, end, across * (width / 2), bottom, top)
        addCrossPlane(start, end, other * (width / (2 * other.length())), bottom, top)
    }

    private fun addCrossPlane(start: Vec3, end: Vec3, side: Vec3, bottom: Rgba, top: Rgba) {
        quad(vertex(start - side, bottom), vertex(start + side, bottom),
            vertex(end + side, top), vertex(end - side, top))
    }

    fun dashedStrip(
        points: List<Vec2>, height: Double, width: Double, color: Rgba,
        dashLength: Double, gapLength: Double,
    ) {
        require(dashLength > 0 && gapLength > 0)
        var on = true
        var remaining = dashLength
        val dash = mutableListOf<Vec2>()
        for (index in 0 until points.lastIndex) {
            val start = points[index]
            val delta = points[index + 1] - start
            val length = delta.length()
            var distance = 0.0
            while (length - distance > PolygonMath.EPSILON && fits(2)) {
                val step = min(remaining, length - distance)
                if (on) {
                    if (dash.isEmpty()) dash.add(start + delta * (distance / length))
                    dash.add(start + delta * ((distance + step) / length))
                }
                distance += step
                remaining -= step
                if (remaining <= PolygonMath.EPSILON) {
                    if (on) {
                        groundStrip(dash, height, width, color)
                        dash.clear()
                    }
                    on = !on
                    remaining = if (on) dashLength else gapLength
                }
            }
        }
        if (on) groundStrip(dash, height, width, color)
    }
}
