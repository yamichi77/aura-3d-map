package io.github.yamichi77.aura3dmaps.data.address

// Ported from aura-walk-info/location/AddressRepository.kt.
data class AddressParts(
    val prefecture: String? = null,
    val city: String? = null,
    val town: String? = null,
    val chome: String? = null,
)

fun interface ReverseGeocoder {
    suspend fun lookup(latitude: Double, longitude: Double): AddressParts?
}
