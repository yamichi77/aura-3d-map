package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.heading.HeadingAxes
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.location.MotionState
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

internal enum class ArHiddenReason { FAST, TRACKING_LOST, NO_NORTH }
internal enum class ArPinColor { CYAN, TEAL, BLUE, GREEN, AMBER, VIOLET, MAGENTA }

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
    val dots: List<ArPinVisual> = emptyList(),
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

        fun visual(pin: ArPinPlacement, dot: Boolean): ArPinVisual {
            val relative = pin.position - eye
            val selected = pin.id == selectedPinId
            val dimmed = (motion == MotionState.WALKING && inWalkingCenter(relative, headYawDegrees)) ||
                (!selected && nearCardPin(relative, cardBearingDegrees))
            return ArPinVisual(
                pin,
                opacity = if (dimmed) DIMMED_OPACITY else 1f,
                showLabel = !dot && !dimmed,
                isLocked = !dot && pin.id == lockedPinId,
                isSelected = selected,
                style = ArPinStyle(
                    color = if (selected) ArPinColor.MAGENTA else color(pin.poi.category),
                    dashed = pin.uncertaintyDegrees > 10.0,
                ),
            )
        }
        return ArSafetyResult(
            visible = pins.visible.map { visual(it, dot = false) },
            dots = pins.dots.map { visual(it, dot = true) },
        )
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

    private fun color(category: PoiCategory): ArPinColor = when (category) {
        PoiCategory.STATION -> ArPinColor.TEAL
        PoiCategory.TEMPLE_SHRINE, PoiCategory.MUSEUM -> ArPinColor.BLUE
        PoiCategory.PARK -> ArPinColor.GREEN
        PoiCategory.USER -> ArPinColor.AMBER
        PoiCategory.IMPORTED -> ArPinColor.VIOLET
        else -> ArPinColor.CYAN
    }
}
