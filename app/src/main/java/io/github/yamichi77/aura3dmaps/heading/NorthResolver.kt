package io.github.yamichi77.aura3dmaps.heading

import io.github.yamichi77.aura3dmaps.app.NorthStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class NorthSource { UNSET, VPS, MANUAL, WALKING, DEMO }

internal data class ResolvedNorth(val source: NorthSource, val estimate: NorthEstimate?)

/** Resolve on a single dispatcher, using the same monotonic clock as [HeadPose]. */
internal class NorthResolver(private val manual: ManualAlignment) {
    private val mutableStatus = MutableStateFlow<NorthStatus>(NorthStatus.Unset)
    val status: StateFlow<NorthStatus> = mutableStatus.asStateFlow()

    var resolved = ResolvedNorth(NorthSource.UNSET, null)
        private set
    private var lastTrackedAt: Long? = null
    private var demoNorth: NorthEstimate? = null

    /** Call on pose updates and during tracking gaps so stale alignment expires. */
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
        val previousTrackedAt = lastTrackedAt
        if (previousTrackedAt != null && (trackedAt ?: nowMillis) - previousTrackedAt >= TRACKING_TIMEOUT_MS) {
            manual.invalidate()
        }
        if (trackedAt != null) lastTrackedAt = trackedAt

        if (!demoTokyo) demoNorth = null
        val manualEstimate = manual.estimate
        val next = when {
            trackedAt == null -> unset
            demoTokyo -> {
                if (demoNorth == null) {
                    demoNorth = head?.yawDegrees?.takeIf(Double::isFinite)?.let {
                        NorthEstimate(normalizeDegrees(-HeadingAxes.YAW_TO_CLOCKWISE * it), 0.0)
                    }
                }
                manualEstimate?.let { ResolvedNorth(NorthSource.MANUAL, it) }
                    ?: demoNorth?.let { ResolvedNorth(NorthSource.DEMO, it) } ?: unset
            }
            vps.isUsable(MAX_VPS_YAW_DEGREES) -> ResolvedNorth(NorthSource.VPS, vps)
            manualEstimate != null && manualEstimate.offsetDegrees.isFinite() ->
                ResolvedNorth(NorthSource.MANUAL, manualEstimate)
            walking.isUsable(MAX_WALKING_UNCERTAINTY_DEGREES) -> ResolvedNorth(NorthSource.WALKING, walking)
            else -> unset
        }
        resolved = next
        mutableStatus.value = when (next.source) {
            NorthSource.VPS -> NorthStatus.Vps(checkNotNull(next.estimate).uncertaintyDegrees)
            NorthSource.MANUAL -> NorthStatus.Manual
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
