// Shortest-angle placement follows aura-walk-info/ui/hud/SkyBandModel.kt.
package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import kotlin.math.abs

internal data class CompassTick(val bearingDegrees: Int, val position: Double, val label: String?)
internal data class CompassPin(val placement: ArPinPlacement, val position: Double)

internal data class CompassBand(
    val headBearingDegrees: Double? = null,
    val ticks: List<CompassTick> = emptyList(),
    val pins: List<CompassPin> = emptyList(),
    val offscreenLeft: Int = 0,
    val offscreenRight: Int = 0,
)

internal object CompassBandModel {
    private const val HALF_WIDTH_DEGREES = 28.0
    private val cardinals = mapOf(0 to "N", 90 to "E", 180 to "S", 270 to "W")

    fun layout(headYawDegrees: Double?, north: NorthEstimate?, pins: List<ArPinPlacement>): CompassBand {
        if (headYawDegrees == null || !headYawDegrees.isFinite() || north == null) return CompassBand()
        val headBearing = north.bearingForYaw(headYawDegrees)
        val ticks = (0 until 360 step 15).mapNotNull { bearing ->
            val relative = relativeBearing(bearing.toDouble(), headBearing)
            if (abs(relative) > HALF_WIDTH_DEGREES) null
            else CompassTick(bearing, relative / HALF_WIDTH_DEGREES, cardinals[bearing])
        }.sortedBy { it.position }

        var left = 0
        var right = 0
        val marks = buildList {
            for (pin in pins) {
                val relative = relativeBearing(pin.bearingDegrees, headBearing)
                when {
                    relative < -HALF_WIDTH_DEGREES -> left++
                    relative > HALF_WIDTH_DEGREES -> right++
                    else -> add(CompassPin(pin, relative / HALF_WIDTH_DEGREES))
                }
            }
        }
        return CompassBand(headBearing, ticks, marks, left, right)
    }
}
