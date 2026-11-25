package io.github.yamichi77.aura3dmaps.ar.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yamichi77.aura3dmaps.ar.CalibrationCandidate
import io.github.yamichi77.aura3dmaps.ar.CalibrationState
import io.github.yamichi77.aura3dmaps.ar.scene.pinDistance
import io.github.yamichi77.aura3dmaps.ui.hud.HudIcon
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumLabeledButton
import io.github.yamichi77.aura3dmaps.ui.hud.hudClick
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import kotlin.math.roundToInt

@Composable
internal fun CalibrationPanel(
    state: CalibrationState,
    candidates: List<CalibrationCandidate>,
    hasNorth: Boolean,
    onAim: (CalibrationCandidate) -> Unit,
    onRotate: () -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    if (state == CalibrationState.Closed) return
    Column(Modifier.fillMaxSize().padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        when (state) {
            CalibrationState.Choosing -> {
                Instruction("見えている建物を選んでください")
                if (!hasNorth && candidates.isNotEmpty()) Instruction("方向の目安なし")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                    for (candidate in candidates) Column(Modifier.width(98.dp), horizontalAlignment = Alignment.CenterHorizontally) {
QuantumLabeledButton(candidate.poi.name, HudIcon.COMPASS, maxLines = 2) { onAim(candidate) }
                        val direction = if (hasNorth) {
                            val labels = listOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
                            labels[(candidate.bearingDegrees / 45).roundToInt() % labels.size] + " "
                        } else ""
                        Text(direction + pinDistance(candidate.distanceMeters), color = HoloPalette.teal,
                            fontSize = 10.sp, lineHeight = 11.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Action("回して合わせる", onRotate)
                    Action("やめる", onCancel)
                }
            }
            is CalibrationState.Aiming -> {
                Instruction("${state.target.poi.name} を照準に合わせて、どこかをつまむ")
                Action("やめる", onCancel)
            }
            is CalibrationState.Rotating -> {
                Instruction("左右につまんで動かすとピンが回ります")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Action("決定", onConfirm)
                    Action("やめる", onCancel)
                }
            }
            is CalibrationState.Complete -> Instruction("方位を合わせました")
            CalibrationState.Closed -> Unit
        }
    }
}

@Composable
internal fun CalibrationReticle(onPinch: () -> Unit) {
    Canvas(Modifier.fillMaxSize().hudClick("ar_reticle", onPinch)) {
        val radius = size.minDimension / 2 - 1.dp.toPx()
        val stroke = 1.dp.toPx()
        val color = HoloPalette.magenta
        drawCircle(color, radius, style = Stroke(stroke))
        val arm = radius * 0.44f
        drawLine(color, center - Offset(arm, 0f), center + Offset(arm, 0f), stroke)
        drawLine(color, center - Offset(0f, arm), center + Offset(0f, arm), stroke)
    }
}

@Composable
private fun Instruction(label: String) = Text(label, color = HoloPalette.core, fontSize = 13.sp,
    lineHeight = 15.sp, textAlign = TextAlign.Center)

@Composable
private fun Action(label: String, action: () -> Unit) = Text(label,
    Modifier.hudClick(label, action).padding(5.dp), color = HoloPalette.cyan, fontSize = 12.sp, lineHeight = 14.sp)
