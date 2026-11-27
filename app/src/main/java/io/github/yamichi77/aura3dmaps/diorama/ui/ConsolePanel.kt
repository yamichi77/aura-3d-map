package io.github.yamichi77.aura3dmaps.diorama.ui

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
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppState
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloViewState
import io.github.yamichi77.aura3dmaps.diorama.scene.displayCenter
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.ui.hud.HudIcon
import io.github.yamichi77.aura3dmaps.ui.hud.ModeStatusLine
import io.github.yamichi77.aura3dmaps.ui.hud.PinGroupButtons
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumButton
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumLabeledButton
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class ConsoleAction(val label: String, val clockwise: Boolean? = null) {
    ZOOM_OUT("－"), ZOOM_IN("＋"), COUNTERCLOCKWISE("⟲", false), CLOCKWISE("⟳", true),
    NORTH("北"), CURRENT_LOCATION("現在地"), RECALL("呼び戻す"), OPEN_AR("AR"),
}

@Composable
internal fun ConsolePanel(
    view: HoloViewState?,
    state: AppState,
    onAction: (ConsoleAction) -> Unit,
    realSpaceNorthMissing: Boolean = false,
    onToggleGroup: (PinDisplayGroup) -> Unit = {},
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        ConsoleAction.entries.forEach { action ->
            when (action) {
                ConsoleAction.CURRENT_LOCATION -> QuantumLabeledButton(action.label, HudIcon.LOCATION) { onAction(action) }
                ConsoleAction.RECALL -> QuantumLabeledButton(action.label, HudIcon.RECALL) { onAction(action) }
                ConsoleAction.OPEN_AR -> QuantumButton(AppMode.AR, selected = true) { onAction(action) }
                else -> QuantumButton(action.label, action.clockwise) { onAction(action) }
            }
        }
        Column(Modifier.padding(start = 8.dp)) {
            if (view != null) {
                val scale = (view.radiusMeters / view.geometryView().tableRadius).roundToInt()
                Text("R ${view.radiusMeters}m ・ 1:$scale", color = HoloPalette.core, fontSize = 14.sp, lineHeight = 15.sp)
                Text(view.displayCenter().holoCoordinates(), color = HoloPalette.core, fontSize = 14.sp, lineHeight = 15.sp)
            }
            Text("© OpenMapTiles © OpenStreetMap contributors",
                color = HoloPalette.teal, fontSize = 12.sp, lineHeight = 12.sp, letterSpacing = 0.sp)
            ModeStatusLine(state, compact = true)
            if (state.motion == MotionState.WALKING) Text("歩行中: 立ち止まって操作", color = HoloPalette.amber,
                fontSize = 12.sp, lineHeight = 12.sp)
            if (realSpaceNorthMissing) Text("実空間ピン: 方位未設定", color = HoloPalette.amber,
                fontSize = 12.sp, lineHeight = 12.sp)
        }
        }
        PinGroupButtons(state.visiblePinGroups, onToggleGroup)
    }
}

internal fun LatLng.holoCoordinates() = String.format(Locale.ROOT, "%.4f%s %.4f%s",
    abs(lat), if (lat < 0) "S" else "N", abs(lng), if (lng < 0) "W" else "E")
