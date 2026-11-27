package io.github.yamichi77.aura3dmaps.data.mvt

import io.github.yamichi77.aura3dmaps.data.model.AreaFeature
import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.RailFeature
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.data.model.RoadFeature
import io.github.yamichi77.aura3dmaps.data.osm.OverpassQueries
import io.github.yamichi77.aura3dmaps.data.osm.PoiBuildingLinker
import io.github.yamichi77.aura3dmaps.data.osm.PoiClassifier
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath

internal object OpenMapTilesMapper {
    private val layers = setOf("building", "transportation", "water", "park", "landcover", "poi")

    fun decode(key: TileKey, bytes: ByteArray): MapFeatures = map(key, MvtDecoder.decode(bytes, layers))

    fun map(key: TileKey, layers: List<MvtLayer>): MapFeatures {
        val buildings = mutableListOf<BuildingFeature>()
        val buildingsInBuffer = mutableListOf<BuildingFeature>()
        val roads = mutableListOf<RoadFeature>()
        val rails = mutableListOf<RailFeature>()
        val areas = mutableListOf<AreaFeature>()
        val pois = mutableListOf<Poi>()
        for ((name, extent, features) in layers) {
            for (feature in features) {
                val tags = feature.tags
                fun List<MvtPoint>.positions() = map { TileMath.tilePoint(key, it.x, it.y, extent) }
                when (name) {
                    "building" -> {
                        if (feature.type != MvtType.POLYGON || tags["hide_3d"].toString().equals("true", ignoreCase = true)) continue
                        feature.paths.forEachIndexed { part, ring ->
                            val id = if (part == 0) feature.id?.toLong() else null
                            val building = BuildingFeature(
                                id ?: generatedId(key, name, feature, part), ring.positions(),
                                tags.decimal("render_height"), tags.decimal("render_min_height"),
                                null, tags["name"] as? String, tags["class"] as? String,
                            )
                            if (centroidIsInTile(ring, extent)) buildings += building else buildingsInBuffer += building
                        }
                    }
                    "transportation" -> {
                        if (feature.type != MvtType.LINE || tags["brunnel"] == "tunnel") continue
                        val road = when (tags["class"]) {
                            "motorway", "trunk", "primary", "secondary" -> RoadClass.MAJOR
                            "tertiary", "minor", "service", "track" -> RoadClass.MINOR
                            "path" -> RoadClass.PATH
                            else -> null
                        }
                        val rail = tags["class"] in setOf("rail", "transit") && tags["subclass"] in OverpassQueries.rails
                        if (road == null && !rail) continue
                        feature.paths.forEachIndexed { part, path ->
                            // Separate line pieces must survive merging adjacent tiles.
                            val id = generatedId(key, name, feature, part)
                            val points = path.positions()
                            if (road != null) roads += RoadFeature(id, road, points) else rails += RailFeature(id, points)
                        }
                    }
                    "water", "park", "landcover" -> {
                        if (feature.type != MvtType.POLYGON) continue
                        if (name == "landcover" && tags["class"] !in setOf("grass", "wood")) continue
                        val kind = if (name == "water") AreaKind.WATER else AreaKind.PARK
                        feature.paths.forEachIndexed { part, ring ->
                            areas += AreaFeature(generatedId(key, name, feature, part), kind, ring.positions())
                        }
                    }
                    "poi" -> {
                        if (feature.type != MvtType.POINT) continue
                        feature.paths.forEachIndexed { part, path ->
                            val point = path.single()
                            if (point.x in 0 until extent && point.y in 0 until extent) {
                                toPoi(key, extent, feature, part, point)?.let(pois::add)
                            }
                        }
                    }
                }
            }
        }
        val footprints = buildings + buildingsInBuffer
        val heights = footprints.associate { it.id to it.heightMeters }
        val linkedPois = PoiBuildingLinker.linkByPosition(pois, footprints).map { poi ->
            val height = heights[poi.buildingId]?.takeIf { it > 0 }
            val importance = (poi.nearbyCategory?.importance(poi.tags)
                ?: PoiClassifier.importance(poi.category, height, poi.tags)) + poi.importance
            poi.copy(heightMeters = height, heightSource = height?.let { HeightSource.VECTOR_TILE },
                importance = importance.coerceAtMost(1.0))
        }
        return MapFeatures(buildings, roads, rails, areas, linkedPois)
    }

