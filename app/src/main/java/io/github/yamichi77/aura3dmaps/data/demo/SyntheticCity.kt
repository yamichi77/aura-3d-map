package io.github.yamichi77.aura3dmaps.data.demo

import io.github.yamichi77.aura3dmaps.data.model.AreaFeature
import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.RailFeature
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.data.model.RoadFeature
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

object SyntheticCity {
    enum class Density { NORMAL, DENSE }

    private const val BLOCK = 100.0

    fun generate(
        center: LatLng,
        radiusMeters: Double,
        seed: Long,
        density: Density = Density.NORMAL,
    ): Pair<MapFeatures, List<Poi>> {
        require(radiusMeters.isFinite() && radiusMeters > 0)
        val blocks = ceil(radiusMeters / BLOCK).toInt()
        val extent = (blocks + 1) * BLOCK
        val landmarks = landmarks()
        val park = listOf(Point(-91.0, 13.0), Point(-23.0, 13.0), Point(-12.0, 37.0),
            Point(-28.0, 84.0), Point(-91.0, 84.0))
        val riverNorthings = (-blocks * 5 - 5..blocks * 5 + 5).map { it * 20.0 }
        val river = riverNorthings.map { Point(riverEast(it) - riverHalfWidth(it), it) } +
            riverNorthings.asReversed().map { Point(riverEast(it) + riverHalfWidth(it), it) }
        val areas = listOf(AreaFeature(1, AreaKind.WATER, river.map { it.locate(center) }),
            AreaFeature(2, AreaKind.PARK, park.map { it.locate(center) }))
        val rails = listOf(RailFeature(1, (-blocks * 5 - 5..blocks * 5 + 5).map {
            val east = it * 20.0
            Point(east, railNorth(east)).locate(center)
        }))
        val roads = buildList {
            for (index in -blocks..blocks) {
                val offset = index * BLOCK
                val kind = if (index % 2 == 0) RoadClass.MAJOR else RoadClass.MINOR
                val id = (index + blocks) * 2L
                add(RoadFeature(id, kind, listOf(Point(offset, -extent).locate(center),
                    Point(offset, extent).locate(center))))
                add(RoadFeature(id + 1, kind, listOf(Point(-extent, offset).locate(center),
                    Point(extent, offset).locate(center))))
            }
            add(RoadFeature(size.toLong(), RoadClass.PATH, park.map { it.locate(center) } + park.first().locate(center)))
        }
        val buildingLandmarks = landmarks.filter { it.height != null }
        val slots = if (density == Density.NORMAL) 3 else maxOf(3, ceil(5_200.0 / radiusMeters).toInt())
        val buildings = buildList {
            for ((index, landmark) in buildingLandmarks.withIndex()) {
                if (landmark.point.length() <= radiusMeters) {
                    add(building(center, index + 1L, landmark.point, landmark.width, landmark.depth,
                        landmark.height, null, landmark.name, landmark.lShape))
                }
            }
            val lotSize = (BLOCK - 12) / slots
            for (blockEast in -blocks until blocks) for (blockNorth in -blocks until blocks) {
                val random = Random(seed xor (blockEast * 1_000_003L + blockNorth * 97_409L))
                for (eastLot in 0 until slots) for (northLot in 0 until slots) {
                    val width = lotSize * random.nextDouble(0.49, 0.87)
                    val depth = lotSize * random.nextDouble(0.48, 0.86)
                    val point = Point(
                        blockEast * BLOCK + 6 + (eastLot + random.nextDouble(0.44, 0.56)) * lotSize,
                        blockNorth * BLOCK + 6 + (northLot + random.nextDouble(0.44, 0.56)) * lotSize,
                    )
                    if (point.length() > radiusMeters || reserved(point, width, depth, buildingLandmarks)) continue
                    val height = if (density == Density.DENSE) {
                        random.nextDouble(6.0, 112.0)
                    } else {
                        val districtDensity = when {
                            point.length() <= 160 -> 0.86
                            point.length() <= 300 -> 0.77
                            (blockEast + blockNorth) % 3 == 0 -> 0.49
                            else -> 0.66
                        }
                        if (random.nextDouble() > districtDensity) continue
                        val downtown = point.north in 63.0..204.0 && point.east in -190.0..80.0
                        val upper = if (downtown) 44.0 else 27.0
                        if (downtown && random.nextDouble() < 0.10) random.nextDouble(46.0, 70.0)
                        else random.nextDouble(6.0, upper)
                    }
                    val levelsOnly = random.nextInt(5) == 0
                    add(building(center, size + 100L, point, width, depth,
                        if (levelsOnly) null else height,
                        if (levelsOnly) (height / 3.2).toInt().coerceAtLeast(2) else null,
                        null, random.nextInt(5) == 0))
                }
            }
        }
        val pois = landmarks.filter { it.point.length() <= radiusMeters }.map { landmark ->
            val buildingIndex = buildingLandmarks.indexOf(landmark)
            Poi("demo:${landmark.key}", landmark.name, landmark.point.locate(center), landmark.category,
                landmark.height, false, null, landmark.importance, source = PoiSource.DEMO,
                buildingId = if (buildingIndex >= 0) buildingIndex + 1L else null)
        }
        return MapFeatures(buildings, roads, rails, areas, pois) to pois
    }

