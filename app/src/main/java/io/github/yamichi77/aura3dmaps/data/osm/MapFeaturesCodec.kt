package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.AreaFeature
import io.github.yamichi77.aura3dmaps.data.model.AreaKind
import io.github.yamichi77.aura3dmaps.data.model.BuildingFeature
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.RailFeature
import io.github.yamichi77.aura3dmaps.data.model.RoadClass
import io.github.yamichi77.aura3dmaps.data.model.RoadFeature
import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONArray
import org.json.JSONObject

object MapFeaturesCodec {
    private val poiKeys = setOf(
        "wikipedia", "wikidata", "description", "opening_hours", "website", "ele", "height", "building:levels",
        "tourism", "historic", "shop", "amenity", "building",
        "operator", "architect", "start_date", "heritage", "heritage:operator", "phone", "cuisine",
    )

    internal fun retainedPoiTags(tags: Map<String, String>): Map<String, String> =
        tags.filterKeys { it in poiKeys || it.startsWith("addr:") }

    fun encode(features: MapFeatures): String = JSONObject()
        .put("b", JSONArray(features.buildings.map {
            row(it.id, points(it.outline), it.heightMeters, it.minHeightMeters, it.levels, it.name, it.type)
        }))
        .put("r", JSONArray(features.roads.map { row(it.id, it.roadClass.name, points(it.points)) }))
        .put("l", JSONArray(features.rails.map { row(it.id, points(it.points)) }))
        .put("a", JSONArray(features.areas.map { row(it.id, it.kind.name, points(it.outline)) }))
        .put("p", JSONArray(features.pois.map {
            row(
                it.id, it.name, point(it.position), it.category.name, it.heightMeters, it.heightIsEstimated,
                it.groundElevationMeters, it.importance, JSONObject(retainedPoiTags(it.tags)),
                it.source.name, it.buildingId, it.heightSource?.name,
            )
        })).toString()

    fun decode(json: String): MapFeatures {
        val root = JSONObject(json)
        return MapFeatures(
            buildings = root.getJSONArray("b").rows {
                BuildingFeature(
                    getLong(0), getJSONArray(1).points(), nullable(2, ::getDouble), nullable(3, ::getDouble),
                    nullable(4, ::getInt), nullable(5, ::getString), nullable(6, ::getString),
                )
            },
            roads = root.getJSONArray("r").rows {
                RoadFeature(getLong(0), RoadClass.valueOf(getString(1)), getJSONArray(2).points())
            },
            rails = root.getJSONArray("l").rows { RailFeature(getLong(0), getJSONArray(1).points()) },
            areas = root.getJSONArray("a").rows {
                AreaFeature(getLong(0), AreaKind.valueOf(getString(1)), getJSONArray(2).points())
            },
            pois = root.getJSONArray("p").rows {
                val tags = getJSONObject(8).let { tags -> tags.keys().asSequence().associateWith(tags::getString) }
                val id = getString(0)
                val height = nullable(4, ::getDouble)
                val heightSource = if (length() >= 12) nullable(11, ::getString)?.let(HeightSource::valueOf)
                    else legacyHeightSource(id, height, getBoolean(5), tags)
                Poi(
                    id, getString(1), getJSONArray(2).point(), PoiCategory.valueOf(getString(3)),
                    height, heightSource, nullable(6, ::getDouble), getDouble(7),
                    tags, PoiSource.valueOf(getString(9)), nullable(10, ::getLong),
                )
            },
        )
    }

    private fun legacyHeightSource(id: String, height: Double?, estimated: Boolean, tags: Map<String, String>) = when {
        height == null -> null
        estimated && HeightResolver.levelsHeight(tags) != null -> HeightSource.LEVELS
        estimated -> HeightSource.DEFAULT
        id.startsWith("mvt:") -> HeightSource.VECTOR_TILE
        id.startsWith("osm:") -> HeightSource.OSM_TAG
        else -> null
    }

    fun readGzip(input: InputStream): MapFeatures =
        GZIPInputStream(input).bufferedReader(Charsets.UTF_8).use { decode(it.readText()) }

    fun writeGzip(features: MapFeatures, output: OutputStream) {
        GZIPOutputStream(output).bufferedWriter(Charsets.UTF_8).use { it.write(encode(features)) }
    }

    private fun row(vararg cells: Any?): JSONArray = JSONArray(cells.map { it ?: JSONObject.NULL })
    private fun point(p: LatLng) = row(p.lat, p.lng)
    private fun points(positions: List<LatLng>) = JSONArray(positions.map(::point))
    private fun JSONArray.point() = LatLng(getDouble(0), getDouble(1))
    private fun JSONArray.points() = rows { point() }
    private fun <T> JSONArray.rows(read: JSONArray.() -> T) = List(length()) { getJSONArray(it).read() }
    private fun <T> JSONArray.nullable(index: Int, read: (Int) -> T): T? = if (isNull(index)) null else read(index)
}
