package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.heading.normalizeDegrees
import io.github.yamichi77.aura3dmaps.location.MotionState

internal sealed interface CalibrationState {
    data object Closed : CalibrationState
    data object Choosing : CalibrationState
    data class Aiming(val target: CalibrationCandidate) : CalibrationState
    data class Rotating(val start: NorthEstimate, val delta: Double = 0.0) : CalibrationState {
        val preview get() = start.copy(offsetDegrees = normalizeDegrees(start.offsetDegrees - delta))
    }
    data class Complete(val atMillis: Long) : CalibrationState
}

internal class CalibrationFlow {
    var state: CalibrationState = CalibrationState.Closed
        private set

    fun open() { state = CalibrationState.Choosing }
    fun cancel() { state = CalibrationState.Closed }

    fun aim(target: CalibrationCandidate) {
        if (state == CalibrationState.Choosing) state = CalibrationState.Aiming(target)
    }

    fun rotate(start: NorthEstimate) {
        if (state == CalibrationState.Choosing) state = CalibrationState.Rotating(start)
    }

    fun drag(widthFraction: Double) {
        val rotating = state as? CalibrationState.Rotating ?: return
        state = rotating.copy(delta = (rotating.delta + widthFraction * 60.0) % 360.0)
    }

    fun complete(now: Long) {
        if (state is CalibrationState.Aiming || state is CalibrationState.Rotating) {
            state = CalibrationState.Complete(now)
        }
    }

    fun tick(now: Long) {
        val done = state as? CalibrationState.Complete ?: return
        if (now - done.atMillis >= 2_000) cancel()
    }
}

internal fun nextFloorOffset(meters: Int): Int {
    val values = AppSettings.floorOffsetsMeters
    return values[(values.indexOf(meters) + 1) % values.size]
}

internal fun shouldCloseArCard(motion: MotionState, idleMillis: Long) =
    motion == MotionState.FAST || idleMillis >= if (motion == MotionState.WALKING) 10_000L else 30_000L
