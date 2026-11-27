package io.github.yamichi77.aura3dmaps.ar.scene

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yamichi77.aura3dmaps.ar.ArPinColor
import io.github.yamichi77.aura3dmaps.ar.ArPinVisual
import io.github.yamichi77.aura3dmaps.ui.hud.drawQuantumParticles
import io.github.yamichi77.aura3dmaps.ui.hud.hudClick
import io.github.yamichi77.aura3dmaps.ui.hud.quantumContentAlpha
import io.github.yamichi77.aura3dmaps.ui.hud.quantumRingParticles
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import java.util.Locale
import kotlin.math.roundToInt

internal const val BILLBOARD_WIDTH_HEADS = 5f
internal const val BILLBOARD_HEIGHT_HEADS = 3.125f
internal const val BILLBOARD_HEAD_X = 0.98f
internal const val BILLBOARD_HEAD_Y = 0.98f

internal fun ArPinColor.composeColor(): Color = Color(rgb or 0xFF000000.toInt())

internal fun pinDistance(meters: Double) = if (meters < 1_000) "${meters.roundToInt()} m"
    else String.format(Locale.ROOT, "%.1f km", meters / 1_000)

@Composable
internal fun PinBillboardPanel(
    visual: ArPinVisual,
    clickable: Boolean,
    onClick: () -> Unit,
    reveal: MutableFloatState? = null,
) = key(visual.placement.id) {
    val motion = remember { Animatable(1f) }
    val pulse = remember { Animatable(1f) }
    val particles = remember { quantumRingParticles(26) }
    LaunchedEffect(visual.isLocked) {
        if (visual.isLocked) {
            motion.snapTo(1.17f)
            motion.animateTo(1f, tween(300))
        }
    }
    LaunchedEffect(visual.isSelected) {
        if (visual.isSelected) {
            pulse.snapTo(0f)
            pulse.animateTo(1f, tween(500))
        }
    }
    val position = visual.placement
    val count = position.clusterMembers.size
    val progress = reveal?.floatValue ?: 1f
    val alpha = quantumContentAlpha(progress)
    val color = visual.style.color.composeColor()
    Box(Modifier.fillMaxSize().then(if (clickable) Modifier.hudClick("ar_pin", onClick) else Modifier)) {
        Canvas(Modifier.fillMaxSize()) {
            val head = size.width / BILLBOARD_WIDTH_HEADS
            val point = Offset(head * BILLBOARD_HEAD_X, head * BILLBOARD_HEAD_Y)
            val line = head * (0.35f / 2.2f)
            val r = head / 2 - line / 2
            val start = point + Offset(0f, r)
            val end = start + Offset(0f, head * (3f / 2.2f))
            val diamond = Path().apply {
                moveTo(point.x, point.y - r)
                lineTo(point.x + r, point.y)
                lineTo(point.x, point.y + r)
                lineTo(point.x - r, point.y)
                close()
            }
            drawLine(Brush.verticalGradient(listOf(color.copy(alpha = alpha * 0.85f), Color.Transparent),
                start.y, end.y), start, end, line * 0.56f)
            val dash = if (visual.style.dashed) PathEffect.dashPathEffect(floatArrayOf(line * 1.3f, line)) else null
            drawPath(diamond, color, alpha = alpha, style = Stroke(line, pathEffect = dash))
            if (count == 0) drawCircle(color, line * 0.60f, point, alpha = alpha)
            if (visual.isSelected && pulse.value < 1f) {
                val radius = head * (0.14f + pulse.value * 0.54f)
                drawOval(color, end - Offset(radius, radius / 4), Size(2 * radius, radius / 2),
                    alpha = alpha * (1f - pulse.value), style = Stroke(line * 0.36f))
            }
            if (progress < 1f) {
                translate(point.x - center.x, point.y - center.y) {
                    drawQuantumParticles(particles, progress, head * 0.68f)
                }
            }
            if (visual.isLocked && visual.showLabel) {
                val extent = head * (3.5f / 2.2f) * motion.value / 2
                for (x in listOf(-1f, 1f)) for (y in listOf(-1f, 1f)) {
                    val corner = point + Offset(x * extent, y * extent)
                    drawLine(HoloPalette.magenta, corner, corner - Offset(x * head * 0.25f, 0f),
                        line * 0.45f, alpha = alpha)
                    drawLine(HoloPalette.magenta, corner, corner - Offset(0f, y * head * 0.25f),
                        line * 0.45f, alpha = alpha)
                }
            }
        }
        if (visual.showLabel) {
            if (count > 0) {
                Box(Modifier.offset(29.dp, 37.dp).size(40.dp, 24.dp), contentAlignment = Alignment.Center) {
                    Text(count.toString(), color = HoloPalette.core.copy(alpha = alpha), fontSize = 12.sp, maxLines = 1)
                }
            }
            Row(Modifier.offset(84.dp, 23.dp).width(150.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(position.poi.name, Modifier.weight(1f, fill = false),
                    color = HoloPalette.core.copy(alpha = alpha), fontSize = 16.sp, lineHeight = 18.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (count > 0) Text(" ほか ${count - 1}", color = color.copy(alpha = alpha), fontSize = 13.sp,
                    lineHeight = 16.sp, maxLines = 1)
            }
            val uncertainty = if (visual.style.dashed) " ・ ±${position.uncertaintyDegrees.roundToInt()}°" else ""
            val height = position.poi.heightMeters?.let { "▲${it.roundToInt()} m" } ?: "高さ不明"
            Text("${pinDistance(position.trueDistanceMeters)} ・ $height$uncertainty", Modifier.offset(84.dp, 44.dp),
                color = HoloPalette.teal.copy(alpha = alpha), fontSize = 14.sp, lineHeight = 16.sp, maxLines = 1)
            if (visual.isLocked) {
                Text(if (count > 0) "つまむ: 一覧" else "つまむ: 情報", Modifier.offset(94.dp, 72.dp),
                    color = HoloPalette.magenta.copy(alpha = alpha * 0.7f), fontSize = 14.sp, lineHeight = 16.sp)
            }
        }
    }
}
