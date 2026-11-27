package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.diorama.geometry.DioramaView
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.geo.LatLng

internal data class HoloDrag(val displacement: Vec2, val rotationDegrees: Double)

internal data class HoloViewState(
    val center: LatLng,
    val radiusMeters: Int = 300,
    val rotationDegrees: Double = 0.0,
    val selectedPin: Poi? = null,
    val drag: HoloDrag? = null,
    val noFix: Boolean = false,
    val pan: HoloPanTiming? = null,
    val cluster: List<Poi> = emptyList(),
) {
    init {
        require(radiusMeters in RADII && rotationDegrees.isFinite())
    }

    fun geometryView() = DioramaView(center, radiusMeters.toDouble(), rotationDegrees)

    companion object {
        val RADII = listOf(150, 300, 600)
    }
}
