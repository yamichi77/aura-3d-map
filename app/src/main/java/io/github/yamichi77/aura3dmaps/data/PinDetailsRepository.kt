package io.github.yamichi77.aura3dmaps.data

import io.github.yamichi77.aura3dmaps.data.address.JapaneseAddressFormatter
import io.github.yamichi77.aura3dmaps.data.address.ReverseGeocoder
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.osm.PoiClassifier
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaSummaryClient
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaSummarySource
import io.github.yamichi77.aura3dmaps.data.wikidata.CommonsPhoto
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataDetails
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class PinDetailsRepository(
    private val geocoder: ReverseGeocoder,
    private val wikipedia: WikipediaSummarySource,
    private val groundElevation: suspend (LatLng, Boolean) -> Double?,
    private val wikidata: suspend (String) -> WikidataDetails? = { null },
    private val commonsPhoto: suspend (String) -> CommonsPhoto? = { null },
) {
    private val addresses = LinkedHashMap<LatLng, String>(64, 0.75f, true)

    suspend fun details(poi: Poi, demo: Boolean = false): PinDetails = coroutineScope {
        val address = async { addressAt(poi.position) }
        val entity = async { poi.tags["wikidata"]?.let { optionalData { wikidata(it) } } }
        val summary = async {
            val explicit = poi.tags["wikipedia"]
            val tag = explicit?.takeIf { WikipediaSummaryClient.japaneseTitle(it) != null }
                ?: entity.await()?.japaneseArticle?.let { "ja:$it" }
            val text = tag?.let { optionalData { wikipedia.summary(it) } }?.takeIf(String::isNotBlank)
            text?.let { it to WikipediaSummaryClient.articleUrl(tag) }
        }
        val photo = async { entity.await()?.image?.let { optionalData { commonsPhoto(it) } } }
        val elevation = async {
            optionalData { groundElevation(poi.position, demo) }?.takeIf(Double::isFinite)
        }
        val item = entity.await()
        val wiki = summary.await()
        val osmText = poi.tags["description"]?.trim()?.takeIf(String::isNotEmpty)
        val fullDescription = wiki?.first ?: item?.description ?: osmText
        val description = fullDescription?.let(::shorten)
        val fromOsm = poi.source == PoiSource.OSM || poi.source == PoiSource.DEMO
        val gsiElevation = elevation.await()
        PinDetails(
            poi = poi,
            address = address.await() ?: osmAddress(poi.tags),
            description = description,
            descriptionSource = when {
                wiki != null -> "Wikipedia（CC BY-SA）"
                item?.description != null -> "Wikidata"
                osmText != null && fromOsm -> "© OpenStreetMap contributors"
                else -> null
            },
            groundElevationMeters = gsiElevation ?: PoiClassifier.parseHeight(poi.tags["ele"]) ?: poi.groundElevationMeters,
            openingHours = poi.tags["opening_hours"]?.trim()?.takeIf(String::isNotEmpty),
            website = item?.website ?: poi.tags["website"]?.trim()?.takeIf(String::isNotEmpty),
            wikidata = item,
            photo = photo.await(),
            wikipediaArticleUrl = wiki?.second,
            descriptionShortened = fullDescription != description,
            elevationFromGsi = gsiElevation != null,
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