    private fun reserved(point: Point, width: Double, depth: Double, landmarks: List<Landmark>): Boolean {
        if (abs(point.east - riverEast(point.north)) < width / 2 + riverHalfWidth(point.north) + 4) return true
        if (abs(point.north - railNorth(point.east)) < depth / 2 + 4) return true
        if (point.east + width / 2 > -94 && point.east - width / 2 < -11 &&
            point.north + depth / 2 > 11 && point.north - depth / 2 < 87) return true
        return landmarks.any {
            abs(point.east - it.point.east) < (width + it.width) / 2 + 4 &&
                abs(point.north - it.point.north) < (depth + it.depth) / 2 + 4
        }
    }

    private fun building(
        origin: LatLng, id: Long, point: Point, width: Double, depth: Double,
        height: Double?, levels: Int?, name: String?, lShape: Boolean,
    ): BuildingFeature {
        val left = point.east - width / 2
        val right = point.east + width / 2
        val bottom = point.north - depth / 2
        val top = point.north + depth / 2
        val outline = if (lShape) listOf(Point(left, bottom), Point(right, bottom), Point(right, point.north + depth * 0.12),
            Point(point.east - width * 0.10, point.north + depth * 0.12),
            Point(point.east - width * 0.10, top), Point(left, top))
        else listOf(Point(left, bottom), Point(right, bottom), Point(right, top), Point(left, top))
        return BuildingFeature(id, outline.map { it.locate(origin) }, height, null, levels, name, "yes")
    }

    private fun riverEast(north: Double): Double = 117 + north * 0.21 + 26 * sin(north / 116)
    private fun riverHalfWidth(north: Double): Double = 13 + 4 * sin(north / 73)
    private fun railNorth(east: Double): Double = -46 - east * 0.59 + 12 * sin(east / 92)

    private data class Point(val east: Double, val north: Double) {
        fun locate(origin: LatLng) = GeoMath.fromEnu(origin, east, north)
        fun length() = hypot(east, north)
    }

    private data class Landmark(
        val key: String, val name: String, val point: Point, val category: PoiCategory, val importance: Double,
        val height: Double? = null, val width: Double = 0.0, val depth: Double = 0.0, val lShape: Boolean = false,
    )

    private fun landmarks() = listOf(
        Landmark("tower", "光輪タワー", Point(55.0, 67.0), PoiCategory.TOWER, 0.98, 120.0, 23.0, 25.0),
        Landmark("station", "中央駅", Point(-42.0, -31.0), PoiCategory.STATION, 0.94, 13.0, 51.0, 18.0),
        Landmark("shrine", "白波神社", Point(40.0, -42.0), PoiCategory.TEMPLE_SHRINE, 0.82, 9.0, 19.0, 18.0),
        Landmark("museum", "北庭博物館", Point(-54.0, 126.0), PoiCategory.MUSEUM, 0.84, 17.0, 42.0, 27.0, true),
        Landmark("west-tower", "東雲ビル", Point(-120.0, 53.0), PoiCategory.BUILDING, 0.88, 79.0, 22.0, 26.0, true),
        Landmark("north-tower", "北環展望楼", Point(46.0, 232.0), PoiCategory.LANDMARK, 0.86, 108.0, 27.0, 26.0),
        Landmark("park", "白波公園", Point(-69.0, 61.0), PoiCategory.PARK, 0.66),
        Landmark("user", "PIN 01", Point(4.0, -58.0), PoiCategory.USER, 1.0),
        Landmark("import", "水辺広場", Point(140.0, -60.0), PoiCategory.IMPORTED, 0.72),
    )
}
