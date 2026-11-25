package io.github.yamichi77.aura3dmaps.data.pins

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.model.UserPin
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

class PinCatalog(userPins: UserPinRepository, importedPins: StateFlow<List<Poi>>, scope: CoroutineScope) {
    private val osmPois = MutableStateFlow<List<Poi>>(emptyList())
    private val pins = combine(osmPois, userPins.pins, importedPins) { osm, users, incoming ->
        (osm + users.map(::userPoi) + incoming).distinctBy(Poi::id)
    }.stateIn(scope, SharingStarted.Eagerly, userPins.pins.value.map(::userPoi) + importedPins.value)

    fun replaceOsmPois(pois: List<Poi>) {
        osmPois.value = pois
    }

    fun all(): StateFlow<List<Poi>> = pins
    fun find(id: String): Poi? = pins.value.firstOrNull { it.id == id }
    fun near(center: LatLng, radiusMeters: Double): List<Poi> =
        pins.value.filter { GeoMath.distanceMeters(center, it.position) <= radiusMeters }

    private fun userPoi(pin: UserPin): Poi = Poi(
        id = "user:${pin.id}",
        name = pin.name,
        position = pin.position,
        category = PoiCategory.USER,
        heightMeters = null,
        heightIsEstimated = false,
        groundElevationMeters = null,
        importance = 1.0,
        tags = if (pin.note.isBlank()) emptyMap() else mapOf("description" to pin.note),
        source = PoiSource.USER,
    )
}