    private fun toPoi(key: TileKey, extent: Int, feature: MvtFeature, part: Int, point: MvtPoint): Poi? {
        val tags = feature.tags
        val names = tags.filterKeys { it == "name" || it == "name:ja" }.mapValues { it.value.toString() }
        val name = PoiClassifier.nameOf(names) ?: return null
        val classes = setOf(tags["class"], tags["subclass"])
        val category = when {
            classes.any { it in OverpassQueries.towers } -> PoiCategory.TOWER
            classes.any { it in setOf("station", "railway_station", "subway_station") } -> PoiCategory.STATION
            classes.any { it in setOf("place_of_worship", "religion", "shrine", "temple", "church", "buddhist",
                "shinto", "christian", "muslim", "jewish", "hindu") } -> PoiCategory.TEMPLE_SHRINE
            classes.any { it in setOf("museum", "gallery", "art_gallery") } -> PoiCategory.MUSEUM
            classes.any { it in setOf("attraction", "monument", "memorial", "castle") } -> PoiCategory.LANDMARK
            else -> PoiCategory.OTHER
        }
        val nearby = if (category != PoiCategory.OTHER) null else when {
            classes.any { it in NearbyPoiCategory.foodAmenities || it == "beer" } -> NearbyPoiCategory.FOOD
            classes.any { it in NearbyPoiCategory.lodgingTourism || it == "lodging" } -> NearbyPoiCategory.LODGING
            classes.any { it in NearbyPoiCategory.publicAmenities } -> NearbyPoiCategory.PUBLIC
            classes.any { it in shopClasses } -> NearbyPoiCategory.SHOP
            else -> return null
        }
        val identifier = feature.id?.toString() ?: feature.index.toString()
        val suffix = if (part == 0) "" else ":$part"
        val rankBoost = tags.decimal("rank")?.takeIf { it >= 1 }?.let { 0.05 / it } ?: 0.0
        return Poi(
            "mvt:${key.z}/${key.x}/${key.y}#$identifier$suffix",
            name, TileMath.tilePoint(key, point.x, point.y, extent), category,
            null, heightSource = null, groundElevationMeters = null, importance = rankBoost,
            tags = tags.filterKeys { it == "class" || it == "subclass" || it == "rank" }.mapValues { it.value.toString() },
            source = PoiSource.OSM, nearbyCategory = nearby,
        )
    }

    // OpenMapTiles groups shop=* into several classes as well as the generic shop class.
    private val shopClasses = setOf("shop", "grocery", "convenience", "supermarket", "department_store",
        "mall", "alcohol_shop", "clothing_store", "music", "florist", "furniture", "electronics",
        "bakery", "butcher", "books", "bicycle", "kiosk", "chemist", "hairdresser", "optician", "toys")

    private fun centroidIsInTile(ring: List<MvtPoint>, extent: Int): Boolean {
        var areaTwice = 0.0
        var x = 0.0
        var y = 0.0
        var previous = ring.last()
        for (point in ring) {
            val cross = previous.cross(point)
            areaTwice += cross
            x += (previous.x.toDouble() + point.x) * cross
            y += (previous.y.toDouble() + point.y) * cross
            previous = point
        }
        val cx = x / (3 * areaTwice)
        val cy = y / (3 * areaTwice)
        return cx >= 0 && cx < extent && cy >= 0 && cy < extent
    }

    private fun generatedId(key: TileKey, layer: String, feature: MvtFeature, part: Int): Long {
        val components = listOf(key.z.toLong(), key.x.toLong(), key.y.toLong(), layer.hashCode().toLong(),
            feature.index.toLong(), part.toLong())
        return components.fold(-3750763034362895579L) { hash, value ->
            (hash xor value) * 1099511628211L
        } or Long.MIN_VALUE
    }

    private fun Map<String, Any>.decimal(key: String): Double? =
        get(key)?.toString()?.toDoubleOrNull()?.takeIf(Double::isFinite)
}
