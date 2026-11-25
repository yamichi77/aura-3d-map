package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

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
    fun mapArea(center: LatLng, radiusMeters: Double, demo: Boolean = false): Flow<MapAreaSnapshot> = flow {
        val keys = TileMath.tilesCovering(center, radiusMeters * 1.3, 16).distinct()
        var features = MapFeatures()
        var failed = 0
        var networkFailure = false
        emit(MapAreaSnapshot(features, keys.size, failed, !isOnline()))
        for ((index, key) in keys.withIndex()) {
            val tile = tiles.mapTile(key, demo)
            if (tile.source == TileSource.NONE) failed++
            networkFailure = networkFailure || tile.failure == TileFailure.NETWORK || tile.failure == TileFailure.OFFLINE
            features += tile.features
            features = features.copy(pois = PoiBuildingLinker.link(features.pois, features.buildings))
            emit(MapAreaSnapshot(features, keys.lastIndex - index, failed, !isOnline() || networkFailure))
        }
    }.flowOn(Dispatchers.Default)
}
