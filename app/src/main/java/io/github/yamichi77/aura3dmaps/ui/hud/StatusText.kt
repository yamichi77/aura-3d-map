package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppState
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.app.NorthStatus
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import kotlin.math.roundToInt

internal const val FastMessage = "高速移動中のため非表示"
internal const val SafetyMessage = "歩きながら使うときは周りを優先してください。自転車や運転中は使えません"

@Composable
internal fun ModeStatusLine(state: AppState, compact: Boolean = false) {
    val accuracy = state.accuracyMeters
    val location = when {
        state.mode == AppMode.HOLO && state.holoNoFix -> "NO FIX"
        accuracy != null && accuracy.isFinite() -> "位置 ±${accuracy.roundToInt()}m"
        else -> "位置 未測位"
    }
    val north = when (val status = state.north) {
        NorthStatus.Unset -> if (state.mode == AppMode.AR) "方位: 歩くと決まります" else "方位 未設定"
        is NorthStatus.Vps -> "方位 VPS ±${status.uncertaintyDegrees.roundToInt()}°"
        NorthStatus.Demo -> "方位 デモ"
        is NorthStatus.Walking -> "方位 歩行 ±${status.uncertaintyDegrees.roundToInt()}°"
    }
    val data = when (state.data) {
        DataStatus.OK -> "DATA OK"
        DataStatus.LINK -> "DATA LINK…"
        DataStatus.OFFLINE -> "OFFLINE"
    }
    val textSize = with(LocalDensity.current) { (if (compact) 12.dp else 14.dp).toSp() }
    FlowRow(
        modifier = Modifier.testTag("mode_status"),
        horizontalArrangement = if (compact) Arrangement.spacedBy(4.dp)
            else Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        val altitude = if (state.mode == AppMode.AR) "高度 ${state.elevationStatus ?: "不明"}" else null
        for (label in listOfNotNull(location, north, altitude, data)) {
            Text(label, color = HoloPalette.teal, fontSize = textSize, lineHeight = textSize, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun SafetyText(message: String, modifier: Modifier = Modifier) {
    Text(
        message,
        modifier = modifier,
        color = HoloPalette.amber,
        fontSize = with(LocalDensity.current) { 14.dp.toSp() },
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
    )
}
