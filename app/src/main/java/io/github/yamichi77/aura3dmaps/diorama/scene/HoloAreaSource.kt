package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.demo.SyntheticCity
import io.github.yamichi77.aura3dmaps.data.model.MapFeatures
import io.github.yamichi77.aura3dmaps.data.osm.MapAreaRepository
import io.github.yamichi77.aura3dmaps.data.osm.MapAreaSnapshot
import io.github.yamichi77.aura3dmaps.data.osm.mapAreaTiles
import io.github.yamichi77.aura3dmaps.geo.TileKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

internal class HoloAreaSource(
    private val areas: MapAreaRepository,
    private val hasBundledDemo: () -> Boolean,
) {
    // Keep one street layout in world coordinates so the demo pans as the requested center moves.
    private val syntheticDemo by lazy { SyntheticCity.generate(DemoDataset.TOKYO_CENTER, 1_000.0, seed = 77).first }
    private val demoAreas = LinkedHashMap<List<TileKey>, MapAreaSnapshot>(4, 0.75f, true)

    fun observe(view: HoloViewState, demo: Boolean): Flow<MapAreaSnapshot> =
        areas.withNearbyArticles(view.center, demo, observeTiles(view, demo))

    private fun observeTiles(view: HoloViewState, demo: Boolean): Flow<MapAreaSnapshot> = flow {
        if (demo && !hasBundledDemo()) {
            emit(synthetic())
            return@flow
        }
        val keys = mapAreaTiles(view.center, view.radiusMeters.toDouble())
        if (demo) synchronized(demoAreas) { demoAreas[keys] }?.let {
            emit(it)
            return@flow
        }
        var finalSnapshot: MapAreaSnapshot? = null
        areas.mapArea(keys, demo).collect { snapshot ->
            // A broken or incomplete bundle can still yield an empty area after the repository finishes.
            val result = if (demo && snapshot.loadingTiles == 0 && snapshot.features == MapFeatures()) {
                synthetic()
            } else snapshot
            finalSnapshot = result
            emit(result)
        }
        if (demo) finalSnapshot?.let {
            synchronized(demoAreas) {
                demoAreas[keys] = it
                if (demoAreas.size > 4) demoAreas.remove(demoAreas.keys.first())
            }
        }
    }.flowOn(Dispatchers.Default)

    private fun synthetic() = MapAreaSnapshot(syntheticDemo, loadingTiles = 0, failedTiles = 0, offline = true)
}
