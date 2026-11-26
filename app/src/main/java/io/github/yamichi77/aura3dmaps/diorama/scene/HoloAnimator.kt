package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.diorama.geometry.BUILDING_RING_COUNT
import io.github.yamichi77.aura3dmaps.diorama.geometry.BaseMesher
import io.github.yamichi77.aura3dmaps.location.MotionState
import kotlin.math.PI
import kotlin.math.sin

internal enum class HoloPhase { HIDDEN, APPEARING, VISIBLE, DISAPPEARING, ZOOM_OUT, ZOOM_WAIT, ZOOM_IN }

internal data class HoloVisibility(val enabled: Boolean, val alpha: Float)

internal fun holoVisibility(motion: MotionState) = when (motion) {
    MotionState.FAST -> HoloVisibility(false, 0f)
    MotionState.WALKING -> HoloVisibility(true, 0.35f)
    else -> HoloVisibility(true, 1f)
}

internal object HoloAnimator {
    const val APPEAR_SECONDS = 1.90
    const val DISAPPEAR_SECONDS = 0.60
    const val ZOOM_OUT_SECONDS = 0.25
    const val ZOOM_IN_SECONDS = 0.50
    const val BEFORE_BUILDINGS_SECONDS = 0.80
    const val PIN_UPDATE_NANOS = 33_333_334L
    const val LANDING_RIPPLE_SECONDS = 1.20
    const val LOCATION_RIPPLE_SECONDS = 1.50
    private const val RING_RISE_SECONDS = 0.40
    private const val RING_DELAY_SECONDS = 0.12
    const val RISE_SECONDS = RING_RISE_SECONDS + (BUILDING_RING_COUNT - 1) * RING_DELAY_SECONDS
    private const val PIN_FALL_SECONDS = 0.20

    fun rimAlpha(phase: HoloPhase, elapsed: Double, index: Int): Float = when (phase) {
        HoloPhase.HIDDEN -> 0f
        HoloPhase.APPEARING -> ((elapsed * BaseMesher.RIM_SEGMENTS / 0.5) - index).unit()
        HoloPhase.DISAPPEARING -> (1 - (elapsed - 0.30) / 0.30).unit()
        else -> 1f
    }

    fun rimScale(phase: HoloPhase, elapsed: Double): Float =
        if (phase == HoloPhase.DISAPPEARING) (1 - (elapsed - 0.30) / 0.30).unit() else 1f

    fun detailAlpha(phase: HoloPhase, elapsed: Double): Float = when (phase) {
        HoloPhase.HIDDEN -> 0f
        HoloPhase.APPEARING -> ((elapsed - 0.5) / 0.3).unit()
        HoloPhase.DISAPPEARING -> (1 - elapsed / DISAPPEAR_SECONDS).unit()
        else -> 1f
    }

    fun ringScale(phase: HoloPhase, elapsed: Double, index: Int): Float = when (phase) {
        HoloPhase.HIDDEN, HoloPhase.ZOOM_WAIT -> 0f
        HoloPhase.APPEARING -> riseScale(elapsed - BEFORE_BUILDINGS_SECONDS, index)
        HoloPhase.DISAPPEARING ->
            1f - easeOut((elapsed - (BUILDING_RING_COUNT - 1 - index) * 0.07) / 0.25)
        HoloPhase.ZOOM_OUT -> 1f - easeOut(elapsed / ZOOM_OUT_SECONDS)
        HoloPhase.ZOOM_IN -> easeOut(elapsed / ZOOM_IN_SECONDS)
        HoloPhase.VISIBLE -> 1f
    }

    fun riseScale(elapsed: Double, index: Int): Float =
        easeOut((elapsed - index * RING_DELAY_SECONDS) / RING_RISE_SECONDS)

    fun pinDropLandingTime(index: Int): Double = PIN_FALL_SECONDS + index % 6 * 0.016

    fun pinLandingTime(index: Int): Double = 1.60 + pinDropLandingTime(index)

    fun pinDropHeight(elapsed: Double, index: Int): Double {
        val progress = ((elapsed - (pinDropLandingTime(index) - PIN_FALL_SECONDS)) / PIN_FALL_SECONDS)
            .coerceIn(0.0, 1.0)
        return 0.06 * (1 - progress * progress)
    }

    fun pinDropAlpha(elapsed: Double, index: Int): Float =
        ((elapsed - pinDropLandingTime(index) + PIN_FALL_SECONDS) / 0.05).unit()

    fun pinFallHeight(elapsed: Double, index: Int): Double = pinDropHeight(elapsed - 1.60, index)

    fun pinAlpha(phase: HoloPhase, elapsed: Double, index: Int): Float = when (phase) {
        HoloPhase.APPEARING -> pinDropAlpha(elapsed - 1.60, index)
        HoloPhase.DISAPPEARING -> (1 - elapsed / 0.25).unit()
        else -> ringScale(phase, elapsed, index = 0)
    }

    fun pinBob(seconds: Double, index: Int): Double = 0.003 * sin(2 * PI * seconds / 2.5 + index * 0.73)
    fun spin(seconds: Double, period: Double): Double = 360.0 * (seconds % period) / period

    private fun Double.unit() = coerceIn(0.0, 1.0).toFloat()
    private fun easeOut(value: Double): Float {
        val remaining = 1f - value.unit()
        return 1f - remaining * remaining * remaining
    }
}
