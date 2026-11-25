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
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloViewState
import io.github.yamichi77.aura3dmaps.diorama.scene.displayCenter
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.ui.hud.HudIcon
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumButton
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumLabeledButton
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class ConsoleAction(val label: String, val clockwise: Boolean? = null) {
    ZOOM_OUT("－"), ZOOM_IN("＋"), COUNTERCLOCKWISE("⟲", false), CLOCKWISE("⟳", true),
    NORTH("北"), CURRENT_LOCATION("現在地"), RECALL("呼び戻す"),
}

@Composable
internal fun ConsolePanel(
    view: HoloViewState?,
    data: DataStatus,
    walking: Boolean,
    onAction: (ConsoleAction) -> Unit,
    realSpaceNorthMissing: Boolean = false,
) {
    Row(Modifier.fillMaxSize().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ConsoleAction.entries.forEach { action ->
            when (action) {
                ConsoleAction.CURRENT_LOCATION -> QuantumLabeledButton(action.label, HudIcon.LOCATION) { onAction(action) }
                ConsoleAction.RECALL -> QuantumLabeledButton(action.label, HudIcon.RECALL) { onAction(action) }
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
            val status = listOfNotNull(
                "歩行中: 立ち止まって操作".takeIf { walking },
                when (data) {
                    DataStatus.LINK -> "DATA LINK…"
                    DataStatus.OFFLINE -> "OFFLINE"
                    DataStatus.OK -> null
                },
                "NO FIX".takeIf { view?.noFix == true },
            )
            if (status.isNotEmpty()) Text(status.joinToString(" ・ "), color = HoloPalette.amber,
                fontSize = 12.sp, lineHeight = 12.sp)
            if (realSpaceNorthMissing) Text("実空間ピン: 方位未設定", color = HoloPalette.amber,
                fontSize = 12.sp, lineHeight = 12.sp)
        }
    }
}

internal fun LatLng.holoCoordinates() = String.format(Locale.ROOT, "%.4f%s %.4f%s",
    abs(lat), if (lat < 0) "S" else "N", abs(lng), if (lng < 0) "W" else "E")
