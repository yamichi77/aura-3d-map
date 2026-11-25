package io.github.yamichi77.aura3dmaps.diorama.geometry

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object PolygonMath {
    internal const val EPSILON = 1e-9
    private val unitCircle = List(64) { index ->
        val angle = index * (2 * Math.PI / 64)
        Vec2(cos(angle), sin(angle))
    }

    fun removeDuplicates(points: List<Vec2>): List<Vec2> = buildList(points.size) {
        val seen = HashSet<Vec2>()
        for (point in points) {
            if (lastOrNull()?.let { samePoint(it, point) } != true && seen.add(point)) add(point)
        }
        if (size > 1 && samePoint(first(), last())) removeAt(lastIndex)
    }

    fun counterClockwise(points: List<Vec2>): List<Vec2> =
        if (signedArea(points) < 0) points.asReversed() else points

    // Test in map meters, before converting the clipped footprint to float vertices.
    internal fun followsOutline(start: Vec2, end: Vec2, outline: List<Vec2>): Boolean {
        val toleranceSquared = 1e-14
        return outline.indices.any { index ->
            val a = outline[index]
            val b = outline[(index + 1) % outline.size]
            distanceSquaredToSegment(start, a, b) <= toleranceSquared &&
                distanceSquaredToSegment(end, a, b) <= toleranceSquared
        }
    }

    fun area(points: List<Vec2>): Double = abs(signedArea(points))

    private fun signedArea(points: List<Vec2>): Double {
        var twiceArea = 0.0
        for (index in points.indices) twiceArea += points[index].cross(points[(index + 1) % points.size])
        return twiceArea / 2
    }

    fun centroid(points: List<Vec2>): Vec2 {
        require(points.isNotEmpty())
        var twiceArea = 0.0
        var weightedX = 0.0
        var weightedY = 0.0
        for (index in points.indices) {
            val a = points[index]
            val b = points[(index + 1) % points.size]
            val cross = a.cross(b)
            twiceArea += cross
            weightedX += (a.x + b.x) * cross
            weightedY += (a.y + b.y) * cross
        }
        if (abs(twiceArea) <= EPSILON) {
            return Vec2(points.sumOf(Vec2::x) / points.size, points.sumOf(Vec2::y) / points.size)
        }
        return Vec2(weightedX / (3 * twiceArea), weightedY / (3 * twiceArea))
    }

    fun contains(points: List<Vec2>, point: Vec2): Boolean {
        if (points.size < 3) return false
        var inside = false
        for (index in points.indices) {
            val a = points[index]
            val b = points[(index + 1) % points.size]
            if (distanceSquaredToSegment(point, a, b) <= EPSILON * EPSILON) return true
            if ((a.y > point.y) != (b.y > point.y)) {
                val crossingX = a.x + (b.x - a.x) * (point.y - a.y) / (b.y - a.y)
                if (point.x < crossingX) inside = !inside
            }
        }
        return inside
    }

    fun simplify(points: List<Vec2>, tolerance: Double): List<Vec2> {
        require(tolerance >= 0)
        if (points.size < 3 || tolerance == 0.0) return points
        val keep = BooleanArray(points.size)
        val pending = ArrayDeque<Pair<Int, Int>>()
        keep[0] = true
        keep[points.lastIndex] = true
        pending.addLast(0 to points.lastIndex)
        while (pending.isNotEmpty()) {
            val (start, end) = pending.removeLast()
            var split = -1
            var maxDistance = tolerance * tolerance
            for (index in start + 1 until end) {
                val distance = distanceSquaredToSegment(points[index], points[start], points[end])
                if (distance > maxDistance) {
                    split = index
                    maxDistance = distance
                }
            }
            if (split >= 0) {
                keep[split] = true
                pending.addLast(start to split)
                pending.addLast(split to end)
            }
        }
        return points.filterIndexed { index, _ -> keep[index] }
    }

    fun simplifyRing(points: List<Vec2>, tolerance: Double): List<Vec2> {
        if (points.size < 4) return points
        val first = points.first()
        val opposite = (1..points.lastIndex).maxBy { index ->
            val delta = points[index] - first
            delta.dot(delta)
        }
        val firstArc = simplify(points.subList(0, opposite + 1), tolerance)
        val secondArc = simplify(points.subList(opposite, points.size) + first, tolerance)
        val ring = firstArc.dropLast(1) + secondArc.dropLast(1)
        return if (ring.size >= 3) ring else points
    }

    /** Triangle indices into [points], in counterclockwise order. */
    fun triangulate(points: List<Vec2>): IntArray {
        if (points.size < 3) return IntArray(0)
        val order = if (signedArea(points) < 0) points.indices.reversed() else points.indices
        val remaining = order.toMutableList()
        val triangles = IntArray((points.size - 2) * 3)
        var written = 0
        while (remaining.size > 3) {
            var ear = -1
            for (index in remaining.indices) {
                val a = remaining[(index + remaining.lastIndex) % remaining.size]
                val b = remaining[index]
                val c = remaining[(index + 1) % remaining.size]
                if (turn(points[a], points[b], points[c]) <= EPSILON) continue
                val occupied = remaining.any { vertex ->
                    vertex != a && vertex != b && vertex != c &&
                        inTriangle(points[vertex], points[a], points[b], points[c])
                }
                if (occupied) continue
                triangles[written++] = a
                triangles[written++] = b
                triangles[written++] = c
                ear = index
                break
            }
            if (ear == -1) {
                // Retain completed ears and fan only the remaining contour.
                for (index in 1 until remaining.lastIndex) {
                    triangles[written++] = remaining.first()
                    triangles[written++] = remaining[index]
                    triangles[written++] = remaining[index + 1]
                }
                return triangles
            }
            remaining.removeAt(ear)
        }
        for (vertex in remaining) triangles[written++] = vertex
        return triangles
    }

    fun clipSegmentToCircle(start: Vec2, end: Vec2, radius: Double): Pair<Vec2, Vec2>? {
        val limit = radius * radius
        if (start.dot(start) <= limit && end.dot(end) <= limit) return start to end
        val direction = end - start
        val lengthSquared = direction.dot(direction)
        if (lengthSquared <= EPSILON * EPSILON) return null
        val closestT = -start.dot(direction) / lengthSquared
        val closest = start + direction * closestT
        val reachSquared = (limit - closest.dot(closest)) / lengthSquared
        if (reachSquared <= 0) return null // A tangent contributes no length.
        val reach = sqrt(reachSquared)
        val from = maxOf(0.0, closestT - reach)
        val to = minOf(1.0, closestT + reach)
        return if (to > from) start + direction * from to start + direction * to else null
    }

    fun clipPolylineToCircle(points: List<Vec2>, radius: Double): List<List<Vec2>> {
        val runs = mutableListOf<MutableList<Vec2>>()
        var run: MutableList<Vec2>? = null
        for (index in 0 until points.lastIndex) {
            if (samePoint(points[index], points[index + 1])) continue
            val clipped = clipSegmentToCircle(points[index], points[index + 1], radius)
            if (clipped == null) {
                run = null
                continue
            }
            val (start, end) = clipped
            val previous = run
            if (previous != null && samePoint(previous.last(), start)) {
                previous.add(end)
            } else {
                run = mutableListOf(start, end).also(runs::add)
            }
        }
        return runs
    }

    /** Sutherland–Hodgman against an inscribed 64-gon centered at the origin. */
    fun clipPolygonToCircle(points: List<Vec2>, radius: Double): List<List<Vec2>> {
        var polygons = listOf(counterClockwise(points))
        for (index in unitCircle.indices) {
            if (polygons.isEmpty()) break
            val edge = unitCircle[index] * radius
            val direction = unitCircle[(index + 1) % unitCircle.size] * radius - edge
            polygons = polygons.flatMap { clipToHalfPlane(it, edge, direction) }
        }
        return polygons.filter { it.size >= 3 && area(it) > EPSILON }
    }

    private fun clipToHalfPlane(points: List<Vec2>, edge: Vec2, direction: Vec2): List<List<Vec2>> {
        val outside = points.indexOfFirst { direction.cross(it - edge) < -EPSILON }
        if (outside < 0) return listOf(points)
        val runs = mutableListOf<List<Vec2>>()
        var run = mutableListOf<Vec2>()
        var previous = points[outside]
        var previousSide = direction.cross(previous - edge)
        for (offset in 1..points.size) {
            val current = points[(outside + offset) % points.size]
            val currentSide = direction.cross(current - edge)
            val previousInside = previousSide >= -EPSILON
            val currentInside = currentSide >= -EPSILON
            if (previousInside != currentInside) {
                val fraction = (previousSide / (previousSide - currentSide)).coerceIn(0.0, 1.0)
                run.add(previous + (current - previous) * fraction)
                if (previousInside) {
                    if (run.any { direction.cross(it - edge) > EPSILON }) runs.add(run)
                    run = mutableListOf()
                }
            }
            if (currentInside) run.add(current)
            previous = current
            previousSide = currentSide
        }
        if (runs.size <= 1) return runs.map(::removeDuplicates)

        // Close each inside interval along the clip edge. This keeps disconnected
        // lobes from sharing an overlapping bridge when a concave shape is cut.
        val entries = runs.indices.sortedBy { direction.dot(runs[it].first() - edge) }
        val exits = runs.indices.sortedBy { direction.dot(runs[it].last() - edge) }
        val next = IntArray(runs.size)
        for (index in entries.indices) next[exits[index]] = entries[index]
        val visited = BooleanArray(runs.size)
        return buildList {
            for (start in runs.indices) {
                if (visited[start]) continue
                val polygon = mutableListOf<Vec2>()
                var index = start
                do {
                    visited[index] = true
                    polygon.addAll(runs[index])
                    index = next[index]
                } while (index != start)
                add(removeDuplicates(polygon))
            }
        }
    }

    internal fun samePoint(a: Vec2, b: Vec2): Boolean =
        abs(a.x - b.x) <= EPSILON && abs(a.y - b.y) <= EPSILON

    private fun distanceSquaredToSegment(point: Vec2, a: Vec2, b: Vec2): Double {
        val direction = b - a
        val lengthSquared = direction.dot(direction)
        val t = if (lengthSquared == 0.0) 0.0 else
            ((point - a).dot(direction) / lengthSquared).coerceIn(0.0, 1.0)
        val offset = point - (a + direction * t)
        return offset.dot(offset)
    }

    private fun turn(a: Vec2, b: Vec2, c: Vec2) = (b - a).cross(c - a)

    private fun inTriangle(p: Vec2, a: Vec2, b: Vec2, c: Vec2) =
        turn(a, b, p) >= -EPSILON && turn(b, c, p) >= -EPSILON && turn(c, a, p) >= -EPSILON
}
