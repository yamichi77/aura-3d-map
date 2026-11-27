package io.github.yamichi77.aura3dmaps.ar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.dp
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppState
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.ui.hud.HudIcon
import io.github.yamichi77.aura3dmaps.ui.hud.ModeStatusLine
import io.github.yamichi77.aura3dmaps.ui.hud.PinGroupButtons
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumButton
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumLabeledButton
import io.github.yamichi77.aura3dmaps.ui.hud.drawQuantumParticles
import io.github.yamichi77.aura3dmaps.ui.hud.quantumContentAlpha
import io.github.yamichi77.aura3dmaps.ui.hud.quantumRingParticles

@Composable
internal fun ArConsolePanel(
    state: AppState,
    onHolo: () -> Unit,
    onCycleFloor: () -> Unit,
    onToggleGroup: (PinDisplayGroup) -> Unit = {},
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            QuantumButton(AppMode.HOLO, selected = true, onClick = onHolo)
            QuantumLabeledButton("床 +${state.floorOffsetMeters}m", HudIcon.FLOOR, onClick = onCycleFloor)
        }
        ModeStatusLine(state)
        PinGroupButtons(state.visiblePinGroups, onToggleGroup)
    }
}

@Composable
internal fun ArConsoleTransition(fraction: () -> Float, outgoing: () -> Boolean, content: @Composable () -> Unit) {
    val particles = remember { quantumRingParticles(48) }
    Box(Modifier.fillMaxSize().drawWithContent {
        val progress = fraction()
        if (quantumContentAlpha(if (outgoing()) 1f - progress else progress) > 0f) drawContent()
        drawQuantumParticles(particles, progress, size.minDimension * 0.48f, outgoing())
    }) { content() }
}
