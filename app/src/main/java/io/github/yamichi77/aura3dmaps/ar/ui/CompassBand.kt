package io.github.yamichi77.aura3dmaps.ar.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yamichi77.aura3dmaps.ar.ArPinColor
import io.github.yamichi77.aura3dmaps.ar.CompassBand
import io.github.yamichi77.aura3dmaps.ar.scene.composeColor
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import kotlin.math.tan

// Ported from the sky-band layout in aura-walk-info/ui/hud/SkyBand.kt.
@Composable
internal fun CompassBand(band: CompassBand, colors: Map<String, ArPinColor>) {
    BoxWithConstraints(Modifier.fillMaxSize().alpha(0.5f), contentAlignment = Alignment.TopCenter) {
        if (band.headBearingDegrees == null) {
            Text("方位未設定", color = HoloPalette.teal, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val y = size.height * 0.51f
                for (tick in band.ticks) {
                    val x = size.width * track(tick.position)
                    val p = Offset(x, y)
                    val color = if (tick.label == "N") HoloPalette.magenta else HoloPalette.teal
                    drawLine(color, p, p + Offset(0f, size.height * if (tick.label != null) 0.20f else 0.12f), 1.dp.toPx())
                }
                for (mark in band.pins) {
                    val x = size.width * track(mark.position)
                    val center = size.height * 0.84f
                    val r = 3.dp.toPx()
                    val path = Path().apply {
                        moveTo(x, center - r)
                        lineTo(x + r, center)
                        lineTo(x, center + r)
                        lineTo(x - r, center)
                        close()
                    }
                    drawPath(path, (colors[mark.placement.id] ?: ArPinColor.CYAN).composeColor())
                }
            }
            for (tick in band.ticks) {
                if (tick.label != null) Text(tick.label, Modifier.offset(x = maxWidth * (track(tick.position) - 0.5f)),
                    color = if (tick.label == "N") HoloPalette.magenta else HoloPalette.teal, fontSize = 12.sp)
            }
            if (band.offscreenLeft > 0) Text("◀ ${band.offscreenLeft}", Modifier.align(Alignment.CenterStart),
                color = HoloPalette.teal, fontSize = 10.sp)
            if (band.offscreenRight > 0) Text("${band.offscreenRight} ▶", Modifier.align(Alignment.CenterEnd),
                color = HoloPalette.teal, fontSize = 10.sp)
        }
    }
}

private fun track(normalizedAngle: Double): Float {
    val halfAngle = Math.toRadians(28.0)
    return (0.5 + 0.5 * tan(normalizedAngle * halfAngle) / tan(halfAngle)).toFloat()
}
