package io.github.yamichi77.aura3dmaps.diorama.ui

import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.xr.runtime.Session
import androidx.xr.scenecore.Entity
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.scene.yawPose
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCard
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCardActions
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumParticle
import io.github.yamichi77.aura3dmaps.ui.hud.QuantumPoint
import io.github.yamichi77.aura3dmaps.ui.hud.quantumContentAlpha
import io.github.yamichi77.aura3dmaps.ui.hud.quantumParticleStyle
import io.github.yamichi77.aura3dmaps.ui.hud.quantumTransitionFrame
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

internal data class HoloCardContent(
    val details: PinDetails,
    val loading: Boolean,
    val actions: InfoCardActions,
    val position: LatLng?,
)

internal class HoloCardPanel(session: Session, parent: Entity, owners: View) {
    private val content = mutableStateOf<HoloCardContent?>(null)
    private val shown = mutableStateOf(false)
    var drawnPinId: String? = null
        private set
    private val panel: TablePanel = TablePanel(session, parent, "Target info", 0.34f, 0.28f, yawPose(YAW, CENTER), owners) {
        val visible = shown.value
        val motion = remember { Animatable(0f) }
        val active = content.value
        LaunchedEffect(visible) {
            motion.animateTo(if (visible) 1f else 0f, tween(400, easing = LinearEasing))
            if (!visible) {
                panelEntity.setEnabled(false)
                content.value = null
            }
        }
        TablePanelDensity(340) {
            Box(Modifier.fillMaxSize()) {
                if (active != null) {
                    InfoCard(active.details, active.loading, active.actions, AppMode.HOLO, active.position,
                        Modifier.graphicsLayer { alpha = quantumContentAlpha(motion.value) }.drawWithContent {
                            drawContent()
                            if (visible && quantumContentAlpha(motion.value) > 0f) drawnPinId = active.details.poi.id
                        })
                }
                val particles = remember {
                    val random = Random(13)
                    List(48) { index ->
                        val t = (index % 12) / 11f * 1.9f - 0.95f
                        val target = when (index / 12) {
                            0 -> QuantumPoint(t, -0.95f)
                            1 -> QuantumPoint(0.95f, t)
                            2 -> QuantumPoint(t, 0.95f)
                            else -> QuantumPoint(-0.95f, t)
                        }
                        QuantumParticle(target, random)
                    }
                }
                Canvas(Modifier.matchParentSize()) {
                    val fraction = if (visible) motion.value else 1f - motion.value
                    val frame = quantumTransitionFrame(fraction, outgoing = !visible)
                    for (particle in particles) {
                        val style = quantumParticleStyle(fraction, particle.radiusDp) ?: continue
                        drawCircle(HoloPalette.cyan, style.radiusDp.dp.toPx(),
                            center + Offset(particle.x(frame) * size.width / 2, particle.y(frame) * size.height / 2),
                            alpha = if (visible) style.alpha else style.alpha * motion.value)
                    }
                }
            }
        }
    }
    private val panelEntity get() = panel.entity

    fun update(value: HoloCardContent?) {
        if (value != null) {
            if (content.value?.details?.poi?.id != value.details.poi.id) drawnPinId = null
            content.value = value
            if (!shown.value) panelEntity.setEnabled(true)
        } else drawnPinId = null
        shown.value = value != null
    }

    fun dispose() = panel.dispose()

    companion object {
        private const val YAW = -25.0
        private val CENTER = Vec3(0.58, 0.24, -0.05)
        val leftEdge = CENTER + Vec3(-0.17 * cos(Math.toRadians(YAW)), 0.0, 0.17 * sin(Math.toRadians(YAW)))
    }
}
