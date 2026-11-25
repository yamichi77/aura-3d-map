package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.wikidata.withWikidataHeights
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge

data class MapAreaSnapshot(
    val features: MapFeatures,
    val loadingTiles: Int,
    val failedTiles: Int,
    val offline: Boolean,
)

class MapAreaRepository(
    private val tiles: OsmTileRepository,
    private val isOnline: () -> Boolean = { true },
) {
    private sealed interface Update {
        data class Shape(val tile: TileResult) : Update
        data class Overlay(val pois: List<Poi>) : Update
    }

    fun mapArea(center: LatLng, radiusMeters: Double, demo: Boolean = false): Flow<MapAreaSnapshot> = flow {
        val keys = TileMath.tilesCovering(center, radiusMeters * 1.3, 14).distinct()
        val shapes = channelFlow {
            for (pair in keys.chunked(2)) {
                coroutineScope {
                    for (tile in pair.map { key -> async { tiles.vectorTiles.tile(key, demo) } }) {
                        send(Update.Shape(tile.await()))
                    }
                }
            }
        }
        val overlays = flow {
            for (key in keys) {
                val pois = tiles.poiTile(key, demo).features.pois
                if (pois.isNotEmpty()) emit(Update.Overlay(pois))
            }
        }
        var features = MapFeatures()
        val overpass = linkedMapOf<String, Poi>()
        var loading = keys.size
        var failed = 0
        var networkFailure = false
        emit(MapAreaSnapshot(features, keys.size, failed, !isOnline()))
        merge<Update>(shapes, overlays).collect { update ->
            when (update) {
                is Update.Shape -> {
                    val tile = update.tile
                    loading--
                    if (tile.source == TileSource.NONE) failed++
                    networkFailure = networkFailure ||
                        tile.failure == TileFailure.NETWORK || tile.failure == TileFailure.OFFLINE
                    features += tile.features
                }
                is Update.Overlay -> update.pois.forEach { overpass.putIfAbsent(it.id, it) }
            }
            val byName = overpass.values.groupBy(Poi::name)
            val vectorPois = features.pois.filterNot { poi ->
                byName[poi.name].orEmpty().any { GeoMath.distanceMeters(poi.position, it.position) <= 40.0 }
            }
            val linked = PoiBuildingLinker.linkByPosition(overpass.values.toList(), features.buildings)
            val pois = (vectorPois + linked).map { tiles.resolveLocalHeight(it, demo) }
            emit(MapAreaSnapshot(features.copy(pois = pois), loading, failed, !isOnline() || networkFailure))
        }
    }.withWikidataHeights(tiles.wikidata, demo, { it.features.pois }, { snapshot, pois ->
        snapshot.copy(features = snapshot.features.copy(pois = pois))
    }).flowOn(Dispatchers.Default)
}
