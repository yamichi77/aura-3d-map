package io.github.yamichi77.aura3dmaps.data.model

import io.github.yamichi77.aura3dmaps.geo.LatLng

data class UserPin(
    val id: String,
    val name: String,
    val position: LatLng,
    val createdAtMillis: Long,
    val note: String = "",
    val showInRealSpace: Boolean = true,
)
