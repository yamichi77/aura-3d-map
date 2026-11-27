package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.heading.HeadingAxes
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.location.MotionState
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

internal enum class ArHiddenReason { FAST, TRACKING_LOST, NO_NORTH }
internal enum class ArPinColor(val rgb: Int) {
    CYAN(0x7FDBFF), TEAL(0x9FE1CB), BLUE(0xB5D4F4), GREEN(0x7FFFB0), AMBER(0xFFC66E),
    VIOLET(0xC9A7FF), MAGENTA(0xFF7AD9), CORAL(0xFF826C), LIME(0xDFFF70), INDIGO(0x8796FF),
    AQUA(0x60FCF0), PEARL(0xF4FDFF),
}

internal data class ArPinStyle(val color: ArPinColor, val dashed: Boolean)

internal data class ArPinVisual(
    val placement: ArPinPlacement,
    val opacity: Float,
    val showLabel: Boolean,
    val isLocked: Boolean,
    val isSelected: Boolean,
    val style: ArPinStyle,
)

internal data class ArSafetyResult(
    val hiddenReason: ArHiddenReason? = null,
    val visible: List<ArPinVisual> = emptyList(),
)

internal object ArSafety {
    private const val WALKING_CENTER_DEGREES = 12.0
    private const val WALKING_MAX_ELEVATION_DEGREES = 3.0
    private const val DIMMED_OPACITY = 0.3f
    private const val CARD_NEIGHBOR_DEGREES = 15.0

    fun filter(
        pins: DeclutteredPins,
        motion: MotionState,
        tracking: Boolean,
        north: NorthEstimate?,
        eye: Vec3,
        headYawDegrees: Double?,
        lockedPinId: String? = null,
        selectedPinId: String? = null,
        cardBearingDegrees: Double? = null,
    ): ArSafetyResult {
        val reason = when {
            motion == MotionState.FAST -> ArHiddenReason.FAST
            !tracking -> ArHiddenReason.TRACKING_LOST
            north == null -> ArHiddenReason.NO_NORTH
            else -> null
        }
        if (reason != null) return ArSafetyResult(hiddenReason = reason)

        fun visual(pin: ArPinPlacement): ArPinVisual {
            val relative = pin.position - eye
            val selected = pin.id == selectedPinId
            val dimmed = (motion == MotionState.WALKING && inWalkingCenter(relative, headYawDegrees)) ||
                (!selected && nearCardPin(relative, cardBearingDegrees))
            return ArPinVisual(
                pin,
                opacity = if (dimmed) DIMMED_OPACITY else 1f,
                showLabel = !dimmed,
                isLocked = pin.id == lockedPinId,
                isSelected = selected,
                style = ArPinStyle(
                    color = if (selected) ArPinColor.MAGENTA else pinColor(pin.poi),
                    dashed = pin.uncertaintyDegrees > 10.0,
                ),
            )
        }
        return ArSafetyResult(visible = pins.visible.map(::visual))
    }

    fun nearCardPin(relative: Vec3, cardBearingDegrees: Double?): Boolean {
        if (cardBearingDegrees == null || hypot(relative.x, relative.z) < 1e-6) return false
        val bearing = HeadingAxes.travelBearing(relative.x, relative.z)
        return abs(relativeBearing(bearing, cardBearingDegrees)) <= CARD_NEIGHBOR_DEGREES
    }

    fun inWalkingCenter(relative: Vec3, yaw: Double?): Boolean {
        val elevation = Math.toDegrees(atan2(relative.y, hypot(relative.x, relative.z)))
        if (elevation >= WALKING_MAX_ELEVATION_DEGREES) return false
        // When the head points vertically its horizontal bearing is undefined.
        if (yaw == null || !yaw.isFinite()) return true
        val bearing = HeadingAxes.travelBearing(relative.x, relative.z)
        return abs(relativeBearing(bearing, HeadingAxes.YAW_TO_CLOCKWISE * yaw)) <= WALKING_CENTER_DEGREES
    }

}

internal fun pinColor(poi: Poi): ArPinColor = when (poi.nearbyCategory) {
    NearbyPoiCategory.FOOD -> ArPinColor.CORAL
    NearbyPoiCategory.SHOP -> ArPinColor.LIME
    NearbyPoiCategory.LODGING -> ArPinColor.INDIGO
    NearbyPoiCategory.PUBLIC -> ArPinColor.AQUA
    NearbyPoiCategory.WIKI -> ArPinColor.PEARL
    null -> when (poi.category) {
        PoiCategory.STATION -> ArPinColor.TEAL
        PoiCategory.TEMPLE_SHRINE, PoiCategory.MUSEUM -> ArPinColor.BLUE
        PoiCategory.PARK -> ArPinColor.GREEN
        PoiCategory.USER -> ArPinColor.AMBER
        PoiCategory.IMPORTED -> ArPinColor.VIOLET
        else -> ArPinColor.CYAN
    }
}
