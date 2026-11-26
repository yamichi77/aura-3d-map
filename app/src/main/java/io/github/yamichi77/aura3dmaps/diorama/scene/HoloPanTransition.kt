package io.github.yamichi77.aura3dmaps.diorama.scene

/** One release. A later release starts from the ring scales that are currently on screen. */
internal class HoloPanTransition(private val releaseNanos: Long, private val initialScales: List<Float>) {
    enum class Stage { SINKING, WAITING, RISING, DROPPING, COMPLETE }

    var flatShown = false
        private set
    private var riseNanos: Long? = null

    fun showFlat() {
        flatShown = true
    }

    fun canRise(now: Long): Boolean = flatShown && stage(now) == Stage.WAITING

    fun beginRise(now: Long) {
        check(canRise(now))
        riseNanos = now
    }

    fun stage(now: Long): Stage {
        val raisedAt = riseNanos ?: return if (elapsed(now, releaseNanos) < SINK_SECONDS) {
            Stage.SINKING
        } else Stage.WAITING
        val sinceRise = elapsed(now, raisedAt)
        return when {
            sinceRise < HoloAnimator.RISE_SECONDS -> Stage.RISING
            sinceRise < HoloAnimator.RISE_SECONDS + HoloAnimator.pinDropLandingTime(5) -> Stage.DROPPING
            else -> Stage.COMPLETE
        }
    }

    fun ringScale(now: Long, index: Int): Float {
        val raisedAt = riseNanos
        if (raisedAt != null) return HoloAnimator.riseScale(elapsed(now, raisedAt), index)
        val progress = (elapsed(now, releaseNanos) / SINK_SECONDS).coerceIn(0.0, 1.0).toFloat()
        return initialScales[index] * (1f - progress)
    }

    fun scanProgress(now: Long): Float =
        (elapsed(now, releaseNanos) / SCAN_SECONDS).coerceIn(0.0, 1.0).toFloat()

    fun dropElapsed(now: Long): Double? = riseNanos?.let { elapsed(now, it) - HoloAnimator.RISE_SECONDS }

    private fun elapsed(now: Long, start: Long) = (now - start) / 1_000_000_000.0

    private companion object {
        const val SINK_SECONDS = 0.20
        const val SCAN_SECONDS = 0.50
    }
}
