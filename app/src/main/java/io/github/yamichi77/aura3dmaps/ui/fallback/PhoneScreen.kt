package io.github.yamichi77.aura3dmaps.ui.fallback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yamichi77.aura3dmaps.app.AppState
import io.github.yamichi77.aura3dmaps.ui.hud.FastMessage
import io.github.yamichi77.aura3dmaps.ui.hud.ModeStatusLine
import io.github.yamichi77.aura3dmaps.ui.hud.SafetyMessage
import io.github.yamichi77.aura3dmaps.ui.hud.SafetyText
import io.github.yamichi77.aura3dmaps.ui.hud.hudClick
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette

@Composable
internal fun PhoneScreen(state: AppState, showNotice: Boolean, onDismissNotice: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        when {
            state.hiddenForSpeed -> SafetyText(FastMessage)
            showNotice -> SafetyText(SafetyMessage, Modifier.hudClick("safety_notice", onDismissNotice).padding(4.dp))
            else -> {
                Text("${state.mode.name} MODE", color = HoloPalette.core, fontSize = 16.sp)
                ModeStatusLine(state)
            }
        }
    }
}
