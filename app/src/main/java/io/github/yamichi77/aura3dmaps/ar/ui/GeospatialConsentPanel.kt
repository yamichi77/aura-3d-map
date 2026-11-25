package io.github.yamichi77.aura3dmaps.ar.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yamichi77.aura3dmaps.ui.hud.HudIcon
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumLabeledButton
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette

// Consent language and the two choices follow aura-walk-info/ui/hud/GeospatialConsentPanel.kt.
internal const val VPS_NOTICE = "位置合わせのため、カメラ映像・位置情報などを Google に送り、Google が処理します。"

@Composable
internal fun GeospatialConsentPanel(onChoice: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(VPS_NOTICE, color = HoloPalette.core, fontSize = 16.sp, lineHeight = 21.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
QuantumLabeledButton("使う", HudIcon.CONFIRM) { onChoice(true) }
QuantumLabeledButton("使わない", HudIcon.CANCEL) { onChoice(false) }
        }
    }
}
