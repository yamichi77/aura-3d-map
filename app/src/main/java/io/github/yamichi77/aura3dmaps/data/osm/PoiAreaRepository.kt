package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

class PoiAreaRepository(private val tiles: OsmTileRepository) {
    internal suspend fun overpassTile(key: TileKey, demo: Boolean): TileResult = tiles.poiTile(key, demo)

    /** The osm: and mvt: ID prefixes identify the feed for both kinds of OSM POI. */
    fun poisAround(center: LatLng, demo: Boolean = false): Flow<List<Poi>> = flow {
        val pois = linkedMapOf<String, Poi>()
        emit(emptyList())
        suspend fun load(radius: Double, zoom: Int, fetch: suspend (TileKey) -> TileResult) {
            for (key in TileMath.tilesCovering(center, radius, zoom).distinct()) {
                var changed = false
                for (poi in fetch(key).features.pois) {
                    if (poi.id !in pois && GeoMath.distanceMeters(center, poi.position) <= radius) {
                        pois[poi.id] = poi
                        changed = true
                    }
                }
                if (changed) emit(pois.values.toList())
            }
        }
        load(2_000.0, 14) { key ->
            val overpass = overpassTile(key, demo)
            if (overpass.source != TileSource.NONE) overpass else tiles.vectorTiles.tile(key, demo)
        }
        load(10_000.0, 12) { tiles.farTile(it, demo) }
    }.flowOn(Dispatchers.Default)
}
