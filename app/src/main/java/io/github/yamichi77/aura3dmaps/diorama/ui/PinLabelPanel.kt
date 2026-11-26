package io.github.yamichi77.aura3dmaps.diorama.ui

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.Entity
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.scene.yawPose
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import kotlin.math.atan2

internal class PinLabelPanel(session: Session, parent: Entity, owners: View, index: Int, onPick: (Poi) -> Unit) {
    private val poi = mutableStateOf<Poi?>(null)
    private val panel = TablePanel(session, parent, "Pin label $index", 0.14f, 0.022f, Pose.Identity, owners) {
        TablePanelDensity(140) {
            poi.value?.let {
                Box(Modifier.fillMaxSize().clickable { onPick(it) }, contentAlignment = Alignment.Center) {
                    Text(it.name, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (it.source == PoiSource.USER) HoloPalette.amber else HoloPalette.core)
                }
            }
        }
    }
    private var yaw = 0.0

    fun update(pin: Poi, head: Vec3, eye: Vec3?) {
        poi.value = pin
        val anchor = head + Vec3(0.0, 0.015, 0.0)
        if (eye != null) yaw = Math.toDegrees(atan2(eye.x - anchor.x, eye.z - anchor.z))
        panel.entity.setPose(yawPose(yaw, anchor))
        if (!panel.entity.isEnabled(includeParents = false)) panel.entity.setEnabled(true)
    }

    fun hide() {
        poi.value = null
        if (panel.entity.isEnabled(includeParents = false)) panel.entity.setEnabled(false)
    }

    fun dispose() = panel.dispose()
}
