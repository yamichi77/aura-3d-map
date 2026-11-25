package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaView
import io.github.yamichi77.aura3dmaps.geo.LatLng

internal data class HoloViewState(
    val center: LatLng,
    val radiusMeters: Int = 300,
    val rotationDegrees: Double = 0.0,
) {
    init {
        require(radiusMeters in RADII && rotationDegrees.isFinite())
    }

    fun geometryView() = DioramaView(center, radiusMeters.toDouble(), rotationDegrees)

    companion object {
        val RADII = setOf(150, 300, 600)
    }
}
