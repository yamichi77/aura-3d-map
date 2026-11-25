package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette

// Ported from aura-walk-info/ui/hud/BigMapButton.kt with the HOLO and AR icons.
@Composable
internal fun QuantumButton(mode: AppMode, selected: Boolean, onClick: () -> Unit) {
    val motion = rememberQuantumButtonMotion()
    Column(
        modifier = Modifier.semantics { this.selected = selected }
            .hudClick(mode.name.lowercase()) { motion.pinch(onClick) }
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        QuantumButtonFace(motion, selected, Modifier.size(48.dp)) { radius, stroke, alpha ->
            drawModeIcon(mode, radius * 0.48f, stroke, alpha)
        }
        val labelSize = with(LocalDensity.current) { 14.dp.toSp() }
        Text(mode.name, color = HoloPalette.core, fontSize = labelSize, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun QuantumButton(label: String, clockwise: Boolean? = null, onClick: () -> Unit) {
    val motion = rememberQuantumButtonMotion()
    Box(
        Modifier.size(40.dp)
            .semantics { if (clockwise != null) contentDescription = if (clockwise) "右に回転" else "左に回転" }
            .hudClick(label) { motion.pinch(onClick) },
        contentAlignment = Alignment.Center,
    ) {
        QuantumButtonFace(motion, selected = true, Modifier.matchParentSize()) { radius, stroke, alpha ->
            if (clockwise != null) drawRotationArrow(radius * 0.47f, stroke, alpha, clockwise)
        }
        if (clockwise == null) Text(label, color = HoloPalette.core,
            fontSize = with(LocalDensity.current) { 9.dp.toSp() }, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

private class QuantumButtonMotion {
    val gather = Animatable(0f)
    val ripple = Animatable(1f)
    var pinches by mutableIntStateOf(0)
        private set

    fun pinch(action: () -> Unit) {
        pinches++
        action()
    }
}

@Composable
private fun rememberQuantumButtonMotion(): QuantumButtonMotion {
    val motion = remember { QuantumButtonMotion() }
    val animation = tween<Float>(QuantumTransitionMillis, easing = LinearEasing)
    LaunchedEffect(motion) { motion.gather.animateTo(1f, animation) }
    LaunchedEffect(motion.pinches) {
        if (motion.pinches > 0) {
            motion.ripple.snapTo(0f)
            motion.ripple.animateTo(1f, animation)
        }
    }
    return motion
}

@Composable
private fun QuantumButtonFace(
    motion: QuantumButtonMotion,
    selected: Boolean,
    modifier: Modifier,
    icon: DrawScope.(Float, Stroke, Float) -> Unit,
) {
    val particles = remember { quantumRingParticles(24) }
    Canvas(modifier) {
        val radius = size.minDimension * 0.39f
        val reveal = quantumContentAlpha(motion.gather.value)
        val color = if (selected) HoloPalette.core else HoloPalette.cyan
        val alpha = (if (selected) 1f else 0.5f) * reveal
        val stroke = Stroke(1.dp.toPx())
        drawCircle(color, radius, alpha = alpha, style = stroke)
        icon(radius, stroke, alpha)
        drawQuantumParticles(particles, motion.gather.value, radius)
        if (motion.ripple.value < 1f) drawQuantumRipple(motion.ripple.value, radius, radius * 1.22f)
    }
}

private fun DrawScope.drawRotationArrow(radius: Float, stroke: Stroke, alpha: Float, clockwise: Boolean) {
    val sign = if (clockwise) 1 else -1
    val start = -120f
    val sweep = 280f * sign
    drawArc(HoloPalette.core, start, sweep, useCenter = false, center - Offset(radius, radius),
        Size(2 * radius, 2 * radius), alpha, style = stroke)
    val endAngle = Math.toRadians((start + sweep).toDouble())
    val normal = Offset(cos(endAngle).toFloat(), sin(endAngle).toFloat())
    val backward = Offset(normal.y, -normal.x) * sign.toFloat()
    val tip = center + normal * radius
    for (edge in listOf(-0.3f, 0.3f)) {
        val tail = tip + backward * (radius * 0.55f) + normal * (radius * edge)
        drawLine(HoloPalette.core, tip, tail, stroke.width, alpha = alpha)
    }
}

private fun DrawScope.drawModeIcon(mode: AppMode, extent: Float, stroke: Stroke, alpha: Float) {
    val color = HoloPalette.core
    fun point(x: Float, y: Float) = center + Offset(x * extent, y * extent)
    when (mode) {
        AppMode.HOLO -> {
            drawOval(
                color,
                topLeft = point(-1f, -0.65f),
                size = Size(2 * extent, extent),
                alpha = alpha,
                style = stroke,
            )
            drawLine(color, point(0f, 0.35f), point(0f, 1f), stroke.width, alpha = alpha)
        }
        AppMode.AR -> {
            val head = Path().apply {
                moveTo(point(0f, -1f).x, point(0f, -1f).y)
                lineTo(point(0.55f, -0.4f).x, point(0.55f, -0.4f).y)
                lineTo(point(0f, 0.2f).x, point(0f, 0.2f).y)
                lineTo(point(-0.55f, -0.4f).x, point(-0.55f, -0.4f).y)
                close()
            }
            drawPath(head, color, alpha = alpha, style = stroke)
            drawLine(color, point(0f, 0.2f), point(0f, 1f), stroke.width, alpha = alpha)
        }
    }
}
