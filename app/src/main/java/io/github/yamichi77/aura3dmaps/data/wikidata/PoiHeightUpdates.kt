package io.github.yamichi77.aura3dmaps.data.wikidata

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.osm.HeightResolver
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun <T : Any> Flow<T>.withWikidataHeights(
    client: WikidataClient,
    demo: Boolean,
    poisOf: (T) -> List<Poi>,
    replacePois: (T, List<Poi>) -> T,
): Flow<T> = channelFlow {
    // Coalesce IDs as tiles arrive while a Wikidata request is in flight.
    val requests = Channel<List<String>>(Channel.CONFLATED)
    val ids = linkedSetOf<String>()
    val heights = mutableMapOf<String, Double>()
    val lock = Mutex()
    var latest: T? = null

    fun enrich(snapshot: T): T {
        val pois = poisOf(snapshot)
        val updated = pois.map { poi ->
            heights[poi.tags["wikidata"]]?.let { HeightResolver.resolve(poi, it) } ?: poi
        }
        return if (updated == pois) snapshot else replacePois(snapshot, updated)
    }

    launch {
        val attempted = mutableSetOf<String>()
        for (pending in requests) {
            val found = client.heights(pending.filter(attempted::add), demo).mapNotNull { (id, value) ->
                value?.let { id to it }
            }
            if (found.isNotEmpty()) lock.withLock {
                val snapshot = checkNotNull(latest)
                val before = enrich(snapshot)
                heights.putAll(found)
                val after = enrich(snapshot)
                if (after != before) send(after)
            }
        }
    }
    try {
        collect { snapshot ->
            lock.withLock {
                latest = snapshot
                send(enrich(snapshot))
                if (ids.addAll(poisOf(snapshot).mapNotNull { it.tags["wikidata"] })) {
                    requests.trySend(ids.toList())
                }
            }
        }
    } finally {
        requests.close()
    }
}
