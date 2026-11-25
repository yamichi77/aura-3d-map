package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.coordinates
import io.github.yamichi77.aura3dmaps.data.model.AreaFeature
import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.RailFeature
import io.github.yamichi77.aura3dmaps.data.model.RoadFeature
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.wrapLongitude
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object OverpassParser {
    fun parse(json: String): MapFeatures = parse(json, includeGeometry = true, far = false)

    fun parsePois(json: String, far: Boolean = false): MapFeatures =
        parse(json, includeGeometry = false, far = far)

    private fun parse(json: String, includeGeometry: Boolean, far: Boolean): MapFeatures {
        val root = JSONObject(json)
        if (root.has("remark")) throw JSONException("Overpass reported an incomplete response")
        val elements = root.getJSONArray("elements")
        val buildings = mutableListOf<BuildingFeature>()
        val roads = mutableListOf<RoadFeature>()
        val rails = mutableListOf<RailFeature>()
        val areas = mutableListOf<AreaFeature>()
        val pois = mutableListOf<Poi>()

        for (index in 0 until elements.length()) {
            val element = elements.optJSONObject(index) ?: continue
            val type = element.optString("type")
            val id = element.optLong("id").takeIf { it > 0 } ?: continue
            if (type !in setOf("node", "way", "relation")) continue
            val tags = element.optJSONObject("tags")?.let { obj ->
                obj.keys().asSequence().mapNotNull { key -> (obj.opt(key) as? String)?.let { key to it } }.toMap()
            }.orEmpty()
            if (tags.isEmpty()) continue

            val way = if (type == "way") element.optJSONArray("geometry").toPoints() else null
            val rings = when (type) {
                "way" -> listOfNotNull(way?.ring())
                "relation" -> if (includeGeometry) exteriorRings(element.optJSONArray("members")) else emptyList()
                else -> emptyList()
            }
            if (includeGeometry) {
                if (type == "way" && way != null && way.size >= 2) {
                    OverpassQueries.roads[tags["highway"]]?.let { roads += RoadFeature(id, it, way) }
                    if (tags["railway"] in OverpassQueries.rails) rails += RailFeature(id, way)
                }
                val kind = when {
                    tags["natural"] == "water" || tags["waterway"] == "riverbank" -> AreaKind.WATER
                    tags["leisure"] == "park" -> AreaKind.PARK
                    else -> null
                }
                for ((ringIndex, ring) in rings.withIndex()) {
                    val featureId = if (type == "relation") relationRingId(id, ringIndex) else id
                    if (PoiClassifier.isBuilding(tags)) {
                        buildings += BuildingFeature(
                            featureId, ring, PoiClassifier.parseHeight(tags["height"]),
                            PoiClassifier.parseHeight(tags["min_height"]),
                            tags["building:levels"]?.toIntOrNull()?.takeIf { it > 0 },
                            PoiClassifier.nameOf(tags), tags["building"],
                        )
                    }
                    if (kind != null) areas += AreaFeature(featureId, kind, ring)
                }
            }

            val position = element.optJSONObject("center")?.toPoint() ?: element.toPoint()
                ?: (rings.firstOrNull() ?: (way.takeUnless {
                    PoiClassifier.isBuilding(tags) || tags["leisure"] == "park"
                }))?.boundsCenter() ?: continue
            val poi = PoiClassifier.classify("osm:$type:$id", position, tags, far) ?: continue
            val buildingId = if (!includeGeometry && PoiClassifier.isBuilding(tags)) {
                when (type) {
                    "way" -> id
                    "relation" -> relationRingId(id, 0)
                    else -> null
                }
            } else null
            pois += poi.copy(tags = MapFeaturesCodec.retainedPoiTags(poi.tags), buildingId = buildingId)
        }
        return MapFeatures(buildings, roads, rails, areas, PoiBuildingLinker.link(pois, buildings))
    }

    private fun relationRingId(id: Long, index: Int): Long =
        // Positive IDs belong to ways. Reserve the high negative range for extra exterior rings.
        if (index == 0) -id else Long.MIN_VALUE or (id shl 16) or index.toLong()

    private fun exteriorRings(members: JSONArray?): List<List<LatLng>> {
        if (members == null) return emptyList()
        val pieces = (0 until members.length()).mapNotNull { index ->
            val member = members.optJSONObject(index) ?: return@mapNotNull null
            if (member.optString("type") != "way" || member.optString("role") != "outer") return@mapNotNull null
            val points = member.optJSONArray("geometry").toPoints()?.takeIf { it.size >= 2 }
                ?: return@mapNotNull null
            member.optLong("ref") to points
        }.sortedBy { it.first }.map { it.second }.toMutableList()
        val rings = mutableListOf<List<LatLng>>()
        while (pieces.isNotEmpty()) {
            val chain = pieces.removeAt(0).toMutableList()
            while (chain.first() != chain.last()) {
                val end = chain.last()
                val next = pieces.indexOfFirst {
                    it.first() != it.last() && (it.first() == end || it.last() == end)
                }
                if (next < 0) break
                val segment = pieces.removeAt(next)
                chain.addAll((if (segment.first() == end) segment else segment.asReversed()).drop(1))
            }
            chain.ring()?.let(rings::add)
        }
        return rings
    }

    private fun JSONObject.toPoint(): LatLng? = coordinates(optDouble("lat"), optDouble("lon"))

    private fun JSONArray?.toPoints(): List<LatLng>? {
        if (this == null) return null
        return List(length()) { index -> optJSONObject(index)?.toPoint() ?: return null }
    }

    private fun List<LatLng>.ring(): List<LatLng>? {
        if (size < 4 || first() != last()) return null
        return dropLast(1).takeIf { it.distinct().size >= 3 }
    }

    private fun List<LatLng>.boundsCenter(): LatLng? {
        val first = firstOrNull() ?: return null
        val offsets = map { wrapLongitude(it.lng - first.lng) }
        return LatLng(
            (minOf { it.lat } + maxOf { it.lat }) / 2,
            wrapLongitude(first.lng + (offsets.min() + offsets.max()) / 2),
        )
    }
}
