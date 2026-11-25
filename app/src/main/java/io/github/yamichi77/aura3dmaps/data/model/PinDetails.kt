package io.github.yamichi77.aura3dmaps.data.model

data class PinDetails(
    val poi: Poi,
    val address: String?,
    val description: String?,
    val descriptionSource: String?,
    val groundElevationMeters: Double?,
    val openingHours: String?,
    val website: String?,
)
