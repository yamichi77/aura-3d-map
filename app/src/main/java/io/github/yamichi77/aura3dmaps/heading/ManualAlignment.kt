package io.github.yamichi77.aura3dmaps.heading

import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng

/** Session-local alignment. Call on the same dispatcher as [NorthResolver]. */
internal class ManualAlignment {
    var estimate: NorthEstimate? = null
        private set

    fun alignToLandmark(headYawDegrees: Double, from: LatLng, landmark: LatLng): NorthEstimate {
        val bearing = GeoMath.bearingDegrees(from, landmark)
        val offset = normalizeDegrees(bearing - HeadingAxes.YAW_TO_CLOCKWISE * headYawDegrees)
        return NorthEstimate(offset, UNCERTAINTY_DEGREES).also { estimate = it }
    }

    /** Positive deltas move the pins clockwise in perception space. */
    fun rotate(current: NorthEstimate, deltaDegrees: Double): NorthEstimate =
        NorthEstimate(normalizeDegrees(current.offsetDegrees - deltaDegrees), UNCERTAINTY_DEGREES)
            .also { estimate = it }

    fun invalidate() {
        estimate = null
    }

    private companion object {
        const val UNCERTAINTY_DEGREES = 3.0
    }
}
