package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette

// Ported from aura-walk-info/ui/hud/BigMapButton.kt with the HOLO and AR icons.
@Composable
internal fun QuantumButton(mode: AppMode, selected: Boolean, onClick: () -> Unit) {
    val particles = remember { quantumRingParticles(24) }
    val gather = remember { Animatable(0f) }
    val ripple = remember { Animatable(1f) }
    var pinches by remember { mutableIntStateOf(0) }
    val animation = tween<Float>(QuantumTransitionMillis, easing = LinearEasing)
    LaunchedEffect(gather) { gather.animateTo(1f, animation) }
    LaunchedEffect(pinches) {
        if (pinches > 0) {
            ripple.snapTo(0f)
            ripple.animateTo(1f, animation)
        }
    }

    Column(
        modifier = Modifier
            .semantics { this.selected = selected }
            .hudClick(mode.name.lowercase()) {
                pinches++
                onClick()
            }
            .padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(48.dp)) {
            val radius = size.minDimension * 0.39f
            val reveal = quantumContentAlpha(gather.value)
            val color = if (selected) HoloPalette.core else HoloPalette.cyan
            val alpha = (if (selected) 1f else 0.5f) * reveal
            val stroke = Stroke(1.dp.toPx())
            drawCircle(color, radius, alpha = alpha, style = stroke)
            drawModeIcon(mode, radius * 0.48f, stroke, alpha)
            drawQuantumParticles(particles, gather.value, radius)
            if (ripple.value < 1f) drawQuantumRipple(ripple.value, radius, radius * 1.22f)
        }
        val labelSize = with(LocalDensity.current) { 14.dp.toSp() }
        Text(mode.name, color = HoloPalette.core, fontSize = labelSize, fontWeight = FontWeight.Medium)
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
