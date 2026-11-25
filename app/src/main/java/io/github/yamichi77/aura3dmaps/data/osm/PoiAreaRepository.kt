package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.wikidata.withWikidataHeights
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

class PoiAreaRepository(private val tiles: OsmTileRepository) {
    /** The osm: and mvt: ID prefixes identify the feed for both kinds of OSM POI. */
    fun poisAround(center: LatLng, demo: Boolean = false): Flow<List<Poi>> = flow<List<Poi>> {
        val pois = linkedMapOf<String, Poi>()
        emit(emptyList())
        val localRange = 2_000.0
        val farRange = 10_000.0
        suspend fun load(radius: Double, zoom: Int, fetch: suspend (TileKey) -> TileResult) {
            for (key in TileMath.tilesCovering(center, radius, zoom).distinct()) {
                var changed = false
                for (poi in fetch(key).features.pois) {
                    // The Tokyo Tower record is in a bundled z14 POI tile, outside the local radius.
                    val range = if (demo && zoom == 14 &&
                        (poi.category == PoiCategory.TOWER || (poi.heightMeters ?: 0.0) >= 150.0)
                    ) farRange else radius
                    if (poi.id !in pois && GeoMath.distanceMeters(center, poi.position) <= range) {
                        pois[poi.id] = tiles.resolveLocalHeight(poi, demo)
                        changed = true
                    }
                }
                if (changed) emit(pois.values.toList())
            }
        }
        load(localRange, 14) { key ->
            val overpass = tiles.poiTile(key, demo)
            if (overpass.source != TileSource.NONE) overpass else tiles.vectorTiles.tile(key, demo)
        }
        load(farRange, 12) { tiles.farTile(it, demo) }
    }.withWikidataHeights(tiles.wikidata, demo, { it }, { _, pois -> pois }).flowOn(Dispatchers.Default)
}
