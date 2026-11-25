package io.github.yamichi77.aura3dmaps.data

import io.github.yamichi77.aura3dmaps.data.address.JapaneseAddressFormatter
import io.github.yamichi77.aura3dmaps.data.address.ReverseGeocoder
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.osm.PoiClassifier
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaSummarySource
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class PinDetailsRepository(
    private val geocoder: ReverseGeocoder,
    private val wikipedia: WikipediaSummarySource,
    private val groundElevation: suspend (LatLng, Boolean) -> Double?,
) {
    private val addresses = LinkedHashMap<LatLng, String>(64, 0.75f, true)

    suspend fun details(poi: Poi, demo: Boolean = false): PinDetails = coroutineScope {
        val address = async { addressAt(poi.position) }
        val summary = async { optionalData { wikipedia.summary(poi.tags["wikipedia"]) }?.takeIf(String::isNotBlank) }
        val elevation = async {
            optionalData { groundElevation(poi.position, demo) }?.takeIf(Double::isFinite)
                ?: PoiClassifier.parseHeight(poi.tags["ele"])
                ?: poi.groundElevationMeters
        }
        val wikiText = summary.await()
        val osmText = poi.tags["description"]?.trim()?.takeIf(String::isNotEmpty)
        val fromOsm = poi.source == PoiSource.OSM || poi.source == PoiSource.DEMO
        PinDetails(
            poi = poi,
            address = address.await() ?: osmAddress(poi.tags),
            description = (wikiText ?: osmText)?.let(::shorten),
            descriptionSource = when {
                wikiText != null -> "Wikipedia（CC BY-SA）"
                osmText != null && fromOsm -> "© OpenStreetMap contributors"
                else -> null
            },
            groundElevationMeters = elevation.await(),
            openingHours = poi.tags["opening_hours"]?.trim()?.takeIf(String::isNotEmpty),
            website = poi.tags["website"]?.trim()?.takeIf(String::isNotEmpty),
        )
    }

    private suspend fun addressAt(position: LatLng): String? {
        synchronized(addresses) { addresses[position] }?.let { return it }
        val parts = optionalData { geocoder.lookup(position.lat, position.lng) } ?: return null
        val text = JapaneseAddressFormatter.twoLines(parts).joinToString("").takeIf(String::isNotBlank) ?: return null
        synchronized(addresses) {
            addresses[position] = text
            if (addresses.size > 64) addresses.remove(addresses.keys.first())
        }
        return text
    }

    private fun osmAddress(tags: Map<String, String>): String? {
        fun tag(name: String) = tags["addr:$name"]?.trim()?.takeIf(String::isNotEmpty)
        return tag("full") ?: listOfNotNull(
            tag("province") ?: tag("state"), tag("county"), tag("city") ?: tag("town") ?: tag("village"),
            tag("suburb"), tag("quarter"), tag("neighbourhood"), tag("street") ?: tag("place"),
            tag("housenumber"), tag("unit"),
        ).distinct().joinToString(" ").takeIf(String::isNotEmpty)
    }

    private fun shorten(text: String): String =
        if (text.codePointCount(0, text.length) <= 120) text else text.substring(0, text.offsetByCodePoints(0, 120)) + "…"
}
