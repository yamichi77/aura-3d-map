package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.wiki.mergeWikipediaPois
import io.github.yamichi77.aura3dmaps.data.wikidata.withWikidataHeights
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge

class PoiAreaRepository(
    private val tiles: OsmTileRepository,
    private val nearbyArticles: (suspend (LatLng, Boolean) -> List<Poi>)? = null,
) {
    fun poisAround(center: LatLng, demo: Boolean = false): Flow<List<Poi>> {
        val osm = osmPoisAround(center, demo)
        val search = nearbyArticles
        val pois = if (search == null) osm else osm.combine(flow {
            emit(emptyList())
            emit(search(center, demo))
        }, ::mergeWikipediaPois)
        return pois.withWikidataHeights(tiles.wikidata, demo, { it }, { _, pins -> pins }).flowOn(Dispatchers.Default)
    }

    private fun osmPoisAround(center: LatLng, demo: Boolean): Flow<List<Poi>> = flow {
        val overpass = linkedMapOf<String, Poi>()
        val vector = linkedMapOf<String, Poi>()
        emit(emptyList<Poi>())
        val localRange = 2_000.0
        val farRange = 10_000.0
        fun load(radius: Double, zoom: Int, feed: MutableMap<String, Poi>, fetch: suspend (TileKey) -> TileResult) = flow {
            for (key in TileMath.tilesCovering(center, radius, zoom).distinct()) {
                val tile = fetch(key).features
                val pois = tile.pois.filter { poi ->
                    // The Tokyo Tower record is in a bundled z14 POI tile, outside the local radius.
                    val range = if (demo && zoom == 14 &&
                        (poi.category == PoiCategory.TOWER || (poi.heightMeters ?: 0.0) >= 150.0)
                    ) farRange else radius
                    GeoMath.distanceMeters(center, poi.position) <= range
                }
                if (pois.isNotEmpty() || tile.buildings.isNotEmpty()) emit(feed to pois)
            }
        }
        val osm = flow {
            load(localRange, 14, overpass) { tiles.poiTile(it, demo) }.collect { emit(it) }
            load(farRange, 12, overpass) { tiles.farTile(it, demo) }.collect { emit(it) }
        }
        val mvt = load(localRange, 14, vector) { tiles.vectorTiles.tile(it, demo) }
        merge(osm, mvt).collect { (feed, pois) ->
            pois.forEach { feed.putIfAbsent(it.id, it) }
            emit(mergeOsmPois(overpass.values.toList(), vector.values.toList()).map { tiles.resolveLocalHeight(it, demo) })
        }
    }.distinctUntilChanged()
}
