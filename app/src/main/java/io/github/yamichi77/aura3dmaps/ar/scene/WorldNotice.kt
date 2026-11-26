package io.github.yamichi77.aura3dmaps.ar.scene

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.xr.runtime.Session
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.ar.ArUiPlacement
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanel
import io.github.yamichi77.aura3dmaps.diorama.ui.TablePanelDensity
import io.github.yamichi77.aura3dmaps.heading.HeadTracking
import io.github.yamichi77.aura3dmaps.ui.hud.SafetyMessage
import io.github.yamichi77.aura3dmaps.ui.hud.SafetyText
import io.github.yamichi77.aura3dmaps.ui.hud.hudClick
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal suspend fun runWorldNotice(session: Session, owners: View, app: ModeController, onDismiss: () -> Unit) {
    val head = app.headPose.first {
        it?.tracking == HeadTracking.TRACKING && it.perceptionPosition != null && it.yawDegrees != null
    } ?: return
    val pose = ArUiPlacement.notice(checkNotNull(head.perceptionPosition).toVec3(), checkNotNull(head.yawDegrees))
    val panel = TablePanel(session, session.scene.activitySpace, "Safety notice", 0.62f, 0.13f,
        session.toActivityPose(pose), owners) {
        TablePanelDensity(380) {
            Box(Modifier.fillMaxSize().hudClick("safety_notice", onDismiss).padding(8.dp),
                contentAlignment = Alignment.Center) { SafetyText(SafetyMessage) }
        }
    }
    try {
        app.state.map { it.hiddenForSpeed }.distinctUntilChanged().collectLatest { fast ->
            panel.entity.setEnabled(!fast)
            if (!fast) {
                delay(15_000)
                onDismiss()
            }
        }
    } finally {
        panel.dispose()
    }
}
