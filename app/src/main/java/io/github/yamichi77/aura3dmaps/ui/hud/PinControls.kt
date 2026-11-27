package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yamichi77.aura3dmaps.ar.pinColor
import io.github.yamichi77.aura3dmaps.ar.scene.composeColor
import io.github.yamichi77.aura3dmaps.ar.scene.pinDistance
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette

@Composable
internal fun PinGroupButtons(visible: Set<PinDisplayGroup>, onToggle: (PinDisplayGroup) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (group in PinDisplayGroup.entries) {
            val checked = group in visible
            Box(
                Modifier.testTag("pin_group_${group.name}")
                    .toggleable(checked, role = Role.Checkbox) { onToggle(group) }
                    .heightIn(min = 26.dp).padding(horizontal = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(group.label, fontSize = 13.sp, lineHeight = 15.sp,
                    color = if (checked) HoloPalette.cyan else HoloPalette.gray)
            }
        }
    }
}

internal data class ClusterPinRow(val poi: Poi, val distanceMeters: Double)

private const val CLUSTER_PAGE_SIZE = 12

@Composable
internal fun PinClusterPanel(rows: List<ClusterPinRow>, onPick: (Poi) -> Unit, onClose: () -> Unit,
                             onPage: () -> Unit = {}) {
    var page by remember(rows) { mutableIntStateOf(0) }
    val first = page * CLUSTER_PAGE_SIZE
    val scroll = androidx.compose.runtime.key(page) { rememberScrollState() }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("◆ ${rows.size}", color = HoloPalette.cyan, fontSize = 17.sp, lineHeight = 20.sp)
            Text("閉じる", Modifier.hudClick("cluster_close", onClose).padding(5.dp),
                color = HoloPalette.cyan, fontSize = 13.sp, lineHeight = 16.sp)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
            for (row in rows.drop(first).take(CLUSTER_PAGE_SIZE)) {
                Row(Modifier.fillMaxWidth().hudClick("cluster_pin_${row.poi.id}") { onPick(row.poi) }
                    .height(20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("◆", color = pinColor(row.poi).composeColor(), fontSize = 12.sp, lineHeight = 16.sp)
                    Text(row.poi.name, Modifier.weight(1f), color = HoloPalette.core, fontSize = 15.sp,
                        lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(pinDistance(row.distanceMeters), color = HoloPalette.teal, fontSize = 13.sp, lineHeight = 16.sp)
                }
            }
        }
        if (rows.size > CLUSTER_PAGE_SIZE) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                if (page > 0) Text("前へ", Modifier.hudClick("cluster_prev") { page--; onPage() }.padding(5.dp),
                    color = HoloPalette.cyan, fontSize = 13.sp, lineHeight = 16.sp)
                if (first + CLUSTER_PAGE_SIZE < rows.size) {
                    Text("次へ", Modifier.hudClick("cluster_next") { page++; onPage() }.padding(5.dp),
                        color = HoloPalette.cyan, fontSize = 13.sp, lineHeight = 16.sp)
                }
            }
        }
    }
}
