package io.github.yamichi77.aura3dmaps.heading

import io.github.yamichi77.aura3dmaps.app.NorthStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class NorthSource { UNSET, VPS, WALKING, DEMO }

internal data class ResolvedNorth(val source: NorthSource, val estimate: NorthEstimate?)

/** Resolve on a single dispatcher, using the same monotonic clock as [HeadPose]. */
internal class NorthResolver {
    private val mutableStatus = MutableStateFlow<NorthStatus>(NorthStatus.Unset)
    val status: StateFlow<NorthStatus> = mutableStatus.asStateFlow()

    private var demoNorth: NorthEstimate? = null

    /** A current tracking sample is required for every source. */
    fun update(
        nowMillis: Long,
        head: HeadPose?,
        vps: NorthEstimate? = null,
        walking: NorthEstimate? = null,
        demoTokyo: Boolean = false,
    ): ResolvedNorth {
        val trackedAt = head?.timeMillis?.takeIf {
            head.tracking == HeadTracking.TRACKING && nowMillis - it in 0 until TRACKING_TIMEOUT_MS
        }
        if (!demoTokyo) demoNorth = null
        val next = when {
            trackedAt == null -> unset
            demoTokyo -> {
                if (demoNorth == null) {
                    demoNorth = head?.yawDegrees?.takeIf(Double::isFinite)?.let {
                        NorthEstimate(normalizeDegrees(-HeadingAxes.YAW_TO_CLOCKWISE * it), 0.0)
                    }
                }
                demoNorth?.let { ResolvedNorth(NorthSource.DEMO, it) } ?: unset
            }
            vps.isUsable(MAX_VPS_YAW_DEGREES) -> ResolvedNorth(NorthSource.VPS, vps)
            walking.isUsable(MAX_WALKING_UNCERTAINTY_DEGREES) -> ResolvedNorth(NorthSource.WALKING, walking)
            else -> unset
        }
        mutableStatus.value = when (next.source) {
            NorthSource.VPS -> NorthStatus.Vps(checkNotNull(next.estimate).uncertaintyDegrees)
            NorthSource.WALKING -> NorthStatus.Walking(checkNotNull(next.estimate).uncertaintyDegrees)
            NorthSource.DEMO -> NorthStatus.Demo
            NorthSource.UNSET -> NorthStatus.Unset
        }
        return next
    }

    private fun NorthEstimate?.isUsable(maxUncertainty: Double): Boolean =
        this != null && offsetDegrees.isFinite() && uncertaintyDegrees in 0.0..maxUncertainty

    private companion object {
        val unset = ResolvedNorth(NorthSource.UNSET, null)
        const val TRACKING_TIMEOUT_MS = 1_000L
        const val MAX_WALKING_UNCERTAINTY_DEGREES = 15.0
    }
}
