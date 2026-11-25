package io.github.yamichi77.aura3dmaps.data.pins

import io.github.yamichi77.aura3dmaps.data.coordinates
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.nonBlankString
import io.github.yamichi77.aura3dmaps.data.osm.PoiClassifier
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

class PinImport(private val externalFilesDir: File?, private val warn: (String) -> Unit) {
    suspend fun load(): List<Poi> = withContext(Dispatchers.IO) {
        val directory = externalFilesDir?.resolve("pins") ?: return@withContext emptyList()
        directory.listFiles().orEmpty().filter { it.isFile && it.extension.equals("geojson", ignoreCase = true) }
            .sortedBy(File::getName)
            .flatMap { file ->
                try {
                    parse(file.readText(), file.name)
                } catch (_: IOException) {
                    warn("Could not read a GeoJSON file")
                    emptyList()
                }
            }
    }

    fun parse(json: String, fileName: String): List<Poi> {
        val root = try {
            JSONObject(json)
        } catch (_: JSONException) {
            warn("Invalid GeoJSON file")
            return emptyList()
        }
        val features = when (root.optString("type")) {
            "Feature" -> listOf(root)
            "FeatureCollection" -> root.optJSONArray("features")?.let { rows ->
                List(rows.length()) { rows.optJSONObject(it) }
            }
            else -> null
        }
        if (features == null) {
            warn("Expected a GeoJSON Feature or FeatureCollection")
            return emptyList()
        }
        return features.mapIndexedNotNull { index, feature ->
            val poi = feature?.toPoi("import:$fileName:$index")
            if (poi == null) warn("Skipped invalid GeoJSON Point Feature at index $index")
            poi
        }
    }

    private fun JSONObject.toPoi(id: String): Poi? {
        if (optString("type") != "Feature") return null
        val geometry = optJSONObject("geometry") ?: return null
        if (geometry.optString("type") != "Point") return null
        val points = geometry.optJSONArray("coordinates") ?: return null
        val longitude = (points.opt(0) as? Number)?.toDouble() ?: return null
        val latitude = (points.opt(1) as? Number)?.toDouble() ?: return null
        val position = coordinates(latitude, longitude) ?: return null
        val properties = optJSONObject("properties") ?: return null
        val name = properties.nonBlankString("name") ?: return null
        val description = properties.nonBlankString("description")
        val height = when (val value = properties.opt("height")) {
            is Number -> value.toDouble().takeIf(Double::isFinite)
            is String -> PoiClassifier.parseHeight(value)
            else -> null
        }
        val tags = if (description == null) emptyMap() else mapOf("description" to description)
        return Poi(id, name, position, PoiCategory.IMPORTED, height, false, null, 0.9, tags, PoiSource.IMPORT)
    }
}
