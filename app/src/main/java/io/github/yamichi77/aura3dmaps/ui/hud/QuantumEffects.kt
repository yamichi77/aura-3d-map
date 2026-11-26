package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

// Ported from aura-walk-info/ui/hud/QuantumHud.kt.
internal const val QuantumTransitionMillis = 500
private const val FadeStart = 0.7f

internal fun quantumContentAlpha(fraction: Float) =
    ((fraction - FadeStart) / (1f - FadeStart)).coerceIn(0f, 1f)

internal fun quantumTransitionFrame(fraction: Float, outgoing: Boolean = false) = QuantumParticleFrame(
    convergence = if (outgoing) 1f else quantumConvergence(fraction / FadeStart),
    dispersal = if (outgoing) 0.30f * quantumConvergence(fraction) else 0f,
    jitterPhase = fraction * QuantumTransitionMillis * 0.024f,
)

internal fun quantumRingParticles(count: Int): List<QuantumParticle> {
    val random = Random(13)
    return List(count) { index ->
        val angle = (2 * PI * index / count).toFloat()
        QuantumParticle(QuantumPoint(cos(angle), sin(angle)), random)
    }
}

internal data class QuantumParticleStyle(val radiusDp: Float, val alpha: Float)

internal fun quantumParticleStyle(fraction: Float, radiusDp: Float): QuantumParticleStyle? =
    if (fraction in 0f..<1f) QuantumParticleStyle(radiusDp * 0.65f * 1.5f, 1f) else null

internal fun DrawScope.drawQuantumParticles(
    particles: List<QuantumParticle>, fraction: Float, radius: Float, outgoing: Boolean = false,
) {
    if (fraction !in 0f..<1f) return
    val frame = quantumTransitionFrame(fraction, outgoing)
    for ((index, particle) in particles.withIndex()) {
        val style = quantumParticleStyle(fraction, particle.radiusDp) ?: continue
        val color = when {
            index % 9 == 0 -> HoloPalette.teal
            index % 4 == 0 -> HoloPalette.core
            else -> HoloPalette.cyan
        }
        drawCircle(
            color,
            radius = style.radiusDp.dp.toPx(),
            center = center + Offset(particle.x(frame) * radius, particle.y(frame) * radius),
            alpha = style.alpha,
        )
    }
}

// Ported from aura-walk-info/ui/hud/QuantumCountdownDigit.kt.
internal fun DrawScope.drawQuantumRipple(progress: Float, startRadius: Float, endRadius: Float) {
    drawCircle(
        HoloPalette.cyan,
        radius = startRadius + (endRadius - startRadius) * progress,
        alpha = 0.8f * (1f - progress),
        style = Stroke(1.dp.toPx()),
    )
}

// Ported from aura-walk-info/ui/hud/QuantumCountdownMotion.kt.
internal data class QuantumPoint(val x: Float, val y: Float)

internal class QuantumParticle(target: QuantumPoint, random: Random) {
    private val angle = random.nextFloat() * (2 * PI).toFloat()
    private val cloudRadius = 0.25f + 0.63f * random.nextFloat()
    private val cloudX = cloudRadius * cos(angle)
    private val cloudY = cloudRadius * sin(angle)
    private val drift = 0.45f + 0.2f * random.nextFloat()
    private val phase = random.nextFloat() * (2 * PI).toFloat()

    val targetX = target.x
    val targetY = target.y
    val radiusDp = 1f + random.nextFloat()

    fun x(frame: QuantumParticleFrame): Float = coordinate(
        targetX, cloudX, 0.003f * sin(frame.jitterPhase + phase), frame,
    )

    fun y(frame: QuantumParticleFrame): Float = coordinate(
        targetY, cloudY, 0.003f * cos(frame.jitterPhase + phase), frame,
    )

    private fun coordinate(
        target: Float, cloud: Float, jitter: Float, frame: QuantumParticleFrame,
    ): Float = cloud + (target + jitter - cloud) * frame.convergence + target * drift * frame.dispersal
}

internal class QuantumParticleFrame(
    val convergence: Float,
    val dispersal: Float,
    val jitterPhase: Float,
)

internal fun quantumConvergence(progress: Float): Float {
    val t = progress.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
